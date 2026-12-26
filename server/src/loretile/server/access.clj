(ns loretile.server.access
  "Who may do what on a graph (wiki/Sign-In.md § 4, slice 3) — only while a
   sign-in mode is on (`on?`); off, nothing here runs and its tables are never
   made.

   Three roles, viewer < editor < owner. PRINCIPALS: a person («u-…»), an IdP
   group (\"group:<name>\", the person's roles: the roles claim or
   LORETILE_ROLES), a client (\"client:<name>\") and \"*\" (everyone signed in,
   never a client). A person's role on a graph (`role`) is the highest of their
   grant, their groups' and \"*\"'s; owner when they have the «admin» role;
   viewer on a demo original or a pack. No role: the graph does not exist for
   them.

   A role on a graph gives none on its ontology (until 2026-12-26 a viewer of
   the one viewed the other, so a write could give a role): a data graph
   carries its ontology's declarations and is whole without it. Nor may a
   graph be PUT on an ontology its writer may not view (graphs/append!, asking
   `views?` — every door's writes pass it): the server gives each graph on an
   ontology its declarations, now and as they change.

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
            [loretile.server.people :as people]
            [loretile.server.projection :as proj]
            [loretile.server.scenes :as scenes]
            [loretile.server.sessions :as sessions]
            [loretile.schema :as schema]))

(defn on?
  "Is a sign-in mode on (`config/signs-in?`)? Then every graph has roles."
  []
  (config/signs-in?))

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
(defonce ^:private cache (atom {}))    ; sorted principals → [version {gid role}]

(defn- granted "{gid role} the grants give `ps`." [ps]
  (reduce (fn [m [g r]] (update m g top (keyword r))) {}
          (q "SELECT graph, role FROM grants WHERE principal IN (SELECT value FROM json_each(?))" (json/write-str ps))))

(defn viewable
  "{gid role} the grants give `who` (not an admin) — what is shipped is
   everyone's beside them (`role`). Cached per principals (a session's person,
   a client) until a grant is written. It reads the grants alone: no graph's
   lock is taken here.
   ponytail: one entry per distinct principal set, never dropped — an LRU
   when a site has tens of thousands of people."
  [who]
  (let [ps (principals who)
        k (sort ps)
        now @version
        [v m] (get @cache k)]
    (if (= v now)
      m
      (let [m (granted ps)]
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
        :else (top (get (viewable who) gid) (when (schema/shipped? gid) :viewer))))

(defn views?
  "What graphs/*views?* is bound to for a request by `who`: a graph id → may
   they view it, asked once per graph — any, while no sign-in mode is on."
  [who]
  (if (on?) (memoize #(some? (role % who))) (constantly true)))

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
          "create-pinned" [(get-in b [:from-release :graph])]
          "tools" [(get-in b [:args :ontology])]
          ;; a version included is read: viewer on its graph
          "include" (when (sequential? (:includes b)) (map #(when (map? %) (:urn %)) (:includes b)))
          nil)))

(def creating
  "Ops that make the graph they name when it does not exist yet: the maker
   becomes its owner (`owned!`)."
  #{"append" "create-pinned" "release-import"})

(defn making
  "What graphs/*making* is bound to for a request by `who` that may make graph
   `gid` (an op of `creating`, a copy's `:to`, a client's patch): [gid who]
   while there is none, and it is let through for that alone — else nil."
  [who gid]
  (when (and (on?) (schema/graph-id? gid) (not (graphs/exists? gid))) [gid (first (principals who))]))

(defn refusal
  "Why `who` may not run graph op `op` with body `b` on `gid`, as [status
   text] — nil when they may (or no sign-in mode is on). No one → 401; no role
   → 404, as for a graph that never existed; a role too low → 403; an op the
   table lacks → 403. An op of `creating` on a graph that does not exist:
   anyone signed in. An ontology version they may not have is refused where it
   would be written (versions/copy-for)."
  [gid who op b]
  (when (on?)
    (let [need (needed op who b)
          ;; asked BEFORE the role: made between the two by the same person's other request, the
          ;; graph was «there» and its maker without a role — their own first write a 404
          new? (and (creating op) (not (graphs/exists? gid)))
          r (role gid who)
          hidden (first (remove #(role % who) (also op b)))]
      (cond
        (not (or (:id who) (:client who))) [401 "sign in first"]
        (nil? need) [403 (str "no role allows " op)]
        hidden [404 (str "no graph " hidden)]
        (and (nil? r) (schema/session-id? gid)) [404 (str "no graph " gid)]
        (and (nil? r) (not new?)) [404 (str "no graph " gid)]
        ;; a demo original refuses an edit in its own words (graphs/demo-refusal: «duplicate it»)
        (and (= "append" op) (schema/shipped? gid)) nil
        (and r (not (at-least? r need))) [403 (str "your role on " gid " is " (name r) ": " op " needs " (name need))]))))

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

(defn maker
  "The person or client who made graph `gid` by a request — the first line of
   its access log, ownership given to oneself (`owned!`) — or nil: made while
   sign-in was off, or by the server."
  [gid]
  (when (on?)
    (let [[[actor principal role]] (q "SELECT actor, principal, role_after FROM access_log WHERE graph=? ORDER BY rowid LIMIT 1" gid)]
      (when (and actor (= actor principal) (= "owner" role)) actor))))

(defn filter-right
  "What `who` may do with saved filter `f` ({:owner :scope :graph}): :change
   it, :use it, or nil — for them there is none. It is there for its author and
   for whoever may view the graph it was saved on (`graph`; one saved before
   2026-12-26 names none: everyone's on its ontology). Of those its author
   changes it, and an editor of the ONTOLOGY graph it is kept under (`scope`) —
   a shipped one, which nobody edits, an admin. Anyone while no sign-in mode is on."
  [who f]
  (cond
    (not (on?)) :change
    (and (some? (:id who)) (= (:id who) (:owner f))) :change
    (and (:graph f) (nil? (role (:graph f) who))) nil
    (at-least? (role (:scope f) who) :editor) :change
    :else :use))

(defn clients
  "The configured clients' principals: [:api :clients], [:mcp :clients], [:changesets :clients]."
  []
  (vec (distinct (for [s [:api :mcp :changesets] [n _] (config/get-in-config [s :clients])] (str "client:" (name n))))))

(defn owner-reads?
  "May one of graph `gid`'s owners — by its grants, an admin only when one
   names them — view graph `g`, with the roles they hold now, whichever they
   act as? A group that owns it is each person known here who holds it. Nobody
   the directory says is gone, no client the configuration no longer has. With
   no sign-in mode on, yes. A person who owns it is not looked up in the
   directory for a `g` open to everyone.
   ponytail: a group's members are asked by their groups as of their last
   sign-in, and only who would view `g` by those is asked of the directory: a
   role the directory gave since counts from their next sign-in."
  [gid g]
  (or (not (on?))
      (let [held #(when-not (people/gone? %) {:id % :roles (people/held-roles %)})]
        (boolean
         (some (fn [[p]]
                 (let [[_ kind n] (re-matches #"(group|client):(.*)" p)]
                   (case kind
                     "client" (and (some #{p} (clients)) (role g {:client n}))
                     "group" (or (role g {:id p :roles [n]})
                                 (some #(and (role g %) (let [now (held (:id %))] (and (some #{n} (:roles now)) (role g now)))) (people/holding n)))
                     (or (role g {:id "*"}) (role g (held p))))))
               (q "SELECT principal FROM grants WHERE graph=? AND role='owner'" gid))))))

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

(defn turned-on!
  "At every start with sign-in on (wiki/Sign-In.md § 5): each graph that has
   no grant — made before, or while sign-in was off — gets the «admin» group
   as owner and \"*\" as editor, each configured client editor: everyone
   signed in still edits what they edited. Demos and packs need none.
   Idempotent: a graph with any grant is passed by. The grants of a graph
   deleted since (a stop between the two) go. → how many graphs."
  []
  (when (on?)
    (locking writing-lock
      (let [have (set (map first (q "SELECT DISTINCT graph FROM grants")))
            gone (events/deleted-ids (graphs/event-store))
            bare (remove #(or (have %) (schema/shipped? %)) (events/graph-ids (graphs/event-store)))]
        (run! #(dropped! % "start") (filter gone have))
        (doseq [gid bare]
          (put! gid "group:admin" :owner "start")
          (put! gid "*" :editor "start")
          (doseq [c (clients)] (put! gid c :editor "start")))
        (when (seq bare) (log "sign-in on:" (count bare) "graphs without grants given to the admin group (owner) and everyone (editor)"))
        (count bare)))))
