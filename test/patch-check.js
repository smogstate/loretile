// Writes from outside in plain JSON (loretile.server.patch): POST /api/patch
// with the server's [:api :token] and the graph IN THE BODY (no id in a URL:
// a queue message is a whole request) — nodes and edges become ONE change
// event, judged by the graph's rules; a resend is stored once; base guards
// against lost updates; POST /api/changes reads it back. No browser.
// Usage: node test/patch-check.js (it starts the server: test/lib/app.js)
const { startApp } = require('./lib/app');
const zlib = require('zlib');
// a node's data as the projection keeps it is TAGGED JSON (graph-store/->json): a
// string key — a free property's name — is marked with a leading «'»; the browser
// decodes it, and so does this check
const untag = (v) => (Array.isArray(v) ? v.map(untag)
  : v && typeof v === 'object' ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k.startsWith("'") ? k.slice(1) : k, untag(x)]))
  : v);
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ config: ':api {:token "secret"}' });
  const off = await startApp({});
  const closed = await startApp({ env: { API_OPEN: 'false', MCP_OPEN: 'false' } });
  const small = await startApp({ config: ':api {:token "secret"}', env: { SERVER_MAX_REQUEST_MB: '1' } });
  const clients = await startApp({ config: ':api {:token "secret" :clients {"billing" "tok-billing" "crm" "tok-crm"}}' });
  // a bundle as `make bundle` stamps it: its index.html carries the version
  const pub = require('fs').mkdtempSync(require('path').join(require('os').tmpdir(), 'loretile-pub-'));
  require('fs').writeFileSync(require('path').join(pub, 'index.html'), '<!doctype html><html><head><meta charset="utf-8">\n<meta name="loretile-version" content="0.64.0"></head><body></body></html>');
  const stamped = await startApp({ env: { SERVER_PUBLIC_DIR: pub } });
  // security off on purpose (API_OPEN, MCP_OPEN): no token asked
  const opened = await startApp({ env: { API_OPEN: 'true', MCP_OPEN: 'true', MCP_WRITES: 'true' } });
  const G = 'urn:test:sync';
  const post = async (path, body, { token = 'secret', base = app.base } = {}) => {
    const r = await fetch(base + path, {
      method: 'POST', headers: { 'content-type': 'application/json', ...(token ? { authorization: 'Bearer ' + token } : {}) },
      body: typeof body === 'string' ? body : JSON.stringify(body),
    });
    return { status: r.status, body: await r.json().catch(() => null) };
  };
  // the graph travels in the body: G unless the patch names another
  const send = (body, { gid = G, ...o } = {}) => post('api/patch', typeof body === 'string' ? body : { graph: gid, ...body }, o);
  try {
    // the door
    check((await send({ id: 'p0' }, { token: null })).status === 401, 'no token: 401');
    check((await fetch(off.base + 'api/patch', { method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ graph: 'urn:test:dflt', id: 'd0', create: { title: 'Без токена' } }) })).status === 200, 'no token configured: open by default — a patch with none is stored');
    check((await send({ id: 'p0' }, { base: closed.base, token: null })).status === 404, 'API_OPEN=false and no token: the endpoint is absent');
    check((await send('not json')).status === 400, 'a body that is not JSON: 400');
    check((await send({ nodes: [{ id: 'a' }] })).status === 400, 'no request id: 400 (a resend must be recognisable)');
    check((await send({ id: 'p0', edges: [{ from: 'a', to: 'b' }] })).status === 400, 'an edge with no relation: 400');
    const missing = await send({ id: 'p0', nodes: [{ id: 'a', title: 'A' }] });
    check(missing.status === 404 && /create/.test(missing.body.error), 'a graph the server does not hold, no "create": 404');

    // a graph started by a patch, nodes and edges in it
    const first = { id: 'p1', create: { title: 'Синхронизация' },
                    // types are the Learning model's (a patch's create binds it); free properties go on the Section,
                    // whose type declares nothing (a topic's type implements LearningTopic and is closed)
                    nodes: [{ id: 'select', type: 'Concept', title: 'SELECT', definition: 'Выбирает столбцы.' },
                            { id: 'join', type: 'Procedure', title: 'JOIN', definition: 'Склеивает строки двух таблиц.' },
                            { id: 'ops', type: 'Section', title: 'Операторы', definition: 'Выбирают и склеивают строки.' }],
                    edges: [{ from: 'join', relation: 'requires', to: 'select' }] };
    let r = await send(first);
    check(r.status === 200 && r.body.stored === true && r.body.head === 1, 'create + nodes + edges: ONE event, stored (' + JSON.stringify(r.body) + ')');
    const log = await app.events(G);
    check(/:ev\/id "p1"/.test(log) && /:ev\/actor "api"/.test(log) && /:kind :Procedure/.test(log) && /:status :accepted/.test(log),
      'the request id is the event id; "type" became :kind, a name; nodes are in the graph (accepted)');

    // safe retries
    r = await send(first);
    check(r.status === 200 && r.body.stored === false && r.body.head === 1, 'the same patch again (an answer lost): stored once, said so');
    r = await send({ ...first, nodes: [{ id: 'select', title: 'Другое' }] });
    check(r.status === 409 && r.body.error === 'id-reused', 'the same id with other content: 409 id-reused');

    // merge, null removes, base
    r = await send({ id: 'p2', base: 1, nodes: [{ id: 'select', definition: 'Выбирает столбцы и строки.' }] });
    check(r.status === 200 && r.body.head === 2, 'a node\'s fields merge into it; base = the head read: stored');
    r = await send({ id: 'p3', base: 1, nodes: [{ id: 'select', title: 'Устарело' }] });
    check(r.status === 409 && r.body.error === 'graph-moved' && r.body.head === 2, 'base behind the graph: 409 graph-moved, with the head to re-read from');
    r = await send({ id: 'p2', base: 1, nodes: [{ id: 'select', definition: 'Выбирает столбцы и строки.' }] });
    check(r.status === 200 && r.body.stored === false, 'a resend of a stored patch is recognised before base (its own write moved the graph)');
    // the version: no token, a GET (no id in it)
    const ver = (base, opts) => fetch(base + 'api/version', opts).then(async (r) => ({ status: r.status, body: await r.json().catch(() => null) }));
    check((await ver(off.base)).body?.version === 'dev', 'GET /api/version from a source checkout: "dev" — no token needed');
    check((await ver(stamped.base)).body?.version === '0.64.0', 'from a bundle: the version stamped into its index.html');
    check((await ver(off.base, { method: 'POST' })).status === 405, 'POST /api/version: 405');
    {
      const anon = (path, body) => fetch(opened.base + path, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
      check((await anon('api/patch', { graph: 'urn:test:open', id: 'o1', create: { title: 'Открыт' }, nodes: [{ id: 'a', type: 'Concept', title: 'A' }] })).status === 200
            && /:ev\/actor "api"/.test(await opened.events('urn:test:open')), 'API_OPEN: a patch with no token is stored, as «api»');
      const mcp = await anon('api/mcp', { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'change', arguments: { graph: 'urn:test:open', nodes: [{ id: 'b', type: 'Concept', title: 'B' }] } } });
      check(mcp.status === 200 && /:ev\/actor "mcp"/.test(await opened.events('urn:test:open')), 'MCP_OPEN: an agent with no token writes, as «mcp»');
      check((await post('api/patch', { graph: 'urn:test:x', id: 'x1', create: { title: 'X' } }, { token: null })).status === 401, 'without the switch a token is still asked: 401');
    }
    const changes = (await post('api/changes', { graph: G, since: 1 })).body;
    const sel = (changes.nodes || []).find((n) => n.id === 'select');
    check(sel && sel.definition === 'Выбирает столбцы и строки.' && sel.status === 'accepted' && changes.head === 2 && changes.since === 1,
      'POST /api/changes reads it back as a patch would send it: what changed after event 1, and the head (' + JSON.stringify(changes).slice(0, 160) + ')');
    check((await post('api/changes', { graph: G, since: 1 }, { token: null })).status === 401 && (await post('api/changes', { since: 1 })).status === 400,
      'changes: the same token; the graph named in the body');
    {
      // in pages: `limit` changes at most, `head` where it reached, `more` while the graph is past it
      const pages = [];
      for (let since = 0, more = true; more && pages.length < 50;) {
        const p = (await post('api/changes', { graph: G, since, limit: 1 })).body;
        pages.push(p); since = p.head; more = p.more;
      }
      const whole = (await post('api/changes', { graph: G, since: 0 })).body;
      const ids = new Set(pages.flatMap((p) => (p.nodes || []).map((n) => n.id)));
      check(whole.more === false && pages.length > 1 && pages[pages.length - 1].head === whole.head && pages[pages.length - 1].lastId === whole.lastId
            && whole.nodes.every((n) => ids.has(n.id)),
        'changes in pages (limit 1): read on from each head until more is false — every node of the whole (' + pages.length + ' pages)');
      check((await post('api/changes', { graph: G, since: 0, limit: 0 })).status === 400, 'changes: a limit is a positive count');
    }
    check((await fetch(app.base + 'api/patch', { headers: { authorization: 'Bearer secret' } })).status === 405, 'GET /api/patch: 405');
    check((await post('api/patch', { id: 'nograph', nodes: [{ id: 'a', title: 'A' }] })).status === 400, 'a patch naming no graph: 400');

    // properties: free ones in "properties"; a stray field or a reserved name is refused
    r = await send({ id: 'pr1', nodes: [{ id: 'ops', properties: { owner: 'аналитики', sla: 99.9 } }] });
    check(r.status === 200 && /:properties \{[^}]*"owner" "аналитики"/.test(await app.events(G)) && /"sla" 99\.9/.test(await app.events(G)), 'properties go in "properties" and land in the node\'s own properties map');
    r = await send({ id: 'pr2', nodes: [{ id: 'select', owner: 'x' }] });
    check(r.status === 400 && /unknown field owner/.test(r.body.error), 'a stray field beside the id: 400, pointing to "properties"');
    r = await send({ id: 'pr3', nodes: [{ id: 'ops', properties: { title: 'свойство', version: 7, 'Display Name': 'Выборка', 'a/b': 1 } }] });
    {
      const n = untag(JSON.parse((await app.op('node', { graph: G, id: 'ops' }).then((x) => x.json())).node[1]));
      check(r.status === 200 && n.title === 'Операторы' && n.version !== 7 && n.properties.title === 'свойство' && n.properties.version === 7
            && n.properties['Display Name'] === 'Выборка' && n.properties['a/b'] === 1,
        'a property may be named like an own field, or with spaces and «/»: stored as sent, the own fields untouched (' + r.status + ')');
    }
    r = await send({ id: 'pr4', edges: [{ from: 'join', relation: 'requires', to: 'select', properties: { weight: 2 } }] });
    check(r.status === 200 && /"weight" 2/.test(await app.events(G)), 'edges carry properties too');

    // modes
    r = await send({ id: 'm1', nodes: [{ id: 'ops', title: 'Операторы', properties: { team: 'core' } }] });
    const nodeOf = async (id) => untag(JSON.parse((await app.op('node', { graph: G, id }).then((x) => x.json())).node[1]));
    let node = await nodeOf('ops');
    check(node.properties.owner && node.properties.team === 'core' && /Выбирают/.test(node.definition), 'merge (the default): what is sent is set, the rest stays');
    r = await send({ id: 'm2', mode: 'replace', nodes: [{ id: 'ops', type: 'Section', title: 'Операторы', properties: { team: 'core' } }] });
    node = await nodeOf('ops');
    check(r.status === 200 && !('owner' in node.properties) && !('sla' in node.properties) && !('definition' in node) && node.properties.team === 'core',
      'replace: the node is exactly what is sent — properties and fields it does not name are gone (' + r.status + ')');
    r = await send({ id: 'm3', mode: 'replace', edges: [{ from: 'join', relation: 'requires', to: 'select' }] });
    check(r.status === 200 && !/"weight"/.test(JSON.stringify((await app.op('node', { graph: G, id: 'join' }).then((x) => x.json())).out)),
      'replace on an edge: its properties it does not name are gone');
    r = await send({ id: 'm1', nodes: [{ id: 'ops', title: 'Операторы', properties: { team: 'core' } }] });
    check(r.status === 200 && r.body.stored === false, 'a resend is still told (by the request\'s hash), whatever the graph became since');

    // the graph's rules
    r = await send({ id: 'p4', edges: [{ from: 'select', relation: 'requires', to: 'join' }] });
    check(r.status === 422 && r.body.error === 'requires-cycle', 'a cycle: 422, the reason named (' + JSON.stringify(r.body) + ')');
    const deep = (n) => send(`{"graph":"${G}","id":"deep${n}","nodes":[{"id":"ops","properties":{"p":${'['.repeat(n)}${']'.repeat(n)}}}]}`);
    r = await deep(999);   // the rows, JSON, hold no more than 1 000 levels: one took every graph's rows away
    check(r.status === 422 && /100 levels/.test(r.body.detail), 'a value nested 999 levels deep: 422, said why (' + JSON.stringify(r.body) + ')');
    r = await deep(5000);
    check(r.status === 400 && /too deep/.test(r.body.error), 'one no reader has the stack for: 400, an answer all the same');
    check(!/"p4"/.test(await app.events(G)), 'a refused patch stores nothing');

    // an ontology graph and a graph bound to it, both started by patches; types are checked there
    const O = 'urn:test:shop', D = 'urn:test:shop-data';
    r = await send({ id: 'o1', create: { title: 'Магазин', ontology: 'ontology' },
                     nodes: [{ id: 'process', title: 'процесс' }, { id: 'role', title: 'роль' }],
                     edges: [{ from: 'role', relation: 'performs', to: 'process', label: 'выполняет' }] }, { gid: O });
    check(r.status === 200 && r.body.stored, 'an ontology graph started by a patch, its types in it');
    r = await send({ id: 'd1', create: { title: 'Данные', ontology: O },
                     nodes: [{ id: 'cashier', type: 'role', title: 'Кассир' }, { id: 'sale', type: 'process', title: 'Продажа' }],
                     edges: [{ from: 'cashier', relation: 'performs', to: 'sale' }] }, { gid: D });
    check(r.status === 200 && r.body.stored && /:ontology "urn:test:shop"/.test(await app.events(D)),
      'a graph bound to it, started with its data in the same patch (' + JSON.stringify(r.body) + ')');
    r = await send({ id: 'd2', nodes: [{ id: 'x', type: 'no-such-type', title: 'X' }] }, { gid: D });
    check(r.status === 422 && r.body.error === 'unknown-node-type', 'a type the ontology lacks: 422 (' + JSON.stringify(r.body) + ')');

    // removals, proposals
    r = await send({ id: 'p6', nodes: [{ id: 'where', type: 'Concept', title: 'WHERE' }], edges: [{ from: 'where', relation: 'requires', to: 'select' }] });
    r = await send({ id: 'p7', remove: { edges: [{ from: 'where', relation: 'requires', to: 'select' }], nodes: ['where'] } });
    check(r.status === 200 && r.body.stored, 'removals: an edge, then its node');
    r = await send({ id: 'p8', propose: true, nodes: [{ id: 'having', type: 'Concept', title: 'HAVING' }] });
    check(r.status === 200 && /:status :proposed/.test(await app.events(G)), 'propose: the nodes wait for an author, as proposals');

    // snapshot: the patch is the whole graph — what it does not name goes
    const S = 'urn:test:snap';
    await send({ id: 's0', create: { title: 'Снимок' }, nodes: [{ id: 'a', type: 'Concept', title: 'A' }, { id: 'b', type: 'Concept', title: 'B' }, { id: 'c', type: 'Concept', title: 'C' }],
                edges: [{ from: 'b', relation: 'requires', to: 'a' }, { from: 'c', relation: 'requires', to: 'b' }] }, { gid: S });
    r = await send({ id: 's1', mode: 'snapshot', nodes: [{ id: 'a', type: 'Concept', title: 'A' }, { id: 'b', type: 'Concept', title: 'B2' }], edges: [{ from: 'b', relation: 'requires', to: 'a' }] }, { gid: S });
    const snap = await app.op('structure', { graph: S }).then((x) => x.json());
    check(r.status === 200 && snap.nodes.length === 2 && !JSON.stringify(snap).includes('"c"') && snap.edges.length === 1,
      'snapshot: the node and edge it does not name are removed (' + JSON.stringify(r.body) + ')');
    check((await send({ id: 's2', mode: 'snapshot', nodes: [{ id: 'a', title: 'A' }], remove: { nodes: ['b'] } }, { gid: S })).status === 400,
      'a snapshot with "remove": 400');
    check((await send({ id: 's3', mode: 'sideways', nodes: [{ id: 'a', title: 'A' }] }, { gid: S })).status === 400, 'an unknown mode: 400');

    // search fields: named at create or by "set"; a change re-indexes the graph at once
    const F = 'urn:test:fields';
    r = await send({ id: 'f0', create: { title: 'Сервисы', search: ['owner'] },
                     nodes: [{ id: 'pay', type: 'Section', title: 'Платежи', properties: { owner: 'команда-гамма', about: 'принимает оплату' } }] }, { gid: F });
    const hits = async (q) => (await app.op('search', { graph: F, q, mode: 'verbatim' }).then((x) => x.json())).map((h) => h[0]);
    check(r.status === 200 && (await hits('гамма')).includes('pay') && !(await hits('оплату')).includes('pay'),
      'create.search: a named property is searchable, another is not');
    r = await send({ id: 'f1', set: { search: ['about'] } }, { gid: F });
    check(r.status === 200 && (await hits('оплату')).includes('pay') && !(await hits('гамма')).includes('pay'),
      'set.search: the graph re-indexed in the same write');
    check((await send({ id: 'f2', set: { search: 'about' } }, { gid: F })).status === 400
       && (await send({ id: 'f3', set: { colour: 'red' } }, { gid: F })).status === 400, 'a malformed or unknown setting: 400');

    // typed ontologies (wiki/Typed-Ontology.md): an ontology graph with value types,
    // interfaces and types; a data graph bound to it; every write checked
    const ONT = 'urn:test:releases', DEL = 'urn:test:delivery';
    const digest = '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08';
    r = await send({ id: 'o-releases', create: { title: 'Releases', ontology: 'ontology' },
      nodes: [
        { id: 'sha256', type: 'value-type', title: 'SHA-256', properties: { base: 'text', pattern: '^[a-f0-9]{64}$' } },
        { id: 'Digested', type: 'interface', title: 'Digested', properties: { fields: { digest: { value: 'sha256' } } } },
        { id: 'Versioned', type: 'interface', title: 'Versioned', properties: { fields: { version: { value: 'integer', min: 1, required: true } } } },
        { id: 'Scoped', type: 'interface', title: 'Scoped', properties: { fields: { environment: { value: 'text', min: 1 }, account: { value: 'text', min: 1 } } } },
        { id: 'Candidate', title: 'Candidate', properties: { identity: 'digest', fields: { digest: { required: true }, environment: { required: true },
                                                                                        manifest_ref: { value: 'text', min: 1, required: true } } } },
        { id: 'Release', title: 'Release' }],
      edges: [{ from: 'Versioned', relation: 'extends', to: 'Digested' }, { from: 'Candidate', relation: 'implements', to: 'Versioned' },
              { from: 'Candidate', relation: 'implements', to: 'Scoped' }, { from: 'Candidate', relation: 'released-as', to: 'Release', label: 'released as' }] }, { gid: ONT });
    check(r.status === 200, 'an ontology graph with value types, interfaces and types, built over the API (' + JSON.stringify(r.body) + ')');
    r = await send({ id: 'o-bad-pattern', nodes: [{ id: 'Build', title: 'Build', properties: { fields: { tag: { value: 'text', pattern: '^(a+)+$' } } } }] }, { gid: ONT });
    check(r.status === 422 && r.body.error === 'bad-model', 'what can never become right (an unsafe pattern) is refused in the ontology graph');
    const cand = (id, props) => ({ id, type: 'Candidate', title: id, properties: props });
    const second = async (step) => send({ id: 'o-second-' + step, nodes: [{ id: 'Build', title: 'Build', properties: { fields: { digest: { value: 'text' } } } }] }, { gid: ONT });
    const full = { digest, version: 7, environment: 'DEV13', manifest_ref: 'manifests/7.json' };
    r = await send({ id: 'd0', create: { title: 'Поставка', ontology: ONT }, nodes: [cand('c7', full)] }, { gid: DEL });
    check(r.status === 200 && r.body.stored, 'a data graph bound to it takes a complete Candidate');
    r = await send({ id: 'd1', nodes: [cand('c8', { ...full, environment: undefined, digets: 'x' }), cand('c9', { ...full, digest: 'abc', version: 0 })] }, { gid: DEL });
    const misfits = JSON.stringify(r.body.detail || []);
    check(r.status === 422 && r.body.error === 'property-misfit' && /c8/.test(misfits) && /c9/.test(misfits)
          && /missing required key/.test(misfits) && /disallowed key/.test(misfits) && /digest/.test(misfits),
      'misfits are refused, every node named with every reason: ' + misfits.slice(0, 200));
    check(!/"c8"|"c9"/.test(await app.events(DEL)), 'and nothing of them is stored');
    // draft and whole: a second owner of digest is kept while the ontology is written, but no graph moves to it
    r = await second(1);
    check(r.status === 200 && r.body.stored, 'a second owner of a field is kept in the ontology graph (it may still be fixed)');
    r = await send({ id: 'd-latest-0', set: { ontology: 'latest' } }, { gid: DEL });
    check(r.status === 400 && /not a whole ontology/.test(r.body.error), 'but a data graph cannot move to that model: ' + JSON.stringify(r.body).slice(0, 120));
    await send({ id: 'o-second-gone', remove: { nodes: ['Build'] } }, { gid: ONT });
    // the ontology grows: an optional field passes the update; a required one the data lacks is refused
    const candFields = { digest: { required: true }, environment: { required: true }, manifest_ref: { value: 'text', min: 1, required: true } };
    await send({ id: 'o-notes', nodes: [{ id: 'Candidate', properties: { fields: { ...candFields, notes: { value: 'text' } } } }] }, { gid: ONT });
    r = await send({ id: 'd-latest-1', set: { ontology: 'latest' } }, { gid: DEL });
    check(r.status === 200 && r.body.stored, 'set.ontology "latest": an optional field added — the data still fits');
    await send({ id: 'o-acct', nodes: [{ id: 'Candidate', properties: { fields: { ...candFields, notes: { value: 'text' }, account: { required: true } } } }] }, { gid: ONT });
    r = await send({ id: 'd-latest-2', set: { ontology: 'latest' } }, { gid: DEL });
    check(r.status === 422 && r.body.error === 'property-misfit' && JSON.stringify(r.body.detail).includes('c7'),
      'a field newly required that a node lacks: the update is refused, naming the node');

    // the JSON Schema another system checks a record against before sending it
    const sch = (await post('api/schema', { graph: DEL, type: 'Candidate' })).body;
    check(sch && sch.type === 'object' && sch.additionalProperties === false && sch.required.includes('digest') && sch.required.includes('environment')
          && sch.properties.digest.pattern === '^[a-f0-9]{64}$' && sch.properties.version.type === 'integer' && sch.properties.version.minimum === 1,
      'POST /api/schema: a type\'s fields as JSON Schema — required, closed, patterns, limits (' + JSON.stringify(sch).slice(0, 120) + ')');
    const all = (await post('api/schema', { graph: DEL })).body;
    check(all && all.types && all.types.Candidate && all.types.Release && all.types.Release.type === 'object' && !all.types.Release.properties,
      'without a type: every type of the ontology, an undeclared one open');
    check((await post('api/schema', { graph: DEL, type: 'Nope' })).status === 404, 'an unknown type: 404');

    // POST /api/validate: the same door, every problem of every item, nothing stored
    const vhead = (await post('api/changes', { graph: DEL, since: 0 })).body.head;
    r = await post('api/validate', { graph: DEL, type: 'Candidate', objects: [{ ...full, digest: 'b'.repeat(64) }, { digest: 'abc', version: 0, extra: 1 }] });
    const vp = r.body && r.body.items && r.body.items[1].problems.map((p) => p.field + ':' + p.rule).sort().join(' ');
    check(r.status === 200 && r.body.ok === false && r.body.items[0].ok && vp === 'digest:pattern environment:required extra:unknown-field manifest_ref:required version:min',
      'POST /api/validate: each object against the type, every problem named (' + vp + ')');
    r = await post('api/validate', { graph: DEL, nodes: [{ id: 'c99', type: 'Candidate', title: 'c99', properties: full }] });
    check(r.status === 200 && r.body.items[0].problems[0].rule === 'identity-taken' && /c7/.test(r.body.items[0].problems[0].message),
      'against the stored graph: its identities taken (' + JSON.stringify(r.body).slice(0, 160) + ')');
    check((await post('api/changes', { graph: DEL, since: 0 })).body.head === vhead, 'and nothing stored');
    check((await post('api/validate', { graph: DEL, nodes: [] }, { token: null })).status === 401, 'validate: no token, 401');
    r = await post('api/validate', { graph: DEL, type: 'Candidate', nodes: [] });
    check(r.status === 400 && /"objects"/.test(r.body.error), 'a bad shape: 400 naming the shapes');
    check((await post('api/validate', { graph: DEL, nodes: [] }, { base: closed.base, token: null })).status === 404, 'API_OPEN=false: absent');

    // relation rules: an edge's fields, and how many edges a node has (max refused, min a gap)
    await send({ id: 'o-acct-back', nodes: [{ id: 'Candidate', properties: { fields: { ...candFields, notes: { value: 'text' } } } }] }, { gid: ONT });
    r = await send({ id: 'o-ships', edges: [{ from: 'Candidate', relation: 'ships-in', to: 'Release', label: 'ships in',
      properties: { min: 1, max: 1, fields: { approved: { value: 'boolean', required: true } } } }] }, { gid: ONT });
    check(r.status === 200, 'a relation with a link rule and fields, in the ontology graph');
    check((await send({ id: 'o-bad-rule', edges: [{ from: 'Candidate', relation: 'ships-in', to: 'Release', properties: { min: 2, max: 1 } }] }, { gid: ONT })).status === 422,
      'a rule that can never hold (min above max) is refused there');
    r = await send({ id: 'd-latest-3', set: { ontology: 'latest' } }, { gid: DEL });
    check(r.status === 200 && r.body.stored, 'the data graph takes it: a min not met is a gap, not a refusal');
    const head0 = r.body.head;
    // nodes and edge ends named by their type's identity, not by an id
    const digest2 = 'b'.repeat(64);
    r = await send({ id: 'k1', nodes: [{ type: 'Candidate', title: 'Сборка b', properties: { ...full, digest: digest2 } },
                                       { id: 'r1', type: 'Release', title: 'R1' }, { id: 'r2', type: 'Release', title: 'R2' }],
                     edges: [{ from: { type: 'Candidate', key: digest }, relation: 'ships-in', to: 'r1', properties: { approved: true } }] }, { gid: DEL });
    let dl = await app.events(DEL);
    check(r.status === 200 && dl.includes(`:node-set "Candidate:${digest2}"`) && /:edge-set "c7" :ships-in "r1"/.test(dl),
      'a node with no id is named by its key; an edge end by {type, key} finds the stored node (' + JSON.stringify(r.body).slice(0, 120) + ')');
    r = await send({ id: 'k2', nodes: [{ type: 'Candidate', properties: { digest: digest2, environment: 'PROD' } }, { type: 'Candidate', properties: { digest, notes: 'ok' } }] }, { gid: DEL });
    dl = await app.events(DEL);
    check(r.status === 200 && (dl.match(/:node-set "Candidate:b+"/g) || []).length === 2 && /:node-set "c7" \{[^}]*"notes" "ok"/.test(dl),
      'the same key again merges into the same node — the one given an id by key, and one stored with its own id');
    // a type's identity names ONE node: two ids with one key are refused, in one patch or against a stored node
    const digest3 = 'c'.repeat(64);
    r = await send({ id: 'k2b', nodes: [cand('c10', { ...full, digest: digest3 }), cand('c11', { ...full, digest: digest3 })] }, { gid: DEL });
    check(r.status === 422 && r.body.error === 'identity-taken' && JSON.stringify(r.body.detail) === JSON.stringify([['Candidate', 'digest', digest3, ['c10', 'c11']]]),
      'two nodes with the same digest and different ids: refused, named (' + JSON.stringify(r.body).slice(0, 160) + ')');
    r = await send({ id: 'k2c', nodes: [cand('c12', full)] }, { gid: DEL });
    check(r.status === 422 && r.body.error === 'identity-taken' && JSON.stringify(r.body.detail) === JSON.stringify([['Candidate', 'digest', digest, ['c7', 'c12']]]),
      'a new id with a stored node\'s digest: refused, naming the holder');
    check(!/"c1[012]"/.test(await app.events(DEL)), 'and nothing of them is stored');
    r = await send({ id: 'k3', nodes: [{ type: 'Release', properties: { name: 'x' } }] }, { gid: DEL });
    check(r.status === 400 && /declares no identity/.test(r.body.error), 'a type with no identity cannot be named by a key: 400');
    r = await send({ id: 'k4', edges: [{ from: 'c7', relation: 'ships-in', to: 'r2', properties: { approved: true } }] }, { gid: DEL });
    check(r.status === 422 && r.body.error === 'too-many-links', 'a second ships-in from one Candidate: refused (max 1) — ' + JSON.stringify(r.body).slice(0, 120));
    r = await send({ id: 'k5', edges: [{ from: { type: 'Candidate', key: digest2 }, relation: 'ships-in', to: 'r2', properties: {} }] }, { gid: DEL });
    check(r.status === 422 && r.body.error === 'edge-misfit' && /approved/.test(JSON.stringify(r.body.detail)), 'an edge missing its required field: refused, named');
    const rs = (await post('api/schema', { graph: DEL })).body.relations || {};
    check(rs['ships-in'] && rs['ships-in'].required.includes('approved') && rs['ships-in']['x-rules'][0].max === 1 && rs.approves === undefined,
      'the schema has each relation\'s edge fields and rules (' + JSON.stringify(rs).slice(0, 120) + ')');
    // the feed: what changed since a head, in the patch's shape — another system reads what it would write
    r = await send({ id: 'k6', remove: { edges: [{ from: 'c7', relation: 'ships-in', to: 'r1' }] } }, { gid: DEL });
    const fd = (await post('api/changes', { graph: DEL, since: head0 })).body;
    const kb = (fd.nodes || []).find((n) => n.id === 'Candidate:' + digest2);
    check(kb && kb.type === 'Candidate' && kb.properties.environment === 'PROD' && kb.properties.digest === digest2,
      'the feed has the node as it stands: type, properties');
    check(fd.removed && fd.removed.edges.some((e) => e.from === 'c7' && e.relation === 'ships-in' && e.to === 'r1') && !fd.edges.some((e) => e.from === 'c7'),
      'and the edge removed since, under removed');
    check(fd.head === r.body.head && (await post('api/changes', { graph: DEL, since: fd.head })).body.nodes.length === 0, 'read again from its head: nothing new');

    // gzip both ways; big bodies are read as they arrive, cut at [:server :max-request-mb] (after gunzip)
    const gz = (body) => fetch(app.base + 'api/patch', { method: 'POST',
      headers: { authorization: 'Bearer secret', 'content-type': 'application/json', 'content-encoding': 'gzip' },
      body: zlib.gzipSync(Buffer.from(JSON.stringify(body))) });
    r = await gz({ graph: G, id: 'gz1', nodes: [{ id: 'zipped', type: 'Concept', title: 'Пришёл в gzip' }] });
    check(r.status === 200 && (await r.json()).stored === true, 'a gzipped patch (Content-Encoding: gzip) is read');
    const big = await fetch(app.base + 'api/schema', { method: 'POST', headers: { authorization: 'Bearer secret', 'content-type': 'application/json', 'accept-encoding': 'gzip' },
      body: JSON.stringify({ graph: DEL }) });
    const bigBody = await big.text();
    check(big.headers.get('content-encoding') === 'gzip' && JSON.parse(bigBody).types, 'answers go gzipped to a client that takes it');
    const many = (n) => ({ graph: 'urn:test:small', id: 'big' + n, create: { title: 'Мал' },
      nodes: Array.from({ length: n }, (_, i) => ({ id: 'n' + i, type: 'Concept', title: 'Узел номер ' + i, definition: 'x'.repeat(200) })) });
    const toSmall = (body, zip) => fetch(small.base + 'api/patch', { method: 'POST',
      headers: { authorization: 'Bearer secret', 'content-type': 'application/json', ...(zip ? { 'content-encoding': 'gzip' } : {}) },
      body: zip ? zlib.gzipSync(Buffer.from(JSON.stringify(body))) : JSON.stringify(body) });
    r = await toSmall(many(8000), false);
    check(r.status === 413, 'past [:server :max-request-mb] (1 MB here): 413');
    const zipped = zlib.gzipSync(Buffer.from(JSON.stringify(many(8000))));
    r = await toSmall(many(8000), true);
    check(r.status === 413 && zipped.length < 1024 * 1024, `a small zip of a body past the limit is cut too (${Math.round(zipped.length / 1024)} KB zipped): 413`);
    r = await toSmall(many(1000), true);
    check(r.status === 200, 'under the limit, zipped: stored');

    // one token per client: its writes carry its name; an unknown token is refused
    {
      const as = (token, body) => fetch(clients.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer ' + token, 'content-type': 'application/json' }, body: JSON.stringify(body) });
      check((await as('tok-billing', { graph: 'urn:test:who', id: 'w1', create: { title: 'Кто' }, nodes: [{ id: 'a', type: 'Concept', title: 'A' }] })).status === 200
            && (await as('tok-crm', { graph: 'urn:test:who', id: 'w2', nodes: [{ id: 'b', type: 'Concept', title: 'B' }] })).status === 200
            && (await as('secret', { graph: 'urn:test:who', id: 'w3', nodes: [{ id: 'c', type: 'Concept', title: 'C' }] })).status === 200,
        'two clients and the single token write');
      const who = await clients.events('urn:test:who');
      check(/:ev\/id "w1"[^}]*:ev\/actor "billing"/.test(who) && /:ev\/id "w2"[^}]*:ev\/actor "crm"/.test(who) && /:ev\/id "w3"[^}]*:ev\/actor "api"/.test(who),
        'each write is recorded under its client\'s name (the single token as api)');
      check((await as('tok-revoked', { graph: 'urn:test:who', id: 'w4', nodes: [{ id: 'd', title: 'D' }] })).status === 401, 'a token no client holds: 401');
    }

    // a graph that is not there any more
    await app.op('delete', { graph: G });
    r = await send({ id: 'p9', nodes: [{ id: 'a', title: 'A' }] });
    check(r.status === 410, 'a deleted graph: 410');
  } catch (e) {
    console.log('CHECK CRASHED', e.message); failures++;
  } finally {
    await Promise.all([app.stop(), off.stop(), small.stop(), clients.stop(), stamped.stop(), opened.stop(), closed.stop()]);
  }
  console.log(failures ? `PATCH CHECK FAILED: ${failures}` : 'PATCH CHECK OK');
  process.exit(failures ? 1 : 0);
})();
