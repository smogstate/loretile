#!/usr/bin/env python3
"""Builds kg/demo/platform-model.{ru,de,en}.edn and platform.{ru,de,en}.edn —
the ONTOLOGY + DATA demo: «Platform model», a typed ontology graph that
INCLUDES the shipped pack «Core» 1.0.0 (build_pack_core.py: its interfaces
and value types read as `core/Owned`, `core/semver` …) — an own interface
extending an included one, a type implementing one, a type narrowing a field,
a relation ending at an interface (`core/owned-by`, Core's), an own link rule
on it; a COMPOSITION — a Service owns its Endpoints (`owns`: an endpoint is
made with its service, in its form, and belongs to it); a WIZARD — a new
Service is walked in pages, one shown only when it applies; a value type, enums with labels, an identity — and «Platform —
production», a data graph of 31 nodes on it (teams, services, stores, queues,
releases). Not learning: nothing here is a topic.

The model's first op carries the include INTENT, [:graph-set {:includes
["urn:loretile:pack:core:1.1.0"]}]: the server expands it at seed into the
real include from the pack's published version (loretile.server.demos
`expand-intents`) — never a hash here.

The data log's first op names its ontology graph — [:graph-set {:ontology
<the model's demo id>}] — and the server completes it with the copy of the
model as it seeded it (loretile.server.demos): the copy is the fold's to
compute (fold/ontology-copy-op), never written by hand here.

Same conventions as the other builders: every translatable string next to its
Russian original, the same ids in every locale. Regenerate:
python3 kg/demo/build_platform.py"""
import json
import os

T0 = 1757200000000
LOCS = ("ru", "en", "de")
MODEL_ID = "urn:loretile:demo:platform-model"   # schema/demo-id "platform-model"
CORE = "urn:loretile:pack:core:1.1.0"            # the pack it includes (build_pack_core.py), prefix «core»


def tr(d, what):
    for l in LOCS:
        assert l in d and d[l], f"missing {l} translation: {what}"
    return d


def edn(v):
    """Keys and values that start with «:» are keywords; every other key is a
    string — free properties and field declarations are named by strings."""
    if isinstance(v, dict):
        return "{" + " ".join(f"{k if k.startswith(':') else json.dumps(k, ensure_ascii=False)} {edn(x)}"
                              for k, x in v.items()) + "}"
    if isinstance(v, list):
        return "[" + " ".join(edn(x) for x in v) + "]"
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, (int, float)):
        return str(v)
    if isinstance(v, str):
        return v if v.startswith(":") else json.dumps(v, ensure_ascii=False)
    raise TypeError(v)


def L(ru, en, de):
    return {"ru": ru, "en": en, "de": de}


# --- shipped text in every language (profile/shown, 2026-12-23) ----------------
TEXTS = ("title", "definition", "description", "label", "inverse")


def localize(out):
    """{loc: events} → the same logs, each node, edge and graph title also
    carrying its words in the other languages: `:i18n` {"ru" {:title …} …} on
    the op (the app shows the reader's — profile/shown), a field declaration's
    `description` and a wizard page's `label` as {lc text} — wherever the
    locales' logs say it differently. The logs must be the same events and ops
    in every locale (the builders' rule). Returns `out`."""
    base = out[LOCS[0]]
    for i in range(len(base)):
        evs = {l: out[l][i] for l in LOCS}
        ops_k = ":ops" if ":ops" in base[i] else "ops"
        for j in range(len(base[i][ops_k])):
            ops = {l: evs[l][ops_k][j] for l in LOCS}
            kind = ops[LOCS[0]][0].lstrip(":")
            at = {"node-set": 2, "edge-set": 4, "graph-set": 1}.get(kind)
            if at is None or not all(len(o) > at and isinstance(o[at], dict) for o in ops.values()):
                continue
            _localize_map({l: ops[l][at] for l in LOCS}, kind)
    return out


def _localize_map(ms, kind):
    m0 = ms[LOCS[0]]
    if kind == "node-set" and (":is" in m0 or "is" in m0):
        return   # a source, an object, an item: no shipped declaration or topic
    colon = any(k.startswith(":") for k in m0)
    key = (lambda k: ":" + k) if colon else (lambda k: k)
    texts = TEXTS if kind != "graph-set" else ("title",)
    tr_ = {}
    for t in texts:
        vs = {l: ms[l].get(key(t)) for l in LOCS}
        if all(isinstance(v, str) and v for v in vs.values()) and len(set(vs.values())) > 1:
            tr_[t] = vs
    if tr_:
        i18n = {l: {key(t): tr_[t][l] for t in tr_} for l in LOCS}
        for l in LOCS:
            ms[l][key("i18n")] = i18n
    props = {l: ms[l].get(key("properties")) for l in LOCS}
    if all(isinstance(p, dict) for p in props.values()):
        _localize_fields({l: props[l].get("fields") for l in LOCS})
        pages = {l: props[l].get("wizard") for l in LOCS}
        if all(isinstance(p, list) and len(p) == len(pages[LOCS[0]]) for p in pages.values()):
            for k in range(len(pages[LOCS[0]])):
                _per_locale({l: pages[l][k] for l in LOCS}, "label")


def _per_locale(ds, k):
    """`k` of each locale's dict made one {lc text} when the locales differ."""
    if not all(isinstance(d, dict) for d in ds.values()):
        return
    vs = {l: ds[l].get(k) for l in LOCS}
    if all(isinstance(v, str) and v for v in vs.values()) and len(set(vs.values())) > 1:
        for l in LOCS:
            ds[l][k] = dict(vs)


def _localize_fields(fs):
    if not all(isinstance(f, dict) for f in fs.values()):
        return
    for name in fs[LOCS[0]]:
        ds = {l: fs[l].get(name) for l in LOCS}
        if not all(isinstance(d, dict) for d in ds.values()):
            continue
        _per_locale(ds, "description")
        _localize_fields({l: ds[l].get("fields") for l in LOCS})
        for sub in ("items", "values"):
            if all(isinstance(ds[l].get(sub), dict) for l in LOCS):
                _per_locale({l: ds[l][sub] for l in LOCS}, "description")
                _localize_fields({l: ds[l][sub].get("fields") for l in LOCS})


# --- the model -----------------------------------------------------------------
# enum labels are one map for every language — the app shows the reader's
TIER = {"critical": L("Критичный", "Critical", "Kritisch"),
        "standard": L("Обычный", "Standard", "Standard"),
        "experimental": L("Экспериментальный", "Experimental", "Experimentell")}
ENGINE = {"relational": L("Реляционная", "Relational", "Relational"),
          "key-value": L("Ключ-значение", "Key-value", "Key-Value"),
          "document": L("Документная", "Document", "Dokument"),
          "object": L("Объектное хранилище", "Object storage", "Objektspeicher"),
          "search": L("Поисковый индекс", "Search index", "Suchindex")}
REGIONS = {"eu-west": "EU West", "us-east": "US East", "ap-south": "AP South"}
# a field without a description reads its name («Language»): these name it in the reader's words
WORDS = {"slug": L("Слаг", "Slug", "Slug"), "language": L("Язык", "Language", "Sprache"),
         "regions": L("Регионы", "Regions", "Regionen"), "engine": L("Движок", "Engine", "Engine"),
         "delivery": L("Гарантия доставки", "Delivery", "Zustellung"), "channel": L("Канал", "Channel", "Kanal"),
         "size": L("Размер", "Size", "Größe"), "version": L("Версия", "Version", "Version"),
         "date": L("Дата", "Date", "Datum"), "notes": L("Заметки", "Notes", "Notizen"),
         "method": L("Метод HTTP", "HTTP method", "HTTP-Methode"), "path": L("Путь", "Path", "Pfad")}
METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE"]


def w(field, loc):
    return {"description": tr(WORDS[field], field)[loc]}


LANGS = {"go": "Go", "java": "Java", "kotlin": "Kotlin", "python": "Python", "rust": "Rust", "typescript": "TypeScript"}

# the Service's wizard: (page name, its label, what it asks)
SERVICE_WIZARD = [
    ("basics", L("Основное", "Basics", "Grundlagen"), {"fields": ["title", "slug", "tier", "language"]}),
    ("owner", L("Владелец", "Owner", "Eigentümer"), {"relations": ["core/owned-by"]}),
    ("endpoints", L("Точки входа", "Endpoints", "Endpunkte"), {"relations": ["has-endpoint"]}),
    ("production", L("В продакшене", "In production", "In Produktion"),
     {"fields": ["replicas", "slo", "regions"], "show-if": "tier <> 'experimental'"}),
]

# (id, kind, title, definition, properties(loc) )
TYPES = [
    ("slug", ":value-type", L("Слаг", "Slug", "Slug"),
     L("Имя строчными буквами для адресов и конфигурации.", "A lower-case name used in URLs and config.",
       "Ein kleingeschriebener Name für URLs und Konfiguration."),
     lambda loc: {"base": "text", "pattern": "^[a-z][a-z0-9-]{1,40}$", "example": "checkout-api"}),
    ("Operated", ":interface", L("Эксплуатируемое", "Operated", "Betrieben"),
     L("То, что команда держит в продакшене и за что её будят.", "Something a team runs in production and answers pages for.",
       "Etwas, das ein Team in Produktion betreibt und für das es Alarme annimmt."),
     lambda loc: {"fields": {
         "tier": {"value": "text", "enum": list(TIER), "labels": TIER, "required": True,
                  "description": tr(L("Насколько плох простой", "How bad an outage is", "Wie schlimm ein Ausfall ist"), "tier")[loc]},
         "oncall": {"value": "text", "min": 3,
                    "description": tr(L("Дежурная смена, которую будят", "The rota that is paged", "Die Bereitschaft, die alarmiert wird"), "oncall")[loc]}}}),
    ("Service", None, L("Сервис", "Service", "Dienst"),
     L("Развёртываемая программа: отвечает на запросы или работает в фоне.",
       "A deployable program that answers requests or does background work.",
       "Ein deploybares Programm, das Anfragen beantwortet oder im Hintergrund arbeitet."),
     lambda loc: {"identity": "slug", "fields": {
         "slug": {"value": "slug", "required": True, **w("slug", loc)},
         # narrows Operated's oncall: a service always names the rota that is paged
         "oncall": {"required": True},
         "language": {"value": "text", "enum": list(LANGS), "labels": LANGS, **w("language", loc)},
         "replicas": {"value": "integer", "min": 1, "max": 200,
                      "description": tr(L("Экземпляров в продакшене", "Instances running in production", "Instanzen in Produktion"), "replicas")[loc]},
         "slo": {"value": "number", "min": 90, "max": 100, "example": 99.9,
                 "description": tr(L("Цель доступности, в процентах", "Availability target, in percent", "Verfügbarkeitsziel in Prozent"), "slo")[loc]},
         "regions": {"value": "list", "distinct": True, "items": {"value": "text", "enum": list(REGIONS), "labels": REGIONS},
                     **w("regions", loc)}},
         # a WIZARD (loretile.wizard): the add dialog walks a new service in pages; «In
         # production» only for a service that is not experimental; `oncall` (required)
         # is on no page, so it comes on the wizard's own last page before Review
         "wizard": [{"name": n, "label": tr(lab, "wizard " + n)[loc], **rest} for n, lab, rest in SERVICE_WIZARD]}),
    ("Store", None, L("Хранилище", "Data store", "Datenspeicher"),
     L("Где сервис держит своё состояние.", "Where a service keeps its state.", "Wo ein Dienst seinen Zustand hält."),
     lambda loc: {"fields": {
         "engine": {"value": "text", "enum": list(ENGINE), "labels": ENGINE, "required": True, **w("engine", loc)},
         "retention_days": {"value": "integer", "min": 1,
                            "description": tr(L("Сколько дней хранятся записи", "How long records are kept, in days", "Wie lange Einträge bleiben, in Tagen"), "retention")[loc]},
         "pii": {"value": "boolean",
                 "description": tr(L("Хранит персональные данные", "Holds personal data", "Enthält personenbezogene Daten"), "pii")[loc]}}}),
    ("Queue", None, L("Очередь", "Queue", "Queue"),
     L("Топик, в который сервисы публикуют события и из которого их читают.",
       "A topic services publish events to and consume them from.",
       "Ein Topic, in das Dienste Ereignisse schreiben und aus dem sie lesen."),
     lambda loc: {"fields": {"delivery": {"value": "text", "enum": ["at-least-once", "exactly-once"],
                                          "labels": {"at-least-once": L("Хотя бы раз", "At least once", "Mindestens einmal"),
                                                     "exactly-once": L("Ровно один раз", "Exactly once", "Genau einmal")},
                                          **w("delivery", loc)}}}),
    ("Team", None, L("Команда", "Team", "Team"),
     L("Люди, которые владеют набором сервисов и эксплуатируют его.", "The people who own and run a set of services.",
       "Die Menschen, denen eine Gruppe von Diensten gehört und die sie betreiben."),
     lambda loc: {"fields": {"channel": {"value": "text", "pattern": "^#[a-z0-9-]+$", "example": "#team-payments", **w("channel", loc)},
                             "size": {"value": "integer", "min": 1, **w("size", loc)}}}),
    ("Endpoint", None, L("Точка входа", "Endpoint", "Endpunkt"),
     L("Метод и путь, по которым сервис принимает запросы. Принадлежит своему сервису.",
       "A method and a path a service answers requests on. It belongs to its service.",
       "Methode und Pfad, unter denen ein Dienst Anfragen beantwortet. Er gehört zu seinem Dienst."),
     lambda loc: {"fields": {"method": {"value": "text", "enum": METHODS, "required": True, **w("method", loc)},
                             "path": {"value": "text", "pattern": "^/", "example": "/orders", "required": True, **w("path", loc)}}}),
    ("Release", None, L("Релиз", "Release", "Release"),
     L("Помеченная версия одного или нескольких сервисов.", "A tagged version of one or more services.",
       "Eine markierte Version eines oder mehrerer Dienste."),
     lambda loc: {"fields": {"version": {"value": "core/semver", "required": True, **w("version", loc)},
                             "date": {"value": "date-time", **w("date", loc)}, "notes": {"value": "text", **w("notes", loc)}}}),
]

# (from, relation, to, label, inverse, link rules); `core/…` is Core's, included
RELATIONS = [
    ("Service", "implements", "Operated", None, None, None),
    ("Store", "implements", "Operated", None, None, None),
    ("Queue", "implements", "core/Owned", None, None, None),
    ("Operated", "extends", "core/Owned", None, None, None),
    ("Team", "implements", "core/Party", None, None, None),
    ("Service", "calls", "Service", L("вызывает", "calls", "ruft auf"), L("вызывается из", "is called by", "wird aufgerufen von"), None),
    ("Service", "reads", "Store", L("читает из", "reads from", "liest aus"), L("читается", "is read by", "wird gelesen von"), None),
    ("Service", "writes", "Store", L("пишет в", "writes to", "schreibt in"), L("пишет сюда", "is written by", "wird beschrieben von"), None),
    ("Service", "publishes", "Queue", L("публикует в", "publishes to", "veröffentlicht in"), L("получает от", "is published to by", "erhält von"), None),
    ("Service", "consumes", "Queue", L("читает очередь", "consumes", "konsumiert"), L("читается сервисом", "is consumed by", "wird konsumiert von"), None),
    # Core's owned-by (core/Owned → core/Party, at most one): its words are Core's; the
    # platform's own rule on it: whatever runs here and every queue has its team, or it is a gap
    ("Operated", "core/owned-by", "Team", None, None, {"min": 1}),
    ("Queue", "core/owned-by", "Team", None, None, {"min": 1}),
    ("Release", "ships", "Service", L("выпускает", "ships", "liefert"), L("выпущен в", "is shipped by", "ausgeliefert durch"), {"min": 1}),
    # a composition: an endpoint is made with its service (the add dialog's sub-form) and belongs to it
    ("Service", "has-endpoint", "Endpoint", L("принимает запросы на", "has endpoint", "hat Endpunkt"),
     L("точка входа сервиса", "is an endpoint of", "ist Endpunkt von"), {"owns": True}),
]

# saved filters shipped with the model (write_filters): (id, title, the filter's text)
FILTERS = [
    ("critical", L("Критичные", "Critical", "Kritisch"), 'tier = "critical"'),
    ("experimental", L("Экспериментальные сервисы", "Experimental services", "Experimentelle Dienste"),
     'n:Service and tier = "experimental"'),
    ("personal-data", L("Хранят персональные данные", "Hold personal data", "Mit personenbezogenen Daten"), "n:Store and pii"),
    ("slo-below-999", L("SLO ниже 99,9 %", "SLO below 99.9 %", "SLO unter 99,9 %"), "n:Service and slo < 99.9"),
    ("us-east", L("Работают в US East", "Run in US East", "Laufen in US East"), "'us-east' in regions"),
]

# Home tiles shipped with the model (write_tiles): (id, title, query, display) — a display
# the answer fits (loretile.server.home/fitting): number | list | table | bar | map
TILES = [
    ("critical-services", L("Критичные сервисы", "Critical services", "Kritische Dienste"),
     "MATCH (s:Service) WHERE s.tier = 'critical' RETURN count(*) AS services", "number"),
    ("services-by-tier", L("Сервисы по уровню", "Services by tier", "Dienste nach Stufe"),
     "MATCH (s:Service) RETURN s.tier AS tier, count(*) AS services ORDER BY services DESC", "bar"),
    ("slo-below-999", L("SLO ниже 99,9 %", "SLO below 99.9 %", "SLO unter 99,9 %"),
     "MATCH (s:Service) WHERE s.slo < 99.9 RETURN s, s.tier AS tier, s.slo AS slo ORDER BY slo", "table"),
    ("personal-data-stores", L("Хранилища с персональными данными", "Stores with personal data", "Speicher mit personenbezogenen Daten"),
     "MATCH (n:Store) WHERE n.pii RETURN n ORDER BY n.title", "list"),
]

# --- the data ----------------------------------------------------------------------

TEAMS = [
    ("team-payments", L("Команда платежей", "Payments team", "Payments-Team"),
     L("Движение денег от начала до конца.", "Owns money movement end to end.", "Verantwortet den Geldfluss von Anfang bis Ende."),
     {"channel": "#team-payments", "size": 7}),
    ("team-shop", L("Команда витрины", "Storefront team", "Storefront-Team"),
     L("Всё, что видит покупатель.", "Owns what shoppers see.", "Verantwortet, was Kunden sehen."),
     {"channel": "#team-storefront", "size": 9}),
    ("team-fulfilment", L("Команда исполнения", "Fulfilment team", "Fulfilment-Team"),
     L("Заказы после оформления.", "Owns orders after checkout.", "Verantwortet Bestellungen nach dem Checkout."),
     {"channel": "#team-fulfilment", "size": 6}),
    ("team-platform", L("Платформенная команда", "Platform team", "Plattform-Team"),
     L("Общая среда исполнения и вход.", "Owns the shared runtime and edge.", "Verantwortet die gemeinsame Laufzeit und den Eingang."),
     {"channel": "#team-platform", "size": 8}),
]

SERVICES = [
    ("edge-gateway", L("Входной шлюз", "Edge gateway", "Edge-Gateway"),
     L("Завершает TLS и маршрутизирует каждый внешний запрос.", "Terminates TLS and routes every public request.", "Beendet TLS und leitet jede öffentliche Anfrage weiter."),
     {"tier": "critical", "oncall": "platform-primary", "language": "go", "replicas": 24, "slo": 99.99, "regions": ["eu-west", "us-east", "ap-south"]}),
    ("checkout-api", L("API оформления заказа", "Checkout API", "Checkout-API"),
     L("Превращает корзину в заказ и принимает оплату.", "Turns a cart into an order and takes the payment.", "Macht aus einem Warenkorb eine Bestellung und nimmt die Zahlung an."),
     {"tier": "critical", "oncall": "payments-primary", "language": "kotlin", "replicas": 12, "slo": 99.95, "regions": ["eu-west", "us-east"]}),
    ("payment-service", L("Платёжный сервис", "Payment service", "Zahlungsdienst"),
     L("Авторизует, списывает и возвращает платежи по картам.", "Authorizes, captures and refunds card payments.", "Autorisiert, bucht und erstattet Kartenzahlungen."),
     {"tier": "critical", "oncall": "payments-primary", "language": "java", "replicas": 8, "slo": 99.95, "regions": ["eu-west", "us-east"]}),
    ("cart-service", L("Сервис корзины", "Cart service", "Warenkorb-Dienst"),
     L("Хранит корзину каждого покупателя.", "Keeps each shopper's cart.", "Hält den Warenkorb jedes Kunden."),
     {"tier": "standard", "oncall": "shop-primary", "language": "go", "replicas": 6, "slo": 99.9, "regions": ["eu-west"]}),
    ("catalog-api", L("API каталога", "Catalog API", "Katalog-API"),
     L("Товары, цены и наличие для витрины.", "Products, prices and availability for the storefront.", "Produkte, Preise und Verfügbarkeit für den Shop."),
     {"tier": "critical", "oncall": "shop-primary", "language": "typescript", "replicas": 10, "slo": 99.9, "regions": ["eu-west", "us-east"]}),
    ("search-service", L("Поиск", "Search service", "Suchdienst"),
     L("Полнотекстовый и фасетный поиск товаров.", "Full-text and faceted product search.", "Volltext- und Facettensuche nach Produkten."),
     {"tier": "standard", "oncall": "shop-primary", "language": "rust", "replicas": 6, "slo": 99.5, "regions": ["eu-west"]}),
    ("pricing-engine", L("Движок цен", "Pricing engine", "Preis-Engine"),
     L("Считает цены, скидки и налоги.", "Computes prices, discounts and taxes.", "Berechnet Preise, Rabatte und Steuern."),
     {"tier": "standard", "oncall": "shop-primary", "language": "kotlin", "replicas": 4, "slo": 99.9}),
    ("inventory-service", L("Сервис остатков", "Inventory service", "Bestandsdienst"),
     L("Остатки по складам.", "Stock levels per warehouse.", "Bestände je Lager."),
     {"tier": "standard", "oncall": "fulfilment-primary", "language": "java", "replicas": 4, "slo": 99.9}),
    ("shipping-service", L("Сервис доставки", "Shipping service", "Versanddienst"),
     L("Бронирует перевозчиков и отслеживает посылки.", "Books carriers and tracks parcels.", "Bucht Versender und verfolgt Pakete."),
     {"tier": "standard", "oncall": "fulfilment-primary", "language": "python", "replicas": 3, "slo": 99.5}),
    ("identity-service", L("Сервис учётных записей", "Identity service", "Identitätsdienst"),
     L("Вход, сессии и токены.", "Sign-in, sessions and tokens.", "Anmeldung, Sitzungen und Token."),
     {"tier": "critical", "oncall": "platform-primary", "language": "go", "replicas": 8, "slo": 99.99, "regions": ["eu-west", "us-east", "ap-south"]}),
    ("notification-service", L("Сервис уведомлений", "Notification service", "Benachrichtigungsdienst"),
     L("Шлёт письма, SMS и пуши.", "Sends e-mail, SMS and push messages.", "Versendet E-Mails, SMS und Push-Nachrichten."),
     {"tier": "standard", "oncall": "platform-primary", "language": "typescript", "replicas": 3, "slo": 99.5}),
    ("fraud-scoring", L("Скоринг мошенничества", "Fraud scoring", "Betrugsbewertung"),
     L("Оценивает риск мошенничества каждого платежа.", "Scores each payment for fraud risk.", "Bewertet jede Zahlung auf Betrugsrisiko."),
     {"tier": "experimental", "oncall": "payments-primary", "language": "python", "replicas": 2, "slo": 99.0}),
    ("ledger-service", L("Сервис главной книги", "Ledger service", "Hauptbuch-Dienst"),
     L("Двойная запись каждого движения денег.", "The double-entry record of every money movement.", "Die doppelte Buchführung jeder Geldbewegung."),
     {"tier": "critical", "oncall": "payments-primary", "language": "java", "replicas": 4, "slo": 99.99}),
    ("invoice-renderer", L("Генератор счетов", "Invoice renderer", "Rechnungs-Renderer"),
     L("Собирает счета в PDF.", "Renders invoices as PDF.", "Erzeugt Rechnungen als PDF."),
     {"tier": "standard", "oncall": "payments-primary", "language": "kotlin", "replicas": 2, "slo": 99.0}),
    ("recommendations", L("Рекомендации", "Recommendations", "Empfehlungen"),
     L("Предлагает товары по истории просмотров.", "Suggests products from browsing history.", "Schlägt Produkte nach dem Verlauf vor."),
     {"tier": "experimental", "oncall": "shop-primary", "language": "python", "replicas": 3, "slo": 98.0}),
    ("order-service", L("Сервис заказов", "Order service", "Bestelldienst"),
     L("Жизнь заказа от оформления до доставки.", "Order lifecycle from placed to delivered.", "Der Lebenszyklus einer Bestellung bis zur Lieferung."),
     {"tier": "critical", "oncall": "fulfilment-primary", "language": "kotlin", "replicas": 6, "slo": 99.95, "regions": ["eu-west", "us-east"]}),
]

STORES = [
    ("orders-db", L("База заказов", "Orders database", "Bestelldatenbank"),
     L("Каждый заказ и его строки.", "Every order and its lines.", "Jede Bestellung mit ihren Positionen."),
     {"tier": "critical", "engine": "relational", "retention_days": 3650, "pii": True}),
    ("payments-db", L("База платежей", "Payments database", "Zahlungsdatenbank"),
     L("Попытки оплаты и их исходы.", "Payment attempts and their outcomes.", "Zahlungsversuche und ihr Ausgang."),
     {"tier": "critical", "engine": "relational", "retention_days": 3650, "pii": True}),
    ("session-cache", L("Кэш сессий", "Session cache", "Sitzungs-Cache"),
     L("Короткоживущие сессии и токены.", "Short-lived sessions and tokens.", "Kurzlebige Sitzungen und Token."),
     {"tier": "critical", "engine": "key-value", "retention_days": 1}),
    ("catalog-db", L("База каталога", "Catalog database", "Katalogdatenbank"),
     L("Товары и их атрибуты.", "Products and their attributes.", "Produkte und ihre Attribute."),
     {"tier": "standard", "engine": "document", "pii": False}),
    ("search-index", L("Поисковый индекс", "Search index", "Suchindex"),
     L("Товары, проиндексированные для поиска.", "The products, indexed for search.", "Die Produkte, für die Suche indiziert."),
     {"tier": "standard", "engine": "search"}),
    ("invoice-archive", L("Архив счетов", "Invoice archive", "Rechnungsarchiv"),
     L("Готовые счета.", "Rendered invoices.", "Erzeugte Rechnungen."),
     {"tier": "standard", "engine": "object", "retention_days": 3650, "pii": True}),
]

QUEUES = [
    ("order-events", L("События заказов", "Order events", "Bestellereignisse"),
     L("Заказ оформлен, оплачен, отправлен, доставлен.", "Order placed, paid, shipped, delivered.", "Bestellung aufgegeben, bezahlt, versandt, geliefert."),
     {"delivery": "at-least-once"}),
    ("payment-events", L("События платежей", "Payment events", "Zahlungsereignisse"),
     L("Платёж авторизован, списан, возвращён.", "Payment authorized, captured, refunded.", "Zahlung autorisiert, gebucht, erstattet."),
     {"delivery": "exactly-once"}),
    ("catalog-changes", L("Изменения каталога", "Catalog changes", "Katalogänderungen"),
     L("Товары добавлены или изменены.", "Products added or changed.", "Produkte hinzugefügt oder geändert."),
     {"delivery": "at-least-once"}),
]

RELEASES = [
    ("rel-checkout-2-14", L("Оформление 2.14", "Checkout 2.14", "Checkout 2.14"),
     {"version": "2.14.0", "date": "2026-11-28T10:00:00Z",
      "notes": L("Сохранённые карты для постоянных покупателей.", "Saved cards for returning shoppers.", "Gespeicherte Karten für wiederkehrende Kunden.")}),
    ("rel-payments-5-2", L("Платежи 5.2", "Payments 5.2", "Payments 5.2"),
     {"version": "5.2.1", "date": "2026-11-30T09:30:00Z",
      "notes": L("Возвраты на несколько способов оплаты.", "Refunds split across payment methods.", "Erstattungen über mehrere Zahlungsarten.")}),
]

# endpoints: (service, method, path) — each an Endpoint the service owns
ENDPOINTS = [("checkout-api", "POST", "/checkout"), ("checkout-api", "GET", "/checkout/{id}"),
             ("payment-service", "POST", "/payments"), ("payment-service", "POST", "/payments/{id}/refund"),
             ("catalog-api", "GET", "/products")]


def endpoint_id(svc, method, path):
    return f"{svc}-{method.lower()}-" + "-".join(x for x in path.replace("{", "").replace("}", "").split("/") if x)


OWNER = {"team-payments": ["checkout-api", "payment-service", "fraud-scoring", "ledger-service", "invoice-renderer"],
         "team-shop": ["cart-service", "catalog-api", "search-service", "pricing-engine", "recommendations"],
         "team-fulfilment": ["inventory-service", "shipping-service", "order-service"],
         "team-platform": ["edge-gateway", "identity-service", "notification-service"]}
# stores and queues are core/Owned too: each has its one team, or it is a gap
OWNER["team-payments"] += ["payments-db", "invoice-archive", "payment-events"]
OWNER["team-shop"] += ["catalog-db", "search-index", "catalog-changes"]
OWNER["team-fulfilment"] += ["orders-db", "order-events"]
OWNER["team-platform"] += ["session-cache"]

LINKS = [(s, "core/owned-by", t) for t, ss in OWNER.items() for s in ss] + [
    (svc, "has-endpoint", endpoint_id(svc, method, path)) for svc, method, path in ENDPOINTS] + [
    ("edge-gateway", "calls", "checkout-api"), ("edge-gateway", "calls", "catalog-api"), ("edge-gateway", "calls", "identity-service"),
    ("edge-gateway", "calls", "search-service"), ("edge-gateway", "calls", "cart-service"),
    ("checkout-api", "calls", "cart-service"), ("checkout-api", "calls", "payment-service"), ("checkout-api", "calls", "pricing-engine"),
    ("checkout-api", "calls", "order-service"), ("payment-service", "calls", "fraud-scoring"), ("payment-service", "calls", "ledger-service"),
    ("ledger-service", "calls", "invoice-renderer"), ("cart-service", "calls", "pricing-engine"), ("catalog-api", "calls", "pricing-engine"),
    ("catalog-api", "calls", "inventory-service"), ("catalog-api", "calls", "recommendations"), ("order-service", "calls", "shipping-service"),
    ("order-service", "calls", "inventory-service"), ("shipping-service", "calls", "notification-service"),
    ("order-service", "calls", "notification-service"), ("payment-service", "calls", "notification-service"),
    ("fraud-scoring", "calls", "identity-service"), ("payment-service", "calls", "order-service"),
    ("order-service", "writes", "orders-db"), ("order-service", "reads", "orders-db"), ("payment-service", "writes", "payments-db"),
    ("ledger-service", "writes", "payments-db"), ("identity-service", "writes", "session-cache"), ("edge-gateway", "reads", "session-cache"),
    ("catalog-api", "reads", "catalog-db"), ("search-service", "reads", "search-index"), ("invoice-renderer", "writes", "invoice-archive"),
    ("order-service", "publishes", "order-events"), ("notification-service", "consumes", "order-events"),
    ("shipping-service", "consumes", "order-events"), ("payment-service", "publishes", "payment-events"),
    ("ledger-service", "consumes", "payment-events"), ("order-service", "consumes", "payment-events"),
    ("catalog-api", "publishes", "catalog-changes"), ("search-service", "consumes", "catalog-changes"),
    ("rel-checkout-2-14", "ships", "checkout-api"), ("rel-checkout-2-14", "ships", "cart-service"),
    ("rel-payments-5-2", "ships", "payment-service"), ("rel-payments-5-2", "ships", "ledger-service"),
]


def log(prefix, t0):
    events = []

    def ev(*ops):
        events.append({":ev/id": f"{prefix}-{len(events):03d}", ":ev/ns": "demo", ":ev/actor": "demo-author",
                       ":ev/ts": t0 + len(events) * 60000, ":ev/type": ":change", ":ops": list(ops)})
    return events, ev


def write_filters(slug, filters, builder):
    """kg/demo/<slug>.filters.edn — the SAVED FILTERS an ontology ships with
    (wiki/Views.md § Filters): one map a line, {:id :title {ru en de}
    :text}, the text a filter of the graph language (query/check-filter —
    checked against the ontology by graphs_test
    `every-shipped-filter-fits-its-ontology`), the same id and text in every
    locale. Seeded into the server's `filters` table by loretile.server.demos."""
    assert len({i for i, _, _ in filters}) == len(filters), f"{slug}: a filter id twice"
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), f"{slug}.filters.edn"), "w") as f:
        f.write(f";; Saved filters shipped with {slug}. GENERATED by {builder}.\n")
        for fid, title, text in filters:
            f.write(edn({":id": fid, ":title": {":" + l: t for l, t in tr(title, fid).items()}, ":text": text}) + "\n")
    return len(filters)


def write_tiles(slug, tiles, builder):
    """kg/demo/<slug>.tiles.edn — the HOME TILES an ontology ships with
    (wiki/Views.md § Tiles): one map a line, {:id :title {ru en de} :query
    :display}, the query one of the graph language (query/check-view —
    checked against the ontology by graphs_test
    `every-shipped-tile-fits-its-ontology`), the same in every locale.
    Offered by loretile.server.home on each graph on that ontology a person may read."""
    assert len({t[0] for t in tiles}) == len(tiles), f"{slug}: a tile id twice"
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), f"{slug}.tiles.edn"), "w") as f:
        f.write(f";; Home tiles shipped with {slug}. GENERATED by {builder}.\n")
        for tid, title, query, display in tiles:
            f.write(edn({":id": tid, ":title": {":" + l: t for l, t in tr(title, tid).items()}, ":query": query, ":display": display}) + "\n")
    return len(tiles)


def model(loc):
    events, ev = log("plm", T0)
    # the include intent: Core's declarations arrive as `core/…` before the platform's own
    # published at seed as 1.0.0 (demos/publish-shipped!): an example another ontology may EXTEND
    # (include) — a changed model needs a greater version
    ev([":graph-set", {":ontology": "ontology", ":includes": [CORE], ":shipped-version": "1.0.0"}])
    for tid, kind, title, definition, props in TYPES:
        n = {":status": ":accepted", ":title": tr(title, tid)[loc], ":definition": tr(definition, tid)[loc],
             ":properties": props(loc)}
        if kind:
            n = {":kind": kind, **n}
        ev([":node-set", tid, n])
    for f, rel, to, label, inverse, rules in RELATIONS:
        e = {":status": ":accepted"}
        if label:
            e[":label"] = tr(label, rel)[loc]
            e[":inverse"] = tr(inverse, rel)[loc]
        if rules:
            e[":properties"] = rules
        ev([":edge-set", f, ":" + rel, to, e])
    return events


def data(loc):
    events, ev = log("plt", T0 + 3600000)
    # its ontology graph, named; the server adds the copy when it seeds (see above)
    ev([":graph-set", {":ontology": MODEL_ID}])

    def node(nid, kind, title, definition, props):
        n = {":status": ":accepted", ":kind": kind, ":title": tr(title, nid)[loc]}
        if definition:
            n[":definition"] = tr(definition, nid)[loc]
        n[":properties"] = props
        ev([":node-set", nid, n])

    for nid, title, definition, props in TEAMS:
        node(nid, ":Team", title, definition, props)
    for nid, title, definition, props in SERVICES:
        node(nid, ":Service", title, definition, {"slug": nid, **props})
    for nid, title, definition, props in STORES:
        node(nid, ":Store", title, definition, props)
    for nid, title, definition, props in QUEUES:
        node(nid, ":Queue", title, definition, props)
    for svc, method, path in ENDPOINTS:
        node(endpoint_id(svc, method, path), ":Endpoint", {l: f"{method} {path}" for l in LOCS}, None, {"method": method, "path": path})
    for nid, title, props in RELEASES:
        node(nid, ":Release", title, None, {**props, "notes": tr(props["notes"], nid)[loc]})
    for f, rel, to in LINKS:
        ev([":edge-set", f, ":" + rel, to, {":status": ":accepted"}])
    return events


def write(name, build, what):
    out = localize({loc: build(loc) for loc in LOCS})
    ids = [[e[":ev/id"] for e in out[l]] for l in LOCS]
    assert ids[0] == ids[1] == ids[2], "locale ev/id sequences diverged"
    for loc in LOCS:
        with open(__file__.replace("build_platform.py", f"{name}.{loc}.edn"), "w") as f:
            f.write(f";; Demo graph — {what}. GENERATED by build_platform.py.\n")
            for e in out[loc]:
                f.write(edn(e) + "\n")
    return len(out["ru"])


if __name__ == "__main__":  # imported by kg/demo/shots-data.js for its names
    n_model = write("platform-model", model, "the platform model (an ontology)")
    n_data = write("platform", data, "the platform in production (data on the platform model)")
    n_filters = write_filters("platform-model", FILTERS, "build_platform.py")
    write_tiles("platform-model", TILES, "build_platform.py")
    nodes = len(TEAMS) + len(SERVICES) + len(STORES) + len(QUEUES) + len(RELEASES) + len(ENDPOINTS)
    print(f"platform-model.{{ru,de,en}}.edn: {n_model} events, {len(TYPES)} types, {len(RELATIONS)} relations; "
          f"platform.{{ru,de,en}}.edn: {n_data} events, {nodes} nodes, {len(LINKS)} links; platform-model.filters.edn: {n_filters} filters")
