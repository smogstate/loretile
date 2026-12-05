// Others' edits show without a reload (2026-12-05: a browser showed the old
// values until a reload). Two browsers (separate profiles) on one graph: B
// changes a property and adds a topic — A shows both within ~20 s, its node
// popup too; a field A is typing in is not overwritten (a small «Граф
// изменили — Обновить» note instead); a hidden tab does not ask the server.
// Usage: node test/live-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const G = 'urn:test:live';

(async () => {
  const app = await startApp();
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: G, id: 'c1', create: { title: 'Живой граф' },
    // on the Learning model (a new graph's default): a Section declares no field, so it takes any property
    nodes: [{ id: 'n1', type: 'Section', title: 'Сервис', properties: { owner: 'альфа', size: '3' } }] })).stored, 'the graph is on the server');
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const open = async (hash) => {
    const ctx = await browser.createBrowserContext();
    const p = await ctx.newPage();
    p.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await p.setViewport({ width: 1280, height: 900 });
    await p.evaluateOnNewDocument((g) => {
      if (!sessionStorage.getItem('seeded')) {
        localStorage.clear(); sessionStorage.setItem('seeded', '1');
        localStorage.setItem('loretile-locale', 'ru');
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
        localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Живой граф" :server? true}]`);
        localStorage.setItem('loretile-graph', `"${g}"`);
      }
    }, G);
    await p.goto(app.base + hash, { waitUntil: 'networkidle0' });
    await app.loaded(p);
    return p;
  };
  const append = (p, edn) => p.evaluate((s) => window.loretileAppend(s), edn);
  const value = (p, key) => p.evaluate((k) => {
    const row = [...document.querySelectorAll('.gpopup .prop-row')].find((r) => r.querySelector('.prop-key').value === k);
    return row ? row.querySelector('.prop-value').value : null; }, key);
  const waitFor = async (f, ms) => { for (let t = 0; t < ms; t += 500) { if (await f()) return true; await sleep(500); } return false; };
  try {
    const A = await open('#/c/n1');
    const B = await open('#/');
    check(await value(A, 'size') === '3', 'A shows the topic\'s popup with its property');

    // B changes a property and adds a topic: A, untouched, shows both
    check(await append(B, '{:ev/type :change :ops [[:node-set "n1" {:properties {"size" "10"}}]]}') === null, 'B changes a property');
    check(await append(B, '{:ev/type :change :ops [[:node-set "n2" {:title "Новый узел" :kind :Section}]]}') === null, 'B adds a topic');
    const t0 = Date.now();
    check(await waitFor(async () => await value(A, 'size') === '10', 20000), `A's popup shows the new value without a reload (${Math.round((Date.now() - t0) / 1000)} s)`);
    check(await waitFor(() => A.evaluate(() => [...document.querySelectorAll('svg.graph .node')].some((n) => /Новый узел/.test(n.textContent))), 5000),
      'A\'s map shows the new topic');

    // A types in a field (not left yet); B changes another property: what A typed stays
    await A.focus('.gpopup .prop-row .prop-value');
    await A.evaluate(() => { const e = document.activeElement; e.value = ''; });
    await A.keyboard.type('бета-команда');
    const typedKey = await A.evaluate(() => document.activeElement.closest('.prop-row').querySelector('.prop-key').value);
    check(await append(B, '{:ev/type :change :ops [[:node-set "n1" {:properties {"tier" "1"}}]]}') === null, 'B changes another property meanwhile');
    check(await waitFor(() => A.evaluate(() => !!document.querySelector('.gpopup .remote-note')), 20000), 'A is told the graph changed («Обновить»), not remounted');
    check(await A.evaluate(() => document.activeElement && document.activeElement.value) === 'бета-команда'
      && await value(A, typedKey) === 'бета-команда', 'what A is typing is not overwritten, the field keeps focus');
    await A.click('.gpopup .remote-refresh'); await sleep(500);
    check(await value(A, 'tier') === '1' && !(await A.$('.gpopup .remote-note')), '«Обновить» shows the new property, the note goes');

    // a hidden tab asks nothing; shown again, it pulls at once
    await A.evaluate(() => { window.__pulls = 0; const f = window.fetch;
      window.fetch = (u, o) => { if (/api\/graph\/events/.test(String(u))) window.__pulls++; return f(u, o); };
      Object.defineProperty(document, 'hidden', { configurable: true, get: () => true });
      document.dispatchEvent(new Event('visibilitychange')); });
    await sleep(12000);
    check(await A.evaluate(() => window.__pulls) === 0, 'a hidden tab does not ask the server');
    await A.evaluate(() => { Object.defineProperty(document, 'hidden', { configurable: true, get: () => false });
      document.dispatchEvent(new Event('visibilitychange')); });
    await sleep(1500);
    check(await A.evaluate(() => window.__pulls) >= 1, 'shown again, it pulls at once');
  } catch (e) {
    console.log('FAIL', e.stack);
    failures++;
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})();
