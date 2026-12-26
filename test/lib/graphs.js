// Shared steps for browser checks since the drawer only navigates (Denis
// 2026-11-19): graphs and ontologies are opened, made, exported and deleted
// in the Graphs view, #/graphs — one set of graphs, each with an ontology.
const fs = require('fs');
const path = require('path');
const { live } = require('./app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// this device's graphs in the Graphs view; the server's graphs not opened here
// yet are listed below them (.server-row) and are not counted
const deviceRow = '.entity-row:not(.server-row)';

// open the Graphs view and click the row of this device whose title matches `re`
async function openGraph(page, base, re) {
  await page.goto(base + '#/graphs', { waitUntil: 'networkidle0' });
  await sleep(250);
  const ok = await page.evaluate((src, sel) => {
    const a = [...document.querySelectorAll(sel + ' .entity-title')].find((e) => new RegExp(src).test(e.textContent));
    if (a) a.click();
    return !!a;
  }, re.source, deviceRow);
  await sleep(700);
  return ok;
}

// a demo opens as its read-only ORIGINAL (2026-12-09); to change it the person
// DUPLICATES it — the note's «Дублировать…» (.original-note .duplicate-open)
// opens the form, its name prefilled «<title> (2)» (or `name`), «Создать» makes
// the graph and opens it. A check that EDITS a demo edits that graph. true once
// it is the open graph. An ONTOLOGY example's note has no button (2026-12-24):
// its copy is «Скопировать…» (Fork) in the top bar's graph menu — the same form.
async function makeCopy(page, name) {
  const was = await page.evaluate(() => cljs.core.deref(loretile.store.current));
  const onto = () => page.evaluate(() => !!document.querySelector('.graph-switch.k-onto'));
  for (let i = 0; i < 50 && !(await page.$('.original-note .duplicate-open')) && !(await page.$('.original-note') && await onto()); i++) await sleep(100);
  if (await page.$('.original-note .duplicate-open')) await page.click('.original-note .duplicate-open');
  else if (await page.$('.original-note')) {
    await page.click('.graph-switch .graph-name');
    if (!(await page.waitForSelector('.graph-menu .fork-graph-item', { timeout: 3000 }).catch(() => null))) return false;
    await page.click('.graph-menu .fork-graph-item');
  } else return false;
  await page.waitForSelector('.duplicate-form .duplicate-go', { timeout: 5000 });
  if (name) {
    await page.$eval('.duplicate-form .duplicate-name', (e) => e.select());
    await page.keyboard.press('Backspace');
    await page.type('.duplicate-form .duplicate-name', name);
    await sleep(150);
  }
  await page.click('.duplicate-form .duplicate-go');
  for (let i = 0; i < 150; i++) {
    const now = await page.evaluate(() => [cljs.core.deref(loretile.store.current), loretile.store.loading_QMARK_()]);
    if (now[0] !== was && !now[1]) { await sleep(300); return true; }
    await sleep(100);
  }
  return false;
}

// a demo graph by its title (`re`), from its row in the Graphs view — the demos
// are rows of the one list, tagged «пример» (novice walk 2026-12-05): one not
// opened yet is a button there (.demo-row), one opened here a link. It opens
// the read-only original; `{ copy: true }` then duplicates it (`makeCopy`).
async function openDemo(page, base, re, { copy = false } = {}) {
  await page.goto(base + '#/graphs', { waitUntil: 'networkidle0' });
  await sleep(300);
  const ok = await page.evaluate((src) => {
    const t = [...document.querySelectorAll('.graph-list .demo-graph .entity-title')].find((e) => new RegExp(src).test(e.textContent));
    if (t) t.click();
    return !!t;
  }, re.source);
  await sleep(700);
  return ok && (!copy || makeCopy(page));
}

// the checks' SQL course graph (test/fixtures/sql.ru.edn, seeded read-only as
// urn:loretile:demo:sql by test/lib/app.js with demos on — once the shipped SQL
// demo, picked from the empty map's «.load-demo»): opened by its link, the
// read-only original; `{ copy: true }` then duplicates it. `gid`: another fixture.
async function openSql(page, base, { copy = false, gid = 'urn:loretile:demo:sql' } = {}) {
  const url = base + '#/g/' + encodeURIComponent(gid) + '/';
  // already there (a page reset since): a goto to the same address does nothing — read it again
  if (page.url() === url) await page.reload({ waitUntil: 'networkidle0' });
  else await page.goto(url, { waitUntil: 'networkidle0' });
  await page.waitForFunction((g) => window.loretile && loretile.store && cljs.core.deref(loretile.store.current) === g
    && !loretile.store.loading_QMARK_(), { timeout: 30000, polling: 100 }, gid);
  await sleep(300);
  return !copy || makeCopy(page);
}

// titles of the rows in the Graphs view; the open one is marked with «*»
async function listRows(page, base) {
  await page.goto(base + '#/graphs', { waitUntil: 'networkidle0' });
  await sleep(250);
  return page.$$eval(deviceRow, (es) => es.map((e) => (e.classList.contains('on') ? '*' : '') + e.querySelector('.entity-title').textContent));
}

// the «new graph» form's URN field holds one offered from the title, under
// «Дополнительно» (a closed <details>): open it, replace the URN
async function typeUrn(page, urn) {
  await page.evaluate(() => { const d = document.querySelector('.new-graph-form .new-graph-more'); if (d) d.open = true; });
  await page.click('.new-graph-id');
  await page.keyboard.down('Control'); await page.keyboard.press('KeyA'); await page.keyboard.up('Control');
  await page.keyboard.press('Backspace');
  await page.type('.new-graph-id', urn);
}

// «Обучение», the Learning model every server holds: what "learning" names here
const LEARNING_MODEL = 'urn:loretile:demo:learning-model';
const kindValue = (kind) => (kind === 'ontology' ? 'model' : kind === 'learning' ? LEARNING_MODEL : kind);

// what the form describes (novice walk 2026-12-05): "model" — also "ontology"
// — (your own model: TWO graphs, the model «{title} — онтология» opened and the
// data graph {title} bound to it) or an ontology graph's id (a data graph on
// it; "learning": the Learning model's)
async function pickKind(page, kind) {
  const sel = `.new-graph-form input.new-graph-kind[value="${kindValue(kind)}"]`;
  await page.waitForSelector(sel, { timeout: 10000 });
  await page.click(sel);
}

// «Новый граф» in the Graphs view: a title and what it describes (`pickKind`)
async function newGraph(page, base, title, ontology = 'learning') {
  await page.goto(base + '#/graphs', { waitUntil: 'networkidle0' });
  await sleep(250);
  // a device with no graph shows the form inline (the first visit), else it is a button away
  if (await page.$('.graphs-page .new-graph')) await page.click('.graphs-page .new-graph');
  await page.waitForSelector('.new-graph-form');
  await page.type('.new-graph-title', title);
  await typeUrn(page, 'urn:test:' + Date.now().toString(36));   // graph ids are URNs, named in the form
  await pickKind(page, ontology);
  await page.click('.new-graph-create');
  await sleep(700);
}

// THE ONE DOOR (2026-11-19): a document dropped in the assistant waits in a
// triage card (2026-12-07: everywhere but in a model graph and a learner's
// own). Answer it — a course (learning) unless told otherwise — so a check
// about the intake itself goes on as before. No card: nothing to do. `choice`
// as the card offers it: 'model' (extract a model), 'content' (into the open
// data graph), 'types' (into its model), 'learning' or an ontology graph's id
// (nothing open). 'learning' on a data graph, which offers no models, is
// 'content' — the check reads the document into the graph it has open.
async function passTriage(page, choice = 'learning') {
  for (let i = 0; i < 10 && !(await page.$('.card-triage')); i++) await sleep(100);
  if (!(await page.$('.card-triage'))) return false;
  let sel = `.card-triage .triage-choice[value="${kindValue(choice)}"]`;
  for (let i = 0; i < 50 && !(await page.$(sel)); i++) {
    if (choice === 'learning' && await page.$('.card-triage .triage-choice[value="content"]')) { sel = '.card-triage .triage-choice[value="content"]'; break; }
    await sleep(100);
  }
  await page.click(sel);
  await live(page, '.card-triage .triage-go');
  await sleep(300);
  return true;
}

// THE DROPPED DOOR, kept for checks until slice 3 of wiki/Ontology-Graph.md
// replaces it with the assistant's cards: an ontology file (edn or Turtle)
// → an ontology graph «Онтология: {title}» made from it, and a graph
// {title} bound to it (every graph's vocabulary lives in an ontology graph
// since the learning slice, 2026-11-20). Drives store internals: DEV BUILD
// ONLY — returns null on a release build so the check can skip.
async function graphFromOntologyFile(page, file, title) {
  const text = fs.readFileSync(file, 'utf8');
  return page.evaluate(async (text, fname, title) => {
    if (typeof loretile === 'undefined' || !loretile.store || !loretile.store.read_profile) return null;
    const kw = cljs.core.keyword, get = cljs.core.get;
    // a graph is on the server once its first event is: until then bind! refuses
    // at once (:no-whole-ontology), writing nothing
    const onServer = async (id) => {
      for (let i = 0; i < 100; i++) {
        const r = await fetch('api/graph/events', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ graph: id }) });
        if (r.ok && /:ev\/id/.test(await r.text())) return true;
        await new Promise((ok) => setTimeout(ok, 100));
      }
      return false;
    };
    const r = loretile.store.read_profile(text, fname);
    const err = get(r, kw('error'));
    if (err) { cljs.core.reset_BANG_(loretile.store.last_error, err); return false; }
    const oid = loretile.store.new_ontology_graph_BANG_('Онтология: ' + title, get(r, kw('profile')));
    if (!(await onServer(oid))) return false;
    const gid = loretile.store.new_graph_BANG_(title);
    if (!(await onServer(gid))) return false;
    let bad;
    for (let i = 0; i < 100; i++) {
      bad = await loretile.store.bind_BANG_(gid, oid);
      if (!(bad && cljs.core._EQ_(get(bad, kw('error')), kw('no-whole-ontology')))) break;
      await new Promise((ok) => setTimeout(ok, 100));
    }
    if (bad) { cljs.core.reset_BANG_(loretile.store.last_error, bad); return false; }
    location.hash = '#/';
    return true;
  }, text, path.basename(file), title);
}
// THE ONE DIALOG (loretile.overlay): with one open, '' when it is the browser's
// modal <dialog> with a name, holds the focus however long Tab is pressed, closes
// on Escape and gives the focus back to `opener` (a selector; none: not asked) —
// else what is wrong with it. It leaves the dialog closed.
async function dialogHolds(page, opener) {
  const look = () => page.evaluate(() => {
    const d = document.querySelector('dialog:modal'), a = document.activeElement;
    if (!d) return null;
    const by = d.getAttribute('aria-labelledby'), name = d.getAttribute('aria-label') || (by && (document.getElementById(by) || {}).textContent) || '';
    // past its last control Tab may reach the browser's own bar: the page has the body then
    return { name: name.trim(), inside: d.contains(a), out: !d.contains(a) && a !== document.body ? a.outerHTML.slice(0, 90) : '' };
  });
  const d = await look();
  if (!d) return 'no modal <dialog>';
  if (!d.name) return 'it has no name';
  if (!d.inside) return 'the focus does not start in it: ' + d.out;
  for (let i = 0; i < 25; i++) {
    await page.keyboard.press('Tab');
    const n = await look();
    if (!n || n.out) return `Tab ${i + 1} leaves it: ${n && n.out}`;
  }
  await page.keyboard.press('Escape'); await sleep(300);
  if (await page.$('dialog')) return 'Escape does not close it';
  const back = await page.evaluate((o) => !o || document.activeElement.matches(o) || document.activeElement.outerHTML.slice(0, 90), opener || '');
  return back === true ? '' : 'the focus is not back on what opened it but on ' + back;
}

module.exports = { dialogHolds, openSql, typeUrn, pickKind, openDemo, makeCopy, duplicate: makeCopy, openGraph, listRows, newGraph, graphFromOntologyFile, passTriage, sleep };
