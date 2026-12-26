// A view's results (wiki/Views.md § Watches · § Compare · § Acting on
// results), on a typed graph:
//  ACT — «Change N…» on a query view: a field set on every node, asked with
//  its count, written as ONE change (on the server), Undo takes it back whole;
//  each linked to a node found by search; a misfit (a relation the ontology
//  does not allow there) is judged before it is asked: every node that would not
//  fit listed with why, no question, nothing written. «Change N» pressed twice
//  on a phone asks, and writes nothing (loretile.final).
//  COMPARE — «Compare» on a view of one query: since a week ago every node
//  came in, each a link.
//  WATCH — a saved view watched from the Views menu's «⋯»; a node that comes
//  in later is reported by the server in a conversation on the view, the
//  watcher mentioned: on the person's page, in their words, the node a link.
// Usage: node test/results-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> also saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp, pressAt, live } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;

const ONT = 'urn:test:res:services', DATA = 'urn:test:res:fleet';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма', g: 'База заказов', h: 'База писем', n: 'Новый' };

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { team: { value: 'text' } } } }, { id: 'Store', title: 'Store', properties: { fields: { engine: { value: 'text', required: true } } } }],
    edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }, { from: 'Service', relation: 'reads', to: 'Store', label: 'читает' }] })).stored,
  'a typed ontology: Service calls Service, Service reads Store');
  const svc = (id, team) => ({ id, type: 'Service', title: T[id], properties: { team } });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [svc('a', 'alpha'), svc('b', 'alpha'), svc('c', 'beta'), { id: 'g', type: 'Store', title: T.g, properties: { engine: 'pg' } }, { id: 'h', type: 'Store', title: T.h, properties: { engine: 'pg' } }],
    edges: [{ from: 'a', relation: 'calls', to: 'c' }] })).stored, 'a data graph of three services and two stores');
  const rows = async () => JSON.parse(await (await app.op('rows', { graph: DATA })).text());
  const nodeOf = async (id) => { const r = await rows(); const n = (r.nodes || []).find((x) => x[0] === id); return n && n[2]; };
  const edgesOf = async (type) => (await rows()).edges.map((e) => e[1]).filter((d) => d.type === ':' + type || d.type === type);

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message, (e.stack || '').split('\n').slice(0, 4).join(' | ')));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 5, { timeout: 30000 });
    const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });
    const text = (sel) => page.evaluate((s) => (document.querySelector(s) || {}).textContent || '', sel);
    const drawn = (n) => page.waitForFunction((n) => { const s = window.loretileScene(); const k = document.querySelectorAll('svg.graph .node:not(.node-ghost)').length;
      return s && s.ids && s.ids.length === k && k === n; }, { timeout: 15000 }, n).catch(() => {});
    const select = (sel, v) => page.select(sel, v);

    // a view of the services, as a query
    await page.evaluate(() => window.loretileSceneStep('{:step "query" :text "MATCH (s:Service) RETURN s"}'));
    await drawn(3);

    // ONE panel at a time: the query editor open, «Change…» takes its place
    await page.waitForSelector('.vb-query');
    await page.click('.vb-query');
    await page.waitForSelector('.query-panel');
    await page.click('.vb-act');
    await page.waitForSelector('.act-panel');
    check(!(await page.$('.query-panel')), 'opening «Change…» closes the query editor: one panel at a time');
    await page.click('.act-panel .act-close');
    await page.waitForFunction(() => !document.querySelector('.act-panel'));

    // ACT (1): a field on every node, asked with its count, one change, undone whole
    await page.waitForSelector('.vb-act');
    check(/Изменить 3/.test(await text('.vb-act')), 'the bar offers «Change 3…»: ' + await text('.vb-act'));
    await page.click('.vb-act');
    await page.waitForSelector('.act-panel .act-field');
    await select('.act-panel .act-field', 'team');
    await page.waitForSelector('.act-panel .act-value');
    await page.type('.act-panel .act-value', 'omega');
    await page.waitForSelector('.act-panel .act-apply');
    await page.click('.act-panel .act-apply');
    await page.waitForSelector('.act-panel .act-do');
    check(/Изменить 3 узла одним действием/.test(await text('.act-panel')), 'asked with its count first: ' + (await text('.act-panel')).slice(0, 120));
    await shot('act-confirm');
    await live(page, '.act-panel .act-do');
    await page.waitForFunction(() => !document.querySelector('.act-panel'), { timeout: 15000 }).catch(() => {});
    const teams = await Promise.all(['a', 'b', 'c'].map(async (id) => ((await nodeOf(id)) || {}).properties));
    check(teams.every((p) => p && p["'team"] === 'omega'), 'written on the server, on every node: ' + JSON.stringify(teams));
    await page.keyboard.down('Control'); await page.keyboard.press('KeyZ'); await page.keyboard.up('Control');
    await sleep(1500);
    const back = await Promise.all(['a', 'b', 'c'].map(async (id) => ((await nodeOf(id)) || {}).properties["'team"]));
    check(back.join() === 'alpha,alpha,beta', 'Undo takes it back whole: ' + back.join());

    // pressed twice on a phone: the question comes under the finger, and the second press does not answer it
    {
      const phone = await browser.newPage();
      await phone.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true });
      await phone.goto(app.base, { waitUntil: 'networkidle0' }); await app.loaded(phone);
      await phone.evaluate(() => window.loretileSceneStep('{:step "query" :text "MATCH (s:Service) RETURN s"}'));
      const spot = (sel) => phone.$eval(sel, (e) => { const r = e.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; });
      await phone.waitForFunction(() => /3/.test((document.querySelector('.vb-act') || {}).textContent || ''), { timeout: 15000 });
      await phone.evaluate(() => document.querySelector('.vb-act').click());
      await phone.waitForSelector('.act-panel .act-field'); await phone.select('.act-panel .act-field', 'team');
      await phone.waitForSelector('.act-panel .act-value'); await phone.type('.act-panel .act-value', 'twice');
      await phone.waitForSelector('.act-panel .act-apply'); await sleep(500);
      const at = await pressAt(phone, await spot('.act-panel .act-apply'));
      await phone.waitForSelector('.act-panel .act-do', { timeout: 15000 }); await sleep(30);
      await pressAt(phone, await spot('.act-panel .act-do'), { at: at + 220 }); await sleep(1500);
      const now = await Promise.all(['a', 'b', 'c'].map(async (id) => ((await nodeOf(id)) || {}).properties["'team"]));
      check(now.join() === 'alpha,alpha,beta' && await phone.$('.act-panel .act-do') !== null, 'on a phone «Change 3» pressed twice asks, and writes nothing: ' + now.join());
      await phone.close();
    }

    // ACT (2): each linked to a node found by search; a misfit refused whole
    await page.click('.vb-act');
    await page.waitForSelector('.act-panel .act-kind');
    await select('.act-panel .act-kind', 'link');
    await page.waitForSelector('.act-panel .act-relation');
    await select('.act-panel .act-relation', 'calls');
    await page.type('.act-panel .act-search', 'База заказов');
    await page.waitForSelector('.act-panel .act-hit', { timeout: 10000 });
    await page.click('.act-panel .act-hit');
    await page.waitForSelector('.act-panel .act-picked');
    await page.waitForSelector('.act-panel .act-apply');
    await page.click('.act-panel .act-apply');
    // judged BEFORE it is asked: what would not fit is listed, no question, nothing written
    await page.waitForSelector('.act-panel .act-problems', { timeout: 15000 }).catch(() => {});
    check(/Не подошло бы — ничего не записано \(3\)/.test(await text('.act-panel .act-problems')) && !(await page.$('.act-panel .act-do')),
      'a Service «calls» a Store: judged first — all 3 would not fit, said why, no question: ' + (await text('.act-panel .act-problems')).slice(0, 140));
    check((await edgesOf('calls')).length === 1, 'nothing written');
    await select('.act-panel .act-relation', 'reads');
    await page.waitForSelector('.act-panel .act-apply');
    await page.click('.act-panel .act-apply');
    await page.waitForSelector('.act-panel .act-do');
    await live(page, '.act-panel .act-do');
    await page.waitForFunction(() => !document.querySelector('.act-panel'), { timeout: 15000 }).catch(() => {});
    const reads = (await edgesOf('reads')).map((d) => d.from + '→' + d.to).sort();
    check(reads.join() === 'a→g,b→g,c→g', 'each linked by «reads» to the store found: ' + reads.join());

    // ACT (3): a type that would not fit — counted by NODES, each field said why
    // (the exploratory test 2026-12-20: «(1)» for 16 nodes, bare field names)
    await page.click('.vb-act');
    await page.waitForSelector('.act-panel .act-kind');
    await select('.act-panel .act-kind', 'type');
    await page.waitForSelector('.act-panel .act-type');
    await select('.act-panel .act-type', 'Store');
    await page.waitForSelector('.act-panel .act-apply');
    await page.click('.act-panel .act-apply');
    await page.waitForSelector('.act-panel .act-problems', { timeout: 15000 }).catch(() => {});
    const misfit = await text('.act-panel .act-problems');
    check(/ничего не записано \(3\)/.test(misfit) && /engine — обязательное/.test(misfit) && /team — /.test(misfit) && !(await page.$('.act-panel .act-do')),
      'a Service made a Store: all 3 counted, each field with why: ' + misfit.slice(0, 200));
    await page.click('.act-panel .act-close');
    await page.waitForFunction(() => !document.querySelector('.act-panel'));

    // COMPARE: a week ago there was nothing — every node came in
    await page.waitForSelector('.vb-compare');
    await page.click('.vb-compare');
    await page.waitForSelector('.compare-panel .cmp-lists', { timeout: 15000 }).catch(() => {});
    check(/Было 0, стало 3: добавились 3, ушли 0/.test(await text('.compare-panel')), 'compared with a week ago: ' + (await text('.compare-panel')).slice(0, 120));
    check((await page.$$('.compare-panel .cmp-added a')).length === 3, 'each that came in, a link');
    await shot('compare');
    await page.click('.compare-panel .cmp-close');

    // WATCH: a saved view watched; a node that comes in is reported in a conversation
    await page.click('.vb-save');
    await page.waitForSelector('form.view-save input[name=title]');
    await page.evaluate(() => { document.querySelector('form.view-save input[name=title]').value = ''; });
    await page.type('form.view-save input[name=title]', 'Сервисы');
    await page.keyboard.press('Enter');
    await sleep(800);
    if (!(await page.$eval('details.views-dd', (d) => d.open))) await page.click('.views-btn');
    await page.waitForSelector('.views-menu .view-more', { visible: true });
    await page.click('.views-menu .view-more');
    await page.waitForSelector('.views-menu .view-watch');
    await page.click('.views-menu .view-watch');
    // what to report: nodes come and go (by default), they change too, or their number crosses a line
    await page.waitForSelector('.views-menu .watch-form', { timeout: 5000 }).catch(() => {});
    check((await page.$$('.views-menu .watch-form input[type=radio]')).length === 3, 'Watch asks what to report: three choices');
    await page.click('.views-menu .watch-report-count');
    await page.waitForSelector('.views-menu .watch-form .watch-n', { timeout: 3000 }).catch(() => {});
    check(!!(await page.$('.views-menu .watch-form .watch-n')), 'a count asks for its line');
    await page.click('.views-menu .watch-report-changes');
    await page.click('.views-menu .watch-start');
    await page.waitForFunction(() => /Не следить/.test((document.querySelector('.views-menu .view-watch') || {}).textContent || ''), { timeout: 10000 }).catch(() => {});
    check(/Не следить/.test(await text('.views-menu .view-watch')) && /и когда узел меняется/.test(await text('.views-menu .watch-what')),
      'watched for changes: the menu says so and offers to stop — ' + await text('.views-menu .watch-what'));
    check((await patch({ graph: DATA, id: 'd2', nodes: [svc('n', 'gamma')] })).stored, 'a new Service written by another system');
    // the server's loop looks every 5 s
    let reported = null;
    for (let i = 0; i < 20 && !reported; i++) {
      await sleep(1000);
      const cs = JSON.parse(await (await fetch(app.base + 'api/conversations', { method: 'POST', headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ mentioned: 'a-test' }) })).text());
      reported = (cs.conversations || []).find((c) => c.messages.some((m) => m.author === 'watch'));
    }
    check(reported && reported.target.kind === 'view' && reported.messages.at(-1).watch.added.join() === 'n', 'the server reported it in a conversation on the view, the watcher mentioned');
    await page.goto(app.base + '#/conversations', { waitUntil: 'networkidle0' });
    await page.waitForSelector('.conv-card-open', { timeout: 15000 });
    await page.click('.conv-card-open');
    await page.waitForSelector('.conv-thread', { timeout: 10000 }).catch(() => {});
    const said = await text('.conv-thread');
    check(/Наблюдение/.test(said) && /В виде «Сервисы» изменились узлы/.test(said) && /Добавились \(1\):/.test(said) && said.includes(T.n),
      'on the person\'s page, in their words, the node named: ' + said.slice(0, 160));
    check(await page.$('.conv-thread .watch-added a'), 'the node that came in is a link');
    check(await page.$('.conv-thread a.watch-view[href^="#/v/"]'), 'the report links back to the view');
    await shot('watch-report');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `RESULTS CHECK FAILED (${failures})` : 'RESULTS CHECK PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
