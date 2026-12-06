"""Course 2 «Graphs in Loretile», part B: the assistant, history, other systems.
Content only — build_courses.py turns it into the demo course."""
from build_courses import sc

TOPICS = [
    # 1 ------------------------------------------------------------------------
    dict(
        id="assistant-intake",
        kind=":procedure",
        requires=["map-basics"],
        source="src-readme",
        title={"ru": "Документы в карточки",
               "de": "Dokumente zu Karten",
               "en": "Documents into cards"},
        definition={
            "ru": "Ассистент читает приложенный документ и предлагает узлы, связи и материал карточками. В граф попадает только принятая карточка.",
            "de": "Der Assistent liest ein angehängtes Dokument und schlägt Knoten, Verknüpfungen und Material als Karten vor. In den Graphen kommt nur eine angenommene Karte.",
            "en": "The assistant reads an attached document and proposes nodes, links and material as cards. Only an accepted card reaches the graph.",
        },
        explain={
            "ru": ("Ассистент — чат рядом с картой. Приложите PDF, файл Word, веб-страницу, .md или .txt (или вставьте текст) — он прочитает документ по частям. Найденное приходит КАРТОЧКАМИ: узел, связь, черновик материала. ==Ничего не попадает в граф, пока вы не нажали «Принять» на карточке.== «Отклонить» убирает её. «Принять все темы ({n})» берёт всё разом, но откладывает карточки, похожие на дубликат или на вывод ИИ-модели: их вы решаете сами."
                   "\n\nЧтение идёт в два шага. Сначала ИИ-модель предлагает узлы. Потом пары-кандидаты подбирает сам Loretile, а не ИИ-модель (`fold/edge-candidates`): два узла упомянуты по порядку, один назван в определении другого, соседние шаги одного нумерованного списка, оба в одном предложении. В типизированном графе пара, которую не соединяет ни одна связь модели, отбрасывается. ИИ-модель только оценивает эти пары — свободно рисовать связи по тексту она не может. Карточка связи показывает причину после «Подсказка: »."
                   "\n\nВ типизированном графе карточки следуют модели. Карточка узла показывает поля его типа формой; пока обязательного поля нет, на ней написано «Не хватает обязательных полей: … — заполните, чтобы принять», и кнопки «Принять» нет. Если открыт граф модели, тот же вход читает документ как карточки типов и связей; файл Turtle или .edn Loretile разбирается вообще без модели. Если не открыто ничего, документ ждёт в карточке «что это за документ?»."),
            "de": ("Der Assistent ist der Chat neben der Karte. Hängen Sie ein PDF, eine Word-Datei, eine Webseite, eine .md- oder .txt-Datei an (oder fügen Sie Text ein) — er liest das Dokument in Teilen. Was er findet, kommt als KARTEN zurück: ein Knoten, eine Verknüpfung, ein Materialentwurf. ==Nichts kommt in den Graphen, bevor Sie auf einer Karte «Annehmen» drücken.== «Verwerfen» entfernt sie. «Alle Themen annehmen ({n})» nimmt alles auf einmal, hält aber Karten zurück, die nach Duplikat oder Schlussfolgerung aussehen: die entscheiden Sie selbst."
                   "\n\nDas Lesen hat zwei Schritte. Zuerst schlägt das KI-Modell die Knoten vor. Dann wählt die Engine — nicht das KI-Modell — Kandidatenpaare (`fold/edge-candidates`): zwei Knoten der Reihe nach erwähnt, einer in der Definition des anderen genannt, benachbarte Schritte einer nummerierten Liste, beide im selben Satz. In einem typisierten Graphen fällt ein Paar weg, das keine Beziehung des Modells verbinden kann. Das KI-Modell beurteilt nur diese Paare; frei Kanten über den Text ziehen kann es nicht. Die Verknüpfungskarte nennt den Grund nach «Hinweis: »."
                   "\n\nIn einem typisierten Graphen folgen die Karten dem Modell. Eine Knotenkarte zeigt die Felder ihres Typs als Formular; solange ein Pflichtfeld fehlt, steht dort «Es fehlen Pflichtfelder: … — ausfüllen, um anzunehmen», und «Annehmen» fehlt. Ist ein Modell-Graph offen, liest derselbe Eingang das Dokument als Typ- und Beziehungskarten; eine Turtle-Datei oder eine Loretile-.edn wird ganz ohne KI-Modell gelesen. Ist nichts offen, wartet das Dokument in der Karte «Was ist das für ein Dokument?»."),
            "en": ("The assistant is the chat beside the map. Attach a PDF, a Word file, a web page, a .md or a .txt file (or paste text) and it reads the document part by part. What it finds comes back as CARDS: a node, a link, a draft of material. ==Nothing enters the graph until you press “Accept” on a card.== “Discard” drops one. “Accept all topics ({n})” takes them in one tap, but holds back the cards that look like a duplicate or an inference: those you decide yourself."
                   "\n\nThe reading has two steps. First the AI model proposes the nodes. Then the engine, not the AI model, picks candidate pairs (`fold/edge-candidates`): two nodes mentioned in order, one named in the other's definition, adjacent steps of one numbered list, both in one sentence. In a typed graph a pair that no relation of the model can join is dropped. The AI model only judges these pairs; it cannot draw edges freely over the text. A link card shows the reason after “Hint:”."
                   "\n\nIn a typed graph the cards follow the model. A node card shows its type's fields as a form; while a required field is missing it says “Required fields missing: … — fill them in to accept”, and “Accept” is not there. With a model graph open, the same door reads the document as type and relation cards; a Turtle file or a Loretile .edn is read with no AI model at all. With nothing open, the document waits in a “what is this document?” card."),
        },
        example={
            "ru": ("Открыт граф «Платформа — продакшен». Вы прикладываете runbook команды платежей. Там сказано: «refund-worker пишет возвраты в payments-db».\n\n"
                   "1. ИИ-модель предлагает узел типа «Сервис» — «Обработчик возвратов». На карточке — форма полей «Сервиса» и строка «Не хватает обязательных полей: slug, tier — заполните, чтобы принять». Кнопки «Принять» нет.\n"
                   "2. Вы вписываете slug `refund-worker` и выбираете tier «Критичный». Карточка подходит типу — «Принять» появилась. Нажали: в граф ушла одна запись `change`.\n"
                   "3. Loretile видит, что оба узла названы в одном предложении, и спрашивает ИИ-модель про эту пару. Приходит карточка «Обработчик возвратов —пишет в→ База платежей», внизу «Подсказка: оба названы в одном предложении».\n"
                   "4. Вы принимаете и её. Пару «refund-worker — order-events» Loretile не предложил: в тексте нет сигнала, а ИИ-модель сама связей не придумывает."),
            "de": ("Offen ist der Graph «Plattform — Produktion». Sie hängen das Runbook des Payments-Teams an. Darin steht: „refund-worker schreibt Erstattungen in payments-db“.\n\n"
                   "1. Das KI-Modell schlägt einen Knoten vom Typ «Dienst» vor: «Erstattungs-Worker». Die Karte zeigt das Formular der Dienst-Felder und «Es fehlen Pflichtfelder: slug, tier — ausfüllen, um anzunehmen». «Annehmen» fehlt.\n"
                   "2. Sie tragen slug `refund-worker` ein und wählen bei tier «Kritisch». Jetzt passt die Karte zum Typ — «Annehmen» erscheint. Ein Klick, und eine `change`-Änderung geht in den Graphen.\n"
                   "3. Die Engine sieht beide Knoten im selben Satz und fragt das KI-Modell nach diesem Paar. Es kommt die Karte «Erstattungs-Worker —schreibt in→ Zahlungsdatenbank», darunter «Hinweis: beide im selben Satz genannt».\n"
                   "4. Sie nehmen auch sie an. Das Paar refund-worker — order-events schlägt die Engine nicht vor: im Text gibt es kein Signal, und das KI-Modell erfindet keine Verknüpfungen."),
            "en": ("“Platform — production” is open. You attach the payments team's runbook. It says: “refund-worker writes refunds to payments-db”.\n\n"
                   "1. The AI model proposes a Service node “Refund worker”. The card shows the Service fields as a form and “Required fields missing: slug, tier — fill them in to accept”. There is no “Accept”.\n"
                   "2. You type slug `refund-worker` and pick tier “Critical”. The card now fits its type and “Accept” appears. One tap, and one `change` goes into the graph.\n"
                   "3. The engine sees both nodes in one sentence and asks the AI model about that pair. A card arrives: “Refund worker —writes to→ Payments database”, with “Hint: both named in one sentence”.\n"
                   "4. You accept it too. The engine never offered refund-worker — order-events: the text gives no signal for it, and the AI model does not invent links."),
        },
        items=[
            sc(ru=("Вы приложили 40-страничный документ к графу «Платформа — продакшен». Ассистент выдал 25 карточек узлов и 30 карточек связей. Вы закрыли браузер, не тронув ни одной. Что изменилось в графе?",
                   ["Ничего: в граф пишет только принятая карточка",
                    "Появились 25 узлов со статусом предложения",
                    "Узлы и связи сохранены как черновики графа",
                    "Узлы записаны, связи ждут подтверждения"], 0),
               de=("Sie haben ein 40-seitiges Dokument an «Plattform — Produktion» angehängt. Der Assistent liefert 25 Knotenkarten und 30 Verknüpfungskarten. Sie schließen den Browser, ohne eine anzurühren. Was hat sich im Graphen geändert?",
                   ["Nichts: nur eine angenommene Karte schreibt etwas",
                    "25 Knoten sind als Vorschläge hinzugekommen",
                    "Knoten und Verknüpfungen liegen als Entwürfe im Graphen",
                    "Die Knoten sind geschrieben, die Verknüpfungen warten"], 0),
               en=("You attached a 40-page document to “Platform — production”. The assistant gave 25 node cards and 30 link cards. You close the browser without touching any. What changed in the graph?",
                   ["Nothing: only an accepted card writes to the graph",
                    "25 nodes were added with the status of proposals",
                    "Nodes and links were kept as drafts in the graph",
                    "The nodes were written; the links wait for approval"], 0)),
            sc(ru=("Откуда берутся пары узлов, о связи которых ИИ-модель высказывается при чтении документа?",
                   ["ИИ-модель читает весь текст и перечисляет все связи, какие видит",
                    "Модель перечисляет допустимые пары, и все они записываются",
                    "Loretile подбирает пары по сигналам текста, ИИ-модель их оценивает",
                    "Автор сначала рисует каждую связь на карте сам"], 2),
               de=("Woher kommen die Knotenpaare, über deren Verknüpfung das KI-Modell beim Lesen eines Dokuments urteilt?",
                   ["Das KI-Modell liest den ganzen Text und listet jede Verknüpfung, die es sieht",
                    "Das Modell listet die erlaubten Paare, und alle werden geschrieben",
                    "Die Engine wählt Paare nach Textsignalen, das KI-Modell beurteilt sie",
                    "Die Autorin zeichnet jede Verknüpfung zuerst selbst auf der Karte"], 2),
               en=("Where do the node pairs come from that the AI model judges while reading a document?",
                   ["The AI model reads the whole text and lists every link it sees",
                    "The model lists the allowed pairs, and all of them are written",
                    "The engine picks pairs from text signals; the AI model judges them",
                    "The author first draws each link on the map by hand"], 2)),
            sc(ru=("На карточке узла типа «Сервис» написано «Не хватает обязательных полей: tier — заполните, чтобы принять». Как довести её до графа?",
                   ["Нажать «Принять»: сервер подставит tier по умолчанию",
                    "Заполнить tier в форме карточки — появится «Принять»",
                    "Принять как есть: узел ляжет предложением без tier",
                    "Отклонить и сделать tier необязательным в этой карточке"], 1),
               de=("Auf einer Knotenkarte vom Typ «Dienst» steht «Es fehlen Pflichtfelder: tier — ausfüllen, um anzunehmen». Wie kommt sie in den Graphen?",
                   ["«Annehmen» drücken: der Server setzt tier auf einen Standardwert",
                    "tier im Formular der Karte ausfüllen — dann erscheint «Annehmen»",
                    "So annehmen: der Knoten wird ohne tier als Vorschlag gespeichert",
                    "Verwerfen und tier in dieser Karte optional machen"], 1),
               en=("A Service node card says “Required fields missing: tier — fill them in to accept”. How does it get into the graph?",
                   ["Press “Accept”: the server fills tier with a default",
                    "Fill tier in the card's form; then “Accept” appears",
                    "Accept it as is: the node is kept as a proposal without tier",
                    "Discard it and make tier optional on this card"], 1)),
        ],
    ),

    # 2 ------------------------------------------------------------------------
    dict(
        id="assistant-commands",
        kind=":fact",
        requires=["assistant-intake"],
        source="src-readme",
        title={"ru": "Команды и @-упоминания",
               "de": "Befehle und @-Erwähnungen",
               "en": "Commands and @mentions"},
        definition={
            "ru": "Сообщение, начинающееся с «/», — команда: она выполняется в браузере, без ИИ-модели и без токенов. «@» дописывает название узла графа.",
            "de": "Eine Nachricht, die mit «/» beginnt, ist ein Befehl: er läuft im Browser, ohne KI-Modell und ohne Tokens. «@» vervollständigt den Titel eines Knotens.",
            "en": "A message that starts with “/” is a command: it runs in the browser, with no AI model and no tokens. “@” completes the title of a node.",
        },
        explain={
            "ru": ("Наберите «/» в начале сообщения — появится список команд, которые применимы сейчас. ==Команда выполняется здесь же: ИИ-модель не вызывается, токены не тратятся==, поэтому `/budget` работает и при исчерпанном лимите."
                   "\n\n`/new` — новый разговор (этот останется среди прошлых); `/sessions` — прошлые разговоры; `/stop` — остановить чтение документа (есть, только пока читается документ из нескольких частей); `/attach` — приложить файл; `/find <слова>` — вид на карте: что нашлось; `/views` — сохранённые виды графа; `/view <название>` — открыть вид; `/save <название>` — сохранить вид, который на карте (только пока вид включён); `/home` — вся карта; `/back` — шаг назад по виду; `/graph <название>` — открыть граф; `/graphs` — страница графов; `/interview` — построить модель в разговоре (только там, где предложен этот вход); `/budget` — расход токенов за сегодня; `/help` — команды."
                   "\n\nНазвание ищется точно (регистр не важен), иначе — единственное, которое его содержит. Неизвестная команда отвечает «Нет команды /x. Введите /, чтобы увидеть команды.», неприменимая — «Команда /x сейчас ни к чему не применима.»"
                   "\n\n«@» в начале или после пробела ищет узлы графа на сервере (до 8, с типом). Текст остаётся как набран, а ИИ-модель получает ещё и точный id каждого упомянутого узла — если «@Название» по-прежнему в тексте. ↑↓ — выбор, Tab — дописать, Esc — закрыть список."),
            "de": ("Tippen Sie «/» am Anfang einer Nachricht — es erscheint die Liste der Befehle, die gerade passen. ==Ein Befehl läuft hier: kein Aufruf des KI-Modells, keine Tokens==, darum geht `/budget` auch bei erschöpftem Limit."
                   "\n\n`/new` — neues Gespräch (dieses bleibt bei den früheren); `/sessions` — frühere Gespräche; `/stop` — Lesen des Dokuments anhalten (nur solange ein mehrteiliges Dokument gelesen wird); `/attach` — Datei anhängen; `/find <Wörter>` — Ansicht auf der Karte mit den Treffern; `/views` — gespeicherte Ansichten des Graphen; `/view <Titel>` — Ansicht öffnen; `/save <Titel>` — die Ansicht auf der Karte speichern (nur bei aktiver Ansicht); `/home` — die ganze Karte; `/back` — ein Schritt zurück in der Ansicht; `/graph <Titel>` — Graph öffnen; `/graphs` — Seite der Graphen; `/interview` — das Modell im Gespräch aufbauen (nur wo dieser Eingang angeboten wird); `/budget` — heutiger Token-Verbrauch; `/help` — die Befehle."
                   "\n\nEin Titel wird genau gesucht (Groß-/Kleinschreibung egal), sonst der einzige, der ihn enthält. Ein unbekannter Befehl antwortet «Keinen Befehl /x. Geben Sie / ein, um die Befehle zu sehen.», ein unpassender «Der Befehl /x passt gerade auf nichts.»"
                   "\n\n«@» am Anfang oder nach einem Leerzeichen sucht Knoten des Graphen auf dem Server (bis zu 8, mit Typ). Der Text bleibt wie getippt; das KI-Modell bekommt zusätzlich die genaue id jedes erwähnten Knotens — solange «@Titel» noch im Text steht. ↑↓ wählen, Tab vervollständigt, Esc schließt die Liste."),
            "en": ("Type “/” at the start of a message and a list of the commands that apply right now appears. ==A command runs here: no AI model call, no tokens==, so `/budget` works even when the budget is spent."
                   "\n\n`/new` — a new conversation (this one stays among past ones); `/sessions` — past conversations; `/stop` — stop reading the document (only while a document of several parts is read); `/attach` — attach a file; `/find <words>` — a view on the map of what matches; `/views` — the graph's saved views; `/view <title>` — open one; `/save <title>` — save the view on the map (only while a view is on); `/home` — the whole map; `/back` — one step back in the view; `/graph <title>` — open a graph; `/graphs` — the Graphs page; `/interview` — build the model by talking (only where that door is offered); `/budget` — tokens used today; `/help` — the commands."
                   "\n\nA title is matched exactly (any case), else the only one that holds it. An unknown command answers “No command /x. Type / to see the commands.”; one that does not apply, “The command /x has nothing to act on right now.”"
                   "\n\n“@” at the start or after a space searches the graph's nodes on the server (up to 8, with their type). The text stays as typed; the AI model also gets the exact id of each node mentioned — as long as “@Title” is still in the text. ↑↓ move, Tab completes, Esc closes the list."),
        },
        example={
            "ru": ("В графе «Платформа — продакшен»:\n\n"
                   "1. `/find оформлен` — на карте вид с найденным, в чате «На карте — что нашлось по «оформлен»: …» и число. Модель не вызывалась.\n"
                   "2. `/save Путь оформления заказа` — вид сохранён. Без включённого вида та же команда ответила бы «Команда /save сейчас ни к чему не применима.»\n"
                   "3. `/budget` — «Сегодня израсходовано 18240 из 400000 токенов, осталось 381760.»\n"
                   "4. «Кого вызывает @API оформления заказа?» — вы выбрали узел из списка. В чате текст как есть, а ИИ-модель после вопроса видит строку `checkout-api — API оформления заказа` и ищет связи именно этого узла, не угадывая по названию."),
            "de": ("In «Plattform — Produktion»:\n\n"
                   "1. `/find checkout` — die Karte zeigt eine Ansicht mit den Treffern, im Chat «Auf der Karte — was zu „checkout“ gefunden wurde: …» mit der Zahl. Kein Aufruf des KI-Modells.\n"
                   "2. `/save Checkout-Pfad` — die Ansicht ist gespeichert. Ohne aktive Ansicht hätte derselbe Befehl «Der Befehl /save passt gerade auf nichts.» geantwortet.\n"
                   "3. `/budget` — «Heute verbraucht: 18240 von 400000 Tokens, übrig 381760.»\n"
                   "4. „Wen ruft @Checkout-API auf?“ — Sie haben den Knoten aus der Liste gewählt. Im Chat steht der Text wie getippt; das KI-Modell sieht nach der Frage die Zeile `checkout-api — Checkout-API` und sucht die Verknüpfungen genau dieses Knotens, ohne am Titel zu raten."),
            "en": ("In “Platform — production”:\n\n"
                   "1. `/find checkout` — the map shows a view of the matches; the chat says “On the map — what matches «checkout»: …” with the count. No AI model call.\n"
                   "2. `/save Checkout path` — the view is saved. With no view on, the same command would answer “The command /save has nothing to act on right now.”\n"
                   "3. `/budget` — “Used today: 18240 of 400000 tokens, 381760 left.”\n"
                   "4. “What does @Checkout API call?” — you picked the node from the list. The chat shows your text as typed; the AI model also sees the line `checkout-api — Checkout API` and looks up that very node instead of guessing from a title."),
        },
        items=[
            sc(ru=("Дневной лимит токенов исчерпан. Вы набираете `/find order`. Что произойдёт?",
                   ["Команда откажет, как любой вызов ИИ-модели",
                    "Выполнится: без ИИ-модели и без токенов",
                    "Команда выполнится, но спишет минимум токенов",
                    "Чат предложит сначала поднять лимит в Настройках"], 1),
               de=("Das Token-Tageslimit ist erschöpft. Sie tippen `/find order`. Was passiert?",
                   ["Der Befehl wird abgelehnt wie jeder Modellaufruf",
                    "Er läuft: ohne KI-Modell, ohne Tokens",
                    "Der Befehl läuft, bucht aber ein Minimum an Tokens ab",
                    "Der Chat bittet zuerst, das Limit in den Einstellungen zu erhöhen"], 1),
               en=("Today's token budget is spent. You type `/find order`. What happens?",
                   ["The command is refused like any AI model call",
                    "It runs: a command calls no AI model and spends no tokens",
                    "It runs, but charges a minimum number of tokens",
                    "The chat asks you to raise the budget in Settings first"], 1)),
            sc(ru=("Карта показывает весь граф, вид не включён. Вы отправляете `/save Релизы`. Что ответит чат?",
                   ["Сохранит вид «Релизы» со всем графом, каким он есть сейчас",
                    "Сохранит пустой вид и предложит его наполнить",
                    "Попросит модель сначала построить вид",
                    "«Команда /save сейчас ни к чему не применима.»"], 3),
               de=("Die Karte zeigt den ganzen Graphen, keine Ansicht ist aktiv. Sie senden `/save Releases`. Was antwortet der Chat?",
                   ["Er speichert die Ansicht «Releases» mit dem ganzen Graphen",
                    "Er speichert eine leere Ansicht und schlägt vor, sie zu füllen",
                    "Er bittet das Modell, zuerst eine Ansicht zu bauen",
                    "«Der Befehl /save passt gerade auf nichts.»"], 3),
               en=("The map shows the whole graph; no view is on. You send `/save Releases`. What does the chat answer?",
                   ["It saves a view “Releases” holding the whole graph as it is now",
                    "It saves an empty view and suggests filling it",
                    "It asks the model to build a view first",
                    "“The command /save has nothing to act on right now.”"], 3)),
            sc(ru=("Вы написали «Что читает @База заказов?», выбрав узел из списка, потом стёрли «@База заказов» и вписали «хранилище заказов». Что получит ИИ-модель?",
                   ["Текст и id orders-db: выбранный узел запомнен",
                    "Только текст: «@Название» стёрто, id не уходит",
                    "Ошибку: упоминание нельзя редактировать",
                    "id ближайшего по смыслу узла из поиска"], 1),
               de=("Sie schreiben „Was liest @Bestelldatenbank?“ und wählen den Knoten aus der Liste, löschen dann „@Bestelldatenbank“ und schreiben „den Speicher der Bestellungen“. Was bekommt das KI-Modell?",
                   ["Den Text und die id orders-db: der gewählte Knoten bleibt gemerkt",
                    "Nur den Text: «@Titel» ist gelöscht, also keine id",
                    "Einen Fehler: eine Erwähnung lässt sich nicht bearbeiten",
                    "Die id des inhaltlich nächsten Knotens aus der Suche"], 1),
               en=("You write “What reads @Orders database?”, picking the node from the list, then delete “@Orders database” and type “the orders store”. What does the AI model get?",
                   ["The text and the id orders-db: the picked node is remembered",
                    "Only the text: its “@Title” is gone, so no id is sent",
                    "An error: a mention cannot be edited",
                    "The id of the node closest in meaning, from search"], 1)),
        ],
    ),

    # 3 ------------------------------------------------------------------------
    dict(
        id="assistant-tools",
        kind=":definition",
        requires=["assistant-commands"],
        source="src-install",
        title={"ru": "Как ассистент смотрит в граф",
               "de": "Wie der Assistent im Graphen nachsieht",
               "en": "How the assistant looks things up"},
        definition={
            "ru": "Ассистент отвечает не по памяти: он вызывает инструменты чтения на сервере — те же, что даёт MCP, — над всем графом, до 30 кругов, в пределах дневного лимита токенов.",
            "de": "Der Assistent antwortet nicht aus dem Gedächtnis: er ruft Lesewerkzeuge auf dem Server auf — dieselben wie MCP —, über den ganzen Graphen, bis zu 30 Runden, im Rahmen des Token-Tageslimits.",
            "en": "The assistant does not answer from memory: it calls read tools on the server — the ones MCP offers — over the whole graph, for up to 30 rounds, within the daily token budget.",
        },
        explain={
            "ru": ("Чтения графа выполняет сервер. Ассистент получает тот же список инструментов, что MCP (`graph_tools/tools`), и вызывает их через `POST /api/graph/tools` — над всем графом; большой граф сервер читает частями из SQLite. Это `describe-ontology`, `list-nodes`, `search-nodes`, `open-node`, `list-edges`, `find-cycles`, `check-model`, `check-cqs`, `validate-json`, `get-schema`. Рядом — инструменты браузера: что на карте, виды (`view-*`), недавние графы, наборы изменений."
                   "\n\n==Инструменты сервера только читают — что бы ни стояло в `[:mcp :writes]`.== Инструмент записи этот вход не запускает (404). Всё, что меняет граф, приходит карточкой или действием, которое вы подтверждаете."
                   "\n\nВызовы — родные вызовы инструментов провайдера (`[:llm :native-tools]`, по умолчанию true). Если ИИ-модель их не умеет, оператор ставит false, и ИИ-модель пишет в ответе `{\"tools\": [{\"name\": …, \"args\": …}]}` — инструменты те же. За круг — до 4 вызовов, кругов — до 30. На последнем ИИ-модели говорят, что он последний; если ей мало, чат пишет: «Ассистент хотел смотреть дальше, но 30 кругов поиска — предел; ответ собран из того, что найдено.» Каждый вызов виден в чате строкой «запрос: …»."
                   "\n\nКаждый круг — вызов ИИ-модели, и весь разговор отправляется снова. Поэтому цену ограничивает дневной лимит токенов (раздел «Лимит токенов в день» в Настройках, по умолчанию 400000)."),
            "de": ("Die Lesezugriffe auf den Graphen führt der Server aus. Der Assistent bekommt dieselbe Werkzeugliste wie MCP (`graph_tools/tools`) und ruft sie über `POST /api/graph/tools` auf — über den ganzen Graphen; einen großen liest der Server in Teilen aus SQLite. Das sind `describe-ontology`, `list-nodes`, `search-nodes`, `open-node`, `list-edges`, `find-cycles`, `check-model`, `check-cqs`, `validate-json`, `get-schema`. Dazu kommen Werkzeuge des Browsers: was auf der Karte ist, Ansichten (`view-*`), die zuletzt geöffneten Graphen, Änderungssätze."
                   "\n\n==Die Werkzeuge des Servers lesen nur — egal, was in `[:mcp :writes]` steht.== Ein Schreibwerkzeug führt dieser Eingang nicht aus (404). Was den Graphen ändert, kommt als Karte oder als Aktion, die Sie bestätigen."
                   "\n\nDie Aufrufe sind die nativen Werkzeugaufrufe des Anbieters (`[:llm :native-tools]`, Standard true). Kann ein KI-Modell das nicht, setzt der Betreiber false, und das KI-Modell schreibt in seine Antwort `{\"tools\": [{\"name\": …, \"args\": …}]}` — mit denselben Werkzeugen. Pro Runde bis zu 4 Aufrufe, bis zu 30 Runden. In der letzten wird dem KI-Modell gesagt, dass es die letzte ist; reicht das nicht, schreibt der Chat: «Der Assistent wollte weiter suchen, aber 30 Suchrunden sind die Grenze; die Antwort beruht auf dem Gefundenen.» Jeder Aufruf steht im Chat als Zeile «Abfrage: …»."
                   "\n\nJede Runde ist ein Aufruf des KI-Modells, und das bisherige Gespräch wird erneut gesendet. Die Kosten begrenzt daher das Token-Tageslimit (Abschnitt «Token-Limit pro Tag» in den Einstellungen, Standard 400000)."),
            "en": ("The graph reads run on the server. The assistant gets the same tool list MCP offers (`graph_tools/tools`) and calls them through `POST /api/graph/tools`, over the whole graph; a big graph is read in parts from SQLite. They are `describe-ontology`, `list-nodes`, `search-nodes`, `open-node`, `list-edges`, `find-cycles`, `check-model`, `check-cqs`, `validate-json`, `get-schema`. Beside them sit the browser's own tools: what is on the map, views (`view-*`), the recent graphs, changesets."
                   "\n\n==The server's tools only read, whatever `[:mcp :writes]` says.== That door does not run a write tool (404). Whatever changes the graph comes as a card or an action you confirm."
                   "\n\nCalls are the provider's native tool calls (`[:llm :native-tools]`, true by default). For an AI model without them the operator sets false, and the AI model writes `{\"tools\": [{\"name\": …, \"args\": …}]}` in its reply — the same tools. Up to 4 calls a round, up to 30 rounds. On the last one the AI model is told it is the last; if it still wants more, the chat says “The assistant wanted to keep looking, but 30 rounds of lookups is the limit; the answer uses what was found.” Each call shows in the chat as a “looked up: …” line."
                   "\n\nEach round is an AI model call, and the conversation so far is sent again. So the daily token budget bounds the cost (the “Tokens per day” section of Settings, 400000 by default)."),
        },
        example={
            "ru": ("Вопрос в графе «Платформа — продакшен»: «Есть ли петля вызовов между сервисами?»\n\n"
                   "1. Круг 1: ИИ-модель вызывает `describe-ontology` — узнаёт, что у связи «вызывает» id `calls`.\n"
                   "2. Круг 2: `find-cycles` с `relation: \"calls\"`. Сервер считает по всему графу и отвечает: один цикл, order-service и payment-service. Ответ детерминирован — тот же граф, тот же ответ.\n"
                   "3. Круг 3: инструментов больше не нужно, ИИ-модель отвечает: payment-service вызывает order-service, а order-service — payment-service.\n\n"
                   "В чате две строки «запрос: …» и ответ. Три вызова ИИ-модели, все — внутри дневного лимита. Ничего не записано."),
            "de": ("Frage in «Plattform — Produktion»: „Gibt es eine Aufrufschleife zwischen den Diensten?“\n\n"
                   "1. Runde 1: das KI-Modell ruft `describe-ontology` auf und erfährt, dass die Beziehung «ruft auf» die id `calls` hat.\n"
                   "2. Runde 2: `find-cycles` mit `relation: \"calls\"`. Der Server rechnet über den ganzen Graphen: ein Zyklus, order-service und payment-service. Die Antwort ist deterministisch — gleicher Graph, gleiche Antwort.\n"
                   "3. Runde 3: kein Werkzeug mehr nötig, das KI-Modell antwortet: payment-service ruft order-service auf und order-service wiederum payment-service.\n\n"
                   "Im Chat stehen zwei Zeilen «Abfrage: …» und die Antwort. Drei Modellaufrufe, alle im Tageslimit. Nichts wurde geschrieben."),
            "en": ("A question in “Platform — production”: “Is there a loop of calls between services?”\n\n"
                   "1. Round 1: the AI model calls `describe-ontology` and learns the call relation is `calls`.\n"
                   "2. Round 2: `find-cycles` with `relation: \"calls\"`. The server works over the whole graph: one cycle, order-service and payment-service. The answer is deterministic — the same graph, the same answer.\n"
                   "3. Round 3: no more tools needed; the AI model answers that payment-service calls order-service and order-service calls payment-service.\n\n"
                   "The chat shows two “looked up: …” lines and the answer. Three AI model calls, all inside the daily budget. Nothing was written."),
        },
        items=[
            sc(ru=("Оператор включил `[:mcp :writes] true`. Может ли теперь ассистент в приложении сам вызвать `change`?",
                   ["Да: флаг включает запись для всех клиентов сервера",
                    "Только в графах моделей",
                    "Нет: его серверные инструменты только читают",
                    "Да, но только после 30 кругов чтения"], 2),
               de=("Der Betreiber hat `[:mcp :writes] true` gesetzt. Kann der Assistent in der App jetzt selbst `change` aufrufen?",
                   ["Ja: der Schalter erlaubt allen Clients des Servers das Schreiben",
                    "Nur in Modell-Graphen",
                    "Nein: seine Server-Werkzeuge lesen nur",
                    "Ja, aber erst nach 30 Leserunden"], 2),
               en=("The operator set `[:mcp :writes] true`. Can the in-app assistant now call `change` on its own?",
                   ["Yes: the flag turns writes on for every client of the server",
                    "Only in model graphs",
                    "No: its server tools only read; changes come as cards",
                    "Yes, but only after 30 rounds of reads"], 2)),
            sc(ru=("ИИ-модель провайдера не умеет родные вызовы инструментов, оператор поставил `[:llm :native-tools] false`. Что с поиском по графу?",
                   ["ИИ-модель пишет вызовы JSON-ом в тексте своего ответа",
                    "Ассистент отвечает по памяти, совсем ничего не смотрит",
                    "Остаются только инструменты браузера",
                    "Инструменты запускаются сами, без участия модели"], 0),
               de=("Das KI-Modell des Anbieters kann keine nativen Werkzeugaufrufe, der Betreiber setzt `[:llm :native-tools] false`. Was wird aus der Suche im Graphen?",
                   ["Das KI-Modell schreibt seine Aufrufe als JSON in die Antwort",
                    "Der Assistent antwortet ohne Werkzeuge, aus dem Gedächtnis",
                    "Es bleiben nur die Werkzeuge des Browsers",
                    "Die Werkzeuge laufen von selbst, ohne das Modell"], 0),
               en=("The provider's AI model has no native tool calls; the operator sets `[:llm :native-tools] false`. What happens to graph lookups?",
                   ["The AI model writes its calls as JSON in its reply text",
                    "The assistant answers from memory, with no lookups at all",
                    "Only the browser's tools remain",
                    "The tools run on their own, without the model"], 0)),
            sc(ru=("Почему вопрос, на который ушло 12 кругов поиска, съедает больше дневного лимита, чем вопрос на 2 круга?",
                   ["Сервер списывает с лимита каждый вызов инструмента",
                    "Лимит считает число вызванных инструментов",
                    "Не съедает: инструменты чтения бесплатны",
                    "Каждый круг — вызов ИИ-модели, разговор уходит заново"], 3),
               de=("Warum verbraucht eine Frage mit 12 Suchrunden mehr vom Tageslimit als eine mit 2?",
                   ["Der Server bucht jeden Werkzeugaufruf vom Limit ab",
                    "Das Limit zählt die aufgerufenen Werkzeuge",
                    "Tut sie nicht: Lesewerkzeuge sind kostenlos",
                    "Jede Runde ist ein eigener Modellaufruf"], 3),
               en=("Why does a question that took 12 rounds of lookups use more of the daily budget than one that took 2?",
                   ["The server bills each tool call it runs against the budget",
                    "The budget counts the tools that were called",
                    "It does not: read tools are free",
                    "Every round is an AI model call that resends the conversation"], 3)),
        ],
    ),

    # 4 ------------------------------------------------------------------------
    dict(
        id="views-by-talking",
        kind=":procedure",
        requires=["views-save", "assistant-tools"],
        source="src-install",
        title={"ru": "Виды в разговоре",
               "de": "Ansichten im Gespräch",
               "en": "Views by talking"},
        definition={
            "ru": "Ассистент строит, обходит и сохраняет виды карты своими инструментами `view-*`. Построенный вид — черновик; сохраняет он только по вашей просьбе.",
            "de": "Der Assistent baut, durchläuft und speichert Ansichten der Karte mit seinen `view-*`-Werkzeugen. Eine gebaute Ansicht ist ein Entwurf; gespeichert wird nur auf Ihre Bitte.",
            "en": "The assistant builds, walks and saves map views with its `view-*` tools. A view it builds is a draft; it saves one only when you ask.",
        },
        explain={
            "ru": ("Скажите ассистенту, что показать, — он пройдёт шаги вида сам: `view-show` (только эти узлы), `view-expand` (узел и соседи: связь, направление, глубина 1–3), `view-path` (кратчайшие цепочки между двумя узлами), `view-select` (узлы типа по полям), `view-find` (по словам и смыслу), `view-cycles`, `view-galaxy`, `view-hide`, `view-back`, `view-home`, `view-current` (что сейчас на карте). Узел можно назвать по имени: его ищет сервер, а если подходят несколько, ИИ-модель переспрашивает, а не угадывает."
                   "\n\nЭти шаги меняют только то, что показывает карта, — граф они не трогают, поэтому выполняются сразу, как чтения. ==Вид, который построил ассистент, — черновик: сохраняет его `view-save` только тогда, когда вы сами попросили.== `pinned: true` закрепляет вид для всех. `view-list`, `view-open`, `view-rename`, `view-pin` работают с сохранёнными видами; `view-delete` — действие: вид удаляется, только когда вы нажмёте карточку."
                   "\n\nВид, сохранённый через ассистента, помнит просьбы, из которых он построен. В выпадающем списке «Виды» на карте у такого вида есть значок «Спросить снова»: карта возвращается ко всему графу, открывается ассистент, и просьба отправляется заново. ИИ-модель строит вид на граф, каким он стал, — снова черновиком. Открыть вид — другое: его сохранённые шаги повторяются как есть."),
            "de": ("Sagen Sie dem Assistenten, was er zeigen soll — er geht die Schritte der Ansicht selbst: `view-show` (nur diese Knoten), `view-expand` (ein Knoten und seine Nachbarn: Beziehung, Richtung, Tiefe 1–3), `view-path` (kürzeste Ketten zwischen zwei Knoten), `view-select` (Knoten eines Typs nach Feldern), `view-find` (nach Wörtern und Bedeutung), `view-cycles`, `view-galaxy`, `view-hide`, `view-back`, `view-home`, `view-current` (was gerade auf der Karte ist). Einen Knoten dürfen Sie beim Namen nennen: der Server sucht ihn, und passen mehrere, fragt das KI-Modell nach, statt zu raten."
                   "\n\nDiese Schritte ändern nur, was die Karte zeigt — den Graphen berühren sie nicht, darum laufen sie sofort, wie Lesezugriffe. ==Eine Ansicht, die der Assistent baut, ist ein Entwurf: `view-save` speichert sie nur, wenn Sie selbst darum bitten.== `pinned: true` heftet sie für alle an. `view-list`, `view-open`, `view-rename`, `view-pin` arbeiten mit gespeicherten Ansichten; `view-delete` ist eine Aktion: gelöscht wird erst, wenn Sie die Karte antippen."
                   "\n\nEine über den Assistenten gespeicherte Ansicht behält die Bitten, aus denen sie entstand. In der Ausklappliste «Ansichten» auf der Karte hat sie das Symbol «Erneut fragen»: die Karte kehrt zum ganzen Graphen zurück, der Assistent öffnet sich, und die Bitte geht noch einmal hinaus. Das KI-Modell baut die Ansicht auf dem Graphen, wie er jetzt ist — wieder als Entwurf. Eine Ansicht öffnen ist etwas anderes: dann laufen ihre gespeicherten Schritte unverändert erneut."),
            "en": ("Tell the assistant what to show and it walks the view's steps itself: `view-show` (only these nodes), `view-expand` (a node and its neighbours: relation, direction, depth 1–3), `view-path` (the shortest chains between two nodes), `view-select` (a type's nodes by their fields), `view-find` (by words and meaning), `view-cycles`, `view-galaxy`, `view-hide`, `view-back`, `view-home`, `view-current` (what the map shows now). You may name a node by its title: the server finds it, and when several fit the AI model asks you instead of guessing."
                   "\n\nThese steps change only what the map shows, never the graph, so they run at once, like reads. ==A view the assistant builds is a draft: `view-save` stores it only when you ask for it.== `pinned: true` pins it for everyone. `view-list`, `view-open`, `view-rename` and `view-pin` work on saved views; `view-delete` is an action: the view goes only when you tap its card."
                   "\n\nA view saved through the assistant keeps the requests that built it. In the map's “Views” drop-down such a view has an “Ask again” icon: the map goes back to the whole graph, the assistant opens and the request is sent again. The AI model builds the view on the graph as it is now — as a draft again. Opening a view is different: its saved steps are replayed as they are."),
        },
        example={
            "ru": ("1. «Покажи checkout-api и всё, что он вызывает, на два шага.» → `view-expand` с `node: checkout-api`, `relation: calls`, `direction: out`, `depth: 2`. На карте — черновик вида.\n"
                   "2. «Убери notification-service.» → `view-hide`. Черновик сужается; `view-back` вернул бы шаг.\n"
                   "3. «Сохрани как «Дерево вызовов checkout» для команды.» → `view-save` с `pinned: true`. Вид сохранён и помнит обе просьбы.\n"
                   "4. Через месяц checkout-api начал вызывать новый сервис. Коллега открывает «Виды» и жмёт «Спросить снова» у этого вида: обе просьбы уходят ассистенту, он строит вид заново — новый сервис на карте. Обычное открытие повторило бы сохранённые шаги, тоже на текущем графе."),
            "de": ("1. „Zeig checkout-api und alles, was es aufruft, zwei Schritte tief.“ → `view-expand` mit `node: checkout-api`, `relation: calls`, `direction: out`, `depth: 2`. Auf der Karte: ein Entwurf.\n"
                   "2. „Nimm notification-service raus.“ → `view-hide`. Der Entwurf wird enger; `view-back` holte den Schritt zurück.\n"
                   "3. „Speichere das als «Checkout-Aufrufbaum» für das Team.“ → `view-save` mit `pinned: true`. Die Ansicht ist gespeichert und kennt beide Bitten.\n"
                   "4. Einen Monat später ruft checkout-api einen neuen Dienst auf. Eine Kollegin öffnet «Ansichten» und drückt bei dieser Ansicht «Erneut fragen»: beide Bitten gehen an den Assistenten, er baut die Ansicht neu — der neue Dienst ist auf der Karte. Einfaches Öffnen hätte die gespeicherten Schritte wiederholt, ebenfalls auf dem aktuellen Graphen."),
            "en": ("1. “Show checkout-api and everything it calls, two steps deep.” → `view-expand` with `node: checkout-api`, `relation: calls`, `direction: out`, `depth: 2`. The map shows a draft.\n"
                   "2. “Take notification-service out.” → `view-hide`. The draft narrows; `view-back` would undo the step.\n"
                   "3. “Save it as “Checkout call tree” for the team.” → `view-save` with `pinned: true`. The view is saved and keeps both requests.\n"
                   "4. A month later checkout-api calls a new service. A teammate opens “Views” and presses “Ask again” on this view: both requests go to the assistant, which builds the view anew — the new service is on the map. Plain opening would have replayed the saved steps, also on the current graph."),
        },
        items=[
            sc(ru=("Вы попросили: «Покажи путь от edge-gateway до ledger-service». Карта изменилась. Что сохранено?",
                   ["Ничего: это черновик, пока вы не попросите сохранить",
                    "Личный вид, автоматически сохранённый для вас",
                    "Новое событие `change`, записанное в журнал графа",
                    "Вид, закреплённый для всей команды"], 0),
               de=("Sie bitten: „Zeig den Pfad von edge-gateway zu ledger-service.“ Die Karte ändert sich. Was ist gespeichert?",
                   ["Nichts: ein Entwurf, bis Sie ums Speichern bitten",
                    "Eine persönliche Ansicht, automatisch für Sie gespeichert",
                    "Eine neue `change`-Änderung in der Historie des Graphen",
                    "Eine für das ganze Team angeheftete Ansicht"], 0),
               en=("You ask: “Show the path from edge-gateway to ledger-service.” The map changes. What was stored?",
                   ["Nothing: it is a draft until you ask to save it",
                    "A personal view, saved automatically for you",
                    "A new `change` event recorded in the graph's log",
                    "A view pinned for the whole team"], 0)),
            sc(ru=("Чем «Спросить снова» отличается от открытия сохранённого вида?",
                   ["Ничем: обе кнопки повторяют сохранённые шаги",
                    "Открытие показывает граф на дату сохранения, «Спросить снова» — сейчас",
                    "«Спросить снова» шлёт просьбу заново — шаги могут выйти другими",
                    "«Спросить снова» восстанавливает граф, каким он был при сохранении"], 2),
               de=("Worin unterscheidet sich «Erneut fragen» vom Öffnen einer gespeicherten Ansicht?",
                   ["Gar nicht: beide wiederholen die gespeicherten Schritte",
                    "Öffnen zeigt den Graphen zum Speicherzeitpunkt, «Erneut fragen» den heutigen",
                    "«Erneut fragen» sendet die Bitte neu — die Schritte können anders werden",
                    "«Erneut fragen» stellt den Graphen genau so wieder her, wie er beim Speichern war"], 2),
               en=("How does “Ask again” differ from opening a saved view?",
                   ["It does not: both replay the saved steps",
                    "Opening shows the graph as of the save; “Ask again” shows it now",
                    "“Ask again” re-sends the request; the assistant may build other steps",
                    "“Ask again” restores the graph exactly as it was when the view was saved"], 2)),
            sc(ru=("Вы пишете: «Удали старый вид «Checkout v1»». Что делает ассистент?",
                   ["Удаляет вид сразу: это не меняет граф",
                    "Предлагает карточку; удалит, когда вы её нажмёте",
                    "Отказывает: виды удаляются только из списка «Виды»",
                    "Удаляет вид вместе с узлами, которые в нём были"], 1),
               de=("Sie schreiben: „Lösch die alte Ansicht «Checkout v1».“ Was tut der Assistent?",
                   ["Er löscht sie sofort: der Graph ändert sich ja nicht",
                    "Eine Karte; gelöscht wird erst auf Ihren Tipp",
                    "Er lehnt ab: Ansichten löscht man nur in der Liste «Ansichten»",
                    "Er löscht die Ansicht samt den Knoten darin"], 1),
               en=("You write: “Delete the old view “Checkout v1”.” What does the assistant do?",
                   ["Deletes it at once: the graph does not change anyway",
                    "Proposes a card; the view goes only when you tap it",
                    "Refuses: views are deleted only from the “Views” list",
                    "Deletes the view together with the nodes it showed"], 1)),
        ],
    ),

    # 5 ------------------------------------------------------------------------
    dict(
        id="guard-rails",
        kind=":principle",
        requires=["assistant-intake"],
        source="src-readme",
        title={"ru": "Ограждения для модели",
               "de": "Leitplanken für das Modell",
               "en": "Guard rails for the model"},
        definition={
            "ru": "ИИ-модель предлагает, люди принимают, правила графа решают. Каждая запись проверяется; ассистент сам не пишет; расход токенов ограничен и при сомнении закрыт.",
            "de": "Das KI-Modell schlägt vor, Menschen nehmen an, die Regeln des Graphen entscheiden. Jeder Schreibvorgang wird geprüft; der Assistent schreibt nicht selbst; der Token-Verbrauch ist begrenzt und im Zweifel gesperrt.",
            "en": "The AI model proposes, people accept, the graph's rules decide. Every write is judged; the assistant never writes on its own; spending is capped and fails closed.",
        },
        explain={
            "ru": ("Модель ошибается уверенно, поэтому в Loretile она ничего не решает сама.\n\n"
                   "• ИИ-модель предлагает, люди принимают: прочитанное из документа приходит карточками, в граф пишет только принятая.\n"
                   "• ==Каждая запись проверяется.== Правка на карте, принятая карточка, патч и запись через MCP — всё это одно событие `change`, и схема и guard проверяют его до сохранения: типы, поля, домен и диапазон связей, лимиты связей, уникальные идентичности, циклы. Отказ называет, что нарушено, и не сохраняет ничего.\n"
                   "• Никаких свободных связей по документу: Loretile предлагает пары, ИИ-модель их только оценивает.\n"
                   "• Ассистент не пишет сам: его инструменты на сервере только читают, что бы ни было в настройках MCP; запись — карточка или действие, которое подтверждает человек.\n"
                   "• Запись через MCP выключена по умолчанию (`[:mcp :writes] false`).\n"
                   "• Расход закрыт при сомнении: каждый вызов ИИ-модели проходит `llm/admit`, и вызов, который перейдёт дневной лимит, отклоняется до отправки. Повреждённая запись лимита считается исчерпанным лимитом.\n"
                   "• Ключа в браузере нет: токен провайдера держит сервер, `api/llm` добавляет его сам.\n"
                   "• О вопросах темы инструменты показывают модели только их число — не формулировки, не варианты, не ключи."),
            "de": ("Ein Modell irrt mit großer Sicherheit, darum entscheidet es in Loretile nichts allein.\n\n"
                   "• Das KI-Modell schlägt vor, Menschen nehmen an: was aus einem Dokument gelesen wird, kommt als Karten; nur eine angenommene schreibt in den Graphen.\n"
                   "• ==Jeder Schreibvorgang wird geprüft.== Eine Bearbeitung auf der Karte, eine angenommene Karte, ein Patch und ein MCP-Schreibvorgang sind alle ein `change`-Ereignis, das Schema und Guard vor dem Speichern prüfen: Typen, Felder, Domain und Range, Verknüpfungslimits, eindeutige Identitäten, Zyklen. Eine Ablehnung nennt, was verletzt ist, und speichert nichts.\n"
                   "• Keine freien Kanten über ein Dokument: die Engine schlägt Paare vor, das KI-Modell beurteilt sie nur.\n"
                   "• Der Assistent schreibt nicht selbst: seine Server-Werkzeuge lesen nur, egal wie MCP eingestellt ist; Schreiben ist eine Karte oder Aktion, die ein Mensch bestätigt.\n"
                   "• MCP-Schreiben ist standardmäßig aus (`[:mcp :writes] false`).\n"
                   "• Der Verbrauch ist im Zweifel gesperrt: jeder Aufruf des KI-Modells geht durch `llm/admit`, und ein Aufruf, der das Tageslimit überschreiten würde, wird vor dem Senden abgelehnt. Ein beschädigter Limit-Eintrag gilt als erschöpftes Limit.\n"
                   "• Kein Schlüssel im Browser: den Token des Anbieters hält der Server, `api/llm` fügt ihn selbst hinzu.\n"
                   "• Von den Fragen eines Themas zeigen die Werkzeuge dem Modell nur ihre Zahl — keine Fragetexte, keine Optionen, keine Lösungen."),
            "en": ("A model is wrong with confidence, so in Loretile it decides nothing on its own.\n\n"
                   "• The AI model proposes, people accept: what is read out of a document comes as cards; only an accepted one writes to the graph.\n"
                   "• ==Every write is judged.== An edit on the map, an accepted card, a patch and an MCP write all become one `change` event, checked by schema and guard before it is stored: types, fields, domain and range, link limits, unique identities, cycles. A refusal names what broke and stores nothing.\n"
                   "• No free-form edges over a document: the engine proposes pairs, the AI model only judges them.\n"
                   "• The assistant never writes on its own: its server tools only read, whatever the MCP settings say; a write is a card or an action a person confirms.\n"
                   "• MCP writes are off by default (`[:mcp :writes] false`).\n"
                   "• Spending fails closed: every AI model call goes through `llm/admit`, and a call that would cross the daily budget is refused before it is sent. A damaged budget record counts as a spent budget.\n"
                   "• No key in the browser: the server holds the provider's token and `api/llm` adds it.\n"
                   "• Of a topic's questions, tools show the model only how many there are — never the stems, the options or the keys."),
        },
        example={
            "ru": ("Один вечер в графе «Платформа — продакшен»:\n\n"
                   "1. Ассистент прочитал архитектурную записку и предложил связь «Платёжный сервис —принадлежит→ Команда витрины». У «Платёжного сервиса» уже есть владелец, а «принадлежит» (`owned-by`) допускает не больше одной связи. Карточку приняли — guard отказал (`too-many-links`), карточка помечена отказом, граф не изменился.\n"
                   "2. Агент с MCP-токеном пытается вызвать `change`. Запись на сервере не включена — такого инструмента в его списке просто нет.\n"
                   "3. Вечером лимит кончился. Следующий вопрос ассистенту не уходит к провайдеру: «Дневной лимит токенов исчерпан (…) — запрос не отправлен. Поднимите лимит в Настройках или продолжите завтра.» Команды вроде `/budget` при этом работают."),
            "de": ("Ein Abend in «Plattform — Produktion»:\n\n"
                   "1. Der Assistent hat eine Architekturnotiz gelesen und schlägt „Zahlungsdienst —gehört zu→ Storefront-Team“ vor. Der Zahlungsdienst hat schon ein Team, und «gehört zu» (`owned-by`) erlaubt höchstens eine Verknüpfung. Die Karte wird angenommen — der Guard lehnt ab (`too-many-links`), die Karte ist als abgelehnt markiert, der Graph unverändert.\n"
                   "2. Ein Agent mit MCP-Token versucht `change`. Schreiben ist auf dem Server nicht eingeschaltet — das Werkzeug steht gar nicht in seiner Liste.\n"
                   "3. Abends ist das Limit aufgebraucht. Die nächste Frage geht nicht zum Anbieter: «Das Tageslimit an Tokens ist erreicht (…) — die Anfrage wurde nicht gesendet. Erhöhen Sie das Limit in den Einstellungen oder machen Sie morgen weiter.» Befehle wie `/budget` gehen weiter."),
            "en": ("One evening in “Platform — production”:\n\n"
                   "1. The assistant read an architecture note and proposes “payment-service —owned-by→ team-shop”. payment-service already has an owner, and `owned-by` allows at most one link. The card is accepted — the guard refuses it (`too-many-links`), the card is marked refused, the graph is unchanged.\n"
                   "2. An agent with the MCP token tries `change`. Writes are not turned on on the server, so the tool is not even in its list.\n"
                   "3. By evening the budget is spent. The next question never reaches the provider: “Today's token budget is spent (…) — the request was not sent. Raise the budget in Settings or continue tomorrow.” Commands such as `/budget` still work."),
        },
        items=[
            sc(ru=("Запись лимита токенов повреждена. Что будет с вызовами ИИ-модели?",
                   ["Идут без ограничений, пока запись не исправят",
                    "Лимит тихо сбрасывается на 400000 по умолчанию, вызовы идут как обычно",
                    "Исчерпан: вызовы отклоняются до сохранения лимита или новых суток UTC",
                    "Счёт переходит на сервер"], 2),
               de=("Der Token-Limit-Eintrag ist beschädigt. Was wird aus den Aufrufen des KI-Modells?",
                   ["Sie laufen unbegrenzt, bis der Eintrag repariert ist",
                    "Das Limit springt still auf den Standard 400000 zurück, die Aufrufe laufen weiter",
                    "Gilt als erreicht: Ablehnung bis zum Speichern oder zum nächsten UTC-Tag",
                    "Die Zählung übernimmt der Server"], 2),
               en=("The token budget record is damaged. What happens to AI model calls?",
                   ["They run without a limit until the record is fixed",
                    "The budget quietly resets to the default 400000 and calls go on as usual",
                    "Spent: every call refused until a budget is saved or a new UTC day",
                    "The server takes over the counting"], 2)),
            sc(ru=("Агент с включённой записью MCP отправляет `change`, где у сервиса checkout-api `replicas: 500` (поле объявлено от 1 до 200). Что произойдёт?",
                   ["Сохранится: агенту с токеном доверяют",
                    "Отказ целиком, `property-misfit`, ничего не сохранено",
                    "Узел сохранится предложением, которое примет автор",
                    "Сохранится, а во всплывающем окне узла появится пометка о несоответствии"], 1),
               de=("Ein Agent mit eingeschaltetem MCP-Schreiben sendet `change` mit `replicas: 500` für den Dienst checkout-api (das Feld ist mit 1 bis 200 deklariert). Was passiert?",
                   ["Gespeichert: einem Agenten mit Token wird vertraut",
                    "Ganz abgelehnt, `property-misfit`, nichts gespeichert",
                    "Als Vorschlag gespeichert, den eine Autorin annimmt",
                    "Gespeichert, mit einem Hinweis auf die Abweichung im Knoten-Popup"], 1),
               en=("An agent with MCP writes on sends a `change` giving Service checkout-api `replicas: 500` (the field is declared 1 to 200). What happens?",
                   ["Stored: an agent holding the token is trusted",
                    "Refused whole, `property-misfit`, nothing stored",
                    "Stored as a proposal for an author to accept",
                    "Stored, with a misfit note shown in the node's popup"], 1)),
            sc(ru=("Где лежит токен провайдера ИИ-модели, через который работает ассистент?",
                   ["В localStorage браузера, после ввода в Настройках",
                    "В настройках каждого графа, чтобы у графа был свой провайдер",
                    "В конфигурации MCP-клиента",
                    "Только в настройках сервера; его добавляет `api/llm`"], 3),
               de=("Wo liegt der Token des Anbieters des KI-Modells, über den der Assistent arbeitet?",
                   ["Im localStorage des Browsers, nach Eingabe in den Einstellungen",
                    "In den Einstellungen jedes Graphen, damit jeder seinen Anbieter hat",
                    "In der Konfiguration des MCP-Clients",
                    "Nur in der Server-Konfiguration; `api/llm` fügt ihn an"], 3),
               en=("Where is the AI model provider's token the assistant works through?",
                   ["In the browser's localStorage, after typing it in Settings",
                    "In each graph's settings, so each graph can use its own provider",
                    "In the MCP client's configuration",
                    "Only in the server's settings; `api/llm` adds it"], 3)),
        ],
    ),

    # 6 ------------------------------------------------------------------------
    dict(
        id="history-events",
        kind=":definition",
        requires=["map-basics"],
        source="src-install",
        title={"ru": "История: журнал изменений",
               "de": "Historie: das Änderungsprotokoll",
               "en": "History: the log of changes"},
        definition={
            "ru": "Каждая запись в граф — одно событие `change` в журнале, куда только добавляют. Граф вычисляется из журнала; у каждого изменения есть автор, отмена — новое изменение.",
            "de": "Jeder Schreibvorgang ist ein `change`-Ereignis in einem Protokoll, an das nur angehängt wird. Der Graph wird daraus berechnet; jede Änderung hat einen Autor, Rückgängig ist eine neue Änderung.",
            "en": "Every write is one `change` event in an append-only log. The graph is computed from the log; each change has an author, and an undo is a new change.",
        },
        explain={
            "ru": ("Правка на карте, принятая карточка, патч, запись агента — всё это одно событие одного вида: `change`. Оно знает свой id (`:ev/id`), граф (`:ev/ns`), автора (`:ev/actor`), время (`:ev/ts`) и список операций. Операций пять: `node-set`, `node-remove`, `edge-set`, `edge-remove`, `graph-set`."
                   "\n\n"
                   '{:ev/id "e-7f3a" :ev/ns "urn:acme:platform:prod" :ev/actor "a-3f9c12ab" :ev/type :change\n'
                   ' :ops [[:node-set "checkout-api" {:properties {"replicas" 14}}]\n'
                   '       [:edge-set "checkout-api" :calls "fraud-scoring" {:status :accepted}]]}'
                   "\n\n==Журнал только растёт: ничто не правится на месте, а граф — это результат свёртки журнала.== Сервер держит его проекцию в SQLite, браузер применяет строки, которые прислал сервер."
                   "\n\nАвтор. Пока имени нет, правки подписаны случайным id (`a-…`); имя из раздела «Автор» в Настройках один раз записывается в граф (`graph-set`). Патчи записываются от «api» или от имени клиента из `[:api :clients]`, MCP — от «mcp» или имени агента. Во всплывающем окне узла: «Добавлено: … · изменено: …, дата» — как только в графе у кого-нибудь есть имя."
                   "\n\nОтмена. Ctrl+Z вне текстового поля (или «Отменить последнее изменение» в палитре) добавляет НОВОЕ изменение, обратное прошлому; Ctrl+Shift+Z или Ctrl+Y — «Вернуть отменённое». Стеки — на этот сеанс, по графу."),
            "de": ("Eine Bearbeitung auf der Karte, eine angenommene Karte, ein Patch, ein Schreibvorgang eines Agenten — alles ist ein Ereignis einer Art: `change`. Es kennt seine id (`:ev/id`), seinen Graphen (`:ev/ns`), den Autor (`:ev/actor`), die Zeit (`:ev/ts`) und eine Liste von Operationen. Es gibt fünf: `node-set`, `node-remove`, `edge-set`, `edge-remove`, `graph-set`."
                   "\n\n"
                   '{:ev/id "e-7f3a" :ev/ns "urn:acme:platform:prod" :ev/actor "a-3f9c12ab" :ev/type :change\n'
                   ' :ops [[:node-set "checkout-api" {:properties {"replicas" 14}}]\n'
                   '       [:edge-set "checkout-api" :calls "fraud-scoring" {:status :accepted}]]}'
                   "\n\n==Das Protokoll wächst nur: nichts wird an Ort und Stelle geändert, der Graph ist das Ergebnis, das aus dem Protokoll berechnet wird.== Der Server hält davon eine Projektion in SQLite, der Browser wendet die Zeilen an, die der Server schickt."
                   "\n\nAutor. Solange kein Name eingetragen ist, tragen Änderungen eine zufällige id (`a-…`); der Name aus dem Abschnitt «Autor·in» in den Einstellungen wird einmal in den Graphen geschrieben (`graph-set`). Patches werden als «api» oder unter dem Namen des Clients aus `[:api :clients]` gespeichert, MCP als «mcp» oder unter dem Namen des Agenten. Im Knoten-Popup: «Hinzugefügt von … · zuletzt geändert von … am …» — sobald im Graphen jemand einen Namen hat."
                   "\n\nRückgängig. Strg+Z außerhalb eines Textfelds (oder «Letzte Änderung rückgängig» in der Palette) hängt eine NEUE Änderung an, die die letzte umkehrt; Strg+Umschalt+Z oder Strg+Y — «Wiederherstellen». Die Stapel gelten für diese Sitzung, je Graph."),
            "en": ("An edit on the map, an accepted card, a patch, an agent's write — each is one event of one kind: `change`. It carries its id (`:ev/id`), its graph (`:ev/ns`), its author (`:ev/actor`), its time (`:ev/ts`) and a list of ops. There are five: `node-set`, `node-remove`, `edge-set`, `edge-remove`, `graph-set`."
                   "\n\n"
                   '{:ev/id "e-7f3a" :ev/ns "urn:acme:platform:prod" :ev/actor "a-3f9c12ab" :ev/type :change\n'
                   ' :ops [[:node-set "checkout-api" {:properties {"replicas" 14}}]\n'
                   '       [:edge-set "checkout-api" :calls "fraud-scoring" {:status :accepted}]]}'
                   "\n\n==The log only grows: nothing is changed in place, and the graph is what the log folds to.== The server keeps a projection of it in SQLite; the browser applies the rows the server sends."
                   "\n\nAuthors. Until a name is entered, edits carry a random id (`a-…`); the name from the “Author” section of Settings is written into the graph once (`graph-set`). Patches are recorded as “api” or under the client's name from `[:api :clients]`, MCP writes as “mcp” or the agent's name. The node popup reads “Added by … · last changed by … on …” once anyone in the graph has a name."
                   "\n\nUndo. Ctrl+Z outside a text field (or “Undo the last change” in the palette) appends a NEW change that reverses the last one; Ctrl+Shift+Z or Ctrl+Y redoes it. The stacks are this session's, per graph."),
        },
        example={
            "ru": ("1. Вы меняете у checkout-api `replicas` с 12 на 14. В журнал ложится `change` с одной операцией `node-set` — под вашим именем из Настроек.\n"
                   "2. Ошиблись — Ctrl+Z. Журнал не укоротился: добавлено второе изменение, `node-set` с `replicas` 12. Граф снова как был, а в истории видны оба шага.\n"
                   "3. Конвейер деплоя с токеном клиента `deploy` из `[:api :clients]` присылает патч. Его событие записано от «deploy».\n"
                   "4. Вы удаляете edge-gateway и отменяете удаление. Обратное изменение возвращает узел вместе с его связями к другим узлам."),
            "de": ("1. Sie ändern bei checkout-api `replicas` von 12 auf 14. Ins Protokoll kommt ein `change` mit einer Operation `node-set` — unter Ihrem Namen aus den Einstellungen.\n"
                   "2. Versehen — Strg+Z. Das Protokoll wird nicht kürzer: eine zweite Änderung kommt hinzu, `node-set` mit `replicas` 12. Der Graph ist wie vorher, die Historie zeigt beide Schritte.\n"
                   "3. Die Deploy-Pipeline mit dem Client-Token `deploy` aus `[:api :clients]` schickt einen Patch. Sein Ereignis ist unter «deploy» gespeichert.\n"
                   "4. Sie entfernen edge-gateway und machen es rückgängig. Die Gegenänderung bringt den Knoten samt seinen Verknüpfungen zu anderen Knoten zurück."),
            "en": ("1. You change checkout-api's `replicas` from 12 to 14. The log gets a `change` with one `node-set` op, under your name from Settings.\n"
                   "2. A mistake — Ctrl+Z. The log does not shrink: a second change is added, `node-set` with `replicas` 12. The graph is as before; the history shows both steps.\n"
                   "3. The deploy pipeline, holding the client token `deploy` from `[:api :clients]`, sends a patch. Its event is recorded as “deploy”.\n"
                   "4. You remove edge-gateway and undo it. The reversing change brings the node back with its links to other nodes."),
        },
        items=[
            sc(ru=("Вы по ошибке удалили edge-gateway и нажали Ctrl+Z. Что теперь в журнале?",
                   ["Удаление стёрто, журнал как до него",
                    "Удаление плюс новое изменение, вернувшее узел",
                    "Оба события удалены, как только отмена прошла",
                    "Удаление скрыто за маркером отката в журнале"], 1),
               de=("Sie haben edge-gateway versehentlich entfernt und Strg+Z gedrückt. Was steht jetzt im Protokoll?",
                   ["Das Entfernen ist gelöscht, das Protokoll wie vorher",
                    "Das Entfernen plus eine neue Änderung, die ihn zurückholt",
                    "Beide Ereignisse sind gelöscht",
                    "Das Entfernen ist durch eine Rollback-Markierung verborgen"], 1),
               en=("You removed edge-gateway by mistake and pressed Ctrl+Z. What is in the log now?",
                   ["The removal is erased; the log is as before it",
                    "The removal plus a new change restoring the node",
                    "Both events are deleted once the undo succeeds",
                    "The removal is hidden behind a rollback marker"], 1)),
            sc(ru=("В `[:api :clients]` записано `{\"deploy\" \"tok-1\"}`. Конвейер шлёт патч с `Bearer tok-1`. Кто автор события?",
                   ["«deploy»",
                    "«api»",
                    "Имя оператора сервера",
                    "«mcp»"], 0),
               de=("In `[:api :clients]` steht `{\"deploy\" \"tok-1\"}`. Die Pipeline sendet einen Patch mit `Bearer tok-1`. Wer ist der Autor des Ereignisses?",
                   ["«deploy»",
                    "«api»",
                    "Der Name des Server-Betreibers",
                    "«mcp»"], 0),
               en=("`[:api :clients]` holds `{\"deploy\" \"tok-1\"}`. The pipeline sends a patch with `Bearer tok-1`. Who is the event's author?",
                   ["“deploy”",
                    "“api”",
                    "The server operator's name",
                    "“mcp”"], 0)),
            sc(ru=("Вы переименовали узел: «API оформления заказа» → «Сервис оформления заказа». Какая операция в событии?",
                   ["`node-remove` старого и `node-set` нового узла",
                    "`graph-set` с новым названием",
                    "`node-set` с новым `title` у того же id",
                    "`edge-set` к узлу с новым названием"], 2),
               de=("Sie benennen einen Knoten um: «Checkout-API» → «Checkout-Dienst». Welche Operation steht im Ereignis?",
                   ["`node-remove` des alten und `node-set` eines neuen Knotens",
                    "`graph-set` mit dem neuen Titel",
                    "`node-set` mit neuem `title` bei derselben id",
                    "`edge-set` zu einem Knoten mit neuem Titel"], 2),
               en=("You rename a node: “Checkout API” → “Checkout service”. Which op is in the event?",
                   ["`node-remove` of the old node and `node-set` of a new one",
                    "`graph-set` with the new title",
                    "`node-set` with a new `title` on the same id",
                    "`edge-set` to a node with the new title"], 2)),
        ],
    ),

    # 7 ------------------------------------------------------------------------
    dict(
        id="as-of",
        kind=":definition",
        requires=["history-events"],
        source="src-readme",
        title={"ru": "Граф на дату",
               "de": "Der Graph zu einem Zeitpunkt",
               "en": "The graph as it stood"},
        definition={
            "ru": "Двое часов над одним журналом: когда изменение сделано (`:ev/ts`) и когда граф его принял (`:ev/recorded`). По любым из них карта показывает прошлое, и правка в нём отключена.",
            "de": "Zwei Uhren über einem Protokoll: wann eine Änderung gemacht wurde (`:ev/ts`) und wann der Graph sie aufnahm (`:ev/recorded`). Nach beiden zeigt die Karte die Vergangenheit, Bearbeiten ist dort aus.",
            "en": "Two clocks over one log: when a change was made (`:ev/ts`) and when this graph took it in (`:ev/recorded`). By either, the map shows the past, and editing is off there.",
        },
        explain={
            "ru": ("У события двое часов. `:ev/ts` — когда изменение сделал тот, кто его сделал. `:ev/recorded` — когда этот журнал его принял. Для правки, сделанной здесь, они совпадают. Изменение, сделанное в другом месте и принятое позже, сохраняет свою дату создания, а `:ev/recorded` говорит, когда граф о нём узнал. Событие без `:ev/recorded` считается принятым в момент создания. Это двухвременная (bitemporal) модель: два фильтра над одним журналом, а не вторая модель."
                   "\n\nНа карте — кнопка с часами «Состояние на дату». В ней два поля: «Состояние на» — что говорили сами изменения к этому моменту (фильтр по `:ev/ts`), и «Известно к» — что граф к этому моменту уже принял (фильтр по `:ev/recorded`). Задайте одно или оба — граф на это время свернёт сервер, и карта с панелями покажут это прошлое. «Сейчас» возвращает текущий граф. Выбор не запоминается."
                   "\n\n==Пока дата задана, правка отключена:== элементы правки не показываются, а попытка записать отвечает «Вы смотрите прошлое состояние графа — изменения отключены. Нажмите «Сейчас».» Guard по-прежнему судит каждое событие по текущему графу; изменение, датированное раньше того, что оно трогает, в более раннем срезе просто ничего не меняет."),
            "de": ("Ein Ereignis hat zwei Uhren. `:ev/ts` — wann die Änderung von dem gemacht wurde, der sie gemacht hat. `:ev/recorded` — wann dieses Protokoll sie aufnahm. Bei einer hier gemachten Bearbeitung sind beide gleich. Eine anderswo gemachte und später aufgenommene Änderung behält ihr Entstehungsdatum, und `:ev/recorded` sagt, wann der Graph davon erfuhr. Ein Ereignis ohne `:ev/recorded` gilt als im Moment seiner Entstehung aufgenommen. Das ist das bitemporale Modell: zwei Filter über einem Protokoll, kein zweites Modell."
                   "\n\nAuf der Karte gibt es die Uhr-Schaltfläche «Stand zu einem Zeitpunkt». Darin zwei Felder: «Stand am» — was die Änderungen selbst bis dahin sagten (Filter nach `:ev/ts`), und «Bekannt bis» — was der Graph bis dahin aufgenommen hatte (Filter nach `:ev/recorded`). Setzen Sie eines oder beide — der Server berechnet den Graphen zu diesem Zeitpunkt, und Karte und Panels zeigen diese Vergangenheit. «Jetzt» kehrt zum aktuellen Graphen zurück. Die Wahl wird nicht gespeichert."
                   "\n\n==Solange ein Zeitpunkt gesetzt ist, ist Bearbeiten aus:== die Bearbeitungselemente fehlen, und ein Schreibversuch antwortet «Sie sehen einen früheren Stand des Graphen — Bearbeiten ist aus. Drücken Sie „Jetzt“.» Der Guard beurteilt jedes Ereignis weiter am aktuellen Graphen; eine Änderung, die vor das datiert ist, was sie berührt, bewirkt im früheren Schnitt einfach nichts."),
            "en": ("An event has two clocks. `:ev/ts` is when whoever made the change made it. `:ev/recorded` is when this log took it in. For an edit made here they are the same. A change made elsewhere and taken in later keeps the date it was made, and `:ev/recorded` says when this graph learned of it. An event with no `:ev/recorded` counts as taken in when it was made. That is the bitemporal model: two filters over one log, not a second model."
                   "\n\nThe map has a clock button, “The graph as it stood”. It holds two fields: “As of” — what the changes themselves said by that time (filtered by `:ev/ts`), and “As known by” — what this graph had taken in by then (filtered by `:ev/recorded`). Set either or both: the server folds the graph at that time, and the map and the panels show that past. “Now” brings back the current graph. The choice is not kept."
                   "\n\n==While a time is set, editing is off:== the editing controls are absent, and an attempt to write answers “You are looking at a past state of the graph — editing is off. Press “Now”.” The guard still judges every event against the current graph; a change dated before what it touches simply folds to nothing in an earlier cut."),
        },
        example={
            "ru": ("В журнале графа «Платформа — продакшен» есть событие, которое меняет у payment-service `replicas` на 10: `:ev/ts` — 20 ноября (сделано в копии другой команды), `:ev/recorded` — 3 декабря (принято сюда).\n\n"
                   "1. «Состояние на» 25 ноября: на карте `replicas` 10 — изменение к тому дню уже было сделано.\n"
                   "2. «Известно к» 25 ноября: `replicas` старое — граф об изменении ещё не знал.\n"
                   "3. Вы пробуете поправить узел в этом срезе — правка отключена. «Сейчас» — и граф снова текущий, можно править."),
            "de": ("Im Protokoll von «Plattform — Produktion» steht ein Ereignis, das bei payment-service `replicas` auf 10 setzt: `:ev/ts` 20. November (in der Kopie eines anderen Teams gemacht), `:ev/recorded` 3. Dezember (hier aufgenommen).\n\n"
                   "1. «Stand am» 25. November: die Karte zeigt `replicas` 10 — die Änderung war an dem Tag schon gemacht.\n"
                   "2. «Bekannt bis» 25. November: der alte Wert — der Graph wusste noch nichts davon.\n"
                   "3. Sie versuchen, den Knoten in diesem Schnitt zu bearbeiten — Bearbeiten ist aus. «Jetzt», und der Graph ist wieder aktuell und bearbeitbar."),
            "en": ("The log of “Platform — production” holds an event setting payment-service's `replicas` to 10: `:ev/ts` 20 November (made in another team's copy), `:ev/recorded` 3 December (taken in here).\n\n"
                   "1. “As of” 25 November: the map shows `replicas` 10 — the change had been made by that day.\n"
                   "2. “As known by” 25 November: the old value — this graph did not know of the change yet.\n"
                   "3. You try to edit the node in this cut — editing is off. “Now”, and the graph is current and editable again."),
        },
        items=[
            sc(ru=("Изменение сделано 20 ноября, а граф принял его 3 декабря. Видно ли оно при «Известно к» 25 ноября?",
                   ["Да: оно сделано раньше 25 ноября, а это и решает",
                    "Нет: к 25 ноября граф его ещё не принял",
                    "Да, но помеченное как будущее",
                    "Нет: такие события сервер отбрасывает"], 1),
               de=("Eine Änderung wurde am 20. November gemacht und am 3. Dezember aufgenommen. Ist sie bei «Bekannt bis» 25. November zu sehen?",
                   ["Ja: sie wurde vor dem 25. November gemacht, und das zählt",
                    "Nein: bis dahin hatte der Graph sie nicht aufgenommen",
                    "Ja, aber als künftig markiert",
                    "Nein: solche Ereignisse verwirft der Server"], 1),
               en=("A change was made on 20 November and taken in on 3 December. Is it visible with “As known by” 25 November?",
                   ["Yes: it was made before 25 November, which is what counts",
                    "No: by 25 November the graph had not taken it in",
                    "Yes, but marked as future",
                    "No: the server drops such events"], 1)),
            sc(ru=("Задано «Состояние на» прошлую пятницу. Вы хотите исправить опечатку в узле. Что произойдёт?",
                   ["Исправление ляжет в журнал задним числом, на пятницу",
                    "Исправление применится к текущему графу, срез обновится",
                    "Правка отключена; сначала нажмите «Сейчас»",
                    "Исправление сохранится предложением до возврата в настоящее"], 2),
               de=("«Stand am» ist auf letzten Freitag gesetzt. Sie wollen einen Tippfehler in einem Knoten korrigieren. Was passiert?",
                   ["Die Korrektur kommt rückdatiert auf Freitag ins Protokoll",
                    "Die Korrektur gilt für den aktuellen Graphen, der Schnitt aktualisiert sich",
                    "Bearbeiten ist aus; zuerst «Jetzt» drücken",
                    "Die Korrektur wird bis zur Rückkehr als Vorschlag gespeichert"], 2),
               en=("“As of” is set to last Friday. You want to fix a typo in a node. What happens?",
                   ["The fix goes into the log backdated to Friday",
                    "The fix applies to the current graph and the cut refreshes",
                    "Editing is off; press “Now” first",
                    "The fix is kept as a proposal until you return to now"], 2)),
            sc(ru=("1 ноября с этого сервера сделали отчёт по графу. Чтобы увидеть граф ровно таким, каким его видел отчёт, что задать?",
                   ["«Состояние на» 1 ноября: важно, когда изменения сделаны",
                    "Всё равно какое поле: оба дают одно и то же",
                    "Ни одно: прошлое видно только в экспорте журнала",
                    "«Известно к» 1 ноября: что граф к тому дню принял"], 3),
               de=("Am 1. November wurde von diesem Server ein Bericht über den Graphen erstellt. Um den Graphen genau so zu sehen wie der Bericht — was setzen Sie?",
                   ["«Stand am» 1. November: es zählt, wann Änderungen gemacht wurden",
                    "Egal welches Feld: beide liefern dasselbe",
                    "Keines: die Vergangenheit sieht man nur im Export des Protokolls",
                    "«Bekannt bis» 1. November: was der Graph bis dahin aufnahm"], 3),
               en=("On 1 November a report on the graph was made from this server. To see the graph exactly as the report saw it, what do you set?",
                   ["“As of” 1 November: what matters is when changes were made",
                    "Either field: both give the same",
                    "Neither: the past shows only in an export of the log",
                    "“As known by” 1 November: what the graph had taken in"], 3)),
        ],
    ),

    # 8 ------------------------------------------------------------------------
    dict(
        id="patch-api",
        kind=":procedure",
        requires=["history-events"],
        source="src-install",
        title={"ru": "Запись извне: /api/patch",
               "de": "Schreiben von außen: /api/patch",
               "en": "Writing from outside: /api/patch"},
        definition={
            "ru": "`POST /api/patch` принимает узлы и рёбра в обычном JSON, граф — в теле запроса. Один патч — одно изменение: сохраняется целиком или целиком отклоняется.",
            "de": "`POST /api/patch` nimmt Knoten und Kanten als einfaches JSON entgegen, den Graphen im Body. Ein Patch ist eine Änderung: ganz gespeichert oder ganz abgelehnt.",
            "en": "`POST /api/patch` takes nodes and edges in plain JSON, the graph named in the body. One patch is one change: stored whole or refused whole.",
        },
        explain={
            "ru": ("Любая система пишет в граф узлы и рёбра обычным JSON, ничего не зная о событиях. Тело называет всё, и граф тоже: ==id никогда не бывает в URL==, поэтому сообщение из очереди — это целый запрос."
                   "\n\n"
                   '  {"graph": "urn:acme:platform:prod", "id": "deploy-2026-12-04-0042",\n'
                   '   "nodes": [{"type": "Service", "title": "Refund worker",\n'
                   '              "properties": {"slug": "refund-worker", "tier": "standard"}}],\n'
                   '   "edges": [{"from": {"type": "Service", "key": "refund-worker"}, "relation": "writes", "to": "payments-db"}]}'
                   "\n\nОдин патч — ОДНО изменение `change`: его судят правила графа, как правку автора, и сохраняют целиком или целиком отклоняют (`422` с причиной: `property-misfit`, `too-many-links`…). `id` обязателен — это id вашего запроса; он становится id события, а рядом хранится хэш запроса (`:ev/request`). Тот же патч ещё раз отвечает `{\"stored\": false}` — дважды ничего не пишется; тот же id с другим содержимым — `409 id-reused`."
                   "\n\nУ типа «Сервис» (`Service`) объявлено `identity: slug`, поэтому узел может прийти без `id`: обновится сервис, у которого slug `refund-worker`, а если такого нет — он создастся с id `Service:refund-worker`. Конец ребра называет узел так же: `{\"type\": \"Service\", \"key\": \"…\"}`."
                   "\n\n`mode`: `merge` (по умолчанию: присланные поля заменяют прежние, `null` удаляет), `replace` (узел или ребро становится ровно тем, что прислано), `snapshot` (как replace, и всё неприсланное удаляется). `base` — число событий, которое вы прочли: если граф ушёл дальше, `409 graph-moved` с `head`. Токен — `Authorization: Bearer` с `[:api :token]` или токеном из `[:api :clients]`; пока ни одного нет, вход открыт."),
            "de": ("Jedes System schreibt Knoten und Kanten als einfaches JSON in einen Graphen, ohne etwas über Ereignisse zu wissen. Der Body nennt alles, auch den Graphen: ==eine id steht nie in einer URL==, darum ist eine Nachricht aus einer Queue eine ganze Anfrage."
                   "\n\n"
                   '  {"graph": "urn:acme:platform:prod", "id": "deploy-2026-12-04-0042",\n'
                   '   "nodes": [{"type": "Service", "title": "Refund worker",\n'
                   '              "properties": {"slug": "refund-worker", "tier": "standard"}}],\n'
                   '   "edges": [{"from": {"type": "Service", "key": "refund-worker"}, "relation": "writes", "to": "payments-db"}]}'
                   "\n\nEin Patch ist EINE `change`-Änderung: die Regeln des Graphen beurteilen ihn wie eine Bearbeitung durch eine Autorin, er wird ganz gespeichert oder ganz abgelehnt (`422` mit Grund: `property-misfit`, `too-many-links` …). `id` ist Pflicht — die id Ihrer Anfrage; sie wird die id des Ereignisses, daneben steht ein Hash der Anfrage (`:ev/request`). Derselbe Patch noch einmal antwortet `{\"stored\": false}` — nichts wird doppelt geschrieben; dieselbe id mit anderem Inhalt ergibt `409 id-reused`."
                   "\n\nDer Typ «Dienst» (`Service`) deklariert `identity: slug`, also darf ein Knoten ohne `id` kommen: aktualisiert wird der Dienst mit slug `refund-worker`, gibt es keinen, entsteht er mit der id `Service:refund-worker`. Ein Kantenende nennt einen Knoten genauso: `{\"type\": \"Service\", \"key\": \"…\"}`."
                   "\n\n`mode`: `merge` (Standard: gesendete Felder ersetzen die bisherigen, `null` entfernt eines), `replace` (Knoten oder Kante wird genau das Gesendete), `snapshot` (wie replace, und alles nicht Gesendete wird entfernt). `base` — die Zahl der Ereignisse, die Sie gelesen haben: ist der Graph weiter, `409 graph-moved` mit `head`. Token: `Authorization: Bearer` mit `[:api :token]` oder einem Token aus `[:api :clients]`; solange keiner gesetzt ist, ist der Eingang offen."),
            "en": ("Any system writes nodes and edges in plain JSON, with no knowledge of events. The body names everything, the graph too: ==no id is ever in a URL==, so a message taken from a queue is a whole request."
                   "\n\n"
                   '  {"graph": "urn:acme:platform:prod", "id": "deploy-2026-12-04-0042",\n'
                   '   "nodes": [{"type": "Service", "title": "Refund worker",\n'
                   '              "properties": {"slug": "refund-worker", "tier": "standard"}}],\n'
                   '   "edges": [{"from": {"type": "Service", "key": "refund-worker"}, "relation": "writes", "to": "payments-db"}]}'
                   "\n\nOne patch is ONE `change`: judged by the graph's rules like an author's edit, stored whole or refused whole (`422` with the reason: `property-misfit`, `too-many-links`, …). `id` is required — your request's id; it becomes the event's id, kept with a hash of the request (`:ev/request`). The same patch again answers `{\"stored\": false}` — nothing written twice; the same id with other content is `409 id-reused`."
                   "\n\nService declares `identity: slug`, so a node may come without an `id`: the Service whose slug is `refund-worker` is updated, or, if there is none, created with the id `Service:refund-worker`. An edge end names a node the same way: `{\"type\": \"Service\", \"key\": \"…\"}`."
                   "\n\n`mode`: `merge` (default: the fields you send replace those, `null` removes one), `replace` (each node or edge becomes exactly what you send), `snapshot` (replace, and everything not sent is removed). `base` — the event count you last read: if the graph moved past it, `409 graph-moved` with `head`. Token: `Authorization: Bearer` with `[:api :token]` or a token from `[:api :clients]`; while none is set, the endpoint is open."),
        },
        example={
            "ru": ("Каталог сервисов синхронизирует граф «Платформа — продакшен» патчами.\n\n"
                   "1. Шлёт патч выше с `id: deploy-2026-12-04-0042` → `200 {\"stored\": true, \"head\": 1241, …}`. Узел `Service:refund-worker` и ребро `writes` легли одним событием.\n"
                   "2. Ответ потерялся по таймауту; очередь доставила то же сообщение снова → `200 {\"stored\": false}`. Ничего не записано дважды.\n"
                   "3. Ошибка в коде: следующая синхронизация ушла с тем же id, но с `replicas: 3` → `409 id-reused`.\n"
                   "4. С `base: 1241` каталог шлёт новый патч, но за это время кто-то поправил граф на карте (head 1243) → `409 graph-moved` с `head: 1243`. Каталог перечитывает граф и решает заново.\n"
                   "5. Патч, где у одного из трёх узлов `replicas: 500`, отклонён целиком: `422 property-misfit`, два других узла тоже не записаны."),
            "de": ("Ein Dienstkatalog gleicht «Plattform — Produktion» per Patch ab.\n\n"
                   "1. Er sendet den Patch oben mit `id: deploy-2026-12-04-0042` → `200 {\"stored\": true, \"head\": 1241, …}`. Knoten `Service:refund-worker` und Kante `writes` sind ein Ereignis.\n"
                   "2. Die Antwort geht per Timeout verloren; die Queue liefert dieselbe Nachricht erneut → `200 {\"stored\": false}`. Nichts ist doppelt.\n"
                   "3. Ein Bug: der nächste Abgleich geht mit derselben id, aber `replicas: 3` hinaus → `409 id-reused`.\n"
                   "4. Mit `base: 1241` sendet der Katalog einen neuen Patch, doch inzwischen hat jemand auf der Karte bearbeitet (head 1243) → `409 graph-moved` mit `head: 1243`. Der Katalog liest neu und entscheidet erneut.\n"
                   "5. Ein Patch, in dem einer von drei Knoten `replicas: 500` hat, wird ganz abgelehnt: `422 property-misfit`, auch die beiden anderen Knoten sind nicht geschrieben."),
            "en": ("A service catalog keeps “Platform — production” in sync with patches.\n\n"
                   "1. It sends the patch above with `id: deploy-2026-12-04-0042` → `200 {\"stored\": true, \"head\": 1241, …}`. Node `Service:refund-worker` and the `writes` edge are one event.\n"
                   "2. The answer is lost to a timeout; the queue delivers the same message again → `200 {\"stored\": false}`. Nothing is written twice.\n"
                   "3. A bug: the next sync goes out with the same id but `replicas: 3` → `409 id-reused`.\n"
                   "4. With `base: 1241` the catalog sends a new patch, but meanwhile someone edited the graph on the map (head 1243) → `409 graph-moved` with `head: 1243`. The catalog re-reads and decides again.\n"
                   "5. A patch where one of three nodes has `replicas: 500` is refused whole: `422 property-misfit`, and the other two nodes are not written either."),
        },
        items=[
            sc(ru=("Потребитель очереди повторил `deploy-4711` после таймаута; первая копия, как выяснилось, была сохранена. Что ответит сервер?",
                   ["`409 id-reused`",
                    "`200 {\"stored\": true}`, и узлы записаны второй раз",
                    "`200 {\"stored\": false}`: узнан, ничего не записано",
                    "`422`: такие узлы уже есть"], 2),
               de=("Ein Queue-Consumer wiederholt `deploy-4711` nach einem Timeout; die erste Kopie war, wie sich zeigt, gespeichert. Was antwortet der Server?",
                   ["`409 id-reused`",
                    "`200 {\"stored\": true}`, und die Knoten stehen doppelt im Graphen",
                    "`200 {\"stored\": false}`: erkannt, nichts geschrieben",
                    "`422`: diese Knoten gibt es schon"], 2),
               en=("A queue consumer resends `deploy-4711` after a timeout; the first copy, it turns out, was stored. What does the server answer?",
                   ["`409 id-reused`",
                    "`200 {\"stored\": true}`, and the nodes are written a second time",
                    "`200 {\"stored\": false}`: recognised, nothing written",
                    "`422`: those nodes already exist"], 2)),
            sc(ru=("В патче три узла типа «Сервис»; у одного `replicas: 500` при объявленном максимуме 200. Что сохранится?",
                   ["Ничего: отказ целиком, `422 property-misfit`",
                    "Два верных узла; третий отклонён",
                    "Все три, а неверное значение будет помечено",
                    "Все три, но `replicas` у третьего отброшено"], 0),
               de=("Ein Patch hat drei Knoten vom Typ «Dienst»; einer hat `replicas: 500` bei deklariertem Maximum 200. Was wird gespeichert?",
                   ["Nichts: ganz abgelehnt, `422 property-misfit`",
                    "Die zwei richtigen Knoten; der dritte wird abgelehnt",
                    "Alle drei, der falsche Wert wird markiert",
                    "Alle drei, aber `replicas` des dritten wird verworfen"], 0),
               en=("A patch holds three Service nodes; one has `replicas: 500` where the declared maximum is 200. What is stored?",
                   ["Nothing: refused whole, `422 property-misfit`",
                    "The two valid nodes; the third is refused",
                    "All three, with the bad value marked for review",
                    "All three, but the third one's `replicas` is dropped"], 0)),
            sc(ru=("Что значит конец ребра `{\"type\": \"Service\", \"key\": \"checkout-api\"}`?",
                   ["Узел типа «Сервис» с названием «checkout-api»",
                    "Сервис, чей slug (идентичность) — checkout-api",
                    "Всегда новый узел типа «Сервис» с id checkout-api",
                    "Ничего: конец ребра — только id узла, такой откажут"], 1),
               de=("Was bedeutet das Kantenende `{\"type\": \"Service\", \"key\": \"checkout-api\"}`?",
                   ["Den Knoten vom Typ «Dienst» mit dem Titel „checkout-api“",
                    "Den Dienst, dessen slug (seine Identität) checkout-api ist",
                    "Immer einen neuen Dienst-Knoten mit der id checkout-api",
                    "Nichts: ein Kantenende muss eine Knoten-id sein, also Ablehnung"], 1),
               en=("What does the edge end `{\"type\": \"Service\", \"key\": \"checkout-api\"}` mean?",
                   ["The Service node whose title is “checkout-api”",
                    "The Service whose slug (its identity) is checkout-api",
                    "Always a new Service node with the id checkout-api",
                    "Nothing: an edge end must be a node id, so it is refused"], 1)),
        ],
    ),

    # 9 ------------------------------------------------------------------------
    dict(
        id="change-feed",
        kind=":procedure",
        requires=["patch-api"],
        source="src-install",
        title={"ru": "Лента изменений: /api/changes",
               "de": "Der Änderungs-Feed: /api/changes",
               "en": "The change feed: /api/changes"},
        definition={
            "ru": "`POST /api/changes` с `{graph, since}` отвечает, что изменилось после события `since`, в форме самого патча. Курсор потребителя — `head` из ответа.",
            "de": "`POST /api/changes` mit `{graph, since}` antwortet, was sich nach dem Ereignis `since` geändert hat, in der Form des Patches selbst. Der Cursor des Konsumenten ist das `head` der Antwort.",
            "en": "`POST /api/changes` with `{graph, since}` answers what changed after event `since`, in the patch's own shape. A consumer's cursor is the `head` of the answer.",
        },
        explain={
            "ru": ("Лента отвечает, что изменилось в графе после заданного числа событий — ваши изменения и чужие, — в той же форме, что и патч. Система, которая пишет, читает те же записи обратно."
                   "\n\n"
                   '  {"graph": "urn:acme:platform:prod", "since": 1241}\n'
                   '  → {"graph": "urn:acme:platform:prod", "since": 1241, "head": 1250, "more": false, "lastId": "…",\n'
                   '     "nodes": [{"id": "checkout-api", "type": "Service", "title": "API оформления заказа", "status": "accepted", "properties": {…}}],\n'
                   '     "edges": [{"from": "checkout-api", "relation": "calls", "to": "fraud-scoring", "status": "accepted"}],\n'
                   '     "removed": {"nodes": [], "edges": [{"from": "checkout-api", "relation": "calls", "to": "pricing-engine"}]}}'
                   "\n\nКаждый узел и ребро приходит один раз — таким, каков он сейчас, сколько бы раз ни менялся. В ленте узлы и связи между ними; материал и источники остаются делом приложения. `since: 0` читает весь граф."
                   "\n\n==Курсор — `head`.== Примените страницу, сохраните `head` и спрашивайте дальше с ним. Ответ несёт не больше 10 000 изменённых узлов и рёбер (`limit` просит меньше). При большем изменении `more` равно `true`: спрашивайте снова с этим `head`, пока не станет `false`; `lastId`, id последнего события, приходит на последней странице. Событие никогда не делится между страницами. Токен — тот же, что у `/api/patch`; удалённый граф — `410`."),
            "de": ("Der Feed sagt, was sich in einem Graphen nach einer bestimmten Ereigniszahl geändert hat — Ihre Änderungen und die der anderen —, in derselben Form wie der Patch. Das System, das schreibt, liest dieselben Datensätze zurück."
                   "\n\n"
                   '  {"graph": "urn:acme:platform:prod", "since": 1241}\n'
                   '  → {"graph": "urn:acme:platform:prod", "since": 1241, "head": 1250, "more": false, "lastId": "…",\n'
                   '     "nodes": [{"id": "checkout-api", "type": "Service", "title": "Checkout-API", "status": "accepted", "properties": {…}}],\n'
                   '     "edges": [{"from": "checkout-api", "relation": "calls", "to": "fraud-scoring", "status": "accepted"}],\n'
                   '     "removed": {"nodes": [], "edges": [{"from": "checkout-api", "relation": "calls", "to": "pricing-engine"}]}}'
                   "\n\nJeder Knoten und jede Kante kommt einmal — so, wie sie jetzt sind, egal wie oft sie sich änderten. Im Feed stehen Knoten und die Verknüpfungen zwischen ihnen; Material und Quellen bleiben Sache der App. `since: 0` liest den ganzen Graphen."
                   "\n\n==Der Cursor ist `head`.== Wenden Sie die Seite an, speichern Sie `head` und fragen Sie damit weiter. Eine Antwort trägt höchstens 10 000 geänderte Knoten und Kanten (`limit` bittet um weniger). Bei einer größeren Änderung ist `more` `true`: fragen Sie erneut ab diesem `head`, bis es `false` ist; `lastId`, die id des letzten Ereignisses, kommt auf der letzten Seite. Ein Ereignis wird nie auf Seiten verteilt. Token wie bei `/api/patch`; ein gelöschter Graph ergibt `410`."),
            "en": ("The feed answers what changed in a graph after a given event count — your changes and everyone else's — in the patch's own shape, so the system that writes reads the same records back."
                   "\n\n"
                   '  {"graph": "urn:acme:platform:prod", "since": 1241}\n'
                   '  → {"graph": "urn:acme:platform:prod", "since": 1241, "head": 1250, "more": false, "lastId": "…",\n'
                   '     "nodes": [{"id": "checkout-api", "type": "Service", "title": "Checkout API", "status": "accepted", "properties": {…}}],\n'
                   '     "edges": [{"from": "checkout-api", "relation": "calls", "to": "fraud-scoring", "status": "accepted"}],\n'
                   '     "removed": {"nodes": [], "edges": [{"from": "checkout-api", "relation": "calls", "to": "pricing-engine"}]}}'
                   "\n\nEach node and edge comes once, as it stands now, however often it changed. The feed holds nodes and the links between them; material and sources stay the app's. `since: 0` reads the whole graph."
                   "\n\n==The cursor is `head`.== Apply the page, store `head`, and ask again from it. One answer carries at most 10 000 changed nodes and edges (`limit` asks for fewer). On a bigger change `more` is `true`: ask again from that `head` until it is `false`; `lastId`, the last event's id, comes on that last page. An event is never split across pages. The token is `/api/patch`'s; a deleted graph answers `410`."),
        },
        example={
            "ru": ("Внутренний портал держит копию графа «Платформа — продакшен» и опрашивает ленту раз в минуту.\n\n"
                   "1. Первый запуск: `since: 0`. Приходит `more: true`, `head: 870` — портал применяет страницу, сохраняет 870, спрашивает с `since: 870`, и так до `more: false` на `head: 1241`.\n"
                   "2. Через минуту: `since: 1241` → `head: 1250`. checkout-api за это время меняли трижды — в ответе он один раз, с текущими `replicas`. Ребро «вызывает» от checkout-api к pricing-engine — в `removed.edges`.\n"
                   "3. Портал упал, применив страницу, но не сохранив 1250. После перезапуска он снова спрашивает с 1241 и получает те же записи такими, каковы они сейчас. Если он записывает их как upsert, ничего не потеряно и не задвоено."),
            "de": ("Ein internes Portal hält eine Kopie von «Plattform — Produktion» und fragt den Feed jede Minute ab.\n\n"
                   "1. Erster Lauf: `since: 0`. Es kommt `more: true`, `head: 870` — das Portal wendet die Seite an, speichert 870, fragt mit `since: 870` und so weiter bis `more: false` bei `head: 1241`.\n"
                   "2. Eine Minute später: `since: 1241` → `head: 1250`. checkout-api wurde dreimal geändert — in der Antwort steht es einmal, mit den aktuellen `replicas`. Die Kante „ruft auf“ von checkout-api zu pricing-engine steht in `removed.edges`.\n"
                   "3. Das Portal stürzt ab, nachdem es die Seite angewandt, aber 1250 noch nicht gespeichert hat. Nach dem Neustart fragt es wieder ab 1241 und bekommt dieselben Datensätze, wie sie jetzt sind. Schreibt es sie als Upsert, geht nichts verloren und nichts doppelt."),
            "en": ("An internal portal keeps a copy of “Platform — production” and polls the feed every minute.\n\n"
                   "1. First run: `since: 0`. It gets `more: true`, `head: 870` — the portal applies the page, stores 870, asks with `since: 870`, and so on until `more: false` at `head: 1241`.\n"
                   "2. A minute later: `since: 1241` → `head: 1250`. checkout-api changed three times meanwhile — the answer holds it once, with its current `replicas`. The edge “checkout-api calls pricing-engine” is in `removed.edges`.\n"
                   "3. The portal crashes after applying a page but before storing 1250. Restarted, it asks from 1241 again and gets the same records as they stand now. If it writes them as upserts, nothing is lost or doubled."),
        },
        items=[
            sc(ru=("Между `since: 1241` и текущим моментом checkout-api меняли трижды. Как он придёт в ленте?",
                   ["Три записи, по одной на изменение",
                    "Только первое изменение",
                    "Разница каждого изменения с прошлым",
                    "Один раз — таким, каков он сейчас"], 3),
               de=("Zwischen `since: 1241` und jetzt wurde checkout-api dreimal geändert. Wie erscheint es im Feed?",
                   ["Drei Einträge, einer je Änderung",
                    "Nur die erste Änderung",
                    "Der Unterschied jeder Änderung zur vorigen",
                    "Einmal — so, wie es jetzt ist"], 3),
               en=("Between `since: 1241` and now, checkout-api changed three times. How does it appear in the feed?",
                   ["Three entries, one per change",
                    "Only the first change",
                    "Each change's difference from the one before",
                    "Once — as it stands now"], 3)),
            sc(ru=("Ответ пришёл с `\"more\": true` и `\"head\": 9800`. Какой следующий запрос?",
                   ["Снова `since: 1241`, но с большим `limit`",
                    "`since: 9800`",
                    "Подождать, пока `more` станет `false`, и повторить тот же запрос",
                    "`since` = `lastId` из ответа"], 1),
               de=("Eine Antwort kommt mit `\"more\": true` und `\"head\": 9800`. Welche Anfrage folgt?",
                   ["Wieder `since: 1241`, aber mit größerem `limit`",
                    "`since: 9800`",
                    "Warten, bis `more` `false` wird, und dieselbe Anfrage wiederholen",
                    "`since` = `lastId` aus der Antwort"], 1),
               en=("An answer comes with `\"more\": true` and `\"head\": 9800`. What is the next request?",
                   ["`since: 1241` again, with a bigger `limit`",
                    "`since: 9800`",
                    "Wait until `more` turns `false`, then repeat the same request",
                    "`since` set to the answer's `lastId`"], 1)),
            sc(ru=("Потребитель упал после применения страницы, но до сохранения нового `head`, и перечитывает со старого `since`. Чем это грозит?",
                   ["Ничем при upsert: страница повторит записи как они есть",
                    "Лента откажет: старый `since` уже прочитан",
                    "Изменения этой страницы потеряются",
                    "Записи придут дважды и задвоятся при любом способе записи"], 0),
               de=("Ein Konsument stürzt ab, nachdem er eine Seite angewandt, aber das neue `head` noch nicht gespeichert hat, und liest ab dem alten `since` neu. Was droht?",
                   ["Nichts bei Upsert: die Seite wiederholt die Datensätze, wie sie sind",
                    "Der Feed lehnt ab: das alte `since` ist schon gelesen",
                    "Die Änderungen dieser Seite gehen verloren",
                    "Die Datensätze kommen doppelt und verdoppeln sich bei jeder Schreibweise"], 0),
               en=("A consumer crashed after applying a page but before storing the new `head`, and re-reads from the old `since`. What is the harm?",
                   ["None if it upserts: the page repeats records as they stand",
                    "The feed refuses: that `since` was already read",
                    "That page's changes are lost",
                    "The records come twice and double up however they are written"], 0)),
        ],
    ),

    # 10 -----------------------------------------------------------------------
    dict(
        id="mcp",
        kind=":definition",
        requires=["assistant-tools"],
        source="src-install",
        title={"ru": "MCP для агентов",
               "de": "MCP für Agenten",
               "en": "MCP for agents"},
        definition={
            "ru": "`POST /api/mcp` — MCP поверх HTTP над графами сервера: инструменты чтения всегда, `change` и `create-graph` — только с `[:mcp :writes]`. Отдельно есть stdio-сервер только для чтения.",
            "de": "`POST /api/mcp` ist MCP über HTTP auf den Graphen des Servers: Lesewerkzeuge immer, `change` und `create-graph` nur mit `[:mcp :writes]`. Daneben gibt es einen stdio-Server nur zum Lesen.",
            "en": "`POST /api/mcp` is MCP over HTTP on the server's graphs: read tools always, `change` and `create-graph` only with `[:mcp :writes]`. A separate stdio server only reads.",
        },
        explain={
            "ru": ("`POST /api/mcp` — MCP поверх HTTP: JSON-RPC с ответом обычным JSON (потока событий нет, `GET` — 405)."
                   "\n\n"
                   '  claude mcp add --transport http loretile https://your-host/api/mcp --header "Authorization: Bearer <token>"'
                   "\n\nПока не задан `[:mcp :token]` (или `[:mcp :clients]`), вход открыт всем, кто дотянулся до сервера; задан — нужен Bearer (`[:mcp :open] false` требует его всегда). Инструменты чтения: сначала `list-graphs`, потом на URN графа `describe-ontology` — ==вызывайте его первым: типы, связи, поля каждого типа и что в них обязательно==, — затем `search-nodes`, `open-node`, `list-nodes`, `list-edges`, `find-cycles`, `check-model`, `check-cqs`, `validate-json`, `get-schema`, обход `expand-node`, `find-paths`, `select-nodes` и закреплённые виды `list-views`, `open-view`."
                   "\n\nИнструменты записи `change` (патч: узлы, рёбра, удаления) и `create-graph` появляются только при `[:mcp :writes] true`. Запись — это `change` через тот же guard, что и любая правка; автор — «mcp» или имя агента из `[:mcp :clients]`; каждый вызов получает собственный id запроса. Успех: «Stored in urn:…: the graph has N events.» Отказ: «Refused, nothing stored: property-misfit …» с подробностями."
                   "\n\nstdio-сервер (`make mcp`, затем `node out/mcp.js /path/to/log.edn [--sources папка]`) читает один экспортированный log.edn: только инструменты чтения, записи нет вовсе; с `--sources` добавляются `read-source` и `search-sources`."),
            "de": ("`POST /api/mcp` ist MCP über HTTP: JSON-RPC, beantwortet als einfaches JSON (kein Ereignisstrom, `GET` ergibt 405)."
                   "\n\n"
                   '  claude mcp add --transport http loretile https://your-host/api/mcp --header "Authorization: Bearer <token>"'
                   "\n\nSolange kein `[:mcp :token]` (oder `[:mcp :clients]`) gesetzt ist, steht der Eingang jedem offen, der den Server erreicht; ist einer gesetzt, braucht es den Bearer (`[:mcp :open] false` verlangt ihn immer). Lesewerkzeuge: zuerst `list-graphs`, dann auf der URN eines Graphen `describe-ontology` — ==rufen Sie es zuerst auf: Typen, Beziehungen, die Felder jedes Typs und was davon Pflicht ist== —, dann `search-nodes`, `open-node`, `list-nodes`, `list-edges`, `find-cycles`, `check-model`, `check-cqs`, `validate-json`, `get-schema`, zum Durchlaufen `expand-node`, `find-paths`, `select-nodes` und die angehefteten Ansichten `list-views`, `open-view`."
                   "\n\nDie Schreibwerkzeuge `change` (ein Patch: Knoten, Kanten, Entfernungen) und `create-graph` gibt es nur mit `[:mcp :writes] true`. Ein Schreibvorgang ist ein `change` durch denselben Guard wie jede Bearbeitung; Autor ist «mcp» oder der Name des Agenten aus `[:mcp :clients]`; jeder Aufruf bekommt eine eigene Anfrage-id. Erfolg: «Stored in urn:…: the graph has N events.» Ablehnung: «Refused, nothing stored: property-misfit …» mit Details."
                   "\n\nDer stdio-Server (`make mcp`, dann `node out/mcp.js /path/to/log.edn [--sources Ordner]`) liest ein exportiertes log.edn: nur Lesewerkzeuge, gar kein Schreiben; mit `--sources` kommen `read-source` und `search-sources` hinzu."),
            "en": ("`POST /api/mcp` is MCP over HTTP: JSON-RPC answered in plain JSON (no event stream; `GET` is 405)."
                   "\n\n"
                   '  claude mcp add --transport http loretile https://your-host/api/mcp --header "Authorization: Bearer <token>"'
                   "\n\nWhile no `[:mcp :token]` (or `[:mcp :clients]`) is set, it is open to anyone who reaches the server; set one and the Bearer is required (`[:mcp :open] false` asks for it always). Read tools: `list-graphs` first, then on a graph's URN `describe-ontology` — ==call it first: types, relations, every type's fields and which are required== — then `search-nodes`, `open-node`, `list-nodes`, `list-edges`, `find-cycles`, `check-model`, `check-cqs`, `validate-json`, `get-schema`, traversal with `expand-node`, `find-paths`, `select-nodes`, and the pinned views `list-views`, `open-view`."
                   "\n\nThe write tools `change` (a patch: nodes, edges, removals) and `create-graph` are offered only with `[:mcp :writes] true`. A write is a `change` through the same guard as any edit, recorded as “mcp” or the agent's name from `[:mcp :clients]`; each call gets a request id of its own. Stored: “Stored in urn:…: the graph has N events.” Refused: “Refused, nothing stored: property-misfit …” with the detail."
                   "\n\nThe stdio server (`make mcp`, then `node out/mcp.js /path/to/log.edn [--sources folder]`) reads one exported log.edn: read tools only, no write tool at all; with `--sources` it adds `read-source` and `search-sources`."),
        },
        example={
            "ru": ("Агент разработчика подключён к серверу, `[:mcp :writes] true`.\n\n"
                   "1. `list-graphs` → среди прочих `urn:acme:platform:prod — Платформа — продакшен [ontology: urn:acme:ontology:platform]`.\n"
                   "2. `describe-ontology` на этом URN: «Сервис» (`Service`) опознаётся по slug, tier обязателен и бывает critical, standard или experimental.\n"
                   "3. `search-nodes` «плат», потом `open-node` payment-service.\n"
                   "4. `change`: payment-service, `replicas: 10` → «Stored in urn:acme:platform:prod: the graph has … events.» Автор события — «mcp».\n"
                   "5. `change`: payment-service, `tier: \"gold\"` → «Refused, nothing stored: property-misfit …» — значения нет в enum, граф не изменился."),
            "de": ("Ein Entwickler-Agent ist mit dem Server verbunden, `[:mcp :writes] true`.\n\n"
                   "1. `list-graphs` → unter anderem `urn:acme:platform:prod — Plattform — Produktion [ontology: urn:acme:ontology:platform]`.\n"
                   "2. `describe-ontology` auf dieser URN: ein «Dienst» (`Service`) wird über slug identifiziert, tier ist Pflicht und ist critical, standard oder experimental.\n"
                   "3. `search-nodes` „zahl“, dann `open-node` payment-service.\n"
                   "4. `change`: payment-service, `replicas: 10` → «Stored in urn:acme:platform:prod: the graph has … events.» Autor des Ereignisses: «mcp».\n"
                   "5. `change`: payment-service, `tier: \"gold\"` → «Refused, nothing stored: property-misfit …» — der Wert steht nicht im Enum, der Graph bleibt unverändert."),
            "en": ("A developer's agent is connected to the server, `[:mcp :writes] true`.\n\n"
                   "1. `list-graphs` → among others `urn:acme:platform:prod — Platform — production [ontology: urn:acme:ontology:platform]`.\n"
                   "2. `describe-ontology` on that URN: a Service is identified by slug; tier is required and is critical, standard or experimental.\n"
                   "3. `search-nodes` “payments”, then `open-node` payment-service.\n"
                   "4. `change`: payment-service, `replicas: 10` → “Stored in urn:acme:platform:prod: the graph has … events.” The event's author is “mcp”.\n"
                   "5. `change`: payment-service, `tier: \"gold\"` → “Refused, nothing stored: property-misfit …” — the value is not in the enum; the graph is unchanged."),
        },
        items=[
            sc(ru=("Оператор задал `[:mcp :token]`, а `[:mcp :writes]` не трогал. Что увидит агент в списке инструментов?",
                   ["Все инструменты; запись откажет при вызове",
                    "Только чтение; ни `change`, ни `create-graph`",
                    "Ничего, пока не включена запись",
                    "Запись только в графах моделей, чтение везде"], 1),
               de=("Der Betreiber hat `[:mcp :token]` gesetzt, `[:mcp :writes]` aber nicht angerührt. Was sieht der Agent in der Werkzeugliste?",
                   ["Alle Werkzeuge; Schreiben scheitert beim Aufruf",
                    "Nur Lesen; weder `change` noch `create-graph`",
                    "Nichts, bis Schreiben eingeschaltet ist",
                    "Schreiben nur in Modell-Graphen"], 1),
               en=("The operator set `[:mcp :token]` and left `[:mcp :writes]` alone. What does the agent see in its tool list?",
                   ["Every tool; a write is refused when it is called",
                    "Read tools only; no `change`, no `create-graph`",
                    "Nothing until writes are turned on",
                    "Writes in model graphs only"], 1)),
            sc(ru=("Агент впервые видит граф и должен добавить в него узлы. С чего ему начать?",
                   ["С `describe-ontology`: типы, связи, обязательные поля",
                    "С `change` с пробным узлом — отказ покажет правила",
                    "С `list-nodes`: по существующим узлам видно всё нужное",
                    "С `create-graph`, чтобы проверить права"], 0),
               de=("Ein Agent sieht einen Graphen zum ersten Mal und soll Knoten hinzufügen. Womit beginnt er?",
                   ["Mit `describe-ontology`: Typen, Beziehungen, Pflichtfelder",
                    "Mit einem `change` mit Probeknoten — die Ablehnung zeigt die Regeln",
                    "Mit `list-nodes`: an den vorhandenen Knoten sieht man alles Nötige",
                    "Mit `create-graph`, um die Rechte zu prüfen"], 0),
               en=("An agent sees a graph for the first time and has to add nodes to it. Where should it start?",
                   ["`describe-ontology`: types, relations, required fields",
                    "A `change` with a trial node — the refusal shows the rules",
                    "`list-nodes`: the existing nodes show all it needs",
                    "`create-graph`, to check its rights"], 0)),
            sc(ru=("Чем stdio-сервер (`make mcp`) отличается от `/api/mcp`?",
                   ["Он записывает изменения обратно в экспортированный log.edn",
                    "Это тот же сервер, только без токена",
                    "Он читает экспортированный log.edn, инструментов записи нет",
                    "Он работает только рядом с запущенным сервером Loretile"], 2),
               de=("Worin unterscheidet sich der stdio-Server (`make mcp`) von `/api/mcp`?",
                   ["Er schreibt Änderungen zurück in die exportierte log.edn-Datei",
                    "Es ist derselbe Server, nur ohne Token",
                    "Er liest ein exportiertes log.edn und hat kein Schreibwerkzeug",
                    "Er läuft nur neben einem laufenden Loretile-Server"], 2),
               en=("How does the stdio server (`make mcp`) differ from `/api/mcp`?",
                   ["It writes changes back into the exported log.edn file",
                    "It is the same server, only without a token",
                    "It reads an exported log.edn and has no write tool",
                    "It runs only next to a running Loretile server"], 2)),
        ],
    ),

    # 11 -----------------------------------------------------------------------
    dict(
        id="validation-practice",
        kind=":procedure",
        requires=["patch-api"],
        source="src-install",
        title={"ru": "Проверка на практике",
               "de": "Prüfen in der Praxis",
               "en": "Validation in practice"},
        definition={
            "ru": "Интеграция проверяет данные до записи: локально по JSON Schema, потом `POST /api/validate`, потом `POST /api/patch`; отказ `422` читают, исправляют и шлют снова с тем же id.",
            "de": "Eine Integration prüft Daten vor dem Schreiben: lokal gegen das JSON Schema, dann `POST /api/validate`, dann `POST /api/patch`; eine `422` wird gelesen, korrigiert und mit derselben id erneut gesendet.",
            "en": "An integration checks data before writing: locally against the JSON Schema, then `POST /api/validate`, then `POST /api/patch`; a `422` is read, fixed and sent again with the same id.",
        },
        explain={
            "ru": ("Конвейер деплоя присылает каждый релиз патчем. Рабочий порядок — четыре шага."
                   "\n\n1. Один раз взять схему: `POST /api/schema {\"graph\": \"urn:acme:platform:prod\"}`. Хранить вместе с `x-version`; перед пакетом слать `\"version\"` — пока модель не менялась, ответ `{\"unchanged\": true, …}`.\n"
                   "2. Проверить локально любым валидатором draft 2020-12. Он ловит форму, типы, виды полей, границы, шаблоны, enum, а для концов вида `{\"type\", \"key\"}` — ещё домен и диапазон связи.\n"
                   "3. `POST /api/validate` с патчем как есть (`id` и `mode` принимаются; `base`, `remove`, `set`, `create` — нет). Сервер прогоняет ту же проверку, что и запись, и отвечает о КАЖДОЙ проблеме каждого элемента — включая то, что знает только граф: новый ли узел (тогда нужны `title` и обязательные поля), существуют ли концы, занята ли идентичность, максимум связей, цикл. Недобор минимума связей приходит в `gaps` и отказом не считается.\n"
                   "4. `POST /api/patch`."
                   "\n\nОтвет `422` называет несоответствия: `{\"error\": \"property-misfit\", \"detail\": [[id узла, тип, {поле: [причины]}]], \"event\": ваш id}`. Ничего не сохранено, поэтому ==после исправления шлите с тем же `id`==: он свободен, и потерянный ответ потом всё равно узнается. В очереди `422`, `400`, `409 id-reused` и `410` идут в очередь недоставленных — повтор не поможет; `5xx` и сетевые ошибки повторяют."),
            "de": ("Eine Deploy-Pipeline schickt jedes Release als Patch. Der Ablauf hat vier Schritte."
                   "\n\n1. Einmal das Schema holen: `POST /api/schema {\"graph\": \"urn:acme:platform:prod\"}`. Mit seiner `x-version` aufbewahren; vor einem Stapel `\"version\"` senden — solange das Modell gleich ist, kommt `{\"unchanged\": true, …}`.\n"
                   "2. Lokal prüfen, mit jedem Validator für Draft 2020-12. Er fängt die Form, Typen, Feldarten, Grenzen, Muster, Enums und für Enden der Form `{\"type\", \"key\"}` auch Domain und Range der Beziehung.\n"
                   "3. `POST /api/validate` mit dem Patch, wie er ist (`id` und `mode` werden angenommen; `base`, `remove`, `set`, `create` nicht). Der Server führt dieselbe Prüfung aus wie ein Schreibvorgang und meldet JEDES Problem jedes Elements — auch was nur der Graph weiß: ist der Knoten neu (dann braucht er `title` und die Pflichtfelder), gibt es die Enden, ist eine Identität vergeben, ein Verknüpfungsmaximum, ein Zyklus. Ein nicht erreichtes Minimum kommt in `gaps` und ist keine Ablehnung.\n"
                   "4. `POST /api/patch`."
                   "\n\nEine `422` nennt die Abweichungen: `{\"error\": \"property-misfit\", \"detail\": [[Knoten-id, Typ, {Feld: [Gründe]}]], \"event\": Ihre id}`. Nichts wurde gespeichert, darum ==nach der Korrektur mit derselben `id` senden==: sie ist frei, und eine später verlorene Antwort wird trotzdem erkannt. In einer Queue gehen `422`, `400`, `409 id-reused` und `410` in die Dead-Letter-Queue — Wiederholen hilft nicht; `5xx` und Netzfehler werden wiederholt."),
            "en": ("A deploy pipeline sends each release as a patch. The workflow has four steps."
                   "\n\n1. Fetch the schema once: `POST /api/schema {\"graph\": \"urn:acme:platform:prod\"}`. Keep it with its `x-version`; before a batch send `\"version\"` — while the model is unchanged the answer is `{\"unchanged\": true, …}`.\n"
                   "2. Validate locally with any draft 2020-12 validator. It catches the shape, the types, field kinds, limits, patterns, enums, and for ends named `{\"type\", \"key\"}` the relation's domain and range.\n"
                   "3. `POST /api/validate` with the patch as it is (`id` and `mode` are taken; `base`, `remove`, `set`, `create` are not). The server runs the very check a write meets and answers EVERY problem of every item — including what only the graph knows: is the node new (then it needs `title` and its required fields), do the ends exist, is an identity taken, a link maximum, a cycle. A link minimum not met comes back in `gaps`, never as a refusal.\n"
                   "4. `POST /api/patch`."
                   "\n\nA `422` names the misfits: `{\"error\": \"property-misfit\", \"detail\": [[node id, type, {field: [reasons]}]], \"event\": your id}`. Nothing was stored, so ==after the fix, send it again with the same `id`==: it is still free, and a lost answer later is still recognised. In a queue, `422`, `400`, `409 id-reused` and `410` go to a dead-letter queue — a retry cannot help; `5xx` and network errors are retried."),
        },
        example={
            "ru": ("Конвейер собирает патч релиза:\n\n"
                   '  {"graph": "urn:acme:platform:prod", "id": "deploy-checkout-2-15",\n'
                   '   "nodes": [{"id": "rel-checkout-2-15", "type": "Release", "title": "Checkout 2.15",\n'
                   '              "properties": {"version": "2.15.0", "date": "2026-12-04T09:00:00Z"}}],\n'
                   '   "edges": [{"from": "rel-checkout-2-15", "relation": "ships", "to": {"type": "Service", "key": "checkout-api"}}]}'
                   "\n\n1. Локально (Python, jsonschema): `$.nodes[0].properties.version '2.15.0' does not match '^v[0-9]{1,3}…'`.\n"
                   "2. Допустим, локальную проверку пропустили. `/api/validate` отвечает `\"ok\": false` и для `nodes[0]`: `{\"field\": \"version\", \"rule\": \"pattern\", \"value\": \"2.15.0\", \"message\": \"should match ^v…\"}`.\n"
                   "3. Пропустили и это — `/api/patch` отвечает `422`, `\"error\": \"property-misfit\"`, в `detail` — `[\"rel-checkout-2-15\", \"Release\", {\"version\": [\"should match ^v…\"]}]`, `\"event\": \"deploy-checkout-2-15\"`. Ничего не записано.\n"
                   "4. Исправили на `v2.15.0`, отправили с тем же id → `200 {\"stored\": true}`. Повтор после таймаута → `{\"stored\": false}`."),
            "de": ("Die Pipeline baut den Patch eines Releases:\n\n"
                   '  {"graph": "urn:acme:platform:prod", "id": "deploy-checkout-2-15",\n'
                   '   "nodes": [{"id": "rel-checkout-2-15", "type": "Release", "title": "Checkout 2.15",\n'
                   '              "properties": {"version": "2.15.0", "date": "2026-12-04T09:00:00Z"}}],\n'
                   '   "edges": [{"from": "rel-checkout-2-15", "relation": "ships", "to": {"type": "Service", "key": "checkout-api"}}]}'
                   "\n\n1. Lokal (Python, jsonschema): `$.nodes[0].properties.version '2.15.0' does not match '^v[0-9]{1,3}…'`.\n"
                   "2. Angenommen, die lokale Prüfung fehlt. `/api/validate` antwortet `\"ok\": false` und für `nodes[0]`: `{\"field\": \"version\", \"rule\": \"pattern\", \"value\": \"2.15.0\", \"message\": \"should match ^v…\"}`.\n"
                   "3. Auch das übersprungen — `/api/patch` antwortet `422`, `\"error\": \"property-misfit\"`, in `detail` steht `[\"rel-checkout-2-15\", \"Release\", {\"version\": [\"should match ^v…\"]}]`, `\"event\": \"deploy-checkout-2-15\"`. Nichts geschrieben.\n"
                   "4. Auf `v2.15.0` korrigiert, mit derselben id gesendet → `200 {\"stored\": true}`. Wiederholung nach Timeout → `{\"stored\": false}`."),
            "en": ("The pipeline builds a release's patch:\n\n"
                   '  {"graph": "urn:acme:platform:prod", "id": "deploy-checkout-2-15",\n'
                   '   "nodes": [{"id": "rel-checkout-2-15", "type": "Release", "title": "Checkout 2.15",\n'
                   '              "properties": {"version": "2.15.0", "date": "2026-12-04T09:00:00Z"}}],\n'
                   '   "edges": [{"from": "rel-checkout-2-15", "relation": "ships", "to": {"type": "Service", "key": "checkout-api"}}]}'
                   "\n\n1. Locally (Python, jsonschema): `$.nodes[0].properties.version '2.15.0' does not match '^v[0-9]{1,3}…'`.\n"
                   "2. Say the local check was skipped. `/api/validate` answers `\"ok\": false` and for `nodes[0]`: `{\"field\": \"version\", \"rule\": \"pattern\", \"value\": \"2.15.0\", \"message\": \"should match ^v…\"}`.\n"
                   "3. Skipped too — `/api/patch` answers `422`, `\"error\": \"property-misfit\"`, with `[\"rel-checkout-2-15\", \"Release\", {\"version\": [\"should match ^v…\"]}]` in `detail` and `\"event\": \"deploy-checkout-2-15\"`. Nothing written.\n"
                   "4. Fixed to `v2.15.0`, sent with the same id → `200 {\"stored\": true}`. A resend after a timeout → `{\"stored\": false}`."),
        },
        items=[
            sc(ru=("Локальная JSON Schema пропустила патч, а `/api/validate` вернул `unknown-node` для конца ребра с id `checkout-svc`. Почему схема этого не поймала?",
                   ["Схема устарела: её надо скачать заново",
                    "Схема не видит, какие узлы есть в графе",
                    "Ошибка валидатора: схема проверяет и id",
                    "Концы-id не проверяются нигде, это ложная тревога"], 1),
               de=("Das lokale JSON Schema ließ den Patch durch, aber `/api/validate` meldet `unknown-node` für ein Kantenende mit der id `checkout-svc`. Warum hat das Schema das nicht gefangen?",
                   ["Das Schema ist veraltet und muss neu geholt werden",
                    "Das Schema sieht nicht, welche Knoten der Graph hat",
                    "Ein Validator-Fehler: das Schema prüft auch ids",
                    "Enden als id prüft niemand, ein Fehlalarm"], 1),
               en=("The local JSON Schema passed the patch, but `/api/validate` reports `unknown-node` for an edge end with the id `checkout-svc`. Why did the schema not catch it?",
                   ["The schema is stale and must be fetched again",
                    "The schema cannot see which nodes exist in the graph",
                    "A validator bug: the schema checks ids too",
                    "Ends given as ids are checked nowhere; a false alarm"], 1)),
            sc(ru=("Патч отклонён: `422 property-misfit`. С каким id слать исправленный?",
                   ["С новым: отклонённый id «сгорел» и больше не годится",
                    "С тем же и полем `\"retry\": true`",
                    "С любым: id необязателен при повторе",
                    "С тем же: ничего не сохранено, id ещё свободен"], 3),
               de=("Ein Patch wurde abgelehnt: `422 property-misfit`. Mit welcher id senden Sie den korrigierten?",
                   ["Mit einer neuen: eine abgelehnte id ist „verbrannt“ und unbrauchbar",
                    "Mit derselben und dem Feld `\"retry\": true`",
                    "Mit irgendeiner: bei Wiederholung ist die id optional",
                    "Mit derselben: nichts gespeichert, die id ist noch frei"], 3),
               en=("A patch was refused: `422 property-misfit`. Which id do you send the fixed one with?",
                   ["A new one: a refused id is burned and cannot be reused",
                    "The same, with a `\"retry\": true` field",
                    "Any: an id is optional on a retry",
                    "The same: nothing was stored, so the id is still free"], 3)),
            sc(ru=("Потребитель очереди получил на сообщение `422`. Что с ним делать?",
                   ["Повторять с нарастающей паузой, пока не пройдёт",
                    "Убрать `base` и отправить снова",
                    "В очередь недоставленных: повтор не поможет",
                    "Подтвердить как сохранённое"], 2),
               de=("Ein Queue-Consumer bekommt auf eine Nachricht `422`. Was tut er damit?",
                   ["Mit wachsender Pause wiederholen, bis es durchgeht",
                    "`base` entfernen und erneut senden",
                    "In die Dead-Letter-Queue: Wiederholen hilft nicht",
                    "Als gespeichert bestätigen"], 2),
               en=("A queue consumer gets `422` for a message. What does it do with it?",
                   ["Retry with growing backoff until it goes through",
                    "Drop `base` and send it again",
                    "Dead-letter it: a retry cannot help",
                    "Acknowledge it as stored"], 2)),
        ],
    ),
]
