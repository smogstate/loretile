(ns loretile.llm
  "The model, through the Loretile server: every call goes to its api/llm or
   api/embed, which hold the gateway and its token — this browser never sees
   a key or a provider. index.html carries <meta name=\"loretile-backend\"
   content=\"{:shape … :model … :embed-model …}\">, written by the server:
   which shape the calls take (:anthropic or :openai-compat) and the names
   of its models. A call names only its TASK (`tasks`); with several
   providers the meta's :tasks says each task's shape, reply cap and tools,
   and the server picks the provider and model (loretile.server.llm-route).
   A sitting may be put on ONE model (`/model`, `choice`): its calls then
   name that provider and model too, which the server checks against the
   providers' live lists (api/llm/models) — the browser holds only those
   names and each provider's shape (the meta's :providers), never a url or
   a key."
  (:require [cljs.reader :as reader]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.i18n :refer [t]]))

(defonce backend
  ;; absent: the page was not served by the Loretile server (the app shows so)
  (some-> (js/document.querySelector "meta[name=loretile-backend]")
          (.getAttribute "content")
          reader/read-string))

(defn config []
  (cond-> (assoc (select-keys backend [:shape :model :max-output]) :url "api/llm")
    (:embed-model backend) (assoc :embed-url "api/embed" :embed-model (:embed-model backend))))

(def tasks
  "The jobs a model call is for — the server's [:llm :tasks] keys
   (loretile.server.llm-route/tasks): what a person types to the assistant,
   a document read into a graph, an ontology designed (a document read into
   one, the interview, gaps, probe), the assistant in a conversation, course
   drafts (targets, exercises, questions), the tutor, a conversation's summary."
  [:chat :extract :design :conversation :course :tutor :summary])

(defn task-route
  "Task `task`'s {:shape :max-output :native-tools} (and, for Settings,
   :provider :model) by the server's per-task map: the meta's :tasks entry
   when the server has several routes, else the one provider's."
  [task]
  (if-let [ts (:tasks backend)]
    (or (get ts task) (get ts :default))
    (select-keys backend [:shape :model :max-output :native-tools])))

;; the open sitting's own model, {:provider :model :name?} — nil: per task.
;; Kept with the sitting (chat/slice), so a new conversation starts without one
(defonce choice (r/atom nil))
;; the server's api/llm/models as last read: [{:provider :model :name?}]
(defonce catalogue (r/atom nil))

(def outside-sitting
  "The tasks no sitting runs — the learner's tutor and guide, the assistant
   in a conversation: a sitting's model never reaches them."
  #{:tutor :conversation})

(defn choice-label "«provider · model»" [c] (str (:provider c) " · " (:model c)))

(defn- chosen [task]
  (when-let [c (when-not (outside-sitting task) @choice)]
    (merge {:shape :openai-compat} (get-in backend [:providers (:provider c)]) (select-keys c [:provider :model]))))

(defn route
  "Task `task`'s {:shape :max-output :native-tools :provider :model}: the
   sitting's chosen model's provider when one is chosen, else `task-route`."
  [task]
  (or (chosen task) (task-route task)))

(defn ready? "Does the server name a model?" [] (boolean (or (:model backend) (:model (task-route :default)))))

(defn choosable? "May a sitting be put on a model of its own?" [] (boolean (and (ready?) (seq (:providers backend)))))

(defn models!
  "Promise of the models a sitting may be put on (the server's api/llm/models,
   kept in `catalogue`), nil when they cannot be read."
  []
  (-> (js/fetch "api/llm/models" #js {:method "POST"})
      (p/then #(when (.-ok %) (.json %)))
      (p/then (fn [j] (let [ms (some-> j (js->clj :keywordize-keys true) :models vec)]
                        (when ms (reset! catalogue ms))
                        ms)))
      (p/catch (constantly nil))))

(defn context-tokens
  "How many tokens of conversation a turn may carry ([:llm :context-tokens])."
  []
  (or (:context-tokens backend) 64000))

(defn compact-at
  "The share of `context-tokens` past which the conversation is compacted
   ([:llm :compact-at])."
  []
  (or (:compact-at backend) 0.7))

(defn- parse-json [s] (js->clj (js/JSON.parse s) :keywordize-keys true))

;; --- the token budget: caps day one, fail closed (Ethics; review 2026-10-02 #7) ---
;; The key is the user's, so is the bill: every reply is capped, a day's
;; tokens are counted on this device, and a call that could cross the budget
;; is refused BEFORE it is sent. Counted from what providers report; where a
;; provider reports nothing, ~3 characters per token (Cyrillic runs dense).
;; A record that cannot be read refuses every call until Settings or the
;; next UTC day repairs it; in-flight calls hold a reservation of their
;; worst case, so parallel calls cannot each be admitted against the same room.

(def max-reply-tokens 4096)
(def default-daily-tokens
  ;; about one evening of heavy authoring: a 100-page document read in parts
  ;; plus links, drafts and tutoring
  400000)

(def ^:private budget-key "loretile-llm-budget")
(def ^:private usage-key "loretile-llm-usage")

(defn- read-ls
  "::absent when the key is missing, ::corrupt when it cannot be read."
  [k]
  (try (if-some [s (js/localStorage.getItem k)] (reader/read-string s) ::absent)
       (catch :default _ ::corrupt)))
(defn- write-ls! [k v] (try (js/localStorage.setItem k (pr-str v)) true (catch :default _ false)))

(defn daily-budget
  "Absent → the default; present but not a positive count → nil, which
   refuses every call until a budget is saved (fail closed)."
  []
  (let [b (read-ls budget-key)] (cond (= b ::absent) default-daily-tokens (pos-int? b) b)))
(defn set-daily-budget! [n] (when (pos-int? n) (write-ls! budget-key n)))

(defn- today [] (.slice (.toISOString (js/Date.)) 0 10))

(defn usage
  "{:day :tokens :calls} for today; a new day starts at zero. A record that
   cannot be read, or whose counts are not counts, is today's budget fully
   spent (:corrupt true). An unreadable one is rewritten as today's, so the
   next UTC day starts clean."
  []
  (let [u (read-ls usage-key) d (today) fresh {:day d :tokens 0 :calls 0}]
    (cond
      (= u ::absent) fresh
      (and (map? u) (string? (:day u)) (not= (:day u) d)) fresh
      (and (map? u) (nat-int? (:tokens u)) (nat-int? (:calls u))) u
      :else (do (when-not (and (map? u) (= (:day u) d))
                  (write-ls! usage-key {:day d :tokens :corrupt :calls 0}))
                (assoc fresh :corrupt true)))))

;; tokens spent that storage refused to record (a full localStorage): they
;; count against the budget, and no call is admitted until they are written
;; — the budget failed OPEN here before (review 2026-10-16 A11)
(defonce ^:private unwritten (atom 0))

(defn- spend! [tokens]
  (let [u (usage) n (+ tokens @unwritten)]
    (when-not (:corrupt u)
      (if (write-ls! usage-key (cond-> (update u :tokens + n) (pos? tokens) (update :calls inc)))
        (reset! unwritten 0)
        (reset! unwritten n)))))

(defn estimate "About how many tokens these texts are (~3 characters per token)." [& texts] (js/Math.ceil (/ (reduce + (map #(count (str %)) texts)) 3)))

;; worst cases of calls admitted and not yet ended
(defonce ^:private reserved (atom 0))

(defn- admit
  "nil when a call costing up to `worst` tokens fits today's budget beside
   the calls still in flight — and `worst` is then reserved, to be released
   by the caller when the call ends — else the refusal, a rejected promise,
   before anything is sent."
  [worst]
  (when (pos? @unwritten) (spend! 0))
  (let [{:keys [tokens corrupt]} (usage) budget (daily-budget) used (+ tokens @reserved @unwritten)]
    (cond
      (or corrupt (nil? budget))
      (p/rejected (ex-info (t :ui/budget-corrupt) {:budget true}))
      (pos? @unwritten)
      (p/rejected (ex-info (t :ui/budget-unrecorded) {:budget true}))
      (> (+ used worst) budget)
      (p/rejected (ex-info (t :ui/budget-spent {"{used}" used "{budget}" budget}) {:budget true}))
      :else (do (swap! reserved + worst) nil))))

(defn left-today
  "Tokens left of today's budget beside the calls in flight — what a long
   document's reading is weighed against before it starts; nil when the
   record cannot be read (every call is refused then)."
  []
  (let [{:keys [tokens corrupt]} (usage) budget (daily-budget)]
    (when-not (or corrupt (nil? budget))
      (max 0 (- budget tokens @reserved @unwritten)))))

;; a call that never answers would hold the assistant busy for good: the
;; server gives up on its gateway at [:llm :timeout-ms] (5 min by default),
;; this is the browser's own backstop past it
(def ^:private call-timeout-ms 600000)

(defn embeddings? [] (boolean (:embed-model backend)))

(defn embed-model
  "The model behind the vectors — part of their cache key."
  []
  (:embed-model backend))

(defn embed!
  "texts → promise of vectors from the server's api/embed (OpenAI-shaped).
   ponytail: batches of 50 in parallel; sequential if the server rate-limits.
   Inside the token budget like every call; a failed batch still counts its
   input estimate."
  [texts]
  (let [batches (partition-all 50 texts)
        ests (map #(apply estimate %) batches)]
  (or (admit (reduce + ests))
  (let [{:keys [embed-url embed-model]} (config)
        one (fn [batch est]
              (let [n (atom est)]
              (-> (js/fetch embed-url
                            (clj->js {:method "POST"
                                      :headers {"content-type" "application/json"}
                                      :signal (js/AbortSignal.timeout call-timeout-ms)
                                      :body (js/JSON.stringify (clj->js {:model embed-model :input batch}))}))
                  (p/then (fn [r] (if (.-ok r)
                                    (.text r)
                                    (p/rejected (ex-info "embed error" {:status (.-status r)})))))
                  (p/then (fn [txt]
                            (let [resp (parse-json txt)]
                              (some->> (get-in resp [:usage :total_tokens]) (reset! n))
                              (->> (:data resp) (sort-by :index) (mapv :embedding)))))
                  (p/finally (fn [_ _] (swap! reserved - est) (spend! @n))))))]
    (p/let [parts (p/all (map one batches ests))]
      (vec (apply concat parts)))))))

(defn long-reply-cap
  "The reply cap for a call that may need a long answer — an intake part,
   one node per entity of a dense document: the provider's :max-output,
   else max-reply-tokens. A 48k-char process document needed 7.5–9.3k
   tokens per 20k-char part (business dogfood 2026-10-15); at 4096 it is
   read in 32 small parts, at 16k in 3. A provider that still cuts the
   reply short gets the part read again in halves (chat/send!)."
  [& [task]]
  (or (:max-output (route task)) max-reply-tokens))

(defn native-tools?
  "Does the server's model take native tool calls? Unless the operator says
   it does not ([:llm :native-tools] false): then the assistant asks for its
   reads in the reply's text (loretile.tools). Per `task` when the server
   routes tasks to several providers."
  [& [task]]
  (not (false? (:native-tools (route task)))))

;; A conversation is a list of TURNS, provider-neutral:
;;   {:role :user :text s}
;;   {:role :assistant :text s :calls [{:id :name :args} …]}
;;   {:role :results :results [{:id :result} …]}   — one answer per call
;; `wire` writes them in the server's shape; a tool is {:name :doc :schema}.

(defn- wire [shape system turns tools]
  (case shape
    :anthropic
    (cond-> {:system system
             :messages (for [{:keys [role text calls results]} turns]
                         (case role
                           :user {:role "user" :content text}
                           :assistant {:role "assistant"
                                       :content (concat (when (seq text) [{:type "text" :text text}])
                                                        (for [{:keys [id name args]} calls]
                                                          {:type "tool_use" :id id :name name :input (or args {})}))}
                           :results {:role "user"
                                     :content (for [{:keys [id result]} results]
                                                {:type "tool_result" :tool_use_id id :content (str result)})}))}
      (seq tools) (assoc :tools (for [{:keys [name doc schema]} tools] {:name name :description doc :input_schema schema})))
    (cond-> {:messages (cons {:role "system" :content system}
                             (mapcat (fn [{:keys [role text calls results]}]
                                       (case role
                                         :user [{:role "user" :content text}]
                                         :assistant [(cond-> {:role "assistant" :content (when (seq text) text)}
                                                       (seq calls) (assoc :tool_calls
                                                                          (for [{:keys [id name args]} calls]
                                                                            {:id id :type "function"
                                                                             :function {:name name :arguments (js/JSON.stringify (clj->js (or args {})))}})))]
                                         :results (for [{:keys [id result]} results]
                                                    {:role "tool" :tool_call_id id :content (str result)})))
                                     turns))}
      (seq tools) (assoc :tools (for [{:keys [name doc schema]} tools]
                                  {:type "function" :function {:name name :description doc :parameters schema}})))))

(defn- answer
  "The provider's reply → {:text :calls [{:id :name :args}]}."
  [shape resp]
  (case shape
    :anthropic {:text (->> (:content resp) (filter #(= "text" (:type %))) (map :text) (apply str))
                :calls (vec (for [b (:content resp) :when (= "tool_use" (:type b))]
                              {:id (:id b) :name (:name b) :args (or (:input b) {})}))}
    (let [m (-> resp :choices first :message)]
      {:text (str (:content m))
       :calls (vec (for [{:keys [id function]} (:tool_calls m)]
                     {:id id :name (:name function)
                      :args (or (try (js->clj (js/JSON.parse (:arguments function)) :keywordize-keys true)
                                     (catch :default _ nil))
                                {})}))})))

(defn joined
  "Turns with neighbours of one role (and no calls or results) joined into
   one — a provider wants user and assistant turns in alternation."
  [turns]
  (reduce (fn [acc {:keys [role text calls results] :as tu}]
            (let [l (peek acc)]
              (if (and l (= role (:role l)) (#{:user :assistant} role)
                       (empty? calls) (empty? results) (empty? (:calls l)))
                (conj (pop acc) (assoc l :text (str (:text l) "\n\n" text)))
                (conj acc tu))))
          [] turns))

(defn- turn-texts [{:keys [text calls results]}]
  (concat [text] (map #(js/JSON.stringify (clj->js (:args %))) calls) (map :result results)))

(defn- server-refusal
  "The server's own refusal ([:llm :daily-tokens], loretile.server.llm-cap) in
   this person's words — its body names a code — else nil."
  [txt]
  (case (:error (try (parse-json txt) (catch :default _ nil)))
    "llm-daily-cap" (ex-info (t :ui/server-cap-spent) {:budget true :server true})
    "llm-cap-unreadable" (ex-info (t :ui/server-cap-unreadable) {:budget true :server true})
    nil))

(defn server-usage
  "Promise of today's server cap {:used :cap :resets}, or nil — no cap set,
   or none known."
  []
  (-> (js/fetch "api/llm/usage" #js {:method "POST"})
      (p/then #(when (.-ok %) (.json %)))
      (p/then #(let [u (js->clj % :keywordize-keys true)] (when (:cap u) u)))
      (p/catch (constantly nil))))

(defn ask!
  "system + turns (+ `tools` the model may call natively) → promise of
   {:text :calls}, through the server's api/llm in the shape it names for
   `task` (one of `tasks`; none: :default) — the body names the task, never
   a model or provider: the server picks them. Every
   reply is capped at `max-reply-tokens` (`max-tokens` lowers it for one
   call); a call that could cross today's budget is refused before it is
   sent; one that fails, is aborted or cannot be parsed still counts its
   prompt."
  [system turns {:keys [max-tokens tools task]}]
  (let [cap (or max-tokens max-reply-tokens)
        texts (cons system (concat (mapcat turn-texts turns) (when (seq tools) [(js/JSON.stringify (clj->js tools))])))
        prompt (apply estimate texts) worst (+ prompt cap)]
  (or (admit worst)
  (let [ch (chosen task)
        {:keys [shape]} (route task)
        n (atom prompt)
        headers (cond-> {"content-type" "application/json"} (= :anthropic shape) (assoc "anthropic-version" "2023-06-01"))
        body (cond-> (merge {:task (name (or task :default)) :max_tokens cap} (wire shape system turns tools))
               ch (assoc :choice (select-keys ch [:provider :model])))]
    (-> (js/fetch "api/llm" (clj->js {:method "POST"
                                :headers headers
                                :signal (js/AbortSignal.timeout call-timeout-ms)
                                :body (js/JSON.stringify (clj->js body))}))
        (p/then (fn [r] (if (.-ok r)
                          (.text r)
                          (p/let [txt (p/catch (.text r) (constantly ""))]
                            (p/rejected (or (when-let [e (server-refusal txt)] (reset! n 0) e)
                                            ;; the chosen model is no longer offered: back on automatic, and said —
                                            ;; never another model in its place
                                            (when (and ch (= 400 (.-status r)) (re-find #"llm-choice-not-offered" txt))
                                              (reset! n 0)
                                              (when (= (select-keys ch [:provider :model]) (select-keys @choice [:provider :model])) (reset! choice nil))
                                              (ex-info (t :chat/model-gone {"{model}" (choice-label ch)}) {:choice-gone true}))
                                            (ex-info "LLM error" {:status (.-status r)})))))))
        (p/then (fn [txt]
                  (let [resp (parse-json txt)
                        a (answer shape resp)
                        {:keys [input_tokens output_tokens prompt_tokens completion_tokens total_tokens]} (:usage resp)]
                    (reset! n (or total_tokens
                                  (when (or input_tokens output_tokens) (+ (or input_tokens 0) (or output_tokens 0)))
                                  (when (or prompt_tokens completion_tokens) (+ (or prompt_tokens 0) (or completion_tokens 0)))
                                  (apply estimate (concat texts (turn-texts a)))))
                    a)))
        (p/finally (fn [_ _] (swap! reserved - worst) (spend! @n))))))))

(defn chat!
  "system+user → promise of raw text (`ask!` with one user turn, no tools)."
  ([system user] (chat! system user nil))
  ([system user opts] (p/then (ask! system [{:role :user :text user}] opts) :text)))
