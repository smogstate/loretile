// The ontology interview (wiki/Profiles.md §Competency questions): the
// assistant asks, the author answers, competency questions arrive as cards,
// and the accepted ones become the graph's ontology — every relation born
// justified by a question; the fold then checks the questions over the
// graph. The model is a scripted mock. Begun with no graph open, the first answer
// makes the interview's own graph — whatever graph was opened meanwhile —, called
// «New graph» until the ontology names it: never by the person's words, which
// everyone who sees the list would read.
// Usage: node test/interview-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp, live, liveEval } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ shape: 'anthropic' });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('dialog', (d) => d.accept(d.type() === 'prompt' ? 'Как работает магазин' : undefined));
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
  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
  const msgs = () => page.$$eval('.chat .msgs .msg', (els) => els.map((e) => e.textContent));
  const say = async (script, q) => {
    await page.evaluate((s) => { window.__script = s; window.__calls = []; }, script);
    await page.type('.chat .composer textarea', q);
    await page.keyboard.press('Enter');
    await sleep(1200);
  };

  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); { const g = 'urn:loretile:graph:t' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); } localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(400);

  // THE INTERVIEW DOOR (2026-11-20): nothing open, no document — the assistant's
  // opening offers to build the graph by talking
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(500);
  check(await page.$('.chat-lead .interview-door') !== null, 'nothing open: the assistant offers to build the graph by talking');
  await page.screenshot({ path: 'test/shot-interview-door.png' });
  await page.setViewport({ width: 390, height: 800 }); await sleep(300);
  await page.screenshot({ path: 'test/shot-interview-door-phone.png' });
  await page.setViewport({ width: 1280, height: 900 }); await sleep(300);
  await page.click('.chat-lead .interview-door'); await sleep(600);
  check(/#\/chat/.test(await page.evaluate(() => location.hash)), 'the interview opens in the chat');
  check(/режим онтологии/.test(await text('.chat-head')), 'the composer wears the ontology badge');
  check(/Для чего он/.test((await msgs()).join(' ')), 'the assistant opens with the first question');

  // the model asks one question first (participatory prompting), then proposes
  await say([{ ask: 'Какие 2–3 ситуации должен покрывать граф?' }], 'Для агента-программиста, чтобы он знал, как работает магазин');
  const m1 = await msgs();
  check(/Какие 2–3 ситуации/.test(m1[m1.length - 1]), 'the assistant asks the next question');
  check(await page.$('.card-cq') === null, 'no cards yet');
  const call = await page.evaluate(() => window.__calls[0]);
  check(/вопросы компетенции/.test(call.system) && /Для агента/.test(call.user), 'the model gets the method and the transcript');

  await say([{
    title: 'Как работает магазин',
    story: 'Агент-программист читает граф, чтобы понять процессы магазина, их исполнителей и правила.',
    node_types: [{ id: 'process', label: 'процесс' }, { id: 'role', label: 'роль' }, { id: 'rule', label: 'правило' }],
    cqs: [
      { question: 'Кто выполняет процесс X?', relation: { id: 'performs', label: 'выполняет', inverse: 'выполняется', from: 'role', to: 'process' }, asks_from: 'process' },
      { question: 'Какие правила регулируют процесс X?', relation: { id: 'governed-by', label: 'регулируется', inverse: 'регулирует', from: 'process', to: 'rule' }, asks_from: 'process' },
      { question: 'Что запускается после процесса X?', relation: { id: 'triggers', label: 'запускает', inverse: 'запускается после', from: 'process', to: 'process' }, asks_from: 'process' },
      { question: 'Сколько стоит процесс X?', relation: { id: 'costs', label: 'стоит', inverse: 'цена', from: 'process', to: 'rule' }, asks_from: 'process' },
    ],
    ordering: 'triggers',
    note: 'Четыре вопроса на старт.',
  }], 'Онбординг, поддержка, инциденты');
  check((await page.$$('.card-cq')).length === 4, 'four competency-question cards');
  check(await page.$('.card-profile-next') !== null, 'the ontology step is pinned');
  check(/выполняет \/ выполняется · роль → процесс · спрашивают о: процесс/.test(await text('.card-cq')),
    `a card shows its relation, its types and what it asks about (${await text('.card-cq')})`);
  check(await page.$('.compose-profile') === null, 'nothing to write before a question is accepted');

  // accept three, discard the fourth: the ontology is built from the accepted ones
  for (let i = 0; i < 3; i++) { await live(page, '.card-cq .cq-accept'); await sleep(200); }
  check(await page.$('.compose-profile') === null && /Осталось решить вопросов: 1/.test(await text('.card-profile-next')),
    'while a question waits there is nothing to write — composing dropped undecided questions in silence');
  await liveEval(page, () => [...document.querySelectorAll('.card-cq .row button')].find((b) => /Отклонить/.test(b.textContent)).click());
  await sleep(200);
  check(await page.$('.card-cq') === null, 'all four decided');
  check(/Принято вопросов: 3/.test(await text('.card-profile-next')), 'the step counts the accepted ones');
  // what the author said is then read as the graph's content: the next model call
  await page.evaluate(() => { window.__calls = []; window.__script = [{ concepts: [
    { id: 'priemka', title: 'Приёмка товара', type: 'process', definition: 'Кладовщик принимает товар от поставщика.' }] }]; });
  await live(page, '.compose-profile'); await sleep(1500);
  const reg = await page.evaluate(() => localStorage.getItem('loretile-graphs'));
  const oid = (reg.match(/:id "([^"]+)", :title "Онтология: Как работает магазин"(?:, :server\? true)?, :ontology "ontology"/) || [])[1];
  check(!!oid, 'the questions became an ontology graph «Онтология: Как работает магазин»');
  const olog = await page.evaluate((id) => loretileLog(id), oid || '');
  check((olog.match(/:is :cq\b/g) || []).length === 3, 'with one competency question per accepted card, raised there');
  check(!/:costs/.test(olog), 'the discarded question left no relation behind');
  check(/:inverse\? true/.test(olog), 'a question asked from the receiving end is checked from there');
  const hlog = await page.evaluate(() => loretileLog());
  check(hlog.includes(':ontology "' + oid + '"'), 'the graph the interview ran in is bound to it');
  check(/Онтология «Онтология: Как работает магазин» создана: типов узлов — 3, связей — 3/.test((await msgs()).join(' ')), 'the sitting reports what it made');
  check(!/режим онтологии/.test(await text('.chat-head')), 'and returns to the author mode');
  const read = await page.evaluate(() => window.__calls[0] || { user: '' });
  check(/Ответы в разговоре/.test(read.user) && /Для агента-программиста/.test(read.user), 'the answers are read as the graph\'s content');
  check(/Приёмка товара/.test(await text('.chat')), 'and come back as node cards');

  // the ontology page shows what the interview produced; nothing is answered yet
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(300);
  const onto = await text('.ontology-page');
  check(/процесс/.test(onto) && /выполняет/.test(onto) && /запускает/.test(onto), 'the graph\'s ontology page lists the vocabulary');
  check((await page.$$('.cq-row')).length === 3, 'and the three questions, inherited from the ontology');
  check(!/ни один вопрос не требует/.test(onto), 'every relation is justified by a question');

  await page.screenshot({ path: 'test/shot-interview.png' });

  // NO GRAPH OPEN (a first visit): the answer to the door's question is used — it makes the graph
  await page.evaluate(() => { const l = localStorage.getItem('loretile-locale'); localStorage.clear(); sessionStorage.clear(); localStorage.setItem('loretile-locale', l);
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await sleep(500);
  const open = () => page.evaluate(() => cljs.core.deref(loretile.store.current));
  check(await open() === null, 'a first visit: no graph is open');
  // words typed before any door: said what can be done, and the words stay in sight
  await say([{ ask: '…' }], 'У нас склад и курьеры');
  check(/У нас склад и курьеры/.test((await msgs()).join(' ')) && /Граф не открыт/.test((await msgs()).join(' ')), 'words typed with no graph open stay in the conversation');
  await page.click('.chat-head .pt-new'); await sleep(300);
  await page.click('.chat-lead .interview-door'); await sleep(400);
  await say([{ ask: 'Какие вопросы ему зададут?' }], 'Для новых кладовщиков: кто принимает товар и куда его ставят');
  const m = await msgs(), g1 = await open();
  check(m.some((x) => /Для новых кладовщиков/.test(x)) && !m.some((x) => /Граф не открыт/.test(x)), 'the answer is in the conversation, not «no graph is open»');
  check(/Для новых кладовщиков/.test(((await page.evaluate(() => window.__calls))[0] || {}).user || '') && /Какие вопросы ему зададут/.test(m[m.length - 1]),
    'the assistant got it and asks on');
  const title = () => page.$eval('.graph-switch .graph-title', (e) => e.textContent).catch(() => '');
  const list = async () => (await fetch(BASE + 'api/graphs')).text();
  check(!!g1 && await title() === 'Новый граф' && !/кладовщиков/.test(await list()), 'and the graph it is about is made, called neutrally — her words are in no list: ' + await title());
  const STORE = { title: 'Склад', story: 'Кладовщики.', node_types: [{ id: 'role', label: 'роль' }, { id: 'goods', label: 'товар' }],
    cqs: [{ question: 'Кто принимает товар X?', relation: { id: 'receives', label: 'принимает', inverse: 'принимается', from: 'role', to: 'goods' }, asks_from: 'goods' }], note: 'Один вопрос.' };
  await say([STORE], 'Приёмка и размещение');
  check(await title() === 'Склад', 'the ontology has a name: the graph takes it — ' + await title());
  check(await page.$('div.error') === null, 'with no error');

  // A GRAPH OPENED before the first answer: the interview still makes its own, and what was opened is not touched
  await app.seed('urn:test:interview:data', '[{:ev/id "d1" :ev/ns "x" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Данные"}] [:node-set "x1" {:title "Своё" :definition "д"}]]}]');
  await page.evaluate(() => { const l = localStorage.getItem('loretile-locale'); localStorage.clear(); sessionStorage.clear(); localStorage.setItem('loretile-locale', l);
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await sleep(500);
  await page.click('.chat-lead .interview-door'); await sleep(400);
  await page.evaluate(async () => { await loretile.sync.open_server_graph_BANG_(cljs.reader.read_string('{:id "urn:test:interview:data" :title "Данные"}')); }); await sleep(600);
  check(await open() === 'urn:test:interview:data' && await page.$('.chat .composer textarea') !== null, 'one of her graphs opened from the list, the interview beside it');
  const dataWas = await app.events('urn:test:interview:data');
  await say([{ ...STORE, title: 'Полки' }], 'Мы раскладываем товар по полкам');
  const own = await open();
  check(!!own && own !== 'urn:test:interview:data', 'the first answer makes the interview\'s own graph: ' + own);
  await live(page, '.card-cq .cq-accept').catch(() => {}); await sleep(200);
  await page.evaluate(() => { window.__calls = []; window.__script = [{ concepts: [] }]; });
  await live(page, '.compose-profile').catch(() => {}); await sleep(1500);
  check(await open() === own && /:ontology "urn:/.test(await app.events(own || 'urn:test:interview:data')) && await page.$('div.error') === null
    && /Онтология «Онтология: Полки» создана/.test((await msgs()).join(' ')) && /раскладываем товар/.test(((await page.evaluate(() => window.__calls))[0] || {}).user || ''),
    'the ontology is written, her graph is on it and open, her answers are read into it');
  check(await app.events('urn:test:interview:data') === dataWas, 'and the graph she had opened is as it was');

  await browser.close();
  await app.stop();
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})();
