// Which kind of graph is open, at a glance (2026-12-22, wiki/UX.md § Kinds): an
// ONTOLOGY's map is a schema — its types rounded boxes with their fields under the
// title, an interface's box dashed, a value type a small pill, a relation's arrow
// ending at the box's edge — and its accent indigo; a DATA graph keeps its discs,
// its accent teal. The accent on the band over the map, the top bar's name and
// tag; the kind's glyph beside the name and as the tab's icon (the Graphs view:
// the default icon); the dark theme has its own tokens. A tap on a box selects
// that type, and the selected box's orbit chips leave every point of it its own.
// Usage: node test/kinds-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:kinds:credit', DATA = 'urn:test:kinds:cases';
const SEEN = ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'];
const enc = encodeURIComponent;

(async () => {
  const app = await startApp({});
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Кредиты', ontology: 'ontology' },
    nodes: [
      { id: 'Party', type: 'interface', title: 'Party', properties: { fields: { name: { value: 'text' } } } },
      { id: 'Borrower', title: 'Borrower', properties: { implements: ['Party'], fields: { rating: { value: 'text' }, segment: { value: 'text' } } } },
      { id: 'Loan', title: 'Loan', properties: { fields: { amount: { value: 'number' }, term: { value: 'integer' }, rate: { value: 'number' }, currency: { value: 'text' }, purpose: { value: 'text' } } } },
      { id: 'money', type: 'value-type', title: 'Money', properties: { base: 'number', min: 0 } }],
    edges: [{ from: 'Borrower', relation: 'takes', to: 'Loan', label: 'берёт' }] })).stored, 'an ontology: two types, an interface, a value type, a relation');
  const dr = await patch({ graph: DATA, id: 'd1', create: { title: 'Дела', ontology: ONT },
    nodes: [{ id: 'b1', type: 'Borrower', title: 'Acme' }, { id: 'l1', type: 'Loan', title: 'L-1' }],
    edges: [{ from: 'b1', relation: 'takes', to: 'l1' }] });
  check(dr.stored, 'a data graph on it ' + (dr.stored ? '' : JSON.stringify(dr).slice(0, 300)));

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 860 });
  await page.evaluateOnNewDocument((SEEN, ONT, DATA) => {
    if (!sessionStorage.getItem('__set')) {
      sessionStorage.setItem('__set', '1');
      localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1'));
      localStorage.setItem('loretile-graphs', `[{:id "${ONT}" :title "Кредиты" :ontology "ontology" :server? true} {:id "${DATA}" :title "Дела" :ontology "${ONT}" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${ONT}"`);
    }
  }, SEEN, ONT, DATA);
  const open = async (g, n) => {
    await page.goto(app.base + '#/g/' + enc(g) + '/', { waitUntil: 'networkidle0' });
    await app.loaded(page);
    await page.waitForFunction((g, n) => cljs.core.deref(loretile.store.current) === g && document.querySelectorAll('svg.graph .node').length >= n,
      { timeout: 20000 }, g, n).catch(() => {});
    // settled: no node moves any more
    const at = () => page.evaluate(() => [...document.querySelectorAll('svg.graph .node')].map((n) => n.getAttribute('transform')).join());
    let a = await at();
    for (let i = 0, still = 0; i < 40 && still < 2; i++) { await sleep(300); const b = await at(); still = a === b ? still + 1 : 0; a = b; }
  };
  const chrome = () => page.evaluate(() => ({
    band: getComputedStyle(document.querySelector('.map-wrap')).borderTopColor,
    bandW: getComputedStyle(document.querySelector('.map-wrap')).borderTopWidth,
    ico: (document.querySelector('.graph-name svg.kind-ico') || {}).outerHTML || '',
    icoLabel: document.querySelector('.graph-name svg.kind-ico')?.getAttribute('aria-label'),
    icoColor: document.querySelector('.graph-name svg.kind-ico') && getComputedStyle(document.querySelector('.graph-name svg.kind-ico')).color,
    title: getComputedStyle(document.querySelector('.graph-name .graph-title')).color,
    favicon: document.querySelector('link[rel~=icon]').getAttribute('href'),
  }));
  try {
    // ---- the ontology: a schema ----
    await open(ONT, 4);
    const o = await page.evaluate(() => {
      const nodes = [...document.querySelectorAll('svg.graph g.node')];
      const of = (t) => nodes.find((g) => g.querySelector(':scope > title').textContent === t);
      const body = (t) => of(t)?.querySelector('.node-body');
      return {
        rects: document.querySelectorAll('svg.graph g.node rect.node-body').length,
        circles: document.querySelectorAll('svg.graph g.node circle.node-body').length,
        ifaceDash: body('Party') && getComputedStyle(body('Party')).strokeDasharray,
        ifaceRect: body('Party')?.tagName,
        typeDash: body('Loan') && getComputedStyle(body('Loan')).strokeDasharray,
        pill: body('Money') && [+body('Money').getAttribute('rx'), +body('Money').getAttribute('height')],
        typeBox: body('Loan') && [+body('Loan').getAttribute('width'), +body('Loan').getAttribute('height')],
        subs: [...document.querySelectorAll('svg.graph .box-sub')].map((e) => e.textContent),
        titles: [...document.querySelectorAll('svg.graph .box-title')].map((e) => e.textContent),
        edgeText: (() => { const e = document.querySelector('svg.graph .edge-text'); return e ? getComputedStyle(e).fontStyle : null; })(),
      };
    });
    check(o.rects === 4 && o.circles === 0, `the ontology's map draws boxes, no discs (${o.rects} rects, ${o.circles} circles)`);
    check(o.ifaceRect === 'rect' && o.ifaceDash && o.ifaceDash !== 'none' && o.typeDash === 'none', `an interface's box is dashed, a type's is not (${o.ifaceDash} / ${o.typeDash})`);
    check(o.pill && Math.abs(o.pill[0] - o.pill[1] / 2) < 0.5 && o.typeBox && o.pill[1] < o.typeBox[1], `a value type is a small pill (rx ${o.pill && o.pill[0]}, height ${o.pill && o.pill[1]} under a type's ${o.typeBox && o.typeBox[1]})`);
    check(o.subs.includes('rating · segment') && o.subs.includes('5 полей') && o.subs.includes('name'), `a type's second line names its fields, or counts them (${o.subs.join(' | ')})`);
    check(['Borrower', 'Loan', 'Party', 'Money'].every((t) => o.titles.includes(t)), `each box holds its title (${o.titles.join(', ')})`);
    check(o.edgeText === 'italic', `a relation's name is italic (${o.edgeText})`);

    // an arrow ends at the box's edge: the line's `to` end 2 units out of Loan's box, its `from` 6 out of Borrower's
    const ends = await page.evaluate(() => {
      const g = (t) => [...document.querySelectorAll('svg.graph g.node')].find((n) => n.querySelector(':scope > title').textContent === t);
      const box = (t) => { const n = g(t); const m = n.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/); const r = n.querySelector('.node-body');
        return { cx: +m[1], cy: +m[2], hw: +r.getAttribute('width') / 2, hh: +r.getAttribute('height') / 2 }; };
      const out = (b, x, y) => Math.hypot(Math.max(Math.abs(x - b.cx) - b.hw, 0), Math.max(Math.abs(y - b.cy) - b.hh, 0));
      const l = document.querySelector('svg.graph path.edge[class*="takes"]');
      if (!l) return null;
      // an arc «M x1,y1 Q cx,cy x2,y2» (ui/edge-geom), each end trimmed along the way to its control point
      const [x1, y1, cx, cy, x2, y2] = (l.getAttribute('d').match(/-?\d*\.?\d+(?:e[-+]?\d+)?/g) || []).map(Number);
      // measured ALONG the arc's end (a slanted end is nearer the box than its gap): out of the
      // box at the end, on or in it a gap's length further in
      const u = (x, y) => { const d = Math.hypot(cx - x, cy - y); return [(cx - x) / d, (cy - y) / d]; };
      const [u1x, u1y] = u(x1, y1), [u2x, u2y] = u(x2, y2);
      const b1 = box('Loan'), b2 = box('Borrower');
      return { to: out(b1, x1, y1), toIn: out(b1, x1 - 2.3 * u1x, y1 - 2.3 * u1y), from: out(b2, x2, y2), fromIn: out(b2, x2 - 6.3 * u2x, y2 - 6.3 * u2y),
        marker: l.getAttribute('marker-start') || l.getAttribute('marker-end') };
    });
    check(ends && ends.to > 0.1 && ends.to <= 2.1 && ends.toIn < 0.01 && ends.from > 0.1 && ends.from <= 6.1 && ends.fromIn < 0.01 && ends.marker, `the arrow stops at the box's edge (${ends && ends.to.toFixed(2)} from Loan, ${ends && ends.from.toFixed(2)} from Borrower)`);

    const c1 = await chrome();
    check(c1.bandW === '3px' && /91, 91, 214/.test(c1.band), `the map's band is the ontology's indigo (${c1.bandW} ${c1.band})`);
    check(/k-onto/.test(c1.ico) && c1.icoLabel === 'Онтология' && /91, 91, 214/.test(c1.icoColor) && /91, 91, 214/.test(c1.title), `the top bar: the ontology's glyph, labelled, and its name in indigo (${c1.icoLabel}, ${c1.title})`);
    check(/^data:image\/svg/.test(c1.favicon) && /5b5bd6/i.test(decodeURIComponent(c1.favicon)), 'the tab\'s icon is the ontology\'s');

    // a tap on a box selects its type; the selected box's chips leave every point of it its own
    const at = await page.evaluate(() => { const g = [...document.querySelectorAll('svg.graph g.node')].find((n) => n.querySelector(':scope > title').textContent === 'Loan');
      const r = g.querySelector('.node-body').getBoundingClientRect(); return [r.x + r.width * 0.2, r.y + r.height * 0.5]; });
    await page.mouse.click(at[0], at[1]); await sleep(600);
    const sel = await page.evaluate(() => cljs.core.deref(loretile.ui.graph_sel) || (location.hash.match(/\/c\/([^/]+)/) || [])[1]);
    check(sel === 'Loan', `a tap on a box selects that type (${sel})`);
    await page.evaluate(() => cljs.core.reset_BANG_(loretile.ui.graph_sel, 'Loan')); await sleep(400);
    const covered = await page.evaluate(() => {
      const g = [...document.querySelectorAll('svg.graph g.node')].find((n) => n.querySelector(':scope > title').textContent === 'Loan');
      const r = g.querySelector('.node-body').getBoundingClientRect(); const bad = [];
      for (const fx of [0.04, 0.25, 0.5, 0.75, 0.96]) for (const fy of [0.06, 0.5, 0.94]) {
        const e = document.elementFromPoint(r.x + fx * r.width, r.y + fy * r.height);
        if (!e || e.closest('.orbit') || !g.contains(e)) bad.push(`${fx},${fy}:${e && (e.closest('.orbit, g.node')?.getAttribute('class') || e.tagName)}`);
      }
      return { bad, chips: document.querySelectorAll('svg.graph .orbit').length };
    });
    check(covered.chips >= 1 && covered.bad.length === 0, `with a box selected (${covered.chips} chips), every point of it is that box (${covered.bad.join('; ') || 'none covered'})`);

    // ---- the data graph: discs, teal ----
    await open(DATA, 2);
    const d = await page.evaluate(() => ({ rects: document.querySelectorAll('svg.graph g.node rect.node-body').length,
      circles: document.querySelectorAll('svg.graph g.node circle.node-body').length }));
    check(d.circles === 2 && d.rects === 0, `the data graph keeps its discs (${d.circles} circles, ${d.rects} rects)`);
    const c2 = await chrome();
    check(c2.bandW === '3px' && /18, 165, 148/.test(c2.band) && c2.band !== c1.band, `the band is the data's teal (${c2.band})`);
    check(/k-data/.test(c2.ico) && c2.icoLabel === 'Граф данных' && c2.ico !== c1.ico && c2.icoColor !== c1.icoColor, `the top bar's glyph is data's (${c2.icoLabel})`);
    check(/^data:image\/svg/.test(c2.favicon) && /12a594/i.test(decodeURIComponent(c2.favicon)) && c2.favicon !== c1.favicon, 'the tab\'s icon is data\'s');

    // the Recent list and the Graphs view: each graph's glyph and tag in its kind's colour
    await page.click('.graph-name'); await sleep(300);
    const recent = await page.evaluate(() => [...document.querySelectorAll('.graph-menu .graph-pick')].map((a) => [a.querySelector('svg.kind-ico')?.getAttribute('class'), a.querySelector('.kind-tag')?.getAttribute('class')]));
    check(recent.length === 1 && /k-onto/.test(recent[0][0]) && /k-onto/.test(recent[0][1]), `«Recent» lists the ontology with its glyph and tag (${JSON.stringify(recent)})`);
    await page.keyboard.press('Escape');
    await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(800);
    const rows = await page.evaluate(() => [...document.querySelectorAll('.entity-row')].map((r) => ({ t: r.querySelector('.entity-title')?.textContent,
      ico: r.querySelector('svg.kind-ico')?.getAttribute('class'), tag: r.querySelector('.kind-tag')?.getAttribute('class'),
      color: r.querySelector('.kind-tag') && getComputedStyle(r.querySelector('.kind-tag')).color })));
    const ro = rows.find((r) => r.t === 'Кредиты'), rd = rows.find((r) => r.t === 'Дела');
    check(ro && rd && /k-onto/.test(ro.ico) && /k-onto/.test(ro.tag) && /k-data/.test(rd.ico) && /k-data/.test(rd.tag) && ro.color !== rd.color,
      `the Graphs view's rows: glyph and tag by kind (${ro && ro.color} / ${rd && rd.color})`);
    check(await page.evaluate(() => document.querySelector('link[rel~=icon]').getAttribute('href')) === 'icon.svg', 'the Graphs view keeps the default tab icon');

    // the dark theme has its own kind tokens
    const tokens = async () => page.evaluate(() => { const cs = getComputedStyle(document.documentElement); return [cs.getPropertyValue('--onto').trim(), cs.getPropertyValue('--data').trim()]; });
    const light = await tokens();
    await page.evaluate(() => localStorage.setItem('loretile-theme', 'dark'));
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(400);
    const dark = await tokens();
    check(light[0] && dark[0] && light[0] !== dark[0] && light[1] !== dark[1], `the dark theme has its own kind tokens (${light} → ${dark})`);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `KINDS CHECK FAILED: ${failures}` : 'KINDS CHECK OK');
  process.exit(failures ? 1 : 0);
})();
