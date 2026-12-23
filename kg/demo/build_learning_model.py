#!/usr/bin/env python3
"""Builds kg/demo/learning-model.{ru,de,en}.edn — «Обучение» (Learning), the
STARTER MODEL every server seeds (urn:loretile:demo:learning-model, read-only,
seeded even with demos off: courses and the graphs written before models
existed bind to it). An ordinary typed ontology graph: five kinds of topic
(Fact, Concept, Procedure, Principle, Judgment) implementing LearningTopic,
two supporting types (Section, Misconception) and the relations a course
reads — `requires` (its order by default) and `part-of` (its parts).

Not in the model on purpose: difficulty, study time, a Bloom level (the
engine holds them per course and item), examples and exercises (material and
questions, attached to any node by the engine).

Same conventions as build_platform.py: every translatable string next to its
Russian original, the same ids in every locale. Regenerate:
python3 kg/demo/build_learning_model.py"""
from build_platform import L, LOCS, edn, localize, tr

T0 = 1757100000000


def fields(loc, spec):
    return {n: {**d, "description": tr(words, n)[loc]} for n, (d, words) in spec.items()}


TOPIC_FIELDS = {
    "aliases": ({"value": "list", "items": {"value": "phrase"}, "distinct": True, "max": 20},
                L("Другие названия", "Also called", "Auch genannt")),
    "outcome": ({"value": "statement"}, L("Учащийся сможет…", "The learner can…", "Lernziel")),
}

# (id, kind, title, definition, properties(loc))
TYPES = [
    ("phrase", ":value-type", L("Фраза", "Phrase", "Phrase"),
     L("Короткое название в одну строку.", "A short name on one line.", "Ein kurzer Name in einer Zeile."),
     lambda loc: {"base": "text", "min": 1, "max": 120, "pattern": "^[^\\n]+$",
                  "example": tr(L("Оператор GROUP BY", "GROUP BY clause", "GROUP-BY-Klausel"), "phrase")[loc]}),
    ("statement", ":value-type", L("Утверждение", "Statement", "Aussage"),
     L("Одно-два предложения.", "One sentence or two.", "Ein oder zwei Sätze."),
     lambda loc: {"base": "text", "min": 1, "max": 400,
                  "example": tr(L("Сортировать ORDER BY до LIMIT.", "Sort with ORDER BY before LIMIT.",
                                  "Mit ORDER BY vor LIMIT sortieren."), "statement")[loc]}),
    ("LearningTopic", ":interface", L("Тема", "Learning topic", "Lernthema"),
     L("Одна небольшая вещь, которую учащийся может освоить; не справиться с ней можно по одной причине.",
       "One small thing a learner can master, failable for one reason.",
       "Eine kleine Sache, die ein Lernender beherrschen kann; scheitern kann man daran aus einem Grund."),
     lambda loc: {"fields": fields(loc, TOPIC_FIELDS)}),
    ("Fact", None, L("Факт", "Fact", "Fakt"),
     L("Нечто конкретное, что так и есть (имя, число, дата, единичная связь); запоминается, а не выводится.",
       "Something specific that is so (a name, number, date, one-off association); remembered, not derived.",
       "Etwas Bestimmtes, das so ist (ein Name, eine Zahl, ein Datum, eine einmalige Zuordnung); gemerkt, nicht hergeleitet."),
     None),
    ("Concept", None, L("Понятие", "Concept", "Begriff"),
     L("Вид вещей: узнаётся по определяющим признакам и по тому, как отличить примеры от не-примеров.",
       "A kind of thing, known by its defining features and by telling examples from non-examples.",
       "Eine Art von Dingen, erkannt an ihren bestimmenden Merkmalen und daran, Beispiele von Nicht-Beispielen zu unterscheiden."),
     None),
    ("Procedure", None, L("Процедура", "Procedure", "Verfahren"),
     L("Как что-то сделать: шаги, которые каждый раз одинаково приводят к результату.",
       "How to do something: steps that reach a result the same way each time.",
       "Wie man etwas tut: Schritte, die jedes Mal auf dieselbe Weise zum Ergebnis führen."),
     lambda loc: {"fields": fields(loc, {
         "steps": ({"value": "list", "items": {"value": "statement"}, "min": 2, "max": 30},
                   L("Шаги", "Steps", "Schritte"))})}),
    ("Principle", None, L("Принцип", "Principle", "Prinzip"),
     L("Почему или что происходит: причина и следствие, закон, как идёт процесс (когда … то … потому что …).",
       "Why or what happens: cause and effect, a law, how a process unfolds (when … then … because …).",
       "Warum oder was geschieht: Ursache und Wirkung, ein Gesetz, wie ein Prozess abläuft (wenn … dann … weil …)."),
     None),
    ("Judgment", None, L("Решение в ситуации", "Judgment", "Urteil"),
     L("Решить хорошо там, где нет готового правила: критерии, случаи, практические правила.",
       "Deciding well where no fixed rule settles it: criteria, cases, rules of thumb.",
       "Gut entscheiden, wo keine feste Regel es klärt: Kriterien, Fälle, Faustregeln."),
     lambda loc: {"fields": fields(loc, {
         "criteria": ({"value": "list", "items": {"value": "statement"}, "min": 1, "max": 12, "distinct": True},
                      L("Что учитывать", "What to weigh", "Was abzuwägen ist"))})}),
    ("Section", None, L("Раздел", "Section", "Abschnitt"),
     L("Глава или модуль: группирует темы для навигации и частей курса; сам не изучается.",
       "A chapter or module grouping topics for navigation and a course's parts; not learned itself.",
       "Ein Kapitel oder Modul, das Themen für die Navigation und die Teile eines Kurses gruppiert; wird selbst nicht gelernt."),
     None),
    ("Misconception", None, L("Заблуждение", "Misconception", "Fehlvorstellung"),
     L("Типичное неверное убеждение. Название — само убеждение словами учащегося; определение — почему оно неверно и как правильно.",
       "A typical wrong belief. Title: the belief in the learner's words. Definition: why it is wrong and what is right.",
       "Eine typische falsche Annahme. Titel: die Annahme in den Worten des Lernenden. Definition: warum sie falsch ist und was richtig ist."),
     None),
]

TOPICS = ["Fact", "Concept", "Procedure", "Principle", "Judgment"]

# (from, relation, to, label, inverse, flags, description, link rules)
REQ = (L("требует", "requires", "setzt voraus"), L("открывает", "unlocks", "ermöglicht"))
PART = (L("часть", "part of", "Teil von"), L("содержит", "contains", "enthält"))
PART_D = L("A → B: A — составная часть B. Только группировка, не предпосылка.",
           "A → B: A is a component of B. Grouping only, not a prerequisite.",
           "A → B: A ist ein Bestandteil von B. Nur Gruppierung, keine Voraussetzung.")
RELATIONS = [
    *[(t, "implements", "LearningTopic", None, None, {}, None, None) for t in TOPICS],
    ("LearningTopic", "requires", "LearningTopic", *REQ, {":ordering?": True, ":acyclic?": True},
     L("A → B: A нельзя изучить раньше B; B — предпосылка A.",
       "A → B: A cannot be learned before B; B is a prerequisite of A.",
       "A → B: A kann nicht vor B gelernt werden; B ist eine Voraussetzung von A."), None),
    ("LearningTopic", "part-of", "LearningTopic", *PART, {":acyclic?": True}, PART_D, None),
    ("LearningTopic", "part-of", "Section", *PART, {":acyclic?": True}, PART_D, {"max": 1}),
    ("Section", "part-of", "Section", *PART, {":acyclic?": True}, PART_D, {"max": 1}),
    ("LearningTopic", "generalizes", "LearningTopic", L("обобщает", "generalizes", "verallgemeinert"),
     L("частный случай", "specializes", "spezialisiert"), {":acyclic?": True},
     L("A → B: A — общий случай, B — его частный случай.", "A → B: A is the general case, B a special case of it.",
       "A → B: A ist der allgemeine Fall, B ein Sonderfall davon."), None),
    ("LearningTopic", "is-confused-with", "LearningTopic", L("путают с", "confused with", "wird verwechselt mit"),
     L("путают с", "confused with", "wird verwechselt mit"), {":symmetric?": True},
     L("A ↔ B: учащиеся принимают одно за другое; учить и повторять их порознь, сравнивая.",
       "A ↔ B: learners mistake one for the other; teach and review them apart, contrast them.",
       "A ↔ B: Lernende verwechseln das eine mit dem anderen; getrennt lehren und wiederholen, gegenüberstellen."), None),
    ("LearningTopic", "see-also", "LearningTopic", L("см. также", "see also", "siehe auch"),
     L("см. также", "see also", "siehe auch"), {":symmetric?": True},
     L("A ↔ B: связаны, без порядка и без зависимости.", "A ↔ B: related, no order and no dependency.",
       "A ↔ B: verwandt, ohne Reihenfolge und ohne Abhängigkeit."), None),
    ("Misconception", "misconception-of", "LearningTopic", L("заблуждение о", "misconception about", "Fehlvorstellung zu"),
     L("заблуждение", "has misconception", "hat Fehlvorstellung"), {},
     L("M → A: кто верит в M, ошибается в A.", "M → A: learners who hold M get A wrong.",
       "M → A: Wer M glaubt, liegt bei A falsch."), {"min": 1}),
]


def model(loc):
    events = []

    def ev(*ops):
        events.append({":ev/id": f"lrm-{len(events):03d}", ":ev/ns": "demo", ":ev/actor": "demo-author",
                       ":ev/ts": T0 + len(events) * 60000, ":ev/type": ":change", ":ops": list(ops)})

    ev([":graph-set", {":ontology": "ontology", ":title": tr(L("Обучение", "Learning", "Lernen"), "title")[loc]}])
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
        with open(__file__.replace("build_learning_model.py", f"learning-model.{loc}.edn"), "w") as f:
            f.write(";; Demo graph — «Обучение», the starter learning model (an ontology). GENERATED by build_learning_model.py.\n")
            for e in out[loc]:
                f.write(edn(e) + "\n")
    print(f"learning-model.{{ru,de,en}}.edn: {len(out['ru'])} events, {len(TYPES)} nodes, {len(RELATIONS)} edges")
