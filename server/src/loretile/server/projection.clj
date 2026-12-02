(ns loretile.server.projection
  "The server's graph projection (wiki/Graph-Store.md, milestone 4): one
   SQLite file (the event store's too, loretile.server.events) — nodes and
   edges with their history
   (from_seq/to_seq), FTS5 over current rows, heads, vectors. `reader` is
   the fold's `Reader` over a graph's current rows, so `fold/guard-with` and
   `fold/delta` run against the tables; `apply-changes!` writes what
   `graph-store/changes` computed. No Loretile rule lives here.

   ponytail: one connection behind one lock (SQLite has one writer anyway);
   reads wait behind a write. A read-only WAL connection pool when
   concurrent readers matter."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs])
  (:import (java.nio ByteBuffer ByteOrder)
           (java.security MessageDigest)
           (java.sql Connection DriverManager PreparedStatement ResultSet)))

(def ^:private schema
  ["CREATE TABLE IF NOT EXISTS nodes (graph TEXT, id TEXT, from_seq INTEGER, to_seq INTEGER,
     class TEXT, status TEXT, title TEXT, short TEXT, parent TEXT, text TEXT, text_hash TEXT, data TEXT,
     PRIMARY KEY (graph, id, from_seq))"
   "CREATE UNIQUE INDEX IF NOT EXISTS nodes_now    ON nodes (graph, id)     WHERE to_seq IS NULL"
   "CREATE INDEX        IF NOT EXISTS nodes_parent ON nodes (graph, parent) WHERE to_seq IS NULL"
   ;; a class's nodes (all-of, written-from): without it a guard walked the graph (120 ms at 40k)
   "CREATE INDEX        IF NOT EXISTS nodes_class  ON nodes (graph, class)  WHERE to_seq IS NULL"
   "CREATE INDEX        IF NOT EXISTS nodes_from   ON nodes (graph, from_seq)"
   ;; closed rows only — a plain (graph, to_seq) index is a planner trap (proof finding 1)
   "CREATE INDEX        IF NOT EXISTS nodes_closed ON nodes (graph, to_seq) WHERE to_seq IS NOT NULL"
   "CREATE TABLE IF NOT EXISTS edges (graph TEXT, \"from\" TEXT, type TEXT, \"to\" TEXT, from_seq INTEGER, to_seq INTEGER,
     status TEXT, data TEXT, PRIMARY KEY (graph, \"from\", type, \"to\", from_seq))"
   "CREATE UNIQUE INDEX IF NOT EXISTS edges_now    ON edges (graph, \"from\", type, \"to\") WHERE to_seq IS NULL"
   "CREATE INDEX        IF NOT EXISTS edges_to     ON edges (graph, \"to\")              WHERE to_seq IS NULL"
   "CREATE INDEX        IF NOT EXISTS edges_type   ON edges (graph, type)              WHERE to_seq IS NULL"
   "CREATE INDEX        IF NOT EXISTS edges_fseq   ON edges (graph, from_seq)"
   "CREATE INDEX        IF NOT EXISTS edges_closed ON edges (graph, to_seq) WHERE to_seq IS NOT NULL"
   "CREATE TABLE IF NOT EXISTS discarded (graph TEXT, key TEXT, seq INTEGER, PRIMARY KEY (graph, key))"
   "CREATE TABLE IF NOT EXISTS heads (graph TEXT PRIMARY KEY, seq INTEGER, last_id TEXT, fold TEXT, props TEXT)"
   "CREATE TABLE IF NOT EXISTS vectors (hash TEXT, model TEXT, vec BLOB, PRIMARY KEY (hash, model))"
   ;; three columns, weighted apart by `fts`: the title, the graph's search
   ;; fields (graph-store/search-config), the rest of the node's words
   "CREATE VIRTUAL TABLE IF NOT EXISTS nodes_fts USING fts5(title, fields, text, content='', contentless_delete=1)"
   ;; server only: the embedder's daily spend, so a restart does not reopen the cap
   "CREATE TABLE IF NOT EXISTS spend (day TEXT PRIMARY KEY, tokens INTEGER)"])

(def fold-hash
  "A hash of the fold's sources: a projection written by another fold is rebuilt."
  (delay (let [md (MessageDigest/getInstance "SHA-256")]
           (doseq [f ["loretile/fold.cljc" "loretile/schema.cljc" "loretile/profile.cljc" "loretile/graph_store.cljc"]]
             (.update md (.getBytes ^String (slurp (or (io/resource f) (throw (ex-info (str f " is not on the classpath") {}))))
                                    "UTF-8")))
           (subs (format "%064x" (BigInteger. 1 (.digest md))) 0 16))))

(def ^:private derived
  "The tables the events are projected into — dropped and made again when
   their layout changed; the vectors (keyed by text) and the spend stay, the
   event store's own tables are never touched."
  ["nodes_fts" "nodes" "edges" "discarded" "heads"])

(def schema-hash
  "The tables' layout, hashed: a file written by another layout is remade."
  (let [md (MessageDigest/getInstance "SHA-256")]
    (.update md (.getBytes ^String (str/join "\n" schema) "UTF-8"))
    (subs (format "%064x" (BigInteger. 1 (.digest md))) 0 16)))

(defn open
  "The projection in SQLite file `path` (created with its tables). A file
   whose tables an earlier layout made (`CREATE … IF NOT EXISTS` never
   changes a table: a site's database kept its old search index, and every
   rebuild failed — «table nodes_fts has no column title», 2026-12-02) has
   its derived tables dropped and made again; each graph is then rebuilt
   from its events when it is next read."
  [path]
  (io/make-parents (io/file path))
  (let [c (DriverManager/getConnection (str "jdbc:sqlite:" path))]
    (with-open [s (.createStatement c)]
      (.execute s "PRAGMA journal_mode=WAL")
      (.execute s "PRAGMA synchronous=FULL")   ; the event store lives here too: a batch told «stored» survives a power cut
      (.executeUpdate s "CREATE TABLE IF NOT EXISTS projection_meta (k TEXT PRIMARY KEY, v TEXT)")
      (let [rs (.executeQuery s "SELECT v FROM projection_meta WHERE k='schema'")
            stored (when (.next rs) (.getString rs 1))]
        (.close rs)
        (when (not= stored schema-hash)
          (doseq [t derived] (.executeUpdate s (str "DROP TABLE IF EXISTS " t)))
          (doseq [sql schema] (.executeUpdate s sql))
          (.executeUpdate s (str "INSERT OR REPLACE INTO projection_meta VALUES ('schema', '" schema-hash "')"))
          (when stored (println "projection tables made again for a new layout: every graph is rebuilt from its events on first read"))))
      (doseq [sql schema] (.executeUpdate s sql)))
    {:conn c :stmts (atom {}) :lock (Object.)}))

(defn close [{:keys [^Connection conn]}] (.close conn))

;; --- SQL, synchronous, statements prepared once ----------------------------------

(defn- ps ^PreparedStatement [{:keys [conn stmts]} sql]
  (or (@stmts sql) (let [s (.prepareStatement ^Connection conn sql)] (swap! stmts assoc sql s) s)))

(defn- bind ^PreparedStatement [db sql params]
  (let [s (ps db sql)]
    (dorun (map-indexed (fn [i p] (.setObject s (int (inc i)) p)) params))
    s))

(defn rows [db sql & params]
  (with-open [^ResultSet rs (.executeQuery (bind db sql params))]
    (let [n (.getColumnCount (.getMetaData rs))]
      (loop [acc (transient [])]
        (if (.next rs)
          (recur (conj! acc (mapv #(.getObject rs (int %)) (range 1 (inc n)))))
          (persistent! acc))))))

(defn- value [db sql & params] (ffirst (apply rows db sql params)))
(defn exec! [db sql & params] (.executeUpdate (bind db sql params)))

;; each relation's current edges as ADJACENCY, per graph, in memory — the
;; cycle check walked them through SQL on every new link (≈ 0.3 s at 40k
;; topics). Built on first use; kept by `apply-changes!`; dropped whole when a
;; transaction rolls back or a graph is cleared (rebuilt on next use — never
;; out of step with the tables). {[graph type] {from #{to …}}}
(defonce ^:private rel-cache (atom {}))

(defn- adjacency-of [db graph type-str]
  (let [k [graph type-str]]
    (or (get @rel-cache k)
        (let [adj (reduce (fn [m [f t]] (update m f (fnil conj #{}) t)) {}
                          (rows db "SELECT \"from\", \"to\" FROM edges WHERE graph=? AND type=? AND status='accepted' AND to_seq IS NULL" graph type-str))]
          (swap! rel-cache assoc k adj)
          adj))))

(defn- adj-edit! [graph type-str f from to]
  (swap! rel-cache (fn [m] (if-let [adj (get m [graph type-str])]
                             (assoc m [graph type-str] (update adj from (fnil f #{}) to))
                             m))))

(defn transact!
  "f inside one transaction, under the projection's lock; rolled back when
   f throws or returns {:error …}."
  [{:keys [^Connection conn lock] :as db} f]
  (locking lock
    (.setAutoCommit conn false)
    (try
      (let [r (f)]
        (if (:error r) (do (.rollback conn) (reset! rel-cache {})) (.commit conn))
        r)
      (catch Throwable t (.rollback conn) (reset! rel-cache {}) (throw t))
      (finally (.setAutoCommit conn true)))))

(defmacro ^:private locked [db & body] `(locking (:lock ~db) ~@body))

;; --- the fold's reader over current rows -----------------------------------------

(defn- kw-str [k] (subs (str k) 1))
(defn- edge-data [db graph status from type to]
  (gs/row->edge (value db "SELECT data FROM edges WHERE graph=? AND \"from\"=? AND type=? AND \"to\"=? AND status=? AND to_seq IS NULL"
                       graph from (kw-str type) to status)))
(defn- id-nodes [rs] (map (fn [[id d]] [id (gs/<-json d)]) rs))

(defn heads-of [db graph]
  (or (some-> (value db "SELECT props FROM heads WHERE graph=?" graph) edn/read-string) {}))

(defn dump
  "Every current row of a graph — what `graph-store/rows->kg` takes."
  [db graph]
  (locked db
    {:nodes (rows db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL" graph)
     :edges (rows db "SELECT status, data FROM edges WHERE graph=? AND to_seq IS NULL" graph)
     :discarded (map first (rows db "SELECT key FROM discarded WHERE graph=?" graph))
     :heads (heads-of db graph)}))

(defrecord SqlReader [db graph]
  fold/Reader
  (heads [_] (heads-of db graph))
  (node [_ id] (when-let [[c d] (first (rows db "SELECT class, data FROM nodes WHERE graph=? AND id=? AND to_seq IS NULL" graph id))]
                 (gs/row->node c d)))
  (edge [_ from type to] (edge-data db graph "accepted" from type to))
  (edge-proposal [_ from type to] (edge-data db graph "proposed" from type to))
  (link? [_ l] (some? (edge-data db graph "link" (:from l) (:type l) (:to l))))
  ;; each end through its own index (edges_now, edges_to): an OR of the two
  ;; ends walked every edge of the graph (an undo at 40k: 153 ms)
  (edges-of [_ id] (map (comp gs/row->edge first)
                        (rows db (str "SELECT data FROM edges WHERE graph=? AND \"from\"=? AND status='accepted' AND to_seq IS NULL"
                                       " UNION ALL SELECT data FROM edges WHERE graph=? AND \"to\"=? AND \"from\"<>? AND status='accepted' AND to_seq IS NULL")
                             graph id graph id id)))
  (links-of [_ id] (map (comp gs/row->edge first)
                        (rows db (str "SELECT data FROM edges WHERE graph=? AND \"from\"=? AND status='link' AND to_seq IS NULL"
                                       " UNION ALL SELECT data FROM edges WHERE graph=? AND \"to\"=? AND \"from\"<>? AND status='link' AND to_seq IS NULL")
                             graph id graph id id)))
  ;; ponytail: edges as {:from :to :type} off the columns, data not decoded —
  ;; all the cycle walk reads; at 40k a full decode per guard costs ~0.5 s.
  ;; Decode `data` here if the fold ever reads more of these edges.
  (all-edges [_]
    (map (comp gs/row->edge first) (rows db "SELECT data FROM edges WHERE graph=? AND status='accepted' AND to_seq IS NULL" graph)))
  (edges-of-type [_ type]
    (for [[f ts] (adjacency-of db graph (kw-str type)), t ts] {:from f :to t :type type}))
  (successors [_ type id] (get (adjacency-of db graph (kw-str type)) id))
  (written-from [_ s]
    (let [s (gs/encode s)]   ; data is tagged JSON: a string starting with ":" or "'" is stored with a "'"
      {:objects (id-nodes (rows db "SELECT id, data FROM nodes WHERE graph=? AND class='objects' AND to_seq IS NULL AND json_extract(data, '$.\"grounded-in\"')=?" graph s))
       :concepts (id-nodes (rows db "SELECT id, data FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL AND json_extract(data, '$.\"source-id\"')=?" graph s))}))
  (all-of [_ k] (seq (id-nodes (rows db "SELECT id, data FROM nodes WHERE graph=? AND class=? AND to_seq IS NULL" graph (name k)))))
  ;; `parent` = concept-id, else primary-concept-id; filtered to the map reader's exact rule
  (children [_ id] (for [[c nid d] (rows db "SELECT class, id, data FROM nodes WHERE graph=? AND parent=? AND class IN ('objects','items') AND to_seq IS NULL" graph id)
                         :let [n (gs/<-json d)]
                         :when (= id (if (= c "objects") (:concept-id n) (:primary-concept-id n)))]
                     [(keyword c) nid n]))
  (discarded? [_ k] (some? (value db "SELECT 1 FROM discarded WHERE graph=? AND key=?" graph (pr-str k))))
  (materialize [_] (gs/rows->kg (dump db graph))))

(defn reader [db graph] (->SqlReader db graph))

(defn keyed
  "The current node ids of type `kind` whose property `field` holds `value` —
   a type's identity looked up (the patch's keyed nodes). Called where the
   reader is: under the graph's lock."
  [db graph kind field value]
  ;; ponytail: json_extract over the graph's topics (the class index narrows
  ;; it); an expression index per identity field if keyed writes get hot
  (when-not (str/includes? field "\"")
    (mapv first (rows db "SELECT id FROM nodes WHERE graph=? AND class IN ('concepts','proposals') AND to_seq IS NULL
                          AND json_extract(data, '$.kind')=? AND json_extract(data, ?)=?"
                      graph (gs/encode kind) (str "$.properties.\"'" field "\"") (gs/encode value)))))

;; --- the one write ---------------------------------------------------------------

;; a node row's full-text entry (graph-store/node-row's :fts-*), by its rowid
(defn- fts-insert! [db rid {:keys [fts-title fts-fields fts-text]}]
  (when (some seq [fts-title fts-fields fts-text])
    (exec! db "INSERT INTO nodes_fts (rowid, title, fields, text) VALUES (?,?,?,?)" rid fts-title fts-fields fts-text)))

(defn- reindex!
  "Every current node row of `graph` made again under search settings `cfg`
   (graph-store/search-config): its text and text hash (a new hash wants a
   new vector — the embedder finds it) and its full-text entry. Inside the
   transaction that changed the settings: search never disagrees with them."
  [db graph cfg]
  (doseq [[rid class id data] (rows db "SELECT rowid, class, id, data FROM nodes WHERE graph=? AND to_seq IS NULL" graph)]
    (let [[at n] (gs/row->node class data)
          r (gs/node-row at id n cfg)]
      (exec! db "UPDATE nodes SET text=?, text_hash=? WHERE rowid=?" (:text r) (:text_hash r) rid)
      (exec! db "DELETE FROM nodes_fts WHERE rowid=?" rid)
      (fts-insert! db rid r))))

(defn apply-changes!
  "One event's row changes (`graph-store/changes`), as graphstore.js `apply`:
   removals first, the current row closed (to_seq) and the new one inserted
   (from_seq), FTS by rowid, the head moved. Call inside `transact!`."
  [db graph {s :seq :keys [nodes removed-nodes edges removed-edges discarded heads reindex]} last-id]
  (let [close-node! (fn [id]
                      (when-let [rid (value db "SELECT rowid FROM nodes WHERE graph=? AND id=? AND to_seq IS NULL" graph id)]
                        (exec! db "UPDATE nodes SET to_seq=? WHERE rowid=?" s rid)
                        (exec! db "DELETE FROM nodes_fts WHERE rowid=?" rid)))
        close-edge! (fn [from type to]
                      (when-let [rid (value db "SELECT rowid FROM edges WHERE graph=? AND \"from\"=? AND type=? AND \"to\"=? AND to_seq IS NULL" graph from type to)]
                        (exec! db "UPDATE edges SET to_seq=? WHERE rowid=?" s rid)))]
    (run! close-node! removed-nodes)
    (doseq [n nodes]
      (close-node! (:id n))
      (let [rid (value db "INSERT INTO nodes VALUES (?,?,?,NULL,?,?,?,?,?,?,?,?) RETURNING rowid"
                       graph (:id n) s (:class n) (:status n) (:title n) (:short n) (:parent n) (:text n) (:text_hash n) (:data n))]
        (fts-insert! db rid n)))
    (doseq [[from type to] removed-edges]
      (close-edge! from type to)
      (adj-edit! graph type disj from to))
    (doseq [e edges]
      (close-edge! (:from e) (:type e) (:to e))
      (exec! db "INSERT INTO edges VALUES (?,?,?,?,?,NULL,?,?)" graph (:from e) (:type e) (:to e) s (:status e) (:data e))
      (adj-edit! graph (:type e) (if (= "accepted" (:status e)) conj disj) (:from e) (:to e)))
    (doseq [k discarded] (exec! db "INSERT OR IGNORE INTO discarded VALUES (?,?,?)" graph k s))
    ;; the fold is set by the first row only (a graph's first event, or a rebuild
    ;; from scratch — `clear!` went first): a write onto rows another fold made
    ;; must not pass them off as this fold's, or they are never rebuilt
    (exec! db "INSERT INTO heads (graph, seq, last_id, fold) VALUES (?,?,?,?)
               ON CONFLICT(graph) DO UPDATE SET seq=excluded.seq, last_id=excluded.last_id"
           graph s last-id @fold-hash)
    (when heads (exec! db "UPDATE heads SET props=? WHERE graph=?" (pr-str heads) graph))
    ;; the graph's search settings changed: every current row's texts again, at once
    (when reindex (reindex! db graph reindex))))

(defn- project!
  "Event `e` as event number `n`: delta through the tables, row changes, applied."
  [db graph n e]
  (let [r (reader db graph)
        c (gs/changes (fold/delta r e) (fold/heads r) n)]
    (apply-changes! db graph c (:ev/id e))))

(defn append!
  "Judge and project `events` (numbered after `head`) in ONE transaction:
   each guarded on the tables as the batch's earlier events left them. The
   first refusal rolls everything back → {:error … :event id}. All accepted
   → `persist!` (the event store's write) runs, then the commit → nil."
  [db graph head events persist!]
  (transact! db
             (fn []
               (or (first (keep-indexed (fn [i e]
                                          (if-let [err (fold/guard-with (reader db graph) e)]
                                            {:error err :event (:ev/id e)}
                                            (do (project! db graph (+ head i 1) e) nil)))
                                        events))
                   (do (persist!) nil)))))

(declare forget-matrices!)

(defn clear! [db graph]
  (swap! rel-cache #(into {} (remove (fn [[[g _] _]] (= g graph))) %))
  (forget-matrices! graph)
  (transact! db (fn []
                  (doseq [[rid] (rows db "SELECT rowid FROM nodes WHERE graph=? AND to_seq IS NULL" graph)]
                    (exec! db "DELETE FROM nodes_fts WHERE rowid=?" rid))
                  (doseq [t ["nodes" "edges" "discarded" "heads"]]
                    (exec! db (str "DELETE FROM " t " WHERE graph=?") graph)))))

(defn head
  "{:seq :last-id :fold} of a graph, or nil."
  [db graph]
  (locked db (when-let [[s l f] (first (rows db "SELECT seq, last_id, fold FROM heads WHERE graph=?" graph))]
               {:seq s :last-id l :fold f})))

(defn rebuild!
  "Clear a graph's rows and replay every event, guard-less, a few thousand
   per transaction. The vectors stay (keyed by text)."
  [db graph events]
  (clear! db graph)
  (doseq [[i chunk] (map-indexed vector (partition-all 2000 events))]
    (transact! db #(doseq [[j e] (map-indexed vector chunk)]
                     (project! db graph (+ (* i 2000) j 1) e)))))

(defn stale-fold?
  "Has `graph` rows, at its `n` events, that another fold wrote (a release
   changed the fold) — still good to read while they are rebuilt aside?"
  [db graph n]
  (let [{s :seq f :fold} (head db graph)]
    (and (pos? n) (= n s) (not= f @fold-hash))))

(def ^:private aside-mark "\u0001")   ; in no graph id (a URN): rows built aside are told apart by it

(defn graphs-of-another-fold
  "Every graph whose rows another fold wrote."
  [db]
  (locked db (mapv first (rows db "SELECT graph FROM heads WHERE fold IS NOT ? AND graph NOT LIKE ?" @fold-hash (str "%" aside-mark "%")))))

;; REBUILD WITHOUT DOWNTIME (wiki/Big-Graphs.md slice 6): the new rows are built
;; under a name of their own while the old ones answer, the events that came
;; meanwhile are replayed onto them, then they take the graph's name in one
;; transaction — readers see the old rows or the new ones, never half of them

(defn aside-name [graph] (str graph aside-mark "next"))

(defn rebuild-aside!
  "Build `graph`'s rows from `events` under `aside-name`; the graph's own rows
   are untouched."
  [db graph events]
  (rebuild! db (aside-name graph) events))

(defn swap-in!
  "Replay `later` (the events after the first `from`) onto the rows built
   aside, then give them `graph`'s name in one transaction."
  [db graph from later]
  (let [aside (aside-name graph)]
    (transact! db #(doseq [[i e] (map-indexed vector later)] (project! db aside (+ from i 1) e)))
    (swap! rel-cache #(into {} (remove (fn [[[g _] _]] (#{graph aside} g))) %))
    (forget-matrices! graph)   ; same head seq, other rows: the kept one would pass for current
    (transact! db (fn []
                    (doseq [[rid] (rows db "SELECT rowid FROM nodes WHERE graph=? AND to_seq IS NULL" graph)]
                      (exec! db "DELETE FROM nodes_fts WHERE rowid=?" rid))
                    (doseq [t ["nodes" "edges" "discarded" "heads"]]
                      (exec! db (str "DELETE FROM " t " WHERE graph=?") graph)
                      (exec! db (str "UPDATE " t " SET graph=? WHERE graph=?") graph aside))
                    nil))))

(defn ensure!
  "Rebuild a graph whose rows lag its `n` events or were written by another
   fold. → ms spent rebuilding, or nil."
  [db graph n events-fn]
  (let [{s :seq f :fold} (head db graph)]
    (when-not (or (and (zero? n) (nil? s)) (and (= n s) (= f @fold-hash)))
      (let [t (System/nanoTime)]
        (rebuild! db graph (events-fn))
        (quot (- (System/nanoTime) t) 1000000)))))

;; --- reads (the shapes graphstore.js answers, as JSON) -----------------------------

(defn structure
  "The structure as one JSON string, built by SQLite."
  [db graph]
  (locked db
    (str "{\"nodes\":" (value db "SELECT json_group_array(json_array(id, class, status, title, short, parent)) FROM nodes WHERE graph=? AND to_seq IS NULL" graph)
         ",\"edges\":" (value db "SELECT json_group_array(json_array(\"from\", type, \"to\", status)) FROM edges WHERE graph=? AND to_seq IS NULL" graph)
         "}")))

(defn dump-json
  "Every current row of `graph` as one JSON string built by SQLite (the Worker's
   `dumpJson`), with the head — the browser builds its graph from it instead of
   replaying the log."
  [db graph]
  (locked db
    (let [[n last-id] (first (rows db "SELECT seq, last_id FROM heads WHERE graph=?" graph))]
      (str "{\"head\":" (or n 0) ",\"lastId\":" (json/write-str last-id)
           ",\"nodes\":" (value db "SELECT json_group_array(json_array(id, class, json(data))) FROM nodes WHERE graph=? AND to_seq IS NULL" graph)
           ",\"edges\":" (value db "SELECT json_group_array(json_array(status, json(data))) FROM edges WHERE graph=? AND to_seq IS NULL" graph)
           ",\"discarded\":" (value db "SELECT json_group_array(key) FROM discarded WHERE graph=?" graph)
           ",\"heads\":" (json/write-str (value db "SELECT props FROM heads WHERE graph=?" graph)) "}"))))

;; --- a WINDOW of a big graph (wiki/Big-Graphs.md slice 3) ----------------------------
;; past `limit` topics the browser holds the neighbourhood around a centre,
;; not the graph: topics found by walking edges in SQL, their material, the
;; edges touching them (their far ends as rows too), the small classes.

(defn- in-chunks
  "Rows of `sql-head` + `IN (?,…)` over `ids`, 500 at a time."
  [db sql-head params ids & [sql-tail]]
  (mapcat (fn [chunk] (apply rows db (str sql-head " IN (" (str/join "," (repeat (count chunk) "?")) ")" (or sql-tail ""))
                             (concat params chunk)))
          (partition-all 500 ids)))

(defn concept-count [db graph]
  (or (value db "SELECT count(*) FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL" graph) 0))

(defn- default-centre
  "Where work last happened: the topic changed most recently."
  [db graph]
  (value db "SELECT id FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL
             ORDER BY json_extract(data, '$.\"changed-at\"') DESC LIMIT 1" graph))

(defn window-ids
  "Up to `limit` topic ids around `centre` (nearest first, by edges either
   way, `grounded-in` aside), or around the topic changed last."
  [db graph centre limit]
  (let [concept? (fn [ids] (set (map first (in-chunks db "SELECT id FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL AND id" [graph] ids))))
        centre (or (when (and centre (seq (concept? [centre]))) centre) (default-centre db graph))
        nbrs (fn [ids] (distinct (concat (map first (in-chunks db "SELECT \"to\" FROM edges WHERE graph=? AND to_seq IS NULL AND status='accepted' AND type<>'grounded-in' AND \"from\"" [graph] ids))
                                         (map first (in-chunks db "SELECT \"from\" FROM edges WHERE graph=? AND to_seq IS NULL AND status='accepted' AND type<>'grounded-in' AND \"to\"" [graph] ids)))))]
    (when centre
      (loop [out [centre] seen #{centre} frontier [centre]]
        (if (or (empty? frontier) (>= (count out) limit))
          ;; the walk ran out first (few links, links still proposed): filled with
          ;; the topics changed last, so a window is always min(limit, total)
          (let [fill (when (< (count out) limit)
                       (->> (rows db (str "SELECT id FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL
                                           ORDER BY json_extract(data, '$.\"changed-at\"') DESC LIMIT " (long (+ limit (count out)))) graph)
                            (map first) (remove seen) (take (- limit (count out)))))]
            {:centre centre :ids (vec (take limit (concat out fill)))})
          (let [cand (vec (sort (remove seen (nbrs frontier))))
                nxt (vec (take (- limit (count out)) (filter (concept? cand) cand)))]
            (recur (into out nxt) (into seen cand) nxt)))))))

(defn window-rows
  "The rows of `graph` around topic ids `ids`: those topics, their material
   (rows whose parent is one), every edge touching them and the topics at their
   far ends, the proposals and the small classes (sources, questions, courses
   …), the discarded keys and the heads — `graph-store/rows->kg`'s shape, data
   as the stored JSON (strings). `ids` empty: the heads and the small classes."
  [db graph ids]
  (locked db
    (let [edge-rows (distinct (concat (in-chunks db "SELECT status, data, \"from\", \"to\" FROM edges WHERE graph=? AND to_seq IS NULL AND \"from\"" [graph] ids)
                                      (in-chunks db "SELECT status, data, \"from\", \"to\" FROM edges WHERE graph=? AND to_seq IS NULL AND \"to\"" [graph] ids)))
          far (remove (set ids) (distinct (mapcat (fn [[_ _ f t]] [f t]) edge-rows)))]
      {:nodes (distinct (concat (in-chunks db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL AND id" [graph] (concat ids far))
                                (in-chunks db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL AND parent" [graph] ids)
                                (rows db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL AND class NOT IN ('concepts','objects','items')" graph)))
       :edges (map (fn [[st d]] [st d]) edge-rows)
       :discarded (map first (rows db "SELECT key FROM discarded WHERE graph=?" graph))
       :heads (heads-of db graph)})))

(defn pitfall-rows
  "The fold's mechanical pitfalls (fold/ontology-pitfalls) over the whole of
   `graph` in SQL: {:kinds — the node kinds topics have, :types — the relations
   accepted edges have (grounded-in aside), :isolated [first `cap` topic ids with
   no edge] :isolated-total n, :both-ways [[a b type] …] — directed relations
   used both ways between two topics, the first `cap`, relations `symmetric`
   (id strings) left out in SQL so they cannot fill the cap, :topics n}."
  [db graph cap symmetric]
  (locked db
    (let [isolated-sql (str "FROM nodes n WHERE n.graph=? AND n.class='concepts' AND n.to_seq IS NULL"
                            " AND NOT EXISTS (SELECT 1 FROM edges e WHERE e.graph=n.graph AND e.to_seq IS NULL AND e.status='accepted' AND e.type<>'grounded-in' AND (e.\"from\"=n.id OR e.\"to\"=n.id))")]
      {:kinds (set (keep first (rows db "SELECT DISTINCT json_extract(data, '$.kind') FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL" graph)))
       :types (set (map first (rows db "SELECT DISTINCT type FROM edges WHERE graph=? AND status='accepted' AND to_seq IS NULL AND type<>'grounded-in'" graph)))
       :isolated (mapv first (rows db (str "SELECT n.id " isolated-sql " ORDER BY n.id LIMIT " (long cap)) graph))
       :isolated-total (value db (str "SELECT count(*) " isolated-sql) graph)
       :both-ways (vec (apply rows db (str "SELECT e1.\"from\", e1.\"to\", e1.type FROM edges e1 JOIN edges e2 ON e2.graph=e1.graph AND e2.\"from\"=e1.\"to\""
                                     " AND e2.\"to\"=e1.\"from\" AND e2.type=e1.type AND e2.status='accepted' AND e2.to_seq IS NULL"
                                     " WHERE e1.graph=? AND e1.status='accepted' AND e1.to_seq IS NULL AND e1.type<>'grounded-in' AND e1.\"from\" > e1.\"to\""
                                     (when (seq symmetric) (str " AND e1.type NOT IN (" (str/join "," (repeat (count symmetric) "?")) ")"))
                                     " LIMIT " (long cap)) graph symmetric))
       :topics (concept-count db graph)})))

(defn rows-by-ids
  "Current node rows [[id class data]] of these ids."
  [db graph ids]
  (locked db (vec (in-chunks db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL AND id" [graph] ids))))

(defn edge-page
  "Current accepted edges (not grounded-in), optionally of relation `rel`
   (its id string) and/or touching node `node`: {:rows [[status data from to]]
   — the first `cap` — :total n}."
  [db graph rel node cap]
  (locked db
    (let [where (str "graph=? AND to_seq IS NULL AND status='accepted'"
                     ;; grounded-in only when asked for (graph-tools/list-edges' rule)
                     (if rel " AND type=?" " AND type<>'grounded-in'") (when node " AND (\"from\"=? OR \"to\"=?)"))
          params (cond-> [graph] rel (conj rel) node (conj node node))]
      {:rows (apply rows db (str "SELECT status, data, \"from\", \"to\" FROM edges WHERE " where " ORDER BY type, \"from\", \"to\" LIMIT " (long cap)) params)
       :total (apply value db (str "SELECT count(*) FROM edges WHERE " where) params)})))

(defn node-page
  "Current topics, optionally of node type `kind` (its id string): {:ids —
   the first `cap` by title — :total n}."
  [db graph kind cap]
  (locked db
    (let [where (str "graph=? AND class='concepts' AND to_seq IS NULL" (when kind " AND json_extract(data, '$.kind')=?"))
          params (cond-> [graph] kind (conj (str ":" kind)))]
      {:ids (mapv first (apply rows db (str "SELECT id FROM nodes WHERE " where " ORDER BY title LIMIT " (long cap)) params))
       :total (apply value db (str "SELECT count(*) FROM nodes WHERE " where) params)})))

(defn cq-count
  "One competency question's check in SQL (fold/cq-check's rule over the
   whole graph): topics of `kinds` (strings; nil: every topic), those with an
   edge of relation `rel` at their `end` (\"from\" or \"to\"), and the first
   `cap` without one — {:asked :answered :gaps [id]}."
  [db graph kinds rel end cap]
  (locked db
    (let [kind-sql (when (seq kinds) (str " AND json_extract(n.data, '$.kind') IN (" (str/join "," (repeat (count kinds) "?")) ")"))
          kps (map #(str ":" %) kinds)
          has (str "EXISTS (SELECT 1 FROM edges e WHERE e.graph=n.graph AND e.\"" end "\"=n.id AND e.type=? AND e.status='accepted' AND e.to_seq IS NULL)")
          base (str "FROM nodes n WHERE n.graph=? AND n.class='concepts' AND n.to_seq IS NULL" kind-sql)]
      {:asked (apply value db (str "SELECT count(*) " base) graph kps)
       :answered (apply value db (str "SELECT count(*) " base " AND " has) (concat [graph] kps [rel]))
       :gaps (mapv first (apply rows db (str "SELECT n.id " base " AND NOT " has " ORDER BY n.id LIMIT " (long cap)) (concat [graph] kps [rel])))})))

(defn window-json
  "The window of `graph` around topic ids `ids` (`window-rows`) in
   `dump-json`'s shape plus \"window\": {centre, total, whole: false, ids}."
  [db graph {:keys [centre ids]}]
  (let [{:keys [nodes edges discarded heads]} (window-rows db graph ids)
        [n last-id] (locked db (first (rows db "SELECT seq, last_id FROM heads WHERE graph=?" graph)))
        arr (fn [xs f] (str "[" (str/join "," (map f xs)) "]"))]
    (str "{\"head\":" (or n 0) ",\"lastId\":" (json/write-str last-id)
         ",\"nodes\":" (arr nodes (fn [[id c d]] (str "[" (json/write-str id) "," (json/write-str c) "," d "]")))
         ",\"edges\":" (arr edges (fn [[st d]] (str "[" (json/write-str st) "," d "]")))
         ",\"discarded\":" (json/write-str (vec discarded))
         ",\"heads\":" (json/write-str (pr-str heads))
         ;; ids: the topics walked, nearest first — the browser re-centres before
         ;; its focus leaves the inner part
         ",\"window\":" (json/write-str {:centre centre :total (locked db (concept-count db graph)) :whole false :ids ids}) "}")))

(defn kg->dump-json
  "A folded kg in `dump-json`'s shape (nodes [id class data], edges [status
   data], data inline; discarded; heads as EDN) — what the server answers for
   a graph folded from a FILTERED log (`graphs/view`: the past view, a pinned
   learner). The browser reads it back with `graph-store/kg-from-dump`;
   `extra` = more top-level fields (head, cut, changes …). Here, not in
   graph_store.cljc: that file is part of the fold's hash, and a server-only
   codec must not rebuild every projection."
  [kg extra]
  (json/write-str
   (merge extra
          {"nodes" (concat (for [at [:concepts :objects :items :sources :questions :courses :cqs]
                                 [id n] (get kg at)]
                             [id (name at) (gs/encode n)])
                           (for [[k p] (:proposals kg) :when (string? k)] [k "proposals" (gs/encode p)]))
           "edges" (concat (for [e (:edges kg)] ["accepted" (gs/encode e)])
                           (for [[k p] (:proposals kg) :when (vector? k)] ["proposed" (gs/encode p)])
                           (for [l (:object-links kg)] ["link" (gs/encode l)]))
           "discarded" (map pr-str (:discarded kg))
           "heads" (pr-str (into {} (remove (comp nil? val)) (select-keys kg gs/head-keys)))})))

(defn node
  "{:node [class data] :children [[class id data]] :out [data] :in [data]} —
   data as the stored JSON strings, like the Worker's — or nil."
  [db graph id]
  (locked db
    (when-let [n (first (rows db "SELECT class, data FROM nodes WHERE graph=? AND id=? AND to_seq IS NULL" graph id))]
      {:node n
       :children (rows db "SELECT class, id, data FROM nodes WHERE graph=? AND parent=? AND to_seq IS NULL" graph id)
       :out (map first (rows db "SELECT data FROM edges WHERE graph=? AND \"from\"=? AND status='accepted' AND to_seq IS NULL" graph id))
       :in (map first (rows db "SELECT data FROM edges WHERE graph=? AND \"to\"=? AND status='accepted' AND to_seq IS NULL" graph id))})))

(defn fts-query
  "Words → an FTS5 query: every word as a prefix, any of them (graphstore.js `ftsQuery`)."
  [text]
  (->> (str/split (str/lower-case (or text "")) #"[^\p{L}\p{N}_]+")
       (filter #(> (count %) 1))
       (map #(str "\"" (str/replace % "\"" "") "\"*"))
       (str/join " OR ")))

(defn phrase-query
  "The text as written → an FTS5 phrase: its words, adjacent, in order."
  [text]
  (let [ws (filter seq (str/split (str/lower-case (or text "")) #"[^\p{L}\p{N}_]+"))]
    (when (seq ws) (str "\"" (str/join " " (map #(str/replace % "\"" "") ws)) "\""))))

(defn- fts
  "[[id class title short parent score]] best first, by FTS5 bm25 — the parent
   names a material hit's topic (as the browser's store answers). `verbatim?`:
   the text as a phrase, not any of its words."
  [db graph text limit & [verbatim?]]
  (let [q (if verbatim? (phrase-query text) (fts-query text))]
    (if (str/blank? q)
      []
      ;; a word in the title counts most, then in a search field, then elsewhere
      (locked db (rows db "SELECT n.id, n.class, n.title, n.short, n.parent, -bm25(nodes_fts, 10.0, 4.0, 1.0) AS score
                           FROM nodes_fts f JOIN nodes n ON n.rowid = f.rowid
                           WHERE nodes_fts MATCH ? AND n.graph=? AND n.to_seq IS NULL
                           ORDER BY bm25(nodes_fts, 10.0, 4.0, 1.0) LIMIT ?" q graph limit)))))

(defn delta-since
  "What changed in `graph`'s current rows after event `s`, data inline as the
   stored JSON — the rows a browser applies instead of folding (wiki/Graph-Store.md
   § Backend mode, step 3; `graph-rows/rows->delta`): rows opened since and
   still current; ids whose rows closed with none current (removed); edges
   likewise by [from type to status]; keys discarded since; the heads; where
   the graph stands now."
  [db graph s]
  (locked db
    (let [[n last-id] (first (rows db "SELECT seq, last_id FROM heads WHERE graph=?" graph))]
      {:head (or n 0) :last-id last-id
       :nodes (rows db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL AND from_seq > ?" graph s)
       :removed (mapv first (rows db "SELECT DISTINCT id FROM nodes o WHERE graph=? AND to_seq > ?
                                      AND NOT EXISTS (SELECT 1 FROM nodes c WHERE c.graph=o.graph AND c.id=o.id AND c.to_seq IS NULL)" graph s))
       :edges (rows db "SELECT status, data FROM edges WHERE graph=? AND to_seq IS NULL AND from_seq > ?" graph s)
       :removed-edges (rows db "SELECT DISTINCT \"from\", type, \"to\", status FROM edges o WHERE graph=? AND to_seq > ?
                                AND NOT EXISTS (SELECT 1 FROM edges c WHERE c.graph=o.graph AND c.\"from\"=o.\"from\" AND c.type=o.type
                                                AND c.\"to\"=o.\"to\" AND c.status=o.status AND c.to_seq IS NULL)" graph s)
       :discarded (mapv first (rows db "SELECT key FROM discarded WHERE graph=? AND seq > ?" graph s))
       :heads (value db "SELECT props FROM heads WHERE graph=?" graph)})))

;; --- vectors ------------------------------------------------------------------------

(defn pending
  "[[hash text]] — current texts of every graph with no vector for `model`."
  [db model limit]
  (locked db (rows db "SELECT DISTINCT n.text_hash, n.text FROM nodes n
                       WHERE n.to_seq IS NULL AND n.text <> ''
                         AND NOT EXISTS (SELECT 1 FROM vectors v WHERE v.hash = n.text_hash AND v.model = ?)
                       LIMIT ?" model limit)))

(defn- f32-bytes ^bytes [v]
  (let [b (.order (ByteBuffer/allocate (* 4 (count v))) ByteOrder/LITTLE_ENDIAN)]   ; = a JS Float32Array
    (doseq [x v] (.putFloat b (float x)))
    (.array b)))

(defn- bytes-f32 ^floats [^bytes bs]
  (let [fb (.asFloatBuffer (.order (ByteBuffer/wrap bs) ByteOrder/LITTLE_ENDIAN))
        a (float-array (.remaining fb))]
    (.get fb a)
    a))

(defonce ^:private vectors-written (atom 0))   ; bumped by every put: a kept matrix knows it is old

(defn put-vectors! [db model vecs]
  (transact! db #(doseq [[h v] vecs] (exec! db "INSERT OR REPLACE INTO vectors VALUES (?,?,?)" h model (f32-bytes v))))
  (swap! vectors-written inc))

(defn vectors
  "[[id float-array]] of a graph's current nodes that have a vector for `model`."
  [db graph model]
  (locked db (mapv (fn [[id b]] [id (bytes-f32 b)])
                   (rows db "SELECT n.id, v.vec FROM nodes n JOIN vectors v ON v.hash = n.text_hash AND v.model = ?
                             WHERE n.graph=? AND n.to_seq IS NULL" model graph))))

(defn rows-of
  "[[id class title short parent]] for these ids (current rows)."
  [db graph ids]
  (locked db (vec (keep #(first (rows db "SELECT id, class, title, short, parent FROM nodes WHERE graph=? AND id=? AND to_seq IS NULL" graph %)) ids))))

;; MEANING SEARCH AT SCALE (wiki/Big-Graphs.md slice 7): the graph's vectors are
;; kept in memory as ONE normalized float matrix per graph and model, made again
;; only when the graph or its vectors changed — a query is one pass of dot
;; products, no rows read, nothing decoded (before: every vector of the graph
;; read and decoded per query)

(defonce ^:private matrices (atom {}))   ; [graph model] → {:key [head written] :ids [id] :dim n :m float-array}

(defn forget-matrices!
  "Drop `graph`'s kept matrices (its rows were cleared or swapped)."
  [graph]
  (swap! matrices #(into {} (remove (fn [[[g _] _]] (= g graph))) %)))

(defn- matrix
  "Graph `graph`'s vectors for `model` as {:ids :dim :m} — rows normalized,
   row i is ids[i] — kept until the graph or the vectors change."
  [db graph model]
  (let [k [(:seq (head db graph)) @vectors-written]
        kept (get @matrices [graph model])]
    (if (= k (:key kept))
      kept
      (let [vs (vectors db graph model)
            dim (long (if (seq vs) (alength ^floats (second (first vs))) 0))
            m (float-array (* dim (count vs)))]
        (dotimes [i (count vs)]
          (let [^floats v (second (vs i))
                base (* i dim)
                n (Math/sqrt (areduce v j s 0.0 (+ s (* (aget v j) (aget v j)))))
                n (if (pos? n) n 1.0)]
            (dotimes [j dim] (aset m (+ base j) (float (/ (aget v j) n))))))
        ;; ponytail: one matrix per [graph model] kept, every graph's — bound them
        ;; (an LRU) when many big graphs search by meaning on one server
        (let [r {:key k :ids (mapv first vs) :dim dim :m m}]
          (swap! matrices assoc [graph model] r)
          r)))))

(defn- dot
  "Row `base`..`base+dim` of `m` dotted with `q`. Its own primitive fn: a loop
   written inline as an argument compiles to a closure returning a boxed Object
   (and the aset taking it went reflective — 1.1 s a query at 100k×384). Four
   sums side by side: one sum is a chain of adds, each waiting on the last."
  ^double [^floats m ^floats q ^long base ^long dim]
  (let [end (- dim 3)]
    (loop [j 0 a 0.0 b 0.0 c 0.0 d 0.0]
      (if (< j end)
        (let [i (unchecked-add base j)]
          (recur (unchecked-add j 4)
                 (+ a (* (aget m i) (aget q j)))
                 (+ b (* (aget m (unchecked-inc i)) (aget q (unchecked-inc j))))
                 (+ c (* (aget m (unchecked-add i 2)) (aget q (unchecked-add j 2))))
                 (+ d (* (aget m (unchecked-add i 3)) (aget q (unchecked-add j 3))))))
        (loop [j j acc (+ (+ a b) (+ c d))]   ; the last dim mod 4
          (if (< j dim)
            (recur (unchecked-inc j) (+ acc (* (aget m (unchecked-add base j)) (aget q j))))
            acc))))))

(defn- nearest-in
  "The ids of the `k` rows of matrix `mx` closest to `q` by cosine, best first
   (rows normalized: the dot product orders them as cosine does)."
  [{:keys [ids dim m]} q k]
  (let [n (count ids) dim (long (or dim 0)) k (long k)]
    (if (or (zero? n) (not= dim (count q)) (< k 1))
      []
      (let [m ^floats m
            q (float-array q)
            scores (double-array n)
            ;; the k best without sorting every row: a min-heap of k row numbers;
            ;; a row enters only when it beats the heap's worst, so past the first
            ;; k rows the heap is barely touched
            pq (java.util.PriorityQueue. (int (inc k)) (fn [a b] (Double/compare (aget scores (int a)) (aget scores (int b)))))]
        ;; rows are independent: their dot products on every core (one core:
        ;; ~100 ms at 100k×384, the arithmetic itself; split: ~15 ms)
        (.forEach (.parallel (java.util.stream.IntStream/range 0 n))
                  (reify java.util.function.IntConsumer
                    (accept [_ i] (aset scores i (dot m q (* i dim) dim)))))
        (dotimes [i n]
          (let [s (aget scores i)]
            (cond (< (.size pq) k) (.add pq (int i))
                  (> s (aget scores (int (.peek pq)))) (do (.poll pq) (.add pq (int i))))))
        (->> (repeatedly (.size pq) #(.poll pq)) reverse (mapv #(nth ids %)))))))

(defn- rrf
  "Reciprocal rank fusion of ranked id lists → [[id score]] best first."
  [lists limit]
  (->> lists
       (mapcat (fn [ids] (map-indexed (fn [i id] {id (/ 1.0 (+ 61 i))}) ids)))
       (apply merge-with +)
       (sort-by (comp - val))
       (take limit)))

(defn search
  "The store's search — no network, no model call (wiki/Graph-Store.md): the
   caller brings the query's vector. [[id class title short parent score]]
   best first. `mode`: \"verbatim\" — the text as written (an FTS phrase);
   \"semantic\" — cosine of `vec` against the vectors `model` made (nothing
   without `vec`); \"hybrid\" (default) — any of its words fused with the
   semantic hits by reciprocal rank fusion, words only without `vec`."
  ;; `qv`, never `vec`: a local named vec shadowed clojure.core/vec below
  [db graph {:keys [text model mode limit] qv :vec :or {mode "hybrid" limit 20}}]
  (let [rows (fn [scored] (let [info (into {} (map (juxt first identity)) (rows-of db graph (map first scored)))]
                            (vec (for [[id score] scored :let [r (info id)] :when r] (conj r score)))))
        near #(nearest-in (matrix db graph model) qv (* 2 limit))]
    (case mode
      "verbatim" (vec (take limit (fts db graph text limit true)))
      "semantic" (if (and qv model) (rows (map-indexed (fn [i id] [id (/ 1.0 (+ 61 i))]) (take limit (near)))) [])
      (let [words (fts db graph text (* 2 limit))]
        (if (and qv model)
          (rows (rrf [(map first words) (near)] limit))
          (vec (take limit words)))))))

(defn spent [db day] (locked db (or (value db "SELECT tokens FROM spend WHERE day=?" day) 0)))
(defn spend! [db day n]
  (locked db (exec! db "INSERT INTO spend VALUES (?,?) ON CONFLICT(day) DO UPDATE SET tokens = tokens + excluded.tokens" day n)))
