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
    check(await G.openDemo(owner, BASE, /SQL/, { copy: false }), 'the owner opens a demo (everyone reads it)');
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
