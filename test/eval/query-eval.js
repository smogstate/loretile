// How well the in-app assistant writes the graph query language (wiki/Views.md
// § Queries, § Filters) — with the REAL model, not a check's fake. Not a check
// (not in `make checks`): it spends tokens. Each case is a request a person
// makes in the chat on the platform demo; what the assistant leaves — a view
// on the map (a query, or other view tools), a table, or a filter card — is
// run and compared with a GOLD query's answer: scored by what it finds, never
// by its wording.
//
// Usage:
//   node test/eval/query-eval.js --gold          the gold queries run (no model): each must answer
//   node test/eval/query-eval.js --answers FILE   score answers written outside the app (a model handed
//     the same prompt, reference and ontology): [{id, tool, text}] → the same scores, the refusals named
//   LLM_URL=… LLM_MODEL=… LLM_SHAPE=anthropic|openai LLM_TOKEN=… node test/eval/query-eval.js [case-id …]
//     (the server's own settings, from the environment — docs/installation.md; a token
//      provider file works too: LLM_TOKEN_PROVIDER_FILE=…)
// Writes out/eval/query-eval.json and prints a table: exact, gold within the answer,
// overlap (Jaccard), model rounds, the query or tools it used.
const fs = require('fs');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp } = require('../lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const G = 'urn:loretile:demo:platform';
const CASES = [
  { id: 'pay-calls', ask: 'Покажи сервисы команды платежей и что они вызывают', kind: 'view',
    gold: "MATCH (s:Service)-[:core/owned-by]->(:Team {id: 'team-payments'}) MATCH (s)-[:calls]->(x) RETURN s, x" },
  { id: 'per-team', ask: 'Сколько сервисов у каждой команды?', kind: 'table',
    gold: "MATCH (s:Service)-[:core/owned-by]->(t:Team) RETURN t, count(*)" },
  { id: 'critical-go', ask: 'Критичные сервисы на Go', kind: 'view',
    gold: "MATCH (s:Service) WHERE s.tier = 'critical' AND s.language = 'go' RETURN s" },
  { id: 'unread-stores', ask: 'Какие хранилища никто не читает?', kind: 'view',
    gold: "MATCH (st:Store) WHERE NOT EXISTS { (st)<-[:reads]-() } RETURN st" },
  { id: 'publishers', ask: 'Show the services that publish to a queue, with the queues', kind: 'view',
    gold: "MATCH (s:Service)-[:publishes]->(q:Queue) RETURN s, q" },
  { id: 'f-experimental', ask: 'Сделай фильтр: экспериментальные сервисы', kind: 'filter',
    gold: "type = Service and tier = 'experimental'" },
  { id: 'per-language', ask: 'Сколько сервисов на каждом языке?', kind: 'table',
    gold: "MATCH (s:Service) RETURN s.language, count(*)" },
  { id: 'releases', ask: 'Что выпускают релизы?', kind: 'view',
    gold: "MATCH (r:Release)-[:ships]->(s) RETURN r, s" },
  { id: 'checkout-deps', ask: 'Everything the checkout API depends on, up to three calls away', kind: 'view',
    gold: "MATCH (a {id: 'checkout-api'})-[:calls*1..3]->(b) RETURN a, b" },
  { id: 'relational-writers', ask: 'Сервисы, которые пишут в реляционные хранилища', kind: 'view',
    gold: "MATCH (s:Service)-[:writes]->(st:Store {engine: 'relational'}) RETURN s, st" },
  { id: 'f-pii', ask: 'Нужен фильтр: хранилища с персональными данными', kind: 'filter',
    gold: "type = Store and pii" },
  { id: 'per-engine', ask: 'Сколько хранилищ каждого движка?', kind: 'table',
    gold: "MATCH (st:Store) RETURN st.engine, count(*)" },
  { id: 'f-critical-payments', ask: 'Make a filter for critical services owned by the payments team', kind: 'filter',
    gold: "type = Service and tier = 'critical' and EXISTS { (n)-[:core/owned-by]->(:Team {id: 'team-payments'}) }" },
  { id: 'callers-of-payment', ask: 'Какие сервисы вызывают платёжный сервис?', kind: 'view',
    gold: "MATCH (s)-[:calls]->(p {id: 'payment-service'}) RETURN s, p" },
  { id: 'queues-consumers', ask: 'Очереди и кто их читает', kind: 'view',
    gold: "MATCH (q:Queue)<-[:consumes]-(s) RETURN q, s" },
  { id: 'per-tier', ask: 'How many services are there per tier?', kind: 'table',
    gold: "MATCH (s:Service) RETURN s.tier, count(*)" },
  { id: 'kotlin-java', ask: 'Сервисы на Kotlin или Java', kind: 'view',
    gold: "MATCH (s:Service) WHERE s.language IN ['kotlin', 'java'] RETURN s" },
  { id: 'gateway-to-payment', ask: 'Как входной шлюз связан с платёжным сервисом?', kind: 'view',
    gold: "MATCH p = (a {id: 'edge-gateway'})-[:calls*1..4]->(b {id: 'payment-service'}) RETURN p" },
  { id: 'never-called', ask: 'Сервисы, которые никто не вызывает', kind: 'view',
    gold: "MATCH (s:Service) WHERE NOT EXISTS { (s)<-[:calls]-() } RETURN s" },
  { id: 'f-go-or-rust', ask: 'Фильтр: сервисы на Go или Rust', kind: 'filter',
    gold: "type = Service and language in ('go', 'rust')" },
];

const asSet = (xs) => new Set(xs);
const jaccard = (a, b) => { const A = asSet(a), B = asSet(b); const i = [...A].filter((x) => B.has(x)).length; const u = new Set([...A, ...B]).size; return u ? i / u : 1; };
const within = (gold, got) => { const B = asSet(got); return gold.every((x) => B.has(x)); };
// a table compared by its rows' VALUES, column names aside, as a multiset;
// a node cell by its title: «RETURN t, count(*)» and «RETURN t.title, count(*)» answer the same
const rowKeys = (t) => (t ? t.rows.map((r) => JSON.stringify(r.map((c) => (c && typeof c === 'object' ? (c.title ?? c.id) : c)))).sort() : []);

(async () => {
  const goldOnly = process.argv.includes('--gold');
  const ai = process.argv.indexOf('--answers');
  const only = process.argv.slice(2).filter((a, i) => !a.startsWith('--') && !(ai >= 0 && i + 2 === ai + 1));
  const cases = only.length ? CASES.filter((c) => only.includes(c.id)) : CASES;
  if (!goldOnly && ai < 0 && !process.env.LLM_URL) { console.error('Set LLM_URL, LLM_MODEL, LLM_SHAPE and LLM_TOKEN (or LLM_TOKEN_PROVIDER_FILE) — or run --gold.'); process.exit(2); }
  const app = await startApp({ demos: true });
  const run = async (step) => JSON.parse(await (await app.op('scene', { graph: G, recipe: [step] })).text()).scene;
  const answerOf = async (kind, text) => {
    const s = await run(kind === 'filter' ? { step: 'filter', where: text } : { step: 'query', text });
    const st = s.steps[0];
    return { ids: s.ids, table: st.table, problems: st.problems };
  };
  const golds = {};
  for (const c of cases) {
    const a = await answerOf(c.kind, c.gold);
    golds[c.id] = a;
    const n = c.kind === 'table' ? (a.table ? a.table.rows.length : 0) : a.ids.length;
    if (goldOnly) console.log(`${a.problems ? 'BROKEN' : n ? 'ok    ' : 'EMPTY '} ${c.id.padEnd(22)} ${n} ${a.problems ? a.problems.join('; ') : ''}`);
  }
  if (goldOnly) { await app.stop(); return; }

  // --answers FILE: score written answers [{id, tool: "view-query"|"filter-propose"|"none", text}] — a model run
  // outside the app (e.g. a cheap model handed the same prompt, reference and ontology); no browser
  if (ai > 0) {
    const answers = JSON.parse(fs.readFileSync(process.argv[ai + 1], 'utf8'));
    const out = [];
    for (const c of cases) {
      const w = answers.find((x) => x.id === c.id) || { tool: 'none' };
      const kind = w.tool === 'filter-propose' ? 'filter' : 'query';
      const a = w.tool === 'none' || !w.text ? { ids: [], problems: ['no answer'] } : await answerOf(kind, w.text);
      const gold = golds[c.id];
      const r = { id: c.id, kind: c.kind, tool: w.tool, text: w.text, problems: a.problems || null };
      if (c.kind === 'table') {
        const A = rowKeys(gold.table), B = rowKeys(a.table);
        Object.assign(r, { exact: !a.problems && JSON.stringify(A) === JSON.stringify(B), within: !a.problems && A.every((x) => B.includes(x)), overlap: jaccard(A, B) });
      } else {
        Object.assign(r, { exact: !a.problems && jaccard(gold.ids, a.ids) === 1, within: !a.problems && within(gold.ids, a.ids), overlap: jaccard(gold.ids, a.ids) });
      }
      // the right TOOL for the ask: a filter asked → a filter card; a view or a count → a query
      r.rightTool = c.kind === 'filter' ? w.tool === 'filter-propose' : w.tool === 'view-query';
      out.push(r);
      console.log(`${r.problems ? 'REFUSED' : r.exact ? 'EXACT  ' : r.within ? 'WITHIN ' : r.overlap > 0 ? 'PART   ' : 'MISS   '} ${c.id.padEnd(22)} ${w.tool.padEnd(15)} ${(w.text || '').replace(/\s+/g, ' ').slice(0, 110)}${r.problems ? '  ⟶ ' + r.problems.join('; ').slice(0, 160) : ''}`);
    }
    const n = out.length, pct = (k) => Math.round((100 * out.filter((r) => r[k]).length) / n);
    console.log(`\n${n} cases · exact ${pct('exact')}% · gold within ${pct('within')}% · refused ${out.filter((r) => r.problems).length} · right tool ${pct('rightTool')}%`);
    fs.mkdirSync(path.join(__dirname, '../../out/eval'), { recursive: true });
    fs.writeFileSync(path.join(__dirname, '../../out/eval/query-eval-answers.json'), JSON.stringify(out, null, 2));
    await app.stop(); return;
  }

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const results = [];
  try {
    const page = await browser.newPage();
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__rounds = 0;
      window.fetch = (url, opts) => { if (String(url).endsWith('api/llm')) window.__rounds++; return orig(url, opts); };
    });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((g) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Платформа" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${g}"`);
      localStorage.setItem('loretile-author', '{:id "a-eval" :name "Оценка"}');
      localStorage.setItem('loretile-llm-budget', '100000000');
    }, G);
    for (const c of cases) {
      await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
      await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
      await page.waitForSelector('.composer textarea');
      await page.evaluate(() => { window.__rounds = 0; });
      const t0 = Date.now();
      await page.type('.composer textarea', c.ask);
      await page.keyboard.press('Enter');
      // the assistant done: no work line for 3 s in a row, 180 s at most
      for (let quiet = 0, i = 0; quiet < 3 && i < 180; i++) { await sleep(1000); quiet = (await page.$('.msg-work')) ? 0 : quiet + 1; }
      const got = await page.evaluate(() => {
        const sc = window.loretileScene && window.loretileScene();
        const card = document.querySelector('.card-filter .fx-input');
        const m = [...document.querySelectorAll('.msg.msg-llm')].map((x) => x.textContent);
        return { scene: sc, filter: card && card.value, reply: m[m.length - 1] || '', rounds: window.__rounds };
      });
      const r = { id: c.id, kind: c.kind, ask: c.ask, ms: Date.now() - t0, rounds: got.rounds, reply: got.reply.slice(0, 300) };
      const gold = golds[c.id];
      if (c.kind === 'filter') {
        r.used = got.filter ? 'filter-propose' : (got.scene ? 'a view, not a filter' : 'nothing');
        r.text = got.filter || null;
        const a = got.filter ? await answerOf('filter', got.filter) : { ids: [] };
        Object.assign(r, { exact: !a.problems && jaccard(gold.ids, a.ids) === 1, within: within(gold.ids, a.ids), overlap: jaccard(gold.ids, a.ids), problems: a.problems });
      } else {
        const rc = (got.scene && got.scene.recipe) || [];
        r.used = rc.map((s) => s.step).join(' · ') || 'nothing';
        r.text = (rc.find((s) => s.step === 'query') || {}).text || null;
        if (c.kind === 'table') {
          const tb = got.scene && (got.scene.steps || []).map((s) => s.table).find(Boolean);
          const A = rowKeys(gold.table), B = rowKeys(tb);
          Object.assign(r, { exact: JSON.stringify(A) === JSON.stringify(B), within: A.every((x) => B.includes(x)), overlap: jaccard(A, B) });
        } else {
          const ids = (got.scene && got.scene.ids) || [];
          Object.assign(r, { exact: jaccard(gold.ids, ids) === 1, within: within(gold.ids, ids), overlap: jaccard(gold.ids, ids) });
        }
      }
      results.push(r);
      console.log(`${r.exact ? 'EXACT ' : r.within ? 'WITHIN' : r.overlap > 0 ? 'PART  ' : 'MISS  '} ${c.id.padEnd(22)} rounds ${String(r.rounds).padStart(2)} · ${r.used}${r.text ? ' · ' + r.text.replace(/\s+/g, ' ').slice(0, 120) : ''}`);
    }
  } finally {
    await browser.close();
    await app.stop();
  }
  const n = results.length;
  const pct = (k) => Math.round((100 * results.filter((r) => r[k]).length) / n);
  const summary = { model: process.env.LLM_MODEL, cases: n, exact: pct('exact'), within: pct('within'),
                    overlap: +(results.reduce((s, r) => s + r.overlap, 0) / n).toFixed(2),
                    rounds: +(results.reduce((s, r) => s + r.rounds, 0) / n).toFixed(1) };
  fs.mkdirSync(path.join(__dirname, '../../out/eval'), { recursive: true });
  fs.writeFileSync(path.join(__dirname, '../../out/eval/query-eval.json'), JSON.stringify({ summary, results }, null, 2));
  console.log(`\n${n} cases · exact ${summary.exact}% · gold within the answer ${summary.within}% · overlap ${summary.overlap} · ${summary.rounds} model rounds a case`);
  process.exit(0); // said, or test/lib/app.js takes it for a run that never ended
})().catch((e) => { console.error(e); process.exit(1); });
