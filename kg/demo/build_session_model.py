#!/usr/bin/env python3
"""Builds kg/demo/session-model.{ru,de,en}.edn — the SESSION ONTOLOGY
(urn:loretile:model:session, wiki/Harness.md § 3.2): how the assistant
keeps what a sitting learns — the documents it read, their parts and the
passages it quotes, the candidates it proposes from them (each supported by
at least one passage), contradictions, questions, decisions, topics, results
kept out of the context, folds, and the transcript (turns, steps, tool
calls). Not domain content: the assistant's own memory, like the Learning
model a core ontology — seeded ALWAYS, read-only. Session graphs
(urn:loretile:session:<id>, the sessions database) are bound to it.

Same conventions as build_platform.py: every translatable string next to its
Russian original, the same ids in every locale. Regenerate:
python3 kg/demo/build_session_model.py"""
from build_platform import L, LOCS, edn, localize, tr

T0 = 1766500000000
# 1.1.0 (harness slice 2): the `session` prefix declared; a Passage's kind (quote · turn · inference)
# and quotes of a Turn, inferred-from; personal values vaulted (Candidate.personal, Passage.personal-quote);
# `became` the accepted node's graph and id; Contradiction concerns a Candidate's field (or the graph's
# value); a Question's conversation; a Decision chose a Passage. A changed shipped ontology needs a
# greater version (demos/publish-shipped!).
# 1.2.0 (harness slice 2, part C1 — the trajectory view): a Step records its model and task, its
# model calls, the reply's size, and how many times it was tried again and why (all optional).
VERSION = "1.2.0"

# enum values' labels: one table for every enum below
LABELS = {
    # Document.kind
    "policy": L("Политика", "Policy", "Richtlinie"), "handbook": L("Руководство", "Handbook", "Handbuch"),
    "form": L("Форма", "Form", "Formular"), "email": L("Письмо", "Email", "E-Mail"), "bpmn": L("BPMN", "BPMN", "BPMN"),
    "web": L("Веб-страница", "Web page", "Webseite"), "other": L("Другое", "Other", "Sonstiges"),
    # Candidate.kind — ontology, process, data, views
    "type": L("Тип", "Type", "Typ"), "relation": L("Связь", "Relation", "Beziehung"), "field": L("Поле", "Field", "Feld"),
    "value-type": L("Формат значения", "Value type", "Werttyp"), "interface": L("Общие поля", "Interface", "Schnittstelle"),
    "step": L("Шаг", "Step", "Schritt"), "role": L("Роль", "Role", "Rolle"), "rule": L("Правило", "Rule", "Regel"),
    "decision": L("Решение", "Decision", "Entscheidung"), "deadline": L("Срок", "Deadline", "Frist"),
    "channel": L("Канал", "Channel", "Kanal"), "node": L("Узел", "Node", "Knoten"), "link": L("Связь узлов", "Link", "Verknüpfung"),
    "value": L("Значение", "Value", "Wert"), "filter": L("Фильтр", "Filter", "Filter"), "view": L("Вид", "View", "Ansicht"),
    "tile": L("Плитка", "Tile", "Kachel"),
    # Passage.passage-kind
    "quote": L("Цитата документа", "Quote", "Zitat"), "turn": L("Слова человека", "A person's words", "Worte einer Person"),
    "inference": L("Вывод", "Inference", "Schluss"),
    # statuses
    "open": L("Открыто", "Open", "Offen"), "merged": L("Слито", "Merged", "Zusammengeführt"),
    "accepted": L("Принято", "Accepted", "Angenommen"), "rejected": L("Отклонено", "Rejected", "Abgelehnt"),
    "resolved": L("Решено", "Resolved", "Gelöst"), "answered": L("Отвечено", "Answered", "Beantwortet"),
    "dropped": L("Снято", "Dropped", "Verworfen"),
    "running": L("Идёт", "Running", "Läuft"), "done": L("Готово", "Done", "Fertig"), "failed": L("Ошибка", "Failed", "Fehlgeschlagen"),
    "stopped": L("Остановлено", "Stopped", "Gestoppt"),
    "ok": L("Успешно", "OK", "OK"), "refused": L("Отказано", "Refused", "Abgelehnt"), "error": L("Ошибка", "Error", "Fehler"),
    # who
    "person": L("Человек", "Person", "Person"), "assistant": L("Ассистент", "Assistant", "Assistent"),
    "agent": L("Агент", "Agent", "Agent"), "engine": L("Движок", "Engine", "Engine"), "model": L("ИИ-модель", "AI model", "KI-Modell"),
}


def enum(values, words, required=False):
    d = {"value": "text", "enum": list(values), "labels": {v: dict(LABELS[v]) for v in values}}
    if required:
        d["required"] = True
    return (d, words)


def f(value, words, required=False, **more):
    d = {"value": value, **more}
    if required:
        d["required"] = True
    return (d, words)


def fields(loc, spec):
    return {n: {**d, "description": tr(words, n)[loc]} for n, (d, words) in spec.items()}


STATUSES = ["open", "merged", "accepted", "rejected", "resolved", "answered", "dropped",
            "running", "done", "failed", "stopped", "ok", "refused", "error"]
STATUS_WORDS = L("Состояние", "Status", "Status")

# a field several types share is declared ONCE, in an interface (the design principles):
# (id, title, definition, fields, implemented by)
INTERFACES = [
    ("Ordered", L("По порядку", "Ordered", "Geordnet"),
     L("Есть номер по порядку внутри своего целого.", "Has its number in order within its whole.",
       "Hat seine Nummer der Reihe nach in seinem Ganzen."),
     {"index": f("integer", L("Номер", "Index", "Nummer"), True, min=0)}, ["Part", "Turn", "Step"]),
    ("Dated", L("С датой", "Dated", "Datiert"),
     L("Случилось в известный момент.", "Happened at a known moment.", "Geschah zu einem bekannten Zeitpunkt."),
     {"at": f("date-time", L("Когда", "At", "Wann"))}, ["Decision", "Turn"]),
    ("Timed", L("С длительностью", "Timed", "Mit Dauer"),
     L("Работа, у которой измерена длительность.", "Work whose duration was measured.", "Arbeit, deren Dauer gemessen wurde."),
     {"duration": f("integer", L("Длительность, мс", "Duration, ms", "Dauer, ms"), min=0)}, ["Step", "ToolCall"]),
    ("Tracked", L("С состоянием", "Tracked", "Mit Status"),
     L("Имеет состояние; каждый тип сужает его до своих значений.", "Has a status; each type narrows it to its own values.",
       "Hat einen Status; jeder Typ engt ihn auf seine Werte ein."),
     {"status": enum(STATUSES, STATUS_WORDS)}, ["Candidate", "Contradiction", "Question", "Step", "ToolCall"]),
]

# (id, title, definition, fields)
TYPES = [
    ("Document", L("Документ", "Document", "Dokument"),
     L("Один загруженный документ (или найденная веб-страница), который прочитал ассистент.",
       "One uploaded document (or a web page found) the assistant read.",
       "Ein hochgeladenes Dokument (oder eine gefundene Webseite), das der Assistent gelesen hat."),
     {"source": f("text", L("Источник — ссылка на загрузку", "Source — the upload's reference", "Quelle — Verweis auf den Upload"), True),
      "document-kind": enum(["policy", "handbook", "form", "email", "bpmn", "web", "other"], L("Вид документа", "Kind of document", "Art des Dokuments")),
      "authority": f("integer", L("Вес источника, 1–5", "Authority, 1–5", "Gewicht der Quelle, 1–5"), min=1, max=5),
      "dated": f("text", L("Дата документа", "Dated", "Datiert")),
      "language": f("text", L("Язык", "Language", "Sprache")),
      # the original as received, in the file store (loretile.server.files): a reference, never the bytes
      "file": f("text", L("Ключ оригинала в хранилище файлов", "The original's key in the file store", "Schlüssel des Originals im Dateispeicher")),
      "sha256": f("text", L("SHA-256 оригинала", "The original's SHA-256", "SHA-256 des Originals"), pattern="^[0-9a-f]{64}$"),
      "media-type": f("text", L("Тип файла", "Media type", "Medientyp")),
      "size": f("integer", L("Размер, байт", "Size, bytes", "Größe, Bytes"), min=0)}),
    ("Part", L("Часть", "Part", "Teil"),
     L("Ограниченный кусок документа, как его прочитали — по одному вызову модели.",
       "A bounded piece of a document as read — one model call each.",
       "Ein begrenztes Stück eines Dokuments, wie gelesen — je ein Modellaufruf."),
     {"heading": f("text", L("Заголовок", "Heading", "Überschrift")),
      "pages": f("text", L("Страницы", "Pages", "Seiten"))}),
    ("Passage", L("Цитата", "Passage", "Textstelle"),
     L("Доказательство: точные слова из части документа.", "Evidence: exact words from a part.",
       "Beleg: genaue Worte aus einem Teil."),
     {"passage-kind": enum(["quote", "turn", "inference"], L("Вид цитаты", "Kind of passage", "Art der Textstelle"), True),
      "quote": f("text", L("Точная цитата (или формулировка вывода)", "The exact quote (or the inference's statement)",
                           "Das genaue Zitat (oder die Aussage des Schlusses)"), True),
      "personal-quote": f("text", L("Цитата с персональными данными — в хранилище", "A quote of personal data — in the vault",
                                    "Ein Zitat mit personenbezogenen Daten — im Tresor"), personal=True),
      "value": f("text", L("Значение, которое она называет", "The value it states", "Der Wert, den sie nennt")),
      "page": f("integer", L("Страница", "Page", "Seite"), min=0),
      "offset": f("integer", L("Позиция в части", "Offset in the part", "Position im Teil"), min=0)}),
    ("Candidate", L("Кандидат", "Candidate", "Kandidat"),
     L("То, что, по мнению ассистента, принадлежит онтологии, процессу, данным или видам — с доказательствами.",
       "Something the assistant thinks belongs in the ontology, a process, the data or a view — with its evidence.",
       "Etwas, das nach Ansicht des Assistenten in die Ontologie, einen Prozess, die Daten oder eine Ansicht gehört — mit Belegen."),
     {"kind": enum(["type", "relation", "field", "value-type", "interface", "step", "role", "rule", "decision", "deadline",
                    "channel", "node", "link", "value", "filter", "view", "tile"], L("Вид кандидата", "Kind", "Art"), True),
      "description": f("text", L("Описание", "Description", "Beschreibung")),
      "proposal": f("text", L("Предложение — что он запишет (JSON)", "Proposal — what it would write (JSON)", "Vorschlag — was er schreiben würde (JSON)"), True),
      "confidence": f("number", L("Уверенность, 0–1", "Confidence, 0–1", "Sicherheit, 0–1"), min=0, max=1),
      "status": enum(["open", "merged", "accepted", "rejected"], STATUS_WORDS),
      "became": f("map", L("Каким узлом стал в настоящем графе: граф и id", "The node it became in the real graph: graph and id",
                           "Der Knoten, der daraus im echten Graphen wurde: Graph und ID"),
                  fields={"graph": {"value": "text", "required": True}, "id": {"value": "text", "required": True}}),
      "personal": f("text", L("Персональные значения предложения (JSON) — в хранилище", "The proposal's personal values (JSON) — in the vault",
                              "Die personenbezogenen Werte des Vorschlags (JSON) — im Tresor"), personal=True)}),
    ("Contradiction", L("Противоречие", "Contradiction", "Widerspruch"),
     L("Цитаты, которые друг с другом не согласны.", "Passages that disagree.", "Textstellen, die sich widersprechen."),
     {"about": f("text", L("О чём", "About", "Worum es geht"), True),
      "status": enum(["open", "resolved"], STATUS_WORDS),
      "field": f("text", L("Поле, о котором спор", "The field in dispute", "Das strittige Feld")),
      "graph-value": f("text", L("Что говорит граф", "What the graph says", "Was der Graph sagt")),
      "graph-by": f("text", L("Кто принял значение в графе", "Who accepted the graph's value", "Wer den Wert im Graphen angenommen hat"))}),
    ("Question", L("Вопрос", "Question", "Frage"),
     L("Что спросить у человека.", "What to ask the person.", "Was die Person gefragt werden soll."),
     {"text": f("text", L("Вопрос", "The question", "Die Frage"), True),
      "status": enum(["open", "answered", "dropped"], STATUS_WORDS),
      "answer": f("text", L("Ответ", "Answer", "Antwort")),
      "conversation": f("text", L("Обсуждение, где его задали", "The conversation it was asked in", "Das Gespräch, in dem sie gestellt wurde"))}),
    ("Decision", L("Решение человека", "Decision", "Entscheidung"),
     L("Что решил человек: принял, отклонил, ответил, слил.", "What a person decided: accepted, rejected, answered, merged.",
       "Was eine Person entschieden hat: angenommen, abgelehnt, beantwortet, zusammengeführt."),
     {"outcome": enum(["accepted", "rejected", "answered", "merged"], L("Итог", "Outcome", "Ergebnis"), True),
      "by": f("text", L("Кто решил", "Decided by", "Entschieden von"), True),
      "note": f("text", L("Заметка", "Note", "Notiz"))}),
    ("Topic", L("Тема", "Topic", "Thema"),
     L("О чём говорят документы — для охвата и пробелов.", "A subject the documents speak about — for coverage and gaps.",
       "Ein Thema, über das die Dokumente sprechen — für Abdeckung und Lücken."),
     {}),
    ("Result", L("Результат", "Result", "Ergebnis"),
     L("Именованный результат запроса или инструмента, хранимый ВНЕ контекста: у модели только его имя.",
       "A named query or tool result kept OUT of the context: the model holds the handle.",
       "Ein benanntes Abfrage- oder Werkzeugergebnis AUSSERHALB des Kontexts: das Modell hält nur den Verweis."),
     {"query": f("text", L("Запрос или вызов", "The query or tool call", "Die Abfrage oder der Aufruf"), True),
      "ids": f("list", L("Найденные id", "The ids", "Die IDs"), True, items={"value": "text"}),
      "count": f("integer", L("Сколько", "Count", "Anzahl"), True, min=0),
      "taken-at": f("date-time", L("Когда получен", "Taken at", "Erhoben am")),
      "summary": f("text", L("Кратко", "Summary", "Zusammenfassung"))}),
    ("Fold", L("Свёртка", "Fold", "Faltung"),
     L("Законченная работа, свёрнутая в запись: выводы и открытые вопросы вместо реплик.",
       "Finished work folded into the record: conclusions and open questions instead of the turns.",
       "Abgeschlossene Arbeit, in den Bestand gefaltet: Schlüsse und offene Fragen statt der Wortwechsel."),
     {"replaced": f("list", L("Что заменила", "What it replaced", "Was sie ersetzt"), True, items={"value": "text"}),
      "gist": f("text", L("Суть", "Gist", "Kern"), True),
      "before-tokens": f("integer", L("Токенов до", "Tokens before", "Tokens vorher"), min=0),
      "after-tokens": f("integer", L("Токенов после", "Tokens after", "Tokens nachher"), min=0)}),
    ("Turn", L("Реплика", "Turn", "Beitrag"),
     L("Одно сообщение сессии.", "One message of the sitting.", "Eine Nachricht der Sitzung."),
     {"who": enum(["person", "assistant", "agent"], L("Кто", "Who", "Wer"), True),
      "message": f("text", L("Текст", "Text", "Text"))}),
    ("Step", L("Шаг работы", "Step", "Arbeitsschritt"),
     L("Один круг работы модели внутри реплики: вызов, токены, длительность.",
       "One round of the model's work within a turn: the call, its tokens, how long it took.",
       "Eine Runde der Arbeit des Modells in einem Beitrag: der Aufruf, seine Tokens, seine Dauer."),
     {"status": enum(["running", "done", "failed", "stopped"], STATUS_WORDS),
      "tokens-in": f("integer", L("Токенов на входе", "Tokens in", "Tokens hinein"), min=0),
      "tokens-out": f("integer", L("Токенов на выходе", "Tokens out", "Tokens heraus"), min=0),
      "cost": f("number", L("Стоимость", "Cost", "Kosten"), min=0),
      "model": f("text", L("ИИ-модель", "AI model", "KI-Modell")),
      "task": f("text", L("Задача", "Task", "Aufgabe")),
      "calls": f("integer", L("Вызовов ИИ-модели", "AI model calls", "KI-Modell-Aufrufe"), min=0),
      "reply-chars": f("integer", L("Символов ответа", "Reply characters", "Zeichen der Antwort"), min=0),
      "retries": f("integer", L("Повторов", "Retries", "Wiederholungen"), min=0),
      "retried-for": f("text", L("Почему повторён", "Why it was retried", "Warum wiederholt"))}),
    ("ToolCall", L("Вызов инструмента", "Tool call", "Werkzeugaufruf"),
     L("Какой инструмент, с чем, что вернул.", "Which tool, with what, what came back.", "Welches Werkzeug, womit, was zurückkam."),
     {"tool": f("text", L("Инструмент", "Tool", "Werkzeug"), True),
      "input": f("text", L("Вход", "Input", "Eingabe"), True),
      "status": enum(["ok", "refused", "error"], STATUS_WORDS),
      "result": f("text", L("Что вернул, кратко", "Result summary", "Ergebnis, kurz")),
      "graph": f("text", L("Какой граф читал или писал", "The graph it read or wrote", "Der gelesene oder geschriebene Graph"))}),
]


def rel(label, inverse, desc):
    return (label, inverse, desc)


PART_OF = rel(L("часть", "part of", "Teil von"), L("состоит из", "has part", "hat Teil"),
              L("Часть → документ, из которого она вырезана.", "Part → the document it was cut from.", "Teil → das Dokument, aus dem er stammt."))
QUOTES = rel(L("цитирует", "quotes", "zitiert"), L("цитируется в", "quoted by", "zitiert in"),
             L("Цитата → часть, из которой взяты её слова.", "Passage → the part its words are from.", "Textstelle → der Teil, aus dem ihre Worte stammen."))
SUPPORTED = rel(L("опирается на", "supported by", "gestützt auf"), L("подтверждает", "supports", "stützt"),
                L("Кандидат → цитата, на которой он основан. Без доказательства кандидата нет.",
                  "Candidate → a passage it rests on. No candidate without evidence.",
                  "Kandidat → eine Textstelle, auf der er beruht. Kein Kandidat ohne Beleg."))
SAME = rel(L("то же, что", "same as", "dasselbe wie"), L("то же, что", "same as", "dasselbe wie"),
           L("Кандидат ↔ кандидат: одно и то же под разными словами (и почему, и кто решил).",
             "Candidate ↔ candidate: one thing under different words (and why, and who judged).",
             "Kandidat ↔ Kandidat: dasselbe unter anderen Worten (und warum, und wer urteilte)."))
MERGED = rel(L("слит в", "merged into", "zusammengeführt in"), L("вобрал", "absorbed", "nahm auf"),
             L("Кандидат → кандидат, в который его слили.", "Candidate → the candidate it was merged into.", "Kandidat → der Kandidat, in den er aufging."))
CONTRA = rel(L("противоречит", "contradicts", "widerspricht"), L("в противоречии", "in contradiction", "im Widerspruch"),
             L("Противоречие → цитаты, которые не согласны (хотя бы две).", "Contradiction → the passages that disagree (at least two).",
               "Widerspruch → die Textstellen, die sich widersprechen (mindestens zwei)."))
ASKS = rel(L("спрашивает о", "asks about", "fragt nach"), L("под вопросом", "asked about by", "befragt von"),
           L("Вопрос → то, о чём он.", "Question → what it is about.", "Frage → worum es geht."))
DECIDES = rel(L("решает", "decides", "entscheidet"), L("решено", "decided by", "entschieden durch"),
              L("Решение → то, о чём оно.", "Decision → what it settles.", "Entscheidung → was sie klärt."))
COVERS = rel(L("говорит о", "covers", "behandelt"), L("в документе", "covered by", "behandelt in"),
             L("Документ → тема, о которой он говорит.", "Document → a topic it speaks about.", "Dokument → ein Thema, über das es spricht."))
PRECEDES = rel(L("раньше", "precedes", "kommt vor"), L("позже", "follows", "folgt"),
               L("Шаг → шаг, который идёт после него (подсказки порядка).", "Step → the step that comes after it (order hints).",
                 "Schritt → der Schritt danach (Hinweise zur Reihenfolge)."))
FROM = rel(L("получен из", "derived from", "abgeleitet aus"), L("дал", "gave", "ergab"),
           L("Результат → то, из чего он получен.", "Result → what it was derived from.", "Ergebnis → woraus es abgeleitet wurde."))
STEP_OF = rel(L("шаг реплики", "step of", "Schritt von"), L("шаги", "has step", "hat Schritt"),
              L("Шаг → реплика, в которой он сделан.", "Step → the turn it belongs to.", "Schritt → der Beitrag, zu dem er gehört."))
CALL_OF = rel(L("вызов в шаге", "call of", "Aufruf in"), L("вызовы", "has call", "hat Aufruf"),
              L("Вызов инструмента → шаг, в котором он сделан.", "Tool call → the step it was made in.", "Werkzeugaufruf → der Schritt, in dem er erfolgte."))
RETURNED = rel(L("вернул", "returned", "lieferte"), L("возвращён", "returned by", "geliefert von"),
               L("Вызов → большой результат, оставленный вне контекста.", "Tool call → the big result kept out of the context.",
                 "Aufruf → das große Ergebnis außerhalb des Kontexts."))
PRODUCED = rel(L("создал", "produced", "erzeugte"), L("создан", "produced by", "erzeugt von"),
               L("Вызов → кандидаты и цитаты, которые он записал.", "Tool call → the candidates and passages it wrote.",
                 "Aufruf → die Kandidaten und Textstellen, die er schrieb."))
INFERRED = rel(L("выведено из", "inferred from", "geschlossen aus"), L("основание вывода", "grounds", "Grundlage von"),
               L("Вывод → цитаты или результаты, на которых он стоит.", "Inference → the passages or results it rests on.",
                 "Schluss → die Textstellen oder Ergebnisse, auf denen er beruht."))
CONCERNS = rel(L("касается", "concerns", "betrifft"), L("под вопросом в", "disputed in", "strittig in"),
               L("Противоречие → кандидат, о поле которого спор.", "Contradiction → the candidate whose field is in dispute.",
                 "Widerspruch → der Kandidat, um dessen Feld es geht."))
CHOSE = rel(L("выбрало", "chose", "wählte"), L("выбрана в", "chosen by", "gewählt von"),
            L("Решение → цитата, которую человек счёл верной (нет — осталось значение графа).",
              "Decision → the passage the person found right (none: the graph's value stands).",
              "Entscheidung → die Textstelle, die die Person für richtig hielt (keine: der Wert des Graphen bleibt)."))
FOLDS = rel(L("сохраняет", "keeps", "bewahrt"), L("сохранено в", "kept by", "bewahrt in"),
            L("Свёртка → что она сохранила.", "Fold → what the fold kept.", "Faltung → was sie bewahrt hat."))

SAME_FIELDS = {"fields": {"reason": {"value": "text"}, "by": {"value": "text", "enum": ["engine", "model"],
                                                               "labels": {v: dict(LABELS[v]) for v in ["engine", "model"]}}}}

# (from, relation, to, words, flags, link rules / edge fields)
RELATIONS = [
    ("Part", "part-of", "Document", PART_OF, {}, {"min": 1, "max": 1}),
    ("Passage", "quotes", "Part", QUOTES, {}, {"max": 1}),
    ("Passage", "quotes", "Turn", QUOTES, {}, {"max": 1}),
    ("Passage", "inferred-from", "Passage", INFERRED, {":acyclic?": True}, None),
    ("Passage", "inferred-from", "Result", INFERRED, {}, None),
    ("Candidate", "supported-by", "Passage", SUPPORTED, {}, {"min": 1}),
    ("Candidate", "same-as", "Candidate", SAME, {":symmetric?": True}, SAME_FIELDS),
    ("Candidate", "merged-into", "Candidate", MERGED, {":acyclic?": True}, {"max": 1}),
    ("Contradiction", "contradicts", "Passage", CONTRA, {}, {"min": 1}),
    ("Contradiction", "concerns", "Candidate", CONCERNS, {}, {"max": 1}),
    ("Question", "asks-about", "Candidate", ASKS, {}, None),
    ("Question", "asks-about", "Contradiction", ASKS, {}, None),
    ("Decision", "decides", "Candidate", DECIDES, {}, None),
    ("Decision", "decides", "Contradiction", DECIDES, {}, None),
    ("Decision", "decides", "Question", DECIDES, {}, None),
    ("Decision", "chose", "Passage", CHOSE, {}, {"max": 1}),
    ("Document", "covers", "Topic", COVERS, {}, None),
    ("Candidate", "precedes", "Candidate", PRECEDES, {":acyclic?": True}, None),
    ("Result", "from", "Result", FROM, {":acyclic?": True}, None),
    ("Result", "from", "Candidate", FROM, {}, None),
    ("Step", "step-of", "Turn", STEP_OF, {}, {"min": 1, "max": 1}),
    ("ToolCall", "call-of", "Step", CALL_OF, {}, {"min": 1, "max": 1}),
    ("ToolCall", "returned", "Result", RETURNED, {}, None),
    ("ToolCall", "produced", "Candidate", PRODUCED, {}, None),
    ("ToolCall", "produced", "Passage", PRODUCED, {}, None),
    ("Fold", "folds", "Candidate", FOLDS, {}, None),
    ("Fold", "folds", "Question", FOLDS, {}, None),
    ("Fold", "folds", "Decision", FOLDS, {}, None),
    ("Fold", "folds", "Result", FOLDS, {}, None),
]


def model(loc):
    events = []

    def ev(*ops):
        events.append({":ev/id": f"ses-{len(events):03d}", ":ev/ns": "demo", ":ev/actor": "demo-author",
                       ":ev/ts": T0 + len(events) * 60000, ":ev/type": ":change", ":ops": list(ops)})

    ev([":graph-set", {":ontology": "ontology",
                       ":title": tr(L("Память сессии", "Session memory", "Sitzungsgedächtnis"), "title")[loc],
                       ":prefix": "session", ":shipped-version": VERSION}])
    for iid, title, definition, spec, _ in INTERFACES:
        ev([":node-set", iid, {":kind": ":interface", ":status": ":accepted", ":title": tr(title, iid)[loc],
                               ":definition": tr(definition, iid)[loc], ":properties": {"fields": fields(loc, spec)}}])
    for tid, title, definition, spec in TYPES:
        n = {":status": ":accepted", ":title": tr(title, tid)[loc], ":definition": tr(definition, tid)[loc]}
        if spec:
            n[":properties"] = {"fields": fields(loc, spec)}
        ev([":node-set", tid, n])
    for iid, _, _, _, types in INTERFACES:
        for t in types:
            ev([":edge-set", t, ":implements", iid, {":status": ":accepted"}])
    for f_, r, to, (label, inverse, desc), flags, props in RELATIONS:
        e = {":status": ":accepted", **flags, ":label": tr(label, r)[loc], ":inverse": tr(inverse, r)[loc],
             ":description": tr(desc, r)[loc]}
        if props:
            e[":properties"] = props
        ev([":edge-set", f_, ":" + r, to, e])
    return events


if __name__ == "__main__":
    out = localize({loc: model(loc) for loc in LOCS})
    for loc in LOCS:
        with open(__file__.replace("build_session_model.py", f"session-model.{loc}.edn"), "w") as fh:
            fh.write(f";; Core ontology — the session's memory (urn:loretile:model:session) {VERSION}. GENERATED by build_session_model.py.\n")
            for e in out[loc]:
                fh.write(edn(e) + "\n")
    print(f"session-model.{{ru,de,en}}.edn: {len(out['ru'])} events, {len(TYPES)} types, {len(RELATIONS)} relations, version {VERSION}")
