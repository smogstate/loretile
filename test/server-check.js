// The Loretile server (server/) in front of the RELEASE bundle (`make release`
// first): a fake gateway that accepts only its second token, the server with a
// token provider file and env overrides, the app in backend mode, and the
// server-kept graphs API (list, load after a seq, store with resends skipped),
// and the server's projection (wiki/Graph-Store.md milestone 4): a demo log
// judged and projected — structure counts equal the fold's, ETag/304, node
// detail, FTS, a cycle refused with nothing stored, the changes after an
// edit, embeddings under a daily cap that fails closed, a restart with no
// rebuild, a lost projection rebuilt.
// Usage: node test/server-check.js
require('./lib/tmp');
const { spawn, execFileSync } = require('child_process');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { freePort, classpath } = require('./lib/app');

const ROOT = path.resolve(__dirname, '..');
const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const fail = (m) => { console.error('FAIL ' + m); failures++; };

(async () => {
  const PORT = await freePort(), GW = await freePort();   // GW: the fake gateway's
  const seen = [];
  const embedded = []; // every input the fake /embeddings received
  const embeddedAt = new Map(); // input → when it arrived
  // a fake vector: letter counts folded into 16 dimensions
  const vec = (t) => { const v = new Array(16).fill(0); for (const ch of t.toLowerCase()) v[ch.codePointAt(0) % 16]++; return v; };
  const gateway = http.createServer((req, res) => {
    let body = '';
    req.on('data', (c) => (body += c));
    req.on('end', () => {
      seen.push({ url: req.url, auth: req.headers.authorization, body });
      const ok = req.headers.authorization === 'Bearer tok-2';
      res.writeHead(ok ? 200 : 401, { 'content-type': 'application/json' });
      if (ok && req.url === '/v1/embeddings') {
        const input = JSON.parse(body).input;
        embedded.push(...input);
        for (const t of input) embeddedAt.set(t, Date.now());
        return res.end(JSON.stringify({ data: input.map((t, i) => ({ index: i, embedding: vec(t) })) }));
      }
      res.end(JSON.stringify({ choices: [{ message: { content: 'ok' } }], usage: { total_tokens: 3 } }));
    });
  }).listen(GW);

  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-server-'));
  // the event store and the projection: one SQLite file, read here with Python's sqlite3
  const DB = path.join(dir, 'loretile.sqlite3');
  const sql = (q) => JSON.parse(execFileSync('python3', ['-c',
    'import json,sqlite3,sys; c=sqlite3.connect(sys.argv[1]); r=c.execute(sys.argv[2]).fetchall(); c.commit(); print(json.dumps(r))', DB, q]).toString());
  fs.writeFileSync(path.join(dir, 'token.clj'),
    '(def n (atom 0))\n(fn [] {:token (str "tok-" (swap! n inc)) :expires-in-ms 600000})\n');
  fs.writeFileSync(path.join(dir, 'config.edn'),
    `{:server {:port ${PORT}} :app {:demos false} :llm {:url "http://127.0.0.1:${GW}/v1/chat" :model "from-file"` +
    ` :token-provider-file "${path.join(dir, 'token.clj')}"} :api {:token "api-tok"}}`);

  // from the sources the classpath is relative to server/ (src, ../src), so java runs there
  const SERVER = path.join(ROOT, 'server');
  const cp = classpath();
  // every server it starts is stopped when the check exits — a crash left one
  // holding port 8297 with its database, and the next run talked to it (2026-12-02)
  const started = new Set();
  process.once('exit', () => { for (const c of started) try { c.kill('SIGKILL'); } catch (_) {} });
  for (const sig of ['SIGINT', 'SIGTERM']) process.once(sig, () => process.exit(130));
  const java = (args, opts) => { const c = spawn('java', ['--enable-native-access=ALL-UNNAMED', '-cp', cp, ...args], { cwd: SERVER, ...opts }); started.add(c); return c; };
  const CAP = 2000; // tokens a day: the SQL demo's texts (≈1 400) fit, a second demo's do not
  let log = '';
  const start = () => {
    const p = java(['clojure.main', '-m', 'loretile.server.main'], {
      env: { ...process.env, LORETILE_CONFIG: 'file://' + path.join(dir, 'config.edn'),
             LLM_MODEL: 'from-env', SERVER_PUBLIC_DIR: path.join(ROOT, 'public'),
             GRAPHS_URL: 'sqlite://' + DB,
             LLM_EMBED_URL: `http://127.0.0.1:${GW}/v1/embeddings`, LLM_EMBED_MODEL: 'fake-emb',
             LLM_EMBED_DAILY_TOKENS: String(CAP) },
      stdio: ['ignore', 'inherit', 'pipe'],
    });
    p.stderr.on('data', (d) => { log += d; process.stderr.write(d); });
    return p;
  };
  const healthy = async () => {
    for (let i = 0; i < 240; i++) {
      if (await fetch(`http://localhost:${PORT}/api/health`).then((r) => r.ok, () => false)) return;
      await sleep(500);
    }
    throw new Error('the server did not start');
  };
  let server = start();

  const browser = await puppeteer.launch({ executablePath: CHROME, headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    await healthy();
    const page = await browser.newPage();
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.message));
    await page.evaluateOnNewDocument(() => {
      window.requestAnimationFrame = (cb) => setTimeout(() => cb(performance.now()), 16);
      localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.goto(`http://localhost:${PORT}/#/settings`, { waitUntil: 'networkidle2', timeout: 30000 });
    await page.waitForSelector('.settings-page', { timeout: 15000 });

    const meta = await page.$eval('meta[name=loretile-backend]', (m) => m.content).catch(() => null);
    if (!meta || !meta.includes('"from-env"')) fail('backend meta missing or env override not applied: ' + meta);
    const s = await page.evaluate(() => ({
      text: document.querySelector('.settings-page').innerText,
      keyInputs: document.querySelectorAll('.settings-page input[type=password]').length,
    }));
    if (s.keyInputs) fail('the key field is rendered in backend mode');
    if (!s.text.includes('from-env')) fail('the settings do not name the model');

    const reply = await page.evaluate(() =>
      fetch('api/llm', { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{"model":"from-env"}' })
        .then((r) => r.status));
    if (reply !== 200) fail('api/llm answered ' + reply);
    const chat = seen.filter((x) => x.url === '/v1/chat');
    // the first call to the gateway — an embedding of the Learning model every server
    // holds, or this chat — carries tok-1, is refused, and the token is refreshed once
    const auths = seen.map((x) => x.auth);
    if (auths[0] !== 'Bearer tok-1' || auths.slice(1).some((a) => a !== 'Bearer tok-2') || !chat.length || chat[chat.length - 1].auth !== 'Bearer tok-2')
      fail('token refresh on 401: ' + JSON.stringify(auths));
    if (errors.length) fail('page errors: ' + errors.join('; '));

    // graphs kept by the server (wiki/Graph-Sync.md): list, load, store
    if (!meta.includes(':graphs? true')) fail('the backend meta does not say graphs are kept: ' + meta);
    // no id in a URL: every graph operation is a POST whose body names the graph
    const answer = async (r) => ({ status: r.status, etag: r.headers.get('etag'), type: r.headers.get('content-type'), text: await r.text() });
    const list = () => fetch(`http://localhost:${PORT}/api/graphs`).then(answer);
    const op = (name, body, headers = {}) => fetch(`http://localhost:${PORT}/api/graph/${name}`,
      { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) }).then(answer);
    // events are EDN: the graph goes into the map the check wrote
    const post = (id, body) => fetch(`http://localhost:${PORT}/api/graph/append`,
      { method: 'POST', headers: { 'content-type': 'application/edn' }, body: `{:graph "${id}" ` + body.slice(1) }).then(answer);
    let r = await list();
    // every server holds «Обучение», the Learning model, and nothing else to begin with
    // an empty store holds what is always seeded: the Learning model and the shipped pack Core — by id, keys in any order (no add-on: nothing of Flow's)
    const ids = [...r.text.matchAll(/:id "([^"]+)"/g)].map((m) => m[1]).sort();
    if (r.status !== 200 || JSON.stringify(ids) !== JSON.stringify(['urn:loretile:demo:learning-model', 'urn:loretile:pack:core']))
      fail('an empty store lists only the Learning model and the Core pack: ' + r.status + ' ' + r.text);
    const ev = (id, ts, ops) => `{:ev/id "${id}" :ev/ns "urn:test:g-1" :ev/actor "a" :ev/ts ${ts} :ev/type :change :ops ${ops}}`;
    r = await post('urn:test:g-1', `{:after 0 :events [${ev('e1', 1, '[[:graph-set {:title "Магазин"}]]')} ${ev('e2', 2, '[[:node-set "x" {:title "Икс" :kind :Concept}]]')}]}`);
    if (!/:seq 1/.test(r.text) || !/:stored 2/.test(r.text) || !/:events \[\]/.test(r.text)) fail('a first batch is stored as seq 1: ' + r.text);
    r = await post('urn:test:g-1', `{:after 1 :events [${ev('e2', 2, '[[:node-set "x" {:title "Икс" :kind :Concept}]]')}]}`);
    if (!/:seq 1/.test(r.text) || !/:stored 0/.test(r.text)) fail('a resent event is skipped, no new batch: ' + r.text);
    // a second browser, behind, sends its own and gets the first one's
    r = await post('urn:test:g-1', `{:after 0 :events [${ev('b1', 3, '[[:node-set "y" {:title "Игрек" :kind :Concept}]]')}]}`);
    if (!/:seq 2/.test(r.text) || !/"e1"/.test(r.text) || !/"e2"/.test(r.text) || /"b1"/.test(r.text))
      fail('a second client gets what it lacked, not its own: ' + r.text);
    r = await op('events', { graph: 'urn:test:g-1', after: 1 });
    if (!/:seq 2/.test(r.text) || !/"b1"/.test(r.text) || /"e1"/.test(r.text)) fail('load after a seq returns only later batches: ' + r.text);
    r = await op('events', { graph: 'urn:test:g-1' });
    if (!/"e1"/.test(r.text) || !/"b1"/.test(r.text)) fail('load without after returns the whole graph: ' + r.text);
    r = await list();
    if (!/:id "urn:test:g-1"/.test(r.text) || !/:title "Магазин"/.test(r.text) || !/:events 3/.test(r.text)) fail('the list names the graph, its title and size: ' + r.text);
    r = await op('events', { graph: '../etc' });
    if (r.status !== 400 && r.status !== 404) fail('a bad graph id is refused: ' + r.status);
    if (JSON.stringify(sql("SELECT batch FROM events WHERE graph='urn:test:g-1' ORDER BY batch")) !== '[[1],[2]]') fail('batches are rows of the events table');

    // --- the projection: a demo log judged, projected, read back ---------------------
    const demo = fs.readFileSync(path.join(ROOT, 'test/fixtures/sql.ru.edn'), 'utf8');
    const nDemo = (demo.match(/^\{:ev\/id /gm) || []).length;
    r = await post('urn:test:sql', `{:after 0 :events [\n${demo}\n]}`);
    if (r.status !== 200 || !r.text.includes(`:stored ${nDemo}`) || !r.text.includes(`:head ${nDemo}`)) fail(`the demo log is stored, head ${nDemo}: ` + r.status + ' ' + r.text.slice(0, 300));
    // the oracle: the fold's own structure of the same log, on the JVM
    const expected = JSON.parse(execFileSync('java', ['--enable-native-access=ALL-UNNAMED', '-cp', cp, 'clojure.main', '-e',
      `(require '[loretile.fold :as f] '[loretile.graph-store :as gs] '[clojure.edn :as edn])
       (let [kg (f/kg (edn/read-string (str "[" (slurp "../test/fixtures/sql.ru.edn") "]")))
             s (gs/kg-structure kg)]
         (println (str "[" (count (:nodes s)) "," (+ (count (:edges s)) (count (:object-links kg))) "]")))`],
      { cwd: SERVER, stdio: ['ignore', 'pipe', 'ignore'] }).toString().trim().split('\n').pop());
    let st = await op('structure', { graph: 'urn:test:sql' });
    const S = JSON.parse(st.text);
    if (st.status !== 200 || !/json/.test(st.type)) fail('structure is JSON: ' + st.status + ' ' + st.type);
    if (S.nodes.length !== expected[0] || S.edges.length !== expected[1]) fail(`structure counts ${S.nodes.length}/${S.edges.length}, the fold's ${expected}`);
    if (st.etag !== `"${nDemo}"`) fail('the structure ETag is the head: ' + st.etag);
    r = await op('structure', { graph: 'urn:test:sql' }, { 'If-None-Match': st.etag });
    if (r.status !== 304) fail('If-None-Match with the head answers 304: ' + r.status);
    // a FIXED link, never «the first» the answer lists: what follows (a search by meaning
    // on the fake 16-bucket vectors after the definition is replaced) holds for this
    // topic's words; it held for the first listed only while SQLite happened to list it first
    const [from, , to] = S.edges.find((e) => e[0] === 'select' && e[1] === 'requires');
    r = await op('node', { graph: 'urn:test:sql', id: from });
    const N = r.status === 200 && JSON.parse(r.text);
    if (!N || N.node[0] !== 'concepts' || !N.out.some((d) => JSON.parse(d).to === to)) fail('node detail with its edges: ' + r.status + ' ' + r.text.slice(0, 300));
    if ((await op('node', { graph: 'urn:test:sql', id: 'no-such-node' })).status !== 404) fail('an unknown node is 404');
    const word = JSON.parse(N.node[1]).definition.split(/[^\p{L}]+/u).sort((a, b) => b.length - a.length)[0];
    r = await op('search', { graph: 'urn:test:sql', q: word });
    if (r.status !== 200 || !JSON.parse(r.text).some((h) => h[0] === from)) fail(`FTS finds "${word}" in ${from}'s definition: ` + r.text.slice(0, 300));
    // a cycle: the reverse of a requires edge — refused, nothing stored
    const ev2 = (id, ops) => `{:ev/id "${id}" :ev/ns "urn:test:sql" :ev/actor "a" :ev/ts 9 :ev/type :change :ops ${ops}}`;
    r = await post('urn:test:sql', `{:after 1 :events [${ev2('x-ok', `[[:node-set "${from}" {:title "Пропадёт"}]]`)} ${ev2('x-cycle', `[[:edge-set "${to}" :requires "${from}" {}]]`)}]}`);
    if (r.status !== 422 || !r.text.includes(':error') || !r.text.includes('"x-cycle"')) fail('a cycle is refused with 422 naming the event: ' + r.status + ' ' + r.text);
    if (sql("SELECT batch FROM events WHERE graph='urn:test:sql' AND batch=2").length) fail('a refused batch stores no events');
    if ((await op('structure', { graph: 'urn:test:sql' })).etag !== `"${nDemo}"`) fail('a refused batch moves no head');
    r = await op('search', { graph: 'urn:test:sql', q: 'Пропадёт' });
    if (JSON.parse(r.text).some((h) => h[2] === 'Пропадёт')) fail('a refused batch projects nothing: ' + r.text);
    // an edit → changes since the head before it
    r = await post('urn:test:sql', `{:after 1 :events [${ev2('x-edit', `[[:node-set "${from}" {:definition "Совершенно новое определение"}]]`)}]}`);
    if (r.status !== 200 || !r.text.includes(`:head ${nDemo + 1}`)) fail('an edit is stored: ' + r.text.slice(0, 200));
    r = await fetch(`http://localhost:${PORT}/api/changes`, { method: 'POST', headers: { authorization: 'Bearer api-tok', 'content-type': 'application/json' }, body: JSON.stringify({ graph: 'urn:test:sql', since: nDemo }) }).then(answer);
    const C = JSON.parse(r.text);
    const rows = C.nodes.filter((n) => n.id === from);
    if (C.head !== nDemo + 1 || rows.length !== 1 || !/Совершенно новое/.test(rows[0].definition))
      fail('changes: the edited node as it stands now: ' + r.text);
    if (!JSON.parse((await op('search', { graph: 'urn:test:sql', q: 'совершенно' })).text).some((h) => h[0] === from)) fail('FTS finds the edited definition');

    // --- embeddings under the daily cap -------------------------------------------------
    await sleep(11000); // two embedder rounds: every pending text so far
    // an edit's new text is embedded right after its commit (the POST nudges the
    // embedder), not at the next 5 s round: three edits, each within 1 s — by
    // the round alone that would be chance (< 1 %)
    // (a graph of its own: the demo's head and texts stay what the steps below expect)
    const arrived = (text) => [...embeddedAt.keys()].find((k) => k.includes(text));
    for (let i = 1; i <= 3; i++) {
      const text = `Свежий текст ${i}`, t0 = Date.now();
      r = await post('urn:test:fresh', `{:after ${i - 1} :events [{:ev/id "f-${i}" :ev/ns "urn:test:fresh" :ev/actor "a" :ev/ts 9 :ev/type :change :ops [[:node-set "n-${i}" {:title "${text}" :kind :Concept}]]}]}`);
      for (let k = 0; k < 30 && !arrived(text); k++) await sleep(100);
      const ms = arrived(text) ? embeddedAt.get(arrived(text)) - t0 : null;
      if (r.status !== 200 || ms === null || ms > 1000) fail(`an edit's new text is embedded right after its commit (edit ${i}: ${ms === null ? 'not within 3 s' : ms + ' ms'})`);
    }
    const sqlTexts = embedded.length;
    if (sqlTexts < 43) fail('the embedder embeds the demo\'s texts: ' + sqlTexts);
    r = await op('search', { graph: 'urn:test:sql', q: word });
    if (!embedded.includes(word) || !JSON.parse(r.text).some((h) => h[0] === from)) fail('search embeds the query and still finds the node: ' + r.text.slice(0, 200));
    for (const mode of ['verbatim', 'semantic', 'hybrid']) {
      const m = await op('search', { graph: 'urn:test:sql', q: word, mode });
      if (m.status !== 200 || !Array.isArray(JSON.parse(m.text))) fail(`search mode ${mode} answers: ` + m.text.slice(0, 120));
    }
    const vineyard = fs.readFileSync(path.join(ROOT, 'test/fixtures/vineyard.ru.edn'), 'utf8');
    r = await post('urn:test:vineyard', `{:after 0 :events [\n${vineyard}\n]}`);
    if (r.status !== 200) fail('a second demo is stored: ' + r.text.slice(0, 200));
    await sleep(11000); // two embedder rounds
    const tokens = embedded.reduce((n, t) => n + Math.ceil(t.length / 4), 0);
    // the query was embedded before the snapshot and is cached: asked again it costs nothing
    if (embedded.length !== sqlTexts || tokens > CAP) fail(`past the cap nothing is embedded (and a repeated query is not embedded again): ${embedded.length} texts, ${tokens} tokens; after the snapshot: ${JSON.stringify(embedded.slice(sqlTexts).map((t) => t.slice(0, 50)))}`);
    if (!log.includes('embedding cap reached')) fail('the cap is logged');

    // --- a restart: no rebuild, the same head; a lost projection is rebuilt ---------------
    const restart = async () => { server.kill(); await new Promise((ok) => server.once('exit', ok)); log = ''; server = start(); await healthy(); };
    const before = (await op('structure', { graph: 'urn:test:sql' })).text;
    await restart();
    st = await op('structure', { graph: 'urn:test:sql' });
    if (st.etag !== `"${nDemo + 1}"` || st.text !== before) fail('after a restart the same head and structure: ' + st.etag);
    if (/rebuilt/.test(log)) fail('a restart rebuilds nothing: ' + log);
    server.kill(); await new Promise((ok) => server.once('exit', ok));
    // the projection lost (its head gone), the events kept: rebuilt from them
    sql("DELETE FROM heads");
    log = ''; server = start(); await healthy();
    st = await op('structure', { graph: 'urn:test:sql' });
    if (st.etag !== `"${nDemo + 1}"` || st.text !== before || !/projection of urn:test:sql rebuilt/.test(log)) fail('a lost projection is rebuilt from the events: ' + st.etag + ' ' + log);
  } finally {
    await browser.close();
    server.kill();
    gateway.close();
  }
  if (!failures) console.log('server check OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { fail(e.message); process.exit(1); });
