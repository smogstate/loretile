// A card made against an older graph (2026-12-24, ops/based → fold/stale-problems):
// an assistant's edit card records the event count the graph's rows stood at
// when it was proposed (:ev/base). Accepted after someone else changed the node,
// the server refuses it (:stale-base) — the card stays where it is and says
// «This changed since it was proposed — review again», the node's values NOW
// beside the proposal, «Apply anyway to the current version» (made again on the
// current base) and «Discard»; applied anyway, the other edit's fields stay and
// the refused try wrote nothing. A conversation's card on a changed node gives
// its claim back (nobody decided it), then applies anyway.
// Usage: node test/stale-card-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp, FIRST, live, liveEval } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ev = (id, ops) => `{:ev/id "${id}" :ev/ns "${FIRST}" :ev/actor "a-boris" :ev/ts 1756808000000 :ev/type :change :ops ${ops}}`;
const SEED = '[' + ev('s1', '[[:node-set "refund-window" {:title "Окно возврата" :definition "Возврат возможен в течение 14 дней."}]'
  + ' [:node-set "manual-approval" {:title "Ручное одобрение" :definition "Каждый возврат одобряет менеджер."}]'
  + ' [:node-set "auto-refund" {:title "Автовозврат" :definition "Возврат до 1000 рублей проходит сам."}]]') + ']';
const BORIS = { id: 'a-boris', name: 'Борис' };

(async () => {
  const app = await startApp();
  await app.seed('demo', SEED);
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const open = async () => {
      const p = await browser.newPage();
      p.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      p.on('dialog', (d) => d.accept());
      await p.setViewport({ width: 1280, height: 900 });
      await p.evaluateOnNewDocument(fakeModel);
      await p.evaluateOnNewDocument(() => {
        const orig = window.fetch.bind(window);
        window.__script = [{ note: '…' }];
        window.fetch = (u, o) => {
          if (String(u).endsWith('api/llm')) {
            const body = JSON.parse(o.body);
            const reply = /Для КАЖДОЙ пары/.test(window.__llm.system(body)) ? { edges: [] } : (window.__script.length > 1 ? window.__script.shift() : window.__script[0]);
            return window.__llm.respond(body, reply);
          }
          return orig(u, o);
        };
      });
      await p.goto(app.base, { waitUntil: 'networkidle0' });
      return p;
    };
    const page = await open();
    await page.evaluate((g) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Возвраты" :server? true}]`);
      localStorage.setItem('loretile-graph', JSON.stringify(g));
      localStorage.setItem('loretile-author', '{:id "a-vera" :name "Вера"}');
    }, FIRST);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 3, { timeout: 30000 });
    // the other tab: the same browser, the same graph (a new tab starts on the last one opened)
    const tab2 = await open(); await app.loaded(tab2);
    await page.bringToFront();
    const append = (p, edn) => p.evaluate(async (s) => { const r = await loretile.store.append_BANG_(cljs.reader.read_string(s)); return r ? cljs.core.pr_str(r) : null; }, edn);
    const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
    const until = (f, ms = 10000, ...args) => page.waitForFunction(f, { timeout: ms }, ...args).then(() => true).catch(() => false);
    // the node as the server holds it ({node: [class, data-json]}), its data as text
    const node = (id) => app.op('node', { graph: FIRST, id }).then((r) => r.json()).then((x) => JSON.stringify(JSON.parse(x.node[1])));
    // a click in one go: the popup may remount between finding a button and pressing it
    const press = (sel) => page.waitForSelector(sel, { timeout: 10000 }).then(() => liveEval(page, (s) => document.querySelector(s).click(), sel));

    // (1) a reading proposes an edit: a changeset read against the graph
    const story = `---\ngraph: ${FIRST}\nid: STORY-1\ntitle: Возвраты за 30 дней\n---\n# Возвраты за 30 дней\n\nОкно возврата теперь 30 дней. Ручное одобрение больше не нужно.\n`;
    const posted = await fetch(app.base + 'api/changesets', { method: 'POST', body: story, headers: { 'content-type': 'text/markdown' } });
    check(posted.status === 201, 'a changeset is posted for the graph');
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(800);
    await page.evaluate(() => { window.__script = [{ concepts: [],
      changes: [{ id: 'refund-window', definition: 'Возврат возможен в течение 30 дней.', why: 'Окно возврата теперь 30 дней.' }],
      removals: [{ id: 'manual-approval', why: 'Ручное одобрение больше не нужно' }], note: 'Окно длиннее.' }]; });
    await page.click('.burger'); await sleep(300);
    await page.evaluate(() => [...document.querySelectorAll('.changeset-row')].find((r) => /Возвраты за 30 дней/.test(r.textContent)).click());
    const cardSel = (concept) => `.cards .card-change[data-concept="${concept}"]`;
    check(await until((s) => document.querySelector(s), 20000, cardSel('refund-window')) && !!(await page.$(cardSel('manual-approval'))),
      'an edit card and a removal card arrive');
    const base = await page.evaluate(() => loretile.store.seed_head(loretile.store.current.state));

    // (2) another tab changes the node meanwhile: its title and its definition
    check(await append(tab2, '{:ev/type :change :ops [[:node-set "refund-window" {:title "Окно возврата (новое)" :definition "Возврат возможен в течение 21 дня."}]]}') === null,
      'the other tab edits «Окно возврата»: a new title, a new definition');
    check(await append(tab2, '{:ev/type :change :ops [[:node-set "manual-approval" {:definition "Возврат одобряет менеджер смены."}]]}') === null,
      'and «Ручное одобрение»');

    // (3) accepting the card: refused on the server, the card asks for a second look
    await live(page, cardSel('refund-window') + ' button.primary');
    check(await until((s) => /Это изменилось с тех пор, как было предложено/.test((document.querySelector(s + ' .card-stale') || {}).textContent || ''), 10000, cardSel('refund-window')),
      `the card: «Это изменилось с тех пор, как было предложено, — посмотрите ещё раз» (${await text(cardSel('refund-window'))})`);
    check(await until((s) => { const l = document.querySelector(s + ' .chg-line'); return l && /21 дня/.test((l.querySelector('s') || {}).textContent || '') && /30 дней/.test((l.querySelector('ins') || {}).textContent || ''); }, 15000, cardSel('refund-window')),
      `the node's value NOW beside the proposal: 21 дня → 30 дней (${await text(cardSel('refund-window') + ' .chg-line')})`);
    check(/Всё равно применить к текущей версии/.test(await text(cardSel('refund-window') + ' .stale-apply')) && /Отклонить/.test(await text(cardSel('refund-window') + ' .stale-discard')),
      'it offers «Всё равно применить к текущей версии» and «Отклонить»');
    check(!(await page.evaluate(() => loretile.store.last_error.state)), 'no banner: the card says it on itself');
    let log = await app.events(FIRST);
    check(!/Возврат возможен в течение 30 дней/.test(log), 'the refused accept wrote nothing');

    // (4) «Apply anyway»: made again on the current base, written; the other tab's title stays
    await live(page, cardSel('refund-window') + ' .stale-apply');
    check(await until((s) => !document.querySelector(s), 10000, cardSel('refund-window')), 'applied anyway: the card goes');
    // the server's events whose ops say `words`: the base each was made against
    const basesOf = (words) => page.evaluate(async (w) => {
      const k = cljs.core.keyword;
      return cljs.core.clj__GT_js(cljs.core.mapv((e) => cljs.core.get(e, k('ev', 'base')),
        cljs.core.filter((e) => cljs.core.pr_str(cljs.core.get(e, k('ops'))).includes(w), cljs.reader.read_string(await loretileLog()))));
    }, words);
    const bases = await basesOf('течение 30 дней');
    check(bases.length === 1 && bases[0] > base, `written once, made against the current version (base ${bases} > ${base})`);
    const now = await node('refund-window');
    check(/Окно возврата \(новое\)/.test(now) && /30 дней/.test(now), 'nothing lost: the other tab\'s title stays, the card\'s definition is in');

    // (5) the removal card on a changed node: refused too, then discarded — nothing written
    await live(page, cardSel('manual-approval') + ' button.primary');
    check(await until((s) => document.querySelector(s + ' .card-stale'), 10000, cardSel('manual-approval')), 'the removal of a node changed since: a second look too');
    await live(page, cardSel('manual-approval') + ' .stale-discard');
    check(await until((s) => !document.querySelector(s), 10000, cardSel('manual-approval')), '«Отклонить»: the card goes');
    log = await app.events(FIRST);
    check(!/:node-set "manual-approval" \{:status :deprecated\}/.test(log), 'and the node is not deprecated');

    // (6) a conversation's card: the assistant proposes an edit, the node changes, the accept
    // gives its claim back (nobody decided it) and the card asks for a second look
    const conv = (body) => app.op('conversations', { graph: FIRST, ...body }).then((r) => r.json());
    const c = await conv({ op: 'start', target: { kind: 'node', id: 'auto-refund' }, text: 'Порог автовозврата вырос?', author: BORIS });
    await page.evaluate(() => { location.hash = '#/c/auto-refund'; });
    await page.waitForSelector(`.gpopup .conv[data-id="${c.id}"]`, { timeout: 10000 });
    const inConv = `.gpopup .conv.expanded[data-id="${c.id}"]`;
    if (!(await page.$(inConv))) await page.click(`.gpopup .conv[data-id="${c.id}"] .conv-head`);
    await page.waitForSelector(inConv + ' .conv-ask', { timeout: 10000 });
    await page.evaluate(() => { window.__script = [{ note: 'Да, порог теперь 5000.', changes: [{ id: 'auto-refund', definition: 'Возврат до 5000 рублей проходит сам.', why: 'порог вырос' }] }]; });
    await press(inConv + ' .conv-ask');
    const k1 = `${inConv} .conv-chg[data-card="k1"]`;
    check(await until((s) => document.querySelector(s + ' .conv-chg-accept'), 15000, k1), 'the assistant answers with an edit card');
    const card = () => conv({ op: 'get', id: c.id }).then((x) => x.messages.flatMap((m) => m.cards || []).find((y) => y.id === 'k1'));
    check(Number.isInteger((await card()).base), `the card is stored with its base (${(await card()).base})`);
    check(await append(tab2, '{:ev/type :change :ops [[:node-set "auto-refund" {:definition "Возврат до 2000 рублей проходит сам."}]]}') === null,
      'the other tab changes «Автовозврат» meanwhile');
    await press(k1 + ' .conv-chg-accept');
    check(await until((s) => document.querySelector(s + ' .conv-stale'), 10000, k1), `refused: the card asks for a second look (${await text(k1)})`);
    await sleep(500);
    const released = await card();
    check(!released.status && !released.by, 'its claim is given back: nobody decided it on the server');
    check(!/5000 рублей/.test(await app.events(FIRST)), 'nothing written');
    check(await until((s) => /2000/.test((document.querySelector(s + ' .chg-line s') || {}).textContent || ''), 15000, k1),
      `the node's value now beside the proposal (${await text(k1 + ' .chg-line')})`);
    await press(k1 + ' .conv-stale-apply');
    check(await until((s) => /Принял\(а\): Вера/.test((document.querySelector(s) || {}).textContent || ''), 10000, k1), '«Всё равно применить»: accepted by Вера');
    check(/5000 рублей/.test(await node('auto-refund')) && (await card()).status === 'accepted', 'the node takes the card\'s value; the card is accepted on the server');

    // (7) a refused card (a loop) in the middle of the pile: its reason once, in names, in
    // its place, with no Accept that could only be refused again — back once it can work
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(500);
    const deck = (es) => page.evaluate((edn) => {
      const read = cljs.reader.read_string, put = cljs.core.reset_BANG_;
      put(loretile.chat.graph, cljs.core.deref(loretile.store.current)); put(loretile.chat.cards, read(edn));
    }, '[' + es.map(([a, b]) => `{:card :edge :no-proposal true :data {:id "${a}-${b}" :from "${a}" :to "${b}" :type "requires" :why "текст так говорит"}}`).join(' ') + ']');
    await deck([['refund-window', 'manual-approval'], ['manual-approval', 'refund-window'], ['auto-refund', 'refund-window']]);
    const cardsNow = () => page.$$eval('.cards .card-slot', (cs) => cs.map((c) => ({ b: (c.querySelector('b') || {}).textContent, why: (c.querySelector('.card-refused') || {}).textContent || '',
      accept: !!c.querySelector('button.primary') })));
    await until(() => document.querySelectorAll('.cards .card-slot').length === 3);
    await live(page, '.cards .card-slot:nth-of-type(1) button.primary').catch(() => {});
    const accept = (n) => liveEval(page, (n) => { const c = document.querySelectorAll('.cards .card-slot')[n]; const b = c && c.querySelector('button.primary'); if (b) b.click(); }, n);
    if ((await cardsNow()).length === 3) await accept(0);
    await until(() => document.querySelectorAll('.cards .card-slot').length === 2);
    await accept(0);
    await until(() => document.querySelector('.cards .card-refused'));
    let cs = await cardsNow();
    check(cs.length === 2 && cs[0].why && !cs[1].why && /Автовозврат/.test(cs[1].b), 'a refused card stays in its place, before the one after it: ' + JSON.stringify(cs));
    check(/«Ручное одобрение» —.+→ «Окно возврата/.test(cs[0].why) && !/manual-approval|refund-window/.test(cs[0].why), 'it says why in names, not in ids: ' + cs[0].why);
    check(await page.$('div.error') === null && !(await page.evaluate(() => loretile.store.last_error.state)), 'and nobody else says it: no banner');
    check(!cs[0].accept && cs[1].accept, 'it has no Accept: the loop would be refused again');
    check(await append(tab2, '{:ev/type :change :ops [[:edge-remove "refund-window" :requires "manual-approval"]]}') === null, 'the other tab removes the link that closed the loop');
    check(await until(() => { const c = document.querySelector('.cards .card-slot'); return c && c.querySelector('button.primary'); }, 20000), 'accepting can work now: Accept is back');
    await accept(0);
    check(await until(() => document.querySelectorAll('.cards .card-slot').length === 1), 'and it goes in');

    // (8) a pile of a graph this browser never listed: named by the title the server has, not its address
    await app.seed('other', '[{:ev/id "o1" :ev/ns "urn:loretile:graph:other" :ev/actor "a-boris" :ev/ts 1756808000000 :ev/type :change :ops [[:graph-set {:title "Поставки"}] [:node-set "x" {:title "Икс"}]]}]');
    await page.evaluate(async () => { await loretile.sync.refresh_list_BANG_(); cljs.core.reset_BANG_(loretile.chat.graph, 'urn:loretile:graph:other'); });
    await until(() => document.querySelector('.card-foreign'));
    check(/«Поставки»/.test(await text('.card-foreign')) && !/urn:/.test(await text('.card-foreign')), 'a pile of another graph names it by its title: ' + await text('.card-foreign'));
  } catch (e) {
    console.log('CHECK CRASHED', e.stack); failures++;
  } finally {
    await browser.close(); await app.stop();
  }
  console.log(failures ? `STALE CARD CHECK FAILED: ${failures}` : 'STALE CARD CHECK OK');
  process.exit(failures ? 1 : 0);
})();
