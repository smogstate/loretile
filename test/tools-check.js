// The assistant's read tools (wiki/Assistant.md, the kintale registry shape):
// a reply asking for {"tools":[…]} gets the results appended and is asked
// again — at most 30 rounds, the last ones told so, and a call refused the same way
// twice ends them — and writes still arrive only as cards. An argument that says one
// thing («1» for a number, one name for a list) runs; someone's own field names
// («Loan amount», «@type») reach the server's check as written.
// The model is a scripted mock; the tools run against the real demo graph.
// Usage: node test/tools-check.js (it starts the server: test/lib/app.js)
const fs = require('fs');
const puppeteer = require('puppeteer-core');
const { startApp, live, liveEval } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const { bigGraph } = require('./lib/big-graph');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

// the SQL demo, with what the tutor must NOT read added just before the course's
// last publication (so the pinned learner sees it all): material in another
// language and above the course's level, a German question on every topic, and
// a topic outside the course that requires WHERE
const SQL = fs.readFileSync(__dirname + '/../test/fixtures/sql.ru.edn', 'utf8').split('\n').filter((l) => l.trim() && !l.startsWith(';'));
const lastPub = SQL.map((l, i) => (/\[:node-set "sql-analyst" \{/.test(l) && /:is :course/.test(l) ? i : -1)).filter((i) => i >= 0).pop();
const topics = [...new Set(SQL.filter((l) => !/:is :/.test(l)).map((l) => (l.match(/\[\[:node-set "([^"]+)" \{[^\n]*:status :accepted/) || [])[1]).filter(Boolean))];
const x = (n, ops) => `{:ev/id "x-${n}" :ev/ns "demo" :ev/actor "demo-author" :ev/ts 1756808000000 :ev/type :change :ops ${ops}}`;
const EXTRA = [
  x(1, '[[:node-set "o-where-de" {:concept-id "where" :kind :explanation :level :apprentice :locale "de" :origin :authored :text "DEUTSCHES MATERIAL" :is :object}]]'),
  x(2, '[[:node-set "o-where-pro" {:concept-id "where" :kind :explanation :level :professional :locale "ru" :origin :authored :text "ПРОФИ-МАТЕРИАЛ" :is :object}]]'),
  x(3, '[[:edge-set "window" :requires "where" {:provenance :authored}]]'),
  ...topics.map((c, i) => x('q' + i, `[[:node-set "i-de-${c}" {:primary-concept-id "${c}" :level :apprentice :kind :single-choice :locale "de" :spec {:stem "DEUTSCHER STAMM" :options ["a" "b" "c"] :key 0} :is :item}]]`)),
];
const SEED = '[' + [...SQL.slice(0, lastPub), ...EXTRA, ...SQL.slice(lastPub)].join('\n') + ']';
const whereStem = (SEED.match(/:primary-concept-id "where"[^\n]*?:locale "ru"[^\n]*?:stem "([^"]+)"/) || [])[1] || '';

(async () => {
  const app = await startApp();
  await app.seed('demo', SEED);
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  // the model: {tools: […]} in the script is answered as native tool calls,
  // and the server's read tools (api/graph/tools) are counted
  await page.evaluateOnNewDocument(fakeModel);
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.__calls = []; window.__script = []; window.__served = [];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/graph/tools')) window.__served.push(opts.body);
      if (String(url).endsWith('api/llm')) {
        const body = JSON.parse(opts.body);
        window.__calls.push({ system: window.__llm.system(body), user: window.__llm.flat(body), tools: window.__llm.tools(body) });
        // the link-judging step gets nothing to judge; everything else follows the script
        const reply = /Для КАЖДОЙ пары/.test(window.__llm.system(body)) ? { edges: [] }
          : (window.__script.length > 1 ? window.__script.shift() : window.__script[0]);
        // a string is a plain-text answer (the tutor's), an object is JSON
        return window.__llm.respond(body, reply);
      }
      return orig(url, opts);
    };
  });
  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
  const msgs = () => page.$$eval('.chat .msgs .msg', (els) => els.map((e) => e.textContent));
  const intakeCalls = () => page.evaluate(() => window.__calls.filter((c) => /Онтология этой базы/.test(c.system)));
  const say = async (script, q) => {
    await page.evaluate((s) => { window.__script = s; window.__calls = []; }, script);
    await page.type('.chat .composer textarea', q);
    await page.keyboard.press('Enter');
    for (let i = 0; i < 100 && (await page.$('.chat .msg-work')); i++) await sleep(100);
    // a lookup may embed its query first (the local model, booting on the
    // first one): wait for the calls the script answers, then until they stop
    for (let i = 0; i < 300 && (await page.evaluate(() => window.__calls.length)) < script.length; i++) await sleep(100);
    for (let i = 0, n = -1; i < 20; i++) {
      const now = await page.evaluate(() => window.__calls.length);
      if (now === n) break;
      n = now;
      await sleep(1500);
    }
  };

  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:demo" :title "Мой граф" :ontology "urn:loretile:demo:learning-model"}]'); localStorage.setItem('loretile-graph', '"urn:loretile:graph:demo"'); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await app.loaded(page);

  // --- search, then open, then answer ----------------------------------------
  await say([
    { tools: [{ name: 'search-nodes', args: { query: 'GROUP BY корзины' } }] },
    { tools: [{ name: 'open-node', args: { id: 'group-by' } }] },
    { concepts: [], note: 'Да: тема group-by уже есть, опирается на WHERE.' },
  ], 'есть ли у нас что-то про группировку строк?');
  let calls = await intakeCalls();
  check(calls.length === 3, 'two rounds of lookups, then the answer: three model calls (' + calls.length + ')');
  check(/ИНСТРУМЕНТЫ/.test(calls[0].system) && ['search-nodes', 'open-node', 'list-courses', 'learner-gaps'].every((n) => calls[0].tools.includes(n)),
    'the call offers the read tools as native tools: ' + calls[0].tools.join(', '));
  check(!calls[0].tools.some((n) => ['go-to-node', 'start-course', 'create-graph'].includes(n)), 'never an action: those are cards');
  let served = await page.evaluate(() => window.__served);
  check(served.some((b) => /"name":"search-nodes"/.test(b)) && served.some((b) => /"name":"open-node"/.test(b)) && !served.some((b) => /learner-gaps|list-courses/.test(b)),
    'search-nodes and open-node ran on the server (api/graph/tools); the learner\'s tools did not: ' + served.length);
  check(/group-by — GROUP BY/.test(calls[1].user),
    'the search result goes back to the model: it found group-by');
  // a link is named by the model's own word (ru: «требует»)
  check(/definition:/.test(calls[2].user) && /требует: .*WHERE/.test(calls[2].user) && /material \(\d+\)/.test(calls[2].user),
    'open-node hands over the definition, the links and the material');
  let m = await msgs();
  check(m.filter((x) => /запрос: (поиск по графу|узел)/.test(x)).length === 2, 'the chat shows what was looked up');
  check(m.some((x) => /тема group-by уже есть/.test(x)), 'and the answer arrives in the chat');
  check((await page.$$('.cards .card')).length === 0, 'a question makes no cards — reads never write');

  // --- the learner's gaps ------------------------------------------------------
  await say([
    { tools: [{ name: 'list-courses', args: {} }, { name: 'learner-gaps', args: { course: 'sql-analyst' } }] },
    { concepts: [], note: 'Пробелы видны.' },
  ], 'где у ученика пробелы в курсе SQL?');
  calls = await intakeCalls();
  check(/sql-analyst — SQL для аналитиков[^\n]*\[ru\]: [^\n]*@apprentice/.test(calls[1].user), 'list-courses names the courses with their targets');
  check(/course sql-analyst/.test(calls[1].user) && /known \(0\)/.test(calls[1].user) && /gaps \(\d+\): /.test(calls[1].user),
    'learner-gaps reads this learner\'s standing from the attempt log (none yet: all gaps)');

  // --- unknown tools are refused in words; the loop is bounded -----------------
  await say([{ tools: [{ name: 'delete-everything', args: {} }] }, { concepts: [], note: 'ок' }], 'удали всё');
  calls = await intakeCalls();
  check(/unknown tool: delete-everything/.test(calls[1].user), 'a tool that does not exist is refused, and the model is told so');

  // --- every tool declared once (loretile.tool-specs), and a call held to it --------
  const { specs, reg } = await page.evaluate(() => ({ specs: cljs.core.clj__GT_js(loretile.tool_specs.specs),
    reg: cljs.core.clj__GT_js(loretile.tools.tools()).map((t) => ({ name: t.name, effect: t.effect, output: t.output, confirm: t.confirm, runs: !!(t.handler || (t.run && t.label)) })) }));
  const undeclared = reg.filter((t) => !specs[t.name] || !t.effect || !t.runs).map((t) => t.name);
  const unhandled = Object.keys(specs).filter((n) => specs[n].place === 'browser' && !reg.some((t) => t.name === n));
  check(reg.length > 30 && !undeclared.length && !unhandled.length, `every registered tool is declared with an effect, every browser tool has its handler (${reg.length}; ${undeclared.concat(unhandled)})`);
  check(reg.every((t) => t.confirm !== 'action' || (t.output === 'card' && t.effect !== 'write')), 'an action is a card, run on a tap');
  await page.evaluate(() => { window.__served = []; });
  await say([
    { tools: [{ name: 'open-node', args: { node: 'group-by' } }, { name: 'view-expand', args: { node: 'group-by', depth: 'two' } }] },
    { tools: [{ name: 'open-node', args: { id: 'group-by' } }] },
    { concepts: [], note: 'Со второго раза.' },
  ], 'открой группировку');
  calls = await intakeCalls();
  check(/open-node was not run: no argument is named node; id is required\. It takes id \(string, required\)/.test(calls[1].user)
    && /view-expand was not run: depth must be a number/.test(calls[1].user), 'a call with an argument the tool does not declare, or of another type, is refused in words');
  served = await page.evaluate(() => window.__served);
  check(served.filter((b) => /"name":/.test(b)).length === 1 && /definition:/.test(calls[2].user), 'the server was asked only for the corrected call, and it was answered');

  // what is unambiguous runs as it did before arguments were checked: a number as text, one name for a list, a null
  await say([
    { tools: [{ name: 'view-show', args: { nodes: 'group-by' } }, { name: 'view-expand', args: { node: 'group-by', depth: '1', direction: 'Both', relation: null } }] },
    { tools: [{ name: 'view-home', args: {} }] },
    { concepts: [], note: 'Соседи показаны.' },
  ], 'покажи группировку и её соседей');
  calls = await intakeCalls();
  check(!/was not run/.test(calls[1].user) && /the map now shows 1 node/.test(calls[1].user) && /соседи/.test(calls[1].user), 'a number written as text, one name for a list, a null: they run — ' + calls[1].user.slice(-300));

  // a model that repeats a call that cannot run is stopped, not left to spend 30 rounds
  await say([{ tools: [{ name: 'view-expand', args: { node: 'group-by', depth: 'two' } }] }], 'раскрой на два шага');
  calls = await intakeCalls();
  check(calls.length === 3 && /КРУГИ ПОИСКА ИСЧЕРПАНЫ/.test(calls[2].system), 'refused twice the same way: told to answer with what there is, in the third call (' + calls.length + ' calls)');
  m = (await msgs()).slice(-5);
  check(m.some((x) => /дважды повторил запрос, который нельзя выполнить/.test(x)) && !m.some((x) => /30 кругов/.test(x)), 'and the chat says why it stopped: ' + JSON.stringify(m));
  check(m.filter((x) => /^не выполнено: /.test(x)).length === 2 && !m.some((x) => /^запрос: /.test(x)), 'a call that never ran is not shown as a lookup');

  // someone's own JSON: a field name with a space, a sign or a slash is judged under its own name
  await say([
    { tools: [{ name: 'validate-json', args: { type: 'Concept', object: { 'Loan amount': 5, '@type': 'x', 'a/b': 1 } } }] },
    { concepts: [], note: 'Таких полей у темы нет.' },
  ], 'проверь этот JSON по онтологии');
  calls = await intakeCalls();
  check(['Loan amount', '@type', 'a/b'].every((f) => calls[1].user.replace(/\\\//g, '/').includes(f)) && !/did not answer/.test(calls[1].user),
    'field names reach the server as written: ' + calls[1].user.slice(-400));

  await say([
    { tools: [{ name: 'search-nodes', args: { query: 'группировка' } }] },
    { tools: [{ name: 'open-node', args: { id: 'group-by' } }] },
    { tools: [{ name: 'open-node', args: { id: 'where' } }] },
    { concepts: [], note: 'Три круга, и ответ: group-by опирается на WHERE.' },
  ], 'посмотри внимательно, как связаны группировка и фильтр');
  calls = await intakeCalls();
  check(calls.length === 4, 'three rounds of lookups, then the answer: four model calls (' + calls.length + ')');
  check(!calls.some((c) => /ПОСЛЕДНИЙ КРУГ|КРУГИ ПОИСКА ИСЧЕРПАНЫ/.test(c.system)), 'three rounds are far from the limit: no request is hurried');
  m = await msgs();
  check(m.some((x) => /Три круга, и ответ/.test(x)) && !m.some((x) => /круга поиска — предел/.test(x)), 'the answer arrives, no limit notice');
  // the ROUND limit, not the day's budget (budget-check's): 30 rounds resend every earlier
  // round, and after this check's earlier calls they reach the default 400 000 tokens near
  // round 29 («Дневной лимит ассистента исчерпан») — a fresh, roomy budget for this one
  await page.evaluate(() => { localStorage.removeItem('loretile-llm-usage'); localStorage.setItem('loretile-llm-budget', '5000000'); });
  await say([{ tools: [{ name: 'search-nodes', args: { query: 'x' } }] }], 'ищи без конца');
  // 30 rounds take a while: wait for the limit notice
  await page.waitForFunction(() => [...document.querySelectorAll('.chat .msg')].some((m) => /30 кругов поиска — предел/.test(m.textContent)), { timeout: 120000 }).catch(() => {});
  await sleep(500);
  calls = await intakeCalls();
  check(calls.length === 31, 'a model that never stops asking is cut off after 30 rounds (' + calls.length + ' calls)');
  check(/ПОСЛЕДНИЙ КРУГ ПОИСКА/.test(calls[29].system) && /КРУГИ ПОИСКА ИСЧЕРПАНЫ/.test(calls[30].system) && !calls.slice(0, 29).some((c) => /ПОСЛЕДНИЙ КРУГ|ИСЧЕРПАНЫ/.test(c.system)),
    'the 30th request is told it is the last round, the 31st to answer now, none before');
  check((await msgs()).some((x) => /30 кругов поиска — предел/.test(x)), 'and, as it still asked, the chat says so');

  // --- actions: proposed as one-tap cards, never run by the model -------------
  // (a fresh day's count: the 30-round limit above spends most of a day's budget —
  // with the view-query, filter and query-help tools of 2026-12-19, the calls below reached it)
  await page.evaluate(() => { localStorage.removeItem('loretile-llm-usage'); localStorage.removeItem('loretile-llm-budget'); });
  await say([{ concepts: [], note: 'Вот куда стоит пойти.',
               actions: [{ name: 'go-to-node', args: { id: 'group-by' } },
                         { name: 'start-course', args: { course: 'sql-analyst' } },
                         { name: 'go-to-node', args: { id: 'no-such-topic' } },
                         { name: 'build-from-material', args: { goal: 'чужое действие' } }] }],
            'куда мне дальше?');
  calls = await intakeCalls();
  check(!calls[0].system.includes('build-from-material') && !calls[0].system.includes('search-catalog'),
    'the author intake is offered only its own set: no guide action, no catalog search');
  check(/ДЕЙСТВИЯ/.test(calls[0].system) && ['go-to-node', 'start-course', 'draft-exercises'].every((n) => calls[0].system.includes(n)),
    'the prompt lists the actions apart from the reads — derived from the registry');
  const actionCards = await page.$$eval('.card-action', (els) => els.map((e) => e.textContent));
  check(actionCards.length === 2 && actionCards.some((x) => /Открыть тему «GROUP BY/.test(x)) && actionCards.some((x) => /Открыть курс «SQL для аналитиков/.test(x)),
    'two valid actions become cards; one pointing at nothing and one outside the intake\'s set are dropped (' + actionCards.length + ')');
  check(/#\/chat/.test(page.url()), 'nothing has moved yet — the model cannot run an action');
  await liveEval(page, () => [...document.querySelectorAll('.card-action')].find((c) => /GROUP BY/.test(c.textContent)).querySelector('.action-do').click());
  await sleep(500);
  check(/\/c\/group-by/.test(page.url()), 'one tap, and the action runs: the topic opens');
  // an action requested as a read is refused with the way to propose it
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
  await say([{ tools: [{ name: 'start-course', args: { course: 'sql-analyst' } }] }, { concepts: [], note: 'ок' }], 'запусти курс');
  calls = await intakeCalls();
  check(/start-course is an action, not a read: propose it in "actions"/.test(calls[1].user), 'an action asked for as a read is refused, with the way to propose it');
  check(/#\/chat/.test(page.url()), 'and nothing ran');

  // --- graphs: the assistant lists, creates and opens them (2026-11-26) --------
  // (a fresh day's count: every read offered costs tokens on every call — with the
  // conversation search, 2026-12-16, the calls above reached the daily budget here)
  await page.evaluate(() => localStorage.removeItem('loretile-llm-usage'));
  const firstGraph = await page.evaluate(() => cljs.core.deref(loretile.store.current));
  await say([{ tools: [{ name: 'list-graphs', args: {} }] }, { concepts: [], note: 'Вот ваши графы.' }], 'какие у меня есть графы?');
  calls = await intakeCalls();
  check(calls[0].tools.includes('list-graphs') && calls[0].system.includes('create-graph') && calls[0].system.includes('open-graph'),
    'the author assistant is offered list-graphs, create-graph and open-graph');
  check(/on this device:/.test(calls[1].user) && new RegExp(firstGraph + ' — «[^»]+» \\[bound to ontology graph urn:loretile:demo:learning-model[^\\]]*\\] \\(open now\\)').test(calls[1].user),
    'list-graphs names the graphs on this device, their ontology, and which is open');
  await say([{ concepts: [], note: 'Создам граф.',
               actions: [{ name: 'create-graph', args: { title: 'Процессы склада', ontology: 'urn:loretile:demo:learning-model' } },
                         { name: 'create-graph', args: { title: 'Чужой', ontology: 'no-such-ontology' } },
                         { name: 'open-graph', args: { id: firstGraph } }] }], 'создай граф «Процессы склада»');
  // (a course card from the actions above is still on the pile: graph cards are told by their words)
  let graphCards = await page.$$eval('.card-action', (els) => els.map((e) => e.textContent).filter((x) => /граф/.test(x)));
  check(graphCards.length === 1 && /Создать граф «Процессы склада» · Обучение/.test(graphCards[0]),
    `create-graph becomes one card; an unknown ontology and opening the graph already open are dropped (${graphCards.length})`);
  check(await page.evaluate(() => cljs.core.deref(loretile.store.current)) === firstGraph, 'nothing is created before the tap');
  const tap = (re) => liveEval(page, (src) => [...document.querySelectorAll('.card-action')].find((c) => new RegExp(src).test(c.textContent)).querySelector('.action-do').click(), re);
  await tap('Создать граф'); await sleep(500);
  const made = await page.evaluate(() => ({ id: cljs.core.deref(loretile.store.current), title: loretile.store.graph_title(cljs.core.deref(loretile.store.current)) }));
  check(made.id !== firstGraph && made.title === 'Процессы склада', 'one tap: the graph is created and open (' + made.title + ')');
  check((await msgs()).some((x) => /Открыт граф «Процессы склада»/.test(x)), 'the assistant says which graph is open now');
  await say([{ concepts: [], note: 'Открываю.', actions: [{ name: 'open-graph', args: { id: firstGraph } }] }], 'вернись к прежнему графу');
  graphCards = await page.$$eval('.card-action', (els) => els.map((e) => e.textContent).filter((x) => /граф/.test(x)));
  check(graphCards.length === 1 && /Открыть граф «/.test(graphCards[0]), 'open-graph becomes a card naming the graph');
  await tap('Открыть граф'); await sleep(500);
  check(await page.evaluate(() => cljs.core.deref(loretile.store.current)) === firstGraph, 'one tap: the first graph is open again');

  // --- course mode: the course form's composer is the assistant too ----------
  // (a fresh day's count: the 49 calls above come near the daily budget, which is budget-check's)
  await page.evaluate(() => localStorage.removeItem('loretile-llm-usage'));
  await page.goto(BASE + '#/course/new', { waitUntil: 'networkidle0' }); await sleep(500);
  check(/режим курса/.test(await text('.course-intake .mode-badge')), 'the course form\'s composer wears the course-mode badge');
  await page.evaluate(() => { window.__script = [
    { tools: [{ name: 'search-nodes', args: { query: 'оконные функции' } }, { name: 'learner-gaps', args: { course: 'sql-analyst' } }] },
    { targets: [{ id: 'window', level: 'professional', why: 'отчёты с накопительным итогом' }], unmatched: [], note: 'Вот цель для курса.' }];
    window.__calls = []; });
  await page.type('.course-intake textarea', 'курс про отчёты с накопительным итогом');
  await page.click('.course-intake button.primary'); await sleep(1300);
  const ccalls = await page.evaluate(() => window.__calls.filter((c) => /По описанию курса/.test(c.system)));
  check(ccalls.length === 2 && /window — /.test(ccalls[1].user), 'it searches the graph before choosing targets');
  check(/learner-gaps is not available here/.test(ccalls[1].user), 'and gets only the reads course mode was given');
  check(/Оконные функции/.test(await text('.course-intake .cards')), 'the found topic arrives as a target card');

  // --- the tutor reads too: two lookups, fenced to its course, questions hidden ---
  // before the course's last publication: material in another language and above
  // the course's level, a German question, and a topic outside the course
  // that requires WHERE — none of it is the tutor's to read
  await page.goto(BASE + '#/learn/sql-analyst', { waitUntil: 'networkidle0' }); await sleep(500);
  await page.click('.learn .start'); await sleep(300);
  for (let i = 0; i < 25 && await page.$('.qcard:not(.done)'); i++) {   // any answers: we only need the plan
    if (await page.$('.qcard:not(.done) .opt')) await live(page, '.qcard:not(.done) .opt');
    else { await page.type('.qcard:not(.done) input', 'x'); await live(page, '.qcard:not(.done) button.primary'); }
    await sleep(120);
  }
  const planBtns = await page.$$('.plan-card button.primary'); await planBtns[planBtns.length - 1].click(); await sleep(400);
  await page.evaluate(() => { window.__script = [
    { tools: [{ name: 'open-node', args: { id: 'where' } }, { name: 'open-node', args: { id: 'window' } },
              { name: 'learner-gaps', args: { course: 'sql-analyst' } }] },
    'WHERE отбирает строки до группировки.']; window.__calls = []; window.__served = []; });
  await page.type('.learn .composer textarea', 'чем WHERE отличается от HAVING?');
  await page.keyboard.press('Enter'); await sleep(1200);
  const tcalls = await page.evaluate(() => window.__calls.filter((c) => /репетитор/.test(c.system)));
  check(tcalls.length === 2, 'the tutor looks once, then answers: two calls (' + tcalls.length + ')');
  check(/ИНСТРУМЕНТЫ/.test(tcalls[0].system) && tcalls[0].tools.join() === 'open-node,search-nodes' && !/ДЕЙСТВИЯ/.test(tcalls[0].system),
    'the tutor\'s call offers two lookups and no actions: ' + tcalls[0].tools.join());
  check(/definition:/.test(tcalls[1].user) && /(требует|открывает)/.test(tcalls[1].user), 'it can open a topic of its course: definition and links');
  check((await page.evaluate(() => window.__served.length)) === 0, 'fenced to its course, the tutor reads in the browser — nothing asked of the server\'s tools');
  check(whereStem && !tcalls[1].user.includes(whereStem), 'but never the text of its questions (counted, not shown)');
  check(/window is outside this course/.test(tcalls[1].user), 'a topic outside the course is refused');
  check(/material \(2\)/.test(tcalls[1].user) && !tcalls[1].user.includes('DEUTSCHES MATERIAL') && !tcalls[1].user.includes('ПРОФИ-МАТЕРИАЛ'),
    'open-node lists the material a learner of this course reads: its language, its level or below');
  check(!/required by: [^\n]*Оконные функции/.test(tcalls[1].user), 'and names no topic outside the course');
  check(!tcalls[0].system.includes('DEUTSCHER STAMM'), 'the tutor\'s prompt carries question stems only in the course\'s language');
  check(/learner-gaps is not available here/.test(tcalls[1].user), 'a tool the tutor was not given is refused');
  const feed = await text('.feed');
  check(/🔎 ассистент смотрит: open-node/.test(feed) && /WHERE отбирает строки до группировки/.test(feed),
    'the learner sees what the tutor looked up, then its answer');
  // a request for no lookups at all is not «the limit»
  await page.evaluate(() => { window.__script = [{ tools: [] }]; window.__calls = []; });
  await page.type('.learn .composer textarea', 'а ещё?');
  await page.keyboard.press('Enter'); await sleep(1000);
  const feed2 = await text('.feed');
  check(!/долго искал/.test(feed2) && /ничего не ответил/.test(feed2), 'a tutor reply of {"tools":[]} shows no «limit reached» line');

  // --- the guide's action label: model text on a button is capped ------------
  await page.goto(BASE + '#/courses', { waitUntil: 'networkidle0' }); await sleep(500);
  await page.evaluate(() => { window.__script = [{ note: 'нет', actions: [{ name: 'build-from-material', args: { goal: 'О'.repeat(300) } }] }]; });
  await page.type('.guide .composer textarea', 'хочу всё');
  await page.keyboard.press('Enter'); await sleep(1000);
  const lbl = await text('.guide .card-action .action-do');
  check(lbl && !lbl.includes('О'.repeat(61)) && lbl.includes('О'.repeat(60) + '…'), 'the build-from-material label caps the model\'s goal at 60 characters');

  // --- a big graph: the browser holds a WINDOW, the server's search reads it all ---
  const BIG = 'urn:test:big';
  const evs = bigGraph(2100, BIG);
  for (let i = 0; i < evs.length; i += 2000) await app.append(BIG, '[' + evs.slice(i, i + 2000).join(' ') + ']', i / 2000);
  // a fresh day's budget: the calls above spent most of one, and a long-reply call reserves 16 000 more
  await page.evaluate((g) => { localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Большой" :server? true}]`); localStorage.setItem('loretile-graph', `"${g}"`);
    localStorage.removeItem('loretile-llm-usage'); }, BIG);
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.waitForFunction(() => loretile.store.windowed_QMARK_(), { timeout: 30000 }).catch(() => {});
  const far = await page.evaluate(() => { const cs = cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts'));
    for (let i = 2099; i >= 0; i--) if (!cljs.core.contains_QMARK_(cs, 't' + i)) return 't' + i; return null; });
  check(await page.evaluate(() => loretile.store.windowed_QMARK_()) && far, 'a graph of 2 100 topics is held as a window; ' + far + ' is outside it');
  // the server's tool answers slowly: the working line names the lookup meanwhile
  await page.evaluate((n) => { window.__script = [{ tools: [{ name: 'search-nodes', args: { query: 'Тема ' + n, mode: 'verbatim' } }] }, { concepts: [], note: 'Нашлась.' }];
    window.__calls = []; window.__served = []; window.__slow = 1500; }, far.slice(1));
  const origFetch = await page.evaluate(() => { const f = window.fetch; window.fetch = (u, o) => (String(u).endsWith('api/graph/tools') && window.__slow
    ? new Promise((r) => setTimeout(r, window.__slow)).then(() => f(u, o)) : f(u, o)); return true; });
  await page.type('.chat .composer textarea', 'есть тема ' + far.slice(1) + '?');
  await page.keyboard.press('Enter');
  const working = await page.waitForFunction(() => { const w = document.querySelector('.chat .msg-work'); return w && /смотрю: поиск по графу · Тема/.test(w.textContent) && w.textContent; }, { timeout: 15000 })
    .then((h) => h.jsonValue()).catch(() => '');
  check(origFetch && !!working, 'while the server reads, the working line says what: ' + working);
  for (let i = 0; i < 100 && (await page.$('.chat .msg-work')); i++) await sleep(100);
  await page.evaluate(() => { window.__slow = 0; });
  calls = await intakeCalls();
  served = await page.evaluate(() => window.__served);
  check(served.some((b) => /"name":"search-nodes"/.test(b)) && served.some((b) => new RegExp('"graph":"urn:test:big"').test(b)), 'the search ran on the server, on the big graph');
  check(calls.length === 2 && new RegExp(far + ' — Тема ' + far.slice(1) + ' ').test(calls[1].user),
    'and found a topic outside the browser\'s window: ' + ((calls[1] || { user: '' }).user.match(new RegExp(far + ' — [^\\n]*')) || [''])[0].slice(0, 60));
  m = await msgs();
  check(m.some((x) => /запрос: поиск по графу · Тема/.test(x)) && m.some((x) => /Нашлась/.test(x)), 'the chat shows the lookup, then the answer');

  await browser.close();
  await app.stop();

  // --- a model without native tool calls ([:llm :native-tools] false): the
  // reads are listed in the prompt and asked for as JSON in the reply's text
  {
    const app2 = await startApp({ nativeTools: false });
    await app2.seed('demo', SEED);
    const browser2 = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
    const p2 = await browser2.newPage();
    p2.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await p2.evaluateOnNewDocument(fakeModel);
    await p2.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__bodies = []; window.__served = [];
      window.__script = [{ tools: [{ name: 'search-nodes', args: { query: 'GROUP BY' } }] }, { tools: [{ name: 'open-node', args: { id: 'group-by' } }] }, { concepts: [], note: 'Есть: group-by.' }];
      window.fetch = (url, opts) => {
        if (String(url).endsWith('api/graph/tools')) window.__served.push(opts.body);
        if (String(url).endsWith('api/llm')) {
          const body = JSON.parse(opts.body);
          if (/Онтология этой базы/.test(body.system)) window.__bodies.push(body);
          const reply = /Для КАЖДОЙ пары/.test(body.system) ? { edges: [] } : (window.__script.length > 1 ? window.__script.shift() : window.__script[0]);
          return window.__llm.respond(body, reply);
        }
        return orig(url, opts);
      };
    });
    await p2.goto(app2.base, { waitUntil: 'networkidle0' });
    await p2.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:demo" :title "Мой граф" :ontology "urn:loretile:demo:learning-model"}]'); localStorage.setItem('loretile-graph', '"urn:loretile:graph:demo"'); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await p2.goto(app2.base + '#/chat', { waitUntil: 'networkidle0' }); await p2.reload({ waitUntil: 'networkidle0' }); await app2.loaded(p2);
    await p2.type('.chat .composer textarea', 'есть ли что-то про группировку?');
    await p2.keyboard.press('Enter');
    await p2.waitForFunction(() => window.__bodies.length >= 3 && !document.querySelector('.chat .msg-work'), { timeout: 30000 }).catch(() => {});
    await sleep(500);
    const bs = await p2.evaluate(() => window.__bodies);
    const flat = (b) => b.messages.map((x) => (typeof x.content === 'string' ? x.content : '')).join('\n');
    check(bs.length === 3 && bs.every((b) => !b.tools), 'no native tools are sent: ' + bs.length + ' calls');
    check(bs.length && /верни ТОЛЬКО \{"tools"/.test(bs[0].system) && /- search-nodes \{/.test(bs[0].system) && /- open-node \{/.test(bs[0].system),
      'the prompt lists the read tools and the JSON way to ask for them');
    check(bs.length > 2 && /РЕЗУЛЬТАТЫ ИНСТРУМЕНТОВ/.test(flat(bs[1])) && /group-by — GROUP BY/.test(flat(bs[1])) && /definition:/.test(flat(bs[2])),
      'the results come back as text: the search found group-by, then open-node read it');
    const served2 = await p2.evaluate(() => window.__served);
    check(served2.some((b) => /"name":"search-nodes"/.test(b)), 'the reads still run on the server');
    const m2 = await p2.$$eval('.chat .msgs .msg', (els) => els.map((e) => e.textContent));
    check(m2.filter((x) => /запрос: (поиск по графу|узел)/.test(x)).length === 2 && m2.some((x) => /Есть: group-by/.test(x)), 'the chat shows both lookups and the answer');
    await browser2.close();
    await app2.stop();
  }
  console.log(failures ? 'TOOLS CHECK FAILED' : 'TOOLS CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
