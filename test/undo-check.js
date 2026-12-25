// Undo / redo (2026-11-20): an edit is never erased — Ctrl+Z appends a change
// that reverses this session's last edit of the open graph, Ctrl+Shift+Z (or
// Ctrl+Y) reverses the undo; inside a text field the browser's own text undo
// stays; the palette offers both.
// Usage: node test/undo-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp();
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); { const g = 'urn:loretile:graph:t' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); } localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);

  const nodes = () => page.evaluate(() => document.querySelectorAll('.node').length);
  const log = () => page.evaluate(() => loretileLog() || '');
  const key = async (code, shift) => {
    await page.evaluate(() => document.activeElement && document.activeElement.blur());
    await page.keyboard.down('Control'); if (shift) await page.keyboard.down('Shift');
    await page.keyboard.press(code);
    if (shift) await page.keyboard.up('Shift'); await page.keyboard.up('Control');
    await sleep(400);
  };
  // a graph on the Learning model: its topic types declare fields and take no
  // free property, so a node that gets free properties below is a Section
  const addNode = async (title, type = 'Concept') => {
    await page.evaluate(() => document.querySelector('.rail .nav-add').click());
    await page.waitForSelector('.modal input');
    await page.waitForSelector(`.modal select.node-type option[value="${type}"]`, { timeout: 10000 }); await page.select('.modal select.node-type', type);
    await page.type('.modal input', title);
    await page.click('.modal button.primary');
    await sleep(500);
  };

  await addNode('Первая');
  await addNode('Вторая', 'Section');
  check(await nodes() === 2, 'two nodes added');
  const id = (await log()).match(/:node-set "([^"]+)" \{:title "Вторая"/)[1];

  // a property, then undo it in the popup's absence (the map has focus)
  await page.goto(BASE + '#/c/' + encodeURIComponent(id), { waitUntil: 'networkidle0' }); await sleep(400);
  await page.type('.prop-new-key', 'срок');
  await page.type('.prop-new-value', '3 дня');
  await page.keyboard.press('Enter'); await sleep(400);
  check(/"срок" "3 дня"/.test(await log()), 'a property is set');
  // inside a text field Ctrl+Z is the browser's — the graph is untouched
  await page.focus('.prop-new-key'); await page.keyboard.type('x');
  await page.keyboard.down('Control'); await page.keyboard.press('KeyZ'); await page.keyboard.up('Control'); await sleep(300);
  check(await page.$('.prop-row') !== null, 'Ctrl+Z inside a text field leaves the graph alone');
  await key('KeyZ');
  check(await page.$('.prop-row') === null && /"срок" nil/.test(await log()), 'Ctrl+Z reverses the property — a new change, nothing erased');
  check(/Отменено/.test(await page.$eval('.notice', (e) => e.textContent).catch(() => '')), 'and says so');

  // undo the node itself, then redo it
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(500);
  await key('KeyZ');
  check(await nodes() === 1, 'the next Ctrl+Z takes the second node back out');
  await key('KeyZ', true);
  check(await nodes() === 2, 'Ctrl+Shift+Z puts it back');
  // two undos, two redos: Ctrl+Y brings the property back too
  await key('KeyY');
  check(((await log()).match(/"срок" "3 дня"/g) || []).length === 2, 'Ctrl+Y redoes the earlier undo — the property is back');
  await key('KeyY');
  check(/Нечего возвращать/.test(await page.$eval('.notice', (e) => e.textContent).catch(() => '')), 'nothing more to redo, and it says so');

  // the palette offers both
  await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(300);
  await page.type('.cmd-input', 'Отменить последнее'); await sleep(250);
  await page.keyboard.press('Enter'); await sleep(500);
  check(((await log()).match(/"срок" nil/g) || []).length === 2, 'the palette\'s «undo» works too (the property again)');

  // a fresh edit forgets what was undone
  await addNode('Третья');
  await key('KeyY');
  check(await nodes() === 3 && /Нечего возвращать/.test(await page.$eval('.notice', (e) => e.textContent).catch(() => '')),
    'after a fresh edit there is nothing to redo');
  // the log only grew: every undo is an appended change
  // three nodes made by hand, each creation still there; 10 changes = the graph
  // put on the Learning model when the add dialog first opened + 3 creations
  // + 1 property + 5 undo/redo
  const final = await log();
  check((final.match(/:node-set "[^"]+" \{:title "(Первая|Вторая|Третья)", :definition "", :kind :\w+, :status :accepted\}/g) || []).length === 3
    && (final.match(/:ev\/type :change/g) || []).length === 10, 'the log only grew — no edit was erased');

  // VISIBLE UNDO (2026-12-05): a snackbar after each edit, its «Отменить»
  // undoes, the undo's «Вернуть» redoes; the rail's ↶ only while there is
  // something to undo — at 390 px on a touch screen too
  const snack = () => page.$eval('.notice', (e) => e.textContent).catch(() => '');
  const undoBtn = () => page.$('.rail .nav-undo');
  const tap = async (sel) => { const el = await page.$(sel); if (!el) return false; await el.tap(); return true; };
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(400);
  await addNode('Четвёртая', 'Section');
  check(/Добавлено: «Четвёртая»/.test(await snack()) && /Отменить/.test(await snack()), 'after an edit: its words and «Отменить» in the snackbar: ' + await snack());
  // the notice has the peer pills' look: a pill bottom-right, a round icon (aria-hidden), its kind's class
  const look = await page.$eval('.peer-pills .notice', (e) => { const i = e.querySelector('.notice-ico'); const r = i.getBoundingClientRect(), cs = getComputedStyle(i);
    return { kind: e.className, role: e.getAttribute('role'), round: cs.borderRadius === '50%' && Math.abs(r.width - r.height) < 1, hidden: i.querySelector('svg').getAttribute('aria-hidden'),
      x: e.querySelector('.notice-x') !== null, right: innerWidth - e.getBoundingClientRect().right < 120 }; }).catch((e) => ({ e: String(e) }));
  check(/\bundo\b/.test(look.kind) && look.role === 'status' && look.round && look.hidden === 'true' && look.x && look.right, 'the notice is a pill: a round icon, «undo», status, ×, bottom-right: ' + JSON.stringify(look));
  check(!!(await undoBtn()), 'the rail offers ↶ when there is something to undo');
  const title = await page.$eval('.rail .nav-undo', (e) => e.getAttribute('title') + '|' + e.getAttribute('aria-label'));
  check(/Ctrl\+Z/.test(title) && /Отменить/.test(title), 'the rail\'s ↶ names itself and its shortcut: ' + title);
  await page.click('.notice .notice-act'); await sleep(600);
  check(await nodes() === 3 && /Отменено/.test(await snack()) && /Вернуть/.test(await snack()), 'the snackbar\'s «Отменить» undoes, then offers «Вернуть»: ' + await snack());
  await page.click('.notice .notice-act'); await sleep(600);
  check(await nodes() === 4 && /Возвращено/.test(await snack()), '«Вернуть» redoes it');

  // a field edit in the popup: one edit, one snackbar
  const id4 = (await log()).match(/:node-set "([^"]+)" \{:title "Четвёртая"/)[1];
  await page.goto(BASE + '#/c/' + encodeURIComponent(id4), { waitUntil: 'networkidle0' }); await sleep(400);
  await page.type('.prop-new-key', 'цвет'); await page.type('.prop-new-value', 'синий'); await page.keyboard.press('Enter'); await sleep(500);
  check(/Изменено/.test(await snack()) && /Отменить/.test(await snack()), 'a popup field\'s edit: «Изменено · Отменить»: ' + await snack());
  const before = ((await log()).match(/:ev\/type :change/g) || []).length;
  await page.click('.prop-value'); await page.keyboard.type(' и тёмный'); await page.keyboard.press('Enter'); await sleep(500);
  check(((await log()).match(/:ev\/type :change/g) || []).length === before + 1, 'a burst of keystrokes in one field is ONE edit');
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(300);

  // a removal by the countdown, once written, is undone the same way
  await page.goto(BASE + '#/c/' + encodeURIComponent(id4), { waitUntil: 'networkidle0' }); await sleep(400);
  await page.click('.prop-x'); await sleep(500);
  check(/Отменить/.test(await snack()), 'a removed property: undoable from the snackbar too: ' + await snack());

  // the rail's ↶ is absent when nothing is left to undo
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(300);
  for (let i = 0; i < 30 && await undoBtn(); i++) { await page.click('.rail .nav-undo'); await sleep(450); }
  check(!(await undoBtn()), 'nothing left to undo: no ↶ on the rail (absence, never disabled)');

  // a phone: 390 px, touch — the rail's ↶ and the snackbar's buttons by tap
  await page.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true, deviceScaleFactor: 1 });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(500);
  check(!(await undoBtn()), 'a reload: this session\'s stack is gone, so is ↶');
  await addNode('С телефона');
  const n5 = await nodes();
  check(!!(await undoBtn()), 'on a phone the rail offers ↶ after an edit');
  const box = await page.$eval('.notice', (e) => { const r = e.getBoundingClientRect(); return [r.left, r.right, innerWidth]; }).catch(() => [0, 0, 0]);
  check(box[0] >= 0 && box[1] <= box[2], 'the snackbar fits the phone\'s width ' + JSON.stringify(box));
  await tap('.rail .nav-undo'); await sleep(700);
  check(await nodes() === n5 - 1 && /Вернуть/.test(await snack()), 'a tap on ↶ undoes it');
  await tap('.notice .notice-act'); await sleep(700);
  check(await nodes() === n5, 'a tap on «Вернуть» redoes it');

  await browser.close();
  await app.stop();
  console.log(failures ? 'UNDO CHECK FAILED' : 'UNDO CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
