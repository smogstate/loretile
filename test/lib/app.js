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
const fs = require('fs');
const net = require('net');
const os = require('os');
const path = require('path');

const ROOT = path.resolve(__dirname, '../..');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const freePort = () => new Promise((ok, no) => {
  const s = net.createServer();
  s.on('error', no);
  s.listen(0, () => { const { port } = s.address(); s.close(() => ok(port)); });
});

let classpath;
const cp = () => classpath || (classpath = execFileSync('clojure', ['-Spath'], {
  cwd: path.join(ROOT, 'server'),
  env: { ...process.env, CLJ_CONFIG: fs.mkdtempSync(path.join(os.tmpdir(), 'cljcfg-')) },
}).toString().trim());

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

/**
 * opts: shape ('anthropic' | 'openai-compat'), model, embedModel (the browser
 * asks api/embed under this name; none: no vectors), localModel (true: the
 * server's own embedding model), demos (seed the demo graphs at start),
 * nativeTools (false: a model without native tool calls — the assistant
 * asks in its text), config (more EDN merged into the server config), env.
 */
async function startApp(opts = {}) {
  const port = opts.port || await freePort();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-check-'));
  const llm = [`:url "http://127.0.0.1:9/never"`, `:shape :${opts.shape || 'anthropic'}`, `:model ${edn(opts.model || 'test')}`];
  if (opts.embedModel) llm.push(`:embed-url "http://127.0.0.1:9/never"`, `:embed-model ${edn(opts.embedModel)}`);
  if (opts.nativeTools === false) llm.push(":native-tools false");
  fs.writeFileSync(path.join(dir, 'config.edn'),
    `{:server {:port ${port}} :app {:demos ${opts.demos ? 'true' : 'false'}} :llm {${llm.join(' ')}} ${opts.config || ''}}`);
  let log = '';
  let proc;
  const boot = async () => {
  proc = spawn('java', ['--enable-native-access=ALL-UNNAMED', '-cp', `${path.join(ROOT, 'server/src')}:${cp()}`,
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
    if (i > 240 || p.exitCode !== null) throw new Error('the server did not start:\n' + log);
    await sleep(250);
  }
  };
  const base = `http://localhost:${port}/`;
  await boot();
  const app = {
    base, port, dir,
    log: () => log,
    /** the server process (a check freezes it with SIGSTOP, thaws it with SIGCONT) */
    proc: () => proc,
    /** the server stopped — down, its database kept (`up` starts it again) */
    async down() { if (proc.exitCode === null) { proc.kill(); await new Promise((ok) => proc.once('exit', ok)); } },
    /** the server started again over the same database, on the same port */
    up: boot,
    /** a graph on the server: its log (an EDN vector, as a string), posted as one batch */
    async seed(gid, logEdn) {
      gid = urn(gid);
      const r = await fetch(`${base}api/graph/append`, {
        method: 'POST', headers: { 'content-type': 'application/edn' }, body: `{:graph "${gid}" :after 0 :events ${logEdn}}`,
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
    /** events (an EDN vector, as a string) appended to graph `gid` after batch `after` */
    append: (gid, eventsEdn, after = 0) => appendEdn(base, urn(gid), `{:after ${after} :events ${eventsEdn}}`),
    async stop() {
      if (proc.exitCode === null) { proc.kill(); await new Promise((ok) => proc.once('exit', ok)); }
      fs.rmSync(dir, { recursive: true, force: true });
    },
  };
  return app;
}

// a demo log from kg/demo as an EDN vector string (what app.seed takes)
const demoLog = (name) => '[' + fs.readFileSync(path.join(ROOT, 'kg/demo', name + '.edn'), 'utf8')
  .split('\n').filter((l) => l.trim() && !l.startsWith(';')).join('\n') + ']';

module.exports = { startApp, demoLog, urn, FIRST, graphOp, appendEdn };
