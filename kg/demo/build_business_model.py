#!/usr/bin/env python3
"""Builds kg/demo/business-model.{ru,de,en}.edn — «Бизнес» (Business), a
ready MODEL of how a business works (urn:loretile:demo:business-model,
read-only, duplicable, refreshed like every example): processes and their
steps, the roles that perform them and the teams that own things, the
systems the work runs in, the business objects it changes (customer, order,
invoice — NODES of BusinessObject, never types of their own), the documents,
rules and measures around it, the how-tos, the decisions with their reasons and
the problems. An ordinary typed ontology graph; no data
graph ships with it. It INCLUDES the shipped pack «Core» 1.0.0
(build_pack_core.py): a criticality is `core/Rated`'s, an owner `core/Owned`'s
(`core/owned-by` → a `core/Party`, at most one) — an include intent in its
first op, expanded by the server at seed (loretile.server.demos).

Not in the model on purpose: an owner, a performer or a system as a text
field (each is a LINK — design.cljc :references), durations and costs (a
measure says what is counted), a step's number (`follows` orders the steps).

Same conventions as build_platform.py: every translatable string next to its
Russian original, the same ids in every locale. Regenerate:
python3 kg/demo/build_business_model.py"""
from build_platform import L, LOCS, edn, localize, tr, write_filters, write_tiles

T0 = 1757300000000
CORE = "urn:loretile:pack:core:1.1.0"   # the pack it includes, prefix «core»


def field(loc, words, **decl):
    return {**decl, "description": tr(words, str(decl))[loc]}


# (id, kind, title, definition — read by the AI as the type's meaning, properties(loc))
TYPES = [
    ("Process", None, L("Процесс", "Process", "Prozess"),
     L("Повторяющаяся работа бизнеса от события до результата (от заказа до оплаты, найм, закрытие месяца). Состоит из шагов.",
       "A recurring piece of work the business does, from a trigger to a result (order to cash, hiring, month-end close). Made of steps.",
       "Eine wiederkehrende Arbeit des Unternehmens vom Auslöser bis zum Ergebnis (Bestellung bis Zahlung, Einstellung, Monatsabschluss). Besteht aus Schritten."),
     None),
    ("Step", None, L("Шаг", "Step", "Schritt"),
     L("Одна часть процесса, которую выполняет одна роль; порядок шагов — связь «идёт после».",
       "One part of a process, done by one role; the steps are ordered by «follows».",
       "Ein Teil eines Prozesses, den eine Rolle ausführt; die Reihenfolge gibt die Beziehung „folgt auf“."),
     None),
    ("Role", None, L("Роль", "Role", "Rolle"),
     L("Кем человек выступает в работе (менеджер по продажам, согласующий) — не имя человека.",
       "The part someone plays in the work (sales manager, approver) — not a person's name.",
       "Die Rolle, die jemand in der Arbeit spielt (Vertriebsleiter, Freigeber) — kein Personenname."),
     None),
    ("Team", None, L("Команда", "Team", "Team"),
     L("Подразделение или команда людей; владеет процессами, системами и бизнес-объектами.",
       "A department or team of people; owns processes, systems and business objects.",
       "Eine Abteilung oder ein Team; besitzt Prozesse, Systeme und Geschäftsobjekte."),
     None),
    ("System", None, L("Система", "System", "System"),
     L("Программа или инструмент, в котором идёт работа и лежат данные (CRM, ERP, таблица, почта).",
       "A software system or tool the work runs in and data lives in (CRM, ERP, a spreadsheet, e-mail).",
       "Ein Softwaresystem oder Werkzeug, in dem die Arbeit läuft und Daten liegen (CRM, ERP, eine Tabelle, E-Mail)."),
     None),
    ("BusinessObject", None, L("Бизнес-объект", "Business object", "Geschäftsobjekt"),
     L("То, что бизнес учитывает и с чем работает: клиент, заказ, счёт, договор. Каждый — отдельный узел этого типа, а не свой тип.",
       "A thing the business keeps track of and works on: customer, order, invoice, contract. Each is a node of this type, not a type of its own.",
       "Etwas, das das Unternehmen verfolgt und bearbeitet: Kunde, Bestellung, Rechnung, Vertrag. Jedes ist ein Knoten dieses Typs, kein eigener Typ."),
     None),
    ("Document", None, L("Документ", "Document", "Dokument"),
     L("Документ, который шаг требует или создаёт: форма, отчёт, подписанный договор.",
       "A document a step needs or produces: a form, a report, a signed contract.",
       "Ein Dokument, das ein Schritt braucht oder erzeugt: ein Formular, ein Bericht, ein unterschriebener Vertrag."),
     None),
    ("Rule", None, L("Правило", "Rule", "Regel"),
     L("Политика, норма или ограничение, по которому выполняется шаг (лимит согласования, закон, регламент).",
       "A policy, regulation or constraint a step is done by (an approval limit, a law, a procedure).",
       "Eine Richtlinie, Vorschrift oder Einschränkung, nach der ein Schritt erfolgt (eine Freigabegrenze, ein Gesetz, eine Verfahrensregel)."),
     None),
    ("Measure", None, L("Показатель", "Measure", "Kennzahl"),
     L("Показатель (KPI), которым измеряют процесс: что считают и какая цель.",
       "A measure (KPI) a process is judged by: what is counted and the target.",
       "Eine Kennzahl (KPI), an der ein Prozess gemessen wird: was gezählt wird und das Ziel."),
     lambda loc: {"fields": {
         "unit": field(loc, L("В чём считают (дни, %, штуки)", "What it is counted in (days, %, items)", "Worin gezählt wird (Tage, %, Stück)"),
                       value="text", max=40),
         "target": field(loc, L("Цель, к которой стремятся", "The target aimed for", "Das angestrebte Ziel"),
                         value="text", max=200)}}),
    # 1.1.0 (Denis 2026-12-25, wiki/Harness.md § 8.1): what a wiki would have held — each has a question
    # only it answers. No «comment» type: a conversation is talk, what it settles is a rule or a decision
    ("HowTo", None, L("Инструкция", "How-to", "Anleitung"),
     L("Как что-то делают: что сделать, в каком порядке, на что смотреть. Короткая подсказка остаётся в тексте самого шага; инструкция — для длинного или общего нескольким шагам.",
       "How something is done: what to do, in which order, what to watch for. A short hint stays in the step's own text; a how-to is for longer instructions, or ones several steps share.",
       "Wie etwas gemacht wird: was zu tun ist, in welcher Reihenfolge, worauf zu achten ist. Ein kurzer Hinweis bleibt im Text des Schritts; eine Anleitung ist für Längeres oder für mehrere Schritte."),
     None),
    ("Decision", None, L("Решение", "Decision", "Entscheidung"),
     L("Что решили и почему (лимит 50 000: выше банк уже терял деньги). Хранит причину, чтобы правило не изменили, не зная, что оно берегло.",
       "What was decided and why (a limit of 50,000: above it money had been lost). It keeps the reason, so nobody changes a rule without knowing what it protected.",
       "Was entschieden wurde und warum (eine Grenze von 50.000: darüber ging Geld verloren). Sie bewahrt den Grund, damit niemand eine Regel ändert, ohne zu wissen, was sie schützte."),
     lambda loc: {"fields": {
         "reason": field(loc, L("Почему так решили", "Why it was decided so", "Warum so entschieden wurde"), value="text", max=2000),
         "decided": field(loc, L("Когда решили", "When it was decided", "Wann entschieden wurde"), value="date-time")}}),
    ("Problem", None, L("Проблема", "Problem", "Problem"),
     L("Что идёт не так или чего не хватает в работе (остаток на складе нигде не записан). Не имя человека и не жалоба на него.",
       "What goes wrong or is missing in the work (the stock is written down nowhere). Never a person's name or a complaint about one.",
       "Was in der Arbeit schiefgeht oder fehlt (der Lagerbestand steht nirgends). Nie der Name einer Person oder eine Beschwerde über sie."),
     lambda loc: {"fields": {
         "effect": field(loc, L("К чему это приводит", "What it leads to", "Wozu das führt"), value="text", max=1000)}}),
]

# (from, relation, to, label, inverse, flags, description, link rules); `core/…` is Core's, included:
# a criticality (core/Rated), an owner (core/Owned: core/owned-by → a core/Party, at most one)
RELATIONS = [
    *[(t, "implements", "core/Rated", None, None, {}, None, None) for t in ("Process", "System")],
    *[(t, "implements", "core/Owned", None, None, {}, None, None) for t in ("Process", "System", "BusinessObject")],
    ("Team", "implements", "core/Party", None, None, {}, None, None),
    ("Process", "consists-of", "Step", L("состоит из", "consists of", "besteht aus"), L("шаг процесса", "is a step of", "ist Schritt von"),
     {":acyclic?": True},
     L("A → B: B — один из шагов процесса A.", "A → B: B is one of the steps of process A.",
       "A → B: B ist einer der Schritte von Prozess A."), None),
    # the ONE ordering relation reads from → to as «from comes AFTER to» (design.cljc :relations)
    ("Step", "follows", "Step", L("идёт после", "follows", "folgt auf"), L("предшествует", "precedes", "geht voraus"),
     {":ordering?": True, ":acyclic?": True},
     L("A → B: шаг A идёт после шага B; B предшествует A.", "A → B: step A comes after step B; B precedes A.",
       "A → B: Schritt A kommt nach Schritt B; B geht A voraus."), None),
    ("Role", "performs", "Step", L("выполняет", "performs", "führt aus"), L("выполняется", "is performed by", "wird ausgeführt von"), {},
     L("A → B: роль A делает шаг B.", "A → B: role A does step B.", "A → B: Rolle A erledigt Schritt B."), None),
    ("Step", "uses", "System", L("использует", "uses", "nutzt"), L("используется в", "is used in", "wird genutzt in"), {},
     L("A → B: шаг A делается в системе B.", "A → B: step A is done in system B.", "A → B: Schritt A wird im System B erledigt."), None),
    ("Step", "changes", "BusinessObject", L("изменяет", "changes", "ändert"), L("изменяется в", "is changed by", "wird geändert von"), {},
     L("A → B: шаг A создаёт или меняет бизнес-объект B.", "A → B: step A creates or changes business object B.",
       "A → B: Schritt A legt Geschäftsobjekt B an oder ändert es."), None),
    ("Step", "reads", "BusinessObject", L("читает", "reads", "liest"), L("читается в", "is read by", "wird gelesen von"), {},
     L("A → B: шаг A смотрит на бизнес-объект B, не меняя его.", "A → B: step A looks at business object B without changing it.",
       "A → B: Schritt A sieht Geschäftsobjekt B an, ohne es zu ändern."), None),
    ("Step", "produces", "Document", L("создаёт", "produces", "erzeugt"), L("создаётся в", "is produced by", "wird erzeugt von"), {},
     L("A → B: документ B — результат шага A.", "A → B: document B is a result of step A.", "A → B: Dokument B ist ein Ergebnis von Schritt A."), None),
    ("Step", "needs", "Document", L("требует", "needs", "benötigt"), L("нужен для", "is needed by", "wird benötigt von"), {},
     L("A → B: без документа B шаг A не начать.", "A → B: step A cannot start without document B.",
       "A → B: Ohne Dokument B kann Schritt A nicht beginnen."), None),
    ("Step", "governed-by", "Rule", L("подчиняется", "governed by", "unterliegt"), L("регулирует", "governs", "regelt"), {},
     L("A → B: шаг A выполняется по правилу B.", "A → B: step A is done by rule B.", "A → B: Schritt A erfolgt nach Regel B."), None),
    ("Process", "measured-by", "Measure", L("измеряется", "measured by", "gemessen an"), L("измеряет", "measures", "misst"), {},
     L("A → B: показатель B говорит, хорошо ли идёт процесс A.", "A → B: measure B tells how well process A goes.",
       "A → B: Kennzahl B zeigt, wie gut Prozess A läuft."), None),
    ("BusinessObject", "lives-in", "System", L("хранится в", "lives in", "liegt in"), L("хранит", "holds", "enthält"), {},
     L("A → B: записи бизнес-объекта A ведутся в системе B.", "A → B: the records of business object A are kept in system B.",
       "A → B: Die Datensätze von Geschäftsobjekt A werden im System B geführt."), None),
    ("BusinessObject", "part-of", "BusinessObject", L("часть", "part of", "Teil von"), L("содержит", "contains", "enthält"),
     {":acyclic?": True},
     L("A → B: A — составная часть B (строка заказа — часть заказа).", "A → B: A is a component of B (an order line is part of an order).",
       "A → B: A ist ein Bestandteil von B (eine Bestellposition ist Teil einer Bestellung)."), {"max": 1}),
    *[("HowTo", "explains", t, L("объясняет", "explains", "erklärt"), L("объясняется в", "is explained by", "wird erklärt von"), {},
       L("A → B: инструкция A говорит, как делают B или работают с ним.", "A → B: how-to A tells how B is done or worked with.",
         "A → B: Anleitung A sagt, wie B gemacht oder benutzt wird."), None) for t in ("Step", "System")],
    *[("Decision", "reason-for", t, L("причина для", "is the reason for", "ist der Grund für"), L("так из-за", "is so because of", "ist so wegen"), {},
       L("A → B: B такое, какое есть, из-за решения A.", "A → B: B is the way it is because of decision A.",
         "A → B: B ist so, wie es ist, wegen Entscheidung A."), None) for t in ("Rule", "Process", "Step", "System")],
    *[("Decision", "decided-by", t, L("решила", "decided by", "entschieden von"), L("решает", "decided", "hat entschieden"), {},
       L("A → B: решение A приняла роль или команда B.", "A → B: decision A was taken by role or team B.",
         "A → B: Entscheidung A hat die Rolle oder das Team B getroffen."), None) for t in ("Role", "Team")],
    *[("Problem", "occurs-in", t, L("случается в", "occurs in", "tritt auf in"), L("страдает от", "suffers from", "leidet unter"), {},
       L("A → B: проблема A случается в B.", "A → B: problem A shows itself in B.", "A → B: Problem A zeigt sich in B."), None)
      for t in ("Step", "Process", "System")],
    ("Role", "belongs-to", "Team", L("входит в", "belongs to", "gehört zu"), L("включает", "includes", "umfasst"), {},
     L("A → B: роль A есть в команде B.", "A → B: role A is found in team B.", "A → B: Rolle A gibt es im Team B."), None),
]

# saved filters shipped with the model (build_platform.write_filters): (id, title, the filter's text)
FILTERS = [
    ("without-owner", L("Без владельца", "Without an owner", "Ohne Eigentümer"),
     "type in (Process, System, BusinessObject) and not exists { (n)-[:core/owned-by]->() }"),
    ("manual-steps", L("Ручные шаги", "Manual steps", "Manuelle Schritte"), "n:Step and not exists { (n)-[:uses]->(:System) }"),
    ("no-performer", L("Шаги без исполнителя", "Steps nobody performs", "Schritte ohne Ausführende"),
     "n:Step and not exists { (n)<-[:performs]-(:Role) }"),
    ("high-criticality", L("Высокая критичность", "High criticality", "Hohe Kritikalität"), 'criticality = "high"'),
    ("measure-without-target", L("Показатели без цели", "Measures without a target", "Kennzahlen ohne Ziel"),
     "n:Measure and target is null"),
    ("no-how-to", L("Шаги без инструкции", "Steps without a how-to", "Schritte ohne Anleitung"), "n:Step and not exists { (n)<-[:explains]-(:HowTo) }"),
    ("decision-without-reason", L("Решения без причины", "Decisions without a reason", "Entscheidungen ohne Grund"), "n:Decision and reason is null"),
    ("rule-without-decision", L("Правила, о которых не сказано почему", "Rules nobody says the reason for", "Regeln ohne genannten Grund"),
     "n:Rule and not exists { (n)<-[:`reason-for`]-(:Decision) }"),
]

# Home tiles shipped with the model (build_platform.write_tiles): (id, title, query, display) —
# offered on a person's own data graph on «Бизнес» (no data demo uses it)
TILES = [
    ("no-performer", L("Шаги без исполнителя", "Steps nobody performs", "Schritte ohne Ausführende"),
     "MATCH (n:Step) WHERE NOT EXISTS { (n)<-[:performs]-(:Role) } RETURN count(*) AS steps", "number"),
    ("process-without-owner", L("Процессы без владельца", "Processes without an owner", "Prozesse ohne Eigentümer"),
     "MATCH (n:Process) WHERE NOT EXISTS { (n)-[:`core/owned-by`]->() } RETURN n, n.`core/criticality` AS criticality ORDER BY n.title", "table"),
    ("problems", L("Что идёт не так", "What goes wrong", "Was schiefgeht"),
     "MATCH (p:Problem)-[:`occurs-in`]->(w) RETURN p, w.title AS place, p.effect AS effect ORDER BY p.title", "table"),
]


def model(loc):
    events = []

    def ev(*ops):
        events.append({":ev/id": f"bsm-{len(events):03d}", ":ev/ns": "demo", ":ev/actor": "demo-author",
                       ":ev/ts": T0 + len(events) * 60000, ":ev/type": ":change", ":ops": list(ops)})

    # published at seed as :shipped-version (demos/publish-shipped!): an example another ontology may EXTEND
    # (include) — a changed model needs a greater version
    ev([":graph-set", {":ontology": "ontology", ":title": tr(L("Бизнес", "Business", "Geschäft"), "title")[loc], ":includes": [CORE],
                       ":shipped-version": "1.1.0"}])
    for tid, kind, title, definition, props in TYPES:
        n = {":status": ":accepted", ":title": tr(title, tid)[loc], ":definition": tr(definition, tid)[loc]}
        if kind:
            n = {":kind": kind, **n}
        if props:
            n[":properties"] = props(loc)
        ev([":node-set", tid, n])
    for f, rel, to, label, inverse, flags, desc, rules in RELATIONS:
        e = {":status": ":accepted", **flags}
        if label:
            e[":label"] = tr(label, rel)[loc]
            e[":inverse"] = tr(inverse, rel)[loc]
        if desc:
            e[":description"] = tr(desc, rel)[loc]
        if rules:
            e[":properties"] = rules
        ev([":edge-set", f, ":" + rel, to, e])
    return events


if __name__ == "__main__":
    out = localize({loc: model(loc) for loc in LOCS})
    for loc in LOCS:
        with open(__file__.replace("build_business_model.py", f"business-model.{loc}.edn"), "w") as f:
            f.write(";; Demo graph — «Бизнес», a model of how a business works (an ontology). GENERATED by build_business_model.py.\n")
            for e in out[loc]:
                f.write(edn(e) + "\n")
    n_filters = write_filters("business-model", FILTERS, "build_business_model.py")
    write_tiles("business-model", TILES, "build_business_model.py")
    print(f"business-model.{{ru,de,en}}.edn: {len(out['ru'])} events, {len(TYPES)} nodes, {len(RELATIONS)} edges, {n_filters} shipped filters")
