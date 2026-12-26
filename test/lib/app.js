// The Loretile server for a browser check: the app has no browser-only mode,
// so every check runs it — on a free port, over a fresh SQLite file, with the
// model calls answered by the check itself (the page's fetch of api/llm and
// api/embed is replaced in the check; the gateway url here is never reached).
//
//   const app = await startApp({ shape: 'anthropic' });
//   await app.seed('demo', '[{:ev/id …} …]');   // urn:loretile:graph:demo on the server; a page whose
//   localStorage holds the registry for it (see FIRST) opens it
//   … page.goto(app.base) …
//   await app.stop();
const { spawn, execFileSync } = require('child_process');

const running = new Set();
process.once('exit', () => { for (const p of running) try { p.kill('SIGKILL'); } catch (_) {} });
for (const sig of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.once(sig, () => process.exit(130));
require('./tmp'); // after the line above: the servers stop first, then their folder goes
process.exitCode = 1; // until the check itself says how it ended: one whose events run dry has not passed
const fs = require('fs');
const net = require('net');
const os = require('os');
const path = require('path');

const ROOT = path.resolve(__dirname, '../..');
const dead = (p) => p.exitCode !== null || p.signalCode !== null; // killed (out of memory, a crash) it has no exit code
const { setTimeout } = globalThis; // this file's own waits keep their length (`pressAt` measures by them)
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// CHECK_SLOW=2: a machine about half as fast as the ones the checks' pauses were measured on (GitHub's) —
// every pause and every time limit of the check is that much longer
const SLOW = +process.env.CHECK_SLOW || 1;
if (SLOW > 1) globalThis.setTimeout = Object.assign((f, ms, ...a) => setTimeout(f, ms * SLOW, ...a), setTimeout);

// page.click as a person does it: the button is waited for (3 s), and pressed again when the page drew it
// anew in that very moment — else the slower the machine, the more checks fail for having been too early
{
  const { Frame } = require('puppeteer-core');
  const click = Frame.prototype.click;
  Frame.prototype.click = async function (sel, ...a) {
    await this.waitForSelector(sel, { timeout: 3000 }).then((h) => h && h.dispose(), () => {}); // none: click says so
    for (let i = 0; ; i++) {
      try { return await click.call(this, sel, ...a); } catch (e) { if (i > 4 || !/detached from document/.test(e.message)) throw e; await sleep(50); }
    }
  };
}

const freePort = () => new Promise((ok, no) => {
  const s = net.createServer();
  s.on('error', no);
  s.listen(0, () => { const { port } = s.address(); s.close(() => ok(port)); });
});

// CHECK_SIGNED_IN=<login> (wiki/Sign-In.md § 4): run any check signed in — the
// server trusts the proxy's headers, and every request the check makes (its
// pages', its own fetches) names that person, so per-graph roles apply: what
// the check makes it owns, the demos it reads. The check's own fetches (from
// node: seeding, the operator's deletes) carry the «admin» role too.
const SIGNED_IN = process.env.CHECK_SIGNED_IN || '';
if (SIGNED_IN) {
  // every new page of every context (the module's exports are read-only: its class's prototype is not)
  const { CdpBrowserContext } = require('puppeteer-core');
  const newPage = CdpBrowserContext.prototype.newPage;
  CdpBrowserContext.prototype.newPage = async function (...a) {
    const pg = await newPage.apply(this, a);
    await pg.setExtraHTTPHeaders({ LORETILE_USER: SIGNED_IN });
    return pg;
  };
  const f = globalThis.fetch;
  globalThis.fetch = (url, init = {}) => {
    const h = new Headers(init.headers || {});
    if (/^http:\/\/localhost:\d+\//.test(String(url)) && !h.has('LORETILE_USER')) {
      h.set('LORETILE_USER', SIGNED_IN); h.set('LORETILE_ROLES', 'admin');
    }
    return f(url, { ...init, headers: h });
  };
}

// the server's class path: its sources as they stand — or, in a run of every check, CHECK_SERVER: the
// server that run compiled at its beginning (test/checks.js), its classes and jars and nothing else, as
// in the image. The sources are NOT behind them: Clojure takes whichever file is newer, so a source
// edited during the run, or checked out after the compile, would come in beside the others' classes.
let cp;
const classpath = () => cp || (cp = process.env.CHECK_SERVER ? ['classes', 'lib/*'].map((d) => path.join(process.env.CHECK_SERVER, d)).join(':')
  : `${path.join(ROOT, 'server/src')}:${execFileSync('clojure', ['-Spath'], { cwd: path.join(ROOT, 'server') }).toString().trim()}`);

// graph ids are URNs (schema/graph-id?); a check's short name is put under
// urn:loretile:graph: — 'demo' → urn:loretile:graph:demo
const urn = (id) => (/^urn:/.test(id) ? id : 'urn:loretile:graph:' + id);
// the registry a check puts in localStorage so a fresh page opens graph 'demo'
// (the app gives its first graph an id of its own)
const FIRST = 'urn:loretile:graph:demo';

// every graph operation is a POST whose body names the graph (no id in a URL)
const graphOp = (base, name, body, headers = {}) => fetch(`${base}api/graph/${name}`, {
  method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });
// events are EDN: `mapEdn` is the request map the check wrote ({:after … :events […]}), the graph goes in
const appendEdn = (base, gid, mapEdn) => fetch(`${base}api/graph/append`, {
  method: 'POST', headers: { 'content-type': 'application/edn' }, body: `{:graph "${gid}" ` + mapEdn.trim().slice(1) });

const edn = (v) => (typeof v === 'string' ? JSON.stringify(v) : String(v));

// A graph needs a model before it takes a node: a check's hand-written log of
// topics is written in «Обучение», the Learning model the server always holds
// (kg/demo/build_learning_model.py). `learning(logEdn)`: its first change names
// the model (the server fills in the copy), an old tag becomes its type and a
// topic with none is a Concept. A log that names an ontology is left as it is.
const LEARNING_MODEL = 'urn:loretile:demo:learning-model';
// the checks' course fixtures (test/fixtures/build_sql.py, build_vineyard.py), as a fake add-on seeds them
const SQL = 'urn:loretile:demo:sql', VINEYARD = 'urn:loretile:demo:vineyard';
const TYPES = { fact: 'Fact', definition: 'Concept', procedure: 'Procedure', principle: 'Principle', judgment: 'Judgment' };
// the end of the map that opens at `i` (a «{»), strings skipped
const mapEnd = (s, i) => {
  for (let d = 0, str = false; i < s.length; i++) {
    const c = s[i];
    if (str) { if (c === '\\') i++; else if (c === '"') str = false; }
    else if (c === '"') str = true;
    else if (c === '{' || c === '[') d++;
    else if (c === '}' || c === ']') { d--; if (d === 0) return i; }
  }
  return -1;
};
// a map's top-level keys
const topKeys = (m) => {
  const keys = new Set();
  for (let i = 1, d = 0, str = false; i < m.length - 1; i++) {
    const c = m[i];
    if (str) { if (c === '\\') i++; else if (c === '"') str = false; }
    else if (c === '"') str = true;
    else if ('{[('.includes(c)) d++;
    else if ('}])'.includes(c)) d--;
    else if (d === 0 && c === ':' && /[\s{]/.test(m[i - 1])) keys.add(m.slice(i).match(/^:[\w?-]+/)[0]);
  }
  return keys;
};
const kinded = (log) => {
  let out = log.replace(/:kind :(fact|definition|procedure|principle|judgment)\b/g, (_, k) => ':kind :' + TYPES[k]);
  const re = /\[:node-set\s+"(?:[^"\\]|\\.)*"\s+\{/g;
  let m; const at = [];
  while ((m = re.exec(out))) {
    const open = m.index + m[0].length - 1;
    const close = mapEnd(out, open);
    const ks = topKeys(out.slice(open, close + 1));
    if (ks.has(':title') && !ks.has(':is') && !ks.has(':kind')) at.push(open + 1);
  }
  for (const i of at.reverse()) out = out.slice(0, i) + ':kind :Concept ' + out.slice(i);
  return out;
};
const learning = (log) => (/:ontology /.test(log) ? log
  : kinded(log).replace(':ops [', `:ops [[:graph-set {:ontology "${LEARNING_MODEL}"}] `));

/**
 * opts: shape ('anthropic' | 'openai-compat'), model, embedModel (the browser
 * asks api/embed under this name; none: no vectors), localModel (true: the
 * server's own embedding model), demos (seed the demo graphs at start),
 * nativeTools (false: a model without native tool calls — the assistant
 * asks in its text), config (more EDN merged into the server config), env,
 * llm (an EDN map that replaces the whole [:llm …] section — a real gateway,
 * test/evals/run.js; the page then must not fake api/llm), packages (a FAKE
 * ADD-ON serving GET /packages — [{id, log, filters?, tiles?, requires?}],
 * `packagesFrom` — configured as [:addons <addonName, "flow">] unless the
 * config names :addons itself; the start waits until every one is seeded).
 */
async function startApp(opts = {}) {
  const port = opts.port || await freePort();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-check-'));
  let addon = null;
  // demos on, the checks' course graphs too (no longer shipped, 2026-12-24): the SQL
  // and vineyard fixtures, served by a fake add-on as urn:loretile:demo:sql / :vineyard
  // — read-only like a shipped demo (`fixtures: false`: none; none beside a check's own add-on)
  if (opts.demos && opts.fixtures !== false && !opts.packages && !/:addons /.test(opts.config || '')) {
    const loc = (opts.env || {}).APP_DEMOS_LOCALE || (/:demos-locale "(\w+)"/.exec(opts.config || '') || [])[1] || 'ru';
    const fx = packagesFrom(path.join(ROOT, 'test/fixtures'), [[SQL, 'sql'], [VINEYARD, 'vineyard']], loc);
    opts = { ...opts, packages: fx, addonName: 'fixtures' };
  }
  if (opts.packages) {
    const crypto = require('crypto');
    const body = JSON.stringify({ packages: opts.packages.map((p) => ({ version: '1', ...p, sha256: crypto.createHash('sha256').update(p.log, 'utf8').digest('hex') })) });
    addon = require('http').createServer((req, res) => {
      if (req.url.startsWith('/packages')) { res.writeHead(200, { 'content-type': 'application/json' }); res.end(body); }
      // the fixtures' add-on answers the core's other questions with nothing
      else if (opts.addonName === 'fixtures' && /^\/(problems|actions)/.test(req.url)) { res.writeHead(200, { 'content-type': 'application/json' }); res.end('[]'); }
      else { res.writeHead(404); res.end(); }
    });
    const aport = await freePort();
    await new Promise((ok) => addon.listen(aport, '127.0.0.1', ok));
    addon.unref();
    if (!/:addons /.test(opts.config || '')) opts = { ...opts, config: `${opts.config || ''} :addons {"${opts.addonName || 'flow'}" {:url "http://127.0.0.1:${aport}"${opts.addonName === 'fixtures' ? '' : ' :pack "urn:loretile:pack:flow"'}}}` };
    opts.addonUrl = `http://127.0.0.1:${aport}`;
  }
  const llm = [`:url "http://127.0.0.1:9/never"`, `:shape :${opts.shape || 'anthropic'}`, `:model ${edn(opts.model || 'test')}`];
  if (opts.embedModel) llm.push(`:embed-url "http://127.0.0.1:9/never"`, `:embed-model ${edn(opts.embedModel)}`);
  if (opts.nativeTools === false) llm.push(":native-tools false");
  fs.writeFileSync(path.join(dir, 'config.edn'),
    `{:server {:port ${port}} :app {:demos ${opts.demos ? 'true' : 'false'}} :llm ${opts.llm || `{${llm.join(' ')}}`} ${opts.config || ''}`
    + `${SIGNED_IN && !/:auth /.test(opts.config || '') ? ' :auth {:trust-headers true}' : ''}}`);
  let log = '';
  let proc;
  const boot = async () => {
  proc = spawn('java', ['--enable-native-access=ALL-UNNAMED', '-cp', classpath(),
                              'clojure.main', '-m', 'loretile.server.main'], {
    env: { ...process.env, LORETILE_CONFIG: 'file://' + path.join(dir, 'config.edn'),
           SERVER_PUBLIC_DIR: path.join(ROOT, 'public'), GRAPHS_URL: 'sqlite://' + path.join(dir, 'loretile.sqlite3'),
           EMBED_LOCAL_MODEL: opts.localModel ? 'Xenova/paraphrase-multilingual-MiniLM-L12-v2' : '',
           ...(opts.env || {}) },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  // a check that crashes or is interrupted never reaches app.stop(): its server
  // went on running, a port and half a GB each — stopped when the check exits
  const p = proc;
  running.add(p); p.once('exit', () => running.delete(p));
  p.stdout.on('data', (d) => { log += d; });
  p.stderr.on('data', (d) => { log += d; });
  for (let i = 0; ; i++) {
    if (await fetch(base + 'api/health').then((r) => r.ok, () => false)) break;
    if (i > 480 || dead(p)) throw new Error('the server did not start:\n' + log);
    await sleep(250);
  }
  };
  const base = `http://localhost:${port}/`;
  await boot();
  // the add-on's packages: seeded by the server in the background, soon after start
  for (let i = 0; opts.packages; i++) {
    // as an admin: signed in, a list for nobody names nothing (headers a server not signed in ignores)
    const listed = await fetch(base + 'api/graphs', { headers: { LORETILE_USER: 'a-check', LORETILE_ROLES: 'admin' } }).then((r) => r.text(), () => '');
    // (or the server says it seeded it: a list under OIDC names nothing for a request without a session)
    if (opts.packages.every((p) => listed.includes(`"${p.id}"`) || new RegExp(`package ${p.id} \\S+ seeded`).test(log))) break;
    if (i > 120) throw new Error('the add-on\'s packages were not seeded:\n' + log);
    await sleep(250);
  }
  const app = {
    base, port, dir,
    log: () => log,
    /** the server process (a check freezes it with SIGSTOP, thaws it with SIGCONT) */
    proc: () => proc,
    /** the server stopped — down, its database kept (`up` starts it again) */
    async down() { if (!dead(proc)) { proc.kill(); await new Promise((ok) => proc.once('exit', ok)); } },
    /** the server started again over the same database, on the same port */
    up: boot,
    /** a graph on the server: its log (an EDN vector, as a string), posted as one batch */
    async seed(gid, logEdn) {
      gid = urn(gid);
      const r = await fetch(`${base}api/graph/append`, {
        // signed in, a seed is an import: its events keep their own authors
        method: 'POST', headers: { 'content-type': 'application/edn' }, body: `{:graph "${gid}" :after 0${SIGNED_IN ? ' :create true' : ''} :events ${learning(logEdn)}}`,
      });
      const text = await r.text();
      if (!r.ok || /:error/.test(text)) throw new Error(`seeding ${gid} failed: ${r.status} ${text.slice(0, 400)}`);
      return text;
    },
    /** wait until the page has the open graph from the server (store/loading? — a dev build) */
    loaded: (page, timeout = 30000) => page.waitForFunction(
      () => window.loretile && loretile.store && !loretile.store.loading_QMARK_(), { timeout, polling: 100 }),
    /** the server's log of a graph, as EDN text */
    events: (gid) => graphOp(base, 'events', { graph: urn(gid) }).then((r) => r.text()),
    /** POST api/graph/<name> with a JSON body naming the graph — no id in a URL */
    op: (name, body) => graphOp(base, name, body),
    /** events (an EDN vector, as a string) appended to graph `gid` after batch `after` (a new topic a Concept) */
    append: (gid, eventsEdn, after = 0) => appendEdn(base, urn(gid), `{:after ${after} :events ${kinded(eventsEdn)}}`),
    addonUrl: opts.addonUrl,
    async stop() {
      if (addon) addon.close();
      if (!dead(proc)) { proc.kill(); await new Promise((ok) => proc.once('exit', ok)); }
      fs.rmSync(dir, { recursive: true, force: true });
    },
  };
  return app;
}

// a demo log from kg/demo (or a fixture from test/fixtures: sql.ru, vineyard.ru …)
// as an EDN vector string (what app.seed takes)
const demoLog = (name) => '[' + fs.readFileSync(path.join(ROOT, fs.existsSync(path.join(ROOT, 'test/fixtures', name + '.edn')) ? 'test/fixtures' : 'kg/demo', name + '.edn'), 'utf8')
  .split('\n').filter((l) => l.trim() && !l.startsWith(';')).join('\n') + ']';

/**
 * An add-on's packages from its files, as the core seeds its own demos:
 * `<dir>/<base>.<locale>.edn`, beside it `<base>.filters.edn` / `.tiles.edn`
 * when there; `entries` [[id, base, requires?] …], dependencies first.
 */
const packagesFrom = (dir, entries, locale = 'ru') => entries.map(([id, base, requires]) => {
  const opt = (f) => (fs.existsSync(path.join(dir, f)) ? fs.readFileSync(path.join(dir, f), 'utf8') : undefined);
  return { id, log: fs.readFileSync(path.join(dir, `${base}.${locale}.edn`), 'utf8'), filters: opt(base + '.filters.edn'), tiles: opt(base + '.tiles.edn'), requires: requires || [] };
});

// A button that decides something for good takes no press made within 0.5 s of any press on the page, or
// of its own coming (loretile.final). `rested`: until every one on the page takes a press again;
// `live`: a click on such a button then; `liveEval`: page.evaluate then, for a click made in the page.
const rested = (page) => page.waitForFunction(() => cljs.core.deref(loretile.final$.resting) === null && !document.querySelector('[aria-disabled="true"]'), { timeout: 15000 });
const live = async (page, sel) => { await page.waitForSelector(sel, { timeout: 15000 }); await rested(page); return page.click(sel); };
const liveEval = async (page, f, ...args) => { await rested(page); return page.evaluate(f, ...args); };
// every such button `sel` names, one after another (one that stays, a refused card's, is passed by)
const liveAll = async (page, sel) => {
  for (let i = 0, n; i < (n = (await page.$$(sel)).length);) {
    await liveEval(page, (s, i) => { const b = document.querySelectorAll(s)[i]; if (b) b.click(); }, sel, i);
    await sleep(300);
    if ((await page.$$(sel)).length >= n) i++;
  }
};

/**
 * A press made AT `at` — ms of the page's performance.now; left out: now — on a
 * spot {x, y} (held `hold` ms; by touch where the page has it) or of a key
 * ('Enter'). The event itself carries that time, however late a busy machine
 * sends or handles it: a check of a pace measures the pace, not the machine
 * (4 s behind at most, for the page takes one of more than 5 s ago for a new
 * one). → when it was made.
 */
const pressAt = async (page, where, { at, hold = 80 } = {}) => {
  const cdp = await page.createCDPSession();
  const { origin, now } = await page.evaluate(() => ({ origin: performance.timeOrigin, now: performance.now() }));
  at = Math.max(at === undefined ? now : at, now - 4000);
  const send = (what, ms, args) => cdp.send('Input.' + what, { ...args, timestamp: (origin + at + ms) / 1000 });
  await sleep(Math.max(0, at - now));
  if (typeof where === 'string') {
    const key = { key: where, code: where, windowsVirtualKeyCode: 13 };
    await send('dispatchKeyEvent', 0, { type: 'keyDown', text: '\r', ...key }); await send('dispatchKeyEvent', 20, { type: 'keyUp', ...key });
    await cdp.detach(); return at;
  }
  const spot = { x: where.x, y: where.y };
  if (page.viewport().hasTouch) {
    await send('dispatchTouchEvent', 0, { type: 'touchStart', touchPoints: [spot] }); await sleep(hold);
    await send('dispatchTouchEvent', hold, { type: 'touchEnd', touchPoints: [] });
  } else {
    const left = { ...spot, button: 'left', clickCount: 1 };
    await send('dispatchMouseEvent', 0, { type: 'mouseMoved', ...spot });
    await send('dispatchMouseEvent', 0, { type: 'mousePressed', ...left }); await sleep(hold);
    await send('dispatchMouseEvent', hold, { type: 'mouseReleased', ...left });
  }
  await cdp.detach();
  return at;
};

module.exports = { startApp, freePort, classpath, pressAt, rested, live, liveEval, liveAll, packagesFrom, demoLog, urn, FIRST, graphOp, appendEdn, learning, kinded, LEARNING_MODEL, SQL, VINEYARD };
