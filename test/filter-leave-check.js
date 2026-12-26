// Leaving a filter puts the map back as it was (loretile.filters, home-map in ui.cljs; Denis on
// a tablet, 2026-12-24: «after a filter is applied and disabled, all nodes are in one dot and
// nothing works»): the map kept the filter's zoom and rebuilt the graph round the filter's few
// spots, the rest heaped beside them, off screen. Every way out, a grouped graph (Platform) and
// an ungrouped one (one type), at 1280 and on a 600 × 1000 touch tablet: the same spots and view
// as before, none heaped or NaN, every node still in the view, a tap on a node selects it.
// The panel itself, writing and saving a filter: filters-check.
// Usage: node test/filter-leave-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:fx:services', DATA = 'urn:test:fx:fleet';
const PLAT = 'urn:loretile:demo:platform', PM = 'urn:loretile:demo:platform-model';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', d: 'Дельта', e: 'Эпсилон' };

(async () => {
  const app = await startApp({ demos: true, config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { team: { value: 'text' }, replicas: { value: 'integer' } } } }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] })).stored, 'a typed ontology: Service {team, replicas}');
  const svc = (id, team, replicas) => ({ id, type: 'Service', title: T[id], properties: { team, replicas } });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [svc('a', 'alpha', 3), svc('b', 'alpha', 1), svc('c', 'beta', 2), svc('d', 'beta', 5), svc('e', 'gamma', 4)],
    edges: [{ from: 'a', relation: 'calls', to: 'b' }, { from: 'b', relation: 'calls', to: 'c' }] })).stored, 'a data graph of five services');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const leave = {
      'tap the applied row again': async (pg) => { await panel(pg); await pg.click('.fx-item.on .fx-pick'); },
      '«Clear filter»': async (pg) => { await panel(pg); await pg.click('.fx-clear'); },
      'the view bar «←»': (pg) => pg.click('.vb-back'),
      'the view bar Home': (pg) => pg.click('.vb-home'),
      'Escape twice': async (pg) => { for (let i = 0; i < 3; i++) { await pg.keyboard.press('Escape'); await sleep(150); } },
      'a second filter, then the applied row again': async (pg) => {
        await panel(pg); await pg.evaluate(() => document.querySelectorAll('.fx-item:not(.on) .fx-pick')[0].click());
        await sleep(1500); await panel(pg); await pg.click('.fx-item.on .fx-pick');
      },
      'right as the filter is drawn': null,   // left in the middle of the filter's own animation
    };
    async function panel(pg) { if (!(await pg.$('.fx-panel'))) { await pg.click('.nav-filter'); await pg.waitForSelector('.fx-panel', { timeout: 5000 }); } }
    const mapNow = (pg) => pg.evaluate(() => {
      const svg = document.querySelector('svg.graph'), sr = svg.getBoundingClientRect();
      const ns = [...document.querySelectorAll('svg.graph .node:not(.node-ghost)')];
      const at = {}; let nan = 0, inside = 0;
      for (const n of ns) {
        const m = (n.getAttribute('transform') || '').match(/translate\(([^,]+),([^)]+)\)/) || [];
        const x = Number(m[1]), y = Number(m[2]);
        if (!Number.isFinite(x) || !Number.isFinite(y)) nan++;
        at[n.querySelector(':scope > title').textContent] = [x, y];
        const r = n.getBoundingClientRect(), cx = r.x + r.width / 2, cy = r.y + r.height / 2;
        if (cx >= sr.left && cx <= sr.right && cy >= sr.top && cy <= sr.bottom) inside++;
      }
      const spots = new Set(Object.values(at).map(([x, y]) => Math.round(x / 4) + ',' + Math.round(y / 4)));
      return { n: ns.length, at, nan, inside, heaped: ns.length - spots.size, vb: svg.getAttribute('viewBox').split(' ').map(Number) };
    });
    // the layout run to its end — by its own ticks, without the frames between them (9 s of them) —, where it
    // frames the map (end.fit). Two alike reads 600 ms apart came while it still cooled, and the slower the
    // machine the sooner: «before» was a view about to change
    const cooled = (pg) => pg.waitForFunction(() => {
      const s = cljs.core.get(cljs.core.deref(loretile.ui.sim_state), cljs.core.keyword('sim'));
      if (!s) return false;
      if (s.alpha() < s.alphaMin()) return true;
      for (let i = 0; i < 1000 && s.alpha() >= s.alphaMin(); i++) s.tick();
      return false; // its own timer ends it; looked at again
    }, { polling: 100, timeout: 30000 });
    const sameMap = (a, b) => a.n === b.n && Object.keys(a.at).every((k) => b.at[k] && Math.hypot(a.at[k][0] - b.at[k][0], a.at[k][1] - b.at[k][1]) < 40)
      && a.vb.every((v, i) => Math.abs(v - b.vb[i]) < 1);
    const cases = [
      { graph: PLAT, ontology: PM, title: 'Платформа', label: 'Platform (grouped)', row: 'Критичные', n: 20 },
      { graph: DATA, ontology: ONT, title: 'Парк', label: 'one type (ungrouped)', row: 'Альфа', n: 5 },
    ];
    check((await app.op('filter-save', { graph: DATA, filter: { title: 'Альфа', text: 'team = "alpha"' } })).ok, 'a filter of two of the five services, to leave');
    check((await app.op('filter-save', { graph: DATA, filter: { title: 'Бета', text: 'team = "beta"' } })).ok, 'and a second one, to change to');
    const applyRow = async (pg, name) => {
      await pg.waitForFunction((t) => [...document.querySelectorAll('.fx-item .fx-name')].some((e) => e.textContent.trim() === t), { timeout: 10000 }, name);
      await pg.evaluate((t) => [...document.querySelectorAll('.fx-item .fx-name')].find((e) => e.textContent.trim() === t).click(), name);
    };
    for (const size of ['desk', 'tablet']) {
      const pg = await browser.newPage();
      pg.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      const warned = [];
      pg.on('console', (m) => /heaped or NaN|Reactive deref/.test(m.text()) && warned.push(m.text().slice(0, 120)));
      if (size === 'tablet') await pg.setViewport({ width: 600, height: 1000, deviceScaleFactor: 2, isMobile: true, hasTouch: true });
      else await pg.setViewport({ width: 1280, height: 900 });
      for (const c of cases) {
        // every load is a first one: this graph open, nothing remembered
        const fresh = await pg.evaluateOnNewDocument((d, o, t) => {
          localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
          for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
          localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "${t}" :ontology "${o}" :server? true}]`);
          localStorage.setItem('loretile-graph', `"${d}"`); sessionStorage.clear();
        }, c.graph, c.ontology, c.title);
        for (const [way, run] of Object.entries(leave)) {
          await pg.goto(app.base, { waitUntil: 'networkidle0' }); await app.loaded(pg); await cooled(pg);
          // settled: and two reads 600 ms apart the same
          let before = await mapNow(pg);
          for (let i = 0; i < 30; i++) { await sleep(600); const b = await mapNow(pg); if (b.n >= c.n && sameMap(before, b)) { before = b; break; } before = b; }
          if (run) { await panel(pg); await applyRow(pg, c.row); await pg.waitForFunction(() => window.loretileScene() && window.loretileScene().ids, { timeout: 15000 }).catch(() => {}); await sleep(1200); }
          else {
            await panel(pg); await applyRow(pg, c.row);
            await pg.waitForFunction(() => loretile.scene.kg() != null, { polling: 'raf', timeout: 15000 }).catch(() => {});
            await pg.evaluate(() => loretile.filters.clear_BANG_());
          }
          const during = await mapNow(pg);
          if (run) await run(pg);
          await pg.waitForFunction(() => !window.loretileScene(), { timeout: 10000 }).catch(() => {});
          await sleep(1500);
          if (await pg.$('.fx-panel')) { await pg.click('.nav-filter'); await sleep(300); }
          const after = await mapNow(pg);
          const tag = `${c.label}, ${size}, ${way}`;
          check(!run || during.n < before.n, `${tag}: the filter narrowed the map (${before.n} → ${during.n})`);
          check(after.n === before.n && after.nan === 0 && after.heaped <= 2, `${tag}: every node back, none NaN or heaped (${after.n}, NaN ${after.nan}, heaped ${after.heaped})`);
          check(sameMap(before, after), `${tag}: the same spots and the same view as before the filter (viewBox ${before.vb.map(Math.round)} → ${after.vb.map(Math.round)})`);
          check(Math.abs(after.inside - before.inside) <= 1, `${tag}: as many nodes in the view as before, one at the edge aside (${before.inside} → ${after.inside})`);
          // a tap (touch on the tablet) on a node in the view selects it
          const spot = await pg.evaluate(() => {
            const sr = document.querySelector('svg.graph').getBoundingClientRect();
            for (const n of document.querySelectorAll('svg.graph .node:not(.node-ghost)')) {
              const r = n.getBoundingClientRect(), x = r.x + r.width / 2, y = r.y + r.height / 2;
              const e = document.elementFromPoint(x, y);
              if (x > sr.left + 40 && x < sr.right - 80 && y > sr.top + 120 && y < sr.bottom - 120 && e && n.contains(e)) return { x, y, t: n.querySelector(':scope > title').textContent };
            }
          });
          if (spot) { if (size === 'tablet') await pg.touchscreen.tap(spot.x, spot.y); else await pg.mouse.click(spot.x, spot.y); await sleep(700); }
          const sel = spot && await pg.evaluate(() => [...document.querySelectorAll('svg.graph .node.selected, svg.graph .node.sel')].map((n) => n.querySelector(':scope > title').textContent));
          check(!!spot && sel.includes(spot.t), `${tag}: a tap on «${spot && spot.t}» selects it`);
        }
        await pg.removeScriptToEvaluateOnNewDocument(fresh.identifier);
      }
      check(warned.length === 0, `${size}: no layout laid out anew from heaped spots, no lazy deref (${warned.slice(0, 2).join(' | ')})`);
      await pg.close();
    }
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `FILTER LEAVE CHECK FAILED (${failures})` : 'FILTER LEAVE CHECK PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
