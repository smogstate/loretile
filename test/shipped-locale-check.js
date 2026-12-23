// Shipped content follows the app's language (Denis 2026-12-23: «Labels should
// follow the app's language»). A box seeds its demos in ONE locale
// ([:app :demos-locale]); each node, edge and declaration carries its words in the
// other languages (`:i18n`, a field's description per language — the builders'
// `localize`), and the app shows the reader's (profile/shown). Here: the demos
// seeded in ENGLISH, read in Russian — the popup's title and definition, the type
// badge, a field's label, a relation's words, the map's labels; then the graph
// duplicated and a title edited: the person's words are shown in every language,
// the definition they left keeps its translations.
// Usage: node test/shipped-locale-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true, env: { APP_DEMOS_LOCALE: 'en' } });
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear();
      localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.reload({ waitUntil: 'networkidle0' });
    check(await G.openDemo(page, app.base, /продакшен/), 'the platform demo opens (seeded in English)');
    await app.loaded(page);
    const stored = await page.evaluate(() => cljs.core.get_in(loretile.store.kg(), cljs.core.vector(cljs.core.keyword('concepts'), 'payment-service', cljs.core.keyword('title'))));
    check(stored === 'Payment service', 'the stored title is the English one: ' + stored);

    const popup = async (id) => {
      await page.goto(app.base + '#/c/' + id, { waitUntil: 'networkidle0' });
      await page.waitForSelector('.gpopup .panel-head', { timeout: 10000 }); await sleep(500);
      return page.$eval('.gpopup', (e) => e.innerText);
    };
    let p = await popup('payment-service');
    check(/Платёжный сервис/.test(p) && !/Payment service/.test(p), 'the popup\'s title in Russian');
    check(/Авторизует, списывает и возвращает платежи/.test(p), 'its definition in Russian');
    check(await page.$eval('.gpopup .node-type-badge', (e) => e.textContent) === 'Сервис', 'the type badge in Russian');
    check(/Язык/.test(p) && !/\bLanguage\b/.test(p), 'a field\'s label in Russian (its description per language)');
    check(/принимает запросы на/.test(p) && !/has endpoint/.test(p), 'a relation\'s words in Russian' + (/принимает запросы на/.test(p) ? '' : ': ' + p.replace(/\n/g, ' / ').slice(0, 900)));
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(800);
    const labels = await page.$$eval('svg.graph text.node-label', (ts) => ts.map((t) => t.textContent).join(' | '));
    check(/Команда платежей/.test(labels) && !/Payments team/.test(labels), 'the map\'s labels in Russian');

    // the same graph duplicated: its copy carries the translations; a title edited is the person's in every language
    check(await G.makeCopy(page, 'Моя платформа'), 'duplicated');
    p = await popup('payment-service');
    check(/Платёжный сервис/.test(p), 'the copy shows the Russian title too');
    await page.click('.gpopup .def-row .pt-edit'); await sleep(300);
    check(await page.$eval('.gpopup .form.edit input', (e) => e.value) === 'Платёжный сервис', 'the pencil offers the title as shown');
    await page.$eval('.gpopup .form.edit input', (e) => e.select());
    await page.keyboard.press('Backspace');
    await page.type('.gpopup .form.edit input', 'Касса');
    await page.click('.gpopup .form.edit button.primary');
    await sleep(1500);
    p = await page.$eval('.gpopup', (e) => e.innerText);
    check(/Касса/.test(p) && !/Платёжный сервис/.test(p), 'the edited title is shown');
    const log = await page.evaluate(() => loretileLog());
    const edit = (log.match(/\[:node-set "payment-service" \{[^\]]*Касса[^\]]*\]/g) || ['']).pop();
    check(/:title "Касса"/.test(edit) && !/:definition "Авторизует/.test(edit), 'only the title changes — the definition left as shown goes back as stored, not as its Russian: ' + edit.slice(0, 200));
    await page.evaluate(() => loretile.i18n.set_locale_BANG_(cljs.core.keyword('en'))); await sleep(600);
    p = await page.$eval('.gpopup', (e) => e.innerText);
    check(/Касса/.test(p), 'read in English: the person\'s title, not the shipped one');
    check(/Authorizes, captures and refunds card payments/i.test(p) || /card payments/.test(p), 'the definition they left keeps its English: ' + p.slice(0, 200).replace(/\n/g, ' / '));
    await page.evaluate(() => loretile.i18n.set_locale_BANG_(cljs.core.keyword('ru')));
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'all passed');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
