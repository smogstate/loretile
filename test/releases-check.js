// Releases (wiki/Flow.md § 3, E11): MAKER-CHECKER on the data graph's ontology
// page. Signed in (the proxy's headers), the maker publishes a release — it is
// proposed; their «Approve» is refused in words (they changed a node in it); a
// colleague approves it and the row says by whom. «Export» gives the bundle;
// «Import release…» on another data graph asks first — a dialog naming the
// graph, how many nodes and links go, change and come, and that it stays on the
// release's ontology version; the focus starts on Cancel: Enter leaves the graph
// as it was — then takes it: a new proposed release there, marked imported, which
// its importer may not approve. The graph changed since the question: nothing is
// written, it is asked again with the new numbers. While the import runs nothing
// closes the question — until it gets no answer in time: said in the page's
// language, the buttons back, and taking it again writes it once. The same release
// again, and one that lacks what a course here teaches, are refused in words before
// anything is written. A release that changes links only says so, in the three
// languages, on a phone.
// Usage: node test/releases-check.js (it starts the server: test/lib/app.js)
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const idOf = (login) => 'u-' + crypto.createHash('sha256').update(login).digest('hex').slice(0, 16);

const ONT = 'urn:test:releases:lending', DEFS = 'urn:test:releases:defs', TARGET = 'urn:test:releases:prod',
  LINKS = 'urn:test:releases:links', LINKED = 'urn:test:releases:linked';
const MAKER = 'maker@acme.com', CHECKER = 'checker@acme.com';

(async () => {
  const app = await startApp({ config: ':auth {:trust-headers true :new-graph-access :editor}' });
  const BASE = app.base;
  const post = (login, op, body) => fetch(`${BASE}api/graph/${op}`, { method: 'POST',
    headers: { 'content-type': 'application/edn', LORETILE_USER: login }, body }).then(async (r) => [r.status, await r.text()]);
  const ev = (login, gid, ops) => `{:ev/id "${crypto.randomUUID()}" :ev/ns "${gid}" :ev/actor "${idOf(login)}" :ev/ts ${Date.now()} :ev/type :change :ops ${ops}}`;
  const append = (login, gid, ops) => post(login, 'append', `{:graph "${gid}" :after 0 :create true :events [${ev(login, gid, ops)}]}`);
  const edit = (login, gid, ops) => post(login, 'append', `{:graph "${gid}" :after 0 :events [${ev(login, gid, ops)}]}`);

  check((await append(MAKER, ONT, `[[:graph-set {:ontology "ontology" :title "Lending"}] [:node-set "Loan" {:title "Loan"}] [:node-set "Party" {:title "Party"}] [:edge-set "Loan" :owed-by "Party" {:label "owed by"}]]`))[0] === 200, 'an ontology');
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
  const open = async (pg, g, lang = 'ru') => {
    await pg.evaluate((g, d, o, t, k, lang) => {
      localStorage.clear(); sessionStorage.clear(); localStorage.setItem('loretile-locale', lang);
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Definitions" :ontology "${o}"} {:id "${t}" :title "Production" :ontology "${o}"} {:id "${k}" :title "Links" :ontology "${o}"} {:id "${o}" :title "Lending" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', `"${g}"`); sessionStorage.setItem('loretile-graph', `"${g}"`);
    }, g, DEFS, ONT, TARGET, LINKED, lang);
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
    await live(maker, '.version-row .release-approve'); await sleep(700);
    const refusal = await text(maker, '.release-refusal');
    check(/Вы меняли «Loan 1»/.test(refusal || ''), 'the author is refused in words: ' + refusal);

    // --- a colleague approves --------------------------------------------------------
    const checker = await as(CHECKER);
    await open(checker, DEFS);
    await live(checker, '.version-row .release-approve'); await sleep(900);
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
    const held = async () => (await post(CHECKER, 'events', `{:graph "${TARGET}" :after 0}`))[1];
    const was = await held();
    await (await checker.$('.release-import-file')).uploadFile(file); await sleep(1200);
    const ask = await text(checker, 'dialog.modal .release-import-ask');
    check(/Заменить содержимое графа «Production»\?/.test(ask || '') && /удалено: 1/.test(ask) && /изменится: 0/.test(ask) && /добавится: 1/.test(ask)
      && /релизе r1 графа «Definitions»/.test(ask) && ask.includes(ONT + ':1.0.0'),
      'a file chosen: asked first, naming the graph and what is replaced: ' + ask);
    check(await held() === was, 'and nothing is written yet');
    check(!/связей/.test(ask), 'no link goes or comes: links are not mentioned');
    check(await checker.evaluate(() => document.activeElement.matches('.release-import-no')), 'the focus starts on Cancel');
    await checker.keyboard.press('Enter'); await sleep(1200);
    check(!(await checker.$('.release-import-ask')) && await held() === was, 'Enter cancels: the graph as it was');
    await (await checker.$('.release-import-file')).uploadFile(file); await sleep(1200);
    // a colleague's node while the question is open: asked again, never removed unsaid
    await edit(CHECKER, TARGET, '[[:node-set "late" {:kind :Party :title "Late"}]]');
    const late = await held();
    await live(checker, '.release-import-yes');
    await checker.waitForSelector('.release-import-moved', { timeout: 8000 }).catch(() => {});
    const again = await text(checker, '.release-import-ask');
    check(/тем временем изменился/.test(again || '') && /удалено: 2/.test(again) && await held() === late, 'the graph changed since: nothing written, asked again with the new numbers: ' + again);
    check(await checker.evaluate(() => !!document.activeElement.matches('.release-import-no')), 'and the focus is on Cancel again');
    // the import takes a while: Escape (twice: the browser closes a dialog on the second), a click beside it, no Cancel
    await checker.evaluate(() => { const f = window.fetch; window.fetch = (u, o) => (/release-import$/.test(u) && !/:preview true/.test(o.body) ? new Promise((r) => setTimeout(r, 2500)).then(() => f(u, o)) : f(u, o)); });
    await live(checker, '.release-import-yes').catch(() => {}); await sleep(200);
    await checker.keyboard.press('Escape'); await sleep(100); await checker.keyboard.press('Escape'); await sleep(100);
    await checker.mouse.click(5, 5); await sleep(300);
    const running = await checker.evaluate(() => { const d = document.querySelector('dialog.modal[open] .release-import-ask'); return d && { said: d.querySelector('.release-import-busy')?.textContent, cancel: !!d.querySelector('.release-import-no:not([disabled])') }; });
    check(running && running.said === 'Сохраняется…' && !running.cancel, 'while it runs the question stays, says so and offers no Cancel: ' + JSON.stringify(running));
    await checker.waitForFunction(() => !document.querySelector('.release-import-ask') && document.querySelector('.version-row'), { timeout: 15000 }).catch(() => {});
    const imported = await text(checker, '.version-row');
    check(/r1/.test(imported || '') && /предложен/.test(imported) && /импортирован: urn:test:releases:defs r1/.test(imported),
      'imported: r1 proposed, its source named: ' + imported);
    const after = await held();
    await (await checker.$('.release-import-file')).uploadFile(file); await sleep(1200);
    const same = await text(checker, '.release-import + .release-refusal') || await text(checker, '.release-import-ask');
    check(/Этот релиз здесь уже есть: r1/.test(same || '') && await held() === after, 'the same release again: refused in words, nothing written: ' + same);
    await open(checker, TARGET);
    await live(checker, '.version-row .release-approve'); await sleep(700);
    check(/Вы меняли/.test(await text(checker, '.release-refusal') || ''), 'its importer may not approve it: ' + await text(checker, '.release-refusal'));
    await open(maker, TARGET);
    await live(maker, '.version-row .release-approve'); await sleep(900);
    check(/одобрен/.test(await text(maker, '.version-row .release-status') || ''), 'another person approves the import');

    // --- a release that changes links only: said, in every language, on a phone ----------
    const [l1, p1, p2] = [['l1', 'Loan'], ['p1', 'Party'], ['p2', 'Party']].map(([id, k]) => `[:node-set "${id}" {:kind :${k} :title "${id}"}]`);
    for (const [g, to] of [[LINKS, 'p2'], [LINKED, 'p1']])
      await append(MAKER, g, `[[:graph-set {:ontology "${ONT}" :title "Links"}] ${l1} ${p1} ${p2} [:edge-set "l1" :owed-by "${to}" {}]]`);
    await post(MAKER, 'publish', `{:graph "${LINKS}"}`); await post(CHECKER, 'release-approve', `{:graph "${LINKS}" :version "r1"}`);
    fs.writeFileSync(file, (await post(MAKER, 'release-export', `{:graph "${LINKS}" :version "r1"}`))[1]);
    await maker.setViewport({ width: 390, height: 844 });
    for (const [lang, words] of [['ru', /связей будет удалено: 1, изменится: 0, добавится: 1/], ['de', /Verknüpfungen: 1 entfernt, 0 geändert, 1 neu/], ['en', /links: 1 removed, 0 changed, 1 added/]]) {
      await open(maker, LINKED, lang);
      await (await maker.$('.release-import-file')).uploadFile(file); await sleep(1200);
      const counts = await maker.$$eval('.release-import-counts li', (ls) => ls.map((l) => l.textContent)).catch(() => []);
      check(counts.length === 4 && counts.slice(0, 3).every((c) => /0/.test(c)) && words.test(counts[3]), `${lang}: no node changes, one link goes and one comes: ${counts.join(' / ')}`);
      check(await maker.evaluate(() => { const d = document.querySelector('dialog.modal .release-import-ask'); return !!d && d.scrollWidth <= d.clientWidth
        && [d, ...d.querySelectorAll('*')].every((x) => { const b = x.getBoundingClientRect(); return b.left >= 0 && b.right <= innerWidth; }); }), `${lang}: the question fits 390 px`);
      if (process.env.SHOTS) await maker.screenshot({ path: `${process.env.SHOTS}/release-import-${lang}.png` });
      await maker.click('.release-import-no').catch(() => {}); await sleep(300);
    }
    check(!(await maker.$('.release-import-ask')), 'Cancel closes the question');

    // --- a server that does not answer: the question is not up for good --------------------
    await open(maker, LINKED, 'de');
    await (await maker.$('.release-import-file')).uploadFile(file); await sleep(1200);
    app.proc().kill('SIGSTOP');
    await maker.evaluate(() => { const t = window.wait = AbortSignal.timeout; AbortSignal.timeout = (ms) => t.call(AbortSignal, ms / 60); });   // two minutes in two seconds
    await live(maker, '.release-import-yes'); await sleep(4000);
    const lost = await maker.evaluate(() => ({ said: document.querySelector('.release-import-ask .release-refusal')?.textContent, cancel: !!document.querySelector('.release-import-no') }));
    app.proc().kill('SIGCONT');
    check(lost.cancel && /^Keine Verbindung/.test(lost.said || ''), 'no answer in time: said in German, Cancel is back: ' + JSON.stringify(lost));
    await maker.evaluate(() => { AbortSignal.timeout = window.wait; }); await sleep(1500);
    await live(maker, '.release-import-yes').catch(() => {}); await sleep(2000);
    const rows = await post(MAKER, 'versions', `{:graph "${LINKED}"}`);
    check((rows[1].match(/:status "/g) || []).length === 1, 'taken again: one release of it: ' + rows[1].slice(0, 200) + ' / ' + await text(maker, '.release-refusal'));

    // --- a node the release lacks, taught by a course here: refused before it is asked ----
    await edit(MAKER, LINKED, '[[:node-set "k1" {:kind :Loan :title "Kredit 1"}] [:node-set "c1" {:is :course :title "Kurs" :targets [["k1" :novice]]}]]');
    await open(maker, LINKED, 'de');
    await (await maker.$('.release-import-file')).uploadFile(file); await sleep(1200);
    const taught = await text(maker, '.release-import + .release-refusal') || await text(maker, '.release-import-ask');
    check(/Dem Release fehlt der Knoten „Kredit 1“, hier ist er aber Ziel eines Kurses/.test(taught || ''), 'a course\'s target the release lacks: said, not asked: ' + taught);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
