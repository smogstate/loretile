// An ontology's palette (Denis 2026-12-23: «Colour schemes selectable in the ontology»): the types without a
// colour of their own take the ontology graph's `:palette` (calm by default) — here and in every data graph on
// it, carried in its copy by the server. On #/ontology of the ontology graph: one section, five schemes each
// shown by its eight hues; choosing «Vivid» writes one change; the data graph's uncoloured type is recoloured,
// a type with its own colour keeps it. Usage: node test/type-palette-check.js (it starts the server: test/lib/app.js).
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const ONT = 'urn:test:ontology:pal', DATA = 'urn:test:pal';
const SEEN = ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'];
(async () => {
  const app = await startApp({});
  const patch = async (b) => { const r = await fetch(app.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(b) });
    if (!r.ok) throw new Error('patch failed: ' + r.status + ' ' + await r.text()); };
  await patch({ graph: ONT, id: 'o1', create: { title: 'Pal model', ontology: 'ontology' },
    nodes: [{ id: 'Alpha', title: 'Alpha' }, { id: 'Beta', title: 'Beta', color: '#cc0000' }], edges: [{ from: 'Alpha', relation: 'uses', to: 'Beta', label: 'uses' }] });
  await patch({ graph: DATA, id: 'd1', create: { title: 'Pal data', ontology: ONT },
    nodes: [{ id: 'a1', type: 'Alpha', title: 'A one' }, { id: 'b1', type: 'Beta', title: 'B one' }], edges: [{ from: 'a1', relation: 'uses', to: 'b1' }] });
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 820 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  const open = async (g, title, onto) => {
    await page.evaluate((g, title, onto, SEEN) => { localStorage.setItem('loretile-locale', 'ru'); SEEN.forEach((k) => localStorage.setItem(k, '1'));
      localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "${title}" :ontology "${onto}" :server? true}]`); localStorage.setItem('loretile-graph', `"${g}"`); sessionStorage.setItem('loretile-graph', `"${g}"`); }, g, title, onto, SEEN);
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  };
  const fills = () => page.evaluate(() => Object.fromEntries([...document.querySelectorAll('svg.graph .node')].map((g) =>
    [g.querySelector(':scope > title').textContent, getComputedStyle(g.querySelector('.node-body')).fill])));
  const root = (v) => page.evaluate((v) => getComputedStyle(document.documentElement).getPropertyValue(v).trim(), v);
  const rgb = (hex) => `rgb(${parseInt(hex.slice(1, 3), 16)}, ${parseInt(hex.slice(3, 5), 16)}, ${parseInt(hex.slice(5, 7), 16)})`;
  try {
    await open(DATA, 'Pal data', ONT);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 2, { timeout: 30000 });
    const f0 = await fills();
    check(f0['A one'] === rgb(await root('--pal-calm-1')), `an uncoloured type takes the calm palette by default (${f0['A one']})`);
    check(f0['B one'] === 'rgb(204, 0, 0)', `a type with its own colour keeps it (${f0['B one']})`);

    await open(ONT, 'Pal model', 'ontology');
    await page.goto(app.base + '#/ontology', { waitUntil: 'networkidle0' });
    await page.waitForSelector('.palette-section', { timeout: 15000 });
    const sw = await page.evaluate(() => [...document.querySelectorAll('.palette')].map((p) => p.querySelectorAll('.swatch').length));
    check(sw.length === 5 && sw.every((n) => n === 8), `the ontology page offers five schemes, each by its eight hues (${JSON.stringify(sw)})`);
    check(await page.evaluate(() => document.querySelector('.palette.on input').value) === 'calm', 'calm is the one chosen');
    await page.click('.palette input[value="vivid"]'); await sleep(1500);
    const ev = await (await fetch(app.base + 'api/graph/events', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ graph: ONT }) })).text();
    check(/:palette "vivid"/.test(ev), 'choosing «Vivid» writes the palette on the ontology graph');

    await sleep(1500);
    await open(DATA, 'Pal data', ONT);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length >= 2, { timeout: 30000 });
    let f1 = await fills();
    for (let i = 0; i < 20 && f1['A one'] !== rgb(await root('--pal-vivid-1')); i++) { await sleep(1000); f1 = await fills(); }
    check(f1['A one'] === rgb(await root('--pal-vivid-1')), `the data graph's uncoloured type is recoloured (${f1['A one']})`);
    check(f1['B one'] === 'rgb(204, 0, 0)', `its coloured type keeps its colour (${f1['B one']})`);
  } finally { await browser.close(); await app.stop(); }
  console.log(failures ? `${failures} FAILED` : 'PALETTE CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
