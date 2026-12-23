// A server that does not answer (wiki/Graph-Sync.md, server-first): an edit
// typed into a node's field while the server is FROZEN (SIGSTOP) shows the
// «Сохраняется…» sign, then — no answer in time — leaves the queue, but the
// field KEEPS the typed value, marked «не сохранено» with «Повторить», and
// ONE banner says «Нет связи…» (no server or device words). When the server
// thaws it refuses the late request (its deadline passed): nothing is resent
// by itself — the field's Retry saves it. The server DOWN: the same at once;
// a dialog's «Add» says so inside the dialog; Escape and a new address close
// dialogs; the Graphs list keeps the last full list, marked possibly stale.
// Back up: the banner's Retry saves what was held. A guard's REFUSAL still
// takes the edit back to the stored value.
// Usage: node test/offline-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:services', DATA = 'urn:test:fleet';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Services', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { replicas: { value: 'integer', min: 0 } } } }] })).stored, 'an ontology with a number field');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [{ id: 's1', type: 'Service', title: 'Альфа', properties: { replicas: 4 } }] })).stored, 'a graph with a service of 4 replicas');
  check((await patch({ graph: 'urn:test:other', id: 'x1', create: { title: 'Другой' },
    nodes: [{ id: 'x', type: 'Concept', title: 'Икс' }] })).stored, 'a third graph, never opened in the browser');
  const date = (await fetch(app.base + 'api/health')).headers.get('date');
  check(!!date, 'the server\'s answers carry its clock (Date): ' + date);

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  try {
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Services" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    // the Graphs list while the server answers: three (one never opened here),
    // and the Learning model every server holds
    await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(800);
    const listedUp = await page.$$eval('.graph-list li', (ls) => ls.length);
    check(listedUp === 5, 'the Graphs list shows the server\'s three graphs, the Learning model and the «Core» pack (no add-on: no Flow): ' + listedUp);
    await page.goto(app.base + '#/c/s1', { waitUntil: 'networkidle0' }); await sleep(800);

    const field = () => page.evaluateHandle(() => {
      const l = document.querySelector('.node-props .field-name[data-field="replicas"]');
      return l && l.closest('.field-head').nextElementSibling;
    });
    const value = async () => (await field()).evaluate((e) => e.value);
    const type = async (v) => {
      const f = await field();
      await f.focus(); await f.evaluate((e) => e.select());
      await page.keyboard.type(String(v)); await page.keyboard.press('Enter');
    };
    const banner = () => page.$eval('.error', (e) => e.textContent).catch(() => '');
    const sign = () => page.$('.saving-sign').then((e) => !!e);
    const queue = () => page.evaluate(() => cljs.core.count(cljs.core.deref(loretile.store.events)));
    const stored = async () => (await app.events(DATA)).match(/"replicas" \d+/g) || [];
    const waitFor = async (f, ms) => { for (let t = 0; t < ms; t += 250) { if (await f()) return true; await sleep(250); } return false; };
    check(await value() === '4', 'the field shows the stored 4');

    const mark = () => page.$('.node-props .unsaved-mark').then((e) => !!e);
    const noStorageWords = (s) => !/сервер|устройств/i.test(s);

    // --- FROZEN: the request reaches the socket, nothing answers ---
    app.proc().kill('SIGSTOP');
    await type(5);
    await sleep(250);
    check(!(await sign()), 'no sign at once: a quick answer never shows it');
    await sleep(1000);
    check(await sign() && /Сохраняется/.test(await page.$eval('.saving-sign', (e) => e.textContent)), 'an unanswered edit shows «Сохраняется…» after a moment');
    const back = await waitFor(async () => (await queue()) === 0, 20000);
    check(back, 'no answer in time: the edit leaves the queue (held, never resent by itself)');
    await sleep(300);
    check(await value() === '5', 'the field keeps the typed 5 (no snap back): ' + await value());
    check(await mark() && /не сохранено/.test(await page.$eval('.node-props .unsaved-mark', (e) => e.textContent)), 'marked «не сохранено», with «Повторить»');
    check(/Нет связи/.test(await banner()) && (await page.$$('.error')).length === 1, 'ONE banner: «Нет связи…»: ' + await banner());
    check(noStorageWords(await banner()), 'the banner names no server or device');
    check(!!(await page.$('.error button.retry')), 'the banner offers «Повторить»');
    check(!(await sign()), 'the sign is gone');
    app.proc().kill('SIGCONT');
    await sleep(2500);
    const s1 = await stored();
    check(s1.length === 1 && s1[0] === '"replicas" 4', 'the thawed server refused the late request: its rows unchanged ' + JSON.stringify(s1));
    check(await value() === '5' && await mark(), 'nothing was resent by itself: still 5, still «не сохранено»');
    // the field's own Retry, the server answering again: saved
    await page.click('.node-props .unsaved-mark button');
    check(await waitFor(async () => (await stored()).includes('"replicas" 5'), 8000), 'the field\'s «Повторить» saves the typed 5');
    await sleep(400);
    check(!(await mark()) && await value() === '5', 'saved: the mark is gone, the field shows 5');

    // --- DOWN: the request cannot reach the server ---
    await app.down();
    await type(6);
    check(await waitFor(async () => (await queue()) === 0, 5000), 'the server down: the edit leaves the queue at once');
    await sleep(300);
    check(await value() === '6' && await mark(), 'the field keeps the typed 6, marked unsaved: ' + await value());
    check(/Нет связи/.test(await banner()) && (await page.$$('.error')).length === 1, 'one banner says there is no connection');

    // a dialog while down: «Add» tells inside the dialog; Escape and navigation close dialogs
    await page.goto(app.base + '#/', { waitUntil: 'domcontentloaded' }); await sleep(500);
    await page.evaluate(() => document.querySelector('.rail .nav-add').click());
    await page.waitForSelector('.modal input');
    await page.waitForSelector('.modal select.node-type option[value="Service"]', { timeout: 10000 }); await page.select('.modal select.node-type', 'Service');   // the open graph is on the Services model
    await page.type('.modal input', 'Бета');
    await page.click('.modal button.primary'); await sleep(1500);
    check(!!(await page.$('.modal .form .error')) && /Нет связи/.test(await page.$eval('.modal .form .error', (e) => e.textContent)),
      'adding a node with no connection: the error shows INSIDE the dialog');
    check((await page.$$('.error')).length === 1, 'and only there — no second banner behind it');
    check(await page.$eval('.modal input', (e) => e.value) === 'Бета', 'the dialog keeps what was typed');
    await page.keyboard.press('Escape'); await sleep(200);
    check(!(await page.$('.modal')), 'Escape closes the dialog');
    await page.evaluate(() => document.querySelector('.rail .nav-add').click());
    await page.waitForSelector('.modal input');
    await page.evaluate(() => { location.hash = '#/graphs'; }); await sleep(500);
    check(!(await page.$('.modal')), 'a dialog does not follow to another page');
    // the Graphs list, no connection: the full list as last loaded, said to be maybe stale
    const titles = await page.$$eval('.graph-list li', (ls) => ls.length);
    check(titles === listedUp, `the Graphs list keeps every graph from the last load: ${titles} of ${listedUp}`);
    check(/не самым свежим/.test(await page.$eval('.list-stale', (e) => e.textContent).catch(() => '')), 'marked «может быть не самым свежим»');
    const pageText = await page.$eval('.graphs-page', (e) => e.textContent);
    check(!/на этом устройстве|не отвечает/.test(pageText), 'no «this device» / «server not answering» wording');
    // the demo picker, too, goes with Escape (seeded graphs: none offered here — the add-node form stands for it)
    await page.goto(app.base + '#/c/s1', { waitUntil: 'domcontentloaded' }); await sleep(800);
    check(await value() === '6' && await mark(), 'back on the node: the held 6 is still shown, marked');

    // --- BACK: the banner's Retry sends what was held; a new edit saves ---
    await app.up();
    await page.click('.error button.retry');
    check(await waitFor(async () => (await stored()).includes('"replicas" 6'), 10000), 'the server back: «Повторить» saves the held 6');
    await sleep(500);
    check(!(await mark()) && !/Нет связи/.test(await banner()), 'the mark and the banner are gone');
    await type(7);
    check(await waitFor(async () => (await stored()).includes('"replicas" 7'), 8000), 'a new edit is stored');
    await sleep(500);
    check(await value() === '7' && (await queue()) === 0, 'the field shows 7, the queue is empty');

    // --- a REFUSAL by the guard still takes back: the stored value is the truth ---
    // the field typed, the server's guard says no (its 422 for that event)
    await page.evaluate(() => { window.__f = window.fetch; window.fetch = (u, o) => {
      if (!String(u).includes('api/graph/append')) return window.__f(u, o);
      const evs = cljs.core.get(cljs.reader.read_string(o.body), cljs.core.keyword('events'));
      const id = cljs.core.get(cljs.core.first(evs), cljs.core.keyword('ev/id'));
      return Promise.resolve(new Response(`{:error :property-misfit :detail [] :event "${id}"}`, { status: 422 })); }; });
    await type(8);
    await sleep(800);
    check(await value() === '7' && !(await mark()), 'a typed value the guard refuses: taken back to the stored 7, nothing marked unsaved: ' + await value());
    await page.evaluate(() => { window.fetch = window.__f; });
    const answer = await page.evaluate(() => loretileAppend('{:ev/type :change :ops [[:node-set "s1" {:properties {"replicas" "много"}}]]}'));
    check(/server-refused/.test(answer || ''), 'a value the type refuses: the server refuses it (' + (answer || '').slice(0, 80) + ')');
    await sleep(500);
    check(await value() === '7' && !(await mark()), 'refused: taken back to the stored 7, nothing marked unsaved');
    const s2 = await stored();
    check(!s2.includes('"replicas" "много"'), 'and it never reached the rows: ' + JSON.stringify(s2));
  } finally {
    try { app.proc().kill('SIGCONT'); } catch (_) {}
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
