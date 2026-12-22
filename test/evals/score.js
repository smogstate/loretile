// The evals' scorer: an ontology graph (the server's rows, POST api/graph/rows)
// against a case's expected minimum (test/evals/cases/*.json). Deterministic —
// names are matched after normalising, synonyms allowed; no model judges.
//
//   const g = fromRows(rowsJson);         // {nodes: {id: {id, title, kind, fields, implements}}, relations: [...]}
//   const s = score(g, kase);             // {metrics: {...}, details: {...}}
//   failed(meanMetrics, kase.thresholds)  // the thresholds a mean breaks

// lower case, letters and digits only, a plural «s» dropped: «Portfolio_Segments» = «portfolio segment»
const norm = (s) => {
  const n = String(s || '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');
  return n.length > 3 && n.endsWith('s') ? n.slice(0, -1) : n;
};

// the rows' encoding: a string key is «'name», a keyword value «:name»
const unq = (v) => {
  if (Array.isArray(v)) return v.map(unq);
  if (v && typeof v === 'object') return Object.fromEntries(Object.entries(v).map(([k, x]) => [k.replace(/^'/, ''), unq(x)]));
  return typeof v === 'string' ? v.replace(/^:/, '') : v;
};

/** the rows of an ontology graph → its declarations: types, interfaces, value types; relations; implements */
function fromRows(rows) {
  const r = typeof rows === 'string' ? JSON.parse(rows) : rows;
  const nodes = {};
  for (const [id, cls, data] of r.nodes || []) {
    const d = unq(data);
    if (cls !== 'concepts' || (d.status && d.status !== 'accepted')) continue;
    const props = d.properties || {};
    nodes[id] = { id, title: d.title || id, kind: d.kind || 'type', fields: props.fields || {}, implements: [] };
  }
  const relations = [];
  for (const [status, data] of r.edges || []) {
    const e = unq(data);
    if (status && status !== 'accepted') continue;
    if (e.type === 'implements' || e.type === 'extends') { if (nodes[e.from]) nodes[e.from].implements.push(e.to); }
    else relations.push({ id: e.type, label: e.label || e.type, inverse: e.inverse || '', from: e.from, to: e.to });
  }
  return { nodes, relations };
}

const names = (n) => new Set([norm(n.id), norm(n.title)]);
const wanted = (t) => new Set([t.name, ...(t.synonyms || [])].map(norm));
const isDecl = (n) => n && (n.kind === 'type' || n.kind === 'interface');
const hasFields = (n) => Object.keys(n.fields || {}).length > 0;

// the interfaces a node implements, through interfaces extending interfaces
function ancestors(g, id) {
  const seen = new Set();
  const walk = (x) => { for (const a of (g.nodes[x] || {}).implements || []) if (!seen.has(a)) { seen.add(a); walk(a); } };
  walk(id);
  return seen;
}

/** the scores of graph `g` (fromRows) against case `kase` */
function score(g, kase) {
  const decls = Object.values(g.nodes).filter(isDecl).sort((a, b) => (a.id < b.id ? -1 : 1));
  // an expected type's node: the best declared of those its names match (fields + implements),
  // so a relation on a bare duplicate does not count for the real type
  const canon = {};
  for (const t of kase.types) {
    const w = wanted(t);
    const cands = decls.filter((n) => [...names(n)].some((x) => w.has(x)));
    const weight = (n) => Object.keys(n.fields).length + n.implements.length;
    if (cands.length) canon[t.name] = cands.reduce((a, b) => (weight(b) > weight(a) ? b : a));
  }
  const canonIds = new Set(Object.values(canon).map((n) => n.id));
  // a graph end stands for an expected type when it is its node or an interface that node implements
  const stands = (end, name) => {
    const c = canon[name];
    return !!c && (end === c.id || ancestors(g, c.id).has(end));
  };
  const verbOk = (e, r) => !r.verb || [].concat(r.verb).map(norm).some((v) => [e.id, e.label, e.inverse].map(norm).includes(v));
  const missingRelations = kase.relations.filter((r) => !g.relations.some((e) => verbOk(e, r)
    && ((stands(e.from, r.from) && stands(e.to, r.to)) || (stands(e.from, r.to) && stands(e.to, r.from)))));

  // declared: an interface, a type with fields or implements, or an expected type's node
  const declared = (id) => { const n = g.nodes[id]; return isDecl(n) && (n.kind === 'interface' || hasFields(n) || n.implements.length > 0 || canonIds.has(id)); };
  const offEnds = g.relations.filter((e) => !(declared(e.from) && declared(e.to)));

  const bare = decls.filter((n) => n.kind === 'type' && !hasFields(n) && !n.implements.length && !canonIds.has(n.id)).map((n) => n.id);

  // duplicates: declarations sharing a normalised name (id or title), grouped
  const groups = [];
  for (const n of decls) {
    const ns = names(n);
    const hit = groups.filter((gr) => gr.names.some((x) => ns.has(x)));
    const merged = { ids: [n.id, ...hit.flatMap((h) => h.ids)], names: [...ns, ...hit.flatMap((h) => h.names)] };
    for (const h of hit) groups.splice(groups.indexOf(h), 1);
    groups.push(merged);
  }
  const dupGroups = groups.filter((gr) => gr.ids.length > 1).map((gr) => gr.ids.sort());

  // required fields: on the type's node or an interface it implements
  let fieldsWanted = 0;
  const missingFields = [];
  for (const t of kase.types) {
    for (const f of t.fields || []) {
      fieldsWanted++;
      const c = canon[t.name];
      const have = c ? new Set([c.id, ...ancestors(g, c.id)].flatMap((id) => Object.keys((g.nodes[id] || {}).fields || {})).map(norm)) : new Set();
      if (![].concat(f).map(norm).some((x) => have.has(x))) missingFields.push(t.name + '.' + [].concat(f)[0]);
    }
  }

  const share = (n, of) => (of ? n / of : null);
  return {
    metrics: {
      typeRecall: share(Object.keys(canon).length, kase.types.length),
      relationRecall: share(kase.relations.length - missingRelations.length, kase.relations.length),
      endsDeclared: share(g.relations.length - offEnds.length, g.relations.length),
      bare: bare.length,
      duplicates: dupGroups.reduce((s, gr) => s + gr.length - 1, 0),
      fieldRecall: share(fieldsWanted - missingFields.length, fieldsWanted),
      types: decls.length,
      relations: g.relations.length,
    },
    details: {
      missingTypes: kase.types.filter((t) => !canon[t.name]).map((t) => t.name),
      missingRelations: missingRelations.map((r) => r.from + ' — ' + r.to),
      offEnds: offEnds.map((e) => `${e.from} —${e.label}→ ${e.to}`),
      bare, duplicates: dupGroups, missingFields,
    },
  };
}

// counts are «at most», shares «at least»
const AT_MOST = new Set(['bare', 'duplicates', 'refused', 'held']);
const DEFAULT_THRESHOLDS = { relationRecall: 0.8, endsDeclared: 1.0, bare: 0 };

/** the thresholds `metrics` (a case × door's means) breaks: ["relationRecall 0.5 < 0.8", …] */
function failed(metrics, thresholds) {
  const th = { ...DEFAULT_THRESHOLDS, ...(thresholds || {}) };
  const out = [];
  for (const [k, lim] of Object.entries(th)) {
    const v = metrics[k];
    if (v == null) continue;   // nothing to measure (no relations: their recall says so)
    if (AT_MOST.has(k) ? v > lim + 1e-9 : v < lim - 1e-9) out.push(`${k} ${+v.toFixed(3)} ${AT_MOST.has(k) ? '>' : '<'} ${lim}`);
  }
  return out;
}

module.exports = { norm, fromRows, score, failed, DEFAULT_THRESHOLDS, AT_MOST };
