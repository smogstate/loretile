// The calmer map (2026-12-23, wiki/UX.md § The map; Denis approved the mockup: «Build looks really cool»).
// On the SQL demo (its «requires» the ordering relation): nothing selected — no name of a relation shown,
// no node's secondary line, nothing dimmed; a node many build on is drawn bigger than a leaf (at most 3×);
// titles regular, a hub's 600; no ego button in the rail any more. A node selected: it grows a quarter,
// its neighbourhood stays, every other node is dimmed to ~0.2 and every other link to ~0.1, its own links
// lit and named (and only those), its secondary line shown; the background tapped — all undimmed again.
// Links are arcs. The same graph opens on the same spots: twice, on a phone, ungrouped, written in another
// order; a node added during the first layout leaves the others where they are; a background tap closes the popup.
// Usage: node test/calm-map-check.js (it starts the server: test/lib/app.js); SHOTS=<dir>.
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SEEN = ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'];
(async () => {
  const app = await startApp({ demos: true });
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const p = await browser.newPage();
    p.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await p.setViewport({ width: 1280, height: 800 });
    await p.evaluateOnNewDocument((SEEN) => { localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1')); }, SEEN);
    await p.goto(app.base + '#/g/' + encodeURIComponent('urn:loretile:demo:sql'));
    await app.loaded(p);
    await p.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 10, { timeout: 30000 });
    // settled: the transforms still over two polls
    const at = () => p.evaluate(() => [...document.querySelectorAll('svg.graph .node')].map((n) => n.getAttribute('transform')).join());
    let a = await at();
    for (let i = 0, still = 0; i < 40 && still < 2; i++) { await sleep(500); const b = await at(); still = a === b ? still + 1 : 0; a = b; }
    await p.mouse.move(5, 790);
    const state = () => p.evaluate(() => {
      const svg = document.querySelector('svg.graph');
      const shown = (el) => getComputedStyle(el).display !== 'none';
      const nodes = [...svg.querySelectorAll('.node:not(.node-ghost)')].map((g) => {
        const c = g.querySelector('circle.node-body'), b = c.getBoundingClientRect();
        return { title: g.querySelector(':scope > title').textContent, r: +c.getAttribute('r'), op: +getComputedStyle(g).opacity, sel: g.classList.contains('selected'),
          near: g.classList.contains('near'), hub: g.classList.contains('hub'), x: b.x + b.width / 2, y: b.y + b.height / 2,
          weight: getComputedStyle(g.querySelector('.node-label')).fontWeight, sub: [...g.querySelectorAll('.node-sub')].some(shown),
          top: g.classList.contains('top'), hit: +(g.querySelector('circle.node-hit')?.getAttribute('r') || 0) };
      });
      const edges = [...svg.querySelectorAll('.edge:not(.edge-ghost)')].map((e) => ({ lit: e.classList.contains('lit'), op: +getComputedStyle(e).opacity, tag: e.tagName, d: e.getAttribute('d') || '', shown: getComputedStyle(e).display !== 'none' }));
      return { nodes, edges, hasSel: svg.classList.contains('has-sel'), names: [...svg.querySelectorAll('.edge-text')].filter(shown).length,
        ego: !!document.querySelector('.nav-ego') };
    });
    const s0 = await state();
    check(!s0.hasSel && s0.nodes.every((n) => n.op > 0.95), `nothing selected: nothing dimmed (${s0.nodes.length} nodes)`);
    check(s0.names === 0, `nothing selected: no relation is named (${s0.names} shown)`);
    check(s0.nodes.every((n) => !n.sub), 'nothing selected: no node shows its secondary line');
    check(!s0.ego, 'the rail has no ego button any more');
    check(s0.edges.length > 0 && s0.edges.every((e) => e.tag === 'path' && /Q/.test(e.d)), `every link is a gentle arc (${s0.edges.length})`);
    check(s0.edges.every((e) => Math.abs(e.op - 0.5) < 0.05), 'links are quiet: translucent (0.5 on a sparse map)');
    check(s0.edges.some((e) => !e.shown) && s0.edges.some((e) => e.shown), `links between two grounds are drawn as their band (${s0.edges.filter((e) => !e.shown).length} bundled)`);
    const rs = s0.nodes.map((n) => n.r), big = Math.max(...rs), small = Math.min(...rs);
    check(big >= 1.6 * small && big <= 3.01 * small, `a node many build on is bigger than a leaf, at most 3× (${small.toFixed(1)} … ${big.toFixed(1)})`);
    check(small <= 11 && s0.nodes.every((n) => n.hit >= 22 && n.hit >= n.r), `a leaf is drawn small (${small.toFixed(1)}), every node's tap target ≥ 22 units`);
    const leaf = s0.nodes.find((n) => !n.top), top = s0.nodes.find((n) => n.top), bold = s0.nodes.filter((n) => +n.weight >= 600);
    check(leaf && top && +leaf.weight === 400 && +top.weight === 600 && bold.length <= 5, `titles regular, only the top few 600 (${bold.length} bold)`);

    // select the biggest: it grows a quarter, its neighbourhood stays, the rest dims
    const target = s0.nodes.find((n) => n.r === big);
    await p.mouse.click(target.x, target.y); await sleep(700); await p.mouse.move(5, 790); await sleep(200);
    const s1 = await state();
    const t1 = s1.nodes.find((n) => n.title === target.title);
    check(t1.sel && Math.abs(t1.r - 1.25 * target.r) < 0.6, `the selected node grows a quarter (${target.r.toFixed(1)} → ${t1.r.toFixed(1)})`);
    const near = s1.nodes.filter((n) => n.near), far = s1.nodes.filter((n) => !n.near);
    check(s1.hasSel && near.length >= 2 && far.length > 0 && near.every((n) => n.op > 0.95) && far.every((n) => Math.abs(n.op - 0.2) < 0.03),
      `selected: its ${near.length - 1} neighbours lit, the other ${far.length} dimmed to 0.2`);
    const lit = s1.edges.filter((e) => e.lit), rest = s1.edges.filter((e) => !e.lit);
    check(lit.length >= near.length - 1, `its own links lit (${lit.length})`);
    check(lit.every((e) => e.op > 0.95) && rest.every((e) => Math.abs(e.op - 0.1) < 0.03), 'its links at full strength, every other link dimmed to 0.1');
    check(s1.names === lit.length, `only its links name their relation (${s1.names} names, ${lit.length} links)`);
    check(t1.sub, 'the selected node shows its secondary line');
    if (process.env.SHOTS) await p.screenshot({ path: `${process.env.SHOTS}/calm-selected.png` });

    // the background tapped: undimmed
    await p.mouse.click(640, 790); await sleep(600);
    const s2 = await state();
    check(!s2.hasSel && s2.nodes.every((n) => n.op > 0.95) && s2.names === 0, 'the selection cleared: everything undimmed, no name shown');

    // the selection's popup open (a second tap), the background tapped: the selection clears AND the popup closes
    await p.mouse.click(target.x, target.y); await sleep(500); await p.mouse.click(target.x, target.y); await sleep(700);
    const opened = await p.evaluate(() => location.hash);
    await p.mouse.click(5, 790); await sleep(600);
    const after = await p.evaluate(() => ({ hash: location.hash, sel: !!document.querySelector('svg.graph .node.selected'), has: document.querySelector('svg.graph').classList.contains('has-sel') }));
    check(/\/c\//.test(opened) && !/\/c\//.test(after.hash) && !after.sel && !after.has, `a tap on the map's background with a popup open clears the selection and closes the popup (${opened} → ${after.hash})`);

    // GROUPS FIRST (2026-12-23): the Platform demo (6 types, dense) — opened twice in fresh pages,
    // the same spots both times; its grounds show and never overlap; its links fainter (dense)
    const open = async (urn = 'urn:loretile:demo:platform', min = 30, vp = { width: 1280, height: 800 }, keep = false) => {
      const q = await browser.newPage(); await q.setViewport(vp);
      await q.evaluateOnNewDocument((SEEN) => { localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1')); }, SEEN);
      await q.goto(app.base + '#/g/' + encodeURIComponent(urn));
      await app.loaded(q);
      await q.waitForFunction((min) => document.querySelectorAll('svg.graph .node').length >= min, { timeout: 30000 }, min);
      const tr = () => q.evaluate(() => [...document.querySelectorAll('svg.graph .node')].map((n) => n.querySelector(':scope > title').textContent + '@' + n.getAttribute('transform')).sort().join('|'));
      let a = await tr();
      for (let i = 0, still = 0; i < 60 && still < 2; i++) { await sleep(500); const b = await tr(); still = a === b ? still + 1 : 0; a = b; }
      await sleep(600);
      const g = await q.evaluate(() => {
        // round grounds: two discs overlap when their centres are closer than their radii
        const ps = [...document.querySelectorAll('.ground circle')].map((c) => [+c.getAttribute('cx'), +c.getAttribute('cy'), +c.getAttribute('r')]);
        let overlaps = 0;
        for (let i = 0; i < ps.length; i++) for (let j = i + 1; j < ps.length; j++) if (Math.hypot(ps[i][0] - ps[j][0], ps[i][1] - ps[j][1]) < ps[i][2] + ps[j][2]) overlaps++;
        const op = [...document.querySelectorAll('.edge')].filter((e) => getComputedStyle(e).display !== 'none').map((e) => +getComputedStyle(e).opacity);
        return { n: ps.length, overlaps, bands: document.querySelectorAll('.band').length, maxOp: Math.max(...op),
          bold: [...document.querySelectorAll('.node .node-label')].filter((l) => +getComputedStyle(l).fontWeight >= 600).length };
      });
      const vb = await q.$eval('svg.graph', (e) => e.getAttribute('viewBox'));
      if (keep) return { a, g, vb, q, tr };
      await q.close();
      return { a, g, vb };
    };
    const o1 = await open(), o2 = await open();
    check(o1.g.n >= 2 && o1.g.overlaps === 0 && o2.g.n === o1.g.n && o2.g.overlaps === 0, `Platform: ${o1.g.n} grounds shown on both opens, none overlapping (${o1.g.overlaps} / ${o2.g.overlaps} overlapping pairs)`);
    check(o1.a === o2.a, 'Platform: two opens lay the graph out on exactly the same spots (deterministic)');
    check(o1.g.bands > 0, `Platform: the links between grounds bundled into ${o1.g.bands} bands`);
    check(o1.g.maxOp <= 0.35, `Platform (dense): an unselected link at most 0.35 opaque (${o1.g.maxOp})`);
    check(o1.g.bold <= 5, `Platform: at most 5 bold titles (${o1.g.bold})`);

    // the same spots at another screen size (a phone), and for an UNGROUPED graph (the SQL demo: one type) on both
    const o3 = await open('urn:loretile:demo:platform', 30, { width: 390, height: 760 });
    check(o3.a === o1.a, 'Platform: a phone-sized screen lays it out on the same spots');
    const u1 = await open('urn:loretile:demo:sql', 10), u2 = await open('urn:loretile:demo:sql', 10, { width: 390, height: 760 });
    check(u1.a === u2.a && u1.a.length > 0, 'SQL (ungrouped): two opens at two screen sizes lay it out on the same spots');

    // the same graph written in another ORDER (its rows come back in another order): the same spots
    const ONT = 'urn:test:ontology:order';
    const ont = { graph: ONT, id: 'o1', create: { title: 'Order model', ontology: 'ontology' },
      nodes: ['Alpha', 'Beta', 'Gamma', 'Delta'].map((id) => ({ id, title: id })),
      edges: [['Alpha', 'feeds', 'Beta'], ['Beta', 'feeds', 'Gamma'], ['Gamma', 'feeds', 'Delta'], ['Alpha', 'feeds', 'Delta'], ['Beta', 'feeds', 'Delta'], ['Alpha', 'feeds', 'Alpha']]
        .map(([from, relation, to]) => ({ from, relation, to, label: 'feeds' })) };
    const types = ['Alpha', 'Beta', 'Gamma', 'Delta'];
    const nodes = types.flatMap((t) => [1, 2, 3, 4, 5].map((i) => ({ id: `${t.toLowerCase()}-${i}`, type: t, title: `${t} ${i}` })));
    const edges = [['alpha', 'beta'], ['beta', 'gamma'], ['gamma', 'delta'], ['alpha', 'delta'], ['beta', 'delta']]
      .flatMap(([a, b]) => [1, 2, 3, 4, 5].map((i) => ({ from: `${a}-${i}`, relation: 'feeds', to: `${b}-${((i * 2) % 5) + 1}` })));
    edges.push(...[1, 2, 3, 4].map((i) => ({ from: `alpha-${i}`, relation: 'feeds', to: `alpha-${i + 1}` })));
    const post = async (b) => { const r = await fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(b) });
      if (!r.ok) throw new Error('patch failed: ' + r.status + ' ' + await r.text()); };
    await post(ont);
    await post({ graph: 'urn:test:order:one', id: 'd1', create: { title: 'One', ontology: ONT }, nodes, edges });
    // the other: nodes and links reversed, in two writes (links between Delta and the rest first)
    const rev = [...edges].reverse();
    await post({ graph: 'urn:test:order:two', id: 'd1', create: { title: 'Two', ontology: ONT }, nodes: [...nodes].reverse(), edges: rev.filter((e) => /delta/.test(e.to)) });
    await post({ graph: 'urn:test:order:two', id: 'd2', nodes: [], edges: rev.filter((e) => !/delta/.test(e.to)) });
    const w1 = await open('urn:test:order:one', 20), w2 = await open('urn:test:order:two', 20);
    check(w1.g.n >= 2 && w1.a === w2.a, `a graph written in another order is laid out on the same spots (${w1.g.n} grounds)`);

    // a node added while the first layout still runs: the others go on from where they are — never back to the start
    {
      const q = await browser.newPage(); await q.setViewport({ width: 1280, height: 800 });
      await q.evaluateOnNewDocument((SEEN) => { localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1')); }, SEEN);
      await q.goto(app.base + '#/g/' + encodeURIComponent('urn:test:order:one'));
      await app.loaded(q);
      const spots = () => q.evaluate(() => Object.fromEntries([...document.querySelectorAll('svg.graph .node')].map((n) => {
        const m = /translate\(([-\d.e]+)[ ,]+([-\d.e]+)/.exec(n.getAttribute('transform') || ''); return [n.querySelector(':scope > title').textContent, m ? [+m[1], +m[2]] : null]; })));
      await q.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 20, { timeout: 30000 });
      const p0 = await spots(); await sleep(700); const p1 = await spots();
      await post({ graph: 'urn:test:order:one', id: 'd-late', nodes: [{ id: 'alpha-6', type: 'Alpha', title: 'Alpha 6' }], edges: [{ from: 'alpha-6', relation: 'feeds', to: 'alpha-1' }] });
      await q.evaluate(() => loretile.sync.sync_BANG_.call(null, loretile.store.current.state));
      await q.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 21, { timeout: 15000, polling: 5 }).catch(() => {});
      const p2 = await spots();
      const mean = (a, b) => { const ks = Object.keys(b).filter((k) => a[k] && b[k]); return ks.reduce((t, k) => t + Math.hypot(a[k][0] - b[k][0], a[k][1] - b[k][1]), 0) / Math.max(1, ks.length); };
      const fromNow = mean(p2, p1), fromStart = mean(p2, p0), moved = mean(p1, p0);
      check(Object.keys(p2).length >= 21 && moved > 5 && fromNow < fromStart,
        `a node added during the first layout: the others stay where they had got to (${fromNow.toFixed(1)} from there, ${fromStart.toFixed(1)} from the start, ${moved.toFixed(1)} moved before)`);
      await q.close();
    }

    // a drag never hides the grounds: the dragged node leaves its area with a faint tether, every ground stays;
    // then Reset layout: EXACTLY a fresh open's look (spots and framing), and Undo brings the drag back
    {
      const o = await open('urn:test:order:two', 20, { width: 1280, height: 800 }, true); const q = o.q;
      check(await q.$('.nav-reset') === null, 'an untouched grouped map: no Reset layout button');
      const from = await q.evaluate(() => { const g = [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === 'Gamma 3');
        const b = g.querySelector('.node-body').getBoundingClientRect(); return [b.x + b.width / 2, b.y + b.height / 2]; });
      await q.mouse.move(from[0], from[1]); await q.mouse.down();
      for (let i = 1; i <= 15; i++) { await q.mouse.move(from[0] + i * 22, from[1] + i * 14); await sleep(30); }
      await q.mouse.up(); await sleep(2500);
      const dg = await q.evaluate(() => ({ n: document.querySelectorAll('.ground circle').length, tethers: document.querySelectorAll('.ground .tether').length }));
      check(dg.n === o.g.n && dg.tethers === 1, `after a drag every ground still shows (${dg.n} of ${o.g.n}), the dragged node tethered to its own (${dg.tethers})`);
      const draggedAt = await o.tr();
      const g3 = (s) => (s.split('|').find((x) => x.startsWith('Gamma 3@')) || '');
      await q.click('.nav-reset'); await sleep(500);
      const undo = await q.$('.notice .notice-act'); if (undo) { await undo.click(); await sleep(1500); }
      check(!!undo && g3(await o.tr()) === g3(draggedAt), 'Reset layout\'s Undo: the dragged node back where it was dropped');
      await q.click('.nav-reset'); await sleep(1000);
      let a = await o.tr();
      for (let i = 0, still = 0; i < 60 && still < 2; i++) { await sleep(500); const b = await o.tr(); still = a === b ? still + 1 : 0; a = b; }
      await sleep(1500);
      const vb = await q.$eval('svg.graph', (e) => e.getAttribute('viewBox'));
      check(await o.tr() === o.a, 'Reset layout (grouped): every node on the spot a fresh open gives');
      check(vb === o.vb, `Reset layout (grouped): the fresh open's framing (${vb} vs ${o.vb})`);
      await q.close();
    }

    // MORE THAN 8 TYPES: the 7 biggest a ground each, the rest one «Other types»; untyped nodes a ground of their own
    {
      const ON = 'urn:test:ontology:many';
      const T = Array.from({ length: 10 }, (_, i) => 'T' + i);
      await post({ graph: ON, id: 'o1', create: { title: 'Many', ontology: 'ontology' }, nodes: T.map((id) => ({ id, title: id })),
        edges: T.slice(1).map((t, i) => ({ from: t, relation: 'near', to: T[i], label: 'near' })) });
      const ns = T.flatMap((t, i) => Array.from({ length: 12 - i }, (_, j) => ({ id: `${t.toLowerCase()}-${j}`, type: t, title: `${t} ${j}` })));
      const es = T.slice(1).map((t, i) => ({ from: `${t.toLowerCase()}-0`, relation: 'near', to: `${T[i].toLowerCase()}-0` }));
      await post({ graph: 'urn:test:many', id: 'd1', create: { title: 'Many types', ontology: ON }, nodes: ns, edges: es });
      const m = await open('urn:test:many', ns.length, { width: 1280, height: 800 }, true);
      const groups = await m.q.$$eval('.ground', (gs) => gs.map((g) => g.getAttribute('data-group')));
      check(groups.length === 8 && groups.includes('other') && groups.filter((x) => /T[0-6]$/.test(x)).length === 7,
        `10 types: the 7 biggest a ground each plus «Other types» (${groups.join(', ')})`);
      await m.q.close();
      // untyped nodes: no write path makes one in a typed graph (the guard refuses «unknown-node-type»), so the
      // rule itself is asked — the one helper the layout, the grounds and Reset layout read (`ui/type-groups`)
      const ug = await browser.newPage(); await ug.goto(app.base, { waitUntil: 'networkidle0' });
      const rule = await ug.evaluate(() => {
        const kg = (s) => cljs.reader.read_string(s);
        const ask = (s, ids) => { const v = loretile.ui.type_groups(kg(s), cljs.core.vec(cljs.core.js__GT_clj(ids)));
          return v ? cljs.core.clj__GT_js(cljs.core.map.call(null, (k) => String(cljs.core.name(k)), cljs.core.keys(v))).sort() : null; };
        return { mixed: ask('{:concepts {"a" {:kind :T} "b" {:kind :T} "c" {} "d" {}}}', ['a', 'b', 'c', 'd']),
          one: ask('{:concepts {"a" {:kind :T} "b" {:kind :T}}}', ['a', 'b']),
          onto: ask('{:ontology-graph? true :concepts {"a" {:kind :T} "b" {:kind :U}}}', ['a', 'b']) };
      });
      await ug.close();
      check(JSON.stringify(rule.mixed) === '["T","untyped"]' && rule.one === null && rule.onto === null,
        `untyped nodes a group of their own; one type, or an ontology, no groups (${JSON.stringify(rule)})`);
    }
  } finally { await browser.close(); await app.stop(); }
  console.log(failures ? `${failures} FAILED` : 'CALM MAP CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
