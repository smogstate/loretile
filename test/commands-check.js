// Slash commands and «@» mentions in the assistant's composer (chat/composer,
// chat/run-command!): «/» lists the commands that apply now, typing filters,
// ↑↓ + Enter completes; /help, /new (asks first over undecided cards), /find
// makes a view, /save stores it, /view opens it (completed), /graph completes
// and opens a graph, /budget answers, an unknown command says so — and NONE of
// them calls the model. «@» completes a topic from the server's search; the
// message sent names its exact id to the model.
// Usage: node test/commands-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:cmd:services', DATA = 'urn:test:cmd:fleet';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', p1: 'Платёжный шлюз', p2: 'Платёжный сервис' };

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service' }], edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] })).stored,
  'an ontology: Service calls Service');
  const svc = (id) => ({ id, type: 'Service', title: T[id] });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: Object.keys(T).map(svc), edges: [{ from: 'a', relation: 'calls', to: 'b' }, { from: 'p1', relation: 'calls', to: 'p2' }] })).stored,
  'a data graph of five services');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument(fakeModel);
    await page.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__calls = []; window.__script = [{ concepts: [], note: 'ok' }];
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

    const box = '.composer textarea';
    const rows = () => page.$$eval('.chat-complete li', (ls) => ls.map((l) => l.querySelector('.cc-label').textContent));
    const value = () => page.$eval(box, (t) => t.value);
    const sys = () => page.$$eval('.msg.msg-sys', (ms) => ms.map((m) => m.textContent));
    const lastSys = async () => { const s = await sys(); return s[s.length - 1] || ''; };
    const clear = async () => { await page.click(box, { clickCount: 3 }); await page.keyboard.down('Control'); await page.keyboard.press('a'); await page.keyboard.up('Control'); await page.keyboard.press('Backspace'); };
    const calls = () => page.evaluate(() => window.__calls.length);
    const zero = () => page.evaluate(() => { window.__calls = []; });
    // a whole command, typed and sent with Enter (the list closed by Escape first)
    const run = async (cmd) => {
      await clear(); await page.type(box, cmd); await sleep(150);
      await page.keyboard.press('Escape'); await page.keyboard.press('Enter'); await sleep(500);
    };
    await zero();

    // (1) «/» lists the commands that apply now; typing filters; ↑↓ + Enter completes
    await page.focus(box); await page.type(box, '/'); await sleep(150);
    let rs = await rows();
    check(rs.includes('/help') && rs.includes('/find') && rs.includes('/graph') && rs.includes('/budget'), '«/» lists the commands: ' + rs.join(' '));
    check(!rs.includes('/save') && !rs.includes('/home') && !rs.includes('/stop'), 'only those that apply: no /save, /home, /stop with no view and nothing read');
    const aria = await page.$eval(box, (t) => [t.getAttribute('role'), t.getAttribute('aria-expanded'), t.getAttribute('aria-activedescendant'),
      document.querySelector('#chat-complete').getAttribute('role'), document.querySelector('#chat-complete-0').getAttribute('aria-selected')]);
    check(aria.join() === 'combobox,true,chat-complete-0,listbox,true', 'an ARIA combobox over a listbox: ' + aria.join());
    await page.type(box, 'g'); await sleep(150);
    rs = await rows();
    check(rs.join() === '/graph,/graphs', '«/g» filters: ' + rs.join());
    await page.keyboard.press('ArrowDown'); await page.keyboard.press('Enter'); await sleep(150);
    check(await value() === '/graphs', '↓ + Enter completes «/graphs»: ' + JSON.stringify(await value()));
    await page.keyboard.press('ArrowUp'); await page.keyboard.press('ArrowUp'); await sleep(50);
    await clear(); await page.type(box, '/he'); await page.keyboard.press('Tab'); await sleep(100);
    check(await value() === '/help', 'Tab completes «/help»');
    await page.keyboard.press('Enter'); await sleep(400);   // complete, no argument: Enter runs it
    let s = await lastSys();
    check(/\/help — /.test(s) && /\/find <слова> — /.test(s) && /\/graph <название> — /.test(s) && /без ИИ-модели/.test(s), '/help lists the commands, one line each');
    check(await value() === '', 'the composer is cleared after a command');

    // (2) unknown → the sys line
    await run('/xyz');
    check(await lastSys() === 'Нет действия /xyz. Введите /, чтобы увидеть действия.', 'an unknown command: ' + await lastSys());

    // (3) /budget
    await run('/budget');
    check(/Сегодня ассистент использовал [\d\s]+ из \d[\d\s]* \(единиц текста\)/.test(await lastSys()), '/budget: ' + await lastSys());
    check(/ из \d{1,3}(\s\d{3})+ /.test(await lastSys()), '/budget writes its numbers as the file card does (200 000): ' + await lastSys());

    // (3b) a command missing its argument says how, with an example (novice walk 2026-12-11)
    await run('/ontology');
    check(await lastSys() === 'Назовите онтологию: /ontology Склад', '/ontology alone: ' + await lastSys());
    await run('/find');
    check(await lastSys() === 'Скажите, что найти: /find склад', '/find alone: ' + await lastSys());

    // (4) /new with no cards → a new conversation
    await run('/new');
    check((await page.$$('.msg:not(.chat-lead)')).length === 0, '/new with no cards starts a new conversation');

    // (5) /find makes a view — no model call
    await run('/find Платёжный');
    await page.waitForFunction(() => { const s = window.loretileScene(); return s && s.ids && s.ids.length; }, { timeout: 15000 }).catch(() => {});
    let scene = await page.evaluate(() => window.loretileScene());
    check(scene && scene.parts.some((st) => st.step === 'find' && st.query === 'Платёжный') && scene.ids.includes('p1'), '/find → a view whose recipe has a find step: ' + JSON.stringify(scene && scene.recipe));
    check(/На карте — что нашлось по «Платёжный»/.test(await lastSys()), 'it says what was found');

    // (6) /save while a view is on
    await clear(); await page.type(box, '/sa'); await sleep(150);
    check((await rows()).includes('/save'), '/save is offered once a view is on');
    await run('/save Платежи');
    await sleep(500);
    const vs = JSON.parse(await (await app.op('views', { graph: DATA, owner: 'Вера' })).text());
    const vsteps = await Promise.all(vs.map((v) => page.evaluate((r) => window.loretileStepsOf(r), v.recipe)));
    check(vs.some((v, i) => v.title === 'Платежи' && vsteps[i].some((st) => st.step === 'find')), '/save stores the view on the server');

    // (7) /home, then /view completes and opens it
    await run('/home');
    check(!(await page.evaluate(() => window.loretileScene())), '/home leaves the view');
    await clear(); await page.type(box, '/view Пла'); await sleep(600);
    rs = await rows();
    check(rs.join() === 'Платежи', '/view completes the saved views: ' + rs.join());
    await page.keyboard.press('Enter'); await sleep(100);
    check(await value() === '/view Платежи', 'Enter completes the argument');
    await page.keyboard.press('Enter'); await sleep(800);
    scene = await page.evaluate(() => window.loretileScene());
    check(scene && scene.saved && scene.saved.title === 'Платежи', '…and Enter again opens it');

    // (8) /graph completes the graphs and opens one
    await clear(); await page.type(box, '/graph '); await sleep(400);
    rs = await rows();
    check(rs.includes('Парк') && rs.includes('Сервисы'), '/graph lists the graphs: ' + rs.join());
    await page.type(box, 'Серв'); await sleep(150);
    await page.keyboard.press('Enter'); await page.keyboard.press('Enter');
    await page.waitForFunction((o) => cljs.core.deref(loretile.store.current) === o, { timeout: 15000 }, ONT).catch(() => {});
    const cur = await page.evaluate(() => { try { return String(cljs.core.deref(loretile.store.current)); } catch (_) { return ''; } });
    check(cur === ONT, '/graph Сервисы opens it: ' + cur);
    // the line lands just after the switch: wait for it, not one read
    for (let i = 0; i < 30 && !/Открыт граф «Сервисы»/.test(await lastSys()); i++) await sleep(100);
    check(/Открыт граф «Сервисы»/.test(await lastSys()), 'it says so: ' + await lastSys());
    await run('/graph Парк');
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 5, { timeout: 15000 }).catch(() => {});

    check(await calls() === 0, 'no command called the model (api/llm): ' + await calls());

    // (9) «@» completes a topic from the server's search; its id reaches the model
    await clear(); await page.type(box, 'Что вызывает @Платёжный ш'); await sleep(700);
    rs = await rows();
    check(rs[0] === 'Платёжный шлюз', '«@» completes topics from the search: ' + rs.join());
    const hint = await page.$eval('.chat-complete li .cc-hint', (h) => h.textContent);
    check(hint === 'Service', 'each with its type: ' + hint);
    await page.keyboard.press('Enter'); await sleep(100);
    check(await value() === 'Что вызывает @Платёжный шлюз ', 'picking puts in «@Платёжный шлюз»: ' + JSON.stringify(await value()));
    check((await rows()).length === 0, 'and the list closes');
    await page.type(box, '?');
    await zero();
    await page.keyboard.press('Enter');
    await page.waitForFunction(() => window.__calls.length >= 1, { timeout: 15000 }).catch(() => {});
    const body = await page.evaluate(() => window.__calls[0] || '');
    check(/Упомянутые узлы \(id — название\):\\np1 — Платёжный шлюз/.test(body), 'the model reads the exact id: ' + (body.match(/Упомянутые[^"]{0,60}/) || [''])[0]);
    const users = await page.$$eval('.msg.msg-user', (ms) => ms.map((m) => m.textContent));
    check(users[users.length - 1] === 'Что вызывает @Платёжный шлюз ?', 'the chat shows the text as typed: ' + users[users.length - 1]);
    await sleep(1500);

    // (10) /new over undecided cards asks first, as the ✎ control does
    await page.evaluate(() => { window.__script = [{ concepts: [{ id: 'z', title: 'Зета', type: 'Service', definition: 'Новый сервис.' }], note: 'Предлагаю Зета.' }, { links: [] }]; });
    await clear(); await page.type(box, 'Добавь сервис Зета'); await page.keyboard.press('Enter');
    await page.waitForSelector('.cards .card', { timeout: 15000 }).catch(() => {});
    await sleep(800);
    const ncards = (await page.$$('.cards .card')).length;
    check(ncards > 0, 'a proposal card is open: ' + ncards);
    await zero();
    await run('/new');
    check(!!(await page.$('.confirm-new')), '/new with cards asks first');
    check((await page.$$('.msg:not(.chat-lead)')).length > 0, '…and keeps the conversation until answered');
    await page.click('.confirm-new .keep'); await sleep(300);
    check((await page.$$('.msg:not(.chat-lead)')).length === 0, '«keep for later» starts the new one');

    // (11) /sessions completes the past conversations (a peek: their last words) and reopens one
    await clear(); await page.type(box, '/sessions Что'); await sleep(200);
    rs = await page.$$eval('.chat-complete li', (ls) => ls.map((l) => l.textContent));
    check(rs.length === 1 && /Что вызывает @Платёжный шлюз/.test(rs[0]), '/sessions lists a past conversation: ' + rs.join(' | '));
    await page.keyboard.press('Enter'); await page.keyboard.press('Enter'); await sleep(400);
    const back = await page.$$eval('.msg.msg-user', (ms) => ms.map((m) => m.textContent));
    check(back[0] === 'Что вызывает @Платёжный шлюз ?', '…and reopens it: ' + back.join(' | '));
    check(await calls() === 0, 'still no model call for a command');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? 'COMMANDS CHECK FAILED' : 'COMMANDS CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
