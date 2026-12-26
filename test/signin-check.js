// A sign-in in front of the server that ended (2026-12-16: a site behind a
// company SSO proxy showed «No connection» every morning — overnight the
// proxy's session ended and it redirected every request to its login page,
// which the browser refuses inside the page; a reload fixed it). Here the
// proxy is played by request interception: every api/ request is answered
// with a redirect to a login page. The banner says the sign-in ended and
// offers «Sign in again» — not «No connection», nor one after the other as the
// pulls go on; a real network failure still says «No connection»; when
// requests go through again the banner goes by itself. A proxy whose login page
// is on the same site: the browser would read that page as the answer — an edit
// is not taken for stored.
// Usage: node test/signin-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: false });
  await app.seed('demo', '[{:ev/id "e1" :ev/ns "urn:loretile:graph:demo" :ev/actor "a" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Граф"}]]}]');
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:demo" :title "Граф" :server? true}]');
      localStorage.setItem('loretile-graph', '"urn:loretile:graph:demo"');
    });
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(800);
    const banner = () => page.$eval('div.error .error-text', (e) => e.textContent).catch(() => '');

    // the proxy's session ends: every api/ request is redirected to its login page
    let mode = 'login';
    await page.setRequestInterception(true);
    page.on('request', (req) => {
      if (mode === 'here' && /\/login$/.test(req.url())) return req.respond({ status: 200, contentType: 'text/html', body: '<!doctype html><title>Sign in</title>' });
      if (mode === 'here' && /\/api\//.test(req.url())) return req.respond({ status: 302, headers: { location: app.base + 'login' }, body: '' });
      if (!/\/api\//.test(req.url())) return req.continue();
      if (mode === 'login') return req.respond({ status: 302, headers: { location: 'https://login.example.invalid/authorize' }, body: '' });
      if (mode === 'down') return req.abort('failed');
      return req.continue();
    });
    // the next pull fails (the tab becoming visible asks at once)
    await page.evaluate(() => loretile.sync.sync_BANG_(cljs.core.deref(loretile.store.current)));
    await page.waitForFunction(() => { const e = document.querySelector('div.error .error-text'); return e && /вход закончился/.test(e.textContent); }, { timeout: 15000 }).catch(() => {});
    check(/Ваш вход закончился/.test(await banner()), 'a sign-in page answering: the banner says the sign-in ended: ' + await banner());
    check((await page.$$eval('div.error button.retry', (bs) => bs.map((b) => b.textContent))).join() === 'Войти снова', 'with «Войти снова», not «Повторить»');
    // the pulls go on failing: the banner says the same, never «No connection» in between
    await page.evaluate(() => { window.__said = new Set();
      new MutationObserver(() => window.__said.add(document.querySelector('div.error .error-text')?.textContent || '')).observe(document.body, { subtree: true, childList: true, characterData: true }); });
    for (let i = 0; i < 3; i++) { await page.evaluate(() => loretile.sync.sync_BANG_(cljs.core.deref(loretile.store.current))); await sleep(700); }
    const said = await page.evaluate(() => [...window.__said].filter((s) => !/вход закончился/.test(s)));
    check(said.length === 0, 'the next pulls do not change it: ' + (said.join(' | ') || 'steady'));

    // a real network failure stays «No connection»
    await page.evaluate(() => cljs.core.reset_BANG_(loretile.store.last_error, null));
    mode = 'down';
    await page.evaluate(() => loretile.sync.sync_BANG_(cljs.core.deref(loretile.store.current)));
    await page.waitForFunction(() => document.querySelector('div.error .error-text'), { timeout: 15000 }).catch(() => {});
    await sleep(800);
    check(/Нет связи/.test(await banner()), 'the server out of reach: still «No connection»: ' + await banner());

    // requests go through again: the banner goes by itself on the next pull
    mode = 'ok';
    await page.evaluate(() => loretile.sync.sync_BANG_(cljs.core.deref(loretile.store.current)));
    await sleep(1500);
    check(await banner() === '', 'requests go through again: the banner goes by itself');

    // the login page on the same site
    mode = 'here';
    const answer = await page.evaluate(() => loretileAppend('{:ev/type :change :ops [[:graph-set {:title "Другое имя"}]]}'));
    check(/:signed-out/.test(answer || ''), 'a login page on the same site is no answer: the edit is not taken for stored: ' + answer);
    await sleep(500);
    check(/Ваш вход закончился/.test(await banner()), 'and the banner says the sign-in ended: ' + await banner());
  } finally {
    await browser.close(); await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nSIGN-IN CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
