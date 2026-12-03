// LOCAL validation (POST /api/schema): the ontology as one JSON Schema document,
// compiled by a standard validator (ajv, draft 2020-12) — a patch checked before
// it is sent: each node by its type, each edge by its relation, the domain and
// range of ends named {type, key} (an interface spelled out as the types
// implementing it). Where the schema speaks it AGREES with POST /api/validate
// (the server's full check); an end given as an id is validate's alone. The
// version: ETag, If-None-Match → 304, `version` → {unchanged}. No browser.
// Usage: node test/schema-check.js (it starts the server: test/lib/app.js)
const { startApp } = require('./lib/app');
const Ajv2020 = require('ajv/dist/2020');
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const app = await startApp({});
  const O = 'urn:test:schema:onto';
  const D = 'urn:test:schema:data';
  const post = async (path, body, headers = {}) => {
    const r = await fetch(app.base + path, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });
    return { status: r.status, headers: r.headers, body: r.status === 304 ? null : await r.json().catch(() => null) };
  };
  try {
    let r = await post('api/patch', { graph: O, id: 'o1', create: { title: 'Releases', ontology: 'ontology' },
      nodes: [{ id: 'Shippable', type: 'interface', title: 'Shippable' },
              { id: 'Candidate', title: 'Candidate', properties: { identity: 'digest', fields: { digest: { value: 'text', required: true }, version: { value: 'integer', min: 1 } } } },
              { id: 'Hotfix', title: 'Hotfix', properties: { identity: 'code', fields: { code: { value: 'text', required: true } } } },
              { id: 'Release', title: 'Release', properties: { identity: 'name', fields: { name: { value: 'text', required: true } } } },
              { id: 'Team', title: 'Team' }],
      edges: [{ from: 'Candidate', relation: 'implements', to: 'Shippable' }, { from: 'Hotfix', relation: 'implements', to: 'Shippable' },
              { from: 'Shippable', relation: 'ships-in', to: 'Release', label: 'ships in', properties: { fields: { approved: { value: 'boolean', required: true } } } },
              { from: 'Team', relation: 'owns', to: 'Release', label: 'owns' }] });
    check(r.status === 200, 'an ontology with an interface two types implement (' + JSON.stringify(r.body).slice(0, 100) + ')');
    r = await post('api/patch', { graph: D, id: 'd1', create: { title: 'Delivery', ontology: O },
      nodes: [{ id: 'r1', type: 'Release', title: 'R1', properties: { name: 'r-1' } }, { id: 't1', type: 'Team', title: 'T1' }] });
    check(r.status === 200, 'a data graph bound to it');

    r = await post('api/schema', { graph: D });
    const doc = r.body;
    const version = doc['x-version'];
    check(r.status === 200 && /^[0-9a-f]{16}$/.test(version) && doc.$id === 'urn:loretile:schema:' + version && r.headers.get('etag') === `"${version}"`,
      'the schema: versioned in $id, x-version and the ETag (' + version + ')');
    // x-version, x-rules, x-enum-labels and the types/relations maps are annotations ajv's strict mode would refuse
    const ajv = new Ajv2020({ strict: false, allErrors: true });
    const valid = ajv.compile(doc);
    const edgeOnly = ajv.getSchema(doc.$id + '#/$defs/edge');
    check(typeof valid === 'function' && typeof edgeOnly === 'function', 'ajv (draft 2020-12) compiles the document, and $defs/edge alone');

    // each case: what ajv says, what /api/validate says against the stored graph
    const C = (id, props) => ({ id, type: 'Candidate', title: id, properties: props });
    const cases = [
      ['a valid patch: new nodes whole, keyed ends', true, {
        nodes: [C('c1', { digest: 'd1', version: 1 }), { id: 'h1', type: 'Hotfix', title: 'H1', properties: { code: 'h-1' } }],
        edges: [{ from: { type: 'Candidate', key: 'd1' }, relation: 'ships-in', to: { type: 'Release', key: 'r-1' }, properties: { approved: true } }] }],
      ['a subtype end: a Hotfix implements Shippable', true, {
        nodes: [{ id: 'h2', type: 'Hotfix', title: 'H2', properties: { code: 'h-2' } }],
        edges: [{ from: { type: 'Hotfix', key: 'h-2' }, relation: 'ships-in', to: { type: 'Release', key: 'r-1' }, properties: { approved: false } }] }],
      ['a node named by its key, no id', true, { nodes: [{ type: 'Candidate', title: 'K', properties: { digest: 'd9' } }] }],
      ['a keyed from outside the domain (a Release ships in)', false, {
        edges: [{ from: { type: 'Release', key: 'r-1' }, relation: 'ships-in', to: { type: 'Release', key: 'r-1' }, properties: { approved: true } }] }],
      ['a keyed to outside the range (ships in a Candidate)', false, {
        nodes: [C('c2', { digest: 'd2' })],
        edges: [{ from: { type: 'Candidate', key: 'd2' }, relation: 'ships-in', to: { type: 'Candidate', key: 'd2' }, properties: { approved: true } }] }],
      ['an unknown type', false, { nodes: [{ id: 'x1', type: 'Nope', title: 'X' }] }],
      ['an unknown relation', false, { nodes: [C('c3', { digest: 'd3' })], edges: [{ from: 'c3', relation: 'nope', to: 'r1' }] }],
      ['a property of the wrong kind', false, { nodes: [C('c4', { digest: 'd4', version: 'one' })] }],
      ['a property below its minimum', false, { nodes: [C('c5', { digest: 'd5', version: 0 })] }],
      ['an undeclared property', false, { nodes: [C('c6', { digest: 'd6', colour: 'red' })] }],
      ['a stray field beside a node\'s own', false, { nodes: [{ ...C('c7', { digest: 'd7' }), owner: 'x' }] }],
      ['an edge field of the wrong kind', false, {
        nodes: [C('c8', { digest: 'd8' })], edges: [{ from: 'c8', relation: 'ships-in', to: 'r1', properties: { approved: 'yes' } }] }],
      ['a keyed end of a type with no identity', false, { edges: [{ from: { type: 'Team', key: 'T1' }, relation: 'owns', to: 'r1' }] }],
      ['a node with no id and no identity value', false, { nodes: [{ type: 'Candidate', title: 'K', properties: { version: 2 } }] }],
    ];
    for (const [name, expected, patch] of cases) {
      const local = valid(patch);
      const v = await post('api/validate', { graph: D, ...patch });
      check(local === expected && v.status === 200 && v.body.ok === expected,
        `${name}: schema ${local}, /api/validate ${v.body && v.body.ok}` + (local ? '' : ' — ' + ajv.errorsText(valid.errors).slice(0, 90)));
    }
    // ends by id: the schema cannot see their types — /api/validate alone refuses
    const byId = { nodes: [C('c9', { digest: 'd9x' })], edges: [{ from: 't1', relation: 'ships-in', to: 'r1', properties: { approved: true } }] };
    r = await post('api/validate', { graph: D, ...byId });
    check(valid(byId) === true && r.body.ok === false && r.body.items[1].problems[0].rule === 'relation-not-allowed',
      'an end given as an id outside the domain: the schema lets it by (it says so), /api/validate refuses it');
    check(/api\/validate/.test(doc.$defs.edge.description) && /node id/.test(doc.description), 'and the schema says what it leaves to /api/validate');
    check(edgeOnly({ from: { type: 'Hotfix', key: 'h' }, relation: 'ships-in', to: 'r1' }) === true
          && edgeOnly({ from: { type: 'Release', key: 'r-1' }, relation: 'ships-in', to: 'r1' }) === false, 'the per-edge schema checks one edge');
    // what only validate checks: a new node's required fields, an end that does not exist
    r = await post('api/validate', { graph: D, nodes: [{ id: 'c10', type: 'Candidate', title: 'C10', properties: { version: 3 } }] });
    check(valid({ nodes: [{ id: 'c10', type: 'Candidate', title: 'C10', properties: { version: 3 } }] }) && r.body.ok === false,
      'a new node lacking a required field: a merge might be adding to a stored one — /api/validate knows which');
    check(ajv.compile(doc.types.Candidate)({ version: 3 }) === false, 'and `types` holds the type as a new node meets it (required included)');

    // the version, the cheap re-check
    r = await post('api/schema', { graph: D, version });
    check(r.status === 200 && r.body.unchanged === true && r.body.version === version && r.headers.get('etag') === `"${version}"`, 'version current: {unchanged}');
    r = await post('api/schema', { graph: D }, { 'if-none-match': `"${version}"` });
    check(r.status === 304, 'If-None-Match with the version: 304');
    r = await post('api/schema', { ontology: O });
    check(r.status === 200 && r.body['x-version'] === version, 'the ontology graph by itself: the same schema, the same version');
    await post('api/patch', { graph: D, id: 'd2', nodes: [{ id: 'r2', type: 'Release', title: 'R2', properties: { name: 'r-2' } }] });
    check((await post('api/schema', { graph: D, version })).body.unchanged === true, 'a data node written: unchanged');
    await post('api/patch', { graph: O, id: 'o2', nodes: [{ id: 'Release', properties: { identity: 'name', fields: { name: { value: 'text', required: true, max: 20 } } } }] });
    await post('api/patch', { graph: D, id: 'd3', set: { ontology: 'latest' } });
    r = await post('api/schema', { graph: D, version });
    check(r.status === 200 && r.body['x-version'] && r.body['x-version'] !== version && r.body.types.Release.properties.name.maxLength === 20,
      'the ontology changed and taken: a new version, the whole document');
    r = await post('api/schema', { graph: D }, { 'if-none-match': `"${version}"` });
    check(r.status === 200 && r.body.$defs, 'the old ETag: the new document');
  } catch (e) {
    console.log('CHECK CRASHED', e.stack); failures++;
  } finally {
    await app.stop();
  }
  console.log(failures ? `SCHEMA CHECK FAILED: ${failures}` : 'SCHEMA CHECK OK');
  process.exit(failures ? 1 : 0);
})();
