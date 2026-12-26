// Sign-in through the company's identity provider, by the server itself
// ([:auth :oidc]: OpenID Connect, code + PKCE, a session cookie) and by an
// OAuth2 access token ([:auth :bearer]: Authorization: Bearer <JWT> the IdP
// signed). A fake IdP here: discovery, authorize, token (checking the client
// secret and the PKCE verifier), JWKS — RS256 with a real key.
// Usage: node test/oidc-check.js (it starts the server: test/lib/app.js)
const http = require('http');
const net = require('net');
const crypto = require('crypto');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const freePort = () => new Promise((ok) => { const s = net.createServer(); s.listen(0, () => { const p = s.address().port; s.close(() => ok(p)); }); });
const b64 = (b) => Buffer.from(b).toString('base64url');

(async () => {
  const { privateKey, publicKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const other = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey;
  const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'k1', use: 'sig', alg: 'RS256' };
  const idpPort = await freePort(), appPort = await freePort();
  const ISS = `http://localhost:${idpPort}`, BASE = `http://localhost:${appPort}/`;
  const jwt = (claims, key = privateKey) => {
    const si = b64(JSON.stringify({ alg: 'RS256', kid: 'k1' })) + '.' + b64(JSON.stringify(claims));
    return si + '.' + b64(crypto.sign('sha256', Buffer.from(si), key));
  };
  const claims = (extra = {}) => ({ iss: ISS, aud: 'loretile', sub: 'sub-7', name: 'Robert P', email: 'robert.p@acme.com', 'cognito:groups': ['editor'],
    exp: Math.floor(Date.now() / 1000) + 600, ...extra });

  // the fake IdP
  const codes = new Map();   // code → {nonce, challenge, redirect}
  const seen = { tokenAuth: null, verifierOk: null };
  const idp = http.createServer((req, res) => {
    const u = new URL(req.url, ISS);
    const json = (o, st = 200) => { res.writeHead(st, { 'content-type': 'application/json' }); res.end(JSON.stringify(o)); };
    if (u.pathname === '/.well-known/openid-configuration') {
      return json({ issuer: ISS, authorization_endpoint: ISS + '/authorize', token_endpoint: ISS + '/token', jwks_uri: ISS + '/jwks' });
    }
    if (u.pathname === '/jwks') return json({ keys: [jwk] });
    if (u.pathname === '/authorize') {
      const q = u.searchParams; const code = 'code-' + crypto.randomBytes(6).toString('hex');
      codes.set(code, { nonce: q.get('nonce'), challenge: q.get('code_challenge'), redirect: q.get('redirect_uri') });
      res.writeHead(302, { location: `${q.get('redirect_uri')}?code=${code}&state=${encodeURIComponent(q.get('state'))}` }); return res.end();
    }
    if (u.pathname === '/token' && req.method === 'POST') {
      let body = ''; req.on('data', (d) => { body += d; });
      req.on('end', () => {
        const f = new URLSearchParams(body); const c = codes.get(f.get('code')); codes.delete(f.get('code'));
        seen.tokenAuth = req.headers.authorization;
        seen.verifierOk = c && b64(crypto.createHash('sha256').update(f.get('code_verifier')).digest()) === c.challenge;
        if (!c || !seen.verifierOk || req.headers.authorization !== 'Basic ' + Buffer.from('loretile:s3cret').toString('base64')) return json({ error: 'invalid_grant' }, 400);
        json({ access_token: 'opaque', token_type: 'Bearer', id_token: jwt(claims({ nonce: c.nonce })) });
      });
      return;
    }
    res.writeHead(404); res.end();
  });
  await new Promise((ok) => idp.listen(idpPort, ok));

  const app = await startApp({ port: appPort, demos: true,
    config: `:auth {:oidc true :bearer true :public-url "http://localhost:${appPort}" :issuer "${ISS}" :client-id "loretile" :client-secret "s3cret"
            :roles-claim "cognito:groups" :logout-url "${ISS}/logout?client_id=loretile"}` });
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    // nobody signed in: the API answers nobody
    check((await fetch(BASE + 'api/graphs')).status === 401, '/api/graphs without a session or token: 401');

    // the login flow: the page → the IdP → back, signed in, where it was going
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument(() => {
      localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    });
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(800);
    check(page.url() === BASE + '#/graphs', `back where it was going after the IdP (${page.url()})`);
    check(seen.verifierOk === true && /^Basic /.test(seen.tokenAuth || ''), 'the code was swapped with the client secret and the PKCE verifier');
    const cookies = await page.cookies();
    const sess = cookies.find((c) => c.name === '__Host-loretile-session');
    check(sess && sess.httpOnly && sess.secure && sess.sameSite === 'Lax', 'a session cookie: HttpOnly, Secure, SameSite=Lax');
    const user = await page.$eval('header .header-user .account-btn', (e) => [e.getAttribute('aria-label'), e.title, e.textContent]).catch(() => []);
    check(user[0] === 'Аккаунт: Robert P' && /editor/.test(user[1]) && /robert\.p@acme\.com/.test(user[1]) && user[2] === 'RP', `the top bar names the person the IdP signed in (${user.join(' | ')})`);
    check(await page.$('.graphs-page .graph-row, .graphs-page li') !== null, 'the graphs list loads');

    // the sign-in belongs to the browser that started it: what it needs to come back is in that
    // browser's own cookie — a callback link sent to someone else signs nobody in. ONE cookie,
    // the same whatever is started, so any number of tabs and background calls do not pile up
    const started = await fetch(BASE + 'auth/login?return=%2F%23%2Fgraphs', { redirect: 'manual' });
    const keep = (started.headers.get('set-cookie') || '').split(';')[0];
    check(/^__Host-loretile-login=[\w-]{43}$/.test(keep) && /HttpOnly; SameSite=Lax/.test(started.headers.get('set-cookie') || ''),
      `/auth/login leaves one key with the browser (${keep.slice(0, 30)}…)`);
    const more = await Promise.all([...Array(60).keys()].map((i) => fetch(BASE + 'auth/login?return=%2F%23%2Ftab' + i, { redirect: 'manual', headers: { cookie: keep } })));
    check(more.every((r) => r.headers.get('set-cookie') === started.headers.get('set-cookie')), 'sixty more sign-ins started in it: the same one cookie');
    const tab = (await fetch(more[7].headers.get('location'), { redirect: 'manual' })).headers.get('location');
    const tabIn = await fetch(tab, { redirect: 'manual', headers: { cookie: keep } });
    check(tabIn.headers.get('location') === '/#/tab7' && /loretile-session=\S+/.test(tabIn.headers.get('set-cookie') || ''),
      `… each tab is signed in to where it was going (${tabIn.status} ${tabIn.headers.get('location')})`);
    const back = (await fetch(started.headers.get('location'), { redirect: 'manual' })).headers.get('location');
    const elsewhere = await fetch(back, { redirect: 'manual' });
    check(elsewhere.status === 403 && !/loretile-session/.test(elsewhere.headers.get('set-cookie') || ''), `its callback in another browser: 403, no session (${elsewhere.status})`);
    const their = (await fetch(BASE + 'auth/login', { redirect: 'manual' })).headers.get('set-cookie').split(';')[0];
    const asThem = await fetch(back, { redirect: 'manual', headers: { cookie: their } });
    check(asThem.headers.get('location') === '/auth/login?return=%2F' && !/loretile-session/.test(asThem.headers.get('set-cookie') || ''),
      `… in one that signs in here itself: its own sign-in starts, no session yet (${asThem.status} ${asThem.headers.get('location')})`);
    const here = await fetch(back, { redirect: 'manual', headers: { cookie: keep } });
    check(here.status === 302 && here.headers.get('location') === '/#/graphs' && /loretile-session=\S+/.test(here.headers.get('set-cookie') || ''),
      `… in the one that started it: signed in, where it was going (${here.status} ${here.headers.get('location')})`);
    const off = await fetch(BASE + 'auth/login?return=%2F%09%2Fevil.test', { redirect: 'manual' });
    const offBack = (await fetch(off.headers.get('location'), { redirect: 'manual' })).headers.get('location');
    const landed = await fetch(offBack, { redirect: 'manual', headers: { cookie: (off.headers.get('set-cookie') || '').split(';')[0] } });
    check(landed.headers.get('location') === '/', `a return that leaves the site («/<tab>/…»): the start page (${JSON.stringify(landed.headers.get('location'))})`);

    // a write the cookie authenticates must come from this site
    const cookie = `__Host-loretile-session=${sess.value}`;
    const fromElsewhere = await fetch(BASE + 'api/graph/rows', { method: 'POST', headers: { cookie, origin: 'https://evil.test', 'content-type': 'application/json' }, body: '{"graph":"urn:loretile:demo:platform"}' });
    check(fromElsewhere.status === 403, `a POST with the cookie from another site: 403 (${fromElsewhere.status})`);
    const fromHere = await fetch(BASE + 'api/graph/rows', { method: 'POST', headers: { cookie, origin: `http://localhost:${appPort}`, 'x-loretile': '1', 'content-type': 'application/json' }, body: '{"graph":"urn:loretile:demo:platform"}' });
    check(fromHere.status === 200, `… and from this site: 200 (${fromHere.status})`);

    // a bearer token: signed by the IdP, for us, valid — and nothing else
    const asBearer = (t) => fetch(BASE + 'api/graphs', { headers: { authorization: 'Bearer ' + t } }).then((r) => r.status);
    check(await asBearer(jwt(claims())) === 200, 'a Bearer JWT the IdP signed: in');
    check(await asBearer(jwt(claims(), other)) === 401, 'signed by another key: 401');
    check(await asBearer(jwt(claims({ aud: 'someone-else' }))) === 401, 'for another audience: 401');
    check(await asBearer(jwt(claims({ exp: Math.floor(Date.now() / 1000) - 5 }))) === 401, 'expired: 401');
    const viewerTok = jwt(claims({ sub: 'agent-1', name: 'Agent', 'cognito:groups': ['viewer'] }));
    const w = await fetch(BASE + 'api/graph/copy', { method: 'POST', headers: { authorization: 'Bearer ' + viewerTok, 'content-type': 'application/json' }, body: '{"graph":"urn:loretile:demo:platform"}' });
    check(w.status === 403, `a viewer's token: no write (${w.status})`);

    // forward auth for a page beside the app (the deploy's Temporal UI): the session's role, else 403, nobody → the login
    const chk = (q, headers = { cookie }) => fetch(BASE + 'auth/check' + q, { headers, redirect: 'manual' });
    check((await chk('?role=editor')).status === 204, 'auth/check: the person holds the role (cognito:groups) — 204');
    check((await chk('?role=flow-operator')).status === 403, '… one they do not hold — 403');
    const nobody = await chk('?role=editor', { 'x-forwarded-uri': '/temporal/namespaces', accept: 'text/html,application/xhtml+xml,*/*;q=0.8' });
    check(nobody.status === 302 && nobody.headers.get('location') === '/auth/login?return=%2Ftemporal%2Fnamespaces',
      `… nobody signed in, a page opened — to the login, back to the page (${nobody.status} ${nobody.headers.get('location')})`);
    const quiet = await chk('?role=editor', { 'x-forwarded-uri': '/temporal/api/v1/poll' });
    check(quiet.status === 401 && !quiet.headers.get('set-cookie') && !quiet.headers.get('location'),
      `… what that page asks by itself starts no sign-in: 401, no cookie (${quiet.status})`);

    // a restart signs nobody out: the session is kept in the database (its hash only)
    await app.down(); await app.up();
    check((await fetch(BASE + 'api/graphs', { headers: { cookie } })).status === 200, 'after a restart the cookie still signs the person in');
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(500);
    const again = await page.$eval('header .header-user .account-btn', (e) => e.getAttribute('aria-label')).catch(() => '');
    check(again === 'Аккаунт: Robert P' && page.url() === BASE + '#/graphs', `… and the page stays signed in, no trip to the IdP (${again} ${page.url()})`);

    // the session ends while the page is open (public issue #24): said as that, not as «No connection» —
    // api/health stays open to anyone; what was typed is held, and offered again after signing in
    const G1 = 'urn:test:oidc:held';
    await page.evaluate((g) => loretile.sync.duplicate_BANG_('urn:loretile:demo:platform', g, 'Платформа'), G1); await sleep(800);
    await page.goto(BASE + '#/g/' + encodeURIComponent(G1) + '/c/team-payments', { waitUntil: 'networkidle0' }); await sleep(1000);
    const field = () => page.evaluateHandle(() => document.querySelector('.node-props .field-name[data-field="channel"]')?.closest('.field-head').nextElementSibling);
    const typed = async (v) => { const f = await field(); await f.focus(); await f.evaluate((e) => e.select()); await page.keyboard.type(v); await page.keyboard.press('Enter'); };
    const value = async () => (await field()).evaluate((e) => e && e.value);
    check(await value() === '#team-payments', 'a graph of their own, a field of a node open');
    const banner = () => page.$eval('div.error', (e) => e.textContent).catch(() => '');
    const kept = () => page.evaluate(() => localStorage.getItem('loretile-unsaved') || '');
    await page.deleteCookie({ name: '__Host-loretile-session', url: BASE });
    check((await fetch(BASE + 'api/health')).status === 200, '/api/health answers without a session');
    await typed('#team-one'); await sleep(1500);
    check(/Ваш вход закончился/.test(await banner()) && !/Нет связи/.test(await banner()), 'the session ended: the banner says so: ' + await banner());
    check(await value() === '#team-one' && !!(await page.$('.node-props .unsaved-mark')), 'the edit that found it so is held, marked');
    if (await page.$('div.error .sign-in-again')) await Promise.all([page.waitForNavigation({ waitUntil: 'networkidle0' }), page.click('div.error .sign-in-again')]);
    await sleep(1500);
    check(/c\/team-payments$/.test(page.url()) && await page.$('header .header-user .account-btn') !== null && await banner() === '', `«Войти снова»: through the IdP, back on the same page (${page.url()})`);
    check(await value() === '#team-one' && !!(await page.$('.node-props .unsaved-mark')), `the edit is offered again, not saved (${await value()})`);
    if (await page.$('.node-props .unsaved-retry')) await page.click('.node-props .unsaved-retry');
    await sleep(1500);
    check(!(await page.$('.node-props .unsaved-mark')) && /"channel" "#team-one"/.test(await page.evaluate(() => loretileLog())), 'its «Повторить» saves it');

    // «Выйти» clears what this device kept
    await page.evaluate(() => { const f = window.fetch; window.fetch = (u, o) => (String(u).includes('graph/append') ? Promise.reject(new TypeError('offline')) : f(u, o)); });
    await typed('#team-two'); await sleep(800);
    check(/#team-two/.test(await kept()), 'an edit held on this device');
    await page.click('header .account-btn'); await sleep(300);
    await Promise.all([page.waitForNavigation({ waitUntil: 'load' }).catch(() => {}), page.evaluate(() => document.querySelector('.account-menu .nav-sign-out, .account-menu [role=menuitem]:last-child').click())]);
    await page.goto(BASE + '#/graphs', { waitUntil: 'networkidle0' }); await sleep(800);
    check(await kept() !== '' && !/#team-two/.test(await kept()), 'signed out: nothing kept of it: ' + await kept());
    const cookie2 = `__Host-loretile-session=${(await page.cookies()).find((c) => c.name === '__Host-loretile-session').value}`;

    // signing out ends the session
    await page.click('header .account-btn'); await sleep(300);
    const acct = await page.evaluate(() => [document.querySelector('.account-menu .account-name')?.textContent + ' ' + document.querySelector('.account-menu .account-email')?.textContent,
      [...document.querySelectorAll('.account-menu [role=menuitem]')].map((e) => e.textContent).join('|')]);
    check(acct[0] === 'Robert P robert.p@acme.com' && acct[1] === 'Главная|Настройки|Выйти', `«Выйти» in the account menu, under Settings; the name and the full address on top (${acct.join(' · ')})`);
    await page.evaluate(() => document.querySelector('.burger').click()); await sleep(300);
    check(await page.$('.drawer .nav-sign-out') === null, '… and no longer in the drawer');
    const out = await page.evaluate(async () => { const r = await fetch('auth/logout', { method: 'POST' }); return [r.status, (await r.json()).to]; });
    check(out[0] === 200 && out[1] === ISS + '/logout?client_id=loretile', `sign out: 200, to [:auth :logout-url] (${out.join(' ')})`);
    const after = await fetch(BASE + 'api/graphs', { headers: { cookie: cookie2 } });
    check(after.status === 401, `the old cookie no longer signs anyone in (${after.status})`);
    // a callback nobody started is refused
    check((await fetch(BASE + 'auth/callback?code=x&state=forged', { redirect: 'manual' })).status === 403, 'a forged callback: 403');
  } finally {
    await browser.close(); await app.stop(); idp.close();
  }
  console.log(failures ? 'OIDC CHECK FAILED' : 'OIDC CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
