// The map at scale (2026-11-20): past 150 nodes a physics tick writes the
// svg directly (ui/draw-live!) instead of re-rendering through React. What
// must hold at 400 nodes: every node is drawn; a dragged node moves and its
// links follow it (the direct writes keep nodes and edges together); after
// the layout settles React's render agrees with them; a tap on a node in
// view still selects. And a small graph that looks still renders nothing:
// on the Platform demo, once no node moves, the map renders at most a
// handful of times in 5 s untouched (2026-12-07: a tick published every
// sub-pixel creep of the cooling layout, ~7 renders a second for 40 s; each
// 10 s pull re-rendered with an equal graph).
// Prints the frame rate (not asserted — the machine varies).
// Usage: node test/scale-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const N = 400;
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  // a binary tree: node i linked to node i/2
  const ops = [];
  for (let i = 0; i < N; i++) ops.push(`[:node-set "n${i}" {:title "Узел ${i}"}]`);
  for (let i = 1; i < N; i++) ops.push(`[:edge-set "n${i}" :see-also "n${Math.floor(i / 2)}" {}]`);
  await app.seed('demo', `[{:ev/id "e1" :ev/ns "demo" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [${ops.join(' ')}]}]`);
  await page.evaluateOnNewDocument(() => {
    if (sessionStorage.getItem('seeded')) return; sessionStorage.setItem('seeded', '1');
    localStorage.clear(); localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:demo" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', '"urn:loretile:graph:demo"'); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.waitForFunction((n) => document.querySelectorAll('.node').length >= n, { timeout: 60000 }, N).catch(() => {});
  check(await page.evaluate(() => document.querySelectorAll('.node').length) === N, `all ${N} nodes are drawn`);

  // where a node is drawn (its transform) and how far its links' ends are from it
  let who = 'Узел 0';
  const probe = () => page.evaluate((who) => {
    const g = [...document.querySelectorAll('.node')].find((e) => (e.querySelector('.node-label')?.textContent || e.textContent).endsWith(who));
    const m = g.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/);
    const x = +m[1], y = +m[2];
    // the line nearest to the node at one of its ends: within the rim when the links follow it
    // a link is an arc «M x1,y1 Q cx,cy x2,y2» (ui/edge-geom)
    const gap = Math.min(...[...document.querySelectorAll('path.edge:not(.edge-loop)')].map((l) => {
      const [x1, y1, , , x2, y2] = (l.getAttribute('d').match(/-?\d*\.?\d+(?:e[-+]?\d+)?/g) || []).map(Number);
      return Math.min(Math.hypot(x1 - x, y1 - y), Math.hypot(x2 - x, y2 - y)); }));
    const r = g.getBoundingClientRect();
    return { x, y, gap, sx: r.x + r.width / 2, sy: r.y + r.height / 2 };
  }, who);
  // grabbed once the layout has settled: at 1.5 s 400 nodes were still
  // spreading and node 0 was sometimes off screen or moved under the pointer
  // (a flaky FAIL, 2026-11-24). Settled = node 0 still over two polls 0.5 s
  // apart (at most 20 s). The drag reheats the sim, so its ticks still write
  // the svg directly — what this checks.
  let a = await probe();
  for (let i = 0, still = 0; i < 40 && still < 2; i++) {
    await sleep(500);
    const b = await probe();
    still = Math.hypot(b.x - a.x, b.y - a.y) < 0.5 ? still + 1 : 0;
    a = b;
  }
  // … and the view still too: a first open frames the map once the layout has ENDED (ui/build-sim!
  // «end.fit»), which can come after node 0 looks still — the press then hit the ground (2026-12-24)
  const vbox = () => page.evaluate(() => document.querySelector('svg.graph').getAttribute('viewBox'));
  for (let i = 0, still = 0, v = await vbox(); i < 40 && still < 2; i++) { await sleep(500); const w = await vbox(); still = v === w ? still + 1 : 0; v = w; }
  // node 0 if it is in view, else a node that is: a first open frames
  // readable, so much of a 400-node map lies outside the view
  who = await page.evaluate((who) => {
    const inView = (n) => { const r = (n.querySelector('.node-body') || n).getBoundingClientRect(); return document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)?.closest('.node') === n; };
    const all = [...document.querySelectorAll('.node')], label = (n) => n.querySelector('.node-label')?.textContent || n.textContent;
    const n = all.find((n) => label(n).endsWith(who) && inView(n)) || all.find(inView);
    return label(n).match(/Узел \d+$/)[0];
  }, who);
  a = await probe();
  await page.mouse.move(a.sx, a.sy); await page.mouse.down();
  for (let i = 1; i <= 10; i++) { await page.mouse.move(a.sx + i * 15, a.sy + i * 8); await sleep(40); }
  const mid = await probe();
  check(Math.hypot(mid.x - a.x, mid.y - a.y) > 40, `the dragged node moves (${Math.round(Math.hypot(mid.x - a.x, mid.y - a.y))} units)`);
  check(mid.gap < 45, `and its links follow it while dragged (nearest end ${Math.round(mid.gap)} from its centre)`);
  await page.mouse.up();

  const fps = await page.evaluate(() => new Promise((ok) => { let n = 0; const s = performance.now(); const f = () => { n++; if (performance.now() - s < 2000) requestAnimationFrame(f); else ok(Math.round(n / 2)); }; requestAnimationFrame(f); }));
  console.log(`(frame rate while settling: ${fps} fps)`);
  await sleep(12000);   // settled: React's own render takes over again
  const end = await probe();
  check(end.gap < 45, `after the layout settles nodes and links still agree (${Math.round(end.gap)})`);

  const t0 = Date.now();
  // a node in view: a first open frames READABLE (titles ≥ 11 px), so most of
  // 400 nodes lie outside the view — the 20th in the DOM was at y −741 and the
  // tap hit nothing (an 8 s «slow tap», 2026-12-04)
  const c = await page.evaluate(() => {
    for (const n of [...document.querySelectorAll('.node')].slice(20)) {
      const r = (n.querySelector('.node-body') || n).getBoundingClientRect(); const x = r.x + r.width / 2, y = r.y + r.height / 2;
      if (document.elementFromPoint(x, y)?.closest('.node') === n) return [x, y];
    }
  });
  await page.mouse.click(c[0], c[1]);
  await page.waitForSelector('.node.selected', { timeout: 8000 }).catch(() => {});
  check(await page.$('.node.selected') !== null, `a tap selects (${Date.now() - t0} ms)`);

  // the Platform demo (its read-only original): once its layout looks still, nothing re-renders the map
  await G.openDemo(page, BASE, /Платформа —/);
  await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 20, { timeout: 20000 }).catch(() => {});
  const spots = () => page.evaluate(() => [...document.querySelectorAll('svg.graph .node')].map((g) => (g.getAttribute('transform') || '').match(/[-\d.e]+/g).map(Number)));
  let s0 = await spots();
  for (let i = 0, still = 0; i < 60 && still < 2; i++) {
    await sleep(500);
    const s1 = await spots();
    still = s1.length === s0.length && s1.every((p, j) => Math.hypot(p[0] - s0[j][0], p[1] - s0[j][1]) < 3) ? still + 1 : 0;
    s0 = s1;
  }
  await sleep(2000);
  await page.evaluate(() => { window.__renders = 0; const f = loretile.ui.mount_map_BANG_; loretile.ui.mount_map_BANG_ = function () { window.__renders++; return f.apply(this, arguments); }; });
  await sleep(5000);
  const renders = await page.evaluate(() => window.__renders);
  check(renders <= 3, `the Platform demo, looking still, renders the map at most 3 times in 5 s untouched (${renders})`);

  await browser.close();
  await app.stop();
  console.log(failures ? 'SCALE CHECK FAILED' : 'SCALE CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
