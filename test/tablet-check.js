// Tablets (Denis 2026-12-22, from a real tablet: the rail's assistant icon was
// cut and the assistant's composer sat below the fold). At each size — iPad
// portrait and landscape, iPad mini, an Android tablet, a short landscape and
// a phone — every rail button is inside the viewport (the assistant's fully),
// the page itself does not scroll, and with the assistant open, empty and with
// a long conversation, its composer is inside window.innerHeight.
// The top bar (the same tablet, portrait, signed in, on the Graphs view): the
// open graph's kind tag drew over the hats — at 600, 768, 800 and a phone's
// width no two of its items intersect, each is inside the viewport and holds
// its own content (the tag gives way with an ellipsis), a long title too.
// Usage: node test/tablet-check.js (it starts the server: test/lib/app.js);
// A node's window on a READ-ONLY graph (a demo original; Denis 2026-12-23, a cases graph on the same tablet: «can't
// minimize it»): its minimize, maximize and close are drawn and inside the viewport at the tablet's, a phone's and a
// desktop's width, minimize shrinks it to its title strip, and the body is the part that scrolls.
// SHOTS=<dir> saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp, learning } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
const SEEN = ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'];
const G = 'urn:loretile:graph:demo';

const IPAD = 'Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1';
const ANDROID = 'Mozilla/5.0 (Linux; Android 14; SM-X710) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Safari/537.36';
const PHONE = 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Mobile Safari/537.36';
const SIZES = [['ipad', 820, 1180, IPAD], ['ipad-land', 1180, 820, IPAD], ['ipad-mini', 768, 1024, IPAD], ['ipad-mini-land', 1024, 768, IPAD],
  ['android', 800, 1280, ANDROID], ['android-land', 1280, 800, ANDROID], ['short-land', 1024, 600, ANDROID],
  // the owner's 12" Android tablet (2000×1200): at DPR 2 and 1.5, and landscape less Chrome's toolbar and Android's bars — the hardest
  ['tab-dpr2', 600, 1000, ANDROID, 2], ['tab-dpr2-land', 1000, 600, ANDROID, 2], ['tab-dpr15', 800, 1333, ANDROID, 1.5], ['tab-dpr15-land', 1333, 800, ANDROID, 1.5],
  ['tab-dpr2-visible', 1000, 520, ANDROID, 2], ['tab-dpr15-visible', 1333, 740, ANDROID, 1.5],
  ['phone', 390, 844, PHONE]];

function graph() {
  const ops = ['[:graph-set {:title "Планшет"}]'];
  for (let i = 0; i < 14; i++) ops.push(`[:node-set "t${i}" {:title "Тема ${i}" :status :accepted}]`);
  for (let i = 1; i < 14; i++) ops.push(`[:edge-set "t${i}" :requires "t${Math.floor((i - 1) / 2)}" {:provenance :authored}]`);
  return `[{:ev/id "g0" :ev/ns "${G}" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [${ops.join(' ')}]}]`;
}

const measure = () => {
  const r = (e) => { if (!e) return null; const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right, w: b.width }; };
  return { H: innerHeight, W: innerWidth, scroll: document.scrollingElement.scrollHeight, scrollW: document.scrollingElement.scrollWidth,
    rail: [...document.querySelectorAll('.rail .rbtn')].map((b) => ({ cls: b.className, ...r(b) })),
    tools: [...document.querySelectorAll('.map-tools .rbtn')].map((b) => ({ cls: b.className, ...r(b) })),
    chat: r(document.querySelector('.rail .nav-chat')), composer: r(document.querySelector('.chat .composer')) };
};
const inView = (b, m) => b && b.top >= 0 && b.left >= 0 && b.bottom <= m.H + 0.5 && b.right <= m.W + 0.5 && b.w > 0;

// the top bar, signed in (the proxy's headers) with two roles and acting as one (the account button's
// round initials avatar at every width, a ring and a dot while acting), on the guide demo (three courses: the hats
// and «данные · Learning · 3 курса») and on a graph of a long title
const HEADER_SIZES = [[600, 1000], [768, 1024], [800, 1280], [1000, 600], [390, 844]];
const WHO = { LORETILE_USER: 'someone.with.a.long.name@example.com', LORETILE_ROLES: 'editor,reviewer' };
const LONG = 'urn:test:long-title';
const headerBoxes = () => {
  const r = (e) => { const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right, w: b.width }; };
  const vis = (e) => getComputedStyle(e).display !== 'none' && e.getBoundingClientRect().width > 0;
  return { W: innerWidth, H: innerHeight, items: [...document.querySelectorAll('header > *')].filter(vis).map((e) => ({
    cls: e.className || e.tagName, ...r(e),
    // what spills out of its item: drawn over a neighbour
    spill: [...e.querySelectorAll('*')].filter(vis).filter((c) => { const a = r(c), b = r(e); return a.left < b.left - 1 || a.right > b.right + 1; })
      .map((c) => c.className.baseVal ?? c.className) })) };
};
async function header(browser) {
  const app = await startApp({ demos: true, config: ':auth {:trust-headers true}' });
  try {
    const ops = `[[:graph-set {:title "Очень длинное название графа о планшетах, панелях и всём, что на них не помещается"}] [:node-set "a" {:title "Тема" :status :accepted}]]`;
    const r = await fetch(app.base + 'api/graph/append', { method: 'POST', headers: { 'content-type': 'application/edn', ...WHO },
      body: `{:graph "${LONG}" :after 0 :create true :events ${learning(`[{:ev/id "l0" :ev/ns "${LONG}" :ev/actor "t" :ev/ts 1 :ev/type :change :ops ${ops}}]`)}}` });
    if (!r.ok) throw new Error('seeding the long title: ' + r.status + ' ' + await r.text());
    for (const [width, height] of HEADER_SIZES) {
      for (const [gid, hash, what] of [['urn:loretile:demo:guide', '#/graphs', 'the Graphs view, the guide open'], [LONG, '#/', 'a long title']]) {
        const page = await browser.newPage();
        await page.setExtraHTTPHeaders(WHO);
        await page.setCookie({ name: 'loretile-active-role', value: 'reviewer', url: app.base });
        await page.emulate({ viewport: { width, height, deviceScaleFactor: 2, isMobile: true, hasTouch: true }, userAgent: width < 500 ? PHONE : ANDROID });
        await page.goto(app.base, { waitUntil: 'networkidle0' });
        await page.evaluate((g, SEEN) => { localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
          SEEN.forEach((k) => localStorage.setItem(k, '1'));
          localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "x" :server? true}]`);
          localStorage.setItem('loretile-graph', `"${g}"`); sessionStorage.setItem('loretile-graph', `"${g}"`); }, gid, SEEN);
        await page.goto(app.base + hash, { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
        await page.waitForSelector('header .graph-name', { timeout: 15000 }).catch(() => {});
        await sleep(800);
        const m = await page.evaluate(headerBoxes);
        const at = `top bar ${width}×${height}, ${what}`;
        const hit = (a, b) => a.left < b.right - 0.5 && b.left < a.right - 0.5 && a.top < b.bottom - 0.5 && b.top < a.bottom - 0.5;
        const pairs = [];
        m.items.forEach((a, i) => m.items.slice(i + 1).forEach((b) => hit(a, b) && pairs.push(`${a.cls} × ${b.cls}`)));
        check(m.items.length >= 4 && !pairs.length, `${at}: no two items intersect (${pairs.join(', ') || m.items.map((x) => x.cls).join(' | ')})`);
        check(m.items.every((b) => b.left >= -0.5 && b.right <= m.W + 0.5 && b.top >= 0), `${at}: every item is inside the viewport`);
        const spilt = m.items.filter((x) => x.spill.length);
        check(!spilt.length, `${at}: nothing spills out of its item (${spilt.map((x) => x.cls + ': ' + x.spill.join(' ')).join('; ')})`);
        if (gid !== LONG) check(m.items.some((x) => /hats/.test(x.cls)), `${at}: the hats are there`);
        const acct = await page.evaluate(() => { const b = document.querySelector('header .account-btn');
          const shown = (s) => { const e = b?.querySelector(s); return !!e && getComputedStyle(e).display !== 'none' && e.getBoundingClientRect().width > 0; };
          return b && { title: b.title, text: b.textContent, label: b.getAttribute('aria-label'),
            avatar: shown('.account-avatar.acting'), dot: shown('.role-dot'), w: b.querySelector('.account-avatar').getBoundingClientRect().width }; });
        check(acct && /someone\.with\.a\.long\.name@example\.com/.test(acct.title) && /Reviewer/.test(acct.title),
          `${at}: the account button's title holds the full address and the role (${acct && acct.title.replace(/\n/g, ' / ')})`);
        check(acct && acct.avatar && acct.dot && acct.text === 'SW' && acct.w >= 32 && acct.w <= 36 && /«Reviewer»/.test(acct.label),
          `${at}: the round initials avatar only, the role's ring and dot, the label names it (${JSON.stringify(acct && { ...acct, title: undefined })})`);
        SHOTS && await page.screenshot({ path: `${SHOTS}/header-${width}x${height}-${gid === LONG ? 'long' : 'guide'}.png`, clip: { x: 0, y: 0, width, height: 140 } });
        await page.close();
      }
    }
  } finally { await app.stop(); }
}

async function readOnlyPopup(browser) {
  const app = await startApp({ demos: true });
  try {
    for (const [width, height, ua] of [[600, 1000, ANDROID], [390, 844, PHONE], [1280, 800, ANDROID]]) {
      const page = await browser.newPage();
      await page.emulate({ viewport: { width, height, deviceScaleFactor: 2, isMobile: width < 1000, hasTouch: true }, userAgent: ua });
      await page.evaluateOnNewDocument((SEEN) => { localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1')); }, SEEN);
      await page.goto(app.base + '#/g/' + encodeURIComponent('urn:loretile:demo:sql') + '/c/select', { waitUntil: 'networkidle0' });
      await app.loaded(page);
      await page.waitForSelector('.gpopup .panel-head', { timeout: 15000 }).catch(() => {});
      await sleep(800);
      const at = `read-only node window ${width}×${height}`;
      const m = await page.evaluate(() => {
        const r = (e) => { const b = e.getBoundingClientRect(); return { left: b.left, right: b.right, top: b.top, bottom: b.bottom, w: b.width }; };
        const pn = document.querySelector('.gpopup .panel');
        return { W: innerWidth, H: innerHeight, ro: !!document.querySelector('.app.read-only'),
          tools: ['.pt-min', '.pt-max', '.pt-close'].map((s) => { const e = document.querySelector('.gpopup ' + s); return e && r(e); }),
          body: pn && { oy: getComputedStyle(pn).overflowY, sh: pn.scrollHeight, ch: pn.clientHeight } };
      });
      check(m.ro, `${at}: the graph is read-only (a demo original)`);
      check(m.tools.every((b) => b && b.w > 0 && b.left >= 0 && b.right <= m.W + 0.5 && b.top >= 0 && b.bottom <= m.H + 0.5),
        `${at}: minimize, maximize and close are drawn inside the viewport (${JSON.stringify(m.tools.map((b) => b && Math.round(b.w)))})`);
      check(m.body && m.body.oy === 'auto' && m.body.sh > m.body.ch, `${at}: the body is the part that scrolls (${JSON.stringify(m.body)})`);
      // its head's buttons — copy link, minimize, maximize, close — one row: one size, one centre line (the title's
      // first line), one gap (Denis 2026-12-24 from the tablet: «the icons by the popup a bit off»)
      const hd = await page.evaluate(() => {
        const bs = ['.node-link', '.pt-min', '.pt-max', '.pt-close'].map((s) => document.querySelector('.gpopup .panel-head ' + s)).filter(Boolean).map((e) => e.getBoundingClientRect());
        const h2 = document.querySelector('.gpopup .panel-head h2'); const hb = h2.getBoundingClientRect(); const lh = parseFloat(getComputedStyle(h2).lineHeight);
        const svg = ['.node-link', '.pt-min', '.pt-max', '.pt-close'].every((s) => document.querySelector('.gpopup .panel-head ' + s + ' svg'));
        return { n: bs.length, w: bs.map((b) => b.width), h: bs.map((b) => b.height), cy: bs.map((b) => b.top + b.height / 2), gaps: bs.slice(1).map((b, i) => b.left - bs[i].right),
          line: hb.top + lh / 2, svg, head: (() => { const r = document.querySelector('.gpopup .panel-head').getBoundingClientRect(); return { x: r.x, y: r.y, width: r.width, height: Math.min(r.height, 90) }; })() };
      });
      const spread = (xs) => Math.max(...xs) - Math.min(...xs);
      check(hd.n === 4 && hd.svg && spread(hd.w) <= 1 && spread(hd.h) <= 1 && spread(hd.cy) <= 1 && spread(hd.gaps) <= 1 && Math.abs(hd.cy[0] - hd.line) <= 1,
        `${at}: the head's four buttons are icons of one size, on one centre line with the title's first, equally spaced (${JSON.stringify({ w: hd.w, cy: hd.cy.map(Math.round), gaps: hd.gaps, line: Math.round(hd.line), svg: hd.svg })})`);
      if (SHOTS) await page.screenshot({ path: `${SHOTS}/popup-head-${width}.png`, clip: hd.head });
      await page.click('.gpopup .pt-min'); await sleep(400);
      const h = await page.evaluate(() => document.querySelector('.gpopup').getBoundingClientRect().height);
      check(h < 90, `${at}: minimize shrinks it to its title strip (${Math.round(h)} px)`);
      SHOTS && await page.screenshot({ path: `${SHOTS}/readonly-popup-${width}x${height}.png` });
      await page.evaluate(() => cljs.core.reset_BANG_(loretile.ui.win_size, cljs.core.keyword('normal')));
      await page.close();
    }
  } finally { await app.stop(); }
}

(async () => {
  const app = await startApp({});
  await app.seed('demo', graph());
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu', '--lang=ru'] });
  try {
    for (const [name, width, height, ua, dpr = 2] of process.env.ONLY === 'header' ? [] : SIZES) {
      const page = await browser.newPage();
      page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      await page.emulate({ viewport: { width, height, deviceScaleFactor: dpr, isMobile: true, hasTouch: true }, userAgent: ua });
      await page.goto(app.base, { waitUntil: 'networkidle0' });
      await page.evaluate((g, SEEN) => { localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
        SEEN.forEach((k) => localStorage.setItem(k, '1'));
        localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Планшет" :server? true}]`);
        localStorage.setItem('loretile-graph', `"${g}"`); sessionStorage.setItem('loretile-graph', `"${g}"`); }, G, SEEN);
      await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 3, { timeout: 30000 }).catch(() => {});
      await sleep(800);
      const at = `${name} ${width}×${height}`;
      let m = await page.evaluate(measure);
      check(m.rail.length >= 5 && m.rail.every((b) => inView(b, m)), `${at}: every rail button is in view (${m.rail.filter((b) => !inView(b, m)).map((b) => b.cls).join(' ') || m.rail.length})`);
      check(inView(m.chat, m), `${at}: the assistant's button is fully visible`);
      const hit = (a, b) => a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
      const covered = m.rail.filter((b) => m.tools.some((x) => hit(b, x)));
      check(m.tools.length > 0 && !covered.length, `${at}: no rail button lies under the map's tools (${covered.map((b) => b.cls).join(' ') || m.tools.length + ' tools'})`);
      check(m.scroll <= m.H + 1 && m.scrollW <= m.W + 1, `${at}: the map page does not scroll (${m.scroll} / ${m.H})`);
      SHOTS && await page.screenshot({ path: `${SHOTS}/${name}-map.png` });

      await page.tap('.rail .nav-chat');
      await page.waitForSelector('.chat .composer', { timeout: 10000 });
      await sleep(400);
      m = await page.evaluate(measure);
      check(inView(m.composer, m), `${at}: the empty assistant's composer is in view (${Math.round(m.composer?.bottom)} / ${m.H})`);
      check(m.scroll <= m.H + 1, `${at}: the page with the assistant open does not scroll (${m.scroll} / ${m.H})`);
      SHOTS && await page.screenshot({ path: `${SHOTS}/${name}-chat-empty.png` });

      // a long conversation: forty messages, some of several paragraphs
      await page.evaluate(() => {
        const kw = cljs.core.keyword, long = 'Длинный ответ ассистента о графе, его темах и связях между ними. '.repeat(6);
        const ms = Array.from({ length: 40 }, (_, i) => cljs.core.PersistentArrayMap.fromArray(
          [kw('who'), kw(i % 2 ? 'llm' : 'user'), kw('text'), i % 2 ? long : `Вопрос номер ${i}?`], true));
        cljs.core.reset_BANG_(loretile.chat.msgs, cljs.core.vec(ms));
      });
      await sleep(600);
      m = await page.evaluate(measure);
      check(inView(m.composer, m), `${at}: with a long conversation the composer is in view (${Math.round(m.composer?.bottom)} / ${m.H})`);
      check(m.scroll <= m.H + 1, `${at}: with a long conversation the page does not scroll (${m.scroll} / ${m.H})`);
      SHOTS && await page.screenshot({ path: `${SHOTS}/${name}-chat-long.png` });
      await page.evaluate(() => cljs.core.reset_BANG_(loretile.chat.msgs, cljs.core.PersistentVector.EMPTY));
      await page.close();
    }
    await app.stop();
    await header(browser);
    await readOnlyPopup(browser);
  } finally { await browser.close(); await app.stop(); }
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
