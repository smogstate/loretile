// Big graphs, measured on the server (wiki/Big-Graphs.md slice 1): a generated
// graph of N topics (test/lib/big-graph.js: ≈ 3.25 events per topic) written
// straight into the event store, a server on it, then timed: the projection
// built on first access, the server's memory, guarded edits and a new link, a
// patch of 10 000 nodes, word search, the change feed, what a browser opening
// the graph downloads today (/api/graph/rows), and the two whole-graph folds
// (an MCP read and /api/schema right after a write). Prints one table to paste
// into the design page. Not in `make checks`; it measures.
// Usage: node test/bigscale-measure.js [N=100000] [heap=8g]
const { spawn, execFileSync } = require('child_process');
const fs = require('fs'); const os = require('os'); const path = require('path');
const { bigGraph } = require('./lib/big-graph');
const N = +(process.argv[2] || 100000);
const HEAP = process.argv[3] || '8g';
const ROOT = path.resolve(__dirname, '..');
const PORT = 8298; const BASE = `http://localhost:${PORT}/`;
const G = 'urn:test:big';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const rows = [];
const row = (what, value) => { rows.push([what, value]); console.log(`${what}: ${value}`); };
const post = (p, body) => fetch(BASE + p, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
const timed = async (f) => { const t = Date.now(); const r = await f(); return [Date.now() - t, r]; };
const rss = (pid) => { try { const m = fs.readFileSync(`/proc/${pid}/status`, 'utf8').match(/VmRSS:\s+(\d+)/); return Math.round(+m[1] / 1024) + ' MB'; } catch (_) { return '?'; } };

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-bigscale-'));
  const batch = path.join(dir, 'big.edn');
  let t = Date.now();
  const evs = bigGraph(N, G);
  fs.writeFileSync(batch, evs.join('\n') + '\n');
  row('topics / events', `${N} / ${evs.length} (${Math.round(fs.statSync(batch).size / 1e6)} MB of EDN)`);
  fs.writeFileSync(path.join(dir, 'config.edn'), `{:server {:port ${PORT}} :app {:demos false} :embed {:local-model ""}}`);
  const cp = execFileSync('clojure', ['-Spath'], { cwd: path.join(ROOT, 'server'), env: { ...process.env, CLJ_CONFIG: fs.mkdtempSync(path.join(os.tmpdir(), 'cljcfg-')) } }).toString().trim();
  const DB = path.join(dir, 'loretile.sqlite3');
  t = Date.now();
  execFileSync('java', [`-Xmx${HEAP}`, '--enable-native-access=ALL-UNNAMED', '-cp', cp, 'clojure.main', '-e', `
    (require '[clojure.edn :as edn] '[clojure.java.io :as io] '[clojure.string :as str] '[loretile.server.events :as ev] '[loretile.server.projection :as proj])
    (with-open [r (io/reader ${JSON.stringify(batch)})]
      (ev/write-batch! (ev/sqlite (proj/open ${JSON.stringify(DB)})) "${G}" 1
                       (into [] (comp (remove str/blank?) (map edn/read-string)) (line-seq r))))`],
    { cwd: path.join(ROOT, 'server'), stdio: ['ignore', 'inherit', 'inherit'] });
  row('events written to the store', `${Date.now() - t} ms`);
  const server = spawn('java', [`-Xmx${HEAP}`, '--enable-native-access=ALL-UNNAMED', '-cp', cp, 'clojure.main', '-m', 'loretile.server.main'], {
    cwd: path.join(ROOT, 'server'),
    env: { ...process.env, LORETILE_CONFIG: 'file://' + path.join(dir, 'config.edn'), SERVER_PUBLIC_DIR: path.join(ROOT, 'public'), GRAPHS_URL: 'sqlite://' + DB },
    stdio: ['ignore', 'ignore', 'inherit'],
  });
  try {
    for (let i = 0; i < 240; i++) { if (await fetch(BASE + 'api/health').then((r) => r.ok, () => false)) break; await sleep(500); }
    row('server memory at start', rss(server.pid));
    let [ms] = await timed(() => post('api/graph/structure', { graph: G }).then((r) => r.text()));
    row('projection built on first access', `${ms} ms`);
    row('server memory with the graph loaded', rss(server.pid));
    // what a browser opening the graph downloads today
    let body;
    [ms, body] = await timed(() => post('api/graph/rows', { graph: G }).then((r) => r.text()));
    row('every row (/api/graph/rows — what a browser downloaded before the window)', `${Math.round(body.length / 1e6)} MB in ${ms} ms`);
    body = null;
    // what a browser downloads to open it: the window (2 000 topics around a centre)
    [ms, body] = await timed(() => post('api/graph/window', { graph: G }).then((r) => r.text()));
    row('a browser opening it: the window (/api/graph/window)', `${(body.length / 1e6).toFixed(1)} MB in ${ms} ms`);
    [ms, body] = await timed(() => post('api/graph/window', { graph: G, centre: 't' + Math.floor(N / 2) }).then((r) => r.text()));
    row('the window moved to another topic', `${(body.length / 1e6).toFixed(1)} MB in ${ms} ms`);
    body = null;
    // guarded edits: a property on a node, then a new link (the cycle check)
    const edits = [];
    for (let i = 0; i < 3; i++) {
      const [e, r] = await timed(() => post('api/patch', { graph: G, id: 'edit-' + i, nodes: [{ id: 't' + (i * 1000 + 7), properties: { checked: String(i) } }] }).then((x) => x.json()));
      edits.push(r.stored ? e : 'refused ' + JSON.stringify(r).slice(0, 80));
    }
    row('a guarded edit (patch, one node)', edits.join(', ') + ' ms');
    [ms] = await timed(() => post('api/patch', { graph: G, id: 'link-1', edges: [{ from: 't' + (N - 1), relation: 'requires', to: 't3' }] }).then((x) => x.json()));
    row('a guarded new link (cycle check)', `${ms} ms`);
    // a patch of 10 000 nodes
    const many = Array.from({ length: 10000 }, (_, i) => ({ id: 'p' + i, title: 'Patched ' + i, definition: 'a node written by the measurement, number ' + i }));
    let r;
    [ms, r] = await timed(() => post('api/patch', { graph: G, id: 'many-1', nodes: many }).then((x) => x.json()));
    row('a patch of 10 000 nodes', `${ms} ms${r.stored ? '' : ' (refused: ' + JSON.stringify(r).slice(0, 80) + ')'}`);
    // word search
    const searches = [];
    for (const q of ['анализ данные', 'Тема 12345', 'договор риск контроль']) {
      const [s] = await timed(() => post('api/graph/search', { graph: G, q, mode: 'verbatim', limit: 20 }).then((x) => x.text()));
      searches.push(s);
    }
    row('word search', searches.join(', ') + ' ms');
    // the change feed: the last few events, and from the start
    const head = (await post('api/changes', { graph: G, since: 0 }).then((x) => x.json())).head;
    [ms] = await timed(() => post('api/changes', { graph: G, since: head - 5 }).then((x) => x.text()));
    row('the change feed, last 5 events', `${ms} ms`);
    [ms, body] = await timed(() => post('api/changes', { graph: G, since: 0 }).then((x) => x.text()));
    row('the change feed from the start', `${Math.round(body.length / 1e6)} MB in ${ms} ms`);
    body = null;
    // MCP's read tools hold the graph: the first read builds it (cold), a read
    // after a write brings it up to date, a read with nothing written reuses it
    const mcp = (id, query) => timed(() => post('api/mcp', { jsonrpc: '2.0', id, method: 'tools/call', params: { name: 'search-nodes', arguments: { graph: G, query } } }).then((x) => x.json()));
    [ms, r] = await mcp(1, 'анализ');
    row('the first MCP read (the graph built)', `${ms} ms${r.error ? ' (error ' + JSON.stringify(r.error).slice(0, 80) + ')' : ''}`);
    await post('api/patch', { graph: G, id: 'before-mcp', nodes: [{ id: 't1', properties: { touched: 'mcp' } }] });
    [ms] = await mcp(2, 'данные');
    row('an MCP read right after a write', `${ms} ms`);
    [ms] = await mcp(3, 'риск');
    row('the next MCP read (nothing written between)', `${ms} ms`);
    await post('api/patch', { graph: G, id: 'before-schema', nodes: [{ id: 't2', properties: { touched: 'schema' } }] });
    [ms] = await timed(() => post('api/schema', { graph: G }).then((x) => x.text()));
    row('/api/schema right after a write', `${ms} ms`);
    row('server memory at the end', rss(server.pid));
  } catch (e) { console.log('MEASUREMENT CRASHED', e.message); }
  finally { server.kill(); }
  console.log('\n| at ' + N + ' topics | measured |\n|---|---|\n' + rows.map(([a, b]) => `| ${a} | ${b} |`).join('\n'));
  fs.rmSync(dir, { recursive: true, force: true });
  process.exit(0);
})();
