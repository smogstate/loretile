// Published versions (wiki/Ontology-Includes.md § 2.0, slice 1b). The ontology
// page's «Versions»: «Publish version…» offers 1.0.0, publishes it and lists it;
// after a type is removed the next minor is offered and REFUSED with its reason
// in words; a major then publishes. A data graph's page: «Publish release»
// lists r1; a graph PINNED to 2.0.0 (E20) says so, with no sync banner or move;
// GET api/graphs names each graph's latest version.
// Usage: node test/versions-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:versions:services', DATA = 'urn:test:versions:fleet', PIN = 'urn:test:versions:frozen';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}', });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service' }, { id: 'Team', title: 'Team' }, { id: 'Host', title: 'Host' }],
    edges: [{ from: 'Service', relation: 'owned-by', to: 'Team', label: 'принадлежит' }] })).stored, 'an ontology');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [{ id: 's1', type: 'Service', title: 'Сервис' }, { id: 't1', type: 'Team', title: 'Платформа' }] })).stored, 'a data graph on it');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  const open = async (g) => {
    await page.evaluate((g, d, o, p) => {
      localStorage.clear(); sessionStorage.clear(); localStorage.setItem('loretile-locale', 'en');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}"} {:id "${o}" :title "Сервисы" :ontology "ontology"} {:id "${p}" :title "Заморожен" :ontology "${o}"}]`);
      localStorage.setItem('loretile-graph', `"${g}"`); sessionStorage.setItem('loretile-graph', `"${g}"`);
    }, g, DATA, ONT, PIN);
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.goto(app.base + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(700);
  };
  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => null);
  const versions = () => page.$$eval('.version-row .version-number', (xs) => xs.map((x) => x.textContent));
  const publish = async (num) => {
    await page.click('.publish-version-open'); await sleep(200);
    const offered = await page.$eval('.version-input', (i) => i.value);
    if (num) { await page.$eval('.version-input', (i) => i.select()); await page.type('.version-input', num); }
    await page.click('.publish-version'); await sleep(800);
    return offered;
  };

  // --- an ontology publishes 1.0.0 ---------------------------------------------------
  await open(ONT);
  check((await text('.versions h3')) === 'Versions', 'the ontology page has «Versions»');
  check(/Nothing published yet/.test(await text('.versions') || ''), 'none yet');
  check((await publish()) === '1.0.0', 'the first number offered is 1.0.0');
  check(JSON.stringify(await versions()) === '["1.0.0"]', '1.0.0 listed: ' + JSON.stringify(await versions()));

  // --- a removal: the next minor refused in words, a major published ---------------------
  check((await patch({ graph: ONT, id: 'o2', remove: { nodes: ['Host'] } })).stored, 'a type removed');
  await open(ONT);
  const offered = await publish();
  check(offered === '1.1.0', 'the next minor offered: ' + offered);
  const refusal = await text('.version-refusal');
  check(/major version \(2\.0\.0\)/.test(refusal || '') && /removed: Host/.test(refusal || ''), 'refused with its reason in words: ' + refusal);
  await page.$eval('.version-input', (i) => i.select()); await page.type('.version-input', '2.0.0');
  await page.click('.publish-version'); await sleep(800);
  check(JSON.stringify(await versions()) === '["2.0.0","1.0.0"]', 'the major published, newest first: ' + JSON.stringify(await versions()));

  // --- a data graph's release ---------------------------------------------------------
  await open(DATA);
  check((await text('.versions h3')) === 'Releases', 'a data graph has «Releases»');
  await page.click('.publish-release'); await sleep(800);
  check(JSON.stringify(await versions()) === '["r1"]', 'r1 listed: ' + JSON.stringify(await versions()));

  // --- E20: a graph pinned to 2.0.0 says so, with no sync banner and no move ------------
  const pinned = await fetch(app.base + 'api/graph/create-pinned', { method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ graph: PIN, ontology: ONT + ':2.0.0', title: 'Заморожен' }) }).then((r) => r.text());
  check(/:pinned-ontology/.test(pinned), 'a pinned graph created: ' + pinned);
  await open(PIN);
  const note = await text('.pinned-note');
  check(/Pinned to «Сервисы» 2\.0\.0/.test(note || ''), 'its ontology page names the pin: ' + note);
  check(!(await page.$('.rebind-open')) && !(await page.$('.sync-refused')), 'no move, no sync banner');

  const listed = await fetch(app.base + 'api/graphs').then((r) => r.text());
  check(/:version "2\.0\.0"/.test(listed) && /:version "r1"/.test(listed), 'GET api/graphs names each graph\'s latest version');

  await browser.close();
  await app.stop();
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
