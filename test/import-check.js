// An ontology from an ontology editor, saved
// as Turtle, comes in through «Загрузить из файла» of the Graphs view (2026-10-23 —
// the reverse of the RDF export; a door of its own again since 2026-12-25): an
// ontology graph, its classes types, its object properties relations; a notice
// says what came in and what of the file did not. A vocabulary in edn (kg/ontologies)
// and a graph's log come through the same door; any other file is refused in plain words.
// The hierarchy («A is a kind of B») and imported ontologies are named as left out. A
// file the server refuses — a log holding personal values, a vocabulary with a name of
// an included ontology — leaves NOTHING: no graph here or on the server, the open one open.
// Usage: node test/import-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'import-'));
const TTL = path.join(dir, 'shop.ttl');
fs.writeFileSync(TTL, `@prefix : <http://example.org/shop#> .
@prefix owl: <http://www.w3.org/2002/07/owl#> .
@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
@prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
<http://example.org/shop> a owl:Ontology ; rdfs:label "Shop"@en , "Магазин"@ru .
:Process a owl:Class ; rdfs:label "process"@en , "процесс"@ru ; rdfs:comment "Последовательность работы."@ru .
:Role a owl:Class ; rdfs:label "роль"@ru .
:performs a owl:ObjectProperty ; rdfs:label "выполняет"@ru ; rdfs:domain :Role ; rdfs:range :Process ; owl:inverseOf :performedBy .
:performedBy a owl:ObjectProperty ; rdfs:label "выполняется"@ru .
:partOf a owl:ObjectProperty ; rdfs:domain :Process ; rdfs:range :Process .
:amount a owl:DatatypeProperty ; rdfs:range xsd:decimal .
`);
const BAD = path.join(dir, 'broken.ttl');
fs.writeFileSync(BAD, '@prefix : <http://x#> .\n:a :b "unclosed .\n');
const NOTES = path.join(dir, 'notes.edn');
fs.writeFileSync(NOTES, 'just some notes about the shop\n');
const TREE = path.join(dir, 'kinds.ttl');
fs.writeFileSync(TREE, `@prefix : <http://example.org/kinds#> .
@prefix owl: <http://www.w3.org/2002/07/owl#> .
@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
<http://example.org/kinds> a owl:Ontology ; rdfs:label "Виды" ; owl:imports <http://example.org/core> .
:Thing a owl:Class . :Loan a owl:Class ; rdfs:subClassOf :Thing . :Mortgage a owl:Class ; rdfs:subClassOf :Loan , owl:Thing .
`);
const SLASH = path.join(dir, 'slash.edn');
fs.writeFileSync(SLASH, '{:id "m" :title "M" :node-types [{:id :core/service :label "Сервис"} {:id :team :label "Команда"}] :relations []}');
const PERSONAL = path.join(dir, 'people.edn');
const LOG = path.join(dir, 'log.edn');
fs.writeFileSync(LOG, '{:ev/id "l1" :ev/ns "x" :ev/actor "a-x" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Склад"}]]}\n');


(async () => {
  const app = await startApp({ config: ':api {:token "t"}', env: { VAULT_KEY: Buffer.alloc(32, 9).toString('base64') } });
  const BASE = app.base;
  const patch = (body) => fetch(BASE + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' }, body: JSON.stringify(body) }).then((r) => r.json());
  const onServer = async () => ((await (await fetch(BASE + 'api/graphs')).text()).match(/:id "/g) || []).length;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('dialog', (d) => d.accept(d.type() === 'prompt' ? d.defaultValue() : undefined));
  await page.setViewport({ width: 1280, height: 900 });
  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
  const upload = async (f) => {
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(300);
    await (await page.$('.import-graph input[type=file]')).uploadFile(f); await sleep(1200);
  };
  const current = () => page.evaluate(() => cljs.core.deref(loretile.store.current));

  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(400);


  check(await page.$eval('.import-graph input[type=file]', (e) => e.accept).catch(() => '') === '.edn,.ttl', 'the file door takes a graph\'s log and an ontology in Turtle');

  // a broken file: refused in words, no graph made
  const graphsBefore = await page.evaluate(() => localStorage.getItem('loretile-graphs') || '');
  await upload(BAD);
  check(/Онтология не прочитана: unclosed string/.test(await text('div.error')), 'a broken file is refused in words');
  check((await page.evaluate(() => localStorage.getItem('loretile-graphs') || '')) === graphsBefore, 'and no graph is made for it');
  await page.evaluate(() => { const b = document.querySelector('div.error button'); if (b) b.click(); });
  // neither: said in plain words what it is not
  await upload(NOTES);
  check(/это не граф, сохранённый из Loretile \(\.edn\), и не онтология в формате Turtle \(\.ttl\)/.test(await text('div.error')) && !/log\.edn/.test(await text('div.error')),
    'a file that is neither says what it is not: ' + await text('div.error'));
  check((await page.evaluate(() => localStorage.getItem('loretile-graphs') || '')) === graphsBefore, 'and no graph is made for it either');
  await page.evaluate(() => { const b = document.querySelector('div.error button'); if (b) b.click(); });

  // the editor's file: an ontology graph, open on its map, the notice says what came in and what did not
  await upload(TTL);
  const note = await text('.notice');
  check(/Онтология загружена: типов узлов — 2, связей — 2\./.test(note) && /Из файла не вошло: свойства-значения \(1\)\./.test(note), 'what came in, and what did not: ' + note);
  check(await text('.graph-switch .graph-title') === 'Магазин' && await page.$('.graph-switch.k-onto') !== null, 'an ontology graph called as the file calls it, open: ' + await text('.graph-switch'));
  const log = await page.evaluate(() => loretileLog());
  check(/:node-set "process" \{[^}]*:title "процесс"/.test(log) && /Последовательность работы\./.test(log) && /:node-set "role" \{[^}]*:title "роль"/.test(log), 'its types in the reader\'s language, with their descriptions');
  check(/:edge-set "role" :performs "process" \{[^}]*:label "выполняет"[^}]*:inverse "выполняется"/.test(log) && !/:performed-by/.test(log), 'a relation with its ends and its inverse — one, not two');
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(400);
  check(/процесс/.test(await text('.ontology-page')) && /выполняет/.test(await text('.ontology-page')), 'the ontology page lists them');

  // a vocabulary in edn, and a graph's log: the same door
  await upload(path.join(__dirname, '..', 'kg', 'ontologies', 'business.edn'));
  check(/Онтология загружена/.test(await text('.notice')) && await page.$('.graph-switch.k-onto') !== null, 'a vocabulary in edn is an ontology graph too: ' + await text('.graph-switch'));
  const before = await current();
  await upload(LOG);
  check(await current() !== before && !(await page.$('div.error')) && /:title "Склад"/.test(await page.evaluate(() => loretileLog())), 'a graph\'s log comes in as before');

  // the hierarchy and the ontologies it imports: left out, and said
  await upload(TREE);
  const kinds = await text('.notice');
  check(/типов узлов — 3/.test(kinds) && /Из файла не вошло: иерархия \(«A — вид B»\) \(2\)/.test(kinds) && /owl:imports[^{]*http:\/\/example\.org\/core/.test(kinds),
    'the class hierarchy and the imported ontology are named as left out: ' + kinds);

  // refused by the server: nothing left behind, the open graph open
  check((await patch({ graph: 'urn:test:import:model', id: 'm1', create: { title: 'Люди', ontology: 'ontology' },
    nodes: [{ id: 'Person', title: 'Person', properties: { fields: { email: { value: 'text', personal: true } } } }] })).stored
    && (await patch({ graph: 'urn:test:import:people', id: 'p1', create: { title: 'Клиенты', ontology: 'urn:test:import:model' },
      nodes: [{ id: 'bob', type: 'Person', title: 'Bob' }, { id: 'ann', type: 'Person', title: 'Ann', properties: { email: 'ann@acme.com' } }] })).stored, 'a graph with a personal value');
  fs.writeFileSync(PERSONAL, (await page.evaluate(() => loretileLog('urn:test:import:people'))).slice(1, -1));   // as «Скачать копию» writes it: the events alone
  for (const [file, words, what] of [[PERSONAL, /поле «email» узла «ann» — персональные данные.*его можно дублировать/, 'a log holding a personal value'],
                                     [SLASH, /core\/service/, 'a vocabulary with a name of an included ontology']]) {
    await page.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(400);
    const open = await current(), here = await page.evaluate(() => localStorage.getItem('loretile-graphs')), n = await onServer();
    await upload(file); await sleep(800);
    const said = await text('div.error');
    check(words.test(said) && !/\[:|\{:/.test(said), what + ' is refused in words: ' + said);
    check(await current() === open && await page.evaluate(() => localStorage.getItem('loretile-graphs')) === here && await onServer() === n,
      'and nothing is left: no graph here, none on the server, the same one open: ' + [await current() === open, await onServer() - n]);
    await page.evaluate(() => { const b = document.querySelector('div.error button'); if (b) b.click(); });
  }

  await browser.close();
  await app.stop();
  fs.rmSync(dir, { recursive: true, force: true });
  console.log(failures ? 'IMPORT CHECK FAILED' : 'IMPORT CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
