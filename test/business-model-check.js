// «Бизнес», the ready model of how a business works (2026-12-11,
// kg/demo/build_business_model.py): an example like the others — listed in the
// Graphs view, among the ready models of the «new graph» form and of the file
// card, a target of «Сменить онтологию…»; its original read-only, «Дублировать…»
// makes a model of one's own. A data graph on it takes a business document's
// content IN ITS TYPES: processes, steps, roles, systems and business objects
// come back as nodes, with links of its relations. The model is faked in the page.
// Usage: node test/business-model-check.js (it starts the server: test/lib/app.js)
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp, appendEdn } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const BIZ = 'urn:loretile:demo:business-model';
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'business-'));
const DOC = path.join(dir, 'заказы.md');
fs.writeFileSync(DOC, '# Обработка заказа\n\nМенеджер по продажам принимает заказ клиента и вносит Заказ в CRM. '
  + 'Обработка заказа начинается с приёма заказа.\n');

const NODES = { concepts: [
  { id: 'o2c', title: 'Обработка заказа', type: 'Process', definition: 'Процесс от заказа клиента до оплаты; начинается с шага Приём заказа.' },
  { id: 'take-order', title: 'Приём заказа', type: 'Step', definition: 'Менеджер по продажам вносит Заказ в CRM.' },
  { id: 'sales-manager', title: 'Менеджер по продажам', type: 'Role', definition: 'Выполняет Приём заказа.' },
  { id: 'crm', title: 'CRM', type: 'System', definition: 'Где ведётся Заказ.' },
  { id: 'order', title: 'Заказ', type: 'BusinessObject', definition: 'Заказ клиента; хранится в CRM.' }] };
const EDGES = { edges: [
  { from: 'o2c', to: 'take-order', type: 'consists-of', why: 'начинается с приёма заказа' },
  { from: 'sales-manager', to: 'take-order', type: 'performs', why: 'менеджер принимает заказ' },
  { from: 'take-order', to: 'crm', type: 'uses', why: 'вносит в CRM' },
  { from: 'take-order', to: 'order', type: 'changes', why: 'вносит Заказ' },
  { from: 'order', to: 'crm', type: 'lives-in', why: 'хранится в CRM' }] };

(async () => {
  const app = await startApp({ demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu'], env: { ...process.env, LANG: process.env.LANG || 'C.UTF-8' } });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('dialog', (d) => d.accept());
  await page.setViewport({ width: 1280, height: 900 });
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.__calls = []; window.__script = [];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        const body = JSON.parse(opts.body);
        window.__calls.push({ system: body.system, user: [...body.messages].reverse().find((m) => m.role === 'user' && typeof m.content === 'string').content });
        const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
        const text = typeof reply === 'string' ? reply : JSON.stringify(reply);
        return Promise.resolve(new Response(JSON.stringify({ content: [{ type: 'text', text }] }), { status: 200 }));
      }
      return orig(url, opts);
    };
  });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);
  const current = () => page.evaluate(() => cljs.core.deref(loretile.store.current));
  const reg = () => page.evaluate(() => localStorage.getItem('loretile-graphs') || '');
  const logOf = (id) => page.evaluate((id) => loretileLog(id) || '', id);
  const script = (s) => page.evaluate((s) => { window.__script = s; window.__calls = []; }, s);

  // --- listed: an example row, a ready model of the «new graph» form and of the file card ---
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
  const row = await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')]
    .map((r) => ({ t: r.querySelector('.entity-title').textContent, ex: !!r.querySelector('.example-tag'), meta: r.querySelector('.entity-meta').textContent }))
    .find((r) => r.t === 'Бизнес'));
  check(!!row && row.ex && /процессы и шаги, роли и команды, системы, бизнес-объекты/.test(row.meta), 'the Graphs view lists «Бизнес», tagged as an example: ' + JSON.stringify(row));
  check(await page.$(`.new-graph-form input.new-graph-kind[value="${BIZ}"]`) !== null
    && /По готовой онтологии: Бизнес/.test(await page.$eval(`.new-graph-form input.new-graph-kind[value="${BIZ}"]`, (e) => e.closest('label').textContent).catch(() => '')),
    'the «new graph» form offers it among the ready models');
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
  await (await page.$('.composer input[type=file]')).uploadFile(DOC); await sleep(1200);
  check(/По готовой онтологии: Бизнес/.test(await page.$eval(`.card-triage .triage-choice[value="${BIZ}"]`, (e) => e.closest('label').textContent).catch(() => '')),
    'a file dropped with no graph open: «On a ready ontology: Бизнес»');
  await page.evaluate(() => [...document.querySelectorAll('.card-triage button')].pop().click()); await sleep(200);

  // --- the original: read-only, its types there; refused over the API too ---------------
  check(await G.openDemo(page, BASE, /^Бизнес$/), 'it opens from its row');
  check(await current() === BIZ && await page.$('.app.read-only') !== null && await page.$('.rail .nav-add') === null,
    'its original opens read-only: no add on the rail');
  const ml = await logOf(BIZ);
  check(['Process', 'Step', 'Role', 'Team', 'System', 'BusinessObject', 'Document', 'Rule', 'Measure', 'HowTo', 'Decision', 'Problem'].every((t) => ml.includes(`:node-set "${t}"`))
    && /:edge-set "Step" :follows "Step" \{[^}]*:ordering\? true/.test(ml), 'its types, and steps ordered by «идёт после»');
  const refused = await (await appendEdn(BASE, BIZ, '{:after 0 :events [{:ev/id "x1" :ev/ns "t" :ev/actor "t" :ev/ts 9 :ev/type :change :ops [[:node-set "Hack" {:title "x"}]]}]}')).text();
  check(/demo-read-only/.test(refused), 'a write to the original is refused');

  // --- «Дублировать…»: a model of one's own ------------------------------------------
  check(await G.makeCopy(page, 'Наш бизнес'), 'Duplicate makes a graph and opens it');
  const dup = await current();
  check(dup !== BIZ && new RegExp(`:id "${dup}"[^}]*:ontology "ontology"|:ontology "ontology"[^}]*:id "${dup}"`).test(await reg())
    && /:node-set "BusinessObject"/.test(await logOf(dup)) && await page.$('.app.read-only') === null,
    'the duplicate is an ordinary model: its types, editable');

  // --- «Сменить онтологию…» offers it ----------------------------------------------------
  await G.newGraph(page, BASE, 'Курс продаж', 'learning');
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')]
    .find((r) => r.querySelector('.entity-title').textContent === 'Курс продаж').querySelector('.rebind-graph').click());
  await page.waitForSelector('.rebind-target', { timeout: 10000 }).catch(() => {});
  for (let i = 0; i < 40 && !(await page.$(`.rebind-target option[value="${BIZ}"]`)); i++) await sleep(150);
  check(await page.$(`.rebind-target option[value="${BIZ}"]`) !== null, '«Change the ontology…» offers it as a target');

  // --- a data graph on it: a business document read IN ITS TYPES -----------------------
  await G.newGraph(page, BASE, 'Продажи', BIZ);
  const gid = await current();
  check(new RegExp(`:title "Продажи"(?:, :server\\? true)?, :ontology "${BIZ}"`).test(await reg()), 'a data graph «Продажи» on the Business model');
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
  await script([NODES, EDGES]);
  await (await page.$('.composer input[type=file]')).uploadFile(DOC); await sleep(1200);
  const cs = await page.$$eval('.card-triage .triage-choice', (es) => es.map((e) => e.value + (e.checked ? '*' : '')));
  check(cs.join(',') === 'model,content*', 'its file card: «Add its content to this graph» chosen; no «types» — the shared model is not changed from here: ' + cs.join(','));
  await G.passTriage(page, 'content'); await sleep(2500);
  const first = (await page.evaluate(() => window.__calls))[0] || {};
  check(/BusinessObject/.test(first.system || '') && /Process/.test(first.system || ''), 'the model is told the Business model\'s types');
  for (let i = 0; i < 3; i++) {
    await page.evaluate(() => { [...document.querySelectorAll('.accept-all-topics, .accept-all-links')].forEach((b) => b.click()); });
    await sleep(800);
  }
  const dl = await logOf(gid);
  const kind = (id) => ((dl.match(new RegExp(`:node-set "${id}" \\{[^}]*\\}`, 'g')) || []).find((x) => /:status :accepted/.test(x)) || '').match(/:kind :(\w+)/);
  const kinds = ['o2c', 'take-order', 'sales-manager', 'crm', 'order'].map((id) => (kind(id) || [])[1]);
  check(kinds.join(',') === 'Process,Step,Role,System,BusinessObject', 'processes, steps, roles, systems and business objects come back as accepted nodes: ' + kinds.join(','));
  const links = EDGES.edges.filter((e) => new RegExp(`:edge-set "${e.from}" :${e.type} "${e.to}"`).test(dl));
  check(links.length >= 4, `with links of its relations: ${links.map((e) => e.type).join(', ')}`);

  await browser.close();
  await app.stop();
  fs.rmSync(dir, { recursive: true, force: true });
  console.log(failures ? 'BUSINESS MODEL CHECK FAILED' : 'BUSINESS MODEL CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
