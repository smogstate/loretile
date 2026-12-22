// Personal fields and records in the app (wiki/Flow.md § 2.5, § 14: E14, E8):
// a `personal: true` field's value is kept in the server's vault — the typed
// form shows it to a viewer, marked «personal», a value typed there is stored
// the same way, and the graph's exported log holds only references. A record
// type's node, written by a client, opens read-only in the popup (no review,
// no edit) and is left out of the default map.
// Usage: node test/personal-fields-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:people:onto', DATA = 'urn:test:people:data';
const KEY = Buffer.from([...Array(32).keys()]).toString('base64');

(async () => {
  const app = await startApp({ config: ':api {:token "t"}', env: { VAULT_KEY: KEY } });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'People', ontology: 'ontology' },
    nodes: [{ id: 'Customer', title: 'Customer', properties: { fields: { name: { value: 'text' },
                                                                         email: { value: 'text', pattern: '^[^@]+@[^@]+$', personal: true } } } },
            { id: 'Run', title: 'Run', properties: { record: true, fields: { step: { value: 'text' } } } }] })).stored, 'an ontology with a personal field and a record type');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Customers', ontology: ONT },
    nodes: [{ id: 'c1', type: 'Customer', title: 'Anna', properties: { name: 'Anna', email: 'anna@bank.de' } },
            { id: 'r1', type: 'Run', title: 'Run one', properties: { step: 'check' } }] })).stored, 'a customer and a record, written by a client');
  check(!/anna@bank\.de/.test(await app.events(DATA)) && /"email" \{"vault" "v-/.test(await app.events(DATA)), 'the log holds a reference, never the value');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((d, o) => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'en');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Customers" :ontology "${o}"} {:id "${o}" :title "People" :ontology "ontology"}]`);
    localStorage.setItem('loretile-graph', `"${d}"`);
  }, DATA, ONT);
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(800);
  const fieldInput = (name) => page.evaluateHandle((n) => {
    const row = [...document.querySelectorAll('.node-props .field-name')].find((l) => l.dataset.field === n);
    return row && row.closest('.field-head').nextElementSibling;
  }, name);

  {
    const titles = await page.evaluate(() => [...document.querySelectorAll('svg.graph g.node')].map((g) => g.textContent).join(' | '));
    check(/Anna/.test(titles) && !/Run one/.test(titles), 'the default map shows the customer, not the record: ' + titles);
  }

  await page.goto(app.base + '#/c/c1', { waitUntil: 'networkidle0' }); await sleep(1200);
  const email = await fieldInput('email');
  check(await email.evaluate((e) => e.value) === 'anna@bank.de', 'the typed form shows the personal value to a viewer');
  check(await page.evaluate(() => /personal/.test([...document.querySelectorAll('.node-props .field-name')].find((l) => l.dataset.field === 'email').textContent)),
    'the field is marked «personal»');
  await email.evaluate((e) => { e.focus(); e.select(); });
  await page.keyboard.type('anna@neu.de'); await page.keyboard.press('Enter'); await sleep(1200);
  const log = await app.events(DATA);
  check(!/anna@neu\.de/.test(log) && (log.match(/"email" \{"vault" "v-/g) || []).length === 2, 'a value typed in the form is stored in the vault, a new reference in the log');
  await page.goto(app.base + '#/c/r1', { waitUntil: 'networkidle0' }); await page.goto(app.base + '#/c/c1', { waitUntil: 'networkidle0' }); await sleep(1200);
  check(await (await fieldInput('email')).evaluate((e) => e.value) === 'anna@neu.de', 'and read back');
  const found = await app.op('vault', { graph: DATA, op: 'find', field: 'email', value: 'anna@neu.de' }).then((r) => r.json());
  check(JSON.stringify(found.nodes) === '["c1"]', 'an exact value finds its node: ' + JSON.stringify(found));

  // the record: read-only, no review
  await page.goto(app.base + '#/c/r1', { waitUntil: 'networkidle0' }); await sleep(800);
  check(await page.$('.panel.record .record-note') !== null, 'a record says it is one');
  check(/check/.test(await page.$eval('.record-props', (e) => e.textContent).catch(() => '')), 'its fields as written');
  check(await page.$('.panel .review-row') === null
        && await page.evaluate(() => [...document.querySelectorAll('.panel.record input, .panel.record textarea, .panel.record select')].every((e) => e.offsetParent === null)),
    'no review, no input shown');

  await browser.close(); await app.stop();
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
