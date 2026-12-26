// A device's list of graphs follows the server: a graph this browser opened
// from the server — a demo, one from the server's list, one the «new graph»
// form made — that the server no longer holds (its database replaced, the
// graph deleted elsewhere) is forgotten here at the next listing, instead of
// being listed and opening empty (2026-12-01: demos seen, not opening, on a
// site whose database never had them). A first visit's graph, kept here until
// its first edit, stays; so does every graph the server holds.
// Only the server's own list does it: an empty body or a proxy's page is no list.
// What the person typed into the graphs gone is in ONE banner, a line per graph,
// whole («Copy»), till they close it: the edits held, and what stands in a
// half-filled dialog; the Graphs view opens, and no other graph. On a scrolled page
// too it is in sight, and «Copy» copies inside a dialog on a page with no clipboard of
// its own (plain http).
// Usage: node test/stale-graphs-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: false });
  const graph = (id, title) => app.seed(id, `[{:ev/id "${id}-1" :ev/ns "${id}" :ev/actor "a" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "${title}"}] [:node-set "n" {:title "Узел" :status :accepted}]]}]`);
  const A = 'urn:test:a', B = 'urn:test:b', C = 'urn:test:c', D = 'urn:test:d';
  await graph(A, 'Граф А'); await graph(B, 'Граф Б'); await graph(C, 'Граф В'); await graph(D, 'Граф Г');
  await app.seed('demo', '[{:ev/id "e1" :ev/ns "urn:loretile:graph:demo" :ev/actor "a" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Есть на сервере"}] ]}]');
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:demo:sql" :title "SQL для аналитиков"} {:id "urn:loretile:graph:demo" :title "Есть на сервере" :server? true}'
        + ' {:id "urn:loretile:graph:gone" :title "Пропал с сервера" :server? true} {:id "urn:loretile:graph:here" :title "Первый граф"}]');
      localStorage.setItem('loretile-graph', '"urn:loretile:demo:sql"');
    });
    await page.reload({ waitUntil: 'networkidle0' }); await page.waitForSelector('.graphs-page', { timeout: 15000 }).catch(() => {}); await sleep(1500);
    const reg = await page.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.store.graphs)));
    check(!/urn:loretile:demo:sql/.test(reg), 'a demo the server does not hold is forgotten here');
    check(!/urn:loretile:graph:gone/.test(reg), 'and so is a graph opened from the server that it no longer holds');
    check(/urn:loretile:graph:demo/.test(reg), 'a graph the server holds stays');
    check(/urn:loretile:graph:here/.test(reg), "a graph never stored (a first visit's, until its first edit) stays");
    const cur = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    check(cur === null && !!(await page.$('.graphs-page')), 'the open graph was the stale demo: none is open now, the Graphs view (' + cur + ')');
    await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(1000);
    const text = await page.$eval('.graphs-page', (e) => e.textContent);
    check(!/SQL для аналитиков/.test(text) && !/Пропал с сервера/.test(text) && /Есть на сервере/.test(text), 'the Graphs view lists only what can be opened');
    const err = await page.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.store.last_error)));
    check(err === 'nil', 'with no error banner: ' + err);

    // --- only a list of the server's is a list ---
    const here = () => page.evaluate(() => cljs.core.clj__GT_js(cljs.core.deref(loretile.store.graphs)).map((g) => g.id));
    const open = async (g) => { await page.goto(app.base + '#/g/' + encodeURIComponent(g) + '/', { waitUntil: 'networkidle0' });
      await page.waitForFunction((g) => cljs.core.deref(loretile.store.current) === g && !loretile.store.loading_QMARK_(), { timeout: 15000 }, g); await sleep(300); };
    await open(A); await open(B); await open(C);
    for (const [body, name] of [['', 'an empty body'], ['<html>starting…</html>', 'a page'], ['{:error "starting"}', 'a map']]) {
      await page.evaluate(async (body) => {
        const f = window.fetch; window.fetch = (u, o) => (/api\/graphs$/.test(u) ? Promise.resolve(new Response(body, { status: 200, headers: { 'content-type': 'text/plain' } })) : f(u, o));
        await loretile.sync.refresh_list_BANG_(); window.fetch = f; }, body);
      const gs = await here();
      check([A, B, C].every((g) => gs.includes(g)), `${name} for the list of graphs forgets none: ${gs.join(' ')}`);
    }
    const kept = await page.evaluate(async () => { let c; const f = window.fetch; window.fetch = (u, o) => { if (/api\/graphs$/.test(u)) c = (o || {}).cache; return f(u, o); };
      await loretile.sync.refresh_list_BANG_(); window.fetch = f; return c; }); await sleep(300);
    check(kept === 'no-store', 'the list is never one the browser remembered: cache ' + kept);
    check(!(await page.$('.error')), 'the server\'s list again: no banner');

    // --- two graphs gone in one list, an edit held in each, a dialog half filled in the open one ---
    const long = 'Длинный текст, который человек писал полчаса. '.repeat(12).trim();
    const hold = async (g, v) => { await open(g); await page.evaluate(async (v) => {
      const f = window.fetch; window.fetch = (u, o) => (String(u).includes('graph/append') ? Promise.reject(new TypeError('offline')) : f(u, o));
      await loretileAppend(`{:ev/type :change :ops [[:node-set "n" {:properties {"memo" "${v}"}}]]}`); window.fetch = f; }, v); };
    await hold(A, 'первое'); await hold(B, long);
    await page.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(300);
    await page.evaluate(() => document.querySelector('.rail .nav-add').click());
    await page.waitForSelector('.modal input');
    await page.type('.modal input', 'Половина'); await page.type('.modal textarea', 'описание, которое не дописали');
    await app.op('delete', { graph: A }); await app.op('delete', { graph: B });
    await page.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(800);
    const stands = () => page.evaluate(() => ({ current: cljs.core.deref(loretile.store.current), hash: location.hash, modal: !!document.querySelector('.modal'),
      losses: [...document.querySelectorAll('.error.losses .loss')].map((e) => e.textContent), errors: document.querySelectorAll('.error').length }));
    let st = await stands();
    check(st.losses.length === 2 && /Граф А.*memo: первое/.test(st.losses[0]) && st.losses[1].includes('Граф Б') && st.losses[1].includes(long),
      `both graphs' lost words in one banner, a line each, whole: ${JSON.stringify(st.losses)}`);
    check(/Половина/.test(st.losses[1]) && /описание, которое не дописали/.test(st.losses[1]), 'and what stood in the half-filled dialog');
    check(st.current === null && st.hash === '#/graphs' && !st.modal, `no graph open, the Graphs view, no dialog left: ${JSON.stringify([st.current, st.hash, st.modal])}`);
    check(!/Половина/.test(await app.events(C)), 'nothing of it in another graph');
    // a later error does not take it away; nothing but its × does
    await page.evaluate(() => { loretile.sync.lost_BANG_(new Error('offline')); }); await sleep(400);
    st = await stands();
    check(st.losses.length === 2 && st.errors === 2, `«Нет связи» comes under it, not over it: ${st.losses.length} lines, ${st.errors} banners`);
    await browser.defaultBrowserContext().overridePermissions(app.base.replace(/\/$/, ''), ['clipboard-read', 'clipboard-write']);
    await page.bringToFront(); await page.click('.losses .copy-words'); await sleep(400);
    const copied = await page.evaluate(() => navigator.clipboard.readText());
    check(copied.includes(long) && /первое/.test(copied) && /Половина/.test(copied), `«Скопировать» copies all of it (${copied.length} characters)`);
    await page.setViewport({ width: 390, height: 800 }); await sleep(300);
    check(await page.evaluate(() => document.documentElement.scrollWidth <= 390 && document.querySelector('.losses').offsetHeight < 420), 'at 390 px it is cut, not wider than the page: ' + await page.$eval('.losses', (e) => e.offsetHeight) + ' px high');
    const inSight = () => page.evaluate(() => { scrollTo(0, document.documentElement.scrollHeight); const e = document.querySelector('.losses'), r = e.getBoundingClientRect();
      return { scrolled: scrollY, top: Math.round(r.top), seen: e.contains(document.elementFromPoint(r.left + 30, r.top + 20)) }; });
    let at = await inSight();
    check(at.scrolled > 100 && at.top === 0 && at.seen, `the page scrolled down at 390 px: the banner in sight, on top (${JSON.stringify(at)})`);
    await page.setViewport({ width: 1280, height: 500 }); await sleep(200);
    at = await inSight();
    check(at.scrolled > 100 && at.top === 0 && at.seen, `and at 1280 px (${JSON.stringify(at)})`);
    await page.setViewport({ width: 1280, height: 900 }); await page.evaluate(() => scrollTo(0, 0)); await sleep(200);
    await page.click('.losses button[aria-label="Закрыть"]'); await sleep(200);
    check(!(await page.$('.losses')), 'its × closes it');

    // --- a loss while a dialog of another graph is open, on a page with no clipboard of its own (plain http) ---
    await hold(D, 'слова графа Г'); await open(C);
    await page.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(300);
    await page.evaluate(() => document.querySelector('.rail .nav-add').click()); await page.waitForSelector('.modal input');
    await app.op('delete', { graph: D }); await page.evaluate(() => loretile.sync.refresh_list_BANG_()); await page.waitForSelector('.modal .losses .copy-words', { timeout: 5000 }).catch(() => {});
    const byHand = async (works) => { await page.evaluate((works) => { Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true });
      if (!works) document.execCommand = () => false; window.prompt = () => { window.__asked = true; }; }, works);
      await page.click('.modal .losses .copy-words'); await sleep(500);
      return page.evaluate(async () => { delete navigator.clipboard; delete document.execCommand; return { clipboard: await navigator.clipboard.readText(), said: /Текст скопирован/.test(document.body.innerText), asked: !!window.__asked }; }); };
    let c = await byHand(false);
    check(!/слова графа Г/.test(c.clipboard) && !c.said && c.asked, `the browser refuses to copy: not said to be copied, the text is offered in a prompt (${JSON.stringify(c)})`);
    c = await byHand(true);
    check(/слова графа Г/.test(c.clipboard) && c.said, `«Скопировать» inside a dialog, no clipboard of the page's own: copied, and said so (${JSON.stringify(c)})`);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `STALE GRAPHS CHECK FAILED: ${failures}` : 'STALE GRAPHS CHECK OK');
  process.exit(failures ? 1 : 0);
})();
