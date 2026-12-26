// M0.3 end-to-end check of the intake chat: mock the LLM at fetch level
// (kintale chat-check pattern) → paste material → send →
// proposal cards render → accept concept/edge/object/question → events
// land, tile appears on the map, the question a conversation on its topic. Screenshots 1280/390.
// Usage: node test/chat-check.js (it starts the server: test/lib/app.js)

const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');
const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const MOCK_OPS = {
  concepts: [
    { type: 'Concept', id: 'group-by', title: 'GROUP BY', definition: 'Складывает строки в корзины по ключу' },
    { type: 'Concept', id: 'having', title: 'HAVING', definition: 'Фильтр уже по корзинам, не по строкам', evidence: 'HAVING фильтрует корзины' },
  ],
  edges: [{ from: 'having', to: 'group-by', type: 'requires', why: 'HAVING без GROUP BY не имеет смысла' }],
  objects: [{ concept: 'group-by', kind: 'explanation', level: 'apprentice', text: 'Представьте корзины…' }],
  questions: [{ concept: 'having', question: 'Какие типичные ошибки с HAVING у ваших аналитиков?', evidence: 'HAVING фильтрует корзины' }],
  note: 'Разбил материал на 2 концепта.',
};

(async () => {
  const app = await startApp({ model: 'claude-test' });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: CHROME, headless: 'new',
    args: ['--no-sandbox', '--disable-gpu', '--lang=ru'],
  });
  const page = await browser.newPage();
  await page.setViewport({ width: 1280, height: 800 });

  await page.evaluateOnNewDocument((mock) => {
    const orig = window.fetch.bind(window);
    window.__llmCalls = [];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        window.__llmCalls.push(JSON.parse(opts.body));
        return Promise.resolve(new Response(JSON.stringify({
          content: [{ type: 'text', text: JSON.stringify(mock) }],
        }), { status: 200 }));
      }
      return orig(url, opts);
    };
  }, MOCK_OPS);

  await page.goto(BASE, { waitUntil: 'networkidle0' });
  // an empty graph on the Learning model (a graph with no model takes no node,
  // and the intake reads its types from the model)
  const G = 'urn:loretile:graph:chat';
  await app.seed(G, `[{:ev/id "c0" :ev/ns "${G}" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Мой граф"}]]}]`);
  await page.evaluate((g) => { localStorage.clear(); { localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); } localStorage.setItem('loretile-locale', 'ru'); localStorage.setItem('loretile-tour-done','1'); localStorage.setItem('loretile-chat-tour-done','1'); localStorage.setItem('loretile-learn-tour-done','1'); localStorage.setItem('loretile-views-tour-done', '1'); }, G);
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await app.loaded(page);

  check(await page.$('.chat') !== null, 'chat view opens');
  { const head = await page.$eval('.chat-head', (e) => e.textContent);
    check(!/claude-test|модель:|режим автора/.test(head) && await page.$('.chat-head .mode-badge') === null,
      "the header names neither the model (an operator setting) nor an author's mode: " + head); }
  check(/прикрепите PDF/.test(await page.$eval('.chat .msgs', (e) => e.textContent).catch(() => '')), 'an empty sitting says what it is for');

  // send material
  await page.type('.composer textarea', 'GROUP BY складывает строки… HAVING фильтрует корзины…');
  await page.click('.composer button.primary');
  await sleep(400);
  // one card per topic: drafts ride inside; the link waits for both topics
  check((await page.$$('.card')).length === 2, '2 topic cards (link hidden until its topics exist)');
  check((await page.$$('.card .draft')).length === 2, 'object + question ride inside their topic cards');
  check(/Разобрано 0 из 3/.test(await page.$eval('.cards h3', (e) => e.textContent)), 'progress counts the waiting link');
  check(/ждут/.test(await page.$eval('.cards', (e) => e.textContent)), 'waiting link is announced');

  // the quote of what was TYPED: on the person's own card, never in the shared graph (Denis 2026-12-25)
  const QUOTE = /HAVING фильтрует корзины/;
  check(QUOTE.test(await page.$eval('.cards', (e) => e.textContent)), 'the card quotes the typed words it was made from');

  const sys = await page.evaluate(() => window.__llmCalls[0].system);
  check(/База пуста/.test(sys), 'dedup summary sent (empty base)');
  const typed = await page.evaluate(() => window.__llmCalls[0].messages[0].content);
  check(typed === 'GROUP BY складывает строки… HAVING фильтрует корзины…', 'fast typing loses no characters');
  check((await page.$eval('.composer textarea', (e) => e.value)) === '', 'composer cleared after send');

  // «Accept» pressed twice, 220 ms apart, the second time on the card that came to its place: one card decided (loretile.final)
  {
    const spot = () => page.$eval('.cards .card button.primary', (e) => { e.scrollIntoView({ block: 'center', behavior: 'instant' }); const r = e.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; });
    const left = () => page.$$eval('.cards .card', (cs) => cs.length);
    const p = await spot(); await sleep(1000);
    const t = Date.now(); await page.mouse.click(...p);
    await page.waitForFunction(() => /Разобрано 1 из/.test(document.querySelector('.cards h3').textContent), { timeout: 5000 });
    const q = await spot(); await sleep(Math.max(0, 220 - (Date.now() - t))); await page.mouse.click(...q);
    const ms = Date.now() - t; await sleep(1000);
    const said = await page.$eval('.cards h3', (e) => e.textContent).catch(() => '(all decided)');
    check(/Разобрано 1 из 3/.test(said) && await left() === 1, `«Accept» pressed twice (${ms} ms) decides one card: ${said}, ${await left()} left`);
  }

  // accept all cards (buttons re-queried each round as list shrinks)
  for (let i = 0; i < 5; i++) {
    if (!await page.$('.cards .card button.primary')) break;
    await live(page, '.cards .card button.primary');
    await sleep(150);
  }
  check((await page.$$('.card')).length === 0, 'all cards resolved');
  const logC = await page.evaluate(async () => await loretileLog());
  check(!QUOTE.test(logC) && !/:evidence/.test(logC) && !/:said/.test(logC), 'the graph\'s history holds no quote of the typed words, neither proposed nor accepted');
  const ops = logC.split('[:node-set ').slice(1);
  const asked = (await (await app.op('conversations', { graph: G, op: 'list' })).json()).conversations;
  check(ops.some((o) => o.includes(':is :object')) && asked.some((c) => c.target.id === 'having' && c.messages[0].author === 'assistant' && /типичные ошибки/.test(c.messages[0].text)),
    'ticked drafts went in with their topics: the object written, the question a conversation on its topic (2026-12-16)');

  check(asked.length > 0 && !QUOTE.test(JSON.stringify(asked)), '…nor does the conversation its question started');

  // nodes landed on the map (split view shows map left)
  await sleep(800); // physics settle
  const tiles = await page.$$('.node:not(.node-ghost)');
  check(tiles.length === 2, 'accepted concepts appear as nodes');
  check((await page.$$('.edge-requires')).length === 1, 'accepted edge drawn');

  // second send includes existing concepts in dedup summary
  await page.type('.composer textarea', 'ещё материал');
  await page.click('.composer button.primary');
  await sleep(400);
  const sys2 = await page.evaluate(() => window.__llmCalls[window.__llmCalls.length - 1].system);
  check(/group-by/.test(sys2), 'dedup summary now lists existing concepts');

  await page.screenshot({ path: 'test/shot-chat.png' });
  await page.setViewport({ width: 390, height: 844 });
  await sleep(200);
  await page.screenshot({ path: 'test/shot-chat-mobile.png' });
  // on a phone the assistant takes the width and the height under the header: no rail
  // button over its edge, nothing of the map below it (novice walk 2026-12-11)
  const phone = await page.evaluate(() => {
    const c = document.querySelector('.split > .chat').getBoundingClientRect();
    const btns = [...document.querySelectorAll('.rail button')].map((b) => b.getBoundingClientRect()).filter((r) => r.width);
    const covered = btns.every((r) => { const e = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2); return !e || !!e.closest('.chat'); });
    return { left: c.left, right: c.right, bottom: c.bottom, w: innerWidth, h: innerHeight, covered };
  });
  check(phone.left === 0 && Math.abs(phone.right - phone.w) < 1 && phone.bottom >= phone.h - 4 && phone.covered,
    'on a phone the assistant is full width and height, the rail under it: ' + JSON.stringify(phone));

  await browser.close();
  await app.stop();
  console.log(failures === 0 ? 'CHAT CHECK OK' : 'CHAT CHECK FAILED: ' + failures);
  process.exit(failures === 0 ? 0 : 1);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(2); });
