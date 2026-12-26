// Graphs in the Graphs view, kept by the server: a first visit lands there,
// with no graph made for it (the demos and the «new graph» form offered);
// archive hides a graph from the list (kept whole, listed under «Архив», still
// archived after a reload — it is a graph property in its log) and brings it
// back; delete removes it from the server for good — and it stays deleted (an
// edit still on its way is refused, 410); the server refuses to delete an
// ontology graph another graph uses. The server's list is the truth: a rename
// it never got is taken back with a banner, another device's un-archive shows
// here, only the demos it holds are offered; a graph the server never had is
// deleted all the same, and a new one it cannot get says so.
// Usage: node test/archive-check.js (it starts the server: test/lib/app.js)
const path = require('path');
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp, liveEval } = require('./lib/app');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    page.on('dialog', (d) => d.accept());
    await page.setViewport({ width: 1280, height: 900 });

    // a first visit: no registry, the map tour never seen — the Graphs view
    await page.goto(BASE, { waitUntil: 'networkidle0' });
    await page.evaluate(() => { localStorage.clear(); localStorage.setItem('loretile-locale', 'ru'); });
    await page.goto(BASE, { waitUntil: 'networkidle0' });
    await page.waitForSelector('.graphs-page', { timeout: 10000 }).catch(() => null);
    check(await page.evaluate(() => !!document.querySelector('.graphs-page')), 'a first visit opens the Graphs view');
    await page.waitForSelector('.server-row', { timeout: 10000 }).catch(() => null);
    // and the shipped pack «Основа» (urn:loretile:pack:core, wiki/Ontology-Includes.md slice 5): no example, seeded too; no add-on, so nothing of Flow's
    check((await page.$$('.graph-list .server-row')).length === 8, 'it lists the five demo graphs the server seeded (the Learning model one of them), the shipped pack and the checks\' two course fixtures, in the one list');
    check(await page.evaluate(() => localStorage.getItem('loretile-graphs')) === null && await page.$('.graph-switch') === null,
      'no graph is made for a first visit: the registry is empty, the top bar names none');
    check(await page.$('.first-visit .new-graph-form') !== null
      && (await page.$$eval('.graph-list .demo-row', (rs) => rs.map((r) => r.textContent))).some((t) => /Платформа/.test(t)),
      'it offers the demos — the platform one too — and the «new graph» form');
    check(await page.title() === 'Loretile', 'the tab names no graph');

    // the demos are everyone's and read-only (no archive, rename or delete in their rows):
    // the graphs archived and deleted below are copies of them (the vineyard and SQL
    // the checks' fixtures, seeded as demos), made by the server
    for (const [demo, to, title] of [['vineyard', 'urn:test:vineyard', 'Мой виноградник'], ['guide', 'urn:test:guide', 'Мои руководства'], ['sql', 'urn:test:sql', 'Мой SQL']]) {
      check((await app.op('copy', { graph: 'urn:loretile:demo:' + demo, to, title })).ok, 'a copy of the ' + demo + ' demo: ' + title);
    }

    // from here on, the tours seen
    await page.evaluate(() => { for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
    const listed = async () => {
      await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(500);
      return page.evaluate(() => ({
        list: [...document.querySelectorAll('.graph-list .entity-title')].map((e) => e.textContent),
        archived: [...document.querySelectorAll('.archived-graphs .entity-title')].map((e) => e.textContent),
      }));
    };
    const click = (section, title, button) => liveEval(page, (section, title, button) => {
      const row = [...document.querySelectorAll(section + ' .entity-row')].find((r) => r.querySelector('.entity-title').textContent === title);
      const b = row && row.querySelector(button);
      if (b) b.click();
      return !!b;
    }, section, title, button);
    const onServer = async () => (await fetch(BASE + 'api/graphs').then((r) => r.text()));

    // archive: out of the list, under «Архив», still there after a reload
    await page.reload({ waitUntil: 'networkidle0' }); await listed();   // the copies listed
    check(await click('.graph-list', 'Мой виноградник', 'button.archive'), 'a server graph can be archived from the list');
    await sleep(1500);
    let l = await listed();
    check(!l.list.includes('Мой виноградник') && l.archived.includes('Мой виноградник'), 'archived: gone from the list, listed under «Архив» [' + l.archived + ']');
    // the graph's whole row (its courses are maps of their own, its keys in any order)
    const rowOf = (text, id) => {
      let depth = 0, start = -1;
      for (let i = 0; i < text.length; i++) {
        if (text[i] === '"') { i = text.indexOf('"', i + 1); continue; }
        if (text[i] === '{') { if (depth++ === 0) start = i; }
        else if (text[i] === '}' && --depth === 0) { const r = text.slice(start, i + 1); if (r.includes(`:id "${id}"`)) return r; }
      }
      return '';
    };
    check(/:archived true/.test(rowOf(await onServer(), 'urn:test:vineyard')), 'the server lists it archived');
    // back
    check(await click('.archived-graphs', 'Мой виноградник', 'button.archive'), 'and brought back from the archive');
    await sleep(1500);
    l = await listed();
    check(l.list.includes('Мой виноградник') && !l.archived.length, 'back in the list [' + l.list + ']');

    // delete: from the server, for good
    check(await click('.graph-list', 'Мои руководства', 'button.delete'), 'a graph can be deleted');
    await sleep(200);
    check(await click('.graph-list', 'Мои руководства', 'button.delete-yes'), 'once asked in its row');
    await sleep(1500);
    l = await listed();
    check(!l.list.includes('Мои руководства') && !l.archived.includes('Мои руководства'), 'gone from the Graphs view');
    check(!/urn:test:guide/.test(await onServer()), 'gone from the server');
    const r = await fetch(BASE + 'api/graph/rows', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ graph: 'urn:test:guide' }) });
    check(r.status !== 200 || !/"head":[1-9]/.test(await r.text()), 'its projection too');

    // a graph of this device the server never had (an old first visit's, kept here
    // until its first edit), open
    await page.evaluate(() => { const g = 'urn:loretile:graph:here-' + Math.random().toString(36).slice(2, 8);
      localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); });
    await page.goto(BASE, { waitUntil: 'networkidle0' }); await app.loaded(page);
    // an ontology graph a graph uses as its ontology: the server keeps it
    check(await G.graphFromOntologyFile(page, path.join(__dirname, '..', 'kg', 'ontologies', 'business.edn'), 'Магазин'), 'a graph bound to an ontology graph');
    await sleep(1500);
    const oid = await page.evaluate(() => cljs.core.get(cljs.core.first(loretile.store.ontology_graphs()), cljs.core.keyword('id')));
    const del = await fetch(BASE + 'api/graph/delete', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ graph: oid }) });
    check(del.status === 409, 'the server refuses to delete an ontology graph another graph uses (' + del.status + ')');
    check(new RegExp(':id "' + oid + '"').test(await onServer()), 'and it stays');

    const lastError = (p) => p.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.store.last_error)));
    const clearError = (p) => p.evaluate(() => cljs.core.reset_BANG_(loretile.store.last_error, null));
    const registry = (p) => p.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.store.graphs)));
    const offline = (p, on) => p.evaluate((on) => {
      if (on) { window.__f = window.fetch; window.fetch = (u, o) => String(u).includes('api/') ? Promise.reject(new TypeError('offline')) : window.__f(u, o); }
      else window.fetch = window.__f;
    }, on);

    // a graph the server never had (the empty one above) is deleted all the same
    // its id is this device's own (store/new-graph-id): the registry's first row
    const first = await page.evaluate(() => cljs.core.get(cljs.core.first(cljs.core.deref(loretile.store.graphs)), cljs.core.keyword('id')));
    const firstRe = new RegExp(':id "' + first + '"');
    check(/^urn:loretile:graph:/.test(first) && !firstRe.test(await onServer()), `the empty graph never written (${first}) is not on the server`);
    await page.evaluate((g) => loretile.sync.delete_graph_BANG_(g), first); await sleep(800);
    check(!firstRe.test(await registry(page)) && /nil/.test(await lastError(page)), 'it is deleted from this device, with no error');

    // a rename the server cannot take: the list keeps the old name, and says why
    await page.evaluate(() => loretile.sync.open_server_graph_BANG_(cljs.reader.read_string('{:id "urn:test:vineyard"}'))); await sleep(1500);
    await offline(page, true);
    await page.evaluate(() => loretile.store.rename_graph_BANG_('urn:test:vineyard', 'НЕ ДОЙДЁТ')); await sleep(1500);
    await offline(page, false);
    check(!/НЕ ДОЙДЁТ/.test(await registry(page)), 'a rename the server never got is taken back');
    check(/server-unreachable/.test(await lastError(page)), 'and the banner says the server was out of reach');
    await clearError(page);

    // archived here, brought back on another device: the server's word wins
    await page.evaluate(() => loretile.store.archive_graph_BANG_('urn:test:vineyard', true)); await sleep(1500);
    const other = await (await browser.createBrowserContext()).newPage();
    await other.goto(BASE, { waitUntil: 'networkidle0' });
    await other.evaluate(() => { localStorage.setItem('loretile-locale', 'ru'); for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
    await other.reload({ waitUntil: 'networkidle0' });
    await other.evaluate(() => loretile.sync.open_server_graph_BANG_(cljs.reader.read_string('{:id "urn:test:vineyard"}'))); await sleep(1500);
    await other.evaluate(() => loretile.store.archive_graph_BANG_('urn:test:vineyard', false)); await sleep(1500);
    l = await listed();
    check(l.list.includes('Мой виноградник') && !l.archived.includes('Мой виноградник'), 'un-archived elsewhere: back in this device\'s list');

    // only the demos the server holds are offered (the operator deletes the Business demo)
    check((await app.op('delete', { graph: 'urn:loretile:demo:business-model' })).ok, 'the Business demo deleted on the server');
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
    const offered = await page.$$eval('.graph-list .demo-graph .entity-title', (rs) => rs.map((r) => r.textContent));
    check(offered.length === 4 && !offered.includes('Бизнес'), 'the list offers only the demos the server holds [' + offered + ']');
    check(await page.$$eval('.graph-list .demo-graph', (rs) => rs.length && rs.every((r) => !r.querySelector('button.archive, button.delete, button.rename'))),
      'a demo is everyone\'s: its row offers no rename, archive or delete');

    // a pack (Core) is shipped too: no delete in its row — its id would be gone for good, never seeded again —
    // and the server refuses one asked of it
    const CORE = 'urn:loretile:pack:core';
    const packRow = await page.evaluate((id) => { const name = loretile.ui.graph_name(id);
      const li = [...document.querySelectorAll('.graph-list > li')].find((r) => (r.querySelector('.entity-title') || {}).textContent === name);
      return li && { name, icons: [...li.querySelectorAll('button.archive, button.delete, button.rename')].map((b) => b.className) }; }, CORE);
    check(packRow && packRow.icons.length === 0, 'a shipped pack\'s row offers no delete, rename or archive: ' + JSON.stringify(packRow));
    const kept = await app.op('delete', { graph: CORE });
    check(kept.status === 409 && (await app.op('events', { graph: CORE, after: 0 })).ok, 'the server refuses to delete a pack: ' + kept.status);

    // a new graph while the server is out of reach: the author is told
    await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await app.loaded(page);
    await clearError(page);
    await offline(page, true);
    await page.evaluate(() => { loretile.store.new_graph_BANG_('Без сервера'); }); await sleep(2000);
    check(/server-unreachable/.test(await lastError(page)), 'a new graph the server cannot get: the banner says so');
    await offline(page, false);
    await clearError(page);

    // a deleted graph stays deleted: an edit still on its way does not bring it back
    await page.evaluate(() => loretile.sync.open_server_graph_BANG_(cljs.reader.read_string('{:id "urn:test:sql"}'))); await sleep(1500);
    await page.evaluate(() => { window.__f = window.fetch; window.__held = [];
      window.fetch = (u, o) => (o && o.method === 'POST' && String(u).includes('api/graph')) ? new Promise((ok, no) => window.__held.push(() => window.__f(u, o).then(ok, no))) : window.__f(u, o); });
    await page.evaluate(() => { loretile.store.append_BANG_(loretile.ops.accept_node(cljs.reader.read_string('{:id "t7" :title "Правка в пути" :definition "x"}'))); });
    await sleep(500);
    check((await fetch(BASE + 'api/graph/delete', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ graph: 'urn:test:sql' }) })).status === 200, 'deleted while an edit is on its way');
    await page.evaluate(() => { window.fetch = window.__f; window.__held.forEach((go) => go()); }); await sleep(2500);
    check(!/urn:test:sql/.test(await onServer()), 'the edit that lands after does not bring it back');
    check((await fetch(BASE + 'api/graph/append', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: '{:graph "urn:test:sql" :after 0 :events [{:ev/id "late" :ev/ns "urn:test:sql" :ev/actor "a" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "x"}]]}]}' })).status === 410,
      'any later write to it is refused: 410');
    check(/удалили.*Правка в пути/.test(await page.$eval('.losses', (e) => e.textContent).catch(() => '')) && !/urn:test:sql/.test(await registry(page)), 'the page that sent it is told, with the words of the edit, and lets the graph go');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures === 0 ? 'ARCHIVE CHECK OK' : 'ARCHIVE CHECK FAILED: ' + failures);
  process.exit(failures === 0 ? 0 : 1);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(2); });
