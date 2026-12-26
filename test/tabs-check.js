// Tabs (Denis 2026-12-04): each tab keeps its OWN open graph (sessionStorage);
// only the registry — the list of graphs, settings — is shared. Two tabs of one
// browser: opening graph B in tab 2 (a deep link) leaves tab 1 on graph A with
// no banner; a new tab starts on the last graph opened; a reload keeps the
// tab's own graph; deleting tab 1's graph from tab 2 gives tab 1 a neutral
// notice (no error banner) — shown when tab 1 is looked at, gone on its own; a
// field that saved itself as the person left the tab is not called unsaved —
// and lands it on the Graphs view. A graph made by a patch types its nodes
// (a first change names a type for every node).
// Usage: node test/tabs-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const A = 'urn:test:alpha', B = 'urn:test:beta', O = 'urn:test:model';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: O, id: 'c-o', create: { title: 'Модель', ontology: 'ontology' }, nodes: [{ id: 'Concept', title: 'Concept', properties: { fields: { memo: { value: 'text' } } } }] })).stored, 'an ontology with a text field');
  for (const [g, t] of [[A, 'Альфа'], [B, 'Бета']]) {
    check((await patch({ graph: g, id: 'c-' + t, create: { title: t, ontology: O }, nodes: [{ id: 'n-' + t, type: 'Concept', title: 'Узел ' + t, properties: { memo: 'было' } }] })).stored, 'graph ' + t + ' on the server');
  }
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const tab = async () => {
    const p = await browser.newPage();
    p.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await p.setViewport({ width: 1280, height: 900 });
    return p;
  };
  const current = (p) => p.evaluate(() => cljs.core.deref(loretile.store.current));
  // the banner's state, not its DOM: a background tab does not render
  const banner = (p) => p.evaluate(() => { const e = cljs.core.deref(loretile.store.last_error); return e ? cljs.core.pr_str(e) : ''; });
  try {
    const t1 = await tab();
    await t1.goto(app.base, { waitUntil: 'networkidle0' });
    await t1.evaluate((a, b) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${a}" :title "Альфа" :server? true} {:id "${b}" :title "Бета" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${a}"`);
    }, A, B);
    await t1.reload({ waitUntil: 'networkidle0' }); await app.loaded(t1);
    check(await current(t1) === A, 'tab 1 opens graph A');

    const t2 = await tab();
    await t2.goto(app.base, { waitUntil: 'networkidle0' }); await app.loaded(t2);
    check(await current(t2) === A, 'a new tab starts on the last graph opened (A)');
    await t2.goto(app.base + '#/g/' + encodeURIComponent(B), { waitUntil: 'networkidle0' }); await app.loaded(t2); await sleep(800);
    check(await current(t2) === B, 'tab 2 opens graph B by a deep link');
    await sleep(500);
    check(await current(t1) === A, 'tab 1 stays on graph A');
    check(await banner(t1) === '', 'and shows no banner: ' + await banner(t1));
    check(await t1.evaluate(() => cljs.core.count(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts')))) === 1
      && await t1.evaluate(() => !!cljs.core.get(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts')), 'n-Альфа')), 'tab 1 still shows A\'s topics');

    const t3 = await tab();
    await t3.goto(app.base, { waitUntil: 'networkidle0' }); await app.loaded(t3);
    check(await current(t3) === B, 'a third tab starts on the last graph opened (B)');
    await t3.close();

    await t1.reload({ waitUntil: 'networkidle0' }); await app.loaded(t1);
    check(await current(t1) === A, 'a reload keeps the tab\'s own graph (A)');

    // a value typed in tab 1, tab 2 looked at: the field saves itself in a tab nobody sees
    await t1.bringToFront(); await t1.evaluate(() => { location.hash = '#/c/' + encodeURIComponent('n-Альфа'); });
    await t1.waitForSelector('.node-props .field-name[data-field="memo"]');
    await t1.evaluate(() => { const f = document.querySelector('.node-props .field-name[data-field="memo"]').closest('.field-head').nextElementSibling; f.focus(); f.select(); }); await t1.keyboard.type('дописано');
    await t2.bringToFront(); await sleep(1500);
    check(await t1.evaluate(() => document.hidden) && /дописано/.test(await app.events(A)), 'tab 1 hidden, its field saved: the server holds it');

    // graph A deleted in tab 2: tab 1 is told, calmly, and lands on the Graphs view
    check(await t2.evaluate((a) => loretile.sync.delete_graph_BANG_(a).then((x) => x === true), A), 'tab 2 deletes graph A');
    // a hidden tab is told when it is looked at: the notice waits for it
    await sleep(3000);
    await t1.bringToFront();
    let snack = '';
    for (let i = 0; i < 20 && !snack; i++) { snack = await t1.$eval('.notice', (e) => e.textContent).catch(() => ''); if (!snack) await sleep(100); }
    check(/«Альфа» удалён в другой вкладке/.test(snack), 'tab 1 gets a neutral notice: ' + snack);
    check(await banner(t1) === '' && !(await t1.$('.error')), 'no error banner in tab 1, the saved value not called unsaved: ' + await banner(t1) + await t1.$eval('.error', (e) => e.textContent).catch(() => ''));
    check(await t1.evaluate(() => location.hash) === '#/graphs' && await t1.$('.graphs-page, .graphs') !== null, 'tab 1 is on the Graphs view');
    check(await current(t1) === null, 'tab 1 left the deleted graph, and no other opened in its place');
    await sleep(5000);
    check(!(await t1.$('.notice')), 'the notice goes on its own (never stale)');
    check(await current(t2) === B && await banner(t2) === '', 'tab 2 is untouched');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
