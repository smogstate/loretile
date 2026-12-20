"""Business course «Loretile for your team», part 3 «Graphs», part A: the map,
the form, removal and undo, views, big graphs. Content for build_courses.py
(see its docstring); ru, de, en written natively, nothing technical."""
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
            "ru": "Карта показывает граф, который сейчас открыт, — например, «Платформа — продакшен». Узел — кружок с "
                  "названием, ребро — линия со стрелкой. В графе своей онтологии на ребре написана подпись связи: «Платёжный "
                  "сервис» «вызывает» «Сервис заказов», «Сервис заказов» «пишет в» «Базу заказов». Подписи лежат поверх "
                  "узлов и ставятся туда, где не закрывают ни узел, ни название. Если все рёбра на карте — одна связь или их "
                  "больше 80, подписи видны только при наведении и выделении, а связи называет легенда."
                  "\n\n"
                  "Выделить и открыть — разные нажатия. Первое выделяет: вокруг узла появляется ореол, рядом — его действия "
                  "(провести связь, меню вида, удалить). ==Второе нажатие на уже выделенный узел открывает карточку==: тип, "
                  "определение, «Свойства» (поля узла) и связи, собранные по отношению и направлению: «вызывает → 4», под ним "
                  "чипы целей — «Сервис главной книги», «Сервис заказов», «Сервис уведомлений», «Скоринг мошенничества»; "
                  "входящие — со стрелкой «←»; чип открывает свой узел. Правый клик или палец, задержанный на полсекунды, "
                  "открывает меню узла, ничего не выделяя. Нажатие на подпись ребра открывает карточку узла, из которого оно "
                  "выходит, сразу со свойствами этого ребра. Если палец или мышь сдвинулись больше чем на несколько "
                  "пикселей — это перетаскивание, а не нажатие."
                  "\n\n"
                  "Узлы карта расставляет сама. Перетащите узел — он останется там, где вы его отпустили. Место запоминается "
                  "для каждого графа отдельно и только у вас: у коллеги своя раскладка. Кнопка «Разложить по кругам от "
                  "выбранного узла» раскладывает карту кругами от выбранного узла и заменяет запомненные места; переключение "
                  "раскладки их забывает. Фон двигается перетаскиванием, масштаб — колесом или двумя пальцами, Ctrl+K "
                  "открывает палитру: найти любой узел."
                  "\n\n"
                  "Карта всегда показывает один граф. Все ваши графы — на странице «Графы»: открыть, переименовать, скачать "
                  "копию, убрать в архив, удалить или завести новый.",
            "de": "Die Karte zeigt den Graphen, der gerade offen ist — etwa «Plattform — Produktion». Ein Knoten ist ein "
                  "Kreis mit Titel, eine Kante eine Linie mit Pfeil. In einem Graphen Ihrer eigenen Ontologie steht auf der "
                  "Kante der Name der Relation: «Zahlungsdienst» «ruft auf» «Bestelldienst», «Bestelldienst» «schreibt in» "
                  "«Bestelldatenbank». Die Namen liegen über den Knoten, dort, wo sie weder Knoten noch Titel verdecken. Sind "
                  "alle Kanten der Karte eine Relation oder mehr als 80, erscheinen die Namen nur beim Darüberfahren und bei "
                  "der Auswahl, und die Legende nennt die Relationen."
                  "\n\n"
                  "Auswählen und Öffnen sind zwei verschiedene Tipps. Der erste wählt aus: ein Ring um den Knoten und seine "
                  "Aktionen daneben (Verbindung ziehen, Menü der Ansicht, entfernen). ==Ein zweiter Tipp auf den schon "
                  "ausgewählten Knoten öffnet sein Popup==: Typ, Definition, «Eigenschaften» (die Felder) und die "
                  "Verbindungen, nach Relation und Richtung gruppiert: «ruft auf → 4», darunter die Ziele als Chips — "
                  "«Benachrichtigungsdienst», «Bestelldienst», «Betrugsbewertung», «Hauptbuch-Dienst»; eingehende mit «←»; "
                  "ein Chip öffnet seinen Knoten. Ein Rechtsklick oder ein eine halbe Sekunde gehaltener Finger öffnet das "
                  "Knotenmenü, ohne etwas auszuwählen. Ein Tipp auf den Namen einer Kante öffnet das Popup des Knotens, von "
                  "dem sie ausgeht, gleich mit den Eigenschaften dieser Kante. Bewegt sich der Zeiger mehr als ein paar "
                  "Pixel, ist es ein Ziehen, kein Tippen."
                  "\n\n"
                  "Die Knoten ordnet die Karte selbst an. Ziehen Sie einen Knoten, bleibt er dort, wo Sie ihn loslassen. Die "
                  "Stelle wird gemerkt, je Graph und nur bei Ihnen: Ihre Kollegin sieht ihre eigene Anordnung. «Ringförmig "
                  "um den gewählten Knoten anordnen» legt die Karte in Ringen um den ausgewählten Knoten und ersetzt die "
                  "gemerkten Stellen; ein Wechsel der Anordnung vergisst sie. Verschieben Sie die Karte am Hintergrund, "
                  "zoomen Sie mit dem Mausrad oder zwei Fingern; Strg+K öffnet die Palette, um jeden Knoten zu finden."
                  "\n\n"
                  "Die Karte zeigt immer einen Graphen. Alle Ihre Graphen stehen auf der Seite «Graphen»: öffnen, "
                  "umbenennen, eine Kopie herunterladen, archivieren, löschen oder einen neuen anlegen.",
            "en": "The map shows the graph that is open — say “Platform — production”. A node is a circle with its title, "
                  "an edge a line with an arrow. In a graph of your own ontology the edge carries its relation's label: "
                  "Payment service “calls” Order service, Order service “writes to” Orders database. The labels sit above "
                  "the nodes, placed where they cover no node and no title. When every edge drawn is one relation, or more "
                  "than 80 are drawn, the names show only on hover and selection, and the legend names the relations."
                  "\n\n"
                  "Selecting and opening are two different taps. The first selects: a halo round the node and its actions "
                  "beside it (draw a link, the views menu, remove). ==A second tap on the node already selected opens its "
                  "popup==: its type, definition, “Properties” (its fields) and its links grouped by relation and "
                  "direction: “calls → 4” with the targets below as chips — Fraud scoring, Ledger service, Notification "
                  "service, Order service; incoming ones with “←”; a chip opens its node. A right-click, or a finger held "
                  "still for half a second, opens the node menu and selects nothing. A tap on an edge's label opens the "
                  "popup of the node it starts from, with that edge's own properties shown. A press that travels more than "
                  "a few pixels is a drag, not a tap."
                  "\n\n"
                  "The map places nodes itself. Drag a node and it stays where you drop it. The spot is remembered per "
                  "graph and for you only, so a colleague sees their own layout. “Rearrange in rings around the selected "
                  "node” lays the map out in rings from the selected node and replaces the remembered spots; switching the "
                  "layout forgets them. Pan by dragging the background, zoom with the wheel or two fingers; Ctrl+K opens "
                  "the palette to find any node."
                  "\n\n"
                  "The map shows one graph at a time. All your graphs are on the “Graphs” page: open, rename, download a "
                  "copy, archive, delete, or make a new one.",
        },
        example={
            "ru": "1. Откройте «Платформа — продакшен». Нажмите на «Платёжный сервис» один раз: вокруг ореол, рядом "
                  "действия, ничего не открылось.\n"
                  "2. Нажмите на него ещё раз — открылась карточка: тип «Сервис», «Авторизует, списывает и возвращает платежи "
                  "по картам.», в «Свойствах» поля, подписанные словами («Насколько плох простой» — «Критичный»), ниже "
                  "группа «вызывает → 4» с чипами «Сервис главной книги», «Сервис заказов» и другими.\n"
                  "3. Нажмите на подпись «пишет в» у ребра «Сервис заказов» → «База заказов»: откроется карточка «Сервиса "
                  "заказов» со свойствами этого ребра.\n"
                  "4. Перетащите «Платёжный сервис» к краю и перезагрузите страницу — он там же. На ноутбуке коллеги он "
                  "стоит, где его поставила раскладка.\n"
                  "5. Выделите «Платёжный сервис» и нажмите «Разложить по кругам от выбранного узла»: круги от него; "
                  "запомненное место заменено новым.",
            "de": "1. Öffnen Sie «Plattform — Produktion». Tippen Sie einmal auf «Zahlungsdienst»: ein Ring, die Aktionen "
                  "daneben, nichts öffnet sich.\n"
                  "2. Tippen Sie noch einmal — das Popup ist offen: Typ «Dienst», «Autorisiert, bucht und erstattet "
                  "Kartenzahlungen.», unter «Eigenschaften» die Felder, in Worten beschriftet («Wie schlimm ein Ausfall "
                  "ist» — «Kritisch»), darunter die Gruppe «ruft auf → 4» mit den Chips «Hauptbuch-Dienst», «Bestelldienst» "
                  "und weiteren.\n"
                  "3. Tippen Sie auf den Namen «schreibt in» der Kante «Bestelldienst» → «Bestelldatenbank»: das Popup des "
                  "«Bestelldiensts» öffnet sich mit den Eigenschaften dieser Kante.\n"
                  "4. Ziehen Sie «Zahlungsdienst» an den Rand und laden Sie die Seite neu — er steht noch dort. Auf dem "
                  "Laptop Ihrer Kollegin steht er, wo die Anordnung ihn hinsetzt.\n"
                  "5. Wählen Sie «Zahlungsdienst» und drücken Sie «Ringförmig um den gewählten Knoten anordnen»: Ringe um "
                  "ihn; die gemerkte Stelle ist ersetzt.",
            "en": "1. Open “Platform — production”. Tap Payment service once: a halo, its actions beside it, nothing "
                  "opens.\n"
                  "2. Tap it again — the popup opens: type Service, “Authorizes, captures and refunds card payments.”, "
                  "under “Properties” its fields labelled in words (“How bad an outage is” — “Critical”), then the group "
                  "“calls → 4” with the chips Ledger service, Order service and more.\n"
                  "3. Tap the label “writes to” on the edge Order service → Orders database: Order service's popup opens "
                  "with that edge's properties.\n"
                  "4. Drag Payment service to the edge and reload — it is still there. On a colleague's laptop it stands "
                  "where the layout puts it.\n"
                  "5. Select Payment service and press “Rearrange in rings around the selected node”: rings from it; the "
                  "remembered spot is replaced.",
        },
        items=[
            sc(ru=("Вы один раз нажали на «Сервис заказов» на карте. Что произошло?",
                   ["Открылась его карточка с полями и связями",
                    "Узел выделен: ореол и его действия, ничего не открылось",
                    "Карта оставила только его и его соседей",
                    "В вид добавились его соседи"], 1),
               de=("Sie tippen einmal auf «Bestelldienst» auf der Karte. Was passiert?",
                   ["Sein Popup mit Feldern und Relationen öffnet sich",
                    "Er ist ausgewählt: ein Ring und seine Aktionen, nichts öffnet sich",
                    "Die Karte zeigt nur noch ihn und seine Nachbarn",
                    "Seine Nachbarn kommen in die Ansicht"], 1),
               en=("You tap Order service once on the map. What happens?",
                   ["Its popup opens with its fields and relations",
                    "It is selected: a halo and its actions, nothing opens",
                    "The map keeps only it and its neighbours",
                    "Its neighbours are added to a view"], 1)),
            sc(ru=("Вчера на своём ноутбуке вы перетащили «Платёжный сервис» к краю карты. Сегодня коллега открывает тот "
                   "же граф у себя. Где для неё «Платёжный сервис»?",
                   ["Там, куда вы его перетащили: места хранятся в графе",
                    "Там, куда вы его перетащили, но только после перезагрузки",
                    "Там, куда его ставит раскладка у неё: ваше место запомнено только у вас",
                    "В центре: перетащенный узел закрепляется для всех"], 2),
               de=("Gestern haben Sie auf Ihrem Laptop «Zahlungsdienst» an den Rand der Karte gezogen. Heute öffnet eine "
                   "Kollegin denselben Graphen bei sich. Wo steht «Zahlungsdienst» für sie?",
                   ["Wo Sie ihn hingezogen haben: die Stellen stehen im Graphen",
                    "Wo Sie ihn hingezogen haben, aber erst nach dem Neuladen",
                    "Wo die Anordnung ihn bei ihr hinsetzt: Ihre Stelle ist nur bei Ihnen gemerkt",
                    "In der Mitte: ein gezogener Knoten wird für alle fixiert"], 2),
               en=("Yesterday, on your laptop, you dragged Payment service to the edge of the map. Today a colleague opens "
                   "the same graph on hers. Where is Payment service for her?",
                   ["Where you dropped it: the spots are stored in the graph",
                    "Where you dropped it, but only after she reloads",
                    "Where her layout puts it: your spot is remembered for you only",
                    "In the centre: a dragged node is pinned for everyone"], 2)),
            sc(ru=("Вы перетащили несколько узлов, потом нажали «Разложить по кругам от выбранного узла» и перезагрузили "
                   "страницу. Что на карте?",
                   ["Круги: раскладка заменила запомненные места",
                    "Ваши перетащенные места: круги были только до перезагрузки",
                    "Новая раскладка с нуля: кнопка забыла места и ничего не сохранила"], 0),
               de=("Sie haben einige Knoten gezogen, dann «Ringförmig um den gewählten Knoten anordnen» gedrückt und die "
                   "Seite neu geladen. Was zeigt die Karte?",
                   ["Die Ringe: das Anordnen hat die gemerkten Stellen ersetzt",
                    "Ihre gezogenen Stellen: die Ringe galten nur bis zum Neuladen",
                    "Eine ganz neue Anordnung: der Knopf hat die Stellen vergessen und nichts gespeichert"], 0),
               en=("You dragged a few nodes, then pressed “Rearrange in rings around the selected node” and reloaded. "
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
            "ru": "Форма не хранится — она собирается из онтологии: поля самого типа «Сервис» плюс поля «Эксплуатируемого» — "
                  "общей части, которую «Сервис» берёт себе. Каждое поле получает свой ввод. Поле с выбором из списка — "
                  "выпадающий список подписанных значений: «Насколько плох простой» показывает «Критичный», «Обычный», "
                  "«Экспериментальный» на языке приложения. Поле, где можно отметить несколько значений, — флажки: "
                  "«Регионы» даёт EU West, US East, AP South. Число — числовое поле, да / нет — флажок, текст и дата — "
                  "текстовое поле (пример из онтологии, если он есть, виден в пустом поле)."
                  "\n\n"
                  "Поле подписано словами: кратким описанием из онтологии, а без него — своим именем. Обязательное отмечено "
                  "«*». Подсказка на подписи говорит, где поле объявлено: «Объявлено в: Operated»; ⓘ рядом перечисляет "
                  "словами, что поле требует: какое значение, «обязательное», границы, пример, описание. Проверка идёт прямо "
                  "при вводе: «Экземпляров в продакшене» = 500 — под полем «не больше 200», и ничего не пишется; 2.5 — "
                  "«целое число». ==Значение записывается по Enter, при уходе из поля или при выборе — одна правка на одно "
                  "изменение==, а последнее слово за проверкой при записи: если правку не примут, она откатится, а "
                  "объяснение встанет под полем."
                  "\n\n"
                  "Поле, в котором лежит набор ключей или список (кроме флажков), правится деревом: поле ввода появляется, "
                  "только когда вы нажмёте на ключ или значение; «+ добавить ключ» / «+ добавить элемент», значок вида "
                  "превращает значение в текст, число, да / нет, объект или список. Тем же деревом правится любое свободное "
                  "свойство, в котором объект или список."
                  "\n\n"
                  "Тип без объявленных полей получает свободную таблицу: «свойство» и «значение» рядом, × удаляет, "
                  "последняя строка добавляет. Свойства, которые у типизированного узла есть, а тип их не объявляет, стоят "
                  "отдельно, под «Нет в типе», каждое со своей кнопкой удаления. Название, определение и тип правятся "
                  "карандашом у определения.",
            "de": "Das Formular wird nicht gespeichert, sondern aus der Ontologie zusammengesetzt: die Felder des Typs "
                  "«Dienst» selbst plus die von «Betrieben» — dem gemeinsamen Teil, den «Dienst» übernimmt. Jedes Feld "
                  "bekommt seine Eingabe. Ein Feld mit Auswahl ist eine Liste beschrifteter Werte: «Wie schlimm ein Ausfall "
                  "ist» zeigt «Kritisch», «Standard», «Experimentell» in der Sprache der App. Ein Feld, in dem mehrere Werte "
                  "angekreuzt werden können, sind Kästchen: «Regionen» zeigt EU West, US East, AP South. Eine Zahl ist ein "
                  "Zahlenfeld, ja / nein ein Kästchen, Text und Datum ein Textfeld (ein Beispiel aus der Ontologie steht, wenn "
                  "vorhanden, als Platzhalter darin)."
                  "\n\n"
                  "Ein Feld ist in Worten beschriftet: mit der kurzen Beschreibung aus der Ontologie, sonst mit seinem Namen. "
                  "Ein Pflichtfeld trägt «*». Der Tooltip an der Beschriftung sagt, wo das Feld deklariert ist: «Deklariert "
                  "in: Operated»; das ⓘ daneben nennt in Worten, was es verlangt: welchen Wert, «Pflichtfeld», Grenzen, ein "
                  "Beispiel, die Beschreibung. Geprüft wird beim Tippen: «Instanzen in Produktion» = 500 zeigt «höchstens "
                  "200» unter dem Feld, und nichts wird geschrieben; 2.5 zeigt «eine ganze Zahl». ==Geschrieben wird bei "
                  "Enter, beim Verlassen des Felds oder bei einer Auswahl — eine Änderung je Eingabe==, und das letzte Wort "
                  "hat die Prüfung beim Schreiben: wird die Änderung nicht angenommen, wird sie zurückgenommen, und die "
                  "Erklärung steht unter dem Feld."
                  "\n\n"
                  "Ein Feld, das Schlüssel und Werte oder eine Liste hält (außer Kästchen), wird als Baum bearbeitet: ein "
                  "Eingabefeld erst nach einem Klick auf einen Schlüssel oder Wert; «+ Schlüssel hinzufügen» / «+ Eintrag "
                  "hinzufügen», ein Abzeichen macht aus einem Wert Text, Zahl, ja / nein, Objekt oder Liste. Derselbe Baum "
                  "bearbeitet jede freie Eigenschaft, die ein Objekt oder eine Liste hält."
                  "\n\n"
                  "Ein Typ ohne deklarierte Felder bekommt die freie Tabelle: «Eigenschaft» und «Wert» nebeneinander, × "
                  "entfernt, die letzte Zeile fügt hinzu. Eigenschaften, die ein typisierter Knoten hat, sein Typ aber nicht "
                  "deklariert, stehen gesondert unter «Nicht im Typ», jede mit eigenem Entfernen-Knopf. Titel, Definition "
                  "und Typ ändern Sie mit dem Stift neben der Definition.",
            "en": "The form is not stored; it is put together from the ontology: Service's own fields plus those of "
                  "Operated, the shared part Service takes on. Each field gets its own input. A field with a choice is a "
                  "drop-down of labelled values: “How bad an outage is” shows “Critical”, “Standard”, “Experimental” in the "
                  "app's language. A field where several values can be ticked is a row of checkboxes: “Regions” shows EU "
                  "West, US East, AP South. A number is a number input, yes / no a checkbox, text and dates a text field "
                  "(an example from the ontology, when there is one, as its placeholder)."
                  "\n\n"
                  "A field is labelled in words: the short description from the ontology, else its name. A required one "
                  "wears “*”. Hovering the label says where it was declared, “Declared in: Operated”; the ⓘ beside it says "
                  "in words what the field asks: which value, “required”, its limits, an example, its description. Checks "
                  "run as you type: “Instances running in production” = 500 shows “at most 200” under the field and "
                  "nothing is written; 2.5 shows “a whole number”. ==A value is written on Enter, on leaving the field or "
                  "on a choice — one change per edit==, and the check on writing has the last word: an edit it does not "
                  "accept is taken back, with the reason under the field."
                  "\n\n"
                  "A field holding keys and values, or a list (other than checkboxes), is edited as a tree: no input until "
                  "you click a key or a value; “+ add key” / “+ add item”, and a kind badge that turns a value into text, "
                  "number, yes / no, object or list. The same tree edits any free property that holds an object or a list."
                  "\n\n"
                  "A type that declares no fields gets the free grid: “property” and “value” side by side, × removes, the "
                  "last row adds. Properties a typed node holds but its type does not declare are listed apart under “Not "
                  "in the type”, each with its own remove button. Title, definition and type are edited with the pencil "
                  "next to the definition.",
        },
        example={
            "ru": "1. Откройте карточку «Платёжного сервиса». Поля: «Язык» — Java, «Дежурная смена, которую будят» — "
                  "payments-primary, «Регионы» — отмечены EU West и US East, «Экземпляров в продакшене» — 8, «Цель "
                  "доступности, в процентах» — 99.95, «Слаг» * — payment-service, «Насколько плох простой» * — «Критичный».\n"
                  "2. Введите в «Экземпляров в продакшене» 300: под полем «не больше 200», в граф ничего не ушло.\n"
                  "3. Введите 12 и нажмите Enter: сохранена одна правка.\n"
                  "4. Отметьте AP South: «Регионы» записаны все три — EU West, US East, AP South.\n"
                  "5. Выберите в «Насколько плох простой» «— не задано —»: поле обязательное, правку не принимают, и она "
                  "откатывается — снова «Критичный».",
            "de": "1. Öffnen Sie das Popup des «Zahlungsdiensts». Die Felder: «Sprache» — Java, «Die Bereitschaft, die "
                  "alarmiert wird» — payments-primary, «Regionen» — EU West und US East angekreuzt, «Instanzen in "
                  "Produktion» — 8, «Verfügbarkeitsziel in Prozent» — 99.95, «Slug» * — payment-service, «Wie schlimm ein "
                  "Ausfall ist» * — «Kritisch».\n"
                  "2. Tippen Sie 300 in «Instanzen in Produktion»: darunter «höchstens 200», in den Graphen geht nichts.\n"
                  "3. Tippen Sie 12 und Enter: eine Änderung ist gespeichert.\n"
                  "4. Kreuzen Sie AP South an: «Regionen» hält jetzt alle drei — EU West, US East, AP South.\n"
                  "5. Wählen Sie bei «Wie schlimm ein Ausfall ist» «— nicht gesetzt —»: das Feld ist Pflicht, die Änderung "
                  "wird nicht angenommen und zurückgenommen — wieder «Kritisch».",
            "en": "1. Open Payment service's popup. The fields: “Language” — Java, “The rota that is paged” — "
                  "payments-primary, “Regions” with EU West and US East ticked, “Instances running in production” — 8, "
                  "“Availability target, in percent” — 99.95, “Slug” * — payment-service, “How bad an outage is” * — "
                  "“Critical”.\n"
                  "2. Type 300 into “Instances running in production”: “at most 200” under it, nothing reaches the graph.\n"
                  "3. Type 12 and press Enter: one change is stored.\n"
                  "4. Tick AP South: “Regions” now holds all three — EU West, US East, AP South.\n"
                  "5. Set “How bad an outage is” to “— not set —”: the field is required, the edit is not accepted and is "
                  "taken back — “Critical” again.",
        },
        items=[
            sc(ru=("В поле «Регионы» у «Сервиса» можно выбрать несколько значений из трёх: EU West, US East, AP South. Как "
                   "карточка даёт его править?",
                   ["Деревом, где элементы добавляются кнопкой",
                    "Текстовым полем со списком через запятую",
                    "Одним выпадающим выбором из трёх значений",
                    "Флажком на каждое значение, с подписями EU West, US East, AP South"], 3),
               de=("Im Feld «Regionen» eines «Dienstes» lassen sich mehrere von drei Werten wählen: EU West, US East, AP "
                   "South. Wie lässt das Popup es bearbeiten?",
                   ["Als Baum, Einträge per Knopf hinzugefügt",
                    "Als Textfeld mit einer kommagetrennten Liste",
                    "Als eine Auswahlliste mit drei Werten",
                    "Mit einem Kästchen je Wert, beschriftet EU West, US East, AP South"], 3),
               en=("Service's “Regions” field takes several of three values: EU West, US East, AP South. How does the popup "
                   "let you edit it?",
                   ["As a tree, items added with a button",
                    "As a text field taking a comma-separated list",
                    "As one drop-down choice of the three values",
                    "A checkbox per value, labelled EU West, US East, AP South"], 3)),
            sc(ru=("Вы вводите 250 в «Экземпляров в продакшене» (целое число от 1 до 200) и нажимаете Enter. Что сохранится?",
                   ["250 — границы только подсказка",
                    "Ничего: под полем «не больше 200», правка не пишется",
                    "200 — значение подрезается до границы",
                    "Текст «250» с пометкой о проблеме"], 1),
               de=("Sie tippen 250 in «Instanzen in Produktion» (ganze Zahl von 1 bis 200) und drücken Enter. Was wird "
                   "gespeichert?",
                   ["250 — die Grenzen sind nur ein Hinweis",
                    "Nichts: unter dem Feld «höchstens 200», es wird nicht geschrieben",
                    "200 — der Wert wird auf die Grenze gekappt",
                    "Der Text «250», als Problem markiert"], 1),
               en=("You type 250 into “Instances running in production” (a whole number from 1 to 200) and press Enter. "
                   "What is stored?",
                   ["250 — the limits are only a hint",
                    "Nothing: “at most 200” under the field, no write",
                    "200 — the value is clamped to the limit",
                    "The text “250”, flagged as a problem"], 1)),
            sc(ru=("У «Сервиса заказов» есть свойство owner_email — оно появилось до того, как «Сервис» объявил поля, и "
                   "«Сервис» его не объявляет. Вы меняете «Экземпляров в продакшене». Что будет?",
                   ["Правку отклонят, пока не удалите owner_email",
                    "Правка удалит owner_email заодно",
                    "Правка сохранится; owner_email так и стоит под «Нет в типе»",
                    "owner_email переедет в свободную таблицу формы"], 2),
               de=("«Bestelldienst» hat eine Eigenschaft owner_email — sie entstand, bevor «Dienst» Felder deklarierte, und "
                   "«Dienst» deklariert sie nicht. Sie ändern «Instanzen in Produktion». Was passiert?",
                   ["Die Änderung wird abgelehnt, bis owner_email entfernt ist",
                    "Die Änderung entfernt owner_email gleich mit",
                    "Die Änderung wird gespeichert; owner_email steht weiter unter «Nicht im Typ»",
                    "owner_email wandert in die freie Tabelle des Formulars"], 2),
               en=("Order service holds a property owner_email, written before Service declared its fields; Service does "
                   "not declare it. You change “Instances running in production”. What happens?",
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
                  "группе этой связи в карточке. В обоих случаях вокруг ↺ начинает замыкаться кольцо: ==пока кольцо в 6 "
                  "секунд не замкнулось, ничего не записано==, а ↺ («Отмена») всё возвращает. Когда оно замкнётся, "
                  "сохраняется одна правка — узел уходит вместе со своими рёбрами — и появляется «Удалено». Удаление, которое "
                  "граф всё равно не примет, отклоняется сразу, а не после кольца."
                  "\n\n"
                  "Отмена ничего не стирает. Ctrl+Z (вне текстового поля) берёт вашу последнюю правку и добавляет НОВУЮ "
                  "правку, обратную ей: удалённый узел возвращается со своими связями, поле получает прежнее значение, "
                  "добавленное ребро убирается. В истории графа остаются обе — правка и её отмена, поэтому лента изменений "
                  "и граф на прошлый момент показывают, что было. Ctrl+Shift+Z (или Ctrl+Y) возвращает отменённое — снова "
                  "новой правкой. То же в палитре: «Отменить последнее изменение», «Вернуть отменённое»."
                  "\n\n"
                  "Отменяются только ваши правки, у каждого графа отдельно и с момента загрузки страницы: не правки коллеги "
                  "и ничего после перезагрузки. Новая правка очищает то, что можно было вернуть. В текстовом поле Ctrl+Z — "
                  "обычная отмена набранного текста.",
            "de": "Einen Knoten entfernen: auswählen und seine Aktion «Entfernen» (Papierkorb) drücken. Eine Verbindung "
                  "entfernen: das × auf dem Chip ihres Ziels in der Gruppe ihrer Relation im Popup. In beiden Fällen "
                  "schließt sich ein Ring um ↺: ==solange sich der 6-Sekunden-Ring nicht geschlossen hat, ist nichts "
                  "geschrieben==, und ↺ («Abbrechen») nimmt alles zurück. Schließt er sich, wird eine Änderung gespeichert — "
                  "der Knoten geht mit seinen Kanten — und «Entfernt» erscheint. Ein Entfernen, das der Graph ohnehin nicht "
                  "annehmen würde, wird sofort abgelehnt, nicht erst nach dem Ring."
                  "\n\n"
                  "Rückgängig löscht nichts. Strg+Z (außerhalb eines Textfelds) nimmt Ihre letzte Änderung und hängt eine "
                  "NEUE Änderung an, die sie umkehrt: ein entfernter Knoten kommt mit seinen Verbindungen zurück, ein Feld "
                  "bekommt seinen alten Wert, eine hinzugefügte Kante geht. Im Verlauf des Graphen stehen beide — die "
                  "Änderung und ihre Umkehrung —, deshalb zeigen der Änderungs-Feed und der Graph zu einem früheren "
                  "Zeitpunkt, was geschah. Strg+Umschalt+Z (oder Strg+Y) stellt wieder her, ebenfalls als neue Änderung. "
                  "Dasselbe in der Palette: «Letzte Änderung rückgängig», «Wiederherstellen»."
                  "\n\n"
                  "Rückgängig machen Sie nur Ihre eigenen Änderungen, je Graph und seit dem Laden der Seite: nicht die einer "
                  "Kollegin und nichts nach einem Neuladen. Eine neue Änderung leert, was sich wiederherstellen ließ. In "
                  "einem Textfeld macht Strg+Z nur das Getippte rückgängig.",
            "en": "Remove a node: select it and press its “Remove” action (the trash). Remove a link: the × on its target's "
                  "chip in that relation's group in the popup. Either way a ring starts closing round ↺: ==nothing is "
                  "written until the 6-second ring closes==, and ↺ (“Cancel”) takes it all back. When it closes, one change "
                  "is stored — the node goes with its edges — and “Removed” appears. A removal the graph would not accept "
                  "anyway is refused at once, not after the ring."
                  "\n\n"
                  "Undo erases nothing. Ctrl+Z (outside a text field) takes your last edit and appends a NEW change that "
                  "reverses it: a removed node comes back with its links, a field gets its old value, an added edge goes. "
                  "The graph's history keeps both — the edit and its reversal — so the change feed and the graph as it "
                  "stood still show what happened. Ctrl+Shift+Z (or Ctrl+Y) redoes, again as a new change. The palette has "
                  "the same: “Undo the last change”, “Redo”."
                  "\n\n"
                  "You undo only your own edits, per graph, since the page loaded: not a colleague's, and nothing after a "
                  "reload. A new edit clears what could be redone. Inside a text field Ctrl+Z only undoes your typing.",
        },
        example={
            "ru": "1. В карточке «Скоринга мошенничества», в группе «вызывает →», нажмите × на чипе «Сервис учётных записей»: "
                  "кольцо пошло. Через три секунды нажмите ↺ — в истории ничего нового.\n"
                  "2. Снова ×, и подождите: кольцо замкнулось, сохранена одна правка, убравшая ребро, — «Удалено».\n"
                  "3. Ctrl+Z: добавлена вторая правка, она возвращает ребро; «Отменено». Ctrl+Shift+Z: третья правка снова "
                  "его убирает; «Возвращено».\n"
                  "4. Уберите у «Сервиса заказов» связь «принадлежит» → «Команда исполнения» (у каждого сервиса должна "
                  "быть команда). Отсчёт идёт как обычно: обязательная связь не запрещает удаление, а отмечает пробел. "
                  "После кольца в карточке «Сервиса заказов» — «Не хватает связей: принадлежит → Команда (0/1)».",
            "de": "1. Drücken Sie im Popup der «Betrugsbewertung», Gruppe «ruft auf →», das × auf dem Chip "
                  "«Identitätsdienst»: der Ring läuft. Nach drei Sekunden ↺ — im Verlauf steht nichts Neues.\n"
                  "2. Wieder ×, und warten: der Ring schließt sich, eine Änderung entfernt die Kante — «Entfernt».\n"
                  "3. Strg+Z: eine zweite Änderung bringt die Kante zurück; «Rückgängig gemacht». Strg+Umschalt+Z: eine "
                  "dritte entfernt sie wieder; «Wiederhergestellt».\n"
                  "4. Entfernen Sie beim «Bestelldienst» die Relation «gehört zu» → «Fulfilment-Team» (jeder Dienst braucht "
                  "ein Team). Der Countdown läuft wie immer: eine Pflichtverbindung verbietet das Entfernen nicht, sie "
                  "markiert eine Lücke. Danach steht im Popup des «Bestelldiensts» «Fehlende Verbindungen: gehört zu → Team "
                  "(0/1)».",
            "en": "1. In Fraud scoring's popup, group “calls →”, press × on the chip Identity service: the ring starts. Three "
                  "seconds later press ↺ — nothing new in the history.\n"
                  "2. × again, and wait: the ring closes, one change removes the edge — “Removed”.\n"
                  "3. Ctrl+Z: a second change brings the edge back; “Undone”. Ctrl+Shift+Z: a third removes it again; "
                  "“Redone”.\n"
                  "4. Remove Order service's “owned by” → Fulfilment team (every service must have a team). The countdown "
                  "runs as usual: a required link does not forbid the removal, it marks a gap. Afterwards Order service's "
                  "popup says “Missing links: owned by → Team (0/1)”.",
        },
        items=[
            sc(ru=("В карточке «Скоринга мошенничества» вы нажали × на чипе «Сервис учётных записей» в группе «вызывает →» "
                   "и через три секунды нажали ↺. Что добавилось в историю графа?",
                   ["Две правки: удаление и его отмена",
                    "Удаление с пометкой «отменено»",
                    "Ничего: до конца кольца ничего не пишется"], 2),
               de=("Sie drücken im Popup der «Betrugsbewertung» × auf dem Chip «Identitätsdienst» in der Gruppe «ruft auf "
                   "→» und nach drei Sekunden ↺. Was steht danach neu im Verlauf des Graphen?",
                   ["Zwei Änderungen: das Entfernen und seine Umkehrung",
                    "Ein Entfernen, als «abgebrochen» markiert",
                    "Nichts: bis der Ring sich schließt, wird nichts geschrieben"], 2),
               en=("In Fraud scoring's popup you press × on the chip Identity service in the group “calls →”, and ↺ three "
                   "seconds later. What has been added to the graph's history?",
                   ["Two changes: the removal and its reversal",
                    "A removal marked as cancelled",
                    "Nothing: nothing is written before the ring closes"], 2)),
            sc(ru=("Вы удалили «Сервис уведомлений», кольцо замкнулось, затем вы нажали Ctrl+Z. Что теперь в истории графа?",
                   ["Только прежнее состояние: удаление вычеркнуто из истории",
                    "Две правки: удаление и новая правка, возвращающая узел со связями",
                    "Удаление с пометкой «отменено», скрытое из истории",
                    "Одна правка: отмена заменила удаление на месте"], 1),
               de=("Sie haben «Benachrichtigungsdienst» entfernt, der Ring hat sich geschlossen, dann drücken Sie Strg+Z. "
                   "Was steht jetzt im Verlauf des Graphen?",
                   ["Nur der alte Stand: das Entfernen ist aus dem Verlauf gestrichen",
                    "Zwei Änderungen: das Entfernen und eine neue, die den Knoten mit seinen Verbindungen zurückbringt",
                    "Das Entfernen, als «rückgängig» markiert und im Verlauf verborgen",
                    "Eine Änderung: die Umkehrung hat das Entfernen an seiner Stelle ersetzt"], 1),
               en=("You removed Notification service, the ring closed, then you pressed Ctrl+Z. What does the graph's "
                   "history hold now?",
                   ["Only the old state: the removal is struck from the history",
                    "Two changes: the removal and a new change bringing the node back with its links",
                    "The removal, flagged as undone and hidden from history",
                    "One change: the undo replaced the removal in place"], 1)),
            sc(ru=("Вы загрузили страницу и изменили «Экземпляров в продакшене» у «Сервиса заказов». Минутой позже коллега "
                   "поменял цель доступности у «Платёжного сервиса». Вы дважды нажимаете Ctrl+Z. Что произойдёт?",
                   ["Отменятся обе правки, сначала более новая — коллеги",
                    "Отменится правка коллеги как самая новая, потом ваша",
                    "Ничего: отмена работает только для удалений",
                    "Отменится ваша правка, второе нажатие скажет «Нечего отменять»"], 3),
               de=("Sie laden die Seite und ändern «Instanzen in Produktion» beim «Bestelldienst». Eine Minute später ändert "
                   "eine Kollegin das Verfügbarkeitsziel des «Zahlungsdiensts». Sie drücken zweimal Strg+Z. Was passiert?",
                   ["Beide werden rückgängig gemacht, zuerst die neuere der Kollegin",
                    "Erst die Änderung der Kollegin als neueste, dann Ihre",
                    "Nichts: Rückgängig gibt es nur für das Entfernen",
                    "Ihre Änderung wird umgekehrt, der zweite Druck meldet «Nichts rückgängig zu machen»"], 3),
               en=("You load the page and change “Instances running in production” on Order service. A minute later a "
                   "colleague changes Payment service's availability target. You press Ctrl+Z twice. What happens?",
                   ["Both are reversed, the colleague's newer one first",
                    "The colleague's edit is reversed first as the newest, then yours",
                    "Nothing: undo only works for removals",
                    "Your edit is reversed; the second press says “Nothing to undo”"], 3)),
        ],
    ),
    # ------------------------------------------------------------------ 4
    dict(
        id="views-scene",
        kind=":definition",
        requires=["map-basics"],
        source="src-readme",
        title={"ru": "Что показывает вид", "de": "Was eine Ansicht zeigt", "en": "What a view shows"},
        definition={
            "ru": "Карта может показывать вид: цепочку шагов — только эта, соседи, путь, поиск, тип, циклы, скрыть, — "
                  "которая каждый раз заново собирается на графе, каким он стал. Без шагов — «Домой», обычная карта.",
            "de": "Die Karte kann eine Ansicht zeigen: eine Folge von Schritten — nur dieses, Nachbarn, Pfad, Suche, Typ, "
                  "Zyklen, ausblenden —, die jedes Mal neu auf dem Graphen entsteht, wie er gerade ist. Ohne Schritte ist es «Start».",
            "en": "The map can show a view: a chain of steps — only this, neighbours, path, find, type, cycles, hide — "
                  "built afresh each time on the graph as it stands. With no steps it is Home, the normal map.",
        },
        explain={
            "ru": "Вид — не снимок узлов, а цепочка шагов. «Только эта» на «Платёжном сервисе» — первый шаг, «соседи: "
                  "вызывает» — второй. Каждый раз, когда вид открывается или в нём что-то меняется, все шаги проходят "
                  "заново по графу, каким он стал сейчас, — за доли секунды. На карте остаются только узлы вида и связи "
                  "между ними."
                  "\n\n"
                  "Начинают с меню узла — правый клик, палец, задержанный на полсекунды, Shift+F10 на узле в фокусе или "
                  "значок у выделенного: «Только эта», «Добавить соседей» (а если связей у узла несколько — ещё пункт на "
                  "каждую: «соседи: вызывает»), «Путь к…», «Скрыть», «Найти циклы», «Все узлы типа «Сервис»»; на большом "
                  "графе первым стоит «Центр здесь». С обычной карты шаг начинает черновик, в виде — добавляется к нему; "
                  "«Только эта» начинает заново. «Добавить соседей» из меню идёт на одну связь (до 50 соседей); ассистент "
                  "умеет идти дальше — до трёх связей. «+N» на узле в виде — сколько его связей ведёт за пределы вида; "
                  "нажатие добавляет этих соседей."
                  "\n\n"
                  "Полоса над картой говорит шаги словами — «Платёжный сервис · соседи: вызывает» — и даёт ← / → по шагам "
                  "черновика, «Сохранить» и «Домой» (у сохранённого вида — ещё значок ссылки); сохранённые виды — в "
                  "выпадающем списке «Виды» слева на карте. ==«Домой» — обычная карта, и черновик не пропадает: «Назад» "
                  "вернёт его.== Esc дважды подряд (в пределах полутора секунд) — тоже «Домой»; «Назад» и «Вперёд» "
                  "браузера (Alt+← / →) тоже ходят по шагам. Раскладка зависит от последнего шага: соседи — звёздной "
                  "системой вокруг узла, путь — строками слева направо, поиск — сеткой; «Скрыть» оставляет остальных на "
                  "местах. Перетаскивание внутри вида не запоминается.",
            "de": "Eine Ansicht ist kein Schnappschuss von Knoten, sondern eine Folge von Schritten. «Nur dieses» auf "
                  "«Zahlungsdienst» ist der erste Schritt, «Nachbarn: ruft auf» der zweite. Jedes Mal, wenn die Ansicht "
                  "geöffnet wird oder sich in ihr etwas ändert, laufen alle Schritte neu über den Graphen, wie er jetzt ist — "
                  "in Sekundenbruchteilen. Auf der Karte bleiben nur die Knoten der Ansicht und die Verbindungen zwischen ihnen."
                  "\n\n"
                  "Sie beginnen im Knotenmenü — Rechtsklick, ein eine halbe Sekunde gehaltener Finger, Umschalt+F10 auf dem "
                  "fokussierten Knoten oder das Symbol am ausgewählten: «Nur dieses», «Nachbarn hinzufügen» (hat der Knoten "
                  "mehrere Relationen, zusätzlich ein Eintrag je Relation: «Nachbarn: ruft auf»), «Pfad zu…», «Ausblenden», "
                  "«Zyklen finden», «Alle Knoten vom Typ „Dienst“»; auf einem großen Graphen steht «Hier zentrieren» "
                  "zuoberst. Von der normalen Karte aus beginnt ein Schritt einen Entwurf, in einer Ansicht kommt er hinzu; "
                  "«Nur dieses» beginnt neu. «Nachbarn hinzufügen» im Menü geht eine Verbindung weit (bis 50 Nachbarn); der "
                  "Assistent kann weiter gehen — bis drei Verbindungen. «+N» an einem Knoten einer Ansicht zählt seine "
                  "Verbindungen aus der Ansicht hinaus; ein Tipp holt diese Nachbarn dazu."
                  "\n\n"
                  "Die Leiste über der Karte sagt die Schritte in Worten — «Zahlungsdienst · Nachbarn: ruft auf» — mit ← / → "
                  "durch die Schritte des Entwurfs, «Speichern» und «Start» (bei einer gespeicherten Ansicht dazu das "
                  "Link-Symbol); die gespeicherten Ansichten stehen in der Ausklappliste «Ansichten» links auf der Karte. "
                  "==«Start» ist die normale Karte, und der Entwurf geht nicht verloren: «Zurück» bringt ihn wieder.== "
                  "Zweimal Esc (innerhalb von anderthalb Sekunden) führt ebenfalls zu «Start»; Zurück und Vorwärts des "
                  "Browsers (Alt+← / →) gehen ebenfalls durch die Schritte. Die Anordnung folgt dem letzten Schritt: "
                  "Nachbarn als Sternsystem um den Knoten, ein Pfad in Zeilen von links nach rechts, eine Suche als Raster; "
                  "Ausblenden lässt die übrigen an ihrem Platz. Ein Ziehen in einer Ansicht wird nicht gemerkt.",
            "en": "A view is not a snapshot of nodes; it is a chain of steps. “Show only this” on Payment service is the "
                  "first step, “neighbours: calls” the second. Whenever the view opens or something in it changes, every "
                  "step runs again over the graph as it is now — in a split second. The map keeps only the view's nodes "
                  "and the links among them."
                  "\n\n"
                  "Start from the node menu — a right-click, a finger held still for half a second, Shift+F10 on a focused "
                  "node, or the chip on the selected one: “Show only this”, “Add neighbours” (and, when the node has "
                  "several relations, one item per relation: “neighbours: calls”), “Path to…”, “Hide”, “Find cycles”, "
                  "“Every «Service» node”; on a big graph “Centre here” comes first. From the normal map a step starts a "
                  "draft; in a view it adds to it; “Show only this” starts afresh. The menu's “Add neighbours” goes one "
                  "link out (up to 50 neighbours); the assistant can go further — up to three links. A node's “+N” in a "
                  "view counts its links leading out of the view; a tap on it adds those neighbours."
                  "\n\n"
                  "The bar over the map says the steps in words — “Payment service · neighbours: calls” — with ← / → "
                  "through the draft's steps, Save and Home (and, on a saved view, its link icon); the saved views are in "
                  "the “Views” drop-down on the left of the map. ==Home is the normal map, and the draft is not lost: Back "
                  "returns to it.== Escape twice (within a second and a half) is Home too; the browser's Back and Forward "
                  "(Alt+← / →) walk the steps as well. The layout follows the last step: neighbours as a star system round "
                  "the node, a path as rows left to right, a search as a grid; Hide leaves the rest where they stood. A "
                  "drag inside a view is not remembered.",
        },
        example={
            "ru": "1. На обычной карте щёлкните правой кнопкой по «Платёжному сервису» → «Только эта». На карте один узел с "
                  "«+9» — у него девять связей.\n"
                  "2. Снова меню → «соседи: вызывает». В полосе «Платёжный сервис · соседи: вызывает»; вокруг него звёздной "
                  "системой пять сервисов: четыре, которые он вызывает, — «Сервис главной книги», «Сервис заказов», "
                  "«Сервис уведомлений», «Скоринг мошенничества», — и один, который вызывает его.\n"
                  "3. Меню «Скоринга мошенничества» → «Скрыть»: он исчез, остальные не сдвинулись.\n"
                  "4. ← — снова виден «Скоринг мошенничества»; → — опять скрыт.\n"
                  "5. «Домой»: обычная карта. ← возвращает черновик целиком.\n"
                  "6. Появится ребро: «Платёжный сервис» «вызывает» новый сервис — когда вид соберут снова, он тоже "
                  "встанет в него.",
            "de": "1. Auf der normalen Karte Rechtsklick auf «Zahlungsdienst» → «Nur dieses». Auf der Karte ein Knoten mit "
                  "«+9» — er hat neun Verbindungen.\n"
                  "2. Wieder das Menü → «Nachbarn: ruft auf». Die Leiste sagt «Zahlungsdienst · Nachbarn: ruft auf»; um ihn "
                  "als Sternsystem fünf Dienste: die vier, die er aufruft — «Benachrichtigungsdienst», «Bestelldienst», "
                  "«Betrugsbewertung», «Hauptbuch-Dienst» —, und einer, der ihn aufruft.\n"
                  "3. Menü der «Betrugsbewertung» → «Ausblenden»: sie verschwindet, die anderen bleiben stehen.\n"
                  "4. ← — die «Betrugsbewertung» ist wieder da; → — wieder ausgeblendet.\n"
                  "5. «Start»: die normale Karte. ← bringt den ganzen Entwurf zurück.\n"
                  "6. Kommt eine Kante hinzu — «Zahlungsdienst» «ruft auf» einen neuen Dienst —, steht er mit in der Ansicht, "
                  "sobald sie neu entsteht.",
            "en": "1. On the normal map, right-click Payment service → “Show only this”. One node on the map with “+9” — it "
                  "has nine links.\n"
                  "2. The menu again → “neighbours: calls”. The bar says “Payment service · neighbours: calls”; round it, as "
                  "a star system, five services: the four it calls — Fraud scoring, Ledger service, Notification service, "
                  "Order service — and one that calls it.\n"
                  "3. Fraud scoring's menu → “Hide”: it goes, the others do not move.\n"
                  "4. ← — Fraud scoring is back; → — hidden again.\n"
                  "5. Home: the normal map. ← brings the whole draft back.\n"
                  "6. When an edge appears — Payment service “calls” a new service — the next time the view is built that "
                  "service is in it too.",
        },
        items=[
            sc(ru=("Вы собрали черновик: «Только эта» на «Платёжном сервисе», потом соседи. Затем нажали «Домой». Что стало "
                   "с черновиком?",
                   ["Он сохранился как вид",
                    "Он пропал: «Домой» стирает шаги",
                    "Он цел: «Назад» вернёт его, сохранено ничего не было",
                    "Он остался на карте, «Домой» только сдвинул её"], 2),
               de=("Sie bauen einen Entwurf: «Nur dieses» auf «Zahlungsdienst», dann die Nachbarn. Dann drücken Sie «Start». "
                   "Was ist mit dem Entwurf?",
                   ["Er ist als Ansicht gespeichert",
                    "Er ist weg: «Start» löscht die Schritte",
                    "Er ist noch da: «Zurück» bringt ihn wieder, gespeichert ist nichts",
                    "Er bleibt auf der Karte, «Start» hat sie nur verschoben"], 2),
               en=("You build a draft: “Show only this” on Payment service, then its neighbours. Then you press Home. What "
                   "became of the draft?",
                   ["It was saved as a view",
                    "It is gone: Home wipes the steps",
                    "It is intact: Back returns to it, nothing was stored",
                    "It stays on the map; Home only moved it"], 2)),
            sc(ru=("Вид: «Платёжный сервис» и его соседи по «вызывает». Коллега добавляет новый сервис, который "
                   "«Платёжный сервис» вызывает. Что покажет вид, когда его соберут снова?",
                   ["Тех же пятерых: вид хранит узлы, найденные в первый раз",
                    "Новый сервис тоже: шаги проходят по графу, каким он стал",
                    "Новый сервис, но только если вид сохранён и закреплён"], 1),
               de=("Eine Ansicht: «Zahlungsdienst» und seine Nachbarn über «ruft auf». Ein Kollege fügt einen neuen Dienst "
                   "hinzu, den «Zahlungsdienst» aufruft. Was zeigt die Ansicht, wenn sie neu entsteht?",
                   ["Dieselben fünf: die Ansicht speichert die beim ersten Mal gefundenen Knoten",
                    "Auch den neuen Dienst: die Schritte laufen über den Graphen, wie er jetzt ist",
                    "Den neuen Dienst, aber nur, wenn die Ansicht gespeichert und angeheftet ist"], 1),
               en=("A view: Payment service and its neighbours over “calls”. A colleague adds a new service that Payment "
                   "service calls. What does the view show the next time it is built?",
                   ["The same five: a view stores the nodes found the first time",
                    "The new service too: the steps run over the graph as it stands",
                    "The new service, but only if the view is saved and pinned"], 1)),
            sc(ru=("В открытом виде на узле стоит «+3». Что делает нажатие на него?",
                   ["Добавляет в вид соседей за этими тремя связями",
                    "Открывает карточку узла на его связях",
                    "Делает этот узел центром обычной карты",
                    "Показывает три узла только до конца визита, мимо шагов вида"], 0),
               de=("In einer Ansicht trägt ein Knoten «+3». Was bewirkt ein Tipp darauf?",
                   ["Holt die Nachbarn hinter diesen drei Verbindungen in die Ansicht",
                    "Öffnet das Popup des Knotens bei seinen Verbindungen",
                    "Macht diesen Knoten zur Mitte der normalen Karte",
                    "Zeigt drei Knoten nur für diesen Besuch, an den Schritten der Ansicht vorbei"], 0),
               en=("In a view, a node shows “+3”. What does a tap on it do?",
                   ["Adds the neighbours behind those three links to the view",
                    "Opens the node's popup at its links",
                    "Makes that node the centre of the normal map",
                    "Shows three nodes for this visit only, outside the view's steps"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 5
    dict(
        id="views-paths",
        kind=":procedure",
        requires=["views-scene"],
        source="src-readme",
        title={"ru": "Пути и циклы", "de": "Pfade und Zyklen", "en": "Paths and cycles"},
        definition={
            "ru": "«Путь к…» показывает кратчайшие цепочки связей между двумя узлами — например, как «Сервис заказов» "
                  "связан с «Сервисом главной книги» через «вызывает». «Найти циклы» показывает узлы, лежащие на замкнутой "
                  "цепочке связей, каждый цикл — кольцом.",
            "de": "«Pfad zu…» zeigt die kürzesten Ketten von Verbindungen zwischen zwei Knoten — etwa, wie «Bestelldienst» "
                  "über «ruft auf» mit «Hauptbuch-Dienst» verbunden ist. «Zyklen finden» zeigt die Knoten auf einem "
                  "geschlossenen Kreis von Verbindungen, jeden Zyklus als Ring.",
            "en": "“Path to…” shows the shortest chains of links between two nodes — say, how Order service is tied to "
                  "Ledger service through “calls”. “Find cycles” shows the nodes that sit on a closed loop of links, each "
                  "loop as a ring.",
        },
        explain={
            "ru": "Выберите «Путь к…» в меню первого узла, потом нажмите на второй — или найдите его через Ctrl+K; Esc "
                  "отменяет. Поиск идёт по всему графу, по всем связям и в обе стороны, не дальше 6 связей, и показывает до "
                  "трёх кратчайших цепочек. Каждая цепочка — строка слева направо от начала; узел, общий для нескольких "
                  "цепочек, рисуется один раз."
                  "\n\n"
                  "Какие связи считать — решает ваш вопрос. От «Сервиса заказов» до «Сервиса главной книги» две связи, и "
                  "путей два: через «Платёжный сервис» — он «вызывает» обоих — и через «События платежей», очередь, которую "
                  "оба читают. Нужна только цепочка вызовов — спросите ассистента: «как связаны «Сервис заказов» и «Сервис "
                  "главной книги» по «вызывает»?» — останется одна строка, через «Платёжный сервис». Ассистенту можно "
                  "назвать и предел длины — до 12 связей; меню берёт значения по умолчанию. Если пути нет, полоса над "
                  "картой скажет «Путь не найден» и в скобках почему."
                  "\n\n"
                  "==«Найти циклы» находит каждую группу узлов, где по стрелкам можно вернуться в начало==, и узел со "
                  "связью на себя; тот же граф — тот же ответ. Пункт есть в меню любого узла и ищет циклы всего графа по "
                  "всем связям — с какого узла начали, не важно; результат — новый черновик, в полосе «циклы». Нет циклов — "
                  "полоса говорит «Циклов нет», и «Сохранить» нет. Циклы одной связи — через ассистента: «покажи циклы по "
                  "«вызывает»».",
            "de": "Wählen Sie «Pfad zu…» im Menü des ersten Knotens und tippen Sie dann den zweiten an — oder suchen Sie ihn "
                  "mit Strg+K; Esc bricht ab. Gesucht wird im ganzen Graphen, über alle Relationen und in beide Richtungen, "
                  "höchstens 6 Verbindungen weit; gezeigt werden bis zu drei kürzeste Ketten. Jede Kette ist eine Zeile von "
                  "links nach rechts ab dem Start; ein Knoten auf mehreren Ketten steht nur einmal da."
                  "\n\n"
                  "Welche Verbindungen zählen, entscheidet Ihre Frage. Vom «Bestelldienst» zum «Hauptbuch-Dienst» sind es "
                  "zwei Verbindungen auf zwei Wegen: über den «Zahlungsdienst» — er «ruft auf» beide — und über "
                  "«Zahlungsereignisse», eine Queue, die beide konsumieren. Wollen Sie nur die Aufrufkette, fragen Sie den "
                  "Assistenten: «wie hängen „Bestelldienst“ und „Hauptbuch-Dienst“ über „ruft auf“ zusammen?» — es bleibt "
                  "eine Zeile, über den «Zahlungsdienst». Dem Assistenten können Sie auch eine Höchstlänge nennen — bis 12 "
                  "Verbindungen; das Menü nimmt die Standardwerte. Gibt es keinen Pfad, sagt die Leiste «Kein Pfad gefunden» "
                  "und in Klammern, warum."
                  "\n\n"
                  "==«Zyklen finden» findet jede Gruppe von Knoten, in der man den Pfeilen folgend zum Anfang zurückkommt==, "
                  "und einen Knoten mit einer Verbindung auf sich selbst; derselbe Graph, dieselbe Antwort. Der Eintrag "
                  "steht im Menü jedes Knotens und sucht die Zyklen des ganzen Graphen über alle Relationen — von welchem "
                  "Knoten aus, ist gleich; das Ergebnis ist ein neuer Entwurf, die Leiste sagt «Zyklen». Gibt es keine, sagt "
                  "sie «Keine Zyklen», und «Speichern» fehlt. Zyklen einer Relation — über den Assistenten: «zeig die Zyklen "
                  "über „ruft auf“».",
            "en": "Pick “Path to…” in the first node's menu, then tap the other node — or find it with Ctrl+K; Escape "
                  "cancels. The search covers the whole graph, every relation, both directions, no longer than 6 links, and "
                  "shows up to three shortest chains. Each chain is a row, left to right from the start; a node on several "
                  "chains is drawn once."
                  "\n\n"
                  "Which links count is up to your question. From Order service to Ledger service it is two links, two "
                  "ways: through Payment service — it “calls” both — and through Payment events, a queue both of them "
                  "consume. Want only the call chain? Ask the assistant: “how are Order service and Ledger service linked "
                  "by calls?” — one row is left, through Payment service. You can also give the assistant a length limit — "
                  "up to 12 links; the menu uses the defaults. When there is no path, the bar says “No path found” with the "
                  "reason in brackets."
                  "\n\n"
                  "==“Find cycles” finds every group of nodes where following the arrows brings you back to the start==, "
                  "and a node linked to itself; the same graph gives the same answer. It is in every node's menu and looks "
                  "for the whole graph's loops over every relation — whichever node you started from; the result is a new "
                  "draft, the bar saying “cycles”. With none, the bar says “No cycles” and there is no Save. The loops of "
                  "one relation: through the assistant, “show the cycles of calls”.",
        },
        example={
            "ru": "1. Меню «Сервиса заказов» → «Путь к…», нажмите «Сервис главной книги». Две цепочки по две связи, две "
                  "строки: через «Платёжный сервис» и через «События платежей».\n"
                  "2. Ассистенту: «как связаны «Сервис заказов» и «Сервис главной книги» по «вызывает»?» — одна строка, "
                  "через «Платёжный сервис».\n"
                  "3. Меню любого узла → «Найти циклы»: в полосе «Циклов нет» — «Платёжный сервис» вызывает «Сервис "
                  "заказов», но обратно ничего не ведёт.\n"
                  "4. Разработчик добавляет: «Сервис заказов» «вызывает» «Платёжный сервис» (узнавать статус платежа). "
                  "Правка принята.\n"
                  "5. Снова «Найти циклы»: новый черновик, одно кольцо из двух узлов — «Платёжный сервис» и «Сервис "
                  "заказов», в полосе «циклы».\n"
                  "6. Ассистенту: «покажи циклы по «принадлежит»» — «Циклов нет»: по принадлежности командам циклов нет.",
            "de": "1. Menü des «Bestelldiensts» → «Pfad zu…», «Hauptbuch-Dienst» antippen. Zwei Ketten mit je zwei "
                  "Verbindungen, zwei Zeilen: über «Zahlungsdienst» und über «Zahlungsereignisse».\n"
                  "2. An den Assistenten: «wie hängen „Bestelldienst“ und „Hauptbuch-Dienst“ über „ruft auf“ zusammen?» — "
                  "eine Zeile, über «Zahlungsdienst».\n"
                  "3. Menü eines beliebigen Knotens → «Zyklen finden»: die Leiste sagt «Keine Zyklen» — «Zahlungsdienst» "
                  "ruft «Bestelldienst» auf, aber nichts führt zurück.\n"
                  "4. Eine Entwicklerin fügt hinzu: «Bestelldienst» «ruft auf» «Zahlungsdienst» (um den Zahlungsstatus "
                  "abzufragen). Die Änderung wird angenommen.\n"
                  "5. Wieder «Zyklen finden»: ein neuer Entwurf, ein Ring aus zwei Knoten — «Zahlungsdienst» und "
                  "«Bestelldienst», in der Leiste «Zyklen».\n"
                  "6. An den Assistenten: «zeig die Zyklen über „gehört zu“» — «Keine Zyklen»: über die Zugehörigkeit zu "
                  "Teams gibt es keinen Zyklus.",
            "en": "1. Order service's menu → “Path to…”, tap Ledger service. Two chains of two links, two rows: through "
                  "Payment service and through Payment events.\n"
                  "2. To the assistant: “how are Order service and Ledger service linked by calls?” — one row, through "
                  "Payment service.\n"
                  "3. Any node's menu → “Find cycles”: the bar says “No cycles” — Payment service calls Order service, but "
                  "nothing leads back.\n"
                  "4. A developer adds Order service “calls” Payment service (to ask a payment's status). The edit is "
                  "stored.\n"
                  "5. “Find cycles” again: a new draft, one ring of two nodes — Payment service and Order service, the bar "
                  "saying “cycles”.\n"
                  "6. To the assistant: “show the cycles of owned by” — “No cycles”: ownership by teams has no loop.",
        },
        items=[
            sc(ru=("«Путь к…» из меню, от «Сервиса заказов» к «Сервису главной книги». Какие цепочки появятся?",
                   ["Только цепочка вызовов: путь всегда идёт по стрелкам",
                    "Одна кратчайшая, выбранная случайно",
                    "Никакой: «Сервис заказов» не вызывает «Сервис главной книги» напрямую",
                    "Две: через «Платёжный сервис» и через «События платежей»"], 3),
               de=("«Pfad zu…» aus dem Menü, vom «Bestelldienst» zum «Hauptbuch-Dienst». Welche Ketten erscheinen?",
                   ["Nur die Aufrufkette: ein Pfad folgt immer den Pfeilen",
                    "Eine kürzeste, zufällig gewählt",
                    "Keine: «Bestelldienst» ruft «Hauptbuch-Dienst» nicht direkt auf",
                    "Zwei: über «Zahlungsdienst» und über «Zahlungsereignisse»"], 3),
               en=("“Path to…” from the menu, Order service to Ledger service. Which chains appear?",
                   ["Only the call chain: a path always follows the arrows",
                    "One shortest chain, picked at random",
                    "None: Order service does not call Ledger service directly",
                    "Two: through Payment service and through Payment events"], 3)),
            sc(ru=("Вам нужна только цепочка вызовов между «Сервисом заказов» и «Сервисом главной книги». Как её получить?",
                   ["Попросить ассистента найти путь только по «вызывает»",
                    "Выбрать в меню «Путь к…» дважды подряд",
                    "Сначала скрыть «Сервис главной книги», потом «Путь к…»"], 0),
               de=("Sie wollen nur die Aufrufkette zwischen «Bestelldienst» und «Hauptbuch-Dienst». Wie bekommen Sie sie?",
                   ["Den Assistenten bitten, den Pfad nur über «ruft auf» zu suchen",
                    "«Pfad zu…» im Menü zweimal hintereinander wählen",
                    "Erst «Hauptbuch-Dienst» ausblenden, dann «Pfad zu…»"], 0),
               en=("You want only the call chain between Order service and Ledger service. How do you get it?",
                   ["Ask the assistant for the path over “calls” only",
                    "Pick “Path to…” in the menu twice in a row",
                    "Hide Ledger service first, then “Path to…”"], 0)),
            sc(ru=("Сегодняшний граф: «Платёжный сервис» вызывает «Сервис заказов», обратной связи нет. Что покажет «Найти "
                   "циклы» из меню узла?",
                   ["«Платёжный сервис» и «Сервис заказов» — кольцом",
                    "«Циклов нет»: из «Сервиса заказов» никакая цепочка не ведёт обратно",
                    "Все узлы, у которых две связи и больше"], 1),
               de=("Der heutige Graph: «Zahlungsdienst» ruft «Bestelldienst» auf, zurück führt nichts. Was zeigt «Zyklen "
                   "finden» aus dem Knotenmenü?",
                   ["«Zahlungsdienst» und «Bestelldienst» — als Ring",
                    "«Keine Zyklen»: vom «Bestelldienst» führt keine Kette zurück",
                    "Alle Knoten mit zwei oder mehr Verbindungen"], 1),
               en=("Today's graph: Payment service calls Order service, nothing leads back. What does “Find cycles” in the "
                   "node menu show?",
                   ["Payment service and Order service, as a ring",
                    "“No cycles”: no chain leads back from Order service",
                    "Every node with two or more links"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 6
    dict(
        id="views-find",
        kind=":procedure",
        requires=["views-scene"],
        source="src-readme",
        title={"ru": "Найти, выбрать, скрыть", "de": "Finden, auswählen, ausblenden", "en": "Find, select, hide"},
        definition={
            "ru": "Поиск добавляет в вид узлы, связанные со словами, — по словам и по смыслу; выбор — узлы типа по "
                  "значениям полей; «Скрыть» убирает узлы. Палитра ищет во всём графе или только в виде.",
            "de": "Die Suche holt die Knoten zu einigen Wörtern in die Ansicht — nach Wörtern und nach Bedeutung; die Auswahl "
                  "die Knoten eines Typs nach Feldwerten; «Ausblenden» nimmt Knoten weg. Die Palette sucht im ganzen "
                  "Graphen oder nur in der Ansicht.",
            "en": "Find adds the nodes related to some words — by words and by meaning; select adds a type's nodes by "
                  "field values; Hide takes nodes away. The palette searches the whole graph or the view.",
        },
        explain={
            "ru": "Поиск идёт по всему графу: по словам и по смыслу — «выкатка» найдёт и узел про деплой. Лучшие находки "
                  "первыми, сеткой; в полосе — «поиск «…»». Наберите в чате /find и слова — находки встанут на карту без "
                  "ассистента, — или попросите ассистента: «найди всё про возвраты». Сразу после загрузки большого графа "
                  "поиск по смыслу может быть ещё не готов: тогда ищутся одни слова, и ассистент об этом скажет."
                  "\n\n"
                  "Выбор берёт тип и значения полей: все «Сервисы» на Java, все критичные, все, где экземпляров не меньше 8. "
                  "В меню узла «Все узлы типа «Сервис»» — все узлы его типа без условий; с условиями — через ассистента: "
                  "«покажи критичные сервисы на Java». В полосе — «все «Сервис»»."
                  "\n\n"
                  "«Скрыть» убирает узлы из вида — в меню узла; через ассистента — и целый тип. С обычной карты он "
                  "начинает черновик «всё, кроме этого». Граф при этом не меняется. Не путайте с «Фильтр по свойству» на "
                  "карте: он только приглушает неподходящие узлы, это не шаг вида и он не сохраняется."
                  "\n\n"
                  "Палитра (Ctrl+K) по умолчанию ищет во всём графе; в виде его узлы идут первыми, с пометкой «в виде». Tab "
                  "переключает «Этот вид» / «Весь граф» (запоминается для вида). Узел вне вида предлагает «В вид» (Enter — "
                  "он встанет со своими связями к показанному) или «Отдельно» (Shift+Enter — новый черновик из него одного). "
                  "==«В вид» делает вид фиксированным списком узлов==: прежние шаги — поиск, условия, скрытие — "
                  "больше не действуют, и новые узлы сами в вид не придут.",
            "de": "Die Suche läuft über den ganzen Graphen: nach Wörtern und nach Bedeutung — «Rollout» findet auch einen "
                  "Knoten über Deployment. Die besten Treffer zuerst, als Raster; in der Leiste «Suche „…“». Tippen Sie im "
                  "Chat /find und die Wörter — die Treffer kommen ohne den Assistenten auf die Karte — oder bitten Sie den "
                  "Assistenten: «finde alles über Erstattungen». Direkt nach dem Laden eines großen Graphen ist die Suche "
                  "nach Bedeutung womöglich noch nicht bereit: dann wird nur nach Wörtern gesucht, und der Assistent sagt es."
                  "\n\n"
                  "Die Auswahl nimmt einen Typ und Feldwerte: alle «Dienste» in Java, alle kritischen, alle mit mindestens 8 "
                  "Instanzen. Im Knotenmenü ist «Alle Knoten vom Typ „Dienst“» alle Knoten seines Typs ohne Bedingung; mit "
                  "Bedingungen über den Assistenten: «zeig die kritischen Dienste in Java». In der Leiste steht «alle "
                  "„Dienst“»."
                  "\n\n"
                  "«Ausblenden» nimmt Knoten aus der Ansicht — im Menü eines Knotens; über den Assistenten auch einen ganzen "
                  "Typ. Von der normalen Karte aus beginnt es einen Entwurf «alles außer diesem». Der Graph ändert sich "
                  "dabei nicht. Nicht zu verwechseln mit «Nach Eigenschaft filtern» auf der Karte: das blendet unpassende "
                  "Knoten nur ab, ist kein Schritt der Ansicht und wird nicht gespeichert."
                  "\n\n"
                  "Die Palette (Strg+K) sucht standardmäßig im ganzen Graphen; in einer Ansicht kommen deren Knoten zuerst, "
                  "markiert «in der Ansicht». Tab wechselt zwischen «Diese Ansicht» und «Ganzer Graph» (je Ansicht gemerkt). "
                  "Ein Knoten außerhalb bietet «In die Ansicht» (Enter — er kommt mit seinen Verbindungen zum Gezeigten) "
                  "oder «Für sich» (Umschalt+Enter — ein neuer Entwurf nur aus ihm). ==«In die Ansicht» macht die Ansicht zu "
                  "einer festen Liste von Knoten==: die früheren Schritte — Suche, Bedingungen, Ausblenden — gelten nicht "
                  "mehr, und neue Knoten kommen nicht mehr von selbst hinzu.",
            "en": "Find searches the whole graph: by words and by meaning — “rollout” finds a node about deployment too. "
                  "The best hits come first, as a grid; the bar says “search «…»”. Type /find and the words in the chat — "
                  "the hits land on the map without the assistant — or ask the assistant: “find everything about refunds”. "
                  "Right after a big graph is loaded, searching by meaning may not be ready yet: then only words are "
                  "searched, and the assistant says so."
                  "\n\n"
                  "Select takes a type and field values: every Service in Java, every critical one, every one with at least "
                  "8 instances. The node menu's “Every «Service» node” is every node of its type, no condition; with "
                  "conditions, ask the assistant: “show the critical services in Java”. The bar says “every «Service»”."
                  "\n\n"
                  "Hide takes nodes out of the view — “Hide” in a node's menu; through the assistant a whole type too. "
                  "From the normal map it starts a draft of “everything but this”. The graph does not change. Not to be "
                  "confused with “Filter by property” on the map: it only dims the nodes that do not match, it is not a "
                  "step of the view and is not saved."
                  "\n\n"
                  "The palette (Ctrl+K) searches the whole graph by default; in a view its nodes come first, marked “in "
                  "view”. Tab switches between “This view” and “Whole graph” (remembered per view). A node outside the view "
                  "offers “Add to this view” (Enter — it joins with its links to what is shown) or “Open on its own” "
                  "(Shift+Enter — a new draft of it alone). ==“Add to this view” turns the view into a fixed list of "
                  "nodes==: the earlier steps — the search, the conditions, the hiding — no longer apply, and new nodes no "
                  "longer join by themselves.",
        },
        example={
            "ru": "1. Ассистенту: «покажи сервисы на Java». Сетка из трёх, по названию: «Платёжный сервис», «Сервис главной "
                  "книги», «Сервис остатков»; в полосе «все «Сервис»».\n"
                  "2. Меню «Сервиса остатков» → «Скрыть»: в полосе добавилось «скрыто: 1». Сохранённый, этот вид через "
                  "месяц покажет и новый сервис на Java, а «Сервис остатков» останется скрытым.\n"
                  "3. Ctrl+K, «заказ»: «Сервис заказов» вне вида. Enter («В вид») — он встал рядом со связью к «Платёжному "
                  "сервису»; теперь вид — фиксированный список из трёх узлов, в полосе «на карте: 3».\n"
                  "4. «Фильтр по свойству» — поле language, отмечена Java — приглушает узлы на карте, вид не трогает.",
            "de": "1. An den Assistenten: «zeig die Dienste in Java». Ein Raster aus drei, nach Titel: «Bestandsdienst», "
                  "«Hauptbuch-Dienst», «Zahlungsdienst»; die Leiste sagt «alle „Dienst“».\n"
                  "2. Menü des «Bestandsdiensts» → «Ausblenden»: in der Leiste kommt «1 ausgeblendet» dazu. Gespeichert "
                  "zeigt diese Ansicht in einem Monat auch einen neuen Dienst in Java, und «Bestandsdienst» bleibt "
                  "ausgeblendet.\n"
                  "3. Strg+K, «Bestell»: «Bestelldienst» liegt außerhalb. Enter («In die Ansicht») — er steht da, mit seiner "
                  "Verbindung zum «Zahlungsdienst»; jetzt ist die Ansicht eine feste Liste aus drei Knoten, die Leiste sagt "
                  "«auf der Karte: 3».\n"
                  "4. «Nach Eigenschaft filtern» — Feld language, Java angekreuzt — blendet Knoten auf der Karte ab, die Ansicht bleibt.",
            "en": "1. To the assistant: “show the services in Java”. A grid of three, by title: Inventory service, Ledger "
                  "service, Payment service; the bar says “every «Service»”.\n"
                  "2. Inventory service's menu → “Hide”: the bar adds “1 hidden”. Saved, this view will show a new Java "
                  "service a month from now, with Inventory service still hidden.\n"
                  "3. Ctrl+K, “order”: Order service is outside the view. Enter (“Add to this view”) — it joins, with its "
                  "link to Payment service; the view is now a fixed list of three nodes, the bar says “on the map: 3”.\n"
                  "4. “Filter by property” — field language, Java ticked — dims nodes on the map and leaves the view alone.",
        },
        items=[
            sc(ru=("Сохранённый вид: все «Сервисы» на Java, из них скрыт «Сервис остатков». Через месяц добавили новый "
                   "сервис на Java. Что покажет открытие вида?",
                   ["Тех же, что при сохранении",
                    "Снова «Сервис остатков»: «Скрыть» действует только в черновике",
                    "И новый сервис; «Сервис остатков» остаётся скрытым"], 2),
               de=("Eine gespeicherte Ansicht: alle «Dienste» in Java, davon «Bestandsdienst» ausgeblendet. Einen Monat "
                   "später kommt ein neuer Dienst in Java dazu. Was zeigt das Öffnen der Ansicht?",
                   ["Dieselben wie beim Speichern",
                    "Wieder «Bestandsdienst»: Ausblenden gilt nur im Entwurf",
                    "Auch den neuen Dienst; «Bestandsdienst» bleibt ausgeblendet"], 2),
               en=("A saved view: every Service in Java, with Inventory service hidden. A month later a new Java service is "
                   "added. What does opening the view show?",
                   ["The same ones as when it was saved",
                    "Inventory service again: Hide only works in a draft",
                    "The new service too; Inventory service stays hidden"], 2)),
            sc(ru=("В этом виде вы выбираете «Сервис заказов» в палитре и жмёте Enter («В вид»). Что теперь хранит вид?",
                   ["Фиксированный список: показанные узлы и «Сервис заказов»; новые сервисы на Java сами не придут",
                    "Прежние условие и скрытие, а «Сервис заказов» — в придачу",
                    "«Сервис заказов» добавлен только на этот визит, вид прежний",
                    "Палитра переключилась на «Весь граф», вид закрылся"], 0),
               de=("In dieser Ansicht wählen Sie «Bestelldienst» in der Palette und drücken Enter («In die Ansicht»). Was "
                   "hält die Ansicht jetzt?",
                   ["Eine feste Liste: die gezeigten Knoten und «Bestelldienst»; neue Dienste in Java kommen nicht von selbst",
                    "Die frühere Bedingung und das Ausblenden, «Bestelldienst» obendrein",
                    "«Bestelldienst» nur für diesen Besuch, die Ansicht bleibt, wie sie war",
                    "Die Palette ist auf «Ganzer Graph» gewechselt, die Ansicht geschlossen"], 0),
               en=("In that view you pick Order service in the palette and press Enter (“Add to this view”). What does the "
                   "view hold now?",
                   ["A fixed list: the shown nodes and Order service; new Java services no longer join by themselves",
                    "The earlier condition and the hiding, with Order service on top",
                    "Order service for this visit only, the view as it was",
                    "The palette switched to “Whole graph” and the view closed"], 0)),
            sc(ru=("Большой граф загрузили только что, и поиск по смыслу ещё не готов. Вы набираете /find выкатка. Что поиск "
                   "может найти?",
                   ["Узлы про деплой тоже: смысл берётся прямо из названий",
                    "Только узлы с самим словом: поиску по смыслу нужно время на подготовку",
                    "Ничего, пока поиск по смыслу не готов",
                    "Ничего: без ИИ-модели поиск отклоняется"], 1),
               de=("Ein großer Graph wurde gerade geladen, die Suche nach Bedeutung ist noch nicht bereit. Sie tippen /find "
                   "Rollout. Was kann die Suche finden?",
                   ["Auch Knoten über Deployment: die Bedeutung kommt direkt aus den Titeln",
                    "Nur Knoten mit dem Wort selbst: die Suche nach Bedeutung braucht Zeit zur Vorbereitung",
                    "Nichts, bis die Suche nach Bedeutung bereit ist",
                    "Nichts: ohne KI-Modell wird die Suche abgelehnt"], 1),
               en=("A big graph was just loaded and searching by meaning is not ready yet. You type /find rollout. What can "
                   "the search find?",
                   ["Nodes about deployment too: meaning is read straight from the titles",
                    "Only nodes with the word itself: searching by meaning needs time to get ready",
                    "Nothing until searching by meaning is ready",
                    "Nothing: without an AI model the search is refused"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 7
    dict(
        id="views-save",
        kind=":procedure",
        requires=["views-scene"],
        source="src-readme",
        title={"ru": "Сохранённые виды", "de": "Gespeicherte Ansichten", "en": "Saved views"},
        definition={
            "ru": "Сохранённый вид — цепочка шагов с названием: он не меняет граф и не попадает в его историю. Закреплённый вид "
                  "виден всем в списке «Виды»; ссылка на вид открывает его у любого — собранным по сегодняшнему графу.",
            "de": "Eine gespeicherte Ansicht ist eine Folge von Schritten mit Titel: sie ändert den Graphen nicht und steht nicht in seinem "
                  "Verlauf. Angeheftet sehen sie alle in der Liste «Ansichten»; ihr Link öffnet sie bei jedem — "
                  "zusammengestellt auf dem heutigen Graphen.",
            "en": "A saved view is a chain of steps with a title: it does not change the graph and is not in its history. Pinned, "
                  "everyone sees it in the “Views” list; its link opens it for anyone — built on today's graph.",
        },
        explain={
            "ru": "Вид остаётся черновиком, пока вы его не сохраните. «Сохранить» в полосе спрашивает «Название вида» "
                  "(сначала там слова первого шага, до 40 знаков) и «Закрепить для всех». ==Вид — способ смотреть, а не "
                  "знание==: сохранение не меняет граф — вида нет ни в истории графа, ни в ленте изменений, ни в скачанной "
                  "копии графа; удаление графа удаляет и его виды."
                  "\n\n"
                  "Открытие проходит шаги заново — сразу, без вызова ИИ-модели. Вид из соседей, поиска, выбора по полям "
                  "или пути следует за графом: сервис, который на следующей неделе начнёт принадлежать «Команде платежей», "
                  "появится в нём сам. Вид, собранный из узлов поштучно, — фиксированный список."
                  "\n\n"
                  "Выпадающий список «Виды» слева на карте — на каждом графе — перечисляет закреплённые виды и ваши "
                  "(владелец — имя из настроек), закреплённые первыми: нажатие открывает вид, значок ссылки копирует "
                  "ссылку на вид, «⋯» даёт «Закрепить для всех» / «Открепить», «Переименовать вид», «Удалить вид» (граф не "
                  "меняется). Пока видов нет — «Сохранённых видов пока нет» и подсказка, как их собрать. Вид, собранный "
                  "ассистентом, помнит ваши просьбы, и его значок «Спросить снова» отправляет их ассистенту ещё раз — он "
                  "соберёт вид по сегодняшнему графу."
                  "\n\n"
                  "Отправьте ссылку на вид: кто её откроет, увидит тот же вид — приложение откроет его граф и соберёт вид "
                  "заново. Сделайте в открытом виде шаг — и это снова черновик; «Сохранить» тогда обновит тот же вид. Входа "
                  "пока нет: незакреплённый вид только не показан в списках — открыть его может любой, у кого есть ссылка.",
            "de": "Eine Ansicht bleibt ein Entwurf, bis Sie sie speichern. «Speichern» in der Leiste fragt nach dem «Name der "
                  "Ansicht» (anfangs die Worte des ersten Schritts, bis 40 Zeichen) und «Für alle anheften». ==Eine Ansicht "
                  "ist eine Art zu schauen, kein Wissen==: Speichern ändert den Graphen nicht — die Ansicht steht weder im "
                  "Verlauf des Graphen noch im Änderungs-Feed noch in einer heruntergeladenen Kopie; wer den Graphen löscht, "
                  "löscht seine Ansichten mit."
                  "\n\n"
                  "Öffnen lässt die Schritte neu laufen — sofort, ohne Aufruf des KI-Modells. Eine Ansicht aus Nachbarn, "
                  "Suche, Auswahl nach Feldern oder Pfad folgt dem Graphen: ein Dienst, der nächste Woche dem "
                  "«Payments-Team» gehört, erscheint darin von selbst. Eine Ansicht aus einzeln gewählten Knoten ist eine "
                  "feste Liste."
                  "\n\n"
                  "Die Ausklappliste «Ansichten» links auf der Karte — auf jedem Graphen — listet die angehefteten und Ihre "
                  "eigenen (Besitzer ist der Name aus den Einstellungen), angeheftete zuerst: ein Tipp öffnet eine Ansicht, "
                  "das Link-Symbol kopiert ihren Link, «⋯» bietet «Für alle anheften» / «Lösen», «Ansicht umbenennen», "
                  "«Ansicht löschen» (der Graph bleibt, wie er ist). Ohne Ansichten steht dort «Noch keine gespeicherten "
                  "Ansichten» und wie man eine baut. Eine Ansicht, die der Assistent gebaut hat, behält Ihre Bitten, und ihr "
                  "Symbol «Erneut fragen» schickt sie noch einmal an den Assistenten — er baut sie auf dem heutigen Graphen "
                  "neu."
                  "\n\n"
                  "Schicken Sie den Link einer Ansicht: wer ihn öffnet, sieht dieselbe Ansicht — die App öffnet ihren "
                  "Graphen und stellt sie neu zusammen. Machen Sie in der offenen Ansicht einen Schritt, ist sie wieder ein "
                  "Entwurf; «Speichern» aktualisiert dann dieselbe Ansicht. Eine Anmeldung gibt es noch nicht: eine nicht "
                  "angeheftete Ansicht ist nur nicht gelistet — öffnen kann sie jeder mit dem Link.",
            "en": "A view stays a draft until you save it. Save in the bar asks for “The view's title” (it starts as the "
                  "first step in words, up to 40 characters) and “Pin for everyone”. ==A view is a way of looking, not "
                  "knowledge==: saving does not change the graph — the view is not in the graph's history, the change feed "
                  "or a downloaded copy; deleting the graph deletes its views."
                  "\n\n"
                  "Opening runs the steps again — at once, with no AI model call. A view of neighbours, a search, a select "
                  "by fields or a path follows the graph: a service the Payments team starts to own next week appears in it "
                  "by itself. A view put together node by node is a fixed list."
                  "\n\n"
                  "The “Views” drop-down on the left of the map — on every graph — lists the pinned views and your own (the "
                  "owner is the name in Settings), pinned first: a tap opens one, the link icon copies its link, “⋯” offers "
                  "“Pin for everyone” / “Unpin”, “Rename the view”, “Delete the view” (the graph stays as it is). With none "
                  "it says “No saved views yet” and how to make one. A view the assistant built keeps your requests, and "
                  "its “Ask again” icon sends them to the assistant once more, which rebuilds it on today's graph."
                  "\n\n"
                  "Send a view's link: whoever opens it sees the same view — the app opens its graph and builds it afresh. "
                  "Take a step in the open view and it is a draft again; Save then updates the same view. There is no "
                  "sign-in yet: an unpinned view is only unlisted — anyone with its link can open it.",
        },
        example={
            "ru": "1. «Только эта» на «Команде платежей», затем «Добавить соседей» (у команды одна связь — «принадлежит»). В "
                  "полосе «Команда платежей · соседи»; на карте команда и пять её сервисов.\n"
                  "2. «Сохранить»: название «Всё, чем владеет команда платежей», флажок «Закрепить для всех». Появляется "
                  "«Вид «Всё, чем владеет команда платежей» сохранён».\n"
                  "3. Значок ссылки в полосе («Копировать ссылку») — и отправьте коллеге: у неё тот же вид, собранный на её "
                  "экране.\n"
                  "4. Через неделю новый сервис возвратов получает связь «принадлежит» → «Команда платежей»: при открытии "
                  "вида сервисов уже шесть.\n"
                  "5. «Виды» → «⋯» у вида → «Удалить вид»: «Удалить вид «Всё, чем владеет команда платежей»? Граф не "
                  "изменится.»",
            "de": "1. «Nur dieses» auf «Payments-Team», dann «Nachbarn hinzufügen» (das Team hat nur die Relation «gehört "
                  "zu»). Die Leiste sagt «Payments-Team · Nachbarn»; auf der Karte das Team und seine fünf Dienste.\n"
                  "2. «Speichern»: Titel «Alles, was dem Payments-Team gehört», Kästchen «Für alle anheften». Es erscheint "
                  "«Ansicht „Alles, was dem Payments-Team gehört“ gespeichert».\n"
                  "3. Das Link-Symbol in der Leiste («Link kopieren») — und an eine Kollegin schicken: sie sieht dieselbe "
                  "Ansicht, auf ihrem Bildschirm zusammengestellt.\n"
                  "4. Eine Woche später bekommt ein neuer Erstattungsdienst «gehört zu» → «Payments-Team»: beim Öffnen sind "
                  "es sechs Dienste.\n"
                  "5. «Ansichten» → «⋯» an der Ansicht → «Ansicht löschen»: «Ansicht „Alles, was dem Payments-Team gehört“ "
                  "löschen? Der Graph bleibt unverändert.»",
            "en": "1. “Show only this” on Payments team, then “Add neighbours” (a team has one relation, owned by). The bar "
                  "says “Payments team · neighbours”; the map shows the team and its five services.\n"
                  "2. Save: title “Payments team services”, tick “Pin for everyone”. “View «Payments team services» saved” "
                  "appears.\n"
                  "3. The link icon in the bar (“Copy link”), then send it to a colleague: she sees the same view, built on "
                  "her screen.\n"
                  "4. A week later a new refunds service gets “owned by” → Payments team: opening the view shows six "
                  "services.\n"
                  "5. “Views” → “⋯” on the view → “Delete the view”: “Delete the view «Payments team services»? The graph "
                  "stays as it is.”",
        },
        items=[
            sc(ru=("Вы сохранили и закрепили «Всё, чем владеет команда платежей». Что изменилось?",
                   ["В истории графа появилась правка, как при любом изменении",
                    "Вид появился в списке «Виды» у всех на этом графе; граф и его история не изменились",
                    "Вид есть только у вас, а ссылка передаёт другим его копию",
                    "В графе появился новый узел — вид"], 1),
               de=("Sie haben «Alles, was dem Payments-Team gehört» gespeichert und angeheftet. Was hat sich geändert?",
                   ["Im Verlauf des Graphen steht eine Änderung, wie bei jeder Bearbeitung",
                    "Die Ansicht steht bei allen in der Liste «Ansichten» dieses Graphen; der Graph und sein Verlauf sind unverändert",
                    "Die Ansicht gibt es nur bei Ihnen, der Link gibt eine Kopie weiter",
                    "Im Graphen ist ein neuer Knoten entstanden — die Ansicht"], 1),
               en=("You saved and pinned “Payments team services”. What has changed?",
                   ["An edit appeared in the graph's history, as with any change",
                    "The view is in everyone's “Views” list on this graph; the graph and its history are unchanged",
                    "The view exists for you only; the link hands others a copy",
                    "A new node appeared in the graph — the view"], 1)),
            sc(ru=("Коллега открывает вашу ссылку на вид через месяц, когда к «Команде платежей» присоединились ещё три "
                   "сервиса. Что она увидит?",
                   ["Пять сервисов, которые были при сохранении",
                    "Ошибку: граф изменился с момента сохранения",
                    "Все восемь: вид собирается по сегодняшнему графу"], 2),
               de=("Eine Kollegin öffnet den Link Ihrer Ansicht einen Monat später; inzwischen gehören drei weitere Dienste "
                   "zum «Payments-Team». Was sieht sie?",
                   ["Die fünf Dienste vom Zeitpunkt des Speicherns",
                    "Einen Fehler: der Graph hat sich seitdem geändert",
                    "Alle acht: die Ansicht entsteht auf dem heutigen Graphen"], 2),
               en=("A colleague opens your view's link a month later, after three more services joined the Payments team. "
                   "What does she see?",
                   ["The five services there when you saved it",
                    "An error: the graph has changed since",
                    "All eight: the view is built on today's graph"], 2)),
            sc(ru=("Вы не закрепили вид. Кто может его открыть?",
                   ["Любой, у кого есть ссылка: незакреплённый вид только не показан в списках",
                    "Только вы, после входа",
                    "Никто другой: чужой вид не откроется",
                    "Все: незакреплённый вид тоже стоит в списке у каждого"], 0),
               de=("Sie haben eine Ansicht nicht angeheftet. Wer kann sie öffnen?",
                   ["Jeder mit dem Link: nicht angeheftet heißt nur nicht gelistet",
                    "Nur Sie, nach der Anmeldung",
                    "Niemand sonst: eine fremde Ansicht öffnet sich nicht",
                    "Alle: auch eine nicht angeheftete steht bei jedem in der Liste"], 0),
               en=("You did not pin a view. Who can open it?",
                   ["Anyone with its link: unpinned only means unlisted",
                    "Only you, once signed in",
                    "Nobody else: another person's view does not open",
                    "Everyone: an unpinned view is in everyone's list too"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 8
    dict(
        id="big-window",
        kind=":definition",
        requires=["map-basics"],
        source="src-readme",
        title={"ru": "Большой граф: узел и его окружение", "de": "Ein großer Graph: ein Knoten und sein Umfeld",
               "en": "A big graph: one node and its surroundings"},
        definition={
            "ru": "В большом графе — от 500 узлов — карта показывает не всё сразу, а звёздную систему: выбранный узел в "
                  "центре, его соседи на дугах и немного дальше. Найти и открыть можно любой узел графа.",
            "de": "In einem großen Graphen — ab 500 Knoten — zeigt die Karte nicht alles auf einmal, sondern ein "
                  "Sternsystem: den gewählten Knoten in der Mitte, seine Nachbarn auf Bögen und ein paar weiter draußen. "
                  "Finden und öffnen lässt sich jeder Knoten.",
            "en": "In a big graph — 500 nodes and more — the map shows not everything at once but a star system: the chosen "
                  "node in the centre, its neighbours on arcs and a few further out. Any node can still be found and opened.",
        },
        explain={
            "ru": "Граф в несколько сотен узлов карта рисует целиком. Начиная с 500 узлов она рисует звёздную систему: узел "
                  "в центре, его соседи на дугах по связям (с числом на каждой) и немного дальше. Под картой подпись: "
                  "«Показаны n из m узлов — рядом с «…»». Например, «Ландшафт компонентов» — около 3 600 компонентов — "
                  "открывается вокруг самого связанного из них."
                  "\n\n"
                  "«+N» на узле раскрывает скрытых соседей рядом, «−» сворачивает обратно. Нажатие только выделяет, правый "
                  "клик тоже ничего не перестраивает — он открывает меню. Систему вокруг узла строит «Центр здесь» в его "
                  "меню, «Самые связанные» — последний, свёрнутый раздел выпадающего списка «Виды», — и палитра: Ctrl+K без "
                  "слов первыми предлагает восемь самых связанных узлов."
                  "\n\n"
                  "Палитра ищет по всему графу, а не только по тому, что на экране: найдите узел далеко от центра, "
                  "откройте его — и карта перейдёт к нему, вокруг встанет его звёздная система. Так же открывается узел по "
                  "ссылке."
                  "\n\n"
                  "==«Фильтр по свойству» на большом графе видит не весь граф, а только часть вокруг того места, где вы "
                  "сейчас==, и так и пишет: «Фильтр видит только загруженную часть графа.» Чтобы найти все узлы с нужным "
                  "значением поля, попросите ассистента собрать вид — он ищет по всему графу.",
            "de": "Einen Graphen mit einigen hundert Knoten zeichnet die Karte ganz. Ab 500 Knoten zeichnet sie ein "
                  "Sternsystem: einen Knoten in der Mitte, seine Nachbarn auf Bögen je Relation (mit ihrer Anzahl) und ein "
                  "paar weiter draußen. Unter der Karte steht «n von m Knoten — rund um „…“». Die «Komponentenlandschaft» "
                  "etwa — rund 3 600 Komponenten — öffnet sich um die am stärksten verbundene."
                  "\n\n"
                  "«+N» an einem Knoten klappt verborgene Nachbarn daneben auf, «−» klappt sie wieder zu. Ein Tipp wählt nur "
                  "aus, ein Rechtsklick baut ebenfalls nichts um — er öffnet das Menü. Das System um einen Knoten baut «Hier "
                  "zentrieren» in seinem Menü, ebenso «Am stärksten verbunden» — der letzte, zugeklappte Abschnitt der "
                  "Ausklappliste «Ansichten» — und die Palette: Strg+K ohne Eingabe bietet zuerst die acht am stärksten "
                  "verbundenen Knoten."
                  "\n\n"
                  "Die Palette sucht im ganzen Graphen, nicht nur in dem, was auf dem Bildschirm ist: finden Sie einen "
                  "Knoten weit weg von der Mitte, öffnen Sie ihn — die Karte geht zu ihm, sein Sternsystem baut sich um ihn "
                  "auf. Genauso öffnet sich ein Knoten über einen Link."
                  "\n\n"
                  "==«Nach Eigenschaft filtern» sieht auf einem großen Graphen nicht den ganzen Graphen, sondern nur den "
                  "Teil um die Stelle, an der Sie gerade sind==, und sagt es selbst: «Der Filter sieht nur den geladenen "
                  "Teil des Graphen.» Um alle Knoten mit einem bestimmten Feldwert zu finden, bitten Sie den Assistenten um "
                  "eine Ansicht — er sucht im ganzen Graphen.",
            "en": "A graph of a few hundred nodes is drawn whole. From 500 nodes the map draws a star system: one node in "
                  "the centre, its neighbours on arcs by relation (each with its count), and a few further out. The note "
                  "under the map says “Showing n of m nodes — around «…»”. The “Component landscape”, say — about 3 600 "
                  "components — opens round its most connected one."
                  "\n\n"
                  "“+N” on a node opens the hidden neighbours beside it, “−” folds them back. A tap only selects, and a "
                  "right-click rebuilds nothing either — it opens the menu. “Centre here” in a node's menu builds the star "
                  "system round it, and so do “Most connected” — the last, folded section of the “Views” drop-down — and "
                  "the palette: Ctrl+K with nothing typed offers the eight most connected nodes first."
                  "\n\n"
                  "The palette searches the whole graph, not only what is on screen: find a node far from the centre, open "
                  "it, and the map moves to it, its star system forming round it. A node opened from a link does the "
                  "same."
                  "\n\n"
                  "==On a big graph “Filter by property” sees not the whole graph but only the part around where you are==, "
                  "and says so itself: “The filter sees only the loaded part of the graph.” To find every node with a "
                  "given field value, ask the assistant for a view — it searches the whole graph.",
        },
        example={
            "ru": "1. Откройте «Ландшафт компонентов»: в центре самый связанный компонент, вокруг дуги «зависит от» и «нужен "
                  "для», под картой «Показаны … из … узлов — рядом с «…»».\n"
                  "2. Ctrl+K, слово «биллинг»: находится компонент далеко от центра, вида «Биллинг: …». Откройте его — "
                  "карта перешла к нему.\n"
                  "3. На узле «+12»: нажмите — двенадцать соседей раскрылись рядом; «−» их сворачивает.\n"
                  "4. Нажмите другой компонент один раз: он выделен, система не перестроилась. Меню → «Центр здесь»: теперь "
                  "перестроилась.\n"
                  "5. «Фильтр по свойству» приглушает только узлы вокруг вас и предупреждает об этом.",
            "de": "1. Öffnen Sie die «Komponentenlandschaft»: in der Mitte die am stärksten verbundene Komponente, ringsum "
                  "Bögen «hängt ab von» und «wird gebraucht von», unter der Karte «… von … Knoten — rund um „…“».\n"
                  "2. Strg+K, das Wort «Abrechnung»: eine Komponente weit weg von der Mitte wird gefunden, etwa "
                  "«Abrechnung: …». Öffnen Sie sie — die Karte geht zu ihr.\n"
                  "3. An einem Knoten «+12»: tippen — zwölf Nachbarn klappen daneben auf; «−» klappt sie zu.\n"
                  "4. Tippen Sie einmal auf eine andere Komponente: sie ist ausgewählt, das System bleibt. Menü → «Hier "
                  "zentrieren»: jetzt baut es sich um.\n"
                  "5. «Nach Eigenschaft filtern» blendet nur Knoten um Sie herum ab und warnt davor.",
            "en": "1. Open the “Component landscape”: its most connected component in the centre, arcs “depends on” and "
                  "“needed by” round it, and under the map “Showing … of … nodes — around «…»”.\n"
                  "2. Ctrl+K, the word “billing”: a Billing component far from the centre is found. Open it — the map moves "
                  "to it.\n"
                  "3. A node shows “+12”: tap it — twelve neighbours open beside it; “−” folds them back.\n"
                  "4. Tap another component once: it is selected, the star system stays. Its menu → “Centre here”: now it "
                  "rebuilds.\n"
                  "5. “Filter by property” dims only the nodes around you, and warns that it does.",
        },
        items=[
            sc(ru=("В «Ландшафте компонентов» около 3 600 узлов. Что карта показывает сразу после открытия?",
                   ["Все 3 600 узлов разом",
                    "Звёздную систему вокруг самого связанного компонента и подпись «Показаны n из m узлов»",
                    "Пустую карту, пока вы не начнёте искать",
                    "Список узлов вместо карты"], 1),
               de=("Die «Komponentenlandschaft» hat rund 3 600 Knoten. Was zeigt die Karte direkt nach dem Öffnen?",
                   ["Alle 3 600 Knoten auf einmal",
                    "Das Sternsystem um die am stärksten verbundene Komponente und den Hinweis «n von m Knoten»",
                    "Eine leere Karte, bis Sie suchen",
                    "Eine Liste der Knoten statt der Karte"], 1),
               en=("The “Component landscape” has about 3 600 nodes. What does the map show right after opening it?",
                   ["All 3 600 nodes at once",
                    "The star system round its most connected component, with “Showing n of m nodes”",
                    "An empty map until you search",
                    "A list of nodes instead of the map"], 1)),
            sc(ru=("В «Ландшафте компонентов» вы включаете «Фильтр по свойству». Какие узлы он оценивает?",
                   ["Все узлы графа",
                    "Только соседей выделенного узла",
                    "Только часть графа вокруг того места, где вы, — и сам об этом пишет"], 2),
               de=("In der «Komponentenlandschaft» schalten Sie «Nach Eigenschaft filtern» ein. Welche Knoten beurteilt er?",
                   ["Alle Knoten des Graphen",
                    "Nur die Nachbarn des ausgewählten Knotens",
                    "Nur den Teil um die Stelle, an der Sie sind — und sagt das selbst"], 2),
               en=("In the “Component landscape” you turn on “Filter by property”. Which nodes does it judge?",
                   ["Every node of the graph",
                    "Only the selected node's neighbours",
                    "Only the part around where you are — and it says so"], 2)),
            sc(ru=("В звёздной системе «Ландшафта компонентов» вы один раз нажали на компонент. Что с картой?",
                   ["Звёздная система перестроилась вокруг него",
                    "Карта поднялась на уровень галактики",
                    "Открылась его карточка",
                    "Он выделен, система та же — перестроит её «Центр здесь» в меню"], 3),
               de=("Im Sternsystem der «Komponentenlandschaft» tippen Sie einmal auf eine Komponente. Was passiert mit der "
                   "Karte?",
                   ["Das Sternsystem baut sich um sie herum neu",
                    "Die Karte steigt auf die Ebene der Galaxie",
                    "Ihr Popup öffnet sich",
                    "Sie ist ausgewählt, das System bleibt — neu baut es «Hier zentrieren» im Menü"], 3),
               en=("In the landscape's star system you tap a component once. What happens to the map?",
                   ["The star system rebuilds round it",
                    "The map goes up to the galaxy level",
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
        title={"ru": "Карта большого графа: три уровня", "de": "Die Karte eines großen Graphen: drei Ebenen",
               "en": "A big graph's map: three levels"},
        definition={
            "ru": "Начиная с 500 узлов у карты три уровня: вселенная (галактики — группы плотно связанных узлов — дисками), "
                  "одна галактика и звёздная система. Отдаляйте — вверх, нажмите диск или звезду — вниз, Esc — обратно.",
            "de": "Ab 500 Knoten hat die Karte drei Ebenen: Universum (Galaxien — Gruppen dicht verbundener Knoten — als "
                  "Scheiben), eine Galaxie und das Sternsystem. Herauszoomen — hinauf, Scheibe oder Stern antippen — hinab, Esc — zurück.",
            "en": "From 500 nodes the map has three levels: the universe (galaxies — groups of densely linked nodes — as "
                  "discs), one galaxy, and the star system. Zoom out to go up, tap a disc or star to go down, Escape to return.",
        },
        explain={
            "ru": "Галактики Loretile находит сам — по связям графа: то же состояние графа — те же галактики. Группы меньше "
                  "10 узлов вливаются в галактику, с которой связаны больше всего; галактик не больше 150; оставшиеся в "
                  "мелких группах и узлы без связей только считаются. Галактика названа по своему самому связанному узлу. "
                  "В первый раз на большом графе поиск занимает несколько секунд: «Ищем галактики — …»."
                  "\n\n"
                  "Вселенная: каждая галактика — диск по числу узлов, мосты между галактиками — линии, тем толще, чем больше "
                  "связей, «Вы здесь» — на галактике звёздной системы, из которой вы пришли. Подпись внизу считает: "
                  "«Галактик: n · тем без связей: … · в мелких группах: …». Галактика: её 50 самых связанных узлов внутри "
                  "обода, самые связанные подписаны, остальные — при наведении; соседние галактики — дисками за ободом, с "
                  "числом связей к каждой. Звёздная система: узел и его окрестность — здесь читают и правят."
                  "\n\n"
                  "Как ходить: отдаляйте звёздную систему за её границу и дальше — карта поднимется к её галактике, потом к "
                  "вселенной. Приблизьте диск или звезду за границу, нажмите на них (или Enter с клавиатуры) — спуститесь. "
                  "Цепочка над картой «Вселенная › Группа «…» › …» называет уровень и ведёт к другим. ==Esc возвращает к "
                  "звёздной системе, какой вы её оставили.== «Назад» браузера (Alt+←) идёт по пройденному шаг за шагом — "
                  "галактика, вселенная, прежние центры, — «Вперёд» обратно. Уровень строится вокруг того, что было на "
                  "экране: вид не прыгает."
                  "\n\n"
                  "На уровне галактики полоса предлагает «Сохранить как вид». Вид запоминает центральный узел галактики, а "
                  "не саму группу: после правок галактики находятся заново и могут поменять состав и имя. Открытый позже, "
                  "вид покажет галактику, в которой этот узел окажется, с её границей — узлами снаружи, связанными с ней. У "
                  "вида из шагов уровней нет; они есть у обычной карты.",
            "de": "Die Galaxien findet Loretile selbst — aus den Verbindungen des Graphen: derselbe Stand des Graphen ergibt "
                  "dieselben Galaxien. Gruppen unter 10 Knoten gehen in der Galaxie auf, mit der sie am meisten verbunden "
                  "sind; höchstens 150 Galaxien; was in kleinen Gruppen bleibt und Knoten ohne Verbindung werden nur "
                  "gezählt. Eine Galaxie heißt nach ihrem am stärksten verbundenen Knoten. Beim ersten Mal dauert die Suche "
                  "auf einem großen Graphen einige Sekunden: «Galaxien werden gesucht — …»."
                  "\n\n"
                  "Universum: jede Galaxie eine Scheibe nach ihrer Knotenzahl, die Brücken zwischen Galaxien Linien, umso "
                  "dicker, je mehr Verbindungen, «Sie sind hier» auf der Galaxie des Sternsystems, aus dem Sie kommen. Der "
                  "Hinweis unten zählt: «n Galaxien · … Themen ohne Verbindung · … in kleinen Gruppen». Galaxie: ihre 50 am "
                  "stärksten verbundenen Knoten in einem Rand, die am stärksten verbundenen beschriftet, die übrigen beim "
                  "Darüberfahren; die Nachbargalaxien als Scheiben jenseits des Rands, mit der Zahl der Verbindungen zu "
                  "jeder. Sternsystem: ein Knoten und seine Umgebung — hier lesen und bearbeiten Sie."
                  "\n\n"
                  "So bewegen Sie sich: zoomen Sie aus einem Sternsystem über seine Grenze hinaus und weiter — die Karte "
                  "steigt zu seiner Galaxie auf, dann zum Universum. Zoomen Sie über eine Scheibe oder einen Stern hinein "
                  "oder tippen Sie ihn an (Enter mit der Tastatur) — Sie steigen hinab. Die Leiste über der Karte "
                  "«Universum › Gruppe „…“ › …» nennt die Ebene und führt zu den anderen. ==Esc bringt Sie zum Sternsystem "
                  "zurück, wie Sie es verlassen haben.== Zurück im Browser (Alt+←) geht den Weg Schritt für Schritt "
                  "zurück — Galaxie, Universum, frühere Zentren —, Vorwärts wieder vor. Eine Ebene bildet sich um das, was "
                  "auf dem Schirm war: die Ansicht springt nicht."
                  "\n\n"
                  "Auf der Ebene einer Galaxie bietet die Leiste «Als Ansicht speichern». Die Ansicht merkt sich den "
                  "zentralen Knoten der Galaxie, nicht die Gruppe selbst: nach Änderungen werden Galaxien neu gefunden und "
                  "können Zusammensetzung und Namen wechseln. Später geöffnet zeigt die Ansicht die Galaxie, in der dieser "
                  "Knoten dann liegt, mit ihrer Grenze — den Knoten außerhalb, die mit ihr verbunden sind. Eine Ansicht aus "
                  "Schritten hat keine Ebenen; die normale Karte hat sie.",
            "en": "Loretile finds the galaxies itself, from the graph's links: the same state of the graph gives the same "
                  "galaxies. Groups under 10 nodes are merged into the galaxy they link to most; at most 150 galaxies; what "
                  "stays in small groups and nodes with no link are only counted. A galaxy is named after its most "
                  "connected node. The first time on a big graph the search takes a few seconds: “Computing galaxies — …”."
                  "\n\n"
                  "Universe: every galaxy a disc sized by its nodes, the bridges between galaxies lines as thick as they "
                  "are many, “You are here” on the galaxy of the star system you came from. The note at the bottom counts: "
                  "“n galaxies · … topics with no link · … in small groups”. Galaxy: its 50 most connected nodes inside a "
                  "rim, the most linked named, the rest on hover; the neighbouring galaxies as discs beyond the rim, with "
                  "the number of links to each. Star system: a node and its neighbourhood — where you read and edit."
                  "\n\n"
                  "Moving: zoom out of a star system past its bound and keep going — the map goes up to its galaxy, then to "
                  "the universe. Zoom in on a disc or a star past the bound, or tap it (Enter from the keyboard), to go "
                  "down. The breadcrumb over the map, “Universe › Group «…» › …”, names the level and leads to the others. "
                  "==Escape returns to the star system as you left it.== The browser's Back (Alt+←) walks your way back step "
                  "by step — galaxy, universe, earlier centres — and Forward again. A level forms around what was on "
                  "screen: the view does not jump."
                  "\n\n"
                  "At a galaxy level the bar offers “Save as view”. The view remembers the galaxy's central node, not the "
                  "group itself: galaxies are found anew after edits and can change their members and their name. Opened "
                  "later, the view shows the galaxy that node is in by then, with its border — the nodes outside linked to "
                  "it. A view built from steps has no levels; the normal map has them.",
        },
        example={
            "ru": "1. В «Ландшафте компонентов», в звёздной системе компонента «Биллинг: …», крутите колесо на отдаление. За "
                  "границей карта становится его галактикой — она названа по своему самому связанному компоненту.\n"
                  "2. Дальше: вселенная — диски, примерно по одному на область (на картинке их 29), «Вы здесь» на "
                  "галактике этого компонента.\n"
                  "3. Нажмите диск, названный по компоненту «Платежи: …»: его галактика встаёт там, где был диск.\n"
                  "4. Нажмите звезду — её звёздная система вырастает из неё.\n"
                  "5. Вернитесь на уровень галактики и нажмите «Сохранить как вид»: вид сохранён с названием галактики, в "
                  "полосе «галактика «…»».\n"
                  "6. Esc на уровне галактики или вселенной — снова звёздная система, как вы её оставили.",
            "de": "1. In der «Komponentenlandschaft», im Sternsystem einer Komponente «Abrechnung: …», drehen Sie das Mausrad "
                  "zum Herauszoomen. Hinter der Grenze wird die Karte zu ihrer Galaxie — benannt nach ihrer am stärksten "
                  "verbundenen Komponente.\n"
                  "2. Weiter: das Universum — Scheiben, etwa eine je Bereich (im Bild sind es 29), «Sie sind hier» auf der "
                  "Galaxie dieser Komponente.\n"
                  "3. Tippen Sie die Scheibe an, die nach einer Komponente «Zahlungen: …» heißt: ihre Galaxie entsteht dort, "
                  "wo die Scheibe war.\n"
                  "4. Tippen Sie einen Stern an — sein Sternsystem wächst aus ihm heraus.\n"
                  "5. Zurück auf der Ebene der Galaxie: «Als Ansicht speichern» speichert eine Ansicht unter dem Namen der "
                  "Galaxie, in der Leiste «Galaxie „…“».\n"
                  "6. Esc auf der Ebene einer Galaxie oder des Universums — wieder das Sternsystem, wie Sie es verlassen "
                  "haben.",
            "en": "1. In the “Component landscape”, in the star system of a Billing component, turn the wheel to zoom out. "
                  "Past the bound the map becomes its galaxy — named after its most connected component.\n"
                  "2. Further: the universe — discs, about one per area (29 in the picture), “You are here” on that "
                  "component's galaxy.\n"
                  "3. Tap the disc named after a Payments component: its galaxy forms where the disc stood.\n"
                  "4. Tap a star — its star system grows out of it.\n"
                  "5. Back at a galaxy level, “Save as view” saves a view under the galaxy's name, the bar saying "
                  "“galaxy «…»”.\n"
                  "6. Escape at a galaxy or universe level — the star system again, as you left it.",
        },
        items=[
            sc(ru=("Почему сохранённый вид галактики помнит её центральный узел, а не саму группу узлов?",
                   ["Галактики случайны при каждом открытии графа",
                    "Список узлов галактики не помещается в вид",
                    "После правок галактики находятся заново и могут поменять состав; узел найдёт свою галактику, какой "
                    "она стала",
                    "Чтобы вид можно было открыть без графа"], 2),
               de=("Warum merkt sich eine gespeicherte Galaxie-Ansicht ihren zentralen Knoten und nicht die Gruppe selbst?",
                   ["Galaxien sind bei jedem Öffnen des Graphen zufällig",
                    "Die Liste der Knoten einer Galaxie passt nicht in eine Ansicht",
                    "Nach Änderungen werden Galaxien neu gefunden und können sich ändern; der Knoten findet seine Galaxie, "
                    "wie sie dann ist",
                    "Damit man die Ansicht ohne den Graphen öffnen kann"], 2),
               en=("Why does a saved galaxy view remember its central node rather than the group itself?",
                   ["Galaxies are random each time the graph opens",
                    "A galaxy's list of nodes does not fit in a view",
                    "Galaxies are found anew after edits and can change; the node finds its galaxy as it is then",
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
            sc(ru=("От большой галактики отходят две группы по 6 узлов, связанные с ней. Что покажет для них вселенная?",
                   ["Каждую — отдельным маленьким диском",
                    "Они войдут в галактику, с которой связаны сильнее всего: группы меньше 10 узлов вливаются",
                    "Ничего: их посчитают узлами без связей"], 1),
               de=("An einer großen Galaxie hängen zwei Gruppen zu je 6 Knoten, mit ihr verbunden. Was zeigt das Universum "
                   "für sie?",
                   ["Jede als eigene kleine Scheibe",
                    "Sie gehen in der Galaxie auf, mit der sie am meisten verbunden sind: Gruppen unter 10 Knoten werden eingegliedert",
                    "Nichts: sie zählen als Knoten ohne Verbindung"], 1),
               en=("Two groups of 6 nodes each hang off a big galaxy, linked to it. What does the universe show for them?",
                   ["Each as a small disc of its own",
                    "They join the galaxy they link to most: groups under 10 nodes are merged",
                    "Nothing: they are counted as nodes with no link"], 1)),
        ],
    ),
]
