// A device's list of graphs follows the server: a graph this browser opened
// from the server — a demo, one from the server's list, one the «new graph»
// form made — that the server no longer holds (its database replaced, the
// graph deleted elsewhere) is forgotten here at the next listing, instead of
// being listed and opening empty (2026-12-01: demos seen, not opening, on a
// site whose database never had them). A first visit's graph, kept here until
// its first edit, stays; so does every graph the server holds.
// Usage: node test/stale-graphs-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: false });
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
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(1500);
    const reg = await page.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.store.graphs)));
    check(!/urn:loretile:demo:sql/.test(reg), 'a demo the server does not hold is forgotten here');
    check(!/urn:loretile:graph:gone/.test(reg), 'and so is a graph opened from the server that it no longer holds');
    check(/urn:loretile:graph:demo/.test(reg), 'a graph the server holds stays');
    check(/urn:loretile:graph:here/.test(reg), "a graph never stored (a first visit's, until its first edit) stays");
    const cur = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    check(cur !== 'urn:loretile:demo:sql', 'the open graph was the stale demo: another one is open now (' + cur + ')');
    await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(1000);
    const text = await page.$eval('.graphs-page', (e) => e.textContent);
    check(!/SQL для аналитиков/.test(text) && !/Пропал с сервера/.test(text) && /Есть на сервере/.test(text), 'the Graphs view lists only what can be opened');
    const err = await page.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.store.last_error)));
    check(err === 'nil', 'with no error banner: ' + err);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `STALE GRAPHS CHECK FAILED: ${failures}` : 'STALE GRAPHS CHECK OK');
  process.exit(failures ? 1 : 0);
})();
