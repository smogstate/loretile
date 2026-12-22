// The evals' scorer, proven without a model: synthetic ontology graphs (in the
// server's rows encoding, as POST api/graph/rows answers) against the cew case.
// Usage: node test/evals/score-test.js (in make test)
const assert = require('assert');
const { norm, fromRows, score, failed } = require('./score');
const kase = require('./cases/cew.json');

// rows as the server writes them: string keys «'k», keywords «:k»
const q = (o) => Object.fromEntries(Object.entries(o).map(([k, v]) => ["'" + k, v && typeof v === 'object' && !Array.isArray(v) ? q(v) : v]));
const node = (id, title, fields, kind) => [id, 'concepts', { id, title, status: ':accepted', ...(kind ? { kind: ':' + kind } : {}),
  ...(fields ? { properties: q({ fields: Object.fromEntries(fields.map((f) => [f, { value: 'text', required: true }])) }) } : {}) }];
const edge = (from, type, to, label) => ['accepted', { from, type: ':' + type, to, ...(label ? { label } : {}) }];
const rows = (nodes, edges) => JSON.stringify({ head: 1, nodes, edges });

const FIELDS = {
  borrower: ['Borrower', ['borrower-id', 'name', 'borrower-type', 'customer-status']],
  'portfolio-segment': ['Portfolio segment', ['segment-code', 'name', 'segment-kind']],
  indicator: ['Indicator', ['indicator-code', 'name', 'unit']],
  threshold: ['Threshold', ['threshold-id', 'limit-value', 'direction', 'severity']],
  signal: ['Signal', ['signal-id', 'observed-value', 'observed-at']],
  alert: ['Alert', ['alert-id', 'raised-at', 'alert-state', 'severity']],
  'action-plan': ['Action plan', ['plan-id', 'due-date', 'description']],
  role: ['Role', ['role-code', 'name']],
  person: ['Person', ['person-id', 'name']],
  'internal-policy': ['Internal policy', ['policy-id', 'name']],
};
const TYPES = Object.entries(FIELDS).map(([id, [title, fs]]) => node(id, title, fs));
const RELS = [['borrower', 'belongs-to', 'portfolio-segment'], ['indicator', 'has-threshold', 'threshold'], ['signal', 'breaches', 'threshold'],
  ['alert', 'raised-from', 'signal'], ['role', 'reviews', 'alert'], ['person', 'holds', 'role'], ['action-plan', 'follows', 'alert'],
  ['action-plan', 'responsible', 'person'], ['threshold', 'governed-by', 'internal-policy'], ['action-plan', 'governed-by', 'internal-policy']];

let n = 0;
const t = (name, f) => { f(); n++; console.log('PASS ' + name); };

t('names are matched case-, separator- and plural-blind', () => {
  assert.strictEqual(norm('Portfolio_Segments'), norm('portfolio segment'));
  assert.strictEqual(norm('ActionPlan'), norm('action-plan'));
  assert.strictEqual(norm('THRESHOLD'), 'threshold');
});

// the good graph: the interface carries «observed on» and «concerns» for borrowers and segments
const good = fromRows(rows(
  [...TYPES, node('monitored-subject', 'Monitored subject', null, 'interface'), node('severity', 'Severity', null, 'value-type')],
  [edge('borrower', 'implements', 'monitored-subject'), edge('portfolio-segment', 'implements', 'monitored-subject'),
   ...RELS.map(([a, r, b]) => edge(a, r, b, r)),
   edge('signal', 'observed-on', 'monitored-subject', 'is observed on'), edge('alert', 'concerns', 'monitored-subject', 'concerns')]));
t('a full ontology: every score at its best, an interface end standing for the types implementing it', () => {
  const { metrics: m, details } = score(good, kase);
  assert.deepStrictEqual([m.typeRecall, m.relationRecall, m.endsDeclared, m.bare, m.duplicates, m.fieldRecall], [1, 1, 1, 0, 0, 1], JSON.stringify(details));
  assert.deepStrictEqual(failed(m, kase.thresholds), []);
});

t('a relation read the other way round still counts', () => {
  const g = fromRows(rows(TYPES, [edge('portfolio-segment', 'includes', 'borrower', 'includes')]));
  assert.ok(!score(g, kase).details.missingRelations.includes('Borrower — Portfolio segment'));
});

// THE BAD CASE, before 010f58c: the types came with their fields, but every relation end
// spelt as a label, in another case or as a list became a bare type of its own
const BAD_ENDS = { 'portfolio-segment': 'Portfolio segment', threshold: 'THRESHOLD', 'action-plan': 'ActionPlan', person: 'PERSON', 'internal-policy': 'Internal policy', alert: 'Alert', role: 'Role', signal: 'Signal' };
const badId = (id) => (BAD_ENDS[id] ? BAD_ENDS[id] : id);
const bad = fromRows(rows(
  [...TYPES, ...[...new Set(Object.values(BAD_ENDS))].map((x) => node(x, x)), node('threshold|action-plan', 'threshold|action-plan')],
  RELS.map(([a, r, b]) => edge(a === 'borrower' || a === 'indicator' ? a : badId(a), r, badId(b), r))
    .concat([edge('threshold|action-plan', 'governed-by', 'Internal policy', 'governed-by')])));
t('relations on bare duplicate types score low and fail the thresholds', () => {
  const { metrics: m, details } = score(bad, kase);
  assert.strictEqual(m.typeRecall, 1, 'the types are there');
  assert.strictEqual(m.fieldRecall, 1, 'with their fields');
  assert.ok(m.relationRecall < 0.2, 'but their relations miss them: ' + m.relationRecall);
  assert.ok(m.endsDeclared < 0.2, 'ends on bare types: ' + m.endsDeclared);
  assert.ok(m.bare >= 8, 'bare types: ' + details.bare);
  assert.ok(m.duplicates >= 8, 'duplicates: ' + JSON.stringify(details.duplicates));
  const f = failed(m, kase.thresholds);
  assert.ok(['relationRecall', 'endsDeclared', 'bare'].every((k) => f.some((x) => x.startsWith(k))), f.join('; '));
});

t('types without relations (the user\'s report): relation recall 0, ends not measured', () => {
  const { metrics: m } = score(fromRows(rows(TYPES, [])), kase);
  assert.strictEqual(m.relationRecall, 0);
  assert.strictEqual(m.endsDeclared, null);
  assert.ok(failed(m, kase.thresholds).some((x) => x.startsWith('relationRecall')));
});

t('a missing type, a missing field, a relation to a value type', () => {
  const g = fromRows(rows([...TYPES.filter((x) => x[0] !== 'person'), node('signal', 'Signal', ['signal-id']), node('severity', 'Severity', null, 'value-type')],
    [edge('alert', 'rated', 'severity', 'rated')]));
  const { metrics: m, details } = score(g, kase);
  assert.ok(details.missingTypes.includes('Person') && m.typeRecall === 0.9);
  assert.ok(details.missingFields.includes('Signal.observed value') && m.fieldRecall < 1);
  assert.strictEqual(m.endsDeclared, 0);
});

t('a proposal not accepted is not part of the graph', () => {
  const g = fromRows(JSON.stringify({ nodes: [['x', 'concepts', { id: 'x', title: 'Borrower', status: ':proposed' }]], edges: [] }));
  assert.deepStrictEqual(Object.keys(g.nodes), []);
});

// AFTER REVIEW: relations the model proposed right but that were held for a person
const held = (a, r, b, reason) => ({ id: r, label: r, from: a, to: b, reason: reason || 'unsure' });
const TYPES_NO_PERSON = TYPES.filter((x) => x[0] !== 'person');
t('held relation cards: auto recall low, after review high; a pending type card declares its type', () => {
  const g = fromRows(rows(TYPES_NO_PERSON, [edge('borrower', 'belongs-to', 'portfolio-segment', 'belongs to')]));
  const pending = { types: [{ id: 'person', title: 'Person', kind: 'type', fields: { 'person-id': {}, name: {} }, implements: [] }],
                    relations: RELS.slice(1).map(([a, r, b]) => held(a, r, b, a === 'person' || b === 'person' ? 'waiting for an unsure type' : 'unsure'))
                      .concat([held('signal', 'observed-on', 'portfolio-segment'), held('alert', 'concerns', 'borrower'),
                              held('signal', 'observed-on', 'borrower'), held('alert', 'concerns', 'portfolio-segment')]) };
  const { metrics: m, details } = score(g, kase, pending);
  assert.ok(m.relationRecall < 0.2, 'auto: ' + m.relationRecall);
  assert.strictEqual(m.relationRecallReview, 1, JSON.stringify(details.review));
  assert.ok(m.typeRecall === 0.9 && m.typeRecallReview === 1);
  assert.ok(m.fieldRecall < 1 && m.fieldRecallReview === 1, JSON.stringify(details.review.missingFields));
  assert.ok(failed(m, kase.thresholds).every((x) => !x.startsWith('relationRecall')), 'the default threshold is after review');
  assert.ok(failed(m, { relationRecall: 0.8 }).some((x) => x.startsWith('relationRecall ')), 'the auto one when a case asks');
});

t('a held card whose ends are wrong does not count', () => {
  const g = fromRows(rows(TYPES, []));
  const pending = { types: [], relations: [held('borrower', 'belongs-to', 'indicator'), held('Borrower', 'belongs-to', 'Portfolio segment'),
                                           held('signal', 'breaches', 'signal')] };
  const { metrics: m, details } = score(g, kase, pending);
  assert.strictEqual(m.relationRecallReview, 0, JSON.stringify(details.review));
  assert.ok(failed(m, kase.thresholds).some((x) => x.startsWith('relationRecallReview')));
});

t('without pending cards the review scores are the auto ones', () => {
  const m = score(good, kase).metrics;
  assert.deepStrictEqual([m.typeRecallReview, m.relationRecallReview, m.fieldRecallReview], [m.typeRecall, m.relationRecall, m.fieldRecall]);
});

console.log(`SCORE TEST OK (${n})`);
