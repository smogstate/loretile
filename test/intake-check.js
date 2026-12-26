// A LONG document through the intake: read in parts with a progress card
// and a stop button, reviewed five topic cards at a time with drafts riding
// inside, links held back until their topics exist; the sitting remembers
// its graph (cards from another graph cannot be accepted), «new
// conversation» asks before shelving undecided cards, and a ghost on the
// map reopens the shelved sitting that proposed it.
// Usage: node test/intake-check.js (it starts the server: test/lib/app.js)

const fs = require('fs');
const http = require('http');
const path = require('path');
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp, live, liveEval } = require('./lib/app');
const CHROME = process.env.CHROME_BIN || '/usr/bin/google-chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

// 12 page-marked pages × ~2.5k chars ≈ 30k → two parts at the 20k cap.
// Plain text on purpose: chunking does not care where the markers came
// from, and a one-line PDF page clips at its media box
const FIXTURE = path.join(__dirname, 'fixture-long.txt');
fs.writeFileSync(FIXTURE, Array.from({ length: 12 }, (_, i) =>
  `[стр. ${i + 1}] Topic ${i + 1} ` + 'lorem ipsum dolor sit amet '.repeat(92)).join('\n'));

// the model the SERVER calls (a run reading a document of more than 20 parts, chat/server-read?):
// a fake gateway — one candidate per part, named by its paragraph
const parts = [];
const gateway = http.createServer((req, res) => {
  let body = '';
  req.on('data', (c) => (body += c));
  req.on('end', () => {
    const b = JSON.parse(body || '{}');
    const user = (b.messages || []).map((m) => m.content).join('\n');
    const part = user.slice(user.indexOf('Часть '));
    const n = (/Paragraph (\d+)/.exec(part) || [])[1];
    if (user.includes('Часть ')) parts.push(n);
    const text = String(b.system).includes('одно и то же') ? '{"same": false, "why": "-"}'
      : JSON.stringify({ candidates: n ? [{ id: 'para-' + n, title: 'Абзац ' + n, type: 'Concept', definition: 'Абзац номер ' + n, quote: 'Paragraph ' + n }] : [] });
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ content: [{ type: 'text', text }], usage: { input_tokens: 10, output_tokens: 5 } }));
  });
});

(async () => {
  await new Promise((ok) => gateway.listen(0, '127.0.0.1', ok));
  const app = await startApp({ shape: 'anthropic', llm: `{:url "http://127.0.0.1:${gateway.address().port}/v1/messages" :shape :anthropic :model "test"}` });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: CHROME, headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('dialog', (d) => d.accept('Второй граф'));
  await page.setViewport({ width: 1280, height: 800 });

  // the mock answers per call: one topic per page it was sent (with one
  // draft + one question each), and «requires» for every pair it is asked
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.__calls = []; window.__topics = [];
    window.fetch = (url, opts) => {
      if (!String(url).endsWith('api/llm')) return orig(url, opts);
      const body = JSON.parse(opts.body);
      const user = [...body.messages].reverse().find((m) => m.role === 'user' && typeof m.content === 'string').content;
      // an unreachable model: the call throws
      if (/THROW-ME/.test(user)) return Promise.reject(new TypeError('Failed to fetch'));
      window.__calls.push(body.system.includes('Выдели из присланного') ? 'topics' : 'links');
      let reply;
      if (/UNSURE-DOC/.test(user)) {
        // the model unsure of one node, then of one link (2026-12-16: «Any uncertainty — show a card»)
        window.__topics.push(body.system);
        reply = { concepts: [['u-a', 'Альфа'], ['u-b', 'Бета'], ['u-c', 'Гамма'], ['u-d', 'Дельта']].map(([id, title]) => ({ id, type: 'Concept', title, definition: 'Определение: ' + title,
          ...(id === 'u-c' ? { unsure: 'термин употреблён двусмысленно', evidence: 'Бета, Гамма и Дельта' } : {}) })),
          // a question on the node it is unsure of: in auto mode it is put to colleagues at once
          questions: [{ concept: 'u-c', question: 'Что здесь значит Гамма?' }], note: 'ok' };
      } else if (/^- u-/m.test(body.system)) {
        window.__links = (window.__links || []).concat([body.system]);
        const a = [...body.system.matchAll(/^- (\S+) \(«/gm)].map((m) => m[1]);
        const b = [...body.system.matchAll(/^ {2}(\S+) \(«/gm)].map((m) => m[1]);
        const pairs = a.map((x, i) => [x, b[i]]).filter(([x, y]) => x !== 'u-c' && y !== 'u-c').slice(0, 2);
        window.__pairs = pairs.map(([x, y]) => [y, x]);
        reply = { edges: pairs.map(([x, y], i) => ({ from: y, to: x, type: 'requires', why: 'порядок', ...(i === 1 ? { unsure: 'направление — догадка' } : {}) })) };
      } else if (body.system.includes('Выдели из присланного')) {
        window.__topics.push(body.system);
        const pages = [...user.matchAll(/\[стр\. (\d+)\]/g)].map((m) => m[1]);
        reply = {
          concepts: pages.map((p) => ({ id: 't-' + p, type: 'Concept', title: 'Тема ' + p, definition: 'Определение ' + p,
            evidence: '[стр. ' + p + '] Topic ' + p })),
          objects: pages.map((p) => ({ concept: 't-' + p, kind: 'explanation', level: 'novice', text: 'Черновик ' + p })),
          questions: pages.map((p) => ({ concept: 't-' + p, question: 'Вопрос ' + p })),
          note: 'ok',
        };
      } else {
        const ids = [...body.system.matchAll(/^- (\S+) \(«/gm)].map((m) => m[1]);
        const second = [...body.system.matchAll(/^ {2}(\S+) \(«/gm)].map((m) => m[1]);
        reply = { edges: ids.slice(0, 3).map((a, i) => ({ from: second[i], to: a, type: 'requires', why: 'порядок' })) };
      }
      return new Promise((res) => setTimeout(() => res(new Response(JSON.stringify({
        content: [{ type: 'text', text: JSON.stringify(reply) }],
      }), { status: 200 })), 700));
    };
  });

  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); { const g = 'urn:loretile:graph:t' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); } localStorage.setItem('loretile-locale', 'ru');
    ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'].forEach((k) => localStorage.setItem(k, '1'));
  });
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(300);

  await (await page.$('.composer input[type=file]')).uploadFile(FIXTURE);
  let triage = null;
  for (let i = 0; i < 40 && !triage; i++) { await sleep(250); triage = await page.$('.card-triage'); }
  // ATTACHING GOES ON BY ITSELF (2026-12-09: a PDF sat in the composer, «it hangs»): no Send
  check(triage !== null && await page.$('.doc-chip') === null && (await page.evaluate(() => window.__calls.length)) === 0,
    'attached, no Send: the file card at once, nothing left waiting in the composer, no model call yet');
  check(await page.$eval('.card-triage .triage-auto', (e) => !e.checked).catch(() => false), '«Accept everything it proposes» is offered, unticked');
  await G.passTriage(page);   // nothing open yet: the one door asks first
  await sleep(300);

  const prog = await page.$eval('.intake-progress .progress-now', (e) => e.textContent).catch(() => '');
  // either step of part 1: on a loaded machine (make checks, 8 at a time) the
  // triage takes longer and the 700 ms topics answer is already in (2026-11-25);
  // under load it may already be on part 2 (стр. 8–12)
  check(/^стр\. \d+–\d+ · (ищу темы|оцениваю связи) · \d+ с$/.test(prog), 'the progress card names the pages, the step and its seconds: ' + prog);
  check(/fixture-long\.txt · частей: 2/.test(await page.$eval('.intake-progress .progress-head', (e) => e.textContent).catch(() => '')),
    'its head: the file and its parts');
  check((await page.$$('.intake-progress ol.progress-parts > li')).length === 2 && await page.$('.intake-progress .stop') !== null,
    'a segment per part and a stop button while reading');
  // the tally is what the cards show: topics and links (the pile's «из N»), a question per topic here
  for (let i = 0; i < 40 && !/темы [1-9]/.test(await page.$eval('.intake-progress .progress-found', (e) => e.textContent).catch(() => '')); i++) await sleep(100);
  const tally = await page.evaluate(() => {
    const f = (document.querySelector('.intake-progress .progress-found') || {}).textContent || '';
    const n = (k) => +((f.match(new RegExp(k + ' (\\d+)')) || [])[1] || -1);
    const total = +(((document.querySelector('.cards h3') || {}).textContent || '').match(/из (\d+)/) || [])[1];
    return { f, topics: n('темы'), links: n('связи'), questions: n('вопросы'), total };
  });
  check(/^Найдено: темы \d+ · связи \d+ · вопросы \d+$/.test(tally.f) && tally.topics > 0 && tally.topics + tally.links === tally.total
        && tally.questions === tally.topics,
    'a running tally in the graph\'s words, matching the pile: ' + tally.f + ' / ' + tally.total);
  await page.screenshot({ path: 'test/shot-intake-progress.png' });

  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  const calls = await page.evaluate(() => window.__calls);
  check(calls.filter((c) => c === 'topics').length === 2, 'the document went in 2 parts, not one call');
  check(/частей: 2/.test(await page.$eval('.msgs', (e) => e.textContent)), 'the run reports its parts');
  // THE ROLLING DIGEST: the second part is told what the first proposed — each topic's
  // id, title and meaning, and the links judged among them — the first part nothing
  const tops = await page.evaluate(() => window.__topics);
  check(!/Сводка того, что уже предложено/.test(tops[0]), 'the first part\'s prompt has no digest');
  check(/"objects"/.test(tops[0]) && !/Учебных материалов и вопросов для проверки знаний не предлагай/.test(tops[0]),
    'a graph on «Обучение»: the reading asks for material');
  check(/Сводка того, что уже предложено[^]*- t-1 «Тема 1» \[[^\]]+\]: Определение 1/.test(tops[1]) && /- t-2 «Тема 2»/.test(tops[1])
        && !/- t-12 «Тема 12»/.test(tops[1]),
    'the second part\'s prompt carries the first part\'s topics (title + meaning), not its own');
  check(/- t-\d+ —requires→ t-\d+/.test(tops[1]), 'and the links among them');
  check(/другим именем[^]*возьми его id из сводки/.test(tops[1]), 'and asks to reuse an id for the same thing under another name');

  check((await page.$$('.card')).length === 5, 'only 5 cards on screen');
  check(await page.evaluate(() => cljs.core.count(cljs.core.deref(loretile.chat.cards))) > 12 && /Разобрано 0 из/.test(await page.$eval('.cards h3', (e) => e.textContent)),
    'unticked, nothing was accepted by itself');
  const head = await page.$eval('.cards h3', (e) => e.textContent);
  check(/Разобрано 0 из (\d+)/.test(head) && +head.match(/из (\d+)/)[1] > 12, 'counter covers topics + links: ' + head);
  check(/ещё 7/.test(await page.$eval('.cards', (e) => e.textContent)), 'the rest announced, not shown');
  // the first card (by order — child indexes shift with the pile's header rows)
  check((await page.$$eval('.cards .card', (cs) => cs[0] ? cs[0].querySelectorAll('.draft').length : 0)) === 2, 'draft + question ride on the topic card');
  await page.screenshot({ path: 'test/shot-intake-cards.png' });
  await page.setViewport({ width: 390, height: 844 });
  await sleep(300);
  await page.screenshot({ path: 'test/shot-intake-mobile.png' });
  await page.setViewport({ width: 1280, height: 800 });
  await sleep(300);

  // untick the question on the first topic, accept it
  await page.click('.cards .card .draft:nth-of-type(2) input');
  await sleep(100);
  await live(page, '.cards .card button.primary');
  await sleep(250);
  let log = await page.evaluate(() => loretileLog());
  check(/:concept-id "t-1"[^}]*:text "Черновик 1"|:text "Черновик 1"/.test(log), 'ticked draft landed');
  const talk = (await (await app.op('conversations', { graph: await page.evaluate(() => cljs.core.deref(loretile.store.current)), op: 'list' })).json()).conversations;
  check(!/:question/.test(log) && !talk.some((c) => c.messages[0].text === 'Вопрос 1'), 'unticked question did not become a conversation');
  check(/Разобрано 1 из/.test(await page.$eval('.cards h3', (e) => e.textContent)), 'counter moved');
  check((await page.$$('.card')).length === 5, 'the next card slid in');

  // «new conversation» with cards: asked, kept for later
  await page.click('.chat-head .pt-new');
  await sleep(150);
  check(await page.$('.confirm-new') !== null, 'new conversation asks about undecided cards');
  await page.click('.confirm-new .keep');
  await sleep(1000);
  check((await page.$$('.card')).length === 0, 'kept for later: the panel starts empty');

  // a ghost on the map reopens that sitting
  await page.goto(BASE + '#/', { waitUntil: 'networkidle0' });
  await sleep(1200);
  const ghosts = await page.$$('.node-ghost');
  check(ghosts.length === 11, '11 undecided topics wait on the map as ghosts');
  await ghosts[0].click();
  await sleep(600);
  check((await page.$$('.card')).length === 5, 'a ghost reopens the shelved sitting with its cards');

  // accept every topic → the held-back links become reviewable
  for (let i = 0; i < 11; i++) {
    // a topic card is tagged with its type, «Понятие» (the Learning model's Concept)
    const topic = await page.$$eval('.cards .card', (cs) => cs.findIndex((c) => /^Понятие/.test(c.textContent)));
    if (topic < 0) break;
    await liveEval(page, (n) => document.querySelectorAll('.cards .card')[n].querySelector('button.primary').click(), topic);
    await sleep(150);
  }
  const txt = await page.$eval('.cards', (e) => e.textContent).catch(() => '');
  check(/связь/.test(txt) && !/ждут/.test(txt), 'links appear once their topics exist');

  // another graph: the cards stay, but cannot be accepted there
  await G.newGraph(page, BASE, 'Второй граф');
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' });
  await sleep(300);
  check(await page.$('.card-foreign') !== null, 'cards from another graph are flagged');
  const before = (await page.$$('.card')).length;
  check(await page.$eval('.cards .card button.primary', (b) => b.disabled), 'and cannot be accepted here');
  check((await page.$$('.card')).length === before, 'the pile is untouched');
  await page.screenshot({ path: 'test/shot-intake-foreign.png' });
  await page.click('.card-foreign button');
  await sleep(400);
  check(await page.$('.card-foreign') === null, '«open graph» switches back');

  // discard all: the rest is rejected in the log, then shelved
  await page.click('.chat-head .pt-new');
  await sleep(150);
  await live(page, '.confirm-new .drop-rest');
  await sleep(400);
  log = await page.evaluate(() => loretileLog());
  check(/\[:edge-remove "/.test(log) && (await page.$$('.card')).length === 0, 'discard all rejects the rest');

  // CONTINUE READING into a data graph: a reload after the first part keeps it; the card
  // offers the second, which alone goes to the model, told the first part's topics
  await G.newGraph(page, BASE, 'Третий граф');
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
  await (await page.$('.composer input[type=file]')).uploadFile(FIXTURE);
  for (let i = 0; i < 40 && !(await page.$('.card-triage')); i++) await sleep(250);
  await G.passTriage(page, 'content');
  const doneSegs = () => page.$$eval('.intake-progress ol.progress-parts > li.done', (l) => l.length).catch(() => 0);
  for (let i = 0; i < 100 && (await doneSegs()) < 1; i++) await sleep(50);
  check((await doneSegs()) === 1, 'a data reading: the first of two parts read');
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
  const go = await page.$eval('.reading-resume .resume-go', (e) => e.textContent).catch(() => '');
  check(go === 'Продолжить чтение с части 2 из 2', 'after a reload the card offers the second part: ' + go);
  await page.click('.reading-resume .resume-go');
  await sleep(500);
  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  await sleep(500);
  const rc = await page.evaluate(() => ({ calls: window.__calls, topics: window.__topics }));
  check(rc.calls.filter((c) => c === 'topics').length === 1 && !/\[стр\. 1\] Topic 1 /.test(rc.topics[0] || ''),
    'only the second part went to the model: ' + rc.calls.join(','));
  check(/Сводка того, что уже предложено[^]*- t-1 «Тема 1» \[[^\]]+\]: Определение 1/.test(rc.topics[0] || ''),
    'its prompt carries the first part\'s topics, from the graph');
  check(/:node-set "t-12"/.test(await page.evaluate(() => loretileLog())) && await page.$('.reading-resume') === null,
    'the second part\'s topics are proposed, every part read — the card gone');

  // A LONG FILE ASKS WHAT IT COSTS (2026-12-09: 154 340 characters cut at 100 000 by one line):
  // the file card names the size, the parts and the tokens; «Read all» reads every part,
  // «Only the first 100 000 characters» five. 30 paragraphs of 4 998 characters and a blank
  // line: 150 000 characters, four paragraphs a part
  const BIG = path.join(__dirname, 'fixture-big.txt');
  fs.writeFileSync(BIG, Array.from({ length: 30 }, (_, i) => (`Paragraph ${i + 1} ` + 'x'.repeat(5000)).slice(0, 4998)).join('\n\n') + '\n\n');
  const topicCalls = () => page.evaluate(() => window.__calls.filter((c) => c === 'topics').length);
  const readBig = async (extent) => {
    await (await page.$('.composer input[type=file]')).uploadFile(BIG);
    for (let i = 0; i < 40 && !(await page.$('.card-triage')); i++) await sleep(250);
    const c = await page.evaluate(() => {
      const t = document.querySelector('.card-triage');
      return t && { size: (t.querySelector('.triage-size') || {}).textContent || '',
        ext: [...t.querySelectorAll('.triage-extent')].map((e) => e.value + (e.checked ? '*' : '')).join(','),
        // the card's parts top to bottom: what to do with it first, how much to read second
        order: [...t.querySelectorAll('.triage-h, .triage-choices, .triage-extents')].map((e) =>
          e.classList.contains('triage-how-much') ? 'how-much' : e.classList.contains('triage-h') ? 'what' : e.classList.contains('triage-choices') ? 'choices' : 'extents').join(','),
        said: [...document.querySelectorAll('.msgs .msg-sys')].map((e) => e.textContent).filter((s) => /fixture-big/.test(s)).pop() || '' };
    });
    if (extent) await page.click(`.card-triage .triage-extent[value="${extent}"]`);
    const before = await topicCalls();
    await G.passTriage(page, 'content');
    for (let i = 0; i < 20 && !(await page.$('.intake-progress')); i++) await sleep(100);
    for (let i = 0; i < 80 && await page.$('.intake-progress'); i++) await sleep(250);
    return { card: c, parts: (await topicCalls()) - before };
  };
  // the third graph's cards to the history first: a pile of another graph refuses a file
  await page.click('.chat-head .pt-new'); await sleep(200);
  await page.evaluate(() => { const b = document.querySelector('.confirm-new .keep'); if (b) b.click(); }); await sleep(300);
  await G.newGraph(page, BASE, 'Четвёртый граф');
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
  const all = await readBig(null);
  check(!!all.card && /^150\s000 знаков · частей: 8 · около 112\s500 единиц текста из дневного лимита ассистента \(осталось [\d\s]+\)$/.test(all.card.size),
    'the file card names the size, the parts and the cost: ' + (all.card && all.card.size));
  check(!!all.card && all.card.order === 'what,choices,how-much,extents', 'the file card asks what to do first, then how much to read, each under a heading: ' + (all.card && all.card.order));
  check(!!all.card && /^Прикреплён «fixture-big\.txt»: 150\s000 знаков$/.test(all.card.said), 'the line before it: «Прикреплён «…»: 150 000 знаков»: ' + (all.card && all.card.said));
  check(!!all.card && all.card.ext === 'all*,first', '«Read all» chosen, «Only the first 100 000 characters» offered: ' + (all.card && all.card.ext));
  check(all.parts === 8, '«Read all» reads every part: ' + all.parts + ' calls');
  const first = await readBig('first');
  check(first.parts === 5, '«Only the first 100 000 characters» reads five parts: ' + first.parts + ' calls');

  // MORE THAN 20 PARTS: read by a run ON THE SERVER (harness slice 1) — what it costs asked
  // first, then every part read by one model call there (the gateway), none in the page;
  // its candidates offered as topic cards. 21 paragraphs of 19 000 characters: 21 parts (within the day's limit the check has)
  const HUGE = path.join(__dirname, 'fixture-huge.txt');
  fs.writeFileSync(HUGE, Array.from({ length: 21 }, (_, i) => (`Paragraph ${i + 1} ` + 'y'.repeat(19000)).slice(0, 19000)).join('\n\n') + '\n\n');
  await page.click('.chat-head .pt-new'); await sleep(200);
  await page.evaluate(() => { const b = document.querySelector('.confirm-new .keep'); if (b) b.click(); }); await sleep(300);
  const pageCalls = await topicCalls();
  await (await page.$('.composer input[type=file]')).uploadFile(HUGE);
  for (let i = 0; i < 40 && !(await page.$('.card-triage')); i++) await sleep(250);
  // more than what is left today in the browser's count: «Read all» is not the default then — chosen
  await page.evaluate(() => { const e = document.querySelector('.card-triage .triage-extent[value="all"]'); if (e) e.click(); });
  await G.passTriage(page, 'content');
  let est = '';
  for (let i = 0; i < 40 && !est; i++) { await sleep(250); est = await page.$eval('.run-estimate .run-line', (e) => e.textContent).catch(() => ''); }
  check(/частей 21, около [\d\s]+ единиц текста/.test(est), 'a server read says what it costs before it starts: ' + est);
  check(parts.length === 0, 'and nothing is read before Start');
  await page.click('.run-estimate .run-go');
  for (let i = 0; i < 120 && !(await page.$('.run-card .run-dismiss')); i++) await sleep(250);
  check(parts.length === 21 && new Set(parts).size === 21, `every part read by one model call on the server: ${parts.length} calls, ${new Set(parts).size} parts`);
  check((await topicCalls()) === pageCalls, 'the page itself called no model for it');
  // the pile holds them all (the panel shows five at a time)
  const pile = () => page.evaluate(() => cljs.core.count(cljs.core.filter((c) => cljs.core.seq(cljs.core.get(c, cljs.core.keyword('passages'))), cljs.core.deref(loretile.chat.cards))));
  let huge = 0;
  for (let i = 0; i < 40 && huge < 21; i++) { huge = await pile(); if (huge < 21) await sleep(250); }
  check(huge === 21 && (await page.$$('.card-passages')).length > 0, 'its candidates offered as topic cards, each with its passage: ' + huge);
  fs.unlinkSync(HUGE);
  await page.click('.chat-head .pt-new'); await sleep(200);
  await page.evaluate(() => { const b = document.querySelector('.confirm-new .keep'); if (b) b.click(); }); await sleep(300);

  // A THROWN MODEL ERROR leaves nothing busy: said, and the next Send goes to the model
  const BAD = path.join(__dirname, 'fixture-bad.txt');
  fs.writeFileSync(BAD, 'THROW-ME: the model cannot be reached.');
  await (await page.$('.composer input[type=file]')).uploadFile(BAD);
  for (let i = 0; i < 40 && !(await page.$('.card-triage')); i++) await sleep(250);
  await G.passTriage(page, 'content'); await sleep(1000);
  const busy = await page.evaluate(() => cljs.core.deref(loretile.chat.busy));
  check(busy === false && /Failed to fetch/.test(await page.$eval('.msgs', (e) => e.textContent)), 'a thrown model error is said and leaves busy false');
  const n0 = await page.evaluate(() => window.__calls.length);
  await page.type('.composer textarea', 'привет'); await page.click('.composer .chat-sendbtn'); await sleep(1200);
  check((await page.evaluate(() => window.__calls.length)) === n0 + 1, 'the next Send goes to the model');
  fs.unlinkSync(BIG); fs.unlinkSync(BAD);

  // ANY UNCERTAINTY — SHOW A CARD (2026-12-16): what the model marks `unsure` says why on its
  // card, and neither «Accept all» nor «Accept everything it proposes» takes it in
  const UNSURE = path.join(__dirname, 'fixture-unsure.txt');
  fs.writeFileSync(UNSURE, 'UNSURE-DOC Альфа, Бета, Гамма и Дельта.');
  const unsureRead = async (title, auto) => {
    await page.click('.chat-head .pt-new'); await sleep(200);
    await page.evaluate(() => { const b = document.querySelector('.confirm-new .keep'); if (b) b.click(); }); await sleep(300);
    await G.newGraph(page, BASE, title);
    await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
    await page.evaluate(() => { window.__topics = []; window.__links = []; });
    await (await page.$('.composer input[type=file]')).uploadFile(UNSURE);
    for (let i = 0; i < 40 && !(await page.$('.card-triage')); i++) await sleep(250);
    if (auto) await page.click('.card-triage .triage-auto');
    await G.passTriage(page, 'content');
    for (let i = 0; i < 20 && !(await page.$('.intake-progress')); i++) await sleep(100);
    for (let i = 0; i < 80 && await page.$('.intake-progress'); i++) await sleep(250);
    await sleep(800);
  };
  const accepted = (log, id) => new RegExp(':node-set "' + id + '" \\{[^\\]]*:status :accepted').test(log);
  const linked = (log, a, b) => new RegExp(':edge-set "' + a + '" :requires "' + b + '" \\{[^}]*:status :accepted').test(log);
  const unsureLines = () => page.$$eval('.cards .card-unsure', (es) => es.map((e) => e.textContent));
  // unticked: «Accept all» skips the node the model is unsure about, then the link
  await unsureRead('Пятый граф', false);
  const us = await page.evaluate(() => ({ topics: window.__topics, links: window.__links }));
  check(/поле "unsure": одна короткая фраза/.test(us.topics[0] || '') && /поле "unsure"/.test((us.links || [])[0] || '')
        && /Поля note, why и unsure пиши на языке пользователя — на том, на котором пишет пользователь \(если по его словам не ясно — ru\)/.test(us.topics[0] || ''),
    'both readings ask the model to mark what it is unsure about, in the user\'s language');
  check((await unsureLines()).join('|') === 'ИИ не уверен: термин употреблён двусмысленно', 'the unsure node says why on its card: ' + (await unsureLines()).join('|'));
  check(/^Принять все темы \(3\)$/.test(await page.$eval('.accept-all-topics', (e) => e.textContent).catch(() => '')), '«Accept all» counts 3 topics, not the unsure one');
  await live(page, '.accept-all-topics'); await sleep(1200);
  let ul = await page.evaluate(() => loretileLog());
  check(accepted(ul, 'u-a') && accepted(ul, 'u-b') && accepted(ul, 'u-d') && !accepted(ul, 'u-c'), '«Accept all» took the three, not the unsure one');
  check((await unsureLines()).length === 2 && (await unsureLines()).includes('ИИ не уверен: направление — догадка') && await page.$('.accept-all-links') === null
        && /^2 — посмотрите сами/.test(await page.$eval('.accept-all-held', (e) => e.textContent).catch(() => '')),
    'the unsure link waits too, offered to no «Accept all»: 2 to check by hand');
  const talkOf = async () => (await (await app.op('conversations', { graph: await page.evaluate(() => cljs.core.deref(loretile.store.current)), op: 'list' })).json()).conversations;
  await sleep(500);
  check((await talkOf()).length === 0, 'not in auto mode: no conversation starts by itself (the unsure items and the question are cards)');
  // ticked: everything else goes in by itself, the two stay, counted as left
  await unsureRead('Шестой граф', true);
  ul = await page.evaluate(() => loretileLog());
  const uLinks = await page.evaluate(() => window.__pairs || []);
  check(accepted(ul, 'u-a') && accepted(ul, 'u-b') && accepted(ul, 'u-d') && !accepted(ul, 'u-c'), 'ticked: the three nodes accepted, the unsure one not');
  check(uLinks.length === 2 && linked(ul, ...uLinks[0]) && !linked(ul, ...uLinks[1]), 'the sure link accepted, the unsure one not: ' + JSON.stringify(uLinks));
  check((await unsureLines()).length === 2, 'both stay as cards, each saying why: ' + (await unsureLines()).join('|'));
  check(/Принято 4, осталось 2\./.test(await page.$eval('.msgs', (e) => e.textContent)), '«Accepted 4, left 2»');
  // AUTO MODE PUTS WHAT IT HOLDS BACK TO COLLEAGUES (2026-12-16): each unsure item starts a
  // conversation — the node (a proposal still) on the graph, the link on its from-node —
  // in the assistant's words, the passage as the source; the question on the held node too
  let held = await talkOf();
  const heldBy = (re) => held.find((c) => re.test(c.messages[0].text));
  const onGamma = heldBy(/узел «Гамма»/), onLink = heldBy(/^Предложено: связь /), q = heldBy(/Что здесь значит Гамма/);
  const titles = { 'u-a': 'Альфа', 'u-b': 'Бета', 'u-d': 'Дельта' };
  check(onGamma && onGamma.target.kind === 'graph' && onGamma.messages[0].author === 'assistant' && onGamma.status === 'open'
        && /ИИ не уверен: термин употреблён двусмысленно/.test(onGamma.messages[0].text) && onGamma.messages[0].source === 'Бета, Гамма и Дельта',
    'the unsure node: a conversation on the graph (it is not in it yet), what and why, the passage as the source: ' + JSON.stringify(onGamma));
  check(onLink && onLink.target.kind === 'node' && onLink.target.id === uLinks[1][0]
        && onLink.messages[0].text.includes(titles[uLinks[1][0]]) && onLink.messages[0].text.includes(titles[uLinks[1][1]]) && /направление — догадка/.test(onLink.messages[0].text),
    'the unsure link: on its from-node, naming both ends: ' + JSON.stringify(onLink && [onLink.target, onLink.messages[0].text]));
  check(q && q.target.kind === 'graph' && q.messages[0].source === 'Бета, Гамма и Дельта' && held.length === 3,
    'the question on the held node: a conversation at once, with its topic\'s passage — three in all');
  check(!(await page.$$eval('.cards .card', (cs) => cs.some((c) => /Что здесь значит Гамма/.test(c.textContent)))), 'the question left the card (it is a conversation now)');
  // accepted by hand, it goes in as usual — and its conversation is resolved with the note
  await liveEval(page, () => { const c = [...document.querySelectorAll('.cards .card')].find((c) => /Гамма/.test(c.textContent)); if (c) c.querySelector('button.primary').click(); });
  await sleep(700);
  check(accepted(await page.evaluate(() => loretileLog()), 'u-c'), 'accepted by hand, the unsure node goes in');
  for (let i = 0; i < 20 && (await talkOf()).find((c) => c.id === onGamma.id).status === 'open'; i++) await sleep(250);
  held = await talkOf();
  const gammaNow = held.find((c) => c.id === onGamma.id);
  check(/^Принял\(а\): /.test((gammaNow.resolved || {}).note || ''), 'its conversation: resolved, «Принял(а): …»');
  check(gammaNow.messages[0].cards[0].kind === 'node' && gammaNow.messages[0].cards[0].status === 'accepted',
    'decided in the pile, its card in the conversation reads decided too: ' + JSON.stringify(gammaNow.messages[0].cards));
  // A HELD ITEM IS DECIDABLE IN ITS CONVERSATION (novice walk 2026-12-17): the unsure link's card is
  // on its first message; discarded there, the conversation is resolved and the pile card goes
  check(onLink.messages[0].cards && onLink.messages[0].cards[0].kind === 'link' && onLink.messages[0].cards[0].from === uLinks[1][0],
    'the held link\'s conversation carries it as a card: ' + JSON.stringify(onLink.messages[0].cards));
  const pileHeld = () => page.evaluate(() => cljs.core.count(cljs.core.filter((c) => cljs.core.get(cljs.core.get(c, cljs.core.keyword('data')), cljs.core.keyword('unsure')) != null,
    cljs.core.deref(loretile.chat.cards))));
  check(await pileHeld() === 1, 'the pile still holds it');
  await page.goto(BASE + '#/c/' + encodeURIComponent(uLinks[1][0]), { waitUntil: 'networkidle0' });
  await page.waitForSelector(`.gpopup .conv[data-id="${onLink.id}"]`, { timeout: 10000 });
  await page.$eval(`.gpopup .conv[data-id="${onLink.id}"]`, (c) => { if (!c.classList.contains('expanded')) c.querySelector('.conv-head').click(); });
  await page.waitForSelector(`.gpopup .conv.expanded[data-id="${onLink.id}"] .conv-chg-discard`, { timeout: 5000 });
  await live(page, `.gpopup .conv.expanded[data-id="${onLink.id}"] .conv-chg-discard`);
  for (let i = 0; i < 20 && (await talkOf()).find((c) => c.id === onLink.id).status === 'open'; i++) await sleep(250);
  check(/^Отклонил\(а\): /.test(((await talkOf()).find((c) => c.id === onLink.id).resolved || {}).note || ''), 'discarded in its conversation: resolved, «Отклонил(а): …»');
  for (let i = 0; i < 20 && await pileHeld() > 0; i++) await sleep(250);
  check(await pileHeld() === 0, 'and its card left the reader\'s pile');
  check((await talkOf()).find((c) => c.id === q.id).status === 'open', 'the question stays open: a person answers it');
  fs.unlinkSync(UNSURE);

  fs.unlinkSync(FIXTURE);
  await browser.close();
  await app.stop();
  gateway.close();
  console.log(failures === 0 ? 'INTAKE CHECK OK' : 'INTAKE CHECK FAILED: ' + failures);
  process.exit(failures === 0 ? 0 : 1);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(2); });
