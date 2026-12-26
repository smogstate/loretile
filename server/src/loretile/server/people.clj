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
   are swept at every new session and when one is met.

   E9 (wiki/Sign-In.md § 3b): `roles-of` asks the IdP's DIRECTORY when
   [:auth :directory] names a source (loretile.server.directory), cached per
   person; a failure falls back to `people.groups`. ABSENCE AND DELEGATION —
   `absences` (one per person, set by themselves) and the append-only
   `absence_log`; `delegators` is who stands in for whom right now, ONE hop.
   E10: `channels` — a person's links (mail, teams, telegram) and preferred
   channel, the mail defaulting to `people.email`. Never logged."
  (:require [clojure.data.json :as json]
            [clojure.set]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.directory :as directory]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.server.projection :as proj]))

(defonce ^:private made (atom #{}))   ; the connections whose tables exist

(defn- db []
  (let [d @graphs/db]
    (when-not (@made (:conn d))
      (proj/exec! d "CREATE TABLE IF NOT EXISTS people (id TEXT PRIMARY KEY, issuer TEXT, sub TEXT, name TEXT, email TEXT,
                     groups TEXT, oid TEXT, first_seen INTEGER, last_seen INTEGER)")
      (proj/exec! d "CREATE TABLE IF NOT EXISTS sessions (id_hash TEXT PRIMARY KEY, person TEXT, groups TEXT, created INTEGER, expires INTEGER)")
      (proj/exec! d "CREATE INDEX IF NOT EXISTS sessions_expires ON sessions (expires)")
      ;; E9: one absence per person (set by themselves), and every set and clear, append only
      (proj/exec! d "CREATE TABLE IF NOT EXISTS absences (person TEXT PRIMARY KEY, delegate TEXT, from_ms INTEGER, to_ms INTEGER, at INTEGER)")
      (proj/exec! d "CREATE INDEX IF NOT EXISTS absences_delegate ON absences (delegate)")
      (proj/exec! d "CREATE TABLE IF NOT EXISTS absence_log (person TEXT, delegate TEXT, from_ms INTEGER, to_ms INTEGER, action TEXT, by TEXT, at INTEGER)")
      ;; E10: a person's channel links and preferred channel
      (proj/exec! d "CREATE TABLE IF NOT EXISTS channels (person TEXT PRIMARY KEY, mail TEXT, teams TEXT, telegram TEXT, preferred TEXT, changed INTEGER)")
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

(defn person
  "One person's row: {:id :issuer :sub :name :email :groups :oid :first-seen :last-seen}, or nil."
  [id]
  (when-let [[id iss sub n e g oid f l] (first (q "SELECT id, issuer, sub, name, email, groups, oid, first_seen, last_seen FROM people WHERE id=?" (str id)))]
    {:id id :issuer iss :sub sub :name n :email e :groups (some-> g json/read-str) :oid oid :first-seen f :last-seen l}))

(defn holding
  "Everyone known here who held role `r` at their last sign-in: [{:id :roles}]."
  [r]
  (vec (for [[id g] (q "SELECT p.id, p.groups FROM people p, json_each(p.groups) j WHERE j.value=? ORDER BY p.id" (str r))]
         {:id id :roles (json/read-str g)})))

(defonce ^:private looked-up (atom {}))   ; id → {:at ms :groups} — the directory's answers

;; --- the ACTIVE ROLE (wiki/Sign-In.md § 3c) ---------------------------------------------

(def ^:dynamic *acting*
  "This request's active role {:id person :role r} (main/route!, from the
   `loretile-active-role` cookie), or nil: all their roles."
  nil)

(defn narrow
  "`roles` as the active role `role` leaves them: that one alone when held
   (any case), else all of them — it only ever narrows, an unheld role is ignored."
  [roles role]
  (let [r (some-> role str str/lower-case)
        one (when r (filterv #(= r (str/lower-case (str %))) roles))]
    (if (seq one) one (some-> roles vec))))

(declare held-roles)

(defn roles-of
  "Person `id`'s roles in force, or nil for nobody known — THE one place a
   person's roles are read (the cards' claim and inbox, the stamp, tickets,
   actions): `held-roles`, narrowed to this request's active role when it is
   theirs (`*acting*`)."
  [id]
  (some-> (held-roles id) (narrow (when (= (str id) (:id *acting*)) (:role *acting*)))))

(defn held-roles
  "Person `id`'s groups — every role they HOLD, never narrowed — or nil for
   nobody known. With [:auth :directory] on: the directory's, cached `:cache-s`
   per person (read before the person's row: a hit asks no table); a person it
   does not know has none and is `gone?`; a failure → their groups as of the
   last sign-in (the log names the reason only). Else those groups."
  [id]
  (let [cfg (config/get-in-config [:auth :directory])
        now (System/currentTimeMillis)
        hit (get @looked-up (str id))]
    (if (and (:source cfg) hit (< (- now (:at hit)) (* 1000 (or (:cache-s cfg) 300))))
      (:groups hit)
      (when-let [p (person id)]
        (if-not (:source cfg)
          (:groups p)
          (let [r (directory/lookup cfg p)
                g (cond (:groups r) (vec (:groups r))
                        (:not-found r) []
                        (:unasked r) (:groups p)
                        :else (do (log "directory: roles as of the last sign-in —" (:error r)) (:groups p)))]
            ;; not asked: no answer to keep — asked as soon as the directory is
            (when-not (:unasked r) (swap! looked-up assoc (:id p) {:at now :groups g :gone (boolean (:not-found r))}))
            g))))))

(defn directory? "Are roles read from the IdP's directory ([:auth :directory :source])?" []
  (boolean (config/get-in-config [:auth :directory :source])))

(defn gone?
  "Has the directory answered that person `id` is not there (not found, or
   disabled) — as of its cached answer (`held-roles`, at most `:cache-s` old)?"
  [id]
  (when (directory?)
    (held-roles id)
    (boolean (:gone (get @looked-up (str id))))))

(defn in-force
  "Signed-in person `p` with the roles they hold NOW (C5): with the directory
   on, `held-roles` — the one source the cards read too, cached — instead of
   those frozen into a session or a token at sign-in; without one, `p`'s own
   (the header's, the session's — the same as `people.groups`)."
  [p]
  (if-let [g (and p (directory?) (graphs/configured?) (held-roles (:id p)))]
    (assoc p :roles (vec g))
    p))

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
  (swap! live assoc id-hash {:person (with-meta (select-keys p [:id :name :roles]) (select-keys (meta p) [:email])) :expires expires}))

(defn session
  "The person of session `id-hash` — {:id :name :roles}, the name as `people`
   has it, its :email on the meta (the account menu shows it) — or nil: none,
   or ended (then swept)."
  [id-hash]
  (let [now (System/currentTimeMillis)
        s (or (get @live id-hash)
              (when-let [[pid n g exp e] (first (q "SELECT s.person, p.name, s.groups, s.expires, p.email FROM sessions s
                                                  LEFT JOIN people p ON p.id = s.person WHERE s.id_hash=?" id-hash))]
                (let [s {:person (with-meta {:id pid :name (or n pid) :roles (vec (json/read-str g))} (when e {:email e})) :expires exp}]
                  (swap! live assoc id-hash s)
                  s)))]
    (cond (nil? s) nil
          (< (:expires s) now) (do (x! "DELETE FROM sessions WHERE id_hash=?" id-hash) (swap! live dissoc id-hash) nil)
          :else (:person s))))

(defn end-session! "Session `id-hash` ended (signed out)." [id-hash]
  (x! "DELETE FROM sessions WHERE id_hash=?" id-hash)
  (swap! live dissoc id-hash))

(defn end-sessions-of! "Every session of person `id` ended (the directory says they are gone)." [id]
  (x! "DELETE FROM sessions WHERE person=?" (str id))
  (swap! live (fn [m] (into {} (remove #(= (str id) (:id (:person (val %))))) m))))

;; --- E9: absence and delegation ------------------------------------------------------------

(defn- name-of [id] (or (not-empty (str (ffirst (q "SELECT name FROM people WHERE id=?" (str id))))) (str id)))

(defn absence-of
  "Person `id`'s absence {:from :to :delegate :delegate-name}, or nil — set,
   whether it holds yet, holds now or has passed."
  [id]
  (when-let [[d f t] (first (q "SELECT delegate, from_ms, to_ms FROM absences WHERE person=?" (str id)))]
    {:from f :to t :delegate d :delegate-name (name-of d)}))

(defn delegators
  "Who person `id` stands in for at `now`: [{:id :name :from :to}] of those
   absent then with `id` their delegate. ONE hop: a delegator's own delegate
   is not followed (an absent delegate's cards go to their delegate, not on)."
  [id & [now]]
  (let [now (or now (System/currentTimeMillis))]
    (vec (for [[p f t] (q "SELECT person, from_ms, to_ms FROM absences WHERE delegate=? AND from_ms <= ? AND to_ms > ? ORDER BY person" (str id) now now)]
           {:id p :name (name-of p) :from f :to t}))))

(defn- log! [person delegate from to action by]
  (x! "INSERT INTO absence_log (person, delegate, from_ms, to_ms, action, by, at) VALUES (?,?,?,?,?,?,?)"
      person delegate from to action by (System/currentTimeMillis)))

(defn- shares-a-role?
  "Does `b` hold at least one role `a` holds (any case)?"
  [a b]
  (let [lc #(set (map (comp str/lower-case str) %))]
    (boolean (seq (clojure.set/intersection (lc (held-roles a)) (lc (held-roles b)))))))

(defn absence-problem
  "Why person `id` may not be absent `from`–`to` with `delegate`, or nil: at
   most [:auth :max-absence-days] ahead, from no earlier than a day ago, the
   delegate someone known here who holds a role in common with `id` (a
   stand-in covers an inbox, never gains a role — cards/claim!)."
  [id {:keys [from to delegate]}]
  (let [now (System/currentTimeMillis)
        day 86400000
        days (or (config/get-in-config [:auth :max-absence-days]) 30)]
    (cond
      (not (and (integer? from) (integer? to))) "from, to: epoch milliseconds"
      (<= to from) "to: after from"
      (<= to now) "to: in the future"
      (< from (- now day)) "from: at most a day ago"
      (> to (+ (max from now) (* days day))) (str "to: an absence lasts at most " days " days")
      (not (and (string? delegate) (<= 1 (count delegate) 64))) "delegate: a person's id"
      (= delegate id) "delegate: someone else"
      (nil? (person delegate)) "delegate: nobody known here — they must have signed in once"
      (not (shares-a-role? id delegate)) "delegate: someone who holds one of your roles")))

(defn set-absence!
  "Person `id` absent `from`–`to`, `delegate` standing in — replacing one set
   before; logged, a refusal too (its action «refused: <why>»). → nil, or why not."
  [id {:keys [from to delegate] :as a}]
  (if-let [why (absence-problem id a)]
    (do (when (person id)
          (log! id (when (string? delegate) delegate) (when (integer? from) from) (when (integer? to) to) (str "refused: " why) id))
        why)
    (proj/transact! (db) (fn []
                           (x! "INSERT OR REPLACE INTO absences (person, delegate, from_ms, to_ms, at) VALUES (?,?,?,?,?)"
                               id delegate from to (System/currentTimeMillis))
                           (log! id delegate from to "set" id)
                           nil))))

(defn clear-absence!
  "Person `id`'s absence ended (none: nothing happens); logged."
  [id]
  (proj/transact! (db) (fn []
                         (when-let [[d f t] (first (q "SELECT delegate, from_ms, to_ms FROM absences WHERE person=?" id))]
                           (x! "DELETE FROM absences WHERE person=?" id)
                           (log! id d f t "clear" id))
                         nil)))

(defn absence-log "Person `id`'s absences as set and cleared, oldest first." [id]
  (vec (for [[d f t a by at] (q "SELECT delegate, from_ms, to_ms, action, by, at FROM absence_log WHERE person=? ORDER BY rowid" (str id))]
         {:delegate d :from f :to t :action a :by by :at at})))

;; --- E10: channel links and the preferred channel -------------------------------------------

(def channel-names #{"loretile" "mail" "teams" "telegram"})

(defn- mail? [s] (and (string? s) (<= 3 (count s) 254) (re-matches #"[^@\s]+@[^@\s]+\.[^@\s]+" s)))

(defn channels-of
  "Person `id`'s channels {:preferred :links {:mail? :teams? :telegram?}}
   (`mail` their own, else people.email) with :mail-set? (their own), or nil
   for nobody known."
  [id]
  (when-let [p (person id)]
    (let [[m tm tg pref] (first (q "SELECT mail, teams, telegram, preferred FROM channels WHERE person=?" (str id)))
          mail (or m (when (mail? (:email p)) (:email p)))]
      {:preferred (or pref "loretile")
       :links (cond-> {} mail (assoc :mail mail) tm (assoc :teams tm) tg (assoc :telegram tg))
       :mail-set? (some? m)})))

(defn set-channels!
  "Person `id`'s own mail link (blank: back to people.email) and preferred
   channel. → nil, or why not."
  [id {:keys [links preferred]}]
  (let [mail (some-> (:mail links) str str/trim not-empty)
        email (:email (person id))]
    (cond
      (and (some? links) (not (map? links))) "links: {mail}"
      (and mail (not (mail? mail))) "links.mail: an email address"
      (not (contains? channel-names (str preferred))) "preferred: loretile, mail, teams or telegram"
      (and (= "mail" preferred) (not (or mail (mail? email)))) "preferred mail: needs a mail address"
      :else (do (x! "INSERT INTO channels (person, mail, preferred, changed) VALUES (?,?,?,?)
                     ON CONFLICT(person) DO UPDATE SET mail=excluded.mail, preferred=excluded.preferred, changed=excluded.changed"
                    id mail (str preferred) (System/currentTimeMillis))
                nil))))

;; --- the door: POST /api/people ---------------------------------------------------------------

(defn search
  "At most 20 people whose name holds `q` (any case), never `except` — names
   only, never an email: for picking a delegate."
  [q-text except]
  (let [needle (str/lower-case (str/trim (str q-text)))]
    (if (str/blank? needle)
      []
      ;; ponytail: a scan of every name — fine for an organisation's people; an FTS index if it grows past ~100k
      (->> (q "SELECT id, name FROM people WHERE id <> ? ORDER BY name" (str except))
           (filter (fn [[_ n]] (str/includes? (str/lower-case (str n)) needle)))
           (take 20)
           (mapv (fn [[id n]] {:id id :name n}))))))

(defn directory
  "Everyone signed in here: [{:id :name :email}] — for a conversation's «@»
   completion, which shows only those with a role on its graph
   (main/mention-directory). ponytail: a scan, as `search`."
  []
  (mapv (fn [[id n e]] {:id id :name (or (not-empty n) e id) :email e}) (q "SELECT id, name, email FROM people")))

(defn me
  "What the person's own Settings show: who, their absence, whom they stand in
   for (now or later), their channels — and the IdP's mail as the default."
  [{:keys [id]}]
  (let [now (System/currentTimeMillis)]
    (cond-> {:person {:id id :name (name-of id)}
             :delegations-to-me (vec (for [[p f t] (q "SELECT person, from_ms, to_ms FROM absences WHERE delegate=? AND to_ms > ? ORDER BY from_ms" id now)]
                                       {:person p :name (name-of p) :from f :to t}))
             :channels (assoc (or (channels-of id) {:preferred "loretile" :links {}})
                              :idp-mail (:email (person id)))}
      (absence-of id) (assoc :absence (absence-of id)))))

(defn api
  "POST /api/people {op …} from signed-in `who` ({:id :name}) → [status
   body]: me | absence {from to delegate} | absence-clear | search {q} |
   channels-set {links {mail} preferred}."
  [who {:keys [op] :as b}]
  (let [id (:id who)
        done (fn [why] (if why [400 {:error why}] [200 (me who)]))]
    (if (nil? (person id))
      [400 {:error "sign in once first"}]
      (case (some-> op name)
        "me" [200 (me who)]
        "absence" (done (set-absence! id (select-keys b [:from :to :delegate])))
        "absence-clear" (done (clear-absence! id))
        "search" [200 {:people (search (:q b) id)}]
        "channels-set" (done (set-channels! id b))
        [400 {:error "op: me, absence, absence-clear, search or channels-set"}]))))

(defn client-api
  "POST /api/people {op \"channels\" person} from named client `client` (its
   [:clients <client>] entry exists — main checks) → 200 {person preferred
   links}, 404 for a person never seen here."
  [{:keys [op] p :person}]
  (if (not= "channels" (some-> op name))
    [400 {:error "op: channels (a client reads a person's channels)"}]
    (if-let [c (when (string? p) (channels-of p))]
      [200 {:person p :preferred (:preferred c) :links (:links c)}]
      [404 {:error "no such person"}])))
