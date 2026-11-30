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
  (write-batch! [s gid n events] "store batch n; throws when n is already taken")
  (changeset-ids [s] "the ids of every stored changeset (wiki/Changesets.md)")
  (changeset [s id] "a changeset's text, or nil")
  (put-changeset! [s id text] "store a changeset; throws when the id is taken")
  (delete-graph! [s gid changeset-ids] "a graph's batches and these changesets, gone for good; its id kept as deleted")
  (deleted-ids [s] "the ids of every deleted graph — never stored again")
  (migrate! [s graph-fn batch-fn changeset-fn]
    "every graph id (stored and deleted), batch and changeset text through
     these fns, in ONE transaction — the graph ids' move to URNs"))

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
  (write-batch! [_ gid n events]
    (exec! db "INSERT INTO events (graph, batch, body) VALUES (?,?,?)" gid n (->text events)))
  (changeset-ids [_] (mapv first (rows db "SELECT id FROM changesets ORDER BY id")))
  (changeset [_ id] (ffirst (rows db "SELECT body FROM changesets WHERE id=?" id)))
  (put-changeset! [_ id text] (exec! db "INSERT INTO changesets (id, body) VALUES (?,?)" id text))
  (delete-graph! [_ gid changeset-ids]
    (proj/transact! db (fn []
                         (exec! db "DELETE FROM events WHERE graph=?" gid)
                         (exec! db "INSERT OR IGNORE INTO deleted (graph, at) VALUES (?,?)" gid (System/currentTimeMillis))
                         (doseq [id changeset-ids] (exec! db "DELETE FROM changesets WHERE id=?" id))
                         nil)))
  (deleted-ids [_] (set (map first (rows db "SELECT graph FROM deleted"))))
  (migrate! [_ graph-fn batch-fn changeset-fn]
    (proj/transact! db (fn []
                         (doseq [[g n body] (rows db "SELECT graph, batch, body FROM events")]
                           (exec! db "UPDATE events SET graph=?, body=? WHERE graph=? AND batch=?"
                                  (graph-fn g) (->text (batch-fn (<-text body))) g n))
                         (doseq [[g] (rows db "SELECT graph FROM deleted")]
                           (exec! db "UPDATE deleted SET graph=? WHERE graph=?" (graph-fn g) g))
                         (doseq [[id body] (rows db "SELECT id, body FROM changesets")]
                           (exec! db "UPDATE changesets SET body=? WHERE id=?" (changeset-fn body) id))
                         nil))))

(defn sqlite
  "The event store in projection `db` (its SQLite connection), its tables made."
  [db]
  (exec! db "CREATE TABLE IF NOT EXISTS events (graph TEXT, batch INTEGER, body TEXT, PRIMARY KEY (graph, batch))")
  (exec! db "CREATE TABLE IF NOT EXISTS changesets (id TEXT PRIMARY KEY, body TEXT)")
  (exec! db "CREATE TABLE IF NOT EXISTS deleted (graph TEXT PRIMARY KEY, at INTEGER)")
  (->Sqlite db))
