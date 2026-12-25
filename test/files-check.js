// The FILE STORE for originals (harness H2, loretile.server.files,
// chat/upload!): two files attached at once — one of them 30 MB — go up to the
// server's file store IN PARTS before a server read, the progress shown
// (.upload-card); the session's Document then holds the original's reference
// (key, sha256, type, size) and the run reads the text from the store. The
// original reads back whole through POST /api/files {op get}; another browser
// gets 404. Twice: with the file:// store (parts through the server) and with
// an s3:// one — a FAKE S3 on its own port (test/lib/fake-s3.js, checking every
// signature): the page uploads STRAIGHT TO THE BUCKET, presigned, in parts with
// their checksums signed (CORS preflighted), and reads it back by a presigned
// GET. The model is a fake GATEWAY. Usage: node test/files-check.js
const http = require('http');
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const { fakeS3 } = require('./lib/fake-s3');

const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const seen = [];
const gateway = http.createServer((req, res) => {
  let body = '';
  req.on('data', (c) => (body += c));
  req.on('end', () => {
    const b = JSON.parse(body || '{}');
    const user = (b.messages || []).map((m) => m.content).join('\n');
    seen.push(user);
    let text = '{"same": false, "why": "-"}';
    if (!String(b.system).includes('одно и то же')) {
      const part = user.slice(user.indexOf('Часть '));
      const terms = [...part.matchAll(/Термин: ([^—\n]+) — ([^\n]+)/g)];
      text = JSON.stringify({ candidates: terms.map(([line, t, d]) => ({
        id: 'term-' + t.trim().toLowerCase().replace(/[^a-zа-я0-9]+/g, '-'), title: t.trim(), type: 'Concept',
        definition: d.trim(), quote: line.trim(), confidence: 0.9 })) });
    }
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ content: [{ type: 'text', text }], usage: { input_tokens: 5, output_tokens: 2 } }));
  });
});

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loretile-files-'));
const BIG = path.join(dir, 'archive.md');
const SMALL = path.join(dir, 'policy.md');
// 30 MB: the term first, then filler (the browser reads the first million characters)
const filler = 'Строка архива без терминов, только чтобы файл был большим.\n';
fs.writeFileSync(BIG, 'Архив.\nТермин: Залог — обеспечение кредита\n' + filler.repeat(Math.ceil(30 * 1024 * 1024 / Buffer.byteLength(filler))));
fs.writeFileSync(SMALL, 'Политика.\nТермин: Скоринг — оценка заёмщика\n');
const bigBytes = fs.statSync(BIG).size;
const bigSha = crypto.createHash('sha256').update(fs.readFileSync(BIG)).digest('hex');

const SEED = '[{:ev/id "e1" :ev/ns "demo" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:node-set "loan" {:title "Кредит" :definition "деньги в долг" :status :accepted}]]}]';

async function open(ctx, app, author) {
  const page = await ctx.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 800 });
  await page.goto(app.base, { waitUntil: 'networkidle0' });
  await page.evaluate((author) => {
    localStorage.setItem('loretile-graphs', '[{:id "urn:loretile:graph:demo" :title "Кредиты"}]');
    localStorage.setItem('loretile-graph', '"urn:loretile:graph:demo"');
    localStorage.setItem('loretile-author', `{:id "${author}" :name "${author}"}`);
    localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  }, author);
  await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await app.loaded(page);
  return page;
}

const text = (page, sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
async function until(f, ms = 30000) { for (let i = 0; i < ms / 100; i++) { const v = await f(); if (v) return v; await sleep(100); } return null; }
// a file read back as the page would: the bytes (file://), or {url} a presigned GET it then fetches (s3://)
const getFile = (page, key) => page.evaluate((key) => fetch('api/files', { method: 'POST', headers: { 'content-type': 'application/edn' },
  body: `{:op "get" :key "${key}" :author {:id "a-vera"}}` }).then(async (r) => {
  const type = r.headers.get('content-type') || '';
  if (r.ok && /edn/.test(type)) {
    const url = /:url "([^"]+)"/.exec(await r.text())[1];
    const g = await fetch(url);
    return { status: g.status, type: g.headers.get('content-type'), size: (await g.arrayBuffer()).byteLength, presigned: true };
  }
  return { status: r.status, type, size: (await r.arrayBuffer()).byteLength };
}), key);

// one store: the whole scenario
async function scenario(browser, label, opts, s3) {
  const app = await startApp({ llm: `{:url "http://127.0.0.1:${gateway.address().port}/v1/messages" :shape :anthropic :model "test"}`, ...opts });
  try {
    await app.seed('demo', SEED);
    const page = await open(await browser.createBrowserContext(), app, 'a-vera');
    seen.length = 0;

    // 1. two files at once, one 30 MB: up in parts, the progress shown
    const parts = [];
    page.on('request', (r) => { if (r.url().endsWith('/api/files') && /:op "part"/.test(r.postData() || '')) parts.push(r.postData().length); });
    // every value the progress bar shows, recorded in the page as it renders (a fast local bucket outruns a poll)
    await page.evaluate(() => {
      window.__progress = [];
      new MutationObserver(() => { const p = document.querySelector('.upload-card progress'); if (p) window.__progress.push(Number(p.value)); })
        .observe(document.body, { subtree: true, childList: true, attributes: true, attributeFilter: ['value'] });
    });
    await (await page.$('.composer input[type=file]')).uploadFile(BIG, SMALL);
    const est = await until(async () => { const t = await text(page, '.run-estimate .run-line'); return t && t; }, 60000);
    const progress = await page.evaluate(() => window.__progress);
    check(!!est, `${label} 1. then the estimate [${est}]`);
    if (s3) {
      const direct = s3.requests.filter((r) => r.method === 'PUT' && r.presigned && r.query.includes('partNumber'));
      check(direct.length >= 4 && direct.every((r) => r.ok && r.origin), `${label} 1. the 30 MB original went STRAIGHT TO THE BUCKET in presigned parts, from the page's origin (${direct.length})`);
      check(s3.requests.some((r) => r.method === 'OPTIONS'), `${label} 1. a cross-origin upload: CORS preflighted`);
      check(direct.every((r) => r.signed.includes('x-amz-checksum-sha256')), `${label} 1. each part's checksum signed`);
      check(parts.length === 0, `${label} 1. no byte through the server (${parts.length} parts to /api/files)`);
      check(s3.uploads.size === 0 && ![...s3.objects.keys()].some((k) => k.includes('incoming')), `${label} 1. completed, the incoming object gone`);
    } else {
      check(parts.length >= 4, `${label} 1. the 30 MB original went up in parts through the server (${parts.length})`);
      check(parts.every((n) => n < 64 * 1024 * 1024), `${label} 1. each part under the request limit`);
    }
    check(progress.some((v) => v > 0 && v < 100), `${label} 1. its progress shown on the way [${[...new Set(progress)].slice(0, 8).join(', ')}]`);
    check(await page.$('.upload-card') === null, `${label} 1. the progress card gone once up`);

    // the documents the read names: references into the store, never the text
    const ds = JSON.parse(await page.evaluate(() => JSON.stringify(cljs.core.clj__GT_js(cljs.core.get(cljs.core.deref(loretile.chat.run_estimate), cljs.core.keyword('docs'))))));
    const big = ds.find((d) => d.name === 'archive.md');
    check(big && big.file && big.file.key === 'sha256/' + bigSha && big['text-key'] && !big.text, `${label} 1. the document names its original (sha256 of the bytes) and its text by key`);

    // 2. the original reads back whole; another browser gets nothing
    const got = await getFile(page, 'sha256/' + bigSha);
    check(got.status === 200 && got.size === bigBytes && /text\/markdown/.test(got.type) && (!s3 || got.presigned),
      `${label} 2. read back whole${s3 ? ', from the bucket by a presigned GET' : ''}: ${got.size} of ${bigBytes} bytes, ${got.type}`);
    const other = await open(await browser.createBrowserContext(), app, 'a-vera');
    check((await getFile(other, 'sha256/' + bigSha)).status === 404, `${label} 2. another browser, the same author id: 404`);

    // 3. the run: its Document holds the reference, the text read from the store
    await page.click('.run-estimate .run-go');
    const gid = await until(() => page.evaluate(() => cljs.core.get(loretile.chat.run.state, cljs.core.keyword('session'))), 10000);
    const done = await until(async () => /готово/.test(await text(page, '.run-card .run-line')), 120000);
    check(done, `${label} 3. the run is done [${await text(page, '.run-card .run-line')}]`);
    const node = await page.evaluate((g) => fetch('api/graph/node', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: `{:graph "${g}" :id "d0" :author {:id "a-vera"}}` }).then((r) => r.text()), gid);
    const props = (() => { try { return JSON.parse(JSON.parse(node).node[1]).properties; } catch (e) { return {}; } })();
    check(props["'sha256"] === bigSha && props["'size"] === bigBytes && props["'media-type"] === 'text/markdown' && props["'file"] === 'sha256/' + bigSha,
      `${label} 3. the session's Document holds the original: ${node.slice(0, 200)}`);
    check(seen.some((u) => u.includes('Термин: Залог')), `${label} 3. the model read the text the store holds`);
    const cards = await until(async () => { const n = await page.$$('.card-passages'); return n.length >= 2 && n; }, 30000);
    check(cards && cards.length === 2, `${label} 3. its candidates as cards (${cards ? cards.length : 0})`);
  } finally {
    await app.stop();
  }
}

(async () => {
  await new Promise((ok) => gateway.listen(0, '127.0.0.1', ok));
  const browser = await puppeteer.launch({ executablePath: CHROME, headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  const s3 = await fakeS3({ key: 'test-key', secret: 'test-secret', region: 'eu-central-1' });
  try {
    await scenario(browser, '[file://]', {});
    await scenario(browser, '[s3://]', {
      config: `:files {:url "s3://bucket/my originals" :endpoint "http://localhost:${s3.port}" :region "eu-central-1"}`,
      env: { AWS_ACCESS_KEY_ID: 'test-key', AWS_SECRET_ACCESS_KEY: 'test-secret' },
    }, s3);
  } finally {
    await browser.close();
    gateway.close();
    s3.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
  console.log(failures === 0 ? 'FILES CHECK OK' : 'FILES CHECK FAILED: ' + failures);
  process.exit(failures === 0 ? 0 : 1);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(2); });
