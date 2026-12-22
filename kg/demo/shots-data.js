// Neutral example data for the guide's screenshots (kg/demo/shots-courses.js) —
// the world the course text uses: a platform's ontology, its production graph,
// and a big generated graph of named components. Per locale (`at(loc)`): the
// names come from the platform demo (kg/demo/build_platform.py), so the guide,
// its pictures and that demo say the same «Платёжный сервис»; ids stay the same.
const { execFileSync } = require('child_process');
const ONT = 'urn:acme:ontology:platform', DATA = 'urn:acme:platform:prod', BIG = 'urn:acme:platform:landscape';
const DRAFT = 'urn:acme:ontology:platform-draft', LAND = 'urn:acme:ontology:landscape';
// the shipped pack the platform ontology includes (build_platform.py CORE): its names are `core/…`
const CORE = 'urn:loretile:pack:core:1.0.0';
// an ontology's patch in two: what names nothing of «Core» (sent first, creating the graph),
// then — after POST /api/graph/include — the rest (a patch never writes an include itself);
// `late` ids wait for the second part too (the draft's problem: an include needs a sound model)
const needsCore = (x) => JSON.stringify(x).includes('core/');
function splitCore(p, late = p.late || []) {
  const first = p.nodes.filter((n) => !needsCore(n) && !late.includes(n.id)), ids = new Set(first.map((n) => n.id));
  const early = (e) => !needsCore(e) && ids.has(e.from) && ids.has(e.to);
  const { late: _, ...body } = p;
  return [{ ...body, nodes: first, edges: p.edges.filter(early) },
    { graph: p.graph, id: p.id + '-core', nodes: p.nodes.filter((n) => !ids.has(n.id)), edges: p.edges.filter((e) => !early(e)) }];
}

const P = JSON.parse(execFileSync('python3', ['-c', `
import json, sys; sys.path.insert(0, sys.argv[1]); import build_platform as b
print(json.dumps({"types": [[i, k, t, d, {l: p(l) for l in b.LOCS}] for i, k, t, d, p in b.TYPES], "relations": b.RELATIONS,
  "teams": b.TEAMS, "services": b.SERVICES, "stores": b.STORES, "queues": b.QUEUES, "releases": b.RELEASES, "links": b.LINKS}))`, __dirname]).toString());

const L = (ru, de, en) => ({ ru, de, en });
// the graph titles: the platform demo's (i18n_ui :ui/demo-platform-t …), then the shots' own
const TITLES = {
  [DATA]: L('Платформа — продакшен', 'Plattform — Produktion', 'Platform — production'),
  [ONT]: L('Онтология платформы', 'Plattformontologie', 'Platform ontology'),
  [DRAFT]: L('Онтология платформы — черновик', 'Plattformontologie — Entwurf', 'Platform ontology — draft'),
  [BIG]: L('Ландшафт компонентов', 'Komponentenlandschaft', 'Component landscape'),
  [LAND]: L('Онтология ландшафта', 'Landschaftsontologie', 'Landscape ontology'),
};
// a competency question of the model (it travels in every data graph's copy) — answered
// by every service, so no gap card fills the assistant's panel in the other scenes
const CQ = L('Какая команда владеет каждым сервисом?', 'Welches Team besitzt jeden Dienst?', 'Which team owns each service?');

// the big one's words: `<domain> <noun> <kind>` in English, read naturally in the others
const DOMAINS = [['Billing', 'Биллинг', 'Abrechnung'], ['Checkout', 'Оформление', 'Checkout'], ['Catalog', 'Каталог', 'Katalog'],
  ['Search', 'Поиск', 'Suche'], ['Identity', 'Учётные записи', 'Identität'], ['Payments', 'Платежи', 'Zahlungen'],
  ['Inventory', 'Остатки', 'Bestand'], ['Shipping', 'Доставка', 'Versand'], ['Analytics', 'Аналитика', 'Analytik'],
  ['Reporting', 'Отчёты', 'Berichte'], ['Messaging', 'Сообщения', 'Nachrichten'], ['Media', 'Медиа', 'Medien'],
  ['Recommendations', 'Рекомендации', 'Empfehlungen'], ['Fraud', 'Антифрод', 'Betrugsabwehr'], ['Pricing', 'Цены', 'Preise'],
  ['Support', 'Поддержка', 'Support'], ['Onboarding', 'Онбординг', 'Onboarding'], ['Logging', 'Логи', 'Protokolle'],
  ['Metrics', 'Метрики', 'Metriken'], ['Gateway', 'Шлюз', 'Gateway'], ['Storage', 'Хранение', 'Speicherung'],
  ['Scheduling', 'Расписания', 'Zeitplanung'], ['Compliance', 'Комплаенс', 'Compliance'], ['Notifications', 'Уведомления', 'Benachrichtigungen'],
  ['Ledger', 'Главная книга', 'Hauptbuch'], ['Accounts', 'Аккаунты', 'Konten'], ['Returns', 'Возвраты', 'Retouren'],
  ['Loyalty', 'Лояльность', 'Treue'], ['Partners', 'Партнёры', 'Partner'], ['Forecasting', 'Прогнозы', 'Prognosen']];
// nouns: English, Russian genitive, German compound form
const NOUNS = [['ledger', 'реестра', 'Register'], ['invoice', 'счетов', 'Rechnungs'], ['rate', 'тарифов', 'Tarif'], ['token', 'токенов', 'Token'],
  ['session', 'сессий', 'Sitzungs'], ['profile', 'профилей', 'Profil'], ['export', 'экспорта', 'Export'], ['import', 'импорта', 'Import'],
  ['audit', 'аудита', 'Audit'], ['quota', 'квот', 'Kontingent'], ['retry', 'повторов', 'Retry'], ['webhook', 'вебхуков', 'Webhook'],
  ['schema', 'схем', 'Schema'], ['snapshot', 'снимков', 'Snapshot'], ['backfill', 'дозагрузки', 'Nachlade'], ['digest', 'дайджестов', 'Digest'],
  ['policy', 'политик', 'Richtlinien'], ['cursor', 'курсоров', 'Cursor'], ['batch', 'пакетов', 'Batch'], ['stream', 'потоков', 'Stream'],
  ['index', 'индекса', 'Index'], ['archive', 'архива', 'Archiv'], ['replica', 'реплик', 'Replikat'], ['shard', 'шардов', 'Shard'],
  ['feature', 'фич', 'Feature'], ['config', 'конфигурации', 'Konfig']];
const KINDS = ['API', 'worker', 'cache', 'job', 'store', 'adapter', 'monitor', 'scheduler', 'validator', 'router', 'publisher', 'reader', 'writer', 'client'];
const KIND = { ru: ['API', 'воркер', 'кэш', 'задача', 'хранилище', 'адаптер', 'монитор', 'планировщик', 'валидатор', 'маршрутизатор', 'публикатор', 'читатель', 'писатель', 'клиент'],
  de: ['API', 'Worker', 'Cache', 'Job', 'Speicher', 'Adapter', 'Monitor', 'Planer', 'Validator', 'Router', 'Publisher', 'Leser', 'Schreiber', 'Client'] };
const LOCI = { en: 0, ru: 1, de: 2 };
const componentTitle = (loc, di, ni, ki) => loc === 'ru' ? `${DOMAINS[di][1]}: ${KIND.ru[ki]} ${NOUNS[ni][1]}`
  : loc === 'de' ? `${DOMAINS[di][2]}: ${NOUNS[ni][2]}-${KIND.de[ki]}` : `${DOMAINS[di][0]} ${NOUNS[ni][0]} ${KINDS[ki]}`;

function at(loc) {
  const t = (m) => m[loc];
  const title = (g) => TITLES[g][loc];
  const ontology = {
    graph: ONT, id: 'ont-1', create: { title: title(ONT), ontology: 'ontology' },
    nodes: P.types.map(([id, kind, tt, def, props]) => ({ id, ...(kind ? { type: kind.slice(1) } : {}), title: t(tt), definition: t(def), properties: props[loc] })),
    edges: P.relations.map(([from, relation, to, label, inverse, rules]) => ({ from, relation, to,
      ...(label ? { label: t(label), inverse: t(inverse) } : {}), ...(rules ? { properties: rules } : {}) })),
  };
  const byId = Object.fromEntries(ontology.nodes.map((n) => [n.id, n]));
  // a draft of the model with one problem the model check names (a narrowing that
  // loosens an inherited required field — stored, not refused): the «Model check» scene
  const draft = {
    graph: DRAFT, id: 'draft-1', create: { title: title(DRAFT), ontology: 'ontology' }, late: ['Store'],
    nodes: ['slug', 'Operated', 'Service', 'Team'].map((id) => byId[id]).concat([
      { ...byId.Store, properties: { fields: { tier: { required: false }, engine: { value: 'text', enum: ['relational', 'key-value', 'document'], required: true,
        description: byId.Store.properties.fields.engine.description } } } }]),
    edges: ontology.edges.filter((e) => ['implements', 'extends', 'core/owned-by', 'reads'].includes(e.relation)
      && [e.from, e.to].every((id) => ['core/Owned', 'core/Party', 'Operated', 'Service', 'Team', 'Store'].includes(id))),
  };
  const cqs = [{ id: 'cq-owner', question: CQ[loc], pattern: '{:relation :core/owned-by :from-type :Service}' }];
  const N = (type) => ([id, tt, def, props]) => ({ id, type, title: t(tt), definition: t(def), properties: type === 'Service' ? { slug: id, ...props } : props });
  const nodes = [...P.teams.map(N('Team')), ...P.services.map(N('Service')), ...P.stores.map(N('Store')), ...P.queues.map(N('Queue')),
    ...P.releases.map(([id, tt, props]) => ({ id, type: 'Release', title: t(tt), properties: { ...props, notes: t(props.notes) } }))];
  const data = { graph: DATA, id: 'prod-1', create: { title: title(DATA), ontology: ONT },
    nodes, edges: P.links.map(([from, relation, to]) => ({ from, relation, to })) };
  const name = Object.fromEntries(nodes.map((n) => [n.id, n.title]));

  const landscapeOntology = { graph: LAND, id: 'land-ont-1', create: { title: title(LAND), ontology: 'ontology' },
    nodes: [{ id: 'Component', title: L('Компонент', 'Komponente', 'Component')[loc],
      definition: L('Развёртываемая часть платформы.', 'Ein deploybarer Teil der Plattform.', 'A deployable part of the platform.')[loc],
      properties: { fields: { domain: { value: 'text', required: true },
        kind: { value: 'text', enum: KINDS, labels: Object.fromEntries(KINDS.map((k, i) => [k, { en: k, ru: KIND.ru[i], de: KIND.de[i] }])) } } } }],
    edges: [{ from: 'Component', relation: 'depends-on', to: 'Component',
      label: L('зависит от', 'hängt ab von', 'depends on')[loc], inverse: L('нужен для', 'wird gebraucht von', 'is needed by')[loc] }] };
  // the big one: groups of named components, dense inside, a few links across — the
  // same draws in every locale, so the same ids, sizes and links
  function bigGraphPatch(gid = BIG) {
    let seed = 11; const r = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
    const sizes = DOMAINS.map(() => 40 + Math.floor(r() * r() * 360));
    const first = []; let n = 0; for (const s of sizes) { first.push(n); n += s; }
    const nodes = [], edges = [];
    sizes.forEach((size, gi) => {
      const used = new Set();
      for (let j = 0; j < size; j++) {
        let t, ni, ki; do { ki = Math.floor(r() * KINDS.length); ni = Math.floor(r() * NOUNS.length); t = componentTitle(loc, gi, ni, ki); } while (used.has(t) && used.size < NOUNS.length * KINDS.length);
        if (used.has(t)) t += ` ${j}`; used.add(t);
        nodes.push({ id: `c${first[gi] + j}`, type: 'Component', title: t, properties: { domain: DOMAINS[gi][LOCI[loc]], kind: KINDS[ki] } });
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
    return { graph: gid, id: 'land-1', create: { title: title(BIG), ontology: LAND }, nodes, edges };
  }
  return { title, ontology, draft, cqs, data, name, landscapeOntology, bigGraphPatch };
}
module.exports = { ONT, DATA, BIG, DRAFT, LAND, CORE, splitCore, at };

// node kg/demo/shots-data.js — the same ids and links in every locale
if (require.main === module) {
  const [ru, de, en] = ['ru', 'de', 'en'].map(at);
  const ids = (x) => JSON.stringify([x.ontology.nodes.map((n) => n.id), x.data.nodes.map((n) => n.id), x.data.edges, x.bigGraphPatch().nodes.map((n) => n.id), x.bigGraphPatch().edges]);
  console.assert(ids(ru) === ids(de) && ids(de) === ids(en), 'ids diverge across locales');
  console.assert(ru.name['payment-service'] === 'Платёжный сервис' && de.name['payment-service'] === 'Zahlungsdienst', 'names');
  console.log('ok', en.data.nodes.length, 'nodes,', en.bigGraphPatch().nodes.length, 'components');
}
