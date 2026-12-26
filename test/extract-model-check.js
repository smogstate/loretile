// A model from a document or from words, wherever the assistant is (Denis
// 2026-12-07: «user create ontology. Also from AI assistant»; «upload files to
// extract ontology in AI assistant»). A file dropped in a data graph asks what
// to do: extract a model (a new model graph «<file> — онтология», type cards, then
// a graph on it filled from the same document), add its content (the default),
// add its types to this graph's model (only when that model is editable here).
// With no graph open the assistant stands beside the Graphs view and extracts.
// The «new graph» form's «Ontology only»; the assistant's create-model card; the
// /ontology command (ru /онтология). A reading INTO a model (extract, its types)
// asks what the model describes — the document's data (the default), how the
// business works, or the person's own words — and the choice rides with every
// part, a continued reading included (2026-12-11). The model is faked in the page.
// Usage: node test/extract-model-check.js (it starts the server: test/lib/app.js)
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'extract-'));
const DOC = path.join(dir, 'склад.md');
fs.writeFileSync(DOC, '# Склад\n\nКладовщик принимает поставку. Поставка хранится в ячейке.\n');

const TYPES = {
  types: [{ id: 'role', label: 'роль', description: 'Кто делает.', evidence: 'Кладовщик' },
          { id: 'delivery', label: 'поставка', description: 'Что пришло.', evidence: 'поставку' },
          { id: 'cell', label: 'ячейка', description: 'Где лежит.', evidence: 'в ячейке' }],
  relations: [{ id: 'receives', label: 'принимает', inverse: 'принимается', from: 'role', to: 'delivery', evidence: 'Кладовщик принимает поставку' },
              { id: 'stored-in', label: 'хранится в', from: 'delivery', to: 'cell', evidence: 'хранится в ячейке' }],
  note: 'Склад.',
};
const NODES = { concepts: [{ id: 'kl', title: 'Кладовщик', type: 'role', definition: 'Принимает поставки.' }] };

(async () => {
  const app = await startApp();
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu'], env: { ...process.env, LANG: process.env.LANG || 'C.UTF-8' } });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('dialog', (d) => d.accept());
  await page.setViewport({ width: 1280, height: 900 });
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.__calls = []; window.__script = [];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        const body = JSON.parse(opts.body);
        window.__calls.push({ system: body.system, user: [...body.messages].reverse().find((m) => m.role === 'user' && typeof m.content === 'string').content });
        const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
        const text = typeof reply === 'string' ? reply : JSON.stringify(reply);
        return Promise.resolve(new Response(JSON.stringify({ content: [{ type: 'text', text }] }), { status: 200 }));
      }
      return orig(url, opts);
    };
  });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);

  const reg = () => page.evaluate(() => localStorage.getItem('loretile-graphs') || '');
  const idOf = async (title) => ((await reg()).match(new RegExp(':id "([^"]+)", :title "' + title + '"')) || [])[1];
  const current = () => page.evaluate(() => cljs.core.deref(loretile.store.current));
  const logOf = (id) => page.evaluate((id) => loretileLog(id) || '', id);
  const msgs = () => page.$$eval('.chat .msgs .msg', (els) => els.map((e) => e.textContent).join(' | '));
  const choices = () => page.$$eval('.card-triage .triage-choice', (es) => es.map((e) => e.value + (e.checked ? '*' : '')));
  const lenses = () => page.$$eval('.card-triage .triage-perspective', (es) => es.map((e) => e.value + (e.checked ? '*' : '')));
  const script = (s) => page.evaluate((s) => { window.__script = s; window.__calls = []; }, s);
  const calls = () => page.evaluate(() => window.__calls);
  const drop = async (file, s) => {
    await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
    await script(s);
    await (await page.$('.composer input[type=file]')).uploadFile(file); await sleep(700);
    await page.click('.composer .chat-sendbtn'); await sleep(1000);
  };
  const acceptAll = async () => {
    for (let i = 0; i < 3; i++) {
      await page.evaluate(() => { [...document.querySelectorAll('.accept-all-topics, .accept-all-links, .type-accept, .relation-accept')].forEach((b) => b.click()); });
      await sleep(600);
    }
  };
  const newChat = async () => {
    await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
    if (await page.$('.chat-head .pt-new')) { await page.click('.chat-head .pt-new'); await sleep(200);
      await page.evaluate(() => { const b = document.querySelector('.keep'); if (b) b.click(); }); await sleep(200); }
  };

  // --- NO GRAPH OPEN: the assistant beside the Graphs view extracts a model ---------
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
  check(await current() === null && await page.$('.graphs-page .graphs-assistant') !== null, 'no graph open: the Graphs view offers the assistant');
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
  check(await page.$('.graphs-page') !== null && await page.$('.composer textarea') !== null, 'and the assistant stands beside the Graphs view');
  await script([TYPES]);
  await page.type('.composer textarea', 'привет'); await page.click('.composer .chat-sendbtn'); await sleep(400);
  check(/Граф не открыт/.test(await msgs()) && (await calls()).length === 0, 'typed words with no graph: it says what it can do, no model call');
  await drop(DOC, [TYPES]);
  check(await page.$('div.error') === null, 'a file attached with no graph open: no error band');
  const c0 = await choices();
  check(c0[0] === 'model*' && !c0.includes('content') && !c0.includes('types'), 'a file with no graph open: «Extract an ontology» (chosen), never content or types: ' + c0.join(','));
  check(/Извлечь из него онтологию/.test(await page.$eval('.card-triage', (e) => e.textContent)) && /склад — онтология/.test(await page.$eval('.card-triage', (e) => e.textContent)),
    'the card says so, naming the new model after the file');
  check((await lenses()).join(',') === 'data*,business,own' && /Что должна описывать онтология\?/.test(await page.$eval('.card-triage', (e) => e.textContent)),
    'and asks what the model should describe: the document\'s data (chosen), how the business works, own words: ' + (await lenses()).join(','));
  check(await page.$eval('.card-triage .triage-auto', (e) => !e.checked).catch(() => false) && /Принять всё, что предложит/.test(await page.$eval('.card-triage', (e) => e.textContent)),
    '«Accept everything it proposes» is offered, unticked');
  await page.click('.card-triage .triage-go'); await sleep(1500);
  const m0 = await idOf('склад — онтология');
  check(!!m0 && await current() === m0 && /:ontology "ontology"/.test((await reg()).split(m0)[1] || ''), 'a model graph «склад — онтология» is made and open');
  check((await page.$$('.card-type')).length === 3 && /ВИДЫ вещей/.test(((await calls())[0] || {}).system || ''), 'the document is read there as type cards');
  check(!/КАК РАБОТАЕТ БИЗНЕС|словами автора/.test(((await calls())[0] || {}).system || ''), 'its data: the reading as it always was, no perspective block');
  check(/Названия типов, связей и полей[^\n]*на языке: ru/.test(((await calls())[0] || {}).system || ''), 'the model is told to name types and links in the graph\'s language (2026-12-15: an English spec came back in Russian)');
  check(/поле "unsure": одна короткая фраза/.test(((await calls())[0] || {}).system || '') && /Поля note, why и unsure пиши на языке пользователя/.test(((await calls())[0] || {}).system || ''),
    'and to mark what it is unsure about with a short reason in the user\'s language');
  check(/граф «склад» по ней из /.test(await page.$eval('.card-derive-next', (e) => e.textContent).catch(() => '')) && await page.$('.card-derive-next .derive-wait') !== null
    && await page.$('.card-derive-next .derive-go') === null, 'and the fill step tells of a new graph «склад» on it, its button not there yet: the cards are still open');
  await acceptAll();
  check(/Теперь сделать граф «склад» из этого документа/.test(await page.$eval('.card-derive-next .derive-go', (e) => e.textContent).catch(() => '')), 'decided: it offers the graph');
  const ml0 = await logOf(m0);
  check(/:node-set "role"/.test(ml0) && /:node-set "cell"/.test(ml0) && /:edge-set "role" :receives "delivery"/.test(ml0), 'accepted: the model has the types and relations');
  await script([NODES]);
  await page.click('.card-derive-next .derive-go'); await sleep(2500);
  const d0 = await idOf('склад');
  check(!!d0 && await current() === d0 && new RegExp(':title "склад"(?:, :server\\? true)?, :ontology "' + m0 + '"').test(await reg()),
    'the fill step makes the graph «склад» on the model and opens it');
  check(/Кладовщик/.test(await page.$eval('.cards', (e) => e.textContent).catch(() => '')), 'and the document is read as its content');
  await page.evaluate(() => { const c = [...document.querySelectorAll('.card')].find((c) => /Кладовщик/.test(c.textContent) && c.querySelector('button.primary')); if (c) c.querySelector('button.primary').click(); });
  await sleep(700);
  check(((await logOf(d0)).match(/:node-set "kl" \{[^}]*\}/g) || []).some((x) => /:kind :role/.test(x) && /:status :accepted/.test(x)),
    'a node of the model\'s type is accepted into it');

  // --- «ADD ITS TYPES TO THIS GRAPH'S MODEL»: the open graph's model is editable here ----
  await newChat();
  const DOC2 = path.join(dir, 'стеллажи.md');
  fs.writeFileSync(DOC2, '# Стеллажи\n\nЯчейка стоит на стеллаже.\n');
  await drop(DOC2, [{ types: [{ id: 'rack', label: 'стеллаж', description: 'Где стоят ячейки.' }],
                      relations: [{ id: 'on-rack', label: 'стоит на', from: 'cell', to: 'rack' }] }]);
  const c1 = await choices();
  check(c1.join(',') === 'model,content*,types', 'a document in a data graph: extract, content (chosen), types into its model: ' + c1.join(','));
  check(/склад — онтология/.test(await page.$eval('.card-triage', (e) => e.textContent)), 'the types choice names the model');
  await G.passTriage(page, 'types'); await sleep(1500);
  check(await current() === m0 && (await page.$$('.card-type')).length === 1, 'its types: the model graph opens with the new type as a card');
  check(/Уже в онтологии — типы:[\s\S]*role/.test(((await calls())[0] || {}).system || ''), 'and the model is told the types it has');
  await acceptAll();
  check(/:node-set "rack"/.test(await logOf(m0)) && /:edge-set "cell" :on-rack "rack"/.test(await logOf(m0)), 'accepted into the model');
  await sleep(800);
  check(/:ontology-copy[\s\S]*rack/.test(await logOf(d0)), 'the data graph\'s copy follows the model');

  // --- a data graph on the Learning model: its model is not this device's to change ---
  await G.newGraph(page, BASE, 'Курс склада', 'learning');
  await newChat();
  await drop(DOC, [TYPES]);
  const c2 = await choices();
  check(c2.join(',') === 'model,content*', 'on the read-only Learning model: no «types» choice: ' + c2.join(','));
  await page.click('.card-triage .triage-choice[value="model"]'); await page.click('.card-triage .triage-go'); await sleep(1500);
  const lg = await idOf('Курс склада');
  check(await current() !== lg && (await page.$$('.card-type')).length === 3 && new RegExp(':title "Курс склада"(?:, :server\\? true)?, :ontology "urn:loretile:demo:learning-model"').test(await reg()),
    'extracting a model beside it leaves the open graph on its own model');
  await page.evaluate(() => { [...document.querySelectorAll('.card-derive-next ~ .card button:not(.primary), .card-type button:not(.primary)')].forEach((b) => b.click()); }); await sleep(200);

  // --- «MODEL ONLY» in the «new graph» form --------------------------------------
  const before = (await reg()).match(/:id "/g).length;
  await G.newGraph(page, BASE, 'Только онтология', 'model-only');
  const mo = await idOf('Только онтология');
  check(!!mo && await current() === mo && (await reg()).match(/:id "/g).length === before + 1 && /:ontology "ontology"/.test((await reg()).split(mo)[1] || ''),
    '«Ontology only»: one model graph, opened — no data graph');
  check(await page.evaluate(() => location.hash.replace(/^#\/g\/[^/]+/, '#').replace(/^#$/, '#/')) === '#/', 'on its map');

  // --- the assistant creates a model from words: one tap, then the design as cards ----
  await G.openGraph(page, BASE, /^склад$/);
  await newChat();
  await script([{ concepts: [], note: 'Создам онтологию.', actions: [{ name: 'create-model', args: { title: 'Библиотека', about: 'книги и читатели', data: 'yes' } }] }]);
  await page.type('.composer textarea', 'создай онтологию для библиотеки'); await page.click('.composer .chat-sendbtn'); await sleep(1500);
  check(/create-model/.test(((await calls())[0] || {}).system || ''), 'the assistant is offered create-model');
  const card = await page.$eval('.card-action', (e) => e.textContent).catch(() => '');
  check(/Создать онтологию «Библиотека» и граф данных по ней/.test(card), 'an action card: «Create the model … and a data graph on it»: ' + card);
  check(!(await idOf('Библиотека — онтология')), 'nothing is made before the tap');
  await script([{ types: [{ id: 'book', label: 'книга', description: 'Что выдают.', implements: ['catalogued'], fields: { isbn: { value: 'isbn', required: true } } },
                          { id: 'reader', label: 'читатель', description: 'Кто берёт.' }],
                  interfaces: [{ id: 'catalogued', label: 'в каталоге', description: 'Есть в каталоге.', fields: { shelf: { value: 'text' } } }],
                  value_types: [{ id: 'isbn', label: 'ISBN', description: 'Номер книги.', base: 'text', pattern: '^[0-9-]{10,17}$' }],
                  relations: [{ id: 'borrows', label: 'берёт', inverse: 'выдана', from: 'reader', to: 'book' }], note: 'Онтология библиотеки.' }]);
  await page.click('.card-action .action-do'); await sleep(2000);
  const lm = await idOf('Библиотека — онтология'), ld = await idOf('Библиотека');
  check(!!lm && !!ld && await current() === lm && new RegExp(':title "Библиотека"(?:, :server\\? true)?, :ontology "' + lm + '"').test(await reg()),
    'one tap: the model «Библиотека — онтология» open, its data graph «Библиотека» bound to it');
  const dc = (await calls())[0] || {};
  check(/Спроектируй онтологию «Библиотека — онтология»: книги и читатели/.test(dc.user || '') && /Принципы проектирования/.test(dc.system || ''),
    'the model is asked to design it by the principles');
  const kinds = await page.$$eval('.card-type', (cs) => cs.map((c) => c.className));
  check(kinds.length === 4 && kinds.some((k) => /card-interface/.test(k)) && kinds.some((k) => /card-value-type/.test(k)) && (await page.$$('.card-relation')).length === 1,
    'types, shared fields, a value format and a relation come as cards');
  check(/Проверю онтологию, когда карточки разобраны/.test(await page.$eval('.card-model-check', (e) => e.textContent).catch(() => '')), 'the model check waits for them');
  await acceptAll(); await sleep(500);
  const mc = await page.$eval('.card-model-check', (e) => e.textContent).catch(() => '');
  check(/Онтология считается: типов 2/.test(mc), 'decided: the model check says the model calculates: ' + mc.slice(0, 120));
  await page.click('.card-model-check .model-check-data'); await sleep(800);
  check(await current() === ld, '«Open «Библиотека»» opens the data graph');

  // --- /ontology (ru /онтология): the person's own command, then the design ----------
  await newChat();
  const box = '.composer textarea';
  const clear = async () => { await page.focus(box); await page.keyboard.down('Control'); await page.keyboard.press('a'); await page.keyboard.up('Control'); await page.keyboard.press('Backspace'); };
  await page.type(box, '/онто'); await sleep(200);
  const rows = await page.$$eval('.chat-complete li', (ls) => ls.map((l) => l.querySelector('.cc-label').textContent));
  check(rows[0] === '/ontology', '«/онто» completes to /ontology: ' + rows.join(' '));
  await clear();
  await script([{ types: [{ id: 'room', label: 'комната', description: 'Где живут.' }], relations: [], note: 'ок' }]);
  await page.type(box, '/онтология Гостиница'); await page.keyboard.press('Escape'); await page.keyboard.press('Enter'); await sleep(1500);
  const hm = await idOf('Гостиница');
  check(!!hm && await current() === hm && /:ontology "ontology"/.test((await reg()).split(hm)[1] || ''), '/онтология Гостиница: a model graph «Гостиница», open');
  check(/Спроектируй онтологию «Гостиница»/.test(((await calls())[0] || {}).user || '') && (await page.$$('.card-type')).length === 1 && await page.$('.card-model-check') !== null,
    'and its design comes as cards, the model check pinned');
  await clear();
  await script([{ types: [], relations: [], note: 'ок' }]);
  await page.type(box, '/onto Парк'); await page.keyboard.press('Escape'); await page.keyboard.press('Enter'); await sleep(1200);
  check(!!(await idOf('Парк')), '«/onto Парк» runs /ontology too');

  // --- WHAT THE MODEL DESCRIBES: asked only for a reading into a model ----------------
  await G.openGraph(page, BASE, /^склад$/);
  await newChat();
  const BIZ = path.join(dir, 'скидки.md');
  fs.writeFileSync(BIZ, '# Скидки\n\nМенеджер просит скидку для клиента в CRM. Руководитель согласует её.\n');
  await drop(BIZ, [TYPES]);
  check((await choices()).join(',') === 'model,content*,types' && (await lenses()).length === 0, 'adding content: the card does not ask what a model describes');
  await page.click('.card-triage .triage-choice[value="types"]'); await sleep(200);
  check((await lenses()).join(',') === 'data*,business,own', '«Add its types to this graph\'s model»: it asks');
  await page.click('.card-triage .triage-choice[value="model"]'); await sleep(200);
  check((await lenses()).join(',') === 'data*,business,own', '«Extract an ontology from it»: it asks');
  await page.click('.card-triage .triage-own'); await page.type('.card-triage .triage-own', 'кто согласует скидки и в какой системе');
  check((await lenses()).join(',') === 'data,business,own*', 'typing into «In my own words…» picks it');
  await page.click('.card-triage .triage-go'); await sleep(1500);
  const oc = (await calls())[0] || {};
  check(!!(await idOf('скидки — онтология')) && /словами автора: «кто согласует скидки и в какой системе»/.test(oc.system || '') && !/КАК РАБОТАЕТ БИЗНЕС/.test(oc.system || ''),
    'own words reach the model call with the document');

  // how the business works: its block in every part's call, the words typed before
  // attaching beside the document, and the choice kept by a reading that continues
  await G.openGraph(page, BASE, /^склад$/);
  await newChat();
  const LONG = path.join(dir, 'продажи.md');
  fs.writeFileSync(LONG, '# Продажи\n\n' + 'Менеджер принимает заказ клиента в CRM, бухгалтер выставляет счёт.\n\n'.repeat(500));
  await script([TYPES, 'this is not JSON']);
  await page.type('.composer textarea', 'это наш отдел продаж');
  await (await page.$('.composer input[type=file]')).uploadFile(LONG); await sleep(1200);
  check((await calls()).length === 0 && /продажи\.md/.test(await page.$eval('.card-triage', (e) => e.textContent).catch(() => '')), 'attached with words typed first: the file card, no call yet');
  await page.click('.card-triage .triage-choice[value="model"]'); await sleep(100);
  await page.click('.card-triage .triage-perspective[value="business"]'); await sleep(100);
  await page.click('.card-triage .triage-go');
  for (let i = 0; i < 60 && !(await page.$('.reading-resume .resume-failed')); i++) await sleep(250);
  const bc = await calls();
  const biz = (c) => /КАК РАБОТАЕТ БИЗНЕС/.test(c.system || '') && /BusinessObject/.test(c.system || '') && /УЗЛЫ типа BusinessObject/.test(c.system || '');
  check(bc.length === 2 && bc.every(biz), 'the business choice puts its prompt block in each part\'s model call: ' + bc.length);
  check(bc.length > 0 && /это наш отдел продаж/.test(bc[0].user || '') && /Материал из файла «продажи\.md», часть 1 из 2/.test(bc[0].user || ''),
    'and the words typed before attaching go with the document');
  check(/:perspective "business"/.test(await page.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.chat.reading)))), 'the reading keeps the choice');
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
  if (!(await page.$('.reading-resume'))) { await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(600); }
  await script([{ types: [{ id: 'invoice', label: 'счёт', description: 'Что платят.' }], relations: [] }]);
  await page.click('.reading-resume .resume-failed'); await sleep(500);
  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  const rc = await calls();
  check(rc.length === 1 && biz(rc[0]) && /часть 2 из 2/.test(rc[0].user || '') && /Сводка того, что уже предложено/.test(rc[0].system || ''),
    'after a reload, re-reading the failed part keeps the choice beside the digest');

  // --- «ACCEPT EVERYTHING IT PROPOSES» (2026-12-15): a model, then its graph, with no taps ---
  // the interface before the type that implements it, the types before the relation;
  // a value type whose limits cross is refused and stays with why; the fill card carries
  // the choice; the data graph's nodes, then the link, go in — a node missing a required
  // field stays; nothing is marked reviewed
  await G.openGraph(page, BASE, /^склад$/);
  await newChat();
  const RENT = path.join(dir, 'аренда.md');
  fs.writeFileSync(RENT, '# Аренда\n\nАрендатор Иван снимает Офис. Квартира пока пустует.\n');
  const RENT_TYPES = {
    types: [{ id: 'tenant', label: 'арендатор', description: 'Кто снимает.', implements: ['party'] },
            { id: 'premises', label: 'помещение', description: 'Что сдают.', fields: { area: { value: 'number', required: true } } },
            // the model unsure (2026-12-16: «Any uncertainty — show a card»): never accepted by itself
            { id: 'broker', label: 'посредник', description: 'Кто сводит стороны.', unsure: 'не ясно, человек это или фирма', evidence: 'посредник сводит стороны' }],
    interfaces: [{ id: 'party', label: 'сторона', description: 'Сторона договора.' }],
    value_types: [{ id: 'qty', label: 'Количество', description: 'Сколько.', base: 'number', min: 10, max: 1 }],
    relations: [{ id: 'rents', label: 'снимает', inverse: 'сдаётся', from: 'tenant', to: 'premises' },
                { id: 'manages', label: 'управляет', from: 'tenant', to: 'premises', unsure: 'направление связи — догадка' },
                // sure itself, but it would bring the unsure type along: held with it
                { id: 'represents', label: 'представляет', from: 'broker', to: 'tenant' }], note: 'Аренда.' };
  await drop(RENT, [RENT_TYPES]);
  await page.click('.card-triage .triage-choice[value="model"]'); await sleep(100);
  await page.click('.card-triage .triage-auto'); await sleep(100);
  await page.click('.card-triage .triage-go'); await sleep(1500);
  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  await sleep(800);
  const rm = await idOf('аренда — онтология');
  const rml = await logOf(rm);
  check(!!rm && /:node-set "party"/.test(rml) && /:node-set "tenant"/.test(rml) && /:node-set "premises"/.test(rml) && /:edge-set "tenant" :rents "premises"/.test(rml),
    'ticked: the interface, the types and the relation are accepted with no taps');
  check(rml.indexOf(':node-set "party"') < rml.indexOf(':node-set "tenant"') && rml.indexOf(':node-set "premises"') < rml.indexOf(':edge-set "tenant" :rents'),
    'dependencies first: the interface before its type, the types before the relation');
  const left = await page.$$eval('.cards .card', (cs) => cs.map((c) => c.className + ' ' + c.textContent));
  check(!/:node-set "qty"/.test(rml) && left.some((c) => /card-value-type/.test(c) && /Количество/.test(c)) && await page.$('.cards .card-refused') !== null,
    'the refused value type stays as a card, with why: ' + await page.$eval('.cards .card-refused', (e) => e.textContent).catch(() => '(none)'));
  check(!/:node-set "broker"/.test(rml) && !/:manages/.test(rml) && !/:represents/.test(rml),
    'what the model is unsure about is not accepted — nor a relation that would bring it along');
  const cardOf = (re) => left.find((c) => re.test(c)) || '';
  check(/ИИ не уверен: не ясно, человек это или фирма/.test(cardOf(/посредник/)) && /ИИ не уверен: направление связи — догадка/.test(cardOf(/—управляет→/))
        && await page.$$eval('.cards .card-unsure', (es) => es.length) === 2,
    'the unsure type and relation stay as cards, the reason said on each');
  check(/Принято 4, осталось 4\./.test(await msgs()), 'the closing message: «Accepted 4, left 4» — the unsure ones counted as left');
  check(/^3 — посмотрите сами/.test(await page.$eval('.accept-all-held', (e) => e.textContent).catch(() => '')) && await page.$('.accept-all-topics, .accept-all-links') === null,
    '«Accept all» offers none of them: 3 to check by hand');
  check(await page.$eval('.card-derive-next .triage-auto', (e) => e.checked).catch(() => false), 'the fill card carries the choice, ticked');
  // AUTO MODE PUTS WHAT IT HOLDS BACK TO COLLEAGUES (2026-12-16): the unsure type and relation each
  // start a conversation on the model graph, in the assistant's words, the passage as the source —
  // not the relation that only brings the unsure type along
  const talkOf = async (g) => (await (await app.op('conversations', { graph: g, op: 'list' })).json()).conversations;
  let mtalk = [];
  for (let i = 0; i < 20 && mtalk.length < 2; i++) { mtalk = await talkOf(rm); if (mtalk.length < 2) await sleep(250); }
  const onBroker = mtalk.find((c) => /тип «посредник»/.test(c.messages[0].text));
  const onManages = mtalk.find((c) => /управляет/.test(c.messages[0].text));
  check(mtalk.length === 2 && onBroker && onBroker.target.kind === 'graph' && onBroker.messages[0].author === 'assistant'
        && /ИИ не уверен: не ясно, человек это или фирма/.test(onBroker.messages[0].text) && onBroker.messages[0].source === 'посредник сводит стороны',
    'the unsure type: a conversation on the model graph — what, why, the passage: ' + JSON.stringify(mtalk.map((c) => [c.target, c.messages[0].text, c.messages[0].source])));
  check(onManages && onManages.target.kind === 'graph' && /направление связи — догадка/.test(onManages.messages[0].text), 'the unsure relation: one too');
  // accepted by hand, the unsure type goes in as usual — its conversation resolved with the note
  await page.evaluate(() => { const c = [...document.querySelectorAll('.cards .card-type')].find((c) => /посредник/.test(c.textContent)); if (c) c.querySelector('.type-accept').click(); });
  await sleep(700);
  check(/:node-set "broker"/.test(await logOf(rm)), 'accepted by hand, the unsure type goes in');
  // the refused card and the rest are the person's: discarded, the fill step opens
  for (const sel of ['.cards .card-value-type', '.cards .card-relation', '.cards .card-relation']) {
    await page.evaluate((sel) => { const c = [...document.querySelectorAll(sel)][0]; if (c) [...c.querySelectorAll('button')].find((b) => !b.classList.contains('primary')).click(); }, sel);
    await sleep(300);
  }
  for (let i = 0; i < 20 && (await talkOf(rm)).some((c) => c.status === 'open'); i++) await sleep(250);
  mtalk = await talkOf(rm);
  const noteOf = (id) => ((mtalk.find((c) => c.id === id) || {}).resolved || {}).note || '';
  check(/^Принял\(а\): /.test(noteOf(onBroker.id)) && /^Отклонил\(а\): /.test(noteOf(onManages.id)),
    'deciding the held cards resolves their conversations: «Принял(а): …», «Отклонил(а): …»: ' + noteOf(onBroker.id) + ' | ' + noteOf(onManages.id));
  await script([{ concepts: [{ id: 'ivan', title: 'Иван', type: 'tenant', definition: 'Арендатор, снимает Офис.' },
                             { id: 'office', title: 'Офис', type: 'premises', definition: 'Помещение.', properties: { area: 40 } },
                             { id: 'flat', title: 'Квартира', type: 'premises', definition: 'Пустует.' }],
                 // material is not this graph's (no course, not «Обучение»): dropped; the question to the expert is kept
                 objects: [{ concept: 'ivan', kind: 'explanation', level: 'novice', text: 'Подробности об Иване' }],
                 questions: [{ concept: 'office', question: 'Кто владелец офиса?', evidence: 'снимает Офис' }] },
                { edges: [{ from: 'ivan', to: 'office', type: 'rents', why: 'Иван снимает Офис' }] }]);
  await page.click('.card-derive-next .derive-go'); await sleep(2500);
  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  await sleep(800);
  const rd = await idOf('аренда');
  const rdl = await logOf(rd);
  const accepted = (id) => new RegExp(':node-set "' + id + '" \\{[^\\]]*:status :accepted').test(rdl);
  check(!!rd && await current() === rd && accepted('ivan') && accepted('office'), 'the fill step reads with the choice: the nodes are accepted with no taps');
  check(/:edge-set "ivan" :rents "office" \{[^}]*:status :accepted/.test(rdl), 'and the link, once its nodes are in');
  check(!accepted('flat') && /Квартира/.test(await page.$eval('.cards', (e) => e.textContent).catch(() => '')) && await page.$('.cards .card-refused') !== null,
    'a node missing a required field stays as a card, with why');
  check(/Принято 3, осталось 1\./.test(await msgs()), 'the closing message: «Accepted 3, left 1»');
  let talk = [];
  for (let i = 0; i < 20 && !talk.length; i++) { talk = (await (await app.op('conversations', { graph: rd, op: 'list' })).json()).conversations; if (!talk.length) await sleep(250); }
  check(talk.some((c) => c.target.id === 'office' && c.status === 'open' && c.messages[0].text === 'Кто владелец офиса?' && c.messages[0].author === 'assistant' && c.messages[0].source === 'снимает Офис'),
    'the question to the expert rides in with its node: an open conversation on it, in the assistant\'s words, the passage as its source — not hidden');
  const fillCall = ((await calls()).find((c) => /Выдели из присланного/.test(c.system || '')) || {}).system || '';
  check(!!fillCall && !/"objects"/.test(fillCall) && /Учебных материалов и вопросов для проверки знаний не предлагай/.test(fillCall)
        && !/Подробности об Иване/.test(rdl) && !/:is :object/.test(rdl),
    'a graph with no course, not on «Обучение»: the reading asks for no material, and none is written');
  const rv = await (await app.op('review', { graph: rd })).json();
  check(rv.topics === 2 && rv.reviewed === 0, 'nothing accepted by itself is marked reviewed: ' + JSON.stringify(rv));

  // --- A TYPED DOCUMENT'S RELATIONS (2026-12-22: «types appear, no relations between them») ---
  // test/fixtures/cew.docx, a process description that names ten kinds of things, their fields and,
  // in its own section, how they link. The reply is what a capable model writes, with the ends of
  // its relations spelt as real ones do: a label («Portfolio segment»), another case (THRESHOLD,
  // ActionPlan, action_plan), a list (an array, «a|b»), an interface's label, no inverse. Before,
  // every such end became a bare new type and the real types stayed unlinked.
  const CEW = path.join(__dirname, 'fixtures', 'cew.docx');
  const f = (value, more) => Object.assign({ value }, more || {});
  const T = (id, label, description, fields, more) => Object.assign({ id, label, description, evidence: label + '. ' + description, identity: Object.keys(fields)[0], fields }, more || {});
  const CEW_TYPES = {
    types: [T('borrower', 'Borrower', 'A bank customer whose credit quality is monitored.', { 'borrower-id': f('text', { required: true }), name: f('text'), 'borrower-type': f('text', { required: true, enum: ['corporate', 'financial institution', 'sovereign'] }), 'customer-status': f('customer-status', { required: true }) }, { implements: ['monitored-subject'] }),
            T('portfolio-segment', 'Portfolio segment', 'A group of borrowers monitored as a whole.', { 'segment-code': f('text', { required: true }), name: f('text'), 'segment-kind': f('text', { required: true, enum: ['industry', 'country'] }) }, { implements: ['monitored-subject'] }),
            T('indicator', 'Indicator', 'A measurable early-warning metric of credit deterioration.', { 'indicator-code': f('text', { required: true }), name: f('text', { required: true }), unit: f('text') }),
            T('threshold', 'Threshold', 'A limit value of an indicator.', { 'threshold-id': f('text', { required: true }), 'limit-value': f('number', { required: true }), direction: f('text', { required: true, enum: ['above', 'below'] }), severity: f('severity', { required: true }), 'target-status': f('customer-status') }),
            T('signal', 'Signal', 'A single observed breach of a threshold.', { 'signal-id': f('text', { required: true }), 'observed-value': f('number', { required: true }), 'observed-at': f('date-time', { required: true }) }),
            T('alert', 'Alert', 'A notification raised from signals that needs review by a role.', { 'alert-id': f('text', { required: true }), 'raised-at': f('date-time', { required: true }), 'alert-state': f('text', { required: true, enum: ['open', 'in review', 'closed'] }), severity: f('severity', { required: true }) }),
            T('action-plan', 'Action plan', 'A set of measures that follows an alert.', { 'plan-id': f('text', { required: true }), 'due-date': f('date-time', { required: true }), description: f('text') }),
            T('role', 'Role', 'A reviewing function in the bank.', { 'role-code': f('text', { required: true }), name: f('text', { required: true }) }),
            T('person', 'Person', 'A bank employee who holds roles.', { 'person-id': f('text', { required: true }), name: f('text', { required: true }) }),
            T('internal-policy', 'Internal policy', 'A bank policy that governs thresholds and action plans.', { 'policy-id': f('text', { required: true }), name: f('text', { required: true }) })],
    interfaces: [{ id: 'monitored-subject', label: 'Monitored subject', description: 'What signals and alerts are about.', evidence: 'Borrowers and portfolio segments share one role' }],
    // «Severity: low, medium, high, critical (to confirm)» — the model is unsure, as it should be
    value_types: [{ id: 'severity', label: 'Severity', description: 'One shared scale.', base: 'text', enum: ['low', 'medium', 'high', 'critical'], unsure: 'the scale is marked «to confirm»' },
                  { id: 'customer-status', label: 'Customer status', description: 'A borrower\'s status.', base: 'text', enum: ['standard', 'watch', 'pre-workout', 'early workout', 'late workout'] }],
    relations: [{ id: 'belongs-to', label: 'belongs to', inverse: 'includes', from: 'Borrower', to: 'Portfolio segment', evidence: 'A borrower belongs to portfolio segments.' },
                { id: 'has-threshold', label: 'has threshold', inverse: 'is the threshold of', from: 'Indicator', to: 'THRESHOLD', evidence: 'An indicator has thresholds.' },
                { id: 'breaches', label: 'breaches', inverse: 'is breached by', from: 'signal', to: 'threshold', evidence: 'A signal breaches a threshold.' },
                { id: 'observed-on', label: 'is observed on', from: 'Signal', to: 'Monitored subject', evidence: 'A signal is observed on a borrower or a portfolio segment.' },
                { id: 'raised-from', label: 'is raised from', inverse: 'raises', from: 'alert', to: 'signal', evidence: 'An alert is raised from signals.' },
                { id: 'concerns', label: 'concerns', from: 'alert', to: ['borrower', 'portfolio-segment'], evidence: 'An alert concerns a borrower or a portfolio segment.' },
                { id: 'reviews', label: 'reviews', inverse: 'is reviewed by', from: 'Role', to: 'Alert', evidence: 'A role reviews alerts.' },
                { id: 'holds', label: 'holds', inverse: 'is held by', from: 'PERSON', to: 'role', evidence: 'A person holds roles.' },
                { id: 'follows', label: 'follows', inverse: 'is followed by', from: 'ActionPlan', to: 'alert', evidence: 'An action plan follows an alert.' },
                { id: 'responsible', label: 'is the responsibility of', inverse: 'is responsible for', from: 'action_plan', to: 'Person', evidence: 'An action plan is the responsibility of a person.' },
                { id: 'governed-by', label: 'is governed by', inverse: 'governs', from: 'threshold|action-plan', to: 'Internal policy', evidence: 'Thresholds and action plans are governed by an internal policy.' }],
    note: 'Credit early warning.' };
  const RELS = ['"borrower" :belongs-to "portfolio-segment"', '"indicator" :has-threshold "threshold"', '"signal" :breaches "threshold"', '"signal" :observed-on "monitored-subject"',
    '"alert" :raised-from "signal"', '"alert" :concerns "borrower"', '"alert" :concerns "portfolio-segment"', '"role" :reviews "alert"', '"person" :holds "role"',
    '"action-plan" :follows "alert"', '"action-plan" :responsible "person"', '"threshold" :governed-by "internal-policy"', '"action-plan" :governed-by "internal-policy"'];
  const OWN = ['borrower', 'portfolio-segment', 'indicator', 'threshold', 'signal', 'alert', 'action-plan', 'role', 'person', 'internal-policy', 'monitored-subject', 'severity', 'customer-status'];
  const settled = async (re) => { for (let i = 0; i < 80 && (await page.$('.intake-progress') || !re.test(await msgs())); i++) await sleep(250); await sleep(500); };
  const cewOf = async (title) => {
    const id = await idOf(title); const l = await logOf(id);
    const rels = RELS.filter((r) => l.includes(':edge-set ' + r));
    const extra = [...new Set((l.match(/:node-set "[^"]+"/g) || []).map((x) => x.slice(11, -1)))].filter((n) => !OWN.includes(n));
    return { id, l, rels, extra };
  };
  await G.openGraph(page, BASE, /^склад$/);
  await newChat();
  await drop(CEW, [CEW_TYPES]);
  await page.click('.card-triage .triage-choice[value="model"]'); await page.click('.card-triage .triage-auto'); await page.click('.card-triage .triage-go');
  await settled(/Принято \d+, осталось \d+/);
  const cc = (await calls())[0] || {};
  check(/"relations":\[\{"id":"slug"[^\n]*"from":"id типа или интерфейса"/.test(cc.system || '') && /How these things are linked/.test(cc.user || '') && /A signal breaches a threshold/.test(cc.user || ''),
    'the docx is read as text and the model is asked for relations between the types');
  let cw = await cewOf('cew — онтология');
  // Threshold and Alert are held behind the unsure Severity: their relations wait for them
  const heldRels = RELS.filter((r) => /"(threshold|alert)"/.test(r));
  check(cw.rels.length === RELS.length - heldRels.length && heldRels.every((r) => !cw.l.includes(':edge-set ' + r)),
    'every relation joins the types it names — by label, another case, a list — but one to a held type waits: ' + cw.rels.length + '/' + (RELS.length - heldRels.length));
  check(cw.extra.length === 0, 'and no end becomes a bare type of its own: ' + cw.extra.join(', '));
  // an unsure value type, accepted by hand, goes in — its doubt is no declaration key
  await page.evaluate(() => { const c = [...document.querySelectorAll('.cards .card-value-type')].find((c) => /Severity/.test(c.textContent)); if (c) c.querySelector('.type-accept').click(); });
  await sleep(900);
  check(/:node-set "severity"/.test(await logOf(cw.id)), 'the unsure value type, accepted by hand, is written');
  await acceptAll();
  cw = await cewOf('cew — онтология');
  check(cw.rels.length === RELS.length && cw.extra.length === 0, 'then the held types and their relations: ' + cw.rels.length + '/' + RELS.length + ' ' + cw.extra.join(', '));
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(2500);
  const drawn = await page.evaluate(() => [document.querySelectorAll('svg.graph path.edge').length, [...document.querySelectorAll('svg.graph .edge-text')].map((e) => e.textContent)]);
  check(drawn[0] >= RELS.length + 2 && ['belongs to', 'breaches', 'concerns', 'is governed by'].every((w) => drawn[1].includes(w)), 'the ontology\'s map draws them: ' + drawn[0] + ' links');

  // a reply cut at the output cap: the document is read again in halves, and the second half's
  // relations (by label) join the first half's types — the whole part failed before
  await G.openGraph(page, BASE, /^склад$/);
  await newChat();
  const half1 = { types: CEW_TYPES.types.map((t) => ({ id: t.id, label: t.label, description: t.description })), relations: CEW_TYPES.relations.slice(0, 8).map((r) => Object.assign({}, r, { to: r.to === 'Monitored subject' ? 'borrower|portfolio-segment' : r.to })) };
  const half2 = { types: [], relations: CEW_TYPES.relations.slice(8) };
  const whole = JSON.stringify(CEW_TYPES);
  await drop(CEW, [whole.slice(0, whole.indexOf('"follows"')), half1, half2]);   // cut among the relations
  await page.click('.card-triage .triage-choice[value="model"]'); await page.click('.card-triage .triage-auto'); await page.click('.card-triage .triage-go');
  await settled(/Принято \d+, осталось \d+/);
  const ids = [...(await reg()).matchAll(/:id "([^"]+)", :title "cew — онтология"/g)].map((m) => m[1]);
  const l2 = await logOf(await current());
  check(ids.length === 2 && ids[1] === await current() && /ответ не уместился — читаю эту часть двумя половинами/.test(await msgs()) && (await calls()).length >= 3,
    'a second model from the same file; the cut reply said, the part read again in smaller parts: ' + ids.length + ' models, ' + (await calls()).length + ' calls');
  check(['"action-plan" :follows "alert"', '"action-plan" :responsible "person"', '"threshold" :governed-by "internal-policy"', '"borrower" :belongs-to "portfolio-segment"'].every((r) => l2.includes(':edge-set ' + r)),
    'a cut reply: read in halves, the second half\'s relations join the first half\'s types: ' + ((await calls()).length) + ' calls');

  // a REAL model's reply (2026-12-22 evals, test/fixtures/cew-reply.json): it marks interfaces and a
  // value type it named itself unsure, so «Accept everything» holds the types behind them. Before, the
  // relations between those held types went in anyway and wrote each end as a title-only stub: the
  // real types, accepted later, had most relations missing (relations 0.29). Now a relation waits for
  // its ends, and accepting a held one by hand brings its end types along with their fields.
  const REAL = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures', 'cew-reply.json'), 'utf8'));
  await G.openGraph(page, BASE, /^склад$/);
  await newChat();
  await drop(CEW, [REAL]);
  await page.click('.card-triage .triage-choice[value="model"]'); await page.click('.card-triage .triage-auto'); await page.click('.card-triage .triage-go');
  await settled(/Принято \d+, осталось \d+/);
  const rm3 = await current();
  const stubs = (l) => (l.match(/:node-set "[^"]+" \{:title "[^"]*"\}/g) || []);
  let l3 = await logOf(rm3);
  check(stubs(l3).length === 0 && /:node-set "person"/.test(l3) && /:edge-set "person" :holds "role"/.test(l3) && !/:edge-set "role" :reviews "alert"/.test(l3) && !/:node-set "alert"/.test(l3),
    'a real reply in auto mode: no stub types, a relation between accepted types goes in, one to a held type waits: ' + stubs(l3).join(' '));
  check(/Примет с собой: [^|]*Alert/.test(await page.$eval('.cards', (e) => e.textContent).catch(() => '')), 'a held relation card says which types it brings along');
  for (let i = 0; i < 60; i++) {
    const did = await page.evaluate(() => {
      const c = [...document.querySelectorAll('.cards .card-type, .cards .card-relation')].find((c) => !(c.nextElementSibling && c.nextElementSibling.matches('.card-refused')));
      if (!c) return false;
      c.querySelector('.type-accept, .relation-accept').click(); return true;
    });
    if (!did) break;
    await sleep(700);
  }
  l3 = await logOf(rm3);
  const want = REAL.relations.map((r) => `:edge-set "${r.from}" :${r.id} "${r.to}"`);
  const missing = want.filter((r) => !l3.includes(r));
  check(missing.length === 0 && stubs(l3).length === 0 && (await page.$$('.cards .card-refused')).length === 0,
    'the held cards accepted by hand: every relation is in, on the real types, none refused: missing ' + missing.join('; '));

  // another real reply (2026-12-22 evals, cew × file #2, test/fixtures/cew-reply-held.json — rebuilt
  // from the run's record): an unsure interface (Named) that most types implement through Monitored
  // subject. A build without `ends-wait` wrote 8 relations onto bare stubs of their held types
  // (monitored-subject among them, fields 0.08). Now nothing the relations name is made up: the held
  // types stay cards, and a relation to an end no card declares (credit-officer) has no accept.
  const HELD = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures', 'cew-reply-held.json'), 'utf8'));
  await G.openGraph(page, BASE, /^склад$/);
  await newChat();
  await drop(CEW, [HELD]);
  await page.click('.card-triage .triage-choice[value="model"]'); await page.click('.card-triage .triage-auto'); await page.click('.card-triage .triage-go');
  await settled(/Принято \d+, осталось \d+/);
  const rm4 = await current();
  let l4 = await logOf(rm4);
  check(stubs(l4).length === 0 && /:node-set "action-plan"/.test(l4) && !/:node-set "(borrower|alert|monitored-subject|credit-officer)"/.test(l4) && !/:edge-set "alert" :concerns/.test(l4),
    'a real reply behind an unsure interface: no relation writes its held ends as stubs: ' + stubs(l4).join(' '));
  // its accept called as a tap would: refused by the guard, nothing written for the end
  const tapped = await page.evaluate(async () => {
    const c = cljs.core.into_array(cljs.core.deref(loretile.chat.cards)).find((c) => cljs.core.get(cljs.core.get(c, cljs.core.keyword('data')), cljs.core.keyword('id')) === 'assessed-by');
    return c ? String(await loretile.chat.accept_BANG_(c)) : 'no card';
  });
  check(/endpoint|missing/i.test(tapped) && !/"credit-officer"/.test(await logOf(rm4)), 'a relation to an undeclared end, accepted, is refused — never a stub type: ' + tapped);
  for (let i = 0; i < 60; i++) {
    const did = await page.evaluate(() => {
      const c = [...document.querySelectorAll('.cards .card-type, .cards .card-relation')].find((c) => c.querySelector('.type-accept, .relation-accept') && !(c.nextElementSibling && c.nextElementSibling.matches('.card-refused')));
      if (!c) return false;
      c.querySelector('.type-accept, .relation-accept').click(); return true;
    });
    if (!did) break;
    await sleep(700);
  }
  l4 = await logOf(rm4);
  check(stubs(l4).length === 0 && /:edge-set "alert" :concerns "monitored-subject"/.test(l4) && /:node-set "monitored-subject" \{[^}]*:kind :interface/.test(l4) && !/"credit-officer"/.test(l4),
    'accepted by hand: the relations go in with their declared ends, the undeclared one is never written: ' + stubs(l4).join(' '));
  const undeclared = await page.evaluate(() => { const c = [...document.querySelectorAll('.cards .card-relation')].find((c) => /is assessed by/.test(c.textContent)); return c ? [!!c.querySelector('.relation-accept'), !!c.querySelector('.card-bare')] : null; });
  check(undeclared && !undeclared[0] && undeclared[1], 'and its card says so, with no accept: ' + JSON.stringify(undeclared));

  await browser.close();
  await app.stop();
  fs.rmSync(dir, { recursive: true, force: true });
  console.log(failures ? 'EXTRACT MODEL CHECK FAILED' : 'EXTRACT MODEL CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
