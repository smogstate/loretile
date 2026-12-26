(ns loretile.server.conversation-store
  "The conversations' own SQLite file (wiki/Flow.md E19, wiki/Code.md §
   Conversations): `conversations`, their search index `conversations_fts`,
   the messages' vectors, `conversations_migrated`, and the task cards
   (`cards`, `card_roles`, the clients' `commands` — loretile.server.cards,
   wiki/Cards.md) — on their own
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
                   ;; all a poll asks (conversations/stamp, waiting), without the messages' pages
                   "CREATE INDEX IF NOT EXISTS conversations_state ON conversations (graph, status, changed, id)"
                   ;; a row for the title (msg ''), one per message — its text, its author's
                   ;; name, and the hash its vector is kept under in `vectors` (the first messages only)
                   "CREATE VIRTUAL TABLE IF NOT EXISTS conversations_fts USING fts5(title, text, name,
                     conv UNINDEXED, graph UNINDEXED, msg UNINDEXED, hash UNINDEXED)"
                   ;; the graphs whose expert questions became conversations (once each)
                   "CREATE TABLE IF NOT EXISTS conversations_migrated (graph TEXT PRIMARY KEY, at INTEGER)"
                   ;; the messages' vectors, keyed by their text's hash (as the projection's)
                   "CREATE TABLE IF NOT EXISTS vectors (hash TEXT, model TEXT, vec BLOB, PRIMARY KEY (hash, model))"
                   ;; TASK CARDS a client posts (wiki/Cards.md § 5, loretile.server.cards): kept
                   ;; out of the messages' JSON — a claim is one conditional UPDATE of one row
                   "CREATE TABLE IF NOT EXISTS cards (id TEXT PRIMARY KEY, conversation TEXT, graph TEXT, message TEXT,
                     status TEXT, title TEXT, form TEXT, outcomes TEXT, roles TEXT, exclude TEXT, deadline INTEGER,
                     decidable_until INTEGER, context_ref TEXT, decider TEXT, decider_name TEXT, decision TEXT,
                     outcome TEXT, claimed_at INTEGER, values_ref TEXT, reason TEXT, client TEXT, via TEXT,
                     external_id TEXT, created INTEGER, changed INTEGER, decided_for TEXT)"
                   "CREATE INDEX IF NOT EXISTS cards_open ON cards (status, deadline)"
                   "CREATE INDEX IF NOT EXISTS cards_decider ON cards (decider)"
                   "CREATE INDEX IF NOT EXISTS cards_conversation ON cards (conversation)"
                   ;; a card's roles, one row each ('' — any person may decide it): the inbox
                   ;; and a person's stamp read cards by role through this index
                   "CREATE TABLE IF NOT EXISTS card_roles (role TEXT, card TEXT, PRIMARY KEY (role, card))"
                   ;; a client's commands by their id: the first answer, kept for its retries
                   "CREATE TABLE IF NOT EXISTS commands (client TEXT, id TEXT, hash TEXT, status INTEGER, answer TEXT,
                     at INTEGER, PRIMARY KEY (client, id))"]]
        (.executeUpdate s sql))
      ;; a conversation's `key` (what started it once) and `prev` (the phase before it) as
      ;; columns — indexed, never a scan of every conversation's messages; older rows'
      ;; keys copied out of their first message once
      (let [has (set (with-open [rs (.executeQuery s "PRAGMA table_info(conversations)")]
                       (loop [acc []] (if (.next rs) (recur (conj acc (.getString rs "name"))) acc))))]
        (when-not (has "key")
          (.executeUpdate s "ALTER TABLE conversations ADD COLUMN key TEXT")
          (.executeUpdate s "UPDATE conversations SET key = json_extract(messages, '$[0].key') WHERE json_extract(messages, '$[0].key') IS NOT NULL"))
        (when-not (has "prev") (.executeUpdate s "ALTER TABLE conversations ADD COLUMN prev TEXT")))
      ;; the graph a client's command acted on: its records go with the graph
      (when-not (with-open [rs (.executeQuery s "SELECT 1 FROM pragma_table_info('commands') WHERE name='graph'")] (.next rs))
        (.executeUpdate s "ALTER TABLE commands ADD COLUMN graph TEXT"))
      (.executeUpdate s "CREATE INDEX IF NOT EXISTS commands_graph ON commands (graph)")
      ;; E9: whom a card was decided FOR — the absent person whose roles a delegate used
      (when-not (with-open [rs (.executeQuery s "SELECT 1 FROM pragma_table_info('cards') WHERE name='decided_for'")] (.next rs))
        (.executeUpdate s "ALTER TABLE cards ADD COLUMN decided_for TEXT"))
      (.executeUpdate s "CREATE INDEX IF NOT EXISTS conversations_key ON conversations (graph, key)")
      (.executeUpdate s "CREATE INDEX IF NOT EXISTS conversations_prev ON conversations (prev)"))
    {:conn c :stmts (atom {}) :lock (Object.)}))

(defonce db (delay (let [p (path-of @config/current)] (log "conversations in" p) (open p))))

(defn rows [sql & ps] (apply proj/rows @db sql ps))
(defn exec! [sql & ps] (apply proj/exec! @db sql ps))
(defn transact!
  "`f` in one transaction, holding this database's lock. NEVER read a graph in
   here (loretile.server.graphs takes the graph's lock): the order is graph,
   then this — a view with CALL conversations() and a graph's deletion take
   them so — and the other way round both sides wait for ever (2026-12-25)."
  [f]
  (proj/transact! @db f))

(defn forget-graph!
  "Graph `gid`'s conversations, their index, its cards and the clients'
   commands on it gone (the graph deleted)."
  [gid]
  (transact! #(do (exec! "DELETE FROM commands WHERE graph=?" gid)
                  (exec! "DELETE FROM card_roles WHERE card IN (SELECT id FROM cards WHERE graph=?)" gid)
                  (exec! "DELETE FROM cards WHERE graph=?" gid)
                  (exec! "DELETE FROM conversations WHERE graph=?" gid)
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
