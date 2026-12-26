// The assistant designs by the principles (loretile.design, wiki/Typed-Ontology.md):
// in an ONTOLOGY GRAPH its prompt carries the principles and how to write
// declarations, and a proposed interface with its fields is stored as one; in a
// typed DATA GRAPH its prompt carries how a graph is filled and every type's
// fields, it may call check-model / describe-ontology, a proposed node carries
// its properties, and one missing a required field is refused in words.
// The model is faked in the page. Usage: node test/design-assistant-check.js
const puppeteer = require('puppeteer-core');
const { startApp, live, liveEval } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:releases', DEL = 'urn:test:delivery';
const digest = '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  // a typed ontology and a data graph bound to it, over the API
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Releases', ontology: 'ontology' },
    nodes: [{ id: 'sha256', type: 'value-type', title: 'SHA-256', properties: { base: 'text', pattern: '^[a-f0-9]{64}$' } },
            { id: 'Digested', type: 'interface', title: 'Digested', properties: { fields: { digest: { value: 'sha256' } } } },
            { id: 'Candidate', title: 'Candidate', definition: 'Сборка, которую можно выпустить.',
              properties: { fields: { digest: { required: true }, environment: { value: 'text', required: true, max: 8 }, manifest_ref: { value: 'text', required: true },
                                       build_number: { value: 'integer', min: 1 }, stable: { value: 'boolean' } } } }],
    edges: [{ from: 'Candidate', relation: 'implements', to: 'Digested' }] })).stored, 'an ontology with a value type, an interface and a type');
  check((await patch({ graph: ONT, id: 'o2', nodes: [{ id: 'Release', title: 'Release' }],
    edges: [{ from: 'Candidate', relation: 'ships-in', to: 'Release', label: 'входит в',
              properties: { min: 1, max: 1, fields: { approved: { value: 'boolean', required: true } } } }] })).stored, 'a relation with a link rule and an edge field');
  check((await patch({ graph: DEL, id: 'd1', create: { title: 'Поставка', ontology: ONT } })).stored, 'a data graph bound to it');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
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
  await page.evaluate((del, ont) => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    localStorage.setItem('loretile-graphs', `[{:id "${del}" :title "Поставка" :ontology "${ont}"} {:id "${ont}" :title "ONT" :ontology "ontology"}]`);
    localStorage.setItem('loretile-graph', `"${del}"`);
  }, DEL, ONT);
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);

  const say = async (text, script) => {
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
    await page.evaluate((s) => { window.__script = s; window.__calls = []; }, script);
    await page.type('.composer textarea', text);
    await page.click('.composer button.primary'); await sleep(1500);
  };
  const accept = async () => { await live(page, '.cards .card button.primary'); await sleep(1500); };

  // --- a typed data graph ---------------------------------------------------------
  const node = (id, props) => ({ concepts: [{ id, type: 'Candidate', title: 'Кандидат ' + id, definition: 'Сборка ' + id + '.', properties: props }], note: 'ок' });
  await say('Кандидат 8 собран в DEV13, манифест manifests/8.json', [{ tools: [{ name: 'check-model', args: {} }] },
    node('c8', { digest, environment: 'DEV13', manifest_ref: 'manifests/8.json' })]);
  const calls = await page.evaluate(() => window.__calls);
  const first = calls[0] || '';
  check(/Как наполнять граф/.test(first) && /Один узел — одна реальная вещь/.test(first), 'the prompt says how a graph is filled (the principles)');
  check(/ПОЛЯ ТИПОВ/.test(first) && /manifest_ref: text, required/.test(first) && /digest: sha256, required, matching \^\[a-f0-9\]\{64\}\$ — from Digested, Candidate/.test(first),
    "and every type's fields, with where each comes from");
  check(/check-model/.test(first) && /describe-ontology/.test(first), 'check-model and describe-ontology are among its tools');
  check(calls.length === 2 && /The ontology calculates/.test(calls[1]), 'the model asked check-model, and read its answer');
  await accept();
  check(/"manifest_ref" "manifests\/8\.json"/.test(await app.events(DEL)), 'a proposed node is stored with its fields, under properties');
  await say('Кандидат 9, окружение не знаю', [node('c9', { digest, manifest_ref: 'manifests/9.json' })]);
  const card9 = await page.$eval('.cards .card', (e) => e.textContent).catch(() => '');
  check(/Не хватает обязательных полей: [^—]*environment/i.test(card9) && await page.$('.cards .card button.primary') === null,
    "a node card missing a required field names it, and has no accept");
  // the assistant's proposals stand on the map as ghosts (required fields wait for acceptance): c9 stays one
  const c9 = await app.op('node', { graph: DEL, id: 'c9' }).then((r) => r.json()).catch(() => null);
  check(c9 && c9.node[0] === 'proposals', 'and stays a proposal — not accepted into the graph');
  const fieldInput = (scope, name) => page.evaluateHandle((sc, n) => {
    const row = [...document.querySelectorAll(sc + ' .field-name')].find((l) => l.dataset.field === n);
    return row && row.closest('.field-head').nextElementSibling;
  }, scope, name);
  await (await fieldInput('.cards .card', 'environment')).type('DEV14');
  await page.keyboard.press('Enter'); await sleep(400);
  check(await page.$('.cards .card .card-missing') === null && await page.$('.cards .card button.primary') !== null,
    'filled in the card, the field is no longer missing and accept appears');
  await accept();
  check(/"c9" \{[^\n]*"environment" "DEV14"/.test(await app.events(DEL)), 'accepted with the field filled in the card');

  // a card's field problems in the app's language (typing's rule codes through i18n),
  // never malli's English: a missing required field, a value past its max typed in
  // the card (a proposal past a max is refused by the write check, so no card has one)
  const cardLines = async () => {
    await (await fieldInput('.cards .card', 'environment')).evaluate((e) => { e.focus(); e.select(); });
    await page.keyboard.type('DEVELOPMENT13'); await sleep(500);
    return JSON.stringify(await page.$$eval('.cards .card .field-row', (rs) => rs.map((r) => [r.querySelector('.field-name').dataset.field,
      [...r.querySelectorAll('.field-problem, .field-why')].map((x) => x.textContent).join(' | ')]).filter((x) => x[1])));
  };
  await say('Кандидат 10, манифеста нет', [node('c10', { digest, environment: 'DEV1' })]);
  const ru = await cardLines();
  check(/"environment","не больше 8 символов"/.test(ru) && /"manifest_ref","обязательное поле"/.test(ru) && !/should|missing|required key/.test(ru),
    'a ru card says a missing required field and a too-long value in Russian: ' + ru);
  await live(page, '.cards .card button:not(.primary)'); await sleep(400);
  await page.evaluate(() => localStorage.setItem('loretile-locale', 'de'));
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(300);
  await say('Kandidat 11', [node('c11', { digest, environment: 'DEV1' })]);
  const de = await cardLines();
  check(/"environment","höchstens 8 Zeichen"/.test(de) && /"manifest_ref","Pflichtfeld/.test(de) && !/should|missing|required key/.test(de),
    'a de card says them in German: ' + de);
  await live(page, '.cards .card button:not(.primary)'); await sleep(400);
  await page.evaluate(() => localStorage.setItem('loretile-locale', 'ru'));
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(300);

  // the node popup: a typed node's fields as a form — inputs by value type, values converted
  await page.goto(app.base + '#/c/c8', { waitUntil: 'networkidle0' }); await sleep(800);
  const form = await page.$eval('.node-props .fields-form', (e) => e.textContent).catch(() => '');
  check(/Build number/.test(form) && /Environment\s\*/.test(form) && await page.$('.node-props .prop-new-key') === null,
    "a typed node's popup shows its type's fields, the required marked, no free grid");
  const bn = await fieldInput('.node-props', 'build_number');
  check(await bn.evaluate((e) => e.type) === 'number', 'an integer field is a number input');
  await bn.type('42'); await page.keyboard.press('Enter'); await sleep(800);
  check(/"build_number" 42[,}]/.test(await app.events(DEL)), 'and its value is written as a number');
  await (await fieldInput('.node-props', 'stable')).click(); await sleep(800);
  check(/"stable" true/.test(await app.events(DEL)), 'a boolean field is a checkbox, written as true');
  const bn2 = await fieldInput('.node-props', 'build_number');
  await bn2.evaluate((e) => { e.value = ''; e.focus(); }); await bn2.type('0'); await sleep(400); await page.keyboard.press('Enter'); await sleep(800);
  const why = await page.$eval('.node-props .field-why', (e) => e.textContent).catch(() => '');
  const evs = await app.events(DEL);
  check(!/"build_number" 0/.test(evs) && why === 'не меньше 1' && await bn2.evaluate((e) => e.getAttribute('aria-invalid')) === 'true',
    'a value below min is said under the field as it is typed, nothing written: ' + why);

  // relation rules: a link a node lacks is named in its popup; an edge's fields are a form
  const gaps = await page.$eval('.link-gaps', (e) => e.textContent).catch(() => '');
  check(/Не хватает связей/.test(gaps) && /Входит в/.test(gaps) && /0\/1/.test(gaps), 'a Candidate with no ships-in edge shows the gap: ' + gaps);
  check((await patch({ graph: DEL, id: 'd-r1', nodes: [{ id: 'r1', type: 'Release', title: 'R1' }],
    edges: [{ from: 'c8', relation: 'ships-in', to: 'r1', properties: { approved: false } }] })).stored, 'an edge c8 → r1');
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(800);
  check(await page.$('.link-gaps') === null, 'and the gap is gone');
  await page.evaluate(() => [...document.querySelectorAll('.links .chip, .node-parts .ref-chip')].find((c) => /R1/.test(c.textContent)).querySelector('.chip-props').click());
  await sleep(400);
  const approved = await fieldInput('.edge-props', 'approved');
  check(approved && await approved.evaluate((e) => e.type) === 'checkbox', "the edge's popup shows its relation's fields as a form");
  await approved.click(); await sleep(800);
  check(/:edge-set "c8" :ships-in "r1" \{:properties \{"approved" true\}\}/.test(await app.events(DEL)), 'a field set there is written on the edge');

  // --- the ontology graph -----------------------------------------------------------
  await page.goto(app.base + '#/g/' + encodeURIComponent(ONT) + '/', { waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);
  await page.evaluate(() => loretile.chat.new_conversation_BANG_()); await sleep(300);   // the sitting belongs to its graph
  await say('Добавь интерфейс для всего, у чего есть имя', [{ types: [], relations: [],
    interfaces: [{ id: 'Named', label: 'Named', description: 'Имеет имя.', fields: { name: { value: 'text', required: true } } }],
    value_types: [{ id: 'semver', label: 'Версия', description: 'Номер версии x.y.z.', base: 'text', pattern: '^[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}$' }],
    note: 'интерфейс Named и тип значения semver' }]);
  const o = (await page.evaluate(() => window.__calls))[0] || '';
  check(/Принципы проектирования онтологии/.test(o) && /Тип не наследует тип/.test(o) && /Каждое поле объявляй ОДИН раз/.test(o),
    'in an ontology graph the prompt carries the design principles');
  check(/interfaces/.test(o) && /value_types/.test(o) && /implements/.test(o) && /fields/.test(o), 'and how to propose interfaces, value types and fields');
  check(await page.$('.card-type.card-interface') !== null && /Поля: name/.test(await page.$eval('.card-interface', (e) => e.textContent)),
    'an interface card shows what it declares');
  // one at a time: an accept re-renders the pile
  for (let i = 0; i < 3 && await page.$('.type-accept'); i++) { await live(page, '.type-accept'); await sleep(1200); }
  const ol = await app.events(ONT);
  check(/:node-set "Named" \{[^}]*:kind :interface/.test(ol) && /"fields" \{"name" \{"value" "text", "required" true\}\}/.test(ol),
    'an accepted interface is stored with its field declarations');
  check(/:node-set "semver" \{[^}]*:kind :value-type/.test(ol) && /"base" "text"/.test(ol), 'and a value type with its base and pattern');

  // an ontology edge's popup: its link rule as min and max
  await page.goto(app.base + '#/c/Candidate', { waitUntil: 'networkidle0' }); await sleep(800);
  await page.evaluate(() => [...document.querySelectorAll('.links .chip')].find((c) => /Release/.test(c.textContent)).querySelector('.chip-props').click());
  await sleep(400);
  const mx = await fieldInput('.edge-props', 'max');
  check(mx && await mx.evaluate((e) => e.value) === '1', "an ontology edge's popup shows its link rule (max 1)");
  await mx.evaluate((e) => { e.value = ''; e.focus(); }); await mx.type('3'); await page.keyboard.press('Enter'); await sleep(800);
  check(/:edge-set "Candidate" :ships-in "Release" \{:properties \{"max" 3\}\}/.test(await app.events(ONT)), 'and is set there, as a number');

  // a whole model proposed; the TYPE card accepted first brings its interface and value type along
  await page.evaluate(() => loretile.chat.new_conversation_BANG_()); await sleep(300);
  await say('Сборка помечается хешем релиза', [{
    types: [{ id: 'Build', label: 'Build', description: 'Сборка.', implements: ['Hashed'], fields: { release_hash: { required: true } } }],
    interfaces: [{ id: 'Hashed', label: 'Hashed', description: 'Помечено хешем.', fields: { release_hash: { value: 'hex64' } } }],
    value_types: [{ id: 'hex64', label: 'hex64', description: '64 шестнадцатеричные цифры.', base: 'text', pattern: '^[a-f0-9]{64}$' }],
    relations: [], note: 'онтология сборки' }]);
  const p2 = (await page.evaluate(() => window.__calls))[0] || '';
  check(/объявления онтологии/.test(p2) && /Digested/.test(p2) && /digest: sha256/.test(p2), 'the assistant sees the model as declared (a field is introduced once)');
  const buildCardText = () => page.evaluate(() => {
    const c = [...document.querySelectorAll('.card-type')].find((x) => /Build/.test(x.querySelector('b').textContent));
    return c ? c.textContent : '';
  });
  check(/Примет с собой: (Hashed, hex64|hex64, Hashed)/.test(await buildCardText()), 'the type card says what it brings along');
  await liveEval(page, () => {
    const c = [...document.querySelectorAll('.card-type')].find((x) => /Build/.test(x.querySelector('b').textContent));
    c.querySelector('.type-accept').click();
  });
  await sleep(1500);
  const l2 = await app.events(ONT);
  check(/:node-set "hex64" \{[^}]*:kind :value-type/.test(l2) && /:node-set "Hashed" \{[^}]*:kind :interface/.test(l2)
        && /:edge-set "Build" :implements "Hashed"/.test(l2) && (await page.$$('.card-type')).length === 0,
    'accepted first, the type brings its interface and value type in one change — written in any order');

  // a proposal for a type that exists: its declared fields stay, new ones are added
  await page.evaluate(() => loretile.chat.new_conversation_BANG_()); await sleep(300);
  await say('У кандидата бывают заметки', [{ types: [{ id: 'Candidate', label: 'Candidate', description: 'Сборка.', fields: { notes: { value: 'text' } } }], relations: [], note: '' }]);
  check(/Объявленные поля сохранятся/.test(await page.$eval('.card-type', (e) => e.textContent)), 'the card says declared fields stay');
  await live(page, '.type-accept'); await sleep(1500);
  const candData = (await app.op('node', { graph: ONT, id: 'Candidate' }).then((r) => r.json())).node[1];
  check(/manifest_ref/.test(candData) && /environment/.test(candData) && /notes/.test(candData), 'accepted, Candidate keeps its fields and gains notes');

  await browser.close();
  await app.stop();
  console.log(failures ? `DESIGN ASSISTANT CHECK FAILED: ${failures}` : 'DESIGN ASSISTANT CHECK OK');
  process.exit(failures ? 1 : 0);
})();
