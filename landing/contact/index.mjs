// The landing's contact form → one mail to Denis per message, HARD-CAPPED per
// day (kintale's beta-request mailer, functions/mail-notify, on AWS).
//
// A Lambda function URL with no auth: ANYONE can call it at any rate, so the
// safeguards live here, not in the page:
//   1. every message is KEPT first (msgs/<day>/<uuid>.json in a private
//      bucket) — the cap never loses one, it only stops the mails;
//   2. the DAILY CAP: at most MAX_PER_DAY mails; the one that reaches it
//      says so, then silence until tomorrow — the inbox's worst day is 20;
//   3. the cap fails CLOSED: only "no counter yet" reads as zero, any
//      other failure sends nothing; a counter that cannot be written stops too;
//   4. the recipient is FIXED here — the address a person types goes only
//      into Reply-To, so nobody can mail a third party through us;
//   5. the counter never races: it is written only IF it is still what was read
//      (S3's conditional write, If-Match its ETag — or If-None-Match for the
//      day's first), else read again; a request that keeps losing mails nothing
//      (its message is kept). Reserved concurrency was the first idea — a new
//      account has none to reserve (setup.sh tries it, 2026-12-20);
//   6. contents are never logged.
// `handle(event, deps)` takes its storage and mail as `deps` so
// test/contact-check.js runs it without AWS.

const TO = 'denis@muraviev.me';
const FROM = 'Loretile <contact@loretile.com>';
const MAX_PER_DAY = 20;
const LIMITS = { name: 100, contact: 200, message: 4000 };

const today = () => new Date().toISOString().slice(0, 10);
const reply = (status, body) => ({ statusCode: status, headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });

// The fields as a person sent them, checked: {name contact message locale} or a reason.
export function readForm(raw) {
  let f;
  try { f = JSON.parse(raw || ''); } catch { return { bad: 'not json' }; }
  if (!f || typeof f !== 'object') return { bad: 'not an object' };
  if (f.website) return { trap: true };                       // the hidden field: a bot filled it
  const s = (k) => (typeof f[k] === 'string' ? f[k].trim() : '');
  const out = { name: s('name'), contact: s('contact'), message: s('message'), locale: s('locale').slice(0, 5) };
  if (!out.message) return { bad: 'message' };
  if (!out.contact) return { bad: 'contact' };
  for (const k of Object.keys(LIMITS)) if (out[k].length > LIMITS[k]) return { bad: k };
  return { form: out };
}

// A Reply-To only when the contact is one plain address (no header injection).
const replyTo = (c) => (/^[^\s@<>,;"]+@[^\s@<>,;"]+\.[^\s@<>,;"]+$/.test(c) ? [c] : undefined);

export async function handle(event, deps) {
  if ((event.requestContext?.http?.method || 'POST') !== 'POST') return reply(405, { ok: false });
  const raw = event.isBase64Encoded ? Buffer.from(event.body || '', 'base64').toString('utf8') : event.body;
  if ((raw || '').length > 20000) return reply(413, { ok: false });
  const { form, bad, trap } = readForm(raw);
  if (trap) return reply(200, { ok: true });                 // said yes, kept nothing
  if (bad) return reply(400, { ok: false, field: bad });

  const day = today();
  const at = new Date().toISOString();
  // (1) kept first: the cap below only decides whether a mail goes out
  if (!(await deps.put(`msgs/${day}/${deps.uuid()}.json`, JSON.stringify({ ...form, at })))) return reply(503, { ok: false });

  // (2) (3) (5) the cap, fail-closed, the counter written only if it is still what was read
  let n = null;
  for (let tries = 0; tries < 5; tries++) {
    const c = await deps.count(day);
    if (c === null || c.n >= MAX_PER_DAY) return reply(200, { ok: true });
    const w = await deps.setCount(day, c.n + 1, c.etag);
    if (w === 'ok') { n = c.n; break; }
    if (w !== 'conflict') return reply(200, { ok: true });
  }
  if (n === null) return reply(200, { ok: true });
  const last = n + 1 === MAX_PER_DAY;
  const subject = `Loretile: ${form.name || form.contact}`.slice(0, 120);
  const text = [`From: ${form.name}`, `Contact: ${form.contact}`, `Language: ${form.locale}`, `At: ${at}`, '', form.message,
    ...(last ? ['', `— ${MAX_PER_DAY} mails today: the rest of today's messages are kept in the bucket, not mailed.`] : [])].join('\n');
  // the message is kept: a mail that fails is said in the log (its kind, never its content), not to the page
  try { await deps.send({ to: TO, from: FROM, replyTo: replyTo(form.contact), subject, text }); }
  catch (e) { console.error('mail not sent:', e && e.name); }
  return reply(200, { ok: true });
}

// --- the real storage and mail (the Lambda runtime's own SDK) -------------------------

let real;
async function awsDeps() {
  if (real) return real;
  const { S3Client, GetObjectCommand, PutObjectCommand } = await import('@aws-sdk/client-s3');
  const { SESv2Client, SendEmailCommand } = await import('@aws-sdk/client-sesv2');
  const { randomUUID } = await import('node:crypto');
  const s3 = new S3Client({}), ses = new SESv2Client({});
  const Bucket = process.env.BUCKET;
  const put = async (Key, Body) => {
    try { await s3.send(new PutObjectCommand({ Bucket, Key, Body, ContentType: 'application/json' })); return true; } catch { return false; }
  };
  real = {
    uuid: randomUUID,
    put,
    // {n etag}: the day's mails so far and the version read; null when it cannot be read
    count: async (day) => {
      try {
        const r = await s3.send(new GetObjectCommand({ Bucket, Key: `mail-quota/${day}.txt` }));
        return { n: parseInt(await r.Body.transformToString(), 10) || 0, etag: r.ETag };
      } catch (e) { return e.name === 'NoSuchKey' ? { n: 0, etag: null } : null; }
    },
    // 'ok' | 'conflict' (another request wrote it first) | 'error'
    setCount: async (day, n, etag) => {
      try {
        await s3.send(new PutObjectCommand({ Bucket, Key: `mail-quota/${day}.txt`, Body: String(n),
                                             ...(etag ? { IfMatch: etag } : { IfNoneMatch: '*' }) }));
        return 'ok';
      } catch (e) {
        const status = e.$metadata && e.$metadata.httpStatusCode;
        return status === 412 || status === 409 ? 'conflict' : 'error';
      }
    },
    send: ({ to, from, replyTo, subject, text }) => ses.send(new SendEmailCommand({
      FromEmailAddress: from, Destination: { ToAddresses: [to] }, ReplyToAddresses: replyTo,
      Content: { Simple: { Subject: { Data: subject, Charset: 'UTF-8' }, Body: { Text: { Data: text, Charset: 'UTF-8' } } } },
    })),
  };
  return real;
}

export const handler = async (event) => handle(event, await awsDeps());
