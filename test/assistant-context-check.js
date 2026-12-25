// The assistant's conversation context and its compaction (loretile.context,
// chat/history, chat/compact!): a typed turn carries the turns before it as
// real prior messages; past [:llm :compact-at] of [:llm :context-tokens] the
// older turns are summarized IN THE BACKGROUND (the composer stays usable, a
// turn sent meanwhile is kept after the summary), the next turn carries the
// summary and the recent turns, not the old ones; /compact compacts now and
// folds the old summary in; a failed compaction drops the old turns with a
// quiet line, never an error; the context meter shows; the summary names the
// messages it replaced («Summarised N earlier messages · Show them», read-only);
// it all survives a reload; a sitting kept by 0.157.0 shows what it folded too.
// Usage: node test/assistant-context-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:ctx:services', DATA = 'urn:test:ctx:fleet';
const COMPACT = 'Ты сжимаешь разговор';
const long = (tag) => tag + ' ' + 'подробности про сервисы и их вызовы, '.repeat(18);

(async () => {
  // a small budget: 600 tokens, compacted past 70% (≈ 1 260 characters)
  const app = await startApp({ config: ':api {:token "t"}', env: { LLM_CONTEXT_TOKENS: '600' } });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service' }], edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] })).stored,
  'an ontology');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [{ id: 'a', type: 'Service', title: 'Альфа' }, { id: 'b', type: 'Service', title: 'Бета' }] })).stored, 'a data graph');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.evaluateOnNewDocument(fakeModel);
    await page.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__turns = []; window.__compacts = []; window.__n = 0; window.__summary = 'СВОДКА-1';
      window.fetch = (url, opts) => {
        if (String(url).endsWith('api/llm')) {
          const body = JSON.parse(opts.body);
          if (String(window.__llm.system(body)).includes('Ты сжимаешь разговор')) {
            window.__compacts.push(body);
            if (window.__failCompact) return Promise.resolve(new Response('{}', { status: 500 }));
            // slow, so a turn can be sent while it runs
            return new Promise((ok) => setTimeout(ok, 1500)).then(() => window.__llm.respond(body, window.__summary));
          }
          window.__turns.push(body);
          return window.__llm.respond(body, { concepts: [], note: 'Ответ-' + (++window.__n) });
        }
        return orig(url, opts);
      };
    });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
    }, DATA, ONT);
    const open = async () => {
      await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
      await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
      await page.waitForSelector('.composer textarea');
    };
    await open();

    const box = '.composer textarea';
    const turns = () => page.evaluate(() => window.__turns.length);
    const compacts = () => page.evaluate(() => window.__compacts.length);
    const lastTurn = () => page.evaluate(() => JSON.stringify(window.__turns[window.__turns.length - 1].messages));
    const say = async (text, wait = true) => {
      const n = await turns();
      await page.$eval(box, (t, v) => { const set = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set; set.call(t, v); t.dispatchEvent(new Event('input', { bubbles: true })); }, text);
      await page.focus(box);
      await page.keyboard.press('Escape');
      await page.keyboard.press('Enter');
      if (wait) {
        await page.waitForFunction((k) => window.__turns.length > k, { timeout: 10000 }, n);
        await page.waitForFunction(() => !document.querySelector('.msg-work'), { timeout: 10000 }).catch(() => {});
        await sleep(150);
      }
    };
    const command = async (text) => {
      await page.$eval(box, (t, v) => { const set = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set; set.call(t, v); t.dispatchEvent(new Event('input', { bubbles: true })); }, text);
      await page.focus(box); await page.keyboard.press('Escape'); await page.keyboard.press('Enter'); await sleep(200);
    };

    check(!(await page.$('.ctx-meter')), 'no meter before there is a conversation');
    await say('Первый вопрос про Альфу');
    const first = await page.evaluate(() => window.__turns[0].messages.length);
    check(first === 1, 'the first turn carries no history (messages: ' + first + ')');
    await say('А теперь то же для второго');
    const t2 = await page.evaluate(() => window.__turns[1].messages);
    check(t2.length === 3 && t2[1].role === 'assistant' && JSON.stringify(t2[0]).includes('Первый вопрос про Альфу')
      && JSON.stringify(t2[1]).includes('Ответ-1') && JSON.stringify(t2[2]).includes('то же для второго'),
    'the second turn carries the first and its reply as prior turns: ' + JSON.stringify(t2.map((m) => m.role)));
    const meter = await page.$eval('.ctx-meter', (e) => [e.textContent, e.title]).catch(() => null);
    check(meter && /\d+(k)? \/ 600/.test(meter[0]) && /600/.test(meter[1]), 'the meter shows the context against the budget: ' + JSON.stringify(meter));

    // long turns: past the threshold a compaction starts after the reply lands
    await say(long('ДЛИННЫЙ-3'));
    check((await compacts()) === 0, 'below the threshold: no compaction');
    await say(long('ДЛИННЫЙ-4'));
    await page.waitForFunction(() => window.__compacts.length === 1, { timeout: 5000 }).catch(() => {});
    check((await compacts()) === 1, 'past the threshold a compaction request is made');
    const cin = await page.evaluate(() => JSON.stringify(window.__compacts[0].messages));
    check(cin.includes('Первый вопрос про Альфу') && cin.includes('Ответ-1'), 'it is given the older turns');
    // while it runs (1.5 s), the composer stays usable and a turn goes out
    check(!(await page.$eval(box, (t) => t.disabled)), 'the composer stays usable while it compacts');
    await say('Пока сжимается');
    check((await lastTurn()).includes('Первый вопрос про Альфу'), 'a turn sent meanwhile uses the old context');
    await page.waitForSelector('.msg-summary', { timeout: 5000 }).catch(() => {});
    const line = await page.$eval('.msg-summary summary', (e) => e.textContent).catch(() => '');
    check(/сжат/.test(line), 'a quiet line says the earlier conversation was summarized: ' + line);
    await page.click('.msg-summary summary');
    check((await page.$eval('.msg-summary', (e) => e.open && e.textContent)).includes('СВОДКА-1'), 'it opens to show the summary');
    // the compaction names what it replaced: «Summarised N earlier messages · Show them»
    const visible = () => page.$$eval('.msgs > .msg', (ms) => ms.map((m) => m.textContent).join(' | '));
    const replaced = await page.$eval('.ctx-replaced', (e) => e.textContent).catch(() => '');
    const nRep = +((/(\d+)/.exec(replaced) || [])[1] || 0);
    check(/Сжато ранних сообщений: \d+/.test(replaced) && nRep >= 2, 'the summary says how many earlier messages it replaced: ' + replaced);
    check(!(await visible()).includes('Первый вопрос про Альфу'), 'the replaced messages are out of the conversation view');
    await page.click('.ctx-show'); await sleep(250);
    const folded = await page.$eval('.ctx-folded', (e) => e.textContent).catch(() => '');
    check(folded.includes('Первый вопрос про Альфу') && folded.includes('Ответ-1'), '«Show them» reveals the replaced messages: ' + folded.slice(0, 120));
    check(await page.$$eval('.ctx-folded .msg', (ms) => ms.length) === nRep, 'all of them, as many as it says');
    check(await page.$$eval('.ctx-folded button:not(.ctx-show), .ctx-folded input, .ctx-folded textarea', (bs) => bs.length) === 0, 'read-only: nothing in them acts');
    await page.click('.ctx-show'); await sleep(250);
    check(await page.$('.ctx-folded') === null, 'and hides them again');
    // ONE compaction shape (H2 C1 + C2): the summary's :fold-id, :replaced = the ids of the messages :folded-by it, the context measured
    const shape = await page.evaluate(() => {
      const ms = cljs.core.clj__GT_js(cljs.core.deref(loretile.chat.msgs));
      const s = ms.find((m) => m.who === 'summary');
      return { s, by: ms.filter((m) => s && m['folded-by'] === s['fold-id']).map((m) => m['msg-id']) };
    });
    const sm = shape.s || {};
    check(/^f-\d+$/.test(sm['fold-id'] || '') && Array.isArray(sm.replaced) && sm.replaced.length === nRep
      && JSON.stringify(sm.replaced) === JSON.stringify(shape.by) && sm.before > sm.after && sm.after > 0,
    'one compaction shape: :fold-id, :replaced the ids of the messages :folded-by it, :before > :after: '
      + JSON.stringify({ id: sm['fold-id'], replaced: sm.replaced, by: shape.by, before: sm.before, after: sm.after }));
    check(!(await page.$$eval('.msg.msg-sys', (ms) => ms.map((m) => m.textContent).join(' '))).match(/Ошибка/), 'no error bubble');

    await say('Следующий после сводки');
    let body = await lastTurn();
    check(body.includes('СВОДКА-1') && !body.includes('Первый вопрос про Альфу') && body.includes('Пока сжимается') && body.includes('ДЛИННЫЙ-4'),
      'the next turn carries the summary and the recent turns (and the one sent meanwhile), not the old ones');

    // a reload keeps it
    await sleep(1000);
    await open();
    check(!!(await page.$('.ctx-meter')) && !!(await page.$('.msg-summary')), 'after a reload: the meter and the summary line');
    await page.click('.ctx-show').catch(() => {}); await sleep(250);
    check(((await page.$eval('.ctx-folded', (e) => e.textContent).catch(() => '')) || '').includes('Первый вопрос про Альфу'), 'after a reload the replaced messages are still there to show (kept with the sitting)');
    await say('После перезагрузки');
    body = await lastTurn();
    check(body.includes('СВОДКА-1') && body.includes('Следующий после сводки') && !body.includes('Первый вопрос про Альфу'), 'the context survives a reload');

    // /compact: now, folding the old summary in
    // this time a STRUCTURED fold (handles/fold-of): shown under its headings, its JSON read by the next turn
    await page.evaluate(() => { window.__summary = JSON.stringify({ gist: 'СВОДКА-2', facts: ['ФАКТ-1'], decisions: ['РЕШЕНИЕ-1'], open: [], handles: [] }); });
    // an automatic one may still run (the meter's «…»): /compact comes after it
    await page.waitForFunction(() => !/…/.test(document.querySelector('.ctx-meter').textContent), { timeout: 5000 });
    const before = await compacts();
    await command('/compact');
    await page.waitForFunction((k) => window.__compacts.length > k, { timeout: 5000 }, before).catch(() => {});
    check((await compacts()) === before + 1, '/compact makes a compaction request');
    const c2 = await page.evaluate(() => JSON.stringify(window.__compacts[window.__compacts.length - 1].messages));
    check(c2.includes('СВОДКА-1') && c2.includes('ПРЕЖНЕЕ КРАТКОЕ СОДЕРЖАНИЕ'), 'a re-compaction folds the old summary in');
    await page.waitForFunction(() => !/…/.test(document.querySelector('.ctx-meter').textContent), { timeout: 5000 });
    await say('После второй сводки');
    body = await lastTurn();
    check(body.includes('СВОДКА-2') && !body.includes('СВОДКА-1'), 'the next turn carries the new summary only');
    check(body.includes('РЕШЕНИЕ-1') && body.includes('decisions'), 'the next turn reads the structured fold: its gist and its JSON');
    const fv = await page.$$eval('.msgs > .msg-summary', (ms) => { const m = ms[ms.length - 1]; return m ? [!!m.querySelector('.fold-gist'), m.textContent] : [false, '']; });
    check(fv[0] && fv[1].includes('РЕШЕНИЕ-1'), 'the structured fold shown under its headings: ' + fv[1].slice(0, 120));
    const s2 = await page.evaluate(() => {
      const ms = cljs.core.clj__GT_js(cljs.core.deref(loretile.chat.msgs));
      const ss = ms.filter((m) => m.who === 'summary');
      const last = ss[ss.length - 1];
      return { fold: !!last.fold, n: last.replaced.length, older: ss.length > 1 && last.replaced.includes(ss[0]['msg-id']) };
    });
    check(s2.fold && s2.n > 0 && s2.older, 'the structured one in the same shape, the older summary among what it replaced: ' + JSON.stringify(s2));

    // a failed compaction: the oldest turns dropped, a quiet line, no error
    await say('Ещё один ход');
    await page.evaluate(() => { window.__failCompact = true; });
    await page.waitForFunction(() => !/…/.test(document.querySelector('.ctx-meter').textContent), { timeout: 5000 });
    const sysBefore = await page.$$eval('.msg.msg-sys', (ms) => ms.length);
    await command('/compact');
    await page.waitForFunction(() => { const ms = document.querySelectorAll('.msg-summary'); return /больше не передаётся/.test(ms[ms.length - 1].textContent); }, { timeout: 5000 }).catch(() => {});
    const lines = await page.$$eval('.msg-summary', (ms) => ms.map((m) => m.textContent));
    check(/больше не передаётся/.test(lines[lines.length - 1]), 'a failed compaction says the earlier turns are no longer sent: ' + JSON.stringify(lines));
    check((await page.$$eval('.msg.msg-sys', (ms) => ms.length)) === sysBefore, 'and shows no error bubble');
    await say('После сбоя');
    body = await lastTurn();
    check(body.includes('СВОДКА-2') && body.includes('После сбоя'), 'the previous summary is still carried');

    // a sitting kept by 0.157.0: its summaries name no messages (:replaced), its compacted messages no summary (:folded-by)
    await page.evaluate(() => localStorage.setItem('loretile-sessions', `{:archived [] :current {:at "2026-12-20T10:00:00.000Z" :msgs [
      {:who :user :text "СТАРЫЙ-вопрос-1" :compacted true} {:who :llm :text "СТАРЫЙ-ответ-1" :compacted true}
      {:who :summary :text "СТАРАЯ-СВОДКА-1" :compacted true}
      {:who :user :text "СТАРЫЙ-вопрос-2" :compacted true} {:who :llm :text "СТАРЫЙ-ответ-2" :compacted true}
      {:who :summary :text "СТАРАЯ-СВОДКА-2"} {:who :user :text "ЖИВОЙ-вопрос"} {:who :llm :text "ЖИВОЙ-ответ"}]}}`));
    await open();
    const seen = await visible();
    check(seen.includes('ЖИВОЙ-вопрос') && !seen.includes('СТАРЫЙ-вопрос-2'), 'a 0.157.0 sitting: its live messages shown, the compacted ones folded');
    const old = await page.$eval('.ctx-replaced', (e) => e.textContent).catch(() => '');
    check(/Сжато ранних сообщений: 3/.test(old), '… and its summary says how many it replaced: ' + old);
    await page.click('.ctx-show').catch(() => {}); await sleep(250);
    const olds = await page.$eval('.ctx-folded', (e) => e.textContent).catch(() => '');
    check(olds.includes('СТАРЫЙ-вопрос-2') && olds.includes('СТАРЫЙ-ответ-2') && !olds.includes('СТАРЫЙ-вопрос-1'), '«Show them» brings them back: ' + olds.slice(0, 160));
    await page.click('.ctx-folded .ctx-show').catch(() => {}); await sleep(250);
    const older = await page.$eval('.ctx-folded .ctx-folded', (e) => e.textContent).catch(() => '');
    check(older.includes('СТАРЫЙ-вопрос-1') && older.includes('СТАРЫЙ-ответ-1'), '… and the older summary among them its own: ' + older.slice(0, 160));
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? 'ASSISTANT CONTEXT CHECK FAILED' : 'ASSISTANT CONTEXT CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
