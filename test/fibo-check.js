// «Start from FIBO (finance)» (issue #17): the opt-in pack «FIBO: credit risk»
// (kg/demo/build_pack_fibo.py, [:app :packs ["fibo-credit"]]). Without it
// nothing offers FIBO — the «new graph» form and the interview read as
// before. With it: the form's «Your own ontology» and «Ontology only» offer
// «Start from FIBO (finance)» beside «Start empty» with the licence notice,
// and starting from it gives an ontology that INCLUDES the pack at its
// version (read-only FIBO types); the interview («Build the graph by talking»)
// offers the same, its prompt lists FIBO's declarations, and its cards say
// where each type and relation comes from — «from FIBO», «adapted from FIBO»
// (an own type implementing a FIBO interface), «added» — the composed
// ontology including FIBO and holding only its own additions. The model is
// a scripted mock.
// Usage: node test/fibo-check.js (it starts the servers: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp, live } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const FIBO = 'urn:loretile:pack:fibo-credit:1.0.0';

async function session(browser, base, emptyGraph) {
  const page = await browser.newPage();
  page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.evaluateOnNewDocument(() => {
    const orig = window.fetch.bind(window);
    window.__calls = []; window.__script = [];
    window.fetch = (url, opts) => {
      if (String(url).endsWith('api/llm')) {
        const body = JSON.parse(opts.body);
        window.__calls.push({ system: body.system });
        const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
        const text = typeof reply === 'string' ? reply : JSON.stringify(reply);
        return Promise.resolve(new Response(JSON.stringify({ content: [{ type: 'text', text }] }), { status: 200 }));
      }
      return orig(url, opts);
    };
  });
  await page.goto(base, { waitUntil: 'networkidle0' });
  await page.evaluate((empty) => {
    localStorage.clear(); localStorage.setItem('loretile-locale', 'en');
    for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
    if (empty) {
      const g = 'urn:loretile:graph:t' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
      localStorage.setItem('loretile-graphs', '[{:id "' + g + '" :title "EWS"}]');
      localStorage.setItem('loretile-graph', JSON.stringify(g)); sessionStorage.setItem('loretile-graph', JSON.stringify(g));
    }
  }, emptyGraph);
  await page.reload({ waitUntil: 'networkidle0' }); await sleep(800);
  return page;
}

const pickKind = async (page, v) => { await page.click(`input.new-graph-kind[value="${v}"]`); await sleep(200); };

(async () => {
  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    // 1. NOT INSTALLED: nothing offers FIBO
    {
      const app = await startApp({ shape: 'anthropic' });
      try {
        const page = await session(browser, app.base, false);
        await page.waitForSelector('.first-visit .new-graph-form');
        for (const v of ['model', 'model-only']) {
          await pickKind(page, v);
          check(await page.$('.new-graph-start') === null && !/FIBO/.test(await page.$eval('.new-graph-form', (f) => f.textContent)),
            `no pack: «${v}» offers no FIBO start`);
        }
        const p2 = await session(browser, app.base, true);
        await p2.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(500);
        await p2.click('.chat-lead .interview-door'); await sleep(600);
        check(await p2.$('.start-fibo') === null, 'no pack: the interview offers no FIBO start');
        await page.close(); await p2.close();
      } finally { await app.stop(); }
    }

    // 2. INSTALLED
    const app = await startApp({ shape: 'anthropic', env: { APP_PACKS: 'fibo-credit' } });
    try {
      const listed = await fetch(app.base + 'api/graphs').then((r) => r.text());
      const at = listed.indexOf('urn:loretile:pack:fibo-credit');
      const row = at < 0 ? '' : listed.slice(at, at + 600).split(/urn:loretile:(?!pack:fibo-credit)/)[0];
      check(at >= 0 && /1\.0\.0/.test(row), `the pack is seeded and its version published (${row.slice(0, 160)})`);

      // the «new graph» form
      const page = await session(browser, app.base, false);
      await page.waitForSelector('.first-visit .new-graph-form');
      for (let i = 0; i < 40 && !(await page.$('.new-graph-start')); i++) await sleep(150);
      check((await page.$$('input.new-graph-start')).length === 2, '«Your own ontology» offers two starts');
      const txt = await page.$eval('.new-graph-form', (f) => f.textContent);
      check(/Start empty/.test(txt) && /Start from FIBO \(finance\)/.test(txt), 'Start empty / Start from FIBO (finance)');
      check(/Based on FIBO © Enterprise Data Management Council, MIT License/.test(txt), 'with the licence notice');
      check(await page.$eval('input.new-graph-start[value="empty"]', (i) => i.checked), 'empty is the default');
      await pickKind(page, 'urn:loretile:demo:learning-model').catch(() => {});
      check(await page.$('.new-graph-start') === null, 'a ready ontology offers no start: absent, never disabled');
      await pickKind(page, 'model-only');
      await page.click('input.new-graph-start[value="fibo"]'); await sleep(150);
      await page.type('.new-graph-title', 'Credit watch');
      await page.click('.new-graph-create'); await sleep(2500);
      const oid = await page.evaluate(() => window.loretile.store.current.state);
      const olog = await page.evaluate((id) => loretileLog(id), oid);
      check(olog.includes(`:urn "${FIBO}"`), `the new ontology includes the pack at its version (${oid})`);
      check(/:included-from \{:graph "urn:loretile:pack:fibo-credit"\}/.test(olog) && olog.includes('"fibo/Loan"'), 'its FIBO types are included declarations');
      await page.close();

      // a graph on the pack itself, from its own ontology page: no choice of the form lists it, yet it is made
      const pk = await session(browser, app.base, true);
      await pk.goto(app.base + '#/g/' + encodeURIComponent('urn:loretile:pack:fibo-credit'), { waitUntil: 'networkidle0' }); await sleep(800);
      await pk.evaluate(() => { location.hash = '#/ontology'; }); await pk.waitForSelector('.new-graph-from-ontology', { timeout: 15000 });
      await pk.click('.new-graph-from-ontology'); await pk.waitForSelector('dialog .new-graph-create', { timeout: 15000 });
      await pk.type('dialog .new-graph-title', 'On FIBO'); await pk.click('dialog .new-graph-create');
      const on = await pk.waitForFunction(() => /:on-fibo$/.test(cljs.core.deref(loretile.store.current)), { timeout: 15000 }).then(() => pk.evaluate(() => loretileLog(cljs.core.deref(loretile.store.current))), () => '');
      check(on.includes(':ontology "urn:loretile:pack:fibo-credit"'), 'a graph on the pack from its ontology page');
      await pk.close();

      // the interview
      const p = await session(browser, app.base, true);
      await p.goto(app.base + '#/chat', { waitUntil: 'networkidle0' }); await sleep(500);
      await p.click('.chat-lead .interview-door'); await sleep(600);
      check(await p.$('.start-fibo') !== null && await p.$('.start-empty') !== null, 'the interview offers Start from FIBO / Start empty');
      await p.click('.start-fibo'); await sleep(1200);
      check(await p.$('.start-fibo') === null, 'picked: the choice is gone');
      const say = async (script, q) => {
        await p.evaluate((s) => { window.__script = s; window.__calls = []; }, script);
        await p.type('.chat .composer textarea', q); await p.keyboard.press('Enter'); await sleep(1500);
      };
      await say([{
        title: 'Credit early warning',
        story: 'Analysts watch borrowers for warning signals.',
        node_types: [{ id: 'SyndicatedLoan', label: 'syndicated loan', implements: 'fibo/CreditAgreement' },
                     { id: 'WarningSignal', label: 'warning signal', description: 'A sign a borrower may not repay.' }],
        cqs: [
          { question: 'Who borrows under loan X?', relation: { id: 'fibo/hasBorrower', label: 'has borrower', from: 'fibo/Loan', to: 'fibo/Borrower' }, asks_from: 'fibo/Loan' },
          { question: 'Which warning signals does loan X show?', relation: { id: 'shows', label: 'shows', inverse: 'is shown by', from: 'SyndicatedLoan', to: 'WarningSignal' }, asks_from: 'SyndicatedLoan' },
        ],
      }], 'A credit early warning system for corporate loans');
      const sys = await p.evaluate(() => (window.__calls[0] || {}).system || '');
      check(/fibo\/Loan/.test(sys) && /fibo\/hasBorrower/.test(sys) && /ТОЛЬКО о том, чего в модуле нет/.test(sys), 'the prompt lists FIBO\'s declarations and asks only about what it lacks');
      const cards = await p.$$eval('.card-cq', (cs) => cs.map((c) => (c.querySelector('.card-origin') || {}).textContent || ''));
      check(cards.length === 2, 'two question cards');
      check(/from FIBO/.test(cards[0]) && !/added/.test(cards[0]), `FIBO's relation and types: «from FIBO» (${cards[0]})`);
      check(/adapted from FIBO/.test(cards[1]) && /added/.test(cards[1]), `an own type implementing a FIBO interface «adapted», a new one «added» (${cards[1]})`);
      for (let i = 0; i < 2; i++) { await live(p, '.card-cq .cq-accept'); await sleep(250); }
      await p.evaluate(() => { window.__script = [{ concepts: [] }]; });
      await live(p, '.compose-profile'); await sleep(3000);
      const reg = await p.evaluate(() => localStorage.getItem('loretile-graphs'));
      const iid = (reg.match(/:id "([^"]+)", :title "[^"]*Credit early warning"/) || [])[1];
      const ilog = iid ? await p.evaluate((id) => loretileLog(id), iid) : '';
      check(ilog.includes(`:urn "${FIBO}"`), 'the composed ontology includes FIBO');
      check(/\[:node-set "SyndicatedLoan"/.test(ilog) && /\[:node-set "WarningSignal"/.test(ilog), 'its own types are written');
      check(/\[:edge-set "SyndicatedLoan" :implements "fibo\/CreditAgreement"/.test(ilog), 'the adapted type implements FIBO\'s interface');
      check(/:is :cq\b/.test(ilog), 'its questions raised');
      await p.close();
    } finally { await app.stop(); }
  } finally { await browser.close(); }
  console.log(failures ? `\n${failures} FAILED` : '\nALL PASSED');
  process.exit(failures ? 1 : 0);
})();
