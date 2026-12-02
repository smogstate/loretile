// Typed fields in the app (wiki/Typed-Ontology.md, loretile.fields): an enum's
// <select> shows each value's label in the app's locale and writes the raw
// value; a list of enum values is a set of checkboxes, written as a list in the
// declaration's order (min / max items judged by the write check); the map's
// filter offers a declared number's range and an enum's values and dims the
// nodes outside. The ontology and the data go in over the API.
// Usage: node test/typed-fields-check.js
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:services', DATA = 'urn:test:fleet';
const labels = { dev: { ru: 'Разработка', en: 'Development' }, prod: 'Production' };

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Services', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: {
      env: { value: 'text', enum: ['dev', 'stage', 'prod'], labels },
      regions: { value: 'list', distinct: true, max: 2, items: { value: 'text', enum: ['eu', 'us', 'asia'], labels: { eu: { ru: 'Европа', en: 'Europe' } } } },
      replicas: { value: 'integer', min: 0 } } } }] })).stored, 'an ontology whose enums carry labels');
  const bad = await patch({ graph: ONT, id: 'o2', nodes: [{ id: 'Job', title: 'Job', properties: { fields: { kind: { value: 'text', enum: ['a'], labels: ['a'] } } } }] });
  check(!bad.stored, 'labels that are no object are refused in the ontology graph');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [{ id: 's0', type: 'Service', title: 'Ноль' },
            { id: 's1', type: 'Service', title: 'Альфа', properties: { env: 'dev', replicas: 1 } },
            { id: 's2', type: 'Service', title: 'Бета', properties: { env: 'prod', replicas: 5 } },
            { id: 's3', type: 'Service', title: 'Гамма', properties: { env: 'stage', replicas: 10 } }] })).stored, 'a data graph with four services');
  const schema = await fetch(app.base + 'api/schema', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify({ graph: DATA, type: 'Service' }) }).then((r) => r.ok ? r.json() : null).catch(() => null);
  {
    const env = schema.properties && schema.properties.env;
    check(env && env.enum.join() === 'dev,stage,prod' && env['x-enum-labels'].prod === 'Production', 'JSON Schema keeps the raw enum, labels as x-enum-labels');
  }

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((d, o) => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done']) localStorage.setItem(k, '1');
    localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}"} {:id "${o}" :title "Services" :ontology "ontology"}]`);
    localStorage.setItem('loretile-graph', `"${d}"`);
  }, DATA, ONT);
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);
  const fieldInput = (name) => page.evaluateHandle((n) => {
    const row = [...document.querySelectorAll('.node-props .field-name')].find((l) => l.firstChild.textContent === n);
    return row && row.nextElementSibling;
  }, name);

  // the enum's select: labels shown, the raw value written
  await page.goto(app.base + '#/c/s0', { waitUntil: 'networkidle0' }); await sleep(800);
  const env = await fieldInput('env');
  const opts = await env.evaluate((e) => [...e.options].map((o) => [o.value, o.textContent]));
  check(JSON.stringify(opts.slice(1)) === JSON.stringify([['dev', 'Разработка'], ['stage', 'stage'], ['prod', 'Production']]),
    'the select shows each label in the locale, falling back to the raw value: ' + JSON.stringify(opts));
  await env.select('prod'); await sleep(800);
  check(/"s0" \{:properties \{"env" "prod"\}\}/.test(await app.events(DATA)), 'choosing «Production» writes "prod"');

  // a list of enum values: checkboxes, a list in the declaration's order
  const regions = await fieldInput('regions');
  check(await regions.evaluate((e) => e.classList.contains('field-choices') && e.querySelectorAll('input[type=checkbox]').length === 3
                                     && /Европа/.test(e.textContent)), 'a list of enum values is a set of checkboxes, labelled');
  const tick = async (label) => { await page.evaluate((l) => [...document.querySelectorAll('.node-props .field-choices label')].find((x) => x.textContent.trim() === l).querySelector('input').click(), label); await sleep(800); };
  await tick('us'); await tick('Европа');
  check(/"regions" \["eu" "us"\]/.test(await app.events(DATA)), 'ticked us then eu, the list is written as ["eu" "us"]');
  await tick('asia'); await sleep(200);
  const err = await page.$eval('.error', (e) => e.textContent).catch(() => '');
  check(!/"regions" \[[^\]]*"asia"/.test(await app.events(DATA)) && /regions/.test(err), 'a third value past max 2 is refused by the write check: ' + err.slice(-120));
  check(!(await page.evaluate(() => [...document.querySelectorAll('.node-props .field-choices label')].find((x) => x.textContent.trim() === 'asia').querySelector('input').checked)),
    'and its box is unticked again');

  // the map's filter: a declared number's range, an enum's values
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(900);
  const dimmed = () => page.$$eval('.node', (ns) => ns.filter((n) => n.classList.contains('filtered-out')).map((n) => ['Ноль', 'Альфа', 'Бета', 'Гамма'].find((t) => n.textContent.includes(t))).sort().join(','));
  await page.click('.nav-filter'); await sleep(200);
  await page.select('.filter-card .filter-key', 'replicas'); await sleep(200);
  await page.type('.filter-card .filter-lo', '4'); await sleep(300);
  check(await dimmed() === 'Альфа,Ноль', 'replicas from 4: the nodes below or without it are dimmed (' + await dimmed() + ')');
  await page.type('.filter-card .filter-hi', '6'); await sleep(300);
  check(await dimmed() === 'Альфа,Гамма,Ноль', 'and to 6: the one above too (' + await dimmed() + ')');
  await page.select('.filter-card .filter-key', 'env'); await sleep(200);
  check(!(await page.$('.node.filtered-out')), 'another key starts over');
  const choices = await page.$$eval('.filter-card .filter-choices label', (ls) => ls.map((l) => l.textContent.trim()));
  check(choices.join() === 'Разработка,stage,Production', 'an enum field offers its values, labelled: ' + choices.join());
  await page.evaluate(() => [...document.querySelectorAll('.filter-card .filter-choices label')].find((l) => /Production/.test(l.textContent)).querySelector('input').click());
  await sleep(300);
  check(await dimmed() === 'Альфа,Гамма', 'env = prod dims the others (' + await dimmed() + ')');
  check(!(await page.$('.filter-card .filter-note')), 'a graph held whole says nothing about a window');
  await page.click('.filter-card .filter-clear'); await sleep(200);
  check(!(await page.$('.node.filtered-out')), 'and clearing it brings them back');

  await browser.close();
  await app.stop();
  console.log(failures ? `TYPED FIELDS CHECK FAILED: ${failures}` : 'TYPED FIELDS CHECK OK');
  process.exit(failures ? 1 : 0);
})();
