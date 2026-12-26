// Ontology includes in the app (wiki/Ontology-Includes.md slices 3–4). A small
// ontology publishes 1.0.0 from its «Versions»; another includes it from its
// «Includes» section (Preview, then Apply); on its map the included type carries
// its prefix badge and offers no write, its popup says «From …, version 1.0.0»
// with no edit control; «Hide included» takes it off the map (remembered);
// the source deleted, the include keeps its copy and says so;
// a newer version is offered and taken with Preview; «Remove» drops it; the
// Graphs view says the source is «included by 1».
// Usage: node test/includes-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const CORE = 'urn:test:inc:core', OPS = 'urn:test:inc:ops';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const post = (path, body, auth) => fetch(app.base + path, { method: 'POST',
    headers: { ...(auth ? { authorization: 'Bearer t' } : {}), 'content-type': 'application/json' }, body: JSON.stringify(body) });
  const patch = (body) => post('api/patch', body, true).then((r) => r.json());
  check((await patch({ graph: CORE, id: 'c1', create: { title: 'Core', ontology: 'ontology' },
    nodes: [{ id: 'Team', title: 'Team' }] })).stored, 'a small ontology');
  check((await patch({ graph: OPS, id: 'o1', create: { title: 'Ops', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service' }] })).stored, 'an ontology to include it');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  const open = async (g, hash = '#/ontology', keep) => {
    await page.evaluate((g, a, b, keep) => {
      if (!keep) { localStorage.clear(); sessionStorage.clear(); }
      localStorage.setItem('loretile-locale', 'en');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${a}" :title "Core" :ontology "ontology"} {:id "${b}" :title "Ops" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', `"${g}"`); sessionStorage.setItem('loretile-graph', `"${g}"`);
    }, g, CORE, OPS, keep);
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.goto(app.base + hash, { waitUntil: 'networkidle0' }); await sleep(800);
  };
  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => null);
  const previewApply = async (what) => {
    await page.waitForSelector('.include-result', { timeout: 8000 }).catch(() => null);
    check(!!(await page.$('.include-ok')), what + ': the preview says nothing breaks — ' + (await text('.include-result')));
    await page.click('.include-apply'); await sleep(1500);
  };

  // --- the source publishes 1.0.0 from its «Versions» --------------------------------
  await open(CORE);
  await page.click('.publish-version-open'); await sleep(200);
  await page.click('.publish-version'); await sleep(900);
  check(/1\.0\.0/.test(await text('.version-list') || ''), 'Core 1.0.0 published');

  // --- Ops includes it from «Includes» ---------------------------------------------------
  await open(OPS);
  check(/Nothing included yet/.test(await text('.includes') || ''), 'nothing included yet');
  await page.click('.include-open'); await sleep(300);
  await page.select('.include-graph', CORE);
  await page.waitForSelector('.include-version', { timeout: 5000 }).catch(() => null);
  await page.click('.include-preview');
  await previewApply('include Core 1.0.0');
  check(/urn:test:inc:core:1\.0\.0/.test(await text('.include-row') || ''), 'the include listed with its version: ' + await text('.include-row'));

  // --- the map: a badge, no write chips; the popup read-only ---------------------------
  await open(OPS, '#/', true);
  const badges = await page.$$eval('.node .pack-badge', (xs) => xs.map((x) => x.textContent));
  check(JSON.stringify(badges) === '["core"]', 'the included type carries its prefix badge: ' + JSON.stringify(badges));
  await page.goto(app.base + '#/c/' + encodeURIComponent('core/Team'), { waitUntil: 'networkidle0' }); await sleep(800);
  const origin = await text('.include-origin');
  check(/From «Core», version 1\.0\.0/.test(origin || ''), 'the popup says where it comes from: ' + origin);
  const editable = await page.$$eval('.panel.included .pt-edit, .panel.included .pt-rm, .panel.included .chip-x', (xs) => xs.filter((x) => x.offsetParent !== null).length);
  check(!!(await page.$('.panel.included')) && editable === 0, 'no edit control in its popup');
  const chips = await page.$$eval('.node.selected .orbit-del, .node.selected .orbit-link', (xs) => xs.length);
  check(chips === 0, 'no link or remove chip on it on the map');

  // --- «Hide included», remembered ---------------------------------------------------------
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(500);
  await page.click('.nav-included'); await sleep(600);
  check((await page.$$('.node .pack-badge')).length === 0, 'hidden: no included node on the map');
  check(/urn:test:inc:ops/.test(await page.evaluate(() => localStorage.getItem('loretile-hide-included')) || ''), 'remembered in this browser');
  await page.click('.nav-included'); await sleep(600);
  check((await page.$$('.node .pack-badge')).length === 1, 'shown again');

  // --- a newer version: offered, previewed, taken -----------------------------------------
  check((await patch({ graph: CORE, id: 'c2', nodes: [{ id: 'Site', title: 'Site' }] })).stored, 'Core grows by a type');
  const pub = await post('api/graph/publish', { graph: CORE, version: '1.1.0' });
  check(pub.ok, 'Core 1.1.0 published');
  await open(OPS);
  check(/newer version 1\.1\.0/.test(await text('.include-row') || ''), 'a newer version offered: ' + await text('.include-row'));
  await page.click('.include-update');
  await previewApply('update to 1.1.0');
  check(/core:1\.1\.0/.test(await text('.include-row') || ''), 'pinned at 1.1.0: ' + await text('.include-row'));

  // --- «included by 1» in the Graphs view -------------------------------------------------
  await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(900);
  const rowMeta = await page.$$eval('.entity-row', (rs) => rs.map((r) => r.textContent).filter((t) => /^Core/.test(t.trim())).join(' | '));
  check(/included by 1/.test(rowMeta), 'the source says it is included: ' + rowMeta);

  // --- the source deleted: the pinned copy kept, and said so ------------------------------
  check((await post('api/graph/delete', { graph: CORE })).ok, 'Core deleted while Ops includes it');
  await open(OPS);
  check(/not on this server, or you have no access to it; the copy is kept/.test(await text('.include-row') || ''), 'the include says its source is gone: ' + await text('.include-row'));
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(600);
  check((await page.$$('.node .pack-badge')).length === 2, 'its declarations stay on the map');

  // --- remove (its source gone: nothing to read, only what to drop) ----------------------
  await page.goto(app.base + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(800);
  await page.click('.include-remove');
  await previewApply('remove Core');
  check(/Nothing included yet/.test(await text('.includes') || ''), 'removed');

  await browser.close();
  await app.stop();
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
