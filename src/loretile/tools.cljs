(ns loretile.tools
  "The tool registry — the assistant's hands (wiki/Assistant.md, the
   kintale.tools shape). A tool is ONE map {:name :doc :args :confirm
   :handler}; everything the model and the chat need — the prompt block, the
   dispatcher — is DERIVED from the registry, so adding a tool is adding one
   map, never edits across prompt and chat.

   Confirm classes keep the covenant «nothing lands unreviewed»:
     :auto   — pure reads: run immediately, the result goes back to the model
               in a bounded look-don't-touch loop; the view tools too — they
               change only what the map shows (a draft, undone by Back), never
               the graph (wiki/Views.md § The assistant)
     :card   — writes: the ordinary proposal cards (the intake's own JSON)
     :action — moves or runs something, behind a one-tap card: the model
               proposes it in \"actions\", the user taps, only then it runs

   The graph's reads are the SERVER's: the read tools its MCP offers
   (POST api/graph/tools — the whole graph, a big one read in SQL parts),
   listed once per graph beside the browser's own (the map, the scene, the
   learner, this device's graphs), one list for the model. Calls are the
   provider's native tool calls; a model without them
   ([:llm :native-tools] false) writes our JSON in its reply
   ({\"tools\": [{\"name\" …}]}) and gets the same hands.

   Handlers are (fn [ctx args] -> string): ctx {:kg :graph-id :results?};
   the string is what the model reads. `:results` is the caller's store of
   big results (loretile.handles, an atom): a sitting's own, else a fresh
   one per `converse!` — never shared between sittings, conversations or
   graphs. Tool definitions live in loretile.tool-defs,
   loaded at boot (they need the learner loop, which needs the chat)."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.i18n :refer [t] :as i18n]
            [loretile.handles :as handles]
            [loretile.llm :as llm]
            [loretile.scene :as scene]
            [loretile.sync :as sync]))

(defonce ^:private registry (atom {}))

;; RESULTS AS HANDLES (loretile.handles): a caller's big results, in memory
;; only — never in the sitting's localStorage. The STORE is the caller's
;; (ctx :results, an atom): the chat gives each sitting its own, every other
;; `converse!` gets a fresh one; each entry names its graph.
(defn results-store "A new, empty store of big results." [] (atom handles/empty-store))
(defn- kept-result!
  "A call's result as the model reads it: whole, or a handle's preview kept in ctx's store."
  [{:keys [results graph-id]} name args r]
  (let [out (volatile! nil)]
    (swap! results (fn [st] (let [[st2 txt] (handles/kept st graph-id name args r)] (vreset! out txt) st2)))
    @out))

(defn- handles-here?
  "May this call read big results back (`result`, `result-find`)? Only where
   its `:allowed` names the tool, never a tutor's (`:fence`)."
  [{:keys [allowed fence]} name]
  (and (not fence) (or (nil? allowed) (contains? allowed name))))

;; the round of reads in flight, [{:name :args} …]: the chat's working line
;; names them while they run (the Wisp way: what it is doing, not «thinking»)
(defonce running (r/atom nil))

(defn trace-text
  "A call in words: the tool's label (`:ui/tool-<name>`, else its name) and
   what it was asked about — a query, a node, the ends of a path."
  [name args]
  (let [a (or args {}) cut #(let [s (str %)] (if (> (count s) 48) (str (subs s 0 47) "…") s))
        about (cond
                (and (:from a) (:to a)) (str (:from a) " → " (:to a))
                :else (some (fn [k] (let [v (get a k)]
                                      (cond (and (string? v) (seq v)) v
                                            (and (sequential? v) (seq v)) (str/join ", " (take 3 v)))))
                            [:query :q :node :nodes :hub :view :title :type :id :topic :relation]))]
    (str (i18n/enum-label "tool" name) (when about (str " · " (cut about))))))

(defn working
  "The line under the chat while the assistant works: a pulsing mark and what
   it is doing — the reads of this round, else `idle` (a :chat/… key)."
  [idle]
  (let [now @running]
    [:div.msg.msg-work {:role "status"}
     [:span.work-dot]
     (if (seq now)
       (t :chat/tool-running {"{tools}" (str/join "; " (map #(trace-text (:name %) (:args %)) now))})
       (t idle))]))

(def max-hops
  ;; look-don't-touch: at most 30 rounds of reads before the model must answer
  ;; (two, then four, were too few for walks over a big graph — Denis 2026-12-04);
  ;; every round is a model call: the daily token budget (llm/admit) bounds the cost
  30)

(defn- hop-note
  "What the model is told as its rounds run out: the request whose calls are
   the last to run, and the one after it, which must answer."
  [hop]
  (cond
    ;; i18n-ignore
    (= hop (dec max-hops)) "\n\nПОСЛЕДНИЙ КРУГ ПОИСКА: это последняя возможность посмотреть — вызовы, сделанные сейчас, последние; получив их результаты, отвечай сразу тем, что найдено."
    ;; i18n-ignore
    (>= hop max-hops) "\n\nКРУГИ ПОИСКА ИСЧЕРПАНЫ: инструменты больше не вызываются. Ответь сейчас тем, что уже найдено, — не проси новых вызовов."
    :else ""))

(def max-calls
  ;; per round — a model asking for twenty lookups is not reading, it is crawling
  4)

(defn register! [{:keys [name] :as tool}]
  (swap! registry assoc name tool))

(defn tools [] (sort-by :name (vals @registry)))

(defn- reads [] (filter #(= :auto (:confirm %)) (tools)))
(defn- actions [] (filter #(= :action (:confirm %)) (tools)))

(defn- tool-lines [ts]
  (str/join "\n" (for [{:keys [name args doc]} ts]
                   (str "- " name " " (js/JSON.stringify (clj->js args)) " — " doc))))

(defn prompt-block
  "The ACTIONS this caller may propose, as the model sees them — derived,
   never hand-written; the read tools are `converse!`'s (native tools, or
   listed in the prompt). `acts` = the actions it may propose (default: all
   when `only` — its reads — is absent, none when it is given)."
  [& [{:keys [only acts]}]]
  (when-let [as (seq (cond->> (actions)
                       (or only acts) (filter #((or acts #{}) (:name %)))))]
    (str
     ;; i18n-ignore
     "\n\nДЕЙСТВИЯ (пользователь подтверждает одним нажатием). Чтобы предложить перейти куда-то или запустить что-то, "
     ;; i18n-ignore
     "добавь в ответ \"actions\":[{\"name\":\"…\",\"args\":{…}}]. Сам ничего не запускай.\n"
     (tool-lines as))))

;; --- the read tools: the server's graph reads, the browser's own ----------------------
;; A read that only needs the graph runs on the server, through the tools its
;; MCP offers (POST api/graph/tools — the whole graph, a big one read in SQL
;; parts); a read of what only this browser knows (the map, the scene, the
;; learner, this device's graphs) runs here.

(defonce ^:private server-lists (atom {}))   ; gid → promise of the server's read tools

(defn- server-reads
  "The graph read tools the server runs for graph `gid`, listed once:
   [{:name :doc :args :schema :server? true}], nil when it does not answer."
  [gid]
  (when gid
    (or (get @server-lists gid)
        (let [pr (-> (sync/graph-op "tools" {:graph gid})
                     (p/then (fn [txt]
                               (vec (for [{:keys [name description inputSchema]} (js->clj (js/JSON.parse txt) :keywordize-keys true)]
                                      {:name name :doc description :schema inputSchema :server? true
                                       :args (into {} (for [[k v] (:properties inputSchema)] [k (or (:description v) (:type v) "")]))}))))
                     (p/catch (fn [_] (swap! server-lists dissoc gid) nil)))]
          (swap! server-lists assoc gid pr)
          pr))))

(defn- schema-of
  "A browser tool's example :args → the JSON schema a native call takes."
  [args]
  {:type "object"
   :properties (into {} (for [[k v] args]
                          [(name k) (cond
                                      (string? v) {:type "string" :description v}
                                      (number? v) {:type "number" :description (str "e.g. " v)}
                                      (boolean? v) {:type "boolean"}
                                      (sequential? v) {:type "array" :items {:type "string"} :description (str/join ", " v)}
                                      :else {:type "object" :description (js/JSON.stringify (clj->js v))})]))})

(defn- offered
  "The read tools this call may use (`:allowed` in ctx), one list: the
   server's graph reads, and the browser's for the rest. A tutor's `:fence`
   keeps every read here — what a learner of its course may read is decided
   by the browser."
  [{:keys [allowed fence graph-id] :as ctx}]
  (p/let [srv (when-not fence (server-reads graph-id))]
    (let [ok? #(or (nil? allowed) (allowed (:name %)))
          srv (filter ok? srv)
          here (set (map :name srv))]
      (vec (sort-by :name (concat srv (for [t (reads) :when (and (ok? t) (not (here (:name t))))]
                                        (assoc (select-keys t [:name :doc :args]) :schema (schema-of (:args t))))
                                  ;; a big result's handle is read back where the caller allows it — never a tutor's fenced reads (small, the browser's)
                                  (for [{:keys [name description inputSchema]} handles/tools :when (handles-here? ctx name)]
                                    {:name name :doc description :schema inputSchema
                                     :args (into {} (for [[k v] (:properties inputSchema)] [k (or (:description v) (:type v) "")]))})))))))

(defn- reads-block
  "The read tools in the prompt: a word on using them (native calls), or —
   for a model without native calls — the whole list and our JSON way."
  [offer native?]
  (when (seq offer)
    (if native?
      ;; i18n-ignore
      (str "\n\nИНСТРУМЕНТЫ (граф они не меняют). Если, чтобы ответить или не дублировать, нужно посмотреть в базу — вызови их (не больше " max-calls " за раз): получишь результаты и ответишь. Не выдумывай того, что можно посмотреть.")
      (str
       ;; i18n-ignore
       "\n\nИНСТРУМЕНТЫ (граф они не меняют). Если, чтобы ответить или не дублировать, нужно посмотреть в базу — "
       ;; i18n-ignore
       "верни ТОЛЬКО {\"tools\":[{\"name\":\"…\",\"args\":{…}}]} (не больше " max-calls " вызовов) и ничего больше: "
       ;; i18n-ignore
       "получишь результаты и ответишь. Не выдумывай того, что можно посмотреть.\n"
       (tool-lines offer)))))

(defn- with-view
  "A conversation read scoped to the VIEW: the map's node ids go with it —
   the server cannot know what this map shows (with none on: the graph)."
  [name args]
  (let [ids (when (and (#{"list-conversations" "search-conversations"} name)
                       (= "view" (or (:scope args) (get args "scope"))))
              (get (scene/info) "ids"))]
    (cond-> args (sequential? ids) (assoc :node-ids (vec ids)))))

(defn run-call
  "One requested call → {:name :args :result} (a result may be a promise).
   A read the server offers (`:server` in ctx) runs there — the browser's own
   handler, if it has one, when the server does not answer; only :auto tools
   run here; anything else is refused in words the model can read."
  [ctx {:keys [name args]}]
  (let [name (str name) tool (get @registry name)]
    {:name name :args args
     :result (cond
               (handles/tool-names name) (if (and (handles-here? ctx name) (:results ctx))
                                           (handles/run @(:results ctx) (:graph-id ctx) name (or args {}))
                                           (str name " is not available here"))
               (contains? (:server ctx) name)
               (-> (sync/graph-op "tools" {:graph (:graph-id ctx) :name name :args (with-view name (or args {}))})
                   (p/catch (fn [e] (if tool
                                      (:result (run-call (dissoc ctx :server) {:name name :args args}))
                                      (str "the server did not answer: " (ex-message e))))))
               (nil? tool) (str "unknown tool: " name)
               (= :action (:confirm tool)) (str name " is an action, not a read: propose it in \"actions\" for the user to confirm")
               (and (:allowed ctx) (not ((:allowed ctx) name))) (str name " is not available here")
               (not= :auto (:confirm tool)) (str "tool " name " is not a read; propose it as a card instead")
               :else (try ((:handler tool) ctx (or args {}))
                          (catch :default e (str "tool failed: " (ex-message e)))))}))

(defn action-card
  "A proposed action → the card the user confirms, or nil when it names no
   action or its arguments point at nothing (`:label` returns nil)."
  [ctx {:keys [name args]}]
  (let [tool (get @registry (str name))]
    (when (= :action (:confirm tool))
      (when-let [label ((:label tool) ctx (or args {}))]
        {:card :action :data {:id (str "a-" (random-uuid)) :name (str name) :args (or args {}) :label label}}))))

(defn run-action!
  "The user tapped the card: now, and only now, it runs."
  [ctx {:keys [name args]}]
  (when-let [tool (get @registry name)]
    (when (= :action (:confirm tool)) ((:run tool) ctx args))))

(defn results-block
  "What the model reads back after a round of calls asked for in its text."
  [results]
  (str
   ;; i18n-ignore
   "РЕЗУЛЬТАТЫ ИНСТРУМЕНТОВ:\n"
   (str/join "\n\n" (for [{:keys [name args result]} results]
                      (str "## " name " " (js/JSON.stringify (clj->js args)) "\n" result)))))

(defn- run-round!
  "A round of calls: the first `max-calls` run (the working line names them,
   `on-call` sees each); the rest are answered «not run» — a native call
   needs its answer. A big result becomes a handle only where the caller
   may read handles back (`handles-here?`); elsewhere it stays whole, as a
   tutor's does. Promise of the calls with their :result."
  [ctx calls on-call]
  (let [now (vec (take max-calls calls))]
    (reset! running now)
    (p/let [done (p/all (map (fn [c] (p/let [r (:result (run-call ctx c))] (assoc c :result (if (handles-here? ctx "result") (kept-result! ctx (:name c) (:args c) r) r)))) now))]
      (reset! running nil)
      (doseq [r done] (when on-call (on-call r)))
      (into (vec done) (for [c (drop max-calls calls)]
                         (assoc c :result (str "not run: at most " max-calls " calls a round")))))))

(defn converse!
  "The look-don't-touch loop every assistant mode shares: ask, and while the
   reply calls read tools (and rounds remain), run them, hand the results
   back, ask again. The calls are the provider's native tool calls
   (llm/native-tools?), or — for a model without them, or one that writes
   them anyway — our {\"tools\": […]} in its text. Either way the FINAL
   reply is text: `parse` turns it into a map (a plain-text tutor answer
   becomes {:text …}); `on-call` sees each run; `on-limit` fires when the
   model still wanted to look after the last round. Every round is a model
   call, so the token budget covers it. `history` = the conversation's prior
   turns (loretile.context), sent before `user`. `task` = the job (llm/tasks:
   which provider and model the server routes it to). Promise of the final map."
  [{:keys [system user history ctx parse on-call on-limit max-tokens reparse? task]}]
  (p/finally
   (p/let [offer (offered ctx)
           native? (and (llm/native-tools? task) (seq offer))
           system (str system (reads-block offer native?))
           ;; no store given: this call's own (a conversation's answer, a course's targets — never a sitting's)
           ctx (update ctx :results #(or % (results-store)))
           ctx (assoc ctx :server (set (keep #(when (:server? %) (:name %)) offer)))
           opts (cond-> {:max-tokens max-tokens :task task} native? (assoc :tools (mapv #(select-keys % [:name :doc :schema]) offer)))]
     ;; `fixed?`: this round's reply was already asked again once
     (p/loop [turns (llm/joined (conj (vec history) {:role :user :text user})) hop 0 fixed? false]
       (p/let [{:keys [text calls]} (llm/ask! (str system (hop-note hop)) turns opts)]
         (if (seq calls)
           (if (< hop max-hops)
             (p/let [results (run-round! ctx calls on-call)]
               (p/recur (conj turns {:role :assistant :text text :calls calls} {:role :results :results results}) (inc hop) false))
             (do (when on-limit (on-limit))
                 (merge (when-not (str/blank? text) (try (parse text) (catch :default _ nil))) {:tools calls})))
           (let [{reply :ok e :err} (try {:ok (parse text)} (catch :default e {:err e}))]
             (cond
               ;; `reparse?`: a reply that is not valid JSON is asked once more, its error named
               (and (instance? js/SyntaxError e) reparse? (not fixed?))
               (p/recur (conj turns {:role :assistant :text text}
                              ;; i18n-ignore
                              {:role :user :text (str "Твой прошлый ответ не читается как JSON (" (ex-message e) "). Ответь заново ОДНИМ объектом JSON, коротко.")})
                        hop true)
               e (p/rejected e)
               (and (seq (:tools reply)) (< hop max-hops))
               (p/let [results (run-round! ctx (vec (take max-calls (:tools reply))) on-call)]
                 (p/recur (conj turns {:role :assistant :text text} {:role :user :text (results-block results)}) (inc hop) false))
               :else (do (when (and (seq (:tools reply)) on-limit) (on-limit))
                         reply)))))))
   #(reset! running nil)))
