// A big graph in the browser is a WINDOW (wiki/Big-Graphs.md slice 3): past
// 2 000 topics the browser holds the topics around a centre, not the graph —
// the map and its note say how many there are in all, the window equals the
// server's rows for it, a topic outside it opens (the window moves there), an
// edit lands, and the graph-wide count that would be wrong is absent.
// Usage: node test/window-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const { bigGraph } = require('./lib/big-graph');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const N = 3000;

(async () => {
  const app = await startApp({});
  const G = 'urn:loretile:graph:demo';
  const evs = bigGraph(N, G);
  for (let i = 0; i < evs.length; i += 2000) await app.append(G, '[' + evs.slice(i, i + 2000).join(' ') + ']', i / 2000);
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((g) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Большой" :server? true}]`); localStorage.setItem('loretile-graph', `"${g}"`);
    }, G);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 0, { timeout: 60000 });
    const w = await page.evaluate(() => cljs.core.clj__GT_js(loretile.store.window_of()));
    const held = await page.evaluate(() => cljs.core.count(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts'))));
    check(w && w.whole === false && w.total === N && w.ids.length === 2000, `a graph of ${N} topics is held as a window: ${JSON.stringify({ whole: w && w.whole, total: w && w.total, walked: w && w.ids.length })}`);
    check(held >= 2000 && held < N, `the browser holds ${held} topics (the window and the far ends of its edges), not ${N}`);
    check(await page.evaluate(() => window.loretileAppGraphIsServers()), "and they are the server's rows for that window");
    const note = await page.$eval('.hood-note', (e) => e.textContent).catch(() => '');
    check(new RegExp(String(N)).test(note), 'the map says how many topics there are in all: ' + note);
    check(await page.$('.tracker') === null, 'the graph-wide ready count is absent (it would count the window)');
    // the note says it once, then gets out of the way (Denis 2026-12-02: «it's permanent»)
    await sleep(7000);
    check(await page.$('.hood-note:not(.graph-loading)') === null, 'the note goes after a few seconds');
    // a topic outside the window opens: the window moves there
    const outside = await page.evaluate((n) => { const kg = loretile.store.kg(); for (let i = n - 1; i >= 0; i--) { const id = 't' + i; if (!cljs.core.contains_QMARK_(cljs.core.get(kg, cljs.core.keyword('concepts')), id)) return id; } return null; }, N);
    check(outside !== null, 'some topic is outside the window: ' + outside);
    await page.evaluate((id) => { location.hash = '#/c/' + id; }, outside);
    await page.waitForFunction((id) => document.querySelector('.panel') && document.querySelector('.panel').textContent.includes('Тема ' + id.slice(1) + ' '), { timeout: 20000 }, outside).catch(() => {});
    const panel = await page.$eval('.panel', (e) => e.textContent).catch(() => '');
    check(panel.includes('Тема ' + outside.slice(1) + ' '), 'opened, it shows the topic');
    const w2 = await page.evaluate(() => cljs.core.clj__GT_js(loretile.store.window_of()));
    check(w2.centre === outside, 'the window moved there: centre ' + w2.centre);
    // an edit in the window lands
    const r = await page.evaluate((id) => window.loretileAppend(`{:ev/type :change :ops [[:node-set "${id}" {:definition "Правка в окне"}]]}`), outside);
    check(r == null, 'an edit in the window is stored' + (r ? ': ' + r : ''));
    await sleep(500);
    check(await page.evaluate((id) => cljs.core.get_in(loretile.store.kg(), cljs.core.vector(cljs.core.keyword('concepts'), id, cljs.core.keyword('definition'))), outside) === 'Правка в окне', "and is in the browser's graph");

    // the palette (Ctrl+K) finds ANY topic of the graph — held here or not (the
    // server's search), or by a word only its material has — and opens it, a
    // topic selected on the map before or not (the window follows the topic opened)
    await page.evaluate(() => { location.hash = '#/'; });
    await page.waitForFunction(() => !document.querySelector('.panel'), { timeout: 5000 }).catch(() => {});
    await sleep(500);
    await page.evaluate(() => { window.__windows = 0; const f = window.fetch; window.fetch = (u, o) => { if (String(u).includes('api/graph/window')) window.__windows++; return f(u, o); }; });
    const viaPalette = async (query, topic, what) => {
      const ns = await page.$$('svg.graph .node'); if (ns.length) await ns[ns.length - 1].click().catch(() => {});
      await sleep(300);
      const selected = await page.evaluate(() => cljs.core.deref(loretile.ui.graph_sel));
      await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control');
      await page.waitForSelector('.cmd-input', { timeout: 5000 });
      await page.type('.cmd-input', query);
      const want = 'Тема ' + topic.slice(1) + ' ';
      await page.waitForFunction((q) => { const li = document.querySelector('.cmd-list li'); return li && li.textContent.toLowerCase().includes(q.toLowerCase()); }, { timeout: 10000 }, query).catch(() => {});
      const first = await page.$eval('.cmd-list li', (e) => e.textContent).catch(() => '');
      check(first.toLowerCase().includes(query.toLowerCase()), `the palette offers ${what} first: ${first.slice(0, 70)}`);
      const before = await page.evaluate(() => window.__windows);
      await page.keyboard.press('Enter');
      await page.waitForFunction((t) => document.querySelector('.panel') && document.querySelector('.panel').textContent.includes(t), { timeout: 20000 }, want).catch(() => {});
      await sleep(2500);
      const p = await page.$eval('.panel', (e) => e.textContent).catch(() => '');
      check(p.includes(want) && !/не найдена/.test(p), `opened from the palette, the panel shows ${what}, not «not found»: ${p.slice(0, 50)}`);
      const w = await page.evaluate(() => cljs.core.clj__GT_js(loretile.store.window_of()));
      const asked = (await page.evaluate(() => window.__windows)) - before;
      check(w.centre === topic && asked <= 1, `the window moved there once (${asked}), not back to the selection (${selected}): centre ${w.centre}`);
      await page.evaluate(() => { location.hash = '#/'; }); await sleep(500);
    };
    const notHeld = () => page.evaluate((n) => { const cs = cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts'));
      for (let i = 0; i < n; i++) if (!cljs.core.contains_QMARK_(cs, 't' + i)) return 't' + i; return null; }, N);
    const heldFar = await page.evaluate(() => { const cs = cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts'));
      const ids = cljs.core.clj__GT_js(cljs.core.get(loretile.store.window_of(), cljs.core.keyword('ids')));
      const inner = new Set(ids.slice(0, ids.length / 4));
      return cljs.core.clj__GT_js(cljs.core.keys(cs)).find((id) => !inner.has(id) && /^t\d+$/.test(id)); });
    await viaPalette('Тема ' + heldFar.slice(1) + ' ', heldFar, 'a topic held here outside the inner part (' + heldFar + ')');
    const farOut = await notHeld();
    check(farOut !== null, 'some topic is not held here: ' + farOut);
    await viaPalette('Тема ' + farOut.slice(1) + ' ', farOut, 'a topic outside the window (' + farOut + ')');
    const matOf = await notHeld();
    const mo = await app.append(G, `[{:ev/id "mat1" :ev/ns "${G}" :ev/actor "t" :ev/ts 11 :ev/type :change :ops [[:node-set "o-uniq" {:concept-id "${matOf}" :kind :explanation :level :novice :locale "ru" :origin :authored :text "Редкое слово зубробизон только здесь" :grounded-in "src" :is :object}]]}]`,
      +((await (await fetch(app.base + 'api/graphs')).text()).match(/:id "urn:loretile:graph:demo"[^}]*:seq (\d+)/) || [0, 0])[1]);
    check(!/:error/.test(await mo.text()), 'material with a rare word is added to ' + matOf);
    await viaPalette('зубробизон', matOf, 'a topic by a word in its material (' + matOf + ')');

    // a topic the server does not have: «not found», and the window is not asked for again and again
    await page.evaluate(() => { window.__windows = 0; });
    await page.evaluate(() => { location.hash = '#/c/no-such-topic'; });
    await sleep(3000);
    const nf = await page.$eval('.panel', (e) => e.textContent).catch(() => '');
    const asked = await page.evaluate(() => window.__windows);
    check(/не найдена|not found/i.test(nf), 'a topic the server does not have says so: ' + nf.slice(0, 60));
    check(asked <= 1, `and the window was asked for once (${asked}), not on every frame`);
    await page.evaluate(() => { location.hash = '#/'; });

    // MCP on a big graph: each tool reads its part from SQL (the whole graph is never built)
    const mcp = async (name, args) => (await (await fetch(app.base + 'api/mcp', { method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: { graph: G, ...args } } }) })).json()).result.content[0].text;
    check(/Тема 5 /.test(await mcp('open-node', { id: 't5' })) && /требует|requires/.test(await mcp('open-node', { id: 't5' })), 'MCP open-node: the node with its relations');
    check(/t2999/.test(await mcp('search-nodes', { query: 'Тема 2999', mode: 'verbatim' })), 'MCP search-nodes finds a topic');
    const ln = await mcp('list-nodes', {});
    check(/500 of 3000/.test(ln), 'MCP list-nodes is capped and says how many there are: ' + ln.split('\n').pop());
    const le = await mcp('list-edges', { relation: 'grounded-in' });
    check(/src/.test(le) && !/no such edges/.test(le), 'MCP list-edges lists grounded-in when asked for');
    // cq-none asks about a model type no topic here has (every topic is a Concept)
    const ap = await (await app.append(G, `[{:ev/id "cq1" :ev/ns "${G}" :ev/actor "t" :ev/ts 9 :ev/type :change :ops [[:node-set "cq-req" {:is :cq :question "Что нужно до темы?" :pattern {:relation :requires}}] [:node-set "cq-none" {:is :cq :question "Кто это делает?" :pattern {:relation :requires :from-type :Judgment}}]]}]`,
      await (await fetch(app.base + 'api/graphs')).text().then((t) => +(t.match(/:id "urn:loretile:graph:demo"[^}]*:seq (\d+)/) || [0, 0])[1]))).text();
    check(!/:error/.test(ap), 'two competency questions are added' + (/:error/.test(ap) ? ': ' + ap.slice(0, 120) : ''));
    const cq = await mcp('check-cqs', {});
    check(/cq-req[^\n]*answered 2999\/3000/.test(cq), 'MCP check-cqs counts over the whole graph: ' + (cq.match(/cq-req[^\n]*/) || [''])[0].slice(0, 80));
    check(/cq-none[^\n]*answered 0\/0/.test(cq), 'a question about a type no topic has asks none (as the fold counts it), not every topic');
    // a HUB: its links to topics outside the window are capped (server hub-cap 50),
    // the map says how many are not there; opened, a capped topic gets its own window.
    // hub → hub2 + t0…t2099: walked from hub, 1 999 of 2 101 neighbours, 102 out (52 hidden);
    // hub2 → t2900…t2959, outside the walk: 60 out (10 hidden)
    const seqNow = async () => +((await (await fetch(app.base + 'api/graphs')).text()).match(/:id "urn:loretile:graph:demo"[^}]*:seq (\d+)/) || [0, 0])[1];
    const hubOps = ['[:node-set "hub" {:title "Хаб"}] [:node-set "hub2" {:title "Хаб второй"}] [:edge-set "hub" :requires "hub2" {:provenance :authored}]']
      .concat(Array.from({ length: 2100 }, (_, i) => `[:edge-set "hub" :requires "t${i}" {:provenance :authored}]`))
      .concat(Array.from({ length: 60 }, (_, i) => `[:edge-set "hub2" :requires "t${2900 + i}" {:provenance :authored}]`));
    const hb = await (await app.append(G, `[{:ev/id "hub1" :ev/ns "${G}" :ev/actor "t" :ev/ts 10 :ev/type :change :ops [${hubOps.join(' ')}]}]`, await seqNow())).text();
    check(!/:error/.test(hb), 'a hub of 2 101 links is added' + (/:error/.test(hb) ? ': ' + hb.slice(0, 120) : ''));
    await page.evaluate(() => { location.hash = '#/c/hub'; });
    await page.waitForFunction(() => loretile.store.window_of() && cljs.core.get(loretile.store.window_of(), cljs.core.keyword('centre')) === 'hub', { timeout: 20000 }).catch(() => {});
    const wh = await page.evaluate(() => cljs.core.clj__GT_js(loretile.store.window_of()));
    check(wh.centre === 'hub' && wh.hidden && wh.hidden.hub === 52 && wh.hidden.hub2 === 10, 'the window says how many links of each hub it left out: ' + JSON.stringify(wh.hidden));
    const hubEdges = await page.evaluate(() => cljs.core.count(cljs.core.filter((e) => cljs.core.get(e, cljs.core.keyword('from')) === 'hub', cljs.core.get(loretile.store.kg(), cljs.core.keyword('edges')))));
    check(hubEdges === 2101 - 52, `the browser holds ${hubEdges} of the hub's 2 101 links (the walked ones and 50 more)`);
    const badge = (title) => page.evaluate((t) => { const n = [...document.querySelectorAll('svg.graph .node')].find((g) => g.querySelector(':scope > title') && g.querySelector(':scope > title').textContent === t);
      const b = n && n.querySelector('.hidden-badge'); return b && { text: b.querySelector('text').textContent, tip: b.querySelector('title').textContent }; }, title);
    await page.waitForFunction(() => document.querySelector('svg.graph .hidden-badge'), { timeout: 10000 }).catch(() => {});
    const bh = await badge('Хаб');
    check(bh && bh.text === '+52' && /52/.test(bh.tip), 'the hub shows «+52» on the map: ' + JSON.stringify(bh));
    check((await badge('Хаб второй') || {}).text === '+10', 'and the other hub «+10»');
    const nBadges = await page.$$eval('svg.graph .hidden-badge', (bs) => bs.length);
    check(nBadges === Object.keys(wh.hidden || {}).length, `only the capped topics show one (${nBadges})`);
    // hub2 is in the window's inner part — opened, it still gets a window of its own
    await page.evaluate(() => { location.hash = '#/c/hub2'; });
    await page.waitForFunction(() => cljs.core.get(loretile.store.window_of(), cljs.core.keyword('centre')) === 'hub2', { timeout: 20000 }).catch(() => {});
    const w3 = await page.evaluate(() => cljs.core.clj__GT_js(loretile.store.window_of()));
    check(w3.centre === 'hub2', 'a capped topic opened in the inner part re-centres the window on it: ' + w3.centre);
    await page.evaluate(() => { location.hash = '#/'; });
    // the ontology page of a big graph on an ontology of its own counts over the
    // whole graph (the server's report), not over the window
    const patch = (b) => fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(b) }).then((x) => x.json());
    const O = 'urn:test:chain-ont', D = 'urn:test:chain';
    await patch({ graph: O, id: 'co', create: { title: 'Chain', ontology: 'ontology' }, nodes: [{ id: 'Item', title: 'Item' }],
      edges: [{ from: 'Item', relation: 'next', to: 'Item', label: 'next' }] });
    const items = Array.from({ length: 2100 }, (_, i) => ({ id: 'i' + i, type: 'Item', title: 'Item ' + i }));
    const links = Array.from({ length: 2099 }, (_, i) => ({ from: 'i' + i, relation: 'next', to: 'i' + (i + 1) }));
    const made = await patch({ graph: D, id: 'cd', create: { title: 'Цепочка', ontology: O }, nodes: items, edges: links });
    await app.append(D, `[{:ev/id "cqn" :ev/ns "${D}" :ev/actor "t" :ev/ts 9 :ev/type :change :ops [[:node-set "cq-next" {:is :cq :question "Что идёт дальше?" :pattern {:relation :next}}]]}]`, 1);
    check(made.stored, 'a graph of 2 100 items on an ontology of its own');
    await page.evaluate((d, o) => { localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Цепочка" :ontology "${o}" :server? true}]`); localStorage.setItem('loretile-graph', `"${d}"`); }, D, O);
    await page.goto(app.base + '#/ontology', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => /2099/.test(document.body.innerText), { timeout: 20000 }).catch(() => {});
    const ont = await page.evaluate(() => document.body.innerText);
    check(await page.evaluate(() => loretile.store.windowed_QMARK_()), 'it is held as a window');
    check(/2099/.test(ont) && /2100/.test(ont), 'its ontology page counts the competency question over the whole graph: ' + ((ont.match(/[^\n]*2099[^\n]*/) || [''])[0]).slice(0, 80));

    // Hide on Home, on a graph held as a window: a view of the window less it — the
    // browser holds more than the window (its links' far ends), which passed the cap and was refused
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' });
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 0, { timeout: 30000 }); await sleep(800);
    await page.evaluate(() => { const n = document.querySelector('svg.graph .node'); n.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, clientX: 300, clientY: 300 })); });
    await page.waitForSelector('.node-menu .nm-hide', { timeout: 5000 }).catch(() => {});
    await page.click('.node-menu .nm-hide').catch(() => {});
    await page.waitForFunction(() => { const s = window.loretileScene(); return s && s.ids && s.ids.length > 0; }, { timeout: 20000 }).catch(() => {});
    const hid = await page.evaluate(() => window.loretileScene());
    // the window named by its centre — CALL window(id) — never its 2 000 ids written out
    check(hid && hid.parts[0].step === 'window' && hid.parts[1].step === 'hide' && hid.ids.length > 1000 && hid.ids.length <= 2000 && !(await page.$('.vb-note')),
      `Hide on a windowed graph: a view of the window less it, not refused (${hid && JSON.stringify(hid.parts.map((p) => p.step))}, ${hid && hid.ids && hid.ids.length} shown)`);

    // a deep link to a topic outside the window, in a fresh browser (2026-12-15): the
    // graph comes from the server and its window re-centres on the linked topic
    const fresh = await (await browser.createBrowserContext()).newPage();
    fresh.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await fresh.setViewport({ width: 1280, height: 900 });
    await fresh.evaluateOnNewDocument(() => { localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
    await fresh.goto(app.base + '#/g/' + encodeURIComponent(G) + '/c/' + outside, { waitUntil: 'networkidle0' });
    await fresh.waitForFunction((id) => cljs.core.get(loretile.store.window_of(), cljs.core.keyword('centre')) === id
      && document.querySelector('.panel') && document.querySelector('.panel').textContent.includes('Тема ' + id.slice(1) + ' '), { timeout: 30000 }, outside).catch(() => {});
    const fw = await fresh.evaluate(() => [cljs.core.deref(loretile.store.current), cljs.core.get(loretile.store.window_of(), cljs.core.keyword('centre')),
      (document.querySelector('.panel') || {}).textContent || '']);
    check(fw[0] === G && fw[1] === outside && fw[2].includes('Тема ' + outside.slice(1) + ' '),
      `a link to a topic outside the window opens the big graph re-centred on it, its popup open (${fw[0]}, centre ${fw[1]})`);
  } finally {
    await browser.close();
    await app.stop();
  }
  // an ontology graph past 2 000 types is read whole: its types are its vocabulary
  {
    const app2 = await startApp({});
    const O = 'urn:test:bigont';
    const nodes = Array.from({ length: 2100 }, (_, i) => ({ id: 'T' + i, title: 'Type ' + i }));
    const r = await fetch(app2.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ graph: O, id: 'o', create: { title: 'Big ontology', ontology: 'ontology' }, nodes, edges: [{ from: 'T0', relation: 'uses', to: 'T1', label: 'uses' }] }) }).then((x) => x.json());
    const w = JSON.parse(await (await fetch(app2.base + 'api/graph/window', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ graph: O }) })).text());
    check(r.stored && w.window.whole === true && w.nodes.length >= 2100, 'an ontology graph of 2 100 types comes whole to a browser');
    const d = (await (await fetch(app2.base + 'api/mcp', { method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'describe-ontology', arguments: { graph: O } } }) })).json()).result.content[0].text;
    check(/uses/.test(d), 'and MCP describes its vocabulary (its relation «uses»)');
    await app2.stop();
  }
  console.log(failures ? `WINDOW CHECK FAILED: ${failures}` : 'WINDOW CHECK OK');
  process.exit(failures ? 1 : 0);
})();
