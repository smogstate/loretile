"""Course «Loretile for your team», part 3 «Graphs», B: the assistant (documents
into cards, «/» and «@», how it looks things up, views by talking, what it may
and may not do), the history of changes, the graph on a date, and «reviewed».
Written for a team lead: what a person sees and does in the app, nothing of how
it is run. Content only — build_courses.py turns it into the demo course."""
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
            "ru": ("Ассистент — чат рядом с картой. Приложите PDF, файл Word, сохранённую веб-страницу, .md или .txt (или вставьте текст). В графе данных файл сначала приходит карточкой «Что сделать с «…»?»: «Добавить его содержимое в этот граф» (выбрано сразу), «Извлечь из него онтологию», иногда ещё «Добавить его типы в онтологию этого графа». Карточка говорит, насколько длинный документ и какую часть дневного лимита ассистента займёт чтение. «Продолжить» — и ассистент читает документ по частям."
                   "\n\nНайденное приходит КАРТОЧКАМИ: узел, связь, черновик материала. ==Ничего не попадает в граф, пока вы не нажали «Принять» на карточке.== «Отклонить» убирает её. «Принять все темы ({n})» и «Принять все связи ({n})» берут всё разом, но откладывают карточки, похожие на дубликат или на вывод ИИ-модели: рядом написано «… — посмотрите сами: похоже на дубликат или вывод»."
                   "\n\nЧтение идёт в два шага. Сначала ИИ-модель предлагает узлы. Потом пары-кандидаты для связей подбирает сам Loretile, а не ИИ-модель: два узла упомянуты по порядку, один назван в определении другого, соседние шаги одного нумерованного списка, оба в одном предложении. Пару, которую не соединяет ни одна связь онтологии графа, Loretile отбрасывает. ИИ-модель только оценивает эти пары — свободно рисовать связи по тексту она не может. Карточка связи показывает причину после «Подсказка: »."
                   "\n\nКарточки следуют онтологии графа. Карточка узла показывает поля его типа формой; пока обязательное поле пусто, на ней написано «Не хватает обязательных полей: … — заполните, чтобы принять.», и кнопки «Принять» нет. Если открыт граф онтологии, тот же вход читает документ как карточки типов и связей."),
            "de": ("Der Assistent ist der Chat neben der Karte. Hängen Sie ein PDF, eine Word-Datei, eine gespeicherte Webseite, eine .md- oder .txt-Datei an (oder fügen Sie Text ein). In einem Datengraphen kommt die Datei zuerst als Karte «Was soll mit „…“ geschehen?»: «Seinen Inhalt in diesen Graphen aufnehmen» (vorausgewählt), «Eine Ontologie daraus gewinnen», manchmal auch «Seine Typen in die Ontologie dieses Graphen aufnehmen». Die Karte sagt, wie lang das Dokument ist und welchen Teil des Tageslimits des Assistenten das Lesen braucht. «Weiter» — und der Assistent liest das Dokument in Teilen."
                   "\n\nWas er findet, kommt als KARTEN zurück: ein Knoten, eine Verknüpfung, ein Materialentwurf. ==Nichts kommt in den Graphen, bevor Sie auf einer Karte «Annehmen» drücken.== «Verwerfen» entfernt sie. «Alle Themen annehmen ({n})» und «Alle Verknüpfungen annehmen ({n})» nehmen alles auf einmal, halten aber Karten zurück, die nach Duplikat oder Schlussfolgerung aussehen: daneben steht «… — selbst prüfen: mögliches Duplikat oder Schlussfolgerung»."
                   "\n\nDas Lesen hat zwei Schritte. Zuerst schlägt das KI-Modell die Knoten vor. Dann wählt Loretile selbst — nicht das KI-Modell — Kandidatenpaare für Verknüpfungen: zwei Knoten der Reihe nach erwähnt, einer in der Definition des anderen genannt, benachbarte Schritte einer nummerierten Liste, beide im selben Satz. Ein Paar, das keine Beziehung in der Ontologie des Graphen verbinden kann, fällt weg. Das KI-Modell beurteilt nur diese Paare; frei Verknüpfungen über den Text ziehen kann es nicht. Die Verknüpfungskarte nennt den Grund nach «Hinweis: »."
                   "\n\nDie Karten folgen der Ontologie des Graphen. Eine Knotenkarte zeigt die Felder ihres Typs als Formular; solange ein Pflichtfeld leer ist, steht dort «Es fehlen Pflichtfelder: … — ausfüllen, um anzunehmen.», und «Annehmen» fehlt. Ist ein Ontologie-Graph offen, liest derselbe Eingang das Dokument als Typ- und Beziehungskarten."),
            "en": ("The assistant is the chat beside the map. Attach a PDF, a Word file, a saved web page, a .md or a .txt file (or paste text). In a data graph the file first comes as a card, “What should I do with \"…\"?”: “Add its content to this graph” (already chosen), “Extract an ontology from it”, and sometimes “Add its types to this graph's ontology”. The card says how long the document is and how much of the assistant's daily limit reading it will take. “Continue”, and the assistant reads the document part by part."
                   "\n\nWhat it finds comes back as CARDS: a node, a link, a draft of material. ==Nothing enters the graph until you press “Accept” on a card.== “Discard” drops one. “Accept all topics ({n})” and “Accept all links ({n})” take them in one tap, but hold back the cards that look like a duplicate or an inference: beside them it says “… to check yourself: a possible duplicate or an inference”."
                   "\n\nThe reading has two steps. First the AI model proposes the nodes. Then Loretile itself, not the AI model, picks candidate pairs for links: two nodes mentioned in order, one named in the other's definition, adjacent steps of one numbered list, both in one sentence. A pair that no relation of the graph's ontology can join is dropped. The AI model only judges these pairs; it cannot draw links freely over the text. A link card shows the reason after “Hint:”."
                   "\n\nThe cards follow the graph's ontology. A node card shows its type's fields as a form; while a required field is empty it says “Required fields missing: … — fill them in to accept.”, and “Accept” is not there. With an ontology graph open, the same door reads the document as type and relation cards."),
        },
        example={
            "ru": ("Открыт граф «Платформа — продакшен». Вы прикладываете регламент команды платежей; в карточке «Что сделать с «…»?» уже выбрано «Добавить его содержимое в этот граф» — «Продолжить». В регламенте сказано: «Сервис возвратов пишет возвраты в базу платежей».\n\n"
                   "1. ИИ-модель предлагает узел типа «Сервис» — «Сервис возвратов». На карточке — форма полей «Сервиса» и строка «Не хватает обязательных полей: Слаг, Насколько плох простой — заполните, чтобы принять.» Кнопки «Принять» нет.\n"
                   "2. Вы вписываете в «Слаг» refund-service и выбираете в «Насколько плох простой» «Критичный». Карточка подходит типу — «Принять» появилась. Нажали: узел в графе.\n"
                   "3. Loretile видит, что «Сервис возвратов» и «База платежей» названы в одном предложении, и спрашивает ИИ-модель про эту пару. Приходит карточка «Сервис возвратов —пишет в→ База платежей», внизу «Подсказка: оба названы в одном предложении».\n"
                   "4. Вы принимаете и её. Пару «Сервис возвратов — События заказов» Loretile не предложил: в тексте нет сигнала, а ИИ-модель сама связей не придумывает."),
            "de": ("Offen ist der Graph «Plattform — Produktion». Sie hängen das Runbook des Payments-Teams an; in der Karte «Was soll mit „…“ geschehen?» ist «Seinen Inhalt in diesen Graphen aufnehmen» schon gewählt — «Weiter». Im Runbook steht: „Der Erstattungsdienst schreibt Erstattungen in die Zahlungsdatenbank“.\n\n"
                   "1. Das KI-Modell schlägt einen Knoten vom Typ «Dienst» vor: «Erstattungsdienst». Die Karte zeigt das Formular der Dienst-Felder und «Es fehlen Pflichtfelder: Slug, Wie schlimm ein Ausfall ist — ausfüllen, um anzunehmen.» «Annehmen» fehlt.\n"
                   "2. Sie tragen bei «Slug» refund-service ein und wählen bei «Wie schlimm ein Ausfall ist» «Kritisch». Jetzt passt die Karte zum Typ — «Annehmen» erscheint. Ein Klick, und der Knoten ist im Graphen.\n"
                   "3. Loretile sieht «Erstattungsdienst» und «Zahlungsdatenbank» im selben Satz und fragt das KI-Modell nach diesem Paar. Es kommt die Karte «Erstattungsdienst —schreibt in→ Zahlungsdatenbank», darunter «Hinweis: beide im selben Satz genannt».\n"
                   "4. Sie nehmen auch sie an. Das Paar Erstattungsdienst — Bestellereignisse schlägt Loretile nicht vor: im Text gibt es kein Signal, und das KI-Modell erfindet keine Verknüpfungen."),
            "en": ("“Platform — production” is open. You attach the payments team's runbook; in the “What should I do with \"…\"?” card “Add its content to this graph” is already chosen, so you press “Continue”. The runbook says: “The refund service writes refunds to the payments database”.\n\n"
                   "1. The AI model proposes a Service node, “Refund service”. The card shows the Service fields as a form and “Required fields missing: Slug, How bad an outage is — fill them in to accept.” There is no “Accept”.\n"
                   "2. You type refund-service into “Slug” and pick “Critical” for “How bad an outage is”. The card now fits its type and “Accept” appears. One tap, and the node is in the graph.\n"
                   "3. Loretile sees “Refund service” and “Payments database” in one sentence and asks the AI model about that pair. A card arrives: “Refund service —writes to→ Payments database”, with “Hint: both named in one sentence”.\n"
                   "4. You accept it too. Loretile never offered Refund service — Order events: the text gives no signal for it, and the AI model does not invent links."),
        },
        items=[
            sc(ru=("Вы приложили 40-страничный документ к графу «Платформа — продакшен». Ассистент выдал 25 карточек узлов и 30 карточек связей. Вы закрыли вкладку, не тронув ни одной. Что изменилось в графе?",
                   ["Ничего: в граф пишет только принятая карточка",
                    "Появились 25 узлов со статусом предложения",
                    "Узлы и связи сохранены как черновики графа",
                    "Узлы записаны, связи ждут подтверждения"], 0),
               de=("Sie haben ein 40-seitiges Dokument an «Plattform — Produktion» angehängt. Der Assistent liefert 25 Knotenkarten und 30 Verknüpfungskarten. Sie schließen den Tab, ohne eine anzurühren. Was hat sich im Graphen geändert?",
                   ["Nichts: nur eine angenommene Karte schreibt etwas",
                    "25 Knoten sind als Vorschläge hinzugekommen",
                    "Knoten und Verknüpfungen liegen als Entwürfe im Graphen",
                    "Die Knoten sind geschrieben, die Verknüpfungen warten"], 0),
               en=("You attached a 40-page document to “Platform — production”. The assistant gave 25 node cards and 30 link cards. You close the tab without touching any. What changed in the graph?",
                   ["Nothing: only an accepted card writes to the graph",
                    "25 nodes were added with the status of proposals",
                    "Nodes and links were kept as drafts in the graph",
                    "The nodes were written; the links wait for approval"], 0)),
            sc(ru=("Откуда берутся пары узлов, о связи которых ИИ-модель высказывается при чтении документа?",
                   ["ИИ-модель читает весь текст и перечисляет все связи, какие видит",
                    "Онтология графа перечисляет допустимые пары, и все они записываются",
                    "Loretile подбирает пары по сигналам текста, ИИ-модель их оценивает",
                    "Автор сначала рисует каждую связь на карте сам"], 2),
               de=("Woher kommen die Knotenpaare, über deren Verknüpfung das KI-Modell beim Lesen eines Dokuments urteilt?",
                   ["Das KI-Modell liest den ganzen Text und listet jede Verknüpfung, die es sieht",
                    "Die Ontologie des Graphen listet die erlaubten Paare, und alle werden geschrieben",
                    "Loretile wählt Paare nach Textsignalen, das KI-Modell beurteilt sie",
                    "Die Autorin zeichnet jede Verknüpfung zuerst selbst auf der Karte"], 2),
               en=("Where do the node pairs come from that the AI model judges while reading a document?",
                   ["The AI model reads the whole text and lists every link it sees",
                    "The graph's ontology lists the allowed pairs, and all of them are written",
                    "Loretile picks pairs from text signals; the AI model judges them",
                    "The author first draws each link on the map by hand"], 2)),
            sc(ru=("На карточке узла типа «Сервис» написано «Не хватает обязательных полей: Насколько плох простой — заполните, чтобы принять.» Как довести её до графа?",
                   ["Нажать «Принять»: Loretile подставит значение по умолчанию",
                    "Заполнить поле в форме карточки — появится «Принять»",
                    "Принять как есть: узел ляжет предложением без этого поля",
                    "Отклонить и сделать поле необязательным в этой карточке"], 1),
               de=("Auf einer Knotenkarte vom Typ «Dienst» steht «Es fehlen Pflichtfelder: Wie schlimm ein Ausfall ist — ausfüllen, um anzunehmen.» Wie kommt sie in den Graphen?",
                   ["«Annehmen» drücken: Loretile setzt einen Standardwert",
                    "Das Feld im Formular der Karte ausfüllen — dann erscheint «Annehmen»",
                    "So annehmen: der Knoten wird ohne das Feld als Vorschlag gespeichert",
                    "Verwerfen und das Feld in dieser Karte optional machen"], 1),
               en=("A Service node card says “Required fields missing: How bad an outage is — fill them in to accept.” How does it get into the graph?",
                   ["Press “Accept”: Loretile fills in a default",
                    "Fill the field in the card's form; then “Accept” appears",
                    "Accept it as is: the node is kept as a proposal without the field",
                    "Discard it and make the field optional on this card"], 1)),
        ],
    ),

    # 2 ------------------------------------------------------------------------
    dict(
        id="assistant-commands",
        kind=":fact",
        requires=["assistant-intake"],
        source="src-readme",
        title={"ru": "Действия через «/» и упоминания через «@»",
               "de": "Befehle mit «/» und Erwähnungen mit «@»",
               "en": "“/” commands and “@” mentions"},
        definition={
            "ru": "Сообщение, которое начинается с «/», — действие: оно выполняется сразу, без ИИ-модели, и дневной лимит ассистента не тратит. «@» дописывает название узла графа.",
            "de": "Eine Nachricht, die mit «/» beginnt, ist ein Befehl: er läuft sofort, ohne KI-Modell, und verbraucht nichts vom Tageslimit des Assistenten. «@» vervollständigt den Titel eines Knotens.",
            "en": "A message that starts with “/” is a command: it runs at once, with no AI model, and uses none of the assistant's daily limit. “@” completes the title of a node.",
        },
        explain={
            "ru": ("Наберите «/» в начале сообщения — над полем появится список действий, которые применимы сейчас, у каждого — описание. Подсказка в пустом поле напоминает: «/ — действия, @ — узел». Буквы после «/» сужают список (ищется и по описанию: «/нов» находит «/new»); ↑↓ — выбор, Tab или Enter — дописать. ==Действие выполняется здесь же: ИИ-модель не вызывается, лимит не тратится==, поэтому «/budget» работает и тогда, когда дневной лимит ассистента исчерпан."
                   "\n\n«/new» — новый разговор (этот останется среди прошлых); «/sessions» — прошлые разговоры: найти и открыть; «/stop» — остановить чтение документа (есть, только пока читается документ из нескольких частей); «/attach» — приложить файл; «/find слова» — вид на карте: что нашлось; «/views» — сохранённые виды графа; «/view название» — открыть вид; «/save название» — сохранить вид, который на карте (только пока вид включён); «/home» — убрать вид, вся карта; «/back» — шаг назад по виду; «/graph название» — открыть граф; «/graphs» — страница графов; «/ontology название» (или «/онтология») — создать онтологию и спроектировать её с ассистентом; «/interview» — построить онтологию в разговоре (только там, где предложен этот вход); «/budget» — сколько из дневного лимита ассистента израсходовано сегодня и сколько осталось; «/help» — список действий."
                   "\n\nНазвание ищется точно (регистр не важен), иначе — единственное, которое его содержит. Хватает и начала имени действия, если оно одно такое: «/onto» запускает «/ontology». Неизвестное действие отвечает «Нет действия /x. Введите /, чтобы увидеть действия.», неприменимое — «Действие /x сейчас ни к чему не применимо.», без нужного слова — «Не хватает аргумента: /find <слова>»."
                   "\n\n«@» в начале или после пробела ищет узлы графа — до 8, с их типом; в графе онтологии — типы. Текст остаётся таким, как набран, а ИИ-модель узнаёт ещё и то, какой именно узел вы выбрали, — пока «@Название» стоит в тексте. ↑↓ — выбор, Tab — дописать, Esc — закрыть список."),
            "de": ("Tippen Sie «/» am Anfang einer Nachricht — über dem Feld erscheint die Liste der Befehle, die gerade passen, jeder mit Beschreibung. Der Hinweis im leeren Feld erinnert daran: «/ Befehle, @ ein Knoten». Buchstaben nach «/» grenzen die Liste ein (auch nach der Beschreibung); ↑↓ wählen, Tab oder Enter vervollständigt. ==Ein Befehl läuft hier: kein Aufruf des KI-Modells, nichts vom Limit==, darum geht «/budget» auch dann, wenn das Tageslimit des Assistenten erschöpft ist."
                   "\n\n«/new» — neues Gespräch (dieses bleibt bei den früheren); «/sessions» — frühere Gespräche finden und öffnen; «/stop» — Lesen des Dokuments anhalten (nur solange ein mehrteiliges Dokument gelesen wird); «/attach» — Datei anhängen; «/find Wörter» — Ansicht auf der Karte mit den Treffern; «/views» — gespeicherte Ansichten des Graphen; «/view Titel» — Ansicht öffnen; «/save Titel» — die Ansicht auf der Karte speichern (nur bei aktiver Ansicht); «/home» — Ansicht verlassen, die ganze Karte; «/back» — ein Schritt zurück in der Ansicht; «/graph Titel» — Graph öffnen; «/graphs» — Seite der Graphen; «/ontology Titel» (oder «/ontologie») — eine Ontologie anlegen und mit dem Assistenten entwerfen; «/interview» — die Ontologie im Gespräch aufbauen (nur wo dieser Eingang angeboten wird); «/budget» — wie viel vom Tageslimit des Assistenten heute verbraucht ist und wie viel übrig bleibt; «/help» — die Befehle."
                   "\n\nEin Titel wird genau gesucht (Groß-/Kleinschreibung egal), sonst der einzige, der ihn enthält. Auch der Anfang eines Befehlsnamens genügt, wenn er eindeutig ist: «/onto» startet «/ontology». Ein unbekannter Befehl antwortet «Keinen Befehl /x. Geben Sie / ein, um die Befehle zu sehen.», ein unpassender «Der Befehl /x passt gerade auf nichts.», einer ohne nötiges Wort «Es fehlt ein Argument: /find <Wörter>»."
                   "\n\n«@» am Anfang oder nach einem Leerzeichen sucht Knoten des Graphen — bis zu 8, mit ihrem Typ; in einem Ontologie-Graphen Typen. Der Text bleibt wie getippt; das KI-Modell erfährt zusätzlich, welchen Knoten genau Sie gewählt haben — solange «@Titel» noch im Text steht. ↑↓ wählen, Tab vervollständigt, Esc schließt die Liste."),
            "en": ("Type “/” at the start of a message and a list of the commands that apply right now appears above the field, each with a description. The hint in the empty field says so: “/ commands, @ a node”. Letters after “/” narrow the list (by the description too); ↑↓ move, Tab or Enter completes. ==A command runs here: no AI model call, none of the limit used==, so “/budget” works even when the assistant's daily limit is spent."
                   "\n\n“/new” — a new conversation (this one stays among past ones); “/sessions” — find and reopen past conversations; “/stop” — stop reading the document (only while a document of several parts is read); “/attach” — attach a file; “/find words” — a view on the map of what matches; “/views” — the graph's saved views; “/view title” — open one; “/save title” — save the view on the map (only while a view is on); “/home” — leave the view, the whole map; “/back” — one step back in the view; “/graph title” — open a graph; “/graphs” — the Graphs page; “/ontology title” — make an ontology and design it with the assistant; “/interview” — build the ontology by talking (only where that door is offered); “/budget” — how much of the assistant's daily limit is used today and how much is left; “/help” — the commands."
                   "\n\nA title is matched exactly (any case), else the only one that holds it. The start of a command's name is enough when only one fits: “/onto” runs “/ontology”. An unknown command answers “No command /x. Type / to see the commands.”; one that does not apply, “The command /x has nothing to act on right now.”; one missing its word, “An argument is missing: /find <words>”."
                   "\n\n“@” at the start or after a space searches the graph's nodes — up to 8, with their type; in an ontology graph, types. The text stays as typed; the AI model also learns which node exactly you picked — as long as “@Title” is still in the text. ↑↓ move, Tab completes, Esc closes the list."),
        },
        example={
            "ru": ("В графе «Платформа — продакшен»:\n\n"
                   "1. «/find платёж» — на карте вид с найденным, в чате «На карте — что нашлось по «платёж»: …» и число. ИИ-модель не вызывалась.\n"
                   "2. «/save Путь платежа» — «Вид «Путь платежа» сохранён». Без включённого вида то же действие ответило бы «Действие /save сейчас ни к чему не применимо.»\n"
                   "3. «/budget» — чат отвечает, сколько из дневного лимита ассистента ушло сегодня и сколько осталось. Сам этот ответ лимита не тратит.\n"
                   "4. «Кого вызывает @Платёжный сервис?» — вы выбрали узел из списка. В чате текст как есть, а ИИ-модель знает, что речь именно об этом узле, и отвечает по его связям: Скоринг мошенничества, Сервис главной книги, Сервис уведомлений, Сервис заказов."),
            "de": ("In «Plattform — Produktion»:\n\n"
                   "1. «/find Zahlung» — die Karte zeigt eine Ansicht mit den Treffern, im Chat «Auf der Karte — was zu „Zahlung“ gefunden wurde: …» mit der Zahl. Kein Aufruf des KI-Modells.\n"
                   "2. «/save Zahlungspfad» — «Ansicht „Zahlungspfad“ gespeichert». Ohne aktive Ansicht hätte derselbe Befehl «Der Befehl /save passt gerade auf nichts.» geantwortet.\n"
                   "3. «/budget» — der Chat sagt, wie viel vom Tageslimit des Assistenten heute verbraucht ist und wie viel übrig bleibt. Diese Antwort selbst kostet nichts vom Limit.\n"
                   "4. „Wen ruft @Zahlungsdienst auf?“ — Sie haben den Knoten aus der Liste gewählt. Im Chat steht der Text wie getippt; das KI-Modell weiß, dass genau dieser Knoten gemeint ist, und antwortet nach seinen Verknüpfungen: Betrugsbewertung, Hauptbuch-Dienst, Benachrichtigungsdienst, Bestelldienst."),
            "en": ("In “Platform — production”:\n\n"
                   "1. “/find payment” — the map shows a view of the matches; the chat says “On the map — what matches «payment»: …” with the count. No AI model call.\n"
                   "2. “/save Payment path” — “View «Payment path» saved”. With no view on, the same command would answer “The command /save has nothing to act on right now.”\n"
                   "3. “/budget” — the chat says how much of the assistant's daily limit went today and how much is left. That answer itself uses none of the limit.\n"
                   "4. “What does @Payment service call?” — you picked the node from the list. The chat shows your text as typed; the AI model knows that very node is meant and answers from its links: Fraud scoring, Ledger service, Notification service, Order service."),
        },
        items=[
            sc(ru=("Дневной лимит ассистента исчерпан. Вы набираете «/find заказ». Что произойдёт?",
                   ["Действие откажет, как любой вызов ИИ-модели",
                    "Выполнится: без ИИ-модели и без расхода лимита",
                    "Выполнится, но спишет немного лимита завтрашнего дня",
                    "Чат предложит сначала поднять лимит"], 1),
               de=("Das Tageslimit des Assistenten ist erschöpft. Sie tippen «/find Bestellung». Was passiert?",
                   ["Der Befehl wird abgelehnt wie jeder Aufruf des KI-Modells",
                    "Er läuft: ohne KI-Modell, ohne etwas vom Limit",
                    "Er läuft, bucht aber etwas vom Limit des nächsten Tages ab",
                    "Der Chat bittet zuerst, das Limit zu erhöhen"], 1),
               en=("The assistant's daily limit is spent. You type “/find order”. What happens?",
                   ["The command is refused like any AI model call",
                    "It runs: a command calls no AI model and uses none of the limit",
                    "It runs, but takes a little from tomorrow's limit",
                    "The chat asks you to raise the limit first"], 1)),
            sc(ru=("Карта показывает весь граф, вид не включён. Вы отправляете «/save Релизы». Что ответит чат?",
                   ["Сохранит вид «Релизы» со всем графом, каким он есть сейчас",
                    "Сохранит пустой вид и предложит его наполнить",
                    "Попросит ИИ-модель сначала построить вид",
                    "«Действие /save сейчас ни к чему не применимо.»"], 3),
               de=("Die Karte zeigt den ganzen Graphen, keine Ansicht ist aktiv. Sie senden «/save Releases». Was antwortet der Chat?",
                   ["Er speichert die Ansicht «Releases» mit dem ganzen Graphen",
                    "Er speichert eine leere Ansicht und schlägt vor, sie zu füllen",
                    "Er bittet das KI-Modell, zuerst eine Ansicht zu bauen",
                    "«Der Befehl /save passt gerade auf nichts.»"], 3),
               en=("The map shows the whole graph; no view is on. You send “/save Releases”. What does the chat answer?",
                   ["It saves a view “Releases” holding the whole graph as it is now",
                    "It saves an empty view and suggests filling it",
                    "It asks the AI model to build a view first",
                    "“The command /save has nothing to act on right now.”"], 3)),
            sc(ru=("Вы написали «Что читает @База заказов?», выбрав узел из списка, потом стёрли «@База заказов» и вписали «хранилище заказов». Что получит ИИ-модель?",
                   ["Текст и выбранный узел: он запомнен с момента выбора",
                    "Только текст: «@Название» стёрто, узел не передаётся",
                    "Ошибку: упоминание нельзя редактировать",
                    "Ближайший по смыслу узел из поиска"], 1),
               de=("Sie schreiben „Was liest @Bestelldatenbank?“ und wählen den Knoten aus der Liste, löschen dann „@Bestelldatenbank“ und schreiben „den Speicher der Bestellungen“. Was bekommt das KI-Modell?",
                   ["Den Text und den gewählten Knoten: er bleibt seit der Wahl gemerkt",
                    "Nur den Text: «@Titel» ist gelöscht, also kein Knoten",
                    "Einen Fehler: eine Erwähnung lässt sich nicht bearbeiten",
                    "Den inhaltlich nächsten Knoten aus der Suche"], 1),
               en=("You write “What reads @Orders database?”, picking the node from the list, then delete “@Orders database” and type “the orders store”. What does the AI model get?",
                   ["The text and the picked node: it is remembered from the pick",
                    "Only the text: its “@Title” is gone, so no node is passed on",
                    "An error: a mention cannot be edited",
                    "The node closest in meaning, from search"], 1)),
        ],
    ),

    # 3 ------------------------------------------------------------------------
    dict(
        id="assistant-tools",
        kind=":definition",
        requires=["assistant-commands"],
        source="src-readme",
        title={"ru": "Как ассистент смотрит в граф",
               "de": "Wie der Assistent im Graphen nachsieht",
               "en": "How the assistant looks things up"},
        definition={
            "ru": "Ассистент отвечает не по памяти: перед ответом он сам смотрит в граф — ищет, открывает узлы, читает связи, проверяет онтологию — и каждый такой шаг виден в чате строкой «запрос: …». Смотреть — значит только читать.",
            "de": "Der Assistent antwortet nicht aus dem Gedächtnis: vor der Antwort sieht er selbst im Graphen nach — sucht, öffnet Knoten, liest Verknüpfungen, prüft die Ontologie —, und jeder Schritt steht im Chat als Zeile «Abfrage: …». Nachsehen heißt nur lesen.",
            "en": "The assistant does not answer from memory: before it answers it looks into the graph itself — searches, opens nodes, reads links, checks the ontology — and each step shows in the chat as a “looked up: …” line. Looking only reads.",
        },
        explain={
            "ru": ("Что ассистент может посмотреть: онтология графа (какие есть типы и связи), поиск по графу, узел с его полями и связями, список узлов, связи по типу, циклы, проверку онтологии, вопросы к графу, на которые он должен отвечать. И то, что рядом с картой: что на ней сейчас, сохранённые виды, недавние графы, наборы изменений. Смотрит он по всему графу — и по большому, от которого на карте видна только часть."
                   "\n\nКаждый взгляд виден. Пока ассистент работает, под чатом строка «смотрю: …»; потом в разговоре остаётся строка вида «запрос: поиск по графу · платеж», «запрос: узел · …», «запрос: связи · …». Так видно, на что опирается ответ. Посчитанное — например, есть ли петля из связей «вызывает» — считает сам Loretile по всему графу, а не угадывает ИИ-модель: тот же граф — тот же ответ."
                   "\n\n==Смотреть — значит только читать.== Всё, что меняет граф, ассистент приносит карточкой: узел, связь — или действие с пометкой «Предлагаю». Изменение случится, только когда вы его нажмёте."
                   "\n\nАссистент может смотреть несколько раз подряд: найти, открыть найденное, пройти по связям — до 30 кругов на один вопрос. Каждый круг — отдельное обращение к ИИ-модели, и весь разговор отправляется снова, поэтому вопрос, который потребовал многих кругов, расходует больше дневного лимита ассистента. Если 30 кругов не хватило, чат пишет: «Ассистент хотел смотреть дальше, но 30 кругов поиска — предел; ответ собран из того, что найдено.»"),
            "de": ("Was der Assistent nachsehen kann: die Ontologie des Graphen (welche Typen und Beziehungen es gibt), die Suche im Graphen, einen Knoten mit seinen Feldern und Verknüpfungen, eine Knotenliste, Beziehungen, Zyklen, die Ontologieprüfung, die Fragen, die der Graph beantworten soll. Dazu, was neben der Karte liegt: was sie gerade zeigt, gespeicherte Ansichten, die zuletzt geöffneten Graphen, Änderungssätze. Er sieht im ganzen Graphen nach — auch in einem großen, von dem die Karte nur einen Teil zeigt."
                   "\n\nJeder Blick ist sichtbar. Während der Assistent arbeitet, steht unter dem Chat «sehe nach: …»; danach bleibt im Gespräch eine Zeile wie «Abfrage: Suche im Graphen · Zahlung», «Abfrage: Knoten · …», «Abfrage: Beziehungen · …». So sehen Sie, worauf die Antwort beruht. Was gezählt wird — etwa, ob es eine Schleife aus «ruft auf»-Verknüpfungen gibt —, rechnet Loretile selbst über den ganzen Graphen, das KI-Modell rät es nicht: gleicher Graph, gleiche Antwort."
                   "\n\n==Nachsehen heißt nur lesen.== Was den Graphen ändert, bringt der Assistent als Karte: einen Knoten, eine Verknüpfung — oder eine Aktion mit dem Vermerk «Vorschlag». Geändert wird erst, wenn Sie sie antippen."
                   "\n\nDer Assistent darf mehrmals hintereinander nachsehen: suchen, das Gefundene öffnen, Verknüpfungen entlanggehen — bis zu 30 Runden pro Frage. Jede Runde ist eine eigene Anfrage an das KI-Modell, und das bisherige Gespräch geht erneut hinaus; eine Frage mit vielen Runden verbraucht deshalb mehr vom Tageslimit des Assistenten. Reichen 30 Runden nicht, schreibt der Chat: «Der Assistent wollte weiter suchen, aber 30 Suchrunden sind die Grenze; die Antwort beruht auf dem Gefundenen.»"),
            "en": ("What the assistant can look up: the graph's ontology (which types and relations there are), a search of the graph, a node with its fields and links, a list of nodes, relations, cycles, the ontology check, the questions the graph should answer. And what sits beside the map: what it shows now, saved views, the recent graphs, changesets. It looks over the whole graph — a big one too, of which the map shows only a part."
                   "\n\nEvery look shows. While the assistant works, a “looking up: …” line sits under the chat; afterwards the conversation keeps a line such as “looked up: search the graph · payment”, “looked up: node · …”, “looked up: relations · …”. So you see what the answer rests on. What is counted — whether there is a loop of “calls” links, say — Loretile works out itself over the whole graph; the AI model does not guess it: the same graph, the same answer."
                   "\n\n==Looking only reads.== Whatever changes the graph, the assistant brings as a card: a node, a link — or an action marked “Suggested”. Nothing changes until you tap it."
                   "\n\nThe assistant may look several times in a row: search, open what it found, walk the links — up to 30 rounds per question. Each round is a request to the AI model of its own, and the conversation so far is sent again, so a question that took many rounds uses more of the assistant's daily limit. If 30 rounds are not enough, the chat says “The assistant wanted to keep looking, but 30 rounds of lookups is the limit; the answer uses what was found.”"),
        },
        example={
            "ru": ("Вопрос в графе «Платформа — продакшен»: «Кто занимается платежами?»\n\n"
                   "1. Ассистент ищет по графу — в чате строка «запрос: поиск по графу · платеж». Находятся Платёжный сервис и Сервис главной книги.\n"
                   "2. Если ему не хватает найденного, он открывает узлы и их связи — каждая проверка своей строкой «запрос: …».\n"
                   "3. Ответ: Платёжный сервис (критичный, 8 экземпляров) и Сервис главной книги; обоими владеет Команда платежей.\n\n"
                   "Следом вы спрашиваете: «Есть ли петля вызовов между сервисами?» Ассистент смотрит онтологию графа, узнаёт связь «вызывает» и просит Loretile найти циклы по ней. Ответ посчитан по всему графу. Ни в одном из двух вопросов ничего не записано."),
            "de": ("Frage in «Plattform — Produktion»: „Wer kümmert sich um Zahlungen?“\n\n"
                   "1. Der Assistent sucht im Graphen — im Chat steht «Abfrage: Suche im Graphen · Zahlung». Gefunden werden Zahlungsdienst und Hauptbuch-Dienst.\n"
                   "2. Reicht ihm das nicht, öffnet er die Knoten und ihre Verknüpfungen — jede Prüfung mit eigener Zeile «Abfrage: …».\n"
                   "3. Antwort: Zahlungsdienst (kritisch, 8 Instanzen) und Hauptbuch-Dienst; beide gehören dem Payments-Team.\n\n"
                   "Danach fragen Sie: „Gibt es eine Aufrufschleife zwischen den Diensten?“ Der Assistent sieht die Ontologie des Graphen an, findet die Beziehung «ruft auf» und lässt Loretile die Zyklen darüber suchen. Die Antwort ist über den ganzen Graphen gerechnet. Bei keiner der beiden Fragen wurde etwas geschrieben."),
            "en": ("A question in “Platform — production”: “Who handles payments?”\n\n"
                   "1. The assistant searches the graph — the chat shows “looked up: search the graph · payment”. It finds Payment service and Ledger service.\n"
                   "2. If that is not enough, it opens the nodes and their links — each check with a “looked up: …” line of its own.\n"
                   "3. The answer: Payment service (critical, 8 instances) and Ledger service; the Payments team owns both.\n\n"
                   "Then you ask: “Is there a loop of calls between services?” The assistant looks at the graph's ontology, finds the relation “calls” and has Loretile find the cycles along it. The answer is worked out over the whole graph. Neither question wrote anything."),
        },
        items=[
            sc(ru=("Под вопросом в чате появилась строка «запрос: поиск по графу · платеж». Что она значит?",
                   ["Ассистент записал в граф новый узел «платеж»",
                    "Это действие, которое вы набрали через «/»",
                    "Перед ответом ассистент искал в графе по слову «платеж»",
                    "Это подсказка: вам стоит самому поискать по графу"], 2),
               de=("Unter einer Frage steht im Chat die Zeile «Abfrage: Suche im Graphen · Zahlung». Was bedeutet sie?",
                   ["Der Assistent hat einen neuen Knoten „Zahlung“ in den Graphen geschrieben",
                    "Es ist ein Befehl, den Sie mit «/» getippt haben",
                    "Vor der Antwort hat der Assistent im Graphen nach „Zahlung“ gesucht",
                    "Ein Hinweis: Sie sollten selbst im Graphen suchen"], 2),
               en=("Under a question the chat shows the line “looked up: search the graph · payment”. What does it mean?",
                   ["The assistant wrote a new node “payment” into the graph",
                    "It is a command you typed with “/”",
                    "Before answering, the assistant searched the graph for “payment”",
                    "A hint that you should search the graph yourself"], 2)),
            sc(ru=("Может ли ассистент, пока смотрит в граф, сам что-то в нём изменить?",
                   ["Да, если изменение мелкое, например опечатка",
                    "Нет: смотреть — только читать; изменение приходит карточкой, которую нажимаете вы",
                    "Да, но только в графе онтологии",
                    "Да, после 30 кругов поиска"], 1),
               de=("Kann der Assistent, während er im Graphen nachsieht, selbst etwas darin ändern?",
                   ["Ja, wenn die Änderung klein ist, etwa ein Tippfehler",
                    "Nein: Nachsehen heißt lesen; eine Änderung kommt als Karte, die Sie antippen",
                    "Ja, aber nur in einem Ontologie-Graphen",
                    "Ja, nach 30 Suchrunden"], 1),
               en=("While looking into the graph, can the assistant change something in it on its own?",
                   ["Yes, if the change is small, such as a typo",
                    "No: looking only reads; a change comes as a card that you tap",
                    "Yes, but only in an ontology graph",
                    "Yes, after 30 rounds of lookups"], 1)),
            sc(ru=("Почему вопрос, на который ушло 12 кругов поиска, расходует больше дневного лимита ассистента, чем вопрос на 2 круга?",
                   ["Loretile берёт плату за каждый открытый узел",
                    "Лимит считает число строк «запрос: …» в чате",
                    "Не расходует: смотреть в граф бесплатно",
                    "Каждый круг — обращение к ИИ-модели, разговор уходит заново"], 3),
               de=("Warum verbraucht eine Frage mit 12 Suchrunden mehr vom Tageslimit des Assistenten als eine mit 2?",
                   ["Loretile berechnet jeden geöffneten Knoten",
                    "Das Limit zählt die Zeilen «Abfrage: …» im Chat",
                    "Tut sie nicht: im Graphen nachsehen ist kostenlos",
                    "Jede Runde ist eine Anfrage an das KI-Modell, das Gespräch geht erneut hinaus"], 3),
               en=("Why does a question that took 12 rounds of lookups use more of the assistant's daily limit than one that took 2?",
                   ["Loretile charges for every node it opens",
                    "The limit counts the “looked up: …” lines in the chat",
                    "It does not: looking into the graph is free",
                    "Every round is a request to the AI model that resends the conversation"], 3)),
        ],
    ),

    # 4 ------------------------------------------------------------------------
    dict(
        id="views-by-talking",
        kind=":procedure",
        requires=["views-save", "assistant-tools"],
        source="src-readme",
        title={"ru": "Виды в разговоре",
               "de": "Ansichten im Gespräch",
               "en": "Views by talking"},
        definition={
            "ru": "Скажите ассистенту, что показать, — он сам построит вид на карте, пройдёт по нему и сохранит его. Построенный вид — черновик; сохраняет ассистент только по вашей просьбе.",
            "de": "Sagen Sie dem Assistenten, was er zeigen soll — er baut die Ansicht auf der Karte selbst, geht sie durch und speichert sie. Eine gebaute Ansicht ist ein Entwurf; gespeichert wird nur auf Ihre Bitte.",
            "en": "Tell the assistant what to show and it builds the view on the map itself, walks it and saves it. A view it builds is a draft; it saves one only when you ask.",
        },
        explain={
            "ru": ("Ассистент делает те же шаги вида, что и вы: показать только эти узлы; узел и его соседей (по одной связи, в одну сторону, на глубину 1–3); кратчайшие цепочки между двумя узлами; узлы одного типа с отбором по полям; найти по словам и смыслу; циклы; галактику большого графа; скрыть; шаг назад; весь граф. «Это» и «эти» в вашей просьбе — то, что сейчас на карте: он сначала смотрит, что показано. Каждый шаг виден в чате строкой, например «запрос: пути · …». Узел можно назвать по имени: Loretile найдёт его, а если подходят несколько, ассистент переспросит, а не угадает."
                   "\n\nЭти шаги меняют только то, что показывает карта, — граф они не трогают, поэтому выполняются сразу. ==Вид, который построил ассистент, — черновик: сохраняет его ассистент только тогда, когда вы сами попросили.== «Для всех» в просьбе закрепляет вид для всех, как «Закрепить для всех» в форме сохранения. Ассистент умеет показать список сохранённых видов, открыть, переименовать и закрепить вид. Удаление — другое: он приносит карточку «Удалить вид «…»», и вид удаляется, только когда вы её нажмёте."
                   "\n\nВид, сохранённый через ассистента, помнит просьбы, из которых он построен. В выпадающем списке «Виды» на карте у такого вида есть значок «Спросить снова»: карта возвращается ко всему графу, открывается ассистент, и просьба отправляется заново. Ассистент строит вид на граф, каким он стал, — снова черновиком. Открыть вид — другое: его сохранённые шаги повторяются как есть."),
            "de": ("Der Assistent geht dieselben Schritte einer Ansicht wie Sie: nur diese Knoten zeigen; einen Knoten und seine Nachbarn (über eine Beziehung, in eine Richtung, 1–3 Schritte tief); die kürzesten Ketten zwischen zwei Knoten; die Knoten eines Typs, nach Feldern ausgewählt; nach Wörtern und Bedeutung finden; Zyklen; die Galaxie eines großen Graphen; ausblenden; einen Schritt zurück; der ganze Graph. „Das“ und „diese“ in Ihrer Bitte meinen, was gerade auf der Karte ist: er sieht zuerst nach, was gezeigt wird. Jeder Schritt steht im Chat als Zeile, etwa «Abfrage: Pfade · …». Einen Knoten dürfen Sie beim Namen nennen: Loretile findet ihn, und passen mehrere, fragt der Assistent nach, statt zu raten."
                   "\n\nDiese Schritte ändern nur, was die Karte zeigt — den Graphen berühren sie nicht, darum laufen sie sofort. ==Eine Ansicht, die der Assistent baut, ist ein Entwurf: er speichert sie nur, wenn Sie selbst darum bitten.== „Für alle“ in der Bitte heftet die Ansicht für alle an, wie «Für alle anheften» im Speicherformular. Der Assistent kann die gespeicherten Ansichten auflisten, eine öffnen, umbenennen und anheften. Löschen ist anders: er bringt eine Karte «Ansicht „…“ löschen», und gelöscht wird erst, wenn Sie sie antippen."
                   "\n\nEine über den Assistenten gespeicherte Ansicht behält die Bitten, aus denen sie entstand. In der Ausklappliste «Ansichten» auf der Karte hat sie das Symbol «Erneut fragen»: die Karte kehrt zum ganzen Graphen zurück, der Assistent öffnet sich, und die Bitte geht noch einmal hinaus. Er baut die Ansicht auf dem Graphen, wie er jetzt ist — wieder als Entwurf. Eine Ansicht öffnen ist etwas anderes: dann laufen ihre gespeicherten Schritte unverändert erneut."),
            "en": ("The assistant takes the same view steps as you: show only these nodes; a node and its neighbours (along one relation, one way, 1–3 steps deep); the shortest chains between two nodes; one type's nodes picked by their fields; find by words and meaning; cycles; a big graph's galaxy; hide; one step back; the whole graph. “This” and “these” in your request mean what is on the map now: it looks at what is shown first. Each step shows in the chat as a line, such as “looked up: paths · …”. You may name a node by its title: Loretile finds it, and when several fit the assistant asks you instead of guessing."
                   "\n\nThese steps change only what the map shows, never the graph, so they run at once. ==A view the assistant builds is a draft: it saves one only when you ask for it.== “For everyone” in your request pins the view for everyone, like “Pin for everyone” in the save form. The assistant can list the saved views, open, rename and pin one. Deleting is different: it brings a card “Delete the view «…»”, and the view goes only when you tap it."
                   "\n\nA view saved through the assistant keeps the requests that built it. In the map's “Views” drop-down such a view has an “Ask again” icon: the map goes back to the whole graph, the assistant opens and the request is sent again. The assistant builds the view on the graph as it is now — as a draft again. Opening a view is different: its saved steps are replayed as they are."),
        },
        example={
            "ru": ("1. «Покажи Платёжный сервис и всё, что он вызывает, на два шага.» В чате «запрос: соседи · …», на карте — черновик вида: Платёжный сервис, Скоринг мошенничества, Сервис главной книги, Сервис уведомлений, Сервис заказов и те, кого вызывают они.\n"
                   "2. «Убери Сервис уведомлений.» Черновик сужается; «верни как было» вернул бы шаг.\n"
                   "3. «Сохрани как «Дерево вызовов платежей» для всех.» Вид сохранён, закреплён для всех и помнит обе просьбы.\n"
                   "4. Через месяц Платёжный сервис начал вызывать новый сервис. Коллега открывает «Виды» и жмёт «Спросить снова» у этого вида: обе просьбы уходят ассистенту, он строит вид заново — новый сервис на карте. Обычное открытие повторило бы сохранённые шаги, тоже на текущем графе."),
            "de": ("1. „Zeig den Zahlungsdienst und alles, was er aufruft, zwei Schritte tief.“ Im Chat «Abfrage: Nachbarn · …», auf der Karte ein Entwurf: Zahlungsdienst, Betrugsbewertung, Hauptbuch-Dienst, Benachrichtigungsdienst, Bestelldienst und die, die diese aufrufen.\n"
                   "2. „Nimm den Benachrichtigungsdienst raus.“ Der Entwurf wird enger; „mach das rückgängig“ holte den Schritt zurück.\n"
                   "3. „Speichere das als «Zahlungs-Aufrufbaum» für alle.“ Die Ansicht ist gespeichert, für alle angeheftet und kennt beide Bitten.\n"
                   "4. Einen Monat später ruft der Zahlungsdienst einen neuen Dienst auf. Eine Kollegin öffnet «Ansichten» und drückt bei dieser Ansicht «Erneut fragen»: beide Bitten gehen an den Assistenten, er baut die Ansicht neu — der neue Dienst ist auf der Karte. Einfaches Öffnen hätte die gespeicherten Schritte wiederholt, ebenfalls auf dem aktuellen Graphen."),
            "en": ("1. “Show Payment service and everything it calls, two steps deep.” The chat shows “looked up: neighbours · …”; the map shows a draft: Payment service, Fraud scoring, Ledger service, Notification service, Order service and those they call.\n"
                   "2. “Take Notification service out.” The draft narrows; “put it back” would undo the step.\n"
                   "3. “Save it as «Payment call tree» for everyone.” The view is saved, pinned for everyone, and keeps both requests.\n"
                   "4. A month later Payment service calls a new service. A teammate opens “Views” and presses “Ask again” on this view: both requests go to the assistant, which builds the view anew — the new service is on the map. Plain opening would have replayed the saved steps, also on the current graph."),
        },
        items=[
            sc(ru=("Вы попросили: «Покажи путь от Входного шлюза до Сервиса главной книги». Карта изменилась. Что сохранено?",
                   ["Ничего: это черновик, пока вы не попросите сохранить",
                    "Личный вид, автоматически сохранённый для вас",
                    "Новая связь в графе между этими узлами",
                    "Вид, закреплённый для всей команды"], 0),
               de=("Sie bitten: „Zeig den Pfad vom Edge-Gateway zum Hauptbuch-Dienst.“ Die Karte ändert sich. Was ist gespeichert?",
                   ["Nichts: ein Entwurf, bis Sie ums Speichern bitten",
                    "Eine persönliche Ansicht, automatisch für Sie gespeichert",
                    "Eine neue Verknüpfung im Graphen zwischen diesen Knoten",
                    "Eine für das ganze Team angeheftete Ansicht"], 0),
               en=("You ask: “Show the path from Edge gateway to Ledger service.” The map changes. What was stored?",
                   ["Nothing: it is a draft until you ask to save it",
                    "A personal view, saved automatically for you",
                    "A new link in the graph between these nodes",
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
            sc(ru=("Вы пишете: «Удали старый вид «Платежи, версия 1»». Что делает ассистент?",
                   ["Удаляет вид сразу: это не меняет граф",
                    "Приносит карточку «Удалить вид «…»»; удалит, когда вы её нажмёте",
                    "Отказывает: виды удаляются только из списка «Виды»",
                    "Удаляет вид вместе с узлами, которые в нём были"], 1),
               de=("Sie schreiben: „Lösch die alte Ansicht «Zahlungen, Version 1».“ Was tut der Assistent?",
                   ["Er löscht sie sofort: der Graph ändert sich ja nicht",
                    "Er bringt eine Karte «Ansicht „…“ löschen»; gelöscht wird erst auf Ihren Tipp",
                    "Er lehnt ab: Ansichten löscht man nur in der Liste «Ansichten»",
                    "Er löscht die Ansicht samt den Knoten darin"], 1),
               en=("You write: “Delete the old view «Payments, version 1».” What does the assistant do?",
                   ["Deletes it at once: the graph does not change anyway",
                    "Brings a card “Delete the view «…»”; the view goes only when you tap it",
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
        title={"ru": "Что ассистенту можно и нельзя",
               "de": "Was der Assistent darf und was nicht",
               "en": "What the assistant may and may not do"},
        definition={
            "ru": "ИИ-модель предлагает, человек принимает, правила онтологии графа решают. Ассистент смотрит в граф и приносит карточки, но сам ничего не записывает; его работа ограничена дневным лимитом.",
            "de": "Das KI-Modell schlägt vor, ein Mensch nimmt an, die Regeln der Graphenontologie entscheiden. Der Assistent sieht im Graphen nach und bringt Karten, schreibt aber selbst nichts; seine Arbeit begrenzt ein Tageslimit.",
            "en": "The AI model proposes, a person accepts, the rules of the graph's ontology decide. The assistant looks into the graph and brings cards, but writes nothing on its own; a daily limit bounds its work.",
        },
        explain={
            "ru": ("ИИ-модель ошибается уверенно, поэтому в Loretile она ничего не решает сама.\n\n"
                   "Ассистенту МОЖНО:\n"
                   "• смотреть в граф — искать, открывать узлы, читать связи, проверять онтологию;\n"
                   "• строить виды на карте — это черновики, граф они не меняют;\n"
                   "• читать документы и предлагать карточки: узлы, связи, материал, типы;\n"
                   "• предлагать действия карточками с пометкой «Предлагаю»: открыть граф, создать онтологию, удалить вид.\n\n"
                   "Ассистенту НЕЛЬЗЯ:\n"
                   "• ==записывать сам.== Каждое изменение — карточка или действие, которое нажимает человек;\n"
                   "• рисовать связи по документу как угодно: пары подбирает Loretile, ИИ-модель их только оценивает;\n"
                   "• обойти правила. Каждое изменение — правка на карте или принятая карточка — проверяется по онтологии графа до сохранения: типы, обязательные поля, какие связи между какими типами допустимы и сколько их может быть. Нарушение не сохраняется, и приложение словами говорит, что не так: «Не сохранено: …»;\n"
                   "• видеть ответы курса: о вопросах темы ассистент знает только, сколько их, — не формулировки, не варианты и не правильные ответы.\n\n"
                   "Дневной лимит ассистента. Каждое обращение к ИИ-модели считается в единицах текста. Запрос, который перешёл бы дневной лимит ассистента, не отправляется — чат так и говорит, и ассистент ждёт следующего дня (или пока лимит не поднимут). Действия через «/» работают и тогда; «/budget» показывает, сколько израсходовано."
                   "\n\nПринятое — ещё не проверенное: принять можно разом десятки карточек. Что человек действительно просмотрел, отмечается отдельно (тема «Просмотрено»)."),
            "de": ("Ein KI-Modell irrt mit großer Sicherheit, darum entscheidet es in Loretile nichts allein.\n\n"
                   "Der Assistent DARF:\n"
                   "• im Graphen nachsehen — suchen, Knoten öffnen, Verknüpfungen lesen, die Ontologie prüfen;\n"
                   "• Ansichten auf der Karte bauen — Entwürfe, die den Graphen nicht ändern;\n"
                   "• Dokumente lesen und Karten vorschlagen: Knoten, Verknüpfungen, Material, Typen;\n"
                   "• Aktionen als Karten mit dem Vermerk «Vorschlag» anbieten: einen Graphen öffnen, eine Ontologie anlegen, eine Ansicht löschen.\n\n"
                   "Der Assistent darf NICHT:\n"
                   "• ==selbst schreiben.== Jede Änderung ist eine Karte oder Aktion, die ein Mensch antippt;\n"
                   "• über ein Dokument beliebig Verknüpfungen ziehen: die Paare wählt Loretile, das KI-Modell beurteilt sie nur;\n"
                   "• die Regeln umgehen. Jede Änderung — eine Bearbeitung auf der Karte oder eine angenommene Karte — wird vor dem Speichern an der Ontologie des Graphen geprüft: Typen, Pflichtfelder, welche Verknüpfungen zwischen welchen Typen erlaubt sind und wie viele. Ein Verstoß wird nicht gespeichert, und die App sagt in Worten, was nicht stimmt: «Nicht gespeichert: …»;\n"
                   "• die Lösungen eines Kurses sehen: von den Fragen eines Themas kennt der Assistent nur ihre Zahl — keine Fragetexte, keine Optionen, keine richtigen Antworten.\n\n"
                   "Das Tageslimit des Assistenten. Jede Anfrage an das KI-Modell wird in Texteinheiten gezählt. Eine Anfrage, die das Tageslimit des Assistenten überschreiten würde, geht nicht hinaus — der Chat sagt es, und der Assistent wartet auf den nächsten Tag (oder bis das Limit erhöht wird). Befehle mit «/» gehen auch dann; «/budget» zeigt den Verbrauch."
                   "\n\nAngenommen heißt noch nicht geprüft: Dutzende Karten lassen sich auf einmal annehmen. Was ein Mensch wirklich angesehen hat, wird eigens markiert (Thema «Geprüft»)."),
            "en": ("An AI model is wrong with confidence, so in Loretile it decides nothing on its own.\n\n"
                   "The assistant MAY:\n"
                   "• look into the graph — search, open nodes, read links, check the ontology;\n"
                   "• build views on the map — drafts that never change the graph;\n"
                   "• read documents and propose cards: nodes, links, material, types;\n"
                   "• offer actions as cards marked “Suggested”: open a graph, make an ontology, delete a view.\n\n"
                   "The assistant may NOT:\n"
                   "• ==write on its own.== Every change is a card or an action a person taps;\n"
                   "• draw links over a document as it pleases: Loretile picks the pairs, the AI model only judges them;\n"
                   "• get round the rules. Every change — an edit on the map or an accepted card — is checked against the graph's ontology before it is stored: types, required fields, which links are allowed between which types and how many. A breach is not stored, and the app says in words what is wrong: “Not saved: …”;\n"
                   "• see a course's answers: of a topic's questions the assistant knows only how many there are — never the stems, the options or the right answers.\n\n"
                   "The assistant's daily limit. Every request to the AI model is counted in units of text. A request that would cross the assistant's daily limit is not sent — the chat says so, and the assistant waits for the next day (or until the limit is raised). “/” commands still work; “/budget” shows how much is used."
                   "\n\nAccepted is not yet checked: dozens of cards can be accepted in one tap. What a person has really looked at is marked separately (the topic “Reviewed”)."),
        },
        example={
            "ru": ("Один вечер в графе «Платформа — продакшен»:\n\n"
                   "1. Ассистент прочитал архитектурную записку и предложил связь «Платёжный сервис —принадлежит→ Команда витрины». Но Платёжный сервис уже принадлежит Команде платежей, а «принадлежит» в онтологии допускает только одну такую связь. Вы нажали «Принять» — Loretile не сохранил связь и ответил «Не сохранено: …» с этим правилом. Граф не изменился.\n"
                   "2. Вы пишете: «Удали вид «Старые релизы»». Ассистент приносит карточку «Удалить вид «Старые релизы»» с пометкой «Предлагаю». Пока вы её не нажали, вид на месте.\n"
                   "3. К вечеру дневной лимит ассистента исчерпан. Следующий вопрос не отправляется — чат пишет, что лимит исчерпан и запрос не отправлен. «/find релиз» при этом работает."),
            "de": ("Ein Abend in «Plattform — Produktion»:\n\n"
                   "1. Der Assistent hat eine Architekturnotiz gelesen und schlägt „Zahlungsdienst —gehört zu→ Storefront-Team“ vor. Aber der Zahlungsdienst gehört schon zum Payments-Team, und «gehört zu» erlaubt in der Ontologie nur eine solche Verknüpfung. Sie drücken «Annehmen» — Loretile speichert sie nicht und antwortet «Nicht gespeichert: …» mit dieser Regel. Der Graph ist unverändert.\n"
                   "2. Sie schreiben: „Lösch die Ansicht «Alte Releases».“ Der Assistent bringt eine Karte «Ansicht „Alte Releases“ löschen» mit dem Vermerk «Vorschlag». Solange Sie sie nicht antippen, bleibt die Ansicht.\n"
                   "3. Abends ist das Tageslimit des Assistenten aufgebraucht. Die nächste Frage geht nicht hinaus — der Chat schreibt, dass das Limit erreicht ist und die Anfrage nicht gesendet wurde. «/find Release» geht trotzdem."),
            "en": ("One evening in “Platform — production”:\n\n"
                   "1. The assistant read an architecture note and proposes “Payment service —owned by→ Storefront team”. But Payment service already belongs to the Payments team, and “owned by” allows only one such link in the ontology. You press “Accept” — Loretile does not store it and answers “Not saved: …” naming that rule. The graph is unchanged.\n"
                   "2. You write: “Delete the view «Old releases».” The assistant brings a card “Delete the view «Old releases»” marked “Suggested”. Until you tap it, the view stays.\n"
                   "3. By evening the assistant's daily limit is spent. The next question is not sent — the chat says the limit is spent and the request was not sent. “/find release” still works."),
        },
        items=[
            sc(ru=("Дневной лимит ассистента исчерпан. Вы задаёте ассистенту вопрос. Что будет?",
                   ["Вопрос уйдёт, но ответ будет короче обычного",
                    "Вопрос встанет в очередь и уйдёт ночью сам",
                    "Запрос не отправится, чат скажет об этом; действия через «/» работают",
                    "Ассистент ответит по памяти, не заглядывая в граф"], 2),
               de=("Das Tageslimit des Assistenten ist erschöpft. Sie stellen dem Assistenten eine Frage. Was passiert?",
                   ["Die Frage geht hinaus, die Antwort wird nur kürzer",
                    "Die Frage wartet in einer Schlange und geht nachts von selbst hinaus",
                    "Die Anfrage geht nicht hinaus, der Chat sagt es; Befehle mit «/» gehen",
                    "Der Assistent antwortet aus dem Gedächtnis, ohne in den Graphen zu sehen"], 2),
               en=("The assistant's daily limit is spent. You ask the assistant a question. What happens?",
                   ["It goes out, but the answer is shorter than usual",
                    "It waits in a queue and goes out by itself at night",
                    "The request is not sent and the chat says so; “/” commands still work",
                    "The assistant answers from memory without looking into the graph"], 2)),
            sc(ru=("Вы нажали «Принять» на карточке связи, а связь нарушает правило онтологии: у сервиса может быть только один владелец, и он уже есть. Что произойдёт?",
                   ["Связь сохранится с пометкой о нарушении",
                    "Старая связь заменится новой",
                    "Ничего не сохранится, приложение скажет, какое правило нарушено",
                    "Связь ляжет предложением, которое примет кто-то другой"], 2),
               de=("Sie drücken auf einer Verknüpfungskarte «Annehmen», aber die Verknüpfung verletzt eine Regel der Ontologie: ein Dienst hat nur einen Eigentümer, und der ist schon da. Was passiert?",
                   ["Die Verknüpfung wird mit einem Hinweis auf den Verstoß gespeichert",
                    "Die alte Verknüpfung wird durch die neue ersetzt",
                    "Nichts wird gespeichert, die App sagt, welche Regel verletzt ist",
                    "Die Verknüpfung wird als Vorschlag für jemand anderen abgelegt"], 2),
               en=("You press “Accept” on a link card, but the link breaks a rule of the ontology: a service has only one owner, and it already has one. What happens?",
                   ["The link is stored with a note about the breach",
                    "The old link is replaced by the new one",
                    "Nothing is stored; the app says which rule is broken",
                    "The link is kept as a proposal for someone else to accept"], 2)),
            sc(ru=("Ученик спрашивает ассистента, какой вариант правильный в вопросе темы. Что ассистент знает об этом вопросе?",
                   ["Всё: формулировку, варианты и правильный ответ",
                    "Формулировку и варианты, но не ответ",
                    "Только сколько у темы вопросов",
                    "Только правильный ответ, без формулировки"], 2),
               de=("Ein Lernender fragt den Assistenten, welche Option bei einer Frage des Themas richtig ist. Was weiß der Assistent über diese Frage?",
                   ["Alles: Fragetext, Optionen und die richtige Antwort",
                    "Fragetext und Optionen, aber nicht die Antwort",
                    "Nur, wie viele Fragen das Thema hat",
                    "Nur die richtige Antwort, ohne den Fragetext"], 2),
               en=("A learner asks the assistant which option is right in a topic's question. What does the assistant know about that question?",
                   ["Everything: the stem, the options and the right answer",
                    "The stem and the options, but not the answer",
                    "Only how many questions the topic has",
                    "Only the right answer, without the stem"], 2)),
        ],
    ),

    # 6 ------------------------------------------------------------------------
    dict(
        id="history-events",
        kind=":definition",
        requires=["map-basics"],
        source="src-readme",
        title={"ru": "История изменений",
               "de": "Die Geschichte der Änderungen",
               "en": "The history of changes"},
        definition={
            "ru": "Каждое изменение графа добавляется к его истории и не стирается. Видно, кто добавил узел, кто и когда изменил его последним; отмена — тоже новое изменение.",
            "de": "Jede Änderung am Graphen kommt zu seiner Geschichte hinzu und wird nie gelöscht. Man sieht, wer einen Knoten hinzugefügt und wer ihn wann zuletzt geändert hat; auch Rückgängig ist eine neue Änderung.",
            "en": "Every change to a graph is added to its history and never erased. You see who added a node and who last changed it, and when; an undo is a new change too.",
        },
        explain={
            "ru": ("Правка на карте, принятая карточка, удаление — каждое изменение добавляется к истории графа. ==История только растёт: ничто не переписывается на месте.== Поэтому можно посмотреть, каким граф был раньше (следующая тема), и поэтому отмена ничего не стирает."
                   "\n\nКто. Впишите своё имя в разделе «Автор» в «Настройках»: «Ваше имя стоит на каждом вашем изменении — видно, кто что добавил.» Во всплывающем окне узла появляется строка «Добавлено: … · изменено: …, дата» — кто добавил узел, кто изменил его последним и когда. Строка есть, как только в графе хоть у кого-то вписано имя. Правки коллег сами приходят на открытую карту, примерно раз в 10 секунд; если вы в этот момент печатаете в поле, вместо этого появится «Граф изменили.» и кнопка «Обновить»."
                   "\n\nОтмена. После каждой сохранённой правки внизу на несколько секунд появляется «Изменено · Отменить». Отменить можно и так: Ctrl+Z вне текстового поля, кнопка ↶ на панели карты, «Отменить последнее изменение» в палитре. Вернуть отменённое — Ctrl+Shift+Z или Ctrl+Y, «Вернуть отменённое». Отмена добавляет НОВОЕ изменение, обратное прошлому, — в истории остаются оба. Удалённый узел возвращается вместе со своими связями. Отменять можно свои правки этого сеанса, по каждому графу отдельно."
                   "\n\nКогда. Кнопка с часами на карте показывает граф на любую дату. Списка всех изменений одного узла по шагам в приложении нет: всплывающее окно говорит, кто добавил и кто менял последним."),
            "de": ("Eine Bearbeitung auf der Karte, eine angenommene Karte, ein Entfernen — jede Änderung kommt zur Geschichte des Graphen hinzu. ==Die Geschichte wächst nur: nichts wird an Ort und Stelle überschrieben.== Darum lässt sich ansehen, wie der Graph früher war (nächstes Thema), und darum löscht Rückgängig nichts."
                   "\n\nWer. Tragen Sie Ihren Namen im Abschnitt «Autor·in» der «Einstellungen» ein: «Ihr Name steht an jeder Ihrer Änderungen — man sieht, wer was hinzugefügt hat.» Im Knoten-Popup steht dann «Hinzugefügt von … · zuletzt geändert von … am …» — wer den Knoten hinzugefügt, wer ihn zuletzt geändert hat und wann. Die Zeile erscheint, sobald im Graphen irgendjemand einen Namen eingetragen hat. Änderungen von Kolleginnen kommen von selbst auf die offene Karte, etwa alle 10 Sekunden; tippen Sie gerade in einem Feld, erscheint stattdessen «Der Graph wurde geändert.» mit der Schaltfläche «Aktualisieren»."
                   "\n\nRückgängig. Nach jeder gespeicherten Bearbeitung erscheint unten für einige Sekunden «Geändert · Rückgängig». Rückgängig geht auch so: Strg+Z außerhalb eines Textfelds, die Schaltfläche ↶ an der Leiste der Karte, «Letzte Änderung rückgängig» in der Palette. Wiederherstellen — Strg+Umschalt+Z oder Strg+Y, «Wiederherstellen». Rückgängig hängt eine NEUE Änderung an, die die letzte umkehrt — in der Geschichte bleiben beide. Ein entfernter Knoten kommt samt seinen Verknüpfungen zurück. Rückgängig machen lassen sich die eigenen Bearbeitungen dieser Sitzung, je Graph."
                   "\n\nWann. Die Uhr-Schaltfläche auf der Karte zeigt den Graphen zu jedem Datum. Eine Liste aller Änderungen eines Knotens Schritt für Schritt gibt es in der App nicht: das Popup sagt, wer ihn hinzugefügt und wer ihn zuletzt geändert hat."),
            "en": ("An edit on the map, an accepted card, a removal — every change is added to the graph's history. ==The history only grows: nothing is overwritten in place.== That is why you can see what the graph was like before (the next topic), and why an undo erases nothing."
                   "\n\nWho. Enter your name in the “Author” section of “Settings”: “Your name is on every change you make — everyone sees who added what.” The node popup then reads “Added by … · last changed by … on …” — who added the node, who changed it last, and when. The line appears once anyone in the graph has entered a name. Teammates' edits reach the open map by themselves, about every 10 seconds; if you are typing in a field at that moment, you get “The graph was changed.” and a “Refresh” button instead."
                   "\n\nUndo. After each stored edit “Changed · Undo” shows at the bottom for a few seconds. You can also undo with Ctrl+Z outside a text field, the ↶ button on the map's rail, or “Undo the last change” in the palette. Redo is Ctrl+Shift+Z or Ctrl+Y, “Redo”. An undo appends a NEW change that reverses the last one — the history keeps both. A removed node comes back with its links. What you can undo is your own edits of this session, per graph."
                   "\n\nWhen. The clock button on the map shows the graph on any date. There is no step-by-step list of every change to one node in the app: the popup tells who added it and who changed it last."),
        },
        example={
            "ru": ("Анна вписала своё имя в «Настройках».\n\n"
                   "1. Она меняет у Платёжного сервиса «Экземпляров в продакшене» с 8 на 12. Внизу — «Изменено · Отменить»; во всплывающем окне — «изменено: Анна» и сегодняшняя дата.\n"
                   "2. Ошиблась — Ctrl+Z. Снова 8, внизу «Отменено · Вернуть». История не укоротилась: в ней правка и обратная ей правка; по часам на карте можно увидеть граф в ту минуту, когда стояло 12.\n"
                   "3. Она по ошибке удаляет Входной шлюз и отменяет удаление: узел вернулся вместе со связями к другим сервисам.\n"
                   "4. У Бориса открыт тот же граф. Через несколько секунд на его карте значение уже 8, а во всплывающем окне — «изменено: Анна»."),
            "de": ("Anna hat ihren Namen in den «Einstellungen» eingetragen.\n\n"
                   "1. Sie ändert beim Zahlungsdienst «Instanzen in Produktion» von 8 auf 12. Unten steht «Geändert · Rückgängig»; im Popup «zuletzt geändert von Anna» mit dem heutigen Datum.\n"
                   "2. Versehen — Strg+Z. Wieder 8, unten «Rückgängig gemacht · Wiederherstellen». Die Geschichte wird nicht kürzer: darin stehen die Bearbeitung und ihre Umkehrung; mit der Uhr auf der Karte lässt sich der Graph in der Minute ansehen, als 12 dastand.\n"
                   "3. Sie entfernt versehentlich das Edge-Gateway und macht es rückgängig: der Knoten ist samt seinen Verknüpfungen zu anderen Diensten zurück.\n"
                   "4. Boris hat denselben Graphen offen. Nach einigen Sekunden zeigt seine Karte schon 8, und im Popup steht «zuletzt geändert von Anna»."),
            "en": ("Anna has entered her name in “Settings”.\n\n"
                   "1. She changes Payment service's “Instances running in production” from 8 to 12. “Changed · Undo” shows at the bottom; the popup reads “last changed by Anna” with today's date.\n"
                   "2. A mistake — Ctrl+Z. It is 8 again, with “Undone · Redo” at the bottom. The history does not shrink: it holds the edit and its reversal; with the clock on the map you can see the graph at the minute it read 12.\n"
                   "3. She removes Edge gateway by mistake and undoes it: the node is back with its links to other services.\n"
                   "4. Boris has the same graph open. A few seconds later his map already shows 8, and the popup reads “last changed by Anna”."),
        },
        items=[
            sc(ru=("Вы по ошибке удалили Входной шлюз и нажали Ctrl+Z. Что теперь в истории графа?",
                   ["Удаление стёрто, история как до него",
                    "Удаление плюс новое изменение, вернувшее узел",
                    "Оба шага удалены, как только отмена прошла",
                    "Ничего: отмена не касается истории"], 1),
               de=("Sie haben das Edge-Gateway versehentlich entfernt und Strg+Z gedrückt. Was steht jetzt in der Geschichte des Graphen?",
                   ["Das Entfernen ist gelöscht, die Geschichte wie vorher",
                    "Das Entfernen plus eine neue Änderung, die den Knoten zurückholt",
                    "Beide Schritte sind gelöscht, sobald Rückgängig gelungen ist",
                    "Nichts: Rückgängig berührt die Geschichte nicht"], 1),
               en=("You removed Edge gateway by mistake and pressed Ctrl+Z. What is in the graph's history now?",
                   ["The removal is erased; the history is as before it",
                    "The removal plus a new change restoring the node",
                    "Both steps are deleted once the undo succeeds",
                    "Nothing: an undo does not touch the history"], 1)),
            sc(ru=("Анна добавила узел Сервис возвратов, а вчера Борис поправил его определение. Что покажет строка во всплывающем окне?",
                   ["«Добавлено: Борис · изменено: Борис, …» — последний автор становится единственным",
                    "«Добавлено: Анна · изменено: Борис, …» с датой вчерашней правки",
                    "«Добавлено: Анна · изменено: Анна, …» — правки определения не учитываются",
                    "Только дату создания узла"], 1),
               de=("Anna hat den Knoten Erstattungsdienst hinzugefügt, gestern hat Boris seine Definition korrigiert. Was zeigt die Zeile im Popup?",
                   ["«Hinzugefügt von Boris · zuletzt geändert von Boris am …» — der letzte Autor ersetzt alle",
                    "«Hinzugefügt von Anna · zuletzt geändert von Boris am …» mit dem Datum von gestern",
                    "«Hinzugefügt von Anna · zuletzt geändert von Anna am …» — Definitionen zählen nicht",
                    "Nur das Erstellungsdatum des Knotens"], 1),
               en=("Anna added the node Refund service; yesterday Boris corrected its definition. What does the popup line show?",
                   ["“Added by Boris · last changed by Boris on …” — the last author replaces everyone",
                    "“Added by Anna · last changed by Boris on …” with yesterday's date",
                    "“Added by Anna · last changed by Anna on …” — definition edits do not count",
                    "Only the date the node was made"], 1)),
            sc(ru=("Руководитель хочет пролистать во всплывающем окне Платёжного сервиса все его изменения по шагам. Что там есть на самом деле?",
                   ["Полный список изменений с авторами и датами",
                    "Кто добавил узел и кто и когда изменил его последним; прошлое — через часы на карте",
                    "Только дата создания узла",
                    "Ничего: история видна только в выгрузке графа"], 1),
               de=("Eine Teamleiterin möchte im Popup des Zahlungsdienstes alle seine Änderungen Schritt für Schritt durchblättern. Was steht dort wirklich?",
                   ["Eine vollständige Liste der Änderungen mit Autoren und Daten",
                    "Wer den Knoten hinzugefügt und wer ihn wann zuletzt geändert hat; Früheres über die Uhr auf der Karte",
                    "Nur das Erstellungsdatum des Knotens",
                    "Nichts: die Geschichte sieht man nur im Export des Graphen"], 1),
               en=("A team lead wants to page through every change to Payment service, step by step, in its popup. What is really there?",
                   ["A full list of changes with authors and dates",
                    "Who added the node and who last changed it, and when; the past through the clock on the map",
                    "Only the date the node was made",
                    "Nothing: the history shows only in an export of the graph"], 1)),
        ],
    ),

    # 7 ------------------------------------------------------------------------
    dict(
        id="as-of",
        kind=":definition",
        requires=["history-events"],
        source="src-readme",
        title={"ru": "Граф на дату",
               "de": "Der Graph zu einem Datum",
               "en": "The graph on a date"},
        definition={
            "ru": "Кнопка с часами на карте показывает, каким граф был в любой момент прошлого. Пока дата задана, правки выключены.",
            "de": "Die Uhr-Schaltfläche auf der Karte zeigt, wie der Graph zu jedem früheren Zeitpunkt aussah. Solange ein Datum gesetzt ist, ist Bearbeiten aus.",
            "en": "The clock button on the map shows what the graph was like at any moment in the past. While a date is set, editing is off.",
        },
        explain={
            "ru": ("Среди кнопок карты — часы, «Каким граф был на дату». Они открывают один вопрос и поле даты и времени. Задайте момент — карта и панели покажут граф таким, каким он был тогда, а кнопка подсвечена. Над картой надпись: «Вы смотрите граф на … — правки выключены.» и кнопка «Вернуться к сейчас»; в окне часов — «Сейчас». Выбор не запоминается: в следующий раз граф откроется текущим."
                   "\n\n==Пока дата задана, правки выключены:== кнопок правки нет, а попытка что-то записать отвечает «Вы смотрите прошлое состояние графа — правки выключены. Нажмите «Вернуться к сейчас».» Прошлое можно только смотреть — исправления вносятся в текущий граф."
                   "\n\nВторые часы ждут под «Дополнительно»: поле «Известно к» — «Показать только то, что граф успел узнать к этому моменту: правки, внесённые позже задним числом, не покажутся.» Обычно изменение попадает в граф в тот же миг, когда сделано, и оба поля дают одно и то же. Но изменение могут внести задним числом: оно помечено одной датой, а в граф пришло позже. Основное поле считает по дате самого изменения, «Известно к» — по тому, когда граф о нём узнал. Можно задать одно поле или оба."),
            "de": ("Unter den Schaltflächen der Karte ist die Uhr, «Wie der Graph an einem Datum aussah». Sie öffnet eine Frage und ein Feld für Datum und Uhrzeit. Setzen Sie einen Zeitpunkt — Karte und Panels zeigen den Graphen, wie er damals war, und die Schaltfläche ist hervorgehoben. Über der Karte steht «Sie sehen den Graphen am … — Bearbeiten ist aus.» mit der Schaltfläche «Zurück zu jetzt»; im Uhr-Fenster gibt es «Jetzt». Die Wahl wird nicht gespeichert: beim nächsten Mal öffnet sich der Graph aktuell."
                   "\n\n==Solange ein Datum gesetzt ist, ist Bearbeiten aus:== die Bearbeitungselemente fehlen, und ein Schreibversuch antwortet «Sie sehen einen früheren Stand des Graphen — Bearbeiten ist aus. Drücken Sie „Zurück zu jetzt“.» Die Vergangenheit kann man nur ansehen — Korrekturen gehen in den aktuellen Graphen."
                   "\n\nDie zweite Uhr wartet unter «Mehr»: das Feld «Bekannt bis» — «Nur zeigen, was der Graph bis dahin erfahren hatte: später rückwirkend eingetragene Änderungen bleiben weg.» Meist kommt eine Änderung in dem Moment in den Graphen, in dem sie gemacht wird, und beide Felder liefern dasselbe. Eine Änderung kann aber rückwirkend eingetragen werden: sie trägt ein Datum und kam später in den Graphen. Das Hauptfeld rechnet nach dem Datum der Änderung selbst, «Bekannt bis» danach, wann der Graph von ihr erfuhr. Sie können ein Feld setzen oder beide."),
            "en": ("Among the map's buttons is a clock, “The graph on a date”. It opens one question and a date-and-time field. Set a moment and the map and the panels show the graph as it was then, with the button highlighted. Over the map it says “You are looking at the graph on … — editing is off.” with a “Back to now” button; the clock window has “Now”. The choice is not kept: next time the graph opens as it is now."
                   "\n\n==While a date is set, editing is off:== the editing controls are absent, and an attempt to write answers “You are looking at a past state of the graph — editing is off. Press “Back to now”.” The past is only for looking — fixes go into the current graph."
                   "\n\nThe second clock waits under “More”: the “Known by” field — “Show only what the graph had been told by then: changes entered later with an earlier date stay out.” Usually a change enters the graph the moment it is made, and both fields give the same. But a change can be entered with an earlier date: it carries one date and reached the graph later. The main field goes by the change's own date, “Known by” by when the graph learned of it. You can set either field or both."),
        },
        example={
            "ru": ("В графе «Платформа — продакшен» есть изменение, которое ставит Платёжному сервису «Экземпляров в продакшене» 10. Оно помечено 20 ноября, а внесено в граф задним числом 3 декабря.\n\n"
                   "1. «Каким граф был на дату» — 25 ноября: у Платёжного сервиса 10 — изменение к тому дню уже было сделано.\n"
                   "2. Под «Дополнительно» «Известно к» — тоже 25 ноября: старое значение 8 — граф об изменении ещё не знал.\n"
                   "3. Вы пробуете поправить узел в этом срезе — правки выключены. «Вернуться к сейчас» — и граф снова текущий, можно править."),
            "de": ("In «Plattform — Produktion» gibt es eine Änderung, die beim Zahlungsdienst «Instanzen in Produktion» auf 10 setzt. Sie trägt das Datum 20. November, wurde aber erst am 3. Dezember rückwirkend eingetragen.\n\n"
                   "1. «Wie der Graph an einem Datum aussah» — 25. November: der Zahlungsdienst hat 10 — die Änderung war an dem Tag schon gemacht.\n"
                   "2. Unter «Mehr» «Bekannt bis» — ebenfalls 25. November: der alte Wert 8 — der Graph wusste noch nichts davon.\n"
                   "3. Sie versuchen, den Knoten in diesem Stand zu bearbeiten — Bearbeiten ist aus. «Zurück zu jetzt», und der Graph ist wieder aktuell und bearbeitbar."),
            "en": ("“Platform — production” holds a change setting Payment service's “Instances running in production” to 10. It is dated 20 November but was entered into the graph with that earlier date on 3 December.\n\n"
                   "1. “The graph on a date” — 25 November: Payment service shows 10 — the change had been made by that day.\n"
                   "2. Under “More”, “Known by” — also 25 November: the old value, 8 — the graph did not know of the change yet.\n"
                   "3. You try to edit the node in this past state — editing is off. “Back to now”, and the graph is current and editable again."),
        },
        items=[
            sc(ru=("Изменение помечено 20 ноября, а внесено в граф 3 декабря. Видно ли оно, если задать «Известно к» 25 ноября?",
                   ["Да: оно помечено датой раньше 25 ноября, а это и решает",
                    "Нет: к 25 ноября граф о нём ещё не знал",
                    "Да, но помеченное как будущее",
                    "Нет: такие изменения в граф не принимаются"], 1),
               de=("Eine Änderung trägt das Datum 20. November, wurde aber am 3. Dezember eingetragen. Ist sie bei «Bekannt bis» 25. November zu sehen?",
                   ["Ja: ihr Datum liegt vor dem 25. November, und das zählt",
                    "Nein: bis zum 25. November wusste der Graph nichts von ihr",
                    "Ja, aber als künftig markiert",
                    "Nein: solche Änderungen nimmt der Graph nicht an"], 1),
               en=("A change is dated 20 November but was entered into the graph on 3 December. Is it visible with “Known by” 25 November?",
                   ["Yes: its date is before 25 November, which is what counts",
                    "No: by 25 November the graph did not know of it",
                    "Yes, but marked as future",
                    "No: the graph does not take such changes"], 1)),
            sc(ru=("Задана дата — прошлая пятница. Вы хотите исправить опечатку в узле. Что произойдёт?",
                   ["Исправление ляжет в историю задним числом, на пятницу",
                    "Исправление применится к текущему графу, срез обновится",
                    "Правки выключены; сначала нажмите «Вернуться к сейчас»",
                    "Исправление сохранится предложением до возврата в настоящее"], 2),
               de=("Das Datum steht auf letztem Freitag. Sie wollen einen Tippfehler in einem Knoten korrigieren. Was passiert?",
                   ["Die Korrektur kommt rückdatiert auf Freitag in die Geschichte",
                    "Die Korrektur gilt für den aktuellen Graphen, der Stand aktualisiert sich",
                    "Bearbeiten ist aus; zuerst «Zurück zu jetzt» drücken",
                    "Die Korrektur wird bis zur Rückkehr als Vorschlag gespeichert"], 2),
               en=("The date is set to last Friday. You want to fix a typo in a node. What happens?",
                   ["The fix goes into the history backdated to Friday",
                    "The fix applies to the current graph and the past state refreshes",
                    "Editing is off; press “Back to now” first",
                    "The fix is kept as a proposal until you return to now"], 2)),
            sc(ru=("1 ноября вы скачали граф текстом для отчёта. Чтобы увидеть граф ровно таким, каким он был известен в тот день, что задать?",
                   ["Основную дату 1 ноября: важно, когда изменения помечены",
                    "Всё равно какое поле: оба всегда дают одно и то же",
                    "Ни одно: прошлое видно только в скачанном файле",
                    "«Известно к» 1 ноября: что граф к тому дню успел узнать"], 3),
               de=("Am 1. November haben Sie den Graphen als Text für einen Bericht heruntergeladen. Um den Graphen genau so zu sehen, wie er an dem Tag bekannt war — was setzen Sie?",
                   ["Das Hauptdatum 1. November: es zählt, welches Datum die Änderungen tragen",
                    "Egal welches Feld: beide liefern immer dasselbe",
                    "Keines: die Vergangenheit sieht man nur in der heruntergeladenen Datei",
                    "«Bekannt bis» 1. November: was der Graph bis dahin erfahren hatte"], 3),
               en=("On 1 November you downloaded the graph as text for a report. To see the graph exactly as it was known that day, what do you set?",
                   ["The main date, 1 November: what matters is the date changes carry",
                    "Either field: both always give the same",
                    "Neither: the past shows only in the downloaded file",
                    "“Known by” 1 November: what the graph had learned by then"], 3)),
        ],
    ),

    # 8 ------------------------------------------------------------------------
    dict(
        id="use-review",
        kind=":procedure",
        requires=["history-events", "views-save"],
        source="src-readme",
        title={"ru": "Просмотрено: что уже проверил человек",
               "de": "Geprüft: was ein Mensch schon angesehen hat",
               "en": "Reviewed: what a person has already checked"},
        definition={
            "ru": "Принятым узлом уже можно пользоваться, но отдельно видно, просмотрел ли его человек после последнего изменения. Отметку ставят на узел — или сразу на все узлы вида и связи между ними.",
            "de": "Ein angenommener Knoten ist schon nutzbar, aber man sieht eigens, ob ein Mensch ihn seit der letzten Änderung angesehen hat. Die Markierung kommt an einen Knoten — oder auf einmal an alle Knoten einer Ansicht und die Verbindungen zwischen ihnen.",
            "en": "An accepted node can already be used, but you also see whether a person has looked at it since it last changed. The mark goes on one node — or on all the nodes of a view and the links among them at once.",
        },
        explain={
            "ru": ("Граф заполняется быстрее, чем люди успевают его прочитать: «Принять все темы ({n})» приносит десятки узлов разом, а в большом графе их тысячи. Поэтому рядом с «принято» есть вторая отметка — «просмотрено»: человек посмотрел на узел или связь после того, как они в последний раз изменились. Всё новое — непросмотренное."
                   "\n\nВо всплывающем окне принятого узла есть строка: «Ещё никто не просмотрел» и кнопка «Отметить просмотренным». После нажатия — «Просмотрено: Анна, 2026-12-09» и кнопка «Снять отметку «просмотрено»»; внизу на миг «Отмечено просмотренным: 1». То же есть в меню узла (правый щелчок или долгое нажатие)."
                   "\n\nЧто ещё никто не смотрел. ==В выпадающем списке «Виды» первая строка — «Не просмотрено (N)»==: N — сколько принятых узлов графа никто не просмотрел; при нуле строки нет. Она открывает вид этих узлов — в строке вида написано «непросмотренные», и его можно сохранить, как любой вид. В строке вида (этого или любого другого) есть кнопка «Отметить просмотренными все {n} в этом виде». Она спрашивает на месте: «Отметить просмотренными эти {n} и связи между ними ({m})?» — «Отметить» или «Отмена». Одно нажатие отмечает и узлы, и связи между ними; связи отмечаются именно так."
                   "\n\nОтметка снимается сама, когда узел или связь меняет кто-то другой: название, определение, поля, статус. Ваши собственные правки отметку не снимают, цвет и значок типа — тоже. Отметку можно отменить, как любую правку: «Отменить» внизу или Ctrl+Z. В прошлом (часы на карте) и в общем примере кнопок отметки нет. «Скачать текстом (Markdown)» пишет у каждого узла, просмотрен ли он."),
            "de": ("Ein Graph füllt sich schneller, als Menschen ihn lesen können: «Alle Themen annehmen ({n})» bringt Dutzende Knoten auf einmal, ein großer Graph hat Tausende. Darum gibt es neben «angenommen» eine zweite Markierung — «geprüft»: ein Mensch hat den Knoten oder die Verbindung angesehen, seit sie sich zuletzt geändert haben. Alles Neue ist ungeprüft."
                   "\n\nIm Popup eines angenommenen Knotens gibt es eine Zeile: «Noch von niemandem geprüft» und die Schaltfläche «Als geprüft markieren». Danach steht dort «Geprüft von Anna am 2026-12-09» und «Markierung „geprüft“ entfernen»; unten kurz «Als geprüft markiert: 1». Dasselbe steht im Knotenmenü (Rechtsklick oder langes Drücken)."
                   "\n\nWas noch niemand angesehen hat. ==In der Ausklappliste «Ansichten» ist die erste Zeile «Nicht geprüft (N)»==: N — wie viele angenommene Knoten des Graphen niemand geprüft hat; bei null fehlt die Zeile. Sie öffnet eine Ansicht dieser Knoten — in der Ansichtsleiste steht «ungeprüft», und sie lässt sich speichern wie jede Ansicht. In der Ansichtsleiste (dieser oder jeder anderen Ansicht) gibt es «Alle {n} in dieser Ansicht als geprüft markieren». Sie fragt an Ort und Stelle: «Diese {n} und die {m} Verbindungen zwischen ihnen als geprüft markieren?» — «Markieren» oder «Abbrechen». Ein Klick markiert die Knoten und die Verbindungen zwischen ihnen; Verbindungen werden genau so markiert."
                   "\n\nDie Markierung fällt von selbst weg, wenn jemand anderes den Knoten oder die Verbindung ändert: Titel, Definition, Felder, Status. Ihre eigenen Bearbeitungen nehmen sie nicht weg, Farbe und Symbol eines Typs auch nicht. Eine Markierung lässt sich rückgängig machen wie jede Bearbeitung: «Rückgängig» unten oder Strg+Z. In der Vergangenheit (die Uhr auf der Karte) und im gemeinsamen Beispiel gibt es keine Markier-Schaltflächen. «Als Text herunterladen (Markdown)» schreibt bei jedem Knoten, ob er geprüft ist."),
            "en": ("A graph fills faster than people can read it: “Accept all topics ({n})” brings dozens of nodes at once, and a big graph holds thousands. So beside “accepted” there is a second mark, “reviewed”: a person has looked at the node or link since it last changed. Everything new is unreviewed."
                   "\n\nThe popup of an accepted node has a row: “Not reviewed yet” and a “Mark reviewed” button. After the tap it reads “Reviewed by Anna on 2026-12-09” with “Unmark reviewed”; “Marked reviewed: 1” shows briefly at the bottom. The node menu (right-click or a long press) has the same."
                   "\n\nWhat nobody has looked at yet. ==In the “Views” drop-down the first row is “Not reviewed (N)”==: N is how many accepted nodes of the graph nobody has reviewed; at zero the row is not there. It opens a view of those nodes — the view bar reads “unreviewed”, and it can be saved like any view. The view bar (of this view or any other) has “Mark all {n} in this view reviewed”. It asks in place: “Mark these {n} and the {m} links among them reviewed?” — “Mark” or “Cancel”. One tap marks the nodes and the links among them; this is how links get marked."
                   "\n\nThe mark comes off by itself when someone else changes the node or link: its title, definition, fields, status. Your own edits do not take it off, nor do a type's colour and icon. A mark is undone like any edit: “Undo” at the bottom or Ctrl+Z. In the past (the clock on the map) and in the shared example there are no mark buttons. “Download as text (Markdown)” says for each node whether it was reviewed."),
        },
        example={
            "ru": ("Вчера команда просмотрела весь граф «Платформа — продакшен» — строки «Не просмотрено» в «Видах» не было. Утром ассистент прочитал регламент, и Анна нажала «Принять все темы (14)».\n\n"
                   "1. Она открывает «Виды»: первая строка — «Не просмотрено (14)». Нажимает — на карте 14 новых узлов, в строке вида «непросмотренные».\n"
                   "2. Сервис возвратов она открывает и читает внимательно: «Отметить просмотренным». В окне — «Просмотрено: Анна, 2026-12-09».\n"
                   "3. Остальные 13 она проглядывает на карте и жмёт «Отметить просмотренными все 13 в этом виде»; вопрос «Отметить просмотренными эти 13 и связи между ними (9)?» — «Отметить». В «Видах» строки «Не просмотрено» больше нет.\n"
                   "4. Днём Борис меняет у Сервиса возвратов поле «Насколько плох простой». Отметка Анны снялась: узел снова в «Не просмотрено (1)»."),
            "de": ("Gestern hat das Team den ganzen Graphen «Plattform — Produktion» geprüft — in «Ansichten» gab es keine Zeile «Nicht geprüft». Morgens hat der Assistent ein Runbook gelesen, und Anna hat «Alle Themen annehmen (14)» gedrückt.\n\n"
                   "1. Sie öffnet «Ansichten»: die erste Zeile ist «Nicht geprüft (14)». Ein Klick — auf der Karte die 14 neuen Knoten, in der Ansichtsleiste «ungeprüft».\n"
                   "2. Den Erstattungsdienst öffnet sie und liest ihn genau: «Als geprüft markieren». Im Popup steht «Geprüft von Anna am 2026-12-09».\n"
                   "3. Die übrigen 13 sieht sie auf der Karte durch und drückt «Alle 13 in dieser Ansicht als geprüft markieren»; die Frage «Diese 13 und die 9 Verbindungen zwischen ihnen als geprüft markieren?» — «Markieren». In «Ansichten» ist die Zeile «Nicht geprüft» verschwunden.\n"
                   "4. Mittags ändert Boris beim Erstattungsdienst das Feld «Wie schlimm ein Ausfall ist». Annas Markierung ist weg: der Knoten steht wieder in «Nicht geprüft (1)»."),
            "en": ("Yesterday the team reviewed the whole of “Platform — production” — “Views” had no “Not reviewed” row. In the morning the assistant read a runbook, and Anna pressed “Accept all topics (14)”.\n\n"
                   "1. She opens “Views”: the first row is “Not reviewed (14)”. A tap, and the map shows the 14 new nodes; the view bar reads “unreviewed”.\n"
                   "2. She opens Refund service and reads it carefully: “Mark reviewed”. The popup reads “Reviewed by Anna on 2026-12-09”.\n"
                   "3. She looks over the other 13 on the map and presses “Mark all 13 in this view reviewed”; to “Mark these 13 and the 9 links among them reviewed?” she answers “Mark”. The “Not reviewed” row is gone from “Views”.\n"
                   "4. At noon Boris changes Refund service's “How bad an outage is”. Anna's mark has come off: the node is back in “Not reviewed (1)”."),
        },
        items=[
            sc(ru=("Анна отметила Платёжный сервис просмотренным. Потом Борис поменял у него поле «Экземпляров в продакшене». Что с отметкой?",
                   ["Осталась: однажды просмотренное остаётся просмотренным",
                    "Снялась: узел изменил кто-то другой, он снова непросмотренный",
                    "Перешла к Борису: теперь «Просмотрено: Борис»",
                    "Осталась, но узел стал предложением"], 1),
               de=("Anna hat den Zahlungsdienst als geprüft markiert. Danach ändert Boris sein Feld «Instanzen in Produktion». Was wird aus der Markierung?",
                   ["Sie bleibt: einmal geprüft bleibt geprüft",
                    "Sie fällt weg: jemand anderes hat den Knoten geändert, er ist wieder ungeprüft",
                    "Sie geht an Boris über: jetzt «Geprüft von Boris»",
                    "Sie bleibt, aber der Knoten wird zum Vorschlag"], 1),
               en=("Anna marked Payment service reviewed. Then Boris changed its “Instances running in production”. What happens to the mark?",
                   ["It stays: once reviewed, always reviewed",
                    "It comes off: someone else changed the node, so it is unreviewed again",
                    "It passes to Boris: now “Reviewed by Boris”",
                    "It stays, but the node becomes a proposal"], 1)),
            sc(ru=("В выпадающем списке «Виды» нет строки «Не просмотрено». Что это значит?",
                   ["Отметки «просмотрено» в этом графе выключены",
                    "Строка появляется только у сохранённых видов",
                    "Все принятые узлы графа кто-то просмотрел: при нуле строки нет",
                    "Граф слишком большой, чтобы их посчитать"], 2),
               de=("In der Ausklappliste «Ansichten» fehlt die Zeile «Nicht geprüft». Was bedeutet das?",
                   ["Markierungen „geprüft“ sind in diesem Graphen ausgeschaltet",
                    "Die Zeile erscheint nur bei gespeicherten Ansichten",
                    "Alle angenommenen Knoten hat jemand geprüft: bei null fehlt die Zeile",
                    "Der Graph ist zu groß, um sie zu zählen"], 2),
               en=("The “Views” drop-down has no “Not reviewed” row. What does that mean?",
                   ["Reviewed marks are switched off in this graph",
                    "The row appears only for saved views",
                    "Someone has reviewed every accepted node: at zero the row is not there",
                    "The graph is too big to count them"], 2)),
            sc(ru=("Как отметить просмотренными сразу 20 узлов вида и связи между ними?",
                   ["Только по одному, через всплывающее окно каждого узла",
                    "«Отметить просмотренными все 20 в этом виде» в строке вида, затем «Отметить»",
                    "Сохранить вид: сохранённые виды считаются просмотренными",
                    "Попросить ассистента — он отметит их сам"], 1),
               de=("Wie markieren Sie 20 Knoten einer Ansicht und die Verbindungen zwischen ihnen auf einmal als geprüft?",
                   ["Nur einzeln, über das Popup jedes Knotens",
                    "«Alle 20 in dieser Ansicht als geprüft markieren» in der Ansichtsleiste, dann «Markieren»",
                    "Die Ansicht speichern: gespeicherte Ansichten gelten als geprüft",
                    "Den Assistenten bitten — er markiert sie selbst"], 1),
               en=("How do you mark 20 nodes of a view and the links among them reviewed at once?",
                   ["Only one by one, through each node's popup",
                    "“Mark all 20 in this view reviewed” in the view bar, then “Mark”",
                    "Save the view: saved views count as reviewed",
                    "Ask the assistant — it marks them itself"], 1)),
        ],
    ),

]
