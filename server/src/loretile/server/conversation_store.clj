(ns loretile.server.conversation-store
  "The conversations' own SQLite file (wiki/Flow.md E19, wiki/Code.md §
   Conversations): `conversations`, their search index `conversations_fts`,
   the messages' vectors and `conversations_migrated` — on their own
   connection and lock, so a conversation written never waits for a graph's
   commit, nor a graph's for it. [:conversations :url] (sqlite:///path);
   unset, `conversations.sqlite3` in the graphs file's folder.

   DURABILITY: WAL with synchronous=FULL, as the event store. NORMAL could
   lose a card's claim (`decide!`) to an OS crash or a power cut after its
   change — or Flow — had already acted on it, and a second person could then
   claim the same card: two winners. Human-pace commits on their own file
   never wait for the graph's lock, so FULL costs nothing that matters.

   ponytail: one connection behind one lock — reads wait behind a
   conversation write (never a graph's); a read-only connection when they matter."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.log :refer [log]]
            [loretile.server.projection :as proj])
  (:import (java.sql DriverManager)))

(defn- sqlite-path [u]
  (if (str/starts-with? u "sqlite://")
    (subs u (count "sqlite://"))
    (throw (ex-info (str "a database url must be sqlite:///path, got " u) {}))))

(defn path-of
  "The file of config `cfg`'s conversations: [:conversations :url], else
   `conversations.sqlite3` beside the graphs file ([:graphs :url]), or nil."
  [cfg]
  (let [u (get-in cfg [:conversations :url])
        g (get-in cfg [:graphs :url])]
    (cond
      (not (str/blank? u)) (sqlite-path u)
      (not (str/blank? g)) (str (io/file (.getParentFile (.getAbsoluteFile (io/file (sqlite-path g)))) "conversations.sqlite3")))))

(defn- open [path]
  (io/make-parents (io/file path))
  (let [c (DriverManager/getConnection (str "jdbc:sqlite:" path))]
    (with-open [s (.createStatement c)]
      (.execute s "PRAGMA journal_mode=WAL")
      (.execute s "PRAGMA synchronous=FULL")   ; a claim told «decided» survives a power cut (the docstring)
      (doseq [sql ["CREATE TABLE IF NOT EXISTS conversations (id TEXT PRIMARY KEY, graph TEXT, target TEXT, status TEXT,
                     opened TEXT, resolved TEXT, messages TEXT, changed INTEGER)"
                   "CREATE INDEX IF NOT EXISTS conversations_graph ON conversations (graph)"
                   ;; a row for the title (msg ''), one per message — its text, its author's
                   ;; name, and the hash its vector is kept under in `vectors` (the first messages only)
                   "CREATE VIRTUAL TABLE IF NOT EXISTS conversations_fts USING fts5(title, text, name,
                     conv UNINDEXED, graph UNINDEXED, msg UNINDEXED, hash UNINDEXED)"
                   ;; the graphs whose expert questions became conversations (once each)
                   "CREATE TABLE IF NOT EXISTS conversations_migrated (graph TEXT PRIMARY KEY, at INTEGER)"
                   ;; the messages' vectors, keyed by their text's hash (as the projection's)
                   "CREATE TABLE IF NOT EXISTS vectors (hash TEXT, model TEXT, vec BLOB, PRIMARY KEY (hash, model))"]]
        (.executeUpdate s sql)))
    {:conn c :stmts (atom {}) :lock (Object.)}))

(defonce db (delay (let [p (path-of @config/current)] (log "conversations in" p) (open p))))

(defn rows [sql & ps] (apply proj/rows @db sql ps))
(defn exec! [sql & ps] (apply proj/exec! @db sql ps))
(defn transact! [f] (proj/transact! @db f))

(defn forget-graph!
  "Graph `gid`'s conversations and their index gone (the graph deleted)."
  [gid]
  (transact! #(do (exec! "DELETE FROM conversations WHERE graph=?" gid)
                  (exec! "DELETE FROM conversations_fts WHERE graph=?" gid)
                  (exec! "DELETE FROM conversations_migrated WHERE graph=?" gid)
                  nil)))

(defn pending
  "[[hash text]] — messages in the index (the first of each conversation, as
   `conversations/embed-text` cuts them) with no vector for `model`."
  [model limit]
  (rows "SELECT DISTINCT f.hash, substr(f.text, 1, 1000) FROM conversations_fts f
         WHERE f.hash IS NOT NULL AND NOT EXISTS (SELECT 1 FROM vectors v WHERE v.hash = f.hash AND v.model = ?)
         LIMIT ?" model limit))

(defn put-vectors! [model vecs]
  (transact! #(doseq [[h v] vecs] (exec! "INSERT OR REPLACE INTO vectors VALUES (?,?,?)" h model (if (bytes? v) v (proj/f32-bytes v))))))
