(ns loretile.server.main
  "Loretile served by itself: public/ as static files, index.html carrying
   <meta name=\"loretile-backend\"> (the browser's part of the config), and
   /api for what needs the server's credentials:

     GET  /api/health
     GET  /api/version            → {\"version\": \"0.63.0\"} — the release (the bundle's stamp), \"dev\" from source
     POST /api/llm                → the provider and model of the body's `task` ([:llm :tasks], loretile.server.llm-route;
                                    none: [:llm :url]) with its token, inside [:llm :daily-tokens]
                                    (loretile.server.llm-cap; past it 429 {:error \"llm-daily-cap\" :used :cap :resets})
                                    — a NAMED CLIENT of [:api :clients] (Flow) too, by its token, naming a task
                                    [:llm :tasks] maps (else 400 llm-task-not-routed); the answer's headers
                                    X-Loretile-Provider and X-Loretile-Model say what served it
     POST /api/llm/models         → the models a sitting may be put on (`/model`): each provider's live list, names only
     POST /api/llm/usage          → today's {:used :cap :resets} of that cap (cap null: none set)
     POST /api/embed              → [:llm :embed-url] with the gateway token, for [:llm :embed-model], inside
                                    [:llm :embed-daily-tokens] (loretile.server.embedder; past it 429
                                    {:error \"embed-daily-cap\"}), else the local model (loretile.server.embed)
     GET  /api/graphs             → every server-kept graph (EDN)
     No id is ever in a URL (Denis 2026-11-30): every graph operation is a POST
     whose body (EDN or JSON) names the graph — {:graph urn …}:
     POST /api/graph/events     {:graph :after n [:since k] [:format \"json\"]} → {:seq :events} after batch n
                                (0: all); json: tagged like IndexedDB; :since (an event count) + :rows
     POST /api/graph/append     {:graph :events [...] :after n [:create true]} (EDN) → judge + store:
                                {:seq :stored :events :head}, or 422 {:error … :event id}; :create
                                (a graph made in a browser) → 409 when the id is taken
     POST /api/graph/delete     {:graph} → gone for good (409 while it is another's ontology); 410 afterwards
     POST /api/graph/rows       {:graph} → every current row as one JSON string
     POST /api/graph/report     {:graph} → competency questions and pitfalls counted in SQL over the whole graph (EDN)
     POST /api/graph/window     {:graph :centre?} → what a browser holds: every row up to 2 000 topics, else the
                                window around :centre (rows' shape + \"window\" {centre total whole})
     POST /api/graph/view       {:graph [:course :pin] | [:valid :recorded]} → the graph folded from a
                                filtered log (a pinned learner's, the past view) in rows' shape
     POST /api/graph/search     {:graph :q [:limit] [:mode hybrid|semantic|verbatim]} → [[id class title short parent score]]
     POST /api/graph/structure  {:graph} → {nodes, edges} (JSON; ETag = head, If-None-Match → 304)
     POST /api/graph/node       {:graph :id} → {node children out in} (JSON)
     POST /api/graph/changesets {:graph} → the graph's pending changesets
     POST /api/graph/addon-problems {:graph :node? :locale?} → {problems [{addon node? text severity}]}: what the
                                configured add-ons ([:addons]) say of it (E13), kept per head
     POST /api/graph/addon-actions {:graph :node :locale?} → EDN {:actions [{:addon :id :label :url :form? :fields?}]}: the
                                add-ons' actions (E2) that apply to the node for the signed-in person; :again-ms
                                while an add-on's declarations did not answer (ask again then)
     POST /api/graph/wizard     {:graph :type :values {:title :definition :props}} → EDN {:hidden [page name]}: the type's
                                wizard pages whose show-if does not hold of the form's values (scenes/wizard-hidden — the one backend)
     POST /api/graph/vault      {:graph :op read|find|erase …} → personal values (E14, loretile.server.vault)
     POST /api/graph/expand|path|select|find {:graph + the step's arguments} → a SCENE (wiki/Views.md,
                                loretile.server.scenes): a window's rows of its topics + \"scene\" {ids steps hidden}
     POST /api/graph/scene      {:graph :recipe [steps]} → the scene the steps make, in order
     POST /api/graph/views      {:graph :owner?} → saved views: every pinned one and the owner's
     POST /api/graph/filters    {:graph} → the saved filters of the graph's ontology the asker has (access/filter-right; each :problems when it no longer fits)
     POST /api/graph/filter-check {:graph :text} → {ok} or {problems}: a filter's text against the ontology
     POST /api/graph/filter-save {:graph :filter {id? title text owner?}} → the filter; 400 with :problems when the ontology does not answer it
     POST /api/graph/filter-delete {:graph :id}
     POST /api/graph/view-save  {:graph :view {id? title prompt? recipe pinned? owner?}} → the view (created or updated)
     POST /api/graph/view-delete {:graph :id} → {:deleted id}
     POST /api/graph/tools      {:graph} → the graph read tools MCP offers (names, descriptions, JSON schemas);
                                {:graph :name :args} → one read tool's text, run as /api/mcp runs it (the in-app
                                assistant's reads; never a write tool, whatever [:mcp :writes] says)
     POST /api/graph/conversations {:graph :op …} → conversations on the graph's entities (loretile.server.conversations):
                                op list (default; status mine mentioned target node node-ids q) |
                                search {query status? scope: graph|all node-ids?} (words + meaning, best first, each
                                with its match) | get {id} | people |
                                start {target text author source? ai? mentions? key? cards?} | post {id text author mentions?} |
                                decide {id message card status change? author text} (once: 409 after) |
                                release {id message card change author} | resolve {id author note? change?} | reopen {id author} — JSON
     POST /api/conversations    {:mine? :mentioned? :status? :q?|:query? :node-ids?} → the conversations of every graph
                                ({:stamp true} → {:stamp}: what moves when any conversation does — a browser's poll)
                                (a person's own list; `q` searches them: best first, each with its match)
     POST /api/graph/publish    {:graph :version? :note?} → a published VERSION, immutable (loretile.server.versions):
                                an ontology's semver checked against the last (additions: minor/patch; breaking:
                                major), a data graph's release r1, r2 … → {graph version urn hash at}, else
                                {error reasons? text} | versions {:graph} → its versions, newest first |
                                version {:urn <base>:<x.y.z>} or {:graph :version} → one version with its snapshot
                                — versions, version and create-pinned also for a NAMED CLIENT with its
                                [:api :clients] Bearer, no person (`client-graph-ops`): its grants judge it
     POST /api/graph/release-approve {:graph :version :note?} → MAKER-CHECKER (E11): an editor who changed
                                nothing in the release's diff, every [:releases :required-checks] passed →
                                its state; else {error text what?|checks?} | release-reject {:graph :version :reason}
     POST /api/graph/release-check {:graph :version :check :status pending|passed|failed :summary :url?} — a
                                named client's (Flow's test run); the latest per check wins
     POST /api/graph/release-export {:graph :version} → a bundle {format source ontology snapshot approvals} (JSON) |
                                release-import {:bundle :graph? :preview? :base?} → the graph pinned and brought to its
                                snapshot in one change, published as a new PROPOSED release here (provenance: the
                                source); preview: the counts and the :head, sent back as :base (409 once it moved)
                                — release-check, -export, -import also for a named client
     POST /api/cards            {op id on-behalf-of? via? external-id? …} → task cards a named client posts
                                (loretile.server.cards, wiki/Cards.md): start | post | decide | withdraw | get,
                                idempotent by the command id; the /api/patch door
     POST /api/tasks            {op inbox|stamp|decide} → the person's task cards («My tasks»)
     POST /api/home             {op list|add|update|undo|watch|seen|remove|reorder|run|examples|vocabulary} → the person's Home of tiles
     POST /api/waiting          {count?} → «Waiting for me»: the tasks, releases and conversations that wait for the person — or how many (loretile.server.waiting)
     POST /api/kpi              {days 7|30|90 graph?} → the core's KPIs over the graphs the person reads (loretile.server.kpi)
     POST /api/drafts           {op get|put|discard target draft?} → the person's unfinished wizard of that target (loretile.server.drafts)
     POST /api/files            {op start|part|finish|abort|get …} → originals in the file store, uploaded in parts;
                                  get streams one back to who may read a graph or session holding it (loretile.server.files)
     POST /api/session          {op start|status|stop|candidates|transcript|list …} → the assistant's sessions on the server:
                                  a run reading documents into a session graph, private to its starter (loretile.server.sessions)
     POST /api/ticket           {client locale?} → {ticket exp}: an E18 ticket for the signed-in person — roles, acting, locale (loretile.server.ticket)
     POST /api/people           {op me|absence|absence-clear|search|channels-set …} → the signed-in person's absence,
                                delegate and channels (E9, E10 — loretile.server.people); a named client with a
                                [:clients <name>] entry: {op channels person} → {person preferred links}; sign-in on only
     POST /api/graph/access     {:graph} → its grants {:graph :grants [{principal role granted-by granted-at}]} (owners;
                                sign-in on only — loretile.server.access)
     POST /api/graph/grant      {:graph :principal :role} → a role given (nil revokes; the last owner stays) → the grants
     POST /api/saved-view       {:id} → one saved view (a shared link names only the view)
     POST /api/changesets       (markdown, front matter `graph:`) → 201; Bearer [:changesets :token] once set; open before
     POST /api/changeset        {:id} → {:id :graph :title :source :text}
     POST /api/mcp              → MCP for agents (loretile.server.mcp), Bearer [:mcp :token] once set; open before
     POST /api/patch            → {graph, id, nodes, edges, remove, …} in JSON → one change event
                                (loretile.server.patch); Bearer [:api :token] once set; open before
     POST /api/changes          → {graph, since, limit?} → what changed after event `since`, as a patch would send it, and the head;
                                  {graph, events: true, after, types?} → E17: each event after batch `after` (id, actor, recorded, nodes touched)
                                to read on from (a page: at most 10 000 changes, :more while there are more)
     POST /api/schema           → {graph | ontology, type?, version?} → the ontology as one JSON Schema (draft 2020-12):
                                a patch document {nodes, edges} (each node by its type, each edge by its relation,
                                the domain/range of ends named {type, key}), every type's and relation's properties;
                                versioned (x-version, ETag): {unchanged, version} when `version` is current,
                                If-None-Match → 304
     POST /api/validate         → {graph | ontology} + {nodes, edges} | {type, object} | {type, objects} → every problem
                                the write would meet, per item ({ok, items, gaps?}); nothing stored (loretile.patch/validate)

   Sign-in (wiki/Sign-In.md) is off by default: then it runs behind an auth proxy."
  (:gen-class)
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [loretile.server.access :as access]
            [loretile.server.addons :as addons]
            [loretile.server.processes :as processes]
            [loretile.server.projection :as proj]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.conversation-store :as conversation-store]
            [loretile.server.conversations :as conversations]
            [loretile.server.demos :as demos]
            [loretile.server.packages :as packages]
            [loretile.server.embed :as embed]
            [loretile.server.embedder :as embedder]
            [loretile.server.graphs :as graphs]
            [loretile.server.home :as home]
            [loretile.server.kpi :as kpi]
            [loretile.server.drafts :as drafts]
            [loretile.server.files :as files]
            [loretile.server.sessions :as sessions]
            [loretile.server.session-memory :as session-memory]
            [loretile.llm-wire :as wire]
            [loretile.server.llm-cap :as llm-cap]
            [loretile.server.llm-route :as llm-route]
            [loretile.server.log :refer [log passed-over]]
            [loretile.server.mcp :as mcp]
            [loretile.server.migrate :as migrate]
            [loretile.server.patch :as patch]
            [loretile.server.people :as people]
            [loretile.server.questions :as questions]
            [loretile.server.oidc :as oidc]
            [loretile.server.scenes :as scenes]
            [loretile.server.watches :as watches]
            [loretile.server.vault :as vault]
            [loretile.server.ticket :as ticket]
            [loretile.server.token :as token]
            [loretile.server.versions :as versions]
            [loretile.server.waiting :as waiting]
            [loretile.server.includes :as includes]
            [loretile.schema :as schema]
            [loretile.fold :as fold]
            [loretile.typing :as typing])
  (:import (com.sun.net.httpserver HttpExchange HttpHandler HttpServer)
           (java.io ByteArrayOutputStream File FilterInputStream InputStream InputStreamReader PushbackReader)
           (java.net InetSocketAddress URI URLDecoder URLEncoder)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse
                          HttpResponse$BodyHandlers)
           (java.nio.charset StandardCharsets)
           (java.nio.file Files)
           (java.time Duration)
           (java.util.concurrent Executors)
           (java.util.zip GZIPInputStream GZIPOutputStream)))

(defn- gzip?
  "Is this response worth gzipping for this request: text of some size, to a
   client that takes gzip?"
  [^HttpExchange ex content-type ^bytes body]
  (boolean (and content-type (> (alength body) 1024)
                (re-find #"^text/|json|edn|javascript|xml|svg" content-type)
                (some-> (.getFirst (.getRequestHeaders ex) "Accept-Encoding") (str/includes? "gzip")))))

(defn- gzipped ^bytes [^bytes b]
  (let [bo (ByteArrayOutputStream.)]
    (with-open [g (GZIPOutputStream. bo)] (.write g b))
    (.toByteArray bo)))

(defn- send!
  "The response — gzipped when the client takes it and it is text worth it.
   `body` bytes, or an InputStream sent as it is read (a file from the store),
   `size` bytes long when known."
  [^HttpExchange ex status content-type body & [size]]
  (if (instance? InputStream body)
    (with-open [^InputStream in body]
      (when content-type (.set (.getResponseHeaders ex) "Content-Type" content-type))
      (.sendResponseHeaders ex status (long (or size 0)))
      (with-open [out (.getResponseBody ex)] (.transferTo in out)))
  (let [^bytes body body
        h (.getResponseHeaders ex)
        gz? (gzip? ex content-type body)
        body (if gz? (gzipped body) body)]
    (when content-type (.set h "Content-Type" content-type))
    (when content-type (.add h "Vary" "Accept-Encoding"))
    (when gz? (.set h "Content-Encoding" "gzip"))
    (if (or (= "HEAD" (.getRequestMethod ex)) (zero? (alength body)))
      (.sendResponseHeaders ex status -1)
      (do (.sendResponseHeaders ex status (alength body))
          (with-open [out (.getResponseBody ex)] (.write out body)))))))

(defn- send-text! [ex status text]
  (send! ex status "text/plain; charset=utf-8" (.getBytes (str text) StandardCharsets/UTF_8)))

;; --- static files ---------------------------------------------------------------

(def ^:private types
  {"html" "text/html; charset=utf-8" "js" "text/javascript" "mjs" "text/javascript"
   "css" "text/css" "json" "application/json" "svg" "image/svg+xml" "png" "image/png"
   "ico" "image/x-icon" "wasm" "application/wasm" "edn" "application/edn; charset=utf-8"
   "txt" "text/plain; charset=utf-8" "zip" "application/zip" "data" "application/octet-stream"
   "woff2" "font/woff2" "map" "application/json" "webp" "image/webp" "gif" "image/gif"
   "jpg" "image/jpeg" "jpeg" "image/jpeg" "mp4" "video/mp4"})

(defn- type-of [^File f]
  (get types (str/lower-case (or (second (re-find #"\.([^.]+)$" (.getName f))) ""))
       "application/octet-stream"))

(defn- html-attr [s]
  (-> s (str/replace "&" "&amp;") (str/replace "\"" "&quot;") (str/replace "<" "&lt;")))

;; --- the person, as the sign-in proxy names them ([:auth :trust-headers]) ----------
;; A company's SSO proxy in front of Loretile signs the person in and sends who they
;; are on EVERY request: LORETILE_USER (their login) and LORETILE_ROLES (comma-
;; separated). Trusted only when the operator says nothing reaches the server but
;; through that proxy — which must also drop these headers when a client sends them.

(def ^:dynamic *person* "The person this request comes from, or nil." nil)

(def ^:dynamic *client*
  "The NAMED CLIENT ([:api :clients]) a graph op of `client-graph-ops` comes
   from, named by its Bearer token — no person needed — or nil."
  nil)

(def client-graph-ops
  "The browser's graph ops a named client also reaches with its [:api :clients]
   token, judged by the client's grants like a person's (`access/refusal`):
   Flow reads a definitions graph's releases and makes its pinned cases graphs
   from them, which it then owns (wiki/Flow.md § 3–4), and reads one node of a
   graph it may view (an entity's shadow case, § 8a); a client that owns a
   graph lists and grants its access (a bank's system sharing its data graph
   with Flow: `client:flow`). The rest stay a person's; the patch API is a
   client's way to write."
  #{"versions" "version" "create-pinned" "release-check" "release-export" "release-import" "node" "access" "grant"})

(defn- sha256-hex [^String s]
  (format "%064x" (BigInteger. 1 (.digest (java.security.MessageDigest/getInstance "SHA-256") (.getBytes s StandardCharsets/UTF_8)))))

(defn signing-in?
  "Does this server know who each person is — the proxy's headers trusted, or
   its own sign-in (OpenID Connect, [:auth :oidc])? Then /api/ answers no one else."
  []
  (access/on?))

(defn person
  "{:id \"u-<16 hex>\" :name login :roles [..]}: from the proxy's headers, when
   [:auth :trust-headers] is on and LORETILE_USER is set (the id opaque — a login
   can be an email; events carry the id — stable per login); else from the
   session cookie, when [:auth :oidc] is on (loretile.server.oidc); else nil."
  [^HttpExchange ex]
  (let [h (.getRequestHeaders ex)]
    (cond
      (config/get-in-config [:auth :trust-headers])
      ;; usually an email: one person whatever the case the proxy sends it in
      (when-let [u (some-> (.getFirst h "LORETILE_USER") str/trim str/lower-case not-empty)]
        (with-meta {:id (str "u-" (subs (sha256-hex u) 0 16)) :name u
                    :roles (->> (str/split (or (.getFirst h "LORETILE_ROLES") "") #",") (map str/trim) (remove str/blank?) vec)}
          {:issuer "header" :sub u :email (when (str/includes? u "@") u)}))
      :else (or (when (oidc/bearer?) (oidc/bearer-person (.getFirst h "Authorization")))
                (when (oidc/on?) (oidc/session-person (.getFirst h "Cookie")))))))

(defn foreign-write
  "The first event of an append that is not `p`'s own — another actor, or a
   name given to someone, or another name than theirs — else nil."
  [p events]
  (first (filter (fn [e] (or (not= (:id p) (:ev/actor e))
                             (some (fn [[op a]] (and (= :graph-set op) (contains? a :authors)
                                                     (not= {(:id p) (:name p)} (:authors a))))
                                   (:ops e))))
                 events)))

(def ^:private writes
  "What each graph op writes: true — always; a set — the body's :op values that write."
  {"append" true "copy" true "create-pinned" true "delete" true "publish" true "include" true
   "release-approve" true "release-reject" true "release-import" true
   "filter-save" true "filter-delete" true "grant" true
   "conversations" #{"start" "post" "decide" "release" "reopen" "resolve"}
   "watches" #{"watch" "unwatch"}
   "vault" #{"erase"}
   ;; the doors beside the graph ops: a reading spends the site's AI tokens and starts
   ;; conversations in its graph, `decide` settles what it proposes, an upload is what it reads
   "session" #{"start" "resume" "decide"}
   "files" #{"start"}})

(defn readers-problem
  "Why create-pinned's `:readers` (when the body has one) is not a list of at
   most 100 role names — strings, non-blank, no surrounding spaces, ≤ 128 chars — or nil."
  [b]
  (when (contains? b :readers)
    (let [r (:readers b)]
      (when-not (and (sequential? r) (<= (count r) 100)
                     (every? #(and (string? %) (not (str/blank? %)) (= % (str/trim %)) (<= (count %) 128)) r))
        ":readers: a list of at most 100 role names (strings), each viewer of the new graph"))))

(defn- own-view?
  "May person `p` change saved view `id` as a viewer: none yet by that id, or
   their own and not pinned?"
  [p id]
  (let [v (when id (scenes/saved-view id))]
    (or (nil? v) (and (= (:id p) (:owner v)) (not (:pinned v))))))

(defn role-refusal
  "Why person `p` may not run graph op `op` with body `b`, as [status text] — nil
   when they may. Roles from LORETILE_ROLES: «viewer» changes no graph but keeps
   views of their own (saved, renamed, deleted — never pinned for everyone),
   whatever their grants; «admin» wins over viewer. «viewer» is read off every
   role HELD (`:held`), never the roles an active role narrowed to — acting as
   another role never lifts it; «admin» off the narrowed ones (acting only
   ever narrows). Who deletes, and every
   other per-graph right, is the graph's grants' (`access/refusal`, checked
   first). No person (the proxy not trusted): no rule here."
  [p op b]
  (when p
    (let [has? (fn [r rs] (some #(= r (str/lower-case (str %))) rs))
          admin? (has? "admin" (:roles p))
          viewer? (and (has? "viewer" (or (:held p) (:roles p))) (not admin?))
          w (writes op)
          write? (if (set? w) (contains? w (some-> (:op b) name)) (boolean w))]
      (cond
        (and viewer? write?) [403 "a viewer changes nothing"]
        (and viewer? (= "view-save" op) (or (get-in b [:view :pinned]) (not (own-view? p (get-in b [:view :id])))))
        [403 "a viewer saves views of their own, never pinned for everyone"]
        (and viewer? (= "view-delete" op) (or (nil? (:id b)) (nil? (scenes/saved-view (:id b))) (not (own-view? p (:id b)))))
        [403 "a viewer deletes only views of their own"]))))

(defn- as-person
  "A browser's request body with who it is taken from the proxy, never from the
   body: a conversation's author, a view's or filter's owner, «mine»."
  [b]
  (if (and *person* (map? b))
    (cond-> (assoc b :author (select-keys *person* [:id :name]))
      (contains? b :owner) (assoc :owner (:id *person*))
      (:mine b) (assoc :mine (:id *person*))
      (map? (:view b)) (assoc-in [:view :owner] (:id *person*))
      (map? (:filter b)) (assoc-in [:filter :owner] (:id *person*)))
    b))

(defn- actor-of
  "Who writes what request body `b` asks (an event's :ev/actor): the named
   client, else the signed-in person — never what the body says while a
   sign-in mode is on; with none on, who the body names (nobody is verified
   then: the name of Settings)."
  [b]
  (or *client* (:id *person*)
      (when-not (access/on?) (some-> (or (get-in b [:author :id]) (:actor b)) str not-empty))))

(defn- visible-to
  "Graph id → may `who` view it: every graph but a session's while no sign-in
   mode is on, else those they have a role on (`access/role`, the one check) — for answers that
   name other graphs than the request's (a search of every graph, counts, the
   data graphs on an ontology)."
  [who]
  (if (access/on?) (access/views? who) (complement schema/session-id?)))

(defn- mention-directory
  "For a conversation's «@» completion (op people with q), sign-in on: the
   people table and whether one of them has a role on graph `gid`
   (`access/role`, the one check) — else nil: those who took part only."
  [gid b]
  (when (and (access/on?) (= "people" (some-> (:op b) name)) (contains? b :q))
    {:directory (people/directory)
     :member? #(some? (access/role gid {:id % :roles (people/roles-of %)}))}))

(defn- actor-name "`actor-of`, by name: who a version or release records." [b]
  (or *client* (:name *person*)
      (when-not (access/on?) (some-> (or (get-in b [:author :name]) (get-in b [:author :id]) (:actor b)) str not-empty))))

(defn browser-config
  "What the browser may know: no gateway url, no token — and who the person is,
   when the sign-in proxy says so."
  [cfg & [p]]
  (let [{:keys [shape model max-output native-tools context-tokens compact-at]} (:llm cfg)
        em (embedder/model cfg)]
    (cond-> {:shape shape :model model :context-tokens context-tokens :compact-at compact-at
             :graphs? (boolean (get-in cfg [:graphs :url]))}
      ;; the operator's address where a site switched off is started again: the banner's link
      (get-in cfg [:app :start-url]) (assoc :start-url (get-in cfg [:app :start-url]))
      max-output (assoc :max-output max-output)
      (false? native-tools) (assoc :native-tools false)
      ;; several providers: each task's shape, cap and tools (and, for Settings, who serves it) — never a url or a key
      (llm-route/browser-tasks (:llm cfg)) (assoc :tasks (llm-route/browser-tasks (:llm cfg)))
      ;; a sitting's own model (`/model`): each provider's shape, cap and tools — the models it lists come from api/llm/models
      (or model (seq (:tasks (:llm cfg)))) (assoc :providers (llm-route/browser-providers (:llm cfg)))
      em (assoc :embed-model em)
      ;; add-ons to ask for a graph's problems (E13): the app asks only when there are
      (seq (:addons cfg)) (assoc :addons? true)
      ;; the Flow add-on installed: only then does the app render anything of it (its Processes views)
      (some #(= "flow" (name %)) (keys (:addons cfg))) (assoc :flow? true)
      ;; the account menu shows the full address (kept on the person's meta: people/seen!)
      p (assoc :person (cond-> p (:email (meta p)) (assoc :email (:email (meta p)))))
      ;; signed in here (not by a proxy): the app offers «Sign out»
      (and p (get-in cfg [:auth :oidc])) (assoc :sign-out true))))

(defn index-html [^String html cfg & [p]]
  (str/replace-first
   html "<meta charset=\"utf-8\">"
   (str "<meta charset=\"utf-8\">\n"
        "<meta name=\"loretile-backend\" content=\"" (html-attr (pr-str (browser-config cfg p))) "\">"
        (when-not (get-in cfg [:app :demos]) "\n<meta name=\"loretile-demos\" content=\"off\">"))))

(defn version
  "The release this server serves: the version `make bundle` stamped into its
   index.html (<meta name=\"loretile-version\">) — the Docker image's tag —
   else \"dev\" (a source checkout). Read once: the bundle does not change
   under a running server."
  []
  (let [f (File. ^String (config/get-in-config [:server :public-dir]) "index.html")]
    (or (when (.isFile f)
          (second (re-find #"<meta name=\"loretile-version\" content=\"([^\"]+)\">" (slurp f :encoding "UTF-8"))))
        "dev")))

(def ^:private version* (delay (version)))

(defn- serve-file! [^HttpExchange ex]
  (let [root (.getCanonicalFile (File. ^String (config/get-in-config [:server :public-dir])))
        path (URLDecoder/decode (.getRawPath (.getRequestURI ex)) StandardCharsets/UTF_8)
        f (.getCanonicalFile (File. root path))
        f (if (.isDirectory f) (File. f "index.html") f)]
    (cond
      (not (#{"GET" "HEAD"} (.getRequestMethod ex))) (send-text! ex 405 "Method not allowed")
      (not (str/starts-with? (.getPath f) (str (.getPath root) File/separator))) (send-text! ex 404 "Not found")
      (not (.isFile f)) (send-text! ex 404 "Not found")
      ;; our own sign-in and nobody signed in: the page sends the browser to it, keeping
      ;; where it was going (the hash too — the server never sees it)
      (and (= "index.html" (.getName f)) (oidc/on?) (nil? *person*))
      (do (.set (.getResponseHeaders ex) "Cache-Control" "no-store")
          (send! ex 200 "text/html; charset=utf-8"
                 (.getBytes (str "<!doctype html><meta charset=\"utf-8\"><title>Loretile</title>"
                                 "<script>location.replace('auth/login?return='+encodeURIComponent(location.pathname+location.search+location.hash))</script>")
                            StandardCharsets/UTF_8)))
      (= "index.html" (.getName f))
      (do (.set (.getResponseHeaders ex) "Cache-Control" "no-cache")
          (send! ex 200 (type-of f) (.getBytes ^String (index-html (slurp f) @config/current *person*) StandardCharsets/UTF_8)))
      :else (send! ex 200 (type-of f) (Files/readAllBytes (.toPath f))))))

;; --- the gateway --------------------------------------------------------------------

(def ^:private http (delay (-> (HttpClient/newBuilder) (.connectTimeout (Duration/ofSeconds 20)) .build)))

(def ^:private passed-headers ["Content-Type" "anthropic-version" "anthropic-beta"])

(defn- forward
  "POST `body` to `url` with token `tok`, the auth header and timeout of
   `route` (llm-route/route; nil: the single-provider keys'). `task`: the
   server's own call — named in X-Loretile-Task only with [:llm :name-task]."
  [^HttpExchange ex url ^bytes body tok & [route task]]
  (let [{:keys [auth-header auth-prefix timeout-ms shape]} (or route (config/get-in-config [:llm]))
        sent (into {} (keep (fn [h] (when-let [v (some-> ex .getRequestHeaders (.getFirst h))] [h v]))) passed-headers)
        b (-> (HttpRequest/newBuilder (URI. url))
              (.timeout (Duration/ofMillis timeout-ms))
              (.POST (HttpRequest$BodyPublishers/ofByteArray body)))]
    (doseq [[h v] sent] (.header b h v))
    (when-not (get sent "Content-Type") (.header b "Content-Type" "application/json"))   ; the server's own call (model-ask!)
    (when (and route (= :anthropic shape) (nil? (get sent "anthropic-version")))
      (.header b "anthropic-version" "2023-06-01"))
    (when (and task (config/get-in-config [:llm :name-task])) (.header b "X-Loretile-Task" (name task)))
    (when tok (.header b auth-header (str auth-prefix (:token tok))))
    (.send ^HttpClient @http (.build b) (HttpResponse$BodyHandlers/ofByteArray))))

(declare read-bytes send-json!)

(defn- llm-db
  "The graphs file (`llm_spend` beside the embedder's spend); nil when it
   cannot be opened — the cap then refuses, if one is set."
  [] (try (graphs/event-store) @graphs/db (catch Exception _ nil)))

(defn- route-token
  "The token for `route`: the provider \"default\"'s through loretile.server.token
   (a provider, refreshed), a named provider's as configured."
  [route]
  (if (:legacy route) (token/current) (when-let [t (:token route)] {:token t})))

;; each provider's model list, as it answers GET …/models: {name {:at ms :models [{:id :name}]|nil}}
(defonce ^:private model-lists (atom {}))
(def ^:private model-list-ms 3600000)        ; a list read is kept an hour
(def ^:private model-list-failed-ms 120000)  ; one that failed is asked again after two minutes

(defn- read-model-list
  "Provider `pn`'s models, asked with its key: [{:id :name}], nil when it
   cannot be read (no list url, an error, a timeout)."
  [llm pn]
  (let [p (llm-route/provider llm pn) u (llm-route/models-url p) tok (route-token p)]
    (when u
      (try
        (let [anth? (= :anthropic (:shape p))
              b (-> (HttpRequest/newBuilder (URI. (if anth? (str u "?limit=1000") u)))
                    (.timeout (Duration/ofSeconds 15)) .GET)]
          (when anth? (.header b "anthropic-version" "2023-06-01"))
          (when tok (.header b (:auth-header p) (str (:auth-prefix p) (:token tok))))
          (let [^HttpResponse r (.send ^HttpClient @http (.build b) (HttpResponse$BodyHandlers/ofString))]
            (if (= 200 (.statusCode r))
              (vec (for [m (get (json/read-str (.body r)) "data") :when (map? m)]
                     {:id (get m "id") :name (or (get m "display_name") (get m "name"))}))
              (do (log "llm models:" pn "answered" (.statusCode r)) nil))))
        (catch Exception e (log "llm models:" pn "unreadable:" (.getMessage e)) nil)))))

(defn- model-list
  "Provider `pn`'s models, read at most once an hour. One read that fails
   keeps the last good list (every conversation on a model of it was thrown
   off, 2026-12-25) and is tried again after two minutes."
  [llm pn]
  (let [{:keys [at models failed?]} (get @model-lists pn) now (System/currentTimeMillis)]
    (if (and at (< (- now at) (if failed? model-list-failed-ms model-list-ms)))
      models
      (let [read (read-model-list llm pn) ms (or read models)]
        (swap! model-lists assoc pn {:at now :models ms :failed? (nil? read)})
        ms))))

(defn- llm-catalogue
  "The models a sitting may be put on (llm-route/catalogue), each provider's
   list read at most once an hour, the providers asked side by side."
  [llm]
  (let [ls (into {} (pmap (fn [pn] [pn (model-list llm pn)]) (llm-route/catalogue-providers llm)))]
    (llm-route/catalogue llm ls)))

(defn- wire-bytes
  "A model call's body as it is sent: letters as they are — escaped, a
   Russian text was five times its size, and the cap held it so."
  ^bytes [m]
  (.getBytes ^String (json/write-str m :escape-unicode false :escape-slash false) StandardCharsets/UTF_8))

(defn- routed
  "A model call's body → [route body']: the provider and model its `task`
   names (llm-route/route) — or, when it names a sitting's `choice`, that
   provider and model, if the catalogue lists it ([::refused body] if not) —
   task and choice taken out, the model put in. A body that is not a JSON
   object goes as it is, to the :default task's provider."
  [^bytes body]
  (let [llm (config/get-in-config [:llm])
        m (try (json/read-str (String. body StandardCharsets/UTF_8)) (catch Exception _ nil))
        t (when (map? m) (get m "task"))
        c (when (map? m) (get m "choice"))
        r (if (some? c) (llm-route/chosen llm t c (llm-catalogue llm)) (llm-route/route llm t))]
    (cond
      (nil? r) [::refused body]
      (map? m) [r (wire-bytes (cond-> (dissoc m "task" "choice") (:model r) (assoc "model" (:model r))))]
      :else [r body])))

(defn- settling
  "A model call made under what the day's cap holds for it (`held`,
   llm-cap/admit!): `call` is given `send!`, a fn of a token →
   the reply of `(send token)`, and answers the last one — the hold is then
   settled to what it cost. Nothing sent (no token, no connection) gives it
   back; a call sent that never answers keeps its worst case, as does one
   whose cost is not known (wiki/Code.md § SERVER CAP)."
  [held ^bytes body send call]
  (let [under-way? (volatile! false)
        send! (fn [tok] (vreset! under-way? true) (let [r (send tok)] (vreset! under-way? false) r))]
    (try
      (let [^HttpResponse r (call send!)]
        (llm-cap/settle! (llm-db) held (llm-cap/used body (.body r) (.statusCode r)))
        r)
      (catch Throwable e
        (when (or (not @under-way?) (llm-cap/unsent? e)) (llm-cap/settle! (llm-db) held 0))
        (throw e)))))

(defn- task-named
  "The task a model call's `body` names (its `task`), or nil."
  [body]
  (when (bytes? body)
    (let [m (try (json/read-str (String. ^bytes body StandardCharsets/UTF_8)) (catch Exception _ nil))]
      (when (map? m) (some-> (get m "task") str)))))

(defn- proxy! [^HttpExchange ex]
  (let [body (when (= "POST" (.getRequestMethod ex)) (read-bytes ex))
        ;; a NAMED CLIENT (Flow) names a task the operator mapped ([:llm :tasks]): never the default by a typo —
        ;; its release pins the model the task serves
        unrouted (when *client*
                   (let [t (task-named body)]
                     (when-not (and t (get-in (config/get-in-config [:llm :tasks]) [(keyword t)])) (or t ""))))
        [route body] (if (and (bytes? body) (nil? unrouted)) (routed body) [nil body])
        url (when (map? route) (:url route))]
    (cond
      (not= "POST" (.getRequestMethod ex)) (send-text! ex 405 "Method not allowed")
      unrouted (send-json! ex 400 (json/write-str {:error "llm-task-not-routed" :task unrouted}))
      ;; a choice the catalogue does not list: never another model in its place (the browser says so)
      (= ::refused route) (send-json! ex 400 (json/write-str {:error "llm-choice-not-offered"}))
      (= ::too-big body) (send-text! ex 413 (str "at most " (config/get-in-config [:server :max-request-mb]) " MB per request (unzipped)"))
      (str/blank? url) (send-text! ex 404 "llm url is not configured")
      :else
      (let [held (llm-cap/admit! (llm-db) (llm-cap/worst body (:max-output route)) (:provider route))]
      (if-let [code (:refused held)]
        ;; the browser says it in its words, by the code (llm/server-refusal)
        (send-json! ex (if (= code "llm-daily-cap") 429 503)
                    (json/write-str (merge {:error code} (try (llm-cap/usage (llm-db)) (catch Exception _ nil)))))
      (let [t0 (System/nanoTime)
            ^HttpResponse r (settling held body #(forward ex url body % route)
                                      (fn [send!]
                                        (let [tok (route-token route)
                                              ^HttpResponse r (send! tok)]
                                          (if (and tok (:gen tok) (= 401 (.statusCode r)))
                                            (do (token/invalidate! (:gen tok)) (send! (token/current)))
                                            r))))]
        ;; one line per model call (2026-12-07: «it hangs, no progress» — the
        ;; operator sees what the gateway answered and how long it took; a
        ;; call past [:llm :timeout-ms] is logged as failed by the handler)
        (log "llm call:" (name (:task route)) "→" (:provider route) (str (:model route)) (.statusCode r) "in" (quot (- (System/nanoTime) t0) 1000000) "ms," (alength ^bytes body) "bytes sent," (alength ^bytes (.body r)) "received"
             (if *client* (str "· client " *client*) ""))
        ;; what served it, for a client's receipt (Flow's: the provider and the model, never a url or a key)
        (.set (.getResponseHeaders ex) "X-Loretile-Provider" (str (:provider route)))
        (when (:model route) (.set (.getResponseHeaders ex) "X-Loretile-Model" (str (:model route))))
        (send! ex (.statusCode r)
               (.orElse (.firstValue (.headers r) "content-type") "application/json")
               (.body r))))))))

(defn model-ask!
  "A model call the SERVER makes itself — a session's run (loretile.server.
   sessions) — routed like api/llm by `task` (llm-route/route), or on a
   sitting's `choice` {:provider :model} where the catalogue lists it, INSIDE
   the same daily cap (llm-cap/admit! … settle!), in the provider's shape
   (loretile.llm-wire): `system` and the `turns` — `user`: one user turn's
   text — with the `tools` it may call natively →
   {:text :calls [{:id :name :args}] :ms :model :tokens-in :tokens-out}, or
   {:error code :status?} (the cap: \"llm-daily-cap\")."
  [{:keys [task system user turns tools max-tokens choice]}]
  (let [llm (config/get-in-config [:llm])
        r (if choice (llm-route/chosen llm task (update-keys choice name) (llm-catalogue llm)) (llm-route/route llm task))
        mt (or max-tokens (:max-output r) (:max-output llm) 4096)
        m (assoc (wire/wire (:shape r) system (or turns [{:role :user :text user}]) tools) :max_tokens mt)
        body (wire-bytes (cond-> m (:model r) (assoc :model (:model r))))]
    (cond
      (nil? r) {:error "llm-choice-not-offered" :status 400}   ; never another model in its place
      (str/blank? (:url r)) {:error "llm-not-configured"}
      :else
      (let [held (llm-cap/admit! (llm-db) (llm-cap/worst body mt) (:provider r))]
        (if-let [code (:refused held)]
          {:error code}
          (let [t0 (System/nanoTime)
                ;; no token, unreachable, timed out: that call fails — the run waits and tries again
                ^HttpResponse resp (try (settling held body #(forward nil (:url r) body % r (or task :default))
                                                  (fn [send!] (send! (route-token r))))
                                        (catch Exception e (log "llm call (server) failed:" (ex-message e)) nil))]
            (if (nil? resp)
              {:error "llm-unreachable"}
          (let [ms (quot (- (System/nanoTime) t0) 1000000)
                rb ^bytes (.body resp)]
            (log "llm call (server):" (name (:task r)) "→" (:provider r) (str (:model r)) (.statusCode resp) "in" ms "ms")
            (if (not= 200 (.statusCode resp))
              {:error "llm-failed" :status (.statusCode resp)}
              (let [j (try (json/read-str (String. rb StandardCharsets/UTF_8) :key-fn keyword) (catch Exception _ nil))
                    u (:usage j)
                    a (wire/answer (:shape r) j)]
                ;; a reply we can read holds a text (an empty one too) or a call
                (if (or (seq (:calls a)) (some #(= "text" (:type %)) (:content j)) (string? (get-in j [:choices 0 :message :content])))
                  (assoc a :ms ms :model (some-> (or (:model j) (:model r)) str)
                         :tokens-in (or (:input_tokens u) (:prompt_tokens u) 0)
                         :tokens-out (or (:output_tokens u) (:completion_tokens u) 0))
                  {:error "llm-unreadable" :status 200})))))))))))

(defn- llm-models!
  "POST api/llm/models → {models: [{provider model name?}]}: what a sitting
   may be put on — names only, never a url or a key."
  [^HttpExchange ex]
  (if (not= "POST" (.getRequestMethod ex))
    (send-text! ex 405 "POST for the models")
    (send-json! ex 200 (json/write-str {:models (llm-catalogue (config/get-in-config [:llm]))}))))

(defn- llm-usage! [^HttpExchange ex]
  (if (not= "POST" (.getRequestMethod ex))
    (send-text! ex 405 "POST for today's usage")
    (try (send-json! ex 200 (json/write-str (llm-cap/usage (llm-db))))
         (catch Exception _ (send-json! ex 503 (json/write-str {:error "llm-cap-unreadable"}))))))

;; --- embeddings: the gateway's model, else the local one ---------------------------

(defn- embed! [^HttpExchange ex]
  (let [cfg @config/current]
    (cond
      (not= "POST" (.getRequestMethod ex)) (send-text! ex 405 "Method not allowed")
      ;; the same test as `embedder/model`: a url without a model is the local
      ;; model, or browser and server vectors would come from different models
      ;; the gateway's: through the embedder, so inside ITS daily cap ([:llm :embed-daily-tokens])
      ;; and under the configured model, whoever asks and whatever model they name
      (embedder/gateway-model cfg)
      (let [body (read-bytes ex)
            input (when (bytes? body) (try (get (json/read-str (String. ^bytes body StandardCharsets/UTF_8)) "input") (catch Exception _ nil)))
            texts (if (string? input) [input] input)]
        (cond
          (= ::too-big body) (send-text! ex 413 (str "at most " (config/get-in-config [:server :max-request-mb]) " MB per request (unzipped)"))
          (not (and (sequential? texts) (seq texts) (every? string? texts))) (send-text! ex 400 "input: a text, or a list of texts")
          :else (if-let [vs (embedder/embed! (llm-db) (vec texts))]
                  (send-json! ex 200 (json/write-str {:object "list" :model (embedder/gateway-model cfg)
                                                      :data (map-indexed (fn [i v] {:object "embedding" :index i :embedding v}) vs)}))
                  (send-json! ex 429 (json/write-str {:error "embed-daily-cap"})))))
      (embed/available? cfg)
      ;; the local model costs no tokens, so no cap holds it: bound each call
      ;; (the browser sends 50 texts at a time; the tokenizer truncates each)
      (let [bytes (.readNBytes (.getRequestBody ex) (inc embed/max-body))
            req (when (<= (alength bytes) embed/max-body) (embed/read-request (java.io.ByteArrayInputStream. bytes)))
            input (get req "input")]
        (cond
          (nil? req) (send-text! ex 413 "at most 1 MB per call")
          (and (sequential? input) (> (count input) embed/max-texts)) (send-text! ex 413 (str "at most " embed/max-texts " texts per call"))
          :else (send! ex 200 "application/json" (embed/write-response (embed/openai-response req)))))
      :else (send-text! ex 404 "no embedding model: set llm.embed-url or run `make model`"))))

;; --- query strings ---------------------------------------------------------------------


;; --- graphs kept by the server (loretile.server.graphs) -----------------------------

(defn- send-edn! [ex status data]
  (send! ex status "application/edn; charset=utf-8" (.getBytes ^String (pr-str data) StandardCharsets/UTF_8)))

(defn- send-json! [ex status ^String text]
  (send! ex status "application/json; charset=utf-8" (.getBytes text StandardCharsets/UTF_8)))

(defn- structure! [^HttpExchange ex gid]
  (let [[head text] (graphs/structure gid)
        etag (str "\"" head "\"")
        h (.getResponseHeaders ex)]
    (.set h "ETag" etag)
    (.set h "Cache-Control" "no-cache")
    (if (= etag (.getFirst (.getRequestHeaders ex) "If-None-Match"))
      (send! ex 304 nil (byte-array 0))
      (send-json! ex 200 text))))

(defn- limited
  "`in`, refusing to give more than `max` bytes: past it a read throws
   (ex-data ::too-big) — counted after gunzip, so a small zip of a huge body
   is cut too."
  ^InputStream [^InputStream in max]
  (let [n (long-array 1)
        count! (fn [k] (when (pos? k)
                         (aset n 0 (+ (aget n 0) (long k)))
                         (when (> (aget n 0) max) (throw (ex-info "request too big" {::too-big true}))))
                 k)]
    (proxy [FilterInputStream] [in]
      (read
        ([] (let [b (.read in)] (when (>= b 0) (count! 1)) b))
        ([b] (count! (.read in ^bytes b 0 (alength ^bytes b))))
        ([b off len] (count! (.read in ^bytes b (int off) (int len))))))))

(defn- max-request [] (* 1024 1024 (config/get-in-config [:server :max-request-mb])))

(defn- body-in
  "Request `ex`'s body as a stream: gunzipped when it says Content-Encoding:
   gzip, refusing more than `max` bytes after that (`limited`)."
  ^InputStream [^HttpExchange ex max]
  (let [gz? (some-> (.getFirst (.getRequestHeaders ex) "Content-Encoding") str/lower-case (str/includes? "gzip"))]
    (limited (cond-> (.getRequestBody ex) gz? (GZIPInputStream. 65536)) max)))

(defn- read-body
  "A POST's body as data, PARSED AS IT ARRIVES (never held whole first):
   gunzipped when it says Content-Encoding: gzip, cut at `max` bytes after
   that ([:server :max-request-mb] by default), EDN when it says
   application/edn (the browser's — events need keywords), JSON otherwise
   (keys keywordized). → the data, ::too-big, or ::bad."
  ([ex] (read-body ex (max-request)))
  ([^HttpExchange ex max]
   (let [edn? (some-> (.getFirst (.getRequestHeaders ex) "Content-Type") (str/includes? "edn"))]
     (try (let [r (InputStreamReader. (body-in ex max) StandardCharsets/UTF_8)]
            (if edn? (edn/read {:eof ::bad} (PushbackReader. r)) (json/read r :key-fn keyword)))
          (catch Exception e (if (::too-big (ex-data e)) ::too-big ::bad))))))

(defn- read-bytes
  "A POST's body as BYTES (what /api/llm forwards): gunzipped and cut as
   `read-body` cuts it → the bytes, or ::too-big."
  [^HttpExchange ex]
  (try (.readAllBytes (body-in ex (max-request)))
       (catch Exception e (if (::too-big (ex-data e)) ::too-big (throw e)))))

(def ^:private graph-ops #{"events" "append" "delete" "copy" "create-pinned" "rows" "window" "report" "view" "search" "structure" "node" "changesets" "galaxies" "galaxy"
                             "expand" "path" "select" "find" "cycles" "scene" "views" "view-save" "view-delete" "query" "filter" "filters" "filter-check" "filter-save" "filter-delete" "watches" "compare" "result" "check-change" "tools" "review" "conversations" "publish" "versions" "version" "include" "synced" "addon-problems" "addon-actions" "wizard" "vault" "access" "grant"
                             "release-approve" "release-reject" "release-check" "release-export" "release-import"})

(defn step-of
  "A one-step graph op's body as its step: the graph and who asks (`as-person`
   adds :author, which no step takes — signed in, a query was refused for it)
   dropped."
  [op b]
  (-> b (dissoc :graph :author) (assoc :step op)))

(defn- scene!
  "A recipe (wiki/Views.md, loretile.server.scenes) replayed on graph `gid`:
   the scene's rows as JSON, or 400 naming what is wrong with a step."
  [ex gid recipe]
  (let [[r problems] (scenes/checked recipe)]
    (if problems
      (send-json! ex 400 (typing/json-str {:error "a recipe is a list of steps (wiki/Views.md)" :problems problems}))
      (send-json! ex 200 (scenes/scene-json gid (scenes/replay gid r))))))

(defn- auto-approved!
  "With no sign-in mode on there is no second person: a release just
   published (`status` 200, a data graph's — no :urn) is approved at once,
   marked auto (Flow runs none such, wiki/Flow.md § 3)."
  [gid status body]
  (when (and (= 200 status) (nil? (:urn body)) (not (access/on?)))
    (versions/approved! gid (:version body) nil {"auto" true})))

(defn- taken-in
  "Events posted to graph `gid`, each with when this server took it in
   (:ev/recorded, wiki/Data-Model.md § Bitemporal) by ITS OWN clock, never the
   sender's: one edit dated 2099 stopped every later Compare at itself. Into
   a graph not here yet — an import — a history keeps the times it has, but
   none later than now. Stamped here, not in graphs/append!: a copy's later
   batches and the seeds pass there with their own history."
  [gid events]
  (let [now (System/currentTimeMillis) here? (graphs/exists? gid)
        late? (fn [e] (let [t (or (:ev/recorded e) (:ev/ts e))] (and (number? t) (> t now))))]
    (mapv #(if (and (map? %) (or here? (late? %))) (assoc % :ev/recorded now) %) events)))

(defn- graph-api!
  "POST /api/graph/<op> — the browser's graph endpoints. The body names the
   graph ({:graph urn …}, EDN or JSON) and every other argument: no id is
   ever in a URL (Denis 2026-11-30). A deleted graph answers 410 to all but
   delete."
  [^HttpExchange ex op]
  (let [b (as-person (when (= "POST" (.getRequestMethod ex)) (read-body ex)))
        ;; a bundle in its one form, here, for all who read it: symbols for keys passed the check of who may
        b (cond-> b (and (= "release-import" op) (map? b) (:bundle b)) (update :bundle versions/canonical))
        ;; one version is named by its versioned URN: the graph is its base — the graph
        ;; READ, so the one the access check judges (a :graph beside it must agree)
        urn-g (when (and (= "version" op) (map? b) (some? (:urn b))) (schema/urn-base (str (:urn b))))
        gid (when (map? b) (or urn-g (:graph b)
                               ;; an import names its graph, else the bundle's own
                               (when (= "release-import" op) (get-in b [:bundle "source" "graph"]))))
        n (fn [k] (let [v (get b k)] (cond (integer? v) v (string? v) (parse-long v))))
        ;; who asks: the person, else the named client of a client graph op
        who (or *person* (when *client* {:client *client*}))
        filter-right #(access/filter-right who %)
        ;; why not, asked ONCE: the person's role on this graph (its grants, loretile.server.access:
        ;; none → 404, too low → 403), then their own roles (LORETILE_ROLES). A second ask can answer
        ;; otherwise — a request beside this one made the graph
        refused (delay (or (access/refusal gid who op b) (role-refusal *person* op b)))
        ;; an append's event signed as someone else, of those the graph does not hold yet (a
        ;; resend's are known). An import (`:create`) replays its history with its own actors —
        ;; its maker answers for it (versions/approve!) — but only where it MAKES the graph: on
        ;; one that exists it was a way to sign as anyone (a known id beside the forged event)
        foreign (delay (when (and *person* (not (and (:create b) (not (graphs/exists? gid)))))
                         (foreign-write *person* (graphs/unheld gid (:events b)))))]
    ;; a graph it may make, there being none: made meanwhile by someone else, it is no graph to them
    (binding [graphs/*making* (when-let [g (when (graphs/configured?) (cond (access/creating op) gid (= "copy" op) (:to b)))]
                                (access/making who g))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (graph-ops op)) (send-text! ex 404 "Not found")
      (not= "POST" (.getRequestMethod ex)) (do (.set (.getResponseHeaders ex) "Allow" "POST")
                                               (send-text! ex 405 "POST a body naming the graph: {:graph urn …}"))
      (= ::too-big b) (send-text! ex 413 (str "at most " (config/get-in-config [:server :max-request-mb]) " MB per request (unzipped)"))
      (or (= ::bad b) (not (map? b))) (send-text! ex 400 "the body is a map, in EDN or JSON, naming the graph")
      (not (schema/graph-id? gid)) (send-text! ex 400 ":graph names the graph by its URN: urn:<namespace>:<name>[:<name>…]")
      (and urn-g (some? (:graph b)) (not= urn-g (str (:graph b)))) (send-text! ex 400 ":urn names a version of another graph than :graph")
      @refused (let [[st text] @refused] (send-edn! ex st {:error text}))
      (and (#{"access" "grant"} op) (not (access/on?))) (send-text! ex 404 "per-graph access needs a sign-in mode ([:auth …])")
      ;; a session graph is read here, written only by its run (loretile.server.sessions)
      (and (schema/session-id? gid) (not (#{"events" "rows" "structure" "node" "search" "report"} op)))
      (send-edn! ex 403 {:error "a session graph is written by its run alone: POST /api/session"})
      ;; nor read here with sign-in off: nobody says who asks, and it is its starter's (POST /api/session knows the browser)
      (and (schema/session-id? gid) (not (access/on?))) (send-edn! ex 404 {:error (str "no graph " gid)})
      ;; a deleted graph stays deleted: no edit brings it back, no read finds it
      (graphs/deleted? gid) (if (= "delete" op)
                              ;; said again: what a stop cut short is finished now
                              (do (graphs/forget-deleted! gid)
                                  (access/dropped! gid (:id *person*))
                                  (send-edn! ex 200 {:deleted gid}))
                              (send-edn! ex 410 {:error (str "graph " gid " was deleted")}))
      :else
      ;; a graph this request makes is its maker's — person or client — stored with its grant;
      ;; what it writes puts no graph on an ontology they may not view (graphs/append!)
      (binding [graphs/*on-create* (access/on-create who)
                graphs/*views?* (access/views? who)]
      (case op
        "events" (if (= "json" (:format b))
                   (send-json! ex 200 (graphs/events-after-json gid (n :after)))
                   (send-edn! ex 200 (graphs/events-after gid (n :after) (n :since))))
        "append" (cond
                   (not (sequential? (:events b)))
                   (send-text! ex 400 "append takes {:graph urn :events [...] :after n [:create true] [:deadline ms]}")
                   ;; read after the browser gave up on it (this process was frozen):
                   ;; the browser has taken those edits back, so they are not stored
                   (some-> (n :deadline) (< (System/currentTimeMillis)))
                   (send-edn! ex 408 {:error "the request came after its deadline: the browser took these edits back"})
                   ;; signed in by the proxy: every new edit is the person's own, under their true name
                   @foreign
                   (send-edn! ex 403 {:error (str "an edit is signed as someone else than " (:name *person*))
                                      :event (:ev/id @foreign)})
                   :else
                   ;; a graph made by this append: its maker owns it (graphs/*on-create*, bound below)
                   (let [r (graphs/append! gid (taken-in gid (:events b)) (n :after) (n :since) (:create b))]
                     ;; stored: the new texts are embedded now, not at the next poll
                     (when (pos? (or (:stored r) 0)) (embedder/nudge!))
                     (send-edn! ex (or (:status r) (if (:error r) 422 200)) r)))
        "delete" (let [r (graphs/delete! gid)]
                   (when (:deleted r) (access/dropped! gid (:id *person*)))
                   (send-edn! ex (or (:status r) 200) r))
        ;; per-graph access (wiki/Sign-In.md § 4): the owners' — listed, granted, revoked (role nil)
        "access" (send-edn! ex 200 {:graph gid :grants (access/grants gid)})
        "grant" (if-let [why (access/grant! gid (some-> (:principal b) str) (:role b) (or (:id *person*) (some->> *client* (str "client:"))))]
                  (send-edn! ex 400 {:error why})
                  (send-edn! ex 200 {:graph gid :grants (access/grants gid)}))
        ;; the graph as it stands into a new one (its log, judged): a demo opened is the person's copy
        "copy" (let [to (or (:to b) (str "urn:loretile:graph:" (Long/toString (System/currentTimeMillis) 36) "-" (subs (str (random-uuid)) 0 4)))
                     r (graphs/copy! gid to {:title (some-> (:title b) str) :ontology (:ontology b) :actor (actor-of b)})]
                 (when (:head r) (embedder/nudge!))
                 (send-edn! ex (or (:status r) (if (:error r) 422 200)) r))
        ;; a NEW data graph pinned to a published ontology version (E20), its nodes
        ;; from a data release's snapshot with {:from-release {:graph :version}}
        "create-pinned" (if-let [why (readers-problem b)]
                          (send-edn! ex 400 {:error why})
                          (let [[status body] (binding [graphs/*on-create* (access/on-create who (:readers b))]
                                                (versions/create-pinned! gid {:ontology (:ontology b) :title (:title b)
                                                                              :from-release (:from-release b)
                                                                              :actor (actor-of b)}))]
                            ;; its maker owns it: the person, or the client («client:flow») — graphs/*on-create*;
                            ;; with :readers only those roles view it, never "*" (in the same transaction)
                            (when (= 200 status) (embedder/nudge!))
                            (send-edn! ex status body)))
        "rows"(send-json! ex 200 (graphs/rows-json gid))
        ;; what a browser holds (wiki/Big-Graphs.md slice 3): the whole graph up to
        ;; 2 000 topics, else the window around :centre
        "window" (send-json! ex 200 (graphs/window-json gid (some-> (:centre b) str)))
        ;; the ontology page's competency questions and pitfalls for a graph held as a window
        "report" (send-edn! ex 200 (questions/report gid))
        ;; the whole picture of a big graph: its galaxies, then one galaxy up close
        "galaxies" (send-json! ex 200 (json/write-str (graphs/galaxies gid (some-> (:topic b) str))))
        "galaxy" (if-let [r (graphs/galaxy gid {:id (some-> (:id b) str) :hub (some-> (:hub b) str) :from (n :from) :limit (n :limit)})]
                   (send-json! ex 200 (json/write-str r))
                   (send-text! ex 404 "no such galaxy"))
        "view" (send-json! ex 200 (graphs/view gid (cond-> {}
                                                      (:course b) (assoc :course (:course b))
                                                      (:pin b) (assoc :pin (:pin b))
                                                      (n :valid) (assoc :valid (n :valid))
                                                      (n :recorded) (assoc :recorded (n :recorded)))))
        "search" (send-json! ex 200 (json/write-str (graphs/search gid (str (:q b)) (min 200 (max 1 (or (n :limit) 20)))
                                                                    (#{"verbatim" "semantic" "hybrid"} (some-> (:mode b) name))
                                                                    ;; a form's picker: only these types (their names, qualified)
                                                                    (when (sequential? (:kinds b)) (vec (take 50 (filter string? (:kinds b))))))))
        "structure" (structure! ex gid)
        "node" (if-let [r (graphs/node gid (str (:id b)))]
                 (send-json! ex 200 (json/write-str r))
                 (send-text! ex 404 "no such node"))
        "changesets" (send-edn! ex 200 (graphs/pending-changesets gid))
        ;; the review counter (fold/reviewed?): {topics, reviewed} off the projection
        "review" (send-json! ex 200 (json/write-str (graphs/review gid)))
        ;; scenes (wiki/Views.md): one step, or a whole recipe, → a window's rows
        ("expand" "path" "select" "find" "cycles" "filter" "query") (scene! ex gid [(step-of op b)])
        "scene" (scene! ex gid (:recipe b))
        ;; saved views: beside the graph, not in its events
        "views" (send-json! ex 200 (json/write-str (scenes/views gid (:owner b))))
        "view-save" (let [[status body] (scenes/save! gid (cond-> (:view b) (and (map? (:view b)) (:owner b)) (update :owner #(or % (:owner b)))))]
                      (send-json! ex status (typing/json-str body)))
        "view-delete" (let [[status body] (scenes/delete! gid (:id b))] (send-json! ex status (json/write-str body)))
        ;; saved filters: under the graph's ontology, verified against it before stored
        "filters" (send-json! ex 200 (json/write-str (scenes/filters gid filter-right) :escape-unicode false))
        "filter-check" (send-json! ex 200 (json/write-str (scenes/check-filter gid (:text b)) :escape-unicode false))
        "filter-save" (let [[status body] (scenes/save-filter! gid (cond-> (:filter b) (and (map? (:filter b)) (:owner b)) (update :owner #(or % (:owner b)))) filter-right)]
                        (send-json! ex status (json/write-str body :escape-unicode false)))
        "filter-delete" (let [[status body] (scenes/delete-filter! gid (:id b) filter-right)] (send-json! ex status (json/write-str body)))
        ;; watches: a person told in a conversation when a view's or a question's nodes change
        ;; a view's COMPLETE result (an action on it), and a change judged without writing it
        "result" (let [[r problems] (scenes/checked (:recipe b))]
                   (send-edn! ex 200 (if problems {:problems [(pr-str problems)]} (scenes/result gid r (min scenes/act-cap (or (:cap b) scenes/act-cap))))))
        "check-change" (send-edn! ex 200 (scenes/check-change gid (:ops b) (:actor b)))
        ;; a query or filter now against the graph as recorded on a date
        "compare" (let [r (scenes/compare-at gid b)] (send-json! ex (if (:problems r) 400 200) (json/write-str r :escape-unicode false)))
        "watches" (let [[status body] (watches/api gid b)] (send-json! ex status (json/write-str body :escape-unicode false)))
        ;; published versions: beside the graph, not in its events
        "publish" (let [[status body] (versions/publish! gid {:version (:version b) :note (:note b)
                                                               :who (actor-name b)})]
                    (auto-approved! gid status body)
                    (send-edn! ex status body))
        ;; maker-checker (E11): a release approved by an editor who changed nothing in it, or rejected
        "release-approve" (let [[st body] (versions/approve! gid (:version b) {:who *person* :note (some-> (:note b) str) :maker access/maker})] (send-edn! ex st body))
        "release-reject" (let [[st body] (versions/reject! gid (:version b) {:who (or *person* (when-not (access/on?) (:author b))) :reason (some-> (:reason b) str)})] (send-edn! ex st body))
        ;; a named client's check on a release (Flow's test run): a required one gates its approval
        "release-check" (let [[st body] (versions/check! gid (:version b) {:client *client* :check (:check b) :status (:status b)
                                                                           :summary (:summary b) :url (:url b)})]
                          (send-edn! ex st body))
        ;; environments: a release as a bundle, and a bundle into a graph here (its own approval again)
        "release-export" (let [[st body] (versions/export gid (:version b))]
                           (if (= 200 st) (send-json! ex 200 (json/write-str body :escape-unicode false :escape-slash false)) (send-edn! ex st body)))
        ;; `:preview`: what it would replace, nothing written
        "release-import" (let [[st body] (versions/import! gid (:bundle b) {:actor (actor-of b) :who (actor-name b) :preview (:preview b) :base (:base b)})]
                           (when (and (= 200 st) (not (:preview b)))
                             (embedder/nudge!)
                             (auto-approved! gid st body))
                           (send-edn! ex st body))
        "versions" (send-edn! ex 200 (versions/versions gid))
        ;; an ontology includes published versions of others (wiki/Ontology-Includes.md § 2.4)
        "include" (let [[status body] (includes/include! gid {:includes (:includes b) :remove (:remove b) :preview (:preview b)
                                                              :actor (actor-of b) :visible? (visible-to who)})]
                    (send-edn! ex status body))
        ;; the add-ons' problems on the graph (E13), shown with its gaps, kept per head
        "addon-problems" (send-json! ex 200 (json/write-str {:problems (addons/problems gid (graphs/head gid) (some-> (:node b) str) (some-> (:locale b) name))} :escape-unicode false))
        ;; the add-ons' actions on a node (E2) that apply for the signed-in person
        "addon-actions" (send-edn! ex 200 (cond-> {:actions (addons/actions gid (str (:node b)) *person* (some-> (:locale b) name))}
                                             (addons/unknown?) (assoc :again-ms addons/unknown-ms)))
        ;; a wizard's pages for a form's values: its show-ifs run by the one backend over a row of them
        "wizard" (send-edn! ex 200 (scenes/wizard-hidden gid (some-> (:type b) str not-empty) (:values b)))
        ;; personal values (E14): read for a viewer, found by an exact value, erased
        "vault" (let [[status body] (graphs/vault-api gid b *person*)] (send-json! ex status (json/write-str body :escape-unicode false)))
        ;; a data graph as the server's ontology sync leaves it: the syncs queued so far run — a copy that
        ;; is behind queues its own —, its refusal, or that a copy cut off from its ontology is given no newer one
        "synced" (do (graphs/catch-up! gid)
                     (graphs/sync-settled! 15000)
                     (send-edn! ex 200 {:graph gid :refused (if (graphs/cut-off? gid) {:error :cut-off} (graphs/sync-refusal gid))}))
        "version" (if-let [v (versions/version (if (:urn b) {:urn (str (:urn b))} {:graph gid :version (:version b)}))]
                    (send-json! ex 200 (json/write-str v :escape-unicode false))
                    (send-text! ex 404 "no such version"))
        ;; conversations: beside the graph, not in its events
        "conversations" (let [[status body] (conversations/api gid b (visible-to who) (mention-directory gid b))] (send-json! ex status (typing/json-str body :escape-unicode false)))
        ;; the in-app assistant's graph reads: MCP's read tools, the same run as
        ;; tools/call (loretile.server.mcp) — no name lists them; never a write
        "tools" (if (nil? (:name b))
                  (send-json! ex 200 (json/write-str (mcp/read-tools)))
                  (if-let [[text] (binding [mcp/*who* *person*] (mcp/run-read-tool gid (str (:name b)) (:args b)))]
                    (send-text! ex 200 text)
                    (send-text! ex 404 (str (:name b) " is not a read tool"))))))))))

(defn- saved-view-api!
  "POST /api/saved-view — {:id …} → one saved view {id graph title prompt
   recipe owner pinned created changed} — a shared link (#/v/<id>) names only
   the view."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:id …}")
      :else (if-let [v (when-let [v (scenes/saved-view (:id b))]
                         ;; signed in: a view of a graph they may not view is no view
                         (when (or (not (access/on?)) (access/role (:graph v) *person*)) v))]
              (send-json! ex 200 (json/write-str v))
              (send-text! ex 404 "no such view")))))

(defn- asker
  "Person `p` as loretile.server.waiting asks what waits for them: every right
   as the door that decides it judges it."
  [p]
  (let [may? (fn [op b] (nil? (role-refusal *person* op b)))]
    {:person p :on? (access/on?) :visible? (visible-to p) :maker access/maker
     :approves? #(and (may? "release-approve" {}) (nil? (access/refusal % p "release-approve" {})))
     :answers? (may? "conversations" {:op "post"})}))

(defn- waiting-api!
  "POST /api/waiting {} — «Waiting for me» (loretile.server.waiting/listed);
   {:count true} — how many alone (`counted`), every open page's poll: a request
   of its own, never part of the conversations' stamp — a long graph write
   holds the releases' connection, and messages would wait with it. Signed in,
   the person is who signed in; with sign-in off, who the body's `author` says
   (as the tasks)."
  [^HttpExchange ex]
  (let [b (as-person (when (= "POST" (.getRequestMethod ex)) (read-body ex)))
        p (or *person* (when (map? b) (:author b)))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:count?}")
      (conversations/author-problem p) (send-json! ex 400 (json/write-str {:error (conversations/author-problem p)}))
      :else (send-json! ex 200 (typing/json-str ((if (:count b) waiting/counted waiting/listed) (asker p)) :escape-unicode false)))))

(defn- conversations-api!
  "POST /api/conversations — {:mine? :mentioned? :status? :q?} → the
   conversations of EVERY graph (`conversations/listed`): a person's own list
   — those they wrote in, those they are mentioned in."
  [^HttpExchange ex]
  (let [b (as-person (when (= "POST" (.getRequestMethod ex)) (read-body ex)))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:mine? :mentioned? :status? :q?}")
      ;; a browser's poll: has anything changed since? (one cheap row)
      (:stamp b) (send-json! ex 200 (json/write-str {:stamp (conversations/stamp (visible-to *person*))}))
      ;; signed in: only the graphs they may view — the limit and the counts too
      :else (send-json! ex 200 (typing/json-str (conversations/listed (cond-> (assoc (select-keys b [:status :mine :mentioned :q :node-ids :limit])
                                                                                     :visible? (visible-to *person*))
                                                                       (:query b) (assoc :q (:query b))))
                                                :escape-unicode false)))))

(defn- changeset-api!
  "POST /api/changeset — {:id …} (EDN or JSON) → one changeset {:id :graph :title :source :text}."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:id …}")
      :else (if-let [c (when-let [c (graphs/changeset (str (:id b)))]
                         (when (or (not (access/on?)) (access/role (:graph c) *person*)) c))]
              (send-edn! ex 200 c)
              (send-text! ex 404 "no such changeset")))))

(defn- bearer?
  "Does the request carry `token` as its Bearer (compared in constant time)?"
  [^HttpExchange ex ^String token]
  (let [given (some-> (.getFirst (.getRequestHeaders ex) "Authorization") (str/replace #"^Bearer\s+" ""))]
    (boolean (and given (java.security.MessageDigest/isEqual (.getBytes token StandardCharsets/UTF_8)
                                                             (.getBytes ^String given StandardCharsets/UTF_8))))))

(defn- open-to-all?
  "Is `section` (:api, :mcp, :changesets) open without a token: [section :open] true, or
   unset with no token configured (the default)? Never while a sign-in mode is on
   (wiki/Sign-In.md § 3): then only a named client gets in."
  [section]
  (let [{:keys [token clients open]} (config/get-in-config [section])]
    (and (not (signing-in?))
         (if (some? open) (true? open) (not (or (seq token) (seq clients)))))))

(defn- shared-token
  "`section`'s single shared token — ignored while a sign-in mode is on."
  [section]
  (when-not (signing-in?) (not-empty (config/get-in-config [section :token]))))

(defn- client
  "Who the request's Bearer token names in config `section` (:api, :mcp, :changesets): a
   name of its [section :clients] map (one token per system or agent — its
   writes are recorded under that name; removing the entry revokes it, the
   config is re-read every few seconds), or `fallback` for the section's
   single [section :token]; nil when none matches. Compared in constant time.
   OPEN (Denis 2026-12-02: «Without token should be default»): with no token
   configured — or [section :open] true — a request bearing none, or one no
   entry knows, is `fallback`; a client's token still names it. A token
   configured closes the section; [section :open] false closes it always
   (absent with no token, as before). With a sign-in mode on, the shared
   token and :open are ignored: a named client or nobody."
  [^HttpExchange ex section fallback]
  (let [{:keys [clients]} (config/get-in-config [section])
        token (shared-token section)]
    (or (some (fn [[n tk]] (when (and (string? tk) (seq tk) (bearer? ex tk)) n))
              (concat (for [[n tk] clients] [(name n) tk])
                      (when token [[fallback token]])))
        (when (open-to-all? section) fallback))))

(defn- open? "Is `section` on: a token configured, or open to anyone?" [section]
  (boolean (or (open-to-all? section) (shared-token section) (seq (config/get-in-config [section :clients])))))

(defn ignored-keys
  "The shared tokens and :open settings a sign-in mode makes the server ignore
   (logged at start): only named clients get in."
  []
  (when (signing-in?)
    (vec (for [section [:api :mcp :changesets] k [:token :open]
               :let [v (config/get-in-config [section k])]
               :when (if (string? v) (seq v) (some? v))]
           [section k]))))

(defn- client-api!
  "The endpoints other systems use — POST, a JSON body naming everything
   (the graph too: no id in a URL, so a queue message is a whole request),
   JSON back; the server's [:api :token] as a Bearer once one is set — open
   to anyone before (`open-to-all?`).
   `f`: the parsed body → [status body] (body nil: none, a 304)."
  [^HttpExchange ex f]
  (let [actor (client ex :api "api")
        out (fn [status body] (if (nil? body) (send! ex status nil (byte-array 0)) (send-json! ex status (typing/json-str body))))]
    (cond
      (or (not (open? :api)) (not (graphs/configured?))) (send-text! ex 404 "Not found")
      (nil? actor)
      (do (.set (.getResponseHeaders ex) "WWW-Authenticate" "Bearer") (out 401 {:error "the server's token is needed: Authorization: Bearer …"}))
      (not= "POST" (.getRequestMethod ex))
      (do (.set (.getResponseHeaders ex) "Allow" "POST") (out 405 {:error "POST a JSON body"}))
      :else
      (let [p (read-body ex)]
        (cond
          (= ::too-big p) (out 413 {:error (str "at most " (config/get-in-config [:server :max-request-mb]) " MB per request (unzipped): send it in parts")})
          (= ::bad p) (out 400 {:error "the body is not JSON (gzip it with Content-Encoding: gzip, if you like)"})
          :else (apply out (f actor p)))))))

(defn- client-refusal
  "Why client `actor` may not reach the graphs body `p` names (:graph, and
   :ontology for a schema or a validation) with role `need` — [status body], or
   nil (no sign-in mode on: none). A graph not there yet passes when `make?`
   (a patch's create, under graphs/*making*): the client will own it. A SESSION
   graph is its starter's alone, no client's: 404, with sign-in off too."
  [actor p need & [make?]]
  (let [who {:client actor}
        gs (filter schema/graph-id? (keep #(some-> (get p %) str schema/urn-base) [:graph :ontology]))]
    (if-let [g (some #(when (schema/session-id? %) %) gs)]
      [404 {:error (str "no graph " g)}]
      (when (access/on?)
        (some (fn [g] (let [new? (and make? (= g (:graph p)) (not (graphs/exists? g)))   ; before the role, as access/refusal
                            r (access/role g who)]
                        (cond (and (nil? r) new?) nil
                              (nil? r) [404 {:error (str "no graph " g)}]
                              (not (access/at-least? r need)) [403 {:error (str "client " actor " is " (name r) " on " g ": this needs " (name need))}])))
              gs)))))

(defn- patch-api!
  "POST /api/patch — {graph, id, nodes, edges, remove, …} → one change event
   (loretile.server.patch). Signed in: editor on the graph, or a new one the
   client then owns."
  [ex]
  (client-api! ex (fn [actor p]
                    ;; a new graph: the client owns it, in the write's own transaction
                    (binding [graphs/*making* (access/making {:client actor} (:graph p))
                              graphs/*on-create* (access/on-create {:client actor})
                              graphs/*views?* (access/views? {:client actor})]
                      (or (client-refusal actor p :editor true)
                          (let [[_ body :as r] (patch/apply! p actor)]
                            (when (:stored body) (embedder/nudge!))
                            r))))))

(defn- schema-api!
  "POST /api/schema — {graph | ontology, type?, version?} → the ontology as
   ONE JSON Schema document (draft 2020-12; loretile.server.patch/schema):
   a patch document {nodes, edges} — each node by its type, each edge by its
   relation, the domain and range of ends named {type, key} — every type's
   properties as a new node meets them (`types`) and every relation's
   (`relations`, link rules as x-rules); `type`: that type's alone. Versioned:
   `x-version` (in `$id` urn:loretile:schema:<version>) changes exactly when
   the schema does; the answer's ETag is it. A client holding it sends
   `version` → {unchanged: true, version}, or If-None-Match → 304."
  [^HttpExchange ex]
  (client-api! ex (fn [actor p]
                    (let [[status body :as r] (or (client-refusal actor p :viewer) (patch/schema p))
                          etag (str "\"" (or (get body "x-version") (:version body)) "\"")
                          h (.getResponseHeaders ex)]
                      (if-not (= 200 status)
                        r
                        (do (.set h "ETag" etag)
                            (.set h "Cache-Control" "no-cache")
                            (if (= etag (.getFirst (.getRequestHeaders ex) "If-None-Match")) [304 nil] r)))))))

(defn- validate-api!
  "POST /api/validate — {graph | ontology} and {nodes, edges}, {type, object}
   or {type, objects} → {ok, items: [{ref, id?, ok, problems: [{field?, rule,
   value?, message}]}], gaps?}: every problem a write of it would meet, judged
   by the write check itself (loretile.patch/validate); nothing is stored.
   The same door as /api/patch."
  [ex]
  (client-api! ex (fn [actor p] (or (client-refusal actor p :viewer) (patch/validate p)))))

(defn- cards-api!
  "POST /api/cards {op id on-behalf-of? via? external-id? …} — task cards a
   NAMED CLIENT posts and a person decides (loretile.server.cards,
   wiki/Cards.md): the door of /api/patch (its [:api :clients] tokens; open
   while no token is set and no sign-in is on). Roles are checked at a
   claim only while a sign-in mode is on."
  [ex]
  (client-api! ex (fn [actor p]
                    ;; signed in: the client needs editor on the card's graph to start, post, decide or
                    ;; withdraw, viewer to read a card; a person deciding needs at least viewer there too
                    (let [g (cards/graph-of p)
                          op (some-> (:op p) name)
                          need (if (= "get" op) :viewer :editor)
                          person (some-> (:on-behalf-of p) str)
                          [st _ :as no] (when g (client-refusal actor {:graph g} need))]
                      (or ;; no role on the graph of the card or conversation named: as for an id never
                          ;; used, whatever else the request holds — naming its graph would say where it is
                          (when (and (access/on?) (or (nil? g) (= 404 st)))
                            (cond (#{"post" "resolve"} op) [404 {:error (str "no conversation " (:conversation p))}]
                                  (#{"decide" "withdraw" "get"} op) [404 {:error (str "no card " (:card p))}]))
                          no
                          (when (and g person (access/on?) (not (access/role g {:id person :roles (people/roles-of person)})))
                            [404 {:error (str "no graph " g)}])
                          (cards/api actor p (signing-in?)))))))

(defn- tasks-api!
  "POST /api/tasks {op inbox|stamp|decide …} — the person's task cards
   (loretile.server.cards/tasks-api): signed in, the person is who signed
   in; with sign-in off, who the body's `author` says (as conversations)."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))
        p (if *person* (select-keys *person* [:id :name :roles]) (when (map? b) (:author b)))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:op inbox|stamp|decide …}")
      (conversations/author-problem p) (send-json! ex 400 (json/write-str {:error (conversations/author-problem p)}))
      ;; per-graph roles: a card on a graph the person may not view is not theirs to decide
      (and (access/on?) (= "decide" (some-> (:op b) name))
           (let [g (cards/graph-of {:card (:card b)})] (and g (not (access/role g p)))))
      (send-json! ex 404 (json/write-str {:error (str "no card " (:card b))}))
      ;; … nor in their inbox (`visible?`)
      :else (let [[status body] (cards/tasks-api p b (signing-in?) (visible-to p))
                  ;; Flow installed: a case's card names its case and the outcomes that end it
                  body (if (and (processes/installed) (vector? (:tasks body))) (update body :tasks processes/with-cases p) body)]
              (send-json! ex status (typing/json-str body :escape-unicode false))))))

(defn- processes-api!
  "POST /api/processes {op list|process|step|case …} (loretile.server.processes)
   — the Flow add-on's views, read off the graphs as the person: signed in,
   who signed in; with sign-in off, anyone. 404 while no Flow add-on is
   installed. EDN both ways."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:op list|process|step|case …}")
      ;; sign-in off: who the body's `author` says (as the tasks) — whose cards a case page may decide
      :else (let [[status body] (processes/api (or (some-> *person* (select-keys [:id :name :roles]))
                                                   (when-not (signing-in?) (when (map? (:author b)) (select-keys (:author b) [:id :name]))))
                                               b)]
              (send-edn! ex status body)))))

(defn- home-api!
  "POST /api/home {op …} (loretile.server.home) — the person's Home of tiles:
   signed in, the person is who signed in; with sign-in off, who the body's
   `author` says (this device's author id, as conversations). A tile is
   only ever read by its owner; it runs as them — each graph it names
   through `access/role`, the one check — and watching one is the watches
   op's right on its graph (`access/refusal`, `role-refusal`). EDN both ways."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))
        p (if *person* (select-keys *person* [:id :name :roles]) (when (map? b) (:author b)))
        may-watch (fn [gid] (when-let [[st text] (or (access/refusal gid p "watches" {:op "watch"}) (role-refusal *person* "watches" {:op "watch"}))]
                              [st {:error text}]))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:op list|add|update|undo|watch|seen|remove|reorder|run|examples|vocabulary …}")
      (conversations/author-problem p) (send-edn! ex 400 {:error (conversations/author-problem p)})
      :else (let [[status body] (home/api p b (visible-to p) may-watch)] (send-edn! ex status body)))))

(defn- kpi-api!
  "POST /api/kpi {:days 7|30|90 :graph?} (loretile.server.kpi) — the core's
   KPIs over the graphs the person may view (`visible-to`: `access/role`, the
   one check; sign-in off — every graph); a graph named without a role is
   404, like one that never existed. EDN both ways."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))
        p (some-> *person* (select-keys [:id :name :roles]))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:days 7|30|90 :graph?}")
      :else (let [[status body] (kpi/api b (visible-to p))] (send-edn! ex status body)))))

(defn- drafts-api!
  "POST /api/drafts {op get|put|discard target draft?} (loretile.server.drafts)
   — the person's unfinished wizards: signed in, the person is who signed in;
   with sign-in off, who the body's `author` says (as Home). Only ever its
   owner's. EDN both ways."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))
        p (if *person* (select-keys *person* [:id]) (when (map? b) (:author b)))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (not (map? b)) (send-text! ex 400 "POST {:op get|put|discard :target …}")
      (conversations/author-problem p) (send-edn! ex 400 {:error (conversations/author-problem p)})
      :else (let [[status body] (drafts/api p b (visible-to *person*))] (send-edn! ex status body)))))

(def ^:private browser-cookie "loretile-browser")

(defn- browser-secrets
  "Request `ex`'s browser secrets (every `loretile-browser` cookie, as sent —
   an H1 browser's at Path=/api/session first, then one at Path=/api)."
  [^HttpExchange ex]
  (vec (distinct (keep (fn [part] (let [[k v] (str/split (str/trim part) #"=" 2)]
                                    (when (and (= k browser-cookie) (re-matches #"[A-Za-z0-9_-]{32,64}" (str v))) v)))
                       (str/split (str (.getFirst (.getRequestHeaders ex) "Cookie")) #";")))))

(defn- sha256-hex [^String s]
  (apply str (map #(format "%02x" %) (.digest (java.security.MessageDigest/getInstance "SHA-256") (.getBytes s StandardCharsets/UTF_8)))))

(defn- browser-who
  "Who a sessions or files request is from: signed in, the person; with
   sign-in OFF, the body's `author` AND this browser's secret (the
   `loretile-browser` cookie, made on a `mint?` request that has none) →
   [who cookies-to-set]. On the SESSIONS door (`sessions?`) the cookie moves
   to Path=/api (H1 set it at Path=/api/session, which the files door never
   sees): its value set again at /api and the /api/session copy expired; two
   secrets at once (a files upload minted one before the old reached /api) —
   the one owning a session of the author wins and the other's uploads
   become its (files/migrate-who!)."
  [^HttpExchange ex b mint? & [sessions?]]
  (if *person*
    ;; the name too: what a conversation the reading starts is signed with; the roles: what
    ;; a kept session's memory is offered by (session-memory reads only graphs they may read)
    [(select-keys *person* [:id :name :roles]) []]
    (let [had (browser-secrets ex)
          author (when (map? b) (select-keys (:author b) [:id :name]))
          secret (or (when (and sessions? (> (count had) 1) (:id author))
                       (first (filter #(sessions/browser-owns? (:id author) (sha256-hex %)) had)))
                     (first had)
                     (when mint? (.replace (str (random-uuid) (random-uuid)) "-" "")))
          set-it (str browser-cookie "=" secret "; Path=/api; HttpOnly; SameSite=Strict; Max-Age=31536000")]
      (when (:id author)
        (doseq [o had :when (not= o secret)]
          (files/migrate-who! (assoc author :browser (sha256-hex o)) (assoc author :browser (sha256-hex secret)))))
      [(when author (assoc author :browser (some-> secret sha256-hex)))
       (cond (empty? had) (if secret [set-it] [])
             sessions? [set-it (str browser-cookie "=; Path=/api/session; HttpOnly; SameSite=Strict; Max-Age=0")]
             :else [])])))

(defn- set-cookies!
  "The browser's secret cookies `cs` (browser-who): HttpOnly, the sessions and files doors only."
  [^HttpExchange ex cs]
  (doseq [c cs] (.add (.getResponseHeaders ex) "Set-Cookie" c)))

(defn- file-readable?
  "May `who` read file row `row`: they brought it (an upload nothing took
   yet), or they may read a graph or session holding it (access/role; a
   session only its starter's, from its browser with sign-in off)."
  [who row]
  (boolean (and row (or (files/brought? (:sha256 row) who)
                        (some #(cond (schema/session-id? %) (sessions/mine? % who)
                                     (access/on?) (access/role % *person*)
                                     :else (graphs/exists? %))
                              (files/holders-of (:sha256 row)))))))

(defn- with-files
  "A session start's `documents` with their files resolved: a `text-key`'s
   text read from the store, a `file`'s reference the store's row — each
   only when `who` may read it → the documents, nil (one they may not), or
   {:refusal why} (a text-key that is no text file or too large)."
  [who documents]
  (if-not (sequential? documents)
    documents
    (reduce (fn [acc d]
              (let [t (when (and (map? d) (:text-key d)) (files/row-of (:text-key d)))
                    f (when (and (map? d) (:file d)) (files/row-of (get-in d [:file :key])))]
                (cond (not (map? d)) (conj acc d)
                      (and (:text-key d) (not (file-readable? who t))) (reduced nil)
                      ;; a text read whole into memory: a text file, and bounded ([:files :max-text-mb])
                      (and t (files/text-refusal t)) (reduced {:refusal (files/text-refusal t)})
                      (and (:file d) (not (file-readable? who f))) (reduced nil)
                      :else (conj acc (cond-> d
                                        t (assoc :text-key (:key t) :text (files/text-of (:key t)))
                                        f (assoc :file (select-keys f [:key :sha256 :type :size])))))))
            [] documents)))

(defn- session-api!
  "POST /api/session {op …} (loretile.server.sessions): the assistant's
   sessions on the server — estimate and start a read of documents, its
   status, stop and resume it, its candidates, its transcript, the person's
   list. Signed in, the person is who signed in; with sign-in OFF, who the
   body's `author` says (as Home) AND this browser: there are no people to
   keep apart, so a session is bound to a secret cookie made at its start —
   another browser naming the same author reads none of it. A start into a
   graph — or going on with one — needs an editor's role on it (signed in). A document may come as
   references into the file store (`text-key`, `file` — files.clj), each one
   the person may read. EDN both ways."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))
        op (when (map? b) (some-> (:op b) name))
        [p cookies] (browser-who ex b (= "start" op) true)
        ;; the graph a reading goes into, and reads: a start's, or a resumed one's — whose role may be gone since
        home (case op ("start" "estimate") (str (:graph b)) "resume" (when (sessions/mine? (:session b) p) (:home (sessions/status (:session b)))) nil)
        role (when (and home (access/on?)) (access/role home *person*))
        docs (when (and (#{"start" "estimate"} op) (map? b)) (with-files p (:documents b)))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (= ::too-big b) (send-text! ex 413 (str "at most " (config/get-in-config [:server :max-request-mb]) " MB per request (unzipped)"))
      (not (map? b)) (send-text! ex 400 "POST {:op estimate|start|status|stop|resume|offered|candidates|transcript|list …}")
      (and (nil? *person*) (conversations/author-problem (:author b))) (send-edn! ex 400 {:error (conversations/author-problem (:author b))})
      ;; a read INTO a graph the person may not view: as if it did not exist; one they only view: refused
      (and home (access/on?) (nil? role)) (send-edn! ex 404 {:error (str "no graph " home)})
      ;; a session kept for a conversation: one of a graph the person reads
      (and (= "start" op) (access/on?) (map? (:conversation b))
           (nil? (access/role (str (get-in b [:conversation :graph])) *person*)))
      (send-edn! ex 404 {:error (str "no conversation " (get-in b [:conversation :id]))})
      ;; the global «viewer» changes nothing, whatever their grants (main/role-refusal)
      (role-refusal *person* "session" b) (let [[st why] (role-refusal *person* "session" b)] (send-edn! ex st {:error why}))
      (and home (access/on?) (not (access/at-least? role :editor)))
      (send-edn! ex 403 {:error (str "a reading goes into a graph you may edit: your role on " home " is " (name role))})
      (and (#{"start" "estimate"} op) (nil? docs) (some? (:documents b))) (send-edn! ex 404 {:error "no such file"})
      (:refusal docs) (send-edn! ex 413 {:error (:refusal docs)})
      :else (let [usage (when (#{"start" "estimate"} op) (try (llm-cap/usage (llm-db)) (catch Exception _ nil)))
                  [st body] (session-memory/api p (cond-> b docs (assoc :documents docs)) usage)]
              (when (or (= 200 st) (seq (browser-secrets ex))) (set-cookies! ex cookies))
              (send-edn! ex st body)))))

(def ^:private inline-types
  "What `get` shows in the page (a player, an image, the PDF viewer); anything else downloads."
  ;; never a PDF: under the sandbox Chrome's viewer shows nothing, and without it a PDF's
  ;; scripts would run beside the app — a PDF downloads (sandboxed, nosniff), the safe one
  #{"image/png" "image/gif" "image/jpeg" "image/webp" "video/mp4" "audio/mpeg" "audio/ogg" "audio/wav"})

(defn- served-as
  "How file `row` is served, never run as part of the app: [content-type
   disposition] — html as plain text, a download unless an image, audio
   or video (a PDF downloads: the sandbox blanks Chrome's viewer)."
  [row]
  (let [t (str (:type row))]
    [(cond (= "text/html" t) "text/plain; charset=utf-8"
           (str/starts-with? t "text/") (str t "; charset=utf-8")
           :else t)
     (if (inline-types t) "inline" "attachment")]))

(defn- send-file!
  "File `row`'s bytes from stream `in` (the folder store): `served-as`, no
   sniffing, a sandbox. A small text file goes through `send!`'s bytes (gzip)."
  [^HttpExchange ex row ^InputStream in]
  (let [t (str (:type row))
        [ct disposition] (served-as row)
        h (.getResponseHeaders ex)]
    (.set h "X-Content-Type-Options" "nosniff")
    (.set h "Content-Security-Policy" "sandbox")
    (.set h "Content-Disposition" disposition)
    (if (and (str/starts-with? t "text/") (<= (or (:size row) 0) (* 8 1024 1024)))
      (send! ex 200 ct (with-open [in in] (.readAllBytes in)))
      (send! ex 200 ct in (:size row)))))

(defn- files-api!
  "POST /api/files {op …} (loretile.server.files): originals uploaded — in
   parts through the server (file://), straight to the bucket presigned
   (s3://) — start | urls | part | finish | abort, and `get {key}` — to who
   may read them: the bytes streamed (file://) or {url} a presigned GET (s3://)
   (`file-readable?`; anyone else: 404). Who: as the sessions door — signed
   in, the person; sign-in off, the body's author and this browser. EDN."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))
        op (when (map? b) (some-> (:op b) name))
        [p cookies] (browser-who ex b (= "start" op))]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (= ::too-big b) (send-text! ex 413 (str "at most " (config/get-in-config [:server :max-request-mb]) " MB per request (unzipped): a smaller part"))
      (not (map? b)) (send-text! ex 400 "POST {:op start|part|finish|abort|get …}")
      (and (nil? *person*) (conversations/author-problem (:author b))) (send-edn! ex 400 {:error (conversations/author-problem (:author b))})
      (= "get" op)
      (let [row (files/row-of (:key b))
            ok (file-readable? p row)
            ;; a bucket: a short-lived presigned GET, S3 naming the type and disposition — the
            ;; bytes never pass the server, and never come from the app's origin
            url (when ok (let [[ct d] (served-as row)] (files/download-url row ct d)))
            in (when (and ok (not url)) (files/open (files/store) (:key row)))]
        (cond url (send-edn! ex 200 {:url url})
              in (send-file! ex row in)
              :else (send-edn! ex 404 {:error (str "no file " (:key b))})))
      (role-refusal *person* "files" b) (let [[st why] (role-refusal *person* "files" b)] (send-edn! ex st {:error why}))
      (and (= "start" op) (access/on?) (not (access/edits-any? *person*)))
      (send-edn! ex 403 {:error "an uploaded file is read into a graph you may edit: you may edit none"})
      :else (let [[st body] (files/api p b)]
              (when (= 200 st) (set-cookies! ex cookies))
              (send-edn! ex st body)))))

(defn reader-locale
  "The language a request's reader reads (ru, de, en — addons/locales): the
   body's `locale`, else the Accept-Language header's first of them, else
   [:app :demos-locale], else en — what an add-on is told."
  [^HttpExchange ex b]
  (let [ok #(addons/locales (some-> % name str/lower-case))]
    (or (ok (when (map? b) (:locale b)))
        (some #(ok (first (str/split (str/trim %) #"[-_;]")))
              (str/split (str (some-> ex .getRequestHeaders (.getFirst "Accept-Language"))) #","))
        (ok (config/get-in-config [:app :demos-locale]))
        "en")))

(defn- ticket-api!
  "POST /api/ticket {client locale?} → {ticket exp}: an E18 ticket (loretile.server.
   ticket) naming the signed-in person to client `client`, signed with its
   [:clients <client> :ticket-key] — with their roles, active role and
   `locale` (`reader-locale`). Only a signed-in person gets one: with
   sign-in off nobody is verified, so there is nothing to vouch for."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))
        k (when (map? b) (:ticket-key (cards/client-settings (:client b))))]
    (cond
      (not (map? b)) (send-text! ex 400 "POST {client}")
      (nil? *person*) (send-json! ex 403 (json/write-str {:error "a ticket names a signed-in person: sign-in is off"}))
      (nil? k) (send-json! ex 404 (json/write-str {:error (str "no [:clients " (pr-str (str (:client b))) " :ticket-key] set")}))
      :else (let [t (ticket/sign k {:sub (:id *person*) :aud (str (:client b))
                                     ;; their groups (people.groups, else as this request names them): a client checks roles from it
                                     :roles (vec (or (people/roles-of (:id *person*)) (:roles *person*) []))
                                     ;; acting as one role: the client passes it on as the cards door's `acting`
                                     :acting (:acting *person*)
                                     ;; the reader's language: an add-on's action answers in it
                                     :locale (reader-locale ex b)})]
              (send-json! ex 200 (json/write-str {:ticket t :exp (:exp (ticket/verify k t {:aud (str (:client b))}))}))))))

(defn- people-api!
  "POST /api/people {op …} (wiki/Sign-In.md § 3b): the signed-in person's own
   absence and delegate, a delegate search, their channels (people/api); a
   NAMED CLIENT — its [:api :clients] Bearer (`graph-client`) and a [:clients
   <name>] entry — reads a person's channels, op channels (people/client-api:
   Flow's mail module). Absent (404) while no sign-in mode is on: then nobody
   is verified, so there is nobody to be absent or to mail."
  [^HttpExchange ex]
  (let [b (when (= "POST" (.getRequestMethod ex)) (read-body ex))
        out (fn [[st body]] (send-json! ex st (json/write-str body :escape-unicode false)))]
    (cond
      (not (and (signing-in?) (graphs/configured?))) (send-text! ex 404 "Not found")
      (not (map? b)) (send-text! ex 400 "POST {op …}")
      *person* (out (people/api (select-keys *person* [:id :name]) b))
      (nil? (cards/client-settings *client*)) (out [403 {:error (str "client " *client* " has no [:clients " (pr-str *client*) "] entry")}])
      :else (out (people/client-api b)))))

(defn- changes-api!
  "POST /api/changes — {graph, since, limit?} → what changed in the graph after
   event `since`, in the patch's shape (`patch/feed`): nodes and edges as they
   stand, what was removed, and the head to read from next — one page of at
   most `limit` (≤ 10 000) row changes, :more while the graph is past it.
   With `events: true` — {graph, events, after, types?, limit?} — E17, the
   EVENT-level feed (`patch/event-feed`): each event after batch `after`, its
   id, actor, time taken in and the nodes it touched (a type, the properties
   set), read on from :head."
  [ex]
  (client-api! ex (fn [actor {gid :graph since :since limit :limit after :after types :types :as p}]
                   (or
                    (when (schema/graph-id? gid) (client-refusal actor p :viewer))
                    (cond
                      (not (schema/graph-id? gid)) [400 {:error "\"graph\" names the graph by its URN"}]
                      ;; E17, the EVENT-level feed: each event, its id, actor and when it was taken in
                      (true? (:events p))
                      (cond (not (and (integer? after) (>= after 0))) [400 {:error "\"after\" is a batch (0: from the start; the answer's head next)"}]
                            (not (or (nil? types) (and (sequential? types) (every? string? types)))) [400 {:error "\"types\" names node types"}]
                            (not (or (nil? limit) (and (integer? limit) (pos? limit)))) [400 {:error "\"limit\" is a positive count of events"}]
                            (graphs/deleted? gid) [410 {:error (str "graph " gid " was deleted")}]
                            (not (graphs/exists? gid)) [404 {:error (str "no graph " gid)}]
                            :else [200 (patch/event-feed gid after types limit)])
                      (not (and (integer? since) (>= since 0))) [400 {:error "\"since\" is an event count (0: everything)"}]
                      (not (or (nil? limit) (and (integer? limit) (pos? limit)))) [400 {:error "\"limit\" is a positive count of changes (at most 10 000 a page)"}]
                      (graphs/deleted? gid) [410 {:error (str "graph " gid " was deleted")}]
                      (not (graphs/exists? gid)) [404 {:error (str "no graph " gid)}]
                      :else [200 (patch/feed gid since limit)])))))

;; --- routes ---------------------------------------------------------------------------

(defn- mcp!
  "POST /api/mcp — MCP for agents (loretile.server.mcp), the server's
   [:mcp :token] as a Bearer once one is set — open to anyone before."
  [^HttpExchange ex]
  (let [actor (client ex :mcp "mcp")]
    (cond
      (or (not (open? :mcp)) (not (graphs/configured?))) (send-text! ex 404 "Not found")
      (nil? actor)
      (do (.set (.getResponseHeaders ex) "WWW-Authenticate" "Bearer")
          (send-text! ex 401 "MCP needs the server's token: Authorization: Bearer …"))
      (not= "POST" (.getRequestMethod ex))
      (do (.set (.getResponseHeaders ex) "Allow" "POST")
          (send-text! ex 405 "POST JSON-RPC here; this server opens no event stream"))
      :else
      (let [msg (read-body ex mcp/max-body)]
        (if (= ::too-big msg)
          (send-text! ex 413 "at most 1 MB per request")
          (let [[status body] (binding [mcp/*actor* actor] (mcp/respond msg))]
            (if body (send-json! ex status body) (send! ex status nil (byte-array 0)))))))))

(defn- changeset-refusal
  "Why POST /api/changesets may not go on — [status text] — or nil. The
   same rule as the patch API and MCP (`open?`, `client`): open while no
   [:changesets :token] is set; a set token is then required;
   [:changesets :open] false asks for it always (off without one), true
   opens even with one."
  [^HttpExchange ex]
  (cond
    (not (open? :changesets)) [404 "changesets are off: [:changesets :open] is false and no [:changesets :token] is set"]
    (nil? (client ex :changesets "changesets")) [401 "a changeset needs the server's token: Authorization: Bearer …"]))

(defn- changesets-api!
  "wiki/Changesets.md: POST /api/changesets (markdown, the graph's id in its
   front matter; the server's [:changesets :token] as a Bearer once one is
   set — open before, `changeset-refusal`) → 201 {:id :graph :title}. One
   changeset is read with POST /api/changeset."
  [^HttpExchange ex]
  (let [method (.getRequestMethod ex)]
    (cond
      (not (graphs/configured?)) (send-text! ex 404 "graphs url is not configured")
      (= "POST" method)
      (if-let [[status why] (changeset-refusal ex)]
        (do (when (= 401 status) (.set (.getResponseHeaders ex) "WWW-Authenticate" "Bearer"))
            (send-text! ex status why))
        (let [bytes (.readNBytes (.getRequestBody ex) (inc graphs/changeset-max))
              text (String. bytes StandardCharsets/UTF_8)
              ;; signed in: the client is an editor of the graph its front matter names
              [st body] (client-refusal (client ex :changesets "changesets") (first (graphs/front-matter text)) :editor)
              r (if st {:status st :error (:error body)} (graphs/post-changeset! text))]
          (if (:error r)
            (send-edn! ex (:status r) {:error (:error r)})
            (send-edn! ex 201 r))))
      :else (send-text! ex 405 "Method not allowed"))))

(defn- from-another-site?
  "May a page of another site have made a browser send request `ex` (CSRF,
   wiki/Sign-In.md § 7)? A browser says whose page asks: Sec-Fetch-Site, which
   settles it, on https and on localhost («none»: no page at all, a program
   built on a browser); on plain http only Origin (else Referer), and a session
   cookie is a browser's alone. Then it is ours when it carries X-Loretile,
   which the app puts on every request of its own (loretile.sync/limited): no
   page of another site can, without a preflight this server never answers —
   or when its Origin is the very Host it asks, as that of a page opened
   before the app sent the header. The header counts whatever a proxy does to
   Host or adds as Authorization. With none of these it is no browser's."
  [^HttpExchange ex]
  (let [h (.getRequestHeaders ex) site (.getFirst h "Sec-Fetch-Site") origin (.getFirst h "Origin") host (.getFirst h "Host")]
    (if (and site (not= "none" site))
      (not= "same-origin" site)
      (and (nil? (.getFirst h "X-Loretile"))
           (not (#{(str "http://" host) (str "https://" host)} origin))
           (boolean (or origin (.getFirst h "Referer")
                        (and (oidc/on?) *person* (not= :bearer (:via (meta *person*))))))))))

(defn- for-another?
  "Does request `ex` come from a page served for another person than the one it
   is signed in as now? A browser has ONE session: Anna signs out in one tab
   and Boris in, and her other tab would go on reading and writing as Boris.
   The page names whom it was served for in X-Loretile (loretile.sync/limited);
   «1» — an old page, one served for nobody — and a program name nobody."
  [^HttpExchange ex]
  (let [named (str (.getFirst (.getRequestHeaders ex) "X-Loretile"))]
    (and *person* (str/starts-with? named "u-") (not= named (:id *person*)))))

(defn- auth!
  "/auth/login (GET ?return=) → the IdP; /auth/callback (GET, the IdP's answer)
   → a session cookie and back where the person was going; /auth/logout (POST)
   → the session ended, {\"to\": where next}; /auth/check (GET ?role=) — a
   proxy's forward auth for a page beside the app (the deploy's Temporal UI):
   204 when the session's person holds `role` (any person without one), 403
   when they do not, and nobody signed in → a page (Accept: text/html) to the
   login, back to the proxy's X-Forwarded-Uri; what a page asks by itself, 401."
  [^HttpExchange ex path]
  (let [q (into {} (for [kv (str/split (or (.getRawQuery (.getRequestURI ex)) "") #"&")
                         :let [[k v] (str/split kv #"=" 2)] :when (seq k)]
                     [(URLDecoder/decode k StandardCharsets/UTF_8) (URLDecoder/decode (str v) StandardCharsets/UTF_8)]))
        h (.getResponseHeaders ex)
        sent (fn [k] (.getFirst (.getRequestHeaders ex) k))
        go! (fn [url] (.set h "Location" url) (.set h "Cache-Control" "no-store") (.sendResponseHeaders ex 302 -1))
        login! (fn [return] (go! (str "/auth/login?return=" (URLEncoder/encode (str return) StandardCharsets/UTF_8))))]
    (case path
      "/auth/login" (try (let [{:keys [url set-cookie]} (oidc/login (get q "return") (sent "Cookie"))] (.add h "Set-Cookie" set-cookie) (go! url))
                         (catch Exception e
                           (log "sign-in unavailable:" (ex-message e))
                           (send-text! ex 503 "Sign-in is unavailable: the identity provider does not answer. Try again in a minute.")))
      "/auth/callback" (let [r (try (oidc/callback! q (sent "Cookie")) (catch Exception e (log "sign-in failed:" (ex-message e)) {:error "the identity provider does not answer"}))]
                         (cond
                           (:again r) (login! (:again r))
                           (:error r) (do (log "sign-in refused:" (:error r))
                                          (send-text! ex 403 (str "Not signed in: " (:error r) ".")))
                           :else
                           (do (.add h "Set-Cookie" (oidc/set-cookie (:cookie r) (:max-age r)))
                               (go! (:return r)))))
      "/auth/check" (let [role (get q "role")]
                      (cond (and *person* (or (str/blank? role) (some #{role} (:roles *person*))))
                            (do (.set h "Cache-Control" "no-store") (.sendResponseHeaders ex 204 -1))
                            *person* (send-text! ex 403 (str "Only for the role «" role "»."))
                            (str/includes? (str (sent "Accept")) "text/html") (login! (or (sent "X-Forwarded-Uri") "/"))
                            :else (send-text! ex 401 "Sign in first.")))
      "/auth/logout" (if (and (= "POST" (.getRequestMethod ex)) (not (from-another-site? ex)))
                       (let [to (oidc/logout! (sent "Cookie"))]
                         (.add h "Set-Cookie" (oidc/set-cookie "" 0))
                         (send-json! ex 200 (json/write-str {:to to})))
                       (send-text! ex 405 "POST from this site"))
      (send-text! ex 404 "Not found"))))

(def ^:private token-doors
  "Where other systems and agents come in with their own tokens, not through
   the sign-in proxy: they need no person."
  #{"/api/mcp" "/api/patch" "/api/changes" "/api/schema" "/api/validate" "/api/changesets" "/api/cards"})

(defn- graph-client
  "The named client of [:api :clients] whose token request `ex` bears, when it
   asks for a graph op of `client-graph-ops` — or /api/people (a person's
   channels, E10), or /api/llm (the AI gateway: Flow's typed AI calls, wiki/
   Flow.md § 9 — the same routes and daily cap as a person's) — else nil."
  [^HttpExchange ex path]
  (when (or (#{"/api/people" "/api/llm"} path)
            (and (str/starts-with? path "/api/graph/") (client-graph-ops (subs path (count "/api/graph/")))))
    (some (fn [[n tk]] (when (and (string? tk) (seq tk) (bearer? ex tk)) (name n)))
          (config/get-in-config [:api :clients]))))

(defn- active-role
  "The role request `ex`'s browser acts as — its `loretile-active-role`
   cookie (wiki/Sign-In.md § 3c) — or nil: all their roles."
  [^HttpExchange ex]
  (some (fn [part] (let [[k v] (str/split (str/trim part) #"=" 2)]
                     (when (= k "loretile-active-role")
                       (some-> v (#(try (URLDecoder/decode ^String % StandardCharsets/UTF_8) (catch Exception _ nil))) str/trim not-empty))))
        (str/split (str (.getFirst (.getRequestHeaders ex) "Cookie")) #";")))

(defn acting
  "Person `p` acting as `role`: :roles the ones in force (people/narrow —
   never one they do not hold), :held all of theirs, :acting the role when it
   is one of them."
  [p role]
  (when p
    (let [rs (people/narrow (:roles p) role)]
      (cond-> (assoc p :roles rs :held (vec (:roles p)))
        (and role (not= (count rs) (count (:roles p)))) (assoc :acting (first rs))))))

(defn- route! [^HttpExchange ex]
  (let [p0 (person ex)
        ;; into `people` once a day (the header mode, a bearer token; a session's sign-in wrote it) — with every role held
        _ (some-> p0 people/seen!)
        ;; the directory says they are gone (not found, disabled): their sessions end, nobody signed in
        gone? (and p0 (graphs/configured?) (people/gone? (:id p0)))
        _ (when gone? (log "directory: person" (:id p0) "is gone — their sessions ended") (people/end-sessions-of! (:id p0)))
        ;; roles as the directory has them NOW (cached), never frozen at sign-in; without one, the header's / session's
        p (when-not gone? (people/in-force p0))
        role (when p (active-role ex))]
  (binding [*person* (acting p role)
            people/*acting* (when role {:id (:id p) :role role})]
  (binding [*client* (when-not *person* (graph-client ex (.getPath (.getRequestURI ex))))]
  (let [path (.getPath (.getRequestURI ex))]
    (cond
      (= path "/api/health") (send-text! ex 200 "ok")
      (= path "/api/version") (if (#{"GET" "HEAD"} (.getRequestMethod ex))
                                (send-json! ex 200 (json/write-str {:version @version*}))
                                (send-text! ex 405 "GET the version"))
      ;; before /auth/ too: her «Sign out» would end his session
      (for-another? ex) (send-text! ex 401 "another person is signed in")
      (and (oidc/on?) (str/starts-with? path "/auth/")) (auth! ex path)
      ;; signing in, and nobody signed in: not through the proxy, or no session
      (and (signing-in?) (nil? *person*) (nil? *client*)
           (str/starts-with? path "/api/") (not (token-doors path)))
      (send-text! ex 401 (cond (config/get-in-config [:auth :trust-headers]) "no LORETILE_USER: the sign-in proxy names the person on every request"
                               (oidc/on?) "sign in first: /auth/login, or send Authorization: Bearer <token>"
                               :else "send Authorization: Bearer <token> — an access token from the identity provider"))
      ;; a write comes from this site, never another (CSRF) — signed in (a proxy's headers and a
      ;; session cookie ride along whatever page sent it), and with sign-in OFF or a token door
      ;; open: any page a person visits could post here, and need not read the answer
      (and (not (#{"GET" "HEAD"} (.getRequestMethod ex))) (str/starts-with? path "/api/") (from-another-site? ex))
      (send-text! ex 403 "a write from another site")
      (= path "/api/llm") (proxy! ex)
      (= path "/api/llm/usage") (llm-usage! ex)
      (= path "/api/llm/models") (llm-models! ex)
      (= path "/api/embed") (embed! ex)
      (= path "/api/mcp") (mcp! ex)
      (= path "/api/patch") (patch-api! ex)
      (= path "/api/changes") (changes-api! ex)
      (= path "/api/schema") (schema-api! ex)
      (= path "/api/validate") (validate-api! ex)
      (= path "/api/changesets") (changesets-api! ex)
      (= path "/api/cards") (cards-api! ex)
      (= path "/api/tasks") (tasks-api! ex)
      (= path "/api/home") (home-api! ex)
      (= path "/api/kpi") (kpi-api! ex)
      (= path "/api/waiting") (waiting-api! ex)
      (= path "/api/drafts") (drafts-api! ex)
      (= path "/api/session") (session-api! ex)
      (= path "/api/files") (files-api! ex)
      (= path "/api/processes") (processes-api! ex)
      (= path "/api/ticket") (ticket-api! ex)
      (= path "/api/people") (people-api! ex)
      (= path "/api/changeset") (changeset-api! ex)
      (= path "/api/saved-view") (saved-view-api! ex)
      (= path "/api/conversations") (conversations-api! ex)
      (= path "/api/graphs") (if (and (= "GET" (.getRequestMethod ex)) (graphs/configured?))
                               (send-edn! ex 200 (let [vs (versions/latest-all)]
                                                   (cond->> (packages/listed (mapv #(if-let [v (get vs (:id %))] (assoc % :version v) %) (graphs/list-graphs)))
                                                     ;; Flow installed: its cases graphs (by Flow's naming, `processes/cases-re`) say so — their own kind in the Graphs view
                                                     (processes/installed) (mapv #(cond-> % (re-find processes/cases-re (str (:id %))) (assoc :cases? true)))
                                                     ;; signed in: only what they may view, each with their :role
                                                     (access/on?) (access/visible *person*))))
                               (send-text! ex (if (graphs/configured?) 405 404) "GET the list of graphs"))
      (str/starts-with? path "/api/graph/") (graph-api! ex (subs path (count "/api/graph/")))
      (str/starts-with? path "/api/") (send-text! ex 404 "Not found")
      ;; an add-on's verified media (packages.clj), static like public/
      (str/starts-with? path "/addon-media/")
      (let [f (packages/media-file (subs path (count "/addon-media/")))]
        (cond (not (#{"GET" "HEAD"} (.getRequestMethod ex))) (send-text! ex 405 "Method not allowed")
              f (do (.set (.getResponseHeaders ex) "Cache-Control" "no-cache")
                    (send! ex 200 (type-of f) (Files/readAllBytes (.toPath f))))
              :else (send-text! ex 404 "Not found")))
      :else (serve-file! ex)))))))

(defn- handler []
  (reify HttpHandler
    (handle [_ ex]
      (try (route! ex)
           (catch Exception e
             (log (.getRequestMethod ex) (.getRequestURI ex) "failed:" (ex-message e))
             (try (cond
                    ;; a graph whose stored text does not read back (`proj/read-stored`): said in plain words
                    (:unreadable (ex-data e)) (send-json! ex 500 (json/write-str {:error (ex-message e)} :escape-unicode false))
                    ;; one someone else made while this request was on its way to (graphs/*making*): as any unknown one
                    (::graphs/made-meanwhile (ex-data e)) (send-text! ex 404 (ex-message e))
                    :else (send-text! ex 502 (or (ex-message e) "error")))
                  (catch Exception _)))
           ;; a body nested thousands of levels deep: its reader, or what walks it before the write check, ran out of stack
           (catch StackOverflowError _
             (log (.getRequestMethod ex) (.getRequestURI ex) "refused: nested too deep")
             (try (send-json! ex 400 (json/write-str {:error "the request nests too deep"})) (catch Exception _)))
           (finally (.close ex))))))

(defn start! []
  (let [port (config/get-in-config [:server :port])
        server (HttpServer/create (InetSocketAddress. (int port)) 0)]
    (.createContext server "/" (handler))
    (.setExecutor server (Executors/newVirtualThreadPerTaskExecutor))
    (.start server)
    (log "Loretile on port" port "config" (or (config/location) "(defaults + environment)"))
    server))

(defn- closed-in-turn!
  "Run each of `closers` [[name ms f] …] in order, each on a thread of its own
   waited for at most its `ms` before the next → the names not done in the end."
  [closers]
  (let [ts (vec (for [[n ms f] closers]
                  (let [t (doto (Thread. ^Runnable #(try (f) (catch Throwable e (log "closing the" n "database failed:" (ex-message e)))))
                            (.setDaemon true) (.start))]
                    (.join t (long ms))
                    [n t])))]
    (vec (for [[n ^Thread t] ts :when (.isAlive t)] n))))

(defn- close-databases!
  "At a clean stop the four databases are closed, so each file alone is whole
   — its -wal folded in and gone (docs/installation.md § Backup: until
   2026-12-25 a copy of the four files lost what stood in the -wal). A lock
   nobody lets go of must not keep the process here (`docker stop` waits
   10 s): what is not closed in its time keeps its -wal, read at the next
   start. THE ORDER: the sessions first — a run that finds another database
   closed would note itself failed there, and never be resumed; the vault
   last — a write the graphs then refuse takes its values out of it."
  []
  (let [close #(when (realized? %) (proj/close @%))
        left (closed-in-turn! [["sessions" 1500 #(close graphs/sessions-db)]
                               ["graphs" 4000 #(close graphs/db)]   ; a query under way has 3 s (scenes/query-ms)
                               ["conversations" 1500 #(close conversation-store/db)]
                               ["vault" 1000 vault/close!]])]
    (log (if (seq left) (str "stopped with " (str/join ", " left) " still in use: its -wal stays beside it — back it up with sqlite3 .backup, never the file alone")
             "stopped: the databases are closed"))))

(defn -main [& _]
  (try (config/load!)
       (catch Exception e
         (log "cannot load config:" (ex-message e))
         (System/exit 1)))
  ;; sign-in on but not set up, or both ways at once: refuse to start — never open by accident
  (when (or (oidc/on?) (oidc/bearer?))
    (when-let [m (seq (oidc/missing))]
      (log "sign-in ([:auth :oidc] / [:auth :bearer]) is on but these are not set:" (str/join ", " (map #(str "[:auth " % "]") m)))
      (System/exit 1))
    (when (config/get-in-config [:auth :trust-headers])
      (log "[:auth :trust-headers] and the server's own sign-in ([:auth :oidc] / [:auth :bearer]) are both on: choose one")
      (System/exit 1)))
  (when-let [ks (seq (ignored-keys))]
    (log "sign-in is on: ignoring" (str/join ", " (map pr-str ks)) "— only named clients ([:api :clients], [:mcp :clients], [:changesets :clients]) get in"))
  (config/start-reloading!)
  ;; ONE server process per database file: another live one's fresh note refuses this start
  (when (graphs/configured?)
    (when-let [why (sessions/claim-holder!)]
      (log "refusing to start:" why)
      (System/exit 1))
    (.addShutdownHook (Runtime/getRuntime) (Thread. #(do (try (sessions/release-holder!) (catch Throwable _))
                                                         (close-databases!)))))
  (when (graphs/configured?) (demos/seed!))
  ;; the add-ons' own packs, demos and courses: asked in the background, until each answers
  (when (graphs/configured?) (packages/start!))
  ;; sign-in on: graphs with no grant (made before, or while it was off) stay everyone's to edit
  (when (graphs/configured?) (passed-over "the start: grants for graphs without one" access/turned-on!))
  ;; conversations a file from before E19 kept beside the graphs: into their own database, once
  (when (graphs/configured?) (passed-over "the start: conversations into their own database" conversations/moved!))
  ;; listening FIRST: the passes below read every graph, and the first read of a graph
  ;; builds its projection (a 1M-topic graph: ~22 min, 2026-12-20 — the port stayed
  ;; shut that long). They run after, in order, on one thread; a request to a graph
  ;; one of them is projecting waits on that graph's lock, as any first access does.
  (start!)
  ;; the assistant's runs on the server (session graphs): one loop, resuming what a stop left
  (when (graphs/configured?) (passed-over "the start: the sessions' loop" #(sessions/start! model-ask!)))
  ;; uploads nobody took, files nothing holds, a store delete that failed: swept now and HOURLY,
  ;; on its own thread — never under a graph's lock (files.clj)
  (when (graphs/configured?)
    (Thread/startVirtualThread
     #(loop []
        (try (files/sweep!) (catch Throwable e (log "files sweep:" (ex-message e))))
        (Thread/sleep 3600000)
        (recur))))
  (when (graphs/configured?)
    (future
      (let [t0 (System/currentTimeMillis)]
        ;; each on its own: one that fails keeps none of the later ones from running
        (doseq [[what pass!] [;; a delete a stop cut short: what the graph still has goes
                              ["deletions to finish" graphs/finish-deletes!]
                              ;; a release that changed the fold: every graph rebuilt aside, its old rows answering meanwhile
                              ["graphs to rebuild" graphs/rebuild-stale!]
                              ;; graphs written before models existed bind to the Learning model
                              ["graphs without an ontology" migrate/migrate!]
                              ;; expert questions (2026-12-15) become conversations, once per graph
                              ["questions as conversations" conversations/migrate!]
                              ;; every view is a query (2026-12-20): views saved as steps kept as their text
                              ["views as queries" scenes/as-queries!]
                              ;; their search index: a database from before it, the migration's — once
                              ["the conversations' search index" conversations/index-all!]
                              ["the embedder" #(embedder/start! graphs/db)]
                              ;; watches: one background loop over the graphs that have them
                              ["watches" watches/start!]
                              ;; personal values past their retention go, now and daily (E14); the wizards' old drafts with them
                              ["the vault's purge and the drafts' sweep" #(vault/start-purging! drafts/sweep!)]]]
          (passed-over (str "the start: " what) pass!))
        (log "start-up passes done in" (- (System/currentTimeMillis) t0) "ms")))))
