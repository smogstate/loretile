// Documents read ON THE SERVER (harness slice 1, wiki/Harness.md § 3;
// loretile.server.sessions, chat/server-read!): two documents attached at once
// are asked about first (parts, units of text, share of today's limit — Read /
// Cancel), then start a run on the server — its progress in the sitting, the page closed
// while it runs and opened again (the sitting reattaches by its session),
// the run's candidates offered as topic cards, each with its passages and
// their documents; one accepted lands in the graph. A second run is stopped.
// The transcript opens folded. `/sessions` lists the person's sessions and
// loads one; another person (another browser, another author) sees none of
// them, finds none, and the server answers them 404; nor does another browser
// naming HER author id (sign-in off: a session is bound to its browser's secret
// cookie). A conversation's assistant has no tool for sessions. A run that ends
// while she is on another graph offers its cards when she comes back to its own.
// The model is a fake GATEWAY here (the run calls it from the server, never
// from the page). Usage: node test/server-read-check.js
const http = require('http');
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');

const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

// the gateway: a part names each «Термин: X — определение» line; slow, so a run is seen running
const seen = [];
const gateway = http.createServer((req, res) => {
  let body = '';
  req.on('data', (c) => (body += c));
  req.on('end', () => {
    const b = JSON.parse(body || '{}');
    const user = (b.messages || []).map((m) => m.content).join('\n');
    seen.push(user);
    let text;
    if (String(b.system).includes('одно и то же')) text = '{"same": false, "why": "разное"}';
    else if (String(b.system).includes('ВИДЫ вещей')) {
      const part = user.slice(user.indexOf('Часть '));
      text = JSON.stringify({ types: [...part.matchAll(/Вид: (\S+)/g)].map(([line, t]) => ({ id: t, label: t, description: 'машина', evidence: line,
        fields: { 'l/100km': { value: 'number' }, 'max speed': { value: 'number' } } })), relations: [] });
    }
    else {
      const part = user.slice(user.indexOf('Часть '));
      const terms = [...part.matchAll(/Термин: ([^—\n]+) — ([^\n]+)/g)];
      text = JSON.stringify({ candidates: terms.map(([line, t, d], i) => ({
        id: 'term-' + t.trim().toLowerCase().replace(/[^a-zа-я0-9]+/g, '-'), title: t.trim(), type: 'Concept',
        definition: d.trim(), quote: line.trim(), confidence: 0.9 })) });
    }
    setTimeout(() => {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ content: [{ type: 'text', text }], usage: { input_tokens: 50, output_tokens: 10 } }));
    }, 1500);
  });
});

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-server-read-'));
const A = path.join(dir, 'handbook.md');
const B = path.join(dir, 'policy.md');
const C = path.join(dir, 'pledge.md');
const D = path.join(dir, 'rates.md');
fs.writeFileSync(C, 'Залоги.\nТермин: Поручительство — обязательство третьего лица\n');
fs.writeFileSync(D, 'Ставки.\nТермин: Ключевая ставка — ставка центрального банка\n');
fs.writeFileSync(A, 'Кредитное руководство.\nТермин: Кредитный комитет — решает о кредитах выше лимита\nТермин: Скоринг — оценка заёмщика\n');
fs.writeFileSync(B, 'Кредитная политика.\nТермин: Кредитный комитет — утверждает лимиты\nТермин: Залог — обеспечение кредита\n');

const E = path.join(dir, 'trucks.md');
const F = path.join(dir, 'buses.md');
fs.writeFileSync(E, 'Машины.\nВид: Truck\n');
fs.writeFileSync(F, 'Машины.\nВид: Bus\n');

const SEED = '[{:ev/id "e1" :ev/ns "demo" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:node-set "loan" {:title "Кредит" :definition "деньги в долг" :status :accepted}]]}]';

async function open(ctx, app, author) {
  const page = await ctx.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 800 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((author) => {
    if (!localStorage.getItem('loretile-graphs')) {
      localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:demo" :title "Кредиты"} {:id "urn:loretile:graph:other" :title "Другой"}]');
      localStorage.setItem('loretile-graph', '"urn:loretile:graph:demo"');
    }
    localStorage.setItem('loretile-author', `{:id "${author}" :name "${author}"}`);
    localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  }, author);
  await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await app.loaded(page);
  return page;
}

const text = (page, sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
async function until(f, ms = 30000) { for (let i = 0; i < ms / 200; i++) { const v = await f(); if (v) return v; await sleep(200); } return null; }

// two or more files: the estimate card first; Read starts the run
async function readOnServer(page, ...files) {
  await (await page.$('.composer input[type=file]')).uploadFile(...files);
  const est = await until(async () => { const t = await text(page, '.run-estimate .run-line'); return t && t; }, 10000);
  await page.click('.run-estimate .run-go');
  return est || '';
}

async function slashSessions(page) {
  const box = '.composer textarea';
  await page.focus(box); await page.type(box, '/sessions '); await sleep(150);
  await page.keyboard.press('Enter');
  await until(() => page.$('.cmd-sub'), 5000);
  await sleep(800);
  return page.$$eval('.cmd-sub .cmd-list li', (ls) => ls.map((l) => l.textContent));
}

(async () => {
  await new Promise((ok) => gateway.listen(0, '127.0.0.1', ok));
  const app = await startApp({ llm: `{:url "http://127.0.0.1:${gateway.address().port}/v1/messages" :shape :anthropic :model "test"}` });
  const browser = await puppeteer.launch({ executablePath: CHROME, headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    await app.seed('demo', SEED);
    await app.seed('other', SEED);
    await app.seed('cars', '[{:ev/id "e1" :ev/ns "cars" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Машины" :ontology "ontology"}] [:node-set "Car" {:title "Машина"}]]}]');
    const vera = await browser.createBrowserContext();
    let page = await open(vera, app, 'a-vera');

    // 1. two documents at once → what it costs, then a run on the server
    await (await page.$('.composer input[type=file]')).uploadFile(A, B);
    const est = await until(async () => { const t = await text(page, '.run-estimate .run-line'); return t && t; }, 10000);
    check(/частей 2, около [\d\s]+ единиц текста/.test(est || ''), '1. asked first: parts and units of text [' + est + ']');
    check(await page.$('.run-estimate .run-go') !== null && await page.$('.run-estimate .run-cancel') !== null, '1. Read and Cancel');
    check(seen.length === 0 && await page.$('.run-card .run-stop') === null, '1. nothing read before Read');
    await page.click('.run-estimate .run-go');
    const card = await until(() => page.$('.run-card .run-stop'));
    check(card !== null, '1. two documents start a run on the server: its card in the sitting');
    check(/из 2/.test(await until(async () => { const t = await text(page, '.run-card .run-line'); return /из 2/.test(t) && t; }, 10000) || ''),
      '1. its progress: parts read of 2 [' + await text(page, '.run-card .run-line') + ']');
    check(await page.$('.run-card .run-stop') !== null, '1. a Stop while it runs');
    check(await until(() => seen.length > 0, 10000) && seen.every((u) => u.includes('Часть') || u.includes('A «')), '1. the model is called by the server (its gateway), for the parts: ' + seen.length + ' calls');
    check(await page.$eval('.run-card', (e) => !e.hasAttribute('aria-live')).catch(() => false) && await page.$('.run-card .run-line[aria-live="polite"]') !== null,
      '1. only its line is announced');

    // 2. the page closed while it runs; opened again, the sitting reattaches
    await page.close();
    await sleep(500);
    page = await open(vera, app, 'a-vera');
    check(await until(() => page.$('.run-card'), 5000) !== null, '2. a reload: the run card is back (reattached by its session)');
    const cards = await until(async () => { const n = await page.$$('.card-passages'); return n.length >= 3 && n; }, 30000);
    check(cards && cards.length === 3, `2. done: its candidates as topic cards (${cards ? cards.length : 0})`);
    const cited = await page.$$eval('.card-passages', (ps) => ps.map((p) => p.textContent).join(' | '));
    check(/handbook\.md/.test(cited) && /policy\.md/.test(cited), '2. each card cites its passages and their documents');
    check(/Кредитный комитет/.test(await page.content()), '2. the committee is one card');
    const committee = (await page.$$eval('.card', (cs) => cs.map((c) => c.textContent))).find((t) => /Кредитный комитет/.test(t)) || '';
    check(/handbook\.md/.test(committee) && /policy\.md/.test(committee), '2. the committee rests on both documents (merged across them)');
    check(!/"term-zalog"|term-залог/.test(await app.events('demo')), '2. nothing in the graph before a card is accepted');
    const gid0 = await page.evaluate(() => cljs.core.get(loretile.chat.run.state, cljs.core.keyword('session')));
    const st0 = await page.evaluate((g) => fetch('api/session', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:op "status" :session "${g}" :author {:id "a-vera"}}` }).then((r) => r.text()), gid0);
    check(await until(async () => /:offered true/.test(await page.evaluate((g) => fetch("api/session", { method: "POST", headers: { "content-type": "application/edn" }, body: `{:op "status" :session "${g}" :author {:id "a-vera"}}` }).then((r) => r.text()), gid0)), 5000), "2. offered once: the server marks it shown (another tab shows them no more)");
    await page.evaluate(() => [...document.querySelectorAll('.card')].find((c) => /Залог/.test(c.textContent)).querySelector('button.primary').click());
    check(await until(async () => /term-залог/.test(await app.events('demo')), 8000), '2. accepted: in the graph');

    // 3. the transcript, folded
    await page.click('.run-card .run-transcript-btn');
    const turns = await until(async () => { const n = await page.$$('.run-transcript > li'); return n.length && n; }, 5000);
    check(turns && turns.length === 5, `3. the transcript: a turn per part, the merge, the links, the settling (${turns ? turns.length : 0})`);
    check(await page.$eval('.run-transcript details', (d) => !d.open).catch(() => false), '3. folded by default');

    // 4. a second run, stopped
    await page.click('.run-card .run-dismiss');
    await readOnServer(page, A, B);
    await until(() => page.$('.run-card .run-stop'), 10000);
    await page.click('.run-card .run-stop');
    const stopped = await until(async () => /остановлено/.test(await text(page, '.run-card .run-line')), 10000);
    check(stopped, '4. Stop: the run stops [' + await text(page, '.run-card .run-line') + ']');
    check(await until(() => page.$('.run-card .run-resume'), 5000) !== null, '4. stopped before its end: Resume offered');

    // 5. /sessions: the person's sessions, newest first; choosing one loads it
    const rows = await slashSessions(page);
    check(rows.filter((r) => /handbook\.md, policy\.md/.test(r)).length === 2, `5. /sessions lists both of hers (${rows.length} rows)`);
    check(/остановлено/.test(rows[0]) && /готово/.test(rows[1]), '5. newest first, each with its state');
    await page.evaluate(() => [...document.querySelectorAll('.cmd-sub .cmd-list li')][1].click());
    check(await until(async () => /готово/.test(await text(page, '.run-card .run-line')), 5000), '5. choosing one loads it: its run card');

    // 6. another person: none of hers
    const other = await browser.createBrowserContext();
    const anna = await open(other, app, 'a-anna');
    const theirs = await slashSessions(anna);
    check(!theirs.some((r) => /handbook/.test(r)), '6. another person\'s /sessions shows none of hers');
    const found = await anna.evaluate(() => loretile.chat.refresh_sessions_BANG_('комитет').then((ss) => cljs.core.count(ss)));
    check(found === 0, '6. nor does a search find one');
    // the assistant's own tool, as the model calls it: hers for her, nothing for another
    const tool = (p) => p.evaluate(() => cljs.core.get(cljs.core.get(cljs.core.deref(loretile.tools.registry), 'search-sessions'), cljs.core.keyword('handler')).call(null, null, cljs.core.PersistentArrayMap.fromArray([cljs.core.keyword('query'), 'комитет'], true)));
    check(/handbook\.md/.test(await tool(page)), '6. the assistant\'s search-sessions finds hers for her');
    check(/no session of yours/.test(await tool(anna)), '6. …and none of hers for another person');
    const gid = await page.evaluate(() => cljs.core.get(loretile.chat.run.state, cljs.core.keyword('session')));
    const st = await anna.evaluate((gid) => fetch('api/session', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:op "candidates" :session "${gid}" :author {:id "a-anna"}}` }).then((r) => r.status), gid);
    check(st === 404, '6. the server answers another person 404');
    check(!(await (await fetch(app.base + 'api/graphs')).text()).includes('urn:loretile:session:'), '6. no session graph in the Graphs list');
    check(!(await (await fetch(app.base + 'api/graphs')).text()).includes('urn:loretile:model:session'), '6. nor the session ontology');

    // 7. sign-in off: another browser naming HER author id sees none of it (the browser's secret)
    const third = await browser.createBrowserContext();
    const imp = await open(third, app, 'a-vera');
    check((await imp.evaluate(() => loretile.chat.refresh_sessions_BANG_().then((ss) => cljs.core.count(ss)))) === 0, '7. another browser, her author id: no session of hers listed');
    const st7 = await imp.evaluate((gid) => fetch('api/session', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:op "candidates" :session "${gid}" :author {:id "a-vera"}}` }).then((r) => r.status), gid);
    check(st7 === 404, '7. …and the server answers it 404');

    // 8. a conversation's assistant has no sessions tool: its answer is read by everyone in it
    check(await page.evaluate(() => !cljs.core.contains_QMARK_(loretile.chat.conv_reads, 'search-sessions') && !cljs.core.contains_QMARK_(loretile.chat.conv_reads, 'load-session')),
      '8. no search-sessions / load-session in a conversation');

    // 9. a run that ends while she is on another graph: its cards once she is back on its home graph
    await page.evaluate(() => { const b = document.querySelector('.run-card .run-dismiss'); if (b) b.click(); });
    await readOnServer(page, C, D);
    const gid9 = await until(() => page.evaluate(() => cljs.core.get(loretile.chat.run.state, cljs.core.keyword('session'))), 5000);
    await page.evaluate(() => loretile.store.switch_graph_BANG_('urn:loretile:graph:other'));
    const away = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    const doneAway = await until(async () => /:state "done"/.test(await page.evaluate((g) => fetch('api/session', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:op "status" :session "${g}" :author {:id "a-vera"}}` }).then((r) => r.text()), gid9)), 30000);
    await sleep(2000);
    const before9 = await page.$$eval('.card', (cs) => cs.filter((c) => /Поручительство/.test(c.textContent)).length);
    check(doneAway && before9 === 0, '9. ended while elsewhere (' + away + '): no cards offered there');
    await page.evaluate(() => loretile.store.switch_graph_BANG_('urn:loretile:graph:demo'));
    const back = await until(async () => (await page.$$eval('.card', (cs) => cs.filter((c) => /Поручительство|Ключевая ставка/.test(c.textContent)).length)) === 2, 10000);
    check(back, '9. back on its home graph: its two cards');

    // 10. an ontology graph: a proposed type whose fields' names no EDN keyword can hold (2026-12-26: every card was lost, unsaid)
    const cars = await (await browser.createBrowserContext()).newPage();
    await cars.goto(app.base, { waitUntil: 'networkidle0' });
    await cars.evaluate(() => { localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:cars" :title "Машины"}]'); localStorage.setItem('loretile-graph', '"urn:loretile:graph:cars"');
      localStorage.setItem('loretile-author', '{:id "a-vera" :name "a-vera"}'); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
    await cars.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await cars.reload({ waitUntil: 'networkidle0' }); await app.loaded(cars);
    await readOnServer(cars, E, F);
    const types = await until(async () => { const n = await cars.$$eval('.card-type', (cs) => cs.map((c) => c.textContent)); return n.length === 2 && n; }, 30000);
    check(types && types.every((t) => /l\/100km/.test(t) && /max speed/.test(t)), '10. an ontology: both types offered, their fields by their whole names ' + JSON.stringify(types));
    await cars.evaluate(() => document.querySelectorAll('.card-type .type-accept').forEach((b) => b.click()));
    check(await until(async () => { const e = await app.events('cars'); return /"Truck"/.test(e) && /"Bus"/.test(e) && (e.match(/"l\/100km"/g) || []).length >= 2; }, 10000), '10. accepted: in the graph, their fields\' names whole');
  } finally {
    await browser.close();
    gateway.close();
    await app.stop();
    fs.rmSync(dir, { recursive: true, force: true });
  }
  console.log(failures === 0 ? 'SERVER READ CHECK OK' : 'SERVER READ CHECK FAILED: ' + failures);
  process.exit(failures === 0 ? 0 : 1);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(2); });
