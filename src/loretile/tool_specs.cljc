(ns loretile.tool-specs
  "Every tool an assistant may be offered, DECLARED once for both sides
   (wiki/Harness-H3.md § The tool declarations). `specs`: name →
     :effect  :read (it changes nothing kept — a view tool only the person's
              draft map, «go to», «open» and «load» only their own view) ·
              :write (it saves at once) · :propose (a person decides it) ·
              :call (an outside system; none yet)
     :place   :browser (it needs the map, this device or a handler only the
              browser has) · :server
     :output  :text · :json · :card (one the person taps)
     :doc     what the model reads about it
     :input   its arguments, a JSON schema — nothing beyond it is taken
              (`arg-problems`)
   The graph's reads (loretile.graph-tools/tools, MCP's too) and the readers
   of big results (loretile.handles/tools) are declared where they are run and
   collected here; the browser's own are declared here, their handlers in
   loretile.tool-defs. The server trusts these, never a browser's word."
  (:require [clojure.string :as str]
            [loretile.graph-tools :as gt]
            [loretile.handles :as handles]))

(defn- string [doc] {:type "string" :description doc})
(defn- number [doc] {:type "number" :description doc})
(defn- bool [doc] {:type "boolean" :description doc})
(defn- strings [doc] {:type "array" :items (string doc)})
(defn- object [required properties]
  (cond-> {:type "object" :additionalProperties false :properties properties} (seq required) (assoc :required required)))
(def ^:private nothing (object [] {}))

(def ^:private browser
  {"list-courses"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "курсы этого графа: id, название, язык, цели с уровнями"
     :input nothing}
   "learner-gaps"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "где ученик этого устройства стоит по курсу: что знает, где пробелы, что не проверить (по журналу попыток)"
     :input (object ["course"] {"course" (string "course-id")})}
   "search-catalog"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "найти опубликованные курсы во ВСЕХ графах этого устройства по словам (название курса и тем); вернёт id курса, граф, сколько тем ученик уже доказал"
     :input (object ["query"] {"query" (string "words")})}
   "list-graphs"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "графы: какие есть на этом устройстве (id, название, онтология, какой открыт) и — если есть сервер — какие хранит сервер, но их ещё нет здесь"
     :input nothing}
   "list-changesets"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "изменения (changesets), которые сервер держит для этого графа и которые ещё не применены: id, название, откуда"
     :input nothing}
   "create-graph"
    {:effect :propose :place :browser :output :card
     ;; i18n-ignore
     :doc "создать новый граф и открыть его: ontology — urn:loretile:demo:learning-model (онтология «Обучение», по умолчанию), ontology (граф, описывающий типы и связи) или id графа-онтологии этого устройства (данные по ней)"
     :input (object ["title"] {"title" (string "the new graph's name")
                               "ontology" (string "urn:loretile:demo:learning-model | ontology | <ontology graph id from list-graphs>")})}
   "create-model"
    {:effect :propose :place :browser :output :card
     ;; i18n-ignore
     :doc "создать онтологию (типы, поля, связи) по просьбе «создай онтологию / модель для …» и открыть её; затем предложу её типы, интерфейсы, форматы значений и связи карточками и проверю онтологию. data: yes — ещё и граф данных по ней, если пользователь хочет сразу заполнять"
     :input (object ["title"] {"title" (string "the ontology's name")
                               "about" (string "what it describes, in the user's words")
                               "data" {:type "string" :enum ["yes" "no"] :description "yes | no — also a data graph on it"}})}
   "open-graph"
    {:effect :read :place :browser :output :card
     ;; i18n-ignore
     :doc "открыть граф: с этого устройства или — с сервера (из list-graphs) — принести его сюда и открыть"
     :input (object ["id"] {"id" (string "graph-id from list-graphs")})}
   "search-sessions"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "найти СВОИ прошлые сессии ассистента на сервере (прочитанные документы и что в них найдено) по словам и по смыслу — в названии, документах, кандидатах, решениях, вопросах; лучшие первыми; вернёт id сессии, название, когда, сколько документов и кандидатов, состояние, что совпало. Чтобы продолжить одну — предложи load-session"
     :input (object ["query"] {"query" (string "words")})}
   "load-session"
    {:effect :read :place :browser :output :card
     ;; i18n-ignore
     :doc "загрузить свою сессию (из search-sessions) в эту беседу: её граф откроется, её кандидаты станут карточками"
     :input (object ["id"] {"id" (string "session id from search-sessions")})}
   "apply-changeset"
    {:effect :propose :place :browser :output :card
     ;; i18n-ignore
     :doc "взять изменение (changeset) в работу: его текст прочитаю против графа и предложу карточки — новые узлы, связи, правки и удаления существующих"
     :input (object ["id"] {"id" (string "changeset id from list-changesets")})}
   "go-to-node"
    {:effect :read :place :browser :output :card
     ;; i18n-ignore
     :doc "открыть узел (тему) на карте автора"
     :input (object ["id"] {"id" (string "node-id")})}
   "start-course"
    {:effect :read :place :browser :output :card
     ;; i18n-ignore
     :doc "открыть курс в режиме ученика"
     :input (object ["course"] {"course" (string "course-id")})}
   "draft-exercises"
    {:effect :propose :place :browser :output :card
     ;; i18n-ignore
     :doc "предложить упражнения с запуском по теме (стенд: каждое проверяется запуском)"
     :input (object ["id"] {"id" (string "topic-id")})}
   "build-from-material"
    {:effect :propose :place :browser :output :card
     ;; i18n-ignore
     :doc "подходящего курса нет: собрать курс из СВОЕГО материала ученика (файл) — личный граф, темы, вопросы, курс"
     :input (object ["goal"] {"goal" (string "what the learner wants to learn")})}
   "view-show"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "показать на карте ТОЛЬКО эти узлы (по id или названию) — новый вид вместо того, что на карте"
     :input (object ["nodes"] {"nodes" (strings "id or name")})}
   "view-expand"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "добавить на карту узел и его соседей (можно только по одной связи, в одну сторону, глубина 1–3, не больше limit)"
     :input (object ["node"] {"node" (string "id or name")
                              "relation" (string "relation id (optional)")
                              "direction" {:type "string" :enum ["out" "in" "both"]}
                              "depth" (number "links away, 1 to 3 (default 1)")
                              "limit" (number "at most this many neighbours (default 50)")})}
   "view-path"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "как связаны два узла: кратчайшие цепочки между ними на карте (сервер ищет по всему графу; если пути нет в max_length звеньев — скажет почему)"
     :input (object ["from" "to"] {"from" (string "id or name")
                                   "to" (string "id or name")
                                   "max_length" (number "at most this many links (default 6, up to 12)")
                                   "relation" (string "relation id (optional)")})}
   "view-select"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "добавить на карту узлы одного типа, по значениям полей (where); типы и поля — describe-ontology"
     :input (object ["type"] {"type" (string "node type id")
                              "where" {:type "object" :description "{\"field\": value | [values] | {\"min\": x, \"max\": y}}"}
                              "limit" (number "at most this many (default 200)")})}
   "query-help"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "справка по языку запросов и фильтров — прочитай перед первым запросом или фильтром"
     :input nothing}
   "view-query"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "показать на карте вид, заданный ЗАПРОСОМ (подмножество Cypher/GQL); запрос сначала проверяется по онтологии — ошибки вернутся, исправь и повтори; вид — черновик, как всегда"
     :input (object ["query"] {"query" (string "MATCH … RETURN … (the view query language)")})}
   "filter-propose"
    {:effect :propose :place :browser :output :card
     ;; i18n-ignore
     :doc "предложить пользователю ФИЛЬТР карточкой: он сам поправит текст, применит к карте или сохранит; текст сначала проверяется по онтологии"
     :input (object ["title" "text"] {"title" (string "the filter's short name")
                                      "text" (string "the condition in the filter language")
                                      "why" (string "one line for the user, optional")})}
   "tile-propose"
    {:effect :propose :place :browser :output :card
     ;; i18n-ignore
     :doc "предложить пользователю ПЛИТКУ для его Главной (число, список, таблица, столбцы) карточкой: запрос сначала проверяется и выполняется сервером, пользователь видит превью, правит запрос и добавляет"
     :input (object ["title" "query"] {"title" (string "the tile's short name")
                                       "query" (string "a query of the view language (count, fields, nodes)")
                                       "graph" (string "the graph's URN, optional (the open one)")
                                       "display" {:type "string" :enum ["number" "list" "table" "bar" "map"] :description "number | list | table | bar | map, optional (chosen by the answer's shape)"}
                                       "why" (string "one line for the user, optional")})}
   "filter-list"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "сохранённые фильтры онтологии этого графа: название и текст"
     :input nothing}
   "view-find"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "найти узлы, СВЯЗАННЫЕ с понятием (слова и смысл: «деплой» найдёт и «выкатку»): scope graph — по всему графу, найденное добавляется на карту; scope view — только среди того, что на карте, и карта сужается до найденного"
     :input (object ["query"] {"query" (string "words")
                               "scope" {:type "string" :enum ["graph" "view"]}
                               "limit" (number "at most this many (default 20)")})}
   "view-cycles"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "показать узлы, лежащие на циклах (циклические связи: из узла можно по связям вернуться в него же) — новый вид, каждый цикл кольцом; можно только по одной связи"
     :input (object [] {"relation" (string "relation id (optional)")})}
   "view-galaxy"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "показать целую галактику (кластер) вокруг узла-хаба, с пограничными узлами соседних галактик"
     :input (object ["hub"] {"hub" (string "id or name of the galaxy's hub")
                             "border" (bool "with the neighbours' border nodes (default true)")})}
   "view-hide"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "убрать с карты эти узлы (или все узлы типа type)"
     :input (object [] {"nodes" (strings "id or name") "type" (string "node type id (optional)")})}
   "view-back"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "вернуть карту к предыдущему виду (шаг назад)"
     :input nothing}
   "view-home"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "вернуть обычную карту всего графа (черновик вида не теряется — view-back вернёт)"
     :input nothing}
   "view-current"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "что сейчас на карте: узлы (названия и id), шаги словами, сохранён ли вид — чтобы понять «это», «эти», «его соседи»"
     :input nothing}
   "view-save"
    {:effect :write :place :browser :output :text
     ;; i18n-ignore
     :doc "сохранить вид, который сейчас на карте, — ТОЛЬКО когда пользователь сам просит сохранить; под новым названием — новый вид, под названием вида, с которого начали, — он сам; pinned true — закрепить для всех («для команды»)"
     :input (object ["title"] {"title" (string "the view's name")
                               "pinned" (bool "true: for everyone")})}
   "view-list"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "сохранённые виды этого графа: свои и закреплённые для всех"
     :input nothing}
   "view-open"
    {:effect :read :place :browser :output :text
     ;; i18n-ignore
     :doc "открыть сохранённый вид на карте (его шаги заново — на граф, каким он стал)"
     :input (object ["view"] {"view" (string "view id or title")})}
   "view-rename"
    {:effect :write :place :browser :output :text
     ;; i18n-ignore
     :doc "переименовать сохранённый вид"
     :input (object ["view" "title"] {"view" (string "view id or title") "title" (string "the new title")})}
   "view-pin"
    {:effect :write :place :browser :output :text
     ;; i18n-ignore
     :doc "закрепить сохранённый вид для всех (pinned true) или снять закрепление (false)"
     :input (object ["view"] {"view" (string "view id or title")
                              "pinned" (bool "true (default): for everyone; false: no longer")})}
   "view-delete"
    {:effect :propose :place :browser :output :card
     ;; i18n-ignore
     :doc "удалить сохранённый вид (граф не меняется); сначала view-list"
     :input (object ["view"] {"view" (string "view id from view-list")})}})

(def specs
  "Tool name → its declaration (`:name` in it too). Not here: the reads only
   the stdio MCP server runs (`:sources?`) and the old names MCP keeps
   (`:alias?`) — no assistant is offered them."
  (into {} (map (fn [[n spec]] [n (assoc spec :name n)]))
        (concat browser
                (for [{:keys [name description inputSchema effect output]} (concat (remove #(or (:sources? %) (:alias? %)) gt/tools) handles/tools)]
                  [name {:effect effect :place :server :output (or output :text) :doc description :input inputSchema}]))))

;; --- a call's arguments, checked before it runs -----------------------------------

(defn- key-text "A key as text (a keyword's whole name, a slash in it too)." [k]
  (if (keyword? k) (subs (str k) 1) (str k)))

(defn- keyed "`m` by its keys as text." [m]
  (into {} (map (fn [[k v]] [(key-text k) v])) m))

(defn- is? [type v]
  (case type
    "string" (string? v)
    "number" (number? v)
    "boolean" (boolean? v)
    "array" (sequential? v)
    "object" (map? v)))

(declare problems)

(defn- fit
  "`v` as schema `schema` asks for it where its meaning is plain: a number or
   a yes/no written as text, one value where a list is asked, an allowed value
   in another case; an optional argument sent empty that takes no text is one
   not sent. Anything else as it came: `problems` judges it."
  [{:keys [type enum items properties required]} v]
  (cond
    (and (= "number" type) (string? v) (re-matches #"\s*-?\d+(\.\d+)?\s*" v)) (let [s (str/trim v)] (or (parse-long s) (parse-double s)))
    (and (= "boolean" type) (string? v)) (get {"true" true "false" false} (str/lower-case (str/trim v)) v)
    (= "array" type) (cond (sequential? v) (mapv #(fit items %) v)
                           (or (nil? v) (= "" v)) v
                           :else (let [x (fit items v)] (if (empty? (problems "" items x)) [x] v)))
    (and enum (string? v)) (or (some #(when (= (str/lower-case (str %)) (str/lower-case (str/trim v))) %) enum) v)
    (and (map? v) properties) (let [declared (keyed properties) must (set required)]
                                (into (empty v)
                                      (keep (fn [[k x]]
                                              (let [n (key-text k) d (declared n)]
                                                (when-not (and (= "" x) d (not (must n)) (or (:enum d) (not= "string" (:type d))))
                                                  [k (if d (fit d x) x)]))))
                                      v))
    :else v))

(defn fitted
  "A call's arguments as tool `name` declares them (`fit`) — what its handler
   gets, and what `arg-problems` judges."
  [name args]
  (fit (:input (specs name)) (if (nil? args) {} args)))

(defn- problems
  "What is wrong with `v` at `at` (nil: the arguments themselves) by JSON
   schema `schema` — a list of texts. An optional field sent as null is one
   not sent."
  [at {:keys [type enum items properties required additionalProperties]} v]
  (cond
    (and type (not (is? type v))) [(str (or at "the arguments") " must be " (if (#{"array" "object"} type) "an " "a ") type)]
    (and enum (not-any? #{v} enum)) [(str at " must be one of: " (str/join ", " enum))]
    (and items (sequential? v)) (mapcat (fn [i x] (problems (str at "[" i "]") items x)) (range) v)
    (map? v) (let [declared (keyed properties) given (keyed v)
                   path #(str (when at (str at ".")) %)]
               (concat (when (false? additionalProperties)
                         (for [k (sort (keys given)) :when (not (contains? declared k))] (str "no argument is named " (path k))))
                       (for [k required :when (nil? (given k))] (str (path k) " is required"))
                       (mapcat (fn [[k x]] (when (and (some? x) (declared k)) (problems (path k) (declared k) x))) (sort-by key given))))))

(defn arg-problems
  "Why a call of tool `name` with `args` is not run, in words the AI model
   reads — it is not declared, or an argument is unknown, missing, of another
   type or not one of its values, however read (`fitted`) — with what it
   takes; nil when it may run: with its `fitted` arguments."
  [name args]
  (if-let [{:keys [input]} (specs name)]
    (when-let [ps (seq (problems nil input (fitted name args)))]
      (let [required (set (:required input))]
        (str name " was not run: " (str/join "; " ps) ". It takes "
             (or (not-empty (str/join ", " (for [[k {:keys [type]}] (keyed (:properties input))]
                                             (str k " (" type (when (required k) ", required") ")"))))
                 "no arguments")
             ".")))
    (str "unknown tool: " name)))
