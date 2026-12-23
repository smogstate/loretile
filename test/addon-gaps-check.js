// An add-on's problems shown as gaps (wiki/Flow.md § 14, E13): a tiny fake
// add-on answers POST /problems; the server ([:addons]) asks it once per graph
// head, and the app shows what it says beside its own gaps — in the node
// popup, on the ontology page and in the assistant's gaps card — each marked
// with the add-on's name. An add-on that is down shows nothing.
// Usage: node test/addon-gaps-check.js
const http = require('http');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:addon:onto', DATA = 'urn:test:addon:defs';

(async () => {
  const asked = [];
  const addon = http.createServer((req, res) => {
    let b = ''; req.on('data', (d) => { b += d; });
    req.on('end', () => {
      // it carries no packages (GET /packages, asked at the server's start): 404
      if (req.url.startsWith('/packages')) { res.writeHead(404); return res.end(); }
      asked.push([JSON.parse(b), req.headers.authorization]);
      res.setHeader('content-type', 'application/json');
      res.end(JSON.stringify([{ node: 's1', text: 'Step S1 has no outcome row', severity: 'error' },
                              { text: 'No release published yet' }]));
    });
  });
  await new Promise((ok) => addon.listen(0, '127.0.0.1', ok));
  const port = addon.address().port;

  const app = await startApp({ config: `:api {:token "t"} :addons {"flow" {:url "http://127.0.0.1:${port}" :token "addon-token"}}` });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Steps', ontology: 'ontology' },
    nodes: [{ id: 'Step', title: 'Step', properties: { fields: { outcome: { value: 'text' } } } }] })).stored, 'an ontology');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Definitions', ontology: ONT },
    nodes: [{ id: 's1', type: 'Step', title: 'S1' }, { id: 's2', type: 'Step', title: 'S2' }] })).stored, 'a definitions graph');

  const op = await app.op('addon-problems', { graph: DATA }).then((r) => r.json());
  check(op.problems.length === 2 && op.problems.every((p) => p.addon === 'flow') && op.problems[1].severity === 'warning',
    'POST /api/graph/addon-problems: the add-on\'s problems, each marked with its name: ' + JSON.stringify(op));
  check(asked.length === 1 && asked[0][0].graph === DATA && asked[0][1] === 'Bearer addon-token', 'the add-on is asked with {graph} and its token');
  await app.op('addon-problems', { graph: DATA });
  check(asked.length === 1, 'asked once per graph head');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((d, o) => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Definitions" :ontology "${o}"} {:id "${o}" :title "Steps" :ontology "ontology"}]`);
    localStorage.setItem('loretile-graph', `"${d}"`);
  }, DATA, ONT);
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);
  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');

  await page.goto(app.base + '#/c/s1', { waitUntil: 'networkidle0' }); await sleep(800);
  const pop = await text('.panel .addon-gaps');
  check(/Step S1 has no outcome row/.test(pop) && /flow/.test(pop), 'the node popup shows its add-on problem, marked «flow»: ' + pop);
  check(!/No release/.test(pop), 'only the problems about that node');
  check(await page.$('.panel .addon-gaps .addon-error') !== null, 'an error is coloured as one');
  await page.goto(app.base + '#/c/s2', { waitUntil: 'networkidle0' }); await sleep(600);
  check(await page.$('.panel .addon-gaps') === null, 'a node the add-on names nothing of shows no add-on gaps');

  await page.goto(app.base + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(800);
  const onto = await text('.addon-section');
  check(/No release published yet/.test(onto) && /S1/.test(onto) && /\(2\)/.test(onto), 'the ontology page lists both, the node\'s a link: ' + onto);

  await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(800);
  const card = await text('.card-gaps');
  check(/No release published yet/.test(card) && /flow/.test(card), 'the gaps card shows them too: ' + card);

  // the add-on goes down: no problems, nothing broken (a new head asks again)
  await new Promise((ok) => addon.close(ok));
  check((await patch({ graph: DATA, id: 'd2', nodes: [{ id: 's3', type: 'Step', title: 'S3' }] })).stored, 'the graph changes (a new head)');
  const t0 = Date.now();
  const down = await app.op('addon-problems', { graph: DATA }).then((r) => r.json());
  check(down.problems.length === 0 && Date.now() - t0 < 3000, 'an add-on that is down answers no problems, within its timeout');
  check(/add-on flow did not answer/.test(app.log()), 'and it is logged once');

  await browser.close(); await app.stop();
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
