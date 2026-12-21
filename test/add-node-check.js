// The add dialog asks for a type's REQUIRED fields (novice walk 2026-12-05: a
// «Сервис» was refused for the slug and tier the dialog never asked for). In the
// platform demo: choosing «Сервис» shows its required fields (inherited «tier»
// too, and «oncall», which Service narrows to required) with labels in words; Add with them empty writes nothing and names the
// first; a wrong value is said while typed and nothing is written; filled — ONE
// change with title + properties, and the new node's popup opens; a switch of
// type keeps a same-named value; a server-only refusal (the slug, the type's
// identity, taken) shows inside the dialog with the values kept; a type with no
// required field («Очередь») adds as before.
// Usage: node test/add-node-check.js (starts its server: test/lib/app.js);
// SHOTS=<dir> saves screenshots (1280 and 390, light and dark).
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;

(async () => {
  const app = await startApp({ demos: true });
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  const open = async (width, theme) => {
    await page.setViewport({ width, height: width < 500 ? 844 : 800, deviceScaleFactor: 1 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((theme) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      if (theme) localStorage.setItem('loretile-theme', theme);
      for (const k of ['tour', 'chat-tour', 'learn-tour', 'views-tour']) localStorage.setItem(`loretile-${k}-done`, '1');
    }, theme);
    await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await sleep(400);
    await page.evaluate(() => [...document.querySelectorAll('.demo-row')].find((b) => /продакшен/i.test((b.querySelector('b') || b).textContent)).click());
    await app.loaded(page); await G.makeCopy(page); await sleep(900);  // a demo opens read-only: this check edits its duplicate (2026-12-09)
  };
  const gid = () => page.evaluate(() => cljs.core.deref(loretile.store.current));
  const count = async () => ((await app.events(await gid())).match(/:ev\/type :change/g) || []).length;
  const addDialog = async () => { await page.evaluate(() => document.querySelector('.rail .nav-add').click()); await sleep(350); };
  const fields = () => page.$$eval('.modal .field-name', (ls) => ls.map((l) => [l.dataset.field, l.textContent.replace(/\s*\*$/, '').trim()]));
  const fieldEl = (n) => page.evaluateHandle((n) => { const l = document.querySelector(`.modal .field-name[data-field="${n}"]`); return l && document.getElementById(l.htmlFor); }, n);
  const typeIn = async (n, text) => {
    const el = await fieldEl(n);
    await el.evaluate((e) => { e.focus(); e.select && e.select(); });
    await page.keyboard.press('Backspace'); if (text) await page.keyboard.type(text);
    await sleep(250);
  };
  const add = async () => { await page.click('.modal button.primary'); await sleep(700); };
  const alert = () => page.$eval('.modal p.need-type', (e) => e.textContent).catch(() => null);
  const shots = async (tag) => {
    if (!SHOTS) return;
    for (const [w, theme] of [[1280, 'light'], [1280, 'dark'], [390, 'light'], [390, 'dark']]) {
      await open(w, theme); await addDialog();
      await page.type('.modal input', 'Сервис отчётов');
      await page.select('.modal select.node-type', 'Service'); await sleep(300);
      await page.screenshot({ path: `${SHOTS}/${w}-${theme}-empty.png` });
      await add(); await sleep(200);
      await page.screenshot({ path: `${SHOTS}/${w}-${theme}-missing.png` });
      await typeIn('slug', 'reports-api'); await typeIn('oncall', 'reports-primary');
      await page.select(`.modal select#${await (await fieldEl('tier')).evaluate((e) => e.id)}`, 'standard'); await sleep(300);
      await page.screenshot({ path: `${SHOTS}/${w}-${theme}-filled.png` });
      const over = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth
        || [...document.querySelectorAll('.modal .form *')].some((e) => { const r = e.getBoundingClientRect(); return r.width && r.right > window.innerWidth + 1; }));
      check(!over, `${tag} ${w} ${theme}: nothing in the dialog runs off the screen`);
    }
  };

  await open(1280);
  // --- a type with required fields ---------------------------------------------------------
  await addDialog();
  await page.type('.modal input', 'Сервис отчётов');
  check((await fields()).length === 0, 'no type chosen: no fields');
  await page.select('.modal select.node-type', 'Service'); await sleep(300);
  const fs = await fields();
  check(JSON.stringify(fs.map((f) => f[0]).sort()) === '["oncall","slug","tier"]', 'Service: its required fields only, the inherited «tier» and the narrowed «oncall» too: ' + JSON.stringify(fs));
  check(fs.some(([n, l]) => n === 'slug' && l === 'Слаг') && fs.some(([n, l]) => n === 'tier' && l === 'Насколько плох простой')
    && fs.some(([n, l]) => n === 'oncall' && l === 'Дежурная смена, которую будят'), 'labelled in words');
  check(await page.$$eval('.modal .field-info', (b) => b.length) >= 2, 'each with its ⓘ');
  check(await (await fieldEl('tier')).evaluate((e) => e.tagName === 'SELECT' && [...e.options].some((o) => o.textContent === 'Критичный')),
    'the enum is a select with labels');
  const before = await count();
  await add();
  check(await count() === before, '«Добавить сервис» with them empty writes nothing');
  check(/^Заполните: Дежурная смена, которую будят, Слаг, Насколько плох простой\.$/.test(await alert() || ''), 'the alert sums up what is missing, in words: ' + await alert());
  check(!/обязательное поле/.test(await alert() || '') && await page.$$eval('.modal .field-problem', (p) => p.some((e) => /обязательное поле/.test(e.textContent))),
    'each field\'s own message stays under it, never repeated in the alert');
  check(await page.evaluate(() => document.activeElement && document.activeElement.classList.contains('field-input')
    && document.querySelector(`.modal label[for="${document.activeElement.id}"]`).dataset.field === 'oncall'), 'and the first is focused');
  check(await page.$$eval('.modal .field-problem', (p) => p.length) === 3, 'every empty field marked');

  // a wrong value: said while typed, nothing written
  await typeIn('oncall', 'reports-primary');
  await typeIn('slug', 'Bad Slug');
  await sleep(300);
  check(/Формат/i.test(await page.$eval('.modal .field-why', (e) => e.textContent).catch(() => '')), 'a value off the pattern: the live message');
  await page.select(`.modal select#${await (await fieldEl('tier')).evaluate((e) => e.id)}`, 'standard'); await sleep(300);
  await add();
  check(await count() === before, 'Add with the wrong slug writes nothing');
  check(/^Исправьте: Слаг\.$/.test(await alert() || ''), 'and names it: ' + await alert());

  // a switch of type keeps the same-named value (tier is Operated's, Store's too)
  await page.select('.modal select.node-type', 'Store'); await sleep(300);
  check(JSON.stringify((await fields()).map((f) => f[0]).sort()) === '["engine","tier"]', 'Store: engine and tier');
  check(await (await fieldEl('tier')).evaluate((e) => e.value) === 'standard', 'the tier chosen for Service is kept');
  await page.select('.modal select.node-type', 'Service'); await sleep(300);
  if (!await (await fieldEl('oncall')).evaluate((e) => e.value)) await typeIn('oncall', 'reports-primary');

  // a server-only refusal: the slug is Service's identity, «checkout-api» is taken
  await typeIn('slug', 'checkout-api');
  await add(); await sleep(500);
  check(await count() === before, 'a taken slug is refused by the server');
  check(/«Сервис» с полем «Слаг» = checkout-api уже есть — «API оформления заказа»/.test(await page.$eval('.modal .error', (e) => e.textContent).catch(() => '')), 'the refusal shows inside the dialog, in words: ' + await page.$eval('.modal .error', (e) => e.textContent).catch(() => ''));
  check(await (await fieldEl('slug')).evaluate((e) => e.value) === 'checkout-api' && await (await fieldEl('tier')).evaluate((e) => e.value) === 'standard'
    && await page.$eval('.modal input', (e) => e.value) === 'Сервис отчётов', 'the typed values are kept');
  await page.evaluate(() => { const b = document.querySelector('.modal .error button:not(.retry)'); if (b) b.click(); });

  // filled: one change with title + properties, the popup opens
  await typeIn('slug', 'reports-api');
  await add();
  await page.waitForFunction(() => !document.querySelector('.modal'), { timeout: 10000 }).catch(() => {});
  check(await count() === before + 1, 'one change stored');
  const log = await app.events(await gid());
  check(/"reports-api"/.test(log) && /"tier" "standard"/.test(log) && /:title "Сервис отчётов"/.test(log)
    && /\[:node-set "сервис-отчётов" \{[^\]]*:properties \{[^}]*"slug" "reports-api"/.test(log), 'with the title and both properties in one node-set');
  check(/\/c\/%D1%81/.test(await page.evaluate(() => location.hash)) && await page.$('.node-props .fields-form') !== null, 'the new node\'s popup opens, its fields there');
  check(/Добавлено: «Сервис отчётов»/.test(await page.$eval('.snack', (e) => e.textContent).catch(() => '')), 'the toast says it was added');

  // --- a type with none: as before --------------------------------------------------------------
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(400);
  await addDialog();
  await page.select('.modal select.node-type', 'Queue'); await sleep(300);
  check((await fields()).length === 0, 'Queue: no required fields, no form');
  await page.type('.modal input', 'Очередь отчётов');
  const b2 = await count();
  await add();
  await page.waitForFunction(() => !document.querySelector('.modal'), { timeout: 10000 }).catch(() => {});
  check(await count() === b2 + 1, 'Queue adds as before');
  check(!/\/c\//.test(await page.evaluate(() => location.hash)), 'and stays on the map');

  // --- the ontology graph's own add dialog is unchanged ---------------------------------------
  await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
  await page.evaluate(() => [...document.querySelectorAll('.demo-row, .graph-row')].find((b) => /Онтология платформы/.test(b.textContent)).click());
  await app.loaded(page); await G.makeCopy(page);  // the original is read-only: its duplicate takes the add dialog
  await sleep(700);
  await addDialog();
  check(await page.$('.modal select.node-type') === null && (await fields()).length === 0, 'the ontology graph\'s dialog: no type select, no fields');
  await page.evaluate(() => document.querySelector('.modal').click()); await sleep(200);

  await shots('the dialog');

  await browser.close();
  await app.stop();
  console.log(failures ? 'ADD NODE CHECK FAILED' : 'ADD NODE CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
