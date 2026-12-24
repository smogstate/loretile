// The ontology page and the node popup's structure (2026-12-04). #/ontology: the
// model check in words (each problem where it is — a link to its type — how to
// fix it and the principle it breaks; absent once the model is clean), the
// interfaces with their members, the value types with their limits, no
// declaration key offered as a map property, the «+ question» absent until
// there is a question, no `value` null warning. min above max refused at the
// server. The popup: a sticky head, no «accepted» chip outside learning, the
// node's fields first (labelled in words) and its look folded, links grouped
// by relation and direction with counts, folded past five, the content capped
// when maximised, a bottom sheet on a phone; a type the model check names
// carries a badge. READ ONLY (a viewer, the graph as it stood): a type's field
// tree reads — keys and values as text, folds open and close, no edit control
// (2026-12-24: the read-only rule hid every button, and the tree was all buttons).
// Usage: node test/onto-page-check.js (SHOTS=<dir> saves screenshots)
const puppeteer = require('puppeteer-core');
const { startApp, graphOp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;

const ONT = 'urn:test:onto:model', ONT2 = 'urn:test:onto:clean', DATA = 'urn:test:onto:fleet';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  const fields = {
    slo: { value: 'number', min: 90, max: 100, example: 99.9, description: 'Availability target, in percent' },
    on_call_rota: { value: 'text' }, replicas: { value: 'integer', min: 0 } };
  // a model with one problem the ontology graph keeps while it is written: «tier» narrows nothing
  check((await patch({ graph: ONT, id: 'm1', create: { title: 'Онтология', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { ...fields, tier: { required: true } } } },
            { id: 'Operated', type: 'interface', title: 'Operated', properties: { fields: { oncall: { value: 'text' } } } },
            { id: 'pct', type: 'value-type', title: 'Процент', properties: { base: 'number', min: 0, max: 100 } },
            { id: 'semver', type: 'value-type', title: 'Версия', properties: { base: 'text', pattern: '^v[0-9]+[.][0-9]+$', example: 'v1.2' } },
            { id: 'Team', title: 'Team' }],
    edges: [{ from: 'Service', relation: 'implements', to: 'Operated' }, { from: 'Service', relation: 'owned-by', to: 'Team', label: 'принадлежит' }] })).stored,
  'an ontology graph with an interface, a value type and one model problem');
  // min above max: refused at the server, as written (it used to be kept)
  const crossed = await patch({ graph: ONT, id: 'm2', nodes: [{ id: 'Service', title: 'Service', properties: { fields: { ...fields, slo: { ...fields.slo, max: 50 } } } }] });
  check(!crossed.stored && /crossed-limits/.test(JSON.stringify(crossed)), 'min 90 above max 50 is refused by the server: ' + JSON.stringify(crossed).slice(0, 160));
  const misfit = await patch({ graph: ONT, id: 'm3', nodes: [{ id: 'pct', type: 'value-type', title: 'Процент', properties: { base: 'number', min: 0, max: 100, example: 150 } }] });
  check(!misfit.stored && /example-misfit/.test(JSON.stringify(misfit)), 'an example its own limits refuse is refused: ' + JSON.stringify(misfit).slice(0, 120));

  // a clean ontology and a data graph: a service with eight links
  check((await patch({ graph: ONT2, id: 'c1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields } }, { id: 'Team', title: 'Team' }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает', inverse: 'вызывается' },
            { from: 'Service', relation: 'owned-by', to: 'Team', label: 'принадлежит' }] })).stored, 'a clean ontology');
  const svc = (i) => ({ id: 's' + i, type: 'Service', title: 'Сервис ' + i, properties: { slo: 99.5, on_call_rota: 'ops', replicas: i } });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT2 },
    nodes: [0, 1, 2, 3, 4, 5, 6, 7].map(svc).concat([{ id: 't1', type: 'Team', title: 'Платформа' }]),
    edges: [1, 2, 3, 4, 5, 6, 7].map((i) => ({ from: 's0', relation: 'calls', to: 's' + i })).concat([{ from: 's0', relation: 'owned-by', to: 't1' }, { from: 's1', relation: 'calls', to: 's2' }]) })).stored,
  'a data graph: Сервис 0 calls seven, owned by a team');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const page = await browser.newPage();
  const warnings = [];
  page.on('console', (m) => { if (/should not be null/.test(m.text())) warnings.push(m.text()); });
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  const open = async (g, hash, theme, locale) => {
    await page.evaluate((g, d, o, o2, theme, locale) => {
      localStorage.clear(); sessionStorage.clear(); localStorage.setItem('loretile-locale', locale || 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      if (theme) localStorage.setItem('loretile-theme', theme);
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o2}"} {:id "${o}" :title "Онтология" :ontology "ontology"} {:id "${o2}" :title "Сервисы" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', `"${g}"`); sessionStorage.setItem('loretile-graph', `"${g}"`);
    }, g, DATA, ONT, ONT2, theme, locale);
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.goto(app.base + hash, { waitUntil: 'networkidle0' }); await sleep(900);
  };
  const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });

  // --- the ontology page --------------------------------------------------------------
  await open(ONT, '#/ontology');
  const mc = await page.$eval('.model-check', (s) => ({ text: s.textContent, n: s.querySelector('h3 .problem-badge').textContent,
    href: s.querySelector('.model-problem a.mp-where') && s.querySelector('.model-problem a.mp-where').getAttribute('href'),
    where: s.querySelector('.model-problem .mp-where').textContent })).catch(() => null);
  check(mc && mc.n === '1' && mc.where === 'Service · tier' && mc.href === '#/c/Service', 'the model check lists the problem where it is, linked to its type: ' + JSON.stringify(mc && [mc.n, mc.where, mc.href]));
  check(mc && /укажи его тип значения/.test(mc.text) && /Принцип: Каждое поле объявляй ОДИН раз/.test(mc.text), 'with how to fix it and the principle it breaks');
  const ifc = await page.$eval('.onto-interfaces', (s) => s.textContent).catch(() => '');
  check(/Operated/.test(ifc) && /Service/.test(ifc) && /oncall/.test(ifc), 'interfaces are listed with their members and fields: ' + ifc);
  const vts = await page.$eval('.onto-value-types', (s) => s.textContent).catch(() => '');
  check(/pct/.test(vts) && /Процент/.test(vts) && /число · 0–100/.test(vts), 'value types are listed with their base and limits: ' + vts);
  // plain words (novice walk 2026-12-05): a pattern by its example, the regex only behind its ⓘ;
  // each technical term once, in brackets after the plain one
  const plain = await page.$eval('.ontology-page', (p) => ({ text: p.innerText, h2: p.querySelector('h2').textContent,
    info: [...p.querySelectorAll('.onto-value-types .vt-pattern')].map((e) => e.getAttribute('title')) }));
  check(/например: v1\.2/.test(vts) && !plain.text.includes('^v[0-9]') && plain.info.some((x) => x.includes('^v[0-9]+[.][0-9]+$')),
    'a pattern shows as its example, the regex only in its ⓘ: ' + JSON.stringify(plain.info));
  const once = (s) => plain.text.split(s).length - 1;
  check(plain.h2 === 'Онтология графа' && once('(типы значений)') === 1 && once('(вопросы компетенции)') === 1
    && once('Интерфейсы — поля, общие для нескольких типов') === 1 && /Форматы значений/.test(plain.text) && /Вопросы, на которые граф должен отвечать/.test(plain.text),
    'plain headings, each technical term once in brackets: ' + plain.h2);
  check(!/движок|grounded-in/i.test(plain.text), 'no «движок», no grounded-in on the page');
  const mp = await page.$$eval('.graph-props .map-prop option', (os) => os.map((o) => o.value));
  check(!mp.some((v) => ['fields', 'identity', 'base', 'min', 'max', 'example', 'pattern'].includes(v)), 'no declaration key is offered as the property under titles: ' + mp.join());
  check(!(await page.$('.cq-form .cq-add')), '«+ question» is absent while there is no question');
  const w = await page.$eval('.cq-form', (f) => [f.getBoundingClientRect().width, f.querySelector('.cq-q').getBoundingClientRect().width]);
  check(w[1] >= w[0] - 2, 'the question takes the whole row: ' + w.join(' / '));
  await page.type('.cq-form .cq-q', 'Кто владеет сервисом?'); await sleep(200);
  check(!!(await page.$('.cq-form .cq-add')), 'and is there once one is typed');
  await shot('ontology-page-model-check');
  await page.evaluate(() => document.querySelector('.model-check').scrollIntoView()); await shot('ontology-page-model-check-top');
  await page.click('.model-problem a.mp-where'); await sleep(900);
  check(/\/c\/Service$/.test(page.url()) && /Проблем онтологии: 1/.test(await page.$eval('.gpopup .problem-badge', (e) => e.textContent).catch(() => '')),
    'the link opens the type, whose popup carries the problem badge');
  check(!(await page.$('.gpopup .links:not(.relation-row .links)')), 'a type\'s links are not listed twice (only in its relation rows)');
  await shot('type-popup-tree');
  check(warnings.length === 0, 'no «value should not be null» warning: ' + warnings.slice(0, 2).join(' | '));
  // an id is shown by its name, never as a keyword («:Service»)
  const kw = /(^|[\s(«"\[,])\:[A-Za-z]/;
  check(mc && !kw.test(mc.text), 'no «:id» in the model check: ' + (mc && mc.text.slice(0, 160)));

  // a German page: the advice and the principle in German (loretile.design's :de)
  await open(ONT, '#/ontology', null, 'de');
  const de = await page.$eval('.model-check', (s) => s.textContent).catch(() => '');
  check(/gib ihm einen Werttyp/.test(de) && /Deklariere jedes Feld EINMAL/.test(de) && !/give it a value/.test(de),
    'a German page shows the model check\'s advice in German: ' + de.slice(0, 200));
  check(!kw.test(de), 'no «:id» there either');
  // and the refusal banner too: an unsafe pattern, written through the page's store
  await page.evaluate(() => loretile.store.append_BANG_(cljs.reader.read_string(
    '{:ev/type :change :ops [[:node-set "Service" {:properties {"fields" {"x" {"value" "text" "pattern" "^(a+)+$"}}}}]]}')));
  await sleep(1500);
  const banner = await page.$eval('.error', (e) => e.textContent).catch(() => '');
  check(/Die Ontologie geht nicht auf/.test(banner) && /keine Gruppen/.test(banner) && !kw.test(banner),
    'the refusal banner on a German page says why in German: ' + banner.slice(0, 200));

  // the problem fixed: the section goes
  check((await patch({ graph: ONT, id: 'm4', nodes: [{ id: 'Service', title: 'Service', properties: { fields } }] })).stored, 'the problem fixed over the API');
  await open(ONT, '#/ontology');
  check(!(await page.$('.model-check')), 'a clean model: no model check section');

  // --- a data graph's page: its model by name, never its URN; labels first, ids a muted line
  await open(DATA, '#/ontology');
  const dp = await page.$eval('.ontology-page', (p) => ({ text: p.innerText, bound: (p.querySelector('.bound-note') || {}).textContent,
    tip: (p.querySelector('.bound-note .bound-title') || {}).title, open: !!p.querySelector('.bound-note button.open-model'),
    names: [...p.querySelectorAll('table.onto td.onto-name')].map((td) => [td.firstChild.textContent, (td.querySelector('.onto-id') || {}).textContent || null]) }));
  check(/Онтология этого графа: «Сервисы»/.test(dp.bound) && dp.open && !/urn:/.test(dp.text) && dp.tip === ONT2,
    'the head names the model in words with «Открыть онтологию», the URN only in its tooltip: ' + dp.bound);
  check(dp.names.some(([l, id]) => l === 'вызывает' && id === 'calls') && dp.names.some(([l, id]) => l === 'Service' && id === null),
    'a relation by its words, its id a second line; an id equal to its label not repeated: ' + JSON.stringify(dp.names));
  check(!/движок|grounded-in|Словарь/i.test(dp.text), 'no «движок», «словарь» or grounded-in on a data graph\'s page');
  await page.click('.bound-note button.open-model'); await sleep(1200);
  check(await page.evaluate(() => loretile.store.current.state) === ONT2, '«Открыть онтологию» opens the model graph');

  // --- the popup on a data node ---------------------------------------------------------
  await open(DATA, '#/c/s0');
  check(!(await page.$('.gpopup .panel-head .badge:not(.node-type-badge)')), 'no «accepted» chip on a data node');
  const lab = await page.$$eval('.gpopup .field-name', (ls) => ls.map((l) => [l.dataset.field, l.firstChild.textContent]));
  check(JSON.stringify(lab) === JSON.stringify([['on_call_rota', 'On call rota'], ['replicas', 'Replicas'], ['slo', 'Availability target, in percent']]),
    'fields are labelled in words: ' + JSON.stringify(lab));
  check(await page.$eval('.gpopup .node-props', (s) => { const f = s.querySelector('.fields-form'), l = s.querySelector('.node-look');
    return !!f && !!l && !l.open && (f.compareDocumentPosition(l) & Node.DOCUMENT_POSITION_FOLLOWING) > 0; }), 'the fields come first, the look folded after them');
  const groups = () => page.$$eval('.gpopup .rel-group', (gs) => gs.map((g) => [g.querySelector('.rel-group-label').textContent, g.querySelector('.rel-group-n').textContent,
    g.querySelector('.rel-group-head').getAttribute('aria-expanded'), g.querySelectorAll('.chip').length]));
  check(JSON.stringify(await groups()) === JSON.stringify([['Вызывает →', '7', 'false', 0], ['Принадлежит →', '1', 'true', 1]]),
    'links grouped by relation and direction with counts, seven folded, each heading its word with a capital: ' + JSON.stringify(await groups()));
  await page.click('.gpopup .rel-group .rel-group-head'); await sleep(300);
  check((await groups())[0][3] === 7 && (await groups())[0][2] === 'true', 'a tap opens the group: seven chips');
  await shot('popup-desktop');
  // sticky head: scrolled to the end, the title and the tools stay
  await page.setViewport({ width: 1280, height: 600, deviceScaleFactor: 1 }); await sleep(400);
  await page.$eval('.gpopup .panel', (p) => { p.scrollTop = p.scrollHeight; }); await sleep(300);
  const st = await page.$eval('.gpopup .panel', (p) => [p.scrollTop, p.getBoundingClientRect().top, p.querySelector('.panel-head').getBoundingClientRect().top]);
  check(st[0] > 0 && Math.abs(st[2] - st[1]) < 2, 'the head stays at the top while the body scrolls: ' + st.join(' / '));
  await shot('popup-desktop-scrolled');
  await page.$eval('.gpopup .panel', (p) => { p.scrollTop = 0; });
  await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 }); await sleep(400);
  await page.click('.gpopup .pt-max'); await sleep(400);
  const mw = await page.$eval('.gpopup .node-props', (s) => s.getBoundingClientRect().width);
  check(mw <= 1101, 'maximised, the content capped at 1100px: ' + mw);
  await shot('popup-maximised');
  await page.click('.gpopup .pt-max'); await sleep(200);
  // the chip opens the other end
  await page.evaluate(() => [...document.querySelectorAll('.gpopup .chip')].find((c) => /Сервис 2/.test(c.textContent)).click()); await sleep(800);
  check(/\/c\/s2$/.test(page.url()) && JSON.stringify((await groups()).map((g) => g.slice(0, 2))) === JSON.stringify([['Вызывается ←', '2']]),
    'a chip opens its node, which reads the relation back: ' + JSON.stringify(await groups()));

  // --- a model's own kinds in the UI's words (2026-12-09: «interface» / «value type» in every language)
  for (const [loc, iface, vt, ty] of [['ru', 'Интерфейс', 'Формат значения', 'Тип'], ['en', 'Interface', 'Value format', 'Type'], ['de', 'Schnittstelle', 'Werteformat', 'Typ']]) {
    await open(ONT, '#/c/Team', null, loc);
    const b0 = await page.$eval('.gpopup .node-type-badge', (e) => e.textContent).catch(() => '');
    await open(ONT, '#/c/Operated', null, loc);
    const b1 = await page.$eval('.gpopup .node-type-badge', (e) => e.textContent).catch(() => '');
    await open(ONT, '#/c/pct', null, loc);
    const b2 = await page.$eval('.gpopup .node-type-badge', (e) => e.textContent).catch(() => '');
    check(b0 === ty && b1 === iface && b2 === vt, `${loc}: a type's, an interface's and a value type's popup name their kind in words: ${b0} / ${b1} / ${b2}`);
  }

  // --- a phone: a bottom sheet ----------------------------------------------------------
  await page.setViewport({ width: 390, height: 844, deviceScaleFactor: 1, isMobile: true, hasTouch: true });
  await open(DATA, '#/c/s0');
  const sheet = await page.$eval('.gpopup', (g) => { const r = g.getBoundingClientRect(); return [r.left, r.right, r.top, r.bottom, r.height]; });
  check(sheet[0] === 0 && sheet[1] === 390 && Math.abs(sheet[3] - 844) < 4 && sheet[2] > 100 && sheet[4] <= 844 * 0.85 + 1,
    'on a phone the popup is a bottom sheet, the map above it: ' + sheet.join(' / '));
  await shot('popup-phone-sheet');
  await page.$eval('.gpopup .panel', (p) => { p.scrollTop = p.scrollHeight; }); await sleep(300);
  const st2 = await page.$eval('.gpopup .panel', (p) => [p.getBoundingClientRect().top, p.querySelector('.panel-head').getBoundingClientRect().top]);
  check(Math.abs(st2[1] - st2[0]) < 2, 'its head stays too: ' + st2.join(' / '));

  // --- read only: a type's field tree as text (2026-12-24, a tablet: rows of bare «:») ---
  // what a declaration tree shows: each row's key and value as the reader sees them, visible ones only
  const treeRead = (pg) => pg.evaluate(() => {
    const seen = (e) => !!e && e.getClientRects().length > 0 && getComputedStyle(e).visibility !== 'hidden';
    const t = document.querySelector('.gpopup .decl-tree .json-tree');
    if (!t) return null;
    return { rows: [...t.querySelectorAll('.json-row')].map((r) => {
      const k = r.querySelector(':scope > .json-k'), v = r.querySelector(':scope > .json-v, :scope > .json-sum');
      return [seen(k) ? k.textContent : '', seen(v) ? v.textContent : ''];
    }),
    buttons: t.closest('.decl-tree').querySelectorAll('button, input, select, textarea, .json-add-row, .json-acts').length,
    head: seen(document.querySelector('.gpopup .decl-tree .json-head .json-fold')) };
  });
  const readsWhole = (r) => r && r.rows.length > 3 && r.rows.every(([k, v]) => k.trim() && v.trim());
  const foldsWork = (pg, label) => foldsWork1(pg, label).catch((e) => check(false, `${label}: the folds: ${e.message}`));
  const foldsWork1 = async (pg, label) => {
    const n0 = (await treeRead(pg)).rows.length;
    await pg.evaluate(() => [...document.querySelectorAll('.gpopup .decl-tree .json-row')].find((r) => r.querySelector('.json-k').dataset.k === 'slo').querySelector('.json-tw[role=button]').click());
    await sleep(200);
    const n1 = (await treeRead(pg)).rows.length;
    await pg.evaluate(() => [...document.querySelectorAll('.gpopup .decl-tree .json-row')].find((r) => r.querySelector('.json-k').dataset.k === 'slo').querySelector('.json-tw[role=button]').focus());
    await pg.keyboard.press('Enter'); await sleep(200);
    const n2 = (await treeRead(pg)).rows.length;
    await pg.click('.gpopup .decl-tree .json-fold[role=button]'); await sleep(200);
    const n3 = (await treeRead(pg) || { rows: [] }).rows.length;
    await pg.click('.gpopup .decl-tree .json-fold[role=button]'); await sleep(200);
    check(n1 < n0 && n2 === n0 && n3 === 0 && (await treeRead(pg)).rows.length === n0,
      `${label}: a fold closes by a tap and opens by Enter, the head folds the whole tree: ${[n0, n1, n2, n3].join(' / ')}`);
  };
  {
    const ROT = 'urn:test:onto:ro';
    const sso = await startApp({ config: ':auth {:trust-headers true} :api {:clients {"svc" "tok-svc"}}' });
    const put = (body) => fetch(sso.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer tok-svc', 'content-type': 'application/json' },
      body: JSON.stringify(body) }).then((r) => r.json());
    check((await put({ graph: ROT, id: 'r1', create: { title: 'Сервисы', ontology: 'ontology' },
      nodes: [{ id: 'Service', title: 'Service', properties: { identity: 'code', fields: { ...fields, code: { value: 'text', required: true, search: 'words' },
        tier: { value: 'text', enum: ['gold', 'silver'] } } } }, { id: 'Team', title: 'Team' }],
      edges: [{ from: 'Service', relation: 'owned-by', to: 'Team', label: 'принадлежит', inverse: 'владеет' }] })).stored, 'a read-only case: an ontology graph');
    await graphOp(sso.base, 'grant', { graph: ROT, principal: '*', role: 'viewer' }, { LORETILE_USER: 'boss@acme.com', LORETILE_ROLES: 'admin' });
    const ctx = await browser.createBrowserContext();
    const vp = await ctx.newPage();
    vp.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await vp.setExtraHTTPHeaders({ LORETILE_USER: 'viewer@acme.com', LORETILE_ROLES: 'viewer' });
    for (const [w, h, dpr] of [[1280, 900, 1], [600, 1000, 2]]) {
      await vp.setViewport({ width: w, height: h, deviceScaleFactor: dpr });
      await vp.goto(sso.base, { waitUntil: 'networkidle0' });
      await vp.evaluate(() => {
        localStorage.setItem('loretile-locale', 'ru');
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      });
      await vp.reload({ waitUntil: 'networkidle0' });
      await vp.goto(sso.base + '#/g/' + encodeURIComponent(ROT) + '/c/Service', { waitUntil: 'networkidle0' });
      await vp.waitForSelector('.gpopup .decl-tree .json-row', { timeout: 15000 }).catch(() => {}); await sleep(600);
      const r = await treeRead(vp);
      const slo = r && r.rows.find(([k]) => k === 'slo');
      const words = r && r.rows.map(([k, v]) => k + ': ' + v).join(' | ');
      check(await vp.$('.app.read-only') !== null && readsWhole(r) && slo && r.head,
        `${w}×${h}: a viewer reads a type's field tree — every key and value as text: ` + (words || '').slice(0, 300));
      check(/формат значения: число/.test(words) && /обязательное: да/.test(words) && /поиск: по словам/.test(words) && /допустимые значения: \[ \S+ 2 \]/.test(words),
        `${w}×${h}: … in words — the value type, a flag as yes, the search mode, an enum's values: ` + (words || '').slice(300, 1200));
      check(r && r.buttons === 0, `${w}×${h}: … with no edit, kind, «⋯», × or «+ add» control: ` + (r && r.buttons));
      const ro = await vp.evaluate(() => ({ key: (document.querySelector('.gpopup .decl-identity-value') || {}).textContent,
        rel: (document.querySelector('.gpopup .rel-id-shown') || {}).textContent,
        group: !!document.querySelector('.gpopup .rel-group-head') && document.querySelector('.gpopup .rel-group-head').getClientRects().length > 0,
        relWords: (document.querySelector('.gpopup .relation-row .record-props') || {}).textContent }));
      check(ro.key === 'code' && ro.rel === 'owned-by' && ro.group && /принадлежит/.test(ro.relWords || '') && /владеет/.test(ro.relWords || ''),
        `${w}×${h}: the key field, the relation's id and words and its links' heading read too: ` + JSON.stringify(ro));
      if (SHOTS || process.env.RO_SHOTS) await vp.screenshot({ path: `${process.env.RO_SHOTS || SHOTS}/ro-tree-viewer-${w}.png` });
      if (w === 1280) await foldsWork(vp, 'a viewer');
    }
    await ctx.close();
    await sso.stop();
  }
  // the graph as it stood: the same tree, read
  {
    await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1, isMobile: false, hasTouch: false });
    await open(ONT, '#/c/Service');
    await page.click('.nav-asof'); await sleep(200);
    await page.evaluate(() => {
      const el = document.querySelector('.asof-valid'), d = new Date(Date.now() + 60000);
      const v = new Date(d - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(el, v);
      el.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await sleep(900);
    await page.keyboard.press('Escape'); await sleep(200);
    if (!(await page.$('.gpopup .decl-tree'))) { await page.goto(app.base + '#/c/Service', { waitUntil: 'networkidle0' }); await sleep(900); }
    const r = await treeRead(page);
    check(await page.$('.app.past') !== null && readsWhole(r) && r.buttons === 0,
      'in the past a type\'s field tree reads as text, no edit control: ' + (r ? r.rows.map(([k, v]) => k + ': ' + v).join(' | ').slice(0, 200) + ' · ' + r.buttons : 'no tree'));
    if (SHOTS || process.env.RO_SHOTS) await page.screenshot({ path: `${process.env.RO_SHOTS || SHOTS}/ro-tree-past.png` });
    await foldsWork(page, 'the past');
  }

  // --- dark ------------------------------------------------------------------------------
  if (SHOTS) {
    await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 });
    await open(DATA, '#/c/s0', 'dark'); await shot('popup-desktop-dark');
    await open(ONT, '#/c/Service', 'dark'); await shot('type-popup-tree-dark');
    await open(ONT, '#/ontology', 'dark'); await shot('ontology-page-dark');
    await page.setViewport({ width: 390, height: 844, deviceScaleFactor: 1, isMobile: true, hasTouch: true });
    await open(DATA, '#/c/s0', 'dark'); await shot('popup-phone-sheet-dark');
  }

  await browser.close();
  await app.stop();
  console.log(failures ? `ONTO PAGE CHECK FAILED: ${failures}` : 'ONTO PAGE CHECK OK');
  process.exit(failures ? 1 : 0);
})();
