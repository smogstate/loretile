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
// A colleague, Борис, writes through the API. TWO PEOPLE (novice walk 2026-12-17): Иван in
// a browser of his own — a stale Accept writes nothing (the server's claim, a 409 in plain
// words), both at once write once; his reply shows in Вера's open conversation by itself (her
// typed text kept) and the burger shows her news; a link's chip lit on load, both its ends
// marked; «+N about the whole graph»; «Share» twice is one conversation, the confirmation
// opens it; Enter sends; the Mentioned card shows the mentioning message; an example's
// read-only original takes a reply (no graph write) and stays off Open / All; signed in, a viewer of a graph replies.
// Usage: node test/conversations-check.js (it starts the server: test/lib/app.js)
const puppeteer = require('puppeteer-core');
const { startApp, pressAt, live } = require('./lib/app');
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
          window.__calls.push({ system: body.system, user: [...body.messages].reverse().find((m) => m.role === 'user' && typeof m.content === 'string').content });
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
    check(s.parts[0].step === 'conversations' && /открытые обсуждения/.test(await text('.vb-words') || ''), `the step: ${JSON.stringify(s.recipe)}, «${await text('.vb-words')}»`);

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
    await live(page, cardSel('k3') + ' .conv-chg-accept');
    check(await until((sel) => /Принял\(а\): Вера/.test((document.querySelector(sel) || {}).textContent || ''), 10000, cardSel('k3')), 'accepted: «Принял(а): Вера» on the card');
    await live(page, cardSel('k1') + ' .conv-chg-accept');
    await until((sel) => /Принял\(а\)/.test((document.querySelector(sel) || {}).textContent || ''), 10000, cardSel('k1'));
    const glog = await app.events(DATA);
    check(/:edge-remove "a" :calls "b"/.test(glog) && /:edge-set "b" :calls "a" \{[^}]*:status :accepted/.test(glog), 'the graph changed: a → b gone, b → a in');
    msgsA = (await conversation(onA.id)).messages;
    check(msgsA.some((m) => m.author === ME && m.text === 'Принято: Убрать связь: Альфа —вызывает→ Бета'), 'the conversation notes it, said by the person: «Принято: …»');
    await live(page, cardSel('k2') + ' .conv-chg-discard');
    check(await until((sel) => /Отклонил\(а\): Вера/.test((document.querySelector(sel) || {}).textContent || ''), 10000, cardSel('k2')), 'discarded: «Отклонил(а): Вера», nothing written');
    const k1 = (await conversation(onA.id)).messages.find((m) => m.cards).cards.find((c) => c.id === 'k1');
    check(k1.status === 'accepted' && k1.by === ME && glog.includes(`:ev/id "${k1.change}"`), 'the card keeps the id of the change it wrote: ' + k1.change);
    await live(page, cardSel('k1') + ' .conv-resolve-with');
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
    check(await page.$eval('.chat .pt-share', (e) => e.title) === 'Поделиться этим разговором с командой', 'after an exchange: «Поделиться этим разговором с командой»');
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

    // ===== TWO PEOPLE (novice walk 2026-12-17): Вера (this page) and Иван, in a browser of his own =====
    const IVAN = { id: 'a-ivan', name: 'Иван' };
    const ivan = await (await browser.createBrowserContext()).newPage();
    ivan.on('pageerror', (e) => console.log('IVAN PAGE ERROR', e.message));
    await ivan.setViewport({ width: 1280, height: 900 });
    await ivan.goto(app.base, { waitUntil: 'networkidle0' });
    await ivan.evaluate((d, o, who) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', `{:id "${who.id}" :name "${who.name}"}`);
    }, DATA, ONT, IVAN);
    await ivan.reload({ waitUntil: 'networkidle0' }); await app.loaded(ivan);
    const openIn = async (p, node, id) => {
      await p.evaluate((n) => { location.hash = '#/c/' + n; }, node);
      await p.waitForSelector(`.gpopup .conv[data-id="${id}"]`, { timeout: 10000 });
      if (!(await p.$(`.gpopup .conv.expanded[data-id="${id}"]`))) await p.click(`.gpopup .conv[data-id="${id}"] .conv-head`);
      await p.waitForSelector(`.gpopup .conv.expanded[data-id="${id}"] .conv-thread`, { timeout: 5000 });
    };
    const untilIn = (p, f, ms, ...args) => p.waitForFunction(f, { timeout: ms }, ...args).then(() => true).catch(() => false);
    const count = (s, re) => (s.match(re) || []).length;
    // Вера's tab looks hidden: its 10 s poll pauses, her open conversation stays as it was (stale)
    const hide = (on) => page.evaluate((on) => { if (on) Object.defineProperty(document, 'hidden', { configurable: true, get: () => true }); else delete document.hidden; }, on);

    // (16) A STALE «Accept» WRITES NOTHING: claimed on the server first, a 409 in plain words;
    // two people pressing at the same moment — exactly one write
    const onStale = await conv({ op: 'start', target: { kind: 'node', id: 'c' }, text: 'Гамма кого вызывает?', author: BORIS });
    const withCards = await conv({ op: 'post', id: onStale.id, text: 'Гамма вызывает Альфу и Бету.', author: BORIS, ai: true,
      cards: [{ id: 'k1', kind: 'link', from: 'c', type: 'calls', to: 'a', why: 'сказано' }, { id: 'k2', kind: 'link', from: 'c', type: 'calls', to: 'b', why: 'сказано' }] });
    check(withCards.messages[1].cards.length === 2, 'the assistant\'s answer proposes two links');
    await openIn(page, 'c', onStale.id); await openIn(ivan, 'c', onStale.id);
    await hide(true);
    const staleSel = (k) => `.gpopup .conv.expanded[data-id="${onStale.id}"] .conv-chg[data-card="${k}"]`;
    await live(ivan, staleSel('k1') + ' .conv-chg-accept');
    check(await untilIn(ivan, (s) => /Принял\(а\): Иван/.test((document.querySelector(s) || {}).textContent || ''), 10000, staleSel('k1')), 'Иван accepts k1');
    check(!!(await page.$(staleSel('k1') + ' .conv-chg-accept')), 'Вера\'s conversation is stale: Accept still shown');
    await live(page, staleSel('k1') + ' .conv-chg-accept');
    check(await until((s) => /Иван уже принял\(а\) это/.test((document.querySelector(s + ' .conv-error') || {}).textContent || ''), 10000, staleSel('k1')),
      `her click: «Иван уже принял(а) это» (${await text(staleSel('k1') + ' .conv-error')})`);
    let log16 = await app.events(DATA);
    check(count(log16, /:edge-set "c" :calls "a"/g) === 1, 'the graph written once: one c → calls → a');
    check(await until((s) => /Принял\(а\): Иван/.test((document.querySelector(s) || {}).textContent || ''), 10000, staleSel('k1')), 'her card now says who accepted it');
    await Promise.all([live(ivan, staleSel('k2') + ' .conv-chg-accept'), live(page, staleSel('k2') + ' .conv-chg-accept')]);
    await until((s) => /Принял\(а\)/.test((document.querySelector(s) || {}).textContent || ''), 10000, staleSel('k2'));
    await sleep(1500);
    log16 = await app.events(DATA);
    check(count(log16, /:edge-set "c" :calls "b"/g) === 1, 'both at the same moment: one write of c → calls → b');
    const k2 = (await conversation(onStale.id)).messages[1].cards.find((c) => c.id === 'k2');
    check(k2.status === 'accepted' && log16.includes(`:ev/id "${k2.change}"`), 'the card keeps the id of the one change written');
    check((await conversation(onStale.id)).messages.filter((m) => /^Принято: /.test(m.text)).length === 2, 'two notes in the conversation, one per card');
    await hide(false);

    // (16b) pressed twice on a phone, 200 ms apart: one proposed change decided, not the next too, nor the
    // conversation resolved by what comes to the button's place (loretile.final). The second press goes to the
    // next change's button once the first one's is gone and the page stands still: it does hit it
    {
      const twice = await conv({ op: 'start', target: { kind: 'node', id: 'a' }, text: 'Что ещё вызывает Альфа?', author: BORIS });
      const { messages } = await conv({ op: 'post', id: twice.id, text: 'Вот связи.', author: BORIS, ai: true,
        cards: [['a', 'c'], ['b', 'c'], ['a', 'b'], ['a', 'a']].map(([from, to], i) => ({ id: 'k' + (i + 1), kind: 'link', from, type: 'calls', to, why: 'сказано' })) });
      const phone = await ivan.browserContext().newPage();
      await phone.setViewport({ width: 390, height: 844, isMobile: true, hasTouch: true });
      await phone.goto(app.base, { waitUntil: 'networkidle0' }); await app.loaded(phone);
      await openIn(phone, 'a', twice.id);
      const chg = (k) => `.gpopup .conv.expanded[data-id="${twice.id}"] .conv-chg[data-card="${k}"]`;
      const spot = (sel) => phone.$eval(sel, (e) => { e.scrollIntoView({ block: 'center', behavior: 'instant' }); const r = e.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; });
      const hit = (sel, p) => phone.$eval(sel, (e, p) => e.contains(document.elementFromPoint(p.x, p.y)), p);
      const states = async () => (await conversation(twice.id)).messages.find((m) => m.cards).cards.map((c) => c.status || 'open');
      for (const [what, cls, from, want] of [['Accept', '.conv-chg-accept', 1, ['accepted', 'open', 'open', 'open']], ['Discard', '.conv-chg-discard', 3, ['accepted', 'open', 'discarded', 'open']]]) {
        const one = chg('k' + from) + ' ' + cls, two = chg('k' + (from + 1)) + ' ' + cls;
        await phone.waitForSelector(one); await sleep(1500);
        const at = await pressAt(phone, await spot(one));
        await phone.waitForFunction((s) => !document.querySelector(s), { timeout: 10000 }, one); await sleep(300);
        const p = await spot(two), aimed = await hit(two, p);
        await pressAt(phone, p, { at: at + 200 }); await sleep(1500);
        check(aimed && JSON.stringify(await states()) === JSON.stringify(want), `phone: «${what}» pressed twice decides one change (the second press on the next one's: ${aimed}): ${await states()}`);
      }
      check(messages[1].cards.length === 4 && (await conversation(twice.id)).status === 'open', 'and the conversation is still open');
      await phone.close();
    }

    // (16c) a name of the «@» list pressed twice by a mouse, held 70 ms as a hand does: it is mentioned, and the
    // proposed change that lay under the list stays undecided
    {
      const c = await conv({ op: 'start', target: { kind: 'node', id: 'b' }, text: 'Кого спросить?', author: BORIS });
      for (const [id, name] of [['a-clara', 'Клара'], ['a-dora', 'Дора'], ['a-egor', 'Егор']]) await conv({ op: 'post', id: c.id, text: 'Не меня.', author: { id, name } });
      await conv({ op: 'post', id: c.id, text: 'Вот связи.', author: BORIS, ai: true,
        cards: ['a', 'b', 'c'].map((from, i) => ({ id: 'k' + (i + 1), kind: 'link', from, type: 'calls', to: 'b', why: 'сказано' })) });
      const desk = await ivan.browserContext().newPage();
      await desk.setViewport({ width: 1280, height: 900 });
      await desk.goto(app.base, { waitUntil: 'networkidle0' }); await app.loaded(desk);
      await openIn(desk, 'b', c.id);
      const here = `.gpopup .conv.expanded[data-id="${c.id}"]`;
      await desk.focus(here + ' .conv-text'); await desk.keyboard.type('@'); await desk.waitForSelector(here + ' .conv-mention'); await sleep(900);
      const over = await desk.evaluate((s) => { const bs = [...document.querySelectorAll(s + ' .conv-chg button')].map((b) => b.getBoundingClientRect());
        for (const li of document.querySelectorAll(s + ' .conv-mention')) { const l = li.getBoundingClientRect();
          for (const b of bs) { const x = b.x + b.width / 2, y = Math.max(l.top, b.top) + 3; if (x > l.left && x < l.right && y < Math.min(l.bottom, b.bottom) - 2) return { x, y, name: li.querySelector('.cc-label').textContent }; } } }, here);
      check(over, '(16c) a name of the list lies over a proposed change\'s button: ' + JSON.stringify(over));
      if (over) {
        const at = await pressAt(desk, over, { hold: 70 });
        await desk.waitForFunction((s) => !document.querySelector(s + ' .conv-mention'), { timeout: 5000 }, here); await sleep(100);
        await pressAt(desk, over, { at: at + 250, hold: 70 }); await sleep(1500);
        const cards = (await conversation(c.id)).messages.find((m) => m.cards).cards.map((k) => k.status || 'open');
        check(cards.join() === 'open,open,open' && (await desk.$eval(here + ' .conv-text', (e) => e.value)).startsWith(over.name), `(16c) «${over.name}» pressed twice, 250 ms apart: mentioned, every change still open: ${cards}`);
      }
      await desk.close(); await conv({ op: 'resolve', id: c.id, author: BORIS });
    }

    // (17) CONVERSATIONS UPDATE BY THEMSELVES: Иван's reply (Enter sends) shows in Вера's open
    // conversation within ~12 s, her typed text kept; the burger shows her news without the drawer
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(1500);
    const badge = () => page.evaluate(() => +((document.querySelector('.burger .conv-badge') || {}).textContent || 0));
    const n0 = await badge();
    await openIn(ivan, 'b', onB.id);
    check(/Enter — отправить, Shift\+Enter — новая строка/.test(await ivan.$eval(`.gpopup .conv.expanded[data-id="${onB.id}"] textarea`, (t) => t.title)),
      'the composer says Enter sends, Shift+Enter a new line (its hint)');
    await ivan.type(`.gpopup .conv.expanded[data-id="${onB.id}"] textarea`, 'Переезд подтверждён');
    await ivan.keyboard.down('Shift'); await ivan.keyboard.press('Enter'); await ivan.keyboard.up('Shift');
    await ivan.type(`.gpopup .conv.expanded[data-id="${onB.id}"] textarea`, 'в январе');
    await ivan.keyboard.press('Enter');
    check(await poll(async () => (await conversation(onB.id)).messages.some((m) => m.text === 'Переезд подтверждён\nв январе' && m.author === 'a-ivan')),
      'Enter sent it (Shift+Enter made a new line)');
    check(await until((n0) => +((document.querySelector('.burger .conv-badge') || {}).textContent || 0) > n0, 13000, n0),
      `the burger shows the news without opening the drawer (${await text('.burger .conv-badge')})`);
    await openIn(page, 'b', onB.id);
    await page.type(`.gpopup .conv.expanded[data-id="${onB.id}"] textarea`, 'черновик');
    await ivan.type(`.gpopup .conv.expanded[data-id="${onB.id}"] textarea`, 'И ещё: тест в феврале');
    await ivan.keyboard.press('Enter');
    check(await until((id) => /И ещё: тест в феврале/.test((document.querySelector(`.gpopup .conv.expanded[data-id="${id}"]`) || {}).textContent || ''), 13000, onB.id),
      'Иван\'s reply appears in Вера\'s open conversation by itself');
    check(await page.$eval(`.gpopup .conv.expanded[data-id="${onB.id}"] textarea`, (t) => t.value) === 'черновик', 'her typed text is kept');

    // (18) a link's conversation: the chip lit on load, both ends marked, the dot says what it is
    const onBA = await conv({ op: 'start', target: { kind: 'edge', from: 'b', type: 'calls', to: 'a' }, text: 'Бета точно вызывает Альфу?', author: IVAN });
    check(onBA.status === 'open', 'Иван starts a conversation on the link b → calls → a');
    await page.goto(app.base + '#/g/' + encodeURIComponent(DATA) + '/c/a', { waitUntil: 'networkidle0' }); await app.loaded(page);
    check(await until(() => document.querySelector('.gpopup .rel-group-body .chip .chip-talk.on'), 10000), 'on load: the link chip\'s chat icon is lit');
    check(await until(() => ['Альфа', 'Бета'].every((t) => [...document.querySelectorAll('svg.graph .node')].some((g) => g.textContent.includes(t) && g.querySelector('.conv-mark'))), 10000),
      'the map marks both ends of the link');
    check(/Открытое обсуждение — нажмите на узел, чтобы прочитать/.test(await page.$eval('svg.graph .conv-mark title', (e) => e.textContent).catch(() => '')), 'the dot says what it is');

    // (19) the open conversations' view: «+N about the whole graph», linking to the graph's own
    await conv({ op: 'start', target: { kind: 'graph' }, text: 'Кто отвечает за граф?', author: IVAN });
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(800);
    if (!(await page.$('.views-dd[open]'))) await page.click('.views-btn');
    await page.waitForSelector('.view-conversations', { timeout: 10000 });
    await page.click('.view-conversations');
    check(await until(() => /^\+1 о графе и его видах$/.test((document.querySelector('.vb-graph-convs') || {}).textContent || ''), 10000),
      `the view bar: «${await text('.vb-graph-convs')}»`);
    await page.click('.vb-graph-convs');
    check(await until(() => location.hash === '#/conversations/graph' && /Кто отвечает за граф/.test((document.querySelector('.conv-page') || {}).textContent || ''), 10000),
      'it opens the graph\'s own conversations');
    await page.evaluate(() => { location.hash = '#/'; }); await sleep(500);

    // (20) «Share with the team» twice: ONE conversation; the confirmation opens it
    await page.evaluate(() => { location.hash = '#/chat'; });
    await page.waitForSelector('.chat .pt-share', { timeout: 10000 });
    await page.click('.chat .pt-share');
    await until(() => document.querySelectorAll('.chat .shared-open').length >= 2, 10000);
    const sharedNow = (await list()).filter((c) => c.messages[0].text === 'Что такое Бета?');
    check(sharedNow.length === 1, 'shared twice: one conversation (' + sharedNow.length + ')');
    const opens = await page.$$('.chat .shared-open');
    await opens[opens.length - 1].click();
    check(await until((g, id) => location.hash === '#/g/' + encodeURIComponent(g) + '/c/b' && document.querySelector(`.gpopup .conv.expanded[data-id="${id}"]`), 10000, DATA, sharedNow[0].id),
      'the confirmation\'s «Открыть обсуждение» opens it on Бета');

    // (21) the Mentioned tab: the latest message that mentions the person, with who wrote it
    await conv({ op: 'post', id: onB.id, text: '@Вера посмотри, пожалуйста', author: IVAN, mentions: [ME] });
    await page.evaluate(() => { location.hash = '#/conversations'; });
    await page.waitForSelector('.conv-tab.mentioned', { timeout: 10000 });
    await page.click('.conv-tab.mentioned');
    check(await until((id) => /^Иван: @Вера посмотри, пожалуйста$/.test((document.querySelector(`.conv-card[data-id="${id}"] .conv-card-first`) || {}).textContent || ''), 10000, onB.id),
      `the Mentioned card: «${await text(`.conv-card[data-id="${onB.id}"] .conv-card-first`)}»`);

    // (22) EXAMPLES: a demo's read-only original takes conversations (no graph write): its
    // conversation offers the composer, not Resolve (another's), and it is not on the person's
    // Open / All until they write in it
    const MODEL = 'urn:loretile:demo:learning-model';
    const onDemo = await app.op('conversations', { graph: MODEL, op: 'start', target: { kind: 'node', id: 'Concept' }, text: 'Что такое понятие?', author: BORIS }).then((r) => r.json());
    check(onDemo.status === 'open', 'a conversation on an example\'s original');
    await page.click('.conv-tab.all');
    await sleep(1200);
    check(!(await page.$(`.conv-card[data-id="${onDemo.id}"]`)) && (await page.$$('.conv-card')).length > 0, 'All leaves the example\'s out (nobody here wrote in it)');
    await page.click('.conv-tab.open'); await sleep(1200);
    check(!(await page.$(`.conv-card[data-id="${onDemo.id}"]`)), 'Open too');
    await page.goto(app.base + '#/g/' + encodeURIComponent(MODEL) + '/c/Concept', { waitUntil: 'networkidle0' }); await app.loaded(page);
    await page.waitForSelector(`.gpopup .conv[data-id="${onDemo.id}"]`, { timeout: 15000 });
    await page.$eval(`.gpopup .conv[data-id="${onDemo.id}"]`, (c) => { if (!c.classList.contains('expanded')) c.querySelector('.conv-head').click(); });
    await page.waitForSelector(`.gpopup .conv.expanded[data-id="${onDemo.id}"] .conv-thread`, { timeout: 5000 });
    const demoSel = `.gpopup .conv.expanded[data-id="${onDemo.id}"]`;
    check(await page.$(demoSel + ' textarea') && !(await page.$(demoSel + ' .conv-resolve')) && await page.$('.gpopup .conv-start-btn')
          && !(await page.$(demoSel + ' .conv-read-only')),
      'on the original: a composer and «start», no Resolve (Борис started it), no read-only words');
    await page.type(demoSel + ' textarea', 'Это узел онтологии');
    await page.keyboard.press('Enter');
    let replied = false, seen = null;
    for (let i = 0; i < 50 && !replied; i++) {
      seen = await app.op('conversations', { graph: MODEL, op: 'get', id: onDemo.id }).then((r) => r.json());
      replied = seen.messages.length === 2 && seen.messages[1].text === 'Это узел онтологии';
      if (!replied) await sleep(200);
    }
    check(replied, 'the person replies on the example\'s original: ' + (replied ? '' : JSON.stringify(seen.messages.map((m) => m.text)) + ' ' + (await text(demoSel + ' .conv-error') || '')));

    // (23) A MESSENGER: others' messages left, the person's own right; formatting (bold, code, a
    // link) rendered, «<script>» shown as text; Shift+Enter a new line, Enter sends; one author's
    // messages grouped; «Сегодня» once; scrolled up, a new message shows the «↓ Новые сообщения» pill
    const onF = await conv({ op: 'start', target: { kind: 'node', id: 'c' }, author: BORIS,
      text: 'Смотри **жирный**, `код` и https://example.com/x — <script>window.__xss=1</script>' });
    await page.goto(app.base + '#/g/' + encodeURIComponent(DATA) + '/c/c', { waitUntil: 'networkidle0' }); await app.loaded(page);
    const fSel = `.gpopup .conv[data-id="${onF.id}"]`;
    await page.waitForSelector(fSel, { timeout: 15000 });
    await page.$eval(fSel, (c) => { if (!c.classList.contains('expanded')) c.querySelector('.conv-head').click(); });
    await page.waitForSelector(fSel + ' .conv-thread textarea', { timeout: 5000 });
    const fmt = await page.$eval(fSel + ' .conv-msg', (m) => {
      const a = m.querySelector('.conv-said a');
      return { cls: m.className, avatar: !!m.querySelector('.conv-avatar'), b: (m.querySelector('.conv-said strong') || {}).textContent,
        code: (m.querySelector('.conv-said code') || {}).textContent, href: a && a.getAttribute('href'), rel: a && a.rel, target: a && a.target,
        script: !!m.querySelector('script'), text: m.querySelector('.conv-said').textContent, time: (m.querySelector('.conv-when') || {}).textContent };
    });
    check(fmt.b === 'жирный' && fmt.code === 'код' && fmt.href === 'https://example.com/x' && fmt.rel === 'noopener noreferrer' && fmt.target === '_blank',
      'formatting: bold, code, a link opening apart: ' + JSON.stringify(fmt));
    check(!fmt.script && /<script>window.__xss=1<\/script>/.test(fmt.text) && !(await page.evaluate(() => window.__xss)), '«<script>» is shown as text, never run');
    check(/other/.test(fmt.cls) && fmt.avatar && /^\d\d:\d\d$/.test(fmt.time || ''), 'Борис\'s message: left, with his avatar and its time HH:MM');
    await page.click(fSel + ' textarea');
    await page.type(fSel + ' textarea', 'Первая строка');
    await page.keyboard.down('Shift'); await page.keyboard.press('Enter'); await page.keyboard.up('Shift');
    await page.type(fSel + ' textarea', 'вторая');
    check(await page.$eval(fSel + ' textarea', (t) => t.value) === 'Первая строка\nвторая' && (await conv({ op: 'get', id: onF.id })).messages.length === 1,
      'Shift+Enter: a new line, nothing sent');
    await page.keyboard.press('Enter');
    check(await until((s) => document.querySelectorAll(s + ' .conv-msg').length === 2, 10000, fSel), 'Enter sends');
    const sides = await page.$$eval(fSel + ' .conv-msg', (ms) => ms.map((m) => ({ cls: m.className, left: m.querySelector('.conv-bubble').getBoundingClientRect().left,
      right: m.querySelector('.conv-bubble').getBoundingClientRect().right, br: !!m.querySelector('.conv-said br') })));
    check(/own/.test(sides[1].cls) && sides[1].right > sides[0].right + 40 && sides[1].left > sides[0].left && sides[1].br,
      'the person\'s own message sits right, its line break kept: ' + JSON.stringify(sides));
    await page.type(fSel + ' textarea', 'И ещё');
    await page.keyboard.press('Enter');
    check(await until((s) => document.querySelectorAll(s + ' .conv-msg').length === 3, 10000, fSel), 'a second own message');
    const third = await page.$eval(fSel + ' .conv-msg:nth-last-child(1)', (m) => m.className).catch(() => '');
    const groupedNow = await page.$$eval(fSel + ' .conv-msg', (ms) => ms.map((m) => m.className));
    check(/grouped/.test(groupedNow[2]) && !/grouped/.test(groupedNow[0]) && !/grouped/.test(groupedNow[1]), 'one author\'s messages within minutes are grouped: ' + JSON.stringify(groupedNow) + third);
    check(await page.$$eval(fSel + ' .conv-day', (ds) => ds.map((d) => d.textContent).join('|')) === 'Сегодня', 'one day separator: «Сегодня»');
    for (let i = 0; i < 20; i++) await conv({ op: 'post', id: onF.id, text: 'Строка ' + i, author: BORIS });
    check(await until((s) => document.querySelectorAll(s + ' .conv-msg').length === 23, 25000, fSel), 'others\' messages come in by themselves');
    const atEnd = (s) => { const b = document.querySelector(s + ' .conv-msgs'); return b && b.scrollHeight > b.clientHeight && b.scrollHeight - b.scrollTop - b.clientHeight < 4; };
    check(await until(atEnd, 5000, fSel), 'at the bottom: scrolled to the newest');
    await page.$eval(fSel + ' .conv-msgs', (b) => { b.scrollTop = 0; });
    await sleep(300);
    await conv({ op: 'post', id: onF.id, text: 'Ещё одно', author: BORIS });
    check(await until((s) => document.querySelectorAll(s + ' .conv-msg').length === 24 && document.querySelector(s + ' .conv-news'), 25000, fSel)
          && await page.$eval(fSel + ' .conv-msgs', (b) => b.scrollTop) < 50, 'scrolled up: the newest does not pull the reader down, «↓ Новые сообщения» shows');
    await page.click(fSel + ' .conv-news');
    check(await until((s) => !document.querySelector(s + ' .conv-news'), 3000, fSel) && await until(atEnd, 3000, fSel), 'the pill takes them to the newest');
  } finally {
    await browser.close();
    await app.stop();
  }

  // (24) SIGNED IN (the header mode): «@» completes only PEOPLE WITH A ROLE on the graph — a
  // member offered, someone without a role not; Enter inserts the mention, the message keeps
  // their id, their Mentioned tab shows it; the assistant still first for «@асс»
  const app2 = await startApp({ demos: true, config: ':auth {:trust-headers true :new-graph-access :none}' });
  const crypto = require('crypto');
  const G = require('./lib/graphs');
  const idOf = (login) => 'u-' + crypto.createHash('sha256').update(login).digest('hex').slice(0, 16);
  const browser2 = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const as = async (login) => {
      const pg = await (await browser2.createBrowserContext()).newPage();
      pg.on('pageerror', (e) => console.log('PAGE ERROR', login, e.message));
      await pg.setViewport({ width: 1280, height: 900 });
      await pg.setExtraHTTPHeaders({ LORETILE_USER: login });
      await pg.evaluateOnNewDocument(() => {
        localStorage.setItem('loretile-locale', 'ru');
        for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      });
      await pg.goto(app2.base, { waitUntil: 'networkidle0' });
      return pg;
    };
    const post = (pg, op, body) => pg.evaluate(async (op, body) => {
      const r = await fetch('api/graph/' + op, { method: 'POST', headers: { 'Content-Type': 'application/edn' }, body });
      return [r.status, await r.text()];
    }, op, body);
    const owner = await as('owner@acme.com');
    check(await G.openSql(owner, app2.base) && await G.makeCopy(owner, 'Упоминания'), 'signed in: the owner duplicates a demo');
    const gid = await owner.evaluate(() => cljs.core.deref(loretile.store.current));
    const nid = await owner.evaluate(() => cljs.core.name(cljs.core.first(cljs.core.keys(cljs.core.get(loretile.store.kg(), cljs.core.keyword('concepts'))))));
    const anna = await as('anna@acme.com');
    await as('andrei@acme.com');   // signed in once, no role on the graph
    check((await post(owner, 'grant', `{:graph "${gid}" :principal "${idOf('anna@acme.com')}" :role "viewer"}`))[0] === 200, 'the owner grants Anna viewer');
    const [ss, st] = await post(owner, 'conversations', `{:graph "${gid}" :op "start" :target {:kind "node" :id "${nid}"} :text "Кто посмотрит?" :author {:id "${idOf('owner@acme.com')}" :name "owner@acme.com"}}`);
    const cid = ss === 200 && JSON.parse(st).id;
    check(!!cid, 'a conversation on a node: ' + ss);
    const [ns] = await post(await as('andrei@acme.com'), 'conversations', `{:graph "${gid}" :op "people" :q "an"}`);
    check(ns === 404, 'someone without a role asks for nobody: 404 (' + ns + ')');
    await owner.goto(app2.base + '#/g/' + encodeURIComponent(gid) + '/c/' + encodeURIComponent(nid), { waitUntil: 'networkidle0' });
    const cSel = `.gpopup .conv[data-id="${cid}"]`;
    await owner.waitForSelector(cSel, { timeout: 15000 });
    await owner.$eval(cSel, (c) => { if (!c.classList.contains('expanded')) c.querySelector('.conv-head').click(); });
    await owner.waitForSelector(cSel + ' textarea', { timeout: 5000 });
    const rows = () => owner.$$eval(cSel + ' .conv-mention', (ls) => ls.map((l) => l.textContent));
    await owner.type(cSel + ' textarea', 'Посмотри, @an');
    const until2 = (f, ms, ...a) => owner.waitForFunction(f, { timeout: ms }, ...a).then(() => true).catch(() => false);
    check(await until2((s) => [...document.querySelectorAll(s + ' .conv-mention')].some((l) => /anna@acme\.com/.test(l.textContent)), 5000, cSel)
          && !(await rows()).some((r) => /andrei/.test(r)), '«@an» offers Anna (a member), not Andrei (no role): ' + JSON.stringify(await rows()));
    await owner.keyboard.press('Enter');
    check(/Посмотри, @anna@acme\.com $/.test(await owner.$eval(cSel + ' textarea', (t) => t.value)), 'Enter inserts the mention');
    await owner.keyboard.press('Enter');
    let sent = null;
    for (let i = 0; i < 50 && !sent; i++) {
      const got = JSON.parse((await post(owner, 'conversations', `{:graph "${gid}" :op "get" :id "${cid}"}`))[1]);
      sent = got.messages.length === 2 ? got.messages[1] : null;
      if (!sent) await sleep(200);
    }
    check(sent && JSON.stringify(sent.mentions) === JSON.stringify([idOf('anna@acme.com')]), 'the sent message mentions Anna by her id: ' + JSON.stringify(sent));
    check(await until2((s) => /@anna@acme\.com/.test((document.querySelector(s + ' .conv-msg.own .conv-at') || {}).textContent || ''), 5000, cSel), 'shown as a mention chip');
    await owner.type(cSel + ' textarea', '@асс');
    check(await until2((s) => ((document.querySelector(s + ' .conv-mention') || {}).textContent || '') === '@ассистент', 5000, cSel), '«@асс» still offers the assistant first: ' + JSON.stringify(await rows()));
    await anna.goto(app2.base + '#/conversations', { waitUntil: 'networkidle0' });
    await anna.waitForSelector('.conv-tab.mentioned', { timeout: 10000 });
    await anna.click('.conv-tab.mentioned');
    check(await anna.waitForFunction((id) => document.querySelector(`.conv-card[data-id="${id}"]`), { timeout: 10000 }, cid).then(() => true).catch(() => false),
      'Anna\'s Mentioned shows it');
    // a graph shared as VIEWER: Anna talks — replies, starts — but no Resolve of another's conversation
    await anna.goto(app2.base + '#/g/' + encodeURIComponent(gid) + '/c/' + encodeURIComponent(nid), { waitUntil: 'networkidle0' });
    await anna.waitForSelector(cSel, { timeout: 15000 });
    await anna.$eval(cSel, (c) => { if (!c.classList.contains('expanded')) c.querySelector('.conv-head').click(); });
    check(await anna.waitForSelector(cSel + ' textarea', { timeout: 5000 }).then(() => true).catch(() => false)
          && !(await anna.$(cSel + ' .conv-resolve')) && await anna.$('.gpopup .conv-start-btn'),
      'a viewer of the graph: the composer and «start», no Resolve of the owner\'s conversation');
    await anna.type(cSel + ' textarea', 'Я посмотрю');
    await anna.keyboard.press('Enter');
    let annas = null;
    for (let i = 0; i < 50 && !annas; i++) {
      const got = JSON.parse((await post(owner, 'conversations', `{:graph "${gid}" :op "get" :id "${cid}"}`))[1]);
      annas = got.messages.find((m) => m.text === 'Я посмотрю');
      if (!annas) await sleep(200);
    }
    check(annas && annas.author === idOf('anna@acme.com'), 'the viewer\'s reply is stored as hers: ' + JSON.stringify(annas));
  } finally {
    await browser2.close();
    await app2.stop();
  }
  console.log(failures ? `${failures} FAILED` : 'ALL PASSED');
  process.exit(failures ? 1 : 0);
})();
