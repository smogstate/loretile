"""Course «Running and connecting Loretile», part 1 «Running Loretile»: the
Docker image, settings, the AI gateway, operating it, backups. Content for
build_courses.py; ru, de, en written natively."""
from build_courses import sc

def P(*paras):
    """An explanation's paragraphs, one blank line apart."""
    return "\n\n".join(paras)


p = P


def L(*lines):
    """Numbered steps, one per line."""
    return "\n".join(lines)

# --- copy-paste snippets: code is the same in every language ---------------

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

GATEWAY = """  :llm {:url "https://llm.example.com/v1/chat/completions"
        :shape :openai-compat          ; :anthropic for a /v1/messages endpoint
        :model "your-model"
        :max-output 16384              ; the longest reply the model allows
        :token-provider-file "file:///etc/loretile/token.clj"}"""

TOKEN_FN = """  (fn [] {:token (clojure.string/trim (slurp "/run/secrets/llm-token"))
          :expires-in-ms 900000})"""

LLM_LOG = """  docker logs loretile 2>&1 | grep 'llm call:'
  2026-12-04T09:12:31.204Z llm call: 200 in 8412 ms, 5123 bytes sent, 20480 received
  2026-12-04T09:14:02.551Z llm call: 429 in 310 ms, 4980 bytes sent, 162 received"""

UPGRADE = """  docker stop loretile && docker rm loretile
  docker run -d --name loretile -p 8080:8080 -v loretile:/var/lib/loretile \\
    ... the same settings ... ghcr.io/smogstate/loretile:<new version>
  curl http://localhost:8080/api/version   → {"version": "0.63.0"}"""

BACKUP = """  sqlite3 "$(docker volume inspect loretile -f '{{.Mountpoint}}')/loretile.sqlite3" \\
    ".backup /backup/loretile-2026-12-04.sqlite3\""""

RESTORE = """  docker stop loretile
  cd "$(docker volume inspect loretile -f '{{.Mountpoint}}')"
  rm -f loretile.sqlite3-wal loretile.sqlite3-shm
  cp /backup/loretile-2026-12-04.sqlite3 loretile.sqlite3
  docker start loretile"""


TOPICS = [
    # ------------------------------------------------------------------ 1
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
                  "1. Подготовьте ИИ-модель: адрес любого OpenAI-подобного /chat/completions (LLM_URL), имя модели "
                  "(LLM_MODEL) и токен (LLM_TOKEN). Для эндпоинта вида /v1/messages добавьте LLM_SHAPE=anthropic. "
                  "Подробно о шлюзе — в теме про шлюз ИИ-модели.\n"
                  "2. Запустите:\n\n" + DOCKER + "\n\n"
                  "3. Откройте http://localhost:8080/. GET /api/health отвечает ok, когда сервер поднялся; "
                  "GET /api/version называет запущенный релиз. Токен модели остаётся на сервере: браузер обращается к "
                  "его api/llm, ключа он не видит.\n"
                  "4. Демо-графы — [:app :demos] (APP_DEMOS), по умолчанию true. При каждом старте сервер заводит те "
                  "демо-графы, которых у него нет и которые никто не удалял: онтологию платформы с графом данных на ней, "
                  "три учебных курса и руководство по Loretile. Демо общие и только для чтения; чтобы менять, "
                  "демо дублируют («Дублировать…») — получается свой граф. APP_DEMOS=false — демо не заводятся, и приложение их не предлагает. Язык — "
                  "[:app :demos-locale] (APP_DEMOS_LOCALE): ru (по умолчанию), de или en; это язык, на котором демо "
                  "заводятся, — уже заведённое демо остаётся на своём."
                  "\n\n"
                  "==Том -v loretile:/var/lib/loretile обязателен:== в нём loretile.sqlite3 со всеми графами. Без тома "
                  "графы исчезнут вместе с контейнером."
                  "\n\n"
                  "Осторожно: входа в Loretile нет. Любой, кто достучался до сервера, читает, меняет, архивирует и "
                  "удаляет все графы. Ставьте сервер за свой прокси с аутентификацией.",
            "de": "Einen gehosteten Dienst gibt es nicht — Sie betreiben Loretile selbst."
                  "\n\n"
                  "1. Bereiten Sie das KI-Modell vor: die Adresse eines beliebigen OpenAI-artigen /chat/completions "
                  "(LLM_URL), den Modellnamen (LLM_MODEL) und das Token (LLM_TOKEN). Für einen Endpunkt wie "
                  "/v1/messages setzen Sie zusätzlich LLM_SHAPE=anthropic. Mehr dazu im Thema über das Gateway des "
                  "KI-Modells.\n"
                  "2. Starten Sie:\n\n" + DOCKER + "\n\n"
                  "3. Öffnen Sie http://localhost:8080/. GET /api/health antwortet ok, sobald der Server läuft; "
                  "GET /api/version nennt das laufende Release. Das Token des KI-Modells bleibt auf dem Server: der "
                  "Browser ruft dessen api/llm auf und sieht keinen Schlüssel.\n"
                  "4. Demo-Graphen — [:app :demos] (APP_DEMOS), voreingestellt true. Bei jedem Start legt der Server "
                  "die Demo-Graphen an, die ihm fehlen und die niemand gelöscht hat: die Plattformontologie mit einem "
                  "Datengraphen darauf, drei Lernkurse und den Leitfaden zu Loretile. Die Demos sind gemeinsam und nur "
                  "lesbar; wer eine ändern will, dupliziert sie («Duplizieren…») und bekommt einen eigenen Graphen. APP_DEMOS=false — keine Demos, und die App "
                  "bietet keine an. Ihre Sprache: [:app :demos-locale] (APP_DEMOS_LOCALE): ru (Standard), de oder en — "
                  "die Sprache, in der sie angelegt werden; eine schon angelegte Demo bleibt in ihrer."
                  "\n\n"
                  "==Das Volume -v loretile:/var/lib/loretile ist Pflicht:== darin liegt loretile.sqlite3 mit allen "
                  "Graphen. Ohne Volume verschwinden die Graphen mit dem Container."
                  "\n\n"
                  "Achtung: Loretile hat keine Anmeldung. Wer den Server erreicht, kann jeden Graphen lesen, ändern, "
                  "archivieren und löschen. Stellen Sie ihn hinter Ihren Proxy mit Authentifizierung.",
            "en": "There is no hosted service — you run Loretile yourself."
                  "\n\n"
                  "1. Get the AI model ready: the address of any OpenAI-style /chat/completions (LLM_URL), the model's "
                  "name (LLM_MODEL) and the token (LLM_TOKEN). For an endpoint like /v1/messages add "
                  "LLM_SHAPE=anthropic. The topic on the AI model's gateway has the details.\n"
                  "2. Start it:\n\n" + DOCKER + "\n\n"
                  "3. Open http://localhost:8080/. GET /api/health answers ok once the server is up; GET /api/version "
                  "names the release running. The AI model's token stays on the server: the browser calls its api/llm "
                  "and never sees a key.\n"
                  "4. Demo graphs — [:app :demos] (APP_DEMOS), true by default. At every start the server seeds each "
                  "demo graph it lacks and nobody deleted: the platform ontology with a data graph on it, three courses "
                  "to learn from and the guide to Loretile. The demos are shared and read-only; to change one, "
                  "duplicate it (“Duplicate…”) into a graph of your own. APP_DEMOS=false: no demos, and the app offers none. Their language is "
                  "[:app :demos-locale] (APP_DEMOS_LOCALE): ru (the default), de or en — the language they are seeded "
                  "in; a demo already seeded keeps its own."
                  "\n\n"
                  "==The volume -v loretile:/var/lib/loretile is a must:== it holds loretile.sqlite3 with every graph. "
                  "Without it the graphs are gone with the container."
                  "\n\n"
                  "Pitfall: Loretile has no login. Anyone who reaches the server can read, change, archive and delete "
                  "every graph. Put it behind your auth proxy.",
        },
        example={
            "ru": "Команда платформы ставит Loretile на внутренний сервер.\n"
                  "1. docker run как выше, с APP_DEMOS_LOCALE=en. В журнале — строки «demo graph urn:loretile:demo:… "
                  "seeded».\n"
                  "2. curl http://localhost:8080/api/health → ok.\n"
                  "3. Открывают приложение — первой открывается страница «Графы»: демо-графы на английском, рядом "
                  "заводят «Онтологию платформы» и «Платформу — продакшен».\n"
                  "4. Через неделю решают, что демо нужны на немецком, и перезапускают с APP_DEMOS_LOCALE=de. Ничего не "
                  "меняется: все демо уже есть, а заводятся только недостающие. Немецкие демо пришли бы только в "
                  "новую, пустую базу.\n"
                  "5. Снаружи сервер закрыт прокси с входом через корпоративный каталог.",
            "de": "Das Plattform-Team stellt Loretile auf einen internen Server.\n"
                  "1. docker run wie oben, mit APP_DEMOS_LOCALE=en. Im Log stehen Zeilen „demo graph "
                  "urn:loretile:demo:… seeded“.\n"
                  "2. curl http://localhost:8080/api/health → ok.\n"
                  "3. Die App öffnet sich mit der Seite «Graphen»: die Demo-Graphen auf Englisch; daneben legt das Team "
                  "«Plattformontologie» und «Plattform — Produktion» an.\n"
                  "4. Eine Woche später sollen die Demos deutsch sein: Neustart mit APP_DEMOS_LOCALE=de. Nichts ändert "
                  "sich: alle Demos sind schon da, angelegt werden nur fehlende. Deutsche Demos kämen nur in eine neue, "
                  "leere Datenbank.\n"
                  "5. Von außen steht der Server hinter einem Proxy mit Anmeldung über das Firmenverzeichnis.",
            "en": "The platform team puts Loretile on an internal server.\n"
                  "1. docker run as above, with APP_DEMOS_LOCALE=en. The log has lines “demo graph "
                  "urn:loretile:demo:… seeded”.\n"
                  "2. curl http://localhost:8080/api/health → ok.\n"
                  "3. They open the app and land on the “Graphs” page: the demo graphs in English; next to them they make "
                  "“Platform ontology” and “Platform — production”.\n"
                  "4. A week later they want the demos in German and restart with APP_DEMOS_LOCALE=de. Nothing changes: "
                  "every demo is already there, and only missing ones are seeded. German demos would come only into a "
                  "new, empty database.\n"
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
            sc(ru=("Сервер работает месяц, все демо-графы заведены. Вы перезапускаете его с APP_DEMOS_LOCALE=de. Что будет с "
                   "демо-графами?",
                   ["Ничего: они уже есть, заводятся только недостающие",
                    "Они переведутся на немецкий",
                    "Появятся немецкие рядом с прежними",
                    "Прежние удалятся, появятся немецкие"], 0),
               de=("Der Server läuft seit einem Monat, alle Demo-Graphen sind angelegt. Sie starten neu mit "
                   "APP_DEMOS_LOCALE=de. Was passiert mit den Demo-Graphen?",
                   ["Nichts: sie sind da, angelegt werden nur fehlende",
                    "Sie werden ins Deutsche übersetzt",
                    "Deutsche kommen neben den alten dazu",
                    "Die alten werden gelöscht, deutsche angelegt"], 0),
               en=("The server has run for a month with every demo graph seeded. You restart it with APP_DEMOS_LOCALE=de. "
                   "What happens to the demo graphs?",
                   ["Nothing: they are there, only missing ones are seeded",
                    "They are translated into German",
                    "German ones appear beside the old ones",
                    "The old ones are deleted, German ones seeded"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 2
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
                  "3. Меняйте файл на ходу: он перечитывается каждые 10 секунд ([:config :reload-ms], "
                  "CONFIG_RELOAD_MS), перезапуск не нужен — в журнале появляется «config reloaded from …». Исключение — "
                  "порт ([:server :port], SERVER_PORT), он читается только при старте.\n"
                  "4. Любой ключ можно задать переменной окружения: путь через «_», заглавными, дефис тоже становится "
                  "«_». [:llm :token-ttl-ms] — это LLM_TOKEN_TTL_MS. ==Переменная окружения сильнее файла.== Значение "
                  "переменной не того типа (APP_DEMOS=maybe) не даёт серверу стартовать.\n"
                  "5. Полный список — в server/config.example.edn (с комментариями) и в таблице «All settings» "
                  "docs/installation.md: ключ, переменная, значение по умолчанию."
                  "\n\n"
                  "Осторожно: файл, который не читается или не подходит, при старте останавливает сервер; позже — "
                  "только пишется в журнал («config reload failed, keeping the last good one: …»), а в силе остаётся "
                  "последний хороший. Загляните в журнал после правки.",
            "de": "Sobald es mehr als drei, vier Einstellungen sind, gehören sie in eine Datei."
                  "\n\n"
                  "1. Schreiben Sie /etc/loretile/config.edn:\n\n" + CONFIG + "\n\n"
                  "2. Binden Sie sie schreibgeschützt ein und nennen Sie sie in LORETILE_CONFIG — als file:///… oder als "
                  "einfachen Pfad:\n\n" + CONFIG_RUN + "\n\n"
                  "3. Ändern Sie die Datei im Betrieb: sie wird alle 10 Sekunden neu gelesen ([:config :reload-ms], "
                  "CONFIG_RELOAD_MS), ein Neustart ist nicht nötig — im Log steht dann „config reloaded from …“. "
                  "Ausnahme ist der Port ([:server :port], SERVER_PORT), er wird nur beim Start gelesen.\n"
                  "4. Jeder Schlüssel geht auch als Umgebungsvariable: der Pfad mit „_“ verbunden, in Großbuchstaben, "
                  "auch ein Bindestrich wird „_“. [:llm :token-ttl-ms] ist LLM_TOKEN_TTL_MS. ==Die Umgebungsvariable "
                  "schlägt die Datei.== Ein Wert vom falschen Typ (APP_DEMOS=maybe) lässt den Server nicht starten.\n"
                  "5. Die ganze Liste: server/config.example.edn (mit Kommentaren) und die Tabelle „All settings“ in "
                  "docs/installation.md — Schlüssel, Variable, Standardwert."
                  "\n\n"
                  "Achtung: Eine Datei, die sich nicht lesen lässt oder nicht passt, stoppt den Server beim Start; "
                  "später wird sie nur im Log gemeldet („config reload failed, keeping the last good one: …“), und die "
                  "letzte gute Konfiguration bleibt in Kraft. Sehen Sie nach einer Änderung ins Log.",
            "en": "Once you have more than three or four settings, keep them in one file."
                  "\n\n"
                  "1. Write /etc/loretile/config.edn:\n\n" + CONFIG + "\n\n"
                  "2. Mount it read-only and name it in LORETILE_CONFIG — as file:///… or a plain path:\n\n" +
                  CONFIG_RUN + "\n\n"
                  "3. Change the file while it runs: it is re-read every 10 seconds ([:config :reload-ms], "
                  "CONFIG_RELOAD_MS), no restart needed — the log says “config reloaded from …”. The exception is the "
                  "port ([:server :port], SERVER_PORT), read only at start.\n"
                  "4. Any key can be set from the environment: the path joined with “_”, upper-cased, a hyphen also "
                  "becoming “_”. [:llm :token-ttl-ms] is LLM_TOKEN_TTL_MS. ==The environment beats the file.== A value "
                  "of the wrong kind (APP_DEMOS=maybe) keeps the server from starting.\n"
                  "5. The whole list: server/config.example.edn (with comments) and the “All settings” table in "
                  "docs/installation.md — key, variable, default."
                  "\n\n"
                  "Pitfall: a file the server cannot read, or that does not fit the settings, stops it at start; "
                  "later such a file is only reported in the log (“config reload failed, keeping the last good one: …”), "
                  "and the last good config stays in force. Check the log after an edit.",
        },
        example={
            "ru": "Нужно сменить модель без простоя.\n"
                  "1. В config.edn :model \"your-model\" → :model \"your-model-large\". Сохранить.\n"
                  "2. Через несколько секунд в журнале «config reloaded from file:///etc/loretile/config.edn». Кто "
                  "перезагрузит страницу, работает с новой моделью: в Настройках, в разделе «Ассистент», — «ИИ-модель: "
                  "your-model-large». Вкладка, открытая раньше, шлёт прежнюю модель до перезагрузки.\n"
                  "3. На другом сервере та же правка ничего не дала: его запускали с -e LLM_MODEL=your-model, а "
                  "переменная окружения сильнее файла. Убрать её можно, только пересоздав контейнер без неё.",
            "de": "Das Modell soll ohne Ausfall wechseln.\n"
                  "1. In config.edn :model \"your-model\" → :model \"your-model-large\". Speichern.\n"
                  "2. Nach einigen Sekunden steht im Log „config reloaded from file:///etc/loretile/config.edn“. Wer die "
                  "Seite neu lädt, arbeitet mit dem neuen Modell: in den Einstellungen, Abschnitt «Assistent», steht "
                  "«KI-Modell: your-model-large». Ein Tab, der vorher offen war, schickt bis zum Neuladen das alte "
                  "Modell.\n"
                  "3. Auf einem anderen Server bewirkt dieselbe Änderung nichts: er wurde mit -e LLM_MODEL=your-model "
                  "gestartet, und die Umgebungsvariable schlägt die Datei. Loswerden kann man sie nur, indem man den "
                  "Container ohne sie neu anlegt.",
            "en": "You need to switch the model with no downtime.\n"
                  "1. In config.edn, :model \"your-model\" → :model \"your-model-large\". Save.\n"
                  "2. A few seconds later the log says “config reloaded from file:///etc/loretile/config.edn”. Whoever "
                  "reloads the page works with the new model: Settings, under “Assistant”, show “AI model: "
                  "your-model-large”. A tab opened before keeps sending the old model until it is reloaded.\n"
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
            sc(ru=("В config.edn работающего сервера вы меняете [:server :port] с 8080 на 9090. Что будет?",
                   ["Через 10 секунд сервер слушает 9090",
                    "Ничего до перезапуска: порт читается при старте",
                    "Сервер сразу остановится",
                    "Сервер слушает оба порта"], 1),
               de=("In der config.edn eines laufenden Servers ändern Sie [:server :port] von 8080 auf 9090. Was passiert?",
                   ["Nach 10 Sekunden lauscht der Server auf 9090",
                    "Nichts bis zum Neustart: der Port wird beim Start gelesen",
                    "Der Server hält sofort an",
                    "Der Server lauscht auf beiden Ports"], 1),
               en=("In a running server's config.edn you change [:server :port] from 8080 to 9090. What happens?",
                   ["Within 10 seconds it listens on 9090",
                    "Nothing until a restart: the port is read at start",
                    "The server stops at once",
                    "It listens on both ports"], 1)),
        ],
    ),
    # ------------------------------------------------------------------ 3
    dict(
        id="use-ai-gateway",
        kind=":procedure",
        requires=["use-config"],
        source="src-install",
        title={"ru": "Шлюз ИИ-модели: адрес, токен, дневной лимит",
               "de": "Das Gateway des KI-Modells: Adresse, Token, Tageslimit",
               "en": "The AI model's gateway: address, token, daily limit"},
        definition={
            "ru": "Каждый вызов ИИ-модели идёт через api/llm сервера: сервер добавляет токен и пересылает запрос на "
                  "[:llm :url]. Браузер ключа не видит. Дневной лимит ассистента считает каждый браузер; сам сервер "
                  "ограничивает только эмбеддинги.",
            "de": "Jeder Aufruf des KI-Modells läuft über das api/llm des Servers: er fügt das Token hinzu und leitet an "
                  "[:llm :url] weiter. Der Browser sieht keinen Schlüssel. Das Tageslimit des Assistenten zählt jeder "
                  "Browser selbst; der Server begrenzt nur die Embeddings.",
            "en": "Every call to the AI model goes through the server's api/llm: the server adds the token and forwards "
                  "it to [:llm :url]. The browser never sees a key. The assistant's daily limit is counted by each "
                  "browser; the server itself caps only embeddings.",
        },
        explain={
            "ru": "Сервер — единственная дверь к ИИ-модели. Браузеру страница сообщает только формат, имя модели и "
                  ":max-output — ни адреса, ни ключа."
                  "\n\n"
                  "1. Шлюз:\n\n" + GATEWAY + "\n\n"
                  "[:llm :url] (LLM_URL) — эндпоинт; не задан — api/llm отвечает 404, и ассистент молчит. :shape "
                  "(LLM_SHAPE) — :openai-compat (по умолчанию) для любого OpenAI-подобного /chat/completions (OpenAI, "
                  "DeepSeek, OpenRouter, локальный vLLM или Ollama), :anthropic — для /v1/messages. :model (LLM_MODEL) "
                  "— имя модели, его видно в Настройках: «ИИ-модель: …». :max-output (LLM_MAX_OUTPUT) — самый длинный "
                  "ответ, который позволяет модель: им пользуются длинные ответы, например чтение документа по частям; "
                  "без него каждый ответ ограничен 4096 токенами, и документ читается большим числом мелких частей. "
                  ":timeout-ms (LLM_TIMEOUT_MS, 300000) — предел одного вызова; :native-tools (LLM_NATIVE_TOOLS) false "
                  "— для модели без встроенных вызовов инструментов.\n"
                  "2. Токен — одно из трёх: :token (LLM_TOKEN) — постоянный; :token-provider-file "
                  "(LLM_TOKEN_PROVIDER_FILE) — файл Clojure, последняя форма которого — функция без аргументов:\n\n" +
                  TOKEN_FN + "\n\n"
                  ":token-provider (LLM_TOKEN_PROVIDER) — та же функция из classpath. Функция возвращает строку или "
                  "{:token … :expires-at …} / {:token … :expires-in-ms n}; без срока токен живёт :token-ttl-ms "
                  "(LLM_TOKEN_TTL_MS, 3600000 — час). Он обновляется на 80 % срока; если шлюз ответил 401, сервер "
                  "берёт свежий токен и повторяет вызов один раз. Токен идёт в заголовке :auth-header с префиксом "
                  ":auth-prefix — по умолчанию Authorization: Bearer …. Эмбеддинги из [:llm :embed-url] идут с тем же "
                  "токеном.\n"
                  "3. Дневной лимит ассистента считается не на сервере, а в каждом браузере: Настройки → «Дневной лимит "
                  "ассистента», по умолчанию 400 000 токенов за сутки UTC. Вызов, который может его превысить, браузер "
                  "не отправляет — такой вызов до сервера не доходит. ==Сам сервер вызовы модели не ограничивает:== "
                  "общий потолок для всей команды ставьте у своего шлюза или провайдера. Сервер ограничивает только "
                  "эмбеддинги: [:llm :embed-daily-tokens] (LLM_EMBED_DAILY_TOKENS), 1 000 000 в сутки (токен ≈ четыре "
                  "символа). Сверх него до следующих суток UTC ничего не векторизуется, поиск идёт по словам, а в "
                  "журнале — «embedding cap reached». Встроенной локальной модели лимит не нужен.\n"
                  "4. На каждый вызов модели — строка журнала: код ответа шлюза, время, байты туда и обратно.\n\n" +
                  LLM_LOG + "\n\n"
                  "После повтора на 401 строка показывает последний ответ. Вызов дольше :timeout-ms пишется как "
                  "«POST /api/llm failed: …», браузер получает 502."
                  "\n\n"
                  "Осторожно: функция-поставщик сильнее :token — если заданы обе, LLM_TOKEN не используется.",
            "de": "Der Server ist die einzige Tür zum KI-Modell. Dem Browser nennt die Seite nur das Format, den "
                  "Modellnamen und :max-output — weder Adresse noch Schlüssel."
                  "\n\n"
                  "1. Das Gateway:\n\n" + GATEWAY + "\n\n"
                  "[:llm :url] (LLM_URL) ist der Endpunkt; fehlt er, antwortet api/llm mit 404, und der Assistent "
                  "schweigt. :shape (LLM_SHAPE): :openai-compat (Standard) für jedes OpenAI-artige /chat/completions "
                  "(OpenAI, DeepSeek, OpenRouter, ein lokales vLLM oder Ollama), :anthropic für /v1/messages. :model "
                  "(LLM_MODEL) ist der Modellname, in den Einstellungen zu sehen: «KI-Modell: …». :max-output "
                  "(LLM_MAX_OUTPUT) ist die längste Antwort, die das Modell erlaubt: lange Antworten nutzen sie, etwa "
                  "das Lesen eines Dokuments in Teilen; ohne sie ist jede Antwort auf 4096 Tokens begrenzt, und ein "
                  "Dokument wird in mehr, kleineren Teilen gelesen. :timeout-ms (LLM_TIMEOUT_MS, 300000) begrenzt einen "
                  "Aufruf; :native-tools (LLM_NATIVE_TOOLS) false für ein Modell ohne eingebaute Werkzeugaufrufe.\n"
                  "2. Das Token, eines von dreien: :token (LLM_TOKEN) — fest; :token-provider-file "
                  "(LLM_TOKEN_PROVIDER_FILE) — eine Clojure-Datei, deren letzte Form eine Funktion ohne Argumente ist:"
                  "\n\n" + TOKEN_FN + "\n\n"
                  ":token-provider (LLM_TOKEN_PROVIDER) — dieselbe Funktion im Classpath. Sie gibt einen String zurück "
                  "oder {:token … :expires-at …} / {:token … :expires-in-ms n}; ohne Ablauf gilt das Token "
                  ":token-ttl-ms lang (LLM_TOKEN_TTL_MS, 3600000 — eine Stunde). Erneuert wird bei 80 % der Laufzeit; "
                  "antwortet das Gateway mit 401, holt der Server ein frisches Token und wiederholt den Aufruf einmal. "
                  "Das Token steht im Header :auth-header mit dem Präfix :auth-prefix — standardmäßig Authorization: "
                  "Bearer …. Embeddings aus [:llm :embed-url] gehen mit demselben Token.\n"
                  "3. Das Tageslimit des Assistenten zählt nicht der Server, sondern jeder Browser: Einstellungen → "
                  "«Tageslimit des Assistenten», voreingestellt 400 000 Tokens je UTC-Tag. Einen Aufruf, der es "
                  "überschreiten könnte, schickt der Browser gar nicht ab — er erreicht den Server nie. ==Der Server "
                  "selbst begrenzt die Aufrufe des Modells nicht:== eine Obergrenze für das ganze Team gehört an Ihr "
                  "Gateway oder zu Ihrem Anbieter. Der Server begrenzt nur die Embeddings: [:llm :embed-daily-tokens] "
                  "(LLM_EMBED_DAILY_TOKENS), 1 000 000 am Tag (ein Token ≈ vier Zeichen). Darüber wird bis zum nächsten "
                  "UTC-Tag nichts mehr eingebettet, die Suche geht nach Wörtern, und das Log meldet „embedding cap "
                  "reached“. Das eingebaute lokale Modell braucht kein Limit.\n"
                  "4. Für jeden Modellaufruf eine Logzeile: Status des Gateways, Dauer, Bytes hin und zurück.\n\n" +
                  LLM_LOG + "\n\n"
                  "Nach der Wiederholung auf 401 zeigt die Zeile die letzte Antwort. Ein Aufruf über :timeout-ms "
                  "erscheint als „POST /api/llm failed: …“, der Browser bekommt 502."
                  "\n\n"
                  "Achtung: Eine Provider-Funktion schlägt :token — sind beide gesetzt, wird LLM_TOKEN nicht benutzt.",
            "en": "The server is the AI model's only door. The page tells the browser only the shape, the model's name "
                  "and :max-output — never the address or the key."
                  "\n\n"
                  "1. The gateway:\n\n" + GATEWAY + "\n\n"
                  "[:llm :url] (LLM_URL) is the endpoint; unset, api/llm answers 404 and the assistant stays silent. "
                  ":shape (LLM_SHAPE): :openai-compat (the default) for any OpenAI-style /chat/completions (OpenAI, "
                  "DeepSeek, OpenRouter, a local vLLM or Ollama), :anthropic for /v1/messages. :model (LLM_MODEL) is "
                  "the model's name, shown in Settings as “AI model: …”. :max-output (LLM_MAX_OUTPUT) is the longest "
                  "reply the model allows: long answers use it, such as reading a document in parts; without it every "
                  "reply is capped at 4096 tokens and a document is read in more, smaller parts. :timeout-ms "
                  "(LLM_TIMEOUT_MS, 300000) bounds one call; :native-tools (LLM_NATIVE_TOOLS) false is for a model "
                  "without native tool calls.\n"
                  "2. The token, one of three: :token (LLM_TOKEN) — fixed; :token-provider-file "
                  "(LLM_TOKEN_PROVIDER_FILE) — a Clojure file whose last form is a function of no arguments:\n\n" +
                  TOKEN_FN + "\n\n"
                  ":token-provider (LLM_TOKEN_PROVIDER) — the same function on the classpath. It returns a string, or "
                  "{:token … :expires-at …} / {:token … :expires-in-ms n}; without an expiry the token lives "
                  ":token-ttl-ms (LLM_TOKEN_TTL_MS, 3600000 — an hour). It is refreshed at 80 % of its life; when the "
                  "gateway answers 401 the server takes a fresh token and sends the call once more. The token goes in "
                  "the :auth-header with the :auth-prefix — Authorization: Bearer … by default. Embeddings from "
                  "[:llm :embed-url] go with the same token.\n"
                  "3. The assistant's daily limit is counted not by the server but by each browser: Settings → “The "
                  "assistant's daily limit”, 400 000 tokens per UTC day by default. A call that could cross it is never "
                  "sent — it does not reach the server. ==The server itself puts no cap on model calls:== a ceiling for "
                  "the whole team belongs at your gateway or provider. The server caps only embeddings: "
                  "[:llm :embed-daily-tokens] (LLM_EMBED_DAILY_TOKENS), 1 000 000 a day (a token ≈ four characters). "
                  "Past it nothing is embedded until the next UTC day, search goes by words, and the log says "
                  "“embedding cap reached”. The built-in local model needs no cap.\n"
                  "4. One log line per model call: the gateway's status, the time, the bytes each way.\n\n" +
                  LLM_LOG + "\n\n"
                  "After the retry on a 401 the line shows the last answer. A call past :timeout-ms is logged as "
                  "“POST /api/llm failed: …”, and the browser gets a 502."
                  "\n\n"
                  "Pitfall: a provider function beats :token — with both set, LLM_TOKEN is not used.",
        },
        example={
            "ru": "Компания выдаёт токены шлюза на 15 минут из своего хранилища секретов.\n"
                  "1. Хранилище кладёт токен в /run/secrets/llm-token; token.clj — функция, как выше, с "
                  ":expires-in-ms 900000.\n"
                  "2. В config.edn — :token-provider-file \"file:///etc/loretile/token.clj\". LLM_TOKEN из docker run "
                  "убирают.\n"
                  "3. Сервер берёт новый токен примерно каждые 12 минут (80 % срока). Однажды хранилище отозвало токен "
                  "раньше: шлюз ответил 401, сервер взял свежий и повторил вызов — в журнале «llm call: 200».\n"
                  "4. Финансы просят потолок расходов на всю команду. Лимит в Настройках у каждого свой, сервер "
                  "вызовы не ограничивает — потолок ставят в кабинете провайдера.",
            "de": "Die Firma gibt Gateway-Tokens für 15 Minuten aus ihrem Secret-Speicher aus.\n"
                  "1. Der Speicher legt das Token nach /run/secrets/llm-token; token.clj ist eine Funktion wie oben, mit "
                  ":expires-in-ms 900000.\n"
                  "2. In config.edn: :token-provider-file \"file:///etc/loretile/token.clj\". LLM_TOKEN fliegt aus dem "
                  "docker run.\n"
                  "3. Der Server holt etwa alle 12 Minuten ein neues Token (80 % der Laufzeit). Einmal widerruft der "
                  "Speicher ein Token früher: das Gateway antwortet 401, der Server holt ein frisches und wiederholt den "
                  "Aufruf — im Log „llm call: 200“.\n"
                  "4. Die Finanzabteilung will eine Kostengrenze für das ganze Team. Das Limit in den Einstellungen hat "
                  "jeder für sich, der Server begrenzt keine Aufrufe — die Grenze wird beim Anbieter gesetzt.",
            "en": "The company issues 15-minute gateway tokens from its secret store.\n"
                  "1. The store writes the token to /run/secrets/llm-token; token.clj is a function as above, with "
                  ":expires-in-ms 900000.\n"
                  "2. In config.edn: :token-provider-file \"file:///etc/loretile/token.clj\". LLM_TOKEN goes from the "
                  "docker run.\n"
                  "3. The server takes a new token about every 12 minutes (80 % of its life). Once the store revokes a "
                  "token early: the gateway answers 401, the server takes a fresh one and sends the call again — the "
                  "log says “llm call: 200”.\n"
                  "4. Finance asks for a spending ceiling for the whole team. Each person's limit in Settings is their "
                  "own and the server caps no calls — the ceiling is set in the provider's console.",
        },
        items=[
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
            sc(ru=("Нужен общий потолок расходов на ИИ-модель для всей команды. Где его поставить?",
                   ["[:llm :embed-daily-tokens] на сервере",
                    "«Дневной лимит ассистента» в одном браузере — он общий для всех",
                    "У своего шлюза или провайдера: сервер вызовы модели не ограничивает",
                    "LLM_TOKEN_TTL_MS: чем короче токен, тем меньше расход"], 2),
               de=("Das ganze Team braucht eine gemeinsame Kostengrenze für das KI-Modell. Wo setzen Sie sie?",
                   ["[:llm :embed-daily-tokens] auf dem Server",
                    "«Tageslimit des Assistenten» in einem Browser — es gilt für alle",
                    "Am eigenen Gateway oder beim Anbieter: der Server begrenzt die Modellaufrufe nicht",
                    "LLM_TOKEN_TTL_MS: je kürzer das Token, desto weniger Verbrauch"], 2),
               en=("The whole team needs one spending ceiling for the AI model. Where do you set it?",
                   ["[:llm :embed-daily-tokens] on the server",
                    "“The assistant's daily limit” in one browser — it holds for everyone",
                    "At your gateway or provider: the server puts no cap on model calls",
                    "LLM_TOKEN_TTL_MS: the shorter the token, the less is spent"], 2)),
            sc(ru=("В журнале — «llm call: 401 in 95 ms, …». О чём это говорит?",
                   ["Шлюз отказал токену сервера даже после повтора со свежим",
                    "У пользователя исчерпан дневной лимит ассистента",
                    "Вызов не уложился в :timeout-ms",
                    "В браузере указан неверный ключ"], 0),
               de=("Im Log steht „llm call: 401 in 95 ms, …“. Was sagt Ihnen das?",
                   ["Das Gateway lehnt das Token des Servers ab, auch nach der Wiederholung mit einem frischen",
                    "Das Tageslimit des Assistenten ist bei jemandem erreicht",
                    "Der Aufruf hat :timeout-ms überschritten",
                    "Im Browser ist ein falscher Schlüssel eingetragen"], 0),
               en=("The log says “llm call: 401 in 95 ms, …”. What does it tell you?",
                   ["The gateway refuses the server's token, even after the retry with a fresh one",
                    "Someone's daily assistant limit is spent",
                    "The call took longer than :timeout-ms",
                    "A wrong key is set in the browser"], 0)),
        ],
    ),
    # ------------------------------------------------------------------ 4
    dict(
        id="use-operate",
        kind=":procedure",
        requires=["use-config"],
        source="src-install",
        title={"ru": "Эксплуатация: один процесс, обновление, журнал, память",
               "de": "Betrieb: ein Prozess, Update, Log, Speicher",
               "en": "Operating it: one process, upgrades, the log, memory"},
        definition={
            "ru": "Сервер Loretile держит все графы в одном файле SQLite. Отсюда правила: один процесс на файл, "
                  "обновление — остановить и запустить; после некоторых релизов графы один раз пересобираются сами.",
            "de": "Der Loretile-Server hält alle Graphen in einer SQLite-Datei. Daraus folgen die Regeln: ein Prozess je "
                  "Datei, ein Update heißt anhalten und starten; nach manchen Releases bauen sich die Graphen einmal "
                  "von selbst neu.",
            "en": "The Loretile server keeps every graph in one SQLite file. Hence the rules: one process per file; an "
                  "upgrade is stop, then start; after some releases the graphs rebuild once by themselves.",
        },
        explain={
            "ru": "Как обслуживать работающий сервер."
                  "\n\n"
                  "1. ==Один серверный процесс на один файл SQLite.== Никогда не запускайте два контейнера на одном "
                  "томе — и при выкатке тоже: блокировки живут внутри одной JVM, два процесса испортят друг другу записи.\n"
                  "2. Обновление: образ ghcr.io/smogstate/loretile:<версия> (или :latest), каждый релиз на GitHub "
                  "называет свой образ. Остановите старый контейнер, запустите новый на том же томе и проверьте "
                  "версию:\n\n" + UPGRADE + "\n\n"
                  "3. Разовая пересборка. Правда графа — его события; таблицы, из которых сервер отвечает, — проекция, "
                  "она выводится из событий. Если новый релиз меняет таблицы проекции, сервер пересоздаёт их при старте "
                  "(в журнале: «projection tables made again for a new layout»), и каждый граф пересобирается из "
                  "событий при первом чтении («projection of … rebuilt: … events in … ms»). Если изменился только "
                  "расчёт графа, графы пересобираются в фоне по одному, а прежние строки пока отвечают и правки "
                  "принимаются («… rebuilt aside and swapped in»); остановка посередине — следующий старт продолжит. "
                  "Ваших шагов не нужно; большие графы в первый раз отвечают медленнее.\n"
                  "4. Журнал: docker logs loretile, по строке на событие, со временем. Там — «config reloaded» и «config "
                  "reload failed», «demo graph … seeded», пересборки, «embedding cap reached», «llm call:» на каждый "
                  "вызов модели и «POST /api/… failed: …» для запроса, который упал.\n"
                  "5. Память. Кэши сервера делят [:server :cache-percent] (SERVER_CACHE_PERCENT, 40 %) кучи JVM; сверх "
                  "того давно не нужное выбрасывается и строится заново по запросу. Куча по умолчанию — четверть памяти "
                  "контейнера; больше даёт -e JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70. SQLite живёт вне кучи: 64 МБ "
                  "кэша страниц и до 256 МБ отображённого файла — оставьте контейнеру этот запас."
                  "\n\n"
                  "Осторожно: не поднимайте новую версию рядом со старой «на минутку» — сначала остановить, потом "
                  "запустить.",
            "de": "Wie Sie einen laufenden Server pflegen."
                  "\n\n"
                  "1. ==Ein Serverprozess je SQLite-Datei.== Starten Sie nie zwei Container auf demselben Volume — auch "
                  "nicht beim Ausrollen: die Sperren leben in einer JVM, zwei Prozesse verderben sich gegenseitig die "
                  "Schreibvorgänge.\n"
                  "2. Update: das Image ghcr.io/smogstate/loretile:<Version> (oder :latest), jedes Release auf GitHub "
                  "nennt sein Image. Halten Sie den alten Container an, starten Sie den neuen auf demselben Volume und "
                  "prüfen Sie die Version:\n\n" + UPGRADE + "\n\n"
                  "3. Der einmalige Neubau. Die Wahrheit eines Graphen sind seine Ereignisse; die Tabellen, aus denen "
                  "der Server antwortet, sind die Projektion, abgeleitet aus den Ereignissen. Ändert ein neues Release "
                  "die Tabellen der Projektion, legt der Server sie beim Start neu an (im Log: „projection tables made "
                  "again for a new layout“), und jeder Graph wird beim ersten Lesen aus seinen Ereignissen neu gebaut "
                  "(„projection of … rebuilt: … events in … ms“). Ändert sich nur die Berechnung des Graphen, werden die "
                  "Graphen einzeln im Hintergrund neu gebaut, die alten Zeilen antworten so lange, und Änderungen werden "
                  "angenommen („… rebuilt aside and swapped in“); bricht ein Stopp das ab, macht der nächste Start "
                  "weiter. Sie müssen nichts tun; große Graphen antworten beim ersten Mal langsamer.\n"
                  "4. Das Log: docker logs loretile, eine Zeile je Ereignis, mit Zeitstempel. Darin: „config reloaded“ "
                  "und „config reload failed“, „demo graph … seeded“, die Neubauten, „embedding cap reached“, „llm "
                  "call:“ für jeden Modellaufruf und „POST /api/… failed: …“ für eine gescheiterte Anfrage.\n"
                  "5. Speicher. Die Caches des Servers teilen sich [:server :cache-percent] (SERVER_CACHE_PERCENT, 40 %) "
                  "des JVM-Heaps; darüber hinaus fliegt das am längsten Ungenutzte raus und wird bei Bedarf neu gebaut. "
                  "Der Heap ist standardmäßig ein Viertel des Container-Speichers; mehr gibt -e "
                  "JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70. SQLite lebt außerhalb des Heaps: 64 MB Seiten-Cache und "
                  "bis zu 256 MB abgebildete Datei — lassen Sie dem Container diesen Spielraum."
                  "\n\n"
                  "Achtung: Starten Sie die neue Version nicht „kurz“ neben der alten — erst anhalten, dann starten.",
            "en": "How to look after a running server."
                  "\n\n"
                  "1. ==One server process per SQLite file.== Never run two containers on the same volume — a rolling "
                  "deploy included: the locks live inside one JVM, and two processes would spoil each other's writes.\n"
                  "2. Upgrades: the image ghcr.io/smogstate/loretile:<version> (or :latest); each release on GitHub "
                  "names its image. Stop the old container, start the new one on the same volume and check the "
                  "version:\n\n" + UPGRADE + "\n\n"
                  "3. The one-time rebuild. A graph's truth is its events; the tables the server answers from are the "
                  "projection, derived from the events. If a new release changes the projection's tables, the server "
                  "makes them again at start (the log: “projection tables made again for a new layout”) and rebuilds "
                  "each graph from its events on first read (“projection of … rebuilt: … events in … ms”). If only the "
                  "fold changed, the graphs are rebuilt in the background one at a time while the old rows keep "
                  "answering and edits are taken (“… rebuilt aside and swapped in”); a stop midway is taken up again "
                  "at the next start. No step of yours; large graphs answer slower that first time.\n"
                  "4. The log: docker logs loretile, one timestamped line per event. In it: “config reloaded” and "
                  "“config reload failed”, “demo graph … seeded”, the rebuilds, “embedding cap reached”, “llm call:” "
                  "for every model call and “POST /api/… failed: …” for a request that failed.\n"
                  "5. Memory. The server's caches share [:server :cache-percent] (SERVER_CACHE_PERCENT, 40 %) of the "
                  "JVM's heap; past it, what was used longest ago is dropped and built again when asked for. The heap "
                  "is a quarter of the container's memory by default; give it more with -e "
                  "JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70. SQLite lives outside the heap: a 64 MB page cache and up "
                  "to 256 MB of the file mapped — leave the container that much room."
                  "\n\n"
                  "Pitfall: do not start the new version beside the old one “just for a minute” — stop first, then start.",
        },
        example={
            "ru": "Пятница, обновление с 0.62 на 0.63.\n"
                  "1. Сначала онлайн-копия базы (следующая тема) — сервер работает, пользователи ничего не замечают.\n"
                  "2. docker stop loretile && docker rm loretile.\n"
                  "3. docker run … ghcr.io/smogstate/loretile:0.63.0 на том же томе loretile.\n"
                  "4. curl …/api/version → {\"version\": \"0.63.0\"}. В журнале: таблицы проекции созданы заново.\n"
                  "5. Первое открытие urn:acme:platform:landscape занимает дольше обычного — граф пересобирается из "
                  "событий, журнал пишет, сколько это заняло. Дальше как прежде.\n"
                  "Чего не делали: не поднимали 0.63 рядом с работающей 0.62 на том же томе.",
            "de": "Freitag, Update von 0.62 auf 0.63.\n"
                  "1. Zuerst eine Sicherung im Betrieb (nächstes Thema) — der Server läuft, niemand merkt etwas.\n"
                  "2. docker stop loretile && docker rm loretile.\n"
                  "3. docker run … ghcr.io/smogstate/loretile:0.63.0 auf demselben Volume loretile.\n"
                  "4. curl …/api/version → {\"version\": \"0.63.0\"}. Im Log: die Tabellen der Projektion neu angelegt.\n"
                  "5. Das erste Öffnen von urn:acme:platform:landscape dauert länger — der Graph wird aus seinen "
                  "Ereignissen neu gebaut, das Log sagt, wie lange. Danach wie gewohnt.\n"
                  "Was nicht geschah: 0.63 neben der laufenden 0.62 auf demselben Volume zu starten.",
            "en": "Friday, an upgrade from 0.62 to 0.63.\n"
                  "1. First an online copy of the database (next topic) — the server runs, nobody notices.\n"
                  "2. docker stop loretile && docker rm loretile.\n"
                  "3. docker run … ghcr.io/smogstate/loretile:0.63.0 on the same volume loretile.\n"
                  "4. curl …/api/version → {\"version\": \"0.63.0\"}. The log: the projection's tables made again.\n"
                  "5. The first open of urn:acme:platform:landscape takes longer — the graph is rebuilt from its events, "
                  "and the log says how long it took. Then it is as before.\n"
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
            sc(ru=("После обновления в журнале «projection tables made again for a new layout», а большой граф в первый раз "
                   "открывается медленно. Что делать?",
                   ["Восстановить вчерашнюю копию базы",
                    "Ничего: каждый граф один раз пересобирается из событий",
                    "Перезапустить сервер ещё раз",
                    "Заново загрузить каждый граф из экспорта"], 1),
               de=("Nach dem Update steht im Log „projection tables made again for a new layout“, und ein großer Graph "
                   "öffnet sich beim ersten Mal langsam. Was tun Sie?",
                   ["Die Sicherung von gestern zurückspielen",
                    "Nichts: jeder Graph wird einmal aus seinen Ereignissen neu gebaut",
                    "Den Server noch einmal neu starten",
                    "Jeden Graphen aus einem Export neu laden"], 1),
               en=("After an upgrade the log says “projection tables made again for a new layout”, and a big graph opens "
                   "slowly the first time. What do you do?",
                   ["Restore yesterday's copy of the database",
                    "Nothing: each graph is rebuilt from its events once",
                    "Restart the server once more",
                    "Load every graph again from an export"], 1)),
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
    # ------------------------------------------------------------------ 5
    dict(
        id="use-backups",
        kind=":procedure",
        requires=["use-operate"],
        source="src-install",
        title={"ru": "Резервная копия и восстановление",
               "de": "Sicherung und Wiederherstellung",
               "en": "Backups and restoring"},
        definition={
            "ru": "Всё, что хранит сервер, лежит в одном файле SQLite на томе. Копия — при остановленном сервере или "
                  "онлайн через sqlite3 .backup; восстановление — остановить, вернуть файл, запустить.",
            "de": "Alles, was der Server hält, liegt in einer SQLite-Datei auf dem Volume. Gesichert wird bei "
                  "angehaltenem Server oder im Betrieb mit sqlite3 .backup; wiederhergestellt: anhalten, Datei "
                  "zurücklegen, starten.",
            "en": "Everything the server keeps is in one SQLite file on the volume. Copy it with the server stopped, or "
                  "online with sqlite3 .backup; restoring is stop, put the file back, start.",
        },
        explain={
            "ru": "Что в файле /var/lib/loretile/loretile.sqlite3: события каждого графа (правда) и проекция (выводится "
                  "из них), ждущие изменения, сохранённые виды, номера удалённых графов, векторы и дневной счёт "
                  "эмбеддингов. Чего в нём нет: вашего файла настроек и файла токена — храните их сами; настроек "
                  "людей — дневного лимита ассистента, имени автора: они в браузере каждого."
                  "\n\n"
                  "1. При остановленном сервере: docker stop loretile, скопируйте loretile.sqlite3 — и "
                  "loretile.sqlite3-wal рядом, если он есть: база работает в режиме WAL, последние записи могут быть "
                  "ещё там, — потом docker start loretile.\n"
                  "2. Онлайн: .backup делает целостную копию, пока сервер отвечает. sqlite3 в образе нет — запускайте "
                  "его на хосте, в папке тома:\n\n" + BACKUP + "\n\n"
                  "3. Восстановление: остановите сервер, удалите loretile.sqlite3-wal и loretile.sqlite3-shm, оставшиеся "
                  "от текущего файла, положите копию на место loretile.sqlite3, запустите:\n\n" + RESTORE + "\n\n"
                  "Образ работает от пользователя loretile: cp поверх существующего файла сохраняет его владельца. "
                  "Копия от более старого релиза подходит — сервер пересоберёт что нужно, как после обновления.\n"
                  "4. Проверьте: /api/health → ok, страница «Графы» показывает графы на момент копии. Всё, что было "
                  "после копии, потеряно; граф, удалённый после неё, вернулся."
                  "\n\n"
                  "==Никогда не копируйте файл обычным cp, пока сервер работает:== копия поймает полузаписанные страницы "
                  "и не возьмёт того, что ещё лежит в -wal, — она не откроется или будет без последних правок.",
            "de": "Was in /var/lib/loretile/loretile.sqlite3 liegt: die Ereignisse jedes Graphen (die Wahrheit) und die "
                  "Projektion (aus ihnen abgeleitet), wartende Änderungen, gespeicherte Ansichten, die Kennungen "
                  "gelöschter Graphen, die Vektoren und der Tageszähler der Embeddings. Was nicht darin liegt: Ihre "
                  "Konfigurationsdatei und die Token-Datei — die sichern Sie selbst; die Einstellungen der Personen — "
                  "das Tageslimit des Assistenten, der Autorenname: die liegen im Browser jedes Einzelnen."
                  "\n\n"
                  "1. Bei angehaltenem Server: docker stop loretile, loretile.sqlite3 kopieren — und "
                  "loretile.sqlite3-wal daneben, falls vorhanden: die Datenbank läuft im WAL-Modus, die letzten "
                  "Schreibvorgänge können noch dort liegen —, dann docker start loretile.\n"
                  "2. Im Betrieb: .backup macht eine stimmige Kopie, während der Server antwortet. sqlite3 ist nicht im "
                  "Image — starten Sie es auf dem Host, im Ordner des Volumes:\n\n" + BACKUP + "\n\n"
                  "3. Wiederherstellen: Server anhalten, die von der aktuellen Datei übrigen loretile.sqlite3-wal und "
                  "loretile.sqlite3-shm löschen, die Kopie als loretile.sqlite3 hinlegen, starten:\n\n" + RESTORE +
                  "\n\n"
                  "Das Image läuft als Benutzer loretile: cp über eine vorhandene Datei behält deren Besitzer. Eine "
                  "Kopie aus einem älteren Release geht — der Server baut neu, was nötig ist, wie nach einem Update.\n"
                  "4. Prüfen: /api/health → ok, die Seite «Graphen» zeigt die Graphen zum Zeitpunkt der Kopie. Alles "
                  "danach ist verloren; ein danach gelöschter Graph ist wieder da."
                  "\n\n"
                  "==Kopieren Sie die Datei nie mit einfachem cp, während der Server läuft:== die Kopie erwischt halb "
                  "geschriebene Seiten und lässt aus, was noch in -wal liegt — sie öffnet sich nicht oder ihr fehlen "
                  "die letzten Änderungen.",
            "en": "What /var/lib/loretile/loretile.sqlite3 holds: every graph's events (the truth) and the projection "
                  "(derived from them), changesets waiting, saved views, the ids of deleted graphs, the vectors and the "
                  "day's embedding count. What it does not hold: your config file and token file — keep those "
                  "yourself; people's own settings — the assistant's daily limit, the author name: those live in each "
                  "person's browser."
                  "\n\n"
                  "1. With the server stopped: docker stop loretile, copy loretile.sqlite3 — and loretile.sqlite3-wal "
                  "beside it, if there is one: the database runs in WAL mode and the last writes may still sit there — "
                  "then docker start loretile.\n"
                  "2. Online: .backup makes a consistent copy while the server keeps answering. sqlite3 is not in the "
                  "image — run it on the host, in the volume's folder:\n\n" + BACKUP + "\n\n"
                  "3. Restoring: stop the server, delete the loretile.sqlite3-wal and loretile.sqlite3-shm left from the "
                  "current file, put the copy in place as loretile.sqlite3, start:\n\n" + RESTORE + "\n\n"
                  "The image runs as the user loretile: cp over the existing file keeps its owner. A copy from an older "
                  "release is fine — the server rebuilds what it needs, as after an upgrade.\n"
                  "4. Check: /api/health → ok, the “Graphs” page lists the graphs as they were at the copy. Everything "
                  "after it is lost; a graph deleted after it is back."
                  "\n\n"
                  "==Never copy the file with a plain cp while the server runs:== the copy catches half-written pages "
                  "and misses what still sits in -wal — it will not open, or it lacks the last edits.",
        },
        example={
            "ru": "Ночная копия и одна неудачная миграция.\n"
                  "1. Cron на хосте каждую ночь в 02:00 запускает sqlite3 … \".backup /backup/loretile-<дата>.sqlite3\" — "
                  "сервер работает, люди ничего не замечают. Рядом в архив идут config.edn и token.clj.\n"
                  "2. Во вторник скрипт другой системы по ошибке заменил полграфа «Платформа — продакшен».\n"
                  "3. docker stop loretile; в папке тома удаляют loretile.sqlite3-wal и -shm, кладут ночную копию "
                  "поверх loretile.sqlite3; docker start loretile.\n"
                  "4. /api/health → ok; граф снова как в 02:00. Правки команды за утро вносят заново.",
            "de": "Eine nächtliche Sicherung und eine misslungene Migration.\n"
                  "1. Ein Cron auf dem Host startet jede Nacht um 02:00 sqlite3 … \".backup "
                  "/backup/loretile-<Datum>.sqlite3\" — der Server läuft, niemand merkt etwas. Mit ins Archiv gehen "
                  "config.edn und token.clj.\n"
                  "2. Am Dienstag ersetzt ein Skript eines anderen Systems versehentlich den halben Graphen «Plattform — "
                  "Produktion».\n"
                  "3. docker stop loretile; im Ordner des Volumes werden loretile.sqlite3-wal und -shm gelöscht, die "
                  "nächtliche Kopie über loretile.sqlite3 gelegt; docker start loretile.\n"
                  "4. /api/health → ok; der Graph steht wieder wie um 02:00. Die Änderungen des Teams vom Vormittag "
                  "werden neu eingetragen.",
            "en": "A nightly copy and one migration gone wrong.\n"
                  "1. A cron job on the host runs sqlite3 … \".backup /backup/loretile-<date>.sqlite3\" every night at "
                  "02:00 — the server runs, nobody notices. config.edn and token.clj go into the archive beside it.\n"
                  "2. On Tuesday another system's script replaces half of “Platform — production” by mistake.\n"
                  "3. docker stop loretile; in the volume's folder they delete loretile.sqlite3-wal and -shm and put "
                  "the nightly copy over loretile.sqlite3; docker start loretile.\n"
                  "4. /api/health → ok; the graph is as it was at 02:00. The team's edits from that morning are made "
                  "again.",
        },
        items=[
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
            sc(ru=("Вы восстанавливаете копию. Рядом с текущим loretile.sqlite3 лежат loretile.sqlite3-wal и -shm. Что с ними?",
                   ["Оставить: в них последние правки",
                    "Удалить до того, как положить копию",
                    "Переименовать копию в loretile.sqlite3-wal",
                    "Скопировать их внутрь копии"], 1),
               de=("Sie spielen eine Sicherung zurück. Neben der aktuellen loretile.sqlite3 liegen loretile.sqlite3-wal "
                   "und -shm. Was tun Sie damit?",
                   ["Liegen lassen: darin stecken die letzten Änderungen",
                    "Löschen, bevor die Kopie hingelegt wird",
                    "Die Kopie in loretile.sqlite3-wal umbenennen",
                    "Sie in die Kopie hineinkopieren"], 1),
               en=("You are restoring a copy. Beside the current loretile.sqlite3 sit loretile.sqlite3-wal and -shm. What "
                   "about them?",
                   ["Leave them: they hold the last edits",
                    "Delete them before putting the copy in place",
                    "Rename the copy to loretile.sqlite3-wal",
                    "Copy them into the backup"], 1)),
            sc(ru=("Чего НЕТ в копии loretile.sqlite3?",
                   ["Сохранённых видов",
                    "Ждущих изменений",
                    "Номеров удалённых графов",
                    "Дневного лимита ассистента, который задал каждый"], 3),
               de=("Was ist NICHT in einer Kopie von loretile.sqlite3?",
                   ["Die gespeicherten Ansichten",
                    "Die wartenden Änderungen",
                    "Die Kennungen gelöschter Graphen",
                    "Das Tageslimit des Assistenten, das jeder gesetzt hat"], 3),
               en=("What is NOT in a copy of loretile.sqlite3?",
                   ["The saved views",
                    "The changesets waiting",
                    "The ids of deleted graphs",
                    "The assistant's daily limit each person set"], 3)),
        ],
    ),
]
