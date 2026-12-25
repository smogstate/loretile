// What a notice covers (wiki/Code.md § NOTICES): with one showing — and peer
// pills above it — the centre of every control a person sees is still the
// control's, never the notice's or a pill's. A control's centre is asked with
// the column hidden first (is it seen at all: not behind a dialog, a panel, off
// screen), then with it shown. The map's nodes are not asked: the map pans.
const PRESS = 'button, a[href], input:not([type=hidden]), select, textarea, summary, [role=button], [role=link], '
  + '[role=menuitem], [role=option], [role=tab], [role=checkbox], [role=radio], [role=switch], [role=combobox], [tabindex]:not([tabindex="-1"])';

// a notice with an action and two peer pills, as an edit and a sync would show them
const show = (page, text = 'Тема разделена на 2 части, проверьте связи') => page.evaluate((text) => {
  const c = cljs.core, k = c.keyword, read = cljs.reader.read_string;
  loretile.notice.notice_BANG_(c.assoc(read('{:kind :undo}'), k('text'), text,
    k('action'), c.assoc(read('{:label "Отменить"}'), k('run'), () => {})));
  c.reset_BANG_(loretile.sync.activity, read('{:key 999 :items [{:kind :nodes :n 3} {:kind :links :n 2}]}'));
}, text);

const covered = (page) => page.evaluate((PRESS) => {
  const col = document.querySelector('.peer-pills');
  if (!col || !col.querySelector('.notice')) return ['(no notice shown)'];
  const name = (e) => e.tagName.toLowerCase() + (typeof e.className === 'string' && e.className ? '.' + e.className.trim().split(/\s+/).join('.') : '')
    + ' «' + (e.getAttribute('aria-label') || e.textContent || '').trim().slice(0, 30) + '»';
  const mid = (e) => { const r = e.getBoundingClientRect(); return r.width && r.height ? [r.left + r.width / 2, r.top + r.height / 2] : null; };
  const own = (e, h) => h && (h === e || e.contains(h));
  const ctl = [...document.querySelectorAll(PRESS)].filter((e) => !col.contains(e) && !e.closest('svg.graph'));
  col.style.visibility = 'hidden';
  const seen = ctl.filter((e) => { const m = mid(e); return m && own(e, document.elementFromPoint(...m)); });
  col.style.visibility = '';
  const pills = [...col.children].map((p) => p.getBoundingClientRect());
  return seen.filter((e) => {
    const [x, y] = mid(e);
    return !own(e, document.elementFromPoint(x, y)) || pills.some((r) => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom);
  }).map(name);
}, PRESS);

module.exports = { show, covered };
