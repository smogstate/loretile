// The big-graph map and the views UI in both colour themes (Settings' theme,
// `loretile-theme`): the universe, a galaxy, the star system with its hubs
// list, the breadcrumb and the notes, the view bar, the Views menu, the node
// menu, the path hint, the filter card and a typed node's fields (a map
// field's JSON tree among them). For each
// panel: in dark its background is no near-white; for each label: contrast
// against what is under it ≥ 4.5 (SVG text: its fill against the map).
// Usage: node test/dark-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there (<theme>-<state>.png).
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
const ONT = 'urn:test:dark:services', DATA = 'urn:test:dark:fleet', BIG = 'urn:loretile:graph:demo';

// galaxies-check's graph: 4 groups × 200 topics, dense inside, few links across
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

// in the page: what each selector's first match looks like — its background
// as composited over its ancestors', its text colour, their contrast
const LOOK = (sels) => {
  const rgba = (s) => {
    const m = s.match(/rgba?\(([^)]+)\)/) || s.match(/color\(srgb ([^)]+)\)/);
    if (!m) return null;
    const p = m[1].split(/[\s,/]+/).filter(Boolean).map(Number);
    const k = /color\(/.test(s) ? 255 : 1;
    return [p[0] * k, p[1] * k, p[2] * k, p.length > 3 ? p[3] : 1];
  };
  const over = (top, under) => top.slice(0, 3).map((c, i) => c * top[3] + under[i] * (1 - top[3]));
  const lum = ([r, g, b]) => { const f = (c) => { c /= 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b); };
  const ratio = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
  const bgOf = (el) => {
    const layers = [];
    for (let e = el; e && e.nodeType === 1; e = e.parentElement) {
      const cs = getComputedStyle(e);
      // SVG text sits on the map: the svg's own background (a rect or circle under it is not asked)
      const c = rgba(e instanceof SVGElement && e.tagName !== 'svg' ? 'rgba(0,0,0,0)' : cs.backgroundColor);
      if (c && c[3] > 0) layers.push(c);
      if (c && c[3] >= 1) break;
    }
    return layers.reverse().reduce((acc, c) => over(c, acc), [255, 255, 255]);
  };
  const out = {};
  for (const sel of sels) {
    const el = document.querySelector(sel);
    if (!el) { out[sel] = null; continue; }
    const cs = getComputedStyle(el);
    const bg = bgOf(el);
    const fg = rgba(el instanceof SVGElement ? cs.fill : cs.color);
    out[sel] = { bg: bg.map(Math.round), fg: fg && fg.slice(0, 3).map(Math.round), bgLum: lum(bg), contrast: fg ? ratio(over(fg, bg), bg) : null };
  }
  return out;
};

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: {
      env: { value: 'text', enum: ['dev', 'stage', 'prod'] }, replicas: { value: 'integer', min: 0 }, meta: { value: 'map' } } } }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] });
  const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', d: 'Дельта', e: 'Эпсилон' };
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: Object.keys(T).map((id, i) => ({ id, type: 'Service', title: T[id], properties: { env: ['dev', 'prod'][i % 2], replicas: i, ...(id === 'a' ? { meta: { name: 'ops', n: 3, on: true, gone: null } } : {}) } })),
    edges: [['a', 'b'], ['b', 'c'], ['c', 'd'], ['d', 'e'], ['a', 'c']].map(([from, to]) => ({ from, relation: 'calls', to })) })).stored, 'a typed graph of five services');
  // a conversation on Альфа: Борис (formatting, a mention of Вера), Вера's own reply, the assistant's answer
  const conv = (body) => app.op('conversations', { graph: DATA, ...body }).then((r) => r.json());
  const talk = await conv({ op: 'start', target: { kind: 'node', id: 'a' }, author: { id: 'a-boris', name: 'Борис' }, text: 'Привет' });
  await conv({ op: 'post', id: talk.id, author: { id: 'a-test', name: 'Вера' }, text: 'Да, **смотрю** — `код`' });
  await conv({ op: 'post', id: talk.id, author: { id: 'a-boris', name: 'Борис' }, mentions: ['a-test'], text: '@Вера **жирный**, `код` и https://example.com/x' });
  await conv({ op: 'post', id: talk.id, author: { id: 'a-test', name: 'Вера' }, ai: true, text: 'Альфа вызывает Бету и Гамму.' });
  const r = await (await app.append(BIG, bigGraph(), 0)).text();
  if (/:error/.test(r)) throw new Error('seeding: ' + r.slice(0, 300));

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    for (const theme of ['light', 'dark']) {
      const page = await browser.newPage();
      page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      page.on('dialog', (d) => d.accept());
      await page.setViewport({ width: 1280, height: 900 });
      await page.goto(app.base, { waitUntil: 'networkidle0' });
      await page.evaluate((d, o, b, theme) => {
        localStorage.clear(); localStorage.setItem('loretile-locale', 'ru'); localStorage.setItem('loretile-theme', theme);
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
        localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true} {:id "${b}" :title "Группы" :server? true}]`);
        localStorage.setItem('loretile-graph', `"${d}"`); sessionStorage.setItem('loretile-graph', `"${d}"`);
        localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
      }, DATA, ONT, BIG, theme);
      await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 5, { timeout: 30000 });
      await sleep(2000);
      check(await page.evaluate(() => document.documentElement.dataset.theme) === theme, `${theme}: the app wears data-theme="${theme}"`);
      const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${theme}-${name}.png` });
      // panels: no near-white background in dark; texts: readable on what is under them
      const judge = async (where, panels, texts) => {
        const look = await page.evaluate(LOOK, [...panels, ...texts]);
        for (const p of panels) {
          const l = look[p];
          if (!l) { check(false, `${theme} ${where}: ${p} is there`); continue; }
          if (theme === 'dark') check(l.bgLum < 0.3, `${theme} ${where}: ${p}'s background is dark (rgb ${l.bg})`);
        }
        for (const s of texts) {
          const l = look[s];
          if (!l) { check(false, `${theme} ${where}: ${s} is there`); continue; }
          check(l.contrast >= 4.5, `${theme} ${where}: ${s} reads (contrast ${l.contrast.toFixed(2)}, rgb ${l.fg} on ${l.bg})`);
        }
      };
      const nodeAt = (t) => page.evaluate((t) => { const n = [...document.querySelectorAll('svg.graph .node')].find((n) => n.querySelector(':scope > title').textContent === t); const b = n.querySelector('.node-body').getBoundingClientRect(); return { x: b.x + b.width / 2, y: b.y + b.height / 2 }; }, t);
      const menu = async (t) => {
        if (!(await page.$('svg.graph .node.selected'))) { const p = await nodeAt(t); await page.mouse.click(p.x, p.y); await sleep(250); }
        await page.click('.orbit-views .orbit-hit');
        await page.waitForSelector('.node-menu', { timeout: 3000 });
      };

      // the node menu
      await menu(T.a);
      await shot('node-menu');
      await judge('node menu', ['.node-menu'], ['.node-menu-t', '.node-menu button']);
      await page.click('.node-menu .nm-only'); await sleep(900);
      // the view bar, saved, the views drop-down
      await page.click('.vb-save'); await page.waitForSelector('.view-save input[name=title]');
      await shot('view-save');
      await judge('save form', ['.view-save'], ['.view-pinned-label']);
      await page.click('.view-save button[type=submit]'); await sleep(800);
      // the views drop-down: a row, its «⋯» opened
      await page.click('.views-btn'); await page.waitForSelector('.views-menu .view-open');
      await sleep(500); // the «Not reviewed (N)» count arrives and redraws the menu
      await page.evaluate(() => document.querySelector('.views-menu .view-more').click()); await page.waitForSelector('.views-menu .view-pin');
      await page.hover('.views-menu .view-open'); await sleep(100);
      await shot('views-menu');
      await judge('view bar', ['.view-bar', '.views-dd'], ['.vb-words', '.vb-btn', '.views-dd > summary', '.views-menu .view-open', '.views-menu .view-more', '.views-menu .view-pin', '.views-menu .view-rename']);
      await page.click('.views-btn'); await sleep(150);
      // the path hint
      await menu(T.a); await page.click('.node-menu .nm-path'); await sleep(300);
      await shot('path-hint');
      await judge('path hint', [], ['.path-hint']);
      await page.keyboard.press('Escape'); await sleep(200); await page.keyboard.press('Escape'); await sleep(200); await page.keyboard.press('Escape'); await sleep(800);
      // the filter card
      await page.click('.nav-filter'); await sleep(200);
      // the list of saved filters first; «By field ›» the field filter (a graph with saved filters)
      if (await page.$('.fx-by-field')) { await page.click('.fx-by-field'); await sleep(200); }
      await page.select('.filter-card .filter-key', 'env'); await sleep(300);
      await shot('filter');
      await judge('filter', ['.filter-card'], ['.filter-choices label']);
      await page.click('.nav-filter'); await sleep(200);
      // a typed node's fields
      await page.goto(app.base + '#/c/a', { waitUntil: 'networkidle0' }); await page.waitForSelector('.fields-form', { timeout: 5000 }).catch(() => {}); await sleep(500);
      await shot('fields');
      await judge('fields', ['.fields-form .field-input'], ['.fields-form .field-name']);
      // a map field's JSON tree: keys and values in their kind's colour, the badge, «+ добавить ключ»
      // (a node's value is folded until opened)
      await page.evaluate(() => document.querySelectorAll('.fields-form .json-fold[aria-expanded="false"]').forEach((b) => b.click())); await sleep(300);
      await judge('json tree', [], ['.fields-form .json-k', '.fields-form .json-v.str', '.fields-form .json-v.num', '.fields-form .json-v.bool',
        '.fields-form .json-v.nul', '.fields-form .json-badge', '.fields-form .json-add', '.fields-form .json-summary']);
      // a field's ⓘ tooltip (its rules in words) and the red line under an input that breaks them
      await page.hover('.fields-form .field-row:has(input[type=number]) .field-info'); await sleep(250);
      await shot('field-tip');
      await judge('field tooltip', ['.fields-form .field-tip.on'], ['.fields-form .field-tip.on .tip-base', '.fields-form .field-tip.on .tip-lim']);
      await page.mouse.move(2, 2);
      await page.$eval('.fields-form input[type=number]', (e) => { e.focus(); e.select(); }); await page.keyboard.type('-1'); await sleep(400);
      await shot('field-check');
      await judge('field check', [], ['.fields-form .field-why']);
      // a conversation as a messenger: own (accent), others' (neutral), the assistant's (its own indigo) bubbles
      await page.waitForSelector(`.gpopup .conv[data-id="${talk.id}"]`, { timeout: 10000 });
      await page.$eval(`.gpopup .conv[data-id="${talk.id}"]`, (c) => { if (!c.classList.contains('expanded')) c.querySelector('.conv-head').click(); });
      await page.waitForSelector('.gpopup .conv-msg.ai', { timeout: 5000 }).catch(() => {}); await sleep(300);
      await page.$eval('.gpopup .conv-thread', (e) => e.scrollIntoView());
      await shot('conversation');
      await judge('conversation', ['.conv-msg.own .conv-bubble', '.conv-msg.other .conv-bubble', '.conv-msg.ai .conv-bubble'],
        ['.conv-msg.own .conv-said', '.conv-msg.other .conv-said', '.conv-msg.ai .conv-said', '.conv-msg.other .conv-who', '.conv-msg.ai .conv-who',
          '.conv-when', '.conv-msg.other .conv-said code', '.conv-msg.other .conv-said a', '.conv-day span', '.conv-at.me']);
      const bubbles = await page.evaluate(LOOK, ['.conv-msg.own .conv-bubble', '.conv-msg.other .conv-bubble', '.conv-msg.ai .conv-bubble']);
      check(new Set(Object.values(bubbles).map((l) => l && l.bg.join())).size === 3, `${theme} conversation: own, others' and the assistant's bubbles each their own colour ${JSON.stringify(Object.values(bubbles).map((l) => l && l.bg))}`);
      // Home (loretile.home): a tile of bars and a list — labels, values, the bars themselves (≥ 3 against the tile)
      if (theme === 'light') {
        await page.evaluate(async (d) => {
          for (const [title, q] of [['Среды', 'MATCH (s:Service) RETURN s.env AS env, count(*) AS n'], ['Все сервисы', 'MATCH (s:Service) RETURN s ORDER BY s.title']])
            await fetch('api/home', { method: 'POST', headers: { 'content-type': 'application/edn' },
              body: `{:op "add" :author {:id "a-test" :name "Вера"} :tile {:kind "query" :title "${title}" :graph "${d}" :query "${q.replace(/"/g, '\\"')}"}}` });
        }, DATA);
      }
      await page.goto(app.base + '#/home', { waitUntil: 'networkidle0' });
      await page.waitForSelector('.tile-bar-svg rect', { timeout: 15000 }).catch(() => {});
      await page.waitForSelector('.tile-list .tile-type', { timeout: 15000 }).catch(() => {}); await sleep(300);
      await shot('home');
      await judge('home', ['.home-grid .tile'], ['.home-head h2', '.tile-title', '.tile-number', '.tile-bar-label', '.tile-bar-value', '.tile-list a', '.tile-list .tile-type', '.tile-list .tile-field']);
      const rect = (await page.evaluate(LOOK, ['.tile-bar-svg rect']))['.tile-bar-svg rect'];
      check(rect && rect.contrast >= 3, `${theme} home: a bar stands out from its tile (contrast ${rect && rect.contrast.toFixed(2)})`);
      await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(500);

      // a big graph: the star system, its hubs, the breadcrumb, the note
      await page.evaluate((g) => loretile.store.switch_graph_BANG_(g), BIG);
      await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 30, { timeout: 60000 });
      await page.waitForSelector('.ego-arc-label', { timeout: 10000 }).catch(() => {});
      await sleep(1200);
      // the most connected: the views drop-down's last section
      await page.click('.views-btn'); await page.waitForSelector('.views-dd .hubs summary');
      await sleep(500); // the «Not reviewed (N)» count arrives and redraws the menu
      await page.evaluate(() => document.querySelector('.hubs summary').click()); await sleep(200);
      await page.hover('.hubs li:nth-child(2) button'); await sleep(100);
      await shot('star-system');
      await judge('star system', ['.levels', '.views-dd', '.hood-note'],
        ['.levels .level-cur', '.levels button', '.levels .level-sep', '.hubs summary', '.hubs .hub-t', '.hubs .hub-n', '.hood-note', '.ego-arc-label', 'svg.graph .node-label']);
      const badge = await page.evaluate(() => {
        const t = document.querySelector('.hidden-badge text, .moons-badge text'); if (!t) return null;
        return [getComputedStyle(t).fill, getComputedStyle(t.parentElement.querySelector('rect')).fill];
      });
      if (badge) {
        const c = await page.evaluate(([f, b]) => {
          const p = (s) => s.match(/[\d.]+/g).slice(0, 3).map(Number);
          const lum = (rgb) => { const [r, g, b] = rgb.map((c) => { c /= 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
          const [x, y] = [lum(p(f)), lum(p(b))].sort((a, b) => b - a); return (x + 0.05) / (y + 0.05);
        }, badge);
        check(c >= 4.5, `${theme} star system: a «+N» badge reads (contrast ${c.toFixed(2)})`);
      }
      // the galaxy, then the universe — each on its own ground (where the map is, at a glance)
      const ground = () => page.$eval('svg.graph', (e) => getComputedStyle(e).backgroundColor);
      const grounds = { system: await ground() };
      const svg = await page.$eval('svg.graph', (e) => { const b = e.getBoundingClientRect(); return { x: b.x + b.width / 2, y: b.y + b.height / 2 }; });
      await page.mouse.move(svg.x, svg.y);
      for (let i = 0; i < 80 && !(await page.$('.gx-star')); i++) { await page.mouse.wheel({ deltaY: 300 }); await sleep(15); }
      await page.waitForSelector('.gx-nb', { timeout: 20000 }).catch(() => {}); await sleep(700);
      await shot('galaxy');
      await judge('galaxy', ['.levels', '.level-note'], ['.gx-star .gx-name', '.gx-nb .gx-name', '.gx-count', '.level-note', '.levels .level-cur']);
      grounds.galaxy = await ground();
      for (let i = 0; i < 80 && !(await page.$('.gx-disc:not(.gx-nb)')); i++) { await page.mouse.wheel({ deltaY: 300 }); await sleep(15); }
      await page.waitForSelector('.gx-disc:not(.gx-nb)', { timeout: 20000 }).catch(() => {}); await sleep(700);
      await shot('universe');
      await judge('universe', ['.levels', '.level-note'], ['.gx-name', '.gx-size', '.gx-here', '.level-note']);
      grounds.universe = await ground();
      check(new Set(Object.values(grounds)).size === 3 && await page.$('svg.graph.lvl-universe') && await page.$('.levels .lvl-dot.universe'),
        `${theme}: the star system, a galaxy and the universe each have their own ground, the breadcrumb a dot of each — ${JSON.stringify(grounds)}`);
      await page.close();
    }
    // no theme chosen: the system's dark is the dark tokens
    const page = await browser.newPage();
    await page.emulateMediaFeatures([{ name: 'prefers-color-scheme', value: 'dark' }]);
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => localStorage.removeItem('loretile-theme'));
    await page.reload({ waitUntil: 'networkidle0' });
    const tokens = await page.evaluate(() => { const cs = getComputedStyle(document.documentElement); return ['--bg', '--panel', '--hover'].map((k) => cs.getPropertyValue(k).trim()); });
    check(!(await page.evaluate(() => document.documentElement.dataset.theme)) && tokens[0] === '#171310' && /33,\s*28,\s*23/.test(tokens[1]) && /255/.test(tokens[2]),
      'no theme chosen, the system dark: the dark tokens (' + tokens.join(' ') + ')');
    await page.close();
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `DARK CHECK FAILED: ${failures}` : 'DARK CHECK OK');
  process.exit(failures ? 1 : 0);
})();
