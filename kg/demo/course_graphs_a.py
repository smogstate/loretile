"""Course 2 «Graphs in Loretile», part A: the map, views, big graphs.
Content for build_courses.py (see its docstring); ru, de, en written natively."""
from build_courses import sc

TOPICS = [
    # ------------------------------------------------------------------ 1
    dict(
        id="map-basics",
        kind=":procedure",
        requires=[],
        source="src-readme",
        title={"ru": "Карта графа", "de": "Die Karte des Graphen", "en": "The graph map"},
        definition={
            "ru": "Карта рисует открытый граф: узлы и рёбра между ними, у каждого ребра — подпись его связи. "
                  "Первое нажатие выделяет узел, второе нажатие на выделенный узел открывает его карточку.",
            "de": "Die Karte zeichnet den geöffneten Graphen: Knoten und die Kanten dazwischen, jede Kante mit dem "
                  "Namen ihrer Relation. Ein Tippen wählt einen Knoten aus, ein zweites Tippen auf den ausgewählten öffnet ihn.",
            "en": "The map draws the open graph: its nodes and the edges between them, each edge named by its relation. "
                  "A tap selects a node; a tap on the selected node opens its popup.",
        },
        explain={
            "ru": "Карта показывает граф, который сейчас открыт, — например, «Платформа — продакшен» (urn:acme:platform:prod). "
                  "Узел — кружок с названием, ребро — линия со стрелкой. В графе своей онтологии на ребре написана подпись связи: "
                  "checkout-api «вызывает» payment-service, order-service «пишет в» orders-db. Подписи лежат поверх узлов и "
                  "ставятся туда, где не закрывают ни узел, ни название. Если все рёбра на карте — одна связь или их больше 80, "
                  "подписи видны только при наведении и выделении, а связи называет легенда."
                  "\n\n"
                  "Выделить и открыть — разные нажатия. Первое выделяет: вокруг узла появляется ореол, рядом — его действия "
                  "(провести связь, меню вида, удалить). ==Второе нажатие на уже выделенный узел открывает карточку==: тип, "
                  "определение, «Свойства» (поля узла) и связи, собранные по отношению и направлению: «вызывает → 4», под ним чипы "
                  "целей — Движок цен, Платёжный сервис, Сервис заказов, Сервис корзины; входящие — со стрелкой «←»; чип открывает свой узел. Правый клик "
                  "или палец, задержанный на полсекунды, открывает меню узла, ничего не выделяя. Нажатие на подпись ребра открывает карточку узла, из которого оно выходит, сразу со свойствами "
                  "этого ребра. Если палец или мышь сдвинулись больше чем на несколько пикселей — это перетаскивание, а не нажатие."
                  "\n\n"
                  "Узлы карта расставляет сама. Перетащите узел — он останется там, где вы его отпустили. Место запоминается "
                  "на этом устройстве, для каждого графа отдельно (в хранилище браузера): у коллеги своя раскладка. Кнопка "
                  "«Разложить по кругам от выбранной темы» раскладывает карту кругами от выбранного узла и заменяет "
                  "запомненные места; переключение раскладки их забывает. Фон двигается перетаскиванием, масштаб — колесом "
                  "или двумя пальцами, Ctrl+K открывает палитру: найти любой узел."
                  "\n\n"
                  "Карта всегда показывает один граф. Все графы сервера — на странице «Графы»: открыть, переименовать, "
                  "экспортировать, убрать в архив, удалить или завести новый со своей онтологией.",
            "de": "Die Karte zeigt den Graphen, der gerade offen ist — etwa «Plattform — Produktion» (urn:acme:platform:prod). "
                  "Ein Knoten ist ein Kreis mit Titel, eine Kante eine Linie mit Pfeil. In einem Graphen Ihrer eigenen Ontologie "
                  "steht auf der Kante der Name der Relation: checkout-api «ruft auf» payment-service, order-service «schreibt in» "
                  "orders-db. Die Namen liegen über den Knoten, dort, wo sie weder Knoten noch Titel verdecken. Sind alle Kanten der Karte eine Relation oder mehr als 80, "
                  "erscheinen die Namen nur beim Darüberfahren und bei der Auswahl, und die Legende nennt die Relationen."
                  "\n\n"
                  "Auswählen und Öffnen sind zwei verschiedene Tipps. Der erste wählt aus: ein Ring um den Knoten und seine "
                  "Aktionen daneben (Verbindung ziehen, Menü der Ansicht, entfernen). ==Ein zweiter Tipp auf den schon "
                  "ausgewählten Knoten öffnet sein Popup==: Typ, Definition, «Eigenschaften» (die Felder) und die Verbindungen, "
                  "nach Relation und Richtung gruppiert: «ruft auf → 4», darunter die Ziele als Chips — Bestelldienst, "
                  "Preis-Engine, Warenkorb-Dienst, Zahlungsdienst; eingehende mit «←»; ein Chip öffnet seinen Knoten. Ein Rechtsklick oder ein eine halbe Sekunde "
                  "gehaltener Finger öffnet das Knotenmenü, ohne etwas auszuwählen. Ein Tipp auf den Namen einer Kante öffnet "
                  "das Popup des Knotens, von dem sie ausgeht, gleich mit den Eigenschaften dieser Kante. Bewegt sich der Zeiger "
                  "mehr als ein paar Pixel, ist es ein Ziehen, kein Tippen."
                  "\n\n"
                  "Die Knoten ordnet die Karte selbst an. Ziehen Sie einen Knoten, bleibt er dort, wo Sie ihn loslassen. Die "
                  "Stelle merkt sich dieses Gerät, je Graph (im Speicher des Browsers): Ihre Kollegin sieht ihre eigene Anordnung. "
                  "«Ringförmig um das gewählte Thema anordnen» legt die Karte in Ringen um den ausgewählten Knoten und ersetzt "
                  "die gemerkten Stellen; ein Wechsel der Anordnung vergisst sie. Verschieben Sie die Karte am Hintergrund, "
                  "zoomen Sie mit dem Mausrad oder zwei Fingern; Strg+K öffnet die Palette, um jeden Knoten zu finden."
                  "\n\n"
                  "Die Karte zeigt immer einen Graphen. Alle Graphen des Servers stehen auf der Seite «Graphen»: öffnen, "
                  "umbenennen, exportieren, archivieren, löschen oder einen neuen mit seiner Ontologie anlegen.",
            "en": "The map shows the graph that is open — say “Platform — production” (urn:acme:platform:prod). A node is a "
                  "circle with its title, an edge a line with an arrow. In a graph of your own ontology the edge carries its "
                  "relation's label: checkout-api “calls” payment-service, order-service “writes to” orders-db. The labels "
                  "sit above the nodes, placed where they cover no node and no title. When every edge drawn is one relation, or more than 80 are "
                  "drawn, the names show only on hover and selection, and the legend names the relations."
                  "\n\n"
                  "Selecting and opening are two different taps. The first selects: a halo round the node and its actions "
                  "beside it (draw a link, the views menu, remove). ==A second tap on the node already selected opens its "
                  "popup==: its type, definition, “Properties” (its fields) and its links grouped by relation and direction: "
                  "“calls → 4” with the targets below as chips — Cart service, Order service, Payment service, Pricing engine; incoming ones with “←”; a "
                  "chip opens its node. A right-click, or a finger held still for half a second, opens the node menu and "
                  "selects nothing. A tap on an edge's label opens the popup of the node it starts from, "
                  "with that edge's own properties shown. A press that travels more than a few pixels is a drag, not a tap."
                  "\n\n"
                  "The map places nodes itself. Drag a node and it stays where you drop it. The spot is remembered on this "
                  "device, per graph (in the browser's storage), so a colleague sees their own layout. “Rearrange in rings "
                  "around the selected topic” lays the map out in rings from the selected node and replaces the remembered "
                  "spots; switching the layout forgets them. Pan by dragging the background, zoom with the wheel or two "
                  "fingers; Ctrl+K opens the palette to find any node."
                  "\n\n"
                  "The map shows one graph at a time. Every graph on the server is on the “Graphs” page: open, rename, "
                  "export, archive, delete, or make a new one with its ontology.",
        },
        example={
            "ru": "1. Откройте «Платформа — продакшен». Нажмите на checkout-api один раз: вокруг ореол, рядом действия, "
                  "ничего не открылось.\n"
                  "2. Нажмите на него ещё раз — открылась карточка: тип «Сервис», «Превращает корзину в заказ и принимает "
                  "оплату.», в «Свойствах» поля типа «Сервис», подписанные словами (tier — «Насколько плох простой»), ниже группа "
                  "«вызывает →» с чипами «Платёжный сервис», «Сервис заказов» и другими.\n"
                  "3. Нажмите на подпись «пишет в» у ребра order-service → orders-db: откроется карточка order-service со "
                  "свойствами этого ребра.\n"
                  "4. Перетащите payment-service к краю и перезагрузите страницу — он там же. На ноутбуке коллеги он стоит, "
                  "где его поставила раскладка.\n"
                  "5. Выделите checkout-api и нажмите «Разложить по кругам от выбранной темы»: круги от checkout-api; "
                  "запомненное место payment-service заменено новым.",
            "de": "1. Öffnen Sie «Plattform — Produktion». Tippen Sie einmal auf checkout-api: ein Ring, die Aktionen "
                  "daneben, nichts öffnet sich.\n"
                  "2. Tippen Sie noch einmal — das Popup ist offen: Typ «Dienst», «Macht aus einem Warenkorb eine Bestellung "
                  "und nimmt die Zahlung an.», unter «Eigenschaften» die Felder des Typs «Dienst», in Worten beschriftet (tier — «Wie schlimm ein "
                  "Ausfall ist»), darunter die Gruppe «ruft auf →» mit den Chips «Zahlungsdienst», «Bestelldienst» und weiteren.\n"
                  "3. Tippen Sie auf den Namen «schreibt in» der Kante order-service → orders-db: das Popup von order-service "
                  "öffnet sich mit den Eigenschaften dieser Kante.\n"
                  "4. Ziehen Sie payment-service an den Rand und laden Sie die Seite neu — er steht noch dort. Auf dem Laptop "
                  "Ihrer Kollegin steht er, wo die Anordnung ihn hinsetzt.\n"
                  "5. Wählen Sie checkout-api und drücken Sie «Ringförmig um das gewählte Thema anordnen»: Ringe um "
                  "checkout-api; die gemerkte Stelle von payment-service ist ersetzt.",
            "en": "1. Open “Platform — production”. Tap checkout-api once: a halo, its actions beside it, nothing opens.\n"
                  "2. Tap it again — the popup opens: type Service, “Turns a cart into an order and takes the payment.”, "
                  "under “Properties” Service's fields, labelled in words (tier reads “How bad an outage is”), then the "
                  "group “calls →” with the chips Payment service, Order service and more.\n"
                  "3. Tap the label “writes to” on the edge order-service → orders-db: order-service's popup opens with "
                  "that edge's properties.\n"
                  "4. Drag payment-service to the edge and reload — it is still there. On a colleague's laptop it stands "
                  "where the layout puts it.\n"
                  "5. Select checkout-api and press “Rearrange in rings around the selected topic”: rings from checkout-api; "
                  "payment-service's remembered spot is replaced.",
        },
        items=[
            sc(ru=("Вы один раз нажали на order-service на карте. Что произошло?",
                   ["Открылась его карточка с полями и связями",
                    "Узел выделен: ореол и его действия, ничего не открылось",
                    "Карта оставила только его и его соседей",
                    "В вид добавились его соседи"], 1),
               de=("Sie tippen einmal auf order-service auf der Karte. Was passiert?",
                   ["Sein Popup mit Feldern und Relationen öffnet sich",
                    "Er ist ausgewählt: ein Ring und seine Aktionen, nichts öffnet sich",
                    "Die Karte zeigt nur noch ihn und seine Nachbarn",
                    "Seine Nachbarn kommen in die Ansicht"], 1),
               en=("You tap order-service once on the map. What happens?",
                   ["Its popup opens with its fields and relations",
                    "It is selected: a halo and its actions, nothing opens",
                    "The map keeps only it and its neighbours",
                    "Its neighbours are added to a view"], 1)),
            sc(ru=("Вчера на своём ноутбуке вы перетащили payment-service к краю карты. Сегодня коллега открывает тот же граф "
                   "у себя. Где для неё payment-service?",
                   ["Там, куда вы его перетащили: места хранятся в графе",
                    "Там, куда вы его перетащили, но только после перезагрузки",
                    "Там, куда его ставит раскладка на её устройстве",
                    "В центре: перетащенный узел закрепляется для всех"], 2),
               de=("Gestern haben Sie auf Ihrem Laptop payment-service an den Rand der Karte gezogen. Heute öffnet eine "
                   "Kollegin denselben Graphen bei sich. Wo steht payment-service für sie?",
                   ["Wo Sie ihn hingezogen haben: die Stellen stehen im Graphen",
                    "Wo Sie ihn hingezogen haben, aber erst nach dem Neuladen",
                    "Wo die Anordnung auf ihrem Gerät ihn hinsetzt",
                    "In der Mitte: ein gezogener Knoten wird für alle fixiert"], 2),
               en=("Yesterday, on your laptop, you dragged payment-service to the edge of the map. Today a colleague opens "
                   "the same graph on hers. Where is payment-service for her?",
                   ["Where you dropped it: the spots are stored in the graph",
                    "Where you dropped it, but only after she reloads",
                    "Where the layout puts it on her device",
                    "In the centre: a dragged node is pinned for everyone"], 2)),
            sc(ru=("Вы перетащили несколько узлов, потом нажали «Разложить по кругам от выбранной темы» и перезагрузили "
                   "страницу. Что на карте?",
                   ["Круги: раскладка заменила запомненные места",
                    "Ваши перетащенные места: круги были только до перезагрузки",
                    "Новая раскладка с нуля: кнопка забыла места и ничего не сохранила"], 0),
               de=("Sie haben einige Knoten gezogen, dann «Ringförmig um das gewählte Thema anordnen» gedrückt und die "
                   "Seite neu geladen. Was zeigt die Karte?",
                   ["Die Ringe: das Anordnen hat die gemerkten Stellen ersetzt",
                    "Ihre gezogenen Stellen: die Ringe galten nur bis zum Neuladen",
                    "Eine ganz neue Anordnung: der Knopf hat die Stellen vergessen und nichts gespeichert"], 0),
               en=("You dragged a few nodes, then pressed “Rearrange in rings around the selected topic” and reloaded. "
                   "What does the map show?",
                   ["The rings: rearranging replaced the remembered spots",
                    "Your dragged spots: the rings lasted only until the reload",
                    "A fresh layout: the button forgot the spots and stored nothing"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 2
    dict(
        id="typed-form",
        kind=":procedure",
        requires=["map-basics"],
        source="src-typing",
        title={"ru": "Форма типизированного узла", "de": "Das Formular eines typisierten Knotens",
               "en": "A typed node's form"},
        definition={
            "ru": "Если тип узла объявляет поля, карточка показывает форму, собранную по типу: поле ввода на каждое поле, "
                  "обязательные отмечены, границы проверяются при вводе. Тип без полей даёт свободную таблицу свойств.",
            "de": "Deklariert der Typ eines Knotens Felder, zeigt das Popup ein Formular aus dem Typ: ein Eingabefeld je Feld, "
                  "Pflichtfelder markiert, Grenzen schon beim Tippen geprüft. Ein Typ ohne Felder bekommt eine freie Tabelle.",
            "en": "When a node's type declares fields, its popup shows a form built from the type: one input per field, "
                  "required ones marked, limits checked as you type. A type without fields gets a free grid of properties.",
        },
        explain={
            "ru": "Форма не хранится — она вычисляется из онтологии: поля самого типа «Сервис» (`Service`) плюс поля интерфейса, который он "
                  "реализует, — «Эксплуатируемое» (`Operated`). Каждое поле получает ввод по своей основе. Перечисление — выбор из подписанных "
                  "значений: tier показывает «Критичный», «Обычный», «Экспериментальный» на языке приложения, а записывается "
                  "critical. Список значений перечисления — флажки: regions даёт EU West, US East, AP South. integer и number — "
                  "числовые поля, boolean — флажок, text и date-time — текстовое поле (пример из объявления, если он есть, виден в пустом поле)."
                  "\n\n"
                  "Поле подписано словами: кратким описанием из объявления, а без него — своим именем (tier — «Насколько "
                  "плох простой», language — «Язык»). Обязательное отмечено «*». Подсказка на подписи говорит, где поле "
                  "объявлено: «Объявлено в: Operated»; ⓘ рядом начинается с имени, как оно пишется, и перечисляет словами, "
                  "что поле требует: тип значения, «обязательное», границы, пример "
                  "или формат, описание. Проверка идёт прямо при вводе: replicas = 500 — под полем «не больше 200», и ничего "
                  "не пишется; 2.5 — «целое число». ==Значение записывается по Enter, при уходе из поля или при выборе — одна "
                  "правка на одно изменение==, а последнее слово за проверкой записи на сервере: её слова встают под полем."
                  "\n\n"
                  "Поле с основой map или list (кроме списка значений перечисления) правится деревом JSON: строки как в "
                  "JSON, поле ввода появляется, только когда вы нажмёте на ключ или значение; «+ добавить ключ» / «+ добавить "
                  "элемент», значок вида превращает значение в текст, число, да / нет, объект или список, «{ }» показывает "
                  "сам JSON. Тем же деревом правится любое свободное свойство, в котором объект или список."
                  "\n\n"
                  "Тип без объявленных полей получает свободную таблицу: «свойство» и «значение» рядом, × удаляет, последняя "
                  "строка добавляет. Свойства, которые у типизированного узла есть, а тип их не объявляет, стоят отдельно, "
                  "под «Нет в типе», каждое со своей кнопкой удаления. Название, определение и тип правятся карандашом у "
                  "определения.",
            "de": "Das Formular wird nicht gespeichert, sondern aus der Ontologie berechnet: die Felder des Typs «Dienst» (`Service`) selbst "
                  "plus die der Schnittstelle, die er implementiert — «Betrieben» (`Operated`). Jedes Feld bekommt die Eingabe seiner Basis. "
                  "Eine Aufzählung ist eine Auswahl beschrifteter Werte: tier zeigt «Kritisch», «Standard», «Experimentell» "
                  "in der Sprache der App, gespeichert wird critical. Eine Liste von Aufzählungswerten sind Kästchen: regions "
                  "zeigt EU West, US East, AP South. integer und number sind Zahlenfelder, boolean ein Kästchen, text und "
                  "date-time ein Textfeld (ein Beispiel aus der Deklaration steht, wenn vorhanden, als Platzhalter darin)."
                  "\n\n"
                  "Ein Feld ist in Worten beschriftet: mit der kurzen Beschreibung aus der Deklaration, sonst mit seinem "
                  "Namen (tier — «Wie schlimm ein Ausfall ist», language — «Sprache»). Ein Pflichtfeld trägt «*». Der "
                  "Tooltip an der Beschriftung sagt, wo das Feld deklariert ist: «Deklariert in: Operated»; das ⓘ daneben "
                  "beginnt mit dem Namen, wie er geschrieben wird, und nennt in Worten, was es verlangt: Werttyp, «Pflichtfeld», Grenzen, ein Beispiel "
                  "oder das Format, die Beschreibung. Geprüft wird beim Tippen: replicas = 500 zeigt «höchstens 200» unter "
                  "dem Feld, und nichts wird geschrieben; 2.5 zeigt «eine ganze Zahl». ==Geschrieben wird bei Enter, beim "
                  "Verlassen des Felds oder bei einer Auswahl — eine Änderung je Eingabe==, und das letzte Wort hat die "
                  "Schreibprüfung des Servers: ihre Worte stehen unter dem Feld."
                  "\n\n"
                  "Ein Feld der Basis map oder list (außer einer Liste von Aufzählungswerten) wird als JSON-Baum bearbeitet: "
                  "Zeilen wie JSON, ein Eingabefeld erst nach einem Klick auf einen Schlüssel oder Wert; «+ Schlüssel "
                  "hinzufügen» / «+ Eintrag hinzufügen», ein Abzeichen macht aus einem Wert Text, Zahl, ja / nein, Objekt "
                  "oder Liste, «{ }» zeigt das JSON selbst. Derselbe Baum bearbeitet jede freie Eigenschaft, die ein Objekt "
                  "oder eine Liste hält."
                  "\n\n"
                  "Ein Typ ohne deklarierte Felder bekommt die freie Tabelle: «Eigenschaft» und «Wert» nebeneinander, × "
                  "entfernt, die letzte Zeile fügt hinzu. Eigenschaften, die ein typisierter Knoten hat, sein Typ aber nicht "
                  "deklariert, stehen gesondert unter «Nicht im Typ», jede mit eigenem Entfernen-Knopf. Titel, Definition "
                  "und Typ ändern Sie mit dem Stift neben der Definition.",
            "en": "The form is not stored; it is calculated from the ontology: Service's own fields plus those of the "
                  "interface it implements, Operated. Each field gets the input its base asks for. An enum is a choice of "
                  "labelled values: tier shows “Critical”, “Standard”, “Experimental” in the app's language, and critical "
                  "is what gets stored. A list of enum values is a row of checkboxes: regions shows EU West, US East, AP South. "
                  "integer and number are number inputs, boolean a checkbox, text and date-time a text field (an "
                  "example from the declaration, when there is one, as its placeholder)."
                  "\n\n"
                  "A field is labelled in words: the short description from its declaration, else its name (tier reads "
                  "“How bad an outage is”, language “Language”). A required one wears “*”. Hovering the label says where "
                  "it was declared, “Declared in: Operated”; the ⓘ beside it starts with the name as written, then says in "
                  "words what the field asks: its value type, “required”, its limits, "
                  "an example or the format, its description. Checks run as you type: replicas = 500 shows “at most 200” "
                  "under the field and nothing is written; 2.5 shows “a whole number”. ==A value is written on Enter, on "
                  "leaving the field or on a choice — one change per edit==, and the server's write check has the last "
                  "word: its words appear under the field."
                  "\n\n"
                  "A field of base map or list (other than a list of enum values) is edited as a JSON tree: rows that read "
                  "like JSON, no input until you click a key or a value; “+ add key” / “+ add item”, a kind badge that turns "
                  "a value into text, number, yes / no, object or list, and “{ }” for the raw JSON. The same tree edits any "
                  "free property that holds an object or a list."
                  "\n\n"
                  "A type that declares no fields gets the free grid: “property” and “value” side by side, × removes, the "
                  "last row adds. Properties a typed node holds but its type does not declare are listed apart under “Not "
                  "in the type”, each with its own remove button. Title, definition and type are edited with the pencil "
                  "next to the definition.",
        },
        example={
            "ru": "1. Откройте карточку payment-service. Поля идут по алфавиту имён: «Язык» — Java, «Дежурная "
                  "смена, которую будят» (oncall) — payments-primary, «Регионы» — отмечены EU West и US East, «Экземпляров в "
                  "продакшене» (replicas) — 8, «Цель доступности, в процентах» (slo) — 99.95, «Слаг» * — payment-service, "
                  "«Насколько плох простой» * (tier) — «Критичный».\n"
                  "2. Введите в replicas 300: под полем «не больше 200», в граф ничего не ушло.\n"
                  "3. Введите 12 и нажмите Enter: одна правка, node-set с {\"properties\": {\"replicas\": 12}}.\n"
                  "4. Отметьте AP South: regions записан как [\"eu-west\", \"us-east\", \"ap-south\"] — в порядке объявления.\n"
                  "5. Выберите в tier «— не задано —»: поле обязательное, сервер правку не принимает, и она откатывается — "
                  "tier остаётся critical.",
            "de": "1. Öffnen Sie das Popup von payment-service. Die Felder stehen alphabetisch nach Namen: «Sprache» — Java, "
                  "«Die Bereitschaft, die alarmiert wird» (oncall) — payments-primary, «Regionen» — EU West und US East "
                  "angekreuzt, «Instanzen in Produktion» (replicas) — 8, «Verfügbarkeitsziel in Prozent» (slo) — 99.95, "
                  "«Slug» * — payment-service, «Wie schlimm ein Ausfall ist» * (tier) — «Kritisch».\n"
                  "2. Tippen Sie 300 in replicas: darunter «höchstens 200», in den Graphen geht nichts.\n"
                  "3. Tippen Sie 12 und Enter: eine Änderung, node-set mit {\"properties\": {\"replicas\": 12}}.\n"
                  "4. Kreuzen Sie AP South an: regions wird als [\"eu-west\", \"us-east\", \"ap-south\"] geschrieben — in "
                  "der Reihenfolge der Deklaration.\n"
                  "5. Wählen Sie bei tier «— nicht gesetzt —»: das Feld ist Pflicht, der Server lehnt die Änderung ab, sie "
                  "wird zurückgenommen — tier bleibt critical.",
            "en": "1. Open payment-service's popup. The fields come in their names' order: “Language” — Java, “The "
                  "rota that is paged” (oncall) — payments-primary, “Regions” with EU West and US East ticked, “Instances "
                  "running in production” (replicas) — 8, “Availability target, in percent” (slo) — 99.95, “Slug” — "
                  "payment-service, “How bad an outage is” * (tier) — “Critical”.\n"
                  "2. Type 300 into replicas: “at most 200” under it, nothing reaches the graph.\n"
                  "3. Type 12 and press Enter: one change, a node-set with {\"properties\": {\"replicas\": 12}}.\n"
                  "4. Tick AP South: regions is written as [\"eu-west\", \"us-east\", \"ap-south\"] — in the declaration's "
                  "order.\n"
                  "5. Set tier to “— not set —”: the field is required, the server refuses the edit and it is taken back — "
                  "tier stays critical.",
        },
        items=[
            sc(ru=("«Сервис» объявляет regions: list, distinct, элементы — text с enum eu-west / us-east / ap-south и "
                   "подписями. Как карточка даёт его править?",
                   ["Деревом JSON, где элементы добавляются кнопкой",
                    "Текстовым полем со списком через запятую",
                    "Одним выпадающим выбором из трёх значений",
                    "Флажком на каждое значение, с подписями EU West, US East, AP South"], 3),
               de=("«Dienst» deklariert regions: list, distinct, Einträge text mit enum eu-west / us-east / ap-south und "
                   "Beschriftungen. Wie lässt das Popup es bearbeiten?",
                   ["Als JSON-Baum, Einträge per Knopf hinzugefügt",
                    "Als Textfeld mit einer kommagetrennten Liste",
                    "Als eine Auswahlliste mit drei Werten",
                    "Mit einem Kästchen je Wert, beschriftet EU West, US East, AP South"], 3),
               en=("Service declares regions: list, distinct, items text with enum eu-west / us-east / ap-south and labels. "
                   "How does the popup let you edit it?",
                   ["As a JSON tree, items added with a button",
                    "As a text field taking a comma-separated list",
                    "As one drop-down choice of the three values",
                    "A checkbox per value, labelled EU West, US East, AP South"], 3)),
            sc(ru=("Вы вводите 250 в replicas (integer, от 1 до 200) и нажимаете Enter. Что сохранится?",
                   ["250 — границы проверяет только сервер",
                    "Ничего: под полем «не больше 200», правка не пишется",
                    "200 — значение подрезается до границы",
                    "Текст \"250\" с пометкой о проблеме"], 1),
               de=("Sie tippen 250 in replicas (integer, 1 bis 200) und drücken Enter. Was wird gespeichert?",
                   ["250 — Grenzen prüft nur der Server",
                    "Nichts: unter dem Feld «höchstens 200», es wird nicht geschrieben",
                    "200 — der Wert wird auf die Grenze gekappt",
                    "Der Text \"250\", als Problem markiert"], 1),
               en=("You type 250 into replicas (integer, 1 to 200) and press Enter. What is stored?",
                   ["250 — only the server judges limits",
                    "Nothing: “at most 200” under the field, no write",
                    "200 — the value is clamped to the limit",
                    "The text \"250\", flagged as a problem"], 1)),
            sc(ru=("У order-service есть свойство owner_email — оно появилось до того, как «Сервис» объявил поля, и «Сервис» "
                   "его не объявляет. Вы меняете replicas. Что будет?",
                   ["Правку отклонят, пока не удалите owner_email",
                    "Правка удалит owner_email заодно",
                    "Правка сохранится; owner_email так и стоит под «Нет в типе»",
                    "owner_email переедет в свободную таблицу формы"], 2),
               de=("order-service hat eine Eigenschaft owner_email — sie entstand, bevor «Dienst» Felder deklarierte, und "
                   "«Dienst» deklariert sie nicht. Sie ändern replicas. Was passiert?",
                   ["Die Änderung wird abgelehnt, bis owner_email entfernt ist",
                    "Die Änderung entfernt owner_email gleich mit",
                    "Die Änderung wird gespeichert; owner_email steht weiter unter «Nicht im Typ»",
                    "owner_email wandert in die freie Tabelle des Formulars"], 2),
               en=("order-service holds a property owner_email, written before Service declared its fields; Service does "
                   "not declare it. You change replicas. What happens?",
                   ["The edit is refused until owner_email is removed",
                    "The edit removes owner_email along the way",
                    "The edit is stored; owner_email stays listed under “Not in the type”",
                    "owner_email moves into the form's free grid"], 2)),
        ],
    ),
    # ------------------------------------------------------------------ 3
    dict(
        id="removal-undo",
        kind=":procedure",
        requires=["map-basics"],
        source="src-readme",
        title={"ru": "Удаление и отмена", "de": "Entfernen und Rückgängig", "en": "Removal and undo"},
        definition={
            "ru": "Удаление узла или связи запускает отсчёт в 6 секунд, который можно прервать; до его конца ничего не "
                  "пишется. Отмена — новая правка, обратная последней: ничего не стирается.",
            "de": "Das Entfernen eines Knotens oder einer Relation startet einen 6-Sekunden-Countdown, den Sie abbrechen "
                  "können; bis dahin wird nichts geschrieben. Rückgängig ist eine neue Änderung, die die letzte umkehrt.",
            "en": "Removing a node or a relation starts a 6-second countdown you can cancel; nothing is written until it "
                  "ends. An undo is a new change that reverses the last edit: nothing is erased.",
        },
        explain={
            "ru": "Удалить узел: выделите его и нажмите его действие «Удалить» (корзина). Удалить связь: × на чипе её цели в "
                  "группе этой связи в карточке. В обоих случаях вокруг ↺ начинает замыкаться кольцо: ==пока кольцо в 6 секунд не "
                  "замкнулось, ничего не записано==, а ↺ («Отмена») всё возвращает. Когда оно замкнётся, сохраняется одна "
                  "правка — узел уходит вместе со своими рёбрами — и появляется «Удалено». Удаление, которое защита всё "
                  "равно не пропустит, отклоняется сразу, а не после кольца."
                  "\n\n"
                  "Отмена ничего не стирает. Ctrl+Z (вне текстового поля) берёт вашу последнюю правку и добавляет НОВУЮ "
                  "правку с обратными операциями: удалённый узел возвращается со своими связями, поле получает прежнее "
                  "значение, добавленное ребро убирается. В журнале остаются обе — правка и её отмена, поэтому история, "
                  "лента изменений и граф на прошлый момент показывают, что было. Ctrl+Shift+Z (или Ctrl+Y) возвращает "
                  "отменённое — снова новой правкой. То же в палитре: «Отменить последнее изменение», «Вернуть отменённое»."
                  "\n\n"
                  "Стопки отмены — этого сеанса, в памяти, у каждого графа своя. Отменяются ваши правки с момента загрузки "
                  "страницы: не правки коллеги, не патч из другой системы и ничего после перезагрузки. Новая правка "
                  "очищает стопку «вернуть». В текстовом поле Ctrl+Z — обычная отмена ввода браузера.",
            "de": "Einen Knoten entfernen: auswählen und seine Aktion «Entfernen» (Papierkorb) drücken. Eine Verbindung "
                  "entfernen: das × auf dem Chip ihres Ziels in der Gruppe ihrer Relation im Popup. In beiden Fällen schließt sich ein Ring um "
                  "↺: ==solange sich der 6-Sekunden-Ring nicht geschlossen hat, ist nichts geschrieben==, und ↺ "
                  "(«Abbrechen») nimmt alles zurück. Schließt er sich, wird eine Änderung gespeichert — der Knoten geht mit "
                  "seinen Kanten — und «Entfernt» erscheint. Ein Entfernen, das der Schutz ohnehin ablehnen würde, wird "
                  "sofort gemeldet, nicht erst nach dem Ring."
                  "\n\n"
                  "Rückgängig löscht nichts. Strg+Z (außerhalb eines Textfelds) nimmt Ihre letzte Änderung und hängt eine "
                  "NEUE Änderung mit den umgekehrten Operationen an: ein entfernter Knoten kommt mit seinen Verbindungen "
                  "zurück, ein Feld bekommt seinen alten Wert, eine hinzugefügte Kante geht. Im Protokoll stehen beide — die "
                  "Änderung und ihre Umkehrung —, deshalb zeigen Verlauf, Änderungs-Feed und der Graph zu einem früheren "
                  "Zeitpunkt, was geschah. Strg+Umschalt+Z (oder Strg+Y) stellt wieder her, ebenfalls als neue Änderung. "
                  "Dasselbe in der Palette: «Letzte Änderung rückgängig», «Wiederherstellen»."
                  "\n\n"
                  "Die Stapel gehören zu dieser Sitzung, im Speicher, je Graph einer. Rückgängig machen Sie Ihre eigenen "
                  "Änderungen seit dem Laden der Seite: nicht die einer Kollegin, nicht einen Patch aus einem anderen System "
                  "und nichts nach einem Neuladen. Eine neue Änderung leert den Stapel zum Wiederherstellen. In einem "
                  "Textfeld ist Strg+Z das Rückgängig des Browsers für den Text.",
            "en": "Remove a node: select it and press its “Remove” action (the trash). Remove a link: the × on its target's chip "
                  "in that relation's group in the popup. Either way a ring starts closing round ↺: ==nothing is written until "
                  "the 6-second ring closes==, and ↺ (“Cancel”) takes it all back. When it closes, one change is stored — "
                  "the node goes with its edges — and “Removed” appears. A removal the guard would refuse anyway is said at "
                  "once, not after the ring."
                  "\n\n"
                  "Undo erases nothing. Ctrl+Z (outside a text field) takes your last edit and appends a NEW change whose "
                  "ops reverse it: a removed node comes back with its links, a field gets its old value, an added edge "
                  "goes. The log keeps both — the edit and its reversal — so the history, the change feed and the graph as "
                  "it stood still show what happened. Ctrl+Shift+Z (or Ctrl+Y) redoes, again as a new change. The palette "
                  "has the same: “Undo the last change”, “Redo”."
                  "\n\n"
                  "The stacks are this session's, in memory, one per graph. You undo your own edits since the page loaded: "
                  "not a colleague's, not a patch from another system, and nothing after a reload. A new edit clears the "
                  "redo stack. Inside a text field Ctrl+Z is the browser's own text undo.",
        },
        example={
            "ru": "1. В карточке fraud-scoring, в группе «вызывает →», нажмите × на чипе «Сервис учётных записей»: кольцо пошло. Через три "
                  "секунды нажмите ↺ — в журнале ничего нового.\n"
                  "2. Снова ×, и подождите: кольцо замкнулось, сохранена одна правка, убравшая ребро, — «Удалено».\n"
                  "3. Ctrl+Z: добавлена вторая правка, она возвращает ребро; «Отменено». Ctrl+Shift+Z: третья правка снова "
                  "его убирает; «Возвращено».\n"
                  "4. Уберите у checkout-api связь «принадлежит» → team-payments (у owned-by min 1). Отсчёт идёт как обычно: min "
                  "не запрещает удаление, а отмечает пробел. После кольца в карточке checkout-api — «Не хватает связей: "
                  "принадлежит → Команда (0/1)».",
            "de": "1. Drücken Sie im Popup von fraud-scoring, Gruppe «ruft auf →», das × auf dem Chip «Identitätsdienst»: der Ring läuft. "
                  "Nach drei Sekunden ↺ — im Protokoll steht nichts Neues.\n"
                  "2. Wieder ×, und warten: der Ring schließt sich, eine Änderung entfernt die Kante — «Entfernt».\n"
                  "3. Strg+Z: eine zweite Änderung bringt die Kante zurück; «Rückgängig gemacht». Strg+Umschalt+Z: eine "
                  "dritte entfernt sie wieder; «Wiederhergestellt».\n"
                  "4. Entfernen Sie bei checkout-api die Relation «gehört zu» → team-payments (owned-by hat min 1). Der "
                  "Countdown läuft wie immer: min verbietet das Entfernen nicht, es markiert eine Lücke. Danach steht im "
                  "Popup von checkout-api «Fehlende Verbindungen: gehört zu → Team (0/1)».",
            "en": "1. In fraud-scoring's popup, group “calls →”, press × on the chip Identity service: the ring starts. Three "
                  "seconds later press ↺ — nothing new in the log.\n"
                  "2. × again, and wait: the ring closes, one change removes the edge — “Removed”.\n"
                  "3. Ctrl+Z: a second change brings the edge back; “Undone”. Ctrl+Shift+Z: a third removes it again; "
                  "“Redone”.\n"
                  "4. Remove checkout-api's owned-by → team-payments (owned-by has min 1). The countdown runs as usual: a "
                  "min does not forbid the removal, it marks a gap. Afterwards checkout-api's popup says “Missing links: "
                  "owned by → Team (0/1)”.",
        },
        items=[
            sc(ru=("В карточке fraud-scoring вы нажали × на чипе «Сервис учётных записей» в группе «вызывает →» и через три секунды нажали ↺. Что "
                   "добавилось в журнал графа?",
                   ["Две правки: удаление и его отмена",
                    "Удаление с пометкой «отменено»",
                    "Ничего: до конца кольца ничего не пишется"], 2),
               de=("Sie drücken im Popup von fraud-scoring × auf dem Chip «Identitätsdienst» in der Gruppe «ruft auf →» und nach drei Sekunden ↺. Was "
                   "steht danach neu im Protokoll des Graphen?",
                   ["Zwei Änderungen: das Entfernen und seine Umkehrung",
                    "Ein Entfernen, als «abgebrochen» markiert",
                    "Nichts: bis der Ring sich schließt, wird nichts geschrieben"], 2),
               en=("In fraud-scoring's popup you press × on the chip Identity service in the group “calls →”, and ↺ three seconds later. "
                   "What has been added to the graph's log?",
                   ["Two changes: the removal and its reversal",
                    "A removal marked as cancelled",
                    "Nothing: nothing is written before the ring closes"], 2)),
            sc(ru=("Вы удалили notification-service, кольцо замкнулось, затем вы нажали Ctrl+Z. Что теперь в журнале?",
                   ["Только прежнее состояние: удаление вычеркнуто из журнала",
                    "Две правки: удаление и новая правка, возвращающая узел со связями",
                    "Удаление с пометкой «отменено», скрытое из истории",
                    "Одна правка: отмена заменила удаление на месте"], 1),
               de=("Sie haben notification-service entfernt, der Ring hat sich geschlossen, dann drücken Sie Strg+Z. Was "
                   "steht jetzt im Protokoll?",
                   ["Nur der alte Stand: das Entfernen ist aus dem Protokoll gestrichen",
                    "Zwei Änderungen: das Entfernen und eine neue, die den Knoten mit seinen Verbindungen zurückbringt",
                    "Das Entfernen, als «rückgängig» markiert und im Verlauf verborgen",
                    "Eine Änderung: die Umkehrung hat das Entfernen an seiner Stelle ersetzt"], 1),
               en=("You removed notification-service, the ring closed, then you pressed Ctrl+Z. What does the log hold now?",
                   ["Only the old state: the removal is struck from the log",
                    "Two changes: the removal and a new change bringing the node back with its links",
                    "The removal, flagged as undone and hidden from history",
                    "One change: the undo replaced the removal in place"], 1)),
            sc(ru=("Вы загрузили страницу и изменили replicas у order-service. Минутой позже патч из другой системы "
                   "поменял slo у checkout-api. Вы дважды нажимаете Ctrl+Z. Что произойдёт?",
                   ["Отменятся обе правки, сначала более новый патч",
                    "Отменится патч как самая новая правка, потом ваша",
                    "Ничего: отмена работает только для удалений",
                    "Отменится ваша правка replicas, второе нажатие скажет «Нечего отменять»"], 3),
               de=("Sie laden die Seite und ändern replicas bei order-service. Eine Minute später ändert ein Patch aus "
                   "einem anderen System slo bei checkout-api. Sie drücken zweimal Strg+Z. Was passiert?",
                   ["Beide werden rückgängig gemacht, zuerst der neuere Patch",
                    "Erst der Patch als neueste Änderung, dann Ihre",
                    "Nichts: Rückgängig gibt es nur für das Entfernen",
                    "Ihre replicas-Änderung wird umgekehrt, der zweite Druck meldet «Nichts rückgängig zu machen»"], 3),
               en=("You load the page and change replicas on order-service. A minute later a patch from another system "
                   "changes slo on checkout-api. You press Ctrl+Z twice. What happens?",
                   ["Both are reversed, the newer patch first",
                    "The patch is reversed first as the newest change, then yours",
                    "Nothing: undo only works for removals",
                    "Your replicas edit is reversed; the second press says “Nothing to undo”"], 3)),
        ],
    ),
    # ------------------------------------------------------------------ 4
    dict(
        id="views-scene",
        kind=":definition",
        requires=["map-basics"],
        source="src-readme",
        title={"ru": "Вид — это сцена", "de": "Eine Ansicht ist eine Szene", "en": "A view is a scene"},
        definition={
            "ru": "Карта может показывать сцену: рецепт из шагов — только эта, соседи, путь, поиск, тип, циклы, скрыть, — который "
                  "сервер заново проигрывает на графе, каким он стал. Пустой рецепт — «Домой», обычная карта.",
            "de": "Die Karte kann eine Szene zeigen: ein Rezept aus Schritten — nur dieses, Nachbarn, Pfad, Suche, "
                  "Typ, Zyklen, ausblenden —, das der Server auf dem Graphen abspielt, wie er gerade ist. Ein leeres Rezept ist «Start».",
            "en": "The map can show a scene: a recipe of steps — only this, neighbours, path, find, type, cycles, hide — that the "
                  "server replays on the graph as it stands. An empty recipe is Home, the normal map.",
        },
        explain={
            "ru": "Сцена — не снимок узлов, а рецепт. «Только эта» на payment-service — это шаг show, «Добавить соседей» "
                  "добавляет expand. Каждый шаг меняет рецепт, и ВЕСЬ рецепт уходит на сервер (POST /api/graph/scene) и "
                  "проигрывается там заново — каждый раз, за миллисекунды. Ответ — темы сцены и связи между ними, не больше "
                  "2 000 тем; карта рисует только их."
                  "\n\n"
                  '  [{"step":"show","ids":["payment-service"]},\n'
                  '   {"step":"expand","id":"payment-service","relation":"calls"}]'
                  "\n\n"
                  "Начинают с меню узла — правый клик, палец, задержанный на полсекунды, Shift+F10 на узле в фокусе или "
                  "значок у выделенного: «Только эта», «Добавить соседей» (а если связей у узла несколько — ещё пункт на "
                  "каждую: «соседи: вызывает»), «Путь к…», «Скрыть», «Найти циклы», «Все узлы типа «Сервис»»; на большом графе "
                  "первым стоит «Центр здесь». С обычной карты шаг начинает черновик, в сцене — добавляется к ней; «Только "
                  "эта» начинает рецепт заново. «Добавить соседей» из меню идёт на одну связь "
                  "(до 50 соседей); помощник и API умеют глубину до 3, одно направление и предел до 2 000. «+N» на узле в "
                  "сцене — сколько его связей ведёт за пределы сцены; нажатие добавляет этих соседей."
                  "\n\n"
                  "Полоса над картой говорит рецепт словами — «Платёжный сервис · соседи: вызывает» — и даёт ← / → по шагам "
                  "черновика, «Сохранить» и «Домой» (у сохранённого вида — ещё значок ссылки); сохранённые виды — в "
                  "выпадающем списке «Виды» слева на карте. ==«Домой» — обычная карта, и черновик не пропадает: «Назад» "
                  "вернёт его.== Esc дважды подряд (в пределах полутора секунд) — тоже «Домой»; «Назад» и «Вперёд» браузера "
                  "(Alt+← / →) тоже ходят по шагам. Раскладка зависит от "
                  "последнего шага: соседи — звёздной системой вокруг узла, путь — строками слева направо, поиск — сеткой; "
                  "«Скрыть» оставляет остальных на местах. Перетаскивание внутри сцены не запоминается.",
            "de": "Eine Szene ist kein Schnappschuss von Knoten, sondern ein Rezept. «Nur dieses» auf payment-service ist "
                  "der Schritt show, «Nachbarn hinzufügen» hängt expand an. Jeder Schritt ändert das Rezept, und das GANZE "
                  "Rezept geht an den Server (POST /api/graph/scene) und wird dort neu abgespielt — jedes Mal, in "
                  "Millisekunden. Die Antwort sind die Themen der Szene und die Verbindungen zwischen ihnen, höchstens "
                  "2 000 Themen; die Karte zeichnet nur sie."
                  "\n\n"
                  '  [{"step":"show","ids":["payment-service"]},\n'
                  '   {"step":"expand","id":"payment-service","relation":"calls"}]'
                  "\n\n"
                  "Sie beginnen im Knotenmenü — Rechtsklick, ein eine halbe Sekunde gehaltener Finger, Umschalt+F10 auf dem "
                  "fokussierten Knoten oder das Symbol am ausgewählten: «Nur dieses», «Nachbarn hinzufügen» (hat der Knoten "
                  "mehrere Relationen, zusätzlich ein Eintrag je Relation: «Nachbarn: ruft auf»), «Pfad zu…», «Ausblenden», "
                  "«Zyklen finden», «Alle Knoten vom Typ „Dienst“»; auf einem großen Graphen steht «Hier zentrieren» "
                  "zuoberst. Von der normalen Karte aus beginnt ein Schritt einen Entwurf, in einer Szene kommt er hinzu; "
                  "«Nur dieses» beginnt das Rezept neu. «Nachbarn hinzufügen» im Menü geht eine Verbindung weit (bis 50 Nachbarn); der "
                  "Assistent und die API können Tiefe bis 3, eine Richtung und ein Limit bis 2 000. «+N» an einem Knoten "
                  "einer Szene zählt seine Verbindungen aus der Szene hinaus; ein Tipp holt diese Nachbarn dazu."
                  "\n\n"
                  "Die Leiste über der Karte sagt das Rezept in Worten — «Zahlungsdienst · Nachbarn: ruft auf» — mit ← / → "
                  "durch die Schritte des Entwurfs, «Speichern» und «Start» (bei einer gespeicherten Ansicht dazu das "
                  "Link-Symbol); die gespeicherten Ansichten stehen in der Ausklappliste «Ansichten» links auf der Karte. "
                  "==«Start» ist die normale Karte, und der Entwurf geht nicht verloren: «Zurück» bringt ihn wieder.== "
                  "Zweimal Esc (innerhalb von anderthalb Sekunden) führt ebenfalls zu «Start»; Zurück und Vorwärts des "
                  "Browsers (Alt+← / →) gehen ebenfalls durch die Schritte. Die Anordnung folgt dem letzten Schritt: Nachbarn als "
                  "Sternsystem um den Knoten, ein Pfad in Zeilen von links nach rechts, eine Suche als Raster; Ausblenden "
                  "lässt die übrigen an ihrem Platz. Ein Ziehen in einer Szene wird nicht gemerkt.",
            "en": "A scene is not a snapshot of nodes; it is a recipe. “Show only this” on payment-service is the step show, "
                  "“Add neighbours” appends expand. Every step changes the recipe, and the WHOLE recipe goes to the server "
                  "(POST /api/graph/scene) and is replayed there — every time, in milliseconds. The answer is the scene's "
                  "topics and the links among them, at most 2 000 topics; the map draws only those."
                  "\n\n"
                  '  [{"step":"show","ids":["payment-service"]},\n'
                  '   {"step":"expand","id":"payment-service","relation":"calls"}]'
                  "\n\n"
                  "Start from the node menu — a right-click, a finger held still for half a second, Shift+F10 on a focused "
                  "node, or the chip on the selected one: “Show only this”, “Add neighbours” (and, when the node has several "
                  "relations, one item per relation: “neighbours: calls”), “Path to…”, “Hide”, “Find cycles”, “Every "
                  "«Service» node”; on a big graph “Centre here” comes first. From the normal map a step starts a draft; in "
                  "a scene it adds to it; “Show only this” starts the recipe afresh. The menu's "
                  "“Add neighbours” goes one link out (up to 50 neighbours); the assistant and the API can go to depth 3, "
                  "one direction, a limit up to 2 000. A node's “+N” in a scene counts its links leading out of the scene; "
                  "a tap on it adds those neighbours."
                  "\n\n"
                  "The bar over the map says the recipe in words — “Payment service · neighbours: calls” — with ← / → "
                  "through the draft's steps, Save and Home (and, on a saved view, its link icon); the saved views are in "
                  "the “Views” drop-down on the left of the map. ==Home is the normal map, and the draft is not lost: Back "
                  "returns to it.== Escape twice (within a second and a half) is Home too; the browser's Back and Forward "
                  "(Alt+← / →) walk the steps as well. The layout follows "
                  "the last step: neighbours as a star system round the node, a path as rows left to right, a search as a "
                  "grid; Hide leaves the rest where they stood. A drag inside a scene is not remembered.",
        },
        example={
            "ru": "1. На обычной карте щёлкните правой кнопкой по payment-service → «Только эта». Рецепт: [show]; на карте "
                  "один узел с «+9» — у него девять связей.\n"
                  "2. Снова меню → «соседи: вызывает». Рецепт: [show, expand calls]; вокруг payment-service звёздной системой "
                  "checkout-api, fraud-scoring, ledger-service, notification-service, order-service.\n"
                  "3. Меню fraud-scoring → «Скрыть»: он исчез, остальные не сдвинулись.\n"
                  "4. ← — снова видно fraud-scoring; → — опять скрыт.\n"
                  "5. «Домой»: обычная карта. ← возвращает черновик целиком.\n"
                  "6. Появится ребро payment-service «вызывает» к новому сервису — при следующем проигрывании рецепта он тоже "
                  "встанет в сцену.",
            "de": "1. Auf der normalen Karte Rechtsklick auf payment-service → «Nur dieses». Rezept: [show]; auf der Karte "
                  "ein Knoten mit «+9» — er hat neun Verbindungen.\n"
                  "2. Wieder das Menü → «Nachbarn: ruft auf». Rezept: [show, expand calls]; um payment-service als "
                  "Sternsystem checkout-api, fraud-scoring, ledger-service, notification-service, order-service.\n"
                  "3. Menü von fraud-scoring → «Ausblenden»: er verschwindet, die anderen bleiben stehen.\n"
                  "4. ← — fraud-scoring ist wieder da; → — wieder ausgeblendet.\n"
                  "5. «Start»: die normale Karte. ← bringt den ganzen Entwurf zurück.\n"
                  "6. Kommt eine Kante payment-service «ruft auf» zu einem neuen Dienst hinzu, steht er beim nächsten "
                  "Abspielen des Rezepts mit in der Szene.",
            "en": "1. On the normal map, right-click payment-service → “Show only this”. Recipe: [show]; one node on the "
                  "map with “+9” — it has nine links.\n"
                  "2. The menu again → “neighbours: calls”. Recipe: [show, expand calls]; round payment-service, as a star "
                  "system: checkout-api, fraud-scoring, ledger-service, notification-service, order-service.\n"
                  "3. fraud-scoring's menu → “Hide”: it goes, the others do not move.\n"
                  "4. ← — fraud-scoring is back; → — hidden again.\n"
                  "5. Home: the normal map. ← brings the whole draft back.\n"
                  "6. When an edge payment-service “calls” a new service appears, the next replay of the recipe puts that "
                  "service in the scene too.",
        },
        items=[
            sc(ru=("Вы собрали черновик: «Только эта» на payment-service, потом соседи. Затем нажали «Домой». Что стало с "
                   "черновиком?",
                   ["Он сохранился на сервере как вид",
                    "Он пропал: «Домой» очищает рецепт",
                    "Он цел: «Назад» вернёт его, на сервере ничего не сохранено",
                    "Он остался на карте, «Домой» только сдвинул её"], 2),
               de=("Sie bauen einen Entwurf: «Nur dieses» auf payment-service, dann die Nachbarn. Dann drücken Sie «Start». "
                   "Was ist mit dem Entwurf?",
                   ["Er ist als Ansicht auf dem Server gespeichert",
                    "Er ist weg: «Start» leert das Rezept",
                    "Er ist noch da: «Zurück» bringt ihn wieder, gespeichert ist nichts",
                    "Er bleibt auf der Karte, «Start» hat sie nur verschoben"], 2),
               en=("You build a draft: “Show only this” on payment-service, then its neighbours. Then you press Home. "
                   "What became of the draft?",
                   ["It was saved on the server as a view",
                    "It is gone: Home clears the recipe",
                    "It is intact: Back returns to it, nothing was stored",
                    "It stays on the map; Home only moved it"], 2)),
            sc(ru=("Рецепт [show payment-service, expand payment-service по calls]. Коллега добавляет новый сервис, который "
                   "payment-service вызывает (calls). Что покажет следующее проигрывание рецепта?",
                   ["Тех же пятерых: сцена хранит узлы, найденные в первый раз",
                    "Новый сервис тоже: шаги проигрываются на графе, каким он стал",
                    "Новый сервис, но только если рецепт сохранён и закреплён"], 1),
               de=("Rezept [show payment-service, expand payment-service über calls]. Ein Kollege fügt einen neuen Dienst "
                   "hinzu, den payment-service aufruft (calls). Was zeigt das nächste Abspielen des Rezepts?",
                   ["Dieselben fünf: die Szene speichert die beim ersten Mal gefundenen Knoten",
                    "Auch den neuen Dienst: die Schritte laufen auf dem Graphen, wie er jetzt ist",
                    "Den neuen Dienst, aber nur, wenn das Rezept gespeichert und angeheftet ist"], 1),
               en=("A recipe [show payment-service, expand payment-service over calls]. A colleague adds a new service "
                   "that payment-service calls. What does the next replay of the recipe show?",
                   ["The same five: a scene stores the nodes found the first time",
                    "The new service too: the steps are replayed on the graph as it stands",
                    "The new service, but only if the recipe is saved and pinned"], 1)),
            sc(ru=("В сцене на узле стоит «+3». Что делает нажатие на него?",
                   ["Добавляет в сцену соседей за этими тремя связями — шагом expand",
                    "Открывает карточку узла на «Связях»",
                    "Переносит окно графа к этому узлу",
                    "Показывает три узла только до конца визита, мимо рецепта"], 0),
               de=("In einer Szene trägt ein Knoten «+3». Was bewirkt ein Tipp darauf?",
                   ["Holt die Nachbarn hinter diesen drei Verbindungen in die Szene — als Schritt expand",
                    "Öffnet das Popup des Knotens bei «Relationen»",
                    "Verschiebt das Fenster des Graphen zu diesem Knoten",
                    "Zeigt drei Knoten nur für diesen Besuch, am Rezept vorbei"], 0),
               en=("In a scene, a node shows “+3”. What does a tap on it do?",
                   ["Adds the neighbours behind those three links to the scene — an expand step",
                    "Opens the node's popup at “Relations”",
                    "Moves the graph's window to that node",
                    "Shows three nodes for this visit only, outside the recipe"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 5
    dict(
        id="views-paths",
        kind=":procedure",
        requires=["views-scene"],
        source="src-install",
        title={"ru": "Пути и циклы", "de": "Pfade und Zyklen", "en": "Paths and cycles"},
        definition={
            "ru": "«Путь к…» показывает кратчайшие цепочки между двумя узлами — сервер ищет их по всему графу. «Найти "
                  "циклы» показывает узлы, лежащие на замкнутой цепочке связей, каждый цикл — кольцом.",
            "de": "«Pfad zu…» zeigt die kürzesten Ketten zwischen zwei Knoten — der Server sucht sie im ganzen Graphen. "
                  "«Zyklen finden» zeigt die Knoten auf einem gerichteten Kreis von Verbindungen, jeden Zyklus als Ring.",
            "en": "“Path to…” shows the shortest chains between two nodes, found by the server over the whole graph. "
                  "“Find cycles” shows the nodes that sit on a directed loop of links, each loop as a ring.",
        },
        explain={
            "ru": "Выберите «Путь к…» в меню первого узла, потом нажмите на второй — или найдите его через Ctrl+K; Esc "
                  "отменяет. Сервер ищет в ширину сразу с обоих концов по текущим связям (кроме grounded-in): по умолчанию "
                  "в обе стороны и не длиннее 6 связей (max-length, максимум 12), и возвращает до 3 кратчайших цепочек "
                  "(max-paths, максимум 10). Каждая цепочка — строка слева направо от начала; узел, общий для нескольких "
                  "цепочек, рисуется один раз."
                  "\n\n"
                  "Направление решает, о чём вы спросили. Без направления edge-gateway доходит до ledger-service за три "
                  "связи двумя путями: через checkout-api и payment-service («вызывает») — и через checkout-api и team-payments, "
                  "потому что оба сервиса принадлежат одной команде. Ограничьте одной связью (relation: calls) или идите "
                  "по стрелкам (directed: true) — останется только цепочка вызовов. Меню берёт значения по умолчанию; "
                  "инструмент помощника view-path принимает relation и max_length, API — все четыре."
                  "\n\n"
                  '  POST /api/graph/path {"graph":"urn:acme:platform:prod",\n'
                  '    "from":"edge-gateway","to":"ledger-service","relation":"calls"}'
                  "\n\n"
                  "Если пути нет, полоса скажет почему — словами сервера: «Путь не найден (no path within 6 links)» или "
                  "«gave up after visiting N topics», если обойдено больше 200 000 тем. ==Шаг cycles находит каждую группу "
                  "из нескольких узлов, где по стрелкам можно вернуться в начало==, и узел со связью на себя; "
                  "детерминированно: тот же граф — тот же ответ. «Найти циклы» есть в меню любого узла: новый черновик с "
                  "циклами всего графа по всем связям — с какого узла начали, не важно. Нет циклов — полоса говорит «Циклов "
                  "нет», и «Сохранить» нет. Циклы одной связи — через помощника («покажи циклы по «вызывает»», инструмент "
                  "view-cycles), POST /api/graph/cycles или MCP find-cycles.",
            "de": "Wählen Sie «Pfad zu…» im Menü des ersten Knotens und tippen Sie dann den zweiten an — oder suchen Sie ihn "
                  "mit Strg+K; Esc bricht ab. Der Server sucht in die Breite, von beiden Enden zugleich, über die aktuellen "
                  "Verbindungen (außer grounded-in): standardmäßig in beide Richtungen und höchstens 6 Verbindungen weit "
                  "(max-length, bis 12), und liefert bis zu 3 kürzeste Ketten (max-paths, bis 10). Jede Kette ist eine "
                  "Zeile von links nach rechts ab dem Start; ein Knoten auf mehreren Ketten steht nur einmal da."
                  "\n\n"
                  "Die Richtung entscheidet, was Sie fragen. Ohne Richtung erreicht edge-gateway den ledger-service in drei "
                  "Verbindungen auf zwei Wegen: über checkout-api und payment-service («ruft auf») — und über checkout-api und "
                  "team-payments, weil beide Dienste demselben Team gehören. Beschränken Sie auf eine Relation (relation: "
                  "calls) oder folgen Sie den Pfeilen (directed: true), und nur die Aufrufkette bleibt. Das Menü nimmt die "
                  "Standardwerte; das Werkzeug view-path des Assistenten nimmt relation und max_length, die API alle vier."
                  "\n\n"
                  '  POST /api/graph/path {"graph":"urn:acme:platform:prod",\n'
                  '    "from":"edge-gateway","to":"ledger-service","relation":"calls"}'
                  "\n\n"
                  "Gibt es keinen Pfad, sagt die Leiste warum, mit den Worten des Servers: «Kein Pfad gefunden (no path "
                  "within 6 links)» oder «gave up after visiting N topics», wenn mehr als 200 000 Themen besucht wurden. "
                  "==Der Schritt cycles findet jede Gruppe aus mehreren Knoten, in der man den Pfeilen folgend zum Anfang "
                  "zurückkommt==, und einen Knoten mit einer Verbindung auf sich selbst; deterministisch: derselbe Graph, "
                  "dieselbe Antwort. «Zyklen finden» steht im Menü jedes Knotens: ein neuer Entwurf mit den Zyklen des "
                  "ganzen Graphen über alle Relationen — von welchem Knoten aus, ist gleich. Gibt es keine, sagt die Leiste "
                  "«Keine Zyklen», und «Speichern» fehlt. Zyklen einer Relation — über den Assistenten («zeig die Zyklen "
                  "über „ruft auf“», Werkzeug view-cycles), POST /api/graph/cycles oder MCP find-cycles.",
            "en": "Pick “Path to…” in the first node's menu, then tap the other node — or find it with Ctrl+K; Escape "
                  "cancels. The server searches breadth-first from both ends at once over the current links (grounded-in "
                  "aside): by default in both directions and no longer than 6 links (max-length, at most 12), and returns "
                  "up to 3 shortest chains (max-paths, at most 10). Each chain is a row, left to right from the start; a "
                  "node on several chains is drawn once."
                  "\n\n"
                  "Direction decides what you asked. Without it, edge-gateway reaches ledger-service in three links two "
                  "ways: through checkout-api and payment-service (calls) — and through checkout-api and team-payments, "
                  "because both services are owned by the same team. Restrict it to one relation (relation: calls) or "
                  "follow the arrows (directed: true) and only the call chain is left. The menu uses the defaults; the "
                  "assistant's view-path tool takes relation and max_length, the API all four."
                  "\n\n"
                  '  POST /api/graph/path {"graph":"urn:acme:platform:prod",\n'
                  '    "from":"edge-gateway","to":"ledger-service","relation":"calls"}'
                  "\n\n"
                  "When there is none, the bar says why in the server's words: “No path found (no path within 6 links)”, "
                  "or “gave up after visiting N topics” past 200 000 visited. ==The step cycles finds every group of "
                  "several nodes where following the arrows brings you back to the start==, and a node linked to itself; "
                  "deterministic: the same graph gives the same answer. “Find cycles” is in every node's menu: a new draft "
                  "of the whole graph's loops over every relation — whichever node you started from. With none, the bar "
                  "says “No cycles” and there is no Save. The loops of one relation: through the assistant (“show the "
                  "cycles of calls”, its view-cycles tool), POST /api/graph/cycles or MCP find-cycles.",
        },
        example={
            "ru": "1. Меню checkout-api → «Путь к…», нажмите notification-service. Две цепочки по две связи, две строки: "
                  "через payment-service и через order-service.\n"
                  "2. Меню любого узла → «Найти циклы»: в полосе «Циклов нет» — payment-service вызывает order-service, "
                  "но обратно ничего не ведёт.\n"
                  "3. Разработчик добавляет order-service «вызывает» payment-service (узнавать статус платежа). Связь «вызывает» "
                  "(`calls`) не объявлена ацикличной — правка принята.\n"
                  "4. Снова «Найти циклы»: новый черновик, одно кольцо из двух узлов — payment-service и order-service, в "
                  "полосе «циклы».\n"
                  "5. Помощнику «покажи циклы по «принадлежит»» (view-cycles с relation): «Циклов нет» — по принадлежности "
                  "командам циклов нет.",
            "de": "1. Menü von checkout-api → «Pfad zu…», notification-service antippen. Zwei Ketten mit je zwei "
                  "Verbindungen, zwei Zeilen: über payment-service und über order-service.\n"
                  "2. Menü eines beliebigen Knotens → «Zyklen finden»: die Leiste sagt «Keine Zyklen» — payment-service "
                  "ruft order-service auf, aber nichts führt zurück.\n"
                  "3. Eine Entwicklerin fügt order-service «ruft auf» payment-service hinzu (um den Zahlungsstatus abzufragen). "
                  "«ruft auf» (`calls`) ist nicht als azyklisch deklariert — die Änderung wird angenommen.\n"
                  "4. Wieder «Zyklen finden»: ein neuer Entwurf, ein Ring aus zwei Knoten — payment-service und "
                  "order-service, in der Leiste «Zyklen».\n"
                  "5. An den Assistenten «zeig die Zyklen über „gehört zu“» (view-cycles mit relation): «Keine Zyklen» — über "
                  "die Zugehörigkeit zu Teams gibt es keinen Zyklus.",
            "en": "1. checkout-api's menu → “Path to…”, tap notification-service. Two chains of two links, two rows: "
                  "through payment-service and through order-service.\n"
                  "2. Any node's menu → “Find cycles”: the bar says “No cycles” — payment-service calls order-service, but "
                  "nothing leads back.\n"
                  "3. A developer adds order-service “calls” payment-service (to ask a payment's status). calls is not "
                  "declared acyclic, so the edit is stored.\n"
                  "4. “Find cycles” again: a new draft, one ring of two nodes — payment-service and order-service, the bar "
                  "saying “cycles”.\n"
                  "5. To the assistant, “show the cycles of owned-by” (view-cycles with a relation): “No cycles” — "
                  "ownership by teams has no loop.",
        },
        items=[
            sc(ru=("«Путь к…» из меню, от edge-gateway к ledger-service, значения по умолчанию. Какие цепочки вернутся?",
                   ["Только цепочка вызовов: путь всегда идёт по стрелкам",
                    "Одна кратчайшая, выбранная случайно",
                    "Никакой: edge-gateway не вызывает ledger-service напрямую",
                    "Две: через checkout-api → payment-service и через checkout-api → team-payments"], 3),
               de=("«Pfad zu…» aus dem Menü, von edge-gateway zu ledger-service, mit den Standardwerten. Welche Ketten "
                   "kommen zurück?",
                   ["Nur die Aufrufkette: ein Pfad folgt immer den Pfeilen",
                    "Eine kürzeste, zufällig gewählt",
                    "Keine: edge-gateway ruft ledger-service nicht direkt auf",
                    "Zwei: über checkout-api → payment-service und über checkout-api → team-payments"], 3),
               en=("“Path to…” from the menu, edge-gateway to ledger-service, with the defaults. Which chains come back?",
                   ["Only the call chain: a path always follows the arrows",
                    "One shortest chain, picked at random",
                    "None: edge-gateway does not call ledger-service directly",
                    "Two: through checkout-api → payment-service and through checkout-api → team-payments"], 3)),
            sc(ru=("Вам нужны только маршруты, которыми реально идёт запрос: по «вызывает» и в направлении стрелок. Что изменить?",
                   ["Задать relation calls (помощнику или в API) и directed true (только в API)",
                    "Поднять max-length до 12",
                    "Сначала скрыть team-payments, потом «Путь к…»"], 0),
               de=("Sie wollen nur Wege, die eine Anfrage wirklich nimmt: über «ruft auf» und in Pfeilrichtung. Was ändern Sie?",
                   ["relation calls setzen (Assistent oder API) und directed true (nur API)",
                    "max-length auf 12 erhöhen",
                    "Erst team-payments ausblenden, dann «Pfad zu…»"], 0),
               en=("You want only the routes a request really takes: over calls, in their direction. What do you change?",
                   ["Ask with relation calls (assistant or API) and directed true (API only)",
                    "Raise max-length to 12",
                    "Hide team-payments first, then “Path to…”"], 0)),
            sc(ru=("Сегодняшний граф: payment-service вызывает order-service, обратной связи нет. Что покажет «Найти циклы» из меню узла?",
                   ["payment-service и order-service — кольцом",
                    "«Циклов нет»: из order-service никакая цепочка не ведёт обратно",
                    "Все узлы, у которых две связи и больше"], 1),
               de=("Der heutige Graph: payment-service ruft order-service auf, zurück führt nichts. Was zeigt «Zyklen "
                   "finden» aus dem Knotenmenü?",
                   ["payment-service und order-service — als Ring",
                    "«Keine Zyklen»: von order-service führt keine Kette zurück",
                    "Alle Knoten mit zwei oder mehr Verbindungen"], 1),
               en=("Today's graph: payment-service calls order-service, nothing leads back. What does “Find cycles” "
                   "in the node menu show?",
                   ["payment-service and order-service, as a ring",
                    "“No cycles”: no chain leads back from order-service",
                    "Every node with two or more links"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 6
    dict(
        id="views-find",
        kind=":procedure",
        requires=["views-scene"],
        source="src-install",
        title={"ru": "Найти, выбрать, скрыть", "de": "Finden, auswählen, ausblenden", "en": "Find, select, hide"},
        definition={
            "ru": "find добавляет узлы, связанные со словами, — по словам (полнотекстовый поиск) и по смыслу (векторы); "
                  "select — узлы типа по значениям полей; hide убирает узлы. Палитра ищет во всём графе или только в виде.",
            "de": "find fügt die Knoten zu Wörtern hinzu — nach Wörtern (Volltext) und nach Bedeutung (Vektoren); select "
                  "die Knoten eines Typs nach Feldwerten; hide nimmt Knoten weg. Die Palette sucht im ganzen Graphen oder nur in der Ansicht.",
            "en": "find adds the nodes related to some words — by words (full-text) and by meaning (vectors); select adds "
                  "a type's nodes by field values; hide takes nodes away. The palette searches the whole graph or the view.",
        },
        explain={
            "ru": "find — гибридный поиск сервера по всему графу: полнотекстовый по словам и, если у графа есть векторы, "
                  "близость по смыслу — «выкатка» найдёт и узел про деплой. У каждой находки сказано, почему она нашлась: "
                  "words, meaning или both; лучшие первыми, сеткой. Без векторов (нет модели эмбеддингов или граф только что "
                  "залит) ищутся одни слова, и ответ это говорит. В чате наберите /find card payments — находки встанут на "
                  "карту без помощника — или попросите помощника: «найди всё про возвраты»."
                  "\n\n"
                  "select берёт тип и значения полей: все узлы типа «Сервис» с tier critical, или replicas от 8. В where — значение, "
                  "список значений или {min, max}; находки по названию, по 200 за раз (limit, from). В меню узла "
                  "«Все узлы типа «Сервис»» — тот же шаг без условий: все узлы его типа (в графе обучения пункта нет); с "
                  "условиями — через помощника (view-select) или POST /api/graph/select."
                  "\n\n"
                  '  {"step":"select","type":"Service",\n'
                  '   "where":{"tier":"critical","replicas":{"min":8}}}'
                  "\n\n"
                  "hide убирает узлы из сцены — «Скрыть» в меню узла; через помощника — и целый тип. С обычной карты он "
                  "начинает черновик «всё, кроме этого». Граф при этом не меняется. Не путайте с «Фильтр по свойству» на "
                  "карте: он только приглушает неподходящие узлы, это не шаг и он не сохраняется."
                  "\n\n"
                  "Палитра (Ctrl+K) по умолчанию ищет во всём графе; в виде его узлы идут первыми, с пометкой «в виде». Tab "
                  "переключает «Этот вид» / «Весь граф» (запоминается для вида). Узел вне вида предлагает «В вид» (Enter — он "
                  "встанет со своими связями к показанному) или «Отдельно» (Shift+Enter — новый черновик из него одного). "
                  "==«В вид» записывает сцену как show — фиксированный список узлов==: прежние шаги в рецепте больше не "
                  "участвуют.",
            "de": "find ist die hybride Suche des Servers im ganzen Graphen: Volltext über die Wörter und, wenn der Graph "
                  "Vektoren hat, Nähe in der Bedeutung — «Rollout» findet auch einen Knoten über Deployment. Jeder Treffer "
                  "sagt, warum er passt: words, meaning oder both; die besten zuerst, als Raster. Ohne Vektoren (kein "
                  "Embedding-Modell oder der Graph wurde gerade importiert) wird nur nach Wörtern gesucht, und die Antwort "
                  "sagt es. Tippen Sie im Chat /find card payments — die Treffer kommen ohne den Assistenten auf die Karte — "
                  "oder bitten Sie den Assistenten: «finde alles über Erstattungen»."
                  "\n\n"
                  "select nimmt einen Typ und Feldwerte: jeder Knoten vom Typ «Dienst» mit tier critical oder replicas ab 8. where nimmt "
                  "einen Wert, eine Liste von Werten oder {min, max}; die Treffer nach Titel, 200 auf einmal (limit, from). "
                  "Im Knotenmenü ist «Alle Knoten vom Typ „Dienst“» derselbe Schritt ohne Bedingung: alle Knoten seines "
                  "Typs (in einem Lerngraphen fehlt der Eintrag); mit Bedingungen über den Assistenten (view-select) oder "
                  "POST /api/graph/select."
                  "\n\n"
                  '  {"step":"select","type":"Service",\n'
                  '   "where":{"tier":"critical","replicas":{"min":8}}}'
                  "\n\n"
                  "hide nimmt Knoten aus der Szene — «Ausblenden» im Menü eines Knotens; über den Assistenten auch einen "
                  "ganzen Typ. Von der normalen Karte aus beginnt es einen Entwurf «alles außer diesem». Der Graph ändert "
                  "sich dabei nicht. Nicht zu verwechseln mit «Nach Eigenschaft filtern» auf der Karte: das blendet "
                  "unpassende Knoten nur ab, ist kein Schritt und wird nicht gespeichert."
                  "\n\n"
                  "Die Palette (Strg+K) sucht standardmäßig im ganzen Graphen; in einer Ansicht kommen deren Knoten zuerst, "
                  "markiert «in der Ansicht». Tab wechselt zwischen «Diese Ansicht» und «Ganzer Graph» (je Ansicht gemerkt). "
                  "Ein Knoten außerhalb bietet «In die Ansicht» (Enter — er kommt mit seinen Verbindungen zum Gezeigten) "
                  "oder «Für sich» (Umschalt+Enter — ein neuer Entwurf nur aus ihm). ==«In die Ansicht» schreibt die Szene "
                  "als show — eine feste Liste von Knoten==: die früheren Schritte zählen im Rezept nicht mehr.",
            "en": "find is the server's hybrid search over the whole graph: full-text over the words and, when the graph "
                  "has vectors, nearness in meaning — “rollout” finds a node about deployment too. Every hit says why it "
                  "matched: words, meaning or both; the best first, as a grid. Without vectors (no embedding model, or the "
                  "graph was just imported) only words are searched, and the answer says so. Type /find card payments in "
                  "the chat — the hits land on the map without the assistant — or ask the assistant: “find everything about "
                  "refunds”."
                  "\n\n"
                  "select takes a type and field values: every Service with tier critical, or replicas from 8. where takes "
                  "a value, a list of values or {min, max}; hits come by title, 200 at a time (limit, from). The node "
                  "menu's “Every «Service» node” is the same step with no condition: every node of its type (a learning "
                  "graph has no such item); with conditions, through the assistant (view-select) or POST /api/graph/select."
                  "\n\n"
                  '  {"step":"select","type":"Service",\n'
                  '   "where":{"tier":"critical","replicas":{"min":8}}}'
                  "\n\n"
                  "hide takes nodes out of the scene — “Hide” in a node's menu; through the assistant a whole type too. "
                  "From the normal map it starts a draft of “everything but this”. The graph does not change. Not to be "
                  "confused with “Filter by property” on the map: it only dims the nodes that do not match, it is not a "
                  "step and is not saved."
                  "\n\n"
                  "The palette (Ctrl+K) searches the whole graph by default; in a view its nodes come first, marked “in "
                  "view”. Tab switches between “This view” and “Whole graph” (remembered per view). A node outside the "
                  "view offers “Add to this view” (Enter — it joins with its links to what is shown) or “Open on its own” "
                  "(Shift+Enter — a new draft of it alone). ==“Add to this view” writes the scene as a show — a fixed list "
                  "of nodes==: the earlier steps no longer count in the recipe.",
        },
        example={
            "ru": "1. Помощнику: «покажи критичные сервисы, у которых не меньше 8 реплик». Он вызывает view-select; сетка "
                  "из пяти, по названию: API каталога, API оформления заказа, Входной шлюз, Платёжный сервис, Сервис учётных записей.\n"
                  "2. Меню узла «Входной шлюз» → «Скрыть». Рецепт: [select, hide]. Сохранённый, он через месяц покажет и новый "
                  "критичный сервис, а «Входной шлюз» останется скрытым.\n"
                  "3. Ctrl+K, «книги»: «Сервис главной книги» вне вида. Enter («В вид») — он встал рядом со связью к узлу «Платёжный "
                  "сервис»; рецепт теперь один show из пяти узлов, в полосе «тем: 5».\n"
                  "4. «Фильтр по свойству» language = java приглушает узлы на карте, рецепт не трогает.",
            "de": "1. An den Assistenten: «zeig die kritischen Dienste mit mindestens 8 Replikas». Er ruft view-select; "
                  "ein Raster aus fünf, nach Titel: Checkout-API, Edge-Gateway, Identitätsdienst, Katalog-API, "
                  "Zahlungsdienst.\n"
                  "2. Menü von «Edge-Gateway» → «Ausblenden». Rezept: [select, hide]. Gespeichert zeigt es in einem Monat auch "
                  "einen neuen kritischen Dienst, «Edge-Gateway» bleibt ausgeblendet.\n"
                  "3. Strg+K, «Hauptbuch»: «Hauptbuch-Dienst» liegt außerhalb. Enter («In die Ansicht») — er steht da, mit seiner "
                  "Verbindung zum «Zahlungsdienst»; das Rezept ist jetzt ein show aus fünf Knoten, die Leiste sagt «5 Themen».\n"
                  "4. «Nach Eigenschaft filtern» language = java blendet Knoten auf der Karte ab, das Rezept bleibt.",
            "en": "1. To the assistant: “show the critical services with at least 8 replicas”. It calls view-select; a "
                  "grid of five, by title: Catalog API, Checkout API, Edge gateway, Identity service, Payment service.\n"
                  "2. Edge gateway's menu → “Hide”. Recipe: [select, hide]. Saved, it will show a new critical service a "
                  "month from now, with Edge gateway still hidden.\n"
                  "3. Ctrl+K, “ledger”: ledger-service is outside the view. Enter (“Add to this view”) — it joins, with its "
                  "link to Payment service; the recipe is now one show of five nodes, the bar says “5 topics”.\n"
                  "4. “Filter by property” language = java dims nodes on the map and leaves the recipe alone.",
        },
        items=[
            sc(ru=("Сохранённый рецепт [select Service where tier critical, hide edge-gateway]. Через месяц добавили новый "
                   "критичный сервис. Что покажет открытие вида?",
                   ["Тех же, что при сохранении",
                    "Снова edge-gateway: «Скрыть» действует только в черновике",
                    "И новый сервис; edge-gateway остаётся скрытым"], 2),
               de=("Gespeichertes Rezept [select Service where tier critical, hide edge-gateway]. Einen Monat später kommt "
                   "ein neuer kritischer Dienst dazu. Was zeigt das Öffnen der Ansicht?",
                   ["Dieselben wie beim Speichern",
                    "Wieder edge-gateway: Ausblenden gilt nur im Entwurf",
                    "Auch den neuen Dienst; edge-gateway bleibt ausgeblendet"], 2),
               en=("A saved recipe [select Service where tier critical, hide edge-gateway]. A month later a new critical "
                   "service is added. What does opening the view show?",
                   ["The same ones as when it was saved",
                    "edge-gateway again: Hide only works in a draft",
                    "The new service too; edge-gateway stays hidden"], 2)),
            sc(ru=("В этом виде вы выбираете ledger-service в палитре и жмёте Enter («В вид»). Каким станет рецепт?",
                   ["Одним show из показанных узлов и ledger-service — фиксированным списком",
                    "select и hide останутся, к ним добавится шаг add",
                    "ledger-service добавится только на этот визит, мимо рецепта",
                    "Палитра переключится на «Весь граф», вид закроется"], 0),
               de=("In dieser Ansicht wählen Sie ledger-service in der Palette und drücken Enter («In die Ansicht»). Was "
                   "wird aus dem Rezept?",
                   ["Ein show aus den gezeigten Knoten und ledger-service — eine feste Liste",
                    "select und hide bleiben, ein Schritt add kommt dazu",
                    "ledger-service kommt nur für diesen Besuch dazu, am Rezept vorbei",
                    "Die Palette wechselt zu «Ganzer Graph», die Ansicht schließt sich"], 0),
               en=("In that view you pick ledger-service in the palette and press Enter (“Add to this view”). What becomes "
                   "of the recipe?",
                   ["One show of the shown nodes and ledger-service — a fixed list",
                    "select and hide stay, an add step is appended",
                    "ledger-service is added for this visit only, outside the recipe",
                    "The palette switches to “Whole graph” and the view closes"], 0)),
            sc(ru=("Граф только что залили, векторов ещё нет. Вы набираете /find rollout. Что поиск может найти?",
                   ["Узлы про деплой тоже: смысл берётся прямо из названий",
                    "Только узлы с самим словом: поиску по смыслу нужны векторы",
                    "Ничего, пока векторы не посчитаны",
                    "Ничего: без модели find отклоняется"], 1),
               de=("Der Graph wurde gerade importiert, Vektoren gibt es noch nicht. Sie tippen /find rollout. Was kann die "
                   "Suche finden?",
                   ["Auch Knoten über Deployment: die Bedeutung kommt direkt aus den Titeln",
                    "Nur Knoten mit dem Wort selbst: die Suche nach Bedeutung braucht Vektoren",
                    "Nichts, bis die Vektoren berechnet sind",
                    "Nichts: ohne Modell wird find abgelehnt"], 1),
               en=("A graph was just imported and has no vectors yet. You type /find rollout. What can the search find?",
                   ["Nodes about deployment too: meaning is read straight from the titles",
                    "Only nodes with the word itself: searching by meaning needs vectors",
                    "Nothing until the vectors are computed",
                    "Nothing: without a model, find is refused"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 7
    dict(
        id="views-save",
        kind=":procedure",
        requires=["views-scene"],
        source="src-install",
        title={"ru": "Сохранённые виды", "de": "Gespeicherte Ansichten", "en": "Saved views"},
        definition={
            "ru": "Сохранённый вид — рецепт с названием, который сервер хранит рядом с графом, а не в его истории. "
                  "Закреплённый виден всем; ссылка #/v/<id> открывает его где угодно, проигранным на сегодняшнем графе.",
            "de": "Eine gespeicherte Ansicht ist ein Rezept mit Titel, das der Server neben dem Graphen aufbewahrt, nicht in "
                  "seinem Verlauf. Angeheftet sehen sie alle; der Link #/v/<id> öffnet sie überall, abgespielt auf dem heutigen Graphen.",
            "en": "A saved view is a recipe with a title, kept by the server beside the graph — not in its history. "
                  "Pinned, everyone sees it listed; its link #/v/<id> opens it anywhere, replayed on today's graph.",
        },
        explain={
            "ru": "Сцена остаётся черновиком, пока вы её не сохраните. «Сохранить» в полосе спрашивает название (сначала "
                  "там слова первого шага, до 40 знаков) и «Закрепить для всех». Сервер держит вид в своей таблице рядом с графом: id (12 "
                  "символов), граф, название, prompt, рецепт, владелец, закреплён, когда создан и изменён. ==Вид — способ "
                  "смотреть, а не знание==: это не событие, его нет ни в истории графа, ни в ленте изменений, ни в экспорте; "
                  "удаление графа удаляет и его виды."
                  "\n\n"
                  '  POST /api/graph/view-save {"graph":"urn:acme:platform:prod",\n'
                  '    "view":{"title":"Всё, чем владеет команда платежей","pinned":true,\n'
                  '      "recipe":[{"step":"expand","id":"team-payments","relation":"owned-by"}]}}'
                  "\n\n"
                  "Открытие проигрывает рецепт — миллисекунды, без вызова модели. Рецепт из expand, select, find или path "
                  "следует за графом: сервис, который на следующей неделе начнёт принадлежать team-payments, появится сам. "
                  "show — фиксированный список. Выпадающий список «Виды» слева на карте — на каждом "
                  "графе — перечисляет закреплённые и ваши (владелец — имя из настроек), закреплённые первыми: нажатие "
                  "открывает вид, значок ссылки копирует адрес, «⋯» даёт «Закрепить для всех» / «Открепить», «Переименовать "
                  "вид», «Удалить вид» (граф не меняется). Пока видов нет — «Сохранённых видов пока нет» и как их собрать. "
                  "Вид, собранный помощником, хранит ваши просьбы как prompt, и его значок «Спросить снова» отправляет их "
                  "помощнику ещё раз — он соберёт вид по сегодняшнему графу."
                  "\n\n"
                  "Открытый сохранённый вид — это адрес #/v/<id>. Отправьте ссылку: кто её откроет, увидит тот же вид — "
                  "приложение читает его (POST /api/saved-view {id}), открывает его граф и проигрывает. Сделайте шаг — и "
                  "это снова черновик (адрес уходит); «Сохранить» тогда обновит тот же вид. Входа пока нет: личный вид "
                  "только не показан в списках — прочесть его может любой, у кого есть ссылка или доступ к серверу. Через "
                  "MCP list-views даёт закреплённые, open-view проигрывает один.",
            "de": "Eine Szene bleibt ein Entwurf, bis Sie sie speichern. «Speichern» in der Leiste fragt nach einem Titel "
                  "(anfangs die Worte des ersten Schritts, bis 40 Zeichen) und «Für alle anheften». Der Server führt die Ansicht in einer eigenen "
                  "Tabelle neben dem Graphen: id (12 Zeichen), Graph, Titel, prompt, Rezept, Besitzer, angeheftet, wann "
                  "angelegt und geändert. ==Eine Ansicht ist eine Art zu schauen, kein Wissen==: sie ist kein Ereignis, steht "
                  "also weder im Verlauf des Graphen noch im Änderungs-Feed noch in einem Export; wer den Graphen löscht, "
                  "löscht seine Ansichten mit."
                  "\n\n"
                  '  POST /api/graph/view-save {"graph":"urn:acme:platform:prod",\n'
                  '    "view":{"title":"Alles, was dem Payments-Team gehört","pinned":true,\n'
                  '      "recipe":[{"step":"expand","id":"team-payments","relation":"owned-by"}]}}'
                  "\n\n"
                  "Öffnen spielt das Rezept ab — Millisekunden, ohne Modellaufruf. Ein Rezept aus expand, select, find oder "
                  "path folgt dem Graphen: ein Dienst, der nächste Woche team-payments gehört, erscheint von selbst. show ist "
                  "eine feste Liste. Die Ausklappliste «Ansichten» links auf der Karte — auf jedem "
                  "Graphen — listet die angehefteten und Ihre eigenen (Besitzer ist der Name aus den Einstellungen), "
                  "angeheftete zuerst: ein Tipp öffnet eine Ansicht, das Link-Symbol kopiert ihre Adresse, «⋯» bietet «Für "
                  "alle anheften» / «Lösen», «Ansicht umbenennen», «Ansicht löschen» (der Graph bleibt, wie er ist). Ohne "
                  "Ansichten steht dort «Noch keine gespeicherten Ansichten» und wie man eine baut. Eine Ansicht, die der "
                  "Assistent gebaut hat, behält Ihre Bitten als prompt, und ihr Symbol «Erneut fragen» schickt sie noch "
                  "einmal an den Assistenten — er baut sie auf dem heutigen Graphen neu."
                  "\n\n"
                  "Eine offene gespeicherte Ansicht ist die Adresse #/v/<id>. Schicken Sie den Link: wer ihn öffnet, sieht "
                  "dieselbe Ansicht — die App liest sie (POST /api/saved-view {id}), öffnet ihren Graphen und spielt sie ab. "
                  "Machen Sie einen Schritt, ist sie wieder ein Entwurf (die Adresse geht); «Speichern» aktualisiert dann "
                  "dieselbe Ansicht. Eine Anmeldung gibt es noch nicht: eine persönliche Ansicht ist nur nicht gelistet — "
                  "lesen kann sie jeder mit dem Link oder Zugang zum Server. Über MCP liefert list-views die angehefteten, "
                  "open-view spielt eine ab.",
            "en": "A scene stays a draft until you save it. Save in the bar asks for a title (it starts as the first step in "
                  "words, up to 40 characters) and “Pin for everyone”. The server keeps the view in a table of its own beside the graph: id (12 "
                  "characters), graph, title, prompt, recipe, owner, pinned, created and changed. ==A view is a way of "
                  "looking, not knowledge==: it is no event, so it is not in the graph's history, the change feed or an "
                  "export; deleting the graph deletes its views."
                  "\n\n"
                  '  POST /api/graph/view-save {"graph":"urn:acme:platform:prod",\n'
                  '    "view":{"title":"Payments team services","pinned":true,\n'
                  '      "recipe":[{"step":"expand","id":"team-payments","relation":"owned-by"}]}}'
                  "\n\n"
                  "Opening replays the recipe — milliseconds, no model call. A recipe of expand, select, find or path "
                  "follows the graph: a service that team-payments starts to own next week appears by itself. A show is a "
                  "fixed list. The “Views” drop-down on the left of the map — on every graph — lists "
                  "the pinned views and your own (the owner is the name in Settings), pinned first: a tap opens one, the "
                  "link icon copies its address, “⋯” offers “Pin for everyone” / “Unpin”, “Rename the view”, “Delete the "
                  "view” (the graph stays as it is). With none it says “No saved views yet” and how to make one. A view "
                  "the assistant built keeps your requests as its prompt, and its “Ask again” icon sends them to the "
                  "assistant once more, which rebuilds it on today's graph."
                  "\n\n"
                  "A saved view open on the map is its address, #/v/<id>. Send the link: whoever opens it sees the same "
                  "view — the app reads it (POST /api/saved-view {id}), opens its graph and replays it. Take a step and it "
                  "is a draft again (the address goes); Save then updates the same view. There is no sign-in yet: a "
                  "personal view is only unlisted — anyone with its link, or with access to the server, can read it. Over "
                  "MCP, list-views gives the pinned ones and open-view replays one.",
        },
        example={
            "ru": "1. «Только эта» на team-payments, затем «Добавить соседей» (у команды одна связь — «принадлежит»). В полосе: "
                  "«Команда платежей · соседи»; на карте команда и пять её сервисов.\n"
                  "2. «Сохранить»: название «Всё, чем владеет команда платежей», флажок «Закрепить для всех». «Вид «Всё, чем "
                  "владеет команда платежей» сохранён», в адресе #/v/<id>.\n"
                  "3. Значок ссылки в полосе («Копировать ссылку») — и отправьте коллеге: у неё тот же вид, проигранный "
                  "на её экране.\n"
                  "4. Через неделю refund-worker получает owned-by → team-payments: при открытии вида сервисов уже шесть.\n"
                  "5. «Виды» → «⋯» у вида → «Удалить вид»: «Удалить вид «Всё, чем владеет команда платежей»? Граф не изменится.»",
            "de": "1. «Nur dieses» auf team-payments, dann «Nachbarn hinzufügen» (das Team hat nur die Relation «gehört zu»). Die "
                  "Leiste sagt «Payments-Team · Nachbarn»; auf der Karte das Team und seine fünf Dienste.\n"
                  "2. «Speichern»: Titel «Alles, was dem Payments-Team gehört», Kästchen «Für alle anheften». «Ansicht „Alles, "
                  "was dem Payments-Team gehört“ gespeichert», in der Adresse #/v/<id>.\n"
                  "3. Das Link-Symbol in der Leiste («Link kopieren») — und an eine Kollegin schicken: sie sieht dieselbe "
                  "Ansicht, auf ihrem Bildschirm abgespielt.\n"
                  "4. Eine Woche später bekommt refund-worker owned-by → team-payments: beim Öffnen sind es sechs Dienste.\n"
                  "5. «Ansichten» → «⋯» an der Ansicht → «Ansicht löschen»: «Ansicht „Alles, was dem Payments-Team gehört“ löschen? "
                  "Der Graph bleibt unverändert.»",
            "en": "1. “Show only this” on team-payments, then “Add neighbours” (a team has one relation, owned-by). The bar "
                  "says “Payments team · neighbours”; the map shows the team and its five services.\n"
                  "2. Save: title “Payments team services”, tick “Pin for everyone”. “View «Payments team services» "
                  "saved”, and the address is #/v/<id>.\n"
                  "3. The link icon in the bar (“Copy link”), then send it to a colleague: she sees the same view, "
                  "replayed on her screen.\n"
                  "4. A week later refund-worker gets owned-by → team-payments: opening the view shows six services.\n"
                  "5. “Views” → “⋯” on the view → “Delete the view”: “Delete the view «Payments team services»? The graph "
                  "stays as it is.”",
        },
        items=[
            sc(ru=("Вы сохранили и закрепили «Всё, чем владеет команда платежей». Где этот вид хранится?",
                   ["Событием в журнале графа, как любая правка",
                    "В таблице видов рядом с графом: список «Виды» у всех, MCP list-views — не в истории графа",
                    "В хранилище вашего браузера, а ссылка передаёт его другим",
                    "В экспорте графа, узлом типа view"], 1),
               de=("Sie haben «Alles, was dem Payments-Team gehört» gespeichert und angeheftet. Wo liegt diese Ansicht?",
                   ["Als Ereignis im Protokoll des Graphen, wie jede Änderung",
                    "In der Tabelle der Ansichten neben dem Graphen: Liste «Ansichten» bei allen, MCP list-views — nicht im Verlauf",
                    "Im Speicher Ihres Browsers, der Link gibt sie weiter",
                    "Im Export des Graphen, als Knoten vom Typ view"], 1),
               en=("You saved and pinned “Payments team services”. Where is the view kept?",
                   ["As an event in the graph's log, like every edit",
                    "In the views table beside the graph: the “Views” list for everyone, MCP list-views — not in the history",
                    "In your browser's storage, the link passes it on",
                    "In the graph's export, as a node of type view"], 1)),
            sc(ru=("Коллега открывает вашу ссылку #/v/<id> через месяц, когда к team-payments присоединились ещё три "
                   "сервиса. Что она увидит?",
                   ["Пять сервисов, которые были при сохранении",
                    "Ошибку: граф изменился с момента сохранения",
                    "Все восемь: рецепт проигрывается на сегодняшнем графе"], 2),
               de=("Eine Kollegin öffnet Ihren Link #/v/<id> einen Monat später; inzwischen gehören drei weitere Dienste "
                   "zu team-payments. Was sieht sie?",
                   ["Die fünf Dienste vom Zeitpunkt des Speicherns",
                    "Einen Fehler: der Graph hat sich seitdem geändert",
                    "Alle acht: das Rezept läuft auf dem heutigen Graphen"], 2),
               en=("A colleague opens your link #/v/<id> a month later, after three more services joined team-payments. "
                   "What does she see?",
                   ["The five services there when you saved it",
                    "An error: the graph has changed since",
                    "All eight: the recipe is replayed on today's graph"], 2)),
            sc(ru=("Вы не закрепили вид. Кто может его прочесть?",
                   ["Любой, у кого есть ссылка или доступ к серверу: незакреплённый только не показан в списках",
                    "Только вы, после входа",
                    "Никто другой: сервер отказывает чужому имени владельца",
                    "Только устройство, на котором его сохранили"], 0),
               de=("Sie haben eine Ansicht nicht angeheftet. Wer kann sie lesen?",
                   ["Jeder mit dem Link oder Zugang zum Server: nicht angeheftet heißt nur nicht gelistet",
                    "Nur Sie, nach der Anmeldung",
                    "Niemand sonst: der Server lehnt fremde Besitzernamen ab",
                    "Nur das Gerät, auf dem sie gespeichert wurde"], 0),
               en=("You did not pin a view. Who can read it?",
                   ["Anyone with its link or access to the server: unpinned only means unlisted",
                    "Only you, once signed in",
                    "Nobody else: the server refuses another owner's name",
                    "Only the device it was saved on"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 8
    dict(
        id="big-window",
        kind=":definition",
        requires=["map-basics"],
        source="src-readme",
        title={"ru": "Окно большого графа", "de": "Das Fenster eines großen Graphen", "en": "A big graph's window"},
        definition={
            "ru": "Граф больше 2 000 тем не скачивается целиком: браузер держит окно — до 2 000 тем вокруг того места, где "
                  "вы находитесь, — а за остальным идёт на сервер. Карта рисует звёздную систему: тему и её окрестность.",
            "de": "Ein Graph mit mehr als 2 000 Themen wird nicht ganz geladen: der Browser hält ein Fenster — bis 2 000 "
                  "Themen um die Stelle, an der Sie sind — und fragt den Server nach dem Rest. Die Karte zeichnet ein Sternsystem.",
            "en": "A graph of more than 2 000 topics is not downloaded whole: the browser holds a window — up to 2 000 "
                  "topics around where you are — and asks the server for the rest. The map draws a star system.",
        },
        explain={
            "ru": "Граф до 2 000 тем приходит целиком. Больший — например, сгенерированный urn:acme:platform:landscape, "
                  "около 3 600 компонентов, — приходит окном: POST /api/graph/window обходит связи в SQL от центра (или от "
                  "самой связанной темы), ближние первыми, до 2 000 тем, и отдаёт их с рёбрами и дальними концами этих "
                  "рёбер. Всё остальное остаётся на сервере: хранилище событий, проекция в SQLite, полнотекстовый поиск и "
                  "векторы."
                  "\n\n"
                  "Окно ходит за вами. Откройте тему вне окна — из палитры, по ссылке, по адресу — и браузер запросит окно "
                  "вокруг неё; пока оно идёт, в панели «Смотрю, что есть на сервере…». Хаб с тысячами связей приносит не "
                  "больше 50 связей к темам вне окна; остальные посчитаны, и «+N» на узле догружает их рядом с окном."
                  "\n\n"
                  "Начиная с 500 тем карта рисует не всё окно, а звёздную систему: тема в центре, её соседи на дугах по "
                  "связям (с числом на каждой) и немного дальше. Подпись под картой: «Показаны n из m тем — рядом с «…»». "
                  "«+N» на узле раскрывает скрытое рядом, «−» сворачивает обратно. Нажатие только выделяет, правый клик — "
                  "тоже ничего не перестраивает, он открывает меню. Систему вокруг темы строит «Центр здесь» в её меню, "
                  "«Самые связанные» — последний, свёрнутый раздел списка «Виды» — и палитра: Ctrl+K без слов первыми "
                  "предлагает восемь самых связанных тем."
                  "\n\n"
                  "Что требует всего графа, спрашивает сервер: поиск в палитре находит любую тему, а не только из окна; MCP "
                  "читает такой граф частями из SQL. ==То, что читает копию в браузере, видит только окно==: «Фильтр по "
                  "свойству» так и пишет — «Фильтр видит только загруженную часть графа.»",
            "de": "Ein Graph bis 2 000 Themen kommt ganz. Ein größerer — etwa der generierte urn:acme:platform:landscape mit "
                  "rund 3 600 Komponenten — kommt als Fenster: POST /api/graph/window geht in SQL die Verbindungen ab einem "
                  "Zentrum ab (oder ab dem am stärksten verbundenen Thema), die nächsten zuerst, bis 2 000 Themen, und "
                  "schickt sie mit ihren Kanten und deren fernen Enden. Alles andere bleibt auf dem Server: der "
                  "Ereignisspeicher, die Projektion in SQLite, die Volltextsuche und die Vektoren."
                  "\n\n"
                  "Das Fenster geht mit Ihnen. Öffnen Sie ein Thema außerhalb — aus der Palette, über einen Link, eine "
                  "Adresse —, fragt der Browser nach dem Fenster um es herum; solange es unterwegs ist, steht im Panel "
                  "«Frage den Server…». Ein Hub mit Tausenden Verbindungen bringt höchstens 50 Verbindungen zu Themen "
                  "außerhalb des Fensters mit; der Rest ist gezählt, und «+N» am Knoten lädt ihn neben das Fenster nach."
                  "\n\n"
                  "Ab 500 Themen zeichnet die Karte nicht das ganze Fenster, sondern ein Sternsystem: ein Thema in der Mitte, "
                  "seine Nachbarn auf Bögen je Relation (mit ihrer Anzahl) und ein paar weiter draußen. Unter der Karte "
                  "steht «n von m Themen — rund um „…“». «+N» an einem Knoten klappt Verborgenes daneben auf, «−» klappt es "
                  "wieder zu. Ein Tipp wählt nur aus, ein Rechtsklick baut ebenfalls nichts um — er öffnet das Menü. Das System um "
                  "ein Thema baut «Hier zentrieren» in seinem Menü, ebenso «Am stärksten verbunden» — der letzte, "
                  "zugeklappte Abschnitt der Liste «Ansichten» — und die Palette: Strg+K ohne Eingabe bietet zuerst die "
                  "acht am stärksten verbundenen Themen."
                  "\n\n"
                  "Was den ganzen Graphen braucht, fragt den Server: die Suche der Palette findet jedes Thema, nicht nur die "
                  "im Fenster; MCP liest einen solchen Graphen in Teilen aus SQL. ==Was die Kopie im Browser liest, sieht nur "
                  "das Fenster==: «Nach Eigenschaft filtern» sagt es selbst — «Der Filter sieht nur den geladenen Teil des "
                  "Graphen.»",
            "en": "A graph of up to 2 000 topics comes whole. A bigger one — say the generated urn:acme:platform:landscape, "
                  "about 3 600 components — comes as a window: POST /api/graph/window walks the links in SQL from a centre "
                  "(or the most connected topic), nearest first, up to 2 000 topics, and sends them with their edges and "
                  "the far ends of those edges. Everything else stays on the server: the event store, the SQLite "
                  "projection, full-text search and the vectors."
                  "\n\n"
                  "The window follows you. Open a topic outside it — from the palette, a link, an address — and the browser "
                  "asks for the window around it; while it comes the panel says “Asking the server…”. A hub with thousands "
                  "of links brings at most 50 of its links to topics outside the window; the rest are counted, and “+N” on "
                  "the node fetches them beside the window."
                  "\n\n"
                  "Past 500 topics the map draws not the whole window but a star system: one topic in the centre, its "
                  "neighbours on arcs by relation (each with its count), and a few further out. The note under the map "
                  "says “Showing n of m topics — around «…»”. “+N” on a node opens what is hidden beside it, “−” folds it "
                  "back. A tap only selects, and a right-click rebuilds nothing either — it opens the menu. “Centre here” in a "
                  "topic's menu builds the star system round it, and so do “Most connected” — the last, folded section of "
                  "the “Views” list — and the palette: Ctrl+K with nothing typed offers the eight most connected topics "
                  "first."
                  "\n\n"
                  "What needs the whole graph asks the server: the palette's search finds any topic, not only the window's; "
                  "MCP reads such a graph in SQL parts. ==What reads the browser's copy sees only the window==: “Filter by "
                  "property” says so itself — “The filter sees only the loaded part of the graph.”",
        },
        example={
            "ru": "1. Откройте граф «Ландшафт компонентов». Сервер отдаёт окно вокруг самого связанного компонента — 2 000 из примерно "
                  "3 600; карта рисует его звёздную систему с дугами «зависит от» наружу и «нужен для» внутрь.\n"
                  "2. Ctrl+K, слово «биллинг»: поиск идёт на сервере и находит компонент вне окна — например, «Биллинг: "
                  "адаптер токенов». Откройте его — окно переезжает к нему.\n"
                  "3. На узле «+12»: нажмите — двенадцать соседей раскрылись рядом; «−» их сворачивает.\n"
                  "4. Нажмите другой компонент один раз: он выделен, система не перестроилась. Меню → «Центр здесь»: теперь "
                  "перестроилась.\n"
                  "5. «Фильтр по свойству» kind = cache приглушает только загруженные темы и предупреждает об этом.",
            "de": "1. Öffnen Sie den Graphen «Komponentenlandschaft». Der Server schickt das Fenster um die am stärksten verbundene "
                  "Komponente — 2 000 von rund 3 600; die Karte zeichnet ihr Sternsystem mit Bögen «hängt ab von» nach außen "
                  "und «wird gebraucht von» nach innen.\n"
                  "2. Strg+K, das Wort «Abrechnung»: die Suche läuft auf dem Server und findet eine Komponente außerhalb "
                  "des Fensters, etwa «Abrechnung: Token-Adapter». Öffnen Sie sie — das Fenster zieht zu ihr um.\n"
                  "3. An einem Knoten «+12»: tippen — zwölf Nachbarn klappen daneben auf; «−» klappt sie zu.\n"
                  "4. Tippen Sie einmal auf eine andere Komponente: sie ist ausgewählt, das System bleibt. Menü → «Hier "
                  "zentrieren»: jetzt baut es sich um.\n"
                  "5. «Nach Eigenschaft filtern» kind = cache blendet nur geladene Themen ab und warnt davor.",
            "en": "1. Open the landscape graph. The server sends the window around its most connected component — 2 000 of "
                  "about 3 600; the map draws its star system with “depends on” arcs in and out.\n"
                  "2. Ctrl+K, a word from a Billing component's title: the search runs on the server and finds one outside "
                  "the window. Open it — the window moves to it.\n"
                  "3. A node shows “+12”: tap it — twelve neighbours open beside it; “−” folds them back.\n"
                  "4. Tap another component once: it is selected, the star system stays. Its menu → “Centre here”: now it "
                  "rebuilds.\n"
                  "5. “Filter by property” kind = cache dims only the loaded topics, and warns that it does.",
        },
        items=[
            sc(ru=("В графе «Ландшафт компонентов» около 3 600 тем. Что держит браузер сразу после открытия?",
                   ["Все 3 600 тем, нарисованные звёздной системой",
                    "Окно: до 2 000 тем, ближайших к центру, с их рёбрами",
                    "Только те три сотни тем, которые рисует звёздная система",
                    "Ничего, пока вы не начнёте искать"], 1),
               de=("Der Graph «Komponentenlandschaft» hat rund 3 600 Themen. Was hält der Browser direkt nach dem Öffnen?",
                   ["Alle 3 600 Themen, als Sternsystem gezeichnet",
                    "Ein Fenster: bis 2 000 Themen nahe dem Zentrum, mit ihren Kanten",
                    "Nur die rund dreihundert Themen, die das Sternsystem zeichnet",
                    "Nichts, bis Sie suchen"], 1),
               en=("The landscape graph has about 3 600 topics. What does the browser hold right after opening it?",
                   ["All 3 600 topics, drawn as a star system",
                    "A window: up to 2 000 topics nearest the centre, with their edges",
                    "Only the three hundred or so topics the star system draws",
                    "Nothing until you search"], 1)),
            sc(ru=("В графе «Ландшафт компонентов» вы включаете «Фильтр по свойству» kind = cache. Какие темы он оценивает?",
                   ["Все темы: фильтр выполняется в SQL на сервере",
                    "Только соседей выделенной темы",
                    "Только темы окна — и сам об этом пишет"], 2),
               de=("Im Graphen «Komponentenlandschaft» schalten Sie «Nach Eigenschaft filtern» kind = cache ein. Welche Themen beurteilt er?",
                   ["Alle Themen: der Filter läuft in SQL auf dem Server",
                    "Nur die Nachbarn des ausgewählten Themas",
                    "Nur die Themen des Fensters — und sagt das selbst"], 2),
               en=("In landscape you turn on “Filter by property” kind = cache. Which topics does it judge?",
                   ["Every topic: the filter runs in SQL on the server",
                    "Only the selected topic's neighbours",
                    "Only the window's topics — and it says so"], 2)),
            sc(ru=("В звёздной системе графа «Ландшафт компонентов» вы один раз нажали на компонент. Что с картой?",
                   ["Звёздная система перестроилась вокруг него",
                    "Окно перезагрузилось вокруг него",
                    "Открылась его карточка",
                    "Он выделен, система та же — перестроит её «Центр здесь» в меню"], 3),
               de=("Im Sternsystem des Graphen «Komponentenlandschaft» tippen Sie einmal auf eine Komponente. Was passiert mit der Karte?",
                   ["Das Sternsystem baut sich um sie herum neu",
                    "Das Fenster wird um sie herum neu geladen",
                    "Ihr Popup öffnet sich",
                    "Sie ist ausgewählt, das System bleibt — neu baut es «Hier zentrieren» im Menü"], 3),
               en=("In landscape's star system you tap a component once. What happens to the map?",
                   ["The star system rebuilds round it",
                    "The window reloads round it",
                    "Its popup opens",
                    "It is selected, the system stays — “Centre here” in its menu rebuilds it"], 3)),
        ],
    ),
    # ------------------------------------------------------------------ 9
    dict(
        id="galaxies",
        kind=":definition",
        requires=["big-window"],
        source="src-readme",
        title={"ru": "Галактики: три уровня карты", "de": "Galaxien: drei Ebenen der Karte",
               "en": "Galaxies: the map's three levels"},
        definition={
            "ru": "Начиная с 500 тем у карты три уровня: вселенная (галактики — группы плотно связанных тем — дисками), "
                  "одна галактика и звёздная система. Отдаляйте — вверх, нажмите диск или звезду — вниз, Esc — обратно.",
            "de": "Ab 500 Themen hat die Karte drei Ebenen: Universum (Galaxien — Gruppen dicht verbundener Themen — als "
                  "Scheiben), eine Galaxie und das Sternsystem. Herauszoomen — hinauf, Scheibe oder Stern antippen — hinab, Esc — zurück.",
            "en": "Past 500 topics the map has three levels: the universe (galaxies — groups of densely linked topics — "
                  "as discs), one galaxy, and the star system. Zoom out to go up, tap a disc or star to go down, Escape to return.",
        },
        explain={
            "ru": "Галактики находит сервер — поиском сообществ Louvain по текущим связям (кроме grounded-in, направление "
                  "не важно): то же состояние графа — те же галактики. Группы меньше 10 тем (или меньше одной темы на "
                  "тысячу) вливаются в галактику, с которой связаны больше всего; галактик не больше 150; оставшиеся в "
                  "мелких группах и темы без связей только считаются. id галактики — id её самой связанной темы, имя — "
                  "название этой темы. В первый раз на большом графе поиск занимает несколько секунд («Ищем галактики…»)."
                  "\n\n"
                  "Вселенная: каждая галактика — диск по числу тем, мосты между галактиками — линии, тем толще, чем больше "
                  "связей, «Вы здесь» — на галактике звёздной системы, из которой вы пришли. Подпись считает галактики, "
                  "темы без связей и темы в мелких группах. Галактика: её 50 самых связанных тем внутри обода, самые "
                  "связанные подписаны, остальные — при наведении; соседние галактики — дисками за ободом, с числом связей "
                  "к каждой. Звёздная система: тема и её окрестность — здесь читают и правят."
                  "\n\n"
                  "Как ходить: отдаляйте звёздную систему за её границу и дальше — карта поднимется к её галактике, потом "
                  "к вселенной. Приблизьте диск или звезду за границу, нажмите на них (или Enter с клавиатуры) — спуститесь. "
                  "Цепочка «Вселенная › … › …» называет уровень и ведёт к другим. ==Esc возвращает к звёздной системе, "
                  "какой вы её оставили.== «Назад» браузера (Alt+←) идёт по пройденному шаг за шагом — галактика, "
                  "вселенная, прежние центры, — «Вперёд» обратно. Уровень строится вокруг того, что было на экране: вид не прыгает."
                  "\n\n"
                  "На уровне галактики полоса предлагает «Сохранить как вид»: шаг galaxy {hub, border: true}. Он называет "
                  "центральную тему, а не id галактики: галактики после правок находятся заново, и id меняется, когда "
                  "меняется самая связанная тема. Открытый позже, вид покажет галактику, в которой эта тема окажется, с её "
                  "границей — темами снаружи, связанными с ней, по их галактикам. У сцены уровней нет; они есть у обычной "
                  "карты.",
            "de": "Die Galaxien findet der Server — mit der Community-Erkennung Louvain über die aktuellen Verbindungen "
                  "(außer grounded-in, Richtung egal): derselbe Stand des Graphen ergibt dieselben Galaxien. Gruppen unter 10 "
                  "Themen (oder unter einem Thema von tausend) gehen in der Galaxie auf, mit der sie am meisten verbunden "
                  "sind; höchstens 150 Galaxien; was in kleinen Gruppen bleibt und Themen ohne Verbindung werden nur gezählt. "
                  "Die id einer Galaxie ist die id ihres am stärksten verbundenen Themas, ihr Name dessen Titel. Beim ersten Mal "
                  "dauert die Suche auf einem großen Graphen einige Sekunden («Galaxien werden gesucht…»)."
                  "\n\n"
                  "Universum: jede Galaxie eine Scheibe nach ihrer Themenzahl, die Brücken zwischen Galaxien Linien, umso "
                  "dicker, je mehr Verbindungen, «Sie sind hier» auf der Galaxie des Sternsystems, aus dem Sie kommen. Der "
                  "Hinweis zählt Galaxien, Themen ohne Verbindung und Themen in kleinen Gruppen. Galaxie: ihre 50 am "
                  "stärksten verbundenen Themen in einem Rand, die am stärksten verbundenen beschriftet, die übrigen beim "
                  "Darüberfahren; die Nachbargalaxien als Scheiben jenseits des Rands, mit der Zahl der Verbindungen zu "
                  "jeder. Sternsystem: ein Thema und seine Umgebung — hier lesen und bearbeiten Sie."
                  "\n\n"
                  "So bewegen Sie sich: zoomen Sie aus einem Sternsystem über seine Grenze hinaus und weiter — die Karte "
                  "steigt zu seiner Galaxie auf, dann zum Universum. Zoomen Sie über eine Scheibe oder einen Stern hinein "
                  "oder tippen Sie ihn an (Enter mit der Tastatur) — Sie steigen hinab. Die Leiste «Universum › … › …» "
                  "nennt die Ebene und führt zu den anderen. ==Esc bringt Sie zum Sternsystem zurück, wie Sie es verlassen "
                  "haben.== Zurück im Browser (Alt+←) geht den Weg Schritt für Schritt zurück — Galaxie, Universum, "
                  "frühere Zentren —, Vorwärts wieder vor. Eine Ebene bildet sich um das, was auf dem Schirm war: die Ansicht springt nicht."
                  "\n\n"
                  "Auf der Ebene einer Galaxie bietet die Leiste «Als Ansicht speichern»: den Schritt galaxy {hub, border: "
                  "true}. Er nennt das zentrale Thema, nicht die id der Galaxie: Galaxien werden nach Änderungen neu "
                  "gefunden, und die id wandert, wenn das am stärksten verbundene Thema wechselt. Später geöffnet zeigt die "
                  "Ansicht die Galaxie, in der dieses Thema dann liegt, mit ihrer Grenze — den Themen außerhalb, die mit "
                  "ihr verbunden sind, nach ihren Galaxien. Eine Szene hat keine Ebenen; die normale Karte hat sie.",
            "en": "The server finds the galaxies with Louvain community detection over the current links (grounded-in "
                  "aside, direction ignored): the same state of the graph gives the same galaxies. Groups under 10 topics "
                  "(or under one topic in a thousand) are merged into the galaxy they link to most; at most 150 galaxies; "
                  "what stays in small groups and topics with no link are only counted. A galaxy's id is its most "
                  "connected topic's id, its name that topic's title. The first time on a "
                  "big graph the search takes a few seconds (“Computing galaxies…”)."
                  "\n\n"
                  "Universe: every galaxy a disc sized by its topics, the bridges between galaxies lines as thick as they "
                  "are many, “You are here” on the galaxy of the star system you came from. The note counts galaxies, "
                  "topics with no link and topics in small groups. Galaxy: its 50 most connected topics inside a rim, the "
                  "most linked named, the rest on hover; the neighbouring galaxies as discs beyond the rim, with the "
                  "number of links to each. Star system: a topic and its neighbourhood — where you read and edit."
                  "\n\n"
                  "Moving: zoom out of a star system past its bound and keep going — the map goes up to its galaxy, then "
                  "to the universe. Zoom in on a disc or a star past the bound, or tap it (Enter from the keyboard), to go "
                  "down. The breadcrumb “Universe › … › …” names the level and leads to the others. ==Escape returns to "
                  "the star system as you left it.== The browser's Back (Alt+←) walks your way back step by step — "
                  "galaxy, universe, earlier centres — and Forward again. A level forms around what was on screen: the view does not jump."
                  "\n\n"
                  "At a galaxy level the bar offers “Save as view”: the step galaxy {hub, border: true}. It names the "
                  "central topic, not the galaxy's id: galaxies are found anew after edits, and an id moves when the most "
                  "connected topic changes. Opened later, the view shows the galaxy that topic is in by then, with its "
                  "border — the topics outside linked to it, grouped by their galaxy. A scene has no levels; the normal "
                  "map has them.",
        },
        example={
            "ru": "1. В графе «Ландшафт компонентов», в звёздной системе компонента «Биллинг: адаптер токенов», крутите колесо на отдаление. За границей карта "
                  "становится его галактикой — она названа по своему самому связанному компоненту.\n"
                  "2. Дальше: вселенная — диски примерно по одному на домен (на картинке в README их 29), «Вы здесь» на "
                  "галактике этого компонента.\n"
                  "3. Нажмите диск, названный по компоненту «Платежи: …»: его галактика встаёт там, где был диск.\n"
                  "4. Нажмите звезду — её звёздная система вырастает из неё.\n"
                  "5. Вернитесь на уровень галактики и нажмите «Сохранить как вид»: сохранён galaxy {hub, border: true} с "
                  "названием галактики.\n"
                  "6. Esc на уровне галактики или вселенной — снова звёздная система, как вы её оставили.",
            "de": "1. Im Graphen «Komponentenlandschaft», im Sternsystem der Komponente «Abrechnung: Token-Adapter», drehen Sie das Mausrad zum Herauszoomen. Hinter "
                  "der Grenze wird die Karte zu ihrer Galaxie — benannt nach ihrer am stärksten verbundenen Komponente.\n"
                  "2. Weiter: das Universum — Scheiben, etwa eine je Domäne (im Bild im README sind es 29), «Sie sind hier» "
                  "auf der Galaxie dieser Komponente.\n"
                  "3. Tippen Sie die Scheibe an, die nach einer Komponente «Zahlungen: …» heißt: ihre Galaxie entsteht dort, wo "
                  "die Scheibe war.\n"
                  "4. Tippen Sie einen Stern an — sein Sternsystem wächst aus ihm heraus.\n"
                  "5. Zurück auf der Ebene der Galaxie: «Als Ansicht speichern» speichert galaxy {hub, border: true} unter "
                  "dem Namen der Galaxie.\n"
                  "6. Esc auf der Ebene einer Galaxie oder des Universums — wieder das Sternsystem, wie Sie es verlassen haben.",
            "en": "1. In landscape, in the star system of a Billing component, turn the wheel to zoom out. Past the bound "
                  "the map becomes its galaxy — named after its most connected component.\n"
                  "2. Further: the universe — discs, about one per domain (29 in the README's picture), “You are here” on "
                  "Billing's galaxy.\n"
                  "3. Tap the disc named after a Payments component: its galaxy forms where the disc stood.\n"
                  "4. Tap a star — its star system grows out of it.\n"
                  "5. Back at a galaxy level, “Save as view” stores galaxy {hub, border: true} under the galaxy's name.\n"
                  "6. Escape at a galaxy or universe level — the star system again, as you left it.",
        },
        items=[
            sc(ru=("Почему сохранённый вид галактики хранит центральную тему, а не id галактики?",
                   ["id галактик случайны при каждом запуске сервера",
                    "Сервер вообще не хранит id галактик",
                    "Галактики находятся заново после правок, а id — это id самой связанной темы и может смениться; "
                    "тема найдёт свою галактику, какой та стала",
                    "Чтобы вид можно было открыть без графа"], 2),
               de=("Warum speichert eine gespeicherte Galaxie-Ansicht das zentrale Thema und nicht die id der Galaxie?",
                   ["Galaxie-ids sind bei jedem Serverstart zufällig",
                    "Der Server speichert überhaupt keine Galaxie-ids",
                    "Galaxien werden nach Änderungen neu gefunden, die id ist die des am stärksten verbundenen Themas und "
                    "kann wechseln; das Thema findet seine Galaxie, wie sie dann ist",
                    "Damit man die Ansicht ohne den Graphen öffnen kann"], 2),
               en=("Why does a saved galaxy view store its central topic, not the galaxy's id?",
                   ["Galaxy ids are random on each server start",
                    "The server keeps no galaxy ids at all",
                    "Galaxies are found anew after edits and the id is the top topic's, which can change; the topic finds "
                    "its galaxy as it is then",
                    "So the view opens without the graph"], 2)),
            sc(ru=("Вы на уровне вселенной и нажимаете Esc. Что произойдёт?",
                   ["Ничего: выше вселенной уровней нет",
                    "Спуск на уровень галактики",
                    "«Домой»: вид сброшен",
                    "Возврат к звёздной системе, которую вы оставили"], 3),
               de=("Sie sind auf der Ebene des Universums und drücken Esc. Was passiert?",
                   ["Nichts: über dem Universum gibt es keine Ebene",
                    "Hinab auf die Ebene der Galaxie",
                    "«Start»: die Ansicht wird zurückgesetzt",
                    "Zurück zum Sternsystem, das Sie verlassen haben"], 3),
               en=("You are at the universe level and press Escape. What happens?",
                   ["Nothing: there is no level above the universe",
                    "Down to the galaxy level",
                    "Home: the view is reset",
                    "Back to the star system you left"], 3)),
            sc(ru=("От большой галактики отходят две группы по 6 тем, связанные с ней. Что покажет для них вселенная?",
                   ["Каждую — отдельным маленьким диском",
                    "Они войдут в галактику, с которой связаны сильнее всего: группы меньше 10 тем вливаются",
                    "Ничего: их посчитают темами без связей"], 1),
               de=("An einer großen Galaxie hängen zwei Gruppen zu je 6 Themen, mit ihr verbunden. Was zeigt das Universum "
                   "für sie?",
                   ["Jede als eigene kleine Scheibe",
                    "Sie gehen in der Galaxie auf, mit der sie am meisten verbunden sind: Gruppen unter 10 Themen werden eingegliedert",
                    "Nichts: sie zählen als Themen ohne Verbindung"], 1),
               en=("Two groups of 6 topics each hang off a big galaxy, linked to it. What does the universe show for them?",
                   ["Each as a small disc of its own",
                    "They join the galaxy they link to most: groups under 10 topics are merged",
                    "Nothing: they are counted as topics with no link"], 1)),
        ],
    ),
]
