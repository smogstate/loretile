// A sitting's own AI model (`/model`, chat/model!, the palette's :model view,
// loretile.palette): the server lists each provider's live models (GET …/models
// with its key, cached; api/llm/models gives names only), the composer's /model
// opens the palette straight at that view, a pick puts THIS sitting on it — every
// assistant call of the sitting then names it, the server checks it against the
// list and routes there (its shape, its key), a reload keeps it, `/model default`
// goes back to the per-task map, the palette's «Choose AI model ›» does the same,
// and a model the list no longer has is said, never replaced in silence. Two fake
// upstreams — A in Anthropic's shape, B OpenAI-compatible — and nothing faked in
// the page; neither key nor url reaches it.
// Usage: node test/model-command-check.js (it starts the server: test/lib/app.js)
const fs = require('fs');
const http = require('http');
const path = require('path');
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const FIXTURE = path.join(__dirname, 'fixture-model.txt');
fs.writeFileSync(FIXTURE, 'Сеть передаёт пакеты. Маршрутизатор выбирает путь пакета по таблице маршрутов.');
const CONCEPTS = JSON.stringify({ concepts: [{ id: 't-router', type: 'Concept', title: 'Маршрутизатор', definition: 'Выбирает путь пакета по таблице маршрутов.',
  evidence: 'Маршрутизатор выбирает путь пакета' }], note: 'ok' });

// a fake upstream: GET …/models lists `models`; a POST is recorded and answered in its shape
function upstream(models, reply) {
  const calls = []; const lists = [];
  const srv = http.createServer((req, res) => {
    let b = '';
    req.on('data', (d) => { b += d; });
    req.on('end', () => {
      res.setHeader('content-type', 'application/json');
      if (req.method === 'GET' && /\/v1\/models/.test(req.url)) { lists.push(req.headers); res.end(JSON.stringify({ data: models })); return; }
      let body = null; try { body = JSON.parse(b); } catch (_) {}
      calls.push({ url: req.url, headers: req.headers, body });
      res.end(JSON.stringify(reply(body)));
    });
  });
  return new Promise((ok) => srv.listen(0, '127.0.0.1', () => ok({ calls, lists, port: srv.address().port, close: () => srv.close() })));
}

(async () => {
  const A = await upstream([{ id: 'a-model', display_name: 'A Model' }, { id: 'a-big', display_name: 'A Big' }], (body) => ({
    content: [{ type: 'text', text: /Выдели из присланного/.test(body && body.system || '') ? CONCEPTS : 'Отвечает A.' }],
    usage: { input_tokens: 100, output_tokens: 20 },
  }));
  const B = await upstream([{ id: 'b-model' }, { id: 'b-fast', name: 'B Fast' }], (body) => {
    const sys = (body && body.messages && body.messages[0] && body.messages[0].content) || '';
    return { choices: [{ message: { role: 'assistant', content: /Выдели из присланного/.test(sys) ? CONCEPTS : 'Отвечает B (' + body.model + ').' } }],
      usage: { prompt_tokens: 50, completion_tokens: 10 } };
  });
  const app = await startApp({
    llm: `{:providers {"fake-a" {:url "http://127.0.0.1:${A.port}/v1/messages" :shape :anthropic :auth-header "x-api-key" :auth-prefix ""}
                       "fake-b" {:url "http://127.0.0.1:${B.port}/v1/chat/completions"}}
           :tasks {:extract {:provider "fake-a" :model "a-model"} :design {:provider "fake-a" :model "a-model"}
                   :chat {:provider "fake-b" :model "b-model"} :default {:provider "fake-b" :model "b-model"}}}`,
    env: { LLM_KEYS: JSON.stringify({ 'fake-a': 'key-aaa', 'fake-b': 'key-bbb' }) },
  });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new',
    args: ['--no-sandbox', '--disable-gpu'], env: { ...process.env, LANG: process.env.LANG || 'C.UTF-8' },
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 800 });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear();
    const g = 'urn:loretile:graph:t' + Date.now().toString(36);
    localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]');
    localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g));
    localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);

  const box = '.composer textarea';
  const sys = () => page.$$eval('.msg.msg-sys', (ms) => ms.map((m) => m.textContent));
  const lastSys = async () => { const s = await sys(); return s[s.length - 1] || ''; };
  const subRows = () => page.$$eval('.cmd-sub .cmd-list li', (ls) => ls.map((l) => ({ label: l.querySelector('.cmd-label').textContent, on: l.classList.contains('on') })));
  const header = () => page.$eval('.chat-head .chat-model', (e) => e.textContent).catch(() => null);
  const say = async (text, up, n0) => {
    await page.type(box, text); await page.click('.composer button.primary');
    for (let i = 0; i < 60 && up.calls.length <= n0; i++) await sleep(250);
    await sleep(500);
    return up.calls[n0];
  };
  const slashModel = async () => {
    await page.focus(box); await page.type(box, '/model'); await sleep(150);
    await page.keyboard.press('Enter');   // ONE Enter on a complete command runs it (it no longer only completes «/model »)
    for (let i = 0; i < 40 && !(await page.$('.cmd-sub .cmd-list li')); i++) await sleep(100);
  };

  check(!/key-aaa|key-bbb/.test(await page.content()) && !(await page.content()).includes(String(A.port)) && !(await page.content()).includes(String(B.port)),
    'the page holds no key and no upstream url');
  const meta = await page.$eval('meta[name=loretile-backend]', (m) => m.content);
  check(/"fake-a" \{:shape :anthropic\}/.test(meta) && /"fake-b" \{:shape :openai-compat\}/.test(meta), 'the meta gives each provider\'s shape: ' + (meta.match(/:providers \{[^}]*\}[^}]*\}/) || [''])[0]);

  // (1) the composer's /model opens the palette at its model view: the live lists
  await slashModel();
  let rows = await subRows();
  const labels = rows.map((r) => r.label);
  check(await page.$eval('.cmd-sub .cmd-crumb', (e) => e.textContent).catch(() => '') === 'Выбрать ИИ-модель', '/model opens the palette at its model view');
  check(labels[0] === 'Автоматически (по задаче)' && rows[0].on, 'Automatic first, the current one: ' + labels[0]);
  check(['fake-a · a-model', 'fake-a · a-big', 'fake-b · b-model', 'fake-b · b-fast'].every((l) => labels.includes(l)), 'each provider\'s models as it lists them: ' + labels.join(', '));
  check(A.lists.length > 0 && A.lists[0]['x-api-key'] === 'key-aaa' && B.lists.length > 0 && B.lists[0].authorization === 'Bearer key-bbb', 'the server asked each provider with its key');
  const listed = await page.evaluate(() => fetch('api/llm/models', { method: 'POST' }).then((r) => r.text()));
  check(!/key-|127\.0\.0\.1|http/.test(listed), 'api/llm/models gives names only: ' + listed.slice(0, 120));

  // (2) the filter narrows; Enter picks — an OpenAI-compatible one
  await page.type('.cmd-sub .cmd-input', 'fast'); await sleep(150);
  rows = await subRows();
  check(rows.length === 1 && rows[0].label === 'fake-b · b-fast', 'typing filters the view: ' + rows.map((r) => r.label).join(', '));
  await page.keyboard.press('Enter'); await sleep(300);
  check(!(await page.$('.cmd-scrim')), 'the pick closes the palette');
  check(await lastSys() === 'ИИ-модель для этого разговора: fake-b · b-fast', 'a quiet line says so: ' + await lastSys());
  check(await header() === 'fake-b · b-fast', 'the header shows it: ' + await header());

  // (3) the next chat turn AND a reading go to it — in its provider's shape
  let n0 = B.calls.length;
  let c = await say('Привет', B, n0);
  check(!!c && c.body.model === 'b-fast' && !('choice' in c.body) && !('task' in c.body) && c.body.messages[0].role === 'system',
    'a chat turn goes to the chosen model, the OpenAI wire: ' + (c && c.body.model));
  const a0 = A.calls.length; n0 = B.calls.length;
  await (await page.$('.composer input[type=file]')).uploadFile(FIXTURE);
  await G.passTriage(page);
  for (let i = 0; i < 80 && B.calls.length <= n0; i++) await sleep(250);
  c = B.calls[n0];
  check(!!c && c.body.model === 'b-fast' && Array.isArray(c.body.messages) && /Выдели из присланного/.test(c.body.messages[0].content),
    'the document is read by the chosen model too (extract is A\'s otherwise): ' + (c && c.body.model));
  for (let i = 0; i < 40 && !(await page.$('.card')); i++) await sleep(250);
  await sleep(800);
  check(A.calls.length === a0, 'and nothing went to A (' + (A.calls.length - a0) + ')');

  // (4) a reload keeps it, with the sitting
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
  check(await header() === 'fake-b · b-fast', 'the choice survives a reload: ' + await header());
  n0 = B.calls.length;
  c = await say('Ещё раз', B, n0);
  check(!!c && c.body.model === 'b-fast', 'and still routes there: ' + (c && c.body.model));

  // (5) Settings notes it
  await page.goto(BASE + '#/settings', { waitUntil: 'networkidle0' }); await sleep(500);
  check(/Этот разговор: fake-b · b-fast/.test(await page.$eval('.llm-this', (e) => e.textContent).catch(() => '')), 'Settings notes this conversation\'s model');
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(500);

  // (6) /model default: the per-task map again
  await page.type(box, '/model default'); await page.keyboard.press('Escape'); await page.keyboard.press('Enter'); await sleep(400);
  check(await lastSys() === 'ИИ-модель для этого разговора: автоматически, по задаче', '/model default: ' + await lastSys());
  check(await header() === null, 'the header shows nothing chosen');
  n0 = B.calls.length;
  c = await say('Снова', B, n0);
  check(!!c && c.body.model === 'b-model', 'a chat turn is the chat task\'s again: ' + (c && c.body.model));

  // (7) the palette's «Choose AI model ›» is the same view, the same state
  await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(200);
  await page.type('.cmd-input', 'ИИ-модель'); await sleep(200);
  const menu = await page.$$eval('.cmd-list li .cmd-label', (ls) => ls.map((l) => l.textContent));
  check(menu.includes('Выбрать ИИ-модель ›'), 'the menu offers «Choose AI model ›»: ' + menu.join(', '));
  await page.keyboard.press('Enter');
  for (let i = 0; i < 40 && !(await page.$('.cmd-sub .cmd-list li')); i++) await sleep(100);
  await page.type('.cmd-sub .cmd-input', 'a-model'); await sleep(150);
  await page.keyboard.press('Enter'); await sleep(300);
  check(await header() === 'fake-a · a-model', 'picked in the palette: ' + await header());
  const a1 = A.calls.length;
  c = await say('Привет, A', A, a1);
  check(!!c && c.body.model === 'a-model' && typeof c.body.system === 'string' && c.headers['x-api-key'] === 'key-aaa',
    'a chat turn now goes to A, Anthropic\'s wire: ' + (c && c.body.model));

  // (8) a model the list no longer has: said, back on automatic — never another in silence
  // (the sitting is saved 700 ms after its last change: wait until it holds the choice)
  await page.waitForFunction(() => /:choice \{[^}]*"a-model"/.test(localStorage.getItem('loretile-sessions') || ''), { timeout: 10000 }).catch(() => {});
  await page.evaluate(() => {
    const s = localStorage.getItem('loretile-sessions');
    localStorage.setItem('loretile-sessions', s.replace(/:choice \{[^}]*\}/, ':choice {:provider "fake-a" :model "a-gone"}'));
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(1200);
  check(/ИИ-модель fake-a · a-gone больше не предлагается/.test(await lastSys()), 'a vanished model is said: ' + await lastSys());
  check(await header() === null, 'and the sitting is back on automatic');
  const refused = await page.evaluate(() => fetch('api/llm', { method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ task: 'chat', choice: { provider: 'fake-a', model: 'claude-anything' }, messages: [] }) }).then((r) => r.status));
  check(refused === 400, 'the server refuses a model it does not list: ' + refused);

  // (9) the cap counts every provider, a chosen model's calls included
  const u = await page.evaluate(() => fetch('api/llm/usage', { method: 'POST' }).then((r) => r.json()));
  check(u.providers && u.providers['fake-a'] > 0 && u.providers['fake-b'] > 0, 'api/llm/usage counts both: ' + JSON.stringify(u.providers));
  check(!/key-aaa|key-bbb/.test(await page.content()), 'and still no key in the page');

  await browser.close();
  await app.stop();
  A.close(); B.close();
  fs.rmSync(FIXTURE, { force: true });
  console.log(failures ? 'MODEL COMMAND CHECK FAILED' : 'MODEL COMMAND CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
