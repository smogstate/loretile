// The ACTIVE ROLE (wiki/Sign-In.md § 3c): a person the sign-in proxy names with
// several roles acts as one through the ACCOUNT MENU (their label in the top
// bar is its button): the full address, «Act as» — «Все мои роли» and each
// role as radio items; choosing one narrows every check to it (a cookie the
// server reads on every request): «Мои задачи» shows that role's cards only, a
// ticket to an add-on carries that role only, the button carries the role's
// badge; «Все мои роли» restores them; the choice survives a reload. The menu
// opens by keyboard, arrows move, Escape closes it and gives focus back. A
// person with one role gets the menu without «Act as».
// Usage: node test/active-role-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:active-role:model', DATA = 'urn:test:active-role:cases';
const KEY = 'k'.repeat(40);

(async () => {
  const app = await startApp({ config: `:auth {:trust-headers true} :api {:clients {"flow" "tok-f"}} :clients {"flow" {:ticket-key "${KEY}"}}` });
  const api = (path, body) => fetch(app.base + path, { method: 'POST', headers: { authorization: 'Bearer tok-f', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await api('api/patch', { graph: ONT, id: 'o1', create: { title: 'Кредиты', ontology: 'ontology' }, nodes: [{ id: 'Loan', title: 'Loan' }] })).stored, 'an ontology');
  check((await api('api/patch', { graph: DATA, id: 'd1', create: { title: 'Заявки', ontology: ONT }, nodes: [{ id: 'case1', type: 'Loan', title: 'Заявка 1' }] })).stored, 'a cases graph');
  await fetch(app.base + 'api/graph/grant', { method: 'POST',
    headers: { LORETILE_USER: 'admin@acme.com', LORETILE_ROLES: 'admin', 'content-type': 'application/json', origin: app.base.replace(/\/$/, '') },
    body: JSON.stringify({ graph: DATA, principal: '*', role: 'viewer' }) });
  const { conversation } = await api('api/cards', { op: 'start', id: 'c-1', graph: DATA, target: { kind: 'node', id: 'case1' }, title: 'Заявка 1' });
  const post = (id, title, role) => api('api/cards', { op: 'post', id, conversation: conversation.id, card: { task: true, title, outcomes: ['ok'], roles: [role] } });
  check((await post('A', 'Одобрить кредит', 'credit-officer')).card && (await post('E', 'Для клерка', 'clerk')).card, 'two cards, one per role');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const as = async (login, roles) => {
    const ctx = await browser.createBrowserContext();
    const page = await ctx.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.setExtraHTTPHeaders({ LORETILE_USER: login, LORETILE_ROLES: roles });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.goto(app.base + '#/conversations', { waitUntil: 'networkidle0' });
    await page.reload({ waitUntil: 'networkidle0' });
    return page;
  };
  const until = (page, f, ms = 10000) => page.waitForFunction(f, { timeout: ms }).then(() => true).catch(() => false);
  const cards = (page) => page.$$eval('.tasks .task-card', (es) => es.map((e) => e.dataset.id).sort().join(',')).catch(() => '');
  const ticketRoles = (page) => page.evaluate(async () => {
    const r = await fetch('api/ticket', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ client: 'flow' }) });
    const { ticket } = await r.json();
    return JSON.parse(atob(ticket.split('.')[1].replace(/-/g, '+').replace(/_/g, '/'))).roles.join(',');
  });
  const BTN = '.header-user .account-btn';
  const menu = (page) => page.evaluate(() => { const m = document.querySelector('.account-menu[role=menu]');
    return m && { who: m.querySelector('.account-name')?.textContent, email: m.querySelector('.account-email')?.textContent ?? null,
      big: !!m.querySelector('.account-who .account-avatar.lg'),
      radios: [...m.querySelectorAll('[role=menuitemradio]')].map((e) => e.textContent.replace('✓', '') + (e.getAttribute('aria-checked') === 'true' ? '*' : '')),
      items: [...m.querySelectorAll('[role^=menuitem]')].map((e) => e.textContent.replace('✓', '')),
      note: m.querySelector('.account-note')?.textContent, focus: document.activeElement?.textContent.replace('✓', '') }; });
  const choose = async (page, label) => {
    await page.click(BTN); await page.waitForSelector('.account-menu');
    const i = await page.$$eval('.account-menu [role=menuitemradio]', (es, l) => es.findIndex((e) => e.textContent.replace('✓', '') === l), label);
    const items = await page.$$('.account-menu [role=menuitemradio]');
    await Promise.all([page.waitForNavigation({ waitUntil: 'networkidle0' }), items[i].click()]);
  };
  // acting as one role: the ring and the dot, and the role's name in the label (never colour alone)
  const badge = (page) => page.$eval(BTN, (e) => e.querySelector('.account-avatar.acting .role-dot')
    ? (e.getAttribute('aria-label').match(/«(.+)»/) || [])[1] || '?' : null).catch(() => null);
  // Gmail-like: the button is the round avatar, its initials, nothing else
  const bar = (page) => page.$eval(BTN, (e) => { const a = e.querySelector('.account-avatar'), b = a.getBoundingClientRect();
    return { text: e.textContent, initials: a.textContent, round: getComputedStyle(a).borderRadius === '50%' && Math.abs(b.width - b.height) < 1 && b.width >= 32 && b.width <= 36,
      caret: !!e.querySelector('.caret, svg'), label: e.getAttribute('aria-label'), popup: e.getAttribute('aria-haspopup'), expanded: e.getAttribute('aria-expanded') }; });
  try {
    const olga = await as('olga@acme.com', 'credit-officer, clerk');
    check(await until(olga, () => document.querySelectorAll('.tasks .task-card').length === 2), `all my roles: both cards (${await cards(olga)})`);
    check(await badge(olga) === null && await olga.$('.account-menu') === null, 'all my roles: no ring or dot, the menu closed');
    const b0 = await bar(olga);
    check(b0.text === 'O' && b0.initials === 'O' && b0.round && !b0.caret, `the button is a round avatar with the initials only, no chevron, no name (${JSON.stringify(b0)})`);
    check(b0.label === 'Аккаунт: olga@acme.com' && b0.popup === 'menu' && b0.expanded === 'false', `aria-label, aria-haspopup, aria-expanded (${b0.label} ${b0.popup} ${b0.expanded})`);
    await olga.click(BTN); await olga.waitForSelector('.account-menu');
    const m0 = await menu(olga);
    check(m0.who === 'olga@acme.com' && m0.big && await olga.$eval(BTN, (e) => e.getAttribute('aria-expanded')) === 'true',
      `the button opens the card: the avatar larger, the name/address on top, expanded (${m0.who})`);
    const right = await olga.evaluate(() => [document.querySelector('.account-menu').getBoundingClientRect().right, document.querySelector('.account-btn').getBoundingClientRect().right]);
    check(Math.abs(right[0] - right[1]) < 3, `the card is anchored under the avatar on the right edge (${right.join(' / ')})`);
    check(m0.radios.join('|') === 'Все мои роли*|Credit officer|Clerk', `«Act as»: «Все мои роли» checked, each role readable (${m0.radios.join('|')})`);
    check(/нельзя утвердить/.test(m0.note || ''), `the muted line: still you (${m0.note})`);
    check(m0.items.includes('Настройки') && !m0.items.includes('Выйти'), `Settings, no Sign out with the proxy's sign-in (${m0.items.join('|')})`);
    await olga.mouse.click(5, 600);
    check(await until(olga, () => !document.querySelector('.account-menu'), 2000), 'a click outside closes it');
    // the keyboard: Enter opens (focus on the checked item), arrows move, Escape closes and gives focus back
    await olga.focus(BTN); await olga.keyboard.press('Enter'); await olga.waitForSelector('.account-menu');
    await until(olga, () => document.activeElement?.getAttribute('role') === 'menuitemradio', 2000);
    const f0 = (await menu(olga)).focus;
    await olga.keyboard.press('ArrowDown'); const f1 = (await menu(olga)).focus;
    await olga.keyboard.press('ArrowDown'); const f2 = (await menu(olga)).focus;
    await olga.keyboard.press('ArrowUp'); const f3 = (await menu(olga)).focus;
    check(f0 === 'Все мои роли' && f1 === 'Credit officer' && f2 === 'Clerk' && f3 === 'Credit officer', `Enter opens on the checked item, arrows move (${[f0, f1, f2, f3].join(' → ')})`);
    await olga.keyboard.press('Escape');
    check(await until(olga, () => !document.querySelector('.account-menu') && document.activeElement?.classList.contains('account-btn'), 2000),
      'Escape closes it, focus back on the button');
    check(await ticketRoles(olga) === 'credit-officer,clerk', 'a ticket carries every role');

    await choose(olga, 'Clerk');
    check(await olga.$('.account-menu') === null, 'choosing a role closes the menu and reloads');
    await olga.goto(app.base + '#/conversations', { waitUntil: 'networkidle0' });
    check(await until(olga, () => document.querySelectorAll('.tasks .task-card').length === 1), `acting as clerk: the clerk's card only (${await cards(olga)})`);
    check(await cards(olga) === 'E', 'and it is the clerk\'s');
    check(await ticketRoles(olga) === 'clerk', 'a ticket carries the active role only');
    check(await badge(olga) === 'Clerk', `the avatar carries the role's ring and dot, the label names it (${await badge(olga)})`);
    check((await bar(olga)).text === 'O', 'acting: still only the initials in the bar');
    const title = await olga.$eval(BTN, (e) => e.title);
    check(/olga@acme\.com/.test(title) && /Clerk/.test(title), `the tooltip: the address and the role (${title})`);
    await olga.click(BTN); await olga.waitForSelector('.account-menu');
    const m1 = await menu(olga);
    check(m1.radios.join('|') === 'Все мои роли|Credit officer|Clerk*', 'the menu checks the active role');
    check(await olga.$eval('.account-menu .account-acting', (e) => e.textContent).catch(() => '') === 'в роли «Clerk»', 'the card names the role it acts as');
    await olga.keyboard.press('Escape');

    await olga.reload({ waitUntil: 'networkidle0' });
    check(await badge(olga) === 'Clerk', 'the choice survives a reload');
    check(await until(olga, () => document.querySelectorAll('.tasks .task-card').length === 1), 'and its tasks with it');

    await choose(olga, 'Все мои роли');
    check(await badge(olga) === null, '«Все мои роли» removes the ring and the dot');
    await olga.goto(app.base + '#/conversations', { waitUntil: 'networkidle0' });
    check(await until(olga, () => document.querySelectorAll('.tasks .task-card').length === 2), `«Все мои роли»: both cards again (${await cards(olga)})`);
    check(await ticketRoles(olga) === 'credit-officer,clerk', '… and every role on a ticket');

    // a role not held, by hand: ignored
    await olga.evaluate(() => { document.cookie = 'loretile-active-role=admin; Path=/'; });
    check(await ticketRoles(olga) === 'credit-officer,clerk', 'a role not held never adds one: ignored');

    const ivan = await as('ivan@acme.com', 'clerk');
    check(await ivan.$(BTN) !== null && await badge(ivan) === null, 'one role: the avatar, no ring or dot');
    await ivan.click(BTN); await ivan.waitForSelector('.account-menu');
    const mi = await menu(ivan);
    check(mi.who === 'ivan@acme.com' && mi.email === null && !mi.radios.length && !mi.note && mi.items.join('|') === 'Главная|Настройки', `one role: a menu without «Act as» (${mi.items.join('|')})`);
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
