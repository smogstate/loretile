// The KPI page (loretile.kpi, wiki/Code.md § KPIs): #/kpi from the drawer;
// KPI tiles with a status in words and a sparkline; the period (7 / 30 / 90
// days — days, days, weeks) remembered in this browser; one graph picked —
// its KPIs alone, no «new graphs», remembered in the tab; a coverage row opens
// that graph's «Not reviewed» view; English; 1280 and 390 px without
// overflow; dark.
// Usage: node test/kpi-check.js (it starts the server: test/lib/app.js);
// SHOTS=<dir> saves screenshots there.
const puppeteer = require('puppeteer-core');
const { startApp } = require('./lib/app');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };
const SHOTS = process.env.SHOTS;

const ONT = 'urn:test:kpi:services', DATA = 'urn:test:kpi:fleet', DATA2 = 'urn:test:kpi:yard';

(async () => {
  const app = await startApp({ config: ':api {:token "t"}' });
  const patch = (body) => fetch(app.base + 'api/patch', { method: 'POST', headers: { authorization: 'Bearer t', 'content-type': 'application/json' },
    body: JSON.stringify(body) }).then((r) => r.json());
  check((await patch({ graph: ONT, id: 'o1', create: { title: 'Сервисы', ontology: 'ontology' },
    nodes: [{ id: 'Service', title: 'Service', properties: { fields: { team: { value: 'text' } } } }] })).stored, 'an ontology');
  const svc = (id, title) => ({ id, type: 'Service', title, properties: { team: 'alpha' } });
  check((await patch({ graph: DATA, id: 'd1', create: { title: 'Парк', ontology: ONT },
    nodes: [svc('a', 'Альфа'), svc('b', 'Бета'), svc('c', 'Гамма'), svc('d', 'Дельта'), svc('e', 'Эпсилон')] })).stored, 'a data graph of five');
  check((await patch({ graph: DATA2, id: 'y1', create: { title: 'Двор', ontology: ONT }, nodes: [svc('p', 'Пи'), svc('q', 'Кью')] })).stored, 'and one of two');
  const door = (body) => fetch(app.base + 'api/kpi', { method: 'POST', headers: { 'content-type': 'application/edn' }, body });
  check((await door('{:days 14}')).status === 400, 'the door refuses a period other than 7, 30, 90');
  check((await door('{:days 30 :graph "urn:test:kpi:none"}')).status === 404, 'and a graph it does not hold: 404');

  const browser = await puppeteer.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome', headless: 'new', args: ['--no-sandbox', '--disable-gpu'] });
  try {
    const page = await browser.newPage();
    page.on('pageerror', (e) => console.log('PAGE ERROR', e.message));
    await page.setViewport({ width: 1280, height: 900 });
    await page.goto(app.base, { waitUntil: 'networkidle0' });
    await page.evaluate((d, o) => {
      localStorage.clear(); localStorage.setItem('loretile-locale', 'ru');
      for (const k of ['loretile-tour-done', 'loretile-chat-tour-done', 'loretile-learn-tour-done', 'loretile-views-tour-done']) localStorage.setItem(k, '1');
      localStorage.setItem('loretile-graphs', `[{:id "${d}" :title "Парк" :ontology "${o}" :server? true} {:id "${o}" :title "Сервисы" :ontology "ontology" :server? true}]`);
      localStorage.setItem('loretile-graph', `"${d}"`);
      localStorage.setItem('loretile-author', '{:id "a-test" :name "Вера"}');
    }, DATA, ONT);
    await page.reload({ waitUntil: 'networkidle0' }); await app.loaded(page);
    const shot = (name) => SHOTS && page.screenshot({ path: `${SHOTS}/${name}.png` });
    const text = (sel) => page.evaluate((s) => (document.querySelector(s) || {}).textContent || '', sel);
    const ready = () => page.waitForFunction(() => document.querySelector('.kpi-grid') && !document.querySelector('.kpi-page .muted:only-child'), { timeout: 20000 }).catch(() => {});
    const points = (cls) => page.evaluate((c) => ((document.querySelector(`.kpi-${c} .kpi-spark polyline`) || { getAttribute: () => '' }).getAttribute('points') || '').split(' ').filter(Boolean).length, cls);
    const tap = async (sel) => { await page.waitForSelector(sel, { timeout: 10000 }); await page.evaluate((s) => document.querySelector(s).click(), sel); };

    // (1) from the drawer
    await page.goto(app.base + '#/', { waitUntil: 'networkidle0' });
    await page.click('.burger');
    await tap('.drawer .nav-kpi');
    await page.waitForFunction(() => /^#\/kpi\?days=\d+$/.test(location.hash), { timeout: 5000 }).catch(() => {});
    check(await page.evaluate(() => /^#\/kpi\?days=\d+$/.test(location.hash)), 'the drawer\'s «KPI» opens #/kpi, the period in the address: ' + await page.evaluate(() => location.hash));
    await ready();
    check((await text('.kpi-page h2')) === 'KPI', 'the page: «KPI»');
    const titles = await page.evaluate(() => [...document.querySelectorAll('.kpi-grid .tile-title')].map((e) => e.textContent));
    check(titles.length === 20 && titles.includes('Новые графы'), `twenty KPIs across graphs, «Новые графы» among them: ${titles.join(' · ')}`);
    const groups = await page.evaluate(() => [...document.querySelectorAll('.kpi-group-title')].map((e) => e.textContent));
    check(groups.join() === 'Просмотр,Качество данных,Вопросы к графу,ИИ,Люди и системы,Активность', `under six headings: ${groups.join(' · ')}`);
    check((await text('.kpi-conformance .tile-number')) === '100%' && (await text('.kpi-orphans .tile-number')) === '8', `conformance ${await text('.kpi-conformance .tile-number')}, orphans ${await text('.kpi-orphans .tile-number')}`);
    check(/^\d+%$/.test(await text('.kpi-mix .tile-number')) && /client|api|patch/i.test(await text('.kpi-mix .tile-links')), `authorship names the API writer: «${await text('.kpi-mix .tile-links')}»`);
    check(/^\d+$/.test(await text('.kpi-new-nodes .tile-number')) && +(await text('.kpi-new-nodes .tile-number')) >= 7, `new nodes: ${await text('.kpi-new-nodes .tile-number')} (seven services and the type)`);
    check((await text('.kpi-new-graphs .tile-number')) === '3', `new graphs: three (${await text('.kpi-new-graphs .tile-number')})`);
    check((await points('new-nodes')) === 30, `a sparkline of 30 days (${await points('new-nodes')} points)`);
    check((await text('.kpi-coverage .kpi-status')) === 'Плохо', `coverage 0%: a status in words, «${await text('.kpi-coverage .kpi-status')}»`);
    check(!(await page.evaluate(() => document.body.innerText.includes(':ui/'))), 'no missing string');
    await shot('kpi-1280');

    // (2) the period: weeks for 90, days for 7; remembered in this browser
    await tap('.kpi-period .chip:nth-child(3)');
    await page.waitForFunction(() => (document.querySelector('.kpi-new-nodes .kpi-spark polyline') || { getAttribute: () => '' }).getAttribute('points').split(' ').length === 13, { timeout: 10000 }).catch(() => {});
    check((await points('new-nodes')) === 13, `90 days: thirteen weeks (${await points('new-nodes')})`);
    await tap('.kpi-period .chip:nth-child(1)');
    await page.waitForFunction(() => (document.querySelector('.kpi-new-nodes .kpi-spark polyline') || { getAttribute: () => '' }).getAttribute('points').split(' ').length === 7, { timeout: 10000 }).catch(() => {});
    check((await points('new-nodes')) === 7, `7 days: seven (${await points('new-nodes')})`);
    check(await page.evaluate(() => localStorage.getItem('loretile-kpi-days') === '7'), 'the period kept in this browser');

    // (3) one graph: its KPIs alone; kept in the tab
    await page.select('.kpi-graph', DATA);
    await page.waitForFunction(() => !document.querySelector('.kpi-new-graphs') && document.querySelector('.kpi-new-nodes .tile-number')?.textContent === '5', { timeout: 10000 }).catch(() => {});
    check((await text('.kpi-new-nodes .tile-number')) === '5', `«Парк» alone: five new nodes (${await text('.kpi-new-nodes .tile-number')})`);
    check(!(await page.$('.kpi-new-graphs')), 'no «new graphs» for one graph');
    check(/вызов ИИ не связан с графом/.test(await text('.kpi-tokens')), 'AI tokens say they are server-wide');
    check((await page.evaluate(() => document.querySelector('.kpi-graph option:nth-child(2)').value)) === DATA, 'the open graph offered first');
    await page.reload({ waitUntil: 'networkidle0' }); await ready();
    await page.waitForFunction(() => document.querySelector('.kpi-new-nodes .tile-number')?.textContent === '5', { timeout: 10000 }).catch(() => {});
    check((await page.$eval('.kpi-graph', (s) => s.value)) === DATA && (await points('new-nodes')) === 7, 'reloaded: the graph and the period kept');

    // (4) a coverage row opens that graph's «Not reviewed»
    await page.select('.kpi-graph', '');
    await page.waitForFunction(() => document.querySelector('.kpi-new-graphs'), { timeout: 10000 }).catch(() => {});
    const row = await page.evaluateHandle(() => [...document.querySelectorAll('.kpi-coverage .kpi-open')].find((b) => b.textContent === 'Двор'));
    check(!!(await row.evaluate((b) => !!b)), 'coverage names «Двор»');
    await row.click();
    const opened = await page.waitForFunction((g) => { const s = window.loretileScene && window.loretileScene();
      return /^#\/(g\/[^/]+)?$/.test(location.hash) && cljs.core.deref(loretile.store.current) === g && s && s.parts && s.parts[0] && s.parts[0].step === 'unreviewed' && s.ids && s.ids.length === 2; }, { timeout: 20000 }, DATA2).then(() => true).catch(() => false);
    check(opened, 'a coverage row opens its graph\'s «Not reviewed» view (two)');
    if (!opened) console.log(await page.evaluate(() => JSON.stringify({ h: location.hash, g: cljs.core.deref(loretile.store.current), s: window.loretileScene && window.loretileScene() })));
    // the open graph's own row, the map visited before: still its «Not reviewed» view, not just the map
    await page.goto(app.base + '#/kpi', { waitUntil: 'networkidle0' }); await ready();
    const own = await page.evaluateHandle(() => [...document.querySelectorAll('.kpi-coverage .kpi-open')].find((b) => b.textContent === 'Двор'));
    await own.click();
    const again = await page.waitForFunction(() => { const s = window.loretileScene && window.loretileScene();
      return /^#\/(g\/[^/]+)?$/.test(location.hash) && s && s.parts && s.parts[0] && s.parts[0].step === 'unreviewed'; }, { timeout: 20000 }).then(() => true).catch(() => false);
    await sleep(1500);
    check(again && await page.evaluate(() => { const s = window.loretileScene && window.loretileScene(); return !!(s && s.parts && s.parts[0] && s.parts[0].step === 'unreviewed'); }),
      'the open graph\'s row too: its «Not reviewed» view stays on');

    // (4b) the address names the period and the graph: a link opens them
    await page.goto(app.base + '#/kpi?days=90&graph=' + encodeURIComponent(DATA), { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await ready();
    await page.waitForFunction(() => document.querySelector('.kpi-new-nodes .tile-number')?.textContent === '5', { timeout: 10000 }).catch(() => {});
    check((await page.$eval('.kpi-graph', (x) => x.value)) === DATA && (await points('new-nodes')) === 13, 'a #/kpi?days=90&graph=… link opens that graph over 90 days');
    await tap('.kpi-period .chip:nth-child(2)');
    await sleep(300);
    check(await page.evaluate((g) => location.hash === '#/kpi?days=30&graph=' + encodeURIComponent(g), DATA), 'a choice is named in the address: ' + await page.evaluate(() => location.hash));

    // (5) English, 390 px, dark
    await page.evaluate(() => localStorage.setItem('loretile-locale', 'en'));
    await page.goto(app.base + '#/kpi', { waitUntil: 'networkidle0' }); await page.reload({ waitUntil: 'networkidle0' }); await ready();
    check((await text('.kpi-page h2')) === 'KPIs' && (await text('.kpi-coverage .tile-title')) === 'Review coverage', `English: «${await text('.kpi-page h2')}», «${await text('.kpi-coverage .tile-title')}»`);
    // a counted word follows its number in every language (i18n/counted)
    const says = await page.evaluate(() => {
      const kw = cljs.core.keyword, now = cljs.core.deref(loretile.i18n.locale);
      const t = (loc, ns, k, n) => { cljs.core.reset_BANG_(loretile.i18n.locale, kw(loc)); return loretile.i18n.t(kw(ns, k), cljs.core.js__GT_clj({ '{n}': n })); };
      const r = [t('en', 'ui', 'kpi-model-sub', 1), t('en', 'ui', 'kpi-model-sub', 3), t('de', 'ui', 'kpi-model-sub', 1), t('en', 'chat', 'traj-retried', 1), t('en', 'chat', 'traj-retried', 2),
        ...[1, 2, 5, 11, 21, '1 022'].map((n) => t('ru', 'chat', 'traj-retried', n))];
      cljs.core.reset_BANG_(loretile.i18n.locale, now); return r.join(' | ');
    });
    check(says === 'in 1 ontology with problems | in 3 ontologies with problems | in 1 Ontologie mit Problemen | tried again 1 time | tried again 2 times'
      + ' | повторено 1 раз | повторено 2 раза | повторено 5 раз | повторено 11 раз | повторено 21 раз | повторено 1 022 раза', 'one, few and many: ' + says);
    for (const [w, h] of [[1280, 900], [390, 844]]) {
      await page.setViewport({ width: w, height: h, isMobile: w < 500, hasTouch: w < 500 });
      await page.reload({ waitUntil: 'networkidle0' }); await ready();
      const m = await page.evaluate(() => ({ W: innerWidth, sw: document.scrollingElement.scrollWidth,
        out: [...document.querySelectorAll('.kpi-grid .tile, .kpi-controls')].filter((e) => e.getBoundingClientRect().right > innerWidth + 0.5).length }));
      check(m.sw <= m.W && m.out === 0, `${w} px: no page overflow, every tile inside (${m.sw} / ${m.W})`);
    }
    await shot('kpi-390');
    await page.evaluate(() => localStorage.setItem('loretile-theme', 'dark'));
    await page.reload({ waitUntil: 'networkidle0' }); await ready();
    const dark = await page.evaluate(() => {
      const bg = getComputedStyle(document.querySelector('.kpi-grid .tile')).backgroundColor.match(/\d+/g).slice(0, 3).map(Number);
      const fg = getComputedStyle(document.querySelector('.kpi-coverage .tile-number')).color.match(/\d+/g).slice(0, 3).map(Number);
      return { theme: document.documentElement.dataset.theme, bg, fg };
    });
    check(dark.theme === 'dark' && dark.bg.reduce((a, b) => a + b) < 200 && dark.fg.reduce((a, b) => a + b) > 400, `dark: dark tiles, light numbers (${JSON.stringify(dark)})`);
    await shot('kpi-dark');
  } finally {
    await browser.close();
    await app.stop();
  }
  console.log(failures ? `\n${failures} FAILED` : '\nKPI CHECK PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
