// Relation names on the map (ui/place-edge-labels, 2026-12-04; Denis: «broken
// edge labels on graph, e.g. writes to» — drawn under the nodes at the edge's
// middle, a node standing there ate them) — ON DEMAND since the calmer map
// (2026-12-23): only the selected node's links name their relation, any other
// while its link or an end is hovered. On a platform graph like the
// README's (services, stores, queues, teams; calls / reads from / writes to /
// owned by / publishes to / consumes), once the layout settles — the whole map,
// then a scene: the names are the top layer; with nothing selected none is
// shown; every relation has its name, revealed by hovering one of its ends; a
// topic selected, its names — and only its — shown, none on a node's circle or
// title, none overlapping — two relations between one pair too.
// Usage: node test/edge-labels-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:ontology:platform', DATA = 'urn:test:platform';
const ontology = { graph: ONT, id: 'o1', create: { title: 'Platform model', ontology: 'ontology' },
  nodes: ['Service', 'Store', 'Queue', 'Team'].map((id) => ({ id, title: id })),
  edges: [['Service', 'calls', 'Service', 'calls'], ['Service', 'reads', 'Store', 'reads from'], ['Service', 'writes', 'Store', 'writes to'],
    ['Service', 'publishes', 'Queue', 'publishes to'], ['Service', 'consumes', 'Queue', 'consumes'], ['Service', 'owned-by', 'Team', 'owned by']]
    .map(([from, relation, to, label]) => ({ from, relation, to, label })) };
const N = (type, ids) => ids.map(([id, title]) => ({ id, type, title }));
const svc = [['gateway', 'Edge gateway'], ['checkout', 'Checkout API'], ['payment', 'Payment service'], ['cart', 'Cart service'], ['catalog', 'Catalog API'],
  ['search', 'Search service'], ['pricing', 'Pricing engine'], ['inventory', 'Inventory service'], ['shipping', 'Shipping service'],
  ['identity', 'Identity service'], ['notify', 'Notification service'], ['fraud', 'Fraud scoring'], ['ledger', 'Ledger service'],
  ['invoice', 'Invoice renderer'], ['recs', 'Recommendations'], ['order', 'Order service'], ['reviews', 'Reviews service'],
  ['media', 'Media service'], ['returns', 'Returns service'], ['loyalty', 'Loyalty points']];
const stores = [['orders-db', 'Orders database'], ['payments-db', 'Payments database'], ['session-cache', 'Session cache'], ['catalog-db', 'Catalog database'],
  ['search-index', 'Search index'], ['invoice-archive', 'Invoice archive'], ['media-bucket', 'Media bucket'], ['returns-db', 'Returns database']];
const queues = [['order-events', 'Order events'], ['payment-events', 'Payment events'], ['catalog-changes', 'Catalog changes'], ['return-events', 'Return events']];
const teams = [['t-pay', 'Payments team'], ['t-shop', 'Storefront team'], ['t-ful', 'Fulfilment team'], ['t-plat', 'Platform team']];
const E = (from, relation, to) => ({ from, relation, to });
const owner = { 't-pay': ['checkout', 'payment', 'fraud', 'ledger', 'invoice', 'loyalty'], 't-shop': ['cart', 'catalog', 'search', 'pricing', 'recs', 'reviews', 'media'],
  't-ful': ['inventory', 'shipping', 'order', 'returns'], 't-plat': ['gateway', 'identity', 'notify'] };
const edges = [
  ...Object.entries(owner).flatMap(([t, ss]) => ss.map((s) => E(s, 'owned-by', t))),
  ...[['gateway', 'checkout'], ['gateway', 'catalog'], ['gateway', 'identity'], ['gateway', 'search'], ['gateway', 'cart'], ['checkout', 'cart'],
    ['checkout', 'payment'], ['checkout', 'pricing'], ['checkout', 'order'], ['payment', 'fraud'], ['payment', 'ledger'], ['ledger', 'invoice'],
    ['cart', 'pricing'], ['catalog', 'pricing'], ['catalog', 'inventory'], ['catalog', 'recs'], ['order', 'shipping'], ['order', 'inventory'],
    ['shipping', 'notify'], ['order', 'notify'], ['payment', 'notify'], ['fraud', 'identity'], ['payment', 'order'], ['catalog', 'reviews'],
    ['catalog', 'media'], ['returns', 'order'], ['returns', 'payment'], ['loyalty', 'order']].map(([a, b]) => E(a, 'calls', b)),
  E('order', 'writes', 'orders-db'), E('order', 'reads', 'orders-db'), E('payment', 'writes', 'payments-db'), E('ledger', 'writes', 'payments-db'),
  E('identity', 'writes', 'session-cache'), E('gateway', 'reads', 'session-cache'), E('catalog', 'reads', 'catalog-db'), E('search', 'reads', 'search-index'),
  E('invoice', 'writes', 'invoice-archive'), E('media', 'writes', 'media-bucket'), E('returns', 'writes', 'returns-db'),
  E('order', 'publishes', 'order-events'), E('notify', 'consumes', 'order-events'), E('shipping', 'consumes', 'order-events'),
  E('payment', 'publishes', 'payment-events'), E('ledger', 'consumes', 'payment-events'), E('order', 'consumes', 'payment-events'),
  E('catalog', 'publishes', 'catalog-changes'), E('search', 'consumes', 'catalog-changes'), E('returns', 'publishes', 'return-events'),
  E('loyalty', 'consumes', 'return-events'),
];
const data = { graph: DATA, id: 'd1', create: { title: 'Platform', ontology: ONT },
  nodes: [...N('Team', teams), ...N('Service', svc), ...N('Store', stores), ...N('Queue', queues)], edges };

// what is on the map now: label boxes (shown or not), node circles and titles, layer order
const survey = (page) => page.evaluate(() => {
  const svg = document.querySelector('svg.graph');
  const box = (el) => { const r = el.getBoundingClientRect(); return { l: r.left, t: r.top, r: r.right, b: r.bottom }; };
  const shown = (el) => getComputedStyle(el).display !== 'none' && el.getBoundingClientRect().width > 0;
  const labels = [...svg.querySelectorAll('.edge-text')].map((el, i) => ({ i, text: el.textContent, shown: shown(el), why: el.getAttribute('class') + (el.hasAttribute('data-hover') ? ' hovered' : ''), ...box(el) }));
  const circles = [...svg.querySelectorAll('.node:not(.node-ghost) .node-body')].map((c) => { const r = c.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2, rad: r.width / 2 }; });
  const titles = [...svg.querySelectorAll('.node:not(.node-ghost) .node-label, .sel-label')].filter((t) => t.textContent && shown(t)).map((t) => ({ text: t.textContent, ...box(t) }));
  const nodes = [...svg.querySelectorAll('.node:not(.node-ghost)')];
  const layer = svg.querySelector('.edge-labels');
  const above = !!layer && nodes.every((n) => n.compareDocumentPosition(layer) & Node.DOCUMENT_POSITION_FOLLOWING);
  return { labels, circles, titles, above, edges: svg.querySelectorAll('.edge:not(.edge-ghost)').length };
});
const shrink = (b, d = 1) => ({ l: b.l + d, t: b.t + d, r: b.r - d, b: b.b - d });
const meets = (a, b) => a.l < b.r && b.l < a.r && a.t < b.b && b.t < a.b;
const onCircle = (b, c) => { const dx = c.x - Math.max(b.l, Math.min(c.x, b.r)), dy = c.y - Math.max(b.t, Math.min(c.y, b.b)); return dx * dx + dy * dy < c.rad * c.rad; };

async function settle(page) {
  const at = () => page.evaluate(() => [document.querySelector('svg.graph').getAttribute('viewBox'), ...[...document.querySelectorAll('svg.graph .node')].map((n) => n.getAttribute('transform'))].join());
  let a = await at();
  for (let i = 0, still = 0; i < 40 && still < 2; i++) { await sleep(500); const b = await at(); still = a === b ? still + 1 : 0; a = b; }
  await sleep(300);
}

// a tap on the map's bare ground, wherever the view stands: nothing is selected then. (5, 300) was
// ground only while the framing had left it free: a node panned there by the popup before was selected
async function deselect(page) {
  await settle(page);
  const at = await page.evaluate(() => {
    const svg = document.querySelector('svg.graph'), r = svg.getBoundingClientRect();
    for (let y = r.top + 40; y < r.bottom; y += 20) for (let x = r.left + 5; x < r.right; x += 20) {
      if ([[0, 0], [12, 0], [-4, 0], [0, 12], [0, -12]].every(([a, b]) => document.elementFromPoint(x + a, y + b) === svg)) return [x, y];
    }
    return null;
  });
  if (!at) throw new Error('no bare ground on the map');
  await page.mouse.click(at[0], at[1]);
  await page.waitForFunction(() => !document.querySelector('svg.graph .node.selected'), { timeout: 10000 });
}

async function judge(page, where) {
  // the pointer off the map's nodes (a fit may have moved one under it)
  await page.mouse.move(640, 815); await page.mouse.move(5, 300); await sleep(200);
  const s = await survey(page);
  const shown = s.labels.filter((l) => l.shown);
  check(s.above, `${where}: the relation names are the top layer, above every node`);
  check(s.labels.length === s.edges && s.edges > 0, `${where}: every relation has its name (${s.labels.length} names, ${s.edges} relations)`);
  check(shown.length === 0, `${where}: nothing selected, no name is shown (${shown.length} shown${shown.length ? ': ' + shown.map((l) => `${l.text} ${l.why}`).join(', ') + '; at the pointer: ' + await page.evaluate(() => { const e = document.elementFromPoint(5, 300); return e && e.outerHTML.slice(0, 200); }) : ''})`);
  // the hidden ones show while one of their ends is hovered
  const seen = new Set(s.labels.filter((l) => l.shown).map((l) => l.i));
  const hidden = s.labels.length - seen.size;
  const spots = await page.evaluate(() => [...document.querySelectorAll('svg.graph .node:not(.node-ghost) .node-body')].map((c) => { const r = c.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; }));
  for (const [x, y] of spots) {
    await page.mouse.move(x, y); await sleep(30);
    (await page.evaluate(() => [...document.querySelectorAll('svg.graph .edge-text')].map((el) => getComputedStyle(el).display !== 'none'))).forEach((v, i) => v && seen.add(i));
  }
  // … or their link itself (an end may lie under another node's chip)
  if (seen.size < s.labels.length) {
    const mids = await page.evaluate(() => [...document.querySelectorAll('svg.graph path.edge:not(.edge-ghost)')].map((l) => {
      const p = l.getPointAtLength(l.getTotalLength() / 2).matrixTransform(l.getScreenCTM()); return [p.x, p.y]; }));
    for (const [x, y] of mids) {
      await page.mouse.move(x, y); await sleep(30);
      (await page.evaluate(() => [...document.querySelectorAll('svg.graph .edge-text')].map((el) => getComputedStyle(el).display !== 'none'))).forEach((v, i) => v && seen.add(i));
    }
  }
  await page.mouse.move(5, 300);
  check(seen.size === s.labels.length, `${where}: every name is revealed by hovering an end (${hidden} hidden, ${s.labels.length - seen.size} never seen${seen.size < s.labels.length ? ': ' + s.labels.filter((l) => !seen.has(l.i)).map((l) => l.text).join(', ') : ''})`);
  return s;
}

// a topic selected: its names are all shown — two relations of one pair too
// («publishes to» and «consumes» from a service to a queue read «putconsumes»,
// 2026-12-04): none of the shown names overlaps another
async function selected(page, where, title, pair) {
  const at = await page.evaluate((t) => { const g = [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === t);
    const b = g.querySelector('.node-body').getBoundingClientRect(); return [b.x + b.width / 2, b.y + b.height / 2]; }, title);
  await page.mouse.click(at[0], at[1]); await sleep(600); await settle(page);
  await page.mouse.move(5, 300); await sleep(100);
  const s = await survey(page);
  const shown = s.labels.filter((l) => l.shown).map((l) => ({ ...l, ...shrink(l) }));
  const onNode = shown.filter((l) => s.circles.some((c) => onCircle(l, c)) || s.titles.some((t) => meets(l, shrink(t))));
  check(onNode.length === 0, `${where}, «${title}» selected: no shown name sits on a node or its title (${shown.length} shown${onNode.length ? '; on one: ' + onNode.map((l) => l.text).join(', ') : ''})`);
  const pairs = [];
  shown.forEach((a, i) => shown.slice(i + 1).forEach((b) => { if (meets(a, b)) pairs.push(a.text + '/' + b.text); }));
  check(pair.every((t) => shown.some((l) => l.text === t)) && pairs.length === 0,
    `${where}, «${title}» selected: ${pair.join(' and ')} both shown, no two shown names overlap${pairs.length ? ' (' + pairs.join(', ') + ')' : ''}`);
  // its names only: as many as its links (`lit`), each on a link of it
  const lit = await page.evaluate(() => document.querySelectorAll('svg.graph .edge.lit').length);
  check(shown.length === lit && lit > 0, `${where}, «${title}» selected: only its own links name their relation (${shown.length} names, ${lit} links of it)`);

  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/edge-labels-${title}.png` });
  await deselect(page); await sleep(300);
}

(async () => {
  const app = await startApp({});
  for (const p of [ontology, data]) {
    const r = await fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(p) });
    if (!r.ok) throw new Error('patch failed: ' + r.status + ' ' + await r.text());
  }
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 820 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((DATA, ONT) => { localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    localStorage.setItem('loretile-graphs', `[{:id "${DATA}" :title "Platform" :ontology "${ONT}" :server? true}]`); localStorage.setItem('loretile-graph', `"${DATA}"`); }, DATA, ONT);
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 36, { timeout: 30000 }).catch(() => {});
  await settle(page);
  const s = await judge(page, 'the whole map');
  check(s.circles.length === 36, `the platform graph is drawn (${s.circles.length} nodes)`);
  await selected(page, 'the whole map', 'Order service', ['writes to', 'reads from']);
  // a name is still clickable where it is shown (Order service selected again): it opens its relation
  { const at = await page.evaluate(() => { const g = [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === 'Order service');
    const b = g.querySelector('.node-body').getBoundingClientRect(); return [b.x + b.width / 2, b.y + b.height / 2]; });
    await page.mouse.click(at[0], at[1]); await sleep(600); }
  const sel = await page.evaluate(() => { const t = [...document.querySelectorAll('svg.graph .edge-text')].find((el) => getComputedStyle(el).display !== 'none' && !el.classList.contains('crowded'));
    if (!t) return null; const r = t.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; });
  if (sel) { await page.mouse.click(sel[0], sel[1]); await sleep(800); }
  check(sel && /\/c\//.test(await page.evaluate(() => location.hash)), 'a shown name, tapped, opens its relation');
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(500);
  await deselect(page); await sleep(300);

  // a scene: the order service and two steps around it
  await page.evaluate(() => window.loretileSceneStep('{:step "expand" :id "order" :depth 2}'));
  await sleep(1500); await settle(page);
  // framed whole («0»): every end can be hovered
  await page.mouse.move(5, 300); await page.keyboard.press('0'); await sleep(800);
  await judge(page, 'a scene');

  // the ontology: Service → Queue by «publishes to» and «consumes», Service → Store by two more
  await page.evaluate((ONT) => { localStorage.setItem('loretile-graphs', `[{:id "${ONT}" :title "Platform model" :ontology "ontology" :server? true}]`); localStorage.setItem('loretile-graph', `"${ONT}"`); sessionStorage.setItem('loretile-graph', `"${ONT}"`); }, ONT);
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 4, { timeout: 30000 }).catch(() => {});
  await settle(page);
  await selected(page, 'the ontology', 'Service', ['publishes to', 'consumes', 'writes to', 'reads from']);

  await browser.close();
  await app.stop();
  console.log(failures ? 'EDGE LABELS CHECK FAILED' : 'EDGE LABELS CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
