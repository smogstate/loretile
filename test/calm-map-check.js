// The calmer map (2026-12-23, wiki/UX.md § The map; Denis approved the mockup: «Build looks really cool»).
// On the SQL demo (its «requires» the ordering relation): nothing selected — no name of a relation shown,
// no node's secondary line, nothing dimmed; a node many build on is drawn bigger than a leaf (at most 3×);
// titles regular, a hub's 600; no ego button in the rail any more. A node selected: it grows a quarter,
// its neighbourhood stays, every other node is dimmed to ~0.2 and every other link to ~0.1, its own links
// lit and named (and only those), its secondary line shown; the background tapped — all undimmed again.
// Links are arcs. Usage: node test/calm-map-check.js (it starts the server: test/lib/app.js); SHOTS=<dir>.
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

    // GROUPS FIRST (2026-12-23): the Platform demo (6 types, dense) — opened twice in fresh pages,
    // the same spots both times; its grounds show and never overlap; its links fainter (dense)
    const open = async () => {
      const q = await browser.newPage(); await q.setViewport({ width: 1280, height: 800 });
      await q.evaluateOnNewDocument((SEEN) => { localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1')); }, SEEN);
      await q.goto(app.base + '#/g/' + encodeURIComponent('urn:loretile:demo:platform'));
      await app.loaded(q);
      await q.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 30, { timeout: 30000 });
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
      await q.close();
      return { a, g };
    };
    const o1 = await open(), o2 = await open();
    check(o1.g.n >= 2 && o1.g.overlaps === 0 && o2.g.n === o1.g.n && o2.g.overlaps === 0, `Platform: ${o1.g.n} grounds shown on both opens, none overlapping (${o1.g.overlaps} / ${o2.g.overlaps} overlapping pairs)`);
    check(o1.a === o2.a, 'Platform: two opens lay the graph out on exactly the same spots (deterministic)');
    check(o1.g.bands > 0, `Platform: the links between grounds bundled into ${o1.g.bands} bands`);
    check(o1.g.maxOp <= 0.35, `Platform (dense): an unselected link at most 0.35 opaque (${o1.g.maxOp})`);
    check(o1.g.bold <= 5, `Platform: at most 5 bold titles (${o1.g.bold})`);
  } finally { await browser.close(); await app.stop(); }
  console.log(failures ? `${failures} FAILED` : 'CALM MAP CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
