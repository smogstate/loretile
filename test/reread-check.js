// A long document whose parts name the same things again (novice walk
// 2026-12-11: «Правка не сохранена: Уже предложено или уже есть» in red while
// the chat said «Пропущено: 12»). What the graph or the pile already holds is
// dropped BEFORE it is written — no refused write, no banner — and counted in
// the chat's «Пропущено». Part 2 of the mock re-proposes part 1's first topic
// and its first link, and every part names one of its topics twice.
// Usage: node test/reread-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const G = require('./lib/graphs');
const fs = require('fs');
const path = require('path');
const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

// 10 page-marked pages × ~2.5k chars → two parts
const FIXTURE = path.join(__dirname, 'fixture-reread.txt');
fs.writeFileSync(FIXTURE, Array.from({ length: 10 }, (_, i) =>
  `[стр. ${i + 1}] Topic ${i + 1} ` + 'lorem ipsum dolor sit amet '.repeat(92)).join('\n'));

(async () => {
  const app = await startApp();
  const browser = await puppeteer.launch({ executablePath: CHROME, headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  let refused = 0;
  page.on('response', (r) => { if (r.status() === 422) refused++; });
  await page.setViewport({ width: 1280, height: 800 });
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.fetch = (url, opts) => {
      if (!String(url).endsWith('api/llm')) return orig(url, opts);
      const body = JSON.parse(opts.body);
      const user = body.messages[0].content;
      let text;
      if (body.system.includes('Выдели из присланного')) {
        const pages = [...user.matchAll(/\[стр\. (\d+)\]/g)].map((m) => m[1]);
        const c = (p) => ({ id: 't-' + p, type: 'Concept', title: 'Тема ' + p, definition: 'Определение ' + p, evidence: '[стр. ' + p + '] Topic ' + p });
        // the first page's topic in every part, and the part's first topic twice
        text = JSON.stringify({ concepts: [c(1), ...pages.map(c), c(pages[0])], note: 'ok' });
      } else {
        // the same link in every batch, twice
        const e = { from: 't-1', to: 't-2', type: 'requires', why: 'одно до другого' };
        text = JSON.stringify({ edges: [e, e] });
      }
      return Promise.resolve(new Response(JSON.stringify({ content: [{ type: 'text', text }] }), { status: 200 }));
    };
  });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); { const g = 'urn:loretile:graph:t' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); } localStorage.setItem('loretile-locale', 'ru');
    ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'].forEach((k) => localStorage.setItem(k, '1'));
  });
  await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await app.loaded(page);

  await (await page.$('.composer input[type=file]')).uploadFile(FIXTURE);
  for (let i = 0; i < 40 && !(await page.$('.card-triage')); i++) await sleep(250);
  await G.passTriage(page);
  let banner = '';
  for (let i = 0; i < 120 && (await page.$('.intake-progress')); i++) {
    banner = banner || await page.$eval('div.error', (e) => e.textContent).catch(() => '');
    await sleep(250);
  }
  await sleep(500);
  banner = banner || await page.$eval('div.error', (e) => e.textContent).catch(() => '');
  const said = await page.$eval('.msgs', (e) => e.textContent);
  check(banner === '', 'no red banner while or after reading: ' + banner.slice(0, 90));
  check(refused === 0, `nothing written twice — no refused write (${refused} refused)`);
  check(/Не предложено повторно: \d+/.test(said), 'the chat counts what it skipped');
  const log = await page.evaluate(() => loretileLog());
  const proposed = new Set([...log.matchAll(/\[:node-set "(t-\d+)" \{[^{}]*:status :proposed/g)].map((m) => m[1]));
  check(proposed.size === 10, `every page's topic proposed once (${proposed.size} of 10)`);
  check((log.match(/\[:edge-set "t-1" :requires "t-2"/g) || []).length === 1, 'the repeated link proposed once');
  const pile = await page.evaluate(() => cljs.core.count(cljs.core.deref(loretile.chat.cards)));
  check(pile === 11, `one card per topic and the link in the pile (${pile})`);

  await browser.close();
  await app.stop();
  try { fs.unlinkSync(FIXTURE); } catch (_) {}
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})();
