// THE TRANSCRIPT PAGE of a server session and its TRAJECTORY (loretile.trajectory,
// `POST /api/session {op trajectory}`, wiki/Code.md § Sessions): two documents
// read on the server by a fake GATEWAY — the first part's call answered 503
// once (the run waits and tries it again), the second part's refused (400: the
// run fails at once). The run card opens the page; the tree shows every step,
// the retry and the failure with its reason, the later steps skipped; the
// totals add up to the steps; a step's details name the task, the AI model, the
// reply's size and what it produced as chips that open its card; the arrow
// keys move through the tree (WAI-ARIA tree); another browser — even naming her
// author id — gets 404 and the page says so. Screenshots at 1280 and 390 px,
// light and dark, into SHOTS (when set).
// Usage: node test/trajectory-check.js   (SHOTS=<dir> for the screenshots)
const http = require('http');
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');

const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

// the gateway: part А answered 503 the first time, part Б refused (400)
let tries = 0;
const gateway = http.createServer((req, res) => {
  let body = '';
  req.on('data', (c) => (body += c));
  req.on('end', () => {
    const b = JSON.parse(body || '{}');
    const user = (b.messages || []).map((m) => m.content).join('\n');
    const part = user.slice(user.indexOf('Часть '));
    if (part.includes('ДОКУМЕНТ-Б')) { res.writeHead(400, { 'content-type': 'application/json' }); res.end('{"error":"bad request"}'); return; }
    if (part.includes('ДОКУМЕНТ-А') && tries++ === 0) { res.writeHead(503); res.end('busy'); return; }
    const slow = part.includes('ДОКУМЕНТ-В') ? 7000 : 0;
    const terms = [...part.matchAll(/Термин: ([^—\n]+) — ([^\n]+)/g)];
    const text = JSON.stringify({ candidates: terms.map(([line, t, d]) => ({
      id: 'term-' + t.trim().toLowerCase().replace(/[^a-zа-я0-9]+/g, '-'), title: t.trim(), type: 'Concept',
      definition: d.trim(), quote: line.trim(), confidence: 0.9 })) });
    setTimeout(() => {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ content: [{ type: 'text', text }], usage: { input_tokens: 50, output_tokens: 10 } }));
    }, slow);
  });
});

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-trajectory-'));
const A = path.join(dir, 'handbook.md');
const B = path.join(dir, 'policy.md');
fs.writeFileSync(A, 'ДОКУМЕНТ-А. Кредитное руководство.\nТермин: Кредитный комитет — решает о кредитах выше лимита\nТермин: Скоринг — оценка заёмщика\n');
fs.writeFileSync(B, 'ДОКУМЕНТ-Б. Политика.\nТермин: Залог — обеспечение кредита\n');
const C = path.join(dir, 'slow.md');
const C2 = path.join(dir, 'slow-2.md');
fs.writeFileSync(C, 'ДОКУМЕНТ-В. Медленный.\nТермин: Ковенант — условие договора\n');
fs.writeFileSync(C2, 'ДОКУМЕНТ-Г. Второй.\nТермин: Пролонгация — продление срока\n');
const SEED = '[{:ev/id "e1" :ev/ns "demo" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:node-set "loan" {:title "Кредит" :definition "деньги в долг" :status :accepted}]]}]';

async function open(ctx, app, author, hash = '#/chat') {
  const page = await ctx.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 800, deviceScaleFactor: 2 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((author) => {
    if (!localStorage.getItem('loretile-graphs')) {
      localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:demo" :title "Кредиты"}]');
      localStorage.setItem('loretile-graph', '"urn:loretile:graph:demo"');
    }
    localStorage.setItem('loretile-author', `{:id "${author}" :name "${author}"}`);
    localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  }, author);
  await page.goto(app.base + hash, { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await app.loaded(page);
  return page;
}

const text = (page, sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
async function until(f, ms = 30000) { for (let i = 0; i < ms / 200; i++) { const v = await f(); if (v) return v; await sleep(200); } return null; }
const api = (page, body) => page.evaluate((b) => fetch('api/session', { method: 'POST', headers: { 'content-type': 'application/edn' }, body: b })
  .then(async (r) => ({ status: r.status, text: await r.text() })), body);
const key = async (page, k) => { await page.keyboard.press(k); await sleep(120); };
const focused = (page) => page.evaluate(() => document.activeElement && document.activeElement.getAttribute('data-row'));

(async () => {
  await new Promise((ok) => gateway.listen(0, '127.0.0.1', ok));
  const app = await startApp({ llm: `{:url "http://127.0.0.1:${gateway.address().port}/v1/messages" :shape :anthropic :model "test-model"}` });
  const browser = await puppeteer.launch({ executablePath: CHROME, headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    await app.seed('demo', SEED);
    const vera = await browser.createBrowserContext();
    const page = await open(vera, app, 'a-vera');

    // a run on the server: part 1 retried once, part 2 refused
    await (await page.$('.composer input[type=file]')).uploadFile(A, B);
    await until(() => page.$('.run-estimate .run-go'), 10000);
    await live(page, '.run-estimate .run-go');
    await until(() => page.$('.run-card'), 10000);
    const gid = await until(() => page.evaluate(() => cljs.core.get(loretile.chat.run.state, cljs.core.keyword('session'))), 10000);
    const ended = await until(async () => /:state "failed"/.test((await api(page, `{:op "status" :session "${gid}" :author {:id "a-vera"}}`)).text), 60000);
    check(ended, '0. the run failed on part 2 (after part 1 was tried again)');

    // the run card opens the transcript page
    await until(() => page.$('.run-card .run-trajectory'), 5000);
    await page.click('.run-card .run-trajectory');
    await until(() => page.$('.traj-tree'), 10000);
    check(decodeURIComponent(await page.evaluate(() => location.hash)) === '#/sessions/' + gid, '1. the run card opens #/sessions/<session>');
    const rows = await page.$$eval('.traj-tree > .traj-row[aria-level="1"]', (rs) => rs.map((r) => ({ id: r.dataset.row, cls: r.className, text: r.textContent })));
    check(rows.length === 6, `1. every step a row: setup, two parts, merge, links, settle (${rows.length})`);
    const [setup, p1, p2, merge, links, settle] = rows;
    check(/traj-ok/.test(setup.cls), '1. setup done');
    check(/traj-retried/.test(p1.cls) && /↻ 1/.test(p1.text), '1. part 1 marked retried, once: ' + p1.text);
    check(/handbook\.md/.test(p1.text), '1. a part is named by its document');
    check(/503/.test(p1.text), '1. the retry says why (503): ' + p1.text);
    check(/traj-failed/.test(p2.cls) && /policy\.md/.test(p2.text) && /отказал/.test(p2.text) && /400/.test(p2.text), '1. part 2 failed, with its reason: ' + p2.text);
    check([merge, links, settle].every((r) => /traj-skipped/.test(r.cls)), '1. the steps after it skipped');
    check(await page.$('.traj-row[data-row="step-2"] .traj-status-failed[role="img"][aria-label][title]') !== null, '1. a status icon with a tooltip and its name read aloud');

    // totals add up
    const tj = (await api(page, `{:op "trajectory" :session "${gid}" :author {:id "a-vera"}}`)).text;
    const tokens = +(/:totals \{[^}]*:tokens (\d+)/.exec(tj) || [])[1];
    check(tokens === 60, '2. the totals: 50 read + 10 written of the one answered call [' + tokens + ']');
    const dd = await page.$$eval('.traj-totals dd', (ds) => ds.map((d) => d.textContent));
    check(dd.length >= 5 && /60/.test(dd[1]) && dd[2] === '1' && dd[3] === '1' && /60/.test(dd[4]), '2. shown: units 60, 1 AI model call, 1 retry, cost 60: ' + JSON.stringify(dd));
    check(/1/.test(await text(page, '.traj-failed-total dd')), '2. one step failed');

    // a step's details: task, AI model, reply size, its candidates as chips
    const note = await text(page, '.traj-row[data-row="step-1"] .traj-retry-note');
    const said = await page.evaluate(() => loretile.chat.run_why('retried|llm-failed-503'));
    check(/был недоступен/.test(said) && note.includes(said), '3. the retry\'s reason in the words chat/run-why gives it: ' + note);
    const det = await text(page, '.traj-row[data-row="model-1"] > .traj-details');
    check(/extract/.test(det) && /test-model/.test(det) && /\d символ(а|ов)?/.test(det), '3. part 1 (open: it was retried): task, AI model, the reply\'s size: ' + det);
    const chips = await page.$$eval('.traj-row[data-row="step-1"] .traj-chip', (cs) => cs.map((c) => c.tagName + ':' + c.textContent));
    check(chips.some((c) => /Кредитный комитет/.test(c)) && chips.some((c) => /Скоринг/.test(c)), '3. what it produced, as chips: ' + JSON.stringify(chips));
    check(await page.$('.traj-row[data-row="model-1"]') !== null && await page.$('.traj-row[data-row="tool-1"]') !== null, '3. under it: its AI model call and its tool call');

    // the keyboard (WAI-ARIA tree)
    await page.focus('.traj-row[data-row="step-0"]');
    await key(page, 'ArrowDown');
    check(await focused(page) === 'step-1', '4. ↓ the next row');
    await key(page, 'ArrowRight');
    check(await focused(page) === 'model-1', '4. → on an open step: its first child');
    await key(page, 'ArrowDown');
    check(await focused(page) === 'tool-1', '4. ↓ through the children');
    await key(page, 'ArrowLeft');
    check(await focused(page) === 'step-1', '4. ← on a child: its parent');
    await key(page, 'ArrowLeft');
    check(await page.$eval('.traj-row[data-row="step-1"]', (r) => r.getAttribute('aria-expanded')) === 'false' && await page.$('.traj-row[data-row="model-1"]') === null, '4. ← on an open step closes it');
    await key(page, 'ArrowRight');
    check(await page.$eval('.traj-row[data-row="step-1"]', (r) => r.getAttribute('aria-expanded')) === 'true', '4. → opens it again');
    await key(page, 'End');
    check(await focused(page) === 'step-5', '4. End: the last row');
    await key(page, 'Home');
    check(await focused(page) === 'step-0', '4. Home: the first');
    check(await page.$$eval('.traj-row[tabindex="0"]', (rs) => rs.length) === 1, '4. one row in the tab order (roving tabindex)');

    // screenshots
    const shots = process.env.SHOTS;
    if (shots) {
      fs.mkdirSync(shots, { recursive: true });
      for (const [w, h] of [[1280, 900], [390, 844]]) {
        for (const dark of [false, true]) {
          await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: dark ? 'dark' : 'light' }]);
          await page.setViewport({ width: w, height: h, deviceScaleFactor: 2 });
          await sleep(400);
          await page.screenshot({ path: path.join(shots, `trajectory-${w}-${dark ? 'dark' : 'light'}.png`), fullPage: true });
        }
      }
      await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'light' }]);
    }
    await page.setViewport({ width: 390, height: 844, deviceScaleFactor: 2 });
    await sleep(300);
    check(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), '5. at 390 px: no horizontal scroll');
    await page.setViewport({ width: 1280, height: 800, deviceScaleFactor: 2 });

    // a chip opens its card in the sitting
    const chip = await until(() => page.$('.traj-row[data-row="step-1"] button.traj-chip'), 10000);
    check(chip !== null, '6. a candidate still a card: its chip a button');
    if (chip) {
      await chip.click();
      await until(async () => (await page.evaluate(() => location.hash)) === '#/chat', 5000);
      check(await until(() => page.$('[data-candidate] .card'), 5000) !== null, '6. it opens the assistant with the card');
    }

    // the conversation tab: the transcript as it was
    await page.goto(app.base + '#/sessions/' + encodeURIComponent(gid), { waitUntil: 'networkidle0' });
    await until(() => page.$('#traj-tab-conversation'), 5000);
    await page.focus('#traj-tab-trajectory');
    await key(page, 'ArrowRight');
    const tabNow = await page.evaluate(() => ({ id: document.activeElement.id, sel: document.querySelector('#traj-tab-conversation').getAttribute('aria-selected'),
      tabs: [...document.querySelectorAll('[role=tab]')].map((t) => t.tabIndex) }));
    check(tabNow.id === 'traj-tab-conversation' && tabNow.sel === 'true' && tabNow.tabs.join() === '-1,0', '7. the tabs: the arrow moves to the other tab and selects it, one tab in the tab order ' + JSON.stringify(tabNow));
    await key(page, 'ArrowLeft');
    check(await page.evaluate(() => document.activeElement.id === 'traj-tab-trajectory' && document.querySelector('.traj-tree') !== null), '7. …and back');
    await page.click('#traj-tab-conversation');
    check(await until(() => page.$('.run-transcript > li'), 5000) !== null, '7. the Conversation tab: the turns as before');

    // a RUNNING session's page follows it: read again every 5 s until it ends
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.evaluate(() => loretile.chat.new_conversation_BANG_());
    await sleep(300);
    await (await page.$('.composer input[type=file]')).uploadFile(C, C2);
    await until(() => page.$('.run-estimate .run-go'), 10000);
    await live(page, '.run-estimate .run-go');
    const slowGid = await until(() => page.evaluate(() => cljs.core.get(loretile.chat.run.state, cljs.core.keyword('session'))), 10000);
    await page.goto(app.base + '#/sessions/' + encodeURIComponent(slowGid), { waitUntil: 'networkidle0' });
    await until(() => page.$('#traj-tab-trajectory'), 5000);
    await page.click('#traj-tab-trajectory');   // the tab chosen last stays chosen
    await until(() => page.$('.traj-tree'), 10000);
    const runningRow = await until(() => page.$('.traj-row[data-row="step-1"].traj-running, .traj-row[data-row="step-1"].traj-pending'), 8000);
    const rowsNow = () => page.$$eval('.traj-tree > .traj-row', (rs) => rs.map((r) => r.dataset.row + ':' + r.className.replace(/traj-row |traj-level-\d/g, '').trim()).join(' ')).catch((e) => String(e));
    check(runningRow !== null, '9. a running session\'s page: part 1 not done yet [' + slowGid + ' ' + (await rowsNow()) + ']');
    const followed = await until(() => page.$('.traj-row[data-row="step-2"].traj-ok'), 40000);
    check(followed !== null, '9. …and followed without a reload: its parts done as the run goes [' + (await rowsNow()) + ']');
    const reads = [];
    page.on('request', (r) => { if (r.url().includes('api/session') && /trajectory/.test(r.postData() || '')) reads.push(Date.now()); });
    await until(async () => /:state "done"/.test((await api(page, `{:op "status" :session "${slowGid}" :author {:id "a-vera"}}`)).text), 40000);
    await sleep(6000);
    const n0 = reads.length;
    await sleep(6000);
    check(reads.length === n0, '9. …and no longer read once it has ended (' + n0 + ' → ' + reads.length + ')');

    // another browser, naming her author: 404, and the page says so
    const other = await browser.createBrowserContext();
    const p2page = await open(other, app, 'a-vera', '#/sessions/' + encodeURIComponent(gid));
    const r = await api(p2page, `{:op "trajectory" :session "${gid}" :author {:id "a-vera"}}`);
    check(r.status === 404, '8. another browser: 404 [' + r.status + ']');
    check(await until(() => p2page.$('.traj-gone'), 5000) !== null && await p2page.$('.traj-tree') === null, '8. its page says there is no such session of hers');
  } finally {
    await browser.close();
    await app.stop();
    gateway.close();
  }
  console.log(failures ? 'TRAJECTORY CHECK FAILED' : 'TRAJECTORY CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
