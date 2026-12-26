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
// Usage: node test/cards-check.js (it starts the server: test/lib/app.js)
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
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
              outcome: { value: 'text', enum: ['approve', 'reject'], labels: { approve: { ru: 'Одобрить', en: 'Approve' }, reject: { ru: 'Отклонить', en: 'Reject' } } } } } }] })).stored,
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
    await page.click('.task-card[data-id="C"] .task-outcome[data-outcome="approve"]');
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
    const approve = async () => { await page.click(`${a} .task-outcome[data-outcome="approve"]`); await sleep(500); };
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
    await page.click(`${a} .task-outcome[data-outcome="approve"]`);
    check(await until(() => !document.querySelector('.task-card[data-id="A"]')), 'decided: it leaves her tasks');
    const g = edge.got[0] || {};
    check(g.ok && g.claims.sub === OLGA && g.d.outcome === 'approve' && g.d.values && g.d.values.amount === 50000 && JSON.stringify(g.d.values.terms) === '["cash"]' && g.d.values.outcome === 'approve'
      && g.d.values.scan === 'sha256:' + crypto.createHash('sha256').update(fs.readFileSync(scan)).digest('hex'),
      'Flow\'s edge got a valid ticket naming her, the outcome and the form\'s values: ' + JSON.stringify(g));
    const A = await flow({ op: 'get', id: 'g-1', card: 'A' });
    check(A.status === 'decided' && A['decided-by'] === OLGA && A.decision === 'edge-A' && A['claimed-at'] > 0,
      'the core holds the claim: by her, the edge\'s decision id, the core\'s clock');

    // a client without an edge: claimed straight through the server, as her
    await page.click('.task-card[data-id="B"] .task-outcome[data-outcome="ok"]');
    check(await until(() => !document.querySelector('.task-card[data-id="B"]')), 'the second card decided directly');
    const B = await crm({ op: 'get', id: 'g-2', card: 'B' });
    check(B.status === 'decided' && B['decided-by'] === OLGA && B.via === 'loretile', 'claimed as her, via loretile: ' + JSON.stringify(B));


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
