// Neutral example data for the guide's screenshots (kg/demo/shots-courses.js) —
// the world the course text uses: a platform's ontology, its production graph,
// and a big generated graph of named components.
const ONT = 'urn:acme:ontology:platform', DATA = 'urn:acme:platform:prod', BIG = 'urn:acme:platform:landscape';

const tierLabels = { critical: { en: 'Critical', ru: 'Критичный', de: 'Kritisch' }, standard: { en: 'Standard', ru: 'Обычный', de: 'Standard' },
  experimental: { en: 'Experimental', ru: 'Экспериментальный', de: 'Experimentell' } };
const ontology = {
  graph: ONT, id: 'ont-1', create: { title: 'Platform model', ontology: 'ontology' },
  nodes: [
    { id: 'slug', type: 'value-type', title: 'Slug', definition: 'A lower-case name used in URLs and config.',
      properties: { base: 'text', pattern: '^[a-z][a-z0-9-]{1,40}$', example: 'checkout-api' } },
    { id: 'semver', type: 'value-type', title: 'Version', definition: 'A release number vX.Y.Z.',
      properties: { base: 'text', pattern: '^v[0-9]{1,3}[.][0-9]{1,3}[.][0-9]{1,3}$', example: 'v1.4.2' } },
    { id: 'Operated', type: 'interface', title: 'Operated', definition: 'Something a team runs in production and answers pages for.',
      properties: { fields: {
        tier: { value: 'text', enum: ['critical', 'standard', 'experimental'], labels: tierLabels, required: true, description: 'How bad an outage is' },
        oncall: { value: 'text', min: 3, description: 'The rota that is paged' } } } },
    { id: 'Service', title: 'Service', definition: 'A deployable program that answers requests or does background work.',
      properties: { identity: 'slug', fields: {
        slug: { value: 'slug', required: true },
        language: { value: 'text', enum: ['go', 'java', 'kotlin', 'python', 'rust', 'typescript'],
          labels: { go: 'Go', java: 'Java', kotlin: 'Kotlin', python: 'Python', rust: 'Rust', typescript: 'TypeScript' } },
        replicas: { value: 'integer', min: 1, max: 200, description: 'Instances running in production' },
        slo: { value: 'number', min: 90, max: 100, description: 'Availability target, in percent', example: 99.9 },
        regions: { value: 'list', distinct: true, items: { value: 'text', enum: ['eu-west', 'us-east', 'ap-south'],
          labels: { 'eu-west': 'EU West', 'us-east': 'US East', 'ap-south': 'AP South' } } } } } },
    { id: 'Store', title: 'Data store', definition: 'Where a service keeps its state.',
      properties: { fields: {
        engine: { value: 'text', enum: ['relational', 'key-value', 'document', 'object', 'search'], required: true,
          labels: { relational: 'Relational', 'key-value': 'Key-value', document: 'Document', object: 'Object storage', search: 'Search index' } },
        retention_days: { value: 'integer', min: 1, description: 'How long records are kept' },
        pii: { value: 'boolean', description: 'Holds personal data' } } } },
    { id: 'Queue', title: 'Queue', definition: 'A topic services publish events to and consume them from.',
      properties: { fields: { delivery: { value: 'text', enum: ['at-least-once', 'exactly-once'] } } } },
    { id: 'Team', title: 'Team', definition: 'The people who own and run a set of services.',
      properties: { fields: { channel: { value: 'text', pattern: '^#[a-z0-9-]+$', example: '#team-payments' }, size: { value: 'integer', min: 1 } } } },
    { id: 'Release', title: 'Release', definition: 'A tagged version of one or more services.',
      properties: { fields: { version: { value: 'semver', required: true }, date: { value: 'date-time' }, notes: { value: 'text' } } } },
  ],
  edges: [
    { from: 'Service', relation: 'implements', to: 'Operated' },
    { from: 'Store', relation: 'implements', to: 'Operated' },
    { from: 'Service', relation: 'calls', to: 'Service', label: 'calls' },
    { from: 'Service', relation: 'reads', to: 'Store', label: 'reads from' },
    { from: 'Service', relation: 'writes', to: 'Store', label: 'writes to' },
    { from: 'Service', relation: 'publishes', to: 'Queue', label: 'publishes to' },
    { from: 'Service', relation: 'consumes', to: 'Queue', label: 'consumes' },
    { from: 'Service', relation: 'owned-by', to: 'Team', label: 'owned by', inverse: 'owns', properties: { min: 1, max: 1 } },
    { from: 'Release', relation: 'ships', to: 'Service', label: 'ships', properties: { min: 1 } },
  ],
};

// a draft of the model with one problem the model check names (a narrowing that
// loosens an inherited required field — stored, not refused): the «Model check» scene
const DRAFT = 'urn:acme:ontology:platform-draft';
const draft = {
  graph: DRAFT, id: 'draft-1', create: { title: 'Platform model — draft', ontology: 'ontology' },
  nodes: ontology.nodes.filter((n) => ['slug', 'Operated', 'Service', 'Team'].includes(n.id)).concat([
    { id: 'Store', title: 'Data store', definition: 'Where a service keeps its state.',
      properties: { fields: { tier: { required: false }, engine: { value: 'text', enum: ['relational', 'key-value', 'document'], required: true } } } }]),
  edges: [{ from: 'Service', relation: 'implements', to: 'Operated' }, { from: 'Store', relation: 'implements', to: 'Operated' },
    { from: 'Service', relation: 'owned-by', to: 'Team', label: 'owned by', inverse: 'owns', properties: { min: 1, max: 1 } },
    { from: 'Service', relation: 'reads', to: 'Store', label: 'reads from' }],
};
// a competency question of the model (it travels in every data graph's copy) — answered
// by every service, so no gap card fills the assistant's panel in the other scenes
const cqs = [
  { id: 'cq-owner', question: 'Which team owns each service?', pattern: '{:relation :owned-by :from-type :Service}' },
];

const T = (id, title, definition, props) => ({ id, type: 'Team', title, definition, properties: props });
const S = (id, title, definition, p) => ({ id, type: 'Service', title, definition, properties: { slug: id, ...p } });
const D = (id, title, definition, p) => ({ id, type: 'Store', title, definition, properties: p });
const Q = (id, title, definition, p) => ({ id, type: 'Queue', title, definition, properties: p });
const R = (id, title, p) => ({ id, type: 'Release', title, properties: p });
const svc = [
  S('edge-gateway', 'Edge gateway', 'Terminates TLS and routes every public request.', { tier: 'critical', oncall: 'platform-primary', language: 'go', replicas: 24, slo: 99.99, regions: ['eu-west', 'us-east', 'ap-south'] }),
  S('checkout-api', 'Checkout API', 'Turns a cart into an order and takes the payment.', { tier: 'critical', oncall: 'payments-primary', language: 'kotlin', replicas: 12, slo: 99.95, regions: ['eu-west', 'us-east'] }),
  S('payment-service', 'Payment service', 'Authorizes, captures and refunds card payments.', { tier: 'critical', oncall: 'payments-primary', language: 'java', replicas: 8, slo: 99.95, regions: ['eu-west', 'us-east'] }),
  S('cart-service', 'Cart service', 'Keeps each shopper\'s cart.', { tier: 'standard', oncall: 'shop-primary', language: 'go', replicas: 6, slo: 99.9, regions: ['eu-west'] }),
  S('catalog-api', 'Catalog API', 'Products, prices and availability for the storefront.', { tier: 'critical', oncall: 'shop-primary', language: 'typescript', replicas: 10, slo: 99.9, regions: ['eu-west', 'us-east'] }),
  S('search-service', 'Search service', 'Full-text and faceted product search.', { tier: 'standard', oncall: 'shop-primary', language: 'rust', replicas: 6, slo: 99.5, regions: ['eu-west'] }),
  S('pricing-engine', 'Pricing engine', 'Computes prices, discounts and taxes.', { tier: 'standard', oncall: 'shop-primary', language: 'kotlin', replicas: 4, slo: 99.9 }),
  S('inventory-service', 'Inventory service', 'Stock levels per warehouse.', { tier: 'standard', oncall: 'fulfilment-primary', language: 'java', replicas: 4, slo: 99.9 }),
  S('shipping-service', 'Shipping service', 'Books carriers and tracks parcels.', { tier: 'standard', oncall: 'fulfilment-primary', language: 'python', replicas: 3, slo: 99.5 }),
  S('identity-service', 'Identity service', 'Sign-in, sessions and tokens.', { tier: 'critical', oncall: 'platform-primary', language: 'go', replicas: 8, slo: 99.99, regions: ['eu-west', 'us-east', 'ap-south'] }),
  S('notification-service', 'Notification service', 'Sends e-mail, SMS and push messages.', { tier: 'standard', oncall: 'platform-primary', language: 'typescript', replicas: 3, slo: 99.5 }),
  S('fraud-scoring', 'Fraud scoring', 'Scores each payment for fraud risk.', { tier: 'experimental', oncall: 'payments-primary', language: 'python', replicas: 2, slo: 99.0 }),
  S('ledger-service', 'Ledger service', 'The double-entry record of every money movement.', { tier: 'critical', oncall: 'payments-primary', language: 'java', replicas: 4, slo: 99.99 }),
  S('invoice-renderer', 'Invoice renderer', 'Renders invoices as PDF.', { tier: 'standard', oncall: 'payments-primary', language: 'kotlin', replicas: 2, slo: 99.0 }),
  S('recommendations', 'Recommendations', 'Suggests products from browsing history.', { tier: 'experimental', oncall: 'shop-primary', language: 'python', replicas: 3, slo: 98.0 }),
  S('order-service', 'Order service', 'Order lifecycle from placed to delivered.', { tier: 'critical', oncall: 'fulfilment-primary', language: 'kotlin', replicas: 6, slo: 99.95, regions: ['eu-west', 'us-east'] }),
];
const stores = [
  D('orders-db', 'Orders database', 'Every order and its lines.', { tier: 'critical', engine: 'relational', retention_days: 3650, pii: true }),
  D('payments-db', 'Payments database', 'Payment attempts and their outcomes.', { tier: 'critical', engine: 'relational', retention_days: 3650, pii: true }),
  D('session-cache', 'Session cache', 'Short-lived sessions and tokens.', { tier: 'critical', engine: 'key-value', retention_days: 1 }),
  D('catalog-db', 'Catalog database', 'Products and their attributes.', { tier: 'standard', engine: 'document', pii: false }),
  D('search-index', 'Search index', 'The products, indexed for search.', { tier: 'standard', engine: 'search' }),
  D('invoice-archive', 'Invoice archive', 'Rendered invoices.', { tier: 'standard', engine: 'object', retention_days: 3650, pii: true }),
];
const queues = [
  Q('order-events', 'Order events', 'Order placed, paid, shipped, delivered.', { delivery: 'at-least-once' }),
  Q('payment-events', 'Payment events', 'Payment authorized, captured, refunded.', { delivery: 'exactly-once' }),
  Q('catalog-changes', 'Catalog changes', 'Products added or changed.', { delivery: 'at-least-once' }),
];
const teams = [
  T('team-payments', 'Payments team', 'Owns money movement end to end.', { channel: '#team-payments', size: 7 }),
  T('team-shop', 'Storefront team', 'Owns what shoppers see.', { channel: '#team-storefront', size: 9 }),
  T('team-fulfilment', 'Fulfilment team', 'Owns orders after checkout.', { channel: '#team-fulfilment', size: 6 }),
  T('team-platform', 'Platform team', 'Owns the shared runtime and edge.', { channel: '#team-platform', size: 8 }),
];
const releases = [
  R('rel-checkout-2-14', 'Checkout 2.14', { version: 'v2.14.0', date: '2026-11-28T10:00:00Z', notes: 'Saved cards for returning shoppers.' }),
  R('rel-payments-5-2', 'Payments 5.2', { version: 'v5.2.1', date: '2026-11-30T09:30:00Z', notes: 'Refunds split across payment methods.' }),
];
const E = (from, relation, to) => ({ from, relation, to });
const owner = { 'team-payments': ['checkout-api', 'payment-service', 'fraud-scoring', 'ledger-service', 'invoice-renderer'],
  'team-shop': ['cart-service', 'catalog-api', 'search-service', 'pricing-engine', 'recommendations'],
  'team-fulfilment': ['inventory-service', 'shipping-service', 'order-service'],
  'team-platform': ['edge-gateway', 'identity-service', 'notification-service'] };
const edges = [
  ...Object.entries(owner).flatMap(([t, ss]) => ss.map((s) => E(s, 'owned-by', t))),
  E('edge-gateway', 'calls', 'checkout-api'), E('edge-gateway', 'calls', 'catalog-api'), E('edge-gateway', 'calls', 'identity-service'),
  E('edge-gateway', 'calls', 'search-service'), E('edge-gateway', 'calls', 'cart-service'),
  E('checkout-api', 'calls', 'cart-service'), E('checkout-api', 'calls', 'payment-service'), E('checkout-api', 'calls', 'pricing-engine'),
  E('checkout-api', 'calls', 'order-service'), E('payment-service', 'calls', 'fraud-scoring'), E('payment-service', 'calls', 'ledger-service'),
  E('ledger-service', 'calls', 'invoice-renderer'), E('cart-service', 'calls', 'pricing-engine'), E('catalog-api', 'calls', 'pricing-engine'),
  E('catalog-api', 'calls', 'inventory-service'), E('catalog-api', 'calls', 'recommendations'), E('order-service', 'calls', 'shipping-service'),
  E('order-service', 'calls', 'inventory-service'), E('shipping-service', 'calls', 'notification-service'),
  E('order-service', 'calls', 'notification-service'), E('payment-service', 'calls', 'notification-service'), E('fraud-scoring', 'calls', 'identity-service'),
  // a loop worth finding: order → payment status → order
  E('payment-service', 'calls', 'order-service'),
  E('order-service', 'writes', 'orders-db'), E('order-service', 'reads', 'orders-db'), E('payment-service', 'writes', 'payments-db'),
  E('ledger-service', 'writes', 'payments-db'), E('identity-service', 'writes', 'session-cache'), E('edge-gateway', 'reads', 'session-cache'),
  E('catalog-api', 'reads', 'catalog-db'), E('search-service', 'reads', 'search-index'), E('invoice-renderer', 'writes', 'invoice-archive'),
  E('order-service', 'publishes', 'order-events'), E('notification-service', 'consumes', 'order-events'), E('shipping-service', 'consumes', 'order-events'),
  E('payment-service', 'publishes', 'payment-events'), E('ledger-service', 'consumes', 'payment-events'), E('order-service', 'consumes', 'payment-events'),
  E('catalog-api', 'publishes', 'catalog-changes'), E('search-service', 'consumes', 'catalog-changes'),
  E('rel-checkout-2-14', 'ships', 'checkout-api'), E('rel-checkout-2-14', 'ships', 'cart-service'),
  E('rel-payments-5-2', 'ships', 'payment-service'), E('rel-payments-5-2', 'ships', 'ledger-service'),
];
const data = { graph: DATA, id: 'prod-1', create: { title: 'Platform — production', ontology: ONT },
  nodes: [...teams, ...svc, ...stores, ...queues, ...releases], edges };

// the big one: groups of named components, dense inside, a few links across
const DOMAINS = ['Billing', 'Checkout', 'Catalog', 'Search', 'Identity', 'Payments', 'Inventory', 'Shipping', 'Analytics', 'Reporting',
  'Messaging', 'Media', 'Recommendations', 'Fraud', 'Pricing', 'Support', 'Onboarding', 'Logging', 'Metrics', 'Gateway', 'Storage',
  'Scheduling', 'Compliance', 'Notifications', 'Ledger', 'Accounts', 'Returns', 'Loyalty', 'Partners', 'Forecasting'];
const NOUNS = ['ledger', 'invoice', 'rate', 'token', 'session', 'profile', 'export', 'import', 'audit', 'quota', 'retry', 'webhook', 'schema',
  'snapshot', 'backfill', 'digest', 'policy', 'cursor', 'batch', 'stream', 'index', 'archive', 'replica', 'shard', 'feature', 'config'];
const KINDS = ['API', 'worker', 'cache', 'job', 'store', 'adapter', 'monitor', 'scheduler', 'validator', 'router', 'publisher', 'reader', 'writer', 'client'];
const landscapeOntology = { graph: 'urn:acme:ontology:landscape', id: 'land-ont-1', create: { title: 'Landscape model', ontology: 'ontology' },
  nodes: [{ id: 'Component', title: 'Component', definition: 'A deployable part of the platform.',
    properties: { fields: { domain: { value: 'text', required: true }, kind: { value: 'text', enum: KINDS } } } }],
  edges: [{ from: 'Component', relation: 'depends-on', to: 'Component', label: 'depends on' }] };
function bigGraphPatch(gid = BIG) {
  let seed = 11; const r = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
  const sizes = DOMAINS.map(() => 40 + Math.floor(r() * r() * 360));
  const first = []; let n = 0; for (const s of sizes) { first.push(n); n += s; }
  const nodes = [], edges = [];
  sizes.forEach((size, gi) => {
    const used = new Set();
    for (let j = 0; j < size; j++) {
      let t, kind; do { kind = KINDS[Math.floor(r() * KINDS.length)]; t = `${DOMAINS[gi]} ${NOUNS[Math.floor(r() * NOUNS.length)]} ${kind}`; } while (used.has(t) && used.size < NOUNS.length * KINDS.length);
      if (used.has(t)) t += ` ${j}`; used.add(t);
      nodes.push({ id: `c${first[gi] + j}`, type: 'Component', title: t, properties: { domain: DOMAINS[gi], kind } });
    }
    for (let j = 1; j < size; j++) {
      const to = new Set(); while (to.size < Math.min(3, j)) to.add(Math.floor(r() * r() * j));
      for (const k of to) edges.push({ from: `c${first[gi] + j}`, relation: 'depends-on', to: `c${first[gi] + k}` });
      if (j % 12 === 0) {
        const og = (gi + 1 + Math.floor(r() * r() * (DOMAINS.length - 1))) % DOMAINS.length;
        edges.push({ from: `c${first[gi] + j}`, relation: 'depends-on', to: `c${first[og] + Math.floor(r() * r() * sizes[og])}` });
      }
    }
  });
  return { graph: gid, id: 'land-1', create: { title: 'Component landscape', ontology: landscapeOntology.graph }, nodes, edges };
}
module.exports = { ONT, DATA, BIG, DRAFT, ontology, draft, cqs, data, landscapeOntology, bigGraphPatch };
