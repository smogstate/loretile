"""«Loretile для вашей команды», part 4 — the assistant: a document into
cards, asking it (commands, mentions, views by talking, in a conversation),
its limits and the daily budget. Same running example: «Платформа —
продакшен». Content only — kg/demo/build_courses.py builds the demo logs."""
from build_courses import sc


def P(*paras):
    """An explanation's paragraphs, one blank line apart."""
    return "\n\n".join(paras)


TOPICS = [
    # ------------------------------------------------------------------ 1
    dict(
        id="ai-documents",
        kind=":procedure",
        requires=["graph-edit", "onto-fields"],
        source="src-readme",
        title={"ru": "Документ в карточки",
               "de": "Ein Dokument in Karten",
               "en": "A document into cards"},
        definition={
            "ru": "Ассистент читает документ и предлагает узлы и связи карточками; в граф попадает только принятое, с той же проверкой, что и правка руками.",
            "de": "Der Assistent liest ein Dokument und schlägt Knoten und Verbindungen als Karten vor; in den Graphen kommt nur, was angenommen ist, mit derselben Prüfung wie eine Änderung von Hand.",
            "en": "The assistant reads a document and proposes nodes and links as cards; only what is accepted enters the graph, through the same check as an edit by hand.",
        },
        explain={
            "ru": P(
                "Знание часто уже записано: регламент, описание системы, заметки с совещания. «Ассистент» → скрепка «Прикрепить файл (md/txt/pdf)»; подходят и Word, и веб-страница. На графе данных ассистент сначала спросит, что сделать с файлом: «Добавить его содержимое в этот граф», добавить его типы в онтологию или извлечь из него новую онтологию. Длинный документ читается по частям.",
                "Ответ — карточки: узел с формой полей его типа, связь между двумя узлами. Пока они ждут, на карте видны пунктирные призраки. «Принять» — и узел в графе; «Отклонить» — призрак исчезает. ==Пока вы не нажали «Принять», в графе нет ничего нового.== «Принять все узлы (N)» берёт пачку, но оставляет вам то, что похоже на дубликат, выведено, а не процитировано, или в чём ИИ не уверен.",
                "«Принять всё, что предложит» — галочка на карточке файла: каждая часть принимается сама, по одной карточке, по правилам графа. Отклонённое проверкой остаётся карточкой с причиной, всё принятое так помечено непросмотренным. Сомнительное не пропадает: по каждому такому пункту открывается обсуждение, и решить его может любой коллега.",
            ),
            "de": P(
                "Wissen ist oft schon aufgeschrieben: eine Richtlinie, eine Systembeschreibung, Notizen aus einer Besprechung. «Assistent» → Büroklammer «Datei anhängen (md/txt/pdf)»; Word und Webseiten gehen auch. In einem Datengraphen fragt der Assistent zuerst, was mit der Datei geschehen soll: «Seinen Inhalt in diesen Graphen aufnehmen», seine Typen in die Ontologie aufnehmen oder eine neue Ontologie daraus gewinnen. Ein langes Dokument wird in Teilen gelesen.",
                "Die Antwort sind Karten: ein Knoten mit dem Formular der Felder seines Typs, eine Verbindung zwischen zwei Knoten. Solange sie warten, zeigt die Karte gestrichelte Geister. «Annehmen» — und der Knoten ist im Graphen; «Verwerfen» — der Geist verschwindet. ==Solange Sie nicht «Annehmen» klicken, ist nichts Neues im Graphen.== «Alle Knoten annehmen (N)» nimmt einen Stapel, lässt Ihnen aber, was wie ein Duplikat aussieht, geschlossen statt zitiert ist oder worin die KI unsicher ist.",
                "«Alles annehmen, was es vorschlägt» — ein Häkchen auf der Dateikarte: jeder Teil wird von selbst angenommen, Karte für Karte, nach den Regeln des Graphen. Was die Prüfung ablehnt, bleibt als Karte mit Grund, alles so Angenommene ist als nicht geprüft markiert. Zweifelhaftes geht nicht verloren: zu jedem solchen Punkt öffnet sich eine Diskussion, und jeder Kollege kann ihn entscheiden.",
            ),
            "en": P(
                "Knowledge is often written down already: a policy, a system description, meeting notes. “Assistant” → the paper clip “Attach a file (md/txt/pdf)”; Word and web pages work too. On a data graph the assistant first asks what to do with the file: “Add its content to this graph”, add its types to the ontology, or extract a new ontology from it. A long document is read in parts.",
                "The answer is cards: a node with the form of its type's fields, a link between two nodes. While they wait, the map shows dashed ghosts. “Accept” — and the node is in the graph; “Discard” — the ghost vanishes. ==Until you click “Accept”, nothing new is in the graph.== “Accept all nodes (N)” takes a batch but leaves you what looks like a duplicate, was inferred rather than quoted, or what the AI is unsure of.",
                "“Accept everything it proposes” — a tick on the file's card: each part is accepted by itself, card by card, by the graph's rules. What the check refuses stays as a card with the reason; everything accepted this way is marked not reviewed. Doubtful items are not lost: each one opens a conversation, and any colleague can decide it.",
            ),
        },
        example={
            "ru": "Заметка: «Сервис возвратов пишет в Базу платежей и принадлежит команде платежей». Приходят три карточки. У узла «Сервис» форма просит «Слаг», «Насколько плох простой» и «Дежурная смена, которую будят»; пока они пусты, «Принять» нет. Заполняете — принимаете. Связи «пишет в» и «принадлежит» — «Принять».",
            "de": "Eine Notiz: «Der Erstattungsdienst schreibt in die Zahlungsdatenbank und gehört dem Payments-Team». Drei Karten kommen. Beim Knoten «Dienst» verlangt das Formular «Slug», «Wie schlimm ein Ausfall ist» und «Die Bereitschaft, die alarmiert wird»; solange sie leer sind, gibt es kein «Annehmen». Ausfüllen — annehmen. Die Verbindungen «schreibt in» und «gehört zu» — «Annehmen».",
            "en": "A note: “The refunds service writes to the payments database and is owned by the payments team.” Three cards arrive. The “Service” node's form asks for “Slug”, “How bad an outage is” and “The rota that is paged”; while they are empty there is no “Accept”. Fill them in — accept. The links “writes to” and “owned by” — “Accept”.",
        },
        items=[
            sc(ru=("Ассистент прислал 10 карточек. Сколько новых узлов в графе, пока вы ничего не нажали?",
                   ["Ни одного: на карте только призраки-предложения", "Десять", "Столько, сколько он счёл верными", "Половина"], 0),
               de=("Der Assistent hat 10 Karten geschickt. Wie viele neue Knoten hat der Graph, solange Sie nichts geklickt haben?",
                   ["Keinen: auf der Karte sind nur Vorschlags-Geister", "Zehn", "So viele, wie er für richtig hält", "Die Hälfte"], 0),
               en=("The assistant sent 10 cards. How many new nodes are in the graph while you have clicked nothing?",
                   ["None: the map shows only proposal ghosts", "Ten", "As many as it judged right", "Half"], 0)),
            sc(ru=("«Принять всё, что предложит» включено, а одна связь нарушает правило онтологии. Что с ней?",
                   ["Остаётся карточкой с причиной отказа", "Записывается всё равно", "Исправляется сама", "Молча пропадает"], 0),
               de=("«Alles annehmen, was es vorschlägt» ist an, und eine Verbindung verletzt eine Regel der Ontologie. Was geschieht mit ihr?",
                   ["Sie bleibt als Karte mit dem Grund der Ablehnung", "Sie wird trotzdem geschrieben", "Sie korrigiert sich selbst", "Sie verschwindet still"], 0),
               en=("“Accept everything it proposes” is on, and one link breaks an ontology rule. What happens to it?",
                   ["It stays as a card with the reason it was refused", "It is written anyway", "It fixes itself", "It quietly disappears"], 0)),
            sc(ru=("Кто проверяет принятую карточку?",
                   ["Та же проверка, что и правку руками", "Никто: ассистенту верят", "Только администратор", "Коллеги на следующий день"], 0),
               de=("Wer prüft eine angenommene Karte?",
                   ["Dieselbe Prüfung wie eine Änderung von Hand", "Niemand: dem Assistenten wird vertraut", "Nur ein Administrator", "Die Kollegen am nächsten Tag"], 0),
               en=("Who checks an accepted card?",
                   ["The same check as an edit by hand", "No one: the assistant is trusted", "Only an administrator", "Colleagues the next day"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 2
    dict(
        id="ai-asking",
        kind=":procedure",
        requires=["ai-documents", "work-views", "work-conversations"],
        source="src-readme",
        title={"ru": "Спросить ассистента: команды, упоминания, виды",
               "de": "Den Assistenten fragen: Befehle, Erwähnungen, Ansichten",
               "en": "Asking the assistant: commands, mentions, views"},
        definition={
            "ru": "Ассистент отвечает по всему графу; / даёт команды без ИИ, @ точно называет узел, а вид можно собрать разговором.",
            "de": "Der Assistent antwortet aus dem ganzen Graphen; / gibt Befehle ohne KI, @ nennt einen Knoten genau, und eine Ansicht lässt sich im Gespräch bauen.",
            "en": "The assistant answers from the whole graph; / gives commands without the AI, @ names a node exactly, and a view can be built by talking.",
        },
        explain={
            "ru": P(
                "Спросите словами: «Кто владеет базой платежей?» Ассистент не гадает по карте — он ищет в графе и показывает каждый поиск строкой в чате, поэтому видно, на чём держится ответ. Узлы в ответе названы так, что их можно открыть.",
                "@ и начало названия — Loretile подскажет узлы, и ассистент будет знать, какой именно вы имели в виду: «Платёжный сервис» не спутается с «Событиями платежей». / в начале сообщения открывает список команд: найти, открыть или сохранить вид, показать дневной лимит. Они выполняются сразу, без ИИ-модели, и лимит не тратят.",
                "«Покажи платёжный сервис и всё, что он вызывает, на два шага» — на карте появится вид-черновик; уточняйте словами и попросите сохранить. ==Ассистент ничего не пишет в граф сам и вид без просьбы не сохраняет.== В обсуждении его зовут «Спросить ассистента» или упоминанием, и там он тоже только предлагает карточки, а принимает их человек.",
            ),
            "de": P(
                "Fragen Sie in Worten: «Wem gehört die Zahlungsdatenbank?» Der Assistent rät nicht anhand der Karte — er sucht im Graphen und zeigt jede Suche als Zeile im Chat, so sieht man, worauf die Antwort beruht. Knoten in der Antwort sind so genannt, dass man sie öffnen kann.",
                "@ und der Anfang eines Titels — Loretile schlägt Knoten vor, und der Assistent weiß, welchen genau Sie meinen: «Zahlungsdienst» wird nicht mit «Zahlungsereignisse» verwechselt. / am Anfang einer Nachricht öffnet die Liste der Befehle: suchen, eine Ansicht öffnen oder speichern, das Tageslimit zeigen. Sie laufen sofort, ohne KI-Modell, und verbrauchen kein Limit.",
                "«Zeig den Zahlungsdienst und alles, was er aufruft, zwei Schritte weit» — auf der Karte erscheint ein Ansichtsentwurf; verfeinern Sie in Worten und bitten Sie ums Speichern. ==Der Assistent schreibt nichts selbst in den Graphen und speichert keine Ansicht ungefragt.== In einer Diskussion holt man ihn mit «Den Assistenten fragen» oder einer Erwähnung, und auch dort schlägt er nur Karten vor; annehmen tut ein Mensch.",
            ),
            "en": P(
                "Ask in words: “Who owns the payments database?” The assistant does not guess from the map — it searches the graph and shows each search as a line in the chat, so you see what the answer rests on. Nodes in the answer are named so you can open them.",
                "@ and the start of a title — Loretile suggests nodes, and the assistant knows exactly which one you meant: “Payment service” is not confused with “Payment events”. / at the start of a message opens the list of commands: find, open or save a view, show the daily limit. They run at once, without the AI model, and spend nothing of the limit.",
                "“Show the payment service and everything it calls, two steps out” — a draft view appears on the map; refine it in words and ask for it to be saved. ==The assistant writes nothing into the graph by itself and saves no view unasked.== In a conversation it is called by “Ask the assistant” or a mention, and there too it only proposes cards; a person accepts them.",
            ),
        },
        example={
            "ru": "«Что пишет в @База платежей?» — две строки поиска, ответ: «Платёжный сервис» и «Сервис главной книги». «Покажи их на карте» — вид-черновик. /save Платежи — вид сохранён, а ИИ-модель для этого не вызывалась.",
            "de": "«Was schreibt in @Zahlungsdatenbank?» — zwei Suchzeilen, die Antwort: «Zahlungsdienst» und «Hauptbuch-Dienst». «Zeig sie auf der Karte» — ein Ansichtsentwurf. /save Zahlungen — die Ansicht ist gespeichert, und das KI-Modell wurde dafür nicht gerufen.",
            "en": "“What writes to @Payments database?” — two search lines, the answer: “Payment service” and “Ledger service”. “Show them on the map” — a draft view. /save Payments — the view is saved, and the AI model was not called for it.",
        },
        items=[
            sc(ru=("Как ассистент находит ответ?",
                   ["Ищет в графе, и каждый поиск виден в чате", "Смотрит на то, что сейчас на карте", "Отвечает по памяти", "Спрашивает автора графа"], 0),
               de=("Wie findet der Assistent seine Antwort?",
                   ["Er sucht im Graphen, und jede Suche ist im Chat zu sehen", "Er schaut, was gerade auf der Karte ist", "Er antwortet aus dem Gedächtnis", "Er fragt den Autor des Graphen"], 0),
               en=("How does the assistant find its answer?",
                   ["It searches the graph, and each search shows in the chat", "It looks at what is on the map now", "It answers from memory", "It asks whoever made the graph"], 0)),
            sc(ru=("Команда, набранная после / …",
                   ["Выполняется сразу, без ИИ-модели, и лимит не тратит", "Уходит ИИ-модели как вопрос", "Работает только у администратора", "Меняет онтологию"], 0),
               de=("Ein Befehl nach / …",
                   ["läuft sofort, ohne KI-Modell, und verbraucht kein Limit", "geht als Frage an das KI-Modell", "funktioniert nur für Administratoren", "ändert die Ontologie"], 0),
               en=("A command typed after / …",
                   ["Runs at once, without the AI model, and spends no limit", "Goes to the AI model as a question", "Works only for administrators", "Changes the ontology"], 0)),
            sc(ru=("Ассистент собрал вид по вашей просьбе. Сохранён ли он?",
                   ["Нет, пока вы не попросите", "Да, всегда", "Да, и закреплён для всех", "Да, если вид большой"], 0),
               de=("Der Assistent hat auf Ihre Bitte eine Ansicht gebaut. Ist sie gespeichert?",
                   ["Nein, bis Sie darum bitten", "Ja, immer", "Ja, und für alle angeheftet", "Ja, wenn sie groß ist"], 0),
               en=("The assistant built a view at your request. Is it saved?",
                   ["No, not until you ask", "Yes, always", "Yes, and pinned for everyone", "Yes, if it is large"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 3
    dict(
        id="ai-limits",
        kind=":principle",
        requires=["ai-asking"],
        source="src-readme",
        title={"ru": "Границы ассистента и дневной лимит",
               "de": "Die Grenzen des Assistenten und das Tageslimit",
               "en": "The assistant's limits and the daily limit"},
        definition={
            "ru": "Ассистент читает и предлагает, а пишет в граф человек; дневной лимит ограничивает, сколько текста ассистент прочтёт и напишет за сутки.",
            "de": "Der Assistent liest und schlägt vor, in den Graphen schreibt ein Mensch; das Tageslimit begrenzt, wie viel Text der Assistent an einem Tag liest und schreibt.",
            "en": "The assistant reads and proposes, a person writes to the graph; the daily limit caps how much text the assistant reads and writes in a day.",
        },
        explain={
            "ru": P(
                "Что ассистенту можно: читать весь граф, искать, собирать виды, предлагать карточки. Чего нельзя: записать правку без человека, сохранить вид без просьбы, закрыть обсуждение. Его предложения проходят ту же проверку, что и ваши, а на принятой правке стоит имя того, кто её принял.",
                "Ассистент ошибается: путает похожие названия, выводит то, чего в документе нет. Поэтому карточки помечены — вывод, а не цитата; похоже на дубликат; ИИ не уверен. ==Принятое без чтения помечено непросмотренным==, и «Не просмотрено (N)» соберёт его, чтобы человек прочитал.",
                "Дневной лимит: каждый вопрос и каждый прочитанный документ расходуют единицы текста — сколько ИИ-модель прочла и написала. Запрос, который перешёл бы лимит, не отправляется, и чат говорит об этом. «Настройки» → «Дневной лимит ассистента» показывает сегодняшний расход и меняет число; /budget — сколько осталось. Команды с / работают и тогда, когда лимит исчерпан.",
            ),
            "de": P(
                "Was der Assistent darf: den ganzen Graphen lesen, suchen, Ansichten bauen, Karten vorschlagen. Was nicht: eine Änderung ohne einen Menschen schreiben, eine Ansicht ungefragt speichern, eine Diskussion schließen. Seine Vorschläge durchlaufen dieselbe Prüfung wie Ihre, und an einer angenommenen Änderung steht der Name dessen, der sie angenommen hat.",
                "Der Assistent irrt sich: er verwechselt ähnliche Titel, schließt auf etwas, das nicht im Dokument steht. Darum sind Karten markiert — geschlossen, nicht zitiert; mögliches Duplikat; die KI ist unsicher. ==Was ungelesen angenommen wurde, ist als nicht geprüft markiert==, und «Nicht geprüft (N)» sammelt es, damit ein Mensch es liest.",
                "Das Tageslimit: jede Frage und jedes gelesene Dokument verbraucht Texteinheiten — wie viel das KI-Modell gelesen und geschrieben hat. Eine Anfrage, die das Limit überschreiten würde, geht nicht hinaus, und der Chat sagt es. «Einstellungen» → «Tageslimit des Assistenten» zeigt den heutigen Verbrauch und ändert die Zahl; /budget zeigt, was übrig ist. Befehle mit / funktionieren auch, wenn das Limit erschöpft ist.",
            ),
            "en": P(
                "What the assistant may do: read the whole graph, search, build views, propose cards. What it may not: write an edit without a person, save a view unasked, close a conversation. Its proposals go through the same check as yours, and an accepted edit carries the name of whoever accepted it.",
                "The assistant makes mistakes: it confuses similar titles, infers what the document does not say. So cards are marked — inferred, not quoted; possible duplicate; the AI is unsure. ==What was accepted unread is marked not reviewed==, and “Not reviewed (N)” gathers it for a person to read.",
                "The daily limit: every question and every document read spends units of text — how much the AI model read and wrote. A request that would go over the limit is not sent, and the chat says so. “Settings” → “The assistant's daily limit” shows today's use and changes the number; /budget shows what is left. Commands with / work even when the limit is spent.",
            ),
        },
        example={
            "ru": "Утром вы отдали ассистенту три регламента, к обеду /budget: израсходовано почти всё. Следующий вопрос не уходит — чат говорит, что дневной лимит ассистента исчерпан. Команды с / работают. «Настройки» → «Дневной лимит ассистента»: поднять число — или продолжить завтра.",
            "de": "Morgens haben Sie dem Assistenten drei Richtlinien gegeben, mittags zeigt /budget: fast alles verbraucht. Die nächste Frage geht nicht hinaus — der Chat sagt, dass das Tageslimit des Assistenten erreicht ist. Befehle mit / funktionieren. «Einstellungen» → «Tageslimit des Assistenten»: die Zahl erhöhen — oder morgen weitermachen.",
            "en": "In the morning you gave the assistant three policies; by lunch /budget says almost everything is spent. The next question is not sent — the chat says the assistant's daily limit is reached. Commands with / still work. “Settings” → “The assistant's daily limit”: raise the number — or carry on tomorrow.",
        },
        items=[
            sc(ru=("Вы приняли карточку ассистента. Чьё имя стоит на правке?",
                   ["Ваше", "Ассистента", "Автора документа", "Ничьё"], 0),
               de=("Sie haben eine Karte des Assistenten angenommen. Wessen Name steht an der Änderung?",
                   ["Ihrer", "Der des Assistenten", "Der des Dokumentautors", "Keiner"], 0),
               en=("You accepted the assistant's card. Whose name is on the edit?",
                   ["Yours", "The assistant's", "The document author's", "No one's"], 0)),
            sc(ru=("Запрос к ассистенту перешёл бы дневной лимит. Что будет?",
                   ["Он не отправится, и чат объяснит почему", "Он уйдёт, а лимит сдвинется", "Ответ придёт короче", "Граф станет только для чтения"], 0),
               de=("Eine Anfrage an den Assistenten würde das Tageslimit überschreiten. Was passiert?",
                   ["Sie geht nicht hinaus, und der Chat sagt warum", "Sie geht hinaus, und das Limit verschiebt sich", "Die Antwort kommt kürzer", "Der Graph wird schreibgeschützt"], 0),
               en=("A request to the assistant would go over the daily limit. What happens?",
                   ["It is not sent, and the chat says why", "It is sent and the limit moves", "The answer comes shorter", "The graph becomes read-only"], 0)),
            sc(ru=("Что ассистент может сделать сам, без человека?",
                   ["Читать граф и предлагать карточки", "Записать правку в граф", "Закрыть обсуждение", "Сохранить вид без просьбы"], 0),
               de=("Was darf der Assistent selbst, ohne einen Menschen?",
                   ["Den Graphen lesen und Karten vorschlagen", "Eine Änderung in den Graphen schreiben", "Eine Diskussion schließen", "Eine Ansicht ungefragt speichern"], 0),
               en=("What may the assistant do by itself, without a person?",
                   ["Read the graph and propose cards", "Write an edit to the graph", "Close a conversation", "Save a view unasked"], 0)),
        ],
    ),
]
