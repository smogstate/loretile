// A sign-in (SSO) proxy in front names the person on every request —
// LORETILE_USER, LORETILE_ROLES — and the server trusts it when
// [:auth :trust-headers] is on (docs/installation.md § Sign-in through your proxy).
// The person is the author of every change, under their true name; Settings
// says who they are; a change signed as anyone else is refused; /api/ without
// the header is 401, the agents' token doors excepted.
// Usage: node test/sso-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true, config: ':auth {:trust-headers true}' });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    // no proxy: the API answers nobody, the agents' doors keep their own rules
    const r = await fetch(BASE + 'api/graphs');
    check(r.status === 401, `/api/graphs without LORETILE_USER: 401 (${r.status})`);
    check((await fetch(BASE + 'api/health')).status === 200, '/api/health stays open');
    const v = await fetch(BASE + 'api/validate', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
    check(v.status !== 401, `/api/validate (a token door) needs no person (${v.status})`);

    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.setExtraHTTPHeaders({ LORETILE_USER: 'denis@acme.com', LORETILE_ROLES: 'editor, Team' });
    await page.goto(BASE, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(400);
    const me = await page.evaluate(() => cljs.core.get(cljs.core.deref(loretile.store.author), cljs.core.keyword('id')));
    check(/^u-[0-9a-f]{16}$/.test(me || ''), `the page knows the person the proxy named (${me})`);

    await page.click('.load-demo'); await app.loaded(page); await sleep(500);
    await G.makeCopy(page);
    await page.goto(BASE + '#/', { waitUntil: 'networkidle0' }); await sleep(300);
    await page.evaluate(() => document.querySelector('.rail .nav-add').click());
    await page.waitForSelector('.modal input');
    await page.waitForSelector('.modal select.node-type option[value="Concept"]', { timeout: 10000 }); await page.select('.modal select.node-type', 'Concept');
    await page.type('.modal input', 'Через прокси');
    await page.type('.modal textarea', 'Тема, добавленная вошедшим человеком.');
    await page.click('.modal button.primary'); await sleep(800);
    const log = await page.evaluate(async () => (await loretileLog()) || '');
    const evs = log.split(/(?=\{:ev\/)/);
    const added = evs.find((x) => x.includes('Через прокси'));
    if (!added) console.log(log.slice(-1500));
    check(added && added.includes(`:ev/actor "${me}"`), 'the change is signed with the person');
    check(evs.some((x) => x.includes(`:authors {"${me}" "denis@acme.com"}`)), 'and names them by their login');

    // the top bar names them, their roles on hover; Settings asks no name
    await page.goto(BASE + '#/settings', { waitUntil: 'networkidle0' }); await sleep(300);
    const u = await page.$eval('header .header-user', (e) => [e.textContent, e.title, e.getBoundingClientRect().right]);
    check(u[0] === 'denis@acme.com' && /editor, Team/.test(u[1]) && u[2] > 1100,
      `the top bar names the person on the right, roles on hover (${u.join(' | ')})`);
    check(await page.$('section.author') === null && await page.$('input.author-name') === null, 'Settings asks no name');

    // a change signed as someone else is refused
    const gid = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    const forged = await page.evaluate(async (gid) => {
      const ev = `[{:ev/id "forged-1" :ev/ns "${gid}" :ev/actor "a-1234abcd" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "forged" {:title "Подделка" :kind :Concept}]]}]`;
      const r = await fetch('api/graph/append', { method: 'POST', headers: { 'Content-Type': 'application/edn' }, body: `{:graph "${gid}" :events ${ev}}` });
      return r.status;
    }, gid);
    check(forged === 403, `an edit signed as another author: 403 (${forged})`);

    // ROLES (LORETILE_ROLES): neither viewer nor admin edits as before but deletes no graph
    const post = (pg, op, body) => pg.evaluate(async (op, body) =>
      (await fetch('api/graph/' + op, { method: 'POST', headers: { 'Content-Type': 'application/edn' }, body })).status, op, body);
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
    check(await page.$('.graphs-page button.delete') === null && await page.$('.graphs-page button.rename') !== null,
      'an editor: rename and archive, no Delete');
    check(await post(page, 'delete', `{:graph "${gid}"}`) === 403, 'and the server refuses their delete (403)');

    // a viewer: the graph read-only, nothing that writes offered, every write refused
    const as = async (roles) => {
      const ctx = await browser.createBrowserContext();
      const pg = await ctx.newPage();
      pg.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      await pg.setViewport({ width: 1280, height: 900 });
      await pg.setExtraHTTPHeaders({ LORETILE_USER: roles + '@acme.com', LORETILE_ROLES: roles });
      await pg.goto(BASE, { waitUntil: 'networkidle0' });
      await pg.evaluate(() => {
        localStorage.setItem('loretile-locale', 'ru');
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      });
      return pg;
    };
    const viewer = await as('viewer');
    await viewer.goto(BASE + '#/g/' + encodeURIComponent(gid), { waitUntil: 'networkidle0' }); await sleep(1500);
    check(await viewer.$('.app.read-only') !== null && await viewer.$('.rail .nav-add') === null,
      'a viewer: the graph opens read-only, no add');
    const vid = await viewer.evaluate(() => cljs.core.get(cljs.core.deref(loretile.store.author), cljs.core.keyword('id')));
    const own = `[{:ev/id "viewer-1" :ev/ns "${gid}" :ev/actor "${vid}" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "v" {:title "От зрителя" :kind :Concept}]]}]`;
    check(await post(viewer, 'append', `{:graph "${gid}" :events ${own}}`) === 403, 'their own edit is refused (403)');
    check(await post(viewer, 'conversations', `{:graph "${gid}" :op "start" :target {:graph true} :text "Вопрос"}`) === 403
      && await post(viewer, 'conversations', `{:graph "${gid}" :op "list"}`) === 200, 'they read conversations but start none');
    check(await post(viewer, 'rows', `{:graph "${gid}"}`) === 200, 'and read the graph');
    // but keeps views of their own: saved, deleted — never pinned for everyone, nor someone else's
    const rc = '[{:step "query" :text "MATCH (n) RETURN n"}]';
    const sv = await viewer.evaluate(async (gid, rc) => {
      const r = await fetch('api/graph/view-save', { method: 'POST', headers: { 'Content-Type': 'application/edn' }, body: `{:graph "${gid}" :view {:title "Мой вид" :recipe ${rc}}}` });
      return [r.status, await r.text()];
    }, gid, rc);
    const vid2 = (sv[1].match(/"id":"([^"]+)"/) || [])[1];
    check(sv[0] === 200 && sv[1].includes(`"owner":"${vid}"`), `a viewer saves a view, theirs (${sv[0]})`);
    check(await post(viewer, 'view-save', `{:graph "${gid}" :view {:title "Всем" :pinned true :recipe ${rc}}}`) === 403, 'never pinned for everyone');
    const pinned = await page.evaluate(async (gid, rc) => (await (await fetch('api/graph/view-save', { method: 'POST', headers: { 'Content-Type': 'application/edn' }, body: `{:graph "${gid}" :view {:title "Общий" :pinned true :recipe ${rc}}}` })).text()).match(/"id":"([^"]+)"/)[1], gid, rc);
    check(await post(viewer, 'view-delete', `{:graph "${gid}" :id "${pinned}"}`) === 403, "nor deletes a pinned one");
    check(await post(viewer, 'view-delete', `{:graph "${gid}" :id "${vid2}"}`) === 200, 'and deletes their own');
    await viewer.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
    check(await viewer.$('.graphs-page button.new-graph') === null && await viewer.$('.graphs-page .import-graph') === null
      && await viewer.$('.graphs-page button.rename') === null && await viewer.$('.graphs-page button.delete') === null
      && await viewer.$('.graphs-page button.duplicate-graph') === null,
      'the Graphs view offers them no new graph, import, rename, delete or duplicate');

    // an admin deletes
    const admin = await as('admin');
    await admin.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
    check(await admin.$('.graphs-page button.delete') !== null, 'an admin: Delete offered');
    check(await post(admin, 'delete', `{:graph "${gid}"}`) === 200, 'and the server deletes for them');
  } finally {
    await browser.close(); await app.stop();
  }
  console.log(failures ? 'SSO CHECK FAILED' : 'SSO CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
