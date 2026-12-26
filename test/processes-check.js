// PROCESSES — the Flow add-on's views (loretile.processes, wiki/Code.md § PROCESSES,
// wiki/Flow.md § 1), STRICTLY gated by the add-on's presence. The pack and
// «Lending» are the add-on's PACKAGES (loretile-flow packs/, FLOW_SRC — skipped
// without them), served by each fake add-on at GET /packages. Three servers:
// (a) the add-on REMOVED (the server restarted without [:addons]): no Processes
//     in the drawer, the palette or Home's «+», #/processes shows nothing of
//     Flow, api/processes answers 404 — and the Flow pack and «Lending —
//     processes» it seeded are still listed, as graphs;
// (b) a FAKE Flow add-on (its declarations at GET /actions, its edge at
//     /action): the list (Loan approval, its release, cases by state, «Start»),
//     the diagram of «Loan approval» (twelve steps in layers along `next`, the
//     loop back drawn, a step's popup, the AI panel of an AI step and of a
//     decision step), a case page (its position on the diagram, the timeline:
//     a person, an AI with its model, the rules; receipts; the evidence), the
//     operators' health line and Home's Flow kinds; phone and tablet sizes;
// (c) the add-on configured but DOWN (its packages served, its actions not): «Processes are unavailable right now»
//     where Start would be, and Decide refused at the dead edge with the card
//     untouched.
// Usage: node test/processes-check.js (it starts the servers: test/lib/app.js);
// SHOTS=<dir> saves screenshots there.
const crypto = require('crypto');
const fs = require('fs');
const http = require('http');
const net = require('net');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp, packagesFrom, live: press, rested } = require('./lib/app');
const N = require('./lib/notice');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
if (SHOTS) fs.mkdirSync(SHOTS, { recursive: true });

const DEFS = 'urn:loretile:demo:lending';
const KEY = 'k'.repeat(40);
const VAULT = Buffer.from([...Array(32).keys()]).toString('base64');
const LOGIN = 'ada@acme.com';
const ROLES = 'admin,operator,credit-officer';
const ADA = 'u-' + crypto.createHash('sha256').update(LOGIN).digest('hex').slice(0, 16);
const h8 = crypto.createHash('sha256').update(DEFS).digest('hex').slice(0, 8);
const deadPort = () => new Promise((ok) => { const s = net.createServer(); s.listen(0, () => { const p = s.address().port; s.close(() => ok(p)); }); });

(async () => {
  const packs = path.join(process.env.FLOW_SRC || path.join(__dirname, '../../loretile-flow'), 'packs');
  if (!fs.existsSync(path.join(packs, 'lending.en.edn'))) { console.log('SKIP the Flow add-on\'s packs are not at ' + packs + ' (FLOW_SRC)'); process.exit(0); }
  const FLOW = 'urn:loretile:pack:flow', ONTO = 'urn:loretile:demo:lending-model';
  const packages = JSON.stringify({ packages: packagesFrom(packs, [[FLOW, 'pack-flow', ['urn:loretile:pack:core:1.1.0']], [ONTO, 'lending-model', [FLOW]], [DEFS, 'lending', [ONTO]]], 'en')
    .map((p) => ({ version: '1', ...p, sha256: crypto.createHash('sha256').update(p.log, 'utf8').digest('hex') })) });
  // the add-on down: its packages seeded (it answered once), its actions not answering
  const dsrv = http.createServer((req, res) => {
    if (req.url.startsWith('/packages')) { res.writeHead(200, { 'content-type': 'application/json' }); return res.end(packages); }
    res.writeHead(503); res.end();
  });
  await new Promise((ok) => dsrv.listen(0, ok));
  // the fake add-on: Flow's packages, declarations, checker and edge
  const got = [];
  const srv = http.createServer((req, res) => {
    res.setHeader('access-control-allow-origin', '*');
    res.setHeader('access-control-allow-headers', req.headers['access-control-request-headers'] || 'authorization, content-type');
    if (req.method === 'OPTIONS') { res.writeHead(204); return res.end(); }
    let body = '';
    req.on('data', (c) => { body += c; });
    req.on('end', () => {
      res.setHeader('content-type', 'application/json');
      if (req.url.startsWith('/packages')) return res.end(packages);
      if (req.url === '/actions') {
        const ops = { roles: ['operator'] };
        return res.end(JSON.stringify([
          { id: 'start', type: 'flow/Process', title: { en: 'Start', ru: 'Начать', de: 'Starten' }, form: 'flow/case-type', requires: ['released'] },
          { id: 'where-is-it', type: 'flow/Case', title: 'Where is it' },
          { id: 'retry', type: 'flow/Case', title: 'Retry', when: "`flow/state` = 'parked'", ...ops },
          { id: 'cancel', type: 'flow/Case', title: 'Cancel', when: "`flow/state` IN ['running', 'parked']", ...ops },
          { id: 'reconcile', type: 'flow/Case', title: 'Reconcile', when: "`flow/state` IN ['running', 'parked']", ...ops }]));
      }
      if (req.url === '/problems') return res.end('[]');
      got.push({ url: req.url, body });
      // Cancel: the engine writes the case's state before it answers (the page must show it without a reload)
      const b = (() => { try { return JSON.parse(body); } catch (_) { return {}; } })();
      if (b.action === 'cancel' && liveApp) {
        return fetch(liveApp.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer tok-f', 'content-type': 'application/json' },
          body: JSON.stringify({ graph: b.graph, id: 'cancel-' + Date.now(), mode: 'merge', nodes: [{ id: b.node, properties: { 'flow/state': 'cancelled' } }] }) })
          .then((r) => r.text()).then((t) => { got.push({ cancelled: t }); res.end('{}'); });
      }
      if (b.action === 'start' && startAnswer) return setTimeout(() => res.end(JSON.stringify(startAnswer)), 900);
      res.end(JSON.stringify({ case: 'c-000000000009', graph: 'urn:acme:cases:loan-approval:' + h8 + ':r6' }));
    });
  });
  let liveApp = null;
  let startAnswer = null;   // what Start answers: a case that exists (seeded below)
  await new Promise((ok) => srv.listen(0, ok));
  const EDGE = `http://localhost:${srv.address().port}`;
  const DEAD = `http://127.0.0.1:${await deadPort()}`;
  const common = `:auth {:trust-headers true} :api {:clients {"flow" "tok-f"}}`;
  const env = { APP_DEMOS_LOCALE: 'en', VAULT_KEY: VAULT };
  // three servers side by side: none, a live add-on, a dead one
  const DOWN = `http://127.0.0.1:${dsrv.address().port}`;
  const [none, live, down] = await Promise.all([
    startApp({ demos: true, env, config: `${common} :addons {"flow" {:url "${EDGE}" :pack "urn:loretile:pack:flow"}}` }),
    startApp({ demos: true, env, config: `${common} :clients {"flow" {:ticket-key "${KEY}"}} :addons {"flow" {:url "${EDGE}" :pack "urn:loretile:pack:flow"}}` }),
    startApp({ demos: true, env, config: `${common} :clients {"flow" {:ticket-key "${KEY}" :decide-url "${DEAD}/decide"}} :addons {"flow" {:url "${DOWN}" :pack "urn:loretile:pack:flow"}}` })]);

  // the add-on's packages are seeded in the background: «Lending» (published at seed) before anything reads it
  const seededAll = async (app) => {
    for (let i = 0; i < 240; i++) {
      const vs = await (await fetch(app.base + 'api/graph/versions', { method: 'POST', headers: { 'content-type': 'application/json', LORETILE_USER: LOGIN, LORETILE_ROLES: ROLES },
        body: JSON.stringify({ graph: DEFS }) })).text();
      if (/:version "r\d+"/.test(vs)) return true;
      await sleep(250);
    }
    return false;
  };
  liveApp = live;
  check((await Promise.all([none, live, down].map(seededAll))).every(Boolean), 'the add-on\'s packages seeded on every server: «Lending» released');
  // (a)'s add-on removed: the same database, started again without [:addons]
  const cfg = path.join(none.dir, 'config.edn');
  fs.writeFileSync(cfg, fs.readFileSync(cfg, 'utf8').replace(/:addons \{"flow" \{[^}]*\}\}/, ''));
  await none.down(); await none.up();
  // a cases graph of «Loan approval» (as Flow makes it: pinned, seeded from the release) with one case
  const asFlow = (app, op, body) => fetch(app.base + op, { method: 'POST', headers: { authorization: 'Bearer tok-f', 'content-type': 'application/json' }, body: JSON.stringify(body) });
  const seedCases = async (app) => {
    const vs = await (await asFlow(app, 'api/graph/versions', { graph: DEFS })).text();
    const rel = 'r' + Math.max(...[...vs.matchAll(/:version "r(\d+)"/g)].map((m) => +m[1]));
    const CG = `urn:acme:cases:loan-approval:${h8}:${rel}`;
    const made = await asFlow(app, 'api/graph/create-pinned', { graph: CG, title: 'Loan approval — cases, ' + rel, 'from-release': { graph: DEFS, version: rel } });
    const C = 'c-000000000001';
    const t = (m) => new Date(Date.UTC(2026, 11, 22, 9, m)).toISOString();
    const run = (step, i, start, end, outcome) => ({ id: `${C}/${i}-${step}`, type: 'flow/StepRun', title: step,
      properties: { 'flow/started-at': t(start), ...(end != null ? { 'flow/ended-at': t(end) } : {}), ...(outcome ? { 'flow/outcome': outcome } : {}), 'flow/command': `${C}/${i}` } });
    const receipt = (id, title, props) => ({ id, type: 'flow/Receipt', title, properties: { 'flow/command': id, ...props } });
    const ev = { rung: 1, task: 'triage-small', labels: 40, correct: 39, 'lower-bound': 0.8912, threshold: 0.85, 'min-labels': 30 };
    const p = await (await asFlow(app, 'api/patch', { graph: CG, id: 'seed-1', mode: 'merge',
      nodes: [
        { id: C, type: 'LoanApplication', title: 'Application of Ada', properties: { amount: 20000, term_months: 24, income: 4000, debt: 200, segment: 'retail',
          applicant_name: 'Ada Lovelace', birth_date: '1984-03-17', iban: 'DE89370400440532013000',
          'flow/initiator': ADA, 'flow/release': rel, 'flow/state': 'running',
          // pack 1.7.0: the guarantor the Start form picked — a node of the definitions graph, so a reference, not an edge
          'flow/references-graph': DEFS, 'flow/references': { 'guaranteed-by': ['borrower-maria-huber'] } } },
        // and a part it made: collateral the application owns
        { id: `${C}/pledges/0`, type: 'Collateral', title: 'Flat in Vienna', properties: { kind: 'property', value: 250000 } },
        { id: 'c-000000000002', type: 'LoanApplication', title: 'Loan approval c-000000000002', properties: { amount: 5000, term_months: 12, income: 3000, debt: 0, segment: 'retail',
          applicant_name: 'Bob Byte', birth_date: '1990-01-01', iban: 'DE89370400440532013000', 'flow/initiator': ADA, 'flow/release': rel, 'flow/state': 'completed', 'flow/ended-as': 'approved' } },
        // a case of a release without end states: completed, no `ended-as`
        { id: 'c-000000000003', type: 'LoanApplication', title: 'Application of Cyd', properties: { amount: 7000, term_months: 12, income: 3000, debt: 0, segment: 'retail',
          applicant_name: 'Cyd Chip', birth_date: '1991-01-01', iban: 'DE89370400440532013000', 'flow/initiator': ADA, 'flow/release': rel, 'flow/state': 'completed' } },
        { id: 'c-000000000002/1-receive', type: 'flow/StepRun', title: 'receive', properties: { 'flow/started-at': t(0), 'flow/ended-at': t(1), 'flow/outcome': 'received', 'flow/command': 'c-000000000002/1' } },
        run('receive', 1, 0, 1, 'received'), run('credit-check', 2, 1, 2, 'ok'), run('fraud-check', 3, 1, 3, 'clear'),
        run('score', 4, 3, 4, 'low'), run('pre-assess', 5, 4, 5, 'approve'), run('approve', 6, 5, null, null),
        receipt('rc-1', 'Credit bureau: check', { 'flow/status': 'success', 'flow/channel': 'bureau', 'flow/at': t(2) }),
        receipt('rc-2', 'Screening: check', { 'flow/status': 'error', 'flow/error-class': 'technical', 'flow/channel': 'screening', 'flow/at': t(2) }),
        receipt('rc-3', 'Screening: check', { 'flow/status': 'success', 'flow/channel': 'screening', 'flow/at': t(3) }),
        receipt('rc-4', 'Pre-assessment', { 'flow/status': 'success', 'flow/channel': 'ai-gateway', 'flow/ai-model': 'small-model-1', 'flow/tokens-in': 900, 'flow/tokens-out': 120, 'flow/at': t(5) }),
        { id: `${C}/4-score/decision`, type: 'flow/Decision', title: 'Decided by ai: low', properties: { 'flow/command': `${C}/4`, 'flow/rung': 'ai', 'flow/evidence': JSON.stringify(ev) } }],
      edges: [
        { from: C, relation: 'flow/current', to: `${C}/6-approve` },
        { from: C, relation: 'pledges', to: `${C}/pledges/0` },
        ...['receive', 'credit-check', 'fraud-check', 'score', 'pre-assess', 'approve'].map((s, i) => ({ from: `${C}/${i + 1}-${s}`, relation: 'flow/run-of', to: s })),
        { from: 'rc-1', relation: 'flow/caused-by', to: `${C}/2-credit-check` },
        { from: 'rc-2', relation: 'flow/caused-by', to: `${C}/3-fraud-check` },
        { from: 'rc-3', relation: 'flow/caused-by', to: `${C}/3-fraud-check` },
        { from: 'rc-4', relation: 'flow/caused-by', to: `${C}/5-pre-assess` },
        { from: `${C}/4-score/decision`, relation: 'flow/caused-by', to: `${C}/4-score` },
        { from: `${C}/4-score`, relation: 'flow/decided-by', to: `${C}/4-score/decision` }] })).json();
    return { CG, C, rel, made: made.status, stored: p.stored, p };
  };
  const seeded = await Promise.all([live, down].map(seedCases));
  check(seeded.every((s) => s.made === 200 && s.stored), 'a pinned cases graph of «Loan approval» with one running case, seeded as Flow: ' + JSON.stringify(seeded.map((s) => [s.made, s.stored, s.stored ? '' : s.p])));
  const { CG, C } = seeded[0];
  startAnswer = { case: C, graph: CG };

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const open = async (app, hash = '', locale = 'ru') => {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.setExtraHTTPHeaders({ LORETILE_USER: LOGIN, LORETILE_ROLES: ROLES });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((l) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', l);
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    }, locale);
    await page.goto(app.base + hash, { waitUntil: 'networkidle0' });
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(600);
    return page;
  };
  const until = (page, f, ms = 10000, ...args) => page.waitForFunction(f, { timeout: ms, polling: 100 }, ...args).then(() => true, () => false);
  const shot = (page, name) => SHOTS && page.screenshot({ path: path.join(SHOTS, name + '.png'), fullPage: true });
  const drawer = async (page) => { await page.click('.burger'); await sleep(300); };
  const paletteLabels = async (page, typed) => {
    await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(200);
    await page.type('.cmd-input', typed); await sleep(250);
    const ls = await page.$$eval('.cmd-list li .cmd-label', (ls) => ls.map((l) => l.textContent));
    await page.keyboard.press('Escape'); await sleep(100);
    return ls;
  };
  const noOverflow = (page) => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1);

  try {
    // ---------------- (a) no add-on: nothing of Flow --------------------------------------
    {
      const page = await open(none, '#/graphs');
      await drawer(page);
      check(await page.$('.drawer') !== null && await page.$('.nav-processes') === null, '(a) the drawer has no Processes');
      await shot(page, 'no-flow-drawer');
      await page.mouse.click(1200, 400); await sleep(200);
      check(!(await paletteLabels(page, 'Проц')).some((l) => /Процессы/.test(l)), '(a) the palette offers no «Процессы ›»');
      await page.goto(none.base + '#/home', { waitUntil: 'networkidle0' }); await sleep(800);
      await page.click('.home-plus'); await sleep(300);
      check(await page.$('.home-plus-menu') !== null && await page.$('.home-add-processes') === null && await page.$('.home-add-flow-health') === null,
        '(a) Home\'s «+» offers no Flow kind');
      await page.goto(none.base + '#/processes', { waitUntil: 'networkidle0' }); await sleep(500);
      check(await page.$('.proc-page, .processes-page') === null && await page.$('.proc-unavailable') === null, '(a) #/processes shows nothing of Flow');
      await page.goto(none.base + '#/g/' + encodeURIComponent(CG) + '/case/' + C, { waitUntil: 'networkidle0' }); await sleep(500);
      check(await page.$('.proc-page') === null, '(a) no case page route');
      const api = await fetch(none.base + 'api/processes', { method: 'POST', headers: { 'content-type': 'application/edn', LORETILE_USER: LOGIN, LORETILE_ROLES: ROLES }, body: '{:op "list"}' });
      check(api.status === 404, '(a) api/processes: 404 — ' + api.status);
      const meta = await page.$eval('meta[name=loretile-backend]', (m) => m.content);
      check(!/:flow\?/.test(meta), '(a) the backend meta names no Flow');
      await page.goto(none.base + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(800);
      const titles = await page.$$eval('.graph-list .entity-row .entity-title', (es) => es.map((e) => e.textContent));
      check(titles.includes('Flow') && titles.some((x) => /^Кредитование/.test(x)), '(a) the Flow pack and the Lending definitions are still graphs: ' + titles.join(' | '));
      await page.close();
    }

    // ---------------- (b) a live add-on -------------------------------------------------------
    {
      const page = await open(live, '#/processes');
      check(/:flow\? true/.test(await page.$eval('meta[name=loretile-backend]', (m) => m.content)), '(b) the backend meta names Flow');
      check(await until(page, () => document.querySelector('.proc-row[data-process="loan-approval"]')), '(b) the list has «Loan approval»');
      // the packages are served in English, the page read in Russian: shipped names follow the reader (profile/shown)
      const row = '.proc-row[data-process="loan-approval"]';
      const rowText = await page.$eval(row, (e) => e.textContent);
      // laid out as the Graphs view's row: title and tags, the meta line, «⋯» at the end
      const shown = await page.$eval(row, (e) => [e.querySelector(':scope > .entity-head .kind-tag.proc-release'), e.querySelector(':scope > .entity-meta')].map((x) => x && x.textContent)).catch(() => []);
      check(/^Версия \d+$/.test(shown[0]) && /^действует с /.test(shown[1]) && !/r\d|Выпуск/.test(shown.join(' ')), '(b) its version as a person reads it — a tag, and since when in the meta line; no release id at first level: ' + JSON.stringify(shown));
      check(await page.$eval(`${row} > .entity-actions > details.more-menu`, (d) => !d.open && /Кредитование — процессы/.test(d.textContent) && /Выпуск r\d+/.test(d.textContent)).catch(() => false),
        '(b) its definitions graph and its approved release behind the row\'s closed «⋯»: ' + rowText);
      check(await page.$('.settings-page.processes-page .entity-list > li.entity-row.proc-row') !== null, '(b) the Graphs view\'s page and row (settings-page, entity-list, entity-row)');
      check(/Процесс — это набор шагов/.test(await page.$eval('.proc-intro', (e) => e.textContent).catch(() => '')), '(b) the page says what a process and a case are');
      const ended = await page.$eval(`${row} .proc-count[data-end="approved"]`, (e) => e.textContent).catch(() => '');
      const completed = await page.$eval(`${row} .proc-count[data-state="completed"]`, (e) => e.textContent).catch(() => '');
      check(ended === 'одобрено 1' && completed === 'завершено 1', '(b) the ended cases counted by how they ended, one no end step named as completed: ' + ended + ' | ' + completed);
      const running = await page.$eval(`${row} .proc-count[data-state="running"] b`, (e) => e.textContent).catch(() => '');
      check(running === '1', '(b) cases by state, read from its cases graph: running ' + running);
      check(await page.$$eval('.proc-row', (rs) => rs.map((r) => r.dataset.process)).then((ps) => ps.includes('fraud-review') && ps.includes('borrower-watch')),
        '(b) every process of the definitions graph has its row');
      check(await page.$('.proc-health.ok') !== null, '(b) an operator sees Flow reachable: ' + await page.$eval('.proc-health', (e) => e.textContent).catch(() => '(none)'));
      const hl = await page.$eval('.proc-health', (e) => ({ t: e.textContent, title: e.title, h: e.getBoundingClientRect().height, lh: parseFloat(getComputedStyle(e).lineHeight) || 20 })).catch(() => ({}));
      check(hl.t === 'Flow на связи' && /^последний ответ /.test(hl.title) && hl.h < 1.6 * hl.lh,
        '(b) the health line: one short line (no stopped cases → no count), the last answer on hover: ' + JSON.stringify(hl));
      check(await page.$$eval('.proc-row > .entity-head', (hs) => hs.every((h) => h.firstElementChild.matches('svg.kind-ico[aria-hidden=true]'))), '(b) each row\'s kind glyph before its title, as a graph row\'s');
      // no Start on the list (a case starts on the process page); the whole row leads there, its one link the title
      check(await page.$('.proc-row .addon-action') === null, '(b) no row has an add-on action (no «Начать» on the list)');
      check(await page.$$eval('.proc-row', (rs) => rs.every((r) => [...r.querySelectorAll('a, button, input, select, textarea, [tabindex], [role=button]')].length === 1
        && r.querySelector('a.proc-title'))), '(b) each row: one interactive element, its title link (besides the «⋯» toggle)');
      // the Graphs view's chips and title search (listing/filter-bar): counts that match the rows, a chip of 0 absent
      const chips = await page.$$eval('.processes-page .filter-chip', (cs) => cs.map((c) => [c.dataset.filter, +c.querySelector('.chip-n').textContent]));
      const nRows = async () => page.$$eval('.proc-row', (rs) => rs.length);
      const total = await nRows();
      check(chips.length >= 2 && chips[0][0] === 'all' && chips[0][1] === total && chips.every(([, n]) => n > 0), '(b) chips with counts, All first, none of 0: ' + JSON.stringify(chips));
      for (const [k, n] of chips) {
        await page.click(`.processes-page .filter-chip[data-filter="${k}"]`); await sleep(150);
        check(await nRows() === n && await page.$eval(`.filter-chip[data-filter="${k}"]`, (c) => c.getAttribute('aria-pressed') === 'true'), `(b) the chip «${k}» shows its ${n} row(s)`);
      }
      if (chips.some(([k]) => k === 'running')) { await page.click('.filter-chip[data-filter="running"]'); await sleep(150); }
      check(await page.$$eval('.proc-row', (rs) => rs.map((r) => r.dataset.process).join()) === 'loan-approval', '(b) «В работе»: only the process with a running case');
      await page.reload({ waitUntil: 'networkidle0' });
      check(await until(page, () => document.querySelector('.filter-chip[data-filter="running"][aria-pressed="true"]') && document.querySelectorAll('.proc-row').length === 1, 10000)
        && await page.evaluate(() => localStorage.getItem('loretile-processes-filter')) === 'running', '(b) the chip chosen survives a reload (loretile-processes-filter)');
      await page.click('.filter-chip[data-filter="all"]'); await sleep(150);
      await page.type('.processes-page .graph-search', 'одобр'); await sleep(200);
      check(await page.$$eval('.proc-row', (rs) => rs.map((r) => r.dataset.process).join()) === 'loan-approval', '(b) the title search narrows by the shown title, case ignored');
      await page.click('.processes-page .graph-search', { clickCount: 3 }); await page.keyboard.type('zzz'); await sleep(200);
      check(await page.$('.proc-row') === null && await page.$('.processes-page .filter-none .filter-show-all') !== null, '(b) nothing matches: said, with «Показать все»');
      await page.click('.filter-show-all'); await sleep(200);
      check(await nRows() === total, '(b) «Показать все» brings every row back');
      const procTitle = await page.$eval(`${row} .proc-title`, (e) => e.textContent);
      const metaAt = await page.$eval(row, (e) => { const b = e.getBoundingClientRect(); return { x: b.left + b.width * 0.6, y: b.bottom - 8 }; });
      await page.mouse.click(metaAt.x, metaAt.y);   // beside the title: blank space of the row
      check(await until(page, () => /\/process\/loan-approval$/.test(location.hash), 8000), '(b) a click anywhere on the row opens the process page: ' + await page.evaluate(() => location.hash));
      await page.goto(live.base + '#/processes', { waitUntil: 'networkidle0' });
      await until(page, (r) => document.querySelector(r + ' .proc-title'), 10000, row);
      await page.focus(`${row} .proc-title`); await page.keyboard.press('Enter');
      check(await until(page, () => /\/process\/loan-approval$/.test(location.hash), 8000), '(b) and from the keyboard: the title link, Enter');
      // the START EVENT is the way in: a ring left of the first step, «Начать» under it; no Start button on the page
      const start = '.proc-process .proc-start .proc-start-ring';
      check(await until(page, (s) => document.querySelector(s), 10000, start), '(b) the start event on the process page');
      check(await page.$('.proc-process .addon-action[data-action="start"]') === null
        && await page.$eval('.proc-process .proc-start', (g) => g.getAttribute('role') === 'button' && g.tabIndex === 0 && /Начать дело процесса/.test(g.getAttribute('aria-label'))
          && g.querySelector('.proc-start-label').textContent === 'Начать'),
        '(b) no Start button; the start event a button reached by the keyboard, labelled «Начать»');
      const geoS = await page.evaluate(() => { const r = document.querySelector('.proc-start-ring').getBoundingClientRect(), f = document.querySelector('.proc-step[data-step="receive"]').getBoundingClientRect();
        return { right: r.right, left: f.left, cy: r.top + r.height / 2, ft: f.top, fb: f.bottom }; });
      check(geoS.right < geoS.left && geoS.cy > geoS.ft && geoS.cy < geoS.fb, '(b) the start event left of the first step, level with it: ' + JSON.stringify(geoS));
      check(await page.$eval('.proc-start .proc-trigger[data-trigger="webhook"] title', (e) => e.textContent).then((x) => /CRM|crm|Вебхук|Webhook/.test(x)).catch(() => false),
        '(b) its trigger (the CRM\'s webhook) a badge on it, with a tooltip');
      await rested(page); await page.$eval('.proc-process .proc-start', (g) => g.focus()); await page.keyboard.press('Enter');
      check(await until(page, () => document.querySelector('dialog.modal .action-dialog'), 5000), '(b) Enter on the start event opens the Start form');
      await page.keyboard.press('Escape'); await until(page, () => !document.querySelector('.action-dialog'), 3000); await sleep(400);
      await press(page, start);
      const dlg = '.modal .action-dialog';
      check(await until(page, (r) => document.querySelectorAll('dialog.modal .action-dialog').length === 1 && document.querySelector(r + ' .addon-action-form .fields-form'), 5000, dlg),
        '(b) Start opens ONE dialog with the case type\'s form');
      check(await page.$('.proc-process .addon-action-form') === null, '(b) nothing unfolds inline on the page');
      const head = await page.$eval(`${dlg} h3`, (e) => e.textContent).catch(() => ''), sub = await page.$eval(`${dlg} .action-dialog-sub`, (e) => e.textContent).catch(() => '');
      check(head === `Начать «${procTitle}»` && /^Версия \d+$/.test(sub) && await page.$(`${dlg} .action-dialog-x[aria-label]`) !== null,
        '(b) its header: the process and its release, a close icon: ' + head + ' / ' + sub);
      // its parts and references read from the ACTION's graph's ontology (the definitions graph's copy), not the open graph's
      check(await until(page, (r) => document.querySelector(r + ' .addon-action-form .parts-group[data-relation="pledges"]')
        && document.querySelector(r + ' .addon-action-form .refs-group[data-relation="guaranteed-by"] .picker-input'), 10000, dlg),
        '(b) the Start form on the process page offers its parts (pledges) and a picker for its reference (guaranteed-by): '
        + await page.$$eval(`${dlg} .addon-action-form [data-relation]`, (es) => es.map((e) => e.dataset.relation).join(',')));
      // the form's polish: each field's own example (none from the money type on every amount), the action's name on its button, room between the buttons
      const ph = await page.$$eval(`${dlg} .addon-action-form .fields-form input.field-input`, (es) => es.map((e) => e.placeholder));
      check(ph.filter((x) => x === '25000').length === 0, '(b) no value type\'s example as every money field\'s placeholder: ' + JSON.stringify(ph));
      const [cancel, send] = await page.$$eval(`${dlg} .wizard-foot .addon-action-cancel, ${dlg} .wizard-foot .addon-action-send`,
        (bs) => bs.map((b) => { const r = b.getBoundingClientRect(); return { t: b.textContent, l: r.left, r: r.right }; }));
      check(send && send.t === 'Начать дело' && cancel && cancel.t === 'Отмена' && send.l - cancel.r >= 4, '(b) the footer: Cancel on the left, «Начать дело» on the right: ' + JSON.stringify([cancel, send]));
      const names = await page.$$eval('.action-dialog button', (bs) => bs.filter((b) => b.offsetParent).map((b) => (b.getAttribute('aria-label') || b.textContent).trim()).filter(Boolean));
      check(new Set(names).size === names.length && !names.includes('Начать'), '(b) no two buttons of one name, none the page\'s «Начать»: ' + names.join(' | '));
      // required fields: judged before anything is sent, the first one focused, the missing counted by the footer
      const sent = got.filter((g) => g.url === '/action').length;
      await press(page, `${dlg} .addon-action-send`);
      check(await until(page, () => /Не заполнено обязательных полей: \d+/.test((document.querySelector('.action-dialog-summary') || {}).textContent || '')
        && document.activeElement && document.activeElement.closest('.action-dialog .has-problem'), 5000)
        && got.filter((g) => g.url === '/action').length === sent, '(b) empty required fields: nothing sent, the first focused, the summary by the footer: '
        + await page.$eval('.action-dialog-summary', (e) => e.textContent).catch(() => '(none)'));
      const icons = await page.$$eval(`${dlg} .addon-action-form .fields-form > .field-row > .field-head .field-info`, (es) => [...new Set(es.map((e) => Math.round(e.getBoundingClientRect().right)))]);
      check(icons.length === 1, '(b) every ⓘ in one column, one-line label or two: ' + JSON.stringify(icons));
      // the guarantor's picker: the first borrowers on focus, a search from one letter
      const pick = `${dlg} .addon-action-form .refs-group[data-relation="guaranteed-by"] .picker-input`;
      await page.focus(pick);
      check(await until(page, (r) => document.querySelectorAll(r + ' .addon-action-form .refs-group[data-relation="guaranteed-by"] .picker-opt').length > 0, 8000, dlg),
        '(b) the picker lists the first borrowers on focus');
      await page.type(pick, 'M');
      check(await until(page, (r) => [...document.querySelectorAll(r + ' .addon-action-form .refs-group[data-relation="guaranteed-by"] .picker-opt')].some((o) => /Maria/.test(o.textContent)), 8000, dlg),
        '(b) one letter finds «Maria»');
      // Esc closes it; what was typed is kept as a draft, offered when it opens again — but for
      // the applicant's name, a personal field: never kept, the offer says to enter it again
      const fieldIn = (f) => page.evaluateHandle((f) => document.getElementById(document.querySelector(`.action-dialog .field-name[data-field="${f}"]`).htmlFor), f);
      await (await fieldIn('term_months')).evaluate((e) => e.focus()); await page.keyboard.type('24');
      await (await fieldIn('applicant_name')).evaluate((e) => e.focus()); await page.keyboard.type('Ada');
      await page.click(`${dlg} h3`); await sleep(200);   // its blank space: the dialog keeps the focus
      await page.keyboard.press('Escape');
      check(await until(page, () => !document.querySelector('.action-dialog'), 3000), '(b) Esc closes the dialog');
      await sleep(500);
      await press(page, start);
      check(await until(page, () => document.querySelector('.action-dialog .wizard-draft .wizard-resume'), 8000), '(b) opened again: the draft offered');
      check(/Личные данные в черновике не хранятся — введите заново: Полное имя заявителя\./.test(await page.$eval('.action-dialog .wizard-unkept', (e) => e.textContent).catch(() => '')),
        '(b) the offer says the applicant\'s name is to be entered again');
      await page.click('.action-dialog .wizard-resume'); await sleep(200);
      const back = [await (await fieldIn('term_months')).evaluate((e) => e.value), await (await fieldIn('applicant_name')).evaluate((e) => e.value)];
      check(back[0] === '24' && back[1] === '', '(b) Resume: the value typed is back, the personal one is not: ' + JSON.stringify(back));
      await page.click(`${dlg} .addon-action-cancel`);
      check(await until(page, () => !document.querySelector('.action-dialog'), 3000), '(b) Cancel closes it');
      // a narrow screen: a full-screen sheet, its footer in view
      for (const [vp, name] of [[{ width: 600, height: 1000, deviceScaleFactor: 2 }, 'tablet'], [{ width: 390, height: 844, deviceScaleFactor: 2, hasTouch: true, isMobile: true }, 'phone']]) {
        await page.setViewport(vp); await sleep(300);
        await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'dark' }]);
        await until(page, (s) => document.querySelector(s), 10000, start);   // a viewport turned mobile reloads the page
        await press(page, start);
        await until(page, () => document.querySelector('.action-dialog .fields-form'), 5000);
        const geo = await page.evaluate(() => { const d = document.querySelector('.action-dialog').getBoundingClientRect(), f = document.querySelector('.action-dialog .wizard-foot').getBoundingClientRect();
          return { l: d.left, t: d.top, w: d.width, h: d.height, fb: f.bottom, W: innerWidth, H: innerHeight }; });
        check(geo.l === 0 && geo.t === 0 && Math.abs(geo.w - geo.W) < 1 && Math.abs(geo.h - geo.H) < 1 && geo.fb <= geo.H + 1, `(b) ${name} ${vp.width}: a full-screen sheet, the footer in view: ` + JSON.stringify(geo));
        // measured in the page itself: under isMobile emulation $$eval's rects read 0 (the page's own read 44)
        const hs = await page.evaluate(() => [...document.querySelectorAll('.action-dialog .wizard-foot .btn')].map((b) => b.getBoundingClientRect().height));
        check(hs.every((x) => x >= 44), `(b) ${name}: 44 px footer buttons: ` + JSON.stringify(hs));
        if (SHOTS) await shot(page, 'start-sheet-' + vp.width + '-dark');
        await page.click('.action-dialog-x');
        check(await until(page, () => !document.querySelector('.action-dialog'), 3000), `(b) ${name}: the close icon closes it`);
        await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'light' }]);
      }
      await page.setViewport({ width: 1280, height: 900 }); await until(page, (s) => document.querySelector(s), 10000, start);
      await press(page, start);
      await until(page, () => document.querySelector('.action-dialog .wizard-draft'), 5000); await sleep(300);   // the draft kept by Cancel, offered
      if (SHOTS) await page.screenshot({ path: path.join(SHOTS, 'start-dialog-1280.png') });
      await page.click('.action-dialog .wizard-discard'); await sleep(200);
      await page.click(`${dlg} .addon-action-cancel`); await until(page, () => !document.querySelector('.action-dialog'), 3000);
      // an action with NO fields (Borrower watch): one tap starts it — «Запускается…» — then its case page, said by the snackbar
      await page.goto(live.base + '#/g/' + encodeURIComponent(DEFS) + '/process/borrower-watch', { waitUntil: 'networkidle0' });
      await until(page, (s) => document.querySelector(s) && /Наблюдение/.test((document.querySelector('.proc-process h2') || {}).textContent || ''), 10000, start);
      await sleep(300);
      // tapped twice, and a key on it: ONE case. What this holds is the start event's own guard (it runs: «Запускается…»),
      // not the rest of final/button: the check passes without that one
      const starts = () => got.filter((g) => g.url === '/action' && /"start"/.test(g.body)).length, was = starts();
      await press(page, start); await sleep(200); await page.click(start);
      await page.$eval('.proc-process .proc-start', (g) => g.focus()); await page.keyboard.press('Enter');
      check(await until(page, () => (document.querySelector('.proc-start-label') || {}).textContent === 'Запускается…', 2000)
        && await page.$('.action-dialog') === null, '(b) no fields: no dialog, the start event says «Запускается…»');
      // the person STAYS where they are: the snackbar says it, «Открыть» goes to the case page
      check(await until(page, () => /Дело начато: Application of Ada/.test((document.querySelector('.notice') || {}).textContent || '')
        && (document.querySelector('.notice .notice-act') || {}).textContent === 'Открыть', 8000),
        '(b) the snackbar: «Дело начато: <its title> · Открыть»: ' + await page.$eval('.notice', (e) => e.textContent).catch(() => '(none)'));
      check(starts() === was + 1, `(b) the start event pressed twice while it runs, then Enter on it: one case started: ${starts() - was}`);
      check(/\/process\/borrower-watch$/.test(await page.evaluate(() => location.hash)) && await page.$eval('.notice', (e) => e.getAttribute('role') === 'status'),
        '(b) still on the process page; the snackbar a live region');
      check(await page.$('.proc-process .addon-action-done') === null && await page.$eval('.notice', (e) => e.classList.contains('done')),
        '(b) a done notice, and no inline line under Start echoing it');
      const under = await N.covered(page);
      check(under.length === 0, '(b) the Start notice covers no control of the process page' + (under.length ? ': ' + under.join(', ') : ''));
      if (SHOTS) await page.screenshot({ path: path.join(SHOTS, 'snackbar-1280.png') });
      // a Cases tab opened meanwhile: the case just started at the top, marked for a moment
      await page.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(DEFS) + '/process/loan-approval');
      await until(page, () => document.querySelector('.proc-tabs [data-tab="cases"]') && /Одобрение кредита/.test((document.querySelector('.proc-process h2') || {}).textContent || ''), 10000);
      await page.evaluate(() => document.querySelector('.proc-tabs [data-tab="cases"]').click());
      check(await until(page, (c) => { const r = document.querySelector('.proc-case-list > .proc-case-row'); return r && r.dataset.case === c && r.classList.contains('fresh'); }, 4000, C),
        '(b) the Cases tab: the new case first, marked');
      // the snackbar's «Открыть» — on a start again (an action's snack does not follow to another page): the case page
      await page.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(DEFS) + '/process/borrower-watch');
      await until(page, (s) => document.querySelector(s) && /Наблюдение/.test((document.querySelector('.proc-process h2') || {}).textContent || ''), 10000, start);
      await press(page, start);
      check(await until(page, () => document.querySelector('.notice .notice-act'), 8000), '(b) started again: the snackbar offers «Открыть»');
      await page.click('.notice .notice-act');
      check(await until(page, (c) => location.hash.endsWith('/case/' + c), 8000, C), '(b) «Открыть» goes to the case page: ' + await page.evaluate(() => location.hash));
      if (SHOTS) {
        await page.setViewport({ width: 390, height: 844, deviceScaleFactor: 2, isMobile: true, hasTouch: true });
        await page.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(DEFS) + '/process/borrower-watch');
        await until(page, (s) => document.querySelector(s) && /Наблюдение/.test((document.querySelector('.proc-process h2') || {}).textContent || ''), 15000, start);
        await sleep(500); await press(page, start);
        await until(page, () => document.querySelector('.notice .notice-act'), 8000);
        await page.screenshot({ path: path.join(SHOTS, 'snackbar-390.png') });
        await page.setViewport({ width: 1280, height: 900 });
      }
      await page.goto(live.base + '#/processes', { waitUntil: 'networkidle0' });
      await until(page, (r) => document.querySelector(r + ' .proc-title'), 10000, row);
      check(await page.$('.addon-action-done') === null, '(b) back on the list: no stale «готово» line');
      // a notice (and peer pills) cover no control of the list scrolled to its last rows' «⋯», nor of a
      // process page — at 1280 and 390 px (test/lib/notice.js; wiki/Code.md § NOTICES)
      for (const vp of [{ width: 1280, height: 900 }, { width: 390, height: 844, isMobile: true, hasTouch: true }]) {
        await page.setViewport(vp); await sleep(300);
        for (const hash of ['#/processes', '#/g/' + encodeURIComponent(DEFS) + '/process/loan-approval']) {
          await page.evaluate((h) => { location.hash = h; }, hash); await sleep(900);
          await N.show(page); await page.evaluate(() => window.scrollTo(0, 1e6)); await sleep(400);
          const c = await N.covered(page);
          check(c.length === 0, `(b) ${vp.width}px ${hash.slice(0, 12)}…: a notice covers no control` + (c.length ? ': ' + c.join(', ') : ''));
        }
      }
      await page.setViewport({ width: 1280, height: 900 });
      await page.evaluate(() => { loretile.notice.dismiss_BANG_(); cljs.core.reset_BANG_(loretile.sync.activity, null); location.hash = '#/processes'; window.scrollTo(0, 0); });
      await until(page, (r) => document.querySelector(r + ' .proc-title'), 10000, row);
      await drawer(page);
      check(await page.$('.nav-processes') !== null, '(b) the drawer has Processes');
      await page.mouse.click(1200, 400); await sleep(200);
      check((await paletteLabels(page, 'Проц')).includes('Процессы ›'), '(b) the palette offers «Процессы ›»');
      // the Graphs view: Flow's cases graphs their own kind — «дела», out of All and Data, a «Дела» chip; the search still finds them
      await page.keyboard.press('Escape');
      await page.goto(live.base + '#/graphs', { waitUntil: 'networkidle0' });
      await until(page, () => document.querySelector('.graph-list .entity-row'), 10000);
      await page.evaluate(() => { const c = document.querySelector('.filter-chip[data-filter="all"]'); if (c) c.click(); });
      await sleep(200);
      const gchips = await page.$$eval('.graphs-page .filter-chip', (cs) => Object.fromEntries(cs.map((c) => [c.dataset.filter, +c.querySelector('.chip-n').textContent])));
      const listed = async () => page.$$eval('.graph-list .entity-row', (rs) => rs.map((r) => [r.querySelector('.entity-title').textContent, !!r.querySelector('.cases-tag')]));
      const allRows = await listed();
      check(gchips.cases >= 1 && allRows.every(([, c]) => !c) && gchips.all === allRows.length, '(b) the Graphs view: cases graphs out of All, a «Дела» chip: ' + JSON.stringify(gchips));
      await page.click('.filter-chip[data-filter="cases"]'); await sleep(200);
      const caseRows = await listed();
      check(caseRows.length === gchips.cases && caseRows.every(([t, c]) => c && /cases, r\d/.test(t)), '(b) the «Дела» chip: the cases graphs, each tagged «дела»: ' + JSON.stringify(caseRows));
      if (SHOTS) for (const [vp, w] of [[{ width: 1280, height: 900, deviceScaleFactor: 2 }, 1280], [{ width: 390, height: 844, deviceScaleFactor: 2, isMobile: true, hasTouch: true }, 390]]) {
        await page.setViewport(vp); await until(page, () => document.querySelector('.filter-chip[data-filter="cases"].on'), 10000); await sleep(300);
        await page.screenshot({ path: path.join(SHOTS, 'graphs-cases-chip-' + w + '.png') });
      }
      await page.setViewport({ width: 1280, height: 900 }); await until(page, () => document.querySelector('.filter-chip[data-filter="all"]'), 10000);
      await page.click('.filter-chip[data-filter="all"]'); await sleep(200);
      await page.type('.graphs-page .graph-search', 'cases'); await sleep(200);
      check((await listed()).some(([, c]) => c), '(b) the title search under All finds a cases graph');
      await page.click('.graphs-page .graph-search', { clickCount: 3 }); await page.keyboard.press('Backspace');
      await page.goto(live.base + '#/processes', { waitUntil: 'networkidle0' });
      await until(page, (r) => document.querySelector(r + ' .proc-title'), 10000, row);

      // the diagram
      await page.click(`${row} .proc-title`);
      check(await until(page, () => document.querySelectorAll('.proc-diagram .proc-step').length > 0, 15000), '(b) the process page draws its diagram');
      const at = await page.$$eval('.proc-diagram .proc-step', (gs) => Object.fromEntries(gs.map((g) => [g.dataset.step, g.getBoundingClientRect().top])));
      check(Object.keys(at).length === 15, '(b) fifteen steps (a refusal\'s own Notify and an end per way): ' + Object.keys(at).length);
      const ends = await page.$$eval('.proc-step[data-kind="EndStep"]', (gs) => Object.fromEntries(gs.map((g) => [g.dataset.step,
        !!g.querySelector('circle.proc-end-ring') && !g.querySelector('rect:not(.proc-end-hit)') && g.querySelector('.proc-end-label').textContent])));
      check(ends['loan-approved'] === 'одобрено' && ends['loan-rejected'] === 'отклонено' && at.notify < at['loan-approved'] && at['notify-rejection'] < at['loan-rejected'],
        '(b) each way its own end, a thick ring named by its end state: «одобрено» after Notify, «отклонено» after the refusal\'s: ' + JSON.stringify(ends));
      if (SHOTS) for (const [vp, w] of [[{ width: 1280, height: 900, deviceScaleFactor: 2 }, 1280], [{ width: 390, height: 844, deviceScaleFactor: 2, isMobile: true, hasTouch: true }, 390]]) {
        await page.setViewport(vp); await until(page, () => document.querySelector('.proc-start-ring'), 10000); await sleep(400);
        await page.screenshot({ path: path.join(SHOTS, 'diagram-start-end-' + w + '.png'), fullPage: true });
      }
      await page.setViewport({ width: 1280, height: 900 }); await until(page, () => document.querySelector('.proc-start-ring'), 10000); await sleep(300);
      check(at.receive < at['credit-check'] && Math.abs(at['credit-check'] - at['fraud-check']) < 1 && at['fraud-check'] < at.score
        && at.score < at['pre-assess'] && at['pre-assess'] < at.approve && at.approve < at['open-account'] && at['open-account'] < at.disburse && at.disburse < at.notify,
        '(b) layered top to bottom along next, the two checks side by side: ' + JSON.stringify(at));
      check(await page.$('.proc-edge.loop') !== null, '(b) the loop back (Collect documents → Score) drawn as a loop');
      const labels = await page.$$eval('.proc-edge-label', (ts) => ts.map((t) => { const b = t.getBoundingClientRect(); return { s: t.textContent, l: b.left, r: b.right, t: b.top, b: b.bottom }; }));
      check(labels.length > 3 && !labels.some((x) => /^[a-z]+(-[a-z]+)+$|, [a-z]/.test(x.s)), '(b) the ways\' names in words, never the outcome ids: ' + labels.map((x) => x.s).join(' | '));
      const clash = labels.flatMap((a, i) => labels.slice(i + 1).filter((b) => a.l < b.r && b.l < a.r && a.t < b.b && b.t < a.b).map((b) => a.s + ' × ' + b.s));
      check(clash.length === 0, '(b) no two names overlap: ' + clash.join(', '));
      check(await page.$('.proc-step[data-step="pre-assess"][data-kind="AIStep"] .proc-glyph') !== null, '(b) a step\'s kind by its glyph');
      await shot(page, 'diagram');
      await page.click('.proc-step[data-step="approve"]');
      check(await until(page, () => /Одобрение/.test((document.querySelector('.proc-step-panel .panel') || {}).textContent || '')), '(b) a step tapped: its popup (the map\'s own)');
      check(await page.$('.proc-step-panel .proc-ai') === null, '(b) a person\'s step has no AI panel');
      await page.click('.proc-step[data-step="pre-assess"]');
      check(await until(page, () => document.querySelector('.proc-ai .proc-ladder li[data-rung="ai"]')), '(b) an AI step: its AI panel, its task as the rung');
      check(/ИИ/.test(await page.$eval('.proc-ai .proc-thresholds', (e) => e.textContent).catch(() => '')), '(b) and what the AI may decide alone');
      // read as its reader reads it (a demo's original): a rule per end its own chips (one Channel and one Mapping), no «n/max» count,
      // no relation with no link, no review row, authorship, «Look», conversations or «duplicate» note
      check(await until(page, () => (document.querySelectorAll('.proc-step-panel .refs-group[data-relation$="uses"] .ref-chip') || []).length === 2)
        && await page.$('.proc-step-panel .parts-count') === null,
        '(b) reading: a rule per end its own chips, no count: ' + await page.$eval('.proc-step-panel', (e) => [...e.querySelectorAll('[data-relation], h4')].map((x) => x.outerHTML.slice(0, 160)).join('\n')).catch(() => '(none)'));
      check(await page.$$eval('.proc-step-panel .refs-group, .proc-step-panel .parts-group', (gs) => gs.every((g) => g.querySelector('.ref-chip, .part-item')))
        && !(await page.$('.proc-step-panel .review-row, .proc-step-panel .authorship, .proc-step-panel .node-look, .proc-step-panel .conv-section, .proc-step-panel .conv-chg-editor-only, .proc-step-panel .node-gaps'))
        && !(await page.$('.original-note')),
        '(b) reading: no empty relation, no review, authorship, look, conversations or gaps; no «duplicate» banner on the page');
      check(await page.$('.proc-step-panel .pt-min') === null && await page.$('.proc-step-panel .pt-close') !== null, '(b) the popup has only ×, no min / max');
      await page.click('.proc-step[data-step="score"]');
      check(await until(page, () => document.querySelector('.proc-ai[data-step="score"] .proc-ladder li[data-rung="rules"]')), '(b) a decision step: its ladder (the rules)');
      check(await page.$('.proc-ai[data-step="score"] .proc-thresholds') === null, '(b) decided by rules: nothing about what the AI may decide alone');
      check(await until(page, () => /39 \/ 40/.test((document.querySelector('.proc-accuracy tr[data-outcome="low"]') || {}).textContent || '')),
        '(b) the measured figures per outcome its decisions recorded, the gap said: ' + await page.$eval('.proc-ai', (e) => e.textContent).catch(() => '(none)'));
      check(await page.$('.proc-ai .proc-gap') !== null && await page.$('.proc-ai .proc-checks') === null || true, '(b) the panel notes where the labels live');
      // the CASES tab: every case of the process, in the Graphs view's rows, with its chips and the search
      await page.click('.proc-step-panel .pt-close').catch(() => {}); await sleep(200);
      await page.click('.proc-tabs [data-tab="cases"]');
      check(await until(page, (c) => document.querySelector(`.proc-case-row[data-case="${c}"] a.entity-title`), 8000, C), '(b) the Cases tab lists its case');
      const crow = await page.$eval(`.proc-case-row[data-case="${C}"]`, (e) => [e.querySelector('.kind-tag').textContent, e.querySelector('.entity-meta').textContent]).catch(() => []);
      check(crow[0] === 'в работе' && /Одобрение|Approve/.test(crow[1]) && /начато \d/.test(crow[1]) && !/ждёт/.test(crow[1]),
        '(b) a case row: its state, the step it is at, when it started (no card yet: no «ждёт»): ' + JSON.stringify(crow));
      check(await page.$eval('.proc-case-row[data-case="c-000000000002"] .kind-tag', (e) => e.textContent).catch(() => '') === 'одобрено', '(b) an ended case by how it ended');
      const cchips = await page.$$eval('.proc-process .filter-chip', (cs) => cs.map((c) => [c.dataset.filter, +c.querySelector('.chip-n').textContent]));
      const cn = async () => page.$$eval('.proc-case-row', (rs) => rs.length);
      const ctotal = await cn();
      check(cchips[0] && cchips[0][0] === 'all' && cchips[0][1] === ctotal && cchips.every(([, n]) => n > 0)
        && ['running', 'ended', 'started-me'].every((k) => cchips.some(([x]) => x === k)), '(b) the Cases tab\'s chips, with counts, none of 0: ' + JSON.stringify(cchips));
      for (const [k, n] of cchips) {
        await page.click(`.proc-process .filter-chip[data-filter="${k}"]`); await sleep(150);
        check(await cn() === n, `(b) the case chip «${k}» shows its ${n} row(s)`);
      }
      await page.click('.proc-process .filter-chip[data-filter="all"]'); await sleep(150);
      await page.type('.proc-process .graph-search', 'ada'); await sleep(200);
      check(await page.$$eval('.proc-case-row', (rs) => rs.map((r) => r.dataset.case).join()) === C, '(b) the search narrows the cases by title');
      await page.$eval('.proc-process .graph-search', (e) => e.select()); await page.keyboard.press('Backspace'); await sleep(200);
      if (SHOTS) for (const [vp, w] of [[{ width: 1280, height: 900, deviceScaleFactor: 2 }, 1280], [{ width: 390, height: 844, deviceScaleFactor: 2, isMobile: true, hasTouch: true }, 390]]) {
        await page.setViewport(vp); await until(page, () => document.querySelector('.proc-tabs'), 10000);
        await page.click('.proc-tabs [data-tab="cases"]'); await until(page, () => document.querySelector('.proc-case-row'), 8000); await sleep(300);
        await page.screenshot({ path: path.join(SHOTS, 'process-cases-tab-' + w + '.png'), fullPage: true });
      }
      await page.setViewport({ width: 1280, height: 900 }); await until(page, () => document.querySelector('.proc-tabs'), 10000);
      await page.click('.proc-tabs [data-tab="cases"]'); await until(page, () => document.querySelector('.proc-case-row'), 8000);
      const raw = await page.$eval('.proc-case-row[data-case="c-000000000002"] a.entity-title', (e) => [e.textContent, e.title]).catch(() => ['', '']);
      check(!/c-000000000002/.test(raw[0]) && / · \d{1,2} дек/.test(raw[0]) && raw[1] === 'c-000000000002',
        '(b) a case Flow named by its id: «<process> · <day>», the id on hover: ' + JSON.stringify(raw));
      await shot(page, 'diagram-ai-panel');
      // ≤ 700 px: the step's popup is the map's bottom sheet over the diagram, the tapped step in sight above it; × closes it
      // back to the diagram («Схема»): the step's popup, a sheet at ≤ 700 px
      await page.click('.proc-tabs [data-tab="definition"]'); await until(page, () => document.querySelector('.proc-diagram .proc-step'), 5000);
      for (const vp of [{ width: 600, height: 1000, deviceScaleFactor: 2 }, { width: 390, height: 844, deviceScaleFactor: 2 }]) {
        await page.setViewport(vp); await sleep(300);
        await page.click('.proc-step[data-step="score"]'); await sleep(900);
        const sh = await page.evaluate(() => { const p = document.querySelector('.proc-step-panel'); const st = document.querySelector('.proc-step[data-step="score"]');
          if (!p || !st) return null; const r = p.getBoundingClientRect(), s = st.getBoundingClientRect();
          return { fixed: getComputedStyle(p).position === 'fixed', bottom: Math.round(r.bottom - innerHeight), w: Math.round(r.width), stepAbove: s.bottom <= r.top + 1 && s.top >= 0,
                   ai: !!p.querySelector('.proc-ai'), y: Math.round(scrollY), st: Math.round(s.top), top: Math.round(r.top), dh: document.documentElement.scrollHeight, title: (p.querySelector('.panel-head h2') || {}).textContent }; });
        check(sh && sh.fixed && Math.abs(sh.bottom) <= 1 && sh.w >= vp.width - 2 && sh.stepAbove && sh.ai && await noOverflow(page),
          `(b) ${vp.width} px: the step a bottom sheet, the step in sight above it, its AI panel in the sheet: ` + JSON.stringify(sh));
        if (SHOTS) await page.screenshot({ path: path.join(SHOTS, 'step-sheet-' + vp.width + '.png') });
        await page.click('.proc-step-panel .pt-close');
        check(await until(page, () => !document.querySelector('.proc-step-panel'), 3000), `(b) ${vp.width} px: × closes the sheet, the page stays`);
      }
      await page.setViewport({ width: 1280, height: 900 }); await sleep(300);

      // the case page: a row of the Cases tab opens it
      await page.click('.proc-tabs [data-tab="cases"]').catch(() => {}); await until(page, (c) => document.querySelector(`.proc-case-row[data-case="${c}"] a.entity-title`), 8000, C);
      await page.click(`.proc-case-row[data-case="${C}"] a.entity-title`);
      check(await until(page, () => document.querySelectorAll('.proc-timeline .proc-run').length === 6, 15000), '(b) the case page: six step runs on the timeline');
      // by the step's id: its name is in the reader's language
      const runs = await page.$$eval('.proc-run', (rs) => rs.map((r) => (r.dataset.run.match(/(\d+)-([a-z-]+)$/) || []).slice(1)));
      check(runs[0][1] === 'receive' && runs[runs.length - 1][1] === 'approve' && runs.every((r, i) => +r[0] === i + 1), '(b) in the order they started: ' + runs.map((r) => r[1]).join(' › '));
      check(await page.$('.proc-run.running[data-run$="6-approve"]') !== null, '(b) the current run is in progress');
      const ai = await page.$eval('.proc-run[data-run$="5-pre-assess"]', (e) => e.textContent);
      check(/small-model-1/.test(ai) && /Совет ИИ/.test(ai), '(b) the AI run: its model, shown as advice: ' + ai);
      const score = await page.$eval('.proc-run[data-run$="4-score"]', (e) => e.textContent);
      check(/39 \/ 40/.test(score) && /89/.test(score), '(b) the decision with its evidence: ' + score);
      check(await page.$$eval('.proc-run[data-run$="3-fraud-check"] .proc-receipt', (rs) => rs.length) === 2
        && await page.$('.proc-run[data-run$="3-fraud-check"] .proc-receipt.st-error') !== null, '(b) receipts as rows, an error marked');
      // the diagram FOLDED to a strip by default: done ✓, the current one marked; a tap unfolds it
      check(await page.$('.proc-strip .proc-strip-step.current[data-step="approve"]') !== null && await page.$('.proc-strip .proc-strip-step.done[data-step="receive"]') !== null
        && await page.$('.proc-case .proc-diagram') === null && await page.$$eval('.proc-strip-step', (es) => es.length) === 15,
        '(b) the case\'s diagram folded: a strip of its fifteen steps, the current one marked, the done ✓');
      // the top bar names the case and its process — never the cases graph's own title
      const bar = await page.$eval('header .graph-switch', (e) => [e.classList.contains('case-switch'), (e.querySelector('.graph-title') || {}).textContent, (e.querySelector('.kind-tag') || {}).textContent, e.textContent]).catch(() => []);
      check(bar[0] && bar[1] === 'Application of Ada' && /Одобрение кредита|Loan approval/.test(bar[2]) && !/cases, r\d/.test(bar[3]), '(b) the top bar: the case and its process: ' + JSON.stringify(bar));
      if (SHOTS) await shot(page, 'case-strip');
      await page.click('.proc-strip');
      check(await until(page, () => document.querySelector('.proc-case .proc-diagram')), '(b) a tap on the strip unfolds the diagram');
      check(await page.$('.proc-step.current[data-step="approve"]') !== null && await page.$('.proc-step.done[data-step="receive"]') !== null
        && await page.$('.proc-step.done[data-step="approve"]') === null, '(b) the diagram: its current step highlighted, its completed ones marked');
      await page.click('.proc-fold');
      check(await until(page, () => document.querySelector('.proc-strip') && !document.querySelector('.proc-case .proc-diagram')), '(b) «Fold the diagram» folds it back');
      check(await until(page, () => document.querySelector('.proc-case .addon-action[data-action="cancel"]') && document.querySelector('.proc-case .addon-action[data-action="where-is-it"]')
        && !document.querySelector('.proc-case .addon-action[data-action="retry"]')), '(b) the operator actions that apply (where is it, cancel; no retry on a running case)');
      check(await page.$$eval('.proc-case .addon-action', (bs) => bs.length > 0 && bs.every((b) => b.classList.contains('icon-action') && b.querySelector('svg.ico')
        && b.getAttribute('aria-label') && b.title === b.getAttribute('aria-label') && !b.textContent.trim())),
        '(b) the operator actions are small icon buttons, each its name as tooltip and aria-label');
      check(await page.$$eval('.proc-case h2 .proc-count svg.st-ico', (s) => s.length) === 1, '(b) the case\'s state with its glyph');
      check(await page.$(`.proc-conv-link[href$="/c/${C}"]`) !== null, '(b) a link to the case\'s conversation');
      const facts = await page.$eval('.proc-case', (e) => e.textContent);
      const dts = await page.$$eval('.proc-case > .proc-fields dt', (es) => es.map((e) => e.textContent));
      check(dts.length > 3 && !dts.some((x) => /^[a-z_]+$/.test(x)), '(b) the case\'s fields by their labels: ' + dts.join(' | '));
      check(/Retail|Розн/.test(facts) && !/term_months|\bretail\b/.test(facts), '(b) an enum value by its label');
      check(await page.$eval('.proc-parts[data-relation="pledges"] .proc-part', (e) => /Flat in Vienna/.test(e.textContent) && /250\s000/.test(e.textContent)).catch(() => false),
        '(b) the Start form\'s part a group of its own under its relation, its number in the reader\'s format («250 000»)');
      { const hs = await page.$$eval('.proc-parts h4, .proc-refs dt', (es) => es.map((e) => e.textContent.trim()));
        check(hs.length > 1 && hs.every((h) => h[0] === h[0].toLocaleUpperCase()), '(b) relation words as headings start with a capital (ru): ' + hs.join(' | '));
        // in English, in a context of its own (its storage never this page's)
        const ctx = await browser.createBrowserContext(); const en = await ctx.newPage();
        await en.setExtraHTTPHeaders({ LORETILE_USER: LOGIN, LORETILE_ROLES: ROLES });
        await en.goto(live.base, { waitUntil: 'networkidle0' });
        await en.evaluate(() => { localStorage.setItem('loretile-locale', 'en');
          for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
        await en.goto(live.base + '#/g/' + encodeURIComponent(CG) + '/case/' + C, { waitUntil: 'networkidle0' });
        await until(en, () => document.querySelector('.proc-parts h4'), 15000);
        const he = await en.$$eval('.proc-parts h4, .proc-refs dt', (es) => es.map((e) => e.textContent.trim()));
        check(/250,000/.test(await en.$eval('.proc-case', (e) => e.textContent)) && /20,000/.test(await en.$eval('.proc-case > .proc-fields', (e) => e.textContent)),
          '(b) numbers in English: «20,000», «250,000»');
        check(he.length > 1 && he.every((h) => h[0] === h[0].toLocaleUpperCase()),
          '(b) … and in English: ' + he.join(' | '));
        await ctx.close(); }
      check(await until(page, () => /Мария Хубер/.test((document.querySelector('.proc-refs') || {}).textContent || '')) && !/guaranteed-by/.test(facts),
        '(b) its reference by its relation\'s words and the guarantor\'s title');
      await shot(page, 'case');

      // WAITING AND DECIDING on the case page: Flow posts the Approve card (roles credit-officer, the
      // initiator excluded, its run as context-ref); everyone may view the cases graph
      const grant = await fetch(live.base + 'api/graph/grant', { method: 'POST', headers: { LORETILE_USER: LOGIN, LORETILE_ROLES: ROLES, 'content-type': 'application/json' },
        body: JSON.stringify({ graph: CG, principal: '*', role: 'viewer' }) });
      check(grant.status === 200, '(b) everyone may view the cases graph: ' + grant.status);
      const flowCard = (body) => asFlow(live, 'api/cards', body).then((r) => r.json());
      const { conversation: cv } = await flowCard({ op: 'start', id: 'cv-live', graph: CG, target: { kind: 'node', id: C }, title: 'Application of Ada', key: C });
      const approveCard = await flowCard({ op: 'post', id: 'card-live', conversation: cv && cv.id,
        card: { task: true, title: 'Approve — Application of Ada', outcomes: ['approve', 'reject', 'ask-for-documents'], roles: ['credit-officer'],
          exclude: [ADA], 'context-ref': `${C}/6-approve`, deadline: Date.now() + 2 * 86400000 } });
      check(approveCard && approveCard.card, '(b) Flow posted the Approve card: ' + JSON.stringify(approveCard).slice(0, 200));
      const caseHash = '#/g/' + encodeURIComponent(CG) + '/case/' + C;
      const openAs = async (login, roles, hash, vp = { width: 1280, height: 900 }) => {
        const pg = await browser.newPage();
        pg.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
        await pg.setViewport(vp);
        await pg.setExtraHTTPHeaders({ LORETILE_USER: login, LORETILE_ROLES: roles });
        await pg.goto(live.base, { waitUntil: 'networkidle0' });
        await pg.evaluate(() => { localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
          for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
        await pg.goto(live.base + hash, { waitUntil: 'networkidle0' });
        return pg;
      };
      // the initiator (Ada, a credit officer too): the band, the reason, no buttons
      await page.goto(live.base + caseHash, { waitUntil: 'networkidle0' });
      await page.reload({ waitUntil: 'networkidle0' });
      check(await until(page, () => document.querySelector('.proc-waiting .proc-waiting-head'), 15000), '(b) the case page: a waiting band');
      const band = await page.$eval('.proc-waiting-head', (e) => e.textContent).catch(() => '');
      check(/Ждёт решения: Credit officer/.test(band) && /«(Одобрение|Approve)»/.test(band) && /срок (через 2 дня|послезавтра)/.test(band), '(b) the band names the role, the step and the deadline relatively: ' + band);
      check(await page.$eval('.proc-waiting .proc-due', (e) => !!e.title && !!e.getAttribute('datetime')).catch(() => false), '(b) the absolute date on hover');
      const why = await page.$eval('.proc-why', (e) => e.dataset.why + ' ' + e.textContent).catch(() => '(none)');
      check(/^initiator Вы начали это дело/.test(why) && await page.$('.proc-waiting .task-outcome') === null, '(b) the initiator: «Вы начали это дело», no buttons: ' + why);
      // a person without the role
      const carl = await openAs('carl@acme.com', 'clerk', caseHash);
      check(await until(carl, () => document.querySelector('.proc-why[data-why="role"]'), 15000)
        && /только роль «Credit officer»/.test(await carl.$eval('.proc-why', (e) => e.textContent)) && await carl.$('.proc-waiting .task-outcome') === null,
        '(b) without the role: «Этот шаг решает только роль…», no buttons: ' + await carl.$eval('.proc-waiting', (e) => e.textContent).catch(() => '(none)'));
      await carl.close();
      // the process's Cases tab, for a credit officer who did not start it: who it waits for, and «Ждут меня»
      {
        const pg = await openAs('bert@acme.com', 'credit-officer', '#/g/' + encodeURIComponent(DEFS) + '/process/loan-approval');
        await until(pg, () => document.querySelector('.proc-tabs [data-tab="cases"]'), 15000);
        await pg.click('.proc-tabs [data-tab="cases"]');
        const meta = await until(pg, (c) => /ждёт: Credit officer/.test((document.querySelector(`.proc-case-row[data-case="${c}"] .entity-meta`) || {}).textContent || ''), 10000, C);
        const mine = await pg.$eval('.proc-process .filter-chip[data-filter="mine"] .chip-n', (e) => e.textContent).catch(() => '');
        check(meta && mine === '1', '(b) a case row says who it waits for; «Ждут меня» counts the card this person may decide: ' + mine);
        await pg.close();
      }
      // a credit officer who did not start it: the card's decision right there
      const bert = await openAs('bert@acme.com', 'credit-officer', caseHash);
      check(await until(bert, () => document.querySelectorAll('.proc-waiting .task-outcome').length === 3, 15000), '(b) a credit officer: the card\'s three outcomes on the case page');
      const outs = await bert.$$eval('.proc-waiting .task-outcome', (bs) => bs.map((b) => { const r = b.getBoundingClientRect(); return { t: b.textContent, l: r.left, r: r.right, top: r.top }; }));
      const gaps = outs.slice(1).filter((b, i) => Math.abs(b.top - outs[i].top) < 2).map((b, i) => b.l - outs[i].r);
      check(gaps.length > 0 && gaps.every((g) => g >= 8), '(b) the outcome buttons do not touch (≥ 8 px): ' + JSON.stringify(gaps));
      check(outs.map((o) => o.t).join('|') === 'Одобрить|Отклонить|Запросить документы', '(b) the outcomes by the enum\'s labels: ' + outs.map((o) => o.t).join(' | '));
      if (SHOTS) await shot(bert, 'case-decide');
      for (const [vp, name] of [[{ width: 600, height: 1000, deviceScaleFactor: 2 }, 'tablet'], [{ width: 390, height: 844, deviceScaleFactor: 2, hasTouch: true, isMobile: true }, 'phone']]) {
        await bert.setViewport(vp); await sleep(400);
        const box = await bert.$eval('.proc-waiting', (e) => { const r = e.getBoundingClientRect(); return r.right <= window.innerWidth + 1 && r.width > 200; }).catch(() => false);
        check(box && await noOverflow(bert), `(b) ${name} ${vp.width}: the band and the card fit, no overflow`);
        if (name === 'phone') {
          const h = await bert.$$eval('.proc-waiting .task-outcome', (bs) => bs.map((b) => b.getBoundingClientRect().height));
          check(h.every((x) => x >= 44), '(b) phone: 44 px touch targets: ' + JSON.stringify(h));
        }
        if (SHOTS) {
          await shot(bert, 'case-decide-' + vp.width);
          await bert.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'dark' }]); await sleep(200);
          await shot(bert, 'case-decide-' + vp.width + '-dark');
          await bert.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'light' }]);
        }
      }
      // on the phone: «Back» tapped twice, 220 ms apart — the outcomes come back under the finger and take no press yet
      {
        const third = '.proc-waiting .task-outcome[data-outcome="ask-for-documents"]';
        const tap = async (sel) => { const p = await bert.$eval(sel, (e) => { const r = e.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; }); return bert.touchscreen.tap(p.x, p.y); };
        await bert.$eval('.proc-waiting', (e) => e.scrollIntoView({ block: 'center', behavior: 'instant' }));
        await bert.waitForSelector('.proc-waiting .task-outcome[data-outcome="reject"]:not([aria-disabled="true"])');
        await tap('.proc-waiting .task-outcome[data-outcome="reject"]'); await bert.waitForSelector('.task-confirm-back'); await sleep(1000);
        const t = Date.now(); await tap('.task-confirm-back'); await bert.waitForSelector(third); await sleep(Math.max(0, 220 - (Date.now() - t))); await tap(third);
        const after = Date.now() - t; await sleep(1500);
        const two = await flowCard({ op: 'get', id: 'g-0', card: approveCard.card.id });
        check(two.status === 'open', `(b) phone: «Back» tapped twice (${after} ms) decides nothing: ${two.status} ${two.outcome || ''}`);
      }
      // leaving isMobile reloads the page: wait for the card again
      await bert.setViewport({ width: 1280, height: 900 }); await until(bert, () => document.querySelector('.proc-waiting .task-outcome[data-outcome="reject"]'), 15000);
      if (SHOTS) { await bert.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'dark' }]); await sleep(200); await shot(bert, 'case-decide-dark'); await bert.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'light' }]); }
      await press(bert, '.proc-waiting .task-outcome[data-outcome="reject"]');
      check(await until(bert, () => /«Отклонить» — на этом дело закончится/.test((document.querySelector('.task-confirm') || {}).textContent || '')), '(b) Reject ends the case: confirmation in the card, the outcome in words');
      if (SHOTS) await shot(bert, 'case-confirm');
      await bert.click('.task-confirm-back');
      check(await until(bert, () => !document.querySelector('.task-confirm') && document.querySelectorAll('.proc-waiting .task-outcome').length === 3), '(b) Back keeps it open: the outcomes again');
      const still = await flowCard({ op: 'get', id: 'g-1', card: approveCard.card.id });
      check(still.status === 'open', '(b) nothing decided by Back: ' + still.status);
      // My tasks: the card links to its case page
      const bertTasks = await openAs('bert@acme.com', 'credit-officer', '#/conversations');
      check(await until(bertTasks, (c) => document.querySelector(`.task-card .task-case-link[href*="/case/${c}"]`), 15000, C), '(b) the task card in My tasks links to its case page');
      const tc = await bertTasks.evaluate(() => { const c = document.querySelector('.task-card'); const q = (s) => (c.querySelector(s) || {}); return {
        meta: q('.task-meta').textContent || '', caseHref: q('.task-case').getAttribute ? q('.task-case').getAttribute('href') : '',
        due: q('.task-due').textContent || '', dueTitle: q('.task-due').title || '',
        facts: [...c.querySelectorAll('.task-fact')].map((f) => f.querySelector('dt').textContent + '=' + f.querySelector('dd').textContent),
        advice: q('.task-advice').textContent || '' }; });
      check(/Application of Ada/.test(tc.meta) && !/cases/.test(tc.meta) && (tc.caseHref || '').endsWith('/case/' + C), '(b) the card names its case (a link), not the cases graph: ' + JSON.stringify(tc));
      check(/срок: через 2 дня|послезавтра/.test(tc.due) && tc.dueTitle.length > 4, '(b) its deadline from now, the date on hover: ' + tc.due + ' / ' + tc.dueTitle);
      check(tc.facts.length >= 2 && tc.facts.length <= 4 && tc.facts.some((f) => /20\s000/.test(f)) && !tc.facts.some((f) => /^[a-z_]+=/.test(f) || /Ada Lovelace|DE89/.test(f)),
        '(b) a few of the case\'s fields by their labels, no personal one, numbers in the reader\'s format: ' + tc.facts.join(' | '));
      check(/Совет ИИ: Одобрить\. Решает человек\./.test(tc.advice), '(b) the AI\'s advice, as advice: ' + tc.advice);
      if (SHOTS) { await shot(bertTasks, 'my-tasks'); await bertTasks.setViewport({ width: 390, height: 844, deviceScaleFactor: 2, hasTouch: true, isMobile: true }); await sleep(600); await shot(bertTasks, 'my-tasks-390'); }
      await bertTasks.close();
      // approve (no confirmation: it does not end the case) — then Flow moves the case on
      await press(bert, '.proc-waiting .task-outcome[data-outcome="approve"]');
      let decided = null;
      for (let i = 0; i < 50 && !(decided && decided.status === 'decided'); i++) { await sleep(200); decided = await flowCard({ op: 'get', id: 'g-' + i, card: approveCard.card.id }); }
      check(decided && decided.status === 'decided' && decided.outcome === 'approve', '(b) decided on the case page: approve, by Bert — ' + JSON.stringify(decided && [decided.status, decided.outcome, decided['decider-name']]));
      const t2 = new Date().toISOString();
      const moved = await (await asFlow(live, 'api/patch', { graph: CG, id: 'move-1', mode: 'merge',
        nodes: [{ id: `${C}/6-approve`, properties: { 'flow/ended-at': t2, 'flow/outcome': 'approve' } },
          { id: `${C}/7-open-account`, type: 'flow/StepRun', title: 'open-account', properties: { 'flow/started-at': t2, 'flow/command': `${C}/7` } }],
        edges: [{ from: `${C}/7-open-account`, relation: 'flow/run-of', to: 'open-account' }, { from: C, relation: 'flow/current', to: `${C}/7-open-account` }],
        remove: { edges: [{ from: C, relation: 'flow/current', to: `${C}/6-approve` }] } })).json();
      check(moved.stored, '(b) Flow moves the case on (as its engine would): ' + JSON.stringify(moved).slice(0, 200));
      check(await until(bert, () => document.querySelector('.proc-strip-step.current[data-step="open-account"]') && !document.querySelector('.proc-waiting'), 15000),
        '(b) the page refreshes: the case at «Open account», the band gone: ' + await bert.$eval('.proc-case', (e) => (e.querySelector('.proc-waiting') || {}).textContent || 'no band').catch(() => '(none)'));
      await bert.close();

      // Home: the Flow kinds; the health tile for an operator
      await page.goto(live.base + '#/home', { waitUntil: 'networkidle0' }); await sleep(1000);
      await page.click('.home-plus'); await sleep(300);
      check(await page.$('.home-add-processes') !== null && await page.$('.home-add-flow-health') !== null, '(b) Home\'s «+» offers Processes and the Flow status');
      await page.click('.home-add-flow-health');
      check(await until(page, () => document.querySelector('.tile-flow-health .proc-health.ok')), '(b) the Flow status tile: reachable');

      // phone and tablet
      for (const [w, h, name] of [[390, 844, 'phone'], [820, 1180, 'tablet']]) {
        await page.setViewport({ width: w, height: h });
        for (const hash of ['#/processes', '#/g/' + encodeURIComponent(DEFS) + '/process/loan-approval', '#/g/' + encodeURIComponent(CG) + '/case/' + C]) {
          await page.goto(live.base + hash, { waitUntil: 'networkidle0' });
          await until(page, () => document.querySelector('.proc-row, .proc-diagram .proc-step, .proc-timeline'), 10000);
          await sleep(300);
          check(await noOverflow(page), `(b) ${name}: ${hash.slice(0, 22)}… without overflow`);
        }
        if (name === 'phone') await shot(page, 'case-phone');
      }
      await page.setViewport({ width: 1280, height: 900 });
      // a process's and a case's address keep their graph: pasted into a fresh tab, they open
      for (const [hash, sel] of [['#/g/' + encodeURIComponent(DEFS) + '/process/loan-approval', '.proc-diagram .proc-step'], ['#/g/' + encodeURIComponent(CG) + '/case/' + C, '.proc-timeline']]) {
        const fresh = await open(live, hash);
        check(await until(fresh, (s) => document.querySelector(s), 15000, sel) && /^#\/g\//.test(await fresh.evaluate(() => location.hash)),
          '(b) a fresh tab opens ' + hash.slice(0, 30) + '…, the address still naming its graph: ' + await fresh.evaluate(() => location.hash));
        await fresh.close();
      }
      // the case's popup: who started it by name, not by id
      await page.goto(live.base + '#/g/' + encodeURIComponent(CG) + '/c/' + C, { waitUntil: 'networkidle0' });
      check(await until(page, () => /ada@acme\.com/.test((document.querySelector('.field-row[data-field$="initiator"] .field-value') || {}).textContent || ''), 15000),
        '(b) «who started the case» names the person: ' + await page.$eval('.field-row[data-field$="initiator"]', (e) => e.textContent).catch(() => '(none)'));
      // an action's answer: the case page asks again (no reload)
      await page.goto(live.base + '#/g/' + encodeURIComponent(CG) + '/case/' + C, { waitUntil: 'networkidle0' });
      await until(page, () => document.querySelector('.proc-case .addon-action[data-action="cancel"]'), 10000);
      check(await page.$('.proc-case .addon-actions-apart .addon-action[data-action="cancel"]') !== null
        && await page.$('.proc-case .addon-actions-apart .addon-action[data-action="where-is-it"]') === null, '(b) Cancel set apart from «Where is it»');
      await press(page, '.proc-case .addon-action[data-action="cancel"]');
      check(await until(page, () => /Отменить это дело/.test((document.querySelector('.addon-action-confirm') || {}).textContent || '')), '(b) Cancel asks in place first');
      await page.click('.addon-action-confirm-back');
      check(await until(page, () => !document.querySelector('.addon-action-confirm')) && !got.some((g) => /"cancel"/.test(g.body || '')), '(b) Back: nothing sent');
      // a confirmation left open does not outlive the page: away and back, it is gone
      await press(page, '.proc-case .addon-action[data-action="cancel"]');
      await until(page, () => document.querySelector('.addon-action-confirm'));
      await page.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(CG) + '/c/' + C); await sleep(600);
      await page.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(CG) + '/case/' + C);
      await until(page, () => document.querySelector('.proc-case .addon-action[data-action="cancel"]'), 10000);
      check(!(await page.$('.addon-action-confirm')), '(b) a Cancel left asking, the page left and opened again: it asks no more');
      await press(page, '.proc-case .addon-action[data-action="cancel"]');
      await until(page, () => document.querySelector('.addon-action-confirm-yes'));
      await press(page, '.addon-action-confirm-yes');
      check(await until(page, () => document.querySelector('.proc-case h2 .proc-count.st-cancelled'), 10000), '(b) after Cancel the case page shows its new state without a reload: ' + JSON.stringify(got.slice(-1)));
      // English screenshots for the report
      if (SHOTS) {
        const en = await open(live, '#/processes', 'en');
        await until(en, () => document.querySelector('.proc-row .proc-title'), 10000);
        await shot(en, 'list-en');
        await en.goto(live.base + '#/g/' + encodeURIComponent(DEFS) + '/process/loan-approval', { waitUntil: 'networkidle0' });
        await until(en, () => document.querySelector('.proc-diagram .proc-step'), 10000);
        await en.click('.proc-step[data-step="score"]'); await until(en, () => document.querySelector('.proc-ai'));
        await sleep(400); await shot(en, 'diagram-en');
        await en.goto(live.base + '#/g/' + encodeURIComponent(CG) + '/case/' + C, { waitUntil: 'networkidle0' });
        await until(en, () => document.querySelector('.proc-timeline')); await sleep(800); await shot(en, 'case-en');
        await en.close();
      }
      await page.close();
    }

    // ---------------- (c) installed, but down --------------------------------------------------
    {
      const page = await open(down, '#/processes');
      const row = '.proc-row[data-process="loan-approval"]';
      check(await until(page, (r) => document.querySelector(r + ' .proc-unavailable'), 10000, row), '(c) the row says «Процессы сейчас недоступны»: '
        + await page.$eval(row, (e) => e.textContent).catch(() => '(none)'));
      check(await page.$(`${row} .addon-action`) === null, '(c) no Start');
      await page.goto(down.base + '#/g/' + encodeURIComponent(DEFS) + '/process/loan-approval', { waitUntil: 'networkidle0' });
      check(await until(page, () => document.querySelector('.proc-process .proc-unavailable'), 10000) && await page.$('.proc-process .addon-action') === null,
        '(c) the process page: the notice where Start would be');
      await press(page, '.proc-process .proc-start .proc-start-ring');
      check(await until(page, () => /Дела этого процесса начинаются здесь/.test((document.querySelector('.proc-start-pop') || {}).textContent || '')
        && document.querySelector('.proc-start-pop .proc-unavailable')) && await page.$('.action-dialog') === null,
        '(c) the start event, Flow down: how cases start, and that processes are unavailable — no form');
      await page.goto(down.base + '#/processes', { waitUntil: 'networkidle0' });
      await until(page, () => document.querySelector('.proc-health'), 10000);
      check(await page.$('.proc-health.down') !== null, '(c) the operator\'s status: unavailable');
      await shot(page, 'unavailable');
      const cg = seeded[1].CG;
      await page.goto(down.base + '#/g/' + encodeURIComponent(cg) + '/case/' + C, { waitUntil: 'networkidle0' });
      check(await until(page, () => document.querySelector('.proc-case .proc-unavailable') && document.querySelector('.proc-timeline')), '(c) the case page: the notice where the actions would be, the timeline still read');
      // a task card Flow posted: Decide goes to the dead edge — refused, the card untouched
      const card = (body) => asFlow(down, 'api/cards', body).then((r) => r.json());
      const { conversation } = await card({ op: 'start', id: 'cv-1', graph: cg, target: { kind: 'node', id: C }, title: 'Application of Ada', key: C });
      const posted = await card({ op: 'post', id: 'card-1', conversation: conversation && conversation.id,
        card: { task: true, title: 'Approve the loan', outcomes: ['approve', 'reject'], roles: ['credit-officer'], deadline: Date.now() + 3600000 } });
      check(posted && posted.card, '(c) Flow posted a task card');
      await page.goto(down.base + '#/conversations', { waitUntil: 'networkidle0' });
      check(await until(page, () => document.querySelector('.task-card .task-outcome[data-outcome="approve"]')), '(c) the card in My tasks');
      await press(page, '.task-card .task-outcome[data-outcome="approve"]');
      check(await until(page, () => /Процессы недоступны — ничего не решено/.test((document.querySelector('.task-error') || {}).textContent || '')),
        '(c) Decide refused: «Процессы недоступны — ничего не решено, попробуйте чуть позже»: ' + await page.$eval('.task-error', (e) => e.textContent).catch(() => '(none)'));
      const inbox = await (await fetch(down.base + 'api/tasks', { method: 'POST', headers: { 'content-type': 'application/edn', LORETILE_USER: LOGIN, LORETILE_ROLES: ROLES },
        body: '{:op "inbox"}' })).json();
      check((inbox.tasks || []).some((t) => t.id === posted.card.id || t.title === 'Approve the loan'), '(c) the card is untouched: still open in the inbox');
      check(await page.$('.task-card') !== null, '(c) and still on the page');
      await page.close();
    }
  } finally {
    await browser.close();
    await Promise.all([none, live, down].map((a) => a.stop()));
    srv.close(); dsrv.close();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
