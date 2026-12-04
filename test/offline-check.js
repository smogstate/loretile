// A server that does not answer (wiki/Graph-Sync.md, server-first): an edit
// typed into a node's field while the server is FROZEN (SIGSTOP) shows the
// «Сохраняется…» sign, then — no answer in time — is taken back exactly as a
// refusal: the field shows the stored value again, the banner says the edits
// were taken back, and when the server thaws it refuses the late request
// (its deadline passed), so the server's rows never change. The server DOWN:
// the edit is taken back at once, the same way. Back up: a new edit saves,
// and nothing taken back was sent.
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

    // --- FROZEN: the request reaches the socket, nothing answers ---
    app.proc().kill('SIGSTOP');
    await type(5);
    await sleep(250);
    check(!(await sign()), 'no sign at once: a quick answer never shows it');
    await sleep(1000);
    check(await sign() && /Сохраняется/.test(await page.$eval('.saving-sign', (e) => e.textContent)), 'an unanswered edit shows «Сохраняется…» after a moment');
    const back = await waitFor(async () => (await queue()) === 0, 20000);
    check(back, 'no answer in time: the edit leaves the queue (taken back)');
    await sleep(300);
    check(await value() === '4', 'the field shows the stored value again, not the typed 5: ' + await value());
    check(/отменены/.test(await banner()), 'the banner says the edits were taken back: ' + await banner());
    check(!(await sign()), 'the sign is gone');
    app.proc().kill('SIGCONT');
    await sleep(2500);
    const s1 = await stored();
    check(s1.length === 1 && s1[0] === '"replicas" 4', 'the thawed server refused the late request: its rows unchanged ' + JSON.stringify(s1));
    await page.click('.error .x, .error button').catch(() => {});

    // --- DOWN: the request cannot reach the server ---
    await app.down();
    await type(6);
    check(await waitFor(async () => (await queue()) === 0, 5000), 'the server down: the edit is taken back at once');
    await sleep(300);
    check(await value() === '4', 'the field shows the stored 4 again: ' + await value());
    check(/отменены/.test(await banner()), 'and the banner says so');

    // --- BACK: a new edit saves, nothing taken back is sent ---
    await app.up();
    await page.click('.error .x, .error button').catch(() => {});
    await type(7);
    check(await waitFor(async () => (await stored()).includes('"replicas" 7'), 8000), 'the server back: a new edit is stored');
    await sleep(500);
    const s2 = await stored();
    check(!s2.includes('"replicas" 5') && !s2.includes('"replicas" 6'), 'nothing taken back reached the server: ' + JSON.stringify(s2));
    check(await value() === '7' && (await queue()) === 0, 'the field shows 7, the queue is empty');
  } finally {
    try { app.proc().kill('SIGCONT'); } catch (_) {}
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
