// The landing's contact function (landing/contact/index.mjs) without AWS:
// a message is kept before anything else; the daily cap mails at most 20 and
// fails closed; the recipient is fixed, the person's address only a Reply-To;
// the hidden field and bad input write nothing.
// Usage: node test/contact-check.js
let failures = 0;
const check = (ok, name) => { console.log((ok ? 'PASS' : 'FAIL') + ' ' + name); if (!ok) failures++; };

(async () => {
  const { handle } = await import('../landing/contact/index.mjs');
  const fake = ({ count = 0, countFails = false, putFails = false } = {}) => {
    const st = { kept: [], mails: [], count, version: count ? 1 : null };
    st.deps = {
      uuid: () => 'u' + st.kept.length,
      put: async (k, v) => { if (putFails) return false; if (k.startsWith('msgs/')) st.kept.push(JSON.parse(v)); return true; },
      // the counter as S3 keeps it: a version, written only if it is still the one read
      count: async () => (countFails ? null : { n: st.count, etag: st.version }),
      setCount: async (_, n, etag) => { if (etag !== st.version) return 'conflict'; st.count = n; st.version = (st.version || 0) + 1; return 'ok'; },
      send: async (m) => { st.mails.push(m); },
    };
    return st;
  };
  const post = (st, body) => handle({ requestContext: { http: { method: 'POST' } }, body: JSON.stringify(body) }, st.deps);
  const msg = { name: 'Вера', contact: 'vera@example.org', message: 'Хотим попробовать', locale: 'ru' };

  let st = fake();
  let r = await post(st, msg);
  check(r.statusCode === 200 && JSON.parse(r.body).ok, 'a message is taken');
  check(st.kept.length === 1 && st.kept[0].message === 'Хотим попробовать', 'kept in the bucket');
  check(st.mails.length === 1 && st.mails[0].to === 'denis@muraviev.me', 'one mail, to the fixed address');
  check(JSON.stringify(st.mails[0].replyTo) === '["vera@example.org"]', 'the person\'s address only as Reply-To');

  st = fake();
  await post(st, { ...msg, contact: 'a@b.c\r\nBcc: x@y.z' });
  check(st.mails[0].replyTo === undefined, 'a contact that is not one plain address is no Reply-To');

  st = fake({ count: 19 });
  await post(st, msg);
  check(st.mails.length === 1 && /20 mails today/.test(st.mails[0].text), 'the 20th mail says the cap is reached');
  await post(st, msg);
  check(st.mails.length === 1 && st.kept.length === 2, 'past the cap: kept, not mailed');

  // two requests at once: both read 19, only the one whose write lands first mails
  st = fake({ count: 19 });
  const both = await Promise.all([post(st, msg), post(st, msg)]);
  check(both.every((x) => x.statusCode === 200) && st.mails.length === 1 && st.count === 20 && st.kept.length === 2,
    'two at once at 19: one mail, the counter 20, both kept (the write is conditional)');

  st = fake({ countFails: true });
  await post(st, msg);
  check(st.mails.length === 0 && st.kept.length === 1, 'an unreadable counter mails nothing (fails closed)');

  st = fake();
  st.deps.send = async () => { throw Object.assign(new Error('x'), { name: 'MessageRejected' }); };
  r = await post(st, msg);
  check(r.statusCode === 200 && st.kept.length === 1, 'a mail that fails: the message kept, the page told it arrived');

  st = fake({ putFails: true });
  r = await post(st, msg);
  check(r.statusCode === 503 && st.mails.length === 0, 'nothing kept: no mail, the page is told');

  st = fake();
  r = await post(st, { ...msg, website: 'http://spam' });
  check(r.statusCode === 200 && st.kept.length === 0 && st.mails.length === 0, 'the hidden field: yes said, nothing kept');
  r = await post(st, { ...msg, message: '' });
  check(r.statusCode === 400 && st.kept.length === 0, 'no message: refused');
  r = await post(st, { ...msg, message: 'x'.repeat(4001) });
  check(r.statusCode === 400, 'a message too long: refused');
  r = await handle({ requestContext: { http: { method: 'GET' } } }, st.deps);
  check(r.statusCode === 405, 'only POST');

  console.log(failures ? `CONTACT CHECK FAILED (${failures})` : 'CONTACT CHECK PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
