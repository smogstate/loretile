(ns loretile.server.graphs
  "Graphs kept by the server (wiki/Graph-Store.md): a graph is its log,
   stored as BATCHES — one per accepted POST, numbered: the seq every
   browser agrees on — in the event store (loretile.server.events), the same
   SQLite file as the projection ([:graphs :url], sqlite:///…).

   The server JUDGES: under the per-graph lock a batch is guarded event by
   event against the SQLite projection (loretile.server.projection) as the
   batch's earlier events left it, and projected in the same transaction —
   one refusal stores nothing, and the batch is written in that
   transaction too. An event whose :ev/id it already has is skipped (a
   resend is harmless). The projection answers the reads (structure, node,
   search, changes) and is rebuilt from the events when it lags them or
   another fold wrote it.

   ponytail: one server process — the per-graph lock and the cache of known
   ids live in memory."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.server.cache :as cache]
            [loretile.server.config :as config]
            [loretile.server.conversation-store :as conversation-store]
            [loretile.server.embedder :as embedder]
            [loretile.server.events :as events]
            [loretile.server.galaxies :as galaxies]
            [loretile.server.log :refer [log passed-over]]
            [loretile.fold :as fold]
            [loretile.graph-rows :as grows]
            [loretile.graph-store :as gs]
            [loretile.profile]
            [loretile.schema :as schema]
            [loretile.typing :as typing]
            [loretile.server.projection :as proj]
            [loretile.server.vault :as vault]))

(def ^:private id-re #"[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

(defn valid-id?
  "A changeset id the store accepts — no path, no traversal. (Graph ids are
   URNs: `schema/graph-id?`.)"
  [id]
  (boolean (and (string? id) (re-matches id-re id))))

(defn- db-path
  "The SQLite file [:graphs :url] names (sqlite:///path), or nil."
  [u]
  (cond
    (str/blank? u) nil
    (str/starts-with? u "sqlite://") (subs u (count "sqlite://"))
    :else (throw (ex-info (str "graphs url must be sqlite:///path, got " u) {}))))

(defn configured? [] (some? (db-path (config/get-in-config [:graphs :url]))))

(defonce db (delay (let [p (db-path (config/get-in-config [:graphs :url]))] (log "graphs in" p) (proj/open p))))

(defonce ^:private store (delay (events/sqlite @db)))

;; SESSION GRAPHS (urn:loretile:session:<id>, wiki/Harness.md § 3.4) live in
;; their OWN file — the same event store and projection code, the same guard —
;; so a sitting's many writes never queue behind people's edits on the main
;; file, and an expired one is dropped from there. [:sessions :url]; unset,
;; `sessions.sqlite3` beside the graphs file. Everything below that takes a
;; graph id reads and writes the file that graph lives in.
(defn sessions-path
  "The sessions' SQLite file: [:sessions :url], else `sessions.sqlite3` beside the graphs file."
  []
  (or (db-path (config/get-in-config [:sessions :url]))
      (str (java.io.File. (.getParentFile (.getAbsoluteFile (java.io.File. ^String (db-path (config/get-in-config [:graphs :url]))))) "sessions.sqlite3"))))

(defonce sessions-db (delay (let [p (sessions-path)] (log "session graphs in" p) (proj/open p))))

(defonce ^:private sessions-store (delay (events/sqlite @sessions-db)))

(defn- db-of "The projection graph `gid` lives in." [gid] (if (schema/session-id? gid) @sessions-db @db))

(defn event-store
  "The event store: the `events` table beside the projection — graph `gid`'s
   (a session graph's is the sessions file's)."
  ([] @store)
  ([gid] (if (schema/session-id? gid) @sessions-store @store)))

;; --- what the server knows of a graph -----------------------------------------------

(defn- meta-of
  "What the list shows, read off the events: the title, ontology and
   archived flag a graph-set last gave, how many events, the last one's time."
  [m events]
  (reduce (fn [m e]
            (let [sets (for [[op a] (:ops e) :when (= :graph-set op)] a)
                  last-set (fn [k] (some #(when (contains? % k) [k (get % k)]) (reverse sets)))]
              (cond-> (-> m (update :events (fnil inc 0)) (update :updated #(max (or % 0) (or (:ev/ts e) 0)))
                          ;; its first event's time: «new graphs» on the KPI page (loretile.server.kpi)
                          (update :created #(or % (:ev/ts e))))
                (last-set :title) (assoc :title (second (last-set :title)))
                ;; a shipped graph's title in every language (profile/shown); a new title of
                ;; a person's (no :i18n beside it) is shown in every language
                (some #(contains? % :i18n) sets) (assoc :i18n (some #(when (contains? % :i18n) (:i18n %)) (reverse sets)))
                (some #(and (contains? % :title) (not (contains? % :i18n)) (not= (:title %) (:title m))) sets) (dissoc :i18n)
                (last-set :ontology) (assoc :ontology (second (last-set :ontology)))
                (last-set :archived) (assoc :archived (boolean (second (last-set :archived))))
                ;; a PINNED data graph (E20) keeps its copy: the ontology sync passes it by
                (last-set :pinned-ontology) (assoc :pinned (some? (second (last-set :pinned-ontology))))
                ;; the versioned URNs it includes, roots and what they bring — kept after
                ;; their source is deleted: the Graphs view's «included by N»
                (last-set :includes) (assoc :includes (not-empty (vec (distinct (for [x (second (last-set :includes)) :when (map? x)
                                                                                      u (cons (:urn x) (map :urn (:brings x)))
                                                                                      :when (string? u)]
                                                                                  u))))))))
          m events))

;; what the server keeps of a graph in memory: its summary only — the last
;; batch and what the list shows. No events (wiki/Big-Graphs.md slice 2: a
;; 1M-topic graph was ≈ 3M events of heap, kept for the process's life);
;; they are read from SQLite when asked for, a resend is told by `event_ids`.
(defonce ^:private graphs (atom {}))   ; gid -> {:seq :meta {}}
(defonce ^:private locks (atom {}))

(defn- lock-of [gid] (or (get @locks gid) (get (swap! locks update gid #(or % (Object.))) gid)))

(def ^:dynamic *making*
  "[graph maker]: this request was let through to `graph` only because there
   was none (access/making) — or nil. Once ANOTHER maker's request has made it,
   it is no graph to this one (`loaded`), as any its sender has no role on."
  nil)

(defn- loaded
  "The graph's summary, read once per process: kept by the event store with
   every batch; a file from before summaries reads its events once to make it.
   Every read and write of a graph passes here, under its lock — so here ends
   a request that might only make it (`*making*`), when somebody else has:
   nothing read, nothing stored, 404 (main/handler)."
  [st gid]
  (let [[making me] *making* {:keys [seq by] :or {seq 0}} (get @graphs gid)]
    (when (and (= gid making) (pos? seq) (not= me by))   ; `:by`: its maker (`store!`), kept in memory: no request outlives the process
      (throw (ex-info (str "no graph " gid) {::made-meanwhile gid}))))
  (or (get @graphs gid)
      (let [g (or (events/summary st gid)
                  (let [batches (events/batches st gid)]
                    (when (seq batches)
                      (let [n (first (last batches)) m (meta-of {:id gid} (mapcat second batches))]
                        (events/save-summary! st gid n m)
                        {:seq n :meta m}))))
            g (or g {:seq 0 :meta {:id gid}})]
        (swap! graphs assoc gid g)
        g)))

;; a graph stored before ids were checked may not read back (`proj/read-stored`):
;; asked itself it answers so, and whatever goes over MANY graphs — a list, a
;; figure, a pass of the start — passes it over, the others unharmed
(defn if-readable
  "(f), or nil when it reads a graph whose stored text does not read back (in
   the log already). Any other failure is thrown on."
  [f]
  (try (f) (catch clojure.lang.ExceptionInfo e (when-not (:unreadable (ex-data e)) (throw e)))))

(defn- listed
  "`loaded`, for a list: a graph whose summary cannot be read keeps its row,
   its id for a title — or nobody could delete it."
  [st gid]
  (or (if-readable #(locking (lock-of gid) (loaded st gid))) {:seq 0 :meta {:id gid :title gid}}))

;; --- the projection ------------------------------------------------------------------

(defn- event-count [g] (get-in g [:meta :events] 0))

(defn summary
  "Graph `gid`'s summary as kept ({:title :archived :i18n …}), or nil: none, or
   it does not read back. WITHOUT the graph's lock: for what every open page
   asks — a long write or a rebuild never makes it wait."
  [gid]
  (when-let [g (if-readable #(or (get @graphs gid) (events/summary (event-store gid) gid)))]
    (when (pos? (event-count g)) (:meta g))))

(declare rebuild-later! deleted?)

(defn- projected
  "The projection, caught up with graph `g`. Rows of another
   `proj/projection-version` (a new release) still answer while they are
   rebuilt aside (`rebuild-later!`);
   rows that lag the batches, or none, are rebuilt now. Call under the
   graph's lock."
  [gid g]
  (if (proj/stale-version? (db-of gid) gid (event-count g))
    (rebuild-later! gid)
    (when-let [ms (proj/ensure! (db-of gid) gid (event-count g) #(vec (mapcat second (events/batches (event-store gid) gid))))]
      (log "projection of" gid "rebuilt:" (event-count g) "events in" ms "ms")))
  (db-of gid))

;; kept in loretile.server.cache (one memory budget, the least recently used
;; dropped first): [:head-kg gid] → [event count, the graph as it stands],
;; [:report gid] → [event count, report], [:view gid] → [[event count params] JSON]
(defonce ^:private rebuilder (delay (java.util.concurrent.Executors/newSingleThreadExecutor)))
(defonce ^:private rebuilding (atom #{}))   ; queued in this process: one rebuild per graph

(defn- rebuild-aside!
  "Build graph `gid`'s rows aside from its events (outside its lock: the
   graph keeps answering and taking writes), then, under the lock, replay what
   came meanwhile and swap them in."
  [gid]
  (try
    (let [st (event-store gid)
          t (System/nanoTime)
          evs (vec (mapcat second (events/batches st gid)))]
      (proj/rebuild-aside! (db-of gid) gid evs)
      (locking (lock-of gid)
        (let [all (vec (mapcat second (events/batches-after st gid 0)))]
          (if (or (deleted? gid) (empty? all))
            ;; deleted while it was rebuilt: swapped in, the rows would bring it back
            (proj/clear! (db-of gid) (proj/aside-name gid))
            (let [later (subvec all (min (count evs) (count all)))]
              (proj/swap-in! (db-of gid) gid (count evs) later)
              ;; answers kept from the old rows: the head did not move, they would pass for current
              (cache/forget-graph! gid)
              (log "projection of" gid "rebuilt aside and swapped in:" (count all) "events in"
                   (quot (- (System/nanoTime) t) 1000000) "ms"))))))
    (catch Throwable e
      (log "rebuilding" gid "failed:" (ex-message e))
      (try (proj/clear! (db-of gid) (proj/aside-name gid)) (catch Throwable _)))
    ;; swapped in (its transaction ended it), deleted or failed: over. A crash
    ;; never gets here — the row stays for the next start
    (finally (proj/rebuild-over! (db-of gid) gid)
             (swap! rebuilding disj gid))))

(defn rebuild-later!
  "Queue graph `gid`'s rebuild aside (one graph at a time), unless queued;
   noted in the database first, so a restart takes it up again."
  [gid]
  (when-not (contains? (first (swap-vals! rebuilding conj gid)) gid)
    (proj/rebuild-queued! (db-of gid) gid)
    (.submit ^java.util.concurrent.ExecutorService @rebuilder ^Runnable #(rebuild-aside! gid))))

(defn rebuild-stale!
  "At start: every graph whose rows carry another projection version, and
   every rebuild a stopped process left unfinished (its half-built rows are
   cleared when it starts again), is rebuilt aside in the background — no
   request waits for it."
  []
  (doseq [d [@db @sessions-db]   ; the sessions file's graphs too
          gid (distinct (concat (proj/rebuilds-left d) (proj/graphs-of-another-version d)))]
    (rebuild-later! gid)))

(defn read-graph
  "(f db g) under graph `gid`'s lock, its projection caught up: a read of
   one state (loretile.server.scenes reads its steps so)."
  [gid f]
  (let [st (event-store gid)]
    (locking (lock-of gid)
      (let [g (loaded st gid)]
        (f (projected gid g) g)))))

(defn with-reader
  "(f reader) over graph `gid` as it stands — the fold's reader over its
   projection's rows, under its lock: one read — or nil when the server
   holds no such graph (POST /api/validate)."
  [gid f]
  (read-graph gid (fn [db g] (when (pos? (event-count g)) (f (proj/reader db gid))))))

(defn structure "[head json]" [gid] (read-graph gid (fn [db g] [(event-count g) (proj/structure db gid)])))
(defn node [gid id] (read-graph gid (fn [db _] (proj/node db gid id))))
(def window-limit
  "How many topics the browser holds of a graph (Denis 2026-12-02: 2 000):
   a graph up to it comes whole, a bigger one as the window around a centre."
  2000)

(declare windowable?)

(defn window-json
  "Graph `gid` for a browser: every row (`rows-json`) when it has at most
   `window-limit` topics, else the window around `centre` (or where work last
   happened) — with \"window\" {centre total whole} either way and the batch
   seq it stands at."
  [gid centre]
  (read-graph gid (fn [db g]
                    (let [total (proj/concept-count db gid)
                          j (if-not (windowable? db gid)
                              (let [d (proj/dump-json db gid)]
                                (str (subs d 0 (dec (count d))) ",\"window\":" (json/write-str {:total total :whole true}) "}"))
                              (proj/window-json db gid (proj/window-ids db gid centre window-limit)))]
                      (str "{\"seq\":" (:seq g) "," (subs j 1))))))

;; --- a big graph read in PARTS (wiki/Big-Graphs.md: MCP's read tools on SQL) ----------
;; past `window-limit` topics MCP's read tools get the part of the graph each
;; needs — read from SQL — instead of the whole graph built in memory

(defn- windowable?
  "Is graph `gid` read in parts — more topics than `window-limit`, and no
   ontology graph (its topics ARE its vocabulary: it is read whole, always)?"
  [db gid]
  (and (> (proj/concept-count db gid) window-limit) (not (:ontology-graph? (proj/heads-of db gid)))))

(defn big?
  "Is graph `gid` read in parts (`windowable?`)?"
  [gid]
  (read-graph gid (fn [db _] (windowable? db gid))))

(defn part-kg
  "The part of graph `gid` around topic ids `ids` (`proj/window-rows`: the
   topics, their material, their edges with the far ends, the small classes,
   the heads) as a graph; `ids` empty: the heads and the small classes."
  [gid ids]
  (read-graph gid (fn [db _] (fold/with-indexes (gs/rows->kg (proj/window-rows db gid ids))))))

(defn edge-part
  "The first `cap` edges of relation `rel` and/or touching `node` as a
   graph (their ends and the small classes with them), and how many there are:
   {:kg :total}; only those a person reviewed when `reviewed?`."
  [gid rel node cap & [reviewed?]]
  (read-graph gid (fn [db _]
                    (let [{erows :rows total :total} (proj/edge-page db gid rel node cap reviewed?)
                          ends (distinct (mapcat (fn [[_ _ f t]] [f t]) erows))
                          part (proj/window-rows db gid [])
                          nodes (proj/rows-by-ids db gid ends)]
                      {:kg (fold/with-indexes (gs/rows->kg (assoc part :nodes (concat (:nodes part) nodes)
                                                                       :edges (map (fn [[st d]] [st d]) erows))))
                       :total total}))))

(defn node-part
  "The first `cap` topics (of type `kind`; only those a person reviewed when
   `reviewed?`) as a graph, and how many there are: {:kg :total}."
  [gid kind cap & [reviewed?]]
  (read-graph gid (fn [db _]
                    (let [{:keys [ids total]} (proj/node-page db gid kind cap reviewed?)
                          part (proj/window-rows db gid [])]
                      {:kg (fold/with-indexes (gs/rows->kg (assoc part :nodes (concat (:nodes part) (proj/rows-by-ids db gid ids)) :edges [])))
                       :total total}))))

(defn review
  "{:topics :reviewed} of graph `gid` (proj/review-counts): the counter
   «Reviewed n of m», the Views drop-down's queue."
  [gid]
  (read-graph gid (fn [db _] (proj/review-counts db gid))))

(defn cq-check
  "fold/cq-check's answer for competency question `cq` over the whole of
   graph `gid` in SQL (its gaps capped at `cap`), with profile `p`."
  [gid p cq cap]
  (when-let [{:keys [relation from-type inverse?]} (fold/cq-pattern cq)]
    (read-graph gid (fn [db _]
                      ;; from-type itself always (a topic of that kind counts, declared or
                      ;; not — fold/cq-check's rule), and every type implementing it
                      (let [kinds (when from-type
                                    (distinct (map #(subs (str %) 1)
                                                   (cons from-type (map :id (filter #(contains? (loretile.profile/kinds-of p (:id %)) from-type)
                                                                                    (loretile.profile/node-types p)))))))]
                        (proj/cq-count db gid kinds (subs (str relation) 1) (if inverse? "to" "from") cap))))))

(defn head
  "Graph `gid`'s event count: what a value computed from it is kept by."
  [gid]
  (read-graph gid (fn [_ g] (event-count g))))

(defn- recorded-times
  "Graph `gid`'s events' transaction times in log order (`:ev/recorded`,
   else `:ev/ts`), as a vector — kept between asks and grown by the batches
   written since (`events/batches-after`): a compare never re-reads the
   whole log."
  [gid]
  (let [k [:recorded gid]
        [_ {:keys [batch times]}] (cache/fetch k)
        more (events/batches-after (event-store gid) gid (or batch 0))
        times (into (or times []) (for [[_ evs] more e evs :let [{:ev/keys [recorded ts]} (schema/timed e)]] (long (or recorded ts))))
        v {:batch (or (first (last more)) batch 0) :times times}]
    (when (seq more) (cache/keep! k [nil v] (* 8 (count times))))
    times))

(defn seq-at
  "How many events graph `gid` had taken in by time `ms` (transaction time:
   `:ev/recorded`, else `:ev/ts`) — the log up to the first event recorded
   after it, in log order: the version «as recorded on that date» (the
   projection's rows stood so: from_seq ≤ n < to_seq). A time yet to come is
   a wrong clock's (the sender's was kept until 2026-12-25; main/taken-in
   stamps now): that event came in just before the one after it."
  [gid ms]
  (let [now (System/currentTimeMillis) times (recorded-times gid)]
    (if (>= ms now)
      (count times)
      (loop [n (count (take-while #(or (<= % ms) (> % now)) times))]
        (if (and (pos? n) (> (nth times (dec n)) now)) (recur (dec n)) n)))))

(defn report
  "The ontology page's whole-graph sections for a graph read in parts
   (wiki/Big-Graphs.md slice 4), counted in SQL: {:cqs [{:id :question :pattern
   :check {:asked :answered :gaps}}] gaps first — fold/cq-report's shape —
   :pitfalls [{:kind :detail}] — fold/ontology-pitfalls' — :isolated-total n
   :titles {id title} of the ids they name}. Cached per head."
  [gid]
  (let [n (read-graph gid (fn [_ g] (event-count g)))
        [k v] (cache/fetch [:report gid])]
    (if (= k n)
      v
      (let [kg (part-kg gid [])
            p (fold/profile kg)
            ;; a question asked as a query is counted by loretile.server.questions (it runs queries)
            cqs (->> (for [[id cq] (:cqs kg)] (cond-> (assoc cq :id id :check (cq-check gid p cq 20)) (:pattern cq) (assoc :pattern (fold/cq-pattern cq))))
                     (sort-by (fn [{:keys [id check]}] [(- (count (:gaps check))) id])) vec)
            symmetric (for [r (loretile.profile/relations p) :when (:symmetric? r)] (subs (str (:id r)) 1))
            {:keys [kinds types isolated isolated-total both-ways topics]} (read-graph gid (fn [db _] (proj/pitfall-rows db gid 20 symmetric)))
            pits (vec (concat
                       (for [[a b t] both-ways] {:kind :symmetric-use :detail [a b (keyword t)]})
                       (for [id isolated] {:kind :isolated :detail id})
                       ;; an included declaration nothing uses is no pitfall (fold/included-name?)
                       (when (pos? topics) (for [t (loretile.profile/node-types p) :when (and (not (contains? kinds (str ":" (subs (str (:id t)) 1)))) (not (fold/included-name? (:id t))))]
                                           {:kind :unused-type :detail (:id t)}))
                       (when (seq types) (for [r (loretile.profile/relations p) :when (and (not= :grounded-in (:id r)) (not (contains? types (subs (str (:id r)) 1))) (not (fold/included-name? (:id r))))]
                                           {:kind :unused-relation :detail (:id r)}))))
            ids (distinct (concat (mapcat (comp :gaps :check) cqs) isolated (mapcat (fn [[a b]] [a b]) both-ways)))
            titles (read-graph gid (fn [db _] (into {} (for [[id _ title] (proj/rows-of db gid ids)] [id title]))))
            v {:cqs cqs :pitfalls pits :isolated-total isolated-total :titles titles}]
        ;; a few hundred names and ids (each list capped at 20): its printed size, twice (UTF-16)
        (cache/keep! [:report gid] [n v] (* 2 (count (pr-str v))))
        v))))

;; --- GALAXIES: the whole picture of a big graph (wiki/Big-Graphs.md § Galaxies) -------

(defonce ^:private galaxy-build (Object.))   ; one build at a time: its arrays are the biggest a read makes

(defn- galaxy-state
  "Graph `gid`'s galaxies (`galaxies/build`) as it stands, kept per head under
   the cache budget: [:galaxies gid] → [event count, built], returned. The topics and
   links are read under the graph's lock (one state), the communities found
   outside it — writes go on meanwhile."
  [gid]
  (let [n (read-graph gid (fn [_ g] (event-count g)))
        kept (cache/fetch [:galaxies gid])]
    (if (= n (first kept))
      kept
      (locking galaxy-build
        (let [kept (cache/fetch [:galaxies gid])]
          (if (= n (first kept))
            kept
            (let [[n in] (read-graph gid (fn [db g] [(event-count g) (galaxies/read-input db gid)]))
                  titles (fn [ids] (read-graph gid (fn [db _] (into {} (for [[id _ title] (proj/rows-of db gid ids)] [id title])))))
                  v (galaxies/build in titles)]
                            ;; 16 bytes a topic (hash, galaxy, degree), its id's bytes, and the rest printed, twice (UTF-16)
              (cache/keep! [:galaxies gid] [n v] (+ (* 20 (long (:n in))) (alength ^bytes (:bytes (:packed v)))
                                                    (* 2 (count (pr-str (dissoc v :hashes :gal :deg :packed)))))))))))))

(defn galaxies
  "POST /api/graph/galaxies: {:head :galaxies [{:id :name :size :hubs [[id title
   degree] …] :kinds {type n}}] :bridges [[id id n] …] :unlinked n :other n},
   and with `topic` :here — the galaxy it is in (\"other\", or null: unlinked
   or no such topic)."
  [gid topic]
  (let [[n v] (galaxy-state gid)]
    (cond-> (assoc (select-keys v [:galaxies :bridges :unlinked :other]) :head n)
      topic (assoc :here (galaxies/here v topic)))))

(def galaxy-page
  "Members of a galaxy per page: the browser's window (`window-limit`), so a
   galaxy up to it comes whole."
  2000)

(defn galaxy
  "POST /api/graph/galaxy: galaxy `id` (its top hub's id) — or the galaxy
   topic `hub` is in now (a saved view finds its galaxy again after the
   galaxies were found anew) — up close: {:head :id :name :size :kinds :hubs
   [[id title degree {other-galaxy n}] …50] :links [[id id n] …] among those
   hubs :bridges {other-galaxy n} :members [[id title degree] …] — a page of
   `limit` (at most `galaxy-page`) from `from`, by degree then id — :total
   :next :border [{:galaxy :name :total :links :topics [[id title degree] …20]}]
   — the topics outside it linked to a member, by their galaxy} — or nil."
  [gid {:keys [id hub from limit]}]
  (let [[n v] (galaxy-state gid)
        id (if hub (galaxies/here v hub) id)
        titles (fn [ids] (read-graph gid (fn [db _] (into {} (for [[id _ title] (proj/rows-of db gid ids)] [id title])))))]
    (when-let [d (get (:detail v) id)]
      (merge (select-keys (some #(when (= id (:id %)) %) (:galaxies v)) [:id :name :size :kinds])
             d
             (galaxies/view v id (or from 0) (min galaxy-page (max 1 (or limit galaxy-page))) titles)
             {:head n
              :bridges (into {} (for [[a b c] (:bridges v) :when (or (= a id) (= b id))] [(if (= a id) b a) c]))}))))

(defn rows-json
  "Every current row as one JSON string (proj/dump-json), with the batch
   seq it stands at — a browser seeded from it pulls from exactly there."
  [gid]
  (read-graph gid (fn [db g] (let [j (proj/dump-json db gid)] (str "{\"seq\":" (:seq g) "," (subs j 1))))))

;; --- graphs folded from a filtered log (wiki/Graph-Store.md § Backend mode, step 2) ---
;; The browser keeps no log in backend mode; what still needs one asks here.
;; ponytail: folded in memory on every new head (the JVM folds a 40k-topic
;; log in seconds); one entry per graph, under the caches' budget.

(defn- kg-size
  "A built graph's size, estimated: 1 KB a node or edge (its map, its
   strings, the indexes — measured ≈ 600 B on the demo graphs and the
   codebase graph; room for longer texts)."
  [kg]
  (* 1000 (reduce + (map #(count (get kg %)) [:concepts :objects :items :sources :proposals :edges :object-links]))))

(defn- head-kg
  "Graph `gid` as it stands, at event count `n` — rebuilt from the
   projection's current rows (no fold, no events: `gs/rows->kg` equals the
   fold, the projection's gate), cached per head. Call under the graph's lock.
   ponytail: the whole graph in memory, once per head and graph — the read
   tools on the SQL reader take its place (wiki/Big-Graphs.md slice 2, item 2)."
  [gid n]
  (let [[k v] (cache/fetch [:head-kg gid])
        db (projected gid (loaded (event-store gid) gid))
        v (cond
            (= k n) v
            ;; kept, and the graph moved on: only the rows changed since — as a
            ;; browser keeps its graph (rebuilt whole after every write, an MCP
            ;; read after a write took 15 s at 100k topics)
            (and v (< k n)) (fold/apply-delta v (grows/rows->delta v (proj/delta-since db gid k)))
            :else (fold/with-indexes (gs/rows->kg (proj/dump db gid))))]
    ;; every graph's under the budget: several big graphs on one server cannot each hold one
    (cache/keep! [:head-kg gid] [n v] (kg-size v))
    v))

(defn view
  "The graph folded from a filtered log, in `rows-json`'s shape plus \"cut\"
   and \"changes\". `course` (and `pin`): what a learner pinned at that
   publication sees (`fold/events-at`; a pin missing from the log → the
   newest publication), with how many events since it change the course
   (`fold/course-changes`, on the graph as it stands). `valid` / `recorded`
   (ms): the graph as it stood (`fold/events-as-of`)."
  [gid {:keys [course pin valid recorded] :as params}]
  (let [st (event-store gid)]
    (locking (lock-of gid)
      (let [g (loaded st gid)
            n (event-count g)
            [k v] (cache/fetch [:view gid])]
        (if (= k [n params])
          v
          (let [evs (vec (mapcat second (events/batches st gid)))
                newest (when course (fold/publication-cut evs course))
                cut (when course (if (and pin (some #(= pin (:ev/id %)) evs)) pin newest))
                shown (cond course (fold/events-at evs cut)
                            (or valid recorded) (fold/events-as-of evs (cond-> {} valid (assoc :valid valid) recorded (assoc :recorded recorded)))
                            :else evs)
                changes (when (and course newest) (let [k (head-kg gid n)] (fold/course-changes k evs newest (get-in k [:courses course]))))
                v (proj/kg->dump-json (fold/kg shown) {"head" n "lastId" (:ev/id (peek evs)) "cut" cut "newest" newest "changes" changes})]
            (cache/keep! [:view gid] [[n params] v] (* 2 (count v)))
            v))))))

(defn exists?
  "Does the server hold graph `gid` — any event? No fold (`kg-of` folds the
   whole graph, once per head: after every write, again)."
  [gid]
  (let [st (event-store gid)]
    ;; one that cannot be read is held all the same
    (locking (lock-of gid) (let [g (if-readable #(loaded st gid))] (or (nil? g) (pos? (event-count g)))))))

(defn kg-of
  "Graph `gid` as it stands (from the projection's rows, cached per head):
   {:kg :last-id :events n}, or nil when the server holds no such graph."
  [gid]
  (let [st (event-store gid)]
    (locking (lock-of gid)
      (let [g (loaded st gid) n (event-count g)]
        (when (pos? n)
          {:kg (head-kg gid n) :last-id (:last-id (proj/head (db-of gid) gid)) :events n})))))

(defn unheld
  "Those of `events` graph `gid` does not hold yet, by their :ev/id — what an
   append would store (a resend's are known)."
  [gid events]
  (let [seen (events/known (event-store gid) gid (keep #(when (map? %) (:ev/id %)) events))]
    (vec (remove #(and (map? %) (contains? seen (:ev/id %))) events))))

(defn heads
  "Graph `gid`'s graph-level state — the fold's heads off the projection: its
   profile or its vocabulary, whether it is an ontology graph — no graph
   built (Big-Graphs slice 2); nil when the server holds no such graph."
  [gid]
  (read-graph gid (fn [db g] (when (pos? (event-count g))
                               (merge fold/empty-kg (proj/heads-of db gid))))))

(defn delta-since
  "What changed in graph `gid` after event `n` (`proj/delta-since`); with
   `limit`, one page: as far as `limit` row changes reach (`proj/page-end`),
   its :head the event count to read from next."
  ([gid n] (read-graph gid (fn [db _] (proj/delta-since db gid n))))
  ([gid n limit] (read-graph gid (fn [db _] (proj/delta-since db gid n (proj/page-end db gid n limit))))))

(defonce ^:private query-vecs (atom {}))   ; [model text] → vector — a query asked again costs nothing

(defn query-vec
  "The query's vector from the embedding provider (inside the daily cap), or
   nil: no model, or the provider refused or failed — the search then goes
   by words."
  [model text]
  (or (get @query-vecs [model text])
      (try (when-let [v (first (embedder/embed! @db [text]))]   ; outside any lock: a gateway call
             ;; ponytail: forget all past 256 queries — an LRU when it matters
             (swap! query-vecs #(assoc (if (> (count %) 256) {} %) [model text] v))
             v)
           (catch Exception e (log "query embedding failed, words only:" (ex-message e)) nil))))

(declare search-why)

(defn search
  "Search graph `gid` (wiki/Graph-Store.md): the query's vector is made HERE,
   by the embedding provider — the store's search (`proj/search`) takes it
   and calls nothing. `mode`: hybrid (default), semantic, verbatim."
  [gid text limit & [mode kinds]]
  (:hits (search-why gid text limit mode false kinds)))

(defn search-why
  "`search`, telling more: {:hits [[id class title short parent score why?]]
   :meaning — was the query's meaning searched (a vector made), or words
   only}. `why?`: each hit ends with why it matched (`proj/search`);
   `kinds`: only nodes of those types, by words."
  [gid text limit mode why? & [kinds]]
  (let [mode (or mode "hybrid")
        model (embedder/model)
        v (when (and model (not= "verbatim" mode) (empty? kinds) (not (str/blank? text))) (query-vec model text))]
    {:hits (read-graph gid (fn [db _] (proj/search db gid {:text text :vec v :model model :mode mode :limit limit :why? why? :kinds kinds})))
     :meaning (some? v)}))

;; --- the API -----------------------------------------------------------------------

(defn list-graphs
  "Every stored graph: {:id :title :ontology :archived :events :updated :seq
   :nodes :courses} — :nodes as its projection counts them (absent before a
   graph is first projected: rows are built when first read); :courses
   [{:id :title :targets}] its published courses, when it has any (the
   learner's catalog lists them before a graph is opened). What a copy was
   copied from is not said: who views the copy need not view that."
  []
  (let [st (event-store)
        counts (proj/concept-counts @db)
        courses (proj/course-list @db)]
    ;; the core's own ontologies (the session's) are the assistant's: no graph a person
    ;; opens, lists, counts or builds on — not in the Graphs view, Home, KPIs or MCP
    (vec (for [gid (events/graph-ids st)
               :when (not (schema/core-model? gid))
               :let [g (listed st gid)
                     n (get counts gid)
                     cs (get courses gid)]]
           (cond-> (assoc (update (dissoc (:meta g) :copy-of) :title #(some-> % str)) :seq (:seq g))   ; an old title may be no text: every list sorts by it
             n (assoc :nodes n) cs (assoc :courses cs))))))

;; --- changesets (wiki/Changesets.md) ---------------------------------------------
;; TEXT that changes a graph, posted by CI or a tool with the graph's id in its
;; front matter; kept by the event store beside the graphs. Pending = not yet
;; a source `changeset:<id>` in its graph — picking one up registers that source.

(def changeset-max (* 200 1024))

(defn- unquote-value [v]
  (let [v (str/trim v)]
    (if-let [[_ q] (or (re-matches #"\"(.*)\"" v) (re-matches #"'(.*)'" v))]
      q
      (str/trim (str/replace v #"\s+#.*$" "")))))   ; a YAML comment, unless quoted

(defn front-matter
  "Markdown opening with a `---` front matter → [{:field value} body], or nil."
  [text]
  (when-let [[_ head body] (re-matches #"(?s)\A\uFEFF?---\r?\n(.*?)\r?\n---[ \t]*(?:\r?\n(.*))?\z" (str text))]
    [(into {} (keep (fn [line] (when-let [[_ k v] (re-matches #"\s*([A-Za-z][A-Za-z0-9_-]*)\s*:(.*)" line)]
                                 (let [v (unquote-value v)] (when (seq v) [(keyword (str/lower-case k)) v])))))
           (str/split-lines head))
     (or body "")]))

(defn- cs-header [id text]
  (let [[fm body] (front-matter text)]
    {:id id :graph (:graph fm) :source (:source fm)
     :title (or (:title fm) (some->> (re-find #"(?m)^#{1,3}\s+(.+)$" body) second str/trim) id)}))

(defonce ^:private cs-headers (atom nil))   ; id → header, read once per process, kept by `post-changeset!`

(defn- headers [st]
  (or @cs-headers
      (reset! cs-headers (into {} (keep (fn [id] (some->> (events/changeset st id) (cs-header id) (vector id))))
                               (events/changeset-ids st)))))

(defn post-changeset!
  "Store a changeset (markdown text): {:id :graph :title} or {:error … :status n}
   — no front matter or no `graph` (400), a graph the server does not hold (400),
   a bad or taken id (400 / 409), too big (413)."
  [text]
  (let [st (event-store)
        [fm _] (front-matter text)
        gid (:graph fm)
        id (or (:id fm) (str "cs-" (Long/toString (System/currentTimeMillis) 36)))]
    (cond
      (> (count (.getBytes ^String text "UTF-8")) changeset-max) {:status 413 :error "a changeset is at most 200 KB"}
      (nil? fm) {:status 400 :error "a changeset opens with a --- front matter naming its graph"}
      (nil? gid) {:status 400 :error "the front matter must name the graph: graph: <id>"}
      (not (some #{gid} (events/graph-ids st))) {:status 400 :error (str "no graph " gid " on this server")}
      (not (valid-id? id)) {:status 400 :error (str "bad changeset id: " id)}
      (contains? (headers st) id) {:status 409 :error (str "changeset " id " exists")}
      :else
      (do (events/put-changeset! st id text)
          (let [h (cs-header id text)]
            (swap! cs-headers assoc id h)
            (select-keys h [:id :graph :title]))))))

(defn pending-changesets
  "The changesets of graph `gid` not yet applied (no source `changeset:<id>`
   in it): [{:id :title :source}], in id order."
  [gid]
  (let [st (event-store)
        mine (sort-by :id (filter #(= gid (:graph %)) (vals (headers st))))]
    (read-graph gid (fn [db _]
                      (vec (for [h mine :when (nil? (proj/node db gid (str "changeset:" (:id h))))]
                             (select-keys h [:id :title :source])))))))

(defn changeset
  "One changeset: {:id :graph :title :source :text} (the text without its front matter), or nil."
  [id]
  (when (valid-id? id)
    (when-let [text (events/changeset (event-store) id)]
      (assoc (cs-header id text) :text (second (front-matter text))))))

(defn events-after
  "{:seq :events} — every event stored after batch `after` (0: the whole
   graph); with `since` (an event count) also :rows, what changed in the
   projection after it (`proj/delta-since`) — what a browser in backend
   mode applies instead of folding."
  ([gid after] (events-after gid after nil))
  ([gid after since]
   (let [st (event-store gid)]
     (locking (lock-of gid)
       (let [g (loaded st gid)]
         (if (and after (pos? after) (< after (get-in g [:meta :reset] 0)))
           ;; the client holds rows of a log since replaced (`replace!`): nothing it
           ;; could lay on them — it fetches the graph whole
           {:seq (:seq g) :reset true :events []}
           (cond-> {:seq (:seq g)
                    :events (vec (mapcat second (events/batches-after st gid (or after 0))))}
             since (assoc :rows (proj/delta-since (projected gid g) gid since)))))))))

(defn deleted?
  "Was graph `gid` deleted? Its id is never stored again: an edit still on its
   way, or another browser that still lists it, would bring it back."
  [gid]
  (contains? (events/deleted-ids (event-store gid)) gid))

(def ^:dynamic *views?*
  "A fn of a graph id: may the WRITER of this request — the person or named
   client at the door — view that graph (access/views?, asked once per graph)?
   A door that writes for someone binds it beside `*on-create*`: a graph put on
   an ontology is given its declarations — with that write (`viewed-kg`), and
   whenever they change (`sync-later!`). Not bound, nobody said who writes:
   with a sign-in mode on they view what is shipped, no more — the server's
   own writes (the seeding, a migration, a session's run) name nothing else,
   the sync only the ontology its graph is on."
  (fn [_] (not (config/signs-in?))))

(defn viewed?
  "May this request's writer view graph `gid` (`*views?*`)? A shipped graph
   everyone does, there or not. Never asked under a graph's lock (`asked`)."
  [gid]
  (or (schema/shipped? gid) (boolean (*views?* gid))))

(declare kg-of data-graphs-of)

(defn viewed-kg
  "`kg-of` for a COPY of ontology graph `gid`'s declarations into another
   graph: nil too when this request's writer may not view it (`viewed?`). The
   one source every copy a write fills in is read from."
  [gid]
  (when (viewed? gid) (kg-of gid)))

(defn- ontologies-named
  "[event :ontology its-copy] of every graph-set of `events` that gives one — an ontology graph's id, or fold/types-ontology —, in order."
  [events]
  (for [e events :when (and (map? e) (sequential? (:ops e)))
        [op a :as o] (filter sequential? (:ops e)) :when (and (= :graph-set op) (map? a) (contains? a :ontology))]
    [e (:ontology a) (:ontology-copy a)]))

(defn- unseen
  "The refusal of `events` when the ontology graph they LEAVE their graph on
   is `hidden?` from their writer, or nil. An older one is history: only the
   one a graph is on gives it anything. A name that is no text is nobody's to
   see (the guard refuses it too); text that is no graph id names no graph."
  [events hidden?]
  (let [[e o] (last (ontologies-named events))]
    (when (if (schema/graph-id? o) (hidden? o) (not (or (nil? o) (string? o))))
      {:error {:error :no-ontology :detail o} :event (:ev/id e)})))

(defn- let-go-files!
  "files/let-go! of graph `gid` (its node `node`), never failing what called
   it: a failure is logged and the hourly sweep finishes it."
  [gid node]
  (try ((requiring-resolve 'loretile.server.files/let-go!) gid node)
       (catch Exception e (log "graph" gid "let go of its files only partly — the hourly sweep goes on:" (ex-message e)))))

(defn- forget-rows!
  "Deleted graph `gid`'s conversations, its personal values — those no other
   graph holds, past any retention (vault/drop-graph!) — and its projection
   rows gone. Under the graph's lock."
  [gid]
  (swap! graphs dissoc gid)
  (cache/forget-graph! gid)
  (reset! cs-headers nil)
  (conversation-store/forget-graph! gid)
  (let [n (vault/drop-graph! (vault/vault) gid (System/currentTimeMillis))]
    (log "graph" gid "deleted:" n "personal values with it"))
  (proj/clear! (db-of gid) gid))

(defn forget-deleted!
  "What deleted graph `gid` still has beside its events goes (`forget-rows!`,
   then the files it held): each is a commit of its own, nothing happens
   where it is done already — so what a stop cut short after the events were
   gone is finished by a second Delete (main) or the next start (`finish-deletes!`)."
  [gid]
  (locking (lock-of gid) (forget-rows! gid))
  ;; the files AFTER the graph's lock: those nothing else holds go (a failure
  ;; is retried by the hourly sweep; files.clj requires this ns, hence resolved)
  (let-go-files! gid nil))

(defn finish-deletes!
  "At start: every deleted graph the vault or a projection still knows
   (`forget-deleted!`) — until 2026-12-25 a delete cut short left its
   personal values and its nodes' texts for good. → their ids."
  []
  (let [gone (into (events/deleted-ids (event-store)) (events/deleted-ids @sessions-store))
        left (vec (distinct (filter gone (concat (vault/graphs-in (vault/vault))
                                                 (mapcat #(map first (proj/rows % "SELECT graph FROM heads")) [@db @sessions-db])))))]
    (doseq [gid left] (passed-over (str "graph " gid ": the end of its deletion") #(forget-deleted! gid)))
    left))

(defn delete!
  "Graph `gid` gone for good: its events, its projection rows and its
   changesets (the vectors stay — keyed by text, other graphs may share them);
   its id is kept as deleted. Refused while another graph has it as its
   ontology, and for what is seeded ALWAYS — a pack, a core ontology, the
   Learning model: deleted, its id would never be seeded again. An example demo
   an operator may delete (docs/installation.md: it stays gone).
   → {:deleted gid} or {:status n :error …}."
  [gid]
  (let [st (event-store gid)
        users (keep #(when (and (= gid (:ontology %)) (not= gid (:id %))) (:id %)) (list-graphs))
        ;; who deletes it is told only of the graphs they may view (`*views?*`)
        seen (filter viewed? users) unseen (- (count users) (count seen))]
    (cond
      (not (some #{gid} (events/graph-ids st))) {:status 404 :error (str "no graph " gid)}
      (seq users) {:status 409 :error (str "graphs use " gid " as their ontology: "
                                                (str/join " and " (remove str/blank? [(str/join ", " seen) (when (pos? unseen) (str unseen " you cannot see"))])))}
      (= gid fold/learning-model-id) {:status 409 :error "the Learning ontology is kept: courses and older graphs bind to it"}
      (or (schema/pack? gid) (schema/core-model? gid)) {:status 409 :error (str gid " is shipped with Loretile and kept: deleted, it would never be seeded again")}
      :else
      (do
        (locking (lock-of gid)
          (events/delete-graph! st gid (keep #(when (= gid (:graph %)) (:id %)) (vals (headers st))))
          (forget-rows! gid))
        (let-go-files! gid nil)
        {:deleted gid}))))

;; --- writes from outside (loretile.server.patch) ---------------------------------

(declare asked store! written!)

(defn patch!
  "One patch — event `e`, its ops those that put the graph on an ontology (they
   are known, and `asked` about, before the lock), `build` making the rest —
   onto graph `gid`, under its lock, in this order: deleted → 410; its id
   stored before → a resend, nothing stored ({:duplicate true}), unless the stored event's
   request hash (:ev/request) is another's (409 :id-reused); `base` given and
   the graph past it → 409 :graph-moved with :head; else the ops are built
   on the graph as it stands — `build` gets {:node :edge} (the projection's
   rows), :profile, :keyed (a type's identity → node ids) and :kg (the folded
   graph, a delay: only a snapshot needs it) — and appended (`create?`: the
   graph is new). No op: {:empty true}; `build` answering {:error …}: 400. The
   duplicate check comes before `base`: a resend's first copy moved the graph."
  [gid e base create? build]
  (let [st (event-store gid) given (asked gid [e])]
    (locking (lock-of gid)
      (let [g (loaded st gid)
            n (event-count g)
            seen (events/known st gid [(:ev/id e)])]
        (cond
          (deleted? gid) {:status 410 :error (str "graph " gid " was deleted")}
          (contains? seen (:ev/id e))
          (if (= (:ev/request e) (get seen (:ev/id e)))
            {:duplicate true :head n :seq (:seq g)}
            {:status 409 :error :id-reused})
          (and base (not= base n)) {:status 409 :error :graph-moved :head n}
          :else
          (let [db (when (pos? n) (projected gid g))
                rdr (when db (proj/reader db gid))
                ops (build {:node (fn [id] (when rdr (second (fold/node rdr id))))
                            :edge (fn [from type to] (when rdr (fold/edge rdr from type to)))
                            :profile (when rdr (:profile (fold/heads rdr)))
                            :keyed (fn [kind field value] (when db (proj/keyed db gid kind field value)))
                            :kg (delay (if (pos? n) (head-kg gid n) fold/empty-kg))})]
            (cond
              (:error ops) {:status 400 :error (:error ops)}
              (and (empty? (:ops e)) (empty? ops)) {:empty true :head n :seq (:seq g)}
              :else (store! gid (update-in given [:events 0 :ops] #(into (vec %) ops)) (:seq g) nil create?))))))))

(defn events-after-json
  "`events-after` as JSON: the events tagged like the browser's IndexedDB
   (graph-store/encode) — parsed natively there, ~2.5× faster than EDN."
  [gid after]
  (let [{s :seq evs :events} (events-after gid after)]
    (str "{\"seq\":" s ",\"events\":" (json/write-str (mapv gs/encode evs)) "}")))

(def ^:dynamic *seeding*
  "True while the server seeds its demo graphs (loretile.server.demos): the
   one writer a demo original takes."
  false)

(def ^:dynamic *carrying*
  "True while a write carries ANOTHER graph's content over as it stands — a
   copy (`copy!`: the id of the graph copied, which the new one's summary
   keeps as :copy-of — `cut-off?`), a pinned graph made from a release, a release imported
   (versions/create-pinned!, import!): the writers that may set or unset
   `:pinned-ontology`, and — a copy and create-pinned only, from a graph the
   caller views (access/refusal) — name another graph's vault references (the
   new graph then holds them, vault/hold!). An import never carries one:
   versions/import! refuses a bundle holding any (foreign data names no row here)."
  false)

(def ^:dynamic *session-run*
  "True while a session's RUN writes its step (loretile.server.sessions/commit!):
   the ONE writer of a session graph (urn:loretile:session:…) — `append!`
   refuses every other path to one (a patch, MCP's create-graph and change,
   a copy `:to` one, the graph door), whatever it names."
  false)

(def session-refusal
  {:error :session-graph-run-only
   :detail "a session graph is written by its run alone (POST /api/session)"})

(def ^:dynamic *on-create*
  "A fn of the graph id, called INSIDE the transaction that writes a new
   graph's first batch (`append!`): main binds it to give the graph its owner
   (access/owned!) — the graph and its grant are stored together or not at all."
  nil)

(defn demo?
  "Is `gid` a demo original (`schema/demo-id`) or a shipped pack
   (`schema/pack-id`, wiki/Ontology-Includes.md § 2.6)? Read-only: everyone
   shares it (a novice's edits landed in the shared demo, 2026-12-05) — a
   person edits their COPY of it (`copy!`)."
  [gid]
  (schema/shipped? gid))

(def demo-refusal
  "Why a change to a demo original is refused, for a client: the error the
   app says in its own words, and the way out in English for the API."
  {:error :demo-read-only
   :detail "a demo graph is read-only, shared by everyone: copy it (POST /api/graph/copy {graph, to?, title?}) and edit the copy"})

(defn- asked
  "What a write of `events` to graph `gid` takes from OTHER graphs, and which
   its writer may view — asked BEFORE `gid`'s lock: under a graph's lock no
   other's is ever taken and nobody's role asked, or two writes wait for each
   other for good, and soon every request with them. → {:events, a graph-set
   naming a whole ontology graph without its copy given the copy as that graph
   stands (a demo as seeded, a check's fixture), if the writer may view it — a
   graph carried over stays as it was written · :hidden, the ontologies they
   name that the writer may not view · :own, the one of those a NEW graph may
   be left on all the same, as a duplicate is: the events bring their copy of
   its declarations — a file the writer exported —, and the writer views a
   graph that is given each newer one (`data-graphs-of`: a pinned one is not)
   · :learning, the op that puts a graph on no model on the Learning model}."
  [gid events]
  (let [events (filterv #(and (map? %) (string? (:ev/id %))) events)
        copied (if *carrying* identity #(fold/bound % viewed-kg))
        hidden (into #{} (comp (map second) (distinct) (remove viewed?)) (ontologies-named events))
        [_ o] (last (ontologies-named events))
        ;; named again without it, the graph kept the copy it had
        copy (when (hidden o) (some (fn [[_ at c]] (when (= o at) c)) (reverse (ontologies-named events))))
        g (locking (lock-of gid) (loaded (event-store gid) gid))]
    {:events (copied events)
     :hidden hidden
     :own (when (and copy (hidden o) (zero? (:seq g)) (not *carrying*) (some viewed? (data-graphs-of o))) o)
     :learning (when (nil? (:ontology (:meta g)))
                 (get-in (copied [{:ops [[:graph-set {:ontology fold/learning-model-id}]]}]) [0 :ops 0]))}))

(defn replace!
  "Demo original `gid`'s log replaced by `events` (loretile.server.demos: a
   release changed the shipped log). Under its lock, in ONE transaction, its
   batches and rows go — NOT kept as deleted (`delete!` would make the id 410
   for good), its saved views stay — and `events` are judged, projected and
   stored as one batch numbered after the old ones, the graph's summary noting
   it (:reset): a browser pulling from an older batch is told to fetch the
   graph whole (`events-after`). A refusal rolls back: the stored log stays.
   The seeding path only (`*seeding*`), and onto a shipped ontology only, as
   `append!`: everyone views this graph. → {:stored n} or {:error …}."
  [gid events]
  (if-let [no (if *seeding* (unseen events (complement viewed?)) {:error demo-refusal})]
    no
    (let [st (event-store gid)
          fresh (vec (distinct (:events (asked gid events))))]
      (locking (lock-of gid)
        (let [g (loaded st gid)
              n (inc (:seq g))
              meta (meta-of {:id gid :reset n} fresh)
              r (proj/append! (db-of gid) gid 0 fresh #(events/write-batch! st gid n fresh meta)
                              #(do (events/clear-graph! st gid) (proj/clear-rows! (db-of gid) gid)))]
          ;; answers kept by event count: the new log may reach the old one's
          (cache/forget-graph! gid)
          (or r (do (swap! graphs assoc gid {:seq n :meta meta})
                    (written! gid meta fresh)
                    {:stored (count fresh)})))))))


(defn- vaulted
  "Events `fresh` for graph `gid` (stored: `g`) with every PERSONAL value
   (typing/field-marks) put in the vault and its REFERENCE {\"vault\" id}
   written in its place (wiki/Flow.md § 2.5, E14) → [events vault-ids], or
   [nil ids refusal] — no vault key (`:vault-unavailable`, fail closed), or a
   value its field refuses (judged HERE, as the guard sees only the
   reference). A write naming no personal field passes untouched, the vault
   never asked. A reference written again (a copy, an undo) stays as it is.
   Call under the graph's lock."
  [gid g fresh]
  (let [h (when (pos? (event-count g)) (proj/heads-of (projected gid g) gid))
        copy-of (fn [[op a]] (when (and (= :graph-set op) (map? a) (map? (:ontology-copy a))) (loretile.profile/normalize (:ontology-copy a))))
        copies (keep copy-of (mapcat :ops fresh))]
    (if-not (some #(and % (typing/personal? %)) (cons (:profile h) copies))
      [fresh nil]
      (let [rdr (delay (proj/reader (projected gid g) gid))
            kinds (atom {}) ids (atom [])
            refuse (fn [err] (throw (ex-info "refused" {::refusal err})))
            one (fn [p e [op a b :as o]]
                  (if-not (and (= :node-set op) (map? b))
                    o
                    (let [kind (or (when (contains? b :kind) (:kind b)) (get @kinds a) (some-> (when (pos? (event-count g)) (fold/node @rdr a)) second :kind))
                          _ (swap! kinds assoc a kind)
                          pf (when p (:personal (typing/field-marks p kind)))
                          raw (into {} (for [[f v] (:properties b) :when (and (contains? pf f) (some? v) (not (typing/vault-ref? v)))] [f v]))]
                      (if (empty? raw)
                        o
                        (do (when-let [why (typing/node-problem p {:kind kind :properties raw} true)]
                              (refuse {:error {:error :property-misfit :detail [[a (some-> kind loretile.profile/qname) why
                                                                                 (typing/node-problems p {:kind kind :properties raw} true)]]}
                                       :event (:ev/id e)}))
                            (when-not (vault/keyed?)
                              (refuse {:error {:error :vault-unavailable :detail [a (first (sort (keys raw)))]} :event (:ev/id e)}))
                            (assoc o 2 (update b :properties merge
                                               (into {} (for [[f v] raw]
                                                          (let [id (vault/put-value! (vault/vault) gid a f v (get pf f))]
                                                            (swap! ids conj id)
                                                            [f {"vault" id}]))))))))))]
        (try
          (loop [[e & more] fresh p (:profile h) out []]
            (if-not e
              [out @ids]
              (let [[ops p] (reduce (fn [[ops p] o] [(conj ops (one p e o)) (or (copy-of o) p)]) [[] p] (:ops e))]
                (recur more p (conj out (assoc e :ops ops))))))
          (catch Throwable x
            (if-let [r (::refusal (ex-data x))]
              [nil @ids r]
              (do (vault/forget! (vault/vault) @ids) (throw x)))))))))

(defn- foreign-refs
  "The vault references events `fresh` write ({\"vault\" id} in any node
   property) to a value of ANOTHER graph than `gid` that `gid` does not hold
   (vault/rows-of) → [[event node field id] …]. A reference no row has (an
   erased value) is nobody's: it reads as nothing anywhere."
  [gid fresh]
  (let [found (for [e fresh [op a b] (:ops e) :when (and (= :node-set op) (map? b))
                    [f v] (:properties b) :when (typing/vault-ref? v)]
                [e a f (get v "vault")])]
    (when (seq found)
      (let [rows (vault/rows-of (vault/vault) (vec (distinct (map peek found))))]
        (vec (filter (fn [[_ _ _ id]] (when-let [{:keys [graph held-by]} (get rows id)]
                                        (not (or (= graph gid) (contains? held-by gid)))))
                     found))))))

(defn- pin-refusal
  "Why events `fresh` may not set or unset a graph's `:pinned-ontology` — only
   a writer of `*carrying*` (create-pinned, import, a copy) or the seeding does,
   and only to a published ontology version of that hash — or nil."
  [fresh]
  (first (for [e fresh [op a] (:ops e)
               :when (and (= :graph-set op) (map? a) (contains? a :pinned-ontology))
               :let [{:keys [urn hash]} (:pinned-ontology a)
                     why (cond
                           (not (or *carrying* *seeding*))
                           {:error :pinned-ontology-read-only :detail "a graph is pinned only when it is made from a release (create-pinned) or imported"}
                           (nil? (:pinned-ontology a)) nil
                           (not= hash (when (schema/versioned-urn? urn)
                                        (ffirst (proj/rows @db "SELECT hash FROM versions WHERE graph=? AND version=? AND kind='ontology'"
                                                           (schema/urn-base urn) (schema/urn-version urn)))))
                           {:error :pinned-ontology-unknown :detail (str urn " is no published ontology version of that hash")})]
               :when why]
           {:error why :event (:ev/id e)})))

(defn- current-refs
  "Node `id` of graph `gid` as it stands: {field reference-id} of its
   properties that hold a vault reference — nil when no such node."
  [gid id]
  (with-reader gid (fn [r] (when-let [[_ n] (fold/node r id)]
                             (into {} (for [[f v] (:properties n) :when (typing/vault-ref? v)] [f (get v "vault")]))))))

(defn personal-values
  "What POST /api/graph/vault {op read} answers (E14): node `id`'s personal
   values, {reference-id value} — its current references and `refs` (the
   graph as it stood: a past view holds older ones), each only when its
   vault row is of that node AND of this graph (or one it holds: a copy's) —
   a reference is bound to its graph. An erased value is absent. `person`:
   who asks (vault/may-see?, the hook for Sign-In § 4b)."
  [gid id refs person]
  (when (vault/may-see? person gid id)
    (let [cur (current-refs gid id)
          ids (vec (distinct (concat (vals cur) (filter string? refs))))
          mine (keep (fn [[rid {:keys [node graph held-by]}]] (when (and (= id node) (or (= gid graph) (contains? held-by gid))) rid))
                     (vault/rows-of (vault/vault) ids))]
      (or (vault/values-of (vault/vault) (vec mine)) {}))))

(defn personal-find
  "The nodes of graph `gid` whose CURRENT value of personal field `field` is
   exactly `value` — an HMAC lookup in the vault, then each node's reference
   checked as it stands (E14) and its row this graph's (or held by it) — each
   one `person` may see (vault/may-see?). Sorted ids."
  [gid field value person]
  (let [hits (vault/found (vault/vault) field value)
        rows (vault/rows-of (vault/vault) (vec (distinct (map first hits))))]
    (vec (sort (distinct (for [[rid node] hits
                               :let [{:keys [graph held-by]} (get rows rid)]
                               :when (and (or (= gid graph) (contains? held-by gid))
                                          (= rid (get (current-refs gid node) field))
                                          (vault/may-see? person gid node))]
                           node))))))

(defn personal-erase!
  "Node `id`'s personal values (of `field`, or all) erased from the vault —
   every version THIS graph's rows hold — and the references it holds of
   another graph's rows (a copy's of its original's) let go: erasing through a
   copy never reaches the original, which its own editors erase; erasing the
   whole node (no `field`) lets go of the files it holds (files/let-go!) →
   {:erased n} (rows deleted + references let go) or {:error :retained :detail until-ms}."
  [gid id field]
  (let [v (vault/vault)
        r (vault/erase! v gid id field (System/currentTimeMillis))]
    (if (:error r)
      r
      (let [n (+ (:erased r) (vault/let-go! v gid id field))]
        ;; then the node's files (originals it held): those nothing else holds are deleted
        (when-not field (let-go-files! gid id))
        {:erased n}))))

(defn vault-api
  "POST /api/graph/vault {graph op …} (E14) → [status body]: `read` {node
   refs?} → {values {reference value}} · `find` {field value} → {nodes […]}
   · `erase` {node field?} → {erased n}, 409 while a value's retention holds."
  [gid {:keys [op node refs field value]} person]
  (case (some-> op name)
    "read" (if (string? node)
             [200 {:values (or (personal-values gid node (when (sequential? refs) refs) person) {})}]
             [400 {:error "read takes {node, refs?}"}])
    "find" (if (string? field)
             [200 {:nodes (personal-find gid field value person)}]
             [400 {:error "find takes {field, value}"}])
    "erase" (if (string? node)
              (let [r (personal-erase! gid node (when (string? field) field))]
                (if (:error r)
                  [409 {:error (str "kept until " (java.time.Instant/ofEpochMilli (:detail r)) " (its retention)") :until (:detail r)}]
                  [200 r]))
              [400 {:error "erase takes {node, field?}"}])
    [400 {:error "op is read, find or erase"}]))

(defn append!
  "Judge, project and store the events of a POST as one batch (those already
   known skipped) and answer {:seq :stored :events :head}: the new batch
   seq, how many were stored, every OTHER event after the client's batch
   `after` — what it has not seen — and the graph's event count. The first
   refused event stores nothing: {:error … :event id} — a demo original
   refuses every new event (`demo?`) but while the server seeds it.
   `create?`: the browser made this graph — refused (409) when the id is
   already taken. A write that leaves the graph on an ontology its writer may
   not view (`*views?*`) is refused — :no-ontology, the same whether such a
   graph is hidden or was never made — unless the graph is on it already, or
   is new and its own file (`asked`'s :own). One a history only passed through
   is taken as written, hidden or gone."
  [gid events after & [since create?]]
  (store! gid (asked gid events) after since create?))

(defn- store!
  "`append!`, from what was `asked` before the graph's lock."
  [gid {:keys [events hidden own learning]} after since create?]
  (let [st (event-store gid)]
    (locking (lock-of gid)
      (cond
        (and (schema/session-id? gid) (not *session-run*))
        {:status 403 :error session-refusal :event (:ev/id (first events))}
        (deleted? gid)
        ;; checked again under the lock: a POST that passed the route's check
        ;; while `delete!` ran would otherwise write batch 1 of an empty graph
        {:status 410 :error (str "graph " gid " was deleted")}
        :else
        (let [g (loaded st gid)
              ids (map :ev/id events)
              seen (events/known st gid ids)
              fresh (vec (distinct (remove #(contains? seen (:ev/id %)) events)))
              ;; a graph on no model that writes its first topic, naming no model, is
              ;; put on the Learning model (as a patch's create is): a graph with no
              ;; model takes no node. A source alone leaves it unbound — a document
              ;; dropped on «nothing open» is asked about first (chat/triage!)
              fresh (if (and learning (vector? (:ops (first fresh)))
                             (some (fn [e] (some (fn [[op _ b]] (and (= :node-set op) (map? b) (not (contains? b :is)) (contains? b :title))) (:ops e))) fresh)
                             (not-any? (fn [e] (some (fn [[op a]] (and (= :graph-set op) (map? a) (contains? a :ontology))) (:ops e))) fresh)
                             (let [h (when (pos? (event-count g)) (heads gid))]
                               (or (nil? h) (and (nil? (:ontology h)) (not (:ontology-graph? h))))))
                      (update-in fresh [0 :ops] #(into [learning] %))
                      fresh)
              ;; personal values into the vault, their references into the events (E14)
              [fresh vault-ids vault-refusal] (if (seq fresh) (vaulted gid g fresh) [fresh nil])
              ;; a reference is bound to its graph: another graph's only as a copy carries it
              foreign (when (and (seq fresh) (not vault-refusal)) (foreign-refs gid fresh))
              n (inc (:seq g))
              meta (when (seq fresh) (meta-of (cond-> (:meta g) (and (string? *carrying*) (zero? (:seq g))) (assoc :copy-of *carrying*)) fresh))
              no-ontology (unseen fresh #(and (hidden %) (not= % (get-in g [:meta :ontology])) (not (and (= % own) (zero? (:seq g))))))
              ;; a new graph's first batch: its owner's grant in the same transaction
              hook (when (and *on-create* (zero? (:seq g))) *on-create*)
              refused (try
                        (cond
                          no-ontology no-ontology
                          vault-refusal vault-refusal
                          (and (seq foreign) (not (or *carrying* fold/*including* *seeding*)))
                          (let [[e node f] (first foreign)]
                            {:error {:error :vault-ref-foreign :detail [node f]} :event (:ev/id e)})
                          (and (seq fresh) (demo? gid) (not *seeding*))
                          {:error demo-refusal :event (:ev/id (first fresh))}
                          ;; a graph made in a browser: its URN may not be taken — but a
                          ;; resend of its own first edits (the answer lost) goes through
                          (and create? (pos? (:seq g)) (empty? seen))
                          {:status 409 :error (str "graph " gid " exists")}
                          (pin-refusal fresh) (pin-refusal fresh)
                          (seq fresh)
                          (proj/append! (projected gid g) gid (event-count g) fresh
                                        #(do (events/write-batch! st gid n fresh meta) (when hook (hook gid)))))
                        ;; the write threw: the values the vault took go too, then the error
                        (catch Throwable x
                          (when (seq vault-ids) (vault/forget! (vault/vault) vault-ids))
                          (throw x)))]
          ;; refused after the vault took values: they go (their references were never stored)
          (when (and refused (seq vault-ids)) (vault/forget! (vault/vault) vault-ids))
          ;; stored: the references it carried over are now this graph's to read too.
          ;; ponytail: the vault is another file — a crash between leaves the copy unable to
          ;; read them (fail closed); one transaction when the vault shares the file
          (when (and (not refused) (seq foreign)) (vault/hold! (vault/vault) gid (distinct (map peek foreign))))
          (or refused
              (let [g (cond-> g
                        (seq fresh) (assoc :seq n :meta meta)
                        (= gid (first *making*)) (assoc :by (second *making*)))
                    sent (set ids)]
                (swap! graphs assoc gid g)
                (when (seq fresh) (written! gid (:meta g) fresh))
                (cond-> {:seq (:seq g)
                         :stored (count fresh)
                         ;; stored: a graph whose text does not read back takes a write all the same (the rows tell it)
                         :events (vec (remove #(sent (:ev/id %)) (if-readable #(mapcat second (events/batches-after st gid (or after 0))))))
                         :head (event-count g)}
                  ;; the rows the client applies instead of folding (backend mode, step 3)
                  since (assoc :rows (proj/delta-since (projected gid g) gid since))))))))))

;; --- a copy (POST /api/graph/copy): a demo opened is the person's own copy ---------

(def ^:private copy-batch "Events per stored batch of a copy: one transaction each." 5000)

(defn- copy-chunks
  "The log `evs` of a graph that is on ontology `on`, in chunks of
   `copy-batch` — one joined with the next while it would leave the copy on
   ANOTHER ontology graph, one the history passed through: standing on it
   between two batches the copy could be given its declarations as they are
   now (`sync-later!`), which its source never had. (A shipped one is
   everyone's.)"
  [evs on]
  (loop [[c & more] (partition-all copy-batch evs) chunk [] m nil done []]
    (if (nil? c)
      (cond-> done (seq chunk) (conj chunk))
      (let [chunk (into chunk c) m (meta-of m c) o (:ontology m)]
        (if (or (= o on) (not (schema/graph-id? o)) (schema/shipped? o))
          (recur more [] m (conj done chunk))
          (recur more chunk m done))))))

(defn copy!
  "Graph `gid` as it stands into a NEW graph `to` (a URN nobody holds):
   its LOG — every event, its id kept, :ev/ns the new graph's — judged,
   projected and stored like any POST (schema + guard), some `copy-batch`
   events a batch (`copy-chunks`); then one change by `actor` titling it `title` and, with
   `ontology` (the copy of the demo's model a data demo's copy uses), binding
   it to that graph with its copy as it stands (`fold/ontology-copy-op`, as
   loretile.server.demos/bound). The ids kept, a course's pins and the graph
   as it stood read the same in the copy; the original is only read.
   → {:id :title? :ontology? :head} or {:status n :error …}.
   ponytail: the source log read whole into memory once (as `rebuild-aside!`
   does) — read it batch by batch if a copy of a 1M-topic graph ever matters."
  [gid to {:keys [title ontology actor]}]
  (let [st (event-store gid)
        [evs on] (read-graph gid (fn [_ g] [(vec (mapcat second (events/batches st gid))) (:ontology (:meta g))]))
        views? *views?*
        bind (when ontology (when-let [{:keys [kg last-id]} (viewed-kg ontology)] (fold/ontology-copy-op kg ontology last-id)))
        props (cond-> (or (second bind) {}) (not (str/blank? title)) (assoc :title title))]
    (cond
      (empty? evs) {:status 404 :error (str "no graph " gid)}
      (not (schema/graph-id? to)) {:status 400 :error ":to names the new graph by its URN"}
      (demo? to) {:status 400 :error "a copy is never a demo graph"}
      (or (deleted? to) (exists? to)) {:status 409 :error (str "graph " to " exists")}
      (and ontology (nil? bind)) {:status 400 :error (str "no whole ontology graph " ontology)}
      :else
      (let [now (System/currentTimeMillis)
            last-ev (when (seq props) {:ev/id (str (random-uuid)) :ev/ns to :ev/actor (or actor "copy") :ev/ts now :ev/recorded now
                                       :ev/type :change :ops [[:graph-set props]]})]
        ;; the log as written: nothing is filled in (`*carrying*`), what an include wrote passes
        ;; again (fold/*including*); a copy stands on its source's ontology, whoever makes it — and
        ;; is given that one's changes while its owners may read them (`cut-off?`)
        (loop [[c & more] (copy-chunks (cond-> (mapv #(assoc (schema/timed %) :ev/ns to) evs) last-ev (conj last-ev)) on) after 0 first? true]
          (let [r (binding [fold/*including* true *carrying* gid *views?* #(or (= on %) (views? %))] (append! to c after nil first?))]
            (cond
              (:error r) r
              more (recur more (:seq r) false)
              :else (cond-> {:id to :head (:head r)}
                      (seq title) (assoc :title title)
                      ontology (assoc :ontology ontology)))))))))

;; --- data graphs take their ontology's new copy: ONE path, here -------------------
;; (wiki/Ontology-Includes.md § 2.5) After every write to an ONTOLOGY graph —
;; an include, an edit through any door — each data graph on it gets the new
;; copy by never-break sync: one change through `append!` (its own lock only,
;; never two held), off the request thread on one executor. What a data graph
;; refuses (the copy would break its data) is kept per graph in
;; `sync_refusals` until a copy reaches it; the browser writes no copy.

(def sync-actor "Who a copy the server gives a data graph is written by." "ontology-sync")

(defonce ^:private syncer (delay (java.util.concurrent.Executors/newSingleThreadExecutor)))
(defonce ^:private sync-queued (atom #{}))   ; ontology graphs queued, not yet started

(defn- db* [] (event-store) @db)   ; the store made: `sync_refusals` with it

(defn sync-refusal
  "Why data graph `gid` refused its ontology's newest copy — the guard's
   {:error :detail}, with :ontology :version — or nil."
  [gid]
  (when-let [[o v p] (first (let [d (db*)] (locking (:lock d) (proj/rows d "SELECT ontology, version, problem FROM sync_refusals WHERE graph=?" gid))))]
    ;; its detail may name an id that does not read back: refused all the same
    (assoc (or (if-readable #(proj/read-stored gid "ontology refusal" p)) {:error "refused"}) :ontology o :version v)))

(defn- refusal! [gid oid version problem]
  (let [d (db*)]
    (locking (:lock d)
      (if problem
        (proj/exec! d "INSERT OR REPLACE INTO sync_refusals (graph, ontology, version, problem, at) VALUES (?,?,?,?,?)"
                    gid oid (str version) (pr-str (select-keys problem [:error :detail])) (System/currentTimeMillis))
        (proj/exec! d "DELETE FROM sync_refusals WHERE graph=?" gid)))))

(declare cut-off?)

(defn- given?
  "Is the graph of summary `g` given each newer copy of ontology graph `oid`
   (`data-graphs-of`)?"
  [oid {:keys [id ontology pinned]}]
  (and (= oid ontology) (not= oid id) (not (demo? id)) (not pinned) (not (cut-off? id))))

(defn cut-off?
  "Is `gid` a COPY (`copy!`) that is given its ontology's changes no more: none
   of its owners may read the ontology, nor the graph it was copied from while
   that one is given them itself (2026-12-26: whoever lost all access went on
   reading each newer version in a copy made before)? Never with sign-in off,
   nor of a graph that does not say it was copied — any other, a copy made
   before this was kept. Access come back, the next sync brings it all
   (`catch-up!`).
   Asks who may view a graph: never under a graph's lock."
  [gid]
  (let [summary #(:meta (listed (event-store) %))
        {oid :ontology from :copy-of} (summary gid)
        read? (fn [g] ((requiring-resolve 'loretile.server.access/owner-reads?) gid g))]   ; access.clj requires this ns
    (boolean (and from (schema/graph-id? oid) (not (read? oid))
                  (not (and (given? oid (summary from)) (read? from)))))))

(defn- given-graphs
  "`data-graphs-of`, each graph judged only when it is reached (reduce it) and
   the copies last: their owners may be asked of a directory that hangs, and
   the others do not wait for it."
  [oid]
  (let [{copies true others false} (group-by #(some? (:copy-of (:meta (listed (event-store) (:id %))))) (list-graphs))]
    (eduction (filter #(given? oid %)) (map :id) (concat others copies))))

(defn data-graphs-of
  "The data graphs on ontology graph `oid` the server gives its copy: by the
   list (`meta-of`'s :ontology), never a demo original or a shipped pack —
   read-only, seeded with their model's copy — nor a PINNED graph (E20): it
   keeps the copy of the published version it was made with — nor a copy whose
   owners may not read it any more (`cut-off?`)."
  [oid]
  (into [] (given-graphs oid)))

(defn sync-one!
  "Give data graph `gid` copy op `op` of ontology `oid` (version `version`),
   its links of relations renamed by `plan` moved in the same change — unless
   it is on that version already, pinned, or no longer on `oid` — asked under the
   lock it is written under: a graph moved to another ontology meanwhile was
   moved back, or kept a refusal of one it had left (2026-12-26). Its refusal
   kept, or cleared. → :synced | :refused | nil (nothing to do)."
  [gid oid version op plan]
  (let [now (System/currentTimeMillis)
        e {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor sync-actor :ev/ts now :ev/recorded now :ev/type :change}
        given (asked gid [(assoc e :ops [op])])]
    (locking (lock-of gid)
      (let [h (heads gid)]
        (when (and h (= oid (get-in h [:ontology :graph])) (not= version (get-in h [:ontology :version]))
                   (not (get-in h [:graph :pinned-ontology])))   ; pinned meanwhile (a release imported into it)
          (let [ops (fold/sync-ops (when (seq plan) (:kg (kg-of gid))) op plan)
                r (store! gid (assoc given :events [(assoc e :ops ops)]) nil nil nil)]
            (cond (map? (:error r)) (do (refusal! gid oid version (:error r)) :refused)
                  (:error r) nil
                  :else :synced)))))))

(defn- sync-data-graphs!
  "Ontology `oid` as it stands now, copied into each data graph on it."
  [oid]
  (swap! sync-queued disj oid)
  (try
    (when-let [{:keys [kg last-id]} (when-not (deleted? oid) (kg-of oid))]
      (when (:ontology-graph? kg)
        (when-let [op (fold/ontology-copy-op kg oid last-id)]
          (let [plan (fold/rename-plan (fold/relation-renames kg) op)]
            (run! (fn [d]
                    (try (sync-one! d oid last-id op plan)
                         (catch Throwable e (log "ontology sync of" d "from" oid "failed:" (ex-message e)))))
                  (given-graphs oid))))))
    (catch Throwable e (log "ontology sync from" oid "failed:" (ex-message e)))))

(defn sync-later!
  "Queue the copy of ontology graph `oid` into its data graphs (once, while
   queued and not yet started)."
  [oid]
  (when-not (contains? (first (swap-vals! sync-queued conj oid)) oid)
    (.submit ^java.util.concurrent.ExecutorService @syncer ^Runnable #(sync-data-graphs! oid))))

(defn catch-up!
  "Queue the sync of copy `gid`'s ontology when `gid` is behind it: it was
   `cut-off?`, access came back since, and the ontology may never change
   again. Not for a version `gid` refused."
  [gid]
  (let [{oid :ontology :as g} (:meta (listed (event-store) gid))]
    (when (and (:copy-of g) (schema/graph-id? oid) (given? oid g))
      (when-let [at (if-readable #(:last-id (read-graph oid (fn [d _] (proj/head d oid)))))]
        (when-not (some #{at} [(get-in (heads gid) [:ontology :version]) (:version (sync-refusal gid))])
          (sync-later! oid))))))

(defn sync-settled!
  "Wait (at most `ms`) until every sync queued before now has run. true when it has."
  [ms]
  (try (.get (.submit ^java.util.concurrent.ExecutorService @syncer ^java.util.concurrent.Callable (fn [] true))
             (long ms) java.util.concurrent.TimeUnit/MILLISECONDS)
       (catch java.util.concurrent.TimeoutException _ false)))

(defn- written!
  "After `fresh` was stored in graph `gid` (its summary `meta`): an ontology
   graph's data graphs take its copy; a data graph that took a copy (any way:
   the sync, a migration, a move) holds no refusal any more."
  [gid meta fresh]
  (when (= fold/types-ontology (:ontology meta)) (sync-later! gid))
  (when (some (fn [e] (some (fn [[op a]] (and (= :graph-set op) (map? a) (:ontology-copy a))) (:ops e))) fresh)
    (refusal! gid nil nil nil)))
