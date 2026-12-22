// Several AI model providers at once, the model chosen PER TASK ([:llm :tasks],
// loretile.server.llm-route): the browser names only the task, the server picks
// the provider and model, puts in its key and its shape's url. Two fake upstreams
// here — A speaks Anthropic's shape, B the OpenAI-compatible one — and nothing is
// faked in the page: a document read into the graph goes to A, what a person
// types to B; neither key nor url reaches the page; Settings lists who serves
// each task; the server's count is broken down per provider.
// Usage: node test/llm-tasks-check.js (it starts the server: test/lib/app.js)
const fs = require('fs');
const http = require('http');
const path = require('path');
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const FIXTURE = path.join(__dirname, 'fixture-tasks.txt');
fs.writeFileSync(FIXTURE, 'Сеть передаёт пакеты. Маршрутизатор выбирает путь пакета по таблице маршрутов.');

// a fake upstream: records every request, answers in its shape
function upstream(reply) {
  const calls = [];
  const srv = http.createServer((req, res) => {
    let b = '';
    req.on('data', (d) => { b += d; });
    req.on('end', () => {
      let body = null; try { body = JSON.parse(b); } catch (_) {}
      calls.push({ url: req.url, headers: req.headers, body });
      res.setHeader('content-type', 'application/json');
      res.end(JSON.stringify(reply(body)));
    });
  });
  return new Promise((ok) => srv.listen(0, '127.0.0.1', () => ok({ calls, port: srv.address().port, close: () => srv.close() })));
}

(async () => {
  const A = await upstream((body) => ({
    content: [{ type: 'text', text: JSON.stringify(/Выдели из присланного/.test(body && body.system || '')
      ? { concepts: [{ id: 't-router', type: 'Concept', title: 'Маршрутизатор', definition: 'Выбирает путь пакета по таблице маршрутов.',
        evidence: 'Маршрутизатор выбирает путь пакета' }], note: 'ok' }
      : { edges: [] }) }],
    usage: { input_tokens: 100, output_tokens: 20 },
  }));
  const B = await upstream(() => ({
    choices: [{ message: { role: 'assistant', content: 'Здравствуйте — отвечает провайдер B.' } }],
    usage: { prompt_tokens: 50, completion_tokens: 10 },
  }));
  const app = await startApp({
    llm: `{:providers {"fake-a" {:url "http://127.0.0.1:${A.port}/v1/messages" :shape :anthropic :auth-header "x-api-key" :auth-prefix ""}
                       "fake-b" {:url "http://127.0.0.1:${B.port}/v1/chat/completions"}}
           :tasks {:extract {:provider "fake-a" :model "a-model"} :design {:provider "fake-a" :model "a-model"}
                   :chat {:provider "fake-b" :model "b-model"} :default {:provider "fake-b" :model "b-default"}}}`,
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

  const html = await page.content();
  check(!/key-aaa|key-bbb/.test(html) && !html.includes(String(A.port)) && !html.includes(String(B.port)),
    'the page holds no key and no upstream url');

  // 1. what a person types → the chat task → B, in B's shape, B's key, B's model
  await page.type('.composer textarea', 'Привет! Что ты умеешь?');
  await page.click('.composer button.primary');
  for (let i = 0; i < 60 && !B.calls.length; i++) await sleep(250);
  const b = B.calls[0];
  check(!!b && b.body.model === 'b-model' && b.headers.authorization === 'Bearer key-bbb' && !('task' in b.body)
    && Array.isArray(b.body.messages) && b.body.messages[0].role === 'system',
    'typed words go to B: its model, its key, the OpenAI shape, the task taken out [' + (b && JSON.stringify({ m: b.body.model, a: b.headers.authorization })) + ']');
  check(A.calls.length === 0, 'and nothing to A');
  await sleep(800);
  check(/провайдер B/.test(await page.$eval('.chat .msgs', (e) => e.textContent).catch(() => '')), 'B\'s answer is in the chat');

  // 2. a document read into the graph → the extract task → A, in Anthropic's shape
  const bBefore = B.calls.length;
  await (await page.$('.composer input[type=file]')).uploadFile(FIXTURE);
  await G.passTriage(page);
  for (let i = 0; i < 80 && !A.calls.length; i++) await sleep(250);
  const a = A.calls[0];
  check(!!a && a.body.model === 'a-model' && a.headers['x-api-key'] === 'key-aaa' && !a.headers.authorization
    && typeof a.body.system === 'string' && a.headers['anthropic-version'] && !('task' in a.body),
    'the document goes to A: its model, its key in x-api-key, the Anthropic shape [' + (a && JSON.stringify({ m: a.body.model, k: a.headers['x-api-key'] })) + ']');
  for (let i = 0; i < 40 && !(await page.$('.card')); i++) await sleep(250);
  await sleep(1500);
  check(B.calls.length === bBefore, 'and the reading sends nothing to B (' + (B.calls.length - bBefore) + ')');
  check(/Маршрутизатор/.test(await page.$eval('.chat', (e) => e.textContent).catch(() => '')), 'A\'s topic is proposed as a card');

  // 3. the server's count, per provider
  const u = await page.evaluate(() => fetch('api/llm/usage', { method: 'POST' }).then((r) => r.json()));
  check(u.providers && u.providers['fake-a'] > 0 && u.providers['fake-b'] > 0 && u.used === u.providers['fake-a'] + u.providers['fake-b'],
    'api/llm/usage breaks the one count down per provider: ' + JSON.stringify(u.providers));

  // 4. Settings: who serves each task, read-only, never a key
  await page.goto(BASE + '#/settings', { waitUntil: 'networkidle0' }); await sleep(600);
  const rows = await page.$$eval('.llm-tasks tr', (rs) => rs.map((r) => r.textContent));
  check(rows.some((r) => /Чтение документов в граф/.test(r) && /fake-a · a-model/.test(r))
    && rows.some((r) => /Ответы на ваши сообщения/.test(r) && /fake-b · b-model/.test(r))
    && rows.some((r) => /Всё остальное/.test(r) && /fake-b · b-default/.test(r)),
    'Settings lists the provider and model of each task: ' + rows.join(' | '));
  check(!/key-aaa|key-bbb/.test(await page.content()), 'and no key');

  await browser.close();
  await app.stop();
  A.close(); B.close();
  fs.rmSync(FIXTURE, { force: true });
  console.log(failures ? 'LLM TASKS CHECK FAILED' : 'LLM TASKS CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
