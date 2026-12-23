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

    // a write the cookie authenticates must come from this site
    const cookie = `__Host-loretile-session=${sess.value}`;
    const fromElsewhere = await fetch(BASE + 'api/graph/rows', { method: 'POST', headers: { cookie, origin: 'https://evil.test', 'content-type': 'application/json' }, body: '{"graph":"urn:loretile:demo:platform"}' });
    check(fromElsewhere.status === 403, `a POST with the cookie from another site: 403 (${fromElsewhere.status})`);
    const fromHere = await fetch(BASE + 'api/graph/rows', { method: 'POST', headers: { cookie, origin: `http://localhost:${appPort}`, 'content-type': 'application/json' }, body: '{"graph":"urn:loretile:demo:platform"}' });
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
    const nobody = await chk('?role=editor', { 'x-forwarded-uri': '/temporal/namespaces' });
    check(nobody.status === 302 && nobody.headers.get('location') === '/auth/login?return=%2Ftemporal%2Fnamespaces',
      `… nobody signed in — to the login, back to the page (${nobody.status} ${nobody.headers.get('location')})`);

    // a restart signs nobody out: the session is kept in the database (its hash only)
    await app.down(); await app.up();
    check((await fetch(BASE + 'api/graphs', { headers: { cookie } })).status === 200, 'after a restart the cookie still signs the person in');
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(500);
    const again = await page.$eval('header .header-user .account-btn', (e) => e.getAttribute('aria-label')).catch(() => '');
    check(again === 'Аккаунт: Robert P' && page.url() === BASE + '#/graphs', `… and the page stays signed in, no trip to the IdP (${again} ${page.url()})`);

    // signing out ends the session
    await page.click('header .account-btn'); await sleep(300);
    const acct = await page.evaluate(() => [document.querySelector('.account-menu .account-name')?.textContent + ' ' + document.querySelector('.account-menu .account-email')?.textContent,
      [...document.querySelectorAll('.account-menu [role=menuitem]')].map((e) => e.textContent).join('|')]);
    check(acct[0] === 'Robert P robert.p@acme.com' && acct[1] === 'Главная|Настройки|Выйти', `«Выйти» in the account menu, under Settings; the name and the full address on top (${acct.join(' · ')})`);
    await page.evaluate(() => document.querySelector('.burger').click()); await sleep(300);
    check(await page.$('.drawer .nav-sign-out') === null, '… and no longer in the drawer');
    const out = await page.evaluate(async () => { const r = await fetch('auth/logout', { method: 'POST' }); return [r.status, (await r.json()).to]; });
    check(out[0] === 200 && out[1] === ISS + '/logout?client_id=loretile', `sign out: 200, to [:auth :logout-url] (${out.join(' ')})`);
    const after = await fetch(BASE + 'api/graphs', { headers: { cookie } });
    check(after.status === 401, `the old cookie no longer signs anyone in (${after.status})`);
    // a callback nobody started is refused
    check((await fetch(BASE + 'auth/callback?code=x&state=forged', { redirect: 'manual' })).status === 403, 'a forged callback: 403');
  } finally {
    await browser.close(); await app.stop(); idp.close();
  }
  console.log(failures ? 'OIDC CHECK FAILED' : 'OIDC CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
