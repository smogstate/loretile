"""Course «Running and connecting Loretile», part 2 «Connecting systems»:
tokens, the patch and changes API, validation and schema, changesets, MCP for
agents, Turtle and RDF — in reading order: each hands-on first step (use-*)
before the topic with its rules. Content for build_courses.py; ru, de, en
written natively."""
from build_courses import sc

def P(*paras):
    """An explanation's paragraphs, one blank line apart."""
    return "\n\n".join(paras)


p = P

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
    -H 'content-type: text/markdown' --data-binary @PLAT-311.md
  → 201 {{:id "PLAT-311", :graph "urn:acme:platform:prod", :title "{CS_TITLE[loc]}"}}"""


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
               "relation": "core/owned-by", "to": "team-platform"}]}'
  → {"stored": true, "head": 1, ...}"""

CHANGES = """  curl -X POST https://your-host/api/changes \\
    -H 'Authorization: Bearer <token>' -H 'content-type: application/json' \\
    -d '{"graph": "urn:acme:platform:staging", "since": 0}'
  → {"graph": "urn:acme:platform:staging", "since": 0, "head": 1, "more": false, "lastId": "staging-0001",
     "nodes": [{"id": "Service:edge-gateway", "type": "Service", ...}, ...],
     "edges": [{"from": "Service:edge-gateway", "relation": "core/owned-by", "to": "team-platform", ...}],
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
    --header "Authorization: Bearer <token>\""""


TOPICS = [
    dict(
        id="use-tokens",
        kind=":procedure",
        requires=["use-config"],
        source="src-install",
        title={"ru": "Токены: API, MCP и changesets",
               "de": "Tokens: API, MCP und Changesets",
               "en": "Tokens: the API, MCP and changesets"},
        definition={
            "ru": "У других систем три двери: API (/api/patch, /api/changes, /api/schema, /api/validate), MCP "
                  "(/api/mcp) и приём changesets (/api/changesets). Каждая открыта, пока для неё не задан токен; "
                  "задали — без него не пустят.",
            "de": "Andere Systeme haben drei Türen: die API (/api/patch, /api/changes, /api/schema, /api/validate), "
                  "MCP (/api/mcp) und die Annahme von Changesets (/api/changesets). Jede ist offen, bis für sie ein "
                  "Token gesetzt ist; danach geht es nur noch mit ihm.",
            "en": "Other systems have three doors: the API (/api/patch, /api/changes, /api/schema, /api/validate), "
                  "MCP (/api/mcp) and changeset posting (/api/changesets). Each is open until a token is set for it; "
                  "from then on the token is required.",
        },
        explain={
            "ru": "Какие двери есть и как их закрыть."
                  "\n\n"
                  "1. API: [:api :token] (API_TOKEN) — один общий токен, записи подписаны «api». [:api :clients] "
                  "(API_CLIENTS) — токен на каждую систему, её записи подписаны её именем; убрали строку — токен "
                  "отозван (файл настроек перечитывается каждые 10 секунд). В переменной окружения карта пишется как "
                  "EDN: API_CLIENTS='{\"catalog-sync\" \"tok-catalog\"}'.\n"
                  "2. MCP: [:mcp :token] (MCP_TOKEN) и [:mcp :clients] (MCP_CLIENTS) — так же, записи подписаны «mcp» "
                  "или именем агента. [:mcp :writes] (MCP_WRITES, по умолчанию false): только с true агенту доступны "
                  "change и create-graph.\n"
                  "3. Changesets: [:changesets :token] (CHANGESETS_TOKEN) — правило то же: открыто, пока токен не "
                  "задан.\n"
                  "4. Токен отправляют заголовком Authorization: Bearer <token>. Когда токен настроен, запрос без него "
                  "или с неверным получает 401."
                  "\n\n" + TOKENS + "\n\n"
                  "==Пока для двери не задан ни один токен, она открыта всем, кто достучался до сервера.== Задали "
                  "токен — он обязателен. [:api :open] (API_OPEN), [:mcp :open] (MCP_OPEN) и [:changesets :open] "
                  "(CHANGESETS_OPEN) решают явно: false — токен всегда (без настроенного токена двери нет вовсе, "
                  "404), true — открыто даже при токенах (а клиент со своим токеном всё равно подписан своим именем)."
                  "\n\n"
                  "Осторожно: открытая дверь значит, что любой, кто достучался до сервера, может писать в любой граф и "
                  "заменить его, — оставляйте её открытой только за своей аутентификацией или в сети, куда никто "
                  "чужой не попадёт. Убрали последний токен — дверь снова открыта, если не стоит :open false. И токены "
                  "не закрывают само приложение: маршруты браузера (/api/graph/…) токена не спрашивают — их защищает "
                  "ваш прокси.",
            "de": "Welche Türen es gibt und wie man sie schließt."
                  "\n\n"
                  "1. API: [:api :token] (API_TOKEN) — ein gemeinsames Token, Schreibvorgänge tragen «api». "
                  "[:api :clients] (API_CLIENTS) — ein Token je System, seine Schreibvorgänge tragen seinen Namen; "
                  "Zeile entfernt — Token widerrufen (die Konfigurationsdatei wird alle 10 Sekunden neu gelesen). Als "
                  "Umgebungsvariable ist die Map EDN: API_CLIENTS='{\"catalog-sync\" \"tok-catalog\"}'.\n"
                  "2. MCP: [:mcp :token] (MCP_TOKEN) und [:mcp :clients] (MCP_CLIENTS) — ebenso, Schreibvorgänge "
                  "tragen «mcp» oder den Namen des Agenten. [:mcp :writes] (MCP_WRITES, voreingestellt false): nur mit "
                  "true bekommt ein Agent change und create-graph.\n"
                  "3. Changesets: [:changesets :token] (CHANGESETS_TOKEN) — dieselbe Regel: offen, bis das Token "
                  "gesetzt ist.\n"
                  "4. Das Token geht im Kopf Authorization: Bearer <token> mit. Ist ein Token konfiguriert, bekommt "
                  "eine Anfrage ohne oder mit falschem Token 401."
                  "\n\n" + TOKENS + "\n\n"
                  "==Solange für eine Tür kein Token gesetzt ist, steht sie jedem offen, der den Server erreicht.== "
                  "Ist eines gesetzt, ist es Pflicht. [:api :open] (API_OPEN), [:mcp :open] (MCP_OPEN) und "
                  "[:changesets :open] (CHANGESETS_OPEN) entscheiden ausdrücklich: false — immer ein Token (ohne "
                  "konfiguriertes Token gibt es die Tür gar nicht, 404), true — offen auch mit Tokens (ein Client mit "
                  "eigenem Token trägt trotzdem seinen Namen)."
                  "\n\n"
                  "Achtung: Offen heißt, jeder, der den Server erreicht, kann in jeden Graphen schreiben und ihn "
                  "ersetzen — lassen Sie eine Tür nur hinter Ihrer eigenen Authentifizierung offen oder in einem Netz, "
                  "das niemand sonst erreicht. Ist das letzte Token entfernt, ist die Tür wieder offen, außer :open "
                  "steht auf false. Und Tokens schützen nicht die App selbst: Die Routen des Browsers (/api/graph/…) "
                  "fragen nach keinem Token — die schützt Ihr Proxy.",
            "en": "Which doors there are, and how to close them."
                  "\n\n"
                  "1. The API: [:api :token] (API_TOKEN) — one shared token, writes recorded as “api”. [:api :clients] "
                  "(API_CLIENTS) — one token per system, its writes recorded under its name; remove the entry and the "
                  "token is revoked (the config file is re-read every 10 seconds). As an environment variable the map "
                  "is EDN: API_CLIENTS='{\"catalog-sync\" \"tok-catalog\"}'.\n"
                  "2. MCP: [:mcp :token] (MCP_TOKEN) and [:mcp :clients] (MCP_CLIENTS) — likewise, writes recorded as "
                  "“mcp” or the agent's name. [:mcp :writes] (MCP_WRITES, false by default): only with true does an "
                  "agent get change and create-graph.\n"
                  "3. Changesets: [:changesets :token] (CHANGESETS_TOKEN) — the same rule: open until it is set.\n"
                  "4. Send the token in the header Authorization: Bearer <token>. Once a token is configured, a request "
                  "without it, or with a wrong one, gets 401."
                  "\n\n" + TOKENS + "\n\n"
                  "==Until a token is set for a door, it is open to anyone who reaches the server.== Set one and it is "
                  "required. [:api :open] (API_OPEN), [:mcp :open] (MCP_OPEN) and [:changesets :open] "
                  "(CHANGESETS_OPEN) decide it explicitly: false — a token always (with none configured the door is "
                  "absent, 404), true — open even with tokens (a client sending its own token is still recorded under "
                  "its name)."
                  "\n\n"
                  "Pitfall: open means anyone who reaches the server can write to any graph and replace it — leave a "
                  "door open only behind your own authentication, or on a network nobody else reaches. Remove the last "
                  "token and the door is open again, unless :open is false. And tokens do not guard the app itself: "
                  "the browser's routes (/api/graph/…) ask for no token — your proxy guards those.",
        },
        example={
            "ru": "Две системы, агент и CI пишут в «Платформу — продакшен».\n"
                  "1. В config.edn :api {:token \"tok-shared\" :clients {\"catalog-sync\" \"tok-catalog\"}} — каталог "
                  "сервисов шлёт патчи с Bearer tok-catalog; в истории узлов автор — catalog-sync.\n"
                  "2. Скрипт без заголовка теперь получает 401: токен настроен, дверь закрыта.\n"
                  "3. :mcp {:token \"tok-agents\" :writes true} — агент видит change. Его запись подписана «mcp».\n"
                  "4. :changesets {:token \"tok-ci\"} — до этой строки CI присылал changesets без заголовка; теперь "
                  "ему нужен Bearer tok-ci.\n"
                  "5. Каталог списали: строку catalog-sync удалили. Через 10 секунд его запросы получают 401; "
                  "tok-shared по-прежнему действует.",
            "de": "Zwei Systeme, ein Agent und die CI schreiben in «Plattform — Produktion».\n"
                  "1. In config.edn :api {:token \"tok-shared\" :clients {\"catalog-sync\" \"tok-catalog\"}} — der "
                  "Dienstkatalog schickt Patches mit Bearer tok-catalog; in der Historie der Knoten steht catalog-sync "
                  "als Autor.\n"
                  "2. Ein Skript ohne Kopf bekommt jetzt 401: ein Token ist konfiguriert, die Tür ist zu.\n"
                  "3. :mcp {:token \"tok-agents\" :writes true} — der Agent sieht change. Sein Schreiben trägt «mcp».\n"
                  "4. :changesets {:token \"tok-ci\"} — bis zu dieser Zeile schickte die CI Changesets ohne Kopf; jetzt "
                  "braucht sie Bearer tok-ci.\n"
                  "5. Der Katalog wird abgeschaltet: die Zeile catalog-sync ist gelöscht. Nach 10 Sekunden bekommen "
                  "seine Anfragen 401; tok-shared gilt weiter.",
            "en": "Two systems, an agent and CI write to “Platform — production”.\n"
                  "1. In config.edn, :api {:token \"tok-shared\" :clients {\"catalog-sync\" \"tok-catalog\"}} — the "
                  "service catalog sends patches with Bearer tok-catalog; nodes' history names catalog-sync as the "
                  "author.\n"
                  "2. A script without the header now gets 401: a token is configured, the door is closed.\n"
                  "3. :mcp {:token \"tok-agents\" :writes true} — the agent sees change. Its write is recorded as "
                  "“mcp”.\n"
                  "4. :changesets {:token \"tok-ci\"} — until this line CI posted changesets with no header; now it "
                  "needs Bearer tok-ci.\n"
                  "5. The catalog is retired: the catalog-sync entry is removed. Ten seconds later its requests get "
                  "401; tok-shared still works.",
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
            sc(ru=("В [:api :clients] две системы, одну из них списывают. Как отозвать её токен?",
                   ["Перезапустить сервер с новым API_TOKEN",
                    "Удалить её строку из файла настроек — через 10 секунд её запросы получают 401",
                    "Выключить [:mcp :writes]",
                    "Удалить узлы, которые она записала"], 1),
               de=("In [:api :clients] stehen zwei Systeme, eines wird abgeschaltet. Wie widerrufen Sie sein Token?",
                   ["Den Server mit einem neuen API_TOKEN neu starten",
                    "Seine Zeile aus der Konfigurationsdatei löschen — nach 10 Sekunden bekommt es 401",
                    "[:mcp :writes] ausschalten",
                    "Die Knoten löschen, die es geschrieben hat"], 1),
               en=("[:api :clients] holds two systems, and one is being retired. How do you revoke its token?",
                   ["Restart the server with a new API_TOKEN",
                    "Remove its entry from the config file — ten seconds later its requests get 401",
                    "Turn [:mcp :writes] off",
                    "Delete the nodes it wrote"], 1)),
            sc(ru=("Вы задали API_TOKEN. Кто теперь может без токена менять графы через приложение в браузере?",
                   ["Никто: токен закрыл весь сервер",
                    "Только автор с именем в Настройках",
                    "Только тот, у кого есть MCP-токен",
                    "Любой, кто достучался до сервера: приложение защищает прокси"], 3),
               de=("Sie haben API_TOKEN gesetzt. Wer kann jetzt ohne Token Graphen in der App im Browser ändern?",
                   ["Niemand: das Token schließt den ganzen Server",
                    "Nur eine Autorin mit Namen in den Einstellungen",
                    "Nur wer ein MCP-Token hat",
                    "Jeder, der den Server erreicht: die App schützt der Proxy"], 3),
               en=("You set API_TOKEN. Who can now change graphs through the app in the browser without a token?",
                   ["Nobody: the token closes the whole server",
                    "Only an author with a name in Settings",
                    "Only someone with an MCP token",
                    "Anyone who reaches the server: a proxy guards the app"], 3)),
        ],
    ),

    dict(
        id="use-connect-patch",
        kind=":procedure",
        requires=["use-tokens"],
        source="src-install",
        title={"ru": "Подключить систему: первый патч",
               "de": "Ein System anbinden: der erste Patch",
               "en": "Connecting a system: the first patch"},
        definition={
            "ru": "Первые шаги интеграции: один POST /api/patch создаёт граф по онтологии и сразу его наполняет, повтор "
                  "узнаётся, а POST /api/changes читает граф обратно. Граф всегда называется в теле запроса, не в "
                  "адресе.",
            "de": "Die ersten Schritte einer Integration: ein POST /api/patch legt einen Graphen nach einer Ontologie an "
                  "und füllt ihn gleich, eine Wiederholung wird erkannt, und POST /api/changes liest den Graphen "
                  "zurück. Der Graph steht immer im Body, nie in der Adresse.",
            "en": "The first steps of an integration: one POST /api/patch creates a graph on an ontology and fills it, a "
                  "resend is recognised, and POST /api/changes reads the graph back. The graph is always named in the "
                  "body, never in the URL.",
        },
        explain={
            "ru": "Три шага, которые стоит пройти руками через curl, прежде чем писать саму интеграцию."
                  "\n\n"
                  "1. Создайте граф по онтологии и сразу положите узлы и рёбра — одним патчем:\n\n" + PATCH + "\n\n"
                  "create.ontology — URN графа онтологии: новый граф берёт копию её типов. Патч к графу, которого нет, без "
                  "create получает 404 «… send \"create\" to start it». id патча обязателен — это id вашего запроса, "
                  "а не узла.\n"
                  "2. Представьте, что ответ потерялся, и пошлите то же тело ещё раз. Ответ {\"stored\": false} — "
                  "дважды ничего не записано.\n"
                  "3. Прочитайте граф обратно — свои и чужие изменения в форме патча:\n\n" + CHANGES + "\n\n"
                  "Сохраните head и в следующий раз спрашивайте с since, равным ему."
                  "\n\n"
                  "==Патч — одно изменение: записан целиком или отвергнут целиком== (422 с причиной, например "
                  "property-misfit для значения, которого тип не допускает)."
                  "\n\n"
                  "Осторожно: id — на запрос. Завтрашняя синхронизация с тем же «staging-0001» и другим содержимым "
                  "получит 409 id-reused — давайте каждому запуску свой id (например, дату и счётчик). Правила за "
                  "каждым шагом — ключи узлов, режимы, base, страницы ленты — в следующих двух темах.",
            "de": "Drei Schritte, die Sie von Hand mit curl gehen sollten, bevor Sie die Integration selbst schreiben."
                  "\n\n"
                  "1. Legen Sie den Graphen nach der Ontologie an und schreiben Sie gleich Knoten und Kanten — in einem "
                  "Patch:\n\n" + PATCH + "\n\n"
                  "create.ontology ist die URN eines Ontologie-Graphen: der neue Graph nimmt eine Kopie seiner Typen. Ein "
                  "Patch an einen Graphen, den es nicht gibt, ohne create bekommt 404 „… send \"create\" to start it“. "
                  "Die id des Patches ist Pflicht — die id Ihrer Anfrage, nicht eines Knotens.\n"
                  "2. Tun Sie so, als sei die Antwort verloren gegangen, und schicken Sie denselben Body noch einmal. "
                  "Antwort {\"stored\": false} — nichts wird doppelt geschrieben.\n"
                  "3. Lesen Sie den Graphen zurück — eigene und fremde Änderungen in der Form des Patches:\n\n" +
                  CHANGES + "\n\n"
                  "Speichern Sie head und fragen Sie beim nächsten Mal mit since gleich diesem Wert."
                  "\n\n"
                  "==Ein Patch ist eine Änderung: ganz geschrieben oder ganz abgelehnt== (422 mit dem Grund, etwa "
                  "property-misfit für einen Wert, den der Typ nicht zulässt)."
                  "\n\n"
                  "Achtung: Die id gilt je Anfrage. Die Synchronisation von morgen mit demselben „staging-0001“ und "
                  "anderem Inhalt bekommt 409 id-reused — geben Sie jedem Lauf seine eigene id (etwa Datum und "
                  "Zähler). Die Regeln hinter jedem Schritt — Schlüssel von Knoten, Modi, base, Seiten des Feeds — "
                  "stehen in den nächsten zwei Themen.",
            "en": "Three steps worth trying by hand with curl before you write the integration itself."
                  "\n\n"
                  "1. Create the graph on the ontology and put nodes and edges in at once — one patch:\n\n" + PATCH +
                  "\n\n"
                  "create.ontology is an ontology graph's URN: the new graph takes a copy of its types. A patch to a graph "
                  "that does not exist, without create, gets 404 “… send \"create\" to start it”. The patch's id is "
                  "required — your request's own id, not a node's.\n"
                  "2. Pretend the answer was lost and send the same body again. The answer is {\"stored\": false} — "
                  "nothing is written twice.\n"
                  "3. Read the graph back — your changes and everyone else's, in the patch's shape:\n\n" + CHANGES +
                  "\n\n"
                  "Keep head, and next time ask with since set to it."
                  "\n\n"
                  "==A patch is one change: stored whole or refused whole== (422 with the reason, such as "
                  "property-misfit for a value its type does not allow)."
                  "\n\n"
                  "Pitfall: the id is per request. Tomorrow's sync with the same “staging-0001” and other content gets "
                  "409 id-reused — give each run an id of its own (a date and a counter, say). The rules behind each "
                  "step — node keys, modes, base, the feed's pages — are the next two topics.",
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
                   ["Граф создастся пустым, по встроенной онтологии",
                    "404: графа нет — нужно прислать create",
                    "Патч уйдёт в changesets этого URN",
                    "Граф создастся по онтологии, указанной в узлах"], 1),
               de=("Sie schicken einen Patch an urn:acme:platform:qa, den es auf dem Server nicht gibt, ohne create. "
                   "Die Antwort?",
                   ["Der Graph wird leer mit der eingebauten Ontologie angelegt",
                    "404: den Graphen gibt es nicht — create mitschicken",
                    "Der Patch landet bei den Changesets dieser URN",
                    "Der Graph wird nach der Ontologie aus den Knoten angelegt"], 1),
               en=("You send a patch to urn:acme:platform:qa, which the server does not hold, without create. The answer?",
                   ["The graph is made empty, on the built-in ontology",
                    "404: no such graph — send create",
                    "The patch goes to that URN's changesets",
                    "The graph is made on the ontology the nodes name"], 1)),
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
            sc(ru=("Ночная синхронизация каждый раз шлёт патч с id «staging-0001». Во вторую ночь содержимое другое. "
                   "Ответ?",
                   ["409 id-reused: id называет один запрос",
                    "200 {\"stored\": false}: узнан как повтор",
                    "200 {\"stored\": true}: новое содержимое побеждает",
                    "422: такие узлы уже есть"], 0),
               de=("Der nächtliche Abgleich schickt jeden Lauf mit der id „staging-0001“. In der zweiten Nacht ist der "
                   "Inhalt ein anderer. Die Antwort?",
                   ["409 id-reused: eine id nennt eine Anfrage",
                    "200 {\"stored\": false}: als Wiederholung erkannt",
                    "200 {\"stored\": true}: der neue Inhalt gewinnt",
                    "422: diese Knoten gibt es schon"], 0),
               en=("A nightly sync sends every run with the id “staging-0001”. On the second night the content differs. "
                   "The answer?",
                   ["409 id-reused: an id names one request",
                    "200 {\"stored\": false}: recognised as a resend",
                    "200 {\"stored\": true}: the newer content wins",
                    "422: those nodes already exist"], 0)),
        ],
    ),

    dict(
        id="patch-api",
        kind=":procedure",
        requires=[],
        source="src-install",
        title={"ru": "Правила патча: /api/patch",
               "de": "Die Regeln des Patches: /api/patch",
               "en": "The patch's rules: /api/patch"},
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
                   "\n\n`mode`: `merge` (по умолчанию: присланные поля заменяют прежние, `null` удаляет), `replace` (узел или ребро становится ровно тем, что прислано), `snapshot` (как replace, и всё неприсланное удаляется). `base` — число событий, которое вы прочли: если граф ушёл дальше, `409 graph-moved` с `head`. С `\"propose\": true` патч приходит предложениями, которые автор разбирает в приложении.\n\nСвои поля узла (`title`, `definition`, `status`, `tags` …) стоят рядом с `id`; всё остальное — в `\"properties\"`, с любым именем: иное поле рядом с id отвергается. Тело — до `[:server :max-request-mb]` (64 МБ после распаковки, дальше `413`); `Content-Encoding: gzip` сжимает JSON патча примерно в 17 раз. Токен — как в теме о токенах."),
            "de": ("Jedes System schreibt Knoten und Kanten als einfaches JSON in einen Graphen, ohne etwas über Ereignisse zu wissen. Der Body nennt alles, auch den Graphen: ==eine id steht nie in einer URL==, darum ist eine Nachricht aus einer Queue eine ganze Anfrage."
                   "\n\n"
                   '  {"graph": "urn:acme:platform:prod", "id": "deploy-2026-12-04-0042",\n'
                   '   "nodes": [{"type": "Service", "title": "Refund worker",\n'
                   '              "properties": {"slug": "refund-worker", "tier": "standard"}}],\n'
                   '   "edges": [{"from": {"type": "Service", "key": "refund-worker"}, "relation": "writes", "to": "payments-db"}]}'
                   "\n\nEin Patch ist EINE `change`-Änderung: die Regeln des Graphen beurteilen ihn wie eine Bearbeitung durch eine Autorin, er wird ganz gespeichert oder ganz abgelehnt (`422` mit Grund: `property-misfit`, `too-many-links` …). `id` ist Pflicht — die id Ihrer Anfrage; sie wird die id des Ereignisses, daneben steht ein Hash der Anfrage (`:ev/request`). Derselbe Patch noch einmal antwortet `{\"stored\": false}` — nichts wird doppelt geschrieben; dieselbe id mit anderem Inhalt ergibt `409 id-reused`."
                   "\n\nDer Typ «Dienst» (`Service`) deklariert `identity: slug`, also darf ein Knoten ohne `id` kommen: aktualisiert wird der Dienst mit slug `refund-worker`, gibt es keinen, entsteht er mit der id `Service:refund-worker`. Ein Kantenende nennt einen Knoten genauso: `{\"type\": \"Service\", \"key\": \"…\"}`."
                   "\n\n`mode`: `merge` (Standard: gesendete Felder ersetzen die bisherigen, `null` entfernt eines), `replace` (Knoten oder Kante wird genau das Gesendete), `snapshot` (wie replace, und alles nicht Gesendete wird entfernt). `base` — die Zahl der Ereignisse, die Sie gelesen haben: ist der Graph weiter, `409 graph-moved` mit `head`. Mit `\"propose\": true` kommt der Patch als Vorschläge an, die eine Autorin in der App prüft.\n\nDie eigenen Felder eines Knotens (`title`, `definition`, `status`, `tags` …) stehen neben der `id`; alles andere gehört unter `\"properties\"`, mit beliebigem Namen: ein anderes Feld neben der id wird abgelehnt. Der Body darf bis `[:server :max-request-mb]` groß sein (64 MB nach dem Entpacken, darüber `413`); `Content-Encoding: gzip` schrumpft das JSON eines Patches etwa auf ein Siebzehntel. Das Token: wie im Thema über Tokens."),
            "en": ("Any system writes nodes and edges in plain JSON, with no knowledge of events. The body names everything, the graph too: ==no id is ever in a URL==, so a message taken from a queue is a whole request."
                   "\n\n"
                   '  {"graph": "urn:acme:platform:prod", "id": "deploy-2026-12-04-0042",\n'
                   '   "nodes": [{"type": "Service", "title": "Refund worker",\n'
                   '              "properties": {"slug": "refund-worker", "tier": "standard"}}],\n'
                   '   "edges": [{"from": {"type": "Service", "key": "refund-worker"}, "relation": "writes", "to": "payments-db"}]}'
                   "\n\nOne patch is ONE `change`: judged by the graph's rules like an author's edit, stored whole or refused whole (`422` with the reason: `property-misfit`, `too-many-links`, …). `id` is required — your request's id; it becomes the event's id, kept with a hash of the request (`:ev/request`). The same patch again answers `{\"stored\": false}` — nothing written twice; the same id with other content is `409 id-reused`."
                   "\n\nService declares `identity: slug`, so a node may come without an `id`: the Service whose slug is `refund-worker` is updated, or, if there is none, created with the id `Service:refund-worker`. An edge end names a node the same way: `{\"type\": \"Service\", \"key\": \"…\"}`."
                   "\n\n`mode`: `merge` (default: the fields you send replace those, `null` removes one), `replace` (each node or edge becomes exactly what you send), `snapshot` (replace, and everything not sent is removed). `base` — the event count you last read: if the graph moved past it, `409 graph-moved` with `head`. With `\"propose\": true` the patch arrives as proposals an author reviews in the app.\n\nA node's own fields (`title`, `definition`, `status`, `tags`, …) sit beside its `id`; everything else goes in `\"properties\"`, under any name — any other field beside the id is refused. A body may be up to `[:server :max-request-mb]` (64 MB after unzipping, `413` beyond); `Content-Encoding: gzip` shrinks a patch's JSON about 17×. The token: as in the topic on tokens."),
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
            sc(ru=("Синхронизация шлёт патч с `base: 1241`, а за это время кто-то поправил граф на карте (head 1243). Ответ?",
                   ["`409 graph-moved` с `head: 1243`: перечитать граф и решить заново",
                    "`200`: патч перезапишет правку человека",
                    "`422 property-misfit`",
                    "`200 {\"stored\": false}`: патч узнан как повтор"], 0),
               de=("Ein Abgleich schickt einen Patch mit `base: 1241`, inzwischen hat jemand den Graphen auf der Karte bearbeitet (head 1243). Die Antwort?",
                   ["`409 graph-moved` mit `head: 1243`: neu lesen, dann neu entscheiden",
                    "`200`: der Patch überschreibt die Bearbeitung des Menschen",
                    "`422 property-misfit`",
                    "`200 {\"stored\": false}`: als Wiederholung erkannt"], 0),
               en=("A sync sends a patch with `base: 1241`, but someone has edited the graph on the map since (head 1243). The answer?",
                   ["`409 graph-moved` with `head: 1243`: re-read, then decide again",
                    "`200`: the patch overwrites the person's edit",
                    "`422 property-misfit`",
                    "`200 {\"stored\": false}`: recognised as a resend"], 0)),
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

    dict(
        id="use-connect-validate",
        kind=":procedure",
        requires=["use-connect-patch"],
        source="src-install",
        title={"ru": "Проверить до записи и подключить агента",
               "de": "Vor dem Schreiben prüfen und einen Agenten anbinden",
               "en": "Checking before writing, and connecting an agent"},
        definition={
            "ru": "Прежде чем писать, интеграция может спросить: POST /api/validate проверяет пачку на сервере, "
                  "POST /api/schema отдаёт онтологию как JSON Schema для проверки у себя. Агент подключается к тем же "
                  "графам через /api/mcp.",
            "de": "Bevor eine Integration schreibt, kann sie fragen: POST /api/validate prüft einen Stapel auf dem "
                  "Server, POST /api/schema liefert die Ontologie als JSON Schema für die Prüfung bei Ihnen. Ein Agent "
                  "bindet sich über /api/mcp an dieselben Graphen an.",
            "en": "Before an integration writes, it can ask: POST /api/validate checks a batch on the server, POST "
                  "/api/schema hands out the ontology as a JSON Schema to check locally. An agent connects to the same "
                  "graphs at /api/mcp.",
        },
        explain={
            "ru": "Три первых вызова, которые стоит сделать руками; правила — в следующих темах."
                  "\n\n"
                  "1. Спросите сервер об одном объекте. /api/validate прогоняет ту же проверку, что и запись, ничего не "
                  "сохраняет и называет все проблемы сразу:\n\n" + VALIDATE + "\n\n"
                  "2. Один раз возьмите схему для проверки у себя. /api/schema отдаёт онтологию одним JSON Schema (draft "
                  "2020-12) — его компилирует любой стандартный валидатор; в JavaScript это ajv 8 (Ajv2020, "
                  "strict: false):\n\n" + SCHEMA_PY + "\n\n"
                  "3. Дайте графы агенту: добавьте в его клиент MCP-адрес сервера (ниже — Claude Code; заголовок "
                  "нужен, только если задан [:mcp :token]). Пусть начинает с list-graphs и describe-ontology.\n\n" +
                  MCP_ADD + "\n\n"
                  "==Обе проверки идут по тем же правилам, что и запись, и обе ничего не сохраняют.== Сервер видит "
                  "больше схемы: существует ли узел, занят ли ключ, число связей, циклы."
                  "\n\n"
                  "Совет: прогоните шаг 1 на настоящей пачке из своей системы ещё до того, как писать код "
                  "синхронизации, — ответ назовёт каждое поле, которое онтология не примет.",
            "de": "Drei erste Aufrufe, die Sie von Hand machen sollten; die Regeln folgen in den nächsten Themen."
                  "\n\n"
                  "1. Fragen Sie den Server nach einem Objekt. /api/validate führt dieselbe Prüfung wie ein "
                  "Schreibvorgang aus, speichert nichts und nennt alle Probleme auf einmal:\n\n" + VALIDATE + "\n\n"
                  "2. Holen Sie einmal das Schema für die Prüfung bei Ihnen. /api/schema liefert die Ontologie als ein "
                  "JSON Schema (draft 2020-12), das jeder Standard-Validator kompiliert; in JavaScript ajv 8 (Ajv2020, "
                  "strict: false):\n\n" + SCHEMA_PY + "\n\n"
                  "3. Geben Sie einem Agenten die Graphen: tragen Sie die MCP-Adresse des Servers in seinen Client ein "
                  "(unten Claude Code; den Kopf braucht es nur, wenn [:mcp :token] gesetzt ist). Er beginnt am besten "
                  "mit list-graphs und describe-ontology.\n\n" + MCP_ADD + "\n\n"
                  "==Beide Prüfungen folgen denselben Regeln wie ein Schreibvorgang, und beide speichern nichts.== Der "
                  "Server sieht mehr als das Schema: ob ein Knoten existiert, ob ein Schlüssel vergeben ist, die Zahl "
                  "der Verknüpfungen, Zyklen."
                  "\n\n"
                  "Tipp: Lassen Sie Schritt 1 über einen echten Stapel aus Ihrem System laufen, bevor Sie Code für den "
                  "Abgleich schreiben — die Antwort nennt jedes Feld, das die Ontologie ablehnen wird.",
            "en": "Three first calls worth making by hand; the rules come in the next topics."
                  "\n\n"
                  "1. Ask the server about one object. /api/validate runs the very check a write meets, stores nothing "
                  "and names every problem at once:\n\n" + VALIDATE + "\n\n"
                  "2. Fetch the schema once, to check locally. /api/schema answers the ontology as one JSON Schema (draft "
                  "2020-12) that any standard validator compiles; in JavaScript, ajv 8 (Ajv2020, strict: false):\n\n" +
                  SCHEMA_PY + "\n\n"
                  "3. Give an agent the graphs: add the server's MCP address to its client (Claude Code below; the "
                  "header only once [:mcp :token] is set). Have it start with list-graphs and describe-ontology.\n\n" +
                  MCP_ADD + "\n\n"
                  "==Both checks follow the rules a write meets, and neither stores anything.== The server sees more "
                  "than the schema: whether a node exists, whether a key is taken, link counts, cycles."
                  "\n\n"
                  "Tip: run step 1 on a real batch from your system before you write any sync code — the answer names "
                  "every field the ontology will refuse.",
        },
        example={
            "ru": "Разработчица подключает каталог сервисов к «Платформе — продакшен» и в первое утро делает три "
                  "вызова.\n"
                  "1. Одна выгруженная запись каталога → /api/validate: три проблемы сразу — slug Search_Indexer не "
                  "подходит под шаблон, tier gold нет в перечислении, replicas 0 меньше 1. Она правит "
                  "сопоставление полей, ничего не записав.\n"
                  "2. /api/schema для urn:acme:platform:prod — файл и его x-version ложатся в тесты каталога: теперь "
                  "каждая сборка проверяет выгрузку у себя.\n"
                  "3. Claude Code подключён к /api/mcp. На вопрос «что должен содержать Service?» агент вызывает "
                  "describe-ontology и перечисляет поля и что в них обязательно.",
            "de": "Eine Entwicklerin bindet den Dienstkatalog an «Plattform — Produktion» an und macht am ersten Morgen "
                  "drei Aufrufe.\n"
                  "1. Ein exportierter Datensatz des Katalogs → /api/validate: drei Probleme auf einmal — slug "
                  "Search_Indexer passt nicht zum Muster, tier gold steht nicht in der Aufzählung, replicas 0 ist "
                  "kleiner als 1. Sie korrigiert die Feldzuordnung, ohne etwas zu schreiben.\n"
                  "2. /api/schema für urn:acme:platform:prod — die Datei und ihre x-version kommen in die Tests des "
                  "Katalogs: jeder Build prüft den Export jetzt bei sich.\n"
                  "3. Claude Code ist an /api/mcp angebunden. Auf die Frage „was muss ein Service enthalten?“ ruft "
                  "der Agent describe-ontology auf und zählt die Felder auf und welche davon Pflicht sind.",
            "en": "A developer connects the service catalog to “Platform — production” and makes three calls on the "
                  "first morning.\n"
                  "1. One exported catalog record → /api/validate: three problems at once — slug Search_Indexer does "
                  "not match the pattern, tier gold is not in the enum, replicas 0 is below 1. She fixes the field "
                  "mapping without writing a thing.\n"
                  "2. /api/schema for urn:acme:platform:prod — the file and its x-version go into the catalog's "
                  "tests: every build now checks the export locally.\n"
                  "3. Claude Code is connected to /api/mcp. Asked “what must a Service hold?”, the agent calls "
                  "describe-ontology and lists the fields and which are required.",
        },
        items=[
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
            sc(ru=("Сборка каталога должна проверять выгрузку у себя, без запроса на каждую запись. Что ей взять один "
                   "раз?",
                   ["POST /api/schema — онтология как JSON Schema (draft 2020-12)",
                    "POST /api/validate с пустым телом",
                    "Экспорт графа в RDF",
                    "POST /api/changes с since: 0"], 0),
               de=("Der Build des Katalogs soll den Export bei sich prüfen, ohne Anfrage je Datensatz. Was holt er "
                   "einmal?",
                   ["POST /api/schema — die Ontologie als JSON Schema (draft 2020-12)",
                    "POST /api/validate mit leerem Body",
                    "Den RDF-Export des Graphen",
                    "POST /api/changes mit since: 0"], 0),
               en=("The catalog's build should check its export locally, with no request per record. What does it "
                   "fetch once?",
                   ["POST /api/schema — the ontology as a JSON Schema (draft 2020-12)",
                    "POST /api/validate with an empty body",
                    "The graph's RDF export",
                    "POST /api/changes with since: 0"], 0)),
            sc(ru=("Агент должен читать графы, которые держит сервер. Что ему дать?",
                   ["Адрес /api/mcp (и токен, если задан [:mcp :token])",
                    "Скачанные копии всех графов",
                    "Файл базы данных сервера",
                    "Токен [:changesets :token]"], 0),
               de=("Ein Agent soll die Graphen lesen, die der Server hält. Was geben Sie ihm?",
                   ["Die Adresse /api/mcp (und das Token, wenn [:mcp :token] gesetzt ist)",
                    "Heruntergeladene Kopien aller Graphen",
                    "Die Datenbankdatei des Servers",
                    "Das Token [:changesets :token]"], 0),
               en=("An agent should read the graphs the server holds. What do you give it?",
                   ["The /api/mcp address (and the token, if [:mcp :token] is set)",
                    "Downloaded copies of every graph",
                    "The server's database file",
                    "The [:changesets :token] token"], 0)),
        ],
    ),

    dict(
        id="api-validate",
        kind=":procedure",
        requires=[],
        source="src-install",
        title={"ru": "Проверка JSON: POST /api/validate", "de": "JSON prüfen: POST /api/validate", "en": "Checking JSON: POST /api/validate"},
        definition={
            "ru": "`POST /api/validate` прогоняет присланный JSON через ту же проверку, что и запись, и отвечает каждой проблемой каждого элемента — с полем и устойчивым кодом правила. Ничего не сохраняется.",
            "de": "`POST /api/validate` schickt das gesendete JSON durch dieselbe Prüfung wie eine Schreiboperation und antwortet mit jedem Problem jedes Elements — mit Feld und stabilem Regelcode. Gespeichert wird nichts.",
            "en": "`POST /api/validate` runs the JSON you send through the very check a write meets and answers every problem of every item, with a field and a stable rule code. Nothing is stored.",
        },
        explain={
            "ru": p(
                """Назовите граф данных (`"graph"`: его копия и его узлы — связи могут к ним вести, их связи считаются к максимуму, их ключи заняты) или граф онтологии (`"ontology"`: только онтология, связи лишь между присланным). И одна из трёх форм:""",
                """  {"graph": "urn:acme:platform:prod", "nodes": […], "edges": […]}
  {"graph": "urn:acme:platform:prod", "type": "Service", "object": {…}}
  {"ontology": "urn:acme:ontology:platform", "type": "Service", "objects": [{…}, {…}]}""",
                """Узлы и связи — как их шлёт патч (тело патча можно прислать как есть: `id` и `mode` merge / replace принимаются, `remove`, `set`, `create` — нет). Ключи объекта — его поля; объект проверяется как НОВЫЙ узел типа, так что его ключ должен быть свободен. Ответ — в порядке запроса:""",
                """  {"ok": false, "items": [{"ref": "object", "ok": false, "problems": [
    {"field": "replicas", "rule": "min", "value": 0, "message": "should be at least 1"},
    {"field": "slug", "rule": "pattern", "value": "Checkout_API", "message": "should match ^[a-z][a-z0-9-]{1,40}$"},
    {"field": "tier", "rule": "required", "message": "a required field, missing"}]}]}""",
                """`ref` — `nodes[i]`, `edges[i]`, `object` или `objects[i]` (у узла есть и `id`). Коды правил: `required`, `kind`, `min`, `max`, `pattern`, `enum`, `distinct`, `unknown-field`, `unknown-type`, `unknown-relation`, `relation-not-allowed`, `unknown-node`, `too-many-links`, `identity-taken`, `no-identity`, `cycle` (для предложений ещё `duplicate`, `was-rejected`). ==Невыполненные минимумы связей приходят в `gaps`, никогда не в problems.== `problems` рядом с `items` — то, что не принадлежит одному элементу. Доступ — как у `/api/patch`: открыт, пока не задан `[:api :token]` (или `:clients`). Агентам MCP — инструмент чтения `validate-json`.""",
            ),
            "de": p(
                """Nennen Sie einen Datengraphen (`"graph"`: seine Kopie und seine Knoten — Kanten dürfen zu ihnen führen, ihre Kanten zählen zum Maximum, ihre Schlüssel sind belegt) oder einen Ontologie-Graphen (`"ontology"`: nur die Ontologie, Kanten nur zwischen dem Gesendeten). Dazu eine von drei Formen:""",
                """  {"graph": "urn:acme:platform:prod", "nodes": […], "edges": […]}
  {"graph": "urn:acme:platform:prod", "type": "Service", "object": {…}}
  {"ontology": "urn:acme:ontology:platform", "type": "Service", "objects": [{…}, {…}]}""",
                """Knoten und Kanten wie ein Patch sie sendet (ein Patch-Body darf unverändert kommen: `id` und `mode` merge / replace werden angenommen, `remove`, `set`, `create` nicht). Die Schlüssel eines Objekts sind seine Felder; es wird als NEUER Knoten des Typs geprüft, sein Schlüssel muss also frei sein. Die Antwort, in der Reihenfolge der Anfrage:""",
                """  {"ok": false, "items": [{"ref": "object", "ok": false, "problems": [
    {"field": "replicas", "rule": "min", "value": 0, "message": "should be at least 1"},
    {"field": "slug", "rule": "pattern", "value": "Checkout_API", "message": "should match ^[a-z][a-z0-9-]{1,40}$"},
    {"field": "tier", "rule": "required", "message": "a required field, missing"}]}]}""",
                """`ref` ist `nodes[i]`, `edges[i]`, `object` oder `objects[i]` (ein Knoten hat auch seine `id`). Die Regelcodes: `required`, `kind`, `min`, `max`, `pattern`, `enum`, `distinct`, `unknown-field`, `unknown-type`, `unknown-relation`, `relation-not-allowed`, `unknown-node`, `too-many-links`, `identity-taken`, `no-identity`, `cycle` (für Vorschläge außerdem `duplicate`, `was-rejected`). ==Nicht erreichte Minima von Verbindungen kommen unter `gaps`, nie als Problem.== `problems` neben `items` hält, was zu keinem einzelnen Element gehört. Zugang wie bei `/api/patch`: offen, bis `[:api :token]` (oder `:clients`) gesetzt ist. MCP-Agenten haben das Lesewerkzeug `validate-json`.""",
            ),
            "en": p(
                """Name a data graph (`"graph"`: its copy and its nodes — edges may reach them, their links count toward a max, their identities are taken) or an ontology graph (`"ontology"`: that ontology alone, edges only among what you send). Then one of three shapes:""",
                """  {"graph": "urn:acme:platform:prod", "nodes": […], "edges": […]}
  {"graph": "urn:acme:platform:prod", "type": "Service", "object": {…}}
  {"ontology": "urn:acme:ontology:platform", "type": "Service", "objects": [{…}, {…}]}""",
                """Nodes and edges come as a patch sends them (a patch body may be sent as it is: `id` and `mode` merge / replace are taken; `remove`, `set`, `create` are not). An object's keys are its fields; it is checked as a NEW node of the type, so its identity must be free. The answer, in the request's order:""",
                """  {"ok": false, "items": [{"ref": "object", "ok": false, "problems": [
    {"field": "replicas", "rule": "min", "value": 0, "message": "should be at least 1"},
    {"field": "slug", "rule": "pattern", "value": "Checkout_API", "message": "should match ^[a-z][a-z0-9-]{1,40}$"},
    {"field": "tier", "rule": "required", "message": "a required field, missing"}]}]}""",
                """`ref` is `nodes[i]`, `edges[i]`, `object` or `objects[i]` (a node's item also has its `id`). The rule codes: `required`, `kind`, `min`, `max`, `pattern`, `enum`, `distinct`, `unknown-field`, `unknown-type`, `unknown-relation`, `relation-not-allowed`, `unknown-node`, `too-many-links`, `identity-taken`, `no-identity`, `cycle` (and for proposals `duplicate`, `was-rejected`). ==Link minima not met come back under `gaps`, never as problems.== `problems` beside `items` holds what belongs to no one item. Access is as for `/api/patch`: open until `[:api :token]` (or `:clients`) is set. MCP agents have the read tool `validate-json`.""",
            ),
        },
        example={
            "ru": p(
                """Система деплоя хочет завести сервис search-worker. Шлёт `{"graph": "urn:acme:platform:prod", "nodes": [{"id": "search-worker", "type": "Service", "title": "Search worker", "properties": {"slug": "search-worker", "tier": "standard", "replicas": 4}}], "edges": [{"from": "search-worker", "relation": "calls", "to": "catalog-db"}]}`.""",
                """Ответ: `nodes[0]` ok; `edges[0]` — `relation-not-allowed` («вызывает» (`calls`) соединяет «Сервис» → «Сервис», а catalog-db — «Хранилище»); и `gaps`: `{"ref": "nodes[0]", "id": "search-worker", "relation": "core/owned-by", "to": "Team", "min": 1, "have": 0, "message": "at least 1 core/owned-by link to a Team; it has 0"}`.""",
                """Система меняет связь на `reads` и добавляет `core/owned-by` к team-shop. Второй запрос: `ok: true`, без `gaps`. Теперь тот же JSON с `id` уходит в `/api/patch` — до этого не было записано ничего.""",
            ),
            "de": p(
                """Ein Deploy-System will den Dienst search-worker anlegen. Es sendet `{"graph": "urn:acme:platform:prod", "nodes": [{"id": "search-worker", "type": "Service", "title": "Search worker", "properties": {"slug": "search-worker", "tier": "standard", "replicas": 4}}], "edges": [{"from": "search-worker", "relation": "calls", "to": "catalog-db"}]}`.""",
                """Antwort: `nodes[0]` ok; `edges[0]` — `relation-not-allowed` («ruft auf» (`calls`) verbindet «Dienst» → «Dienst», catalog-db ist ein «Datenspeicher»); dazu `gaps`: `{"ref": "nodes[0]", "id": "search-worker", "relation": "core/owned-by", "to": "Team", "min": 1, "have": 0, "message": "at least 1 core/owned-by link to a Team; it has 0"}`.""",
                """Das System ändert die Kante auf `reads` und ergänzt `core/owned-by` zu team-shop. Zweite Anfrage: `ok: true`, keine `gaps`. Jetzt geht dasselbe JSON mit einer `id` an `/api/patch` — bis dahin war nichts geschrieben.""",
            ),
            "en": p(
                """A deploy system wants to add the service search-worker. It sends `{"graph": "urn:acme:platform:prod", "nodes": [{"id": "search-worker", "type": "Service", "title": "Search worker", "properties": {"slug": "search-worker", "tier": "standard", "replicas": 4}}], "edges": [{"from": "search-worker", "relation": "calls", "to": "catalog-db"}]}`.""",
                """The answer: `nodes[0]` ok; `edges[0]` — `relation-not-allowed` (calls joins Service → Service, and catalog-db is a Store); and `gaps`: `{"ref": "nodes[0]", "id": "search-worker", "relation": "core/owned-by", "to": "Team", "min": 1, "have": 0, "message": "at least 1 core/owned-by link to a Team; it has 0"}`.""",
                """The system changes the edge to `reads` and adds `core/owned-by` to team-shop. Second request: `ok: true`, no `gaps`. Now the same JSON, with an `id`, goes to `/api/patch` — until then nothing was written.""",
            ),
        },
        items=[
            sc(ru=("Запрос: `{\"graph\": prod, \"type\": \"Service\", \"object\": {\"slug\": \"checkout-api\", \"tier\": \"critical\"}}`. checkout-api в графе уже есть. Ответ?",
                   ["ok: true — объект сольётся с checkout-api",
                    "ok: false, `identity-taken` на slug",
                    "ok: true — validate не смотрит на сохранённые узлы",
                    "409 `id-reused`: этот ключ уже присылали"], 1),
               de=("Anfrage: `{\"graph\": prod, \"type\": \"Service\", \"object\": {\"slug\": \"checkout-api\", \"tier\": \"critical\"}}`. checkout-api gibt es im Graphen schon. Antwort?",
                   ["ok: true — das Objekt wird mit checkout-api zusammengeführt",
                    "ok: false, `identity-taken` auf slug",
                    "ok: true — validate sieht sich gespeicherte Knoten nicht an",
                    "409 `id-reused`: dieser Schlüssel kam schon einmal"], 1),
               en=("Request: `{\"graph\": prod, \"type\": \"Service\", \"object\": {\"slug\": \"checkout-api\", \"tier\": \"critical\"}}`. checkout-api already exists in the graph. The answer?",
                   ["ok: true — the object merges into checkout-api",
                    "ok: false, `identity-taken` on slug",
                    "ok: true — validate does not look at stored nodes",
                    "409 `id-reused`: that key was sent before"], 1)),
            sc(ru=("Вы проверяете один новый, полный «Сервис» без связей. У «Сервиса» правило связи `core/owned-by` («принадлежит»): min 1. Что в ответе?",
                   ["ok: false, правило `too-many-links` на core/owned-by",
                    "ok: false, правило `required` на связи core/owned-by",
                    "ok: true; `gaps`: core/owned-by, min 1, have 0"], 2),
               de=("Sie prüfen einen neuen, vollständigen «Dienst» ohne Kanten. Für «Dienst» gilt bei `core/owned-by` («gehört zu»): min 1. Was steht in der Antwort?",
                   ["ok: false, Regel `too-many-links` auf core/owned-by",
                    "ok: false, Regel `required` auf der Relation core/owned-by",
                    "ok: true; `gaps`: core/owned-by, min 1, have 0"], 2),
               en=("You validate one new, complete Service with no edges. Service has the rule core/owned-by: min 1. What does the answer say?",
                   ["ok: false, rule `too-many-links` on core/owned-by",
                    "ok: false, rule `required` on the relation core/owned-by",
                    "ok: true; `gaps`: core/owned-by, min 1, have 0"], 2)),
            sc(ru=("`/api/validate` ответил `ok: true` на ваши узлы. Что теперь в графе?",
                   ["Ничего нового: чтобы записать, пошлите их в `/api/patch`",
                    "Узлы записаны предложениями, автору на проверку",
                    "Узлы записаны: проверка же пройдена"], 0),
               de=("`/api/validate` hat für Ihre Knoten `ok: true` geantwortet. Was steht jetzt im Graphen?",
                   ["Nichts Neues: Zum Schreiben senden Sie sie an `/api/patch`",
                    "Die Knoten stehen als Vorschläge zur Prüfung durch einen Autor da",
                    "Die Knoten sind geschrieben, die Prüfung war ja bestanden"], 0),
               en=("`/api/validate` answered `ok: true` for your nodes. What is in the graph now?",
                   ["Nothing new: to write them, send them to `/api/patch`",
                    "The nodes are stored as proposals for an author to review",
                    "The nodes are stored, since the check passed"], 0)),
        ],
    ),

    dict(
        id="json-schema",
        kind=":procedure",
        requires=["api-validate"],
        source="src-install",
        title={"ru": "Онтология как JSON Schema", "de": "Die Ontologie als JSON Schema", "en": "The ontology as JSON Schema"},
        definition={
            "ru": "`POST /api/schema` отдаёт онтологию графа одним документом JSON Schema (draft 2020-12), который проверяет целый патч. У документа есть версия: клиент берёт его один раз и проверяет у себя.",
            "de": "`POST /api/schema` liefert die Ontologie eines Graphen als ein JSON-Schema-Dokument (Draft 2020-12), das einen ganzen Patch prüft. Es ist versioniert: Ein Client holt es einmal und prüft lokal.",
            "en": "`POST /api/schema` answers a graph's ontology as one JSON Schema document (draft 2020-12) that validates a whole patch. It is versioned, so a client fetches it once and checks locally.",
        },
        explain={
            "ru": p(
                """Запрос — `{"graph": "urn:acme:platform:prod"}` (копия, которую держит граф данных), `{"ontology": "urn:acme:ontology:platform"}` (онтология такой, какой её возьмёт граф данных), плюс `"type": "Service"` — только свойства одного типа. Токен тот же, что у `/api/patch`.""",
                """Документ проверяет `{"nodes": […], "edges": […]}` так, как их принимает `/api/patch`; `$defs/node` и `$defs/edge` работают и поодиночке. `types.<T>` — свойства нового узла, с обязательными полями; `relations` — свойства связи, правила связей в `x-rules`; подписи enum — `x-enum-labels`. `x-version` (он же в `$id`) — хеш схемы: меняется ровно тогда, когда меняется онтология (у графа данных — когда он берёт новую копию). Перед пакетом пошлите `{"graph": …, "version": "…"}` → `{"unchanged": true}` или `If-None-Match` → 304.""",
                """Схема проверяет: у узла только свои поля; его тип — из онтологии; свойства подходят к типу так, как их встречает merge (ничего не обязательно, `null` убирает свойство); связь, её свойства; область и диапазон — но только для конца, названного `{"type", "key"}`. ==Всё, для чего нужен сам граф, проверяет только сервер:== новый ли узел (тогда заголовок и обязательные поля — сверяйте с `types.<T>` сами), есть ли узлы и концы, занят ли ключ, счёт связей, циклы, тип конца, данного id. Что схема отклонит, отклонит и сервер, — но не наоборот.""",
                """Рабочий порядок: локальная схема → `/api/validate` → `/api/patch`. Python (jsonschema ≥ 4.18; в ajv 8 — `ajv/dist/2020` со `strict: false`):""",
                """  v = Draft202012Validator(schema)
  for e in v.iter_errors(patch): print(e.json_path, e.message)""",
            ),
            "de": p(
                """Die Anfrage: `{"graph": "urn:acme:platform:prod"}` (die Kopie, die der Datengraph hält), `{"ontology": "urn:acme:ontology:platform"}` (die Ontologie, wie ein Datengraph sie übernähme), dazu `"type": "Service"` — nur die Eigenschaften eines Typs. Derselbe Token wie für `/api/patch`.""",
                """Das Dokument prüft `{"nodes": […], "edges": […]}`, wie `/api/patch` sie annimmt; `$defs/node` und `$defs/edge` funktionieren auch einzeln. `types.<T>` sind die Eigenschaften eines neuen Knotens samt Pflichtfeldern; `relations` die einer Kante, Verbindungsregeln unter `x-rules`; enum-Labels als `x-enum-labels`. `x-version` (auch in `$id`) ist ein Hash des Schemas: Er ändert sich genau dann, wenn sich die Ontologie ändert (bei einem Datengraphen: wenn er eine neue Kopie übernimmt). Vor einem Stapel senden Sie `{"graph": …, "version": "…"}` → `{"unchanged": true}`, oder `If-None-Match` → 304.""",
                """Das Schema prüft: Ein Knoten trägt nur seine eigenen Felder; sein Typ gehört zur Ontologie; seine Eigenschaften passen zum Typ, wie ein Merge sie antrifft (nichts ist Pflicht, `null` entfernt eine Eigenschaft); die Relation einer Kante und ihre Eigenschaften; Domäne und Wertebereich — aber nur für ein Ende, das als `{"type", "key"}` benannt ist. ==Alles, wofür es den Graphen selbst braucht, prüft nur der Server:== ob ein Knoten neu ist (dann Titel und Pflichtfelder — gegen `types.<T>` prüfen Sie selbst), ob Knoten und Enden existieren, ob ein Schlüssel belegt ist, die Zahl der Verbindungen, Zyklen, der Typ eines als id genannten Endes. Was das Schema ablehnt, lehnt auch der Server ab — nicht umgekehrt.""",
                """Der Ablauf: lokales Schema → `/api/validate` → `/api/patch`. Python (jsonschema ≥ 4.18; in ajv 8 `ajv/dist/2020` mit `strict: false`):""",
                """  v = Draft202012Validator(schema)
  for e in v.iter_errors(patch): print(e.json_path, e.message)""",
            ),
            "en": p(
                """The request: `{"graph": "urn:acme:platform:prod"}` (the copy the data graph holds), `{"ontology": "urn:acme:ontology:platform"}` (the ontology as a data graph would take it), plus `"type": "Service"` for one type's properties alone. The same token as `/api/patch`.""",
                """The document validates `{"nodes": […], "edges": […]}` as `/api/patch` takes them; `$defs/node` and `$defs/edge` work alone too. `types.<T>` holds a new node's properties, required fields included; `relations` an edge's, link rules under `x-rules`; enum labels come as `x-enum-labels`. `x-version` (also in `$id`) is a hash of the schema: it changes exactly when the ontology does (for a data graph: when it takes a new copy). Before a batch send `{"graph": …, "version": "…"}` → `{"unchanged": true}`, or `If-None-Match` → 304.""",
                """The schema checks: a node carries only its own fields; its type is one of the ontology's; its properties fit the type as a merge meets them (nothing required, `null` removes a property); an edge's relation and properties; domain and range — but only for an end named `{"type", "key"}`. ==Whatever needs the graph itself only the server checks:== whether a node is new (then its title and required fields — check those against `types.<T>` yourself), whether nodes and ends exist, identities taken, link counts, cycles, the type of an end given as an id. What the schema refuses the server refuses too — not the other way round.""",
                """The workflow: local schema → `/api/validate` → `/api/patch`. Python (jsonschema ≥ 4.18; in ajv 8, `ajv/dist/2020` with `strict: false`):""",
                """  v = Draft202012Validator(schema)
  for e in v.iter_errors(patch): print(e.json_path, e.message)""",
            ),
        },
        example={
            "ru": p(
                """Ночная синхронизация шлёт в «Платформу — продакшен» сервисы из реестра.""",
                """1. Один раз: `POST /api/schema {"graph": "urn:acme:platform:prod"}`, файл и его `x-version` сохранены.""",
                """2. Перед каждым пакетом — `{"graph": …, "version": "<сохранённая>"}`: `{"unchanged": true}`, файл годится.""",
                """3. Локально схема ловит `"replicas": "12"` (текст вместо целого) и связь `"relation": "depends-on"` — такой связи в онтологии нет. Чинится без единого запроса к графу.""",
                """4. `/api/validate` ловит то, чего схема не видит: slug, который уже занят (`identity-taken`), второй `core/owned-by` (`too-many-links`).""",
                """5. Чистый пакет уходит в `/api/patch` со своим `id` → 200.""",
            ),
            "de": p(
                """Ein nächtlicher Abgleich schreibt Dienste aus einem Register nach «Plattform — Produktion».""",
                """1. Einmal: `POST /api/schema {"graph": "urn:acme:platform:prod"}`, Datei und `x-version` werden aufbewahrt.""",
                """2. Vor jedem Stapel `{"graph": …, "version": "<aufbewahrte>"}`: `{"unchanged": true}`, die Datei gilt noch.""",
                """3. Lokal fängt das Schema `"replicas": "12"` (Text statt Ganzzahl) und `"relation": "depends-on"` — diese Relation hat die Ontologie nicht. Behoben ohne eine einzige Anfrage an den Graphen.""",
                """4. `/api/validate` fängt, was das Schema nicht sieht: einen schon vergebenen slug (`identity-taken`), ein zweites `core/owned-by` (`too-many-links`).""",
                """5. Der saubere Stapel geht mit seiner `id` an `/api/patch` → 200.""",
            ),
            "en": p(
                """A nightly sync writes services from a registry into «Platform — production».""",
                """1. Once: `POST /api/schema {"graph": "urn:acme:platform:prod"}`; the file and its `x-version` are kept.""",
                """2. Before each batch, `{"graph": …, "version": "<kept>"}`: `{"unchanged": true}`, the file still holds.""",
                """3. Locally the schema catches `"replicas": "12"` (text instead of an integer) and `"relation": "depends-on"` — the ontology has no such relation. Fixed without a single request to the graph.""",
                """4. `/api/validate` catches what the schema cannot see: a slug already taken (`identity-taken`), a second `core/owned-by` (`too-many-links`).""",
                """5. The clean batch goes to `/api/patch` with its `id` → 200.""",
            ),
        },
        items=[
            sc(ru=("В патче связь `{\"from\": \"checkout-api\", \"relation\": \"reads\", \"to\": \"order-events\"}`; order-events — «Очередь», а `reads` идёт «Сервис» → «Хранилище». Что скажет локальная проверка по схеме?",
                   ["Отклонит: `reads` ведёт к «Хранилищу», а order-events — «Очередь»",
                    "Пропустит: концы — id, их типов схема не видит",
                    "Отклонит: узла order-events в схеме нет"], 1),
               de=("Im Patch steht die Kante `{\"from\": \"checkout-api\", \"relation\": \"reads\", \"to\": \"order-events\"}`; order-events ist eine «Queue», `reads` läuft «Dienst» → «Datenspeicher». Was sagt die lokale Prüfung gegen das Schema?",
                   ["Abgelehnt: `reads` führt zu einem «Datenspeicher», order-events ist eine «Queue»",
                    "Durchgelassen: Die Enden sind ids, deren Typ es nicht sieht",
                    "Abgelehnt: Das Schema kennt order-events nicht"], 1),
               en=("A patch has the edge `{\"from\": \"checkout-api\", \"relation\": \"reads\", \"to\": \"order-events\"}`; order-events is a Queue, and reads runs Service → Store. What does the local schema check say?",
                   ["Refused: reads leads to a Store, and order-events is a Queue",
                    "Passed: its ends are ids, whose types it cannot see",
                    "Refused: order-events is not a node the schema knows"], 1)),
            sc(ru=("Новый узел типа «Сервис» без обязательного `tier` проверяют по `$defs/node`. Итог?",
                   ["Пройдёт: для merge ничего не обязательно",
                    "Отклонён: `tier` обязателен для каждого типа, реализующего «Эксплуатируемое»",
                    "Отклонён: сам «Сервис» поле `tier` не объявляет, его объявляет интерфейс"], 0),
               de=("Ein neuer Knoten vom Typ «Dienst» ohne das Pflichtfeld `tier` wird gegen `$defs/node` geprüft. Ergebnis?",
                   ["Geht durch: Für einen Merge ist nichts Pflicht",
                    "Abgelehnt: `tier` ist Pflicht für jeden Typ, der «Betrieben» implementiert",
                    "Abgelehnt: «Dienst» selbst deklariert `tier` nicht, das tut die Schnittstelle"], 0),
               en=("A new Service node without the required `tier` is checked against `$defs/node`. The result?",
                   ["Passes: as a merge meets it, nothing is required",
                    "Refused: `tier` is required for every type implementing Operated",
                    "Refused: Service itself declares no `tier`, the interface does"], 0)),
            sc(ru=("Когда меняется `x-version` у схемы графа данных?",
                   ["При каждой записи: голова графа ведь сдвигается",
                    "Раз в сутки, чтобы клиенты регулярно обновлялись",
                    "С онтологией (граф данных — с новой копией)",
                    "Когда сервер перезапускается и заново читает графы"], 2),
               de=("Wann ändert sich die `x-version` des Schemas eines Datengraphen?",
                   ["Bei jeder Schreiboperation, weil der Kopf des Graphen wandert",
                    "Einmal am Tag, damit Clients regelmäßig auffrischen",
                    "Mit der Ontologie (Datengraph: mit neuer Kopie)",
                    "Wenn der Server neu startet und die Graphen neu liest"], 2),
               en=("When does a data graph's schema `x-version` change?",
                   ["On every write, since the graph's head moves",
                    "Once a day, so that clients refresh regularly",
                    "With the ontology (a data graph: on a new copy)",
                    "Whenever the server restarts and rereads its graphs"], 2)),
        ],
    ),

    dict(
        id="validation-practice",
        kind=":procedure",
        requires=["json-schema", "patch-api"],
        source="src-install",
        title={"ru": "Проверка в конвейере",
               "de": "Prüfen in der Pipeline",
               "en": "Validation in a pipeline"},
        definition={
            "ru": "Интеграция проверяет данные до записи: локально по JSON Schema, потом `POST /api/validate`, потом `POST /api/patch`; отказ `422` читают, исправляют и шлют снова с тем же id.",
            "de": "Eine Integration prüft Daten vor dem Schreiben: lokal gegen das JSON Schema, dann `POST /api/validate`, dann `POST /api/patch`; eine `422` wird gelesen, korrigiert und mit derselben id erneut gesendet.",
            "en": "An integration checks data before writing: locally against the JSON Schema, then `POST /api/validate`, then `POST /api/patch`; a `422` is read, fixed and sent again with the same id.",
        },
        explain={
            "ru": ("Конвейер деплоя присылает каждый релиз патчем. Рабочий порядок — четыре шага."
                   "\n\n1. Один раз взять схему: `POST /api/schema {\"graph\": \"urn:acme:platform:prod\"}`. Хранить вместе с `x-version`; перед пакетом слать `\"version\"` — пока онтология не менялась, ответ `{\"unchanged\": true, …}`.\n"
                   "2. Проверить локально любым валидатором draft 2020-12. Он ловит форму, типы, виды полей, границы, шаблоны, enum, а для концов вида `{\"type\", \"key\"}` — ещё домен и диапазон связи.\n"
                   "3. `POST /api/validate` с патчем как есть (`id` и `mode` принимаются; `base`, `remove`, `set`, `create` — нет). Сервер прогоняет ту же проверку, что и запись, и отвечает о КАЖДОЙ проблеме каждого элемента — включая то, что знает только граф: новый ли узел (тогда нужны `title` и обязательные поля), существуют ли концы, занята ли идентичность, максимум связей, цикл. Недобор минимума связей приходит в `gaps` и отказом не считается.\n"
                   "4. `POST /api/patch`."
                   "\n\nОтвет `422` называет несоответствия: `{\"error\": \"property-misfit\", \"detail\": [[id узла, тип, {поле: [причины]}]], \"event\": ваш id}`. Ничего не сохранено, поэтому ==после исправления шлите с тем же `id`==: он свободен, и потерянный ответ потом всё равно узнается. В очереди `422`, `400`, `409 id-reused` и `410` идут в очередь недоставленных — повтор не поможет; `5xx` и сетевые ошибки повторяют."),
            "de": ("Eine Deploy-Pipeline schickt jedes Release als Patch. Der Ablauf hat vier Schritte."
                   "\n\n1. Einmal das Schema holen: `POST /api/schema {\"graph\": \"urn:acme:platform:prod\"}`. Mit seiner `x-version` aufbewahren; vor einem Stapel `\"version\"` senden — solange die Ontologie gleich ist, kommt `{\"unchanged\": true, …}`.\n"
                   "2. Lokal prüfen, mit jedem Validator für Draft 2020-12. Er fängt die Form, Typen, Feldarten, Grenzen, Muster, Enums und für Enden der Form `{\"type\", \"key\"}` auch Domain und Range der Beziehung.\n"
                   "3. `POST /api/validate` mit dem Patch, wie er ist (`id` und `mode` werden angenommen; `base`, `remove`, `set`, `create` nicht). Der Server führt dieselbe Prüfung aus wie ein Schreibvorgang und meldet JEDES Problem jedes Elements — auch was nur der Graph weiß: ist der Knoten neu (dann braucht er `title` und die Pflichtfelder), gibt es die Enden, ist eine Identität vergeben, ein Verknüpfungsmaximum, ein Zyklus. Ein nicht erreichtes Minimum kommt in `gaps` und ist keine Ablehnung.\n"
                   "4. `POST /api/patch`."
                   "\n\nEine `422` nennt die Abweichungen: `{\"error\": \"property-misfit\", \"detail\": [[Knoten-id, Typ, {Feld: [Gründe]}]], \"event\": Ihre id}`. Nichts wurde gespeichert, darum ==nach der Korrektur mit derselben `id` senden==: sie ist frei, und eine später verlorene Antwort wird trotzdem erkannt. In einer Queue gehen `422`, `400`, `409 id-reused` und `410` in die Dead-Letter-Queue — Wiederholen hilft nicht; `5xx` und Netzfehler werden wiederholt."),
            "en": ("A deploy pipeline sends each release as a patch. The workflow has four steps."
                   "\n\n1. Fetch the schema once: `POST /api/schema {\"graph\": \"urn:acme:platform:prod\"}`. Keep it with its `x-version`; before a batch send `\"version\"` — while the ontology is unchanged the answer is `{\"unchanged\": true, …}`.\n"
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

    dict(
        id="use-changesets",
        kind=":procedure",
        requires=["use-tokens"],
        source="src-install",
        title={"ru": "Changesets: текст об изменениях из CI",
               "de": "Changesets: Text über Änderungen aus der CI",
               "en": "Changesets: text about changes from CI"},
        definition={
            "ru": "Changeset — текст (слитый PR, задача, заметка к релизу), который CI или трекер присылает в POST "
                  "/api/changesets для одного графа, названного в шапке. Сам он ничего не меняет: люди берут его в "
                  "приложении, и ассистент читает его против графа.",
            "de": "Ein Changeset ist Text (ein gemergter PR, ein Ticket, eine Release-Notiz), den die CI oder ein "
                  "Tracker an POST /api/changesets für einen Graphen schickt, der im Kopf genannt ist. Er selbst "
                  "ändert nichts: Menschen nehmen ihn in der App auf, und der Assistent liest ihn gegen den Graphen.",
            "en": "A changeset is text (a merged PR, a ticket, a release note) that CI or a tracker posts to POST "
                  "/api/changesets for one graph, named in its front matter. It changes nothing by itself: people "
                  "pick it up in the app, and the assistant reads it against the graph.",
        },
        explain={
            "ru": "Как система присылает changeset и что происходит дальше."
                  "\n\n"
                  "1. Напишите текст с шапкой. Обязательна только строка graph: — URN графа, который есть на сервере. "
                  "id: — имя changeset (иначе сервер даст своё, cs-…); title: — то, что увидят люди (иначе первый "
                  "заголовок текста, иначе id); source: — ссылка обратно.\n\n" + CS_FILE("ru") + "\n\n"
                  "2. Пошлите файл телом запроса (заголовок Authorization — только когда задан токен). Ответ — 201 с "
                  "id, графом и заголовком:\n\n" + CS_CURL("ru") + "\n\n"
                  "3. Отказы: 400 — нет шапки, нет graph: или такого графа нет на сервере; 409 — такой id уже "
                  "присылали; 413 — больше 200 КБ."
                  "\n\n"
                  "==Дверь живёт по тому же правилу, что API и MCP: открыта, пока не задан [:changesets :token] "
                  "(CHANGESETS_TOKEN); задали — нужен Authorization: Bearer <token>, без него 401.== [:changesets "
                  ":open] (CHANGESETS_OPEN) false требует токен всегда (без токена приём выключен, 404); true "
                  "оставляет приём открытым и при токене."
                  "\n\n"
                  "Что потом видят люди: на карте открытого графа появляется «Изменений: 1»; автор выбирает changeset "
                  "в разделе «Изменения» меню, и ассистент читает его против графа — новое, правки и удаления приходят "
                  "карточками, и граф не меняется, пока человек не примет карточку. Взятый changeset записывается в "
                  "граф источником changeset:<id> и уходит из списка ожидающих."
                  "\n\n"
                  "Осторожно: под тем же id changeset не заменить — исправленный текст присылайте с новым id.",
            "de": "Wie ein System ein Changeset schickt und was danach geschieht."
                  "\n\n"
                  "1. Schreiben Sie den Text mit einem Kopf. Pflicht ist nur die Zeile graph: — die URN eines Graphen, "
                  "den der Server hält. id: benennt das Changeset (sonst vergibt der Server eine, cs-…); title: sehen "
                  "die Menschen (sonst die erste Überschrift des Textes, sonst die id); source: verweist zurück.\n\n" +
                  CS_FILE("de") + "\n\n"
                  "2. Schicken Sie die Datei als Body (den Kopf Authorization nur, wenn ein Token gesetzt ist). Die "
                  "Antwort ist 201 mit id, Graph und Titel:\n\n" + CS_CURL("de") + "\n\n"
                  "3. Ablehnungen: 400 — kein Kopf, kein graph: oder einen solchen Graphen gibt es auf dem Server "
                  "nicht; 409 — diese id kam schon; 413 — mehr als 200 KB."
                  "\n\n"
                  "==Die Tür folgt derselben Regel wie API und MCP: offen, solange kein [:changesets :token] "
                  "(CHANGESETS_TOKEN) gesetzt ist; ist es gesetzt, braucht es Authorization: Bearer <token>, ohne "
                  "kommt 401.== [:changesets :open] (CHANGESETS_OPEN) false verlangt das Token immer (ohne Token ist "
                  "die Annahme aus, 404); true lässt sie auch mit Token offen."
                  "\n\n"
                  "Was die Menschen dann sehen: Auf der Karte des offenen Graphen erscheint «Änderungen: 1»; eine "
                  "Autorin wählt das Changeset im Abschnitt «Änderungen» des Menüs, und der Assistent liest es gegen "
                  "den Graphen — Neues, Korrekturen und Entfernungen kommen als Karten, und der Graph ändert sich "
                  "erst, wenn ein Mensch eine Karte annimmt. Ein aufgenommenes Changeset steht danach als Quelle "
                  "changeset:<id> im Graphen und verschwindet aus der Liste der wartenden."
                  "\n\n"
                  "Achtung: Unter derselben id lässt sich ein Changeset nicht ersetzen — einen korrigierten Text "
                  "schicken Sie mit einer neuen id.",
            "en": "How a system posts a changeset, and what happens next."
                  "\n\n"
                  "1. Write the text with a front matter. Only the graph: line is required — the URN of a graph the "
                  "server holds. id: names the changeset (else the server makes one, cs-…); title: is what people see "
                  "(else the text's first heading, else the id); source: links back.\n\n" + CS_FILE("en") + "\n\n"
                  "2. Post the file as the request body (the Authorization header only once a token is set). The "
                  "answer is 201 with the id, the graph and the title:\n\n" + CS_CURL("en") + "\n\n"
                  "3. Refusals: 400 — no front matter, no graph: line, or no such graph on the server; 409 — that id "
                  "was posted before; 413 — over 200 KB."
                  "\n\n"
                  "==The door follows the same rule as the API and MCP: open while no [:changesets :token] "
                  "(CHANGESETS_TOKEN) is set; once it is, a post needs Authorization: Bearer <token> — 401 "
                  "without.== [:changesets :open] (CHANGESETS_OPEN) false asks for the token always (posting is off "
                  "without one, 404); true keeps posting open even with a token."
                  "\n\n"
                  "What people then see: the open graph's map shows “Changesets: 1”; an author picks the changeset in "
                  "the menu's “Changesets” section, and the assistant reads it against the graph — new things, edits "
                  "and removals come as cards, and the graph does not change until a person accepts one. A picked "
                  "changeset is recorded in the graph as the source changeset:<id> and leaves the pending list."
                  "\n\n"
                  "Pitfall: a changeset cannot be replaced under the same id — post the corrected text with a new id.",
        },
        example={
            "ru": "После слияния PR 311 CI присылает PLAT-311 (выше).\n"
                  "1. Токен ещё не задан — заголовок не нужен, сервер отвечает 201. Оператор вписывает "
                  ":changesets {:token \"tok-ci\"} в config.edn и отдаёт токен CI; через 10 секунд запрос без него "
                  "получает 401.\n"
                  "2. Задачу CI перезапустили, PLAT-311 пришёл снова → 409 «changeset PLAT-311 exists»: первый уже на "
                  "месте, задача считает 409 успехом.\n"
                  "3. В приложении на «Платформе — продакшен» видно «Изменений: 1». Автор берёт его и принимает "
                  "карточки: связь «API оформления заказа —вызывает→ Скоринг мошенничества» и новое определение "
                  "Скоринга мошенничества.",
            "de": "Nach dem Merge von PR 311 schickt die CI PLAT-311 (oben).\n"
                  "1. Noch ist kein Token gesetzt — kein Kopf nötig, der Server antwortet 201. Der Betreiber trägt "
                  ":changesets {:token \"tok-ci\"} in config.edn ein und gibt der CI das Token; nach 10 Sekunden "
                  "bekommt eine Anfrage ohne es 401.\n"
                  "2. Der CI-Job läuft erneut, PLAT-311 kommt noch einmal → 409 „changeset PLAT-311 exists“: das "
                  "erste ist schon da, der Job wertet 409 als Erfolg.\n"
                  "3. In der App zeigt «Plattform — Produktion» «Änderungen: 1». Eine Autorin nimmt es auf und nimmt "
                  "die Karten an: die Verknüpfung «Checkout-API —ruft auf→ Betrugsbewertung» und die neue Definition "
                  "der Betrugsbewertung.",
            "en": "After PR 311 is merged, CI posts PLAT-311 (above).\n"
                  "1. No token is set yet — no header needed, the server answers 201. The operator adds "
                  ":changesets {:token \"tok-ci\"} to config.edn and gives CI the token; ten seconds later a post "
                  "without it gets 401.\n"
                  "2. The CI job is rerun and posts PLAT-311 again → 409 “changeset PLAT-311 exists”: the first one is "
                  "there, and the job counts 409 as done.\n"
                  "3. In the app, “Platform — production” shows “Changesets: 1”. An author picks it and accepts the "
                  "cards: the link “Checkout API —calls→ Fraud scoring” and Fraud scoring's new definition.",
        },
        items=[
            sc(ru=("CI присылает changeset без строки graph: в шапке. Что ответит сервер?",
                   ["Сохранит его для последнего открытого графа",
                    "400: шапка должна назвать граф",
                    "Сохранит без графа, автор выберет граф сам",
                    "201, и ассистент сразу его прочтёт"], 1),
               de=("Die CI schickt ein Changeset ohne die Zeile graph: im Kopf. Was antwortet der Server?",
                   ["Er speichert es für den zuletzt geöffneten Graphen",
                    "400: der Kopf muss den Graphen nennen",
                    "Er speichert es ohne Graphen, die Autorin wählt selbst",
                    "201, und der Assistent liest es sofort"], 1),
               en=("CI posts a changeset with no graph: line in its front matter. What does the server answer?",
                   ["It stores it for the graph opened last",
                    "400: the front matter must name the graph",
                    "It stores it without a graph; the author picks one",
                    "201, and the assistant reads it at once"], 1)),
            sc(ru=("[:changesets :token] и [:changesets :open] не заданы. CI шлёт changeset без заголовка Authorization. "
                   "Ответ?",
                   ["201: приём открыт, пока токен не задан",
                    "401: changeset всегда требует токен",
                    "404: без токена приём выключен",
                    "403: здесь подходит только токен API"], 0),
               de=("[:changesets :token] und [:changesets :open] sind nicht gesetzt. Die CI schickt ein Changeset ohne "
                   "Authorization-Kopf. Die Antwort?",
                   ["201: die Annahme ist offen, bis ein Token gesetzt ist",
                    "401: ein Changeset braucht immer ein Token",
                    "404: ohne Token ist die Annahme aus",
                    "403: hier gilt nur das API-Token"], 0),
               en=("Neither [:changesets :token] nor [:changesets :open] is set. CI posts a changeset with no "
                   "Authorization header. The answer?",
                   ["201: posting is open until a token is set",
                    "401: a changeset always needs a token",
                    "404: posting is off without a token",
                    "403: only the API token works here"], 0)),
            sc(ru=("CI получила 201 на changeset. Что изменилось в графе?",
                   ["Пока ничего: он ждёт, пока человек его возьмёт и примет карточки",
                    "Правки уже применены, люди могут их отменить",
                    "Ассистент уже применил то, что прочёл",
                    "Новые узлы уже стоят на карте"], 0),
               de=("Die CI hat auf ein Changeset 201 bekommen. Was hat sich im Graphen geändert?",
                   ["Noch nichts: es wartet, bis ein Mensch es aufnimmt und Karten annimmt",
                    "Die Korrekturen sind angewendet, Menschen können sie rückgängig machen",
                    "Der Assistent hat schon angewendet, was er gelesen hat",
                    "Neue Knoten stehen schon auf der Karte"], 0),
               en=("CI got 201 for a changeset. What has changed in the graph?",
                   ["Nothing yet: it waits until a person picks it up and accepts cards",
                    "Its edits are applied; people can undo them",
                    "The assistant has applied what it read",
                    "New nodes are already on the map"], 0)),
        ],
    ),

    dict(
        id="mcp",
        kind=":definition",
        requires=[],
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
                   "\n\nstdio-сервер (`make mcp`, затем `node out/mcp.js /path/to/log.edn [--sources папка]`) в checkout исходников читает один экспортированный log.edn («Скачать копию (можно загрузить обратно)» за «⋯» в строке графа на странице «Графы»): только инструменты чтения, записи нет вовсе; с `--sources` добавляются `read-source` и `search-sources`."),
            "de": ("`POST /api/mcp` ist MCP über HTTP: JSON-RPC, beantwortet als einfaches JSON (kein Ereignisstrom, `GET` ergibt 405)."
                   "\n\n"
                   '  claude mcp add --transport http loretile https://your-host/api/mcp --header "Authorization: Bearer <token>"'
                   "\n\nSolange kein `[:mcp :token]` (oder `[:mcp :clients]`) gesetzt ist, steht der Eingang jedem offen, der den Server erreicht; ist einer gesetzt, braucht es den Bearer (`[:mcp :open] false` verlangt ihn immer). Lesewerkzeuge: zuerst `list-graphs`, dann auf der URN eines Graphen `describe-ontology` — ==rufen Sie es zuerst auf: Typen, Beziehungen, die Felder jedes Typs und was davon Pflicht ist== —, dann `search-nodes`, `open-node`, `list-nodes`, `list-edges`, `find-cycles`, `check-model`, `check-cqs`, `validate-json`, `get-schema`, zum Durchlaufen `expand-node`, `find-paths`, `select-nodes` und die angehefteten Ansichten `list-views`, `open-view`."
                   "\n\nDie Schreibwerkzeuge `change` (ein Patch: Knoten, Kanten, Entfernungen) und `create-graph` gibt es nur mit `[:mcp :writes] true`. Ein Schreibvorgang ist ein `change` durch denselben Guard wie jede Bearbeitung; Autor ist «mcp» oder der Name des Agenten aus `[:mcp :clients]`; jeder Aufruf bekommt eine eigene Anfrage-id. Erfolg: «Stored in urn:…: the graph has N events.» Ablehnung: «Refused, nothing stored: property-misfit …» mit Details."
                   "\n\nDer stdio-Server (`make mcp`, dann `node out/mcp.js /path/to/log.edn [--sources Ordner]`) liest in einem Quell-Checkout ein exportiertes log.edn («Kopie herunterladen (lässt sich wieder laden)» hinter «⋯» in der Zeile des Graphen auf der Seite «Graphen»): nur Lesewerkzeuge, gar kein Schreiben; mit `--sources` kommen `read-source` und `search-sources` hinzu."),
            "en": ("`POST /api/mcp` is MCP over HTTP: JSON-RPC answered in plain JSON (no event stream; `GET` is 405)."
                   "\n\n"
                   '  claude mcp add --transport http loretile https://your-host/api/mcp --header "Authorization: Bearer <token>"'
                   "\n\nWhile no `[:mcp :token]` (or `[:mcp :clients]`) is set, it is open to anyone who reaches the server; set one and the Bearer is required (`[:mcp :open] false` asks for it always). Read tools: `list-graphs` first, then on a graph's URN `describe-ontology` — ==call it first: types, relations, every type's fields and which are required== — then `search-nodes`, `open-node`, `list-nodes`, `list-edges`, `find-cycles`, `check-model`, `check-cqs`, `validate-json`, `get-schema`, traversal with `expand-node`, `find-paths`, `select-nodes`, and the pinned views `list-views`, `open-view`."
                   "\n\nThe write tools `change` (a patch: nodes, edges, removals) and `create-graph` are offered only with `[:mcp :writes] true`. A write is a `change` through the same guard as any edit, recorded as “mcp” or the agent's name from `[:mcp :clients]`; each call gets a request id of its own. Stored: “Stored in urn:…: the graph has N events.” Refused: “Refused, nothing stored: property-misfit …” with the detail."
                   "\n\nThe stdio server (`make mcp`, then `node out/mcp.js /path/to/log.edn [--sources folder]`) in a source checkout reads one exported log.edn (“Download a copy (can be loaded back)” behind “⋯” in the graph's row on the Graphs page): read tools only, no write tool at all; with `--sources` it adds `read-source` and `search-sources`."),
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
                    "Запись только в графах онтологий, чтение везде"], 1),
               de=("Der Betreiber hat `[:mcp :token]` gesetzt, `[:mcp :writes]` aber nicht angerührt. Was sieht der Agent in der Werkzeugliste?",
                   ["Alle Werkzeuge; Schreiben scheitert beim Aufruf",
                    "Nur Lesen; weder `change` noch `create-graph`",
                    "Nichts, bis Schreiben eingeschaltet ist",
                    "Schreiben nur in Ontologie-Graphen"], 1),
               en=("The operator set `[:mcp :token]` and left `[:mcp :writes]` alone. What does the agent see in its tool list?",
                   ["Every tool; a write is refused when it is called",
                    "Read tools only; no `change`, no `create-graph`",
                    "Nothing until writes are turned on",
                    "Writes in ontology graphs only"], 1)),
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

    dict(
        id="turtle-import",
        kind=":procedure",
        requires=[],
        source="src-readme",
        title={"ru": "Онтология из другого редактора: импорт Turtle",
               "de": "Eine Ontologie aus einem anderen Editor: Turtle-Import",
               "en": "An ontology from another editor: Turtle import"},
        definition={
            "ru": "Редакторы онтологий — Protégé, TopBraid, VocBench — сохраняют онтологию в Turtle (.ttl). Приложенный в ассистенте, такой файл становится типами и связями, предложенными карточками в графе онтологии. Вместе с экспортом в RDF (следующая тема) это путь, которым онтологии и графы ходят между Loretile и другими инструментами.",
            "de": "Ontologie-Editoren — Protégé, TopBraid, VocBench — speichern eine Ontologie als Turtle (.ttl). Im Assistenten angehängt, wird eine solche Datei zu Typen und Relationen, als Karten in einem Ontologie-Graphen vorgeschlagen. Zusammen mit dem RDF-Export (nächstes Thema) ist das der Weg, auf dem Ontologien und Graphen zwischen Loretile und anderen Werkzeugen wandern.",
            "en": "Ontology editors — Protégé, TopBraid, VocBench — save an ontology as Turtle (.ttl). Attached in the assistant, such a file becomes types and relations proposed as cards in an ontology graph. Together with the RDF export (the next topic), this is how ontologies and graphs travel between Loretile and other tools.",
        },
        explain={
            "ru": p(
                """Сохраните онтологию в Turtle (RDF/XML не читается — только Turtle) и приложите файл в ассистенте. В графе онтологии он читается сразу. Везде ещё — в графе данных, в пустом графе, на странице «Графы» — ассистент сначала спросит «Что сделать с «platform.ttl»?», и уже выбрано «Извлечь из него онтологию»: «Продолжить» создаёт новый граф онтологии, названный по файлу, и читает файл туда (в пустом графе вариант зовётся «Свою онтологию из этого документа»: онтология называется по графу, и сам граф встаёт на неё). ИИ-модель не участвует: файл разбирает парсер, типы и связи приходят карточками — «Предложено типов: 6, связей: 9. Примите нужные — связь приводит свои типы с собой.»""",
                """Что читается: классы (`owl:Class`, `rdfs:Class`) → типы; `owl:ObjectProperty` и `rdf:Property`, чей диапазон — класс из файла → связи; подпись — `rdfs:label` / `skos:prefLabel` на языке приложения, потом английская, потом без тега, иначе локальное имя словами; описание — `rdfs:comment` / `skos:definition` / `dcterms:description`; концы — `rdfs:domain` / `rdfs:range` (и именованные классы `owl:unionOf`; `owl:Thing` или ничего — любой тип); `owl:inverseOf` даёт одну связь с подписью обратного направления; `owl:TransitiveProperty` → ацикличная. Id — слаги локальных имён (`OrderLine` → `order-line`), зарезервированный id переименован (`implements` → `implements-x`).""",
                """Чего нет: свойств данных (`owl:DatatypeProperty`), свойств-аннотаций, индивидов, понятий SKOS, ограничений OWL — импорт их считает и оставляет за бортом. ==Объявления полей, ключи и правила связей из файла не приходят: их добавляют в графе онтологии после импорта.== Связь без области или диапазона не соединяет два типа и карточкой не становится. Сломанный файл отклоняется словами.""",
            ),
            "de": p(
                """Speichern Sie die Ontologie als Turtle (RDF/XML wird nicht gelesen — nur Turtle) und hängen Sie die Datei im Assistenten an. In einem Ontologie-Graphen wird sie sofort gelesen. Überall sonst — in einem Datengraphen, einem leeren Graphen, auf der Seite «Graphen» — fragt der Assistent zuerst „Was soll mit „platform.ttl“ geschehen?“, und «Eine Ontologie daraus gewinnen» ist schon gewählt: «Weiter» legt einen neuen Ontologie-Graphen an, nach der Datei benannt, und liest die Datei dort hinein (in einem leeren Graphen heißt die Wahl «Ihre eigene Ontologie aus diesem Dokument»: die Ontologie wird nach dem Graphen benannt, und der Graph selbst kommt darauf). Kein KI-Modell ist beteiligt: Ein Parser liest die Datei, Typen und Relationen kommen als Karten — «Vorgeschlagen: 6 Typen, 9 Beziehungen. Nehmen Sie an, was passt — eine Beziehung bringt ihre Typen mit.»""",
                """Was gelesen wird: Klassen (`owl:Class`, `rdfs:Class`) → Typen; `owl:ObjectProperty` und eine `rdf:Property`, deren Wertebereich eine Klasse der Datei ist → Relationen; das Label aus `rdfs:label` / `skos:prefLabel` in der Sprache der App, dann Englisch, dann ohne Tag, sonst der lokale Name in Worten; die Beschreibung aus `rdfs:comment` / `skos:definition` / `dcterms:description`; die Enden aus `rdfs:domain` / `rdfs:range` (auch die benannten Klassen eines `owl:unionOf`; `owl:Thing` oder nichts heißt: jeder Typ); `owl:inverseOf` ergibt eine Relation mit dem Label der Gegenrichtung; `owl:TransitiveProperty` → azyklisch. Ids sind Slugs der lokalen Namen (`OrderLine` → `order-line`), eine reservierte id wird umbenannt (`implements` → `implements-x`).""",
                """Was nicht: Dateneigenschaften (`owl:DatatypeProperty`), Annotationseigenschaften, Individuen, SKOS-Konzepte, OWL-Restriktionen — der Import zählt sie und lässt sie weg. ==Felddeklarationen, Schlüssel und Verbindungsregeln kommen nicht aus der Datei: Sie ergänzen sie nach dem Import im Ontologie-Graphen.== Eine Relation ohne Domäne oder Wertebereich verbindet keine zwei Typen und wird keine Karte. Eine kaputte Datei wird mit Worten abgelehnt.""",
            ),
            "en": p(
                """Save the ontology as Turtle (RDF/XML is not read — Turtle only) and attach the file in the assistant. In an ontology graph it is read at once. Anywhere else — a data graph, an empty graph, the “Graphs” page — the assistant first asks “What should I do with "platform.ttl"?”, with “Extract an ontology from it” already chosen: “Continue” makes a new ontology graph named after the file and reads the file there (in an empty graph the choice is “Your own ontology from this document”: the ontology is named after the graph, and the graph itself is put on it). No AI model is involved: a parser reads the file, and the types and relations come as cards — “Proposed: 6 types, 9 relations. Accept what fits — a relation brings its types along.”""",
                """What is read: classes (`owl:Class`, `rdfs:Class`) → types; `owl:ObjectProperty`, and an `rdf:Property` whose range is a class of the file → relations; the label from `rdfs:label` / `skos:prefLabel` in the app's language, then English, then untagged, else the local name in words; the description from `rdfs:comment` / `skos:definition` / `dcterms:description`; the ends from `rdfs:domain` / `rdfs:range` (also the named classes of an `owl:unionOf`; `owl:Thing` or nothing means any type); `owl:inverseOf` makes one relation carrying the other direction's label; `owl:TransitiveProperty` → acyclic. Ids are slugs of the local names (`OrderLine` → `order-line`); a reserved id is renamed (`implements` → `implements-x`).""",
                """What is not: data properties (`owl:DatatypeProperty`), annotation properties, individuals, SKOS concepts, OWL restrictions — the import counts them and leaves them out. ==Field declarations, identities and link rules do not come from the file: you add them in the ontology graph after the import.== A relation with no domain or no range joins no two types and does not become a card. A broken file is refused in words.""",
            ),
        },
        example={
            "ru": p(
                """Фрагмент `platform.ttl`:""",
                """  :Service a owl:Class ; rdfs:label "Service"@en , "Сервис"@ru .
  :Team a owl:Class .
  :ownedBy a owl:ObjectProperty ; rdfs:domain :Service ; rdfs:range :Team .
  :replicas a owl:DatatypeProperty ; rdfs:domain :Service .""",
                """1. Открываем граф онтологии «Онтология платформы», прикладываем файл в ассистенте. Приложение по-русски — тип называется «Сервис»; у `:Team` подписи нет — «team».""",
                """2. Карточки: типы service и team, связь owned-by («owned by» — локальное имя словами). `replicas` карточкой не стал: это свойство данных.""",
                """3. Принимаем только owned-by — она приводит с собой оба типа одним изменением.""",
                """4. Поле `replicas` (целое, 1–200) объявляем у типа уже в графе онтологии.""",
            ),
            "de": p(
                """Ein Ausschnitt aus `platform.ttl`:""",
                """  :Service a owl:Class ; rdfs:label "Service"@en , "Dienst"@de .
  :Team a owl:Class .
  :ownedBy a owl:ObjectProperty ; rdfs:domain :Service ; rdfs:range :Team .
  :replicas a owl:DatatypeProperty ; rdfs:domain :Service .""",
                """1. Wir öffnen den Ontologie-Graphen «Plattformontologie» und hängen die Datei im Assistenten an. Die App ist auf Deutsch — der Typ heißt «Dienst»; `:Team` hat kein Label — «team».""",
                """2. Die Karten: Typen service und team, Relation owned-by («owned by» — der lokale Name in Worten). `replicas` wurde keine Karte: Es ist eine Dateneigenschaft.""",
                """3. Wir nehmen nur owned-by an — sie bringt beide Typen in einer Änderung mit.""",
                """4. Das Feld `replicas` (ganzzahlig, 1–200) deklarieren wir danach am Typ im Ontologie-Graphen.""",
            ),
            "en": p(
                """A piece of `platform.ttl`:""",
                """  :Service a owl:Class ; rdfs:label "Service"@en , "Dienst"@de .
  :Team a owl:Class .
  :ownedBy a owl:ObjectProperty ; rdfs:domain :Service ; rdfs:range :Team .
  :replicas a owl:DatatypeProperty ; rdfs:domain :Service .""",
                """1. We open the ontology graph «Platform ontology» and attach the file in the assistant. The app is in English — the type is called “Service”; Team has no label — “team”.""",
                """2. The cards: types service and team, relation owned-by (“owned by” — the local name in words). `replicas` did not become a card: it is a data property.""",
                """3. We accept only owned-by — it brings both types along in one change.""",
                """4. The field `replicas` (integer, 1–200) we then declare on the type in the ontology graph.""",
            ),
        },
        items=[
            sc(ru=("В файле `:replicas a owl:DatatypeProperty ; rdfs:domain :Service .` Что получится после импорта?",
                   ["Поле replicas у типа Service — из rdfs:domain",
                    "Ничего: свойство данных пропущено, поле объявляют сами",
                    "Связь replicas от Service к любому типу, раз диапазона нет"], 1),
               de=("In der Datei steht `:replicas a owl:DatatypeProperty ; rdfs:domain :Service .` Was entsteht beim Import?",
                   ["Ein Feld replicas am Typ Service — aus rdfs:domain",
                    "Nichts: Dateneigenschaften fallen weg, das Feld deklarieren Sie selbst",
                    "Eine Relation replicas von Service zu jedem Typ, da kein Wertebereich da ist"], 1),
               en=("The file has `:replicas a owl:DatatypeProperty ; rdfs:domain :Service .` What does the import make of it?",
                   ["A field replicas on the type Service, from its rdfs:domain",
                    "Nothing: a data property is left out; declare the field yourself",
                    "A relation replicas from Service to any type, as it has no range"], 1)),
            sc(ru=("`:dependsOn a owl:ObjectProperty .` — без области и диапазона. Что будет?",
                   ["Карточка связи «от любого типа к любому»",
                    "Импорт отклонит весь файл как неполный",
                    "Карточки не будет: связь не соединяет типов"], 2),
               de=("`:dependsOn a owl:ObjectProperty .` — ohne Domäne und Wertebereich. Was passiert?",
                   ["Eine Relationskarte «von jedem Typ zu jedem Typ»",
                    "Der Import lehnt die ganze Datei als unvollständig ab",
                    "Keine Karte: Sie verbindet keine zwei Typen"], 2),
               en=("`:dependsOn a owl:ObjectProperty .` — no domain, no range. What happens?",
                   ["A relation card “from any type to any type”",
                    "The import refuses the whole file as incomplete",
                    "No card: it joins no two types"], 2)),
            sc(ru=("Вы прикладываете .ttl в ассистенте, пока открыт граф онтологии. Что происходит?",
                   ["Его читает парсер, без ИИ-модели; потом карточки",
                    "ИИ-модель читает файл по частям и предлагает карточки",
                    "Типы и связи записываются сразу, без карточек"], 0),
               de=("Sie hängen eine .ttl im Assistenten an, während ein Ontologie-Graph offen ist. Was passiert?",
                   ["Ein Parser liest sie, ohne KI-Modell; dann Karten",
                    "Das KI-Modell liest die Datei in Teilen und schlägt Karten vor",
                    "Typen und Relationen werden sofort geschrieben, ohne Karten"], 0),
               en=("You attach a .ttl in the assistant while an ontology graph is open. What happens?",
                   ["A parser reads it, no AI model; cards follow",
                    "The AI model reads the file part by part and proposes cards",
                    "Types and relations are written at once, without cards"], 0)),
        ],
    ),

    dict(
        id="rdf-export",
        kind=":fact",
        requires=[],
        source="src-readme",
        title={"ru": "Экспорт графа в RDF", "de": "Einen Graphen als RDF exportieren", "en": "Exporting a graph as RDF"},
        definition={
            "ru": "Любой граф можно скачать одним документом Turtle (`graph.ttl`) для RDF-хранилища, редактора онтологий или других инструментов вашей организации: онтология — как OWL, узлы и связи — как тройки. Это путь только наружу: своим форматом Loretile RDF не делает.",
            "de": "Jeder Graph lässt sich als ein Turtle-Dokument (`graph.ttl`) für einen RDF-Store, einen Ontologie-Editor oder andere Werkzeuge Ihrer Organisation herunterladen: die Ontologie als OWL, Knoten und Kanten als Tripel. Ein Weg nur hinaus — Loretile macht RDF nicht zu seinem Format.",
            "en": "Any graph can be downloaded as one Turtle document (`graph.ttl`) for an RDF store, an ontology editor or your organisation's other tools: its ontology as OWL, its nodes and edges as triples. A way out only — Loretile never makes RDF its own format.",
        },
        explain={
            "ru": p(
                """На странице «Графы» у графа, который вы уже открывали, за «⋯» есть «Для других программ (RDF/Turtle)». IRI графа — URN из его id: `urn:loretile:<id в процентной кодировке>/`; ничто не притворяется размещённым в сети. Файл берёт любой читатель Turtle — RDF-хранилище, Protégé, TopBraid.""",
                """Что пишется: сам граф (`lt:Graph`, `dcterms:title`, владелец); онтология как `owl:Ontology`, каждый тип — `owl:Class` (подпись, `rdfs:comment` из описания), каждая связь — `owl:ObjectProperty` (подпись с языковым тегом, `lt:inverseLabel`, `rdfs:domain` / `rdfs:range`, класс-объединение для нескольких типов, `owl:SymmetricProperty`, `lt:acyclic`); вопросы компетенции — `lt:CompetencyQuestion` со своим шаблоном; источники; каждый ПРИНЯТЫЙ узел — с классом своего типа, `rdfs:label`, `skos:definition`, свободными свойствами под `vp:`, материалом `lt:material`, `prov:wasDerivedFrom`, `lt:stale`, `owl:deprecated`, `dcterms:creator`, `dcterms:modified`; каждая связь — тройка, а связь со свойствами или выведенная ИИ-моделью — ещё и `rdf:Statement` о ней (`lt:inferred`, `lt:justification`).""",
                """==Объявления полей в экспорт не попадают: типы — голые классы, без типов значений, интерфейсов, ключей и правил связей; значения свойств — текстовые литералы с языковым тегом графа (12 становится "12"@ru).== Предложения не выгружаются. Если инструментам нужны сами объявления — для этого `POST /api/schema`.""",
            ),
            "de": p(
                """Auf der Seite «Graphen» steht bei einem Graphen, den Sie schon geöffnet haben, hinter «⋯» «Für andere Programme (RDF/Turtle)». Die IRI des Graphen ist eine URN aus seiner id: `urn:loretile:<id, prozentkodiert>/`; nichts gibt vor, irgendwo gehostet zu sein. Die Datei nimmt jeder Turtle-Leser — ein RDF-Store, Protégé, TopBraid.""",
                """Was geschrieben wird: der Graph selbst (`lt:Graph`, `dcterms:title`, Eigentümer); die Ontologie als `owl:Ontology`, jeder Typ als `owl:Class` (Label, `rdfs:comment` aus der Beschreibung), jede Relation als `owl:ObjectProperty` (Label mit Sprach-Tag, `lt:inverseLabel`, `rdfs:domain` / `rdfs:range`, eine Vereinigungsklasse bei mehreren Typen, `owl:SymmetricProperty`, `lt:acyclic`); Kompetenzfragen als `lt:CompetencyQuestion` mit ihrem Muster; Quellen; jeder ANGENOMMENE Knoten mit der Klasse seines Typs, `rdfs:label`, `skos:definition`, freien Eigenschaften unter `vp:`, Material als `lt:material`, `prov:wasDerivedFrom`, `lt:stale`, `owl:deprecated`, `dcterms:creator`, `dcterms:modified`; jede Kante als Tripel, und eine Kante mit Eigenschaften oder vom KI-Modell erschlossen zusätzlich als `rdf:Statement` über sie (`lt:inferred`, `lt:justification`).""",
                """==Felddeklarationen kommen nicht in den Export: Typen sind nackte Klassen, ohne Werttypen, Schnittstellen, Schlüssel und Verbindungsregeln; Eigenschaftswerte sind Textliterale mit Sprach-Tag (aus 12 wird "12"@de).== Vorschläge werden nicht exportiert. Brauchen Ihre Werkzeuge die Deklarationen selbst, ist `POST /api/schema` der Weg.""",
            ),
            "en": p(
                """On the “Graphs” page a graph you have opened before has “For other programs (RDF/Turtle)” behind its “⋯”. The graph's IRI is a URN of its id: `urn:loretile:<id, percent-encoded>/`; nothing pretends to be hosted anywhere. Any Turtle reader takes the file — an RDF store, Protégé, TopBraid.""",
                """What it writes: the graph itself (`lt:Graph`, `dcterms:title`, its owner); the ontology as an `owl:Ontology`, each type an `owl:Class` (label, `rdfs:comment` from its description), each relation an `owl:ObjectProperty` (label with a language tag, `lt:inverseLabel`, `rdfs:domain` / `rdfs:range`, a union class for several types, `owl:SymmetricProperty`, `lt:acyclic`); competency questions as `lt:CompetencyQuestion` with their pattern; sources; every ACCEPTED node typed by its class, with `rdfs:label`, `skos:definition`, free properties under `vp:`, material as `lt:material`, `prov:wasDerivedFrom`, `lt:stale`, `owl:deprecated`, `dcterms:creator`, `dcterms:modified`; every edge as a triple, and an edge with properties or inferred by the AI model also as an `rdf:Statement` about it (`lt:inferred`, `lt:justification`).""",
                """==Field declarations are not exported: types are bare classes, with no value types, interfaces, identities or link rules; property values are text literals with a language tag (12 becomes "12"@en).== Proposals are not exported. When your tools need the declarations themselves, `POST /api/schema` is the way.""",
            ),
        },
        example={
            "ru": p(
                """Экспорт «Платформы — продакшен» (граф на русском), сокращённо:""",
                """  v:Service a owl:Class ; rdfs:label "Сервис"@ru .
  v:calls a owl:ObjectProperty ; rdfs:label "вызывает"@ru ; rdfs:domain v:Service ; rdfs:range v:Service .
  <…/node/checkout-api> a v:Service ; rdfs:label "API оформления заказа"@ru ; vp:replicas "12"@ru ; vp:tier "critical"@ru .
  <…/node/checkout-api> v:calls <…/node/payment-service> .""",
                """Узел типизирован классом своего типа, его поля — литералы под `vp:`, связь `calls` — одна тройка. Правило «не больше одного владельца» и предел `replicas` 1–200 в файле не появились.""",
            ),
            "de": p(
                """Der Export von «Plattform — Produktion» (ein deutschsprachiger Graph), gekürzt:""",
                """  v:Service a owl:Class ; rdfs:label "Dienst"@de .
  v:calls a owl:ObjectProperty ; rdfs:label "ruft auf"@de ; rdfs:domain v:Service ; rdfs:range v:Service .
  <…/node/checkout-api> a v:Service ; rdfs:label "Checkout-API"@de ; vp:replicas "12"@de ; vp:tier "critical"@de .
  <…/node/checkout-api> v:calls <…/node/payment-service> .""",
                """Der Knoten ist mit der Klasse seines Typs getypt, seine Felder sind Literale unter `vp:`, die Kante `calls` ist ein Tripel. Die Regel «höchstens ein Eigentümer» und die Grenze `replicas` 1–200 stehen nicht in der Datei.""",
            ),
            "en": p(
                """The export of «Platform — production» (an English graph), shortened:""",
                """  v:Service a owl:Class ; rdfs:label "Service"@en .
  v:calls a owl:ObjectProperty ; rdfs:label "calls"@en ; rdfs:domain v:Service ; rdfs:range v:Service .
  <…/node/checkout-api> a v:Service ; rdfs:label "Checkout API"@en ; vp:replicas "12"@en ; vp:tier "critical"@en .
  <…/node/checkout-api> v:calls <…/node/payment-service> .""",
                """The node is typed by its type's class, its fields are literals under `vp:`, the `calls` edge is one triple. The rule “at most one owner” and the `replicas` limit 1–200 do not appear in the file.""",
            ),
        },
        items=[
            sc(ru=("Что лежит в `vp:replicas` у checkout-api в экспорте русского графа?",
                   ["12 с типом xsd:integer",
                    "\"12\"@ru — текстовый литерал",
                    "Ничего: свойства узлов не экспортируются"], 1),
               de=("Was steht im Export eines deutschsprachigen Graphen in `vp:replicas` von checkout-api?",
                   ["12 mit dem Typ xsd:integer",
                    "\"12\"@de — ein Textliteral",
                    "Nichts: Knoteneigenschaften werden nicht exportiert"], 1),
               en=("In the export of an English graph, what does `vp:replicas` of checkout-api hold?",
                   ["12 typed xsd:integer",
                    "\"12\"@en — a text literal",
                    "Nothing: node properties are not exported"], 1)),
            sc(ru=("ИИ-модель вывела связь «payment-service вызывает ledger-service», автор её принял (помечена как выведенная). Что в экспорте?",
                   ["Только тройка: принятая связь — просто связь",
                    "Ничего: выведенные связи не выгружаются, пока их не подтвердит источник",
                    "Тройка и `rdf:Statement` с пометкой «выведена»"], 2),
               de=("Das KI-Modell hat die Kante „payment-service ruft ledger-service auf“ erschlossen, die Autorin hat sie angenommen (als erschlossen markiert). Was steht im Export?",
                   ["Nur das Tripel: Angenommen ist angenommen",
                    "Nichts: Erschlossene Kanten bleiben draußen, bis eine Quelle sie bestätigt",
                    "Das Tripel und ein `rdf:Statement`, als erschlossen markiert"], 2),
               en=("The AI model inferred the edge payment-service calls ledger-service, and the author accepted it (marked inferred). What is in the export?",
                   ["Only the triple: once accepted, an edge is an edge",
                    "Nothing: inferred edges stay out until a source states them",
                    "The triple plus an `rdf:Statement` marking it inferred"], 2)),
            sc(ru=("Команде нужны объявления полей онтологии (replicas 1–200, обязательный tier) для своих инструментов. Где их взять?",
                   ["В `POST /api/schema`; в экспорте их нет",
                    "В экспорте RDF — они записаны там как ограничения OWL",
                    "В экспорте RDF — они записаны там как формы SHACL"], 0),
               de=("Ein Team braucht die Felddeklarationen der Ontologie (replicas 1–200, Pflichtfeld tier) für seine Werkzeuge. Wo bekommt es sie?",
                   ["Über `POST /api/schema`; der Export hat sie nicht",
                    "Im RDF-Export — dort stehen sie als OWL-Restriktionen",
                    "Im RDF-Export — dort stehen sie als SHACL-Shapes"], 0),
               en=("A team needs the ontology's field declarations (replicas 1–200, a required tier) for its tools. Where do they get them?",
                   ["From `POST /api/schema`; the export has none",
                    "From the RDF export, written there as OWL restrictions",
                    "From the RDF export, written there as SHACL shapes"], 0)),
        ],
    ),
]
