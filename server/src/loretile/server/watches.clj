(ns loretile.server.watches
  "WATCHES (wiki/Views.md § Watches, 2026-12-19): a person watches a saved
   VIEW or a competency QUESTION of a graph; when what it shows changes — a
   node comes in, a node goes — they are told in a conversation (one per
   watch while it stays open: on the view, or on the graph for a question),
   mentioned in it. Kept in the `watches` table beside the graph (never in
   its events): what the watch showed when last checked (`last_ids`) and up
   to which event (`last_seq`).

   Checked by ONE background loop (`start!`): every `interval-ms` it reads
   the head of each graph that has watches, and re-runs only the watches of
   a graph that moved on since — no write path is touched, a crash loses
   nothing (the table holds where each stood), and a burst of edits is one
   check."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.query :as query]
            [loretile.server.conversations :as conversations]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log passed-over]]
            [loretile.server.projection :as proj]
            [loretile.server.scenes :as scenes]))

(def interval-ms "How often the loop looks for graphs that moved on." 5000)
(def named-cap "Nodes named in one report, of those that came and of those that went, at most each (the counts say the rest)." 30)
(def result-cap "The most nodes a watch follows: past it, the watch says so instead of guessing what changed." 20000)
(def quiet-ms "A watch reports at most once in this long: a burst of edits is one report." 60000)
(def per-person "Watches one person may keep in one graph." 200)

(defn- db [] (graphs/event-store) @graphs/db)
(defn- q [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/rows d sql ps))))
(defn- x! [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/exec! d sql ps))))

(def ^:private cols "id, graph, kind, ref, owner, owner_name, last_ids, last_seq, conversation, created, problem, reported, report, line")

(def reports
  "What a watch reports (2026-12-20): `nodes` — a node comes in or goes;
   `changes` — that, and a node in it changes what it says; `count` — the
   number of its nodes crosses a line {op n} (more than 5 …), each crossing once."
  #{"nodes" "changes" "count"})

(def ^:private line-ops {">" > ">=" >= "<" < "<=" <=})

(defn- ->watch [[id graph kind ref owner owner-name last-ids last-seq conversation created problem reported report line]]
  {:id id :graph graph :kind kind :ref ref :owner owner :owner-name owner-name
   :last-ids (some-> last-ids (json/read-str)) :last-seq last-seq :conversation conversation :created created
   :problem problem :reported reported :report (or report "nodes")
   :line (some-> line (json/read-str :key-fn keyword))})

(defn- holds? "Does a count of `n` stand past watch line `line` {op n}?" [{:keys [op] :as line} n]
  ((line-ops op) n (:n line)))

(defn- one [id] (some-> (first (q (str "SELECT " cols " FROM watches WHERE id=?") (str id))) ->watch))

(defn of-graph "Graph `gid`'s watches." [gid]
  (mapv ->watch (q (str "SELECT " cols " FROM watches WHERE graph=? ORDER BY created, id") gid)))

(defn listed
  "What person `owner` (an author id) watches in graph `gid`: [{:id :kind :ref :problem? …}]."
  [gid owner]
  (vec (for [w (of-graph gid) :when (= owner (:owner w))] (dissoc w :last-ids :last-seq))))

;; --- what a watch shows --------------------------------------------------------------

(defn- question [gid ref] (get-in (graphs/part-kg gid []) [:cqs ref]))

(defn- tile
  "Home tile `ref` (loretile.server.home — read here by its table, home
   requiring this ns): {:query :title} of graph `gid`, or nil."
  [gid ref]
  (when-let [[[g text title]] (not-empty (q "SELECT graph, query, title FROM tiles WHERE id=?" ref))]
    (when (and text (= gid g)) {:query text :title (or title text)})))

(defn- moves-alone?
  "Does what `recipe` / `query` shows change without an edit? A search by
   meaning does (vectors arrive in the background, the model may change):
   a watch on it would report noise."
  [recipe query]
  ;; every view is a query: its parts read back as steps (`query/steps-of`)
  (some #(= "find" (:step %)) (mapcat query/steps-of (keep identity (cons query (keep :text recipe))))))

(defn shown
  "What watch `w` shows now on graph `gid`, COMPLETE up to `result-cap` →
   {:ids [node …] :title} or {:gone msg} (the view or question no longer
   exists: the watch ends) or {:problem msg} (it no longer reads, finds
   nothing for a reason, or has more nodes than a watch follows)."
  [gid {:keys [kind ref]}]
  (let [complete (fn [{:keys [ids problems truncated]} title]
                   (cond (seq problems) {:problem (str/join "; " problems)}
                         truncated {:problem (str "more than " result-cap " nodes: narrow it to watch it")}
                         :else {:ids ids :title title}))]
    (case kind
      "view" (let [v (scenes/saved-view ref)]
               ;; a view of THIS graph only: an id of another graph's view is no view here
               (if (and v (= gid (:graph v)))
                 (complete (scenes/result gid (:recipe v) result-cap) (:title v))
                 {:gone (str "no view " ref)}))
      "question" (if-let [cq (question gid ref)]
                   (if (:query cq)
                     (let [{:keys [ids info]} (scenes/run-query gid (:query cq) {:cap result-cap})]
                       (complete {:ids ids :problems (:problems info) :truncated (:truncated info)} (:question cq)))
                     (if-let [check (graphs/cq-check gid (fold/profile (graphs/part-kg gid [])) cq result-cap)]
                       (complete {:ids (:gaps check) :truncated (> (- (:asked check) (:answered check)) result-cap)} (:question cq))
                       {:problem "a question no pattern or query checks: a person judges it"}))
                   {:gone (str "no question " ref)})
      "tile" (if-let [{:keys [query title]} (tile gid ref)]
               (let [{:keys [ids info]} (scenes/run-query gid query {:cap result-cap})]
                 (complete {:ids ids :problems (:problems info) :truncated (:truncated info)} title))
               {:gone (str "no tile " ref)}))))

;; --- watching ------------------------------------------------------------------------

(defonce ^:private wlock (Object.))   ; one watch per person and thing: checked and made at once

(defn watch!
  "Person `author` {id name} watches the view, question or Home tile `ref` (`kind`
   \"view\" | \"question\" | \"tile\") of graph `gid` → [status watch]: what it shows now
   is where it starts (no report for what was already there). `report` what
   it reports (`reports`, nodes when left out) and, for a count, `line` {op
   n}. Once per person and thing (a second watch answers the first — with
   another report or line, the first changed to it, starting again from now;
   the table's unique key holds it); at most `per-person` a graph; never a
   search by meaning."
  [gid {:keys [kind ref author report line]}]
  (let [owner (str (:id author))
        report (or report "nodes")
        line (when (= "count" report) {:op (:op line) :n (:n line)})]
    (cond
      (not (#{"view" "question" "tile"} kind)) [400 {:error "kind: view, question or tile"}]
      (not (reports report)) [400 {:error "report: nodes, changes or count"}]
      (and line (not (and (line-ops (:op line)) (integer? (:n line)) (<= 0 (:n line) result-cap))))
      [400 {:error (str "line: {op: > | >= | < | <=, n: 0 to " result-cap "}")}]
      (not (and (string? ref) (<= 1 (count ref) 128))) [400 {:error "ref: the view's or the question's id"}]
      (not (re-matches #"[A-Za-z0-9._-]{1,64}" owner)) [400 {:error "author: {id, name}"}]
      (#{"watch" "assistant"} owner) [400 {:error "author: a person"}]
      (not (graphs/exists? gid)) [404 {:error (str "no graph " gid)}]
      (graphs/demo? gid) [403 {:error "an example is read-only: duplicate it to watch it"}]
      :else
      (locking wlock
        (let [mine (filter #(= owner (:owner %)) (of-graph gid))]
          (if-let [was (some #(when (and (= kind (:kind %)) (= ref (:ref %))) %) mine)]
            (if (and (= report (:report was)) (= line (:line was)))
              [200 (dissoc was :last-ids)]
              ;; another report or line: the same watch, starting again from now
              (let [head (graphs/head gid) {:keys [ids problem gone]} (shown gid {:kind kind :ref ref})]
                (if (or problem gone)
                  [400 {:error (or problem gone)}]
                  (do (x! "UPDATE watches SET report=?, line=?, last_ids=?, last_seq=?, problem=NULL WHERE id=?"
                          report (some-> line json/write-str) (json/write-str (vec ids)) head (:id was))
                      [200 (dissoc (one (:id was)) :last-ids)]))))
            (let [v (when (= "view" kind) (scenes/saved-view ref))
                  cq (when (= "question" kind) (question gid ref))
                  tq (when (= "tile" kind) (:query (tile gid ref)))]
              (cond
                (>= (count mine) per-person) [409 {:error (str "at most " per-person " watches in a graph")}]
                (moves-alone? (:recipe v) (or (:query cq) tq)) [400 {:error "a search by meaning changes without an edit: it cannot be watched"}]
                :else
                ;; the head first: a write landing meanwhile is reported, never folded in unseen
                (let [head (graphs/head gid)
                      {:keys [ids problem gone]} (shown gid {:kind kind :ref ref})]
                  (if (or problem gone)
                    [400 {:error (or problem gone)}]
                    (let [id (subs (str/replace (str (random-uuid)) "-" "") 0 12)]
                      (x! (str "INSERT OR IGNORE INTO watches (" cols ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                          id gid kind ref owner (str (:name author)) (json/write-str (vec ids)) head nil (System/currentTimeMillis) nil nil
                          report (some-> line json/write-str))
                      [200 (dissoc (or (one id) (some #(when (and (= kind (:kind %)) (= ref (:ref %)) (= owner (:owner %))) %) (of-graph gid))) :last-ids)])))))))))))

(defn unwatch!
  "Watch `id` of graph `gid` gone → [status body]."
  [gid id]
  (if (pos? (x! "DELETE FROM watches WHERE graph=? AND id=?" gid (str id)))
    [200 {:deleted id}]
    [404 {:error (str "no watch " id)}]))

;; --- the check -------------------------------------------------------------------------

(defn- titles [gid ids]
  (graphs/read-graph gid (fn [db _] (into {} (for [[id _ title] (proj/rows-of db gid ids)] [id title])))))

(defn- report!
  "Watch `w`'s report into its conversation (`conversations/notify!`, the
   owner mentioned); remembers the conversation and when it reported."
  [gid w text data]
  (when-let [cid (conversations/notify!
                  gid {:id (:conversation w)
                       :target (if (= "view" (:kind w)) {:kind "view" :id (:ref w)} {:kind "graph"})
                       :text text :data data :mentions [(:owner w)]})]
    (x! "UPDATE watches SET conversation=?, reported=? WHERE id=?" cid (System/currentTimeMillis) (:id w))))

(defn check!
  "Watch `w` of graph `gid` at head `head`, against what it shows now
   (`now`, `shown`'s answer, run once for every watch of the same thing):
   - gone (the view deleted, the question retired): a last report, the watch ends;
   - a problem: reported ONCE (until it reads again), the watch waits where it stood;
   - nodes came or went: a report — at most once in `quiet-ms` (a burst of
     edits is one report: until then the watch stays where it stood) — and
     the watch moves to `head`. → :gone | :problem | :reported | :quiet | nil."
  [gid w head now]
  (let [{:keys [ids problem gone title]} now]
    (cond
      gone (do (report! gid w (str "the watch ended: " gone) {:what (:kind w) :ref (:ref w) :ended gone})
               (x! "DELETE FROM watches WHERE id=?" (:id w))
               :gone)
      problem (when (not= problem (:problem w))
                (report! gid w (str "the watch cannot follow it: " problem) {:what (:kind w) :ref (:ref w) :problem problem})
                (x! "UPDATE watches SET problem=? WHERE id=?" problem (:id w))
                :problem)
      :else
      (let [was (set (:last-ids w)) is (set ids)
            added (filterv (complement was) ids)
            removed (filterv (complement is) (:last-ids w))
            ;; changes: the nodes in it before and now whose content changed since it last stood
            changed (when (= "changes" (:report w))
                      (let [both (filterv was ids)]
                        (when (seq both)
                          (let [c (graphs/read-graph gid (fn [db _] (scenes/changed-in db gid both (or (:last-seq w) 0))))]
                            (filterv c both)))))
            ;; count: only a crossing of its line, either way
            crossed? (when (= "count" (:report w))
                       (not= (holds? (:line w) (count (:last-ids w))) (holds? (:line w) (count ids))))
            news? (if (= "count" (:report w)) crossed? (or (seq added) (seq removed) (seq changed)))]
        (when (:problem w) (x! "UPDATE watches SET problem=NULL WHERE id=?" (:id w)))
        (cond
          (not news?)
          (do (x! "UPDATE watches SET last_ids=?, last_seq=? WHERE id=?" (json/write-str (vec ids)) head (:id w)) nil)
          (and (:reported w) (< (- (System/currentTimeMillis) (:reported w)) quiet-ms)) :quiet
          :else
          (let [names (titles gid (concat (take named-cap added) (take named-cap removed) (take named-cap changed)))
                words (fn [sign xs] (when (seq xs) (str sign (count xs) ": " (str/join ", " (map #(get names % %) (take named-cap xs))))))
                line (:line w)]
            (x! "UPDATE watches SET last_ids=?, last_seq=? WHERE id=?" (json/write-str (vec ids)) head (:id w))
            ;; the counts whole; the ids and names of the first `named-cap` of each
            (report! gid w (if (= "count" (:report w))
                             (str "«" title "» — " (count ids) " nodes: " (if (holds? line (count ids)) "" "no longer ") (:op line) " " (:n line))
                             (str "«" title "» — " (str/join "; " (remove nil? [(words "+" added) (words "−" removed) (words "~" changed)]))))
                     (cond-> {:what (:kind w) :ref (:ref w) :title title :report (:report w)
                              :added (vec (take named-cap added)) :removed (vec (take named-cap removed))
                              :added-count (count added) :removed-count (count removed) :named names}
                       (= "changes" (:report w)) (assoc :changed (vec (take named-cap changed)) :changed-count (count changed))
                       (= "count" (:report w)) (assoc :count (count ids) :was (count (:last-ids w)) :line line :holds (holds? line (count ids)))))
            :reported))))))

(defn check-graph!
  "Every watch of graph `gid` that stands before its head, checked — each
   watched thing run ONCE however many watch it."
  [gid]
  (when (graphs/exists? gid)
    (let [head (graphs/head gid)
          due (filter #(< (or (:last-seq %) 0) head) (of-graph gid))
          now (memoize (fn [kind ref] (shown gid {:kind kind :ref ref})))]
      (doseq [w due]
        (try (check! gid w head (now (:kind w) (:ref w)))
             (catch Exception e (log "watch" (:id w) "of" gid "not checked:" (ex-message e))))))))

(defonce ^:private loop-started (atom false))

(defn start!
  "The background loop (once): every `interval-ms`, each graph with watches checked."
  []
  (when (compare-and-set! loop-started false true)
    (Thread/startVirtualThread
     (fn []
       (loop []
         (Thread/sleep (long interval-ms))
         (try
           (doseq [[gid] (q "SELECT DISTINCT graph FROM watches")]
             (passed-over (str "graph " gid ": its watches") #(check-graph! gid)))
           (catch Throwable e (log "watches: the check failed:" (ex-message e))))
         (recur))))))

(defn api
  "POST /api/graph/watches {graph op …}: op list {owner} · watch {kind ref
   author report? line?} · unwatch {id} → [status body]."
  [gid {:keys [op owner id] :as b}]
  (case op
    "list" [200 (listed gid (str owner))]
    "watch" (watch! gid b)
    "unwatch" (unwatch! gid id)
    [400 {:error "op: list | watch | unwatch"}]))
