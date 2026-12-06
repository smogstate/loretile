"""The manual «Using Loretile», part B: the assistant, settings, running it
yourself, connecting systems. Content for build_courses.py (see its
docstring); ru, de, en written natively."""
from build_courses import sc

# --- copy-paste snippets: code is the same in every language ---------------

# the changeset a team's CI posts — written in the graph's language, as its team would
CS_TITLE = {"ru": "Оформление заказа проверяет мошенничество до списания",
            "de": "Der Checkout prüft auf Betrug, bevor er abbucht",
            "en": "Checkout asks fraud scoring before it charges"}
CS_BODY = {"ru": """  API оформления заказа теперь само вызывает Скоринг мошенничества, прежде чем принять оплату.
  Скоринг мошенничества теперь оценивает каждое оформление до списания, а не каждый платёж.""",
           "de": """  Die Checkout-API ruft die Betrugsbewertung jetzt selbst auf, bevor sie die Zahlung annimmt.
  Die Betrugsbewertung bewertet jetzt jeden Checkout vor der Abbuchung, nicht jede Zahlung.""",
           "en": """  Checkout API now calls Fraud scoring itself before it takes the payment.
  Fraud scoring now scores each checkout before the charge, not each payment."""}


def CS_FILE(loc):
    return f"""  ---
  graph: urn:acme:platform:prod
  id: PLAT-311
  title: {CS_TITLE[loc]}
  source: https://git.example.com/acme/checkout/pull/311
  ---
{CS_BODY[loc]}"""


def CS_CURL(loc):
    return f"""  curl -X POST https://your-host/api/changesets \\
    -H 'Authorization: Bearer <changesets-token>' \\
    --data-binary @PLAT-311.md
  → 201 {{:id "PLAT-311", :graph "urn:acme:platform:prod", :title "{CS_TITLE[loc]}"}}"""


DOCKER = """  docker run -d --name loretile -p 8080:8080 \\
    -v loretile:/var/lib/loretile \\
    -e LLM_URL=https://llm.example.com/v1/chat/completions \\
    -e LLM_MODEL=your-model \\
    -e LLM_TOKEN=sk-... \\
    -e APP_DEMOS_LOCALE=en \\
    ghcr.io/smogstate/loretile:latest"""

CONFIG = """  {:llm {:url "https://llm.example.com/v1/chat/completions"
         :shape :openai-compat
         :model "your-model"
         :token-provider-file "file:///etc/loretile/token.clj"}
   :app {:demos-locale "de"}
   :api {:token "change-me"}}"""

CONFIG_RUN = """  docker run -d --name loretile -p 8080:8080 \\
    -v loretile:/var/lib/loretile \\
    -v /etc/loretile:/etc/loretile:ro \\
    -e LORETILE_CONFIG=file:///etc/loretile/config.edn \\
    ghcr.io/smogstate/loretile:latest"""

TOKEN_FN = """  (fn [] {:token (clojure.string/trim (slurp "/run/secrets/llm-token"))
          :expires-in-ms 900000})"""

UPGRADE = """  docker stop loretile && docker rm loretile
  docker run -d --name loretile -p 8080:8080 -v loretile:/var/lib/loretile \\
    ... the same settings ... ghcr.io/smogstate/loretile:<new version>
  curl http://localhost:8080/api/version   → {"version": "0.63.0"}"""

BACKUP = """  sqlite3 /var/lib/loretile/loretile.sqlite3 ".backup /backup/loretile-2026-12-04.sqlite3\""""

TOKENS = """  :api {:token "tok-shared"
        :clients {"catalog-sync" "tok-catalog"}}
  :mcp {:token "tok-agents" :writes true}
  :changesets {:token "tok-ci"}"""

PATCH = """  curl -X POST https://your-host/api/patch \\
    -H 'Authorization: Bearer <token>' -H 'content-type: application/json' -d '{
    "graph": "urn:acme:platform:staging", "id": "staging-0001",
    "create": {"title": "Platform — staging", "ontology": "urn:acme:ontology:platform"},
    "nodes": [
      {"id": "team-platform", "type": "Team", "title": "Platform team",
       "properties": {"channel": "#team-platform"}},
      {"type": "Service", "title": "Edge gateway",
       "properties": {"slug": "edge-gateway", "tier": "critical", "replicas": 4}}],
    "edges": [{"from": {"type": "Service", "key": "edge-gateway"},
               "relation": "owned-by", "to": "team-platform"}]}'
  → {"stored": true, "head": 1, ...}"""

CHANGES = """  curl -X POST https://your-host/api/changes \\
    -H 'Authorization: Bearer <token>' -H 'content-type: application/json' \\
    -d '{"graph": "urn:acme:platform:staging", "since": 0}'
  → {"graph": "urn:acme:platform:staging", "since": 0, "head": 1, "more": false, "lastId": "staging-0001",
     "nodes": [{"id": "Service:edge-gateway", "type": "Service", ...}, ...],
     "edges": [{"from": "Service:edge-gateway", "relation": "owned-by", "to": "team-platform", ...}],
     "removed": {"nodes": [], "edges": []}}"""

VALIDATE = """  curl -X POST https://your-host/api/validate \\
    -H 'Authorization: Bearer <token>' -H 'content-type: application/json' -d '{
    "ontology": "urn:acme:ontology:platform", "type": "Service",
    "object": {"slug": "Search_Indexer", "tier": "gold", "replicas": 0}}'
  → {"ok": false, "items": [{"ref": "object", "ok": false, "problems": [
      {"field": "slug", "rule": "pattern", "value": "Search_Indexer", "message": "should match ^[a-z][a-z0-9-]{1,40}$"},
      {"field": "tier", "rule": "enum", "value": "gold", ...},
      {"field": "replicas", "rule": "min", "value": 0, "message": "should be at least 1"}]}]}"""

SCHEMA_PY = """  # pip install jsonschema   (4.18 or newer)
  import json, urllib.request
  from jsonschema import Draft202012Validator
  req = urllib.request.Request("https://your-host/api/schema",
      data=json.dumps({"graph": "urn:acme:platform:prod"}).encode(),
      headers={"content-type": "application/json", "Authorization": "Bearer <token>"})
  v = Draft202012Validator(json.load(urllib.request.urlopen(req)))
  for e in v.iter_errors(patch): print(e.json_path, e.message)"""

MCP_ADD = """  claude mcp add --transport http loretile https://your-host/api/mcp \\
    --header "Authorization: Bearer <token>"
  make mcp
  claude mcp add loretile -- node /abs/path/out/mcp.js /abs/path/platform-prod.log.edn"""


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
            "ru": "Ассистент переносит в граф то, что уже написано в документах: спецификации, заметки, регламенты."
                  "\n\n"
                  "1. Откройте ассистента: кнопка «Ассистент» на панели кнопок у карты, тот же пункт в меню (☰) или "
                  "в палитре (Ctrl+K). Второе нажатие на кнопку возвращает к карте.\n"
                  "2. Нажмите скрепку «Прикрепить файл (md/txt/pdf)» или введите /attach. Подходят PDF, Word (.docx), "
                  "веб-страница (.html), .md и .txt. Можно и просто вставить текст в поле.\n"
                  "3. Отправьте. Длинный документ читается по частям: полоса показывает, какая часть идёт; «Стоп» "
                  "прерывает чтение.\n"
                  "4. Разберите карточки. Пока они ждут, предложения видны на карте пунктирными призраками. «Принять» — "
                  "предложение становится узлом графа одним изменением, через ту же проверку, что и правка на карте. "
                  "«Отклонить» — карточка и её призрак исчезают. Черновик материала принимается кнопкой "
                  "«Принять (черновик)».\n"
                  "5. Поправьте карточку до принятия. В типизированном графе карточка узла — это форма полей его типа. "
                  "Пока обязательное поле пусто, кнопки «Принять» нет, а внизу написано «Не хватает обязательных "
                  "полей: … — заполните, чтобы принять.» Название и определение правятся уже на карте."
                  "\n\n"
                  "==Пока вы не нажали «Принять», в графе нет ни одного нового узла== — только призраки-предложения. "
                  "«Принять все темы (N)» принимает пачку разом, но оставляет вам карточки с пометкой «Похоже на «…» — "
                  "не дубликат ли?» и «вывод, не цитата»: рядом написано «N — посмотрите сами»."
                  "\n\n"
                  "Осторожно: проверка графа работает и после «Принять». Если связь нарушает правило модели, "
                  "карточка помечается отказом и снова принять её нельзя — остаётся «Отклонить». Подробнее — в части "
                  "«Графы», тема «Документы в карточки».",
            "de": "Der Assistent bringt in den Graphen, was schon in Dokumenten steht: Spezifikationen, Notizen, "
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
                  "Karte. «Annehmen» macht den Vorschlag als eine Änderung zum Knoten des Graphen, durch dieselbe "
                  "Prüfung wie eine Bearbeitung auf der Karte. «Verwerfen» entfernt Karte und Geist. Ein "
                  "Materialentwurf wird mit «Annehmen (Entwurf)» übernommen.\n"
                  "5. Korrigieren Sie vor dem Annehmen. In einem typisierten Graphen ist eine Knotenkarte das Formular "
                  "der Felder ihres Typs. Solange ein Pflichtfeld leer ist, fehlt «Annehmen», und unten steht «Es fehlen "
                  "Pflichtfelder: … — ausfüllen, um anzunehmen.» Titel und Definition ändern Sie danach auf der Karte."
                  "\n\n"
                  "==Solange Sie nicht «Annehmen» drücken, kommt kein neuer Knoten in den Graphen== — nur "
                  "Vorschläge als Geister. «Alle Themen annehmen (N)» nimmt einen Stapel auf einmal, lässt aber die "
                  "Karten mit «Ähnelt «…» — ein Duplikat?» und «Schlussfolgerung, kein Zitat» für Sie liegen: daneben "
                  "steht «N — selbst prüfen»."
                  "\n\n"
                  "Achtung: Die Prüfung des Graphen gilt auch nach «Annehmen». Verletzt eine Verknüpfung eine Regel des "
                  "Modells, wird die Karte als abgelehnt markiert und lässt sich nicht noch einmal annehmen — es bleibt "
                  "«Verwerfen». Mehr im Teil «Graphen», Thema «Dokumente zu Karten».",
            "en": "The assistant brings into the graph what is already written down: specs, notes, runbooks."
                  "\n\n"
                  "1. Open the assistant: the “Assistant” button in the button bar by the map, the same entry in the "
                  "menu (☰), or in the palette (Ctrl+K). Pressing the button again takes you back to the map.\n"
                  "2. Press the paperclip “Attach a file (md/txt/pdf)” or type /attach. PDF, Word (.docx), a web page "
                  "(.html), .md and .txt all work. You can also just paste text into the field.\n"
                  "3. Send it. A long document is read in parts: a bar shows which part is being read; “Stop” ends "
                  "the reading.\n"
                  "4. Go through the cards. While they wait, the proposals show on the map as dashed ghosts. “Accept” "
                  "makes a proposal a node of the graph, as one change, through the same check as an edit on the map. "
                  "“Discard” drops the card and its ghost. A draft of material is taken with “Accept (draft)”.\n"
                  "5. Fix a card before you accept it. In a typed graph a node card is the form of its type's fields. "
                  "While a required field is empty there is no “Accept”, and the card says “Required fields missing: "
                  "… — fill them in to accept.” The title and definition you edit later, on the map."
                  "\n\n"
                  "==Until you press “Accept”, no new node is in the graph== — only proposals, drawn as ghosts. “Accept "
                  "all topics (N)” takes a batch at once, but leaves you the cards marked “Looks like «…» — a "
                  "duplicate?” and “inference, not a quote”: beside it, “N to check yourself”."
                  "\n\n"
                  "Pitfall: the graph's check still runs after “Accept”. If a link breaks a rule of the model, the "
                  "card is marked refused and cannot be accepted again — only “Discard” is left. More in the part "
                  "“Graphs”, topic “Documents into cards”.",
        },
        example={
            "ru": "«Платформа — продакшен» открыта. У вас заметка о новом сервисе: «Индексатор поиска читает catalog-db "
                  "и получает события из catalog-changes».\n"
                  "1. Скрепка → заметка.md → отправить. Приходят три карточки, на карте пунктиром — Индексатор поиска и "
                  "две связи.\n"
                  "2. Карточка «Сервис» «Индексатор поиска»: форма полей, внизу «Не хватает обязательных полей: slug, tier — "
                  "заполните, чтобы принять.» Вписываете в «Слаг» search-indexer, в поле «Насколько плох простой» "
                  "выбираете «Обычный» — появилась «Принять». Нажимаете: в графе новый узел.\n"
                  "3. «Индексатор поиска —читает из→ База каталога», под ней «Подсказка: оба названы в одном предложении». "
                  "«Принять».\n"
                  "4. «Индексатор поиска —читает очередь→ Изменения каталога» — «Принять».\n"
                  "5. Ничего лишнего: отклонённая карточка уносит свой призрак, и узлом он так и не становится.",
            "de": "«Plattform — Produktion» ist offen. Sie haben eine Notiz zu einem neuen Dienst: „Der Suchindexer liest "
                  "catalog-db und bekommt Ereignisse aus catalog-changes.“\n"
                  "1. Büroklammer → notiz.md → senden. Drei Karten kommen, gestrichelt auf der Karte: Suchindexer und zwei "
                  "Verknüpfungen.\n"
                  "2. Karte «Dienst» «Suchindexer»: das Formular, darunter «Es fehlen Pflichtfelder: slug, tier — "
                  "ausfüllen, um anzunehmen.» Sie tragen unter «Slug» search-indexer ein und wählen bei «Wie schlimm ein "
                  "Ausfall ist» «Standard» — «Annehmen» erscheint. Ein Klick: der Knoten steht im Graphen.\n"
                  "3. «Suchindexer —liest aus→ Katalogdatenbank», darunter «Hinweis: beide im selben Satz genannt». "
                  "«Annehmen».\n"
                  "4. «Suchindexer —konsumiert→ Katalogänderungen» — «Annehmen».\n"
                  "5. Nichts Überflüssiges: eine verworfene Karte nimmt ihren Geist mit, ein Knoten wird daraus nie.",
            "en": "“Platform — production” is open. You have a note about a new service: “Search indexer reads "
                  "catalog-db and gets events from catalog-changes.”\n"
                  "1. Paperclip → note.md → send. Three cards arrive; on the map, dashed: Search indexer and two links.\n"
                  "2. The Service card “Search indexer”: a form, and below it “Required fields missing: slug, tier — "
                  "fill them in to accept.” You type slug search-indexer and pick tier “Standard” — “Accept” appears. "
                  "One press: the node is in the graph.\n"
                  "3. “Search indexer —reads from→ Catalog database”, with “Hint: both named in one sentence”. "
                  "“Accept”.\n"
                  "4. “Search indexer —consumes→ Catalog changes” — “Accept”.\n"
                  "5. Nothing extra: a discarded card takes its ghost with it, and it never becomes a node.",
        },
        items=[
            sc(ru=("Вы приложили спецификацию, пришло 12 карточек, и вы закрыли вкладку, ничего не нажав. Что теперь в графе?",
                   ["Ни одного нового узла: 12 предложений-призраков, карточки ждут в разговоре",
                    "Все 12 узлов: закрытие вкладки принимает карточки",
                    "Ничего: предложения живут только в браузере",
                    "Только узлы, в которых модель была уверена, — уже принятые"], 0),
               de=("Sie haben eine Spezifikation angehängt, 12 Karten sind gekommen, und Sie schließen den Tab, ohne etwas "
                   "zu drücken. Was steht jetzt im Graphen?",
                   ["Kein neuer Knoten: 12 Vorschläge als Geister, die Karten warten im Gespräch",
                    "Alle 12 Knoten: das Schließen des Tabs nimmt die Karten an",
                    "Nichts: Vorschläge gibt es nur im Browser",
                    "Nur die Knoten, bei denen das Modell sicher war, schon angenommen"], 0),
               en=("You attached a spec, 12 cards arrived, and you closed the tab without pressing anything. What is in "
                   "the graph now?",
                   ["No new node: 12 proposals as ghosts; the cards wait in the conversation",
                    "All 12 nodes: closing the tab accepts the cards",
                    "Nothing: proposals live only in the browser",
                    "Only the nodes the model was sure about, already accepted"], 0)),
            sc(ru=("На карточке «Сервис» написано «Не хватает обязательных полей: slug, tier — заполните, чтобы принять.», "
                   "кнопки «Принять» нет. Что делать?",
                   ["Нажать «Принять все темы» — пачка обходит проверку полей",
                    "Отклонить и завести сервис вручную — иначе никак",
                    "Заполнить slug и tier в карточке",
                    "Принять, а поля дописать потом на карте"], 2),
               de=("Auf einer Dienst-Karte steht «Es fehlen Pflichtfelder: slug, tier — ausfüllen, um anzunehmen.», "
                   "«Annehmen» fehlt. Was tun Sie?",
                   ["«Alle Themen annehmen» drücken — der Stapel umgeht die Feldprüfung",
                    "Verwerfen und den Dienst von Hand anlegen — anders geht es nicht",
                    "slug und tier in der Karte ausfüllen",
                    "Annehmen und die Felder später auf der Karte nachtragen"], 2),
               en=("A Service card says “Required fields missing: slug, tier — fill them in to accept.” and has no "
                   "“Accept”. What do you do?",
                   ["Press “Accept all topics” — a batch skips the field check",
                    "Discard it and add the service by hand — there is no other way",
                    "Fill in slug and tier on the card",
                    "Accept it and add the fields later on the map"], 2)),
            sc(ru=("Рядом с «Принять все темы (8)» написано «2 — посмотрите сами: похоже на дубликат или вывод». Вы "
                   "нажали кнопку. Что с этими двумя карточками тем?",
                   ["Приняты вместе с восемью, с пометкой «сомнительно»",
                    "Остались: пачка не берёт помеченные карточки",
                    "Отклонены как дубликаты",
                    "Отправлены модели на повторное чтение"], 1),
               de=("Neben «Alle Themen annehmen (8)» steht «2 — selbst prüfen: mögliches Duplikat oder Schlussfolgerung». "
                   "Sie drücken die Schaltfläche. Was ist mit diesen zwei Themenkarten?",
                   ["Mit den acht angenommen, als zweifelhaft markiert",
                    "Sie bleiben: der Stapel nimmt markierte Karten nie",
                    "Als Duplikate verworfen",
                    "Zum erneuten Lesen ans Modell geschickt"], 1),
               en=("Beside “Accept all topics (8)” it says “2 to check yourself: a possible duplicate or an inference”. "
                   "You press the button. What about those two topic cards?",
                   ["Accepted with the eight, marked as doubtful",
                    "They stay: a batch never takes a flagged card",
                    "Discarded as duplicates",
                    "Sent back to the model to be read again"], 1)),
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
                  "starting with “/” is a command and runs without the model; “@” puts in a node of the graph.",
        },
        explain={
            "ru": "Ассистент отвечает по всему графу: он смотрит в него теми же инструментами чтения, что и MCP, на "
                  "сервере. Каждый такой взгляд виден в чате строкой «запрос: …». На один ответ — не больше 30 кругов "
                  "поиска; дальше он отвечает тем, что нашёл."
                  "\n\n"
                  "1. Спросите словами: «Какие критичные сервисы пишут в orders-db?»\n"
                  "2. Попросите показать: «Покажи checkout-api и всё, что он вызывает, на два шага». На карте появится "
                  "вид — черновик. Уточняйте: «убери notification-service».\n"
                  "3. Сохраните, если вид нужен: «сохрани как «Вызовы checkout»». Сам ассистент вид не сохраняет — "
                  "только когда вы попросили. Сохранённый так вид помнит ваши просьбы: в списке «Виды» на карте у "
                  "него есть «Спросить снова».\n"
                  "4. Наберите «/» в начале сообщения — появится список команд, которые применимы сейчас. Они "
                  "выполняются здесь, без ИИ-модели и без токенов: /new, /sessions, /stop (только пока читается документ "
                  "из нескольких частей), /attach, /find <слова>, /views, /view <название>, /save <название> и /home "
                  "(только когда на карте вид), /back (когда есть куда вернуться), /graph <название>, /graphs, /interview, /budget, /help.\n"
                  "5. Наберите «@» и начало названия — сервер найдёт узлы. Выберите стрелками и Tab. В чате текст "
                  "останется как набран, а модель получит точный id узла."
                  "\n\n"
                  "Совет: ==спрашивайте с «@», когда названия похожи== — «@Платёжный сервис» не перепутается с «События "
                  "платежей». Подробнее — в части «Графы», темы «Команды и @-упоминания» и «Виды в разговоре».",
            "de": "Der Assistent antwortet über den ganzen Graphen: Er sieht mit denselben Lesewerkzeugen hinein wie MCP, "
                  "auf dem Server. Jeder solche Blick steht im Chat als Zeile «Abfrage: …». Pro Antwort höchstens 30 "
                  "Suchrunden; danach antwortet er mit dem Gefundenen."
                  "\n\n"
                  "1. Fragen Sie in Worten: „Welche kritischen Dienste schreiben in orders-db?“\n"
                  "2. Bitten Sie um eine Ansicht: „Zeig checkout-api und alles, was er aufruft, zwei Schritte tief.“ Auf "
                  "der Karte erscheint eine Ansicht — ein Entwurf. Verfeinern Sie: „nimm notification-service heraus“.\n"
                  "3. Speichern Sie, wenn Sie die Ansicht brauchen: „speichere sie als «Checkout-Aufrufe»“. Von sich aus "
                  "speichert der Assistent nichts — nur auf Ihre Bitte. Eine so gespeicherte Ansicht kennt Ihre Bitten: "
                  "in der Liste «Ansichten» auf der Karte hat sie «Erneut fragen».\n"
                  "4. Tippen Sie «/» am Anfang einer Nachricht — die Befehle, die gerade passen, erscheinen. Sie laufen "
                  "hier, ohne KI-Modell und ohne Tokens: /new, /sessions, /stop (nur während ein mehrteiliges Dokument "
                  "gelesen wird), /attach, /find <Wörter>, /views, /view <Titel>, /save <Titel> und /home (nur mit "
                  "einer Ansicht auf der Karte), /back (wenn es einen Schritt zurück gibt), /graph <Titel>, /graphs, /interview, /budget, /help.\n"
                  "5. Tippen Sie «@» und den Anfang eines Titels — der Server findet Knoten. Wählen Sie mit den Pfeilen "
                  "und Tab. Im Chat bleibt der Text wie getippt, das Modell bekommt die genaue id des Knotens."
                  "\n\n"
                  "Tipp: ==Fragen Sie mit «@», wenn Titel einander ähneln== — «@Zahlungsdienst» wird nicht mit "
                  "«Zahlungsereignisse» verwechselt. Mehr im Teil «Graphen», Themen «Befehle und @-Erwähnungen» und "
                  "«Ansichten im Gespräch».",
            "en": "The assistant answers over the whole graph: it looks things up with the same read tools as MCP, on "
                  "the server. Each lookup shows in the chat as a “looked up: …” line. At most 30 rounds of lookups per "
                  "answer; then it answers with what it found."
                  "\n\n"
                  "1. Ask in words: “Which critical services write to orders-db?”\n"
                  "2. Ask it to show: “Show checkout-api and everything it calls, two steps deep.” A view appears on "
                  "the map — a draft. Refine it: “take notification-service out”.\n"
                  "3. Save it if you need it: “save it as ‘Checkout calls’”. The assistant never saves a view on its "
                  "own — only when you ask. A view saved this way remembers your requests: in the “Views” drop-down on the "
                  "map it has “Ask again”.\n"
                  "4. Type “/” at the start of a message — the commands that apply right now appear. They run here, "
                  "with no AI model and no tokens: /new, /sessions, /stop (only while a document of several parts is "
                  "read), /attach, /find <words>, /views, /view <title>, /save <title> and /home (only while a "
                  "view is on the map), /back (when there is a step to go back to), /graph <title>, /graphs, /interview, /budget, /help.\n"
                  "5. Type “@” and the start of a title — the server finds nodes. Pick one with the arrows and Tab. The "
                  "chat keeps your text as typed; the model gets the node's exact id."
                  "\n\n"
                  "Tip: ==ask with “@” when titles are alike== — “@Payment service” is not mixed up with “Payment "
                  "events”. More in the part “Graphs”, topics “Commands and @mentions” and “Views by talking”.",
        },
        example={
            "ru": "В «Платформе — продакшен»:\n"
                  "1. «Кто владеет @Скоринг мошенничества и что он вызывает?» — две строки «запрос: …», ответ: "
                  "Команда платежей, вызывает identity-service.\n"
                  "2. «Покажи payment-service и его соседей» — на карте черновик вида.\n"
                  "3. /save Платежи — «Вид «Платежи» сохранён». ИИ-модель не вызывалась, токены не потрачены.\n"
                  "4. /home — снова вся карта. /view Платежи — вид вернулся.",
            "de": "In «Plattform — Produktion»:\n"
                  "1. „Wem gehört @Betrugsbewertung und was ruft sie auf?“ — zwei Zeilen «Abfrage: …», die Antwort: "
                  "dem Payments-Team, sie ruft identity-service auf.\n"
                  "2. „Zeig payment-service und seine Nachbarn“ — ein Entwurf einer Ansicht auf der Karte.\n"
                  "3. /save Zahlungen — «Ansicht „Zahlungen“ gespeichert». Kein Aufruf des KI-Modells, keine Tokens.\n"
                  "4. /home — wieder die ganze Karte. /view Zahlungen — die Ansicht ist zurück.",
            "en": "In “Platform — production”:\n"
                  "1. “Who owns @Fraud scoring and what does it call?” — two “looked up: …” lines, then the answer: "
                  "Payments team; it calls identity-service.\n"
                  "2. “Show payment-service and its neighbours” — a draft view on the map.\n"
                  "3. /save Payments — “View «Payments» saved”. No AI model call, no tokens.\n"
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
            sc(ru=("Дневной лимит токенов исчерпан. Что из этого всё ещё сработает?",
                   ["Вопрос «что вызывает checkout-api?»",
                    "Просьба построить вид словами",
                    "Чтение приложенного PDF",
                    "Команда /find checkout"], 3),
               de=("Das Token-Limit des Tages ist erreicht. Was davon funktioniert noch?",
                   ["Die Frage „was ruft checkout-api auf?“",
                    "Die Bitte, eine Ansicht in Worten zu bauen",
                    "Das Lesen eines angehängten PDF",
                    "Der Befehl /find checkout"], 3),
               en=("Today's token budget is spent. Which of these still works?",
                   ["The question “what does checkout-api call?”",
                    "Asking in words for a view",
                    "Reading an attached PDF",
                    "The command /find checkout"], 3)),
            sc(ru=("Вы набрали /save Платежи, но на карте нет вида — вся карта. Что ответит чат?",
                   ["Сохранит всю карту целиком как новый вид «Платежи»",
                    "Отправит просьбу модели",
                    "«Команда /save сейчас ни к чему не применима.»",
                    "«Нет команды /save.»"], 2),
               de=("Sie tippen /save Zahlungen, aber auf der Karte ist keine Ansicht — die ganze Karte. Was antwortet der Chat?",
                   ["Er speichert die ganze Karte als Ansicht „Zahlungen“",
                    "Er schickt die Bitte an das Modell",
                    "«Der Befehl /save passt gerade auf nichts.»",
                    "«Keinen Befehl /save.»"], 2),
               en=("You type /save Payments, but no view is on — the map shows the whole graph. What does the chat answer?",
                   ["It saves the whole map, every node, as the view “Payments”",
                    "It sends the request to the model",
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
        title={"ru": "Прошлые разговоры и лимит токенов",
               "de": "Frühere Gespräche und das Token-Limit",
               "en": "Past conversations and the token budget"},
        definition={
            "ru": "Разговоры с ассистентом сохраняются вместе с неразобранными карточками, и они только ваши; к прошлому можно "
                  "вернуться. Вызовы ИИ-модели ограничены дневным лимитом токенов.",
            "de": "Gespräche mit dem Assistenten bleiben erhalten, samt offenen Karten, und sie gehören nur Ihnen; zu einem früheren können "
                  "Sie zurück. Aufrufe des KI-Modells begrenzt ein Token-Limit pro Tag.",
            "en": "Conversations with the assistant are kept, open cards included, and they are yours alone; you can go back to a "
                  "past one. AI model calls are capped by a daily token budget.",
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
                  "Лимит: каждый ваш вызов ИИ-модели считается в токенах за сутки (UTC). По умолчанию 400000, "
                  "меняется в Настройках, раздел «Лимит токенов в день». /budget покажет расход. ==Вызов, который "
                  "перешёл бы лимит, не отправляется== — чат скажет: «Дневной лимит токенов исчерпан (…) — запрос не "
                  "отправлен. Поднимите лимит в Настройках или продолжите завтра.» Команды работают и тогда."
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
                  "Das Limit: jeder Ihrer Aufrufe des KI-Modells zählt in Tokens pro Tag (UTC). Voreingestellt sind "
                  "400000, änderbar in den Einstellungen, Abschnitt «Token-Limit pro Tag». /budget zeigt den Verbrauch. "
                  "==Ein Aufruf, der das Limit überschreiten würde, wird nicht gesendet== — der Chat sagt: «Das Tageslimit "
                  "an Tokens ist erreicht (…) — die Anfrage wurde nicht gesendet. Erhöhen Sie das Limit in den "
                  "Einstellungen oder machen Sie morgen weiter.» Befehle laufen trotzdem."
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
                  "The budget: every AI model call you make counts in tokens, per day (UTC). The default is "
                  "400000; change it in Settings, section “Tokens per day”. /budget shows what is used. ==A call that "
                  "would cross the budget is not sent== — the chat says: “Today's token budget is spent (…) — the "
                  "request was not sent. Raise the budget in Settings or continue tomorrow.” Commands still run."
                  "\n\n"
                  "Pitfall: at most 30 past conversations are kept, and the last 80 messages of each; an attached "
                  "file's text is dropped when its conversation joins the past ones.",
        },
        example={
            "ru": "Понедельник: вы написали «Разбери регламент платёжной команды», приложили его и оставили 6 карточек. "
                  "Вторник: нужно спросить о другом.\n"
                  "1. /new → «Не разобрано предложений: 6.» → «Отложить».\n"
                  "2. Спрашиваете про orders-db, получаете ответ.\n"
                  "3. /sessions регламент → понедельничный разговор снова текущий, 6 карточек на месте; вторничный ушёл "
                  "в прошлые.\n"
                  "4. Вечером вопрос не уходит: лимит исчерпан. /budget: «Сегодня израсходовано 391870 из 400000 "
                  "токенов, осталось 8130.» Поднимаете лимит в Настройках — или ждёте следующих суток UTC.",
            "de": "Montag: Sie schreiben „Lies das Handbuch des Payments-Teams“, hängen es an und lassen 6 Karten liegen. "
                  "Dienstag: Sie wollen etwas anderes fragen.\n"
                  "1. /new → «Nicht geprüfte Vorschläge: 6.» → «Für später aufheben».\n"
                  "2. Sie fragen nach orders-db und bekommen die Antwort.\n"
                  "3. /sessions handbuch → das Montagsgespräch ist wieder aktuell, die 6 Karten sind da; das vom "
                  "Dienstag ist bei den früheren.\n"
                  "4. Abends geht eine Frage nicht mehr raus: das Limit ist erreicht. /budget: «Heute verbraucht: 391870 "
                  "von 400000 Tokens, übrig 8130.» Sie erhöhen das Limit in den Einstellungen — oder warten auf den nächsten "
                  "UTC-Tag.",
            "en": "Monday: you wrote “Go through the payments team's runbook”, attached it and left 6 cards. Tuesday: you "
                  "want to ask about something else.\n"
                  "1. /new → “Undecided proposals: 6.” → “Keep for later”.\n"
                  "2. You ask about orders-db and get the answer.\n"
                  "3. /sessions runbook → Monday's conversation is current again, its 6 cards in place; Tuesday's has "
                  "joined the past ones.\n"
                  "4. In the evening a question is not sent: the budget is spent. /budget: “Used today: 391870 of "
                  "400000 tokens, 8130 left.” You raise the budget in Settings — or wait for the next UTC day.",
        },
        items=[
            sc(ru=("Коллега спрашивает, где ваш вчерашний разговор с ассистентом о payments-db: на её ноутбуке его нет. Почему?",
                   ["Разговоры с ассистентом только ваши: другим они не видны",
                    "Его удалила команда /new",
                    "Сервер хранит разговоры только сутки, потом удаляет",
                    "Она не открыла тот же граф"], 0),
               de=("Eine Kollegin fragt nach Ihrem gestrigen Gespräch mit dem Assistenten über payments-db: auf ihrem "
                   "Laptop ist es nicht. Warum?",
                   ["Gespräche mit dem Assistenten gehören nur Ihnen: andere sehen sie nicht",
                    "Der Befehl /new hat es gelöscht",
                    "Der Server hält Gespräche nur einen Tag und löscht sie dann",
                    "Sie hat nicht denselben Graphen geöffnet"], 0),
               en=("A colleague asks where yesterday's conversation with the assistant about payments-db is: it is not on "
                   "her laptop. Why?",
                   ["Conversations with the assistant are yours alone: others do not see them",
                    "The /new command deleted it",
                    "The server keeps conversations for one day only",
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
            sc(ru=("Сегодня израсходовано 398000 из 400000 токенов. Вы просите прочитать длинный документ. Что произойдёт?",
                   ["Документ прочитается, лимит превысится один раз",
                    "Запрос не отправится: он перешёл бы лимит",
                    "Прочитается часть, остальное — завтра само",
                    "Сервер добавит токены из общего запаса"], 1),
               de=("Heute sind 398000 von 400000 Tokens verbraucht. Sie lassen ein langes Dokument lesen. Was passiert?",
                   ["Es wird gelesen, das Limit einmal überschritten",
                    "Sie geht nicht raus: das Limit würde überschritten",
                    "Ein Teil wird gelesen, der Rest morgen von selbst",
                    "Der Server gibt Tokens aus einem gemeinsamen Vorrat dazu"], 1),
               en=("Today 398000 of 400000 tokens are used. You ask for a long document to be read. What happens?",
                   ["It is read anyway, crossing the budget just this once",
                    "The request is not sent: it would cross the budget",
                    "Part is read, the rest tomorrow by itself",
                    "The server adds tokens from a shared pool"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 4
    dict(
        id="use-changesets",
        kind=":procedure",
        requires=["use-assistant-open"],
        source="src-install",
        title={"ru": "Изменения от других систем (changesets)",
               "de": "Änderungen aus anderen Systemen (Changesets)",
               "en": "Changesets from other systems"},
        definition={
            "ru": "Changeset — текст, который другая система (CI, трекер) присылает серверу для конкретного графа: "
                  "история, спецификация, заметка. Автор берёт его в работу, ассистент читает его против графа и "
                  "предлагает карточки.",
            "de": "Ein Changeset ist Text, den ein anderes System (CI, ein Tracker) dem Server für einen bestimmten "
                  "Graphen schickt: eine Story, eine Spezifikation, eine Notiz. Eine Autorin nimmt es auf, der Assistent "
                  "liest es gegen den Graphen und schlägt Karten vor.",
            "en": "A changeset is text another system (CI, a tracker) posts to the server for one graph: a story, a "
                  "spec, a note. An author picks it up; the assistant reads it against the graph and proposes cards.",
        },
        explain={
            "ru": "Changesets нужны, чтобы то, что случилось вне Loretile, дошло до графа — и каждое изменение решил "
                  "человек."
                  "\n\n"
                  "1. Система публикует текст. Нужен токен [:changesets :token] (CHANGESETS_TOKEN); без него приём "
                  "выключен. В начале — шапка, обязателен только graph:\n\n" + CS_FILE("ru") + "\n\n" + CS_CURL("ru") + "\n\n"
                  "2. Откройте этот граф. На карте появится кнопка «Изменений: 1»; она открывает меню, где в разделе "
                  "«Изменения» стоят ожидающие.\n"
                  "3. Нажмите на changeset. Начнётся новый разговор, а в граф запишется источник changeset:PLAT-311 — с "
                  "этого момента changeset считается применённым и из списка уходит.\n"
                  "4. Ассистент читает текст против графа: «Изменение «…»: читаю его против графа — новое, правки и "
                  "удаления придут карточками.» Новое — обычные карточки. Правка существующего узла — карточка "
                  "«изменение» (старое зачёркнуто → новое) с кнопкой «Применить». Удаление — карточка «удаление»: узел "
                  "выводится из обращения, не стирается.\n"
                  "5. Разберите карточки: «Применить» / «Принять» или «Отклонить»."
                  "\n\n"
                  "==Ни одна карточка не становится частью графа без вашего нажатия:== новое ждёт призраками на карте, "
                  "правки и удаления до «Применить» не меняют ничего. Ассистента можно и спросить: «какие изменения "
                  "ждут?»"
                  "\n\n"
                  "Осторожно: взять changeset — значит отметить его применённым. Даже если вы отклоните все карточки, в "
                  "списке ожидающих его больше не будет.",
            "de": "Changesets bringen in den Graphen, was außerhalb von Loretile geschehen ist — und jede Änderung "
                  "entscheidet ein Mensch."
                  "\n\n"
                  "1. Das System veröffentlicht den Text. Es braucht das Token [:changesets :token] (CHANGESETS_TOKEN); "
                  "ohne ist die Annahme aus. Vorn steht ein Kopf, Pflicht ist nur graph:\n\n" + CS_FILE("de") + "\n\n" + CS_CURL("de") +
                  "\n\n"
                  "2. Öffnen Sie diesen Graphen. Auf der Karte erscheint die Schaltfläche «Änderungen: 1»; sie öffnet das "
                  "Menü, wo im Abschnitt «Änderungen» die wartenden stehen.\n"
                  "3. Klicken Sie auf das Changeset. Ein neues Gespräch beginnt, und in den Graphen kommt die Quelle "
                  "changeset:PLAT-311 — ab da gilt das Changeset als angewendet und verschwindet aus der Liste.\n"
                  "4. Der Assistent liest den Text gegen den Graphen: «Änderung „…“: ich lese sie gegen den Graphen — "
                  "Neues, Korrekturen und Entfernungen kommen als Karten.» Neues sind gewöhnliche Karten. Eine Korrektur "
                  "an einem vorhandenen Knoten ist eine Karte «Änderung» (alt durchgestrichen → neu) mit «Anwenden». Eine "
                  "Entfernung ist eine Karte «Entfernung»: der Knoten wird ausgemustert, nicht gelöscht.\n"
                  "5. Gehen Sie die Karten durch: «Anwenden» / «Annehmen» oder «Verwerfen»."
                  "\n\n"
                  "==Keine Karte wird ohne Ihren Klick Teil des Graphen:== Neues wartet als Geister auf der Karte, "
                  "Korrekturen und Entfernungen ändern vor «Anwenden» nichts. Sie können den Assistenten auch fragen: „Welche "
                  "Änderungen warten?“"
                  "\n\n"
                  "Achtung: Ein Changeset aufnehmen heißt, es als angewendet zu markieren. Auch wenn Sie alle Karten "
                  "verwerfen, steht es nicht mehr bei den wartenden.",
            "en": "Changesets bring into the graph what happened outside Loretile — with a person deciding every "
                  "change."
                  "\n\n"
                  "1. The system posts the text. It needs the token [:changesets :token] (CHANGESETS_TOKEN); without "
                  "one, posting is off. A front matter opens it; only graph: is required:\n\n" + CS_FILE("en") + "\n\n" +
                  CS_CURL("en") + "\n\n"
                  "2. Open that graph. The map shows a “Changesets: 1” button; it opens the menu, where the "
                  "“Changesets” section lists the pending ones.\n"
                  "3. Press the changeset. A new conversation starts, and the source changeset:PLAT-311 is written "
                  "into the graph — from then on the changeset counts as applied and leaves the list.\n"
                  "4. The assistant reads the text against the graph: “Changeset “…”: reading it against the graph — "
                  "new things, edits and removals come as cards.” New things are ordinary cards. An edit of an "
                  "existing node is an “edit” card (old struck out → new) with “Apply”. A removal is a “removal” card: "
                  "the node is deprecated, not erased.\n"
                  "5. Decide each card: “Apply” / “Accept” or “Discard”."
                  "\n\n"
                  "==No card becomes part of the graph until you press it:== new things wait as ghosts on the map, "
                  "edits and removals change nothing before “Apply”. You can also ask the assistant: “which "
                  "changesets are waiting?”"
                  "\n\n"
                  "Pitfall: picking a changeset marks it applied. Even if you discard every card, it is no longer in "
                  "the pending list.",
        },
        example={
            "ru": "CI после слияния PR 311 отправляет PLAT-311 (выше). Сервер отвечает 201.\n"
                  "1. Вы открываете «Платформу — продакшен»: на карте «Изменений: 1».\n"
                  "2. Меню → «Изменения» → «Оформление заказа проверяет мошенничество до списания». Новый разговор, источник "
                  "changeset:PLAT-311 записан.\n"
                  "3. Карточки: связь «API оформления заказа —вызывает→ Скоринг мошенничества» — «Принять». Карточка "
                  "«изменение» у «Скоринга мошенничества»: старое определение зачёркнуто, новое — про оценку каждого оформления заказа, с цитатой из "
                  "текста — «Применить».\n"
                  "4. Кнопка «Изменений» исчезла: ждущих нет. В источниках графа видно, откуда пришла правка.",
            "de": "Nach dem Merge von PR 311 schickt die CI PLAT-311 (oben). Der Server antwortet 201.\n"
                  "1. Sie öffnen «Plattform — Produktion»: auf der Karte «Änderungen: 1».\n"
                  "2. Menü → «Änderungen» → «Der Checkout prüft auf Betrug, bevor er abbucht». Ein neues Gespräch, die "
                  "Quelle changeset:PLAT-311 ist geschrieben.\n"
                  "3. Die Karten: Verknüpfung «Checkout-API —ruft auf→ Betrugsbewertung» — «Annehmen». Eine Karte "
                  "«Änderung» an der Betrugsbewertung: die alte Definition durchgestrichen, die neue — jeder Checkout wird bewertet —, mit "
                  "dem Zitat aus dem Text — «Anwenden».\n"
                  "4. Die Schaltfläche «Änderungen» ist weg: nichts wartet. Unter den Quellen des Graphen steht, woher "
                  "die Korrektur kam.",
            "en": "After PR 311 is merged, CI posts PLAT-311 (above). The server answers 201.\n"
                  "1. You open “Platform — production”: the map shows “Changesets: 1”.\n"
                  "2. Menu → “Changesets” → “Checkout asks fraud scoring before it charges”. A new conversation; the "
                  "source changeset:PLAT-311 is written.\n"
                  "3. The cards: the link “Checkout API —calls→ Fraud scoring” — “Accept”. An “edit” card on Fraud "
                  "scoring: the old definition struck out, the new one — it scores each checkout — quoting the text — "
                  "“Apply”.\n"
                  "4. The “Changesets” button is gone: nothing waits. The graph's sources show where the edit came from.",
        },
        items=[
            sc(ru=("CI отправляет changeset без строки graph: в шапке. Что ответит сервер?",
                   ["Сохранит его для последнего открытого графа",
                    "Откажет: шапка должна назвать граф",
                    "Сохранит без графа, автор выберет граф сам",
                    "Примет и сразу передаст ассистенту"], 1),
               de=("Die CI schickt ein Changeset ohne die Zeile graph: im Kopf. Was antwortet der Server?",
                   ["Er speichert es für den zuletzt geöffneten Graphen",
                    "Er lehnt ab: der Kopf muss den Graphen nennen",
                    "Er speichert es ohne Graphen, die Autorin wählt selbst",
                    "Er nimmt es an und gibt es gleich dem Assistenten"], 1),
               en=("CI posts a changeset with no graph: line in its front matter. What does the server answer?",
                   ["It stores it for the graph opened last",
                    "It refuses: the front matter must name the graph",
                    "It stores it without a graph; the author picks one",
                    "It accepts it and hands it to the assistant at once"], 1)),
            sc(ru=("Вы взяли changeset, прочитали карточки и все отклонили. Что со списком ожидающих?",
                   ["Changeset снова в списке — ни одна карточка не принята",
                    "Changeset исчез с сервера совсем",
                    "Список не изменится, пока не нажмёте «Применить»",
                    "Его там нет: взятый changeset уже источник графа"], 3),
               de=("Sie nehmen ein Changeset auf, lesen die Karten und verwerfen alle. Was ist mit der Liste der wartenden?",
                   ["Das Changeset steht wieder darin — keine Karte wurde angenommen",
                    "Das Changeset ist ganz vom Server verschwunden",
                    "Die Liste ändert sich erst mit «Anwenden»",
                    "Nicht mehr: es ist schon Quelle des Graphen"], 3),
               en=("You pick a changeset, read its cards and discard them all. What about the pending list?",
                   ["The changeset is back in it — no card was accepted",
                    "The changeset is gone from the server altogether",
                    "The list does not change until you press “Apply”",
                    "Gone from it: it is already a source of the graph"], 3)),
            sc(ru=("В changeset написано, что сервис invoice-renderer выведен из эксплуатации. Что предложит ассистент?",
                   ["Стереть узел и все его связи",
                    "Карточку «удаление» для этого узла",
                    "Ничего: удалять может только API",
                    "Новую версию модели без типа «Сервис»"], 1),
               de=("Im Changeset steht, dass der Dienst invoice-renderer außer Betrieb ist. Was schlägt der Assistent vor?",
                   ["Den Knoten mit allen Verknüpfungen löschen",
                    "Eine Karte «Entfernung» für den Knoten",
                    "Nichts: entfernen kann nur die API",
                    "Eine neue Modell-Version ohne den Typ «Dienst»"], 1),
               en=("A changeset says the invoice-renderer service has been retired. What does the assistant propose?",
                   ["Erasing the node and all its links",
                    "A “removal” card: the node will be deprecated",
                    "Nothing: only the API can remove",
                    "A new model version without the Service type"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 5
    dict(
        id="use-learning",
        kind=":procedure",
        requires=["use-first-visit"],
        source="src-readme",
        title={"ru": "Курсы: собрать и пройти", "de": "Kurse: zusammenstellen und durchgehen", "en": "Courses: composing and taking one"},
        definition={
            "ru": "Курс собирают из тем любого графа данных. Ученик проходит его лентой: "
                  "диагностика, план из пробелов, темы с проверкой, итоговая проверка.",
            "de": "Ein Kurs entsteht aus den Themen eines beliebigen Datengraphen. Lernende gehen ihn als "
                  "Feed durch: Diagnose, ein Plan aus den Lücken, Themen mit Prüfung, die Abschlussprüfung.",
            "en": "A course is made from the topics of any data graph. A learner takes it as a "
                  "feed: a diagnostic, a plan of the gaps, topics with a check, a final check.",
        },
        explain={
            "ru": "Курс — это набор целей (тема и уровень) в графе данных, на любой модели; этот самый курс написан "
                  "в модели «Обучение». Переключатель «Автор» / «Учиться» наверху есть у графа, в котором есть хоть один курс."
                  "\n\n"
                  "1. Наверху переключитесь с «Автор» на «Учиться» — откроется страница «Курсы»: карточки курсов "
                  "и поиск «Поиск по курсам и темам».\n"
                  "2. На карточке курса нажмите «Начать» («Продолжить», если уже начали; «Открыть результат», если сдали).\n"
                  "3. Диагностика: вопросы без подсказок и без обратной связи — видно, что вы уже знаете. Их не больше, "
                  "чем задал курс (по умолчанию 12; на старте написано «до N вопросов»), и они разложены по всему "
                  "курсу. Тема, о которой не спросили, идёт в план.\n"
                  "4. План: «Ваш курс: N из M тем» — только пробелы, сначала то, без чего не обойтись.\n"
                  "5. Темы: объяснение, пример, потом «Проверка» — два верных ответа подряд на разные вопросы закрывают "
                  "тему. Между проверками открыт ассистент: спросите его о непонятном, он отвечает в рамках курса.\n"
                  "6. Итоговая проверка: без обратной связи, ассистент выключен. Сдано, если доля верных не ниже порога "
                  "курса (по умолчанию 80 %). Нет — следующий раунд закрывает оставшиеся пробелы."
                  "\n\n"
                  "Курс автор собирает на любом графе с узлами: «Новый курс» в меню или палитре, цели, «Порядок» "
                  "(«по связи «требует» — сначала то, без чего не обойтись» или «без порядка — темы в любом порядке»), "
                  "«Части» («группировать по связи «…»» или «без частей»), порог сдачи — и публикует. Опубликовать "
                  "можно, когда у каждой цели есть 1 материал и 3 вопроса её уровня; иначе курс скажет, чего не хватает: "
                  "«нужно: 1 материал и 3 вопроса уровня «…»»."
                  "\n\n"
                  "Совет: ==ответы и прогресс — только ваши==: в граф они не пишутся, и коллеги их не видят. Тема, закрытая в одном курсе графа, "
                  "засчитывается и в другом курсе того же графа — его карточка скажет об этом заранее.",
            "de": "Ein Kurs ist eine Menge von Zielen (Thema und Niveau) in einem Datengraphen, auf einem beliebigen "
                  "Modell; dieser Kurs selbst ist im Modell «Lernen» geschrieben. Den Umschalter «Autor» / «Lernen» oben "
                  "hat ein Graph, sobald er mindestens einen Kurs hat."
                  "\n\n"
                  "1. Schalten Sie oben von «Autor» auf «Lernen» — die Seite «Kurse» öffnet sich: die Kurskarten "
                  "und die Suche «Kurse und Themen durchsuchen».\n"
                  "2. Drücken Sie auf der Kurskarte «Starten» («Fortsetzen», wenn schon begonnen; «Ergebnis öffnen», wenn "
                  "bestanden).\n"
                  "3. Diagnose: Fragen ohne Hinweise und ohne Rückmeldung — so zeigt sich, was Sie schon können. Es sind "
                  "höchstens so viele, wie der Kurs festlegt (voreingestellt 12; am Start steht «bis zu N Fragen»), "
                  "verteilt über den ganzen Kurs. Ein Thema, nach dem nicht gefragt wurde, kommt in den Plan.\n"
                  "4. Plan: «Ihr Kurs: N von M Themen» — nur die Lücken, das Unverzichtbare zuerst.\n"
                  "5. Themen: Erklärung, Beispiel, dann «Prüfung» — zwei richtige Antworten in Folge auf verschiedene "
                  "Fragen schließen das Thema. Zwischen den Prüfungen ist der Assistent offen: fragen Sie ihn, was unklar "
                  "ist; er antwortet im Rahmen des Kurses.\n"
                  "6. Abschlussprüfung: ohne Rückmeldung, der Assistent ist aus. Bestanden, wenn der Anteil richtiger "
                  "Antworten die Schwelle des Kurses erreicht (voreingestellt 80 %). Sonst schließt die nächste Runde "
                  "die übrigen Lücken."
                  "\n\n"
                  "Einen Kurs stellt die Autorin auf jedem Graphen mit Knoten zusammen: «Neuer Kurs» im Menü oder in der "
                  "Palette, Ziele, «Reihenfolge» („nach „setzt voraus“ — zuerst das Unverzichtbare“ oder „ohne Reihenfolge — "
                  "Themen in beliebiger Folge“), «Teile» („nach „…“ gruppieren“ oder „ohne Teile“), Bestehensschwelle — "
                  "und veröffentlicht ihn. Veröffentlichen lässt er sich, wenn jedes Ziel 1 Material und 3 Fragen auf "
                  "seinem Niveau hat; sonst sagt der Kurs, was fehlt: „nötig: 1 Material und 3 Fragen auf Niveau „…““."
                  "\n\n"
                  "Tipp: ==Antworten und Fortschritt gehören nur Ihnen==: Sie werden nicht in den Graphen geschrieben, und Kollegen sehen sie nicht. Ein Thema, das in einem Kurs des "
                  "Graphen geschlossen ist, zählt auch in einem anderen Kurs desselben Graphen — dessen Karte sagt es "
                  "vorab.",
            "en": "A course is a set of targets (a topic and a level) in a data graph, on any model; this very course "
                  "is written in the “Learning” model. The “Author” / “Learn” switch at the top appears on a graph that "
                  "has at least one course."
                  "\n\n"
                  "1. At the top, switch from “Author” to “Learn” — the “Courses” page opens: the course cards "
                  "and the search “Search courses and topics”.\n"
                  "2. On a course card press “Start” (“Continue” once begun; “Open the result” once passed).\n"
                  "3. The diagnostic: questions with no hints and no feedback — that shows what you already know. There "
                  "are at most as many as the course sets (12 by default; the start says “up to N questions”), spread "
                  "over the whole course. A topic not asked about goes into the plan.\n"
                  "4. The plan: “Your course: N of M topics” — only the gaps, what is needed first coming first.\n"
                  "5. Topics: an explanation, an example, then a “Check” — two correct answers in a row, to different "
                  "questions, close the topic. Between checks the assistant is open: ask it what is unclear; it answers "
                  "within the course.\n"
                  "6. The final check: no feedback, the assistant is off. Passed when your share of right answers reaches "
                  "the course's threshold (80 % by default). If not, the next round closes the remaining gaps."
                  "\n\n"
                  "An author composes a course on any graph with nodes: “New course” in the menu or the palette, the "
                  "targets, “Order” (“by «requires» — what is needed first comes first” or “no order — topics in any "
                  "order”), “Parts” (“group by «…»” or “no parts”), the pass threshold — and publishes it. It can be "
                  "published once every target has 1 material and 3 questions at its level; until then the course says "
                  "what is missing: “needs 1 material and 3 questions at level «…»”."
                  "\n\n"
                  "Tip: ==answers and progress are yours alone==: they are not written into the graph, and colleagues do not see them. A topic closed in one course of a "
                  "graph counts in another course of the same graph too — that course's card says so up front.",
        },
        example=None,
        items=[
            sc(ru=("Вы открыли граф «Платформа — продакшен» (своя модель) и ищете переключатель «Учиться». Его нет. Почему?",
                   ["Курсы выключены в Настройках",
                    "В этом графе ещё нет ни одного курса",
                    "Переключатель есть только у графов модели «Обучение»",
                    "У вас нет прав ученика"], 1),
               de=("Sie öffnen den Graphen «Plattform — Produktion» (eigenes Modell) und suchen den Umschalter «Lernen». "
                   "Er fehlt. Warum?",
                   ["Kurse sind in den Einstellungen ausgeschaltet",
                    "Dieser Graph hat noch keinen einzigen Kurs",
                    "Den Umschalter haben nur Graphen des Modells «Lernen»",
                    "Ihnen fehlen Lernrechte"], 1),
               en=("You open the graph “Platform — production” (its own model) and look for the “Learn” switch. It "
                   "is not there. Why?",
                   ["Courses are turned off in Settings",
                    "This graph has no course yet",
                    "Only graphs on the “Learning” model have the switch",
                    "You lack learner rights"], 1)),
            sc(ru=("Идёт итоговая проверка, вы хотите спросить ассистента. Что будет?",
                   ["Ассистент ответит, но ответ не засчитается",
                    "Ассистент ответит одной подсказкой",
                    "Он выключен до конца проверки",
                    "Вопрос уйдёт автору курса"], 2),
               de=("Die Abschlussprüfung läuft, Sie möchten den Assistenten fragen. Was passiert?",
                   ["Der Assistent antwortet, die Antwort zählt aber nicht",
                    "Der Assistent gibt einen einzigen Hinweis",
                    "Er ist bis zum Ende der Prüfung aus",
                    "Die Frage geht an die Kursautorin"], 2),
               en=("The final check is running and you want to ask the assistant. What happens?",
                   ["The assistant answers, but the answer does not count",
                    "The assistant gives one hint",
                    "It is off until the check is over",
                    "The question goes to the course's author"], 2)),
            sc(ru=("В теме вы ответили верно, потом неверно, потом верно. Тема закрыта?",
                   ["Да: два верных из трёх",
                    "Нет: нужно два верных подряд",
                    "Да: последний ответ верный",
                    "Нет: тему закрывает только итоговая проверка"], 1),
               de=("In einem Thema antworten Sie richtig, dann falsch, dann richtig. Ist das Thema geschlossen?",
                   ["Ja: zwei von drei richtig",
                    "Nein: es braucht zwei richtige in Folge",
                    "Ja: die letzte Antwort war richtig",
                    "Nein: ein Thema schließt nur die Abschlussprüfung"], 1),
               en=("In a topic you answer right, then wrong, then right. Is the topic closed?",
                   ["Yes: two right out of three",
                    "No: it takes two right in a row",
                    "Yes: the last answer was right",
                    "No: only the final check closes a topic"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 6
    dict(
        id="use-settings",
        kind=":procedure",
        requires=["use-first-visit"],
        source="src-readme",
        title={"ru": "Настройки", "de": "Einstellungen", "en": "Settings"},
        definition={
            "ru": "Страница «Настройки» (#/settings): язык и тема, ИИ-модель ассистента, дневной лимит токенов и ваше имя "
                  "автора. Всё это — ваши личные настройки.",
            "de": "Die Seite «Einstellungen» (#/settings): Sprache und Design, das KI-Modell des Assistenten, das "
                  "Token-Limit pro Tag und Ihr Name als Autor·in. Alles sind Ihre persönlichen Einstellungen.",
            "en": "The “Settings” page (#/settings): language and theme, the assistant's AI model, the daily token budget "
                  "and your name as an author. All of them are your personal settings.",
        },
        explain={
            "ru": "Настройки открываются из меню (☰) → «Настройки» или значком шестерёнки в шапке ассистента. Разделов "
                  "четыре."
                  "\n\n"
                  "1. «Общие». «Язык» — RU, DE, EN: язык интерфейса. Новые темы в графе всё равно помечаются языком "
                  "самого графа; язык интерфейса берётся только для пустого графа. «Тема» — «Светлая», «Тёмная» или "
                  "«Как в системе».\n"
                  "2. «Ассистент» — строка «ИИ-модель: …». Это только сведения: ИИ-модель, адрес и токен задаёт тот, кто "
                  "запустил сервер, в его настройках. Ключа в браузере нет.\n"
                  "3. «Лимит токенов в день» — число и строка «Сегодня: … из … токенов · запросов: …». Вызов, который "
                  "перешёл бы лимит, не отправляется.\n"
                  "4. «Автор» — ваше имя и кнопка «Записать» («Имя записано»). ==Имя подписывает каждое ваше "
                  "изменение== и записывается в граф: история узла, скачанная копия и агенты видят, кто что добавил."
                  "\n\n"
                  "Других настроек на этой странице нет. Всё, что касается сервера — ИИ-модель, токены API и MCP, демо-графы "
                  "— задаётся в его конфигурации."
                  "\n\n"
                  "Совет: пока имени нет, ваши правки подписаны случайным id вида a-1f3c9e2b. Впишите имя сразу — "
                  "и каждая следующая правка будет подписана им.",
            "de": "Die Einstellungen öffnen Sie über das Menü (☰) → «Einstellungen» oder das Zahnrad im Kopf des "
                  "Assistenten. Es gibt vier Abschnitte."
                  "\n\n"
                  "1. «Allgemein». «Sprache» — RU, DE, EN: die Sprache der Oberfläche. Neue Themen in einem Graphen "
                  "tragen trotzdem die Sprache des Graphen; die Oberflächensprache gilt nur für einen leeren Graphen. "
                  "«Design» — «Hell», «Dunkel» oder «Systemeinstellung».\n"
                  "2. «Assistent» — die Zeile «KI-Modell: …». Nur zur Information: KI-Modell, Adresse und Token legt fest, wer "
                  "den Server betreibt, in dessen Einstellungen. Im Browser liegt kein Schlüssel.\n"
                  "3. «Token-Limit pro Tag» — eine Zahl und die Zeile «Heute: … von … Tokens · Anfragen: …». Ein Aufruf, "
                  "der das Limit überschreiten würde, wird nicht gesendet.\n"
                  "4. «Autor·in» — Ihr Name und «Speichern» («Name gespeichert»). ==Der Name zeichnet jede Ihrer "
                  "Änderungen== und wird in den Graphen geschrieben: die Historie eines Knotens, eine heruntergeladene "
                  "Kopie und Agenten sehen, wer was hinzugefügt hat."
                  "\n\n"
                  "Weitere Einstellungen hat die Seite nicht. Was den Server betrifft — KI-Modell, API- und MCP-Tokens, "
                  "Demo-Graphen — steht in seiner Konfiguration."
                  "\n\n"
                  "Tipp: Solange kein Name eingetragen ist, tragen Ihre Änderungen eine zufällige id, etwa a-1f3c9e2b. "
                  "Tragen Sie den Namen gleich ein — dann zeichnet er jede weitere Änderung.",
            "en": "Open Settings from the menu (☰) → “Settings”, or with the gear in the assistant's header. There are "
                  "four sections."
                  "\n\n"
                  "1. “General”. “Language” — RU, DE, EN: the interface language. New topics in a graph are still "
                  "stamped with the graph's own language; the interface language counts only for an empty graph. "
                  "“Theme” — “Light”, “Dark” or “System default”.\n"
                  "2. “Assistant” — the line “AI model: …”. It only informs: the AI model, its address and its token are "
                  "set by whoever runs the server, in its settings. No key lives in the browser.\n"
                  "3. “Tokens per day” — a number and the line “Today: … of … tokens · requests: …”. A call that would "
                  "cross the budget is not sent.\n"
                  "4. “Author” — your name and “Save” (“Name saved”). ==The name signs every change you "
                  "make== and is written into the graph: a node's history, a downloaded copy and agents see who added what."
                  "\n\n"
                  "The page has no other settings. Everything about the server — the AI model, the API and MCP tokens, "
                  "the demo graphs — is in its configuration."
                  "\n\n"
                  "Tip: until you enter a name, your edits carry a random id, such as a-1f3c9e2b. Enter it right away "
                  "— and every edit after that is signed with it.",
        },
        example={
            "ru": "Новая коллега из платёжной команды открывает Loretile впервые.\n"
                  "1. Меню → «Настройки». «Язык»: DE — интерфейс на немецком. Граф «Платформа — продакшен» остаётся "
                  "русским: её новые узлы получат его язык.\n"
                  "2. «Тема» — «Тёмная».\n"
                  "3. «Ассистент»: «модель: your-model» — менять тут нечего.\n"
                  "4. «Лимит токенов в день»: 400000 → 200000.\n"
                  "5. «Автор»: «Lena (payments)» → «Записать». Её первая правка replicas у payment-service в истории "
                  "узла подписана этим именем.",
            "de": "Eine neue Kollegin aus dem Payments-Team öffnet Loretile zum ersten Mal.\n"
                  "1. Menü → «Einstellungen». «Sprache»: EN — die Oberfläche ist englisch. Der Graph «Plattform — "
                  "Produktion» bleibt deutsch: ihre neuen Knoten tragen seine Sprache.\n"
                  "2. «Design» — «Dunkel».\n"
                  "3. «Assistent»: «Modell: your-model» — hier ist nichts zu ändern.\n"
                  "4. «Token-Limit pro Tag»: 400000 → 200000.\n"
                  "5. «Autor·in»: „Lena (payments)“ → «Speichern». Ihre erste Änderung an replicas von payment-service "
                  "trägt in der Historie des Knotens diesen Namen.",
            "en": "A new colleague from the payments team opens Loretile for the first time.\n"
                  "1. Menu → “Settings”. “Language”: DE — the interface is German. The graph “Platform — production” "
                  "stays English: her new nodes are stamped with its language.\n"
                  "2. “Theme” — “Dark”.\n"
                  "3. “Assistant”: “model: your-model” — nothing to change here.\n"
                  "4. “Tokens per day”: 400000 → 200000.\n"
                  "5. “Author”: “Lena (payments)” → “Save”. Her first edit of payment-service's replicas carries that "
                  "name in the node's history.",
        },
        items=[
            sc(ru=("Вы хотите, чтобы ассистент работал на другой модели. Где это меняется?",
                   ["В Настройках, раздел «Ассистент»",
                    "В Настройках, вставив свой ключ",
                    "В конфигурации сервера",
                    "Командой /model в чате"], 2),
               de=("Der Assistent soll ein anderes KI-Modell nutzen. Wo ändern Sie das?",
                   ["In den Einstellungen, Abschnitt «Assistent»",
                    "In den Einstellungen, mit einem eigenen Schlüssel",
                    "In der Konfiguration des Servers",
                    "Mit dem Befehl /model im Chat"], 2),
               en=("You want the assistant to use another AI model. Where is that changed?",
                   ["In Settings, the “Assistant” section",
                    "In Settings, by pasting your own key",
                    "In the server's configuration",
                    "With the /model command in the chat"], 2)),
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
            sc(ru=("В истории узла ваши правки подписаны случайным id, а не именем. Что сделать?",
                   ["Вписать имя в разделе «Автор» и «Записать»",
                    "Попросить администратора задать имя на сервере",
                    "Войти в Loretile под своей учётной записью",
                    "Скачать копию графа и вписать имя в файл"], 0),
               de=("In der Historie eines Knotens tragen Ihre Änderungen eine zufällige id statt eines Namens. Was tun Sie?",
                   ["Namen unter «Autor·in» speichern",
                    "Den Administrator bitten, den Namen auf dem Server zu setzen",
                    "Sich mit dem eigenen Konto bei Loretile anmelden",
                    "Eine Kopie des Graphen herunterladen und den Namen in die Datei schreiben"], 0),
               en=("In a node's history your edits carry a random id instead of a name. What do you do?",
                   ["Save your name under “Author”",
                    "Ask the administrator to set your name on the server",
                    "Sign in to Loretile with your own account",
                    "Download a copy of the graph and write your name into the file"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 7
    dict(
        id="use-run-docker",
        kind=":procedure",
        requires=[],
        source="src-install",
        title={"ru": "Запустить у себя: Docker", "de": "Selbst betreiben: Docker", "en": "Run it yourself: Docker"},
        definition={
            "ru": "Loretile — один сервер в одном Docker-образе: он отдаёт приложение, держит токен ИИ-модели и все графы в "
                  "одном файле SQLite. Запуск — одна команда docker run.",
            "de": "Loretile ist ein Server in einem Docker-Image: er liefert die App aus, hält das Token des KI-Modells und "
                  "alle Graphen in einer SQLite-Datei. Gestartet wird mit einem docker run.",
            "en": "Loretile is one server in one Docker image: it serves the app, holds the AI model's token and keeps "
                  "every graph in one SQLite file. One docker run starts it.",
        },
        explain={
            "ru": "Своего сервиса у Loretile нет — вы запускаете его у себя."
                  "\n\n"
                  "1. Подготовьте модель: адрес любого OpenAI-подобного /chat/completions (LLM_URL), имя модели "
                  "(LLM_MODEL) и токен (LLM_TOKEN). Для эндпоинта вида /v1/messages добавьте LLM_SHAPE=anthropic.\n"
                  "2. Запустите:\n\n" + DOCKER + "\n\n"
                  "3. Откройте http://localhost:8080/. GET /api/health отвечает ok, когда сервер поднялся. Токен "
                  "модели остаётся на сервере: браузер обращается к его api/llm, ключа он не видит.\n"
                  "4. Демо-графы. При первом запуске в пустую базу сервер один раз заводит демо-графы — "
                  "[:app :demos], по умолчанию true; APP_DEMOS=false — без них. Их язык — [:app :demos-locale] "
                  "(APP_DEMOS_LOCALE): ru (по умолчанию), de или en."
                  "\n\n"
                  "==Том -v loretile:/var/lib/loretile обязателен:== в нём loretile.sqlite3 со всеми графами. Без тома "
                  "графы исчезнут вместе с контейнером."
                  "\n\n"
                  "Осторожно: входа в Loretile нет. Любой, кто достучался до сервера, читает, меняет, архивирует и "
                  "удаляет все графы. Ставьте сервер за свой прокси с аутентификацией.",
            "de": "Einen gehosteten Dienst gibt es nicht — Sie betreiben Loretile selbst."
                  "\n\n"
                  "1. Bereiten Sie das Modell vor: die Adresse eines beliebigen OpenAI-artigen /chat/completions "
                  "(LLM_URL), den Modellnamen (LLM_MODEL) und das Token (LLM_TOKEN). Für einen Endpunkt wie "
                  "/v1/messages setzen Sie zusätzlich LLM_SHAPE=anthropic.\n"
                  "2. Starten Sie:\n\n" + DOCKER + "\n\n"
                  "3. Öffnen Sie http://localhost:8080/. GET /api/health antwortet ok, sobald der Server läuft. Das "
                  "Token des KI-Modells bleibt auf dem Server: der Browser ruft dessen api/llm auf und sieht keinen "
                  "Schlüssel.\n"
                  "4. Demo-Graphen. Beim ersten Start in eine leere Datenbank legt der Server einmal die Demo-Graphen "
                  "an — [:app :demos], voreingestellt true; APP_DEMOS=false — ohne sie. Ihre Sprache: "
                  "[:app :demos-locale] (APP_DEMOS_LOCALE): ru (Standard), de oder en."
                  "\n\n"
                  "==Das Volume -v loretile:/var/lib/loretile ist Pflicht:== darin liegt loretile.sqlite3 mit allen "
                  "Graphen. Ohne Volume verschwinden die Graphen mit dem Container."
                  "\n\n"
                  "Achtung: Loretile hat keine Anmeldung. Wer den Server erreicht, kann jeden Graphen lesen, ändern, "
                  "archivieren und löschen. Stellen Sie ihn hinter Ihren Proxy mit Authentifizierung.",
            "en": "There is no hosted service — you run Loretile yourself."
                  "\n\n"
                  "1. Get the model ready: the address of any OpenAI-style /chat/completions (LLM_URL), the model's "
                  "name (LLM_MODEL) and the token (LLM_TOKEN). For an endpoint like /v1/messages add "
                  "LLM_SHAPE=anthropic.\n"
                  "2. Start it:\n\n" + DOCKER + "\n\n"
                  "3. Open http://localhost:8080/. GET /api/health answers ok once the server is up. The AI model's token "
                  "stays on the server: the browser calls its api/llm and never sees a key.\n"
                  "4. Demo graphs. On its first start, into an empty database, the server seeds the demo graphs once "
                  "— [:app :demos], true by default; APP_DEMOS=false for none. Their language is [:app :demos-locale] "
                  "(APP_DEMOS_LOCALE): ru (the default), de or en."
                  "\n\n"
                  "==The volume -v loretile:/var/lib/loretile is a must:== it holds loretile.sqlite3 with every graph. "
                  "Without it the graphs are gone with the container."
                  "\n\n"
                  "Pitfall: Loretile has no login. Anyone who reaches the server can read, change, archive and delete "
                  "every graph. Put it behind your auth proxy.",
        },
        example={
            "ru": "Команда платформы ставит Loretile на внутренний сервер.\n"
                  "1. docker run как выше, с APP_DEMOS_LOCALE=en. В журнале — строки о заведённых демо-графах.\n"
                  "2. curl http://localhost:8080/api/health → ok.\n"
                  "3. Открывают приложение — первым открывается страница «Графы»: демо-графы на английском, рядом "
                  "заводят «Модель платформы» и «Платформу — продакшен».\n"
                  "4. Через неделю решают, что демо нужны на немецком, и перезапускают с APP_DEMOS_LOCALE=de. Ничего не "
                  "меняется: база уже не пуста, демо заводятся только один раз.\n"
                  "5. Снаружи сервер закрыт прокси с входом через корпоративный каталог.",
            "de": "Das Plattform-Team stellt Loretile auf einen internen Server.\n"
                  "1. docker run wie oben, mit APP_DEMOS_LOCALE=en. Im Log stehen Zeilen zu den angelegten Demo-Graphen.\n"
                  "2. curl http://localhost:8080/api/health → ok.\n"
                  "3. Die App öffnet sich mit der Seite «Graphen»: die Demo-Graphen auf Englisch; daneben legt das Team "
                  "«Plattformmodell» und «Plattform — Produktion» an.\n"
                  "4. Eine Woche später sollen die Demos deutsch sein: Neustart mit APP_DEMOS_LOCALE=de. Nichts ändert "
                  "sich: die Datenbank ist nicht mehr leer, Demos werden nur einmal angelegt.\n"
                  "5. Von außen steht der Server hinter einem Proxy mit Anmeldung über das Firmenverzeichnis.",
            "en": "The platform team puts Loretile on an internal server.\n"
                  "1. docker run as above, with APP_DEMOS_LOCALE=en. The log has lines about the demo graphs seeded.\n"
                  "2. curl http://localhost:8080/api/health → ok.\n"
                  "3. They open the app and land on the “Graphs” page: the demo graphs in English; next to them they make "
                  "“Platform model” and “Platform — production”.\n"
                  "4. A week later they want the demos in German and restart with APP_DEMOS_LOCALE=de. Nothing changes: "
                  "the database is no longer empty, and demos are seeded only once.\n"
                  "5. From outside, the server sits behind a proxy that signs people in through the company directory.",
        },
        items=[
            sc(ru=("Вы запустили контейнер без -v, завели два графа, потом сделали docker rm и запустили новый. Что с графами?",
                   ["Они на месте: образ хранит базу внутри",
                    "Они в браузере и вернутся на сервер сами",
                    "Их нет: база была внутри контейнера",
                    "Новый контейнер заведёт их заново из демо"], 2),
               de=("Sie starten den Container ohne -v, legen zwei Graphen an, dann docker rm und ein neuer Start. Was ist "
                   "mit den Graphen?",
                   ["Sie sind da: das Image hält die Datenbank in sich",
                    "Sie liegen im Browser und kommen von selbst zurück",
                    "Weg: die Datenbank lag im Container",
                    "Der neue Container legt sie aus den Demos neu an"], 2),
               en=("You start the container without -v, make two graphs, then docker rm and start a new one. What about "
                   "the graphs?",
                   ["They are there: the image keeps the database inside",
                    "They are in the browser and come back by themselves",
                    "Gone: the database was inside the container",
                    "The new container seeds them again from the demos"], 2)),
            sc(ru=("Ваш эндпоинт модели принимает запросы в формате /v1/messages. Что добавить к docker run?",
                   ["LLM_NATIVE_TOOLS=false",
                    "Ничего: формат определяется по адресу",
                    "Суффикс /chat/completions к LLM_URL",
                    "LLM_SHAPE=anthropic"], 3),
               de=("Ihr Modell-Endpunkt nimmt Anfragen im Format /v1/messages. Was kommt zum docker run dazu?",
                   ["LLM_NATIVE_TOOLS=false",
                    "Nichts: das Format ergibt sich aus der Adresse",
                    "Das Suffix /chat/completions an LLM_URL",
                    "LLM_SHAPE=anthropic"], 3),
               en=("Your model endpoint takes requests in the /v1/messages format. What do you add to docker run?",
                   ["LLM_NATIVE_TOOLS=false",
                    "Nothing: the format follows from the address",
                    "A /chat/completions suffix on LLM_URL",
                    "LLM_SHAPE=anthropic"], 3)),
            sc(ru=("Сервер работает месяц, в базе есть графы. Вы перезапускаете его с APP_DEMOS_LOCALE=de. Что будет с "
                   "демо-графами?",
                   ["Ничего: база уже не пуста",
                    "Они переведутся на немецкий",
                    "Появятся немецкие рядом с прежними",
                    "Прежние удалятся, появятся немецкие"], 0),
               de=("Der Server läuft seit einem Monat, die Datenbank hat Graphen. Sie starten neu mit APP_DEMOS_LOCALE=de. "
                   "Was passiert mit den Demo-Graphen?",
                   ["Nichts: die Datenbank ist nicht leer",
                    "Sie werden ins Deutsche übersetzt",
                    "Deutsche kommen neben den alten dazu",
                    "Die alten werden gelöscht, deutsche angelegt"], 0),
               en=("The server has run for a month and the database has graphs. You restart it with APP_DEMOS_LOCALE=de. "
                   "What happens to the demo graphs?",
                   ["Nothing: the database is not empty",
                    "They are translated into German",
                    "German ones appear beside the old ones",
                    "The old ones are deleted, German ones seeded"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 8
    dict(
        id="use-config",
        kind=":procedure",
        requires=["use-run-docker"],
        source="src-install",
        title={"ru": "Файл настроек и переменные окружения",
               "de": "Die Konfigurationsdatei und Umgebungsvariablen",
               "en": "The config file and environment variables"},
        definition={
            "ru": "Настройки сервера берутся из трёх мест, и последнее побеждает: встроенные значения, EDN-файл по "
                  "LORETILE_CONFIG, переменные окружения. Файл перечитывается каждые 10 секунд.",
            "de": "Die Einstellungen des Servers kommen aus drei Quellen, die letzte gewinnt: eingebaute Werte, eine "
                  "EDN-Datei unter LORETILE_CONFIG, Umgebungsvariablen. Die Datei wird alle 10 Sekunden neu gelesen.",
            "en": "The server's settings come from three places, the last one winning: built-in defaults, an EDN file "
                  "named by LORETILE_CONFIG, environment variables. The file is re-read every 10 seconds.",
        },
        explain={
            "ru": "Когда настроек больше трёх-четырёх, держите их в одном файле."
                  "\n\n"
                  "1. Напишите /etc/loretile/config.edn:\n\n" + CONFIG + "\n\n"
                  "2. Подключите его только для чтения и назовите в LORETILE_CONFIG — как file:///… или просто путь:"
                  "\n\n" + CONFIG_RUN + "\n\n"
                  "3. Меняйте файл на ходу: он перечитывается каждые 10 секунд ([:config :reload-ms]), перезапуск не "
                  "нужен. Исключение — порт, он читается при старте.\n"
                  "4. Любой ключ можно задать переменной окружения: путь через «_», заглавными, дефис тоже становится "
                  "«_». [:llm :token-ttl-ms] — это LLM_TOKEN_TTL_MS. ==Переменная окружения сильнее файла.==\n"
                  "5. Токен, который меняется, отдайте функции. В token.clj последняя форма — функция без аргументов:"
                  "\n\n" + TOKEN_FN + "\n\n"
                  "Она возвращает строку или {:token … :expires-at …} / {:token … :expires-in-ms n}. Без срока токен "
                  "живёт [:llm :token-ttl-ms] — час. Обновляется на 80 % срока и сразу, если шлюз ответил 401. Та же "
                  "функция из classpath — :token-provider."
                  "\n\n"
                  "Все настройки с комментариями — в server/config.example.edn, с пояснениями — в docs/installation.md."
                  "\n\n"
                  "Осторожно: файл, который не читается или не подходит, при старте останавливает сервер; позже — "
                  "только пишется в журнал, а в силе остаётся последний хороший. Загляните в журнал после правки.",
            "de": "Sobald es mehr als drei, vier Einstellungen sind, gehören sie in eine Datei."
                  "\n\n"
                  "1. Schreiben Sie /etc/loretile/config.edn:\n\n" + CONFIG + "\n\n"
                  "2. Binden Sie sie schreibgeschützt ein und nennen Sie sie in LORETILE_CONFIG — als file:///… oder als "
                  "einfachen Pfad:\n\n" + CONFIG_RUN + "\n\n"
                  "3. Ändern Sie die Datei im Betrieb: sie wird alle 10 Sekunden neu gelesen ([:config :reload-ms]), ein "
                  "Neustart ist nicht nötig. Ausnahme ist der Port, er wird beim Start gelesen.\n"
                  "4. Jeder Schlüssel geht auch als Umgebungsvariable: der Pfad mit „_“ verbunden, in Großbuchstaben, "
                  "auch ein Bindestrich wird „_“. [:llm :token-ttl-ms] ist LLM_TOKEN_TTL_MS. ==Die Umgebungsvariable "
                  "schlägt die Datei.==\n"
                  "5. Ein Token, das wechselt, liefert eine Funktion. In token.clj ist die letzte Form eine Funktion "
                  "ohne Argumente:\n\n" + TOKEN_FN + "\n\n"
                  "Sie gibt einen String zurück oder {:token … :expires-at …} / {:token … :expires-in-ms n}. Ohne Ablauf "
                  "gilt das Token [:llm :token-ttl-ms] lang — eine Stunde. Erneuert wird bei 80 % der Laufzeit und sofort, "
                  "wenn das Gateway 401 antwortet. Dieselbe Funktion im Classpath: :token-provider."
                  "\n\n"
                  "Alle Einstellungen mit Kommentaren stehen in server/config.example.edn, erklärt in "
                  "docs/installation.md."
                  "\n\n"
                  "Achtung: Eine Datei, die sich nicht lesen lässt oder nicht passt, stoppt den Server beim Start; "
                  "später wird sie nur im Log gemeldet, und die letzte gute Konfiguration bleibt in Kraft. Sehen Sie "
                  "nach einer Änderung ins Log.",
            "en": "Once you have more than three or four settings, keep them in one file."
                  "\n\n"
                  "1. Write /etc/loretile/config.edn:\n\n" + CONFIG + "\n\n"
                  "2. Mount it read-only and name it in LORETILE_CONFIG — as file:///… or a plain path:\n\n" +
                  CONFIG_RUN + "\n\n"
                  "3. Change the file while it runs: it is re-read every 10 seconds ([:config :reload-ms]), no "
                  "restart needed. The exception is the port, read at start.\n"
                  "4. Any key can be set from the environment: the path joined with “_”, upper-cased, a hyphen also "
                  "becoming “_”. [:llm :token-ttl-ms] is LLM_TOKEN_TTL_MS. ==The environment beats the file.==\n"
                  "5. A token that changes comes from a function. In token.clj the last form is a function of no "
                  "arguments:\n\n" + TOKEN_FN + "\n\n"
                  "It returns a string, or {:token … :expires-at …} / {:token … :expires-in-ms n}. Without an expiry "
                  "the token lives [:llm :token-ttl-ms] — an hour. It is refreshed at 80 % of its life, and at once "
                  "when the gateway answers 401. The same function on the classpath: :token-provider."
                  "\n\n"
                  "Every setting, with comments, is in server/config.example.edn; explained in docs/installation.md."
                  "\n\n"
                  "Pitfall: a file the server cannot read, or that does not fit the settings, stops it at start; "
                  "later such a file is only reported in the log, and the last good config stays in force. Check the "
                  "log after an edit.",
        },
        example={
            "ru": "Нужно сменить модель без простоя.\n"
                  "1. В config.edn :model \"your-model\" → :model \"your-model-large\". Сохранить.\n"
                  "2. Через несколько секунд в журнале «config reloaded from file:///etc/loretile/config.edn». Кто "
                  "перезагрузит страницу, работает с новой моделью: Настройки показывают «модель: your-model-large». "
                  "Вкладка, открытая раньше, шлёт прежнюю модель до перезагрузки.\n"
                  "3. На другом сервере та же правка ничего не дала: его запускали с -e LLM_MODEL=your-model, а "
                  "переменная окружения сильнее файла. Убрать её можно, только пересоздав контейнер без неё.",
            "de": "Das Modell soll ohne Ausfall wechseln.\n"
                  "1. In config.edn :model \"your-model\" → :model \"your-model-large\". Speichern.\n"
                  "2. Nach einigen Sekunden steht im Log „config reloaded from file:///etc/loretile/config.edn“. Wer die "
                  "Seite neu lädt, arbeitet mit dem neuen Modell: die Einstellungen zeigen «Modell: your-model-large». "
                  "Ein Tab, der vorher offen war, schickt bis zum Neuladen das alte Modell.\n"
                  "3. Auf einem anderen Server bewirkt dieselbe Änderung nichts: er wurde mit -e LLM_MODEL=your-model "
                  "gestartet, und die Umgebungsvariable schlägt die Datei. Loswerden kann man sie nur, indem man den "
                  "Container ohne sie neu anlegt.",
            "en": "You need to switch the model with no downtime.\n"
                  "1. In config.edn, :model \"your-model\" → :model \"your-model-large\". Save.\n"
                  "2. A few seconds later the log says “config reloaded from file:///etc/loretile/config.edn”. Whoever "
                  "reloads the page works with the new model: Settings show “model: your-model-large”. A tab opened "
                  "before keeps sending the old model until it is reloaded.\n"
                  "3. On another server the same edit does nothing: it was started with -e LLM_MODEL=your-model, and "
                  "the environment beats the file. Only recreating the container without it removes it.",
        },
        items=[
            sc(ru=("Как называется переменная окружения для [:server :max-request-mb]?",
                   ["LORETILE_SERVER_MAX_REQUEST_MB",
                    "SERVER_MAX_REQUEST_MB",
                    "MAX_REQUEST_MB",
                    "SERVER_MAX-REQUEST-MB"], 1),
               de=("Wie heißt die Umgebungsvariable für [:server :max-request-mb]?",
                   ["LORETILE_SERVER_MAX_REQUEST_MB",
                    "SERVER_MAX_REQUEST_MB",
                    "MAX_REQUEST_MB",
                    "SERVER_MAX-REQUEST-MB"], 1),
               en=("What is the environment variable for [:server :max-request-mb]?",
                   ["LORETILE_SERVER_MAX_REQUEST_MB",
                    "SERVER_MAX_REQUEST_MB",
                    "MAX_REQUEST_MB",
                    "SERVER_MAX-REQUEST-MB"], 1)),
            sc(ru=("Сервер работает. Вы сохранили config.edn с синтаксической ошибкой. Что произойдёт?",
                   ["Сервер остановится до исправления",
                    "Сервер вернётся к встроенным значениям по умолчанию",
                    "Ошибка в журнале, работает прежний файл",
                    "Применятся ключи до места ошибки"], 2),
               de=("Der Server läuft. Sie speichern config.edn mit einem Syntaxfehler. Was passiert?",
                   ["Der Server hält an, bis der Fehler behoben ist",
                    "Der Server fällt auf die eingebauten Werte zurück",
                    "Fehler im Log, die alte Datei gilt weiter",
                    "Die Schlüssel bis zum Fehler werden übernommen"], 2),
               en=("The server is running. You save config.edn with a syntax error. What happens?",
                   ["The server stops until it is fixed",
                    "The server falls back to the built-in defaults",
                    "Logged; the last good file stays",
                    "The keys before the error are applied"], 2)),
            sc(ru=("Токен шлюза модели живёт 15 минут, и его выдаёт ваш внутренний сервис. Как это настроить?",
                   ["Указать :token и перечитывать файл каждые 15 минут",
                    "Функцией в :token-provider-file",
                    "Поставить LLM_TOKEN_TTL_MS=900000 рядом с LLM_TOKEN",
                    "Вписывать токен в Настройках каждого браузера"], 1),
               de=("Das Token des Modell-Gateways gilt 15 Minuten und kommt von einem internen Dienst. Wie richten Sie "
                   "das ein?",
                   ["Mit :token und einer Datei, die Sie alle 15 Minuten neu schreiben",
                    "Mit einer Funktion in :token-provider-file",
                    "Mit LLM_TOKEN_TTL_MS=900000 neben LLM_TOKEN",
                    "Indem jeder Browser das Token in den Einstellungen einträgt"], 1),
               en=("The AI model gateway's token lives 15 minutes and comes from an internal service. How do you set that up?",
                   ["Use :token and rewrite the file every 15 minutes",
                    "A function in :token-provider-file",
                    "Set LLM_TOKEN_TTL_MS=900000 next to LLM_TOKEN",
                    "Have every browser paste the token in Settings"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 9
    dict(
        id="use-operate",
        kind=":procedure",
        requires=["use-config"],
        source="src-install",
        title={"ru": "Эксплуатация: обновление, резервная копия, память",
               "de": "Betrieb: Update, Sicherung, Speicher",
               "en": "Operating it: upgrades, backups, memory"},
        definition={
            "ru": "Сервер Loretile держит все графы в одном файле SQLite. Отсюда правила: один процесс на файл, "
                  "обновление — остановить и запустить, копия — при остановленном сервере или через .backup.",
            "de": "Der Loretile-Server hält alle Graphen in einer SQLite-Datei. Daraus folgen die Regeln: ein Prozess je "
                  "Datei, ein Update heißt anhalten und starten, gesichert wird bei angehaltenem Server oder mit .backup.",
            "en": "The Loretile server keeps every graph in one SQLite file. Hence the rules: one process per file; an "
                  "upgrade is stop, then start; a backup is taken with the server stopped or through .backup.",
        },
        explain={
            "ru": "Как обслуживать работающий сервер."
                  "\n\n"
                  "1. ==Один серверный процесс на один файл SQLite.== Никогда не запускайте два контейнера на одном "
                  "томе — и при выкатке тоже: блокировки живут внутри одной JVM, два процесса испортят друг другу записи.\n"
                  "2. Обновление: образ ghcr.io/smogstate/loretile:<версия> (или :latest), каждый релиз на GitHub "
                  "называет свой образ. Остановите старый контейнер, запустите новый на том же томе:\n\n" + UPGRADE +
                  "\n\n"
                  "Если новый релиз меняет таблицы проекции, сервер пересоздаёт их при старте (журнал об этом пишет), а "
                  "каждый граф пересобирается из событий при первом чтении. Если же изменился только расчёт графа, "
                  "графы пересобираются в фоне, а прежние строки пока отвечают. Ваших шагов не нужно; большие графы в "
                  "первый раз отвечают медленнее.\n"
                  "3. Резервная копия: копируйте файл при остановленном сервере — или онлайн, средствами SQLite:\n\n" +
                  BACKUP + "\n\n"
                  "4. Память. Кэши сервера делят [:server :cache-percent] (40 %) кучи JVM. Куча по умолчанию — четверть "
                  "памяти контейнера; больше даёт -e JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70. SQLite живёт вне кучи: "
                  "64 МБ кэша страниц и до 256 МБ отображённого файла — оставьте контейнеру этот запас."
                  "\n\n"
                  "Осторожно: не копируйте файл обычным cp, пока сервер работает, — для этого есть .backup.",
            "de": "Wie Sie einen laufenden Server pflegen."
                  "\n\n"
                  "1. ==Ein Serverprozess je SQLite-Datei.== Starten Sie nie zwei Container auf demselben Volume — auch "
                  "nicht beim Ausrollen: die Sperren leben in einer JVM, zwei Prozesse verderben sich gegenseitig die "
                  "Schreibvorgänge.\n"
                  "2. Update: das Image ghcr.io/smogstate/loretile:<Version> (oder :latest), jedes Release auf GitHub "
                  "nennt sein Image. Halten Sie den alten Container an und starten Sie den neuen auf demselben Volume:"
                  "\n\n" + UPGRADE + "\n\n"
                  "Ändert ein neues Release die Tabellen der Projektion, legt der Server sie beim Start neu an (das Log "
                  "sagt es), und jeder Graph wird beim ersten Lesen aus seinen Ereignissen neu gebaut. Ändert sich nur die Berechnung des "
                  "Graphen, werden die Graphen im Hintergrund neu gebaut, die alten Zeilen antworten so lange. Sie "
                  "müssen nichts tun; große Graphen antworten beim ersten Mal langsamer.\n"
                  "3. Sicherung: kopieren Sie die Datei bei angehaltenem Server — oder im Betrieb mit SQLite selbst:\n\n" +
                  BACKUP + "\n\n"
                  "4. Speicher. Die Caches des Servers teilen sich [:server :cache-percent] (40 %) des JVM-Heaps. Der Heap "
                  "ist standardmäßig ein Viertel des Container-Speichers; mehr gibt -e "
                  "JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70. SQLite lebt außerhalb des Heaps: 64 MB Seiten-Cache und bis "
                  "zu 256 MB abgebildete Datei — lassen Sie dem Container diesen Spielraum."
                  "\n\n"
                  "Achtung: Kopieren Sie die Datei nicht mit einfachem cp, während der Server läuft — dafür gibt es "
                  ".backup.",
            "en": "How to look after a running server."
                  "\n\n"
                  "1. ==One server process per SQLite file.== Never run two containers on the same volume — a rolling "
                  "deploy included: the locks live inside one JVM, and two processes would spoil each other's writes.\n"
                  "2. Upgrades: the image ghcr.io/smogstate/loretile:<version> (or :latest); each release on GitHub "
                  "names its image. Stop the old container, start the new one on the same volume:\n\n" + UPGRADE +
                  "\n\n"
                  "If a new release changes the projection's tables, the server makes them again at start (the log "
                  "says so) and rebuilds each graph from its events on first read. If only the fold changed, the graphs are "
                  "rebuilt in the background while the old rows keep answering. No step of yours; large graphs answer "
                  "slower that first time.\n"
                  "3. Backups: copy the file while the server is stopped — or online, with SQLite itself:\n\n" + BACKUP +
                  "\n\n"
                  "4. Memory. The server's caches share [:server :cache-percent] (40 %) of the JVM's heap. The heap is "
                  "a quarter of the container's memory by default; give it more with -e "
                  "JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70. SQLite lives outside the heap: a 64 MB page cache and up "
                  "to 256 MB of the file mapped — leave the container that much room."
                  "\n\n"
                  "Pitfall: do not copy the file with a plain cp while the server runs — that is what .backup is for.",
        },
        example={
            "ru": "Пятница, обновление с 0.62 на 0.63.\n"
                  "1. Онлайн-копия через .backup — сервер работает, пользователи ничего не замечают.\n"
                  "2. docker stop loretile && docker rm loretile.\n"
                  "3. docker run … ghcr.io/smogstate/loretile:0.63.0 на том же томе loretile.\n"
                  "4. curl …/api/version → {\"version\": \"0.63.0\"}. В журнале: таблицы проекции созданы заново.\n"
                  "5. Первое открытие urn:acme:platform:landscape занимает дольше обычного — граф пересобирается из "
                  "событий. Дальше как прежде.\n"
                  "Чего не делали: не поднимали 0.63 рядом с работающей 0.62 на том же томе.",
            "de": "Freitag, Update von 0.62 auf 0.63.\n"
                  "1. Sicherung im Betrieb mit .backup — der Server läuft, niemand merkt etwas.\n"
                  "2. docker stop loretile && docker rm loretile.\n"
                  "3. docker run … ghcr.io/smogstate/loretile:0.63.0 auf demselben Volume loretile.\n"
                  "4. curl …/api/version → {\"version\": \"0.63.0\"}. Im Log: die Tabellen der Projektion neu angelegt.\n"
                  "5. Das erste Öffnen von urn:acme:platform:landscape dauert länger — der Graph wird aus seinen "
                  "Ereignissen neu gebaut. Danach wie gewohnt.\n"
                  "Was nicht geschah: 0.63 neben der laufenden 0.62 auf demselben Volume zu starten.",
            "en": "Friday, an upgrade from 0.62 to 0.63.\n"
                  "1. An online copy with .backup — the server runs, nobody notices.\n"
                  "2. docker stop loretile && docker rm loretile.\n"
                  "3. docker run … ghcr.io/smogstate/loretile:0.63.0 on the same volume loretile.\n"
                  "4. curl …/api/version → {\"version\": \"0.63.0\"}. The log: the projection's tables made again.\n"
                  "5. The first open of urn:acme:platform:landscape takes longer — the graph is rebuilt from its events. "
                  "Then it is as before.\n"
                  "What they did not do: start 0.63 beside the running 0.62 on the same volume.",
        },
        items=[
            sc(ru=("Чтобы обновиться без простоя, вы хотите поднять новый контейнер на том же томе и только потом "
                   "остановить старый. Что не так?",
                   ["Ничего, так и надо",
                    "Два процесса на одном файле — нельзя",
                    "Новый контейнер не увидит графы, пока старый работает",
                    "Нужен сначала экспорт каждого графа"], 1),
               de=("Für ein Update ohne Ausfall wollen Sie den neuen Container auf demselben Volume starten und erst "
                   "dann den alten anhalten. Was ist falsch?",
                   ["Nichts, genau so",
                    "Zwei Prozesse auf einer Datei — das geht nicht",
                    "Der neue Container sieht die Graphen nicht, solange der alte läuft",
                    "Erst muss jeder Graph exportiert werden"], 1),
               en=("For an upgrade with no downtime you want to start the new container on the same volume, then stop "
                   "the old one. What is wrong?",
                   ["Nothing, that is the way",
                    "Two processes on one file — never",
                    "The new container cannot see the graphs while the old one runs",
                    "Every graph has to be exported first"], 1)),
            sc(ru=("Нужна резервная копия, а останавливать сервер нельзя. Как?",
                   ["cp loretile.sqlite3 в другую папку",
                    "Экспортировать log.edn каждого графа — другого пути нет",
                    "Онлайн-копия SQLite: sqlite3 … \".backup …\"",
                    "Второй контейнер на том же томе в режиме чтения"], 2),
               de=("Sie brauchen eine Sicherung, dürfen den Server aber nicht anhalten. Wie?",
                   ["cp loretile.sqlite3 in einen anderen Ordner",
                    "log.edn jedes Graphen exportieren — anders geht es nicht",
                    "Die Online-Sicherung von SQLite: sqlite3 … \".backup …\"",
                    "Ein zweiter Container auf demselben Volume, nur lesend"], 2),
               en=("You need a backup and may not stop the server. How?",
                   ["cp loretile.sqlite3 to another folder",
                    "Export every graph's log.edn — there is no other way",
                    "SQLite's online backup: sqlite3 … \".backup …\"",
                    "A second container on the same volume, read-only"], 2)),
            sc(ru=("Контейнеру дано 8 ГБ, но большие графы всё время пересчитывают кэши. Что поменять первым?",
                   ["SERVER_MAX_REQUEST_MB=256",
                    "APP_DEMOS=false",
                    "Подключить к контейнеру больший том для файла SQLite",
                    "JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70"], 3),
               de=("Der Container hat 8 GB, aber große Graphen bauen ständig ihre Caches neu. Was ändern Sie zuerst?",
                   ["SERVER_MAX_REQUEST_MB=256",
                    "APP_DEMOS=false",
                    "Ein größeres Volume für die SQLite-Datei einbinden",
                    "JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70"], 3),
               en=("The container has 8 GB, yet big graphs keep rebuilding their caches. What do you change first?",
                   ["SERVER_MAX_REQUEST_MB=256",
                    "APP_DEMOS=false",
                    "Mount a bigger volume for the SQLite database file",
                    "JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70"], 3)),
        ],
    ),
    # ------------------------------------------------------------------ 10
    dict(
        id="use-tokens",
        kind=":procedure",
        requires=["use-config"],
        source="src-install",
        title={"ru": "Токены API и MCP", "de": "API- und MCP-Tokens", "en": "API and MCP tokens"},
        definition={
            "ru": "Токены закрывают двери для других систем: API (/api/patch, /api/changes, /api/schema, /api/validate), "
                  "MCP (/api/mcp) и приём changesets. Пока токен не задан, API и MCP открыты.",
            "de": "Tokens schließen die Türen für andere Systeme: die API (/api/patch, /api/changes, /api/schema, "
                  "/api/validate), MCP (/api/mcp) und die Annahme von Changesets. Ohne Token sind API und MCP offen.",
            "en": "Tokens close the doors other systems use: the API (/api/patch, /api/changes, /api/schema, "
                  "/api/validate), MCP (/api/mcp) and changeset posting. Until a token is set, the API and MCP are open.",
        },
        explain={
            "ru": "Какие двери есть и как их закрыть."
                  "\n\n"
                  "1. API: [:api :token] (API_TOKEN) — один общий токен, записи подписаны «api». [:api :clients] "
                  "(API_CLIENTS) — токен на каждую систему, её записи подписаны её именем; убрали строку — токен отозван "
                  "(файл перечитывается каждые 10 секунд).\n"
                  "2. MCP: [:mcp :token] (MCP_TOKEN) и [:mcp :clients] — так же, записи подписаны «mcp» или именем "
                  "агента. [:mcp :writes] (MCP_WRITES, по умолчанию false): только с true агенту доступны change и "
                  "create-graph.\n"
                  "3. Changesets: [:changesets :token] (CHANGESETS_TOKEN). Здесь наоборот: без токена приём выключен.\n"
                  "4. Отправляйте токен заголовком Authorization: Bearer <token>. Нет токена или он неверный — 401."
                  "\n\n" + TOKENS + "\n\n"
                  "==Пока для API или MCP не задан ни один токен, они открыты всем, кто достучался до сервера.== Задали "
                  "токен — он обязателен. [:api :open] / [:mcp :open] решают явно: false — токен всегда (без "
                  "настроенного токена двери нет вовсе), true — открыто даже при токенах."
                  "\n\n"
                  "Осторожно: токены не закрывают само приложение. Маршруты браузера (/api/graph/…) токена не "
                  "спрашивают — их защищает ваш прокси.",
            "de": "Welche Türen es gibt und wie man sie schließt."
                  "\n\n"
                  "1. API: [:api :token] (API_TOKEN) — ein gemeinsames Token, Schreibvorgänge tragen «api». "
                  "[:api :clients] (API_CLIENTS) — ein Token je System, seine Schreibvorgänge tragen seinen Namen; Zeile "
                  "entfernt — Token widerrufen (die Datei wird alle 10 Sekunden neu gelesen).\n"
                  "2. MCP: [:mcp :token] (MCP_TOKEN) und [:mcp :clients] — ebenso, Schreibvorgänge tragen «mcp» oder den "
                  "Namen des Agenten. [:mcp :writes] (MCP_WRITES, voreingestellt false): nur mit true bekommt ein Agent "
                  "change und create-graph.\n"
                  "3. Changesets: [:changesets :token] (CHANGESETS_TOKEN). Hier umgekehrt: ohne Token ist die Annahme "
                  "aus.\n"
                  "4. Senden Sie das Token im Kopf Authorization: Bearer <token>. Fehlt es oder ist es falsch — 401."
                  "\n\n" + TOKENS + "\n\n"
                  "==Solange für API oder MCP kein Token gesetzt ist, sind sie für jeden offen, der den Server "
                  "erreicht.== Ist eines gesetzt, ist es Pflicht. [:api :open] / [:mcp :open] entscheiden ausdrücklich: "
                  "false — immer ein Token (ohne konfiguriertes Token gibt es die Tür gar nicht), true — offen auch mit "
                  "Tokens."
                  "\n\n"
                  "Achtung: Tokens schützen nicht die App selbst. Die Routen des Browsers (/api/graph/…) fragen nach "
                  "keinem Token — die schützt Ihr Proxy.",
            "en": "Which doors there are, and how to close them."
                  "\n\n"
                  "1. The API: [:api :token] (API_TOKEN) — one shared token, writes recorded as “api”. [:api :clients] "
                  "(API_CLIENTS) — one token per system, its writes recorded under its name; remove the entry and the "
                  "token is revoked (the file is re-read every 10 seconds).\n"
                  "2. MCP: [:mcp :token] (MCP_TOKEN) and [:mcp :clients] — likewise, writes recorded as “mcp” or the "
                  "agent's name. [:mcp :writes] (MCP_WRITES, false by default): only with true does an agent get "
                  "change and create-graph.\n"
                  "3. Changesets: [:changesets :token] (CHANGESETS_TOKEN). The other way round here: without a token, "
                  "posting is off.\n"
                  "4. Send the token in the header Authorization: Bearer <token>. Missing or wrong — 401."
                  "\n\n" + TOKENS + "\n\n"
                  "==Until a token is set for the API or MCP, they are open to anyone who reaches the server.== Set "
                  "one and it is required. [:api :open] / [:mcp :open] decide it explicitly: false — a token always "
                  "(with none configured the door is absent), true — open even with tokens."
                  "\n\n"
                  "Pitfall: tokens do not guard the app itself. The browser's routes (/api/graph/…) ask for no token "
                  "— your proxy guards those.",
        },
        example={
            "ru": "Две системы и один агент пишут в «Платформу — продакшен».\n"
                  "1. В config.edn :api {:token \"tok-shared\" :clients {\"catalog-sync\" \"tok-catalog\"}} — каталог сервисов шлёт патчи с "
                  "Bearer tok-catalog; в истории узлов автор — catalog-sync.\n"
                  "2. Скрипт без заголовка теперь получает 401: токен настроен, дверь закрыта.\n"
                  "3. :mcp {:token \"tok-agents\" :writes true} — агент видит change. Его запись подписана «mcp».\n"
                  "4. Каталог списали: строку catalog-sync удалили. Через 10 секунд его запросы получают 401.",
            "de": "Zwei Systeme und ein Agent schreiben in «Plattform — Produktion».\n"
                  "1. In config.edn :api {:token \"tok-shared\" :clients {\"catalog-sync\" \"tok-catalog\"}} — der Dienstkatalog schickt "
                  "Patches mit Bearer tok-catalog; in der Historie der Knoten steht catalog-sync als Autor.\n"
                  "2. Ein Skript ohne Kopf bekommt jetzt 401: ein Token ist konfiguriert, die Tür ist zu.\n"
                  "3. :mcp {:token \"tok-agents\" :writes true} — der Agent sieht change. Sein Schreiben trägt «mcp».\n"
                  "4. Der Katalog wird abgeschaltet: die Zeile catalog-sync ist gelöscht. Nach 10 Sekunden bekommen "
                  "seine Anfragen 401.",
            "en": "Two systems and an agent write to “Platform — production”.\n"
                  "1. In config.edn, :api {:token \"tok-shared\" :clients {\"catalog-sync\" \"tok-catalog\"}} — the service catalog sends "
                  "patches with Bearer tok-catalog; nodes' history names catalog-sync as the author.\n"
                  "2. A script without the header now gets 401: a token is configured, the door is closed.\n"
                  "3. :mcp {:token \"tok-agents\" :writes true} — the agent sees change. Its write is recorded as “mcp”.\n"
                  "4. The catalog is retired: the catalog-sync entry is removed. Ten seconds later its requests get 401.",
        },
        items=[
            sc(ru=("Свежий сервер, токены не настроены. Скрипт шлёт POST /api/patch без заголовка Authorization. Что будет?",
                   ["401: без токена писать нельзя",
                    "404: API выключен, пока нет токена",
                    "Пройдёт проверку и запишется как «api»",
                    "Патч запишется как предложение для автора"], 2),
               de=("Ein frischer Server, keine Tokens konfiguriert. Ein Skript schickt POST /api/patch ohne "
                   "Authorization-Kopf. Was passiert?",
                   ["401: ohne Token wird nicht geschrieben",
                    "404: die API ist aus, solange kein Token gesetzt ist",
                    "Geprüft und als «api» geschrieben",
                    "Der Patch wird als Vorschlag für die Autorin abgelegt"], 2),
               en=("A fresh server, no tokens configured. A script sends POST /api/patch with no Authorization header. "
                   "What happens?",
                   ["401: no writing without a token",
                    "404: the API is off until a token is set",
                    "Checked, then written as “api”",
                    "The patch is stored as a proposal for an author"], 2)),
            sc(ru=("Агент подключён к /api/mcp с токеном, читает графы, но инструмента change в его списке нет. Почему?",
                   ["Токен агента только на чтение",
                    "[:mcp :writes] не включён",
                    "change есть только в stdio-сервере",
                    "Сначала нужно вызвать create-graph"], 1),
               de=("Ein Agent ist mit Token an /api/mcp angebunden und liest Graphen, aber change fehlt in seiner Liste. "
                   "Warum?",
                   ["Das Token des Agenten ist nur lesend",
                    "[:mcp :writes] ist nicht eingeschaltet",
                    "change gibt es nur im stdio-Server",
                    "Erst muss create-graph aufgerufen werden"], 1),
               en=("An agent is connected to /api/mcp with a token and reads graphs, but change is not in its tool list. Why?",
                   ["The agent's token is read-only",
                    "[:mcp :writes] is not turned on",
                    "change exists only in the stdio server",
                    "create-graph has to be called first"], 1)),
            sc(ru=("Вы задали API_TOKEN. Кто теперь может без токена менять графы через приложение в браузере?",
                   ["Никто: токен закрыл весь сервер",
                    "Только автор с именем в Настройках",
                    "Только тот, у кого есть MCP-токен",
                    "Любой, кто достучался до сервера"], 3),
               de=("Sie haben API_TOKEN gesetzt. Wer kann jetzt ohne Token Graphen in der App im Browser ändern?",
                   ["Niemand: das Token schließt den ganzen Server",
                    "Nur eine Autorin mit Namen in den Einstellungen",
                    "Nur wer ein MCP-Token hat",
                    "Jeder, der den Server erreicht"], 3),
               en=("You set API_TOKEN. Who can now change graphs through the app in the browser without a token?",
                   ["Nobody: the token closes the whole server",
                    "Only an author with a name in Settings",
                    "Only someone with an MCP token",
                    "Anyone who reaches the server"], 3)),
        ],
    ),
    # ------------------------------------------------------------------ 11
    dict(
        id="use-connect-patch",
        kind=":procedure",
        requires=["use-tokens"],
        source="src-install",
        title={"ru": "Подключить систему: патч и лента",
               "de": "Ein System anbinden: Patch und Feed",
               "en": "Connecting a system: patch and feed"},
        definition={
            "ru": "Другая система пишет в граф обычным JSON через POST /api/patch и читает изменения обратно через "
                  "POST /api/changes. Граф всегда называется в теле запроса, не в адресе.",
            "de": "Ein anderes System schreibt mit einfachem JSON über POST /api/patch in den Graphen und liest "
                  "Änderungen über POST /api/changes zurück. Der Graph steht immer im Body, nie in der Adresse.",
            "en": "Another system writes to a graph in plain JSON through POST /api/patch and reads changes back "
                  "through POST /api/changes. The graph is always named in the body, never in the URL.",
        },
        explain={
            "ru": "Готовые к копированию шаги: новый граф по модели, повтор, чтение ленты."
                  "\n\n"
                  "1. Создайте граф по модели и сразу положите узлы и рёбра — одним патчем:\n\n" + PATCH + "\n\n"
                  "create.ontology — URN графа-модели: новый граф берёт копию её типов. У «Сервиса» (Service) identity — slug, "
                  "поэтому узел без id получает id Service:edge-gateway, а конец ребра можно назвать "
                  "{\"type\", \"key\"}. id патча обязателен — это id вашего запроса. Патч к графу, которого нет, без "
                  "create — 404 «send \"create\" to start it».\n"
                  "2. Таймаут? Пошлите то же тело ещё раз: ответ {\"stored\": false} — ничего не записано дважды. Тот же "
                  "id с другим содержимым — 409 id-reused.\n"
                  "3. Читайте ленту — свои и чужие изменения в форме патча:\n\n" + CHANGES + "\n\n"
                  "Сохраните head и в следующий раз спрашивайте since: head. При \"more\": true спросите ещё раз с "
                  "новым head."
                  "\n\n"
                  "==Патч — одно изменение: записан целиком или отвергнут целиком== (422 с причиной, например "
                  "property-misfit)."
                  "\n\n"
                  "Осторожно: id — на запрос, а не на узел. Завтрашняя синхронизация с тем же «staging-0001» получит "
                  "409 id-reused. Подробнее — в части «Графы», темы «Запись извне: /api/patch» и «Лента изменений: "
                  "/api/changes».",
            "de": "Schritte zum Kopieren: ein neuer Graph nach einem Modell, eine Wiederholung, das Lesen des Feeds."
                  "\n\n"
                  "1. Legen Sie den Graphen nach dem Modell an und schreiben Sie gleich Knoten und Kanten — in einem "
                  "Patch:\n\n" + PATCH + "\n\n"
                  "create.ontology ist die URN eines Modell-Graphen: der neue Graph nimmt eine Kopie seiner Typen. "
                  "«Dienst» (Service) hat identity slug, deshalb bekommt ein Knoten ohne id die id Service:edge-gateway, und ein "
                  "Kantenende lässt sich als {\"type\", \"key\"} nennen. Die id des Patches ist Pflicht — die id Ihrer "
                  "Anfrage. Ein Patch an einen Graphen, den es nicht gibt, ohne create — 404 „send \"create\" to start "
                  "it“.\n"
                  "2. Timeout? Schicken Sie denselben Body noch einmal: Antwort {\"stored\": false} — nichts wird doppelt "
                  "geschrieben. Dieselbe id mit anderem Inhalt — 409 id-reused.\n"
                  "3. Lesen Sie den Feed — eigene und fremde Änderungen in der Form des Patches:\n\n" + CHANGES + "\n\n"
                  "Speichern Sie head und fragen Sie beim nächsten Mal mit since: head. Bei \"more\": true fragen Sie "
                  "mit dem neuen head noch einmal."
                  "\n\n"
                  "==Ein Patch ist eine Änderung: ganz geschrieben oder ganz abgelehnt== (422 mit dem Grund, etwa "
                  "property-misfit)."
                  "\n\n"
                  "Achtung: Die id gilt je Anfrage, nicht je Knoten. Die Synchronisation von morgen mit demselben "
                  "„staging-0001“ bekommt 409 id-reused. Mehr im Teil «Graphen», Themen «Schreiben von außen: "
                  "/api/patch» und «Der Änderungs-Feed: /api/changes».",
            "en": "Copy-paste steps: a new graph on a model, a resend, reading the feed."
                  "\n\n"
                  "1. Create the graph on the model and put nodes and edges in at once — one patch:\n\n" + PATCH +
                  "\n\n"
                  "create.ontology is a model graph's URN: the new graph takes a copy of its types. Service has "
                  "identity slug, so a node with no id gets the id Service:edge-gateway, and an edge end can be named "
                  "{\"type\", \"key\"}. The patch's id is required — your request's own id. A patch to a graph that "
                  "does not exist, without create, gets 404 “send \"create\" to start it”.\n"
                  "2. A timeout? Send the same body again: the answer is {\"stored\": false} — nothing is written "
                  "twice. The same id with other content is 409 id-reused.\n"
                  "3. Read the feed — your changes and everyone else's, in the patch's shape:\n\n" + CHANGES + "\n\n"
                  "Keep head, and next time ask with since: head. With \"more\": true, ask again from the new head."
                  "\n\n"
                  "==A patch is one change: stored whole or refused whole== (422 with the reason, such as "
                  "property-misfit)."
                  "\n\n"
                  "Pitfall: the id is per request, not per node. Tomorrow's sync with the same “staging-0001” gets 409 "
                  "id-reused. More in the part “Graphs”, topics “Writing from outside: /api/patch” and “The change "
                  "feed: /api/changes”.",
        },
        example={
            "ru": "Каталог сервисов заводит граф стенда и держит его в синхроне.\n"
                  "1. Патч выше → {\"stored\": true, \"head\": 1, …}. В «Графах» появился «Platform — staging».\n"
                  "2. Ответ потерялся, очередь доставила сообщение снова → {\"stored\": false}.\n"
                  "3. Следующий патч, id staging-0002: у edge-gateway \"replicas\": 500 → 422 property-misfit: replicas "
                  "не больше 200. В граф не записано ничего, ни одно поле этого патча.\n"
                  "4. Исправили на 6, id staging-0003 → stored true.\n"
                  "5. Портал читает /api/changes с since: 1 и получает edge-gateway один раз, уже с replicas 6.",
            "de": "Der Dienstkatalog legt den Graphen der Testumgebung an und hält ihn synchron.\n"
                  "1. Der Patch oben → {\"stored\": true, \"head\": 1, …}. Unter «Graphen» steht «Platform — staging».\n"
                  "2. Die Antwort ging verloren, die Queue stellt die Nachricht noch einmal zu → {\"stored\": false}.\n"
                  "3. Der nächste Patch, id staging-0002: edge-gateway mit \"replicas\": 500 → 422 property-misfit: "
                  "replicas höchstens 200. Nichts wird geschrieben, kein Feld dieses Patches.\n"
                  "4. Auf 6 korrigiert, id staging-0003 → stored true.\n"
                  "5. Ein Portal liest /api/changes mit since: 1 und bekommt edge-gateway einmal, schon mit replicas 6.",
            "en": "The service catalog makes the staging graph and keeps it in sync.\n"
                  "1. The patch above → {\"stored\": true, \"head\": 1, …}. “Platform — staging” is on the Graphs page.\n"
                  "2. The answer is lost; the queue delivers the message again → {\"stored\": false}.\n"
                  "3. The next patch, id staging-0002: edge-gateway with \"replicas\": 500 → 422 property-misfit: "
                  "replicas is at most 200. Nothing is written, no field of that patch.\n"
                  "4. Fixed to 6, id staging-0003 → stored true.\n"
                  "5. A portal reads /api/changes with since: 1 and gets edge-gateway once, with replicas 6.",
        },
        items=[
            sc(ru=("Вы шлёте патч в urn:acme:platform:qa, которого на сервере нет, и не указываете create. Ответ?",
                   ["Граф создастся пустым, по встроенной модели",
                    "404: графа нет — нужно прислать create",
                    "Патч уйдёт в changesets этого URN",
                    "Граф создастся по модели, указанной в узлах"], 1),
               de=("Sie schicken einen Patch an urn:acme:platform:qa, den es auf dem Server nicht gibt, ohne create. "
                   "Die Antwort?",
                   ["Der Graph wird leer mit dem eingebauten Modell angelegt",
                    "404: den Graphen gibt es nicht — create mitschicken",
                    "Der Patch landet bei den Changesets dieser URN",
                    "Der Graph wird nach dem Modell aus den Knoten angelegt"], 1),
               en=("You send a patch to urn:acme:platform:qa, which the server does not hold, without create. The answer?",
                   ["The graph is made empty, on the built-in model",
                    "404: no such graph — send create",
                    "The patch goes to that URN's changesets",
                    "The graph is made on the model the nodes name"], 1)),
            sc(ru=("Патч из трёх узлов; у одного tier: \"gold\", которого нет в перечислении. Что запишется?",
                   ["Два верных узла, третий отвергнут",
                    "Все три, tier у третьего — пустой",
                    "Ничего: 422 на весь патч",
                    "Все три, с пометкой «нарушение»"], 2),
               de=("Ein Patch mit drei Knoten; einer hat tier: \"gold\", das nicht in der Aufzählung steht. Was wird "
                   "geschrieben?",
                   ["Die zwei richtigen Knoten, der dritte abgelehnt",
                    "Alle drei, tier des dritten leer",
                    "Nichts: 422, der Patch wird ganz abgelehnt",
                    "Alle drei, mit der Markierung „Verstoß“"], 2),
               en=("A patch of three nodes; one has tier: \"gold\", which is not in the enum. What is written?",
                   ["The two valid nodes; the third is refused",
                    "All three, the third with an empty tier",
                    "Nothing: 422, the patch is refused whole",
                    "All three, marked as a violation"], 2)),
            sc(ru=("Лента ответила \"head\": 870, \"more\": true. Что делать дальше?",
                   ["Спросить ещё раз с since: 870",
                    "Подождать: more значит, что сервер занят",
                    "Повторить тот же запрос с прежним since",
                    "Увеличить limit до 100000"], 0),
               de=("Der Feed antwortet \"head\": 870, \"more\": true. Wie geht es weiter?",
                   ["Noch einmal mit since: 870 fragen",
                    "Warten: more heißt, der Server ist beschäftigt",
                    "Dieselbe Anfrage mit dem alten since wiederholen",
                    "limit auf 100000 setzen"], 0),
               en=("The feed answered \"head\": 870, \"more\": true. What next?",
                   ["Ask again with since: 870",
                    "Wait: more means the server is busy",
                    "Repeat the same request with the old since",
                    "Raise limit to 100000"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 12
    dict(
        id="use-connect-validate",
        kind=":procedure",
        requires=["use-connect-patch"],
        source="src-install",
        title={"ru": "Проверить до записи и подключить агента",
               "de": "Vor dem Schreiben prüfen und einen Agenten anbinden",
               "en": "Checking before writing, and connecting an agent"},
        definition={
            "ru": "Данные можно проверить до записи: на сервере (POST /api/validate) или у себя по JSON Schema модели "
                  "(POST /api/schema). Агенты читают графы по MCP: /api/mcp на сервере или stdio-сервер над файлом.",
            "de": "Daten lassen sich vor dem Schreiben prüfen: auf dem Server (POST /api/validate) oder bei Ihnen mit dem "
                  "JSON Schema des Modells (POST /api/schema). Agenten lesen Graphen über MCP: /api/mcp auf dem Server "
                  "oder den stdio-Server über einer Datei.",
            "en": "Data can be checked before it is written: on the server (POST /api/validate) or locally against the "
                  "model's JSON Schema (POST /api/schema). Agents read graphs over MCP: /api/mcp on the server, or "
                  "the stdio server over a file.",
        },
        explain={
            "ru": "Как поймать ошибку до записи и как дать графы агенту."
                  "\n\n"
                  "1. Спросите сервер. /api/validate прогоняет ту же проверку, что и запись, ничего не сохраняет и "
                  "называет каждую проблему каждого элемента. Формы: {graph | ontology} плюс {nodes, edges}, "
                  "{type, object} или {type, objects}.\n\n" + VALIDATE + "\n\n"
                  "2. Проверяйте у себя. /api/schema отдаёт модель одним JSON Schema (draft 2020-12) — его "
                  "компилирует любой стандартный валидатор; в JavaScript это ajv 8 (Ajv2020, strict: false).\n\n" +
                  SCHEMA_PY + "\n\n"
                  "Схема меняется только с моделью: храните x-version и шлите {\"graph\": …, \"version\": …} — "
                  "ответ {\"unchanged\": true}, пока она актуальна.\n"
                  "3. Подключите агента к /api/mcp (первая строка ниже). Пусть начинает с list-graphs и "
                  "describe-ontology; validate-json и get-schema — те же проверки. Без отдельного графа на сервере: "
                  "make mcp и stdio-сервер над скачанной копией графа («Скачать копию (можно загрузить обратно)» за «⋯» в строке графа) — только чтение.\n\n" +
                  MCP_ADD + "\n\n"
                  "==Что отвергает схема, отвергнет и сервер==; прошедшее схему ещё может упереться в то, что видит "
                  "только /api/validate: существует ли узел, занят ли ключ, число связей, циклы."
                  "\n\n"
                  "Совет: называйте концы рёбер {\"type\", \"key\"} — тогда схема проверит у вас и домен с диапазоном; "
                  "у конца, заданного id, тип ей не виден. Подробнее — в части «Модели», темы «Проверка JSON: POST "
                  "/api/validate» и «Модель как JSON Schema».",
            "de": "Wie Sie einen Fehler vor dem Schreiben fangen und einem Agenten die Graphen geben."
                  "\n\n"
                  "1. Fragen Sie den Server. /api/validate führt dieselbe Prüfung wie ein Schreibvorgang aus, speichert "
                  "nichts und nennt jedes Problem jedes Elements. Formen: {graph | ontology} plus {nodes, edges}, "
                  "{type, object} oder {type, objects}.\n\n" + VALIDATE + "\n\n"
                  "2. Prüfen Sie bei sich. /api/schema liefert das Modell als ein JSON Schema (draft 2020-12), das "
                  "jeder Standard-Validator kompiliert; in JavaScript ajv 8 (Ajv2020, strict: false).\n\n" + SCHEMA_PY +
                  "\n\n"
                  "Das Schema ändert sich nur mit dem Modell: behalten Sie x-version und schicken Sie {\"graph\": …, "
                  "\"version\": …} — Antwort {\"unchanged\": true}, solange es aktuell ist.\n"
                  "3. Binden Sie einen Agenten an /api/mcp an (erste Zeile unten). Er beginnt am besten mit list-graphs "
                  "und describe-ontology; validate-json und get-schema sind dieselben Prüfungen. Ohne Graph auf einem "
                  "Server: make mcp und der stdio-Server über einer heruntergeladenen Kopie des Graphen («Kopie herunterladen (lässt sich wieder laden)» hinter «⋯» "
                  "in seiner Zeile) — nur lesend.\n\n" + MCP_ADD + "\n\n"
                  "==Was das Schema ablehnt, lehnt auch der Server ab==; was es durchlässt, kann noch an dem scheitern, "
                  "was nur /api/validate sieht: ob ein Knoten existiert, ob ein Schlüssel vergeben ist, Anzahl der "
                  "Verknüpfungen, Zyklen."
                  "\n\n"
                  "Tipp: Nennen Sie Kantenenden {\"type\", \"key\"} — dann prüft das Schema bei Ihnen auch Domain und "
                  "Range; bei einem Ende als id sieht es den Typ nicht. Mehr im Teil «Modelle», Themen «JSON prüfen: "
                  "POST /api/validate» und «Das Modell als JSON Schema».",
            "en": "How to catch a mistake before it is written, and how to give an agent the graphs."
                  "\n\n"
                  "1. Ask the server. /api/validate runs the same check as a write, stores nothing and names every "
                  "problem of every item. Shapes: {graph | ontology} plus {nodes, edges}, {type, object} or "
                  "{type, objects}.\n\n" + VALIDATE + "\n\n"
                  "2. Check locally. /api/schema answers the model as one JSON Schema (draft 2020-12) that any "
                  "standard validator compiles; in JavaScript, ajv 8 (Ajv2020, strict: false).\n\n" + SCHEMA_PY + "\n\n"
                  "The schema changes only with the model: keep x-version and send {\"graph\": …, \"version\": …} "
                  "— the answer is {\"unchanged\": true} while it is current.\n"
                  "3. Connect an agent to /api/mcp (the first line below). Have it start with list-graphs and "
                  "describe-ontology; validate-json and get-schema are the same checks. With no graph on a server: "
                  "make mcp and the stdio server over a downloaded copy of the graph (“Download a copy (can be loaded back)” behind “⋯” in its row) — read "
                  "only.\n\n" + MCP_ADD + "\n\n"
                  "==Whatever the schema refuses, the server refuses too==; what it lets by may still meet what only "
                  "/api/validate sees: whether a node exists, whether a key is taken, link counts, cycles."
                  "\n\n"
                  "Tip: name edge ends {\"type\", \"key\"} — then the schema checks domain and range locally too; for "
                  "an end given by id it cannot see the type. More in the part “Models”, topics “Checking JSON: "
                  "POST /api/validate” and “The model as JSON Schema”.",
        },
        example={
            "ru": "Перед ночной синхронизацией каталог сервисов проверяет пачку.\n"
                  "1. Утром один раз: /api/schema для urn:acme:platform:prod, x-version сохранён.\n"
                  "2. Каждую ночь: {\"graph\": …, \"version\": …} → {\"unchanged\": true}, схема та же.\n"
                  "3. Локальная проверка ловит \"tier\": \"gold\" и ребро owned-by, конец to которого назван "
                  "{\"type\": \"Service\", \"key\": \"edge-gateway\"} — а «принадлежит» (owned-by) ведёт к «Команде». Исправили, не тратя ни одного "
                  "запроса на запись.\n"
                  "4. /api/validate на остатке: узел со своим id и slug search-indexer, а этот slug уже у другого узла — identity-taken. Схема "
                  "этого видеть не могла.\n"
                  "5. Патч уходит чистым и записывается с первого раза.",
            "de": "Vor dem nächtlichen Abgleich prüft der Dienstkatalog einen Stapel.\n"
                  "1. Einmal am Morgen: /api/schema für urn:acme:platform:prod, x-version gespeichert.\n"
                  "2. Jede Nacht: {\"graph\": …, \"version\": …} → {\"unchanged\": true}, das Schema ist dasselbe.\n"
                  "3. Die lokale Prüfung fängt \"tier\": \"gold\" und eine Kante owned-by, deren Ende to als "
                  "{\"type\": \"Service\", \"key\": \"edge-gateway\"} genannt ist — doch «gehört zu» (owned-by) führt zu einem Team. Korrigiert, "
                  "ohne einen einzigen Schreibversuch.\n"
                  "4. /api/validate auf den Rest: ein Knoten mit eigener id und slug search-indexer, doch diesen slug hat "
                  "schon ein anderer Knoten — identity-taken. Das konnte das Schema nicht sehen.\n"
                  "5. Der Patch geht sauber raus und wird beim ersten Mal geschrieben.",
            "en": "Before the nightly sync the service catalog checks a batch.\n"
                  "1. Once, in the morning: /api/schema for urn:acme:platform:prod, x-version kept.\n"
                  "2. Every night: {\"graph\": …, \"version\": …} → {\"unchanged\": true}, the same schema.\n"
                  "3. The local check catches \"tier\": \"gold\" and an owned-by edge whose to end is "
                  "named {\"type\": \"Service\", \"key\": \"edge-gateway\"} — owned-by leads to a Team. Fixed without a single write "
                  "attempt.\n"
                  "4. /api/validate on the rest: a node with its own id and slug search-indexer, a slug another node already "
                  "holds — identity-taken. "
                  "The schema could not see that.\n"
                  "5. The patch goes out clean and is stored the first time.",
        },
        items=[
            sc(ru=("Пачка прошла локальную проверку по JSON Schema. Значит ли это, что патч запишется?",
                   ["Да: схема и сервер проверяют одно и то же",
                    "Нет: часть правил видит только сервер",
                    "Да, если x-version совпал",
                    "Нет: схема проверяет только узлы, не рёбра"], 1),
               de=("Ein Stapel hat die lokale Prüfung mit dem JSON Schema bestanden. Heißt das, der Patch wird geschrieben?",
                   ["Ja: Schema und Server prüfen dasselbe",
                    "Nein: manche Regeln sieht nur der Server",
                    "Ja, wenn x-version passt",
                    "Nein: das Schema prüft nur Knoten, keine Kanten"], 1),
               en=("A batch passed the local check against the JSON Schema. Does that mean the patch will be stored?",
                   ["Yes: the schema and the server check the same things",
                    "No: some rules only the server sees",
                    "Yes, if x-version matched",
                    "No: the schema checks nodes only, not edges"], 1)),
            sc(ru=("Вы отправили в /api/validate объект с тремя ошибками. Что придёт в ответ?",
                   ["Первая ошибка, остальные — после исправления",
                    "Три проблемы, и объект записан как черновик",
                    "Только {\"ok\": false}",
                    "Все три проблемы; ничего не записано"], 3),
               de=("Sie schicken an /api/validate ein Objekt mit drei Fehlern. Was kommt zurück?",
                   ["Der erste Fehler, die anderen nach der Korrektur",
                    "Drei Probleme, und das Objekt ist als Entwurf gespeichert",
                    "Nur {\"ok\": false}",
                    "Alle drei Probleme; nichts gespeichert"], 3),
               en=("You send /api/validate an object with three mistakes. What comes back?",
                   ["The first mistake; the others after you fix it",
                    "Three problems, and the object stored as a draft",
                    "Only {\"ok\": false}",
                    "All three problems; nothing stored"], 3)),
            sc(ru=("Вы хотите дать агенту читать граф, но сервера с ним нет — есть только экспортированный log.edn. Что "
                   "сделать?",
                   ["Отправить файл агенту в чат как текст",
                    "Включить [:mcp :writes] и залить файл через change",
                    "make mcp и stdio-сервер над файлом",
                    "Положить файл рядом с config.edn"], 2),
               de=("Ein Agent soll einen Graphen lesen, aber es gibt keinen Server damit — nur ein exportiertes log.edn. "
                   "Was tun Sie?",
                   ["Die Datei dem Agenten als Text in den Chat geben",
                    "[:mcp :writes] einschalten und die Datei per change hochladen",
                    "make mcp und der stdio-Server über der Datei",
                    "Die Datei neben config.edn legen"], 2),
               en=("You want an agent to read a graph, but no server holds it — only an exported log.edn. What do you do?",
                   ["Paste the file into the agent's chat as text",
                    "Turn on [:mcp :writes] and upload the file through change",
                    "make mcp and the stdio server over the file",
                    "Put the file next to config.edn"], 2)),
        ],
    ),
]
