// «Ждёт меня» (wiki/Harness-H3.md § H3.2b): a task, a release and a mention wait
// for Boris — the count in the top bar of every page, the rows on #/waiting with
// nothing to decide in them, the overdue one first and said so. A press opens where
// it is decided: the task's card in its conversation, the release's row among its
// graph's, the conversation; reading takes nothing off, deciding and answering do,
// at once; a mention on a node deleted since is answered on the graph's own page. Then the one plain line. At 390 px the bar stays one row, nothing overflows.
// Usage: node test/waiting-check.js (it starts the server: test/lib/app.js)
const crypto = require('crypto');
const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const idOf = (login) => 'u-' + crypto.createHash('sha256').update(login).digest('hex').slice(0, 16);
const ONT = 'urn:test:waiting:lending', D = 'urn:test:waiting:loans', ANNA = 'anna@acme.com', BORIS = 'boris@acme.com';

(async () => {
  const app = await startApp({ config: ':auth {:trust-headers true :new-graph-access :editor} :api {:clients {"crm" "tok-c"}}' });
  const asked = async (path, headers, body) => { const r = await fetch(app.base + path, { method: 'POST', headers, body }); const t = await r.text(); if (!r.ok) throw new Error(`${path} ${r.status} ${t}`); return t; };
  const anna = (op, body) => asked('api/graph/' + op, { 'content-type': 'application/edn', LORETILE_USER: ANNA }, body);
  const made = (gid, ops) => anna('append', `{:graph "${gid}" :after 0 :create true :events [{:ev/id "${crypto.randomUUID()}" :ev/ns "${gid}" :ev/actor "${idOf(ANNA)}" :ev/ts ${Date.now()} :ev/type :change :ops ${ops}}]}`);
  const crm = (body) => asked('api/cards', { 'content-type': 'application/json', authorization: 'Bearer tok-c' }, JSON.stringify(body)).then(JSON.parse);
  await made(ONT, '[[:graph-set {:ontology "ontology" :title "Lending"}] [:node-set "Loan" {:title "Loan"}]]');
  await anna('publish', `{:graph "${ONT}" :version "1.0.0"}`);
  await made(D, `[[:graph-set {:ontology "${ONT}" :title "Кредиты"}] [:node-set "l1" {:kind :Loan :title "Заявка 17"}] [:node-set "l2" {:kind :Loan :title "Заявка 18"}] [:node-set "l3" {:kind :Loan :title "Заявка 19"}]]`);
  await anna('synced', `{:graph "${D}"}`);
  await anna('publish', `{:graph "${D}"}`);
  await asked('api/graph/grant', { 'content-type': 'application/json', LORETILE_USER: 'admin@acme.com', LORETILE_ROLES: 'admin' }, JSON.stringify({ graph: D, principal: 'client:crm', role: 'editor' }));
  const { conversation } = await crm({ op: 'start', id: 'c1', graph: D, target: { kind: 'node', id: 'l1' }, title: 'Заявка 17' });
  await crm({ op: 'post', id: 't1', conversation: conversation.id, card: { title: 'Проверить документы', outcomes: ['ok', 'reject'], roles: ['officer'], deadline: Date.now() - 7200e3, 'decidable-until': Date.now() + 7200e3 } });
  await anna('conversations', `{:graph "${D}" :op "start" :target {:kind "node" :id "l2"} :text "Почему здесь кофейня?" :mentions ["${idOf(BORIS)}"]}`);

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => { console.log('PAGE ERROR', e.message); failures++; });
    await page.setViewport({ width: 390, height: 844 });
    await page.setExtraHTTPHeaders({ LORETILE_USER: BORIS, LORETILE_ROLES: 'officer' });
    await page.evaluateOnNewDocument(() => { localStorage.setItem('loretile-locale', 'ru'); for (const k of ['', 'chat-', 'learn-', 'views-']) localStorage.setItem(`loretile-${k}tour-done`, '1'); });
    await page.goto(`${app.base}#/g/${encodeURIComponent(D)}/`, { waitUntil: 'networkidle0' });
    await app.loaded(page);
    const until = (f, ...args) => page.waitForFunction(f, { timeout: 8000 }, ...args).then(() => true).catch(() => false);
    const counted = (n) => until((n) => (document.querySelector('.waiting-btn .conv-badge') || { textContent: '' }).textContent === n, n);
    const rows = () => page.$$eval('.waiting-page .conv-card', (es) => es.map((e) => e.dataset.kind).join());
    const back = async (n) => { await page.click('.waiting-btn'); await until((n) => document.querySelectorAll('.waiting-page .conv-card').length === n, n); return rows(); };
    const press = (kind) => page.click(`.waiting-page [data-kind=${kind}] button`);

    check(await counted('3'), '390 px: three wait, counted on the map');
    const bar = await page.evaluate(() => ({ h: document.querySelector('header').offsetHeight, tops: new Set([...document.querySelectorAll('header > *')].map((e) => Math.round((e.getBoundingClientRect().top + e.getBoundingClientRect().bottom) / 2 / 8))).size }));
    check(bar.h < 62, '390 px: the bar is one row: ' + JSON.stringify(bar));
    check(await back(3) === 'task,release,conversation', 'the page: the one with a deadline first, then the longest waiting: ' + await rows());
    const said = await page.$$eval('.waiting-page .conv-card', (es) => es.map((e) => e.innerText.replace(/\s+/g, ' ')));
    check(/Задача Проверить документы Кредиты crm .*просрочено: 2 часа назад/.test(said[0]) && /Релиз на одобрение Кредиты · r1 anna@acme.com/.test(said[1]) && /Вас упомянули Заявка 18 Кредиты anna@acme.com/.test(said[2]),
      'each says what it is, its title, the graph, who asks, when it is due: ' + JSON.stringify(said));
    check(await page.$$eval('.waiting-page button', (bs) => bs.length) === 3, 'nothing to press but the rows');
    check(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), '390 px: nothing overflows');

    await press('conversation');
    check(await until(() => /%3Aloans\/c\/l2$|:loans\/c\/l2$/.test(location.hash) && /кофейня/.test((document.querySelector('.conv-thread') || {}).textContent || '')), 'the mention opens its conversation: ' + page.url());
    check(await back(3) === 'task,release,conversation', 'read, not answered: it still waits');

    await press('task');
    const card = '.conv-thread .task-card[data-id=t1]';
    check(await until((s) => { const e = document.querySelector(s); const r = e && e.getBoundingClientRect(); return r && r.top > 60 && r.bottom < innerHeight; }, card), 'the task opens its conversation, its card in sight');
    await live(page, card + ' .task-outcome[data-outcome=ok]');
    check(await counted('2'), 'decided there: two wait, at once');
    check(await until(() => /Проверить документы.*ok/.test((document.querySelector('.conv-task.decided') || {}).textContent || '')), 'and the conversation says so');

    await page.setViewport({ width: 1280, height: 900 });
    await back(2);
    await press('release');
    check(await until(() => { const e = document.querySelector('.version-row'); return location.hash.endsWith('/ontology') && e && e.getBoundingClientRect().bottom < innerHeight && e.getBoundingClientRect().top > 0; }), 'the release opens its row in its graph');
    await live(page, '.version-row .release-approve');
    check(await counted('1'), 'approved there: one waits');

    await back(1);
    await press('conversation');
    await page.waitForSelector('.conv-thread textarea');
    await page.type('.conv-thread textarea', 'Это не кофейня.');
    await page.click('.conv-thread .conv-send');
    check(await counted(''), 'answered: nothing waits, no number');

    await anna('conversations', `{:graph "${D}" :op "start" :target {:kind "node" :id "l3"} :text "Убрать её?" :mentions ["${idOf(BORIS)}"]}`);
    await anna('append', `{:graph "${D}" :after 0 :events [{:ev/id "${crypto.randomUUID()}" :ev/ns "${D}" :ev/actor "${idOf(ANNA)}" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-remove "l3"]]}]}`);
    await back(1);
    await press('conversation');
    check(await until(() => location.hash.endsWith('/conversations/graph') && /l3 \(удалено\): Убрать её\?/.test((document.querySelector('.conv.expanded') || {}).textContent || '')), 'its node deleted: the mention opens on the graph\'s page: ' + page.url());
    await page.type('.conv-thread textarea', 'Уже убрали.');
    await page.click('.conv-thread .conv-send');
    check(await counted(''), 'answered there: nothing waits');
    await back(0);
    check(await until(() => (document.querySelector('.waiting-none') || {}).textContent === 'Вас ничего не ждёт.'), 'the empty page says so in one line');
  } finally {
    await browser.close(); await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'waiting: OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
