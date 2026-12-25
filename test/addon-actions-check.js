// An add-on's actions per type (wiki/Flow.md § 14, E2): a fake add-on is
// declared in the server's config with «Start» on the type Process — a form
// (the type its node's `case-type` names), the role «advisor», no gaps and a
// release required. The button shows in the node's popup only once the graph
// is released, only on a node without gaps, only for a person with the role
// (signed in by the proxy: LORETILE_USER, LORETILE_ROLES); running it opens
// the form, posts to the fake edge with a valid E18 ticket and shows the
// answer — a link to the new case — or the edge's refusal in its words. A field
// the engine writes (`written-by`) is never in the form. A
// FILE FIELD (Flow slice 7): the form's `payslip` is of a value type that
// declares `upload` — a file input; the chosen file goes to the edge's
// /upload with a ticket, the graph and the node; its answer's ref is the
// value the action sends, its name shown; a 413 is said in the form. OWNED
// PARTS and REFERENCES (loretile.parts, 2026-12-23): Application owns its
// Collateral (`owns`, at most 2) and names its Guarantor (a link rule, at most
// 1) — a sub-form and a picker in the action's form; the edge receives them
// beside `values` as {parts [{relation type title values parts links}],
// links [{relation to}]}.
// Usage: node test/addon-actions-check.js (it starts the server: test/lib/app.js)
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

const ONT = 'urn:test:actions:model', DATA = 'urn:test:actions:defs';
const KEY = 'k'.repeat(40);
const LOGIN = 'ada@acme.com';
const ADA = 'u-' + crypto.createHash('sha256').update(LOGIN).digest('hex').slice(0, 16);
const b64 = (s) => Buffer.from(s, 'base64url');

(async () => {
  // the add-on: its checker (no problems) and its edge (checks the ticket, «starts» a case)
  const got = [];
  const srv = http.createServer((req, res) => {
    res.setHeader('access-control-allow-origin', '*');
    res.setHeader('access-control-allow-headers', req.headers['access-control-request-headers'] || 'authorization, content-type');
    if (req.method === 'OPTIONS') { res.writeHead(204); return res.end(); }
    const chunks = [];
    req.on('data', (c) => { chunks.push(c); });
    req.on('end', () => {
      const bytes = Buffer.concat(chunks), body = req.url === '/upload' ? '' : bytes.toString();
      res.setHeader('content-type', 'application/json');
      if (req.url === '/problems') return res.end('[]');
      const [h, p, s] = String(req.headers.authorization || '').replace(/^Bearer /, '').split('.');
      const sig = crypto.createHmac('sha256', KEY).update(h + '.' + p).digest();
      const claims = JSON.parse(b64(p || '').toString() || '{}');
      const ok = s && crypto.timingSafeEqual(sig, b64(s)) && claims.aud === 'flow' && claims.exp > Date.now() / 1000;
      const d = JSON.parse(body || '{}');
      got.push({ url: req.url, ok, claims, d });
      if (!ok) { res.writeHead(401); return res.end('{"error":"bad ticket"}'); }
      if (req.url === '/upload') {
        const name = decodeURIComponent(req.headers['x-file-name'] || '');
        got[got.length - 1].h = { ...req.headers, size: bytes.length };
        if (/^big/.test(name)) { res.writeHead(413); return res.end('{"error":"too large"}'); }
        return res.end(JSON.stringify({ ref: 'sha256:' + crypto.createHash('sha256').update(bytes).digest('hex'), name,
          type: req.headers['content-type'], size: bytes.length }));
      }
      if (d.action === 'where-is-it') return res.end(JSON.stringify({ case: d.node, title: 'At the first step', 'view-text': 'MATCH (n:Step) RETURN n' }));
      if (!(d.values && d.values.amount)) { res.writeHead(422); return res.end('{"error":"the application names no amount"}'); }
      // (its cases graph here the definitions graph itself: the page it opens must exist)
      res.end(JSON.stringify({ case: 'case-1', graph: DATA, release: 'r1' }));
    });
  });
  await new Promise((ok) => srv.listen(0, ok));
  const port = srv.address().port;
  const action = `{:id "start" :title {:en "Start" :ru "Начать" :de "Starten"} :type "Process" :form "case-type"
                   :roles ["advisor"] :requires [:no-gaps :released]} {:id "where-is-it" :title "Where is it" :type "Step"}`;
  const app = await startApp({ config: `:auth {:trust-headers true} :api {:clients {"flow" "tok-f"}} :clients {"flow" {:ticket-key "${KEY}"}}
    :addons {"flow" {:url "http://127.0.0.1:${port}" :edge "http://localhost:${port}" :actions [${action}]}}` });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer tok-f', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  const admin = (op, body) => fetch(app.base + 'api/graph/' + op, { method: 'POST',
    headers: { LORETILE_USER: 'admin@acme.com', LORETILE_ROLES: 'admin', 'content-type': 'application/json', origin: app.base.replace(/\/$/, '') },
    body: JSON.stringify(body) });

  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Processes', ontology: 'ontology' },
    nodes: [{ id: 'Process', title: 'Process', properties: { fields: { 'case-type': { value: 'type-ref' } } } },
            { id: 'doc', type: 'value-type', title: 'Document', properties: { base: 'text', pattern: '^sha256:[0-9a-f]{64}$', upload: true } },
            { id: 'Application', title: 'Application', properties: { fields: { amount: { value: 'integer', min: 1 }, note: { value: 'text' },
              payslip: { value: 'doc' },
              // the engine's own (Flow's state): never in a person's form
              state: { value: 'text', 'written-by': 'flow' } } } },
            { id: 'Step', title: 'Step' },
            { id: 'Collateral', title: 'Collateral', properties: { fields: { kind: { value: 'text', required: true } } } },
            { id: 'Guarantor', title: 'Guarantor' }],
    edges: [{ from: 'Process', relation: 'starts-with', to: 'Step', properties: { label: 'starts with', min: 1 } },
            { from: 'Application', relation: 'pledges', to: 'Collateral', properties: { label: 'pledges', owns: true, max: 2 } },
            { from: 'Application', relation: 'guaranteed-by', to: 'Guarantor', properties: { label: 'guaranteed by', max: 1 } }] })).stored,
    'an ontology: Process, Application (owning its Collateral, naming its Guarantor), Step');
  const pub = await admin('publish', { graph: ONT, version: '1.0.0' });
  check(pub.status === 200, 'the ontology published: ' + pub.status + ' ' + (pub.status === 200 ? '' : await pub.text()));
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Definitions', ontology: ONT },
    nodes: [{ id: 's1', type: 'Step', title: 'S1' },
            { id: 'p1', type: 'Process', title: 'Loan approval', properties: { 'case-type': 'Application' } },
            { id: 'p2', type: 'Process', title: 'Unfinished', properties: { 'case-type': 'Application' } },
            { id: 'g1', type: 'Guarantor', title: 'Bob Guarantee' }],
    edges: [{ from: 'p1', relation: 'starts-with', to: 's1' }] })).stored, 'definitions: p1 starts with s1, p2 with nothing (a gap)');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const open = async (roles) => {
      const page = await browser.newPage();
      page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
      await page.setViewport({ width: 1280, height: 900 });
      await page.setExtraHTTPHeaders({ LORETILE_USER: LOGIN, LORETILE_ROLES: roles });
      await page.goto(app.base, { waitUntil: 'networkidle0' });
      await page.evaluate((d, o) => {
        localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
        localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Definitions" :ontology "${o}"} {:id "${o}" :title "Processes" :ontology "ontology"}]`);
        localStorage.setItem('loretile-graph', `"${d}"`);
      }, DATA, ONT);
      await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      return page;
    };
    const at = async (page, id) => { await page.goto(app.base + '#/c/' + id, { waitUntil: 'networkidle0' }); await sleep(800); };
    const button = (page) => page.$('.panel .addon-action[data-action="start"]');

    let page = await open('advisor');
    await at(page, 'p1');
    check(await page.$('.panel') !== null && await button(page) === null, 'not released yet: no «Начать»');
    page.close();

    const rel = await admin('publish', { graph: DATA });
    check(rel.status === 200, 'the definitions released (r1): ' + rel.status);

    page = await open('Advisor');
    await at(page, 'p1');
    const b = await button(page);
    check(b && (await page.evaluate((e) => e.textContent, b)) === 'Начать' && await b.isVisible(), 'released, no gaps, an advisor: «Начать» on the process, shown though she only views the graph');
    await at(page, 'p2');
    check(await page.$('.panel') !== null && await button(page) === null, 'a process with a gap (it starts with nothing): no «Начать»');
    const clerk = await open('clerk');
    await at(clerk, 'p1');
    check(await clerk.$('.panel') !== null && await button(clerk) === null, 'a person without the role: no «Начать»');
    await clerk.close();
    await page.bringToFront();
    const click = (sel) => page.click(sel);

    // running it: the form of the type its node names, then the edge with a ticket
    await at(page, 'p1');
    await click('.panel .addon-action[data-action="start"]');
    check(await page.waitForSelector('.addon-action-form .fields-form', { timeout: 5000 }).then(() => true, () => false), 'the form opens');
    // a DIALOG over the page (the button stays the one way in): its header names the action and the process
    check(await page.$$eval('.modal .action-dialog[role=dialog]', (ds) => ds.length) === 1
      && /Начать «Loan approval»/.test(await page.$eval('.action-dialog h3', (e) => e.textContent).catch(() => '')),
      'one dialog, «Начать «Loan approval»»: ' + await page.$eval('.action-dialog h3', (e) => e.textContent).catch(() => '(none)'));
    check(await page.$('.panel .addon-action-form') === null, 'nothing unfolds inline under the button');
    const names = await page.$$eval('.addon-action-form .field-name', (es) => es.map((e) => e.dataset.field).join(','));
    check(names === 'amount,note,payslip', 'its fields are Application\'s, but the one the engine writes: ' + names);
    // the edge refuses: its words shown
    await click('.addon-action-send');
    const refused = await page.waitForFunction(() => /names no amount/.test((document.querySelector('.addon-action-error') || {}).textContent || ''), { timeout: 5000 }).then(() => true, () => false);
    check(refused && await page.$('.action-dialog .addon-action-error') !== null, 'the edge\'s refusal in its words, inside the dialog: ' + await page.$eval('.action-dialog', (e) => e.textContent).catch(() => '(none)'));
    await page.waitForSelector('.addon-action-form .field-input[type=number]', { timeout: 5000 });
    // the file field: a file input; a file too large is said in the form, another one uploaded
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'upload-'));
    const big = path.join(dir, 'big.pdf'), slip = path.join(dir, 'payslip 11.pdf');
    fs.writeFileSync(big, 'x'.repeat(2000)); fs.writeFileSync(slip, '%PDF-1.4 a payslip');
    const file = await page.$('.addon-action-form .field-upload input[type=file]');
    check(file !== null, 'the payslip, a document, is a file input');
    await file.uploadFile(big);
    const tooBig = await page.waitForFunction(() => /слишком большой/.test((document.querySelector('.addon-action-form .upload-error') || {}).textContent || ''),
      { timeout: 5000 }).then(() => true, () => false);
    check(tooBig, 'a 413 is said in the form: ' + await page.$eval('.addon-action-form', (e) => e.textContent).catch(() => '(none)'));
    await file.uploadFile(slip);
    const shown = await page.waitForFunction(() => /payslip 11\.pdf/.test((document.querySelector('.addon-action-form .upload-done') || {}).textContent || ''),
      { timeout: 5000 }).then(() => true, () => false);
    check(shown, 'uploaded: its name and size shown: ' + await page.$eval('.addon-action-form .field-upload', (e) => e.textContent).catch(() => '(none)'));
    const up = got.filter((x) => x.url === '/upload').pop() || {};
    const ref = 'sha256:' + crypto.createHash('sha256').update(fs.readFileSync(slip)).digest('hex');
    check(up.ok && up.claims.sub === ADA && up.h && up.h['x-graph'] === DATA && up.h['x-process'] === 'p1' && up.h['x-file-name'] === 'payslip%2011.pdf'
      && up.h['content-type'] === 'application/pdf' && up.h['x-field'] === 'payslip' && up.h.size === fs.statSync(slip).size,
      'the edge got the bytes with a valid ticket, the graph, the node, the field and the name: ' + JSON.stringify(up.h && { graph: up.h['x-graph'], node: up.h['x-process'], name: up.h['x-file-name'], field: up.h['x-field'], size: up.h.size }));
    await page.type('.addon-action-form .field-input[type=number]', '50000');
    await page.$eval('.addon-action-form .field-input[type=number]', (e) => e.blur());
    // a part: its sub-form judged before anything is sent
    await click('.addon-action-form .parts-group[data-relation="pledges"] .part-add'); await sleep(200);
    const posts = got.filter((x) => x.url === '/action').length;
    await click('.addon-action-send'); await sleep(500);
    check(got.filter((x) => x.url === '/action').length === posts && await page.$('.addon-action-form .part-item.has-problem') !== null,
      'a part short of its name and kind: nothing sent, the part marked');
    await page.type('.addon-action-form .part-title', 'Car');
    const kindIn = await page.evaluateHandle(() => { const l = document.querySelector('.addon-action-form .part-item .field-name[data-field="kind"]'); return document.getElementById(l.htmlFor); });
    await kindIn.evaluate((e) => e.focus()); await page.keyboard.type('vehicle'); await page.keyboard.press('Tab'); await sleep(200);
    // a reference: the picker over the graph's guarantors
    await page.$eval('.addon-action-form .refs-group[data-relation="guaranteed-by"] .picker-input', (e) => e.focus());
    await page.keyboard.type('Bob'); await sleep(900); await page.keyboard.press('Enter'); await sleep(300);
    check(/Bob Guarantee/.test(await page.$eval('.addon-action-form .ref-chip', (e) => e.textContent).catch(() => '')), 'the guarantor picked');
    await click('.addon-action-send');
    // done: the dialog closed, the person STAYS where they are; the snackbar says «Дело начато» with «Открыть» — the case's page
    const caseAt = '#/g/' + encodeURIComponent(DATA) + '/case/case-1';
    check(await page.waitForFunction(() => !document.querySelector('.action-dialog') && /Дело начато/.test((document.querySelector('.notice') || {}).textContent || '')
      && (document.querySelector('.notice .notice-act') || {}).textContent === 'Открыть', { timeout: 8000 }).then(() => true, () => false),
      'done: the dialog closed, the snackbar says the case started, with «Открыть»');
    check(!/\/case\//.test(await page.evaluate(() => location.hash)), 'the page stays where it was: ' + await page.evaluate(() => location.hash));
    await click('.notice .notice-act');
    check(await page.waitForFunction((h) => location.hash === h, { timeout: 5000 }, caseAt).then(() => true, () => false), '«Открыть»: the case page: ' + await page.evaluate(() => location.hash));
    const g = got.filter((x) => x.url === '/action').pop() || {};
    check(Array.isArray(g.claims && g.claims.roles) && g.claims.roles.join() === 'Advisor', 'the ticket carries her roles: ' + JSON.stringify(g.claims));
    check(g.ok && g.claims.sub === ADA && g.d.action === 'start' && g.d.node === 'p1' && g.d.graph === DATA && g.d.values.amount === 50000 && g.d.values.payslip === ref,
      'the edge got a valid ticket naming her and {action node graph values}: ' + JSON.stringify(g));
    check(JSON.stringify(g.d.parts) === JSON.stringify([{ type: 'Collateral', title: 'Car', values: { kind: 'vehicle' }, parts: [], links: [], relation: 'pledges' }])
      && JSON.stringify(g.d.links) === JSON.stringify([{ relation: 'guaranteed-by', to: 'g1' }]),
      'beside its values: its parts and its references: ' + JSON.stringify({ parts: g.d.parts, links: g.d.links }));
    // an answer with a view: «where is it» opens its query as a view on the map
    await at(page, 's1');
    await click('.panel .addon-action[data-action="where-is-it"]');
    const viewed = await page.waitForFunction(() => /Where is it/.test((document.querySelector('.notice') || {}).textContent || '')
      && loretile.scene && loretile.scene.on_QMARK_(), { timeout: 5000 }).then(() => true, () => false);
    check(viewed, 'a view-text answer: said, and its query on the map as a view');
  } finally {
    await browser.close();
    await app.stop();
    srv.close();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
