// The guide demo (kg/demo/build_courses.py): the server seeds it with the
// other demos and offers it; it holds THREE courses — «Loretile для вашей
// команды» (the team's, four parts — the graph, the ontology, working with it,
// the assistant — what «Справка» opens; not a word of servers, settings,
// tokens or other systems' interfaces in any language), «Запуск и подключение
// Loretile» (for IT, two parts) and «Запросы: как спросить граф»; the team's
// course lists its parts in order;
// the learner feed walks the questions and a topic shows its explanation with
// its screenshot (the image loads, 200, from img/guide/…); the author's popup
// shows the picture too; the guard refuses a picture from anywhere else.
// Usage: node test/demo-guide-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const fs = require('fs');
const { startApp, liveEval } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const GID = 'urn:loretile:demo:guide';
const LOG = fs.readFileSync(__dirname + '/../kg/demo/guide.ru.edn', 'utf8');
// item stem → its right option, read from the log (the builder writes JSON strings)
const KEY = {};
const S = '"(?:[^"\\\\]|\\\\.)*"';
for (const m of LOG.matchAll(new RegExp(`:stem (${S}) :options \\[((?:${S} ?)+)\\] :key (\\d+)`, 'g'))) {
  const opts = [...m[2].matchAll(new RegExp(S, 'g'))].map((x) => JSON.parse(x[0]));
  KEY[JSON.parse(m[1])] = opts[+m[3]];
}
// the team's course's :diagnostic-items, as the builder wrote them
const DIAG = +((LOG.split('\n').find((l) => l.includes('[:node-set "loretile-guide" {')) || '').match(/:diagnostic-items (\d+)/) || [])[1];

(async () => {
  const app = await startApp({ shape: 'anthropic', demos: true });
  const BASE = app.base;
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome',
    headless: 'new', args: ['--no-sandbox', '--disable-gpu'], protocolTimeout: 900000 });
  try {
    // every locale's guide names the example world as its pictures do (kg/demo/shots-data.js seeds
    // it per locale in the platform demo's names): ru «Платёжный сервис», de «Zahlungsdienst»
    for (const [loc, name, graph] of [['ru', 'Платёжный сервис', 'Платформа — продакшен'], ['de', 'Zahlungsdienst', 'Plattform — Produktion']]) {
      const log = fs.readFileSync(`${__dirname}/../kg/demo/guide.${loc}.edn`, 'utf8');
      check(log.includes(name) && log.includes(graph) && !/Payment service|Checkout API|Platform — production/.test(log),
        `the ${loc} guide uses the ${loc} example names (${name}, ${graph}), not the English ones`);
    }
    // three courses; the team's says nothing technical, in any language
    const BIZ = /docker|LORETILE_CONFIG|token|токен|endpoint|\/api\/|MCP|JSON|сервер|server/i;
    for (const loc of ['ru', 'de', 'en']) {
      const log = fs.readFileSync(`${__dirname}/../kg/demo/guide.${loc}.edn`, 'utf8').split('\n');
      const course = (id) => log.find((l) => l.includes(`[:node-set "${id}" {`) && l.includes(':is :course'));
      const team = course('loretile-guide'), ops = course('loretile-ops'), q = course('loretile-queries');
      const targets = (l) => [...(l || '').matchAll(/\["([a-z0-9-]+)" :apprentice\]/g)].map((m) => m[1]);
      const mine = new Set(targets(team));
      const own = (id) => mine.has(id) || [...mine].some((t) => id === `o-lt-${t}` || id === `o-lt-${t}-x` || new RegExp(`^i-lt-${t}-\\d$`).test(id));
      const lines = log.filter((l) => { const m = l.match(/\[:node-set "([^"]+)"/); return m && own(m[1]); });
      const bad = lines.map((l) => (l.match(BIZ) || [])[0]).filter(Boolean);
      check(team && ops && mine.size > 15 && targets(ops).length > 10 && !targets(ops).some((t) => mine.has(t)),
        `${loc}: the team's course (${mine.size} topics) and IT's (${targets(ops).length})`);
      check(q && targets(q).length >= 10 && targets(q).every((t) => t.startsWith('q-')),
        `${loc}: the queries course (${targets(q).length} topics)`);
      check(lines.length > 4 * mine.size && bad.length === 0, `${loc}: the team's course says nothing technical (${lines.length} lines; found: ${[...new Set(bad)].join(', ') || 'none'})`);
      // a demo opens read-only and «Дублировать…» makes one's own graph (2026-12-09): the
      // team's course never says «your copy» opens (novice walk 2026-12-11)
      const STALE = /мо[яюей] копи|сво[яюей] копи|ваш[аейу]* копи|my copy|own copy|your copy|meine Kopie|eigene Kopie|Ihre Kopie/i;
      const stale = lines.map((l) => (l.match(STALE) || [])[0]).filter(Boolean);
      const dup = { ru: '«Сделать свой граф…»', de: '«Eigenen Graphen anlegen…»', en: '“Make my own graph…”' }[loc];   // the banner's button (#12)
      check(stale.length === 0 && log.some((l) => l.includes('[:node-set "o-lt-graph-graphs"') && l.includes(dup)),
        `${loc}: the team's course says an example opens read-only and ${dup} makes your own graph (stale: ${[...new Set(stale)].join(', ') || 'none'})`);
      check(/docker/i.test(log.filter((l) => /\[:node-set "o-lt-use-run-docker"/.test(l)).join('')), `${loc}: Docker is in the IT course`);
    }
    const listed = await (await fetch(BASE + 'api/graphs')).text();
    check(listed.includes(GID), 'the server seeded the guide with the other demos');

    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    const images = [];
    page.on('response', (r) => { if (/\/img\/guide\//.test(r.url())) images.push([r.url(), r.status()]); });
    await page.setViewport({ width: 1280, height: 800 });
    await page.goto(BASE, { waitUntil: 'networkidle0' });
    await page.evaluate(() => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done'].forEach((k) => localStorage.setItem(k, '1'));
    });
    await page.reload({ waitUntil: 'networkidle0' });
    await sleep(500);
    // open it as a picked demo does: in this tab, from the server
    await page.evaluate((gid) => {
      localStorage.setItem('loretile-graphs', `[{:id "${gid}" :title "Loretile" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${gid}"`); sessionStorage.setItem('loretile-graph', `"${gid}"`);
    }, GID);
    await page.reload({ waitUntil: 'networkidle0' });
    await app.loaded(page); await sleep(500);

    // «Справка» opens the team's course, on its start page
    await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control'); await sleep(300);
    await page.type('.cmd-input', 'справ'); await sleep(300);
    await page.keyboard.press('Enter'); await sleep(1500); await app.loaded(page); await sleep(600);
    check(await page.evaluate(() => location.hash) === '#/learn/loretile-guide' && /Loretile для вашей команды/.test(await page.$eval('.learn', (e) => e.textContent).catch(() => '')),
      '«Справка» opens «Loretile для вашей команды»: ' + await page.evaluate(() => location.hash));
    // the IT course: its own two parts
    await page.goto(BASE + '#/course/loretile-ops', { waitUntil: 'networkidle0' }); await sleep(600);
    await page.click('.take-course').catch(() => {}); await sleep(500);
    const opsParts = await page.$$eval('.start-targets .start-part', (els) => els.map((e) => e.textContent));
    check(opsParts.length === 2 && /Запуск/.test(opsParts[0]) && /Подключение/.test(opsParts[1]), 'the IT course lists its two parts: ' + opsParts.join(' | '));

    // the course page: the targets under the four parts, in reading order
    await page.goto(BASE + '#/course/loretile-guide', { waitUntil: 'networkidle0' });
    await sleep(600);
    check(await page.$('.take-course') !== null, 'the course offers «take the course»');
    await page.click('.take-course'); await sleep(500);
    const parts = await page.$$eval('.start-targets .start-part', (els) => els.map((e) => e.textContent));
    check(parts.length === 4 && parts.every((p, i) => p.includes(`Часть ${i + 1}`)) && /Онтология/.test(parts[1]) && /Ассистент/.test(parts[3]),
      'the start page lists the targets under the four parts, in order: ' + parts.join(' | '));
    const lists = await page.$$eval('.start-targets ul', (uls) => uls.map((u) => u.querySelectorAll('li').length));
    check(lists.length === 4 && lists.every((n) => n >= 2), 'each part lists its topics: ' + lists.join(', '));

    // the learner feed: the diagnostic's questions work, all missed → the plan in part order
    await page.click('.learn .start'); await sleep(400);
    const stage = () => page.$eval('.learn', (e) => e.dataset.stage).catch(() => '');
    const LIVE = '.qcard:not(.done)';
    // the course sets :diagnostic-items (min(24, its topics)): the first few
    // answered from here, each checked against the log
        let n = 0, keyed = 0;
    while ((await stage()) === 'diagnostic' && n < 6) {
      n++;
      const stem = await page.$eval(LIVE + ' .stem', (e) => e.textContent).catch(() => '');
      if (KEY[stem]) keyed++;
      const opts = await page.$$eval(LIVE + ' .opt', (els) => els.map((e) => e.textContent));
      const i = opts.findIndex((o) => o !== KEY[stem]);   // miss on purpose: every topic a gap
      await liveEval(page, (i, sel) => document.querySelectorAll(sel + ' .opt')[i].click(), Math.max(0, i), LIVE);
      await sleep(150);
    }
    check(n === 6 && keyed === n, `the diagnostic asks the guide's questions (${keyed} of ${n} found in the log)`);
    // the rest inside the page, each answer timed: the feed grows a card per
    // answer, and an answer once cost ~250 ms more than the one before (a
    // deref in the feed's lazy seq made dev reagent walk every card's kg)
    const times = await page.evaluate(async (sel) => {
      const out = [];
      for (let k = 0; k < 100 && document.querySelector('.learn')?.dataset.stage === 'diagnostic'; k++) {
        const before = document.querySelectorAll('.qcard.done').length;
        while (cljs.core.deref(loretile.final$.resting) !== null || document.querySelector('[aria-disabled="true"]')) await new Promise((r) => setTimeout(r, 10));   // an answer's button takes a press again
        const t0 = performance.now();
        document.querySelector(sel + ' .opt').click();
        while (document.querySelectorAll('.qcard.done').length === before && document.querySelector('.learn')?.dataset.stage === 'diagnostic')
          await new Promise((r) => setTimeout(r, 0));
        await new Promise((r) => requestAnimationFrame(() => setTimeout(r, 0)));
        out.push(Math.round(performance.now() - t0));
      }
      return out;
    }, LIVE);
    check(n + times.length === DIAG && (await stage()) === 'plan',
      `the diagnostic asks the course's :diagnostic-items (${DIAG}), then the plan: ${n + times.length}`);
    const med = (xs) => xs.slice().sort((a, b) => a - b)[xs.length >> 1];
    const head = med(times.slice(0, 3)), tail = med(times.slice(-4, -1));   // the very last answer also builds the plan
    check(tail < 2 * head + 100 && tail < 1500, `an answer costs about the same late in the diagnostic as early (ms: ${times.join(' ')})`);
    // the rest of the learner feed is checked on a small course cut from the
    // guide — two topics of two parts, the later part listed first and against
    // the alphabet: the parts' order must win where requires leaves a choice
    // (learn/learning-order)
    const keep = new Set(['part-work', 'part-team', 'work-views', 'graph-graphs', 'src-readme', 'src-install', 'src-design', 'src-typing', 'src-query']);
    const mini = LOG.split('\n').filter((l) => {
      const m = l.match(/\[:(node-set|edge-set) "([^"]+)"(?: :[a-z-]+ "([^"]+)")?/);
      if (!m) return false;
      const own = (id) => keep.has(id) || /^(o|i)-lt-(work-views|graph-graphs)(-|$)/.test(id);
      return own(m[2]) && (!m[3] || own(m[3]));
    });
    mini.push(`{:ev/id "mini-course" :ev/ns "demo" :ev/actor "demo-author" :ev/ts ${Date.now()} :ev/type :change :ops [[:node-set "mini" {:title "Mini" :targets [["work-views" :apprentice] ["graph-graphs" :apprentice]] :locale "ru" :pass-threshold 80 :order :requires :part :part-of :is :course}]]}`);
    const MINI = 'urn:acme:guide:mini';
    await app.seed(MINI, '[' + mini.join('\n') + ']');
    await page.evaluate((gid) => {
      localStorage.setItem('loretile-graphs', `[{:id "${gid}" :title "Mini" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${gid}"`); sessionStorage.setItem('loretile-graph', `"${gid}"`);
      localStorage.removeItem('loretile-learn-sessions');
    }, MINI);
    await page.goto(BASE + '#/course/mini', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' });
    await app.loaded(page); await sleep(800);
    await page.click('.take-course'); await sleep(400);
    await page.click('.learn .start'); await sleep(400);
    for (let k = 0; k < 4 && (await stage()) === 'diagnostic'; k++) {
      const st = await page.$eval(LIVE + ' .stem', (e) => e.textContent).catch(() => '');
      const opts = await page.$$eval(LIVE + ' .opt', (els) => els.map((e) => e.textContent));
      await liveEval(page, (i, sel) => document.querySelectorAll(sel + ' .opt')[i].click(), Math.max(0, opts.findIndex((o) => o !== KEY[st])), LIVE);
      await sleep(250);
    }
    check((await stage()) === 'plan', 'the plan follows the diagnostic');
    const plan = await page.$$eval('.plan-card ol.plan li', (els) => els.map((e) => e.textContent));
    const titleOf = (id) => { const m = LOG.match(new RegExp(`\\[:node-set "${id}" \\{:title (${S})`)); return m && JSON.parse(m[1]); };
    const at = (id) => plan.findIndex((x) => x.includes(titleOf(id)));
    check(at('work-views') === 0 && at('graph-graphs') === 1, 'the plan walks the parts in the order the targets list them: ' + plan.join(' | '));

    // the first topic card: its part, its explanation, its screenshot
    await page.click('.plan-card button.primary'); await sleep(800);
    check(/Часть 3/.test(await page.$eval('.topic-card .topic-part', (e) => e.textContent).catch(() => '')), 'the topic card names its part');
    check((await page.$$('.topic-card .lo')).length >= 1, 'the topic card shows its explanation');
    // the example world in the reader's language: the platform demo's Russian names, never the English ones
    const card = await page.$eval('.topic-card', (e) => e.textContent).catch(() => '');
    check(/«вызывает»/.test(card) && !/Payment service|Checkout API|Edge gateway|Platform — production/.test(card),
      'the topic card quotes the example in Russian names («вызывает», not «calls»)');
    const img = await page.waitForSelector('.topic-card .lo-media img', { timeout: 5000 }).catch(() => null);
    check(img !== null, 'and its screenshot under the text');
    if (img) {
      await page.evaluate((e) => e.scrollIntoView(), img);
      await page.waitForFunction((e) => e.complete, {}, img).catch(() => {});
      const [w, src, alt, lazy] = await page.evaluate((e) => [e.naturalWidth, e.getAttribute('src'), e.alt, e.loading], img);
      check(w > 400 && /^img\/guide\/ru\/[a-z-]+\.webp$/.test(src) && alt.length > 3 && lazy === 'lazy',
        `the image loads, same-origin, lazy, with an alt (${src}, ${w} px)`);
      check(images.some(([u, st]) => u.endsWith(src) && st === 200), 'served 200 from the app');
    }
    // a question in learn mode
    const ask = await page.$('.check-me'); if (ask) { await ask.click(); await sleep(300); }
    const stem = await page.$eval(LIVE + ' .stem', (e) => e.textContent).catch(() => '');
    check(!!KEY[stem], 'a check card asks one of the topic\'s questions');
    if (KEY[stem]) {
      const opts = await page.$$eval(LIVE + ' .opt', (els) => els.map((e) => e.textContent));
      await liveEval(page, (i, sel) => document.querySelectorAll(sel + ' .opt')[i].click(), opts.indexOf(KEY[stem]), LIVE);
      await sleep(400);
      check(/Верно/.test(await page.$eval('.feed', (e) => e.textContent)), 'the right answer is taken as right');
    }

    // the author's popup shows the picture under the object's text
    await page.goto(BASE + '#/c/work-views', { waitUntil: 'networkidle0' }); await sleep(1200);
    check(await page.$('.panel .lo .lo-media img') !== null, 'the author\'s popup shows the object\'s picture');

    // the guide is learned on the ORIGINAL above (attempts stay on the device):
    // the original itself is read-only — a change to it is refused in words
    const ro = await (await app.append(GID, '[{:ev/id "ev-ro" :ev/ns "t" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:node-set "graph-move" {:title "x"}]]}]', 0)).text();
    check(/:demo-read-only/.test(ro) && !/:stored 1/.test(ro), 'the guide original is read-only: a change to it is refused');
    // the guard: a picture from elsewhere, or a way out of demo/, is refused on the server (in a copy of the guide)
    const COPY = 'urn:test:guide-copy';
    check((await app.op('copy', { graph: GID, to: COPY })).ok, 'the guide is copied into a graph of its own');
    for (const ref of ['https://evil.example/x.png', 'demo/../index.html']) {
      const ev = `{:ev/id "ev-media-${ref.length}" :ev/ns "t" :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:node-set "o-evil" {:is :object :concept-id "graph-move" :kind :explanation :level :apprentice :locale "ru" :origin :authored :text "x" :media-ref ${JSON.stringify(ref)}}]]}`;
      const t = await (await app.append(COPY, `[${ev}]`, 0)).text();
      check(/:error :invalid-schema/.test(t) && !/:stored 1/.test(t), `the guard refuses :media-ref ${ref}`);
    }
  } finally {
    await browser.close(); await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASS');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
