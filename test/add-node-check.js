// The add dialog asks for a type's REQUIRED fields (novice walk 2026-12-05: a
// «Сервис» was refused for the slug and tier the dialog never asked for). In the
// platform demo: choosing «Сервис» shows its required fields (inherited «tier»
// too, and «oncall», which Service narrows to required) with labels in words; Add with them empty writes nothing and names the
// first; a wrong value is said while typed and nothing is written; filled — ONE
// change with title + properties, and the new node's popup opens; a switch of
// type keeps a same-named value; a server-only refusal (the slug, the type's
// identity, taken) shows inside the dialog with the values kept; a type with no
// required field («Очередь») adds once its owner team is picked (a link rule's min).
// OWNED PARTS and REFERENCES (loretile.parts, 2026-12-23): a Service owns its
// Endpoints — «+ Добавить: Точка входа» sub-forms, added and removed, each judged
// in place (its name, its required method and path), the summary; its owner
// team is a reference (core/owned-by, min 1, max 1): a combobox searched with
// the keyboard, hidden at its max, «+ Создать: Команда» a sub-form inline — the
// node, its parts, the new team and every edge ONE change. In the new node's
// popup: a part's field edited, a part added (one change) and removed (guarded),
// the reference replaced by a pick. The read-only original shows parts and
// chips as text, no input. Phone and tablet: nothing runs off the screen.
// A part's field typed over with a value it does not take: nothing written, the
// field named — in the dialog and in the popup's «+ Добавить» — never the older
// value; a selection dragged out of the dialog keeps it open.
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
  // Service walks its form in a WIZARD (wizard-check); this check is the flat form's: «All on one page»
  const onePage = async () => { if (await page.$('.modal .wizard-flat')) { await page.click('.modal .wizard-flat'); await sleep(300); } };
  const add = async () => { await page.click('.modal button.primary'); await sleep(700); };
  const alert = () => page.$eval('.modal p.need-type', (e) => e.textContent).catch(() => null);
  // a reference picked with the keyboard: words typed, the first hit taken by Enter
  const pickRef = async (rel, words, root = '.modal') => {
    const sel = `${root} .refs-group[data-relation="${rel}"] .picker-input`;
    await page.$eval(sel, (e) => { e.scrollIntoView({ block: 'center' }); e.focus(); });
    await page.keyboard.type(words); await sleep(900);
    await page.keyboard.press('Enter'); await sleep(300);
  };
  const lastEvent = async () => { const ls = (await app.events(await gid())).trim().split('\n'); return ls[ls.length - 1]; };
  const shots = async (tag) => {
    if (tag === 'the parts') {
      // the open dialog as it is, at desktop, tablet and phone widths
      for (const w of [1280, 820, 390]) {
        await page.setViewport({ width: w, height: w < 500 ? 844 : (w < 1000 ? 1180 : 900), deviceScaleFactor: 1 }); await sleep(400);
        if (SHOTS) await page.screenshot({ path: `${SHOTS}/${w}-parts.png` });
        const over = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth
          || [...document.querySelectorAll('.modal .form *')].some((e) => { const r = e.getBoundingClientRect(); return r.width && r.right > window.innerWidth + 1; }));
        check(!over, `${tag} ${w}: nothing in the dialog runs off the screen`);
      }
      await page.setViewport({ width: 1280, height: 800, deviceScaleFactor: 1 }); await sleep(300);
      return;
    }
    if (!SHOTS) return;
    for (const [w, theme] of [[1280, 'light'], [1280, 'dark'], [390, 'light'], [390, 'dark']]) {
      await open(w, theme); await addDialog();
      await page.type('.modal input', 'Сервис отчётов');
      await page.select('.modal select.node-type', 'Service'); await sleep(300); await onePage();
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
  // --- the dialog: modal, named, the focus kept inside and given back ----------------------
  await page.focus('.rail .nav-add'); await page.keyboard.press('Enter'); await page.waitForSelector('.modal input');
  check(await page.evaluate(() => document.activeElement.tagName === 'INPUT'), 'the add dialog starts in the name');
  const held = await G.dialogHolds(page, '.rail .nav-add');
  check(held === '', 'the add dialog: modal, named, Tab stays in it, Escape closes it, the focus back on «+»' + (held && ' — ' + held));

  // a selection dragged backwards out of the box: its click falls on the shade — the dialog stays, what was typed too
  {
    await addDialog();
    await page.type('.modal input', 'Очень важный сервис');
    const at = await page.$eval('.modal input', (e) => { const r = e.getBoundingClientRect(); return { x: r.right - 20, y: r.top + r.height / 2 }; });
    await page.mouse.move(at.x, at.y); await page.mouse.down(); await page.mouse.move(at.x - 100, at.y, { steps: 4 }); await page.mouse.move(8, at.y, { steps: 6 }); await page.mouse.up(); await sleep(300);
    check(await page.$eval('.modal input', (e) => e.value).catch(() => null) === 'Очень важный сервис', 'a selection let go beside the box: the dialog stays, with what was typed');
    await page.mouse.click(8, 400); await sleep(300);
    check(await page.$('.modal') === null, 'a click that begins and ends beside it closes it');
  }

  // --- a type with required fields ---------------------------------------------------------
  await addDialog();
  await page.type('.modal input', 'Сервис отчётов');
  check((await fields()).length === 0, 'no type chosen: no fields');
  await page.select('.modal select.node-type', 'Service'); await sleep(300); await onePage();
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
  await page.keyboard.press('Tab'); await add();   // left empty again: missing still, never «wrong»
  check(/^Заполните: Дежурная смена, которую будят, Слаг, Насколько плох простой\.$/.test(await alert() || ''), 'a field left empty is to be filled, not corrected: ' + await alert());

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
  await page.select('.modal select.node-type', 'Service'); await sleep(300); await onePage();
  if (!await (await fieldEl('oncall')).evaluate((e) => e.value)) await typeIn('oncall', 'reports-primary');
  await pickRef('core/owned-by', 'витрин');
  check(/Команда витрины/.test(await page.$eval('.modal .refs-group .ref-chip', (e) => e.textContent).catch(() => '')), 'its owner team picked');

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
  check(/Добавлено: «Сервис отчётов»/.test(await page.$eval('.notice', (e) => e.textContent).catch(() => '')), 'the toast says it was added');

  // --- a type with none: as before --------------------------------------------------------------
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(400);
  await addDialog();
  await page.select('.modal select.node-type', 'Queue'); await sleep(300);
  check((await fields()).length === 0, 'Queue: no required fields, no form');
  await page.type('.modal input', 'Очередь отчётов');
  const b2 = await count();
  await add();
  check(await count() === b2 && /Принадлежит: Нужно не меньше 1, сейчас 0/.test(await alert() || ''), 'Queue without its owner team (min 1): nothing written, said: ' + await alert());
  check(await page.$('.modal .refs-group.has-problem') !== null, 'the reference marked in place');
  await pickRef('core/owned-by', 'исполн');
  await add();
  await page.waitForFunction(() => !document.querySelector('.modal'), { timeout: 10000 }).catch(() => {});
  check(await count() === b2 + 1, 'Queue adds as before');
  check(!/\/c\//.test(await page.evaluate(() => location.hash)), 'and stays on the map');

  // --- owned parts and references -------------------------------------------------------------
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(400);
  await addDialog();
  await page.type('.modal input', 'Сервис счетов');
  await page.select('.modal select.node-type', 'Service'); await sleep(300); await onePage();
  check(await page.$('.modal .parts-group[data-relation="has-endpoint"] .part-add') !== null, 'Service owns Endpoints: «+ Добавить: Точка входа»');
  check(await page.$('.modal .refs-group[data-relation="core/owned-by"] .picker-input[role="combobox"]') !== null, 'its owner a combobox');
  { const hs = await page.$$eval('.modal :is(.parts-group, .refs-group) > :is(legend, h4)', (es) => es.map((e) => e.firstChild.textContent.trim()));
    check(hs.length > 0 && hs.every((h) => h[0] === h[0].toLocaleUpperCase() && h[0] !== h[0].toLocaleLowerCase()), 'a relation\'s word heads its section with a capital: ' + hs.join(' | ')); }
  await typeIn('slug', 'billing-api'); await typeIn('oncall', 'billing-primary');
  await page.select(`.modal select#${await (await fieldEl('tier')).evaluate((e) => e.id)}`, 'standard'); await sleep(200);
  const parts = () => page.$$eval('.modal .parts-group .part-item', (xs) => xs.length);
  await page.click('.modal .part-add'); await sleep(200); await page.click('.modal .part-add'); await sleep(200);
  check(await parts() === 2, '+ adds a sub-form each time');
  check(await page.$$eval('.modal .part-item .field-name', (ls) => ls.map((l) => l.dataset.field).join()) === 'method,path,method,path', 'each the part type\'s required fields');
  await page.click('.modal .part-item:nth-of-type(2) .part-x'); await sleep(200);
  check(await parts() === 1, '× removes one');
  const b3 = await count();
  await add();
  check(await count() === b3, 'a part without its name and fields, no owner: nothing written');
  check(await page.$('.modal .part-item.has-problem') !== null && await page.$$eval('.modal .part-item .field-problem', (p) => p.length) === 2, 'the part marked in place, each field its words');
  const sum = await page.$eval('.modal .parts-summary', (e) => e.textContent).catch(() => '');
  check(/Точка входа — Дайте название/.test(sum) && /Принадлежит: Нужно не меньше 1/.test(sum), 'the summary names the part and the owner: ' + sum);
  check(await page.evaluate(() => document.activeElement && !!document.activeElement.closest('.part-item, .has-problem')), 'the first problem is focused');
  await page.type('.modal .part-item .part-title', 'Счёт');
  await page.select(`.modal select#${await (await fieldEl('method')).evaluate((e) => e.id)}`, 'GET');
  // the path typed right, then wrong: never the older one sent
  await typeIn('path', '/invoices'); await page.keyboard.press('Tab'); await sleep(200); await typeIn('path', 'invoices!'); await page.keyboard.press('Tab'); await sleep(200);
  const shownPath = await (await fieldEl('path')).evaluate((e) => e.value);
  await pickRef('core/owned-by', 'витрин'); await add();
  check(await count() === b3 && shownPath === 'invoices!' && /Точка входа[^·]* — [^·]*формат/i.test(await page.$eval('.modal .parts-summary', (e) => e.textContent).catch(() => '')),
    'a part\'s field typed over with a wrong value: nothing written, the field named: ' + await page.$eval('.modal .parts-summary', (e) => e.textContent).catch(() => '(no summary)'));
  if (await page.$('.modal .refs-group .ref-chip .chip-x')) { await page.click('.modal .refs-group .ref-chip .chip-x'); await sleep(200); }
  await typeIn('path', '/invoices'); await page.keyboard.press('Tab');
  // the owner: searched with the keyboard, ↓ ↑ Enter
  await page.$eval('.modal .refs-group .picker-input', (e) => e.focus());
  await page.keyboard.type('команд'); await sleep(900);
  const opts = await page.$$eval('.modal .picker-list [role="option"]', (os) => os.map((o) => o.textContent));
  check(opts.length >= 3 && opts.every((o) => /Команда$/.test(o)), 'the search finds teams only, each with its type: ' + JSON.stringify(opts));
  check(await page.$eval('.modal .picker-input', (e) => e.getAttribute('aria-expanded') === 'true' && !!e.getAttribute('aria-activedescendant')), 'aria: expanded, the active option named');
  await page.keyboard.press('ArrowDown'); await page.keyboard.press('ArrowDown'); await page.keyboard.press('ArrowUp'); await sleep(100);
  const second = await page.$eval('.modal .picker-opt.on .picker-title', (e) => e.textContent);
  await page.keyboard.press('Enter'); await sleep(300);
  check(await page.$eval('.modal .refs-group .ref-chip .chip-t', (e) => e.textContent) === second, 'Enter picks the option the arrows reached: ' + second);
  check(await page.$('.modal .refs-group .picker-input') === null, 'at its max (1) the picker is gone');
  await page.click('.modal .refs-group .ref-chip .chip-x'); await sleep(200);
  check(await page.$('.modal .refs-group .picker-input') !== null, 'the chip removed, the picker back');
  // a new team made inline
  await page.click('.modal .refs-group .ref-new'); await sleep(200);
  check(await page.$('.modal .refs-group .part-item[data-type="Team"]') !== null, '«+ Создать: Команда» opens its sub-form');
  await page.type('.modal .refs-group .part-item .part-title', 'Команда счетов');
  await shots('the parts');
  await add();
  await page.waitForFunction(() => !document.querySelector('.modal'), { timeout: 10000 }).catch(() => {});
  check(await count() === b3 + 1, 'ONE change stored');
  const one = await lastEvent();
  check(/\[:node-set "сервис-счетов" /.test(one) && /\[:node-set "сервис-счетов-счёт" \{[^\]]*:kind :Endpoint/.test(one)
    && /\[:node-set "сервис-счетов-команда-счетов" \{[^\]]*:kind :Team/.test(one)
    && /\[:edge-set "сервис-счетов" :has-endpoint "сервис-счетов-счёт"/.test(one) && /\[:edge-set "сервис-счетов" :core\/owned-by "сервис-счетов-команда-счетов"/.test(one),
    'the service, its endpoint, the new team and both edges in it');

  // --- the popup: parts listed and edited, added and removed; the reference replaced --------------
  await page.waitForSelector('.node-parts', { timeout: 10000 }).catch(() => {});
  const popParts = () => page.$$eval('.node-parts .parts-group .part-item', (xs) => xs.length);
  check(await popParts() === 1 && await page.$('.node-parts .part-item .fields-form input') !== null, 'the popup lists its part with its fields');
  const b4 = await count();
  const pathIn = await page.evaluateHandle(() => { const l = document.querySelector('.node-parts .part-item .field-name[data-field="path"]'); return document.getElementById(l.htmlFor); });
  await pathIn.evaluate((e) => { e.focus(); e.select(); }); await page.keyboard.type('/invoices/v2'); await page.keyboard.press('Enter'); await sleep(900);
  check(await count() === b4 + 1 && /\[:node-set "сервис-счетов-счёт" \{:properties \{"path" "\/invoices\/v2"\}\}\]/.test(await lastEvent()), 'a part\'s field edited in place: one node-set on the part');
  await page.click('.node-parts .part-add'); await sleep(200);
  await page.click('.node-parts .part-save'); await sleep(300);
  check(await count() === b4 + 1 && await page.$('.node-parts .part-new .part-item.has-problem') !== null, 'a new part short of its fields is not written, marked');
  await page.type('.node-parts .part-new .part-title', 'Акт');
  const pnew = (n) => page.evaluateHandle((n) => { const l = document.querySelector(`.node-parts .part-new .field-name[data-field="${n}"]`); return document.getElementById(l.htmlFor); }, n);
  await page.select(`#${await (await pnew('method')).evaluate((e) => e.id)}`, 'POST');
  const pathType = async (v) => { await (await pnew('path')).evaluate((e) => { e.focus(); e.select(); }); await page.keyboard.type(v); await page.keyboard.press('Tab'); await sleep(200); };
  await pathType('/old'); await pathType('acts!');
  await page.click('.node-parts .part-save'); await sleep(600);
  check(await count() === b4 + 1 && await page.$('.node-parts .part-new') !== null, 'typed over with a wrong value: not added — the older one is not either');
  await pathType('/acts');
  await page.click('.node-parts .part-save'); await sleep(900);
  const added = await lastEvent();
  check(await count() === b4 + 2 && await popParts() === 2 && /\[:node-set "сервис-счетов-акт"/.test(added) && /\[:edge-set "сервис-счетов" :has-endpoint "сервис-счетов-акт"/.test(added),
    'a part added in the popup: its node and its edge, one change');
  await page.$eval('.node-parts .part-item[data-type="Endpoint"] .chip-x', (x) => { x.scrollIntoView({ block: 'center' }); x.click(); });
  await sleep(6500);
  check(await count() === b4 + 3 && await popParts() === 1 && /:node-remove/.test(await lastEvent()), 'a part removed by its guarded ×');
  check(/Команда счетов/.test(await page.$eval('.node-parts .refs-group .ref-chip', (e) => e.textContent).catch(() => '')), 'the reference a chip');
  await pickRef('core/owned-by', 'витрин', '.node-parts');
  const swap = await lastEvent();
  check(await count() === b4 + 4 && /:edge-remove "сервис-счетов" :core\/owned-by "сервис-счетов-команда-счетов"/.test(swap) && /:edge-set "сервис-счетов" :core\/owned-by "team-shop"/.test(swap),
    'at a max of 1 a pick replaces it: one change');
  check(await page.$$eval('.rel-groups .rel-group.out .rel-group-label', (ls) => ls.every((l) => !/принимает запросы на|принадлежит/i.test(l.textContent))), 'the parts and references are not listed again as links');
  if (SHOTS) for (const w of [390, 820]) {
    await page.setViewport({ width: w, height: w < 500 ? 844 : 1180, deviceScaleFactor: 1 }); await sleep(400);
    await page.screenshot({ path: `${SHOTS}/${w}-popup-parts.png` });
  }

  // --- the ontology graph's own add dialog is unchanged ---------------------------------------
  await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
  await page.evaluate(() => [...document.querySelectorAll('.demo-row, .graph-row')].find((b) => /Онтология платформы/.test(b.textContent)).click());
  await app.loaded(page); await G.makeCopy(page);  // the original is read-only: its duplicate takes the add dialog
  await sleep(700);
  await addDialog();
  check(await page.$('.modal select.node-type') === null && (await fields()).length === 0, 'the ontology graph\'s dialog: no type select, no fields');
  await page.evaluate(() => document.querySelector('.modal').click()); await sleep(200);

  await shots('the dialog');

  // --- a reader of the original: parts and chips as text, no input ------------------------------------
  await page.setViewport({ width: 1280, height: 800, deviceScaleFactor: 1 });
  await G.openDemo(page, app.base, /продакшен/i); await app.loaded(page); await sleep(500);
  await page.goto(app.base + '#/c/checkout-api', { waitUntil: 'networkidle0' }); await sleep(800);
  check(await page.$$eval('.node-parts .parts-group .part-item', (xs) => xs.length) === 2 && await page.$('.node-parts .field-shown') !== null,
    'the read-only original lists checkout-api\'s two endpoints, their fields as text');
  check(await page.$$eval('.node-parts input, .node-parts select, .node-parts .part-add, .node-parts .chip-x', (xs) => xs.length) === 0, 'and no input, no add, no ×');
  check(/Команда платежей/.test(await page.$eval('.node-parts .refs-group .ref-chip', (e) => e.textContent).catch(() => '')), 'its owner a chip');
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/1280-popup-read-only.png` });


  await browser.close();
  await app.stop();
  console.log(failures ? 'ADD NODE CHECK FAILED' : 'ADD NODE CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
