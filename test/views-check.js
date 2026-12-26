// Views in the app (wiki/Views.md, loretile.scene + ui/view-bar): the scene on
// the map. On a typed graph: «show only this» → only it; «add neighbours» → it
// and its neighbours, the bar's words; a path to a topic found in the palette →
// chains left → right in the server's order; hide → gone; back / forward; save
// → in the Views drop-down (remembered open), its address, reload → the same
// scene; pin, rename, delete behind a row's «⋯»; none left → how to make one;
// another graph → its views, a big one's most connected as the last section; the palette's «in view» marker, its scope switch (Tab) and «add to
// this view»; Escape twice → Home, the normal map. On a big graph (800
// topics): a neighbours scene laid out as a star system around its topic, the
// galaxy level's «save as view» in one shot (its members and border), Home
// restores the star system.
// Usage: node test/views-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;

const ONT = 'urn:test:views:services', DATA = 'urn:test:views:fleet', BIG = 'urn:loretile:graph:demo';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', d: 'Дельта', e: 'Эпсилон', f: 'Фи', x: 'Икс', g: 'База заказов', h: 'База писем' };

// the big graph: 4 groups × 200 topics, dense inside, few links across (galaxies-check's)
function bigGraph() {
  const GROUPS = ['Альфа', 'Бета', 'Гамма', 'Дельта'], PER = 200;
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

const STATE = () => {
  const s = window.loretileScene();
  const nodes = [...document.querySelectorAll('svg.graph .node:not(.node-ghost)')].map((n) => {
    const b = n.querySelector('.node-body').getBoundingClientRect();
    return { t: n.querySelector(':scope > title').textContent, x: b.x + b.width / 2, y: b.y + b.height / 2, badge: (n.querySelector('.hidden-badge text') || {}).textContent };
  });
  const q = (sel) => (document.querySelector(sel) || {}).textContent || null;
  return { scene: s, nodes, titles: nodes.map((n) => n.t).sort(), words: q('.vb-words'), note: q('.vb-note'), hash: location.hash,
           back: !!document.querySelector('.vb-back'), fwd: !!document.querySelector('.vb-fwd'), home: !!document.querySelector('.vb-home') };
};

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { team: { value: 'text' } } } }, { id: 'Store', title: 'Store' }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }, { from: 'Service', relation: 'reads', to: 'Store', label: 'читает' }] })).stored,
  'a typed ontology: Service calls Service, Service reads Store');
  const svc = (id) => ({ id, type: 'Service', title: T[id], properties: { team: id < 'e' ? 'alpha' : 'beta' } });
  const calls = (from, to) => ({ from, relation: 'calls', to });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: ['a', 'b', 'c', 'd', 'e', 'f', 'x'].map(svc).concat([{ id: 'g', type: 'Store', title: T.g }, { id: 'h', type: 'Store', title: T.h }]),
    edges: [calls('a', 'b'), calls('b', 'c'), calls('c', 'd'), calls('d', 'e'), calls('a', 'f'), calls('f', 'e'), calls('a', 'x'), calls('x', 'e'),
            { from: 'a', relation: 'reads', to: 'g' }, { from: 'b', relation: 'reads', to: 'h' }] })).stored, 'a data graph of seven services and two stores');
  const r = await (await app.append(BIG, bigGraph(), 0)).text();
  if (/:error/.test(r)) throw new Error('seeding: ' + r.slice(0, 300));

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    let dialogAnswer = null;
    page.on('dialog', (d) => (d.type() === 'prompt' ? d.accept(dialogAnswer || '') : d.accept()));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o, b) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true} {:id "${b}" :title "Группы" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT, BIG);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 9, { timeout: 30000 });
    await sleep(2500);   // the force layout settles
    const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });
    const state = () => page.evaluate(STATE);
    // the scene on screen once its answer is drawn and its tween has run;
    // `on`: a scene is expected — a saved view opened by its address is
    // fetched first (scene/open-saved!), and until then no scene is on
    const drawn = async (n, on) => {
      await page.waitForFunction((n, on) => { const s = window.loretileScene(); const k = document.querySelectorAll('svg.graph .node:not(.node-ghost)').length;
        return s ? (s.ids && s.ids.length === k && (n == null || k === n)) : (!on && (n == null || k === n)); }, { timeout: 30000 }, n, on).catch(() => {});
      await sleep(600);
      return state();
    };
    const nodeAt = async (title) => (await state()).nodes.find((n) => n.t === title);
    // a tap selects; a tap on the selected one would open its popup
    const select = async (title) => {
      if (await page.evaluate((t) => [...document.querySelectorAll('svg.graph .node.selected')].some((n) => n.querySelector(':scope > title').textContent === t), title)) return;
      const n = await nodeAt(title); await page.mouse.click(n.x, n.y); await sleep(250);
    };
    const menu = async (title, item) => {
      await select(title);
      await page.click('.orbit-views .orbit-hit');
      await page.waitForSelector('.node-menu', { timeout: 3000 });
      const items = await page.$$eval('.node-menu button', (bs) => bs.map((b) => [b.className, b.textContent]));
      if (item) await page.click('.node-menu .' + item);
      await sleep(100);
      return items;
    };

    let s = await state();
    check(s.scene === null && s.titles.length === 9 && !s.home, 'Home: the whole small graph, no scene, no Home button');

    // (0) hide from Home: the map becomes a draft of everything but it
    await menu(T.h, 'nm-hide');
    s = await drawn(8);
    check(s.scene && s.scene.parts.map((x) => x.step).join() === 'all,hide' && !s.titles.includes(T.h) && s.titles.length === 8,
      `hide on Home → «whole graph · hidden 1»: everything but «${T.h}» (${s.titles.length}; «${s.words}»)`);
    check(s.words === 'весь граф · скрыто: 1' && s.home, `the bar: «${s.words}», with Home`);
    await page.click('.vb-home'); s = await drawn(9);
    check(s.scene === null && s.titles.length === 9, 'Home: all nine again');

    // (1) show only this
    await menu(T.a, 'nm-only');
    s = await drawn(1);
    check(s.titles.join() === T.a && s.scene.parts.length === 1, `«show only this» → only «${T.a}» on the map (${s.titles})`);
    check(s.words === T.a && s.home && s.back, `the bar names it («${s.words}»), with Back and Home`);
    const badge = s.nodes[0].badge;
    check(badge === '+4', `its «+N» says how many links lead out of the scene (${badge})`);

    // (2) add neighbours — it has two relations, so the menu offers each
    const items = await menu(T.a);
    check(items.filter(([c]) => /nm-rel/.test(c)).map(([, t]) => t).join(' | ') === 'соседи: вызывает | соседи: читает',
      'two relations: «add neighbours» and one per relation: ' + JSON.stringify(items.map(([, t]) => t)));
    await page.click('.node-menu .nm-neighbours');
    s = await drawn(5);
    check(s.titles.join() === [T.a, T.b, T.f, T.x, T.g].sort().join(), `«add neighbours» → it and its 4 neighbours (${s.titles})`);
    check(s.words === `${T.a} · соседи`, `the bar: «${s.words}»`);
    const centre = s.nodes.find((n) => n.t === T.a);
    const dists = s.nodes.filter((n) => n.t !== T.a).map((n) => Math.hypot(n.x - centre.x, n.y - centre.y));
    check(Math.max(...dists) - Math.min(...dists) < 2, `laid out as a star system: the neighbours on one ring around it (${dists.map((d) => d.toFixed(0))})`);
    check(await page.$$eval('.ego-arc-label', (ls) => ls.map((l) => l.textContent).sort().join(' | ')) === 'вызывает · 3 | читает · 1', 'an arc per relation with its count');
    await shot('views-neighbours-typed');

    // (3) a path to a topic not on the map: «path to…», then found in the palette
    await menu(T.a, 'nm-path');
    const hint = await page.$eval('.path-hint', (e) => e.textContent).catch(() => '');
    check(hint.includes(T.a), 'the hint says the path starts from it: ' + hint);
    await page.keyboard.down('Control'); await page.keyboard.press('KeyK'); await page.keyboard.up('Control');
    await page.waitForSelector('.cmd-input'); await page.type('.cmd-input', T.e); await sleep(300);
    await page.keyboard.press('Enter');
    s = await drawn(6);
    const server = JSON.parse(await (await app.op('path', { graph: DATA, from: 'a', to: 'e' })).text()).scene.steps[0].paths;
    const step = s.scene.steps[s.scene.steps.length - 1];
    check(JSON.stringify(step.paths) === JSON.stringify(server) && server.length === 2 && server.every((p) => p.length === 3),
      'the path step found the server\'s chains: ' + JSON.stringify(server));
    const at = Object.fromEntries(s.nodes.map((n) => [n.t, n]));
    const ok = server.every((p) => p.every((id, i) => i === 0 || at[T[id]].x - at[T[p[i - 1]]].x > 100));
    check(ok, 'each chain runs left → right in the server\'s order');
    check(Math.abs(at[T[server[0][1]]].y - at[T[server[1][1]]].y) > 100 && Math.abs(at[T.a].y - at[T.e].y) < 2,
      'each chain its own row, the shared ends once between them');
    check(s.words === `${T.a} · соседи · путь → ${T.e}`, `the bar: «${s.words}»`);
    await shot('views-path');
    // every arrow shows: an edge stops at its node's rim as drawn — a view's nodes are sized
    // by their links, and an edge cut at the plain radius hid its arrow under the circle
    {
      const hidden = await page.evaluate(() => {
        const out = []; const svg = document.querySelector('svg.graph');
        const nodes = [...svg.querySelectorAll('.node:not(.node-ghost)')].map((g) => {
          const m = g.getAttribute('transform').match(/translate\(([-\d.e]+),([-\d.e]+)\)/);
          const c = g.querySelector('circle.node-body') || g.querySelector('circle:not(.halo)');
          return { x: +m[1], y: +m[2], r: +(c.getAttribute('r') || 0) * (c.transform && c.getCTM && 1) };
        });
        for (const l of svg.querySelectorAll('path.edge[marker-start], path.edge[marker-end]')) {
          const [x1, y1, , , x2, y2] = (l.getAttribute('d').match(/-?\d*\.?\d+(?:e[-+]?\d+)?/g) || []).map(Number);
          const end = l.getAttribute('marker-start') ? [x1, y1] : [x2, y2];
          const n = nodes.reduce((b, n) => (Math.hypot(n.x - end[0], n.y - end[1]) < Math.hypot(b.x - end[0], b.y - end[1]) ? n : b), nodes[0]);
          const r = n.r * (n.scale || 1);
          if (Math.hypot(n.x - end[0], n.y - end[1]) < r) out.push([Math.round(Math.hypot(n.x - end[0], n.y - end[1])), r]);
        }
        return { hidden: out, lines: svg.querySelectorAll('path.edge[marker-start], path.edge[marker-end]').length };
      });
      check(hidden.lines > 0 && hidden.hidden.length === 0, `every arrow stands outside its node's circle (${hidden.lines} arrows, under a circle: ${JSON.stringify(hidden.hidden)})`);
    }

    // (4) hide, back, forward
    await menu(T.g, 'nm-hide');
    s = await drawn(5);
    check(!s.titles.includes(T.g) && s.words.endsWith('скрыто: 1'), `hide → «${T.g}» is gone («${s.words}»)`);
    const kept = (await state()).nodes.find((n) => n.t === T.e);
    check(Math.hypot(kept.x - at[T.e].x, kept.y - at[T.e].y) < 2, 'a hide leaves every other topic where it stood');
    await page.click('.vb-back'); s = await drawn(6);
    check(s.titles.includes(T.g) && s.fwd, 'Back: it is there again, and Forward is offered');
    await page.click('.vb-fwd'); s = await drawn(5);
    check(!s.titles.includes(T.g), 'Forward: gone again');

    // (4b) a step the server refuses: taken back, the server's reason in the app's error
    // banner (dismissible), no note left on the map, nothing re-asked
    {
      const before = JSON.stringify((await state()).scene.recipe);
      let asked = 0; const onReq = (r) => { if (r.url().includes('api/graph/scene')) asked++; }; page.on('request', onReq);
      // a view past what the server reads (64 000 characters: every view is a query, its text bounded)
      await page.evaluate(() => loretile.scene.show_BANG_(Array.from({ length: 3000 }, (_, i) => 'a-node-id-long-enough-' + i)));
      await page.waitForSelector('.error', { timeout: 10000 }).catch(() => {});
      const banner = await page.$eval('.error', (e) => e.textContent).catch(() => '');
      s = await drawn(5);
      check(/Вид не построен/.test(banner) && /64000/.test(banner) && !/HTTP 400/.test(banner),
        'a refused step: the server\'s reason in the error banner — ' + banner.slice(0, 140));
      check(JSON.stringify(s.scene.recipe) === before && !(await page.$('.vb-note')), 'and the step is taken back, no note left on the map');
      const n = asked; await sleep(6000);
      check(asked === n, `not re-asked every 5 s (${asked - n} more asks)`);
      page.off('request', onReq);
      await page.click('.error button').catch(() => {}); await sleep(200);
      check(!(await page.$('.error')), 'the banner closes');
    }

    // (4c) a long session never grows a recipe the server refuses (≤ 50 steps), and
    // «show only this» starts the recipe anew
    {
      const was = JSON.stringify((await state()).scene.recipe);
      for (let i = 0; i < 55; i++) await page.evaluate((i) => loretile.scene.hide_BANG_(['nope' + i]), i);
      await sleep(1500);
      const long = await page.evaluate(() => window.loretileScene());
      check(long.parts.length <= 50 && !(await page.$('.error')), `55 more steps: the view stays at ${long.parts.length} ≤ 50 parts, no refusal`);
      await page.evaluate(() => loretile.scene.show_BANG_(['a']));
      s = await drawn(1);
      check(s.scene.parts.length === 1 && s.scene.parts[0].step === 'show', '«show only this» starts the view anew: ' + JSON.stringify(s.scene.recipe));
      // back to where the session was (56 steps back), for the cases after
      for (let i = 0; i < 60 && JSON.stringify((await page.evaluate(() => window.loretileScene())).recipe) !== was; i++) await page.evaluate(() => loretile.scene.back_BANG_());
      s = await drawn(5);
    }

    // (5) save → the Views menu, the address; reload → the same scene
    await page.click('.vb-save');
    await page.waitForSelector('.view-save input[name=title]');
    const preset = await page.$eval('.view-save input[name=title]', (e) => e.value);
    check(preset.length <= 40 && s.words.startsWith(preset.replace(/…$/, '')) && preset !== s.words,
      `the title starts short: the first step's words, not the whole recipe («${preset}» of «${s.words}»)`);
    await page.$eval('.view-save input[name=title]', (e) => { e.value = ''; });
    await page.type('.view-save input[name=title]', 'Пути к Эпсилону');
    await page.click('.view-save button[type=submit]');
    await page.waitForFunction(() => /^#\/v\//.test(location.hash), { timeout: 5000 }).catch(() => {});
    s = await state();
    const vid = s.hash.slice(4);
    check(/^#\/v\/\w+$/.test(s.hash) && s.scene.saved && s.scene.saved.title === 'Пути к Эпсилону' && !s.scene['dirty?'], `saved: its address is ${s.hash}`);
    const listed = JSON.parse(await (await app.op('views', { graph: DATA, owner: 'Вера' })).text());
    const listedSteps = listed.length ? await page.evaluate((r) => window.loretileStepsOf(r), listed[0].recipe) : [];
    check(listed.length === 1 && listed[0].owner === 'Вера' && listed[0].recipe.length === 1 && listed[0].recipe[0].step === 'query' && listedSteps.length === 4 && !listed[0].pinned,
      'the server keeps it as its query (four parts), the Settings name its owner, not pinned ' + JSON.stringify(listedSteps));
    await page.click('.views-btn'); await page.waitForSelector('.views-menu .view-open', { timeout: 5000 }).catch(() => {});
    check(await page.$$eval('.views-menu .view-open', (bs) => bs.map((b) => b.textContent).join()) === 'Пути к Эпсилону', 'it is in the Views drop-down');
    check(await page.evaluate(() => localStorage.getItem('loretile-views-open')) === '1', 'the drop-down open is remembered on this device');
    await shot('views-bar-menu');
    // a phone: the words keep one line with ← (cut with «…»), the actions under them
    await page.click('.views-btn');
    await page.setViewport({ width: 390, height: 844 }); await sleep(500);
    await page.click('.vb-back'); await sleep(900);
    const bar = await page.evaluate(() => { const r = (s) => { const e = document.querySelector(s); return e && e.getBoundingClientRect(); };
      const w = r('.vb-words'), b = r('.vb-back'), h = r('.vb-home'), bar = r('.view-bar');
      return { one: !!(w && b && Math.abs((w.top + w.height / 2) - (b.top + b.height / 2)) < 4 && w.height < 24),
               cut: getComputedStyle(document.querySelector('.vb-words')).textOverflow, inside: bar.right <= 390 - 60, actions: !!(h && Math.abs((h.top + h.height / 2) - (w.top + w.height / 2)) < 6),
               icons: [...document.querySelectorAll('.view-bar .vb-ico')].filter((b) => b.offsetParent).every((b) => b.getAttribute('aria-label') && b.title && !/underline/.test(getComputedStyle(b).textDecorationLine)),
               more: !!document.querySelector('.vb-more') && getComputedStyle(document.querySelector('.vb-more')).display !== 'none' }; });
    check(bar.one && bar.cut === 'ellipsis' && bar.inside && bar.actions && bar.icons, 'at 390 px the bar is ONE line: ←, the words, its actions as labelled icons: ' + JSON.stringify(bar));
    if (bar.more) {
      await page.click('.vb-more'); await sleep(200);
      const m = await page.evaluate(() => { const x = document.querySelector('.vb-extra'); const r = x.getBoundingClientRect();
        return { open: x.classList.contains('open') && r.height > 30, inside: r.left >= 0 && r.right <= innerWidth, words: [...x.querySelectorAll('.vb-lbl')].every((l) => l.offsetWidth > 20) }; });
      check(m.open && m.inside && m.words, '«⋯» opens the rest of the actions as a menu with their words, on screen: ' + JSON.stringify(m));
      await page.click('.vb-more'); await sleep(150);
    }
    await shot('views-bar-phone');
    await page.click('.vb-fwd'); await sleep(600);
    await page.setViewport({ width: 1280, height: 900 }); await sleep(500);
    await page.click('.views-btn'); await page.waitForSelector('.views-menu');
    await page.keyboard.press('Escape'); await sleep(300);
    check(await page.$eval('details.views-dd', (d) => !d.open) && await page.$('.views-menu') === null
      && await page.evaluate(() => document.activeElement.classList.contains('views-btn')), 'Escape closes the Views drop-down, the focus back on its button');
    const before = s.titles.join();
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    s = await drawn(5);
    check(s.hash === '#/v/' + vid && s.titles.join() === before && s.scene.saved && s.scene.saved.id === vid, 'reloaded at its address: the same scene, replayed');
    check(s.words === 'Пути к Эпсилону', `the bar names the saved view, its title once: «${s.words}»`);
    // «Copy link»: the view's address in the clipboard, a snack says so
    await browser.defaultBrowserContext().overridePermissions(app.base.replace(/\/$/, ''), ['clipboard-read', 'clipboard-write', 'clipboard-sanitized-write']).catch(() => {});
    await page.click('.vb-link'); await sleep(400);
    const clip = await page.evaluate(() => navigator.clipboard.readText()).catch((e) => 'unread: ' + e.message);
    check(clip === app.base.replace(/\/$/, '') + '/#/v/' + vid || clip.endsWith('#/v/' + vid), `«Copy link» puts the view's address in the clipboard: ${clip}`);
    check(/Ссылка скопирована/.test(await page.$eval('.notice', (e) => e.textContent).catch(() => '')), 'and a snack says so');
    await page.click('.views-btn'); await page.waitForSelector('.views-menu .view-link', { timeout: 5000 }).catch(() => {});
    check(!!(await page.$('.views-menu .view-link')), 'a saved view\'s row in the menu copies its link too');
    await page.click('.views-btn');
    // a new tab with only the link
    const p2 = await browser.newPage();
    await p2.goto(app.base + '#/v/' + vid, { waitUntil: 'networkidle0' }); await app.loaded(p2);
    await p2.waitForFunction(() => window.loretileScene() && document.querySelectorAll('svg.graph .node').length === 5, { timeout: 15000 }).catch(() => {});
    check((await p2.evaluate(STATE)).titles.join() === before, 'the link opened elsewhere shows the same scene');
    await p2.close();

    // (6) pin, rename from the drop-down: behind the row's «⋯»
    // the menu is remembered open: a click on «Views» then would CLOSE it — open it only when it is closed
    if (!(await page.$eval('details.views-dd', (d) => d.open))) await page.click('.views-btn');
    await page.waitForSelector('.views-menu .view-more', { visible: true });
    check(!(await page.$('.views-menu .view-pin')), 'pin, rename and delete wait behind the row\'s «⋯»');
    await page.click('.views-menu .view-more'); await page.waitForSelector('.views-menu .view-pin');
    await page.click('.views-menu .view-pin'); await sleep(500);
    check(JSON.parse(await (await app.op('views', { graph: DATA })).text()).some((v) => v.id === vid && v.pinned),
      'pinned: listed for everyone (no owner asked)');
    check(await page.$eval('.views-menu .view-pin', (b) => b.classList.contains('on')), 'its pin is on in the menu');
    dialogAnswer = 'Эпсилон и соседи';
    await page.click('.views-menu .view-rename');
    await page.waitForFunction((t) => document.querySelector('.views-menu .view-open')?.textContent === t, { timeout: 15000 }, dialogAnswer).catch(() => {});
    const renamed = await page.$eval('.views-menu .view-open', (b) => b.textContent).catch(() => null);
    check(renamed === 'Эпсилон и соседи', 'renamed in the menu: ' + renamed);
    await page.click('.views-btn');

    // (7) the palette in a view: «in view» first, the scope switch, «add to this view»
    await page.keyboard.down('Control'); await page.keyboard.press('KeyK'); await page.keyboard.up('Control');
    await page.waitForSelector('.cmd-input'); await page.type('.cmd-input', 'База'); await sleep(300);
    let rows = await page.$$eval('.cmd-list li', (ls) => ls.map((l) => ({ t: l.querySelector('.cmd-label').textContent, in: !!l.querySelector('.cmd-in-view'), add: !!l.querySelector('.cmd-add') })));
    check(rows.length === 2 && rows.every((x) => !x.in && x.add), 'outside the view: offered «add» / «on its own»: ' + JSON.stringify(rows));
    await page.$eval('.cmd-input', (e) => { e.value = ''; });
    await page.type('.cmd-input', 'а'); await sleep(300);
    rows = await page.$$eval('.cmd-list li', (ls) => ls.map((l) => ({ t: l.querySelector('.cmd-label').textContent, in: !!l.querySelector('.cmd-in-view') })));
    const firstOut = rows.findIndex((x) => !x.in);
    check(rows.some((x) => x.in) && rows.slice(firstOut).every((x) => !x.in), 'the topics in the view come first, marked «в виде»: ' + JSON.stringify(rows.map((x) => x.t + (x.in ? '*' : ''))));
    await page.keyboard.press('Tab'); await sleep(200);
    const scoped = await page.$$eval('.cmd-list li', (ls) => ls.map((l) => !!l.querySelector('.cmd-in-view')));
    check(await page.$eval('.cmd-scope button.on', (b) => b.textContent) === 'Этот вид' && scoped.length > 0 && scoped.every(Boolean), 'Tab: «Этот вид» — only the view\'s topics');
    await page.keyboard.press('Tab'); await sleep(100);
    await page.$eval('.cmd-input', (e) => { e.value = ''; });
    await page.type('.cmd-input', T.h); await sleep(300);
    await page.keyboard.press('Enter');
    s = await drawn(6);
    check(s.titles.includes(T.h) && s.scene['dirty?'] && !/^#\/v\//.test(s.hash), `Enter on a topic outside: added to the view (a draft now, off its address: ${s.hash}; ${s.titles}; ${JSON.stringify(s.scene.parts)})`);

    // (8) Escape twice → Home
    await page.keyboard.press('Escape'); await sleep(150);
    check((await state()).scene !== null, 'one Escape: still the view (it says Escape again)');
    await page.keyboard.press('Escape');
    s = await drawn(9);
    check(s.scene === null && s.titles.length === 9 && s.back && !s.home, 'Escape twice: Home, the whole graph again — Back still leads to the draft');

    // (9) delete from the drop-down
    await page.click('.views-btn'); await page.waitForSelector('.views-menu .view-more');
    if (!(await page.$('.views-menu .view-del'))) await page.click('.views-menu .view-more');
    await page.waitForSelector('.views-menu .view-del');
    await page.click('.views-menu .view-del'); await sleep(600);
    check(JSON.parse(await (await app.op('views', { graph: DATA, owner: 'Вера' })).text()).length === 0 && !(await page.$('.views-menu .view-open')),
      'deleted: gone from the server and the drop-down');
    check(/Сохранённых видов пока нет/.test(await page.$eval('.views-none', (e) => e.textContent).catch(() => '')) &&
      /меню узла/.test(await page.$eval('.views-none .muted', (e) => e.textContent).catch(() => '')),
      'none left: «Сохранённых видов пока нет» and how to make one');
    await shot('views-none');
    await page.click('.views-btn');

    // (10) the node menu's last two: every node of its type, the graph's cycles
    const its = await menu(T.a, 'nm-type');
    check(its.some(([c, t]) => /nm-type/.test(c) && t === 'Все узлы типа «Service»') && its.some(([c, t]) => /nm-cycles/.test(c) && t === 'Найти циклы'),
      'the node menu offers «every node of its type» and «find cycles»: ' + JSON.stringify(its.slice(-2)));
    s = await drawn(7);
    check(s.scene.parts.slice(-1)[0].step === 'select' && s.scene.parts.slice(-1)[0].type === 'Service' && s.titles.length === 7,
      `«every node of its type» shows the seven services (${s.titles.length}; «${s.words}»)`);
    await menu(T.a, 'nm-cycles');
    s = await drawn(0);
    check(s.scene.parts.length === 1 && s.scene.parts[0].step === 'cycles' && s.note === 'Циклов нет' && !(await page.$('.vb-save')),
      `«find cycles» on a graph with none: the note «${s.note}», no Save for an empty scene`);
    await shot('views-no-cycles');
    await page.click('.vb-home'); await drawn(9);

    // (11) open, the drop-down lists the next graph's views when another graph opens
    await page.click('.views-btn'); await page.waitForSelector('.views-menu');

    // --- a big graph ---------------------------------------------------------------
    await page.evaluate((g) => loretile.store.switch_graph_BANG_(g), BIG);
    await sleep(300);
    await page.waitForSelector('.views-none', { timeout: 5000 }).catch(() => {});
    check(!!(await page.$('.views-none')) && !(await page.$('.views-menu .view-open')), 'still open after the graph switch, it lists that graph\'s views (none)');
    await page.waitForSelector('.views-dd.has-hubs .hubs', { timeout: 30000 }).catch(() => {});
    check(!!(await page.$('.views-dd.has-hubs .hubs')), 'a big graph: the most connected are the drop-down\'s last section');
    await page.click('.views-btn');
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 30, { timeout: 60000 });
    await sleep(1200);
    const hood = () => page.evaluate(() => { const h = loretile.ui.hood(loretile.store.kg()); return h && cljs.core.get(h, cljs.core.keyword('centre')); });
    const home = await hood();
    check(home && (await state()).scene === null, 'a big graph opens on its star system (Home)');

    // a neighbours scene: its topic's star system
    const hub = home;
    await page.evaluate((id) => loretile.scene.expand_BANG_(id, cljs.core.js__GT_clj({ limit: 40 }, cljs.core.keyword('keywordize-keys'), true)), hub);
    s = await drawn();
    const want = JSON.parse(await (await app.op('expand', { graph: BIG, id: hub, limit: 40 })).text()).scene.ids;
    check(s.scene.ids.join() === want.join() && s.nodes.length === want.length, `expand on a big graph: the server's ${want.length} topics, only them`);
    check(await page.$$eval('.ego-arc-label', (ls) => ls.length >= 1) && s.words.endsWith('соседи'), `drawn as a star system with arcs; the bar: «${s.words}»`);
    await shot('views-neighbours-big');
    await page.click('.vb-home'); s = await drawn();
    check(s.scene === null && await hood() === home, 'Home: the star system as it was');

    // the galaxy level: «save as view» in one shot
    const svg = await page.$eval('svg.graph', (e) => { const b = e.getBoundingClientRect(); return { x: b.x + b.width / 2, y: b.y + b.height / 2 }; });
    await page.mouse.move(svg.x, svg.y);
    for (let i = 0; i < 80 && !(await page.$('.gx-star')); i++) { await page.mouse.wheel({ deltaY: 300 }); await sleep(15); }
    await page.waitForSelector('.gx-star', { timeout: 20000 }).catch(() => {});
    await page.waitForSelector('.vb-save-galaxy', { timeout: 3000 }).catch(() => {});
    check(!!(await page.$('.vb-save-galaxy')), 'at a galaxy level the bar offers «Сохранить как вид»');
    // the save ends with the view opened at its address; the map's left panel is the same one through it
    await page.$eval('.map-left', (e) => { e.dataset.before = 'save'; });
    await page.click('.vb-save-galaxy'); await drawn(null, true);
    check(await page.$eval('.map-left', (e) => e.dataset.before === 'save'), 'the save opens the view with the map\'s left panel kept, not made again');
    const gv = JSON.parse(await (await app.op('views', { graph: BIG, owner: 'Вера' })).text());
    const gvs = gv.length ? await page.evaluate((r) => window.loretileStepsOf(r), gv[0].recipe) : [];
    check(gv.length === 1 && gvs.length === 1 && gvs[0].step === 'galaxy' && gvs[0].border === true && gvs[0].hub === home,
      'saved in one shot: galaxy {hub, border: true} — ' + JSON.stringify(gv[0] && gv[0].recipe));
    await page.click('.views-btn'); await page.waitForSelector('.views-menu .view-open');
    await page.click('.views-menu .view-open');
    s = await drawn(null, true);
    const gs = s.scene && s.scene.steps[0];
    check(s.hash === '#/v/' + gv[0].id && gs && gs.step === 'galaxy' && gs.shown >= 150 && gs.border.length >= 1 && s.nodes.length === s.scene.ids.length,
      `opened: the galaxy's ${gs && gs.shown} members and ${gs && gs.border.reduce((n, b) => n + b.ids.length, 0)} border topics, all drawn (${s.nodes.length})`);
    check(!(await page.$('.gx-star')) && !(await page.$('.levels')), 'a scene, not a level: no breadcrumb');
    // the drop-down it was opened from is still open: the first Escape is its own
    await page.keyboard.press('Escape'); await sleep(200);
    check(await page.$('.views-menu') === null && (await state()).scene !== null, 'Escape closes the drop-down first, the view stays');
    await page.keyboard.press('Escape'); await sleep(100); await page.keyboard.press('Escape');
    s = await drawn();
    check(s.scene === null && await hood() === home && !!(await page.$('.levels')), 'Escape twice: Home — the star system and its breadcrumb');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `VIEWS CHECK FAILED: ${failures}` : 'VIEWS CHECK OK');
  process.exit(failures ? 1 : 0);
})();
