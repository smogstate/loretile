// The assistant on a READ-ONLY example (public issues #5, #18): nothing it
// proposes or a person accepts is thrown away. On a demo's original the
// proposals are held and ONE card offers «Duplicate and continue» (the copy
// made, what was asked done again there) or «Start a new graph» (the typed
// words back in the composer); accepting a card there waits the same way.
// Also, in the same answers: Markdown shown as formatting (#8, #21), the
// person's language asked for (#9), each question shown once and never as a
// card naming an id (#7, #10), «create the ontology» beside questions as two
// choices (#6), and the plain «not proposed again» line (#11).
// Usage: node test/read-only-chat-check.js (it starts the server: test/lib/app.js)

const puppeteer = require('puppeteer-core');
const { startApp, live, liveEval } = require('./lib/app');
const G = require('./lib/graphs');
const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const DATA_REPLY = {
  concepts: [{ type: 'Team', id: 'team-acme', title: 'Команда Acme', definition: 'Поставщик деталей' }],
  questions: [{ concept: 'acme-x', question: 'Кто владеет поставщиком?' }],
  actions: [{ name: 'create-model', args: { title: 'Поставщики', about: 'поставщики и детали' } }],
  note: 'Вот что **важно**:\n\n| План | Кто |\n|---|---|\n| ap-1 | Лена |\n\nНеясно:\n- Кто владеет поставщиком?',
};
const ONTO_REPLY = { types: [{ id: 'Supplier', title: 'Поставщик', definition: 'Кто поставляет детали' }], relations: [], note: 'Тип готов.' };

(async () => {
  const app = await startApp({ model: 'claude-test', demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: CHROME, headless: 'new', args: ['--no-sandbox', '--disable-gpu', '--lang=ru'] });
  const page = await browser.newPage();
  await page.setViewport({ width: 1280, height: 800 });
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.__llmCalls = [];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        window.__llmCalls.push(JSON.parse(opts.body));
        return Promise.resolve(new Response(JSON.stringify({ content: [{ type: 'text', text: JSON.stringify(window.__reply || {}) }] }), { status: 200 }));
      }
      return orig(url, opts);
    };
    localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  const current = () => page.evaluate(() => cljs.core.deref(loretile.store.current));
  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
  const calls = () => page.evaluate(() => window.__llmCalls.length);
  const waitFor = async (f, ms = 8000) => { for (let i = 0; i < ms / 100; i++) { if (await f()) return true; await sleep(100); } return false; };
  const say = async (words, reply) => {
    await page.evaluate((r) => { window.__reply = r; }, reply);
    const n = await calls();
    await page.type('.composer textarea', words);
    await page.click('.composer button.primary');
    await waitFor(async () => (await calls()) > n && !(await page.evaluate(() => cljs.core.deref(loretile.chat.busy))));
    await sleep(300);
  };
  const openChat = async () => { await page.evaluate(() => { location.hash = '#/chat'; }); await page.waitForSelector('.composer textarea', { timeout: 8000 }); };

  // --- a data example: proposals held, the typed words kept ---------------------------
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  check(await G.openDemo(page, BASE, /Платформа —/), 'the data example opens');
  const DEMO = await current();
  check(/^urn:loretile:demo:/.test(DEMO) && await page.evaluate(() => loretile.store.read_only_QMARK_(cljs.core.deref(loretile.store.current))), 'its original is read-only');
  await openChat();
  await say('Добавь поставщика Acme', DATA_REPLY);
  check(await page.$('.card-read-only .read-only-copy') !== null && await page.$('.card-read-only .read-only-new') !== null,
    'a read-only card offers «Duplicate and continue» and «Start a new graph»');
  const acmeCard = () => page.evaluate(() => [...document.querySelectorAll('.cards .card')].some((e) => /Команда Acme/.test(e.textContent)));
  check(!(await acmeCard()), 'no proposal card a write would refuse');
  const msgs = await text('.chat .msgs');
  check(/Готово предложений: 1/.test(msgs), 'the answer says what waits for a copy');
  check(!/Не сохранено|Не предложено повторно/.test(msgs), 'nothing refused, nothing counted as skipped');
  const sys0 = await page.evaluate(() => window.__llmCalls[0].system || '');
  check(/на том, на котором пишет пользователь \(если по его словам не ясно — ru\)/.test(sys0) && /какой бы ни был язык графа|каким бы ни был язык графа/.test(sys0),
    'the assistant answers in the language the person writes in, not the graph\'s (#9)');
  check(await page.$('.msg-llm strong') !== null && await page.$('.msg-llm .md-table table td') !== null
    && !/\*\*|\|---/.test(await text('.msg-llm:last-of-type')), 'bold and a table rendered, no raw marks (#8, #21)');
  check((msgs.match(/Кто владеет поставщиком/g) || []).length === 1 && await page.$('.card-q') === null,
    'a question about nothing in the graph is said once in the answer, never a card naming an id (#7, #10)');
  check(await page.$('.card-action .action-clarify') !== null && /Построить из сказанного/.test(await text('.card-action .action-do')),
    '«create the ontology» beside questions: «Clarify more» or «Build from what you\'ve given» (#6)');
  check(!/:chat\/|undefined/.test(msgs), 'no raw key in the chat');
  await page.screenshot({ path: 'out/read-only-chat-1280.png' });

  // «Start a new graph»: the sitting shelved, the Graphs view, the words back in the composer
  await live(page, '.card-read-only .read-only-new');
  await sleep(500);
  check(await page.evaluate(() => location.hash) === '#/graphs', '«Start a new graph» opens the Graphs view');
  await openChat();
  await sleep(200);
  check(await page.$eval('.composer textarea', (e) => e.value).catch(() => null) === 'Добавь поставщика Acme', 'the typed words are back in the composer');
  check(await page.$('.card-read-only') === null, 'and the sitting starts afresh');

  // «Duplicate and continue»: the copy made and opened, the words read again there
  await page.$eval('.composer textarea', (e) => { e.value = ''; });
  await page.evaluate(() => { location.hash = '#/'; });
  check(await G.openDemo(page, BASE, /Платформа —/) && await current() === DEMO, 'back on the example');
  await openChat();
  await say('Добавь поставщика Acme', DATA_REPLY);
  const n1 = await calls();
  await live(page, '.card-read-only .read-only-copy');
  check(await waitFor(async () => (await current()) !== DEMO && (await calls()) > n1 && await acmeCard(), 15000),
    'the copy opens and the proposal is made there');
  const COPY = await current();
  check(/^urn:loretile:graph:/.test(COPY) && !(await page.evaluate(() => loretile.store.read_only_QMARK_(cljs.core.deref(loretile.store.current)))), 'the copy is the person\'s own graph');
  check(await page.evaluate(() => window.__llmCalls[window.__llmCalls.length - 1].messages.slice(-1)[0].content) === 'Добавь поставщика Acme', 'what was asked is asked again in the copy');
  check(/team-acme/.test(await page.evaluate((g) => loretileLog(g), COPY)) && !/team-acme/.test(await page.evaluate((g) => loretileLog(g), DEMO)),
    'the proposal is in the copy, the example untouched');
  check((( await text('.chat .msgs')).match(/Кто владеет поставщиком/g) || []).length === 1, 'a question already asked is not asked again (#10)');

  // --- an ontology example: an accepted card waits, then is accepted in the copy -------
  check(await G.openDemo(page, BASE, /^Онтология платформы$/), 'the ontology example opens');
  const ODEMO = await current();
  await openChat();
  if (await page.$('.chat-new')) await page.click('.chat-new').catch(() => {});
  await page.evaluate(() => loretile.chat.new_conversation_BANG_());
  await say('Нужен тип Поставщик', ONTO_REPLY);
  check(await waitFor(async () => await page.$('.card-type .primary, .card-type button.primary') !== null), 'a type card is proposed');
  await liveEval(page, () => [...document.querySelectorAll('.card-type button.primary')][0].click());
  await sleep(400);
  check(await page.$('.card-read-only .read-only-copy') !== null && await page.$('.card-type') !== null, 'accepting it on the example: the card stays, the offer shows');
  await live(page, '.card-read-only .read-only-copy');
  check(await waitFor(async () => (await current()) !== ODEMO && /"Supplier"/.test(await page.evaluate(() => loretileLog())), 15000),
    'in the copy the card is accepted: the type is written there');
  check(!/"Supplier"/.test(await page.evaluate((g) => loretileLog(g), ODEMO)), 'the example untouched');

  await browser.close();
  await app.stop();
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
