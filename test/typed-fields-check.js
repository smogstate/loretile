// Typed fields in the app (wiki/Typed-Ontology.md, loretile.fields): an enum's
// <select> shows each value's label in the app's locale and writes the raw
// value; a list of enum values is a set of checkboxes, written as a list in the
// declaration's order (min / max items judged by the write check); the map's
// filter offers a declared number's range and an enum's values and dims the
// nodes outside. The ontology and the data go in over the API.
// Usage: node test/typed-fields-check.js
const puppeteer = require('puppeteer-core');
const { startApp, graphOp } = require('./lib/app');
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
      replicas: { value: 'integer', min: 0 }, ports: { value: 'list', items: { value: 'integer' } }, extra: { value: 'map' } } } },
      // a field's rules in words (its ⓘ) and checked while typed
      { id: 'semver', type: 'value-type', title: 'Версия', definition: 'Номер версии vX.Y.Z.',
        properties: { base: 'text', pattern: '^v[0-9]{1,3}[.][0-9]{1,3}[.][0-9]{1,3}$', example: 'v1.2.3' } },
      { id: 'Release', title: 'Release', properties: { fields: {
        name: { value: 'text', required: true, min: 3, max: 10, description: 'Короткое имя релиза' },
        version: { value: 'semver' }, build: { value: 'integer', min: 1, max: 50 }, notes: { value: 'text' } } } },
      { id: 'Note', title: 'Note' }] })).stored, 'an ontology whose enums carry labels');
  const bad = await patch({ graph: ONT, id: 'o2', nodes: [{ id: 'Job', title: 'Job', properties: { fields: { kind: { value: 'text', enum: ['a'], labels: ['a'] } } } }] });
  check(!bad.stored, 'labels that are no object are refused in the ontology graph');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [{ id: 's0', type: 'Service', title: 'Ноль' },
            { id: 's1', type: 'Service', title: 'Альфа', properties: { env: 'dev', replicas: 1 } },
            { id: 's2', type: 'Service', title: 'Бета', properties: { env: 'prod', replicas: 5 } },
            { id: 's3', type: 'Service', title: 'Гамма', properties: { env: 'stage', replicas: 10 } },
            { id: 'n1', type: 'Note', title: 'Заметка', properties: { owner: 'Вера' } },
            { id: 'r1', type: 'Release', title: 'Релиз', properties: { name: 'alpha' } }] })).stored, 'a data graph with four services and a release');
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
    const row = [...document.querySelectorAll('.node-props .field-name')].find((l) => l.dataset.field === n);
    return row && row.closest('.field-head').nextElementSibling;
  }, name);

  // what heads a node's values: «Поля» where its type declares fields, «Свойства» where it does not (2026-12-26)
  const heads = () => page.$eval('.node-props > h3', (e) => e.textContent);
  await page.goto(app.base + '#/c/n1', { waitUntil: 'networkidle0' }); await sleep(800);
  const freeHead = await heads();

  // the enum's select: labels shown, the raw value written
  await page.goto(app.base + '#/c/s0', { waitUntil: 'networkidle0' }); await sleep(800);
  check(freeHead === 'Свойства' && await heads() === 'Поля', `a typed node's values are headed «Поля», a node's of a type without fields «Свойства»: ${await heads()}, ${freeHead}`);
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

  // a typed field of base list or map: the JSON tree is its input (a list's new
  // item takes the declared item kind: a number for a list of integers)
  {
    const fieldTree = (n) => `[...document.querySelectorAll('.node-props .field-name')].find((l) => l.dataset.field === '${n}').closest('.field-head').nextElementSibling`;
    // a node's value is folded until opened (its head only)
    check(await page.evaluate(`${fieldTree('ports')}.querySelector('.json-fold').getAttribute('aria-expanded')`) === 'false'
      && await page.evaluate(`!${fieldTree('ports')}.querySelector('.json-tree')`), 'a list field shows folded, its head only');
    await page.evaluate(`${fieldTree('ports')}.querySelector('.json-fold').click()`); await sleep(200);
    check(await page.evaluate(`!!${fieldTree('ports')}.querySelector('.json-tree') && !${fieldTree('ports')}.querySelector('input')`), 'a list field is a tree, no input until clicked');
    await page.evaluate(`${fieldTree('ports')}.querySelector('.json-add').click()`); await sleep(900);
    check(!/"s0" \{:properties \{"ports"/.test(await app.events(DATA)) && await page.evaluate(() => document.activeElement.classList.contains('json-draft-value'))
          && await page.evaluate(`${fieldTree('ports')}.querySelector('.json-draft-kind').value`) === 'number',
      '«+ добавить элемент» opens a draft — a number (items are integers), nothing stored yet');
    await page.keyboard.type('8080'); await page.keyboard.press('Enter'); await sleep(900);
    check(/"s0" \{:properties \{"ports" \[8080\]\}\}/.test(await app.events(DATA)), 'its value typed: stored [8080]');
    await page.evaluate(`${fieldTree('extra')}.querySelector('.json-fold[aria-expanded="false"]')?.click()`); await sleep(200);
    await page.evaluate(`${fieldTree('extra')}.querySelector('.json-add').click()`); await sleep(900);
    await page.keyboard.type('zone'); await page.keyboard.press('Enter'); await sleep(900);
    check(/"s0" \{:properties \{"extra" \{"zone" ""\}\}\}/.test(await app.events(DATA)), 'a map field: a key added and named');
  }

  // a field's rules (2026-12-03): in words in its ⓘ tooltip — on hover, on focus,
  // on a tap — «*» on a required one, an example as the placeholder (never the
  // rules' notation), and checked while typed: a red line under the input,
  // aria-invalid, nothing written until it fits
  {
    await page.goto(app.base + '#/c/r1', { waitUntil: 'networkidle0' }); await sleep(800);
    const head = (n) => `[...document.querySelectorAll('.node-props .field-name')].find((l) => l.dataset.field === '${n}').closest('.field-head')`;
    const tipOf = (n) => page.evaluate(`(() => { const t = ${head(n)}.querySelector('.field-tip'); return t && getComputedStyle(t).display !== 'none' ? t.textContent : null; })()`);
    const phs = await page.$$eval('.node-props .fields-form input', (is) => is.map((i) => i.placeholder));
    check(phs.length >= 4 && !phs.some((p) => /[≥≤]|semver|non-empty/.test(p)), 'no placeholder carries ≥, ≤ or a value type id: ' + JSON.stringify(phs));
    check(await (await fieldInput('version')).evaluate((e) => e.placeholder) === 'v1.2.3' && await (await fieldInput('name')).evaluate((e) => e.placeholder) === '',
      'the placeholder is the value type\'s example, else empty');
    // labels in words (2026-12-04): a short description, else the name humanised; the raw name in the ⓘ, first
    const labelOf = (n) => page.evaluate(`${head(n)}.querySelector('.field-name').firstChild.textContent`);
    check(await labelOf('name') === 'Короткое имя релиза' && await labelOf('notes') === 'Notes',
      'a field is labelled by its short description, else its name in words: ' + [await labelOf('name'), await labelOf('notes')].join(' | '));
    check(await page.evaluate(`(() => { const t = ${head('notes')}.querySelectorAll('.field-tip > span'); return t.length === 1 && t[0].className === 'tip-id' && t[0].textContent === 'notes'; })()`),
      'a field with no rules has an ⓘ naming only its raw id');
    check(await page.evaluate(`!!${head('name')}.querySelector('.field-req')`) && await (await fieldInput('name')).evaluate((e) => e.getAttribute('aria-required')) === 'true',
      '«*» after a required field\'s name, its input aria-required');
    const info = await page.evaluateHandle(`${head('name')}.querySelector('.field-info')`);
    check(await info.evaluate((b) => b.tagName === 'BUTTON' && !!b.getAttribute('aria-label') && document.getElementById(b.getAttribute('aria-describedby')).getAttribute('role') === 'tooltip'),
      'the ⓘ is a button with a label, described by a role=tooltip');
    check(await tipOf('name') === null, 'the tooltip is hidden at first');
    await info.hover(); await sleep(200);
    const t1 = await tipOf('name');
    check(t1 && /^name/.test(t1) && /обязательное/.test(t1) && /от 3 до 10 символов/.test(t1) && !/Короткое имя релиза/.test(t1), 'hovered, it says its id and the rules in words (the description is the label): ' + t1);
    await page.mouse.move(2, 2); await sleep(400);
    check(await tipOf('name') === null, 'and goes when the pointer leaves');
    await page.evaluate(`${head('version')}.querySelector('.field-info').focus()`); await sleep(200);
    const t2 = await tipOf('version');
    check(t2 && /Версия — текст/.test(t2) && /Номер версии vX\.Y\.Z/.test(t2) && /например: v1\.2\.3/.test(t2), 'focused, the value type by its title, what it is, an example: ' + t2);
    await page.keyboard.press('Escape'); await sleep(200);
    check(await tipOf('version') === null && await page.$('.node-props'), 'Escape closes it (the popup stays)');
    const tb = await tipOf('build');
    check(tb === null && await page.evaluate(`!!${head('build')}.querySelector('.field-info')`), 'an integer with limits has its ⓘ too');

    // checked while typed
    const typeIn = async (n, text) => { const el = await fieldInput(n); await el.evaluate((e) => { e.focus(); e.select(); }); await page.keyboard.type(text); await sleep(400); return el; };
    const why = (n) => page.evaluate(`(() => { const w = ${head(n)}.parentElement.querySelector('.field-why'); return w ? w.textContent : null; })()`);
    const invalid = async (n) => (await fieldInput(n)).evaluate((e) => e.getAttribute('aria-invalid'));
    const blur = async () => { await page.evaluate(() => document.activeElement.blur()); await sleep(800); };
    await typeIn('name', 'ab');
    check(await why('name') === 'ещё 1 символ' && await invalid('name') === 'true', 'too short: «ещё 1 символ», aria-invalid: ' + await why('name'));
    await page.keyboard.press('Enter'); await sleep(800);
    check(!/"r1" \{:properties \{"name" "ab"\}\}/.test(await app.events(DATA)) && await (await fieldInput('name')).evaluate((e) => e.value) === 'ab',
      'Enter writes nothing while it is wrong, the text kept');
    await typeIn('name', 'abcdefghijkl');
    check(await why('name') === 'не больше 10 символов', 'too long: «не больше 10 символов»: ' + await why('name'));
    await typeIn('name', '');
    await page.keyboard.press('Backspace'); await sleep(400);
    check(await why('name') === 'обязательное поле', 'emptied, a required field says so: ' + await why('name'));
    await blur();
    check(!/"r1" \{:properties \{"name" nil\}\}/.test(await app.events(DATA)), 'and is not removed');
    await typeIn('name', 'gamma');
    check(await why('name') === null && await invalid('name') === 'false', 'a valid value clears the line');
    await blur();
    check(/"r1" \{:properties \{"name" "gamma"\}\}/.test(await app.events(DATA)), 'and is stored on blur');
    await typeIn('build', '2.5');
    check(await why('build') === 'целое число', 'not an integer: «целое число»: ' + await why('build'));
    await typeIn('build', '99');
    check(await why('build') === 'не больше 50', 'above max: «не больше 50»: ' + await why('build'));
    await blur();
    check(!/"build" 99/.test(await app.events(DATA)), 'nothing stored');
    await typeIn('version', 'x1');
    check(await why('version') === 'не подходит под формат v1.2.3' && await invalid('version') === 'true', 'a pattern failed: said by its example: ' + await why('version'));
    await blur();
    check(!/"version" "x1"/.test(await app.events(DATA)), 'nothing stored');
    await typeIn('version', 'v2.0.1'); await blur();
    check(/"r1" \{:properties \{"version" "v2.0.1"\}\}/.test(await app.events(DATA)) && await why('version') === null, 'a value that fits is stored');

    // a tap on a phone: toggles; a tap outside closes; the tooltip stays on the screen
    const phone = await browser.newPage();
    await phone.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true, deviceScaleFactor: 1 });
    await phone.goto(app.base + '#/c/r1', { waitUntil: 'networkidle0' }); await app.loaded(phone); await sleep(900);
    const tapOn = async (sel) => { const b = await phone.evaluate(`(() => { const r = ${sel}.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; })()`); await phone.touchscreen.tap(b[0], b[1]); await sleep(300); };
    const phoneTip = () => phone.evaluate(`(() => { const t = ${head('build')}.querySelector('.field-tip'); if (getComputedStyle(t).display === 'none') return null; const r = t.getBoundingClientRect(); return { text: t.textContent, l: r.left, r: r.right, t: r.top, b: r.bottom }; })()`);
    await phone.evaluate(`${head('build')}.scrollIntoView({ block: 'center' })`); await sleep(300);
    await tapOn(`${head('build')}.querySelector('.field-info')`);
    const pt = await phoneTip();
    check(pt && /целое число/.test(pt.text) && /от 1 до 50/.test(pt.text), 'a tap shows it: ' + (pt && pt.text));
    check(pt && pt.l >= 0 && pt.r <= 390 && pt.t >= 0 && pt.b <= 844, 'inside the 390 px screen: ' + JSON.stringify(pt));
    await tapOn(`${head('build')}.querySelector('.field-info')`);
    check(await phoneTip() === null, 'a tap again closes it');
    await tapOn(`${head('build')}.querySelector('.field-info')`);
    check(await phoneTip() !== null, 'and opens it again');
    await tapOn(`document.querySelector('.panel-head')`);
    check(await phoneTip() === null, 'a tap outside closes it');
    await phone.close();
  }

  // the map's filter: a declared number's range, an enum's values
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(900);
  const dimmed = () => page.$$eval('.node', (ns) => ns.filter((n) => n.classList.contains('filtered-out')).map((n) => ['Ноль', 'Альфа', 'Бета', 'Гамма'].find((t) => n.textContent.includes(t))).filter(Boolean).sort().join(','));
  await page.click('.nav-filter'); await sleep(200);
  // the list of saved filters first; «By field ›» the field filter (a graph with saved filters)
  if (await page.$('.fx-by-field')) { await page.click('.fx-by-field'); await sleep(200); }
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
  check(!(await page.$$eval('.node-props .fields-form .field-name', (ls) => ls.some((l) => l.dataset.field === 'provenance'))), 'and not as a field of the form');
  await (await fieldInput('replicas')).evaluate((e) => { e.focus(); e.select(); });
  await page.keyboard.type('3'); await page.keyboard.press('Enter'); await sleep(900);
  check(/"s1" \{:properties \{"replicas" 3\}\}/.test(await app.events(DATA)) && !(await page.$('.error')),
    'an unrelated field is stored beside it: ' + (await page.$eval('.error', (e) => e.textContent).catch(() => 'no banner')));
  await page.click('.node-props .fields-stray .stray-x'); await sleep(900);
  check(/"s1" \{:properties \{"provenance" nil\}\}/.test(await app.events(DATA)) && !(await page.$('.node-props .fields-stray')),
    'removing it is stored, and the section goes');

  // the ontology graph edited while the graph bound to it is not loaded here: the
  // copy waits for that graph's seed — no «not loaded» banner after every edit
  await page.evaluate((o) => { localStorage.setItem('loretile-graph', `"${o}"`); sessionStorage.setItem('loretile-graph', `"${o}"`); }, ONT);
  await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
  await page.goto(app.base + '#/c/Service', { waitUntil: 'networkidle0' }); await sleep(800);
  check(await heads() === 'Свойства', 'and the type itself, in the ontology, has «Свойства»: ' + await heads());
  // the type's colour (the «learnable» flag this used to toggle is gone)
  await page.click('.node-props .node-look > summary'); await sleep(200);
  await page.evaluate(() => {
    const i = document.querySelector('.node-props .prop-color');
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(i, '#ff8800');
    i.dispatchEvent(new Event('change', { bubbles: true }));
  });
  await sleep(2000);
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
              { id: 'stage', type: 'value-type', title: 'Stage', properties: { base: 'text', enum: ['dev', 'prod'] } },
              { id: 'Named', type: 'interface', title: 'Named', properties: { fields: { name: { value: 'text', required: true } } } },
              { id: 'Thing', title: 'Thing', properties: { identity: 'name', meta: { owner: 'ops', tags: ['a', 'b'] }, cfg: '{"a":1,"b":[1,2]}', note: '{not json', fields: {
                env: { value: 'text', enum: ['dev', 'prod'], labels: { prod: 'Production' } },
                size: { value: 'integer', min: 0 }, version: { value: 'semver' } } } },
              { id: 'Place', title: 'Place' }],
      edges: [{ from: 'Thing', relation: 'implements', to: 'Named' },
              { from: 'Thing', relation: 'runs-in', to: 'Place', label: 'работает в', properties: { fields: { since: { value: 'date-time' } } } }] })).stored,
      'an ontology graph with declared fields, a value type, an interface and a relation with a field');
    const nodeOf = async (id) => (await (await app.op('node', { graph: DEC, id })).json());
    const thing = () => nodeOf('Thing');
    // the projection's JSON marks a string with a leading «'» (a keyword with «:»)
    const dec = (v) => typeof v === 'string' ? v.replace(/^'/, '') : Array.isArray(v) ? v.map(dec)
      : v && typeof v === 'object' ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k.replace(/^'/, ''), dec(x)])) : v;
    const props = async (id) => dec(JSON.parse((await nodeOf(id || 'Thing')).node[1]).properties || {});
    await page.evaluate((o) => {
      localStorage.setItem('loretile-graphs', `[{:id "${o}" :title "Decls" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', `"${o}"`); sessionStorage.setItem('loretile-graph', `"${o}"`);
    }, DEC);
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.goto(app.base + '#/c/Thing', { waitUntil: 'networkidle0' }); await sleep(900);
    // the declarations as the JSON tree (Denis 2026-12-04: «keep the JSON editor»): a
    // field per top row, open; its `value` a choice of bases in words and value types
    const DT = `const dt = document.querySelector(args[0] + ' .decl-tree');
      const frow = (n) => [...dt.querySelectorAll('.json-row[aria-level="1"]')].find((r) => r.querySelector('.json-k').dataset.k === n);
      const subs = (n) => { const out = []; let r = frow(n).nextElementSibling;
        while (r && r.getAttribute('aria-level') !== '1' && !(r.classList.contains('json-add-row') && r.style.getPropertyValue('--depth') === '0')) { out.push(r); r = r.nextElementSibling; } return out; };
      const sub = (n, k) => subs(n).find((r) => r.getAttribute('aria-level') === '2' && r.querySelector('.json-k') && r.querySelector('.json-k').dataset.k === k);`;
    const inDecl = (body, ...args) => page.evaluate(new Function('args', DT + body), ['.node-props', ...args]);
    const rows = (scope) => page.evaluate(new Function('args', DT + `return [...dt.querySelectorAll('.json-row[aria-level="1"]')].map((r) => {
        const n = r.querySelector('.json-k').dataset.k, v = sub(n, 'value'), q = sub(n, 'required');
        const sel = v && v.querySelector('select.json-value-select');
        return [n, sel ? sel.selectedOptions[0].textContent : null, !!(q && q.querySelector('.json-flag') && q.querySelector('.json-flag').checked)]; })`), [scope || '.node-props']);
    check(JSON.stringify(await rows()) === JSON.stringify([['env', 'текст', false], ['size', 'целое число', false], ['version', 'SemVer', false]]),
      'the type popup shows its fields as a tree, open, each value a choice in words: ' + JSON.stringify(await rows()));
    // no raw object text in the popup: only the folded previews, the kind badges and «{ }» carry braces
    const rawText = () => page.$eval('.panel', (p) => {
      const c = p.cloneNode(true); c.querySelectorAll('.json-raw-toggle, .json-raw, .json-badge, .json-sum, .json-summary, .json-menu').forEach((x) => x.remove());
      // (`note` holds «{not json»: a text that is no JSON, a plain value on purpose)
      return c.textContent + [...p.querySelectorAll('input, select')].map((i) => i.value).filter((v) => v !== '{not json').join(' ');
    });
    check(!/[{}]/.test(await rawText()), 'no raw object text anywhere in the popup');
    check(!(await page.$$eval('.node-props .prop-key', (ks) => ks.some((k) => ['fields', 'identity'].includes(k.value)))), 'fields and identity are out of the free grid');
    check(await page.$eval('.node-props .decl-identity-select', (s) => s.value) === 'name', 'the key field is chosen from the fields, the inherited one included');
    check(/name — текст \(Named\)/.test(await page.$eval('.node-props .decl-inherited', (e) => e.textContent)), 'the field its interface brings is named');
    check(await inDecl(`return !!sub('env', 'enum') && !!sub('env', 'labels') && sub('env', 'labels').querySelector('.json-sum').textContent === '{ prod }'`),
      'an enum and its labels are keys of the field, the labels folded «{ prod }»');

    // a free property holding an object is a tree (fields/json-tree), read like
    // JSON: a row per key, values coloured by kind, the kind a badge, no input
    // until a value or a key is clicked; every edit stores the whole value
    const blurWith = (sel, v) => page.$eval(sel, (t, v) => { t.focus(); t.value = v; t.blur(); }, v);
    const meta = async () => (await props()).meta;
    // in the page: the tree of property `p`, its row whose key reads `k`
    const IN = `const tree = (p) => [...document.querySelectorAll('.node-props .prop-tree-row')].find((r) => r.querySelector('.prop-key').value === p);
      const rowOf = (p, k) => [...tree(p).querySelectorAll('.json-row')].find((r) => { const e = r.querySelector('.json-k'); return e && e.textContent === k; });`;
    // a node's value is folded until opened: open every folded head first
    const unfold = async () => { if (await page.evaluate(() => { const fs = [...document.querySelectorAll('.node-props .json-fold[aria-expanded="false"]')]; fs.forEach((b) => b.click()); return fs.length; })) await sleep(200); };
    const inTree = async (body, ...args) => { await unfold(); return page.evaluate(new Function('args', IN + body), args); };
    const click = (p, k, sel) => inTree(`rowOf(args[0], args[1]).querySelector(args[2]).click()`, p, k, sel);
    const enter = async (text) => { await page.keyboard.type(text); await page.keyboard.press('Enter'); await sleep(900); };
    const items = () => inTree(`return [...tree('meta').querySelectorAll('.json-row[aria-level="2"] .json-v')].map((v) => v.textContent)`);
    // a node's value is folded until opened
    await inTree(`tree('meta').querySelector('.json-fold[aria-expanded="false"]')?.click()`); await sleep(200);
    const look = await inTree(`const t = tree('meta'), o = rowOf('meta', 'owner'), g = rowOf('meta', 'tags');
      return { keys: [...t.querySelectorAll('.json-row .json-k')].map((k) => k.textContent), inputs: t.querySelectorAll('.json-tree input').length,
               owner: [o.querySelector('.json-v.str').textContent, o.querySelector('.json-badge').textContent, getComputedStyle(o.querySelector('.json-v')).color],
               tags: [g.querySelector('.json-sum').textContent, g.querySelector('.json-badge').textContent, g.getAttribute('aria-expanded')],
               key: getComputedStyle(o.querySelector('.json-k')).color, role: t.querySelector('.json-tree').getAttribute('role') }`);
    check(JSON.stringify(look.keys) === '["owner","tags"]' && look.inputs === 0 && look.role === 'tree',
      'the tree reads like JSON: keys owner, tags, no input until one is clicked: ' + JSON.stringify(look));
    check(look.owner[0] === 'ops' && look.owner[1] === 'abc' && look.tags[0] === '[ элементов: 2 ]' && look.tags[1] === '[ ]' && look.tags[2] === 'false',
      'a text value with its badge abc, the list folded «[ элементов: 2 ]» with [ ]');
    check(look.owner[2] !== look.key, 'a text value and a key in their own colours: ' + look.owner[2] + ' / ' + look.key);
    await click('meta', 'owner', '.json-v'); await sleep(200);
    check(await inTree(`return !!rowOf('meta', 'owner').querySelector('input.json-ed') && document.activeElement.classList.contains('json-ed')`), 'a click on a value opens its input, focused');
    await enter('dev');
    check(JSON.stringify(await meta()) === JSON.stringify({ owner: 'dev', tags: ['a', 'b'] }) && await inTree(`return tree('meta').querySelectorAll('.json-tree input').length`) === 0,
      'Enter stores the nested value and closes the input: ' + JSON.stringify(await meta()));
    await click('meta', 'owner', '.json-v'); await sleep(200);
    await page.keyboard.type('zzz'); await page.keyboard.press('Escape'); await sleep(700);
    check((await meta()).owner === 'dev' && !(await page.$('.node-props .json-ed')), 'Escape cancels: nothing stored');
    await click('meta', 'owner', '.json-k'); await sleep(200);
    await enter('lead');
    check((await meta()).lead === 'dev' && !('owner' in await meta()) && Object.keys(await meta()).length === 2, 'a key renamed: ' + JSON.stringify(await meta()));
    await inTree(`[...tree('meta').querySelectorAll('.json-add')].pop().click()`); await sleep(900);
    check(Object.keys(await meta()).length === 2 && await page.evaluate(() => document.activeElement.classList.contains('json-draft-key') && document.activeElement.value === ''),
      '«+ добавить ключ» opens a draft on its key, nothing stored: ' + JSON.stringify(await meta()));
    await enter('n');
    check((await meta()).n === '' && !('key' in await meta()), 'the new key named');
    await click('meta', 'n', '.json-v'); await sleep(200); await enter('2');
    check((await meta()).n === '2', 'its value typed, as text: ' + JSON.stringify(await meta()));
    await click('meta', 'n', '.json-badge'); await sleep(300);
    const menuNow = await inTree(`const m = rowOf('meta', 'n').querySelector('[role=menu]');
      return m && { items: [...m.querySelectorAll('[role=menuitem]')].map((b) => b.textContent), focused: document.activeElement === m.querySelector('[role=menuitem]') }`);
    check(menuNow && menuNow.items.length === 5 && !menuNow.items.some((x) => /текст/.test(x)) && menuNow.focused,
      'the badge opens a menu of the other kinds, its first item focused: ' + JSON.stringify(menuNow));
    await page.keyboard.press('Escape'); await sleep(200);
    check(!(await page.$('.node-props .json-menu')) && await page.evaluate(() => document.activeElement.classList.contains('json-badge')), 'Escape closes it, focus back on the badge');
    await click('meta', 'n', '.json-badge'); await sleep(300);
    await inTree(`[...rowOf('meta', 'n').querySelectorAll('[role=menuitem]')].find((b) => /число/.test(b.textContent)).click()`); await sleep(900);
    check((await meta()).n === 2 && await inTree(`return rowOf('meta', 'n').querySelector('.json-v').classList.contains('num')`), 'kind text → number from the menu: stored as 2, shown as a number');
    await click('meta', 'n', '.json-badge'); await sleep(300);
    await inTree(`[...rowOf('meta', 'n').querySelectorAll('[role=menuitem]')].find((b) => /да/.test(b.textContent)).click()`); await sleep(900);
    check((await meta()).n === true, 'number → yes / no: stored as true');
    await click('meta', 'n', '.json-v.bool'); await sleep(900);
    check((await meta()).n === false && await inTree(`return rowOf('meta', 'n').querySelector('.json-v').textContent`) === 'false', 'a click flips yes / no: stored as false');
    // the row's actions: hidden until hover
    await page.mouse.move(2, 2); await page.evaluate(() => document.activeElement && document.activeElement.blur()); await sleep(300);
    const op0 = await inTree(`return getComputedStyle(rowOf('meta', 'lead').querySelector('.json-acts')).opacity`);
    await (await page.evaluateHandle(new Function(IN + `return rowOf('meta', 'lead')`))).hover(); await sleep(300);
    const op1 = await inTree(`return getComputedStyle(rowOf('meta', 'lead').querySelector('.json-acts')).opacity`);
    check(op0 === '0' && op1 === '1', 'a row\'s ⋯ and × are hidden until it is hovered: ' + op0 + ' → ' + op1);
    await click('meta', 'tags', '.json-tw'); await sleep(300);
    check(JSON.stringify(await items()) === '["a","b"]' && await inTree(`return rowOf('meta', 'tags').getAttribute('aria-expanded')`) === 'true',
      'the list opens in place, its items numbered: ' + JSON.stringify(await items()));
    await inTree(`[...tree('meta').querySelectorAll('.json-add-row')].find((r) => r.style.getPropertyValue('--depth') === '1').querySelector('.json-add').click()`); await sleep(900);
    await enter('c');
    check(JSON.stringify((await meta()).tags) === '["a","b","c"]', '«+ добавить элемент» stores an item, its value typed: ' + JSON.stringify((await meta()).tags));
    await click('meta', '1', '.json-more'); await sleep(300);
    await inTree(`[...rowOf('meta', '1').querySelectorAll('[role=menuitem]')].find((b) => /Ниже/.test(b.textContent)).click()`); await sleep(900);
    check(JSON.stringify((await meta()).tags) === '["b","a","c"]' && JSON.stringify(await items()) === '["b","a","c"]', '⋯ → move down: ' + JSON.stringify((await meta()).tags));
    await click('meta', '3', '.json-more'); await sleep(300);
    await inTree(`[...rowOf('meta', '3').querySelectorAll('[role=menuitem]')].find((b) => /Дублировать/.test(b.textContent)).click()`); await sleep(900);
    check(JSON.stringify((await meta()).tags) === '["b","a","c","c"]', '⋯ → duplicate: ' + JSON.stringify((await meta()).tags));
    await click('meta', '4', '.chip-x'); await sleep(400);
    check(await inTree(`return !!rowOf('meta', '4').querySelector('.chip-x.pending')`) && (await meta()).tags.length === 4
      && await inTree(`return getComputedStyle(rowOf('meta', '4').querySelector('.json-acts')).opacity`) === '1', 'an item\'s × is guarded: the ring first, shown, nothing written');
    await sleep(6800);
    check(JSON.stringify((await meta()).tags) === '["b","a","c"]' && JSON.stringify(await items()) === '["b","a","c"]', 'when the ring closes the item is gone: ' + JSON.stringify((await meta()).tags));
    check(!/[{}]/.test(await rawText()), 'no raw object text with a list open');

    // «{ }»: the same value as pretty JSON, read back on blur; what does not parse is said
    const rawOf = (p) => inTree(`tree(args[0]).querySelector('.json-raw-toggle').click()`, p);
    await rawOf('meta'); await sleep(300);
    const json = () => page.$eval('.node-props textarea.json-raw', (t) => t.value);
    check(await json() === JSON.stringify(await meta(), null, 2), '«{ }» shows the value as pretty JSON');
    await blurWith('.node-props textarea.json-raw', '{"owner": "ops", "n": 3}'); await sleep(900);
    check(JSON.stringify(await meta()) === JSON.stringify({ owner: 'ops', n: 3 }), 'an edited object is stored as an object: ' + JSON.stringify(await meta()));
    await blurWith('.node-props textarea.json-raw', '{"owner": '); await sleep(600);
    const badMsg = await page.$eval('.node-props .json-bad', (e) => e.textContent).catch(() => 'none');
    check(/не JSON/.test(badMsg) && (await meta()).owner === 'ops', 'text that is no JSON is said, nothing written');
    await rawOf('meta'); await sleep(300);
    check(!(await page.$('.node-props .json-bad')) && JSON.stringify(await inTree(`return [...tree('meta').querySelectorAll('.json-row .json-k')].map((k) => k.textContent)`)) === '["n","owner"]',
      'and back to the tree, as stored');

    // a text holding JSON: the tree, marked, its edits stored AS TEXT; «Сделать объектом» makes it one
    const cfgLook = await inTree(`const t = tree('cfg'); return t && [t.querySelector('.json-textmark') && t.querySelector('.json-textmark').textContent, [...t.querySelectorAll('.json-row .json-k')].map((k) => k.textContent)]`);
    check(cfgLook && cfgLook[0] === 'JSON в тексте' && JSON.stringify(cfgLook[1]) === '["a","b"]', 'a text holding JSON is a tree, marked «JSON в тексте»: ' + JSON.stringify(cfgLook));
    await click('cfg', 'a', '.json-v'); await sleep(200); await enter('5');
    const cfg = (await props()).cfg;
    check(typeof cfg === 'string' && JSON.stringify(JSON.parse(cfg)) === '{"a":5,"b":[1,2]}', 'an edit is stored as text, the edited JSON: ' + JSON.stringify(cfg));
    await rawOf('cfg'); await sleep(300);
    check(await page.$eval('.node-props textarea.json-raw', (t) => t.value) === cfg, 'its raw mode edits the text itself');
    await blurWith('.node-props textarea.json-raw', '{"a": 6, "b": [1, 2]}'); await sleep(900);
    check((await props()).cfg === '{"a": 6, "b": [1, 2]}', 'stored as typed, still a text: ' + JSON.stringify((await props()).cfg));
    await rawOf('cfg'); await sleep(300);
    await inTree(`tree('cfg').querySelector('.json-make').click()`); await sleep(900);
    check(JSON.stringify((await props()).cfg) === '{"a":6,"b":[1,2]}' && !(await inTree(`return !!tree('cfg').querySelector('.json-textmark')`)),
      '«Сделать объектом» stores an object, the mark goes: ' + JSON.stringify((await props()).cfg));
    const plain = await page.$$eval('.node-props .prop-value', (is) => is.map((i) => i.value));
    check(plain.includes('{not json'), 'a text that fails to parse stays a plain text value: ' + JSON.stringify(plain));

    // edits: a value type, a known key, a new field, a removal — each the same `fields` property
    await inDecl(`const s = sub('size', 'value').querySelector('select'); s.value = 'number'; s.dispatchEvent(new Event('change', { bubbles: true }))`);
    await sleep(900);
    check(JSON.stringify((await props()).fields.size) === JSON.stringify({ value: 'number', min: 0 }), 'a field\'s value type chosen in the tree is stored, its limits kept: ' + JSON.stringify((await props()).fields.size));
    // «+ добавить ключ» in a field offers the keys a declaration takes
    const addIn = (n) => inDecl(`subs(args[1]).find((r) => r.classList.contains('json-add-row')).querySelector('.json-add-known').click()`, n);
    await addIn('env'); await sleep(300);
    const offered = await page.$$eval('.node-props .decl-tree [role=menu] [role=menuitem]', (bs) => bs.map((b) => b.dataset.k || b.textContent.replace(/^[+…]/, '')));
    const offeredWords = await page.$$eval('.node-props .decl-tree [role=menu] [role=menuitem]', (bs) => bs.map((b) => b.textContent.replace(/^[+…]/, '')));
    check(offeredWords.includes('обязательное') && offeredWords.includes('не больше') && offeredWords.includes('описание') && !offeredWords.includes('required'),
      'the keys it offers are said in words, never the raw English keys: ' + offeredWords.join(' · '));
    check(['required', 'min', 'max', 'pattern', 'example', 'description'].every((k) => offered.includes(k)) && !offered.includes('enum') && !offered.includes('value') && !offered.includes('items')
      && /другой ключ/.test(offered.join()), 'it offers the declaration keys a text field takes and lacks, and another key: ' + offered.join(' '));
    await page.evaluate(() => [...document.querySelectorAll('.node-props .decl-tree [role=menuitem]')].find((b) => b.dataset.k === 'required').click()); await sleep(900);
    check((await props()).fields.env.required === true && (await props()).fields.env.labels.prod === 'Production', 'required is added as true, the rest of the declaration kept');
    // a declaration's keys in words (novice walk 2026-12-11: «required: true» read as raw English JSON)
    const worded = await inDecl(`const k = (n, x) => { const r = sub(n, x); return r && [r.querySelector('.json-k').textContent, r.querySelector('.json-k').title]; };
      const q = sub('env', 'required'); const f = q && q.querySelector('.json-flag');
      const adds = [...dt.querySelectorAll('.json-add-row')].map((r) => [r.style.getPropertyValue('--depth'), r.querySelector('.json-add').textContent]);
      return { req: k('env', 'required'), val: k('env', 'value'), en: k('env', 'enum'), lab: k('env', 'labels'), flag: f ? [f.type, f.checked] : null, bool: !!(q && q.querySelector('.json-v.bool')), adds }`);
    check(worded.req[0] === 'обязательное' && /required/.test(worded.req[1]) && worded.val[0] === 'формат значения' && worded.en[0] === 'допустимые значения' && worded.lab[0] === 'подписи значений',
      'a field\'s keys read as words, the key itself in the tooltip: ' + JSON.stringify(worded));
    check(JSON.stringify(worded.flag) === '["checkbox",true]' && !worded.bool, 'a declaration flag is a checkbox, never «true»: ' + JSON.stringify(worded.flag));
    // the checkbox WRITES, both ways (public issue #15: its handler called `set!` — the special
    // form, not the local — and nothing was ever sent)
    await inDecl(`sub('env', 'required').querySelector('.json-flag').click()`); await sleep(900);
    check((await props()).fields.env.required === false, 'unticked: written as not required — ' + JSON.stringify((await props()).fields.env.required));
    await inDecl(`sub('env', 'required').querySelector('.json-flag').click()`); await sleep(900);
    check((await props()).fields.env.required === true, 'ticked again: required');
    // how the field is found (2026-12-20): «поиск» added from the menu, a choice in words, written
    await addIn('env'); await sleep(300);
    await page.evaluate(() => [...document.querySelectorAll('.node-props .decl-tree [role=menuitem]')].find((b) => b.dataset.k === 'search').click()); await sleep(900);
    check((await props()).fields.env.search === 'words', 'search added as its default, by words: ' + (await props()).fields.env.search);
    const opts = await inDecl(`const s = sub('env', 'search').querySelector('select.json-search-select'); return s ? [...s.options].map((o) => o.textContent) : null`);
    check(JSON.stringify(opts) === JSON.stringify(['по словам', 'по смыслу (и по словам)', 'не искать']), 'a choice in words: ' + JSON.stringify(opts));
    await inDecl(`const s = sub('env', 'search').querySelector('select.json-search-select'); s.value = 'meaning'; s.dispatchEvent(new Event('change', { bubbles: true }))`); await sleep(900);
    check((await props()).fields.env.search === 'meaning', 'chosen «by meaning»: written');
    check(worded.adds.filter(([d]) => d === '0').every(([, t]) => t === '+ Добавить поле') && worded.adds.some(([d]) => d === '0')
      && worded.adds.filter(([d]) => d === '1').every(([, t]) => t === '+ добавить ключ'),
      'the type-level add says «+ Добавить поле», a field\'s own «+ добавить ключ» — never two identical: ' + JSON.stringify(worded.adds));
    await inDecl(`[...dt.querySelectorAll('.json-add-row')].find((r) => r.style.getPropertyValue('--depth') === '0').querySelector('.json-add').click()`); await sleep(900);
    await page.keyboard.type('owner'); await page.keyboard.press('Enter'); await sleep(900);
    check(JSON.stringify((await props()).fields.owner) === JSON.stringify({ value: 'text' }) && (await rows()).some((r) => r[0] === 'owner' && r[1] === 'текст'),
      'a new field is a declaration from the start, as text: ' + JSON.stringify((await props()).fields.owner));
    await inDecl(`frow('version').querySelector('.chip-x').click()`); await sleep(300);
    check(await inDecl(`return !!frow('version').querySelector('.chip-x.pending')`), 'a field\'s × is guarded: the ring first');
    await sleep(6800);
    const after = await props();
    check(!('version' in after.fields) && 'owner' in after.fields && after.fields.env.required, 'when the ring closes the field is gone, the rest kept: ' + Object.keys(after.fields).join());

    // min above max (2026-12-04, the ontology accepted it): refused with words, the
    // problem under the field's row, nothing written
    await page.evaluate(() => { const b = document.querySelector('.error button'); if (b) b.click(); });
    await addIn('size'); await sleep(300);
    await page.evaluate(() => [...document.querySelectorAll('.node-props .decl-tree [role=menuitem]')].find((b) => b.dataset.k === 'max').click()); await sleep(900);
    check((await props()).fields.size.max === 0, 'max is added keeping min ≤ max (0): ' + JSON.stringify((await props()).fields.size));
    await page.keyboard.type('-5'); await page.keyboard.press('Enter'); await sleep(900);
    const crossed = await page.$eval('.error', (e) => e.textContent).catch(() => '');
    check(/size/.test(crossed) && /min больше max/.test(crossed) && (await props()).fields.size.max === 0,
      'max below min is refused by the server, in words, nothing written: ' + crossed.slice(0, 160));
    const under = await inDecl(`const u = subs('size').find((r) => r.classList.contains('json-under')); return u ? u.textContent : ''`);
    check(/min больше max/.test(under), 'and said right under the field\'s row: ' + under);
    await page.evaluate(() => { const b = document.querySelector('.error button'); if (b) b.click(); });

    // an example that breaks its own pattern; an unsafe pattern: refused with words
    await addIn('env'); await sleep(300);
    await page.evaluate(() => [...document.querySelectorAll('.node-props .decl-tree [role=menuitem]')].find((b) => b.dataset.k === 'pattern').click()); await sleep(900);
    await page.keyboard.type('^(a+)+$'); await page.keyboard.press('Enter'); await sleep(900);
    const refused = await page.$eval('.error', (e) => e.textContent).catch(() => '');
    check(/Онтология не сходится/.test(refused) && /без групп/.test(refused) && !(await props()).fields.env.pattern,
      'an unsafe pattern is refused with words, nothing written: ' + refused.slice(0, 160));
    check(/без групп/.test(await inDecl(`const u = subs('env').find((r) => r.classList.contains('json-under')); return u ? u.textContent : ''`)), 'and said under its field');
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
    const erows = (await rows('.edge-props')).map((r) => r.slice(0, 2));
    check(JSON.stringify(erows) === JSON.stringify([['since', 'дата и время']]), 'a relation\'s fields are the same tree: ' + JSON.stringify(erows));
    check(!(await page.$$eval('.edge-props .prop-key', (ks) => ks.some((k) => k.value === 'fields'))), 'and out of the edge\'s free grid');

    // a type with no fields (the owner's report, 2026-12-09): «+ добавить ключ» at the
    // root drafts a FIELD — its name and its value type, no raw value, no kind badge
    await page.goto(app.base + '#/c/Place', { waitUntil: 'networkidle0' }); await sleep(900);
    const rootAdd = () => inDecl(`[...dt.querySelectorAll('.json-add-row')].find((r) => r.style.getPropertyValue('--depth') === '0').querySelector('.json-add').click()`);
    await rootAdd(); await sleep(500);
    const fd = await inDecl(`const d = dt.querySelector('.json-draft'); const s = d && d.querySelector('select.json-value-select');
      return d && { name: !!d.querySelector('.json-draft-key'), ph: d.querySelector('.json-draft-key').placeholder, sel: s && s.value,
        opts: s ? [...s.options].map((o) => o.value) : [], raw: !!d.querySelector('.json-draft-value'), kind: !!d.querySelector('.json-draft-kind') }`);
    check(fd && fd.name && fd.ph === 'имя поля' && fd.sel === 'text' && !fd.raw && !fd.kind,
      'a new field\'s draft asks its name and its value type (text preselected), no raw value, no kind: ' + JSON.stringify(fd));
    check(fd && fd.opts.includes('semver') && fd.opts.includes('integer'), 'the value type choice offers the bases and the graph\'s value types: ' + JSON.stringify(fd && fd.opts));
    await page.keyboard.type('id');
    await inDecl(`dt.querySelector('.json-draft .json-draft-ok').click()`); await sleep(900);
    check(JSON.stringify((await props('Place')).fields) === '{"id":{"value":"text"}}', 'stored as a declaration: ' + JSON.stringify((await props('Place')).fields));
    const idOpts = () => page.$$eval('.node-props .decl-identity-select option', (os) => os.map((o) => o.value));
    check((await idOpts()).includes('id'), '«Уникальное поле (ключ)» offers the new field without a reload: ' + JSON.stringify(await idOpts()));
    // a refused draft inside the field: its problem under the field's row …
    const underId = () => inDecl(`const u = subs('id').find((r) => r.classList.contains('json-under')); return u ? u.textContent : ''`);
    const refuseIn = async () => {
      await addIn('id'); await sleep(300);
      await page.evaluate(() => [...document.querySelectorAll('.node-props .decl-tree [role=menuitem]')].find((b) => /другой ключ/.test(b.textContent)).click()); await sleep(300);
      await page.keyboard.type('bogus'); await page.keyboard.press('Tab'); await page.keyboard.type('x'); await page.keyboard.press('Enter'); await sleep(900);
      await page.evaluate(() => { const b = document.querySelector('.error button'); if (b) b.click(); });
      const u = await underId();
      await inDecl(`dt.querySelector('.json-draft .json-draft-cancel').click()`); await sleep(300);
      return u;
    };
    const u1 = await refuseIn();
    check(/bogus/.test(u1) && !('bogus' in (await props('Place')).fields.id), 'a refused key is said under its field, nothing stored: ' + u1);
    // … then the key chosen: required written in the same change, no identity problem, nothing stale
    await page.$eval('.node-props .decl-identity-select', (s) => { s.value = 'id'; s.dispatchEvent(new Event('change', { bubbles: true })); }); await sleep(900);
    const keyed = await props('Place');
    check(keyed.identity === 'id' && JSON.stringify(keyed.fields.id) === '{"value":"text","required":true}',
      'choosing the key stores it and makes the field required: ' + JSON.stringify(keyed));
    const u2 = await underId();
    check(u2 === '', 'no identity problem and no stale refusal under the key field: ' + u2);
    check(/обязательн/.test(await page.$eval('.node-props .decl-identity', (l) => l.title)), 'the key choice says a key field is required');
    // a refused draft, then the tree written through «{ }»: the refusal's words go
    check(/bogus/.test(await refuseIn()), 'refused again');
    await inDecl(`dt.querySelector('.json-raw-toggle').click()`); await sleep(300);
    await blurWith('.node-props .decl-tree textarea.json-raw', '{"id": {"value": "text", "required": true}, "code": {"value": "semver"}}'); await sleep(900);
    await inDecl(`dt.querySelector('.json-raw-toggle').click()`); await sleep(300);
    check('code' in (await props('Place')).fields && await underId() === '', 'after a write through «{ }» no stale refusal: ' + await underId());
    // a field drafted with a value type of the graph
    await rootAdd(); await sleep(500);
    await page.keyboard.type('ver');
    await inDecl(`const s = dt.querySelector('.json-draft select.json-value-select'); s.value = 'semver'; s.dispatchEvent(new Event('change', { bubbles: true }))`); await sleep(200);
    await inDecl(`dt.querySelector('.json-draft .json-draft-ok').click()`); await sleep(900);
    check(JSON.stringify((await props('Place')).fields.ver) === '{"value":"semver"}', 'a field drafted as SemVer is stored so: ' + JSON.stringify((await props('Place')).fields.ver));
    // a field written as a bare value (through «{ }»): refused in plain words
    await inDecl(`dt.querySelector('.json-raw-toggle').click()`); await sleep(300);
    await blurWith('.node-props .decl-tree textarea.json-raw', '{"id": {"value": "text", "required": true}, "bare": "bla"}'); await sleep(900);
    const bare = await page.$eval('.error', (e) => e.textContent).catch(() => '');
    check(/Поле объявляется своим типом значения — выберите его/.test(bare) && !/не того вида/.test(bare) && !('bare' in (await props('Place')).fields),
      'a bare value as a field is refused in plain words: ' + bare.slice(0, 160));
    await page.evaluate(() => { const b = document.querySelector('.error button'); if (b) b.click(); });

    // a value type: its base in words and what it takes, out of the free grid
    await page.goto(app.base + '#/c/stage', { waitUntil: 'networkidle0' }); await sleep(900);
    check(await page.$eval('.node-props .vt-base-select', (s) => s.selectedOptions[0].textContent) === 'текст', 'a value type\'s base is shown in words');
    check(await page.$eval('.node-props .vt-form .decl-enum', (i) => i.value) === 'dev, prod', 'and its allowed values');
    check(!(await page.$$eval('.node-props .prop-key', (ks) => ks.some((k) => ['base', 'enum'].includes(k.value)))), 'base and enum are out of the free grid');
    check(!/[{}]/.test(await rawText()), 'no raw object text in the value type\'s popup');
    await blurWith('.node-props .vt-form .decl-enum', 'dev, stage, prod'); await sleep(900);
    check(JSON.stringify((await props('stage')).enum) === '["dev","stage","prod"]' && (await props('stage')).base === 'text', 'an edit of its values is stored: ' + JSON.stringify(await props('stage')));
    await page.$eval('.node-props .vt-base-select', (s) => { s.value = 'integer'; s.dispatchEvent(new Event('change', { bubbles: true })); }); await sleep(900);
    const vtNow = await props('stage');
    check(vtNow.base === 'integer' && vtNow.enum.length === 3 && await page.$eval('.node-props .vt-base-select', (s) => s.selectedOptions[0].textContent) === 'целое число',
      'a base change is stored, the rest kept: ' + JSON.stringify(vtNow));
  }

  // an armed removal takes the item it was armed on, wherever it went meanwhile
  {
    const armed = await page.evaluate(() => {
      const f = (v, path, was) => JSON.stringify(cljs.core.clj__GT_js(loretile.fields.json_without_armed(cljs.core.js__GT_clj(v), cljs.core.js__GT_clj(path), cljs.core.js__GT_clj(was))));
      return [f({ t: ['a', 'b', 'c', 'd'] }, ['t', 2], 'c'),     // in place
              f({ t: ['a', 'c', 'd'] }, ['t', 2], 'c'),          // another removal closed first: c moved to 1
              f({ t: ['c', 'a', 'b'] }, ['t', 2], 'c'),          // reordered meanwhile
              f({ t: ['a', 'b'] }, ['t', 1], 'c')];              // gone already
    });
    check(armed.join(' ') === '{"t":["a","b","d"]} {"t":["a","d"]} {"t":["a","b"]} {"t":["a","b"]}',
      'an armed list removal takes its own item after a move or another removal: ' + armed.join(' '));
  }

  // a VIEWER (sign-in through the proxy, role «viewer»): the values read, no input
  // (the Docker walkthrough 2026-12-22: the read-only rule hid the inputs, and with them every value)
  {
    const sso = await startApp({ config: ':auth {:trust-headers true} :api {:clients {"svc" "tok-svc"}}' });
    const put = (body) => fetch(sso.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer tok-svc', 'content-type': 'application/json' },
      body: JSON.stringify(body) }).then((r) => r.json());
    await put({ graph: ONT, id: 'o1', create: { title: 'Services', ontology: 'ontology' },
      nodes: [{ id: 'Service', title: 'Service', properties: { fields: { env: { value: 'text', enum: ['dev', 'prod'], labels }, replicas: { value: 'integer' },
        public: { value: 'boolean' }, notes: { value: 'text' } } } }] });
    await put({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
      nodes: [{ id: 's2', type: 'Service', title: 'Бета', properties: { env: 'prod', replicas: 5, public: true } }] });
    const admin = { LORETILE_USER: 'boss@acme.com', LORETILE_ROLES: 'admin' };
    for (const g of [DATA, ONT]) await graphOp(sso.base, 'grant', { graph: g, principal: '*', role: 'viewer' }, admin);
    const ctx = await browser.createBrowserContext();
    const vp = await ctx.newPage();
    vp.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await vp.setViewport({ width: 1280, height: 900 });
    await vp.setExtraHTTPHeaders({ LORETILE_USER: 'viewer@acme.com', LORETILE_ROLES: 'viewer' });
    await vp.goto(sso.base, { waitUntil: 'networkidle0' });
    await vp.evaluate(() => {
      localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await vp.reload({ waitUntil: 'networkidle0' });
    await vp.goto(sso.base + '#/g/' + encodeURIComponent(DATA) + '/c/s2', { waitUntil: 'networkidle0' });
    await vp.waitForSelector('.node-props .field-shown', { timeout: 15000 }).catch(() => {}); await sleep(500);
    const shown = await vp.$$eval('.node-props .field-shown', (rs) => rs.map((r) => [r.dataset.field, r.querySelector('.field-value').textContent]).sort());
    check(await vp.$('.app.read-only') !== null && JSON.stringify(shown) === JSON.stringify([['env', 'Production'], ['public', 'да'], ['replicas', '5']]),
      'a viewer reads a typed node\'s values as text — the label, the number, yes (an unset field absent): ' + JSON.stringify(shown));
    check(await vp.$('.node-props .fields-form input, .node-props .fields-form select') === null, '… with no input that looks editable');
    await ctx.close();
    await sso.stop();
  }

  await browser.close();
  await app.stop();
  console.log(failures ? `TYPED FIELDS CHECK FAILED: ${failures}` : 'TYPED FIELDS CHECK OK');
  process.exit(failures ? 1 : 0);
})();
