// Moving a graph onto another model (2026-12-06): «Сменить онтологию…» in the
// Graphs view's row menu and on a data graph's model page; the types the new
// model lacks mapped to its types (offered: the same label, else a type of
// the same interface); a PREVIEW, nothing written, of what would still break,
// in words — «Сменить» only when nothing does; ONE change, undone from the
// snackbar; the copy of a shared model offers moving the graphs still on the
// original.
// Usage: node test/rebind-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp, FIRST, LEARNING_MODEL, appendEdn } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const COPY = 'urn:test:my-model';

(async () => {
  const app = await startApp();
  const BASE = app.base;
  // a graph on «Обучение»: a concept, a fact, a procedure that requires the fact
  await app.seed('demo', `[{:ev/id "s1" :ev/ns "t" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [
    [:graph-set {:title "Базы данных"}]
    [:node-set "nf" {:title "Нормальная форма" :definition "d" :kind :definition}]
    [:node-set "1nf" {:title "1НФ" :definition "d" :kind :fact}]
    [:node-set "norm" {:title "Нормализовать" :definition "d" :kind :procedure}]
    [:edge-set "norm" :requires "1nf" {}]]}]`);
  // the person's copy of «Обучение», without «Факт», with a type of its own
  check((await app.op('copy', { graph: LEARNING_MODEL, to: COPY, title: 'Обучение — моя копия' })).ok, 'the model copied');
  const w = await (await appendEdn(BASE, COPY, `{:after 0 :events [{:ev/id "m1" :ev/ns "t" :ev/actor "t" :ev/ts 2 :ev/type :change :ops [
    [:node-remove "Fact"]
    [:node-set "Claim" {:title "Утверждение" :status :accepted}]
    [:edge-set "Claim" :implements "LearningTopic" {:status :accepted}]
    [:node-remove "Procedure"]
    [:node-set "Rule" {:title "Процедура" :status :accepted}]
    [:edge-set "Rule" :implements "LearningTopic" {:status :accepted}]]}]}`)).text();
  check(!/:error/.test(w), 'the copy loses «Факт» and gains «Утверждение»; «Процедура» under another id: ' + w.slice(0, 160));

  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate((first, model, copy) => {
    localStorage.clear();
    localStorage.setItem('loretile-graphs', `[{:id "${first}" :title "Базы данных" :ontology "${model}"} {:id "${copy}" :title "Обучение — моя копия" :ontology "ontology" :copy-of "${model}"}]`);
    localStorage.setItem('loretile-graph', JSON.stringify(first)); sessionStorage.setItem('loretile-graph', JSON.stringify(first));
    localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  }, FIRST, LEARNING_MODEL, COPY);
  await page.reload({ waitUntil: 'networkidle0' });
  await app.loaded(page);

  const log = () => page.evaluate(() => loretileLog());
  const count = async () => ((await log()).match(/:ev\/id/g) || []).length;
  const texts = (sel) => page.$$eval(sel, (es) => es.map((e) => e.textContent));
  const has = (sel) => page.$(sel).then((x) => x !== null);
  const pick = async (sel, v) => { await page.select(sel, v); await sleep(300); };

  // the Graphs view: the data graph's menu offers it; a model's does not
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' });
  await page.waitForFunction(() => document.querySelectorAll('.graph-list .entity-row').length >= 2, { timeout: 10000 });
  const offered = await page.$$eval('.graph-list .entity-row', (rs) => rs.map((r) => [r.querySelector('.entity-title').textContent, !!r.querySelector('.rebind-graph')]));
  check(offered.some(([t, b]) => t === 'Базы данных' && b), '«Сменить онтологию…» in the data graph\'s menu');
  check(offered.filter(([t]) => t !== 'Базы данных').every(([, b]) => !b), 'and in no model\'s');
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')]
    .find((r) => r.querySelector('.entity-title').textContent === 'Базы данных').querySelector('.rebind-graph').click());
  await page.waitForSelector('.ontology-page .rebind', { timeout: 10000 });
  check(/ontology/.test(await page.evaluate(() => location.hash)), 'it opens the graph\'s model page with the panel');

  // the target: any whole model but the one it is on
  await page.waitForFunction((copy) => [...document.querySelectorAll('.rebind-target option')].some((o) => o.value === copy), { timeout: 10000 }, COPY);
  const targets = await page.$$eval('.rebind-target option', (os) => os.map((o) => o.value));
  check(!targets.includes(LEARNING_MODEL), 'the model it is on is not offered');
  await pick('.rebind-target', COPY);
  await page.waitForSelector('.rebind-type', { timeout: 10000 });
  const rows = await page.$$eval('.rebind-type', (ss) => ss.map((s) => [s.dataset.kind, s.value]));
  check(JSON.stringify(rows) === '[["Fact","Claim"]]', 'only the type the copy lacks is asked — not «Процедура», which it has under another id — a type of the same interface offered: ' + JSON.stringify(rows));
  check(await has('.rebind-ok') && await has('.rebind-go') && !(await has('.rebind-problem')), 'nothing breaks: «Сменить» is there');

  // a type whose links no longer fit: the problem in words, no button
  const before = await count();
  await pick('.rebind-type', 'Misconception');
  const why = (await texts('.rebind-problem')).join(' | ');
  check(/«Нормализовать» —.*→ «1НФ»/.test(why) && /Заблуждение/.test(why), 'a link whose ends no longer fit is named: ' + why);
  check(!(await has('.rebind-go')), 'and «Сменить» is absent');
  await pick('.rebind-type', '');
  check(/Выберите, чем станут узлы типа «Факт»/.test((await texts('.rebind-problem')).join(' ')) && !(await has('.rebind-go')),
    'a type left unmapped: said, no button');
  check(await count() === before, 'the preview wrote nothing');

  // moved: one change, the registry follows, the snackbar undoes
  await pick('.rebind-type', 'Claim');
  await page.click('.rebind-go');
  await page.waitForFunction(() => !document.querySelector('.rebind'), { timeout: 15000 });
  await sleep(300);
  const l = await log();
  check(await count() === before + 1, 'ONE change written');
  check(new RegExp(`:ontology "${COPY}"`).test(l) && /"1nf" \{:kind :Claim\}/.test(l), 'the copy and the retyped node in it');
  check(/"norm" \{:kind :Rule\}/.test(l), 'the type it has under another id moved over without asking');
  check(/моя копия/.test(await page.$eval('.bound-title', (e) => e.textContent)), 'the page names the new model');
  check(await page.evaluate((copy) => /:ontology "urn:test:my-model"/.test(localStorage.getItem('loretile-graphs')) && copy, COPY),
    'the registry follows the move');
  const snack = await page.$eval('.notice', (e) => e.textContent).catch(() => '');
  check(/моя копия/.test(snack) && /Отменить/.test(snack), 'the snackbar says so, with «Отменить»: ' + snack);
  await page.click('.notice .notice-act');
  await page.waitForFunction(() => /Обучение»/.test(document.querySelector('.bound-title').textContent)
    && !/копия/.test(document.querySelector('.bound-title').textContent), { timeout: 15000 });
  const l2 = await log();
  check(/"1nf" \{:kind :Fact\}/.test(l2.slice(l2.lastIndexOf(':ev/id'))), 'undone: the old type back, by a new change');
  check(await page.evaluate((model) => localStorage.getItem('loretile-graphs').includes(`:ontology "${model}"`), LEARNING_MODEL),
    'and the registry back on «Обучение»');

  // the model page's own button opens and closes the panel
  check(await has('.bound-note .rebind-open'), '«Сменить онтологию…» on the model page');
  await page.click('.rebind-open'); await page.waitForSelector('.rebind', { timeout: 5000 });
  await page.click('.rebind-cancel'); await sleep(200);
  check(!(await has('.rebind')), 'and «Отмена» closes the panel');

  // onto the shared «Обучение» (read-only, an example): what would need the model changed
  // says «duplicate it», never an instruction it cannot take (novice walk 2026-12-11)
  await page.click('.rebind-open'); await page.waitForSelector('.rebind', { timeout: 5000 });
  await pick('.rebind-target', COPY);
  await page.waitForSelector('.rebind-type', { timeout: 10000 });
  await pick('.rebind-type', 'Claim');
  await page.click('.rebind-go');
  await page.waitForFunction(() => !document.querySelector('.rebind'), { timeout: 15000 });
  await sleep(300);
  await page.click('.rebind-open'); await page.waitForSelector('.rebind', { timeout: 5000 });
  await page.waitForFunction((m) => [...document.querySelectorAll('.rebind-target option')].some((o) => o.value === m), { timeout: 10000 }, LEARNING_MODEL);
  await pick('.rebind-target', LEARNING_MODEL);
  await page.waitForSelector('.rebind-type', { timeout: 10000 });
  const back = await page.$$eval('.rebind-type', (ss) => ss.map((s) => s.dataset.kind));
  check(JSON.stringify(back) === '["Claim"]', 'back onto «Обучение»: only «Утверждение» is asked, «Процедура» (Rule) matched by name: ' + JSON.stringify(back));
  await pick('.rebind-type', 'Misconception');
  const ro = (await texts('.rebind-problem')).join(' | ');
  check(/продублируйте онтологию/.test(ro) && !/поправьте связь в онтологии/.test(ro), 'a read-only target: «продублируйте онтологию», never «поправьте связь в онтологии»: ' + ro);
  await page.click('.rebind-cancel'); await sleep(200);

  // «Обучение» from the Graphs view: its ORIGINAL, read-only; to extend it, duplicate it —
  // a model of the person's own, nothing marking it a copy (2026-12-09)
  const held = () => page.evaluate(async () => (await (await fetch('api/graphs')).text()).match(/:seq /g).length);
  const held0 = await held();
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(500);
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')]
    .find((r) => r.querySelector('.entity-title').textContent === 'Обучение').querySelector('.open-graph').click());
  await app.loaded(page); await sleep(800);
  check(await page.evaluate(() => cljs.core.deref(loretile.store.current)) === LEARNING_MODEL && await has('.app.read-only') && await held() === held0,
    '«Обучение» opens as the shared original, read-only — no graph made');
  check(await page.$('.original-note .duplicate-open') === null && /«Скопировать…»/.test(await page.$eval('.original-note span', (e) => e.textContent).catch(() => '')), 'its note has no button: it names the graph menu\'s ways on');
  check(await G.makeCopy(page, 'Наше обучение'), 'duplicated under a name of one\'s own');
  check(await held() === held0 + 1 && await page.$eval('.graph-name .graph-title', (e) => e.textContent).catch(() => '') === 'Наше обучение'
    && await page.$eval('.graph-name .kind-tag', (e) => e.textContent).catch(() => '') === 'онтология',
    'a model of the person\'s own, opened');
  check(!(await has('.app.read-only')) && await has('.rail .nav-add') && !(await has('.model-copy-note')), 'it takes edits, and nothing says it is a copy');

  await browser.close();
  await app.stop();
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
