(ns loretile.server.conversations
  "Conversations (wiki/Code.md § Conversations): people talking about an
   entity of a graph — a node, a link, a piece of material, a test question,
   a saved view, the graph itself. A conversation is OPEN or RESOLVED and
   holds its messages, append only. It is not knowledge: it lives in the
   `conversations` table of its own database (loretile.server.conversation-
   store, E19; gone with the graph) — never in the graph's events, so a graph's log, export and
   fold know nothing of it. An entity removed later keeps its conversations
   (listed as removed).

   A conversation: {:id :graph :target {:kind node|edge|object|item|view|graph
   :id? :from? :type? :to? :node?} :status \"open\"|\"resolved\"
   :opened {:by :name :at} :resolved {:by :name :at :note? :change?}
   :messages [{:id :author :name :at :text :source? :mentions? :key? :cards?}]
   :changed} — `key` marks what a reading started once (a question, a held
   item); `cards` the changes an assistant's answer proposes, each decided once
   ({:status accepted|discarded :by :name :at :change?}).
   `author` is the browser's author id (`a-…`, loretile.identity) or an
   agent's name, `name` the display name it gave at the time; the assistant
   writes as \"assistant\". No sign-in yet (wiki/Sign-In.md): writes are open
   like saved views, and an author is who the client says it is.

   Expert questions (question-raised / question-answered, 2026-12-15) became
   conversations once per graph at start (`migrate!`).

   SEARCHABLE: every write keeps `conversations_fts` current (`index!`) and
   the embedder makes its messages' vectors in the background; `listed`
   with `q` finds by words and meaning, best first, each saying why."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.profile :as profile]
            [loretile.server.conversation-store :as cs]
            [loretile.server.embedder :as embedder]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log passed-over]]
            [loretile.server.people :as people]
            [loretile.server.projection :as proj]
            [loretile.typing :as typing]))

(def max-text "characters in one message" 4000)
(def max-messages "messages in one conversation" 500)
(def max-per-graph "conversations of one graph" 10000)
(def ai "the assistant's author id" "assistant")

;; every statement on the conversations' own database (E19); `pq` reads the
;; projection's file — saved views, the events the migration reads
(def ^:private q cs/rows)
(def ^:private x! cs/exec!)
(defn- pq [sql & ps] (graphs/event-store) (apply proj/rows @graphs/db sql ps))
(defn- w [x] (typing/json-str x :escape-unicode false))
(defn- r [s] (when s (json/read-str s :key-fn keyword)))

;; ponytail: one lock for every conversation write (a read-modify-write of the
;; messages); per-conversation locks if people ever wait on it
(def ^:private wlock (Object.))

(defn writing
  "`f` under the conversation write lock — the cards door's writes
   (loretile.server.cards) take it as every write here does."
  [f] (locking wlock (f)))

(def ^:private cols "id, graph, target, status, opened, resolved, messages, changed")

(defn ->conv [[id graph target status opened resolved messages changed]]
  {:id id :graph graph :target (r target) :status status :opened (r opened) :resolved (r resolved)
   :messages (r messages) :changed changed})

(defn one "Conversation `id` of graph `gid`, or nil." [gid id]
  (some-> (first (q (str "SELECT " cols " FROM conversations WHERE graph=? AND id=?") gid (str id))) ->conv))

;; --- reading: titles of what they are about, filters ------------------------------

(defn- anchors "The nodes a target sits on." [{:keys [kind id from to node]}]
  (case kind "node" [id] "edge" [from to] ("object" "item") [node] []))

(defn node-ids
  "The nodes conversations are on — a link's two ends, material's node — of
   graph `gid`'s OPEN conversations, the latest activity first, distinct."
  [gid]
  (->> (q "SELECT target FROM conversations WHERE graph=? AND status='open' ORDER BY changed DESC" gid)
       (mapcat (comp anchors r first)) (remove nil?) distinct vec))

(defn task-states
  "{card id {:status :title :outcomes :deadline :decider :decider-name :outcome
   :claimed-at}} — the task cards (loretile.server.cards) of `ids`, as their
   table holds them now: a message carries only its card's id."
  [ids]
  (into {} (for [part (partition-all 500 (distinct ids))
                 [id st title outs dl who nm out at] (apply q (str "SELECT id, status, title, outcomes, deadline, decider, decider_name, outcome, claimed_at FROM cards WHERE id IN ("
                                                                (str/join "," (repeat (count part) "?")) ")") part)]
             [id {:id id :status st :title title :outcomes (r outs) :deadline dl :decider who :decider-name nm :outcome out :claimed-at at}])))

(defn- with-tasks
  "Conversations `cs`, each message that posted a task card (`:card`) with
   its state now as `:task`."
  [cs]
  (let [ids (for [c cs m (:messages c) :when (:card m)] (:card m))
        ts (when (seq ids) (task-states ids))]
    (if (empty? ts)
      cs
      (for [c cs] (update c :messages (fn [ms] (mapv #(if-let [t (get ts (:card %))] (assoc % :task t) %) ms)))))))

(defn annotated
  "Graph `gid`'s conversations `cs`, each with `:title` — what it is about in
   words (a link «A → reads as → B») — and `:removed` when that is gone; a
   task card's message with its state (`with-tasks`)."
  [gid cs]
  (let [cs (with-tasks cs)
        ids (distinct (remove nil? (mapcat (comp anchors :target) cs)))
        ;; a graph that cannot be read: its conversations under their ids, not as «removed»
        kg (if (graphs/exists? gid) (graphs/if-readable #(graphs/part-kg gid ids)) {})
        title #(get-in kg [:concepts % :title])
        views (into {} (when (some #(= "view" (get-in % [:target :kind])) cs)
                         (pq "SELECT id, title FROM views WHERE graph=?" gid)))]
    (for [{{:keys [kind id from type to node]} :target :as c} cs]
      (let [rel (when type (or (:label (profile/relation (fold/profile kg) (keyword type))) type))
            [t there?] (case kind
                         "node" [(or (title id) id) (title id)]
                         "edge" [(str (or (title from) from) " → " rel " → " (or (title to) to))
                                 (some #(and (= from (:from %)) (= type (name (:type %))) (= to (:to %))) (:edges kg))]
                         "object" [(or (title node) node) (get-in kg [:objects id])]
                         "item" [(or (title node) node) (get-in kg [:items id])]
                         "view" [(get views id id) (contains? views id)]
                         [(or (get-in kg [:graph :title]) gid) true])]
        (cond-> (assoc c :title t) (and kg (not there?)) (assoc :removed true))))))

(defn fetch "Conversation `id` of graph `gid` with its :title (and :removed), or nil." [gid id]
  (some->> (one gid id) vector (annotated gid) first))

(defn- mine? [actor {:keys [opened messages]}]
  (or (= actor (:by opened)) (some #(= actor (:author %)) messages)))

(defn- mentions? [actor {:keys [messages]}]
  (some #(some #{actor} (:mentions %)) messages))

(defn- low [s] (str/lower-case (str s)))

;; --- the search index ---------------------------------------------------------------
;; `conversations_fts` (made by events/sqlite): per conversation a row for what
;; it is on (its :title, msg ''), and one per message — its text and its
;; author's name; the first `embed-cap` messages carry the hash of their text,
;; under which the embedder keeps a vector in this database's `vectors`.
;; Rewritten whole on every
;; write: a conversation is ≤ 500 messages.
;; ponytail: the title as it was at the conversation's last write — a node
;; renamed since is found under its old name until then

(def embed-cap "messages of a conversation embedded — the first ones, where its matter is said" 50)
(def ^:private embed-chars 1000)   ; of a message, embedded
(def min-meaning
  "The cosine a hit by meaning alone needs. A calibration knob: the local
   MiniLM gives related sentences ≥ 0.4, unrelated ≤ 0.3 — without a floor
   every conversation is «similar» to anything."
  0.35)

(defn embed-text "What of a message is embedded." [text] (let [t (str text)] (subs t 0 (min embed-chars (count t)))))

(defn- index!
  "Conversation `c` (`annotated`: its :title) in the search index, its rows
   replaced. Call under `wlock`. The embedder is nudged, never waited for."
  [{:keys [id graph title messages]}]
  (cs/transact! (fn []
                         (x! "DELETE FROM conversations_fts WHERE conv=?" id)
                         ;; the words as the node index holds them: «ё» as «е» (graph-store/fold-yo);
                         ;; the vector's hash from the text as written
                         (x! "INSERT INTO conversations_fts (title, text, name, conv, graph, msg, hash) VALUES (?,'','',?,?,'',NULL)" (gs/fold-yo (str title)) id graph)
                         (doseq [[i {mid :id :keys [text name]}] (map-indexed vector messages)]
                           (x! "INSERT INTO conversations_fts (title, text, name, conv, graph, msg, hash) VALUES ('',?,?,?,?,?,?)"
                               (gs/fold-yo (str text)) (gs/fold-yo (str name)) id graph (str mid) (when (< i embed-cap) (gs/text-hash (embed-text text)))))
                         nil))
  (embedder/nudge!))

(defn- by-words
  "{conversation id {:rank :msg}} — those whose title, messages or authors
   hold any word of `text` (as a prefix), of graph `graph` (else every
   graph), best first: a word in the title counts most, then an author's
   name, then a message. `msg`: the best-matching message ('' the title)."
  [graph text]
  (let [fq (proj/fts-query text)]
    (when-not (str/blank? fq)
      (->> (apply q (str "SELECT conv, msg FROM conversations_fts WHERE conversations_fts MATCH ?"
                         (when graph " AND graph=?") " ORDER BY bm25(conversations_fts, 10.0, 1.0, 4.0) LIMIT 2000")
                  fq (when graph [graph]))
           (reduce (fn [acc [c m]] (if (contains? acc c) acc (assoc acc c {:rank (count acc) :msg m}))) {})))))

(defn- by-meaning
  "{conversation id {:rank :msg}} — those with a message near query vector
   `qv` by cosine (≥ `min-meaning`), best first; `msg` the nearest message."
  [graph model qv]
  (when (and model (seq qv))
    (let [^doubles qv (double-array qv)
          qn (Math/sqrt (areduce qv i s 0.0 (+ s (* (aget qv i) (aget qv i)))))
          cos (fn [^floats v]
                (if (or (zero? qn) (not= (alength v) (alength qv)))
                  0.0
                  (loop [i 0 d 0.0 n 0.0]
                    (if (< i (alength v))
                      (recur (inc i) (+ d (* (aget v i) (aget qv i))) (+ n (* (aget v i) (aget v i))))
                      (if (pos? n) (/ d qn (Math/sqrt n)) 0.0)))))
          ;; ponytail: every message vector in scope read and compared per query —
          ;; fine for thousands; the nodes' kept matrix (proj/matrix) when a
          ;; graph's conversations hold hundreds of thousands of messages
          best (reduce (fn [acc [c m b]]
                         (let [s (cos (proj/bytes-f32 b))]
                           (if (and (>= s min-meaning) (> s (get-in acc [c :s] -1.0))) (assoc acc c {:s s :msg m}) acc)))
                       {}
                       (apply q (str "SELECT f.conv, f.msg, v.vec FROM conversations_fts f JOIN vectors v ON v.hash = f.hash AND v.model = ?"
                                     (when graph " WHERE f.graph = ?"))
                              model (when graph [graph])))]
      (into {} (map-indexed (fn [i [c x]] [c {:rank i :msg (:msg x)}]) (sort-by (comp - :s val) best))))))

(defn- ranked
  "What `text` finds — words and meaning fused by reciprocal rank, as the
   nodes' hybrid search (proj/search) — {id {:score :why :msg}}: `why`
   words | meaning | both; `msg` the best-matching message (the words' when both)."
  [graph text model qv]
  (let [w (by-words graph text) m (by-meaning graph model qv)]
    (into {} (for [id (distinct (concat (keys w) (keys m)))
                   :let [a (get w id) b (get m id)]]
               [id {:score (+ (if a (/ 1.0 (+ 61 (:rank a))) 0) (if b (/ 1.0 (+ 61 (:rank b))) 0))
                    :why (cond (and a b) "both" a "words" :else "meaning")
                    :msg (:msg (or a b))}]))))

(defn- match-of
  "Why conversation `c` was found, for the reader: {:why :words? :message?}
   — the query's words it holds, the best-matching message (clipped)."
  [c text {:keys [why msg]}]
  (let [said (str (:title c) " " (str/join " " (mapcat (juxt :text :name) (:messages c))))
        tokens (str/split (low said) #"[^\p{L}\p{N}_]+")
        words (when (not= "meaning" why)
                (vec (distinct (filter (fn [w] (some #(str/starts-with? % (low w)) tokens))
                                       (filter #(> (count %) 1) (str/split (str text) #"[^\p{L}\p{N}_]+"))))))
        m (some #(when (and (seq msg) (= msg (:id %))) %) (:messages c))]
    (cond-> {:why why}
      (seq words) (assoc :words words)
      m (assoc :message (update (select-keys m [:id :author :name :at :text])
                                :text #(if (> (count %) 300) (str (subs % 0 300) "…") %))))))

(defn listed
  "Conversations — of graph `graph`, or of every graph — as {:conversations
   [...] :counts {:open :resolved}}: those `mine` (an author id) opened or
   wrote in, those `mentioned` (an author id) is @mentioned in, of `status`
   (\"open\", \"resolved\"; else all), on `target` (exactly), on `node` (it,
   its links, its material), on any of `node-ids` (a view's nodes: a
   conversation on one, a link with an end in one, material on one); open
   ones first, then the latest activity. `q`: what the search index finds —
   words and meaning, BEST FIRST, each with :match {:why words|meaning|both
   :words :message} (`vec`, the query's vector of `model`; else made here by
   the embedder — words only without one). Each with :title (and :removed).
   The counts are before `status`. At most `limit` (500). `visible?` (a graph
   id → may the reader view it; default every graph): the rows of the other
   graphs are left out FIRST — before the counts and the limit."
  [{:keys [graph status mine mentioned target node node-ids limit visible?] text :q qv :vec :as opts}]
  (let [text (when-not (str/blank? (str text)) (str/trim (str text)))
        model (if (contains? opts :model) (:model opts) (embedder/model))
        qv (or qv (when (and text model) (graphs/query-vec model text)))
        hits (when text (ranked graph text model qv))
        rows (if graph
               (q (str "SELECT " cols " FROM conversations WHERE graph=?") graph)
               (q (str "SELECT " cols " FROM conversations")))
        on (when (sequential? node-ids) (set (map str (take 5000 node-ids))))
        ;; ponytail: filtered in memory — a graph holds hundreds of conversations,
        ;; not millions; SQL filters (json_each) when one holds more
        cs (cond->> (map ->conv rows)
             visible? (filter #(visible? (:graph %)))
             hits (filter #(contains? hits (:id %)))
             (seq mine) (filter #(mine? mine %))
             (seq mentioned) (filter #(mentions? mentioned %))
             (map? target) (filter #(= (into {} (remove (comp nil? val)) target) (:target %)))
             (seq node) (filter #(some #{node} (anchors (:target %))))
             on (filter #(some on (anchors (:target %)))))
        cs (mapcat (fn [[gid xs]] (annotated gid xs)) (group-by :graph cs))
        cs (if hits (map #(assoc % :match (match-of % text (hits (:id %)))) cs) cs)
        counts (merge {:open 0 :resolved 0} (update-keys (frequencies (map :status cs)) keyword))]
    {:conversations (->> (if (#{"open" "resolved"} status) (filter #(= status (:status %)) cs) cs)
                         (sort-by (if hits
                                    #(- (:score (hits (:id %))))
                                    (juxt #(if (= "open" (:status %)) 0 1) #(- (:changed %)))))
                         (take (if (integer? limit) (min limit 500) 500)) vec)
     :counts counts}))

(defn named-in
  "The signed-in people node `node` of graph `gid` names by id in its
   properties (an engine's «who started the case», `u-…`) — [{:id :name}]:
   only ids the node itself holds, so nothing is looked up for an id the
   reader does not already see."
  [gid node]
  (let [data (some-> (graphs/node gid node) :node second json/read-str)
        ids (distinct (for [v (vals (get data "properties")) :when (and (string? v) (re-matches #"u-[0-9a-f]{16}" v))] v))]
    (vec (for [id ids :let [n (:name (people/person id))] :when (seq (str n))] {:id id :name n}))))

(defn people
  "Who can be @mentioned in graph `gid`: those who wrote in its conversations
   and the graph's named authors (`author-named`), and the signed-in people
   mentioned there — [{:id :name}] by name, the assistant aside."
  [gid]
  (let [ms (for [[m] (q "SELECT messages FROM conversations WHERE graph=?" gid) x (r m)] x)
        said (map (juxt :author :name) ms)
        ;; a signed-in person mentioned before they wrote here: named as they signed in
        mentioned (for [id (distinct (mapcat :mentions ms)) :when (str/starts-with? (str id) "u-")] [id (:name (people/person id))])
        named (:authors (graphs/heads gid))]
    (->> (concat mentioned said named)
         (reduce (fn [acc [id n]] (cond-> acc (and (seq id) (not= ai id) (seq (str/trim (str n)))) (assoc id (str/trim (str n))))) {})
         (map (fn [[id n]] {:id id :name n}))
         (sort-by (comp low :name)) vec)))

;; --- «@» completion (wiki/Code.md § Conversations) ------------------------------------

(def mention-limit 8)

(defn- mention-rank
  "How well person `p` ({:name :email}) answers «@`needle`» (lower case):
   0 the name begins with it, 1 a word of the name does, 2 the email does,
   3 the name holds it, 4 the email does; nil — not at all."
  [needle {:keys [name email]}]
  (let [n (low name) e (low email)]
    (cond (or (str/blank? needle) (str/starts-with? n needle)) 0
          (some #(str/starts-with? % needle) (str/split n #"[\s.@_-]+")) 1
          (str/starts-with? e needle) 2
          (str/includes? n needle) 3
          (str/includes? e needle) 4)))

(defn mentionable
  "Who «@`text`» may name in graph `gid`: at most `mention-limit`
   [{:id :name :email?}], best first (`mention-rank`, then by name). Those
   who took part (`people`) always; with sign-in on also the `directory`
   (the people table's rows), each only once `member?` says they have a role
   on the graph — asked of the best matches only, never the whole directory
   shown."
  [gid text & [{:keys [directory member?]}]]
  (let [needle (low (str/trim (str text)))
        took-part (people gid)
        part? (set (map :id took-part))
        email (into {} (map (juxt :id :email)) directory)]
    (->> (concat (map #(assoc % :email (email (:id %))) took-part) (remove #(part? (:id %)) directory))
         (keep #(when-let [r (mention-rank needle %)] [r %]))
         (sort-by (fn [[r p]] [r (low (:name p))]))
         (keep (fn [[_ {:keys [id name email]}]]
                 (when (or (part? id) (member? id)) (cond-> {:id id :name name} (seq email) (assoc :email email)))))
         (take mention-limit) vec)))

;; --- writing ------------------------------------------------------------------------

(defn- refused [why] [400 {:error why}])

(defn author-problem [{:keys [id name]}]
  (cond (not (and (string? id) (<= 1 (count id) 64))) "author: {id (1–64 characters), name}"
        ;; the server's own signatures: a client never writes as the assistant or a watch
        (#{"assistant" "watch"} id) "author: a person, not «assistant» or «watch»"
        (and (some? name) (not (and (string? name) (<= (count name) 100)))) "author name: at most 100 characters"))

(defn text-problem [text]
  (cond (not (string? text)) "text: what is said"
        (str/blank? text) "text: what is said"
        (> (count text) max-text) (str "text: at most " max-text " characters")))

(defn- mentions-of [ms] (when (sequential? ms) (not-empty (vec (distinct (filter #(and (string? %) (<= 1 (count %) 64)) (take 20 ms)))))))

(defn message [{:keys [id name]} text extra]
  (merge {:id (subs (str/replace (str (random-uuid)) "-" "") 0 12) :author id
          :name (if (str/blank? (str name)) id (str/trim name)) :at (System/currentTimeMillis)
          :text (str/trim text)}
         extra))

(defn target-of
  "A target as stored: its kind and the keys that kind takes, as strings — or nil."
  [{:keys [kind] :as t}]
  (let [k (some-> kind name)
        s #(some-> (get t %) (as-> v (if (keyword? v) (name v) (str v))))]
    (case k
      ("node" "view") (when (seq (s :id)) {:kind k :id (s :id)})
      ("object" "item") (when (and (seq (s :id)) (seq (s :node))) {:kind k :id (s :id) :node (s :node)})
      "edge" (when (every? seq [(s :from) (s :type) (s :to)]) {:kind k :from (s :from) :type (s :type) :to (s :to)})
      "graph" {:kind k}
      nil)))

(defn target-problem
  "Why a conversation cannot start on target `t` of graph `gid`, or nil."
  [gid {:keys [kind id from type to node] :as t}]
  (if (nil? t)
    "target: {kind: node|edge|object|item|view|graph, id | from type to, node (material and questions)}"
    (when-not (case kind
                "graph" true
                "view" (seq (pq "SELECT 1 FROM views WHERE graph=? AND id=?" gid id))
                (let [kg (graphs/part-kg gid (anchors t))]
                  (case kind
                    "node" (get-in kg [:concepts id])
                    "edge" (some #(and (= from (:from %)) (= type (name (:type %))) (= to (:to %))) (:edges kg))
                    "object" (= node (get-in kg [:objects id :concept-id]))
                    "item" (= node (get-in kg [:items id :primary-concept-id])))))
      (str "no such " kind " in " gid))))

(def ^:private card-kinds #{"node" "link" "edit" "remove" "unlink"})

(defn- plain?
  "Is `x` data JSON can say, nested at most `n` deep: text names, finite
   numbers? What is not would leave messages no query reads (KPIs, what waits
   for a person) — everybody's page, not this one conversation."
  [x n]
  (cond (map? x) (and (pos? n) (every? (fn [[k v]] (and (or (string? k) (keyword? k)) (plain? v (dec n)))) x))
        (sequential? x) (and (pos? n) (every? #(plain? % (dec n)) x))
        (number? x) (Double/isFinite (double x))
        :else (or (nil? x) (string? x) (keyword? x) (boolean? x))))

(defn- cards-of
  "The change cards an assistant's message proposes, as stored: maps with a
   string `id` and a `kind` (node, link, edit, remove, unlink), at most 20,
   undecided (no `status`) — or nil when `cs` holds none, is too long or
   is no plain data (`plain?`, 20 deep)."
  [cs]
  (let [cs (when (sequential? cs)
             (vec (for [c (take 20 cs) :when (and (map? c) (string? (:id c)) (<= 1 (count (:id c)) 64)
                                                  (card-kinds (some-> (:kind c) name)))]
                    (dissoc c :status :by :name :at :change :note))))]
    (when (and (seq cs) (every? #(plain? % 20) cs) (<= (count (w cs)) (* 2 max-text))) cs)))

(def ^:private cards-problem
  "cards: the assistant's, [{id, kind: node|link|edit|remove|unlink, …}], at most 20, none too long, plain data at most 20 deep")

(defn key-of [k] (when (and (string? k) (seq k)) (subs k 0 (min 300 (count k)))))

(defn keyed
  "The conversation of graph `gid` started under key `k` (a reading's
   question or held item, a client's case — started once), or nil: the
   indexed `key` column, never a scan."
  [gid k]
  (some-> (first (q (str "SELECT " cols " FROM conversations WHERE graph=? AND key=? LIMIT 1") gid k)) ->conv))

(defn records?
  "Is graph `gid` a RECORD graph (wiki/Cards.md § 5 — Flow's cases graphs):
   the graph property `:records true` (E8's marker once it exists)? Its
   conversations have no `max-per-graph` cap, no search index, no vectors."
  [gid]
  (fold/records-graph? (graphs/heads gid)))

(defn full-graph?
  "Does graph `gid` hold `max-per-graph` conversations (a record graph never does)?"
  [gid]
  (and (not (records? gid))
       (>= (or (ffirst (q "SELECT count(*) FROM conversations WHERE graph=?" gid)) 0) max-per-graph)))

(defn reindex!
  "Conversation `id` of `gid` in the search index again (`index!`) — not in a
   record graph's: no full-text rewrite per post, no vectors. Under `wlock`."
  [gid id]
  (when-not (records? gid) (some-> (fetch gid id) index!)))

(defn start!
  "A conversation on `target` of graph `gid`, its first message `text` by
   `author` {id name} (`ai`: the assistant's words — a question a reading
   raised — kept by `author`; `source`: the document passage it came from)
   → [status conversation-or-{:error}]. `messages` [{text ai?}] instead of
   `text`: a transcript (an assistant chat shared with the team), the first
   its first message. `key`: started once — while a conversation of the graph
   whose first message carries the same key exists, that one is the answer.
   `cards` (with `ai`): the changes the first message proposes — a held
   item of a reading, decidable by anyone in the conversation (`decide!`)."
  [gid {:keys [target text author source mentions messages cards] ai? :ai k :key}]
  (let [t (target-of target)
        k (key-of k)
        turns (if (sequential? messages)
                (vec (for [m (take 40 messages) :when (map? m)] {:text (:text m) :ai? (true? (:ai m))}))
                [{:text text :ai? ai?}])]
    (or (when-let [p (or (author-problem author)
                         (when (empty? turns) "messages: [{text, ai?}]")
                         (some (comp text-problem :text) turns)
                         (when (and (some? cards) (not (and ai? (cards-of cards))))
                           cards-problem)
                         (when (and (some? source) (not (and (string? source) (<= (count source) max-text))))
                           (str "source: at most " max-text " characters")))]
          (refused p))
        (when-not (graphs/exists? gid) [404 {:error (str "no graph " gid)}])
        (when-let [p (target-problem gid t)] (refused p))
        (locking wlock
          (if-let [was (when k (keyed gid k))]
            [200 was]
            (if (full-graph? gid)
              [409 {:error (str "at most " max-per-graph " conversations per graph")}]
              (let [now (System/currentTimeMillis)
                    id (subs (str/replace (str (random-uuid)) "-" "") 0 12)
                    by {:by (:id author) :name (if (str/blank? (str (:name author))) (:id author) (str/trim (:name author))) :at now}
                    first-extra (cond-> {} (seq source) (assoc :source source) (mentions-of mentions) (assoc :mentions (mentions-of mentions))
                                  k (assoc :key k) (and ai? (some? cards)) (assoc :cards (cards-of cards)))
                    ms (vec (map-indexed (fn [i m] (message (if (:ai? m) {:id ai :name "AI"} author) (:text m) (if (zero? i) first-extra {})))
                                         turns))]
                (x! (str "INSERT INTO conversations (" cols ", key) VALUES (?,?,?,?,?,?,?,?,?)")
                    id gid (w t) "open" (w by) nil (w ms) now k)
                (reindex! gid id)
                [200 (one gid id)])))))))

(def watch-author "A watch's messages are signed so (loretile.server.watches)." {:id "watch" :name "Watch"})

(defn notify!
  "A WATCH's report (loretile.server.watches) — server code only, never an
   API op, so no client writes one: into conversation `id` of graph `gid`
   when it is still open, else a new conversation on `target` → its id.
   `text` the words (search, agents), `data` what the browser shows in its
   own words ({:what :ref :title :added [≤ 30 ids] :removed [≤ 30 ids] :added-count
   :removed-count :named {id title}}, or {:ended why} / {:problem why}),
   `mentions` who is told. Nothing when the graph is gone or holds
   `max-per-graph` conversations already (logged) → the conversation's id or nil."
  [gid {:keys [id target text data mentions]}]
  (locking wlock
    (when (graphs/exists? gid)          ; a graph deleted meanwhile takes nothing
    (let [extra (cond-> {:watch data} (mentions-of mentions) (assoc :mentions (mentions-of mentions)))
          m (message watch-author text extra)
          c (when id (one gid id))]
      (if (and c (= "open" (:status c)) (< (count (:messages c)) max-messages))
        (do (x! "UPDATE conversations SET messages=?, changed=? WHERE graph=? AND id=?"
                (w (conj (:messages c) m)) (System/currentTimeMillis) gid (str id))
            (reindex! gid id)
            id)
        (if (full-graph? gid)
          (do (log "watch report not written: graph" gid "holds" max-per-graph "conversations") nil)
          (let [now (System/currentTimeMillis)
                nid (subs (str/replace (str (random-uuid)) "-" "") 0 12)]
            (x! (str "INSERT INTO conversations (" cols ") VALUES (?,?,?,?,?,?,?,?)")
                nid gid (w (target-of target)) "open" (w {:by (:id watch-author) :name (:name watch-author) :at now}) nil (w [m]) now)
            (reindex! gid nid)
            nid)))))))

(defn- changed!
  "Conversation `id` of `gid` through `f` (the stored one → the new one, or
   [status body] to refuse), under the write lock → [status conversation]."
  [gid id f]
  (locking wlock
    (if-let [c (one gid id)]
      (let [c2 (f c)]
        (if (vector? c2)
          c2
          (do (x! "UPDATE conversations SET status=?, resolved=?, messages=?, changed=? WHERE graph=? AND id=?"
                  (:status c2) (some-> (:resolved c2) w) (w (:messages c2)) (System/currentTimeMillis) gid (str id))
              (reindex! gid id)
              [200 (one gid id)])))
      [404 {:error (str "no conversation " id " of " gid)}])))

(def ^:private full [409 {:error (str "at most " max-messages " messages in a conversation: start another")}])

(defn post!
  "Message `text` by `author` into conversation `id` → [status conversation].
   `ai`: the assistant's answer, asked for by `author`, with the change
   `cards` it proposes (a person accepts or discards each: `decide!`)."
  [gid {:keys [id text author mentions cards] ai? :ai}]
  (or (when-let [p (or (author-problem author) (text-problem text)
                       (when (and (some? cards) (not (and ai? (cards-of cards))))
                         cards-problem))]
        (refused p))
      (changed! gid id (fn [c] (if (>= (count (:messages c)) max-messages)
                                 full
                                 (update c :messages conj
                                         (message (if ai? {:id ai :name "AI"} author) text
                                                  (cond-> {}
                                                    (mentions-of mentions) (assoc :mentions (mentions-of mentions))
                                                    (and ai? (some? cards)) (assoc :cards (cards-of cards))))))))))

(defn decide!
  "Change card `card` of message `message` in conversation `id` accepted or
   discarded (`status`) by `author` — `change` the id of the change event an
   accept writes — with `text`, the note of it, said by them → [status
   conversation]. A card is decided ONCE, atomically (the write lock): it is
   the CLAIM a browser makes BEFORE it writes the change, so two people
   pressing Accept write it once — the second gets 409 with who decided it
   (`decided` accepted|discarded, `by-name`) and writes nothing. A write the
   graph then refuses gives the card back (`release!`)."
  [gid {:keys [id card status change author text] mid :message}]
  (or (when-let [p (or (author-problem author) (text-problem text)
                       (when-not (#{"accepted" "discarded"} status) "status: accepted or discarded"))]
        (refused p))
      (changed! gid id
                (fn [c]
                  (let [i (first (keep-indexed (fn [i m] (when (= mid (:id m)) i)) (:messages c)))
                        j (when i (first (keep-indexed (fn [j x] (when (= card (:id x)) j)) (get-in c [:messages i :cards]))))]
                    (cond
                      (nil? j) [404 {:error (str "no card " card " in message " mid)}]
                      (get-in c [:messages i :cards j :status])
                      (let [{d :status n :name} (get-in c [:messages i :cards j])]
                        [409 {:error (str "card " card " is decided already") :decided d :by-name n}])
                      (>= (count (:messages c)) max-messages) full
                      :else
                      (let [note (message author text {})]
                        (-> c
                            (update-in [:messages i :cards j] merge
                                       (cond-> {:status status :by (:id author) :at (System/currentTimeMillis) :note (:id note)
                                                :name (or (not-empty (str/trim (str (:name author)))) (:id author))}
                                         (string? change) (assoc :change (subs change 0 (min 128 (count change))))))
                            (update :messages conj note)))))))))

(defn release!
  "Card `card` of message `message` in conversation `id` given back — its
   accept by `author` (claimed with `change`) was refused by the graph — so
   it can be tried again: undecided, the note its claim added taken out.
   Only the claim's own: by `author`, with that `change` → [status
   conversation]; 409 otherwise."
  [gid {:keys [id card change author] mid :message}]
  (or (some-> (author-problem author) refused)
      (changed! gid id
                (fn [c]
                  (let [i (first (keep-indexed (fn [i m] (when (= mid (:id m)) i)) (:messages c)))
                        j (when i (first (keep-indexed (fn [j x] (when (= card (:id x)) j)) (get-in c [:messages i :cards]))))
                        k (when j (get-in c [:messages i :cards j]))]
                    (if (and k (= "accepted" (:status k)) (= (:id author) (:by k)) (= (some-> change str) (:change k)))
                      (-> c
                          (update-in [:messages i :cards j] dissoc :status :by :name :at :change :note)
                          (update :messages (fn [ms] (vec (remove #(= (:note k) (:id %)) ms)))))
                      [409 {:error (str "card " card " is not this accept's to give back")}]))))))

(defn resolve!
  "Conversation `id` resolved by `author`, with an optional `note` and the id
   of the `change` event it led to → [status conversation]."
  [gid {:keys [id author note change]}]
  (or (when-let [p (or (author-problem author)
                       (when (and (some? note) (text-problem note)) (text-problem note)))]
        (refused p))
      (changed! gid id (fn [c] (assoc c :status "resolved"
                                      :resolved (cond-> {:by (:id author) :name (or (not-empty (str/trim (str (:name author)))) (:id author))
                                                         :at (System/currentTimeMillis)}
                                                  (seq note) (assoc :note (str/trim note))
                                                  (string? change) (assoc :change (subs change 0 (min 128 (count change))))))))))

(defn reopen!
  "Conversation `id` open again → [status conversation]."
  [gid {:keys [id author]}]
  (or (some-> (author-problem author) refused)
      (changed! gid id #(assoc % :status "open" :resolved nil))))

(defn api
  "POST /api/graph/conversations {:graph :op …} → [status body]: op list
   (the default; `listed`'s filters), search {query status? scope: graph|all
   node-ids? …} (`listed` with `q`: best first, each with its :match), get
   {id}, people {q? — the «@» completion: `mentionable`; node — `named-in`}, start, post, decide, release, resolve, reopen. `visible?`:
   the graphs a search of every graph may name (`listed`)."
  [gid {:keys [op id query scope] :as b} & [visible? directory]]
  (case (or (some-> op name) "list")
    "list" [200 (listed (assoc (select-keys b [:status :mine :mentioned :target :node :node-ids :q :limit]) :graph gid))]
    "search" (if (str/blank? (str query))
               (refused "query: what to find")
               [200 (listed (assoc (select-keys b [:status :mine :mentioned :node :node-ids :limit])
                                   :q (str query) :graph (when-not (= "all" scope) gid) :visible? visible?))])
    "get" (if-let [c (fetch gid id)] [200 c] [404 {:error (str "no conversation " id)}])
    ;; with `q`: the «@» completion (`mentionable`; `directory` from main, sign-in on)
    "people" [200 (cond (contains? b :q) (mentionable gid (:q b) directory)
                        (contains? b :node) (named-in gid (str (:node b)))
                        :else (people gid))]
    "start" (start! gid b)
    "post" (post! gid b)
    "resolve" (resolve! gid b)
    "reopen" (reopen! gid b)
    "decide" (decide! gid b)
    "release" (release! gid b)
    [400 {:error "op: list, search, get, people, start, post, decide, release, resolve or reopen"}]))

(defn stamp
  "What changes when any conversation of any graph does — how many there
   are and the latest write — for a browser's poll: asked every 10 s, the
   lists are fetched again only when it moved. Of the graphs `visible?` lets
   the asker view (default every one): activity elsewhere is not theirs to see."
  [& [visible?]]
  (let [per (filter #((or visible? any?) (first %)) (q "SELECT graph, count(*), max(changed) FROM conversations GROUP BY graph"))]
    (str (reduce + 0 (map second per)) ":" (reduce max 0 (keep #(nth % 2) per)))))

(defn- unanswered
  "{person → {:id :graph :target :author :name :at}} of a conversation: the
   latest message naming them («@») — those left out who wrote in it since."
  [{:keys [id graph target messages]}]
  (reduce (fn [m {:keys [author name at mentions]}]
            (dissoc (reduce #(assoc %1 %2 {:id id :graph graph :target target :author author :name name :at at}) m mentions) author))
          {} messages))

;; [rows written when asked, {id [changed `unanswered`]}, a delay of {person → [theirs, the longest waiting first]}]
(defonce ^:private open-kept (atom nil))

(defn- open-unanswered
  "{person → [`unanswered`]} over every open conversation, kept in memory: with
   nothing written since the last ask it costs nothing, else only what changed
   is read. ponytail: after a write every open one's id is looked at, some 30
   ms per 10 000."
  []
  (let [n (ffirst (q "SELECT total_changes()"))   ; SQLite's own count: one connection writes here
        now? #(= n (first @open-kept))]
    (when-not (now?)
      (locking open-kept   ; many ask at once after a start: one reads
        (when-not (now?)
          (let [was (second @open-kept)
                ids (q "SELECT id, changed FROM conversations WHERE status='open'")
                moved (into {} (for [part (partition-all 200 (for [[id changed] ids :when (not= changed (first (get was id)))] id))
                                     [id :as row] (q (str "SELECT " cols " FROM conversations WHERE id IN (SELECT value FROM json_each(?))") (w part))]
                                 [id [(peek row) (passed-over (str "conversation " id ": whom it waits for") #(unanswered (->conv row)))]]))
                open (into {} (for [[id] ids] [id (or (moved id) (get was id))]))]
            (reset! open-kept [n open (delay (update-vals (group-by key (mapcat (comp second val) open)) #(sort-by :at (map val %))))])))))
    @(peek @open-kept)))

(defn waiting
  "The OPEN conversations of the graphs `visible?` lets them view that wait for
   person `me`: the latest message naming them is later than their own last
   one. The longest waiting first, at most `n` (`unanswered`); one that does
   not read back hides no other."
  [me visible? n]
  (take n (filter (comp visible? :graph) (get (open-unanswered) me))))

(defn index-all!
  "Every conversation not in the search index yet — a database from before
   it, the migration's — indexed, once (idempotent: the indexed are left);
   and one indexed before «ё» was folded (its rows still hold one) again.
   → how many."
  []
  (let [unfolded (set (map first (q "SELECT DISTINCT conv FROM conversations_fts WHERE title GLOB '*[ёЁ]*' OR text GLOB '*[ёЁ]*' OR name GLOB '*[ёЁ]*'")))
        done (remove unfolded (set (map first (q "SELECT conv FROM conversations_fts WHERE msg=''"))))
        done (set done)
        todo (remove (comp done second) (q "SELECT graph, id FROM conversations"))]
    (doseq [[gid id] todo] (passed-over (str "conversation " id " of graph " gid ": its search index") #(locking wlock (some-> (fetch gid id) index!))))
    (when (seq todo) (log (count todo) "conversations indexed for search"))
    (count todo)))

;; --- expert questions become conversations (once per graph) --------------------------

(defn- questions-of
  "The expert questions in graph `gid`'s log, in the order raised: [{:node
   :question :by :at :answer? {:by :at :text}}]."
  [st gid]
  (->> (for [[_ es] (events/batches st gid) e es [op id p] (:ops e) :when (= :node-set op)] [e id p])
       (reduce (fn [qs [e id p]]
                 (cond
                   (= :question (:is p)) (assoc qs id {:node (:concept-id p) :question (:question p)
                                                       :by (:ev/actor e) :at (:ev/ts e) :n (count qs)})
                   (and (contains? qs id) (seq (str (:answer p))))
                   (assoc-in qs [id :answer] {:by (:ev/actor e) :at (:ev/ts e) :text (str (:answer p))})
                   :else qs))
               {})
       vals (sort-by :n)))

(defn- names-in "The authors' names graph `gid`'s log holds (ops/name-author)." [st gid]
  (into {} (for [[_ es] (events/batches st gid) e es [op p] (:ops e) :when (and (= :graph-set op) (map? (:authors p)))] (:authors p))))

(defn migrate!
  "Every graph not migrated yet: each expert question in its log (ops/
   raise-question) an open conversation on its node — the question the
   assistant's first message, opened by who kept it; an answered one gets
   the answer as a second message and is resolved by who answered. Marked in
   `conversations_migrated`, in the same transaction: once per graph.
   → {gid n-conversations} for the graphs that had questions."
  []
  (let [st (graphs/event-store)
        done (set (map first (q "SELECT graph FROM conversations_migrated")))]
    (into {}
          (for [gid (events/graph-ids st) :when (not (done gid))
                :let [qs (passed-over (str "graph " gid ": its questions, to become conversations")
                                      #(vec (when (seq (pq "SELECT 1 FROM events WHERE graph=? AND body LIKE '%:is :question%' LIMIT 1" gid))
                                              (questions-of st gid))))]
                :when qs]
            (let [names (when (seq qs) (names-in st gid))
                  nm #(let [n (get names %)] (if (str/blank? (str n)) % n))]
              (cs/transact! (fn []
                                  (doseq [{:keys [node question by at answer]} qs :when (and (seq node) (seq question))]
                                    (let [m1 {:id (subs (str/replace (str (random-uuid)) "-" "") 0 12) :author ai :name "AI" :at (or at 0) :text question}
                                          m2 (when answer {:id (subs (str/replace (str (random-uuid)) "-" "") 0 12) :author (:by answer)
                                                           :name (nm (:by answer)) :at (or (:at answer) 0) :text (:text answer)})]
                                      (x! (str "INSERT INTO conversations (" cols ") VALUES (?,?,?,?,?,?,?,?)")
                                          (subs (str/replace (str (random-uuid)) "-" "") 0 12) gid (w {:kind "node" :id node})
                                          (if answer "resolved" "open") (w {:by by :name (nm by) :at (or at 0)})
                                          (when answer (w {:by (:by answer) :name (nm (:by answer)) :at (or (:at answer) 0)}))
                                          (w (if m2 [m1 m2] [m1])) (or (:at answer) at 0))))
                                  (x! "INSERT OR IGNORE INTO conversations_migrated (graph, at) VALUES (?,?)" gid (System/currentTimeMillis))
                                  nil))
              (when (seq qs) (log "graph" gid ":" (count qs) "expert questions became conversations"))
              [gid (count qs)])))))

;; --- out of the projection's file, once (E19) ----------------------------------------

(defn moved!
  "Conversations a file from before E19 kept in the projection's file moved
   into their own database, once, at start: the rows, `conversations_migrated`
   and the messages' vectors copied (INSERT OR IGNORE: a move a crash cut
   short runs again), every row checked there, only then the old tables
   dropped; `index-all!` makes the index again. Every start also sweeps the
   conversations of a deleted graph (a crash between the two files' deletes).
   → how many moved, or nil when there was nothing to move."
  []
  (let [p (do (graphs/event-store) @graphs/db)
        has? #(seq (proj/rows p "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?" %))
        deleted (events/deleted-ids (graphs/event-store))]
    (doseq [[gid] (q "SELECT DISTINCT graph FROM conversations") :when (deleted gid)] (cs/forget-graph! gid))
    (when (has? "conversations")
      (let [old (proj/rows p (str "SELECT " cols " FROM conversations"))
            done (when (has? "conversations_migrated") (proj/rows p "SELECT graph, at FROM conversations_migrated"))
            hashes (distinct (for [row old [i m] (map-indexed vector (passed-over (str "conversation " (first row) ": its vectors") #(r (nth row 6)))) :when (< i embed-cap)]
                               (gs/text-hash (embed-text (:text m)))))
            vecs (mapcat #(apply proj/rows p (str "SELECT hash, model, vec FROM vectors WHERE hash IN ("
                                                  (str/join "," (repeat (count %) "?")) ")") %)
                         (partition-all 500 hashes))]
        (cs/transact! (fn []
                        (doseq [row old] (apply x! (str "INSERT OR IGNORE INTO conversations (" cols ") VALUES (?,?,?,?,?,?,?,?)") row))
                        (doseq [row done] (apply x! "INSERT OR IGNORE INTO conversations_migrated (graph, at) VALUES (?,?)" row))
                        (doseq [row vecs] (apply x! "INSERT OR IGNORE INTO vectors (hash, model, vec) VALUES (?,?,?)" row))
                        nil))
        (let [here (set (map first (q "SELECT id FROM conversations")))
              lost (remove #(here (first %)) old)]
          (when (seq lost)
            (throw (ex-info (str (count lost) " conversations missing from their database after the move: the old tables kept") {})))
          (proj/transact! p #(do (doseq [t ["conversations_fts" "conversations" "conversations_migrated"]]
                                   (proj/exec! p (str "DROP TABLE IF EXISTS " t)))
                                 nil))
          (log (count old) "conversations moved into their own database")
          (count old))))))
