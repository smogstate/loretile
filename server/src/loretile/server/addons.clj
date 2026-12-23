(ns loretile.server.addons
  "ADD-ONS' PROBLEMS SHOWN AS GAPS (wiki/Flow.md § 14, E13): an add-on — Flow's
   definition checker first — is named in [:addons {name {:url :token}}]; the
   core asks it `POST <url>/problems {graph node?}` (Bearer its token) and
   shows what it answers, [{node? text severity}], beside its own gaps, each
   marked with the add-on's name. Asked with a short timeout, the answer kept
   per graph head (a graph that did not change is never asked again), and
   failing QUIETLY: an add-on down or answering nonsense shows no problems,
   logged once until it answers again.

   ACTIONS PER TYPE (E2): an add-on DECLARES the buttons it offers on a
   type's nodes (`GET <url>/actions`, or [:addons <name> :actions]); the core
   decides where one applies (`actions`) and the browser posts it to the
   add-on's edge with an E18 ticket for the person.

   ponytail: the answers kept in one map, dropped whole past 2 000 entries."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.schema :as schema]
            [loretile.typing :as typing]
            [loretile.wizard :as wizard]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.server.people :as people]
            [loretile.server.scenes :as scenes]
            [loretile.server.versions :as versions])
  (:import (java.net URI)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers)
           (java.time Duration)))

(def timeout-ms "How long an add-on may take to answer." 2000)
(def max-problems "At most this many problems are taken from one answer." 500)

(defonce ^:private client
  (delay (-> (HttpClient/newBuilder) (.connectTimeout (Duration/ofMillis timeout-ms)) .build)))
(defonce ^:private answers (atom {}))   ; [name url graph head node] → problems
(defonce ^:private down (atom #{}))     ; add-ons logged as failing, until they answer again
(defonce ^:private failed (atom {}))    ; name → when it last failed: not asked again for `retry-ms`
(def retry-ms "A failed add-on is not asked again for this long." 30000)
(defonce ^:private seen (atom {}))      ; name → when it last answered (its problems or its actions)

(def severities #{"error" "warning" "info"})

(defn- clean
  "An add-on's answer as problems: maps with a text, a node id or none, a
   severity (`severities`, else «warning»), the add-on's name; the rest dropped."
  [name body]
  (vec (for [x (take max-problems (if (sequential? body) body (:problems body)))
             :when (and (map? x) (string? (:text x)) (not (str/blank? (:text x))))]
         (cond-> {:addon name :text (subs (:text x) 0 (min 2000 (count (:text x))))
                  :severity (if (severities (:severity x)) (:severity x) "warning")}
           (string? (:node x)) (assoc :node (:node x))))))

(defn- ask
  "Add-on `name`'s problems for {graph node?}, or nil when it fails (logged once)."
  [name {:keys [url token]} body]
  (try
    (let [req (cond-> (-> (HttpRequest/newBuilder (URI. (str (str/replace url #"/+$" "") "/problems")))
                          (.timeout (Duration/ofMillis timeout-ms))
                          (.header "Content-Type" "application/json")
                          (.POST (HttpRequest$BodyPublishers/ofString (json/write-str body))))
                (seq token) (.header "Authorization" (str "Bearer " token)))
          r (.send ^HttpClient @client (.build req) (HttpResponse$BodyHandlers/ofString))]
      (if (= 200 (.statusCode r))
        (let [ps (clean name (json/read-str (.body r) :key-fn keyword))]
          (swap! failed dissoc name)
          (swap! seen assoc name (System/currentTimeMillis))
          (when (contains? @down name) (swap! down disj name) (log "add-on" name "answers again"))
          ps)
        (throw (ex-info (str "HTTP " (.statusCode r)) {}))))
    (catch Exception e
      (swap! failed assoc name (System/currentTimeMillis))
      (when-not (contains? (first (swap-vals! down conj name)) name)
        (log "add-on" name "did not answer for its problems:" (or (ex-message e) (str (class e))) "— shown as none until it does"))
      nil)))

(def locales "The languages a reader reads, as an add-on is told them." #{"ru" "de" "en"})

(defn problems
  "Every configured add-on's problems on graph `gid` at event count `head`
   (node `node`'s only, when given), in the reader's `locale` (ru, de, en —
   sent along so an add-on can answer in it; another is not sent) — asked
   side by side, each answer kept for that head and language; one that fails
   answers nothing (not kept: asked again next time)."
  [gid head node & [locale]]
  (let [addons (sort-by key (config/get-in-config [:addons]))
        locale (locales locale)
        body (cond-> {:graph gid} node (assoc :node node) locale (assoc :locale locale))
        futs (doall (for [[n a] addons
                          :let [n (clojure.core/name n) k [n (:url a) gid head node locale]]]
                      (if-let [hit (or (get @answers k)
                                       (when (< (- (System/currentTimeMillis) (get @failed n 0)) retry-ms) []))]
                        (delay hit)
                        (future (let [ps (ask n a body)]
                                  (when ps (swap! answers #(assoc (if (> (count %) 2000) {} %) k ps)))
                                  ps)))))]
    (vec (mapcat deref futs))))

;; --- actions per type (wiki/Flow.md § 14, E2) ----------------------------------------
;; An add-on DECLARES its actions: it serves `GET <url>/actions` (Bearer its
;; token) → [{id type title when? form? roles? requires?}], asked by the
;; SERVER once and kept (`declared-ms`), quiet when down — the declarations
;; live with the code that runs them. The operator may set `:actions` in
;; config instead (replacing what the add-on serves). Both shapes read alike:
;;
;;   {:id "start" :type "flow/Process"      ; the type, or an interface it implements
;;    :title "Start"                        ; or {:en … :ru … :de …} (`:label` too)
;;    :when "`flow/state` = 'active'"       ; a filter on the node (optional)
;;    :form "case-type"                     ; a field of the node naming a type, or a type (optional)
;;    :roles ["advisor"]                    ; IdP roles, any of them (optional)
;;    :requires ["no-gaps" "released"]}     ; built-in requirements (optional)
;;
;; The browser posts it to `<edge>/action` (`:edge`, else `:url`) with an E18
;; ticket. Names are the add-on's PACK's (`:pack` its URN): under whatever
;; prefix the graph's ontology includes that pack, they are read in it.

(def requirements
  "What an action may require of its node, beside its condition: no gaps —
   the core's (unanswered questions, link rules short of their min) and no
   add-on error on it or on no node in particular (`problems` asked for the
   node: the add-on answers what blocks it; a warning blocks nothing); released
   — the graph has a published release (a data graph's version, wiki/Flow.md § 3)."
  #{:no-gaps :released})

(def declared-ms "How long an add-on's served declarations are kept." 60000)
(def unknown-ms
  "How long a failed or empty answer is kept: an add-on still starting (the
   Docker walkthrough 2026-12-22 — «Start» absent for a minute after boot) is
   asked again soon." 5000)
(defonce ^:private declared (atom {}))   ; name → {:at :actions :failed?}

(defn- normal
  "A declaration in one shape — {:id :label :on-type :when :form :roles
   :requires} — or nil when it names no id or type."
  [x]
  (let [x (if (map? x) (into {} (for [[k v] x] [(keyword k) v])) {})
        text? #(and (string? %) (not (str/blank? %)))
        ty (or (:on-type x) (:type x))
        l (or (:label x) (:title x))]
    (when (and (text? (:id x)) (text? ty))
      {:id (:id x) :on-type ty
       :label (if (map? l) (into {} (for [[k v] l :when (text? v)] [(keyword k) v])) {:en (if (text? l) l (:id x))})
       :when (when (text? (:when x)) (:when x))
       :form (when (text? (:form x)) (:form x))
       :roles (vec (filter text? (:roles x)))
       :requires (vec (keep #(requirements (keyword %)) (:requires x)))})))

(defn- fetch-actions
  "Add-on `name`'s served declarations, or nil when it fails (logged once)."
  [name {:keys [url token]}]
  (try
    (let [req (cond-> (-> (HttpRequest/newBuilder (URI. (str (str/replace url #"/+$" "") "/actions")))
                          (.timeout (Duration/ofMillis timeout-ms)) .GET)
                (seq token) (.header "Authorization" (str "Bearer " token)))
          r (.send ^HttpClient @client (.build req) (HttpResponse$BodyHandlers/ofString))]
      (if (= 200 (.statusCode r))
        (let [b (json/read-str (.body r))]
          (swap! seen assoc name (System/currentTimeMillis))
          (vec (keep normal (take 100 (if (sequential? b) b (get b "actions"))))))
        (throw (ex-info (str "HTTP " (.statusCode r)) {}))))
    (catch Exception e
      (log "add-on" name "did not answer for its actions:" (or (ex-message e) (str (class e))))
      nil)))

(defn declarations
  "Add-on `name`'s actions: its config's `:actions`, else what it serves,
   kept `declared-ms` — a failure or an empty answer only `unknown-ms`."
  [name a]
  (if (some? (:actions a))
    (vec (keep normal (:actions a)))
    (let [{:keys [at actions]} (get @declared name)]
      (if (and at (< (- (System/currentTimeMillis) at) (if (seq actions) declared-ms unknown-ms)))
        actions
        (let [xs (fetch-actions name a)]
          (swap! declared assoc name {:at (System/currentTimeMillis) :actions (or xs []) :failed? (nil? xs)})
          (or xs []))))))

(defn unknown?
  "Did a configured add-on's served declarations fail when last asked? The
   browser then asks again (`unknown-ms`) instead of keeping «no actions»."
  []
  (boolean (some (fn [[n a]] (and (nil? (:actions a)) (:failed? (get @declared (clojure.core/name n)))))
                 (config/get-in-config [:addons]))))

(defn reach
  "Does add-on `name` answer — {:reachable? :seen (when it last did, ms)}?
   Its served declarations asked as `declarations` keeps them (a failure again
   in `unknown-ms`); with declarations in config, whether its problems failed."
  [name a]
  (declarations name a)
  {:reachable? (if (some? (:actions a)) (not (contains? @down name)) (not (:failed? (get @declared name))))
   :seen (get @seen name)})

(defn- renamer
  "Pack `pack`'s names (under its own suggested prefix) → as graph `kg`'s
   ontology includes it: identity when it does not, or under the same prefix."
  [kg pack]
  (let [o (get-in kg [:graph :ontology])
        pins (when (and pack (string? o)) (fold/include-closure (get-in (graphs/heads o) [:graph :includes])))
        pin (some #(when (= pack (schema/urn-base (:urn %))) %) pins)
        canon (when pin (fold/suggested-prefix pack (get-in (graphs/heads pack) [:graph :prefix])))
        local (:prefix pin)]
    (if (and canon local (not= canon local))
      ;; ponytail: a «canon/» inside a quoted string is renamed too; names never sit in values
      (fn [s] (when s (str/replace s (re-pattern (str "(?<![A-Za-z0-9_-])" (java.util.regex.Pattern/quote canon) "/")) (str local "/"))))
      identity)))

(defn- form-type
  "The type an action's form is of: the node's own field `form` when it names
   one (a type-ref — Flow's `flow/case-type`), else `form` itself."
  [node form]
  (let [v (get-in node [:properties form])] (if (string? v) v form)))

(defn- met? [gid kg id locale req]
  (case req
    :released (boolean (some #(= "data" (:kind %)) (versions/versions gid)))
    :no-gaps (and (empty? (get (fold/cq-gaps kg) id))
                  (empty? (get (fold/link-gaps kg) id))
                  (not-any? #(and (= "error" (:severity %)) (contains? #{nil id} (:node %))) (problems gid (graphs/head gid) id locale)))))

(defn actions
  "The add-ons' actions that apply to node `id` of graph `gid` for `person`
   ({:id :roles}, the signed-in one), each {:addon :id :label :url :form?
   :fields? :wizard?} — `:url` where the browser posts it (<edge>/action), `:fields`
   its form's (typing/describe). An action applies when the node's type is
   its `:on-type` or implements it, the person has one of its `:roles` (none
   listed: anyone who may view the graph), its `:when` holds of the node, and
   every one of its `:requires` (`requirements`) is met. Nobody signed in, an
   add-on with no ticket key ([:clients <name> :ticket-key]): none — they
   could not be run. ponytail: the graph built whole (`kg-of`) for the gaps;
   a per-node gap read when big graphs need it."
  [gid id person & [locale]]
  (let [{:keys [kg]} (when person (graphs/kg-of gid))
        node (get-in kg [:concepts id])
        p (:profile kg)
        mine (set (map str/lower-case (or (people/roles-of (:id person)) (:roles person))))]
    (vec
     (when (:kind node)
       (for [[n {:keys [url edge pack] :as a}] (sort-by key (config/get-in-config [:addons]))
             :let [n (clojure.core/name n)]
             :when (:ticket-key (cards/client-settings n))
             :let [rn (renamer kg pack)]
             {:keys [on-type form roles requires] w :when :as x} (declarations n a)
             :let [ty (rn on-type) w (rn w) ft (when form (form-type node (rn form)))]
             :when (and (or (= ty (typing/key-name (:kind node)))
                            (some #{ty} (:interfaces (typing/describe p (:kind node)))))
                        (or (empty? roles) (some (comp mine str/lower-case) roles))
                        (or (nil? ft) (some #(= (keyword ft) (:id %)) (:node-types p)))
                        (or (nil? w) (scenes/holds? gid w id))
                        (every? #(met? gid kg id locale %) requires))]
         (cond-> {:addon n :id (:id x) :label (:label x) :url (str (str/replace (or edge url) #"/+$" "") "/action")}
           ft (assoc :form ft :fields (:fields (typing/describe p (keyword ft))))
           ;; the form type's wizard (loretile.wizard): the form is walked in its pages
           (and ft (wizard/pages p (keyword ft))) (assoc :wizard (wizard/pages p (keyword ft)))))))))
