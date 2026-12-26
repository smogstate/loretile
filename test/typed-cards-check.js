// The assistant's cards of typed nodes and of types (loretile.chat): what is
// ACCEPTED is what the card SHOWS, and a refused card keeps Accept while
// accepting can work.
// (1) A field typed over with a value its type does not allow (a max of 1 000,
// a required field emptied, JSON that does not read): no Accept while it
// stands — the older value under it was stored (2026-12-25) —, back with a
// value that fits, and that one is stored; a tap that does not move the focus
// stores what the screen says too. (2) A type card refused for a value type it
// needs that is wrong (min above max): the value type discarded, the type fits
// and has Accept again. (3) A node card with a PERSONAL field refused for a
// taken code: only the server can judge a raw personal value (it goes to its
// vault), so Accept stays — the code freed, it stores the node.
// Usage: node test/typed-cards-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp, rested } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:cards:model', DATA = 'urn:test:cards:people';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}', env: { VAULT_KEY: Buffer.alloc(32, 7).toString('base64') } });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Люди', ontology: 'ontology' },
    nodes: [{ id: 'Person', title: 'Person', properties: { identity: 'code', fields: { code: { value: 'text', required: true }, limit: { value: 'integer', min: 1, max: 1000 },
      tags: { value: 'list', items: { value: 'text' } }, email: { value: 'text', pattern: '^[^@]+@[^@]+$', personal: true } } } }] })).stored, 'an ontology: Person');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Клиенты', ontology: ONT }, nodes: [{ id: 'bob', type: 'Person', title: 'Bob', properties: { code: 'c-1' } }] })).stored, 'and its data');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Клиенты" :ontology "${o}"} {:id "${o}" :title "Люди" :ontology "ontology"}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
    }, DATA, ONT);
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page); await sleep(300);
    const until = (f, ms = 8000, ...args) => page.waitForFunction(f, { timeout: ms }, ...args).then(() => true).catch(() => false);
    const deck = (edn) => page.evaluate((s) => {
      const put = cljs.core.reset_BANG_;
      put(loretile.chat.graph, cljs.core.deref(loretile.store.current)); put(loretile.chat.cards, cljs.reader.read_string(s));
    }, edn);
    const slot = (title) => `.cards .card-slot[data-t="${title}"]`;
    // the slots marked by their card's title, to be found again as the pile changes
    const mark = () => page.$$eval('.cards .card-slot', (cs) => cs.forEach((c) => { c.dataset.t = (c.querySelector('b') || {}).textContent; }));
    const accept = async (title) => { await mark(); return page.$(slot(title) + ' .row button.primary'); };
    const input = (name) => page.evaluateHandle((n) => { const l = document.querySelector(`.cards .card-fields .field-name[data-field="${n}"]`); return document.getElementById(l.htmlFor); }, name);
    const type = async (name, v) => { const el = await input(name); await el.evaluate((e) => { e.focus(); e.select(); }); await page.keyboard.press('Backspace'); if (v) await page.keyboard.type(v); };
    const tab = async () => { await page.keyboard.press('Tab'); await sleep(250); };
    const stored = async (id) => ((await app.events(DATA)).split(`[:node-set "${id}"`).pop() || '').slice(0, 300);

    // (1) what is accepted is what the card shows
    await deck('[{:card :concept :no-proposal true :data {:id "ann" :type "Person" :title "Ann" :definition "" :properties {"code" "c-2" "limit" 500 "tags" ["a"]}}}]');
    await until(() => document.querySelector('.cards .card-fields'));
    check(await accept('Ann') !== null, 'a card whose fields fit has Accept');
    await type('limit', '5000'); await tab();
    check(await (await input('limit')).evaluate((e) => e.value) === '5000' && await accept('Ann') === null,
      'a value its type does not allow stands in the field: no Accept — 500 under it would have been stored');
    await type('limit', '600'); await tab();
    check(await accept('Ann') !== null, 'a value that fits: Accept is back');
    await type('code', ''); await tab();
    check(await accept('Ann') === null, 'a required field emptied: no Accept — the older code would have been stored');
    await type('code', 'c-2'); await tab();
    // JSON that does not read
    const raw = async (s) => { await page.$eval('.cards .json-raw', (e) => { e.focus(); e.select(); }); await page.keyboard.type(s); await tab(); };
    await page.click('.cards .json-raw-toggle'); await sleep(200);
    await raw('["b",');
    check(await page.$eval('.cards .json-raw', (e) => e.value) === '["b",' && await accept('Ann') === null, 'JSON that does not read: no Accept');
    await raw('["b"]');
    check(await accept('Ann') !== null, 'and back once it reads');
    // a tap that leaves the focus in the field (some phones): what the screen says goes in
    await type('limit', '700');
    await rested(page); await page.$eval(slot('Ann') + ' .row button.primary', (b) => b.click());
    check(await until(() => !document.querySelector('.cards .card-slot')), 'accepted');
    check(/"limit" 700/.test(await stored('ann')) && /"tags" \["b"\]/.test(await stored('ann')) && /"code" "c-2"/.test(await stored('ann')),
      'what the card showed is what is stored: ' + await stored('ann'));

    // (3) a taken code, freed: a card with a personal value keeps Accept — only the server judges one
    await deck('[{:card :concept :no-proposal true :data {:id "eve" :type "Person" :title "Eve" :definition "" :properties {"code" "c-1" "email" "eve@acme.com"}}}]');
    await until(() => document.querySelector('.cards .card-fields'));
    await rested(page); await (await accept('Eve')).click();
    check(await until(() => document.querySelector('.cards .card-refused')), 'a taken code: refused, the card stays and says why');
    check((await patch({ graph: DATA, id: 'd2', nodes: [{ id: 'bob', type: 'Person', properties: { code: 'c-9' } }] })).stored, 'the code is freed elsewhere');
    await page.evaluate(() => loretile.sync.sync_BANG_(cljs.core.deref(loretile.store.current))); await sleep(600);
    const eve = await accept('Eve');
    check(eve !== null, 'accepting can work now: Accept is there');
    await rested(page); if (eve) await eve.click();
    check(await until(() => !document.querySelector('.cards .card-slot')) && /"email" \{"vault"/.test(await stored('eve')), 'and it stores the node, its e-mail in the vault: ' + await stored('eve'));

    // (2) a type card and the pending value type it needs, which is wrong
    await page.evaluate((o) => { loretile.store.switch_graph_BANG_(o); }, ONT);
    await app.loaded(page); await sleep(500);
    await deck(`[{:card :type :data {:id "money" :kind :value-type :title "Деньги" :definition "" :properties {"value" "integer" "min" 10 "max" 1}}}
                 {:card :type :data {:id "Loan" :title "Заём" :definition "" :properties {"fields" {"amount" {"value" "money"} "note" {"value" "text"}}}}}]`);
    await until(() => document.querySelectorAll('.cards .card-slot').length === 2);
    await rested(page); await (await accept('Заём')).click();
    check(await until(() => document.querySelector('.cards .card-refused')), 'the type goes in with the value type it needs — which is wrong: refused');
    check(await accept('Заём') === null, 'nothing changed: accepting would be refused again, no Accept');
    await patch({ graph: ONT, id: 'o2', nodes: [{ id: 'money', type: 'value-type', title: 'Деньги', properties: { base: 'integer', min: 1 } }] });
    await page.evaluate(() => loretile.sync.sync_BANG_(cljs.core.deref(loretile.store.current))); await sleep(600);
    await mark();
    await rested(page); await page.$$eval(slot('Деньги') + ' .row button', (bs) => bs[bs.length - 1].click());
    await until(() => document.querySelectorAll('.cards .card-slot').length === 1);
    const loan = await accept('Заём');
    check(loan !== null, 'the wrong value type discarded, the graph holds a right one: Accept is back');
    await rested(page); if (loan) await loan.click();
    check(await until(() => !document.querySelector('.cards .card-slot')) && /\[:node-set "Loan"/.test(await app.events(ONT)), 'and the type is stored');
  } catch (e) {
    console.log('CHECK CRASHED', e.stack); failures++;
  } finally {
    await browser.close(); await app.stop();
  }
  console.log(failures ? `TYPED CARDS CHECK FAILED: ${failures}` : 'TYPED CARDS CHECK OK');
  process.exit(failures ? 1 : 0);
})();
