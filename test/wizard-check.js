// WIZARD CARDS (wiki/Typed-Ontology.md § Wizards, 2026-12-23): one typed form
// walked in the pages its type declares. On the platform demo's Service — pages
// «Основное» (name, slug, tier, language), «Владелец» (the owner team),
// «Точки входа» (its owned endpoints), «В продакшене» (shown unless the tier is
// experimental) and the wizard's own «Остальное» for the required oncall no page
// names — then Review: Next / Back, each page judged on Next (in place, the
// first problem focused, nothing written), the progress announced, a skipped
// page's values dropped and said on Review, «Изменить» jumping back, ONE change
// on submit; a DRAFT saved on the server, resumed after a reload, discarded;
// phone and tablet with the footer in view and nothing off the screen; a type
// without a wizard keeps the flat form. An add-on action whose form type has a
// wizard sends the same body as the flat form: {action node graph values parts links}.
// A personal value typed is not kept in the draft: the offer says which to enter
// again, and an edit resumed keeps the one the node has.
// A page left with a wrong value typed over a right one comes back with the right
// one, no mark on it and nothing held against it (Back, «Продолжить черновик»); a
// part's wrong value stops its page.
// Usage: node test/wizard-check.js (starts its server: test/lib/app.js);
// SHOTS=<dir> saves screenshots.
const crypto = require('crypto');
const http = require('http');
const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;
const KEY = 'k'.repeat(40);

(async () => {
  // a fake add-on edge: it records what an action posts
  const got = [];
  const srv = http.createServer((req, res) => {
    res.setHeader('access-control-allow-origin', '*');
    res.setHeader('access-control-allow-headers', req.headers['access-control-request-headers'] || 'authorization, content-type');
    if (req.method === 'OPTIONS') { res.writeHead(204); return res.end(); }
    let body = '';
    req.on('data', (c) => { body += c; });
    req.on('end', () => {
      res.setHeader('content-type', 'application/json');
      if (req.url === '/problems') return res.end('[]');
      got.push({ url: req.url, d: JSON.parse(body || '{}') });
      res.end(JSON.stringify({ text: 'started' }));
    });
  });
  await new Promise((ok) => srv.listen(0, ok));
  const port = srv.address().port;
  // signed in by the proxy (an action's ticket names a person); an admin, who may write
  const app = await startApp({ demos: true, env: { VAULT_KEY: Buffer.from([...Array(32).keys()]).toString('base64') }, config: `:auth {:trust-headers true} :api {:clients {"flow" "tok-f"}} :clients {"flow" {:ticket-key "${KEY}"}}
    :addons {"flow" {:url "http://127.0.0.1:${port}" :edge "http://localhost:${port}"
                     :actions [{:id "apply" :title "Apply" :type "Desk" :form "Application"}]}}` });
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setExtraHTTPHeaders({ LORETILE_USER: 'ada@acme.com', LORETILE_ROLES: 'admin' });
  const prep = async () => page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['tour', 'chat-tour', 'learn-tour', 'views-tour']) localStorage.setItem(`loretile-${k}-done`, '1');
  });
  try {
    await page.setViewport({ width: 1280, height: 800, deviceScaleFactor: 1 });
    await page.goto(app.base, { waitUntil: 'networkidle0' }); await prep();
    await page.goto(app.base + '#/graphs', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await sleep(400);
    await page.evaluate(() => [...document.querySelectorAll('.demo-row')].find((b) => /продакшен/i.test((b.querySelector('b') || b).textContent)).click());
    await app.loaded(page); await G.makeCopy(page); await sleep(900);
    const gid = await page.evaluate(() => cljs.core.deref(loretile.store.current));
    // the log as the server has it, read in the page (it carries the person's headers)
    const log = () => page.evaluate((g) => window.loretileLog(g), gid);
    // (a person's first write also names them: a graph-set of :authors, not the form's)
    const count = async () => ((await log()).match(/:ev\/type :change, :ops \[\[:(?!graph-set \{:authors)/g) || []).length;
    const addDialog = async () => { await page.evaluate(() => document.querySelector('.rail .nav-add').click()); await sleep(350); };
    const service = async () => { await addDialog(); await page.select('.modal select.node-type', 'Service'); await sleep(400); };
    const progress = () => page.$eval('.modal .wizard-progress', (e) => e.textContent).catch(() => '');
    // the server says which pages apply (`sync/wizard-hidden`): the count of steps is right once it has answered
    const stands = (text) => page.waitForFunction((t) => (document.querySelector('.modal .wizard-progress') || {}).textContent === t, { timeout: 15000 }, text).then(() => true, () => false);
    const pageName = () => page.$eval('.modal .wizard-page', (e) => e.dataset.page).catch(() => '');
    const next = async () => { await page.click('.modal .wizard-next'); await sleep(400); };
    const back = async () => { await page.click('.modal .wizard-back'); await sleep(400); };
    const fieldEl = (n) => page.evaluateHandle((n) => { const l = document.querySelector(`.modal .wizard-page .field-name[data-field="${n}"]`); return l && document.getElementById(l.htmlFor); }, n);
    const typeIn = async (n, text) => {
      const el = await fieldEl(n);
      await el.evaluate((e) => { e.focus(); e.select && e.select(); });
      await page.keyboard.press('Backspace'); if (text) await page.keyboard.type(text);
      await page.keyboard.press('Tab'); await sleep(200);
    };
    const choose = async (n, v) => { await (await fieldEl(n)).evaluate((e, v) => { e.focus(); }, v); await page.select(`.modal select#${await (await fieldEl(n)).evaluate((e) => e.id)}`, v); await sleep(250); };
    const drafts = (op, target) => page.evaluate((op, target) => fetch('api/drafts', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:op "${op}" :target ${JSON.stringify(target)} :author ${cljs.core.pr_str(loretile.identity.current())}}` }).then((r) => r.status), op, target);
    const target = `type ${gid} Service`;
    const noOverflow = () => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth
      && ![...document.querySelectorAll('.modal .form *')].some((e) => { const r = e.getBoundingClientRect(); return r.width && r.right > window.innerWidth + 1; }));
    const footInView = () => page.evaluate(() => { const r = document.querySelector('.modal .wizard-foot .primary').getBoundingClientRect(); return r.bottom <= window.innerHeight && r.top >= 0; });

    // --- a type without a wizard: the flat form ---------------------------------------------
    await addDialog();
    await page.select('.modal select.node-type', 'Store'); await sleep(300);
    check(await page.$('.modal .wizard') === null && await page.$('.modal .fields-form .field-name[data-field="engine"]') !== null, 'Store has no wizard: the flat form, as before');
    await page.keyboard.press('Escape'); await page.evaluate(() => { const m = document.querySelector('.modal'); if (m) m.click(); }); await sleep(300);

    // --- page by page ---------------------------------------------------------------------------
    await service();
    check(await page.$('.modal .wizard') !== null, 'Service: its wizard');
    check(await stands('Шаг 1 из 5 · Основное'), 'the progress: ' + await progress());
    check(await page.$eval('.modal .wizard-progress', (e) => e.getAttribute('aria-live')) === 'polite', 'announced (aria-live)');
    check(await page.evaluate(() => document.activeElement && document.activeElement.classList.contains('wizard-title')), 'focus on the page\'s first field');
    check(JSON.stringify(await page.$$eval('.modal .wizard-page .field-name[data-field]', (ls) => ls.map((l) => l.dataset.field))) === '["slug","tier","language"]',
      'Basics asks its fields, an optional one too');
    if (SHOTS) await page.screenshot({ path: `${SHOTS}/1280-basics.png` });
    const b0 = await count();
    await next();
    check(await pageName() === 'basics' && await count() === b0, 'Next with it empty: stays, nothing written');
    check(await page.$$eval('.modal .wizard-page .field-problem, .modal .wizard-page .field-why', (p) => p.length) >= 3 && await page.$('.modal .wizard-fix') !== null,
      'each problem said in place, and summed up');
    check(await page.evaluate(() => !!document.activeElement && !!document.activeElement.closest('.wizard-page')), 'focus on a problem');
    if (SHOTS) await page.screenshot({ path: `${SHOTS}/1280-basics-problems.png` });
    await page.click('.modal .wizard-title'); await page.keyboard.type('Сервис счетов');
    await typeIn('slug', 'billing-api'); await choose('tier', 'critical');
    await next();
    check(await stands('Шаг 2 из 6 · Владелец'), 'a critical service: «В продакшене» joins, step 2 of 6: ' + await progress());
    await next();
    check(await pageName() === 'owner' && /Нужно не меньше 1/.test(await page.$eval('.modal .wizard-page', (e) => e.textContent)), 'no owner: stays, the min said');
    await page.$eval('.modal .refs-group[data-relation="core/owned-by"] .picker-input', (e) => e.focus());
    await page.keyboard.type('витрин'); await sleep(900); await page.keyboard.press('Enter'); await sleep(300);
    await next();
    check(await pageName() === 'endpoints', 'owner picked: Endpoints');
    await page.click('.modal .part-add'); await sleep(200);
    await next();
    check(await pageName() === 'endpoints' && await page.$('.modal .part-item.has-problem') !== null, 'an endpoint without its name and fields: stays, the part marked');
    await page.type('.modal .part-item .part-title', 'Счёт');
    const method = await page.evaluateHandle(() => { const l = document.querySelector('.modal .part-item .field-name[data-field="method"]'); return document.getElementById(l.htmlFor); });
    await page.select(`.modal select#${await method.evaluate((e) => e.id)}`, 'GET');
    const pth = () => page.evaluateHandle(() => { const l = document.querySelector('.modal .part-item .field-name[data-field="path"]'); return document.getElementById(l.htmlFor); });
    const ptype = async (v) => { await (await pth()).evaluate((e) => { e.focus(); e.select(); }); await page.keyboard.type(v); await page.keyboard.press('Tab'); await sleep(200); };
    await ptype('/invoices'); await ptype('invoices!');
    await next();
    check(await pageName() === 'endpoints' && await (await pth()).evaluate((e) => e.value) === 'invoices!', 'a part\'s field typed over with a wrong value: the page stays, the older one does not pass for it');
    await ptype('/invoices');
    if (SHOTS) await page.screenshot({ path: `${SHOTS}/1280-endpoints.png` });
    await next();
    check(await pageName() === 'production' && await stands('Шаг 4 из 6 · В продакшене'), 'the conditional page, asked: ' + await progress());
    await typeIn('replicas', '3'); await typeIn('replicas', '1.5');
    await back(); await next();
    check(await pageName() === 'production' && await (await fieldEl('replicas')).evaluate((e) => e.value) === '3' && await page.$('.modal .wizard-page [aria-invalid=true]') === null,
      'a wrong value left behind by Back: the page shows the value held, unmarked');
    await next();
    check(await pageName() === '_rest', 'and Next takes it: nothing is held against what is not on the screen — ' + await page.$eval('.modal .wizard-page', (e) => e.textContent).catch(() => ''));
    await back();
    await back();
    check(await pageName() === 'endpoints' && await page.$$eval('.modal .part-item', (x) => x.length) === 1, 'Back: the page before, as it was left');
    await next(); await next();
    check(await pageName() === '_rest' && JSON.stringify(await page.$$eval('.modal .wizard-page .field-name[data-field]', (ls) => ls.map((l) => l.dataset.field))) === '["oncall"]',
      'what no page names (the required oncall): the wizard\'s own last page');
    await next();
    check(await pageName() === '_rest', 'it too is judged');
    await typeIn('oncall', 'billing-primary');
    await next();
    check(await pageName() === 'review' && await stands('Шаг 6 из 6 · Проверка'), 'Review last: ' + await progress());
    const rv = await page.$eval('.modal .wizard-review', (e) => e.textContent);
    check(/Сервис счетов/.test(rv) && /billing-api/.test(rv) && /Счёт/.test(rv) && /Команда витрины/.test(rv) && /billing-primary/.test(rv), 'Review lists everything: ' + rv.slice(0, 200));
    if (SHOTS) await page.screenshot({ path: `${SHOTS}/1280-review.png` });
    // «Изменить» back to Basics: the tier made experimental — «В продакшене» skipped, its value dropped
    await page.click('.modal .wizard-review-page[data-page="basics"] .wizard-edit'); await sleep(400);
    check(await pageName() === 'basics', '«Изменить» jumps to its page');
    await choose('tier', 'experimental');
    check(await stands('Шаг 1 из 5 · Основное'), 'experimental: one page fewer');
    for (let i = 0; i < 4 && await pageName() !== 'review'; i++) await next();
    check(await pageName() === 'review', 'on to Review');
    check(/Не спрашивалось: В продакшене/.test(await page.$eval('.modal .wizard-skipped', (e) => e.textContent).catch(() => '')), 'Review says what was not asked');
    if (SHOTS) await page.screenshot({ path: `${SHOTS}/1280-review-skipped.png` });

    // --- the draft: saved on the server, resumed after a reload --------------------------------------
    check(await drafts('get', target) === 200, 'a draft kept on the server');
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(500);
    await service();
    check(await page.$('.modal .wizard-draft .wizard-resume') !== null, 'reopened: «Продолжить черновик» offered');
    if (SHOTS) await page.screenshot({ path: `${SHOTS}/1280-draft.png` });
    await typeIn('slug', 'Bad Slug');   // typed before the draft is taken: it goes with the page it was typed on
    await page.click('.modal .wizard-resume'); await sleep(500);
    check(await pageName() === 'review' && /billing-api/.test(await page.$eval('.modal .wizard-review', (e) => e.textContent)), 'resumed where it was left, its values back');
    const b1 = await count();
    await live(page, '.modal .wizard-submit');
    await page.waitForFunction(() => !document.querySelector('.modal'), { timeout: 10000 }).catch(() => {});
    check(await count() === b1 + 1, 'submit: ONE change');
    const last = await page.evaluate((g) => window.loretileLog(g).then((t) => cljs.core.pr_str(cljs.core.last(cljs.reader.read_string(t)))), gid);
    check(/"slug" "billing-api"/.test(last) && /"tier" "experimental"/.test(last) && /"oncall" "billing-primary"/.test(last) && /:has-endpoint/.test(last)
      && /:core\/owned-by "team-shop"/.test(last) && /"path" "\/invoices"/.test(last), 'the service, its endpoint, its owner — together: ' + last.slice(0, 1500));
    check(!/"replicas"/.test(last), 'the skipped page\'s value is left out');
    check(await drafts('get', target) === 404, 'the draft is gone once submitted');

    // --- discarded ---------------------------------------------------------------------------------
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' }); await sleep(400);
    await service();
    await page.click('.modal .wizard-title'); await page.keyboard.type('Черновик');
    await typeIn('slug', 'draft-api'); await choose('tier', 'standard');
    await next();
    await page.click('.modal .wizard-cancel'); await sleep(500);
    check(await drafts('get', target) === 200, 'left half-way: kept as a draft');
    await service();
    await page.click('.modal .wizard-discard'); await sleep(500);
    check(await page.$('.modal .wizard-draft') === null && await drafts('get', target) === 404, '«Удалить черновик»: gone');

    // --- phone and tablet ---------------------------------------------------------------------------
    for (const [w, h] of [[390, 844], [820, 1180]]) {
      await page.setViewport({ width: w, height: h, deviceScaleFactor: 1 }); await sleep(400);
      check(await noOverflow(), `${w}: nothing in the wizard runs off the screen`);
      check(await footInView(), `${w}: Next in view`);
      if (SHOTS) await page.screenshot({ path: `${SHOTS}/${w}-basics.png` });
      await page.click('.modal .wizard-title'); await page.keyboard.type('x');
      await typeIn('slug', 'phone-api'); await choose('tier', 'critical'); await next();
      await page.$eval('.modal .refs-group[data-relation="core/owned-by"] .picker-input', (e) => e.focus());
      await page.keyboard.type('витрин'); await sleep(900); await page.keyboard.press('Enter'); await sleep(300); await next();
      await page.click('.modal .part-add'); await page.click('.modal .part-add'); await sleep(300);
      await page.evaluate(() => document.querySelector('.modal .form').scrollTop = 99999); await sleep(200);
      check(await noOverflow() && await footInView(), `${w}: two endpoint sub-forms, the footer still in view`);
      if (SHOTS) await page.screenshot({ path: `${SHOTS}/${w}-endpoints.png` });
      await page.click('.modal .wizard-cancel'); await sleep(300);
      await drafts('discard', target);
      await service();
    }
    await page.click('.modal .wizard-cancel'); await sleep(300); await drafts('discard', target);
    await page.setViewport({ width: 1280, height: 800, deviceScaleFactor: 1 });

    // --- an add-on action whose form type has a wizard: the flat form's body ---------------------------
    const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer tok-f', 'content-type': 'application/json' },
      body: JSON.stringify(body) }).then((r) => r.json());
    const ONT = 'urn:test:wizard:model', DATA = 'urn:test:wizard:desk';
    check((await patch({ graph: ONT, id: 'o1', create: { title: 'Desk', ontology: 'ontology' },
      nodes: [{ id: 'Desk', title: 'Desk' },
              { id: 'Application', title: 'Application', properties: { fields: { amount: { value: 'integer', min: 1, required: true }, note: { value: 'text' } },
                wizard: [{ name: 'money', label: 'Money', fields: ['amount'] }, { name: 'security', label: 'Security', relations: ['pledges'] }] } },
              { id: 'Customer', title: 'Customer', properties: { fields: { iban: { value: 'text', personal: true }, city: { value: 'text' } },
                wizard: [{ name: 'who', label: 'Who', fields: ['title', 'iban', 'city'] }] } },
              { id: 'Collateral', title: 'Collateral', properties: { fields: { kind: { value: 'text', required: true } } } }],
      edges: [{ from: 'Application', relation: 'pledges', to: 'Collateral', properties: { label: 'pledges', owns: true, max: 2 } }] })).stored, 'an ontology: Application with a wizard');
    check((await patch({ graph: DATA, id: 'd1', create: { title: 'Desk', ontology: ONT }, nodes: [{ id: 'desk', type: 'Desk', title: 'Front desk' },
      { id: 'anna', type: 'Customer', title: 'Anna', properties: { iban: 'DE89 3704', city: 'Wien' } }] })).stored, 'a desk, and a customer');
    await page.evaluate((d, o) => {
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Desk" :ontology "${o}"} {:id "${o}" :title "Desk" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', `"${d}"`); sessionStorage.clear();
    }, DATA, ONT);
    await page.goto(app.base + '#/g/' + encodeURIComponent(DATA) + '/c/desk', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(1200);
    await live(page, '.panel .addon-action[data-action="apply"]'); await sleep(500);
    check(await page.$('.addon-action-form .wizard') !== null && /Money/.test(await page.$eval('.addon-action-form .wizard-progress', (e) => e.textContent).catch(() => '')),
      'the action\'s form is its type\'s wizard');
    const a = await page.evaluateHandle(() => { const l = document.querySelector('.addon-action-form .field-name[data-field="amount"]'); return document.getElementById(l.htmlFor); });
    await a.evaluate((e) => e.focus()); await page.keyboard.type('500'); await page.keyboard.press('Tab'); await sleep(200);
    await page.click('.addon-action-form .wizard-next'); await sleep(300);
    await page.click('.addon-action-form .part-add'); await sleep(200);
    await page.type('.addon-action-form .part-title', 'Car');
    const k = await page.evaluateHandle(() => { const l = document.querySelector('.addon-action-form .part-item .field-name[data-field="kind"]'); return document.getElementById(l.htmlFor); });
    await k.evaluate((e) => e.focus()); await page.keyboard.type('vehicle'); await page.keyboard.press('Tab'); await sleep(200);
    await page.click('.addon-action-form .wizard-next'); await sleep(300);
    check(/note/i.test(await page.$eval('.addon-action-form .wizard-progress', (e) => e.textContent).catch(() => '')) || await page.$('.addon-action-form .wizard-page[data-page="_rest"]') !== null,
      'the optional note, on no page: the wizard\'s own last page');
    await page.click('.addon-action-form .wizard-next'); await sleep(300);
    await live(page, '.addon-action-form .wizard-submit');
    await page.waitForFunction(() => /started/.test((document.querySelector('.notice') || {}).textContent || ''), { timeout: 5000 }).catch(() => {});
    const g = got.filter((x) => x.url === '/action').pop() || {};
    check(JSON.stringify(g.d) === JSON.stringify({ action: 'apply', node: 'desk', graph: DATA, values: { amount: 500 },
      parts: [{ type: 'Collateral', title: 'Car', values: { kind: 'vehicle' }, parts: [], links: [], relation: 'pledges' }], links: [] }),
      'the edge got the flat form\'s body: ' + JSON.stringify(g.d));

    // --- a personal value typed is not kept in the draft ----------------------------------------------
    const personal = () => page.evaluate((d) => fetch('api/drafts', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:op "get" :target "edit ${d} anna"}` }).then((r) => r.text()), DATA);
    const inp = (n) => page.evaluateHandle((n) => { const l = document.querySelector(`.panel .wizard-page .field-name[data-field="${n}"]`); return l && document.getElementById(l.htmlFor); }, n);
    const over = async (n, text) => { await (await inp(n)).evaluate((e) => { e.focus(); e.select(); }); await page.keyboard.type(text); await page.keyboard.press('Tab'); await sleep(200); };
    await page.goto(app.base + '#/g/' + encodeURIComponent(DATA) + '/c/anna', { waitUntil: 'networkidle0' }); await sleep(900);
    await page.click('.panel .wizard-edit-btn'); await sleep(900);
    check(await (await inp('iban')).evaluate((e) => e.value) === 'DE89 3704', 'an edit in pages shows the personal value');
    await over('iban', 'AT61 1904'); await over('city', 'Graz');
    await page.click('.panel .wizard-cancel'); await sleep(600);
    const kept = await personal();
    check(/Graz/.test(kept) && !/AT61/.test(kept) && /:unkept \["iban"\]/.test(kept), 'left half-way: the draft keeps the city, not the IBAN: ' + kept);
    await page.click('.panel .wizard-edit-btn'); await sleep(900);
    check(/Личные данные в черновике не хранятся — введите заново: Iban\./.test(await page.$eval('.panel .wizard-unkept', (e) => e.textContent).catch(() => '')), 'the offer says what to enter again');
    await page.click('.panel .wizard-resume'); await sleep(900);
    check(await (await inp('city')).evaluate((e) => e.value) === 'Graz' && await (await inp('iban')).evaluate((e) => e.value) === 'DE89 3704', 'resumed: the city typed, the IBAN the node has');
    for (let i = 0; i < 3 && await page.$('.panel .wizard-next') !== null; i++) { await page.click('.panel .wizard-next'); await sleep(400); }
    await live(page, '.panel .wizard-submit'); await sleep(1200);
    const iban = await page.evaluate((d) => fetch('api/graph/vault', { method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ graph: d, op: 'read', node: 'anna' }) }).then((r) => r.text()), DATA);
    const log2 = await page.evaluate((d) => window.loretileLog(d), DATA);
    check(/"city" "Graz"/.test(log2) && !/"iban" nil/.test(log2) && /DE89 3704/.test(iban), 'saved: the city changed, the IBAN still there: ' + iban);
  } finally {
    await browser.close();
    await app.stop();
    srv.close();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nWIZARD CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
