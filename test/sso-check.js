// A sign-in (SSO) proxy in front names the person on every request —
// LORETILE_USER, LORETILE_ROLES — and the server trusts it when
// [:auth :trust-headers] is on (docs/installation.md § Sign-in through your proxy).
// The person is the author of every change, under their true name; Settings
// says who they are; a change signed as anyone else is refused; /api/ without
// the header is 401, the agents' token doors excepted — and those take only a
// NAMED client while sign-in is on (the shared token ignored), its writes under its name.
// Usage: node test/sso-check.js (it starts the server: test/lib/app.js)
const http = require('http');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp, graphOp } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ demos: true, config: ':auth {:trust-headers true} :api {:token "shared-tok" :clients {"billing" "tok-billing"}}' });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu', '--host-resolver-rules=MAP *.test 127.0.0.1'] });
  try {
    // no proxy: the API answers nobody, the agents' doors keep their own rules
    const r = await fetch(BASE + 'api/graphs');
    check(r.status === 401, `/api/graphs without LORETILE_USER: 401 (${r.status})`);
    check((await fetch(BASE + 'api/health')).status === 200, '/api/health stays open');
    const asClient = (tok, body = '{}', path = 'api/validate') => fetch(BASE + path, { method: 'POST',
      headers: { 'Content-Type': 'application/json', ...(tok ? { authorization: 'Bearer ' + tok } : {}) }, body });
    check((await asClient('tok-billing')).status !== 401, '/api/validate (a token door) needs no person: a named client gets in');
    check((await asClient('shared-tok')).status === 401, 'the shared [:api :token] is ignored while sign-in is on: 401');
    check((await asClient(null)).status === 401, '… and the door is not open without a token: 401');
    check(/ignoring \[:api :token\]/.test(app.log()), 'the ignored key is logged at start');
    const pr = await asClient('tok-billing', JSON.stringify({ graph: 'urn:test:sso:billing', id: 'b1', create: { title: 'Billing' } }), 'api/patch');
    check(pr.status === 200, `a named client's patch is stored (${pr.status})`);
    check(/:ev\/actor "billing"/.test(await graphOp(BASE, 'events', { graph: 'urn:test:sso:billing' }, { LORETILE_USER: 'denis@acme.com' }).then((r) => r.text())), '… under the client\'s name');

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

    await G.openSql(page, BASE); await app.loaded(page); await sleep(500);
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
    const u = await page.$eval('header .header-user .account-btn', (e) => [e.getAttribute('aria-label'), e.title, e.getBoundingClientRect().right]);
    await page.click('header .account-btn'); await page.waitForSelector('.account-menu').catch(() => {});
    const radios = await page.$$eval('.account-menu [role=menuitemradio]', (es) => es.length);
    await page.keyboard.press('Escape');
    check(u[0] === 'Аккаунт: denis@acme.com' && /editor, Team/.test(u[1]) && u[2] > 1100 && radios === 3,
      `the top bar names the person on the right, roles on hover, two roles: «act as» in the account menu (${u.join(' | ')} | ${radios})`);
    check(await page.$('section.author') === null && await page.$('input.author-name') === null, 'Settings asks no name');

    // a change signed as someone else is refused
    const gid = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    const forged = await page.evaluate(async (gid) => {
      const ev = `[{:ev/id "forged-1" :ev/ns "${gid}" :ev/actor "a-1234abcd" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "forged" {:title "Подделка" :kind :Concept}]]}]`;
      const r = await fetch('api/graph/append', { method: 'POST', headers: { 'Content-Type': 'application/edn' }, body: `{:graph "${gid}" :events ${ev}}` });
      return r.status;
    }, gid);
    check(forged === 403, `an edit signed as another author: 403 (${forged})`);

    // ROLES (LORETILE_ROLES): neither viewer nor admin edits as before; who deletes is the
    // graph's grants' (wiki/Sign-In.md § 4) — its maker owns it (roles-check covers the rest)
    const post = (pg, op, body) => pg.evaluate(async (op, body) =>
      (await fetch('api/graph/' + op, { method: 'POST', headers: { 'Content-Type': 'application/edn' }, body })).status, op, body);
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(600);
    check(await page.$('.graphs-page button.delete') !== null && await page.$('.graphs-page button.rename') !== null,
      'the maker of a copy owns it: rename, archive and Delete');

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
    check(await post(await as('editor'), 'delete', `{:graph "${gid}"}`) === 403, 'someone who does not own it deletes nothing (403)');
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

    // PLAIN HTTP on the company's network, behind a proxy that rewrites Host (nginx's default),
    // names the person: the browser sends no Sec-Fetch-Site there, and neither Host nor a bearer
    // token a gateway adds of its own says whose page asks — the app's own header does
    const listen = (h) => new Promise((ok) => { const s = http.createServer(h); s.listen(0, '127.0.0.1', () => ok(s)); });
    const proxy = (change = (h) => h) => listen((req, res) => {
      const headers = change({ ...req.headers, host: `127.0.0.1:${app.port}`, loretile_user: 'denis@acme.com', loretile_roles: 'editor' });
      req.pipe(http.request({ host: '127.0.0.1', port: app.port, path: req.url, method: req.method, headers }, (r) => { res.writeHead(r.statusCode, r.headers); r.pipe(res); }));
    });
    const plain = await proxy(), gateway = await proxy((h) => ({ ...h, authorization: 'Bearer of.the.gateway' })), strips = await proxy(({ 'x-loretile': _, ...h }) => h);
    const behind = async (s, hash) => {
      const pg = await (await browser.createBrowserContext()).newPage();
      await pg.setViewport({ width: 1280, height: 900 });
      await pg.evaluateOnNewDocument(() => {
        localStorage.setItem('loretile-locale', 'en');
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      });
      await pg.goto(`http://app.test:${s.address().port}/${hash}`, { waitUntil: 'networkidle0' }); await sleep(1500);
      return pg;
    };
    const there = () => graphOp(BASE, 'rows', { graph: gid }, { LORETILE_USER: 'denis@acme.com' }).then(async (r) => [r.status, await r.text()]);
    const http1 = await behind(plain, '#/g/' + encodeURIComponent(gid));
    const stored = await http1.evaluate(() => loretileAppend('{:ev/type :change :ops [[:node-set "plain" {:title "Over plain http" :kind :Concept}]]}'));
    await sleep(800);
    check(!/:error/.test(stored || '') && (await there())[1].includes('Over plain http') && await http1.$('div.error') === null,
      `plain http, Host rewritten: the graph opens, an edit is stored (${stored})`);
    // such a page is no secure context — no crypto.subtle, no storage for files — and still reads a document
    const POLICY = path.join(os.tmpdir(), 'policy.md');
    fs.writeFileSync(POLICY, '# Credit policy\n\nLoans over 50000 need two approvals.\n');
    await http1.evaluate(() => {
      const f = window.fetch; window.__asked = [];
      window.fetch = (url, o) => { if (!String(url).endsWith('api/llm')) return f(url, o);
        window.__asked.push(o.body);
        return Promise.resolve(new Response(JSON.stringify({ content: [{ type: 'text', text: '{"concepts": []}' }] }), { status: 200 })); };
      location.hash = '#/chat';
    });
    await http1.waitForSelector('.composer input[type=file]', { timeout: 10000 });
    await (await http1.$('.composer input[type=file]')).uploadFile(POLICY); await sleep(2500);
    const chat = () => http1.$$eval('.chat .msgs .msg', (ms) => ms.map((m) => m.innerText.replace(/\s+/g, ' ')).slice(-2).join(' / '));
    const bare = await http1.evaluate(() => !window.isSecureContext && !crypto.subtle && !navigator.storage), attached = await chat();
    const src = 'src-' + crypto.createHash('sha256').update(fs.readFileSync(POLICY)).digest('hex').slice(0, 12);
    check(bare && attached.includes('policy.md') && (await graphOp(BASE, 'events', { graph: gid }, { LORETILE_USER: 'denis@acme.com' }).then((r) => r.text())).includes(src),
      `plain http: a document is attached, a source of the graph under its hash (${attached})`);
    await G.passTriage(http1, 'content'); await sleep(1500);
    check((await http1.evaluate(() => window.__asked.join('\n'))).includes('need two approvals'), 'and its text goes to the model');
    const evil = await listen((q, r) => { r.writeHead(200, { 'content-type': 'text/html' });
      r.end(`<form method=post enctype="text/plain" action="http://app.test:${gateway.address().port}/api/graph/delete"><input name='{"graph":"${gid}","x":"' value='"}'></form><script>document.forms[0].submit()</script>`); });
    const trap = await browser.newPage();
    await trap.goto(`http://evil.test:${evil.address().port}/`).catch(() => {}); await sleep(1200);
    const said = await trap.evaluate(() => document.body.innerText);
    check(/a write from another site/.test(said) && (await there())[0] === 200, `another site's page, behind a gateway that adds a bearer token, deletes nothing (${said})`);
    const mute = await behind(strips, '#/g/' + encodeURIComponent(gid));
    const says = await mute.$eval('div.error .error-text', (e) => e.textContent).catch(() => '');
    check(/did not recognise this page as its own/.test(says) && /X-Loretile/.test(says), `a proxy that takes the header away: the screen says so (${says})`);
    for (const s of [plain, gateway, strips, evil]) { s.closeAllConnections(); s.close(); }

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
