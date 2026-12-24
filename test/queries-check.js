// Views as queries (wiki/Views.md § Queries, loretile.query + filters/query-panel):
// on a typed graph. The Views menu's «New view from a query…» opens the
// editor over the map; a query naming what the ontology lacks is coloured
// and underlined there, said why, with no «Show»; a fitting one → a draft view
// of exactly what it returns, the bar's words say «query: …»; Save keeps the
// view AS its query (one step) on the server; reopened after a reload it is
// replayed; the bar's «Query» opens the editor holding its text; the
// assistant writes one: a misfit comes back to the model with why, a fit is
// shown on the map.
// Usage: node test/queries-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;

const ONT = 'urn:test:q:services', DATA = 'urn:test:q:fleet';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', d: 'Дельта', g: 'База заказов', h: 'База писем' };

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { team: { value: 'text' } } } }, { id: 'Store', title: 'Store' }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }, { from: 'Service', relation: 'reads', to: 'Store', label: 'читает' }] })).stored,
  'a typed ontology: Service calls Service, Service reads Store');
  const svc = (id, team) => ({ id, type: 'Service', title: T[id], properties: { team } });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [svc('a', 'alpha'), svc('b', 'alpha'), svc('c', 'beta'), svc('d', 'beta'), { id: 'g', type: 'Store', title: T.g }, { id: 'h', type: 'Store', title: T.h }],
    edges: [{ from: 'a', relation: 'calls', to: 'c' }, { from: 'c', relation: 'calls', to: 'd' }, { from: 'b', relation: 'reads', to: 'g' }, { from: 'd', relation: 'reads', to: 'h' }] })).stored,
  'a data graph: a → c → d, b reads g, d reads h');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message, (e.stack || '').split('\n').slice(0, 6).join(' | ')));
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument(fakeModel);
    await page.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__calls = []; window.__script = [];
      window.fetch = (url, opts) => {
        if (String(url).endsWith('api/llm')) {
          window.__calls.push(opts.body);
          const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
          return window.__llm.respond(JSON.parse(opts.body), reply);
        }
        return orig(url, opts);
      };
    });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 6, { timeout: 30000 });
    const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });
    const titles = () => page.evaluate(() => [...document.querySelectorAll('svg.graph .node:not(.node-ghost)')].map((n) => n.querySelector(':scope > title').textContent).sort());
    const drawn = (n) => page.waitForFunction((n) => { const s = window.loretileScene(); const k = document.querySelectorAll('svg.graph .node:not(.node-ghost)').length;
      return s && s.ids && s.ids.length === k && k === n; }, { timeout: 15000 }, n).catch(() => {});
    const has = (sel) => page.evaluate((s) => !!document.querySelector(s), sel);
    const text = (sel) => page.evaluate((s) => (document.querySelector(s) || {}).textContent || '', sel);
    const retype = async (sel, value) => {
      await page.click(sel); await page.keyboard.down('Control'); await page.keyboard.press('KeyA'); await page.keyboard.up('Control');
      await page.keyboard.press('Backspace'); if (value) await page.type(sel, value); await sleep(200);
    };

    // (1) the Views menu opens the editor
    await page.click('.views-dd summary.views-btn');
    await page.waitForSelector('.view-new-query');
    await page.click('.view-new-query');
    await page.waitForSelector('.query-panel .fx-input');
    check(true, 'the Views menu offers «New view from a query…»: the editor over the map');

    // (2) a misfit: coloured, underlined, said why, nothing to show
    await page.type('.query-panel .fx-input', 'MATCH (s:Servise)-[:calls]->(t) WHERE s.tean = "alpha" RETURN s, t');
    await sleep(300);
    const kinds = await page.evaluate(() => [...document.querySelectorAll('.query-panel .fx-shadow span')].map((s) => s.className.replace('fx-', '')).filter((c) => c !== 'space'));
    check(kinds[0] === 'kw' && kinds.includes('unknown') && kinds.includes('rel') && kinds.includes('var'), `coloured by kind as typed (${kinds.slice(0, 14).join()})`);
    const probs = await text('.query-panel .fx-problems');
    check(/нет типа «Servise»/.test(probs) && /нет поля «tean»/.test(probs), 'every problem said: ' + probs.slice(0, 120));
    check(!(await has('.query-run')), 'a query the ontology does not answer: no «Show»');
    await shot('query-error');

    // (3) fixed: shown as a draft view of exactly what it returns
    const Q = 'MATCH (s:Service)-[:calls*1..2]->(t) WHERE s.team = "alpha" RETURN s, t';
    await retype('.query-panel .fx-input', Q);
    check(/Подходит к онтологии/.test(await text('.query-panel .fx-ok')), 'a fitting query: «fits the ontology»');
    await page.click('.query-run');
    await drawn(3);
    check((await titles()).join() === [T.a, T.c, T.d].sort().join(), `«Show» → the nodes it returns (${await titles()})`);
    check(/запрос: MATCH/.test(await text('.vb-words')), 'the bar says «query: …»: ' + await text('.vb-words'));
    await shot('query-view');

    // (4) saved AS its query; reopened after a reload, replayed
    await page.click('.vb-save');
    await page.waitForSelector('form.view-save input[name=title]');
    await retype('form.view-save input[name=title]', 'Альфа и вызовы');
    await page.keyboard.press('Enter');
    await sleep(800);
    const vs = JSON.parse(await (await app.op('views', { graph: DATA, owner: 'Вера' })).text());
    const v = vs.find((x) => x.title === 'Альфа и вызовы');
    check(v && v.recipe.length === 1 && v.recipe[0].step === 'query' && v.recipe[0].text === Q, 'saved on the server as ONE step: the query, as written');
    await page.goto(app.base + '#/v/' + (v && v.id), { waitUntil: 'networkidle0' });
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await drawn(3);
    check((await titles()).join() === [T.a, T.c, T.d].sort().join(), 'its address after a reload: replayed, the same nodes');

    // (5) the bar's «Query» holds its text
    await page.waitForSelector('.vb-query');
    await page.click('.vb-query');
    await page.waitForSelector('.query-panel .fx-input');
    check((await page.evaluate(() => document.querySelector('.query-panel .fx-input').value)) === Q, 'the bar\'s «Query» opens the editor holding the view\'s text');
    await retype('.query-panel .fx-input', 'MATCH (s:Service)-[:reads]->(st:Store) RETURN DISTINCT st');
    await page.click('.query-run');
    await drawn(2);
    check((await titles()).join() === [T.g, T.h].sort().join(), `edited and shown again: the stores read (${await titles()})`);
    // equal results drawn equal: a scene of results has no centre made a star (#20)
    await sleep(500);
    const radii = await page.evaluate(() => [...document.querySelectorAll('svg.graph .node:not(.node-ghost):not(.selected)')]
      .map((g) => +((g.querySelector('circle.node-body') || g.querySelector('circle:not(.halo)')).getAttribute('r') || 0)));
    check(radii.length === 2 && radii[0] > 0 && Math.abs(radii[0] - radii[1]) < 0.5, `two equal results, one size (${radii})`);

    // (5b) a view of several parts — what «add neighbours» or «hide» make — reads and shows
    // (the exploratory test 2026-12-20: the editor checked ONE query and refused UNION / EXCEPT)
    await page.click('.query-close');
    await page.waitForFunction(() => !document.querySelector('.query-panel'));
    await page.click('.vb-query');
    await page.waitForSelector('.query-panel .fx-input');
    await retype('.query-panel .fx-input', 'MATCH (s:Service)-[:reads]->(st:Store) RETURN DISTINCT st\nUNION MATCH (s:Service) WHERE s.team = "alpha" RETURN s\nEXCEPT MATCH (n) WHERE n.id IN [\'h\'] RETURN n');
    check(/Подходит к онтологии/.test(await text('.query-panel .fx-ok')) && await has('.query-run'), 'a view of three parts fits and can be shown: ' + await text('.query-panel .fx-problems'));
    await page.click('.query-run');
    await drawn(3);
    check((await titles()).join() === [T.a, T.b, T.g].sort().join(), `UNION adds, EXCEPT takes away (${await titles()})`);
    await page.waitForFunction(() => !document.querySelector('.query-panel')).catch(() => {});
    await page.click('.vb-query');
    await page.waitForSelector('.query-panel .fx-input');
    check(/UNION/.test(await page.evaluate(() => document.querySelector('.query-panel .fx-input').value)) && await has('.query-run'),
      'the bar\'s «Query» on a view of several parts: its text, and it can be shown again');
    await page.evaluate(() => document.querySelector('.query-close').click());   // the panel redraws as it settles: no element handle

    // (6) the assistant writes one: a misfit goes back with why, a fit is shown
    await page.evaluate((s) => { window.__script = s; window.__calls = []; }, [
      { tools: [{ name: 'view-query', args: { query: 'MATCH (s:Service)-[:call]->(t) RETURN t' } }] },
      { tools: [{ name: 'view-query', args: { query: 'MATCH (s:Service {team: "beta"})-[:calls]->(t) RETURN s, t' } }] },
      { concepts: [], note: 'Показала сервисы beta и что они вызывают.' }]);
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.waitForSelector('.composer textarea');
    await page.type('.composer textarea', 'покажи сервисы beta и что они вызывают');
    await page.click('.composer button.primary');
    await page.waitForFunction(() => window.__calls.length >= 3, { timeout: 15000 }).catch(() => {});
    await drawn(2);
    const calls = await page.evaluate(() => window.__calls);
    check(/view-query/.test(calls[0]) && /ВИД ЗАПРОСОМ/.test(calls[0]), 'the prompt teaches the query language and offers view-query');
    check(/does not fit[\s\S]*no relation «call»/.test(calls[1] || ''), 'a misfit goes back to the model with why');
    check((await titles()).join() === [T.c, T.d].sort().join() && /the map now shows 2 nodes/.test(calls[2] || ''), `a fit is shown on the map (${await titles()})`);

    // (7) a TABLE: counts grouped by a field, under the view bar; its nodes on the map
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' });
    await page.waitForSelector('.views-dd summary.views-btn');
    if (!(await page.$eval('details.views-dd', (d) => d.open))) await page.click('.views-dd summary.views-btn');
    await page.waitForSelector('.view-new-query', { visible: true });
    await page.click('.view-new-query');
    await page.waitForSelector('.query-panel .fx-input');
    await retype('.query-panel .fx-input', 'MATCH (s:Service) RETURN s.team AS team, count(*) AS services ORDER BY services DESC, team');
    await page.click('.query-run');
    await page.waitForSelector('.query-table', { timeout: 15000 }).catch(() => {});
    const table = await page.evaluate(() => [...document.querySelectorAll('.query-table tr')].map((tr) => [...tr.children].map((c) => c.textContent)));
    check(JSON.stringify(table) === JSON.stringify([['team', 'services'], ['alpha', '2'], ['beta', '2']]), 'a table under the view bar: ' + JSON.stringify(table));
    await retype('.query-panel .fx-input', 'MATCH (s:Service) WHERE NOT EXISTS { (s)-[:reads]->(:Store) } RETURN s, count(*) AS n');
    await page.click('.query-run');
    // the table before had two rows too: wait for THIS one's node links
    await page.waitForFunction(() => document.querySelectorAll('.query-table tbody tr td:first-child a').length === 2, { timeout: 15000 }).catch(() => {});
    await drawn(2);
    const t2 = await page.evaluate(() => [...document.querySelectorAll('.query-table tbody tr td:first-child a')].map((a) => a.textContent).sort());
    check(t2.join() === [T.a, T.c].sort().join(), 'NOT EXISTS: the services that read no store, each a link: ' + t2);
    check((await titles()).join() === [T.a, T.c].sort().join(), `the table's nodes on the map (${await titles()})`);
    await shot('query-table');
    await page.click('.query-close');

    // (8) a competency question asked as a query: its gaps counted by the server
    await page.goto(app.base + '#/ontology', { waitUntil: 'networkidle0' });
    await page.waitForSelector('.cq-form .cq-q');
    await page.type('.cq-form .cq-q', 'Какое хранилище читает каждый сервис?');
    await page.click('.cq-as-query input');
    await page.waitForSelector('.cq-form .fx-input');
    await page.type('.cq-form .fx-input', 'MATCH (s:Service) WHERE NOT EXISTS { (s)-[:reads]->() } RETURN s');
    await sleep(300);
    await page.click('.cq-add');
    await page.waitForFunction(() => /без ответа: 2/.test((document.querySelector('.cqs') || {}).textContent || ''), { timeout: 15000 }).catch(() => {});
    const cq = await page.evaluate(() => (document.querySelector('.cqs .cq-row') || {}).textContent || '');
    check(/без ответа: 2/.test(cq) && cq.includes(T.a) && cq.includes(T.c) && /NOT EXISTS/.test(cq), 'the question, its query and its 2 gaps by name: ' + cq.slice(0, 160));
    await shot('cq-query');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `QUERIES CHECK FAILED (${failures})` : 'QUERIES CHECK PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
