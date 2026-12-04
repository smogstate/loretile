// Tours (kintale driver.js port): the map tour fires once on the first
// non-empty map, the seen-flag suppresses it, the drawer replays it, and
// the learn tour fires on the first learning session.
// Usage: node test/tour-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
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
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
  await page.click('.graphs-page .add-demo'); await sleep(300);
  await page.evaluate(() => [...document.querySelectorAll('.modal .demo-row')].find((b) => /продакшен/.test(b.textContent)).click());
  await app.loaded(page); await sleep(1500);
  await replay();
  const dataFirst = await page.$eval('.driver-popover', (e) => e.textContent).catch(() => '');
  check(/узел какого-то типа/.test(dataFirst) && !/пререквизит|тема/i.test(dataFirst), 'a data graph\'s tour: each circle is a node of a type, no topics or prerequisites');
  const dataSteps = await walk();
  check(dataSteps.length >= 2 && dataSteps.every((p, i) => p === `${i + 1} из ${dataSteps.length}`), `its counter counts its own steps (${dataSteps.join(', ')})`);
  check(await page.$('.hats') === null, 'and it has no learner\'s hat to tour');

  // an ontology graph: each circle is a type
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
  await page.click('.graphs-page .add-demo'); await sleep(300);
  await page.evaluate(() => [...document.querySelectorAll('.modal .demo-row')].find((b) => /Модель платформы/.test(b.querySelector('b').textContent)).click());
  await app.loaded(page); await sleep(1500);
  await replay();
  check(/каждый круг — тип/.test(await page.$eval('.driver-popover', (e) => e.textContent).catch(() => '')), 'an ontology graph\'s tour: each circle is a type');
  await page.keyboard.press('Escape'); await sleep(300);
  // back to the SQL demo for the learn tour
  await page.goto(BASE + '#/g/urn%3Aloretile%3Ademo%3Asql/', { waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);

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
