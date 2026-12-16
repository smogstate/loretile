// Conversations (2026-12-16): people talk about a node, a link and the graph
// itself, beside the graph (POST /api/graph/conversations), never in its
// events. As a person meets them: the name asked once, inline, before the
// first message; a reply with an «@» mention picked from the people known in
// the graph; Resolve / Reopen; «Discuss this link» on a link chip; the top
// bar's «Conversations about this graph»; the Conversations page (tabs
// Mentioned — the default when one is open there — Mine (started OR only
// replied in), Open, Resolved, All; a search; a card lands on its entity with
// the conversation open, and its «new» dot clears); the drawer's badge; the
// Views drop-down's «Open conversations (N)» and its view; the map's marker;
// the search (the server's index, across graphs, why each card matched) and
// the palette's «Conversations» group, a pick opening one on its entity.
// A colleague, Борис, writes through the API.
// Usage: node test/conversations-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

const ONT = 'urn:test:conv:services', DATA = 'urn:test:conv:fleet';
const T = { a: 'Альфа', b: 'Бета', c: 'Гамма' };
const ME = 'a-test', BORIS = { id: 'a-boris', name: 'Борис' };

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service' }], edges: [{ from: 'Service', relation: 'calls', to: 'Service', label: 'вызывает' }] })).stored,
  'an ontology: Service calls Service');
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: ['a', 'b', 'c'].map((id) => ({ id, type: 'Service', title: T[id] })),
    edges: [{ from: 'a', relation: 'calls', to: 'b' }] })).stored, 'a data graph: Альфа calls Бета, and Гамма');
  const conv = (body) => app.op('conversations', { graph: DATA, ...body }).then((r) => r.json());
  const list = async () => (await conv({ op: 'list' })).conversations;
  // Борис asks about Гамма and mentions the person (who has no name yet)
  const onC = await conv({ op: 'start', target: { kind: 'node', id: 'c' }, text: 'Гамма ещё нужна?', author: BORIS, mentions: [ME] });
  check(onC.status === 'open' && onC.messages[0].name === 'Борис', 'Борис starts a conversation on Гамма, mentioning the person');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    page.on('dialog', (d) => d.accept());
    await page.setViewport({ width: 1280, height: 900 });
    // the model, faked in the page: each call takes the next reply of window.__script (the last stays)
    await page.evaluateOnNewDocument(() => {
      const orig = window.fetch.bind(window);
      window.__calls = []; window.__script = [{ note: '…' }]; window.__delay = 0;
      window.fetch = (url, opts) => {
        if (String(url).endsWith('api/llm')) {
          const body = JSON.parse(opts.body);
          window.__calls.push({ system: body.system, user: body.messages[0].content });
          const reply = window.__script.length > 1 ? window.__script.shift() : window.__script[0];
          const text = typeof reply === 'string' ? reply : JSON.stringify(reply);
          const res = () => new Response(JSON.stringify({ content: [{ type: 'text', text }] }), { status: 200 });
          return window.__delay ? new Promise((ok) => setTimeout(() => ok(res()), window.__delay)) : Promise.resolve(res());
        }
        return orig(url, opts);
      };
    });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o, me) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', `{:id "${me}" :name ""}`);
    }, DATA, ONT, ME);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForFunction(() => document.querySelectorAll('svg.graph .node').length === 3, { timeout: 30000 });
    await sleep(1200);

    const text = (sel) => page.$eval(sel, (e) => e.textContent).catch(() => null);
    const until = (f, ms = 10000, ...args) => page.waitForFunction(f, { timeout: ms }, ...args).then(() => true).catch(() => false);
    const nodeHas = (title, sel) => page.evaluate((t, s) => [...document.querySelectorAll('svg.graph .node')]
      .some((g) => g.textContent.includes(t) && g.querySelector(s)), title, sel);

    // (1) the map's marker: only on a node with an open conversation
    check(await until(() => document.querySelectorAll('svg.graph .node .conv-mark').length === 1, 10000) && await nodeHas('Гамма', '.conv-mark'),
      'the map marks Гамма (an open conversation), nothing else');

    // (2) a conversation on Альфа: the name asked once, inline
    await page.evaluate(() => { location.hash = '#/c/a'; });
    await page.waitForSelector('.gpopup .conv-start-btn', { timeout: 10000 });
    await page.click('.gpopup .conv-start-btn');
    await page.waitForSelector('.gpopup .conv-name-input', { timeout: 5000 });
    check(/Ваше имя — так его увидят коллеги/.test(await text('.gpopup .conv-name') || ''), 'no name yet: asked inline, «Ваше имя — так его увидят коллеги»');
    await page.type('.gpopup .conv-name-input', 'Вера');
    await page.click('.gpopup .conv-name-save');
    await page.waitForSelector('.gpopup .conv-new-form textarea', { timeout: 5000 });
    check(/:name "Вера"/.test(await page.evaluate(() => localStorage.getItem('loretile-author'))), 'the name is Settings\' name now');
    await page.type('.gpopup .conv-new-form textarea', 'Кто владелец Альфы?');
    await page.click('.gpopup .conv-new-form .conv-send');
    check(await until(() => /Кто владелец Альфы/.test((document.querySelector('.gpopup .conv.expanded') || {}).textContent || ''), 10000),
      'started: open as a chat in the popup');
    let onA = (await list()).find((c) => c.target.kind === 'node' && c.target.id === 'a');
    check(onA && onA.messages[0].author === ME && onA.messages[0].name === 'Вера', 'on the server: by the browser\'s author id, named Вера');
    check(!(await page.$('.gpopup .conv.expanded .conv-name')), 'the name is not asked again: the reply box is a composer');

    // (3) a reply with a mention picked from the people known in the graph
    await page.type('.gpopup .conv.expanded textarea', 'Спрошу у @Бор');
    check(await until(() => /@Борис/.test((document.querySelector('.gpopup .conv-mention') || {}).textContent || ''), 5000), '«@Бор» offers @Борис');
    await page.click('.gpopup .conv-mention');
    check(/Спрошу у @Борис $/.test(await page.$eval('.gpopup .conv.expanded textarea', (t) => t.value)), 'picked: «@Борис » in the text');
    await page.click('.gpopup .conv.expanded .conv-send');
    await until(() => document.querySelectorAll('.gpopup .conv.expanded .conv-msg').length === 2, 10000);
    onA = (await list()).find((c) => c.id === onA.id);
    check(onA.messages.length === 2 && JSON.stringify(onA.messages[1].mentions) === JSON.stringify(['a-boris']), 'the reply keeps the mentioned id: ' + JSON.stringify(onA.messages[1]));
    check(/@Борис/.test(await text('.gpopup .conv.expanded .conv-at') || ''), 'shown as «@Борис»');

    // (4) resolve, then reopen
    await page.click('.gpopup .conv.expanded .conv-resolve');
    check(await until(() => document.querySelector('.gpopup details.conv-done .conv.resolved'), 10000), 'resolved: dimmed, folded under «Решённые (1)»');
    check((await list()).find((c) => c.id === onA.id).status === 'resolved', 'resolved on the server');
    await page.$eval('.gpopup details.conv-done', (d) => { d.open = true; });
    await page.$eval('.gpopup details.conv-done .conv-reopen', (b) => b.click());
    check(await until(() => !document.querySelector('.gpopup details.conv-done') && document.querySelector('.gpopup .conv.open'), 10000), 'reopened');
    check((await list()).find((c) => c.id === onA.id).status === 'open', 'open again on the server');

    // (5) «Discuss this link»: the chip's chat icon, the link's panel
    await page.waitForSelector('.gpopup .rel-group-body .chip .chip-talk', { timeout: 5000 });
    await page.click('.gpopup .rel-group-body .chip .chip-talk');
    await page.waitForSelector('.gpopup .edge-props .conv-start-btn', { timeout: 5000 });
    check(/Обсудить эту связь/.test(await text('.gpopup .edge-props .conv-start-btn')), 'a link: «Обсудить эту связь»');
    await page.click('.gpopup .edge-props .conv-start-btn');
    await page.waitForSelector('.gpopup .edge-props .conv-new-form textarea', { timeout: 5000 });
    await page.type('.gpopup .edge-props .conv-new-form textarea', 'Альфа точно вызывает Бету?');
    await page.click('.gpopup .edge-props .conv-new-form .conv-send');
    await until(() => document.querySelector('.gpopup .edge-props .conv'), 10000);
    const onLink = (await list()).find((c) => c.target.kind === 'edge');
    check(onLink && onLink.target.from === 'a' && onLink.target.type === 'calls' && onLink.target.to === 'b', 'on the server: on the link a → calls → b');

    // (6) the graph's own: the top bar's menu
    await page.click('.graph-switch .graph-name');
    await page.waitForSelector('.graph-menu .graph-conversations', { timeout: 5000 });
    await page.click('.graph-menu .graph-conversations');
    await page.waitForSelector('.conv-page .conv-start-btn', { timeout: 10000 });
    check(/Обсуждения графа/.test(await text('.conv-page h2')), 'the top bar: «Обсуждения графа»');
    await page.click('.conv-page .conv-start-btn');
    await page.waitForSelector('.conv-page .conv-new-form textarea', { timeout: 5000 });
    await page.type('.conv-page .conv-new-form textarea', 'Граф описывает весь парк?');
    await page.click('.conv-page .conv-new-form .conv-send');
    await until(() => document.querySelector('.conv-page .conv'), 10000);
    const onGraph = (await list()).find((c) => c.target.kind === 'graph');
    check(onGraph && onGraph.title === 'Парк', 'on the server: on the graph, titled by it');

    // Борис answers on Альфа (news for the person), starts one on Бета the person only
    // replies in (through the API, as the person), and resolves the graph's
    await conv({ op: 'post', id: onA.id, text: 'Владелец — команда платежей', author: BORIS });
    const onB = await conv({ op: 'start', target: { kind: 'node', id: 'b' }, text: 'Бета переезжает?', author: BORIS });
    await conv({ op: 'post', id: onB.id, text: 'Да, в январе', author: { id: ME, name: 'Вера' } });
    await conv({ op: 'resolve', id: onGraph.id, author: BORIS });

    // (7) the drawer's badge, the page
    await page.click('.burger');
    await page.waitForSelector('.nav-conversations', { timeout: 5000 });
    check(await until(() => +((document.querySelector('.nav-conversations .conv-badge') || {}).textContent || 0) >= 2, 10000),
      `the drawer: «Обсуждения» with news (${await text('.nav-conversations')})`);
    await page.click('.nav-conversations');
    await page.waitForSelector('.conv-page .conv-tabs', { timeout: 10000 });
    const cards = () => page.$$eval('.conv-card', (cs) => cs.map((c) => ({ id: c.dataset.id, text: c.textContent, isNew: !!c.querySelector('.conv-new') })));
    check(await until(() => document.querySelector('.conv-tab.mentioned.on'), 10000), 'the first tab: «Упомянули меня» (an open one mentions the person)');
    await until(() => document.querySelectorAll('.conv-card').length > 0, 10000);
    let cs = await cards();
    check(cs.length === 1 && cs[0].id === onC.id && cs[0].isNew && /Гамма/.test(cs[0].text), 'Mentioned: Борис\'s on Гамма, new: ' + JSON.stringify(cs));
    const tab = async (k) => { await page.click(`.conv-tab.${k}`); await sleep(800); return cards(); };
    cs = await tab('mine');
    const ids = (xs) => xs.map((c) => c.id).sort();
    check(JSON.stringify(ids(cs)) === JSON.stringify([onA.id, onB.id, onGraph.id, onLink.id].sort()),
      'Mine: started by the person, and Бета\'s they only replied in — not Гамма\'s');
    check(cs.find((c) => c.id === onA.id).isNew && !cs.find((c) => c.id === onB.id).isNew, 'Альфа\'s is new (Борис answered); Бета\'s last word is theirs');
    check(/Альфа → вызывает → Бета/.test(cs.find((c) => c.id === onLink.id).text), 'a link\'s card says «Альфа → вызывает → Бета»');
    cs = await tab('resolved');
    check(JSON.stringify(ids(cs)) === JSON.stringify([onGraph.id]), 'Resolved: the graph\'s');
    cs = await tab('open');
    check(cs.length === 4 && !cs.some((c) => c.id === onGraph.id), 'Open: the four open ones');
    cs = await tab('all');
    check(cs.length === 5, 'All: five');
    await page.type('.conv-search', 'вызывает');
    await sleep(800);
    cs = await cards();
    check(cs.length === 1 && cs[0].id === onLink.id, 'a search: «вызывает» finds the link\'s');

    // (8) a card lands on its entity, the conversation open; its dot clears
    await page.focus('.conv-search'); await page.$eval('.conv-search', (i) => i.select()); await page.keyboard.press('Backspace');
    await page.click('.conv-tab.mentioned');
    if (!await until((id) => document.querySelector(`.conv-card[data-id="${id}"]`), 5000, onC.id)) console.log('cards now:', JSON.stringify(await cards()), await page.$eval('.conv-search', (i) => i.value));
    await page.click(`.conv-card[data-id="${onC.id}"] .conv-card-open`);
    check(await until((g) => location.hash === '#/g/' + encodeURIComponent(g) + '/c/c', 10000, DATA), 'the card lands on #/g/<urn>/c/c');
    check(await until(() => /Гамма ещё нужна/.test((document.querySelector('.gpopup .conv.expanded') || {}).textContent || ''), 10000),
      'Гамма\'s popup, the conversation open as a chat');
    await sleep(500);
    await page.evaluate(() => { location.hash = '#/conversations'; });
    await until(() => document.querySelectorAll('.conv-card').length > 0, 10000);
    await sleep(800);
    cs = await cards();
    check(cs.length && !cs.find((c) => c.id === onC.id).isNew, 'read: its «new» dot is gone');

    // (9) the Views drop-down: «Открытые обсуждения (N)» and their view
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(800);
    const open = (await conv({ op: 'list', status: 'open' })).counts.open;
    if (!(await page.$('.views-dd[open]'))) await page.click('.views-btn');
    check(await until((n) => (document.querySelector('.view-conversations') || {}).textContent === `Открытые обсуждения (${n})`, 10000, open),
      `the Views drop-down: «${await text('.view-conversations')}» (the server: ${open})`);
    await page.click('.view-conversations');
    check(await until(() => { const s = window.loretileScene(); return s && s.ids && s.ids.length === 3; }, 15000),
      'its view: the nodes open conversations are on (Альфа, Бета, Гамма — a link\'s ends among them)');
    const s = await page.evaluate(() => window.loretileScene());
    check(s.recipe[0].step === 'conversations' && /открытые обсуждения/.test(await text('.vb-words') || ''), `the step: ${JSON.stringify(s.recipe)}, «${await text('.vb-words')}»`);

    // (10) THE ASSISTANT, asked (slice 2): «Спросить ассистента» — it reads the whole conversation and
    // the node it is on, «thinking…» meanwhile, and answers in it as «Ассистент»; it never resolves
    const script = (sc, delay = 0) => page.evaluate((sc, d) => { window.__script = sc; window.__calls = []; window.__delay = d; }, sc, delay);
    const inConv = (id) => `.gpopup .conv.expanded[data-id="${id}"]`;
    const openConv = async (node, id) => {
      await page.evaluate((n) => { location.hash = '#/c/' + n; }, node);
      await page.waitForSelector(`.gpopup .conv[data-id="${id}"]`, { timeout: 10000 });
      if (!(await page.$(inConv(id)))) await page.click(`.gpopup .conv[data-id="${id}"] .conv-head`);
      await page.waitForSelector(inConv(id) + ' .conv-acts', { timeout: 5000 });
    };
    const conversation = async (id) => (await list()).find((c) => c.id === id);
    const poll = async (f, n = 40) => { for (let i = 0; i < n; i++) { const v = await f(); if (v) return v; await sleep(250); } return null; };
    await openConv('a', onA.id);
    await script([{ note: 'Владелец Альфы — команда платежей, так сказал Борис.' }], 1500);
    check(/Спросить ассистента/.test(await text(inConv(onA.id) + ' .conv-ask') || ''), 'an open conversation offers «Спросить ассистента»');
    await page.click(inConv(onA.id) + ' .conv-ask');
    check(await until((sel) => /Ассистент думает/.test((document.querySelector(sel + ' .conv-thinking') || {}).textContent || ''), 3000, inConv(onA.id)),
      'while it works: «Ассистент думает…»');
    check(await until((sel) => [...document.querySelectorAll(sel + ' .conv-msg.ai')].some((m) => /так сказал Борис/.test(m.textContent) && /Ассистент/.test(m.textContent)), 10000, inConv(onA.id)),
      'its answer in the conversation, by «Ассистент»');
    let msgsA = (await conversation(onA.id)).messages;
    check(msgsA[msgsA.length - 1].author === 'assistant' && msgsA[msgsA.length - 1].text === 'Владелец Альфы — команда платежей, так сказал Борис.', 'on the server: a message by the assistant');
    const call = (await page.evaluate(() => window.__calls))[0] || {};
    check(/узел «Альфа» \(a\)/.test(call.system || '') && /Кто владелец Альфы\?/.test(call.user || '') && /Владелец — команда платежей/.test(call.user || '')
          && /вызывает/.test(call.user || ''),
      'it read the whole conversation, and the node with its links');
    check((await conversation(onA.id)).status === 'open', 'it never resolves the conversation');

    // (11) «@ассистент» in a message asks it too — offered first by the «@» list; it proposes fixes
    // as cards under its answer, stored with the message
    await script([{ note: 'Да, связь идёт не туда: это Бета вызывает Альфу.',
                    edges: [{ from: 'b', to: 'a', type: 'calls', why: 'вызывает Бета' }],
                    changes: [{ id: 'a', properties: { owner: 'платежи' }, why: 'владелец назван' }],
                    unlinks: [{ from: 'a', type: 'calls', to: 'b', why: 'вызывает Бета' }] }]);
    await page.type(inConv(onA.id) + ' textarea', 'Связь не в ту сторону? @асс');
    check(await until((sel) => ((document.querySelector(sel + ' .conv-mention')) || {}).textContent === '@ассистент', 5000, inConv(onA.id)), '«@асс» offers @ассистент first');
    await page.click(inConv(onA.id) + ' .conv-mention');
    await page.click(inConv(onA.id) + ' .conv-send');
    check(await until((sel) => document.querySelectorAll(sel + ' .conv-chg').length === 3, 10000, inConv(onA.id)), '«@ассистент» asks it: its answer comes with three change cards');
    msgsA = (await conversation(onA.id)).messages;
    const asked = msgsA[msgsA.length - 2], answer = msgsA[msgsA.length - 1];
    check(/@ассистент/.test(asked.text) && asked.author === ME && !(asked.mentions || []).includes('assistant'), 'the person\'s words keep «@ассистент», no mention stored for it');
    check(answer.author === 'assistant' && (answer.cards || []).map((c) => c.kind).join(',') === 'link,edit,unlink', 'the cards are stored with its message (colleagues see them): ' + JSON.stringify(answer.cards));
    const cardSel = (k) => `${inConv(onA.id)} .conv-chg[data-card="${k}"]`;
    check(/Убрать связь: Альфа —вызывает→ Бета/.test(await text(cardSel('k3')) || '') && /Новая связь: Бета —вызывает→ Альфа/.test(await text(cardSel('k1')) || '')
          && /owner/.test(await text(cardSel('k2')) || ''), 'each card says what it changes');

    // (12) a person accepts: written as them, the guard judging; the conversation notes it;
    // «Решено этим изменением» resolves it with the change's id
    await page.click(cardSel('k3') + ' .conv-chg-accept');
    check(await until((sel) => /Принял\(а\): Вера/.test((document.querySelector(sel) || {}).textContent || ''), 10000, cardSel('k3')), 'accepted: «Принял(а): Вера» on the card');
    await page.click(cardSel('k1') + ' .conv-chg-accept');
    await until((sel) => /Принял\(а\)/.test((document.querySelector(sel) || {}).textContent || ''), 10000, cardSel('k1'));
    const glog = await app.events(DATA);
    check(/:edge-remove "a" :calls "b"/.test(glog) && /:edge-set "b" :calls "a" \{[^}]*:status :accepted/.test(glog), 'the graph changed: a → b gone, b → a in');
    msgsA = (await conversation(onA.id)).messages;
    check(msgsA.some((m) => m.author === ME && m.text === 'Принято: Убрать связь: Альфа —вызывает→ Бета'), 'the conversation notes it, said by the person: «Принято: …»');
    await page.click(cardSel('k2') + ' .conv-chg-discard');
    check(await until((sel) => /Отклонил\(а\): Вера/.test((document.querySelector(sel) || {}).textContent || ''), 10000, cardSel('k2')), 'discarded: «Отклонил(а): Вера», nothing written');
    const k1 = (await conversation(onA.id)).messages.find((m) => m.cards).cards.find((c) => c.id === 'k1');
    check(k1.status === 'accepted' && k1.by === ME && glog.includes(`:ev/id "${k1.change}"`), 'the card keeps the id of the change it wrote: ' + k1.change);
    await page.click(cardSel('k1') + ' .conv-resolve-with');
    const resolved = await poll(async () => { const c = await conversation(onA.id); return c.status === 'resolved' && c; });
    check(resolved && resolved.resolved.change === k1.change, '«Решено этим изменением»: resolved with the change\'s id');

    // (13) over today's budget: the refusal said in the conversation, in plain words — no banner, nothing posted
    await page.evaluate(() => localStorage.setItem('loretile-llm-budget', '10'));
    await openConv('c', onC.id);
    await page.click(inConv(onC.id) + ' .conv-ask');
    check(await until((sel) => /Дневной лимит ассистента исчерпан/.test((document.querySelector(sel + ' .conv-ai-error') || {}).textContent || ''), 10000, inConv(onC.id)),
      'over the budget: «Дневной лимит ассистента исчерпан…» in the conversation');
    check((await conversation(onC.id)).messages.length === 1, 'and nothing posted');
    await page.evaluate(() => localStorage.removeItem('loretile-llm-budget'));

    // (14) «Поделиться с командой»: the assistant chat becomes a conversation on the node in view
    await page.evaluate(() => { location.hash = '#/c/b'; }); await sleep(600);
    await page.evaluate(() => { location.hash = '#/chat'; });
    await page.waitForSelector('.chat .composer textarea', { timeout: 10000 });
    check(!(await page.$('.chat .pt-share')), 'nothing to share before an exchange');
    await script([{ concepts: [], note: 'Бета — платёжный шлюз парка.' }]);
    await page.type('.chat .composer textarea', 'Что такое Бета?');
    await page.click('.chat .composer .chat-sendbtn');
    await page.waitForSelector('.chat .pt-share', { timeout: 15000 });
    check(await page.$eval('.chat .pt-share', (e) => e.title) === 'Поделиться с командой', 'after an exchange: «Поделиться с командой»');
    await page.click('.chat .pt-share');
    check(await until(() => /Обсуждение начато — на «Бета»/.test(document.querySelector('.chat .msgs').textContent), 10000), 'the chat says the conversation started on «Бета»');
    const shared = (await list()).find((c) => c.target.kind === 'node' && c.target.id === 'b' && c.messages[0].text === 'Что такое Бета?');
    check(shared && shared.messages.length === 2 && shared.messages[0].author === ME && shared.messages[1].author === 'assistant'
          && shared.messages[1].text === 'Бета — платёжный шлюз парка.', 'on Бета: the chat\'s turns as its first messages, the person\'s and the assistant\'s: ' + JSON.stringify(shared && shared.messages));

    // (15) SEARCH (the server's index): the page searches every graph, each card says why it
    // matched and quotes the message that did; the palette lists the open graph's under «Обсуждения»
    const onOnt = await app.op('conversations', { graph: ONT, op: 'start', target: { kind: 'node', id: 'Service' },
      text: 'Ретраи платежей описать отдельным типом?', author: BORIS }).then((r) => r.json());
    await conv({ op: 'post', id: onC.id, text: 'Ретраи живут в Гамме, пока её не выключат', author: BORIS });
    await page.evaluate(() => { location.hash = '#/conversations'; });
    await page.waitForSelector('.conv-tab.all', { timeout: 10000 });
    await page.click('.conv-tab.all'); await sleep(600);
    await page.type('.conv-search', 'ретраи');
    check(await until((a, b) => [a, b].every((id) => document.querySelector(`.conv-card[data-id="${id}"] .conv-card-why`)), 10000, onOnt.id, onC.id),
      'a search across graphs: «ретраи» finds the other graph\'s and Гамма\'s');
    cs = await cards();
    const why = (id) => page.$eval(`.conv-card[data-id="${id}"] .conv-card-why`, (e) => e.textContent);
    check(cs.length === 2 && /слова: ретраи/.test(await why(onC.id)) && /Борис: Ретраи живут в Гамме/.test(await why(onC.id)),
      `why it matched, the message quoted: «${await why(onC.id)}»`);
    check(/Сервисы/.test(await text(`.conv-card[data-id="${onOnt.id}"] .conv-card-graph`) || ''), 'the other graph\'s card names its graph');
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(800);
    await page.keyboard.down('Control'); await page.keyboard.press('KeyK'); await page.keyboard.up('Control');
    await page.waitForSelector('.cmd-input', { timeout: 5000 });
    await page.type('.cmd-input', 'ретраи');
    check(await until(() => [...document.querySelectorAll('.cmd-list li')].some((l) => /Обсуждения/.test((l.querySelector('.cmd-group') || {}).textContent || '')
                                                                                && /Гамма/.test(l.textContent)), 10000),
      'the palette: Гамма\'s conversation under «Обсуждения» (the open graph\'s only)');
    check(!(await page.$$eval('.cmd-list li', (ls) => ls.some((l) => /Service/.test(l.textContent)))), 'not the other graph\'s');
    await page.evaluate(() => [...document.querySelectorAll('.cmd-list li')].find((l) => /Обсуждения/.test(l.textContent)).click());
    check(await until((g) => location.hash === '#/g/' + encodeURIComponent(g) + '/c/c', 10000, DATA)
          && await until((id) => /Ретраи живут в Гамме/.test((document.querySelector(`.gpopup .conv.expanded[data-id="${id}"]`) || {}).textContent || ''), 10000, onC.id),
      'a pick lands on Гамма with the conversation open');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASSED');
  process.exit(failures ? 1 : 0);
})();
