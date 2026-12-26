// An answer with an interface (A2UI v1.0 — loretile.a2ui): the model, FAKED in
// the page, answers a question with `ui` — a Card with a List of NodeChips, a
// TextField, a Text bound to the same value, a Button and a ViewButton. The
// chat renders it in the answer (light and dark, 1280 and 390 px); typing in
// the field changes the bound Text; a NodeChip opens its node; the Button sends
// the A2UI action back (the model reads it, the typed value in its context)
// and the model's updateDataModel changes the same surface; the ViewButton
// builds a view on the map that is never saved; an unsupported `ui` (Image)
// leaves the text and a muted note; the conversation reopened from the shelf
// shows its surface again.
// Usage: node test/a2ui-check.js [shots-dir] (it starts the server: test/lib/app.js)
const fs = require('fs');
const path = require('path');
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const { fakeModel } = require('./lib/fake-model');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.argv[2] || null;
if (SHOTS) fs.mkdirSync(SHOTS, { recursive: true });

const ONT = 'urn:test:a2ui:services', DATA = 'urn:test:a2ui:fleet';

const c = (id, component, props) => ({ id, component, ...props });
const SURFACE = [{ version: '1.0', createSurface: {
  surfaceId: 's1', catalogId: 'loretile:assistant/v1',
  components: [
    c('root', 'Card', { child: 'col' }),
    c('col', 'Column', { children: ['head', 'list', 'div', 'name', 'howmany', 'echo', 'greet', 'actions'] }),
    c('head', 'Text', { text: { '@call': 'formatString', args: { value: 'Найдено: ${/count} ${pluralize(value:${/count}, one:\'сервис\', few:\'сервиса\', many:\'сервисов\', other:\'сервиса\')}' } } }),
    c('list', 'List', { children: { path: '/nodes', componentId: 'chip' } }),
    c('chip', 'NodeChip', { node: { '@path': 'id' } }),
    c('div', 'Divider', {}),
    c('name', 'TextField', { label: 'Владелец', value: { '@path': '/form/owner' }, placeholder: 'имя',
      '@checks': [{ condition: { '@call': 'required', args: { value: { '@path': '/form/owner' } } }, message: 'Нужно имя' }] }),
    c('howmany', 'TextField', { label: 'Сколько', variant: 'number', value: { '@path': '/form/n' } }),
    c('echo', 'Text', { text: { '@call': 'formatString', args: { value: 'Владелец: ${/form/owner}' } }, variant: 'caption' }),
    c('greet', 'Text', { text: { '@path': '/greeting' } }),
    c('actions', 'Row', { children: ['send', 'view'] }),
    c('send_label', 'Text', { text: 'Записать' }),
    c('send', 'Button', { child: 'send_label', variant: 'primary',
      '@checks': [{ condition: { '@call': 'required', args: { value: { '@path': '/form/owner' } } } }], action: { event: { name: 'set_owner', context: { owner: { '@path': '/form/owner' }, nodes: ['a', 'b'] } } } }),
    c('view', 'ViewButton', { label: 'Показать на карте', recipe: [{ step: 'show', ids: ['a', 'b'] }] }),
  ],
  dataModel: { count: 2, nodes: [{ id: 'a' }, { id: 'b' }], form: { owner: '' }, greeting: '' },
} }];

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service' }], edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] })).stored, 'an ontology: Service');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [{ id: 'a', type: 'Service', title: 'Альфа' }, { id: 'b', type: 'Service', title: 'Бета' }, { id: 'c', type: 'Service', title: 'Гамма' }],
    edges: [{ from: 'a', relation: 'calls', to: 'b' }, { from: 'b', relation: 'calls', to: 'c' }] })).stored, 'a data graph of three services');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 });
    await page.evaluateOnNewDocument(fakeModel);
    await page.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__calls = []; window.__script = [];
      window.fetch = (url, opts) => {
        if (String(url).endsWith('api/llm')) {
          const body = JSON.parse(opts.body);
          window.__calls.push({ system: window.__llm.system(body), user: window.__llm.flat(body) });
          const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
          return window.__llm.respond(body, reply);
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
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 3, { timeout: 30000 });

    const idle = (n) => page.waitForFunction((n) => window.__calls.length >= n, { timeout: 15000 }, n).catch(() => {});
    const settle = () => page.waitForFunction(() => !document.querySelector('.msg-work'), { timeout: 15000 }).catch(() => {});
    const say = async (text, script) => {
      await page.evaluate((s) => { window.__script = s; window.__calls = []; }, script);
      await page.type('.composer textarea', text);
      await page.click('.composer button.primary'); await idle(script.length); await settle(); await sleep(400);
      return page.evaluate(() => window.__calls);
    };
    const shot = async (name) => { if (SHOTS) await page.screenshot({ path: path.join(SHOTS, name + '.png') }); };

    // (1) a question → an answer with a surface
    let cs = await say('какие сервисы есть?', [{ concepts: [], note: 'Вот сервисы этого графа.', ui: SURFACE }]);
    check(cs.length === 1 && /ИНТЕРФЕЙС В ОТВЕТЕ \(A2UI v1\.0\)/.test(cs[0].system) && /loretile:assistant\/v1/.test(cs[0].system)
      && /"surfaceId":"s1"/.test(cs[0].system) && /NodeChip/.test(cs[0].system) && /ViewButton/.test(cs[0].system) && /Нет Image/.test(cs[0].system),
    'the prompt teaches the answer\'s interface: catalog, a fresh surface id, NodeChip/ViewButton, what is not supported');
    await page.waitForSelector('.msg-llm .a2ui', { timeout: 5000 }).catch(() => {});
    const first = await page.evaluate(() => {
      const m = document.querySelector('.msg-llm .a2ui').closest('.msg');
      return { text: m.firstChild.textContent, chips: [...m.querySelectorAll('.a2ui-node')].map((x) => x.textContent),
        head: m.querySelector('.a2ui-text').textContent, card: !!m.querySelector('.a2ui-card'), input: !!m.querySelector('.a2ui-field input'),
        err: (m.querySelector('.a2ui-error') || {}).textContent, send: !!m.querySelector('button.primary.a2ui-button'), view: !!m.querySelector('.a2ui-view') };
    });
    check(first.text === 'Вот сервисы этого графа.' && first.card && first.input && first.send && first.view,
      'rendered under the answer\'s text: a card, a field, the button, the view button — ' + JSON.stringify(first));
    check(first.chips.length === 2 && /Альфа/.test(first.chips[0]) && /Service/.test(first.chips[0]) && /Бета/.test(first.chips[1]),
      'a List template of NodeChips: each node\'s title and type — ' + JSON.stringify(first.chips));
    check(first.head === 'Найдено: 2 сервиса', 'formatString with pluralize, in the graph\'s locale: ' + first.head);
    check(!first.err && await page.$eval('button.primary.a2ui-button', (b) => b.disabled),
      'a fresh form: no complaint yet under the field, but the button (its own check) is off');
    // typed, then cleared: now the field says what it needs
    await page.type('.a2ui-field input', 'x'); await page.click('.a2ui-field input', { clickCount: 3 }); await page.keyboard.press('Backspace');
    await page.waitForFunction(() => (document.querySelector('.a2ui-error') || {}).textContent === 'Нужно имя', { timeout: 3000 }).catch(() => {});
    check(await page.$eval('.a2ui-error', (e) => e.textContent).catch(() => '') === 'Нужно имя', 'touched and left empty: the field\'s message under it');

    // (2) both themes, 1280 and 390
    const card = () => page.$eval('.a2ui-card', (e) => getComputedStyle(e).backgroundColor);
    await page.$eval('.a2ui', (e) => e.scrollIntoView());
    await shot('a2ui-light-1280');
    const light = await card();
    await page.evaluate(() => { document.documentElement.dataset.theme = 'dark'; });
    await sleep(200);
    await shot('a2ui-dark-1280');
    const dark = await card();
    check(light !== dark && /255, 255, 255/.test(light) && /33, 28, 23/.test(dark), `the card wears the theme's --card (${light} / ${dark})`);
    await page.setViewport({ width: 390, height: 844, deviceScaleFactor: 1 });
    await sleep(500);
    await page.$eval('.a2ui', (e) => e.scrollIntoView());
    await shot('a2ui-dark-390');
    await page.evaluate(() => { document.documentElement.dataset.theme = 'light'; });
    await sleep(200);
    await shot('a2ui-light-390');
    const fits = await page.evaluate(() => { const a = document.querySelector('.a2ui'); const r = a.getBoundingClientRect();
      return { right: r.right, w: window.innerWidth, over: a.scrollWidth - a.clientWidth, page: document.documentElement.scrollWidth }; });
    check(fits.right <= fits.w && fits.over <= 1 && fits.page <= 390, '390 px: the surface fits, no sideways scroll — ' + JSON.stringify(fits));
    await page.setViewport({ width: 1280, height: 900, deviceScaleFactor: 1 });
    await sleep(500);

    // (3) typing writes the data model here: the bound Text follows
    await page.type('.a2ui-field input', 'Вера');
    await sleep(200);
    const echoed = await page.$$eval('.a2ui-caption', (es) => es.map((e) => e.textContent));
    check(echoed.includes('Владелец: Вера'), 'typing in the TextField changes the Text bound to the same path: ' + JSON.stringify(echoed));
    check(!(await page.$('.a2ui-error')) && !(await page.$eval('button.primary.a2ui-button', (b) => b.disabled)), 'the check passes: the button on');

    // a number half typed is no value: the browser says so at the field, nothing is sent as if it were empty
    await page.evaluate(() => { window.__calls = []; });
    await page.type('.a2ui-field input[type=number]', '5e'); await page.click('button.primary.a2ui-button'); await sleep(500);
    check((await page.evaluate(() => window.__calls.length)) === 0 && await page.evaluate(() => document.activeElement === document.querySelector('.a2ui-field input[type=number]')),
      'a number half typed («5e»): the button sends nothing, the field takes the focus');
    await page.focus('.a2ui-field input[type=number]'); await page.keyboard.press('Backspace'); await sleep(200);

    // (4) the Button: the action goes back to the model, its updateDataModel changes the surface
    await page.evaluate(() => { window.__calls = []; window.__script = [{ concepts: [], note: 'Записала: Вера.',
      ui: [{ version: '1.0', updateDataModel: { surfaceId: 's1', path: '/greeting', value: 'Владелец записан: Вера' } },
        { version: '1.0', updateDataModel: { surfaceId: 's1', path: '/count', value: 5 } }] }]; });
    await page.click('button.primary.a2ui-button'); await idle(1); await settle(); await sleep(400);
    cs = await page.evaluate(() => window.__calls);
    const act = (cs[0] && cs[0].user.match(/^\{"version":"1\.0","action":.*$/m)) || [''];
    let parsed = null; try { parsed = JSON.parse(act[0]); } catch (e) { /* not read */ }
    check(parsed && parsed.action.name === 'set_owner' && parsed.action.surfaceId === 's1' && parsed.action.sourceComponentId === 'send'
      && parsed.action.context.owner === 'Вера' && parsed.action.context.nodes.join() === 'a,b' && /^\d{4}-\d\d-\d\dT/.test(parsed.action.timestamp),
    'the model receives the A2UI action: name, surface, source, timestamp, the typed value in its context — ' + act[0].slice(0, 200));
    check(/нажал кнопку/.test(cs[0].user) && /"greeting"/.test(cs[0].user) && /ИНТЕРФЕЙС В ОТВЕТЕ/.test(cs[0].system),
      'with a Russian line that the user pressed it, the surface as it stands, and the interface taught again');
    const after = await page.evaluate(() => ({ acts: [...document.querySelectorAll('.msg-act')].map((m) => m.textContent),
      surfaces: document.querySelectorAll('.a2ui').length, greet: [...document.querySelectorAll('.a2ui-text')].map((e) => e.textContent),
      last: [...document.querySelectorAll('.msg-llm')].pop().textContent }));
    check(after.acts.join() === '→ Записать', 'a quiet line in the chat: ' + JSON.stringify(after.acts));
    check(after.surfaces === 1 && after.greet.includes('Владелец записан: Вера') && after.greet.includes('Найдено: 5 сервисов') && after.last === 'Записала: Вера.',
      'the follow-up\'s updateDataModel changed the same surface; its answer is text only — ' + JSON.stringify(after));

    // (5) a NodeChip opens its node
    await page.click('.a2ui-node');
    await sleep(800);
    const opened = await page.evaluate(() => ({ hash: location.hash.replace(/^#\/g\/[^/]+/, '#').replace(/^#$/, '#/'), title: (document.querySelector('.panel h2, .panel h1') || {}).textContent }));
    check(opened.hash === '#/c/a' && /Альфа/.test(opened.title || ''), 'a NodeChip opens its node: ' + JSON.stringify(opened));
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.waitForSelector('.a2ui-view', { timeout: 5000 }).catch(() => {});

    // (6) a ViewButton builds a view on the map — a draft, never saved
    await page.click('.a2ui-view');
    await page.waitForFunction(() => { const s = window.loretileScene(); return s && s.ids && s.ids.length === 2; }, { timeout: 15000 }).catch(() => {});
    const s = await page.evaluate(() => window.loretileScene());
    const saved = JSON.parse(await (await app.op('views', { graph: DATA, owner: 'Вера' })).text());
    check(s && s.parts.length === 1 && s.parts[0].step === 'show' && s.ids.sort().join() === 'a,b' && !s.saved && saved.length === 0,
      `the ViewButton builds the view (${s && s.ids}) and saves nothing (${saved.length} saved)`);

    // (7) an unsupported ui: the text stays, a muted note, no crash
    cs = await say('а картинку?', [{ concepts: [], note: 'Текст остаётся.', ui: [{ version: '1.0', createSurface: { surfaceId: 's2', catalogId: 'loretile:assistant/v1',
      components: [{ id: 'root', component: 'Image', url: 'https://example.com/x.png' }] } }] }]);
    check(/"surfaceId":"s2"/.test(cs[0].system), 'the next surface id offered is s2');
    const bad = await page.evaluate(() => { const m = [...document.querySelectorAll('.msg-llm')].pop();
      return { text: m.firstChild.textContent, note: !!m.querySelector('.a2ui-invalid'), surfaces: document.querySelectorAll('.a2ui').length, img: !!document.querySelector('.msgs img') }; });
    check(bad.text === 'Текст остаётся.' && bad.note && bad.surfaces === 1 && !bad.img, 'an Image: the answer\'s text and a muted note, nothing rendered — ' + JSON.stringify(bad));

    // (8) the conversation shelved and reopened: its surface is back, as its answers left it
    await page.click('.pt-new'); await sleep(500);
    check((await page.$$('.a2ui')).length === 0, 'a new conversation: no surfaces');
    await page.type('.composer textarea', '/sessions какие сервисы');
    await page.click('.composer button.primary'); await sleep(800);
    const back = await page.evaluate(() => ({ chips: [...document.querySelectorAll('.a2ui-node')].map((x) => x.textContent),
      greet: [...document.querySelectorAll('.a2ui-text')].map((e) => e.textContent), invalid: document.querySelectorAll('.a2ui-invalid').length }));
    check(back.chips.length === 2 && back.greet.includes('Владелец записан: Вера') && back.invalid === 1,
      'reopened from the shelf: the surface with its update, the invalid one still a note — ' + JSON.stringify(back));
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.goto(app.base + '#/chat', { waitUntil: 'networkidle0' });
    await page.waitForSelector('.a2ui', { timeout: 5000 }).catch(() => {});
    check((await page.$$('.a2ui-node')).length === 2, 'and after a reload');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `A2UI CHECK FAILED (${failures})` : 'A2UI CHECK PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
