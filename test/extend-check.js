// An ontology's two ways on (Denis 2026-12-24: «Why do we offer a button to
// make my own ontology if we can include any ontology into another?» → «Then
// Extend and Fork», as icons in the Graphs view): EXTEND makes a NEW ontology
// that INCLUDES the latest published version (POST api/graph/include) — only
// where one is published (absence, never disabled); FORK is the old duplicate,
// an independent copy. Both icons beside Open, both in the row's «⋯» and in
// the top bar's graph menu; a data graph keeps «Дублировать…»; an ontology
// example's note has no button. Archive is an icon; the open row keeps Open.
// Usage: node test/extend-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const BIZ = 'urn:loretile:demo:business-model';

(async () => {
  const app = await startApp({ demos: true });
  const BASE = app.base;
  const listed = await (await fetch(BASE + 'api/graphs')).text();
  check(new RegExp(`:id "${BIZ}"[^}]*:version "1\\.1\\.0"`).test(listed), 'the «Бизнес» example is published at seed, 1.1.0');
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' });
  const current = () => page.evaluate(() => cljs.core.deref(loretile.store.current));
  const graphs = async () => { await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600); };
  // a row by its title: what it offers
  const row = (title) => page.evaluate((t) => {
    const r = [...document.querySelectorAll('.graph-list .entity-row')].find((e) => (t === 'DATA' ? e.querySelector('.kind-tag.k-data') : e.querySelector('.entity-title').textContent === t));
    if (!r) return null;
    const q = (s) => r.querySelector(s);
    return { extend: !!q('.entity-actions > .extend-graph'), fork: !!q('.entity-actions > .fork-graph'),
      extendTip: q('.extend-graph')?.getAttribute('aria-label'), forkTip: q('.fork-graph')?.getAttribute('aria-label'),
      extendItem: !!q('.more-items .extend-graph-item'), forkItem: !!q('.more-items .fork-graph-item'), dup: !!q('.more-items .duplicate-graph'),
      open: !!q('.open-graph'), archiveIcon: !!q('button.archive svg') };
  }, title);
  const waitNew = async (was) => {
    for (let i = 0; i < 150; i++) { const c = await current(); if (c && c !== was && !(await page.evaluate(() => loretile.store.loading_QMARK_()))) return c; await sleep(100); }
    return null;
  };
  const shots = process.env.SHOTS;

  await graphs();
  const biz = await row('Бизнес');
  check(biz && biz.extend && biz.fork && biz.extendItem && biz.forkItem && !biz.dup,
    'an ontology with a published version: Extend and Fork icons beside Open, and in «⋯» (no «Дублировать…»): ' + JSON.stringify(biz));
  check(biz && biz.extendTip === 'Расширить — своя онтология поверх этой' && biz.forkTip === 'Скопировать — независимая копия, чтобы её менять',
    'each icon says what it does');
  const learning = await row('Обучение');
  check(learning && !learning.extend && !learning.extendItem && learning.fork && learning.forkItem,
    'an ontology with no published version: no Extend, Fork stays: ' + JSON.stringify(learning));
  const platform = await row('DATA');
  check(platform && !platform.extend && !platform.fork && platform.dup, 'a data graph keeps «Дублировать…» and no icons: ' + JSON.stringify(platform));

  // EXTEND from the row's icon
  const was = await current();
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')].find((e) => e.querySelector('.entity-title').textContent === 'Бизнес')
    .querySelector('.entity-actions > .extend-graph').click());
  await page.waitForSelector('.duplicate-form.extend-form');
  check(await page.$eval('.duplicate-name', (e) => e.value) === 'Бизнес — расширение' && /Расширить «Бизнес»/.test(await page.$eval('.duplicate-form h3', (e) => e.textContent)),
    'Extend asks a name, offered from the example\'s');
  await page.$eval('.duplicate-name', (e) => e.select()); await page.keyboard.press('Backspace');
  await page.type('.duplicate-name', 'Наш бизнес'); await sleep(200);
  check(/:nash-biznes$/.test(await page.$eval('.duplicate-id', (e) => e.value)), 'its URN offered from the name');
  // the include refused once: the form stays, says what happened, and «Create» includes into the ontology it made
  await page.evaluate(() => {
    const orig = window.fetch.bind(window);
    window.__includes = 0;
    window.fetch = (url, opts) => (String(url).endsWith('api/graph/include') && window.__includes++ === 0
      ? Promise.resolve(new Response('ДИСК ПОЛОН', { status: 500 })) : orig(url, opts));
  });
  await page.click('.duplicate-go');
  await page.waitForFunction(() => window.__includes === 1, { timeout: 15000 }); await sleep(400);
  const failed = await page.$eval('.duplicate-form', (e) => [(e.querySelector('.error-text') || {}).textContent || '', e.querySelector('.form-problem') !== null]).catch(() => ['(no form)', false]);
  check(/создана, но пока пуста/.test(failed[0]) && /ДИСК ПОЛОН/.test(failed[0]) && !failed[1], 'the include refused: the form stays and says so: ' + JSON.stringify(failed));
  await page.click('.duplicate-go');
  await page.waitForFunction(() => !document.querySelector('.duplicate-form'), { timeout: 15000 }).catch(() => {});
  check(await page.$('.duplicate-form') === null && await page.evaluate(() => window.__includes) === 2, '«Create» again: the include alone, tried again');
  const ext = await waitNew(was);
  let evs = '';
  for (let i = 0; i < 50 && !/:included-from/.test(evs); i++) { await sleep(200); evs = ext ? await app.events(ext) : ''; }
  check(ext && /:nash-biznes$/.test(ext) && /:ontology "ontology"/.test(evs), `a new ontology, opened (${ext})`);
  check(new RegExp(`:includes \\[[^\\]]*"${BIZ}:1\\.1\\.0"`).test(evs) && new RegExp(`:included-from \\{:graph "${BIZ}"`).test(evs),
    'it INCLUDES the example\'s published version, its declarations read-only in it');
  await sleep(800);
  check(await page.$('.app.read-only') === null && await page.$('.original-note') === null, 'ready to add types: not read-only');
  check(await page.evaluate(() => window.loretileAppend('{:ev/type :change :ops [[:node-set "Supplier" {:title "Поставщик" :status :accepted}]]}')) === null,
    'a type of its own is stored');
  evs = await app.events(ext);
  check(/"Supplier"/.test(evs) && /:included-from/.test(evs), 'beside the included ones');

  // the example opened: its note says where its ways on are, no button
  await graphs();
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')].find((e) => e.querySelector('.entity-title').textContent === 'Бизнес')
    .querySelector('.open-graph').click());
  await page.waitForFunction((g) => cljs.core.deref(loretile.store.current) === g && !loretile.store.loading_QMARK_(), { timeout: 30000 }, BIZ);
  await sleep(800);
  const note = await page.$eval('.original-note', (e) => e.textContent).catch(() => '');
  check(/^Это общая онтология: смотрите свободно\./.test(note) && /«Расширить…»/.test(note) && await page.$('.original-note button') === null,
    'the example\'s note: one line, no button: ' + note);
  await page.click('.graph-switch .graph-name'); await page.waitForSelector('.graph-menu');
  check(await page.$('.graph-menu .extend-graph-item svg') !== null && await page.$('.graph-menu .fork-graph-item svg') !== null,
    'the graph menu offers Extend… and Fork…, with their icons');
  if (shots) for (const [w, h] of [[1280, 800], [390, 844]]) {
    await page.setViewport({ width: w, height: h, deviceScaleFactor: 2 }); await sleep(500);
    if (!(await page.$('.graph-menu'))) { await page.click('.graph-switch .graph-name'); await sleep(300); }
    await page.screenshot({ path: `${shots}/graph-menu-${w}.png` });
  }
  await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 });
  if (!(await page.$('.graph-menu'))) { await page.click('.graph-switch .graph-name'); await sleep(300); }

  // FORK from the graph menu: an independent copy
  await page.click('.graph-menu .fork-graph-item');
  await page.waitForSelector('.duplicate-form:not(.extend-form)');
  check(/Скопировать «Бизнес» для изменений/.test(await page.$eval('.duplicate-form h3', (e) => e.textContent)), 'Fork asks a name');
  await page.$eval('.duplicate-name', (e) => e.select()); await page.keyboard.press('Backspace');
  await page.type('.duplicate-name', 'Бизнес по-нашему'); await sleep(200);
  const bizEvs = await app.events(BIZ);
  await page.click('.duplicate-go');
  const fork = await waitNew(BIZ);
  const forkEvs = fork ? await app.events(fork) : '';
  check(fork && fork !== ext && !new RegExp(`"${BIZ}:`).test(forkEvs) && !new RegExp(`:included-from \\{:graph "${BIZ}"`).test(forkEvs) && /"Process"/.test(forkEvs),
    `Fork: an independent copy, the declarations its own (${fork})`);
  check(await page.evaluate(() => window.loretileAppend('{:ev/type :change :ops [[:node-set "Process" {:title "Бизнес-процесс" :status :accepted}]]}')) === null
    && await app.events(BIZ) === bizEvs, 'what the example declared changes in the fork, the example unchanged');

  // the open row keeps Open; Archive is an icon
  await graphs();
  const mine = await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row.on')].map((r) => !!r.querySelector('.open-graph')));
  check(mine.length === 1 && mine[0], 'the open graph\'s row keeps «Открыть»');
  check((await row('Наш бизнес')).archiveIcon, 'Archive is an icon');

  if (shots) {
    for (const theme of ['light', 'dark']) {
      await page.evaluate((t) => localStorage.setItem('loretile-theme', t), theme);
      await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
      for (const [w, h] of [[1280, 800], [390, 844]]) {
        await page.setViewport({ width: w, height: h, deviceScaleFactor: 2 }); await sleep(600);
        await page.screenshot({ path: `${shots}/graphs-${theme}-${w}.png` });
        const r = await page.evaluateHandle(() => [...document.querySelectorAll('.graph-list .entity-row')].find((e) => e.querySelector('.entity-title').textContent === 'Бизнес'));
        await r.asElement().scrollIntoView();
        await r.asElement().screenshot({ path: `${shots}/row-${theme}-${w}.png` });
        const acts = await r.asElement().$('.entity-actions');
        await acts.screenshot({ path: `${shots}/icons-${theme}-${w}.png` });
      }
    }
  }

  await browser.close();
  await app.stop();
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
