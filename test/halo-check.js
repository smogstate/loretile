// The selection halo is sized for the eye, not the graph (Denis 2026-12-23: «a link to a node in a big graph — I am
// lost» — then «like the PoE2 passive tree»): a node opened by its link has a tight glowing ring hugging it; zoomed out,
// while the node shrinks to a few pixels, the ring keeps a small readable size (20 px across at least, never a big circle
// over its neighbours); it glows, and takes no tap. And the zoom is the person's: turned out — or the map dragged —
// while the first layout still runs, the view stays so once it settles (2026-12-26: the first framing undid it).
// Usage: node test/halo-check.js (it starts the server: test/lib/app.js).
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SEEN = ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'];
(async () => {
  const app = await startApp({ demos: true });
  const browser = await puppeteer.launch({ executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox'] });
  try {
    const p = await browser.newPage();
    await p.setViewport({ width: 1280, height: 800 });
    await p.evaluateOnNewDocument((SEEN) => { localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1')); }, SEEN);
    await p.goto(app.base + '#/g/' + encodeURIComponent('urn:loretile:demo:sql') + '/c/select');
    await app.loaded(p);
    // the first layout: still running, or settled (and framed: `end.fit` comes with its end)
    const running = () => p.evaluate(() => { const s = cljs.core.get(cljs.core.deref(loretile.ui.sim_state), cljs.core.keyword('sim')); return !!s && s.alpha() >= s.alphaMin(); });
    const settled = async () => { await p.waitForSelector('.graph .node.selected .halo', { timeout: 15000 }); while (await running()) await sleep(200); await sleep(300); };
    await settled();
    const m = () => p.evaluate(() => {
      const box = (s) => { const e = document.querySelector('.graph .node.selected ' + s); return e && e.getBoundingClientRect(); };
      const h = box('.halo'), n = box('.node-body');
      return h && n && { halo: h.width, node: n.width, glow: getComputedStyle(document.querySelector('.graph .node.selected .halo')).animationName, pe: getComputedStyle(document.querySelector('.graph .node.selected .halo')).pointerEvents };
    });
    const near = await m();
    check(near && near.halo > near.node && near.halo - near.node <= 16, `up close: a tight ring just around the node (${JSON.stringify(near)})`);
    for (let i = 0; i < 12; i++) { await p.mouse.move(400, 400); await p.mouse.wheel({ deltaY: 250 }); await sleep(120); }
    await sleep(1200);
    const far = await m();
    check(far && far.node < 20 && far.halo >= 14 && far.halo <= 30, `zoomed out: the node a few px, the ring small but readable — 14 to 30 px (${JSON.stringify(far)})`);
    check(far && far.glow === 'halo-glow' && far.pe === 'none', `it glows, and takes no tap (${JSON.stringify(far)})`);
    const view = () => p.evaluate(() => document.querySelector('svg.graph').getAttribute('viewBox'));
    for (const [what, move] of [
      ['zoomed out', async () => { for (let i = 0; i < 4; i++) { await p.mouse.move(400, 400); await p.mouse.wheel({ deltaY: 250 }); await sleep(50); } }],
      ['dragged', async () => { await p.mouse.move(60, 700); await p.mouse.down(); await p.mouse.move(160, 640, { steps: 4 }); await p.mouse.up(); }],
    ]) {
      await p.reload(); await app.loaded(p); await p.waitForSelector('.graph .node.selected .halo', { timeout: 15000 });
      const was = await view(); await move(); await sleep(150);
      const mine = await view(), early = await running();
      await settled();
      const now = await view();
      check(early && mine !== was && now === mine, `${what} while the first layout runs (${early}): the view is as the person left it once it settles (${was} → ${mine} → ${now})`);
    }
  } finally { await browser.close(); await app.stop(); }
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
