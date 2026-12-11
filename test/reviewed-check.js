// Reviewed (loretile.review, wiki/Data-Model.md § Reviewed), as a person meets
// it: a graph filled through the patch API is all unreviewed — the Views
// drop-down says «Not reviewed (9)»; «Mark reviewed» in a topic's popup and in
// its node menu; the entry opens a view of the rest (a view step, savable);
// «Mark all N in this view reviewed», confirmed in place with the count — one
// change, the entry gone; Ctrl+Z takes it back; an edit by someone else
// (through the API) re-opens a topic.
// Usage: node test/reviewed-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp, appendEdn } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:reviewed:services', DATA = 'urn:test:reviewed:fleet';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', d: 'Дельта', e: 'Эпсилон', f: 'Фи', x: 'Икс', g: 'База заказов', h: 'База писем' };

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  const counts = () => app.op('review', { graph: DATA }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service' }, { id: 'Store', title: 'Store' }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }, { from: 'Service', relation: 'reads', to: 'Store', label: 'читает' }] })).stored,
  'an ontology: Service calls Service, Service reads Store');
  const calls = (from, to) => ({ from, relation: 'calls', to });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: ['a', 'b', 'c', 'd', 'e', 'f', 'x'].map((id) => ({ id, type: 'Service', title: T[id] })).concat([{ id: 'g', type: 'Store', title: T.g }, { id: 'h', type: 'Store', title: T.h }]),
    edges: [calls('a', 'b'), calls('b', 'c'), calls('c', 'd'), calls('d', 'e'), calls('a', 'f'), calls('f', 'e'), calls('a', 'x'), calls('x', 'e'),
            { from: 'a', relation: 'reads', to: 'g' }, { from: 'b', relation: 'reads', to: 'h' }] })).stored, 'a data graph of nine, written through the API');
  let c = await counts();
  check(c.topics === 9 && c.reviewed === 0, `what the API wrote is unreviewed: ${JSON.stringify(c)}`);

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    page.on('dialog', (d) => d.accept());
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 9, { timeout: 30000 });
    await sleep(2000);

    const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => null);
    const entry = async () => {
      if (!(await page.$('.views-dd[open]'))) { await page.click('.views-btn'); }
      await sleep(600);
      return text('.view-unreviewed');
    };
    const until = (f, ms = 10000) => page.waitForFunction(f, { timeout: ms }).then(() => true).catch(() => false);
    const countIs = async (n) => { for (let i = 0; i < 50; i++) { c = await counts(); if (c.reviewed === n) return true; await sleep(200); } return false; };

    check(/Не просмотрено \(9\)/.test(await entry() || ''), `the Views drop-down: «${await entry()}»`);

    // (1) one topic, from its popup
    await page.evaluate(() => { location.hash = '#/c/a'; });
    await page.waitForSelector('.review-row', { timeout: 10000 });
    check(/Ещё никто не просмотрел/.test(await text('.review-row')), `the popup: «${await text('.review-row')}»`);
    await page.click('.review-row .review-btn');
    check(await countIs(1), 'Mark reviewed in the popup: one reviewed on the server');
    // the person reviewing is «вами», never a device code; the day in the UI's language (novice walk 2026-12-11)
    check(await until(() => /Просмотрено вами, /.test((document.querySelector('.review-row') || {}).textContent)), `the popup says who — you: «${await text('.review-row')}»`);
    check(!/a-test|\d{4}-\d{2}-\d{2}/.test(await text('.review-row')) && new RegExp(String(new Date().getFullYear())).test(await text('.review-row')),
      `no device code, no ISO date: «${await text('.review-row')}»`);
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(500);

    // (2) another, from its node menu
    const bpos = await page.evaluate((t) => { const n = [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === t);
      const b = n.querySelector('.node-body').getBoundingClientRect(); return { x: b.x + b.width / 2, y: b.y + b.height / 2 }; }, T.b);
    await page.mouse.click(bpos.x, bpos.y, { button: 'right' });
    await page.waitForSelector('.node-menu .nm-review', { timeout: 3000 });
    check(/Отметить просмотренным/.test(await text('.node-menu .nm-review')), 'the node menu offers «Mark reviewed»');
    await page.click('.node-menu .nm-review');
    check(await countIs(2), 'Mark reviewed in the node menu: two on the server');

    // (3) the entry opens a view of the rest: a view step, savable
    check(await until(() => /Не просмотрено \(7\)/.test((document.querySelector('.view-unreviewed') || {}).textContent), 15000) || /\(7\)/.test(await entry() || ''),
      `the entry counts what is left: «${await text('.view-unreviewed')}»`);
    await page.click('.view-unreviewed');
    check(await until(() => { const s = window.loretileScene(); return s && s.ids && s.ids.length === 7 && document.querySelectorAll('svg.graph .node:not(.node-ghost)').length === 7; }, 15000),
      'a view of the seven not reviewed');
    let s = await page.evaluate(() => window.loretileScene());
    check(s.recipe.length === 1 && s.recipe[0].step === 'unreviewed' && !s.ids.includes('a') && !s.ids.includes('b'), `its recipe: ${JSON.stringify(s.recipe)}`);
    check(/непросмотренные/.test(await text('.vb-words')), `the bar: «${await text('.vb-words')}»`);
    await page.click('.vb-save'); await page.waitForSelector('.view-save input[name=title]');
    await page.$eval('.view-save input[name=title]', (i) => { i.value = 'Проверить'; });
    await page.click('.view-save button[type=submit]');
    check(await until(() => (window.loretileScene() || {}).saved && window.loretileScene().saved.title === 'Проверить'), 'saved like any view');

    // (4) all of the view at once, confirmed in place with the count
    check(/Отметить просмотренными все 7/.test(await text('.vb-review-all') || ''), `the bar offers «${await text('.vb-review-all')}»`);
    await page.click('.vb-review-all'); await sleep(200);
    check(/эти 7 и связи между ними \(\d+\)/.test(await text('.review-ask') || ''), `asked in place: «${await text('.review-ask')}»`);
    await page.click('.review-ask .review-yes');
    check(await countIs(9), 'all nine reviewed — one change');
    check(await until(() => !document.querySelector('.view-unreviewed'), 15000), 'nothing left: the entry is gone');

    // (5) undo takes the change back
    await page.evaluate(() => document.activeElement && document.activeElement.blur());
    await page.keyboard.down('Control'); await page.keyboard.press('KeyZ'); await page.keyboard.up('Control');
    check(await countIs(2), `Ctrl+Z: back to two reviewed (${JSON.stringify(c)})`);

    // (6) an edit by someone else re-opens a topic
    check((await patch({ graph: DATA, id: 'd2', nodes: [{ id: 'a', definition: 'Новое описание' }] })).stored, 'the API changes «Альфа»');
    check(await countIs(1), `edited by another, it is unreviewed again (${JSON.stringify(c)})`);
    const ev = await app.events(DATA);
    check(/:reviewed true/.test(ev), 'the marks are in the log as changes');

    // (7) reviewed by another, unnamed: «кто-то», never their device code (novice walk 2026-12-11)
    const w = await (await appendEdn(app.base, DATA, `{:after 0 :events [{:ev/id "rv-other" :ev/ns "${DATA}" :ev/actor "a-0ther99" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "c" {:reviewed true}]]}]}`)).text();
    check(!/:error/.test(w), 'another author marks «Гамма» reviewed: ' + w.slice(0, 120));
    await page.evaluate(() => { location.hash = '#/c/c'; });
    check(await until(() => /Просмотрено: кто-то, /.test((document.querySelector('.review-row') || {}).textContent), 20000),
      `another author, unnamed, is «кто-то»: «${await text('.review-row')}»`);
    check(!/a-0ther99/.test(await text('.review-row') || ''), 'and never by a code');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASSED');
  process.exit(failures ? 1 : 0);
})();
