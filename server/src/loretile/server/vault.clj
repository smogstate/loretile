(ns loretile.server.vault
  "THE VAULT (wiki/Flow.md § 2.5, E14): where a PERSONAL field's value lives
   instead of the event log and the projection. The graph holds a REFERENCE
   in its place, {\"vault\" id} — the write path (graphs/append!) puts each
   personal value here first, the guard refuses one that reaches the log raw
   (loretile.fold, `:personal-not-vaulted`).

   A core INTERFACE (`Vault`) with a core DEFAULT: a third SQLite file beside
   the graphs file ([:vault :url]; unset, vault.sqlite3 there), WAL with
   synchronous=FULL (a reference written to the log must never outlive its
   value). Each value is a row of its own — every write a new id, so the
   graph as it stood (the past view) holds the reference to the value as it
   was then: the value's versions are its rows. A value is JSON, encrypted with
   AES-256-GCM (a random 12-byte nonce, the row's id as associated data) under
   a key derived from [:vault :key] (VAULT_KEY: the environment only, 32
   random bytes in base64, never logged); an exact search is an HMAC-SHA256
   of (field, value) under a second derived key — the `hmac` column. With no
   key, every write of a personal value is REFUSED (fail closed).

   RETENTION per field (its declaration's `retention`): «erasable» (the
   default) — erased on request; a period («P10Y») — kept that long, erasure
   refused until then, deleted by `purge!` after. Erasure deletes rows: a
   reference to an erased value reads as nothing, in every graph that holds it.

   A REFERENCE IS BOUND TO ITS GRAPH: a row is its `graph`'s, and another
   graph reads it only while it HOLDS it — a row of `vault_refs` (id, graph),
   written when a copy, a pinned graph made from a release, an import or an
   include carries the reference over (graphs/append! under `graphs/*carrying*`;
   a write naming another graph's reference otherwise is refused). Erasure
   deletes the graph's own rows and lets go of what it holds (a copy's erasure
   never reaches the original); a graph deleted takes its rows, those another
   graph holds passing to one of them (`drop-graph!`).

   ponytail: no key rotation (a new key makes every stored value unreadable:
   rotate by re-encrypting the rows — to build); one connection behind one
   lock; Flow's audit store is the other implementation of `Vault`, later."
  (:require [clojure.data.json :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.log :refer [log]]
            [loretile.server.projection :as proj]
            [loretile.typing :as typing])
  (:import (java.security SecureRandom MessageDigest)
           (java.time Instant Period ZoneOffset)
           (java.util Base64)
           (javax.crypto Cipher Mac)
           (javax.crypto.spec GCMParameterSpec SecretKeySpec)))

(defprotocol Vault
  (put-value! [v graph node field value retention] "Store `value` → its reference id.")
  (values-of [v ids] "{id value} for the ids still held (an erased one is absent), with each one's :graph :node :field in (meta).")
  (rows-of [v ids] "{id {:graph :node :field :held-by #{graph …}}} for the ids held.")
  (hold! [v graph ids] "Graph `graph` holds these references of other graphs (a copy's): it reads them.")
  (let-go! [v graph node field] "Graph `graph` holds node `node`'s references (of `field`, or every field) no more → n.")
  (drop-graph! [v graph now] "Graph `graph` deleted: its holds go, its rows another graph holds pass to one of them, the rest not retained past `now` are deleted → n deleted.")
  (graphs-in [v] "Every graph a row or a hold is of.")
  (found [v field value] "[[id node graph]] of the rows whose value of `field` is exactly `value`.")
  (erase! [v graph node field now] "Delete node `node`'s values (of `field`, or every field) in `graph` → {:erased n} | {:error :retained :detail until}.")
  (purge! [v now] "Delete every value past its retention → n.")
  (forget! [v ids] "Delete these rows (a write the guard then refused)."))

;; --- the key -------------------------------------------------------------------------

(defn- derive-key ^bytes [^bytes master ^String purpose]
  (let [m (Mac/getInstance "HmacSHA256")]
    (.init m (SecretKeySpec. master "HmacSHA256"))
    (.doFinal m (.getBytes purpose "UTF-8"))))

(defn- master-key
  "[:vault :key] as bytes — at least 32 decoded — or nil (not set, or not
   base64 of 32 bytes: refused like no key, said once in the log, the key
   never)."
  []
  (when-let [k (not-empty (config/get-in-config [:vault :key]))]
    (let [b (try (.decode (Base64/getDecoder) (str/trim k)) (catch IllegalArgumentException _ nil))]
      (if (and b (>= (alength ^bytes b) 32))
        b
        (do (log "[:vault :key] is not base64 of 32 bytes or more: personal fields are refused") nil)))))

(defn keyed?
  "Is a usable vault key configured?"
  []
  (some? (master-key)))

(defn- keys* [] (when-let [m (master-key)] {:enc (derive-key m "loretile-vault-enc-v1") :mac (derive-key m "loretile-vault-hmac-v1")}))

(defn- hmac-of ^String [^bytes k field value]
  (let [m (Mac/getInstance "HmacSHA256")]
    (.init m (SecretKeySpec. k "HmacSHA256"))
    (format "%064x" (BigInteger. 1 (.doFinal m (.getBytes (str field "\u0000" (typing/json-str value)) "UTF-8"))))))

(defn- seal [^bytes k ^String id value]
  (let [iv (byte-array 12) _ (.nextBytes (SecureRandom.) iv)
        c (Cipher/getInstance "AES/GCM/NoPadding")]
    (.init c Cipher/ENCRYPT_MODE (SecretKeySpec. k "AES") (GCMParameterSpec. 128 iv))
    (.updateAAD c (.getBytes id "UTF-8"))
    [iv (.doFinal c (.getBytes ^String (typing/json-str value) "UTF-8"))]))

(defn- unseal [^bytes k ^String id ^bytes iv ^bytes ct]
  (let [c (Cipher/getInstance "AES/GCM/NoPadding")]
    (.init c Cipher/DECRYPT_MODE (SecretKeySpec. k "AES") (GCMParameterSpec. 128 iv))
    (.updateAAD c (.getBytes id "UTF-8"))
    (json/read-str (String. (.doFinal c ct) "UTF-8"))))

(defn expires-at
  "When a value written at `at` (ms) with retention `r` may go: a period's
   end (ms, UTC), nil for «erasable» or none."
  [at r]
  (when (and (string? r) (str/starts-with? r "P"))
    (-> (Instant/ofEpochMilli at) (.atZone ZoneOffset/UTC) (.plus (Period/parse r)) .toInstant .toEpochMilli)))

;; --- the default: a SQLite file ------------------------------------------------------

(defn- sqlite-path [u]
  (if (str/starts-with? u "sqlite://")
    (subs u (count "sqlite://"))
    (throw (ex-info (str "a database url must be sqlite:///path, got " u) {}))))

(defn path-of
  "The vault's file under config `cfg`: [:vault :url], else `vault.sqlite3`
   beside the graphs file ([:graphs :url]), or nil."
  [cfg]
  (let [u (get-in cfg [:vault :url]) g (get-in cfg [:graphs :url])]
    (cond
      (not (str/blank? u)) (sqlite-path u)
      (not (str/blank? g)) (str (io/file (.getParentFile (.getAbsoluteFile (io/file (sqlite-path g)))) "vault.sqlite3")))))

(defn- open-db [path]
  (io/make-parents (io/file path))
  (let [c (java.sql.DriverManager/getConnection (str "jdbc:sqlite:" path))]
    (with-open [s (.createStatement c)]
      (.execute s "PRAGMA journal_mode=WAL")
      (.execute s "PRAGMA synchronous=FULL")
      (doseq [sql ["CREATE TABLE IF NOT EXISTS vault (id TEXT PRIMARY KEY, graph TEXT, node TEXT, field TEXT, hmac TEXT,
                     iv BLOB, ct BLOB, retention TEXT, at INTEGER, expires INTEGER)"
                   "CREATE INDEX IF NOT EXISTS vault_hmac ON vault (field, hmac)"
                   "CREATE INDEX IF NOT EXISTS vault_node ON vault (graph, node, field)"
                   "CREATE INDEX IF NOT EXISTS vault_expires ON vault (expires) WHERE expires IS NOT NULL"
                   ;; the references a graph holds of another graph's rows (a copy's)
                   "CREATE TABLE IF NOT EXISTS vault_refs (id TEXT, graph TEXT, PRIMARY KEY (id, graph))"
                   "CREATE INDEX IF NOT EXISTS vault_refs_graph ON vault_refs (graph)"]]
        (.executeUpdate s sql)))
    {:conn c :stmts (atom {}) :lock (Object.)}))

(defn- qs [n] (str/join "," (repeat n "?")))

(defrecord SqliteVault [db]
  Vault
  (put-value! [_ graph node field value retention]
    (let [{:keys [enc mac]} (or (keys*) (throw (ex-info "no vault key" {:error :vault-unavailable})))
          id (str "v-" (random-uuid))
          now (System/currentTimeMillis)
          [iv ct] (seal enc id value)]
      (proj/exec! db "INSERT INTO vault (id, graph, node, field, hmac, iv, ct, retention, at, expires) VALUES (?,?,?,?,?,?,?,?,?,?)"
                  id graph node field (hmac-of mac field value) iv ct (or retention "erasable") now (expires-at now retention))
      id))
  (rows-of [_ ids]
    (let [held (when (seq ids) (group-by first (apply proj/rows db (str "SELECT id, graph FROM vault_refs WHERE id IN (" (qs (count ids)) ")") ids)))]
      (into {} (for [[id g n f] (when (seq ids) (apply proj/rows db (str "SELECT id, graph, node, field FROM vault WHERE id IN (" (qs (count ids)) ")") ids))]
                 [id {:graph g :node n :field f :held-by (set (map second (get held id)))}]))))
  (hold! [_ graph ids]
    (doseq [id ids] (proj/exec! db "INSERT OR IGNORE INTO vault_refs (id, graph) VALUES (?,?)" id graph)))
  (let-go! [_ graph node field]
    (apply proj/exec! db (str "DELETE FROM vault_refs WHERE graph=? AND id IN (SELECT id FROM vault WHERE node=?" (when field " AND field=?") ")")
           (cond-> [graph node] field (conj field))))
  (drop-graph! [_ graph now]
    (proj/transact! db #(do (proj/exec! db "DELETE FROM vault_refs WHERE graph=?" graph)
                            (proj/exec! db "UPDATE vault SET graph=(SELECT min(r.graph) FROM vault_refs r WHERE r.id=vault.id)
                                            WHERE graph=? AND EXISTS (SELECT 1 FROM vault_refs r WHERE r.id=vault.id)" graph)
                            (proj/exec! db "DELETE FROM vault_refs WHERE EXISTS (SELECT 1 FROM vault v WHERE v.id=vault_refs.id AND v.graph=vault_refs.graph)")
                            (proj/exec! db "DELETE FROM vault WHERE graph=? AND (expires IS NULL OR expires <= ?)" graph now))))
  (graphs-in [_] (map first (proj/rows db "SELECT graph FROM vault UNION SELECT graph FROM vault_refs")))
  (values-of [_ ids]
    (when-let [{:keys [enc]} (keys*)]
      (into {} (for [[id iv ct] (when (seq ids) (apply proj/rows db (str "SELECT id, iv, ct FROM vault WHERE id IN (" (qs (count ids)) ")") ids))
                     :let [v (try (unseal enc id iv ct) (catch Exception _ ::unreadable))]
                     :when (not= ::unreadable v)]
                 [id v]))))
  (found [_ field value]
    (when-let [{:keys [mac]} (keys*)]
      (vec (proj/rows db "SELECT id, node, graph FROM vault WHERE field=? AND hmac=?" field (hmac-of mac field value)))))
  (erase! [_ graph node field now]
    (let [where (str "graph=? AND node=?" (when field " AND field=?"))
          ps (cond-> [graph node] field (conj field))
          held (apply proj/rows db (str "SELECT max(expires) FROM vault WHERE " where " AND expires > ?") (conj ps now))
          until (ffirst held)]
      (if until
        {:error :retained :detail until}
        (proj/transact! db #(let [n (count (apply proj/rows db (str "SELECT id FROM vault WHERE " where) ps))]
                              (apply proj/exec! db (str "DELETE FROM vault_refs WHERE id IN (SELECT id FROM vault WHERE " where ")") ps)
                              (apply proj/exec! db (str "DELETE FROM vault WHERE " where) ps)
                              {:erased n})))))
  (purge! [_ now]
    (let [n (count (proj/rows db "SELECT id FROM vault WHERE expires IS NOT NULL AND expires <= ?" now))]
      (proj/exec! db "DELETE FROM vault WHERE expires IS NOT NULL AND expires <= ?" now)
      n))
  (forget! [_ ids]
    (when (seq ids)
      (apply proj/exec! db (str "DELETE FROM vault_refs WHERE id IN (" (qs (count ids)) ")") ids)
      (apply proj/exec! db (str "DELETE FROM vault WHERE id IN (" (qs (count ids)) ")") ids))))

(defonce ^:private default
  (delay (let [p (path-of @config/current)] (log "the vault in" p (if (keyed?) "(a key is set)" "(no key: personal fields refused)"))
           (->SqliteVault (open-db p)))))

(def ^:dynamic *vault*
  "The vault in force: the core's default, or another implementation of `Vault` (Flow's audit store)."
  nil)

(defn vault [] (or *vault* @default))

(defn close! "The default vault's file closed (a stop of the server), when it was opened." []
  (when (realized? default) (proj/close (:db @default))))

(defn may-see?
  "May the caller who reads graph `gid` see node `node`'s personal values?
   Any viewer of the graph, for now — the HOOK for Sign-In § 4b's rules
   within a graph (`person` the request's, nil without sign-in); every read
   and find passes it (graphs/personal-values, personal-find)."
  [_person _gid _node]
  true)

(defn start-purging!
  "Values past their retention deleted now and once a day — and with them
   `also!` (a fn → how many): the wizards' drafts (loretile.server.drafts)."
  [also!]
  (Thread/startVirtualThread
   (fn []
     (loop []
       (try (let [n (purge! (vault) (System/currentTimeMillis))] (when (pos? n) (log "vault: purged" n "values past their retention")))
            (catch Throwable e (log "vault purge failed:" (ex-message e))))
       (try (let [n (also!)] (when (pos? n) (log "drafts:" n "gone, or cleaned of personal values")))
            (catch Throwable e (log "drafts sweep failed:" (ex-message e))))
       (Thread/sleep (* 24 3600 1000))
       (recur)))))
