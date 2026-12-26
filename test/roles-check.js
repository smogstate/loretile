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

    // a saved filter is everyone's on its ontology: its author changes it, the others only apply it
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
    check(seen && seen.apply && !seen.edit && !seen.delete, `anyone else: applied, no edit or delete offered (${JSON.stringify(seen)})`);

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

    check(await openIt('editor') && await give(null), 'an editor of it again, the role taken back while they write');
    await viewer.evaluate(() => { loretileAppend('{:ev/type :change :ops [[:node-set "Truck" {:title "Тягач"}]]}'); }); await sleep(2500);
    st = await stands();
    check(!st.here && !st.open && /Не сохранено из введённого вами: title: Тягач/.test(st.banner), `the edit on its way is refused: named in the one banner (${JSON.stringify(st)})`);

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

    // access revoked: gone from their list, and this device forgets it
    check((await post(owner, 'grant', `{:graph "${gid}" :principal "${vid}" :role nil}`))[0] === 200, 'the owner revokes it');
    await viewer.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(1200);
    check(await row(viewer, 'Роли копия') === null, 'the viewer no longer lists it');
    check(await viewer.evaluate((gid) => !cljs.core.clj__GT_js(cljs.core.deref(loretile.store.graphs)).some((g) => g.id === gid), gid), 'and this device forgot it (sync/prune!)');

    // the owner deletes it
    check((await post(owner, 'delete', `{:graph "${gid}"}`))[0] === 200, 'the owner deletes it');
  } finally {
    await browser.close(); await app.stop();
  }
  console.log(failures ? 'ROLES CHECK FAILED' : 'ROLES CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
