#!/usr/bin/env python3
"""Builds kg/demo/lending-model.{ru,de,en}.edn and lending.{ru,de,en}.edn —
«Lending», Flow's demo (wiki/Flow.md § 16): written in ENGLISH first (Denis:
«Keep demo in English»), with Russian and German as the other demos have.

- «Lending ontology» (urn:loretile:demo:lending-model), a typed ontology
  that INCLUDES «Core» 1.0.0 and «Flow» 1.0.1 (build_pack_core.py,
  build_pack_flow.py — include intents, expanded at seed): the case type
  «Loan application» implementing `flow/Case`, its applicant's name, birth
  date and IBAN PERSONAL (kept in the server's vault, with a retention
  period); the forms a person fills («Approval decision», «Documents
  provided»); a core-banking call's request and reply; a Role implementing
  `flow/Performer` with its sign-in role names; and two channel types — an
  HTTP API and a mail server — standing in for the modules' own packs
  (wiki/Flow.md § 11) until those ship.
- «Lending — processes» (urn:loretile:demo:lending), the DEFINITIONS graph
  on it: the process «Loan approval» — Receive → Score (a decision table of
  three rows on amount, income and debt) → Approve (a credit officer, never
  the initiator: Approve / Reject / Ask for documents, the last looping back
  through «Collect documents» to Score) → Open account (a call on «Core
  banking») → Notify (mail) — its roles, channel instances (no secrets:
  those are bound per environment, outside a release) and three test cases.

Same conventions as build_platform.py: the same ids in every locale.
Regenerate: python3 kg/demo/build_lending.py"""
from build_platform import L, LOCS, edn, log, tr

T0 = 1757260000000
MODEL_ID = "urn:loretile:demo:lending-model"   # schema/demo-id "lending-model"
CORE = "urn:loretile:pack:core:1.0.0"
FLOW = "urn:loretile:pack:flow:1.0.1"


def E(en, ru, de):
    """English first — the demo's own language."""
    return L(ru, en, de)


def localized(x, loc, labels=False):
    """`x` with every E(…) replaced by its `loc` text, enum labels kept whole."""
    if isinstance(x, dict):
        if not labels and set(x) == set(LOCS):
            return tr(x, str(x))[loc]
        return {k: localized(v, loc, labels or k == "labels") for k, v in x.items()}
    if isinstance(x, list):
        return [localized(v, loc, labels) for v in x]
    return x


def f(words, **decl):
    return {"description": words, **decl}


SEGMENT = {"retail": E("Retail", "Розничный клиент", "Privatkunde"),
           "private": E("Private banking", "Частный банкинг", "Private Banking"),
           "small-business": E("Small business", "Малый бизнес", "Kleinunternehmen")}
OUTCOME = {"approve": E("Approve", "Одобрить", "Genehmigen"),
           "reject": E("Reject", "Отклонить", "Ablehnen"),
           "ask-for-documents": E("Ask for documents", "Запросить документы", "Unterlagen anfordern")}
PRODUCT = {"consumer-loan": E("Consumer loan", "Потребительский кредит", "Verbraucherkredit")}
KEEP = "P10Y"   # anti-money-laundering records: kept ten years, erasure refused until then

# (id, kind, title, definition, properties)
TYPES = [
    ("money", ":value-type", E("Amount of money", "Сумма денег", "Geldbetrag"),
     E("An amount in euros, never negative.", "Сумма в евро, не отрицательная.", "Ein Betrag in Euro, nie negativ."),
     {"base": "number", "min": 0, "example": 25000}),
    ("date", ":value-type", E("Date", "Дата", "Datum"),
     E("A calendar date, YYYY-MM-DD.", "Календарная дата, ГГГГ-ММ-ДД.", "Ein Kalenderdatum, JJJJ-MM-TT."),
     {"base": "text", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}$", "example": "1984-03-17"}),
    ("iban", ":value-type", E("IBAN", "IBAN", "IBAN"),
     E("An international bank account number.", "Международный номер банковского счёта.", "Eine internationale Kontonummer."),
     {"base": "text", "pattern": "^[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}$", "example": "DE89370400440532013000"}),
    ("LoanApplication", None, E("Loan application", "Заявка на кредит", "Kreditantrag"),
     E("A customer's request for a loan: how much, for how long, what they earn and owe. The case «Loan approval» carries.",
       "Просьба клиента о кредите: сколько, на какой срок, сколько он зарабатывает и должен. Дело, которое ведёт «Одобрение кредита».",
       "Die Bitte eines Kunden um einen Kredit: wie viel, wie lange, was er verdient und schuldet. Der Fall, den „Kreditgenehmigung“ trägt."),
     {"fields": {
         "amount": f(E("The amount asked for", "Запрошенная сумма", "Der beantragte Betrag"), value="money", min=1000, max=1000000, required=True),
         "term_months": f(E("The requested term, in months", "Запрошенный срок, в месяцах", "Die gewünschte Laufzeit in Monaten"),
                          value="integer", min=6, max=360, required=True),
         "income": f(E("Net income per month", "Чистый доход в месяц", "Nettoeinkommen pro Monat"), value="money", required=True),
         "debt": f(E("Existing debt payments per month", "Платежи по имеющимся долгам в месяц", "Bestehende Schuldenraten pro Monat"),
                   value="money", required=True),
         "segment": f(E("The customer's segment", "Сегмент клиента", "Das Kundensegment"), value="text", enum=list(SEGMENT), labels=SEGMENT, required=True),
         "applicant_name": {**f(E("The applicant's full name", "Полное имя заявителя", "Der volle Name des Antragstellers"),
                                value="text", min=1, required=True), "personal": True, "retention": KEEP},
         "birth_date": {**f(E("The applicant's date of birth", "Дата рождения заявителя", "Das Geburtsdatum des Antragstellers"),
                            value="date", required=True), "personal": True, "retention": KEEP},
         "iban": {**f(E("The account the loan is paid into", "Счёт, на который выдаётся кредит", "Das Konto, auf das der Kredit ausgezahlt wird"),
                      value="iban", required=True), "personal": True, "retention": KEEP}}}),
    ("ApprovalDecision", None, E("Approval decision", "Решение об одобрении", "Genehmigungsentscheidung"),
     E("The form a credit officer fills to decide an application.", "Форма, которую кредитный специалист заполняет, решая заявку.",
       "Das Formular, das ein Kreditsachbearbeiter ausfüllt, um einen Antrag zu entscheiden."),
     {"fields": {
         "outcome": f(E("The decision", "Решение", "Die Entscheidung"), value="text", enum=list(OUTCOME), labels=OUTCOME, required=True),
         "note": f(E("Why, in a sentence", "Почему, одной фразой", "Warum, in einem Satz"), value="text")}}),
    ("DocumentsProvided", None, E("Documents provided", "Предоставленные документы", "Eingereichte Unterlagen"),
     E("The form an advisor fills once the customer has brought what was asked for.", "Форма, которую консультант заполняет, когда клиент принёс запрошенное.",
       "Das Formular, das ein Berater ausfüllt, sobald der Kunde das Verlangte gebracht hat."),
     {"fields": {"documents": f(E("What was provided", "Что предоставлено", "Was eingereicht wurde"),
                                value="list", min=1, required=True, items={"value": "text", "min": 1})}}),
    ("AccountRequest", None, E("Account request", "Запрос на счёт", "Kontoanfrage"),
     E("What core banking is asked to open a loan account with.", "С чем у основной банковской системы просят открыть кредитный счёт.",
       "Womit das Kernbankensystem gebeten wird, ein Kreditkonto zu eröffnen."),
     {"fields": {
         "principal": f(E("The loan's principal", "Сумма кредита", "Der Kreditbetrag"), value="money", required=True),
         "term": f(E("The term, in months", "Срок, в месяцах", "Die Laufzeit in Monaten"), value="integer", min=1, required=True),
         "product": f(E("The loan product", "Кредитный продукт", "Das Kreditprodukt"), value="text", enum=list(PRODUCT), labels=PRODUCT, required=True)}}),
    ("AccountCreated", None, E("Account created", "Счёт открыт", "Konto eröffnet"),
     E("Core banking's reply: the loan account it opened.", "Ответ основной банковской системы: открытый кредитный счёт.",
       "Die Antwort des Kernbankensystems: das eröffnete Kreditkonto."),
     {"fields": {
         "account_number": f(E("The new account's number", "Номер нового счёта", "Die Nummer des neuen Kontos"), value="text", min=1, required=True),
         "opened_at": f(E("When it was opened", "Когда открыт", "Wann es eröffnet wurde"), value="date-time")}}),
    ("Role", None, E("Role", "Роль", "Rolle"),
     E("A part people play in lending — credit officer, advisor; tasks go to a role, never to a name.",
       "Роль людей в кредитовании — кредитный специалист, консультант; задачи ставятся роли, не имени.",
       "Eine Rolle in der Kreditvergabe — Kreditsachbearbeiter, Berater; Aufgaben gehen an eine Rolle, nie an einen Namen."),
     # narrows Flow's: a lending role always names its roles in the sign-in system
     {"fields": {"flow/idp-roles": {"required": True}}}),
    ("HttpApi", None, E("HTTP API", "HTTP API", "HTTP-API"),
     E("A system Flow calls over HTTP. Its address and credentials are bound per environment, never here.",
       "Система, которую Flow вызывает по HTTP. Адрес и учётные данные задаются для каждой среды, не здесь.",
       "Ein System, das Flow über HTTP aufruft. Adresse und Zugangsdaten werden je Umgebung gebunden, nie hier."), {}),
    ("MailServer", None, E("Mail server", "Почтовый сервер", "Mailserver"),
     E("Where Flow sends mail through. Its address and credentials are bound per environment, never here.",
       "Через что Flow отправляет почту. Адрес и учётные данные задаются для каждой среды, не здесь.",
       "Worüber Flow Mail versendet. Adresse und Zugangsdaten werden je Umgebung gebunden, nie hier."), {}),
]

MODEL_EDGES = [("LoanApplication", "implements", "flow/Case"), ("Role", "implements", "flow/Performer"),
               ("HttpApi", "implements", "flow/ChannelOut"), ("HttpApi", "implements", "flow/ChannelIn"),
               ("MailServer", "implements", "flow/ChannelOut")]

# --- the definitions graph ---------------------------------------------------------------

# (id, kind, title, definition, properties)
NODES = [
    ("loan-approval", "flow/Process", E("Loan approval", "Одобрение кредита", "Kreditgenehmigung"),
     E("From a loan application to an open account, or a reasoned no.", "От заявки на кредит до открытого счёта или обоснованного отказа.",
       "Vom Kreditantrag bis zum eröffneten Konto oder einer begründeten Absage."),
     {"flow/case-type": "LoanApplication"}),
    ("credit-officer", "Role", E("Credit officer", "Кредитный специалист", "Kreditsachbearbeiter"),
     E("Decides loan applications.", "Решает заявки на кредит.", "Entscheidet Kreditanträge."), {"flow/idp-roles": ["credit-officer"]}),
    ("advisor", "Role", E("Advisor", "Консультант", "Berater"),
     E("Takes applications and collects documents with the customer.", "Принимает заявки и собирает документы с клиентом.",
       "Nimmt Anträge auf und sammelt Unterlagen mit dem Kunden."), {"flow/idp-roles": ["advisor"]}),
    ("receive", "flow/TakeStep", E("Receive", "Приём", "Eingang"),
     E("The application as an advisor submitted it through «Start».", "Заявка, как консультант подал её через «Начать».",
       "Der Antrag, wie ein Berater ihn über „Starten“ eingereicht hat."), {"flow/takes": "LoanApplication"}),
    ("score", "flow/DecisionStep", E("Score", "Оценка", "Bewertung"),
     E("Grades the risk by the scoring table.", "Оценивает риск по таблице оценки.", "Bewertet das Risiko nach der Bewertungstabelle."), {}),
    ("approve", "flow/HumanStep", E("Approve", "Одобрение", "Genehmigung"),
     E("A credit officer — never the one who started the case — approves, rejects or asks for documents.",
       "Кредитный специалист — не тот, кто начал дело, — одобряет, отклоняет или запрашивает документы.",
       "Ein Kreditsachbearbeiter — nie der, der den Fall begann — genehmigt, lehnt ab oder fordert Unterlagen an."),
     {"flow/deadline": "P2D"}),
    ("collect-documents", "flow/HumanStep", E("Collect documents", "Сбор документов", "Unterlagen sammeln"),
     E("An advisor collects what the credit officer asked for; then the application is scored again.",
       "Консультант собирает то, что запросил кредитный специалист; затем заявку оценивают снова.",
       "Ein Berater sammelt, was der Kreditsachbearbeiter verlangt hat; dann wird der Antrag neu bewertet."),
     {"flow/deadline": "P5D"}),
    ("open-account", "flow/CallStep", E("Open account", "Открытие счёта", "Konto eröffnen"),
     E("Asks core banking to open the loan account.", "Просит основную банковскую систему открыть кредитный счёт.",
       "Bittet das Kernbankensystem, das Kreditkonto zu eröffnen."), {}),
    ("notify", "flow/PutStep", E("Notify", "Уведомление", "Benachrichtigen"),
     E("Mails the decision to whoever started the case.", "Отправляет решение письмом тому, кто начал дело.",
       "Schickt die Entscheidung per Mail an den, der den Fall begann."),
     {"flow/template": "loan-decision", "flow/recipient": "initiator"}),
    ("approve-task", "flow/HumanTask", E("Decide the application", "Решить заявку", "Antrag entscheiden"),
     E("The credit officer's card: the application, its score, and the approval form.", "Карточка кредитного специалиста: заявка, её оценка и форма решения.",
       "Die Karte des Kreditsachbearbeiters: der Antrag, seine Bewertung und das Formular."),
     {"flow/collects": "ApprovalDecision", "flow/outcomes": list(OUTCOME), "flow/exclude-initiator": True}),
    ("documents-task", "flow/HumanTask", E("Collect the documents", "Собрать документы", "Unterlagen sammeln"),
     E("The advisor's card: what was asked for, and the form saying what was provided.", "Карточка консультанта: что запрошено и форма о том, что предоставлено.",
       "Die Karte des Beraters: was verlangt wurde, und das Formular dazu, was eingereicht wurde."),
     {"flow/collects": "DocumentsProvided", "flow/outcomes": ["provided"]}),
    ("scoring", "flow/DecisionTable", E("Scoring", "Оценка риска", "Risikobewertung"),
     E("Grades an application's risk from the amount, the income and the existing debt; the first matching row wins.",
       "Оценивает риск заявки по сумме, доходу и долгам; побеждает первая подходящая строка.",
       "Bewertet das Risiko eines Antrags nach Betrag, Einkommen und Schulden; die erste passende Zeile gewinnt."),
     {"flow/inputs": ["amount", "income", "debt"], "flow/hit-policy": "first"}),
    ("scoring-low", "flow/DecisionRow", E("Low risk", "Низкий риск", "Geringes Risiko"),
     E("Small amount, good income, little debt.", "Небольшая сумма, хороший доход, мало долгов.", "Kleiner Betrag, gutes Einkommen, wenig Schulden."),
     {"flow/order": 1, "flow/cells": ["<= 25000", ">= 3000", "< 500"], "flow/result": "low"}),
    ("scoring-medium", "flow/DecisionRow", E("Medium risk", "Средний риск", "Mittleres Risiko"),
     E("Up to 100 000 on a steady income.", "До 100 000 при стабильном доходе.", "Bis 100 000 bei stetigem Einkommen."),
     {"flow/order": 2, "flow/cells": ["<= 100000", ">= 2000", "< 1500"], "flow/result": "medium"}),
    ("scoring-high", "flow/DecisionRow", E("High risk", "Высокий риск", "Hohes Risiko"),
     E("Everything else.", "Всё остальное.", "Alles andere."),
     {"flow/order": 3, "flow/cells": ["-", "-", "-"], "flow/result": "high"}),
    ("create-account", "flow/Operation", E("Create account", "Создать счёт", "Konto anlegen"),
     E("Opens a loan account; safe to repeat with the same id.", "Открывает кредитный счёт; повтор с тем же id безопасен.",
       "Eröffnet ein Kreditkonto; mit derselben Id sicher wiederholbar."),
     {"flow/input": "AccountRequest", "flow/output": "AccountCreated", "flow/method": "POST", "flow/path": "/accounts", "flow/idempotent": True}),
    ("account-mapping", "flow/Mapping", E("Application to account request", "Заявка в запрос на счёт", "Antrag zu Kontoanfrage"),
     E("Which of the application's fields core banking gets.", "Какие поля заявки получает основная банковская система.",
       "Welche Felder des Antrags das Kernbankensystem bekommt."),
     {"flow/entries": {"principal": "amount", "term": "term_months", "product": "'consumer-loan'"}}),
    ("conversation", "flow/Conversation", E("Conversation", "Разговор", "Gespräch"),
     E("Task cards in the case's conversation.", "Карточки задач в разговоре дела.", "Aufgabenkarten im Gespräch des Falls."),
     {"flow/timeout": "PT10S", "flow/retries": 10}),
    ("loretile-graph", "flow/LoretileGraph", E("Case records", "Записи дел", "Falleinträge"),
     E("Where Flow writes each case's step runs, decisions and receipts.", "Куда Flow пишет выполнения шагов, решения и квитанции каждого дела.",
       "Wohin Flow die Schrittläufe, Entscheidungen und Belege jedes Falls schreibt."),
     {"flow/timeout": "PT10S"}),
    ("core-banking", "HttpApi", E("Core banking", "Основная банковская система", "Kernbankensystem"),
     E("The bank's account system.", "Система счетов банка.", "Das Kontensystem der Bank."),
     {"flow/timeout": "PT30S", "flow/retries": 3, "flow/rate": "50/s"}),
    ("mail", "MailServer", E("Mail", "Почта", "Mail"),
     E("The bank's outgoing mail.", "Исходящая почта банка.", "Die ausgehende Mail der Bank."),
     {"flow/timeout": "PT20S", "flow/retries": 5}),
]

APPLICANT = '"applicant_name": "Erika Mustermann", "birth_date": "1984-03-17", "iban": "DE89370400440532013000"'
TESTS = [
    ("test-approve", E("A small loan is approved", "Небольшой кредит одобрен", "Ein kleiner Kredit wird genehmigt"),
     E("Low risk; the credit officer approves; the account is opened and the advisor told.",
       "Низкий риск; кредитный специалист одобряет; счёт открыт, консультант извещён.",
       "Geringes Risiko; der Kreditsachbearbeiter genehmigt; das Konto wird eröffnet und der Berater benachrichtigt."),
     {"flow/given": '{"amount": 20000, "term_months": 48, "income": 4200, "debt": 300, "segment": "retail", ' + APPLICANT + '}',
      "flow/stubs": '{"create-account": {"account_number": "LN-0001"}}',
      "flow/people": '{"approve": {"by": "credit-officer", "outcome": "approve", "note": "Low risk, steady income."}}',
      "flow/expect": '{"path": ["receive", "score", "approve", "open-account", "notify"], "score": "low", "outcome": "approve"}'}),
    ("test-reject", E("A large loan on a small income is rejected", "Большой кредит при малом доходе отклонён", "Ein großer Kredit bei kleinem Einkommen wird abgelehnt"),
     E("High risk; the credit officer rejects; no account is opened.", "Высокий риск; кредитный специалист отклоняет; счёт не открыт.",
       "Hohes Risiko; der Kreditsachbearbeiter lehnt ab; kein Konto wird eröffnet."),
     {"flow/given": '{"amount": 400000, "term_months": 240, "income": 1800, "debt": 900, "segment": "retail", ' + APPLICANT + '}',
      "flow/people": '{"approve": {"by": "credit-officer", "outcome": "reject", "note": "Debt too high for the income."}}',
      "flow/expect": '{"path": ["receive", "score", "approve", "notify"], "score": "high", "outcome": "reject"}'}),
    ("test-documents", E("Documents asked for, then approved", "Запрошены документы, затем одобрено", "Unterlagen angefordert, dann genehmigt"),
     E("Medium risk; the credit officer asks for documents; the advisor collects them; scored again and approved.",
       "Средний риск; кредитный специалист запрашивает документы; консультант собирает их; повторная оценка и одобрение.",
       "Mittleres Risiko; der Kreditsachbearbeiter fordert Unterlagen an; der Berater sammelt sie; neu bewertet und genehmigt."),
     {"flow/given": '{"amount": 60000, "term_months": 84, "income": 3100, "debt": 700, "segment": "small-business", ' + APPLICANT + '}',
      "flow/stubs": '{"create-account": {"account_number": "LN-0002"}}',
      "flow/people": '{"approve": [{"by": "credit-officer", "outcome": "ask-for-documents", "note": "Two payslips, please."}, '
                     '{"by": "credit-officer", "outcome": "approve"}], "collect-documents": {"by": "advisor", "outcome": "provided", "documents": ["payslip 10/2026", "payslip 11/2026"]}}',
      "flow/expect": '{"path": ["receive", "score", "approve", "collect-documents", "score", "approve", "open-account", "notify"], "outcome": "approve"}'}),
]

STEPS = ["receive", "score", "approve", "collect-documents", "open-account", "notify"]
# (from, relation, to, edge properties)
LINKS = ([(s, "flow/step-of", "loan-approval", None) for s in STEPS] + [
    ("loan-approval", "flow/starts-with", "receive", None),
    ("receive", "flow/next", "score", None),
    ("score", "flow/next", "approve", None),
    ("approve", "flow/next", "open-account", {"flow/outcomes": ["approve"], "flow/order": 1}),
    ("approve", "flow/next", "notify", {"flow/outcomes": ["reject"], "flow/order": 2}),
    ("approve", "flow/next", "collect-documents", {"flow/outcomes": ["ask-for-documents"], "flow/order": 3}),
    ("collect-documents", "flow/next", "score", None),          # the loop back
    ("open-account", "flow/next", "notify", None),
    ("approve", "flow/human-task", "approve-task", None),
    ("collect-documents", "flow/human-task", "documents-task", None),
    ("approve-task", "flow/decidable-by", "credit-officer", None),
    ("documents-task", "flow/decidable-by", "advisor", None),
    ("loan-approval", "flow/decidable-by", "credit-officer", None),   # who may cancel a case
    ("loan-approval", "core/owned-by", "credit-officer", None),
    ("score", "flow/table", "scoring", None),
    ("scoring-low", "flow/row-of", "scoring", None),
    ("scoring-medium", "flow/row-of", "scoring", None),
    ("scoring-high", "flow/row-of", "scoring", None),
    ("receive", "flow/uses", "conversation", None),
    ("open-account", "flow/operation", "create-account", None),
    ("open-account", "flow/uses", "core-banking", None),
    ("open-account", "flow/uses", "account-mapping", None),
    ("notify", "flow/uses", "mail", None),
] + [(t, "flow/tests", "loan-approval", None) for t, *_ in TESTS])


def model(loc):
    events, ev = log("lnm", T0)
    # the include intents: Core's and Flow's declarations arrive as `core/…`, `flow/…`
    # published at seed (demos.clj :shipped-version): a release of the definitions is made on a published ontology
    ev([":graph-set", {":ontology": "ontology", ":shipped-version": "1.0.1"}], [":graph-set", {":includes": [CORE, FLOW]}])
    for tid, kind, title, definition, props in TYPES:
        n = {":status": ":accepted", ":title": tr(title, tid)[loc], ":definition": tr(definition, tid)[loc]}
        if kind:
            n = {":kind": kind, **n}
        if props:
            n[":properties"] = localized(props, loc)
        ev([":node-set", tid, n])
    for a, rel, b in MODEL_EDGES:
        ev([":edge-set", a, ":" + rel, b, {":status": ":accepted"}])
    return events


def data(loc):
    events, ev = log("lnd", T0 + 3600000)
    # its ontology graph, named; the server adds the copy when it seeds
    # Flow runs RELEASES, never the head: the definitions are published at seed (demos.clj). A data
    # graph's release is COUNTED: "r1" only marks it shipped — a fresh server makes r1 on the ontology
    # 1.0.1; one that seeded r1 on 1.0.0 re-seeds the graph and makes r2 on 1.0.1 (r1 stays)
    ev([":graph-set", {":ontology": MODEL_ID}], [":graph-set", {":shipped-version": "r1"}])
    for nid, kind, title, definition, props in NODES + [(t, "flow/TestCase", ti, d, p) for t, ti, d, p in TESTS]:
        n = {":status": ":accepted", ":kind": ":" + kind, ":title": tr(title, nid)[loc], ":definition": tr(definition, nid)[loc]}
        if props:
            n[":properties"] = props
        ev([":node-set", nid, n])
    for a, rel, b, props in LINKS:
        e = {":status": ":accepted"}
        if props:
            e[":properties"] = props
        ev([":edge-set", a, ":" + rel, b, e])
    return events


def write(name, build, what):
    out = {loc: build(loc) for loc in LOCS}
    assert len({tuple(e[":ev/id"] for e in evs) for evs in out.values()}) == 1, "locale ev/id sequences diverged"
    for loc, evs in out.items():
        with open(__file__.replace("build_lending.py", f"{name}.{loc}.edn"), "w") as fh:
            fh.write(f";; Demo graph — {what}. GENERATED by build_lending.py.\n")
            for e in evs:
                fh.write(edn(e) + "\n")
    return len(out["en"])


if __name__ == "__main__":
    n_model = write("lending-model", model, "the lending ontology (includes Core and Flow)")
    n_data = write("lending", data, "Flow's definitions for loan approval (on the lending ontology)")
    print(f"lending-model.{{ru,de,en}}.edn: {n_model} events, {len(TYPES)} types; "
          f"lending.{{ru,de,en}}.edn: {n_data} events, {len(NODES) + len(TESTS)} nodes, {len(LINKS)} links")
