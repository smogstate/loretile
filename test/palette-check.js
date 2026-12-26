// The palette's SUB-VIEWS (loretile.palette, ui/palette-view): a menu command
// «Label ›» opens a list of its own with its own filter; Enter runs a row or
// pushes the next view, ↑↓ and the mouse choose, Backspace on an empty filter
// and «‹» pop a level, Escape closes; the breadcrumb names the view. The graph
// switch («Open graph ›»), the saved views («Open view ›») and the language
// («Language ›») are sub-views. (The model view: model-command-check.)
// Usage: node test/palette-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const G = require('./lib/graphs');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:pal:services', DATA = 'urn:test:pal:fleet';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' }, nodes: [{ id: 'Service', title: 'Service' },
    // a type's declarations are no text of its own: found in words, never as code (2026-12-26)
    { id: 'Rule', title: 'Порог решения', properties: { identity: 'threshold_id', record: true, wizard: [{ name: 'main', fields: ['threshold_id', 'tier'] }],
      fields: { threshold_id: { value: 'text', required: true, description: 'Код порога. Его customer видит в письме.' },
        tier: { value: 'text', enum: ['gold', 'silver'], labels: { gold: { ru: 'Золотой', en: 'Golden' } } },
        place: { value: 'map', fields: { city: { value: 'text', description: 'Город' } } } } } },
    { id: 'currency', type: 'value-type', title: 'Валюта', properties: { base: 'text', enum: ['EUR', 'USD'] } },
    { id: 'Borrower', title: 'Заёмщик с длинным именем', properties: { Owner: 'Customer onboarding department, which answers for every borrower of the bank, its papers and its limits' } }] });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [{ id: 'p1', type: 'Service', title: 'Платёжный шлюз' }, { id: 'a', type: 'Service', title: 'Альфа' }] })).stored, 'two graphs');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument(fakeModel);
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);

    // a saved view to open, made by the chat's commands (no model call)
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
    const box = '.composer textarea';
    for (const cmd of ['/find Платёжный', '/save Платежи', '/home']) {
      await page.type(box, cmd); await sleep(150); await page.keyboard.press('Escape'); await page.keyboard.press('Enter'); await sleep(700);
    }
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(400);

    const current = () => page.evaluate(() => { try { return String(cljs.core.deref(loretile.store.current)); } catch (_) { return ''; } });
    // the palette is a dialog like the others: the focus kept inside, back where it was
    await page.focus('.burger');
    await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await page.waitForSelector('.cmd-input');
    const held = await G.dialogHolds(page, '.burger');
    check(held === '', 'the palette: modal, named, Tab stays in it, Escape closes it, the focus back where it was' + (held && ' — ' + held));

    const crumb = () => page.$eval('.cmd-sub .cmd-crumb', (e) => e.textContent).catch(() => null);
    const subRows = () => page.$$eval('.cmd-sub .cmd-list li', (ls) => ls.map((l) => ({ label: l.querySelector('.cmd-label').textContent, on: l.classList.contains('on'), sel: l.classList.contains('sel') })));
    const open = async () => { await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(200); };
    const enter = async (label) => {
      await open(); await page.type('.cmd-input', label); await sleep(200);
      const menu = await page.$$eval('.cmd-list li .cmd-label', (ls) => ls.map((l) => l.textContent));
      check(menu.includes(label + ' ›'), `the menu offers «${label} ›»: ` + menu.join(', '));
      // the row is a command after what the text found: pick it by its label
      const i = menu.indexOf(label + ' ›');
      for (let k = 0; k < i; k++) await page.keyboard.press('ArrowDown');
      await page.keyboard.press('Enter');
      for (let k = 0; k < 40 && !(await page.$('.cmd-sub .cmd-list li')); k++) await sleep(100);
    };

    // (1) «Open graph ›» pushes the graphs list, the open one marked
    await enter('Открыть граф');
    check(await crumb() === 'Открыть граф', 'the breadcrumb names the view: ' + await crumb());
    let rs = await subRows();
    check(rs.some((r) => r.label === 'Парк' && r.on) && rs.some((r) => r.label === 'Сервисы' && !r.on), 'the graphs, the open one marked: ' + JSON.stringify(rs));

    // (2) the filter narrows; Backspace clears it, then — on an empty filter — pops to the menu
    await page.type('.cmd-sub .cmd-input', 'серв'); await sleep(150);
    rs = await subRows();
    check(rs.length === 1 && rs[0].label === 'Сервисы', 'typing filters the sub-view: ' + rs.map((r) => r.label));
    for (let k = 0; k < 4; k++) await page.keyboard.press('Backspace');
    await sleep(150);
    check((await subRows()).length >= 2 && !!(await page.$('.cmd-sub')), 'Backspace edits the filter first, staying in the view');
    await page.keyboard.press('Backspace'); await sleep(200);
    check(!(await page.$('.cmd-sub')) && !!(await page.$('.cmd-palette .cmd-input')), 'Backspace on an empty filter pops back to the menu');
    await page.keyboard.press('Escape'); await sleep(200);
    check(!(await page.$('.cmd-scrim')), 'Escape closes the palette');

    // (3) arrows choose, Enter runs: the other graph opens
    await enter('Открыть граф');
    await sleep(800);   // the server's list arrives and may reorder the rows
    rs = await subRows();
    const target = rs.findIndex((r) => r.label === 'Сервисы');
    for (let k = 0; k < target; k++) await page.keyboard.press('ArrowDown');
    await sleep(150);
    check((await subRows())[target].sel, '↓ moves the selection ' + target + ' ' + JSON.stringify(await subRows()));
    await page.keyboard.press('Enter');
    await page.waitForFunction((o) => cljs.core.deref(loretile.store.current) === o, { timeout: 15000 }, ONT).catch(() => {});
    check(await current() === ONT, 'Enter opens the graph: ' + await current());
    await sleep(300);
    check(!(await page.$('.cmd-scrim')), 'and closes the palette');

    // (3b) an ontology's declarations in the palette: every row its name, a match in a field in words, never code
    {
      const found = async (q) => {
        await open(); await page.type('.cmd-input', q); await sleep(300);
        const rows = await page.$$eval('.cmd-list li', (ls) => ls.map((l) => {
          const n = l.querySelector('.cmd-label'), h = l.querySelector('.muted'), li = l.getBoundingClientRect();
          return { name: n.textContent, hint: h ? h.textContent.trim() : '', whole: n.clientWidth > 0 && n.scrollWidth <= n.clientWidth,
            inside: !h || h.getBoundingClientRect().right <= li.right, cut: !!h && h.scrollWidth > h.clientWidth && getComputedStyle(h).textOverflow === 'ellipsis' };
        }));
        await page.keyboard.press('Escape'); await sleep(150);
        return rows;
      };
      for (const width of [1280, 390]) {
        await page.setViewport({ width, height: 900 }); await sleep(300);
        const rs = await found('custo'), at = (n) => rs.find((r) => r.name === n) || {};
        check(at('Порог решения').hint === 'Поле: Threshold id' && /^Owner: Customer onboarding/.test(at('Заёмщик с длинным именем').hint),
          `${width} px: a match in a field's description is said in words, an ordinary property as it is: ` + JSON.stringify(rs));
        check(rs.length === 2 && rs.every((r) => r.whole && r.inside) && at('Заёмщик с длинным именем').cut, `${width} px: each row shows its whole name, a long hint is cut with an ellipsis`);
      }
      await page.setViewport({ width: 1280, height: 900 }); await sleep(300);
      const says = {};
      for (const q of ['threshold_id', 'золотой', 'silver', 'город', 'eur', 'wizard', 'record', 'main', 'required', '"']) says[q] = (await found(q)).map((r) => `${r.name} — ${r.hint}`).join('; ');
      check(says.threshold_id === 'Порог решения — Поле: Threshold id' && says['золотой'] === 'Порог решения — Поле: Tier' && says.silver === says['золотой']
        && says['город'] === 'Порог решения — Поле: Город' && says.eur === 'Валюта — допустимые значения: EUR, USD',
        'a field by its id, an allowed value by its label or itself, a nested field, a value type by its values: ' + JSON.stringify(says));
      check(['wizard', 'record', 'main', 'required', '"'].every((q) => says[q] === ''), 'the other declarations are not found as code');
      await page.click('.nav-filter'); await page.waitForSelector('.filter-key');
      const keys = await page.$$eval('.filter-key option', (os) => os.map((o) => o.value));
      check(keys.join() === 'Owner', 'nor does the map\'s filter offer them: ' + keys);
      await page.click('.nav-filter'); await sleep(150);

      // one filter for every graph: set on a data graph, it can be cleared on an ontology without properties of its own
      const bare = 'urn:test:pal:bare';
      await patch({ graph: bare, id: 'b1', create: { title: 'Голая', ontology: 'ontology' }, nodes: [{ id: 'Thing', title: 'Вещь', properties: { fields: { a: { value: 'text' } } } }] });
      const toBare = () => page.evaluate((b) => { location.hash = '#/g/' + encodeURIComponent(b); }, bare).then(() => page.waitForFunction((b) => cljs.core.deref(loretile.store.current) === b, {}, bare)).then(() => sleep(600));
      await toBare();
      check(!(await page.$('.nav-filter')), 'an ontology without properties of its own has no filter button');
      await page.evaluate(() => cljs.core.reset_BANG_(loretile.ui.prop_filter, cljs.core.PersistentArrayMap.fromArray([cljs.core.keyword('k'), 'path', cljs.core.keyword('v'), 'x'], true, false)));
      await page.waitForSelector('.nav-filter'); await page.click('.nav-filter');
      await page.waitForSelector('.filter-clear'); await page.click('.filter-clear'); await sleep(150);
      check(!(await page.$('.nav-filter')) || !(await page.$('.filter-clear')), 'but while a filter is on it can be cleared there');
      await page.evaluate((o) => { location.hash = '#/g/' + encodeURIComponent(o); }, ONT);
      await page.waitForFunction((o) => cljs.core.deref(loretile.store.current) === o, {}, ONT); await sleep(400);
    }

    // …and the mouse: back to Парк
    await enter('Открыть граф');
    const lis = await page.$$('.cmd-sub .cmd-list li');
    for (const li of lis) if ((await li.$eval('.cmd-label', (e) => e.textContent)) === 'Парк') { await li.click(); break; }
    await page.waitForFunction((d) => cljs.core.deref(loretile.store.current) === d, { timeout: 15000 }, DATA).catch(() => {});
    check(await current() === DATA, 'a click opens it too: ' + await current());
    await sleep(600);

    // (4) «Open view ›»: the saved views; a pick opens one
    await enter('Открыть вид');
    rs = await subRows();
    check(rs.map((r) => r.label).includes('Платежи'), 'the saved views: ' + rs.map((r) => r.label));
    await page.type('.cmd-sub .cmd-input', 'плат'); await sleep(150);
    await page.keyboard.press('Enter'); await sleep(900);
    const scene = await page.evaluate(() => window.loretileScene());
    check(scene && scene.saved && scene.saved.title === 'Платежи', 'Enter opens the view');

    // (5) «‹» pops a level too
    await enter('Язык');
    await page.click('.cmd-sub .cmd-back'); await sleep(200);
    check(!(await page.$('.cmd-sub')) && !!(await page.$('.cmd-palette')), '«‹» goes back to the menu');
    await page.keyboard.press('Escape'); await sleep(150);

    // (6) «Language ›»: a pick switches it
    await enter('Язык');
    rs = await subRows();
    check(rs.map((r) => r.label).join() === 'RU,DE,EN' && rs[0].on, 'the languages, the current one marked: ' + JSON.stringify(rs));
    await page.type('.cmd-sub .cmd-input', 'en'); await sleep(150);
    await page.keyboard.press('Enter'); await sleep(300);
    const loc = await page.evaluate(() => localStorage.getItem('loretile-locale'));
    check(/en/.test(String(loc)), 'English chosen: ' + loc);
    await open(); await page.type('.cmd-input', 'Language'); await sleep(200);
    check((await page.$$eval('.cmd-list li .cmd-label', (ls) => ls.map((l) => l.textContent))).includes('Language ›'), 'the menu speaks it');
    await page.keyboard.press('Escape');
  } finally {
    await browser.close();
    await app.stop();
  }

  // (7) «Act as ›» (wiki/Sign-In.md § 3c): only for a person with several roles; a pick acts as that one
  const app2 = await startApp({ config: ':auth {:trust-headers true}' });
  const browser2 = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const as = async (login, roles) => {
      const page = await (await browser2.createBrowserContext()).newPage();
      page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      await page.setExtraHTTPHeaders({ LORETILE_USER: login, LORETILE_ROLES: roles });
      await page.goto(app2.base, { waitUntil: 'networkidle0' });
      await page.evaluate(() => {
        localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      });
      await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);
      return page;
    };
    const menuOf = async (page, q) => {
      await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(200);
      await page.type('.cmd-input', q); await sleep(200);
      return page.$$eval('.cmd-list li .cmd-label', (ls) => ls.map((l) => l.textContent));
    };
    const one = await as('ivan@acme.com', 'clerk');
    check(!(await menuOf(one, 'Действовать')).includes('Действовать в роли ›'), 'one role: no «Act as ›»');
    const olga = await as('olga@acme.com', 'credit-officer, clerk');
    const m = await menuOf(olga, 'Действовать');
    check(m.includes('Действовать в роли ›'), '«Act as ›» for several roles: ' + m.join(', '));
    for (let k = 0; k < m.indexOf('Действовать в роли ›'); k++) await olga.keyboard.press('ArrowDown');
    await olga.keyboard.press('Enter');
    for (let k = 0; k < 40 && !(await olga.$('.cmd-sub .cmd-list li')); k++) await sleep(100);
    const rs = await olga.$$eval('.cmd-sub .cmd-list li', (ls) => ls.map((l) => (l.classList.contains('on') ? '*' : '') + l.querySelector('.cmd-label').textContent));
    check(rs.join('|') === '*Все мои роли|Credit officer|Clerk', 'All my roles, then each role, the active one marked: ' + rs.join('|'));
    await olga.type('.cmd-sub .cmd-input', 'clerk'); await sleep(200);
    await Promise.all([olga.waitForNavigation({ waitUntil: 'networkidle0' }).catch(() => {}), olga.keyboard.press('Enter')]);
    const acting = () => !!document.querySelector('.header-user .account-avatar.acting') && /«Clerk»/.test(document.querySelector('.header-user .account-btn').getAttribute('aria-label'));
    await olga.waitForFunction(acting, { timeout: 10000 }).catch(() => {});
    check(await olga.evaluate(acting), 'a pick acts as that role (the top bar\'s avatar agrees)');
  } finally {
    await browser2.close();
    await app2.stop();
  }
  console.log(failures ? 'PALETTE CHECK FAILED' : 'PALETTE CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
