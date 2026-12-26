// Documents into an ontology graph (wiki/Ontology-Graph.md slice 3): with a
// graph on the types ontology open, a dropped document becomes TYPE and
// RELATION cards (the model mocked); accepting writes the property-graph ops
// — a relation brings its two types along, so the order of accepts does not
// matter; reserved ids never become cards; a Turtle/edn file is read by code
// (no model call); an ontology file dropped into a data graph is offered as a model.
// A long PDF into a model: «part i of n», each part's cards as they come, a failed
// part said and the next read, a graph switch mid-reading said (0.99.0: it hung).
// THE ONE DOOR: a document into an empty graph asks what to build, as the «new
// graph» form does — own model (default), a ready model, a course.
// Usage: node test/vocab-intake-check.js (it starts the server: test/lib/app.js)
const fs = require('fs');
const os = require('os');
const path = require('path');
const puppeteer = require('puppeteer-core');
const G = require('./lib/graphs');
const { startApp, appendEdn } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'vocab-'));
const DOC = path.join(dir, 'процессы.md');
fs.writeFileSync(DOC, '# Как работает магазин\n\nБухгалтер выполняет оплату счетов. Оплата идёт в 1С.\n');

const REPLY = {
  types: [{ id: 'process', label: 'процесс', description: 'Шаг работы.', evidence: 'оплату счетов' },
          { id: 'role', label: 'роль', description: 'Кто делает.', evidence: 'Бухгалтер' },
          { id: 'system', label: 'система', description: 'Программа.', evidence: '1С' }],
  relations: [{ id: 'performs', label: 'выполняет', inverse: 'выполняется', from: 'role', to: 'process', evidence: 'Бухгалтер выполняет' },
              { id: 'runs-in', label: 'идёт в', from: 'process', to: 'system', evidence: 'Оплата идёт в 1С' },
              { id: 'implements', label: 'реализует', from: 'process', to: 'process' }],
  note: 'Описание процессов магазина.',
};
// a PDF of `pageTexts` (ASCII; each an array of lines), as test/pdf-check.js makes one
function makePdf(pageTexts) {
  const objs = [];
  const kids = pageTexts.map((_, i) => `${4 + i * 2} 0 R`).join(' ');
  objs.push('1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n');
  objs.push(`2 0 obj\n<< /Type /Pages /Kids [${kids}] /Count ${pageTexts.length} >>\nendobj\n`);
  objs.push('3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n');
  pageTexts.forEach((t, i) => {
    const po = 4 + i * 2, stream = `BT /F1 6 Tf 20 780 Td ${t.map((l) => `(${l}) Tj 0 -8 Td`).join(' ')} ET`;
    objs.push(`${po} 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents ${po + 1} 0 R >>\nendobj\n`);
    objs.push(`${po + 1} 0 obj\n<< /Length ${stream.length} >>\nstream\n${stream}\nendstream\nendobj\n`);
  });
  let out = '%PDF-1.4\n';
  const offsets = [];
  for (const o of objs) { offsets.push(out.length); out += o; }
  const xref = out.length;
  out += `xref\n0 ${objs.length + 1}\n0000000000 65535 f \n` + offsets.map((o) => String(o).padStart(10, '0') + ' 00000 n \n').join('');
  return out + `trailer\n<< /Size ${objs.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF`;
}
// 15 pages of ~4k characters: parts of 20k
const PDF = path.join(dir, 'hotel.pdf');
fs.writeFileSync(PDF, makePdf(Array.from({ length: 15 }, (_, i) => Array.from({ length: 90 }, (_, j) => `Page ${i + 1}, line ${j + 1}: the receptionist books a room.`))));
// another 15 pages, another file: past the budget (no earlier reading of it to continue)
const SPA = path.join(dir, 'spa.pdf');
fs.writeFileSync(SPA, makePdf(Array.from({ length: 15 }, (_, i) => Array.from({ length: 90 }, (_, j) => `Page ${i + 1}, line ${j + 1}: the guest books a massage.`))));
// a derive reply naming the relation that orders the steps (real-model run 2026-11-20)
const DREPLY = { ...REPLY, relations: [...REPLY.relations, { id: 'follows', label: 'идёт после', inverse: 'предшествует', from: 'process', to: 'process' }], ordering: 'follows' };

(async () => {
  const app = await startApp();
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('dialog', (d) => d.accept());
  await page.setViewport({ width: 1280, height: 900 });
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.__calls = []; window.__script = [];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        const body = JSON.parse(opts.body);
        window.__calls.push({ system: body.system, user: body.messages[0].content });
        const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
        const text = typeof reply === 'string' ? reply : JSON.stringify(reply);
        const res = () => new Response(JSON.stringify({ content: [{ type: 'text', text }] }), { status: 200 });
        // a slow model (window.__delay ms a call): what a long document shows meanwhile
        return window.__delay ? new Promise((ok) => setTimeout(() => ok(res()), window.__delay)) : Promise.resolve(res());
      }
      return orig(url, opts);
    };
  });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
  });
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(300);

  const log = () => page.evaluate(() => loretileLog() || '');
  const msgs = () => page.$$eval('.chat .msgs .msg', (els) => els.map((e) => e.textContent).join(' | '));
  let lastCard = null;
  const drop = async (file, script, { go = true } = {}) => {
    await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(400);
    await page.evaluate((s) => { window.__script = s; window.__calls = []; }, script);
    // no Send: attaching goes on by itself — the reading at once here, the file card in a data graph;
    // only a file whose earlier reading is unfinished waits (continue it, or Send to read it from the start)
    const read = async () => ((await msgs()).match(/Прикреплён «/g) || []).length;
    const n = await read();
    await (await page.$('.composer input[type=file]')).uploadFile(file);
    for (let i = 0; i < 100 && (await read()) === n; i++) await sleep(50);
    if (await page.$('.doc-chip')) { await page.click('.composer .chat-sendbtn'); await sleep(300); }
    // a model graph asks too (2026-12-15): «Add its types to this model» is preselected — go
    if (go && await page.$('.card-triage input.triage-choice[value="here"]:checked')) {
      lastCard = await page.$eval('.card-triage', (c) => ({ text: c.textContent, lens: !!c.querySelector('.triage-perspective') }));
      await page.click('.card-triage .triage-go');
    }
    // the reading started about now: a long PDF's checks below count from here
    await sleep(1150);
  };

  // an ontology graph, then a document dropped into its assistant
  await G.newGraph(page, BASE, 'Магазин: онтология', 'model');   // the model «… — онтология» opens, its data graph beside it
  await drop(DOC, [REPLY]);
  check(lastCard && /Добавить его типы в эту онтологию/.test(lastCard.text) && /Извлечь из него онтологию/.test(lastCard.text) && lastCard.lens,
    'a model graph asks too: «Add its types to this model» (preselected) or a new model, and what the model should describe');
  const calls = await page.evaluate(() => window.__calls);
  check(calls.length === 1 && /ВИДЫ вещей/.test(calls[0].system) && /Бухгалтер выполняет/.test(calls[0].user),
    'attached, then Go on the card: the model is asked for kinds of things and how they relate, with the document');
  check((await page.$$('.card-type')).length === 3 && (await page.$$('.card-relation')).length === 2,
    'three type cards and two relation cards');
  check(!(await page.$$eval('.card-relation', (cs) => cs.some((c) => /реализует/.test(c.textContent)))), 'a reserved id never becomes a card');
  check(/Предложено типов: 3, связей: 2/.test(await msgs()), 'the assistant says what it proposed');

  // a relation first: it brings its two pending type cards along, with their words — never a
  // title-only stub (2026-12-22 evals: such stubs left the real types empty)
  check(/Примет с собой: (роль, процесс|процесс, роль)/.test(await page.$$eval('.card-relation', (cs) => cs.map((c) => c.textContent).join(' | '))),
    'a relation card says which type cards it brings along');
  await page.evaluate(() => [...document.querySelectorAll('.card-relation')].find((c) => /выполняет/.test(c.textContent)).querySelector('.relation-accept').click());
  await sleep(500);
  const l1 = await log();
  check(/:node-set "role" \{:title "роль", :definition "Кто делает\."\}/.test(l1) && /:node-set "process" \{:title "процесс", :definition "Шаг работы\."\}/.test(l1)
        && /:edge-set "role" :performs "process" \{:label "выполняет", :inverse "выполняется"\}/.test(l1),
    'accepting a relation writes its pending types (their cards) and the edge with its words, in one change');
  // the rest in one tap each
  await page.evaluate(() => { const b = document.querySelector('.accept-all-topics'); if (b) b.click(); });
  await sleep(500);
  await page.evaluate(() => { [...document.querySelectorAll('.relation-accept')].forEach((b) => b.click()); });
  await sleep(500);
  check(/:definition "Шаг работы\."/.test(await log()), 'a type card accepted later fills in its words (merge)');
  await page.goto(BASE + '#/ontology', { waitUntil: 'networkidle0' }); await sleep(300);
  const page1 = await page.$eval('.ontology-page', (e) => e.textContent);
  check(/процесс/.test(page1) && /роль/.test(page1) && /система/.test(page1) && /выполняет/.test(page1) && /идёт в/.test(page1),
    'the ontology now has the three types and two relations');

  // --- A LONG PDF INTO A MODEL (0.99.0: «it hangs, no cards»): part by part, each
  // part's cards as it comes, «part i of n» meanwhile; a failed part says so and the next goes on
  const model = await page.evaluate(() => cljs.core.deref(loretile.store.current));
  const newChat = async () => { await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
    if (await page.$('.chat-head .pt-new')) { await page.click('.chat-head .pt-new'); await sleep(200);
      await page.evaluate(() => { const b = document.querySelector('.keep'); if (b) b.click(); }); await sleep(200); } };
  await newChat();
  await page.evaluate(() => { window.__delay = 1500; });
  await drop(PDF, [{ types: [{ id: 'guest', label: 'гость', description: 'Кто живёт.' }], relations: [] },
                   'this is not JSON',
                   { types: [{ id: 'booking', label: 'бронь', description: 'Запись о номере.' }],
                     relations: [{ id: 'makes', label: 'делает', from: 'guest', to: 'booking' }], note: 'Гостиница.' }]);
  await sleep(1400);   // the first part answered, the second on its way
  // THE PROGRESS CARD: the file and its size, a segment per part, the part's pages,
  // step and seconds, what was found so far — the same as the cards below
  const card = () => page.evaluate(() => {
    const c = document.querySelector('.intake-progress');
    if (!c) return null;
    const segs = [...c.querySelectorAll('ol.progress-parts > li')];
    return { role: c.getAttribute('role'), live: c.getAttribute('aria-live'), text: c.textContent,
      head: (c.querySelector('.progress-head') || {}).textContent || '', now: (c.querySelector('.progress-now') || {}).textContent || '',
      found: (c.querySelector('.progress-found') || {}).textContent || '', stop: !!c.querySelector('.stop'),
      segs: segs.map((e) => ({ cls: e.className, label: e.getAttribute('aria-label'), title: e.title, text: e.textContent, color: getComputedStyle(e).color })) };
  });
  const pileCount = () => page.evaluate(() => [document.querySelectorAll('.card-type').length, document.querySelectorAll('.card-relation').length]);
  const c1 = await card();
  check(!!c1 && c1.role === 'status' && c1.live === 'polite', 'a long PDF shows a progress card, a polite status');
  check(!!c1 && /hotel\.pdf · 15 стр\./.test(c1.head), 'its head: the file and its pages: ' + (c1 && c1.head));
  check(!!c1 && /^стр\. \d+–\d+ · ищу типы и связи · \d+ с$/.test(c1.now), 'the part\'s pages, the step and its seconds: ' + (c1 && c1.now));
  const nSegs = c1 ? c1.segs.length : 0;
  check(nSegs > 2 && c1.segs.map((x) => x.text.replace(' ✓', '')).join(',') === Array.from({ length: nSegs }, (_, i) => i + 1).join(','),
    'one numbered segment per part: ' + nSegs);
  check(!!c1 && c1.segs[0].cls === 'done' && /✓/.test(c1.segs[0].text) && c1.segs[1].cls === 'reading' && c1.segs.slice(2).every((x) => x.cls === 'waiting')
        && /^стр\. \d+–\d+ — прочитано$/.test(c1.segs[0].label) && /— читаю$/.test(c1.segs[1].label),
    'the first part read ✓, the second being read, the rest waiting — each labelled');
  let pc = await pileCount();
  check(!!c1 && c1.found === `Найдено: типы ${pc[0]} · связи ${pc[1]}` && pc[0] === 1, 'the tally is what the cards show: ' + (c1 && c1.found));
  check(!!c1 && c1.stop, 'Stop while reading');
  check(await page.$$eval('.card-type', (cs) => cs.some((c) => /гость/.test(c.textContent))), 'the first part\'s cards are there before the last part');
  await sleep(2400);   // the second part failed, the third read
  const c2 = await card();
  const failed = c2 && c2.segs[1];
  check(!!failed && failed.cls === 'failed' && /^стр\. \d+–\d+ — ошибка: .+/.test(failed.label) && failed.title === failed.label
        && failed.color === 'rgb(208, 59, 59)',
    'a failed part is red, its error in its title and label: ' + (failed && failed.label + ' ' + failed.color));
  check(!!c2 && c2.segs.filter((x) => x.cls === 'done').length === 2, 'the done count grows');
  pc = await pileCount();
  check(!!c2 && c2.found === `Найдено: типы ${pc[0]} · связи ${pc[1]}` && pc[0] === 2 && pc[1] === 1, 'the tally follows the cards: ' + (c2 && c2.found));
  await sleep(2500);
  check(/стр\. \d+–\d+ — Ошибка: /.test(await msgs()), 'the part that failed says so');
  check(await page.$$eval('.card-type', (cs) => cs.some((c) => /бронь/.test(c.textContent))) && (await page.$$('.card-relation')).length === 1,
    'and the next part goes on: its cards too');
  for (let i = 0; i < 20 && await page.$('.intake-progress'); i++) await sleep(250);
  check(/Предложено типов: 2, связей: 1/.test(await msgs()) && await page.$('.intake-progress') === null, 'at the end: what was proposed, the progress gone');
  check((await page.evaluate(() => window.__calls.length)) === nSegs, 'a segment for each part the model read');
  // THE ROLLING DIGEST: a later part is told what the earlier parts proposed (id, title,
  // meaning, relations), the first part nothing; the failed part's types are not there
  const sysp = (await page.evaluate(() => window.__calls)).map((c) => c.system);
  check(!/Сводка того, что уже предложено/.test(sysp[0]), 'the first part\'s prompt has no digest');
  check(/Сводка того, что уже предложено[^]*- guest «гость»: Кто живёт\./.test(sysp[1]) && /- guest «гость»: Кто живёт\./.test(sysp[2]),
    'the second and third parts\' prompts carry the first part\'s type with its meaning');
  check(sysp.length > 3 && /- booking «бронь»: Запись о номере\./.test(sysp[3]) && /- guest —makes→ booking \(«делает»\)/.test(sysp[3])
        && /другим именем[^]*возьми id из сводки/.test(sysp[3]),
    'a later part\'s digest has the third part\'s type and relation, and asks to reuse their ids');
  // the third reply came back for every later part with the same ids: still ONE booking card
  check((await page.$$eval('.card-type', (cs) => cs.filter((c) => /бронь/.test(c.textContent)).length)) === 1, 'a type proposed again under its id is one card');
  // the seconds tick (a slower model), and Stop ends the reading after the part in hand
  await newChat();
  await page.evaluate(() => { window.__delay = 4000; });
  await drop(PDF, [{ types: [{ id: 'room', label: 'номер', description: 'Где живут.' }], relations: [] }]);
  check(/^[\d\s]+ знаков · частей: 4 · около [\d\s]+ единиц текста из дневного лимита ассистента \(осталось [\d\s]+\)$/
    .test(await page.$eval('.intake-progress .progress-size', (e) => e.textContent).catch(() => '')),
    'the progress card names the size and cost');
  // SEND WHILE BUSY says what runs, Stop at hand, the words kept in the field
  await page.type('.composer textarea', 'ещё вопрос'); await page.click('.composer .chat-sendbtn'); await sleep(200);
  const lastMsg = await page.$$eval('.chat .msgs .msg', (m) => m.map((x) => x.textContent).pop());
  check(/^Ещё читаю «hotel\.pdf» — часть 1 из 4\. Остановите чтение, чтобы отправить другое\.$/.test(lastMsg)
        && await page.$('.intake-progress .stop') !== null,
    'Send while reading says what runs, with Stop on the progress card: ' + lastMsg);
  check((await page.$eval('.composer textarea', (e) => e.value)) === 'ещё вопрос' && (await page.evaluate(() => window.__calls.length)) === 1,
    'the words stay in the field, nothing more is asked of the model');
  await page.click('.composer textarea', { clickCount: 3 }); await page.keyboard.press('Backspace');
  const secs = async () => +(((await card()) || {}).now || '').replace(/.* (\d+) с$/, '$1');
  const s1 = await secs();
  await sleep(2000);
  const s2 = await secs();
  check(s2 >= s1 + 1, `the seconds on the part tick: ${s1} → ${s2}`);
  await page.click('.intake-progress .stop');
  for (let i = 0; i < 30 && await page.$('.intake-progress'); i++) await sleep(250);
  await sleep(500);
  check(await page.$('.intake-progress') === null && (await page.evaluate(() => window.__calls.length)) === 1, 'Stop stops: no part after the one in hand');
  await page.evaluate(() => { window.__delay = 1500; });
  // the graph changed meanwhile: said, never a silent end
  await newChat();
  await drop(PDF, [{ types: [{ id: 'room', label: 'номер', description: 'Где живут.' }], relations: [] }]);
  const data = (await page.evaluate(() => localStorage.getItem('loretile-graphs')).then((r) => r.match(/:id "([^"]+)", :title "Магазин: онтология"/)) || [])[1];
  await page.evaluate((id) => loretile.store.switch_graph_BANG_(id), data);
  await sleep(2500);
  check(/чтение остановлено/.test(await msgs()) && /Магазин: онтология — онтология/.test(await msgs()), 'a graph switch mid-reading says reading stopped and where the cards wait');
  // the unread parts wait in the reading's card, which names the graph they belong to
  check(await page.$eval('.reading-resume .resume-open', (e) => e.textContent).catch(() => '') === 'Откройте «Магазин: онтология — онтология», чтобы продолжить'
        && await page.$('.reading-resume .resume-go') === null,
    'in another graph the interrupted reading says which graph to open to continue');
  await page.evaluate(() => { window.__delay = 0; });
  await page.evaluate((id) => loretile.store.switch_graph_BANG_(id), model); await sleep(500);
  await newChat();

  // --- CONTINUE READING: a reload mid-way loses nothing read; the card offers the rest,
  // which reads only the unread parts, from the graph's stored source, with the digest
  // of what the earlier parts proposed; a failed part is re-read; the same file again offers to continue
  await page.evaluate(() => { window.__delay = 1500; });
  const P = [{ types: [{ id: 'guest', label: 'гость', description: 'Кто живёт.' }], relations: [] },
             { types: [{ id: 'booking', label: 'бронь', description: 'Запись о номере.' }], relations: [{ id: 'makes', label: 'делает', from: 'guest', to: 'booking' }] },
             { types: [{ id: 'room', label: 'номер', description: 'Где живут.' }], relations: [] },
             { types: [{ id: 'invoice', label: 'счёт', description: 'Что платят.' }], relations: [] }];
  await drop(PDF, P);
  const doneSegs = () => page.$$eval('.intake-progress ol.progress-parts > li.done', (l) => l.length).catch(() => 0);
  for (let i = 0; i < 80 && (await doneSegs()) < 2; i++) await sleep(100);
  check((await doneSegs()) === 2 && (await page.$$('.intake-progress ol.progress-parts > li')).length === 4, 'two of the four parts read');
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
  const resume = () => page.evaluate(() => {
    const c = document.querySelector('.reading-resume');
    return c && { text: c.textContent, go: (c.querySelector('.resume-go') || {}).textContent || '', failed: (c.querySelector('.resume-failed') || {}).textContent || '',
      drop: !!c.querySelector('.resume-drop'), segs: [...c.querySelectorAll('ol.progress-parts > li')].map((e) => e.className).join(',') };
  });
  const r1 = await resume();
  check(!!r1 && r1.go === 'Продолжить чтение с части 3 из 4' && !r1.failed && r1.drop && r1.segs === 'done,done,waiting,waiting'
        && /hotel\.pdf · 15 стр\./.test(r1.text) && /Чтение прервано · прочитано частей: 2 из 4/.test(r1.text),
    'after a reload the card offers «Continue reading from part 3 of 4», the two read parts ✓: ' + JSON.stringify(r1));
  check((await page.$$eval('.card-type', (cs) => cs.map((c) => c.textContent).join(' '))).match(/гость|бронь/g).length >= 2,
    'the cards of the parts read are still in the pile');
  // continue: the third part fails, the fourth is read
  await page.evaluate((s) => { window.__script = s; window.__calls = []; }, ['this is not JSON', P[3]]);
  await page.click('.reading-resume .resume-go');
  await sleep(500);
  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  await sleep(300);
  const cc = await page.evaluate(() => window.__calls);
  check(cc.length === 2 && /Материал из файла «hotel\.pdf», часть 3 из 4/.test(cc[0].user) && /часть 4 из 4/.test(cc[1].user),
    'only parts 3 and 4 went to the model: ' + cc.length);
  check(cc.length === 2 && cc.every((c) => /Сводка того, что уже предложено[^]*- guest «гость»: Кто живёт\./.test(c.system)
        && /- booking «бронь»: Запись о номере\./.test(c.system) && /- guest —makes→ booking/.test(c.system)),
    'their prompts carry the digest of what parts 1–2 proposed');
  check(await page.$$eval('.card-type', (cs) => cs.some((c) => /счёт/.test(c.textContent))), 'the fourth part\'s cards arrive');
  const r2 = await resume();
  check(!!r2 && r2.segs === 'done,done,failed,done' && r2.failed === 'Перечитать неудавшиеся части (1)' && !r2.go,
    'the failed third part is offered for a re-read: ' + JSON.stringify(r2));
  await page.evaluate((s) => { window.__script = s; window.__calls = []; }, [P[2]]);
  await page.click('.reading-resume .resume-failed');
  await sleep(500);
  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  await sleep(300);
  check((await page.evaluate(() => window.__calls.length)) === 1 && await page.$$eval('.card-type', (cs) => cs.some((c) => /номер/.test(c.textContent)))
        && await page.$('.reading-resume') === null,
    're-reading the failed part asks the model once, its cards come, every part read — the card gone');
  // Stop after the first part, then the same file attached again: continuing is offered
  await page.evaluate(() => { window.__delay = 2000; });
  await drop(PDF, [P[0]]);
  await page.click('.intake-progress .stop');
  for (let i = 0; i < 30 && await page.$('.intake-progress'); i++) await sleep(250);
  await sleep(300);
  check(((await resume()) || {}).go === 'Продолжить чтение с части 2 из 4', 'Stop leaves the rest to continue');
  await (await page.$('.composer input[type=file]')).uploadFile(PDF); await sleep(1500);
  check(/«hotel\.pdf» уже читался: прочитано частей 1 из 4\. Продолжите чтение ниже/.test(await msgs())
        && ((await resume()) || {}).go === 'Продолжить чтение с части 2 из 4',
    'the same file attached again offers to continue rather than start over');
  await page.evaluate(() => { window.__delay = 0; });
  await page.click('.reading-resume .resume-drop'); await sleep(200);
  check(await page.$('.reading-resume') === null, 'dismissed, the offer is gone');
  await newChat();

  // «ACCEPT EVERYTHING IT PROPOSES» (2026-12-15): off by default; ticked, each part's cards
  // go in as they arrive — the progress card counts them — and a reading continued after a
  // reload keeps the choice
  // part 2 is unsure of one relation, part 3 — read after a reload — names it again: one conversation
  const PAYS = { id: 'pays', label: 'оплачивает', from: 'lodger', to: 'stay', unsure: 'кто платит — догадка', evidence: 'the guest pays' };
  const A = [{ types: [{ id: 'lodger', label: 'жилец', description: 'Кто живёт.' }], relations: [] },
             { types: [{ id: 'stay', label: 'проживание', description: 'Сколько живёт.' }], relations: [{ id: 'has-stay', label: 'проживает', from: 'lodger', to: 'stay' }, PAYS] },
             { types: [{ id: 'suite', label: 'люкс', description: 'Где живут.' }], relations: [PAYS] },
             { types: [{ id: 'bill', label: 'чек', description: 'Что платят.' }], relations: [] }];
  await page.evaluate(() => { window.__delay = 1500; });
  await drop(PDF, A, { go: false });
  check(await page.$eval('.card-triage .triage-auto', (e) => !e.checked).catch(() => false), 'the file card offers «Accept everything it proposes», unticked');
  await page.click('.card-triage .triage-auto'); await page.click('.card-triage .triage-go');
  for (let i = 0; i < 80 && (await doneSegs()) < 2; i++) await sleep(100);
  check(/Принято 3, осталось 1/.test(await page.$eval('.intake-progress .progress-auto', (e) => e.textContent).catch(() => '')),
    'the progress card counts what went in: ' + await page.$eval('.intake-progress .progress-auto', (e) => e.textContent).catch(() => '(none)'));
  check(/:node-set "lodger"/.test(await log()) && /:edge-set "lodger" :has-stay "stay"/.test(await log()) && (await page.$$('.card-type')).length === 0,
    'parts 1–2: their types and relation accepted with no taps, no type card left');
  // the relation it is unsure of stays as a card AND starts a conversation on the model graph at once
  const gm = await page.evaluate(() => cljs.core.deref(loretile.store.current));
  const onPays = async () => (await (await app.op('conversations', { graph: gm, op: 'list' })).json()).conversations.filter((c) => /оплачивает/.test(c.messages[0].text));
  let pays = await onPays();
  check(pays.length === 1 && pays[0].target.kind === 'graph' && pays[0].messages[0].author === 'assistant' && /ИИ не уверен: кто платит — догадка/.test(pays[0].messages[0].text)
        && pays[0].messages[0].source === 'the guest pays' && await page.$('.card-relation .card-unsure') !== null,
    'the unsure relation: its card stays, and a conversation on the model graph, with the passage: ' + JSON.stringify(pays.map((c) => c.messages[0])));
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
  check(((await resume()) || {}).go === 'Продолжить чтение с части 3 из 4', 'a reload: the rest offered');
  await page.evaluate((s) => { window.__script = s; window.__calls = []; }, [A[2], A[3]]);
  await page.click('.reading-resume .resume-go');
  await sleep(500);
  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  await sleep(500);
  check(/:node-set "suite"/.test(await log()) && /:node-set "bill"/.test(await log()) && (await page.$$('.card-type')).length === 0,
    'continued, the reading keeps the choice: parts 3–4 accepted with no taps');
  check(/Принято 2, осталось 1\./.test(await msgs()), 'and says «Accepted 2, left 1»');
  pays = await onPays();
  check(pays.length === 1 && pays[0].status === 'open', 'the same unsure relation read again after the reload: still ONE conversation');
  await page.click('.card-relation .relation-accept');
  for (let i = 0; i < 20 && (await onPays())[0].status === 'open'; i++) await sleep(250);
  check(/:edge-set "lodger" :pays "stay"/.test(await log()) && /^Принял\(а\): /.test(((await onPays())[0].resolved || {}).note || ''),
    'accepted by hand: in the model, its conversation resolved, «Принял(а): …»');
  await page.evaluate(() => { window.__delay = 0; });
  await newChat();

  // PAST TODAY'S BUDGET a reading that would start at once asks first — how much, never what:
  // the file card with the size and «more than is left today», a PDF's pages from–to
  // 40 000 tokens left today: the whole of it (≈ 49 000) is past that, pages 1–4 are not
  await page.evaluate(() => { const u = localStorage.getItem('loretile-llm-usage') || ''; const used = +((u.match(/:tokens (\d+)/) || [])[1] || 0);
    localStorage.setItem('loretile-llm-budget', String(used + 40000)); });
  await drop(SPA, [P[0]], { go: false });
  const over = await page.evaluate(() => {
    const c = document.querySelector('.card-triage');
    const from = c && c.querySelector('.triage-from'), to = c && c.querySelector('.triage-to');
    return c && { size: (c.querySelector('.triage-size') || {}).textContent || '', what: c.querySelectorAll('.triage-choice').length,
      ext: [...c.querySelectorAll('.triage-extent')].map((e) => e.value + (e.checked ? '*' : '')).join(','),
      how: (c.querySelector('.triage-how-much') || {}).textContent || '',
      oneLine: !!(from && to) && Math.abs(from.getBoundingClientRect().top - to.getBoundingClientRect().top) < 2 };
  });
  check(!!over && over.how === 'Сколько прочитать?' && over.oneLine, 'how much to read under its heading, the page range on one line: ' + JSON.stringify(over && { how: over.how, oneLine: over.oneLine }));
  check(!!over && over.what === 2 && over.ext === 'all*,pages' && /больше, чем осталось на сегодня/.test(over.size)
        && (await page.evaluate(() => window.__calls.length)) === 0,
    'past the budget a model graph asks what and how much to read, no model call yet: ' + JSON.stringify(over));
  await page.focus('.card-triage .triage-to'); await sleep(100);
  await page.keyboard.down('Control'); await page.keyboard.press('a'); await page.keyboard.up('Control'); await page.keyboard.type('99'); await page.keyboard.press('Tab'); await sleep(100);
  check(await page.$eval('.card-triage .triage-to', (e) => e.value) === '15', 'a page past the last: the field shows the last one, which is what would be read');
  // left before the page drew the last keystroke again (a busy machine): what is shown is what is read
  const hurried = await page.evaluate(async () => {
    const f = document.querySelector('.card-triage .triage-to');
    const type = (v) => { Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(f, v); f.dispatchEvent(new Event('input', { bubbles: true })); };
    f.focus(); type('9'); await new Promise((r) => setTimeout(r, 200)); type('99'); f.blur();
    return f.value;
  });
  check(hurried === '15', 'the field left in the same frame as the last keystroke shows the last page too: ' + hurried);
  await page.focus('.card-triage .triage-to');
  await page.keyboard.down('Control'); await page.keyboard.press('a'); await page.keyboard.up('Control'); await page.keyboard.type('4'); await sleep(100);
  await page.click('.card-triage .triage-go'); await sleep(1500);
  for (let i = 0; i < 40 && await page.$('.intake-progress'); i++) await sleep(250);
  const spaCalls = await page.evaluate(() => window.__calls);
  check(spaCalls.length === 1 && /\[стр\. 1\]/.test(spaCalls[0].user) && /\[стр\. 4\]/.test(spaCalls[0].user) && !/\[стр\. 5\]/.test(spaCalls[0].user),
    'pages 1–4 picked: one part, only those pages read: ' + spaCalls.map((c) => (c.user.match(/\[стр\. \d+\]/g) || []).join('')).join(' / '));
  await page.evaluate(() => localStorage.removeItem('loretile-llm-budget'));
  await newChat();

  // WHAT THE ONTOLOGY HOLDS IS NOT REWRITTEN by a document (2026-12-25: «Customer» became «customer» with
  // no definition, or an interface): accepted by itself, a type or relation gains only what it lacks
  const rows = async () => { const r = JSON.parse(await (await app.op('rows', { graph: model })).text());
    return { has: (id) => r.nodes.some((n) => n[0] === id), node: (id) => (r.nodes.find((n) => n[0] === id) || [])[2], edge: (f, t, to) => r.edges.map((e) => e[1]).find((e) => e.from === f && e.type === ':' + t && e.to === to) }; };
  const before = await rows();
  const SAME = { types: [{ id: 'process', label: 'Process', description: '', color: '#ff0000', icon: 'gear', fields: { code: { value: 'text' } }, implements: ['Coded'] }],
    interfaces: [{ id: 'role', label: 'Role', description: 'An interface now.', fields: { grade: { value: 'integer' } } },
                 { id: 'Coded', label: 'Coded', description: 'Has a code.', fields: { ref: { value: 'text' } } }],
    value_types: [{ id: 'system', label: 'System', description: '', base: 'text' }],
    relations: [{ id: 'performs', label: 'does', inverse: 'is done by', description: 'x', from: 'role', to: 'process' },
                { id: 'performs', label: 'does', from: 'system', to: 'process' }] };
  const again = async (reply) => {
    await drop(DOC, [reply], { go: false });
    await page.click('.card-triage .triage-auto'); await page.click('.card-triage .triage-go');
    await page.waitForFunction(() => /Предложено типов[^|]*Принято \d/.test([...document.querySelectorAll('.chat .msgs .msg')].map((m) => m.textContent).join('|')), { timeout: 15000 }).catch(() => {});
    await sleep(500);
  };
  await again(SAME);
  const after = await rows();
  const words = ({ title, definition, kind, color, icon }) => JSON.stringify({ title, definition, kind, color, icon });
  for (const id of ['process', 'role', 'system']) check(words(after.node(id)) === words(before.node(id)), `«${id}» keeps its title, definition, kind, colour and icon: ${words(after.node(id))}`);
  check(/code/.test(JSON.stringify(after.node('process').properties)) && !!after.edge('process', 'implements', 'Coded') && /grade/.test(JSON.stringify(after.node('role').properties)),
    'and gains the fields and the interface it lacked');
  check(!/base/.test(JSON.stringify(after.node('system'))), 'a value type\'s declarations do not go onto the type of that id');
  const rel = (e) => JSON.stringify(e && [e.label, e.inverse, e.description]);
  check(rel(after.edge('role', 'performs', 'process')) === rel(before.edge('role', 'performs', 'process')) && rel(after.edge('system', 'performs', 'process')) === rel(before.edge('role', 'performs', 'process')),
    'a relation keeps its words, a new pair of types takes them: ' + rel(after.edge('role', 'performs', 'process')) + rel(after.edge('system', 'performs', 'process')));
  // a field there stays as declared; a second reading of the same writes nothing at all, no card left
  const events = async () => (await app.op('events', { graph: model, after: 0, format: 'json' })).text();
  const n1 = (await events()).length;
  await newChat();
  await again({ ...SAME, types: [{ ...SAME.types[0], fields: { code: { value: 'integer', required: true } } }] });
  check((await events()).length === n1 && (await page.$$('.card-type, .card-relation')).length === 0, 'read again: nothing to add, nothing written, its cards decided');
  check(/Ничего не добавлено, уже есть в онтологии: [^.]*процесс, выполняет\./.test(await msgs()) && /Принято 0, /.test(await msgs()), 'and it says that nothing was added, never that something was accepted: ' + (await msgs()).slice(-160));

  // a link to what the ontology holds as a TYPE stays out, said; the new types go in (2026-12-26: refused whole)
  await newChat();
  await again({ interfaces: [{ id: 'system', label: 'System', description: '' }],
    types: [{ id: 'crm', label: 'CRM', description: 'Клиенты.', implements: ['system'] }, { id: 'shop', label: 'касса', description: 'Продажи.', implements: ['system', 'Coded'] }], relations: [] });
  const casc = await rows();
  check(!!casc.node('crm') && !!casc.node('shop') && !!casc.edge('shop', 'implements', 'Coded') && !casc.edge('crm', 'implements', 'system') && (await page.$$('.card-type')).length === 0
        && /Связи «CRM» с «система» не будет: в этой онтологии это не интерфейс/.test(await msgs()),
    'new types implementing a type of the ontology go in without that link, and it says so: ' + (await msgs()).slice(-300));

  // an EMPTY description is lacking: a document fills it, and never the title; its card says the ontology's name
  await newChat();
  await again({ types: [{ id: 'bare', label: 'голый', description: '' }], relations: [] });
  await newChat();
  await again({ types: [{ id: 'bare', label: 'Bare', description: 'Описан документом.' }], relations: [] });
  const filled = (await rows()).node('bare');
  check(filled.title === 'голый' && filled.definition === 'Описан документом.', 'a document fills an empty description, the title stays: ' + words(filled));

  // WORDS A PERSON TYPED change a title and a relation's words; an empty one erases nothing
  await newChat();
  await page.evaluate(() => { window.__calls = []; window.__script = [{ types: [{ id: 'system', label: 'программа', description: '' }], relations: [{ id: 'performs', label: 'делает', from: 'role', to: 'process' }], note: 'Готово.' }]; });
  await page.type('.composer textarea', 'Переименуй систему в программу'); await page.click('.composer .chat-sendbtn');
  await page.waitForSelector('.card-type .type-accept', { timeout: 15000 }).catch(() => {});
  const asked = await page.$eval('.card-type', (e) => ({ text: e.textContent, dup: !!e.querySelector('.card-dup'), lines: [...e.querySelectorAll('.chg-line')].map((l) => l.textContent) })).catch(() => ({ lines: [] }));
  check(!asked.dup && asked.lines.join('|') === 'система → программа', 'its card says what changes, not that the words stay: ' + JSON.stringify(asked));
  for (const b of ['.type-accept', '.relation-accept']) { await page.evaluate((b) => { const e = document.querySelector(b); if (e) e.click(); }, b); await sleep(900); }
  const typed = await rows();
  check(typed.node('system').title === 'программа' && typed.node('system').definition === 'Программа.'
        && ['role', 'system'].every((f) => typed.edge(f, 'performs', 'process').label === 'делает' && typed.edge(f, 'performs', 'process').inverse === 'выполняется'),
    'typed words rename a type and a relation, on every pair it joins: ' + words(typed.node('system')) + rel(typed.edge('role', 'performs', 'process')) + rel(typed.edge('system', 'performs', 'process')));

  // WHAT THE SERVER HOLDS AT THE MOMENT OF ACCEPTING: a type a colleague adds while the document is read,
  // the tab hidden (it pulls nothing by itself), is not overwritten
  await newChat();
  await page.evaluate(() => { window.__delay = 3000; Object.defineProperty(document, 'hidden', { configurable: true, get: () => true }); });
  const reading = again({ types: [{ id: 'invoice', label: 'Invoice', description: '' }], relations: [{ id: 'sends', label: 'x', from: 'role', to: 'invoice' }] });
  await page.waitForFunction(() => window.__calls.length === 1, { timeout: 15000 }).catch(() => {});
  const write = async (gid, ops) => (await appendEdn(BASE, gid, `{:after ${JSON.parse(await (await app.op('rows', { graph: gid })).text()).head} :events [{:ev/id "c-${Date.now()}" :ev/ns "${gid}" :ev/actor "a-colleague" :ev/ts ${Date.now()} :ev/type :change :ops [${ops}]}]}`)).text();
  await write(model, '[:node-set "invoice" {:title "счёт" :definition "Что оплачивают."}] [:edge-set "role" :sends "invoice" {:label "отправляет"}]');
  check((await rows()).node('invoice').title === 'счёт' && !/Предложено типов/.test(await msgs()), 'a colleague adds a type while the document is read');
  await reading;
  await page.evaluate(() => { window.__delay = 0; delete document.hidden; });
  const race = await rows();
  check(race.node('invoice').title === 'счёт' && race.node('invoice').definition === 'Что оплачивают.' && race.edge('role', 'sends', 'invoice').label === 'отправляет'
        && /Ничего не добавлено, уже есть в онтологии: счёт, отправляет/.test(await msgs()),
    'accepted, it keeps the colleague\'s words, and nothing is said to be added: ' + words(race.node('invoice')) + (await msgs()).slice(-160));

  // no connection: nothing is written blind — the banner says it, the card stays
  await newChat();
  await drop(DOC, [{ types: [{ id: 'cash', label: 'деньги', description: 'Чем платят.' }, { id: 'process', label: 'Process', description: '', fields: { due: { value: 'text' } } }], relations: [] }]);
  check(/название и описание останутся/.test(await page.$eval('.card-type .card-dup', (e) => e.textContent).catch(() => '')), 'a document\'s card for a type already there says its words stay, only what it lacks is added');
  const names = await page.$$eval('.card-type b', (bs) => bs.map((b) => b.textContent));
  check(names.includes('процесс') && !names.includes('Process'), 'and it is called what the ontology calls it, not what the document does: ' + names);
  await page.setOfflineMode(true);
  await page.evaluate(() => document.querySelector('.card-type .type-accept').click()); await sleep(1500);
  check(await page.$('.card-type .type-accept') !== null && /Нет связи/.test(await page.$eval('.error', (e) => e.textContent).catch(() => '')), 'accepted with no connection: the banner, and the card is kept');
  await page.setOfflineMode(false);
  await page.evaluate(() => { const b = document.querySelector('.error button.retry') || document.querySelector('.error button'); if (b) b.click(); }); await sleep(1500);
  check(!(await rows()).has('cash'), 'and nothing was written');
  await page.evaluate(() => document.querySelectorAll('.card-type .type-accept').forEach((b) => b.click())); await sleep(1500);
  check((await rows()).has('cash') && (await page.$$('.card-type')).length === 0, 'back online, the same cards go in');
  await newChat();

  // an ontology FILE is read by code: no model call
  await drop(path.join(__dirname, '..', 'kg', 'ontologies', 'business.edn'), [REPLY]);
  check((await page.evaluate(() => window.__calls.length)) === 0, 'an edn ontology file is read without the model');
  check(/Предложено типов: 7, связей: 15/.test(await msgs()), 'and becomes type and relation cards (7 types, 15 relations)');
  check(/добавлять нечего/.test(await page.$eval('.card-type .card-dup', (e) => e.textContent).catch(() => '')), 'a type already there, the file bringing nothing it lacks, says there is nothing to add');

  // THE ONE DOOR: nothing open (an empty graph on no ontology) — the document is asked about first
  const fresh = async (title) => {
    await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
    if (await page.$('.chat-head .pt-new')) { await page.click('.chat-head .pt-new'); await sleep(200);
      await page.evaluate(() => { const b = document.querySelector('.keep'); if (b) b.click(); }); await sleep(200); }
    // an empty graph in this device's registry, never written: it stays on no model
    // (a graph made by the «new graph» form is on a model from the start)
    await page.evaluate((title) => {
      const g = 'urn:test:' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
      const reg = localStorage.getItem('loretile-graphs') || '[]';
      localStorage.setItem('loretile-graphs', reg.replace(/\]\s*$/, ' {:id "' + g + '" :title "' + title + '"}]'));
      localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g));
    }, title);
    await page.reload({ waitUntil: 'networkidle0' }); await sleep(400);
  };
  await fresh('Пустой');
  await drop(DOC, [{ concepts: [{ id: 'buh', title: 'Бухгалтер', type: 'role', definition: 'Ведёт счета.' }] }]);
  check(await page.$('.card-triage') !== null && (await page.evaluate(() => window.__calls.length)) === 0,
    'a document dropped while nothing is open is asked about first — no model call yet');
  const choices = await page.$$eval('.card-triage .triage-choice', (es) => es.map((e) => ({ v: e.value, on: e.checked, text: e.closest('label').textContent })));
  check(choices.length >= 3 && choices[0].v === 'model' && choices[0].on && /Свою онтологию из этого документа/.test(choices[0].text)
        && choices.filter((c) => c.on).length === 1,
    'the card offers the «new graph» form\'s choices, «Свою онтологию из этого документа» first and chosen');
  // a course is a graph on the Learning model, «Обучение», one of the ready models every server holds
  check(choices.some((c) => c.v === 'urn:loretile:demo:learning-model' && !c.on && /Обучение/.test(c.text)), 'a course is offered, never the default');
  const oid = (await page.evaluate(() => localStorage.getItem('loretile-graphs')).then((r) => r.match(/:id "([^"]+)", :title "Магазин: онтология — онтология"/)) || [])[1];
  check(choices.some((c) => c.v === oid && /По готовой онтологии: Магазин: онтология — онтология/.test(c.text)), 'and each ready model by name');
  await G.passTriage(page, oid); await sleep(1200);
  check(new RegExp(':title "Пустой"(?:, :server\\? true)?, :ontology "' + oid + '"').test(await page.evaluate(() => localStorage.getItem('loretile-graphs'))),
    'content on a chosen ontology: the graph takes that ontology');
  check((await page.evaluate(() => window.__calls.length)) >= 1 && await page.$('.card') !== null && /Бухгалтер/.test(await page.$eval('.cards', (e) => e.textContent).catch(() => '')),
    'and the document is read as its content — topic cards typed by the ontology');

  // an ontology file dropped into a data graph is asked about: a model from it (chosen), or its types into this graph's model — never content
  await drop(path.join(__dirname, '..', 'kg', 'ontologies', 'business.edn'), [REPLY]);
  const fileChoices = await page.$$eval('.card-triage .triage-choice', (es) => es.map((e) => e.value + (e.checked ? '*' : '')));
  check(fileChoices.join(',') === 'model*,types' && (await page.evaluate(() => window.__calls.length)) === 0,
    'an ontology file in a data graph: «Extract an ontology» chosen, «its types into this graph\'s model» offered, no content: ' + fileChoices.join(','));
  await page.evaluate(() => [...document.querySelectorAll('.card-triage button')].pop().click()); await sleep(200);

  // SLICE 4: a kind the ontology lacks — its nodes wait, a card offers to add the type to the ontology graph
  await page.goto(BASE + '#/chat', { waitUntil: 'networkidle0' }); await sleep(300);
  await page.click('.chat-head .pt-new'); await sleep(200);
  await page.evaluate(() => { const b = document.querySelector('.keep'); if (b) b.click(); }); await sleep(200);
  await drop(DOC, [{ concepts: [{ id: 'vat', title: 'НДС на услуги', type: 'rule', type_label: 'правило', definition: 'Ставка 20 % на каждую Оплата поставщику.' },
                                { id: 'pay', title: 'Оплата поставщику', type: 'process', definition: 'Перевод денег.' }] },
                   { edges: [{ from: 'pay', to: 'vat', type: 'governed-by', label: 'регулируется', inverse: 'регулирует', why: 'ставка на оплату' }] }]);
  check(await page.$eval('.card-triage .triage-choice[value="content"]', (e) => e.checked).catch(() => false),
    'a document in a data graph is asked about, «Add its content to this graph» chosen');
  await G.passTriage(page, 'content'); await sleep(1500);
  check(/подходит НИ К ОДНОМУ/.test((await page.evaluate(() => window.__calls))[0].system), 'with its ontology on this device, the intake may name a missing kind');
  const pile = () => page.$eval('.cards', (e) => e.textContent).catch(() => '');
  check(await page.$('.card-type-draft') !== null && /правило/.test(await pile()) && /Оплата поставщику/.test(await pile()) && !/НДС на услуги<|Ставка 20/.test(await pile()),
    'a type-draft card for «правило»; the fitting node is a card, the waiting one is held back');
  check(/Ждут этого типа: 1/.test(await pile()), 'the draft says how many nodes wait for it');
  await page.click('.card-type-draft .type-draft-accept'); await sleep(600);
  const ologMatch = await page.evaluate((id) => loretileLog(id) || '', oid);
  check(/:node-set "rule" \{:title "правило"\}/.test(ologMatch), 'accepting writes the type into the ONTOLOGY graph');
  check(/Ставка 20/.test(await pile()), 'its copy comes back here and the waiting node is now a card');
  check(/:node-set "vat" \{[^}]*:status :proposed/.test(await log()), 'the node that waited is proposed now (a ghost on the map)');
  const pairCall = (await page.evaluate(() => window.__calls)).find((c) => /НДС на услуги/.test(c.user) && /Оплата поставщику/.test(c.user) && c.user !== (window.__calls[0] || {}).user);
  check(!!pairCall || (await page.evaluate(() => window.__calls.length)) >= 2, 'and the pair search runs over it — its links are asked');
  check(await page.$('.card-relation-draft') !== null && /регулируется/.test(await pile()),
    'a link it needs that the ontology lacks comes as a relation draft');
  await page.evaluate(() => [...document.querySelectorAll('.card:not(.card-relation-draft)')].find((c) => /НДС на услуги/.test(c.textContent)).querySelector('button.primary').click());
  await sleep(500);
  check(((await log()).match(/:node-set "vat" \{[^}]*\}/g) || []).some((x) => /:kind :rule/.test(x) && /:status :accepted/.test(x)), 'and is accepted with the new type');

  // SLICE 4 — a relation the ontology lacks: the link waits, a card adds the relation to the ontology graph
  await page.click('.chat-head .pt-new'); await sleep(200);
  await page.evaluate(() => { const b = document.querySelector('.keep'); if (b) b.click(); }); await sleep(200);
  const DOC2 = path.join(dir, 'налоги.md');
  fs.writeFileSync(DOC2, '# Налоги\n\nГлавный бухгалтер проверяет налог на прибыль.\n');
  await drop(DOC2, [{ concepts: [{ id: 'acc2', title: 'Главный бухгалтер', type: 'role', definition: 'Ведёт учёт.' },
                                 { id: 'tax2', title: 'Налог на прибыль', type: 'rule', definition: 'Его проверяет Главный бухгалтер.' }] },
                    { edges: [{ from: 'acc2', to: 'tax2', type: 'checks', label: 'проверяет', inverse: 'проверяется', why: 'так сказано' }] }]);
  await G.passTriage(page, 'content'); await sleep(1500);
  const sys2 = (await page.evaluate(() => window.__calls)).map((c) => c.system).join('\n');
  check(/НЕТ в списке/.test(sys2), 'the link step may name a relation the ontology lacks');
  check(/ни одна связь из списка эти типы не соединяет/.test(sys2) && !/вероятно (acc2|tax2)/.test(sys2),
    'and the hint for a pair no relation fits names none — it proposed «role requires rule» (real-model run 2026-11-20)');
  check(await page.$('.card-relation-draft') !== null && /проверяет/.test(await pile()), 'a relation-draft card for «проверяет»');
  await page.click('.card-relation-draft .relation-draft-accept'); await sleep(600);
  check(/:edge-set "role" :checks "rule" \{:label "проверяет", :inverse "проверяется"\}/.test(await page.evaluate((id) => loretileLog(id) || '', oid)),
    'accepting writes the relation into the ONTOLOGY graph, between the two types');
  await page.evaluate(() => { const b = document.querySelector('.accept-all-topics'); if (b) b.click(); }); await sleep(500);
  await page.evaluate(() => { [...document.querySelectorAll('.card')].filter((c) => /проверяет/.test(c.textContent) && c.querySelector('button.primary')).forEach((c) => c.querySelector('button.primary').click()); });
  await sleep(500);
  check(/:edge-set "acc2" :checks "tax2" \{[^}]*:status :accepted/.test(await log()), 'the waiting link is accepted once its relation and both nodes exist');

  // «missing type» for a kind the ontology holds as an INTERFACE: it is not renamed (2026-12-26), it says why, the card stays
  await newChat();
  const DOC3 = path.join(dir, 'коды.md');
  fs.writeFileSync(DOC3, '# Коды\n\nАртикул есть у каждого товара.\n');
  await drop(DOC3, [{ concepts: [{ id: 'sku', title: 'Артикул', type: 'Coded', type_label: 'с кодом', definition: 'Есть у каждого товара.' }] }, { edges: [] }]);
  await G.passTriage(page, 'content'); await page.waitForSelector('.card-type-draft', { timeout: 15000 }).catch(() => {});
  await page.evaluate(() => document.querySelector('.card-type-draft .type-draft-accept').click()); await sleep(1200);
  const coded = (await rows()).node('Coded');
  check(coded.title === 'Coded' && coded.kind === ':interface' && await page.$('.card-type-draft') !== null && /«Coded» уже есть в онтологии, но это не тип/.test(await msgs()),
    'a missing type that is an interface of the ontology keeps its title, the card says why it adds nothing: ' + words(coded) + (await msgs()).slice(-160));

  // «СВОЯ МОДЕЛЬ» (the default, as the «new graph» form): a model graph made from
  // the document, this graph bound to it at once; then the same document fills it
  await fresh('Пустой 3');
  await drop(DOC, [DREPLY, { concepts: [{ id: 'buh2', title: 'Бухгалтер', type: 'role', definition: 'Ведёт счета.' }] }]);
  await page.click('.card-triage .triage-go'); await sleep(1500);
  const reg3 = await page.evaluate(() => localStorage.getItem('loretile-graphs'));
  const oid3 = (reg3.match(/:id "([^"]+)", :title "Пустой 3 — онтология"(?:, :server\? true)?, :ontology "ontology"/) || [])[1];
  const gid3 = (reg3.match(/:id "([^"]+)", :title "Пустой 3"/) || [])[1];
  check(!!oid3, 'own model: a model graph «Пустой 3 — онтология» is made from the document');
  check(!!oid3 && new RegExp(':title "Пустой 3"(?:, :server\\? true)?, :ontology "' + oid3 + '"').test(reg3)
        && new RegExp(':graph-set \\{:ontology "' + oid3 + '"\\}').test(await page.evaluate((id) => loretileLog(id) || '', gid3)),
    'and the graph the document was dropped in is bound to it at once, in its log');
  check(/ВИДЫ вещей/.test(((await page.evaluate(() => window.__calls))[0] || {}).system || ''), 'the document is read for kinds of things and how they relate');
  check((await page.$$('.card-type')).length === 3 && await page.$('.card-derive-next .derive-go') === null && /Ещё не разобрано карточек: \d/.test(await page.$eval('.card-derive-next .derive-wait', (e) => e.textContent).catch(() => '')),
    'its types are cards; the fill step says it waits until they are decided, with no button yet');
  check(/заполнить «Пустой 3» из /.test(await page.$eval('.card-derive-next', (e) => e.textContent).catch(() => '')),
    'the next step says so in plain words');
  await page.evaluate(() => { const b = document.querySelector('.accept-all-topics'); if (b) b.click(); }); await sleep(400);
  check(await page.$$eval('.card-relation', (cs) => cs.some((c) => /идёт после/.test(c.textContent) && /задаёт порядок шагов/.test(c.textContent))),
    'the relation the reply names as the order of steps says so on its card');
  await page.evaluate(() => { const b = document.querySelector('.accept-all-links'); if (b) b.click(); }); await sleep(400);
  check(/:edge-set "process" :follows "process" \{[^}]*:ordering\? true/.test(await page.evaluate((id) => loretileLog(id) || '', oid3 || '')),
    'and is written as the model\'s ordering relation');
  await page.evaluate(() => { [...document.querySelectorAll('.relation-accept, .type-accept')].forEach((b) => b.click()); }); await sleep(800);
  check(/:ontology-copy/.test(await page.evaluate((id) => loretileLog(id) || '', gid3)), 'the bound graph follows the model: its copy came with the types');
  check(await page.$('.card-derive-next .derive-wait') === null
    && /Теперь заполнить «Пустой 3» из этого документа/.test(await page.$eval('.card-derive-next .derive-go:not([disabled])', (e) => e.textContent).catch(() => '')), 'decided: the fill step can go');
  await page.click('.card-derive-next .derive-go'); await sleep(1500);
  check(await page.evaluate(() => loretile.store.current.state) === gid3, 'filling goes back to «Пустой 3»');
  check(/Бухгалтер/.test(await pile()) && /роль/.test(await pile()),
    'and the document is read as its content — a node card of the model\'s type');
  await page.evaluate(() => [...document.querySelectorAll('.card')].find((c) => /Бухгалтер/.test(c.textContent) && c.querySelector('button.primary')).querySelector('button.primary').click());
  await sleep(600);
  check(((await log()).match(/:node-set "buh2" \{[^}]*\}/g) || []).some((x) => /:kind :role/.test(x) && /:status :accepted/.test(x)),
    'accepted into the data graph, with the model\'s type');

  // a vocabulary file: «Свою онтологию» reads it as the model directly — no model call, no fill step
  await fresh('Пустой 2');
  await drop(path.join(__dirname, '..', 'kg', 'ontologies', 'business.edn'), [REPLY]);
  check(await page.$eval('.card-triage .triage-choice[value="model"]', (e) => e.checked).catch(() => false), 'an ontology file\'s choice: own model');
  await page.click('.card-triage .triage-go'); await sleep(800);
  const reg2 = await page.evaluate(() => localStorage.getItem('loretile-graphs'));
  const oid2 = (reg2.match(/:id "([^"]+)", :title "Пустой 2 — онтология"/) || [])[1];
  check(!!oid2 && new RegExp(':title "Пустой 2"(?:, :server\\? true)?, :ontology "' + oid2 + '"').test(reg2)
        && /Предложено типов: 7, связей: 15/.test(await msgs()) && (await page.evaluate(() => window.__calls.length)) === 0
        && await page.$('.card-derive-next') === null,
    'the file becomes the model\'s cards without the model, the graph bound to it, no fill step');

  // «Обучение» (the Learning model) reads the document as a course's topics
  await fresh('Пустой 4');
  await drop(DOC, [{ concepts: [{ type: 'Concept', id: 'pay4', title: 'Оплата счетов', definition: 'Бухгалтер платит по счетам.' }] }]);
  await G.passTriage(page, 'learning'); await sleep(1200);
  check(/:title "Пустой 4"[^}]*:ontology "urn:loretile:demo:learning-model"/.test(await page.evaluate(() => localStorage.getItem('loretile-graphs')))
        && /Оплата счетов/.test(await pile()),
    'a course: the graph takes the Learning model, the document becomes topic cards');

  await browser.close();
  await app.stop();
  fs.rmSync(dir, { recursive: true, force: true });
  console.log(failures ? 'VOCAB INTAKE CHECK FAILED' : 'VOCAB INTAKE CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
