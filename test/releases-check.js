// Releases (wiki/Flow.md § 3, E11): MAKER-CHECKER on the data graph's ontology
// page. Signed in (the proxy's headers), the maker publishes a release — it is
// proposed; their «Approve» is refused in words (they changed a node in it); a
// colleague approves it and the row says by whom. «Export» gives the bundle;
// «Import release…» on another data graph takes it — a new proposed release
// there, marked imported, which its importer may not approve.
// Usage: node test/releases-check.js (it starts the server: test/lib/app.js)
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const idOf = (login) => 'u-' + crypto.createHash('sha256').update(login).digest('hex').slice(0, 16);

const ONT = 'urn:test:releases:lending', DEFS = 'urn:test:releases:defs', TARGET = 'urn:test:releases:prod';
const MAKER = 'maker@acme.com', CHECKER = 'checker@acme.com';

(async () => {
  const app = await startApp({ config: ':auth {:trust-headers true :new-graph-access :editor}' });
  const BASE = app.base;
  const post = (login, op, body) => fetch(`${BASE}api/graph/${op}`, { method: 'POST',
    headers: { 'content-type': 'application/edn', LORETILE_USER: login }, body }).then(async (r) => [r.status, await r.text()]);
  const ev = (login, gid, ops) => `{:ev/id "${crypto.randomUUID()}" :ev/ns "${gid}" :ev/actor "${idOf(login)}" :ev/ts ${Date.now()} :ev/type :change :ops ${ops}}`;
  const append = (login, gid, ops) => post(login, 'append', `{:graph "${gid}" :after 0 :create true :events [${ev(login, gid, ops)}]}`);

  check((await append(MAKER, ONT, `[[:graph-set {:ontology "ontology" :title "Lending"}] [:node-set "Loan" {:title "Loan"}] [:node-set "Party" {:title "Party"}]]`))[0] === 200, 'an ontology');
  check((await post(MAKER, 'publish', `{:graph "${ONT}" :version "1.0.0"}`))[0] === 200, 'published 1.0.0');
  check((await append(MAKER, DEFS, `[[:graph-set {:ontology "${ONT}" :title "Definitions"}] [:node-set "l1" {:kind :Loan :title "Loan 1"}]]`))[0] === 200, 'the definitions graph');
  check((await append(CHECKER, TARGET, `[[:graph-set {:ontology "${ONT}" :title "Production"}] [:node-set "p1" {:kind :Party :title "Anna"}]]`))[0] === 200, 'another data graph');
  await post(MAKER, 'synced', `{:graph "${DEFS}"}`); await post(MAKER, 'synced', `{:graph "${TARGET}"}`);

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const as = async (login) => {
    const ctx = await browser.createBrowserContext();
    const pg = await ctx.newPage();
    pg.on('pageerror', (e) => console.log('PAGE ERROR', login, e.message));
    await pg.setViewport({ width: 1280, height: 900 });
    await pg.setExtraHTTPHeaders({ LORETILE_USER: login });
    await pg.goto(BASE, { waitUntil: 'networkidle0' });
    return pg;
  };
  const open = async (pg, g) => {
    await pg.evaluate((g, d, o, t) => {
      localStorage.clear(); sessionStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Definitions" :ontology "${o}"} {:id "${t}" :title "Production" :ontology "${o}"} {:id "${o}" :title "Lending" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', `"${g}"`); sessionStorage.setItem('loretile-graph', `"${g}"`);
    }, g, DEFS, ONT, TARGET);
    await pg.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await pg.reload({ waitUntil: 'networkidle0' }); await app.loaded(pg);
    await pg.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(800);
  };
  const text = (pg, sel) => pg.$eval(sel, (e) => e.textContent).catch(() => null);
  try {
    // --- the maker proposes, and may not approve ------------------------------------
    const maker = await as(MAKER);
    await open(maker, DEFS);
    await maker.click('.publish-release'); await sleep(900);
    check(/предложен/.test(await text(maker, '.version-row .release-status') || ''), 'r1 is proposed: ' + await text(maker, '.version-row'));
    check(!!(await maker.$('.version-row .release-approve')) && !!(await maker.$('.version-row .release-reject')), 'Approve and Reject offered to an editor');
    await maker.click('.version-row .release-approve'); await sleep(700);
    const refusal = await text(maker, '.release-refusal');
    check(/Вы меняли «Loan 1»/.test(refusal || ''), 'the author is refused in words: ' + refusal);

    // --- a colleague approves --------------------------------------------------------
    const checker = await as(CHECKER);
    await open(checker, DEFS);
    await checker.click('.version-row .release-approve'); await sleep(900);
    const row = await text(checker, '.version-row');
    check(/одобрен/.test(row || '') && row.includes(CHECKER), 'approved, by whom: ' + row);
    check(!(await checker.$('.version-row .release-approve')), 'no Approve on an approved release');

    // --- export: the bundle -----------------------------------------------------------
    const exported = checker.waitForResponse((r) => r.url().endsWith('api/graph/release-export'));
    await checker.click('.version-row .release-export');
    const bundleText = await (await exported).text();
    const bundle = JSON.parse(bundleText);
    check(bundle.format === 'loretile-release/1' && bundle.source.graph === DEFS && bundle.source.version === 'r1'
      && bundle.ontology.urn === ONT + ':1.0.0' && bundle.approvals.length === 1, 'Export gives the bundle: ' + bundleText.slice(0, 160));

    // --- import into another data graph: a new proposed release there -------------------
    const file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'releases-')), 'defs-r1.json');
    fs.writeFileSync(file, bundleText);
    await open(checker, TARGET);
    check(!!(await checker.$('.release-import-open')), '«Import release…» offered');
    await (await checker.$('.release-import-file')).uploadFile(file); await sleep(1500);
    const imported = await text(checker, '.version-row');
    check(/r1/.test(imported || '') && /предложен/.test(imported) && /импортирован: urn:test:releases:defs r1/.test(imported),
      'imported: r1 proposed, its source named: ' + imported);
    await checker.click('.version-row .release-approve'); await sleep(700);
    check(/Вы меняли/.test(await text(checker, '.release-refusal') || ''), 'its importer may not approve it: ' + await text(checker, '.release-refusal'));
    await open(maker, TARGET);
    await maker.click('.version-row .release-approve'); await sleep(900);
    check(/одобрен/.test(await text(maker, '.version-row .release-status') || ''), 'another person approves the import');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
