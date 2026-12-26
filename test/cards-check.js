// Task cards (wiki/Cards.md, Flow's E5 and E18): a client posts task cards
// into a case's conversation through POST /api/cards; the person — signed in
// by the proxy (LORETILE_USER, LORETILE_ROLES) — sees «Мои задачи» on the
// Conversations page (those of her roles, not excluding her, by deadline),
// fills a card's form (its type's fields) and decides it: a card of a client
// with an edge goes THERE with an E18 ticket (the fake edge below verifies the
// HMAC, then claims as her through the door); a card of a client without one
// is claimed straight through the server. Past its deadline the decision is
// refused in her words; a card that excludes her is not hers and its decide
// answers 403. A file field on the card's form (a value type declaring
// `upload`) sends its file to the client's `upload-url` with a ticket and
// X-Card; the decision carries the edge's ref.
// What the form holds is judged before it goes: a required field empty, a value
// typed over with one its field does not take, JSON that does not read — nothing
// is sent, the field is named, the card stays.
// Two presses within half a second never decide two things (loretile.final): the
// second press of a double one — the wizard's last «Next», a decision above, the
// shade of the menu or the palette over a card, the Enter that closed the palette —
// decides nothing, by mouse, touch and keyboard; the focus stays on it; a decision
// that comes by itself late in a press's rest has its own. Card after card every
// 0.6 s loses no press.
// Usage: node test/cards-check.js (it starts the server: test/lib/app.js)
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const puppeteer = require('puppeteer-core');
const { startApp, pressAt, live, rested } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:cards:lending', DATA = 'urn:test:cards:cases';
const KEY = 'k'.repeat(40);
const LOGIN = 'olga@acme.com';
const OLGA = 'u-' + crypto.createHash('sha256').update(LOGIN).digest('hex').slice(0, 16);
const b64 = (s) => Buffer.from(s, 'base64url');

(async () => {
  // Flow's edge, faked: checks the ticket, then claims as the person it names
  const edge = { got: [], uploads: [] };
  let base = null;
  const srv = http.createServer((req, res) => {
    res.setHeader('access-control-allow-origin', '*');
    // the page's own headers (the proxy's, faked by puppeteer) come along: allow what is asked
    res.setHeader('access-control-allow-headers', req.headers['access-control-request-headers'] || 'authorization, content-type');
    if (req.method === 'OPTIONS') { res.writeHead(204); return res.end(); }
    const chunks = [];
    req.on('data', (c) => { chunks.push(c); });
    req.on('end', async () => {
      const bytes = Buffer.concat(chunks), body = bytes.toString();
      const [h, p, s] = String(req.headers.authorization || '').replace(/^Bearer /, '').split('.');
      const sig = crypto.createHmac('sha256', KEY).update(h + '.' + p).digest();
      const claims = JSON.parse(b64(p || '').toString() || '{}');
      const ok = s && crypto.timingSafeEqual(sig, b64(s)) && claims.aud === 'flow' && claims.exp > Date.now() / 1000;
      if (req.url === '/upload') {
        edge.uploads.push({ ok, card: req.headers['x-card'], name: req.headers['x-file-name'], size: bytes.length });
        res.writeHead(ok ? 200 : 401, { 'content-type': 'application/json' });
        return res.end(ok ? JSON.stringify({ ref: 'sha256:' + crypto.createHash('sha256').update(bytes).digest('hex'),
          name: decodeURIComponent(req.headers['x-file-name']), type: req.headers['content-type'], size: bytes.length }) : '{"error":"bad ticket"}');
      }
      const d = JSON.parse(body);
      edge.got.push({ ok, claims, d });
      if (!ok) { res.writeHead(401); return res.end('{"error":"bad ticket"}'); }
      const r = await fetch(base + 'api/cards', { method: 'POST', headers: { authorization: 'Bearer tok-f', 'content-type': 'application/json' },
        body: JSON.stringify({ op: 'decide', id: 'edge-' + d.card, card: d.card, outcome: d.outcome, 'on-behalf-of': claims.sub, via: 'loretile' }) });
      res.writeHead(r.status, { 'content-type': 'application/json' });
      res.end(await r.text());
    });
  });
  await new Promise((ok) => srv.listen(0, ok));
  // the page's CSP lets it reach https: and http://localhost:* — an edge is one of them
  const EDGE = `http://localhost:${srv.address().port}/decide`, UPLOAD = `http://localhost:${srv.address().port}/upload`;

  const app = await startApp({ config: `:auth {:trust-headers true} :api {:clients {"flow" "tok-f" "crm" "tok-c"}} :clients {"flow" {:ticket-key "${KEY}" :decide-url "${EDGE}" :upload-url "${UPLOAD}"}}` });
  base = app.base;
  const as = (tok) => (body) => fetch(app.base + 'api/cards', { method: 'POST', headers: { authorization: 'Bearer ' + tok, 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then(async (r) => ({ http: r.status, ...(await r.json()) }));
  const flow = as('tok-f'), crm = as('tok-c');
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer tok-f', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Кредиты', ontology: 'ontology' },
    nodes: [{ id: 'Loan', title: 'Loan' },
            { id: 'doc', type: 'value-type', title: 'Document', properties: { base: 'text', pattern: '^sha256:[0-9a-f]{64}$', upload: true } },
            { id: 'LoanDecision', title: 'LoanDecision', properties: { fields: { amount: { value: 'integer', min: 1, max: 100000, required: true }, note: { value: 'text' },
              terms: { value: 'list', items: { value: 'text' } },
              scan: { value: 'doc' },
              // the decision itself: the card's buttons ARE it — never a second input beside them
              outcome: { value: 'text', enum: ['approve', 'reject'], labels: { approve: { ru: 'Одобрить', en: 'Approve' }, reject: { ru: 'Отклонить', en: 'Reject' } } } } } },
            { id: 'LoanReview', title: 'LoanReview', properties: { fields: { one: { value: 'text' }, two: { value: 'text' }, three: { value: 'text' }, four: { value: 'text' } },
              wizard: [{ name: 'check', label: 'Check', fields: ['one', 'two', 'three'] }, { name: 'last', label: 'Last', fields: ['four'] }] } }] })).stored,
  'an ontology: Loan and a typed LoanDecision');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Заявки', ontology: ONT }, nodes: [{ id: 'case1', type: 'Loan', title: 'Заявка 1' }] })).stored,
    'a cases graph with one case');

  // per-graph roles (sign-in on): Flow made the cases graph and owns it; another client posts
  // there only with a grant — an admin gives «crm» editor
  const granted = await fetch(app.base + 'api/graph/grant', { method: 'POST',
    headers: { LORETILE_USER: 'admin@acme.com', LORETILE_ROLES: 'admin', 'content-type': 'application/json' },
    body: JSON.stringify({ graph: DATA, principal: 'client:crm', role: 'editor' }) });
  check(granted.status === 200, 'an admin grants «crm» editor on the cases graph: ' + granted.status);
  const { conversation } = await flow({ op: 'start', id: 'c-1', graph: DATA, target: { kind: 'node', id: 'case1' }, title: 'Заявка 1', key: 'case1' });
  check(conversation && conversation.id, 'Flow starts the case\'s conversation');
  const now = Date.now();
  const post = (who, id, card) => who({ op: 'post', id, conversation: conversation.id, card: { task: true, outcomes: ['approve', 'reject'], roles: ['credit-officer'], ...card } });
  const posted = await Promise.all([
    post(flow, 'A', { title: 'Одобрить кредит', form: 'LoanDecision', deadline: now + 3600000 }),
    post(crm, 'B', { title: 'Проверить документы', outcomes: ['ok'], deadline: now + 3500000 }),
    post(crm, 'C', { title: 'Срочно', deadline: now + 15000 }),
    post(crm, 'D', { title: 'Не для Ольги', exclude: [OLGA] }),
    post(crm, 'E', { title: 'Для клерка', roles: ['clerk'] })]);
  check(posted.every((r) => r.http === 200 && r.card), 'five task cards posted: ' + JSON.stringify(posted.map((r) => r.http)));
  check((await flow({ op: 'post', id: 'A', conversation: conversation.id, card: { title: 'другое', outcomes: ['x'] } })).http === 409, 'the same command id, another body: 409');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.setExtraHTTPHeaders({ LORETILE_USER: LOGIN, LORETILE_ROLES: 'Credit-Officer' });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.goto(app.base + '#/conversations', { waitUntil: 'networkidle0' });
    await page.reload({ waitUntil: 'networkidle0' });
    const until = (f, ms = 10000, ...args) => page.waitForFunction(f, { timeout: ms }, ...args).then(() => true).catch(() => false);
    check(await until(() => document.querySelectorAll('.tasks .task-card').length === 3), '«Мои задачи»: three cards are hers');
    const titles = await page.$$eval('.task-card .task-title', (es) => es.map((e) => e.textContent));
    check(JSON.stringify(titles) === JSON.stringify(['Срочно', 'Проверить документы', 'Одобрить кредит']),
      'by deadline; not the one excluding her, nor the clerk\'s: ' + JSON.stringify(titles));
    const h3 = await page.$eval('.tasks h3', (e) => e.textContent);
    check(/Мои задачи \(3\)/.test(h3), 'headed «Мои задачи (3)»: ' + h3);

    // past its deadline (nothing asked the list again meanwhile): refused, in her words
    await sleep(Math.max(0, now + 15500 - Date.now()));
    await live(page, '.task-card[data-id="C"] .task-outcome[data-outcome="approve"]');
    const late = await until(() => /Срок истёк/.test((document.querySelector('.task-error') || {}).textContent || ''));
    check(late, 'past its deadline: «Срок истёк — решение не принято.»' + (late ? '' : ' ' + await page.$eval('.tasks', (e) => e.textContent).catch(() => '(no tasks)')));
    check((await crm({ op: 'get', id: 'g-3', card: 'C' })).status === 'expired', 'and it is expired');

    // the form from its type, then a decision at Flow's edge with a ticket
    const a = '.task-card[data-id="A"]';
    check(await page.$$eval(`${a} .fields-form .field-name`, (es) => es.map((e) => e.dataset.field).join(',')) === 'amount,note,scan,terms',
      'the card\'s form: its type\'s fields');
    check(await page.$('.task-card[data-id="B"] .fields-form') === null, 'a client without an edge keeps no values: no form');
    check(await page.$$eval(`${a} .task-outcome`, (bs) => bs.map((b) => b.textContent).join(',')) === 'Одобрить,Отклонить',
      'the outcome buttons read their enum labels, never the ids; the outcome field is no input beside them: ' + await page.$$eval(`${a} .task-outcome`, (bs) => bs.map((b) => b.textContent).join(',')));
    const approve = async () => { await live(page, `${a} .task-outcome[data-outcome="approve"]`); await sleep(500); };
    const stops = () => page.$eval(`${a} .task-stops`, (e) => e.textContent).catch(() => '(none)');
    await approve();
    check(edge.got.length === 0 && /^Заполните: /.test(await stops()), 'a required field left empty: nothing goes to the edge, the field is named: ' + await stops());
    const amount = async (v) => { await page.$eval(`${a} .field-input[type=number]`, (e) => { e.focus(); e.select(); }); await page.keyboard.type(v); await page.keyboard.press('Tab'); await sleep(200); };
    await amount('50000'); await amount('500000'); await approve();
    check(edge.got.length === 0 && await page.$eval(`${a} .field-input[type=number]`, (e) => e.value) === '500000' && /^Исправьте: /.test(await stops()),
      'the field shows 500000, 50000 was typed before it: neither is sent, the field is named: ' + await stops());
    // JSON of a list that does not read
    await page.click(`${a} .json-raw-toggle`); await sleep(200);
    const terms = async (s) => { await page.$eval(`${a} .json-raw`, (e) => { e.focus(); e.select(); }); await page.keyboard.type(s); await page.keyboard.press('Tab'); await sleep(200); };
    await amount('50000'); await terms('["cash",'); await approve();
    check(edge.got.length === 0 && /^Исправьте: Terms/.test(await stops()), 'a list whose JSON does not read: nothing sent, the field named: ' + await stops());
    await terms('["cash"]');
    const scan = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'card-')), 'scan.png');
    fs.writeFileSync(scan, 'not really a png');
    await (await page.$(`${a} .field-upload input[type=file]`)).uploadFile(scan);
    check(await until(() => /scan\.png/.test((document.querySelector('.task-card[data-id="A"] .upload-done') || {}).textContent || '')),
      'the card\'s file field uploads to the client\'s upload door: ' + JSON.stringify(edge.uploads));
    check(await stops() === '(none)', 'all taken: nothing stops it any more');
    const u = edge.uploads[0] || {};
    check(u.ok && u.card === 'A' && u.name === 'scan.png', 'with a valid ticket and the card named: ' + JSON.stringify(u));
    await live(page, `${a} .task-outcome[data-outcome="approve"]`);
    check(await until(() => !document.querySelector('.task-card[data-id="A"]')), 'decided: it leaves her tasks');
    const g = edge.got[0] || {};
    check(g.ok && g.claims.sub === OLGA && g.d.outcome === 'approve' && g.d.values && g.d.values.amount === 50000 && JSON.stringify(g.d.values.terms) === '["cash"]' && g.d.values.outcome === 'approve'
      && g.d.values.scan === 'sha256:' + crypto.createHash('sha256').update(fs.readFileSync(scan)).digest('hex'),
      'Flow\'s edge got a valid ticket naming her, the outcome and the form\'s values: ' + JSON.stringify(g));
    const A = await flow({ op: 'get', id: 'g-1', card: 'A' });
    check(A.status === 'decided' && A['decided-by'] === OLGA && A.decision === 'edge-A' && A['claimed-at'] > 0,
      'the core holds the claim: by her, the edge\'s decision id, the core\'s clock');

    // a client without an edge: claimed straight through the server, as her
    await live(page, '.task-card[data-id="B"] .task-outcome[data-outcome="ok"]');
    check(await until(() => !document.querySelector('.task-card[data-id="B"]')), 'the second card decided directly');
    const B = await crm({ op: 'get', id: 'g-2', card: 'B' });
    check(B.status === 'decided' && B['decided-by'] === OLGA && B.via === 'loretile', 'claimed as her, via loretile: ' + JSON.stringify(B));


    // pressed twice, 220 ms apart: the first press puts a decision under the pointer, the second decides nothing
    const status = async (id) => { const c = await crm({ op: 'get', id: 'g-' + crypto.randomUUID(), card: id }); return c.http === 200 ? c.status : (await flow({ op: 'get', id: 'g-' + crypto.randomUUID(), card: id })).status; };
    for (const [w, h, touch] of [[1280, 900, false], [390, 844, true]]) {
      const how = touch ? 'touch at 390' : 'mouse at 1280', n = touch ? 't' : 'm', at = Date.now() + 3600000;
      await post(flow, 'W' + n, { title: 'Проверка', form: 'LoanReview', deadline: at });
      for (const [i, id] of ['Z', 'X', 'Y'].entries()) await post(crm, id + n, { title: 'Карточка ' + id, deadline: at + 1000 * (i + 1) });
      await page.setViewport({ width: w, height: h, isMobile: touch, hasTouch: touch });
      await page.reload({ waitUntil: 'networkidle0' });
      check(await until(() => document.querySelectorAll('.task-card').length === 4 && document.querySelector('.task-card .wizard-next')), how + ': a card whose form is a wizard, three plain ones under it');
      const press = (p, at) => pressAt(page, p, { at });
      const spot = (sel) => page.$eval(sel, (e) => { e.scrollIntoView({ block: 'center', behavior: 'instant' }); const r = e.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; });
      const card = (id) => `.task-card[data-id="${id}${n}"]`, out = (id, o) => `${card(id)} .task-outcome[data-outcome="${o}"]`;
      // «Next», then 220 ms after it a press on what came to its place — which one, the layout says: it is aimed at
      const next = async (came, sel) => { const at = await press(await spot(card('W') + ' .wizard-next')); await page.waitForSelector(came, { timeout: 5000 });
        return await press(await spot(sel), at + 220) - at; };
      await sleep(1000);
      let ms = await next(card('W') + ' .wizard-page[data-page="last"]', out('Z', 'reject')); await sleep(1000);
      check(await status('Z' + n) === 'open', `${how}: the wizard's page turned, the card under it moved: the second press (${ms} ms) decides nothing there: ${await status('Z' + n)}`);
      ms = await next(out('W', 'reject'), out('W', 'reject')); await sleep(100);
      const resting = await page.$eval(out('W', 'reject'), (e) => e.getAttribute('aria-disabled')).catch(() => '(gone)');
      // and a key on it meanwhile; it keeps the focus as it comes to life
      if (resting === 'true') { await page.focus(out('W', 'reject')); await page.keyboard.press('Enter'); }
      await sleep(1000);
      check(await status('W' + n) === 'open', `${how}: the last «Next» pressed twice decides nothing (${ms} ms, aria-disabled ${resting}): ${await status('W' + n)}`);
      check(await page.evaluate((s) => document.activeElement === document.querySelector(s) && !document.activeElement.hasAttribute('aria-disabled'), out('W', 'reject')), how + ': a key decides nothing either, and the focus stays on it');
      // a decided card leaves, the next comes to its place, under the second press
      await page.waitForSelector(out('X', 'approve') + ':not([aria-disabled="true"])', { timeout: 5000 });
      const p = await spot(out('X', 'approve')), first = await press(p);
      await until((s) => !document.querySelector(s), 5000, card('X'));
      await press(p, first + 220); await sleep(1000);
      check(await status('X' + n) === 'decided' && await status('Y' + n) === 'open', `${how}: «Approve» pressed twice decides its card, not the next that came to its place: ${await status('X' + n)}, ${await status('Y' + n)}`);
      // a moment later they decide
      if (await page.$(out('W', 'reject'))) { await page.focus(out('W', 'reject')); await page.keyboard.press('Enter'); await until((s) => !document.querySelector(s), 10000, card('W')); }
      for (const id of ['Z', 'Y']) if (await page.$(card(id))) { await live(page, out(id, 'approve')); await until((s) => !document.querySelector(s), 10000, card(id)); }
      check(await status('W' + n) === 'decided' && await status('Y' + n) === 'decided', `${how}: a moment later a press and a key decide: ${await status('W' + n)}, ${await status('Y' + n)}`);

      // what lay over a decision, closed by a press on its shade: the second press falls on the decision
      const ids = [...'12345678'].map((i) => 'P' + i + n);
      await Promise.all(ids.map((id, i) => post(crm, id, { title: 'Заявка ' + id, outcomes: ['approve', 'reject', 'ask-for-documents'], deadline: at + 60000 * (i + 1) })));
      await page.reload({ waitUntil: 'networkidle0' });
      await until(() => document.querySelectorAll('.task-card').length === 8);
      const open = async () => { const ss = []; for (const id of ids) ss.push(await status(id)); return ss.filter((x) => x === 'open').length; };
      for (const [what, state, cover] of [['the menu', 'drawer_open', '.drawer-scrim'], ['the palette', 'palette_open', 'dialog.cmd-scrim']]) {
        const show = (on) => page.evaluate((k, on) => cljs.core.reset_BANG_(loretile.ui[k], on), state, on);
        await show(true); await page.waitForSelector(cover); await sleep(1000);
        const at = await page.evaluate((cover) => [...document.querySelectorAll('.task-outcome')].flatMap((b) => { const r = b.getBoundingClientRect(); return [r.left + 5, r.right - 5].map((x) => ({ x, y: r.y + r.height / 2 })); })
          .find((p) => p.y > 0 && p.y < innerHeight && document.elementFromPoint(p.x, p.y).matches(cover)), cover);
        const first = at && await press(at);
        const shut = await until((c) => !document.querySelector(c), 5000, cover);
        const under = at && await page.evaluate((p) => { const b = document.elementFromPoint(p.x, p.y).closest('.task-outcome'); return b && b.dataset.outcome; }, at);
        if (at) await press(at, first + 220);
        await sleep(1000);
        const left = await open();
        check(shut && under && left === 8, `${how}: the shade of ${what} pressed twice decides nothing on the card under it (${under}): ${left} of 8 open`);
      }
      // a press whose own handler lets it go no further (a menu's, a map chip's) counts too
      await rested(page);
      await page.evaluate(() => { const b = document.createElement('button'); b.onclick = (e) => e.stopPropagation(); document.body.append(b); b.click(); b.remove(); document.querySelector('.task-outcome').click(); });
      await sleep(1000);
      check(await open() === 8, how + ': nor does a press right after one that is not passed on');
      // card after card, a press every 0.6 s (later where the card before took longer to leave: the gap says so)
      await page.evaluate(() => scrollTo(0, 0)); await rested(page);
      const top = () => page.evaluate(() => { const c = document.querySelector('.task-card'), r = c.querySelector('.task-outcome[data-outcome="approve"]').getBoundingClientRect(); return { id: c.dataset.id, x: r.x + r.width / 2, y: r.y + r.height / 2 }; });
      const gaps = [];
      for (let at, i = 0; i < 8; i++) {
        const q = await top(), was = at; at = await press(q, was && Math.max(was + 600, await page.evaluate(() => performance.now())));
        const left = await until((s) => !document.querySelector(s), 3000, `.task-card[data-id="${q.id}"]`);
        gaps.push(left ? Math.round(at - (was || at)) : 'lost'); if (!left) break;
      }
      check(await open() === 0, `${how}: eight cards, a press every 0.6 s: none is lost; gaps ${gaps.join(', ')} ms`);

      // a decision that comes by itself 430 ms after a press, late in its rest, has one of its own
      for (const [i, id] of ['L', 'K'].entries()) await post(crm, id + n, { title: 'Поздняя ' + id, deadline: at + 1000 * (i + 1) });
      await page.evaluate(() => loretile.conversations.refresh_tasks_BANG_()); await page.waitForSelector(card('K'));
      for (const after of [100, -60]) {   // −60: on a page that hung, a press meant for what stood there
        if (!await page.$(card('L'))) break;
        await page.evaluate((sel, wait) => {
          const { deref, reset_BANG_ } = cljs.core, tasks = loretile.conversations.tasks, all = deref(tasks), ask = window.fetch;
          window.fetch = (u, o) => (/api\/tasks$/.test(u) && !/:op "decide"/.test(o.body) ? new Promise(() => {}) : ask(u, o));   // the list asked by itself brings it no sooner
          reset_BANG_(tasks, null);
          window.came = new Promise((ok) => window.addEventListener('pointerdown', (e) => setTimeout(() => {
            new MutationObserver((_, o) => { if (document.querySelector(sel)) { o.disconnect(); ok(performance.now()); } }).observe(document.body, { childList: true, subtree: true });
            reset_BANG_(tasks, all);
          }, e.timeStamp + wait - performance.now()), { once: true, capture: true })).finally(() => { window.fetch = ask; });
        }, card('L'), after > 0 ? 430 : 700);
        await page.waitForFunction((s) => !document.querySelector(s), {}, card('L')); await rested(page);
        const before = await press(await spot('.conv-page h2')), came = await page.evaluate(() => window.came);
        await press(await spot(out('L', 'approve')), came + after); await sleep(1000);
        check(await status('L' + n) === 'open', `${how}: a card that came ${Math.round(came - before)} ms after a press, pressed ${after > 0 ? after + ' ms after' : -after + ' ms before'} it came, is not decided: ${await status('L' + n)}`);
      }
      // Enter twice in the palette, the focus back on a decision: the second is not for it
      await rested(page); await page.focus(out('K', 'approve'));
      await page.keyboard.down('Control'); await page.keyboard.press('KeyK'); await page.keyboard.up('Control');
      await page.waitForSelector('.cmd-input'); await page.keyboard.type('Обсужд'); await until(() => /Обсужд/.test((document.querySelector('.cmd-list li') || {}).textContent || ''), 5000);
      const enter = await pressAt(page, 'Enter');
      const back = await until((s) => !document.querySelector('.cmd-input') && document.activeElement === document.querySelector(s), 5000, out('K', 'approve'));
      await pressAt(page, 'Enter', { at: enter + 220 }); await sleep(1000);
      check(back && await status('K' + n) === 'open', `${how}: Enter pressed twice in the palette, the focus back on «Approve» (${back}): not decided: ${await status('K' + n)}`);
      if (await page.$(card('K'))) await page.keyboard.press('Enter');
      await until((s) => !document.querySelector(s), 5000, card('K'));
      check(await status('K' + n) === 'decided', `${how}: a moment later an Enter decides it: ${await status('K' + n)}`);
      if (await page.$(card('L'))) { await live(page, out('L', 'approve')); await until((s) => !document.querySelector(s), 5000, card('L')); }
    }

    // excluded: not hers — its decide refused
    const st = await page.evaluate(async () => (await fetch('api/tasks', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: '{:op "decide" :id "x-1" :card "D" :outcome "approve"}' })).status);
    check(st === 403, `a card excluding her: its decide answers 403 (${st})`);
    const other = await crm({ op: 'decide', id: 'd-1', card: 'A', outcome: 'reject', 'on-behalf-of': OLGA });
    check(other.http === 403, 'another client decides no card it did not post: 403 (' + other.http + ')');
    const again = await flow({ op: 'decide', id: 'd-2', card: 'A', outcome: 'reject', 'on-behalf-of': OLGA });
    check(again.http === 409 && again['decided-by'] === OLGA && again.decision === 'edge-A', 'a second claim of a decided card: 409 naming the decider and the decision: ' + JSON.stringify(again));

    // the conversation tells the card's state
    const conv = await page.evaluate(async (gid, id) => (await fetch('api/graph/conversations', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:graph "${gid}" :op "get" :id "${id}"}` })).json(), DATA, conversation.id);
    const msgA = (conv.messages || []).find((m) => m.card === 'A');
    check(msgA && msgA.task && msgA.task.status === 'decided' && !msgA.outcomes, 'the conversation\'s message holds the card by id; its state from the cards table');
  } finally {
    await browser.close();
    await app.stop();
    srv.close();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
