// M0.2 end-to-end check of the manual editor: boot → create two concepts →
// link them (requires) → cycle attempt is rejected → open popup (deep link) →
// add 1 LO + 3 items (their forms close on the server's yes: with no connection,
// or an answer lost after storing, they stand as typed, pressed again they add no
// second copy; the pencil's takes one press and no typing till it is answered) → concept flips to «готова к публикации» → screenshots
// at 1280 and 390 (review-new-UI rule).
// Usage: node test/editor-check.js (it starts the server: test/lib/app.js)

const puppeteer = require('puppeteer-core');
const { startApp, appendEdn } = require('./lib/app');
const G = require('./lib/graphs');

const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let failures = 0;
const check = (ok, name) => {
  console.log((ok ? 'PASS' : 'FAIL') + ' ' + name);
  if (!ok) failures++;
};

(async () => {
  const app = await startApp();
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: CHROME,
    headless: 'new',
    args: ['--no-sandbox', '--disable-gpu', '--lang=ru'],
  });
  const page = await browser.newPage();
  await page.setViewport({ width: 1280, height: 800 });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => { localStorage.clear(); { const g = 'urn:loretile:graph:t' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); } localStorage.setItem('loretile-locale', 'ru'); localStorage.setItem('loretile-tour-done','1'); localStorage.setItem('loretile-chat-tour-done','1'); localStorage.setItem('loretile-learn-tour-done','1'); localStorage.setItem('loretile-views-tour-done', '1'); });
  await page.reload({ waitUntil: 'networkidle0' });
  await app.loaded(page);

  check(await page.$('header h1') !== null, 'boot: header renders');

  const clickTool = async (label) => {
    await page.evaluate((lbl) => {
      const b = [...document.querySelectorAll('.rail .rbtn')]
        .find((el) => el.title.includes(lbl));
      b.click();
    }, label);
    await sleep(200);
  };
  const nodes = () => page.$$('.node:not(.node-ghost)');

  // -- create concept via form
  const addConcept = async (title, def) => {
    // «Узел» on the empty graph, «Тема» once it is on the Learning model (its words, 2026-12-06)
    await page.click('.rail .nav-add'); await sleep(200);
    await page.waitForSelector('.modal input', { timeout: 3000 });
    // a new graph is on the Learning model: a topic is one of its types
    await page.waitForSelector('.modal select.node-type option[value="Concept"]', { timeout: 10000 }); await page.select('.modal select.node-type', 'Concept');
    await page.type('.modal input', title);
    await page.type('.modal textarea', def);
    await page.click('.modal button.primary');
    await page.waitForFunction(() => !document.querySelector('.modal input'), { timeout: 10000, polling: 50 });
  };
  await addConcept('SELECT: выборка', 'Как достать строки из таблицы');
  await addConcept('Фильтры WHERE', 'Как отобрать нужные строки');
  check((await page.$eval('.notice', (e) => e.textContent).catch(() => '')).startsWith('Добавлено: «Фильтры WHERE»'), 'the toast says «Добавлено: «…»» (no gender to agree with)');
  await sleep(1200); // physics settle
  const tiles = await nodes();
  check(tiles.length === 2, 'two concept nodes on the map');

  // -- link WHERE -> requires -> SELECT
  await clickTool('Связь');
  check(/тему, которая требует/.test(await page.$eval('.link-hint', (e) => e.textContent).catch(() => '')), 'a graph on «Обучение» speaks of topics in its link hint, course or not (2026-12-06)');
  const tiles2 = await nodes();
  await tiles2[1].click();
  await sleep(120);
  await tiles2[0].click();
  await sleep(160);
  const hasChooser = await page.$('.modal');
  check(hasChooser !== null, 'edge type chooser opens');
  const held = await G.dialogHolds(page);
  check(held === '', 'the link dialog: modal, named, Tab stays in it, Escape closes it' + (held && ' — ' + held));
  await clickTool('Связь'); await tiles2[1].click(); await sleep(120); await tiles2[0].click(); await sleep(160);
  await page.click('.modal .edge-btn'); // first = requires
  await sleep(120);
  await sleep(400);
  check((await page.$$('.edge-requires')).length === 1, 'requires edge drawn');

  // -- cycle attempt: SELECT -> requires -> WHERE must be rejected
  await clickTool('Связь');
  const t3 = await nodes();
  await t3[0].click(); await sleep(120); await t3[1].click(); await sleep(140);
  await page.click('.modal .edge-btn');
  await sleep(150);
  const errText = await page.$eval('.error', (el) => el.textContent).catch(() => '');
  check(/цикл/i.test(errText), 'cycle rejected with visible error');
  await page.click('.error button').catch(() => {});

  // -- deep link into a concept popup
  const whereId = await page.evaluate(async () => {
    const evs = await loretileLog();
    const m = evs.match(/:node-set "([^"]*where[^"]*)"/) || evs.match(/:node-set "(файл[^"]*)"/);
    return m ? m[1] : null;
  });
  await page.goto(BASE + '#/c/' + encodeURIComponent(whereId), { waitUntil: 'networkidle0' });
  await sleep(200);
  check(await page.$('.panel') !== null, 'deep link opens concept panel');

  // -- add 1 LO (form collapsed behind dashed addbtn)
  await page.click('.panel .addbtn');
  await sleep(150);
  await page.type('.panel .form textarea', 'WHERE отбирает строки до группировки…');
  // no connection (`stored`: the server stored it, its answer was lost): nothing is «added», the form stands
  // as typed, the focus back in its field; the same press once it is back stores it — once
  const sendForm = async (typed, what, added, stored) => {
    const form = () => page.evaluate(() => { const f = [...document.querySelectorAll('.panel .form')].pop(); return { values: f ? [...f.querySelectorAll('input, textarea')].map((e) => e.value).join('|') : null, focus: document.activeElement === window.__at, said: document.body.innerText }; });
    const send = async () => { const b = (await page.$$('.panel .form button.primary')).pop(); if (b) await b.click(); };
    await page.evaluate((stored) => { window.__at = document.activeElement; window.__f = window.fetch; const lost = () => Promise.reject(new TypeError('offline'));
      window.fetch = (u, o) => (String(u).includes('graph/append') ? (stored ? window.__f(u, o).then(lost) : lost()) : window.__f(u, o)); }, stored);
    await send(); await sleep(700);
    const f = await form();
    check(typed.every((t) => (f.values || '').includes(t)) && /Нет связи/.test(f.said) && !f.said.includes(added), `${what}, ${stored ? 'the answer lost' : 'no connection'}: the form stands with its words (${f.values})`);
    check(f.focus, '… the focus back in the field it was in');
    await page.evaluate(() => { window.fetch = window.__f; });
    await send(); await page.waitForFunction(() => !document.querySelector('.panel .form'), { timeout: 10000, polling: 50 }).catch(() => {});
    check(!(await page.$('.panel .form')), '… back: stored, and it closes');
  };
  await sendForm(['WHERE отбирает строки'], 'a material', 'Материал добавлен');
  check((await page.$$('.panel .lo')).length === 1, 'learning object added');

  // -- the pencil's edit on a slow server: pressed twice, typed on — ONE edit, nothing typed after the press; seen as locked only as «Сохраняется…» comes
  {
    await page.click('.panel .lo .pt-edit'); await page.waitForSelector('.panel .form.edit textarea'); await page.type('.panel .form.edit textarea', 'Правка. ');
    await page.evaluate(() => { window.__f = window.fetch; window.fetch = async (u, o) => { if (String(u).includes('graph/append')) await new Promise((r) => setTimeout(r, 1500)); return window.__f(u, o); }; });
    const look = () => page.evaluate(() => { const f = document.querySelector('.panel .form.edit'); return f && [getComputedStyle(f).opacity, !!document.querySelector('.saving-sign'), f.querySelector('textarea').value.includes('ПОЗЖЕ')].join(); });
    const save = await (await page.$('.panel .form.edit button.primary')).boundingBox();
    await page.mouse.click(save.x + save.width / 2, save.y + save.height / 2, { count: 2, delay: 40 });
    await page.focus('.panel .form.edit textarea'); await page.keyboard.type('ПОЗЖЕ'); const soon = await look(); await sleep(1000); const later = await look();
    await page.waitForFunction(() => !document.querySelector('.panel .form.edit'), { timeout: 10000, polling: 50 }).catch(() => {}); await sleep(1800);
    await page.evaluate(() => { window.fetch = window.__f; });
    const log = await page.evaluate(() => loretileLog()), n = log.split('Правка. ').length - 1;
    check(soon === '1,false,false' && later === '0.5,true,false' && n === 1 && !log.includes('ПОЗЖЕ'),
      `an edit on its way: the form takes no second press and no typing (${soon} → ${later}, stored ${n})`);
  }

  // -- add 3 single-choice items (collapsed form each time)
  for (let i = 1; i <= 3; i++) {
    const add = await page.$$('.panel .addbtn');
    await add[add.length - 1].click();
    await sleep(150);
    const forms = await page.$$('.panel .form');
    const itemForm = forms[forms.length - 1];
    const inputs = await itemForm.$$('input');
    await inputs[0].type('Вопрос про WHERE №' + i);
    // options are rows: a text field each, a radio marks the right one
    const opts = await itemForm.$$('.opt-text');
    await opts[0].type('вариант А'); await opts[1].type('вариант Б');
    if (i === 1) check(await itemForm.$eval('button.primary', (b) => b.disabled) && /отметьте верный/.test(await itemForm.$eval('.opt-hint', (e) => e.textContent)),
      'a choice question cannot be saved until its right answer is marked');
    const radios = await itemForm.$$('.opt-right');
    await radios[i === 1 ? 1 : 0].click(); await sleep(100);
    if (i === 1) check(!(await itemForm.$('.opt-hint')), 'marked: the hint goes and it can be saved');
    if (i === 1) await sendForm(['Вопрос про WHERE №1', 'вариант А', 'вариант Б'], 'a question', 'Вопрос добавлен', true);
    else { await (await itemForm.$('button.primary')).click(); await page.waitForFunction(() => !document.querySelector('.panel .form'), { timeout: 10000, polling: 50 }); }
  }
  check((await page.$$('.panel .item')).length === 3, 'three items added');
  const first = await page.evaluate(async () => (await loretileLog()).split('{:ev/id').find((e) => e.includes('Вопрос про WHERE №1')) || '');
  check(/:options \["вариант А" "вариант Б"\]/.test(first) && /:key 1/.test(first) && !/""/.test(first.match(/:options \[[^\]]*\]/)[0]),
    'the marked option is the key; the empty third row is dropped');

  // course chrome waits for a course (novice walk 2026-12-06): no tracker before one
  check(await page.$('button.tracker') === null, 'no readiness tracker while the graph has no course');
  {
    const gid = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    const r = await appendEdn(BASE, gid, `{:after 0 :events [{:ev/id "ed-course" :ev/ns "t" :ev/actor "t" :ev/ts 3 :ev/type :change
      :ops [[:node-set "c-ed" {:is :course :title "Фильтры" :targets [["${whereId}" :apprentice]] :locale "ru"}]]}]}`);
    check(r.ok, 'a course is published on it');
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(600);
  }
  // the tracker opens on what is not ready; the map's «?» says what colours and glyphs mean
  await page.click('button.tracker'); await sleep(200);
  check(await page.$('.tracker-list') !== null && /Ещё не готовы/.test(await page.$eval('.tracker-list', (e) => e.textContent)), 'the readiness tracker lists what is not ready');
  await page.click('button.tracker'); await sleep(150);
  await page.click('.nav-legend'); await sleep(200);
  check(/Цвета и значки/.test(await page.$eval('.legend-card', (e) => e.textContent).catch(() => '')), 'the map legend is one tap away, not only in the tour');
  await page.click('.nav-legend'); await sleep(150);
  const badge = await page.$eval('.panel .badge:not(.node-type-badge)', (el) => el.textContent);
  check(/готова к публикации/.test(badge), 'concept reached minimum-viable: ' + badge);

  const tracker = await page.$eval('.tracker', (el) => el.textContent);
  check(/1 \/ 2/.test(tracker), 'tracker shows 1/2: ' + tracker);

  // -- reload: persistence survives
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(200);
  check(await page.$('.panel') !== null, 'reload keeps deep link + data');

  // -- removal by hand (no assistant needed): question with delayed ring,
  // cancel restores, link × goes at once
  const rms = await page.$$('.panel .item .pt-rm');
  await rms[0].click(); await sleep(150);
  check(await page.$('.panel .item .pt-rm.pending') !== null, 'item removal armed (ring)');
  await sleep(2000); await page.screenshot({ path: 'test/shot-rm-pending.png' });
  await page.click('.panel .item .pt-rm.pending'); await sleep(150);
  check(await page.$('.panel .item .pt-rm.pending') === null, 'revert cancels removal');
  await (await page.$$('.panel .item .pt-rm'))[0].click();
  await sleep(6500);
  check((await page.$$('.panel .item')).length === 2, 'question retired after the ring closes');
  // a link's × is guarded like any removal: a ring, ↺ takes it back, written when the ring closes
  // centred first: scrolled only «into view», it sat under the panel's sticky head
  const chipX = async (sel) => { await page.$eval(sel, (x) => x.scrollIntoView({ block: 'center' })); await page.click(sel); };
  await chipX('.panel .chip .chip-x'); await sleep(300);
  check(await page.$('.panel .chip .chip-x.pending') !== null && (await page.$$('.edge-requires')).length > 0,
    "a link's × arms the ring — the link is still there");
  await chipX('.panel .chip .chip-x.pending'); await sleep(6500);
  check((await page.$$('.edge-requires')).length > 0, '↺ takes it back: the link stays after the ring would have closed');
  await chipX('.panel .chip .chip-x'); await sleep(6500);
  check((await page.$$('.edge-requires')).length === 0, 'link removed from the topic panel once the ring closes');

  // -- screenshots (1280 + 390)
  await page.screenshot({ path: 'test/shot-desktop.png' });
  await page.setViewport({ width: 390, height: 844 });
  await sleep(200);
  await page.screenshot({ path: 'test/shot-mobile.png' });
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' });
  await page.setViewport({ width: 1280, height: 800 });
  await sleep(200);
  await page.screenshot({ path: 'test/shot-map.png' });

  // -- orbit chips on the selected node: link, views (wiki/Views.md) and delete
  const sel = (await nodes())[0];
  await sel.click(); await sleep(250);
  check((await page.$$('.orbit')).length === 3 && !!(await page.$('.orbit-views')), 'selected node wears link, views and delete chips');
  await page.screenshot({ path: 'test/shot-orbit.png' });
  await page.click('.orbit-link'); await sleep(150);
  await (await nodes())[1].click(); await sleep(200);
  check(await page.$('.modal .edge-btn') !== null, 'link chip starts a link from the node');
  await page.click('.modal .edge-btn'); await sleep(300);
  check((await page.$$('.edge-requires')).length === 1, 'link redrawn via orbit chip');
  await (await nodes())[0].click(); await sleep(250);
  await page.click('.orbit-del'); await sleep(150);
  check(await page.$('.orbit-del.pending') !== null, 'delete chip arms the ring');
  await sleep(2000); await page.screenshot({ path: 'test/shot-orbit-pending.png' });
  await sleep(6500);
  check((await nodes()).length === 1, 'topic removed after the ring closes');
  check((await page.$$('.edge-requires')).length === 0, 'its links went with it');
  // once written, the removal is an edit like any: «Удалено · Отменить», no second countdown
  const sn = await page.$eval('.notice', (e) => e.textContent).catch(() => '');
  check(/Удалено/.test(sn) && /Отменить/.test(sn), 'the written removal offers its undo in the snackbar: ' + sn);
  await page.click('.notice .notice-act'); await sleep(700);
  check((await nodes()).length === 2, '«Отменить» brings the topic back');

  await browser.close();
  await app.stop();
  console.log(failures === 0 ? 'EDITOR CHECK OK' : 'EDITOR CHECK FAILED: ' + failures);
  process.exit(failures === 0 ? 0 : 1);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(2); });
