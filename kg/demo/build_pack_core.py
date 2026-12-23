#!/usr/bin/env python3
"""Builds kg/demo/pack-core.{ru,de,en}.edn — «Core», the first shipped PACK
(wiki/Ontology-Includes.md § 2.6, slice 5): urn:loretile:pack:core, a small
standard core of interfaces every ontology wants — an owner, a criticality,
a version, a lifecycle, a link to documentation — that an ontology INCLUDES
(«Includes» on its ontology page) and its own types implement: `core/Owned`,
`core/Rated` … Seeded on every server, read-only, its version published at
seed from :pack-version; a change to it is a new version (grow by adding:
a removal or a tightened field takes a new major).

What the demo models repeat, made one shared declaration: «Business»'s Rated
(criticality), the platform's Owned (owned by one team) and its semver.
Interfaces and value types only — a pack is includable, not bindable.

Same conventions as build_platform.py: every translatable string next to its
Russian original, the same ids in every locale. Regenerate:
python3 kg/demo/build_pack_core.py"""
from build_platform import L, LOCS, edn, localize, log, tr

T0 = 1757200000000
VERSION = "1.1.0"   # 1.1.0: every text in every language (:i18n, a declaration's description per language)

CRITICALITY = {"high": L("Высокая", "High", "Hoch"),
               "medium": L("Средняя", "Medium", "Mittel"),
               "low": L("Низкая", "Low", "Niedrig")}
LIFECYCLE = {"planned": L("Запланировано", "Planned", "Geplant"),
             "active": L("Действует", "Active", "Aktiv"),
             "retired": L("Выведено", "Retired", "Stillgelegt")}


def field(loc, words, **decl):
    return {**decl, "description": tr(words, str(decl))[loc]}


# (id, kind, title, definition, properties(loc))
DECLS = [
    ("semver", ":value-type", L("Номер версии", "Version number", "Versionsnummer"),
     L("Номер версии x.y.z.", "A version number x.y.z.", "Eine Versionsnummer x.y.z."),
     lambda loc: {"base": "text", "pattern": "^[0-9]{1,4}[.][0-9]{1,4}[.][0-9]{1,4}$", "example": "1.4.2"}),
    ("url", ":value-type", L("Адрес", "Web address", "Webadresse"),
     L("Адрес страницы в сети.", "The address of a web page.", "Die Adresse einer Webseite."),
     lambda loc: {"base": "text", "pattern": "^https?://\\S+$", "example": "https://example.com/docs"}),
    ("Party", ":interface", L("Сторона", "Party", "Partei"),
     L("Тот, кто может чем-то владеть и за это отвечать: команда, отдел, человек.",
       "Someone who can own something and answer for it: a team, a department, a person.",
       "Jemand, dem etwas gehören und der dafür einstehen kann: ein Team, eine Abteilung, eine Person."),
     lambda loc: {}),
    ("Owned", ":interface", L("С владельцем", "Owned", "Mit Eigentümer"),
     L("То, за что отвечает ровно одна сторона.", "Something exactly one party answers for.",
       "Etwas, für das genau eine Partei einsteht."),
     lambda loc: {}),
    ("Rated", ":interface", L("Оценивается по критичности", "Rated for criticality", "Nach Kritikalität bewertet"),
     L("То, чей сбой бьёт по делу настолько, что это стоит знать.",
       "Something whose failure hurts enough to be worth knowing.",
       "Etwas, dessen Ausfall so schadet, dass man es wissen sollte."),
     lambda loc: {"fields": {"criticality": field(loc, L("Насколько плохо, если это остановится", "How bad it is when this stops",
                                                         "Wie schlimm es ist, wenn das stillsteht"),
                                                  value="text", enum=list(CRITICALITY), labels=CRITICALITY)}}),
    ("Versioned", ":interface", L("С версией", "Versioned", "Versioniert"),
     L("То, что выходит версиями.", "Something released in versions.", "Etwas, das in Versionen erscheint."),
     lambda loc: {"fields": {"version": field(loc, L("Текущая версия", "The current version", "Die aktuelle Version"),
                                              value="semver")}}),
    ("Lifecycled", ":interface", L("С жизненным циклом", "Has a lifecycle", "Mit Lebenszyklus"),
     L("То, что планируют, используют и однажды выводят.", "Something planned, used and one day retired.",
       "Etwas, das geplant, genutzt und eines Tages stillgelegt wird."),
     lambda loc: {"fields": {"lifecycle": field(loc, L("Где оно сейчас", "Where it stands now", "Wo es gerade steht"),
                                                value="text", enum=list(LIFECYCLE), labels=LIFECYCLE)}}),
    ("Documented", ":interface", L("С документацией", "Documented", "Dokumentiert"),
     L("То, о чём есть страница с подробностями.", "Something with a page that tells more.",
       "Etwas, zu dem es eine Seite mit Einzelheiten gibt."),
     lambda loc: {"fields": {"docs": field(loc, L("Где прочитать подробнее", "Where to read more", "Wo man mehr liest"),
                                           value="url")}}),
]

# (from, relation, to, label, inverse, description, link rules)
RELATIONS = [
    ("Owned", "owned-by", "Party", L("принадлежит", "owned by", "gehört zu"), L("владеет", "owns", "besitzt"),
     L("A → B: за A отвечает сторона B.", "A → B: party B answers for A.", "A → B: Partei B steht für A ein."), {"max": 1}),
]


def pack(loc):
    events, ev = log("pkc", T0)
    ev([":graph-set", {":ontology": "ontology", ":title": tr(L("Основа", "Core", "Basis"), "title")[loc],
                       ":prefix": "core", ":pack-version": VERSION}])
    for did, kind, title, definition, props in DECLS:
        n = {":kind": kind, ":status": ":accepted", ":title": tr(title, did)[loc], ":definition": tr(definition, did)[loc]}
        p = props(loc)
        if p:
            n[":properties"] = p
        ev([":node-set", did, n])
    for f, rel, to, label, inverse, desc, rules in RELATIONS:
        e = {":status": ":accepted", ":label": tr(label, rel)[loc], ":inverse": tr(inverse, rel)[loc],
             ":description": tr(desc, rel)[loc]}
        if rules:
            e[":properties"] = rules
        ev([":edge-set", f, ":" + rel, to, e])
    return events


if __name__ == "__main__":
    out = localize({loc: pack(loc) for loc in LOCS})
    for loc in LOCS:
        evs = out[loc]
        with open(__file__.replace("build_pack_core.py", f"pack-core.{loc}.edn"), "w") as f:
            f.write(f";; Shipped pack «Core» {VERSION} (urn:loretile:pack:core), interfaces every ontology wants. GENERATED by build_pack_core.py.\n")
            for e in evs:
                f.write(edn(e) + "\n")
    print(f"pack-core.{{ru,de,en}}.edn: {len(evs)} events, {len(DECLS)} declarations, {len(RELATIONS)} relations, version {VERSION}")
