// «Lending», Flow's demo (wiki/Flow.md § 16, kg/demo/build_lending.py) on the
// shipped pack «Flow» (build_pack_flow.py): listed with the examples in English;
// its definitions graph opens read-only and its map shows the process «Loan
// approval» — six steps, the loop back from «Collect documents» to «Score»; the
// «Loan application» type marks its three personal fields; the ontology page
// names the Flow pack's version it includes, and the pack's own page lists 1.0.1.
// Usage: node test/lending-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const DEFS = 'urn:loretile:demo:lending', ONTO = 'urn:loretile:demo:lending-model', FLOW = 'urn:loretile:pack:flow';

(async () => {
  // the demos seeded in English — the demo's own language
  const app = await startApp({ demos: true, env: { APP_DEMOS_LOCALE: 'en' } });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'en');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);
  const current = () => page.evaluate(() => cljs.core.deref(loretile.store.current));
  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');

  // --- listed: two examples in English, the pack a model row of its own -------------------
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
  const rows = await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')]
    .map((r) => ({ t: r.querySelector('.entity-title').textContent, ex: !!r.querySelector('.example-tag') })));
  const row = (t) => rows.find((r) => r.t === t);
  check(row('Lending ontology')?.ex && row('Lending — processes')?.ex, 'the Graphs view lists «Lending» as examples, in English: ' + JSON.stringify(rows.filter((r) => /Lending/.test(r.t))));
  check(!!row('Flow') && !row('Flow').ex, 'the Flow pack is listed, no example: ' + JSON.stringify(row('Flow')));

  // --- the definitions: read-only, the process on the map ---------------------------------
  check(await G.openDemo(page, BASE, /^Lending — processes$/), 'the definitions open from their row');
  await app.loaded(page); await sleep(1500);
  check(await current() === DEFS && await page.$('.app.read-only') !== null && await page.$('.rail .nav-add') === null,
    'the original opens read-only: no add on the rail');
  const titles = await page.evaluate(() => [...document.querySelectorAll('svg.graph g.node')].map((g) => g.textContent).join(' | '));
  const steps = ['Receive', 'Score', 'Approve', 'Collect documents', 'Open account', 'Notify'];
  check(steps.every((s) => titles.includes(s)) && titles.includes('Loan approval'), 'the map shows the process and its six steps: ' + titles);
  const log = await page.evaluate((id) => loretileLog(id), DEFS);
  check(/:edge-set "collect-documents" :flow\/next "score"/.test(log) && /:edge-set "score" :flow\/next "approve"/.test(log)
    && /:edge-set "approve" :flow\/next "collect-documents" \{[^}]*"flow\/outcomes" \["ask-for-documents"\]/.test(log),
  'Approve → Collect documents on «ask for documents», then back to Score: the loop');
  const linked = await page.evaluate(() => document.querySelectorAll('svg.graph line.edge').length);
  check(linked >= 7, 'its transitions are drawn: ' + linked + ' links');

  // --- the ontology: Loan application's personal fields, the pack's version ---------------
  check(await G.openDemo(page, BASE, /^Lending ontology$/), 'the ontology opens from its row');
  await app.loaded(page); await sleep(800);
  check(await current() === ONTO, 'it is the lending ontology');
  await page.goto(BASE + '#/c/LoanApplication', { waitUntil: 'networkidle0' }); await sleep(1500);
  const personal = await page.evaluate(() => [...document.querySelectorAll('.json-flag')]
    .filter((x) => /personal/.test(x.getAttribute('aria-label') || '') && x.checked).length);
  check(personal === 3, 'Loan application marks three fields personal (name, birth date, IBAN): ' + personal);
  check(/applicant_name/.test(await text('.panel')) && /iban/.test(await text('.panel')), 'its personal fields are named in the popup');
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(1200);
  const incl = await text('.includes');
  check(/urn:loretile:pack:flow:1\.0\.1/.test(incl) && /urn:loretile:pack:core:1\.0\.0/.test(incl), 'it includes Flow 1.0.1 and Core 1.0.0: ' + incl);

  // --- the pack's own page: its published version ------------------------------------------
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(500);
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-title')].find((e) => e.textContent === 'Flow').click());
  await app.loaded(page); await sleep(800);
  check(await current() === FLOW, 'the Flow pack opens');
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(1200);
  check(/1\.0\.1/.test(await text('.version-list')), 'its page lists version 1.0.1: ' + await text('.version-list'));

  await browser.close();
  await app.stop();
  console.log(failures ? 'LENDING CHECK FAILED' : 'LENDING CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
