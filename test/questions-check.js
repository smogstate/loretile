// Expert questions become conversations (2026-12-16; they were their own
// thing since 2026-12-15). A graph whose log raised two questions to the
// expert, one answered: at the server's next start each is a conversation on
// its node — the question in the assistant's words, the answer a message by
// who gave it, that one resolved. As a person meets them: the Views
// drop-down's «Open conversations (1)» and its view (the scene step
// `conversations`, savable; a view saved with the old step `questions` still
// opens); the node's popup holds the conversation; resolving it takes the
// entry away; the assistant answers «show the open questions» through the read
// tool `list-conversations` (the server's, as MCP agents read it); it finds
// conversations — `list-conversations {scope: view}` with the map's node ids,
// `search-conversations` — and links one (a ConversationChip) that a tap opens
// on its node. The model is faked.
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
    ${q('q-a', 'a', 'Кто владелец Альфы?')} ${q('q-c', 'c', 'Где хранятся данные Гаммы?')}]}
    {:ev/id "qs-2" :ev/ns "${DATA}" :ev/actor "a-ivan" :ev/ts ${Date.now()} :ev/type :change :ops [[:graph-set {:authors {"a-ivan" "Иван"}}] [:node-set "q-c" {:answer "В хранилище S3"}]]}]}`)).text();
  check(!/:error/.test(w), 'two questions to the expert raised (the old way), one answered: ' + w.slice(0, 120));
  // the next start makes them conversations, once
  await app.down(); await app.up();
  const list = async () => (await (await app.op('conversations', { graph: DATA, op: 'list' })).json());
  // the server listens first, its start-up passes run after
  let l = await list();
  for (let i = 0; i < 60 && l.conversations.length < 2; i++) { await sleep(500); l = await list(); }
  const on = (id) => l.conversations.find((c) => c.target.id === id);
  check(l.conversations.length === 2 && l.counts.open === 1, 'at the next start: two conversations, one open: ' + JSON.stringify(l.counts));
  check(on('a').messages[0].text === 'Кто владелец Альфы?' && on('a').messages[0].author === 'assistant' && on('a').opened.by === 'a-test',
    'the question in the assistant\'s words, opened by who kept it');
  check(on('c').status === 'resolved' && on('c').messages[1].text === 'В хранилище S3' && on('c').messages[1].name === 'Иван', 'the answered one: the answer by Иван, resolved');
  await app.down(); await app.up();
  check((await list()).conversations.length === 2, 'another start: nothing made twice');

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
    check(await until(() => /Открытые обсуждения \(1\)/.test((document.querySelector('.view-conversations') || {}).textContent)) && await page.$('.view-unreviewed') !== null,
      `the Views drop-down: «${await text('.view-conversations')}» beside «${await text('.view-unreviewed')}»`);

    // (2) a view of the node whose question waits: a view step, savable
    await page.click('.view-conversations');
    check(await until(() => { const s = window.loretileScene(); return s && s.ids && s.ids.length === 1 && document.querySelectorAll('svg.graph .node:not(.node-ghost)').length === 1; }, 15000),
      'a view of the node whose question waits');
    const s = await page.evaluate(() => window.loretileScene());
    check(s.parts.length === 1 && s.parts[0].step === 'conversations' && s.ids[0] === 'a', `its recipe: ${JSON.stringify(s.recipe)} → ${s.ids}`);
    check(/открытые обсуждения/.test(await text('.vb-words') || ''), `the bar: «${await text('.vb-words')}»`);
    await page.click('.vb-save'); await page.waitForSelector('.view-save input[name=title]');
    await page.$eval('.view-save input[name=title]', (i) => { i.value = 'Спросить'; });
    await page.click('.view-save button[type=submit]');
    check(await until(() => (window.loretileScene() || {}).saved && window.loretileScene().saved.title === 'Спросить'), 'saved like any view');
    // a view saved before, with the old step, still opens
    const old = await (await app.op('view-save', { graph: DATA, view: { title: 'Старый', recipe: [{ step: 'questions' }] } })).json();
    const replay = await (await app.op('scene', { graph: DATA, recipe: old.recipe })).json();
    check(JSON.stringify(replay.scene.ids) === '["a"]', 'a view saved with `questions` replays as `conversations`: ' + JSON.stringify(replay.scene.ids));

    // (3) the popup holds it; resolving it takes the entry away
    await page.evaluate(() => { location.hash = '#/c/a'; });
    await page.waitForSelector('.gpopup .conv.open .conv-head', { timeout: 10000 });
    await page.click('.gpopup .conv.open .conv-head');
    await page.waitForSelector('.gpopup .conv.expanded .conv-msg.ai', { timeout: 5000 });
    check(/Ассистент/.test(await text('.gpopup .conv-msg.ai .conv-who')) && /Кто владелец Альфы/.test(await text('.gpopup .conv-msg.ai')),
      'the popup: the question, by the assistant');
    await page.type('.gpopup .conv.expanded textarea', 'Команда платежей');
    await page.click('.gpopup .conv.expanded .conv-send');
    await until(() => document.querySelectorAll('.gpopup .conv.expanded .conv-msg').length === 2);
    await page.click('.gpopup .conv.expanded .conv-resolve');
    let c = null;
    for (let i = 0; i < 50; i++) { c = await list(); if (c.counts.open === 0) break; await sleep(200); }
    check(c.counts.open === 0 && on('a') && c.conversations.find((x) => x.target.id === 'a').messages[1].text === 'Команда платежей', 'answered and resolved on the server');

    // (4) the assistant: «покажи открытые вопросы» → list-conversations, read on the server
    await conv_reopen(app, DATA, on('a').id);
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(500);
    await page.evaluate((sc) => { window.__script = sc; window.__calls = []; },
      [{ tools: [{ name: 'list-conversations', args: {} }] }, { concepts: [], note: 'Открыт один вопрос: кто владелец Альфы.' }]);
    await page.type('.composer textarea', 'покажи открытые вопросы');
    await page.click('.composer button.primary');
    await until(() => window.__calls.length >= 2, 15000); await sleep(1200);
    const cs = await page.evaluate(() => window.__calls);
    check(cs.length === 2 && cs[0].tools.includes('list-conversations') && /list-conversations/.test(cs[0].system), 'the assistant is offered list-conversations, and its prompt names it');
    check(cs.length === 2 && /\[open\] on node «Альфа» \(a\) · 2 messages/.test(cs[1].flat) && !/Гаммы/.test(cs[1].flat),
      'the tool answers the open ones with what each is on: ' + (cs[1] || {}).flat);
    check(/Открыт один вопрос/.test(await page.$$eval('.msg.msg-llm', (m) => m.map((x) => x.textContent).join(' '))), 'and the assistant says so');

    // (5) none open: the entry is gone
    await app.op('conversations', { graph: DATA, op: 'resolve', id: on('a').id, author: { id: 'a-test', name: 'Вера' } });
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(600);
    if (await page.$('.views-dd[open]')) await page.click('.views-btn');
    await sleep(300); await openDd();
    check(await until(() => !document.querySelector('.view-conversations'), 15000), 'none open: the entry is gone');

    // (6) the assistant finds conversations: «what is discussed in this view?» → list-conversations
    // {scope: view} (the map's node ids go with it), «was the storage discussed?» → search-conversations;
    // its answer links the conversation (a ConversationChip), a tap opens it on its node
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(500);
    const say = async (words, sc) => {
      await page.evaluate((s) => { window.__script = s; window.__calls = []; }, sc);
      await page.type('.composer textarea', words);
      await page.click('.composer button.primary');
      await until(() => window.__calls.length >= 2, 15000); await sleep(1200);
      return page.evaluate(() => window.__calls);
    };
    await say('покажи Гамму', [{ tools: [{ name: 'view-show', args: { nodes: ['Гамма'] } }] }, { concepts: [], note: 'На карте Гамма.' }]);
    check(await until(() => (window.loretileScene() || {}).ids && window.loretileScene().ids.join() === 'c', 15000), 'a view: Гамма alone');
    let ac = await say('что обсуждают в этом виде?', [{ tools: [{ name: 'list-conversations', args: { scope: 'view', status: 'all' } }] }, { concepts: [], note: 'Одно обсуждение, решено.' }]);
    check(ac.length === 2 && /Где хранятся данные Гаммы/.test(ac[1].flat) && !/Кто владелец Альфы/.test(ac[1].flat) && !/no view is on/.test(ac[1].flat),
      'list-conversations {scope: view}: only those on what the map shows: ' + (ac[1] || {}).flat.slice(-300));
    const cid = on('c').id;
    ac = await say('обсуждали, где хранилище?', [{ tools: [{ name: 'search-conversations', args: { query: 'хранилище' } }] },
      { concepts: [], note: 'Да: Иван ответил — в хранилище S3.',
        ui: [{ version: '1.0', createSurface: { surfaceId: 's1', catalogId: 'loretile:assistant/v1',
          components: [{ id: 'root', component: 'ConversationChip', conversation: cid, label: 'Где хранятся данные Гаммы' }] } }] }]);
    check(ac[0].tools.includes('search-conversations') && /search-conversations/.test(ac[0].system) && /ConversationChip/.test(ac[0].system),
      'offered search-conversations; the prompt names it and the chip');
    check(new RegExp(cid + ' — \\[resolved\\] on node «Гамма»').test(ac[1].flat) && /matched: words: хранилище · Иван: «В хранилище S3»/.test(ac[1].flat),
      'search-conversations: the conversation, why it matched, the message quoted: ' + (ac[1] || {}).flat.slice(-300));
    check(await until(() => /Где хранятся данные Гаммы/.test((document.querySelector('.msg-llm .a2ui-conv') || {}).textContent || ''), 10000), 'the answer links the conversation');
    await page.click('.msg-llm .a2ui-conv');
    check(await until(() => /\/c\/c$/.test(location.hash), 10000)
          && await until(() => /В хранилище S3/.test((document.querySelector('.gpopup .conv.expanded') || {}).textContent || ''), 10000),
      'a tap opens it on Гамма');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASSED');
  process.exit(failures ? 1 : 0);
})();

// reopened through the API (the assistant reads it open)
async function conv_reopen(app, graph, id) {
  await app.op('conversations', { graph, op: 'reopen', id, author: { id: 'a-test', name: 'Вера' } });
}
