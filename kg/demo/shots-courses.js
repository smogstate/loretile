// The guide's pictures and animations, all of them in one command:
//   node kg/demo/shots-courses.js [name …] [--locale ru,de,en]
//
// Starts the app as the checks do (test/lib/app.js: a free port, a fresh SQLite
// file, the shipped demos on; build a DEV public/ first — `npx shadow-cljs
// compile app`), one server per locale. The demos are the course's world: the
// read-only «Platform — production» and its ontology, and «Platform — practice»,
// a duplicate made at start (the course's own «in a duplicate»), where a scene
// writes. The big graph and the draft ontology come from shots-data.js.
//
// Each topic (SHOT below) gets a STILL — 1280×800, light theme, the control the
// topic is about ringed in the app's accent (`mark`; a first topic's also an
// arrow: «start here») — and may get an ANIMATION of the flow its worked example
// walks (≤ 8 s, a visible pointer and its taps; recorded by the page's
// screencast, put together by Pillow). Both are WebP: public/img/guide/<locale>/
// <name>.webp (animated WebP for the flows, its last frame <name>-still.webp
// for a reader who asks for less motion). kg/demo/shots.json keeps topic →
// {still, anim} and each file's words in ru/de/en (ALT); build_courses.py puts
// the still on the topic's explanation and the animation on its worked example
// (`:media-ref`, `:media-alt`, `:media-still`), and is rerun at the end. No
// name given = every still and animation.
//
// The images are committed (make bundle copies public/img): rerun this after a
// UI change, then commit public/img/guide, shots.json and the guide's logs; a
// shipped log whose text changed is replaced on an existing server at its next
// start (demos/seed!). SHOTS_KEEP=<dir> keeps the raw screenshots to look at.
const { execFileSync } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');
const ROOT = path.resolve(__dirname, '../..');
const puppeteer = require(path.join(ROOT, 'node_modules/puppeteer-core'));
const { startApp } = require(path.join(ROOT, 'test/lib/app'));
const { fakeModel } = require(path.join(ROOT, 'test/lib/fake-model'));
const d = require('./shots-data');
const D = { ru: d.at('ru'), de: d.at('de'), en: d.at('en') };

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const args = process.argv.slice(2);
const li = args.indexOf('--locale');
const LOCALES = li >= 0 ? args.splice(li, 2)[1].split(',') : ['ru', 'de', 'en'];
const IMG = path.join(ROOT, 'public/img/guide');
// SHOTS_KEEP=<dir>: the raw screenshots (and a failed mark's page) kept there, to look at
const KEEP = process.env.SHOTS_KEEP;
const TMP = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-shots-'));
const PROD = 'urn:loretile:demo:platform', MODEL = 'urn:loretile:demo:platform-model', GUIDE = 'urn:loretile:demo:guide';
const PRACTICE = 'urn:acme:platform:practice';
const L = (ru, de, en) => ({ ru, de, en });
const PRACTICE_T = L('Платформа — учебная', 'Plattform — Übung', 'Platform — practice');
const enc = encodeURIComponent;

// one page in `loc`; `hash` the route (#/g/<urn>… opens a graph); `script`: the fake model's replies in turn
async function open(c, hash, { script = null, wait = true } = {}) {
  const page = await c.browser.newPage();
  page.on('pageerror', (e) => console.log('  PAGE ERROR', e.message));
  page.setDefaultNavigationTimeout(120000);
  await page.setViewport({ width: 1280, height: 800, deviceScaleFactor: 1 });
  await page.evaluateOnNewDocument(fakeModel);
  await page.evaluateOnNewDocument((script) => {
    const orig = window.fetch.bind(window);
    window.__script = script || [{ concepts: [], note: 'ok' }];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
        return window.__llm.respond(JSON.parse(opts.body), reply);
      }
      return orig(url, opts);
    };
  }, script);
  await page.goto(c.base, { waitUntil: 'load' });
  await page.evaluate((loc) => {
    localStorage.clear(); sessionStorage.clear();
    localStorage.setItem('loretile-locale', loc); localStorage.setItem('loretile-theme', 'light');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    localStorage.setItem('loretile-author', '{:id "a-docs" :name "Alex"}');
  }, c.loc);
  await page.reload({ waitUntil: 'load' });
  // the app settles on its first route (a first visit: the Graphs view), then the hash
  // changes — never a reload after it: a reload on a deep link lands on «#/»
  await page.waitForFunction(() => window.loretile && loretile.store, { timeout: 60000, polling: 100 });
  await sleep(1500);
  await page.goto(c.base + (hash || '#/graphs'), { waitUntil: 'load' });
  const gid = /^#\/g\/([^/]+)/.exec(hash || '');
  if (wait && gid) {
    const want = decodeURIComponent(gid[1]);
    for (let i = 0; ; i++) {
      const ok = await page.waitForFunction((g) => cljs.core.deref(loretile.store.current) === g && !loretile.store.loading_QMARK_(),
        { timeout: 20000, polling: 100 }, want).then(() => true, () => false);
      if (ok) break;
      if (i === 2) throw new Error('the graph did not open: ' + want + ' at ' + await page.evaluate(() => location.hash));
      await page.evaluate((h) => { location.hash = h; }, hash);
    }
  }
  await sleep(1800);
  return page;
}
const G = (gid, rest = '') => `#/g/${enc(gid)}${rest ? '/' + rest : ''}`;
const map = (c, gid = PROD, o) => open(c, G(gid), o).then(async (p) => { await sleep(1500); return p; });
const node = (c, gid, id, o) => open(c, G(gid, 'c/' + enc(id)), o).then(async (p) => { await sleep(1200); return p; });

// the centre of the map node titled `title`
const nodeAt = (page, title) => page.evaluate((title) => {
  const g = [...document.querySelectorAll('svg.graph .node')].find((n) => n.textContent.trim().startsWith(title));
  if (!g) return null;
  const b = (g.querySelector('circle') || g).getBoundingClientRect();
  return [b.x + b.width / 2, b.y + b.height / 2];
}, title);
const nameOf = (c, id) => D[c.loc].name[id];
const scrollSel = (page, sel, block = 'start') => page.evaluate((sel, block) => {
  const e = document.querySelector(sel); if (e) e.scrollIntoView({ block }); return !!e;
}, sel, block);
// the first element matching `sel` whose text matches `re` (or any), clicked in the page
const clickText = (page, sel, re) => page.evaluate((sel, src) => {
  const e = [...document.querySelectorAll(sel)].find((x) => !src || new RegExp(src, 'i').test(x.textContent));
  if (e) e.click(); return !!e;
}, sel, re ? re.source : null);
const step = (page, edn) => page.evaluate((s) => window.loretileSceneStep(s), edn);

// --- the mark: a ring (and an arrow) in the app's accent, drawn over the page ---------------
// `target`: a selector (its first match — `{text}` narrows it to one whose text matches),
// a box {x y width height}, or [x, y, r] a circle round a point
async function mark(page, target, { arrow = false, pad = 6, text = null, all = false, dir = null, last = false, from = 0 } = {}) {
  const ok = await page.evaluate((target, arrow, pad, text, all, dir, last, from) => {
    const boxes = [];
    if (typeof target === 'string') {
      const es = [...document.querySelectorAll(target)].filter((e) => {
        const b = e.getBoundingClientRect(); return b.width && b.height && (!text || new RegExp(text, 'i').test(e.textContent));
      });
      // the part of it on screen: cut by every scrolling ancestor (a long list in the popup)
      const seen = (e) => {
        let { left: x0, top: y0, right: x1, bottom: y1 } = e.getBoundingClientRect();
        for (let a = e.parentElement; a; a = a.parentElement) {
          if (!/auto|scroll|hidden/.test(getComputedStyle(a).overflowY)) continue;
          const r = a.getBoundingClientRect();
          x0 = Math.max(x0, r.left); y0 = Math.max(y0, r.top); x1 = Math.min(x1, r.right); y1 = Math.min(y1, r.bottom);
        }
        return { x: x0, y: y0, width: Math.max(0, x1 - x0), height: Math.max(0, y1 - y0) };
      };
      const pick = last ? es.slice(-1) : all ? es.slice(from) : es.slice(from, from + 1);
      for (const e of pick) boxes.push(seen(e));
    } else if (Array.isArray(target)) {
      const [x, y, r] = target; boxes.push({ x: x - r, y: y - r, width: 2 * r, height: 2 * r, round: true });
    } else boxes.push(target);
    if (!boxes.length) return false;
    const acc = getComputedStyle(document.documentElement).getPropertyValue('--accent').trim() || '#7a5c3e';
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('class', 'shot-mark');
    svg.setAttribute('style', 'position:fixed;inset:0;width:100vw;height:100vh;z-index:2147483646;pointer-events:none;overflow:visible');
    const W = innerWidth, H = innerHeight;
    let html = `<defs><marker id="shot-head" viewBox="0 0 10 10" refX="7" refY="5" markerWidth="4" markerHeight="4" orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10 z" fill="${acc}"/></marker></defs>`;
    for (const b0 of boxes) {
      const b = { x: Math.max(3, b0.x - pad), y: Math.max(3, b0.y - pad) };
      b.w = Math.min(W - 3, b0.x + b0.width + pad) - b.x; b.h = Math.min(H - 3, b0.y + b0.height + pad) - b.y;
      const rx = b0.round ? Math.min(b.w, b.h) / 2 : 10;
      html += `<rect x="${b.x}" y="${b.y}" width="${b.w}" height="${b.h}" rx="${rx}" fill="none" stroke="${acc}" stroke-opacity=".22" stroke-width="11"/>`
        + `<rect x="${b.x}" y="${b.y}" width="${b.w}" height="${b.h}" rx="${rx}" fill="none" stroke="${acc}" stroke-width="3.5"/>`;
      if (arrow) {
        // from the page's middle side towards the ring: ends just outside it
        const cx = b.x + b.w / 2, cy = b.y + b.h / 2;
        let [dx, dy] = dir || [W / 2 - cx, H / 2 - cy]; const n = Math.hypot(dx, dy) || 1; dx /= n; dy /= n;
        if (Math.abs(dx) < 0.2 && Math.abs(dy) < 0.2) { dx = -0.7; dy = 0.7; }
        const t = Math.min(dx ? (b.w / 2) / Math.abs(dx) : 1e9, dy ? (b.h / 2) / Math.abs(dy) : 1e9);
        const ex = cx + dx * (t + 10), ey = cy + dy * (t + 10);
        const sx = Math.min(W - 10, Math.max(10, ex + dx * 130)), sy = Math.min(H - 10, Math.max(10, ey + dy * 130));
        html += `<line x1="${sx}" y1="${sy}" x2="${ex}" y2="${ey}" stroke="#fff" stroke-width="10" stroke-linecap="round"/>`
          + `<line x1="${sx}" y1="${sy}" x2="${ex}" y2="${ey}" stroke="${acc}" stroke-width="6" stroke-linecap="round" marker-end="url(#shot-head)"/>`;
      }
    }
    svg.innerHTML = html;
    document.body.appendChild(svg);
    return true;
  }, target, arrow, pad, text, all, dir, last, from);
  if (!ok && KEEP) await page.screenshot({ path: path.join(KEEP, `fail-${Date.now()}.png`) });
  if (!ok) throw new Error('nothing to mark: ' + JSON.stringify(target) + (text ? ' ' + text : ''));
  return page;
}

// --- the pointer of an animation: an arrow that follows the mouse, a ring at each tap --------
async function pointer(page) {
  await page.evaluate(() => {
    const acc = getComputedStyle(document.documentElement).getPropertyValue('--accent').trim() || '#7a5c3e';
    const cur = document.createElement('div');
    cur.setAttribute('style', 'position:fixed;left:0;top:0;width:26px;height:26px;z-index:2147483647;pointer-events:none;transform:translate(640px,420px)');
    cur.innerHTML = '<svg width="26" height="26" viewBox="0 0 26 26"><path d="M3 2 L3 21 L8 16.5 L11.5 24 L15 22.5 L11.5 15 L18 15 Z" fill="#1d1a16" stroke="#fff" stroke-width="1.6" stroke-linejoin="round"/></svg>';
    document.body.appendChild(cur);
    const at = (e) => { cur.style.transform = `translate(${e.clientX - 3}px,${e.clientY - 2}px)`; };
    window.addEventListener('pointermove', at, true); window.addEventListener('mousemove', at, true);
    window.addEventListener('pointerdown', (e) => {
      const r = document.createElement('div');
      r.setAttribute('style', `position:fixed;left:${e.clientX - 22}px;top:${e.clientY - 22}px;width:44px;height:44px;border-radius:50%;`
        + `border:3px solid ${acc};background:${acc}33;z-index:2147483646;pointer-events:none;transition:transform .45s ease-out,opacity .45s ease-out;transform:scale(.4);opacity:1`);
      document.body.appendChild(r);
      requestAnimationFrame(() => requestAnimationFrame(() => { r.style.transform = 'scale(1.25)'; r.style.opacity = '0'; }));
      setTimeout(() => r.remove(), 700);
    }, true);
  });
  page.__at = [640, 420];
}
async function moveTo(page, x, y) {
  const [x0, y0] = page.__at || [640, 420];
  const steps = Math.max(8, Math.round(Math.hypot(x - x0, y - y0) / 28));
  await page.mouse.move(x, y, { steps }); page.__at = [x, y];
}
async function tap(page, x, y, opts) { await moveTo(page, x, y); await sleep(180); await page.mouse.click(x, y, opts); await sleep(250); }
// the centre of the first element matching `sel` (whose text matches `re`)
const centre = (page, sel, re) => page.evaluate((sel, src) => {
  const e = [...document.querySelectorAll(sel)].find((x) => { const b = x.getBoundingClientRect(); return b.width && (!src || new RegExp(src, 'i').test(x.textContent)); });
  if (!e) return null; e.scrollIntoView({ block: 'nearest' }); const b = e.getBoundingClientRect(); return [b.x + b.width / 2, b.y + b.height / 2];
}, sel, re ? re.source : null);
async function tapSel(page, sel, re) {
  const at = await centre(page, sel, re);
  if (!at && KEEP) await page.screenshot({ path: path.join(KEEP, `fail-tap-${Date.now()}.png`) });
  if (!at) throw new Error('nothing to tap: ' + sel + (re ? ' ' + re : ''));
  await tap(page, ...at);
}
const typeSlow = (page, text) => page.keyboard.type(text, { delay: 55 });

// --- STILLS: name → async (ctx) → the page to shoot (marked), or [page, clip] -------------
const VIEWS = {
  ru: [['Цепочка оплаты', 'Как оформление заказа доходит до уведомлений?'], ['Всё, чем владеет команда платежей', null]],
  de: [['Zahlungskette', 'Wie erreicht der Checkout die Benachrichtigungen?'], ['Alles, was dem Payments-Team gehört', null]],
  en: [['Payment chain', 'How does the checkout reach notifications?'], ['Everything the payments team owns', null]],
};
const saveViews = (c) => Promise.all(VIEWS[c.loc].map(([title, prompt], i) => c.op('view-save', { graph: PRACTICE, view: { owner: 'Alex',
  id: `v-${i}-${c.loc}`, title, prompt, pinned: !i,
  recipe: i ? [{ step: 'expand', id: 'team-payments', depth: 1 }]
    : [{ step: 'path', from: 'checkout-api', to: 'notification-service', relation: 'calls', 'max-paths': 4 }] } })));
// a query's view, its editor open with the text
async function queryScene(c, text, { run = true } = {}) {
  const p = await map(c, PROD);
  await p.click('.views-dd summary'); await sleep(700);
  await p.click('.views-dd .view-new-query'); await sleep(800);
  await p.evaluate(() => { document.querySelector('.views-dd').open = false; });
  await p.evaluate(() => { const t = document.querySelector('.query-panel textarea'); t.focus(); t.select(); });
  await p.keyboard.press('Backspace');
  await p.keyboard.type(text);
  await sleep(700);
  if (run) { await p.click('.query-panel .query-run').catch(() => {}); await sleep(3000); }
  return p;
}
const Q = {
  nodes: 'MATCH (s:Service) RETURN s',
  where: 'MATCH (s:Service) WHERE s.tier = "critical" AND s.language = "go" RETURN s',
  links: 'MATCH (s:Service)-[:core/owned-by]->(t:Team {id: "team-payments"}) RETURN s, t',
  direction: 'MATCH (x:Service)-[:calls]->(p:Service {id: "payment-service"}) RETURN x, p',
  steps: 'MATCH (c:Service {id: "checkout-api"})-[:calls*1..3]->(t) RETURN c, t',
  missing: 'MATCH (s:Service) WHERE NOT EXISTS { (s)-[:core/owned-by]->(:Team) } RETURN s',
  count: 'MATCH (s:Service) RETURN s.tier AS tier, count(*) AS n ORDER BY n DESC',
  parts: 'MATCH (s:Service) WHERE s.tier = "critical" RETURN s\nUNION MATCH (q:Queue) RETURN q\nEXCEPT MATCH (n) WHERE n.id IN ["edge-gateway"] RETURN n',
  help: 'MATCH (s:Servise) WHERE s.tier = critical RETURN s',
};
const SCENES = {
  // where to start: the Graphs view, an arrow at the example to open
  'start-graphs': async (c) => {
    const p = await open(c, '#/graphs'); await sleep(800);
    return mark(p, '.graph-list .entity-row .entity-title', { text: D[c.loc].title(d.DATA), arrow: true, dir: [-1, -0.25] });
  },
  // where to start for IT: a fresh server's first screen, the arrow at the first graph's name
  'first-visit': async (c) => {
    const p = await open(c, '#/graphs');
    await p.waitForSelector('.new-graph-title', { timeout: 20000 });
    return mark(p, '.new-graph-title', { arrow: true });
  },
  'palette': async (c) => {
    const p = await map(c, PROD);
    await p.keyboard.down('Control'); await p.keyboard.press('k'); await p.keyboard.up('Control'); await sleep(400);
    await p.keyboard.type({ ru: 'главн', de: 'haupt', en: 'ledger' }[c.loc]); await sleep(900);
    return mark(p, '.cmd-palette');
  },
  'selected': async (c) => {
    const p = await map(c, PRACTICE);
    const at = await nodeAt(p, nameOf(c, 'payment-service')); if (at) { await p.mouse.click(...at); await sleep(900); }
    return mark(p, '.rail .nav-add', { arrow: true });
  },
  'make-own': async (c) => { const p = await map(c, PROD); return mark(p, '.original-note .duplicate-open', { arrow: true }); },
  'ontology-map': async (c) => { const p = await map(c, MODEL); return mark(p, 'svg.graph .node', { text: '^' + typeTitle(c, 'Service') }); },
  // Service implements Operated, Operated extends Owned: the chain ringed
  'onto-chain': async (c) => {
    const p = await map(c, MODEL);
    const ts = await p.evaluate((ids) => ids.map((id) => {
      const n = cljs.core.get(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts')), id);
      return n ? cljs.core.get(n, cljs.core.keyword('title')) : id;
    }), ['Service', 'Operated', 'core/Owned']);
    return mark(p, 'svg.graph .node', { text: '^(' + ts.join('|') + ')', all: true });
  },
  // a team's links, grouped: «Owns ← 8» opened (the relation's inverse words)
  'popup-links': async (c) => {
    const p = await node(c, PROD, 'team-payments');
    await p.click('.rel-group-head').catch(() => {}); await sleep(700);
    await scrollSel(p, '.rel-groups', 'start'); await sleep(500); return mark(p, '.rel-groups');
  },
  'popup-fields': async (c) => { const p = await node(c, PROD, 'payment-service'); return mark(p, '.node-props'); },
  'onto-service-tree': async (c) => { const p = await node(c, MODEL, 'Service'); await scrollSel(p, '.decl-tree', 'start'); await sleep(500); return mark(p, '.decl-tree'); },
  // an interface: its badge in the window, its node on the map (dashed)
  'onto-operated': async (c) => {
    const p = await node(c, MODEL, 'Operated');
    return mark(p, '.panel *', { text: '^\\s*(Interface|Schnittstelle|Интерфейс)\\s*$' });
  },
  'popup-info': async (c) => {
    const p = await node(c, PRACTICE, 'payment-service');
    await p.evaluate(() => { const r = document.querySelector('.node-props .field-name[data-field="slo"]'); if (r) r.scrollIntoView({ block: 'center' }); });
    await sleep(600);
    await p.evaluate(() => { const r = document.querySelector('.node-props .field-name[data-field="slo"]'); const b = r && r.closest('.field-head').querySelector('.field-info'); if (b) b.focus(); });
    await sleep(600);
    return mark(p, '.field-tip.on');
  },
  'onto-model-check': async (c) => {
    await c.seedDraft();
    const p = await open(c, G(d.DRAFT));
    await p.goto(c.base + '#/ontology', { waitUntil: 'load' }); await sleep(1500);
    await scrollSel(p, '.model-check', 'center'); await sleep(500);
    return mark(p, '.model-check');
  },
  'rebind': async (c) => {
    const p = await open(c, G(PRACTICE)); await p.goto(c.base + '#/ontology', { waitUntil: 'load' }); await sleep(1500);
    await scrollSel(p, 'section.rebind', 'center'); await sleep(400);
    return mark(p, '.rebind-open, section.rebind');
  },
  'includes': async (c) => {
    const p = await open(c, G(MODEL)); await p.goto(c.base + '#/ontology', { waitUntil: 'load' }); await sleep(1500);
    await scrollSel(p, 'section.includes', 'center'); await sleep(400);
    return mark(p, 'section.includes');
  },
  'expand': async (c) => {
    const p = await map(c, PROD);
    await step(p, '{:step "show" :ids ["payment-service"]}'); await sleep(1500);
    await step(p, '{:step "expand" :id "payment-service" :relation "calls"}'); await sleep(3000);
    return mark(p, '.view-bar');
  },
  'filter-panel': async (c) => {
    const p = await map(c, PROD);
    await p.click('.nav-filter'); await sleep(900);
    return mark(p, '.filter-card');
  },
  'views-dd': async (c) => {
    await saveViews(c);
    const p = await map(c, PRACTICE);
    await p.click('.views-dd summary'); await sleep(1000);
    return mark(p, '.views-dd .view-row', { text: VIEWS[c.loc][1][0] });
  },
  'home': async (c) => {
    const p = await open(c, '#/home'); await sleep(2500);
    // the two tiles a query made: a number and a bar chart
    return mark(p, '.tile', { all: true, from: 3 });
  },
  'big-star': async (c) => {
    await c.seedBig(); const p = await open(c, G(d.BIG));
    await p.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 10, { timeout: 120000 });
    await sleep(3000); return mark(p, 'nav.levels');
  },
  'asof': async (c) => {
    const p = await map(c, PROD); await p.click('.nav-asof').catch(() => {}); await sleep(800);
    return mark(p, '.asof-pop, .asof-wrap');
  },
  'conversations': async (c) => {
    const p = await node(c, PRACTICE, 'fraud-scoring');
    // the animation (run just before) started it; alone, this starts it
    if (!(await p.$('.conv-head'))) await startConversation(p, c, false);
    await scrollSel(p, '.conv-head', 'start'); await sleep(300);
    if (!(await p.$('.conv-msg'))) { await p.click('.conv-head').catch(() => {}); await sleep(800); }
    await scrollSel(p, '.conv-head', 'start'); await sleep(500);
    // the conversation as a whole: its heading and its thread
    await p.evaluate(() => document.querySelector('.conv-head').parentElement.classList.add('shot-target'));
    return mark(p, '.shot-target');
  },
  'intake': async (c) => {
    const reply = { concepts: [
      { id: 'refunds-service', title: L('Сервис возвратов', 'Erstattungsdienst', 'Refunds service')[c.loc], definition: L('Проводит возвраты платежей.', 'Führt Zahlungserstattungen durch.', 'Carries out payment refunds.')[c.loc], type: 'Service' }], note: 'ok' };
    const p = await open(c, G(PRACTICE), { script: [reply, { edges: [] }] });
    await p.goto(c.base + '#/chat', { waitUntil: 'load' }); await sleep(800);
    const f = path.join(TMP, { ru: 'заметка.md', de: 'notiz.md', en: 'note.md' }[c.loc]);
    fs.writeFileSync(f, L('Сервис возвратов пишет в базу платежей, им владеет команда платежей.\n',
      'Der Erstattungsdienst schreibt in die Zahlungsdatenbank und gehört dem Payments-Team.\n',
      'The refunds service writes to the payments database and is owned by the payments team.\n')[c.loc]);
    const input = await p.$('.composer input[type=file]');
    if (input) { await input.uploadFile(f); await sleep(1500); await p.click('.composer button.primary').catch(() => {}); await sleep(2500); }
    // the file card asks what to do: «Add its content to this graph» (the default) → Continue
    await clickText(p, '.card button.primary, .card button', /^(Continue|Weiter|Продолжить)/); await sleep(5000);
    return mark(p, '.card', { last: true });
  },
  'talk': async (c) => {
    const p = await askPage(c); await p.type('.composer textarea', ASK[c.loc]);
    await p.click('.composer button.primary'); await sleep(4500);
    return mark(p, '.msgs .msg-llm', { last: true });
  },
  'settings': async (c) => {
    const p = await open(c, G(PROD)); await p.goto(c.base + '#/settings', { waitUntil: 'load' }); await sleep(1500);
    await scrollSel(p, '.budget, section.budget', 'center'); await sleep(400);
    return mark(p, '.budget, section.budget');
  },
  // the queries course
  'query-start': async (c) => {
    const p = await map(c, PROD);
    await step(p, '{:step "show" :ids ["payment-service"]}'); await sleep(1200);
    await step(p, '{:step "expand" :id "payment-service"}'); await sleep(2500);
    return mark(p, '.view-bar .vb-query', { arrow: true });
  },
  ...Object.fromEntries(Object.entries(Q).map(([k, text]) => ['query-' + k, async (c) => {
    const p = await queryScene(c, text, { run: k !== 'help' });
    return mark(p, k === 'count' ? '.query-table-wrap' : '.query-panel');
  }])),
  'query-filter': async (c) => {
    const p = await map(c, PROD);
    await p.click('.nav-filter'); await sleep(900);
    await clickText(p, '.fx-item .fx-pick', /tier = "critical"/); await sleep(600);
    if (await p.$('.filter-card')) await p.click('.nav-filter');
    await sleep(2000);
    return mark(p, '.nav-filter', { arrow: true });
  },
};
// a node's window → «Start a conversation», a message, Send (`slow`: as a person types, the pointer moving)
async function startConversation(p, c, slow) {
  await scrollSel(p, '.conv-start-btn', 'center'); await sleep(400);
  if (slow) await tapSel(p, '.conv-start-btn'); else await p.click('.conv-start-btn');
  await sleep(500);
  const text = L('Разве скоринг не критичный? Его вызывает Платёжный сервис.', 'Ist die Betrugsbewertung nicht kritisch? Der Zahlungsdienst ruft sie auf.',
    'Shouldn\'t fraud scoring be critical? Payment service calls it.')[c.loc];
  await p.focus('.conv-text');
  if (slow) await typeSlow(p, text); else await p.keyboard.type(text);
  await sleep(300);
  if (slow) await tapSel(p, '.conv-send'); else await p.click('.conv-send');
  await sleep(2200);
  // a first message asks who is writing: a name, once
  if (await p.$('.conv-name-input')) {
    await p.type('.conv-name-input', 'Alex'); await p.click('.conv-name-save'); await sleep(1500);
    if (await p.$('.conv-send')) { await p.click('.conv-send').catch(() => {}); await sleep(1500); }
  }
}
const typeTitle = (c, id) => (D[c.loc].ontology.nodes.find((n) => n.id === id) || { title: id }).title;
const ASK = L('Что пишет в «Базу платежей»?', 'Was schreibt in die Zahlungsdatenbank?', 'What writes to the payments database?');
const askPage = (c) => {
  const n = D[c.loc].name;
  const script = [{ tools: [{ name: 'search-nodes', args: { query: n['payments-db'] || 'payments' } }] },
    { concepts: [], note: L(`В «${n['payments-db']}» пишут «${n['payment-service']}» и «${n['ledger-service']}». Показать их на карте?`,
      `In «${n['payments-db']}» schreiben «${n['payment-service']}» und «${n['ledger-service']}». Auf der Karte zeigen?`,
      `“${n['payment-service']}” and “${n['ledger-service']}” write to “${n['payments-db']}”. Show them on the map?`)[c.loc] }];
  return open(c, G(PROD), { script }).then(async (p) => { await p.goto(c.base + '#/chat', { waitUntil: 'load' }); await sleep(1000); return p; });
};

// --- ANIMATIONS: name → { open: ctx → page, act: (page, ctx) → … } — recorded from open's end --
const ANIMS = {
  // Graphs view → the example → Ctrl+K → the node: the map flies there, the halo
  'anim-open-find': {
    open: (c) => open(c, '#/graphs'),
    act: async (p, c) => {
      await sleep(500);
      await tapSel(p, '.graph-list .entity-row .entity-title', new RegExp(D[c.loc].title(d.DATA)));
      await sleep(2600);
      await p.keyboard.down('Control'); await p.keyboard.press('k'); await p.keyboard.up('Control'); await sleep(400);
      await typeSlow(p, { ru: 'главн', de: 'haupt', en: 'ledger' }[c.loc]); await sleep(600);
      await p.keyboard.press('Enter'); await sleep(2600);
    },
  },
  // the rail's «+», a type and a name; its required link «owned by» picked in the same form; Add
  'anim-add-link': {
    open: (c) => map(c, PRACTICE),
    act: async (p, c) => {
      await tapSel(p, '.rail .nav-add'); await sleep(400);
      await p.select('select.node-type', 'Queue'); await sleep(400);
      await tapSel(p, '.modal input:not(.picker-input), input:not(.picker-input):not([type=checkbox]):not([type=radio]):not([type=file])');
      await p.keyboard.type(L('События возвратов', 'Erstattungsereignisse', 'Refund events')[c.loc], { delay: 30 });
      await tapSel(p, 'input.picker-input');
      await p.keyboard.type(nameOf(c, 'team-payments').slice(0, 4), { delay: 40 }); await sleep(700);
      await tapSel(p, '.picker-opt', new RegExp(nameOf(c, 'team-payments'))); await sleep(300);
      await tapSel(p, 'button.primary', /\S/); await sleep(1500);
      // the new node's window: «owned by» the team
      const at = await nodeAt(p, L('События возвратов', 'Erstattungsereignisse', 'Refund events')[c.loc]);
      if (at) { await tap(p, ...at); await sleep(1600); }
    },
  },
  // the filter button, a saved filter on, then off
  'anim-filter': {
    open: (c) => map(c, PROD),
    act: async (p) => {
      // on: the map keeps only what the filter names (the card closed to see it) …
      await tapSel(p, '.nav-filter'); await sleep(600);
      await tapSel(p, '.fx-item .fx-pick', /tier = "critical"/); await sleep(500);
      if (await p.$('.filter-card')) await tapSel(p, '.nav-filter');
      await sleep(1800);
      // … and off again
      await tapSel(p, '.nav-filter'); await sleep(500);
      await tapSel(p, '.fx-item .fx-pick', /tier = "critical"/); await sleep(400);
      if (await p.$('.filter-card')) await tapSel(p, '.nav-filter');
      await sleep(1500);
    },
  },
  // a question typed, the answer
  'anim-ask': {
    open: (c) => askPage(c),
    act: async (p, c) => {
      await tapSel(p, '.composer textarea'); await typeSlow(p, ASK[c.loc]); await sleep(300);
      await tapSel(p, '.composer button.primary'); await sleep(3500);
    },
  },
  // a node's window → «Start a conversation», a message, Send
  'anim-discuss': {
    open: (c) => node(c, PRACTICE, 'fraud-scoring'),
    act: async (p, c) => {
      await startConversation(p, c, true);
      // the conversation, open under the node's links
      await scrollSel(p, '.conv-head', 'center'); await sleep(300);
      if (!(await p.$('.conv-msg'))) { await tapSel(p, '.conv-head'); await sleep(600); }
      await scrollSel(p, '.conv-head', 'start'); await sleep(1200);
    },
  },
  // the example's «Make my own graph…», a name, Create: the duplicate opens, writable
  'anim-duplicate': {
    open: (c) => map(c, PROD),
    act: async (p, c) => {
      await tapSel(p, '.original-note .duplicate-open'); await sleep(600);
      await p.$eval('.duplicate-form .duplicate-name', (e) => e.select());
      await typeSlow(p, L('Моя платформа', 'Meine Plattform', 'My platform')[c.loc]); await sleep(300);
      await tapSel(p, '.duplicate-form .duplicate-go'); await sleep(2400);
      // your own graph: the rail's «+» is there now
      const plus = await centre(p, '.rail .nav-add'); if (plus) { await moveTo(p, plus[0] - 4, plus[1] + 2); await sleep(1200); }
    },
  },
  // Views → New view from a query… → the text → Show
  'anim-query': {
    open: (c) => map(c, PROD),
    act: async (p) => {
      await tapSel(p, '.views-dd summary'); await sleep(500);
      await tapSel(p, '.views-dd .view-new-query'); await sleep(700);
      await p.evaluate(() => { document.querySelector('.views-dd').open = false; });
      await p.evaluate(() => { const t = document.querySelector('.query-panel textarea'); t.focus(); t.select(); });
      await p.keyboard.press('Backspace');
      await typeSlow(p, Q.nodes); await sleep(400);
      await tapSel(p, '.query-panel .query-run'); await sleep(2600);
    },
  },
};

// each picture's words (its `:media-alt`, in the object's locale): what it shows and what is ringed
const ALT = {
  'start-graphs': L('Страница «Графы»: стрелка указывает на пример «Платформа — продакшен» — откройте его первым.', 'Die Seite «Graphen»: ein Pfeil zeigt auf das Beispiel «Plattform — Produktion» — öffnen Sie es zuerst.', 'The Graphs page: an arrow points at the example “Platform — production” — open it first.'),
  'first-visit': L('Первый экран нового сервера: стрелка указывает на поле названия первого графа.', 'Der erste Bildschirm eines neuen Servers: ein Pfeil zeigt auf das Namensfeld des ersten Graphen.', 'A new server\'s first screen: an arrow points at the name field of the first graph.'),
  'palette': L('Поиск по Ctrl+K поверх карты: набрано начало названия, найден «Сервис главной книги».', 'Die Suche mit Strg+K über der Karte: der Anfang eines Namens getippt, «Hauptbuch-Dienst» gefunden.', 'Search with Ctrl+K over the map: the start of a name typed, “Ledger service” found.'),
  'selected': L('Карта учебного графа с выбранным узлом; обведена кнопка «+», которая добавляет узел.', 'Die Karte des Übungsgraphen mit einem gewählten Knoten; umrandet ist die Schaltfläche «+», die einen Knoten hinzufügt.', 'The practice graph\'s map with a node selected; ringed is the “+” button that adds a node.'),
  'make-own': L('Пример открыт только для чтения; стрелка указывает на кнопку «Сделать свой граф…».', 'Das Beispiel ist nur zum Lesen offen; ein Pfeil zeigt auf «Eigenen Graphen anlegen…».', 'The example opens read-only; an arrow points at “Make my own graph…”.'),
  'ontology-map': L('Карта «Онтологии платформы»: типы — прямоугольники, интерфейсы — пунктир; обведён тип «Сервис».', 'Die Karte der «Plattformontologie»: Typen als Kästen, Schnittstellen gestrichelt; umrandet ist der Typ «Dienst».', 'The “Platform ontology” map: types are boxes, interfaces dashed; the type “Service” is ringed.'),
  'onto-chain': L('Цепочка на карте онтологии обведена: «Сервис» реализует «Эксплуатируемое», а то расширяет «С владельцем».', 'Die Kette auf der Ontologie-Karte umrandet: «Dienst» implementiert «Betrieben», das «Mit Eigentümer» erweitert.', 'The chain ringed on the ontology map: “Service” implements “Operated”, which extends “Owned”.'),
  'popup-links': L('Окно «Команды платежей»: обведена группа связей «Владеет ← 8» со всеми её сервисами и хранилищами.', 'Das Fenster des Payments-Teams: umrandet ist die Gruppe «Besitzt ← 8» mit seinen Diensten und Speichern.', 'The “Payments team” window: ringed is the group “Owns ← 8” with its services and stores.'),
  'popup-fields': L('Окно «Платёжного сервиса»: обведены его поля — язык, регионы, доступность, насколько плох сбой.', 'Das Fenster des Zahlungsdienstes: umrandet sind seine Felder — Sprache, Regionen, Verfügbarkeit, wie schlimm ein Ausfall ist.', 'The “Payment service” window: its fields are ringed — language, regions, availability, how bad an outage is.'),
  'onto-service-tree': L('Окно типа «Сервис» в онтологии: обведено дерево описаний его полей.', 'Das Fenster des Typs «Dienst» in der Ontologie: umrandet ist der Baum seiner Felddeklarationen.', 'The type “Service” in the ontology: the tree of its field declarations is ringed.'),
  'onto-operated': L('Окно «Эксплуатируемого»: обведена метка «Интерфейс» — это роль, а не тип.', 'Das Fenster von «Betrieben»: umrandet ist die Marke «Schnittstelle» — eine Rolle, kein Typ.', 'The “Operated” window: the badge “Interface” is ringed — a role, not a type.'),
  'popup-info': L('Поле доступности в окне сервиса: обведена подсказка ⓘ — формат значения, от 90 до 100.', 'Das Verfügbarkeitsfeld im Fenster eines Dienstes: umrandet ist der Hinweis ⓘ — das Werteformat, von 90 bis 100.', 'The availability field in a service\'s window: the ⓘ tip is ringed — the value\'s format, from 90 to 100.'),
  'onto-model-check': L('«Проверка онтологии» обведена: одна проблема — унаследованное обязательное поле стало необязательным.', 'Die «Ontologieprüfung» umrandet: ein Problem — ein geerbtes Pflichtfeld wurde optional.', 'The “Ontology check” ringed: one problem — an inherited required field made optional.'),
  'rebind': L('Онтология графа данных: обведена кнопка «Сменить онтологию…».', 'Die Ontologie eines Datengraphen: umrandet ist «Ontologie wechseln…».', 'A data graph\'s ontology: “Change the ontology…” is ringed.'),
  'includes': L('Страница онтологии: обведён раздел «Включает» — опубликованная версия «Core».', 'Die Ontologieseite: umrandet ist der Abschnitt «Enthält» — die veröffentlichte Version von «Core».', 'The ontology page: the section “Includes” is ringed — the published version of “Core”.'),
  'expand': L('Вид «только этот» и соседи «Платёжного сервиса»; обведена полоса вида с его шагами.', 'Die Ansicht «nur dieser» und die Nachbarn des Zahlungsdienstes; umrandet ist die Ansichtsleiste mit ihren Schritten.', 'The view “only this” and the neighbours of “Payment service”; the view bar with its steps is ringed.'),
  'filter-panel': L('Открыты сохранённые фильтры карты: обведён список — у каждого условие и значки правки, закрепления и удаления.', 'Die gespeicherten Filter der Karte offen: umrandet ist die Liste — jeder mit seiner Bedingung und Symbolen zum Bearbeiten, Anheften und Löschen.', 'The map\'s saved filters open: the list is ringed — each with its condition and icons to edit, pin and delete.'),
  'views-dd': L('Меню «Виды»: обведён сохранённый вид «Всё, чем владеет команда платежей».', 'Das Menü «Ansichten»: umrandet ist die gespeicherte Ansicht «Alles, was dem Payments-Team gehört».', 'The “Views” menu: the saved view “Everything the payments team owns” is ringed.'),
  'home': L('«Главная»: обведены две плитки из запросов — число критичных сервисов и сервисы по уровню.', 'Die «Startseite»: umrandet sind zwei Kacheln aus Abfragen — die Zahl kritischer Dienste und Dienste nach Stufe.', 'Home: two tiles made from queries are ringed — the number of critical services and services by tier.'),
  'asof': L('Часы на карте открыты: обведено поле «Граф на дату».', 'Die Uhr auf der Karte offen: umrandet ist das Feld «Der Graph an einem Datum».', 'The map\'s clock open: the field “The graph on a date” is ringed.'),
  'conversations': L('Обсуждение у узла «Скоринг мошенничества»: обведены заголовок и первое сообщение.', 'Eine Diskussion an «Betrugsbewertung»: umrandet sind ihr Kopf und die erste Nachricht.', 'A conversation on “Fraud scoring”: its heading and first message are ringed.'),
  'intake': L('Ассистент прочитал заметку: обведена карточка нового сервиса, пустые обязательные поля подсвечены.', 'Der Assistent hat eine Notiz gelesen: umrandet ist die Karte eines neuen Dienstes, leere Pflichtfelder markiert.', 'The assistant read a note: the card of a new service is ringed, its empty required fields marked.'),
  'talk': L('Вопрос ассистенту и его ответ: обведён ответ — какие сервисы пишут в базу платежей.', 'Eine Frage an den Assistenten und seine Antwort: umrandet ist die Antwort — welche Dienste in die Zahlungsdatenbank schreiben.', 'A question to the assistant and its answer: the answer is ringed — which services write to the payments database.'),
  'settings': L('«Настройки»: обведён дневной лимит ассистента и сколько израсходовано сегодня.', 'Die «Einstellungen»: umrandet ist das Tageslimit des Assistenten und wie viel heute verbraucht ist.', 'Settings: the assistant\'s daily limit is ringed, with what was used today.'),
  'query-start': L('Вид соседей «Платёжного сервиса»: стрелка указывает на кнопку запроса в полосе вида — начните отсюда.', 'Die Nachbarn des Zahlungsdienstes als Ansicht: ein Pfeil zeigt auf die Abfrage-Schaltfläche der Ansichtsleiste — beginnen Sie hier.', 'The neighbours of “Payment service” as a view: an arrow points at the view bar\'s Query button — start here.'),
  'query-nodes': L('Редактор запроса обведён: MATCH (s:Service) RETURN s — на карте все сервисы.', 'Der Abfrage-Editor umrandet: MATCH (s:Service) RETURN s — auf der Karte alle Dienste.', 'The query editor ringed: MATCH (s:Service) RETURN s — every service on the map.'),
  'query-where': L('Запрос с WHERE обведён: критичные сервисы на Go.', 'Eine Abfrage mit WHERE umrandet: kritische Dienste in Go.', 'A query with WHERE ringed: critical services written in Go.'),
  'query-links': L('Запрос со связью обведён: команда платежей и её сервисы.', 'Eine Abfrage mit einer Verbindung umrandet: das Payments-Team und seine Dienste.', 'A query with a link ringed: the payments team and its services.'),
  'query-direction': L('Запрос по направлению связи обведён: кто вызывает платёжный сервис.', 'Eine Abfrage nach der Richtung umrandet: wer den Zahlungsdienst aufruft.', 'A query by direction ringed: who calls the payment service.'),
  'query-steps': L('Запрос с цепочкой до трёх шагов обведён: всё, что вызывает оформление заказа.', 'Eine Abfrage mit einer Kette bis drei Schritte umrandet: alles, was der Checkout aufruft.', 'A query with a chain of up to three steps ringed: everything checkout calls.'),
  'query-missing': L('Запрос с NOT EXISTS обведён: сервисов без команды нет — вид пуст.', 'Eine Abfrage mit NOT EXISTS umrandet: kein Dienst ohne Team — die Ansicht ist leer.', 'A query with NOT EXISTS ringed: no service lacks a team — the view is empty.'),
  'query-count': L('Ответ запроса со счётом обведён: таблица — сколько сервисов каждого уровня.', 'Die Antwort einer Zählabfrage umrandet: eine Tabelle — wie viele Dienste jeder Stufe.', 'A counting query\'s answer ringed: a table of how many services of each tier.'),
  'query-parts': L('Запрос из частей обведён: критичные сервисы и очереди, без шлюза.', 'Eine Abfrage aus Teilen umrandet: kritische Dienste und Queues, ohne das Gateway.', 'A query of parts ringed: critical services and queues, without the edge gateway.'),
  'query-help': L('Запрос с ошибками обведён: под полем сказано, чего нет в онтологии и что имелось в виду.', 'Eine Abfrage mit Fehlern umrandet: unter dem Feld steht, was die Ontologie nicht kennt und was gemeint war.', 'A query with mistakes ringed: under the box it says what the ontology lacks and what was meant.'),
  'query-filter': L('Фильтр применён: стрелка указывает на кнопку фильтров, на карте только подходящие узлы.', 'Ein Filter angewandt: ein Pfeil zeigt auf die Filter-Schaltfläche, auf der Karte nur die passenden Knoten.', 'A filter applied: an arrow points at the Filters button, only matching nodes stay on the map.'),
  'big-star': L('Большой граф как звёздная система самого связанного узла; обведены уровни карты.', 'Ein großer Graph als Sternsystem des am stärksten verbundenen Knotens; umrandet sind die Ebenen der Karte.', 'A big graph as the star system of its most connected node; the map\'s levels are ringed.'),
  'anim-open-find': L('Анимация: открыть пример со страницы «Графы», Ctrl+K, набрать название — карта перелетает к узлу и подсвечивает его.', 'Animation: das Beispiel auf der Seite «Graphen» öffnen, Strg+K, einen Namen tippen — die Karte fliegt zum Knoten und hebt ihn hervor.', 'Animation: open the example from the Graphs page, Ctrl+K, type a name — the map flies to the node and highlights it.'),
  'anim-add-link': L('Анимация: «+», тип «Очередь», название, владелец — «Команда платежей», добавить; новый узел на карте со своей связью.', 'Animation: «+», der Typ «Queue», ein Name, der Besitzer — das Payments-Team, hinzufügen; der neue Knoten mit seiner Verbindung auf der Karte.', 'Animation: “+”, the type “Queue”, a name, the owner — “Payments team”, add; the new node on the map with its link.'),
  'anim-filter': L('Анимация: кнопка фильтров, сохранённый фильтр включён — на карте только подходящие узлы, — и снова выключен.', 'Animation: die Filter-Schaltfläche, ein gespeicherter Filter an — nur passende Knoten bleiben —, und wieder aus.', 'Animation: the Filters button, a saved filter on — only matching nodes stay — and off again.'),
  'anim-ask': L('Анимация: вопрос ассистенту набран и отправлен, ассистент ищет в графе и отвечает.', 'Animation: eine Frage an den Assistenten getippt und gesendet, er sucht im Graphen und antwortet.', 'Animation: a question to the assistant typed and sent; it searches the graph and answers.'),
  'anim-discuss': L('Анимация: в окне узла «Начать обсуждение», сообщение, отправить — обсуждение появляется у узла.', 'Animation: im Fenster eines Knotens «Diskussion beginnen», eine Nachricht, senden — die Diskussion steht am Knoten.', 'Animation: in a node\'s window “Start a conversation”, a message, send — the conversation appears on the node.'),
  'anim-duplicate': L('Анимация: «Сделать свой граф…», своё название, «Создать» — открывается ваш граф, его можно менять.', 'Animation: «Eigenen Graphen anlegen…», ein eigener Name, «Erstellen» — Ihr Graph öffnet sich und lässt sich ändern.', 'Animation: “Make my own graph…”, a name of your own, “Create” — your graph opens, ready to change.'),
  'anim-query': L('Анимация: «Виды» → новый вид из запроса, текст MATCH (s:Service) RETURN s, «Показать» — на карте все сервисы.', 'Animation: «Ansichten» → neue Ansicht aus einer Abfrage, der Text MATCH (s:Service) RETURN s, «Zeigen» — alle Dienste auf der Karte.', 'Animation: Views → New view from a query…, the text MATCH (s:Service) RETURN s, Show — every service on the map.'),
};

// topic → {still, anim}: the still on the explanation, the animation on the worked example
const SHOT = {
  // «Loretile for your team» — part 1, your team's graph
  'graph-why': { still: 'start-graphs' }, 'graph-move': { still: 'palette', anim: 'anim-open-find' },
  'graph-edit': { still: 'selected', anim: 'anim-add-link' }, 'graph-graphs': { still: 'make-own', anim: 'anim-duplicate' },
  // part 2 — the ontology
  'onto-why': { still: 'ontology-map' }, 'onto-relations': { still: 'popup-links' }, 'onto-fields': { still: 'popup-fields' },
  'onto-interfaces': { still: 'onto-operated' }, 'onto-implements': { still: 'popup-info' }, 'onto-extends': { still: 'onto-chain' },
  'onto-narrowing': { still: 'onto-model-check' }, 'onto-good': { still: 'rebind' }, 'onto-build': { still: 'onto-service-tree' },
  'onto-includes': { still: 'includes' },
  // part 3 — working with the graph
  'work-views': { still: 'expand' }, 'work-queries': { still: 'filter-panel', anim: 'anim-filter' },
  'work-share': { still: 'views-dd', anim: 'home' }, 'work-big': { still: 'big-star' }, 'work-history': { still: 'asof' },
  'work-conversations': { still: 'conversations', anim: 'anim-discuss' },
  // part 4 — the assistant
  'ai-documents': { still: 'intake' }, 'ai-asking': { still: 'talk', anim: 'anim-ask' }, 'ai-limits': { still: 'settings' },
  // «Running and connecting Loretile»: its first screen only (the rest is outside the app)
  'use-run-docker': { still: 'first-visit' },
  // «Queries: asking the graph»
  'q-what': { still: 'query-start' }, 'q-nodes': { still: 'query-nodes', anim: 'anim-query' }, 'q-where': { still: 'query-where' },
  'q-links': { still: 'query-links' }, 'q-direction': { still: 'query-direction' }, 'q-steps': { still: 'query-steps' },
  'q-missing': { still: 'query-missing' }, 'q-count': { still: 'query-count' }, 'q-parts': { still: 'query-parts' },
  'q-filters': { still: 'query-filter' }, 'q-help': { still: 'query-help' },
};

// stills: WebP, ≤ ~90 KB; animations: animated WebP from the screencast's frames, ≤ 1.5 MB
const PY = `
import json, os, sys
from PIL import Image
mode, dst = sys.argv[1], sys.argv[2]
if mode == 'still':
    im = Image.open(sys.argv[3]).convert('RGB')
    for q in (82, 74, 66, 58):
        im.save(dst, 'WEBP', quality=q, method=6)
        if os.path.getsize(dst) <= 90_000: break
else:
    spec = json.load(open(sys.argv[3]))
    fr, end = spec['frames'], spec['end']
    # 10 frames a second off the screencast (a frame lasts until the next one came);
    # a flow longer than 8 s is played faster to fit
    out, t, i = [], fr[0]['t'], 0
    speed = max(1.0, (end - t) / 8.0)
    while t < end:
        while i + 1 < len(fr) and fr[i + 1]['t'] <= t: i += 1
        if out and out[-1][0] == i: out[-1][1] += 100
        else: out.append([i, 100])
        t += 0.1 * speed
    for w, q in ((1024, 72), (960, 64), (880, 56), (800, 50)):
        ims = [Image.open(fr[i]['f']).convert('RGB').resize((w, round(800 * w / 1280)), Image.LANCZOS) for i, _ in out]
        ims[0].save(dst, 'WEBP', save_all=True, append_images=ims[1:], duration=[ms for _, ms in out], loop=0,
                    quality=q, method=4, minimize_size=True)
        if os.path.getsize(dst) <= 1_500_000: break
    # its last frame, for a reader who asks for less motion (the object's :media-still)
    a = Image.open(dst); a.seek(a.n_frames - 1)
    a.convert('RGB').save(dst[:-5] + '-still.webp', 'WEBP', quality=80, method=6)
print(os.path.getsize(dst))
`;
// an animated WebP's played length in seconds (its ANMF chunks' durations)
function played(file) {
  const b = fs.readFileSync(file); let ms = 0;
  for (let i = 12; i + 8 <= b.length;) {
    const n = b.readUInt32LE(i + 4);
    if (b.toString('latin1', i, i + 4) === 'ANMF') ms += b[i + 20] | (b[i + 21] << 8) | (b[i + 22] << 16);
    i += 8 + n + (n & 1);
  }
  return ms / 1000;
}

async function record(page, act, c, name) {
  const cdp = await page.createCDPSession();
  const dir = path.join(TMP, `${c.loc}-${name}`); fs.mkdirSync(dir, { recursive: true });
  const frames = [];
  cdp.on('Page.screencastFrame', (f) => {
    const file = path.join(dir, `${String(frames.length).padStart(4, '0')}.jpg`);
    fs.writeFileSync(file, Buffer.from(f.data, 'base64'));
    frames.push({ f: file, t: f.metadata.timestamp });
    cdp.send('Page.screencastFrameAck', { sessionId: f.sessionId }).catch(() => {});
  });
  await cdp.send('Page.startScreencast', { format: 'jpeg', quality: 90, maxWidth: 1280, maxHeight: 800, everyNthFrame: 1 });
  await sleep(600);
  await act(page, c);
  await sleep(1200);
  await cdp.send('Page.stopScreencast');
  const end = Date.now() / 1000;
  if (!frames.length) throw new Error('no frames');
  // screencast timestamps are the page's wall clock in seconds
  const length = end - frames[0].t;
  if (length > 8.6) console.log(`  ${name}: ${length.toFixed(1)} s recorded, played ×${(length / 8).toFixed(2)}`);
  const spec = path.join(dir, 'spec.json');
  fs.writeFileSync(spec, JSON.stringify({ frames, end }));
  return spec;
}

(async () => {
  const all = [...Object.keys(SCENES), ...Object.keys(ANIMS)];
  const names = args.length ? [...new Set(args.flatMap((a) => SHOT[a] ? Object.values(SHOT[a]) : [a]))] : all;
  for (const n of names) if (!all.includes(n)) throw new Error('no scene ' + n);
  const used = new Set(Object.values(SHOT).flatMap(Object.values));
  for (const n of all) if (!used.has(n)) console.log('  scene no topic uses:', n);
  // the big graph's scene last: the slow one
  names.sort((a, b) => (a === 'big-star') - (b === 'big-star'));
  // the conversation's animation starts the one its still then shows: one conversation, not two
  if (names.includes('conversations') && names.includes('anim-discuss')) {
    names.splice(names.indexOf('anim-discuss'), 1); names.splice(names.indexOf('conversations'), 0, 'anim-discuss');
  }

  async function serve(loc) {
    const x = D[loc];
    const app = await startApp({ demos: true, fixtures: false, config: ':api {:token "t"}', env: { APP_DEMOS_LOCALE: loc } });
    const op = (o, body) => fetch(app.base + 'api/graph/' + o, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) })
      .then(async (r) => { const t = await r.text(); if (!r.ok || /:error|"error"/.test(t)) throw new Error(o + ': ' + t.slice(0, 300)); return t; });
    const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' }, body: JSON.stringify(body) })
      .then((r) => r.json()).then((j) => { if (j.error) throw new Error(JSON.stringify(j).slice(0, 300)); return j; });
    // «in a duplicate of the example»: the course's practice graph
    await op('copy', { graph: PROD, to: PRACTICE, title: PRACTICE_T[loc] });
    const withCore = async (p) => { const [a, b] = d.splitCore(p); await patch(a); await op('include', { graph: p.graph, includes: [{ urn: d.CORE }] }); return patch(b); };
    let big = null, draft = null;
    const seedBig = () => big || (big = patch(x.landscapeOntology).then(() => patch(x.bigGraphPatch())));
    const seedDraft = () => draft || (draft = withCore(x.draft));
    return { app, op, seedBig, seedDraft };
  }
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu'], env: { ...process.env, LANG: process.env.LANG || 'C.UTF-8' } });
  for (const n of all) if (!ALT[n]) throw new Error('no words for ' + n);
  // what the builder reads: topic → {still, anim}, and each file's words
  const MAP = path.join(__dirname, 'shots.json');
  const sorted = (o) => Object.fromEntries(Object.entries(o).sort());
  fs.writeFileSync(MAP, JSON.stringify({ topics: sorted(SHOT), alt: sorted(ALT) }, null, 1) + '\n');
  const sizes = {}, failed = [];
  try {
    for (const loc of LOCALES) {
      fs.mkdirSync(path.join(IMG, loc), { recursive: true });
      const s = await serve(loc);
      const c = { browser, base: s.app.base, loc, ...s };
      try {
        for (const name of names) for (let attempt = 1; attempt <= 2; attempt++) {
          try {
            const dst = path.join(IMG, loc, name + '.webp');
            let size;
            if (SCENES[name]) {
              const r = await SCENES[name](c);
              const [page, clip] = Array.isArray(r) ? r : [r, null];
              const raw = path.join(TMP, `${loc}-${name}.png`);
              await page.screenshot({ path: raw, ...(clip ? { clip } : {}) });
              if (KEEP) fs.copyFileSync(raw, path.join(KEEP, `${loc}-${name}.png`));
              await page.close();
              size = +execFileSync('python3', ['-c', PY, 'still', dst, raw]).toString().trim();
            } else {
              const a = ANIMS[name];
              const page = await a.open(c);
              await pointer(page);
              const spec = await record(page, a.act, c, name);
              await page.close();
              size = +execFileSync('python3', ['-c', PY, 'anim', dst, spec]).toString().trim();
            }
            sizes[`${loc}/${name}`] = size;
            console.log(`${loc} ${name}: ${Math.round(size / 1024)} KB${ANIMS[name] ? `, ${played(dst).toFixed(1)} s` : ''}`);
            break;
          } catch (e) {
            // once more: a fresh server's first page can be slow
            console.log(`${loc} ${name}: ${attempt === 1 ? 'again —' : 'FAILED'} ${e.message.split('\n')[0]}`);
            if (attempt === 2) failed.push(`${loc} ${name}`);
            for (const pg of (await browser.pages()).slice(1)) await pg.close().catch(() => {});
          }
        }
      } finally { await s.app.stop(); }
    }
  } finally {
    await browser.close();
    fs.rmSync(TMP, { recursive: true, force: true });
  }
  const total = Object.values(sizes).reduce((a, b) => a + b, 0);
  console.log(`${Object.keys(sizes).length} files, ${Math.round(total / 1024)} KB${failed.length ? '; failed: ' + failed.join(', ') : ''}`);
  console.log(execFileSync('python3', [path.join(__dirname, 'build_courses.py')]).toString().trim());
  process.exit(failed.length ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
