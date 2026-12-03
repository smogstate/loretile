// A big graph's universe with MANY galaxies (ui/universe-picture, wiki/Code.md
// § the map; Denis 2026-12-03: «Universe view is dense, overlapping a lot»):
// 80 groups of 12 to 400 topics, dense inside, few links across. At the
// universe level: no two discs overlap (clear by a margin), the whole
// universe is in the view it opened in, no two names shown cross each other,
// the largest galaxies are named, a big one is no more than ~4 times a small
// one across, and the bridges drawn in full are a few per galaxy, the rest faint.
// Usage: node test/universe-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there (light and dark).
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
const G = 'urn:loretile:graph:demo';
const NAMES = ['Биллинг', 'Склад', 'Доставка', 'Каталог', 'Отчёты', 'Поиск', 'Платежи', 'Клиенты', 'Почта', 'Аудит'];

// one event per group (its topics and the links inside), then one with the links across
function graph() {
  let seed = 5; const r = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
  const sizes = Array.from({ length: 80 }, () => 12 + Math.floor(r() * r() * 388));
  const first = []; let n = 0; for (const s of sizes) { first.push(n); n += s; }
  const evs = [`{:ev/id "g0" :ev/ns "${G}" :ev/actor "gen" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Вселенная"}]]}`];
  const across = [];
  sizes.forEach((size, gi) => {
    const ops = [];
    for (let j = 0; j < size; j++) ops.push(`[:node-set "t${first[gi] + j}" {:title "${NAMES[gi % 10]} ${Math.floor(gi / 10)}.${j}" :status :accepted}]`);
    for (let j = 1; j < size; j++) {
      const to = new Set(); while (to.size < Math.min(3, j)) to.add(Math.floor(r() * j));
      for (const k of to) ops.push(`[:edge-set "t${first[gi] + j}" :see-also "t${first[gi] + k}" {:provenance :authored}]`);
      // a few across, mostly to nearby groups: bridges of every strength
      if (j % 15 === 0) {
        const og = (gi + 1 + Math.floor(r() * r() * 79)) % 80;
        across.push(`[:edge-set "t${first[gi] + j}" :see-also "t${first[og] + Math.floor(r() * sizes[og])}" {:provenance :authored}]`);
      }
    }
    evs.push(`{:ev/id "g${gi + 1}" :ev/ns "${G}" :ev/actor "gen" :ev/ts ${gi + 2} :ev/type :change :ops [${ops.join(' ')}]}`);
  });
  evs.push(`{:ev/id "gx" :ev/ns "${G}" :ev/actor "gen" :ev/ts 100 :ev/type :change :ops [${across.join(' ')}]}`);
  return '[' + evs.join(' ') + ']';
}

// in the page: the universe as drawn — discs in the picture's own units and on screen, the names shown
const UNIVERSE = () => {
  const svg = document.querySelector('svg.graph').getBoundingClientRect();
  const discs = [...document.querySelectorAll('.gx-disc')].map((g) => {
    const m = g.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/);
    const c = g.querySelector('circle'), b = c.getBoundingClientRect();
    const name = [...g.querySelectorAll('.gx-name')].find((t) => t.getBoundingClientRect().width > 0);
    return { id: g.dataset.id, x: +m[1], y: +m[2], r: +c.getAttribute('r'), size: +(g.querySelector('title').textContent.match(/(\d+)\D*$/) || [])[1],
             box: { l: b.left, t: b.top, r: b.right, b: b.bottom }, named: !!name };
  });
  const labels = [...document.querySelectorAll('.gx-name, .gx-here')].map((t) => t.getBoundingClientRect()).filter((b) => b.width > 0)
    .map((b) => ({ l: b.left, t: b.top, r: b.right, b: b.bottom }));
  const lines = [...document.querySelectorAll('.gx-bridge-line')];
  return { svg: { l: svg.left, t: svg.top, r: svg.right, b: svg.bottom }, discs, labels,
           full: lines.filter((l) => !l.classList.contains('weak')).length, faint: lines.filter((l) => l.classList.contains('weak')).length };
};

(async () => {
  const app = await startApp({});
  const r = await (await app.append(G, graph(), 0)).text();
  if (/:error/.test(r)) throw new Error('seeding: ' + r.slice(0, 300));
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    for (const theme of ['light', 'dark']) {
      const page = await browser.newPage();
      page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      await page.setViewport({ width: 1280, height: 900 });
      await page.goto(app.base, { waitUntil: 'networkidle0' });
      await page.evaluate((g, theme) => {
        localStorage.clear(); localStorage.setItem('loretile-locale', 'ru'); localStorage.setItem('loretile-theme', theme);
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
        localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Вселенная" :server? true}]`); localStorage.setItem('loretile-graph', `"${g}"`);
      }, G, theme);
      await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 30, { timeout: 90000 });
      await sleep(1200);
      // up to the universe: the breadcrumb's first part
      await page.waitForSelector('.levels button', { timeout: 20000 });
      await page.click('.levels button');
      await page.waitForSelector('.gx-disc', { timeout: 60000 }).catch(() => {});
      await sleep(900);
      if (SHOTS) await page.screenshot({ path: `${SHOTS}/${theme}-universe-many.png` });
      if (theme === 'dark') { await page.close(); continue; }   // the layout is the theme's to colour, not to change
      const u = await page.evaluate(UNIVERSE);
      check(u.discs.length >= 40, `many galaxies: ${u.discs.length}`);
      const MARGIN = 10;
      const clash = [];
      for (let i = 0; i < u.discs.length; i++) for (let j = i + 1; j < u.discs.length; j++) {
        const a = u.discs[i], b = u.discs[j];
        if (Math.hypot(a.x - b.x, a.y - b.y) < a.r + b.r + MARGIN) clash.push([a.id, b.id]);
      }
      check(clash.length === 0, `no two discs overlap, each pair ${MARGIN} units clear (${clash.length} pairs too close)`);
      const out = u.discs.filter((d) => d.box.l < u.svg.l || d.box.r > u.svg.r || d.box.t < u.svg.t || d.box.b > u.svg.b);
      check(out.length === 0, `the whole universe is in view (${out.length} discs outside)`);
      const meet = (p, q) => p.l < q.r && q.l < p.r && p.t < q.b && q.t < p.b;
      let crossed = 0;
      for (let i = 0; i < u.labels.length; i++) for (let j = i + 1; j < u.labels.length; j++) if (meet(u.labels[i], u.labels[j])) crossed++;
      check(u.labels.length >= 10 && crossed === 0, `no two names shown cross (${u.labels.length} shown, ${crossed} crossing)`);
      const biggest = [...u.discs].sort((a, b) => b.size - a.size).slice(0, 10);
      check(biggest.every((d) => d.named), `the 10 largest galaxies are named (${biggest.filter((d) => d.named).length} of 10)`);
      const rs = u.discs.map((d) => d.r);
      check(Math.max(...rs) / Math.min(...rs) <= 4.2, `sizes kept within bounds: radii ${Math.min(...rs).toFixed(0)}…${Math.max(...rs).toFixed(0)}`);
      check(u.full <= 3 * u.discs.length && u.full < u.full + u.faint, `the strongest bridges in full (${u.full}), the rest faint (${u.faint})`);
      // a disc with no name shows it on hover
      const anon = await page.evaluate(() => { const g = [...document.querySelectorAll('.gx-disc')].find((g) => g.querySelector('.gx-hover')); if (!g) return null; const b = g.querySelector('circle').getBoundingClientRect(); return { x: b.x + b.width / 2, y: b.y + b.height / 2, id: g.dataset.id }; });
      if (anon) {
        await page.mouse.move(anon.x, anon.y); await sleep(150);
        check(await page.evaluate((id) => document.querySelector(`.gx-disc[data-id="${id}"] .gx-hover`).getBoundingClientRect().width > 0, anon.id), 'an unnamed disc shows its name on hover');
      }
      await page.close();
    }
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `UNIVERSE CHECK FAILED: ${failures}` : 'UNIVERSE CHECK OK');
  process.exit(failures ? 1 : 0);
})();
