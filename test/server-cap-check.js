// The server's daily cap on AI model calls ([:llm :daily-tokens], LLM_DAILY_TOKENS;
// loretile.server.llm-cap): every call through api/llm is counted on the server,
// one whose worst case would cross the cap is refused with 429 and a code the
// app says in its own words; Settings shows the server's cap beside the browser's.
// A call the provider refused (429, 503) or never reached costs nothing — a day of
// refusals closed the cap for everyone (2026-12-25); one sent and never answered may
// have been billed and stays counted.
// Usage: node test/server-cap-check.js (it starts the server: test/lib/app.js)
const http = require('http');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

// the gateway: refuses with `mode`'s status, or takes the call and hangs up unanswered
let mode = 429, asked = 0;
const gateway = http.createServer((req, res) => {
  req.on('data', () => {});
  req.on('end', () => {
    asked++;
    if (mode === 'hangs up') return req.socket.destroy();
    res.writeHead(mode, { 'content-type': 'application/json' });
    res.end('{"error":{"type":"rate_limit_error"}}');
  });
});

(async () => {
  await new Promise((ok) => gateway.listen(0, '127.0.0.1', ok));
  const app = await startApp({ env: { LLM_DAILY_TOKENS: '6000', LLM_URL: `http://127.0.0.1:${gateway.address().port}/v1/messages` } });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);
  const usage = () => page.evaluate(() => fetch('api/llm/usage', { method: 'POST' }).then((r) => r.json()));
  const chat = (max) => page.evaluate((max) => loretile.llm.chat_BANG_('система', 'вопрос', { 'max-tokens': max })
    .then(() => 'sent').catch((e) => e.message), max);

  let u = await usage();
  check(u.used === 0 && u.cap === 6000 && /T00:00:00Z$/.test(u.resets), 'POST /api/llm/usage: nothing used today, the cap, when it resets');
  check((await page.evaluate(() => fetch('api/llm/usage').then((r) => r.status))) === 405, 'only POST reads it');

  const refused = [];
  for (const m of [429, 429, 429, 401, 503]) { mode = m; refused.push(await chat(4000)); }
  u = await usage();
  check(asked >= 5 && refused.every((m) => m !== 'sent') && u.used === 0, `five calls the provider refused count nothing: ${u.used}`);
  mode = 'hangs up';
  const first = await chat(4000);
  u = await usage();
  check(first !== 'sent' && u.used > 4000 && u.used < 4500, 'a call sent and never answered is counted on the server (its worst case)');
  const r = await page.evaluate(() => fetch('api/llm', { method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ model: 'test', max_tokens: 4000, messages: [] }) }).then(async (r) => ({ status: r.status, body: await r.json() })));
  check(r.status === 429 && r.body.error === 'llm-daily-cap' && r.body.cap === 6000, 'past the cap: 429 with its code');
  const second = await chat(4000);
  check(/на этом сервере исчерпан/.test(second) && /00:00 UTC/.test(second), 'the app says it in the person\'s words: ' + second);
  check((await usage()).used === u.used, 'a refused call costs nothing');

  await page.goto(BASE + '#/settings', { waitUntil: 'networkidle0' }); await sleep(600);
  const shown = await page.$eval('.budget .server-cap', (e) => e.textContent).catch(() => '');
  check(/На этом сервере/.test(shown) && /из 6\s000/.test(shown), 'Settings shows the server\'s cap beside the browser\'s: ' + shown);

  await app.stop();
  gateway.close();
  const gone = await startApp({ env: { LLM_DAILY_TOKENS: '6000' } });   // 127.0.0.1:9: no connection
  for (let i = 0; i < 3; i++) await fetch(gone.base + 'api/llm', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ model: 'test', max_tokens: 4000, messages: [] }) });
  const g = await fetch(gone.base + 'api/llm/usage', { method: 'POST' }).then((r) => r.json());
  check(g.used === 0, 'a gateway that cannot be reached: nothing sent, nothing counted: ' + g.used);
  await browser.close();
  await gone.stop();
  console.log(failures ? 'SERVER CAP CHECK FAILED' : 'SERVER CAP CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
