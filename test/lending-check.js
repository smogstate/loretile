// «Lending», Flow's demo (wiki/Flow.md § 16, kg/demo/build_lending.py) on the
// shipped pack «Flow» (build_pack_flow.py): listed with the examples in English;
// its definitions graph opens read-only and its map shows the process «Loan
// approval» — twelve steps, the two checks run in parallel from «Receive» and
// joined at «Score» (all, fail-fast), «Open account» undone by «Close account»,
// «Disburse» the pivot, the loop back from «Collect documents» to «Score», the
// bureau's callback with its deadline (by hand past it) and the screening's
// reply mapping (pack 1.2.0); «Borrower watch», an entity process following
// a Borrower of a data graph (pack 1.3.0); the bank's calendar, Approve's
// business deadline, the mail templates and the document store (pack 1.4.0,
// r5); the «Loan application» type marks its three personal fields and has a
// payslip, a document; the ontology page names the Flow pack's version it
// includes, and the pack's own page lists 1.5.0. Since r6 (pack 1.5.0) the AI
// pre-assessment and the «Fraud review» child process are among its nodes.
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
  const steps = ['Receive', 'Credit check', 'Check credit by hand', 'Fraud check', 'Score', 'Pre-assess', 'Fraud referral', 'Approve', 'Collect documents', 'Open account', 'Disburse', 'Notify'];
  check(steps.every((s) => titles.includes(s)) && titles.includes('Loan approval'), 'the map shows the process and its twelve steps: ' + titles);
  const log = await page.evaluate((id) => loretileLog(id), DEFS);
  check(/:edge-set "collect-documents" :flow\/next "score"/.test(log) && /:edge-set "pre-assess" :flow\/next "approve"/.test(log)
    && /:edge-set "approve" :flow\/next "collect-documents" \{[^}]*"flow\/outcomes" \["ask-for-documents"\]/.test(log),
  'Approve → Collect documents on «ask for documents», then back to Score: the loop');
  check(/:node-set "receive" \{[^\n]*"flow\/split" "parallel"/.test(log) && /:edge-set "receive" :flow\/next "credit-check"/.test(log)
    && /:edge-set "receive" :flow\/next "fraud-check"/.test(log) && /:node-set "score" \{[^\n]*"flow\/join" "all"/.test(log),
  'Receive splits into the credit and the fraud check, joined at Score (fork/join, pack 1.1.0)');
  check(/:edge-set "open-account" :flow\/undo "close-account"/.test(log) && /:node-set "disburse" \{[^\n]*"flow\/pivot" true/.test(log),
    'Open account is undone by Close account; Disburse is the pivot (the saga)');
  check(/:node-set "check-credit" \{[^\n]*"flow\/callback" "CheckResult"/.test(log) && /:edge-set "credit-check" :flow\/on-deadline "manual-credit-check"/.test(log)
    && /:edge-set "screen-fraud" :flow\/reply-with "fraud-reply-mapping"/.test(log) && /:node-set "core-banking" \{[^\n]*"flow\/auth" "oauth2-client-credentials"/.test(log),
  'the HTTP channel (pack 1.2.0): the bureau answers by a callback (by hand past its deadline), the screening\'s reply is mapped, core banking signs in by OAuth2');
  check(titles.includes('Borrower watch') && /:node-set "borrower-watch" \{[^\n]*"flow\/entity" "Borrower"/.test(log)
    && /:edge-set "assess" :flow\/next "watch"/.test(log),
  'Borrower watch (pack 1.3.0): an entity process, following a Borrower, back to Watch until it is closed');
  // the log is one line: a node's properties are its first {…} after its own
  const props = (id) => (log.match(new RegExp(':node-set "' + id + '" \\{[^{]*\\{[^}]*\\}')) || [''])[0];
  const cal = props('bank-calendar'), approve = props('approve');
  check(/"flow\/zone" "Europe\/Vienna"/.test(cal) && /"flow\/holidays" \[[^\]]*"2026-12-24"/.test(cal) && /"flow\/opens" "09:00"/.test(cal)
    && /:edge-set "loan-approval" :flow\/calendar "bank-calendar"/.test(log)
    && /"flow\/business-deadline" "P2D"/.test(approve) && !/"flow\/deadline"/.test(approve),
  'working time (pack 1.4.0): the bank calendar, Approve\'s deadline two working days');
  check(/:node-set "loan-decision-mail" \{[^\n]*"flow\/subject" "Your loan application: \{\{decision\}\}"/.test(log)
    && /:edge-set "notify" :flow\/sends "loan-decision-mail"/.test(log) && /:edge-set "notify" :flow\/uses "notify-mapping"/.test(log)
    && /:edge-set "farewell" :flow\/sends "borrower-closed-mail"/.test(log),
  'message templates: Notify sends the decision mail by its mapping, Farewell the closed mail');
  check(/:node-set "documents" \{[^\n]*:kind :S3Store[^\n]*"flow\/max-bytes" 10485760/.test(log) && /:edge-set "loan-approval" :flow\/keeps-documents-in "documents"/.test(log),
    'the document store: S3, 10 MB, the process keeps its documents there');
  const linked = await page.evaluate(() => document.querySelectorAll('svg.graph line.edge').length);
  check(linked >= 12, 'its transitions are drawn: ' + linked + ' links');

  // --- the ontology: Loan application's personal fields, the pack's version ---------------
  check(await G.openDemo(page, BASE, /^Lending ontology$/), 'the ontology opens from its row');
  await app.loaded(page); await sleep(800);
  check(await current() === ONTO, 'it is the lending ontology');
  await page.goto(BASE + '#/c/LoanApplication', { waitUntil: 'networkidle0' }); await sleep(1500);
  const personal = await page.evaluate(() => [...document.querySelectorAll('.json-flag')]
    .filter((x) => /personal/.test(x.getAttribute('aria-label') || '') && x.checked).length);
  check(personal === 3, 'Loan application marks three fields personal (name, birth date, IBAN): ' + personal);
  check(/applicant_name/.test(await text('.panel')) && /iban/.test(await text('.panel')), 'its personal fields are named in the popup');
  check(/payslip/.test(await text('.panel')) && /"payslip" \{[^}]*"value" "flow\/document"/.test(await page.evaluate((id) => loretileLog(id), ONTO)),
    'and its payslip, a flow/document (an uploaded file)');
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(1200);
  const incl = await text('.includes');
  check(/urn:loretile:pack:flow:1\.5\.0/.test(incl) && /urn:loretile:pack:core:1\.0\.0/.test(incl), 'it includes Flow 1.5.0 and Core 1.0.0: ' + incl);

  // --- the pack's own page: its published version ------------------------------------------
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(500);
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-title')].find((e) => e.textContent === 'Flow').click());
  await app.loaded(page); await sleep(800);
  check(await current() === FLOW, 'the Flow pack opens');
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(1200);
  check(/1\.5\.0/.test(await text('.version-list')), 'its page lists version 1.5.0: ' + await text('.version-list'));

  await browser.close();
  await app.stop();
  console.log(failures ? 'LENDING CHECK FAILED' : 'LENDING CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
