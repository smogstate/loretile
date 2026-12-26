// Saved filters (wiki/Views.md § Filters, loretile.filters): under the map's
// Filter button, on a typed graph. A new filter written by hand: the text
// coloured as typed (a keyword, a field, a value), a name the ontology lacks
// underlined and said why — no Save then; a fitting one «fits the ontology»,
// «Show on the map» → a view of the matching nodes, Save → on the server under
// the ontology, listed, still there after a reload; a tap on it applies it;
// Edit changes its text in place; the assistant proposes one: a text the
// ontology does not answer comes back to the model with why and shows no
// card, a fitting one is a card the person saves; Delete. A demo ontology ships
// its own (kg/demo/<ontology>.filters.edn): the Platform demo lists them, and
// «Критичные» shows exactly its critical services and stores.
// Usage: node test/filters-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;

const ONT = 'urn:test:fx:services', DATA = 'urn:test:fx:fleet';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', d: 'Дельта', e: 'Эпсилон' };

(async () => {
  const app = await startApp({ demos: true, config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { team: { value: 'text' }, replicas: { value: 'integer' } } } }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] })).stored, 'a typed ontology: Service {team, replicas}');
  const svc = (id, team, replicas) => ({ id, type: 'Service', title: T[id], properties: { team, replicas } });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [svc('a', 'alpha', 3), svc('b', 'alpha', 1), svc('c', 'beta', 2), svc('d', 'beta', 5), svc('e', 'gamma', 4)],
    edges: [{ from: 'a', relation: 'calls', to: 'b' }, { from: 'b', relation: 'calls', to: 'c' }] })).stored, 'a data graph of five services');
  const stored = async () => JSON.parse(await (await app.op('filters', { graph: DATA })).text());

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message, (e.stack || '').split('\n').slice(0, 8).join(' | ')));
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
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 5, { timeout: 30000 });
    const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });
    const titles = () => page.evaluate(() => [...document.querySelectorAll('svg.graph .node:not(.node-ghost)')].map((n) => n.querySelector(':scope > title').textContent).sort());
    const drawn = (n) => page.waitForFunction((n) => { const s = window.loretileScene(); const k = document.querySelectorAll('svg.graph .node:not(.node-ghost)').length;
      return s && s.ids && s.ids.length === k && k === n; }, { timeout: 15000 }, n).catch(() => {});
    const has = (sel) => page.evaluate((s) => !!document.querySelector(s), sel);
    const text = (sel) => page.evaluate((s) => (document.querySelector(s) || {}).textContent || '', sel);
    const retype = async (sel, value) => {
      await page.click(sel); await page.keyboard.down('Control'); await page.keyboard.press('KeyA'); await page.keyboard.up('Control');
      await page.keyboard.press('Backspace'); if (value) await page.type(sel, value); await sleep(150);
    };

    // (1) the button, its panel: nothing saved yet
    await page.click('.nav-filter');
    await page.waitForSelector('.fx-panel');
    check(/Сохранённых фильтров пока нет/.test(await text('.fx-panel')), 'the Filter button opens the saved filters: none yet, how to make one');
    check(!(await has('.filter-quick')), 'the field filter is not the first thing shown');
    check(await has('.fx-new') && await has('.fx-by-field') && !(await has('.fx-clear')), 'with none saved: «New filter…» and «By field ›», no «Clear filter» (nothing on)');
    // «By field ›» reaches the field filter, «‹ Filters» comes back
    await page.click('.fx-by-field');
    await page.waitForSelector('.filter-quick .filter-key');
    check(!(await has('.fx-panel')), '«By field ›» opens the field filter as a level of its own');
    await page.click('.fx-back');
    await page.waitForSelector('.fx-panel');
    check(!(await has('.filter-quick')), '«‹ Filters» goes back to the list');

    // (2) written by hand: coloured as typed; a name the ontology lacks is underlined and said why
    await page.click('.fx-new');
    await page.waitForSelector('.fx-input');
    await page.type('.fx-input', 'type = Service and tean = "alpha"');
    await sleep(200);
    const kinds = await page.evaluate(() => [...document.querySelectorAll('.fx-shadow span')].map((s) => s.className.replace('fx-', '')).filter((c) => c !== 'space'));
    check(kinds.slice(0, 7).join() === 'builtin,op,label,kw,unknown,op,str', `coloured by kind as typed (${kinds.join()})`);
    check(/нет поля «tean»/.test(await text('.fx-problems')), 'the name the ontology lacks is said why: ' + (await text('.fx-problems')).slice(0, 80));
    await page.type('.fx-title', 'Команда альфа');
    check(!(await has('.fx-save')) && !(await has('.fx-apply')), 'a filter the ontology does not answer: no Save, no Show (absence, not disabled)');
    await shot('filter-error');

    // (3) fixed: it fits; shown on the map; saved under the ontology
    await retype('.fx-input', 'type = Service and team = "alpha" and replicas >= 1');
    check(/Подходит к онтологии/.test(await text('.fx-ok')), 'a fitting filter: «fits the ontology»');
    check(!(await has('.fx-unknown')) && (await has('.fx-field')) && (await has('.fx-num')), 'no underline; a field and a number coloured');
    await page.click('.fx-apply');
    await drawn(2);
    check((await titles()).join() === [T.a, T.b].join(), `«Show on the map» → a view of the matching nodes (${await titles()})`);
    check(/фильтр/.test(await text('.vb-words')), 'the view bar names the step: ' + await text('.vb-words'));
    await shot('filter-applied');
    await live(page, '.fx-save');
    await page.waitForSelector('.fx-item');
    let fs = await stored();
    check(fs.length === 1 && fs[0].title === 'Команда альфа' && fs[0].scope === ONT && fs[0].owner === 'Вера', 'saved on the server under the ontology, its owner the Settings name');
    check(/Команда альфа/.test(await text('.fx-list')) && /team = "alpha"/.test(await text('.fx-list .fx-text')), 'listed with its text');

    // (4) after a reload still there; a tap applies it
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 1, { timeout: 30000 });
    if (await page.evaluate(() => !!window.loretileScene())) await page.evaluate(() => { window.loretileSceneStep('{:step "all"}'); });
    await page.click('.nav-filter');
    await page.waitForSelector('.fx-item .fx-name');
    check(!(await has('.filter-quick')), 'the button lists the saved filters first');
    await page.click('.fx-item .fx-name');
    await drawn(2);
    check((await titles()).join() === [T.a, T.b].join(), 'after a reload the filter is listed; a tap shows it on the map');
    await page.waitForSelector('.fx-item.on');
    check(/Команда альфа/.test(await text('.fx-item.on .fx-name')) && await has('.nav-filter.on'), 'the filter on is marked in the list, the button lit');
    // «Clear filter»: the map whole again
    await page.click('.fx-clear');
    await drawn(5);
    check((await titles()).length === 5 && !(await has('.fx-item.on')) && !(await has('.fx-clear')), '«Clear filter» takes it off: all five again, nothing marked');
    await page.click('.fx-item .fx-name');
    await drawn(2);

    // (5) edited in place
    await page.click('.fx-item .fx-edit');
    await page.waitForSelector('.fx-item .fx-input');
    await retype('.fx-item .fx-input', 'replicas > 2');
    await live(page, '.fx-item .fx-save');
    await page.waitForFunction(() => /replicas > 2/.test((document.querySelector('.fx-list .fx-text') || {}).textContent || ''), { timeout: 10000 }).catch(() => {});
    fs = await stored();
    check(fs.length === 1 && fs[0].text === 'replicas > 2', 'Edit changes its text in place');

    // (6) the assistant proposes one: a misfit comes back to the model, a fit is a card
    await page.click('.nav-filter');
    await page.evaluate((s) => { window.__script = s; window.__calls = []; }, [
      { tools: [{ name: 'filter-propose', args: { title: 'Бета', text: 'team = beta and replica > 1' } }] },
      { tools: [{ name: 'filter-propose', args: { title: 'Бета', text: 'team = "beta" and replicas > 1', why: 'Сервисы команды beta с несколькими копиями.' } }] },
      { concepts: [], note: 'Предложила фильтр.' }]);
    await page.type('.composer textarea', 'сделай фильтр: сервисы beta с несколькими копиями');
    await page.click('.composer button.primary');
    await page.waitForFunction(() => window.__calls.length >= 3, { timeout: 15000 }).catch(() => {});
    await sleep(1200);
    const calls = await page.evaluate(() => window.__calls);
    check(/filter-propose/.test(calls[0]) && /ФИЛЬТР/.test(calls[0]), 'the prompt teaches the filter language and offers filter-propose');
    check(/does not fit the ontology[\s\S]*no field «replica»/.test(calls[1] || ''), 'a misfit goes back to the model with why');
    check(await page.evaluate(() => document.querySelectorAll('.card-filter').length === 1), 'one card: only the fitting proposal');
    check(/Сервисы команды beta/.test(await text('.card-filter')) && /replicas > 1/.test(await text('.card-filter .fx-shadow')), 'the card: why, and the text coloured in its editor');
    await shot('filter-card');
    await live(page, '.card-filter .fx-save');
    await page.waitForFunction(() => !document.querySelector('.card-filter'), { timeout: 10000 }).catch(() => {});
    fs = await stored();
    check(fs.map((f) => f.title).sort().join() === 'Бета,Команда альфа', 'saved from the card: both filters on the server');
    check(/Фильтр «Бета» сохранён/.test(await text('.msgs')), 'the chat says where it went');

    // (6b) the panel's layout at desktop, tablet (dark, DPR 2, touch) and phone: nothing
    // spills out of it, a title is one line, the actions are labelled icons (44 px on
    // touch), no underlined links; one tap applies, a second takes it off; delete asks
    // inside the row
    const LONG = 'Заёмщики под наблюдением';
    check((await app.op('filter-save', { graph: DATA, filter: { title: LONG,
      text: 'team = "alpha" or team = "beta" or team = "gamma" or replicas >= 4 and replicas <= 100 and title STARTS WITH "А"' } })).ok, 'a third filter with a long text');
    const measure = () => page.evaluate(() => {
      const cardEl = document.querySelector('.filter-card'), card = cardEl.getBoundingClientRect();
      const name = (e) => (e.className && e.className.baseVal !== undefined ? e.className.baseVal : e.className) || e.tagName;
      const out = [...cardEl.querySelectorAll('*')].filter((e) => { const r = e.getBoundingClientRect();
        return r.width > 0 && (r.left < card.left - 0.5 || r.right > card.right + 0.5); }).map(name);
      const lines = (e) => { const rg = document.createRange(); rg.selectNodeContents(e);
        return new Set([...rg.getClientRects()].filter((r) => r.width > 0).map((r) => Math.round(r.top))).size; };
      return { out, hscroll: cardEl.scrollWidth > cardEl.clientWidth + 1,
        inView: card.left >= 0 && card.right <= innerWidth + 0.5 && card.top >= 0 && card.bottom <= innerHeight + 0.5,
        titles: [...cardEl.querySelectorAll('.fx-item .fx-name')].map((e) => ({ t: e.textContent, lines: lines(e) })),
        acts: [...cardEl.querySelectorAll('.fx-acts button, .fx-actions button')].map((b) => { const r = b.getBoundingClientRect();
          return { label: b.getAttribute('aria-label'), w: r.width, h: r.height }; }),
        underlined: [...cardEl.querySelectorAll('button, a')].filter((b) => getComputedStyle(b).textDecorationLine.includes('underline')).map(name),
        coarse: matchMedia('(pointer: coarse)').matches };
    });
    const inside = (sel) => page.evaluate((s) => { const c = document.querySelector('.filter-card').getBoundingClientRect(); const e = document.querySelector(s);
      return !!e && [e, ...e.querySelectorAll('*')].every((x) => { const r = x.getBoundingClientRect(); return r.left >= c.left - 0.5 && r.right <= c.right + 0.5; }); }, sel);
    const itemOf = (title) => page.evaluate((t) => [...document.querySelectorAll('.fx-item')].findIndex((li) => (li.querySelector('.fx-name') || {}).textContent === t) + 1, title);
    for (const [label, vp, dark] of [['desktop-1280', { width: 1280, height: 900 }],
      ['tablet-600', { width: 600, height: 1000, deviceScaleFactor: 2, hasTouch: true, isMobile: true }, true],
      ['phone-390', { width: 390, height: 844, deviceScaleFactor: 2, hasTouch: true, isMobile: true }]]) {
      await page.setViewport(vp);
      await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: dark ? 'dark' : 'light' }]);
      await page.goto(app.base + '#/', { waitUntil: 'networkidle0' });
      await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 1, { timeout: 30000 });
      await page.click('.nav-filter');
      await page.waitForFunction((n) => document.querySelectorAll('.fx-item .fx-name').length === n, { timeout: 10000 }, 3).catch(() => {});
      const i = await itemOf(LONG);
      await page.click(`.fx-item:nth-child(${i}) .fx-name`);
      await page.waitForSelector('.fx-item.on', { timeout: 10000 }).catch(() => {});
      await sleep(300);
      const m = await measure();
      await shot(`panel-${label}`);
      check(m.out.length === 0 && !m.hscroll && m.inView, `${label}: nothing spills out of the panel, the panel in the viewport (${m.out.slice(0, 5).join(' · ') || 'ok'})`);
      check(m.titles.length === 3 && m.titles.every((x) => x.t.length >= 40 || x.lines === 1), `${label}: each title on one line (${m.titles.map((x) => x.lines).join(',')})`);
      check(m.acts.length >= 7 && m.acts.every((a) => a.label), `${label}: every action an icon button with an aria-label (${m.acts.length})`);
      if (vp.hasTouch) check(m.coarse && m.acts.every((a) => a.w >= 44 && a.h >= 44), `${label}: touch targets ≥ 44 px (${m.acts.map((a) => Math.round(Math.min(a.w, a.h))).join(',')})`);
      check(m.underlined.length === 0, `${label}: no underlined links in the panel (${m.underlined.join(' · ')})`);
      check(/Применён/.test(await text('.fx-item.on')) && await page.evaluate(() => document.querySelector('.fx-item.on .fx-pick').getAttribute('aria-pressed') === 'true'),
        `${label}: the applied one says so in words and aria-pressed, not by colour alone`);
      await page.click(`.fx-item:nth-child(${i}) .fx-name`);
      await page.waitForFunction(() => !document.querySelector('.fx-item.on'), { timeout: 10000 }).catch(() => {});
      check(!(await has('.fx-item.on')), `${label}: a second tap on the applied one takes it off`);
      await page.click(`.fx-item:nth-child(${i}) .fx-pin-home`);
      await page.waitForSelector('.fx-item .pin-name-input', { timeout: 5000 }).catch(() => {});
      check(await page.evaluate((t) => (document.querySelector('.fx-item .pin-name-input') || {}).value === t, LONG) && await inside('.fx-item .pin-name'),
        `${label}: the pin icon asks the tile's name inside the row`);
      await page.keyboard.press('Escape'); await sleep(150);
      await page.click(`.fx-item:nth-child(${i}) .fx-delete`);
      await page.waitForSelector('.fx-confirm', { timeout: 5000 }).catch(() => {});
      await shot(`confirm-${label}`);
      check(/Удалить этот фильтр\?/.test(await text('.fx-confirm')) && await inside('.fx-confirm') && !(await measure()).hscroll,
        `${label}: delete asks inside the row, the question within the panel`);
      if (label !== 'phone-390') { await page.click('.fx-confirm .fx-delete-no'); await sleep(150); check(!(await has('.fx-confirm')) && (await stored()).length === 3, `${label}: Cancel keeps it`); }
      else {
        await live(page, '.fx-confirm .fx-delete-yes');
        await page.waitForFunction(() => document.querySelectorAll('.fx-item').length === 2, { timeout: 10000 }).catch(() => {});
        check((await stored()).length === 2, `${label}: Delete removes it`);
      }
    }
    await page.setViewport({ width: 1280, height: 900 });
    await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'light' }]);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 1, { timeout: 30000 });

    // (7) delete
    await page.click('.nav-filter');
    await page.waitForSelector('.fx-item .fx-delete');
    await page.click('.fx-item .fx-delete');
    await page.waitForSelector('.fx-item .fx-delete-yes');
    check((await stored()).length === 2, 'Delete asks first: nothing removed yet');
    await live(page, '.fx-item .fx-delete-yes');
    await page.waitForFunction(() => document.querySelectorAll('.fx-item').length === 1, { timeout: 10000 }).catch(() => {});
    check((await stored()).length === 1, 'Delete removes it from the server');

    // (8) a demo ontology ships its own: the Platform demo lists them, «Критичные» shows the ten critical ones
    const PLAT = 'urn:loretile:demo:platform', PM = 'urn:loretile:demo:platform-model';
    await page.evaluate((d, o) => {
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Платформа" :ontology "${o}" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`); sessionStorage.clear();
    }, PLAT, PM);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 20, { timeout: 30000 }).catch(() => {});
    await page.click('.nav-filter');
    await page.waitForSelector('.fx-item .fx-name', { timeout: 10000 }).catch(() => {});
    const names = await page.evaluate(() => [...document.querySelectorAll('.fx-item .fx-name')].map((e) => e.textContent.trim()));
    check(['Критичные', 'Экспериментальные сервисы', 'Хранят персональные данные', 'SLO ниже 99,9 %', 'Работают в US East'].every((n) => names.includes(n)),
      `the Platform demo lists the filters its ontology ships with (${names.join(' · ')})`);
    await page.evaluate(() => [...document.querySelectorAll('.fx-item .fx-name')].find((e) => e.textContent.trim() === 'Критичные').click());
    await drawn(10);
    const crit = await titles();
    check(crit.length === 10 && crit.includes('Входной шлюз') && crit.includes('База платежей') && !crit.includes('Рекомендации'),
      `«Критичные» on the map: the seven critical services and three critical stores (${crit.length})`);

    // (9) leaving a filter puts the map back as it was (Denis on a tablet, 2026-12-24: «after a
    // filter is applied and disabled, all nodes are in one dot and nothing works»): the map kept
    // the filter's zoom and rebuilt the graph round the filter's few spots, the rest heaped
    // beside them, off screen. Every way out, a grouped graph (Platform) and an ungrouped one
    // (one type), at 1280 and on a 600 × 1000 touch tablet: the same spots and view as before,
    // none heaped or NaN, every node still in the view, a tap on a node selects it
    const leave = {
      'tap the applied row again': async (pg) => { await panel(pg); await pg.click('.fx-item.on .fx-pick'); },
      '«Clear filter»': async (pg) => { await panel(pg); await pg.click('.fx-clear'); },
      'the view bar «←»': (pg) => pg.click('.vb-back'),
      'the view bar Home': (pg) => pg.click('.vb-home'),
      'Escape twice': async (pg) => { for (let i = 0; i < 3; i++) { await pg.keyboard.press('Escape'); await sleep(150); } },
      'a second filter, then the applied row again': async (pg) => {
        await panel(pg); await pg.evaluate(() => document.querySelectorAll('.fx-item:not(.on) .fx-pick')[0].click());
        await sleep(1500); await panel(pg); await pg.click('.fx-item.on .fx-pick');
      },
      'right as the filter is drawn': null,   // left in the middle of the filter's own animation
    };
    async function panel(pg) { if (!(await pg.$('.fx-panel'))) { await pg.click('.nav-filter'); await pg.waitForSelector('.fx-panel', { timeout: 5000 }); } }
    const mapNow = (pg) => pg.evaluate(() => {
      const svg = document.querySelector('svg.graph'), sr = svg.getBoundingClientRect();
      const ns = [...document.querySelectorAll('svg.graph .node:not(.node-ghost)')];
      const at = {}; let nan = 0, inside = 0;
      for (const n of ns) {
        const m = (n.getAttribute('transform') || '').match(/translate\(([^,]+),([^)]+)\)/) || [];
        const x = Number(m[1]), y = Number(m[2]);
        if (!Number.isFinite(x) || !Number.isFinite(y)) nan++;
        at[n.querySelector(':scope > title').textContent] = [x, y];
        const r = n.getBoundingClientRect(), cx = r.x + r.width / 2, cy = r.y + r.height / 2;
        if (cx >= sr.left && cx <= sr.right && cy >= sr.top && cy <= sr.bottom) inside++;
      }
      const spots = new Set(Object.values(at).map(([x, y]) => Math.round(x / 4) + ',' + Math.round(y / 4)));
      return { n: ns.length, at, nan, inside, heaped: ns.length - spots.size, vb: svg.getAttribute('viewBox').split(' ').map(Number) };
    });
    const sameMap = (a, b) => a.n === b.n && Object.keys(a.at).every((k) => b.at[k] && Math.hypot(a.at[k][0] - b.at[k][0], a.at[k][1] - b.at[k][1]) < 40)
      && a.vb.every((v, i) => Math.abs(v - b.vb[i]) < 1);
    const cases = [
      { graph: PLAT, ontology: PM, title: 'Платформа', label: 'Platform (grouped)', row: 'Критичные', n: 20 },
      { graph: DATA, ontology: ONT, title: 'Парк', label: 'one type (ungrouped)', row: 'Альфа', n: 5 },
    ];
    check((await app.op('filter-save', { graph: DATA, filter: { title: 'Альфа', text: 'team = "alpha"' } })).ok, 'a filter of two of the five services, to leave');
    const applyRow = async (pg, name) => {
      await pg.waitForFunction((t) => [...document.querySelectorAll('.fx-item .fx-name')].some((e) => e.textContent.trim() === t), { timeout: 10000 }, name);
      await pg.evaluate((t) => [...document.querySelectorAll('.fx-item .fx-name')].find((e) => e.textContent.trim() === t).click(), name);
    };
    for (const size of ['desk', 'tablet']) {
      const pg = await browser.newPage();
      pg.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      const warned = [];
      pg.on('console', (m) => /heaped or NaN|Reactive deref/.test(m.text()) && warned.push(m.text().slice(0, 120)));
      if (size === 'tablet') await pg.setViewport({ width: 600, height: 1000, deviceScaleFactor: 2, isMobile: true, hasTouch: true });
      else await pg.setViewport({ width: 1280, height: 900 });
      for (const c of cases) {
        for (const [way, run] of Object.entries(leave)) {
          await pg.goto(app.base, { waitUntil: 'networkidle0' });
          await pg.evaluate((d, o, t) => {
            localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
            for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
            localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "${t}" :ontology "${o}" :server? true}]`);
            localStorage.setItem('loretile-graph', `"${d}"`); sessionStorage.clear();
          }, c.graph, c.ontology, c.title);
          await pg.reload({ waitUntil: 'networkidle0' }); await app.loaded(pg);
          // settled: two reads 600 ms apart the same
          let before = await mapNow(pg);
          for (let i = 0; i < 30; i++) { await sleep(600); const b = await mapNow(pg); if (b.n >= c.n && sameMap(before, b)) { before = b; break; } before = b; }
          if (run) { await panel(pg); await applyRow(pg, c.row); await pg.waitForFunction(() => window.loretileScene() && window.loretileScene().ids, { timeout: 15000 }).catch(() => {}); await sleep(1200); }
          else {
            await panel(pg); await applyRow(pg, c.row);
            await pg.waitForFunction(() => loretile.scene.kg() != null, { polling: 'raf', timeout: 15000 }).catch(() => {});
            await pg.evaluate(() => loretile.filters.clear_BANG_());
          }
          const during = await mapNow(pg);
          if (run) await run(pg);
          await pg.waitForFunction(() => !window.loretileScene(), { timeout: 10000 }).catch(() => {});
          await sleep(1500);
          if (await pg.$('.fx-panel')) { await pg.click('.nav-filter'); await sleep(300); }
          const after = await mapNow(pg);
          const tag = `${c.label}, ${size}, ${way}`;
          check(!run || during.n < before.n, `${tag}: the filter narrowed the map (${before.n} → ${during.n})`);
          check(after.n === before.n && after.nan === 0 && after.heaped <= 2, `${tag}: every node back, none NaN or heaped (${after.n}, NaN ${after.nan}, heaped ${after.heaped})`);
          check(sameMap(before, after), `${tag}: the same spots and the same view as before the filter (viewBox ${before.vb.map(Math.round)} → ${after.vb.map(Math.round)})`);
          check(Math.abs(after.inside - before.inside) <= 1, `${tag}: as many nodes in the view as before, one at the edge aside (${before.inside} → ${after.inside})`);
          // a tap (touch on the tablet) on a node in the view selects it
          const spot = await pg.evaluate(() => {
            const sr = document.querySelector('svg.graph').getBoundingClientRect();
            for (const n of document.querySelectorAll('svg.graph .node:not(.node-ghost)')) {
              const r = n.getBoundingClientRect(), x = r.x + r.width / 2, y = r.y + r.height / 2;
              const e = document.elementFromPoint(x, y);
              if (x > sr.left + 40 && x < sr.right - 80 && y > sr.top + 120 && y < sr.bottom - 120 && e && n.contains(e)) return { x, y, t: n.querySelector(':scope > title').textContent };
            }
          });
          if (spot) { if (size === 'tablet') await pg.touchscreen.tap(spot.x, spot.y); else await pg.mouse.click(spot.x, spot.y); await sleep(700); }
          const sel = spot && await pg.evaluate(() => [...document.querySelectorAll('svg.graph .node.selected, svg.graph .node.sel')].map((n) => n.querySelector(':scope > title').textContent));
          check(!!spot && sel.includes(spot.t), `${tag}: a tap on «${spot && spot.t}» selects it`);
        }
      }
      check(warned.length === 0, `${size}: no layout laid out anew from heaped spots, no lazy deref (${warned.slice(0, 2).join(' | ')})`);
      await pg.close();
    }
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `FILTERS CHECK FAILED (${failures})` : 'FILTERS CHECK PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
