// A big graph's map is a star system (ui/build-hood!, wiki/Code.md § the map;
// Denis 2026-12-02 on 3 576 topics: «I click a node and it teleports», «we
// need better grouping», «I can't scroll out», «find nodes with most
// connections and build around them»). What must hold past 500 topics:
// it opens on the most connected topic and lists the hubs; a tapped topic
// stays where it was tapped and the map re-forms around it; its neighbours
// sit in one arc per relation and direction, each labelled with its count;
// zoomed all the way out the whole neighbourhood is in view; a topic opened
// from its address lands in the middle of the view; a hub in the list
// re-centres the map. And a long ordering chain in LAYERS mode is no longer
// one row of nodes with edges running off into the void.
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
const G = 'urn:loretile:graph:demo', C = 'urn:test:chain';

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
    // collapsed until opened (it covered the map's left side), then remembered open
    check(await page.$eval('details.hubs', (d) => !d.open), 'the hubs list starts collapsed');
    await page.click('details.hubs summary'); await sleep(200);
    check(await page.evaluate(() => localStorage.getItem('loretile-hubs-open')) === '1', 'opened, it is remembered open on this device');
    const hubs = await page.$$eval('.hubs li', (ls) => ls.map((l) => [l.querySelector('.hub-t').textContent, +l.querySelector('.hub-n').textContent]));
    check(hubs.length === 20 && hubs.every(([, n], i) => n === deg[order[i]]) && hubs[0][0] === s.titles[order[0]],
      'the hubs list shows the 20 most connected, most first: ' + JSON.stringify(hubs.slice(0, 3)));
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

    // (a) a topic tapped on the map stays where it was tapped; the view does not jump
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
    check(after && Math.hypot(after.sx - before.sx, after.sy - before.sy) < 3,
      `and it stays where it stood (moved ${after && Math.hypot(after.sx - before.sx, after.sy - before.sy).toFixed(1)} px)`);
    check(s2.vb.cx === s.vb.cx && s2.vb.cy === s.vb.cy && s2.vb.w === s.vb.w, 'the view did not jump');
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

    // a hub in the list re-centres the map
    const [h2] = await page.$$('.hubs li button');
    await h2.click();
    await page.waitForFunction((id) => cljs.core.get(loretile.ui.hood(loretile.store.kg()), cljs.core.keyword('centre')) === id, { timeout: 10000 }, order[0]).catch(() => {});
    check((await page.evaluate(STATE)).centre === order[0], 'a tap on the first hub builds the map around it');
    await page.evaluate(() => loretile.ui.fit_all_BANG_(90)); await sleep(900);
    await shot('ego-4-star-system');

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
      return [...document.querySelectorAll('svg.graph line.edge')].filter((l) => {
        const m = l.getScreenCTM(); const pt = (x, y) => new DOMPoint(+x, +y).matrixTransform(m);
        return [pt(l.getAttribute('x1'), l.getAttribute('y1')), pt(l.getAttribute('x2'), l.getAttribute('y2'))]
          .some((p) => p.x < r.x - 1 || p.x > r.right + 1 || p.y < r.y - 1 || p.y > r.bottom + 1);
      }).length + '/' + document.querySelectorAll('svg.graph line.edge').length;
    });
    check(/^0\//.test(ends), `framed, every shown edge has both ends in view (out: ${ends})`);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `EGO CHECK FAILED: ${failures}` : 'EGO CHECK OK');
  process.exit(failures ? 1 : 0);
})();
