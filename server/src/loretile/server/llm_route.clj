(ns loretile.server.llm-route
  "Which provider and model serve a model call: the browser names only the
   TASK (`task` in the api/llm body, wiki/Code.md § Token budget), the
   operator's [:llm :tasks] names its provider and model, [:llm :providers]
   (over the presets below) where and how that provider is reached. An
   unknown task, or none, is :default. The single-provider keys ([:llm :url]
   :shape :model :token …) are the provider \"default\" and the :default
   task's route, so a config without providers or tasks works as before."
  (:require [clojure.string :as str]))

(def presets
  "Known providers: the operator names one and gives its key."
  {"anthropic" {:url "https://api.anthropic.com/v1/messages" :shape :anthropic :auth-header "x-api-key" :auth-prefix ""}
   "openrouter" {:url "https://openrouter.ai/api/v1/chat/completions" :shape :openai-compat}
   ;; Moonshot's international platform (platform.moonshot.ai); mainland China: api.moonshot.cn
   "kimi" {:url "https://api.moonshot.ai/v1/chat/completions" :shape :openai-compat}})

(def tasks
  "The jobs the app asks a model for (llm/ask!'s :task) — a closed list, so
   the operator's map and the Settings page name the same ones."
  [:chat :extract :design :conversation :course :tutor :summary])

(defn- legacy
  "The single-provider keys as the provider \"default\"."
  [llm]
  (assoc (select-keys llm [:url :shape :auth-header :auth-prefix :native-tools :max-output :timeout-ms]) :legacy true))

(defn provider
  "Provider `pname`'s settings in `llm` (the config's [:llm …]): the preset,
   then the operator's entry; header, prefix, tools and timeout defaulting to
   the single-provider keys'. nil for a name nothing declares."
  [llm pname]
  (let [pname (name pname)]
    (if (= pname "default")
      (legacy llm)
      (let [p (merge (get presets pname) (get-in llm [:providers pname]))]
        (when (:url p)
          (merge {:shape :openai-compat :auth-header "Authorization" :auth-prefix "Bearer "
                  :native-tools true :timeout-ms (:timeout-ms llm)}
                 p))))))

(defn task-of
  "The task a request names → one of `tasks` the config maps, else :default."
  [llm t]
  (let [k (some-> t name keyword)]
    (if (and k (get-in llm [:tasks k])) k :default)))

(defn route
  "Task `t` (a name, or nil) → {:task :provider :model + the provider's
   settings}. The :default task is [:llm :tasks :default], else the
   single-provider keys'."
  [llm t]
  (let [k (task-of llm t)
        {pname :provider model :model} (or (get-in llm [:tasks k])
                                           {:provider "default" :model (:model llm)})
        pname (name (or pname "default"))]
    (assoc (provider llm pname) :task k :provider pname :model model)))

(defn providers-used
  "The names of the providers some task routes to (the default's included)."
  [llm]
  (distinct (map #(:provider (route llm %)) (cons :default (keys (:tasks llm))))))

(defn problems
  "What is wrong with [:llm :tasks] and [:llm :providers] (strings naming
   paths, never a value): a task routed to a provider nothing declares, or
   to a named provider without its key."
  [llm]
  (concat
   (for [[k {p :provider m :model}] (:tasks llm)
         :let [pn (some-> p name)]
         problem [(when-not (and pn (or (= pn "default") (provider llm pn)))
                    (str "[:llm :tasks " k " :provider] names no provider with a url (a preset: " (str/join ", " (sort (keys presets))) ", or one in [:llm :providers])"))
                  (when-not (or (string? m) (and (= pn "default") (nil? m)))
                    (str "[:llm :tasks " k " :model] must be the model's id"))
                  ;; at start, not at the first call: a named provider a task uses without its key
                  (when (and pn (not= pn "default") (provider llm pn) (str/blank? (:token (provider llm pn))))
                    (str "provider " pn " (for [:llm :tasks " k "]) has no key: LLM_KEYS {\"" pn "\": …}, LLM_PROVIDER_" (str/upper-case (str/replace pn "-" "_")) "_TOKEN or [:llm :providers \"" pn "\" :token]"))]
         :when problem]
     problem)))

(defn with-tokens
  "`llm` with each provider's token filled: [:llm :keys] (LLM_KEYS, a JSON
   map name → key) over the file's, LLM_PROVIDER_<NAME>_TOKEN in `env` over
   both; provider names as strings, task names as keywords."
  [llm env]
  (let [from-env (for [[k v] env :let [[_ n] (re-matches #"LLM_PROVIDER_(.+)_TOKEN" k)] :when (and n (not (str/blank? v)))]
                   [(str/replace (str/lower-case n) "_" "-") v])]
    (reduce (fn [l [n tok]] (assoc-in l [:providers (name n) :token] tok))
            ;; names as the routes read them: providers by string, tasks by keyword
            (-> llm
                (update :providers #(into {} (map (fn [[k v]] [(name k) v])) %))
                (update :tasks #(not-empty (into {} (map (fn [[k v]] [(keyword (name k)) v])) %))))
            (concat (:keys llm) from-env))))

(defn browser-tasks
  "What the browser may know of the routes: each task's shape, reply cap and
   tools, and — to show in Settings — its provider's name and model; never a
   url or a key. nil while one provider serves every task (nothing to show)."
  [llm]
  (when (or (seq (:tasks llm)) (> (count (providers-used llm)) 1))
    (into {} (for [t (cons :default tasks)
                   :let [{:keys [shape max-output native-tools provider model]} (route llm t)]]
               [t (cond-> {:shape shape :provider provider :model model}
                    max-output (assoc :max-output max-output)
                    (false? native-tools) (assoc :native-tools false))]))))
