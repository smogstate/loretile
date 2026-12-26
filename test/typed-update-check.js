// Updating a typed node's properties against the ontology's COMPOSED schema
// (wiki/Typed-Ontology.md; the server half is server/test/…/typed_update_test.clj,
// over the same model): value types built on value types, an interface extending
// another, a type implementing two interfaces that declare one field, a type
// narrowing an inherited field, lists of a value type and of enum values, a map
// with nested fields, an identity on a value-type field. Checked here:
// - the JSON Schema of a type (POST /api/schema, `types.Service`, ajv) and POST
//   /api/validate give one verdict on the same objects;
// - the popup's LIVE check (loretile.fields/check) and the server agree on every
//   rule the live check claims (required, integer, min / max of a length or a
//   value, pattern, enum, date-time) — lengths in characters (an emoji is one),
//   `$` the end of a text, \s a no-break space too;
// - the popup: a misfit is said under the field and nothing is written; what only
//   the server knows (an identity taken) is refused, said, and taken back; a nested
//   field edited in the JSON tree is judged by its declaration; a misfit stored
//   under older rules does not block an unrelated edit; «not in the type» lists an
//   undeclared property; a graph moved to a narrower copy checks with it at once.
// Usage: node test/typed-update-check.js
const puppeteer = require('puppeteer-core');
const Ajv2020 = require('ajv/dist/2020');
const { startApp, live } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:typed:onto', DATA = 'urn:test:typed:data';
const SERVICE = {
  level: { max: 4 }, code: { value: 'short-code' },
  email: { value: 'text', pattern: '^[a-z]+@[a-z]+[.][a-z]{2,6}$' },
  city: { value: 'text', pattern: '^[A-Za-z\\s]+$' },
  tags: { value: 'list', items: 'tag', distinct: true, min: 1, max: 3 },
  regions: { value: 'list', items: { value: 'text', enum: ['eu', 'us', 'asia'] }, distinct: true },
  limits: { value: 'map', fields: { cpu: { value: 'percent', required: true }, mem: { value: 'integer', min: 1 }, note: { value: 'text', nullable: true } } },
  since: { value: 'date-time' }, ratio: { value: 'number', min: 0, max: 1, nullable: true },
};
const ontology = {
  nodes: [
    { id: 'code', type: 'value-type', title: 'Code', properties: { base: 'text', pattern: '^[A-Z]{2,4}-[0-9]{1,4}$', min: 4, max: 9, example: 'AB-12' } },
    { id: 'short-code', type: 'value-type', title: 'Short code', properties: { base: 'code', max: 6, example: 'AB-1' } },
    { id: 'percent', type: 'value-type', title: 'Percent', properties: { base: 'integer', min: 0, max: 100, example: 50 } },
    { id: 'tag', type: 'value-type', title: 'Tag', properties: { base: 'text', min: 1, max: 8, pattern: '^[a-z]+$' } },
    { id: 'Named', type: 'interface', title: 'Named', properties: { fields: { name: { value: 'text', required: true, min: 2, max: 40 }, code: { value: 'code' } } } },
    { id: 'Coded', type: 'interface', title: 'Coded', properties: { fields: { code: { required: true }, name: { max: 30 } } } },
    { id: 'Ranked', type: 'interface', title: 'Ranked', properties: { fields: { level: { value: 'integer', min: 0, max: 10 },
      status: { value: 'text', enum: ['draft', 'active', 'retired'], labels: { draft: 'Draft', active: { ru: 'Активен', en: 'Active' }, retired: 'Retired' } } } } },
    { id: 'Strict', type: 'interface', title: 'Strict', properties: { fields: { level: { min: 1, max: 5, required: true }, status: { enum: ['draft', 'active'], required: true } } } },
    { id: 'Service', title: 'Service', properties: { identity: 'code', fields: SERVICE } },
    { id: 'Team', title: 'Team', properties: { fields: { size: { value: 'integer', min: 1 } } } }],
  edges: [
    { from: 'Coded', relation: 'extends', to: 'Named' }, { from: 'Strict', relation: 'extends', to: 'Ranked' },
    { from: 'Service', relation: 'implements', to: 'Named' }, { from: 'Service', relation: 'implements', to: 'Coded' },
    { from: 'Service', relation: 'implements', to: 'Strict' }, { from: 'Team', relation: 'implements', to: 'Named' },
    { from: 'Service', relation: 'depends-on', to: 'Service', label: 'depends on', properties: { min: 1, max: 2, fields: { weight: { value: 'percent', required: true }, note: { value: 'text', max: 20 } } } }],
};

(async () => {
  const app = await startApp({});
  const post = (path, body) => fetch(app.base + path, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) })
    .then(async (r) => ({ status: r.status, body: await r.json().catch(() => null) }));
  let n = 0;
  const patch = (body) => post('api/patch', { id: 'p' + (++n), ...body });
  let r = await patch({ graph: ONT, create: { title: 'Typed', ontology: 'ontology' }, ...ontology });
  check(r.status === 200, 'the composed ontology is written: ' + JSON.stringify(r.body).slice(0, 160));
  r = await patch({ graph: DATA, create: { title: 'Fleet', ontology: ONT }, nodes: [
    { id: 's1', type: 'Service', title: 'Payments', properties: { name: 'Payments', code: 'PAY-1', level: 2, status: 'active', limits: { cpu: 50, mem: 2 } } },
    { id: 's2', type: 'Service', title: 'Ops', properties: { name: 'Ops', code: 'OPS-1', level: 1, status: 'draft' } },
    { id: 's3', type: 'Service', title: 'Mail', properties: { name: 'Mail', code: 'ML-7', level: 3, status: 'active' } }] });
  check(r.status === 200, 'a data graph bound to it: ' + JSON.stringify(r.body).slice(0, 160));

  // --- the type's JSON Schema and POST /api/validate: one verdict -------------------
  const ts = await post('api/schema', { graph: DATA, type: 'Service' });
  const ajv = new Ajv2020({ strict: false, allErrors: true });
  const valid = ajv.compile(ts.body);
  const lv = ts.body.properties.level, st = ts.body.properties.status, cd = ts.body.properties.code;
  check(lv.minimum === 1 && lv.maximum === 4 && JSON.stringify(st.enum) === '["draft","active"]' && cd.maxLength === 6 && cd.minLength === 4
        && JSON.stringify(ts.body.required) === '["code","level","name","status"]',
    'the schema is composed narrowest-first: level 1..4, status draft|active, code 4..6, four required: ' + JSON.stringify([lv, st.enum, cd, ts.body.required]));
  const base = { name: 'New', code: 'NEW-1', level: 2, status: 'draft' };
  const objects = [
    ['a whole new Service', base],
    ['status missing', { name: 'New', code: 'NEW-1', level: 2 }],
    ['level 5 (Strict 5, Service 4)', { ...base, level: 5 }], ['level 0 (Ranked 0, Strict 1)', { ...base, level: 0 }],
    ['level 2.5', { ...base, level: 2.5 }], ['level "2"', { ...base, level: '2' }],
    ['status retired (Ranked only)', { ...base, status: 'retired' }],
    ['name of 31 (Coded 30)', { ...base, name: 'x'.repeat(31) }],
    ['name of 30 emoji', { ...base, name: '🚀'.repeat(30) }], ['name of 31 emoji', { ...base, name: '🚀'.repeat(31) }],
    ['code of 8 (short-code 6)', { ...base, code: 'ABCD-123' }], ['code with a final line break', { ...base, code: 'NEW-1\n' }],
    ['code off its pattern', { ...base, code: 'ab-12' }],
    ['city with a no-break space', { ...base, city: 'New York' }], ['city with a digit', { ...base, city: 'N3w' }],
    ['tags', { ...base, tags: ['web', 'api'] }], ['tags repeated', { ...base, tags: ['web', 'web'] }],
    ['a tag past 8', { ...base, tags: ['toolongtag'] }], ['no tags', { ...base, tags: [] }],
    ['regions', { ...base, regions: ['eu', 'asia'] }], ['a region not allowed', { ...base, regions: ['mars'] }],
    ['limits', { ...base, limits: { cpu: 5, note: null } }], ['limits.cpu past percent', { ...base, limits: { cpu: 150 } }],
    ['limits without cpu', { ...base, limits: { mem: 2 } }], ['limits.disk undeclared', { ...base, limits: { cpu: 1, disk: 1 } }],
    ['limits.cpu null (not nullable)', { ...base, limits: { cpu: null } }],
    ['since', { ...base, since: '2026-12-04T10:00:00+02:00' }], ['since no date', { ...base, since: 'soon' }],
    ['since with a final line break', { ...base, since: '2026-12-04\n' }],
    ['ratio', { ...base, ratio: 0.5 }], ['ratio null (nullable, optional)', { ...base, ratio: null }], ['ratio past 1', { ...base, ratio: 1.5 }],
    ['an undeclared property', { ...base, colour: 'red' }],
  ];
  for (const [what, o] of objects) {
    const local = valid(o);
    const v = await post('api/validate', { ontology: ONT, type: 'Service', object: o });
    check(v.status === 200 && v.body.ok === local, `${what}: schema ${local}, /api/validate ${v.body && v.body.ok}`
      + (local ? '' : ' — ' + ajv.errorsText(valid.errors).slice(0, 90)) + (v.body && !v.body.ok ? ' / ' + JSON.stringify(v.body.items[0].problems.map((p) => p.field + ':' + p.rule)) : ''));
  }

  // --- the popup -------------------------------------------------------------------
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((d, o) => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Fleet" :ontology "${o}"} {:id "${o}" :title "Typed"}]`);
    localStorage.setItem('loretile-graph', `"${d}"`);
  }, DATA, ONT);
  await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);

  // the live check in the page vs the server, field by field: the field as the form
  // has it (typing/describe of the graph's copy), the text as typed
  const live = (field, text) => page.evaluate((field, text) => {
    const p = loretile.fold.defined(loretile.store.kg());
    const fs = cljs.core.get(loretile.typing.describe(p, cljs.core.keyword('Service')), cljs.core.keyword('fields'));
    const f = cljs.core.first(cljs.core.filter((x) => cljs.core.get(x, cljs.core.keyword('name')) === field, fs));
    return { why: loretile.fields.check(f, text), base: cljs.core.get(f, cljs.core.keyword('base')) };
  }, field, text);
  const meant = (base, text) => { const s = text.trim(); return s === '' ? null : (base === 'integer' || base === 'number') ? Number(s) : s; };
  const liveCases = [
    ['name', ''], ['name', 'x'], ['name', 'Payments'], ['name', 'x'.repeat(31)], ['name', '🚀'.repeat(30)], ['name', '🚀'.repeat(31)],
    ['code', 'ab-12'], ['code', 'ABCD-123'], ['code', 'A-1'], ['code', 'PAY-7'], ['code', ''],
    ['level', ''], ['level', '0'], ['level', '1'], ['level', '4'], ['level', '5'], ['level', '2.5'], ['level', '1e0'],
    ['status', 'retired'], ['status', 'draft'], ['status', ''],
    ['email', 'ops@acme.io'], ['email', 'Ops@acme'], ['email', ''],
    ['city', 'New York'], ['city', 'New York'], ['city', 'N3w'],
    ['since', '2026-12-04T10:00'], ['since', '2026-12-04'], ['since', 'yesterday'],
    ['ratio', '0.5'], ['ratio', '1.5'], ['ratio', '-0.1'], ['ratio', ''],
  ];
  for (const [field, text] of liveCases) {
    const { why, base: b } = await live(field, text);
    const v = await post('api/validate', { graph: DATA, nodes: [{ id: 's1', properties: { [field]: meant(b, text) } }] });
    check(v.status === 200 && (why === null) === v.body.ok,
      `live check and server agree on ${field} = ${JSON.stringify(text)}: form ${why === null ? 'ok' : '«' + why + '»'}, server ${v.body && v.body.ok}`
      + (v.body && !v.body.ok ? ' ' + JSON.stringify(v.body.items[0].problems.map((p) => p.field + ':' + p.rule)) : ''));
  }

  await page.goto(app.base + '#/c/s1', { waitUntil: 'networkidle0' }); await sleep(800);
  const fieldInput = (name) => page.evaluateHandle((n) => {
    const row = [...document.querySelectorAll('.node-props .field-name')].find((l) => l.dataset.field === n);
    return row && row.closest('.field-head').nextElementSibling;
  }, name);
  const head = (n) => `[...document.querySelectorAll('.node-props .field-name')].find((l) => l.dataset.field === '${n}').closest('.field-head')`;
  const why = (n) => page.evaluate(`(() => { const w = ${head(n)}.parentElement.querySelector('.field-why'); return w ? w.textContent : null; })()`);
  const typeIn = async (n, text) => { const el = await fieldInput(n); await el.evaluate((e) => { e.focus(); e.select(); }); await page.keyboard.type(text); await sleep(400); return el; };
  const blur = async () => { await page.evaluate(() => document.activeElement.blur()); await sleep(900); };
  const props = async (id) => {
    const res = await (await app.op('node', { graph: DATA, id })).json();
    const dec = (v) => typeof v === 'string' ? v.replace(/^'/, '') : Array.isArray(v) ? v.map(dec)
      : v && typeof v === 'object' ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k.replace(/^'/, ''), dec(x)])) : v;
    return dec(JSON.parse(res.node[1]).properties || {});
  };
  const banner = () => page.$eval('.error', (e) => e.textContent).catch(() => '');
  const dismiss = () => page.evaluate(() => { const b = document.querySelector('.error button'); if (b) b.click(); });

  // a session's FIRST edit refused: its banner stays (the author's naming rides along
  // with a session's first edit, and its confirmation used to clear the banner at once)
  await typeIn('code', 'OPS-1'); await blur(); await sleep(2000);
  check(/OPS-1/.test(await banner()), 'the first edit of a session refused: the banner is still there 2 s later: ' + (await banner()).slice(0, 80));
  await dismiss();

  // the composed level: Service's max 4 over Strict's 5, said while typed, nothing written
  check(await page.evaluate(`!!${head('level')}.querySelector('.field-req')`), 'level is required (Strict), «*»');
  await typeIn('level', '5');
  check(await why('level') === 'не больше 4', 'level 5: «не больше 4» — the type\'s own max, not Strict\'s 5: ' + await why('level'));
  await blur();
  check((await props('s1')).level === 2, 'nothing written');
  await typeIn('level', '0');
  check(await why('level') === 'не меньше 1', 'level 0: «не меньше 1» — Strict\'s min over Ranked\'s 0: ' + await why('level'));
  await typeIn('level', '3'); await blur();
  check((await props('s1')).level === 3 && await why('level') === null, 'level 3 is stored');
  const statusOpts = await (await fieldInput('status')).evaluate((e) => [...e.options].map((o) => o.value).filter(Boolean));
  check(JSON.stringify(statusOpts) === '["draft","active"]', 'the status choice offers Strict\'s smaller enum only: ' + JSON.stringify(statusOpts));
  await typeIn('name', '🚀'.repeat(30));
  check(await why('name') === null, '30 emoji fit a max of 30 characters (Coded)');
  await typeIn('name', '🚀'.repeat(31));
  check(await why('name') === 'не больше 30 символов', '31 do not: ' + await why('name'));
  await typeIn('name', 'Payments'); await blur();

  // what only the server knows: an identity taken — refused, said, taken back
  await typeIn('code', 'OPS-1');
  check(await why('code') === null, 'OPS-1 fits code\'s rules: the live check lets it through');
  await blur(); await sleep(400);
  const refusal = await banner();
  check(/OPS-1/.test(refusal) && /s2|Ops/.test(refusal), 'the server refuses it — the key is s2\'s — and says so: ' + refusal.slice(0, 160));
  check((await props('s1')).code === 'PAY-1' && await (await fieldInput('code')).evaluate((e) => e.value) === 'PAY-1',
    'nothing stored, and the input shows the stored code again (taken back)');
  await dismiss();

  // the JSON tree of a map field: a nested value judged by its nested declaration
  const tree = (n) => `${head(n)}.nextElementSibling`;
  // a node's value is folded until opened
  await page.evaluate(`${tree('limits')}.querySelector('.json-fold[aria-expanded="false"]')?.click()`); await sleep(200);
  const rowOf = (n, k) => `[...${tree(n)}.querySelectorAll('.json-row')].find((r) => { const e = r.querySelector('.json-k'); return e && e.textContent === '${k}'; })`;
  const enter = async (text) => { await page.keyboard.type(text); await page.keyboard.press('Enter'); await sleep(900); };
  await page.evaluate(`${rowOf('limits', 'cpu')}.querySelector('.json-v').click()`); await sleep(200);
  await page.keyboard.down('Control'); await page.keyboard.press('a'); await page.keyboard.up('Control');
  await enter('150');
  const nested = await banner();
  check((await props('s1')).limits.cpu === 50 && /limits — cpu: не больше 100/.test(nested) && !/should|at most/.test(nested),
    'limits.cpu 150 (percent: max 100) is refused, said in Russian (the rule\'s code, never malli\'s English): ' + nested.slice(0, 160));
  check(await page.evaluate(`${rowOf('limits', 'cpu')}.querySelector('.json-v').textContent`) === '50', 'and the tree shows 50 again');
  await dismiss();
  await page.evaluate(`${rowOf('limits', 'cpu')}.querySelector('.json-v').click()`); await sleep(200);
  await page.keyboard.down('Control'); await page.keyboard.press('a'); await page.keyboard.up('Control');
  await enter('60');
  check(JSON.stringify((await props('s1')).limits) === '{"cpu":60,"mem":2}', 'limits.cpu 60 is stored, mem kept: ' + JSON.stringify((await props('s1')).limits));

  // a new item or key in the tree is a DRAFT (2026-12-05): nothing is written until it
  // is committed, checked against the item's or the nested field's declaration live;
  // the server's refusal keeps it, its words under it; Escape drops it
  {
    const unfold = async (n) => { if (await page.evaluate(`(() => { const f = ${tree(n)}.querySelector('.json-fold[aria-expanded="false"]'); if (f) f.click(); return !!f; })()`)) await sleep(200); };
    const addIn = async (n) => { await unfold(n); return page.evaluate(`[...${tree(n)}.querySelectorAll('.json-add-row')].filter((r) => r.style.getPropertyValue('--depth') === '0').pop().querySelector('.json-add').click()`); };
    const draft = (n) => page.evaluate(`(() => { const d = ${tree(n)}.querySelector('.json-draft'); if (!d) return null;
      const w = ${tree(n)}.querySelector('.json-draft-why'); const k = d.querySelector('.json-draft-kind');
      return { why: w ? w.textContent : null, kind: k && k.value, focused: d.contains(document.activeElement) && document.activeElement.className }; })()`);
    const retype = async (text) => { await page.keyboard.down('Control'); await page.keyboard.press('a'); await page.keyboard.up('Control'); await page.keyboard.type(text); await sleep(300); };
    // a list of a constrained value type: tag — min 1, max 8, ^[a-z]+$; tags distinct, 1..3
    await addIn('tags'); await sleep(300);
    let d = await draft('tags');
    check(d && d.kind === 'text' && /json-draft-value/.test(d.focused) && !('tags' in await props('s1')),
      '«+ добавить элемент» opens a draft, its value focused, the kind the item\'s (text) — nothing written: ' + JSON.stringify(d));
    await page.keyboard.press('Enter'); await sleep(700);
    check(!(await draft('tags')) && !('tags' in await props('s1')), 'Enter on an empty draft drops it: nothing written');
    await addIn('tags'); await sleep(300);
    await page.keyboard.type('Bad Tag'); await sleep(300);
    d = await draft('tags');
    check(d && /формат \^\[a-z\]\+\$/.test(d.why), 'a value its item type refuses is said under the draft as it is typed: ' + JSON.stringify(d));
    await page.keyboard.press('Enter'); await sleep(900);
    check(await draft('tags') && !('tags' in await props('s1')), 'and Enter writes nothing, the draft kept');
    await retype('ops'); await page.keyboard.press('Enter'); await sleep(900);
    check(JSON.stringify((await props('s1')).tags) === '["ops"]' && !(await draft('tags')), 'a valid value is stored, the whole list once: ' + JSON.stringify((await props('s1')).tags));
    // what only the write check sees (the list is distinct): refused, the draft kept with the words
    await addIn('tags'); await sleep(300);
    await page.keyboard.type('ops'); await page.keyboard.press('Enter'); await sleep(1200);
    d = await draft('tags');
    check(d && /повторяться/.test(d.why) && JSON.stringify((await props('s1')).tags) === '["ops"]',
      'a repeated tag is refused by the server; the draft stays, the refusal in words under it: ' + JSON.stringify(d));
    check(/повторяться/.test(await banner()) && !/should|repeat/.test(await banner()), 'the banner says it in Russian too: ' + (await banner()).slice(0, 140));
    await dismiss();
    await page.evaluate(`${tree('tags')}.querySelector('.json-draft-value').focus()`);
    await page.keyboard.press('Escape'); await sleep(700);
    check(!(await draft('tags')) && JSON.stringify((await props('s1')).tags) === '["ops"]' && await page.$('.node-props'),
      'Escape drops the draft, nothing written, the popup stays');
    // a closed nested record: a declared key stored, an undeclared one refused with words
    await addIn('limits'); await sleep(300);
    d = await draft('limits');
    check(d && /json-draft-key/.test(d.focused), 'a map\'s draft opens on its key: ' + JSON.stringify(d));
    await page.keyboard.type('note'); await page.keyboard.press('Tab'); await page.keyboard.type('quiet'); await sleep(200);
    check((await draft('limits')).kind === 'text', 'the kind follows the declared nested field (note: text)');
    await page.keyboard.press('Enter'); await sleep(900);
    check(JSON.stringify((await props('s1')).limits) === '{"cpu":60,"mem":2,"note":"quiet"}' && !(await draft('limits')),
      'a declared key of the closed record is stored: ' + JSON.stringify((await props('s1')).limits));
    await addIn('limits'); await sleep(300);
    await page.keyboard.type('disk'); await page.keyboard.press('Tab'); await page.keyboard.type('1'); await page.keyboard.press('Enter'); await sleep(900);
    d = await draft('limits');
    check(d && d.why === 'такого поля нет в типе' && !('disk' in (await props('s1')).limits),
      'an undeclared key is refused with words, the draft kept, nothing written: ' + JSON.stringify(d));
    await page.keyboard.press('Escape'); await sleep(600);
    check(!(await draft('limits')) && JSON.stringify((await props('s1')).limits) === '{"cpu":60,"mem":2,"note":"quiet"}', 'Escape drops it');
  }

  // a misfit stored under older rules (the projection replays a log guard-less): shown,
  // an unrelated edit stored, the misfit fixed; an undeclared property «not in the type»
  {
    const { DatabaseSync } = require('node:sqlite');
    const db = new DatabaseSync(require('path').join(app.dir, 'loretile.sqlite3'));
    db.exec('PRAGMA busy_timeout = 5000');
    db.prepare(`UPDATE nodes SET data = json_set(json_set(data, '$.properties."''level"', 9), '$.properties."''legacy"', 'x') WHERE graph = ? AND id = 's3' AND to_seq IS NULL`).run(DATA);
    db.close();
  }
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.goto(app.base + '#/c/s3', { waitUntil: 'networkidle0' }); await sleep(800);
  const underLevel = await page.evaluate(`(() => { const w = ${head('level')}.parentElement.querySelector('.field-problem'); return w ? w.textContent : ''; })()`);
  check(underLevel === 'не больше 4', 'the stored misfit is said under its field, in Russian: ' + underLevel);
  check(/legacy/.test(await page.$eval('.node-props .fields-stray', (e) => e.textContent).catch(() => '')), 'the undeclared property is listed «not in the type»');
  await typeIn('email', 'mail@acme.io'); await blur();
  check((await props('s3')).email === 'mail@acme.io' && !(await banner()), 'an unrelated edit is stored beside both: ' + (await banner()).slice(0, 120));
  await typeIn('level', '4'); await blur();
  check((await props('s3')).level === 4, 'the misfit fixed in the form');
  await page.click('.node-props .fields-stray .stray-x'); await sleep(900);
  check(!('legacy' in await props('s3')) && !(await page.$('.node-props .fields-stray')), 'the undeclared one removed, the section gone');

  // the graph moves to a narrower copy: the form checks with it at once
  r = await patch({ graph: ONT, nodes: [{ id: 'Service', title: 'Service', properties: { fields: { ...SERVICE, level: { max: 3 } } } }] });
  check(r.status === 200, 'the ontology narrows Service.level to max 3');
  await patch({ graph: DATA, nodes: [{ id: 's1', properties: { level: 3 } }, { id: 's3', properties: { level: 3 } }] });
  r = await patch({ graph: DATA, set: { ontology: 'latest' } });
  check(r.status === 200, 'the data graph takes the new copy: ' + JSON.stringify(r.body).slice(0, 120));
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.goto(app.base + '#/c/s1', { waitUntil: 'networkidle0' }); await sleep(800);
  await typeIn('level', '4');
  check(await why('level') === 'не больше 3', 'level 4, valid before, is refused by the live check now: ' + await why('level'));
  const v4 = await post('api/validate', { graph: DATA, nodes: [{ id: 's1', properties: { level: 4 } }] });
  check(v4.body && v4.body.ok === false, 'and by the server');

  // a newer model version the graph refuses (2026-12-09: the model page said «property-misfit»):
  // the model narrowed here past the data — the copy is refused, and the page says why in words
  const edn = (v) => v === null ? 'nil' : Array.isArray(v) ? '[' + v.map(edn).join(' ') + ']'
    : typeof v === 'object' ? '{' + Object.entries(v).map(([k, x]) => JSON.stringify(k) + ' ' + edn(x)).join(' ') + '}' : JSON.stringify(v);
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(300);
  // a link past its rule's max (depends-on: at most 2): the banner names the node, the relation and the type, never ids
  const appendEdn = (x) => page.evaluate(async (x) => { const r = await loretile.store.append_BANG_(cljs.reader.read_string(x)); return r ? cljs.core.pr_str(r) : null; }, x);
  await dismiss();
  const tooMany = await appendEdn('{:ev/type :change :ops [' + ['s1', 's2', 's3'].map((to) => `[:edge-set "s1" :depends-on "${to}" {:properties {"weight" 10}}]`).join(' ') + ']}');
  await sleep(500);
  check(/too-many-links/.test(tooMany || '') && /у «Payments» не больше 2 связей «depends on» к типу «Service»/.test(await banner()),
    'three depends-on links from one Service are refused, said with titles and labels: ' + (await banner()).slice(0, 160));
  await dismiss();
  check(await G.openGraph(page, app.base, /^Typed$/), 'the model opened here');
  const narrowed = await appendEdn(`{:ev/type :change :ops [[:node-set "Service" {:properties {"fields" ${edn({ ...SERVICE, level: { max: 2 } })}}}]]}`);
  check(narrowed === null, 'the model narrows Service.level to max 2 (Payments and Mail are at 3): ' + narrowed);
  await sleep(1500);
  check(await G.openGraph(page, app.base, /^Fleet$/), 'back on the data graph');
  await page.goto(app.base + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(600);
  const refusedWords = await page.$eval('.sync-refused', (e) => e.textContent).catch(() => '');
  check(/«(Payments|Mail)» \(Service\): level — не больше 2/.test(refusedWords) && !/misfit|:[a-z]/.test(refusedWords),
    'the refused version is said in words — the node, its type, the field and why; no code: ' + refusedWords);

  await browser.close();
  await app.stop();
  console.log(failures ? `TYPED UPDATE CHECK FAILED: ${failures}` : 'TYPED UPDATE CHECK OK');
  process.exit(failures ? 1 : 0);
})();
