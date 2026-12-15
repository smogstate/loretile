// Open expert questions (2026-12-15), as a person and the assistant meet them:
// the Views drop-down says «Open questions (2)» beside «Not reviewed» (counted
// by the server, POST /api/graph/review); the entry opens a view of the nodes
// whose questions wait (the scene step `questions`, savable); answering one in
// the node's popup lowers the count, the last one takes the entry away; the
// assistant answers «show the open questions» through the read tool
// `list-questions` (the server's, as MCP agents read it). The model is faked.
// Usage: node test/questions-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp, appendEdn } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:questions:services', DATA = 'urn:test:questions:fleet';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', d: 'Дельта' };

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service' }], edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] })).stored,
  'an ontology: Service calls Service');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: ['a', 'b', 'c', 'd'].map((id) => ({ id, type: 'Service', title: T[id] })),
    edges: [{ from: 'a', relation: 'calls', to: 'b' }, { from: 'b', relation: 'calls', to: 'c' }] })).stored, 'a data graph of four services');
  const q = (id, node, text) => `[:node-set "${id}" {:is :question :concept-id "${node}" :question "${text}"}]`;
  const w = await (await appendEdn(app.base, DATA, `{:after 0 :events [{:ev/id "qs-1" :ev/ns "${DATA}" :ev/actor "a-test" :ev/ts ${Date.now()} :ev/type :change :ops [
    ${q('q-a', 'a', 'Кто владелец Альфы?')} ${q('q-c', 'c', 'Где хранятся данные Гаммы?')}]}]}`)).text();
  check(!/:error/.test(w), 'two questions to the expert raised: ' + w.slice(0, 120));
  const counts = () => app.op('review', { graph: DATA }).then((r) => r.json());
  check((await counts()).questions === 2, 'the server counts two open questions');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    page.on('dialog', (d) => d.accept());
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument(fakeModel);
    await page.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__calls = []; window.__script = [];
      window.fetch = (url, opts) => {
        if (String(url).endsWith('api/llm')) {
          const body = JSON.parse(opts.body);
          window.__calls.push({ system: window.__llm.system(body), flat: window.__llm.flat(body), tools: window.__llm.tools(body) });
          const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
          return window.__llm.respond(body, reply);
        }
        return orig(url, opts);
      };
    });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 4, { timeout: 30000 });
    await sleep(1500);

    const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => null);
    const until = (f, ms = 10000) => page.waitForFunction(f, { timeout: ms }).then(() => true).catch(() => false);
    const openDd = async () => { if (!(await page.$('.views-dd[open]'))) await page.click('.views-btn'); await sleep(600); };

    // (1) the entry, beside «Not reviewed»
    await openDd();
    check(/Открытые вопросы \(2\)/.test(await text('.view-questions') || '') && await page.$('.view-unreviewed') !== null,
      `the Views drop-down: «${await text('.view-questions')}» beside «${await text('.view-unreviewed')}»`);

    // (2) a view of the nodes with an open question: a view step, savable
    await page.click('.view-questions');
    check(await until(() => { const s = window.loretileScene(); return s && s.ids && s.ids.length === 2 && document.querySelectorAll('svg.graph .node:not(.node-ghost)').length === 2; }, 15000),
      'a view of the two nodes whose questions wait');
    const s = await page.evaluate(() => window.loretileScene());
    check(s.recipe.length === 1 && s.recipe[0].step === 'questions' && s.ids.includes('a') && s.ids.includes('c'), `its recipe: ${JSON.stringify(s.recipe)} → ${s.ids}`);
    check(/открытые вопросы/.test(await text('.vb-words') || ''), `the bar: «${await text('.vb-words')}»`);
    await page.click('.vb-save'); await page.waitForSelector('.view-save input[name=title]');
    await page.$eval('.view-save input[name=title]', (i) => { i.value = 'Спросить'; });
    await page.click('.view-save button[type=submit]');
    check(await until(() => (window.loretileScene() || {}).saved && window.loretileScene().saved.title === 'Спросить'), 'saved like any view');

    // (3) answering one in the node's popup lowers the count
    await page.evaluate(() => { location.hash = '#/c/c'; });
    await page.waitForSelector('.expert-questions .answer-form textarea', { timeout: 10000 });
    await page.type('.expert-questions .answer-form textarea', 'В хранилище S3');
    await page.click('.expert-questions .answer-save');
    let c = null;
    for (let i = 0; i < 50; i++) { c = await counts(); if (c.questions === 1) break; await sleep(200); }
    check(c.questions === 1, `answered: one open question left on the server (${JSON.stringify(c)})`);
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(600);
    await openDd();
    check(await until(() => /Открытые вопросы \(1\)/.test((document.querySelector('.view-questions') || {}).textContent), 15000),
      `the entry counts what is left: «${await text('.view-questions')}»`);

    // (4) the assistant: «покажи открытые вопросы» → list-questions, read on the server
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(500);
    await page.evaluate((sc) => { window.__script = sc; window.__calls = []; },
      [{ tools: [{ name: 'list-questions', args: {} }] }, { concepts: [], note: 'Открыт один вопрос: кто владелец Альфы.' }]);
    await page.type('.composer textarea', 'покажи открытые вопросы');
    await page.click('.composer button.primary');
    await until(() => window.__calls.length >= 2, 15000); await sleep(1200);
    const cs = await page.evaluate(() => window.__calls);
    check(cs.length === 2 && cs[0].tools.includes('list-questions') && /list-questions/.test(cs[0].system), 'the assistant is offered list-questions, and its prompt names it');
    check(cs.length === 2 && /q-a — Кто владелец Альфы\? · node «Альфа» \(a\)/.test(cs[1].flat) && !/Гаммы/.test(cs[1].flat),
      'the tool answers the open questions with their node\'s title and id: ' + (cs[1] || {}).flat);
    check(/Открыт один вопрос/.test(await page.$$eval('.msg.msg-llm', (m) => m.map((x) => x.textContent).join(' '))), 'and the assistant says so');

    // (5) the last one answered: the entry is gone
    await page.evaluate(() => { location.hash = '#/c/a'; });
    await page.waitForSelector('.expert-questions .answer-form textarea', { timeout: 10000 });
    await page.type('.expert-questions .answer-form textarea', 'Команда платежей');
    await page.click('.expert-questions .answer-save');
    for (let i = 0; i < 50; i++) { c = await counts(); if (c.questions === 0) break; await sleep(200); }
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(600);
    await openDd();
    check(c.questions === 0 && await until(() => !document.querySelector('.view-questions'), 15000), 'none open: the entry is gone');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASSED');
  process.exit(failures ? 1 : 0);
})();
