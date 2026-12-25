// The «new graph» form as a novice meets it (the novice walk, 2026-12-05):
// a title, then WHAT the graph describes. «Свою онтологию» makes TWO graphs —
// the model (an ontology graph) and the data graph bound to it — and opens
// the model: Маша adds the types «Сервис» and «Человек» and the relation
// «владеет», follows the top bar's «Заполнить» to the data graph, adds «Иван»
// and «Сервис оплаты» and links them, without a reload; a type added to the
// model later reaches the data graph by itself. «Обучение» is one of the
// ready models: a graph on it. The palette shows what it FOUND before its commands (under
// «Действия») and Enter opens the first found; «Справка» — in the drawer and
// the palette — opens the guide course on its map.
// Usage: node test/new-graph-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 860 });
    await page.goto(BASE, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);

    const bar = () => page.evaluate(() => ({ title: (document.querySelector('.graph-name .graph-title') || {}).textContent,
      tag: (document.querySelector('.graph-name .kind-tag') || {}).textContent }));
    const registry = () => page.evaluate(() => localStorage.getItem('loretile-graphs') || '');
    const xy = (re) => page.evaluate((src) => {
      const n = [...document.querySelectorAll('svg.graph .node')].find((x) => new RegExp(src).test(x.textContent));
      if (!n) return null;
      const r = (n.querySelector('circle') || n.querySelector('rect') || n).getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2];
    }, re.source);
    const add = async (title, type) => {
      await page.click('.rail .nav-add'); await page.waitForSelector('.modal input');
      if (type) {
        const v = await page.$$eval('.modal select option', (os, t) => (os.find((o) => o.text === t) || {}).value, type);
        if (v) await page.select('.modal select', v);
      }
      await page.type('.modal input', title); await page.click('.modal button.primary'); await sleep(900);
    };
    const link = async (a, b) => {
      await page.click('.rail .nav-link'); await sleep(300);
      for (const re of [a, b]) { const p = await xy(re); await page.mouse.click(p[0], p[1]); await sleep(400); }
      await sleep(300);
    };

    // the form: a title, what it describes, the URN out of the way
    check(await page.$('.first-visit .new-graph-form') !== null, 'a first visit offers the «new graph» form');
    // a model the server holds is offered once its rows are here
    for (let i = 0; i < 40 && !(await page.$('input.new-graph-kind[value="urn:loretile:demo:platform-model"]')); i++) await sleep(150);
    const form = await page.$eval('.first-visit .new-graph-form', (f) => ({
      ph: f.querySelector('.new-graph-title').placeholder,
      kinds: [...f.querySelectorAll('input.new-graph-kind')].map((i) => i.value + (i.checked ? '*' : '')),
      text: f.textContent,
      urnHidden: !f.querySelector('.new-graph-more').open,
    }));
    check(/Системы нашей команды/.test(form.ph) && !/учебник/.test(form.ph), `the title's example is a team's systems (${form.ph})`);
    check(form.kinds[0] === 'model*' && form.kinds.includes('urn:loretile:demo:learning-model') && form.kinds.includes('urn:loretile:demo:platform-model')
          && !form.kinds.includes('learning'),
      `«Свою онтологию» chosen, «По готовой онтологии» per model the server holds — «Обучение» one of them, no «Учебный курс» (${form.kinds.join(' ')})`);
    check(/Что будете описывать\?/.test(form.text) && !/встроенная/.test(form.text), 'it asks what you will describe, in plain words');
    check(form.urnHidden, 'the URN waits under «Дополнительно»');
    // at 1280×800 the examples are on the first screen beside the form (novice walk 2026-12-11)
    await page.setViewport({ width: 1280, height: 800 }); await sleep(300);
    const fold = await page.evaluate(() => {
      const r = document.querySelector('.graph-list .entity-row.demo-graph'), f = document.querySelector('.first-visit .new-graph-create');
      return r && f && [Math.round(r.getBoundingClientRect().top), Math.round(f.getBoundingClientRect().bottom)];
    });
    check(fold && fold[0] < 700 && fold[1] < 800, `a first visit at 1280×800 sees the form and an example without scrolling (${fold})`);
    await page.setViewport({ width: 1280, height: 860 }); await sleep(200);

    // «Свою онтологию»: two graphs, the model open on its map
    await page.type('.first-visit .new-graph-title', 'Системы нашей команды');
    await page.click('.first-visit .new-graph-create'); await sleep(1500); await app.loaded(page);
    let b = await bar();
    check(b.title === 'Системы нашей команды — онтология' && b.tag === 'онтология' && await page.evaluate(() => location.hash.replace(/^#\/g\/[^/]+/, '#').replace(/^#$/, '#/')) === '#/',
      `the model opens on its map (${b.title} · ${b.tag})`);
    const reg = await registry();
    const oid = ((reg.match(/\{[^}]*Системы нашей команды — онтология[^}]*\}/) || [''])[0].match(/:id "([^"]+)"/) || [])[1];
    check(!!oid && new RegExp(`:id "urn:local:sistemy-nashey-komandy"[^}]*:ontology "${oid}"|:ontology "${oid}"[^}]*:id "urn:local:sistemy-nashey-komandy"`).test(reg),
      'and the data graph, under the URN from the title, bound to it');
    check(await page.$('.saving-sign') === null || (await sleep(1500), await page.$('.saving-sign') === null), 'nothing is left «saving…»');
    check(await page.$('.to-data') === null, 'no way to the data while the model has no type');
    // making the graphs is the app's own write: no «Изменено · Отменить» that undoes nothing (novice walk 2026-12-11)
    check(await page.$('.notice .notice-act') === null, 'no «Отменить» after making the graphs: ' + await page.$eval('.notice', (e) => e.textContent).catch(() => '—'));

    await add('Сервис'); await add('Человек');
    await link(/^Человек/, /^Сервис/);
    await page.type('.modal input', 'владеет'); await page.click('.modal button.primary'); await sleep(1200);
    check(/владеет/.test(await page.$eval('svg.graph', (e) => e.textContent)), 'the model: two types and «владеет» between them');
    const toData = await page.$eval('.to-data', (e) => e.textContent).catch(() => '');
    check(toData === 'Заполнить: Системы нашей команды →', `the top bar leads to the data graph (${toData})`);
    check(await page.$('.notice') !== null, 'the link\'s snack is up before switching graphs');
    await page.click('.to-data'); await sleep(1200); await app.loaded(page);
    check(await page.$('.notice') === null, 'and it does not follow into the data graph');
    b = await bar();
    check(b.title === 'Системы нашей команды' && b.tag === 'данные · Системы нашей команды — онтология', `the data graph on its model (${b.title} · ${b.tag})`);

    // the data: nodes of the model's types, linked by its relation
    await page.click('.rail .nav-add'); await page.waitForSelector('.modal select');
    const types = await page.$$eval('.modal select option', (os) => os.filter((o) => o.value).map((o) => o.text)); // the «Выберите тип…» placeholder has no value
    await page.click('.modal button:not(.primary)'); await sleep(200);
    check(types.join(',') === 'Сервис,Человек', `the add form offers the model's types (${types})`);
    await add('Иван', 'Человек'); await add('Сервис оплаты', 'Сервис');
    await link(/^Иван/, /^Сервис оплаты/);
    const rels = await page.$$eval('.modal button', (bs) => bs.map((x) => x.textContent));
    check(rels.includes('владеет'), `linking a person to a service offers «владеет» (${rels.join(', ')})`);
    await page.evaluate(() => [...document.querySelectorAll('.modal button')].find((x) => x.textContent === 'владеет').click());
    await sleep(1200);
    const log = await page.evaluate(() => loretileLog());
    check(/:edge-set "иван" :владеет "сервис-оплаты"/.test(log) && /:kind :человек/.test(log), 'Иван владеет «Сервис оплаты» — stored, no reload');
    // a data graph's popup offers no course words: «+ материал», «+ вопрос» (novice walk 2026-12-11)
    await page.evaluate(() => { location.hash = '#/c/' + encodeURIComponent('иван'); }); await sleep(900);
    const popup = await page.$eval('.panel', (e) => e.textContent).catch(() => '');
    check(/Иван/.test(popup) && !/материал|вопрос/i.test(popup) && await page.$('.panel .addbtn') === null,
      'the data node\'s popup has no «+ материал» or «+ вопрос»: ' + popup.slice(0, 160));
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(500);

    // the model grows: the data graph follows by itself
    await page.click('.graph-name'); await sleep(250);
    await page.evaluate(() => [...document.querySelectorAll('.graph-menu .graph-pick')].find((a) => /онтология/.test(a.textContent)).click());
    await sleep(900); await app.loaded(page);
    await add('Команда'); await sleep(800);
    await page.click('.to-data'); await sleep(1200); await app.loaded(page);
    await page.click('.rail .nav-add'); await page.waitForSelector('.modal select');
    const types2 = await page.$$eval('.modal select option', (os) => os.map((o) => o.text));
    await page.click('.modal button:not(.primary)'); await sleep(200);
    check(types2.includes('Команда'), `a type added to the model reaches the data graph (${types2})`);

    // the palette: found first, commands after under «Действия»; Enter opens the first found
    await add('Граф платежей', 'Сервис');
    await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(500);
    await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(300);
    await page.type('.cmd-input', 'граф'); await sleep(300);
    const pal = await page.$eval('.cmd-palette', (e) => [...e.querySelectorAll('.cmd-list li, .cmd-head')].map((l) => (l.classList.contains('cmd-head') ? '#' : '') + l.textContent));
    // the graph's node first; other found rows (the guide's «Запросы: как спросить граф») before the commands
    const acts = pal.indexOf('#Действия');
    check(/^Граф платежей/.test(pal[0]) && acts > 0 && pal.slice(acts + 1).some((r) => /Новый граф/.test(r)),
      `a node found leads, the commands follow under «Действия» (${pal.join(' | ')})`);
    await page.keyboard.press('Enter'); await sleep(600);
    check(/^#\/c\//.test(await page.evaluate(() => location.hash.replace(/^#\/g\/[^/]+/, '#').replace(/^#$/, '#/'))) && await page.$('.new-graph-form') === null, 'Enter opens the node, not «Новый граф»');

    // «Справка»: the guide COURSE as a learner takes it — its start page (novice walk
    // 2026-12-06: it dropped her into the author's map of the read-only original) —
    // from the palette and from the drawer
    await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(400);
    await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(300);
    await page.type('.cmd-input', 'справ'); await sleep(300);
    check(/Справка/.test(await page.$eval('.cmd-list li', (e) => e.textContent).catch(() => '')), 'the palette has «Справка»');
    await page.keyboard.press('Enter'); await sleep(1500); await app.loaded(page); await sleep(800);
    b = await bar();
    check(b.title === 'Руководства по Loretile' && await page.evaluate(() => cljs.core.deref(loretile.store.current)) === 'urn:loretile:demo:guide' && /^#\/learn\/loretile-guide$/.test(await page.evaluate(() => location.hash)) && await page.$('.learn .start') !== null,
      `it opens the team's guide course's start page (${b.title}, ${await page.evaluate(() => location.hash)})`);
    // the original's author map: nothing that can only fail, one way on — the person's copy
    await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(800);
    check(await page.$('.rail .nav-add') === null && await page.$('.rail .nav-course') === null && await page.$('.rail .nav-link') === null && await page.$('.tracker') === null,
      'the read-only original offers no add, link, course door or readiness tracker');
    check(/Сделать свой граф…/.test(await page.$eval('.original-note', (e) => e.textContent).catch(() => '')), 'it offers «Сделать свой граф…» instead');
    await page.goto(BASE + '#/course/new', { waitUntil: 'networkidle0' }); await sleep(500);
    check(await page.$('.course-summary') === null && await page.$('.panel .original-note') !== null, 'and no course composer, even by its address');
    await page.click('.burger'); await sleep(300);
    check(!/Новый курс/.test(await page.$eval('.drawer', (e) => e.textContent)), 'the drawer has no «Новый курс» there');
    await page.keyboard.press('Escape'); await page.evaluate(() => { const s = document.querySelector('.drawer-scrim'); if (s) s.click(); }); await sleep(200);
    // a refusal said on one graph is not carried to the next (it stayed red over her own graph)
    await page.evaluate(() => cljs.core.reset_BANG_(loretile.store.last_error, cljs.core.PersistentArrayMap.fromArray([cljs.core.keyword('error'), cljs.core.keyword('demo-read-only')], true)));
    await sleep(200);
    check(await page.$('div.error') !== null, '(a refusal on the original is shown)');
    await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(300);
    await page.click('.graph-name'); await sleep(250);
    await page.evaluate(() => [...document.querySelectorAll('.graph-menu .graph-pick')].find((a) => /^Системы нашей команды/.test(a.textContent)).click());
    await sleep(900); await app.loaded(page);
    check(await page.$('div.error') === null, 'and opening another graph clears it');
    await page.click('.burger'); await sleep(300);
    check(await page.$eval('.drawer .nav-help', (e) => e.textContent).catch(() => '') === 'Справка', 'the drawer has «Справка»');
    // the source offered to every user, as AGPL §13 asks of a network service (LICENSING.md)
    const src = await page.$eval('.drawer .source-link', (a) => [a.textContent, a.href, a.closest('.dmeta').textContent]).catch(() => null);
    check(src && src[0] === 'Исходный код' && src[1] === 'https://github.com/smogstate/loretile' && /AGPL-3\.0/.test(src[2]),
      'the drawer links the source and names the licence: ' + JSON.stringify(src));
    await page.click('.drawer .nav-help'); await sleep(1200); await app.loaded(page);
    check((await bar()).title === 'Руководства по Loretile' && /^#\/learn\/loretile-guide$/.test(await page.evaluate(() => location.hash)) && await page.$('.drawer') === null && await page.$('.learn') !== null, 'and it opens the guide course too');

    // «Обучение»: a graph on the Learning model, a ready model like any other
    await G.newGraph(page, BASE, 'Курс по SQL', 'learning'); await app.loaded(page); await sleep(500);
    b = await bar();
    check(b.title === 'Курс по SQL' && /Обучение/.test(b.tag) && /Курс по SQL"[^}]*:ontology "urn:loretile:demo:learning-model"/.test(await registry()),
      `«Обучение» makes a graph on the Learning model (${b.tag})`);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? 'NEW GRAPH CHECK FAILED' : 'NEW GRAPH CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
