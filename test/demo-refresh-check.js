// A release that changes a demo's shipped log replaces the original at start
// (2026-12-10: the site kept the one-course guide after 0.107.0 split it in
// two). A browser holding the old rows of the original, open, gets the new
// ones without a reload: the server's pull answers «fetch it whole» (:reset)
// — the replaced log's head may be lower than the rows held, its events
// changed under the same ids.
// Usage: node test/demo-refresh-check.js
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ROOT = path.join(__dirname, '..');
const G = 'urn:loretile:demo:platform';

(async () => {
  // the app's public/ copied (the server serves no file outside it: no symlink)
  // with a demo/ of our own: the platform's log a file we change
  const pub = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-pub-'));
  for (const f of fs.readdirSync(path.join(ROOT, 'public'))) {
    if (f !== 'demo' && f !== 'models') fs.cpSync(path.join(ROOT, 'public', f), path.join(pub, f), { recursive: true, dereference: true });
  }
  fs.mkdirSync(path.join(pub, 'demo'));
  for (const f of fs.readdirSync(path.join(ROOT, 'kg/demo')).filter((f) => f.endsWith('.edn'))) {
    fs.copyFileSync(path.join(ROOT, 'kg/demo', f), path.join(pub, 'demo', f));
  }
  const shipped = path.join(pub, 'demo', 'platform.ru.edn');
  const app = await startApp({ demos: true, fixtures: false, env: { SERVER_PUBLIC_DIR: pub } });
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    const errors = [];
    page.on('pageerror', (e) => { errors.push(e.message); console.log('PAGE ERROR', e.message); });
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument((g) => {
      if (!sessionStorage.getItem('seeded')) {
        localStorage.clear(); sessionStorage.setItem('seeded', '1');
        localStorage.setItem('loretile-locale', 'ru');
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
        localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Платформа" :server? true}]`);
        localStorage.setItem('loretile-graph', `"${g}"`);
      }
    }, G);
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' });
    await app.loaded(page);
    const onMap = (t) => page.evaluate((t) => [...document.querySelectorAll('svg.graph .node')].some((n) => n.textContent.includes(t)), t);
    const waitFor = async (f, ms) => { for (let t = 0; t < ms; t += 500) { if (await f()) return true; await sleep(500); } return false; };
    check(await waitFor(() => onMap('Команда платежей'), 10000), 'the original is open, its topic on the map');

    // a release with a changed log: the node renamed, later links gone — fewer events than the rows held
    const lines = fs.readFileSync(shipped, 'utf8').split('\n');
    const changed = lines.map((l) => l.replaceAll(':title "Команда платежей"', ':title "Команда платежей и касс"'));
    fs.writeFileSync(shipped, changed.slice(0, changed.length - 6).join('\n') + '\n');
    await app.down();
    await app.up();
    check(/demo graph urn:loretile:demo:platform replaced/.test(app.log()), 'the server replaced the original at start');
    const t0 = Date.now();
    check(await waitFor(() => onMap('Команда платежей и касс'), 30000),
      `the open page shows the new log without a reload (${Math.round((Date.now() - t0) / 1000)} s)`);
    const heads = await page.evaluate((g) => {
      const s = window.loretile.store;
      return s.seed_head(g);
    }, G);
    const events = await app.events(G);
    const n = (events.match(/:ev\/id /g) || []).length;
    check(heads === n, `the page stands at the new head (${heads} = ${n} events)`);
    check(errors.length === 0, 'no page error');
  } finally {
    await browser.close();
    await app.stop();
    fs.rmSync(pub, { recursive: true, force: true });
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
