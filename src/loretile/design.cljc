(ns loretile.design
  "The DESIGN PRINCIPLES of an ontology and of the graphs that use it
   (wiki/Typed-Ontology.md § Principles, 2026-12-01) — ONE list, rendered
   for the in-app assistant (Russian, as every prompt) and for MCP agents
   (English), and for the app's screens in its language (ru, de, en), so the assistant that helps an author and the agent that writes
   over MCP give the same advice. `advice` explains a model problem
   (loretile.typing/problems) by the principle it breaks and how to fix it."
  (:require [clojure.string :as str]))

(def ontology
  "How an ontology is designed."
  [{:id :kernel
    :en "The ontology is the shared language of every system that uses it: a type's, field's or relation's name means ONE thing in all of it. Two meanings get two names."
    :ru "Онтология — общий язык всех систем, которые ею пользуются: имя типа, поля или связи значит ОДНО во всей онтологии. Два смысла — два имени."
    :de "Die Ontologie ist die gemeinsame Sprache aller Systeme, die sie nutzen: der Name eines Typs, Felds oder einer Beziehung bedeutet in ihr überall EINES. Zwei Bedeutungen bekommen zwei Namen."}
   {:id :kinds
    :en "A TYPE is a kind of thing with its own identity — it has nodes. An INTERFACE is a role or an ability several types share (Versioned, Actor) — no nodes of its own. A VALUE TYPE is a rule for one value (sha256: 64 lower-case hex digits). No type extends a type: types implement interfaces, interfaces extend interfaces."
    :ru "ТИП — вид вещей со своей идентичностью: у него есть узлы. ИНТЕРФЕЙС — роль или способность, общая для нескольких типов (Versioned, Actor): своих узлов у него нет. ТИП ЗНАЧЕНИЯ — правило для одного значения (sha256: 64 строчные шестнадцатеричные цифры). Тип не наследует тип: типы реализуют интерфейсы, интерфейсы расширяют интерфейсы."
    :de "Ein TYP ist eine Art von Dingen mit eigener Identität — er hat Knoten. Eine SCHNITTSTELLE ist eine Rolle oder Fähigkeit, die mehrere Typen teilen (Versioned, Actor) — eigene Knoten hat sie nicht. Ein WERTTYP ist eine Regel für einen Wert (sha256: 64 hexadezimale Kleinbuchstaben-Ziffern). Kein Typ erweitert einen Typ: Typen implementieren Schnittstellen, Schnittstellen erweitern Schnittstellen."}
   {:id :dry
    :en "Declare each field ONCE: on its type, or once in an interface when several types share it. A rule for values once, as a value type, referenced. A relation's words once, on the relation. A field renamed or split: the old one goes in the SAME change, from every type that had it — never the new names beside the old."
    :ru "Каждое поле объявляй ОДИН раз: на его типе или один раз в интерфейсе, если оно общее у нескольких типов. Правило для значений — один раз, как тип значения, и ссылайся на него. Слова связи — один раз, на связи. Поле переименовано или разделено — старое убирается в ТОМ ЖЕ изменении, у каждого типа, где оно было: никогда новые имена рядом со старым."
    :de "Deklariere jedes Feld EINMAL: an seinem Typ oder einmal in einer Schnittstelle, wenn mehrere Typen es teilen. Eine Regel für Werte einmal, als Werttyp, auf den verwiesen wird. Die Worte einer Beziehung einmal, an der Beziehung. Ein Feld umbenannt oder geteilt: das alte geht in DERSELBEN Änderung, an jedem Typ, der es hatte — nie die neuen Namen neben dem alten."}
   {:id :narrowing
    :en "A type or interface that declares a field it inherits only NARROWS it: required, not nullable, a smaller enum, a higher min, a lower max, a stricter value type. It never loosens or retypes it — a type that would have to does not implement that interface."
    :ru "Тип или интерфейс, объявляя унаследованное поле, только СУЖАЕТ его: обязательное, не null, меньший enum, больший min, меньший max, более строгий тип значения. Никогда не ослабляет и не меняет тип — тип, которому это нужно, этот интерфейс не реализует."
    :de "Ein Typ oder eine Schnittstelle, die ein geerbtes Feld deklariert, VERENGT es nur: Pflicht, nicht null, ein kleineres Enum, ein höheres min, ein niedrigeres max, ein strengerer Werttyp. Nie lockert sie es oder ändert seinen Typ — ein Typ, der das müsste, implementiert diese Schnittstelle nicht."}
   {:id :sound
    :en "A declaration can be met by itself: min not above max (a text's length, a list's items, a number's value), an example that fits it (its kind, limits, pattern and allowed values), labels only for values it allows. A pattern stays simple: no groups, at most 2 unbounded quantifiers (* + {n,}) — `^[^@ ]+@[^@ ]+$`, not three."
    :ru "Объявление выполнимо само по себе: min не больше max (длины текста, числа элементов списка, значения числа), пример ему подходит (вид, границы, шаблон и допустимые значения), подписи — только у значений, которые оно допускает. Шаблон (pattern) простой: без групп, не больше 2 неограниченных квантификаторов (* + {n,}) — `^[^@ ]+@[^@ ]+$`, а не три."
    :de "Eine Deklaration ist für sich erfüllbar: min nicht über max (Länge eines Texts, Elemente einer Liste, Wert einer Zahl), ein Beispiel, das zu ihr passt (Art, Grenzen, Muster und erlaubte Werte), Beschriftungen nur für Werte, die sie erlaubt. Ein Muster bleibt einfach: keine Gruppen, höchstens 2 unbeschränkte Quantoren (* + {n,}) — `^[^@ ]+@[^@ ]+$`, nicht drei."}
   {:id :actors
    :en "A participant the source names only by what it does (an advisor, a credit officer), with no fields or identity of its own, is a NODE of a Role type, and that type, like every type, has an identity field (its name or code) — never a type with no fields."
    :ru "Участник, которого источник называет только по тому, что он делает (консультант, кредитный инспектор), без своих полей и идентичности, — это УЗЕЛ типа Role, и у этого типа, как у каждого, есть поле-ключ (название или код), а не тип без полей."
    :de "Ein Beteiligter, den die Quelle nur nach seinem Tun nennt (ein Berater, ein Kreditsachbearbeiter), ohne eigene Felder und Identität, ist ein KNOTEN eines Typs Role, und dieser Typ hat wie jeder ein Schlüsselfeld (Name oder Code) — nie ein Typ ohne Felder."}
   {:id :open-closed
    :en "Grow by ADDING: new types, interfaces, value types, optional fields, relations. Do not change a published declaration (an optional field made required breaks stored data): add a new interface or type and deprecate the old one."
    :ru "Расти ДОБАВЛЕНИЕМ: новые типы, интерфейсы, типы значений, необязательные поля, связи. Не меняй опубликованное объявление (необязательное поле, ставшее обязательным, ломает данные): добавь новый интерфейс или тип, а старый выведи из употребления."
    :de "Wachse durch HINZUFÜGEN: neue Typen, Schnittstellen, Werttypen, optionale Felder, Beziehungen. Ändere keine veröffentlichte Deklaration (ein optionales Feld, das Pflicht wird, bricht gespeicherte Daten): füge eine neue Schnittstelle oder einen neuen Typ hinzu und stelle den alten ein."}
   {:id :findable
    :en "Say how a field is found when its kind would guess wrong (`search`): words for codes, names and short labels (text's default), meaning for prose (it is embedded, and costs vectors), none for what is never looked for."
    :ru "Скажи, как искать поле, если его вид угадает неверно (`search`): words — коды, имена, короткие метки (так по умолчанию для текста), meaning — связный текст (он встраивается, это стоит векторов), none — то, что не ищут."
    :de "Sag, wie ein Feld gefunden wird, wenn seine Art falsch raten würde (`search`): words für Codes, Namen und kurze Bezeichnungen (Standard für Text), meaning für Fließtext (er wird eingebettet und kostet Vektoren), none für das, was nie gesucht wird."}
   {:id :relations
    :en "A relation reads from → to as a verb phrase («role performs process»), with its inverse («is performed by»). End it at an interface when every type implementing it may take it. At most one ordering relation (from comes AFTER to), and it stays acyclic."
    :ru "Связь читается от from к to глагольной фразой («роль выполняет процесс») и обратно («выполняется»). Заканчивай её на интерфейсе, если её может принять каждый тип, который его реализует. Связь порядка — не больше одной (from идёт ПОСЛЕ to), без циклов."
    :de "Eine Beziehung liest sich von from nach to als Verbphrase («Rolle führt Prozess aus»), mit ihrer Umkehrung («wird ausgeführt von»). Lass sie an einer Schnittstelle enden, wenn jeder Typ, der es implementiert, sie haben darf. Höchstens eine Ordnungsbeziehung (from kommt NACH to), und sie bleibt zyklenfrei."}
   {:id :references
    :en "A reference to another record is an EDGE of a relation, never a text field holding an id. A claim that needs its own evidence, scope or status is a node."
    :ru "Ссылка на другую запись — РЕБРО связи, а не текстовое поле с id. Утверждение, которому нужны свои основание, область или статус, — это узел."
    :de "Ein Verweis auf einen anderen Datensatz ist eine KANTE einer Beziehung, nie ein Textfeld mit einer id. Eine Aussage, die eigene Belege, einen eigenen Geltungsbereich oder Status braucht, ist ein Knoten."}
   {:id :questions
    :en "Every relation answers a competency question — a question the graph must answer. A relation no question needs is a candidate to drop."
    :ru "Каждая связь отвечает на вопрос компетенции — вопрос, на который граф обязан отвечать. Связь, не нужная ни одному вопросу, — кандидат на удаление."
    :de "Jede Beziehung beantwortet eine Kompetenzfrage — eine Frage, die der Graph beantworten muss. Eine Beziehung, die keine Frage braucht, ist ein Kandidat zum Streichen."}
   {:id :included
    :en "A name with a prefix (`core/Owned`, `flow/state`) is INCLUDED from another ontology's published version: read-only here. Implement it, extend it, narrow its fields on your own type, link to it — never change, rename or remove it; a change belongs in its own ontology and a new version. Your own names hold no «/»."
    :ru "Имя с префиксом (`core/Owned`, `flow/state`) ВКЛЮЧЕНО из опубликованной версии другой онтологии: здесь оно только читается. Реализуй его, расширяй, сужай его поля на своём типе, ссылайся на него — но не меняй, не переименовывай и не удаляй: изменение — в его собственной онтологии и новой версии. В своих именах «/» нет."
    :de "Ein Name mit Präfix (`core/Owned`, `flow/state`) ist aus einer veröffentlichten Version einer anderen Ontologie EINGEBUNDEN: hier nur lesbar. Implementiere ihn, erweitere ihn, verenge seine Felder an deinem eigenen Typ, verweise auf ihn — aber ändere, benenne oder entferne ihn nie: eine Änderung gehört in seine eigene Ontologie und eine neue Version. Eigene Namen enthalten kein «/»."}
   {:id :names
    :en "Copy the names of types, relations and fields from the source model unchanged — the code, the source and the graph use one name. No aliases."
    :ru "Имена типов, связей и полей бери из исходной модели без изменений — код, источник и граф говорят одним именем. Без синонимов."
    :de "Übernimm die Namen von Typen, Beziehungen und Feldern unverändert aus dem Quellmodell — Code, Quelle und Graph sprechen mit einem Namen. Keine Aliasse."}])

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
    :en "Codes and names are found by their words; only prose is embedded for meaning — as each field's `search` in the ontology says."
    :ru "Коды и имена находит поиск по словам; по смыслу встраивается только связный текст — как говорит `search` каждого поля в онтологии."}])

(defn lines
  "Principles `ps` in `lang` (:ru or :en) as «- …» lines."
  [ps lang]
  (str/join "\n" (for [p ps] (str "- " (get p lang)))))

;; --- a model problem, explained ------------------------------------------------------

(def ^:private advice-by-kind
  "Each model problem kind: the principle it breaks and how to fix it — en
   for MCP agents, ru for the app's prompts, then de: [principle en ru de];
   the app's screens take their language's."
  {:two-owners        [:kernel "one meaning per name: move the field into ONE interface every type that has it implements — or give the two meanings two names"
                       "одно имя — один смысл: перенеси поле в ОДИН интерфейс, который реализует каждый тип с этим полем, — или дай двум смыслам два имени"
                       "ein Name, eine Bedeutung: verschiebe das Feld in EINE Schnittstelle, die jeder Typ mit diesem Feld implementiert — oder gib den zwei Bedeutungen zwei Namen"]
   :narrows-nothing   [:dry "this declares a field nothing passes on: give it a value (it is then introduced here), or add the implements / extends edge it narrows"
                       "поле сужает то, чего никто не передаёт: укажи его тип значения (тогда оно вводится здесь) или добавь связь implements / extends, которую оно сужает"
                       "das Feld verengt etwas, das niemand weitergibt: gib ihm einen Werttyp (dann wird es hier eingeführt) oder füge die Kante implements / extends hinzu, die es verengt"]
   :loosens-required  [:narrowing "an inherited required field stays required: drop the narrowing, or stop implementing that interface"
                       "унаследованное обязательное поле остаётся обязательным: убери сужение или не реализуй этот интерфейс"
                       "ein geerbtes Pflichtfeld bleibt Pflicht: nimm die Verengung zurück oder implementiere diese Schnittstelle nicht"]
   :loosens-nullable  [:narrowing "an inherited field that may not be null stays so"
                       "унаследованное поле, которое не может быть null, таким и остаётся"
                       "ein geerbtes Feld, das nicht null sein darf, bleibt so"]
   :widens-enum       [:narrowing "keep a SUBSET of the inherited values"
                       "оставь ПОДМНОЖЕСТВО унаследованных значений"
                       "behalte eine TEILMENGE der geerbten Werte"]
   :lowers-min        [:narrowing "a narrowing may raise min, never lower it"
                       "сужение может поднять min, но не опустить"
                       "eine Verengung darf min anheben, nie senken"]
   :raises-max        [:narrowing "a narrowing may lower max, never raise it"
                       "сужение может опустить max, но не поднять"
                       "eine Verengung darf max senken, nie anheben"]
   :adds-field        [:narrowing "an inherited record is closed: a narrowing may not add a field to it — declare the field where the record is introduced"
                       "унаследованная запись закрыта: сужение не может добавить в неё поле — объяви поле там, где запись вводится"
                       "ein geerbter Datensatz ist geschlossen: eine Verengung darf ihm kein Feld hinzufügen — deklariere das Feld dort, wo der Datensatz eingeführt wird"]
   :retypes           [:narrowing "keep the inherited value type, or name one derived from it"
                       "оставь унаследованный тип значения или укажи производный от него"
                       "behalte den geerbten Werttyp oder nenne einen davon abgeleiteten"]
   :empty-enum        [:narrowing "the declarations together allow no value: their enums share nothing"
                       "объявления вместе не допускают ни одного значения: у их списков значений нет общих"
                       "die Deklarationen zusammen lassen keinen Wert zu: ihre Wertelisten haben nichts gemeinsam"]
   :min-above-max     [:narrowing "min above max accepts no value: with what it inherits, the field's min is above its max — lower the min or raise the max where it is declared"
                       "min выше max — ни одно значение не подходит: вместе с унаследованным min поля выше max — опусти min или подними max там, где они объявлены"
                       "min über max lässt keinen Wert zu: mit dem Geerbten liegt das min des Felds über seinem max — senke min oder hebe max dort an, wo sie deklariert sind"]
   :enum-breaks-a-limit [:narrowing "an allowed value breaks the field's own limits or pattern"
                         "допустимое значение нарушает границы или шаблон самого поля"
                         "ein erlaubter Wert verletzt die eigenen Grenzen oder das Muster des Felds"]
   :label-not-in-enum [:narrowing "a label names a value the field allows, after its narrowing: name a value of its enum, or drop the label"
                       "подпись — только у значения, которое поле допускает после сужения: назови значение из его списка или убери подпись"
                       "eine Beschriftung nur für einen Wert, den das Feld nach seiner Verengung erlaubt: nenne einen Wert aus seiner Liste oder entferne die Beschriftung"]
   :crossed-limits    [:sound "min is above max, so no value fits: lower min or raise max"
                       "min больше max — ни одно значение не подходит: уменьши min или увеличь max"
                       "min ist größer als max, also passt kein Wert: senke min oder hebe max an"]
   :example-misfit    [:sound "the example breaks its own declaration (its kind, limits, pattern or allowed values): give an example that fits, or drop it"
                       "пример нарушает своё же объявление (вид, границы, шаблон или допустимые значения): дай подходящий пример или убери его"
                       "das Beispiel verletzt seine eigene Deklaration (Art, Grenzen, Muster oder erlaubte Werte): gib ein passendes Beispiel oder entferne es"]
   :label-without-value [:sound "a label names a value the field's own enum does not have: add the value, or drop the label"
                         "подпись у значения, которого нет в списке значений поля: добавь значение или убери подпись"
                         "eine Beschriftung für einen Wert, den die eigene Werteliste des Felds nicht hat: füge den Wert hinzu oder entferne die Beschriftung"]
   :implements-no-interface [:kinds "implements goes from a type to an INTERFACE"
                             "implements ведёт от типа к ИНТЕРФЕЙСУ"
                             "implements führt von einem Typ zu einer SCHNITTSTELLE"]
   :extends-no-interface    [:kinds "extends joins two INTERFACES; a type never extends a type"
                             "extends связывает два ИНТЕРФЕЙСА; тип не расширяет тип"
                             "extends verbindet zwei SCHNITTSTELLEN; ein Typ erweitert nie einen Typ"]
   :extends-cycle     [:kinds "interfaces may not extend each other in a circle"
                       "интерфейсы не могут расширять друг друга по кругу"
                       "Schnittstellen dürfen einander nicht im Kreis erweitern"]
   :unknown-value     [:dry "name a base (text integer number boolean date-time list map type-ref) or a value type of this ontology"
                       "укажи базовый тип (text integer number boolean date-time list map type-ref) или тип значения этой онтологии"
                       "nenne einen Basistyp (text integer number boolean date-time list map type-ref) oder einen Werttyp dieser Ontologie"]
   :value-type-cycle  [:dry "value types may not be built on each other in a circle"
                       "типы значений не могут строиться друг на друге по кругу"
                       "Werttypen dürfen nicht im Kreis aufeinander aufbauen"]
   :unknown-declaration-key [:dry "a declaration has value, required, nullable, enum, pattern, min, max, items, values, fields, distinct, description, labels, example, search, implements, kinds"
                             "у объявления бывают value, required, nullable, enum, pattern, min, max, items, values, fields, distinct, description, labels, example, search, implements, kinds"
                             "eine Deklaration hat value, required, nullable, enum, pattern, min, max, items, values, fields, distinct, description, labels, example, search, implements, kinds"]
   :upload-on-field   [:dry "upload (the value is an uploaded file's reference) is a VALUE TYPE's: declare it on a value type and name that value type in the field"
                       "upload (значение — ссылка на загруженный файл) объявляется у ТИПА ЗНАЧЕНИЯ: объяви его там и укажи этот тип значения в поле"
                       "upload (der Wert ist der Verweis auf eine hochgeladene Datei) gehört zu einem WERTTYP: deklariere es dort und nenne diesen Werttyp im Feld"]
   :bad-declaration   [:dry "a declaration's value has the wrong type"
                       "значение в объявлении не того вида"
                       "ein Wert in der Deklaration hat die falsche Art"]
   :bad-pattern       [:sound "a pattern stays simple: no groups, at most 3 variable quantifiers, at most 2 unbounded"
                       "шаблон остаётся простым: без групп, не больше 3 переменных квантификаторов, из них не больше 2 неограниченных"
                       "ein Muster bleibt einfach: keine Gruppen, höchstens 3 variable Quantoren, davon höchstens 2 unbeschränkt"]
   :type-ref-not-interface [:kinds "a type-ref's implements names an INTERFACE of this ontology: the types it allows implement it"
                            "implements у type-ref называет ИНТЕРФЕЙС этой онтологии: допустимые типы его реализуют"
                            "implements eines type-ref nennt eine SCHNITTSTELLE dieser Ontologie: die erlaubten Typen implementieren sie"]
   :bad-identity      [:kinds "a type's identity is one of its fields, required and not null"
                       "ключ типа — одно из его полей, обязательное и не null"
                       "der Schlüssel eines Typs ist eines seiner Felder, Pflicht und nicht null"]
   :bad-link-rule     [:relations "a link rule gives min and/or max, whole numbers, min not above max, on an edge from a type (or interface) to a type (or interface)"
                       "правило связи задаёт min и/или max — целые, min не больше max — на ребре от типа (или интерфейса) к типу (или интерфейсу)"
                       "eine Verknüpfungsregel gibt min und/oder max an — ganze Zahlen, min nicht über max — an einer Kante von einem Typ (oder einer Schnittstelle) zu einem Typ (oder einer Schnittstelle)"]
   :bad-owns          [:relations "`owns` is true or false: true makes the relation a composition — its to node is created with its from node and belongs to it; a symmetric relation owns nothing"
                       "`owns` — true или false: true делает связь составом — узел на её конце создаётся вместе с исходным и принадлежит ему; симметричная связь ничем не владеет"
                       "`owns` ist true oder false: true macht die Beziehung zu einer Komposition — ihr Zielknoten entsteht mit dem Quellknoten und gehört ihm; eine symmetrische Beziehung besitzt nichts"]
   :bad-wizard        [:sound "a type's wizard is a list of pages, each with its own name and an optional label, fields, relations (lists of names) and show-if (a filter's text)"
                       "мастер типа — список страниц, у каждой своё имя и, по желанию, label, fields, relations (списки имён) и show-if (текст фильтра)"
                       "ein Assistent eines Typs ist eine Liste von Seiten, jede mit eigenem Namen und wahlweise label, fields, relations (Namenslisten) und show-if (Text eines Filters)"]
   :wizard-names      [:sound "a wizard's page names the type's own fields (or title, definition) and the relations its form fills; a page with show-if asks no required field — skipped, it would leave the node short"
                       "страница мастера называет поля самого типа (или title, definition) и связи, которые заполняет его форма; на странице с show-if нет обязательных полей — пропущенная, она оставила бы узел неполным"
                       "eine Seite des Assistenten nennt die Felder des Typs (oder title, definition) und die Beziehungen, die sein Formular füllt; eine Seite mit show-if fragt kein Pflichtfeld — übersprungen ließe sie den Knoten unvollständig"]})

(defn explain
  "Model problem `pr` ({:error kind :detail […]}) for a reader in `lang` (:ru,
   :de or :en): {:principle id :rule its text :fix how to fix it}; nil for a
   kind no principle covers."
  [{:keys [error]} lang]
  (when-let [[pid en ru de] (get advice-by-kind error)]
    (let [p (some #(when (= pid (:id %)) %) ontology)]
      {:principle pid :rule (get p lang (:en p)) :fix (case lang :ru ru :de de en)})))

(defn advice
  "One model problem ({:error kind :detail […]}) as a line for a reader: what
   is wrong, which principle it breaks, how to fix it."
  [{:keys [error detail]}]
  (let [[pid how] (get advice-by-kind error)
        p (some #(when (= pid (:id %)) %) ontology)]
    (str (name error) " " (str/join " · " (map str detail))
         (when how (str " — " how))
         (when p (str " [principle: " (name pid) "]")))))
