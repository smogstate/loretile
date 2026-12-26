// The gap loop on the demo course (wiki/MVP.md): diagnostic → plan of gaps
// only → learn with the two-in-a-row check → final → fail → shorter round 2
// → pass. Answers are chosen by reading the demo log's keys, so the walk is
// deterministic. Usage: node test/learn-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const fs = require('fs');
const { startApp, live, liveEval } = require('./lib/app');
const G = require('./lib/graphs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

// item stem → correct option text / cloze key / exercise solution, from the demo log
const KEY = {};
const unq = (s) => JSON.parse('"' + s + '"');
for (const line of fs.readFileSync(__dirname + '/../test/fixtures/sql.ru.edn', 'utf8').split('\n')) {
  const ex = line.match(/:kind :exercise .*:stem "((?:[^"\\]|\\.)*)" .*:solution "((?:[^"\\]|\\.)*)"/);
  if (ex) { KEY[unq(ex[1])] = { solution: unq(ex[2]) }; continue; }
  const sc = line.match(/:stem "([^"]+)" :options \[((?:"[^"]*" ?)+)\] :key (\d+)/);
  if (sc) { const opts = [...sc[2].matchAll(/"([^"]*)"/g)].map((m) => m[1]); KEY[sc[1]] = opts[+sc[3]]; continue; }
  const cz = line.match(/:text "([^"]+)" :key "([^"]+)"/);
  if (cz) KEY[cz[1]] = cz[2];
}

(async () => {
  const app = await startApp({ shape: 'anthropic', demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({
    executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'],
  });
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  page.on('dialog', (d) => d.accept());
  await page.setViewport({ width: 1280, height: 800 });
  // a canned tutor: records what it was asked, answers in one line
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.__llmCalls = [];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        window.__llmCalls.push(JSON.parse(opts.body));
        const body = JSON.parse(opts.body);
        const sys = body.system || '';
        const text = /НЕВЕРНО/.test(sys)
          ? 'Ваш вариант описывает первичный ключ, а вопрос про ссылку на другую таблицу.'
          : 'Внешний ключ — это ссылка на строку другой таблицы.';
        return Promise.resolve(new Response(JSON.stringify({ content: [{ type: 'text', text }] }), { status: 200 }));
      }
      return orig(url, opts);
    };
  });
  await page.goto(BASE, { waitUntil: 'networkidle0' });
  await page.evaluate(() => {
    localStorage.clear(); { const g = 'urn:loretile:graph:t' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); } localStorage.setItem('loretile-locale', 'ru'); localStorage.setItem('loretile-tour-done','1'); localStorage.setItem('loretile-chat-tour-done','1'); localStorage.setItem('loretile-learn-tour-done','1'); localStorage.setItem('loretile-views-tour-done', '1');
  });
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(300);
  await G.openSql(page, BASE);
  await app.loaded(page); await G.makeCopy(page); await sleep(300);  // a demo opens read-only: this check edits its duplicate (2026-12-09)

  const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => '');
  const stage = () => page.$eval('.learn', (e) => e.dataset.stage).catch(() => '');
  const LIVE = '.qcard:not(.done)';
  const liveCard = () => page.$(LIVE);
  const feedText = () => text('.feed');
  // answer the live card: right, or deliberately wrong
  const answer = async (right) => {
    const stem = await text(LIVE + ' .stem');
    const key = KEY[stem];
    if (await page.$(LIVE + '.exercise')) {
      // an executed answer (test/exercise-check.js covers it in depth): submit and wait for the verdict
      await page.type(LIVE + ' textarea.ex-code', right ? key.solution : 'SELECT 1');
      const before = (await page.$$('.qcard.done')).length;
      await live(page, LIVE + ' .ex-submit');
      for (let i = 0; i < 600 && (await page.$$('.qcard.done')).length === before; i++) await sleep(100);
      await sleep(120);
      return;
    }
    if (await page.$(LIVE + ' .options')) {
      const opts = await page.$$eval(LIVE + ' .opt', (els) => els.map((e) => e.textContent));
      const i = right ? opts.indexOf(key) : opts.findIndex((o) => o !== key);
      await liveEval(page, (i, sel) => document.querySelectorAll(sel + ' .opt')[i].click(), i, LIVE);
    } else {
      await page.type(LIVE + ' input', right ? key : 'нет');
      await live(page, LIVE + ' button.primary');
    }
    await sleep(120);
  };
  const liveTopic = () => text(LIVE + ' .qtopic');
  // learn mode now asks to be checked first: the material and the tutor come
  // before the card that credits mastery
  const readyUp = async () => {
    for (const sel of ['.check-me', '.continue']) {
      const els = await page.$$(sel);
      if (els.length) { await els[els.length - 1].click(); await sleep(250); return true; }
    }
    return false;
  };
  const lastText = (sel) => page.$$eval(sel, (els) => els.length ? els[els.length - 1].textContent : '');
  const lastItems = (sel, inner) => page.$$eval(sel, (els, inner) => els.length ? [...els[els.length - 1].querySelectorAll(inner)].map((e) => e.textContent) : [], inner);
  const clickLive = async (sel) => { const els = await page.$$(sel); await els[els.length - 1].click(); await sleep(300); };

  await page.goto(BASE + '#/course/sql-analyst', { waitUntil: 'networkidle0' });
  await sleep(500);
  check(await page.$('.take-course') !== null, 'course panel offers «take the course»');
  await page.click('.take-course');
  await sleep(400);
  // what the course covers, before it starts (learning review 2026-11-20 D5)
  const starts = await page.$$eval('.start-targets li', (ls) => ls.map((l) => l.textContent));
  check(starts.length === 6 && starts.some((x) => /GROUP BY/.test(x)) && starts.every((x) => /практик|новичок|профи/.test(x)),
    `the start page lists the course's targets with their levels (${starts.length})`);
  await page.click('.learn .start');
  await sleep(300);
  check((await stage()) === 'diagnostic', 'diagnostic starts');
  check(/Ассистент выключен/.test(await text('.learn .locked')), 'composer is locked during the diagnostic');

  // diagnostic: know GROUP BY / HAVING / agg topics, miss the rest
  let n = 0;
  while ((await stage()) === 'diagnostic' && n++ < 20) await answer(/GROUP BY|HAVING|Агрегатные/.test(await liveTopic()));
  check((await stage()) === 'plan', 'plan card follows the diagnostic');
  // HONESTY: the SQL course's closure contains «Таблицы, строки и столбцы»,
  // which carries no question. It must be named as untested, never folded
  // into a claim that the learner demonstrated it.
  const planText = await text('.plan-card');
  check(!/уже показали/.test(planText), 'the plan no longer claims the rest was demonstrated');
  check(/Пропущено, вопросов пока нет/.test(planText) && /Таблицы/.test(planText),
    'and names the topic nobody could test' + (/Пропущено/.test(planText) ? '' : ' — got ' + planText.slice(0, 160)));
  // the finished diagnostic folds into one line (learning review 2026-11-20 D1);
  // its answered cards are still there, greyed, a tap away
  const diagLine = await text('.feed-seg.diagnostic .feed-fold');
  check(/Диагностика · верно \d+ из \d+/.test(diagLine), 'the finished diagnostic folds into one line: ' + diagLine);
  await page.click('.feed-seg.diagnostic .feed-fold'); await sleep(200);
  const doneCards = (await page.$$('.qcard.done')).length;
  check(doneCards >= 8, 'and opens on tap: its answered cards stay in the feed, greyed (' + doneCards + ')');
  // opening it does not throw the page back to the end (every redraw scrolled there)
  const inView = await page.$eval('.feed-seg.diagnostic .feed-fold', (b) => { const r = b.getBoundingClientRect(); return r.bottom > 0 && r.top < window.innerHeight; });
  check(inView, 'and the opened part stays in view — the page does not jump back to the end');
  await page.click('.feed-seg.diagnostic .feed-fold'); await sleep(200);
  const planItems = await page.$$eval('.plan-card ol.plan li', (els) => els.map((e) => e.textContent));
  check(planItems.length > 0 && !planItems.some((p) => /GROUP BY|HAVING|Агрегатные/.test(p)), 'plan holds only the gaps');
  const idx = (re) => planItems.findIndex((p) => re.test(p));
  check(idx(/Таблицы/) === -1 && idx(/SELECT/) < idx(/WHERE/) && idx(/Ключи/) < idx(/JOIN/), 'gaps in prerequisite order (untested topics skipped)');

  await clickLive('.plan-card button.primary');
  check((await stage()) === 'learn' && (await page.$$('.feed-seg.topic')).length === 1, 'learning starts: topic card in the feed');
  check((await page.$$('.topic-card .lo')).length >= 1, 'the topic card shows its learning objects');
  check(await page.$('.check-me') !== null, 'the learner asks to be checked; the question is not forced on them');
  check(await page.$('.learn .composer textarea') !== null, 'the tutor is open on the material');

  // the tutor: grounded in THIS topic, told not to answer the check
  await page.type('.learn .composer textarea', 'что такое внешний ключ?');
  await page.keyboard.press('Enter');
  await sleep(400);
  check(/Внешний ключ — это ссылка/.test(await feedText()), 'tutor answers inline in the feed');
  const call = await page.evaluate(() => window.__llmCalls[0]);
  check(/Ключи и связи таблиц/.test(call.system) && /orders\.customer_id/.test(call.system) && /НИКОГДА не называй ответ/.test(call.system),
    'tutor prompt carries the topic, its objects and the no-answers rule');
  // the tutor is a COURSE tutor: the boundary is stated as data, and the
  // course's own topic titles are what define it
  check(/ГРАНИЦА ТЕМЫ/.test(call.system) && /ОТКЛОНИ/.test(call.system),
    'tutor prompt fences it to the course and orders a refusal outside it');
  check(/GROUP BY|JOIN|HAVING/.test(call.system.split('ГРАНИЦА ТЕМЫ')[1] || ''),
    'the fence names the course topics, so the model is not guessing the edge');

  // INTEGRITY: while the question is live the tutor must be gone
  await readyUp();
  check(await page.$(LIVE) !== null, 'the check card appears on request');
  check(await page.$('.learn .composer textarea') === null, 'the tutor is CLOSED while the question is live');
  check(/выключен/.test(await text('.learn .locked')), 'and says why');

  // a WRONG answer explains itself, unprompted
  await answer(false);
  await sleep(500);
  check(/описывает первичный ключ/.test(await feedText()),
    'a miss is explained by the tutor without being asked');
  const askCall = await page.evaluate(() => window.__llmCalls[window.__llmCalls.length - 1]);
  check(/НЕВЕРНО/.test(askCall.system) && /Верный ответ/.test(JSON.stringify(askCall.messages)),
    'the explanation prompt carries the learner\'s choice and the right answer');
  check(await page.$('.learn .composer textarea') !== null, 'the tutor is open again for follow-ups');
  check(await page.$('.continue') !== null, 'and the next question waits for a tap');
  check(/Неверно/.test(await feedText()), 'wrong answer gets a feedback line in learn mode');
  // a debriefed question never returns (review 2026-10-02 #3). «Ключи» has
  // ONE question and its answer was just shown: the old loop re-asked it and
  // closed the topic on it. Now the topic says so and the loop moves on.
  await readyUp();
  check(!(await page.$(LIVE)) && /не осталось вопросов/.test(await feedText()) && (await page.$$('.feed-seg.topic')).length === 2,
    'a one-question topic whose answer was shown is not re-asked; it stays a gap and the next topic opens');
  // a CORRECT answer keeps the rhythm: never a needless tap. Either the next
  // question is already live, or the topic closed — never a pause card.
  await readyUp(); await answer(true);
  check(await page.$('.continue') === null,
    'a correct answer never stops at a pause card');
  if (!(await page.$(LIVE))) await readyUp();
  if (await page.$(LIVE)) await answer(true);
  check(/закрыта/.test(await feedText()) && (await page.$$('.feed-seg.topic')).length === 3, 'two in a row (two different questions) close the topic, the next topic card appears');
  n = 0;
  // grows with every entry, folded or not: segments, then the live one's entries
  const feedLen = () => page.$$eval('.feed .feed-seg', (els) => els.length * 1000 + (els.length ? els[els.length - 1].children.length : 0));
  while ((await stage()) === 'learn' && n++ < 60) {
    const before = await feedLen();
    if (!(await page.$(LIVE))) { if (!(await readyUp())) break; }
    if (await page.$(LIVE)) await answer(true);
    await sleep(250);  // an explained miss appends asynchronously
    if ((await feedLen()) === before && (await stage()) === 'learn') { console.log('STUCK, feed did not grow'); break; }
  }
  check((await stage()) === 'final-intro', 'after the last gap the final is offered');
  await clickLive('.feed .card button.primary');
  check((await stage()) === 'final' && await page.$('.learn .composer') === null && /Ассистент выключен/.test(await text('.learn .locked')),
    'final: composer gone, lock shown');

  // final round 1: miss exactly two targets → fail (4/6 = 67% < 80%)
  n = 0; let missed = 0;
  while (await liveCard() && n++ < 12) {
    const miss = missed < 2 && /JOIN|WHERE/.test(await liveTopic());
    if (miss) missed++;
    await answer(!miss);
  }
  check((await stage()) === 'result' && /Пока не сдано/.test(await feedText()), 'two misses of six fail an 80% threshold');
  check((await page.$$('.result-card .lo')).length === 2, 'debrief walks through both wrong answers');
  await clickLive('.result-card button.primary');
  const plan2 = await lastItems('.plan-card', 'ol.plan li');
  check((await stage()) === 'plan' && plan2.length === 2, 'round 2 plan holds exactly the two missed topics' + (plan2.length === 2 ? '' : ' — got ' + JSON.stringify(plan2)));
  check(/раунд 2/.test(await text('.learn-head')), 'round counter advanced');
  await clickLive('.plan-card button.primary');
  n = 0;
  while ((await stage()) === 'learn' && n++ < 40) {
    if (!(await page.$(LIVE))) { if (!(await readyUp())) break; }
    if (await page.$(LIVE)) await answer(true);
    await sleep(200);
  }
  await clickLive('.feed .card button.primary');
  n = 0;
  while (await liveCard() && n++ < 12) await answer(true);
  check((await stage()) === 'result' && /^Сдано/.test(await lastText('.result-card h3')), 'round 2 passes');
  check(/Теперь вы умеете: .*GROUP BY/.test(await lastText('.result-card .recap')), 'a pass recaps what the learner can now do');
  check(await page.$('.scratch, .scratch-toggle') === null, 'and the scratchpad is gone once the course is done');
  const log = await page.evaluate(() => localStorage.getItem('loretile-attempts'));
  check((log.match(/:ctx :final/g) || []).length === 12 && /:round 2/.test(log), 'attempt log holds both finals with rounds');

  // the catalog after a pass (learning review 2026-11-20 D4)
  await page.goto(BASE + '#/courses', { waitUntil: 'networkidle0' }); await sleep(400);
  const passedCard = await page.$$eval('.course-card.passed', (cs) => cs.map((c) => c.textContent));
  check(passedCard.some((x) => /Открыть результат/.test(x) && /Пройти заново/.test(x) && !/Продолжить/.test(x)),
    'a passed course opens its result and can be taken again — not «Продолжить»');
  await page.goto(BASE + '#/learn/sql-analyst', { waitUntil: 'networkidle0' }); await sleep(400);

  // sessions: start over shelves this run; the palette lists both; reopening restores the passed feed
  await page.waitForSelector('.learn-head .restart'); await page.click('.learn-head .restart');
  await page.waitForSelector('.restart-confirm', { timeout: 3000 }).catch(() => {});
  // restart asks in place, not with the browser's dialog (learning review 2026-11-20 D7)
  check(/Начать курс заново\?/.test(await text('.restart-confirm')) && (await stage()) === 'result',
    'restart asks in place first; nothing restarts until confirmed');
  await page.waitForSelector('.restart-yes'); await page.click('.restart-yes');
  await sleep(400);
  check((await stage()) === 'diagnostic' && (await page.$$('.qcard')).length === 1, 'start over begins a fresh run');
  await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control');
  await sleep(200);
  // the learner's palette (learning review 2026-11-20 D2): courses and runs, no author commands
  const all = await page.$$eval('.cmd-list li', (els) => els.map((e) => e.textContent));
  check(!all.some((r) => /Новая тема|Новая связь|Новый граф|Новая онтология|Отменить/.test(r)) && all.some((r) => /SQL для аналитиков/.test(r)),
    'inside a course the palette is the learner\'s: courses and runs, no author commands');
  await page.type('.cmd-input', 'SQL');
  await sleep(200);
  const rows = await page.$$eval('.cmd-list li', (els) => els.map((e) => e.textContent));
  check(rows.some((r) => /раунд 2/.test(r) && /сдано/.test(r)) && rows.some((r) => /раунд 1/.test(r) && /сейчас/.test(r)), 'palette lists the passed session and the open one');
  await page.evaluate(() => [...document.querySelectorAll('.cmd-list li')].find((e) => /раунд 2/.test(e.textContent)).click());
  await sleep(400);
  check((await stage()) === 'result' && /^Сдано/.test(await lastText('.result-card h3')), 'reopening a past session restores its feed');

  // an ACED diagnostic (no gaps) must still have a tutor: course-scoped,
  // open at final-intro (the bug: «I still have no ai in learning»)
  await page.click('.learn-head .restart'); await page.waitForSelector('.restart-yes'); await page.click('.restart-yes');
  await sleep(400);
  n = 0;
  while ((await stage()) === 'diagnostic' && n++ < 20) await answer(true);
  check((await stage()) === 'final-intro', 'clean diagnostic skips straight to the final offer');
  check(await page.$('.learn .composer textarea') !== null, 'tutor composer is OPEN at the final offer');
  await page.type('.learn .composer textarea', 'зачем нужен HAVING?');
  await page.keyboard.press('Enter');
  await sleep(400);
  const callN = await page.evaluate(() => window.__llmCalls.length);
  const courseCall = await page.evaluate(() => window.__llmCalls[window.__llmCalls.length - 1]);
  check(callN >= 2 && /репетитор курса/.test(courseCall.system) && /SQL для аналитиков/.test(courseCall.system)
    && /НИКОГДА не называй ответ/.test(courseCall.system), 'course-scoped tutor prompt with the no-answers rule');
  await clickLive('.feed .card button.primary');
  n = 0;
  while (await liveCard() && n++ < 12) await answer(true);
  check((await stage()) === 'result' && await page.$('.learn .composer textarea') !== null,
    'tutor stays open on the result screen');

  // progress survives a reload: the same parts of the run come back (folded)
  const segsBefore = await page.$$eval('.feed-seg', (els) => els.map((e) => e.className + '|' + (e.querySelector('.feed-fold')?.textContent || '')));
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(500);
  const segsAfter = await page.$$eval('.feed-seg', (els) => els.map((e) => e.className + '|' + (e.querySelector('.feed-fold')?.textContent || '')));
  check((await stage()) === 'result' && segsBefore.length >= 2 && JSON.stringify(segsAfter) === JSON.stringify(segsBefore), 'the run survives a reload' + (JSON.stringify(segsAfter) === JSON.stringify(segsBefore) ? '' : ' — ' + JSON.stringify([segsBefore, segsAfter])));

  // --- HONESTY: a final cannot quietly skip a target it has no question for --
  // Publishing such a course is now blocked at the door, so the case that
  // remains real is a course that arrived some other way: an imported log, or
  // one published before the gate existed. Inject exactly that.
  // the demo opened is this browser's copy of it (the original is read-only)
  const SQL = await page.evaluate(() => cljs.core.deref(loretile.store.current));
  {
    const ev = '{:ev/id "legacy-course" :ev/ns "' + SQL + '" :ev/actor "import" :ev/ts 1 '
      + ':ev/type :change :ops [[:node-set "legacy" {:is :course :title "Ввезённый курс" '
      + ':targets [["tables" :apprentice] ["select" :apprentice]] :locale "ru" :pass-threshold 80}]]}';
    const r = await fetch(BASE + 'api/graph/append', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: '{:graph "' + SQL + '" :after 0 :events [' + ev + ']}' }).then((x) => x.text());
    check(!/:error/.test(r), 'the imported course reaches the server' + (/:error/.test(r) ? ': ' + r.slice(0, 200) : ''));
  }
  await page.goto(BASE + '#/learn/legacy', { waitUntil: 'networkidle0' });
  await page.reload({ waitUntil: 'networkidle0' });
  await sleep(900);
  check(await page.$('.learn .start') !== null, 'an imported course with an unready target still opens');
  await page.click('.learn .start');
  await sleep(600);
  let k = 0;
  while ((await stage()) === 'diagnostic' && k++ < 12) await answer(true);
  if ((await stage()) === 'plan') {
    await clickLive('.plan-card button.primary');
    k = 0;
    while ((await stage()) === 'learn' && k++ < 30) {
      if (!(await page.$(LIVE))) { if (!(await readyUp())) break; }
      if (await page.$(LIVE)) await answer(true);
      await sleep(200);
    }
  }
  if ((await stage()) === 'final-intro') await clickLive('.feed .card button.primary');
  check(/проверить нечем/.test(await feedText()),
    'the final says up front that a target cannot be checked');
  k = 0;
  while (await liveCard() && k++ < 8) await answer(true);
  const verdict = await lastText('.result-card');
  check(/Не проверено целей/.test(verdict) && /Таблицы/.test(verdict),
    'and the verdict carries the caveat, naming the target' + (/Не проверено/.test(verdict) ? '' : ' — got ' + verdict.slice(0, 160)));
  check(/^Пока не сдано/.test(await lastText('.result-card h3')), 'and an unexamined target blocks the pass');

  // --- INFERENCE (wiki/MVP.md «infer only via requires skips»): a right diagnostic
  // answer on a harder topic takes what it requires out of the plan — named apart,
  // never written as an attempt; a wrong answer infers nothing. A fresh learner on
  // a course of HAVING (its closure: GROUP BY ← agg, WHERE ← SELECT, operators),
  // three questions spread over it.
  {
    const ev = '{:ev/id "inf-course" :ev/ns "' + SQL + '" :ev/actor "import" :ev/ts 2 '
      + ':ev/type :change :ops [[:node-set "inf" {:is :course :title "Группировка" '
      + ':targets [["having" :apprentice]] :locale "ru" :pass-threshold 80 :diagnostic-items 3}]]}';
    const r = await fetch(BASE + 'api/graph/append', { method: 'POST', headers: { 'content-type': 'application/edn' },
      body: '{:graph "' + SQL + '" :after 0 :events [' + ev + ']}' }).then((x) => x.text());
    check(!/:error/.test(r), 'a three-question course on HAVING reaches the server' + (/:error/.test(r) ? ': ' + r.slice(0, 200) : ''));
    const fresh = async () => {
      await page.evaluate(() => { localStorage.removeItem('loretile-attempts'); localStorage.removeItem('loretile-learn-sessions'); });
      await page.goto(BASE + '#/learn/inf', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await sleep(900);
      await page.click('.learn .start'); await sleep(500);
    };
    const diagnose = async (right) => {
      const asked = [];
      for (let i = 0; i < 10 && (await stage()) === 'diagnostic'; i++) { const tp = await liveTopic(); asked.push(tp); await answer(right(tp)); }
      return asked;
    };
    await fresh();
    const asked = await diagnose((tp) => /GROUP BY/.test(tp));
    const plan = await page.$$eval('.plan-card ol.plan li', (els) => els.map((e) => e.textContent));
    const inferred = await text('.plan-card .inferred');
    const attempts = await page.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.learn.attempts)));
    check(asked.length === 3 && asked.some((tp) => /GROUP BY/.test(tp)) && (await stage()) === 'plan', 'the diagnostic asks its three, GROUP BY among them: ' + asked.join(' | '));
    // the sample: operators, agg, GROUP BY — the operators answered wrong keep their verdict
    check(!plan.some((x) => /WHERE|SELECT/.test(x)) && plan.some((x) => /HAVING/.test(x)) && plan.some((x) => /Операторы/.test(x)),
      'GROUP BY answered right: WHERE and SELECT it requires are out of the plan; HAVING (not asked) and a topic answered wrong stay: ' + plan.join(' | '));
    check(/Не спрашивали/.test(inferred) && /WHERE/.test(inferred) && /SELECT/.test(inferred) && !/GROUP BY|Операторы/.test(inferred),
      'and named apart as assumed, not checked: ' + inferred);
    check(!/Таблицы/.test(await text('.plan-card .untested')), 'a topic inferred is not also called untested');
    check(/:concept "group-by"/.test(attempts) && !/:concept "where"/.test(attempts) && !/:concept "select"/.test(attempts),
      'inferred is not answered: no attempt is written for them');
    await fresh();
    const asked2 = await diagnose(() => false);
    const plan2 = await page.$$eval('.plan-card ol.plan li', (els) => els.map((e) => e.textContent));
    check(asked2.length === 3 && plan2.some((x) => /WHERE/.test(x)) && plan2.some((x) => /SELECT/.test(x)) && !(await page.$('.plan-card .inferred')),
      'GROUP BY missed: nothing inferred, WHERE and SELECT stay in the plan: ' + plan2.join(' | '));
  }

  // --- A NEWCOMER (the owner 2026-12-09: «endless assessment is torture»): start
  // without the check; or, in it, «I don't know this yet», a way out at any time,
  // and after three misses in a row ONE offer to start from the beginning.
  {
    const freshOn = async (course) => {
      await page.evaluate(() => { localStorage.removeItem('loretile-attempts'); localStorage.removeItem('loretile-learn-sessions'); });
      await page.goto(BASE + '#/learn/' + course, { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await sleep(900);
    };
    const attemptsLog = () => page.evaluate(() => cljs.core.pr_str(cljs.core.deref(loretile.learn.attempts)));
    const planList = () => page.$$eval('.plan-card ol.plan li', (els) => els.map((e) => e.textContent));
    await freshOn('sql-analyst');
    const ways = await page.$$eval('.start-choice button', (bs) => bs.map((b) => b.className + '|' + b.textContent));
    check(ways.length === 2 && /start\b/.test(ways[0]) && /Сначала проверить/.test(ways[0]) && /start-new/.test(ways[1]) && /новая — начать с начала/.test(ways[1]),
      'the start page offers two starts: check first, or new to this — from the beginning: ' + ways.join(' / '));
    await page.click('.learn .start-new'); await sleep(500);
    const newPlan = await planList();
    const at = (re) => newPlan.findIndex((p) => re.test(p));
    check((await stage()) === 'plan' && !(await page.$('.qcard')) && !(await page.$('.feed-seg.diagnostic')),
      '«I\'m new»: no diagnostic question, the run opens on its plan');
    check(at(/GROUP BY/) >= 0 && at(/HAVING/) >= 0 && at(/Агрегатные/) >= 0 && at(/Таблицы/) === -1
      && at(/SELECT/) < at(/WHERE/) && at(/Ключи/) < at(/JOIN/) && at(/GROUP BY/) < at(/HAVING/) && newPlan.length >= planItems.length + 3,
      'and the plan lists every topic (untested ones apart), in the course\'s order: ' + newPlan.join(' | '));
    check(/без проверки/.test(await text('.plan-card .no-check')), 'the plan says it started without a check');
    check(!/:ctx :diagnostic/.test(await attemptsLog()), 'and nothing was asked, so nothing is written');

    await freshOn('sql-analyst');
    await page.click('.learn .start'); await sleep(400);
    check((await stage()) === 'diagnostic' && await page.$(LIVE + ' .dont-know') !== null && await page.$(LIVE + ' .stop-check') !== null,
      'the diagnostic card offers «I don\'t know this yet» and «Stop the check»');
    const unknown = [];
    unknown.push(await liveTopic()); await live(page, LIVE + ' .dont-know'); await sleep(200);
    const log1 = await attemptsLog();
    check(/:ctx :diagnostic/.test(log1) && /:correct\? false/.test(log1) && !/:correct\? true/.test(log1) && !/Неверно/.test(await feedText()),
      '«I don\'t know this yet» counts as not known, with no penalty line');
    unknown.push(await liveTopic()); await live(page, LIVE + ' .dont-know'); await sleep(200);
    check(!(await page.$('.offer-new')), 'two misses in a row: no offer yet');
    unknown.push(await liveTopic()); await answer(false); await sleep(200);
    check((await page.$$('.offer-new')).length === 1 && /новая/.test(await text('.offer-new')) && await page.$('.offer-new-yes') !== null && await page.$(LIVE) !== null,
      'three in a row (don\'t know, don\'t know, wrong): the offer to start from the beginning appears, above the next question');
    await page.click('.offer-new-no'); await sleep(300);
    check((await stage()) === 'diagnostic' && await page.$(LIVE) !== null && !(await page.$('.offer-new-yes')), '«no» goes on with the check');
    for (let i = 0; i < 3 && await page.$(LIVE + ' .dont-know'); i++) { unknown.push(await liveTopic()); await live(page, LIVE + ' .dont-know'); await sleep(200); }
    check((await page.$$('.offer-new')).length === 1 && await page.$(LIVE) !== null, 'the offer comes only once: three more misses, no second offer');
    const rightTopic = await liveTopic(); await answer(true); await sleep(200);
    await live(page, LIVE + ' .stop-check'); await sleep(400);
    const stoppedPlan = await planList();
    check((await stage()) === 'plan' && /остановили/.test(await text('.plan-card .check-stopped')),
      '«Stop the check» enters the plan, saying the check was stopped');
    check(!stoppedPlan.includes(rightTopic) && unknown.every((u) => stoppedPlan.includes(u)) && stoppedPlan.length > unknown.length,
      'what was answered counts (the right one out, the unknown ones in), the rest is planned: ' + stoppedPlan.join(' | '));
    check(/Диагностика · верно 1 из 7/.test(await text('.feed-seg.diagnostic .feed-fold')), 'and the folded check says 1 of 7: ' + await text('.feed-seg.diagnostic .feed-fold'));
  }

  // --- on a phone: a tap leaves no answer looking chosen (learning review 2026-11-20 B2:
  // :hover stuck to the first option under the finger after tapping «Начать») ---
  {
    const ctx = await browser.createBrowserContext();
    const ph = await ctx.newPage();
    await ph.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true });
    await ph.goto(BASE, { waitUntil: 'networkidle0' });
    await ph.evaluate(() => { localStorage.clear(); { const g = 'urn:loretile:graph:t' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "Мой граф"}]'); localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g)); } localStorage.setItem('loretile-locale', 'ru'); for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1'); });
    await ph.reload({ waitUntil: 'networkidle0' }); await sleep(1000);
    await G.openSql(ph, BASE); await app.loaded(ph); await sleep(300);
    await ph.goto(BASE + '#/learn/sql-analyst', { waitUntil: 'networkidle0' }); await sleep(600);
    await ph.tap('.learn .start'); await sleep(600);
    // what a finger leaves behind: the pointer resting on the first answer
    const box = await (await ph.$('.qcard:not(.done) .opt')).boundingBox();
    await ph.mouse.move(box.x + box.width / 2, box.y + box.height / 2); await sleep(200);
    const bgs = await ph.$$eval('.qcard:not(.done) .opt', (os) => os.map((o) => getComputedStyle(o).backgroundColor));
    check(bgs.length >= 2 && new Set(bgs).size === 1, `on a phone no option looks chosen before a tap (${[...new Set(bgs)].join(' / ')})`);
    // an answer tapped twice, the second tap on the question that came to its place: one question answered (loretile.final)
    for (const sel of ['.opt', '.dont-know']) {
      const live1 = '.qcard:not(.done) ' + sel, done = () => ph.$$eval('.qcard.done', (cs) => cs.length);
      const spot = () => ph.$eval(live1, (e) => { e.scrollIntoView({ block: 'center', behavior: 'instant' }); const r = e.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; });
      await sleep(1000); const was = await done(), p = await spot(), t = Date.now();
      await ph.touchscreen.tap(...p);
      await ph.waitForFunction((n) => document.querySelectorAll('.qcard.done').length > n && document.querySelector('.qcard:not(.done)'), { polling: 10, timeout: 5000 }, was);
      const q = await spot(); await sleep(Math.max(0, 250 - (Date.now() - t))); await ph.touchscreen.tap(...q);
      const ms = Date.now() - t; await sleep(800);
      check(await done() === was + 1, `${sel} tapped twice (${ms} ms) answers one question: ${await done() - was}`);
    }
    // the header's progress never pushes the page wider than the phone (D1, 2026-11-21)
    // measured with the LONGEST progress the header shows (the final's), on the course's long title
    const widths = await ph.evaluate(() => {
      const pr = document.querySelector('.learn-head .learn-progress');
      if (pr) pr.textContent = 'итоговая проверка · раунд 12';
      return [document.documentElement.scrollWidth, document.documentElement.clientWidth];
    });
    check(widths[0] <= widths[1], `on a phone the course page is no wider than the screen (${widths.join(' / ')})`);
    // the assistant from the top of the catalog (learning review 2026-11-20 D3)
    await ph.goto(BASE + '#/courses', { waitUntil: 'networkidle0' }); await sleep(400);
    const askBox = await (await ph.$('.ask-guide'))?.boundingBox();
    check(!!askBox && askBox.y < 200, 'on a phone «Спросить ассистента» is at the top of the catalog');
    const guideTop = () => ph.evaluate(() => document.querySelector('.guide').getBoundingClientRect().top);
    const before = await guideTop();
    if (askBox) { await ph.tap('.ask-guide'); await sleep(500); }
    const after = await guideTop();
    const vh = await ph.evaluate(() => window.innerHeight);
    check(before > vh && after >= -1 && after < vh, `and it brings the assistant into view (top ${Math.round(before)} → ${Math.round(after)} of ${vh})`);
    await ctx.close();
  }
  await browser.close();
  await app.stop();
  console.log(failures ? 'LEARN CHECK FAILED' : 'LEARN CHECK OK');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('CHECK CRASHED', e); process.exit(1); });
