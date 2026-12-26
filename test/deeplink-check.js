// Deep links (2026-12-15: «I want to share a URL with a colleague with the graph
// opened»): the address names the open graph on the map — `#/g/<urn>`, a node
// `#/g/<urn>/c/<node>`; «Копировать ссылку» in the top bar's graph menu and
// «Копировать ссылку на этот узел» in the node's popup and menu copy it whole.
// Opened in a FRESH browser context (no registry): the same graph from the
// server, the node's popup for a node link; an example's link opens its
// read-only original; a deleted or mistyped graph's link lands on the Graphs
// view with the «deleted» notice; a node not in the graph says so over the
// graph; the link wins over the tab's own graph, and another tab stays where it
// was; Back / Forward across graphs keep the address and the entry's graph agreed.
// Usage: node test/deeplink-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const A = 'urn:test:alpha', B = 'urn:test:beta', C = 'urn:test:gone', DEMO = 'urn:loretile:demo:sql';
const SEEN = ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'];
const enc = encodeURIComponent;

(async () => {
  const app = await startApp({ demos: true });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  for (const [g, t] of [[A, 'Альфа'], [B, 'Бета'], [C, 'Гамма']]) {
    check((await patch({ graph: g, id: 'c-' + t, create: { title: t },
      nodes: [{ id: 'n1', type: 'Concept', title: t + ' один' }, { id: 'n2', type: 'Concept', title: t + ' два' }],
      edges: [{ from: 'n1', relation: 'see-also', to: 'n2' }] })).stored, 'graph ' + t + ' on the server');
  }
  check((await app.op('delete', { graph: C })).ok, 'graph Гамма deleted on the server');
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  // a page whose clipboard is read back (window.__copied), the tours seen, Russian
  const tab = async (ctx, registry) => {
    const p = await ctx.newPage();
    p.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await p.setViewport({ width: 1280, height: 860 });
    await p.evaluateOnNewDocument((SEEN, registry) => {
      if (!sessionStorage.getItem('__set')) {
        sessionStorage.setItem('__set', '1');
        localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1'));
        if (registry) { localStorage.setItem('loretile-graphs', registry[0]); localStorage.setItem('loretile-graph', registry[1]); }
      }
      Object.defineProperty(navigator, 'clipboard', { value: { writeText: (t) => { window.__copied = t; return Promise.resolve(); } } });
    }, SEEN, registry);
    return p;
  };
  const current = (p) => p.evaluate(() => cljs.core.deref(loretile.store.current));
  const error = (p) => p.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.store.last_error)));
  const popup = (p) => p.$eval('.panel-head h2', (e) => e.textContent).catch(() => '');
  const on = (p, g) => p.waitForFunction((g) => window.loretile && cljs.core.deref(loretile.store.current) === g && !loretile.store.loading_QMARK_()
    && document.querySelectorAll('svg.graph .node').length > 1, { timeout: 20000 }, g).then(() => true, () => false);
  const copied = async (p) => { for (let i = 0; i < 20; i++) { const c = await p.evaluate(() => window.__copied); if (c) return c; await sleep(100); } return ''; };
  const fresh = async () => tab(await browser.createBrowserContext());
  try {
    // ---- the author's browser: A and B here, A open ----
    const ctx1 = browser.defaultBrowserContext();
    const reg = [`[{:id "${A}" :title "Альфа" :server? true} {:id "${B}" :title "Бета" :server? true}]`, `"${A}"`];
    const t1 = await tab(ctx1, reg);
    await t1.goto(app.base, { waitUntil: 'networkidle0' });
    check(await on(t1, A), 'the author opens graph A');
    await sleep(500);
    check(await t1.evaluate(() => location.hash) === '#/g/' + enc(A), 'the address names the open graph: ' + await t1.evaluate(() => location.hash));
    // the top bar's graph menu: «Копировать ссылку»
    await t1.click('.graph-switch .graph-name');
    await t1.waitForSelector('.graph-menu .graph-link');
    await t1.click('.graph-menu .graph-link');
    const graphLink = await copied(t1);
    const snack = await t1.waitForSelector('.notice', { timeout: 3000 }).then((e) => e.evaluate((x) => x.textContent)).catch(() => '');
    check(graphLink === app.base + '#/g/' + enc(A) && /Ссылка скопирована/.test(snack), `the graph menu copies the graph's link (${graphLink}; ${snack})`);
    // a node: its address, its popup's «copy link to this node»
    await t1.evaluate(() => { window.__copied = ''; location.hash = '#/c/n1'; });
    await t1.waitForSelector('.panel-head .node-link');
    check(await t1.evaluate(() => location.hash) === '#/g/' + enc(A) + '/c/n1', 'a node\'s address names its graph: ' + await t1.evaluate(() => location.hash));
    await t1.click('.panel-head .node-link');
    const nodeLink = await copied(t1);
    check(nodeLink === app.base + '#/g/' + enc(A) + '/c/n1', 'the popup copies the node\'s link: ' + nodeLink);
    // the node menu too
    await t1.evaluate(() => { window.__copied = ''; loretile.ui.open_node_menu_BANG_('n2', 300, 300); reagent.core.flush(); });
    await t1.waitForSelector('.node-menu .nm-link');
    check(/ссылку на этот узел/.test(await t1.$eval('.node-menu .nm-link', (e) => e.textContent)), 'the node menu offers «Копировать ссылку на этот узел»');
    await t1.click('.node-menu .nm-link');
    check(await copied(t1) === app.base + '#/g/' + enc(A) + '/c/n2', 'and copies that node\'s link');

    // ---- a colleague's browser (nothing here): the graph link, then the node link ----
    let p = await fresh();
    await p.goto(graphLink, { waitUntil: 'networkidle0' });
    check(await on(p, A), 'a fresh browser opens the linked graph from the server');
    check(await p.evaluate(() => location.hash) === '#/g/' + enc(A) && await popup(p) === '', 'on its map, the address kept, no popup');
    await p.close();
    p = await fresh();
    await p.goto(nodeLink, { waitUntil: 'networkidle0' });
    check(await on(p, A), 'a node link opens its graph');
    await p.waitForSelector('.panel-head h2', { timeout: 5000 }).catch(() => {});
    check(await popup(p) === 'Альфа один' && await p.evaluate(() => location.hash) === '#/g/' + enc(A) + '/c/n1', 'and the node\'s popup: ' + await popup(p));
    // Back / Forward across graphs: B by its link, Back to A's node, Forward to B
    const H = () => ({ hash: location.hash, g: cljs.core.deref(loretile.store.current), st: history.state && history.state.map, hl: history.length });
    await sleep(600);
    const a = await p.evaluate(H);
    await p.evaluate((b) => { location.hash = '#/g/' + encodeURIComponent(b); }, B);
    check(await on(p, B), 'a link to another graph opens it');
    await sleep(600);
    const b = await p.evaluate(H);
    check(b.hash === '#/g/' + enc(B) && b.hl === a.hl + 1 && /:g "urn:test:beta"/.test(b.st || ''), `one entry more, its address and its place B's (${b.hash}, ${b.st})`);
    await p.goBack();
    check(await on(p, A), 'Back: graph A again');
    await sleep(600);
    let h = await p.evaluate(H);
    check(h.hash === '#/g/' + enc(A) + '/c/n1' && /:g "urn:test:alpha"/.test(h.st || '') && await popup(p) === 'Альфа один' && h.hl === b.hl,
      `at its node, the address and the entry agreeing (${h.hash}, ${h.st})`);
    await p.goForward();
    check(await on(p, B), 'Forward: graph B');
    await sleep(600);
    h = await p.evaluate(H);
    check(h.hash === '#/g/' + enc(B) && /:g "urn:test:beta"/.test(h.st || '') && h.hl === b.hl, `its address and entry (${h.hash})`);
    // a node the graph does not have: the graph opens, a note says so
    await p.evaluate((a) => { location.hash = '#/g/' + encodeURIComponent(a) + '/c/no-such'; }, A);
    check(await on(p, A), 'a link to a node not in the graph opens the graph');
    await sleep(500);
    check(/не найден/.test(await p.$eval('.panel', (e) => e.textContent).catch(() => '')), 'and says the node is not there');
    await p.close();

    // a link followed, the page loaded anew while its graph is still on its way: the link is opened, not lost
    // (2026-12-26: the tab came back on the graph it was on before)
    p = await fresh();
    await p.goto(graphLink, { waitUntil: 'networkidle0' });
    await on(p, A); await sleep(600);
    await Promise.all([p.waitForNavigation({ waitUntil: 'load' }), p.evaluate((b) => { window.fetch = () => new Promise(() => {}); location.hash = '#/g/' + encodeURIComponent(b) + '/c/n1'; setTimeout(() => location.reload(), 300); }, B)]);
    check(await on(p, B), 'a link followed, the server slow, the page reloaded: the linked graph all the same — ' + await current(p));
    await p.waitForSelector('.panel-head h2', { timeout: 5000 }).catch(() => {});
    check(await popup(p) === 'Бета один', 'and its node\'s popup: ' + await popup(p));
    // … a reload of a place the map stood at keeps the tab's own graph, as before
    await p.evaluate((g) => { sessionStorage.clear(); localStorage.setItem('loretile-graph', `"${g}"`); }, A); await p.reload({ waitUntil: 'networkidle0' });
    check(await on(p, A), 'a reload after the tab\'s graph changed under it: the tab\'s — ' + await current(p));
    await p.close();

    // ---- an example: its read-only original ----
    p = await fresh();
    await p.goto(app.base + '#/g/' + enc(DEMO), { waitUntil: 'networkidle0' });
    check(await on(p, DEMO), 'an example\'s link opens the example');
    check(await p.$('.app.read-only') !== null, 'its original, read-only');
    await p.close();

    // ---- a graph made AFTER the page read the server's list: opened, not «deleted» ----
    // (the exploratory test 2026-12-20: a stale list said a teammate's new graph was gone)
    {
      p = await fresh();
      await p.goto(app.base + '#/g/' + enc(A), { waitUntil: 'networkidle0' });
      await on(p, A);
      const NEW = 'urn:test:delta';
      check((await patch({ graph: NEW, id: 'c-delta', create: { title: 'Дельта' },
        nodes: [{ id: 'n1', type: 'Concept', title: 'Дельта один' }, { id: 'n2', type: 'Concept', title: 'Дельта два' }] })).stored, 'a graph made after the page loaded');
      await p.evaluate((g) => { location.hash = '#/g/' + encodeURIComponent(g); }, NEW);
      check(await on(p, NEW) && !/:graph-deleted/.test(await error(p)), 'its link opens it — the list asked again, no «deleted» notice: ' + await error(p));
      await p.close();
    }

    // ---- a deleted graph, a mistyped one: the Graphs view with the notice ----
    for (const [g, what] of [[C, 'a deleted graph'], ['urn:test:typo', 'a graph the server never had'], ['not a urn', 'not a URN']]) {
      p = await fresh();
      await p.goto(app.base + '#/g/' + enc(g) + '/c/n1', { waitUntil: 'networkidle0' });
      await p.waitForFunction(() => location.hash === '#/graphs', { timeout: 10000 }).catch(() => {});
      await sleep(400);
      check(await p.evaluate(() => location.hash) === '#/graphs' && /:graph-deleted/.test(await error(p)) && await p.$('.graphs-page') !== null
        && /удалили/.test(await p.$eval('.error[role=alert]', (e) => e.textContent).catch(() => '')),
        `${what}'s link: the Graphs view with the «deleted» notice (${await error(p)})`);
      await p.close();
    }

    // ---- the link wins over the tab's graph; the other tab stays ----
    await t1.bringToFront();
    await t1.evaluate((b) => { location.hash = '#/g/' + encodeURIComponent(b); }, B);
    check(await on(t1, B), 'tab 1 on graph B ' + await t1.evaluate(() => [location.hash, cljs.core.deref(loretile.store.current), loretile.store.loading_QMARK_(), document.querySelectorAll('svg.graph .node').length, JSON.stringify(window.loretileScene()), Object.keys(cljs.core.clj__GT_js(loretile.store.kg()).concepts || {}).length, document.querySelector('.empty') ? 'EMPTY' : '', (document.querySelector('.error') || {}).textContent, document.visibilityState].join(' ')));
    const t2 = await tab(ctx1);
    await t2.goto(nodeLink, { waitUntil: 'networkidle0' });
    check(await on(t2, A), 'a new tab opens the linked graph A, not the last one opened (B)');
    await sleep(500);
    check(await current(t1) === B, 'tab 1 stays on B');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
