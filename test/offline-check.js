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
// A TAB LEFT OPEN OVERNIGHT (public issue #24): every request has a time limit;
// × closes the banner until something changes; «Повторить» asks at once and says
// what came of it; a held edit survives a reload, never sent by itself — a
// personal value never kept, said so; «Не сохранять» gives one up. A machine that
// is GONE (a relay that swallows what it is sent): the banner after a minute, with
// the operator's link; back again, Retry and an unopened graph work without a reload.
// Usage: node test/offline-check.js
const net = require('net');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:services', DATA = 'urn:test:fleet';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}', env: { APP_START_URL: 'https://start.example/again' } });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Services', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { replicas: { value: 'integer', min: 0 }, owner: { value: 'text' }, phone: { value: 'text', personal: true } } } }] })).stored, 'an ontology with a number field');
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
  // what the browser is asked for with no time limit
  await page.evaluateOnNewDocument(() => { const f = window.fetch; window.__unlimited = [];
    window.fetch = (u, o) => { if (!(o && o.signal)) window.__unlimited.push(String(u)); return f(u, o); }; });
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
    for (const h of ['#/home', '#/kpi', '#/c/s1']) { await page.goto(app.base + h, { waitUntil: 'networkidle0' }); await sleep(800); }
    const unlimited = await page.evaluate(() => [...new Set(window.__unlimited)]);
    check(unlimited.length === 0, 'every request of the page has a time limit; without one: ' + (unlimited.join(', ') || 'none'));

    const fieldOf = (pg, name) => pg.evaluateHandle((name) => {
      const l = document.querySelector(`.node-props .field-name[data-field="${name}"]`);
      return l && l.closest('.field-head').nextElementSibling;
    }, name);
    const valueOf = async (pg, name) => (await fieldOf(pg, name)).evaluate((e) => e.value);
    const typeIn = async (pg, name, v) => {
      const f = await fieldOf(pg, name);
      await f.focus(); await f.evaluate((e) => e.select());
      await pg.keyboard.type(String(v)); await pg.keyboard.press('Enter');
    };
    const value = () => valueOf(page, 'replicas');
    const type = (v) => typeIn(page, 'replicas', v);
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

    // --- a proxy answers 404 while the server is replaced: no answer, not «no graph» (2026-12-26) ---
    await page.evaluate(() => { window.__f = window.fetch;
      window.fetch = (u, o) => (/api\/graph\//.test(u) ? Promise.resolve(new Response('404 page not found\n', { status: 404 })) : /api\/graphs$/.test(u) ? Promise.resolve(new Response('', { status: 200 })) : window.__f(u, o)); });
    await type(8); await sleep(1500);
    const isHere = () => page.evaluate((g) => cljs.core.deref(loretile.store.current) === g && cljs.core.clj__GT_js(cljs.core.deref(loretile.store.graphs)).some((x) => x.id === g), DATA);
    check(await isHere() && await mark() && await value() === '8' && /Нет связи/.test(await banner()), `a proxy's 404 to an edit: the graph stays, the edit held: ${await banner()}`);
    await page.evaluate((g) => loretile.sync.sync_BANG_(g), DATA); await sleep(1000);
    check(await isHere() && await mark(), '… its 404 to a pull, an empty list of graphs: the same');
    await page.evaluate(() => { window.fetch = window.__f; });
    if (await page.$('.error button.retry')) await page.click('.error button.retry');
    check(await waitFor(async () => (await stored()).includes('"replicas" 8'), 10000), 'the server back: «Повторить» saves it');
    await sleep(500);
    // a 200 that is no answer of the server's: nothing is stored by it
    for (const [n, body] of [[21, ''], [22, '{}']]) {
      await page.evaluate((body) => { window.__f = window.fetch; window.fetch = (u, o) => (/api\/graph\/(append|events)$/.test(u) ? Promise.resolve(new Response(body, { status: 200 })) : window.__f(u, o)); }, body);
      await type(n); await sleep(1000); await page.evaluate((g) => loretile.sync.sync_BANG_(g), DATA); await sleep(600);
      check(await isHere() && await mark() && await value() === String(n) && /Нет связи/.test(await banner()), `200 with «${body}» to an edit and to a pull: no answer, the edit held (${await value()}, ${await banner()})`);
      await page.evaluate(() => { window.fetch = window.__f; });
      if (await page.$('.error button.retry')) await page.click('.error button.retry');
      check(await waitFor(async () => (await stored()).includes(`"replicas" ${n}`), 10000), '… saved by «Повторить»'); await sleep(500);
    }

    // --- the banner: closed, it stays closed until something changes; Retry says what came of it ---
    const kept = () => page.evaluate(() => localStorage.getItem('loretile-unsaved') || '');
    const marks = () => page.$$eval('.node-props .unsaved-mark', (ms) => ms.length);
    const tab2 = await browser.newPage();
    await tab2.setViewport({ width: 1280, height: 900 });
    await tab2.goto(app.base + '#/c/s1', { waitUntil: 'networkidle0' }); await app.loaded(tab2); await sleep(800);
    await page.bringToFront();
    await app.down();
    check(await waitFor(async () => /Нет связи/.test(await banner()), 25000), 'the server down: the next pull says there is no connection');
    await page.click('.error button[aria-label="Закрыть"]'); await sleep(300);
    const again = await waitFor(async () => (await banner()) !== '', 25000);
    check(!again, 'closed with ×, the banner does not come back by itself (25 s, two pulls)' + (again ? ': ' + await banner() : ''));
    await type(9); await sleep(1500);
    check(/Нет связи/.test(await banner()) && await mark(), 'a new edit that fails brings it back');
    await page.click('.error button.retry'); await sleep(1500);
    check(/В \d+:\d\d:\d\d снова нет ответа/.test(await banner()), '«Повторить» with the server still down: when it asked, and that nothing answered: ' + await banner());

    // --- a held edit survives a reload; a personal value is never kept ---
    await typeIn(page, 'phone', '+49 170 1234567'); await sleep(1500);
    check(/ввести снова/.test(await banner()), 'a personal value held: the banner says it has to be typed again after a reload: ' + await banner());
    // another tab holds an edit of its own: neither writes over the other's
    await tab2.bringToFront(); await typeIn(tab2, 'owner', 'Анна'); await sleep(1500);
    await page.bringToFront();
    check(/"replicas" 9/.test(await kept()) && /"owner" "Анна"/.test(await kept()), 'what both tabs hold is kept on the device: ' + await kept());
    check(/replicas/.test(await kept()) && !/1234567|phone/.test(await kept()), '… the personal value is not');
    await tab2.close();
    await app.up();
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(1500);
    check(await value() === '9' && await valueOf(page, 'owner') === 'Анна' && await marks() === 2,
      `after a reload both are offered again, marked «не сохранено» (${await value()}, ${await valueOf(page, 'owner')}, ${await marks()} marks)`);
    check(await valueOf(page, 'phone') === '', '… the personal one is empty');
    await sleep(11000);
    check(!(await stored()).includes('"replicas" 9'), 'and nothing was sent by itself');
    const discard = await page.$('.node-props .field-row:has([data-field="owner"]) .unsaved-discard');
    if (discard) await discard.click();
    await sleep(500);
    check(!!discard && await valueOf(page, 'owner') === '' && await marks() === 1 && !/Анна/.test(await kept()),
      '«Не сохранять» gives one up: the stored value again, off the device; the other still held');
    // a tab opened meanwhile offers it as well — until it is saved in the other one
    const tab3 = await browser.newPage();
    await tab3.goto(app.base + '#/c/s1', { waitUntil: 'networkidle0' }); await app.loaded(tab3); await sleep(800);
    const heldIn3 = () => tab3.evaluate(() => /"replicas" 9/.test(cljs.core.pr_str(cljs.core.deref(loretile.store.unsaved))));
    const had = await heldIn3();
    await page.bringToFront();
    if (await page.$('.node-props .unsaved-retry')) await page.click('.node-props .unsaved-retry');
    check(await waitFor(async () => (await stored()).includes('"replicas" 9'), 8000), 'its «Повторить» saves the one that was kept');
    await sleep(500);
    check(had && !(await heldIn3()), 'and a tab that offered it too no longer does');
    await tab3.close();
    await sleep(500);
    check(await marks() === 0 && !/replicas/.test(await kept()), 'saved: no mark, off the device');

    // reloaded while the edit still waits for its answer
    await page.evaluate(() => { const f = window.fetch; window.fetch = (u, o) => (String(u).includes('graph/append') ? new Promise(() => {}) : f(u, o)); });
    await type(10); await sleep(1200);
    check(await sign(), 'an edit waiting for its answer');
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(1000);
    check(await value() === '10' && await mark() && !(await stored()).includes('"replicas" 10'), `reloaded meanwhile: offered again too, not saved (${await value()})`);
    if (await page.$('.node-props .unsaved-discard')) await page.click('.node-props .unsaved-discard');
    await sleep(300);

    // --- the machine is GONE: what is sent gets no answer and no error, for good ---
    let gone = false;
    const conns = new Set();
    const relay = net.createServer((c) => {
      conns.add(c); c.dead = gone; c.on('error', () => {});
      if (gone) return;   // a connection made meanwhile stays silent, when the machine is back too
      const s = net.connect(app.port, 'localhost');
      s.on('error', () => c.destroy()); c.on('close', () => s.destroy()); s.on('close', () => { if (!c.dead) c.destroy(); });
      c.on('data', (d) => { if (!c.dead) s.write(d); });
      s.on('data', (d) => { if (!c.dead) c.write(d); });
    });
    await new Promise((ok) => relay.listen(0, ok));
    const far = await (await browser.createBrowserContext()).newPage();
    far.on('pageerror', (e) => console.log('PAGE ERROR (far)', e.message));
    await far.setViewport({ width: 1280, height: 900 });
    const FAR = `http://localhost:${relay.address().port}/`, OTHER = 'urn:test:other';
    await far.goto(FAR, { waitUntil: 'networkidle0' });
    await far.evaluate((d) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
    }, DATA);
    await far.reload({ waitUntil: 'networkidle0' }); await app.loaded(far); await sleep(800);
    const farBanner = () => far.$eval('.error', (e) => e.textContent).catch(() => '');
    const openOther = async () => { await far.evaluate(() => { location.hash = '#/graphs'; }); await sleep(300); await far.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(OTHER)); };
    gone = true; for (const c of conns) c.dead = true;
    await openOther();   // a graph not here yet: its ask is never answered
    check(await waitFor(async () => /Нет связи/.test(await farBanner()), 40000), 'a machine that is gone: the banner, once the pull gives up');
    check(!(await far.$('.error a.start-again')), 'no link to start it at once');
    check(await waitFor(async () => /больше минуты/.test(await farBanner()), 100000), 'for over a minute: the banner says so: ' + await farBanner());
    check(await far.$eval('.error a.start-again', (a) => a.textContent + ' ' + a.getAttribute('href')).catch(() => '') === 'Запустить снова https://start.example/again', '… with the operator\'s link');
    await far.screenshot({ path: path.join(__dirname, 'shot-offline-long.png') });
    await far.setViewport({ width: 390, height: 800 }); await sleep(300);
    await far.screenshot({ path: path.join(__dirname, 'shot-offline-long-phone.png') });
    check(await far.evaluate(() => document.documentElement.scrollWidth <= 390), 'at 390 px the banner does not widen the page');
    await far.setViewport({ width: 1280, height: 900 }); await sleep(300);
    gone = false;
    const t0 = Date.now();
    if (await far.$('.error button.retry')) await far.click('.error button.retry');
    const trying = await farBanner();
    const back2 = await waitFor(async () => (await farBanner()) === '', 15000);
    check(back2, `back again: «Повторить» finds it, no reload (${Date.now() - t0} ms; meanwhile: ${trying})`);
    const saved = await far.evaluate(() => loretileAppend('{:ev/type :change :ops [[:node-set "s1" {:properties {"owner" "Борис"}}]]}'));
    check(!saved, 'and an edit is stored: the asks nobody answered hold no connection of the browser\'s: ' + (saved || 'stored'));
    await openOther();
    const there = await waitFor(() => far.evaluate((g) => cljs.core.deref(loretile.store.current) === g && !loretile.store.loading_QMARK_(), OTHER), 20000);
    check(there, 'and the graph whose ask was lost opens, no reload');
    // no graph open yet, so no pull to tell: the opening screen says it too, and finds the server again by itself
    const first = await (await browser.createBrowserContext()).newPage();
    await first.goto(FAR, { waitUntil: 'networkidle0' }); await sleep(500);
    gone = true; for (const c of conns) c.dead = true;
    await first.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(OTHER));
    const firstBanner = () => first.$('.error').then((e) => !!e);
    check(await waitFor(firstBanner, 40000), 'the first graph opened from a machine that is gone: the banner, not silence');
    gone = false;
    check(await waitFor(async () => !(await firstBanner()), 40000), 'and it goes by itself when the machine is back');
    relay.close(); for (const c of conns) c.destroy();

    // its graph gone: what was held of it goes too
    await page.evaluate(() => { window.__g = window.fetch; window.fetch = (u, o) => (String(u).includes('graph/append') ? Promise.reject(new TypeError('offline')) : window.__g(u, o)); });
    await type(11); await sleep(800);
    check(/"replicas" 11/.test(await kept()), 'an edit held');
    await page.evaluate((g) => { window.fetch = window.__g; return loretile.sync.delete_graph_BANG_(g); }, DATA); await sleep(500);
    check(await kept() !== '' && !/replicas/.test(await kept()), 'its graph deleted: off the device');
  } finally {
    try { app.proc().kill('SIGCONT'); } catch (_) {}
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
