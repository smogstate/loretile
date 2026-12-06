#!/usr/bin/env python3
"""Builds the demo graph that teaches Loretile itself,
kg/demo/guide.{ru,de,en}.edn — ONE course, «Loretile: the complete guide», in
three parts: Using Loretile (a hands-on manual), Ontologies and Graphs (the
deep dives). The content lives in course_*.py beside this file (one TOPICS
list per module, translations inline, written natively per language); a
missing translation, a dangling `requires`, a cycle or a malformed question
fails the build. The three locales share event ids and timestamps.

Each part is a Section (the Learning model's type) — a hub on the map that its
topics are `part-of` (the course's `:part`), not a course target; the course's targets run part by part, and the
learner feed takes them in that order wherever `requires` allows
(learn/course-scope). `requires` also runs ACROSS parts (CROSS): the manual's
basics come before the deep dives that build on them.

A topic's explanation carries its screenshot as `:media-ref`
img/guide/<locale>/<scene>.png (public/img/guide; kg/demo/shots.json: topic →
scene) — only when that file exists: the images are
made by kg/demo/shots-courses.js, which reruns this builder when it is done.
Regenerate: python3 kg/demo/build_courses.py"""
import importlib
import json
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
    ("src-typing", {"ru": "Типизированные модели", "en": "Typed models", "de": "Typisierte Modelle"},
     "src/loretile/typing.cljc"),
]
SOURCE_IDS = {s[0] for s in SOURCES}

PARTS = [
    ("part-manual", ["course_manual_a", "course_manual_b"],
     {"ru": "Часть 1. Как пользоваться Loretile", "de": "Teil 1. Loretile benutzen", "en": "Part 1. Using Loretile"},
     {"ru": "Практическое руководство: как открыть граф и отредактировать его, построить вид, спросить ассистента, запустить свой сервер и подключить к нему другие системы.",
      "de": "Das praktische Handbuch: wie Sie einen Graphen öffnen und bearbeiten, eine Ansicht bauen, den Assistenten fragen, einen eigenen Server betreiben und andere Systeme anschließen.",
      "en": "The hands-on manual: how to open and edit a graph, build a view, ask the assistant, run your own server and connect other systems to it."}),
    ("part-ontologies", ["course_onto_a", "course_onto_b", "course_onto_c"],
     {"ru": "Часть 2. Модели", "de": "Teil 2. Modelle", "en": "Part 2. Models"},
     {"ru": "Модели (онтологии) подробно: граф типов и связей, типизированные поля, типы значений, интерфейсы, каждый принцип проектирования, проверка модели, вопросы компетенции, версии и проверка данных.",
      "de": "Modelle (Ontologien) im Detail: der Graph der Typen und Beziehungen, typisierte Felder, Werttypen, Schnittstellen, jedes Gestaltungsprinzip, die Modellprüfung, Kompetenzfragen, Versionen und die Prüfung der Daten.",
      "en": "Models (ontologies) in depth: the graph of types and relations, typed fields, value types, interfaces, every design principle, the model check, competency questions, versions and validating data."}),
    ("part-graphs", ["course_graphs_a", "course_graphs_b"],
     {"ru": "Часть 3. Графы", "de": "Teil 3. Graphen", "en": "Part 3. Graphs"},
     {"ru": "Графы подробно: карта, виды, большие графы, ассистент, история изменений и запись из других систем.",
      "de": "Graphen im Detail: die Karte, Ansichten, große Graphen, der Assistent, die Geschichte der Änderungen und das Schreiben aus anderen Systemen.",
      "en": "Graphs in depth: the map, views, big graphs, the assistant, the history of changes and writing from other systems."}),
]
# requires ACROSS parts: the manual's basics before the deep dives on them
CROSS = [
    ("onto-is-graph", "use-build-ontology"), ("data-graphs", "use-graphs-page"),
    ("live-checks", "use-popup"), ("api-validate", "use-connect-validate"),
    ("map-basics", "use-popup"), ("views-scene", "use-views"), ("views-save", "use-views-save"),
    ("big-window", "use-big-graphs"), ("assistant-intake", "use-assistant-open"),
    ("assistant-commands", "use-assistant-ask"), ("patch-api", "use-connect-patch"),
    ("mcp", "use-connect-validate"),
]
T0 = 1764000000000
P = "lt"
DEMO = "guide"  # urn:loretile:demo:guide, kg/demo/guide.{loc}.edn
COURSE = {"id": "loretile-guide",
          "title": {"ru": "Loretile: полное руководство", "de": "Loretile: das vollständige Handbuch",
                    "en": "Loretile: the complete guide"}}

# every topic id (the outline), so one module checks alone
PLANNED = set("""
onto-is-graph relation-reading typed-fields field-bases value-types field-flags enums-labels identity
interfaces narrowing relation-rules
model-check principle-kernel principle-kinds principle-dry principle-narrowing principle-sound principle-open-closed
principle-relations principle-references principle-questions principle-names
data-one-node data-fields data-edges data-search
competency-questions data-graphs ontology-versions write-judged live-checks api-validate json-schema
turtle-import rdf-export
map-basics typed-form removal-undo views-scene views-paths views-find views-save big-window galaxies
assistant-intake assistant-commands assistant-tools views-by-talking guard-rails history-events as-of
patch-api change-feed mcp validation-practice
use-first-visit use-graphs-page use-top-bar use-map-navigate use-keyboard use-add-link use-popup use-remove-save
use-build-ontology use-views use-views-save use-big-graphs
use-assistant-open use-assistant-ask use-assistant-history use-changesets use-learning use-settings
use-run-docker use-config use-operate use-tokens use-connect-patch use-connect-validate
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


# topic → the screen its picture shows (public/img/guide/<loc>/<scene>.png —
# the app's own static images, served as img/guide/…; topics on one screen
# share the file), written by shots-courses.js
IMG = os.path.join(HERE, "..", "..", "public", "img", "guide")
_shots = os.path.join(HERE, "shots.json")
SHOTS = json.load(open(_shots)) if os.path.isfile(_shots) else {}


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
        shot = SHOTS.get(i)
        if shot and os.path.isfile(os.path.join(IMG, loc, shot + ".png")):
            o["media-ref"] = f"img/guide/{loc}/{shot}.png"
        ev("object-added", object=o)
        if t.get("example"):
            x = f"o-{P}-{i}-x"
            ev("object-added", object={"id": x, "concept-id": i, "kind": ":worked-example", "level": ":apprentice",
                                       "locale": loc, "origin": ":authored", "text": t["example"][loc],
                                       "grounded-in": t["source"]})
            ev("edge-accepted", edge={"from": x, "to": o["id"], "type": ":example-of", "provenance": ":authored"})
    for t in topics:
        for n, it in enumerate(t["items"], 1):
            stem, opts, key = it[loc]
            iid = f"i-{P}-{t['id']}-{n}"
            ev("item-added", item={"id": iid, "primary-concept-id": t["id"], "level": ":apprentice",
                                   "kind": ":single-choice", "locale": loc,
                                   "spec": {"stem": stem, "options": opts, "key": key}})
            ev("item-accepted", id=iid)
    n = len(topics)
    ev("course-published", course={"id": COURSE["id"], "title": COURSE["title"][loc],
                                   "targets": [[t["id"], ":apprentice"] for t in topics],
                                   "locale": loc, "pass-threshold": 80, "part": ":part-of",
                                   "diagnostic-items": min(n, 24), "final-items": min(2 * n, 36)})
    return bind_first(events)


def main():
    parted = topics_of()
    topics = [t for _, t in parted]
    check_topics(topics)
    acyclic(topics)
    out = {loc: build(loc, parted) for loc in LOCS}
    ids = [[e["ev/id"] for e in out[l]] for l in LOCS]
    assert ids[0] == ids[1] == ids[2], "locale ev/id sequences diverged"
    for loc in LOCS:
        with open(os.path.join(HERE, f"{DEMO}.{loc}.edn"), "w") as f:
            f.write(f";; Demo course — {COURSE['title']['en']}. GENERATED by build_courses.py.\n")
            for e in out[loc]:
                f.write(edn(e) + "\n")
    imgs = sum(1 for e in out["en"] for op in e["ops"] if len(op) > 2 and isinstance(op[2], dict) and "media-ref" in op[2])
    print(f"{DEMO}.{{ru,de,en}}.edn: {len(out['ru'])} events each, {len(topics)} topics in {len(PARTS)} parts, "
          f"{sum(len(t['items']) for t in topics)} questions, {imgs} images")


if __name__ == "__main__":
    if len(sys.argv) > 2 and sys.argv[1] == "--check-part":
        part = importlib.import_module(sys.argv[2]).TOPICS
        check_topics(part, PLANNED)
        print(f"{sys.argv[2]}: {len(part)} topics OK")
    else:
        main()
