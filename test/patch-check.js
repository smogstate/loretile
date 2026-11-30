// Writes from outside in plain JSON (loretile.server.patch): POST /api/patch
// with the server's [:api :token] and the graph IN THE BODY (no id in a URL:
// a queue message is a whole request) — nodes and edges become ONE change
// event, judged by the graph's rules; a resend is stored once; base guards
// against lost updates; POST /api/changes reads it back. No browser.
// Usage: node test/patch-check.js (it starts the server: test/lib/app.js)
const { startApp } = require('./lib/app');
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({ config: ':api {:token "secret"}' });
  const off = await startApp({});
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
    check((await send({ id: 'p0' }, { base: off.base })).status === 404, 'no [:api :token]: the endpoint is absent');
    check((await send('not json')).status === 400, 'a body that is not JSON: 400');
    check((await send({ nodes: [{ id: 'a' }] })).status === 400, 'no request id: 400 (a resend must be recognisable)');
    check((await send({ id: 'p0', edges: [{ from: 'a', to: 'b' }] })).status === 400, 'an edge with no relation: 400');
    const missing = await send({ id: 'p0', nodes: [{ id: 'a', title: 'A' }] });
    check(missing.status === 404 && /create/.test(missing.body.error), 'a graph the server does not hold, no "create": 404');

    // a graph started by a patch, nodes and edges in it
    const first = { id: 'p1', create: { title: 'Синхронизация' },
                    nodes: [{ id: 'select', type: 'definition', title: 'SELECT', definition: 'Выбирает столбцы.' },
                            { id: 'join', type: 'procedure', title: 'JOIN', definition: 'Склеивает строки двух таблиц.' }],
                    edges: [{ from: 'join', relation: 'requires', to: 'select' }] };
    let r = await send(first);
    check(r.status === 200 && r.body.stored === true && r.body.head === 1, 'create + nodes + edges: ONE event, stored (' + JSON.stringify(r.body) + ')');
    const log = await app.events(G);
    check(/:ev\/id "p1"/.test(log) && /:ev\/actor "api"/.test(log) && /:kind :procedure/.test(log) && /:status :accepted/.test(log),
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
    const changes = (await post('api/changes', { graph: G, since: 1 })).body;
    check(JSON.stringify(changes).includes('select') && changes.head.seq === 2, 'POST /api/changes reads it back: what changed after event 1, and the head');
    check((await post('api/changes', { graph: G, since: 1 }, { token: null })).status === 401 && (await post('api/changes', { since: 1 })).status === 400,
      'changes: the same token; the graph named in the body');
    check((await fetch(app.base + 'api/patch', { headers: { authorization: 'Bearer secret' } })).status === 405, 'GET /api/patch: 405');
    check((await post('api/patch', { id: 'nograph', nodes: [{ id: 'a', title: 'A' }] })).status === 400, 'a patch naming no graph: 400');

    // the graph's rules
    r = await send({ id: 'p4', edges: [{ from: 'select', relation: 'requires', to: 'join' }] });
    check(r.status === 422 && r.body.error === 'requires-cycle', 'a cycle: 422, the reason named (' + JSON.stringify(r.body) + ')');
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
    r = await send({ id: 'p6', nodes: [{ id: 'where', type: 'definition', title: 'WHERE' }], edges: [{ from: 'where', relation: 'requires', to: 'select' }] });
    r = await send({ id: 'p7', remove: { edges: [{ from: 'where', relation: 'requires', to: 'select' }], nodes: ['where'] } });
    check(r.status === 200 && r.body.stored, 'removals: an edge, then its node');
    r = await send({ id: 'p8', propose: true, nodes: [{ id: 'having', type: 'definition', title: 'HAVING' }] });
    check(r.status === 200 && /:status :proposed/.test(await app.events(G)), 'propose: the nodes wait for an author, as proposals');

    // a graph that is not there any more
    await fetch(`${app.base}api/graphs/${encodeURIComponent(G)}`, { method: 'DELETE' });
    r = await send({ id: 'p9', nodes: [{ id: 'a', title: 'A' }] });
    check(r.status === 410, 'a deleted graph: 410');
  } catch (e) {
    console.log('CHECK CRASHED', e.message); failures++;
  } finally {
    await Promise.all([app.stop(), off.stop()]);
  }
  console.log(failures ? `PATCH CHECK FAILED: ${failures}` : 'PATCH CHECK OK');
  process.exit(failures ? 1 : 0);
})();
