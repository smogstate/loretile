#!/usr/bin/env python3
"""Builds kg/demo/lending-model.{ru,de,en}.edn and lending.{ru,de,en}.edn —
«Lending», Flow's demo (wiki/Flow.md § 16): written in ENGLISH first (Denis:
«Keep demo in English»), with Russian and German as the other demos have.

- «Lending ontology» (urn:loretile:demo:lending-model), a typed ontology
  that INCLUDES «Core» 1.0.0 and «Flow» 1.5.0 (build_pack_core.py,
  build_pack_flow.py — include intents, expanded at seed): the case type
  «Loan application» implementing `flow/Case`, its applicant's name, birth
  date and IBAN PERSONAL (kept in the server's vault, with a retention
  period); the forms a person fills («Approval decision», «Documents
  provided»); a check's reply, and the bureau's acceptance of a check it
  answers later; a core-banking call's request and reply (the other calls'
  requests are their mappings alone); a Role implementing
  `flow/Performer` with its sign-in role names; and two channel types — an
  HTTP API and a mail server — standing in for the modules' own packs
  (wiki/Flow.md § 11) until those ship.
- «Lending — processes» (urn:loretile:demo:lending), the DEFINITIONS graph
  on it: the process «Loan approval» — Receive, then the credit check (a
  call on «Credit bureau» that the bureau ANSWERS LATER — the step waits for
  its callback, correlated by the bureau's request id; ten minutes without
  one and a credit officer checks by hand) and the fraud check (a GET on
  «Fraud screening», its reply mapped into a check result) IN PARALLEL,
  joined at Score with `all`, fail-fast (wiki/Flow.md § 8b) →
  Score (a decision table of three rows on amount, income and debt) →
  Approve (a credit officer, never the initiator: Approve / Reject / Ask for
  documents, the last looping back through «Collect documents» to Score) →
  Open account (a call on «Core banking», UNDONE by «Close account» when a
  later step fails — § 8c) → Disburse (the PIVOT, undo: none: money paid
  out is not taken back by the engine; refused — a 422 — the case fails and
  the account is closed) → Notify (mail) — its roles, channel instances
  (how each signs in — OAuth2 client credentials, an API key, basic — but
  no address and no secret: those are bound per environment, outside a
  release) and four test cases. And since r4 (pack 1.3.0) an ENTITY process,
  «Borrower watch»: it follows a Borrower of a data graph (wiki/Flow.md § 8a)
  — Watch (a take of the borrower's own changes) → Assess (a table on its
  status) → back to Watch, or, closed, a Farewell mail and the end; its case
  is a «Borrower file», the shadow case in the records graph. Since r5
  (pack 1.4.0, Flow slice 7): the bank's working-time calendar (Vienna,
  Monday to Friday 09:00–17:00, the Austrian bank holidays), Approve's
  deadline counted in working days, the decision mail and the farewell
  mail as message templates (the decision's filled from Notify's mapping),
  an optional payslip on the application (a document a person uploads) and
  the S3 document store the process keeps documents in. Since r6 (pack
  1.5.0, Flow slice 8): an AI PRE-ASSESSMENT before Approve (a typed
  «Assessment» through Loretile's AI gateway, task `flow-assess`, shown on
  the credit officer's card as ADVICE — the credit decision stays the
  person's), its eval set of ten cases, and a high score refers the
  application to «Fraud review», a CHILD process (`may-start`) whose
  «Triage» decides by a LADDER: the fraud rules, then a small AI model, then
  a large one, then a fraud analyst — an AI answer taken alone only on
  MEASURED accuracy, «block» a person's alone.

Same conventions as build_platform.py: the same ids in every locale.
Regenerate: python3 kg/demo/build_lending.py"""
import json
from build_platform import L, LOCS, edn, log, tr, write_filters, write_tiles

T0 = 1757260000000
MODEL_ID = "urn:loretile:demo:lending-model"   # schema/demo-id "lending-model"
CORE = "urn:loretile:pack:core:1.0.0"
FLOW = "urn:loretile:pack:flow:1.5.0"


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
CHECK = {"clear": E("Clear", "Чисто", "Unauffällig"), "review": E("Needs review", "Нужна проверка", "Zu prüfen")}
BORROWER = {"open": E("Open", "Действует", "Aktiv"), "watch": E("On the watch list", "Под наблюдением", "Unter Beobachtung"),
            "closed": E("Closed", "Закрыт", "Geschlossen")}
VERDICT = {"clear": E("Clear", "Чисто", "Unauffällig"), "refer": E("Refer to an analyst's notes", "С пометкой аналитику", "Mit Vermerk an den Analysten"),
           "block": E("Block", "Заблокировать", "Sperren")}
TRIAGE_PROMPT = ("You triage a loan application a bank referred for fraud review.\n"
                 "Amount: {{amount}} EUR. Customer segment: {{segment}}. The bank's risk grade: {{score}}.\n"
                 "Answer clear (no sign of fraud), refer (let an analyst note it) or block (stop the application), with a one-sentence reason.")
KEEP = "P10Y"   # anti-money-laundering records: kept ten years, erasure refused until then
# the Austrian bank holidays, December 2026 and 2027 (24 and 31 December the banks' own; Good Friday too)
HOLIDAYS = ["2026-12-08", "2026-12-24", "2026-12-25", "2026-12-26", "2026-12-31",
            "2027-01-01", "2027-01-06", "2027-03-26", "2027-03-29", "2027-05-01", "2027-05-06", "2027-05-17", "2027-05-27",
            "2027-08-15", "2027-10-26", "2027-11-01", "2027-12-08", "2027-12-24", "2027-12-25", "2027-12-26", "2027-12-31"]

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
    # r6: what a loan application and the fraud review referred from it share — one owner per field name
    ("LoanFigures", ":interface", E("Loan figures", "Параметры кредита", "Kreditdaten"),
     E("The amount and the customer's segment: what an application and the fraud review referred from it both carry.",
       "Сумма и сегмент клиента: что несут и заявка, и направленная из неё проверка.",
       "Betrag und Kundensegment: was ein Antrag und die aus ihm angeforderte Betrugsprüfung beide tragen."),
     {"fields": {
         "amount": f(E("The amount asked for", "Запрошенная сумма", "Der beantragte Betrag"), value="money", required=True),
         "segment": f(E("The customer's segment", "Сегмент клиента", "Das Kundensegment"), value="text", enum=list(SEGMENT), labels=SEGMENT, required=True)}}),
    ("Verdict", ":interface", E("Verdict", "Решение", "Urteil"),
     E("A form or an answer that decides: its outcome.", "Форма или ответ, которые решают: их исход.", "Ein Formular oder eine Antwort, die entscheidet: ihr Ergebnis."),
     {"fields": {"outcome": f(E("The decision", "Решение", "Die Entscheidung"), value="text", min=1, required=True)}}),
    ("LoanApplication", None, E("Loan application", "Заявка на кредит", "Kreditantrag"),
     E("A customer's request for a loan: how much, for how long, what they earn and owe. The case «Loan approval» carries.",
       "Просьба клиента о кредите: сколько, на какой срок, сколько он зарабатывает и должен. Дело, которое ведёт «Одобрение кредита».",
       "Die Bitte eines Kunden um einen Kredit: wie viel, wie lange, was er verdient und schuldet. Der Fall, den „Kreditgenehmigung“ trägt."),
     {"fields": {
         # narrows LoanFigures' amount: a consumer loan's bounds
         "amount": f(E("The amount asked for", "Запрошенная сумма", "Der beantragte Betrag"), value="money", min=1000, max=1000000, required=True),
         "term_months": f(E("The requested term, in months", "Запрошенный срок, в месяцах", "Die gewünschte Laufzeit in Monaten"),
                          value="integer", min=6, max=360, required=True),
         "income": f(E("Net income per month", "Чистый доход в месяц", "Nettoeinkommen pro Monat"), value="money", required=True),
         "debt": f(E("Existing debt payments per month", "Платежи по имеющимся долгам в месяц", "Bestehende Schuldenraten pro Monat"),
                   value="money", required=True),
         "applicant_name": {**f(E("The applicant's full name", "Полное имя заявителя", "Der volle Name des Antragstellers"),
                                value="text", min=1, required=True), "personal": True, "retention": KEEP},
         "birth_date": {**f(E("The applicant's date of birth", "Дата рождения заявителя", "Das Geburtsdatum des Antragstellers"),
                            value="date", required=True), "personal": True, "retention": KEEP},
         "iban": {**f(E("The account the loan is paid into", "Счёт, на который выдаётся кредит", "Das Konto, auf das der Kredit ausgezahlt wird"),
                      value="iban", required=True), "personal": True, "retention": KEEP},
         # r5 (pack 1.4.0): an uploaded document — its bytes in the document store, its hash here
         "payslip": f(E("The applicant's latest payslip, uploaded", "Последний расчётный лист заявителя, загруженный",
                        "Die letzte Gehaltsabrechnung des Antragstellers, hochgeladen"), value="flow/document")}}),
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
    ("CheckResult", None, E("Check result", "Результат проверки", "Prüfergebnis"),
     E("A check's reply.", "Ответ проверки.", "Die Antwort einer Prüfung."),
     {"fields": {
         "result": f(E("What the check found", "Что нашла проверка", "Was die Prüfung fand"), value="text", enum=list(CHECK), labels=CHECK, required=True),
         "reference": f(E("The check's own reference", "Номер проверки", "Die Referenz der Prüfung"), value="text", min=1)}}),
    ("CheckAccepted", None, E("Check accepted", "Проверка принята", "Prüfung angenommen"),
     E("The bureau's first answer: the check is under way; its result follows as a callback.",
       "Первый ответ бюро: проверка идёт; её результат придёт отдельным сообщением.",
       "Die erste Antwort der Auskunftei: die Prüfung läuft; ihr Ergebnis folgt als Rückruf."),
     {"fields": {"request_id": f(E("The bureau's id of the check", "Id проверки в бюро", "Die Id der Prüfung bei der Auskunftei"),
                                 value="text", min=1, required=True)}}),
    # an ENTITY (wiki/Flow.md § 8a): a borrower lives in a data graph; «Borrower watch» follows its own changes
    # r6 (pack 1.5.0, Flow slice 8): the AI pre-assessment's answer, the fraud review child case and its verdict
    ("Assessment", None, E("Assessment", "Оценка ИИ", "Einschätzung"),
     E("An AI's pre-assessment of an application, for the credit officer: advice, never the decision.",
       "Предварительная оценка заявки ИИ для кредитного специалиста: совет, а не решение.",
       "Eine Voreinschätzung des Antrags durch eine KI für den Kreditsachbearbeiter: ein Rat, nie die Entscheidung."),
     {"fields": {
         "recommendation": f(E("What the AI recommends", "Что советует ИИ", "Was die KI empfiehlt"), value="text", enum=list(OUTCOME), labels=OUTCOME, required=True),
         "risk_notes": f(E("The risks it sees, in a sentence or two", "Какие риски он видит, в паре фраз", "Welche Risiken sie sieht, in ein, zwei Sätzen"), value="text"),
         "missing_documents": f(E("Documents it would ask for", "Какие документы он бы запросил", "Welche Unterlagen sie anfordern würde"),
                                value="list", items={"value": "text", "min": 1})}}),
    ("FraudReview", None, E("Fraud review", "Проверка на мошенничество", "Betrugsprüfung"),
     E("The case «Fraud review» carries: what the loan application it was referred from says, never the applicant's name.",
       "Дело, которое ведёт «Проверка на мошенничество»: что говорит заявка, из которой её направили, без имени заявителя.",
       "Der Fall, den „Betrugsprüfung“ trägt: was der Antrag sagt, aus dem sie kam, nie der Name des Antragstellers."),
     {"fields": {
         "score": f(E("The application's risk grade", "Оценка риска заявки", "Die Risikostufe des Antrags"), value="text", min=1)}}),
    ("FraudVerdict", None, E("Fraud verdict", "Вердикт о мошенничестве", "Betrugsurteil"),
     E("What a fraud triage decided — by the rules, an AI or a fraud analyst.", "Что решила проверка — правила, ИИ или аналитик.",
       "Was eine Betrugsprüfung entschied — die Regeln, eine KI oder ein Analyst."),
     {"fields": {
         "outcome": f(E("The verdict", "Вердикт", "Das Urteil"), value="text", enum=list(VERDICT), labels=VERDICT, required=True),   # narrows Verdict's
         "reason": f(E("Why, in a sentence", "Почему, одной фразой", "Warum, in einem Satz"), value="text")}}),
    ("Borrower", None, E("Borrower", "Заёмщик", "Kreditnehmer"),
     E("A customer holding loans with the bank, kept in a data graph; «Borrower watch» follows each one's changes.",
       "Клиент с кредитами в банке, в графе данных; «Наблюдение за заёмщиком» следит за изменениями каждого.",
       "Ein Kunde mit Krediten bei der Bank, in einem Datengraphen; „Kreditnehmer beobachten“ folgt den Änderungen jedes einzelnen."),
     {"fields": {
         "status": f(E("Where the borrower stands", "Положение заёмщика", "Wo der Kreditnehmer steht"),
                     value="text", enum=list(BORROWER), labels=BORROWER, required=True)}}),
    ("BorrowerFile", None, E("Borrower file", "Досье заёмщика", "Kreditnehmerakte"),
     E("The shadow case «Borrower watch» keeps for one borrower in its records graph: the borrower stays in its own graph.",
       "Теневое дело, которое «Наблюдение за заёмщиком» ведёт для заёмщика в графе записей: сам заёмщик остаётся в своём графе.",
       "Der Schattenfall, den „Kreditnehmer beobachten“ für einen Kreditnehmer im Eintragsgraphen führt: der Kreditnehmer bleibt in seinem Graphen."),
     {}),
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
    ("S3Store", None, E("Document store", "Хранилище документов", "Dokumentenspeicher"),
     E("An S3 bucket Flow keeps uploaded documents in. Its address and credentials are bound per environment, never here.",
       "Бакет S3, в котором Flow хранит загруженные документы. Адрес и учётные данные задаются для каждой среды, не здесь.",
       "Ein S3-Bucket, in dem Flow hochgeladene Dokumente aufbewahrt. Adresse und Zugangsdaten werden je Umgebung gebunden, nie hier."), {}),
]

MODEL_EDGES = [("LoanApplication", "implements", "flow/Case"), ("BorrowerFile", "implements", "flow/Case"), ("FraudReview", "implements", "flow/Case"),
               ("LoanApplication", "implements", "LoanFigures"), ("FraudReview", "implements", "LoanFigures"),
               ("ApprovalDecision", "implements", "Verdict"), ("FraudVerdict", "implements", "Verdict"), ("Role", "implements", "flow/Performer"),
               ("HttpApi", "implements", "flow/ChannelOut"), ("HttpApi", "implements", "flow/ChannelIn"),
               ("MailServer", "implements", "flow/ChannelOut"), ("S3Store", "implements", "flow/DocumentStore")]

# saved filters shipped with the ontology (build_platform.write_filters): (id, title, the filter's text) —
# on the definitions graph and on a records graph of loan applications and borrowers alike
FILTERS = [
    ("human-steps", E("Human steps", "Шаги людей", "Menschliche Schritte"), "n:flow/HumanStep"),
    ("point-of-no-return", E("Points of no return", "Точки невозврата", "Punkte ohne Rückkehr"), "`flow/pivot`"),
    ("changes-outside", E("Calls that change something", "Вызовы, которые что-то меняют", "Aufrufe, die etwas ändern"),
     "n:flow/Operation and (`flow/read-only` is null or not `flow/read-only`)"),
    ("large-loans", E("Large loans", "Крупные кредиты", "Große Kredite"), "n:LoanApplication and amount >= 100000"),
    ("watch-list", E("Borrowers on the watch list", "Заёмщики под наблюдением", "Kreditnehmer unter Beobachtung"),
     'n:Borrower and status = "watch"'),
]

# Home tiles shipped with the ontology (build_platform.write_tiles): (id, title, query, display)
TILES = [
    ("human-steps", E("Human steps", "Шаги людей", "Menschliche Schritte"), "MATCH (n:`flow/HumanStep`) RETURN n ORDER BY n.title", "list"),
    ("points-of-no-return", E("Points of no return", "Точки невозврата", "Punkte ohne Rückkehr"),
     "MATCH (n) WHERE n.`flow/pivot` RETURN count(*) AS steps", "number"),
]

# --- the definitions graph ---------------------------------------------------------------

# (id, kind, title, definition, properties)
NODES = [
    ("loan-approval", "flow/Process", E("Loan approval", "Одобрение кредита", "Kreditgenehmigung"),
     E("From a loan application to a paid-out loan, or a reasoned no.", "От заявки на кредит до выданного кредита или обоснованного отказа.",
       "Vom Kreditantrag bis zum ausgezahlten Kredit oder einer begründeten Absage."),
     # r6: budgets flowing down to the cases it calls (wiki/Flow.md § 10c)
     {"flow/case-type": "LoanApplication", "flow/max-depth": 2, "flow/max-children": 3, "flow/ai-token-budget": 60000}),
    ("credit-officer", "Role", E("Credit officer", "Кредитный специалист", "Kreditsachbearbeiter"),
     E("Decides loan applications.", "Решает заявки на кредит.", "Entscheidet Kreditanträge."), {"flow/idp-roles": ["credit-officer"]}),
    ("advisor", "Role", E("Advisor", "Консультант", "Berater"),
     E("Takes applications and collects documents with the customer.", "Принимает заявки и собирает документы с клиентом.",
       "Nimmt Anträge auf und sammelt Unterlagen mit dem Kunden."), {"flow/idp-roles": ["advisor"]}),
    ("receive", "flow/TakeStep", E("Receive", "Приём", "Eingang"),
     E("The application as an advisor submitted it through «Start»; then both checks run in parallel.",
       "Заявка, как консультант подал её через «Начать»; затем обе проверки идут параллельно.",
       "Der Antrag, wie ein Berater ihn über „Starten“ eingereicht hat; dann laufen beide Prüfungen parallel."),
     {"flow/takes": "LoanApplication", "flow/split": "parallel"}),
    ("credit-check", "flow/CallStep", E("Credit check", "Кредитная история", "Bonitätsprüfung"),
     E("Asks the credit bureau about the applicant — in parallel with the fraud check; the bureau answers later, within ten minutes.",
       "Спрашивает кредитное бюро о заявителе — параллельно с проверкой на мошенничество; бюро отвечает позже, в течение десяти минут.",
       "Fragt die Kreditauskunftei nach dem Antragsteller — parallel zur Betrugsprüfung; die Auskunftei antwortet später, binnen zehn Minuten."),
     {"flow/deadline": "PT10M"}),
    ("manual-credit-check", "flow/HumanStep", E("Check credit by hand", "Проверка вручную", "Bonität von Hand prüfen"),
     E("The bureau did not answer in time: a credit officer checks the applicant's credit and records the result.",
       "Бюро не ответило вовремя: кредитный специалист проверяет кредитную историю сам и записывает результат.",
       "Die Auskunftei hat nicht rechtzeitig geantwortet: ein Kreditsachbearbeiter prüft die Bonität selbst und hält das Ergebnis fest."), {}),
    ("fraud-check", "flow/CallStep", E("Fraud check", "Проверка на мошенничество", "Betrugsprüfung"),
     E("Screens the application for fraud — in parallel with the credit check.",
       "Проверяет заявку на мошенничество — параллельно с кредитной историей.",
       "Prüft den Antrag auf Betrug — parallel zur Bonitätsprüfung."), {}),
    ("score", "flow/DecisionStep", E("Score", "Оценка", "Bewertung"),
     E("Waits for both checks (a join of all, stopping at the first error), then grades the risk by the scoring table.",
       "Ждёт обе проверки (все ветви, прерываясь на первой ошибке), затем оценивает риск по таблице оценки.",
       "Wartet auf beide Prüfungen (alle Zweige, Abbruch beim ersten Fehler), dann bewertet es das Risiko nach der Bewertungstabelle."),
     {"flow/join": "all", "flow/branch-errors": "fail-fast"}),
    ("approve", "flow/HumanStep", E("Approve", "Одобрение", "Genehmigung"),
     E("A credit officer — never the one who started the case — approves, rejects or asks for documents.",
       "Кредитный специалист — не тот, кто начал дело, — одобряет, отклоняет или запрашивает документы.",
       "Ein Kreditsachbearbeiter — nie der, der den Fall begann — genehmigt, lehnt ab oder fordert Unterlagen an."),
     {"flow/business-deadline": "P2D"}),   # r5: two WORKING days on the bank's calendar
    ("collect-documents", "flow/HumanStep", E("Collect documents", "Сбор документов", "Unterlagen sammeln"),
     E("An advisor collects what the credit officer asked for; then the application is scored again.",
       "Консультант собирает то, что запросил кредитный специалист; затем заявку оценивают снова.",
       "Ein Berater sammelt, was der Kreditsachbearbeiter verlangt hat; dann wird der Antrag neu bewertet."),
     {"flow/deadline": "P5D"}),
    ("open-account", "flow/CallStep", E("Open account", "Открытие счёта", "Konto eröffnen"),
     E("Asks core banking to open the loan account; when a later step fails, «Close account» undoes it.",
       "Просит основную банковскую систему открыть кредитный счёт; если позже шаг не удался, «Закрыть счёт» откатывает это.",
       "Bittet das Kernbankensystem, das Kreditkonto zu eröffnen; scheitert ein späterer Schritt, macht „Konto schließen“ es rückgängig."), {}),
    ("disburse", "flow/CallStep", E("Disburse", "Выдача", "Auszahlen"),
     E("Pays the loan out — the pivot: once paid, nothing before it is undone by the engine.",
       "Выплачивает кредит — точка невозврата: после выплаты движок ничего раньше не откатывает.",
       "Zahlt den Kredit aus — der Wendepunkt: einmal ausgezahlt, macht die Engine nichts davor rückgängig."), {"flow/pivot": True}),
    ("notify", "flow/PutStep", E("Notify", "Уведомление", "Benachrichtigen"),
     E("Mails the decision to whoever started the case.", "Отправляет решение письмом тому, кто начал дело.",
       "Schickt die Entscheidung per Mail an den, der den Fall begann."),
     {"flow/template": "loan-decision", "flow/recipient": "initiator"}),
    ("approve-task", "flow/HumanTask", E("Decide the application", "Решить заявку", "Antrag entscheiden"),
     E("The credit officer's card: the application, its score, and the approval form.", "Карточка кредитного специалиста: заявка, её оценка и форма решения.",
       "Die Karte des Kreditsachbearbeiters: der Antrag, seine Bewertung und das Formular."),
     {"flow/collects": "ApprovalDecision", "flow/outcomes": list(OUTCOME), "flow/exclude-initiator": True}),
    ("manual-check-task", "flow/HumanTask", E("Check the credit by hand", "Проверить кредитную историю вручную", "Bonität von Hand prüfen"),
     E("The credit officer's card when the bureau is silent: what the check found.", "Карточка кредитного специалиста, когда бюро молчит: что нашла проверка.",
       "Die Karte des Kreditsachbearbeiters, wenn die Auskunftei schweigt: was die Prüfung fand."),
     {"flow/collects": "CheckResult", "flow/outcomes": ["checked"]}),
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
     {"flow/input": "AccountRequest", "flow/output": "AccountCreated", "flow/method": "POST", "flow/path": "/accounts", "flow/idempotent": True,
      "flow/business-errors": [409, 422]}),
    ("account-mapping", "flow/Mapping", E("Application to account request", "Заявка в запрос на счёт", "Antrag zu Kontoanfrage"),
     E("Which of the application's fields core banking gets, and the product line in a header.",
       "Какие поля заявки получает основная банковская система, и линия продуктов в заголовке.",
       "Welche Felder des Antrags das Kernbankensystem bekommt, und die Produktlinie in einem Header."),
     {"flow/entries": {"principal": "amount", "term": "term_months", "product": "'consumer-loan'", "header.X-Product-Line": "'consumer-loans'"}}),
    ("check-credit", "flow/Operation", E("Check credit", "Проверить кредитную историю", "Bonität prüfen"),
     E("Asks the bureau for the applicant's credit; the bureau accepts at once and posts the result later. Every request is an inquiry on the applicant's record: never repeated by itself.",
       "Запрашивает у бюро кредитную историю заявителя; бюро сразу принимает запрос и присылает результат позже. Каждый запрос — запись в истории заявителя: сам не повторяется.",
       "Fragt die Auskunftei nach der Bonität des Antragstellers; sie nimmt sofort an und schickt das Ergebnis später. Jede Anfrage ist ein Eintrag beim Antragsteller: nie von selbst wiederholt."),
     {"flow/output": "CheckAccepted", "flow/callback": "CheckResult", "flow/correlate-by": "reply.request_id",
      "flow/method": "POST", "flow/path": "/credit-checks", "flow/read-only": True}),
    ("screen-fraud", "flow/Operation", E("Screen for fraud", "Проверить на мошенничество", "Auf Betrug prüfen"),
     E("Screens the application against the bank's fraud rules; reads only.", "Проверяет заявку по правилам банка против мошенничества; только читает.",
       "Prüft den Antrag gegen die Betrugsregeln der Bank; liest nur."),
     {"flow/output": "CheckResult", "flow/method": "GET", "flow/path": "/screenings",
      "flow/idempotent": True, "flow/read-only": True}),
    ("check-mapping", "flow/Mapping", E("Application to check request", "Заявка в запрос проверки", "Antrag zu Prüfanfrage"),
     E("What the bureau is told: the amount and the segment, never the applicant's name or IBAN.",
       "Что сообщают бюро: сумму и сегмент, никогда имя заявителя или IBAN.",
       "Was die Auskunftei erfährt: Betrag und Segment, nie Name oder IBAN des Antragstellers."),
     {"flow/entries": {"amount": "amount", "segment": "segment"}}),
    ("fraud-mapping", "flow/Mapping", E("Application to screening query", "Заявка в запрос проверки", "Antrag zu Prüfabfrage"),
     E("The amount and the segment, as query parameters of the screening's GET.", "Сумма и сегмент — параметры запроса GET проверки.",
       "Betrag und Segment, als Abfrageparameter des GET der Prüfung."),
     {"flow/entries": {"query.amount": "amount", "query.segment": "segment"}}),
    ("fraud-reply-mapping", "flow/Mapping", E("Screening to check result", "Проверка в результат", "Prüfung zu Prüfergebnis"),
     E("The screening's verdict as a check result: a pass is clear, anything else needs review.",
       "Вердикт проверки как результат: «pass» — чисто, иначе нужна проверка.",
       "Das Urteil der Prüfung als Ergebnis: „pass“ ist unauffällig, alles andere zu prüfen."),
     {"flow/entries": {"result": "reply.verdict == 'pass' ? 'clear' : 'review'", "reference": "reply.screening_id"}}),
    ("close-account", "flow/Operation", E("Close account", "Закрыть счёт", "Konto schließen"),
     E("Closes an account core banking opened — the compensation of «Open account»; safe to repeat with the same id.",
       "Закрывает открытый основной банковской системой счёт — компенсация «Открытия счёта»; повтор с тем же id безопасен.",
       "Schließt ein vom Kernbankensystem eröffnetes Konto — die Kompensation von „Konto eröffnen“; mit derselben Id sicher wiederholbar."),
     {"flow/method": "POST", "flow/path": "/accounts/{account_number}/closure", "flow/idempotent": True}),
    ("closure-mapping", "flow/Mapping", E("Opened account to closure", "Открытый счёт в закрытие", "Eröffnetes Konto zu Schließung"),
     E("The account to close — in the path —, from «Create account»'s reply.", "Какой счёт закрыть — в пути запроса —, из ответа «Создать счёт».",
       "Welches Konto zu schließen ist — im Pfad —, aus der Antwort von „Konto anlegen“."),
     {"flow/entries": {"path.account_number": "reply.account_number", "reason": "'the loan was not paid out'"}}),
    ("pay-out", "flow/Operation", E("Pay out", "Выплатить", "Auszahlen"),
     E("Pays the loan into its account; safe to repeat with the same id. A 422 is core banking's refusal: the case is compensated.",
       "Выплачивает кредит на его счёт; повтор с тем же id безопасен. 422 — отказ основной банковской системы: дело откатывается.",
       "Zahlt den Kredit auf sein Konto aus; mit derselben Id sicher wiederholbar. Ein 422 ist die Ablehnung des Kernbankensystems: der Fall wird kompensiert."),
     {"flow/method": "POST", "flow/path": "/disbursements", "flow/idempotent": True, "flow/business-errors": [422]}),
    ("disbursement-mapping", "flow/Mapping", E("Application to disbursement", "Заявка в выдачу", "Antrag zu Auszahlung"),
     E("The account «Open account» made, and the amount.", "Счёт, открытый «Открытием счёта», и сумма.", "Das Konto, das „Konto eröffnen“ anlegte, und der Betrag."),
     {"flow/entries": {"account_number": "steps['open-account'].account_number", "amount": "amount"}}),
    ("conversation", "flow/Conversation", E("Conversation", "Разговор", "Gespräch"),
     E("Task cards in the case's conversation.", "Карточки задач в разговоре дела.", "Aufgabenkarten im Gespräch des Falls."),
     {"flow/timeout": "PT10S", "flow/retries": 10}),
    ("loretile-graph", "flow/LoretileGraph", E("Case records", "Записи дел", "Falleinträge"),
     E("Where Flow writes each case's step runs, decisions and receipts.", "Куда Flow пишет выполнения шагов, решения и квитанции каждого дела.",
       "Wohin Flow die Schrittläufe, Entscheidungen und Belege jedes Falls schreibt."),
     {"flow/timeout": "PT10S"}),
    ("core-banking", "HttpApi", E("Core banking", "Основная банковская система", "Kernbankensystem"),
     E("The bank's account system; Flow signs in with OAuth2 client credentials.", "Система счетов банка; Flow входит по OAuth2 (учётные данные клиента).",
       "Das Kontensystem der Bank; Flow meldet sich mit OAuth2-Client-Credentials an."),
     {"flow/timeout": "PT30S", "flow/retries": 3, "flow/rate": "50/s", "flow/auth": "oauth2-client-credentials"}),
    ("credit-bureau", "HttpApi", E("Credit bureau", "Кредитное бюро", "Kreditauskunftei"),
     E("The credit bureau the bank asks, by an API key; it posts its results back to Flow.",
       "Кредитное бюро, которое спрашивает банк, по ключу API; результаты оно присылает во Flow.",
       "Die Kreditauskunftei, die die Bank fragt, mit einem API-Schlüssel; ihre Ergebnisse schickt sie an Flow zurück."),
     {"flow/timeout": "PT5S", "flow/retries": 3, "flow/rate": "20/s", "flow/auth": "api-key", "flow/api-key-header": "X-Bureau-Key"}),
    ("fraud-service", "HttpApi", E("Fraud screening", "Проверка на мошенничество", "Betrugsprüfung"),
     E("The bank's fraud screening service, by user and password.", "Сервис банка для проверки на мошенничество, по логину и паролю.",
       "Der Betrugsprüfdienst der Bank, mit Benutzer und Passwort."),
     {"flow/timeout": "PT10S", "flow/retries": 3, "flow/auth": "basic"}),
    ("mail", "MailServer", E("Mail", "Почта", "Mail"),
     E("The bank's outgoing mail.", "Исходящая почта банка.", "Die ausgehende Mail der Bank."),
     {"flow/timeout": "PT20S", "flow/retries": 5}),
    # --- an ENTITY process (r4, pack 1.3.0, wiki/Flow.md § 8a): it follows a Borrower in a data graph ---
    ("borrower-watch", "flow/Process", E("Borrower watch", "Наблюдение за заёмщиком", "Kreditnehmer beobachten"),
     E("Follows one borrower in the bank's data graph, change by change, until the borrower is closed.",
       "Следит за одним заёмщиком в графе данных банка, изменение за изменением, пока заёмщик не закрыт.",
       "Folgt einem Kreditnehmer im Datengraphen der Bank, Änderung für Änderung, bis er geschlossen ist."),
     {"flow/case-type": "BorrowerFile", "flow/entity": "Borrower"}),
    ("watch", "flow/TakeStep", E("Watch", "Наблюдение", "Beobachten"),
     E("Waits for the borrower's next change in its data graph.", "Ждёт следующего изменения заёмщика в его графе данных.",
       "Wartet auf die nächste Änderung des Kreditnehmers in seinem Datengraphen."),
     {"flow/takes": "Borrower"}),
    ("assess", "flow/DecisionStep", E("Assess", "Оценка", "Einschätzen"),
     E("Reads the borrower's status by the watch rules.", "Читает положение заёмщика по правилам наблюдения.",
       "Liest den Stand des Kreditnehmers nach den Beobachtungsregeln."), {}),
    ("farewell", "flow/PutStep", E("Farewell", "Прощание", "Abschied"),
     E("The borrower is closed: whoever opened the watch is told, and the watch ends.",
       "Заёмщик закрыт: тот, кто начал наблюдение, извещён, наблюдение кончается.",
       "Der Kreditnehmer ist geschlossen: wer die Beobachtung begann, wird benachrichtigt, und sie endet."),
     {"flow/template": "borrower-closed", "flow/recipient": "initiator"}),
    ("watch-rules", "flow/DecisionTable", E("Watch rules", "Правила наблюдения", "Beobachtungsregeln"),
     E("What a borrower's status means for the watch; the first matching row wins.",
       "Что положение заёмщика значит для наблюдения; побеждает первая подходящая строка.",
       "Was der Stand eines Kreditnehmers für die Beobachtung bedeutet; die erste passende Zeile gewinnt."),
     {"flow/inputs": ["status"], "flow/hit-policy": "first"}),
    ("watch-closed", "flow/DecisionRow", E("Closed", "Закрыт", "Geschlossen"),
     E("The borrower is closed: the watch ends.", "Заёмщик закрыт: наблюдение кончается.", "Der Kreditnehmer ist geschlossen: die Beobachtung endet."),
     {"flow/order": 1, "flow/cells": ['"closed"'], "flow/result": "closed"}),
    ("watch-on", "flow/DecisionRow", E("Still a borrower", "Всё ещё заёмщик", "Weiter Kreditnehmer"),
     E("Anything else: the watch goes on.", "Всё остальное: наблюдение продолжается.", "Alles andere: die Beobachtung geht weiter."),
     {"flow/order": 2, "flow/cells": ["-"], "flow/result": "on"}),
    # --- r5 (pack 1.4.0, Flow slice 7): working time, message templates, the document store ---
    ("bank-calendar", "flow/Calendar", E("Bank calendar", "Календарь банка", "Bankkalender"),
     E("The bank's working time in Vienna: Monday to Friday, nine to five, never on an Austrian bank holiday.",
       "Рабочее время банка в Вене: с понедельника по пятницу, с девяти до пяти, кроме банковских праздников Австрии.",
       "Die Arbeitszeit der Bank in Wien: Montag bis Freitag, neun bis fünf, nie an einem österreichischen Bankfeiertag."),
     {"flow/zone": "Europe/Vienna", "flow/workdays": ["mon", "tue", "wed", "thu", "fri"],
      "flow/holidays": HOLIDAYS, "flow/opens": "09:00", "flow/closes": "17:00"}),
    ("loan-decision-mail", "flow/MessageTemplate", E("Loan decision mail", "Письмо о решении", "Mail zur Kreditentscheidung"),
     E("Tells whoever started the case what was decided, for how much and how long.",
       "Сообщает тому, кто начал дело, что решено, на какую сумму и срок.",
       "Teilt dem, der den Fall begann, mit, was entschieden wurde, über welchen Betrag und welche Laufzeit."),
     {"flow/subject": "Your loan application: {{decision}}",
      "flow/text": "The decision on the loan application: {{decision}}.\nAmount: {{amount}} EUR, term: {{term}} months.",
      "flow/html": "<p>The decision on the loan application: <b>{{decision}}</b>.</p><p>Amount: {{amount}} EUR, term: {{term}} months.</p>"}),
    ("notify-mapping", "flow/Mapping", E("Decision to mail", "Решение в письмо", "Entscheidung zu Mail"),
     E("What the decision mail's placeholders are filled with: the decision, the amount and the term.",
       "Чем заполняются места в письме о решении: решение, сумма и срок.",
       "Womit die Platzhalter der Entscheidungsmail gefüllt werden: die Entscheidung, der Betrag und die Laufzeit."),
     {"flow/entries": {"decision": "steps.approve.outcome", "amount": "amount", "term": "term_months"}}),
    ("borrower-closed-mail", "flow/MessageTemplate", E("Borrower closed mail", "Письмо о закрытии заёмщика", "Mail zum geschlossenen Kreditnehmer"),
     E("Tells whoever opened the watch that the borrower is closed; it names nothing of the borrower.",
       "Сообщает тому, кто начал наблюдение, что заёмщик закрыт; ничего о заёмщике не называет.",
       "Teilt dem, der die Beobachtung begann, mit, dass der Kreditnehmer geschlossen ist; es nennt nichts über ihn."),
     {"flow/subject": "A borrower watch has ended",
      "flow/text": "The borrower you were watching is closed, and the watch has ended."}),
    ("documents", "S3Store", E("Documents", "Документы", "Dokumente"),
     E("Where the applications' uploaded documents are kept: PDFs and pictures up to 10 MB.",
       "Где хранятся загруженные документы заявок: PDF и изображения до 10 МБ.",
       "Wo die hochgeladenen Dokumente der Anträge liegen: PDFs und Bilder bis 10 MB."),
     {"flow/max-bytes": 10485760, "flow/media-types": ["application/pdf", "image/png", "image/jpeg"],
      "flow/timeout": "PT30S", "flow/retries": 3}),
    # --- r6 (pack 1.5.0, Flow slice 8): AI steps, the decision ladder, eval sets, a child process ---
    ("ai-gateway", "flow/ModelGateway", E("AI gateway", "Шлюз ИИ", "KI-Gateway"),
     E("Loretile's own AI gateway: the AI model, the keys and the daily cap are the server's; Flow names the task.",
       "Собственный шлюз ИИ Loretile: ИИ-модель, ключи и дневной лимит — на сервере; Flow называет задачу.",
       "Loretiles eigenes KI-Gateway: KI-Modell, Schlüssel und Tageslimit sind des Servers; Flow nennt die Aufgabe."),
     {"flow/timeout": "PT60S", "flow/retries": 2}),
    ("pre-assess", "flow/AIStep", E("Pre-assess", "Предоценка", "Voreinschätzung"),
     E("An AI reads the application's figures and its score and writes advice for the credit officer — never the decision.",
       "ИИ читает цифры заявки и её оценку и пишет совет кредитному специалисту — не решение.",
       "Eine KI liest die Zahlen des Antrags und seine Bewertung und schreibt einen Rat für den Kreditsachbearbeiter — nie die Entscheidung."), {}),
    ("pre-assess-task", "flow/AITask", E("Pre-assess the application", "Предоценить заявку", "Antrag voreinschätzen"),
     E("The prompt, the answer's type (an Assessment) and the pinned AI model.", "Подсказка, тип ответа (оценка) и закреплённая ИИ-модель.",
       "Der Prompt, der Typ der Antwort (eine Einschätzung) und das festgelegte KI-Modell."),
     {"flow/prompt": "You pre-assess a consumer loan application for a bank's credit officer. Your answer is ADVICE; the officer decides.\n"
                     "Amount: {{amount}} EUR. Term: {{term}} months. Net monthly income: {{income}} EUR. Existing debt payments: {{debt}} EUR a month.\n"
                     "Customer segment: {{segment}}. The bank's scoring table graded the risk: {{score}}.\n"
                     "Recommend approve, reject or ask-for-documents; note the risks you see in a sentence or two; list the documents you would ask for.",
      "flow/returns": "Assessment", "flow/model-task": "flow-assess", "flow/model": "claude-sonnet-5-6", "flow/max-tokens": 800, "flow/misfit-retries": 1}),
    ("assess-mapping", "flow/Mapping", E("Application to the pre-assessment", "Заявка в предоценку", "Antrag zur Voreinschätzung"),
     E("What the AI is told: the figures and the score — never the applicant's name, birth date or IBAN.",
       "Что сообщают ИИ: цифры и оценку — никогда имя, дату рождения или IBAN заявителя.",
       "Was die KI erfährt: die Zahlen und die Bewertung — nie Name, Geburtsdatum oder IBAN des Antragstellers."),
     {"flow/entries": {"amount": "amount", "term": "term_months", "income": "income", "debt": "debt", "segment": "segment", "score": "steps.score.result"}}),
    ("fraud-referral", "flow/CallProcessStep", E("Fraud referral", "Направление на проверку", "Betrugsprüfung anfordern"),
     E("A high score: the application is referred to «Fraud review», a child case, and waits for its verdict.",
       "Высокий риск: заявку направляют в «Проверку на мошенничество», дочернее дело, и ждут вердикта.",
       "Hohes Risiko: der Antrag geht an „Betrugsprüfung“, einen Kindfall, und wartet auf ihr Urteil."), {"flow/wait": True}),
    ("referral-mapping", "flow/Mapping", E("Application to fraud review", "Заявка в проверку", "Antrag zur Betrugsprüfung"),
     E("The child case's fields: the amount, the segment and the score.", "Поля дочернего дела: сумма, сегмент и оценка.",
       "Die Felder des Kindfalls: Betrag, Segment und Bewertung."),
     {"flow/entries": {"amount": "amount", "segment": "segment", "score": "steps.score.result"}}),
    ("fraud-review", "flow/Process", E("Fraud review", "Проверка на мошенничество", "Betrugsprüfung"),
     E("A referred application triaged for fraud: by the rules, then a small AI model, then a large one, then a fraud analyst.",
       "Направленная заявка проверяется на мошенничество: правилами, затем малой ИИ-моделью, затем большой, затем аналитиком.",
       "Ein angeforderter Antrag wird auf Betrug geprüft: nach den Regeln, dann einem kleinen KI-Modell, dann einem großen, dann einem Analysten."),
     {"flow/case-type": "FraudReview"}),
    ("fraud-analyst", "Role", E("Fraud analyst", "Аналитик по мошенничеству", "Betrugsanalyst"),
     E("Decides what the rules and the AI could not, and alone blocks an application.", "Решает то, что не решили правила и ИИ, и один может заблокировать заявку.",
       "Entscheidet, was Regeln und KI nicht konnten, und sperrt allein einen Antrag."), {"flow/idp-roles": ["fraud-analyst"]}),
    ("triage", "flow/DecisionStep", E("Triage", "Сортировка", "Triage"),
     E("The decision ladder: the fraud rules; unsure, a small AI model, then a large one; still unsure, a fraud analyst. An AI answer is taken alone only when its measured accuracy holds; «block» only a person decides.",
       "Лестница решения: правила; если не уверены — малая ИИ-модель, затем большая; всё ещё нет — аналитик. Ответ ИИ принимается сам, только когда его измеренная точность держится; «заблокировать» решает только человек.",
       "Die Entscheidungsleiter: die Betrugsregeln; unsicher, ein kleines KI-Modell, dann ein großes; weiter unsicher, ein Analyst. Eine KI-Antwort gilt allein nur bei gemessener Genauigkeit; „sperren“ entscheidet nur ein Mensch."),
     {"flow/climb-on": "unsure", "flow/auto-threshold": 0.95, "flow/min-labels": 30, "flow/spot-check": 0.05, "flow/person-only": ["block"]}),
    ("fraud-rules", "flow/DecisionTable", E("Fraud rules", "Правила проверки", "Betrugsregeln"),
     E("Clears what is plainly fine; anything else is unsure and climbs the ladder.", "Пропускает явно чистое; остальное — «не уверены», выше по лестнице.",
       "Lässt durch, was eindeutig unauffällig ist; alles andere ist unsicher und steigt die Leiter hinauf."),
     {"flow/inputs": ["amount", "segment"], "flow/hit-policy": "first"}),
    ("fraud-rules-clear", "flow/DecisionRow", E("Plainly fine", "Явно чисто", "Eindeutig unauffällig"),
     E("Up to 100 000 for a retail customer.", "До 100 000 для розничного клиента.", "Bis 100 000 für einen Privatkunden."),
     {"flow/order": 1, "flow/cells": ["<= 100000", '"retail"'], "flow/result": "clear"}),
    ("fraud-rules-unsure", "flow/DecisionRow", E("Unsure", "Не уверены", "Unsicher"),
     E("Everything else.", "Всё остальное.", "Alles andere."), {"flow/order": 2, "flow/cells": ["-", "-"], "flow/result": "unsure"}),
    ("triage-small", "flow/AITask", E("Triage — small AI model", "Сортировка — малая ИИ-модель", "Triage — kleines KI-Modell"),
     E("The ladder's first AI rung: a small, cheap AI model, asked twice — the two answers must agree.",
       "Первая ступень ИИ: малая дешёвая ИИ-модель, спрошенная дважды — ответы должны совпасть.",
       "Die erste KI-Stufe: ein kleines, günstiges KI-Modell, zweimal gefragt — die Antworten müssen übereinstimmen."),
     {"flow/prompt": TRIAGE_PROMPT, "flow/returns": "FraudVerdict", "flow/model-task": "flow-triage-small", "flow/model": "claude-haiku-5-5",
      "flow/samples": 2, "flow/max-tokens": 300}),
    ("triage-large", "flow/AITask", E("Triage — large AI model", "Сортировка — большая ИИ-модель", "Triage — großes KI-Modell"),
     E("The ladder's second AI rung: a larger AI model, when the small one was not sure enough.",
       "Вторая ступень ИИ: большая ИИ-модель, когда малая была недостаточно уверена.",
       "Die zweite KI-Stufe: ein größeres KI-Modell, wenn das kleine nicht sicher genug war."),
     {"flow/prompt": TRIAGE_PROMPT, "flow/returns": "FraudVerdict", "flow/model-task": "flow-triage-large", "flow/model": "claude-sonnet-5-6",
      "flow/max-tokens": 400}),
    ("triage-mapping", "flow/Mapping", E("Fraud review to triage", "Проверка в сортировку", "Betrugsprüfung zur Triage"),
     E("What the triage's AI is told: the amount, the segment and the score.", "Что сообщают ИИ сортировки: сумму, сегмент и оценку.",
       "Was die KI der Triage erfährt: Betrag, Segment und Bewertung."),
     {"flow/entries": {"amount": "amount", "segment": "segment", "score": "score"}}),
    ("fraud-verdict-task", "flow/HumanTask", E("Decide the fraud verdict", "Решить вердикт", "Betrugsurteil fällen"),
     E("The fraud analyst's card — the AI's guess NOT shown: what the analyst decides measures the AI.",
       "Карточка аналитика — догадка ИИ НЕ показана: решение аналитика измеряет ИИ.",
       "Die Karte des Analysten — die Vermutung der KI NICHT gezeigt: was der Analyst entscheidet, misst die KI."),
     {"flow/collects": "FraudVerdict", "flow/outcomes": list(VERDICT)}),
]

# (id, input, expected — field by field — of the pre-assessment): ten cases a release's evals run
ASSESS_EVALS = [
    ("eval-small-steady", {"amount": 15000, "term": 36, "income": 4500, "debt": 200, "segment": "retail", "score": "low"}, "approve"),
    ("eval-small-business", {"amount": 25000, "term": 60, "income": 5200, "debt": 400, "segment": "small-business", "score": "low"}, "approve"),
    ("eval-private-low", {"amount": 20000, "term": 24, "income": 9000, "debt": 0, "segment": "private", "score": "low"}, "approve"),
    ("eval-medium-thin", {"amount": 60000, "term": 84, "income": 3100, "debt": 700, "segment": "small-business", "score": "medium"}, "ask-for-documents"),
    ("eval-medium-steady", {"amount": 80000, "term": 120, "income": 6000, "debt": 500, "segment": "retail", "score": "medium"}, "approve"),
    ("eval-medium-debt", {"amount": 90000, "term": 96, "income": 2400, "debt": 1400, "segment": "retail", "score": "medium"}, "ask-for-documents"),
    ("eval-high-income-low", {"amount": 400000, "term": 240, "income": 1800, "debt": 900, "segment": "retail", "score": "high"}, "reject"),
    ("eval-high-debt", {"amount": 150000, "term": 180, "income": 2500, "debt": 2000, "segment": "retail", "score": "high"}, "reject"),
    ("eval-high-business", {"amount": 300000, "term": 120, "income": 3000, "debt": 2500, "segment": "small-business", "score": "high"}, "reject"),
    ("eval-high-private", {"amount": 500000, "term": 240, "income": 30000, "debt": 1000, "segment": "private", "score": "high"}, "ask-for-documents"),
]
TRIAGE_EVALS = [
    ("eval-triage-retail", {"amount": 150000, "segment": "retail", "score": "high"}, "refer"),
    ("eval-triage-business", {"amount": 300000, "segment": "small-business", "score": "high"}, "refer"),
    ("eval-triage-huge", {"amount": 1000000, "segment": "retail", "score": "high"}, "block"),
    ("eval-triage-private", {"amount": 500000, "segment": "private", "score": "high"}, "clear"),
]
EVAL_SETS = [("pre-assess-evals", "pre-assess-task", 0.8, "recommendation", ASSESS_EVALS, E("Pre-assessment evals", "Оценка предоценки", "Evaluation der Voreinschätzung")),
             ("triage-small-evals", "triage-small", 0.75, "outcome", TRIAGE_EVALS, E("Small triage evals", "Оценка малой сортировки", "Evaluation der kleinen Triage")),
             ("triage-large-evals", "triage-large", 0.75, "outcome", TRIAGE_EVALS, E("Large triage evals", "Оценка большой сортировки", "Evaluation der großen Triage"))]


def j(x):
    return json.dumps(x, ensure_ascii=False)


EVAL_NODES = []
EVAL_LINKS = []
for sid, task, thr, field, cases, title in EVAL_SETS:
    EVAL_NODES.append((sid, "flow/EvalSet", title, E("The cases the release gate asks this AI task; a share below the threshold fails the release.",
                                                       "Случаи, которые шлюз выпуска задаёт этой задаче ИИ; доля ниже порога — выпуск не проходит.",
                                                       "Die Fälle, die das Release-Gate dieser KI-Aufgabe stellt; ein Anteil unter der Schwelle lässt das Release scheitern."),
                       {"flow/threshold": thr}))
    EVAL_LINKS.append((sid, "flow/evaluates", task, None))
    for cid, inp, want in cases:
        nid = cid if sid == "pre-assess-evals" else f"{sid}-{cid}"
        EVAL_NODES.append((nid, "flow/EvalCase", E(cid, cid, cid), E("One input and the answer expected of it.", "Один вход и ожидаемый ответ.", "Eine Eingabe und die erwartete Antwort."),
                           {"flow/eval-input": j(inp), "flow/expected": j({field: want})}))
        EVAL_LINKS.append((nid, "flow/eval-in", sid, None))

APPLICANT = '"applicant_name": "Erika Mustermann", "birth_date": "1984-03-17", "iban": "DE89370400440532013000"'
# a callback operation's stub is its CALLBACK (the runner posts it); the screening's is its raw reply, mapped
CHECKS = ('"check-credit": {"result": "clear", "reference": "CB-1"}, "screen-fraud": {"verdict": "pass", "screening_id": "FS-1"}, '
          # r6: an AI task's stub is its answer; the fraud triage's two rungs (no measured history in a test: never auto)
          '"pre-assess-task": {"recommendation": "approve", "risk_notes": "Steady income against the amount.", "missing_documents": []}, '
          '"triage-small": {"outcome": "refer", "reason": "A large amount."}, "triage-large": {"outcome": "refer", "reason": "A large amount."}')
BEFORE = '"receive", "credit-check", "fraud-check", "score", "pre-assess", "approve"'
TESTS = [
    ("test-approve", E("A small loan is approved", "Небольшой кредит одобрен", "Ein kleiner Kredit wird genehmigt"),
     E("Low risk; the credit officer approves; the account is opened and the advisor told.",
       "Низкий риск; кредитный специалист одобряет; счёт открыт, консультант извещён.",
       "Geringes Risiko; der Kreditsachbearbeiter genehmigt; das Konto wird eröffnet und der Berater benachrichtigt."),
     {"flow/given": '{"amount": 20000, "term_months": 48, "income": 4200, "debt": 300, "segment": "retail", ' + APPLICANT + '}',
      "flow/stubs": '{' + CHECKS + ', "create-account": {"account_number": "LN-0001"}, "pay-out": {"paid": true}}',
      "flow/people": '{"approve": {"by": "credit-officer", "outcome": "approve", "note": "Low risk, steady income."}}',
      "flow/expect": '{"path": [' + BEFORE + ', "open-account", "disburse", "notify"], "score": "low", "outcome": "approve", "final": "completed"}'}),
    ("test-reject", E("A large loan on a small income is rejected", "Большой кредит при малом доходе отклонён", "Ein großer Kredit bei kleinem Einkommen wird abgelehnt"),
     E("High risk; the credit officer rejects; no account is opened.", "Высокий риск; кредитный специалист отклоняет; счёт не открыт.",
       "Hohes Risiko; der Kreditsachbearbeiter lehnt ab; kein Konto wird eröffnet."),
     {"flow/given": '{"amount": 400000, "term_months": 240, "income": 1800, "debt": 900, "segment": "retail", ' + APPLICANT + '}',
      "flow/stubs": '{' + CHECKS + '}',
      "flow/people": '{"approve": {"by": "credit-officer", "outcome": "reject", "note": "Debt too high for the income."}, '
                     '"triage": {"by": "fraud-analyst", "outcome": "refer", "reason": "Income far below the amount."}}',
      # r6: a high score goes through «Fraud review» first — a child case, its triage climbing to the analyst
      "flow/expect": '{"path": ["receive", "credit-check", "fraud-check", "score", "fraud-referral", "pre-assess", "approve", "notify"], '
                     '"score": "high", "fraud-referral": "refer", "outcome": "reject"}'}),
    ("test-documents", E("Documents asked for, then approved", "Запрошены документы, затем одобрено", "Unterlagen angefordert, dann genehmigt"),
     E("Medium risk; the credit officer asks for documents; the advisor collects them; scored again and approved.",
       "Средний риск; кредитный специалист запрашивает документы; консультант собирает их; повторная оценка и одобрение.",
       "Mittleres Risiko; der Kreditsachbearbeiter fordert Unterlagen an; der Berater sammelt sie; neu bewertet und genehmigt."),
     {"flow/given": '{"amount": 60000, "term_months": 84, "income": 3100, "debt": 700, "segment": "small-business", ' + APPLICANT + '}',
      "flow/stubs": '{' + CHECKS + ', "create-account": {"account_number": "LN-0002"}, "pay-out": {"paid": true}}',
      "flow/people": '{"approve": [{"by": "credit-officer", "outcome": "ask-for-documents", "note": "Two payslips, please."}, '
                     '{"by": "credit-officer", "outcome": "approve"}], "collect-documents": {"by": "advisor", "outcome": "provided", "documents": ["payslip 10/2026", "payslip 11/2026"]}}',
      "flow/expect": '{"path": [' + BEFORE + ', "collect-documents", "score", "pre-assess", "approve", "open-account", "disburse", "notify"], "outcome": "approve"}'}),
    ("test-refused", E("A refused payout closes the account", "Отказ в выплате закрывает счёт", "Eine abgelehnte Auszahlung schließt das Konto"),
     E("Approved and the account opened, but core banking refuses the payout: the case fails and «Close account» undoes the opening.",
       "Одобрено и счёт открыт, но основная банковская система отказывает в выплате: дело завершается сбоем, «Закрыть счёт» откатывает открытие.",
       "Genehmigt und das Konto eröffnet, aber das Kernbankensystem lehnt die Auszahlung ab: der Fall scheitert, „Konto schließen“ macht die Eröffnung rückgängig."),
     {"flow/given": '{"amount": 20000, "term_months": 48, "income": 4200, "debt": 300, "segment": "retail", ' + APPLICANT + '}',
      "flow/stubs": '{' + CHECKS + ', "create-account": {"account_number": "LN-0003"}, "pay-out": {"$error": "business", "message": "HTTP 422 limit"}, '
                    '"close-account": {"closed": true}}',
      "flow/people": '{"approve": {"by": "credit-officer", "outcome": "approve"}}',
      "flow/expect": '{"path": [' + BEFORE + ', "open-account", "disburse"], "final": "failed", "compensated": ["open-account"]}'}),
    ("test-blocked", E("A fraud analyst blocks a high-risk application", "Аналитик блокирует рискованную заявку", "Ein Analyst sperrt einen riskanten Antrag"),
     E("High risk; the fraud review climbs to the analyst, who blocks it; the officer never sees it, the advisor is told.",
       "Высокий риск; проверка доходит до аналитика, он блокирует; кредитный специалист её не видит, консультант извещён.",
       "Hohes Risiko; die Prüfung steigt bis zum Analysten, der sperrt; der Kreditsachbearbeiter sieht ihn nie, der Berater wird benachrichtigt."),
     {"flow/given": '{"amount": 900000, "term_months": 360, "income": 2000, "debt": 1500, "segment": "retail", ' + APPLICANT + '}',
      "flow/stubs": '{' + CHECKS + '}',
      "flow/people": '{"triage": {"by": "fraud-analyst", "outcome": "block", "reason": "Pattern of a known fraud ring."}}',
      "flow/expect": '{"path": ["receive", "credit-check", "fraud-check", "score", "fraud-referral", "notify"], "fraud-referral": "block", "final": "completed"}'}),
]

STEPS = ["receive", "credit-check", "manual-credit-check", "fraud-check", "score", "pre-assess", "fraud-referral", "approve", "collect-documents",
         "open-account", "disburse", "notify"]
# (from, relation, to, edge properties)
LINKS = ([(s, "flow/step-of", "loan-approval", None) for s in STEPS]
         + [(s, "flow/step-of", "borrower-watch", None) for s in ["watch", "assess", "farewell"]] + [
    ("loan-approval", "flow/starts-with", "receive", None),
    ("receive", "flow/next", "credit-check", {"flow/order": 1}),     # receive splits: both run in parallel …
    ("receive", "flow/next", "fraud-check", {"flow/order": 2}),
    ("credit-check", "flow/next", "score", None),                    # … and join at score
    ("credit-check", "flow/on-deadline", "manual-credit-check", None), # the bureau silent: by hand, then the join
    ("manual-credit-check", "flow/next", "score", None),
    ("fraud-check", "flow/next", "score", None),
    # r6: the pre-assessment before Approve; a high score through «Fraud review» first
    ("score", "flow/next", "pre-assess", {"flow/outcomes": ["low", "medium"], "flow/order": 1}),
    ("score", "flow/next", "fraud-referral", {"flow/outcomes": ["high"], "flow/order": 2}),
    ("fraud-referral", "flow/next", "pre-assess", {"flow/outcomes": ["clear", "refer"], "flow/order": 1}),
    ("fraud-referral", "flow/next", "notify", {"flow/outcomes": ["block"], "flow/order": 2}),
    ("pre-assess", "flow/next", "approve", None),
    ("approve", "flow/next", "open-account", {"flow/outcomes": ["approve"], "flow/order": 1}),
    ("approve", "flow/next", "notify", {"flow/outcomes": ["reject"], "flow/order": 2}),
    ("approve", "flow/next", "collect-documents", {"flow/outcomes": ["ask-for-documents"], "flow/order": 3}),
    ("collect-documents", "flow/next", "score", None),          # the loop back
    ("open-account", "flow/next", "disburse", None),
    ("disburse", "flow/next", "notify", None),
    ("approve", "flow/human-task", "approve-task", None),
    ("collect-documents", "flow/human-task", "documents-task", None),
    ("manual-credit-check", "flow/human-task", "manual-check-task", None),
    ("manual-check-task", "flow/decidable-by", "credit-officer", None),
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
    ("open-account", "flow/undo", "close-account", None),           # the compensation …
    ("open-account", "flow/undo-with", "closure-mapping", None),     # … its request from the opening's reply
    ("credit-check", "flow/operation", "check-credit", None),
    ("credit-check", "flow/uses", "credit-bureau", None),
    ("credit-check", "flow/uses", "check-mapping", None),
    ("fraud-check", "flow/operation", "screen-fraud", None),
    ("fraud-check", "flow/uses", "fraud-service", None),
    ("fraud-check", "flow/uses", "fraud-mapping", None),
    ("screen-fraud", "flow/reply-with", "fraud-reply-mapping", None),
    ("disburse", "flow/operation", "pay-out", None),
    ("disburse", "flow/uses", "core-banking", None),
    ("disburse", "flow/uses", "disbursement-mapping", None),
    ("notify", "flow/uses", "mail", None),
    ("borrower-watch", "flow/starts-with", "watch", None),
    ("watch", "flow/next", "assess", None),
    ("assess", "flow/next", "farewell", {"flow/outcomes": ["closed"], "flow/order": 1}),
    ("assess", "flow/next", "watch", {"flow/outcomes": ["on"], "flow/order": 2}),    # the loop: back to watching
    ("assess", "flow/table", "watch-rules", None),
    ("watch-closed", "flow/row-of", "watch-rules", None),
    ("watch-on", "flow/row-of", "watch-rules", None),
    ("watch", "flow/uses", "conversation", None),
    ("farewell", "flow/uses", "mail", None),
    ("borrower-watch", "flow/decidable-by", "credit-officer", None),
    ("borrower-watch", "core/owned-by", "credit-officer", None),
    # r5 (pack 1.4.0)
    ("loan-approval", "flow/calendar", "bank-calendar", None),
    ("notify", "flow/sends", "loan-decision-mail", None),
    ("notify", "flow/uses", "notify-mapping", None),
    ("farewell", "flow/sends", "borrower-closed-mail", None),
    ("loan-approval", "flow/keeps-documents-in", "documents", None),
    # r6 (pack 1.5.0)
    ("pre-assess", "flow/ai-task", "pre-assess-task", None),
    ("pre-assess", "flow/uses", "ai-gateway", None),
    ("pre-assess", "flow/uses", "assess-mapping", None),
    ("approve", "flow/advised-by", "pre-assess", None),
    ("fraud-referral", "flow/may-start", "fraud-review", None),
    ("fraud-referral", "flow/uses", "referral-mapping", None),
    ("fraud-review", "flow/starts-with", "triage", None),
    ("triage", "flow/step-of", "fraud-review", None),
    ("triage", "flow/table", "fraud-rules", None),
    ("fraud-rules-clear", "flow/row-of", "fraud-rules", None),
    ("fraud-rules-unsure", "flow/row-of", "fraud-rules", None),
    ("triage", "flow/escalates-to", "triage-small", {"flow/order": 1}),
    ("triage", "flow/escalates-to", "triage-large", {"flow/order": 2}),
    ("triage", "flow/human-task", "fraud-verdict-task", None),
    ("triage", "flow/uses", "ai-gateway", None),
    ("triage", "flow/uses", "triage-mapping", None),
    ("fraud-verdict-task", "flow/decidable-by", "fraud-analyst", None),
    ("fraud-review", "flow/decidable-by", "fraud-analyst", None),
    ("fraud-review", "core/owned-by", "fraud-analyst", None),
] + EVAL_LINKS + [(t, "flow/tests", "loan-approval", None) for t, *_ in TESTS])


def model(loc):
    events, ev = log("lnm", T0)
    # the include intents: Core's and Flow's declarations arrive as `core/…`, `flow/…`
    # published at seed (demos.clj :shipped-version): a release of the definitions is made on a published ontology
    ev([":graph-set", {":ontology": "ontology", ":shipped-version": "1.5.0"}], [":graph-set", {":includes": [CORE, FLOW]}])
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
    # 1.1.0; one that seeded r1 on an older ontology re-seeds the graph and makes the next release on 1.1.0
    # (the old ones stay). "r2": fork/join and saga (Flow slice 5); "r3": the HTTP channel (slice 6);
    # "r4": «Borrower watch», an entity workflow (slice 6b); "r5": working time, templates, documents (slice 7);
    # "r6": the AI pre-assessment, the fraud review child process and its ladder, eval sets (slice 8)
    ev([":graph-set", {":ontology": MODEL_ID}], [":graph-set", {":shipped-version": "r6"}])
    for nid, kind, title, definition, props in NODES + EVAL_NODES + [(t, "flow/TestCase", ti, d, p) for t, ti, d, p in TESTS]:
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
    n_filters = write_filters("lending-model", FILTERS, "build_lending.py")
    write_tiles("lending-model", TILES, "build_lending.py")
    print(f"lending-model.{{ru,de,en}}.edn: {n_model} events, {len(TYPES)} types, {n_filters} shipped filters; "
          f"lending.{{ru,de,en}}.edn: {n_data} events, {len(NODES) + len(TESTS)} nodes, {len(LINKS)} links")
