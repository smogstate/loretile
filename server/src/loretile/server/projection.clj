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
            [loretile.graph-store :as gs]
            [loretile.server.cache :as cache]
            [loretile.server.log :refer [log passed-over]])
  (:import (java.nio ByteBuffer ByteOrder)
           (java.security MessageDigest)
           (java.sql Connection DriverManager PreparedStatement ResultSet SQLException)
           (org.sqlite ProgressHandler)))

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

(def projection-version
  "The version of the rows the fold writes (wiki/Code.md § Rebuilt aside): a
   graph whose head carries another is rebuilt aside. BUMP IT when the rows
   the fold writes for the SAME events would differ — a new class, a renamed
   key, a changed delta, other texts for search; NOT for comments, docstrings,
   guards or read-only helpers. Forgotten, `projection_test`'s fingerprint
   fails (the rows of the logs in kg/demo and kg/ontologies, hashed:
   server/test/loretile/server/projection-fingerprint.edn)."
  6)   ; 6: «ё» indexed as «е» (graph-store/fold-yo, 2026-12-21); 5: a typed graph's search fields from its ontology (typing/search-fields, 2026-12-20); 4: who reviewed (2026-12-09)

(def ^:private version (str projection-version))   ; as `heads.fold` holds it

(def ^:private derived
  "The tables the events are projected into — dropped and made again when
   their layout changed; the vectors (keyed by text) and the spend stay, the
   event store's own tables are never touched."
  ["nodes_fts" "nodes" "edges" "discarded" "heads"])

(defn- sha16 [^String s]
  (let [md (MessageDigest/getInstance "SHA-256")]
    (.update md (.getBytes s "UTF-8"))
    (subs (format "%064x" (BigInteger. 1 (.digest md))) 0 16)))

(def schema-hash
  "The tables' layout, hashed: a file written by another layout is remade."
  (sha16 (str/join "\n" schema)))

(declare rows key-indexes!)

;; two functions the graph language's SQL uses (loretile.server.query-sql):
;;   ufold(x) — x lower-cased in EVERY alphabet (SQLite's own lower() and LIKE
;;              fold ASCII only: «Платёж» never met «платёж»)
;;   qtext(x) — a stored text as it was written: `graph-store/encode` puts «'»
;;              before a text that begins with «:» or «'»
;; sqlite-jdbc's Function reads its arguments and gives its result through
;; PROTECTED FINAL methods, which a Clojure proxy (it overrides xFunc) cannot
;; call: the two are reached by reflection, opened once here.
(def ^:private fn-text (doto (.getDeclaredMethod org.sqlite.Function "value_text" (into-array Class [Integer/TYPE])) (.setAccessible true)))
(def ^:private fn-result (doto (.getDeclaredMethod org.sqlite.Function "result" (into-array Class [String])) (.setAccessible true)))
(def ^:private fn-null (doto (.getDeclaredMethod org.sqlite.Function "result" (into-array Class [])) (.setAccessible true)))

(defn- text-fn
  "A one-argument SQL function of a text: `f` on it, NULL stays NULL."
  [f]
  (proxy [org.sqlite.Function] []
    (xFunc []
      (let [x (.invoke ^java.lang.reflect.Method fn-text this (object-array [(int 0)]))]
        (if (nil? x)
          (.invoke ^java.lang.reflect.Method fn-null this (object-array 0))
          (.invoke ^java.lang.reflect.Method fn-result this (object-array [(f x)])))))))

(defn- text-functions! [^Connection c]
  (org.sqlite.Function/create c "ufold" (text-fn #(.toLowerCase ^String % java.util.Locale/ROOT)) 1 org.sqlite.Function/FLAG_DETERMINISTIC)
  (org.sqlite.Function/create c "qtext" (text-fn #(if (str/starts-with? % "'") (subs % 1) %)) 1 org.sqlite.Function/FLAG_DETERMINISTIC))

(defn- reader-connection
  "A READ-ONLY connection to `path` for the statements people write (a view's
   query, a filter, a question — `rows-within`): with its own lock, so one of
   them running its 3 s never holds the connection every graph's reads and
   writes share (WAL: readers and the writer go on side by side)."
  [path]
  (let [c (.createConnection (doto (org.sqlite.SQLiteConfig.) (.setReadOnly true)) (str "jdbc:sqlite:" path))]
    (with-open [s (.createStatement c)]
      (.execute s "PRAGMA cache_size=-16384")
      (.execute s "PRAGMA mmap_size=268435456"))
    (text-functions! c)
    {:conn c :lock (Object.)}))

(defonce ^:private told (atom #{}))   ; [graph what] already in the log

(defn- whole-op?
  "Has op `o`, read back from its stored text, its name, ids and relation in
   their places? An id that fell apart moved what follows it."
  [[op a b c :as o]]
  (case op
    :node-set (and (= 3 (count o)) (string? a))
    :node-remove (and (= 2 (count o)) (string? a))
    :edge-set (and (= 5 (count o)) (string? a) (keyword? b) (string? c))
    :edge-remove (and (= 4 (count o)) (string? a) (keyword? b) (string? c))
    (keyword? op)))

(defn read-stored
  "`text`, graph `graph`'s stored `what` (\"events\", \"heads\" …, pr-str's), read
   back. One written before ids were checked (`fold/unreadable`) may not read:
   the parser fails, or an id fell apart and its op with it (`whole-op?`). A
   symbol elsewhere is only a value somebody sent before the check refused it.
   Then this throws in plain words, `:unreadable` the graph, and the log
   says so once; nothing is repaired. A list over every graph passes such a
   graph over (`graphs/if-readable`)."
  [graph what ^String text]
  (let [v (try (let [v (edn/read-string text)] (if (every? whole-op? (:ops v)) v ::unreadable))
               (catch Exception _ ::unreadable) (catch StackOverflowError _ ::unreadable))]
    (if (= ::unreadable v)
      (let [m (str "graph " graph " cannot be read: the text of its stored " what " does not read back — an id in it has a space or another such mark, or the text is damaged. "
                   "The other graphs are not affected. Delete it, or restore it from a backup")]
        (when-not (contains? (first (swap-vals! told conj [graph what])) [graph what]) (log m))
        (throw (ex-info m {:unreadable graph})))
      v)))

(defn open
  "The projection in SQLite file `path` (created with its tables). A file
   whose tables an earlier layout made (`CREATE … IF NOT EXISTS` never
   changes a table: a site's database kept its old search index, and every
   rebuild failed — «table nodes_fts has no column title», 2026-12-02) has
   its derived tables dropped and made again; each graph is then rebuilt
   from its events when it is next read. A graph whose heads cannot be read
   is passed over: it never keeps the server from starting (2026-12-26)."
  [path]
  (io/make-parents (io/file path))
  (let [c (DriverManager/getConnection (str "jdbc:sqlite:" path))]
    (with-open [s (.createStatement c)]
      (.execute s "PRAGMA journal_mode=WAL")
      (.execute s "PRAGMA synchronous=FULL")   ; the event store lives here too: a batch told «stored» survives a power cut
      ;; SQLite's own memory, outside the JVM's heap (docs/installation.md § Memory):
      ;; a page cache of 64 MB on the one connection (the default is 2 MB — a 100k-topic
      ;; window read from disk), and up to 256 MB of the file mapped — the kernel's page
      ;; cache, given back under pressure, never a copy on the heap
      (.execute s "PRAGMA cache_size=-65536")
      (.execute s "PRAGMA mmap_size=268435456")
      (.executeUpdate s "CREATE TABLE IF NOT EXISTS projection_meta (k TEXT PRIMARY KEY, v TEXT)")
      (let [rs (.executeQuery s "SELECT v FROM projection_meta WHERE k='schema'")
            stored (when (.next rs) (.getString rs 1))]
        (.close rs)
        (when (not= stored schema-hash)
          (doseq [t derived] (.executeUpdate s (str "DROP TABLE IF EXISTS " t)))
          (doseq [sql schema] (.executeUpdate s sql))
          (.executeUpdate s (str "INSERT OR REPLACE INTO projection_meta VALUES ('schema', '" schema-hash "')"))
          (when stored (println "projection tables made again for a new layout: every graph is rebuilt from its events on first read"))))
      (doseq [sql schema] (.executeUpdate s sql))
      ;; outside `schema` (its hash): a new table must not remake the others.
      ;; A graph here is rebuilt aside to `version`; gone when it is swapped in
      (.executeUpdate s "CREATE TABLE IF NOT EXISTS rebuilds (graph TEXT PRIMARY KEY, version TEXT)")
      ;; server only: the AI model calls' daily spend ([:llm :daily-tokens], loretile.server.llm-cap)
      (.executeUpdate s "CREATE TABLE IF NOT EXISTS llm_spend (day TEXT PRIMARY KEY, tokens INTEGER)")
      ;; who reviewed a node or an edge (fold/reviewed?) — a column outside `schema`
      ;; too: a file made before it gains it, its rows filled by the rebuild aside
      ;; that `projection-version` 4 asks for (no table remade, no downtime)
      (doseq [t ["nodes" "edges"]]
        (let [rs (.executeQuery s (str "SELECT count(*) FROM pragma_table_info('" t "') WHERE name='reviewed'"))
              has? (and (.next rs) (pos? (.getLong rs 1)))]
          (.close rs)
          (when-not has? (.executeUpdate s (str "ALTER TABLE " t " ADD COLUMN reviewed TEXT")))))
      ;; the counter and the queue to review: covered, in title order
      (.executeUpdate s "CREATE INDEX IF NOT EXISTS nodes_review ON nodes (graph, class, status, reviewed, title, id) WHERE to_seq IS NULL")
      ;; a link by its target in ANY version: the graph as it stood (a compare's
      ;; walk back) — edges_to holds the current rows only
      (.executeUpdate s "CREATE INDEX IF NOT EXISTS edges_to_any ON edges (graph, \"to\")"))
    (text-functions! c)
    (let [db {:conn c :stmts (atom {}) :lock (Object.) :reader (delay (reader-connection path))}]
      ;; the identity indexes of the graphs already here (a file from before them)
      (doseq [[g props] (rows db "SELECT graph, props FROM heads WHERE props IS NOT NULL")]
        (passed-over (str "graph " g ": its identity indexes") #(key-indexes! db (:profile (read-stored g "heads" props)))))
      db)))

(defn close
  "Database `db` closed — any of the server's, each statement under way ended
   first. The read-only connection goes before the writing one: SQLite folds
   the file's -wal into it, and removes it, only when its LAST connection
   closes and may write."
  [{:keys [^Connection conn lock reader]}]
  (when (and reader (realized? reader))
    (let [{c :conn l :lock} @reader] (locking l (.close ^Connection c))))
  (locking lock (.close conn)))

;; --- SQL, synchronous, statements prepared once ----------------------------------

(defn- ps ^PreparedStatement [{:keys [conn stmts]} sql]
  (or (@stmts sql) (let [s (.prepareStatement ^Connection conn sql)] (swap! stmts assoc sql s) s)))

(defn- run-ps
  "`f` on `sql`'s cached statement with `params` bound, under the connection's
   lock. One that throws is closed and leaves the cache, and the next call
   prepares it anew: the driver itself closes a statement that failed (a full
   disk, malformed JSON), and a cached one then answered «statement is not
   executing» to everybody until a restart (2026-12-26)."
  [db sql params f]
  (let [s (ps db sql)]
    (try (dorun (map-indexed (fn [i p] (.setObject s (int (inc i)) p)) params))
         (f s)
         (catch Throwable t
           (swap! (:stmts db) dissoc sql)
           (try (.close s) (catch SQLException _))   ; closing says the same failure again: `t` is told
           (throw t)))))

;; every statement runs under the connection's lock (reentrant): a statement is
;; prepared once and SHARED, so two graphs read at once (each under its own
;; graph lock only) bound and ran the same one together — SQLITE_MISUSE, a 502
;; on the windows a first visit asks for side by side (2026-12-06)
(defn rows [db sql & params]
  (locking (:lock db)
    (run-ps db sql params
            (fn [^PreparedStatement s]
              (with-open [^ResultSet rs (.executeQuery s)]
                (let [n (.getColumnCount (.getMetaData rs))]
                  (loop [acc (transient [])]
                    (if (.next rs)
                      (recur (conj! acc (mapv #(.getObject rs (int %)) (range 1 (inc n)))))
                      (persistent! acc)))))))))

(def progress-steps
  "SQLite's steps between two looks at the clock (`rows-within`). A row takes a few dozen, and
   one step may search a whole text: at 10 000 a query of 600 long texts was never asked to stop."
  100)

(defn rows-within
  "`rows` for a statement a person wrote (a view's query, loretile.query):
   on the READ-ONLY connection (`reader-connection`: never the lock the app's
   reads and writes share), prepared for this run only — never kept in the
   statement cache — and stopped once it has run `ms` milliseconds (SQLite's
   progress handler): → the rows, or throws ex-info {:timeout ms} — also when
   it is past SQLite's own limits (64 tables joined, 1 000 deep): a few dozen
   links or EXISTS in EXISTS reach those in a short text."
  [db ms sql params]
  (let [{:keys [lock] :as r} @(:reader db)]
  (locking lock
    (let [^Connection c (:conn r)
          deadline (+ (System/currentTimeMillis) ms)]
      (ProgressHandler/setHandler c progress-steps (proxy [ProgressHandler] [] (progress [] (if (> (System/currentTimeMillis) deadline) 1 0))))
      (try
        (with-open [s (.prepareStatement c sql)]
          (dorun (map-indexed (fn [i p] (.setObject s (int (inc i)) p)) params))
          (with-open [^ResultSet rs (.executeQuery s)]
            (let [n (.getColumnCount (.getMetaData rs))]
              (loop [acc (transient [])]
                (if (.next rs)
                  (recur (conj! acc (mapv #(.getObject rs (int %)) (range 1 (inc n)))))
                  (persistent! acc))))))
        (catch SQLException e
          (throw (cond (>= (System/currentTimeMillis) deadline) (ex-info (str "the query ran longer than " ms " ms") {:timeout ms})
                       (re-find #"at most|too (large|long|many|deep)|Recursion limit" (ex-message e)) (ex-info "the query has more links or nested conditions than the database takes" {:timeout ms})
                       :else e)))
        (finally (ProgressHandler/clearHandler c)))))))

(defn- value [db sql & params] (ffirst (apply rows db sql params)))
(defn exec! [db sql & params] (locking (:lock db) (run-ps db sql params #(.executeUpdate ^PreparedStatement %))))

;; each relation's current edges as ADJACENCY, per graph, in memory — the
;; cycle check walked them through SQL on every new link (≈ 0.3 s at 40k
;; topics). Built on first use; kept by `apply-changes!`; dropped whole when a
;; transaction rolls back or a graph is cleared, or by the cache's budget
;; (rebuilt on next use — never out of step with the tables).
;; [:rel graph type] → {from #{to …}}

(defn- adjacency-of [db graph type-str]
  (let [k [:rel graph type-str]]
    (or (cache/fetch k)
        (let [es (rows db "SELECT \"from\", \"to\" FROM edges WHERE graph=? AND type=? AND status='accepted' AND to_seq IS NULL" graph type-str)]
          ;; ≈ 150 bytes an edge: two id strings, a set entry, a map entry
          (cache/keep! k (reduce (fn [m [f t]] (update m f (fnil conj #{}) t)) {} es) (* 150 (count es)))))))

(defn- adj-edit! [graph type-str f from to]
  (cache/edit! [:rel graph type-str] #(update % from (fnil f #{}) to)))

(defn- forget-relations! [] (cache/forget! #(= :rel (first %))))

(defn transact!
  "f inside one transaction, under the projection's lock; rolled back when
   f throws or returns {:error …}."
  [{:keys [^Connection conn lock] :as db} f]
  (locking lock
    (.setAutoCommit conn false)
    (try
      (let [r (f)]
        (if (:error r) (do (.rollback conn) (forget-relations!)) (.commit conn))
        r)
      (catch Throwable t
        (forget-relations!)
        ;; a full disk: SQLite has rolled back by itself, and the driver throws at having
        ;; nothing to end (it takes itself out of the transaction first) — `t` is told, not that
        (try (.rollback conn) (catch SQLException _ (try (.setAutoCommit conn true) (catch SQLException _))))
        (throw t))
      (finally (.setAutoCommit conn true)))))

(defmacro ^:private locked [db & body] `(locking (:lock ~db) ~@body))

(defn each-row!
  "Call `f` with the ResultSet at each row of `sql`, streamed, under the
   connection's lock: nothing kept (the galaxies read a graph's every link so)."
  [db f sql & params]
  (locked db
    (run-ps db sql params
            (fn [^PreparedStatement s]
              (with-open [^ResultSet rs (.executeQuery s)]
                (while (.next rs) (f rs)))))))

;; --- the fold's reader over current rows -----------------------------------------

(defn- kw-str [k] (subs (str k) 1))
(defn- edge-data [db graph status from type to]
  (gs/row->edge (value db "SELECT data FROM edges WHERE graph=? AND \"from\"=? AND type=? AND \"to\"=? AND status=? AND to_seq IS NULL"
                       graph from (kw-str type) to status)))
(defn- id-nodes [rs] (map (fn [[id d]] [id (gs/<-json d)]) rs))

(defonce ^:private heads-read (atom {}))   ; graph → [its heads' props text, read]

(defn heads-of
  "Graph `graph`'s heads ({:graph :profile :ontology …}) as its row holds them.
   Read again only when the text changed: a bound graph's heads carry its
   ontology's whole copy, and a build asked for them once per event — re-read
   each time, they were half a typed graph's build (100k topics: 80 s of 155,
   2026-12-21), and every read a new profile, so nothing keyed by it was kept."
  [db graph]
  (let [t (value db "SELECT props FROM heads WHERE graph=?" graph)
        [was v] (get @heads-read graph)]
    (cond (nil? t) {}
          (= t was) v
          :else (let [v (or (read-stored graph "heads" t) {})] (swap! heads-read assoc graph [t v]) v))))

(defn dump
  "Every current row of a graph — what `graph-store/rows->kg` takes."
  [db graph]
  (locked db
    {:nodes (rows db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL" graph)
     :edges (rows db "SELECT status, data FROM edges WHERE graph=? AND to_seq IS NULL" graph)
     :discarded (map first (rows db "SELECT key FROM discarded WHERE graph=?" graph))
     :heads (heads-of db graph)}))

(declare keyed)

(defrecord SqlReader [db graph head]
  fold/Reader
  ;; read once per reader: a reader lives for one check or one projected event, and
  ;; the graph does not move under it — a check asked it per node (a patch of 10 000
  ;; typed nodes spent 7.5 s of 11.5 decoding the profile 10 000 times, 2026-12-20)
  (heads [_] @head)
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
  (keyed [_ kind field value] (keyed db graph kind field value))
  ;; the row standing after event n (its history: from_seq/to_seq), ::fold/now while it is the current one
  (was [_ k n]
    (let [at "from_seq <= ? AND (to_seq IS NULL OR to_seq > ?)"]
      (if (string? k)
        (when-let [[c d to] (first (rows db (str "SELECT class, data, to_seq FROM nodes WHERE graph=? AND id=? AND " at) graph k n n))]
          (if (nil? to) ::fold/now (gs/row->node c d)))
        (let [[from to type] k]
          (when-let [[d t] (first (rows db (str "SELECT data, to_seq FROM edges WHERE graph=? AND \"from\"=? AND type=? AND \"to\"=? AND status='accepted' AND " at)
                                        graph from (kw-str type) to n n))]
            (if (nil? t) ::fold/now (gs/row->edge d)))))))
  (materialize [_] (gs/rows->kg (dump db graph))))

(defn reader
  "A `fold/Reader` over graph `graph`'s current rows — for ONE check or one
   projected event (its heads read once, on first ask)."
  [db graph]
  (->SqlReader db graph (delay (heads-of db graph))))

(defn- key-expr
  "A type's identity value in a node row — the SAME text in the index and the
   query, or SQLite does not use the index. A property is stored under its
   name with a quote before it (graph-store/encode)."
  [field]
  (str "json_extract(data, '" (str/replace (str "$.properties.\"'" field "\"") "'" "''") "')"))

(defn- pathless?
  "Does field `f`'s name hold what no JSON path of SQLite's can say — a double quote, a backslash, a zero byte?"
  [f]
  (some? (re-find #"[\"\\\x00]" f)))

(defn- key-indexes!
  "An expression index per identity field profile `p` declares: (graph,
   kind, value) over the current rows. Made with the rows that bring the
   profile (`apply-changes!`, a refused write takes it back with them) and at
   `open`; one index serves every graph with that field name."
  [db p]
  (doseq [f (distinct (keep :identity (:node-types p))) :when (and (string? f) (not (pathless? f)))]
    (exec! db (str "CREATE INDEX IF NOT EXISTS nodes_key_" (sha16 f) " ON nodes (graph, json_extract(data, '$.kind'), "
                   (key-expr f) ") WHERE to_seq IS NULL"))))

(defn- keyed-sql [field]
  (str "SELECT id FROM nodes WHERE graph=? AND json_extract(data, '$.kind')=? AND " (key-expr field) "=?"
       " AND to_seq IS NULL AND class IN ('concepts','proposals')"))

(defn keyed
  "The current topic and proposal ids of type `kind` whose property `field`
   holds `value` — a type's identity looked up (the patch's keyed nodes, the
   write check's `fold/keyed`), through `key-indexes!`'s index. Called where
   the reader is: under the graph's lock."
  [db graph kind field value]
  (if (pathless? field)
    ;; a name no JSON path can say: the type's rows, decoded
    (for [[id c d] (rows db "SELECT id, class, data FROM nodes WHERE graph=? AND json_extract(data, '$.kind')=? AND to_seq IS NULL AND class IN ('concepts','proposals')"
                         graph (gs/encode kind))
          :when (= value (get-in (second (gs/row->node c d)) [:properties field]))]
      id)
    (mapv first (rows db (keyed-sql field) graph (gs/encode kind) (gs/encode value)))))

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
      ;; `reviewed` too: a type made a record type marks its rows «record» (E8)
      (exec! db "UPDATE nodes SET text=?, text_hash=?, reviewed=? WHERE rowid=?" (:text r) (:text_hash r) (:reviewed r) rid)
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
      (let [rid (value db "INSERT INTO nodes (graph, id, from_seq, to_seq, class, status, title, short, parent, text, text_hash, data, reviewed) VALUES (?,?,?,NULL,?,?,?,?,?,?,?,?,?) RETURNING rowid"
                       graph (:id n) s (:class n) (:status n) (:title n) (:short n) (:parent n) (:text n) (:text_hash n) (:data n) (:reviewed n))]
        (fts-insert! db rid n)))
    (doseq [[from type to] removed-edges]
      (close-edge! from type to)
      (adj-edit! graph type disj from to))
    (doseq [e edges]
      (close-edge! (:from e) (:type e) (:to e))
      (exec! db "INSERT INTO edges (graph, \"from\", type, \"to\", from_seq, to_seq, status, data, reviewed) VALUES (?,?,?,?,?,NULL,?,?,?)" graph (:from e) (:type e) (:to e) s (:status e) (:data e) (:reviewed e))
      (adj-edit! graph (:type e) (if (= "accepted" (:status e)) conj disj) (:from e) (:to e)))
    (doseq [k discarded] (exec! db "INSERT OR IGNORE INTO discarded VALUES (?,?,?)" graph k s))
    ;; the version is set by the first row only (a graph's first event, or a rebuild
    ;; from scratch — `clear!` went first): a write onto rows of another version
    ;; must not pass them off as this one's, or they are never rebuilt
    (exec! db "INSERT INTO heads (graph, seq, last_id, fold) VALUES (?,?,?,?)
               ON CONFLICT(graph) DO UPDATE SET seq=excluded.seq, last_id=excluded.last_id"
           graph s last-id version)
    (when heads
      (exec! db "UPDATE heads SET props=? WHERE graph=?" (pr-str heads) graph)
      (key-indexes! db (:profile heads)))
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
  [db graph head events persist! & [prepare!]]
  (transact! db
             (fn []
               ;; `prepare!` first, in the same transaction (graphs/replace!: the old rows go)
               (when prepare! (prepare!))
               (or (first (keep-indexed (fn [i e]
                                          (if-let [err (fold/guard-with (reader db graph) e)]
                                            {:error err :event (:ev/id e)}
                                            (do (project! db graph (+ head i 1) e) nil)))
                                        events))
                   (do (persist!) nil)))))

(defn clear-rows!
  "A graph's rows gone — call inside a transaction (`clear!` is one)."
  [db graph]
  (cache/forget-graph! graph)   ; its relations, its matrices
  (doseq [[rid] (rows db "SELECT rowid FROM nodes WHERE graph=? AND to_seq IS NULL" graph)]
    (exec! db "DELETE FROM nodes_fts WHERE rowid=?" rid))
  (doseq [t ["nodes" "edges" "discarded" "heads"]]
    (exec! db (str "DELETE FROM " t " WHERE graph=?") graph)))

(defn clear! [db graph] (transact! db #(clear-rows! db graph)))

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

(defn stale-version?
  "Has `graph` rows, at its `n` events, of another `projection-version` (a
   release changed what the fold writes) — still good to read while they are
   rebuilt aside?"
  [db graph n]
  (let [{s :seq f :fold} (head db graph)]
    (and (pos? n) (= n s) (not= f version))))

(def ^:private aside-mark "\u0001")   ; in no graph id (a URN): rows built aside are told apart by it

(defn graphs-of-another-version
  "Every graph whose rows carry another `projection-version`."
  [db]
  (locked db (mapv first (rows db "SELECT graph FROM heads WHERE fold IS NOT ? AND graph NOT LIKE ?" version (str "%" aside-mark "%")))))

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

(defn rebuild-queued!
  "Note in the database that `graph` is rebuilt aside to this version: a
   restart (a crash midway) finds it in `rebuilds-left` and starts it again."
  [db graph]
  (locked db (exec! db "INSERT OR REPLACE INTO rebuilds VALUES (?,?)" graph version)))

(defn rebuild-over! [db graph] (locked db (exec! db "DELETE FROM rebuilds WHERE graph=?" graph)))

(defn rebuilds-left
  "The graphs whose rebuild aside a stopped process left unfinished."
  [db]
  (locked db (mapv first (rows db "SELECT graph FROM rebuilds"))))

(defn swap-in!
  "Replay `later` (the events after the first `from`) onto the rows built
   aside, then give them `graph`'s name — and end its rebuild — in one
   transaction."
  [db graph from later]
  (let [aside (aside-name graph)]
    (transact! db #(doseq [[i e] (map-indexed vector later)] (project! db aside (+ from i 1) e)))
    ;; same head seq, other rows: a kept relation or matrix would pass for current
    (cache/forget! #(#{graph aside} (second %)))
    (transact! db (fn []
                    (doseq [[rid] (rows db "SELECT rowid FROM nodes WHERE graph=? AND to_seq IS NULL" graph)]
                      (exec! db "DELETE FROM nodes_fts WHERE rowid=?" rid))
                    (doseq [t ["nodes" "edges" "discarded" "heads"]]
                      (exec! db (str "DELETE FROM " t " WHERE graph=?") graph)
                      (exec! db (str "UPDATE " t " SET graph=? WHERE graph=?") graph aside))
                    (exec! db "DELETE FROM rebuilds WHERE graph=?" graph)
                    nil))))

(defn ensure!
  "Rebuild a graph whose rows lag its `n` events or carry another
   `projection-version`. → ms spent rebuilding, or nil."
  [db graph n events-fn]
  (let [{s :seq f :fold} (head db graph)]
    (when-not (or (and (zero? n) (nil? s)) (and (= n s) (= f version)))
      (let [t (System/nanoTime)]
        (rebuild! db graph (events-fn))
        (quot (- (System/nanoTime) t) 1000000)))))

;; --- reads (the shapes graphstore.js answers, as JSON) -----------------------------

(defn structure
  "The structure as one JSON string, built by SQLite — nodes by id, links by
   their ends: ONE order whatever plan SQLite takes (the current rows'
   indexes hold it, no sort)."
  [db graph]
  (locked db
    (str "{\"nodes\":" (value db "SELECT json_group_array(json_array(id, class, status, title, short, parent)) FROM (SELECT id, class, status, title, short, parent FROM nodes WHERE graph=? AND to_seq IS NULL ORDER BY id)" graph)
         ",\"edges\":" (value db "SELECT json_group_array(json_array(\"from\", type, \"to\", status)) FROM (SELECT \"from\", type, \"to\", status FROM edges WHERE graph=? AND to_seq IS NULL ORDER BY \"from\", type, \"to\")" graph)
         "}")))

(defn dump-json
  "Every current row of `graph` as one JSON string built by SQLite (the Worker's
   `dumpJson`), with the head — the browser builds its graph from it instead of
   replaying the log."
  [db graph]
  (locked db
    (let [[n last-id] (first (rows db "SELECT seq, last_id FROM heads WHERE graph=?" graph))]
      (str "{\"head\":" (or n 0) ",\"lastId\":" (json/write-str last-id)
           ;; one order whatever plan SQLite takes: nodes by id, links by their ends
           ",\"nodes\":" (value db "SELECT json_group_array(json_array(id, class, json(data))) FROM (SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL ORDER BY id)" graph)
           ",\"edges\":" (value db "SELECT json_group_array(json_array(status, json(data))) FROM (SELECT status, data FROM edges WHERE graph=? AND to_seq IS NULL ORDER BY \"from\", type, \"to\")" graph)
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

(defn concept-counts
  "{graph topics} for every projected graph — one scan of the class index (the Graphs view's list).
   An include's declarations (`reviewed` «include») are not the graph's own: left out."
  [db]
  (locked db (into {} (rows db "SELECT graph, sum(reviewed IS NOT 'include') FROM nodes WHERE class='concepts' AND to_seq IS NULL GROUP BY graph"))))

(defn course-list
  "{graph [{:id :title :targets n}]} — every projected graph's courses, for
   the Graphs list and the learner's catalog across graphs not opened yet."
  [db]
  (locked db
    (reduce (fn [m [g id title n]] (update m g (fnil conj []) {:id id :title title :targets (or n 0)}))
            {} (rows db (str "SELECT graph, id, title, json_array_length(json_extract(data, '$.targets'))"
                             " FROM nodes WHERE class='courses' AND to_seq IS NULL ORDER BY graph, title")))))

(defn concept-count [db graph]
  (or (value db "SELECT count(*) FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL" graph) 0))

(def hubs-n "How many hubs a window names (`hubs`)." 20)

(defn hubs
  "The `hubs-n` most connected topics of `graph` — [[id title degree] …],
   degree = its current accepted edges either way, grounded-in aside; most
   first, ties by id. One GROUP BY over the edges; kept per head."
  [db graph]
  (locked db
    (let [s (value db "SELECT seq FROM heads WHERE graph=?" graph)
          [k v] (cache/fetch [:hubs graph])]
      (if (and v (= k s))
        v
        (let [live " FROM edges WHERE graph=? AND to_seq IS NULL AND status='accepted' AND type<>'grounded-in'"
              ;; ranked before the join, so only the top few are looked up.
              ;; ponytail: ≈ 50 ms at 5 000 topics, ≈ 0.55 s at 40 000 (one GROUP BY
              ;; over every live edge) once per head; a degree column kept by
              ;; apply-changes! if that is too slow
              v (vec (rows db (str "SELECT n.id, n.title, d.deg FROM (SELECT id, count(*) deg FROM (SELECT \"from\" id" live
                                   " UNION ALL SELECT \"to\"" live ") GROUP BY id ORDER BY deg DESC, id LIMIT " (* 10 hubs-n) ") d"
                                   " JOIN nodes n ON n.graph=? AND n.id=d.id AND n.to_seq IS NULL AND n.class='concepts'"
                                   " ORDER BY d.deg DESC, n.id LIMIT " hubs-n)
                           graph graph graph))]
          (cache/keep! [:hubs graph] [s v] (* 200 (inc (count v))))
          v)))))

(defn- default-centre
  "A big graph opens on its most connected topic (Denis 2026-12-02: «find
   nodes with most connections and build around them»); with no links yet,
   on the first topic."
  [db graph]
  (or (ffirst (hubs db graph))
      (value db "SELECT id FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL ORDER BY id LIMIT 1" graph)))

(defn window-ids
  "Up to `limit` topic ids around `centre` (nearest first, by edges either
   way, `grounded-in` aside), or around the topic changed last."
  [db graph centre limit]
  (let [concept? (fn [ids] (set (map first (in-chunks db "SELECT id FROM nodes WHERE graph=? AND +class='concepts' AND to_seq IS NULL AND id" [graph] ids))))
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

(def hub-cap
  "How many edges to topics OUTSIDE a browser's window one topic brings
   (wiki/Big-Graphs.md slice 3): a hub with tens of thousands of links would
   pull them all, and their far ends, into the browser."
  50)

(defn- cap-edges
  "Edge rows [status data from to type]: those between two of `ids` (and
   grounded-in) all; of each topic's edges to a far end outside `ids`, the
   first `cap` by type, far end. {:edges :hidden {topic n-left-out}}."
  [edge-rows ids cap]
  (let [in? (set ids)
        out-of (fn [[_ _ f t ty]] (when (not= "grounded-in" ty)
                                    (cond (and (in? f) (not (in? t))) [f t]
                                          (and (in? t) (not (in? f))) [t f])))
        by-topic (group-by (comp first out-of) (filter out-of edge-rows))
        kept (mapcat (fn [[_ es]] (take cap (sort-by (fn [[_ _ _ _ ty :as e]] [ty (second (out-of e))]) es))) by-topic)]
    {:edges (concat (remove out-of edge-rows) kept)
     :hidden (into {} (for [[id es] by-topic :when (> (count es) cap)] [id (- (count es) cap)]))}))

(def part-cap
  "At most this many rows of each kind in one part of a graph (`window-rows`):
   the edges touching its topics, their material, the small classes — a hub
   topic with 100 000 links, or 100 000 proposals waiting, must not bring the
   whole graph into one answer (a window, a report, an MCP read)."
  20000)

(defn window-rows
  "The rows of `graph` around topic ids `ids`: those topics, their material
   (rows whose parent is one), every edge touching them and the topics at their
   far ends, the proposals and the small classes (sources, questions, courses
   …), the discarded keys and the heads — `graph-store/rows->kg`'s shape, data
   as the stored JSON (strings). `ids` empty: the heads and the small classes.
   With `cap` (a browser's window), at most `cap` edges per topic to far ends
   outside `ids` (`cap-edges`); :hidden {topic n} says how many were left out.
   Without (MCP's parts), every edge. Each kind of row cut at `part-cap`."
  [db graph ids & [cap]]
  (locked db
    ;; ponytail: a hub's edges are read (up to part-cap), then capped here; cap in SQL if that is too slow
    (let [lim (str " LIMIT " part-cap)
          all-edges (vec (take part-cap (distinct (concat (in-chunks db "SELECT status, data, \"from\", \"to\", type FROM edges WHERE graph=? AND to_seq IS NULL AND \"from\"" [graph] ids lim)
                                                          (in-chunks db "SELECT status, data, \"from\", \"to\", type FROM edges WHERE graph=? AND to_seq IS NULL AND \"to\"" [graph] ids lim)))))
          {edge-rows :edges hidden :hidden} (if cap (cap-edges all-edges ids cap) {:edges all-edges :hidden {}})
          far (remove (set ids) (distinct (mapcat (fn [[_ _ f t]] [f t]) edge-rows)))]
      {:nodes (vec (distinct (concat (in-chunks db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL AND id" [graph] (concat ids far))
                                     (take part-cap (in-chunks db "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL AND parent" [graph] ids lim))
                                     ;; the small classes named (fold's `filed` but concepts, objects, items):
                                     ;; through nodes_class — a NOT IN scanned every row (0.4 s at 100k topics)
                                     (rows db (str "SELECT id, class, data FROM nodes WHERE graph=? AND to_seq IS NULL AND class IN ('proposals','sources','questions','courses','cqs')" lim) graph))))
       :edges (mapv (fn [[st d]] [st d]) edge-rows)
       :hidden hidden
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
                            " AND NOT EXISTS (SELECT 1 FROM edges e WHERE e.graph=n.graph AND e.to_seq IS NULL AND e.status='accepted' AND e.type<>'grounded-in' AND (e.\"from\"=n.id OR e.\"to\"=n.id))"
                            ;; an included declaration nothing uses is no pitfall (wiki/Ontology-Includes.md § 2.6)
                            " AND json_extract(n.data, '$.\"included-from\"') IS NULL")]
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
   (its id string) and/or touching node `node`, only those a person reviewed
   when `reviewed?`: {:rows [[status data from to]] — the first `cap` — :total n}."
  [db graph rel node cap & [reviewed?]]
  (locked db
    (let [where (str "graph=? AND to_seq IS NULL AND status='accepted'"
                     ;; grounded-in only when asked for (graph-tools/list-edges' rule)
                     (if rel " AND type=?" " AND type<>'grounded-in'") (when node " AND (\"from\"=? OR \"to\"=?)")
                     (when reviewed? " AND reviewed IS NOT NULL"))
          params (cond-> [graph] rel (conj rel) node (conj node node))]
      {:rows (apply rows db (str "SELECT status, data, \"from\", \"to\" FROM edges WHERE " where " ORDER BY type, \"from\", \"to\" LIMIT " (long cap)) params)
       :total (apply value db (str "SELECT count(*) FROM edges WHERE " where) params)})))

(defn node-page
  "Current topics, optionally of node type `kind` (its id string), only those
   a person reviewed when `reviewed?`: {:ids — the first `cap` by title — :total n}."
  [db graph kind cap & [reviewed?]]
  (locked db
    (let [where (str "graph=? AND class='concepts' AND to_seq IS NULL" (when kind " AND json_extract(data, '$.kind')=?")
                     (when reviewed? " AND reviewed IS NOT NULL"))
          params (cond-> [graph] kind (conj (str ":" kind)))]
      {:ids (mapv first (apply rows db (str "SELECT id FROM nodes WHERE " where " ORDER BY title LIMIT " (long cap)) params))
       :total (apply value db (str "SELECT count(*) FROM nodes WHERE " where) params)})))

;; --- reviewed (fold/reviewed?): the counter and the queue, through nodes_review ---

(def ^:private accepted-topics "graph=? AND class='concepts' AND status='accepted' AND to_seq IS NULL")

(defn review-counts
  "{:topics n :reviewed n}: `graph`'s accepted topics, and how many of them a
   person reviewed since they last changed."
  [db graph]
  (locked db (let [[t r] (first (rows db (str "SELECT count(*), count(reviewed) FROM nodes WHERE " accepted-topics) graph))]
               {:topics (or t 0) :reviewed (or r 0)})))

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

(defn- part-json
  "Rows of a part of `graph` (`window-rows`) in `dump-json`'s shape, plus
   `extra` under key `k` (\"window\", \"scene\")."
  [db graph {:keys [nodes edges discarded heads]} k extra]
  (let [[n last-id] (locked db (first (rows db "SELECT seq, last_id FROM heads WHERE graph=?" graph)))
        arr (fn [xs f] (str "[" (str/join "," (map f xs)) "]"))]
    (str "{\"head\":" (or n 0) ",\"lastId\":" (json/write-str last-id)
         ",\"nodes\":" (arr nodes (fn [[id c d]] (str "[" (json/write-str id) "," (json/write-str c) "," d "]")))
         ",\"edges\":" (arr edges (fn [[st d]] (str "[" (json/write-str st) "," d "]")))
         ",\"discarded\":" (json/write-str (vec discarded))
         ",\"heads\":" (json/write-str (pr-str heads))
         ",\"" k "\":" (json/write-str extra) "}")))

(defn window-json
  "The window of `graph` around topic ids `ids` (`window-rows`) in
   `dump-json`'s shape plus \"window\": {centre, total, whole: false, ids,
   hidden?} — hidden: {topic n} of the topics whose links were capped (`hub-cap`)."
  [db graph {:keys [centre ids]}]
  (let [{:keys [hidden] :as r} (window-rows db graph ids hub-cap)]
    ;; ids: the topics walked, nearest first — the browser re-centres before
    ;; its focus leaves the inner part
    (part-json db graph r "window" (cond-> {:centre centre :total (locked db (concept-count db graph)) :whole false :ids ids
                                            :hubs (hubs db graph)}
                                     (seq hidden) (assoc :hidden hidden)))))

(defn scene-json
  "A SCENE of `graph` (wiki/Views.md): topic ids `ids` as a window's rows —
   those topics, their material, the links AMONG them, the small classes, the
   heads — plus \"scene\": `extra` with :ids and :hidden {topic n}, how many
   of its links lead out of the scene (not sent: a scene is what it shows)."
  [db graph ids extra]
  (let [{:keys [hidden] :as r} (window-rows db graph ids 0)]
    (part-json db graph r "scene" (cond-> (assoc extra :ids ids) (seq hidden) (assoc :hidden hidden)))))

;; --- the steps of a scene (wiki/Views.md; loretile.server.scenes) ---------------------

(defn topics-of
  "Those of `ids` that are current topics, as a set. `+class`: not through
   nodes_class — SQLite took it over nodes_now and scanned every topic per
   500 ids (an expand at 100k topics: 1 s; also `window-ids`, `of-kind`)."
  [db graph ids]
  (locked db (set (map first (in-chunks db "SELECT id FROM nodes WHERE graph=? AND +class='concepts' AND to_seq IS NULL AND id" [graph] ids)))))

(defn links-from
  "[[id neighbour] …] — the current accepted links of `ids`: `dir` \"out\"
   (id → neighbour), \"in\" (neighbour → id) or \"both\"; of relation `rel`
   (its id string) only, else every relation but grounded-in. Each query (500
   ids) is cut at `cap` rows: a hub with a million links reads `cap`."
  [db graph ids rel dir cap]
  (let [q (fn [near far] (in-chunks db (str "SELECT \"" near "\", \"" far "\" FROM edges WHERE graph=? AND to_seq IS NULL AND status='accepted'"
                                            (if rel " AND type=?" " AND type<>'grounded-in'") " AND \"" near "\"")
                                    (if rel [graph rel] [graph]) ids (str " LIMIT " (long cap))))]
    (locked db (vec (concat (when (#{"out" "both"} dir) (q "from" "to"))
                            (when (#{"in" "both"} dir) (q "to" "from")))))))

(defn titles-at
  "{id title} of these ids as their rows stood after event `n`."
  [db graph ids n]
  (locked db (into {} (in-chunks db "SELECT id, title FROM nodes WHERE graph=? AND from_seq <= ? AND (to_seq IS NULL OR to_seq > ?) AND id"
                                 [graph n n] ids))))

(defn data-at
  "{id data} of these ids — the stored JSON text of each — as their rows
   stood after event `n` (`n` nil: as they stand)."
  [db graph ids n]
  (locked db (into {} (if n
                        (in-chunks db "SELECT id, data FROM nodes WHERE graph=? AND from_seq <= ? AND (to_seq IS NULL OR to_seq > ?) AND id" [graph n n] ids)
                        (in-chunks db "SELECT id, data FROM nodes WHERE graph=? AND to_seq IS NULL AND id" [graph] ids)))))

(defn changed-since
  "Those of `ids` whose current row was written after event `n` (their
   content changed since), as a set."
  [db graph ids n]
  (locked db (set (map first (in-chunks db "SELECT id FROM nodes WHERE graph=? AND to_seq IS NULL AND from_seq > ? AND id" [graph n] ids)))))

(defn kg->dump-json
  "A folded kg in `dump-json`'s shape (nodes [id class data], edges [status
   data], data inline; discarded; heads as EDN) — what the server answers for
   a graph folded from a FILTERED log (`graphs/view`: the past view, a pinned
   learner). The browser reads it back with `graph-store/kg-from-dump`;
   `extra` = more top-level fields (head, cut, changes …). Here, not in
   graph_store.cljc: the browser's code has no use for a server-only codec."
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
  "Words → an FTS5 query: every word as a prefix, any of them (graphstore.js
   `ftsQuery`) — words of one letter dropped, but where `min-len` says (a
   form's picker searches from the first letter typed)."
  [text & [min-len]]
  (->> (str/split (gs/fold-yo (str/lower-case (or text ""))) #"[^\p{L}\p{N}_]+")
       (filter #(>= (count %) (or min-len 2)))
       (map #(str "\"" (str/replace % "\"" "") "\"*"))
       (str/join " OR ")))

(defn phrase-query
  "The text as written → an FTS5 phrase: its words, adjacent, in order."
  [text]
  (let [ws (filter seq (str/split (gs/fold-yo (str/lower-case (or text ""))) #"[^\p{L}\p{N}_]+"))]
    (when (seq ws) (str "\"" (str/join " " (map #(str/replace % "\"" "") ws)) "\""))))

(defn- fts
  "[[id class title short parent score]] best first, by FTS5 bm25 — the parent
   names a material hit's topic (as the browser's store answers). `verbatim?`:
   the text as a phrase, not any of its words. `kinds` (type names): only
   nodes of those types (a form's picker)."
  [db graph text limit & [verbatim? kinds]]
  (let [q (if verbatim? (phrase-query text) (fts-query text (when (seq kinds) 1)))
        ks (mapv #(str ":" %) kinds)
        of-kinds (when (seq ks) (str " AND json_extract(n.data, '$.kind') IN (" (str/join "," (repeat (count ks) "?")) ")"))]
    (cond
      ;; a picker with nothing typed yet: the first nodes of its types, by title
      (and (seq ks) (str/blank? text))
      (locked db (apply rows db (str "SELECT n.id, n.class, n.title, n.short, n.parent, 0.0 FROM nodes n"
                                     " WHERE n.graph=? AND n.class='concepts' AND n.status='accepted' AND n.to_seq IS NULL" of-kinds
                                     " ORDER BY lower(n.title), n.id LIMIT ?")
                        (concat [graph] ks [limit])))
      (str/blank? q) []
      :else
      ;; a word in the title counts most, then in a search field, then elsewhere
      (locked db (apply rows db (str "SELECT n.id, n.class, n.title, n.short, n.parent, -bm25(nodes_fts, 10.0, 4.0, 1.0) AS score
                                      FROM nodes_fts f JOIN nodes n ON n.rowid = f.rowid
                                      WHERE nodes_fts MATCH ? AND n.graph=? AND n.to_seq IS NULL"
                                     of-kinds
                                     " ORDER BY bm25(nodes_fts, 10.0, 4.0, 1.0) LIMIT ?")
                        (concat [q graph] ks [limit]))))))

(defn delta-since
  "What changed in `graph`'s current rows after event `s`, data inline as the
   stored JSON — the rows a browser applies instead of folding (wiki/Graph-Store.md
   § Backend mode, step 3; `graph-rows/rows->delta`): rows opened since and
   still current; ids whose rows closed with none current (removed); edges
   likewise by [from type to status]; keys discarded since; the heads; where
   the graph stands now. With `u` (an event count): the same between events
   `s` and `u`, the rows as they stood after event `u` (their history:
   from_seq/to_seq) — one page of the feed (`page-end`); :more when `u` is
   short of the head, :last-id only when it is not."
  ([db graph s] (delta-since db graph s nil))
  ([db graph s u]
   (locked db
     (let [[n last-id] (first (rows db "SELECT seq, last_id FROM heads WHERE graph=?" graph))
           u (when (and u (< u (or n 0))) u)
           ;; standing after event u (alias `t`), as SQL and its params
           at (fn [t] (if u [(str t "from_seq <= ? AND (" t "to_seq IS NULL OR " t "to_seq > ?)") [u u]] [(str t "to_seq IS NULL") []]))
           [now now-ps] (at "")
           [now-c now-c-ps] (at "c.")
           [closed closed-ps] (if u ["to_seq > ? AND to_seq <= ?" [s u]] ["to_seq > ?" [s]])
           q (fn [sql & ps] (apply rows db sql (flatten ps)))]
       {:head (or u n 0) :last-id (when-not u last-id) :more (some? u)
        :nodes (q (str "SELECT id, class, data FROM nodes WHERE graph=? AND " now " AND from_seq > ?") graph now-ps s)
        :removed (mapv first (q (str "SELECT DISTINCT id FROM nodes o WHERE graph=? AND " closed "
                                      AND NOT EXISTS (SELECT 1 FROM nodes c WHERE c.graph=o.graph AND c.id=o.id AND " now-c ")")
                                graph closed-ps now-c-ps))
        :edges (q (str "SELECT status, data FROM edges WHERE graph=? AND " now " AND from_seq > ?") graph now-ps s)
        :removed-edges (q (str "SELECT DISTINCT \"from\", type, \"to\", status FROM edges o WHERE graph=? AND " closed "
                                AND NOT EXISTS (SELECT 1 FROM edges c WHERE c.graph=o.graph AND c.\"from\"=o.\"from\" AND c.type=o.type
                                                AND c.\"to\"=o.\"to\" AND c.status=o.status AND " now-c ")")
                          graph closed-ps now-c-ps)
        :discarded (mapv first (q (str "SELECT key FROM discarded WHERE graph=? AND seq > ?" (when u " AND seq <= ?")) graph s (if u [u] [])))
        :heads (value db "SELECT props FROM heads WHERE graph=?" graph)}))))

(defn page-end
  "The event count a page of `graph`'s changes after event `s` ends at: as far
   as `limit` row changes (opened or closed rows) reach, at least one event
   (an event is never split — one write, one request, its own size bound);
   nil when everything after `s` fits."
  [db graph s limit]
  (locked db
    (when-let [x (value db "SELECT k FROM (SELECT from_seq AS k FROM nodes WHERE graph=? AND from_seq > ?
                                         UNION ALL SELECT to_seq FROM nodes WHERE graph=? AND to_seq > ?
                                         UNION ALL SELECT from_seq FROM edges WHERE graph=? AND from_seq > ?
                                         UNION ALL SELECT to_seq FROM edges WHERE graph=? AND to_seq > ?)
                        ORDER BY k LIMIT 1 OFFSET ?" graph s graph s graph s graph s limit)]
      (max (dec x) (inc s)))))

;; --- vectors ------------------------------------------------------------------------

(defn pending
  "[[hash text]] — current texts of every graph with no vector for `model`.
   Shipped PACKS (urn:loretile:pack:*) are not embedded: their declarations
   are embedded where they are included, and a pack's texts would spend every
   server's daily embedding budget for nothing."
  [db model limit]
  (locked db (rows db "SELECT DISTINCT n.text_hash, n.text FROM nodes n
                       WHERE n.to_seq IS NULL AND n.text <> ''
                         AND n.graph NOT LIKE 'urn:loretile:pack:%'
                         AND NOT EXISTS (SELECT 1 FROM vectors v WHERE v.hash = n.text_hash AND v.model = ?)
                       LIMIT ?" model limit)))

(defn f32-bytes ^bytes [v]
  (let [b (.order (ByteBuffer/allocate (* 4 (count v))) ByteOrder/LITTLE_ENDIAN)]   ; = a JS Float32Array
    (doseq [x v] (.putFloat b (float x)))
    (.array b)))

(defn bytes-f32 ^floats [^bytes bs]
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
;; kept in memory as ONE normalized matrix per graph and model, made again only
;; when the graph or its vectors changed — a query is one pass of dot products,
;; no rows read, nothing decoded (before: every vector of the graph read and
;; decoded per query). The rows are kept as 8-bit integers, a scale per row
;; (symmetric: row ≈ scale × bytes, scale = the row's largest |x| / 127): a
;; quarter of the floats' memory (100k×384: 38 MB, not 154 MB). Per row, not
;; one scale for all: a row whose values are all small keeps its 127 steps
;; instead of using a few. Recall@10 against an exact float cosine sort at
;; 100k×384: 0.985 random, 0.978 clustered, 0.93 near-duplicate clusters (a
;; swap at rank 10/11 within the rounding); the exact top 10 is always within
;; the int8 top 40, and `search` asks for 2 × limit — so no re-ranking (it
;; would need the floats kept, the memory this saves). Speed as the floats'.

(defn- quantize
  "Rows `vs` ([[id float-array]], all `dim` long) → {:ids :dim :m :scale}:
   row i normalized, then m[i*dim+j] = round(x_j / scale[i])."
  [vs ^long dim]
  (let [n (count vs)
        m (byte-array (* dim n))
        scale (float-array n)]
    (dotimes [i n]
      (let [^floats v (second (vs i))
            base (* i dim)
            norm (Math/sqrt (areduce v j s 0.0 (+ s (* (aget v j) (aget v j)))))
            big (areduce v j mx 0.0 (max mx (Math/abs (aget v j))))
            ;; x / norm / (big / norm / 127) = x × 127 / big
            f (if (pos? big) (/ 127.0 big) 0.0)]
        (aset scale i (float (if (pos? big) (/ big norm 127.0) 0.0)))
        (dotimes [j dim] (aset m (+ base j) (byte (Math/round (* f (aget v j))))))))
    {:ids (mapv first vs) :dim dim :m m :scale scale}))

(defn- matrix
  "Graph `graph`'s vectors for `model` as {:ids :dim :m :scale} — rows
   normalized and quantized, row i is ids[i] — kept until the graph or the
   vectors change, or the cache's budget drops it.
   [:matrix graph model] → {:key [head written] :ids :dim :m :scale}"
  [db graph model]
  (let [k [(:seq (head db graph)) @vectors-written]
        kept (cache/fetch [:matrix graph model])]
    (if (= k (:key kept))
      kept
      (let [vs (vectors db graph model)
            r (assoc (quantize vs (long (if (seq vs) (alength ^floats (second (first vs))) 0))) :key k)]
        ;; n×dim bytes, a float scale per row, and ≈ 100 bytes an id
        (cache/keep! [:matrix graph model] r
                     (+ (alength ^bytes (:m r)) (* 4 (count vs)) (* 100 (count vs))))))))

(defn- dot
  "Row `base`..`base+dim` of `m` (bytes) dotted with `q`, unscaled. Its own
   primitive fn: a loop written inline as an argument compiles to a closure
   returning a boxed Object (and the aset taking it went reflective — 1.1 s a
   query at 100k×384). Four sums side by side: one sum is a chain of adds,
   each waiting on the last."
  ^long [^bytes m ^ints q ^long base ^long dim]
  (let [end (- dim 3)]
    (loop [j 0 a 0 b 0 c 0 d 0]
      (if (< j end)
        (let [i (unchecked-add base j)]
          (recur (unchecked-add j 4)
                 (unchecked-add a (unchecked-multiply (aget m i) (aget q j)))
                 (unchecked-add b (unchecked-multiply (aget m (unchecked-inc i)) (aget q (unchecked-inc j))))
                 (unchecked-add c (unchecked-multiply (aget m (unchecked-add i 2)) (aget q (unchecked-add j 2))))
                 (unchecked-add d (unchecked-multiply (aget m (unchecked-add i 3)) (aget q (unchecked-add j 3))))))
        (loop [j j acc (unchecked-add (unchecked-add a b) (unchecked-add c d))]   ; the last dim mod 4
          (if (< j dim)
            (recur (unchecked-inc j) (unchecked-add acc (unchecked-multiply (aget m (unchecked-add base j)) (aget q j))))
            acc))))))

(defn- nearest-in
  "The ids of the `k` rows of matrix `mx` closest to `q` by cosine, best first
   (rows normalized: the dot product orders them as cosine does, up to the
   rows' rounding)."
  [{:keys [ids dim m scale]} q k]
  (let [n (count ids) dim (long (or dim 0)) k (long k)]
    (if (or (zero? n) (not= dim (count q)) (< k 1))
      []
      (let [m ^bytes m
            scale ^floats scale
            ;; the query in 16-bit steps (its rounding ~1/65 000, the rows' ~1/250):
            ;; integer products, no byte → double conversion per element
            big (reduce max 0.0 (map #(Math/abs (double %)) q))
            q (int-array (map #(Math/round (/ (* 32767.0 (double %)) (if (pos? big) big 1.0))) q))
            scores (double-array n)
            ;; the k best without sorting every row: a min-heap of k row numbers;
            ;; a row enters only when it beats the heap's worst, so past the first
            ;; k rows the heap is barely touched
            pq (java.util.PriorityQueue. (int (inc k)) (fn [a b] (Double/compare (aget scores (int a)) (aget scores (int b)))))]
        ;; rows are independent: their dot products on every core (one core:
        ;; ~100 ms at 100k×384, the arithmetic itself; split: ~15 ms)
        (.forEach (.parallel (java.util.stream.IntStream/range 0 n))
                  (reify java.util.function.IntConsumer
                    (accept [_ i] (aset scores i (* (aget scale i) (dot m q (* i dim) dim))))))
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
   semantic hits by reciprocal rank fusion, words only without `vec`. `why?`:
   each row ends with why it matched — \"words\", \"meaning\" or \"both\".
   `kinds` (type names): words only, over nodes of those types (a form's
   picker finds a record by its name or key — wiki/Typed-Ontology.md)."
  ;; `qv`, never `vec`: a local named vec shadowed clojure.core/vec below
  [db graph {:keys [text model mode limit why? kinds] qv :vec :or {mode "hybrid" limit 20}}]
  (let [rows (fn [scored why] (let [info (into {} (map (juxt first identity)) (rows-of db graph (map first scored)))]
                                (vec (for [[id score] scored :let [r (info id)] :when r] (cond-> (conj r score) why? (conj (why id)))))))
        words-only (fn [hits] (cond->> (vec hits) why? (mapv #(conj % "words"))))
        near #(nearest-in (matrix db graph model) qv (* 2 limit))]
    (case (if (seq kinds) "kinds" mode)
      "kinds" (words-only (fts db graph text limit false kinds))
      "verbatim" (words-only (take limit (fts db graph text limit true)))
      "semantic" (if (and qv model) (rows (map-indexed (fn [i id] [id (/ 1.0 (+ 61 i))]) (take limit (near))) (constantly "meaning")) [])
      (let [words (fts db graph text (* 2 limit))]
        (if (and qv model)
          (let [w (set (map first words)) n (near) m (set n)]
            (rows (rrf [(map first words) n] limit) #(cond (and (w %) (m %)) "both" (w %) "words" :else "meaning")))
          (words-only (take limit words)))))))

(defn spent
  "Tokens spent on `day` — the embedder's (`spend`), or `table` \"llm_spend\" (the AI model calls')."
  ([db day] (spent db "spend" day))
  ([db table day] (locked db (or (value db (str "SELECT tokens FROM " table " WHERE day=?") day) 0))))
(defn spend!
  ([db day n] (spend! db "spend" day n))
  ([db table day n]
   (locked db (exec! db (str "INSERT INTO " table " VALUES (?,?) ON CONFLICT(day) DO UPDATE SET tokens = tokens + excluded.tokens") day n))))
