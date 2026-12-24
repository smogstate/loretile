// A big graph's map is a star system (ui/build-hood!, wiki/Code.md § the map;
// Denis 2026-12-02 on 3 576 topics: «I click a node and it teleports», «we
// need better grouping», «I can't scroll out», «find nodes with most
// connections and build around them»). What must hold past 500 topics:
// it opens on the most connected topic and lists the hubs (the views drop-down's
// last section; the palette, nothing typed); a tapped topic is
// selected, «Центр здесь» re-forms the map round it, framed; its neighbours
// sit in one arc per relation and direction, each labelled with its count;
// zoomed all the way out the whole neighbourhood is in view; a topic opened
// from its address lands in the middle of the view; a hub in the list
// re-centres the map. «+N» opens and folds (Denis 2026-12-03: «allow user to
// open and close those»): a planet's moons fan out beside it and nothing else
// moves, what they land on gives way, «−» folds them back; an arc's «+M» opens
// its planets; a window's hub «+N» fetches its links beside the window; a
// dragged planet pulls its moons along. And a long ordering chain in LAYERS
// mode is no longer one row of nodes with edges running off into the void.
// Usage: node test/ego-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const { bigGraph } = require('./lib/big-graph');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
const N = 800;
const G = 'urn:loretile:graph:demo', C = 'urn:test:chain', F = 'urn:test:fan', W = 'urn:test:wide';
// one change of nodes and `requires` links: [[id title] …], [[from to] …]
const change = (gid, id, title, nodes, links) => `{:ev/id "${id}" :ev/ns "${gid}" :ev/actor "gen" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "${title}"}] `
  + nodes.map(([n, t]) => `[:node-set "${n}" {:title "${t}" :status :accepted}]`).join(' ') + ' '
  + links.map(([a, b]) => `[:edge-set "${a}" :requires "${b}" {:provenance :authored}]`).join(' ') + ']}';
const range = (n, f) => Array.from({ length: n }, (_, i) => f(i));

// in the page: the map's state
const STATE = () => {
  const kw = cljs.core.keyword, get = cljs.core.get;
  const kg = loretile.store.kg(), h = loretile.ui.hood(kg);
  const vb = cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.vb));
  const at = {};
  for (const g of document.querySelectorAll('svg.graph .node')) {
    const t = g.querySelector(':scope > title'); const m = (g.getAttribute('transform') || '').match(/translate\(([-\d.e]+),([-\d.e]+)\)/);
    const b = g.querySelector('.node-body').getBoundingClientRect();
    if (t && m) at[t.textContent] = { x: +m[1], y: +m[2], sx: b.x + b.width / 2, sy: b.y + b.height / 2 };
  }
  const ids = cljs.core.clj__GT_js(get(h, kw('ids')));
  const depth = cljs.core.clj__GT_js(get(h, kw('depth')));
  const parent = cljs.core.clj__GT_js(get(h, kw('parent')));
  const titles = {}; for (const id of ids) titles[id] = get(get(get(kg, kw('concepts')), id), kw('title'));
  return { centre: get(h, kw('centre')), ids, depth, parent, titles, vb, at };
};

async function seed(app, gid, evs) {
  for (let i = 0; i < evs.length; i += 2000) {
    const r = await (await app.append(gid, '[' + evs.slice(i, i + 2000).join(' ') + ']', i / 2000)).text();
    if (/:error/.test(r)) throw new Error('seeding ' + gid + ': ' + r.slice(0, 200));
  }
}

(async () => {
  const app = await startApp({});
  await seed(app, G, bigGraph(N, G));
  // a long ordering chain: t_i requires t_{i-1}
  const chain = [`{:ev/id "c0" :ev/ns "${C}" :ev/actor "gen" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Цепочка"}] `
    + Array.from({ length: N }, (_, i) => `[:node-set "t${i}" {:title "Звено ${i}" :status :accepted}]`).join(' ') + ' '
    + Array.from({ length: N - 1 }, (_, i) => `[:edge-set "t${i + 1}" :requires "t${i}" {:provenance :authored}]`).join(' ') + ']}'];
  await seed(app, C, chain);
  // a fan: hub h with 150 planets on one arc (more than its 60), planets a0 and
  // a1 with 30 moons each (more than their 8), 400 topics elsewhere so it is a big graph
  await seed(app, F, [change(F, 'f0', 'Веер', [['h', 'Ступица'], ...range(150, (i) => ['a' + i, 'Луч ' + i]), ...range(30, (i) => ['m' + i, 'Луна ' + i]), ...range(30, (i) => ['n' + i, 'Спутник ' + i]), ...range(400, (i) => ['f' + i, 'Прочее ' + i])],
    [...range(150, (i) => ['a' + i, 'h']), ...range(30, (i) => ['m' + i, 'a0']), ...range(30, (i) => ['n' + i, 'a1']), ...range(399, (i) => ['f' + (i + 1), 'f' + i])])]);
  // past 2 000 topics, a WINDOW: hub c with 2 050 planets fills it, planet p0's
  // 200 moons are mostly left on the server (its links capped: «+N» hidden)
  await seed(app, W, [change(W, 'w0', 'Окно', [['c', 'Центр'], ...range(2050, (i) => ['p' + i, 'Планета ' + i]), ...range(200, (i) => ['l' + i, 'Спутник ' + i])],
    [...range(2050, (i) => ['p' + i, 'c']), ...range(200, (i) => ['l' + i, 'p0'])])]);
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    const open = async (gid, title, places) => {
      await page.goto(app.base, { waitUntil: 'networkidle0' });
      await page.evaluate((g, t, places) => {
        localStorage.clear(); localStorage.setItem('loretile-locale', 'ru'); localStorage.setItem('loretile-layout', 'layers');
        if (places) localStorage.setItem('loretile-positions', JSON.stringify({ [g]: places }));
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
        localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "${t}" :server? true}]`); localStorage.setItem('loretile-graph', `"${g}"`);
      }, gid, title, places);
      await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 30, { timeout: 60000 });
      await sleep(1500);
    };
    const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });

    // every topic with a place remembered far off (an old drag on this device, before the star
    // system, or in another centre's): the system is laid out by its rule all the same
    const remembered = {}; for (let i = 0; i < N; i++) remembered['t' + i] = [40000 + i, -40000 - i];
    await open(G, 'Большой', remembered);
    await shot('ego-1-opened');
    {
      const g = await page.evaluate(() => {
        const at = (n) => { const m = n.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/); return [+m[1], +m[2]]; };
        const c = cljs.core.get(loretile.ui.hood(loretile.store.kg()), cljs.core.keyword('centre'));
        const title = cljs.core.get(cljs.core.get(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts')), c), cljs.core.keyword('title'));
        const nodes = [...document.querySelectorAll('svg.graph .node')];
        const cn = nodes.find((n) => n.querySelector(':scope > title').textContent === title);
        const orbit = Math.max(...[...document.querySelectorAll('.ego-orbit')].map((o) => +o.getAttribute('r')));
        const arcs = [...document.querySelectorAll('.ego-arc')].map((a) => {
          const m = a.querySelector('path').getAttribute('d').match(/^M([-\d.e]+),([-\d.e]+) A([-\d.e]+),/);
          const l = a.querySelector('.ego-arc-label');
          return { x0: +m[1], y0: +m[2], r: +m[3], lx: +l.getAttribute('x'), ly: +l.getAttribute('y') };
        });
        return { centre: at(cn), orbit, ds: nodes.map((n) => { const [x, y] = at(n); return [n.querySelector(':scope > title').textContent, x, y]; }), arcs };
      });
      const [cx, cy] = g.centre, lim = g.orbit + 2 * 110 + 60;
      const off = g.ds.filter(([, x, y]) => Math.hypot(x - cx, y - cy) > lim);
      check(g.ds.length > 30 && off.length === 0, `remembered places far off: every shown topic stays in the system, within ${Math.round(lim)} of its centre`
        + (off.length ? ` (${off.length} not: ${off[0][0]} at ${Math.round(Math.hypot(off[0][1] - cx, off[0][2] - cy))})` : ` (${g.ds.length} topics)`));
      const loose = g.arcs.filter((a) => Math.abs(Math.hypot(a.x0 - cx, a.y0 - cy) - a.r) > 2 || Math.abs(Math.hypot(a.lx - cx, a.ly - cy) - a.r) > 60);
      check(g.arcs.length > 0 && loose.length === 0, `each arc is round the centre and its label beside it (${g.arcs.length} arcs, ${loose.length} astray)`);
    }
    // the graph's degrees, counted here from its edges
    const deg = await page.evaluate(() => {
      const d = {}; const es = cljs.core.clj__GT_js(cljs.core.get(loretile.store.kg(), cljs.core.keyword('edges')));
      for (const e of es) if (e.type !== 'grounded-in') { d[e.from] = (d[e.from] || 0) + 1; d[e.to] = (d[e.to] || 0) + 1; }
      return d;
    });
    const order = Object.keys(deg).filter((id) => /^t\d+$/.test(id)).sort((a, b) => deg[b] - deg[a] || (a < b ? -1 : 1));
    let s = await page.evaluate(STATE);
    check(s.centre === order[0], `it opens on the most connected topic: ${s.centre} (${deg[s.centre]} links; the most: ${order[0]}, ${deg[order[0]]})`);
    // the most connected: the views drop-down's last section — collapsed until
    // opened (it covered the map's left side), then remembered open
    check(!!(await page.$('details.views-dd.has-hubs')) && !(await page.$('details.hubs')), 'the views drop-down starts closed, the most connected inside it');
    await page.click('.views-dd > summary'); await page.waitForSelector('details.hubs');
    check(await page.$eval('details.hubs', (d) => !d.open), 'its «Самые связанные» section starts collapsed');
    await page.click('details.hubs summary'); await sleep(200);
    check(await page.evaluate(() => localStorage.getItem('loretile-hubs-open')) === '1', 'opened, it is remembered open on this device');
    const hubs = await page.$$eval('.hubs li', (ls) => ls.map((l) => [l.querySelector('.hub-t').textContent, +l.querySelector('.hub-n').textContent]));
    check(hubs.length === 20 && hubs.every(([, n], i) => n === deg[order[i]]) && hubs[0][0] === s.titles[order[0]],
      'the hubs list shows the 20 most connected, most first: ' + JSON.stringify(hubs.slice(0, 3)));
    // the section folded again: the drop-down stays open (the inner toggle reaches its handler too)
    await page.click('details.hubs summary'); await sleep(200);
    check(await page.$eval('details.views-dd', (d) => d.open) && await page.$eval('details.hubs', (d) => !d.open), 'folding the section leaves the drop-down open');
    await page.click('details.hubs summary'); await sleep(200);
    const scaleOf = (id) => page.evaluate((id) => { const g = [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === id); return g && +g.querySelector('.node-body').getAttribute('r'); }, id);
    check(await scaleOf(s.titles[s.centre]) > 27 * 1.4, 'the centre is drawn as a star, bigger by its links');
    check(await page.$$eval('.ego-orbit', (o) => o.length) >= 1, 'with its orbits drawn');
    const moons = await page.$$eval('.moons-badge text', (ts) => ts.map((t) => t.textContent));
    check(moons.length > 0 && moons.every((m) => /^\+\d+$/.test(m)), `a planet with more moons than fit says «+N» (${moons.length}: ${moons.slice(0, 3)})`);
    // moons sit beside their planet: the angle round the star of each to its planet's, the median
    {
      const c0 = s.at[s.titles[s.centre]], ang = (id) => { const p = s.at[s.titles[id]]; return Math.atan2(p.y - c0.y, p.x - c0.x); };
      const off = s.ids.filter((id) => s.depth[id] === 2).map((id) => { const d = Math.abs(ang(id) - ang(s.parent[id])); return Math.min(d, 2 * Math.PI - d); }).sort((a, b) => a - b);
      const med = off[Math.floor(off.length / 2)];
      check(off.length > 0 && med < 0.35, `moons sit beside their planet (median ${med && med.toFixed(2)} rad off it, of ${off.length})`);
    }

    // (a) a topic tapped on the map is only selected; «Центр здесь» frames its system
    const svgRect = await page.$eval('svg.graph', (e) => { const r = e.getBoundingClientRect(); return { x: r.x, y: r.y, w: r.width, h: r.height }; });
    const inside = (p, m = 60) => p.sx > svgRect.x + 300 && p.sx < svgRect.x + svgRect.w - m && p.sy > svgRect.y + m && p.sy < svgRect.y + svgRect.h - 80;
    const pick = s.ids.find((id) => s.depth[id] === 2 && s.at[s.titles[id]] && inside(s.at[s.titles[id]]))
      || s.ids.find((id) => s.depth[id] === 1 && s.at[s.titles[id]] && inside(s.at[s.titles[id]]));
    const before = s.at[s.titles[pick]];
    await page.mouse.click(before.sx, before.sy); await sleep(600);
    // a tap only selects (Denis 2026-12-03: no rebuild on a tap); «Центр здесь» builds round it
    check((await page.evaluate(STATE)).centre === s.centre && await page.evaluate(() => !!document.querySelector('svg.graph .node.selected')),
      'a tap on a topic selects it — the system is not rebuilt round it');
    await page.click('.orbit-views .orbit-hit'); await page.waitForSelector('.node-menu .nm-centre', { timeout: 3000 }).catch(() => {});
    await page.click('.node-menu .nm-centre').catch(() => {});
    await page.waitForFunction((id) => cljs.core.get(loretile.ui.hood(loretile.store.kg()), cljs.core.keyword('centre')) === id, { timeout: 10000 }, pick).catch(() => {});
    await sleep(900);
    const s2 = await page.evaluate(STATE);
    const after = s2.at[s2.titles[pick]];
    check(s2.centre === pick, `«Центр здесь»: it is the new centre: ${s2.centre}`);
    // (2026-12-04 navigation review: it stayed where it stood, its system mostly off
    // the top edge) — the view ends framed: the centre in its middle 60%, its inner ring in view
    const mid60 = (p) => p.sx > svgRect.x + 0.2 * svgRect.w && p.sx < svgRect.x + 0.8 * svgRect.w && p.sy > svgRect.y + 0.2 * svgRect.h && p.sy < svgRect.y + 0.8 * svgRect.h;
    const ring1 = s2.ids.filter((id) => s2.depth[id] === 1).map((id) => s2.at[s2.titles[id]]);
    const seen = (p) => p && p.sx > svgRect.x && p.sx < svgRect.x + svgRect.w && p.sy > svgRect.y && p.sy < svgRect.y + svgRect.h;
    check(after && mid60(after), `and the view frames it: in the middle 60% (${after && Math.round(after.sx)},${after && Math.round(after.sy)})`);
    check(ring1.length > 0 && ring1.every(seen), `with its inner ring in view (${ring1.filter(seen).length} of ${ring1.length})`);
    await shot('ego-2-recentred');

    // (b) its neighbours in one arc per relation and direction, each labelled with its count
    const X = s2.centre;
    const groups = await page.evaluate((x) => {
      const es = cljs.core.clj__GT_js(cljs.core.get(loretile.store.kg(), cljs.core.keyword('edges')));
      const g = {}; for (const e of es) if (e.type !== 'grounded-in') {
        if (e.from === x) g[e.to] = g[e.to] || 'out:' + e.type; else if (e.to === x) g[e.from] = g[e.from] || 'in:' + e.type;
      }
      return g;
    }, X);
    const ring = s2.ids.filter((id) => s2.depth[id] === 1);
    const c = s2.at[s2.titles[X]];
    const around = ring.map((id) => ({ id, g: groups[id], a: Math.atan2(s2.at[s2.titles[id]].y - c.y, s2.at[s2.titles[id]].x - c.x) })).sort((p, q) => p.a - q.a);
    const kinds = new Set(around.map((p) => p.g));
    const turns = around.filter((p, i) => p.g !== around[(i + 1) % around.length].g).length;
    check(ring.length > 0 && ring.every((id) => groups[id]), `the ring holds ${ring.length} neighbours, all of them`);
    check(kinds.size < 2 || turns === kinds.size, `each relation's neighbours lie in one arc (${kinds.size} arcs, ${turns} changes going round)`);
    const labels = await page.$$eval('.ego-arc-label', (ts) => ts.map((t) => t.textContent));
    const count = (k) => Object.values(groups).filter((g) => g === k).length;
    check([...kinds].every((k) => labels.some((l) => l.endsWith('· ' + count(k)))) && labels.length === kinds.size,
      'each arc is labelled with its relation and count: ' + JSON.stringify(labels));

    // (c) zoomed all the way out, every shown topic is in view — out until the view
    // stops growing: pushed on past that, the map goes up to the galaxy (galaxies-check)
    await page.mouse.move(svgRect.x + svgRect.w / 2, svgRect.y + svgRect.h / 2);
    for (let i = 0, w = 0; i < 40; i++) {
      await page.mouse.wheel({ deltaY: 400 }); await sleep(20);
      const w2 = await page.evaluate(() => cljs.core.get(cljs.core.deref(loretile.ui.vb), cljs.core.keyword('w')));
      if (w2 === w) break; w = w2;
    }
    await sleep(300);
    const s3 = await page.evaluate(STATE);
    check(await page.evaluate(() => cljs.core.deref(loretile.ui.level) === null) && Object.keys(s3.at).length > 30,
      `zoomed out to the bound, still the star system (${Object.keys(s3.at).length} topics drawn)`);
    const out = Object.entries(s3.at).filter(([, p]) => p.sx < svgRect.x || p.sx > svgRect.x + svgRect.w || p.sy < svgRect.y || p.sy > svgRect.y + svgRect.h);
    check(out.length === 0, `zoomed out, all ${Object.keys(s3.at).length} shown topics are in view` + (out.length ? ` (${out.length} not: ${out[0][0]})` : ''));
    await shot('ego-3-zoomed-out');

    // (d) a topic opened from its address that was not on the map lands in the middle of the view
    const far = await page.evaluate((shown) => { const ks = cljs.core.clj__GT_js(cljs.core.keys(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts')))); return ks.find((k) => /^t\d+$/.test(k) && !shown.includes(k)); }, s3.ids);
    const vb0 = s3.vb;
    await page.evaluate((id) => { location.hash = '#/c/' + id; }, far);
    await page.waitForFunction((id) => cljs.core.get(loretile.ui.hood(loretile.store.kg()), cljs.core.keyword('centre')) === id, { timeout: 10000 }, far).catch(() => {});
    await sleep(900);
    const s4 = await page.evaluate(STATE);
    const p4 = s4.at[s4.titles[far]];
    check(s4.centre === far && p4 && Math.hypot(p4.x - vb0.cx, p4.y - vb0.cy) < 1,
      `a topic opened from its address (${far}) is the centre, in the middle of the view: ${p4 && [Math.round(p4.x - vb0.cx), Math.round(p4.y - vb0.cy)]}`);
    await page.evaluate(() => { location.hash = '#/'; });
    await sleep(300);

    // a hub in the list re-centres the map — the palette offers them too (Ctrl+K, nothing typed)
    await page.keyboard.down('Control'); await page.keyboard.press('KeyK'); await page.keyboard.up('Control');
    await page.waitForSelector('.cmd-input');
    const pal = await page.$$eval('.cmd-list li', (ls) => ls.map((l) => [l.querySelector('.cmd-label').textContent, (l.querySelector('.cmd-group') || {}).textContent]));
    check(pal.length >= 8 && pal.slice(0, 8).every(([, g]) => g === 'Самые связанные') && pal[0][0] === s.titles[order[0]],
      'the palette, nothing typed: the most connected first: ' + JSON.stringify(pal.slice(0, 2)));
    await page.keyboard.press('Escape'); await sleep(200);
    const [h2] = await page.$$('.hubs li button');
    await h2.click();
    await page.waitForFunction((id) => cljs.core.get(loretile.ui.hood(loretile.store.kg()), cljs.core.keyword('centre')) === id, { timeout: 10000 }, order[0]).catch(() => {});
    check((await page.evaluate(STATE)).centre === order[0], 'a tap on the first hub builds the map around it');
    await page.evaluate(() => loretile.ui.fit_all_BANG_(90)); await sleep(900);
    await shot('ego-4-star-system');

    // «+N» opens and folds (Denis 2026-12-03: «allow user to open and close those,
    // so user can shrink view or expand»): a planet's moons fan out beside it,
    // nothing else moves; an arc's «+M» opens its planets; «−» folds either back
    await open(F, 'Веер');
    const kids = (s, p) => s.ids.filter((id) => s.parent[id] === p).length;
    const nodeOf = (title) => page.evaluateHandle((t) => [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === t), title);
    const tap = async (title, sel) => { const h = await (await nodeOf(title)).$(sel); await h.click(); };
    // on the MAP (graph units): a «+N» whose arrivals land off screen pans the view to them
    const moved = (a, b, title) => { const p = a.at[title], q = b.at[title]; return p && q ? Math.hypot(p.x - q.x, p.y - q.y) : Infinity; };
    // pairs of drawn topics whose discs overlap (world units, 1 of slack)
    const overlaps = () => page.evaluate(() => {
      const bad = [...document.querySelectorAll('svg.graph .node')].map((g) => g.getAttribute('transform')).filter((t) => !/translate\(([-\d.e]+),([-\d.e]+)\)/.test(t));
      if (bad.length) return ['bad transforms: ' + bad.slice(0, 3).join(' | ')];
      const ns = [...document.querySelectorAll('svg.graph .node')].map((g) => { const m = g.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/); return [+m[1], +m[2], +g.querySelector('.node-body').getAttribute('r'), g.querySelector(':scope > title').textContent]; });
      const out = []; for (let i = 0; i < ns.length; i++) for (let j = i + 1; j < ns.length; j++) if (Math.hypot(ns[i][0] - ns[j][0], ns[i][1] - ns[j][1]) < ns[i][2] + ns[j][2] - 1) out.push(ns[i][3] + ' / ' + ns[j][3]);
      return out;
    });
    {
      const f1 = await page.evaluate(STATE);
      check(f1.centre === 'h' && kids(f1, 'a0') === 8, `the fan: centred on h, planet a0 shows its first 8 moons (${f1.centre}, ${kids(f1, 'a0')})`);
      const badge = await page.evaluate(() => [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === 'Луч 0').querySelector('.moons-badge text').textContent);
      check(badge === '+22', 'its «+N» says how many are left off: ' + badge);
      await shot('ego-6-fan');
      await tap('Луч 0', '.moons-badge'); await sleep(900);
      const pulsing = await page.$$eval('svg.graph .node.arrived', (ns) => ns.length);
      const f2 = await page.evaluate(STATE);
      check(pulsing === 22, `the 22 that arrived pulse once (${pulsing} marked)`);
      const others = Object.keys(f1.at).filter((t) => f2.at[t]).map((t) => moved(f1, f2, t));
      check(kids(f2, 'a0') === 30, `«+22» tapped: a0's moons open, ${kids(f2, 'a0')} of 30`);
      check(f2.centre === 'h' && moved(f1, f2, 'Ступица') <= 3 && moved(f1, f2, 'Луч 0') <= 3,
        `the centre and the planet stay (${moved(f1, f2, 'Ступица').toFixed(1)}, ${moved(f1, f2, 'Луч 0').toFixed(1)} px)`);
      check(Math.max(...others) <= 3, `nothing else on the map moved (at most ${Math.max(...others).toFixed(1)} px)`);
      const ov = await overlaps();
      check(ov.length === 0, `no two topics overlap once the moons settled (${ov.length}${ov.length ? ': ' + ov[0] : ''})`);
      {
        const box = await page.$eval('svg.graph', (e) => { const b = e.getBoundingClientRect(); return { l: b.left, r: b.right, t: b.top, b: b.bottom }; });
        const arrived = f2.ids.filter((id) => f2.parent[id] === 'a0').map((id) => f2.at[f2.titles[id]]).filter(Boolean);
        const out = arrived.filter((p) => p.sx < box.l || p.sx > box.r || p.sy < box.t || p.sy > box.b).length;
        check(f2.vb.w >= f1.vb.w - 1 && out === 0, `the moons it opened are all in view (${out} of ${arrived.length} off), never zoomed in (w ${f1.vb.w.toFixed(0)} → ${f2.vb.w.toFixed(0)})`);
      }
      const t2 = await page.evaluate(() => [...[...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === 'Луч 0').querySelectorAll('.moons-badge text')].map((t) => t.textContent));
      check(t2.length === 1 && t2[0] === '−', 'the badge reads «−»: ' + JSON.stringify(t2));
      await shot('ego-7-fan-moons-open');
      // the planet beside it opened too: its fan lands on the first, which gives way
      await tap('Луч 1', '.moons-badge'); await sleep(2000);
      const g2 = await page.evaluate(STATE), ov2 = await overlaps();
      check(kids(g2, 'a1') === 30 && kids(g2, 'a0') === 30 && moved(f1, g2, 'Ступица') <= 3, `a1's moons open beside a0's (${kids(g2, 'a1')}), the centre where it was`);
      check(ov2.length === 0, `no two topics overlap after they gave way (${ov2.length}${ov2.length ? ': ' + ov2[0] : ''})`);
      await shot('ego-7b-two-fans');
      // map-check's ring check on the star system: no node's invisible tap target (circle.node-hit) is taken by another node
      const taken = await page.evaluate(() => [...document.querySelectorAll('svg.graph g.node')].flatMap((g) => {
        const body = g.querySelector('circle.node-body'), hit = g.querySelector('circle.node-hit'); if (!body || !hit) return [];
        const r = body.getBoundingClientRect(), hr = hit.getBoundingClientRect().width / 2, [x, y] = [r.x + r.width / 2, r.y + r.height / 2];
        if (hr <= r.width / 2 + 2) return [];
        return Array.from({ length: 12 }, (_, i) => i * Math.PI / 6).flatMap((a) => { const e = document.elementFromPoint(x + 0.9 * hr * Math.cos(a), y + 0.9 * hr * Math.sin(a));
          const n = e && e.closest('g.node'); return n && n !== g ? [g.querySelector(':scope > title').textContent + ' ← ' + n.querySelector(':scope > title').textContent] : []; }); }));
      check(taken.length === 0, `two fans open: no node's tap target is taken by another (moons included; ${taken.length}${taken.length ? ': ' + [...new Set(taken)].slice(0, 4).join('; ') : ''})`);
      await tap('Луч 1', '.moons-badge.fold'); await sleep(900);
      await tap('Луч 0', '.moons-badge'); await sleep(900);
      const f3 = await page.evaluate(STATE);
      check(kids(f3, 'a0') === 8 && f3.centre === 'h' && moved(f1, f3, 'Луч 0') <= 3, `«−» tapped: back to the first 8 moons (${kids(f3, 'a0')})`);
      // an arc's «+M»
      const ring = (s) => s.ids.filter((id) => s.depth[id] === 1).length;
      const more = await page.$$eval('.ego-more', (ts) => ts.map((t) => t.lastChild.textContent));
      check(ring(f3) === 60 && JSON.stringify(more) === '["+90"]', `the arc shows its first 60 and «+90» (${ring(f3)}, ${more})`);
      await page.click('.ego-more'); await sleep(900);
      const f4 = await page.evaluate(STATE);
      check(ring(f4) === 150 && f4.centre === 'h' && moved(f1, f4, 'Ступица') <= 3, `«+90» tapped: all 150 planets on the arc, the centre where it was (${ring(f4)})`);
      check(JSON.stringify(await page.$$eval('.ego-more', (ts) => ts.map((t) => t.lastChild.textContent))) === '["−"]', 'and it reads «−»');
      await shot('ego-8-fan-arc-open');
      // Enter on it works too (a button)
      await page.$eval('.ego-less', (e) => e.focus()); await page.keyboard.press('Enter'); await sleep(900);
      const f5 = await page.evaluate(STATE);
      check(ring(f5) === 60 && f5.centre === 'h', `«−» (Enter): back to 60 (${ring(f5)})`);
      // a planet dragged: its moons follow on springs and settle beside it; nothing else moves
      {
        const d0 = await page.evaluate(STATE);
        const p0 = d0.at['Луч 0'], moonsOf = d0.ids.filter((id) => d0.parent[id] === 'a0').map((id) => d0.titles[id]);
        await page.mouse.move(p0.sx, p0.sy); await page.mouse.down();
        for (let i = 1; i <= 10; i++) { await page.mouse.move(p0.sx + 7 * i, p0.sy + 5 * i); await sleep(30); }
        await page.mouse.up(); await sleep(2500);
        const d1 = await page.evaluate(STATE);
        const dx = d1.at['Луч 0'].sx - p0.sx, dy = d1.at['Луч 0'].sy - p0.sy;
        const lag = moonsOf.map((t) => Math.hypot(d1.at[t].sx - d0.at[t].sx - dx, d1.at[t].sy - d0.at[t].sy - dy));
        const rest = Object.keys(d0.at).filter((t) => t !== 'Луч 0' && !moonsOf.includes(t) && d1.at[t]).map((t) => moved(d0, d1, t));
        check(Math.hypot(dx - 70, dy - 50) <= 3, `a dragged planet stays where it was dropped (${dx.toFixed(0)}, ${dy.toFixed(0)} px)`);
        check(moonsOf.length === 8 && Math.max(...lag) <= 3, `its ${moonsOf.length} moons followed by the same offset (off by at most ${Math.max(...lag).toFixed(1)} px)`);
        check(Math.max(...rest) <= 2 && d1.centre === 'h', `nothing else moved (at most ${Math.max(...rest).toFixed(1)} px)`);
      }
      // what is opened is forgotten when the centre changes
      await tap('Луч 0', '.moons-badge'); await sleep(300);
      await page.evaluate(() => { location.hash = '#/c/a0'; }); await sleep(900);
      await page.evaluate(() => { location.hash = '#/c/h'; }); await sleep(900);
      check(kids(await page.evaluate(STATE), 'a0') === 8, 'centred elsewhere and back: the moons are folded again');
    }

    // a graph held as a window: a hub's «+N» of links the server did not send
    // fetches them (POST /api/graph/expand) beside the window and opens them
    await open(W, 'Окно');
    {
      const w1 = await page.evaluate(STATE);
      const win = await page.evaluate(() => cljs.core.clj__GT_js(loretile.store.window_of()));
      check(win.whole === false && w1.centre === 'c' && win.hidden && win.hidden.p0 === 150, `a window round c; p0's links capped: ${win.hidden && win.hidden.p0} hidden`);
      await tap('Планета 0', '.moons-badge'); await sleep(900);   // first the moons held here
      const hb = await page.evaluate(() => [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === 'Планета 0').querySelector('.hidden-badge text').textContent);
      check(hb === '+150', `the held moons opened, the badge offers the server's: ${hb}`);
      await page.evaluate(() => { window.__w = 0; const f = window.fetch; window.fetch = (u, o) => { if (String(u).includes('api/graph/window')) window.__w++; return f(u, o); }; });
      await tap('Планета 0', '.hidden-badge');
      await page.waitForFunction(() => cljs.core.get_in(loretile.store.window_of(), cljs.core.vector(cljs.core.keyword('hidden'), 'p0')) == null, { timeout: 10000 }).catch(() => {});
      await sleep(900);
      const w2 = await page.evaluate(STATE);
      const win2 = await page.evaluate(() => cljs.core.clj__GT_js(loretile.store.window_of()));
      check(kids(w2, 'p0') === 200, `tapped: all 200 of p0's moons on the map (${kids(w2, 'p0')})`);
      check(win2.centre === 'c' && win2.ids.length === win.ids.length && await page.evaluate(() => window.__w) === 0 && !(win2.hidden || {}).p0,
        'the window stayed (not asked for again), p0 has nothing hidden left');
      check(w2.centre === 'c' && moved(w1, w2, 'Центр') <= 3 && moved(w1, w2, 'Планета 0') <= 3, 'the centre and the planet stayed');
      const ov = await overlaps();
      check(ov.length === 0, `no two topics overlap once the 200 settled (${ov.length}${ov.length ? ': ' + ov[0] : ''})`);
      await shot('ego-9-window-expanded');
    }

    // a long ordering chain in LAYERS mode: not one row
    await open(C, 'Цепочка');
    await page.evaluate(() => loretile.ui.fit_all_BANG_(90)); await sleep(500);
    await shot('ego-5-chain-layers');
    const cs = await page.evaluate(STATE);
    const ys = Object.values(cs.at).map((p) => p.y), xs = Object.values(cs.at).map((p) => p.x);
    const spread = (v) => Math.max(...v) - Math.min(...v);
    check(spread(ys) > 600, `a chain in layers mode is not one row (spread ${Math.round(spread(xs))} × ${Math.round(spread(ys))})`);
    const ends = await page.evaluate(() => {
      const r = document.querySelector('svg.graph').getBoundingClientRect();
      const arcs = [...document.querySelectorAll('svg.graph path.edge:not(.edge-loop)')];
      return arcs.filter((l) => {
        const m = l.getScreenCTM(); const pt = (x, y) => new DOMPoint(+x, +y).matrixTransform(m);
        const [x1, y1, , , x2, y2] = (l.getAttribute('d').match(/-?\d*\.?\d+(?:e[-+]?\d+)?/g) || []).map(Number);
        return [pt(x1, y1), pt(x2, y2)]
          .some((p) => p.x < r.x - 1 || p.x > r.right + 1 || p.y < r.y - 1 || p.y > r.bottom + 1);
      }).length + '/' + arcs.length;
    });
    check(/^0\//.test(ends), `framed, every shown edge has both ends in view (out: ${ends})`);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `EGO CHECK FAILED: ${failures}` : 'EGO CHECK OK');
  process.exit(failures ? 1 : 0);
})();
