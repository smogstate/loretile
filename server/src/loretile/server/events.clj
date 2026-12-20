(ns loretile.server.events
  "The event store — the truth, append only (wiki/Graph-Store.md). A graph's
   log is a sequence of BATCHES, one per accepted POST, numbered 1, 2, …: the
   seq every browser agrees on. Behind the `Events` protocol; the one store
   is SQLite (sqlite:///…, [:graphs :url]): the `events` table in the
   projection's own file, so a batch commits in the same transaction as its
   rows (a projection rebuild clears only the projection's tables).

   ponytail: one server process writes (graphs.clj's per-graph lock); the
   primary key makes a second writer of the same batch fail, not corrupt the log."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [loretile.server.projection :as proj]))

(defprotocol Events
  (graph-ids [s] "every graph with a stored batch, sorted")
  (batches [s gid] "[[n events] …] — every committed batch, ascending")
  (batches-after [s gid n] "[[n events] …] — the batches after batch `n`, ascending")
  (known [s gid ids] "{event-id request-hash-or-nil} of those `ids` the graph already holds")
  (summary [s gid] "{:seq :meta} — the last batch and what the list shows (graphs/meta-of), or nil")
  (save-summary! [s gid n meta] "keep the graph's summary (a file from before summaries, read once)")
  (write-batch! [s gid n events] [s gid n events meta] "store batch n (and the graph's summary, `meta` after it); throws when n is already taken")
  (changeset-ids [s] "the ids of every stored changeset (wiki/Changesets.md)")
  (changeset [s id] "a changeset's text, or nil")
  (put-changeset! [s id text] "store a changeset; throws when the id is taken")
  (delete-graph! [s gid changeset-ids] "a graph's batches, its saved views, its conversations and these changesets, gone for good; its id kept as deleted")
  (deleted-ids [s] "the ids of every deleted graph — never stored again")
  (clear-graph! [s gid] "a graph's batches, ids and summary gone, NOT kept as deleted, its views and conversations kept (a demo replaced, graphs/replace!) — call inside a transaction")
  (demo-log [s gid] "the fingerprint of the shipped log a demo was last seeded from (loretile.server.demos), or nil")
  (put-demo-log! [s gid fingerprint] "keep it"))

(defn- ->text [events] (str (str/join "\n" (map pr-str events)) "\n"))
(defn- <-text [text] (into [] (comp (remove str/blank?) (map edn/read-string)) (str/split-lines text)))

;; statements on the projection's connection, under its lock (a transaction
;; holds it: a batch written in `proj/append!` commits with its rows)
(defn- rows [db & args] (locking (:lock db) (apply proj/rows db args)))
(defn- exec! [db & args] (locking (:lock db) (apply proj/exec! db args)))

;; --- SQLite: the projection's file --------------------------------------------------

(defrecord Sqlite [db]
  Events
  (graph-ids [_] (mapv first (rows db "SELECT DISTINCT graph FROM events ORDER BY graph")))
  (batches [_ gid]
    (mapv (fn [[n body]] [n (<-text body)])
          (rows db "SELECT batch, body FROM events WHERE graph=? ORDER BY batch" gid)))
  (batches-after [_ gid n]
    (mapv (fn [[n body]] [n (<-text body)])
          (rows db "SELECT batch, body FROM events WHERE graph=? AND batch>? ORDER BY batch" gid n)))
  (known [_ gid ids]
    (into {} (mapcat (fn [chunk]
                       (apply rows db (str "SELECT id, request FROM event_ids WHERE graph=? AND id IN ("
                                           (str/join "," (repeat (count chunk) "?")) ")")
                              gid chunk)))
          (partition-all 500 (distinct ids))))
  (summary [_ gid]
    (when-let [[n m] (first (rows db "SELECT seq, meta FROM graph_summary WHERE graph=?" gid))]
      {:seq n :meta (edn/read-string m)}))
  (save-summary! [_ gid n meta]
    (exec! db "INSERT OR REPLACE INTO graph_summary (graph, seq, meta) VALUES (?,?,?)" gid n (pr-str meta)))
  (write-batch! [s gid n events] (write-batch! s gid n events nil))
  (write-batch! [_ gid n events meta]
    (exec! db "INSERT INTO events (graph, batch, body) VALUES (?,?,?)" gid n (->text events))
    (doseq [e events :when (string? (:ev/id e))]
      (exec! db "INSERT OR IGNORE INTO event_ids (graph, id, batch, request) VALUES (?,?,?,?)" gid (:ev/id e) n (:ev/request e)))
    (when meta
      (exec! db "INSERT OR REPLACE INTO graph_summary (graph, seq, meta) VALUES (?,?,?)" gid n (pr-str meta))))
  (changeset-ids [_] (mapv first (rows db "SELECT id FROM changesets ORDER BY id")))
  (changeset [_ id] (ffirst (rows db "SELECT body FROM changesets WHERE id=?" id)))
  (put-changeset! [_ id text] (exec! db "INSERT INTO changesets (id, body) VALUES (?,?)" id text))
  (delete-graph! [_ gid changeset-ids]
    (proj/transact! db (fn []
                         (exec! db "DELETE FROM events WHERE graph=?" gid)
                         (exec! db "DELETE FROM event_ids WHERE graph=?" gid)
                         (exec! db "DELETE FROM graph_summary WHERE graph=?" gid)
                         (exec! db "INSERT OR IGNORE INTO deleted (graph, at) VALUES (?,?)" gid (System/currentTimeMillis))
                         (doseq [id changeset-ids] (exec! db "DELETE FROM changesets WHERE id=?" id))
                         (exec! db "DELETE FROM views WHERE graph=?" gid)
                         (exec! db "DELETE FROM filters WHERE scope=?" gid)
                         (exec! db "DELETE FROM watches WHERE graph=?" gid)
                         (exec! db "DELETE FROM conversations WHERE graph=?" gid)
                         (exec! db "DELETE FROM conversations_fts WHERE graph=?" gid)
                         nil)))
  (deleted-ids [_] (set (map first (rows db "SELECT graph FROM deleted"))))
  (clear-graph! [_ gid]
    (doseq [t ["events" "event_ids" "graph_summary"]]
      (exec! db (str "DELETE FROM " t " WHERE graph=?") gid)))
  (demo-log [_ gid] (ffirst (rows db "SELECT fingerprint FROM demo_logs WHERE graph=?" gid)))
  (put-demo-log! [_ gid fp] (exec! db "INSERT OR REPLACE INTO demo_logs (graph, fingerprint) VALUES (?,?)" gid fp)))

(defn sqlite
  "The event store in projection `db` (its SQLite connection), its tables made.
   `event_ids` (every event's id, batch and request hash) lets a resend be
   told without the events in memory (wiki/Big-Graphs.md slice 2); a file
   that has events but no ids yet gets them once, here. `graph_summary` is
   kept by graphs.clj (`meta-of` after each batch)."
  [db]
  (exec! db "CREATE TABLE IF NOT EXISTS events (graph TEXT, batch INTEGER, body TEXT, PRIMARY KEY (graph, batch))")
  (exec! db "CREATE TABLE IF NOT EXISTS changesets (id TEXT PRIMARY KEY, body TEXT)")
  (exec! db "CREATE TABLE IF NOT EXISTS deleted (graph TEXT PRIMARY KEY, at INTEGER)")
  (exec! db "CREATE TABLE IF NOT EXISTS event_ids (graph TEXT, id TEXT, batch INTEGER, request TEXT, PRIMARY KEY (graph, id))")
  (exec! db "CREATE TABLE IF NOT EXISTS graph_summary (graph TEXT PRIMARY KEY, seq INTEGER, meta TEXT)")
  ;; saved views (wiki/Views.md, loretile.server.scenes): a way of looking, not
  ;; knowledge — beside the graph, never in its events; gone with the graph
  (exec! db "CREATE TABLE IF NOT EXISTS views (id TEXT PRIMARY KEY, graph TEXT, title TEXT, prompt TEXT, recipe TEXT,
             owner TEXT, pinned INTEGER, created INTEGER, changed INTEGER)")
  (exec! db "CREATE INDEX IF NOT EXISTS views_graph ON views (graph)")
  ;; saved filters (loretile.server.scenes § saved filters): a named condition,
  ;; kept under the ONTOLOGY it was checked against (scope: the ontology's id,
  ;; or the graph's own when it is on none) — gone with that graph
  (exec! db "CREATE TABLE IF NOT EXISTS filters (id TEXT PRIMARY KEY, scope TEXT, title TEXT, text TEXT, owner TEXT,
             created INTEGER, changed INTEGER)")
  (exec! db "CREATE INDEX IF NOT EXISTS filters_scope ON filters (scope)")
  ;; watches (loretile.server.watches): a person watching a saved view or a
  ;; question — what it showed when last checked and up to which event; gone with the graph
  (exec! db "CREATE TABLE IF NOT EXISTS watches (id TEXT PRIMARY KEY, graph TEXT, kind TEXT, ref TEXT, owner TEXT, owner_name TEXT,
             last_ids TEXT, last_seq INTEGER, conversation TEXT, created INTEGER, problem TEXT, reported INTEGER)")
  ;; one watch per person and thing, held by the table itself
  ;; what it reports (2026-12-20): `report` nodes | changes | count, `line` the count's
  ;; {op n} — columns a file made before gains, its watches then report nodes
  (doseq [c ["report" "line"]]
    (when (empty? (rows db "SELECT 1 FROM pragma_table_info('watches') WHERE name=?" c))
      (exec! db (str "ALTER TABLE watches ADD COLUMN " c " TEXT"))))
  (exec! db "CREATE UNIQUE INDEX IF NOT EXISTS watches_one ON watches (graph, kind, ref, owner)")
  (exec! db "CREATE INDEX IF NOT EXISTS watches_graph ON watches (graph)")
  ;; conversations (loretile.server.conversations): people talking about an
  ;; entity — beside the graph, never in its events; gone with the graph.
  ;; `opened`, `resolved`, `target` and the append-only `messages` are JSON
  (exec! db "CREATE TABLE IF NOT EXISTS conversations (id TEXT PRIMARY KEY, graph TEXT, target TEXT, status TEXT,
             opened TEXT, resolved TEXT, messages TEXT, changed INTEGER)")
  (exec! db "CREATE INDEX IF NOT EXISTS conversations_graph ON conversations (graph)")
  ;; their search index (conversations/index!): a row for the title (msg ''),
  ;; one per message — its text, its author's name, and the hash its vector
  ;; is kept under in the projection's `vectors` (the first messages only)
  (exec! db "CREATE VIRTUAL TABLE IF NOT EXISTS conversations_fts USING fts5(title, text, name,
             conv UNINDEXED, graph UNINDEXED, msg UNINDEXED, hash UNINDEXED)")
  ;; the graphs whose expert questions became conversations (once each)
  (exec! db "CREATE TABLE IF NOT EXISTS conversations_migrated (graph TEXT PRIMARY KEY, at INTEGER)")
  ;; a demo's shipped log, fingerprinted when seeded: a release that changes it replaces the original
  (exec! db "CREATE TABLE IF NOT EXISTS demo_logs (graph TEXT PRIMARY KEY, fingerprint TEXT)")
  (when (and (seq (rows db "SELECT 1 FROM events LIMIT 1")) (empty? (rows db "SELECT 1 FROM event_ids LIMIT 1")))
    (proj/transact! db (fn []
                         (doseq [[gid n body] (rows db "SELECT graph, batch, body FROM events")
                                 e (<-text body) :when (string? (:ev/id e))]
                           (exec! db "INSERT OR IGNORE INTO event_ids (graph, id, batch, request) VALUES (?,?,?,?)" gid (:ev/id e) n (:ev/request e)))
                         nil)))
  (->Sqlite db))
