(ns loretile.server.conversations
  "Conversations (wiki/Code.md § Conversations): people talking about an
   entity of a graph — a node, a link, a piece of material, a test question,
   a saved view, the graph itself. A conversation is OPEN or RESOLVED and
   holds its messages, append only. It is not knowledge: it lives in the
   `conversations` table beside the graph (made by loretile.server.events,
   gone with the graph) — never in its events, so a graph's log, export and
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
   conversations once per graph at start (`migrate!`)."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.profile :as profile]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.server.projection :as proj]))

(def max-text "characters in one message" 4000)
(def max-messages "messages in one conversation" 500)
(def max-per-graph "conversations of one graph" 10000)
(def ai "the assistant's author id" "assistant")

(defn- db [] (graphs/event-store) @graphs/db)   ; the store made: its tables with it
(defn- q [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/rows d sql ps))))
(defn- x! [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/exec! d sql ps))))
(defn- w [x] (json/write-str x :escape-unicode false))
(defn- r [s] (when s (json/read-str s :key-fn keyword)))

;; ponytail: one lock for every conversation write (a read-modify-write of the
;; messages); per-conversation locks if people ever wait on it
(def ^:private wlock (Object.))

(def ^:private cols "id, graph, target, status, opened, resolved, messages, changed")

(defn- ->conv [[id graph target status opened resolved messages changed]]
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

(defn- annotated
  "Graph `gid`'s conversations `cs`, each with `:title` — what it is about in
   words (a link «A → reads as → B») — and `:removed` when that is gone."
  [gid cs]
  (let [ids (distinct (remove nil? (mapcat (comp anchors :target) cs)))
        kg (when (graphs/exists? gid) (graphs/part-kg gid ids))
        title #(get-in kg [:concepts % :title])
        views (into {} (when (some #(= "view" (get-in % [:target :kind])) cs)
                         (q "SELECT id, title FROM views WHERE graph=?" gid)))]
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
        (cond-> (assoc c :title t) (not there?) (assoc :removed true))))))

(defn fetch "Conversation `id` of graph `gid` with its :title (and :removed), or nil." [gid id]
  (some->> (one gid id) vector (annotated gid) first))

(defn- mine? [actor {:keys [opened messages]}]
  (or (= actor (:by opened)) (some #(= actor (:author %)) messages)))

(defn- mentions? [actor {:keys [messages]}]
  (some #(some #{actor} (:mentions %)) messages))

(defn- low [s] (str/lower-case (str s)))

(defn listed
  "Conversations — of graph `graph`, or of every graph — as {:conversations
   [...] :counts {:open :resolved}}: those `mine` (an author id) opened or
   wrote in, those `mentioned` (an author id) is @mentioned in, of `status`
   (\"open\", \"resolved\"; else all), on `target` (exactly), on `node` (it,
   its links, its material), with `q` in a message or the title; open ones
   first, then the latest activity. Each with :title (and :removed). The
   counts are before `status`. At most `limit` (500)."
  [{:keys [graph status mine mentioned target node limit] text :q}]
  (let [rows (if graph
               (q (str "SELECT " cols " FROM conversations WHERE graph=?") graph)
               (q (str "SELECT " cols " FROM conversations")))
        ;; ponytail: filtered in memory — a graph holds hundreds of conversations,
        ;; not millions; SQL filters (json_each) when one holds more
        cs (cond->> (map ->conv rows)
             (seq mine) (filter #(mine? mine %))
             (seq mentioned) (filter #(mentions? mentioned %))
             (map? target) (filter #(= (into {} (remove (comp nil? val)) target) (:target %)))
             (seq node) (filter #(some #{node} (anchors (:target %)))))
        cs (mapcat (fn [[gid xs]] (annotated gid xs)) (group-by :graph cs))
        cs (if (str/blank? text)
             cs
             (let [t (low text)]
               (filter (fn [c] (or (str/includes? (low (:title c)) t)
                                   (some #(str/includes? (low (:text %)) t) (:messages c)))) cs)))
        counts (merge {:open 0 :resolved 0} (update-keys (frequencies (map :status cs)) keyword))]
    {:conversations (->> (if (#{"open" "resolved"} status) (filter #(= status (:status %)) cs) cs)
                         (sort-by (juxt #(if (= "open" (:status %)) 0 1) #(- (:changed %))))
                         (take (if (integer? limit) (min limit 500) 500)) vec)
     :counts counts}))

(defn people
  "Who can be @mentioned in graph `gid`: those who wrote in its conversations
   and the graph's named authors (`author-named`) — [{:id :name}] by name, the
   assistant aside."
  [gid]
  (let [said (for [[m] (q "SELECT messages FROM conversations WHERE graph=?" gid) x (r m)] [(:author x) (:name x)])
        named (:authors (graphs/heads gid))]
    (->> (concat said named)
         (reduce (fn [acc [id n]] (cond-> acc (and (seq id) (not= ai id) (seq (str/trim (str n)))) (assoc id (str/trim (str n))))) {})
         (map (fn [[id n]] {:id id :name n}))
         (sort-by (comp low :name)) vec)))

;; --- writing ------------------------------------------------------------------------

(defn- refused [why] [400 {:error why}])

(defn- author-problem [{:keys [id name]}]
  (cond (not (and (string? id) (<= 1 (count id) 64))) "author: {id (1–64 characters), name}"
        (and (some? name) (not (and (string? name) (<= (count name) 100)))) "author name: at most 100 characters"))

(defn- text-problem [text]
  (cond (not (string? text)) "text: what is said"
        (str/blank? text) "text: what is said"
        (> (count text) max-text) (str "text: at most " max-text " characters")))

(defn- mentions-of [ms] (when (sequential? ms) (not-empty (vec (distinct (filter #(and (string? %) (<= 1 (count %) 64)) (take 20 ms)))))))

(defn- message [{:keys [id name]} text extra]
  (merge {:id (subs (str/replace (str (random-uuid)) "-" "") 0 12) :author id
          :name (if (str/blank? (str name)) id (str/trim name)) :at (System/currentTimeMillis)
          :text (str/trim text)}
         extra))

(defn- target-of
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

(defn- target-problem
  "Why a conversation cannot start on target `t` of graph `gid`, or nil."
  [gid {:keys [kind id from type to node] :as t}]
  (if (nil? t)
    "target: {kind: node|edge|object|item|view|graph, id | from type to, node (material and questions)}"
    (when-not (case kind
                "graph" true
                "view" (seq (q "SELECT 1 FROM views WHERE graph=? AND id=?" gid id))
                (let [kg (graphs/part-kg gid (anchors t))]
                  (case kind
                    "node" (get-in kg [:concepts id])
                    "edge" (some #(and (= from (:from %)) (= type (name (:type %))) (= to (:to %))) (:edges kg))
                    "object" (= node (get-in kg [:objects id :concept-id]))
                    "item" (= node (get-in kg [:items id :primary-concept-id])))))
      (str "no such " kind " in " gid))))

(def ^:private card-kinds #{"node" "link" "edit" "remove" "unlink"})

(defn- cards-of
  "The change cards an assistant's message proposes, as stored: maps with a
   string `id` and a `kind` (node, link, edit, remove, unlink), at most 20,
   undecided (no `status`) — or nil when `cs` holds none or is too long."
  [cs]
  (let [cs (when (sequential? cs)
             (vec (for [c (take 20 cs) :when (and (map? c) (string? (:id c)) (<= 1 (count (:id c)) 64)
                                                  (card-kinds (some-> (:kind c) name)))]
                    (dissoc c :status :by :name :at :change))))]
    (when (and (seq cs) (<= (count (w cs)) (* 2 max-text))) cs)))

(defn- key-of [k] (when (and (string? k) (seq k)) (subs k 0 (min 300 (count k)))))

(defn- keyed
  "The conversation of graph `gid` whose first message carries key `k` (a
   reading's question or held item, started once), or nil."
  [gid k]
  (some #(when (= k (:key (first (:messages %)))) %)
        (map ->conv (q (str "SELECT " cols " FROM conversations WHERE graph=?") gid))))

(defn start!
  "A conversation on `target` of graph `gid`, its first message `text` by
   `author` {id name} (`ai`: the assistant's words — a question a reading
   raised — kept by `author`; `source`: the document passage it came from)
   → [status conversation-or-{:error}]. `messages` [{text ai?}] instead of
   `text`: a transcript (an assistant chat shared with the team), the first
   its first message. `key`: started once — while a conversation of the graph
   whose first message carries the same key exists, that one is the answer."
  [gid {:keys [target text author source mentions messages] ai? :ai k :key}]
  (let [t (target-of target)
        k (key-of k)
        turns (if (sequential? messages)
                (vec (for [m (take 40 messages) :when (map? m)] {:text (:text m) :ai? (true? (:ai m))}))
                [{:text text :ai? ai?}])]
    (or (when-let [p (or (author-problem author)
                         (when (empty? turns) "messages: [{text, ai?}]")
                         (some (comp text-problem :text) turns)
                         (when (and (some? source) (not (and (string? source) (<= (count source) max-text))))
                           (str "source: at most " max-text " characters")))]
          (refused p))
        (when-not (graphs/exists? gid) [404 {:error (str "no graph " gid)}])
        (when-let [p (target-problem gid t)] (refused p))
        (locking wlock
          (if-let [was (when k (keyed gid k))]
            [200 was]
            (if (>= (or (ffirst (q "SELECT count(*) FROM conversations WHERE graph=?" gid)) 0) max-per-graph)
              [409 {:error (str "at most " max-per-graph " conversations per graph")}]
              (let [now (System/currentTimeMillis)
                    id (subs (str/replace (str (random-uuid)) "-" "") 0 12)
                    by {:by (:id author) :name (if (str/blank? (str (:name author))) (:id author) (str/trim (:name author))) :at now}
                    first-extra (cond-> {} (seq source) (assoc :source source) (mentions-of mentions) (assoc :mentions (mentions-of mentions))
                                  k (assoc :key k))
                    ms (vec (map-indexed (fn [i m] (message (if (:ai? m) {:id ai :name "AI"} author) (:text m) (if (zero? i) first-extra {})))
                                         turns))]
                (x! (str "INSERT INTO conversations (" cols ") VALUES (?,?,?,?,?,?,?,?)")
                    id gid (w t) "open" (w by) nil (w ms) now)
                [200 (one gid id)])))))))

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
                         "cards: the assistant's, [{id, kind: node|link|edit|remove|unlink, …}], at most 20"))]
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
   accept wrote — with `text`, the note of it, said by them → [status
   conversation]. A card is decided once."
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
                      (get-in c [:messages i :cards j :status]) [409 {:error (str "card " card " is decided already")}]
                      (>= (count (:messages c)) max-messages) full
                      :else
                      (-> c
                          (update-in [:messages i :cards j] merge
                                     (cond-> {:status status :by (:id author) :at (System/currentTimeMillis)
                                              :name (or (not-empty (str/trim (str (:name author)))) (:id author))}
                                       (string? change) (assoc :change (subs change 0 (min 128 (count change))))))
                          (update :messages conj (message author text {})))))))))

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
   (the default; `listed`'s filters), get {id}, people, start, post, resolve,
   reopen."
  [gid {:keys [op id] :as b}]
  (case (or (some-> op name) "list")
    "list" [200 (listed (assoc (select-keys b [:status :mine :mentioned :target :node :q :limit]) :graph gid))]
    "get" (if-let [c (fetch gid id)] [200 c] [404 {:error (str "no conversation " id)}])
    "people" [200 (people gid)]
    "start" (start! gid b)
    "post" (post! gid b)
    "resolve" (resolve! gid b)
    "reopen" (reopen! gid b)
    "decide" (decide! gid b)
    [400 {:error "op: list, get, people, start, post, decide, resolve or reopen"}]))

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
  (let [st (graphs/event-store) d (db)
        done (set (map first (q "SELECT graph FROM conversations_migrated")))]
    (into {}
          (for [gid (events/graph-ids st) :when (not (done gid))]
            (let [has? (seq (q "SELECT 1 FROM events WHERE graph=? AND body LIKE '%:is :question%' LIMIT 1" gid))
                  qs (when has? (questions-of st gid))
                  names (when (seq qs) (names-in st gid))
                  nm #(let [n (get names %)] (if (str/blank? (str n)) % n))]
              (proj/transact! d (fn []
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
