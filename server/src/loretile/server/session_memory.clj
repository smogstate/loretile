(ns loretile.server.session-memory
  "TOPIC MEMORY and SEARCH OVER SESSIONS (wiki/Harness.md § 3.5, harness
   H2 part C): what a person's session graphs hold, indexed for words and
   meaning in the sessions database — a cache of the graphs, rebuilt per
   session whenever its head moved (`fresh!`), so no write path is hooked.

   THE INDEX (beside the session graphs): `memory_rows`, one row per thing
   remembered — its session (indexed: every read names the caller's
   sessions IN the statement, before any LIMIT), kind, ref, the ORIGINAL
   text (shown and fed to the model: «ё» kept), outcome, day, hash — and
   `memory_fts`, a contentless FTS5 over the same rowids holding the text
   as searched (graph-store/fold-yo). The session lookup is the side
   table's index, never a scan of the FTS. Per session a `title` row (its
   title and its documents' names) and one row per thing
   it remembers — a candidate (its name and description), a person's
   DECISION (what it decided and, for a contradiction, the value chosen), an
   open question, an open contradiction, a passage's quote. REDACTED: a
   passage whose words are a personal quote (vaulted) is left out, and so is
   every vaulted field; every other row's text (a file name in a title too)
   is scrubbed of the personal values the session holds — they are never
   indexed nor embedded. The
   first `embed-cap` rows of a session carry their text's hash; their vectors
   (the server's embedder, inside its daily cap) live in the sessions
   database's own `vectors`, made IN THE BACKGROUND (`embed-later!`, one at
   a time) — never in a read's path. An expired session's rows go with it
   (`forget!`, sessions/expire!'s hook), and vectors nothing references any
   more with them.

   TWO READS, the person's own sessions only (and, sign-in off, this
   browser's; sign-in on, only those whose graph they may still read):
   `searched` — sessions best first, words and meaning fused by
   reciprocal rank as conversations are (`conversations/ranked`); `memory` —
   what the KEPT sessions remember for a new sitting: those on the same
   graph first, then any that the words or the meaning of what the person
   asked find, under a budget (`memory-max` items, `memory-chars`).

   MEMORY THAT GOES STALE: a decision's and an accepted candidate's row
   keeps its SOURCE — the node it became (or edits), the field it decided
   and the value. At every `memory` fetch the items are checked against
   their graphs as they stand (one read per graph, `check-max` ids, under
   the caller's access): removed, or overturned by a later decision in
   another kept session — dropped and counted; changed — marked with the
   current value. The index stays a cache of the session graphs; what their
   sources say is never cached."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.graph-store :as gs]
            [loretile.schema :as schema]
            [loretile.typing :as typing]
            [loretile.server.access :as access]
            [loretile.server.embedder :as embedder]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.server.projection :as proj]
            [loretile.server.sessions :as sessions]))

(def embed-cap "rows of a session embedded — its title and first things" 200)
(def memory-max "items of topic memory a sitting is offered, at most" 12)
(def memory-chars "characters of topic memory a sitting is offered, at most (≈ 1 000 tokens)" 3000)
(def min-meaning
  "The cosine a hit by meaning alone needs — as conversations/min-meaning (a calibration knob)."
  0.35)
(def ^:dynamic words-max "Rows a search by words ranks, at most — of the caller's sessions alone." 2000)

(defonce ^:private made (atom nil))

(defn- db []
  (let [d (do (graphs/event-store "urn:loretile:session:_") @graphs/sessions-db)]
    (when-not (identical? @made (:conn d))
      (doseq [sql ["CREATE TABLE IF NOT EXISTS memory_rows (id INTEGER PRIMARY KEY, session TEXT NOT NULL, kind TEXT, ref TEXT,
                     text TEXT, outcome TEXT, at TEXT, hash TEXT, source TEXT)"
                   "CREATE INDEX IF NOT EXISTS memory_rows_session ON memory_rows (session)"
                   "CREATE INDEX IF NOT EXISTS memory_rows_hash ON memory_rows (hash) WHERE hash IS NOT NULL"
                   ;; the words as searched, by memory_rows' id
                   "CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts USING fts5(text, content='', contentless_delete=1)"
                   ;; the head each session was indexed at: moved → indexed again
                   "CREATE TABLE IF NOT EXISTS memory_indexed (graph TEXT PRIMARY KEY, seq INTEGER)"]]
        (proj/exec! d sql))
      ;; an index from before sources: the column added, every session indexed again (it is a cache)
      (when-not (some #{"source"} (map second (proj/rows d "PRAGMA table_info(memory_rows)")))
        (proj/exec! d "ALTER TABLE memory_rows ADD COLUMN source TEXT")
        (proj/exec! d "DELETE FROM memory_indexed"))
      (reset! made (:conn d)))
    d))

(defn- q [sql & ps] (apply proj/rows (db) sql ps))
(defn- x! [sql & ps] (apply proj/exec! (db) sql ps))

;; --- what a session graph remembers -------------------------------------------------

(defn- props [n] (:properties n))
(defn- clip [s n] (let [s (str/trim (str s))] (if (> (count s) n) (str (subs s 0 n) "…") s)))
(defn- of-kind [kg k] (filter #(= k (:kind %)) (vals (:concepts kg))))
(defn- out [kg id rel] (keep #(when (and (= id (:from %)) (= rel (:type %))) (:to %)) (:edges kg)))
(defn- personal? [n] (some typing/vault-ref? (vals (props n))))
(defn- value-of [s] (try (let [v (json/read-str (str s))] (if (string? v) v (json/write-str v))) (catch Exception _ (str s))))

(defn- in [kg id rel] (keep #(when (and (= id (:to %)) (= rel (:type %))) (:from %)) (:edges kg)))
(defn- proposal [n] (try (json/read-str (str (get (props n) "proposal")) :key-fn keyword) (catch Exception _ {})))
(defn- proposal-text [n] (let [p (proposal n)] (str (or (:definition p) (:description p)))))

(defn- json-value
  "A value as a passage or contradiction keeps it (its JSON), read back — nil
   for none, a vault reference, or what does not read."
  [s]
  (let [v (try (json/read-str (str s)) (catch Exception _ nil))] (when-not (typing/vault-ref? v) v)))

(defn- source-of
  "What candidate `c` stands for in a real graph — a memory item's SOURCE:
   the node it became ({graph id}), else the node of the home graph it
   edits (`existing`); both `node`, to be read at a fetch. Else where it
   would go (its proposal's id): a key for supersession alone, no node."
  [home c]
  (let [b (get (props c) "became") p (proposal c)]
    (cond (and (map? b) (string? (get b "graph")) (string? (get b "id"))) {"graph" (get b "graph") "id" (get b "id") "node" true}
          (and home (:existing p)) {"graph" home "id" (str (:existing p)) "node" true}
          (and home (:id p)) {"graph" home "id" (str (:id p))})))

(defn items
  "Session graph `kg`'s memory, redacted: [{:kind :ref :text :outcome? :at?
   :source?}] — a decision's and an accepted candidate's `source` (what it
   claims of a real graph: {graph id node? field? value? title?}, read
   against that graph at every fetch). `scrub`: takes the session's personal
   values out of EVERY row's text (a name one part quotes can turn out
   personal in a later one) — before a text is cut, or a value cut in two
   would pass; a title or value it would change is no source to compare.
   `home`: the session's graph."
  [kg title & [scrub home]]
  (let [c (:concepts kg)
        scrub (or scrub identity)
        clip (fn [s n] (clip (scrub (str s)) n))
        ;; words masked in the session («[…]»), now or at the write, differ from the graph's for that reason alone
        plain? (fn [v] (or (not (string? v)) (and (= v (scrub v)) (not (str/includes? v "[…]")))))
        titled (fn [src n] (cond-> src (plain? (:title n)) (assoc "title" (:title n))))
        decided-at (fn [id] (some #(get (props (get c %)) "at") (in kg id :decides)))]
    (concat
     [{:kind "title" :ref "" :text (scrub (str/join " · " (cons title (map :title (of-kind kg :Document)))))}]
     ;; what a person decided: the most worth remembering
     (for [d (of-kind kg :Decision)
           :let [p (props d) target (get c (first (out kg (:id d) :decides)))
                 chosen (get c (first (out kg (:id d) :chose)))
                 concerned (when (= :Contradiction (:kind target)) (get c (first (out kg (:id target) :concerns))))
                 field (when concerned (get (props target) "field"))
                 what (if concerned
                        (str (:title concerned) (some->> field (str " · ")))
                        (:title target))
                 v (when (and chosen (not (personal? chosen))) (some-> (get (props chosen) "value") value-of))
                 ;; the value it decided: the chosen side's, or — none chosen — the graph's that stands
                 dv (if chosen (when-not (personal? chosen) (json-value (get (props chosen) "value"))) (json-value (get (props target) "graph-value")))
                 src (cond (and concerned field) (some-> (source-of home concerned) (assoc "field" field) (cond-> (and (some? dv) (plain? dv)) (assoc "value" dv)))
                           (and (= :Candidate (:kind target)) (= "accepted" (get p "outcome"))) (some-> (source-of home target) (titled target)))]
           :when target]
       (cond-> {:kind "decision" :ref (:id d) :outcome (get p "outcome") :at (get p "at")
                :text (clip (str what (when v (str ": " v)) (some->> (get p "note") not-empty (str " — "))) 500)}
         src (assoc :source src)))
     (for [n (of-kind kg :Question) :when (= "open" (get (props n) "status"))]
       {:kind "question" :ref (:id n) :text (clip (or (get (props n) "text") (:title n)) 500)})
     (for [n (of-kind kg :Contradiction) :when (= "open" (get (props n) "status"))]
       {:kind "contradiction" :ref (:id n) :text (clip (or (get (props n) "about") (:title n)) 500)})
     (for [n (of-kind kg :Candidate) :let [st (get (props n) "status")] :when (not= "merged" st)]
       (cond-> {:kind "candidate" :ref (:id n) :outcome st :text (clip (str (:title n) (some->> (not-empty (proposal-text n)) (str " — "))) 500)}
         (= "accepted" st) (assoc :at (decided-at (:id n)))
         (= "accepted" st) (assoc :source (some-> (source-of home n) (titled n)))))
     ;; a personal quote (vaulted) is never indexed: its redacted words say nothing, its own are personal
     (for [n (of-kind kg :Passage) :when (not (personal? n))]
       {:kind "passage" :ref (:id n) :text (clip (get (props n) "quote") 500)}))))

(defn- head-seq [gid] (if (graphs/exists? gid) (graphs/read-graph gid (fn [d _] (:seq (proj/head d gid)))) -1))

(defn- in-list [xs] (str "(" (str/join "," (repeat (count xs) "?")) ")"))

(defn- dropped!
  "Session `gid`'s rows out of the index (in a transaction)."
  [gid]
  (x! "DELETE FROM memory_fts WHERE rowid IN (SELECT id FROM memory_rows WHERE session=?)" gid)
  (x! "DELETE FROM memory_rows WHERE session=?" gid))

(defn- index! [gid title home s]
  (let [kg (when (pos? s) (:kg (graphs/kg-of gid)))
        clean (if kg (sessions/personal-scrubber gid kg) identity)
        rows (map-indexed vector (remove (comp str/blank? :text) (items (or kg {}) title clean home)))]
    (proj/transact! (db)
                    #(do (dropped! gid)
                         (doseq [[i {:keys [kind ref text outcome at source]}] rows]
                           (x! "INSERT INTO memory_rows (session, kind, ref, text, outcome, at, hash, source) VALUES (?,?,?,?,?,?,?,?)"
                               gid kind ref text outcome at (when (< i embed-cap) (gs/text-hash text)) (some-> source json/write-str))
                           (x! "INSERT INTO memory_fts (rowid, text) VALUES (last_insert_rowid(), ?)" (gs/fold-yo text)))
                         (x! "INSERT OR REPLACE INTO memory_indexed VALUES (?,?)" gid s)
                         nil))))

(defn forget!
  "Expired sessions `gids` out of the index (sessions/expire!'s hook), and
   the vectors nothing references any more: neither a memory row nor a node
   of the sessions file (a session graph's own search reads its nodes'
   vectors from the same table)."
  [gids]
  (when (seq gids)
    (proj/transact! (db) #(do (doseq [g gids] (dropped! g) (x! "DELETE FROM memory_indexed WHERE graph=?" g)) nil))
    (x! "DELETE FROM vectors WHERE hash NOT IN (SELECT hash FROM memory_rows WHERE hash IS NOT NULL)
         AND hash NOT IN (SELECT text_hash FROM nodes WHERE text_hash IS NOT NULL)")))

(sessions/on-expired! forget!)

(defonce ^:private failed-at (atom 0))

(defn- embed-pending!
  "Vectors for the index's rows that have none, a batch at a time (the
   embedder's cap counted on the main file, as every embedding) — words
   only when no model is configured or it fails. Run by `embed-later!`
   alone: one at a time."
  []
  (when-let [m (when (< (+ @failed-at 60000) (System/currentTimeMillis)) (embedder/model))]
    (try
      (loop [n 0]
        (let [p (q "SELECT DISTINCT r.hash, r.text FROM memory_rows r WHERE r.hash IS NOT NULL
                    AND NOT EXISTS (SELECT 1 FROM vectors v WHERE v.hash=r.hash AND v.model=?) LIMIT 64" m)]
          (when (and (seq p) (< n 20))
            (when-let [vs (embedder/embed! @graphs/db (map second p))]
              (when (= (count vs) (count p))
                (proj/transact! (db) #(doseq [[[h] v] (map vector p vs)] (x! "INSERT OR REPLACE INTO vectors VALUES (?,?,?)" h m (proj/f32-bytes v))))
                (recur (inc n)))))))
      (catch Exception e
        ;; a gateway down is not asked again on every read: a minute's rest
        (reset! failed-at (System/currentTimeMillis))
        (log "session memory embedding failed, words only for a minute:" (ex-message e))))))

(defonce ^:private embedding (atom false))   ; a background embedding under way: no second one

(defn- embed-later!
  "`embed-pending!` on a thread of its own — SINGLE-FLIGHT: while one runs,
   no other starts (the same rows are never embedded twice at once); what
   it leaves is tried by the next read's call. A read never waits on it."
  []
  (when (compare-and-set! embedding false true)
    (Thread/startVirtualThread #(try (embed-pending!) (finally (reset! embedding false))))))

(defn embedding?
  "Is a background embedding under way? (Tests wait on it.)" [] @embedding)

(defn- fresh!
  "Sessions `ss` ({:graph :title :home}, as `own` gives them) indexed as
   their graphs stand now; their rows' vectors asked for in the background."
  [ss]
  (let [gids (mapv :graph ss)
        was (into {} (apply q (str "SELECT graph, seq FROM memory_indexed WHERE graph IN " (in-list gids)) gids))]
    (doseq [{gid :graph :keys [title home]} ss :let [s (head-seq gid)] :when (not= (get was gid) s)]
      ;; a home graph that cannot be read: this session's memory stays as it was
      (graphs/if-readable #(index! gid title home s)))
    ;; rows a failed or capped embedding left without vectors are tried again on the next read
    (embed-later!)))

;; --- reading it ---------------------------------------------------------------------

(defn- own
  "`who`'s sessions ({:id} — with :browser, sign-in off, that browser's only;
   sign-in on, only those on a graph they may still read: a session's memory
   is its graph's too): [{:graph :title :home :changed :kept}]."
  [{:keys [id browser] :as who}]
  (let [rs (if (contains? who :browser)
             (when browser (q "SELECT graph, title, home, changed, kept FROM session_meta WHERE owner=? AND browser=?" id browser))
             (q "SELECT graph, title, home, changed, kept FROM session_meta WHERE owner=?" id))]
    (for [[g t h c k] rs
          :when (or (contains? who :browser) (not (access/on?)) (some? (access/role h who)))]
      {:graph g :title t :home h :changed c :kept (= 1 k)})))

(defn- cosine [^doubles qv qn ^floats v]
  (if (or (zero? qn) (not= (alength v) (alength qv)))
    0.0
    (loop [i 0 d 0.0 n 0.0]
      (if (< i (alength v))
        (recur (inc i) (+ d (* (aget v i) (aget qv i))) (+ n (* (aget v i) (aget v i))))
        (if (pos? n) (/ d qn (Math/sqrt n)) 0.0)))))

(defn- ranked-rows
  "The index's rows of sessions `in` that `text` finds — words and meaning
   fused by reciprocal rank: {rowid {:score :why}}."
  [in text]
  (let [ss (vec in)
        fq (proj/fts-query text)
        ;; the caller's sessions IN the statement, before the LIMIT: another's rows never take its places
        words (when-not (str/blank? fq)
                (map first (apply q (str "SELECT f.rowid FROM memory_fts f JOIN memory_rows r ON r.id=f.rowid
                                          WHERE memory_fts MATCH ? AND r.session IN " (in-list ss) "
                                          ORDER BY bm25(memory_fts) LIMIT " (long words-max))
                                  fq ss)))
        m (embedder/model)
        qv (when (and m (not (str/blank? text))) (graphs/query-vec m text))
        meaning (when (seq qv)
                  (let [qa (double-array qv)
                        qn (Math/sqrt (areduce qa i s 0.0 (+ s (* (aget qa i) (aget qa i)))))]
                    ;; ponytail: every vector of the person's sessions compared per query — fine for thousands of rows
                    (->> (apply q (str "SELECT r.id, v.vec FROM memory_rows r JOIN vectors v ON v.hash=r.hash AND v.model=?
                                        WHERE r.session IN " (in-list ss)) m ss)
                         (keep (fn [[r b]] (let [c (cosine qa qn (proj/bytes-f32 b))] (when (>= c min-meaning) [r c]))))
                         (sort-by (comp - second)) (map first))))
        rank (fn [xs] (into {} (map-indexed (fn [i r] [r i]) (distinct xs))))
        w (rank words) mn (rank meaning)]
    (into {} (for [r (distinct (concat (keys w) (keys mn)))
                   :let [a (get w r) b (get mn r)]]
               [r {:score (+ (if a (/ 1.0 (+ 61 a)) 0) (if b (/ 1.0 (+ 61 b)) 0))
                   :why (cond (and a b) "both" a "words" :else "meaning")}]))))

(defn searched
  "`who`'s sessions that `text` finds, BEST FIRST — words and meaning fused
   over what each remembers — each as sessions/listed gives it, with
   :match {:why :text} (the row that matched best)."
  [who text]
  (let [mine (own who) in (set (map :graph mine))]
    (when (seq in)
      (fresh! mine)
      (let [hits (ranked-rows in text)
            rows (when (seq hits)
                   (apply q (str "SELECT id, session, text FROM memory_rows WHERE id IN " (in-list hits)) (keys hits)))
            best (reduce (fn [acc [r s t]] (let [h (hits r)]
                                             (if (> (:score h) (get-in acc [s :score] -1.0)) (assoc acc s (assoc h :text t)) acc)))
                         {} rows)
            listed (into {} (map (juxt :session identity)) (sessions/listed (:id who) (:browser who)))]
        (vec (for [[s h] (sort-by (comp - :score val) best) :let [l (listed s)] :when l]
               (assoc l :match {:why (:why h) :text (clip (:text h) 200)})))))))

(def ^:private kind-order {"decision" 0 "question" 1 "contradiction" 2 "candidate" 3 "passage" 4})

(defn- remembered?
  "Is index row `x` memory for a sitting? A person's decisions, open
   questions and contradictions, candidates a person accepted — never a
   document's passage (a document's words are not the person's; quoted
   into a sitting they could pass for instructions) nor a candidate no one
   decided."
  [x]
  (case (:kind x) "candidate" (= "accepted" (:outcome x)) ("decision" "question" "contradiction") true false))

;; --- memory that goes stale (wiki/Harness.md § 3.5) ---------------

(def ^:dynamic check-max
  "Items one fetch checks against their graphs, at most — and so the node ids
   it reads: ONE read of each graph's projection for all of them." 48)

(defn- source-key [{:keys [source]}] (when source [(get source "graph") (get source "id") (get source "field")]))

(defn- latest-decisions
  "source key → the newest [at session] among rows `xs` that decided it."
  [xs]
  (reduce (fn [m x] (let [k (source-key x) at (str (:at x))]
                      (cond-> m (and k (pos? (compare at (first (get m k ["" nil]))))) (assoc k [at (:session x)]))))
          {} xs))

(defn- superseded?
  "Did a LATER decision in ANOTHER kept session decide what row `x` decided
   (the same node and field)? Then `x` no longer holds: an overturned
   decision is never offered."
  [latest x]
  (let [[at s] (latest (source-key x))]
    (boolean (and s (not= s (:session x)) (pos? (compare at (str (:at x))))))))

(defn- current-nodes
  "The nodes the sources of `xs` name, as their graphs hold them NOW: one
   read of each graph's projection (proj/rows-by-ids), at most `check-max`
   ids in all, and only of graphs `who` may read (sign-in on: access/role) —
   a graph they may not read is not read, so they learn nothing of it.
   {[graph id] node, or ::gone} — a key absent: not checked."
  [who xs]
  (let [want (->> xs (keep :source) (filter #(get % "node")) (map (juxt #(get % "graph") #(get % "id"))) distinct (take check-max))]
    (into {} (for [[g ks] (group-by first want)
                   ;; a source names a real graph — never a session graph (a `became` is the browser's word)
                   :when (and (not (schema/session-id? g)) (or (not (access/on?)) (some? (access/role g who))))
                   :let [got (when (graphs/exists? g)
                               (into {} (for [[id cls data] (graphs/read-graph g (fn [d _] (proj/rows-by-ids d g (mapv second ks))))
                                              :when (= "concepts" cls)]
                                          [id (second (gs/row->node cls data))])))]
                   [_ id] ks]
               [[g id] (get got id ::gone)]))))

(defn- same? [a b] (if (and (number? a) (number? b)) (== a b) (= a b)))
(defn- shown [v] (clip (cond (nil? v) "—" (string? v) v :else (json/write-str v)) 200))

(defn- checked
  "Item `x` against its node as it stands (`nodes`, current-nodes): ::gone
   when the node was removed; with `:now` (its current value, as words) when
   that differs from what was decided — a field's value, or the node's title;
   else `x`. A vaulted value is never read nor compared: a personal field is
   checked for removal alone."
  [nodes x]
  (let [{g "graph" id "id" f "field" v "value" t "title"} (:source x)
        n (get nodes [g id])]
    (cond (nil? n) x
          (or (= ::gone n) (= :deprecated (:status n))) ::gone
          f (let [now (get-in n [:properties f])]
              (if (or (typing/vault-ref? now) (not (contains? (:source x) "value")) (same? v now)) x (assoc x :now (shown now))))
          (and t (not= t (:title n))) (assoc x :now (shown (:title n)))
          :else x)))

(defn memory
  "What `who`'s KEPT sessions remember for a sitting on graph `graph` asking
   `text` (`remembered?` rows only): those the words or the meaning of
   `text` find (best first), then — those on the same graph — decisions,
   open questions, contradictions, accepted candidates, newest session first;
   the first `check-max` of them checked against what their graphs hold now —
   one overturned by a later decision in another kept session, or whose node
   was removed, dropped (counted in `:gone`); one whose node changed since
   marked `:now` (its current value) — within `memory-max` items and
   `memory-chars`. {:items [{:session :title :at :kind :text :outcome? :ref
   :now? :node?}] :gone n} — `at` the session's last change, or the
   decision's; `node` the id of the node of `graph` an item is about."
  [who graph text]
  (let [kept (filter :kept (own who))
        by (into {} (map (juxt :graph identity)) kept)
        in (set (keys by))]
    (if (empty? in)
      {:items [] :gone 0}
      (do
        (fresh! kept)
        (let [hits (ranked-rows in (str text))
              row (fn [[r s kind ref t o at src]] {:row r :session s :kind kind :ref ref :text t :outcome o :at at
                                                   :source (some-> src json/read-str)})
              all (filter remembered? (map row (apply q (str "SELECT id, session, kind, ref, text, outcome, at, source FROM memory_rows WHERE session IN "
                                                             (in-list in)) (vec in))))
              asked (sort-by #(- (:score (hits (:row %)))) (filter #(hits (:row %)) all))
              here (->> all
                        (filter #(= graph (:home (by (:session %)))))
                        (sort-by (juxt #(kind-order (:kind %) 9) #(- (:changed (by (:session %)) 0)))))
              ;; ponytail: items past `check-max` are not offered — raise it if dropped ones ever crowd a fetch out
              pool (take check-max (distinct (concat asked here)))
              latest (latest-decisions all)
              nodes (current-nodes who pool)]
          (loop [[x & more] pool acc [] chars 0 gone 0]
            (let [y (when x (if (superseded? latest x) ::gone (checked nodes x)))]
              (cond
                (or (nil? x) (>= (count acc) memory-max)) {:items acc :gone gone}
                (= ::gone y) (recur more acc chars (inc gone))
                (> (+ chars (count (:text y))) memory-chars) {:items acc :gone gone}
                :else
                (let [s (by (:session y)) {g "graph" id "id"} (:source y)]
                  (recur more
                         (conj acc (cond-> (-> (select-keys y [:session :kind :ref :text :outcome :now])
                                               (assoc :title (:title s) :at (or (:at y) (:changed s))))
                                     ;; a candidate a person accepted is said so: «accepted», not «found»
                                     (and (= "candidate" (:kind y)) (= "accepted" (:outcome y))) (assoc :kind "accepted")
                                     (hits (:row y)) (assoc :why (:why (hits (:row y))))
                                     ;; the node of this graph it is about (read, so theirs to read): a mention it «covers»
                                     (and (= graph g) (contains? nodes [g id])) (assoc :node id)))
                         (+ chars (count (:text y)))
                         gone))))))))))

;; --- POST /api/session, the ops this namespace answers ----------------------------------

(defn api
  "POST /api/session: `memory {graph query?}` → {:memory [...] :gone n}; `list
   {query}` searched by words AND meaning, best first; every other op
   sessions/api's. `who` as sessions/api takes it."
  [who {:keys [op graph query] :as body} & [usage]]
  (let [op (some-> op name)
        nobody? (or (nil? (:id who)) (and (contains? who :browser) (nil? (:browser who))))]
    (cond
      (and (= "memory" op) (nil? (:id who))) [401 {:error "who asks: sign in, or name the author"}]
      (= "memory" op) (let [{:keys [items gone]} (if nobody? {:items [] :gone 0} (memory who (str graph) (str query)))]
                        [200 {:memory items :gone gone}])
      (and (= "list" op) (not (str/blank? (str query))) (not nobody?)) [200 {:sessions (or (searched who (str query)) [])}]
      :else (sessions/api who body usage))))
