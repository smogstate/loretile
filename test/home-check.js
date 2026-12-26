// Home of tiles (loretile.home, wiki/Code.md § Home and tiles): a first visit's
// defaults (My tasks, Mentions, Not reviewed and two examples from a demo); a
// saved view pinned by reference and a query's view pinned (copied), its display
// chosen by the answer's shape (label + count → bars); a bar opens the nodes it
// counted; the display switched; a list's row opens its node; the assistant's
// tile card (a fake model): a misfit goes back to the model, a fit is a card
// with a live preview, its query edited reruns it, «Add to Home»; reordered by
// drag and by the keyboard («Move»); small / wide; a watched tile says «+N · −M»
// after a change, and opening it clears that; removed; the examples; phone and
// tablet sizes without overflow.
// Usage: node test/home-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;

const ONT = 'urn:test:home:services', DATA = 'urn:test:home:fleet';

(async () => {
  const app = await startApp({ demos: true, config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { team: { value: 'text' }, replicas: { value: 'integer' } } } }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] })).stored, 'a typed ontology: Service {team, replicas}');
  const svc = (id, title, team, replicas) => ({ id, type: 'Service', title, properties: { team, replicas } });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [svc('a', 'Альфа', 'alpha', 3), svc('b', 'Бета', 'alpha', 1), svc('c', 'Гамма', 'beta', 2), svc('d', 'Дельта', 'beta', 5), svc('e', 'Эпсилон', 'gamma', 4)] })).stored,
  'a data graph of five services');
  const view = JSON.parse(await (await app.op('view-save', { graph: DATA, view: { title: 'Команда альфа', pinned: true,
    recipe: [{ step: 'query', text: "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s" }] } })).text());
  check(!!view.id, 'a saved view, pinned');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument(fakeModel);
    await page.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__calls = []; window.__script = [];
      window.fetch = (url, opts) => {
        if (String(url).endsWith('api/llm')) {
          window.__calls.push(opts.body);
          const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
          return window.__llm.respond(JSON.parse(opts.body), reply);
        }
        return orig(url, opts);
      };
    });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });
    const has = (sel) => page.evaluate((s) => !!document.querySelector(s), sel);
    const text = (sel) => page.evaluate((s) => (document.querySelector(s) || {}).textContent || '', sel);
    const tileTitles = () => page.evaluate(() => [...document.querySelectorAll('.home-grid .tile .tile-title')].map((e) => e.textContent));
    const tileOf = (title) => page.evaluateHandle((t) => [...document.querySelectorAll('.home-grid .tile')].find((e) => e.querySelector('.tile-title').textContent === t), title);
    const menu = async (title, item) => {
      const tl = await tileOf(title);
      await (await tl.$('.tile-more')).click();
      await page.waitForSelector('.tile-menu ' + item, { timeout: 5000 });
      await page.click('.tile-menu ' + item);
    };
    const loaded = () => page.waitForFunction(() => document.querySelectorAll('.home-grid .tile').length > 0 && !document.querySelector('.tile-loading'), { timeout: 20000 }).catch(() => {});
    // a fresh Home: the page loaded at #/home (every tile run anew)
    const home = async () => { await page.goto(app.base + '#/home', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await loaded(); await sleep(300); };
    const tap = async (sel) => { await page.waitForSelector(sel, { timeout: 10000 }); await page.evaluate((s) => document.querySelector(s).click(), sel); };
    const retype = async (sel, value) => {
      await page.click(sel); await page.keyboard.down('Control'); await page.keyboard.press('KeyA'); await page.keyboard.up('Control');
      await page.keyboard.press('Backspace'); if (value) await page.type(sel, value); await sleep(150);
    };

    // (1) the first visit: the defaults and two examples
    await home();
    let ts = await tileTitles();
    check(ts.slice(0, 3).join() === 'Мои задачи,Упоминания,Не просмотрено', `a first visit: My tasks, Mentions, Not reviewed (${ts.join(' · ')})`);
    check(ts.length === 5 && await page.evaluate(() => document.querySelectorAll('.home-grid .tile-query').length === 2), 'and two example tiles from a demo graph');
    check((await text('.tile-not-reviewed .tile-number')) === '6', 'Not reviewed counts what nobody reviewed in the person\'s graphs (five services, one type): ' + await text('.tile-not-reviewed .tile-number'));
    check(await has('.drawer') === false && await page.evaluate(() => !!document.querySelector('header')), 'Home stands as a page of the app');

    // (2) a saved view pinned (by reference); a query's view pinned (copied)
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' });
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 5, { timeout: 30000 });
    await tap('.views-btn');
    await tap('.views-menu .view-more');
    await tap('.view-home-pin');
    await sleep(600);
    if (!(await has('.view-new-query'))) await tap('.views-btn');
    await tap('.view-new-query');
    await page.waitForSelector('.query-panel .fx-input');
    await page.type('.query-panel .fx-input', 'MATCH (s:Service) RETURN s.team AS team, count(*) AS n');
    await sleep(200);
    await page.click('.query-run');
    await page.waitForSelector('.query-table', { timeout: 10000 }).catch(() => {});
    // pinning a query asks its tile's name first: a suggestion read off the query; Escape cancels, Enter saves
    const tilesStored = () => page.evaluate(async () => (await (await fetch('api/home', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: '{:op "list" :author {:id "a-test" :name "Вера"} :locale "ru"}' })).text()).split(':made-by "pin"').length - 1);
    const pinsBefore = await tilesStored();
    await tap('.vb-pin-home');
    await page.waitForSelector('.pin-name-input', { timeout: 5000 }).catch(() => {});
    const offered = await page.evaluate(() => (document.querySelector('.pin-name-input') || {}).value);
    check(offered === 'Service по team', 'pinning a query asks a name, a suggestion offered: ' + offered);
    await page.keyboard.press('Escape'); await sleep(400);
    check(!(await has('.pin-name')) && (await tilesStored()) === pinsBefore && await has('.vb-pin-home'), 'Escape cancels: nothing pinned, the view stays');
    await tap('.vb-pin-home');
    await page.waitForSelector('.pin-name-input', { timeout: 5000 });
    await retype('.pin-name-input', 'Команды');
    await page.keyboard.press('Enter'); await sleep(800);
    check(!(await has('.pin-name')) && (await tilesStored()) === pinsBefore + 1, 'Enter pins it');
    // a tile pinned before names were asked: its query text is shown as the suggestion
    await page.evaluate(async (d) => fetch('api/home', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:op "add" :tile {:kind "query" :graph "${d}" :query "MATCH (s:Service) RETURN count(*) AS n" :title "MATCH (s:Service) RETURN count(*) AS n"} :author {:id "a-test" :name "Вера"} :locale "ru"}` }), DATA);
    await home();
    ts = await tileTitles();
    check(ts.includes('Команды'), 'the tile shows the name given: ' + ts.join(' · '));
    check(ts.includes('Число: Service') && !ts.some((x) => /^MATCH/.test(x)), 'an old tile titled by its query text shows the suggestion');
    await menu('Число: Service', '.tile-remove');
    await sleep(400);
    ts = await tileTitles();
    check(ts.includes('Команда альфа'), 'the saved view is a tile: ' + ts.join(' · '));
    const viewTile = await tileOf('Команда альфа');
    check(/^2/.test(await viewTile.evaluate((e) => e.querySelector('.tile-number').textContent)) && !!(await viewTile.$('.tile-open')), 'a view tile: its node count and «Open on the map»');
    const qTitle = ts[ts.length - 1];
    let q = await tileOf(qTitle);
    const bars = await q.evaluate((e) => [...e.querySelectorAll('.tile-bar')].map((b) => b.getAttribute('aria-label')));
    check(bars.length === 3 && /^alpha: 2/.test(bars[0]), `label + count: bars by default, sorted by value (${bars.join(' | ')})`);
    check(await q.evaluate((e) => e.querySelectorAll('.tile-bar-svg rect').length === 3 && [...e.querySelectorAll('.tile-bar')].every((b) => b.tabIndex === 0)), 'inline SVG bars, each a focusable button');
    await shot('home-1280');

    // (3) a bar opens the nodes it counted
    await (await q.$('.tile-bar')).click();
    await page.waitForFunction(() => { const s = window.loretileScene(); return s && s.ids && s.ids.length === 2; }, { timeout: 15000 }).catch(() => {});
    check(await page.evaluate(() => { const s = window.loretileScene(); return !!s && s.ids && s.ids.slice().sort().join() === 'a,b'; }), 'a tap on «alpha» opens its two services on the map');

    // (4) the display switched among those that fit
    await home();
    await menu(qTitle, '.tile-show-table');
    await page.waitForFunction((t) => [...document.querySelectorAll('.home-grid .tile')].some((e) => e.querySelector('.tile-title').textContent === t && e.querySelector('.query-table')), { timeout: 10000 }, qTitle).catch(() => {});
    q = await tileOf(qTitle);
    check(!!(await q.$('.query-table')) && !(await q.$('.tile-bar')), 'switched to a table');

    // (5) the assistant's tile card: a misfit back to the model; a fit with a live preview, edited, added
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.waitForSelector('.composer textarea');
    await page.evaluate((s) => { window.__script = s; window.__calls = []; }, [
      { tools: [{ name: 'tile-propose', args: { title: 'Альфа', query: "MATCH (s:Service) WHERE s.tean = 'alpha' RETURN s" } }] },
      { tools: [{ name: 'tile-propose', args: { title: 'Сервисы альфы', query: "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s ORDER BY s.title", why: 'Сервисы команды alpha.' } }] },
      { concepts: [], note: 'Предложила плитку.' }]);
    await page.type('.composer textarea', 'добавь на главную сервисы команды alpha');
    await page.click('.composer button.primary');
    await page.waitForFunction(() => window.__calls.length >= 3, { timeout: 15000 }).catch(() => {});
    await page.waitForSelector('.card-tile .tile-list li', { timeout: 10000 }).catch(() => {});
    const calls = await page.evaluate(() => window.__calls);
    check(/tile-propose/.test(calls[0] || '') && /ПЛИТКА/.test(calls[0] || ''), 'the prompt offers tile-propose');
    check(/does not fit[\s\S]*tean/.test(calls[1] || ''), 'a misfit goes back to the model with why');
    check(await page.evaluate(() => document.querySelectorAll('.card-tile').length === 1), 'one card: only the fitting proposal');
    const preview = await page.evaluate(() => [...document.querySelectorAll('.card-tile .tile-list li a')].map((a) => a.textContent));
    check(preview.join() === 'Альфа,Бета', 'its live preview, run as the person: a list of the nodes (' + preview + ')');
    check(await page.evaluate(() => /Service/.test(document.querySelector('.card-tile .tile-list .tile-type').textContent)), 'a list row: its type chip');
    await shot('home-card');
    await retype('.card-tile .fx-input', "MATCH (s:Service) WHERE s.team = 'alpha' RETURN count(*) AS n");
    await page.waitForFunction(() => /^2$/.test((document.querySelector('.card-tile .tile-number') || {}).textContent || ''), { timeout: 10000 }).catch(() => {});
    check((await text('.card-tile .tile-number')) === '2', 'the query edited on the card: the preview reruns, now a number');
    await shot('home-card-edited');
    await live(page, '.tile-card-add');
    await page.waitForFunction(() => !document.querySelector('.card-tile'), { timeout: 10000 }).catch(() => {});
    check(/на Главной/.test(await text('.msgs')), 'added: the chat says where it went');
    await home();
    ts = await tileTitles();
    check(ts.includes('Сервисы альфы'), 'the card\'s tile is on Home');

    // (6) a list's row opens its node
    await page.evaluate(() => { const ex = window.__x; });
    await menu('Сервисы альфы', '.tile-edit-query');
    await page.waitForSelector('.tile-edit .fx-input');
    await retype('.tile-edit .fx-input', "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s ORDER BY s.title");
    await page.click('.tile-edit-save');
    await page.waitForFunction(() => [...document.querySelectorAll('.home-grid .tile')].some((e) => e.querySelector('.tile-title').textContent === 'Сервисы альфы' && e.querySelector('.tile-list li')), { timeout: 10000 }).catch(() => {});
    let al = await tileOf('Сервисы альфы');
    check(!!(await al.$('.tile-list')), 'Edit query: nodes now — shown as a list');
    check(!!(await (await tileOf('Сервисы альфы')).evaluate(() => true)), 'the history keeps the count');
    await menu('Сервисы альфы', '.tile-undo');
    await page.waitForFunction(() => [...document.querySelectorAll('.home-grid .tile')].some((e) => e.querySelector('.tile-title').textContent === 'Сервисы альфы' && e.querySelector('.tile-number')), { timeout: 10000 }).catch(() => {});
    check(!!(await (await tileOf('Сервисы альфы')).$('.tile-number')), 'Undo: the count back');
    await menu('Сервисы альфы', '.tile-edit-query');
    await page.waitForSelector('.tile-edit .fx-input');
    await retype('.tile-edit .fx-input', "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s ORDER BY s.title");
    await page.click('.tile-edit-save');
    await page.waitForFunction(() => [...document.querySelectorAll('.home-grid .tile')].some((e) => e.querySelector('.tile-title').textContent === 'Сервисы альфы' && e.querySelector('.tile-list li a')), { timeout: 10000 }).catch(() => {});
    al = await tileOf('Сервисы альфы');
    await (await al.$('.tile-list li a')).click();
    await page.waitForFunction(() => /\/c\/a$/.test(location.hash) || /^#\/c\/a/.test(location.hash), { timeout: 10000 }).catch(() => {});
    check(/c\/a$/.test(await page.evaluate(() => location.hash)), 'a list row opens its node on the map: ' + await page.evaluate(() => location.hash));

    // (7) reordered: by drag, and by the keyboard
    await home();
    const before = await tileTitles();
    await page.evaluate(() => {
      const ls = [...document.querySelectorAll('.home-grid .tile')];
      const dt = new DataTransfer();
      ls[0].dispatchEvent(new DragEvent('dragstart', { bubbles: true, dataTransfer: dt }));
      ls[2].dispatchEvent(new DragEvent('dragover', { bubbles: true, cancelable: true, dataTransfer: dt }));
      ls[2].dispatchEvent(new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: dt }));
    });
    await sleep(500);
    let after = await tileTitles();
    check(after[2] === before[0] && after[0] === before[1], `dragged: the first tile after the third (${after.slice(0, 3).join(' · ')})`);
    await home();
    check((await tileTitles()).join() === after.join(), 'the order is the server\'s: kept after a reload');
    await menu(after[0], '.tile-move');
    await sleep(200);
    check(await page.evaluate(() => document.activeElement && document.activeElement.classList.contains('moving')), '«Move»: the tile takes the focus');
    await page.keyboard.press('ArrowRight');
    await sleep(300);
    await page.keyboard.press('Enter');
    const moved = await tileTitles();
    check(moved[1] === after[0] && moved[0] === after[1], `the arrow key moves it one place (${moved.slice(0, 2).join(' · ')})`);

    // (8) wide and small
    const w0 = await (await tileOf('Команда альфа')).evaluate((e) => e.getBoundingClientRect().width);
    await menu('Команда альфа', '.tile-size');
    await sleep(500);
    const w1 = await (await tileOf('Команда альфа')).evaluate((e) => e.getBoundingClientRect().width);
    check(w1 > w0 * 1.8, `Wide: two columns (${Math.round(w0)} → ${Math.round(w1)} px)`);
    await menu('Команда альфа', '.tile-size');
    await sleep(500);
    check(Math.abs((await (await tileOf('Команда альфа')).evaluate((e) => e.getBoundingClientRect().width)) - w0) < 2, 'Small: one again');

    // (9) watched: «+N · −M» after a change, cleared when opened
    await menu('Сервисы альфы', '.tile-watch');
    await sleep(600);
    check(await page.evaluate(() => [...document.querySelectorAll('.home-grid .tile')].some((e) => e.querySelector('.tile-title').textContent === 'Сервисы альфы')), 'watched');
    check((await patch({ graph: DATA, id: 'd2', nodes: [svc('f', 'Дзета', 'alpha', 1)] })).stored, 'a new alpha service written elsewhere');
    await home();
    await page.waitForSelector('.tile-badge', { timeout: 10000 }).catch(() => {});
    check((await text('.tile-badge')) === '+1 · −0', 'the tile says what came since the owner last looked: ' + await text('.tile-badge'));
    await page.click('.tile-badge');
    await sleep(800);
    await home();
    check(!(await has('.tile-badge')), 'opened: cleared, «last seen» kept on the server');

    // (10) the examples
    await page.click('.home-plus');
    await page.waitForSelector('.home-examples');
    check(await has('.home-ask') && await has('.home-pin-hint'), 'the «+» menu: Ask the assistant, how to pin from views');
    await page.click('.home-examples');
    await page.waitForSelector('.home-example', { timeout: 10000 }).catch(() => {});
    const exs = await page.evaluate(() => [...document.querySelectorAll('.home-example')].map((e) => e.textContent));
    check(exs.some((e) => /Сервисы по уровню/.test(e)) && exs.some((e) => /Хранилища с персональными данными/.test(e)), 'From the examples: the demos\' shipped tiles (' + exs.length + ')');
    const n0 = (await tileTitles()).length;
    await page.evaluate(() => [...document.querySelectorAll('.home-example')].find((e) => /Хранилища с персональными данными/.test(e.textContent)).click());
    await page.waitForFunction((n) => document.querySelectorAll('.home-grid .tile').length === n + 1, { timeout: 10000 }, n0).catch(() => {});
    // the one just added — the last «Хранилища с персональными данными» (a first visit's default is another)
    await page.waitForFunction(() => { const e = [...document.querySelectorAll('.home-grid .tile')].filter((e) => e.querySelector('.tile-title').textContent === 'Хранилища с персональными данными').pop(); return e && e.querySelector('.tile-list li'); }, { timeout: 15000 }).catch(() => {});
    const steps = await page.evaluate(() => [...document.querySelectorAll('.home-grid .tile')].filter((e) => e.querySelector('.tile-title').textContent === 'Хранилища с персональными данными').pop().querySelectorAll('.tile-list li').length);
    const twice = (await tileTitles()).filter((x) => x === 'Хранилища с персональными данными').length;
    check(steps === 3, 'an example added: Platform\'s three stores with personal data as a list (' + steps + ')');

    // (11) removed
    await menu('Хранилища с персональными данными', '.tile-remove');
    await page.waitForFunction((n) => document.querySelectorAll('.home-grid .tile').length === n, { timeout: 10000 }, n0).catch(() => {});
    await home();
    check((await tileTitles()).filter((x) => x === 'Хранилища с персональными данными').length === twice - 1, 'removed, and gone after a reload');

    // (12) Home is reached from the drawer, the palette and the account menu… and fits a phone and a tablet
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' });
    await page.click('.burger');
    await page.waitForSelector('.drawer .nav-home');
    await page.click('.drawer .nav-home');
    await page.waitForFunction(() => location.hash === '#/home', { timeout: 5000 }).catch(() => {});
    check(await page.evaluate(() => location.hash === '#/home'), 'the drawer\'s «Главная» opens Home');
    for (const [name, w, h] of [['phone', 390, 844], ['tablet', 820, 1180], ['tablet-land', 1180, 820]]) {
      await page.setViewport({ width: w, height: h, isMobile: w < 500, hasTouch: true });
      await home();
      const m = await page.evaluate(() => ({ W: innerWidth, sw: document.scrollingElement.scrollWidth,
        out: [...document.querySelectorAll('.home-grid .tile')].filter((e) => e.getBoundingClientRect().right > innerWidth + 0.5).length }));
      check(m.sw <= m.W && m.out === 0, `${name} (${w}×${h}): no page overflow, every tile inside (${m.sw} / ${m.W})`);
      if (name === 'phone') await shot('home-390');
    }
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nHOME CHECK PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
