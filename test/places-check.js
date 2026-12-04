// Nodes stay where the author drags them (Denis 2026-12-02: «drag node over
// and it's there; the rearrange button rearranges; local storage is ok»): a
// dropped node is not pulled back by the layout, is where it was after a
// reload (this device remembers it, per graph), and Rearrange — or switching
// the layout — lays the map out again and forgets the places.
// Usage: node test/places-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({});
  const ops = [];
  for (let i = 0; i < 8; i++) ops.push(`[:node-set "n${i}" {:title "Узел ${i}"}]`);
  for (let i = 1; i < 8; i++) ops.push(`[:edge-set "n${i}" :see-also "n${Math.floor(i / 2)}" {}]`);
  // one prerequisite: the layout switch is there only where layers can change something
  ops.push('[:edge-set "n7" :requires "n6" {}]');
  await app.seed('demo', `[{:ev/id "e1" :ev/ns "demo" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [${ops.join(' ')}]}]`);
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru'); localStorage.setItem('loretile-layout', 'free');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:demo" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', '"urn:loretile:graph:demo"');
    });
    const node = (label) => page.evaluate((label) => {
      const g = [...document.querySelectorAll('.node')].find((e) => (e.querySelector('.node-label')?.textContent || e.textContent).trim().endsWith(label));
      if (!g) return null;
      const m = g.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/);
      const r = (g.querySelector('circle:not(.halo)') || g).getBoundingClientRect();
      return { x: +m[1], y: +m[2], sx: r.x + r.width / 2, sy: r.y + r.height / 2 };
    }, label);
    const settle = async (label) => {   // the layout stopped: the node still over two polls
      let a = await node(label);
      for (let i = 0, still = 0; i < 40 && still < 2; i++) { await sleep(400); const b = await node(label); still = b && a && Math.hypot(b.x - a.x, b.y - a.y) < 0.5 ? still + 1 : 0; a = b; }
      return a;
    };
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('.node').length >= 8, { timeout: 30000 });
    await settle('Узел 7'); await sleep(1500);   // the map frames itself once the layout settles
    const a = await node('Узел 7');
    // drag Узел 7 well away from where the layout put it
    await page.mouse.move(a.sx, a.sy); await page.mouse.down();
    for (let i = 1; i <= 12; i++) { await page.mouse.move(a.sx + i * 14, a.sy - i * 10); await sleep(30); }
    await page.mouse.up();
    const dropped = await node('Узел 7');
    const b = await settle('Узел 7');
    check(Math.hypot(b.sx - (a.sx + 168), b.sy - (a.sy - 120)) < 12, `it is under the pointer where it was let go — the map did not pan along (${Math.round(b.sx)},${Math.round(b.sy)} vs ${Math.round(a.sx + 168)},${Math.round(a.sy - 120)})`);
    check(Math.hypot(dropped.x - a.x, dropped.y - a.y) > 80, `the node was dragged among the others (${Math.round(Math.hypot(dropped.x - a.x, dropped.y - a.y))} units)`);
    check(Math.hypot(b.x - dropped.x, b.y - dropped.y) < 2, `and stays where it was dropped once the layout settles (moved ${Math.round(Math.hypot(b.x - dropped.x, b.y - dropped.y))})`);
    const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('loretile-positions') || '{}'));
    const spot = (saved['urn:loretile:graph:demo'] || {}).n7;
    check(spot && Math.abs(spot[0] - b.x) < 2 && Math.abs(spot[1] - b.y) < 2, 'its place is remembered on this device, under its graph: ' + JSON.stringify(spot));
    // a tap is no drag: nothing else is remembered
    const c = await node('Узел 3');
    await page.mouse.click(c.sx, c.sy); await sleep(400); await page.keyboard.press('Escape');
    check(Object.keys((await page.evaluate(() => JSON.parse(localStorage.getItem('loretile-positions'))))['urn:loretile:graph:demo']).join() === 'n7', 'a tap remembers nothing');

    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('.node').length >= 8, { timeout: 30000 });
    const r = await settle('Узел 7');
    check(Math.hypot(r.x - b.x, r.y - b.y) < 2, `after a reload it is where it was put (off by ${Math.round(Math.hypot(r.x - b.x, r.y - b.y))})`);

    // Rearrange: the map is laid out again, the rings are what is remembered now —
    // judged on every node together (one node may land near where it was)
    const spots = () => page.evaluate(() => Object.fromEntries([...document.querySelectorAll('.node')].map((g) => {
      const m = g.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/); return [g.textContent.trim(), [+m[1], +m[2]]]; })));
    const before = await spots();
    await page.click('.nav-tidy'); await sleep(1500);
    await settle('Узел 7');
    const now = await spots();
    const moved = Object.keys(before).reduce((sum, k) => sum + (now[k] ? Math.hypot(now[k][0] - before[k][0], now[k][1] - before[k][1]) : 0), 0);
    const after = (await page.evaluate(() => JSON.parse(localStorage.getItem('loretile-positions'))))['urn:loretile:graph:demo'] || {};
    check(moved > 80 && Object.keys(after).length === 8, `Rearrange lays the map out again (the nodes moved ${Math.round(moved)} units in all; ${Object.keys(after).length} places kept)`);
    // switching the layout forgets the places
    await page.click('.nav-layout'); await sleep(1200);
    check(!(await page.evaluate(() => JSON.parse(localStorage.getItem('loretile-positions'))))['urn:loretile:graph:demo'], 'switching the layout forgets the places');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `PLACES CHECK FAILED: ${failures}` : 'PLACES CHECK OK');
  process.exit(failures ? 1 : 0);
})();
