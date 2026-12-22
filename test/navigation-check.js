// Moving about the map (2026-12-04 navigation review, wiki/Code.md § the map):
// a right-click on a node opens its menu at once — nothing selected, a big
// graph's star system not re-centred; a finger held still (long-press) opens it
// too, a tap still selects; the keyboard on a focused node — Enter selects (a
// second Enter opens it), Space opens it, Shift+F10 the menu, an arrow the
// nearest node that way, Escape closes the topic, «0» frames everything; a
// one-topic view is framed readable (titles ≥ 11 px); an ontology graph's
// legend draws its marks as the map does. On a big graph (800 topics):
// «Центр здесь» ends with the new centre in the middle and its inner ring in
// view; one fling of the wheel goes up one level, never two; Back walks the
// map's places (levels, centres) step by step; in a view the menu offers «Open
// its star system»; the «Most connected» list is gone above the star system;
// a phone opens it with the inner ring in view. Across graphs (2026-12-07): Back
// onto another graph's entry opens that graph at its place (scene, selection),
// round trips keep history.length and each entry's graph, A → B → A then Back
// reaches A's older place, and the Graphs view's entry carries no place.
// Usage: node test/navigation-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
const SEEN = ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'];

// a small typed graph (the README's platform) and its ontology, with an interface and a value type
const ONT = 'urn:test:ontology:platform', DATA = 'urn:test:platform';
const ontology = { graph: ONT, id: 'o1', create: { title: 'Platform model', ontology: 'ontology' },
  nodes: [...['Service', 'Store', 'Queue', 'Team'].map((id) => ({ id, title: id })),
    { id: 'Owned', type: 'interface', title: 'Owned' }, { id: 'Url', type: 'value-type', title: 'Url', properties: { base: 'text' } }],
  edges: [['Service', 'calls', 'Service', 'calls'], ['Service', 'reads', 'Store', 'reads from'], ['Service', 'writes', 'Store', 'writes to'],
    ['Service', 'publishes', 'Queue', 'publishes to'], ['Service', 'consumes', 'Queue', 'consumes'], ['Service', 'owned-by', 'Team', 'owned by']]
    .map(([from, relation, to, label]) => ({ from, relation, to, label })) };
const svc = ['gateway', 'checkout', 'payment', 'cart', 'catalog', 'order', 'shipping', 'notify', 'ledger', 'fraud'];
const data = { graph: DATA, id: 'd1', create: { title: 'Platform', ontology: ONT },
  nodes: [...svc.map((id) => ({ id, type: 'Service', title: id[0].toUpperCase() + id.slice(1) + ' service' })),
    { id: 'orders-db', type: 'Store', title: 'Orders database' }, { id: 'order-events', type: 'Queue', title: 'Order events' },
    { id: 't-pay', type: 'Team', title: 'Payments team' }],
  edges: [['gateway', 'checkout'], ['gateway', 'catalog'], ['checkout', 'cart'], ['checkout', 'payment'], ['checkout', 'order'], ['payment', 'fraud'],
    ['payment', 'ledger'], ['order', 'shipping'], ['order', 'notify']].map(([from, to]) => ({ from, relation: 'calls', to }))
    .concat([{ from: 'order', relation: 'writes', to: 'orders-db' }, { from: 'order', relation: 'reads', to: 'orders-db' },
      { from: 'order', relation: 'publishes', to: 'order-events' }, { from: 'shipping', relation: 'consumes', to: 'order-events' },
      { from: 'payment', relation: 'owned-by', to: 't-pay' }]) };

// a big graph: 4 groups × 200, dense inside, few links across (as galaxies-check)
const BIG = 'urn:loretile:graph:demo';
const GROUPS = ['Альфа', 'Бета', 'Гамма', 'Дельта'], PER = 200;
function bigGraph() {
  let seed = 11; const r = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
  const ops = ['[:graph-set {:title "Группы"}]'];
  GROUPS.forEach((g, gi) => { for (let j = 0; j < PER; j++) ops.push(`[:node-set "t${gi * PER + j}" {:title "${g} ${j}" :status :accepted}]`); });
  const edges = new Set();
  GROUPS.forEach((_, gi) => {
    for (let j = 1; j < PER; j++) {
      const to = new Set(); while (to.size < Math.min(3, j)) to.add(Math.floor(r() * j));
      for (const k of to) edges.add(`t${gi * PER + j} t${gi * PER + k}`);
      if (j % 10 === 0) { const og = (gi + 1 + Math.floor(r() * 3)) % 4; edges.add(`t${gi * PER + j} t${og * PER + Math.floor(r() * PER)}`); }
    }
  });
  for (const e of edges) { const [a, b] = e.split(' '); ops.push(`[:edge-set "${a}" :see-also "${b}" {:provenance :authored}]`); }
  return `[{:ev/id "g0" :ev/ns "${BIG}" :ev/actor "gen" :ev/ts 1 :ev/type :change :ops [${ops.join(' ')}]}]`;
}

const registry = `[{:id "${DATA}" :title "Platform" :ontology "${ONT}" :server? true} {:id "${ONT}" :title "Platform model" :ontology "ontology" :server? true} {:id "${BIG}" :title "Группы" :server? true}]`;

async function open(browser, app, gid, viewport) {
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('console', (m) => { if (/unique "key"/.test(m.text())) console.log('REACT KEY WARNING', m.text().slice(0, 120)); });
  if (viewport.isMobile) await page.emulate({ viewport, userAgent: 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Mobile Safari/537.36' });
  else await page.setViewport(viewport);
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((gid, reg, SEEN) => { localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    SEEN.forEach((k) => localStorage.setItem(k, '1'));
    localStorage.setItem('loretile-graphs', reg); localStorage.setItem('loretile-graph', `"${gid}"`); sessionStorage.setItem('loretile-graph', `"${gid}"`); }, gid, registry, SEEN);
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 3, { timeout: 60000 }).catch(() => {});
  await settle(page);
  return page;
}

async function settle(page) {
  const at = () => page.evaluate(() => [...document.querySelectorAll('svg.graph .node')].map((n) => n.getAttribute('transform')).join() + JSON.stringify(cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.vb))));
  let a = await at();
  for (let i = 0, still = 0; i < 40 && still < 2; i++) { await sleep(400); const b = await at(); still = a === b ? still + 1 : 0; a = b; }
}

const S = () => {
  const kw = cljs.core.keyword, get = cljs.core.get;
  const kg = loretile.store.kg(), h = loretile.ui.hood(kg);
  const svg = document.querySelector('svg.graph').getBoundingClientRect();
  const nodes = [...document.querySelectorAll('svg.graph .node:not(.node-ghost)')].map((g) => { const b = g.querySelector('.node-body').getBoundingClientRect();
    return { title: g.querySelector(':scope > title').textContent, x: b.x + b.width / 2, y: b.y + b.height / 2, sel: g.classList.contains('selected'), cls: g.getAttribute('class'),
      fill: getComputedStyle(g.querySelector('.node-body')).fill, stroke: getComputedStyle(g.querySelector('.node-body')).stroke, box: g.querySelector('.node-body').tagName === 'rect', dash: getComputedStyle(g.querySelector('.node-body')).strokeDasharray }; });
  const depth = h ? cljs.core.clj__GT_js(get(h, kw('depth'))) : null;
  const vb = cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.vb));
  return { centre: h ? get(h, kw('centre')) : null, depth, svg: { x: svg.x, y: svg.y, w: svg.width, h: svg.height }, nodes, vb,
    scale: svg.width / vb.w, level: cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.level)),
    sel: cljs.core.deref(loretile.ui.graph_sel), hash: location.hash.replace(/^#\/g\/[^/]+/, '#').replace(/^#$/, '#/'), menu: !!document.querySelector('.node-menu'),
    menuItems: [...document.querySelectorAll('.node-menu button')].map((b) => b.className),
    scene: !!window.loretileScene(), hubs: !!document.querySelector(".views-dd.has-hubs") };
};
const titleOf = (page, id) => page.evaluate((id) => cljs.core.get(cljs.core.get(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts')), id), cljs.core.keyword('title')), id);
const innerRing = (page) => page.evaluate(() => {
  const kw = cljs.core.keyword, get = cljs.core.get; const kg = loretile.store.kg(), h = loretile.ui.hood(kg);
  const d = cljs.core.clj__GT_js(get(h, kw('depth')));
  return Object.keys(d).filter((id) => d[id] === 1).map((id) => get(get(get(kg, kw('concepts')), id), kw('title')));
});
const inside = (p, r, m = 0) => p.x >= r.x + m && p.x <= r.x + r.w - m && p.y >= r.y + m && p.y <= r.y + r.h - m;
const nodeOf = (s, title) => s.nodes.find((n) => n.title === title);
const shot = (page, name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });

(async () => {
  const app = await startApp({});
  for (const p of [ontology, data]) {
    const r = await fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(p) });
    if (!r.ok) throw new Error('patch failed: ' + r.status + ' ' + await r.text());
  }
  const r = await (await app.append(BIG, bigGraph(), 0)).text();
  if (/:error/.test(r)) throw new Error('seeding: ' + r.slice(0, 300));
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    // ---- a small graph, a mouse and a keyboard ----
    let page = await open(browser, app, DATA, { width: 1280, height: 820 });
    let s = await page.evaluate(S);
    check(s.nodes.length === 13, `the platform graph is drawn (${s.nodes.length} nodes)`);
    check(s.nodes.every((n) => inside(n, s.svg)) && s.scale >= 11 / 12.5 - 1e-6, `first open: framed whole and readable (scale ${s.scale.toFixed(2)})`);
    let n = nodeOf(s, 'Order service');
    await page.mouse.click(n.x, n.y, { button: 'right' }); await sleep(300);
    s = await page.evaluate(S);
    check(s.menu && !nodeOf(s, 'Order service').sel && s.sel === null && s.hash !== '#/c/order', `a right-click opens the node menu at once, nothing selected (menu ${s.menu}, sel ${s.sel}, ${s.hash})`);
    await shot(page, 'nav-1-right-click');
    await page.keyboard.press('Escape'); await sleep(200);
    check(!(await page.evaluate(S)).menu, 'Escape closes the menu');

    // the keyboard
    await page.keyboard.press('Tab');   // the page has had a key: focus is :focus-visible from here on
    await page.evaluate(() => [...document.querySelectorAll('svg.graph .node')].find((g) => g.querySelector(':scope > title').textContent === 'Order service').focus());
    await page.keyboard.press('Enter'); await sleep(250);
    s = await page.evaluate(S);
    check(s.sel === 'order' && nodeOf(s, 'Order service').sel && s.hash !== '#/c/order', `Enter selects the focused node (sel ${s.sel})`);
    await page.keyboard.press('Enter'); await sleep(400);
    check((await page.evaluate(S)).hash === '#/c/order', 'a second Enter opens it');
    await page.keyboard.press('Escape'); await sleep(400);
    check(!/^#\/c\//.test((await page.evaluate(S)).hash), 'Escape closes the topic');
    await page.evaluate(() => [...document.querySelectorAll('svg.graph .node')].find((g) => g.querySelector(':scope > title').textContent === 'Payment service').focus());
    await page.keyboard.press('Space'); await sleep(400);
    check((await page.evaluate(S)).hash === '#/c/payment', 'Space opens the focused node');
    await page.keyboard.press('Escape'); await sleep(400);
    await page.evaluate(() => [...document.querySelectorAll('svg.graph .node')].find((g) => g.querySelector(':scope > title').textContent === 'Payment service').focus());
    await page.keyboard.down('Shift'); await page.keyboard.press('F10'); await page.keyboard.up('Shift'); await sleep(300);
    s = await page.evaluate(S);
    check(s.menu && /nm-only/.test(s.menuItems.join()), 'Shift+F10 opens the node menu');
    await page.keyboard.press('Escape'); await sleep(200);
    for (const [key, ok] of [['ArrowRight', (a, b) => b.x > a.x], ['ArrowLeft', (a, b) => b.x < a.x], ['ArrowDown', (a, b) => b.y > a.y], ['ArrowUp', (a, b) => b.y < a.y]]) {
      const before = await page.evaluate(() => { const g = document.activeElement; const b = g.querySelector('.node-body').getBoundingClientRect(); return { t: g.querySelector(':scope > title').textContent, x: b.x + b.width / 2, y: b.y + b.height / 2 }; });
      await page.keyboard.press(key); await sleep(450);
      const after = await page.evaluate(() => { const g = document.activeElement; if (!g || !g.classList.contains('node')) return null; const b = g.querySelector('.node-body').getBoundingClientRect(); return { t: g.querySelector(':scope > title').textContent, x: b.x + b.width / 2, y: b.y + b.height / 2 }; });
      // no node that way: focus stays
      const stayed = after && after.t === before.t;
      check(after && (stayed || ok(before, after)), `${key} moves the focus to a node that way (${before.t} → ${after && after.t})`);
    }
    // «0»: zoomed in, then everything framed
    await page.mouse.move(640, 400);
    for (let i = 0; i < 12; i++) { await page.mouse.wheel({ deltaY: -200 }); await sleep(20); }
    await sleep(300);
    s = await page.evaluate(S);
    const hidBefore = s.nodes.filter((x) => !inside(x, s.svg)).length;
    await page.mouse.click(s.svg.x + 8, s.svg.y + s.svg.h - 8);   // the map has the keyboard, no node focused
    await page.keyboard.press('0'); await sleep(400);
    s = await page.evaluate(S);
    check(hidBefore > 0 && s.nodes.every((x) => inside(x, s.svg)), `«0» frames everything (${hidBefore} off screen before, ${s.nodes.filter((x) => !inside(x, s.svg)).length} after)`);
    check(!!(await page.$('.map-tools .nav-fit[aria-label]')), 'a «Fit» button among the map tools');

    // a view of one topic: readable, not a dot
    await page.evaluate(() => window.loretileSceneStep('{:step "show" :ids ["order"]}'));
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 1, { timeout: 15000 }).catch(() => {});
    await settle(page);
    s = await page.evaluate(S);
    const label = await page.evaluate(() => { const t = document.querySelector('svg.graph .node .node-label, svg.graph .sel-label'); return t ? t.getBoundingClientRect().height : 0; });
    check(s.nodes.length === 1 && s.scale * 12.5 >= 11 - 1e-6 && s.scale <= 1.5 + 1e-6 && inside(s.nodes[0], s.svg, 50), `a one-topic view is framed readable: titles at ${(s.scale * 12.5).toFixed(1)} px (box ${label.toFixed(1)} px), in view`);
    await shot(page, 'nav-2-one-topic-view');
    await page.evaluate(() => loretile.scene.home_BANG_()); await sleep(800);
    await page.close();

    // ---- the ontology graph: the legend's marks are the map's ----
    page = await open(browser, app, ONT, { width: 1280, height: 820 });
    s = await page.evaluate(S);
    const iface = nodeOf(s, 'Owned'), vt = nodeOf(s, 'Url'), types = s.nodes.filter((x) => !/kind-/.test(x.cls));
    check(iface && /kind-interface/.test(iface.cls) && iface.dash !== 'none', `an interface is drawn with a dashed ring (${iface && iface.dash})`);
    check(vt && /kind-value-type/.test(vt.cls) && vt.fill !== (types[0] || {}).fill, `a value type is drawn as an outline (${vt && vt.fill})`);
    // an ontology's map is a schema of boxes (2026-12-22): a type's colour is its box's border
    const tc = (x) => (x.box ? x.stroke : x.fill);
    check(new Set(types.map(tc)).size === types.length, `each type its own colour on the map (${types.map(tc).join(', ')})`);
    await page.click('.nav-legend'); await sleep(300);
    const lg = await page.evaluate(() => [...document.querySelectorAll('.legend-card .swatch')].map((e) => { const c = getComputedStyle(e); return { cls: e.className, bg: c.backgroundImage + ' ' + c.backgroundColor, outline: c.outlineStyle }; }));
    const typeSw = lg.find((x) => /sw-type/.test(x.cls)), ifSw = lg.find((x) => /sw-interface/.test(x.cls)), vtSw = lg.find((x) => /sw-value-type/.test(x.cls));
    const rgb = (f) => f.replace(/\s/g, '');
    check(typeSw && types.slice(0, 2).every((x) => rgb(typeSw.bg).includes(rgb(tc(x)))), `the legend's «type» shows the map's type colours (${typeSw && typeSw.bg.slice(0, 80)})`);
    check(ifSw && ifSw.outline === 'dashed' && vtSw, 'the legend\'s interface is a dashed ring, its value type an outline');
    await shot(page, 'nav-3-ontology-legend');
    await page.close();

    // ---- a phone: a long-press is the menu, a tap selects ----
    page = await open(browser, app, DATA, { width: 390, height: 844, deviceScaleFactor: 1, isMobile: true, hasTouch: true });
    const cdp = await page.target().createCDPSession();
    const touch = async (x, y, ms) => {
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y }] });
      await sleep(ms);
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
      await sleep(300);
    };
    s = await page.evaluate(S);
    n = s.nodes.filter((x) => inside(x, s.svg, 40)).find((x) => x.title !== 'Order service') || s.nodes[0];
    const hitBefore = await page.evaluate((x, y) => { const e = document.elementFromPoint(x, y); return e && e.closest('.node') ? 'node' : e && e.tagName; }, n.x, n.y);
    await touch(n.x, n.y, 1200);
    s = await page.evaluate(S);
    if (!s.menu) console.log('long-press missed: under the finger', hitBefore, JSON.stringify(n), JSON.stringify(nodeOf(s, n.title)));
    check(s.menu && s.sel === null, `a long-press opens the node menu, nothing selected (menu ${s.menu}, sel ${s.sel})`);
    await shot(page, 'nav-4-long-press');
    await page.evaluate(() => { const m = document.querySelector('.node-menu-scrim'); if (m) m.click(); }); await sleep(200);
    await touch(n.x, n.y, 60);
    s = await page.evaluate(S);
    check(!s.menu && s.sel !== null, `a tap selects (sel ${s.sel})`);
    await page.close();

    // ---- a big graph ----
    page = await open(browser, app, BIG, { width: 1280, height: 860 });
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 30, { timeout: 60000 });
    await settle(page);
    s = await page.evaluate(S);
    const c0 = s.centre;
    // a right-click on another topic: its menu, the star system stays
    const byDist = s.nodes.filter((x) => inside(x, s.svg, 30)).sort((a, b) => Math.hypot(b.x - s.svg.w / 2, b.y - s.svg.h / 2) - Math.hypot(a.x - s.svg.w / 2, a.y - s.svg.h / 2));
    n = byDist[0];
    await page.mouse.click(n.x, n.y, { button: 'right' }); await sleep(500);
    s = await page.evaluate(S);
    check(s.menu && s.centre === c0 && s.sel === null && /nm-centre/.test(s.menuItems.join()), `a big graph: a right-click opens the menu, the star system not re-centred (centre ${s.centre})`);
    await shot(page, 'nav-5-big-right-click');
    // «Центр здесь»: the new centre framed in the middle, its inner ring in view
    await page.click('.node-menu .nm-centre');
    await page.waitForFunction((c0) => cljs.core.get(loretile.ui.hood(loretile.store.kg()), cljs.core.keyword('centre')) !== c0, { timeout: 10000 }, c0).catch(() => {});
    await settle(page);
    s = await page.evaluate(S);
    const c1 = s.centre, t1 = await titleOf(page, c1);
    const cn = nodeOf(s, t1);
    const ring = await page.evaluate((S) => {
      const kw = cljs.core.keyword, get = cljs.core.get; const kg = loretile.store.kg(), h = loretile.ui.hood(kg);
      const d = cljs.core.clj__GT_js(get(h, kw('depth')));
      return Object.keys(d).filter((id) => d[id] === 1).map((id) => get(get(get(kg, kw('concepts')), id), kw('title')));
    });
    const ringAt = ring.map((t) => nodeOf(s, t)).filter(Boolean);
    const mid60 = { x: s.svg.x + 0.2 * s.svg.w, y: s.svg.y + 0.2 * s.svg.h, w: 0.6 * s.svg.w, h: 0.6 * s.svg.h };
    check(c1 !== c0 && cn && inside(cn, mid60), `«Центр здесь»: the new centre ends in the middle 60% of the map (${cn && Math.round(cn.x)},${cn && Math.round(cn.y)})`);
    check(ringAt.length === ring.length && ringAt.every((x) => inside(x, s.svg)), `… and its inner ring in view (${ringAt.filter((x) => inside(x, s.svg)).length} of ${ring.length})`);
    check(s.hubs, 'the star system: the views drop-down holds the «Most connected» section');
    await shot(page, 'nav-6-centre-here');

    // one fling of the wheel: one level up, not two
    const mid = { x: s.svg.x + s.svg.w / 2, y: s.svg.y + s.svg.h / 2 };
    // a fling: wheel events a frame apart by their own time stamps, however long the page takes over each
    const bcdp = await page.target().createCDPSession();
    const t0 = Date.now() / 1000;
    for (let i = 0; i < 90; i++) await bcdp.send('Input.dispatchMouseEvent', { type: 'mouseWheel', x: mid.x, y: mid.y, deltaX: 0, deltaY: 300, timestamp: t0 + i * 0.016 });
    await page.waitForFunction(() => document.querySelectorAll('.gx-star').length > 0, { timeout: 15000 }).catch(() => {});
    await sleep(800);
    s = await page.evaluate(S);
    check(s.level && s.level[0] === 'galaxy', `one fling of the wheel goes up to the galaxy, not past it (${JSON.stringify(s.level)})`);
    check(!s.hubs, 'the views drop-down has no «Most connected» section at the galaxy level');
    const level = () => page.evaluate(() => JSON.stringify(cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.level))));
    const wheelTill = async (p, dy, k = 80) => { const l0 = await level(); await page.mouse.move(p.x, p.y);
      for (let i = 0; i < k; i++) { await page.mouse.wheel({ deltaY: dy }); await sleep(15); if (await level() !== l0) return i + 1; } return 0; };
    await sleep(800);
    await wheelTill(mid, 300);
    await page.waitForFunction(() => document.querySelectorAll('.gx-disc').length > 0, { timeout: 15000 }).catch(() => {});
    await sleep(900);
    s = await page.evaluate(S);
    check(s.level && s.level[0] === 'universe', `pushed on, the universe (${JSON.stringify(s.level)})`);
    // zoomed out at the universe: it stops at its bound — never a speck
    for (let i = 0; i < 60; i++) { await page.mouse.wheel({ deltaY: 300 }); await sleep(10); }
    await sleep(300);
    const discs = await page.evaluate(() => { const bs = [...document.querySelectorAll('.gx-disc circle')].map((c) => c.getBoundingClientRect()); const l = Math.min(...bs.map((b) => b.left)), r = Math.max(...bs.map((b) => b.right)); return r - l; });
    check(discs > 0.25 * s.svg.w, `the universe zoomed out stops at its bound (its discs span ${Math.round(discs)} px)`);
    await shot(page, 'nav-7-universe-out');
    // another galaxy, one of its stars: a star system
    const other = await page.evaluate(() => { const d = [...document.querySelectorAll('.gx-disc:not(.gx-nb)')].find((e) => !e.classList.contains('here')); const b = d.querySelector('circle').getBoundingClientRect(); return { id: d.dataset.id, x: b.x + b.width / 2, y: b.y + b.height / 2 }; });
    await page.mouse.click(other.x, other.y);
    await page.waitForFunction((id) => { const l = cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.level)); return l && l[0] === 'galaxy' && l[1].hub === id && document.querySelector('.gx-star'); }, { timeout: 15000 }, other.id).catch(() => {});
    await sleep(900);
    const star = await page.evaluate(() => { const st = [...document.querySelectorAll('.gx-star')].filter((e) => !e.classList.contains('here')); const e = st[Math.floor(st.length / 2)]; const b = e.querySelector('circle').getBoundingClientRect(); return { id: e.dataset.id, x: b.x + b.width / 2, y: b.y + b.height / 2 }; });
    await page.mouse.click(star.x, star.y);
    await page.waitForFunction((id) => cljs.core.get(loretile.ui.hood(loretile.store.kg()), cljs.core.keyword('centre')) === id && !cljs.core.deref(loretile.ui.level), { timeout: 15000 }, star.id).catch(() => {});
    await settle(page);
    s = await page.evaluate(S);
    check(s.level === null && s.centre === star.id, `a star of another galaxy: its star system (${s.centre})`);
    // Back, step by step: that galaxy, the universe, the first galaxy, the star system as centred, the one before
    const want = [['galaxy', other.id, null], ['universe', null, null], ['galaxy', null, null], [null, null, c1], [null, null, c0]];
    for (const [lv, hub, centre] of want) {
      await page.goBack(); await sleep(1200); await settle(page);
      s = await page.evaluate(S);
      const ok = (lv === null ? s.level === null : s.level && s.level[0] === lv && (!hub || s.level[1].hub === hub)) && (!centre || s.centre === centre);
      check(ok && s.hash !== '#/graphs', `Back: ${lv || 'star system'}${hub ? ' ' + hub : ''}${centre && !lv ? ' round ' + centre : ''} (${JSON.stringify(s.level)}, centre ${s.centre}, ${s.hash})`);
    }
    await page.goForward(); await sleep(1200); await settle(page);
    s = await page.evaluate(S);
    check(s.level === null && s.centre === c1, `Forward: the star system round ${c1} again (centre ${s.centre})`);
    // Alt+← too
    await page.mouse.click(s.svg.x + 8, s.svg.y + s.svg.h - 8);
    await page.keyboard.down('Alt'); await page.keyboard.press('ArrowLeft'); await page.keyboard.up('Alt');
    await sleep(1200); await settle(page);
    s = await page.evaluate(S);
    check(s.centre === c0, `Alt+← walks back too (centre ${s.centre})`);
    await page.goForward(); await sleep(1200); await settle(page);

    // in a view: «Open its star system»
    s = await page.evaluate(S);
    await page.evaluate((id) => window.loretileSceneStep(`{:step "expand" :id "${id}"}`), s.centre);
    await page.waitForFunction(() => window.loretileScene() && document.querySelectorAll('svg.graph .node').length > 1, { timeout: 15000 }).catch(() => {});
    await settle(page);
    s = await page.evaluate(S);
    const pick = s.nodes.filter((x) => inside(x, s.svg, 30)).sort((a, b) => Math.hypot(b.x - s.svg.w / 2, b.y - s.svg.h / 2) - Math.hypot(a.x - s.svg.w / 2, a.y - s.svg.h / 2))[0];
    await page.mouse.click(pick.x, pick.y, { button: 'right' }); await sleep(400);
    s = await page.evaluate(S);
    check(s.menu && s.menuItems.some((c) => /nm-system/.test(c)) && !s.menuItems.some((c) => /nm-centre/.test(c)), `in a view the menu offers «Open its star system» (${s.menuItems.join(' ')})`);
    await shot(page, 'nav-8-view-menu');
    const itemText = await page.$eval('.node-menu .nm-system', (e) => e.textContent);
    await page.click('.node-menu .nm-system');
    await sleep(800); await settle(page);
    s = await page.evaluate(S);
    const pickId = await page.evaluate((t) => { const kg = loretile.store.kg(); return cljs.core.first(cljs.core.first(cljs.core.filter((e) => cljs.core.get(cljs.core.val(e), cljs.core.keyword('title')) === t, cljs.core.get(kg, cljs.core.keyword('concepts'))))); }, pick.title);
    const pc = nodeOf(s, pick.title);
    const ring3 = (await innerRing(page)).map((t) => nodeOf(s, t));
    check(!s.scene && s.centre === pickId && pc && inside(pc, mid60) && ring3.every((x) => x && inside(x, s.svg)),
      `«${itemText}» leaves the view for the star system round it, framed: centre in the middle, ${ring3.filter((x) => x && inside(x, s.svg)).length} of ${ring3.length} of its inner ring in view (${s.centre}, scene ${s.scene})`);
    await shot(page, 'nav-9-open-system');
    await page.close();

    // ---- the history across graphs (2026-12-07): an entry is its graph's — Back
    // onto one opens that graph at its place; no entry is written with another's ----
    page = await open(browser, app, DATA, { width: 1280, height: 820 });
    const H = () => ({ g: cljs.core.deref(loretile.store.current), hash: location.hash, hl: history.length,
      rc: cljs.core.pr_str(loretile.scene.recipe()), sel: cljs.core.deref(loretile.ui.graph_sel), st: history.state && history.state.map });
    const until = (f, arg) => page.waitForFunction(f, { timeout: 15000 }, arg).catch(() => {});
    const onGraph = (g, rc) => until(([g, rc]) => cljs.core.deref(loretile.store.current) === g && !loretile.store.loading_QMARK_()
      && (rc == null || cljs.core.pr_str(loretile.scene.recipe()) === rc) && document.querySelectorAll('svg.graph .node').length > 1, [g, rc]);
    // on A (the platform): a scene step, then a topic of it selected
    await page.evaluate(() => window.loretileSceneStep('{:step "expand" :id "order"}'));
    await until(() => window.loretileScene() && document.querySelectorAll('svg.graph .node').length === 6);
    await settle(page);
    s = await page.evaluate(S);
    n = nodeOf(s, 'Shipping service');
    await page.mouse.click(n.x, n.y); await sleep(600);
    const a1 = await page.evaluate(H);
    check(a1.sel === 'shipping' && /MATCH \(c \{id: 'order'\}\)/.test(a1.rc), `history: on A a scene step and a selection (${a1.rc}, sel ${a1.sel})`);
    // to B (its model) by the top bar's link
    await page.evaluate((g) => { location.hash = '#/g/' + encodeURIComponent(g) + '/'; }, ONT);
    await onGraph(ONT); await settle(page);
    const b1 = await page.evaluate(H);
    check(b1.g === ONT && b1.hl === a1.hl + 1, `history: B opened, one entry more (${b1.hl})`);
    // Back: A at its place — no saved view in between
    await page.goBack(); await onGraph(DATA, a1.rc); await settle(page);
    let h = await page.evaluate(H);
    check(h.g === DATA && h.rc === a1.rc && h.sel === 'shipping' && h.hl === b1.hl,
      `Back from B: A at its place — the scene and the selection (${h.g}, ${h.rc}, sel ${h.sel}, length ${h.hl})`);
    // round trips: Back, Back, Forward, Forward — the length and each entry's graph kept
    await page.goBack(); await onGraph(DATA, 'nil'); await settle(page);
    const a0 = await page.evaluate(H);
    await page.goForward(); await onGraph(DATA, a1.rc); await settle(page);
    const a1b = await page.evaluate(H);
    await page.goForward(); await onGraph(ONT); await settle(page);
    const b1b = await page.evaluate(H);
    check(a0.g === DATA && a0.rc === 'nil' && a1b.g === DATA && a1b.rc === a1.rc && b1b.g === ONT && [a0, a1b, b1b].every((x) => x.hl === b1.hl),
      `Back ×2, Forward ×2: A as opened, A's step, B — the length kept (${[a0, a1b, b1b].map((x) => `${x.g === DATA ? 'A' : x.g === ONT ? 'B' : x.g} ${x.rc} ${x.hl}`).join(' · ')})`);
    // the address names the entry's graph (deep links, 2026-12-15): `#/g/<urn>`, the place's :g the same
    check([b1, a0, a1b, b1b].every((x) => x.hash === '#/g/' + encodeURIComponent(x.g) && x.st && x.st.includes(`:g "${x.g}"`)),
      `each entry's address and place name its graph (${[b1, a0, a1b, b1b].map((x) => x.hash).join(' · ')})`);
    // A → B → A, then Back twice: B, then A's older place (its scene put on, not walked: A's stacks are new)
    await page.evaluate((g) => { location.hash = '#/g/' + encodeURIComponent(g) + '/'; }, DATA);
    await onGraph(DATA, 'nil'); await settle(page);
    const a2 = await page.evaluate(H);
    await page.goBack(); await onGraph(ONT); await settle(page);
    const b2 = await page.evaluate(H);
    await page.goBack(); await onGraph(DATA, a1.rc); await settle(page);
    h = await page.evaluate(H);
    check(a2.hl === b1.hl + 1 && b2.g === ONT && h.g === DATA && h.rc === a1.rc && h.sel === 'shipping' && h.hl === a2.hl,
      `A → B → A, Back ×2: B, then A's older place (${b2.g === ONT ? 'B' : b2.g}, then ${h.g === DATA ? 'A' : h.g} ${h.rc} sel ${h.sel}, length ${h.hl})`);
    // the Graphs view carries no place: Back onto it leaves a draft alone
    await page.goForward(); await onGraph(ONT); await settle(page);
    await page.goForward(); await onGraph(DATA, 'nil'); await settle(page);
    // (a map render lands between the address changing and its hashchange — a
    // physics tick or a scene's answer does, in use: made to happen here)
    await page.evaluate(() => { location.hash = '#/graphs'; const vb = loretile.ui.vb, k = cljs.core.keyword('cx');
      cljs.core.reset_BANG_(vb, cljs.core.assoc(cljs.core.deref(vb), k, cljs.core.get(cljs.core.deref(vb), k) + 1)); reagent.core.flush(); });
    await until(() => document.querySelector('.graphs-page')); await sleep(800);
    const gst = await page.evaluate(() => history.state);
    await page.evaluate(() => { location.hash = '#/'; });
    await onGraph(DATA); await settle(page);
    await page.evaluate(() => window.loretileSceneStep('{:step "expand" :id "payment"}'));
    await until(() => /payment/.test(cljs.core.pr_str(loretile.scene.recipe())) && document.querySelectorAll('svg.graph .node').length > 1);
    await settle(page);
    const draft = await page.evaluate(H);
    await page.evaluate(() => history.go(-2));
    await until(() => location.hash === '#/graphs'); await sleep(1500);
    h = await page.evaluate(H);
    check(gst === null && h.hash === '#/graphs' && h.rc === draft.rc && h.g === DATA,
      `the Graphs view's entry carries no place (${JSON.stringify(gst)}); Back onto it leaves the draft alone (${h.rc})`);
    await page.close();

    // ---- a phone opens a big graph with the inner ring in view ----
    page = await open(browser, app, BIG, { width: 390, height: 844, deviceScaleFactor: 1, isMobile: true, hasTouch: true });
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 30, { timeout: 60000 });
    await settle(page);
    s = await page.evaluate(S);
    const ring2 = await page.evaluate(() => {
      const kw = cljs.core.keyword, get = cljs.core.get; const kg = loretile.store.kg(), h = loretile.ui.hood(kg);
      const d = cljs.core.clj__GT_js(get(h, kw('depth')));
      return Object.keys(d).filter((id) => d[id] === 1).map((id) => get(get(get(kg, kw('concepts')), id), kw('title')));
    });
    const r2 = ring2.map((t) => nodeOf(s, t)).filter(Boolean);
    check(r2.length === ring2.length && r2.length > 0 && r2.every((x) => inside(x, s.svg)), `a phone opens a big graph with its inner ring in view (${r2.filter((x) => inside(x, s.svg)).length} of ${ring2.length})`);
    await shot(page, 'nav-10-phone-big');
    await page.close();
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `NAVIGATION CHECK FAILED: ${failures}` : 'NAVIGATION CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
