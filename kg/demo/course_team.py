"""«Loretile для вашей команды», part 1 — your team's graph: what Loretile is
for, reading the map, changing the graph, the graphs of a team. One idea a
topic, its why, one example on the platform demo («Онтология платформы» +
«Платформа — продакшен»), three questions on the concept. Content only —
kg/demo/build_courses.py builds the demo logs."""
from build_courses import sc


def P(*paras):
    """An explanation's paragraphs, one blank line apart."""
    return "\n\n".join(paras)


TOPICS = [
    # ------------------------------------------------------------------ 1
    dict(
        id="graph-why",
        kind=":definition",
        requires=[],
        source="src-readme",
        title={"ru": "Зачем Loretile: вещи, связи и проверка",
               "de": "Wozu Loretile: Dinge, Verbindungen und die Prüfung",
               "en": "What Loretile is for: things, links and the check"},
        definition={
            "ru": "Loretile держит знание команды графом: вещи — узлы, отношения между ними — связи. Граф читают люди и агенты, и каждая правка проверяется до того, как попасть в него.",
            "de": "Loretile hält das Wissen eines Teams als Graphen: Dinge sind Knoten, ihre Beziehungen Verbindungen. Menschen und Agenten lesen ihn, und jede Änderung wird geprüft, bevor sie hineinkommt.",
            "en": "Loretile keeps a team's knowledge as a graph: things are nodes, how they relate are links. People and agents read it, and every edit is checked before it gets in.",
        },
        explain={
            "ru": P(
                "Знание команды обычно разбросано: таблица сервисов, страница в вики, память старожила. Каждый источник отвечает на свой вопрос и устаревает по-своему, и на вопрос «кто отвечает за базу платежей?» три источника дают три ответа. Loretile собирает это знание в один граф. Вещь — узел: «Платёжный сервис», «Команда платежей», «База платежей». Отношение — связь со словом: «Платёжный сервис» «принадлежит» «Команде платежей» и «пишет в» «Базу платежей».",
                "Граф читают двое. Люди — на карте и в окнах узлов. Агенты — ассистент Loretile и программы ваших коллег — читают те же узлы и связи и отвечают по ним. Поэтому граф не должен врать: ошибка в нём — это ошибка в каждом ответе.",
                "==Каждая правка проверяется до того, как попасть в граф.== Какие бывают типы узлов, их поля, какие связи допустимы и сколько их — задаёт онтология, словарь графа. Правка, которая с ней не сходится, не сохраняется, а приложение говорит словами, что не так. Так на граф можно опереться, даже когда его правят десятки людей.",
            ),
            "de": P(
                "Das Wissen eines Teams liegt meist verstreut: eine Tabelle der Dienste, eine Wiki-Seite, das Gedächtnis eines Kollegen. Jede Quelle beantwortet ihre eigene Frage und veraltet auf ihre Weise; auf «Wer ist für die Zahlungsdatenbank zuständig?» geben drei Quellen drei Antworten. Loretile sammelt dieses Wissen in einem Graphen. Ein Ding ist ein Knoten: «Zahlungsdienst», «Payments-Team», «Zahlungsdatenbank». Eine Beziehung ist eine Verbindung mit einem Wort: «Zahlungsdienst» «gehört zu» «Payments-Team» und «schreibt in» «Zahlungsdatenbank».",
                "Zwei lesen den Graphen. Menschen — auf der Karte und in den Fenstern der Knoten. Agenten — der Assistent von Loretile und die Programme Ihrer Kollegen — lesen dieselben Knoten und Verbindungen und antworten danach. Darum darf der Graph nicht lügen: ein Fehler darin ist ein Fehler in jeder Antwort.",
                "==Jede Änderung wird geprüft, bevor sie in den Graphen kommt.== Welche Knotentypen es gibt, ihre Felder, welche Verbindungen erlaubt sind und wie viele — das legt die Ontologie fest, das Vokabular des Graphen. Eine Änderung, die nicht zu ihr passt, wird nicht gespeichert, und die App sagt in Worten, was nicht stimmt. So kann man sich auf den Graphen verlassen, auch wenn Dutzende ihn bearbeiten.",
            ),
            "en": P(
                "A team's knowledge is usually scattered: a spreadsheet of services, a wiki page, an old hand's memory. Each source answers its own question and goes stale in its own way, and asked “who is responsible for the payments database?” three sources give three answers. Loretile gathers that knowledge into one graph. A thing is a node: “Payment service”, “Payments team”, “Payments database”. A relationship is a link with a word: “Payment service” is “owned by” “Payments team” and “writes to” “Payments database”.",
                "Two kinds of reader use the graph. People — on the map and in the nodes' windows. Agents — Loretile's assistant and your colleagues' programs — read the same nodes and links and answer from them. So the graph must not lie: a mistake in it is a mistake in every answer.",
                "==Every edit is checked before it gets into the graph.== Which node types exist, their fields, which links are allowed and how many — the ontology says, the graph's vocabulary. An edit that does not fit it is not saved, and the app says in words what is wrong. That is why the graph can be relied on even when dozens of people edit it.",
            ),
        },
        example={
            "ru": "Откройте пример «Платформа — продакшен»: 31 узел — команды, сервисы, хранилища, очереди и релизы. Откройте «Платёжный сервис»: в его окне видно, кому он принадлежит, что вызывает и куда пишет. Ту же картину получит ассистент, если спросить его, кто отвечает за платежи.",
            "de": "Öffnen Sie das Beispiel «Plattform — Produktion»: 31 Knoten — Teams, Dienste, Speicher, Queues und Releases. Öffnen Sie «Zahlungsdienst»: sein Fenster zeigt, wem er gehört, was er aufruft und wohin er schreibt. Dasselbe Bild bekommt der Assistent, wenn Sie ihn fragen, wer für Zahlungen zuständig ist.",
            "en": "Open the example “Platform — production”: 31 nodes — teams, services, data stores, queues and releases. Open “Payment service”: its window shows who owns it, what it calls and where it writes. The assistant gets the same picture when you ask it who is responsible for payments.",
        },
        items=[
            sc(ru=("Что в Loretile становится узлом?",
                   ["Вещь, о которой говорит команда: сервис, команда, база", "Документ, из которого взято знание", "Строка таблицы настроек", "Каждое слово описания"], 0),
               de=("Was wird in Loretile ein Knoten?",
                   ["Ein Ding, von dem das Team spricht: ein Dienst, ein Team, eine Datenbank", "Das Dokument, aus dem das Wissen stammt", "Eine Zeile einer Einstellungstabelle", "Jedes Wort einer Beschreibung"], 0),
               en=("What becomes a node in Loretile?",
                   ["A thing the team talks about: a service, a team, a database", "The document the knowledge came from", "A row of a settings table", "Every word of a description"], 0)),
            sc(ru=("Кто читает граф?",
                   ["И люди, и агенты — по одним и тем же узлам и связям", "Только люди на карте", "Только ассистент", "Только тот, кто его создал"], 0),
               de=("Wer liest den Graphen?",
                   ["Menschen und Agenten — dieselben Knoten und Verbindungen", "Nur Menschen auf der Karte", "Nur der Assistent", "Nur wer ihn angelegt hat"], 0),
               en=("Who reads the graph?",
                   ["Both people and agents — the same nodes and links", "Only people, on the map", "Only the assistant", "Only whoever created it"], 0)),
            sc(ru=("Правка не сходится с онтологией. Что будет?",
                   ["Она не сохранится, и приложение скажет почему", "Сохранится с пометкой об ошибке", "Сохранится, а онтология подстроится под неё", "Сохранится, но видна будет только вам"], 0),
               de=("Eine Änderung passt nicht zur Ontologie. Was passiert?",
                   ["Sie wird nicht gespeichert, und die App sagt warum", "Sie wird mit einer Fehlermarke gespeichert", "Sie wird gespeichert, und die Ontologie passt sich an", "Sie wird gespeichert, aber nur Sie sehen sie"], 0),
               en=("An edit does not fit the ontology. What happens?",
                   ["It is not saved, and the app says why", "It is saved with an error mark", "It is saved and the ontology adapts to it", "It is saved, but only you see it"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 2
    dict(
        id="graph-move",
        kind=":procedure",
        requires=["graph-why"],
        source="src-readme",
        title={"ru": "Как читать граф: карта, окно узла, поиск",
               "de": "Den Graphen lesen: Karte, Knotenfenster, Suche",
               "en": "Reading the graph: the map, a node's window, search"},
        definition={
            "ru": "Карта показывает узлы и связи; второе нажатие на узел открывает его окно с полями и связями; Ctrl+K находит узел по названию или значению поля.",
            "de": "Die Karte zeigt Knoten und Verbindungen; ein zweiter Klick auf einen Knoten öffnet sein Fenster mit Feldern und Verbindungen; Strg+K findet einen Knoten nach Titel oder Feldwert.",
            "en": "The map shows nodes and links; a second click on a node opens its window with its fields and links; Ctrl+K finds a node by its title or a field's value.",
        },
        explain={
            "ru": P(
                "На карте узел — кружок с названием, связь — стрелка со словом. Карту тянут за пустое место, масштаб — колесом мыши или двумя пальцами, «Показать всё (0)» вписывает граф в экран. Перетащенный узел остаётся там, где вы его отпустили, — но только у вас: это ваш взгляд, не правка графа.",
                "Нажатие выделяет узел, второе нажатие открывает его окно. Наверху название и тип; ниже поля, подписанные словами; ещё ниже связи, собранные по смыслу: «вызывает», «принадлежит», а входящие — своим обратным словом. Нажатие на связанный узел открывает его окно, и так граф читается шаг за шагом, как цепочка фактов. Правый щелчок или долгое нажатие открывают меню узла — о нём в части про виды.",
                "==Ctrl+K — самый короткий путь к узлу.== Палитра ищет по названию и по значению поля и подсказывает, где нашла; она же выполняет команды, например «Справка». В большом графе она ищет по всему графу, а не только по тому, что видно.",
            ),
            "de": P(
                "Auf der Karte ist ein Knoten ein Kreis mit Titel, eine Verbindung ein Pfeil mit einem Wort. Die Karte ziehen Sie an einer leeren Stelle, zoomen mit dem Mausrad oder zwei Fingern, «Alles zeigen (0)» passt den Graphen in den Bildschirm. Ein verschobener Knoten bleibt, wo Sie ihn loslassen — aber nur bei Ihnen: das ist Ihre Sicht, keine Änderung am Graphen.",
                "Ein Klick wählt einen Knoten aus, ein zweiter öffnet sein Fenster. Oben stehen Titel und Typ; darunter die Felder, in Worten beschriftet; darunter die Verbindungen, nach Bedeutung gruppiert: «ruft auf», «gehört zu», die eingehenden mit ihrem Gegenwort. Ein Klick auf einen verbundenen Knoten öffnet dessen Fenster — so liest man den Graphen Schritt für Schritt, wie eine Kette von Fakten. Rechtsklick oder langes Drücken öffnen das Knotenmenü — mehr dazu im Teil über Ansichten.",
                "==Strg+K ist der kürzeste Weg zu einem Knoten.== Die Palette sucht nach Titel und nach Feldwert und zeigt, wo sie fündig wurde; sie führt auch Befehle aus, etwa «Hilfe». In einem großen Graphen sucht sie im ganzen Graphen, nicht nur im Sichtbaren.",
            ),
            "en": P(
                "On the map a node is a circle with a title, a link an arrow with a word. Drag the map by an empty spot, zoom with the mouse wheel or two fingers, and “Fit everything (0)” fits the graph to the screen. A node you drag stays where you drop it — but only for you: it is your view, not an edit of the graph.",
                "A click selects a node, a second click opens its window. At the top are its title and type; below, its fields, labelled in words; below that, its links grouped by meaning: “calls”, “owned by”, and incoming ones by their inverse word. Clicking a linked node opens its window, so you read the graph step by step, like a chain of facts. A right-click or a long press opens the node's menu — more on it in the part about views.",
                "==Ctrl+K is the shortest way to a node.== The palette searches titles and field values and shows where it found the match; it also runs commands, such as “Help”. In a big graph it searches the whole graph, not only what is on screen.",
            ),
        },
        example={
            "ru": "«Платформа — продакшен»: Ctrl+K, «главной книги», Enter — открылось окно «Сервиса главной книги». В нём он «принадлежит» «Команде платежей», а «Платёжный сервис» стоит среди входящих со словом «вызывается из». Нажмите «Команду платежей» — в её окне та же связь читается «владеет».",
            "de": "«Plattform — Produktion»: Strg+K, «Hauptbuch», Enter — das Fenster des «Hauptbuch-Dienst» ist offen. Darin «gehört zu» er dem «Payments-Team», und «Zahlungsdienst» steht unter den eingehenden mit dem Wort «wird aufgerufen von». Klicken Sie «Payments-Team» — in seinem Fenster liest sich dieselbe Verbindung «besitzt».",
            "en": "“Platform — production”: Ctrl+K, “ledger”, Enter — the “Ledger service” window opens. In it the service is “owned by” “Payments team”, and “Payment service” stands among the incoming links with the words “is called by”. Click “Payments team” — in its window the same link reads “owns”.",
        },
        items=[
            sc(ru=("Вы перетащили узел в угол карты. Что увидит коллега?",
                   ["Свою раскладку: место узла запоминается только у вас", "Узел в том же углу", "Сообщение о вашей правке", "Узел пропадёт с его карты"], 0),
               de=("Sie haben einen Knoten in eine Ecke gezogen. Was sieht ein Kollege?",
                   ["Seine eigene Anordnung: der Platz wird nur bei Ihnen gemerkt", "Den Knoten in derselben Ecke", "Eine Meldung über Ihre Änderung", "Der Knoten verschwindet von seiner Karte"], 0),
               en=("You dragged a node into a corner. What does a colleague see?",
                   ["Their own layout: the spot is remembered only for you", "The node in the same corner", "A notice about your edit", "The node vanishes from their map"], 0)),
            sc(ru=("В окне сервиса связь читается «принадлежит» команде. Как её прочтёт окно команды?",
                   ["Как ту же связь, обратным словом «владеет»", "Никак: связь видна только с одной стороны", "Как вторую, отдельную связь", "Как ошибку направления"], 0),
               de=("Im Fenster eines Dienstes liest sich eine Verbindung «gehört zu» einem Team. Wie liest das Fenster des Teams sie?",
                   ["Als dieselbe Verbindung, mit dem Gegenwort «besitzt»", "Gar nicht: sie ist nur von einer Seite sichtbar", "Als zweite, eigene Verbindung", "Als Fehler in der Richtung"], 0),
               en=("In a service's window a link reads “owned by” a team. How does the team's window read it?",
                   ["As the same link, by its inverse word “owns”", "Not at all: a link shows from one side only", "As a second, separate link", "As a wrong direction"], 0)),
            sc(ru=("Как быстрее всего найти узел, которого не видно на экране?",
                   ["Ctrl+K и часть названия или значения поля", "Отдалять карту, пока он не появится", "Спросить автора графа", "Никак: искать можно только видимое"], 0),
               de=("Wie finden Sie am schnellsten einen Knoten, der nicht auf dem Bildschirm ist?",
                   ["Strg+K und ein Teil des Titels oder eines Feldwerts", "Herauszoomen, bis er erscheint", "Den Autor des Graphen fragen", "Gar nicht: gesucht wird nur im Sichtbaren"], 0),
               en=("What is the quickest way to a node that is not on screen?",
                   ["Ctrl+K and part of its title or a field's value", "Zoom out until it shows", "Ask whoever made the graph", "There is none: only what is visible is searched"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 3
    dict(
        id="graph-edit",
        kind=":procedure",
        requires=["graph-move"],
        source="src-readme",
        title={"ru": "Как менять граф: узел, связь, отказ и отмена",
               "de": "Den Graphen ändern: Knoten, Verbindung, Ablehnung und Rückgängig",
               "en": "Changing the graph: a node, a link, a refusal and undo"},
        definition={
            "ru": "«+» добавляет узел выбранного типа с его обязательными полями, «Связь» соединяет два узла допустимой связью; правка, которая не сходится с онтологией, не сохраняется, а Ctrl+Z отменяет вашу последнюю.",
            "de": "«+» fügt einen Knoten des gewählten Typs mit seinen Pflichtfeldern hinzu, «Verknüpfung» verbindet zwei Knoten mit einer erlaubten Verbindung; eine Änderung, die nicht zur Ontologie passt, wird nicht gespeichert, und Strg+Z macht Ihre letzte rückgängig.",
            "en": "“+” adds a node of the chosen type with its required fields, “Link” joins two nodes by an allowed link; an edit that does not fit the ontology is not saved, and Ctrl+Z undoes your last one.",
        },
        explain={
            "ru": P(
                "«+» у карты открывает «Новый узел». Сначала тип — список берётся из онтологии, другого не выбрать. Обязательные поля типа появляются сразу, и без них узел не добавится: форма назовёт, чего не хватает. Остальные поля заполняют потом в окне узла; значение сохраняется, когда вы уходите из поля, а пока вы печатаете, поле проверяет себя само.",
                "Связь: выделите узел, нажмите «Связь» на его краю, потом второй узел. Окно предложит только те связи, которые онтология разрешает между этими типами. Если таких нет, оно так и скажет: «Ни одна связь онтологии не соединяет узлы этих типов.»",
                "==Отказ — это объяснение, а не поломка.== Правка, нарушающая правило, не сохраняется, и баннер говорит словами, какое правило она нарушила. Сохранённую правку отменяет Ctrl+Z или «Отменить» внизу экрана. Отмена ничего не стирает: она дописывает обратную правку, и история остаётся целой; отменяются только ваши правки. Удаление начинается с обратного отсчёта — его можно остановить, пока кольцо не замкнулось.",
            ),
            "de": P(
                "«+» an der Karte öffnet «Neuer Knoten». Zuerst der Typ — die Liste kommt aus der Ontologie, ein anderer ist nicht wählbar. Die Pflichtfelder des Typs erscheinen sofort, und ohne sie wird der Knoten nicht angelegt: das Formular nennt, was fehlt. Die übrigen Felder füllen Sie später im Fenster des Knotens; ein Wert wird gespeichert, wenn Sie das Feld verlassen, und während Sie tippen, prüft sich das Feld selbst.",
                "Eine Verbindung: Wählen Sie einen Knoten, klicken Sie «Verknüpfung» an seinem Rand, dann den zweiten Knoten. Das Fenster bietet nur die Verbindungen an, die die Ontologie zwischen diesen Typen erlaubt. Gibt es keine, sagt es genau das: «Keine Verknüpfung der Ontologie verbindet Knoten dieser Typen.»",
                "==Eine Ablehnung ist eine Erklärung, kein Defekt.== Eine Änderung, die eine Regel verletzt, wird nicht gespeichert, und ein Banner sagt in Worten, welche Regel. Eine gespeicherte Änderung macht Strg+Z rückgängig oder «Rückgängig» unten am Bildschirm. Rückgängig löscht nichts: es schreibt die umgekehrte Änderung dazu, die Geschichte bleibt ganz; rückgängig werden nur Ihre eigenen Änderungen. Löschen beginnt mit einem Countdown — Sie können ihn anhalten, solange der Ring nicht geschlossen ist.",
            ),
            "en": P(
                "“+” by the map opens “New node”. First the type — the list comes from the ontology, nothing else can be picked. The type's required fields appear at once, and without them the node is not added: the form names what is missing. The other fields are filled in later in the node's window; a value is saved when you leave the field, and while you type, the field checks itself.",
                "A link: select a node, click “Link” on its edge, then the second node. The window offers only the links the ontology allows between those types. If there are none, it says just that: “No link of the ontology joins nodes of these types.”",
                "==A refusal is an explanation, not a breakdown.== An edit that breaks a rule is not saved, and a banner says in words which rule. A saved edit is undone by Ctrl+Z or “Undo” at the bottom of the screen. Undo erases nothing: it appends the reverse edit, and the history stays whole; only your own edits are undone. Deleting starts with a countdown — you can stop it until the ring closes.",
            ),
        },
        example={
            "ru": "В дубликате примера у «Скоринга мошенничества» уже есть связь «принадлежит» с «Командой платежей». Вы проводите вторую — к «Команде витрины». Правка не сохраняется: владелец у сервиса один. Чтобы передать сервис, сначала уберите старую связь, затем проведите новую. Передумали — Ctrl+Z.",
            "de": "Im Duplikat des Beispiels hat «Betrugsbewertung» schon die Verbindung «gehört zu» zum «Payments-Team». Sie ziehen eine zweite Verbindung zum «Storefront-Team». Die Änderung wird nicht gespeichert: ein Dienst hat einen Eigentümer. Um ihn zu übergeben, entfernen Sie zuerst die alte Verbindung und ziehen dann die neue. Umentschieden — Strg+Z.",
            "en": "In a duplicate of the example, “Fraud scoring” is already “owned by” “Payments team”. You draw a second link to “Storefront team”. The edit is not saved: a service has one owner. To hand it over, remove the old link first, then draw the new one. Changed your mind — Ctrl+Z.",
        },
        items=[
            sc(ru=("Вы добавляете хранилище и не выбрали «Движок» — обязательное поле. Что будет?",
                   ["Узел не добавится, форма назовёт пустое поле", "Узел добавится с пустым полем", "Поле заполнится само", "Узел добавится как черновик"], 0),
               de=("Sie legen einen Datenspeicher an und wählen keine «Engine» — ein Pflichtfeld. Was passiert?",
                   ["Der Knoten wird nicht angelegt, das Formular nennt das leere Feld", "Er wird mit leerem Feld angelegt", "Das Feld füllt sich selbst", "Er wird als Entwurf angelegt"], 0),
               en=("You add a data store and leave “Engine”, a required field, empty. What happens?",
                   ["The node is not added; the form names the empty field", "It is added with the field empty", "The field fills itself in", "It is added as a draft"], 0)),
            sc(ru=("Вы соединяете две команды, а окно связи пустое. Почему?",
                   ["Онтология не разрешает связей между командами", "Команды нельзя связывать ни с чем", "Сначала надо сохранить граф", "Связь скрыта фильтром"], 0),
               de=("Sie verbinden zwei Teams, und das Verbindungsfenster ist leer. Warum?",
                   ["Die Ontologie erlaubt keine Verbindung zwischen Teams", "Teams lassen sich mit nichts verbinden", "Der Graph muss erst gespeichert werden", "Ein Filter verbirgt die Verbindung"], 0),
               en=("You join two teams and the link window is empty. Why?",
                   ["The ontology allows no link between teams", "Teams cannot be linked to anything", "The graph has to be saved first", "A filter hides the link"], 0)),
            sc(ru=("Что делает отмена (Ctrl+Z)?",
                   ["Дописывает обратную правку; история остаётся целой", "Стирает правку из истории", "Отменяет правки всех коллег за день", "Возвращает граф ко вчерашнему дню"], 0),
               de=("Was macht Rückgängig (Strg+Z)?",
                   ["Es schreibt die umgekehrte Änderung dazu; die Geschichte bleibt ganz", "Es löscht die Änderung aus der Geschichte", "Es macht die Änderungen aller Kollegen des Tages rückgängig", "Es setzt den Graphen auf gestern zurück"], 0),
               en=("What does undo (Ctrl+Z) do?",
                   ["Appends the reverse edit; the history stays whole", "Erases the edit from the history", "Undoes every colleague's edits of the day", "Takes the graph back to yesterday"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 4
    dict(
        id="graph-graphs",
        kind=":procedure",
        requires=["graph-why"],
        source="src-readme",
        title={"ru": "Графы: пример, дубликат, свой граф",
               "de": "Graphen: Beispiel, Duplikat, eigener Graph",
               "en": "Graphs: an example, a duplicate, your own"},
        definition={
            "ru": "Страница «Графы» перечисляет графы команды; пример открывается только для чтения, «Сделать свой граф…» над картой (или «Дублировать…» в меню «⋯» его строки) делает из него ваш граф, «Новый граф» начинает с нуля.",
            "de": "Die Seite «Graphen» listet die Graphen des Teams; ein Beispiel öffnet sich nur zum Lesen, «Eigenen Graphen anlegen…» über der Karte (oder «Duplizieren…» im Menü «⋯» seiner Zeile) macht daraus Ihren Graphen, «Neuer Graph» beginnt bei null.",
            "en": "The “Graphs” page lists the team's graphs; an example opens read-only, “Make my own graph…” above the map (or “Duplicate…” in its row's “⋯” menu) makes your own graph from it, “New graph” starts from nothing.",
        },
        explain={
            "ru": P(
                "«Графы» — список всех графов команды: онтологии и графы данных, у каждого число узлов и дата последней правки. Фишки над списком отбирают «Онтологии», «Данные» или «Примеры». Граф открывается нажатием на название; тот, что открыт, назван в верхней панели.",
                "Пример общий для всех, поэтому менять его нельзя: над картой сказано, что это общий пример, и рядом стоит «Сделать свой граф…». ==Дубликат — обычный новый граф с вашим названием==: его можно править как угодно, а пример остаётся прежним, и коллеги видят его таким же. Пробовать то, о чём говорит этот курс, удобнее всего на дубликате. У онтологии два пути — значки в её строке на «Графах» и меню графа над картой: «Расширить…» делает вашу онтологию поверх этой (её типы приходят как есть, свои вы добавляете рядом), «Скопировать…» — независимую копию, в которой можно менять и её типы.",
                "«Новый граф» спрашивает «Что будете описывать?». «Свою онтологию» — будет два графа: онтология и граф данных на ней. «Только онтология» — словарь без данных, граф по нему можно сделать потом. Готовая онтология из списка — сразу граф данных, остаётся его заполнить. Граф, который больше не нужен, убирают в архив или удаляют навсегда.",
            ),
            "de": P(
                "«Graphen» ist die Liste aller Graphen des Teams: Ontologien und Datengraphen, jeder mit der Zahl seiner Knoten und dem Datum der letzten Änderung. Chips über der Liste filtern «Ontologien», «Daten» oder «Beispiele». Ein Graph öffnet sich per Klick auf den Titel; der geöffnete steht in der oberen Leiste.",
                "Ein Beispiel gehört allen, darum lässt es sich nicht ändern: über der Karte steht, dass es ein gemeinsames Beispiel ist, und daneben «Eigenen Graphen anlegen…». ==Ein Duplikat ist ein gewöhnlicher neuer Graph mit Ihrem Titel==: Sie können ihn beliebig bearbeiten, das Beispiel bleibt, wie es war, und Kollegen sehen es unverändert. Was dieser Kurs zeigt, probieren Sie am besten an einem Duplikat aus. Eine Ontologie bietet zwei Wege — die Symbole in ihrer Zeile unter «Graphen» und das Graph-Menü über der Karte: «Erweitern…» legt Ihre Ontologie auf dieser an (ihre Typen kommen, wie sie sind, Ihre eigenen kommen daneben), «Abspalten…» eine unabhängige Kopie, in der Sie auch ihre Typen ändern können.",
                "«Neuer Graph» fragt «Was möchten Sie beschreiben?». «Ihre eigene Ontologie» — es entstehen zwei Graphen: die Ontologie und ein Datengraph darauf. «Nur die Ontologie» — das Vokabular ohne Daten; einen Graphen danach legen Sie später an. Eine fertige Ontologie aus der Liste — gleich ein Datengraph, der nur noch gefüllt wird. Einen Graphen, den Sie nicht mehr brauchen, legen Sie ins Archiv oder löschen ihn endgültig.",
            ),
            "en": P(
                "“Graphs” lists all of the team's graphs: ontologies and data graphs, each with its number of nodes and the date of its last change. Chips above the list pick “Ontologies”, “Data” or “Examples”. A graph opens when you click its title; the open one is named in the top bar.",
                "An example belongs to everyone, so it cannot be changed: above the map it says it is a shared example, and beside that is “Make my own graph…”. ==A duplicate is an ordinary new graph with your title==: edit it as you like, while the example stays as it was and colleagues see it unchanged. What this course shows is best tried on a duplicate. An ontology offers two ways — the icons in its row on “Graphs” and the graph menu above the map: “Extend…” makes your own ontology on top of it (its types come in as they are, yours go beside them), “Fork…” an independent copy in which you may change its types too.",
                "“New graph” asks “What will you describe?”. “Your own ontology” — you get two graphs: the ontology and a data graph on it. “Ontology only” — the vocabulary without data; a graph on it can come later. A ready ontology from the list — a data graph at once, waiting to be filled. A graph you no longer need goes into the archive or is deleted for good.",
            ),
        },
        example={
            "ru": "«Графы» → «Примеры»: «Онтология платформы» и «Платформа — продакшен». Откройте граф данных и нажмите «Сделать свой граф…», название «Платформа — учебная». Открылся ваш граф: «+» и правки работают, а «Платформа — продакшен» у всех осталась прежней.",
            "de": "«Graphen» → «Beispiele»: «Plattformontologie» und «Plattform — Produktion». Öffnen Sie den Datengraphen und klicken Sie «Eigenen Graphen anlegen…», Titel «Plattform — Übung». Ihr Graph ist offen: «+» und Änderungen funktionieren, und «Plattform — Produktion» bleibt für alle, wie es war.",
            "en": "“Graphs” → “Examples”: “Platform ontology” and “Platform — production”. Open the data graph and click “Make my own graph…”, title “Platform — practice”. Your graph opens: “+” and edits work, and “Platform — production” stays as it was for everyone.",
        },
        items=[
            sc(ru=("Почему пример нельзя менять?",
                   ["Он общий: все должны видеть его одинаковым", "Он повреждён", "Его заблокировал автор", "В нём нет онтологии"], 0),
               de=("Warum lässt sich ein Beispiel nicht ändern?",
                   ["Es gehört allen: alle sollen es gleich sehen", "Es ist beschädigt", "Sein Autor hat es gesperrt", "Es hat keine Ontologie"], 0),
               en=("Why can an example not be changed?",
                   ["It is shared: everyone should see it the same", "It is damaged", "Its author locked it", "It has no ontology"], 0)),
            sc(ru=("Вы продублировали пример и поменяли поле в дубликате. Что увидит коллега в самом примере?",
                   ["Прежнее значение: пример не изменился", "Ваше новое значение", "Пометку о вашей правке", "Пустой граф"], 0),
               de=("Sie haben ein Beispiel dupliziert und im Duplikat ein Feld geändert. Was sieht ein Kollege im Beispiel selbst?",
                   ["Den alten Wert: das Beispiel ist unverändert", "Ihren neuen Wert", "Einen Hinweis auf Ihre Änderung", "Einen leeren Graphen"], 0),
               en=("You duplicated an example and changed a field in the duplicate. What does a colleague see in the example itself?",
                   ["The old value: the example is unchanged", "Your new value", "A note about your edit", "An empty graph"], 0)),
            sc(ru=("Что создаёт «Свою онтологию» в форме нового графа?",
                   ["Два графа: онтологию и граф данных на ней", "Один граф без типов", "Дубликат примера", "Только онтологию"], 0),
               de=("Was legt «Ihre eigene Ontologie» im Formular für einen neuen Graphen an?",
                   ["Zwei Graphen: die Ontologie und einen Datengraphen darauf", "Einen Graphen ohne Typen", "Ein Duplikat eines Beispiels", "Nur die Ontologie"], 0),
               en=("What does “Your own ontology” in the new graph form create?",
                   ["Two graphs: the ontology and a data graph on it", "One graph without types", "A duplicate of an example", "Only the ontology"], 0)),
        ],
    ),
]
