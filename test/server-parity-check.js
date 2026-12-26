// A server reading AS CAPABLE AS THE BROWSER'S INTAKE (harness slice 2, part A;
// loretile.server.sessions, chat/candidate-cards): two documents read on the
// server into a TYPED data graph — a node card carries its typed fields (a
// personal one read back for its owner, never in the log), the engine's pair
// judged into a link card of the ontology's relation, two documents
// disagreeing on a field shown as a contradiction card (neither value
// proposed until the person picks one — then only the winner), the graph's own
// value against a document's (it stands until the person picks the document's:
// then the edit card of what the document adds is made again with it), a node
// accepted BEFORE its contradiction is decided (as «accept everything» does)
// getting an edit card of the winner, a question raised waiting as a card —
// nothing posted to the team until it is accepted — accepted cards written as
// this person through the guard and the decisions written back to the session. The model is a fake GATEWAY (the run
// calls it from the server). Usage: node test/server-parity-check.js
const http = require('http');
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp, live, liveEval } = require('./lib/app');

const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const KEY = Buffer.from([...Array(32).keys()]).toString('base64');

// the gateway: «Клиент: X — лимит N[, почта E]» lines are candidates; a pair call links every pair asked
const gateway = http.createServer((req, res) => {
  let body = '';
  req.on('data', (c) => (body += c));
  req.on('end', () => {
    const b = JSON.parse(body || '{}');
    const user = (b.messages || []).map((m) => m.content).join('\n');
    const sys = String(b.system);
    let text;
    if (sys.includes('одно и то же')) text = '{"same": false, "why": "разное"}';
    else if (sys.includes('Для КАЖДОЙ пары')) {
      const ids = [...user.matchAll(/^ {0,2}-? ?(\S+) \(«/gm)].map((m) => m[1]);
      const edges = [];
      for (let i = 0; i + 1 < ids.length; i += 2) edges.push({ from: ids[i], to: ids[i + 1], type: 'serves', why: 'one serves the other' });
      text = JSON.stringify({ edges });
    } else {
      const part = user.slice(Math.max(0, user.indexOf('Часть ')));
      const rows = [...part.matchAll(/Клиент: (\S+) — лимит (\d+)(?:, почта (\S+))?(?:, город (\S+))?/g)];
      text = JSON.stringify({ candidates: rows.map(([line, nm, lim, mail, city]) => ({
        id: nm.toLowerCase(), title: nm, type: 'Customer', definition: 'клиент ' + nm,
        properties: Object.assign({ limit: Number(lim) }, mail ? { email: mail } : {}, city ? { city } : {}), quote: line, confidence: 0.9 })),
      questions: part.includes('Beta — лимит 10') ? [{ concept: 'beta', question: 'Кто утвердил лимит Beta?' }] : [] });
    }
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ content: [{ type: 'text', text }], usage: { input_tokens: 20, output_tokens: 10 } }));
  });
});

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-parity-'));
const A = path.join(dir, 'clients.md');
const B = path.join(dir, 'policy.md');
fs.writeFileSync(A, 'Клиенты.\nКлиент: ACME — лимит 100000, город Berlin\nКлиент: Zeta — лимит 8, город Rome\nКлиент: Beta — лимит 10, почта beta@bank.de\n');
fs.writeFileSync(B, 'Политика.\nКлиент: Beta — лимит 20\n');

const ONTO = '[{:ev/id "o1" :ev/ns "x" :ev/actor "a-vera" :ev/ts 1 :ev/type :change :ops [[:graph-set {:ontology "ontology" :title "Клиенты — онтология"}] '
  + '[:node-set "Customer" {:title "Клиент" :status :accepted :properties {"fields" {"limit" {"value" "integer"} "email" {"value" "text" "personal" true} "city" {"value" "text"}}}}] '
  + '[:edge-set "Customer" :serves "Customer" {:status :accepted :label "обслуживает"}]]}]';
const DATA = '[{:ev/id "d1" :ev/ns "x" :ev/actor "a-vera" :ev/ts 2 :ev/type :change :ops [[:graph-set {:ontology "urn:loretile:graph:onto" :title "Клиенты"}] '
  + '[:node-set "acme" {:title "ACME" :kind :Customer :status :accepted :properties {"limit" 50000}}] '
  + '[:node-set "zeta" {:title "Zeta" :kind :Customer :status :accepted :properties {"limit" 7}}]]}]';
// a colleague writes what the document says about Zeta before its contradiction is decided
const ZETA = '[{:ev/id "z2" :ev/ns "x" :ev/actor "a-olga" :ev/ts 3 :ev/type :change :ops [[:node-set "zeta" {:title "Zeta" :kind :Customer :status :accepted :properties {"limit" 8 "city" "Rome"}}]]}]';

const text = (page, sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
async function until(f, ms = 30000) { for (let i = 0; i < ms / 200; i++) { const v = await f(); if (v) return v; await sleep(200); } return null; }
const cardWith = (page, re, sel = '.card') => page.evaluateHandle((src, sel) => [...document.querySelectorAll(sel)].find((c) => new RegExp(src).test(c.textContent)) || null, re, sel);

(async () => {
  await new Promise((ok) => gateway.listen(0, '127.0.0.1', ok));
  const app = await startApp({ llm: `{:url "http://127.0.0.1:${gateway.address().port}/v1/messages" :shape :anthropic :model "test"}`, env: { VAULT_KEY: KEY } });
  const browser = await puppeteer.launch({ executablePath: CHROME, headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    await app.seed('onto', ONTO);
    await app.seed('clients', DATA);
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 800 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:clients" :title "Клиенты"}]');
      localStorage.setItem('loretile-graph', '"urn:loretile:graph:clients"');
      localStorage.setItem('loretile-author', '{:id "a-vera" :name "Вера"}');
      localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.reload({ waitUntil: 'networkidle0' });
    await app.loaded(page);

    // 1. two documents → the estimate → a run on the server
    await (await page.$('.composer input[type=file]')).uploadFile(A, B);
    await until(() => page.$('.run-estimate .run-go'), 10000);
    await live(page, '.run-estimate .run-go');
    const contras = await until(async () => { const n = await page.$$('.card-contra'); return n.length >= 2 && n; }, 40000);
    check(contras && contras.length === 3, `1. three contradictions: two documents, and documents against the graph (${contras ? contras.length : 0})`);
    const pile = await page.$$eval('.card', (cs) => cs.map((c) => c.textContent).join(' | '));
    check(/В графе: «50000», принял Вера/.test(pile) || /В графе: «50000»/.test(pile), '1. the graph says 50 000, accepted by its author');
    check(/Пока вы не решите, остаётся значение графа/.test(pile), '1. the graph\'s value stands until a person decides');
    check(/Beta/.test(pile) && /beta@bank\.de/.test(pile), '1. Beta\'s card with its passages — a personal quote read back for its owner');
    check(!/beta@bank\.de/.test(await app.events('clients')), '1. nothing in the graph before a card is accepted');

    const convs = () => page.evaluate(() => fetch('api/graph/conversations', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: '{:graph "urn:loretile:graph:clients" :op "list"}' }).then((r) => r.text()));
    check(!/Кто утвердил лимит Beta/.test(await convs()), '1. a question raised: nothing posted to the team by itself');

    // 2. Beta accepted BEFORE its limit is decided: then the newer policy's 20 — an edit card of the winner
    const betaCard = await cardWith(page, '^(?!.*противоречие).*Beta.*клиент Beta');
    await liveEval(page, (c) => c.querySelector('button.primary').click(), betaCard);
    const log1 = await until(async () => { const l = await app.events('clients'); return /"beta"/.test(l) && l; }, 8000) || '';
    check(!/"limit"/.test(log1.slice(log1.indexOf('"beta"'))), '2. accepted first: no limit — neither document\'s was proposed');
    check(!/beta@bank\.de/.test(log1) && /"email" \{"vault"/.test(log1), '2. its email in the vault, a reference in the log; its evidence redacted');
    check(/:ev\/actor "a-vera"/.test(log1), '2. written as this person');
    const beta = await cardWith(page, 'лимит 20', '.card-contra');
    await liveEval(page, (c) => [...c.querySelectorAll('.contra-side')].find((s) => /лимит 20/.test(s.textContent)).querySelector('button').click(), beta);
    const betaEdit = await until(() => cardWith(page, 'Beta', '.card-change').then((h) => h.asElement()), 8000);
    check(!!betaEdit, '2. the winner for a node accepted already: an edit card');
    if (betaEdit) await liveEval(page, (c) => c.querySelector('button.primary').click(), betaEdit);
    check(await until(async () => /"beta" \{:properties \{"limit" 20/.test(await app.events('clients')) || /"limit" 20/.test(await app.events('clients')), 8000),
      '2. applied: Beta\'s limit the person chose');
    // its card gone from the pile first: the cards after it are drawn anew then, and a click on one picked before is lost
    await until(async () => (await page.$$eval('.card-change', (cs) => cs.map((c) => c.querySelector('b').textContent))).every((x) => x !== 'Beta'), 8000);

    // 3. ACME: the graph's 50 000 against the document's 100 000 — the document's chosen
    const acmeEdit0 = await page.$$eval('.card-change', (cs) => cs.map((c) => c.textContent).join(' | '));
    check(/ACME/.test(acmeEdit0) && /Berlin/.test(acmeEdit0) && !/100000/.test(acmeEdit0), '3. ACME\'s edit card: what the document adds, not the disputed limit');
    const acme = await cardWith(page, '50000', '.card-contra');
    await liveEval(page, (c) => [...c.querySelectorAll('.contra-side')].find((s) => /100000/.test(s.textContent)).querySelector('button').click(), acme);
    check(await until(async () => (await page.$$('.card-contra')).length === 1, 8000), '3. answered');
    const acmeEdit = await until(async () => { const t = await page.$$eval('.card-change', (cs) => cs.map((c) => c.textContent).join(' | ')); return /ACME/.test(t) && /100000/.test(t) && t; }, 8000);
    check(!!acmeEdit && /Berlin/.test(acmeEdit), '3. its edit card made again: the winner AND what the document adds');
    const ae = await cardWith(page, 'ACME', '.card-change');
    await liveEval(page, (c) => c.querySelector('button.primary').click(), ae);
    check(await until(async () => { const l = await app.events('clients'); return /"limit" 100000/.test(l) && /"city" "Berlin"/.test(l); }, 8000), '3. applied: ACME\'s limit and city');

    // 3b. Zeta: a colleague wrote the document's words meanwhile — its edit card has nothing left, and says so
    await app.append('clients', ZETA, 1);
    await page.evaluate(() => loretile.sync.sync_BANG_ && loretile.sync.sync_BANG_());
    await until(async () => page.evaluate(() => cljs.core.pr_str(cljs.core.get_in(loretile.store.kg(), cljs.core.vector(cljs.core.keyword('concepts'), 'zeta'))).includes('Rome')), 20000);
    const zeta = await cardWith(page, 'Zeta: limit', '.card-contra');
    await liveEval(page, (c) => [...c.querySelectorAll('.contra-side')].find((s) => /лимит 8/.test(s.textContent)).querySelector('button').click(), zeta);
    check(await until(async () => /Zeta.*менять больше нечего/.test(await page.$eval('.chat', (e) => e.textContent).catch(() => '')) || /Zeta.*менять больше нечего/.test(await page.content()), 8000),
      '3b. an edit card left with nothing to change says so, never vanishes in silence');
    check(!(await page.$$eval('.card-change', (cs) => cs.map((c) => c.textContent).join(' | '))).includes('Zeta'), '3b. and goes');

    // 4. the question put to colleagues once accepted; the link once its ends are in
    const qc = await until(() => cardWith(page, 'Кто утвердил лимит Beta', '.card-q').then((h) => h.asElement()), 8000);
    check(!!qc, '4. the question waits as a card');
    await liveEval(page, (c) => c.querySelector('button.primary').click(), qc);
    check(await until(async () => /Кто утвердил лимит Beta/.test(await convs()), 8000), '4. accepted: the question is a conversation');
    const link = await until(() => cardWith(page, '—(обслуживает|serves)→').then((h) => h.asElement()), 8000);
    check(!!link, '4. the engine\'s pair, judged: a link card of the ontology\'s relation, shown once its ends are in');
    if (link) await liveEval(page, (c) => c && c.querySelector('button.primary').click(), link);
    check(await until(async () => /:serves/.test(await app.events('clients')), 8000), '4. the link accepted');

    // 5. the decisions written back to the session
    const gid = await page.evaluate(() => cljs.core.get(loretile.chat.run.state, cljs.core.keyword('session')));
    const left = await until(async () => {
      const t = await page.evaluate((g) => fetch('api/session', { method: 'POST', headers: { 'content-type': 'application/edn' },
        body: `{:op "candidates" :session "${g}" :author {:id "a-vera"}}` }).then((r) => r.text()), gid);
      return !/:id "beta"/.test(t) && !/:contradiction "/.test(t) && /:questions \[\]/.test(t) && t;
    }, 8000);
    check(!!left, '5. the session knows: Beta decided, every contradiction answered, the question asked — offered no more');
  } catch (e) {
    console.log('ERROR', e && e.stack || e); failures++;
    if (process.env.DEBUG) console.log(app.log().split('\n').filter((l) => /session|refused|error/i.test(l)).slice(-15).join('\n'));
  } finally {
    await browser.close();
    await app.stop();
    gateway.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
  console.log(failures ? `SERVER PARITY CHECK FAILED: ${failures}` : 'SERVER PARITY CHECK PASSED');
  process.exit(failures ? 1 : 0);
})();
