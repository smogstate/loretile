// A notice never covers something a person can press (2026-12-25: after a
// split the 8 s «Тема разделена на 2 · Отменить» lay over the popup's
// Deprecate and took its click). The column's place is the layout's (CSS,
// wiki/Code.md § NOTICES): with a notice and peer pills showing, on every
// screen below, at 1280, 820 and 390 px, no control's centre is the column's.
// Screens: the map; a node's popup scrolled to its foot, maximised and
// minimised; the assistant with its composer, maximised; the filter panel; a
// view's bar; the add dialog; the Graphs view scrolled to its last rows' «⋯».
// (The Processes views: processes-check.) SHOTS=<dir> saves each screen there.
// Usage: node test/notice-cover-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const G = require('./lib/graphs');
const N = require('./lib/notice');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(BASE, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);
    await G.openSql(page, BASE); await app.loaded(page); await G.makeCopy(page);   // its duplicate: the popup offers its writes
    const set = (atom, v) => page.evaluate((a, v) => cljs.core.reset_BANG_(a.split('.').reduce((o, k) => o[k], window), cljs.core.keyword(v)), atom, v);
    const go = async (hash) => { await page.evaluate((h) => { location.hash = h; }, hash); await sleep(900); };
    const at = async (label, prepare) => {
      await prepare();
      await N.show(page); await sleep(500);
      const c = await N.covered(page);
      check(c.length === 0, `${label}: no control under the notice or the pills${c.length ? ' — ' + c.join(', ') : ''}`);
      if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/${label.replace(/[^\w]+/g, '-')}.png` });
    };

    for (const [w, h, mobile] of [[1280, 900, false], [820, 1180, true], [390, 844, true]]) {
      await page.setViewport({ width: w, height: h, isMobile: mobile, hasTouch: mobile }); await sleep(400);
      const px = `${w}px`;
      await set('loretile.ui.win_size', 'normal'); await set('loretile.chat.size', 'normal');
      await at(`${px} the map`, () => go('#/'));
      await at(`${px} a node's popup, at its foot`, async () => {
        await go('#/c/limit');
        await page.evaluate(() => { const p = document.querySelector('.gpopup .panel'); if (p) p.scrollTop = 1e6; }); await sleep(200);
      });
      await at(`${px} the popup maximised`, () => set('loretile.ui.win_size', 'max'));
      await at(`${px} the popup minimised`, () => set('loretile.ui.win_size', 'min'));
      await set('loretile.ui.win_size', 'normal');
      await at(`${px} the assistant and its composer`, () => go('#/chat'));
      await at(`${px} the assistant maximised`, () => set('loretile.chat.size', 'max'));
      await set('loretile.chat.size', 'normal');
      await at(`${px} the filter panel`, async () => { await go('#/'); await page.click('.nav-filter'); await sleep(300); });
      await page.keyboard.press('Escape'); await sleep(200);
      await at(`${px} a view's bar`, async () => {
        await go('#/');
        await page.evaluate(() => loretile.scene.draft_BANG_(cljs.reader.read_string('[{:step "unreviewed"}]'))); await sleep(600);
      });
      await page.evaluate(() => loretile.scene.home_BANG_()).catch(() => {});
      await at(`${px} the add dialog`, async () => { await go('#/'); await page.evaluate(() => document.querySelector('.rail .nav-add').click()); await page.waitForSelector('.modal'); });
      await page.keyboard.press('Escape'); await sleep(200);
      await at(`${px} the Graphs view, at its last rows`, async () => { await go('#/graphs'); await page.evaluate(() => window.scrollTo(0, 1e6)); await sleep(300); });
    }
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `NOTICE COVER CHECK FAILED (${failures})` : 'NOTICE COVER CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
