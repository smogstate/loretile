// The guide's screenshots: node kg/demo/shots-courses.js [topic …] [--locale ru,de,en]
//
// Starts the app as the checks do (test/lib/app.js: a free port, a fresh
// SQLite file; build a DEV public/ first — `npx shadow-cljs compile app`),
// seeds the platform example in the locale's names (shots-data.js; one fresh
// server per locale) through /api/patch, drives the
// app to each topic's screen in each locale at 1280×800 and writes
// public/img/guide/<locale>/<scene>.png (palette-quantized, ≤ ~80 KB) — topics
// that show the same screen share one file — and kg/demo/shots.json
// (topic → scene), then reruns build_courses.py so the guide's log names the
// images it now has. No topic
// given = every topic that has a scene below; a topic without one (the API and
// server topics: nothing on screen to show) gets no picture.
// The images are committed (make bundle copies public/img): rerun this after
// a UI change, then `UPDATE_FINGERPRINT=1 make test-server` (the server test
// fingerprints every demo log's rows) and commit the result.
const { execFileSync } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');
const ROOT = path.resolve(__dirname, '../..');
const puppeteer = require(path.join(ROOT, 'node_modules/puppeteer-core'));
const { startApp, demoLog } = require(path.join(ROOT, 'test/lib/app'));
const { fakeModel } = require(path.join(ROOT, 'test/lib/fake-model'));
const d = require('./shots-data');
const D = { ru: d.at('ru'), de: d.at('de'), en: d.at('en') };

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const args = process.argv.slice(2);
const li = args.indexOf('--locale');
const LOCALES = li >= 0 ? args.splice(li, 2)[1].split(',') : ['ru', 'de', 'en'];
const IMG = path.join(ROOT, 'public/img/guide');
const TMP = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-shots-'));
const GUIDE = (loc) => 'urn:acme:guide:' + loc;
// the graphs this device opened; the big one only for its own scenes (every
// registered graph is kept current, and the landscape's 5 000 topics slowed each page)
const REGISTRY = (loc, gid) => { const t = D[loc].title; return `[{:id "${d.DATA}" :title "${t(d.DATA)}" :ontology "${d.ONT}" :server? true} {:id "${d.ONT}" :title "${t(d.ONT)}" :ontology "ontology" :server? true} {:id "${GUIDE(loc)}" :title "Loretile" :server? true}${gid === d.BIG ? ` {:id "${d.BIG}" :title "${t(d.BIG)}" :ontology "${d.LAND}" :server? true}`
  : /:intake-/.test(gid) ? ` {:id "${gid}" :title "${t(d.DATA)}" :ontology "${d.ONT}" :server? true}`
  : gid === d.DRAFT ? ` {:id "${d.DRAFT}" :title "${t(d.DRAFT)}" :ontology "ontology" :server? true}` : ''}]`; };

// one page on graph `gid` in `loc`; `script`: the fake model's replies in turn;
// `gid` null: a first visit — no graph on this device
async function open(browser, base, gid, loc, { hash = '', script = null } = {}) {
  const page = await browser.newPage();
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
  await page.goto(base, { waitUntil: 'load' });
  await page.evaluate((gid, loc, reg) => {
    localStorage.clear(); sessionStorage.clear();
    localStorage.setItem('loretile-locale', loc); localStorage.setItem('loretile-theme', 'light');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    if (gid) {
      localStorage.setItem('loretile-graphs', reg);
      // the open graph is per tab (sessionStorage first, then localStorage)
      localStorage.setItem('loretile-graph', `"${gid}"`); sessionStorage.setItem('loretile-graph', `"${gid}"`);
    }
    localStorage.setItem('loretile-author', '{:id "a-docs" :name "Alex"}');
  }, gid, loc, REGISTRY(loc, gid));
  await page.reload({ waitUntil: 'load' });
  if (gid) await page.waitForFunction(() => window.loretile && loretile.store && !loretile.store.loading_QMARK_(), { timeout: 90000, polling: 100 });
  if (hash) await page.goto(base + hash, { waitUntil: 'load' });
  await sleep(1500);
  return page;
}

// the centre of the map node titled `title` (`D[loc].name[id]`: a node's title in that locale)
const nodeAt = (page, title) => page.evaluate((title) => {
  const g = [...document.querySelectorAll('svg.graph .node')].find((n) => n.textContent.trim().startsWith(title));
  if (!g) return null;
  const b = (g.querySelector('circle') || g).getBoundingClientRect();
  return [b.x + b.width / 2, b.y + b.height / 2];
}, title);
// the box of the first element matching `sel`, grown by `pad`, kept on the page
const boxOf = (page, sel, pad = 12) => page.evaluate((sel, pad) => {
  const e = document.querySelector(sel); if (!e) return null;
  const b = e.getBoundingClientRect();
  const x = Math.max(0, b.x - pad), y = Math.max(0, b.y - pad);
  return { x, y, width: Math.min(innerWidth - x, b.width + 2 * pad), height: Math.min(innerHeight - y, b.height + 2 * pad) };
}, sel, pad);
// a typed field's row by its raw name (the label reads in words; `data-field` keeps
// the name), scrolled to; then its ⓘ focused — a scroll closes the tip, so it waits for the scroll first
const clickField = async (page, field, cls = '.field-info') => {
  await page.evaluate((field) => {
    const row = document.querySelector(`.node-props .field-name[data-field="${field}"]`);
    if (row) row.scrollIntoView({ block: 'center' });
  }, field);
  await sleep(600);
  return page.evaluate((field, cls) => {
    const row = document.querySelector(`.node-props .field-name[data-field="${field}"]`);
    const b = row && row.closest('.field-head').querySelector(cls); if (b) b.focus(); return !!row;
  }, field, cls);
};
const scrollSel = (page, sel, block = 'start') => page.evaluate((sel, block) => {
  const e = document.querySelector(sel); if (e) e.scrollIntoView({ block }); return !!e;
}, sel, block);
const scrollTo = (page, text) => page.evaluate((text) => {
  const e = [...document.querySelectorAll('.panel h3, .panel h4, .panel .field-name')].find((h) => h.textContent.includes(text));
  if (e) e.scrollIntoView({ block: 'start' }); return !!e;
}, text);

// SCENES: name → async (ctx) → the page to shoot, or [page, clip]. ctx: {browser, base, loc}
const panel = async (c, gid, id, prep) => {
  const p = await open(c.browser, c.base, gid, c.loc, { hash: '#/c/' + id });
  await sleep(1200);
  if (prep) await prep(p);
  await sleep(500);
  return p;
};
// views saved on the data graph through the server's API (the author's name is the owner)
const saveView = (base, view) => fetch(base + 'api/graph/view-save', { method: 'POST', headers: { 'content-type': 'application/json' },
  body: JSON.stringify({ graph: d.DATA, view: { owner: 'Alex', ...view } }) }).then((r) => r.json());
const VIEWS = {
  ru: [['Цепочка оплаты', 'Как оформление заказа доходит до уведомлений?'], ['Всё, чем владеет команда платежей', null]],
  de: [['Zahlungskette', 'Wie erreicht der Checkout die Benachrichtigungen?'], ['Alles, was dem Payments-Team gehört', null]],
  en: [['Payment chain', 'How does the checkout reach notifications?'], ['Payments team services', null]],
};
const SCENES = {
  'first-visit': async (c) => {
    const p = await open(c.browser, c.base, null, c.loc, { hash: '#/graphs' });
    await p.waitForSelector('.first-visit .new-graph-title', { timeout: 20000 });
    await p.type('.first-visit .new-graph-title', { ru: 'Каталог сервисов', de: 'Dienstkatalog', en: 'Service catalogue' }[c.loc]);
    await sleep(800); return p;
  },
  'graph-switch': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc); await sleep(2000);
    await p.click('.graph-switch .graph-name'); await sleep(600); return p;
  },
  'remove-ring': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc); await sleep(2500);
    const at = await nodeAt(p, D[c.loc].name['checkout-api']); if (at) { await p.mouse.click(...at); await sleep(900); }
    const del = await p.$('.orbit-del'); const b = del && await del.boundingBox();
    if (b) { await p.mouse.click(b.x + b.width / 2, b.y + b.height / 2); await sleep(1500); }
    // close round the topic: the countdown ring is small on the whole map
    const [x, y] = at || [640, 400];
    const w = 560, h = 350, cx = Math.min(Math.max(0, x - w / 2), 1280 - w), cy = Math.min(Math.max(0, y - h / 2), 800 - h);
    return [p, { x: cx, y: cy, width: w, height: h }];
  },
  'views-dd': async (c) => {
    const [[t1, prompt], [t2]] = VIEWS[c.loc];
    await saveView(c.base, { id: 'v-chain-' + c.loc, title: t1, prompt, pinned: true,
      recipe: [{ step: 'path', from: 'checkout-api', to: 'notification-service', relation: 'calls', 'max-paths': 4 }] });
    await saveView(c.base, { id: 'v-team-' + c.loc, title: t2, recipe: [{ step: 'expand', id: 'team-payments', depth: 1 }] });
    const p = await open(c.browser, c.base, d.DATA, c.loc); await sleep(2500);
    await p.click('.views-dd summary'); await sleep(1200);
    await p.click('.views-dd .view-more').catch(() => {}); await sleep(600);
    return p;
  },
  'map': async (c) => { const p = await open(c.browser, c.base, d.DATA, c.loc); await sleep(2500); return p; },
  'selected': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc); await sleep(2500);
    const at = await nodeAt(p, D[c.loc].name['checkout-api']); if (at) { await p.mouse.click(...at); await sleep(800); }
    return p;
  },
  'node-menu': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc); await sleep(2500);
    const at = await nodeAt(p, D[c.loc].name['checkout-api']); if (at) { await p.mouse.click(...at, { button: 'right' }); await sleep(700); }
    return p;
  },
  'palette': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc); await sleep(2000);
    await p.keyboard.down('Control'); await p.keyboard.press('k'); await p.keyboard.up('Control'); await sleep(400);
    await p.keyboard.type({ ru: 'плат', de: 'zahl', en: 'pay' }[c.loc]); await sleep(700);
    return p;
  },
  'expand': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc);
    // the recipe the topic explains: «only this» on payment-service, then its neighbours by «calls»
    await p.evaluate(() => window.loretileSceneStep('{:step "show" :ids ["payment-service"]}'));
    await sleep(1500);
    await p.evaluate(() => window.loretileSceneStep('{:step "expand" :id "payment-service" :relation "calls"}'));
    await sleep(3000); return p;
  },
  'path': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc);
    await p.evaluate(() => window.loretileSceneStep('{:step "path" :from "edge-gateway" :to "notification-service" :relation "calls" :max-paths 4}'));
    await sleep(3000); return p;
  },
  'find': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc);
    await p.evaluate((q) => window.loretileSceneStep(`{:step "find" :query "${q}"}`), { ru: 'плат', de: 'zahl', en: 'payment' }[c.loc]);
    await sleep(3000); return p;
  },
  'asof': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc); await sleep(2000);
    await p.click('.nav-asof').catch(() => {}); await sleep(600); return p;
  },
  'popup': (c) => panel(c, d.DATA, 'payment-service'),
  'popup-info': (c) => panel(c, d.DATA, 'payment-service', (p) => clickField(p, 'slo')),
  'popup-enum': (c) => panel(c, d.DATA, 'payment-service', (p) => clickField(p, 'regions', '.no-such')),
  // a team's links, grouped: «owns ← 5» (the relation's inverse words)
  'popup-links': (c) => panel(c, d.DATA, 'team-payments', (p) => scrollSel(p, '.rel-groups', 'center')),
  'onto-service-tree': (c) => panel(c, d.ONT, 'Service', (p) => scrollSel(p, '.decl-tree', 'start')),
  // a declaration that contradicts itself, refused at once (principle «sound»): Service's
  // slo written with min 99.9 above its max 90 — the banner says why, nothing is written
  'onto-sound': (c) => panel(c, d.ONT, 'Service', async (p) => {
    await scrollSel(p, '.decl-tree', 'start');
    // twice: the first edit of a session also names its author, and that confirmation clears the banner
    for (let k = 0; k < 2; k++) {
      await p.evaluate(() => {
        const v = (...xs) => cljs.core.PersistentVector.fromArray(xs, true);
        const fields = cljs.core.get_in(loretile.store.kg(), v(cljs.core.keyword('concepts'), 'Service', cljs.core.keyword('properties'), 'fields'));
        // the declaration the topic shows: {"value": "number", "min": 99.9, "max": 90}
        const crossed = cljs.core.assoc(fields, 'slo', cljs.reader.read_string('{"value" "number" "min" 99.9 "max" 90}'));
        loretile.store.append_BANG_(cljs.reader.read_string(
          `{:ev/type :change :ops [[:node-set "Service" {:properties {"fields" ${cljs.core.pr_str(crossed)}}}]]}`));
      });
      await sleep(1500);
    }
  }),
  'onto-model-check': async (c) => {
    await c.seedDraft();
    const p = await open(c.browser, c.base, d.DRAFT, c.loc, { hash: '#/ontology' });
    await sleep(800); await scrollSel(p, '.model-check', 'start'); await sleep(400); return p;
  },
  'ontology-map': async (c) => { const p = await open(c.browser, c.base, d.ONT, c.loc); await sleep(2500); return p; },
  'onto-operated': (c) => panel(c, d.ONT, 'Operated'),
  'onto-slug': (c) => panel(c, d.ONT, 'slug'),
  'onto-team': (c) => panel(c, d.ONT, 'Team'),
  'onto-release': (c) => panel(c, d.ONT, 'Release'),
  'ontology-page': (c) => open(c.browser, c.base, d.DATA, c.loc, { hash: '#/ontology' }),
  // the competency questions: the tracker, and the relations no question needs
  'onto-ontology-page': async (c) => {
    const p = await open(c.browser, c.base, d.ONT, c.loc, { hash: '#/ontology' });
    await sleep(600); await scrollSel(p, 'section.cqs', 'start'); await sleep(400); return p;
  },
  'graphs-page': (c) => open(c.browser, c.base, d.DATA, c.loc, { hash: '#/graphs' }),
  'settings': (c) => open(c.browser, c.base, d.DATA, c.loc, { hash: '#/settings' }),
  'commands': async (c) => {
    const p = await open(c.browser, c.base, d.DATA, c.loc, { hash: '#/chat' });
    await p.focus('.composer textarea'); await p.type('.composer textarea', '/'); await sleep(600); return p;
  },
  'talk': async (c) => {
    const n = D[c.loc].name, chain = (mid) => [n['checkout-api'], n[mid], n['notification-service']].join(' → ');
    const script = [{ tools: [{ name: 'view-path', args: { from: n['checkout-api'], to: n['notification-service'], relation: 'calls' } }] },
      { concepts: [], note: { ru: `Две цепочки вызовов: ${chain('order-service')} и ${chain('payment-service')}. Сохранить как вид?`,
        de: `Zwei Aufrufketten: ${chain('order-service')} und ${chain('payment-service')}. Als Ansicht speichern?`,
        en: `Two chains of calls: ${chain('order-service')}, and ${chain('payment-service')}. Save this as a view?` }[c.loc] }];
    const p = await open(c.browser, c.base, d.DATA, c.loc, { hash: '#/chat', script });
    await p.type('.composer textarea', { ru: 'Как оформление заказа доходит до уведомлений?', de: 'Wie erreicht der Checkout die Benachrichtigungen?', en: 'How does the checkout reach notifications?' }[c.loc]);
    await p.click('.composer button.primary'); await sleep(5000); return p;
  },
  'tools': async (c) => {
    const script = [{ tools: [{ name: 'search-nodes', args: { query: { ru: 'платеж', de: 'zahlung', en: 'payment' }[c.loc] } }] },
      { concepts: [], note: { ru: 'Платежами занимаются Платёжный сервис (критичный, 8 реплик) и Сервис главной книги; обоими владеет Команда платежей.',
        de: 'Um Zahlungen kümmern sich der Zahlungsdienst (kritisch, 8 Replikate) und der Hauptbuch-Dienst; beide gehören dem Payments-Team.',
        en: 'Payments are handled by Payment service (critical, 8 replicas) and Ledger service; the Payments team owns both.' }[c.loc] }];
    const p = await open(c.browser, c.base, d.DATA, c.loc, { hash: '#/chat', script });
    await p.type('.composer textarea', { ru: 'Кто занимается платежами?', de: 'Wer kümmert sich um Zahlungen?', en: 'Who handles payments?' }[c.loc]);
    await p.click('.composer button.primary'); await sleep(4000); return p;
  },
  'intake': async (c) => {
    const reply = { concepts: [
      { id: 'fraud-scoring-v2', title: { ru: 'Скоринг мошенничества v2', de: 'Betrugsbewertung v2', en: 'Fraud scoring v2' }[c.loc], definition: { ru: 'Новая модель оценки риска платежа.', de: 'Das neue Modell zur Risikobewertung einer Zahlung.', en: 'The new model that scores a payment\'s risk.' }[c.loc], type: 'Service' },
      { id: 'refund-events', title: { ru: 'События возвратов', de: 'Erstattungsereignisse', en: 'Refund events' }[c.loc], definition: { ru: 'Очередь событий возврата.', de: 'Die Warteschlange der Erstattungsereignisse.', en: 'The queue of refund events.' }[c.loc], type: 'Queue' }], note: 'ok' };
    // a copy of the production graph per locale: the proposals one run makes stay on the server
    const gid = d.DATA + ':intake-' + c.loc;
    await c.patch({ ...D[c.loc].data, graph: gid, id: 'intake-' + c.loc });
    const p = await open(c.browser, c.base, gid, c.loc, { hash: '#/chat', script: [reply, { edges: [] }] });
    const f = path.join(TMP, { ru: 'заметки-к-релизу.md', de: 'versionshinweise.md', en: 'release-notes.md' }[c.loc]);
    fs.writeFileSync(f, { ru: '# Платежи 5.3\n\nСкоринг мошенничества v2 заменяет старую модель. Возвраты теперь публикуются в очередь refund-events.\n',
      de: '# Payments 5.3\n\nBetrugsbewertung v2 ersetzt das alte Modell. Erstattungen gehen jetzt in die Queue refund-events.\n',
      en: '# Payments 5.3\n\nFraud scoring v2 replaces the old scorer. Refunds now publish to a refund-events queue.\n' }[c.loc]);
    const input = await p.$('.composer input[type=file]');
    if (input) { await input.uploadFile(f); await sleep(1500); await p.click('.composer button.primary').catch(() => {}); await sleep(5000); }
    return p;
  },
  'learn': async (c) => {
    const p = await open(c.browser, c.base, GUIDE(c.loc), c.loc, { hash: '#/course/loretile-guide' });
    await sleep(800); await p.click('.take-course').catch(() => {}); await sleep(1000); return p;
  },
  'big-star': async (c) => {
    await c.seedBig(); const p = await open(c.browser, c.base, d.BIG, c.loc);
    await p.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 10, { timeout: 120000 });
    await sleep(3000); return p;
  },
  'big-universe': async (c) => {
    await c.seedBig(); const p = await open(c.browser, c.base, d.BIG, c.loc);
    await p.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 10, { timeout: 120000 });
    await sleep(1200);
    await p.waitForSelector('.levels button', { timeout: 20000 }); await p.click('.levels button');
    await p.waitForSelector('.gx-disc', { timeout: 60000 }); await sleep(2000);
    return p;
  },
};

// topic → scene; a topic not here has no picture
const SHOT = {
  // «Loretile for your team» — part 1, the manual (part 4: courses)
  'use-first-visit': 'first-visit', 'use-graphs-page': 'graphs-page', 'use-top-bar': 'graph-switch', 'use-map-navigate': 'map',
  'use-keyboard': 'palette', 'use-add-link': 'selected', 'use-popup': 'popup', 'use-remove-save': 'remove-ring',
  'use-build-ontology': 'onto-service-tree', 'use-views': 'node-menu', 'use-views-save': 'views-dd', 'use-big-graphs': 'big-star', 'use-assistant-open': 'intake',
  'use-assistant-ask': 'commands', 'use-course-learners': 'learn', 'use-settings': 'settings',
  // part 2 — ontologies
  'onto-is-graph': 'ontology-map', 'relation-reading': 'popup-links', 'typed-fields': 'onto-service-tree', 'field-bases': 'popup',
  'value-types': 'onto-slug', 'field-flags': 'popup-info', 'enums-labels': 'popup-enum', 'identity': 'onto-service-tree',
  'interfaces': 'onto-operated', 'narrowing': 'onto-model-check', 'relation-rules': 'onto-team', 'model-check': 'onto-model-check',
  'principle-kernel': 'onto-operated', 'principle-kinds': 'ontology-map', 'principle-dry': 'onto-slug',
  'principle-narrowing': 'onto-operated', 'principle-sound': 'onto-sound', 'principle-open-closed': 'ontology-page', 'principle-relations': 'onto-team',
  'principle-references': 'popup-links', 'principle-questions': 'onto-ontology-page', 'principle-names': 'onto-release',
  'data-one-node': 'popup', 'data-fields': 'popup-info', 'data-edges': 'popup-links', 'data-search': 'find',
  'competency-questions': 'onto-ontology-page', 'data-graphs': 'ontology-page', 'ontology-versions': 'ontology-page',
  'write-judged': 'popup-info', 'live-checks': 'popup-info',
  // part 3 — graphs
  'map-basics': 'selected', 'typed-form': 'popup', 'removal-undo': 'remove-ring', 'views-scene': 'expand', 'views-paths': 'path', 'views-find': 'find',
  'views-save': 'views-dd', 'big-window': 'big-star', 'galaxies': 'big-universe', 'assistant-intake': 'intake',
  'assistant-commands': 'commands', 'assistant-tools': 'tools', 'views-by-talking': 'talk', 'guard-rails': 'intake',
  'history-events': 'asof', 'as-of': 'asof',
};

// downscale/quantize into public/img/guide/<loc>/<scene>.png, ≤ ~80 KB
const SHRINK = `
import os, sys
from PIL import Image
src, dst = sys.argv[1], sys.argv[2]
im = Image.open(src).convert('RGB')
for w, colors in ((im.width, 256), (im.width, 128), (min(im.width, 1100), 128), (min(im.width, 960), 96), (min(im.width, 800), 64), (min(im.width, 800), 40), (min(im.width, 720), 32)):
    q = im.resize((w, round(im.height * w / im.width)), Image.LANCZOS) if w != im.width else im
    q = q.quantize(colors=colors, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE)
    q.save(dst, optimize=True)
    if os.path.getsize(dst) <= 80_000: break
print(os.path.getsize(dst))
`;

(async () => {
  const topics = args.length ? args : Object.keys(SHOT);
  // the big graph's scenes last: they are the slow ones
  const scenes = [...new Set(topics.map((t) => SHOT[t]).filter(Boolean))].sort((a, b) => /^big-/.test(a) - /^big-/.test(b));
  // one server per locale, seeded in that locale's names (the ids are the same in all)
  async function serve(loc) {
    const x = D[loc];
    const app = await startApp({ config: ':api {:token "t"}' });
    const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' }, body: JSON.stringify(body) })
      .then((r) => r.json()).then((j) => { if (j.error) throw new Error(JSON.stringify(j).slice(0, 300)); return j; });
    await patch(x.ontology);
    // the model's competency questions before the data graph binds its copy
    await app.append(d.ONT, '[' + x.cqs.map((q, i) => `{:ev/id "cq-${i}" :ev/ns "docs" :ev/actor "a-docs" :ev/ts ${1764000000000 + i} :ev/type :change :ops [[:node-set "${q.id}" {:is :cq :question ${JSON.stringify(q.question)} :pattern ${q.pattern}}]]}`).join(' ') + ']')
      .then(async (r) => { const t = await r.text(); if (!r.ok || /:error/.test(t)) throw new Error('cqs: ' + t.slice(0, 300)); });
    await patch(x.data);
    // the big graph only when its scenes come (last): held on the server, it slows every page
    let big = null;
    const seedBig = () => big || (big = patch(x.landscapeOntology).then(() => patch(x.bigGraphPatch())));
    // the model with a problem only for its own scene: every graph seeded shows in the Graphs list
    let draft = null;
    const seedDraft = () => draft || (draft = patch(x.draft));
    if (scenes.includes('learn')) await app.seed(GUIDE(loc), demoLog('guide.' + loc));
    return { app, patch, seedBig, seedDraft };
  }
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu'], env: { ...process.env, LANG: process.env.LANG || 'C.UTF-8' } });
  // topic → scene, merged over what an earlier run wrote
  const MAP = path.join(__dirname, 'shots.json');
  fs.mkdirSync(path.dirname(MAP), { recursive: true });
  const old = fs.existsSync(MAP) ? JSON.parse(fs.readFileSync(MAP, 'utf8')) : {};
  for (const t of topics) if (SHOT[t]) old[t] = SHOT[t];
  fs.writeFileSync(MAP, JSON.stringify(Object.fromEntries(Object.entries(old).sort()), null, 1) + '\n');
  let total = 0, made = 0;
  const failed = [];
  try {
    for (const loc of LOCALES) {
      fs.mkdirSync(path.join(IMG, loc), { recursive: true });
      const { app, patch, seedBig, seedDraft } = await serve(loc);
      try {
        for (const scene of scenes) {
          try {
            const raw = path.join(TMP, `${loc}-${scene}.png`);
            const r = await SCENES[scene]({ browser, base: app.base, loc, seedBig, seedDraft, patch });
            const [page, clip] = Array.isArray(r) ? r : [r, null];
            await page.screenshot({ path: raw, ...(clip ? { clip } : {}) });
            await page.close();
            const size = +execFileSync('python3', ['-c', SHRINK, raw, path.join(IMG, loc, scene + '.png')]).toString().trim();
            total += size; made++;
            console.log(`${loc} ${scene}: ${Math.round(size / 1024)} KB`);
          } catch (e) { failed.push(`${loc} ${scene}`); console.log(`${loc} ${scene}: FAILED ${e.message.split('\n')[0]}`); }
        }
      } finally { await app.stop(); }
    }
  } finally {
    await browser.close();
    fs.rmSync(TMP, { recursive: true, force: true });
  }
  console.log(`${made} images, ${Math.round(total / 1024)} KB${failed.length ? '; failed: ' + failed.join(', ') : ''}`);
  console.log(execFileSync('python3', [path.join(__dirname, 'build_courses.py')]).toString().trim());
  process.exit(failed.length ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
