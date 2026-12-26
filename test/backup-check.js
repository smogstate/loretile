// The documented backup (docs/installation.md § Backup): the server stopped, the
// four database files copied, a server started on the copy — and everything is
// there: a graph and its last edit, a conversation, a personal value, a server
// reading. Until 2026-12-25 a stop closed no database: what was written last
// stood in the -wal files beside them, which such a copy leaves behind. Then a
// restore OVER a database: with its old -wal and -shm deleted, as the page says.
// No browser. Usage: node test/backup-check.js (it starts the server: test/lib/app.js)
const fs = require('fs');
const os = require('os');
const path = require('path');
const { startApp } = require('./lib/app');
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const FILES = ['loretile.sqlite3', 'conversations.sqlite3', 'vault.sqlite3', 'sessions.sqlite3'];
const ONT = 'urn:test:backup:onto', DATA = 'urn:test:backup:data';
const VAULT_KEY = Buffer.from([...Array(32).keys()]).toString('base64');
const AUTHOR = { id: 'a-vera', name: 'Vera' };

(async () => {
  const app = await startApp({ env: { VAULT_KEY } });
  const patch = (base, body) => fetch(base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) }).then((r) => r.json());
  const op = (base, name, body) => fetch(`${base}api/graph/${name}`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
  const session = (base, edn, cookie) => fetch(base + 'api/session', { method: 'POST', headers: { 'content-type': 'application/edn', ...(cookie ? { cookie } : {}) }, body: edn });

  await patch(app.base, { graph: ONT, id: 'o1', create: { title: 'People', ontology: 'ontology' },
    nodes: [{ id: 'Customer', title: 'Customer', properties: { fields: { iban: { value: 'text', personal: true } } } }] });
  await patch(app.base, { graph: DATA, id: 'd1', create: { title: 'Customers', ontology: ONT },
    nodes: [{ id: 'c1', type: 'Customer', title: 'Anna', properties: { iban: 'DE89 3704' } }] });
  for (let i = 0; i < 20; i++) await patch(app.base, { graph: DATA, id: 'e' + i, nodes: [{ id: 'c1', title: 'Anna ' + i }] });
  const conv = await op(app.base, 'conversations', { graph: DATA, op: 'start', target: { kind: 'node', id: 'c1' }, text: 'Is she a client?', author: AUTHOR });
  check(conv.status === 200, 'a conversation started');
  // the model is unreachable here: the reading is queued and waits — its session is what is kept
  const started = await session(app.base, `{:op "start" :graph "${DATA}" :author {:id "a-vera" :name "Vera"} :title "Policy" :documents [{:name "policy.md" :text "A policy."}]}`);
  const cookie = (started.headers.get('set-cookie') || '').split(';')[0];
  const sid = ((await started.text()).match(/urn:loretile:session:[0-9a-f-]+/) || [])[0];
  check(started.status === 200 && !!sid, 'a server reading started');

  // a query opens the graphs file's second, read-only connection: it is closed too
  check((await op(app.base, 'query', { graph: DATA, text: 'MATCH (n:Customer) RETURN n' })).status === 200, 'a query answered');

  await app.down();
  check(FILES.every((f) => fs.existsSync(path.join(app.dir, f))), 'the four files are there');
  const beside = fs.readdirSync(app.dir).filter((f) => /-(wal|shm)$/.test(f));
  check(beside.length === 0, 'a clean stop leaves nothing beside them' + (beside.length ? ': ' + beside.join(', ') : ''));
  check(/stopped: the databases are closed/.test(app.log()), 'and the log says the databases are closed');

  const backup = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-backup-'));
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-restored-'));
  const all = async (base, where) => {
    const rows = await op(base, 'rows', { graph: DATA }).then((r) => r.text());
    check(/Anna 19/.test(rows), `${where}: the graph, its last edit too`);
    const cs = await op(base, 'conversations', { graph: DATA, op: 'list' }).then((r) => r.text());
    check(/Is she a client\?/.test(cs), `${where}: the conversation`);
    const v = await op(base, 'vault', { graph: DATA, op: 'read', node: 'c1' }).then((r) => r.text());
    check(/DE89 3704/.test(v), `${where}: the personal value`);
    const s = await session(base, `{:op "status" :session "${sid}" :author {:id "a-vera" :name "Vera"}}`, cookie);
    check(s.status === 200, `${where}: the reading (${s.status})`);
  };
  try {
    for (const f of FILES) { fs.copyFileSync(path.join(app.dir, f), path.join(backup, f)); fs.copyFileSync(path.join(backup, f), path.join(dir, f)); }
    const copy = await startApp({ env: { VAULT_KEY, GRAPHS_URL: 'sqlite://' + path.join(dir, 'loretile.sqlite3') } });
    try { await all(copy.base, 'a server on the copy'); } finally { await copy.stop(); }

    // a restore over a server that was KILLED: its old -wal stands there, and must go with the old files
    await app.up();
    await patch(app.base, { graph: DATA, id: 'late', nodes: [{ id: 'c1', title: 'Written after the backup' }] });
    app.proc().kill('SIGKILL');
    await new Promise((ok) => app.proc().once('exit', ok));
    check(fs.readdirSync(app.dir).some((f) => /-wal$/.test(f)), 'a killed server leaves its -wal files');
    for (const f of FILES) {
      for (const x of ['-wal', '-shm']) fs.rmSync(path.join(app.dir, f + x), { force: true });
      fs.copyFileSync(path.join(backup, f), path.join(app.dir, f));
    }
    await app.up();
    await all(app.base, 'restored over the old files');
  } finally {
    await app.stop();
    for (const d of [backup, dir]) fs.rmSync(d, { recursive: true, force: true });
  }
  console.log(failures ? `${failures} FAILED` : 'BACKUP CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
