(ns loretile.a2ui
  "A2UI v1.0 (https://a2ui.org, Apache 2.0) for the assistant's answers: the
   model's final reply may carry `ui`, a list of A2UI messages for ONE
   surface; the chat renders that surface inline under the answer. Our own
   renderer, in the app's look — no A2UI package.

   Messages: createSurface · updateComponents · updateDataModel ·
   deleteSurface, each {\"version\" \"1.0\", <one key>}. A reply's messages
   are applied to a COPY of the conversation's surfaces and the result
   validated as a whole; anything outside the subset below rejects the
   whole `ui` (the answer keeps its text) — never a crash:
     · components: the basic catalog's Card Row Column List Tabs Divider Text
       Icon Button TextField CheckBox ChoicePicker Slider DateTimeInput, and
       our catalog's NodeChip {node}, ConversationChip {conversation label
       graph?} and ViewButton {label recipe};
       Image, Video, AudioPlayer, Modal are not supported (unknown)
     · functions: formatString formatNumber formatCurrency formatDate
       pluralize required regex length numeric email and or not @index —
       no openUrl; a regex pattern must pass typing's safety check
     · ids unique (the flat list upserts by id), every reference resolves,
       no cycles, depth ≤ 8, ≤ 200 components, every string ≤ 4 KB, the data
       model ≤ 64 KB; a Button's action is an agent `event` only.
   Inputs write the surface's data model here (two-way, through `@path`);
   nothing leaves until a Button's action, which `on-action` turns into a
   turn of the conversation. Nothing in a surface writes to the graph.

   Keys stay strings as in the JSON (\"@path\", \"@call\", \"@checks\"); the
   stored messages replay into the same surfaces (`replay`)."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [reagent.core :as r]
            [loretile.icons :as icons]
            [loretile.typing :as typing]))

(def basic-catalog "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json")
(def catalog "loretile:assistant/v1")

;; component → the properties it cannot do without
(def ^:private basic
  {"Card" ["child"] "Row" ["children"] "Column" ["children"] "List" ["children"] "Tabs" ["tabs"] "Divider" []
   "Text" ["text"] "Icon" ["name"] "Button" ["child" "action"] "TextField" ["value"] "CheckBox" ["value"]
   "ChoicePicker" ["options" "value"] "Slider" ["value" "max"] "DateTimeInput" ["value"]})
(def ^:private catalogs {basic-catalog basic catalog (assoc basic "NodeChip" ["node"] "ConversationChip" ["conversation" "label"] "ViewButton" ["label" "recipe"])})

(def ^:private functions
  #{"formatString" "formatNumber" "formatCurrency" "formatDate" "pluralize" "required" "regex"
    "length" "numeric" "email" "and" "or" "not" "@index"})

(def ^:private steps #{"all" "show" "expand" "path" "select" "find" "galaxy" "cycles" "hide"})

(def limits {:messages 20 :components 200 :depth 8 :string 4096 :data 65536 :pattern 256})

(defn- fail [why] (throw (ex-info why {::why why})))

(defn- unkey
  "A reply read with keywordized keys back to the JSON's own strings."
  [x]
  (walk/postwalk #(if (keyword? %) (subs (str %) 1) %) x))

;; --- JSON Pointer ------------------------------------------------------------------

(defn- tokens [ptr]
  (cond
    (or (nil? ptr) (= "" ptr) (= "/" ptr)) []
    (not (and (string? ptr) (str/starts-with? ptr "/"))) (fail (str "not a JSON Pointer: " ptr))
    :else (mapv #(-> % (str/replace "~1" "/") (str/replace "~0" "~")) (rest (str/split ptr #"/" -1)))))

(defn- index [k] (when (re-matches #"0|[1-9]\d{0,5}" (str k)) (js/parseInt k 10)))

(defn- read-at [data ptr]
  (reduce (fn [x k] (cond (map? x) (get x k) (vector? x) (get x (index k)) :else (reduced nil)))
          data (try (tokens ptr) (catch :default _ [nil]))))

(defn- set-in
  "`v` at tokens `ks` of `m` (upsert); nil removes the key or the item."
  [m [k & ks] v]
  (let [m (if (or (map? m) (vector? m)) m {})
        i (when (vector? m) (or (index k) (fail (str "not an index: " k))))
        nv (if ks (set-in (if i (get m i) (get m k)) ks v) v)]
    (cond
      (and i (> i (count m))) (fail (str "index past the end: " k))
      (and i (nil? nv)) (if (< i (count m)) (into (subvec m 0 i) (subvec m (inc i))) m)
      i (if (= i (count m)) (conj m nv) (assoc m i nv))
      (nil? nv) (dissoc m k)
      :else (assoc m k nv))))

(defn- put-data [data ptr v]
  (let [ks (tokens ptr)]
    (if (empty? ks)
      (cond (nil? v) {} (map? v) v :else (fail "the whole data model is an object"))
      (set-in data ks v))))

;; --- validation ----------------------------------------------------------------------

(defn- refs
  "The component ids `c` names as children (a template's component too)."
  [c]
  (let [{:strs [child children tabs]} c]
    (concat (when (string? child) [child])
            (cond (sequential? children) children (map? children) [(get children "componentId")])
            (when (sequential? tabs) (map #(get % "child") tabs)))))

(defn- shape-problem [c]
  (let [{:strs [child children tabs]} c]
    (cond
      (and (contains? c "child") (not (string? child))) "child is a component id"
      (and (contains? c "children")
           (not (or (and (sequential? children) (every? string? children))
                    (and (map? children) (string? (get children "componentId")) (string? (get children "path"))))))
      "children is a list of ids or {componentId, path}"
      (and (contains? c "tabs") (not (and (sequential? tabs) (every? #(and (map? %) (string? (get % "child"))) tabs))))
      "tabs is a list of {title, child}")))

(defn pattern-problem
  "Why a regex pattern is refused: longer than 256 code points, or outside
   the pattern subset typing allows (no groups, backreferences, lookaround;
   few unbounded quantifiers — no catastrophic backtracking) — or nil."
  [p]
  (if (and (string? p) (> (typing/text-length p) (:pattern limits)))
    "a pattern of more than 256 characters"
    (typing/pattern-problem p)))

(defn- call-problem [{f "@call" args "args"}]
  (cond
    (= "openUrl" f) "openUrl is not supported"
    (not (functions f)) (str "unsupported function " f)
    (and (= "regex" f) (pattern-problem (get args "pattern"))) (str "regex: " (pattern-problem (get args "pattern")))))

(defn- calls [x] (filter #(and (map? %) (contains? % "@call")) (tree-seq coll? seq x)))

(defn- action-problem [a]
  (let [e (get a "event")]
    (cond
      (contains? a "functionCall") "a Button's action is an event (no local functionCall)"
      (not (and (map? e) (string? (get e "name")) (seq (get e "name")))) "a Button's action is {event: {name, context}}"
      (and (contains? e "context") (not (map? (get e "context")))) "an action's context is an object")))

(defn- recipe-problem [rc]
  (when-not (and (sequential? rc) (<= 1 (count rc) 50) (every? #(and (map? %) (steps (get % "step"))) rc))
    "a ViewButton's recipe is 1–50 view steps {step: show|expand|path|select|find|galaxy|cycles|hide|all …}"))

(defn- component-problem [cat c]
  (let [cat (get c "@catalogId" cat) known (get catalogs cat) kind (get c "component")]
    (or (when-not known (str "unknown catalog " cat))
        (when-not (contains? known kind) (str "unsupported component " kind))
        (some #(when-not (contains? c %) (str kind " " (get c "id") " needs " %)) (get known kind))
        (shape-problem c)
        (some call-problem (calls c))
        (when (= "Button" kind) (action-problem (get c "action")))
        (when (= "ViewButton" kind) (recipe-problem (get c "recipe"))))))

(defn- tree-problem
  "Dangling references, cycles, and the depth below root."
  [comps]
  (let [memo (atom {})
        depth (fn depth [id path]
                (cond
                  (contains? path id) (fail (str "a cycle through " id))
                  (contains? @memo id) (@memo id)
                  :else (let [d (inc (reduce max 0 (map #(depth % (conj path id)) (refs (get comps id)))))]
                          (swap! memo assoc id d)
                          d)))]
    (or (some (fn [[id c]] (some #(when-not (contains? comps %) (str id " names a missing component " %)) (refs c))) comps)
        (do (doseq [id (keys comps)] (depth id #{}))
            (when (> (depth "root" #{}) (:depth limits)) (str "deeper than " (:depth limits) " levels"))))))

(defn- surface-problem [{:keys [catalog components data]}]
  (or (when (> (count components) (:components limits)) (str "more than " (:components limits) " components"))
      (when-not (contains? components "root") "no component \"root\"")
      (some #(component-problem catalog %) (vals components))
      (tree-problem components)
      (when (> (count (js/JSON.stringify (clj->js data))) (:data limits)) "the data model is over 64 KB")))

;; --- messages ------------------------------------------------------------------------

(defn- put-components [s cs]
  (when-not (sequential? cs) (fail "components is a list"))
  (reduce (fn [s c]
            (when-not (and (map? c) (string? (get c "component"))
                           (re-matches #"[A-Za-z_][A-Za-z0-9_]{0,63}" (str (get c "id"))))
              (fail (str "a component needs an id (letters, digits, _) and a component: " (pr-str (get c "id")))))
            (assoc-in s [:components (get c "id")] c))
          s cs))

(defn- apply-msg [surfaces m]
  (when-not (and (map? m) (= "1.0" (get m "version"))) (fail "a message is {\"version\": \"1.0\", …}"))
  (let [ks (disj (set (keys m)) "version")
        k (first ks) body (get m k) sid (when (map? body) (get body "surfaceId"))
        need #(when-not (contains? surfaces sid) (fail (str "no surface " sid)))]
    (when (not= 1 (count ks)) (fail "a message has exactly one key besides version"))
    (when-not (and (string? sid) (seq sid)) (fail "a message names its surfaceId"))
    (case k
      "createSurface"
      (let [cat (get body "catalogId" catalog)]
        (cond
          (contains? surfaces sid) (fail (str "INTEGRITY_ERROR: surface " sid " exists"))
          (contains? body "theme") (fail "v1.0 has no theme")
          (not (contains? catalogs cat)) (fail (str "unknown catalog " cat)))
        (assoc surfaces sid (-> {:catalog cat :components {} :data (put-data {} "/" (get body "dataModel" {}))}
                                (put-components (get body "components" [])))))
      "updateComponents" (do (need) (update surfaces sid put-components (get body "components")))
      "updateDataModel" (do (need)
                            (when-not (contains? body "value") (fail "updateDataModel needs a value"))
                            (update-in surfaces [sid :data] put-data (get body "path" "/") (get body "value")))
      "deleteSurface" (do (need) (dissoc surfaces sid))
      (fail (str "unsupported message " k)))))

(defn ingest
  "The reply's `ui` applied to `surfaces` ({sid surface}) →
   {:surfaces after :ui (as stored) :sid :created?}, or {:error why} with
   `surfaces` untouched."
  [surfaces ui]
  (try
    (let [ui (unkey (if (map? ui) [ui] ui))
          _ (when-not (and (sequential? ui) (<= 1 (count ui) (:messages limits))) (fail "ui is a list of 1–20 A2UI messages"))
          _ (when (some #(and (string? %) (> (count %) (:string limits))) (tree-seq coll? seq ui)) (fail "a string over 4 KB"))
          sids (set (map #(some (fn [[k v]] (when (map? v) (get v "surfaceId"))) %) (filter map? ui)))
          _ (when (> (count sids) 1) (fail "one surface per answer"))
          after (reduce apply-msg surfaces ui)
          sid (first sids)]
      (when-let [s (get after sid)] (when-let [why (surface-problem s)] (fail why)))
      {:surfaces after :ui (vec ui) :sid sid
       :created? (boolean (and (not (contains? surfaces sid)) (contains? after sid)))})
    (catch :default e {:error (or (::why (ex-data e)) (ex-message e))})))

(defn take!
  "An answer's `ui` into the conversation's surfaces atom `store` → what its
   chat message carries: {:ui :surface sid} (the surface it created renders
   there), {:ui} (it updated an earlier one), {:ui-invalid why}, or nil."
  [store ui]
  (when (some? ui)
    (let [{:keys [error surfaces sid created?] :as r} (ingest @store ui)]
      (if error
        {:ui-invalid error}
        (do (reset! store surfaces)
            (cond-> {:ui (:ui r)} created? (assoc :surface sid)))))))

(defn replay
  "A stored conversation's messages → its surfaces, as their answers left them."
  [msgs]
  (reduce (fn [s m] (if-let [u (:ui m)] (let [r (ingest s u)] (or (:surfaces r) s)) s)) {} msgs))

;; --- values and functions --------------------------------------------------------------

(defn- abs-path [scope p]
  (cond (str/starts-with? p "/") p
        scope (str scope "/" p)
        :else (str "/" p)))

(defn- truthy [x]
  (cond (boolean? x) x
        (map? x) (truthy (get x "valid"))
        (string? x) (= "true" (str/lower-case x))
        (number? x) (not (zero? x))
        :else false))

(defn- num [x]
  (cond (number? x) x
        (and (string? x) (re-matches #"\s*-?\d+(\.\d+)?\s*" x)) (js/parseFloat x)))

(defn- show [x]
  (cond (nil? x) "" (string? x) x (coll? x) (js/JSON.stringify (clj->js x)) :else (str x)))

(declare value interpolate)

(defn- fmt-number [env x decimals grouping currency]
  (if-let [n (num x)]
    (try (.format (js/Intl.NumberFormat.
                   (:locale env)
                   (clj->js (cond-> {:useGrouping (not= false grouping)}
                              (num decimals) (assoc :minimumFractionDigits (max 0 (min 20 (num decimals)))
                                                    :maximumFractionDigits (max 0 (min 20 (num decimals))))
                              (string? currency) (assoc :style "currency" :currency currency))))
                  n)
         (catch :default _ (str n)))
    ""))

(defn- pad [n w] (.padStart (str n) w "0"))

(defn- fmt-date
  "A date (ISO text or milliseconds) in a TR35-style pattern: yyyy yy MMMM
   MMM MM M dd d EEEE E HH H hh h mm ss a, 'quoted' literal."
  [env x pattern]
  (let [d (cond (number? x) (js/Date. x)
                (and (string? x) (re-matches #"\d{4}-\d{2}-\d{2}" x))
                (let [[y m dd] (map #(js/parseInt % 10) (str/split x #"-"))] (js/Date. y (dec m) dd))
                (string? x) (js/Date. x))
        name-of (fn [opts] (.format (js/Intl.DateTimeFormat. (:locale env) (clj->js opts)) d))]
    (if (or (nil? d) (js/isNaN (.getTime d)))
      ""
      (str/replace (str pattern) #"'[^']*'|yyyy|YYYY|yy|MMMM|MMM|MM|M|dd|d|EEEE|EEE|E|HH|H|hh|h|mm|ss|a"
                   (fn [tok]
                     (let [h (.getHours d)]
                       (case tok
                         ("yyyy" "YYYY") (str (.getFullYear d))
                         "yy" (pad (mod (.getFullYear d) 100) 2)
                         "MMMM" (name-of {:month "long"})
                         "MMM" (name-of {:month "short"})
                         "MM" (pad (inc (.getMonth d)) 2)
                         "M" (str (inc (.getMonth d)))
                         "dd" (pad (.getDate d) 2)
                         "d" (str (.getDate d))
                         "EEEE" (name-of {:weekday "long"})
                         ("EEE" "E") (name-of {:weekday "short"})
                         "HH" (pad h 2)
                         "H" (str h)
                         "hh" (pad (let [x (mod h 12)] (if (zero? x) 12 x)) 2)
                         "h" (str (let [x (mod h 12)] (if (zero? x) 12 x)))
                         "mm" (pad (.getMinutes d) 2)
                         "ss" (pad (.getSeconds d) 2)
                         "a" (if (< h 12) "AM" "PM")
                         (subs tok 1 (dec (count tok))))))))))

(defn- call [env f args]
  (let [args (if (map? args) args {})
        arg #(value env (get args %))]
    (case f
      "required" (let [x (arg "value")] (not (or (nil? x) (= "" x) (and (coll? x) (empty? x)))))
      "regex" (let [x (arg "value") p (get args "pattern")]
                ;; a value longer than 4 096 code points does not match (the spec; typing's limit)
                (boolean (and (string? x) (nil? (pattern-problem p)) (<= (typing/text-length x) typing/pattern-text-max)
                              (re-find (typing/compile-pattern p) x))))
      "length" (let [n (typing/text-length (show (arg "value"))) lo (num (arg "min")) hi (num (arg "max"))]
                 (and (or (nil? lo) (>= n lo)) (or (nil? hi) (<= n hi))))
      "numeric" (let [n (num (arg "value")) lo (num (arg "min")) hi (num (arg "max"))]
                  (boolean (and n (or (nil? lo) (>= n lo)) (or (nil? hi) (<= n hi)))))
      "email" (boolean (re-matches #"[^\s@]+@[^\s@]+\.[^\s@]+" (show (arg "value"))))
      "and" (every? #(truthy (value env %)) (let [vs (get args "values")] (if (sequential? vs) vs [])))
      "or" (boolean (some #(truthy (value env %)) (let [vs (get args "values")] (if (sequential? vs) vs []))))
      "not" (not (truthy (arg "value")))
      "formatString" (interpolate env (show (arg "value")))
      "formatNumber" (fmt-number env (arg "value") (arg "decimals") (arg "grouping") nil)
      "formatCurrency" (fmt-number env (arg "value") (arg "decimals") (arg "grouping") (show (arg "currency")))
      "formatDate" (fmt-date env (arg "value") (arg "format"))
      "pluralize" (let [n (num (arg "value"))
                        k (cond (nil? n) "other"
                                (and (zero? n) (contains? args "zero")) "zero"
                                :else (.select (js/Intl.PluralRules. (:locale env)) n))]
                    (show (value env (get args k (get args "other")))))
      "@index" (+ (or (:index env) 0) (or (num (arg "offset")) 0))
      ;; anything else — openUrl among them, named inside a formatString — does nothing
      nil)))

(defn value
  "A dynamic value in `env` {:data :scope :index :locale}: a literal, a
   binding {\"@path\"} (relative inside a template), or a call {\"@call\"}."
  [env v]
  (cond
    (and (map? v) (contains? v "@path")) (read-at (:data env) (abs-path (:scope env) (show (get v "@path"))))
    (and (map? v) (contains? v "@call")) (when (< (:depth env 0) 8) (call (update env :depth inc) (get v "@call") (get v "args")))
    :else v))

;; formatString's ${…}: a path, or a call `name(arg:value, …)` whose values are
;; 'quoted' / \"quoted\" text, numbers, true/false, nested ${…} or paths

(defn- close-of
  "Index of the } that closes an expression starting at `i`, or nil."
  [s i]
  (loop [k i depth 0 q nil]
    (when (< k (count s))
      (let [c (.charAt s k)]
        (cond q (recur (inc k) depth (when (not= c q) q))
              (#{"'" "\""} c) (recur (inc k) depth c)
              (= c "{") (recur (inc k) (inc depth) nil)
              (= c "}") (if (zero? depth) k (recur (inc k) (dec depth) nil))
              :else (recur (inc k) depth nil))))))

(defn- split-args [s]
  (loop [k 0 from 0 depth 0 q nil out []]
    (if (>= k (count s))
      (conj out (subs s from))
      (let [c (.charAt s k)]
        (cond q (recur (inc k) from depth (when (not= c q) q) out)
              (#{"'" "\""} c) (recur (inc k) from depth c out)
              (#{"{" "("} c) (recur (inc k) from (inc depth) nil out)
              (#{"}" ")"} c) (recur (inc k) from (dec depth) nil out)
              (and (= c ",") (zero? depth)) (recur (inc k) (inc k) depth nil (conj out (subs s from k)))
              :else (recur (inc k) from depth nil out))))))

(declare expr)

(defn- literal [env s]
  (cond
    (re-matches #"(?s)'.*'|\".*\"" s) (subs s 1 (dec (count s)))
    (re-matches #"-?\d+(\.\d+)?" s) (js/parseFloat s)
    (= "true" s) true
    (= "false" s) false
    (re-matches #"(?s)\$\{.*\}" s) (expr env (subs s 2 (dec (count s))))
    :else (value env {"@path" s})))

(defn- expr [env e]
  (let [e (str/trim e)]
    (if-let [[_ f body] (re-matches #"(?s)([A-Za-z_@][A-Za-z0-9_]*)\((.*)\)" e)]
      (when (< (:depth env 0) 8)
        (call (update env :depth inc) f
              (into {} (for [a (split-args body)
                             :let [[_ k v] (re-matches #"(?s)\s*([A-Za-z_][A-Za-z0-9_]*)\s*:(.*)" a)]
                             :when k]
                         [k (literal env (str/trim v))]))))
      (value env {"@path" e}))))

(defn- interpolate [env s]
  (loop [i 0 out ""]
    (if (>= i (count s))
      out
      (let [c (.charAt s i)]
        (cond
          (and (= c "\\") (= "${" (subs s (inc i) (+ i 3)))) (recur (+ i 3) (str out "${"))
          (and (= c "$") (= "{" (.charAt s (inc i))))
          (if-let [end (close-of s (+ i 2))]
            (recur (inc end) (str out (show (expr env (subs s (+ i 2) end)))))
            (str out (subs s i)))
          :else (recur (inc i) (str out c)))))))

(defn check-errors
  "The messages of a component's failing @checks."
  [env c]
  (for [{cnd "condition" msg "message"} (get c "@checks")
        :let [res (value env cnd)]
        :when (not (truthy res))]
    (or (when (map? res) (get res "message")) msg "")))

;; --- rendering -----------------------------------------------------------------------

(def ^:private icon-names
  {"accountCircle" :person "person" :person "add" :plus "arrowBack" :back "attachFile" :clip
   "calendarToday" :clock "event" :clock "close" :close "delete" :trash "edit" :pencil "help" :question
   "info" :info "error" :info "warning" :info "locationOn" :pin "menu" :burger "search" :search "send" :send
   "settings" :gear "photo" :photo "camera" :camera "stop" :stop "upload" :arrow-up "share" :link})

(def ^:private flex
  {"start" "flex-start" "end" "flex-end" "center" "center" "stretch" "stretch"
   "spaceBetween" "space-between" "spaceAround" "space-around" "spaceEvenly" "space-evenly"})

(defn- binding-path [env v]
  (when (and (map? v) (string? (get v "@path"))) (abs-path (:scope env) (get v "@path"))))

(defn- write!
  "An input's value into the surface's data model at `ptr` — here only."
  [{:keys [store sid]} ptr v]
  (when ptr
    (swap! store (fn [ss] (if (contains? ss sid)
                            (try (-> ss (update-in [sid :data] put-data ptr v) (update-in [sid :touched] (fnil conj #{}) ptr))
                                 (catch :default _ ss))
                            ss)))))

(declare node)

(defn- kids [ctx s env children]
  (if (map? children)
    (let [base (abs-path (:scope env) (get children "path"))
          items (read-at (:data env) base)]
      (for [i (range (min 200 (if (sequential? items) (count items) 0)))]
        (with-meta (node ctx s (assoc env :scope (str base "/" i) :index i) (get children "componentId")) {:key i})))
    (for [id children] (with-meta (node ctx s env id) {:key id}))))

(defn- tabs-view [ctx s env tabs]
  (let [on (r/atom 0)]
    (fn [ctx s env tabs]
      (let [i (min @on (dec (count tabs)))]
        [:div.a2ui-tabs
         [:div.a2ui-tabbar {:role "tablist"}
          (for [[k t] (map-indexed vector tabs)]
            ^{:key k} [:button {:role "tab" :class (when (= k i) "on") :aria-selected (= k i)
                                :on-click #(reset! on k)}
                       (show (value env (get t "title")))])]
         (when (seq tabs) (node ctx s env (get (nth tabs i) "child")))]))))

(defn- label-of
  "What a Button says: its child Text's text, else its action's name."
  [s env c]
  (let [ch (get-in s [:components (get c "child")])]
    (or (when (= "Text" (get ch "component")) (not-empty (show (value env (get ch "text")))))
        (get-in c ["action" "event" "name"]))))

(defn- action-msg [{:keys [sid]} env c]
  (let [{nm "name" ctx "context" um "userMessage"} (get-in c ["action" "event"])]
    {"version" "1.0"
     "action" (cond-> {"name" nm "surfaceId" sid "sourceComponentId" (get c "id")
                       "timestamp" (.toISOString (js/Date.))
                       "context" (into {} (for [[k v] ctx] [k (value env v)]))}
                (some? um) (assoc "userMessage" (show (value env um))))}))

(defn- half-typed
  "The number field of the surface around `el` whose text is no number («5e»):
   its value reads as empty — not what stands on the screen."
  [^js el]
  (some (fn [^js i] (when (.. i -validity -badInput) i)) (array-seq (.querySelectorAll (.closest el ".a2ui") "input"))))

(defn- errors
  "A field's failing @checks, in words — once the user has changed it (an empty
   form does not open on a row of complaints; a Button's own checks still
   keep it disabled)."
  [s env c]
  (when (contains? (:touched s) (binding-path env (get c "value")))
    (for [[i m] (map-indexed vector (check-errors env c)) :when (seq m)]
      ^{:key i} [:span.a2ui-error m])))

(defn- render [ctx s env {kind "component" :as c}]
  (let [v #(value env (get c %))
        label (when (contains? c "label") [:span.a2ui-label (show (v "label"))])]
    (case kind
      "Card" [:div.a2ui-card (node ctx s env (get c "child"))]
      ("Row" "Column" "List")
      [:div {:class (str "a2ui-" (if (or (= "Row" kind) (= "horizontal" (get c "direction"))) "row" "column")
                         (when (= "List" kind) " a2ui-list"))
             :style {:justify-content (flex (get c "justify")) :align-items (flex (get c "align"))}}
       (kids ctx s env (get c "children"))]
      "Tabs" [tabs-view ctx s env (vec (get c "tabs"))]
      "Divider" [:hr {:class (str "a2ui-divider" (when (= "vertical" (get c "axis")) " vertical"))}]
      "Text" [:div {:class (str "a2ui-text" (when (= "caption" (get c "variant")) " a2ui-caption"))} (show (v "text"))]
      "Icon" (when-let [k (icon-names (v "name"))] [icons/icon k "a2ui-icon"])
      "Button" (let [ok? (empty? (check-errors env c))]
                 [:button {:class (case (get c "variant") "primary" "primary a2ui-button" "borderless" "a2ui-button a2ui-borderless" "a2ui-button")
                           :disabled (not ok?)
                           ;; the browser says it at the field, in its own words
                           :on-click #(if-let [^js bad (half-typed (.-currentTarget %))]
                                        (.reportValidity bad)
                                        ((:on-action ctx) (action-msg ctx env c) (label-of s env c)))}
                  (node ctx s env (get c "child"))])
      "TextField" (let [ptr (binding-path env (get c "value"))
                        number? (= "number" (get c "variant"))
                        put #(write! ctx ptr (if-let [n (and number? (num %))] n %))
                        attrs (cond-> {:placeholder (show (v "placeholder"))
                                       :on-change #(put (.. % -target -value))}
                                ptr (assoc :value (show (v "value")))
                                (not ptr) (assoc :default-value (show (v "value"))))]
                    [:label.a2ui-field label
                     (if (= "longText" (get c "variant"))
                       [:textarea (assoc attrs :rows 3)]
                       [:input (assoc attrs :type (case (get c "variant") "number" "number" "obscured" "password" "text"))])
                     (errors s env c)])
      "CheckBox" [:label.a2ui-check
                  [:input {:type "checkbox" :checked (truthy (v "value"))
                           :on-change #(write! ctx (binding-path env (get c "value")) (.. % -target -checked))}]
                  [:span (show (v "label"))]
                  (errors s env c)]
      "ChoicePicker" (let [ptr (binding-path env (get c "value"))
                           cur (let [x (v "value")] (set (if (sequential? x) x (when (string? x) [x]))))
                           many? (= "multipleSelection" (get c "variant"))
                           pick (fn [o] (write! ctx ptr (if many? (vec (if (cur o) (remove #{o} cur) (conj cur o))) [o])))
                           opts (filter map? (get c "options"))]
                       [:div.a2ui-field {:role "group"} label
                        (if (= "chips" (get c "displayStyle"))
                          [:div.a2ui-chips
                           (for [{ov "value" ol "label"} opts]
                             ^{:key ov} [:button {:class (str "chip" (when (cur ov) " on")) :aria-pressed (boolean (cur ov))
                                                  :on-click #(pick ov)}
                                         (show (value env ol))])]
                          (for [{ov "value" ol "label"} opts]
                            ^{:key ov} [:label.a2ui-check
                                        [:input {:type (if many? "checkbox" "radio") :checked (boolean (cur ov))
                                                 :name (str (:sid ctx) "-" (get c "id") (:scope env)) :on-change #(pick ov)}]
                                        [:span (show (value env ol))]]))
                        (errors s env c)])
      "Slider" (let [lo (or (num (get c "min")) 0) hi (or (num (get c "max")) 100)
                     n (get c "steps")
                     cur (or (num (v "value")) lo)]
                 [:label.a2ui-field label
                  [:span.a2ui-slider
                   [:input {:type "range" :min lo :max hi :value cur
                            :step (if (and (number? n) (pos? n)) (/ (- hi lo) n) "any")
                            :on-change #(write! ctx (binding-path env (get c "value")) (js/parseFloat (.. % -target -value)))}]
                   [:span.a2ui-caption (str cur)]]
                  (errors s env c)])
      "DateTimeInput" [:label.a2ui-field label
                       [:input {:type (cond (and (get c "enableDate") (get c "enableTime")) "datetime-local"
                                            (get c "enableTime") "time"
                                            :else "date")
                                :value (show (v "value")) :min (show (v "min")) :max (show (v "max"))
                                :on-change #(write! ctx (binding-path env (get c "value")) (.. % -target -value))}]
                       (errors s env c)]
      "NodeChip" (let [id (show (v "node")) info (when-let [f (:node-info ctx)] (f id))]
                   (if (and info (:open-node ctx))
                     [:button.chip.a2ui-node {:on-click #((:open-node ctx) id) :title id}
                      [:span (:title info)] (when (seq (:type info)) [:span.muted (:type info)])]
                     [:span.a2ui-text id]))
      ;; a conversation the answer found: a tap opens it on its entity (`graph` when another than the open one)
      "ConversationChip" (let [label (show (v "label"))]
                           (if-let [go (:open-conversation ctx)]
                             [:button.chip.a2ui-conv {:on-click #(go (show (v "graph")) (show (v "conversation")))}
                              [icons/icon :chat] [:span label]]
                             [:span.a2ui-text label]))
      ;; no map beside this conversation: no view to build — absent
      "ViewButton" (when-let [build (:build-view ctx)]
                     [:button.a2ui-button.a2ui-view {:on-click #(build (get c "recipe"))}
                      [icons/icon :graph] (show (v "label"))])
      nil)))

(defn- node [ctx s env id]
  (if-let [c (get-in s [:components id])]
    (let [w (get c "weight")
          el (render ctx s env c)]
      (if (and (number? w) el) [:div.a2ui-weight {:style {:flex-grow w}} el] el))
    ;; not (yet) defined: a placeholder, never a crash
    [:span.a2ui-wait "…"]))

(defn surface
  "Surface `sid` of the conversation's surfaces atom `store`, rendered.
   ctx: {:store :sid :locale :on-action (fn [action-msg label]) :node-info
   (fn [id] {:title :type} | nil) :open-node (fn [id]) :open-conversation (fn [graph id])
   :build-view (fn [recipe])}
   — a missing handler leaves its control absent."
  [ctx]
  (when-let [s (get @(:store ctx) (:sid ctx))]
    [:div.a2ui {:role "group"}
     (node ctx s {:data (:data s) :locale (or (:locale ctx) "en")} "root")]))
