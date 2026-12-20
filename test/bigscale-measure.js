// Big graphs, measured on the server (wiki/Big-Graphs.md slice 1): a generated
// graph of N topics (test/lib/big-graph.js: ≈ 3.25 events per topic) written
// straight into the event store (batches of 50 000 events, the summary with
// them, as the server keeps them), a server on it, then timed: the projection
// built on first access (and the server's peak memory meanwhile), the window a
// browser opens with and the window moved, guarded edits and a new link, a
// patch of 10 000 nodes, word search, the change feed read in pages, MCP reads,
// /api/schema, the galaxies, and the whole-graph download (/api/graph/rows, last: unbounded).
// With `browser`, a release build in public/ is opened at the graph in Chrome
// (open → map drawn, a popup, a topic outside the window, an edit, JS heap).
// Prints one table to paste into the design page. Not in `make checks`.
// Usage: node --max-old-space-size=8192 test/bigscale-measure.js [N=100000] [heap=8g] [browser]
//   BIGSCALE_DIR=… puts the EDN and SQLite files there (default the OS temp dir;
//   1M topics ≈ 1.2 GB of EDN plus the SQLite file — /tmp may be too small);
//   BIGSCALE_KEEP=1 keeps the SQLite file for a look afterwards)
const { spawn, execFileSync } = require('child_process');
const fs = require('fs'); const os = require('os'); const path = require('path');
const http = require('http'); const zlib = require('zlib');
const { bigGraph } = require('./lib/big-graph');
const N = +(process.argv[2] || 100000);
const HEAP = process.argv[3] || '8g';
const BROWSER = process.argv[4] === 'browser';
const ROOT = path.resolve(__dirname, '..');
// its own port: server-check and changeset-check listen on 8297/8298
const PORT = +(process.env.BIGSCALE_PORT || 8398); const BASE = `http://localhost:${PORT}/`;
const G = 'urn:test:big';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const rows = [];
const row = (what, value) => { rows.push([what, value]); console.log(`${what}: ${value}`); };
const mb = (n) => (n / 1e6).toFixed(n < 1e7 ? 1 : 0) + ' MB';
const load = () => os.loadavg().map((x) => x.toFixed(1)).join(' ');
// POST with no client timeout (fetch gives up on headers after 300 s; the first
// access at 500k takes longer); gzip taken, as a browser does; the body counted
// as it streams, kept only when asked (a whole-graph answer is GBs)
const call = (p, body, keep = true) => new Promise((ok, no) => {
  const t = Date.now();
  const rq = http.request(BASE + p, { method: 'POST', headers: { 'content-type': 'application/json', 'accept-encoding': 'gzip' } }, (res) => {
    let wire = 0, n = 0; const chunks = [];
    res.on('data', (c) => { wire += c.length; });
    const s = res.headers['content-encoding'] === 'gzip' ? res.pipe(zlib.createGunzip()) : res;
    s.on('data', (c) => { n += c.length; if (keep) chunks.push(c); });
    s.on('end', () => { const text = keep ? Buffer.concat(chunks).toString() : '';
      ok({ ms: Date.now() - t, status: res.statusCode, bytes: n, wire, text, json: () => JSON.parse(text) }); });
    s.on('error', no);
  });
  rq.on('error', no); rq.end(JSON.stringify(body));
});
const rssMB = (pid) => { try { return Math.round(+fs.readFileSync(`/proc/${pid}/status`, 'utf8').match(/VmRSS:\s+(\d+)/)[1] / 1024); } catch (_) { return 0; } };
const rss = (pid) => rssMB(pid) + ' MB';
const du = (p) => { try { return fs.readdirSync(p).reduce((s, f) => s + fs.statSync(path.join(p, f)).size, 0); } catch (_) { return 0; } };

(async () => {
  const dir = fs.mkdtempSync(path.join(process.env.BIGSCALE_DIR || os.tmpdir(), 'loretile-bigscale-'));
  const batch = path.join(dir, 'big.edn');
  row('load average (1/5/15 min) at the start', load());
  let t = Date.now();
  // typed as today's graphs are, and bound to the Learning model below (its copy first):
  // a graph with no model is bound by a migration at start, the whole graph folded first
  let evs = bigGraph(N, G, { typed: true });
  const fd = fs.openSync(batch, 'w');   // line by line: one joined string past ≈ 500 MB is more than V8 holds
  for (let i = 0; i < evs.length; i += 10000) fs.writeSync(fd, evs.slice(i, i + 10000).join('\n') + '\n');
  fs.closeSync(fd);
  const nEvents = evs.length; evs = null;
  row('topics / events', `${N} / ${nEvents} (${Math.round(fs.statSync(batch).size / 1e6)} MB of EDN, generated in ${Date.now() - t} ms)`);
  fs.writeFileSync(path.join(dir, 'config.edn'), `{:server {:port ${PORT}} :app {:demos false} :embed {:local-model ""}}`);
  const cp = execFileSync('clojure', ['-Spath'], { cwd: path.join(ROOT, 'server'), env: { ...process.env, CLJ_CONFIG: fs.mkdtempSync(path.join(os.tmpdir(), 'cljcfg-')) } }).toString().trim();
  const DB = path.join(dir, 'loretile.sqlite3');
  t = Date.now();
  // batches of 50 000 events (one SQLite row each — a row is at most 1 GB), each
  // in a transaction, the graph's summary (graphs/meta-of: title, count, time) with it
  execFileSync('java', [`-Xmx${HEAP}`, '--enable-native-access=ALL-UNNAMED', '-cp', cp, 'clojure.main', '-e', `
    (require '[clojure.edn :as edn] '[clojure.java.io :as io] '[clojure.string :as str] '[loretile.fold :as fold] '[loretile.server.events :as ev] '[loretile.server.projection :as proj])
    (let [db (proj/open ${JSON.stringify(DB)}) st (ev/sqlite db)
          ;; the graph bound to «Обучение» as the server binds one: the model's copy (fold/ontology-copy-op)
          model (mapv edn/read-string (remove #(or (str/blank? %) (str/starts-with? % ";")) (line-seq (io/reader "../kg/demo/learning-model.ru.edn"))))
          copy (fold/ontology-copy-op (fold/kg model) fold/learning-model-id (:ev/id (peek model)))
          bind {:ev/id "b0" :ev/ns "${G}" :ev/actor "gen" :ev/ts 1790000000000 :ev/type :change :ops [copy]}]
      (with-open [r (io/reader ${JSON.stringify(batch)})]
        (reduce (fn [[n m] lines]
                  (let [evs (mapv edn/read-string lines)
                        m (-> m (update :events + (count evs)) (assoc :updated (reduce max (:updated m) (map :ev/ts evs))))]
                    (proj/transact! db #(do (ev/write-batch! st "${G}" n evs m) nil))
                    [(inc n) m]))
                [1 {:id "${G}" :title "Большой граф" :events 0 :updated 0}]
                ;; the binding first, then the generated log
                (partition-all 50000 (cons (pr-str bind) (remove str/blank? (line-seq r)))))))`],
    { cwd: path.join(ROOT, 'server'), stdio: ['ignore', 'inherit', 'inherit'] });
  row('events written to the store', `${Date.now() - t} ms (${mb(du(dir) - fs.statSync(batch).size)} of SQLite)`);
  fs.rmSync(batch);
  const server = spawn('java', [`-Xmx${HEAP}`, '--enable-native-access=ALL-UNNAMED', '-cp', cp, 'clojure.main', '-m', 'loretile.server.main'], {
    cwd: path.join(ROOT, 'server'),
    env: { ...process.env, LORETILE_CONFIG: 'file://' + path.join(dir, 'config.edn'), SERVER_PUBLIC_DIR: path.join(ROOT, 'public'), GRAPHS_URL: 'sqlite://' + DB },
    stdio: ['ignore', 'ignore', 'inherit'],
  });
  let exited = null; server.on('exit', (c, s) => { exited = `the server exited (${c ?? s})`; });
  let peak = 0; const sampler = setInterval(() => { peak = Math.max(peak, rssMB(server.pid)); }, 500);
  try {
    const t0 = Date.now(); let up = false;
    for (let i = 0; i < 1200 && !exited; i++) { if (await fetch(BASE + 'api/health').then((r) => r.ok, () => false)) { up = true; break; } await sleep(500); }
    if (!up) throw new Error(exited || `the server did not answer in ${Date.now() - t0} ms`);
    row('server up (api/health answers)', `${Date.now() - t0} ms`);
    row('server memory at start', rss(server.pid));
    let r = await call('api/graph/structure', { graph: G }, false);
    row('projection built on first access', `${r.ms} ms (status ${r.status})`);
    row('server memory with the graph loaded / peak while building', `${rss(server.pid)} / ${peak} MB`);
    row('SQLite file with the projection', mb(du(dir)));
    // what a browser downloads to open it: the window (2 000 topics around a centre)
    r = await call('api/graph/window', { graph: G }, false);
    row('a browser opening it: the window (/api/graph/window)', `${mb(r.bytes)} (${mb(r.wire)} gzipped) in ${r.ms} ms`);
    r = await call('api/graph/window', { graph: G, centre: 't' + Math.floor(N / 2) }, false);
    row('the window moved to another topic', `${mb(r.bytes)} in ${r.ms} ms`);
    // the whole picture (wiki/Big-Graphs.md § Galaxies): found on the first ask, then kept per head
    const rss0 = rssMB(server.pid);
    r = await call('api/graph/galaxies', { graph: G, topic: 't' + Math.floor(N / 2) });
    const gx = r.json();
    row('galaxies: first ask (found) / server RSS before → after', `${r.ms} ms: ${gx.galaxies.length} galaxies, ${gx.bridges.length} bridges, ${gx.unlinked} unlinked, ${gx.other} other, ${mb(r.bytes)}; ${rss0} → ${rssMB(server.pid)} MB`);
    r = await call('api/graph/galaxies', { graph: G });
    row('galaxies: asked again (kept)', `${r.ms} ms`);
    r = await call('api/graph/galaxy', { graph: G, id: gx.galaxies[0].id });
    const gv = r.json();
    row('one galaxy up close (/api/graph/galaxy)', `${r.ms} ms: ${gv.hubs.length} hubs, ${gv.links.length} links among them, ${gv.members.length} of ${gv.total} members, a border in ${gv.border.length} galaxies, ${mb(r.bytes)}`);
    // a scene's steps (wiki/Views.md): expand and path, read in SQL over the whole graph
    const scene = async (p, body) => { const x = await call(p, { graph: G, ...body }); const j = x.json();
      return { ms: x.ms, ids: j.scene.ids.length, info: j.scene.steps[0], bytes: x.bytes }; };
    let s = await scene('api/graph/expand', { id: gx.galaxies[0].id });
    row('expand the top hub (depth 1, limit 50)', `${s.ms} ms: ${s.ids} topics, more: ${s.info.more}, ${mb(s.bytes)}`);
    s = await scene('api/graph/expand', { id: 't' + Math.floor(N / 2), depth: 3, limit: 2000 });
    row('expand a topic, depth 3, limit 2 000', `${s.ms} ms: ${s.ids} topics, more: ${s.info.more}, ${mb(s.bytes)}`);
    const paths = [];
    for (const [a, b] of [[N - 1, 0], [Math.floor(N / 2), Math.floor(N / 3)], [N - 7, N - 9000], [12345 % N, N - 3], [1, 2]]) {
      s = await scene('api/graph/path', { from: 't' + a, to: 't' + b });
      const ps = s.info.paths || [];   // a missing end: no paths, said in :problems
      paths.push(`t${a}→t${b}: ${s.ms} ms, ${ps.length ? 'length ' + s.info.length + ', ' + ps.length + ' paths' : s.info.reason || (s.info.problems || []).join('; ')}, ${s.info.visited} visited`);
    }
    row('path between two topics (max-length 6)', paths.join('; '));
    s = await scene('api/graph/path', { from: 't' + (N - 1), to: 't' + Math.floor(N / 2), 'max-length': 12 });
    row('path, max-length 12', `${s.ms} ms, ${(s.info.paths || []).length ? 'length ' + s.info.length : s.info.reason}, ${s.info.visited} visited`);
    s = await scene('api/graph/path', { from: 't' + (N - 1), to: 't' + Math.floor(N / 2), 'max-length': 2 });
    row('path not within max-length 2', `${s.ms} ms, ${s.info.reason}, ${s.info.visited} visited`);
    for (const k of [1, 2]) {   // every topic and link read (an acyclic graph is the whole O(topics + links) walk too)
      s = await scene('api/graph/cycles', {});
      row(`cycles over the whole graph (${k === 1 ? 'first' : 'again'})`, `${s.ms} ms: ${s.info.count} components, ${s.info.topics} topics on cycles, ${s.ids} shown; server RSS ${rssMB(server.pid)} MB`);
    }
    // views as queries (wiki/Views.md § Queries): one SQL statement each, under a 3 s budget
    const M = Math.floor(N / 2);
    for (const [what, text] of [
      ['query: a topic and what it requires, 1..3 steps', `MATCH (a {id: 't${M}'})-[:requires*1..3]->(b) RETURN a, b`],
      ['query: what requires the first topic (one step back)', "MATCH (a)-[:requires]->(b {id: 't0'}) RETURN a"],
      ['query: walked back 1..2 from a narrow end', "MATCH (a)-[:requires*1..2]->(b {id: 't5'}) RETURN a"],
      ['query: a path of 3 from a topic', `MATCH p = (a {id: 't${M}'})-[:requires*3]->(b) RETURN p LIMIT 50`],
      ['query: titles containing words (a scan)', `MATCH (a) WHERE a.title CONTAINS 'Тема ${M} ' RETURN a`],
      ['query: two steps from anywhere, LIMIT 100', 'MATCH (a)-[:requires]->(b)-[:requires]->(c) RETURN a, c LIMIT 100'],
      ['query: a walk after a one-step link (seeded from it)', `MATCH (a {id: 't${M}'})-[:requires]->(b)-[:requires*1..3]->(c) RETURN c`],
      ['query: a walk whose start WHERE narrows', `MATCH (a)-[:requires*1..3]->(b) WHERE a.id = 't${M}' RETURN b`],
      ['query: 1..6 steps from anywhere (stopped)', 'MATCH (a)-[:requires*1..6]->(b) RETURN b']]) {
      s = await scene('api/graph/query', { text });
      row(what, `${s.ms} ms: ${s.ids} topics${s.info.problems ? ' — ' + s.info.problems[0].slice(0, 60) : ''}`);
    }
    if (BROWSER) await browserRun(row);
    // guarded edits: a property on a node, then a new link (the cycle check)
    const edits = [];
    for (let i = 0; i < 3; i++) {
      r = await call('api/patch', { graph: G, id: 'edit-' + i, nodes: [{ id: 't' + (i * 1000 + 7), title: 'Тема, правленная ' + i }] });   // a typed node: its title
      edits.push(r.json().stored ? r.ms : 'refused ' + r.text.slice(0, 80));
    }
    row('a guarded edit (patch, one node)', edits.join(', ') + ' ms');
    r = await call('api/patch', { graph: G, id: 'link-1', edges: [{ from: 't' + (N - 1), relation: 'requires', to: 't3' }] });
    row('a guarded new link (cycle check)', `${r.ms} ms${r.json().stored ? '' : ' (refused: ' + r.text.slice(0, 80) + ')'}`);
    // a patch of 10 000 nodes
    const many = Array.from({ length: 10000 }, (_, i) => ({ id: 'p' + i, type: 'Concept', title: 'Patched ' + i, definition: 'a node written by the measurement, number ' + i }));
    r = await call('api/patch', { graph: G, id: 'many-1', nodes: many });
    row('a patch of 10 000 nodes', `${r.ms} ms${r.json().stored ? '' : ' (refused: ' + r.text.slice(0, 80) + ')'}`);
    // word search
    const searches = [];
    for (const q of ['анализ данные', 'Тема 12345', 'договор риск контроль'])
      searches.push((await call('api/graph/search', { graph: G, q, mode: 'verbatim', limit: 20 })).ms);
    row('word search', searches.join(', ') + ' ms');
    // the change feed (paged: at most 10 000 changes a page, `more` while there are more)
    t = Date.now();
    let pages = 0, bytes = 0, since = 0, first = 0;
    for (;;) {
      const p = await call('api/changes', { graph: G, since });
      if (!pages) first = p.ms;
      pages++; bytes += p.bytes; const j = p.json();
      if (j.head === since) break;
      since = j.head;
      if (!j.more) break;
    }
    row('the change feed from the start, in pages', `${pages} pages, ${mb(bytes)} in ${Date.now() - t} ms (first page ${first} ms)`);
    r = await call('api/changes', { graph: G, since: since - 5 });
    row('the change feed, last 5 events', `${r.ms} ms`);
    // MCP's read tools on a graph past the window read their parts from SQL
    const mcp = async (id, query) => { const x = await call('api/mcp', { jsonrpc: '2.0', id, method: 'tools/call', params: { name: 'search-nodes', arguments: { graph: G, query } } });
      return [x.ms, x.json()]; };
    let [ms, m] = await mcp(1, 'анализ');
    row('the first MCP read (search-nodes)', `${ms} ms${m.error ? ' (error ' + JSON.stringify(m.error).slice(0, 80) + ')' : ''}`);
    await call('api/patch', { graph: G, id: 'before-mcp', nodes: [{ id: 't1', title: 'Тема 1, перед MCP' }] });
    [ms] = await mcp(2, 'данные');
    row('an MCP read right after a write', `${ms} ms`);
    [ms] = await mcp(3, 'риск');
    row('the next MCP read (nothing written between)', `${ms} ms`);
    await call('api/patch', { graph: G, id: 'before-schema', nodes: [{ id: 't2', title: 'Тема 2, перед схемой' }] });
    r = await call('api/schema', { graph: G }, false);
    row('/api/schema right after a write', `${r.ms} ms`);
    row('server memory before the whole-graph download', rss(server.pid));
    // last: the whole graph at once (unbounded on the server — wiki/Code.md «Not bounded yet»)
    r = await call('api/graph/rows', { graph: G }, false).catch((e) => ({ error: e.message }));
    row('every row (/api/graph/rows, no longer what a browser opens with)', r.error ? 'failed: ' + r.error + (exited ? ', ' + exited : '') : `${mb(r.bytes)} (${mb(r.wire)} gzipped) in ${r.ms} ms, status ${r.status}`);
    row('server memory at the end / peak', `${rss(server.pid)} / ${peak} MB`);
  } catch (e) { row('MEASUREMENT CRASHED', e.message + (exited ? ' — ' + exited : '')); }
  finally { clearInterval(sampler); server.kill(); }
  row('load average (1/5/15 min) at the end', load());
  console.log('\n| at ' + N + ' topics | measured |\n|---|---|\n' + rows.map(([a, b]) => `| ${a} | ${b} |`).join('\n'));
  if (process.env.BIGSCALE_KEEP) console.log('kept: ' + DB); else fs.rmSync(dir, { recursive: true, force: true });
  process.exit(0);
})();

// The browser at the graph (a RELEASE build in public/ — what users run; the
// hooks used are the release ones: loretileAppend, loretileLoading): open →
// map drawn, a popup of a topic in the window, a topic outside it (the window
// moves: counted window requests), an edit, the JS heap after a gc.
async function browserRun(row) {
  const puppeteer = require('puppeteer-core');
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu', '--js-flags=--expose-gc'], protocolTimeout: 900000 });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(BASE + 'icon.svg');
    await page.evaluate((g) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${g}" :title "Большой граф" :server? true}]`); localStorage.setItem('loretile-graph', `"${g}"`);
    }, G);
    await page.evaluateOnNewDocument(() => { window.__windows = 0; const f = window.fetch;
      window.fetch = (u, o) => { if (String(u).includes('api/graph/window')) window.__windows++; return f(u, o); }; });
    const opens = [];
    for (let k = 0; k < 2; k++) {   // the first open, then a reload (the bundle cached)
      const t = Date.now();
      await page.goto(BASE, { waitUntil: 'domcontentloaded' });
      await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length > 0, { timeout: 600000, polling: 50 });
      opens.push(Date.now() - t);
    }
    await page.waitForFunction(() => !window.loretileLoading(), { timeout: 60000, polling: 100 });
    const drawn = await page.$$eval('svg.graph .node', (ns) => ns.length);
    const note = await page.$eval('.hood-note', (e) => e.textContent).catch(() => '');
    row('browser: open → the map drawn (first / reload)', `${opens.join(' / ')} ms (${drawn} nodes drawn; «${note.trim().slice(0, 60)}»)`);
    await sleep(2000);
    const popup = (id) => page.evaluate((id) => new Promise((ok) => {
      const t0 = performance.now(); const w0 = window.__windows; location.hash = '#/c/' + id;
      const poll = () => (document.querySelector('.panel') && document.querySelector('.panel').textContent.includes('Тема ' + id.slice(1) + ' ')
        ? ok([Math.round(performance.now() - t0), window.__windows - w0]) : performance.now() - t0 > 60000 ? ok(['timeout', window.__windows - w0]) : setTimeout(poll, 10));
      poll();
    }), id);
    const close = () => page.evaluate(() => { location.hash = '#/'; });
    // a topic in the window: one drawn on the map
    const inside = await page.$$eval('svg.graph .node > title', (ts) => ts.map((x) => x.textContent).map((s) => (s.match(/^Тема (\d+) /) || [])[1]).filter(Boolean));
    const ins = [];
    for (const n of inside.slice(0, 3)) { ins.push((await popup('t' + n))[0]); await close(); await sleep(300); }
    row('browser: a popup of a topic on the map', ins.join(', ') + ' ms');
    // a topic outside the window: the window moves there
    const outs = [];
    for (const n of [Math.floor(N / 3) + 1, Math.floor(N / 7) + 3, 11]) {
      if (inside.includes(String(n))) continue;
      const [ms, asked] = await popup('t' + n); outs.push(`${ms} ms (${asked} window request${asked === 1 ? '' : 's'})`);
      await sleep(1500); await close(); await sleep(300);
    }
    row('browser: a topic outside the window opened (the window moves)', outs.join(', '));
    // an edit: sent → judged and stored by the server → in the browser's graph
    await page.evaluate(() => { location.hash = '#/c/t11'; }); await sleep(1500);
    const edits = [];
    for (let i = 0; i < 3; i++)
      edits.push(await page.evaluate(async (i) => { const t0 = performance.now();
        const r = await window.loretileAppend(`{:ev/type :change :ops [[:node-set "t11" {:definition "Правка ${i}"}]]}`);
        return r == null ? Math.round(performance.now() - t0) : 'refused ' + r; }, i));
    row('browser: an edit (sent → stored → in the browser)', edits.join(', ') + ' ms');
    const heap = await page.evaluate(() => { if (window.gc) gc(); return performance.memory.usedJSHeapSize; });
    row('browser: JS heap after a gc', mb(heap));
  } catch (e) { row('BROWSER MEASUREMENT CRASHED', e.message); }
  finally { await browser.close(); }
}
