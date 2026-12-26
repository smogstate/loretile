(ns loretile.llm-wire
  "An AI model call's body as the provider takes it, and its reply as we
   read it, in both shapes (:anthropic, else OpenAI's chat completions) — one
   code for the browser (loretile.llm) and the server (main/model-ask!). Pure.

   A conversation is a list of TURNS, provider-neutral:
     {:role :user :text s}
     {:role :assistant :text s :calls [{:id :name :args} …]}
     {:role :results :results [{:id :result} …]}   — one answer per call
   A tool is its declaration's {:name :doc :input} (loretile.tool-specs)."
  #?(:clj (:require [clojure.data.json :as json])))

(defn- write [v]
  #?(:cljs (js/JSON.stringify (clj->js v))
     :clj (json/write-str v :escape-unicode false :escape-slash false)))

(defn- parse [s]
  (try #?(:cljs (js->clj (js/JSON.parse s) :keywordize-keys true)
          :clj (json/read-str s :key-fn keyword))
       (catch #?(:cljs :default :clj Exception) _ nil)))

(defn estimate
  "About how many tokens these texts are (~3 characters per token)."
  [& texts]
  (quot (+ (reduce + (map #(count (str %)) texts)) 2) 3))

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

(defn wire
  "The system text, the `turns` and the `tools` in `shape`: the request
   body's :system, :messages and :tools."
  [shape system turns tools]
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
      (seq tools) (assoc :tools (for [{:keys [name doc input]} tools] {:name name :description doc :input_schema input})))
    (cond-> {:messages (cons {:role "system" :content system}
                             (mapcat (fn [{:keys [role text calls results]}]
                                       (case role
                                         :user [{:role "user" :content text}]
                                         :assistant [(cond-> {:role "assistant" :content (when (seq text) text)}
                                                       (seq calls) (assoc :tool_calls
                                                                          (for [{:keys [id name args]} calls]
                                                                            {:id id :type "function"
                                                                             :function {:name name :arguments (write (or args {}))}})))]
                                         :results (for [{:keys [id result]} results]
                                                    {:role "tool" :tool_call_id id :content (str result)})))
                                     turns))}
      (seq tools) (assoc :tools (for [{:keys [name doc input]} tools]
                                  {:type "function" :function {:name name :description doc :parameters input}})))))

(defn answer
  "The provider's reply (its JSON, keywordized) → {:text :calls [{:id :name :args}]}."
  [shape resp]
  (case shape
    :anthropic {:text (->> (:content resp) (filter #(= "text" (:type %))) (map :text) (apply str))
                :calls (vec (for [b (:content resp) :when (= "tool_use" (:type b))]
                              {:id (:id b) :name (:name b) :args (or (:input b) {})}))}
    (let [m (-> resp :choices first :message)]
      {:text (str (:content m))
       :calls (vec (for [{:keys [id function]} (:tool_calls m)]
                     {:id id :name (:name function) :args (or (parse (:arguments function)) {})}))})))
