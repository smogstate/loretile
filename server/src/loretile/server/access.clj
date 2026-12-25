(ns loretile.server.access
  "Who may do what on a graph (wiki/Sign-In.md § 4, slice 3) — only while a
   sign-in mode is on (`on?`); off, nothing here runs and its tables are never
   made.

   Three roles, viewer < editor < owner. PRINCIPALS: a person («u-…»), an IdP
   group (\"group:<name>\", the person's roles: the roles claim or
   LORETILE_ROLES), a client (\"client:<name>\") and \"*\" (everyone signed in,
   never a client). A person's role on a graph (`role`) is the highest of their
   grant, their groups' and \"*\"'s; owner when they have the «admin» role;
   viewer on a demo original or a pack; viewer on an ontology a graph they may
   view is on. No role: the graph does not exist for them.

   With the global roles of slices 1–2: «admin» is owner of every graph; a
   «viewer» keeps the per-graph role but still writes nothing but views of
   their own (main/role-refusal, checked after this). So a global viewer with
   an editor grant reads, and an owner grant lets them share and delete.

   Two tables in the projection's file: `grants (graph, principal, role,
   granted_by, granted_at)` — the truth, beside the graph, never in its log —
   and `access_log`, every change to it, append only."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.conversations :as conversations]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.server.oidc :as oidc]
            [loretile.server.projection :as proj]
            [loretile.server.scenes :as scenes]
            [loretile.server.sessions :as sessions]
            [loretile.schema :as schema]))

(defn on?
  "Is a sign-in mode on — the proxy's headers trusted, or the server's own
   sign-in? Then every graph has roles."
  []
  (boolean (or (config/get-in-config [:auth :trust-headers]) (oidc/on?) (oidc/bearer?))))

(def ranks {:viewer 1 :editor 2 :owner 3})

(defn at-least? "Is role `r` `need` or higher?" [r need] (>= (get ranks r 0) (get ranks need 99)))

(defn- top [& rs] (last (sort-by ranks (filter ranks rs))))

(defonce ^:private made (atom #{}))   ; the connections whose tables exist

(defn- db []
  (let [d @graphs/db]
    (when-not (@made (:conn d))
      (proj/exec! d "CREATE TABLE IF NOT EXISTS grants (graph TEXT, principal TEXT, role TEXT, granted_by TEXT, granted_at INTEGER,
                     PRIMARY KEY (graph, principal))")
      (proj/exec! d "CREATE INDEX IF NOT EXISTS grants_principal ON grants (principal)")
      (proj/exec! d "CREATE TABLE IF NOT EXISTS access_log (at INTEGER, actor TEXT, graph TEXT, principal TEXT, role_before TEXT, role_after TEXT)")
      (swap! made conj (:conn d)))
    d))

(defn- q [sql & ps] (apply proj/rows (db) sql ps))
(defn- x! [sql & ps] (apply proj/exec! (db) sql ps))

;; --- who ----------------------------------------------------------------------------

(defn admin? "Has person `who` the «admin» role (any case)?" [who]
  (and (nil? (:client who)) (boolean (some #(= "admin" (str/lower-case (str %))) (:roles who)))))

(defn principals
  "What `who` is granted through: a person {:id :roles} — their id, their
   groups, \"*\"; a client {:client name} — \"client:<name>\" alone."
  [who]
  (cond (:client who) [(str "client:" (:client who))]
        (:id who) (into [(:id who) "*"] (map #(str "group:" %)) (:roles who))
        :else []))

(defn principal?
  "Is `p` a principal a grant can name?"
  [p]
  (boolean (and (string? p) (or (= "*" p) (re-matches #"u-[0-9a-f]{16}|(group|client):\S.*" p)))))

;; --- the role -------------------------------------------------------------------------

(defonce ^:private version (atom 0))   ; moves with every grant written: the caches below are past it
(defonce ^:private cache (atom {}))    ; sorted principals → [stamp {gid role}]

(defn- stamp
  "What a cached answer is good for: no grant written since, and the same 10 s
   (a data graph moved onto another ontology changes «models by use»)."
  []
  [@version (quot (System/currentTimeMillis) 10000)])

(defn- granted "{gid role} the grants give `ps`." [ps]
  (reduce (fn [m [g r]] (update m g top (keyword r))) {}
          (q "SELECT graph, role FROM grants WHERE principal IN (SELECT value FROM json_each(?))" (json/write-str ps))))

(defn viewable
  "{gid role} of every graph `who` (not an admin) may view — their grants, the
   demos and packs as viewer, and as viewer the ontology of each graph they
   may view. Cached per principals (a session's person, a client) until a
   grant is written, at most 10 s.
   ponytail: one entry per distinct principal set, never dropped — an LRU
   when a site has tens of thousands of people."
  [who]
  (let [ps (principals who)
        k (sort ps)
        [s m] (get @cache k)
        now (stamp)]
    (if (= s now)
      m
      (let [own (granted ps)
            on (graphs/ontologies)
            direct (into {} (keep (fn [gid] (when-let [r (top (own gid) (when (schema/shipped? gid) :viewer))] [gid r]))) (keys on))
            m (reduce (fn [m [gid r]] (let [o (on gid)]
                                        (if (and r (string? o) (contains? on o)) (update m o top :viewer) m)))
                      direct direct)]
        (swap! cache assoc k [now m])
        m))))

(defn role
  "`who`'s role on graph `gid`: nil | :viewer | :editor | :owner. `who`: a
   person {:id :roles} or a client {:client name}; nil — nobody, no role."
  [gid who]
  (cond (not (or (:id who) (:client who))) nil
        ;; a SESSION graph is its starter's alone (wiki/Harness.md § 3.5): no grant, no
        ;; group, no admin — and only to read: what writes it is the server's run
        (schema/session-id? gid) (when (and (:id who) (nil? (:client who)) (= (:id who) (sessions/owner-of gid))) :viewer)
        (admin? who) :owner
        :else (get (viewable who) gid)))

(defn edits-any?
  "May `who` edit any graph at all? (An uploaded file is read into a graph
   its reader edits: with none, it could never be used.)"
  [who]
  (or (admin? who) (boolean (some #(at-least? % :editor) (vals (viewable who))))))

(defn visible
  "The rows of graphs `who` may view (`rows` of the list, each {:id …}), each
   with their :role."
  [who rows]
  (vec (keep #(when-let [r (role (:id %) who)] (assoc % :role r)) rows)))

;; --- what each op needs -------------------------------------------------------------

(defn- own-view?
  "Is saved view `id` none yet, or `who`'s own and not pinned?"
  [who id]
  (let [v (when id (scenes/saved-view id))]
    (or (nil? v) (and (= (:id who) (:owner v)) (not (:pinned v))))))

(defn- writing [ops] (fn [_ b] (if (contains? ops (some-> (:op b) name)) :editor :viewer)))

(def op-roles
  "Graph op (POST /api/graph/<op>) → the role it needs, or a fn of [who body]
   giving it. An op without a row is REFUSED: forgetting one fails closed."
  (merge
   (zipmap ["events" "rows" "window" "report" "view" "search" "structure" "node" "changesets" "review"
            "galaxies" "galaxy" "expand" "path" "select" "find" "cycles" "scene" "query" "filter"
            "views" "filters" "filter-check" "compare" "result" "check-change" "tools" "versions" "version" "synced"
            "addon-problems" "addon-actions" "wizard"
            ;; a release's check (a named client's test run) and its bundle
            "release-check" "release-export"
            ;; a copy reads its source; the copy is the copier's own (`owned!`)
            "copy"]
           (repeat :viewer))
   (zipmap ["append" "include" "publish" "filter-save" "filter-delete" "create-pinned"
            ;; maker-checker (E11): an editor approves — never one who changed the release (versions/approve!)
            "release-approve" "release-reject" "release-import"] (repeat :editor))
   (zipmap ["delete" "access" "grant"] (repeat :owner))
   ;; conversations are no graph writes: a reader talks (start, post, @mention) — on a
   ;; demo original too —, resolves or reopens one they started; a card's decision
   ;; leads to a graph write: an editor's (the change itself through the guard as them)
   {"conversations" (fn [who b]
                      (case (some-> (:op b) name)
                        ("decide" "release") :editor
                        ("resolve" "reopen") (if (and (:id who) (= (:id who) (get-in (conversations/one (str (:graph b)) (:id b)) [:opened :by])))
                                               :viewer :editor)
                        :viewer))
    "watches" (writing #{"watch" "unwatch"})
    ;; personal values (E14): read and found by a viewer, erased by an editor
    "vault" (writing #{"erase"})
    ;; a personal view a viewer keeps; a pinned one, or another's, is the editors'
    "view-save" (fn [who b] (if (or (get-in b [:view :pinned]) (not (own-view? who (get-in b [:view :id])))) :editor :viewer))
    "view-delete" (fn [who b] (if (and (:id b) (scenes/saved-view (:id b)) (own-view? who (:id b))) :viewer :editor))}))

(defn needed "The role op `op` with body `b` needs from `who`, or nil: no row." [op who b]
  (let [r (get op-roles op)] (if (fn? r) (r who b) r)))

(defn- also
  "The other graphs the body of `op` reads, which `who` must view too."
  [op b]
  (keep #(some-> % str not-empty schema/urn-base)
        (case op
          "copy" [(:ontology b)]
          "create-pinned" [(:ontology b) (get-in b [:from-release :graph])]
          "release-import" [(let [o (or (get-in b [:bundle :ontology]) (get-in b [:bundle "ontology"]))] (or (:urn o) (get o "urn")))]
          "tools" [(get-in b [:args :ontology])]
          ;; a version included is read: viewer on its graph
          "include" (when (sequential? (:includes b)) (map #(when (map? %) (:urn %)) (:includes b)))
          nil)))

(def creating
  "Ops that make the graph they name when it does not exist yet: the maker
   becomes its owner (`owned!`)."
  #{"append" "create-pinned" "release-import"})

(defn refusal
  "Why `who` may not run graph op `op` with body `b` on `gid`, as [status
   text] — nil when they may (or no sign-in mode is on). No one → 401; no role
   → 404, as for a graph that never existed; a role too low → 403; an op the
   table lacks → 403. An op of `creating` on a graph that does not exist:
   anyone signed in."
  [gid who op b]
  (when (on?)
    (let [need (needed op who b)
          r (role gid who)
          hidden (first (remove #(role % who) (also op b)))]
      (cond
        (not (or (:id who) (:client who))) [401 "sign in first"]
        (nil? need) [403 (str "no role allows " op)]
        hidden [404 (str "no graph " hidden)]
        (and (nil? r) (schema/session-id? gid)) [404 (str "no graph " gid)]
        (and (nil? r) (creating op) (not (graphs/exists? gid))) nil
        (nil? r) [404 (str "no graph " gid)]
        ;; a demo original refuses an edit in its own words (graphs/demo-refusal: «duplicate it»)
        (and (= "append" op) (schema/shipped? gid)) nil
        (not (at-least? r need)) [403 (str "your role on " gid " is " (name r) ": " op " needs " (name need))]))))

;; --- grants -----------------------------------------------------------------------------

(defonce ^:private writing-lock (Object.))

(defn grants
  "Graph `gid`'s grants: [{:principal :role :granted-by :granted-at}], owners first."
  [gid]
  (->> (q "SELECT principal, role, granted_by, granted_at FROM grants WHERE graph=? ORDER BY principal" gid)
       (mapv (fn [[p r by at]] {:principal p :role (keyword r) :granted-by by :granted-at at}))
       (sort-by #(- (ranks (:role %) 0)))
       vec))

(defn- put! [gid principal role actor]
  (let [before (some-> (ffirst (q "SELECT role FROM grants WHERE graph=? AND principal=?" gid principal)) keyword)
        now (System/currentTimeMillis)]
    (when (not= before role)
      (if role
        (x! "INSERT OR REPLACE INTO grants (graph, principal, role, granted_by, granted_at) VALUES (?,?,?,?,?)" gid principal (name role) actor now)
        (x! "DELETE FROM grants WHERE graph=? AND principal=?" gid principal))
      (x! "INSERT INTO access_log (at, actor, graph, principal, role_before, role_after) VALUES (?,?,?,?,?,?)"
          now actor gid principal (some-> before name) (some-> role name))
      (swap! version inc)
      nil)))

(defn grant!
  "`principal` gets `role` (:viewer :editor :owner; nil revokes) on graph
   `gid`, by `actor` — logged. → nil, or why not: a bad principal or role, or
   the last owner going."
  [gid principal role actor]
  (let [role (some-> role name keyword)]
    (cond
      (not (principal? principal)) "a principal is u-<16 hex>, group:<name>, client:<name> or *"
      (and role (not (ranks role))) "a role is viewer, editor or owner (none: revoked)"
      (and (= "*" principal) (= :owner role)) "everyone may view or edit a graph, never own it"
      :else
      (locking writing-lock
        (let [owners (set (map first (q "SELECT principal FROM grants WHERE graph=? AND role='owner'" gid)))]
          (if (and (= owners #{principal}) (not= :owner role))
            "a graph keeps at least one owner: give ownership to someone else first"
            (put! gid principal role actor)))))))

(defn owned!
  "Graph `gid` is being made by `who`: they own it, and \"*\" gets
   [:auth :new-graph-access] (:viewer by default; :none — nothing) — or, with
   `readers` (a list of role names, create-pinned's :readers), no \"*\" grant
   at all: each of those roles viewer as \"group:<role>\". Only when
   the graph has no grant yet (a second maker of the same new URN is not an
   owner). Takes no lock of its own: graphs/append! calls it INSIDE the
   transaction that writes the graph's first batch (graphs/*on-create*), so
   a graph is never stored without its owner (a grant lock taken there would
   invert the order `grant!` takes it and the database's in)."
  [gid who & [readers]]
  (when (on?)
    (when (and (empty? (q "SELECT 1 FROM grants WHERE graph=? LIMIT 1" gid)) (seq (principals who)))
      (let [me (first (principals who))
            all (config/get-in-config [:auth :new-graph-access])]
        (put! gid me :owner me)
        (if (some? readers)
          (doseq [r (distinct readers) :let [g (str "group:" r)] :when (not= g me)] (put! gid g :viewer me))
          (when (#{:viewer :editor} all) (put! gid "*" all me)))))))

(defn on-create
  "What graphs/*on-create* is bound to for a request by `who` (`readers`: see
   `owned!`): nil while no sign-in mode is on."
  [who & [readers]]
  (when (on?) #(owned! % who readers)))

(defn created!
  "`owned!` after the fact, under the grants' lock — for a graph made outside
   a request that binds graphs/*on-create*."
  [gid who]
  (when (on?) (locking writing-lock (owned! gid who))))

(defn dropped!
  "Graph `gid` deleted for good: its grants go with it (logged)."
  [gid actor]
  (when (on?)
    (locking writing-lock
      (doseq [[p] (q "SELECT principal FROM grants WHERE graph=?" gid)] (put! gid p nil actor)))))

(defn clients
  "The configured clients' principals: [:api :clients], [:mcp :clients], [:changesets :clients]."
  []
  (vec (distinct (for [s [:api :mcp :changesets] [n _] (config/get-in-config [s :clients])] (str "client:" (name n))))))

(defn turned-on!
  "At every start with sign-in on (wiki/Sign-In.md § 5): each graph that has
   no grant — made before, or while sign-in was off — gets the «admin» group
   as owner and \"*\" as editor, each configured client editor: everyone
   signed in still edits what they edited. Demos and packs need none.
   Idempotent: a graph with any grant is passed by. → how many graphs."
  []
  (when (on?)
    (locking writing-lock
      (let [have (set (map first (q "SELECT DISTINCT graph FROM grants")))
            bare (remove #(or (have %) (schema/shipped? %)) (events/graph-ids (graphs/event-store)))]
        (doseq [gid bare]
          (put! gid "group:admin" :owner "start")
          (put! gid "*" :editor "start")
          (doseq [c (clients)] (put! gid c :editor "start")))
        (when (seq bare) (log "sign-in on:" (count bare) "graphs without grants given to the admin group (owner) and everyone (editor)"))
        (count bare)))))
