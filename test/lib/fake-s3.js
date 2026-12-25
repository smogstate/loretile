// A FAKE S3 for the browser checks (never real AWS): it CHECKS every request's
// SigV4 — the server's Authorization header, or a browser's PRESIGNED query
// (its expiry too) — with the secret it is given; a signed
// x-amz-checksum-sha256 against the bytes (BadDigest otherwise); multipart
// create / part / complete (each part's ETag and checksum) / abort / list;
// CopyObject computing the full SHA-256; HEAD with the checksum; Range GETs;
// response-content-type / -disposition on a GET; and CORS for the app's origin.
// Path-style only: /<bucket>/<key>. Usage: const s3 = await fakeS3({ key, secret, region }).
const http = require('http');
const crypto = require('crypto');

const sha = (b) => crypto.createHash('sha256').update(b).digest();
const hex = (b) => sha(b).toString('hex');
const hmac = (k, s) => crypto.createHmac('sha256', k).update(s).digest();
const enc = (s) => encodeURIComponent(s).replace(/[!'()*]/g, (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase());

function signature({ method, path, query, headers, names, payload, region, service, secret, date }) {
  const cq = Object.keys(query).map((k) => enc(k) + '=' + enc(query[k])).sort().join('&');
  const creq = [method, path, cq, names.map((n) => n + ':' + String(headers[n] || '').trim() + '\n').join(''), names.join(';'), payload].join('\n');
  const scope = `${date.slice(0, 8)}/${region}/${service}/aws4_request`;
  const sts = ['AWS4-HMAC-SHA256', date, scope, hex(creq)].join('\n');
  let k = hmac('AWS4' + secret, date.slice(0, 8));
  for (const p of [region, service, 'aws4_request']) k = hmac(k, p);
  return hmac(k, sts).toString('hex');
}

function fakeS3({ key = 'test-key', secret = 'test-secret', region = 'eu-central-1' } = {}) {
  const objects = new Map();   // path → { body, checksum }
  const uploads = new Map();   // uploadId → { path, parts: Map(n → { body, checksum, etag }), at }
  const requests = [];
  const server = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      const body = Buffer.concat(chunks);
      const u = new URL(req.url, 'http://x');
      const path = u.pathname;
      const query = {};
      for (const [k, v] of u.searchParams) query[k] = v;
      const h = req.headers;
      const origin = h.origin;
      if (origin) {
        res.setHeader('Access-Control-Allow-Origin', origin);
        res.setHeader('Access-Control-Expose-Headers', 'ETag, x-amz-checksum-sha256');
      }
      if (req.method === 'OPTIONS') {
        res.setHeader('Access-Control-Allow-Methods', 'PUT, GET');
        res.setHeader('Access-Control-Allow-Headers', h['access-control-request-headers'] || '');
        requests.push({ method: 'OPTIONS', path });
        res.writeHead(200); return res.end();
      }
      const presigned = 'X-Amz-Signature' in query;
      let ak, scope, names, date, payload, sig;
      if (presigned) {
        [ak, ...scope] = String(query['X-Amz-Credential']).split('/');
        names = String(query['X-Amz-SignedHeaders']).split(';');
        date = query['X-Amz-Date']; payload = 'UNSIGNED-PAYLOAD'; sig = query['X-Amz-Signature'];
      } else {
        const m = /^AWS4-HMAC-SHA256 Credential=([^/]+)\/(\d{8})\/([^/]+)\/([^/]+)\/aws4_request, SignedHeaders=([^,]+), Signature=([0-9a-f]{64})$/.exec(h.authorization || '');
        if (m) { ak = m[1]; scope = [m[2], m[3], m[4]]; names = m[5].split(';'); date = h['x-amz-date']; payload = h['x-amz-content-sha256']; sig = m[6]; }
      }
      const q = { ...query }; delete q['X-Amz-Signature'];
      const expected = names && date && signature({ method: req.method, path: u.pathname.replace(/[^/]+/g, (s) => enc(decodeURIComponent(s))), query: q, headers: h, names, payload, region: scope[1], service: scope[2], secret, date });
      const at = date && Date.UTC(+date.slice(0, 4), +date.slice(4, 6) - 1, +date.slice(6, 8), +date.slice(9, 11), +date.slice(11, 13), +date.slice(13, 15));
      const fresh = !presigned || at + 1000 * Number(query['X-Amz-Expires']) > Date.now();
      const ok = sig && sig === expected && fresh && ak === key && scope[1] === region && scope[2] === 's3'
        && (presigned || payload === hex(body));
      const claimed = h['x-amz-checksum-sha256'];
      requests.push({ method: req.method, path, query: Object.keys(query), ok, presigned, signed: names, origin });
      const send = (st, text, headers = {}) => { res.writeHead(st, headers); res.end(text || undefined); };
      const xml = (s) => '<?xml version="1.0"?>' + s;
      if (!ok) return send(403, xml('<Error><Code>SignatureDoesNotMatch</Code></Error>'));
      if (req.method === 'POST' && 'uploads' in query) {
        const id = 'mp-' + crypto.randomUUID();
        uploads.set(id, { path, parts: new Map(), at: Date.now() });
        return send(200, xml(`<InitiateMultipartUploadResult><UploadId>${id}</UploadId></InitiateMultipartUploadResult>`));
      }
      if (req.method === 'GET' && 'uploads' in query) {
        const bucket = path.split('/')[1];
        const items = [...uploads].map(([id, m]) => [id, m, decodeURIComponent(m.path.slice(bucket.length + 2))])
          .filter(([, , k]) => k.startsWith(query.prefix || ''))
          .map(([id, m, k]) => `<Upload><Key>${k}</Key><UploadId>${id}</UploadId><Initiated>${new Date(m.at).toISOString()}</Initiated></Upload>`);
        return send(200, xml(`<ListMultipartUploadsResult>${items.join('')}</ListMultipartUploadsResult>`));
      }
      if (req.method === 'PUT' && query.uploadId) {
        const m = uploads.get(query.uploadId);
        if (!m) return send(404, xml('<Error><Code>NoSuchUpload</Code></Error>'));
        if (!claimed || !names.includes('x-amz-checksum-sha256')) return send(400, xml('<Error><Code>InvalidRequest</Code></Error>'));
        if (claimed !== sha(body).toString('base64')) return send(400, xml('<Error><Code>BadDigest</Code></Error>'));
        const etag = '"' + hex(body).slice(0, 32) + '"';
        m.parts.set(Number(query.partNumber), { body, checksum: claimed, etag });
        return send(200, '', { ETag: etag });
      }
      if (req.method === 'POST' && query.uploadId) {
        const m = uploads.get(query.uploadId);
        const listed = [...body.toString().matchAll(/<Part><PartNumber>(\d+)<\/PartNumber><ETag>([^<]*)<\/ETag><ChecksumSHA256>([^<]*)<\/ChecksumSHA256><\/Part>/g)]
          .map(([, n, e, c]) => [Number(n), e.replace(/&quot;/g, '"'), c]);
        if (!m || !listed.length || !listed.every(([n, e, c]) => m.parts.get(n) && m.parts.get(n).etag === e && m.parts.get(n).checksum === c))
          return send(200, xml('<Error><Code>InvalidPart</Code></Error>'));
        const whole = Buffer.concat(listed.map(([n]) => m.parts.get(n).body));
        const composite = sha(Buffer.concat(listed.map(([, , c]) => Buffer.from(c, 'base64')))).toString('base64') + '-' + listed.length;
        objects.set(m.path, { body: whole, checksum: composite });
        uploads.delete(query.uploadId);
        return send(200, xml('<CompleteMultipartUploadResult></CompleteMultipartUploadResult>'));
      }
      if (req.method === 'DELETE' && query.uploadId) { uploads.delete(query.uploadId); return send(204); }
      if (req.method === 'PUT' && h['x-amz-copy-source']) {
        const o = objects.get(h['x-amz-copy-source']);
        if (!o) return send(404, xml('<Error><Code>NoSuchKey</Code></Error>'));
        // S3: a copy onto itself must change something (here: the metadata, REPLACE)
        if (h['x-amz-copy-source'] === path && h['x-amz-metadata-directive'] !== 'REPLACE') return send(400, xml('<Error><Code>InvalidRequest</Code></Error>'));
        // S3: «With a copy command, the checksum of the object is a direct checksum of the full object»;
        // no algorithm named: the source's checksum copied (a multipart one stays composite)
        objects.set(path, { body: o.body, checksum: h['x-amz-checksum-algorithm'] === 'SHA256' ? sha(o.body).toString('base64') : o.checksum });
        return send(200, xml('<CopyObjectResult></CopyObjectResult>'));
      }
      if (req.method === 'PUT') {
        if (claimed && claimed !== sha(body).toString('base64')) return send(400, xml('<Error><Code>BadDigest</Code></Error>'));
        objects.set(path, { body, checksum: claimed || null });
        return send(200);
      }
      if (req.method === 'DELETE') { objects.delete(path); return send(204); }
      const o = objects.get(path);
      if (!o) return send(404);
      if (req.method === 'HEAD') {
        const hs = { 'Content-Length': o.body.length };
        if (o.checksum && h['x-amz-checksum-mode'] === 'ENABLED') hs['x-amz-checksum-sha256'] = o.checksum;
        res.writeHead(200, hs); return res.end();
      }
      const range = /bytes=(\d+)-(\d+)/.exec(h.range || '');
      if (range) return send(206, o.body.subarray(+range[1], +range[2] + 1));
      const hs = {};
      if (query['response-content-type']) hs['Content-Type'] = query['response-content-type'];
      if (query['response-content-disposition']) hs['Content-Disposition'] = query['response-content-disposition'];
      return send(200, o.body, hs);
    });
  });
  return new Promise((ok) => server.listen(0, () => ok({
    port: server.address().port, objects, uploads, requests, close: () => server.close(),
  })));
}

module.exports = { fakeS3 };
