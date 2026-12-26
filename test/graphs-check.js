// The fourth use case (wiki/Continuous-Learning.md §9): several graphs side
// by side, so a person can bring their own material into a graph of their
// own. The app shell (2026-12-04): a first visit makes no graph; the top bar
// names the open graph and its kind and switches graphs; the Graphs view is
// one list with kind tags; the «new graph» form offers the server's
// ontologies and a URN from the title, checked as typed; a data graph shows
// no learning chrome. The novice walk (2026-12-05): no word of where a graph
// is kept, the demos ONCE (rows tagged «пример»), the switcher's «Недавние»,
// rename in place, delete asked in the row, downloads in plain words. Examples
// open as their read-only originals; «Дублировать…» makes a graph of one's own,
// a new id and a name, nothing marking it a copy; the list's chips and search
// (2026-12-09). Plus publish-and-pin (wiki/Data-Model.md): a learner in flight keeps
// folding at the publication they started under, while the author edits on.
// Usage: node test/graphs-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp, live, liveEval } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  // reagent's «Reactive deref not supported in lazy seq»: a render that misses updates
  const lazyDerefs = [];
  page.on('console', (m) => { if (/Reactive deref not supported in lazy seq/.test(m.text()) && /filter-chip/.test(m.text())) lazyDerefs.push(m.text().slice(0, 200)); });
  // the Graphs view asks nothing through the browser's dialogs any more
  const dialogs = [];
  page.on('dialog', (d) => { dialogs.push(d.message()); d.accept(); });
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    localStorage.setItem('loretile-tour-done', '1');
    localStorage.setItem('loretile-chat-tour-done', '1');
    localStorage.setItem('loretile-learn-tour-done', '1'); localStorage.setItem('loretile-views-tour-done', '1');
  });
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(300);

  const nodes = () => page.evaluate(() => document.querySelectorAll('.node').length);
  // how many graphs the server holds (an example opened makes none)
  const held = () => page.evaluate(async () => (await (await fetch('api/graphs')).text()).match(/:seq /g).length);
  const chips = () => page.$$eval('.graph-filter .filter-chip', (cs) => cs.map((c) => [c.dataset.filter, +c.querySelector('.chip-n').textContent, c.classList.contains('on')]));

  // a fresh install has no graph: none is made behind the person's back (2026-12-04)
  const rows0 = await G.listRows(page, BASE);
  check(rows0.length === 0, 'a fresh install has no graph — none is made for a first visit');
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(600);
  check(await page.$('.graphs-page .graph-list .demo-row') !== null && await page.$('.first-visit .new-graph-form') !== null,
    'the map of no graph is the Graphs view: the demos and the «new graph» form');
  const first = await page.evaluate(() => ({
    text: document.querySelector('.graphs-page').innerText,
    lead: !!document.querySelector('.first-visit-lead'),
    rows: [...document.querySelectorAll('.graph-list .entity-row')].map((r) => ({ t: r.querySelector('.entity-title').textContent,
      ex: !!r.querySelector('.example-tag'), meta: r.querySelector('.entity-meta').textContent })),
    extra: document.querySelectorAll('.graphs-page .demo-pick, .graphs-page .add-demo, .modal').length,
  }));
  check(!/устройств|сервер/i.test(first.text), 'the first visit says nothing of a device or a server');
  check(!first.lead, 'no lead above a list that has graphs in it');
  // the shipped pack «Основа» is listed too (no add-on: no «Flow») — read-only ontologies, no examples (wiki/Ontology-Includes.md slice 5)
  const packs = ['Основа'];
  // the checks' course fixtures (test/lib/app.js: a fake add-on's graphs) are listed too, no examples
  const fixtures = ['SQL для аналитиков', 'Основы виноградарства'];
  const demoRows = first.rows.filter((r) => !packs.includes(r.t) && !fixtures.includes(r.t));
  check(first.rows.length === 8 && demoRows.length === 5 && demoRows.every((r) => r.ex && r.meta.length > 20)
    && [...packs, ...fixtures].every((p) => first.rows.some((r) => r.t === p && r.ex === false))
    && new Set(demoRows.map((r) => r.t)).size === 5 && (first.text.match(/SQL для аналитиков/g) || []).length === 1,
    `the demos are shown ONCE: rows of the one list, tagged «пример», each with its line (${first.rows.map((r) => r.t).join(' | ')})`);
  check(first.extra === 0, 'no demo cards, no «Демо-графы» button, no dialog');
  const chips0 = await chips();
  check(chips0.some(([f, n, on]) => f === 'all' && n === 8 && on) && chips0.some(([f, n]) => f === 'examples' && n === 5)
    && chips0.map((c) => c[0]).join() === 'all,models,data,courses,examples', `the list's chips count what they show; one that would show nothing is absent (${JSON.stringify(chips0)})`);
  check(await page.$eval('.first-visit input.new-graph-kind:checked', (e) => e.value).catch(() => '') === 'model',
    'the form starts on «Свою онтологию», never on a course');
  check(await page.$('.graph-switch') === null && await page.title() === 'Loretile', 'the top bar and the tab name no graph');
  await page.type('.first-visit .new-graph-title', 'Мой граф'); await sleep(200);
  check(await page.$eval('.first-visit .new-graph-id', (e) => e.value) === 'urn:local:moy-graf', 'its form offers a URN from the title: urn:local:<slug> by default');

  // open a shipped-like original (the SQL fixture, by its link): read-only — no graph made behind the person's back (2026-12-09)
  const held0 = await held();
  await G.openSql(page, BASE);
  await sleep(1500);
  const demoNodes = await nodes();
  check(demoNodes > 10, 'the demo graph loaded');
  check(await page.evaluate(() => cljs.core.deref(loretile.store.current)) === 'urn:loretile:demo:sql' && await page.$('.app.read-only') !== null
    && await page.$('.rail .nav-add') === null, 'the example opens as its original, read-only: no add on the rail');
  check(await held() === held0, 'opening it made no graph');
  // one plain line and the one way on, said as what it gives (#12)
  check(await page.$eval('.original-note .duplicate-open', (e) => e.textContent).catch(() => '') === 'Сделать свой граф…', 'the note offers «Сделать свой граф…»');
  check(/^Это общий пример: смотрите свободно\. Чтобы менять его/.test(await page.$eval('.original-note span', (e) => e.textContent).catch(() => '')),
    'the note says in one line why it cannot change and what helps: ' + await page.$eval('.original-note span', (e) => e.textContent).catch(() => ''));
  await page.click('.original-note .duplicate-open');
  await page.waitForSelector('.duplicate-form');
  const form = await page.evaluate(() => ({ name: document.querySelector('.duplicate-name').value, urn: document.querySelector('.duplicate-id').value,
    more: !document.querySelector('.duplicate-form details.new-graph-more').open }));
  check(form.name === 'SQL для аналитиков (2)' && form.urn === 'urn:local:sql-dlya-analitikov-2' && form.more,
    `a small form: the name prefilled, the URN offered from it under «Дополнительно» (${JSON.stringify(form)})`);
  await page.click('.duplicate-go');
  await app.loaded(page); await sleep(1200);
  check(await page.evaluate(() => cljs.core.deref(loretile.store.current)) === 'urn:local:sql-dlya-analitikov-2' && await held() === held0 + 1
    && await page.$eval('.graph-name .graph-title', (e) => e.textContent).catch(() => '') === 'SQL для аналитиков (2)' && await page.$('.duplicate-form') === null,
    'Create makes the graph under that URN and name and opens it');
  check(await nodes() === demoNodes && await page.$('.rail .nav-add') !== null && await page.$('.app.read-only') === null, 'it holds the same and takes edits');
  check(!/copy-of/.test(await page.evaluate(() => localStorage.getItem('loretile-graphs'))), 'nothing marks it a copy');
  check((await G.listRows(page, BASE)).length === 2, 'the original and the duplicate are graphs of their own');
  // a graph of the person's own, empty, beside it
  await G.newGraph(page, BASE, 'Мой граф');
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(600);
  check(await nodes() === 0 && (await G.listRows(page, BASE)).length === 3, 'a new graph is empty, the demo untouched');
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(300);
  check(await page.$('.demo-pick .demo-row') !== null, 'and its empty map offers the demos');

  // a graph of your own: create, author in it, and it stays separate
  await G.newGraph(page, BASE, 'Мой учебник');
  const rows3 = await G.listRows(page, BASE);
  check(rows3.length === 4, 'a new graph was created');
  check(rows3.some((r) => /^\*Мой учебник/.test(r)), 'and it is the one now open');
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(300);
  await page.evaluate(() => document.querySelector('.rail .nav-add').click());
  await page.waitForSelector('.modal input');
  await page.waitForSelector('.modal select.node-type option[value="Concept"]', { timeout: 10000 }); await page.select('.modal select.node-type', 'Concept');   // a graph on the Learning model
  await page.type('.modal input', 'Моя тема из PDF');
  await page.type('.modal textarea', 'Определение, которое я принял сам.');
  await page.click('.modal button.primary');
  await sleep(400);
  check(await nodes() === 1, 'a topic authored in my own graph');
  const ns = await page.evaluate(async () => ((await loretileLog()).match(/:ev\/ns "([^"]+)"/) || [])[1]);
  check(/^urn:/.test(ns) && ns !== 'urn:loretile:graph:demo', `the event carries the real namespace, not the "demo" stub (${ns})`);
  await G.openGraph(page, BASE, /SQL|аналитик/);
  await sleep(700);
  check(await nodes() === demoNodes, 'switching away and the demo graph is intact');
  await G.openGraph(page, BASE, /Мой учебник/);
  await sleep(700);
  check(await nodes() === 1, 'and my own graph kept its topic');

  // deep link #/g/{graph}/c/{node}: opens that graph and the node in it
  const sqlId = await page.evaluate(() => {
    const row = (localStorage.getItem('loretile-graphs').match(/\{[^}]*\}/g) || []).find((e) => /SQL для аналитиков \(2\)/.test(e));
    return ((row || '').match(/:id "([^"]+)"/) || [])[1];
  });
  check(!!sqlId, `the SQL demo's duplicate has a graph id (${sqlId})`);
  await page.evaluate((g) => { location.hash = '#/g/' + encodeURIComponent(g) + '/c/group-by'; }, sqlId);
  await sleep(900);
  check(await nodes() === demoNodes, 'the deep link switched to its graph');
  check(/GROUP BY/.test(await page.$eval('.panel-head h2', (e) => e.textContent).catch(() => '')),
    'and opened the node');
  check(await page.evaluate((g) => location.hash === '#/g/' + encodeURIComponent(g) + '/c/group-by', sqlId),
    'the address keeps naming the graph (a deep link) [' + await page.evaluate(() => location.hash) + ']');
  await page.evaluate(() => { location.hash = '#/g/' + encodeURIComponent('urn:test:no-such-graph') + '/c/group-by'; });
  await sleep(1000);
  check(await page.evaluate(() => location.hash) === '#/graphs' && /:graph-deleted/.test(await page.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.store.last_error)))),
    'an unknown graph: the Graphs view with the «deleted» notice, never a same-slug node of the open graph');
  await page.evaluate(() => { cljs.core.reset_BANG_(loretile.store.last_error, null); location.hash = '#/'; });
  await sleep(500);

  // --- publish and pin -------------------------------------------------------
  // start a run on the demo course, then edit that course's graph at HEAD and
  // prove the run in flight does not see the material change
  await page.goto(BASE + '#/learn/sql-analyst', { waitUntil: 'networkidle0' });
  await sleep(600);
  await page.click('.learn .start');
  await sleep(600);
  const firstTopic = await page.$eval('.qcard:not(.done) .qtopic', (e) => e.textContent);
  check(firstTopic.length > 0, `a run is in flight on «${firstTopic}»`);
  // on the duplicate, the open graph (the original holds the same course: the open one wins)
  const pinned = await page.evaluate((g) => {
    const s = localStorage.getItem('loretile-learn-sessions') || '';
    return /:pin "/.test(s) && s.includes(':graph "' + g + '"');
  }, sqlId);
  check(pinned, 'the run recorded its pin and its graph');

  // the author renames that very topic at HEAD (a MATERIAL change). The
  // author edits ONE graph at a time, so switch to the course's graph first
  // — the learner needed no such switch, which is the two hats working.
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' });
  await sleep(500);
  await G.openGraph(page, BASE, /SQL|аналитик/);
  await sleep(700);
  // the demo publishes this course, then another one: the other course's
  // publication is no change of THIS course (learning review 2026-11-20 B1)
  await page.goto(BASE + '#/course/sql-analyst', { waitUntil: 'networkidle0' }); await sleep(600);
  check(await page.$eval('.republish', (e) => e.disabled && /Обновлений нет/.test(e.textContent)).catch(() => false),
    'a freshly loaded course offers no update — another course published after it is not its change');
  await page.goto(BASE + '#/c/' + encodeURIComponent('group-by'), { waitUntil: 'networkidle0' });
  await sleep(800);
  check(/GROUP BY/.test(await page.$eval('.panel-head h2', (e) => e.textContent)), 'author opens the topic at HEAD');
  await page.click('.def-row .pt-edit');
  await sleep(250);
  await page.$eval('.def-row .form.edit input', (el) => { el.value = ''; });
  await page.type('.def-row .form.edit input', 'ПЕРЕИМЕНОВАНО АВТОРОМ');
  await page.click('.def-row .form.edit label.check input');
  await page.click('.def-row .form.edit button.primary');
  await sleep(400);
  check(/ПЕРЕИМЕНОВАНО/.test(await page.$eval('.panel-head h2', (e) => e.textContent)),
    'the material rename landed at HEAD');

  // back into the run and walk the diagnostic until the renamed topic is
  // dealt: its card must still carry the title as PUBLISHED, not as edited
  await page.goto(BASE + '#/learn/sql-analyst', { waitUntil: 'networkidle0' });
  await sleep(700);
  const seen = [];
  for (let i = 0; i < 14; i++) {
    const card = await page.$('.qcard:not(.done)');
    if (!card) break;
    seen.push(await page.$eval('.qcard:not(.done) .qtopic', (e) => e.textContent));
    if (await page.$('.qcard:not(.done) .opt')) {
      await liveEval(page, () => document.querySelector('.qcard:not(.done) .opt').click());
    } else {
      await page.type('.qcard:not(.done) input', 'x');
      await live(page, '.qcard:not(.done) button.primary');
    }
    await sleep(160);
  }
  const feed = await page.$eval('.feed', (e) => e.innerText);
  check(!/ПЕРЕИМЕНОВАНО/.test(feed), "the run in flight does NOT see the author's material change");
  check(seen.some((tpc) => /GROUP BY/.test(tpc)),
    `the renamed topic is still dealt under its published title (${seen.filter((x) => /GROUP|ПЕРЕ/.test(x)).join(', ') || 'none seen'})`);

  // --- the release cycle must CLOSE: republish, then start over -------------
  // (before the review this was a one-way valve: no republish action existed
  // and «start over» carried the old pin forward, so edits reached nobody)
  await page.goto(BASE + '#/course/sql-analyst', { waitUntil: 'networkidle0' });
  await sleep(800);
  check(await page.$('.republish') !== null, 'the author has a publish-update action');
  check(await page.$eval('.republish', (e) => !e.disabled), 'it is enabled once there are unreleased edits');
  check(/\d/.test(await page.$eval('.republish', (e) => e.textContent)), 'and it says how many');
  await page.click('.republish');
  await sleep(500);
  check(await page.$eval('.republish', (e) => e.disabled), 'after releasing there is nothing left to release');

  // start over: the NEW run must see the released rename
  await page.goto(BASE + '#/learn/sql-analyst', { waitUntil: 'networkidle0' });
  await sleep(700);
  await page.click('.learn-head .restart'); await page.waitForSelector('.restart-yes'); await page.click('.restart-yes');
  await sleep(900);
  const seen2 = [];
  for (let i = 0; i < 14; i++) {
    if (!(await page.$('.qcard:not(.done)'))) break;
    seen2.push(await page.$eval('.qcard:not(.done) .qtopic', (e) => e.textContent));
    if (await page.$('.qcard:not(.done) .opt')) {
      await liveEval(page, () => document.querySelector('.qcard:not(.done) .opt').click());
    } else {
      await page.type('.qcard:not(.done) input', 'x');
      await live(page, '.qcard:not(.done) button.primary');
    }
    await sleep(160);
  }
  check(seen2.some((tpc) => /ПЕРЕИМЕНОВАНО/.test(tpc)),
    `after republishing, a fresh run DOES see the change (${seen2.filter((x) => /GROUP|ПЕРЕ/.test(x)).join(', ') || 'none'})`);

  // a run whose graph/pin cannot be resolved must offer a way out
  await page.evaluate(() => localStorage.setItem('loretile-learn-sessions',
    '{:current {:id "old" :course "sql-analyst" :round 1 :stage :diagnostic :queue [] :answered [] :gaps [] :learn-at 0 :feed [] :at 1} :archived []}'));
  await page.goto(BASE + '#/learn/sql-analyst', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(900);
  const stranded = await page.$eval('.learn', (e) => e.innerText);
  check(!/не найдена/.test(stranded) || await page.$('.learn button.primary') !== null,
    'a run written by an older version is recoverable, not a dead end');


  // --- the app shell (2026-12-04) --------------------------------------------
  const bar = () => page.evaluate(() => ({
    title: (document.querySelector('.graph-name .graph-title') || {}).textContent,
    tag: (document.querySelector('.graph-name .kind-tag') || {}).textContent,
    tab: document.title,
  }));
  await G.openGraph(page, BASE, /SQL|аналитик/); await app.loaded(page);
  let b = await bar();
  check(b.title === 'SQL для аналитиков (2)' && b.tag === 'данные · Обучение · 2 курса', `the top bar names the open graph and its kind (${b.title} · ${b.tag})`);
  check(b.tab === 'SQL для аналитиков (2) — Loretile', `so does the tab (${b.tab})`);
  // the platform demo: data on an ontology the device never opened
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
  await page.evaluate(() => [...document.querySelectorAll('.graph-list .demo-row')].find((r) => /продакшен/.test(r.textContent)).click());
  await app.loaded(page); await sleep(1200);
  b = await bar();
  check(b.title === 'Платформа — продакшен' && b.tag === 'данные · Онтология платформы' && await page.$('.app.read-only') !== null, `the original, read-only; a data graph's tag names its ontology (${b.tag})`);
  // duplicated: a data graph keeps its model
  check(await G.makeCopy(page), 'duplicated');
  b = await bar();
  check(b.title === 'Платформа — продакшен (2)' && b.tag === 'данные · Онтология платформы', `the duplicate stays on the same model (${b.title} · ${b.tag})`);
  // the dropdown: the recent graphs, the latest first, and «All graphs…»
  await page.click('.graph-name'); await sleep(250);
  const menu = await page.$$eval('.graph-menu a', (as) => as.map((a) => a.textContent));
  check(/^Платформа — продакшен(?! \(2\))/.test(menu[0]) && /^SQL для аналитиков \(2\)/.test(menu[1]) && /Все графы/.test(menu[menu.length - 1]) && !menu.some((m) => /продакшен \(2\)/.test(m)),
    `the top bar lists the recent graphs, the latest first, and all graphs (${menu.join(' | ')})`);
  check(await page.$eval('.graph-menu .graph-menu-head', (e) => e.textContent).catch(() => '') === 'Недавние',
    'under «Недавние» — the graphs opened in this browser, not all of them');
  // Escape closes it, the focus back on its button; another address closes it too
  await page.keyboard.press('Escape'); await sleep(200);
  check(await page.$('.graph-menu') === null && await page.$('.menu-scrim') === null && await page.evaluate(() => document.activeElement.classList.contains('graph-name')),
    'Escape closes the graph menu, the focus back on its button');
  await page.click('.graph-name'); await sleep(250);
  await page.evaluate(() => { location.hash = '#/graphs'; }); await sleep(400);
  check(await page.$('.graph-menu') === null && await page.$('.graphs-page') !== null, 'and so does going to another page');
  for (const [open, what] of [['.graphs-page .new-graph', 'the new graph dialog'], ['.entity-row.on .duplicate-graph', 'the duplicate dialog']]) {
    await page.evaluate((o) => { const b = document.querySelector(o), d = b.closest('details'); if (d) d.open = true; b.focus(); }, open);
    await page.keyboard.press('Enter'); await page.waitForSelector('.modal input');
    const held = await G.dialogHolds(page, open);
    check(held === '', `${what}: modal, named, Tab stays in it, Escape closes it, the focus back on its button` + (held && ' — ' + held));
    // the row's «⋯» it was asked from is still open: Escape closes that too
    if (/duplicate/.test(open)) {
      await page.keyboard.press('Escape'); await sleep(200);
      check(await page.$('details.more-menu[open]') === null, 'the row\'s «⋯» closes on Escape');
    }
  }
  await page.click('.graph-name'); await sleep(250);
  await page.evaluate(() => [...document.querySelectorAll('.graph-menu .graph-pick')].find((a) => /SQL для аналитиков \(2\)/.test(a.textContent)).click());
  await app.loaded(page); await sleep(900);
  check((await bar()).title === 'SQL для аналитиков (2)' && await nodes() === demoNodes, 'picking one there opens it');
  await page.click('.graph-name'); await sleep(250);
  await page.evaluate(() => [...document.querySelectorAll('.graph-menu .graph-pick')].find((a) => /Платформа — продакшен \(2\)/.test(a.textContent)).click());
  await app.loaded(page); await sleep(1500);

  // a data graph shows no learner's chrome — but a course can be made on it (2026-12-05)
  check(await page.$('.hats') === null && await page.$('.tracker') === null, 'a data graph: no author/learner hats, no publish count');
  check(await page.$('.nav-layout') === null && await page.$('.nav-course') !== null, 'no prerequisite layout; the course door on the rail');
  check(await page.$eval('.rail .nav-add', (e) => e.getAttribute('aria-label')).catch(() => '') === 'Узел'
    && /узел/.test(await page.$eval('.rail .nav-search', (e) => e.getAttribute('aria-label')).catch(() => '')),
    'the rail speaks of nodes, to a screen reader too');
  check(await page.$$eval('.rail .rbtn', (bs) => bs.every((x) => x.getAttribute('aria-label'))), 'every rail button has an aria-label');
  await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(300);
  const pal = await page.evaluate(() => ({ ph: document.querySelector('.cmd-input').placeholder, rows: [...document.querySelectorAll('.cmd-list li')].map((l) => l.textContent) }));
  check(/узла/.test(pal.ph) && !pal.rows.some((r) => /Новая тема/.test(r)) && pal.rows.some((r) => /Новый курс/.test(r)) && pal.rows.some((r) => /Новый узел/.test(r)),
    `the palette: «Новый курс», a new node, a node placeholder (${pal.ph})`);
  await page.type('.cmd-input', 'оформления'); await sleep(250);
  check((await page.$$eval('.cmd-list li', (ls) => ls.map((l) => l.textContent))).some((r) => /Сервис/.test(r) && !/тема/.test(r)), 'a node found there says its type, not «topic»');
  await page.keyboard.press('Escape'); await sleep(200);
  await page.goto(BASE + '#/c/checkout-api', { waitUntil: 'networkidle0' }); await sleep(900);
  check(await page.$('.panel .split-open') === null && await page.$('.panel .deprecate') === null && !/Материал \(/.test(await page.$eval('.panel', (e) => e.textContent)),
    'its popup: no learning objects, no split, no deprecate');
  check(await page.$eval('.pt-close', (e) => e.tagName) === 'BUTTON', 'the popup closes with a button, like min and max');
  // a learning graph keeps them
  await page.click('.graph-name'); await sleep(250);
  await page.evaluate(() => [...document.querySelectorAll('.graph-menu .graph-pick')].find((a) => /SQL для аналитиков \(2\)/.test(a.textContent)).click());
  await app.loaded(page); await sleep(900);
  check(await page.$('.hats') !== null && await page.$('.nav-layout') !== null, 'a learning graph keeps its hats and the prerequisite layout');
  await page.goto(BASE + '#/c/group-by', { waitUntil: 'networkidle0' }); await sleep(900);
  check(await page.$('.panel .split-open') !== null && await page.$('.panel .deprecate') !== null, 'and its popup keeps split and deprecate');

  // ONE list: this device's graphs and the server's, the same row, a kind tag each
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(800);
  const listRow = (t) => page.evaluate((t) => {
    const r = [...document.querySelectorAll('.graph-list .entity-row')].find((e) => e.querySelector('.entity-title').textContent === t);
    return r && { server: r.classList.contains('server-row'), tag: r.querySelector('.kind-tag').textContent, meta: r.querySelector('.entity-meta').textContent,
                  acts: ['.open-graph', '.rename', '.archive', '.more-menu'].filter((s) => r.querySelector(s)).length,
                  hidden: !!r.querySelector('.more-menu .export-log') && !r.querySelector('.more-menu').open };
  }, t);
  // 7: its own declarations — what it includes from «Основа» (core/…) is not counted
  const model = await listRow('Онтология платформы');
  check(model && model.server && model.tag === 'онтология' && /узлов: 8/.test(model.meta) && /графов с ней/.test(model.meta),
    `a server graph never opened here is in the one list: its kind, its size, who uses it (${JSON.stringify(model)})`);
  const prod = await listRow('Платформа — продакшен (2)');
  check(prod && !prod.server && prod.tag === 'данные · Онтология платформы' && /узлов: 36/.test(prod.meta) && /изменён \d{4}-/.test(prod.meta),
    `a device graph (a demo's duplicate): its kind, size and last change (${JSON.stringify(prod)})`);
  check(model.acts === 2 && prod.acts === 4 && prod.hidden, 'a demo row opens and downloads only (it is everyone\'s); a graph of one\'s own has every action; the exports wait behind «⋯»');
  check(await page.$('.server-graphs') === null, 'no separate «На сервере» block');
  const downloads = await page.evaluate(() => {
    const r = [...document.querySelectorAll('.graph-list .entity-row')].find((e) => /продакшен/.test(e.querySelector('.entity-title').textContent));
    return ['.export-log', '.export-agent', '.export-ttl'].map((x) => r.querySelector(x).textContent).concat(document.querySelector('.import-graph').textContent);
  });
  check(downloads.join(' | ') === 'Скачать копию (можно загрузить обратно) | Скачать текстом (Markdown) | Для других программ (RDF/Turtle) | Загрузить из файла',
    `downloads and the upload in plain words (${downloads.join(' | ')})`);

  // rename in place (it was window.prompt): Enter keeps it, Escape leaves it
  const rowOf = (t) => `[...document.querySelectorAll('.graph-list .entity-row')].find((e) => (e.querySelector('.entity-title') || {}).textContent === '${t}')`;
  await page.evaluate((js) => eval(js).querySelector('.rename').click(), rowOf('Мой граф')); await sleep(200);
  check(await page.$eval('.graph-list .rename-input', (e) => e.value).catch(() => '') === 'Мой граф' && dialogs.length === 0,
    'the pencil turns the title into a field holding it — no browser prompt');
  await page.evaluate(() => { const i = document.querySelector('.graph-list .rename-input'); i.select(); });
  await page.keyboard.type('Карта команды'); await page.keyboard.press('Escape'); await sleep(200);
  check(!(await page.$('.graph-list .rename-input')) && await page.evaluate((js) => !!eval(js), rowOf('Мой граф')), 'Escape leaves the title as it was');
  await page.evaluate((js) => eval(js).querySelector('.rename').click(), rowOf('Мой граф')); await sleep(200);
  await page.evaluate(() => { const i = document.querySelector('.graph-list .rename-input'); i.select(); });
  await page.keyboard.type('Карта команды'); await page.keyboard.press('Enter'); await sleep(900);
  check(await page.evaluate((js) => !!eval(js), rowOf('Карта команды')) && !(await page.evaluate((js) => !!eval(js), rowOf('Мой граф'))),
    'Enter renames it');
  // delete is asked in the row: it says what happens, in words of people, not storage
  await page.evaluate((js) => eval(js).querySelector('.delete').click(), rowOf('Карта команды')); await sleep(200);
  const ask = await page.$eval('.graph-list .delete-confirm', (e) => e.textContent).catch(() => '');
  check(/Удалить «Карта команды» навсегда\? Он пропадёт у всех, кто с ним работает/.test(ask) && /скачать копию/.test(ask) && !/сервер|устройств/.test(ask) && dialogs.length === 0,
    `deleting asks in the row, in plain words (${ask.slice(0, 90)}…)`);
  await page.click('.graph-list .delete-no'); await sleep(200);
  check(!(await page.$('.graph-list .delete-confirm')) && await page.evaluate((js) => !!eval(js), rowOf('Карта команды')), 'Cancel keeps it');

  // the «new graph» form: the server's ontologies, a URN from the title, checked as typed
  await page.click('.graphs-page .new-graph'); await page.waitForSelector('.new-graph-form');
  const kindOpt = '.new-graph-form input.new-graph-kind[value="urn:loretile:demo:platform-model"]';
  for (let i = 0; i < 40 && !(await page.$(kindOpt)); i++) await sleep(150);
  check(await page.$(kindOpt) !== null && /По готовой онтологии: Онтология платформы/.test(await page.$eval('.new-graph-form', (e) => e.textContent)),
    'the form offers «По готовой онтологии» for an ontology graph the server holds and this browser never opened');
  await page.type('.new-graph-title', 'Карта сервисов'); await sleep(200);
  check(await page.$eval('.new-graph-id', (e) => e.value) === 'urn:test:karta-servisov' && await page.$('.new-graph-form .form-problem') === null,
    'the URN is offered from the title, under the org of the last URN typed (urn:test:<slug>)');
  const setUrn = async (v) => { await G.typeUrn(page, v); await sleep(150); };
  await setUrn('not a urn');
  check(/URN|urn/.test(await page.$eval('.new-graph-form .form-problem', (e) => e.textContent).catch(() => '')), 'a malformed URN is named at once, before Create');
  await setUrn('urn:loretile:demo:sql');
  check(await page.$('.new-graph-form .form-problem') !== null, 'and one already taken');
  await setUrn('urn:acme:services');
  check(await page.$('.new-graph-form .form-problem') === null, 'a good one clears it');
  await G.pickKind(page, 'urn:loretile:demo:platform-model');
  await page.click('.new-graph-create'); await sleep(2500); await app.loaded(page);
  b = await bar();
  check(b.title === 'Карта сервисов' && b.tag === 'данные · Онтология платформы', `the new graph opens on that ontology (${b.title} · ${b.tag})`);
  check(/:id "urn:acme:services"[^}]*:ontology "urn:loretile:demo:platform-model"|:ontology "urn:loretile:demo:platform-model"[^}]*:id "urn:acme:services"/.test(await page.evaluate(() => localStorage.getItem('loretile-graphs'))),
    'under the URN typed, bound to the server\'s ontology');
  await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
  await page.click('.graphs-page .new-graph'); await page.waitForSelector('.new-graph-form');
  await sleep(300); await page.type('.new-graph-title', 'Ещё'); await sleep(150);
  const again = await page.$eval('.new-graph-id', (e) => e.value);
  check(again === 'urn:acme:esche', `the org of the last URN typed is remembered (${again})`);
  await page.click('.new-graph-form .row button:not(.primary)'); await sleep(200);

  // --- a demo opens as its read-only ORIGINAL; to change it, DUPLICATE it (2026-12-09:
  // «A copy is just a fork, still public. Different id, different name, done»)
  {
    const openDemo = async () => {
      await G.openSql(page, BASE, { gid: V }); await sleep(300);
      return page.evaluate(() => cljs.core.deref(loretile.store.current));
    };
    const V = 'urn:loretile:demo:vineyard';
    const before = await held();
    check(await openDemo() === V && await page.$('.app.read-only') !== null && await held() === before,
      'the vineyard original (a fixture seeded read-only) opens as its original, read-only, and no graph is made');
    // a name of the person's own: the URN follows it
    await page.click('.original-note .duplicate-open'); await page.waitForSelector('.duplicate-form');
    await page.$eval('.duplicate-name', (e) => e.select()); await page.keyboard.press('Backspace');
    await page.type('.duplicate-name', 'Мой виноградник'); await sleep(250);
    check(/:moy-vinogradnik$/.test(await page.$eval('.duplicate-id', (e) => e.value)), 'the URN is offered from the name typed');
    await page.click('.duplicate-go'); await app.loaded(page); await sleep(800);
    const mine = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    check(/:moy-vinogradnik$/.test(mine) && (await bar()).title === 'Мой виноградник', `«Дублировать…» makes a graph of one's own, named so (${mine})`);
    const original = await app.events(V);
    check(await page.evaluate(() => window.loretileAppend('{:ev/type :change :ops [[:node-set "vine-mine" {:title "Моя тема" :kind :Concept}]]}')) === null, 'an edit in it is stored');
    check(/Моя тема/.test(await app.events(mine)), 'it lands in the new graph');
    check(await app.events(V) === original && !/Моя тема/.test(original), 'the original is unchanged on the server');
    await G.openGraph(page, BASE, /Мой учебник/); await app.loaded(page);
    check(await openDemo() === V, 'opening the demo again opens the original again');
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
    const tags = await page.evaluate(() => Object.fromEntries([...document.querySelectorAll('.graph-list .entity-row')]
      .map((r) => [r.querySelector('.entity-title').textContent, !!r.querySelector('.example-tag')])));
    check(tags['Мой виноградник'] === false && tags['Платформа — продакшен'] === true,
      'the list shows the duplicate as an ordinary graph, a demo still as «пример» ' + JSON.stringify(tags));
    // the original: an edit is refused, in words
    await openDemo();
    const refused = await page.evaluate(() => window.loretileAppend('{:ev/type :change :ops [[:node-set "vine-orig" {:title "В оригинал" :kind :Concept}]]}'));
    await sleep(300);
    check(/demo-read-only/.test(refused || '') && await app.events(V) === original, 'a change to the demo original is refused, nothing stored');
    check(/общий для всех/.test(await page.$eval('.error .error-text', (e) => e.textContent).catch(() => '')), 'and the banner says why, in words');
    // any graph duplicates from its row's «⋯» — an ontology's is «Скопировать…» (Fork, 2026-12-24): a model is just another model
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
    await page.evaluate(() => [...document.querySelectorAll('.graph-list .entity-row')]
      .find((r) => r.querySelector('.entity-title').textContent === 'Онтология платформы').querySelector('.more-menu .fork-graph-item').click());
    await page.waitForSelector('.duplicate-form');
    check(await page.$eval('.duplicate-name', (e) => e.value) === 'Онтология платформы (2)', 'an ontology row\'s «⋯» offers «Скопировать…» (Fork), the same form');
    await page.click('.duplicate-go'); await app.loaded(page); await sleep(1000);
    b = await bar();
    check(b.title === 'Онтология платформы (2)' && b.tag === 'онтология' && await page.$('.app.read-only') === null && await page.$('.rail .nav-add') !== null,
      `a model duplicated is a model of the person's own (${b.title} · ${b.tag})`);
    check(await page.$('.model-copy-note') === null, 'and nothing says it is a copy');
  }

  // --- the list's filter: chips with counts, a title search, the choice remembered (2026-12-09)
  {
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(700);
    const shown = () => page.$$eval('.graph-list .entity-row .entity-title', (ts) => ts.map((t) => t.textContent));
    const all = await shown();
    let cs = await chips();
    const n = (f) => (cs.find((c) => c[0] === f) || [])[1];
    check(n('all') === all.length && n('examples') === 5 && n('models') >= 3 && n('courses') >= 4 && n('data') >= 5 && n('copies') === undefined,
      `the chips count all, models, data, courses and examples — no «copies» (${JSON.stringify(cs)})`);
    await page.click('.filter-chip[data-filter="models"]'); await sleep(200);
    let rows = await shown();
    check(rows.length === n('models') && rows.includes('Онтология платформы (2)') && !rows.includes('Мой виноградник'), `«Онтологии» shows the models only (${rows.join(' | ')})`);
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
    cs = await chips();
    check(cs.some(([f, , on]) => f === 'models' && on) && (await shown()).length === n('models'), 'the choice is remembered in this browser');
    await page.click('.filter-chip[data-filter="all"]'); await sleep(200);
    await page.type('.graph-search', 'ВИНОград'); await sleep(200);
    rows = await shown();
    check(rows.length === 2 && rows.every((t) => /виноград/i.test(t)), `the search finds by title, any case (${rows.join(' | ')})`);
    // an example never opened here has no title of its own: found by the title its row shows
    await page.$eval('.graph-search', (e) => { e.select(); }); await page.type('.graph-search', 'бизн'); await sleep(200);
    rows = await shown();
    check(rows.length === 1 && rows[0] === 'Бизнес', `the search finds an example by the title its row shows (${rows.join(' | ')})`);
    check(lazyDerefs.length === 0, 'the filter chips render with no reactive deref in a lazy seq: ' + lazyDerefs.join(' | '));
    await page.$eval('.graph-search', (e) => { e.select(); });
    await page.type('.graph-search', 'zzz'); await sleep(200);
    check((await shown()).length === 0 && /ни один граф не подходит/.test(await page.$eval('.filter-none', (e) => e.textContent).catch(() => '')),
      'a choice that hides everything says so');
    await page.click('.filter-show-all'); await sleep(200);
    check((await shown()).length === all.length && await page.$eval('.graph-search', (e) => e.value) === '', '«Показать все» brings every graph back');
    await page.setViewport({ width: 380, height: 800 }); await sleep(300);
    check(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), 'at phone width the chips wrap: no sideways scroll');
    await page.setViewport({ width: 1280, height: 900 }); await sleep(200);
  }

  // «Дублировать…» open, the browser's Back: a dialog never follows to the page under it
  {
    await page.goto(BASE + '#/home', { waitUntil: 'networkidle0' }); await sleep(400);
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(400);
    await page.evaluate(() => { const d = [...document.querySelectorAll('.more-menu')].find((x) => x.querySelector('.duplicate-graph')); d.open = true; d.querySelector('.duplicate-graph').click(); });
    await page.waitForSelector('dialog .duplicate-form', { timeout: 5000 }).catch(() => {});
    const up = await page.$('dialog .duplicate-form') !== null;
    await page.goBack(); await sleep(500);
    check(up && /#\/home/.test(page.url()) && await page.$('dialog[open]') === null, 'Back closes «Дублировать…»: ' + page.url());
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(300);
  }

  // beside «Сделать свой граф…», quieter (#12): the «new graph» form on the example's ontology — an EMPTY graph on it
  {
    const PROD = 'urn:loretile:demo:platform', MODEL = 'urn:loretile:demo:platform-model';
    const ways = () => page.$$eval('.original-note button', (bs) => bs.map((b) => [b.textContent, b.classList.contains('primary')]));
    await G.openSql(page, BASE);
    const course = await ways();
    await G.openSql(page, BASE, { gid: MODEL });
    const onto = await ways();
    check(course.length === 1 && onto.length === 0, `a course keeps its one button, an ontology none (${JSON.stringify([course, onto])})`);
    await G.openSql(page, BASE, { gid: PROD });
    const two = await ways(), was = await held(), log = await app.events(PROD);
    check(JSON.stringify(two) === JSON.stringify([['Сделать свой граф…', true], ['Начать с пустого графа на этой онтологии…', false]]), `a data example offers both, the copy first (${JSON.stringify(two)})`);
    await page.setViewport({ width: 390, height: 844 }); await sleep(300);
    const boxes = await page.$$eval('.original-note button', (bs) => bs.map((b) => { const r = b.getBoundingClientRect(); return [r.left, r.right, r.top, r.bottom]; }));
    check(boxes.every((b) => b[0] >= 0 && b[1] <= 390) && boxes[1][2] >= boxes[0][3] + 4 && await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), `at 390 px one under the other, whole (${JSON.stringify(boxes)})`);
    await page.setViewport({ width: 1280, height: 900 }); await sleep(300);
    await page.click('.original-note .empty-open'); await page.waitForSelector(`dialog .new-graph-form input.new-graph-kind[value="${MODEL}"]:checked`, { timeout: 10000 });
    check(await page.evaluate(() => document.activeElement.matches('.new-graph-title') && document.activeElement.value === ''), 'the form asks for a name, the ontology chosen');
    await page.keyboard.type('Наша платформа'); await page.click('dialog .new-graph-create');
    await page.waitForFunction(() => cljs.core.deref(loretile.store.current).endsWith(':nasha-platforma') && !loretile.store.loading_QMARK_(), { timeout: 15000 }).catch(() => {}); await sleep(1000);
    const gid = await page.evaluate(() => cljs.core.deref(loretile.store.current)), mine = await app.events(gid);
    check(/:nasha-platforma$/.test(gid) && await nodes() === 0 && !/:node-set/.test(mine) && mine.includes(`:ontology "${MODEL}"`) && await page.$('.app.read-only') === null && await page.$('.rail .nav-add') !== null,
      `an ordinary data graph of one's own: empty, on that ontology, open to edits (${gid})`);
    check(await held() === was + 1 && await app.events(PROD) === log, 'one graph more, the example unchanged');
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(300);
  }

  // security review 2026-10-03: a log from another device is untrusted, so
  // import validates every event; this calls store internals, only on a dev build
  if (await page.evaluate(() => typeof loretile !== 'undefined' && loretile.store && loretile.store.import_file_BANG_)) {
  // import validates every event against the schema — a crafted file (the way
  // a hostile course's exercise code would arrive) is refused whole, not
  // partly written. Append a malformed event and a good one; neither lands.
  const before = await nodes();
  const err = await page.evaluate(() => {
    loretile.store.import_file_BANG_('evil.edn', '{:ev/type :concept-accepted :concept {:id "evil" :title 42}}\n{:ev/id "g" :ev/ns "x" :ev/actor "a" :ev/ts 0 :ev/type :concept-accepted :concept {:id "ok" :title "OK" :definition "d" :kind :definition}}');
    const e = cljs.core.deref(loretile.store.last_error);
    return e ? String(cljs.core.get(e, cljs.core.keyword('error'))) : 'none';
  });
  await sleep(200);
  check(/bad-import/.test(err), 'an import with a malformed event is refused (' + err + ')');
  check(await nodes() === before, 'and nothing from that file was written, not even its valid events');
  // the banner says it in words — which event, where, what — never the validator's EDN
  // (the raw text only under «Подробности»)
  const words = await page.$eval('.error .error-text', (e) => e.firstChild.textContent).catch(() => '');
  check(/Файл не импортирован/.test(words) && /неизвестный вид события/.test(words) && !/\{:/.test(words) && !/unknown event type/.test(words),
    'the refusal is in words, no EDN: ' + words);
  await page.evaluate(() => {
    loretile.store.import_file_BANG_('evil.edn', '{:ev/id "e-7" :ev/ns "x" :ev/actor "a" :ev/ts 0 :ev/type :change :ops [[:node-set "a" {:title "A"}] [:node-set "b" "oops"]]}');
  });
  await sleep(300);
  const op = await page.$eval('.error .error-text', (e) => e.firstChild.textContent).catch(() => '');
  check(/событие e-7/.test(op) && /ops › № 2/.test(op) && /не та форма/.test(op) && !/\{:|invalid tuple/.test(op),
    'a malformed operation is named by its event, its place and what is wrong: ' + op);
  const raw = await page.$eval('.error details.error-raw', (d) => [d.open, d.querySelector('pre').textContent]).catch(() => null);
  check(raw && !raw[0] && /invalid tuple size/.test(raw[1]), 'the validator\'s own text kept, folded under details: ' + JSON.stringify(raw));
  } else console.log('SKIP import validation: release build');

  await browser.close();
  await app.stop();
  console.log(failures ? 'GRAPHS CHECK FAILED' : 'GRAPHS CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
