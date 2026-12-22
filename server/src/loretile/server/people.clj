(ns loretile.server.people
  "Who signed in here, and their sessions (wiki/Sign-In.md § 2, § 3): two
   tables in the projection's SQLite file, made on first use — a site with no
   sign-in mode on never has them.

   `people` — one row per person (id «u-…»), refreshed at every sign-in: the
   OIDC callback (`signed-in!`), and a bearer JWT's or the header mode's first
   request per person per day (`seen!`, a cheap upsert, again sooner when the
   name or the groups changed). `groups` are the roles claim (or LORETILE_ROLES)
   as of that sign-in: `roles-of` — what Flow checks a person's roles by. Never
   written into an event.

   `sessions` — the OIDC sessions, so a restart signs nobody out: only the
   SHA-256 of a session id is kept (a stolen file holds no live session),
   with the person, their groups at sign-in, and when it ends. Expired rows
   are swept at every new session and when one is met."
  (:require [clojure.data.json :as json]
            [loretile.server.graphs :as graphs]
            [loretile.server.projection :as proj]))

(defonce ^:private made (atom #{}))   ; the connections whose tables exist

(defn- db []
  (let [d @graphs/db]
    (when-not (@made (:conn d))
      (proj/exec! d "CREATE TABLE IF NOT EXISTS people (id TEXT PRIMARY KEY, issuer TEXT, sub TEXT, name TEXT, email TEXT,
                     groups TEXT, oid TEXT, first_seen INTEGER, last_seen INTEGER)")
      (proj/exec! d "CREATE TABLE IF NOT EXISTS sessions (id_hash TEXT PRIMARY KEY, person TEXT, groups TEXT, created INTEGER, expires INTEGER)")
      (proj/exec! d "CREATE INDEX IF NOT EXISTS sessions_expires ON sessions (expires)")
      (swap! made conj (:conn d)))
    d))

(defn- q [sql & ps] (apply proj/rows (db) sql ps))
(defn- x! [sql & ps] (apply proj/exec! (db) sql ps))

;; --- people ------------------------------------------------------------------------------

(defn signed-in!
  "Person `p` ({:id :name :roles}, its meta {:issuer :sub :email :oid} where
   known) into `people`: made, or refreshed — what is not known this time kept."
  [p]
  (let [{:keys [issuer sub email oid]} (meta p)
        now (System/currentTimeMillis)]
    (x! "INSERT INTO people (id, issuer, sub, name, email, groups, oid, first_seen, last_seen) VALUES (?,?,?,?,?,?,?,?,?)
         ON CONFLICT(id) DO UPDATE SET issuer=COALESCE(excluded.issuer, issuer), sub=COALESCE(excluded.sub, sub),
           name=excluded.name, email=COALESCE(excluded.email, email), groups=excluded.groups,
           oid=COALESCE(excluded.oid, oid), last_seen=excluded.last_seen"
        (:id p) issuer sub (:name p) email (json/write-str (vec (:roles p))) oid now now)))

(defonce ^:private seen (atom {}))   ; id → [day name roles] last written

(defn seen!
  "`signed-in!` once per person per day — sooner when their name or groups
   changed: a request of the header mode or a bearer token names them each time."
  [p]
  (when (and (:id p) (graphs/configured?))
    (let [k [(quot (System/currentTimeMillis) 86400000) (:name p) (vec (:roles p))]]
      (when (not= k (get @seen (:id p)))
        (signed-in! p)
        (swap! seen assoc (:id p) k)))))

(defn roles-of
  "Person `id`'s groups as of their last sign-in, or nil for nobody known."
  [id]
  (some-> (ffirst (q "SELECT groups FROM people WHERE id=?" (str id))) json/read-str))

(defn person
  "One person's row: {:id :issuer :sub :name :email :groups :oid :first-seen :last-seen}, or nil."
  [id]
  (when-let [[id iss sub n e g oid f l] (first (q "SELECT id, issuer, sub, name, email, groups, oid, first_seen, last_seen FROM people WHERE id=?" (str id)))]
    {:id id :issuer iss :sub sub :name n :email e :groups (some-> g json/read-str) :oid oid :first-seen f :last-seen l}))

;; --- sessions ----------------------------------------------------------------------------
;; the table is the truth; `live` a cache of it (one process per database), so a
;; request does not wait on the projection's lock for its session

(defonce ^:private live (atom {}))   ; id hash → {:person :expires}

(defn sweep!
  "Every expired session gone."
  []
  (let [now (System/currentTimeMillis)]
    (x! "DELETE FROM sessions WHERE expires < ?" now)
    (swap! live (fn [m] (into {} (filter #(> (:expires (val %)) now)) m)))))

(defn session!
  "A session `id-hash` for person `p` until `expires` (epoch ms)."
  [id-hash p expires]
  (sweep!)
  (x! "INSERT OR REPLACE INTO sessions (id_hash, person, groups, created, expires) VALUES (?,?,?,?,?)"
      id-hash (:id p) (json/write-str (vec (:roles p))) (System/currentTimeMillis) expires)
  (swap! live assoc id-hash {:person (select-keys p [:id :name :roles]) :expires expires}))

(defn session
  "The person of session `id-hash` — {:id :name :roles}, the name as `people`
   has it — or nil: none, or ended (then swept)."
  [id-hash]
  (let [now (System/currentTimeMillis)
        s (or (get @live id-hash)
              (when-let [[pid n g exp] (first (q "SELECT s.person, p.name, s.groups, s.expires FROM sessions s
                                                  LEFT JOIN people p ON p.id = s.person WHERE s.id_hash=?" id-hash))]
                (let [s {:person {:id pid :name (or n pid) :roles (vec (json/read-str g))} :expires exp}]
                  (swap! live assoc id-hash s)
                  s)))]
    (cond (nil? s) nil
          (< (:expires s) now) (do (x! "DELETE FROM sessions WHERE id_hash=?" id-hash) (swap! live dissoc id-hash) nil)
          :else (:person s))))

(defn end-session! "Session `id-hash` ended (signed out)." [id-hash]
  (x! "DELETE FROM sessions WHERE id_hash=?" id-hash)
  (swap! live dissoc id-hash))
