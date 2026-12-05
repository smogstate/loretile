// A big graph's map has three levels — universe → galaxy → star system
// (ui/level, wiki/Big-Graphs.md § Galaxies, wiki/Code.md § the map). On a
// graph of 4 groups × 200 topics, dense inside and few links across: zoomed
// out far, a star system goes up to its galaxy (its main stars, the most
// linked named and none of the names overlapping, the others named on hover,
// each neighbouring galaxy a disc at its rim, named, its links counted; a tap
// on one opens that galaxy where it stood), further out to the universe (4 galaxies, «you
// are here» on the star system's); another galaxy tapped opens it, a star
// tapped opens its star system around the spot it stood on; the breadcrumb
// names the level and leads back; Escape is back to the star system; zooming
// in on a disc opens its galaxy; a star dragged onto another stays where it
// was dropped and the other gives way.
// Usage: node test/galaxies-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
const G = 'urn:loretile:graph:demo';
const GROUPS = ['Альфа', 'Бета', 'Гамма', 'Дельта'], PER = 200;

// the graph: in each group every topic links to 3 earlier ones of its group; every 10th to one of another group
function graph() {
  let seed = 11; const r = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
  const ops = [`[:graph-set {:title "Группы"}]`];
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
  return `[{:ev/id "g0" :ev/ns "${G}" :ev/actor "gen" :ev/ts 1 :ev/type :change :ops [${ops.join(' ')}]}]`;
}
const group = (title) => (title || '').split(' ')[0];

const STATE = () => {
  const kw = cljs.core.keyword, get = cljs.core.get;
  const kg = loretile.store.kg(), h = loretile.ui.hood(kg);
  const lv = cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.level));
  const centre = get(h, kw('centre'));
  const vb = cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.vb));
  const items = (sel) => [...document.querySelectorAll(sel)].map((e) => { const b = e.querySelector('circle, line').getBoundingClientRect(); return { id: e.dataset.id, label: e.getAttribute('aria-label'), here: e.classList.contains('here'), x: b.x + b.width / 2, y: b.y + b.height / 2, w: b.width }; });
  const node = (t) => { const g = [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === t); if (!g) return null; const b = g.querySelector('.node-body').getBoundingClientRect(); return { x: b.x + b.width / 2, y: b.y + b.height / 2 }; };
  const title = get(get(get(kg, kw('concepts')), centre), kw('title'));
  return {
    level: lv, centre, title, vb, centreAt: node(title),
    crumb: [...document.querySelectorAll('.levels button, .levels .level-cur')].map((e) => e.textContent),
    current: (document.querySelector('.levels .level-cur') || {}).textContent,
    note: (document.querySelector('.level-note') || {}).textContent,
    stars: items('.gx-star'), neighbours: items('.gx-nb'), discs: items('.gx-disc:not(.gx-nb)'),
    // a neighbour's name shown (its box), the counts on the bands
    nbNamed: [...document.querySelectorAll('.gx-nb')].filter((g) => [...g.querySelectorAll('.gx-name')].some((t) => t.getBoundingClientRect().width > 0)).length,
    counts: [...document.querySelectorAll('.gx-count')].map((t) => +t.textContent),
    starNames: [...document.querySelectorAll('.gx-star .gx-name')].map((t) => { const b = t.getBoundingClientRect(); return { id: t.closest('.gx-star').dataset.id, l: b.left, r: b.right, t: b.top, b: b.bottom, w: b.width }; }).filter((b) => b.w > 0),
    nodes: document.querySelectorAll('svg.graph .node').length,
  };
};

(async () => {
  const app = await startApp({});
  const r = await (await app.append(G, graph(), 0)).text();
  if (/:error/.test(r)) throw new Error('seeding: ' + r.slice(0, 300));
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((g) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Группы" :server? true}]`); localStorage.setItem('loretile-graph', `"${g}"`);
    }, G);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 30, { timeout: 60000 });
    await sleep(1200);
    const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });
    const svg = await page.$eval('svg.graph', (e) => { const b = e.getBoundingClientRect(); return { x: b.x, y: b.y, w: b.width, h: b.height }; });
    const mid = { x: svg.x + svg.w / 2, y: svg.y + svg.h / 2 };
    const level = () => page.evaluate(() => JSON.stringify(cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.level))));
    // wheel at a point until the level changes (or `n` turns)
    const wheelTill = async (p, dy, n = 80) => {
      const l0 = await level();
      await page.mouse.move(p.x, p.y);
      for (let i = 0; i < n; i++) { await page.mouse.wheel({ deltaY: dy }); await sleep(15); if (await level() !== l0) return i + 1; }
      return 0;
    };
    const settled = async (f) => { await page.waitForFunction(f, { timeout: 15000 }).catch(() => {}); await sleep(700); return page.evaluate(STATE); };

    let s = await page.evaluate(STATE);
    const home = s.centre, homeGroup = group(s.title);
    check(s.level === null && s.crumb.length === 3 && s.current === s.title,
      `a star system: the breadcrumb ends on its centre, the current level (${JSON.stringify(s.crumb)})`);
    check(s.crumb[1] === `Группа вокруг «${s.title}»`, `before any galaxy is asked, the middle part is the group around the centre — never a bare «Галактика», never the centre's own words (${s.crumb[1]})`);
    const vbStart = s.vb;
    const asked = await page.evaluate(() => performance.getEntriesByType('resource').filter((e) => /api\/graph\/galax/.test(e.name)).length);
    check(asked === 0, 'nothing is asked about galaxies while the star system is all that is shown');

    // (1) zoomed out far: the galaxy the star system is in
    const turns = await wheelTill(mid, 300);
    s = await settled(() => document.querySelectorAll('.gx-star').length > 0);
    check(turns > 0 && s.level && s.level[0] === 'galaxy' && s.level[1].hub === home, `zoomed out far, the map goes up to the star system's galaxy (${turns} turns, ${JSON.stringify(s.level)})`);
    const inGroup = s.stars.filter((x) => group(x.label) === homeGroup).length;
    check(s.stars.length >= 10 && s.stars.length <= 50 && inGroup === s.stars.length,
      `it shows the galaxy's main stars, all of its group (${inGroup} of ${s.stars.length} are «${homeGroup}»)`);
    const nbWant = await page.evaluate((g, hub) => Math.min(12, cljs.core.count(cljs.core.get(loretile.sync.galaxy(g, hub), 'bridges'))), G, home);
    check(s.neighbours.length === nbWant && nbWant >= 1 && s.neighbours.every((b) => /^Галактика «\S+ \d+» · связей с ней: \d+$/.test(b.label) && group(b.label.slice(11)) !== homeGroup),
      `each neighbouring galaxy is a disc at the rim (${s.neighbours.length} of ${nbWant}): ` + JSON.stringify(s.neighbours.map((b) => b.label)));
    check(s.nbNamed === s.neighbours.length && s.counts.length === s.neighbours.length && s.counts.every((n) => n >= 1),
      `each named on the map (${s.nbNamed}), its links counted on its band (${JSON.stringify(s.counts)})`);
    {
      const clash = []; const n = s.starNames;
      for (let i = 0; i < n.length; i++) for (let j = i + 1; j < n.length; j++)
        if (n[i].l < n[j].r && n[j].l < n[i].r && n[i].t < n[j].b && n[j].t < n[i].b) clash.push(n[i].id + ' / ' + n[j].id);
      check(n.length >= 5 && n.length <= 13 && clash.length === 0, `the most linked stars named (${n.length}, at most 13 with nothing hovered), no two names overlap (${clash.length}${clash.length ? ': ' + clash[0] : ''})`);
      const anon = s.stars.find((x) => !n.some((b) => b.id === x.id));
      await page.mouse.move(anon.x, anon.y); await sleep(200);
      const shown = await page.evaluate((id) => { const t = document.querySelector(`.gx-star[data-id="${id}"] .gx-name`); return t && t.getBoundingClientRect().width > 0 ? t.textContent : null; }, anon.id);
      check(shown === anon.label.slice(0, 24) || (shown && anon.label.startsWith(shown.replace('…', ''))), `an unnamed star shows its name on hover («${shown}»)`);
      await page.mouse.move(svg.x + 5, svg.y + svg.h - 5); await sleep(200);
    }
    check(s.stars.some((x) => x.id === home && x.here), 'the star system\'s centre is marked among the stars');
    check(s.crumb.length === 3 && s.current === `Группа «${s.stars[0].label}»` && s.crumb[2] === s.title && s.crumb[1] !== s.crumb[2],
      `the breadcrumb: the group named by its top hub, current, then the star system — never the same words twice (${JSON.stringify(s.crumb)})`);
    check(/Галактика «/.test(s.note || ''), 'the note says which galaxy: ' + s.note);
    check(s.nodes === 0, 'the star system\'s topics are not drawn meanwhile');
    await shot('galaxies-2-galaxy');

    // (1b) a tap on a neighbour's disc opens that galaxy, formed where the disc stood
    {
      const nb = s.neighbours[0];
      await page.mouse.click(nb.x, nb.y);
      const s2 = await settled((id) => { const l = cljs.core.clj__GT_js(cljs.core.deref(loretile.ui.level)); return l && l[1].hub === id && document.querySelector(`.gx-star[data-id="${id}"]`); }, nb.id);
      const top = s2.stars.find((x) => x.id === nb.id);
      check(s2.level && s2.level[0] === 'galaxy' && s2.level[1].hub === nb.id && s2.stars.every((x) => group(x.label) === group(nb.label.slice(11))),
        `a tap on a neighbour's disc opens that galaxy (${JSON.stringify(s2.level)})`);
      // where it stood — kept off the view's edges (`frame-around`: within its middle 60%)
      const want = { x: Math.min(Math.max(nb.x, svg.x + 0.2 * svg.w), svg.x + 0.8 * svg.w), y: Math.min(Math.max(nb.y, svg.y + 0.2 * svg.h), svg.y + 0.8 * svg.h) };
      check(top && Math.hypot(top.x - want.x, top.y - want.y) < 3, `it forms where the disc stood (kept off the edges): its top hub ${top && Math.hypot(top.x - want.x, top.y - want.y).toFixed(1)} px from there`);
      await shot('galaxies-2c-neighbour-opened');
      // back to the star system's galaxy: Escape, then up again
      await page.keyboard.press('Escape');
      const back = await settled(() => document.querySelectorAll('svg.graph .node').length > 3);
      check(back.level === null && Math.abs(back.vb.w - vbStart.w) < 1 && Math.abs(back.vb.cx - vbStart.cx) < 1,
        `Escape after zooming out: the star system framed as it was before the zoom (w ${back.vb.w.toFixed(0)} = ${vbStart.w.toFixed(0)})`);
      await wheelTill(mid, 300);
      s = await settled(() => document.querySelectorAll('.gx-star').length > 0);
    }

    // (2) further out: the universe
    const turns2 = await wheelTill(mid, 300);
    s = await settled(() => document.querySelectorAll('.gx-disc').length > 0);
    check(turns2 > 0 && s.level && s.level[0] === 'universe', `further out, the universe (${turns2} turns)`);
    check(s.discs.length >= 3 && s.discs.length <= 5, `${s.discs.length} galaxies for 4 groups: ` + JSON.stringify(s.discs.map((d) => d.label)));
    const here = s.discs.filter((d) => d.here);
    check(here.length === 1 && group(here[0].label) === homeGroup, `«you are here» on the star system's galaxy: ${here.map((d) => d.label)}`);
    check(s.current === 'Вселенная' && s.crumb[0] === 'Вселенная', 'the breadcrumb: ' + JSON.stringify(s.crumb));
    check(/Галактик: \d/.test(s.note || ''), 'the note counts them: ' + s.note);
    await shot('galaxies-3-universe');

    // (3) another galaxy tapped: its galaxy level
    const other = s.discs.find((d) => !d.here);
    await page.mouse.click(other.x, other.y);
    s = await settled(() => document.querySelectorAll('.gx-star').length > 0);
    check(s.level && s.level[0] === 'galaxy' && s.level[1].hub === other.id, `a galaxy tapped opens it (${JSON.stringify(s.level)})`);
    check(s.stars.length >= 10 && s.stars.every((x) => group(x.label) === group(other.label)), `its stars are of its group «${group(other.label)}»`);
    check(!s.crumb.includes(s.title), 'the star system is not in its breadcrumb (it is in another galaxy): ' + JSON.stringify(s.crumb));

    // (3b) a star dragged onto another: the stars round it give way, none overlaps,
    // it stays where it was dropped (this visit); a tap still opens (4)
    {
      const st = s.stars.filter((x) => Math.abs(x.x - mid.x) < 350 && Math.abs(x.y - mid.y) < 250);
      const a = st[0], b = st.filter((x) => x.id !== a.id).sort((p, q) => Math.hypot(p.x - a.x, p.y - a.y) - Math.hypot(q.x - a.x, q.y - a.y))[0];
      await page.mouse.move(a.x, a.y); await page.mouse.down();
      for (let i = 1; i <= 12; i++) { await page.mouse.move(a.x + (b.x - a.x) * i / 12, a.y + (b.y - a.y) * i / 12); await sleep(20); }
      await page.mouse.up(); await sleep(500);
      const s2 = await page.evaluate(STATE);
      const a2 = s2.stars.find((x) => x.id === a.id);
      const clash = []; for (let i = 0; i < s2.stars.length; i++) for (let j = i + 1; j < s2.stars.length; j++) {
        const p = s2.stars[i], q = s2.stars[j]; if (Math.hypot(p.x - q.x, p.y - q.y) < (p.w + q.w) / 2) clash.push(p.label + ' / ' + q.label);
      }
      check(s2.level && s2.level[0] === 'galaxy' && a2 && Math.hypot(a2.x - b.x, a2.y - b.y) < 3, `a dragged star stays where it was dropped, the galaxy still shown (${a2 && Math.hypot(a2.x - b.x, a2.y - b.y).toFixed(1)} px off)`);
      check(clash.length === 0 && Math.hypot(s2.stars.find((x) => x.id === b.id).x - b.x, s2.stars.find((x) => x.id === b.id).y - b.y) > 5,
        `the star it landed on gave way, no two overlap (${clash.length}${clash.length ? ': ' + clash[0] : ''})`);
      await shot('galaxies-2b-star-dragged');
      s = s2;
    }

    // (4) a star tapped: its star system, around the spot it stood on
    const star = s.stars.filter((x) => !x.here && Math.abs(x.x - mid.x) < 300 && Math.abs(x.y - mid.y) < 220)[0] || s.stars[1];
    await page.mouse.click(star.x, star.y);
    s = await settled((id) => cljs.core.get(loretile.ui.hood(loretile.store.kg()), cljs.core.keyword('centre')) === id && document.querySelectorAll('svg.graph .node').length > 3, star.id);
    check(s.level === null && s.centre === star.id, `a star tapped opens its star system (${s.centre})`);
    check(s.centreAt && Math.hypot(s.centreAt.x - star.x, s.centreAt.y - star.y) < 3,
      `the star stays where it was tapped (moved ${s.centreAt && Math.hypot(s.centreAt.x - star.x, s.centreAt.y - star.y).toFixed(1)} px)`);
    check(s.crumb.length === 3 && s.current === s.title && s.crumb[1] === `Группа «${other.label}»`,
      'the breadcrumb: ' + JSON.stringify(s.crumb));
    await shot('galaxies-1-star-system');

    // (5) the breadcrumb leads up, Escape back to the star system as it was
    const vb0 = s.vb;
    await page.click('.levels button');   // «Вселенная»
    s = await settled(() => document.querySelectorAll('.gx-disc').length > 0);
    check(s.level && s.level[0] === 'universe' && s.discs.filter((d) => d.here).length === 1, 'the breadcrumb\'s «Вселенная» opens the universe, «you are here» on the new galaxy');
    await page.keyboard.press('Escape');
    s = await settled(() => document.querySelectorAll('svg.graph .node').length > 3);
    check(s.level === null && s.centre === star.id && s.vb.cx === vb0.cx && s.vb.w === vb0.w, 'Escape: back to the star system, as it was left');

    // (6) zooming in on a galaxy's disc opens it
    await page.click('.levels button');
    s = await settled(() => document.querySelectorAll('.gx-disc').length > 0);
    const target = s.discs.find((d) => !d.here);
    const turns3 = await wheelTill(target, -300);
    s = await settled(() => document.querySelectorAll('.gx-star').length > 0);
    check(turns3 > 0 && s.level && s.level[0] === 'galaxy' && s.level[1].hub === target.id, `zooming in on a disc opens its galaxy (${turns3} turns)`);
    // … and its middle part of the breadcrumb is current
    check(s.current === `Группа «${target.label}»`, `the breadcrumb's current part is the galaxy: «${s.current}»`);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `GALAXIES CHECK FAILED: ${failures}` : 'GALAXIES CHECK OK');
  process.exit(failures ? 1 : 0);
})();
