// EVALS for ontology extraction: what a REAL AI model, through the app's whole
// pipeline, makes of a document — scored on the resulting ontology graph, read
// from the server. Not a check: it needs a real gateway and costs tokens.
//
//   make evals CONFIG=<server config with a real :llm gateway> [N=3] [CASES=cew,lending] [DOORS=file,drop,words]
//   node test/evals/run.js [--config <file>] [--fake] [--compare out/evals/<earlier>.json]
//
// Needs a DEV build of public/ (npx shadow-cljs compile app). See test/evals/README.md.
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');
const puppeteer = require('puppeteer-core');
const G = require('../lib/graphs');
const { startApp, live, liveEval } = require('../lib/app');
const { score, failed, AT_MOST, fromRows } = require('./score');

const ROOT = path.resolve(__dirname, '../..');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const argv = process.argv.slice(2);
const flag = (name) => { const i = argv.indexOf(name); return i >= 0 ? argv[i + 1] : undefined; };
const FAKE = argv.includes('--fake');
const COMPARE = flag('--compare');
const CONFIG = flag('--config') || process.env.CONFIG;
const N = Math.max(1, +(process.env.N || 3));
const RUN_TIMEOUT_S = +(process.env.RUN_TIMEOUT_S || 1200);
const WORDS_CHARS = +(process.env.WORDS_CHARS || 12000);   // door «words»: the pasted text, cut here
const BUDGET = 100000000;                                    // the app's daily token budget, raised for the run
const DOORS = { file: 'a: the file card, «Extract an ontology from it», no graph open',
                drop: 'b: the document dropped into an empty ontology graph',
                words: 'c: /ontology <title> with the document\'s text pasted' };
const DOOR_LETTER = { a: 'file', b: 'drop', c: 'words' };
const die = (code, msg) => { console.error(msg); process.exit(code); };

// --- the model: the config's [:llm …] section, never the fake unless asked -------------
// the comments of an EDN file, strings kept
const uncomment = (s) => {
  let out = '';
  for (let i = 0, str = false; i < s.length; i++) {
    const c = s[i];
    if (str) { out += c; if (c === '\\') out += s[++i] || ''; else if (c === '"') str = false; }
    else if (c === '"') { str = true; out += c; }
    else if (c === ';') { while (i < s.length && s[i] !== '\n') i++; out += '\n'; }
    else out += c;
  }
  return out;
};
// the map after `:llm` (only the model's settings travel: never the config's graphs, auth or vault)
function llmSection(file) {
  const text = uncomment(fs.readFileSync(file.replace(/^file:\/\//, ''), 'utf8'));
  const at = text.search(/:llm\s*\{/);
  if (at < 0) return null;
  const open = text.indexOf('{', at);
  for (let i = open, d = 0, str = false; i < text.length; i++) {
    const c = text[i];
    if (str) { if (c === '\\') i++; else if (c === '"') str = false; }
    else if (c === '"') str = true;
    else if (c === '{') d++;
    else if (c === '}' && --d === 0) return text.slice(open, i + 1);
  }
  return null;
}

// --- the cases ----------------------------------------------------------------------
const pick = (env) => (process.env[env] || '').split(',').map((s) => s.trim()).filter(Boolean);
const CASES = fs.readdirSync(path.join(__dirname, 'cases')).filter((f) => f.endsWith('.json')).sort()
  .map((f) => ({ id: f.replace(/\.json$/, ''), ...JSON.parse(fs.readFileSync(path.join(__dirname, 'cases', f), 'utf8')) }))
  .filter((c) => !pick('CASES').length || pick('CASES').includes(c.id));
const doors = (pick('DOORS').length ? pick('DOORS').map((d) => DOOR_LETTER[d] || d) : Object.keys(DOORS));
for (const d of doors) if (!DOORS[d]) die(2, `unknown door «${d}» — one of ${Object.keys(DOORS).join(', ')} (or a, b, c)`);
if (!CASES.length) die(2, 'no case matches CASES=' + process.env.CASES);

// a document as text, for the door that pastes it (a .docx: its paragraphs)
const textOf = (file) => (/\.docx$/i.test(file)
  ? execFileSync('unzip', ['-p', file, 'word/document.xml']).toString().replace(/<\/w:p>/g, '\n').replace(/<[^>]+>/g, '')
      .replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/\n\s*\n+/g, '\n')
  : fs.readFileSync(file, 'utf8'));

// --- one run: a fresh browser context, one door, the graph it leaves scored -------------
async function runOne(browser, app, kase, door, i) {
  const ctx = await browser.createBrowserContext();
  const page = await ctx.newPage();
  page.setDefaultTimeout(60000);
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('dialog', (d) => d.accept());
  await page.setViewport({ width: 1280, height: 900 });
  const replies = FAKE ? JSON.parse(fs.readFileSync(path.join(ROOT, kase.fake), 'utf8')) : null;
  // every model call counted; with --fake answered here from the case's replies
  await page.evaluateOnNewDocument((replies) => {
    const orig = window.fetch.bind(window);
    window.__llm = 0;
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        window.__llm++;
        if (replies) {
          const reply = replies.length > 1 ? replies.shift() : replies[0];
          const text = typeof reply === 'string' ? reply : JSON.stringify(reply);
          return Promise.resolve(new Response(JSON.stringify({ content: [{ type: 'text', text }] }), { status: 200 }));
        }
      }
      return orig(url, opts);
    };
  }, replies);
  const base = app.base;
  await page.goto(base, { waitUntil: 'networkidle0' });
  await page.evaluate((budget) => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'en'); localStorage.setItem('loretile-llm-budget', String(budget));
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  }, BUDGET);
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);
  if (!(await page.evaluate(() => !!(window.loretile && loretile.store && loretile.chat)))) {
    die(2, 'the evals need a DEV build of public/: npx shadow-cljs compile app');
  }
  if (!(await page.evaluate(() => loretile.llm.ready_QMARK_()))) die(2, 'the server names no model: no [:llm :model] in the config');
  const used = () => page.evaluate(() => +((localStorage.getItem('loretile-llm-usage') || '').match(/:tokens (\d+)/) || [0, 0])[1]);
  const tokens0 = await used();
  const t0 = Date.now();
  const doc = path.join(ROOT, kase.doc);
  const title = `${kase.title} ${door} ${i + 1}`;

  // the file card: wait for it (a file can wait for Send), pick `choice`, tick «Accept everything»
  const triage = async (choice) => {
    await (await page.$('.composer input[type=file]')).uploadFile(doc);
    for (let k = 0; k < 50 && !(await page.$('.card-triage')); k++) {
      if (k === 20 && await page.$('.doc-chip')) await page.click('.composer .chat-sendbtn');
      await sleep(200);
    }
    if (!(await page.$('.card-triage'))) return false;
    const sel = `.card-triage .triage-choice[value="${choice}"]`;
    if (await page.$(sel)) await page.click(sel);
    const auto = await page.$('.card-triage .triage-auto');
    if (auto && !(await page.$eval('.card-triage .triage-auto', (e) => e.checked))) await auto.click();
    await live(page, '.card-triage .triage-go');
    return !!auto;
  };
  let auto = false;
  if (door === 'file') {
    await page.goto(base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
    auto = await triage('model');
  } else if (door === 'drop') {
    await G.newGraph(page, base, title, 'model-only');
    await page.goto(base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
    auto = await triage('here');
  } else {
    await page.goto(base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
    const words = `/ontology ${title}\n${textOf(doc).slice(0, WORDS_CHARS)}`;
    // the composer is semi-controlled: the native setter, then an input event
    await page.$eval('.composer textarea', (el, v) => {
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set.call(el, v);
      el.dispatchEvent(new Event('input', { bubbles: true }));
    }, words);
    await sleep(200);
    await page.click('.composer .chat-sendbtn');
  }

  // the reading done: not busy, no progress, three seconds running
  const settle = async () => {
    for (let quiet = 0, k = 0; quiet < 3; k++) {
      if ((Date.now() - t0) / 1000 > RUN_TIMEOUT_S) return false;
      const busy = await page.evaluate(() => cljs.core.deref(loretile.chat.busy) || !!document.querySelector('.intake-progress'));
      const started = await page.evaluate(() => window.__llm > 0);
      quiet = !busy && (started || k > 30) ? quiet + 1 : 0;
      await sleep(1000);
    }
    return true;
  };
  let finished = await settle();
  // no «Accept everything» on this door: what it would accept, by the bulk buttons, then one by one —
  // never a card the model is unsure about, never a refused one (its reason is the card's next
  // sibling, `card-with-why`), never one clicked before that did not change
  if (finished && !auto) {
    const tried = [];
    for (let k = 0; k < 40; k++) {
      const did = await liveEval(page, (tried) => {
        const bulk = document.querySelector('.accept-all-topics, .accept-all-links');
        if (bulk && !tried.includes('bulk:' + bulk.textContent)) { bulk.click(); return 'bulk:' + bulk.textContent; }
        const refused = (c) => c.nextElementSibling && c.nextElementSibling.matches('.card-refused');
        const c = [...document.querySelectorAll('.cards .card-type, .cards .card-relation')]
          .find((c) => !refused(c) && !c.querySelector('.card-unsure') && c.querySelector('.type-accept, .relation-accept') && !tried.includes(c.textContent));
        if (c) { c.querySelector('.type-accept, .relation-accept').click(); return c.textContent; }
        return null;
      }, tried);
      if (!did) break;
      tried.push(did);
      await sleep(800);
      finished = (await settle()) && finished;
    }
  }
  await sleep(1500);   // the last accepted change confirmed by the server
  const seconds = Math.round((Date.now() - t0) / 1000);
  const gid = await page.evaluate(() => cljs.core.deref(loretile.store.current));
  const rows = gid ? await (await app.op('rows', { graph: gid })).text() : '{"nodes":[],"edges":[]}';
  // the type and relation cards still pending or held (never the refused ones), from the reader's pile
  const pending = await page.evaluate(() => {
    const cs = cljs.core.clj__GT_js(cljs.core.deref(loretile.chat.cards));
    const fields = (f) => (Array.isArray(f) ? Object.fromEntries(f.map((x) => [typeof x === 'string' ? x : x.name || x.id, {}])) : f || {});
    const reason = (d) => (d.unsure ? 'unsure: ' + d.unsure : d.stated === false ? 'an inference' : 'held (waits on an unsure end, a duplicate …)');
    const out = { types: [], relations: [] };
    for (const c of cs) {
      const d = c.data || {};
      if (c.refused) continue;
      if (c.card === 'type') out.types.push({ id: d.id, title: d.title, kind: d.kind || 'type', fields: fields((d.properties || {}).fields),
                                              implements: d.links || [], reason: reason(d) });
      else if (c.card === 'relation') out.relations.push({ id: d.id, label: d.label, from: d.from, to: d.to, reason: reason(d) });
    }
    return out;
  });
  const s = score(fromRows(rows), kase, pending);
  const left = await page.$$eval('.cards .card-type, .cards .card-relation', (cs) => cs.map((c) => {
    const why = (sel) => (c.querySelector(sel) || {}).textContent || null;
    const next = c.nextElementSibling;
    const refused = next && next.matches('.card-refused') ? next.textContent : null, unsure = why('.card-unsure');
    let text = c.textContent;
    for (const x of [refused, unsure]) if (x) text = text.replace(x, '');
    return { card: text.replace(/\s+/g, ' ').trim().slice(0, 120), refused, unsure };
  }));
  const refused = left.filter((c) => c.refused);
  const held = left.filter((c) => !c.refused);
  const msgs = await page.$$eval('.chat .msgs .msg', (els) => els.map((e) => e.textContent.replace(/\s+/g, ' ').slice(0, 300)));
  const run = {
    case: kase.id, door, run: i + 1, graph: gid, finished, auto,
    metrics: { ...s.metrics, refused: refused.length, held: held.length, tokens: (await used()) - tokens0, seconds,
               calls: await page.evaluate(() => window.__llm) },
    details: { ...s.details, pending, refused, held, lastMessages: msgs.slice(-4), pageErrors: errors },
  };
  await ctx.close();
  return run;
}

// --- the summary ----------------------------------------------------------------------
const COLS = ['typeRecall', 'relationRecall', 'relationRecallReview', 'endsDeclared', 'bare', 'duplicates', 'fieldRecall', 'refused', 'held', 'tokens', 'seconds', 'calls'];
// the after-review type and field recalls are in the summary and the JSON, not the table
const SUMMED = [...COLS, 'typeRecallReview', 'fieldRecallReview'];
const SHORT = { typeRecall: 'types', relationRecall: 'rels', relationRecallReview: 'rels·rev', endsDeclared: 'ends', bare: 'bare', duplicates: 'dups', fieldRecall: 'fields',
                refused: 'refused', held: 'held', tokens: 'tokens', seconds: 'secs', calls: 'calls' };
const mean = (xs) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : null);
// the worst of a score: the least share, the most bare types, refusals, tokens …
const worst = (k, xs) => (xs.length ? (AT_MOST.has(k) || ['tokens', 'seconds', 'calls'].includes(k) ? Math.max(...xs) : Math.min(...xs)) : null);
const fmt = (v) => (v == null ? '-' : Number.isInteger(v) ? String(v) : v.toFixed(2));

function summarize(runs) {
  const groups = {};
  for (const r of runs) (groups[r.case + ' × ' + r.door] ||= []).push(r);
  const out = {};
  for (const [key, rs] of Object.entries(groups)) {
    const kase = CASES.find((c) => c.id === rs[0].case);
    const m = {}, w = {};
    for (const k of SUMMED) { const xs = rs.map((r) => r.metrics[k]).filter((x) => x != null); m[k] = mean(xs); w[k] = worst(k, xs); }
    out[key] = { case: rs[0].case, door: rs[0].door, runs: rs.length, mean: m, worst: w,
                 failed: [...failed(m, kase && kase.thresholds), ...(rs.some((r) => !r.finished) ? ['a run did not finish'] : [])] };
  }
  return out;
}

function table(summary) {
  const head = ['case × door', ...COLS.map((k) => SHORT[k])];
  const rows = Object.entries(summary).map(([key, s]) => [key, ...COLS.map((k) => `${fmt(s.mean[k])}/${fmt(s.worst[k])}`)]);
  const w = head.map((h, i) => Math.max(h.length, ...rows.map((r) => r[i].length)));
  const line = (r) => r.map((c, i) => (i ? c.padStart(w[i]) : c.padEnd(w[i]))).join('  ');
  return [line(head), ...rows.map(line)].join('\n');
}

function compareTo(summary, file) {
  const prev = JSON.parse(fs.readFileSync(file, 'utf8')).summary || {};
  console.log(`\nAgainst ${file} (mean now − mean then):`);
  const head = ['case × door', ...COLS.map((k) => SHORT[k])];
  const rows = Object.entries(summary).filter(([k]) => prev[k]).map(([key, s]) => [key, ...COLS.map((k) => {
    const a = s.mean[k], b = (prev[key].mean || {})[k];   // an older file may lack a score
    if (a == null || b == null) return '-';
    const d = a - b;
    return (d > 0 ? '+' : '') + (Number.isInteger(d) ? String(d) : d.toFixed(2));
  })]);
  if (!rows.length) { console.log('(no case × door in both)'); return; }
  const w = head.map((h, i) => Math.max(h.length, ...rows.map((r) => r[i].length)));
  for (const r of [head, ...rows]) console.log(r.map((c, i) => (i ? c.padStart(w[i]) : c.padEnd(w[i]))).join('  '));
}

// --- main -----------------------------------------------------------------------------
(async () => {
  let llm = null, model = 'fake';
  if (!FAKE) {
    if (!CONFIG) die(2, 'evals need a real model gateway: make evals CONFIG=<a server config whose [:llm …] names :url and :model> (or --fake to smoke-test the runner)');
    llm = llmSection(CONFIG);
    const hasUrl = (llm && /:url\s+"[^"]+"/.test(llm)) || process.env.LLM_URL;
    if (!hasUrl) die(2, `no gateway configured: ${CONFIG} has no [:llm :url] (nor is LLM_URL set). The evals never fall back to the fake model.`);
    model = ((llm || '').match(/:model\s+"([^"]+)"/) || [])[1] || process.env.LLM_MODEL || '';
    if (!model) die(2, `no model configured: ${CONFIG} has no [:llm :model] (nor is LLM_MODEL set).`);
  }
  const app = await startApp(llm ? { llm } : {});
  const launch = () => puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu'], env: { ...process.env, LANG: process.env.LANG || 'C.UTF-8' } });
  let browser = await launch();
  console.log(`evals: ${FAKE ? 'the FAKE model (a smoke test of the runner, not a measurement)' : 'model ' + model}; ` +
              `cases ${CASES.map((c) => c.id).join(', ')}; doors ${doors.join(', ')}; N=${N}`);
  const runs = [];
  try {
    for (const kase of CASES) for (const door of doors) for (let i = 0; i < N; i++) {
      // a UI step that fails (a click that misses) costs one run, never the whole set: tried once more
      let r = null;
      for (let t = 0; t < 2 && !r; t++) {
        if (!browser.connected) browser = await launch();   // a browser that died is started again
        r = await runOne(browser, app, kase, door, i).catch((e) => { console.log(`  ${kase.id} × ${door} #${i + 1}: CRASHED ${e.message}${t ? '' : ', again'}`); return null; });
      }
      if (!r) continue;
      runs.push(r);
      const m = r.metrics;
      console.log(`  ${kase.id} × ${door} #${i + 1}: types ${fmt(m.typeRecall)} rels ${fmt(m.relationRecall)} rels·rev ${fmt(m.relationRecallReview)} ends ${fmt(m.endsDeclared)} bare ${m.bare} dups ${m.duplicates}` +
                  ` fields ${fmt(m.fieldRecall)} refused ${m.refused} held ${m.held} · ${m.tokens} tokens ${m.seconds}s ${m.calls} calls${r.finished ? '' : ' — DID NOT FINISH'}`);
    }
  } finally {
    await browser.close();
    await app.stop();
  }
  const summary = summarize(runs);
  console.log('\nmean/worst (worst: the least share, the most of a count)\n' + table(summary));
  const fails = Object.entries(summary).filter(([, s]) => s.failed.length);
  for (const [key, s] of fails) console.log(`FAIL ${key}: ${s.failed.join('; ')}`);
  const outDir = path.join(ROOT, 'out/evals');
  fs.mkdirSync(outDir, { recursive: true });
  const file = path.join(outDir, new Date().toISOString().replace(/[:.]/g, '-') + (FAKE ? '-fake' : '') + '.json');
  fs.writeFileSync(file, JSON.stringify({ at: new Date().toISOString(), model, fake: FAKE, n: N, doors: Object.fromEntries(doors.map((d) => [d, DOORS[d]])),
    summary, runs }, null, 1));
  console.log('\nresults: ' + path.relative(ROOT, file));
  if (COMPARE) compareTo(summary, COMPARE);
  process.exit(fails.length ? 1 : 0);
})().catch((e) => { console.error('EVALS CRASHED', e); process.exit(2); });
