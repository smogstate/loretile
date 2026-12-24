#!/usr/bin/env python3
"""Builds kg/demo/pack-fibo-credit.{ru,de,en}.edn — «FIBO: credit risk», an
OPT-IN shipped pack (urn:loretile:pack:fibo-credit), built and versioned like
«Core» (build_pack_core.py) but seeded only where an installation lists it
in [:app :packs] (loretile.server.demos/optional-packs). An ontology
INCLUDES it at a pinned version — «Start from FIBO (finance)» in the «new
graph» form and the interview — and extends what it lacks.

A curated CREDIT-RISK slice of FIBO, the Financial Industry Business
Ontology of the EDM Council (https://github.com/edmcouncil/fibo, release
master_2026Q3, MIT licence — kg/standards/fibo/LICENSE, the notice in every
generated file's header and in the pack's graph properties): parties and the
roles they play (borrower, lender, guarantor), legal entities and corporate
ownership and control, credit agreements (loans, credit facilities),
collateral and guaranties, currencies, credit ratings and credit events.
FIBO's OWN names (prefix «fibo/» in an includer), each declaration's FIBO
IRI kept as its property `iri` — checked here against FIBO's published
RDF/XML sources of that release (kg/standards/fibo/<module>/…, only the
files this pack names): a name that is not declared or used there fails the
build. A few IRIs are OMG Commons' (https://www.omg.org/spec/Commons/),
which FIBO imports for Party, PartyRole, LegalEntity, LegalPerson,
isPlayedBy, hasDate and appliesTo. Definitions are FIBO's condensed, in
ru/de/en (FIBO ships English only).

Where Loretile's rules differ from OWL, the slice says so: FIBO's abstract
classes are INTERFACES (no type extends a type — design.cljc), a role is a
type implementing PartyRole and `isPlayedBy` a party; FIBO's amounts and
dates (MonetaryAmount, ExplicitDate) are FIELDS named by FIBO's property
(`hasPrincipalAmount`, `hasMaturityDate`), a currency a node linked by
`hasCurrency`; a credit rating's score a text field; corporate ownership a
link `isOwnedBy` carrying `hasOwnershipPercentage`.

Regenerate: python3 kg/demo/build_pack_fibo.py (a changed pack takes a new
VERSION, or the old snapshot stays)."""
import os
import xml.etree.ElementTree as ET

from build_platform import L, LOCS, edn, localize, log, tr

T0 = 1757250000000
VERSION = "1.0.0"
FIBO_RELEASE = "master_2026Q3"
SOURCE_URL = "https://github.com/edmcouncil/fibo/tree/" + FIBO_RELEASE
LICENSE_URL = "https://github.com/edmcouncil/fibo/blob/master/LICENSE"
NOTICE = "Based on FIBO © Enterprise Data Management Council, MIT License"
HERE = os.path.dirname(os.path.abspath(__file__))
SOURCES = os.path.join(HERE, "..", "standards", "fibo")

FIBO = "https://spec.edmcouncil.org/fibo/ontology/"
CMNS = "https://www.omg.org/spec/Commons/"
NS = {"pty": CMNS + "PartiesAndSituations/", "org": CMNS + "Organizations/", "rl": CMNS + "RolesAndCompositions/",
      "cxt": CMNS + "ContextualDesignators/",
      "ppl": FIBO + "FND/AgentsAndPeople/People/", "agr": FIBO + "FND/Agreements/Agreements/",
      "ctr": FIBO + "FND/Agreements/Contracts/", "cur": FIBO + "FND/Accounting/CurrencyAmount/",
      "own": FIBO + "FND/OwnershipAndControl/Ownership/", "rel": FIBO + "FND/Relations/Relations/",
      "rt": FIBO + "FND/Arrangements/Ratings/", "dbt": FIBO + "FBC/DebtAndEquities/Debt/",
      "gty": FIBO + "FBC/DebtAndEquities/Guaranty/", "cre": FIBO + "FBC/DebtAndEquities/CreditEvents/",
      "crt": FIBO + "FBC/DebtAndEquities/CreditRatings/", "ln": FIBO + "LOAN/LoansGeneral/Loans/",
      "lei": FIBO + "BE/LegalEntities/LEIEntities/", "cb": FIBO + "BE/LegalEntities/CorporateBodies/",
      "cctl": FIBO + "BE/OwnershipAndControl/CorporateControl/", "opty": FIBO + "BE/OwnershipAndControl/OwnershipParties/"}


def iri(q):
    p, n = q.split(":")
    return NS[p] + n


def field(loc, words, **decl):
    return {**decl, "description": tr(words, str(decl))[loc]}


# (id, kind, FIBO name, title, definition, properties(loc)); kind None = a type
DECLS = [
    ("LegalEntityIdentifier", ":value-type", "lei:LegalEntityIdentifier", L("LEI", "LEI", "LEI"),
     L("Код юрлица по ISO 17442: 20 знаков, последние два — контрольные цифры.",
       "A legal entity identifier per ISO 17442: 20 characters, the last two check digits.",
       "Eine Rechtsträgerkennung nach ISO 17442: 20 Zeichen, die letzten zwei Prüfziffern."),
     lambda loc: {"base": "text", "pattern": "^[A-Z0-9]{18}[0-9]{2}$", "example": "5493001KJTIIGC8Y1R12"}),
    # parties and roles
    ("Party", ":interface", "pty:Party", L("Сторона", "Party", "Partei"),
     L("Человек или организация, которые могут участвовать в договорах и ситуациях.",
       "A person or organization that can take part in agreements and situations.",
       "Eine Person oder Organisation, die an Vereinbarungen und Situationen teilnehmen kann."), None),
    ("LegalPerson", ":interface", "org:LegalPerson", L("Лицо с правоспособностью", "Legal person", "Rechtsperson"),
     L("Сторона, которую закон признаёт способной иметь права и обязанности, заключать договоры, судиться.",
       "A party the law recognises as able to hold rights and duties, enter contracts and sue or be sued.",
       "Eine Partei, die das Recht als Träger von Rechten und Pflichten anerkennt, vertragsfähig und klagefähig."), None),
    ("PartyRole", ":interface", "pty:PartyRole", L("Роль стороны", "Party role", "Parteirolle"),
     L("Роль, которую сторона играет в каком-то контексте (заёмщик по кредиту, гарант по гарантии).",
       "A role a party plays in some context (the borrower of a loan, the guarantor of a guaranty).",
       "Eine Rolle, die eine Partei in einem Zusammenhang spielt (Kreditnehmer eines Kredits, Garant einer Garantie)."), None),
    ("ContractParty", ":interface", "ctr:ContractParty", L("Сторона договора", "Contract party", "Vertragspartei"),
     L("Роль стороны, вступившей в обязывающий договор и принявшей его обязательства.",
       "The role of a party that has entered a binding agreement and accepted its obligations.",
       "Die Rolle einer Partei, die einen bindenden Vertrag eingegangen ist und seine Pflichten übernommen hat."), None),
    ("Debtor", ":interface", "dbt:Debtor", L("Должник", "Debtor", "Schuldner"),
     L("Роль стороны, которая должна другой стороне долг или иное обязательство.",
       "The role of a party that owes a debt or other obligation to another party.",
       "Die Rolle einer Partei, die einer anderen eine Schuld oder andere Verpflichtung schuldet."), None),
    ("Creditor", ":interface", "dbt:Creditor", L("Кредитор", "Creditor", "Gläubiger"),
     L("Роль стороны, которой причитается обязательство: деньги, товар или исполнение.",
       "The role of a party to whom an obligation is owed: money, goods or performance.",
       "Die Rolle einer Partei, der eine Verpflichtung geschuldet wird: Geld, Ware oder Leistung."), None),
    ("Person", None, "ppl:Person", L("Человек", "Person", "Person"),
     L("Отдельный человек — физическое лицо.", "An individual human being.", "Ein einzelner Mensch — eine natürliche Person."), None),
    ("LegalEntity", None, "org:LegalEntity", L("Юридическое лицо", "Legal entity", "Rechtsträger"),
     L("Юрлицо, отдельное от своих владельцев: компания, банк, фонд, партнёрство, госорган.",
       "A legal person distinct from its owners: a company, bank, fund, partnership, public body.",
       "Eine von ihren Eigentümern getrennte Rechtsperson: Unternehmen, Bank, Fonds, Partnerschaft, Behörde."),
     lambda loc: {"fields": {
         "isIdentifiedBy": field(loc, L("Код LEI юрлица", "The entity's LEI", "Die LEI des Rechtsträgers"), value="LegalEntityIdentifier"),
         "hasDateOfIncorporation": field(loc, L("Дата регистрации (создания) юрлица", "The date the entity was incorporated",
                                                "Das Gründungsdatum des Rechtsträgers"), value="date-time")}}),
    ("Borrower", None, "dbt:Borrower", L("Заёмщик", "Borrower", "Kreditnehmer"),
     L("Сторона кредитного договора, обязанная вернуть взятое (основной долг) с процентами.",
       "The party to a credit agreement obliged to repay the amount borrowed (principal), with interest.",
       "Die Partei eines Kreditvertrags, die den geliehenen Betrag (Kapital) samt Zinsen zurückzahlen muss."), None),
    ("Lender", None, "dbt:Lender", L("Кредитор по займу", "Lender", "Kreditgeber"),
     L("Сторона, которая даёт заёмщику деньги или кредит и ждёт их возврата, обычно с процентами.",
       "The party that extends money or credit to a borrower expecting to be repaid, usually with interest.",
       "Die Partei, die einem Kreditnehmer Geld oder Kredit gewährt und Rückzahlung erwartet, meist mit Zinsen."), None),
    ("Guarantor", None, "gty:Guarantor", L("Гарант", "Guarantor", "Garant"),
     L("Сторона, которая ручается за чужое обязательство и исполнит его, если должник не исполнит.",
       "The party that guarantees another's obligation and answers for it if the obligor fails.",
       "Die Partei, die für die Verpflichtung eines anderen einsteht, wenn der Schuldner ausfällt."), None),
    ("CreditRatingAgency", None, "crt:CreditRatingAgency", L("Рейтинговое агентство", "Credit rating agency", "Ratingagentur"),
     L("Агентство, которое оценивает кредитоспособность заёмщиков и долговых инструментов.",
       "An agency that assesses the creditworthiness of borrowers and debt instruments.",
       "Eine Agentur, die die Kreditwürdigkeit von Kreditnehmern und Schuldtiteln bewertet."), None),
    # agreements
    ("Agreement", ":interface", "agr:Agreement", L("Соглашение", "Agreement", "Vereinbarung"),
     L("Договорённость двух или более сторон: предложение и его принятие.",
       "A negotiated understanding between two or more parties: an offer and its acceptance.",
       "Eine ausgehandelte Übereinkunft zwischen zwei oder mehr Parteien: Angebot und Annahme."), None),
    ("Contract", ":interface", "ctr:Contract", L("Договор", "Contract", "Vertrag"),
     L("Соглашение, которое стороны обязуются исполнять и которое защищает закон.",
       "An agreement the parties are bound to perform and the law enforces.",
       "Eine Vereinbarung, an die die Parteien gebunden sind und die das Recht durchsetzt."),
     lambda loc: {"fields": {
         "hasEffectiveDate": field(loc, L("С какой даты договор действует", "The date the contract comes into force",
                                          "Das Datum, ab dem der Vertrag gilt"), value="date-time")}}),
    ("CreditAgreement", ":interface", "dbt:CreditAgreement", L("Кредитный договор", "Credit agreement", "Kreditvertrag"),
     L("Договор, по которому должник получает что-то ценное и обязуется вернуть это позже, обычно с процентами.",
       "A contract in which a debtor receives something of value and agrees to repay it later, usually with interest.",
       "Ein Vertrag, durch den ein Schuldner etwas Wertvolles erhält und es später zurückzuzahlen verspricht, meist mit Zinsen."),
     lambda loc: {"fields": {
         "hasDebtAmount": field(loc, L("Сумма долга в валюте договора", "The amount of the debt, in the agreement's currency",
                                       "Der Schuldbetrag in der Vertragswährung"), value="number", min=0),
         "hasInterestRate": field(loc, L("Процентная ставка, % годовых", "The interest rate, % a year",
                                         "Der Zinssatz in % pro Jahr"), value="number", min=0),
         "hasMaturityDate": field(loc, L("Дата погашения основного долга", "The date the principal is due",
                                         "Das Datum, an dem das Kapital fällig wird"), value="date-time")}}),
    ("Loan", None, "ln:Loan", L("Кредит", "Loan", "Darlehen"),
     L("Долговой инструмент: одна сторона даёт другой деньги, которые возвращаются частями или в срок.",
       "A debt instrument in which one party lends money to another, repaid periodically or at maturity.",
       "Ein Schuldinstrument, bei dem eine Partei einer anderen Geld leiht, in Raten oder bei Fälligkeit zurückgezahlt."),
     lambda loc: {"fields": {
         "hasPrincipalAmount": field(loc, L("Номинальная сумма кредита", "The nominal amount of the loan",
                                            "Der Nominalbetrag des Darlehens"), value="number", min=0)}}),
    ("CreditFacility", None, "dbt:CreditFacility", L("Кредитная линия", "Credit facility", "Kreditlinie"),
     L("Кредитный договор, по которому заёмщик может брать деньги частями в течение долгого срока, до лимита.",
       "A credit agreement under which the borrower may draw money over an extended period, up to a limit.",
       "Ein Kreditvertrag, unter dem der Kreditnehmer über längere Zeit bis zu einem Limit Geld abrufen kann."),
     lambda loc: {"fields": {
         "hasCreditLimit": field(loc, L("Сколько можно взять самое большее", "The most that may be borrowed",
                                        "Der Höchstbetrag, der geliehen werden darf"), value="number", min=0),
         "hasAmountOfCreditExtended": field(loc, L("Сколько уже выдано", "How much has been drawn so far",
                                                   "Wie viel bisher abgerufen wurde"), value="number", min=0)}}),
    ("Collateral", None, "dbt:Collateral", L("Залог", "Collateral", "Sicherheit"),
     L("Имущество, переданное в обеспечение обязательства; кредитор может взять его, если долг не вернут.",
       "Something pledged as security for an obligation, which the creditor may take if it is not met.",
       "Etwas, das als Sicherheit für eine Verpflichtung gestellt wird und das der Gläubiger bei Ausfall nehmen darf."),
     lambda loc: {"fields": {
         "collateralValue": field(loc, L("Оценённая стоимость залога (у FIBO — CollateralValueAsOfDate)",
                                         "The appraised value of the collateral (FIBO's CollateralValueAsOfDate)",
                                         "Der geschätzte Wert der Sicherheit (bei FIBO CollateralValueAsOfDate)"), value="number", min=0)}}),
    ("Commitment", ":interface", "agr:Commitment", L("Обязательство", "Commitment", "Zusage"),
     L("Обещание стороны что-то сделать или не делать.", "A promise by some party to act or refrain from acting.",
       "Ein Versprechen einer Partei, etwas zu tun oder zu unterlassen."), None),
    ("Guaranty", None, "gty:Guaranty", L("Гарантия", "Guaranty", "Garantie"),
     L("Обязательство гаранта исполнить чужой долг, если основной должник не исполнит.",
       "A commitment that something is assured if the party with primary liability fails to perform.",
       "Eine Zusage, dass etwas gesichert ist, falls die primär haftende Partei nicht leistet."),
     lambda loc: {"fields": {
         "hasGuaranteedAmount": field(loc, L("Гарантированная сумма", "The amount guaranteed", "Der garantierte Betrag"),
                                      value="number", min=0)}}),
    ("Currency", None, "cur:Currency", L("Валюта", "Currency", "Währung"),
     L("Денежная единица, в которой выражены суммы (EUR, USD) — узел на валюту.",
       "The medium of exchange amounts are given in (EUR, USD) — a node per currency.",
       "Das Zahlungsmittel, in dem Beträge angegeben sind (EUR, USD) — ein Knoten je Währung."),
     lambda loc: {"fields": {
         "hasNumericCode": field(loc, L("Цифровой код ISO 4217", "The ISO 4217 numeric code", "Der numerische ISO-4217-Code"),
                                 value="text", pattern="^[0-9]{3}$", example="978")}}),
    ("CreditRating", None, "crt:CreditRating", L("Кредитный рейтинг", "Credit rating", "Kreditrating"),
     L("Оценка кредитоспособности заёмщика или конкретного долга на дату.",
       "An assessment of the creditworthiness of a borrower or of a particular debt, as of a date.",
       "Eine Bewertung der Kreditwürdigkeit eines Kreditnehmers oder einer bestimmten Schuld zu einem Stichtag."),
     lambda loc: {"fields": {
         "hasRatingScore": field(loc, L("Оценка по шкале агентства (BBB+, Baa1)", "The score on the agency's scale (BBB+, Baa1)",
                                        "Die Note auf der Skala der Agentur (BBB+, Baa1)"), value="text", max=20, required=True),
         "hasAsOfDate": field(loc, L("На какую дату", "As of which date", "Zu welchem Datum"), value="date-time")}}),
    ("CreditEvent", ":interface", "cre:CreditEvent", L("Кредитное событие", "Credit event", "Kreditereignis"),
     L("Событие, резко меняющее кредитное положение (банкротство, нарушение условий), — сомнение, что долг вернут.",
       "An event that suddenly changes credit standing (bankruptcy, a broken covenant) and puts repayment in doubt.",
       "Ein Ereignis, das die Bonität plötzlich ändert (Insolvenz, verletzte Auflagen) und die Rückzahlung fraglich macht."),
     lambda loc: {"fields": {
         "hasDate": field(loc, L("Когда случилось", "When it happened", "Wann es geschah"), value="date-time")}}),
    ("DefaultEvent", None, "cre:DefaultEvent", L("Дефолт", "Default event", "Ausfallereignis"),
     L("Кредитное событие: обязательство по договору не исполнено, например платёж не внесён в срок.",
       "A credit event in which a contractual obligation is not met, such as a payment not made when due.",
       "Ein Kreditereignis, bei dem eine Vertragspflicht nicht erfüllt wird, etwa eine Zahlung nicht fristgerecht."), None),
    ("MaturityExtension", None, "cre:MaturityExtension", L("Продление срока", "Maturity extension", "Laufzeitverlängerung"),
     L("Кредитное событие: платежи перенесены за исходную дату погашения.",
       "A credit event in which payments are extended beyond the original maturity date.",
       "Ein Kreditereignis, bei dem Zahlungen über das ursprüngliche Fälligkeitsdatum hinaus verschoben werden."), None),
]

# (from, relation, to, FIBO name or None, label, inverse, description, flags, properties)
IS = [("LegalPerson", "extends", "Party"), ("ContractParty", "extends", "PartyRole"), ("Debtor", "extends", "PartyRole"),
      ("Creditor", "extends", "PartyRole"), ("Contract", "extends", "Agreement"), ("CreditAgreement", "extends", "Contract"),
      ("Person", "implements", "Party"), ("LegalEntity", "implements", "LegalPerson"),
      ("Borrower", "implements", "ContractParty"), ("Borrower", "implements", "Debtor"),
      ("Lender", "implements", "ContractParty"), ("Lender", "implements", "Creditor"),
      ("Guarantor", "implements", "ContractParty"), ("CreditRatingAgency", "implements", "PartyRole"),
      ("Loan", "implements", "CreditAgreement"), ("CreditFacility", "implements", "CreditAgreement"),
      ("Guaranty", "implements", "Commitment"),
      ("DefaultEvent", "implements", "CreditEvent"), ("MaturityExtension", "implements", "CreditEvent")]

MAX1 = {"max": 1}
RELATIONS = [
    ("PartyRole", "isPlayedBy", "Party", "rl:isPlayedBy", L("исполняется", "is played by", "wird gespielt von"),
     L("играет роль", "plays", "spielt"),
     L("A → B: роль A играет сторона B (заёмщика — эта компания).", "A → B: role A is played by party B (the borrower is this company).",
       "A → B: Rolle A spielt Partei B (der Kreditnehmer ist dieses Unternehmen)."), {}, MAX1),
    ("CreditAgreement", "hasBorrower", "Borrower", "dbt:hasBorrower", L("заёмщик", "has borrower", "hat Kreditnehmer"),
     L("заёмщик по", "is borrower in", "ist Kreditnehmer in"),
     L("A → B: по договору A должен заёмщик B.", "A → B: borrower B owes under agreement A.", "A → B: Kreditnehmer B schuldet aus Vertrag A."), {}, None),
    ("CreditAgreement", "hasLender", "Lender", "dbt:hasLender", L("кредитор", "has lender", "hat Kreditgeber"),
     L("кредитор по", "is lender in", "ist Kreditgeber in"),
     L("A → B: деньги по договору A дал кредитор B.", "A → B: lender B extended the credit of agreement A.",
       "A → B: Kreditgeber B hat den Kredit aus Vertrag A gewährt."), {}, None),
    ("CreditAgreement", "hasGuarantor", "Guarantor", "gty:hasGuarantor", L("гарант", "has guarantor", "hat Garant"),
     L("гарант по", "is guarantor in", "ist Garant in"),
     L("A → B: за договор A ручается гарант B.", "A → B: guarantor B answers for agreement A.", "A → B: Garant B steht für Vertrag A ein."), {}, None),
    ("CreditAgreement", "isCollateralizedBy", "Collateral", "dbt:isCollateralizedBy", L("обеспечен", "is collateralized by", "ist besichert durch"),
     L("обеспечивает", "secures", "besichert"),
     L("A → B: договор A обеспечен залогом B.", "A → B: agreement A is secured by collateral B.", "A → B: Vertrag A ist durch Sicherheit B besichert."), {}, None),
    ("Guaranty", "isGuaranteedBy", "Guarantor", "gty:isGuaranteedBy", L("гарант", "is guaranteed by", "wird garantiert von"),
     L("даёт гарантию", "gives", "gibt"),
     L("A → B: гарантию A даёт гарант B.", "A → B: guaranty A is given by guarantor B.", "A → B: Garantie A gibt Garant B."), {}, MAX1),
    ("Guaranty", "guarantees", "CreditAgreement", "opty:guarantees", L("гарантирует", "guarantees", "garantiert"),
     L("гарантирован", "is guaranteed by", "wird garantiert durch"),
     L("A → B: гарантия A обеспечивает договор B.", "A → B: guaranty A assures agreement B.", "A → B: Garantie A sichert Vertrag B."), {}, None),
    *[(f, "hasCurrency", "Currency", "cur:hasCurrency", L("в валюте", "has currency", "hat Währung"),
       L("валюта для", "is the currency of", "ist Währung von"),
       L("A → B: суммы A — в валюте B.", "A → B: the amounts of A are in currency B.", "A → B: Die Beträge von A sind in Währung B."), {}, MAX1)
      for f in ("CreditAgreement", "Collateral", "Guaranty")],
    *[(f, "hasRating", "CreditRating", "rt:hasRating", L("рейтинг", "has rating", "hat Rating"),
       L("рейтинг для", "is the rating of", "ist Rating von"),
       L("A → B: у A кредитный рейтинг B.", "A → B: A is rated B.", "A → B: A hat das Kreditrating B."), {}, None)
      for f in ("Party", "CreditAgreement")],
    ("CreditRating", "isIssuedBy", "CreditRatingAgency", "rel:isIssuedBy", L("выставлен", "is issued by", "wird vergeben von"),
     L("выставляет", "issues", "vergibt"),
     L("A → B: рейтинг A выставило агентство B.", "A → B: rating A was issued by agency B.", "A → B: Rating A vergab Agentur B."), {}, MAX1),
    ("CreditEvent", "appliesTo", "CreditAgreement", "cxt:appliesTo", L("касается", "applies to", "betrifft"),
     L("событие по", "has credit event", "hat Kreditereignis"),
     L("A → B: кредитное событие A случилось по договору B.", "A → B: credit event A happened under agreement B.",
       "A → B: Kreditereignis A trat unter Vertrag B ein."), {}, None),
    ("LegalEntity", "isOwnedBy", "Party", "own:isOwnedBy", L("принадлежит", "is owned by", "gehört"),
     L("владеет", "owns", "besitzt"),
     L("A → B: сторона B владеет долей в юрлице A.", "A → B: party B owns a stake in legal entity A.",
       "A → B: Partei B hält einen Anteil am Rechtsträger A."), {},
     lambda loc: {"fields": {"hasOwnershipPercentage": field(
         loc, L("Доля владения, %", "The stake owned, %", "Der gehaltene Anteil in %"), value="number", min=0, max=100)}}),
    ("LegalEntity", "isControlledBy", "Party", "rel:isControlledBy", L("под контролем", "is controlled by", "wird beherrscht von"),
     L("контролирует", "controls", "beherrscht"),
     L("A → B: сторона B определяет решения юрлица A (голосами, договором, советом).",
       "A → B: party B directs the decisions of legal entity A (by votes, contract or board).",
       "A → B: Partei B bestimmt die Entscheidungen des Rechtsträgers A (durch Stimmen, Vertrag oder Aufsichtsrat)."), {}, None),
    ("LegalEntity", "hasSubsidiary", "LegalEntity", "cctl:hasSubsidiary", L("дочерняя", "has subsidiary", "hat Tochter"),
     L("дочерняя компания", "is subsidiary of", "ist Tochter von"),
     L("A → B: юрлицу A принадлежит не меньше половины юрлица B.", "A → B: legal entity A owns at least half of legal entity B.",
       "A → B: Rechtsträger A gehört mindestens die Hälfte von Rechtsträger B."), {":acyclic?": True}, None),
    ("LegalEntity", "hasGlobalUltimateParent", "LegalEntity", "cctl:hasGlobalUltimateParent",
     L("головная компания", "has global ultimate parent", "hat oberste Muttergesellschaft"),
     L("головная компания для", "is global ultimate parent of", "ist oberste Muttergesellschaft von"),
     L("A → B: B — вершина группы, в которую входит A.", "A → B: B is the top of the group A belongs to.",
       "A → B: B ist die Spitze der Gruppe, zu der A gehört."), {}, MAX1),
]


def source_iris():
    """Every IRI FIBO's sources of this release declare or use (rdf:about, rdf:resource)."""
    R = "{http://www.w3.org/1999/02/22-rdf-syntax-ns#}"
    seen = set()
    for d, _, fs in os.walk(SOURCES):
        for f in fs:
            if f.endswith(".rdf"):
                for el in ET.parse(os.path.join(d, f)).iter():
                    for a in (R + "about", R + "resource"):
                        if el.get(a):
                            seen.add(el.get(a))
    return seen


def check_iris():
    seen = source_iris()
    names = [d[2] for d in DECLS] + [r[3] for r in RELATIONS if r[3]]
    missing = sorted({q for q in names if iri(q) not in seen})
    assert not missing, f"not in FIBO {FIBO_RELEASE}'s sources (kg/standards/fibo): {missing}"
    return len(set(names))


def pack(loc):
    events, ev = log("pkf", T0)
    ev([":graph-set", {":ontology": "ontology", ":title": tr(L("FIBO: кредитный риск", "FIBO: credit risk", "FIBO: Kreditrisiko"), "title")[loc],
                       ":prefix": "fibo", ":pack-version": VERSION, ":source": SOURCE_URL, ":license": LICENSE_URL,
                       ":attribution": NOTICE}])
    for did, kind, q, title, definition, props in DECLS:
        n = {":status": ":accepted", ":title": tr(title, did)[loc], ":definition": tr(definition, did)[loc]}
        if kind:
            n = {":kind": kind, **n}
        # a value type takes only its own keys: its IRI goes nowhere but the builder's check
        n[":properties"] = {**(props(loc) if props else {}), **({} if kind == ":value-type" else {"iri": iri(q)})}
        ev([":node-set", did, n])
    for f, rel, to in IS:
        ev([":edge-set", f, ":" + rel, to, {":status": ":accepted"}])
    for f, rel, to, q, label, inverse, desc, flags, props in RELATIONS:
        e = {":status": ":accepted", **flags, ":label": tr(label, rel)[loc], ":inverse": tr(inverse, rel)[loc],
             ":description": tr(desc, rel)[loc]}
        p = props(loc) if callable(props) else (props or {})
        e[":properties"] = {**p, **({"iri": iri(q)} if q else {})}
        ev([":edge-set", f, ":" + rel, to, e])
    return events


HEADER = f""";; Shipped pack «FIBO: credit risk» {VERSION} (urn:loretile:pack:fibo-credit), opt-in ([:app :packs]). GENERATED by build_pack_fibo.py.
;; A curated slice of FIBO, the Financial Industry Business Ontology, release {FIBO_RELEASE}: {SOURCE_URL}
;; {NOTICE}. "FIBO" is a trademark of EDM Council, Inc.; this pack is based on FIBO, not endorsed by EDM Council.
"""


def licence_lines():
    with open(os.path.join(SOURCES, "LICENSE"), encoding="utf-8") as f:
        return "".join(";; " + line if line.strip() else ";;\n" for line in f)


if __name__ == "__main__":
    n_iris = check_iris()
    out = localize({loc: pack(loc) for loc in LOCS})
    for loc in LOCS:
        evs = out[loc]
        with open(os.path.join(HERE, f"pack-fibo-credit.{loc}.edn"), "w", encoding="utf-8") as f:
            f.write(HEADER + licence_lines())
            for e in evs:
                f.write(edn(e) + "\n")
    print(f"pack-fibo-credit.{{ru,de,en}}.edn: {len(evs)} events, {len(DECLS)} declarations, {len(RELATIONS)} relation edges, "
          f"{n_iris} FIBO/Commons IRIs checked against {FIBO_RELEASE}, version {VERSION}")
