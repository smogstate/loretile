#!/usr/bin/env python3
"""Builds the demo graph that teaches Loretile itself,
kg/demo/guide.{ru,de,en}.edn — three courses over one graph: «Loretile for
your team» (four parts, one idea a topic on the platform demo; what «Справка»
opens), «Running and connecting Loretile» (for IT) and «Queries: asking the
graph». The content lives in course_*.py beside this file (one TOPICS
list per module, translations inline, written natively per language); a
missing translation, a dangling `requires`, a cycle or a malformed question
fails the build. The three locales share event ids and timestamps.

Each part is a Section (the Learning model's type) — a hub on the map that its
topics are `part-of` (the course's `:part`), not a course target; the course's targets run part by part, and the
learner feed takes them in that order wherever `requires` allows
(learn/course-scope). `requires` also runs ACROSS parts of one course.

A topic's explanation carries its screenshot as `:media-ref`
img/guide/<locale>/<name>.webp, its worked example an animation of the flow
(public/img/guide; kg/demo/shots.json: topic → {still, anim}) — only when that
file exists: the images are
made by kg/demo/shots-courses.js, which reruns this builder when it is done.
Regenerate: python3 kg/demo/build_courses.py"""
import importlib
import json
import re
import zlib
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from changes import as_change, bind_first  # noqa: E402

LOCS = ("ru", "en", "de")
KINDS = {":fact", ":definition", ":procedure", ":principle", ":judgment"}

SOURCES = [
    ("src-readme", {"ru": "README Loretile", "en": "Loretile README", "de": "Loretile-README"}, "README.md"),
    ("src-install", {"ru": "Установка и настройка Loretile", "en": "Installing and configuring Loretile",
                     "de": "Loretile installieren und einrichten"}, "docs/installation.md"),
    ("src-design", {"ru": "Принципы проектирования", "en": "The design principles", "de": "Die Gestaltungsprinzipien"},
     "src/loretile/design.cljc"),
    ("src-typing", {"ru": "Типизированные онтологии", "en": "Typed ontologies", "de": "Typisierte Ontologien"},
     "src/loretile/typing.cljc"),
    ("src-query", {"ru": "Язык запросов", "en": "The query language", "de": "Die Abfragesprache"},
     "src/loretile/query.cljc"),
]
SOURCE_IDS = {s[0] for s in SOURCES}

PARTS = [
    # «Loretile for your team» — the business course: one idea a topic, the platform demo throughout
    ("part-team", ["course_team"],
     {"ru": "Часть 1. Граф вашей команды", "de": "Teil 1. Der Graph Ihres Teams", "en": "Part 1. Your team's graph"},
     {"ru": "Что такое граф Loretile и зачем он команде, как его читать и менять, и как завести свой.",
      "de": "Was ein Loretile-Graph ist und wozu ein Team ihn braucht, wie man ihn liest und ändert und wie man einen eigenen anlegt.",
      "en": "What a Loretile graph is and why a team wants one, how to read and change it, and how to start your own."}),
    ("part-ontology", ["course_ontology"],
     {"ru": "Часть 2. Онтология: язык вашего графа", "de": "Teil 2. Die Ontologie: die Sprache Ihres Graphen",
      "en": "Part 2. The ontology: your graph's language"},
     {"ru": "Зачем онтология, связи и поля, интерфейсы как роли, «реализует интерфейс», «расширяет», сужение, правила хорошей онтологии и как её собрать.",
      "de": "Wozu eine Ontologie, Verbindungen und Felder, Schnittstellen als Rollen, «implementiert», «erweitert», Einengen, die Regeln einer guten Ontologie und wie man eine baut.",
      "en": "Why an ontology, relations and fields, interfaces as roles, “implements”, “extends”, narrowing, the rules of a good ontology and how to build one."}),
    ("part-work", ["course_work"],
     {"ru": "Часть 3. Работа с графом", "de": "Teil 3. Mit dem Graphen arbeiten", "en": "Part 3. Working with the graph"},
     {"ru": "Виды, запросы и фильтры, сохранить и следить, большие графы, история и просмотр, обсуждения.",
      "de": "Ansichten, Abfragen und Filter, speichern und beobachten, große Graphen, Geschichte und Prüfen, Diskussionen.",
      "en": "Views, queries and filters, saving and watching, big graphs, history and review, conversations."}),
    ("part-assistant", ["course_assistant"],
     {"ru": "Часть 4. Ассистент", "de": "Teil 4. Der Assistent", "en": "Part 4. The assistant"},
     {"ru": "Документ в карточки, как спрашивать ассистента и где его границы.",
      "de": "Ein Dokument in Karten, wie man den Assistenten fragt und wo seine Grenzen sind.",
      "en": "A document into cards, how to ask the assistant and where its limits are."}),
    # «Running and connecting Loretile» — for IT
    ("part-run", ["course_ops_a"],
     {"ru": "Часть 1. Запуск Loretile", "de": "Teil 1. Loretile betreiben", "en": "Part 1. Running Loretile"},
     {"ru": "Свой сервер Loretile: образ Docker, файл настроек и переменные окружения, шлюз ИИ-модели и его токен, обновления, журнал и резервные копии.",
      "de": "Ein eigener Loretile-Server: das Docker-Image, die Konfigurationsdatei und Umgebungsvariablen, das Gateway des KI-Modells und sein Token, Updates, das Log und Sicherungen.",
      "en": "Your own Loretile server: the Docker image, the config file and environment variables, the AI model's gateway and its token, upgrades, the log and backups."}),
    ("part-connect", ["course_ops_b"],
     {"ru": "Часть 2. Подключение систем", "de": "Teil 2. Systeme anbinden", "en": "Part 2. Connecting systems"},
     {"ru": "Другие системы и агенты: токены, запись через patch и changes, проверка и схема, наборы изменений, MCP для агентов, Turtle и RDF.",
      "de": "Andere Systeme und Agenten: Tokens, Schreiben über patch und changes, Prüfung und Schema, Änderungssätze, MCP für Agenten, Turtle und RDF.",
      "en": "Other systems and agents: tokens, writing through patch and changes, validation and the schema, changesets, MCP for agents, Turtle and RDF."}),
    # «Queries: asking the graph» — the query language, step by step
    ("part-query", ["course_query"],
     {"ru": "Язык запросов", "de": "Die Abfragesprache", "en": "The query language"},
     {"ru": "Как спросить граф словами запроса: узлы и условия, связи и их направление, пути, отсутствие, счёт, части вида и фильтры — на графе платформы.",
      "de": "Wie Sie den Graphen mit einer Abfrage fragen: Knoten und Bedingungen, Verbindungen und ihre Richtung, Pfade, Fehlendes, Zählen, Teile einer Ansicht und Filter — am Plattform-Graphen.",
      "en": "How to ask the graph with a query: nodes and conditions, links and their direction, paths, what is missing, counting, the parts of a view and filters — on the platform graph."}),
]
PART_IDS = [p[0] for p in PARTS]
# requires ACROSS modules of one course, added here (the team's modules name theirs directly)
CROSS = [
    ("api-validate", "use-connect-validate"), ("patch-api", "use-connect-patch"), ("mcp", "use-connect-validate"),
]
T0 = 1764000000000
P = "lt"
DEMO = "guide"  # urn:loretile:demo:guide, kg/demo/guide.{loc}.edn
# the graph's courses, each a cut over it: its parts, in reading order. The
# first is what «Справка» / Help opens (ui/help-command), written for a team
# lead — no word of servers, settings or other systems (BUSINESS_WORDS); the
# second is for whoever runs Loretile and connects other systems to it.
COURSES = [
    {"id": "loretile-guide", "parts": ["part-team", "part-ontology", "part-work", "part-assistant"],
     "title": {"ru": "Loretile для вашей команды", "de": "Loretile für Ihr Team", "en": "Loretile for your team"}},
    {"id": "loretile-ops", "parts": ["part-run", "part-connect"],
     "title": {"ru": "Запуск и подключение Loretile", "de": "Loretile betreiben und anbinden",
               "en": "Running and connecting Loretile"}},
    {"id": "loretile-queries", "parts": ["part-query"],
     "title": {"ru": "Запросы: как спросить граф", "de": "Abfragen: den Graphen fragen", "en": "Queries: asking the graph"}},
]
# never in the business course, in any language (test/demo-guide-check.js asserts it too)
BUSINESS_WORDS = re.compile(r"docker|LORETILE_CONFIG|token|токен|endpoint|/api/|MCP|JSON|HTTP|сервер|server"
                            r"|устройств|device|Gerät|config|\bAPI\b|\bpatch|патч|`|\{\"", re.I)
# nor what the app no longer does or never says (novice walk 2026-12-11): a demo
# opens read-only and «Дублировать…» makes one's own graph — no «моя копия»; the
# app's words for competency questions and views (the bracketed heading aside)
STALE_WORDS = re.compile(r"мо[яюей] копи|сво[яюей] копи|ваш[аейу]* копи|my copy|own copy|your copy|meine Kopie"
                         r"|eigene Kopie|Ihre Kopie|вопрос[а-я]* компетенции(?!\))|competency question(?!s?\))"
                         r"|Kompetenzfrage(?!n?\))|\bсцен[аыуеой]\b|\bscenes?\b|\bSzenen?\b"
                         # an interface is a ROLE several types share, never «shared fields» (2026-12-21)
                         r"|общи[ех] пол|берёт общие|shared fields|takes? fields from|gemeinsame[mnrs]? Felder", re.I)

# every topic id (the outline), so one module checks alone
PLANNED = set("""
graph-why graph-move graph-edit graph-graphs
onto-why onto-relations onto-fields onto-interfaces onto-implements onto-extends onto-narrowing onto-good onto-build onto-includes
work-views work-queries work-share work-big work-history work-conversations
ai-documents ai-asking ai-limits
use-run-docker use-config use-operate use-tokens use-connect-patch use-connect-validate use-ai-gateway use-backups
patch-api change-feed api-validate json-schema validation-practice use-changesets mcp turtle-import rdf-export
q-what q-nodes q-where q-links q-direction q-steps q-missing q-count q-parts q-filters q-help
""".split())


def sc(ru, de, en):
    """A single-choice question: each language (stem, [options], key index)."""
    return {"ru": ru, "de": de, "en": en}


def tr(d, what):
    for l in LOCS:
        assert isinstance(d, dict) and l in d and d[l], f"missing {l} translation: {what}"
    return d


def edn(v):
    if isinstance(v, dict):
        return "{" + " ".join(f":{k} {edn(x)}" for k, x in v.items()) + "}"
    if isinstance(v, list):
        return "[" + " ".join(edn(x) for x in v) + "]"
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, int):
        return str(v)
    if isinstance(v, str):
        return v if v.startswith(":") else json.dumps(v, ensure_ascii=False)
    raise TypeError(v)


def check_topics(topics, known=None):
    """Every rule a module must keep; `known` = the ids of the whole course
    (requires may point into another module)."""
    ids = [t["id"] for t in topics]
    assert len(ids) == len(set(ids)), f"duplicate topic ids: {sorted(i for i in ids if ids.count(i) > 1)}"
    known = set(known or ids)
    for t in topics:
        i = t["id"]
        assert t["kind"] in KINDS, f"{i}: kind {t['kind']}"
        assert t["source"] in SOURCE_IDS, f"{i}: source {t['source']}"
        for r in t.get("requires", []):
            assert r in known, f"{i}: requires unknown {r}"
        for k in ("title", "definition", "explain"):
            tr(t[k], f"{i} {k}")
        if t.get("example"):
            tr(t["example"], f"{i} example")
        assert len(t["items"]) == 3, f"{i}: {len(t['items'])} questions, want 3"
        for n, it in enumerate(t["items"]):
            for l in LOCS:
                stem, opts, key = tr(it, f"{i} q{n}")[l]
                assert stem and 3 <= len(opts) <= 4 and all(opts), f"{i} q{n} {l}: 3–4 options"
                assert len(set(opts)) == len(opts), f"{i} q{n} {l}: options repeat"
                assert isinstance(key, int) and 0 <= key < len(opts), f"{i} q{n} {l}: key"


def acyclic(topics):
    req = {t["id"]: t.get("requires", []) for t in topics}
    state = {}

    def visit(i, path):
        if state.get(i) == 1:
            raise AssertionError("requires cycle: " + " → ".join(path + [i]))
        if state.get(i) != 2:
            state[i] = 1
            for r in req[i]:
                visit(r, path + [i])
            state[i] = 2
    for i in req:
        visit(i, [])


def topics_of():
    """[(part id, topic)] in reading order, the cross-part requires added."""
    out = []
    for pid, mods, _, _ in PARTS:
        for m in mods:
            out += [(pid, dict(t)) for t in importlib.import_module(m).TOPICS]
    by = {t["id"]: t for _, t in out}
    for a, b in CROSS:
        by[a]["requires"] = list(by[a].get("requires", [])) + [b]
    return out


def course_topics(course, parted):
    return [t for pid, t in parted if pid in course["parts"]]


def technical_words(topics, rx=None):
    """["<topic> (<locale>): «word»"] for every hit of `rx` (BUSINESS_WORDS and STALE_WORDS)."""
    if rx is None:
        return technical_words(topics, BUSINESS_WORDS) + technical_words(topics, STALE_WORDS)
    out = []
    for t in topics:
        for l in LOCS:
            txt = [t[k][l] for k in ("title", "definition", "explain", "example") if t.get(k)]
            for it in t["items"]:
                stem, opts, _ = it[l]
                txt += [stem] + opts
            out += [f"{t['id']} ({l}): «{w}»" for w in sorted(set(m.group(0) for m in rx.finditer("\n".join(txt))))]
    return out


def check_courses(parted):
    """Every part in one course; a course's requires stay inside it (its
    closure is its own topics); the business course says nothing technical."""
    assert sorted(p for c in COURSES for p in c["parts"]) == sorted(PART_IDS), "a part in no course, or in two"
    for c in COURSES:
        tr(c["title"], c["id"])
        mine = {t["id"] for t in course_topics(c, parted)}
        for t in course_topics(c, parted):
            for r in t.get("requires", []):
                assert r in mine, f"{c['id']}: {t['id']} requires {r}, a topic of another course"
    bad = technical_words(course_topics(COURSES[0], parted))
    assert not bad, "technical words in the business course: " + "; ".join(bad)
    for t in course_topics(COURSES[0], parted):
        for name in SHOTS.get(t["id"], {}).values():
            for l in LOCS:
                w = BUSINESS_WORDS.search(ALT.get(name, {}).get(l, ""))
                assert not w, f"{t['id']} ({l}): a technical word in the words of {name}: «{w.group(0)}»"
    for pid, _, title, intro in PARTS:
        if pid in COURSES[0]["parts"]:
            for l in LOCS:
                assert not BUSINESS_WORDS.search(title[l] + intro[l]), f"{pid} ({l}): technical words"


# topic → {"still": name, "anim": name} (public/img/guide/<loc>/<name>.webp —
# the app's own static images, served as img/guide/…): the still on the topic's
# explanation, the animation (an animated WebP) on its worked example; written
# by shots-courses.js
IMG = os.path.join(HERE, "..", "..", "public", "img", "guide")
_shots = os.path.join(HERE, "shots.json")
_json = json.load(open(_shots)) if os.path.isfile(_shots) else {}
SHOTS, ALT = _json.get("topics", {}), _json.get("alt", {})


def media(loc, name):
    """img/guide/<loc>/<name>.webp when that file exists, else None."""
    if name and os.path.isfile(os.path.join(IMG, loc, name + ".webp")):
        return f"img/guide/{loc}/{name}.webp"


def with_media(o, loc, name):
    """`o` with the picture `name` — its ref, its words in `loc`, and for an
    animation its last frame (`:media-still`, shown under reduced motion)."""
    ref = media(loc, name)
    if ref:
        o["media-ref"] = ref
        if ALT.get(name, {}).get(loc):
            o["media-alt"] = ALT[name][loc]
        still = media(loc, name + "-still")
        if still:
            o["media-still"] = still
    return o


def build(loc, parted):
    topics = [t for _, t in parted]
    events = []

    def ev(type_, **kv):
        e = {"ev/id": f"{P}-{len(events):03d}", "ev/ns": "demo", "ev/actor": "demo-author",
             "ev/ts": T0 + len(events) * 60000, "ev/type": ":" + type_}
        as_change(e, type_, kv)
        events.append(e)

    for sid, title, ref in SOURCES:
        ev("source-added", source={"id": sid, "title": title[loc], "ref": ref})
    for pid, _, title, intro in PARTS:
        ev("concept-accepted", concept={"id": pid, "title": title[loc], "definition": intro[loc],
                                        "kind": ":Section", "source-id": "src-readme"})
    for t in topics:
        ev("concept-accepted", concept={"id": t["id"], "title": t["title"][loc], "definition": t["definition"][loc],
                                        "kind": t["kind"], "source-id": t["source"]})
    for pid, t in parted:
        ev("edge-accepted", edge={"from": t["id"], "to": pid, "type": ":part-of", "provenance": ":authored"})
    for t in topics:
        for r in t.get("requires", []):
            ev("edge-accepted", edge={"from": t["id"], "to": r, "type": ":requires", "provenance": ":authored"})
    for t in topics:
        i = t["id"]
        o = {"id": f"o-{P}-{i}", "concept-id": i, "kind": ":explanation", "level": ":apprentice",
             "locale": loc, "origin": ":authored", "text": t["explain"][loc], "grounded-in": t["source"]}
        shot = SHOTS.get(i, {})
        ev("object-added", object=with_media(o, loc, shot.get("still")))
        if t.get("example"):
            x = f"o-{P}-{i}-x"
            ex = {"id": x, "concept-id": i, "kind": ":worked-example", "level": ":apprentice",
                  "locale": loc, "origin": ":authored", "text": t["example"][loc], "grounded-in": t["source"]}
            ev("object-added", object=with_media(ex, loc, shot.get("anim")))
            ev("edge-accepted", edge={"from": x, "to": o["id"], "type": ":example-of", "provenance": ":authored"})
    for t in topics:
        for n, it in enumerate(t["items"], 1):
            stem, opts, key = it[loc]
            iid = f"i-{P}-{t['id']}-{n}"
            # the app shows options as written: turn each question's by its id, the same
            # in every locale, so the right one is not always first (authors write it first)
            r = zlib.crc32(iid.encode()) % len(opts)
            opts, key = opts[r:] + opts[:r], (key - r) % len(opts)
            ev("item-added", item={"id": iid, "primary-concept-id": t["id"], "level": ":apprentice",
                                   "kind": ":single-choice", "locale": loc,
                                   "spec": {"stem": stem, "options": opts, "key": key}})
            ev("item-accepted", id=iid)
    for c in COURSES:
        mine = course_topics(c, parted)
        n = len(mine)
        ev("course-published", course={"id": c["id"], "title": c["title"][loc],
                                       "targets": [[t["id"], ":apprentice"] for t in mine],
                                       "locale": loc, "pass-threshold": 80, "part": ":part-of",
                                       "diagnostic-items": min(n, 24), "final-items": min(2 * n, 36)})
    return bind_first(events)


def main():
    parted = topics_of()
    topics = [t for _, t in parted]
    check_topics(topics)
    acyclic(topics)
    check_courses(parted)
    from build_platform import localize
    out = localize({loc: build(loc, parted) for loc in LOCS})
    ids = [[e["ev/id"] for e in out[l]] for l in LOCS]
    assert ids[0] == ids[1] == ids[2], "locale ev/id sequences diverged"
    for loc in LOCS:
        with open(os.path.join(HERE, f"{DEMO}.{loc}.edn"), "w") as f:
            f.write(f";; Demo courses — {' · '.join(c['title']['en'] for c in COURSES)}. GENERATED by build_courses.py.\n")
            for e in out[loc]:
                f.write(edn(e) + "\n")
    imgs = sum(1 for e in out["en"] for op in e["ops"] if len(op) > 2 and isinstance(op[2], dict) and "media-ref" in op[2])
    print(f"{DEMO}.{{ru,de,en}}.edn: {len(out['ru'])} events each, {len(topics)} topics in {len(PARTS)} parts, "
          f"{' + '.join(str(len(course_topics(c, parted))) for c in COURSES)} by course, "
          f"{sum(len(t['items']) for t in topics)} questions, {imgs} images")


if __name__ == "__main__":
    if len(sys.argv) > 2 and sys.argv[1] == "--check-part":
        part = importlib.import_module(sys.argv[2]).TOPICS
        check_topics(part, PLANNED)
        if any(sys.argv[2] in mods for pid, mods, _, _ in PARTS if pid in COURSES[0]["parts"]):
            bad = technical_words(part)
            assert not bad, "technical words in the business course:\n  " + "\n  ".join(bad)
        print(f"{sys.argv[2]}: {len(part)} topics OK")
    else:
        main()
