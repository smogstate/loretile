"""Course «Loretile for your team», part 1 «Using Loretile», second half: the
assistant (a document into cards, asking it, past conversations and its daily
limit) and the Settings page. Written for a team lead. Content for
build_courses.py (see its docstring); ru, de, en written natively."""
from build_courses import sc


TOPICS = [
    # ------------------------------------------------------------------ 1
    dict(
        id="use-assistant-open",
        kind=":procedure",
        requires=["use-map-navigate"],
        source="src-readme",
        title={"ru": "Ассистент: документ в карточки",
               "de": "Assistent: ein Dokument in Karten",
               "en": "The assistant: a document into cards"},
        definition={
            "ru": "Ассистент — чат рядом с картой. Он читает приложенный документ и предлагает узлы и связи "
                  "карточками; пока вы их не приняли, это лишь предложения — пунктирные призраки на карте.",
            "de": "Der Assistent ist der Chat neben der Karte. Er liest ein angehängtes Dokument und schlägt Knoten "
                  "und Verknüpfungen als Karten vor; bis Sie annehmen, sind es nur Vorschläge — gestrichelte Geister auf "
                  "der Karte.",
            "en": "The assistant is the chat beside the map. It reads a document you attach and proposes nodes and "
                  "links as cards; until you accept them they are only proposals — dashed ghosts on the map.",
        },
        explain={
            "ru": "Ассистент переносит в граф то, что уже написано в документах: описания, заметки, регламенты."
                  "\n\n"
                  "1. Откройте ассистента: кнопка «Ассистент» на панели кнопок у карты, тот же пункт в меню (☰) или "
                  "в палитре (Ctrl+K). Второе нажатие на кнопку возвращает к карте.\n"
                  "2. Нажмите скрепку «Прикрепить файл (md/txt/pdf)» или введите /attach. Подходят PDF, Word (.docx), "
                  "веб-страница (.html), .md и .txt. Можно и просто вставить текст в поле.\n"
                  "3. Отправьте. Длинный документ читается по частям: полоса показывает, какая часть идёт; «Стоп» "
                  "прерывает чтение.\n"
                  "4. Разберите карточки. Пока они ждут, предложения видны на карте пунктирными призраками. «Принять» — "
                  "предложение становится узлом графа, с той же проверкой, что и правка на карте. «Отклонить» — "
                  "карточка и её призрак исчезают. Черновик материала принимается кнопкой «Принять (черновик)».\n"
                  "5. Поправьте карточку до принятия. Если в онтологии графа у типа есть поля, карточка узла — это форма "
                  "этих полей. Пока обязательное поле пусто, кнопки «Принять» нет, а внизу написано «Не хватает "
                  "обязательных полей: … — заполните, чтобы принять.» Название и определение правятся уже на карте."
                  "\n\n"
                  "==Пока вы не нажали «Принять», в графе нет ни одного нового узла== — только призраки-предложения. "
                  "«Принять все темы (N)» принимает пачку разом, но оставляет вам карточки с пометкой «Похоже на «…» — "
                  "не дубликат ли?» и «вывод, не цитата»: рядом написано «N — посмотрите сами»."
                  "\n\n"
                  "Осторожно: проверка графа работает и после «Принять». Если связь нарушает правило онтологии, "
                  "карточка помечается отказом и снова принять её нельзя — остаётся «Отклонить». Подробнее — в части "
                  "«Графы», тема «Документы в карточки».",
            "de": "Der Assistent bringt in den Graphen, was schon in Dokumenten steht: Beschreibungen, Notizen, "
                  "Betriebshandbücher."
                  "\n\n"
                  "1. Öffnen Sie den Assistenten: die Schaltfläche «Assistent» in der Leiste an der Karte, derselbe "
                  "Eintrag im Menü (☰) oder in der Palette (Strg+K). Ein zweiter Klick auf die Schaltfläche führt "
                  "zurück zur Karte.\n"
                  "2. Klicken Sie auf die Büroklammer «Datei anhängen (md/txt/pdf)» oder tippen Sie /attach. Es gehen "
                  "PDF, Word (.docx), eine Webseite (.html), .md und .txt. Sie können den Text auch einfach einfügen.\n"
                  "3. Senden Sie ab. Ein langes Dokument wird in Teilen gelesen: ein Balken zeigt den Teil, «Stopp» "
                  "bricht das Lesen ab.\n"
                  "4. Gehen Sie die Karten durch. Solange sie warten, stehen die Vorschläge als gestrichelte Geister auf der "
                  "Karte. «Annehmen» macht den Vorschlag zum Knoten des Graphen, mit derselben Prüfung wie eine "
                  "Bearbeitung auf der Karte. «Verwerfen» entfernt Karte und Geist. Ein Materialentwurf wird mit "
                  "«Annehmen (Entwurf)» übernommen.\n"
                  "5. Korrigieren Sie vor dem Annehmen. Hat ein Typ in der Ontologie des Graphen Felder, ist eine Knotenkarte "
                  "das Formular dieser Felder. Solange ein Pflichtfeld leer ist, fehlt «Annehmen», und unten steht «Es "
                  "fehlen Pflichtfelder: … — ausfüllen, um anzunehmen.» Titel und Definition ändern Sie danach auf der "
                  "Karte."
                  "\n\n"
                  "==Solange Sie nicht «Annehmen» drücken, kommt kein neuer Knoten in den Graphen== — nur "
                  "Vorschläge als Geister. «Alle Themen annehmen (N)» nimmt einen Stapel auf einmal, lässt aber die "
                  "Karten mit «Ähnelt «…» — ein Duplikat?» und «Schlussfolgerung, kein Zitat» für Sie liegen: daneben "
                  "steht «N — selbst prüfen»."
                  "\n\n"
                  "Achtung: Die Prüfung des Graphen gilt auch nach «Annehmen». Verletzt eine Verknüpfung eine Regel des "
                  "Ontologie, wird die Karte als abgelehnt markiert und lässt sich nicht noch einmal annehmen — es bleibt "
                  "«Verwerfen». Mehr im Teil «Graphen», Thema «Dokumente zu Karten».",
            "en": "The assistant brings into the graph what is already written down: descriptions, notes, runbooks."
                  "\n\n"
                  "1. Open the assistant: the “Assistant” button in the button bar by the map, the same entry in the "
                  "menu (☰), or in the palette (Ctrl+K). Pressing the button again takes you back to the map.\n"
                  "2. Press the paperclip “Attach a file (md/txt/pdf)” or type /attach. PDF, Word (.docx), a web page "
                  "(.html), .md and .txt all work. You can also just paste text into the field.\n"
                  "3. Send it. A long document is read in parts: a bar shows which part is being read; “Stop” ends "
                  "the reading.\n"
                  "4. Go through the cards. While they wait, the proposals show on the map as dashed ghosts. “Accept” "
                  "makes a proposal a node of the graph, with the same check as an edit on the map. “Discard” drops "
                  "the card and its ghost. A draft of material is taken with “Accept (draft)”.\n"
                  "5. Fix a card before you accept it. When a type in the graph's ontology has fields, a node card is the "
                  "form of those fields. While a required field is empty there is no “Accept”, and the card says "
                  "“Required fields missing: … — fill them in to accept.” The title and definition you edit later, on "
                  "the map."
                  "\n\n"
                  "==Until you press “Accept”, no new node is in the graph== — only proposals, drawn as ghosts. “Accept "
                  "all topics (N)” takes a batch at once, but leaves you the cards marked “Looks like «…» — a "
                  "duplicate?” and “inference, not a quote”: beside it, “N to check yourself”."
                  "\n\n"
                  "Pitfall: the graph's check still runs after “Accept”. If a link breaks a rule of the ontology, the "
                  "card is marked refused and cannot be accepted again — only “Discard” is left. More in the part "
                  "“Graphs”, topic “Documents into cards”.",
        },
        example={
            "ru": "«Платформа — продакшен» открыта. У вас заметка о новом сервисе: «Индексатор поиска читает Базу "
                  "каталога и получает события из очереди Изменения каталога».\n"
                  "1. Скрепка → заметка.md → отправить. Приходят три карточки, на карте пунктиром — Индексатор поиска и "
                  "две связи.\n"
                  "2. Карточка «Сервис» «Индексатор поиска»: форма полей, внизу «Не хватает обязательных полей: Слаг, "
                  "Насколько плох простой — заполните, чтобы принять.» Вписываете в «Слаг» короткое имя индексатора "
                  "строчными буквами, в поле «Насколько плох простой» выбираете «Обычный» — появилась «Принять». "
                  "Нажимаете: в графе новый узел.\n"
                  "3. «Индексатор поиска —читает из→ База каталога», под ней пометка «оба названы в одном предложении». "
                  "«Принять».\n"
                  "4. «Индексатор поиска —читает очередь→ Изменения каталога» — «Принять».\n"
                  "5. Ничего лишнего: отклонённая карточка уносит свой призрак, и узлом он так и не становится.",
            "de": "«Plattform — Produktion» ist offen. Sie haben eine Notiz zu einem neuen Dienst: „Der Suchindexer liest "
                  "die Katalogdatenbank und bekommt Ereignisse aus der Queue Katalogänderungen.“\n"
                  "1. Büroklammer → notiz.md → senden. Drei Karten kommen, gestrichelt auf der Karte: Suchindexer und zwei "
                  "Verknüpfungen.\n"
                  "2. Karte «Dienst» «Suchindexer»: das Formular, darunter «Es fehlen Pflichtfelder: Slug, Wie schlimm "
                  "ein Ausfall ist — ausfüllen, um anzunehmen.» Sie tragen unter «Slug» einen kurzen Namen des Indexers "
                  "in Kleinbuchstaben ein und wählen bei «Wie schlimm ein Ausfall ist» «Standard» — «Annehmen» "
                  "erscheint. Ein Klick: der Knoten steht im Graphen.\n"
                  "3. «Suchindexer —liest aus→ Katalogdatenbank», darunter der Vermerk «beide im selben Satz genannt». "
                  "«Annehmen».\n"
                  "4. «Suchindexer —konsumiert→ Katalogänderungen» — «Annehmen».\n"
                  "5. Nichts Überflüssiges: eine verworfene Karte nimmt ihren Geist mit, ein Knoten wird daraus nie.",
            "en": "“Platform — production” is open. You have a note about a new service: “Search indexer reads the "
                  "Catalog database and gets events from the Catalog changes queue.”\n"
                  "1. Paperclip → note.md → send. Three cards arrive; on the map, dashed: Search indexer and two links.\n"
                  "2. The Service card “Search indexer”: a form, and below it “Required fields missing: Slug, How bad an "
                  "outage is — fill them in to accept.” You type a short lower-case name for the indexer under “Slug” "
                  "and pick “Standard” under “How bad an outage is” — “Accept” appears. One press: the node is in the "
                  "graph.\n"
                  "3. “Search indexer —reads from→ Catalog database”, marked “both named in one sentence”. “Accept”.\n"
                  "4. “Search indexer —consumes→ Catalog changes” — “Accept”.\n"
                  "5. Nothing extra: a discarded card takes its ghost with it, and it never becomes a node.",
        },
        items=[
            sc(ru=("Вы приложили регламент, пришло 12 карточек, и вы закрыли вкладку, ничего не нажав. Что теперь в графе?",
                   ["Ни одного нового узла: 12 предложений-призраков, карточки ждут в разговоре",
                    "Все 12 узлов: закрытие вкладки принимает карточки",
                    "Ничего, и карточки тоже пропали вместе с вкладкой",
                    "Только узлы, в которых ИИ-модель была уверена, — уже принятые"], 0),
               de=("Sie haben ein Handbuch angehängt, 12 Karten sind gekommen, und Sie schließen den Tab, ohne etwas "
                   "zu drücken. Was steht jetzt im Graphen?",
                   ["Kein neuer Knoten: 12 Vorschläge als Geister, die Karten warten im Gespräch",
                    "Alle 12 Knoten: das Schließen des Tabs nimmt die Karten an",
                    "Nichts, und auch die Karten sind mit dem Tab verschwunden",
                    "Nur die Knoten, bei denen das KI-Modell sicher war, schon angenommen"], 0),
               en=("You attached a runbook, 12 cards arrived, and you closed the tab without pressing anything. What is "
                   "in the graph now?",
                   ["No new node: 12 proposals as ghosts; the cards wait in the conversation",
                    "All 12 nodes: closing the tab accepts the cards",
                    "Nothing, and the cards are gone with the tab too",
                    "Only the nodes the AI model was sure about, already accepted"], 0)),
            sc(ru=("На карточке «Сервис» написано «Не хватает обязательных полей: Слаг, Насколько плох простой — "
                   "заполните, чтобы принять.», кнопки «Принять» нет. Что делать?",
                   ["Нажать «Принять все темы» — пачка обходит проверку полей",
                    "Отклонить и завести сервис вручную — иначе никак",
                    "Заполнить в карточке «Слаг» и «Насколько плох простой»",
                    "Принять, а поля дописать потом на карте"], 2),
               de=("Auf einer Dienst-Karte steht «Es fehlen Pflichtfelder: Slug, Wie schlimm ein Ausfall ist — "
                   "ausfüllen, um anzunehmen.», «Annehmen» fehlt. Was tun Sie?",
                   ["«Alle Themen annehmen» drücken — der Stapel umgeht die Feldprüfung",
                    "Verwerfen und den Dienst von Hand anlegen — anders geht es nicht",
                    "«Slug» und «Wie schlimm ein Ausfall ist» in der Karte ausfüllen",
                    "Annehmen und die Felder später auf der Karte nachtragen"], 2),
               en=("A Service card says “Required fields missing: Slug, How bad an outage is — fill them in to "
                   "accept.” and has no “Accept”. What do you do?",
                   ["Press “Accept all topics” — a batch skips the field check",
                    "Discard it and add the service by hand — there is no other way",
                    "Fill in “Slug” and “How bad an outage is” on the card",
                    "Accept it and add the fields later on the map"], 2)),
            sc(ru=("Рядом с «Принять все темы (8)» написано «2 — посмотрите сами: похоже на дубликат или вывод». Вы "
                   "нажали кнопку. Что с этими двумя карточками тем?",
                   ["Приняты вместе с восемью, с пометкой «сомнительно»",
                    "Остались: пачка не берёт помеченные карточки",
                    "Отклонены как дубликаты",
                    "Отправлены ИИ-модели на повторное чтение"], 1),
               de=("Neben «Alle Themen annehmen (8)» steht «2 — selbst prüfen: mögliches Duplikat oder Schlussfolgerung». "
                   "Sie drücken die Schaltfläche. Was ist mit diesen zwei Themenkarten?",
                   ["Mit den acht angenommen, als zweifelhaft markiert",
                    "Sie bleiben: der Stapel nimmt markierte Karten nie",
                    "Als Duplikate verworfen",
                    "Zum erneuten Lesen ans KI-Modell geschickt"], 1),
               en=("Beside “Accept all topics (8)” it says “2 to check yourself: a possible duplicate or an inference”. "
                   "You press the button. What about those two topic cards?",
                   ["Accepted with the eight, marked as doubtful",
                    "They stay: a batch never takes a flagged card",
                    "Discarded as duplicates",
                    "Sent back to the AI model to be read again"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 2
    dict(
        id="use-assistant-ask",
        kind=":procedure",
        requires=["use-assistant-open"],
        source="src-readme",
        title={"ru": "Спросить ассистента, «/» и «@»",
               "de": "Den Assistenten fragen, «/» und «@»",
               "en": "Asking the assistant, “/” and “@”"},
        definition={
            "ru": "Ассистенту можно задавать вопросы о графе и просить показать часть графа на карте. Сообщение с «/» — "
                  "команда, она выполняется без ИИ-модели; «@» вставляет узел графа.",
            "de": "Sie können dem Assistenten Fragen zum Graphen stellen und ihn bitten, einen Teil davon auf der Karte "
                  "zu zeigen. Eine Nachricht mit «/» ist ein Befehl, er läuft ohne KI-Modell; «@» fügt einen Knoten ein.",
            "en": "You can ask the assistant about the graph and have it show part of the graph on the map. A message "
                  "starting with “/” is a command and runs without the AI model; “@” puts in a node of the graph.",
        },
        explain={
            "ru": "Ассистент отвечает по всему графу, а не по тому, что сейчас видно на карте: прежде чем ответить, "
                  "он сам ищет в графе. Каждый такой поиск виден в чате строкой «запрос: …». На один ответ — не больше "
                  "30 кругов поиска; дальше он отвечает тем, что нашёл."
                  "\n\n"
                  "1. Спросите словами: «Какие критичные сервисы пишут в Базу заказов?»\n"
                  "2. Попросите показать: «Покажи Платёжный сервис и всё, что он вызывает, на два шага». На карте "
                  "появится вид — черновик. Уточняйте: «убери Сервис главной книги».\n"
                  "3. Сохраните, если вид нужен: «сохрани как «Вызовы платежей»». Сам ассистент вид не сохраняет — "
                  "только когда вы попросили. Сохранённый так вид помнит ваши просьбы: в списке «Виды» на карте у "
                  "него есть «Спросить снова».\n"
                  "4. Наберите «/» в начале сообщения — появится список команд, которые применимы сейчас. Они "
                  "выполняются сразу, без ИИ-модели, и дневной лимит ассистента не тратят: /new, /sessions, /stop (только "
                  "пока читается документ из нескольких частей), /attach, /find <слова>, /views, /view <название>, "
                  "/save <название> и /home (только когда на карте вид), /back (когда есть куда вернуться), "
                  "/graph <название>, /graphs, /budget, /help.\n"
                  "5. Наберите «@» и начало названия — Loretile подскажет подходящие узлы. Выберите стрелками и Tab. В "
                  "чате текст останется как набран, а ассистент будет знать, какой именно узел вы имели в виду."
                  "\n\n"
                  "Совет: ==спрашивайте с «@», когда названия похожи== — «@Платёжный сервис» не перепутается с «События "
                  "платежей». Подробнее — в части «Графы», темы «Команды и @-упоминания» и «Виды в разговоре».",
            "de": "Der Assistent antwortet über den ganzen Graphen, nicht nur über das, was gerade auf der Karte zu sehen "
                  "ist: Bevor er antwortet, sucht er selbst im Graphen. Jede solche Suche steht im Chat als Zeile "
                  "«Abfrage: …». Pro Antwort höchstens 30 Suchrunden; danach antwortet er mit dem Gefundenen."
                  "\n\n"
                  "1. Fragen Sie in Worten: „Welche kritischen Dienste schreiben in die Bestelldatenbank?“\n"
                  "2. Bitten Sie um eine Ansicht: „Zeig den Zahlungsdienst und alles, was er aufruft, zwei Schritte "
                  "tief.“ Auf der Karte erscheint eine Ansicht — ein Entwurf. Verfeinern Sie: „nimm den "
                  "Hauptbuch-Dienst heraus“.\n"
                  "3. Speichern Sie, wenn Sie die Ansicht brauchen: „speichere sie als «Zahlungsaufrufe»“. Von sich aus "
                  "speichert der Assistent nichts — nur auf Ihre Bitte. Eine so gespeicherte Ansicht kennt Ihre Bitten: "
                  "in der Liste «Ansichten» auf der Karte hat sie «Erneut fragen».\n"
                  "4. Tippen Sie «/» am Anfang einer Nachricht — die Befehle, die gerade passen, erscheinen. Sie laufen "
                  "sofort, ohne KI-Modell, und verbrauchen nichts vom Tageslimit des Assistenten: /new, /sessions, /stop "
                  "(nur während ein mehrteiliges Dokument gelesen wird), /attach, /find <Wörter>, /views, /view <Titel>, "
                  "/save <Titel> und /home (nur mit einer Ansicht auf der Karte), /back (wenn es einen Schritt zurück "
                  "gibt), /graph <Titel>, /graphs, /budget, /help.\n"
                  "5. Tippen Sie «@» und den Anfang eines Titels — Loretile schlägt passende Knoten vor. Wählen Sie mit "
                  "den Pfeilen und Tab. Im Chat bleibt der Text wie getippt, und der Assistent weiß, welchen Knoten Sie "
                  "genau meinen."
                  "\n\n"
                  "Tipp: ==Fragen Sie mit «@», wenn Titel einander ähneln== — «@Zahlungsdienst» wird nicht mit "
                  "«Zahlungsereignisse» verwechselt. Mehr im Teil «Graphen», Themen «Befehle und @-Erwähnungen» und "
                  "«Ansichten im Gespräch».",
            "en": "The assistant answers over the whole graph, not just what the map shows right now: before it answers, "
                  "it searches the graph itself. Each search shows in the chat as a “looked up: …” line. At most 30 "
                  "rounds of searching per answer; then it answers with what it found."
                  "\n\n"
                  "1. Ask in words: “Which critical services write to the Orders database?”\n"
                  "2. Ask it to show: “Show Payment service and everything it calls, two steps deep.” A view appears on "
                  "the map — a draft. Refine it: “take Ledger service out”.\n"
                  "3. Save it if you need it: “save it as ‘Payment calls’”. The assistant never saves a view on its "
                  "own — only when you ask. A view saved this way remembers your requests: in the “Views” drop-down on "
                  "the map it has “Ask again”.\n"
                  "4. Type “/” at the start of a message — the commands that apply right now appear. They run at once, "
                  "with no AI model, and take nothing from the assistant's daily limit: /new, /sessions, /stop (only "
                  "while a document of several parts is read), /attach, /find <words>, /views, /view <title>, "
                  "/save <title> and /home (only while a view is on the map), /back (when there is a step to go back "
                  "to), /graph <title>, /graphs, /budget, /help.\n"
                  "5. Type “@” and the start of a title — Loretile suggests matching nodes. Pick one with the arrows and "
                  "Tab. The chat keeps your text as typed, and the assistant knows exactly which node you meant."
                  "\n\n"
                  "Tip: ==ask with “@” when titles are alike== — “@Payment service” is not mixed up with “Payment "
                  "events”. More in the part “Graphs”, topics “Commands and @mentions” and “Views by talking”.",
        },
        example={
            "ru": "В «Платформе — продакшен»:\n"
                  "1. «Кто владеет @Скоринг мошенничества и что он вызывает?» — две строки «запрос: …», ответ: "
                  "Команда платежей, вызывает Сервис учётных записей.\n"
                  "2. «Покажи Платёжный сервис и его соседей» — на карте черновик вида.\n"
                  "3. /save Платежи — «Вид «Платежи» сохранён». ИИ-модель не вызывалась, лимит не тронут.\n"
                  "4. /home — снова вся карта. /view Платежи — вид вернулся.",
            "de": "In «Plattform — Produktion»:\n"
                  "1. „Wem gehört @Betrugsbewertung und was ruft sie auf?“ — zwei Zeilen «Abfrage: …», die Antwort: "
                  "dem Payments-Team, sie ruft den Identitätsdienst auf.\n"
                  "2. „Zeig den Zahlungsdienst und seine Nachbarn“ — ein Entwurf einer Ansicht auf der Karte.\n"
                  "3. /save Zahlungen — «Ansicht „Zahlungen“ gespeichert». Kein Aufruf des KI-Modells, das Limit bleibt "
                  "unberührt.\n"
                  "4. /home — wieder die ganze Karte. /view Zahlungen — die Ansicht ist zurück.",
            "en": "In “Platform — production”:\n"
                  "1. “Who owns @Fraud scoring and what does it call?” — two “looked up: …” lines, then the answer: "
                  "Payments team; it calls Identity service.\n"
                  "2. “Show Payment service and its neighbours” — a draft view on the map.\n"
                  "3. /save Payments — “View «Payments» saved”. No AI model call; the limit is untouched.\n"
                  "4. /home — the whole map again. /view Payments — the view is back.",
        },
        items=[
            sc(ru=("Ассистент построил по вашей просьбе вид «сервисы команды платежей». Вы закрыли вкладку, не сказав "
                   "«сохрани». Что с видом?",
                   ["Сохранён как личный вид",
                    "Не сохранён: это был черновик",
                    "Сохранён и сразу закреплён для всей команды",
                    "Записан в историю графа"], 1),
               de=("Der Assistent hat auf Ihre Bitte die Ansicht „Dienste des Payments-Teams“ gebaut. Sie schließen den "
                   "Tab, ohne „speichere“ zu sagen. Was ist mit der Ansicht?",
                   ["Als persönliche Ansicht gespeichert",
                    "Nicht gespeichert: ein Entwurf",
                    "Gespeichert und für alle angeheftet",
                    "In die Historie des Graphen geschrieben"], 1),
               en=("At your request the assistant built a view “the payments team's services”. You close the tab without "
                   "saying “save”. What happens to the view?",
                   ["It is saved as a personal view",
                    "It was a draft — it is not saved",
                    "It is saved and pinned for everyone",
                    "It is written into the graph's history"], 1)),
            sc(ru=("Дневной лимит ассистента исчерпан. Что из этого всё ещё сработает?",
                   ["Вопрос «что вызывает Платёжный сервис?»",
                    "Просьба построить вид словами",
                    "Чтение приложенного PDF",
                    "Команда /find платёж"], 3),
               de=("Das Tageslimit des Assistenten ist erreicht. Was davon funktioniert noch?",
                   ["Die Frage „was ruft der Zahlungsdienst auf?“",
                    "Die Bitte, eine Ansicht in Worten zu bauen",
                    "Das Lesen eines angehängten PDF",
                    "Der Befehl /find Zahlung"], 3),
               en=("The assistant's daily limit is spent. Which of these still works?",
                   ["The question “what does Payment service call?”",
                    "Asking in words for a view",
                    "Reading an attached PDF",
                    "The command /find payment"], 3)),
            sc(ru=("Вы набрали /save Платежи, но на карте нет вида — вся карта. Что ответит чат?",
                   ["Сохранит всю карту целиком как новый вид «Платежи»",
                    "Передаст просьбу ИИ-модели",
                    "«Действие /save сейчас ни к чему не применимо.»",
                    "«Нет действия /save.»"], 2),
               de=("Sie tippen /save Zahlungen, aber auf der Karte ist keine Ansicht — die ganze Karte. Was antwortet der Chat?",
                   ["Er speichert die ganze Karte als Ansicht „Zahlungen“",
                    "Er gibt die Bitte an das KI-Modell weiter",
                    "«Der Befehl /save passt gerade auf nichts.»",
                    "«Keinen Befehl /save.»"], 2),
               en=("You type /save Payments, but no view is on — the map shows the whole graph. What does the chat answer?",
                   ["It saves the whole map, every node, as the view “Payments”",
                    "It passes the request to the AI model",
                    "“The command /save has nothing to act on right now.”",
                    "“No command /save.”"], 2)),
        ],
    ),
    # ------------------------------------------------------------------ 3
    dict(
        id="use-assistant-history",
        kind=":procedure",
        requires=["use-assistant-ask"],
        source="src-readme",
        title={"ru": "Прошлые разговоры и дневной лимит ассистента",
               "de": "Frühere Gespräche und das Tageslimit des Assistenten",
               "en": "Past conversations and the assistant's daily limit"},
        definition={
            "ru": "Разговоры с ассистентом сохраняются вместе с неразобранными карточками, и они только ваши; к прошлому можно "
                  "вернуться. Работу ассистента ограничивает дневной лимит, он считается в единицах текста.",
            "de": "Gespräche mit dem Assistenten bleiben erhalten, samt offenen Karten, und sie gehören nur Ihnen; zu einem früheren können "
                  "Sie zurück. Die Arbeit des Assistenten begrenzt ein Tageslimit, gezählt in Texteinheiten.",
            "en": "Conversations with the assistant are kept, open cards included, and they are yours alone; you can go back to a "
                  "past one. The assistant's work is capped by a daily limit, counted in units of text.",
        },
        explain={
            "ru": "Разговор — это рабочий стол: сообщения, открытые карточки, приложенный файл. Он переживает "
                  "перезагрузку страницы. Разговор только ваш: коллега его не видит, а вы не видите её разговоров. "
                  "Общий для всех — только сам граф."
                  "\n\n"
                  "1. Новый разговор: значок карандаша «Новый разговор» в шапке ассистента или /new. Текущий уходит в "
                  "прошлые, ничего не удаляется. Если в нём есть неразобранные карточки, ассистент спросит: «Не разобрано "
                  "предложений: N.» — «Отложить» (карточки останутся в том разговоре), «Отклонить все» или «Отмена».\n"
                  "2. Найти прошлый: /sessions покажет список «Прошлые разговоры (открыть: /sessions название):». "
                  "Разговор называется вашими первыми словами в нём. /sessions платежи откроет тот, в названии которого есть эти "
                  "слова. В палитре (Ctrl+K) прошлые разговоры стоят в группе «Автор» с пометкой «беседа».\n"
                  "3. Открыть: открытый сейчас разговор уходит в прошлые, выбранный становится текущим — с карточками, "
                  "как вы их оставили."
                  "\n\n"
                  "Дневной лимит ассистента: каждый вопрос ассистенту и каждый прочитанный им документ расходуют "
                  "единицы текста — сколько ИИ-модель прочла и написала. За сутки (по UTC) их не больше лимита; по "
                  "умолчанию 400000, меняется в Настройках, раздел «Дневной лимит ассистента». /budget покажет, сколько "
                  "израсходовано и сколько осталось. ==Запрос, который перешёл бы лимит, не отправляется== — чат скажет: "
                  "«Дневной лимит ассистента исчерпан (…) — запрос не отправлен. Поднимите лимит в Настройках или "
                  "продолжите завтра.» Команды с «/» работают и тогда."
                  "\n\n"
                  "Осторожно: хранится не больше 30 прошлых разговоров и последние 80 сообщений каждого; текст "
                  "приложенного файла при уходе разговора в прошлые не сохраняется.",
            "de": "Ein Gespräch ist eine Werkbank: Nachrichten, offene Karten, die angehängte Datei. Es übersteht ein "
                  "Neuladen der Seite. Es gehört nur Ihnen: Ihre Kollegin sieht Ihre Gespräche nicht und Sie ihre nicht. "
                  "Gemeinsam ist allen nur der Graph selbst."
                  "\n\n"
                  "1. Neues Gespräch: das Stiftsymbol «Neues Gespräch» im Kopf des Assistenten oder /new. Das aktuelle "
                  "kommt zu den früheren, nichts wird gelöscht. Hat es offene Karten, fragt der Assistent: «Nicht "
                  "geprüfte Vorschläge: N.» — «Für später aufheben» (die Karten bleiben in jenem Gespräch), «Alle "
                  "verwerfen» oder «Abbrechen».\n"
                  "2. Ein früheres finden: /sessions zeigt «Frühere Gespräche (öffnen: /sessions Titel):». Ein Gespräch "
                  "heißt nach Ihren ersten Worten darin. /sessions zahlungen öffnet das, in dessen Titel diese Wörter "
                  "stehen. In der Palette (Strg+K) stehen frühere Gespräche in der Gruppe «Autor» mit «Gespräch».\n"
                  "3. Öffnen: das offene Gespräch kommt zu den früheren, das gewählte wird das aktuelle — mit den Karten, "
                  "wie Sie sie verlassen haben."
                  "\n\n"
                  "Das Tageslimit des Assistenten: jede Frage an den Assistenten und jedes Dokument, das er liest, "
                  "verbraucht Texteinheiten — so viel, wie das KI-Modell gelesen und geschrieben hat. Pro Tag (UTC) "
                  "sind es höchstens so viele wie das Limit; voreingestellt 400000, änderbar in den Einstellungen, "
                  "Abschnitt «Tageslimit des Assistenten». /budget zeigt, wie viel verbraucht ist und wie viel bleibt. "
                  "==Eine Anfrage, die das Limit überschreiten würde, wird nicht gesendet== — der Chat sagt: «Das "
                  "Tageslimit des Assistenten ist erreicht (…) — die Anfrage wurde nicht gesendet. Erhöhen Sie das Limit "
                  "in den Einstellungen oder machen Sie morgen weiter.» Befehle mit «/» laufen trotzdem."
                  "\n\n"
                  "Achtung: Aufbewahrt werden höchstens 30 frühere Gespräche und die letzten 80 Nachrichten je Gespräch; "
                  "der Text einer angehängten Datei geht verloren, sobald das Gespräch zu den früheren kommt.",
            "en": "A conversation is a workbench: the messages, the open cards, the attached file. It survives a page "
                  "reload. It is yours alone: a colleague does not see your conversations, nor you hers. "
                  "What everyone shares is the graph itself."
                  "\n\n"
                  "1. A new conversation: the pencil icon “New conversation” in the assistant's header, or /new. The "
                  "current one joins the past ones; nothing is deleted. If it has open cards, the assistant asks: "
                  "“Undecided proposals: N.” — “Keep for later” (the cards stay in that conversation), “Discard all” "
                  "or “Cancel”.\n"
                  "2. Find a past one: /sessions lists “Past conversations (reopen one: /sessions title):”. A "
                  "conversation is called by your first words in it. /sessions payments opens the one whose title "
                  "holds those words. In the palette (Ctrl+K) past conversations sit in the “Author” group, marked "
                  "“conversation”.\n"
                  "3. Open it: the open conversation joins the past ones, the chosen one becomes current — with its "
                  "cards as you left them."
                  "\n\n"
                  "The assistant's daily limit: every question to the assistant and every document it reads uses "
                  "units of text — as much as the AI model read and wrote. A day (UTC) holds no more than the limit; "
                  "400000 by default, changed in Settings, section “The assistant's daily limit”. /budget shows what is "
                  "used and what is left. ==A request that would cross the limit is not sent== — the chat says: “The "
                  "assistant's daily limit is spent (…) — the request was not sent. Raise the limit in Settings or "
                  "continue tomorrow.” Commands with “/” still run."
                  "\n\n"
                  "Pitfall: at most 30 past conversations are kept, and the last 80 messages of each; an attached "
                  "file's text is dropped when its conversation joins the past ones.",
        },
        example={
            "ru": "Понедельник: вы написали «Разбери регламент платёжной команды», приложили его и оставили 6 карточек. "
                  "Вторник: нужно спросить о другом.\n"
                  "1. /new → «Не разобрано предложений: 6.» → «Отложить».\n"
                  "2. Спрашиваете про Базу заказов, получаете ответ.\n"
                  "3. /sessions регламент → понедельничный разговор снова текущий, 6 карточек на месте; вторничный ушёл "
                  "в прошлые.\n"
                  "4. Вечером вопрос не уходит: дневной лимит ассистента исчерпан. /budget: израсходовано 391870 из "
                  "400000, осталось 8130. Поднимаете лимит в Настройках — или ждёте следующих суток.",
            "de": "Montag: Sie schreiben „Lies das Handbuch des Payments-Teams“, hängen es an und lassen 6 Karten liegen. "
                  "Dienstag: Sie wollen etwas anderes fragen.\n"
                  "1. /new → «Nicht geprüfte Vorschläge: 6.» → «Für später aufheben».\n"
                  "2. Sie fragen nach der Bestelldatenbank und bekommen die Antwort.\n"
                  "3. /sessions handbuch → das Montagsgespräch ist wieder aktuell, die 6 Karten sind da; das vom "
                  "Dienstag ist bei den früheren.\n"
                  "4. Abends geht eine Frage nicht mehr raus: das Tageslimit des Assistenten ist erreicht. /budget: "
                  "verbraucht 391870 von 400000, übrig 8130. Sie erhöhen das Limit in den Einstellungen — oder warten "
                  "auf den nächsten Tag.",
            "en": "Monday: you wrote “Go through the payments team's runbook”, attached it and left 6 cards. Tuesday: you "
                  "want to ask about something else.\n"
                  "1. /new → “Undecided proposals: 6.” → “Keep for later”.\n"
                  "2. You ask about the Orders database and get the answer.\n"
                  "3. /sessions runbook → Monday's conversation is current again, its 6 cards in place; Tuesday's has "
                  "joined the past ones.\n"
                  "4. In the evening a question is not sent: the assistant's daily limit is spent. /budget: 391870 of "
                  "400000 used, 8130 left. You raise the limit in Settings — or wait for the next day.",
        },
        items=[
            sc(ru=("Коллега спрашивает, где ваш вчерашний разговор с ассистентом о Базе платежей: у неё его нет. Почему?",
                   ["Разговоры с ассистентом только ваши: другим они не видны",
                    "Его удалила команда /new",
                    "Разговоры хранятся только сутки, потом удаляются",
                    "Она не открыла тот же граф"], 0),
               de=("Eine Kollegin fragt nach Ihrem gestrigen Gespräch mit dem Assistenten über die Zahlungsdatenbank: "
                   "bei ihr ist es nicht da. Warum?",
                   ["Gespräche mit dem Assistenten gehören nur Ihnen: andere sehen sie nicht",
                    "Der Befehl /new hat es gelöscht",
                    "Gespräche bleiben nur einen Tag und werden dann gelöscht",
                    "Sie hat nicht denselben Graphen geöffnet"], 0),
               en=("A colleague asks where yesterday's conversation with the assistant about the Payments database is: "
                   "she does not have it. Why?",
                   ["Conversations with the assistant are yours alone: others do not see them",
                    "The /new command deleted it",
                    "Conversations are kept for one day only, then deleted",
                    "She has not opened the same graph"], 0)),
            sc(ru=("В разговоре 5 неразобранных карточек, вы нажали «Новый разговор» и выбрали «Отложить». Где карточки?",
                   ["Приняты в граф",
                    "Отклонены",
                    "Перенесены вместе с вами в новый разговор",
                    "В том разговоре, среди прошлых"], 3),
               de=("Im Gespräch liegen 5 offene Karten; Sie drücken «Neues Gespräch» und wählen «Für später aufheben». "
                   "Wo sind die Karten?",
                   ["In den Graphen übernommen",
                    "Verworfen",
                    "Mit Ihnen ins neue Gespräch verschoben",
                    "In jenem Gespräch, bei den früheren"], 3),
               en=("A conversation has 5 open cards; you press “New conversation” and choose “Keep for later”. Where are "
                   "the cards?",
                   ["Accepted into the graph",
                    "Discarded",
                    "Moved along with you into the new conversation",
                    "In that conversation, among the past ones"], 3)),
            sc(ru=("Сегодня израсходовано 398000 из 400000 единиц дневного лимита ассистента. Вы просите прочитать "
                   "длинный документ. Что произойдёт?",
                   ["Документ прочитается, лимит превысится один раз",
                    "Запрос не отправится: он перешёл бы лимит",
                    "Прочитается часть, остальное — завтра само",
                    "Лимит сам поднимется до конца дня"], 1),
               de=("Heute sind 398000 von 400000 Einheiten des Tageslimits verbraucht. Sie lassen ein langes Dokument "
                   "lesen. Was passiert?",
                   ["Es wird gelesen, das Limit einmal überschritten",
                    "Die Anfrage geht nicht raus: das Limit würde überschritten",
                    "Ein Teil wird gelesen, der Rest morgen von selbst",
                    "Das Limit erhöht sich bis zum Abend von selbst"], 1),
               en=("Today 398000 of the assistant's 400000 daily units are used. You ask for a long document to be read. "
                   "What happens?",
                   ["It is read anyway, crossing the limit just this once",
                    "The request is not sent: it would cross the limit",
                    "Part is read, the rest tomorrow by itself",
                    "The limit raises itself for the rest of the day"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 4
    dict(
        id="use-settings",
        kind=":procedure",
        requires=["use-first-visit"],
        source="src-readme",
        title={"ru": "Настройки", "de": "Einstellungen", "en": "Settings"},
        definition={
            "ru": "Страница «Настройки»: язык и тема, какая ИИ-модель работает в ассистенте, дневной лимит ассистента и "
                  "ваше имя автора.",
            "de": "Die Seite «Einstellungen»: Sprache und Design, welches KI-Modell im Assistenten arbeitet, das "
                  "Tageslimit des Assistenten und Ihr Name als Autor·in.",
            "en": "The “Settings” page: language and theme, which AI model the assistant runs on, the assistant's daily "
                  "limit and your name as an author.",
        },
        explain={
            "ru": "Настройки открываются из меню (☰) → «Настройки» или значком шестерёнки «Настройки» в шапке "
                  "ассистента. Разделов четыре."
                  "\n\n"
                  "1. «Общие». «Язык» — RU, DE, EN: язык интерфейса. Новые темы в графе всё равно помечаются языком "
                  "самого графа; язык интерфейса берётся только для пустого графа. «Тема» — «Светлая», «Тёмная» или "
                  "«Как в системе».\n"
                  "2. «Ассистент» — строка «ИИ-модель: …». Это только сведения: какую ИИ-модель получает ассистент, "
                  "решает тот, кто запускает Loretile для вашей команды; здесь её не меняют.\n"
                  "3. «Дневной лимит ассистента» — число и строка о сегодняшнем расходе: сколько единиц текста из лимита "
                  "ушло и сколько было запросов. Запрос, который перешёл бы лимит, не отправляется. Уменьшите число, "
                  "если хотите тратить меньше, или увеличьте, если день большого разбора документов.\n"
                  "4. «Автор» — «Ваше имя стоит на каждом вашем изменении — видно, кто что добавил.» Поле «имя» и "
                  "кнопка «Сохранить» («Имя записано»). ==Имя подписывает каждое ваше изменение== и записывается в "
                  "граф: в истории узла и в скачанной копии видно, кто что добавил."
                  "\n\n"
                  "Рядом, в том же меню (☰), — «Показать тур»: короткий обход карты, если хочется пройти его заново."
                  "\n\n"
                  "Совет: пока имени нет, ваши правки подписаны случайной меткой вместо имени. Впишите имя сразу — "
                  "и каждая следующая правка будет подписана им.",
            "de": "Die Einstellungen öffnen Sie über das Menü (☰) → «Einstellungen» oder das Zahnrad «Einstellungen» im "
                  "Kopf des Assistenten. Es gibt vier Abschnitte."
                  "\n\n"
                  "1. «Allgemein». «Sprache» — RU, DE, EN: die Sprache der Oberfläche. Neue Themen in einem Graphen "
                  "tragen trotzdem die Sprache des Graphen; die Oberflächensprache gilt nur für einen leeren Graphen. "
                  "«Design» — «Hell», «Dunkel» oder «Systemeinstellung».\n"
                  "2. «Assistent» — die Zeile «KI-Modell: …». Nur zur Information: welches KI-Modell der Assistent "
                  "bekommt, entscheidet, wer Loretile für Ihr Team betreibt; hier wird es nicht geändert.\n"
                  "3. «Tageslimit des Assistenten» — eine Zahl und eine Zeile zum heutigen Verbrauch: wie viele "
                  "Texteinheiten des Limits verbraucht sind und wie viele Anfragen es gab. Eine Anfrage, die das Limit "
                  "überschreiten würde, wird nicht gesendet. Senken Sie die Zahl, um weniger zu verbrauchen, oder "
                  "erhöhen Sie sie für einen Tag mit vielen Dokumenten.\n"
                  "4. «Autor·in» — «Ihr Name steht an jeder Ihrer Änderungen — man sieht, wer was hinzugefügt hat.» "
                  "Das Feld «Name» und «Speichern» («Name gespeichert»). ==Der Name zeichnet jede Ihrer Änderungen== "
                  "und wird in den Graphen geschrieben: in der Historie eines Knotens und in einer heruntergeladenen "
                  "Kopie sieht man, wer was hinzugefügt hat."
                  "\n\n"
                  "Daneben, im selben Menü (☰): «Tour zeigen» — ein kurzer Rundgang über die Karte, wenn Sie ihn noch "
                  "einmal sehen möchten."
                  "\n\n"
                  "Tipp: Solange kein Name eingetragen ist, tragen Ihre Änderungen eine zufällige Kennung statt eines "
                  "Namens. Tragen Sie den Namen gleich ein — dann zeichnet er jede weitere Änderung.",
            "en": "Open Settings from the menu (☰) → “Settings”, or with the gear “Settings” in the assistant's header. "
                  "There are four sections."
                  "\n\n"
                  "1. “General”. “Language” — RU, DE, EN: the interface language. New topics in a graph are still "
                  "stamped with the graph's own language; the interface language counts only for an empty graph. "
                  "“Theme” — “Light”, “Dark” or “System default”.\n"
                  "2. “Assistant” — the line “AI model: …”. It only informs: which AI model the assistant gets is "
                  "decided by whoever runs Loretile for your team; it is not changed here.\n"
                  "3. “The assistant's daily limit” — a number and a line on today's use: how many units of text of "
                  "the limit are used and how many requests there were. A request that would cross the limit is not "
                  "sent. Lower the number to spend less, or raise it for a day of reading many documents.\n"
                  "4. “Author” — “Your name is on every change you make — everyone sees who added what.” The field "
                  "“name” and “Save” (“Name saved”). ==The name signs every change you make== and is written into the "
                  "graph: a node's history and a downloaded copy show who added what."
                  "\n\n"
                  "Next to it, in the same menu (☰): “Show the tour” — a short walk round the map, if you want to see "
                  "it again."
                  "\n\n"
                  "Tip: until you enter a name, your edits carry a random tag instead of a name. Enter it right away "
                  "— and every edit after that is signed with it.",
        },
        example={
            "ru": "Новая коллега из платёжной команды открывает Loretile впервые.\n"
                  "1. Меню → «Настройки». «Язык»: DE — интерфейс на немецком. Граф «Платформа — продакшен» остаётся "
                  "русским: её новые узлы получат его язык.\n"
                  "2. «Тема» — «Тёмная».\n"
                  "3. «Ассистент»: «ИИ-модель: …» — менять тут нечего.\n"
                  "4. «Дневной лимит ассистента»: 400000 → 200000.\n"
                  "5. «Автор»: «Лена (платежи)» → «Сохранить». Её первая правка поля «Экземпляров в продакшене» у "
                  "Платёжного сервиса в истории узла подписана этим именем.",
            "de": "Eine neue Kollegin aus dem Payments-Team öffnet Loretile zum ersten Mal.\n"
                  "1. Menü → «Einstellungen». «Sprache»: EN — die Oberfläche ist englisch. Der Graph «Plattform — "
                  "Produktion» bleibt deutsch: ihre neuen Knoten tragen seine Sprache.\n"
                  "2. «Design» — «Dunkel».\n"
                  "3. «Assistent»: «KI-Modell: …» — hier ist nichts zu ändern.\n"
                  "4. «Tageslimit des Assistenten»: 400000 → 200000.\n"
                  "5. «Autor·in»: „Lena (Payments)“ → «Speichern». Ihre erste Änderung am Feld «Instanzen in "
                  "Produktion» des Zahlungsdienstes trägt in der Historie des Knotens diesen Namen.",
            "en": "A new colleague from the payments team opens Loretile for the first time.\n"
                  "1. Menu → “Settings”. “Language”: DE — the interface is German. The graph “Platform — production” "
                  "stays English: her new nodes are stamped with its language.\n"
                  "2. “Theme” — “Dark”.\n"
                  "3. “Assistant”: “AI model: …” — nothing to change here.\n"
                  "4. “The assistant's daily limit”: 400000 → 200000.\n"
                  "5. “Author”: “Lena (payments)” → “Save”. Her first edit of Payment service's “Instances running in "
                  "production” carries that name in the node's history.",
        },
        items=[
            sc(ru=("Вы хотите, чтобы ассистент работал на другой ИИ-модели. Как это сделать?",
                   ["Выбрать модель в Настройках, раздел «Ассистент»",
                    "Вписать название модели в поле «имя» раздела «Автор»",
                    "Попросить того, кто запускает Loretile для команды: в Настройках модель только видна",
                    "Набрать в чате /model"], 2),
               de=("Der Assistent soll ein anderes KI-Modell nutzen. Wie geht das?",
                   ["Das Modell in den Einstellungen, Abschnitt «Assistent», wählen",
                    "Den Modellnamen ins Feld «Name» unter «Autor·in» schreiben",
                    "Die Person bitten, die Loretile fürs Team betreibt: in den Einstellungen ist das Modell nur zu sehen",
                    "Im Chat /model tippen"], 2),
               en=("You want the assistant to use another AI model. How?",
                   ["Pick the model in Settings, the “Assistant” section",
                    "Type the model's name into the “name” field under “Author”",
                    "Ask whoever runs Loretile for the team: Settings only show the model",
                    "Type /model in the chat"], 2)),
            sc(ru=("Интерфейс у вас на немецком, граф «Платформа — продакшен» — на русском. Вы добавили узел. Каким "
                   "языком он помечен?",
                   ["На немецком — языке интерфейса",
                    "На русском — языке графа",
                    "На обоих сразу",
                    "Без языка, пока не выберете"], 1),
               de=("Ihre Oberfläche ist englisch, der Graph «Plattform — Produktion» deutsch. Sie fügen einen Knoten "
                   "hinzu. Welche Sprache trägt er?",
                   ["Englisch — die Sprache der Oberfläche",
                    "Deutsch — die Sprache des Graphen",
                    "In beiden zugleich",
                    "Ohne Sprache, bis Sie eine wählen"], 1),
               en=("Your interface is in Russian, the graph “Platform — production” in English. You add a node. Which "
                   "language is it stamped with?",
                   ["Russian — the interface language",
                    "English — the graph's language",
                    "Both at once",
                    "None until you choose"], 1)),
            sc(ru=("В истории узла ваши правки подписаны случайной меткой, а не именем. Что сделать?",
                   ["Вписать имя в разделе «Автор» и нажать «Сохранить»",
                    "Попросить коллегу переименовать вас в истории узла",
                    "Войти в Loretile под своей учётной записью",
                    "Скачать копию графа и вписать имя в файл"], 0),
               de=("In der Historie eines Knotens tragen Ihre Änderungen eine zufällige Kennung statt eines Namens. Was tun Sie?",
                   ["Den Namen unter «Autor·in» eintragen und «Speichern» drücken",
                    "Eine Kollegin bitten, Sie in der Historie umzubenennen",
                    "Sich mit dem eigenen Konto bei Loretile anmelden",
                    "Eine Kopie des Graphen herunterladen und den Namen in die Datei schreiben"], 0),
               en=("In a node's history your edits carry a random tag instead of a name. What do you do?",
                   ["Enter your name under “Author” and press “Save”",
                    "Ask a colleague to rename you in the node's history",
                    "Sign in to Loretile with your own account",
                    "Download a copy of the graph and write your name into the file"], 0)),
        ],
    ),
]
