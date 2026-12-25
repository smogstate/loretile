// Words follow the graph's kind (novice walk 2026-12-05): a data graph and an
// ontology graph never speak of topics, courses or prerequisites — not on the
// map, in the popup and its pencil, the link mode, the view bar, the assistant's
// intro or a toast — and learning keeps its words. The add dialog in a typed
// graph preselects no type: «Choose a type…» until one is picked, Add without
// one asks for it, the button names the type («Добавить очередь»), and the type
// last added is remembered per graph.
// Usage: node test/kind-words-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp, appendEdn } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
// course words, by locale (\b does not see Cyrillic letters)
const COURSE = {
  ru: /(^|[^а-яё])(тем[аыуеой]?|курс[а-яё]*|пререквизит[а-яё]*)(?![а-яё])/i,
  en: /\b(topics?|courses?|prerequisites?)\b/i,
};

(async () => {
  const app = await startApp({ demos: true });
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message, process.env.DBG ? e.stack : ''));
  await page.setViewport({ width: 1280, height: 800 });
  const shot = async (name) => { if (SHOTS) await page.screenshot({ path: `${SHOTS}/${name}.png` }); };
  const tap = async (sel) => { await page.evaluate((s) => { const e = document.querySelector(s); if (e) e.click(); }, sel); await sleep(350); };
  // every word a person can meet: the text, and titles, labels and placeholders —
  // but the course door (a course can be made on any data graph, 2026-12-05)
  const words = () => page.evaluate(() => [document.body.innerText,
    ...[...document.querySelectorAll('[title],[aria-label],[placeholder]')].filter((e) => !e.closest('.nav-course'))
      .map((e) => [e.title, e.getAttribute('aria-label'), e.placeholder].filter(Boolean).join('\n'))].join('\n'));
  const open = async (loc, demo) => {
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((loc) => { localStorage.clear(); localStorage.setItem('loretile-locale', loc); for (const k of ['tour', 'chat-tour', 'learn-tour', 'views-tour']) localStorage.setItem(`loretile-${k}-done`, '1'); }, loc);
    await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await sleep(400);
    // the SQL course is the checks' fixture (test/lib/app.js), opened by its link
    if (demo === 'SQL') await G.openSql(page, app.base);
    else await page.evaluate((re) => [...document.querySelectorAll('.demo-row')].find((b) => new RegExp(re, 'i').test((b.querySelector('b') || b).textContent)).click(), demo);
    await app.loaded(page); await G.makeCopy(page); await sleep(900);  // a demo opens read-only: this check edits its duplicate (2026-12-09)
  };
  const showTwo = (a, b) => page.evaluate((a, b) => loretile.scene.show_BANG_(cljs.core.vector(a, b)), a, b);

  // walks a graph's surfaces and returns what was said on them
  const walk = async (loc, node, pair, tag) => {
    const seen = [];
    const grab = async (where) => seen.push([where, await words()]);
    await grab('map');
    await tap('.rail .nav-add'); await grab('add dialog'); await tap('.modal'); // the scrim closes it
    await tap('.rail .nav-link'); await sleep(200); await grab('link mode');
    if (SHOTS && tag) await shot(`${tag}-link-mode`);
    await tap('.rail .nav-link');
    await page.goto(app.base + '#/c/' + node, { waitUntil: 'networkidle0' }); await sleep(700);
    await grab('popup');
    await tap('.def-row .pt-edit'); await grab('pencil');
    if (SHOTS && tag) await shot(`${tag}-pencil`);
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(500);
    await showTwo(...pair); await sleep(1200); await grab('view bar');
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(700); await grab('assistant');
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(500);
    return seen;
  };
  const clean = (seen, loc, kind) => {
    const bad = seen.flatMap(([where, text]) => text.split('\n').filter((l) => COURSE[loc].test(l)).map((l) => `${where}: ${l.trim().slice(0, 90)}`));
    check(bad.length === 0, `${kind} graph (${loc}): no course words on the map, popup, pencil, link mode, view bar, assistant${bad.length ? ' — ' + [...new Set(bad)].join(' | ') : ''}`);
  };

  // --- a data graph: the platform in production -------------------------------------------------
  await open('ru', 'продакшен');
  // the add dialog: no type preselected
  await tap('.rail .nav-add');
  check(await page.$eval('.modal select.node-type', (s) => s.value) === '', 'the add dialog preselects no type');
  check(await page.$eval('.modal select.node-type option:checked', (o) => o.textContent) === 'Выберите тип…', 'it says «Выберите тип…»');
  await page.type('.modal input', 'Очередь поиска');
  const before = await page.$$eval('svg.graph .node', (n) => n.length);
  await page.click('.modal button.primary'); await sleep(500);
  check(await page.$('.modal .need-type') !== null && await page.$('.modal select.node-type.need') !== null, '«Добавить» without a type asks for one');
  check(await page.$$eval('svg.graph .node', (n) => n.length) === before, 'and adds nothing');
  if (SHOTS) await shot('add-dialog-need-type');
  await page.select('.modal select.node-type', 'Queue'); await sleep(200);
  check(await page.$eval('.modal button.primary', (b) => b.textContent) === 'Добавить очередь', 'the button names the chosen type: «Добавить очередь»');
  check(await page.$('.modal .need-type') === null, 'the ask goes once a type is chosen');
  await page.select('.modal select.node-type', 'Team'); await sleep(200);
  check(await page.$eval('.modal button.primary', (b) => b.textContent) === 'Добавить команду', 'a type in -а is named in the accusative: «Добавить команду»');
  await page.select('.modal select.node-type', 'Queue'); await sleep(200);
  if (SHOTS) await shot('add-dialog-ru');
  // a queue has its owner team (core/owned-by, min 1): picked in the dialog (loretile.parts)
  await page.$eval('.modal .refs-group[data-relation="core/owned-by"] .picker-input', (e) => e.focus());
  await page.keyboard.type('витрин'); await sleep(900); await page.keyboard.press('Enter'); await sleep(300);
  await page.click('.modal button.primary');
  if (process.env.DBG) { await sleep(2000); console.log('DBG', await page.evaluate(() => document.body.innerText.slice(0, 600))); await shot('dbg'); }
  await page.waitForFunction(() => !document.querySelector('.modal input'), { timeout: 10000, polling: 50 });
  check(/^Добавлено: «Очередь поиска»/.test(await page.$eval('.notice', (e) => e.textContent).catch(() => '')), 'the toast: «Добавлено: «Очередь поиска»» (no gender of «тема»)');
  await tap('.rail .nav-add');
  check(await page.$eval('.modal select.node-type', (s) => s.value) === 'Queue', 'the type last added in this graph is remembered');
  check(await page.$eval('.modal button.primary', (b) => b.textContent) === 'Добавить очередь', 'and the button names it');
  await tap('.modal');
  check(await page.evaluate(() => { const d = cljs.core.first(loretile.icons.icon_paths(cljs.core.keyword('plus'))); return [...document.querySelectorAll('svg.graph .node path')].filter((p) => p.getAttribute('d') === d).length; }) === 0,
    'no node of a data graph wears learning\'s «+» glyph');
  const dataRu = await walk('ru', 'payment-service', ['payment-service', 'fraud-scoring'], 'data-ru');
  clean(dataRu, 'ru', 'a data');
  const said = (where) => dataRu.find(([w]) => w === where)[1];
  check(/Режим связи: выберите первый узел, затем второй\./.test(said('link mode')), 'the link hint: «выберите первый узел, затем второй»');
  check(/на карте: 2/.test(said('view bar')), 'the view bar: «на карте: 2»');
  check(/предложу узлы и связи/.test(said('assistant')) && /чего не хватает в этом графе/.test(said('assistant')), 'the assistant\'s intro: nodes and links, «чего не хватает в этом графе?»');
  // the assistant's words a data graph meets beyond its intro — a reading's end, the
  // pile's buttons, a re-upload — read as `i18n/tk` reads them (novice walk 2026-12-11:
  // «Material or a question…», «topics proposed: 12» on a data graph)
  const chatWords = await page.evaluate(() => {
    const kw = (s) => cljs.core.keyword('chat', s), d = loretile.i18n.dict;
    return ['composer-placeholder', 'parts-done', 'parts-stopped', 'accept-all-topics', 'links-waiting', 'reversion-sorted',
      'reversion-kept', 'wrong-graph', 'step-topics', 'found-topics', 'lead'].flatMap((k) => {
      const e = cljs.core.get(d, cljs.core.contains_QMARK_(d, kw(k + '-data')) ? kw(k + '-data') : kw(k));
      return ['ru', 'en'].map((l) => [l, k, cljs.core.get(e, cljs.core.keyword(l))]);
    });
  });
  const MATERIAL = { ru: /материал/i, en: /\bmaterial\b/i };
  const badChat = chatWords.filter(([l, , s]) => !s || COURSE[l].test(s) || MATERIAL[l].test(s));
  check(badChat.length === 0, 'the assistant\'s reading, pile and composer say nodes, never topics or material, on a data graph'
    + (badChat.length ? ' — ' + badChat.map(([l, k, s]) => `${k} (${l}): ${s}`).join(' | ') : ''));
  check(!/Смысл изменился/.test(said('pencil')),'the pencil has no «meaning changed» checkbox outside a course');
  // «Rearrange» is gone (2026-12-24); «Reset layout» says no kind word and is absent on the first look
  check(!/Разложить по кругам/.test(said('map')) && !/Вернуть исходную раскладку/.test(said('map')), 'the rail: no «Rearrange», and «Reset layout» only once the map has moved');

  // --- a course on a data graph keeps the model's words (novice walk 2026-12-06: one
  // question made «Системы нашей команды» an «обучение» graph — «Тема» in the rail,
  // a person counted toward «готовы к публикации», «Разделить тему…» on a service)
  {
    const gid = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    const r = await appendEdn(app.base, gid, `{:after 0 :events [{:ev/id "kw-course" :ev/ns "t" :ev/actor "t" :ev/ts 2 :ev/type :change :ops [
      [:node-set "o-kw" {:is :object :concept-id "payment-service" :kind :explanation :level :novice :locale "ru" :origin :authored :text "Принимает оплату." :status :active}]
      [:node-set "i-kw" {:is :item :primary-concept-id "payment-service" :level :novice :kind :cloze :locale "ru" :spec {:text "___" :key "x"} :status :active}]
      [:node-set "c-kw" {:is :course :title "Платежи" :targets [["payment-service" :novice]] :locale "ru"}]]}]}`);
    check(r.ok, 'a material, a question and a course land on the data graph');
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(900);
    const tag = await page.$eval('.graph-name .kind-tag', (e) => e.textContent).catch(() => '');
    check(/^данные · Онтология платформы.* · 1 курс$/.test(tag) && !/обучение/.test(tag), 'the top bar keeps the model\'s name and counts the course: ' + tag);
    const seen = await walk('ru', 'payment-service', ['payment-service', 'fraud-scoring']);
    // the top bar's tag counts the courses («· 1 курс») — the one place a course is named
    clean(seen.map(([w, t]) => [w, t.replace(/данные · [^\n]*/g, '')]), 'ru', 'a data graph with a course');
    const tr = (await page.$eval('.tracker', (e) => e.textContent).catch(() => '')).match(/(\d+) \/ (\d+)/);
    const nodes = await page.evaluate(() => cljs.core.count(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts'))));
    check(!!tr && +tr[2] >= 1 && +tr[2] < nodes, `the tracker counts only what a course deals or what has material (${tr && tr[0]} of ${nodes} nodes)`);
    await tap('.nav-legend'); await sleep(200);
    const legend = await page.$eval('.legend-card', (e) => e.textContent).catch(() => '');
    check(/Зелёный узел/.test(legend) && !COURSE.ru.test(legend.replace(/курс[а-яё]*/g, '')), 'the readiness legend speaks of nodes: ' + legend.slice(-140));
    await tap('.legend-card');
    await page.goto(app.base + '#/c/payment-service', { waitUntil: 'networkidle0' }); await sleep(700);
    check(/Разделить узел/.test(await page.$eval('.gpopup', (e) => e.textContent)), 'a node with material may be split — «Разделить узел…»');
    await page.goto(app.base + '#/c/fraud-scoring', { waitUntil: 'networkidle0' }); await sleep(700);
    check(await page.$('.gpopup .split-open') === null && await page.$('.gpopup .deprecate') === null && await page.$('.gpopup .draft-ex') === null,
      'a node with no material has no topic moves (split, deprecate, exercises)');
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(400);
  }

  await open('en', 'production');
  const dataEn = await walk('en', 'payment-service', ['payment-service', 'fraud-scoring'], 'data-en');
  clean(dataEn, 'en', 'a data');
  check(/pick the first node, then the second/.test(dataEn.find(([w]) => w === 'link mode')[1]), 'en: the link hint picks the first node, then the second');
  await tap('.rail .nav-add'); await page.select('.modal select.node-type', 'Queue'); await sleep(200);
  check(/^Add \S/.test(await page.$eval('.modal button.primary', (b) => b.textContent)), 'en: the button reads «Add <type>»');
  if (SHOTS) await shot('add-dialog-en');
  await tap('.modal');

  // the data graph's tour, in English: no topics, courses or prerequisites either
  await page.evaluate(() => loretile.tour.start_map_tour_BANG_(cljs.core.keyword('data'))); await sleep(800);
  if (SHOTS) await shot('tour-data-en');
  const tourEn = [];
  for (let i = 0; i < 12 && await page.$('.driver-popover'); i++) { tourEn.push(await page.$eval('.driver-popover', (e) => e.innerText)); await page.click('.driver-popover-next-btn'); await sleep(350); }
  check(tourEn.length >= 2 && tourEn.every((x) => !COURSE.en.test(x)), `en: the data graph's tour has no course words (${tourEn.length} steps)`);

  // --- an ontology graph: the platform model --------------------------------------------------
  await open('ru', 'Онтология платформы');
  const ontoRu = await walk('ru', 'Service', ['Service', 'Team'], 'onto-ru');
  clean(ontoRu, 'ru', 'an ontology');
  check(/выберите первый тип, затем второй/.test(ontoRu.find(([w]) => w === 'link mode')[1]), 'an ontology\'s link hint: «первый тип, затем второй»');
  check(/предложу типы и связи/.test(ontoRu.find(([w]) => w === 'assistant')[1]), 'its assistant proposes types and links');
  check(/Название типа/.test(ontoRu.find(([w]) => w === 'pencil')[1]), 'its pencil names a type');

  // --- learning keeps its words -----------------------------------------------------------------
  await open('ru', 'SQL');
  await tap('.rail .nav-link'); await sleep(200);
  check(/тему, которая требует/.test(await words()), 'learning\'s link hint keeps its words');
  check(/данные · Обучение · 2 курса/.test(await page.$eval('.graph-name .kind-tag', (e) => e.textContent)),
    'a graph on «Обучение» is tagged by its model, never «обучение»');
  await tap('.rail .nav-link');
  await page.goto(app.base + '#/c/group-by', { waitUntil: 'networkidle0' }); await sleep(700);
  await tap('.def-row .pt-edit');
  const pencil = await words();
  check(/Название темы/.test(pencil) && /Смысл изменился/.test(pencil), 'learning\'s pencil keeps «Название темы» and «Смысл изменился»');
  await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(600);
  check(/предложу темы/.test(await words()), 'learning\'s assistant still proposes topics');

  await browser.close();
  await app.stop();
  console.log(failures ? 'KIND WORDS CHECK FAILED' : 'KIND WORDS CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
