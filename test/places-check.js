// Nodes stay where the author drags them (Denis 2026-12-02: «drag node over
// and it's there; the rearrange button rearranges; local storage is ok»): a
// dropped node is not pulled back by the layout, is where it was after a
// reload (this device remembers it, per graph), and Reset layout (2026-12-24) brings
// back EXACTLY the first open's look — every node on its first spot, the same framing —
// forgetting the places, its snackbar's Undo puts them back; the button only while
// there is something to reset; switching the layout forgets the places too.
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
      const g = [...document.querySelectorAll('.node')].find((e) => (e.querySelector('.node-label, .box-title')?.textContent || e.textContent).trim().endsWith(label));
      if (!g) return null;
      const m = g.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/);
      const r = (g.querySelector('.node-body') || g).getBoundingClientRect();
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
    const spots = () => page.evaluate(() => Object.fromEntries([...document.querySelectorAll('.node')].map((g) => {
      const m = g.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/); return [(g.querySelector('.node-label, .box-title') || g).textContent.trim(), [+m[1], +m[2]]]; })));
    const viewBox = () => page.$eval('svg.graph', (e) => e.getAttribute('viewBox').split(' ').map(Number));
    const first = await spots(), firstVb = await viewBox();
    check(await page.$('.nav-reset') === null, 'an untouched map has no Reset layout button');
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

    // Reset layout: exactly the first open's look — every node, and the framing — the places forgotten
    check(await page.$('.nav-reset') !== null, 'a dragged node: Reset layout is offered');
    // its snackbar's Undo (asked at once: it stays 6 s): the place and the view as they were
    const before = await spots(), beforeVb = await viewBox();
    await page.click('.nav-reset'); await sleep(500);
    const undo = await page.$('.notice .notice-act');
    check(!!undo, 'Reset layout: a snackbar offers Undo');
    if (undo) { await undo.click(); await sleep(1500); }
    const back = await spots(), backVb = await viewBox();
    const kept = (await page.evaluate(() => JSON.parse(localStorage.getItem('loretile-positions') || '{}')))['urn:loretile:graph:demo'] || {};
    check(kept.n7 && Math.hypot(back['Узел 7'][0] - before['Узел 7'][0], back['Узел 7'][1] - before['Узел 7'][1]) < 2
      && Math.max(...beforeVb.map((v, i) => Math.abs(v - backVb[i]))) < 0.5, 'Undo puts the dragged node and the view back, its place remembered again');
    // and again, left alone: exactly the first open's look
    await page.click('.nav-reset'); await sleep(1500);
    await settle('Узел 7'); await sleep(1500);
    const now = await spots(), nowVb = await viewBox();
    const off = Math.max(...Object.keys(first).map((k) => now[k] ? Math.hypot(now[k][0] - first[k][0], now[k][1] - first[k][1]) : Infinity));
    const vbOff = Math.max(...firstVb.map((v, i) => Math.abs(v - nowVb[i])));
    check(off < 0.5, `Reset layout: every node back on its first open's spot (at most ${off.toFixed(2)} units off)`);
    check(vbOff < 0.5, `Reset layout: the first open's framing (${firstVb.map(Math.round).join(' ')} vs ${nowVb.map(Math.round).join(' ')})`);
    const forgot = (await page.evaluate(() => JSON.parse(localStorage.getItem('loretile-positions') || '{}')))['urn:loretile:graph:demo'];
    check(!forgot || Object.keys(forgot).length === 0, 'Reset layout forgets the dragged places');
    check(await page.$('.nav-reset') === null, 'and its button is gone: nothing to reset');
    // a place again, for the layout switch below
    { const p7 = await node('Узел 7'); await page.mouse.move(p7.sx, p7.sy); await page.mouse.down();
      for (let i = 1; i <= 8; i++) { await page.mouse.move(p7.sx + i * 12, p7.sy + i * 8); await sleep(30); } await page.mouse.up(); await sleep(800); }
    // switching the layout forgets the places
    await page.click('.nav-layout'); await sleep(1200);
    check(!(await page.evaluate(() => JSON.parse(localStorage.getItem('loretile-positions'))))['urn:loretile:graph:demo'], 'switching the layout forgets the places');

    // A graph whose nodes partly stand at remembered places takes new nodes from
    // another system (POST /api/patch, 2026-12-10: «new nodes added via the patch API
    // fly away»): each lands by what it links to, or by the graph, and stays near it —
    // forceCenter shifted every node to the canvas middle each tick, the pinned ones
    // snapped back and the free ones took the whole shift, 600–1500 units out of view
    const O = 'urn:test:places-onto';
    const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ graph: O, ...body }) }).then((r) => r.status);
    const types = [], links = [];
    for (let i = 0; i < 12; i++) types.push({ id: 't' + i, title: 'Тип ' + i });
    for (let i = 1; i < 12; i++) links.push({ from: 't' + i, relation: 'r' + (i % 3), to: 't' + Math.floor(i / 2), label: 'связь ' + (i % 3) });
    check(await patch({ id: 'o1', create: { title: 'Онто', ontology: 'ontology' }, nodes: types, edges: links }) === 200, 'an ontology graph made by a patch');
    await page.evaluate((O) => {
      localStorage.setItem('loretile-graphs', `[{:id "${O}" :title "Онто" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', JSON.stringify(O)); sessionStorage.setItem('loretile-graph', JSON.stringify(O));
    }, O);
    const openOnto = async (n) => { await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      await page.waitForFunction((n) => document.querySelectorAll('.node').length >= n, { timeout: 30000 }, n); };
    await openOnto(12); await settle('Тип 11');
    // as if eight types were dragged to one side: their places remembered on this device
    const laid = await spots();
    const dragged = {};
    for (let i = 0; i < 8; i++) { const p = laid['Тип ' + i]; dragged['t' + i] = [p[0] + 400, p[1] + 150]; }
    await page.evaluate((O, d) => localStorage.setItem('loretile-positions', JSON.stringify({ [O]: d })), O, dragged);
    await openOnto(12); await settle('Тип 11');
    const near = async (titles, what) => {
      await settle(titles[0]); await sleep(1500);
      const at = await spots();
      const old = Object.entries(at).filter(([k]) => /^Тип/.test(k)).map(([, v]) => v);
      const box = [Math.min(...old.map((p) => p[0])), Math.min(...old.map((p) => p[1])), Math.max(...old.map((p) => p[0])), Math.max(...old.map((p) => p[1]))];
      const off = titles.map((k) => at[k] ? Math.round(Math.hypot(Math.max(box[0] - at[k][0], 0, at[k][0] - box[2]), Math.max(box[1] - at[k][1], 0, at[k][1] - box[3]))) : Infinity);
      check(off.every((d) => d < 300), `${what}: every new node stays by the graph (${titles.map((k, i) => k + ' ' + off[i]).join(', ')} units off its nodes)`);
      const kept = Object.keys(dragged).every((id) => { const p = at['Тип ' + id.slice(1)]; return p && Math.hypot(p[0] - dragged[id][0], p[1] - dragged[id][1]) < 2; });
      check(kept, `${what}: the dragged types are where they were put`);
      await page.click('.nav-fit'); await sleep(800);
      const out = await page.evaluate((titles) => { const r = document.querySelector('svg.graph').getBoundingClientRect();
        return titles.filter((k) => { const g = [...document.querySelectorAll('.node')].find((e) => e.querySelector('.node-label, .box-title')?.textContent.trim() === k);
          const b = g && g.querySelector('.node-body').getBoundingClientRect();
          return !b || b.x < r.x || b.y < r.y || b.x + b.width > r.x + r.width || b.y + b.height > r.y + r.height; }); }, titles);
      check(out.length === 0, `${what}: and in view after Fit${out.length ? ' — out: ' + out.join(', ') : ''}`);
    };
    // (a) added while the graph was closed: opened, they arrive with its rows
    check(await patch({ id: 'p1', nodes: [{ id: 'n1', title: 'Новый 1' }, { id: 'n2', title: 'Новый 2' }, { id: 'n3', title: 'Новый 3' }, { id: 'n4', title: 'Новый 4' }, { id: 'n5', title: 'Новый 5' }],
      edges: [{ from: 'n1', relation: 'r0', to: 't0' }, { from: 'n2', relation: 'r1', to: 't5' }, { from: 'n3', relation: 'r2', to: 't11' }] }) === 200, 'five types patched in, three linked to existing ones');
    await openOnto(17);
    await near(['Новый 1', 'Новый 2', 'Новый 3', 'Новый 4', 'Новый 5'], 'opened after a patch');
    // (b) added while it is open: the live pull brings them in
    check(await patch({ id: 'p2', nodes: [{ id: 'n6', title: 'Новый 6' }, { id: 'n7', title: 'Новый 7' }], edges: [{ from: 'n6', relation: 'r0', to: 't3' }] }) === 200, 'two more patched in while the graph is open');
    await page.waitForFunction(() => document.querySelectorAll('.node').length >= 19, { timeout: 30000 });
    await near(['Новый 6', 'Новый 7'], 'pulled in while open');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `PLACES CHECK FAILED: ${failures}` : 'PLACES CHECK OK');
  process.exit(failures ? 1 : 0);
})();
