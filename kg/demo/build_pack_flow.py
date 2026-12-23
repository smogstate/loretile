#!/usr/bin/env python3
"""Builds kg/demo/pack-flow.{ru,de,en}.edn — «Flow», the shipped PACK of
Flow's definitions (wiki/Flow.md § 2): urn:loretile:pack:flow, the types and
interfaces Flow's engine runs. A client's ontology INCLUDES it («Lending»,
build_lending.py): its case type implements `flow/Case`, its roles
`flow/Performer`; a definitions graph on that ontology holds processes,
steps, tasks, tables, operations, mappings, channel instances and test cases
as nodes of the pack's types; cases graphs hold the RECORDS (step runs,
decisions, receipts) Flow writes. Seeded on every server, read-only, its
version published at seed from :pack-version; a change to it is a new
version (grow by adding: a removal or a tightened field takes a new major).

It includes «Core» 1.0.0 (build_pack_core.py): a performer is a
`core/Party` (a role answers for what it owns), a process is `core/Owned`
(`core/owned-by` its owner), an operation `core/Documented`, a receipt's
pack version `core/semver` — Core's words, not a second copy of them.

What 1.0.0 holds is what slice 3 runs first (sequential steps, loops, human
tasks with forms, decision tables, a call on one channel, receipts) plus the
AI step's task (cheap, consistent). 1.1.0 ADDS fork/join and the saga
(slice 5): a step's `split` (parallel) or `split-over` (one branch per item
of a list field of the case), a join step's `join` (all / first / n-of-m
with `join-n`) and `branch-errors` (fail-fast / collect), a call step's
compensating operation (`undo`, its request mapped from the original's
reply by `undo-with`) or `pivot` («undo: none»), a step run's `branch` and
a receipt's `compensates`. 1.2.0 ADDS the HTTP channel (slice 6): a
channel's `auth` scheme (none / bearer / basic / api-key / oauth2 client
credentials — the secrets themselves are bound per environment, never
here) and `api-key-header`; an operation's `business-errors` (the 4xx
statuses that are a business refusal: the saga runs), `callback` (the type
of the message the far side posts back later — the call is accepted, the
step waits for it), `correlate-by` (how that message names the call), and
the relation `reply-with` (Operation → Mapping: the reply mapped into the
operation's output type). 1.3.0 ADDS entity workflows (slice 6b,
wiki/Flow.md § 8a): a process's `entity` (the type of the EXISTING node in
a data graph it follows — its case is then a shadow case in the records
graph), a case's `entity-graph` and `entity-node` (the shadow case names
the entity it follows, in another graph), and a step run's
`caused-by-event` (the id of the event, in that other graph, that started
it — an edge cannot cross graphs). 1.4.0 ADDS working time, documents and
message templates (slice 7): the value types `date`, `clock-time` and
`document` (a document a person uploaded — its bytes in the document store,
never in the graph; `upload: true`: the value is the reference an add-on's
edge returns for an uploaded file), a calendar's `holidays`, `opens` and
`closes`, a step's `business-deadline` (counted in WORKING time on its
process's calendar), the interface `DocumentStore` (a ChannelOut:
`max-bytes`, `media-types`) and a process's `keeps-documents-in`, the record
`Document` (`attached-to` its case, `caused-by` its step run), the type
`MessageTemplate` (`subject`, `text`, `html` — {{name}} placeholders filled
from the step's mapping) and a put step's `sends`, and a receipt's
`recipient-hash` and `on-behalf-of`. 1.5.0 ADDS AI steps (slice 8, wiki/Flow.md
§ 9, § 9b, § 10c): an AI task's gateway task (`model-task`), its PINNED model
id (`model`), `samples` (asked k times: agreement), `misfit-retries`,
`max-tokens`; the type `ModelGateway` (Loretile's own AI gateway, a
first-party channel); a decision step's LADDER — rules (its table, `climb-on`
the result that climbs), then AI tasks (`escalates-to`, by `order`), then a
person (`human-task`) — with `auto-threshold` (the Wilson lower bound of
measured accuracy an AI answer must reach to be taken), `min-labels`,
`spot-check` (the share of auto answers a person also decides, the suggestion
hidden) and `person-only` outcomes; a human step `advised-by` an AI step (its
answer shown as advice); `EvalSet` and `EvalCase` (the release gate's evals);
the `CallProcessStep` (`may-start` its allowed children, `wait`, `choose-by`),
a process's budgets (`max-depth`, `max-children`, `ai-token-budget`) and a
case's `called-by`; a receipt's `ai-model`, `provider`, `tokens-in`,
`tokens-out`, `latency-ms`, `result-hash`, `audit-ref`; a decision's `rung` and
`evidence`. Wizards, triggers, harnesses, sandboxes and AI sessions wait
(wiki/Flow.md § 2.3).

Same conventions as build_platform.py: every translatable string next to its
Russian original, the same ids in every locale. Regenerate:
python3 kg/demo/build_pack_flow.py"""
from build_platform import L, LOCS, edn, log, tr

T0 = 1757250000000
VERSION = "1.5.0"   # 1.5.0: AI steps, the decision ladder, eval sets, call process (slice 8); 1.0.1: TestCase `copy: false`; 1.1.0: fork/join and saga; 1.2.0: the HTTP channel; 1.3.0: entity workflows;
                    # 1.4.0: working time, documents, message templates — each ADDED only
CORE = "urn:loretile:pack:core:1.0.0"   # included, prefix «core»
WRITER = "flow"                          # the named client Flow writes as (Sign-In slice 2)

STATE = {"running": L("Идёт", "Running", "Läuft"),
         "parked": L("Остановлено", "Parked", "Angehalten"),
         "completed": L("Завершено", "Completed", "Abgeschlossen"),
         "cancelled": L("Отменено", "Cancelled", "Abgebrochen"),
         "failed": L("Сбой", "Failed", "Fehlgeschlagen")}
STATUS = {"success": L("Успех", "Success", "Erfolg"), "error": L("Ошибка", "Error", "Fehler")}
ERROR = {"technical": L("Техническая", "Technical", "Technisch"),
         "business": L("Бизнес-правило", "Business rule", "Geschäftsregel"),
         "refused": L("Отказ", "Refused", "Abgelehnt"),
         "timeout": L("Время вышло", "Timed out", "Zeitüberschreitung"),
         "outcome-unknown": L("Исход неизвестен", "Outcome unknown", "Ergebnis unbekannt")}
HIT = {"first": L("Первая подходящая строка", "First matching row", "Erste passende Zeile"),
       "collect": L("Все подходящие строки", "Every matching row", "Alle passenden Zeilen")}
BUDGET = {"escalate": L("Передать человеку", "Hand to a person", "An einen Menschen geben"),
          "fail": L("Завершить со сбоем", "Fail", "Fehlschlagen")}
METHOD = {m: m for m in ("GET", "POST", "PUT", "PATCH", "DELETE")}
SPLIT = {"parallel": L("Параллельно", "In parallel", "Parallel")}
JOIN = {"all": L("Все ветви", "Every branch", "Alle Zweige"),
        "first": L("Первая ветвь", "The first branch", "Der erste Zweig"),
        "n-of-m": L("N ветвей", "N of the branches", "N der Zweige")}
BRANCH_ERRORS = {"fail-fast": L("Прервать при первой ошибке", "Stop at the first error", "Beim ersten Fehler abbrechen"),
                 "collect": L("Собрать ошибки и ждать", "Collect the errors and wait", "Fehler sammeln und warten")}
AUTH = {"none": L("Без входа", "None", "Keine"),
        "bearer": L("Токен (Bearer)", "Bearer token", "Bearer-Token"),
        "basic": L("Логин и пароль (Basic)", "User and password (basic)", "Benutzer und Passwort (Basic)"),
        "api-key": L("Ключ API в заголовке", "API key in a header", "API-Schlüssel im Header"),
        "oauth2-client-credentials": L("OAuth2, учётные данные клиента", "OAuth2 client credentials", "OAuth2-Client-Credentials")}
RUNG = {"rules": L("Правила", "Rules", "Regeln"), "ai": L("ИИ", "AI", "KI"), "person": L("Человек", "Person", "Mensch")}
DAYS = {"mon": L("Пн", "Mon", "Mo"), "tue": L("Вт", "Tue", "Di"), "wed": L("Ср", "Wed", "Mi"),
        "thu": L("Чт", "Thu", "Do"), "fri": L("Пт", "Fri", "Fr"), "sat": L("Сб", "Sat", "Sa"), "sun": L("Вс", "Sun", "So")}


def localized(x, loc, labels=False):
    """`x` with every L(…) replaced by its `loc` text — except enum labels,
    which keep every locale (the app shows the reader's)."""
    if isinstance(x, dict):
        if not labels and set(x) == set(LOCS):
            return tr(x, str(x))[loc]
        return {k: localized(v, loc, labels or k == "labels") for k, v in x.items()}
    if isinstance(x, list):
        return [localized(v, loc, labels) for v in x]
    return x


def f(words, **decl):
    """A field declaration: its sentence and its keys (`written_by` → `written-by` …)."""
    return {"description": words, **{k.replace("_", "-"): v for k, v in decl.items()}}



# (id, kind, title, definition, properties)
DECLS = [
    ("duration", ":value-type", L("Длительность", "Duration", "Dauer"),
     L("Длительность по ISO 8601: P2D, PT10M, P1DT12H.", "An ISO 8601 duration: P2D, PT10M, P1DT12H.",
       "Eine ISO-8601-Dauer: P2D, PT10M, P1DT12H."),
     {"base": "text", "pattern": "^P[0-9YMWDTHS]{1,24}$", "example": "P2D"}),
    # 1.4.0 — working time and documents
    ("date", ":value-type", L("Дата", "Date", "Datum"),
     L("Календарная дата, ГГГГ-ММ-ДД.", "A calendar date, YYYY-MM-DD.", "Ein Kalenderdatum, JJJJ-MM-TT."),
     {"base": "text", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}$", "example": "2026-12-24"}),
    ("clock-time", ":value-type", L("Время суток", "Time of day", "Uhrzeit"),
     L("Время на часах, ЧЧ:ММ, 24 часа.", "A time on the clock, HH:MM, 24 hours.", "Eine Uhrzeit, HH:MM, 24 Stunden."),
     # no groups in a pattern (typing/pattern-problem): ^([01][0-9]|2[0-3]):[0-5][0-9]$ as an alternation
     {"base": "text", "pattern": "^[01][0-9]:[0-5][0-9]$|^2[0-3]:[0-5][0-9]$", "example": "09:00"}),
    ("document", ":value-type", L("Документ", "Document", "Dokument"),
     L("Документ, который загрузил человек: его байты в хранилище документов, в графе — только отпечаток.",
       "A document a person uploaded: its bytes in the document store, only its hash in the graph.",
       "Ein Dokument, das ein Mensch hochgeladen hat: seine Bytes im Dokumentenspeicher, im Graphen nur sein Hash."),
     {"base": "text", "pattern": "^sha256:[0-9a-f]{64}$", "upload": True}),
    # --- interfaces a client's types implement (§ 2.2) ---
    ("Case", ":interface", L("Дело", "Case", "Fall"),
     L("То, что проходит процесс от начала до конца: заявка, заказ, обращение. Тип дела в онтологии клиента реализует его; его поля пишет только Flow.",
       "What a process carries from start to end: an application, an order, a claim. A client ontology's case type implements it; only Flow writes its fields.",
       "Was ein Prozess von Anfang bis Ende trägt: ein Antrag, eine Bestellung, eine Meldung. Der Falltyp einer Kundenontologie implementiert es; nur Flow schreibt seine Felder."),
     {"fields": {
         "initiator": f(L("Кто начал дело (id человека)", "Who started the case (a person's id)", "Wer den Fall begonnen hat (die Id einer Person)"),
                        value="text", min=1, written_by=WRITER),
         "release": f(L("Выпуск процесса, по которому идёт дело", "The process release the case runs on", "Das Prozess-Release, auf dem der Fall läuft"),
                      value="text", pattern="^r[0-9]{1,6}$", example="r3", written_by=WRITER),
         "state": f(L("Где дело сейчас", "Where the case stands", "Wo der Fall steht"),
                    value="text", enum=list(STATE), labels=STATE, written_by=WRITER),
         # 1.3.0 — an entity's SHADOW CASE (wiki/Flow.md § 8a) names the entity it follows: another graph's node
         "entity-graph": f(L("Граф данных, где живёт сущность, за которой идёт дело", "The data graph the entity the case follows lives in",
                             "Der Datengraph, in dem die Entität lebt, der der Fall folgt"), value="text", min=1, written_by=WRITER),
         "entity-node": f(L("Id узла сущности в том графе", "The entity's node id in that graph", "Die Knoten-Id der Entität in jenem Graphen"),
                          value="text", min=1, written_by=WRITER)}}),
    ("Performer", ":interface", L("Исполнитель", "Performer", "Ausführende Rolle"),
     L("Роль, которой поручают задачи; люди получают её через роли в системе входа.",
       "A role tasks are given to; people hold it through their roles in the sign-in system.",
       "Eine Rolle, der Aufgaben gegeben werden; Menschen haben sie über ihre Rollen im Anmeldesystem."),
     {"fields": {"idp-roles": f(L("Имена ролей в системе входа", "The role names in the sign-in system", "Die Rollennamen im Anmeldesystem"),
                                value="list", distinct=True, items={"value": "text", "min": 1})}}),
    ("Step", ":interface", L("Шаг", "Step", "Schritt"),
     L("Одна часть процесса; шаги связаны переходами «дальше».", "One part of a process; steps are joined by «next».",
       "Ein Teil eines Prozesses; Schritte sind durch „weiter“ verbunden."),
     {"fields": {"deadline": f(L("Сколько шаг может ждать", "How long the step may wait", "Wie lange der Schritt warten darf"), value="duration"),
                 # 1.4.0 — counted in WORKING time on the process's calendar: days whole working days, hours working hours
                 "business-deadline": f(L("Сколько шаг может ждать в рабочем времени календаря процесса: дни — рабочие дни, часы — рабочие часы",
                                          "How long the step may wait in its process calendar's working time: days are working days, hours working hours",
                                          "Wie lange der Schritt in der Arbeitszeit des Prozesskalenders warten darf: Tage sind Arbeitstage, Stunden Arbeitsstunden"),
                                        value="duration"),
                 # 1.1.0 — fork and join (wiki/Flow.md § 8b)
                 "split": f(L("Пути после шага идут параллельно: каждый подходящий переход «дальше» — ветвь",
                              "The ways forward run in parallel: each «next» the outcome takes is a branch",
                              "Die Wege danach laufen parallel: jedes „weiter“, das das Ergebnis nimmt, ist ein Zweig"),
                            value="text", enum=list(SPLIT), labels=SPLIT),
                 "split-over": f(L("Поле дела со списком: по ветви на каждый элемент", "A list field of the case: one branch per item",
                                   "Ein Listenfeld des Falls: ein Zweig je Element"), value="text", min=1),
                 "join": f(L("Шаг ждёт ветви: все, первую или N", "The step waits for the branches: every one, the first, or n of them",
                             "Der Schritt wartet auf die Zweige: alle, den ersten oder n davon"),
                           value="text", enum=list(JOIN), labels=JOIN),
                 "join-n": f(L("Сколько ветвей ждать при «N ветвей»", "How many branches «n of the branches» waits for",
                               "Auf wie viele Zweige „N der Zweige“ wartet"), value="integer", min=1, max=1000),
                 "branch-errors": f(L("Что делает ошибка ветви; нет — прервать при первой", "What a branch's error does; absent — stop at the first",
                                      "Was der Fehler eines Zweigs bewirkt; fehlt — beim ersten abbrechen"),
                                    value="text", enum=list(BRANCH_ERRORS), labels=BRANCH_ERRORS)}}),
    ("Channel", ":interface", L("Канал", "Channel", "Kanal"),
     L("Граница, через которую Flow что-то отправляет или получает: разговор, граф, API, почта. Экземпляр канала не хранит секретов.",
       "A boundary Flow sends or receives through: a conversation, a graph, an API, mail. A channel instance holds no secrets.",
       "Eine Grenze, über die Flow sendet oder empfängt: ein Gespräch, ein Graph, eine API, Mail. Eine Kanalinstanz hält keine Geheimnisse."),
     {"fields": {
         "timeout": f(L("Сколько ждать ответа", "How long to wait for an answer", "Wie lange auf eine Antwort gewartet wird"), value="duration"),
         "retries": f(L("Сколько раз повторить неудачный вызов; нет — пока не получится",
                        "How many times a failed call is retried; absent — until it succeeds",
                        "Wie oft ein fehlgeschlagener Aufruf wiederholt wird; fehlt — bis er gelingt"),
                      value="integer", min=0, max=100),
         "rate": f(L("Сколько вызовов можно сделать: 50/s", "How many calls may be made: 50/s", "Wie viele Aufrufe erlaubt sind: 50/s"),
                   value="text", pattern="^[0-9]{1,6}/[smh]$", example="50/s"),
         # 1.2.0 — the HTTP channel: HOW it signs in; the secrets are bound per environment (Flow's config), never here
         "auth": f(L("Как канал входит: без входа, токен, логин и пароль, ключ API, OAuth2",
                     "How the channel signs in: none, a bearer token, user and password, an API key, OAuth2",
                     "Wie der Kanal sich anmeldet: keine, ein Bearer-Token, Benutzer und Passwort, ein API-Schlüssel, OAuth2"),
                   value="text", enum=list(AUTH), labels=AUTH),
         "api-key-header": f(L("Заголовок с ключом API; нет — X-API-Key", "The header carrying the API key; absent — X-API-Key",
                               "Der Header mit dem API-Schlüssel; fehlt — X-API-Key"),
                             value="text", pattern="^[A-Za-z0-9-]{1,64}$", example="X-API-Key")}}),
    ("ChannelOut", ":interface", L("Канал наружу", "Outbound channel", "Ausgehender Kanal"),
     L("Канал, в который шаг отправляет: письмо, вызов, запись.", "A channel a step puts into: a message, a call, a write.",
       "Ein Kanal, in den ein Schritt sendet: eine Nachricht, ein Aufruf, ein Schreiben."), {}),
    ("ChannelIn", ":interface", L("Канал внутрь", "Inbound channel", "Eingehender Kanal"),
     L("Канал, из которого шаг ждёт: ответ, событие, сообщение.", "A channel a step takes from: a reply, an event, a message.",
       "Ein Kanal, aus dem ein Schritt wartet: eine Antwort, ein Ereignis, eine Nachricht."), {}),
    ("Interactive", ":interface", L("Интерактивный канал", "Interactive channel", "Interaktiver Kanal"),
     L("Канал наружу, где человек может решить карточку задачи.", "An outbound channel where a person can decide a task card.",
       "Ein ausgehender Kanal, in dem ein Mensch eine Aufgabenkarte entscheiden kann."), {}),
    # 1.4.0 — where uploaded documents are kept (a store module, S3 first): address and credentials bound per environment
    ("DocumentStore", ":interface", L("Хранилище документов", "Document store", "Dokumentenspeicher"),
     L("Канал, в котором Flow хранит загруженные документы. Адрес и учётные данные задаются для каждой среды, не здесь.",
       "A channel Flow keeps uploaded documents in. Its address and credentials are bound per environment, never here.",
       "Ein Kanal, in dem Flow hochgeladene Dokumente aufbewahrt. Adresse und Zugangsdaten werden je Umgebung gebunden, nie hier."),
     {"fields": {
         "max-bytes": f(L("Самый большой документ, в байтах", "The largest document, in bytes", "Das größte Dokument, in Bytes"), value="integer", min=1),
         "media-types": f(L("Какие типы файлов принимаются", "The file types it takes", "Welche Dateitypen angenommen werden"),
                          value="list", distinct=True, items={"value": "text", "min": 1})}}),
    ("Recorded", ":interface", L("Запись Flow", "Flow record", "Flow-Eintrag"),
     L("То, что Flow записал по одной своей команде.", "What Flow wrote for one of its commands.", "Was Flow für einen seiner Befehle geschrieben hat."),
     {"fields": {
         "command": f(L("Id команды, записавшей это", "The id of the command that wrote it", "Die Id des Befehls, der es schrieb"),
                      value="text", min=1, required=True),
         "build": f(L("Сборка Flow, которая это выполнила", "The Flow build that ran it", "Der Flow-Build, der es ausführte"), value="text")}}),
    # --- definition types (§ 2.3) ---
    ("Process", None, L("Процесс", "Process", "Prozess"),
     L("Процесс, который Flow выполняет: шаги, переходы, кто решает. Дело создаётся по его типу дела.",
       "A process Flow runs: steps, transitions, who decides. A case is made of its case type.",
       "Ein Prozess, den Flow ausführt: Schritte, Übergänge, wer entscheidet. Ein Fall entsteht aus seinem Falltyp."),
     {"fields": {"case-type": f(L("Тип дела, которое процесс ведёт", "The case type the process carries", "Der Falltyp, den der Prozess trägt"),
                                value="type-ref", implements="Case", kinds=["type"], required=True),
                 # 1.3.0 — an entity workflow: the process follows an existing node of this type (its own changes are its takes)
                 "entity": f(L("Тип узла в графе данных, за которым идёт процесс: дело — его тень в графе записей",
                               "The type of the data graph's node the process follows: the case is its shadow in the records graph",
                               "Der Typ des Knotens im Datengraphen, dem der Prozess folgt: der Fall ist sein Schatten im Eintragsgraphen"),
                             value="type-ref", kinds=["type"]),
                 # 1.5.0 — budgets that flow down to the cases it calls (wiki/Flow.md § 10c): a child inherits what is left
                 "max-depth": f(L("Как глубоко дела могут вызывать дела; нет — 4", "How deep cases may call cases; absent — 4",
                                  "Wie tief Fälle Fälle aufrufen dürfen; fehlt — 4"), value="integer", min=1, max=10),
                 "max-children": f(L("Сколько дел может начать дело со всеми потомками; нет — 10", "How many cases a case and its descendants may start; absent — 10",
                                     "Wie viele Fälle ein Fall mit allen Nachkommen beginnen darf; fehlt — 10"), value="integer", min=0, max=1000),
                 "ai-token-budget": f(L("Сколько токенов ИИ может потратить дело со всеми потомками", "How many AI tokens a case and its descendants may spend",
                                        "Wie viele KI-Token ein Fall mit allen Nachkommen verbrauchen darf"), value="integer", min=1)}}),
    ("HumanStep", None, L("Шаг человека", "Human step", "Menschlicher Schritt"),
     L("Шаг, где человек решает карточку задачи с формой.", "A step where a person decides a task card with a form.",
       "Ein Schritt, in dem ein Mensch eine Aufgabenkarte mit Formular entscheidet."), {}),
    ("DecisionStep", None, L("Шаг решения", "Decision step", "Entscheidungsschritt"),
     L("Шаг, который решает по таблице решений — или по лестнице: правила, затем ИИ, затем человек.",
       "A step that decides by a decision table — or by a ladder: rules, then AI, then a person.",
       "Ein Schritt, der nach einer Entscheidungstabelle entscheidet — oder über eine Leiter: Regeln, dann KI, dann ein Mensch."),
     # 1.5.0 — the decision LADDER (wiki/Flow.md § 9b): confidence is MEASURED, never the model's own word
     {"fields": {
         "climb-on": f(L("Результат таблицы, с которым решение идёт выше по лестнице; нет — когда ни одна строка не подошла",
                         "The table's result that hands the decision up the ladder; absent — when no row matches",
                         "Das Ergebnis der Tabelle, das die Entscheidung die Leiter hinaufgibt; fehlt — wenn keine Zeile passt"), value="text", min=1),
         "auto-threshold": f(L("Нижняя граница Уилсона (95 %) измеренной точности, с которой ответ ИИ принимается сам; нет — никогда",
                               "The Wilson lower bound (95 %) of the measured accuracy an AI answer needs to be taken by itself; absent — never",
                               "Die Wilson-Untergrenze (95 %) der gemessenen Genauigkeit, mit der eine KI-Antwort von selbst gilt; fehlt — nie"),
                             value="number", min=0.5, max=0.9999),
         "min-labels": f(L("Сколько ответов людей нужно на исход, прежде чем ИИ решает сам; нет — 30",
                           "How many people's answers an outcome needs before the AI decides it alone; absent — 30",
                           "Wie viele Antworten von Menschen ein Ergebnis braucht, bevor die KI es allein entscheidet; fehlt — 30"),
                         value="integer", min=1, max=100000),
         "spot-check": f(L("Доля решений ИИ, которые человек решает ещё раз, не видя подсказки", "The share of AI decisions a person decides again, the suggestion hidden",
                           "Der Anteil der KI-Entscheidungen, die ein Mensch erneut entscheidet, ohne den Vorschlag zu sehen"), value="number", min=0, max=1),
         "person-only": f(L("Исходы, которые решает только человек", "The outcomes only a person decides", "Die Ergebnisse, die nur ein Mensch entscheidet"),
                          value="list", distinct=True, items={"value": "text", "min": 1})}}),
    ("PutStep", None, L("Шаг отправки", "Put step", "Sendeschritt"),
     L("Шаг, который отправляет сообщение в канал и не ждёт ответа.", "A step that puts a message into a channel and waits for no reply.",
       "Ein Schritt, der eine Nachricht in einen Kanal sendet und auf keine Antwort wartet."),
     {"fields": {"template": f(L("Шаблон сообщения", "The message template", "Die Nachrichtenvorlage"), value="text", min=1),
                 "recipient": f(L("Кому: initiator, роль или поле дела", "To whom: initiator, a role or a field of the case",
                                  "An wen: initiator, eine Rolle oder ein Feld des Falls"), value="text", min=1)}}),
    ("TakeStep", None, L("Шаг ожидания", "Take step", "Warteschritt"),
     L("Шаг, который ждёт сообщение из канала.", "A step that waits for a message from a channel.", "Ein Schritt, der auf eine Nachricht aus einem Kanal wartet."),
     {"fields": {"takes": f(L("Тип ожидаемого сообщения", "The type of the message it waits for", "Der Typ der erwarteten Nachricht"),
                            value="type-ref", kinds=["type"])}}),
    ("CallStep", None, L("Шаг вызова", "Call step", "Aufrufschritt"),
     L("Шаг, который вызывает операцию канала; ответ — результат шага.", "A step that calls a channel's operation; the reply is the step's result.",
       "Ein Schritt, der eine Operation eines Kanals aufruft; die Antwort ist sein Ergebnis."),
     # 1.1.0 — the saga (wiki/Flow.md § 8c): `undo` / `undo-with` are relations; the pivot is «undo: none»
     {"fields": {"pivot": f(L("Точка невозврата (undo: none): после неё сделанное раньше не откатывается",
                              "The pivot (undo: none): once it is done, nothing done before it is undone",
                              "Der Wendepunkt (undo: none): ist er getan, wird nichts davor rückgängig gemacht"), value="boolean")}}),
    ("AIStep", None, L("Шаг ИИ", "AI step", "KI-Schritt"),
     L("Шаг, который делает ИИ по своей задаче, в пределах её бюджета.", "A step an AI does by its task, within the task's budget.",
       "Ein Schritt, den eine KI nach ihrer Aufgabe erledigt, im Rahmen ihres Budgets."), {}),
    ("HumanTask", None, L("Задача человека", "Human task", "Menschliche Aufgabe"),
     L("Что решает человек: форма, которую он заполняет, возможные исходы, кто может и кто не может решить.",
       "What a person decides: the form they fill, the possible outcomes, who may and who may not decide.",
       "Was ein Mensch entscheidet: das Formular, die möglichen Ergebnisse, wer entscheiden darf und wer nicht."),
     {"fields": {
         "collects": f(L("Тип формы, которую заполняют", "The form's type", "Der Typ des Formulars"), value="type-ref", kinds=["type"], required=True),
         "outcomes": f(L("Возможные исходы", "The possible outcomes", "Die möglichen Ergebnisse"),
                       value="list", min=1, distinct=True, required=True, items={"value": "text", "min": 1}),
         "exclude-initiator": f(L("Начавший дело не решает", "Whoever started the case does not decide", "Wer den Fall begann, entscheidet nicht"), value="boolean")}}),
    ("AITask", None, L("Задача ИИ", "AI task", "KI-Aufgabe"),
     L("Что делает ИИ: подсказка, тип ответа, бюджет в ходах и нужен ли человек.",
       "What an AI does: the prompt, the answer's type, a budget in turns, and whether a person is needed.",
       "Was eine KI tut: der Prompt, der Typ der Antwort, ein Budget in Zügen und ob ein Mensch nötig ist."),
     {"fields": {
         "prompt": f(L("Подсказка", "The prompt", "Der Prompt"), value="text", min=1, required=True),
         "returns": f(L("Тип ответа", "The answer's type", "Der Typ der Antwort"), value="type-ref", kinds=["type"], required=True),
         "max-turns": f(L("Сколько ходов можно сделать", "How many turns it may take", "Wie viele Züge erlaubt sind"), value="integer", min=1, max=200),
         "human-needed": f(L("Человек смотрит ответ", "A person reviews the answer", "Ein Mensch prüft die Antwort"), value="boolean"),
         "on-budget": f(L("Что делать, когда ходы кончились", "What happens when the turns run out", "Was geschieht, wenn die Züge aufgebraucht sind"),
                        value="text", enum=list(BUDGET), labels=BUDGET),
         # 1.5.0 — a tool-less typed call through Loretile's AI gateway (wiki/Flow.md § 9)
         "model-task": f(L("Задача шлюза ИИ, которой отвечает ИИ-модель (её выбирает оператор сервера)", "The AI gateway's task whose AI model answers (the server's operator maps it)",
                           "Die Aufgabe des KI-Gateways, deren KI-Modell antwortet (der Betreiber des Servers ordnet sie zu)"),
                         value="text", pattern="^[a-z][a-z0-9-]{0,63}$", example="flow-assess"),
         "model": f(L("Id ИИ-модели у провайдера, закреплённый в выпуске: другой — новый выпуск", "The provider's AI model id this release pins: another one is a new release",
                      "Die Id des KI-Modells beim Anbieter, die dieses Release festlegt: eine andere ist ein neues Release"), value="text", min=1),
         "samples": f(L("Сколько раз спросить: ответы должны совпасть", "How many times to ask: the answers must agree", "Wie oft gefragt wird: die Antworten müssen übereinstimmen"),
                      value="integer", min=1, max=5),
         "misfit-retries": f(L("Сколько раз переспросить ответ, не подходящий к типу; нет — один", "How many times an answer that does not fit its type is asked again; absent — once",
                               "Wie oft eine Antwort, die nicht zu ihrem Typ passt, neu erfragt wird; fehlt — einmal"), value="integer", min=0, max=3),
         "max-tokens": f(L("Самый длинный ответ, в токенах", "The longest answer, in tokens", "Die längste Antwort, in Token"), value="integer", min=16, max=64000)}}),
    ("DecisionTable", None, L("Таблица решений", "Decision table", "Entscheidungstabelle"),
     L("Таблица, которая решает по входам дела; строки проверяются по порядку.",
       "A table that decides from a case's inputs; its rows are tried in order.",
       "Eine Tabelle, die aus den Eingaben eines Falls entscheidet; ihre Zeilen werden der Reihe nach geprüft."),
     {"fields": {
         "inputs": f(L("Поля дела, которые таблица читает", "The case's fields the table reads", "Die Felder des Falls, die die Tabelle liest"),
                     value="list", min=1, required=True, items={"value": "text", "min": 1}),
         "hit-policy": f(L("Какие строки дают ответ", "Which rows give the answer", "Welche Zeilen die Antwort geben"),
                         value="text", enum=list(HIT), labels=HIT)}}),
    ("DecisionRow", None, L("Строка таблицы решений", "Decision row", "Entscheidungszeile"),
     L("Одна строка таблицы: условия по входам (выражения ZEN как текст) и результат.",
       "One row of a table: a condition per input (ZEN expressions as text) and the result.",
       "Eine Zeile der Tabelle: eine Bedingung je Eingabe (ZEN-Ausdrücke als Text) und das Ergebnis."),
     {"fields": {
         "order": f(L("Место строки в таблице", "The row's place in the table", "Die Stelle der Zeile in der Tabelle"), value="integer", min=1, required=True),
         "cells": f(L("Условие для каждого входа, по порядку; - — любое", "A condition for each input, in order; - is any",
                      "Eine Bedingung je Eingabe, der Reihe nach; - ist beliebig"),
                    value="list", min=1, required=True, items={"value": "text", "min": 1}),
         "result": f(L("Что строка решает", "What the row decides", "Was die Zeile entscheidet"), value="text", min=1, required=True)}}),
    ("Operation", None, L("Операция", "Operation", "Operation"),
     L("Одна операция канала: что она принимает и что возвращает.", "One operation of a channel: what it takes and what it returns.",
       "Eine Operation eines Kanals: was sie annimmt und was sie zurückgibt."),
     {"fields": {
         "input": f(L("Тип запроса", "The request's type", "Der Typ der Anfrage"), value="type-ref", kinds=["type"]),
         "output": f(L("Тип ответа", "The reply's type", "Der Typ der Antwort"), value="type-ref", kinds=["type"]),
         "method": f(L("Метод HTTP", "The HTTP method", "Die HTTP-Methode"), value="text", enum=list(METHOD)),
         "path": f(L("Путь от адреса канала", "The path below the channel's address", "Der Pfad unter der Adresse des Kanals"),
                   value="text", pattern="^/\\S*$", example="/accounts"),
         "idempotent": f(L("Повтор с тем же id безопасен", "A repeat with the same id is safe", "Eine Wiederholung mit derselben Id ist sicher"), value="boolean"),
         "read-only": f(L("Ничего не меняет снаружи", "Changes nothing outside", "Ändert draußen nichts"), value="boolean"),
         # 1.2.0 — the HTTP channel
         "business-errors": f(L("Статусы 4xx — отказ по бизнес-правилу (дело откатывается); нет — 409 и 422",
                                "The 4xx statuses that are a business refusal (the case is compensated); absent — 409 and 422",
                                "Die 4xx-Status, die eine fachliche Ablehnung sind (der Fall wird kompensiert); fehlt — 409 und 422"),
                              value="list", distinct=True, items={"value": "integer", "min": 400, "max": 499}),
         "callback": f(L("Тип сообщения, которое придёт позже ответом на вызов; шаг его ждёт",
                         "The type of the message the far side posts back later; the step waits for it",
                         "Der Typ der Nachricht, die die Gegenseite später zurückschickt; der Schritt wartet darauf"),
                       value="type-ref", kinds=["type"]),
         "correlate-by": f(L("Выражение ZEN над ответом (reply), которым ответ-сообщение называет вызов; нет — id команды",
                             "A ZEN expression on the reply (reply) the callback names the call by; absent — the command id",
                             "Ein ZEN-Ausdruck über die Antwort (reply), mit dem der Rückruf den Aufruf nennt; fehlt — die Befehls-Id"),
                           value="text", min=1, example="reply.request_id")}}),
    ("Mapping", None, L("Сопоставление", "Mapping", "Zuordnung"),
     L("Как поля дела становятся полями запроса: одна запись на поле, значения — выражения ZEN.",
       "How a case's fields become a request's: one entry per target field, its value a ZEN expression.",
       "Wie die Felder eines Falls zu denen einer Anfrage werden: ein Eintrag je Zielfeld, sein Wert ein ZEN-Ausdruck."),
     {"fields": {"entries": f(L("Поле запроса → выражение", "Target field → expression", "Zielfeld → Ausdruck"),
                              value="map", required=True, values={"value": "text", "min": 1})}}),
    ("Conversation", None, L("Разговор", "Conversation", "Gespräch"),
     L("Канал Loretile: карточки задач в разговоре дела, во входящих людей.",
       "Loretile's channel: task cards in the case's conversation, in people's inboxes.",
       "Der Kanal von Loretile: Aufgabenkarten im Gespräch des Falls, im Eingang der Menschen."), {}),
    ("LoretileGraph", None, L("Граф Loretile", "Loretile graph", "Loretile-Graph"),
     L("Канал, которым Flow пишет записи дела в граф.", "The channel Flow writes a case's records into the graph through.",
       "Der Kanal, über den Flow die Einträge eines Falls in den Graphen schreibt."), {}),
    # 1.5.0 — Loretile's own AI gateway (api/llm), a first-party channel: Flow holds no provider key
    ("ModelGateway", None, L("Шлюз ИИ", "AI gateway", "KI-Gateway"),
     L("Шлюз ИИ сервера Loretile: ИИ-модель, ключи и дневной лимит — на сервере; Flow называет только задачу.",
       "The Loretile server's AI gateway: the AI model, the keys and the daily cap are the server's; Flow names only the task.",
       "Das KI-Gateway des Loretile-Servers: KI-Modell, Schlüssel und Tageslimit sind des Servers; Flow nennt nur die Aufgabe."), {}),
    ("CallProcessStep", None, L("Шаг вызова процесса", "Call process step", "Prozessaufruf-Schritt"),
     L("Шаг, который начинает дочернее дело другого процесса — только из разрешённых — и ждёт его или нет.",
       "A step that starts a child case of another process — only one it may start — and waits for it, or not.",
       "Ein Schritt, der einen Kindfall eines anderen Prozesses beginnt — nur eines erlaubten — und auf ihn wartet oder nicht."),
     {"fields": {
         "wait": f(L("Ждать конца дочернего дела; нет — ждать", "Wait for the child case to end; absent — wait",
                     "Auf das Ende des Kindfalls warten; fehlt — warten"), value="boolean"),
         "choose-by": f(L("Путь в данных дела, где правило или ИИ назвали процесс: steps.triage.process", "The path in the case's data where a rule or an AI named the process: steps.triage.process",
                          "Der Pfad in den Daten des Falls, wo eine Regel oder eine KI den Prozess nannte: steps.triage.process"),
                        value="text", pattern="^[A-Za-z_][A-Za-z0-9_.-]{0,200}$", example="steps.triage.process")}}),
    ("EvalSet", None, L("Набор оценки", "Eval set", "Evaluationssatz"),
     L("Случаи с входом и ожидаемым ответом для задачи ИИ; выпуск проходит его перед одобрением.",
       "Cases with an input and the expected answer for an AI task; a release passes it before it is approved.",
       "Fälle mit Eingabe und erwarteter Antwort für eine KI-Aufgabe; ein Release besteht ihn vor der Genehmigung."),
     {"copy": False, "fields": {
         "threshold": f(L("Какая доля случаев должна совпасть", "The share of cases that must match", "Der Anteil der Fälle, der übereinstimmen muss"),
                        value="number", min=0, max=1, required=True)}}),
    ("EvalCase", None, L("Случай оценки", "Eval case", "Evaluationsfall"),
     L("Один вход задачи ИИ и ответ, который от неё ждут, поле за полем.", "One input of an AI task and the answer expected of it, field by field.",
       "Eine Eingabe einer KI-Aufgabe und die erwartete Antwort, Feld für Feld."),
     {"copy": False, "fields": {
         "eval-input": f(L("Вход (JSON)", "The input (JSON)", "Die Eingabe (JSON)"), value="text", min=2, required=True),
         "expected": f(L("Ожидаемые поля ответа (JSON)", "The expected fields of the answer (JSON)", "Die erwarteten Felder der Antwort (JSON)"), value="text", min=2, required=True),
         "stub-answer": f(L("Ответ заглушки ИИ в CI (JSON); нет — ожидаемый", "The stub AI's answer in CI (JSON); absent — the expected one",
                            "Die Antwort der Stub-KI in CI (JSON); fehlt — die erwartete"), value="text", min=2)}}),
    ("Calendar", None, L("Календарь", "Calendar", "Kalender"),
     L("Рабочее время, по которому считаются сроки.", "The working time deadlines are counted in.", "Die Arbeitszeit, in der Fristen gezählt werden."),
     {"fields": {"zone": f(L("Часовой пояс", "The time zone", "Die Zeitzone"), value="text", min=1, example="Europe/Berlin"),
                 "workdays": f(L("Рабочие дни", "The working days", "Die Arbeitstage"),
                               value="list", distinct=True, items={"value": "text", "enum": list(DAYS), "labels": DAYS}),
                 # 1.4.0 — the working hours, and the days off
                 "holidays": f(L("Нерабочие праздничные дни", "The holidays: no working time", "Die Feiertage: keine Arbeitszeit"),
                               value="list", distinct=True, items={"value": "date"}),
                 "opens": f(L("Когда начинается рабочий день", "When the working day starts", "Wann der Arbeitstag beginnt"), value="clock-time"),
                 "closes": f(L("Когда кончается рабочий день", "When the working day ends", "Wann der Arbeitstag endet"), value="clock-time")}}),
    # 1.4.0 — a message a put step sends: {{name}} placeholders, each a target of the step's mapping
    ("MessageTemplate", None, L("Шаблон сообщения", "Message template", "Nachrichtenvorlage"),
     L("Тема и текст сообщения; {{имя}} заполняется из сопоставления шага — каждое имя одна из его целей.",
       "A message's subject and text; each {{name}} is filled from the step's mapping — every name one of its targets.",
       "Betreff und Text einer Nachricht; jedes {{name}} wird aus der Zuordnung des Schritts gefüllt — jeder Name eines ihrer Ziele."),
     {"fields": {
         "subject": f(L("Тема", "The subject", "Der Betreff"), value="text", min=1, required=True),
         "text": f(L("Текст", "The plain text", "Der Text"), value="text", min=1, required=True),
         "html": f(L("Текст в HTML", "The HTML text", "Der HTML-Text"), value="text")}}),
    ("TestCase", None, L("Тестовый случай", "Test case", "Testfall"),
     L("Дело с заданными входами, заглушками каналов и ожидаемым путём; выпуск проходит его перед публикацией.",
       "A case with given inputs, stubbed channels and the expected path; a release passes it before it is published.",
       "Ein Fall mit gegebenen Eingaben, simulierten Kanälen und dem erwarteten Weg; ein Release besteht ihn vor der Veröffentlichung."),
     # copy: false — a cases graph seeded from a release leaves test cases (their sample personal data) out
     {"copy": False, "fields": {
         "given": f(L("Поля дела", "The case's fields", "Die Felder des Falls"), value="text", min=2, required=True),
         "stubs": f(L("Ответы каналов по операциям", "The channels' replies per operation", "Die Antworten der Kanäle je Operation"), value="text", min=2),
         "inbound": f(L("Сообщения, приходящие по пути", "Messages arriving on the way", "Nachrichten, die unterwegs ankommen"), value="text", min=2),
         "people": f(L("Кто что решает", "Who decides what", "Wer was entscheidet"), value="text", min=2),
         "expect": f(L("Ожидаемый путь и исход", "The expected path and outcome", "Der erwartete Weg und das Ergebnis"), value="text", min=2, required=True)}}),
    # --- records (E8): written by Flow only, immutable once written ---
    ("StepRun", None, L("Выполнение шага", "Step run", "Schrittlauf"),
     L("Один проход дела через шаг: когда начался, когда кончился, с каким исходом.",
       "One pass of a case through a step: when it started, when it ended, with which outcome.",
       "Ein Durchlauf eines Falls durch einen Schritt: wann er begann, wann er endete, mit welchem Ergebnis."),
     {"record": True, "fields": {
         "started-at": f(L("Когда начался", "When it started", "Wann er begann"), value="date-time", required=True),
         "ended-at": f(L("Когда кончился", "When it ended", "Wann er endete"), value="date-time"),
         "outcome": f(L("Исход шага", "The step's outcome", "Das Ergebnis des Schritts"), value="text", min=1),
         "branch": f(L("Ветвь, в которой шёл шаг", "The branch the step ran in", "Der Zweig, in dem der Schritt lief"), value="text", min=1),
         # 1.3.0 — the event, in the entity's graph, that started the run (an edge cannot cross graphs)
         "caused-by-event": f(L("Id события в графе сущности, начавшего шаг", "The id of the event in the entity's graph that started it",
                                "Die Id des Ereignisses im Graphen der Entität, das ihn begann"), value="text", min=1)}}),
    ("Decision", None, L("Решение", "Decision", "Entscheidung"),
     L("Что таблица решила для дела: строка, входы и ход вычисления.", "What a table decided for a case: the row, the inputs and the trace.",
       "Was eine Tabelle für einen Fall entschied: die Zeile, die Eingaben und der Verlauf."),
     {"record": True, "fields": {
         "row": f(L("Сработавшая строка", "The row that matched", "Die Zeile, die zutraf"), value="integer", min=1),
         "input-values": f(L("Значения входов", "The input values", "Die Werte der Eingaben"), value="text"),
         "trace": f(L("Ход вычисления ZEN", "ZEN's trace", "Der Verlauf von ZEN"), value="text"),
         "table-hash": f(L("Отпечаток таблицы", "The table's hash", "Der Hash der Tabelle"), value="text", min=1),
         "engine-version": f(L("Версия ZEN", "ZEN's version", "Die Version von ZEN"), value="text"),
         # 1.5.0 — the ladder: who decided, and the measured evidence (never the model's own word)
         "rung": f(L("Кто решил: правила, ИИ или человек", "Who decided: the rules, an AI or a person", "Wer entschied: die Regeln, eine KI oder ein Mensch"),
                   value="text", enum=list(RUNG), labels=RUNG),
         "evidence": f(L("Измеренное основание: согласие, ответы людей, нижняя граница, порог (JSON)", "The measured evidence: agreement, people's answers, the lower bound, the threshold (JSON)",
                         "Die gemessene Grundlage: Übereinstimmung, Antworten von Menschen, die Untergrenze, die Schwelle (JSON)"), value="text")}}),
    ("Receipt", None, L("Квитанция", "Receipt", "Beleg"),
     L("След одного действия: вызова канала или решения человека — с успехом или ошибкой.",
       "The trace of one act: a channel call or a person's decision — a success or an error.",
       "Die Spur einer Handlung: eines Kanalaufrufs oder einer Entscheidung eines Menschen — Erfolg oder Fehler."),
     {"record": True, "fields": {
         "status": f(L("Успех или ошибка", "Success or error", "Erfolg oder Fehler"), value="text", enum=list(STATUS), labels=STATUS, required=True),
         "error-class": f(L("Какая ошибка", "Which kind of error", "Welche Art Fehler"), value="text", enum=list(ERROR), labels=ERROR),
         "message": f(L("Что сказал канал или человек", "What the channel or the person said", "Was der Kanal oder der Mensch sagte"), value="text"),
         "channel": f(L("Экземпляр канала", "The channel instance", "Die Kanalinstanz"), value="text", min=1),
         "by": f(L("Кто решил (id человека)", "Who decided (a person's id)", "Wer entschied (die Id einer Person)"), value="text", min=1),
         "pack-version": f(L("Версия пакета канала", "The channel pack's version", "Die Version des Kanalpakets"), value="core/semver"),
         "mapping-hash": f(L("Отпечаток сопоставления", "The mapping's hash", "Der Hash der Zuordnung"), value="text"),
         "at": f(L("Когда", "When", "Wann"), value="date-time"),
         "compensates": f(L("Команда, которую откатила эта компенсация", "The command this compensation undid", "Der Befehl, den diese Kompensation rückgängig machte"),
                          value="text", min=1),
         # 1.4.0 — never the address itself; a delegate's decision names whom it stood in for
         "recipient-hash": f(L("Отпечаток адреса, на который ушло сообщение (не сам адрес)", "The hash of the address a message went to (never the address)",
                               "Der Hash der Adresse, an die eine Nachricht ging (nie die Adresse)"),
                             value="text", pattern="^sha256:[0-9a-f]{64}$"),
         "on-behalf-of": f(L("Отсутствующий, за которого решил заместитель", "The absent person a delegate decided for",
                             "Die abwesende Person, für die eine Vertretung entschied"), value="text", min=1),
         # 1.5.0 — an AI call's receipt: the full prompt and answer are in Flow's audit store, never here
         "ai-model": f(L("ИИ-модель, которая ответила", "The AI model that answered", "Das KI-Modell, das antwortete"), value="text", min=1),
         "provider": f(L("Провайдер ИИ", "The AI provider", "Der KI-Anbieter"), value="text", min=1),
         "tokens-in": f(L("Токены запроса", "The request's tokens", "Die Token der Anfrage"), value="integer", min=0),
         "tokens-out": f(L("Токены ответа", "The answer's tokens", "Die Token der Antwort"), value="integer", min=0),
         "latency-ms": f(L("Сколько ждали ответа, мс", "How long the answer took, ms", "Wie lange die Antwort dauerte, ms"), value="integer", min=0),
         "result-hash": f(L("Отпечаток ответа", "The answer's hash", "Der Hash der Antwort"), value="text", pattern="^sha256:[0-9a-f]{64}$"),
         "audit-ref": f(L("Где полный запрос и ответ в журнале аудита Flow", "Where the full prompt and answer are in Flow's audit store",
                          "Wo Anfrage und Antwort vollständig im Audit-Speicher von Flow liegen"), value="text", min=1)}}),
    # 1.4.0 — a document a person uploaded: its bytes in the document store, this record in the cases graph
    ("Document", None, L("Документ", "Document", "Dokument"),
     L("Документ, загруженный в дело: имя, тип, размер и отпечаток; байты — в хранилище документов.",
       "A document uploaded into a case: its name, type, size and hash; the bytes are in the document store.",
       "Ein in einen Fall hochgeladenes Dokument: Name, Typ, Größe und Hash; die Bytes liegen im Dokumentenspeicher."),
     {"record": True, "fields": {
         "file-name": f(L("Имя файла", "The file's name", "Der Dateiname"), value="text", min=1, required=True),
         "media-type": f(L("Тип файла", "The file's type", "Der Dateityp"), value="text", min=1, required=True),
         "size-bytes": f(L("Размер, в байтах", "Its size, in bytes", "Die Größe, in Bytes"), value="integer", min=0, required=True),
         "sha256": f(L("Отпечаток SHA-256 байтов", "The SHA-256 of its bytes", "Der SHA-256 seiner Bytes"),
                     value="text", pattern="^[0-9a-f]{64}$", required=True),
         "store-key": f(L("Ключ документа в хранилище", "The document's key in the store", "Der Schlüssel des Dokuments im Speicher"),
                        value="text", min=1, required=True),
         "form-field": f(L("Поле формы, в которое его загрузили", "The form field it was uploaded into", "Das Formularfeld, in das es hochgeladen wurde"),
                         value="text", min=1)}}),
]

STEPS = ["HumanStep", "DecisionStep", "PutStep", "TakeStep", "CallStep", "AIStep", "CallProcessStep"]
RECORDS = ["StepRun", "Decision", "Receipt", "Document"]

# (from, relation, to, link rules); a relation's words once, in WORDS
IMPLEMENTS = ([(s, "implements", "Step") for s in STEPS] + [(r, "implements", "Recorded") for r in RECORDS] + [
    ("Process", "implements", "core/Owned"), ("Operation", "implements", "core/Documented"),
    ("Conversation", "implements", "Interactive"), ("Conversation", "implements", "ChannelIn"),
    ("LoretileGraph", "implements", "ChannelOut"), ("ModelGateway", "implements", "ChannelOut")])
EXTENDS = [("Performer", "extends", "core/Party"), ("ChannelOut", "extends", "Channel"),
           ("ChannelIn", "extends", "Channel"), ("Interactive", "extends", "ChannelOut"),
           ("DocumentStore", "extends", "ChannelOut")]   # 1.4.0

ONE = {"max": 1}
EXACTLY = {"min": 1, "max": 1}
NEXT_FIELDS = {"fields": {
    "outcomes": f(L("Исходы, ведущие сюда; нет — любой", "The outcomes that lead here; absent — any", "Die Ergebnisse, die hierher führen; fehlt — jedes"),
                  value="list", min=1, distinct=True, items={"value": "text", "min": 1}),
    "order": f(L("Какой переход пробовать раньше", "Which transition is tried first", "Welcher Übergang zuerst geprüft wird"), value="integer", min=1)}}

RELATIONS = [
    ("Step", "step-of", "Process", EXACTLY),
    ("Process", "starts-with", "Step", EXACTLY),
    ("Step", "next", "Step", NEXT_FIELDS),          # may loop: no «acyclic»
    ("Step", "on-deadline", "Step", ONE),
    ("Case", "current", "StepRun", ONE),
    ("HumanTask", "decidable-by", "Performer", {"min": 1}),
    ("AITask", "decidable-by", "Performer", None),
    ("Process", "decidable-by", "Performer", None),
    ("HumanTask", "excludes-decider-of", "HumanTask", None),
    ("HumanStep", "human-task", "HumanTask", EXACTLY),
    ("AIStep", "ai-task", "AITask", EXACTLY),
    ("AITask", "fallback-role", "Performer", ONE),
    ("AITask", "may-use", "Operation", None),
    ("AITask", "may-propose", "Operation", None),
    ("DecisionStep", "table", "DecisionTable", EXACTLY),
    ("Decision", "table", "DecisionTable", ONE),
    ("DecisionRow", "row-of", "DecisionTable", EXACTLY),
    ("CallStep", "operation", "Operation", EXACTLY),
    ("Step", "uses", "Channel", ONE),
    ("Step", "uses", "Mapping", ONE),
    ("Process", "calendar", "Calendar", ONE),
    ("TestCase", "tests", "Process", EXACTLY),
    ("StepRun", "run-of", "Step", EXACTLY),
    ("StepRun", "created", "Case", None),
    ("StepRun", "changed", "Case", None),
    ("StepRun", "read", "Case", None),
    ("Case", "caused-by", "StepRun", ONE),
    ("Decision", "caused-by", "StepRun", ONE),
    ("Receipt", "caused-by", "StepRun", ONE),
    ("StepRun", "decided-by", "Decision", ONE),
    # 1.1.0 — the saga
    ("CallStep", "undo", "Operation", ONE),
    ("CallStep", "undo-with", "Mapping", ONE),
    # 1.2.0 — the HTTP channel
    ("Operation", "reply-with", "Mapping", ONE),
    # 1.4.0 — documents and message templates
    ("Document", "attached-to", "Case", EXACTLY),
    ("Document", "caused-by", "StepRun", ONE),
    ("PutStep", "sends", "MessageTemplate", ONE),
    ("Process", "keeps-documents-in", "DocumentStore", ONE),
    # 1.5.0 — AI steps, the ladder, evals, processes calling processes
    ("DecisionStep", "escalates-to", "AITask", {"fields": {"order": NEXT_FIELDS["fields"]["order"]}}),
    ("DecisionStep", "human-task", "HumanTask", ONE),
    ("HumanStep", "advised-by", "AIStep", ONE),
    ("EvalSet", "evaluates", "AITask", EXACTLY),
    ("EvalCase", "eval-in", "EvalSet", EXACTLY),
    ("CallProcessStep", "may-start", "Process", {"min": 1}),
    ("Case", "called-by", "StepRun", ONE),
]

# relation → (label, inverse, description)
WORDS = {
    "step-of": (L("шаг процесса", "step of", "Schritt von"), L("состоит из шага", "has step", "hat Schritt"),
                L("A → B: шаг A входит в процесс B.", "A → B: step A belongs to process B.", "A → B: Schritt A gehört zu Prozess B.")),
    "starts-with": (L("начинается с", "starts with", "beginnt mit"), L("начинает", "starts", "beginnt"),
                    L("A → B: процесс A начинается шагом B.", "A → B: process A starts with step B.", "A → B: Prozess A beginnt mit Schritt B.")),
    "next": (L("дальше", "next", "weiter zu"), L("после", "comes after", "nach"),
             L("A → B: после шага A идёт шаг B, при исходах на переходе; может вести назад.",
               "A → B: after step A comes step B, for the outcomes on the link; it may lead back.",
               "A → B: nach Schritt A kommt Schritt B, für die Ergebnisse am Übergang; er darf zurückführen.")),
    "on-deadline": (L("по сроку дальше", "on deadline goes to", "bei Fristablauf weiter zu"), L("после срока шага", "follows the deadline of", "folgt der Frist von"),
                    L("A → B: когда срок шага A вышел, дело идёт в B.", "A → B: when step A's deadline passes, the case goes to B.",
                      "A → B: wenn die Frist von Schritt A abläuft, geht der Fall zu B.")),
    "current": (L("сейчас в", "currently at", "gerade bei"), L("текущее выполнение дела", "is the current run of", "ist der aktuelle Lauf von"),
                L("A → B: дело A сейчас в выполнении шага B.", "A → B: case A is now at step run B.", "A → B: Fall A ist gerade bei Schrittlauf B.")),
    "decidable-by": (L("решает", "decidable by", "entscheidbar durch"), L("может решать", "may decide", "darf entscheiden"),
                     L("A → B: задачу A (или отмену процесса A) может решить роль B.", "A → B: task A (or cancelling process A) may be decided by role B.",
                       "A → B: Aufgabe A (oder der Abbruch von Prozess A) darf von Rolle B entschieden werden.")),
    "excludes-decider-of": (L("не решает тот, кто решил", "excludes the decider of", "schließt den Entscheider aus von"),
                            L("исключает решившего из", "excludes its decider from", "schließt seinen Entscheider aus von"),
                            L("A → B: решивший задачу B не решает задачу A (четыре глаза).", "A → B: whoever decided task B may not decide task A (four eyes).",
                              "A → B: wer Aufgabe B entschied, entscheidet Aufgabe A nicht (vier Augen).")),
    "human-task": (L("задача человека", "human task", "menschliche Aufgabe"), L("задача шага", "is the task of", "ist die Aufgabe von"),
                   L("A → B: шаг A ставит человеку задачу B.", "A → B: step A gives a person task B.", "A → B: Schritt A gibt einem Menschen Aufgabe B.")),
    "ai-task": (L("задача ИИ", "AI task", "KI-Aufgabe"), L("задача шага", "is the task of", "ist die Aufgabe von"),
                L("A → B: шаг A поручает ИИ задачу B.", "A → B: step A gives an AI task B.", "A → B: Schritt A gibt einer KI Aufgabe B.")),
    "fallback-role": (L("если ИИ не справился", "falls back to", "fällt zurück auf"), L("подхватывает", "takes over from", "übernimmt von"),
                      L("A → B: когда ответ ИИ не подходит, задачу A решает роль B.", "A → B: when the AI's answer does not fit, role B decides task A.",
                        "A → B: wenn die Antwort der KI nicht passt, entscheidet Rolle B Aufgabe A.")),
    "may-use": (L("может читать", "may use", "darf nutzen"), L("доступна задаче", "is usable by", "nutzbar durch"),
                L("A → B: задача ИИ A может вызвать читающую операцию B.", "A → B: AI task A may call the read-only operation B.",
                  "A → B: KI-Aufgabe A darf die lesende Operation B aufrufen.")),
    "may-propose": (L("может предложить", "may propose", "darf vorschlagen"), L("предлагается задачей", "may be proposed by", "vorschlagbar durch"),
                    L("A → B: задача ИИ A может предложить операцию B; её одобряет человек.", "A → B: AI task A may propose operation B; a person approves it.",
                      "A → B: KI-Aufgabe A darf Operation B vorschlagen; ein Mensch genehmigt sie.")),
    "table": (L("по таблице", "decides by", "entscheidet nach"), L("таблица для", "is the table of", "ist die Tabelle von"),
              L("A → B: шаг (или решение) A решает по таблице B.", "A → B: step (or decision) A decides by table B.",
                "A → B: Schritt (oder Entscheidung) A entscheidet nach Tabelle B.")),
    "row-of": (L("строка таблицы", "row of", "Zeile von"), L("содержит строку", "has row", "hat Zeile"),
               L("A → B: строка A входит в таблицу B.", "A → B: row A belongs to table B.", "A → B: Zeile A gehört zu Tabelle B.")),
    "operation": (L("вызывает операцию", "calls", "ruft auf"), L("вызывается шагом", "is called by", "wird aufgerufen von"),
                  L("A → B: шаг A вызывает операцию B.", "A → B: step A calls operation B.", "A → B: Schritt A ruft Operation B auf.")),
    "uses": (L("использует", "uses", "nutzt"), L("используется шагом", "is used by", "wird genutzt von"),
             L("A → B: шаг A идёт через канал B (или переводит поля по сопоставлению B).", "A → B: step A goes through channel B (or maps fields by mapping B).",
               "A → B: Schritt A läuft über Kanal B (oder ordnet Felder nach Zuordnung B zu).")),
    "calendar": (L("по календарю", "keeps time by", "rechnet nach"), L("календарь процесса", "is the calendar of", "ist der Kalender von"),
                 L("A → B: сроки процесса A считаются по календарю B.", "A → B: process A's deadlines are counted by calendar B.",
                   "A → B: die Fristen von Prozess A werden nach Kalender B gezählt.")),
    "tests": (L("проверяет", "tests", "prüft"), L("проверяется", "is tested by", "wird geprüft von"),
              L("A → B: тестовый случай A проверяет процесс B.", "A → B: test case A tests process B.", "A → B: Testfall A prüft Prozess B.")),
    "run-of": (L("выполнение шага", "run of", "Lauf von"), L("выполнялся", "was run as", "lief als"),
               L("A → B: A — выполнение шага B.", "A → B: A is a run of step B.", "A → B: A ist ein Lauf von Schritt B.")),
    "created": (L("создал", "created", "erstellte"), L("создан выполнением", "was created by", "wurde erstellt von"),
                L("A → B: выполнение шага A создало B.", "A → B: step run A created B.", "A → B: Schrittlauf A erstellte B.")),
    "changed": (L("изменил", "changed", "änderte"), L("изменён выполнением", "was changed by", "wurde geändert von"),
                L("A → B: выполнение шага A изменило B.", "A → B: step run A changed B.", "A → B: Schrittlauf A änderte B.")),
    "read": (L("прочёл", "read", "las"), L("прочтён выполнением", "was read by", "wurde gelesen von"),
             L("A → B: выполнение шага A прочло B.", "A → B: step run A read B.", "A → B: Schrittlauf A las B.")),
    "caused-by": (L("из-за", "caused by", "verursacht durch"), L("вызвало", "caused", "verursachte"),
                  L("A → B: A записано выполнением шага B.", "A → B: A was written by step run B.", "A → B: A wurde von Schrittlauf B geschrieben.")),
    "decided-by": (L("решено", "decided by", "entschieden durch"), L("решило", "decided", "entschied"),
                   L("A → B: выполнение шага A решено решением B.", "A → B: step run A was decided by decision B.",
                     "A → B: Schrittlauf A wurde durch Entscheidung B entschieden.")),
    "undo": (L("откатывается операцией", "is undone by", "wird rückgängig gemacht durch"), L("откатывает", "undoes", "macht rückgängig"),
             L("A → B: если дело откатывается, сделанное шагом A отменяет операция B.",
               "A → B: when the case is compensated, operation B undoes what step A did.",
               "A → B: wird der Fall kompensiert, macht Operation B rückgängig, was Schritt A tat.")),
    "undo-with": (L("откат по сопоставлению", "undoes with", "macht rückgängig mit"), L("сопоставление отката", "maps the undo of", "ordnet die Kompensation zu von"),
                  L("A → B: запрос отката шага A строится по сопоставлению B из ответа исходного вызова (reply).",
                    "A → B: the request undoing step A is mapped by B from the original call's reply (reply).",
                    "A → B: die Anfrage, die Schritt A rückgängig macht, wird nach B aus der Antwort des ursprünglichen Aufrufs (reply) gebildet.")),
    "reply-with": (L("ответ по сопоставлению", "reads its reply with", "liest seine Antwort mit"), L("сопоставление ответа", "maps the reply of", "ordnet die Antwort zu von"),
                   L("A → B: ответ операции A (reply) переводится сопоставлением B в её тип ответа.",
                     "A → B: operation A's reply (reply) is mapped by B into its reply type.",
                     "A → B: die Antwort von Operation A (reply) wird nach B in ihren Antworttyp übertragen.")),
    "escalates-to": (L("если правила не решили, спросить", "escalates to", "eskaliert an"), L("ступень лестницы", "is a rung of", "ist eine Stufe von"),
                     L("A → B: когда правила шага A не решили, его решает задача ИИ B (по порядку), затем человек.",
                       "A → B: when step A's rules do not decide, AI task B decides it (in order), then a person.",
                       "A → B: entscheiden die Regeln von Schritt A nicht, entscheidet KI-Aufgabe B (der Reihe nach), dann ein Mensch.")),
    "advised-by": (L("с советом", "advised by", "beraten durch"), L("советует", "advises", "berät"),
                   L("A → B: карточка шага A показывает ответ шага ИИ B как совет; решает человек.",
                     "A → B: step A's card shows AI step B's answer as advice; the person decides.",
                     "A → B: die Karte von Schritt A zeigt die Antwort von KI-Schritt B als Rat; der Mensch entscheidet.")),
    "evaluates": (L("оценивает", "evaluates", "evaluiert"), L("оценивается набором", "is evaluated by", "wird evaluiert durch"),
                  L("A → B: набор оценки A проверяет задачу ИИ B.", "A → B: eval set A checks AI task B.", "A → B: Evaluationssatz A prüft KI-Aufgabe B.")),
    "eval-in": (L("случай набора", "case of", "Fall von"), L("содержит случай", "has case", "hat Fall"),
                L("A → B: случай оценки A входит в набор B.", "A → B: eval case A belongs to eval set B.", "A → B: Evaluationsfall A gehört zu Satz B.")),
    "may-start": (L("может начать", "may start", "darf beginnen"), L("начинается шагом", "may be started by", "darf begonnen werden von"),
                  L("A → B: шаг A может начать дочернее дело процесса B — и никакого другого.",
                    "A → B: step A may start a child case of process B — and of no other.",
                    "A → B: Schritt A darf einen Kindfall von Prozess B beginnen — und keines anderen.")),
    "called-by": (L("вызвано из", "called by", "aufgerufen von"), L("вызвало дело", "called the case", "rief den Fall auf"),
                  L("A → B: дочернее дело A начато выполнением шага B родительского дела.",
                    "A → B: child case A was started by the parent's step run B.",
                    "A → B: Kindfall A wurde vom Schrittlauf B des Elternfalls begonnen.")),
    "attached-to": (L("приложен к", "attached to", "angehängt an"), L("приложенный документ", "has the document", "hat das Dokument"),
                    L("A → B: документ A загружен в дело B.", "A → B: document A was uploaded into case B.", "A → B: Dokument A wurde in Fall B hochgeladen.")),
    "sends": (L("отправляет", "sends", "sendet"), L("отправляется шагом", "is sent by", "wird gesendet von"),
              L("A → B: шаг A отправляет сообщение по шаблону B.", "A → B: step A sends a message by template B.",
                "A → B: Schritt A sendet eine Nachricht nach Vorlage B.")),
    "keeps-documents-in": (L("хранит документы в", "keeps documents in", "bewahrt Dokumente auf in"),
                           L("хранит документы процесса", "keeps the documents of", "bewahrt die Dokumente auf von"),
                           L("A → B: документы, загруженные в дела процесса A, хранятся в B.",
                             "A → B: the documents uploaded into process A's cases are kept in B.",
                             "A → B: die in die Fälle von Prozess A hochgeladenen Dokumente liegen in B.")),
}


def pack(loc):
    events, ev = log("pkf", T0)
    ev([":graph-set", {":ontology": "ontology", ":title": "Flow", ":prefix": "flow", ":pack-version": VERSION}],
       # the include intent: Core's declarations arrive as `core/…` before Flow's own
       [":graph-set", {":includes": [CORE]}])
    for did, kind, title, definition, props in DECLS:
        n = {":status": ":accepted", ":title": tr(title, did)[loc], ":definition": tr(definition, did)[loc]}
        if kind:
            n = {":kind": kind, **n}
        if props:
            n[":properties"] = localized(props, loc)
        ev([":node-set", did, n])
    for a, rel, b in IMPLEMENTS + EXTENDS:
        ev([":edge-set", a, ":" + rel, b, {":status": ":accepted"}])
    for a, rel, b, rules in RELATIONS:
        label, inverse, desc = WORDS[rel]
        e = {":status": ":accepted", ":label": tr(label, rel)[loc], ":inverse": tr(inverse, rel)[loc],
             ":description": tr(desc, rel)[loc]}
        if rules:
            e[":properties"] = localized(rules, loc)
        ev([":edge-set", a, ":" + rel, b, e])
    return events


if __name__ == "__main__":
    out = {loc: pack(loc) for loc in LOCS}
    assert len({tuple(e[":ev/id"] for e in evs) for evs in out.values()}) == 1, "locale ev/id sequences diverged"
    for loc, evs in out.items():
        with open(__file__.replace("build_pack_flow.py", f"pack-flow.{loc}.edn"), "w") as fh:
            fh.write(f";; Shipped pack «Flow» {VERSION} (urn:loretile:pack:flow), the definitions Flow's engine runs. GENERATED by build_pack_flow.py.\n")
            for e in evs:
                fh.write(edn(e) + "\n")
    print(f"pack-flow.{{ru,de,en}}.edn: {len(out['en'])} events, {len(DECLS)} declarations, {len(RELATIONS)} relations, version {VERSION}")
