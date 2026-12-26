(ns loretile.server.config
  "Every setting of the server, from one place: built-in defaults, then the
   EDN file named by LORETILE_CONFIG (a path or file://), then the
   environment. Each key path doubles as its environment name, Spring
   style: [:llm :token-ttl-ms] is LLM_TOKEN_TTL_MS. The file is re-read
   every [:config :reload-ms]; a file that cannot be read or does not fit
   the spec keeps the last good config. The WHOLE `:auth` section is read
   once, at start (-main judges its combinations there): a reload that
   changes it keeps the one in force and logs so — sign-in changes only on
   restart."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [loretile.server.llm-route :as route]
            [loretile.server.log :refer [log]])
  (:import (java.io File)
           (java.net URI)))

(def spec
  [[[:server :port] :int 8080]
   [[:server :public-dir] :string "public"]
   [[:server :max-request-mb] :int 64]          ; a request body at most (after gunzip): a patch, an append
   [[:server :cache-percent] :int 40]           ; the in-memory caches together, % of the JVM's max heap (loretile.server.cache)
   [[:config :reload-ms] :int 10000]
   [[:app :demos] :boolean true]                ; the demo graphs: each one missing and never deleted seeded at start, one a release changed replaced
   [[:app :demos-locale] :string "ru"]          ; … in this language (kg/demo/{slug}.{ru,de,en}.edn)
   [[:app :packs] :strings nil]                 ; opt-in shipped packs seeded beside Core (loretile.server.demos/optional-packs): "fibo-credit"
   [[:app :start-url] :string nil]              ; where a site that switches itself off is started again: once the server has not answered for a minute the app's banner links there («Start it again»); unset: no link
   [[:llm :url] :string nil]
   [[:llm :shape] :keyword :openai-compat]
   [[:llm :model] :string nil]
   [[:llm :max-output] :int nil]
   [[:llm :daily-tokens] :int nil]              ; every AI model call through api/llm, all callers together, per UTC day (loretile.server.llm-cap); unset: no server cap
   [[:llm :native-tools] :boolean true]         ; the assistant's reads as the provider's native tool calls; false: JSON in the reply's text
   [[:llm :name-task] :boolean false]           ; the server's own model calls name their task to the gateway (the header X-Loretile-Task): for a gateway of your own that asks for it — the browser checks' — never needed by a provider
   [[:llm :context-tokens] :int 64000]          ; the assistant's conversation a turn carries, at most (the summary and recent turns)
   [[:llm :compact-at] :number 0.7]             ; past this share of :context-tokens the older turns are summarized in the background
   [[:llm :embed-url] :string nil]
   [[:llm :embed-model] :string nil]
   [[:llm :embed-daily-tokens] :int 1000000]    ; the server embedder's cap (≈ chars/4), fails closed
   [[:embed :local-model] :string "Xenova/paraphrase-multilingual-MiniLM-L12-v2"]
   [[:llm :timeout-ms] :int 300000]
   [[:llm :token] :string nil]
   [[:llm :token-provider] :symbol nil]
   [[:llm :token-provider-file] :string nil]
   [[:llm :token-ttl-ms] :int 3600000]
   [[:llm :auth-header] :string "Authorization"]
   [[:llm :auth-prefix] :string "Bearer "]
   ;; several providers, the model chosen PER TASK (loretile.server.llm-route); unset: the keys above are the one provider "default"
   [[:llm :providers] :llm-providers nil]       ; {name {:shape :url :token :auth-header :auth-prefix :native-tools :max-output :timeout-ms}} over the presets anthropic, openrouter, kimi — a preset needs only its key
   [[:llm :tasks] :llm-tasks nil]               ; {task {:provider name :model "…"}}: tasks chat, extract, design, conversation, course, tutor, summary and :default (unset: the keys above); an unknown task is :default
   [[:llm :choices] :llm-choices nil]           ; the models a conversation may be put on (`/model`): {:only "regex" :except "regex"} over «provider/model» of the providers' live lists; unset: all of them
   [[:llm :keys] :json-map nil]                 ; ENVIRONMENT (LLM_KEYS): a JSON map provider name → key, e.g. {"anthropic":"…","kimi":"…"}; LLM_PROVIDER_<NAME>_TOKEN over it
   [[:changesets :token] :string nil]            ; Bearer token to POST /api/changesets (wiki/Changesets.md); none: open (see :open)
   [[:changesets :open] :boolean nil]           ; unset: open while no token is configured; false: a token always (off without one); true: open even with a token
   [[:changesets :clients] :clients nil]        ; one token per system: {name token} — with a sign-in mode on, the only way in
   [[:mcp :token] :string nil]                  ; Bearer token for POST /api/mcp (agents); none: open to any caller (see :open; writes only with :writes)
   [[:mcp :clients] :clients nil]               ; one token per agent: {name token} — its writes are recorded under its name
   [[:mcp :writes] :boolean false]              ; offer the write tools (change, create-graph)
   [[:mcp :open] :boolean nil]                  ; unset: open while no token is configured (any caller is «mcp»); false: a token always (absent without one); true: open even with tokens
   [[:api :token] :string nil]                  ; Bearer token for POST /api/patch and /api/changes (other systems); none: open to any caller (see :open)
   [[:api :clients] :clients nil]               ; one token per system: {name token} — its writes are recorded under its name, removing it revokes it
   [[:api :open] :boolean nil]                  ; unset: open while no token is configured (any caller is «api»); false: a token always (absent without one); true: open even with tokens
   [[:auth :trust-headers] :boolean false]      ; a sign-in (SSO) proxy in front names the person on every request: LORETILE_USER, LORETILE_ROLES — ONLY when nothing reaches the server but through it
   [[:auth :oidc] :boolean false]               ; sign-in through your identity provider (OpenID Connect, loretile.server.oidc) — needs the four below; not with :trust-headers
   [[:auth :bearer] :boolean false]             ; an OAuth2 access token — Authorization: Bearer <JWT> the IdP signed (RS256, its jwks_uri) — names the person; needs :issuer and :audience (or :client-id)
   [[:auth :audience] :string nil]              ; the bearer token's aud; unset: the client id
   [[:auth :public-url] :string nil]            ; the site as people reach it, e.g. https://loretile.acme.com — the callback is <public-url>/auth/callback
   [[:auth :issuer] :string nil]                ; the IdP's issuer url (its /.well-known/openid-configuration)
   [[:auth :client-id] :string nil]             ; this server's client id at the IdP
   [[:auth :client-secret] :string nil]         ; … and its secret: from the environment (AUTH_CLIENT_SECRET), never a committed file
   [[:auth :scopes] :string "openid profile email"]
   [[:auth :roles-claim] :string "roles"]       ; the ID-token claim listing the person's roles (viewer, admin — as LORETILE_ROLES); Cognito: cognito:groups
   [[:auth :logout-url] :string nil]            ; where «Sign out» sends the browser after the session ends; unset: the IdP's end_session_endpoint, else the site (Cognito names none: https://<domain>/logout?client_id=…&logout_uri=…)
   [[:auth :session-hours] :int 12]             ; a session's lifetime; then the IdP is asked again
   [[:auth :allowed-domains] :strings nil]      ; admit only these verified email domains (oidc, bearer); unset: everyone the IdP signs in
   [[:auth :allowed-groups] :strings nil]       ; admit only members of these groups (the roles claim; oidc, bearer); unset: everyone
   [[:auth :new-graph-access] :keyword :viewer] ; what everyone signed in gets on a NEW graph (its maker owns it): :none, :viewer or :editor
   [[:auth :max-absence-days] :int 30]           ; an absence (a stand-in covering a person's inbox) ends at most this many days ahead
   ;; E9: a person's roles from the IdP's DIRECTORY (loretile.server.directory), not only the roles claim at sign-in; off while :source is unset
   [[:auth :directory :source] :string nil]      ; "cognito" (AdminListGroupsForUser, keys from AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY / AWS_SESSION_TOKEN) or "scim" (GET <url>/Users)
   [[:auth :directory :region] :string nil]      ; cognito: the user pool's region, e.g. eu-central-1
   [[:auth :directory :user-pool-id] :string nil] ; cognito: the user pool, e.g. eu-central-1_AbCdEf
   [[:auth :directory :username] :string "sub"]  ; cognito: what the pool knows a person by — "sub" (pools with email as username take the sub too) or "email"
   [[:auth :directory :endpoint] :string nil]    ; cognito: another endpoint than https://cognito-idp.<region>.amazonaws.com/ (a test's)
   [[:auth :directory :url] :string nil]         ; scim: the SCIM base url, e.g. https://idp.acme.com/scim/v2
   [[:auth :directory :token-ref] :string nil]   ; scim: where its Bearer token is — env:NAME or file:/path, never the token itself
   [[:auth :directory :match] :string "userName"] ; scim: the attribute filtered on (<match> eq "<value>")
   [[:auth :directory :by] :string "email"]      ; scim: the person's value matched — "email" or "sub"
   [[:auth :directory :cache-s] :int 300]        ; a person's groups kept this many seconds; a failure → their groups as of the last sign-in
   [[:graphs :url] :string "sqlite://data/loretile.sqlite3"]   ; the event store and the projection (relative: the working dir)
   [[:conversations :url] :string nil]          ; the conversations' own SQLite file (sqlite://…); unset: conversations.sqlite3 beside the graphs file
   [[:sessions :url] :string nil]               ; the assistant's SESSION GRAPHS and their runs, their own SQLite file (sqlite://…, wiki/Harness.md § 3.4); unset: sessions.sqlite3 beside the graphs file
   [[:sessions :days] :int 30]                  ; a session graph not kept is deleted this many days after it was last written
   [[:sessions :max-parts] :int 400]            ; a run reads at most this many parts (20 000 characters each): a larger start is refused
   [[:sessions :max-tokens] :int 5000000]       ; a run spends at most this many model tokens: past it, it fails and says so
   [[:sessions :runs-per-person] :int 2]        ; runs one person may have queued, running or waiting at once: another start is refused
   [[:sessions :runs] :int 4]                   ; runs this server reads at once: the others wait in the queue
   [[:files :url] :string nil]                  ; the FILE STORE for originals (loretile.server.files): file:///path or s3://bucket/prefix; unset: files/ beside the graphs file
   [[:files :region] :string nil]               ; s3: the bucket's region; unset: AWS_REGION, else AWS_DEFAULT_REGION, else us-east-1
   [[:files :endpoint] :string nil]             ; s3: another endpoint (https://host:port, MinIO and the like), addressed path-style; unset: AWS, virtual-hosted
   [[:files :kms-key] :string nil]              ; s3: the KMS key id objects are encrypted with (aws:kms always); unset: the bucket's AWS-managed key
   [[:files :max-mb] :int 2048]                 ; one file at most this many MB: a larger upload is refused at its start
   [[:files :uploads-max] :int 200]             ; uploads open on this whole server at once, however many people or browsers: another start waits (429)
   [[:files :pending-mb] :int 20480]            ; MB of uploads on this whole server — what the open ones state, and the finished ones no reading has taken yet: past it, another start waits (429)
   [[:files :max-text-mb] :int 32]              ; a document's TEXT a server reading takes from the store (read whole) at most this many MB — [:sessions :max-parts] 400 × 20 000 characters, up to 4 bytes each
   [[:vault :url] :string nil]               ; the vault's own SQLite file (sqlite://…), personal values (wiki/Flow.md § 2.5, E14); unset: vault.sqlite3 beside the graphs file
   [[:vault :key] :string nil]                  ; ENVIRONMENT ONLY (VAULT_KEY): 32 random bytes, base64 — the vault's AES-GCM key; never in the file, never logged; unset: personal fields are refused
   [[:addons] :addons nil]                      ; add-ons asked for a graph's problems (E13): {name {:url "https://…" :token "…"}} — POST <url>/problems {graph node?}; their actions per type (E2): served at GET <url>/actions (or :actions [{:id :type :title :when? :form? :roles? :requires?}] here), posted by the browser to <:edge, else :url>/action; :pack the URN whose names they use; their packages (packs, demos, courses) at GET <url>/packages, seeded (packages.clj)
   [[:addons-media :file-mb] :int 8]            ; an add-on package's media file (png, webp, gif, mp4 — its course's pictures) at most this many MB; larger: refused
   [[:addons-media :package-mb] :int 64]        ; … and a package's media together at most this many MB
   [[:clients] :client-settings nil]            ; per named client (wiki/Cards.md): {name {:ticket-key "…" (E18 tickets, ≥ 32 chars) :decide-url "https://…" (where the app sends a card's decision) :upload-url "https://…" (where a card's form sends a file — its inbox entries carry it)}}
   [[:releases :required-checks] :checks nil]])  ; the checks a data graph's release must have PASSED before it is approved (E11): {check client}, e.g. {"flow-tests" "flow"} — each posted (POST /api/graph/release-check) only by that named client; a plain list ["flow-tests"] lets any named client post them; unset: none

(defn env-name [path]
  (-> (str/join "_" (map name path)) (str/replace "-" "_") str/upper-case))

(let [names (map (comp env-name first) spec)]
  (when-not (apply distinct? names)
    (throw (ex-info "Two config keys share an environment name" {:names names}))))

(defn- parse-string [type s]
  (case type
    :string s
    :int (parse-long (str/trim s))
    :number (parse-double (str/trim s))
    :boolean (case (str/lower-case (str/trim s)) ("true" "1" "yes") true ("false" "0" "no") false nil)
    :keyword (keyword (str/replace (str/trim s) #"^:" ""))
    :symbol (symbol (str/trim s))
    ;; {name token}, as EDN: API_CLIENTS='{"billing" "tok-1" "crm" "tok-2"}'
    :clients (try (let [m (edn/read-string s)] (when (map? m) m)) (catch Exception _ nil))
    ;; CLIENTS='{"flow" {:ticket-key "…" :decide-url "https://flow.acme.com/decide"}}'
    :client-settings (try (let [m (edn/read-string s)] (when (map? m) m)) (catch Exception _ nil))
    ;; ADDONS='{"flow" {:url "https://flow.acme.com" :token "…"}}'
    :addons (try (let [m (edn/read-string s)] (when (map? m) m)) (catch Exception _ nil))
    ;; RELEASES_REQUIRED_CHECKS='{"flow-tests" "flow"}' (EDN), or names comma-separated
    :checks (if (str/starts-with? (str/trim s) "{")
              (try (let [m (edn/read-string s)] (when (map? m) m)) (catch Exception _ nil))
              (vec (remove str/blank? (map str/trim (str/split s #",")))))
    ;; LLM_PROVIDERS='{"kimi" {:max-output 16000}}', LLM_TASKS='{:chat {:provider "kimi" :model "…"}}'
    (:llm-providers :llm-tasks :llm-choices) (try (let [m (edn/read-string s)] (when (map? m) m)) (catch Exception _ nil))
    ;; LLM_KEYS='{"anthropic":"…"}' (JSON, as a secret store holds it)
    :json-map (try (let [m (json/read-str s)] (when (map? m) m)) (catch Exception _ nil))
    ;; comma-separated: AUTH_ALLOWED_DOMAINS=acme.com,acme.de
    :strings (vec (remove str/blank? (map str/trim (str/split s #","))))))

(defn- action?
  "An add-on's action as declared in config (wiki/Flow.md § 14, E2; the shape
   an add-on serves at GET <url>/actions): an id, the type it is on (`:type`
   or `:on-type`), a title (text or one per language: `:title` or `:label`);
   a condition, a form, roles and requirements optional."
  [a]
  (let [text? #(and (string? %) (not (str/blank? %)))
        l (or (:title a) (:label a))]
    (and (map? a) (text? (:id a)) (text? (or (:type a) (:on-type a)))
         (or (text? l) (and (map? l) (seq l) (every? text? (vals l))))
         (or (nil? (:when a)) (text? (:when a)))
         (or (nil? (:form a)) (text? (:form a)))
         (or (nil? (:roles a)) (and (sequential? (:roles a)) (every? text? (:roles a))))
         (or (nil? (:requires a)) (and (sequential? (:requires a)) (every? #{:no-gaps :released "no-gaps" "released"} (:requires a)))))))

(def ^:private fits?
  {:string string? :int int? :number number? :boolean boolean? :keyword keyword? :symbol symbol?
   ;; a client's name is its actor on every write: never one a person's id starts with (a-, u-)
   :clients #(and (map? %) (every? (some-fn string? keyword?) (keys %)) (every? (fn [t] (and (string? t) (seq t))) (vals %))
                  (not-any? (fn [n] (re-find #"^[au]-" (name n))) (keys %)))
   :strings #(and (vector? %) (every? string? %))
   :json-map #(and (map? %) (every? (some-fn string? keyword?) (keys %)) (every? string? (vals %)))
   :llm-providers #(and (map? %) (every? (some-fn string? keyword?) (keys %))
                        (every? (fn [v] (and (map? v) (every? #{:shape :url :token :auth-header :auth-prefix :native-tools :max-output :timeout-ms} (keys v))
                                             (or (nil? (:shape v)) (#{:anthropic :openai-compat} (:shape v)))
                                             (or (nil? (:url v)) (and (string? (:url v)) (re-find #"^https?://" (:url v))))
                                             (every? (fn [k] (or (nil? (k v)) (string? (k v)))) [:token :auth-header :auth-prefix])
                                             (or (nil? (:native-tools v)) (boolean? (:native-tools v)))
                                             (every? (fn [k] (or (nil? (k v)) (pos-int? (k v)))) [:max-output :timeout-ms])))
                                (vals %)))
   :llm-tasks #(and (map? %) (every? (some-fn string? keyword?) (keys %))
                    (every? (fn [v] (and (map? v) (every? #{:provider :model} (keys v))
                                         ((some-fn string? keyword?) (:provider v)) (or (nil? (:model v)) (string? (:model v)))))
                            (vals %)))
   :llm-choices #(and (map? %) (every? #{:only :except} (keys %))
                      (every? (fn [v] (and (string? v) (try (re-pattern v) true (catch Exception _ false)))) (vals %)))
   ;; a required check → the named client that posts it (a plain list: any client)
   :checks #(or (and (vector? %) (every? string? %))
                (and (map? %) (every? (some-fn string? keyword?) (keys %)) (every? (some-fn string? keyword?) (vals %))))
   ;; an add-on: where it answers, and the token it is asked with (E13)
   :addons #(and (map? %) (every? (some-fn string? keyword?) (keys %))
                 (every? (fn [v] (and (map? v) (string? (:url v)) (re-find #"^https?://" (:url v))
                                      (or (nil? (:token v)) (string? (:token v)))
                                      ;; E2: where the browser posts its actions, and the actions
                                      (or (nil? (:edge v)) (and (string? (:edge v)) (re-find #"^https?://" (:edge v))))
                                      (or (nil? (:pack v)) (string? (:pack v)))
                                      (or (nil? (:actions v)) (and (sequential? (:actions v)) (every? action? (:actions v))))))
                         (vals %)))
   :client-settings #(and (map? %) (every? (some-fn string? keyword?) (keys %))
                          (every? (fn [v] (and (map? v) (every? #{:ticket-key :decide-url :upload-url} (keys v))
                                               (or (nil? (:ticket-key v)) (and (string? (:ticket-key v)) (>= (count (:ticket-key v)) 32)))
                                               (or (nil? (:decide-url v)) (and (string? (:decide-url v)) (re-find #"^https?://" (:decide-url v))))
                                               (or (nil? (:upload-url v)) (and (string? (:upload-url v)) (re-find #"^https?://" (:upload-url v))))))
                                  (vals %)))})

(defn- wanted [type]
  (case type
    :clients "{name token}, no name starting with a- or u- (a person's id)"
    :client-settings "{name {:ticket-key \"≥ 32 characters\" :decide-url \"http(s)://…\" :upload-url \"http(s)://…\"}}"
    :checks "{check-name client-name}, or a list of check names"
    :json-map "a JSON object of names to strings"
    :llm-providers "{name {:shape? :anthropic|:openai-compat :url? \"http(s)://…\" :token? :auth-header? :auth-prefix? :native-tools? :max-output? :timeout-ms?}}"
    :llm-tasks "{task {:provider name :model \"…\"}}"
    :llm-choices "{:only \"regex\" :except \"regex\"}"
    :addons "{name {:url \"http(s)://…\" :token \"…\" :edge? \"http(s)://…\" :pack? \"urn:…\" :actions? [{:id :type :title :when? :form? :roles? :requires? [:no-gaps :released]}]}}"
    (name type)))

(defn- secret?
  "Does setting `path` (of `type`) hold a secret — a token, a key, a client
   secret? Its errors then name the path, never the value."
  [path type]
  (boolean (or (#{:clients :client-settings :addons :llm-providers :json-map} type)
               (re-find #"token|secret|key" (name (peek path))))))

(defn- check-file [m]
  ;; the vault's key never sits in a file beside the data it protects (E14)
  (when (some? (get-in m [:vault :key]))
    (throw (ex-info "[:vault :key] is set from the environment only (VAULT_KEY), never in the config file" {:path [:vault :key]})))
  (doseq [[path type] spec
          :let [v (get-in m path)]
          :when (and (some? v) (not ((fits? type) v)))]
    (throw (ex-info (str (pr-str path) " must be " (wanted type) (when-not (secret? path type) (str ", got " (pr-str v)))) {:path path})))
  m)

(defn- env-layer [env]
  (reduce (fn [m [path type]]
            (if-let [s (get env (env-name path))]
              (let [v (parse-string type s)]
                (when (or (nil? v) (not ((fits? type) v)))
                  (throw (ex-info (str (env-name path) " is not " (wanted type) (when-not (secret? path type) (str ": " s))) {:path path})))
                (assoc-in m path v))
              m))
          {} spec))

(def defaults
  (reduce (fn [m [path _ default]] (assoc-in m path default)) {} spec))

(defn- deep-merge [& ms]
  (apply merge-with (fn [a b] (if (and (map? a) (map? b)) (deep-merge a b) b)) ms))

(defn- check-directory
  "[:auth :directory]'s closed values (E9): a source of the two, and what each matches by."
  [m]
  (let [{:keys [source username by]} (get-in m [:auth :directory])]
    (doseq [[k v ok] [[:source source #{"cognito" "scim"}] [:username username #{"sub" "email"}] [:by by #{"email" "sub"}]]
            :when (and (some? v) (not (ok v)))]
      (throw (ex-info (str "[:auth :directory " k "] must be one of " (str/join ", " (sort ok)) ", got " (pr-str v)) {:path [:auth :directory k]}))))
  m)

(defn- check-routes
  "[:llm :providers] with their keys filled (LLM_KEYS, LLM_PROVIDER_<NAME>_TOKEN),
   and every task routed to a provider that exists — errors name paths, never a key."
  [m env]
  (let [m (update m :llm route/with-tokens env)]
    (when-let [p (first (route/problems (:llm m)))]
      (throw (ex-info p {:path [:llm :tasks]})))
    m))

(defn build [file-map env]
  (check-routes (check-directory (deep-merge defaults (check-file (or file-map {})) (env-layer env))) env))

;; --- reading the file ---------------------------------------------------------

(defn location [] (some-> (System/getenv "LORETILE_CONFIG") str/trim not-empty))

(defn- local-file ^File [^String loc]
  (if (str/starts-with? loc "file:") (File. (URI. loc)) (File. ^String loc)))

(defn- read-source
  "{:text … :version …} when the file changed since `version`, :unchanged
   when it did not."
  [loc version]
  (let [f (local-file loc) stamp (.lastModified f)]
    (cond
      (not (.isFile f)) (throw (ex-info (str "No config file at " loc) {}))
      (= stamp version) :unchanged
      :else {:text (slurp f) :version stamp})))

(defonce current (atom nil))
(defonce ^:private version (atom nil))

(defn get-in-config [path] (get-in @current path))

(defn signs-in?
  "Is a sign-in mode on — the proxy's headers trusted, the server's own
   sign-in, or its bearer tokens? Then every graph has roles (loretile.server.access)."
  []
  (boolean (some #(get-in-config [:auth %]) [:trust-headers :oidc :bearer])))

(defn kept-auth
  "Config `c` read again while `old` is in force: `old`'s `:auth` kept (logged
   when `c` would change it) — the sign-in's settings change only on restart."
  [old c]
  (if (and old (not= (:auth old) (:auth c)))
    (do (log "config: [:auth …] changed in the file — ignored: auth settings change only on restart")
        (assoc c :auth (:auth old)))
    c))

(defn load!
  "Reads the file when it changed; returns true when a new config is in
   force — one that differs from the last (environment variables alone, or
   a file touched but not changed: nothing new, false). Throws when the file
   is unreadable or invalid. After the first load `:auth` stays (`kept-auth`)."
  ([] (load! (location) (System/getenv)))
  ([loc env]
   (let [r (when loc (read-source loc @version))]
     (when-not (= r :unchanged)
       (reset! version (:version r))
       (let [c (kept-auth @current (build (some-> r :text edn/read-string) env))]
         (not= c (first (reset-vals! current c))))))))

(defn start-reloading! []
  (Thread/startVirtualThread
   (fn []
     (loop []
       (Thread/sleep (long (get-in-config [:config :reload-ms])))
       (try (when (load!) (log "config reloaded from" (location)))
            (catch Exception e (log "config reload failed, keeping the last good one:" (ex-message e))))
       (recur)))))
