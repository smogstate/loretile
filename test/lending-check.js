// «Lending», Flow's demo (wiki/Flow.md § 16) on the pack «Flow» — both CARRIED
// BY THE ADD-ON (loretile-flow packs/: build_lending.py, build_pack_flow.py),
// served here by a fake add-on from the Flow repository's files (FLOW_SRC,
// default ../loretile-flow; skipped without it) and seeded by the core
// (server/…/packages.clj): listed in English;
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
// includes, and the pack's own page lists 1.10.0 (end steps). Since r6 (pack 1.5.0) the AI
// pre-assessment and the «Fraud review» child process are among its nodes;
// since r7 (pack 1.6.0) the CRM's signed webhook trigger, its case-ended
// subscription and the daily «Portfolio review» schedule; since r8 (pack and
// ontology 1.7.0) the application OWNS its collateral and names up to two
// guarantors (the Start form's sub-forms and picker); since r9 (pack and
// ontology 1.8.0) Flow's engine relations say `written-by: flow`; since r10 (1.9.0) every text carries all three languages.
// Usage: node test/lending-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const fs = require('fs');
const path = require('path');
const { startApp, packagesFrom } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const COURSE = 'urn:loretile:demo:flow-guide';
const DEFS = 'urn:loretile:demo:lending', ONTO = 'urn:loretile:demo:lending-model', FLOW = 'urn:loretile:pack:flow';

(async () => {
  const packs = path.join(process.env.FLOW_SRC || path.join(__dirname, '../../loretile-flow'), 'packs');
  if (!fs.existsSync(path.join(packs, 'lending.en.edn'))) { console.log('SKIP the Flow add-on\'s packs are not at ' + packs + ' (FLOW_SRC)'); process.exit(0); }
  // the demos seeded in English — the demo's own language; the add-on's packages too
  const app = await startApp({ demos: true, env: { APP_DEMOS_LOCALE: 'en' },
    packages: packagesFrom(packs, [[FLOW, 'pack-flow', ['urn:loretile:pack:core:1.1.0']], [ONTO, 'lending-model', [FLOW]], [DEFS, 'lending', [ONTO]], [COURSE, 'flow-guide', ['urn:loretile:demo:learning-model']]], 'en') });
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
  // an add-on's graph is no core example: opened from its row like any server graph (read-only all the same)
  const openRow = async (re) => {
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(300);
    const ok = await page.evaluate((src) => { const t = [...document.querySelectorAll('.graph-list .entity-title')].find((e) => new RegExp(src).test(e.textContent)); if (t) t.click(); return !!t; }, re.source);
    await sleep(700);
    return ok;
  };

  // --- listed: the add-on's two graphs in English, the pack a model row of its own --------
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
  const rows = await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')]
    .map((r) => ({ t: r.querySelector('.entity-title').textContent, ex: !!r.querySelector('.example-tag') })));
  const row = (t) => rows.find((r) => r.t === t);
  check(!!row('Lending ontology') && !!row('Lending — processes'), 'the Graphs view lists «Lending», in English: ' + JSON.stringify(rows.filter((r) => /Lending/.test(r.t))));
  check(!!row('Flow') && !row('Flow').ex, 'the Flow pack is listed, no example: ' + JSON.stringify(row('Flow')));

  // --- the definitions: read-only, the process on the map ---------------------------------
  check(await openRow(/^Lending — processes$/), 'the definitions open from their row');
  await app.loaded(page); await sleep(1500);
  check(await current() === DEFS && await page.$('.app.read-only') !== null && await page.$('.rail .nav-add') === null,
    'the original opens read-only: no add on the rail');
  const titles = await page.evaluate(() => [...document.querySelectorAll('svg.graph g.node')].map((g) => g.textContent).join(' | '));
  const steps = ['Receive', 'Credit check', 'Check credit by hand', 'Fraud check', 'Score', 'Pre-assess', 'Fraud referral', 'Approve', 'Collect documents', 'Open account', 'Disburse', 'Notify'];
  check(steps.every((s) => titles.includes(s)) && titles.includes('Loan approval'), 'the map shows the process and its twelve steps: ' + titles);
  // the relations a Start form for a loan application offers (loretile.parts/relations, the action form's own):
  // its parts and references alone — never Flow's engine relations, flow/current … written-by flow (pack 1.8.0)
  const startRels = await page.evaluate(() => cljs.core.clj__GT_js(cljs.core.mapv((r) => cljs.core.str(cljs.core.get(r, cljs.core.keyword('relation'))),
    loretile.parts.relations(loretile.store.profile(), cljs.core.keyword('LoanApplication')))).map((x) => x.replace(/^:/, '')).sort().join());
  check(startRels === 'guaranteed-by,pledges', 'the Start form offers pledges (Collateral) and guaranteed-by (Borrower) alone, no flow/ relation: ' + startRels);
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
  check(/:node-set "crm" \{[^\n]*"flow\/signature-scheme" "standard-webhooks"/.test(log)
    && /:edge-set "crm-loan-applied" :flow\/triggers "loan-approval"/.test(log) && /:edge-set "crm-loan-applied" :flow\/listens-on "crm"/.test(log)
    && /:edge-set "crm-case-ended" :flow\/delivers-to "crm"/.test(log)
    && /:node-set "daily-portfolio-review" \{[^\n]*"flow\/schedule" "30 7 \* \* 1-5"/.test(log),
  'the webhook channel and triggers (pack 1.6.0, r7): the CRM signs its webhooks, a trigger starts Loan approval, a subscription tells the CRM a case ended, a schedule every working morning');
  check(/:node-set "borrower-maria-huber" \{[^\n]*:kind :Borrower/.test(log),
    'r8: borrowers a Start form\'s guarantor is picked among');
  const linked = await page.evaluate(() => document.querySelectorAll('svg.graph path.edge').length);
  check(linked >= 12, 'its transitions are drawn: ' + linked + ' links');

  // --- the ontology: Loan application's personal fields, the pack's version ---------------
  check(await openRow(/^Lending ontology$/), 'the ontology opens from its row');
  await app.loaded(page); await sleep(800);
  check(await current() === ONTO, 'it is the lending ontology');
  await page.goto(BASE + '#/c/LoanApplication', { waitUntil: 'networkidle0' }); await sleep(1500);
  // a demo's original reads: its declaration tree's flags are words (yes / no), never checkboxes
  const personal = await page.evaluate(() => [...document.querySelectorAll('.decl-tree .json-row')]
    .filter((r) => (r.querySelector(':scope > .json-k') || {}).dataset?.k === 'personal'
      && /^yes$/.test(((r.querySelector(':scope > .json-v.bool') || {}).textContent || '').trim())).length);
  check(personal === 3, 'Loan application marks three fields personal (name, birth date, IBAN): ' + personal);
  check(/applicant_name/.test(await text('.panel')) && /iban/.test(await text('.panel')), 'its personal fields are named in the popup');
  check(/payslip/.test(await text('.panel')) && /"payslip" \{(\{[^}]*\}|[^{}])*"value" "flow\/document"/.test(await page.evaluate((id) => loretileLog(id), ONTO)),
    'and its payslip, a flow/document (an uploaded file)');
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(1200);
  const incl = await text('.includes');
  check(/urn:loretile:pack:flow:1\.10\.0/.test(incl) && /urn:loretile:pack:core:1\.1\.0/.test(incl), 'it includes Flow 1.10.0 and Core 1.1.0: ' + incl);
  check(/:edge-set "flow\/Case" :flow\/current "flow\/StepRun" \{[^\n]*"written-by" "flow"/.test(await page.evaluate((id) => loretileLog(id), ONTO)),
    'r9 (1.8.0): the engine\'s own relations (flow/current …) say written-by flow');
  const onto = await page.evaluate((id) => loretileLog(id), ONTO);
  check(/:edge-set "LoanApplication" :pledges "Collateral" \{[^\n]*"owns" true/.test(onto) && /:edge-set "LoanApplication" :guaranteed-by "Borrower" \{[^\n]*"max" 2/.test(onto),
    'r8 (1.7.0): an application owns its collateral (owns) and names at most two guarantors (a link rule)');

  // --- the add-on's course: in the catalog while the add-on is configured --------------------
  await page.goto(BASE + '#/courses', { waitUntil: 'networkidle0' }); await sleep(800);
  const cards = await page.$$eval('.course-card.listed-course h3', (es) => es.map((e) => e.textContent));
  check(cards.includes('Working with processes'), 'the catalog lists the add-on\'s course «Working with processes»: ' + cards.join(' | '));

  // --- the pack's own page: its published version ------------------------------------------
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(500);
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-title')].find((e) => e.textContent === 'Flow').click());
  await app.loaded(page); await sleep(800);
  check(await current() === FLOW, 'the Flow pack opens');
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(1200);
  check(/1\.10\.0/.test(await text('.version-list')), 'its page lists version 1.10.0: ' + await text('.version-list'));

  await browser.close();
  await app.stop();
  console.log(failures ? 'LENDING CHECK FAILED' : 'LENDING CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
