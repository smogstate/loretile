// Absence and delegation, channels (Flow's E9, E10 — wiki/Sign-In.md § 3b).
// Olga, a credit officer signed in by the proxy (LORETILE_USER, LORETILE_ROLES),
// marks herself absent in Settings, Denis her stand-in, picked by a name
// search — he holds her role too (a stand-in never gains one) but acts as a
// clerk; a card for her role, posted by a client through /api/cards, reaches
// Denis's «My tasks» marked «за olga@…» and he decides it — the core records
// it decided FOR her. Her Channels section saves a mail address and
// Mail as preferred, which the client reads by POST /api/people {op channels}.
// Usage: node test/absence-check.js (it starts the server: test/lib/app.js)
const crypto = require('crypto');
const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:absence:lending', DATA = 'urn:test:absence:cases';
const OLGA_LOGIN = 'olga@acme.com', DENIS_LOGIN = 'denis.stand-in@acme.com';
const idOf = (login) => 'u-' + crypto.createHash('sha256').update(login).digest('hex').slice(0, 16);
const OLGA = idOf(OLGA_LOGIN), DENIS = idOf(DENIS_LOGIN);

(async () => {
  const app = await startApp({ config: ':auth {:trust-headers true} :api {:clients {"flow" "tok-f" "crm" "tok-c"}} :clients {"flow" {}}' });
  const call = (path, tok) => (body) => fetch(app.base + path, { method: 'POST', headers: { authorization: 'Bearer ' + tok, 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then(async (r) => ({ http: r.status, ...(await r.json().catch(() => ({}))) }));
  const flow = call('api/cards', 'tok-f');
  const patch = call('api/patch', 'tok-f');
  const channels = call('api/people', 'tok-f');
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Кредиты', ontology: 'ontology' }, nodes: [{ id: 'Loan', title: 'Loan' }] })).stored, 'an ontology');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Заявки', ontology: ONT }, nodes: [{ id: 'case1', type: 'Loan', title: 'Заявка 1' }] })).stored, 'a cases graph');
  // Denis has been here once: someone known may stand in
  await fetch(app.base + 'api/graphs', { headers: { LORETILE_USER: DENIS_LOGIN, LORETILE_ROLES: 'clerk,credit-officer' } });
  check((await channels({ op: 'channels', person: 'u-0000000000000000' })).http === 404, 'a client: a person never seen is 404');
  check((await call('api/people', 'tok-c')({ op: 'channels', person: DENIS })).http === 403, 'a client without a [:clients] entry: 403');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const open = async (login, roles, hash, acting) => {
    const page = await browser.newPage();
    if (acting) await page.setCookie({ name: 'loretile-active-role', value: acting, url: app.base });
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.setExtraHTTPHeaders({ LORETILE_USER: login, LORETILE_ROLES: roles });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.goto(app.base + hash, { waitUntil: 'networkidle0' });
    await page.reload({ waitUntil: 'networkidle0' });
    return page;
  };
  const until = (page, f, ms = 10000, ...args) => page.waitForFunction(f, { timeout: ms }, ...args).then(() => true).catch(() => false);
  const setValue = (page, sel, v) => page.evaluate((s, x) => {
    const el = document.querySelector(s);
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(el, x);
    el.dispatchEvent(new Event('input', { bubbles: true }));
  }, sel, v);
  const day = (ms) => new Date(ms - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 10);
  try {
    // --- Olga: away today and tomorrow, Denis standing in ---
    const olga = await open(OLGA_LOGIN, 'Credit-Officer', '#/settings');
    check(await until(olga, () => !!document.querySelector('section.absence') && !!document.querySelector('section.channels')),
      'Settings, signed in: «Отсутствие» and «Каналы»');
    check(await olga.$('.absence-save') === null, 'no Save before the days and a stand-in are given (absent, never disabled)');
    await setValue(olga, '.absence-from', day(Date.now()));
    await setValue(olga, '.absence-to', day(Date.now() + 86400000));
    await olga.type('.absence-search', 'stand-in');
    check(await until(olga, (id) => !!document.querySelector(`.absence-person[data-id="${id}"]`), 10000, DENIS), 'the name search finds Denis');
    check(await olga.$(`.absence-person[data-id="${OLGA}"]`) === null, '… never herself');
    await olga.click(`.absence-person[data-id="${DENIS}"]`);
    await olga.waitForSelector('.absence-save');
    await olga.click('.absence-save');
    check(await until(olga, () => /замещает denis\.stand-in@acme\.com/.test((document.querySelector('.absence-current') || {}).textContent || '')),
      'saved: «Вас нет с … по …, замещает denis…»');

    // --- her channels ---
    await olga.$eval('.channels-mail', (e) => e.placeholder).then((ph) => check(ph === OLGA_LOGIN, 'the mail field shows the address she signed in with as its default: ' + ph));
    check((await channels({ op: 'channels', person: OLGA })).links.mail === OLGA_LOGIN, 'a client reads the default mail link');
    await olga.type('.channels-mail', 'o.petrova@acme.com');
    await olga.click('.channel-mail');
    await olga.click('.channels-save');
    check(await until(olga, () => !!document.querySelector('.channels-saved')), 'Channels saved');
    const ch = await channels({ op: 'channels', person: OLGA });
    check(ch.http === 200 && ch.person === OLGA && ch.preferred === 'mail' && ch.links.mail === 'o.petrova@acme.com',
      'the client door: {person preferred links {mail}}: ' + JSON.stringify(ch));

    // --- a card for her role, decided by Denis for her ---
    const { conversation } = await flow({ op: 'start', id: 'c-1', graph: DATA, target: { kind: 'node', id: 'case1' }, title: 'Заявка 1' });
    const posted = await flow({ op: 'post', id: 'T1', conversation: conversation.id,
      card: { task: true, title: 'Одобрить кредит', outcomes: ['approve', 'reject'], roles: ['credit-officer'], deadline: Date.now() + 3600000 } });
    check(posted.http === 200, 'a card for the credit officer posted');
    const denis = await open(DENIS_LOGIN, 'clerk,credit-officer', '#/conversations', 'clerk');
    check(await until(denis, () => !!document.querySelector('.task-card[data-id="T1"]')), 'it reaches Denis\'s «Мои задачи»');
    const meta = await denis.$eval('.task-card[data-id="T1"] .task-for', (e) => e.textContent).catch(() => '');
    check(/за olga@acme\.com/.test(meta), 'marked «за olga@acme.com»: ' + meta);
    await live(denis, '.task-card[data-id="T1"] .task-outcome[data-outcome="approve"]');
    check(await until(denis, () => !document.querySelector('.task-card[data-id="T1"]')), 'Denis decides it: it leaves his tasks');
    const T1 = await flow({ op: 'get', id: 'g-1', card: 'T1' });
    check(T1.status === 'decided' && T1['decided-by'] === DENIS && T1['decided-for'] === OLGA, 'decided by Denis FOR Olga: ' + JSON.stringify(T1));
    await denis.goto(app.base + '#/settings', { waitUntil: 'networkidle0' });
    check(await until(denis, () => /Вы замещаете olga@acme\.com/.test((document.querySelector('.absence-standing-in') || {}).textContent || '')),
      'his Settings: «Вы замещаете olga@acme.com …»');

    // --- Olga back: the absence ended ---
    await olga.bringToFront();
    await olga.click('.absence-clear');
    check(await until(olga, () => !document.querySelector('.absence-current')), 'her absence cleared');
    await flow({ op: 'post', id: 'T2', conversation: conversation.id, card: { task: true, title: 'Ещё одна', outcomes: ['ok'], roles: ['credit-officer'] } });
    const st = await denis.evaluate(async () => (await fetch('api/tasks', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: '{:op "decide" :id "x-1" :card "T2" :outcome "ok"}' })).status);
    check(st === 403, `no longer standing in: his decide of her card is 403 (${st})`);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
