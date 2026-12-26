// Per-graph roles (wiki/Sign-In.md § 4, slice 3): signed in, the maker of a
// graph owns it; an owner shares it by the op POST /api/graph/grant; a viewer
// gets the read-only mode and no Delete; a person with no role gets 404 and
// does not see the graph in their list. New graphs are private here
// ([:auth :new-graph-access] :none) so «no role» is someone's.
// Usage: node test/roles-check.js (it starts the server: test/lib/app.js)
const crypto = require('crypto');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
// the person's id, as main/person makes it from LORETILE_USER
const idOf = (login) => 'u-' + crypto.createHash('sha256').update(login).digest('hex').slice(0, 16);

(async () => {
  const app = await startApp({ demos: true, config: ':auth {:trust-headers true :new-graph-access :none}' });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const as = async (login) => {
    const ctx = await browser.createBrowserContext();
    const pg = await ctx.newPage();
    pg.on('pageerror', (e) => console.log('PAGE ERROR', login, e.message));
    await pg.setViewport({ width: 1280, height: 900 });
    await pg.setExtraHTTPHeaders({ LORETILE_USER: login });
    await pg.goto(BASE, { waitUntil: 'networkidle0' });
    await pg.evaluate(() => {
      localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    return pg;
  };
  const post = (pg, op, body) => pg.evaluate(async (op, body) => {
    const r = await fetch('api/graph/' + op, { method: 'POST', headers: { 'Content-Type': 'application/edn' }, body });
    return [r.status, await r.text()];
  }, op, body);
  const listed = (pg) => pg.evaluate(async () => (await (await fetch('api/graphs')).text()));
  const row = (pg, title) => pg.evaluate((title) => {
    const li = [...document.querySelectorAll('.graphs-page li.entity-row')].find((e) => e.textContent.includes(title));
    return li ? { delete: !!li.querySelector('button.delete'), rename: !!li.querySelector('button.rename') } : null;
  }, title);
  try {
    // the owner: a demo duplicated is theirs
    const owner = await as('owner@acme.com');
    check(await G.openSql(owner, BASE), 'the owner opens a demo (everyone reads it)');
    check(await G.makeCopy(owner, 'Роли копия'), 'and duplicates it');
    const gid = await owner.evaluate(() => cljs.core.deref(loretile.store.current));
    await owner.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(800);
    const role = await owner.evaluate((gid) => String(cljs.core.get(cljs.core.deref(loretile.store.roles), gid)), gid);
    check(role === ':owner', `the server lists the copy as theirs: ${role} (${gid})`);
    const mine = await row(owner, 'Роли копия');
    check(mine && mine.delete && mine.rename, `an owner: Delete and rename offered (${JSON.stringify(mine)})`);

    // a person with no role: the graph does not exist for them
    const stranger = await as('stranger@acme.com');
    check((await post(stranger, 'rows', `{:graph "${gid}"}`))[0] === 404, 'no role: 404, as for a graph that never existed');
    check(!(await listed(stranger)).includes(gid), '… and it is absent from their list');
    check((await post(stranger, 'rows', '{:graph "urn:loretile:demo:sql"}'))[0] === 200, 'the demos stay readable to all');

    // the owner shares it by the op: a viewer
    const vid = idOf('viewer@acme.com');
    const [gs, gt] = await post(owner, 'grant', `{:graph "${gid}" :principal "${vid}" :role "viewer"}`);
    check(gs === 200 && gt.includes(vid), `the owner grants viewer (${gs})`);
    const [as2, at] = await post(owner, 'access', `{:graph "${gid}"}`);
    check(as2 === 200 && /:role :owner/.test(at) && /:role :viewer/.test(at), 'access lists owner and viewer');
    check((await post(stranger, 'grant', `{:graph "${gid}" :principal "${idOf('stranger@acme.com')}" :role "owner"}`))[0] === 404,
      'no one grants themself a role on a graph they cannot see');
    check((await post(owner, 'grant', `{:graph "${gid}" :principal "${idOf('owner@acme.com')}" :role nil}`))[0] === 400,
      'the last owner cannot go');

    // the viewer: read-only, no Delete, writes refused
    const viewer = await as('viewer@acme.com');
    await viewer.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(800);
    const theirs = await row(viewer, 'Роли копия');
    check(theirs && !theirs.delete && !theirs.rename, `a viewer: the row listed, no Delete, no rename (${JSON.stringify(theirs)})`);
    await viewer.goto(BASE + '#/g/' + encodeURIComponent(gid), { waitUntil: 'networkidle0' }); await sleep(1500);
    check(await viewer.$('.app.read-only') !== null && await viewer.$('.rail .nav-add') === null,
      'a viewer: the graph opens read-only, no add');
    const ev = `[{:ev/id "viewer-1" :ev/ns "${gid}" :ev/actor "${vid}" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "v" {:title "От зрителя" :kind :Concept}]]}]`;
    check((await post(viewer, 'append', `{:graph "${gid}" :events ${ev}}`))[0] === 403, 'their edit is refused (403)');
    check((await post(viewer, 'delete', `{:graph "${gid}"}`))[0] === 403, 'and their delete (403)');

    // a saved filter is there for its author and for who may open its graph: its author changes it, the others only apply it
    const saved = await post(owner, 'filter-save', `{:graph "${gid}" :filter {:title "Мой фильтр" :text "type = Concept"}}`);
    check(saved[0] === 200, `the owner saves a filter (${saved.join(' ').slice(0, 120)})`);
    const acts = async (pg) => {
      await pg.goto(BASE + '#/g/' + encodeURIComponent(gid), { waitUntil: 'networkidle0' }); await sleep(800);
      await pg.click('.nav-filter'); await pg.waitForSelector('.fx-item', { timeout: 10000 }).catch(() => {});
      return pg.evaluate(() => { const li = [...document.querySelectorAll('.fx-item')].find((e) => e.textContent.includes('Мой фильтр'));
        return li ? { apply: !!li.querySelector('.fx-pick'), edit: !!li.querySelector('.fx-edit'), delete: !!li.querySelector('.fx-delete') } : null; });
    };
    const its = await acts(owner), seen = await acts(viewer);
    check(its && its.apply && its.edit && its.delete, `its author: apply, edit, delete (${JSON.stringify(its)})`);
    check(seen && seen.apply && !seen.edit && !seen.delete, `anyone else who may open the graph: applied, no edit or delete offered (${JSON.stringify(seen)})`);

    // an ontology of one's own and a data graph on it, made at once: a graph names only an ontology its
    // writer may view, so the data graph is sent once the server holds the ontology (held back here)
    await owner.setRequestInterception(true);
    const slow = (r) => (/graph\/append$/.test(r.url()) && (r.postData() || '').includes('Онтология парка') ? setTimeout(() => r.continue(), 1500) : r.continue());
    owner.on('request', slow);
    const onto = await owner.evaluate(() => loretile.store.create_model_and_data_BANG_('Парк', 'Онтология парка', 'urn:test:roles:fleet'));
    let fleet = '';
    for (let i = 0; i < 40 && !fleet; i++) { await sleep(250); fleet = ((await listed(owner)).match(/\{[^{}]*"urn:test:roles:fleet"[^{}]*\}/) || [''])[0]; }
    await sleep(500);
    owner.off('request', slow); await owner.setRequestInterception(false);
    check(onto && fleet.includes(`:ontology "${onto}"`), `the data graph is on its ontology (${fleet.slice(0, 200)})`);
    check(await owner.evaluate(() => cljs.core.deref(loretile.store.last_error)) === null, '… and nothing was refused');

    // a role on a data graph is none on its ontology (loretile.server.access): the page reads from the copy the
    // graph carries, the ontology named, never by its address; no button or link to what they may not open
    const type = `[{:ev/id "truck-1" :ev/ns "${onto}" :ev/actor "${idOf('owner@acme.com')}" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "Truck" {:title "Машина" :status :accepted}] [:node-set "Owned" {:title "Чей-то" :kind :interface :status :accepted}] [:edge-set "Truck" :implements "Owned" {:status :accepted}]]}]`;
    const [ts, tt] = await post(owner, 'append', `{:graph "${onto}" :events ${type}}`);
    check(ts === 200 && (await post(owner, 'grant', `{:graph "urn:test:roles:fleet" :principal "${vid}" :role "viewer"}`))[0] === 200, `the ontology gets a type, the data graph a viewer (${ts} ${ts === 200 ? '' : tt.slice(0, 200)})`);
    const ontoPage = async (pg) => {
      await pg.goto(BASE + '#/g/urn%3Atest%3Aroles%3Afleet', { waitUntil: 'networkidle0' }); await sleep(1000);
      await pg.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' });
      await pg.waitForFunction(() => /Чей-то/.test(document.body.innerText), { timeout: 15000 }).catch(() => {});
      return pg.evaluate((o) => ({ title: (document.querySelector('.bound-title') || {}).textContent, tag: (document.querySelector('.graph-name .kind-tag') || {}).textContent,
        types: /Машина/.test(document.body.innerText), open: !!document.querySelector('.open-model'), links: document.querySelectorAll(`a[href*="${encodeURIComponent(o)}"]`).length }), onto);
    };
    const ow = await ontoPage(owner), vw = await ontoPage(viewer);
    check(ow.open && ow.links > 0 && /Онтология парка/.test(ow.title), `the owner: the ontology's page has the button and the links to it (${JSON.stringify(ow)})`);
    check(vw.types && !vw.open && vw.links === 0 && /Онтология парка/.test(vw.title) && /Онтология парка/.test(vw.tag), `who has no role on the ontology: its types and its name, no way in offered (${JSON.stringify(vw)})`);
    check((await post(viewer, 'rows', `{:graph "${onto}"}`))[0] === 404, '… and the server answers 404 for it');

    // under an entry's fields, what its TYPE says of itself (#25): read out of the ontology by who may open it, copied nowhere
    {
      const F = 'urn:test:roles:fleet', P = 'urn:test:roles:pinned', me = idOf('owner@acme.com');
      let n = 0;
      const write = async (g, ops) => { const [s, x] = await post(owner, 'append', `{:graph "${g}" :events [{:ev/id "tp-${++n}" :ev/ns "${g}" :ev/actor "${me}" :ev/ts ${Date.now()} :ev/type :change :ops [${ops}]}]}`); if (s !== 200) console.log(s, x.slice(0, 300)); return s === 200; };
      const says = (dep) => write(onto, `[:node-set "Truck" {:properties {"Чей парк" "${dep}"}}]`);
      const settled = async () => { await post(owner, 'synced', `{:graph "${F}"}`); await owner.evaluate(() => window.dispatchEvent(new Event('focus'))); await sleep(1000); };
      const at = (g, id) => BASE + '#/g/' + encodeURIComponent(g) + '/c/' + id;
      const shown = (pg) => pg.evaluate(() => { const s = document.querySelector('.type-props'), a = s && s.querySelector('a');
        return { popup: !!document.querySelector('.panel .node-props'), text: s && [...s.querySelectorAll('h3, p, dt, dd')].map((e) => e.textContent), href: a && a.getAttribute('href') }; });
      const entry = async (pg, g, id) => { await pg.goto(at(g, id), { waitUntil: 'networkidle0' }); await pg.waitForSelector('.panel .node-props', { timeout: 15000 }).catch(() => {}); await sleep(700); return shown(pg); };
      const asks = { owner: 0, viewer: 0 }, hear = (who) => (r) => { if (/graph\/node$/.test(r.url())) asks[who]++; };
      const oh = hear('owner'), vh = hear('viewer'); owner.on('request', oh); viewer.on('request', vh);

      check(await write(onto, '[:node-set "Truck" {:properties {"Чей парк" "ZQX один" "На линии" true "copy" false "fields" {"vin" {"value" "text"}} "Карта" {"a" "ZQX карта"} "Пусто" ""}}]')
        && await write(F, '[:node-set "t1" {:title "Первая" :kind :Truck :status :accepted}] [:node-set "t2" {:title "Вторая" :kind :Truck :status :accepted}]'), 'the type gets properties of its own, the data graph two entries');
      await owner.reload({ waitUntil: 'networkidle0' }); await settled();
      const one = await entry(owner, F, 't1');
      check(JSON.stringify(one.text) === JSON.stringify(['Свойства типа «Машина»', 'Одни и те же у всех узлов этого типа. Изменить в онтологии', 'На линии', 'да', 'Чей парк', 'ZQX один']),
        `an entry says what its type says of itself, no declaration and nothing that is no plain value (${JSON.stringify(one)})`);
      const before = asks.owner, t0 = Date.now(), next = [];
      for (const id of ['t2', 't1', 't2', 't1', 't2']) next.push(JSON.stringify((await entry(owner, F, id)).text));
      // an ontology with a problem gives no new copy: what it says now is asked for again, once in ten seconds
      const most = 2 + Math.floor((Date.now() - t0) / 10000);
      check(before === 1 && asks.owner <= most && next.every((x) => x === JSON.stringify(one.text)), `the next entries of the type: the same, asked again at most every 10 s (${asks.owner} of at most ${most})`);
      await says('ZQX два'); await settled();
      const now = await entry(owner, F, 't1');
      check(now.text && now.text.includes('ZQX два') && !now.text.includes('ZQX один'), `changed in the ontology: seen as an entry opens (${JSON.stringify(now.text)}, ${asks.owner} asks)`);
      await owner.click('.type-props a');
      check(await owner.waitForFunction((o) => cljs.core.deref(loretile.store.current) === o && /Машина/.test((document.querySelector('.panel-head h2') || {}).textContent), { timeout: 15000 }, onto).then(() => true, () => false),
        'its link opens the type in the ontology');

      // a graph PINNED to a published version: the properties are today's, not that version's
      const [ps] = await post(owner, 'publish', `{:graph "${onto}" :version "1.0.0"}`), [cs, ct] = await post(owner, 'create-pinned', `{:graph "${P}" :ontology "${onto}:1.0.0" :title "Закреплённый"}`);
      check(ps === 200 && cs === 200 && await write(P, '[:node-set "p1" {:title "Старая" :kind :Truck :status :accepted}]') && await says('ZQX три'), `a pinned graph, the ontology changed after it (${ps} ${cs} ${cs === 200 ? '' : ct.slice(0, 200)})`);
      const pinned = await entry(owner, P, 'p1');
      check(pinned.text && pinned.text.includes('ZQX три'), `… shows today's (${JSON.stringify(pinned.text)})`);

      // a slow answer: the entry is there without it, and nothing moves under the pointer
      await owner.goto('about:blank');
      await owner.setRequestInterception(true);
      const late = (r) => (/graph\/node$/.test(r.url()) ? setTimeout(() => r.continue(), 2500) : r.continue());
      owner.on('request', late);
      await owner.goto(at(F, 't1'), { waitUntil: 'domcontentloaded' }); await owner.waitForSelector('.panel .node-look', { timeout: 15000 });
      const look = await (await owner.$('.panel .node-look')).boundingBox(), first = await shown(owner);
      await owner.mouse.move(look.x + 20, look.y + 8); await sleep(4000);
      const held = await shown(owner), still = await (await owner.$('.panel .node-look')).boundingBox();
      await owner.mouse.move(200, 500); await sleep(400);
      const come = await shown(owner);
      owner.off('request', late); await owner.setRequestInterception(false);
      check(first.popup && !first.text && !held.text && still.y === look.y && come.text && come.text.includes('ZQX три'), `a slow answer: the entry opens at once, the section waits for the pointer to leave (${JSON.stringify([first, held, still.y - look.y, come.text])})`);

      // a role on the data graph alone: no section, no question asked, no word of it in anything they are given
      const none = await entry(viewer, F, 't1'), asked = asks.viewer;
      const given = (await Promise.all(['window', 'rows', 'events', 'structure', 'node'].map((op) => post(viewer, op, `{:graph "${F}" :id "t1"}`)))).map((r) => r.join(' ')).join('\n');
      const page = await viewer.evaluate(() => document.documentElement.innerHTML + JSON.stringify({ ...localStorage }));
      check(none.popup && !none.text && asked === 0 && !/ZQX/.test(page), `who has no role on the ontology: the entry, no section, nothing asked (${JSON.stringify(none)}, ${asked})`);
      check(/t1/.test(given) && !/ZQX/.test(given) && (await post(viewer, 'node', `{:graph "${onto}" :id "Truck"}`))[0] === 404, '… not a word of it in the data graph, and the ontology\'s node is a 404');
      check(!/ZQX/.test(await owner.evaluate(() => JSON.stringify({ ...localStorage }))), 'nor kept on the device of who may read it');
      owner.off('request', oh); viewer.off('request', vh);
    }
    await viewer.goto(BASE + '#/g/' + encodeURIComponent(onto), { waitUntil: 'networkidle0' }); await sleep(1200);
    check(/нет, или у вас нет к нему доступа|or you have no access to it/.test(await viewer.evaluate(() => document.body.innerText)), 'a link somebody sent says so: not here, or no access');
    // who had OPENED the ontology and loses the role on it (2026-12-26): the copy could not be forgotten — the
    // data graph here names it —, so a red «These graphs use it» came with every list, and it opened as an empty graph
    const fleetLink = BASE + '#/g/urn%3Atest%3Aroles%3Afleet', ontoLink = BASE + '#/g/' + encodeURIComponent(onto);
    const give = async (role) => (await post(owner, 'grant', `{:graph "${onto}" :principal "${vid}" :role ${role ? `"${role}"` : 'nil'}}`))[0] === 200;
    const openIt = async (role) => {
      const given = await give(role);
      await viewer.goto(fleetLink, { waitUntil: 'networkidle0' }); await sleep(800);
      await viewer.goto(ontoLink, { waitUntil: 'networkidle0' });
      return given && viewer.waitForFunction((o) => cljs.core.deref(loretile.store.current) === o && cljs.core.count(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts'))) === 2, { timeout: 15000 }, onto).then(() => true, () => false);
    };
    const stands = () => viewer.evaluate((o) => ({ banner: [...document.querySelectorAll('.error')].map((e) => e.textContent).join(' | '), hash: location.hash, open: cljs.core.deref(loretile.store.current) === o,
      here: cljs.core.clj__GT_js(cljs.core.deref(loretile.store.graphs)).some((g) => g.id === o), listed: [...document.querySelectorAll('.graphs-page li.entity-row .entity-title')].some((e) => /Онтология парка/.test(e.textContent)),
      add: !!document.querySelector('.rail .nav-add') }), onto);
    check(await openIt('viewer'), 'given a role on the ontology, the viewer opens it');
    await viewer.goto(fleetLink, { waitUntil: 'networkidle0' }); await sleep(800);
    check(await give(null), 'and loses it');
    await viewer.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await viewer.reload({ waitUntil: 'networkidle0' }); await sleep(1500);
    let st = await stands();
    check(!st.banner && !st.here && !st.listed, `the page loaded again: no banner, the ontology gone from the device and the list (${JSON.stringify(st)})`);
    const after = await ontoPage(viewer);
    check(after.types && !after.open && after.links === 0, `… and no way to it offered (${JSON.stringify(after)})`);
    // the same with the ontology the OPEN graph
    check(await openIt('viewer') && await give(null), 'opened again, and the role taken back while it is the open graph');
    await viewer.goto('about:blank'); await viewer.goto(BASE, { waitUntil: 'networkidle0' }); await sleep(1500);
    st = await stands();
    check(!st.banner && !st.here && !st.open, `the page loaded again: no banner, another graph open or none (${JSON.stringify(st)})`);
    // the same in the tab that stays open on its page
    check(await openIt('viewer'), 'opened once more');
    await viewer.evaluate(() => { location.hash = '#/ontology'; }); await sleep(800);
    check(await give(null), 'the role taken back under the open tab');
    let words = '';
    for (let i = 0; i < 80 && !words; i++) { await sleep(250); words = await viewer.evaluate(() => (document.body.innerText.match(/Графа «Онтология парка» нет, или у вас нет к нему доступа[^\n]*/) || [''])[0]); }
    st = await stands();
    check(words && !st.banner && !st.here && !st.open && st.hash === '#/graphs', `the tab leaves it, saying so, no red banner (${words}, ${JSON.stringify(st)})`);
    // what they typed into it and could not be stored is named, not dropped without a word
    check(await openIt('editor'), 'an editor of it now');
    await viewer.evaluate(() => { window.__g = window.fetch; window.fetch = (u, o) => (String(u).includes('graph/append') ? Promise.reject(new TypeError('offline')) : window.__g(u, o)); });
    await viewer.evaluate(() => { loretileAppend('{:ev/type :change :ops [[:node-set "Truck" {:properties {"memo" "Грузовик"}}]]}'); }); await sleep(1500);
    check(/Грузовик/.test(await viewer.evaluate(() => localStorage.getItem('loretile-unsaved') || '')), 'an edit held: no connection');
    await give(null);
    await viewer.goto('about:blank'); await viewer.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(1500);
    st = await stands();
    check(!st.here && /Не сохранено из введённого вами: memo: Грузовик/.test(st.banner), `gone with an edit held: what was typed is said (${JSON.stringify(st)})`);

    // what was lost stays said until the person closes it
    const closeIt = async () => { const x = await viewer.$('.losses button[aria-label="Закрыть"]'); if (x) await x.click(); await sleep(200); };
    await closeIt();
    check(await openIt('editor') && await give(null), 'an editor of it again, the role taken back while they write');
    await viewer.evaluate(() => { loretileAppend('{:ev/type :change :ops [[:node-set "Truck" {:title "Тягач"}]]}'); }); await sleep(2500);
    st = await stands();
    check(!st.here && !st.open && /Не сохранено из введённого вами: Название: Тягач/.test(st.banner), `the edit on its way is refused: named in the one banner (${JSON.stringify(st)})`);

    // an editor made a viewer with an edit typed and not sent, and one more sent after it: the server refuses, it is no
    // lost connection; the popup shows the graph's own value, what was typed apart, not saved — to copy or to give up
    await closeIt();
    check(await openIt('editor'), 'an editor of it once more');
    await viewer.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(onto) + '/c/Truck'); await sleep(800);
    const memo = (v) => viewer.evaluate((v) => loretileAppend(`{:ev/type :change :ops [[:node-set "Truck" {:properties {"memo" "${v}"}}]]}`), v);
    check(!(await memo('свой')), 'the graph holds a value of its own');
    check(await give('viewer'), 'made a viewer meanwhile');
    const refused = await memo('Введённое'); await sleep(1500);
    const popup = () => viewer.evaluate(() => { const vis = (q) => [...document.querySelectorAll(q)].filter((e) => e.offsetParent).map((e) => e.textContent);
      return { banner: [...document.querySelectorAll('.error')].map((e) => e.textContent).join(' | '), readOnly: !!document.querySelector('.app.read-only'),
        shown: vis('.node-props .record-props dd'), held: vis('.held-apart .held-value'), buttons: vis('.held-apart button') }; });
    let pp = await popup();
    check(/role-viewer/.test(refused || '') && pp.readOnly && /Граф «Онтология парка» вам теперь можно только читать/.test(pp.banner) && !/Нет связи/.test(pp.banner),
      `refused, said in plain words, no «Нет связи» (${refused}, ${pp.banner})`);
    check(pp.shown.includes('свой') && !pp.shown.includes('Введённое') && pp.held.join() === 'Введённое' && pp.buttons.join() === 'Скопировать,Не сохранять',
      `the graph's own value shown, the typed one apart, not saved: ${JSON.stringify(pp)}`);
    await viewer.reload({ waitUntil: 'networkidle0' }); await sleep(1500);
    check((await popup()).held.join() === 'Введённое', 'after a reload too');
    if (pp.buttons.length) await viewer.click('.held-apart .unsaved-discard'); await sleep(300);
    pp = await popup();
    check(pp.shown.includes('свой') && !pp.held.length && !/Введённое/.test(await viewer.evaluate(() => localStorage.getItem('loretile-unsaved') || '')), `given up: off the popup and the device (${JSON.stringify(pp)})`);
    // the words of an edit no field holds are in the banner
    await viewer.evaluate(() => loretileAppend('{:ev/type :change :ops [[:node-set "Truck" {:title "Фургон"}]]}')); await sleep(1000);
    check(/Не сохранено из введённого вами: Название: Фургон/.test((await popup()).banner), `an edit no field holds: its words are in the banner (${(await popup()).banner})`);

    // made a viewer with a form half typed, nothing sent: the form closes, its words are said
    await closeIt();
    check(await openIt('editor'), 'an editor, a form open');
    await viewer.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(500);
    await viewer.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(onto) + '/c/Truck'); await sleep(800);
    await viewer.click('.pt-edit'); await viewer.waitForSelector('.form.edit textarea'); await viewer.type('.form.edit textarea', 'Недописанное');
    await give('viewer'); await viewer.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(800);
    const half = await viewer.evaluate(() => ({ form: !!(document.querySelector('.form.edit textarea') || {}).offsetParent, banner: [...document.querySelectorAll('.error')].map((e) => e.textContent).join(' | ') }));
    check(!half.form && /теперь можно только читать.*Недописанное/.test(half.banner), `made a viewer while a form is half typed: its words are said (${JSON.stringify(half)})`);

    // the LIST lowers the role, nothing sent since: the edits held are said, of the open graph and of another, once;
    // the role back: only what is still not saved is said, and saved it is not
    await closeIt();
    const fl = 'urn:test:roles:fleet', giveBoth = async (role) => (await give(role)) && (await post(owner, 'grant', `{:graph "${fl}" :principal "${vid}" :role "${role}"}`))[0] === 200;
    const list = async () => { await viewer.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(600); };
    const hold = (v) => viewer.evaluate(async (v) => { const f = window.fetch; window.fetch = (u, o) => (String(u).includes('graph/append') ? Promise.reject(new TypeError('offline')) : f(u, o));
      const id = cljs.core.first(cljs.core.keys(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts')))); await loretileAppend(`{:ev/type :change :ops [[:node-set "${id}" {:properties {"memo" "${v}"}}]]}`); window.fetch = f; return id; }, v);
    const losses = () => viewer.$$eval('.losses .loss', (x) => x.map((e) => e.textContent).sort());
    check((await post(owner, 'append', `{:graph "${fl}" :events [{:ev/id "m1" :ev/ns "${fl}" :ev/actor "${idOf('owner@acme.com')}" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "m1" {:title "Первая" :kind :Truck :status :accepted}]]}]}`))[0] === 200
      && await giveBoth('editor'), 'an editor of both graphs, a node in each');
    await viewer.goto(fleetLink, { waitUntil: 'networkidle0' }); await viewer.reload({ waitUntil: 'networkidle0' }); await sleep(1000); await list(); await hold('слово парка');
    await viewer.goto(ontoLink, { waitUntil: 'networkidle0' }); await sleep(800); const onIt = await hold('слово онтологии'); await list();
    check(!(await viewer.$('.error')), 'edits held in both, the connection back: no banner');
    check(await giveBoth('viewer'), 'a viewer of both now'); await list();
    let ls = await losses();
    check(ls.length === 2 && ls.every((l) => /теперь можно только читать/.test(l)) && /Онтология парка.*memo: слово онтологии/.test(ls[0] + ls[1]) && /memo: слово парка/.test(ls[0] + ls[1]), `the list lowers the role: both graphs' held words are said (${JSON.stringify(ls)})`);
    await closeIt(); await list(); await viewer.evaluate((g) => loretile.sync.sync_BANG_(g), onto); await sleep(800);
    check(!(await losses()).length && /слово онтологии.*слово парка|слово парка.*слово онтологии/s.test(await viewer.evaluate(() => localStorage.getItem('loretile-unsaved') || '')), 'closed: not said again by the next list or pull; the edits stay held');
    check(await giveBoth('editor'), 'an editor of both'); await list(); check(await giveBoth('viewer'), '… and a viewer again'); await list();
    check((await losses()).length === 2, 'the role taken once more is said once more');
    check(await giveBoth('editor'), 'the role is back'); await list();
    ls = await losses();
    check(ls.length === 2 && !/можно только читать/.test(ls.join()) && /слово онтологии/.test(ls.join()) && /слово парка/.test(ls.join()), `the banner says what is not saved, no longer that they may only read (${JSON.stringify(ls)})`);
    await viewer.evaluate((h) => { location.hash = h; }, '#/g/' + encodeURIComponent(onto) + '/c/' + onIt); await sleep(800);
    const again = await viewer.$('.node-props .unsaved-mark button'); if (again) await again.click(); await sleep(1500);
    ls = await losses();
    check(!!again && ls.length === 1 && !/слово онтологии/.test(ls.join()), `«Повторить» in the field saves it: off the banner, the other graph's stays (${JSON.stringify(ls)})`);
    await viewer.evaluate(() => localStorage.removeItem('loretile-unsaved'));

    // an exam question sent as the role is lowered: it is not «added», its words are said
    const onCourse = async (role) => (await post(owner, 'grant', `{:graph "${gid}" :principal "${vid}" :role "${role}"}`))[0] === 200;
    await viewer.goto('about:blank'); check(await onCourse('editor'), 'an editor of the course graph');
    await viewer.goto(BASE + '#/g/' + encodeURIComponent(gid), { waitUntil: 'networkidle0' }); await sleep(1200);
    await viewer.evaluate(() => { location.hash = '#/c/' + encodeURIComponent(cljs.core.first(cljs.core.keys(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts'))))); }); await viewer.waitForSelector('.panel .addbtn', { timeout: 10000 });
    await viewer.evaluate(() => [...document.querySelectorAll('.panel .addbtn')].find((b) => /вопрос/i.test(b.textContent)).click()); await viewer.waitForSelector('.panel .form .opt-text');
    await viewer.type('.panel .form input:not([type=radio])', 'Где собираемся по тревоге?'); { const o = await viewer.$$('.panel .form .opt-text'); await o[0].type('У ворот'); await o[1].type('В столовой'); } await viewer.click('.panel .form .opt-right');
    await onCourse('viewer'); await viewer.click('.panel .form button.primary'); await sleep(1500);
    const asked = await viewer.evaluate(() => ({ banner: [...document.querySelectorAll('.error')].map((e) => e.textContent).join(' | '), added: /Вопрос добавлен/.test(document.body.innerText) }));
    check(!asked.added && /можно только читать.*Где собираемся по тревоге\?.*У ворот.*В столовой/.test(asked.banner), `a question sent as the role is lowered: not added, its words said (${JSON.stringify(asked)})`);

    // the list lowers the role over the ontology page, two of its fields half typed: both are said, not the first alone
    await viewer.goto('about:blank'); check(await openIt('editor'), 'an editor on the ontology page'); await list();
    await viewer.evaluate(() => { location.hash = '#/ontology'; }); await viewer.waitForSelector('.owner-team');
    await viewer.type('.owner-team', 'Гараж'); await viewer.type('.owner-contact', 'гараж@парк.рф'); await give('viewer'); await list();
    ls = await losses();
    check(/Гараж/.test(ls.join()) && /гараж@парк/.test(ls.join()), `every field of a form that goes is said (${JSON.stringify(ls)})`);
    await closeIt();

    // what WAS saved is not claimed: the ontology page's owner
    await viewer.goto('about:blank'); check(await openIt('editor'), 'an editor on it again');
    await viewer.evaluate(() => { location.hash = '#/ontology'; }); await viewer.waitForSelector('.owner-team'); await viewer.type('.owner-team', 'Команда парка'); await viewer.click('.owner-save'); await sleep(1200);
    check((await post(owner, 'events', `{:graph "${onto}" :after 0}`))[1].includes('Команда парка'), 'the owner of the ontology typed and saved');
    await give(null); await list(); st = await stands();
    check(!st.here && !/Команда парка/.test(st.banner), `the graph gone: what was saved is not called unsaved (${JSON.stringify(st)})`);
    check((await post(owner, 'grant', `{:graph "${fl}" :principal "${vid}" :role "viewer"}`))[0] === 200, 'a viewer of the data graph, as before');

    // the add dialog open and filled in when the graph goes: it never submits into another graph, its words are said
    await closeIt();
    check(await openIt('editor'), 'an editor, for the last time');
    await viewer.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(500);
    await viewer.evaluate(() => document.querySelector('.rail .nav-add').click()); await viewer.waitForSelector('.modal input');
    await viewer.type('.modal input', 'Полуприцеп'); await give(null);
    await viewer.evaluate(() => loretile.sync.refresh_list_BANG_()); await sleep(600);
    if (await viewer.$('.modal button.primary')) { await viewer.click('.modal button.primary'); await sleep(1500); }
    st = await stands();
    check(!(await viewer.$('.modal')) && await viewer.evaluate(() => cljs.core.deref(loretile.store.current)) === null && st.hash === '#/graphs' && /Полуприцеп/.test(st.banner), `the graph gone under a filled dialog: the Graphs view, its words said (${JSON.stringify(st)})`);
    const fleetLog = await post(owner, 'events', '{:graph "urn:test:roles:fleet" :after 0}');
    check(fleetLog[0] === 200 && !/Полуприцеп/.test(fleetLog[1]), 'nothing of it in another graph');

    // what a render asks for and is refused is not asked again by the next render (30 a second, 2026-12-26)
    const asks = {};
    await viewer.setRequestInterception(true);
    const refuse = (r) => { const op = (r.url().match(/graph\/(watches|conversations|filters|views)$/) || [])[1];
      if (!op) return r.continue();
      asks[op] = (asks[op] || 0) + 1; return r.respond({ status: 404, contentType: 'text/plain', body: 'no graph' }); };
    viewer.on('request', refuse);
    await viewer.goto('about:blank'); await viewer.goto(fleetLink, { waitUntil: 'networkidle2' }).catch(() => {});
    await viewer.evaluate(() => { location.hash = '#/ontology'; }); await sleep(5000);
    viewer.off('request', refuse); await viewer.setRequestInterception(false);
    check(asks.watches > 0 && Object.values(asks).every((n) => n <= 4), `refused, asked again at the pull's pace: ${JSON.stringify(asks)} in 5 s`);

    await viewer.goto(BASE + '#/settings', { waitUntil: 'networkidle0' });

    // a graph's file whose ontology is not here (or hidden — the server does not say): refused whole, once, in words
    let sent = 0;
    const count = (r) => { if (/graph\/append$/.test(r.url())) sent++; };
    owner.on('request', count);
    const inHere = await owner.evaluate(async () => {
      const log = (await loretileLog('urn:loretile:demo:platform')).trim().replace(/^[[(]|[\])]$/g, '').replaceAll('urn:loretile:demo:platform-model', 'urn:acme:elsewhere:model');
      return cljs.core.clj__GT_js(await loretile.store.import_file_BANG_('Чужой граф.edn', log));
    });
    await sleep(1500);
    owner.off('request', count);
    const said = await owner.evaluate(() => (document.querySelector('.error, .notice-error, [role=alert]') || {}).textContent || document.body.innerText);
    check(!inHere && sent <= 2 && /urn:acme:elsewhere:model (нет на этом сервере|is not on this server)/.test(said), `a file whose ontology this server lacks: refused once, saying so (${inHere}, ${sent} requests, ${said.slice(0, 160)})`);

    // a copy the viewer made of a graph whose ontology they may not open follows that ontology while they may
    // open the graph it was copied from; after that its page says so, and nothing newer comes
    const COPY = 'urn:test:roles:fleet-copy', MINE = 'urn:test:roles:mine';
    check((await post(viewer, 'copy', `{:graph "urn:test:roles:fleet" :to "${COPY}" :title "Парк копия"}`))[0] === 200
      && (await post(viewer, 'copy', `{:graph "${gid}" :to "${MINE}" :title "Мой граф"}`))[0] === 200, 'the viewer duplicates both graphs');
    const grow = async (id, title) => {
      const [s] = await post(owner, 'append', `{:graph "${onto}" :events [{:ev/id "grow-${id}" :ev/ns "${onto}" :ev/actor "${idOf('owner@acme.com')}" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "${id}" {:title "${title}" :status :accepted}]]}]}`);
      await post(owner, 'synced', '{:graph "urn:test:roles:fleet"}');
      return s === 200;
    };
    const copyPage = async (locale) => {
      await viewer.evaluate((l) => localStorage.setItem('loretile-locale', l), locale);
      await viewer.goto('about:blank'); await viewer.goto(BASE + '#/g/' + encodeURIComponent(COPY), { waitUntil: 'networkidle0' }); await sleep(1000);
      await viewer.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(1500);
      return viewer.evaluate(() => ({ said: (document.querySelector('.bound-note .sync-refused') || {}).textContent || '', lead: (document.querySelector('.bound-note p.muted') || {}).textContent || '', text: document.body.innerText,
        wide: document.documentElement.scrollWidth > innerWidth }));
    };
    check(await grow('Van', 'Фургон'), 'the ontology gets a type');
    let cp = await copyPage('ru');
    check(/Фургон/.test(cp.text) && !cp.said && cp.lead, `the copy has it, its page says nothing is wrong (${cp.said})`);
    check((await post(owner, 'grant', `{:graph "urn:test:roles:fleet" :principal "${vid}" :role nil}`))[0] === 200 && await grow('Bus', 'Автобус'), 'the graph it was copied from closed to them, and another type');
    for (const [l, words] of [['en', /^This copy no longer gets changes of its ontology, because none of its owners may read that ontology\.$/], ['de', /^Diese Kopie erhält keine Änderungen ihrer Ontologie mehr/], ['ru', /^Эта копия больше не получает изменений своей онтологии/]]) {
      cp = await copyPage(l);
      check(words.test(cp.said) && !cp.lead && /Фургон/.test(cp.text) && !/Автобус/.test(cp.text), `${l}: the copy stays as it was, and its page says why (${cp.said})`);
      if (process.env.SHOTS) for (const w of [1280, 390]) { await viewer.setViewport({ width: w, height: 900 }); await sleep(500); await viewer.screenshot({ path: `${process.env.SHOTS}/cut-off-${l}-${w}.png` }); }
      await viewer.setViewport({ width: 1280, height: 900 });
    }
    await viewer.click('.publish-release');
    const refusal = await viewer.waitForSelector('.version-refusal', { timeout: 10000 }).then((e) => e.evaluate((x) => x.textContent)).catch(() => '');
    check(/^Эта копия больше не получает изменений своей онтологии/.test(refusal), `its release is refused with that same reason, not «publish the ontology first» (${refusal})`);
    check(await give('viewer'), 'a role on the ontology');
    cp = await copyPage('ru');
    check(!cp.said && /Автобус/.test(cp.text), `opened, the copy catches up, though nobody changed the ontology since (${cp.said})`);
    check(await grow('Tram', 'Трамвай') && /Трамвай/.test((await copyPage('ru')).text), 'and has a third type by itself');
    await give(null);

    // the owner's filter on a graph of the viewer's own, the same ontology: there while they may open the owner's graph
    const theirsToo = async () => (await post(viewer, 'filters', `{:graph "${MINE}"}`))[1].includes('Мой фильтр');
    check(await theirsToo(), 'the filter saved on a graph they may open is listed on their own graph on that ontology');

    // access revoked: gone from their list, and this device forgets it
    check((await post(owner, 'grant', `{:graph "${gid}" :principal "${vid}" :role nil}`))[0] === 200, 'the owner revokes it');
    await viewer.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(1200);
    check(await row(viewer, 'Роли копия') === null, 'the viewer no longer lists it');
    check(!(await theirsToo()) && (await post(viewer, 'filter-delete', `{:graph "${MINE}" :id "${JSON.parse(saved[1]).id}"}`))[0] === 404, 'nor its saved filter on their own graph; its id guessed is no filter');
    check(await viewer.evaluate((gid) => !cljs.core.clj__GT_js(cljs.core.deref(loretile.store.graphs)).some((g) => g.id === gid), gid), 'and this device forgot it (sync/prune!)');

    // the owner deletes it
    check((await post(owner, 'delete', `{:graph "${gid}"}`))[0] === 200, 'the owner deletes it');
  } finally {
    await browser.close(); await app.stop();
  }
  console.log(failures ? 'ROLES CHECK FAILED' : 'ROLES CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
