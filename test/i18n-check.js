// Every string the UI asks for must exist, in every language (kintale gate).
// A missing key does not crash — `t` falls back to (str k) — so the screen
// would quietly show «:ui/foo» to a user. Text analysis catches it:
//   1. every :ui/… / :chat/… keyword handed to t / tn is in the dictionary;
//   2. every entry carries ru, de AND en;
//   3. no entry is defined twice (the later one silently wins);
//   4. no Cyrillic string literal is left in ui.cljs / chat.cljs outside the
//      LLM prompts (marked ;; i18n-ignore on the line before);
//   5. no string tells where a graph is kept (novice walk 2026-12-05: «this
//      device» — everything lives on the server, and that is never the
//      person's concern), but the operator's own few.
const fs = require('fs');
const path = require('path');
const SRC = path.join(__dirname, '..', 'src', 'loretile');
const read = (f) => fs.readFileSync(path.join(SRC, f), 'utf8');

let fail = 0;
const check = (ok, msg) => { console.log(ok ? '  ok  ' : '  FAIL', msg); if (!ok) fail = 1; };

const entries = new Map();
for (const f of ['i18n_ui.cljs', 'i18n_chat.cljs']) {
  const src = read(f);
  const start = src.indexOf('(def strings');
  for (const m of src.slice(start).matchAll(/(:[a-z]+\/[a-z0-9?!*<>=+-]+)\s*\{/g)) {
    const key = m[1];
    let depth = 0, end = -1;
    const from = start + m.index + m[0].length - 1;
    for (let i = from; i < src.length; i++) {
      if (src[i] === '{') depth++;
      else if (src[i] === '}') { depth--; if (!depth) { end = i; break; } }
    }
    const body = src.slice(from, end + 1);
    const langs = new Set([...body.matchAll(/:(ru|de|en)\s+"/g)].map((x) => x[1]));
    const prev = entries.get(key);
    entries.set(key, { langs, count: (prev ? prev.count : 0) + 1, body });
  }
}
check(entries.size > 0, `dictionary parsed: ${entries.size} entries`);
const dupes = [...entries].filter(([, v]) => v.count > 1).map(([k]) => k);
check(dupes.length === 0, `no duplicate entries${dupes.length ? ': ' + dupes.join(', ') : ''}`);
const half = [...entries].filter(([, v]) => v.langs.size < 3).map(([k]) => k);
check(half.length === 0, `every entry has ru+de+en${half.length ? ' — missing: ' + half.join(', ') : ''}`);

// the operator's own strings may name the server, never a device: none allowed here
const whereAllowed = new Set([]);
const where = [...entries].filter(([k, v]) => !whereAllowed.has(k) && /устройств|device|Gerät/i.test(v.body)).map(([k]) => k);
check(where.length === 0, `no string says «this device»${where.length ? ': ' + where.join(', ') : ''}`);

// 6. plain words (novice walk 2026-12-05, glossary in wiki/Code.md § Words): the
//    UI says «формат значения»; «интерфейс» is the product's own word again
//    (Denis 2026-12-19: «get back interfaces on ui»); a term a user meets in
//    the docs stays only in brackets after the plain one, in the allowed keys;
//    the courses walk (2026-12-06): no «пререквизит», «учебный объект», «cloze»
//    (de/en alike), and the assistant is «Ассистент» — never a tutor or helper;
//    2026-12-09: no «токен» / token — the daily limit counts «единицы текста»
const jargon = /движок|Engine\b|grounded-in|grounded in|тип(а|ы|ов)? значени|компетенци|Kompetenzfrage|competency|порядок слоёв|Schichtordnung|layer order|токен|\bTokens?\b|пререквизит|учебн[а-я]* объект|Lernobjekt|learning object|cloze|prerequisite|репетитор|\bTutor|Helfer|\bhelper\b/i;
const jargonAllowed = new Set([':ui/interfaces', ':ui/value-types', ':ui/cqs', ':ui/onto-id-hint']);
const jargonHits = [...entries].filter(([k, v]) => !jargonAllowed.has(k) && jargon.test(v.body.replace(/\{[a-z-]+\}/g, ""))).map(([k]) => k);
check(jargonHits.length === 0, `no jargon in user-facing strings${jargonHits.length ? ': ' + jargonHits.join(', ') : ''}`);

// 7. the ontology is «онтология» / Ontologie / ontology in everything a person
//    reads (Denis 2026-12-19); «модель» / Modell / model names only the AI
//    model — «ИИ-модель» / KI-Modell / AI model — in the keys listed here
const aiModel = new Set([':ui/budget-unrecorded', ':learn/tutor-nokey', ':guide/nokey', ':chat/doc-truncated', ':chat/model-prefix', ':chat/reply-not-json', ':chat/gaps-lead', ':chat/probe-pitfalls', ':chat/cmd-help-head', ':ui/palette-model', ':chat/cmd-model', ':chat/arg-model', ':chat/model-set', ':chat/model-auto-set', ':chat/model-gone', ':chat/model-none', ':chat/model-this', ':chat/traj-total-calls', ':chat/traj-kind-model', ':chat/traj-model', ':ui/traj-kind-model']);
const modelHits = [...entries].filter(([k, v]) => !aiModel.has(k) && /модел|model/i.test(v.body.replace(/\{[a-z-]+\}/g, ''))).map(([k]) => k);
check(modelHits.length === 0, `the ontology is never called a model${modelHits.length ? ': ' + modelHits.join(', ') : ''}`);

// 9. a counted word follows its number (2026-12-25: «tried again 1 times», «in 1
//    ontologies»): «{n} {n|time|times}» — one|many in de and en, one|few|many in
//    ru (i18n/counted) — or a set of keys -1 / -2 / -5 read by i18n/tn. A bare
//    «{n} nodes» only where the number is never 1: the keys listed here
{
  const text = (b, l) => ((b.match(new RegExp(`:${l}\\s+"((?:[^"\\\\]|\\\\.)*)"`)) || [])[1] || '');
  const never1 = new Set([':ui/kpi-days', ':ui/kpi-in-period', ':ui/kpi-truncated', ':ui/kpi-conformance-capped', ':learn/ex-more',
    ':ui/hood-note', ':ui/hood-note-data', ':ui/view-truncated', ':ui/view-truncated-data', ':ui/query-table-more', ':q/too-long', ':q/too-many-parts', ':q/too-many-words', ':q/too-many-conditions', ':q/long-word', ':q/long-pattern', ':q/range-max',
    ':chat/extent-first', ':chat/run-why-token-limit',
    // no counted noun: «{n} in this view», «part {a} was …», «the limit of {a} was …»
    ':ui/review-all', ':chat/run-why-retries', ':chat/run-why-cap-day-ended']);
  const bare = /\{(?:n|m|t|r|q|c|k|x|i|a|d|v|l|p|bad|docs|parts|max|unlinked)\} (?:[a-z]+ )?[a-z]+(?:[^s\W]s|ies)\b/;
  const plain = [...entries].filter(([k, v]) => !/-(1|2|5|n|few|many)$/.test(k) && !never1.has(k) && bare.test(text(v.body, 'en'))).map(([k]) => k);
  check(plain.length === 0, `a counted word follows its number${plain.length ? ': ' + plain.join(', ') : ''}`);
  const bad = [...entries].filter(([, v]) => ['ru', 'de', 'en'].some((l) => [...text(v.body, l).matchAll(/\{(\w+)\|([^{}]*)\}/g)]
    .some((m) => m[2].split('|').length !== (l === 'ru' ? 3 : 2) || !text(v.body, l).includes(`{${m[1]}}`)))).map(([k]) => k);
  check(bad.length === 0, `its forms are all there: one|few|many in ru, one|many in de and en${bad.length ? ' — not so: ' + bad.join(', ') : ''}`);
}

const used = new Set();
const cyr = [];
for (const f of ['ui.cljs', 'chat.cljs', 'learn.cljs', 'tour.cljs', 'fold.cljc', 'session.cljs', 'store.cljs', 'llm.cljs', 'guide.cljs', 'tools.cljs', 'tool_defs.cljs', 'tool_specs.cljc', 'conversations.cljs', 'filters.cljs', 'home.cljs', 'kpi.cljs', 'trajectory.cljs']) {
  const src = read(f);
  for (const m of src.matchAll(/\((?:i18n\/)?tn?\s+(:[a-z]+\/[a-z0-9?!*<>=+-]+)/g)) used.add(m[1]);
  for (const m of src.matchAll(/\(pop\*\s+"[^"]*"\s+(:[a-z]+\/[a-z0-9?!*<>=+-]+)\s+(:[a-z]+\/[a-z0-9?!*<>=+-]+)(?:\s+[^\s()]+)?\)/g)) { used.add(m[1]); used.add(m[2]); }
  // i18n/tk: the kind first — a symbol or a call — then the key (its -data/-onto variants are optional)
  for (const m of src.matchAll(/\((?:i18n\/)?tk\s+(?:\([^()]*(?:\([^()]*\)[^()]*)*\)|[^\s()]+)\s+(?:\(if\s+\S+\s+(:[a-z]+\/[a-z0-9?!*<>=+-]+)\s+)?(:[a-z]+\/[a-z0-9?!*<>=+-]+)/g)) { if (m[1]) used.add(m[1]); used.add(m[2]); }
  for (const m of src.matchAll(/\[(:[a-z]+\/[a-z0-9?!*<>=+-]+)\s+(:[a-z]+\/[a-z0-9?!*<>=+-]+)(?:\s+(:[a-z]+\/[a-z0-9?!*<>=+-]+))?\]/g)) {
    for (const k of m.slice(1)) if (k) used.add(k);
  }
  const lines = src.split('\n');
  lines.forEach((line, i) => {
    if (/"[^"]*[А-Яа-яЁё][^"]*"/.test(line) && !/i18n-ignore/.test(lines[i - 1] || '') && !/i18n-ignore/.test(line)) cyr.push(`${f}:${i + 1}`);
  });
}
// 8. a query's problems are worded by a key made at run time (filters/problem-text):
//    every key of query.cljc's `messages` table needs its :q/<key> in ru, de and en
{
  const q = read('query.cljc');
  const table = q.slice(q.indexOf('(def messages'), q.indexOf('(defn- problem'));
  const qkeys = [...table.matchAll(/^\s+\{?:([a-z-]+)\s+"/gm)].map((m) => `:q/${m[1]}`);
  const qmissing = qkeys.filter((k) => !entries.has(k) || entries.get(k).langs.size < 3);
  check(qkeys.length > 0 && qmissing.length === 0, `every query problem is worded in ru+de+en (${qkeys.length} keys)${qmissing.length ? ' — missing: ' + qmissing.join(', ') : ''}`);
}

const missing = [...used].filter((k) => !entries.has(k));
check(missing.length === 0, `every key the UI uses exists (${used.size} used)${missing.length ? ' — missing: ' + missing.join(', ') : ''}`);
check(cyr.length === 0, `no stray Russian literals in ui/chat${cyr.length ? ' — ' + cyr.slice(0, 8).join(', ') + (cyr.length > 8 ? ` +${cyr.length - 8}` : '') : ''}`);

console.log(fail ? 'I18N CHECK FAILED' : 'I18N CHECK PASSED');
process.exit(fail);
