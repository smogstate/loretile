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
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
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

  // a property the type does not declare (2026-12-03, «when I click the provenance
  // property I get an error»): a node stored under older rules — the projection
  // replays a log guard-less — holds `provenance`, which Service does not declare.
  // Its popup lists it apart, an unrelated edit is stored, and it can be removed.
  {
    const { DatabaseSync } = require('node:sqlite');
    const db = new DatabaseSync(require('path').join(app.dir, 'loretile.sqlite3'));
    db.exec('PRAGMA busy_timeout = 5000');
    db.prepare(`UPDATE nodes SET data = json_set(data, '$.properties."''provenance"', 'web') WHERE graph = ? AND id = 's1' AND to_seq IS NULL`).run(DATA);
    db.close();
  }
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.goto(app.base + '#/c/s1', { waitUntil: 'networkidle0' }); await sleep(800);
  const stray = () => page.$$eval('.node-props .fields-stray .stray-row', (rs) => rs.map((r) => r.textContent.trim()));
  check(JSON.stringify(await stray()) === JSON.stringify(['provenanceweb']) && /Нет в типе/.test(await page.$eval('.node-props .fields-stray', (e) => e.textContent)),
    'the popup lists the undeclared property under «Нет в типе»: ' + JSON.stringify(await stray()));
  check(!(await page.$$eval('.node-props .fields-form .field-name', (ls) => ls.some((l) => l.firstChild.textContent === 'provenance'))), 'and not as a field of the form');
  await (await fieldInput('replicas')).evaluate((e) => { e.focus(); e.select(); });
  await page.keyboard.type('3'); await page.keyboard.press('Enter'); await sleep(900);
  check(/"s1" \{:properties \{"replicas" 3\}\}/.test(await app.events(DATA)) && !(await page.$('.error')),
    'an unrelated field is stored beside it: ' + (await page.$eval('.error', (e) => e.textContent).catch(() => 'no banner')));
  await page.click('.node-props .fields-stray .stray-x'); await sleep(900);
  check(/"s1" \{:properties \{"provenance" nil\}\}/.test(await app.events(DATA)) && !(await page.$('.node-props .fields-stray')),
    'removing it is stored, and the section goes');

  // the ontology graph edited while the graph bound to it is not loaded here: the
  // copy waits for that graph's seed — no «not loaded» banner after every edit
  await page.evaluate((o) => localStorage.setItem('loretile-graph', `"${o}"`), ONT);
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.goto(app.base + '#/c/Service', { waitUntil: 'networkidle0' }); await sleep(800);
  await page.click('.node-props .prop-learnable'); await sleep(2000);
  const banner = await page.$eval('.error', (e) => e.textContent).catch(() => '');
  check(!banner, 'an edit of the ontology raises no banner: ' + banner);
  const ontoHead = (await app.events(ONT)).match(/:ev\/id "([^"]+)"/g).pop().slice(8, -1);
  check((await app.events(DATA)).includes(`:ontology-version "${ontoHead}"`), 'and the bound graph took the new copy');

  // an ontology graph's declarations (2026-12-03, «Fields property rendered as
  // json»): a type's `fields` as rows — name, value type in words, required —
  // editable, stored as the same property; a refusal of the model check in
  // words; a free property holding an object as pretty JSON; a relation's
  // fields alike. And the relation chips' × (same day, «needs better
  // alignment»): centred on the chip, the chip's width kept by the ring.
  {
    const DEC = 'urn:test:decls';
    check((await patch({ graph: DEC, id: 'x1', create: { title: 'Decls', ontology: 'ontology' },
      nodes: [{ id: 'semver', type: 'value-type', title: 'SemVer', properties: { base: 'text', pattern: '^[0-9]+[.][0-9]+$' } },
              { id: 'Named', type: 'interface', title: 'Named', properties: { fields: { name: { value: 'text', required: true } } } },
              { id: 'Thing', title: 'Thing', properties: { identity: 'name', meta: { owner: 'ops', tags: ['a', 'b'] }, fields: {
                env: { value: 'text', enum: ['dev', 'prod'], labels: { prod: 'Production' } },
                size: { value: 'integer', min: 0 }, version: { value: 'semver' } } } },
              { id: 'Place', title: 'Place' }],
      edges: [{ from: 'Thing', relation: 'implements', to: 'Named' },
              { from: 'Thing', relation: 'runs-in', to: 'Place', label: 'работает в', properties: { fields: { since: { value: 'date-time' } } } }] })).stored,
      'an ontology graph with declared fields, a value type, an interface and a relation with a field');
    const thing = async () => (await (await app.op('node', { graph: DEC, id: 'Thing' })).json());
    // the projection's JSON marks a string with a leading «'» (a keyword with «:»)
    const dec = (v) => typeof v === 'string' ? v.replace(/^'/, '') : Array.isArray(v) ? v.map(dec)
      : v && typeof v === 'object' ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k.replace(/^'/, ''), dec(x)])) : v;
    const props = async () => dec(JSON.parse((await thing()).node[1]).properties || {});
    await page.evaluate((o) => {
      localStorage.setItem('loretile-graphs', `[{:id "${o}" :title "Decls" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', `"${o}"`);
    }, DEC);
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.goto(app.base + '#/c/Thing', { waitUntil: 'networkidle0' }); await sleep(900);
    const rows = () => page.$$eval('.node-props .decl-field', (fs) => fs.map((f) => {
      const sel = f.querySelector('.decl-type');
      return [f.querySelector('.decl-name').value, sel.options[sel.selectedIndex].textContent, f.querySelector('.decl-required input').checked];
    }));
    check(JSON.stringify(await rows()) === JSON.stringify([['env', 'текст', false], ['size', 'целое число', false], ['version', 'SemVer', false]]),
      'the type popup lists its fields as rows, value types in words: ' + JSON.stringify(await rows()));
    const raw = await page.$eval('.panel', (p) => {
      const c = p.cloneNode(true); c.querySelectorAll('.prop-json').forEach((x) => x.remove());
      return c.textContent + [...p.querySelectorAll('input:not(.prop-json), select')].map((i) => i.value).join(' ');
    });
    check(!/[{}]/.test(raw), 'no raw object text anywhere in the popup');
    check(!(await page.$$eval('.node-props .prop-key', (ks) => ks.some((k) => ['fields', 'identity'].includes(k.value)))), 'fields and identity are out of the free grid');
    check(await page.$eval('.node-props .decl-identity-select', (s) => s.value) === 'name', 'the key field is chosen from the fields, the inherited one included');
    check(/name — текст \(Named\)/.test(await page.$eval('.node-props .decl-inherited', (e) => e.textContent)), 'the field its interface brings is named');
    check((await page.$$eval('.node-props .decl-label-input', (is) => is.map((i) => i.value))).join() === ',Production', 'an enum lists its values with their labels');

    // pretty JSON for a free property holding an object; edits round-trip
    const json = () => page.$eval('.node-props textarea.prop-json', (t) => t.value);
    check(await json() === JSON.stringify({ owner: 'ops', tags: ['a', 'b'] }, null, 2), 'a property holding an object is pretty JSON');
    const blurWith = (sel, v) => page.$eval(sel, (t, v) => { t.focus(); t.value = v; t.blur(); }, v);
    await blurWith('.node-props textarea.prop-json', '{"owner": "dev", "n": 2}'); await sleep(900);
    check(JSON.stringify((await props()).meta) === JSON.stringify({ owner: 'dev', n: 2 }), 'an edited object is stored as an object: ' + JSON.stringify((await props()).meta));
    await blurWith('.node-props textarea.prop-json', '{"owner": '); await sleep(600);
    const badMsg = await page.$eval('.node-props .prop-json-bad', (e) => e.textContent).catch(() => 'none');
    check(/не JSON/.test(badMsg) && (await props()).meta.owner === 'dev',
      'text that is no JSON is said, nothing written');

    // edits: a value type, required, a new field, a removal — each the same `fields` property
    const row = (n) => page.evaluateHandle((n) => [...document.querySelectorAll('.node-props .decl-field')].find((f) => f.querySelector('.decl-name').value === n), n);
    await (await row('size')).evaluate((f) => { const s = f.querySelector('.decl-type'); s.value = 'number'; s.dispatchEvent(new Event('change', { bubbles: true })); });
    await sleep(900);
    check(JSON.stringify((await props()).fields.size) === JSON.stringify({ value: 'number', min: 0 }), 'a field\'s value type is stored, its limits kept: ' + JSON.stringify((await props()).fields.size));
    await (await row('env')).evaluate((f) => f.querySelector('.decl-required input').click()); await sleep(900);
    check((await props()).fields.env.required === true && (await props()).fields.env.labels.prod === 'Production', 'required is stored, the rest of the declaration kept');
    await page.type('.node-props .decl-new-name', 'owner'); await page.click('.node-props .decl-add-btn'); await sleep(900);
    check(JSON.stringify((await props()).fields.owner) === JSON.stringify({ value: 'text' }) && (await rows()).some((r) => r[0] === 'owner'), 'a new field is added as text');
    await (await row('version')).evaluate((f) => f.querySelector('.chip-x').click()); await sleep(300);
    check(!!(await page.$('.node-props .decl-field .chip-x.pending')), 'a field\'s × is guarded: the ring first');
    await sleep(6800);
    const after = await props();
    check(!('version' in after.fields) && 'owner' in after.fields && after.fields.env.required, 'when the ring closes the field is gone, the rest kept: ' + Object.keys(after.fields).join());

    // a declaration the model check refuses: in words, nothing written, the row as stored
    await page.evaluate(() => { const b = document.querySelector('.error button'); if (b) b.click(); });
    await (await row('env')).evaluate((f) => { const d = f.querySelector('.decl-extra'); if (d) d.open = true; });
    await blurWith('.node-props .decl-field .decl-pattern', '^(a+)+$'); await sleep(900);
    const refused = await page.$eval('.error', (e) => e.textContent).catch(() => '');
    check(/Онтология не сходится/.test(refused) && /groups/.test(refused) && !('pattern' in (await props()).fields.env),
      'an unsafe pattern is refused with words, nothing written: ' + refused.slice(0, 140));
    check(await (await row('env')).evaluate((f) => !f.querySelector('.decl-pattern') || f.querySelector('.decl-pattern').value === ''), 'and the row shows what is stored');
    await page.evaluate(() => { const b = document.querySelector('.error button'); if (b) b.click(); });

    // the relation chips' ×: centred, a 24 px target, no width change when the ring starts
    const chips = () => page.$$eval('.panel .links .chip', (cs) => cs.map((c) => {
      const r = c.getBoundingClientRect(), x = c.querySelector('.chip-x').getBoundingClientRect();
      return { w: r.width, h: r.height, dy: Math.abs((r.top + r.height / 2) - (x.top + x.height / 2)), xw: x.width, xh: x.height };
    }));
    const c0 = await chips();
    check(c0.length >= 2 && c0.every((c) => c.dy <= 1.5), 'every relation chip\'s × is centred on it: ' + JSON.stringify(c0.map((c) => c.dy)));
    check(c0.every((c) => c.xw >= 24 && c.xh >= 24 && c.h < 30), 'a ≥ 24 px target that does not grow the chip: ' + JSON.stringify(c0.map((c) => [c.xw, c.xh, c.h])));
    await page.click('.panel .links .chip .chip-x'); await sleep(300);
    const c1 = await chips();
    check(c1.every((c, i) => Math.abs(c.w - c0[i].w) < 0.5 && Math.abs(c.h - c0[i].h) < 0.5), 'the countdown ring changes no chip\'s size: ' + JSON.stringify([c0.map((c) => c.w), c1.map((c) => c.w)]));
    await page.click('.panel .links .chip .chip-x.pending'); await sleep(200);

    // a relation's fields: the same rows under its chip
    await page.evaluate(() => [...document.querySelectorAll('.panel .links .chip')].find((c) => /Place/.test(c.textContent)).querySelector('.chip-props').click());
    await sleep(500);
    const erows = await page.$$eval('.edge-props .decl-field', (fs) => fs.map((f) => { const s = f.querySelector('.decl-type'); return [f.querySelector('.decl-name').value, s.options[s.selectedIndex].textContent]; }));
    check(JSON.stringify(erows) === JSON.stringify([['since', 'дата и время']]), 'a relation\'s fields are rows too: ' + JSON.stringify(erows));
    check(!(await page.$$eval('.edge-props .prop-key', (ks) => ks.some((k) => k.value === 'fields'))), 'and out of the edge\'s free grid');
  }

  await browser.close();
  await app.stop();
  console.log(failures ? `TYPED FIELDS CHECK FAILED: ${failures}` : 'TYPED FIELDS CHECK OK');
  process.exit(failures ? 1 : 0);
})();
