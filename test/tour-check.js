// Tours (kintale driver.js port): the map tour fires once on the first
// non-empty map, the seen-flag suppresses it, the drawer replays it, and
// the learn tour fires on the first learning session.
// Usage: node test/tour-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 800 });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => { localStorage.clear(); localStorage.setItem('loretile-locale', 'ru'); });
  await page.reload({ waitUntil: 'networkidle0' });
  // a first visit lands on the Graphs view; the tour is the map's
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' });
  await sleep(400);
  check(await page.$('.graphs-page') !== null && await page.$('.driver-popover') === null, 'a first visit is the Graphs view, with no tour');
  await page.click('.load-demo'); await app.loaded(page);
  await sleep(2200 + 1600); // demo + the 1.5s auto-trigger
  check(await page.$('.driver-popover') !== null, 'map tour fires on the first non-empty map');
  check(/тема|пререквизит/i.test(await page.$eval('.driver-popover', (e) => e.textContent)), 'first step explains the map');
  await page.click('.driver-popover-next-btn');
  await sleep(300);
  check(/готова к публикации|Пунктирное/i.test(await page.$eval('.driver-popover', (e) => e.textContent)), 'second step is the legend');
  await page.screenshot({ path: 'test/shot-tour.png' });
  await page.keyboard.press('Escape');
  await sleep(300);
  check(await page.$('.driver-popover') === null, 'Escape closes the tour');

  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(2200);
  check(await page.$('.driver-popover') === null, 'seen-flag suppresses the auto tour');
  check(await page.evaluate(() => localStorage.getItem('loretile-views-tour-done')) === '1', 'a first visit\'s tour counts the views steps as seen too');

  // who saw the map tour before views came gets the views tour once
  await page.evaluate(() => localStorage.removeItem('loretile-views-tour-done'));
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(2200);
  check(/Виды/.test(await page.$eval('.driver-popover', (e) => e.textContent).catch(() => '')), 'the views tour fires once for who saw the map tour');
  check(!!(await page.$('.views-dd.driver-active-element')),
    'its first step points at the views drop-down');
  await page.keyboard.press('Escape'); await sleep(300);
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(2200);
  check(await page.$('.driver-popover') === null, 'and not again');

  // drawer replay
  await page.click('.burger');
  await sleep(300);
  await page.evaluate(() => [...document.querySelectorAll('.drawer nav a')].find((a) => /Показать тур/.test(a.textContent)).click());
  await sleep(600);
  check(await page.$('.driver-popover') !== null, 'drawer replays the tour on demand');
  // the counter counts the steps that are there: «1 of N», then 2 … N, Done at N
  // (driver.js counted skipped ones: «1 of 9» went 1, 2, 3, 6, 7 and ended)
  const walk = async () => {
    const seen = [];
    for (let i = 0; i < 15; i++) {
      const p = await page.$eval('.driver-popover-progress-text', (e) => e.textContent).catch(() => null);
      if (!p) break;
      seen.push(p);
      await page.click('.driver-popover-next-btn'); await sleep(350);
    }
    return seen;
  };
  const replay = async () => {
    await page.click('.burger'); await sleep(300);
    await page.evaluate(() => [...document.querySelectorAll('.drawer nav a')].find((a) => /Показать тур/.test(a.textContent)).click());
    await sleep(700);
  };
  const steps = await walk();
  const total = steps.length;
  check(total > 2 && steps.every((p, i) => p === `${i + 1} из ${total}`), `the counter counts only the steps shown (${steps.join(', ')})`);
  check(await page.$('.driver-popover') === null, 'and Done on the last one ends it');

  // a data graph (the platform demo) tours in its own words: nodes of types, relations, the legend
  await G.openDemo(page, BASE, /продакшен/);
  await app.loaded(page); await sleep(1500);
  await replay();
  const dataFirst = await page.$eval('.driver-popover', (e) => e.textContent).catch(() => '');
  check(/узел какого-то типа/.test(dataFirst) && !/пререквизит|тема/i.test(dataFirst), 'a data graph\'s tour: each circle is a node of a type, no topics or prerequisites');
  const dataSteps = await walk();
  check(dataSteps.length >= 2 && dataSteps.every((p, i) => p === `${i + 1} из ${dataSteps.length}`), `its counter counts its own steps (${dataSteps.join(', ')})`);
  check(await page.$('.hats') === null, 'and it has no learner\'s hat to tour');

  // an ontology graph: each circle is a type
  await G.openDemo(page, BASE, /^Онтология платформы$/);
  await app.loaded(page); await sleep(1500);
  await replay();
  check(/каждый круг — тип/.test(await page.$eval('.driver-popover', (e) => e.textContent).catch(() => '')), 'an ontology graph\'s tour: each circle is a type');
  await page.keyboard.press('Escape'); await sleep(300);
  // back to the SQL demo for the learn tour
  await page.goto(BASE + '#/g/urn%3Aloretile%3Ademo%3Asql/', { waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);

  // --- novice walk 2026-12-05 ------------------------------------------------------------------
  const COURSE = /(^|[^а-яё])(тем[аыуеой]?|курс[а-яё]*|пререквизит[а-яё]*|объект[а-яё]*)(?![а-яё])|Две роли/i;
  const tourTexts = async () => {
    const seen = [];
    for (let i = 0; i < 15; i++) {
      const p = await page.$eval('.driver-popover', (e) => e.innerText).catch(() => null);
      if (!p) break;
      seen.push(p);
      await page.click('.driver-popover-next-btn'); await sleep(350);
    }
    return seen;
  };
  const registry = await page.evaluate(() => localStorage.getItem('loretile-graphs')); // put back at the end
  const unseen = () => page.evaluate(() => { localStorage.removeItem('loretile-tour-done'); localStorage.removeItem('loretile-views-tour-done'); });
  // (the graph chosen in storage, opened by the reload: an address would open it in the
  // page before, whose tour, scheduled then, marks itself seen — the reload would lose it)
  const openGraph = async (g, fresh) => {
    await page.evaluate((g) => {
      // a demo picked in the app opens as a copy: the original (read-only, the tour only reads) is listed here by hand
      const reg = localStorage.getItem('loretile-graphs') || '[]';
      if (!reg.includes(`:id "${g}"`)) localStorage.setItem('loretile-graphs', reg.replace(/\]\s*$/, ` {:id "${g}" :title "${g}" :server? true}]`));
      localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); }, g);
    if (fresh) await unseen();
    await page.goto(BASE + '#/', { waitUntil: 'networkidle0' });
    await page.reload({ waitUntil: 'load' }); await app.loaded(page);
  };
  // a tour never rises over an open dialog: it waits until the dialog closes
  await openGraph('urn:loretile:demo:platform');
  // (a read-only original has no add button since 2026-12-06: the dialog is opened as the button would)
  await page.evaluate(() => cljs.core.reset_BANG_(loretile.ui.show_new_concept, true)); await sleep(300);
  // a tour asked for now (as the 1.5 s timer after a map opens does) waits for the dialog
  await page.evaluate(() => loretile.tour.start_map_tour_BANG_(cljs.core.keyword('data')));
  await sleep(2000);
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/tour-waits.png` });
  check(await page.$('.modal') !== null && await page.$('.driver-popover') === null, 'no tour while the add dialog is open');
  await page.evaluate(() => [...document.querySelectorAll('.modal button')].find((b) => /Отмена/.test(b.textContent)).click());
  await sleep(1300);
  check(await page.$('.driver-popover') !== null, 'the map tour starts once the dialog is closed');
  const dataTour = await tourTexts();
  check(dataTour.length >= 2 && dataTour.every((s) => !COURSE.test(s)), `a data graph's tour has no course words (${dataTour.filter((s) => COURSE.test(s)).map((s) => s.slice(0, 60)).join(' | ')})`);
  if (process.env.SHOTS) { await replay(); await page.screenshot({ path: `${process.env.SHOTS}/tour-data-ru.png` }); await page.keyboard.press('Escape'); await sleep(300); }

  // an ontology graph's tour too
  await openGraph('urn:loretile:demo:platform-model');
  await replay();
  const ontoTour = await tourTexts();
  check(ontoTour.length >= 2 && ontoTour.every((s) => !COURSE.test(s)), `an ontology graph's tour has no course words (${ontoTour.filter((s) => COURSE.test(s)).map((s) => s.slice(0, 60)).join(' | ')})`);

  // the first node added to an empty graph sets no tour off (it rose over her next dialog)
  await page.evaluate(() => { const g = 'urn:loretile:graph:empty' + Date.now().toString(36); localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Пустой"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); });
  await unseen();
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);
  await page.click('.rail .nav-add');
  await page.waitForSelector('.modal input');
  await page.waitForSelector('.modal select.node-type option[value="Concept"]', { timeout: 10000 }); await page.select('.modal select.node-type', 'Concept');   // a graph on the Learning model
  await page.type('.modal input', 'Первый');
  await page.click('.modal button.primary');
  await page.waitForFunction(() => !document.querySelector('.modal input'), { timeout: 10000, polling: 50 });
  await sleep(3000);
  check(await page.$$eval('svg.graph .node', (n) => n.length) === 1 && await page.$('.driver-popover') === null, 'the first node of an empty graph sets no tour off');

  // a big data graph tours in its own words too (no prerequisites, «1 object + 3 questions», courses, two hats)
  {
    const G = 'urn:loretile:graph:bigdata';
    // through api/patch: a graph made on an ontology carries a copy of its vocabulary
    const nodes = [], edges = [];
    for (let i = 0; i < 620; i++) nodes.push({ id: 's' + i, type: 'Service', title: 'Сервис ' + i, properties: { slug: 's-' + i, tier: 'standard', oncall: 'rota-' + i } });
    for (let i = 1; i < 620; i++) edges.push({ from: 's' + i, relation: 'calls', to: 's' + Math.floor(i / 3) });
    const res = await fetch(BASE + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ graph: G, id: 'big1', create: { title: 'Большие данные', ontology: 'urn:loretile:demo:platform-model' }, nodes, edges }) });
    const r = await res.text();
    check(res.ok && !/error/.test(r), 'a big data graph is seeded' + (res.ok ? '' : ': ' + r.slice(0, 200)));
    await page.evaluate((g) => { localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Большие данные" :server? true}]`); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); }, G);
    await unseen();
    await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await sleep(3500);
    const bigTour = await tourTexts();
    check(bigTour.length >= 3 && bigTour.every((s) => !COURSE.test(s)), `a big data graph's tour has no course words (${bigTour.length} steps${bigTour.filter((s) => COURSE.test(s)).map((s) => ' | ' + s.slice(0, 60)).join('')})`);
    check(bigTour.some((s) => /вокруг узла/.test(s)), 'its «most connected» step speaks of nodes');
  }

  await page.evaluate((r) => localStorage.setItem('loretile-graphs', r), registry);
  // the legend stays on screen: the types wrap to lines, none cut at the right edge
  const legendFits = () => page.evaluate(() => {
    const c = document.querySelector('.legend-card'); if (!c) return 'no legend';
    const W = window.innerWidth, H = window.innerHeight, b = c.getBoundingClientRect();
    if (b.left < 0 || b.right > W || b.top < 0) return `card ${Math.round(b.left)}–${Math.round(b.right)} of ${W}`;
    const out = [...c.querySelectorAll('.legend-type')].filter((t) => { const r = t.getBoundingClientRect(); return r.right > b.right + 0.5 || r.left < b.left - 0.5; });
    return out.length ? 'cut: ' + out.map((t) => t.textContent).join(', ') : 'ok';
  });
  for (const [w, h] of [[1280, 800], [390, 844]]) {
    await page.setViewport({ width: w, height: h });
    await page.evaluate(() => { for (const k of ['loretile-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
    await openGraph('urn:loretile:demo:platform'); await sleep(600);
    await page.click('.nav-legend'); await sleep(300);
    const fit = await legendFits();
    check(fit === 'ok', `the legend stays within the viewport at ${w} px (${fit})`);
    if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/legend-${w}.png` });
    await page.click('.nav-legend'); await sleep(200);
  }
  await page.setViewport({ width: 1280, height: 800 });
  await openGraph('urn:loretile:demo:sql'); await sleep(500);

  // learn tour on the first session
  await page.goto(BASE + '#/learn/sql-analyst', { waitUntil: 'networkidle0' });
  await sleep(300);
  await page.click('.learn .start');
  await sleep(1400);
  check(await page.$('.driver-popover') !== null, 'learn tour fires on the first learning session');
  check(/лент/i.test(await page.$eval('.driver-popover', (e) => e.textContent)), 'its first step explains the feed');
  await page.keyboard.press('Escape');

  await browser.close();
  await app.stop();
  console.log(failures ? 'TOUR CHECK FAILED' : 'TOUR CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
