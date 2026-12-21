// MCP for agents on the server (loretile.server.mcp): POST /api/mcp with the
// server's [:mcp :token] as a Bearer — list the graphs, read one, and with
// [:mcp :writes] create a graph and change it through the same guard as an
// author's edit. No browser.
// Usage: node test/server-mcp-check.js (it starts the server: test/lib/app.js)
const { startApp } = require('./lib/app');
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const client = (base, token = 'secret') => {
  let n = 0;
  const post = (body, t = token) => fetch(base + 'api/mcp', {
    method: 'POST', headers: { 'content-type': 'application/json', accept: 'application/json, text/event-stream', ...(t ? { authorization: 'Bearer ' + t } : {}) },
    body: JSON.stringify(body),
  });
  const rpc = async (method, params) => (await (await post({ jsonrpc: '2.0', id: ++n, method, params })).json());
  const call = async (name, args = {}) => {
    const r = (await rpc('tools/call', { name, arguments: args })).result;
    return { text: r.content[0].text, error: !!r.isError };
  };
  return { post, rpc, call };
};

(async () => {
  const app = await startApp({ demos: true, config: ':mcp {:token "secret" :writes true}' });
  const ro = await startApp({ config: ':mcp {:token "secret"}' });
  const off = await startApp({});
  const closed = await startApp({ env: { MCP_OPEN: 'false' } });
  const agents = await startApp({ config: ':mcp {:writes true :clients {"planner" "tok-planner"}}' });
  try {
    const { post, rpc, call } = client(app.base);
    // the door
    check((await post({ jsonrpc: '2.0', id: 1, method: 'ping' }, null)).status === 401, 'no token: 401');
    check((await post({ jsonrpc: '2.0', id: 1, method: 'ping' }, 'wrong')).status === 401, 'a wrong token: 401');
    check((await fetch(app.base + 'api/mcp', { headers: { authorization: 'Bearer secret' } })).status === 405, 'GET: 405 (no event stream)');
    check((await client(off.base).post({ jsonrpc: '2.0', id: 1, method: 'ping' }, null)).status === 200, 'no [:mcp :token]: open by default');
    check((await client(closed.base).post({ jsonrpc: '2.0', id: 1, method: 'ping' }, null)).status === 404, 'MCP_OPEN=false and no token: the endpoint is absent');

    // the protocol
    const init = await rpc('initialize', { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'check', version: '1' } });
    check(init.result.protocolVersion === '2025-06-18' && /list-graphs first/.test(init.result.instructions), 'initialize: the version asked for, instructions');
    check(/DESIGNING AN ONTOLOGY/.test(init.result.instructions) && /narrows/i.test(init.result.instructions) && /FILLING A GRAPH/.test(init.result.instructions),
      'the instructions carry the design principles (loretile.design)');
    check((await post({ jsonrpc: '2.0', method: 'notifications/initialized' })).status === 202, 'a notification: 202, no body');
    const tools = (await rpc('tools/list')).result.tools;
    const names = tools.map((t) => t.name);
    check(['list-graphs', 'describe-ontology', 'search-nodes', 'open-node', 'list-edges', 'list-nodes', 'check-cqs', 'check-model', 'change', 'create-graph'].every((x) => names.includes(x)),
      `the tools: reads and writes (${names.join(', ')})`);
    check(!names.includes('read-source') && tools.find((t) => t.name === 'open-node').inputSchema.required.includes('graph'),
      'no source-document tools here; every graph tool takes the graph');
    const roNames = (await client(ro.base).rpc('tools/list')).result.tools.map((t) => t.name);
    check(roNames.includes('search-nodes') && !roNames.includes('change') && !roNames.includes('create-graph'), 'without [:mcp :writes] no write tool is offered');

    // reads
    const SQL = 'urn:loretile:demo:sql';
    check((await call('list-graphs')).text.includes(SQL), 'list-graphs names the demo graphs by URN');
    check(/requires|требует/.test((await call('describe-ontology', { graph: SQL })).text), 'describe-ontology on a graph');
    const found = await call('search-nodes', { graph: SQL, query: 'JOIN' });
    check(/^join — /m.test(found.text), 'search-nodes finds a topic: ' + found.text.split('\n')[0]);
    check(/JOIN/.test((await call('open-node', { graph: SQL, id: 'join' })).text), 'open-node reads it');
    const none = await call('open-node', { graph: 'urn:test:nowhere', id: 'x' });
    check(none.error && /No graph urn:test:nowhere/.test(none.text), 'a graph the server does not hold: an error, said plainly');

    // traversal (wiki/Views.md): the steps over MCP and as graph ops, a saved view
    const near = await call('expand-node', { graph: SQL, id: 'join' });
    check(!near.error && /topics in the scene/.test(near.text) && /Links among them/.test(near.text), 'expand-node: a node and its neighbours: ' + near.text.split('\n')[0]);
    const chain = await call('find-paths', { graph: SQL, from: 'join', to: 'select' });
    check(!chain.error && /shortest chains|no path within/.test(chain.text), 'find-paths answers: ' + chain.text.split('\n').filter((l) => l.startsWith('path:'))[0]);
    const op = (o, body) => fetch(app.base + 'api/graph/' + o, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ graph: SQL, ...body }) });
    const sc = await (await op('expand', { id: 'join', limit: 3 })).json();
    check(sc.scene.ids[0] === 'join' && sc.scene.ids.length <= 4 && sc.nodes.some(([id]) => id === 'join') && Array.isArray(sc.edges),
      'POST /api/graph/expand: a window\'s rows and the scene');
    check((await op('expand', { id: 'join', relaton: 'x' })).status === 400, 'a misspelt step argument: 400');
    const saved = await (await op('view-save', { view: { title: 'Вокруг JOIN', recipe: [{ step: 'expand', id: 'join' }], pinned: true } })).json();
    const back = await (await fetch(app.base + 'api/saved-view', { method: 'POST', body: JSON.stringify({ id: saved.id }) })).json();
    // every view is kept as its query since 2026-12-20 (scenes/checked): the expand step is its text
    check(back.graph === SQL && back.recipe[0].step === 'query' && /join/.test(back.recipe[0].text || ''), 'view-save, and /api/saved-view reads it by its id (kept as its query)');
    check((await call('list-views', { graph: SQL })).text.includes(saved.id) && /topics in the scene/.test((await call('open-view', { id: saved.id })).text),
      'list-views names the pinned view, open-view replays it');
    check((await (await op('views', {})).json()).some((v) => v.id === saved.id), 'POST /api/graph/views lists it');
    check((await op('view-delete', { id: saved.id })).status === 200 && (await fetch(app.base + 'api/saved-view', { method: 'POST', body: JSON.stringify({ id: saved.id }) })).status === 404,
      'view-delete: gone');

    // writes: a graph, a change, a refusal
    const G = 'urn:test:agent';
    check(!(await call('create-graph', { graph: G, title: 'Из агента' })).error, 'create-graph makes a graph under its URN');
    check((await call('create-graph', { graph: G, title: 'Ещё раз' })).error, 'a URN taken: refused');
    check((await call('create-graph', { graph: 'agent', title: 'x' })).error, 'not a URN: refused');
    const ch = await call('change', { graph: G, nodes: [{ id: 'x', type: 'Concept', title: 'Икс', definition: 'Узел от агента.' }, { id: 'y', type: 'Concept', title: 'Игрек' }],
                                      edges: [{ from: 'y', relation: 'requires', to: 'x' }] });
    check(!ch.error && /has 2 events/.test(ch.text), 'change stores one change (a patch: nodes and edges in JSON): ' + ch.text);
    check(/Икс/.test((await call('list-nodes', { graph: G })).text), 'and the graph reads it back');
    check(/:ev\/actor "mcp"/.test(await app.events(G)), 'the change is the agent\'s (:ev/actor "mcp")');
    // reviewed (fold/reviewed?): what an agent wrote is unreviewed; a person's mark is read back, and asked for alone
    check(/Икс \[Concept\] · not reviewed/.test((await call('list-nodes', { graph: G })).text), 'list-nodes says what no person reviewed');
    const mark = await (await app.append(G, `[{:ev/id "rv1" :ev/ns "${G}" :ev/actor "a-vera" :ev/ts 1792540800000 :ev/type :change :ops [[:node-set "x" {:reviewed true}] [:edge-set "y" :requires "x" {:reviewed true}]]}]`)).text();
    check(!/:error/.test(mark), 'a person marks Икс and its link reviewed (through the app\'s append): ' + mark.slice(0, 120));
    check(/reviewed by a-vera on 2026-10-21/.test((await call('open-node', { graph: G, id: 'x' })).text), 'open-node: reviewed by whom, when');
    const onlyRev = (await call('list-nodes', { graph: G, reviewed: true })).text;
    check(/Икс/.test(onlyRev) && !/Игрек/.test(onlyRev), 'list-nodes reviewed: true reads only what a person reviewed: ' + onlyRev);
    check(/· reviewed by a-vera/.test((await call('list-edges', { graph: G, reviewed: true })).text), 'list-edges reviewed: true');
    check(!/^y — /m.test((await call('search-nodes', { graph: G, query: 'Игрек', reviewed: true })).text) && /^y — /m.test((await call('search-nodes', { graph: G, query: 'Игрек' })).text), 'search-nodes reviewed: true');
    const agentMark = await (await app.append(G, `[{:ev/id "rv2" :ev/ns "${G}" :ev/actor "mcp" :ev/ts 1 :ev/type :change :ops [[:node-set "y" {:reviewed true}]]}]`)).text();
    check(/:error/.test(agentMark), 'only a person marks a review');
    check(!(await call('change', { graph: G, nodes: [{ id: 'x', definition: 'Иначе.' }] })).error && /Икс \[Concept\] · not reviewed/.test((await call('list-nodes', { graph: G })).text),
      'an agent\'s change to it: unreviewed again');
    // conversations (2026-12-16): what people discuss beside the graph — open ones by default;
    // list-questions (prompts written before) reads the same; an agent starts one with writes on
    check(['list-conversations', 'search-conversations', 'open-conversation', 'list-questions', 'start-conversation', 'reply-to-conversation'].every((n) => names.includes(n))
      && /list-conversations/.test(init.result.instructions), 'the conversation tools are offered, and the instructions name them');
    const vera = { id: 'a-vera', name: 'Вера' };
    const st = await (await app.op('conversations', { graph: G, op: 'start', target: { kind: 'node', id: 'x' }, text: 'Кто владелец?', author: vera })).json();
    const st2 = await (await app.op('conversations', { graph: G, op: 'start', target: { kind: 'node', id: 'y' }, text: 'Какой срок?', author: vera })).json();
    await app.op('conversations', { graph: G, op: 'resolve', id: st2.id, author: vera });
    const open = (await call('list-conversations', { graph: G })).text;
    check(new RegExp('^' + st.id + ' — \\[open\\] on node «Икс» \\(x\\) · 1 message').test(open) && !/Какой срок/.test(open), 'list-conversations: the open ones, each with what it is on: ' + open);
    check(/Какой срок/.test((await call('list-conversations', { graph: G, status: 'all' })).text), 'status: all — the resolved too');
    check(/^- Вера, \d{4}-\d\d-\d\d: Кто владелец\?$/m.test((await call('open-conversation', { graph: G, id: st.id })).text), 'open-conversation: every message, by name');
    check((await call('list-questions', { graph: G })).text === open, 'list-questions: the same as list-conversations');
    const said = await call('reply-to-conversation', { graph: G, id: st.id, text: 'Команда платежей' });
    check(!said.error && /- mcp, .*: Команда платежей/.test(said.text), 'an agent replies, under its name: ' + said.text);
    // search-conversations: words (and meaning where the server keeps vectors), the agent's reply found at once
    const sought = (await call('search-conversations', { graph: G, query: 'платежей' })).text;
    check(new RegExp('^' + st.id + ' — \\[open\\] on node «Икс»').test(sought) && /matched: words: платежей · mcp: «Команда платежей»/.test(sought) && !/Какой срок/.test(sought),
      'search-conversations: the one that says it, why, the message quoted: ' + sought);
    check(/Какой срок/.test((await call('search-conversations', { graph: G, query: 'срок', status: 'resolved' })).text), 'status: resolved');
    const tdefs = (await rpc('tools/list')).result.tools;
    const scope = (n) => tdefs.find((t) => t.name === n).inputSchema.properties.scope.enum.join();
    check(scope('list-conversations') === 'graph' && scope('search-conversations') === 'graph,all', 'no map here: scope graph (or every graph)');
    const cycle = await call('change', { graph: G, edges: [{ from: 'x', relation: 'requires', to: 'y' }] });
    check(cycle.error && /Refused, nothing stored/.test(cycle.text), 'a change the guard refuses (a cycle) stores nothing: ' + cycle.text.slice(0, 120));
    check((await call('change', { graph: G, edges: [{ from: 'x' }] })).error, 'an edge with no relation: an error, nothing stored');

    // an ontology graph, and a graph bound to it by a copy
    const O = 'urn:test:shop';
    check(!(await call('create-graph', { graph: O, title: 'Магазин', ontology: 'ontology' })).error, 'create-graph: an ontology graph');
    check((await call('create-graph', { graph: 'urn:test:early', title: 'Рано', ontology: O })).error, 'an ontology with no type yet cannot be taken');
    await call('change', { graph: O, nodes: [{ id: 'process', title: 'процесс' }, { id: 'role', title: 'роль' }],
                           edges: [{ from: 'role', relation: 'performs', to: 'process', label: 'выполняет' }] });
    const bound = await call('create-graph', { graph: 'urn:test:shop-data', title: 'Данные магазина', ontology: O });
    check(!bound.error, 'create-graph bound to it: ' + bound.text);
    // a typed ontology: describe-ontology names what a node of each type must hold
    await call('change', { graph: O, nodes: [{ id: 'Named', type: 'interface', title: 'Named', properties: { fields: { name: { value: 'text', required: true } } } }],
                           edges: [{ from: 'role', relation: 'implements', to: 'Named' }] });
    check(/The ontology calculates/.test((await call('check-model', { graph: O })).text), 'check-model judges the model');
    const desc = (await call('describe-ontology', { graph: O })).text;
    check(/interfaces/.test(desc) && /- role \(implements Named\)/.test(desc) && /name: text, required — from Named/.test(desc),
      'describe-ontology lists interfaces and each type\'s calculated fields: ' + desc.split('\n').filter((l) => /role|name:/.test(l)).join(' / '));
    // validate-json: JSON checked against the ontology before a write, the same answer as POST /api/validate
    const vargs = { ontology: O, type: 'role', objects: [{ name: 'кассир' }, { nmae: 'x' }] };
    const vt = await call('validate-json', vargs);
    const vbody = await (await fetch(app.base + 'api/validate', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(vargs) })).json();
    const vans = JSON.parse(vt.text);
    check(!vt.error && vans.ok === false && vans.items[0].ok && vans.items[1].problems.map((p) => p.rule).sort().join() === 'required,unknown-field'
          && JSON.stringify(vans) === JSON.stringify(vbody),
      'validate-json: every problem of each object, the answer POST /api/validate gives (' + vt.text.slice(0, 160) + ')');
    check(!tools.find((t) => t.name === 'validate-json').inputSchema.required, 'validate-json takes the graph or an ontology, neither required alone');
    check(/:ontology "urn:test:shop"/.test(await app.events('urn:test:shop-data')) && /process/.test((await call('describe-ontology', { graph: 'urn:test:shop-data' })).text),
      'the bound graph carries the ontology\'s copy and speaks its types');
    // one token per agent: its writes carry its name
    {
      const c2 = client(agents.base, 'tok-planner');
      await c2.rpc('initialize', { protocolVersion: '2025-06-18', capabilities: {} });
      const made = await c2.call('create-graph', { graph: 'urn:test:planned', title: 'План' });
      check(!made.error && /:ev\/actor "planner"/.test(await agents.events('urn:test:planned')), 'an agent\'s write is recorded under its name');
      check((await client(agents.base, 'tok-nobody').post({ jsonrpc: '2.0', id: 1, method: 'ping' })).status === 401, 'a token no agent holds: 401');
    }
  } catch (e) {
    console.log('CHECK CRASHED', e.message); failures++;
  } finally {
    await Promise.all([app.stop(), ro.stop(), off.stop(), agents.stop(), closed.stop()]);
  }
  console.log(failures ? `SERVER MCP CHECK FAILED: ${failures}` : 'SERVER MCP CHECK OK');
  process.exit(failures ? 1 : 0);
})();
