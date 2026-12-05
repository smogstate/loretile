(ns loretile.design
  "The DESIGN PRINCIPLES of an ontology and of the graphs that use it
   (wiki/Typed-Ontology.md § Principles, 2026-12-01) — ONE list, rendered
   for the in-app assistant (Russian, as every prompt) and for MCP agents
   (English), so the assistant that helps an author and the agent that writes
   over MCP give the same advice. `advice` explains a model problem
   (loretile.typing/problems) by the principle it breaks and how to fix it."
  (:require [clojure.string :as str]))

(def ontology
  "How an ontology is designed."
  [{:id :kernel
    :en "The ontology is the shared language of every system that uses it: a type's, field's or relation's name means ONE thing in all of it. Two meanings get two names."
    :ru "Онтология — общий язык всех систем, которые ею пользуются: имя типа, поля или связи значит ОДНО во всей онтологии. Два смысла — два имени."}
   {:id :kinds
    :en "A TYPE is a kind of thing with its own identity — it has nodes. An INTERFACE is a role or an ability several types share (Versioned, Actor) — no nodes of its own. A VALUE TYPE is a rule for one value (sha256: 64 lower-case hex digits). No type extends a type: types implement interfaces, interfaces extend interfaces."
    :ru "ТИП — вид вещей со своей идентичностью: у него есть узлы. ИНТЕРФЕЙС — роль или способность, общая для нескольких типов (Versioned, Actor): своих узлов у него нет. ТИП ЗНАЧЕНИЯ — правило для одного значения (sha256: 64 строчные шестнадцатеричные цифры). Тип не наследует тип: типы реализуют интерфейсы, интерфейсы расширяют интерфейсы."}
   {:id :dry
    :en "Declare each field ONCE: on its type, or once in an interface when several types share it. A rule for values once, as a value type, referenced. A relation's words once, on the relation."
    :ru "Каждое поле объявляй ОДИН раз: на его типе или один раз в интерфейсе, если оно общее у нескольких типов. Правило для значений — один раз, как тип значения, и ссылайся на него. Слова связи — один раз, на связи."}
   {:id :narrowing
    :en "A type or interface that declares a field it inherits only NARROWS it: required, not nullable, a smaller enum, a higher min, a lower max, a stricter value type. It never loosens or retypes it — a type that would have to does not implement that interface."
    :ru "Тип или интерфейс, объявляя унаследованное поле, только СУЖАЕТ его: обязательное, не null, меньший enum, больший min, меньший max, более строгий тип значения. Никогда не ослабляет и не меняет тип — тип, которому это нужно, этот интерфейс не реализует."}
   {:id :sound
    :en "A declaration can be met by itself: min not above max (a text's length, a list's items, a number's value), an example that fits it (its kind, limits, pattern and allowed values), labels only for values it allows."
    :ru "Объявление выполнимо само по себе: min не больше max (длины текста, числа элементов списка, значения числа), пример ему подходит (вид, границы, шаблон и допустимые значения), подписи — только у значений, которые оно допускает."}
   {:id :open-closed
    :en "Grow by ADDING: new types, interfaces, value types, optional fields, relations. Do not change a published declaration (an optional field made required breaks stored data): add a new interface or type and deprecate the old one."
    :ru "Расти ДОБАВЛЕНИЕМ: новые типы, интерфейсы, типы значений, необязательные поля, связи. Не меняй опубликованное объявление (необязательное поле, ставшее обязательным, ломает данные): добавь новый интерфейс или тип, а старый выведи из употребления."}
   {:id :relations
    :en "A relation reads from → to as a verb phrase («role performs process»), with its inverse («is performed by»). End it at an interface when every type implementing it may take it. At most one ordering relation (from comes AFTER to), and it stays acyclic."
    :ru "Связь читается от from к to глагольной фразой («роль выполняет процесс») и обратно («выполняется»). Заканчивай её на интерфейсе, если её может принять каждый тип, который его реализует. Связь порядка — не больше одной (from идёт ПОСЛЕ to), без циклов."}
   {:id :references
    :en "A reference to another record is an EDGE of a relation, never a text field holding an id. A claim that needs its own evidence, scope or status is a node."
    :ru "Ссылка на другую запись — РЕБРО связи, а не текстовое поле с id. Утверждение, которому нужны свои основание, область или статус, — это узел."}
   {:id :questions
    :en "Every relation answers a competency question — a question the graph must answer. A relation no question needs is a candidate to drop."
    :ru "Каждая связь отвечает на вопрос компетенции — вопрос, на который граф обязан отвечать. Связь, не нужная ни одному вопросу, — кандидат на удаление."}
   {:id :names
    :en "Copy the names of types, relations and fields from the source model unchanged — the code, the source and the graph use one name. No aliases."
    :ru "Имена типов, связей и полей бери из исходной модели без изменений — код, источник и граф говорят одним именем. Без синонимов."}])

(def data
  "How a graph that uses the ontology is filled."
  [{:id :one-node
    :en "One node per real thing, with a stable id (a slug); its type is exactly one of the ontology's types — never an interface or a value type."
    :ru "Один узел — одна реальная вещь, со стабильным id (slug); её тип — ровно один из типов онтологии, никогда не интерфейс и не тип значения."}
   {:id :fields
    :en "A node's fields go in \"properties\", named exactly as declared, with values of the declared value type. Fill every REQUIRED field of its type; leave out an optional one you do not know. Never invent a value: ask about a missing required one."
    :ru "Поля узла — в \"properties\", с именами ровно как объявлены и значениями объявленного типа. Заполняй каждое ОБЯЗАТЕЛЬНОЕ поле его типа; необязательное, которого не знаешь, опускай. Не выдумывай значений: о недостающем обязательном спроси."}
   {:id :edges
    :en "A link to another node is an edge of a relation the ontology defines, not a property."
    :ru "Связь с другим узлом — ребро связи из онтологии, а не свойство."}
   {:id :search
    :en "Codes and names are found by word search (the graph's search fields); only prose belongs in what is embedded for meaning."
    :ru "Коды и имена находит поиск по словам (поля поиска графа); в то, что встраивается по смыслу, идёт только связный текст."}])

(defn lines
  "Principles `ps` in `lang` (:ru or :en) as «- …» lines."
  [ps lang]
  (str/join "\n" (for [p ps] (str "- " (get p lang)))))

;; --- a model problem, explained ------------------------------------------------------

(def ^:private advice-by-kind
  "Each model problem kind: the principle it breaks and how to fix it — :en
   for MCP agents, :ru for the app (its screens and prompts)."
  {:two-owners        [:kernel "one meaning per name: move the field into ONE interface every type that has it implements — or give the two meanings two names"
                       "одно имя — один смысл: перенеси поле в ОДИН интерфейс, который реализует каждый тип с этим полем, — или дай двум смыслам два имени"]
   :narrows-nothing   [:dry "this declares a field nothing passes on: give it a value (it is then introduced here), or add the implements / extends edge it narrows"
                       "поле сужает то, чего никто не передаёт: укажи его тип значения (тогда оно вводится здесь) или добавь связь implements / extends, которую оно сужает"]
   :loosens-required  [:narrowing "an inherited required field stays required: drop the narrowing, or stop implementing that interface"
                       "унаследованное обязательное поле остаётся обязательным: убери сужение или не реализуй этот интерфейс"]
   :loosens-nullable  [:narrowing "an inherited field that may not be null stays so"
                       "унаследованное поле, которое не может быть null, таким и остаётся"]
   :widens-enum       [:narrowing "keep a SUBSET of the inherited values"
                       "оставь ПОДМНОЖЕСТВО унаследованных значений"]
   :lowers-min        [:narrowing "a narrowing may raise min, never lower it"
                       "сужение может поднять min, но не опустить"]
   :raises-max        [:narrowing "a narrowing may lower max, never raise it"
                       "сужение может опустить max, но не поднять"]
   :adds-field        [:narrowing "an inherited record is closed: a narrowing may not add a field to it — declare the field where the record is introduced"
                       "унаследованная запись закрыта: сужение не может добавить в неё поле — объяви поле там, где запись вводится"]
   :retypes           [:narrowing "keep the inherited value type, or name one derived from it"
                       "оставь унаследованный тип значения или укажи производный от него"]
   :empty-enum        [:narrowing "the declarations together allow no value: their enums share nothing"
                       "объявления вместе не допускают ни одного значения: у их списков значений нет общих"]
   :min-above-max     [:narrowing "min above max accepts no value: with what it inherits, the field's min is above its max — lower the min or raise the max where it is declared"
                       "min выше max — ни одно значение не подходит: вместе с унаследованным min поля выше max — опусти min или подними max там, где они объявлены"]
   :enum-breaks-a-limit [:narrowing "an allowed value breaks the field's own limits or pattern"
                         "допустимое значение нарушает границы или шаблон самого поля"]
   :label-not-in-enum [:narrowing "a label names a value the field allows, after its narrowing: name a value of its enum, or drop the label"
                       "подпись — только у значения, которое поле допускает после сужения: назови значение из его списка или убери подпись"]
   :crossed-limits    [:sound "min is above max, so no value fits: lower min or raise max"
                       "min больше max — ни одно значение не подходит: уменьши min или увеличь max"]
   :example-misfit    [:sound "the example breaks its own declaration (its kind, limits, pattern or allowed values): give an example that fits, or drop it"
                       "пример нарушает своё же объявление (вид, границы, шаблон или допустимые значения): дай подходящий пример или убери его"]
   :label-without-value [:sound "a label names a value the field's own enum does not have: add the value, or drop the label"
                         "подпись у значения, которого нет в списке значений поля: добавь значение или убери подпись"]
   :implements-no-interface [:kinds "implements goes from a type to an INTERFACE"
                             "implements ведёт от типа к ИНТЕРФЕЙСУ"]
   :extends-no-interface    [:kinds "extends joins two INTERFACES; a type never extends a type"
                             "extends связывает два ИНТЕРФЕЙСА; тип не расширяет тип"]
   :extends-cycle     [:kinds "interfaces may not extend each other in a circle"
                       "интерфейсы не могут расширять друг друга по кругу"]
   :unknown-value     [:dry "name a base (text integer number boolean date-time list map) or a value type of this ontology"
                       "укажи базовый тип (text integer number boolean date-time list map) или тип значения этой онтологии"]
   :value-type-cycle  [:dry "value types may not be built on each other in a circle"
                       "типы значений не могут строиться друг на друге по кругу"]
   :unknown-declaration-key [:dry "a declaration has value, required, nullable, enum, pattern, min, max, items, values, fields, distinct, description, labels, example"
                             "у объявления бывают value, required, nullable, enum, pattern, min, max, items, values, fields, distinct, description, labels, example"]
   :bad-declaration   [:dry "a declaration's value has the wrong type"
                       "значение в объявлении не того вида"]
   :bad-pattern       [:dry "a pattern stays simple: no groups, at most 3 variable quantifiers, at most 2 unbounded"
                       "шаблон остаётся простым: без групп, не больше 3 переменных квантификаторов, из них не больше 2 неограниченных"]
   :bad-identity      [:kinds "a type's identity is one of its fields, required and not null"
                       "ключ типа — одно из его полей, обязательное и не null"]
   :bad-link-rule     [:relations "a link rule gives min and/or max, whole numbers, min not above max, on an edge from a type (or interface) to a type (or interface)"
                       "правило связи задаёт min и/или max — целые, min не больше max — на ребре от типа (или интерфейса) к типу (или интерфейсу)"]})

(defn explain
  "Model problem `pr` ({:error kind :detail […]}) for a reader in `lang` (:ru
   or :en): {:principle id :rule its text :fix how to fix it}; nil for a kind
   no principle covers."
  [{:keys [error]} lang]
  (when-let [[pid en ru] (get advice-by-kind error)]
    (let [p (some #(when (= pid (:id %)) %) ontology)]
      {:principle pid :rule (get p lang) :fix (if (= :ru lang) ru en)})))

(defn advice
  "One model problem ({:error kind :detail […]}) as a line for a reader: what
   is wrong, which principle it breaks, how to fix it."
  [{:keys [error detail]}]
  (let [[pid how] (get advice-by-kind error)
        p (some #(when (= pid (:id %)) %) ontology)]
    (str (name error) " " (str/join " · " (map str detail))
         (when how (str " — " how))
         (when p (str " [principle: " (name pid) "]")))))
