// Every browser check, J at a time (`make checks`). The server is compiled once, at the
// beginning and always anew, into this run's own folder: every check of the run runs that
// one server (CHECK_SERVER, read by test/lib/app.js), and no later run finds it. A compile
// that fails fails the run. One log per check in out/checks/, beside them summary.txt.
//   node test/checks.js                        every check
// On GitHub (.github/workflows/build.yml) the same in several jobs:
//   node test/checks.js --build DIR            the compiled server alone, into DIR
//   node test/checks.js --server DIR --part 3/16   the third of sixteen parts, on that server
//                       --times FILE           split by the seconds an earlier run's summary gives (the same FILE in every part)
//   node test/checks.js --count DIR            the parts' summaries (DIR/**/*.txt): every check in one of them, once, none failed
const { spawn, execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const OUT = path.join(ROOT, 'out/checks'), SUMMARY = path.join(OUT, 'summary.txt');
const LIMIT = '600'; // seconds a check may take
// their pauses are measured against delays the check itself builds into the page (a fake answer after 1.5 s):
// lengthened alone (CHECK_SLOW, test/lib/app.js) they miss what they came to see
const PACED = ['editor', 'vocab-intake'];
// not here: they need no browser or measure — and each has its own command
const ELSEWHERE = { i18n: 'make test', 'no-addon-content': 'make test', mcp: 'make mcp', landing: 'make check-landing', 'scale40k-server': 'by hand: it measures' };

const every = () => fs.readdirSync(__dirname).filter((f) => f.endsWith('-check.js')).map((f) => f.replace(/-check\.js$/, '')).filter((n) => !ELSEWHERE[n]).sort();

// n parts of about equal length, nothing kept by hand: the longest check first, each to the part that has
// least so far. A check's seconds: `times`, an earlier run's summary; a check it does not know, by its size.
// What the split gets wrong costs time, never a check: `count` sees every one of them.
const split = (names, n, times = '') => {
  const took = Object.fromEntries([...times.matchAll(/^(?:OK|SKIP) +(\S+) +(\d+) s/gm)].map((m) => [m[1], +m[2]]));
  const s = Object.fromEntries(names.map((c) => [c, took[c] ?? 20 + fs.statSync(path.join(__dirname, `${c}-check.js`)).size / 400]));
  const parts = Array.from({ length: n }, () => ({ s: 0, names: [] }));
  for (const c of [...names].sort((a, b) => s[b] - s[a])) {
    const p = parts.reduce((a, b) => (b.s < a.s ? b : a));
    p.names.push(c); p.s += s[c];
  }
  return parts.map((p) => p.names);
};

const build = (dir) => {
  const cwd = path.join(ROOT, 'server');
  const classes = path.join(dir, 'classes'), lib = path.join(dir, 'lib');
  fs.mkdirSync(classes, { recursive: true }); fs.mkdirSync(lib);
  for (const j of execFileSync('clojure', ['-Spath'], { cwd }).toString().trim().split(':')) {
    if (j.endsWith('.jar')) fs.symlinkSync(path.resolve(cwd, j), path.join(lib, path.basename(j)));
  }
  // as the Dockerfile compiles it
  execFileSync('java', ['-cp', `${classes}:src:../src:${lib}/*`, `-Dclojure.compile.path=${classes}`,
    'clojure.main', '-e', "(compile 'loretile.server.main)"], { cwd, stdio: 'inherit' });
};

// interrupted, the run stops the checks it started (`timeout` passes the signal on)
const running = new Set();
process.on('exit', () => { for (const c of running) c.kill(); });
for (const s of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.once(s, () => process.exit(130));

// Red once is not yet red: the check runs again, and passes only when it is green TWICE then. It is named
// as unstable all the same, the log of its first run kept (<name>.first.log): look at it — a fault of the
// product that comes now and then looks like this.
const run = async (name, server) => {
  const first = await once(name, server);
  if (!first.startsWith('FAIL')) return first;
  const log = path.join(OUT, name + '.log');
  fs.copyFileSync(log, path.join(OUT, name + '.first.log'));
  for (let i = 0; i < 2; i++) { const l = await once(name, server); if (!l.startsWith('OK')) return `${first}; again: ${l.replace(/^\S+ +\S+ +/, '')}`; }
  return first.replace(/^FAIL (\S+ +\d+ s)  /, 'OK   $1  UNSTABLE, green twice after: ');
};

const once = (name, server) => new Promise((done) => {
  const t0 = Date.now();
  const log = path.join(OUT, name + '.log');
  const fd = fs.openSync(log, 'w');
  const c = spawn('timeout', [LIMIT, 'node', `test/${name}-check.js`], { cwd: ROOT, stdio: ['ignore', fd, fd], env: { ...process.env, CHECK_SERVER: server, ...(PACED.includes(name) && { CHECK_SLOW: '1' }) } });
  running.add(c);
  c.on('error', (e) => { console.error(e.message); process.exit(1); });
  c.on('exit', (code) => {
    running.delete(c); fs.closeSync(fd);
    // a check that left something out says so in a line of its own: «SKIP why»
    const said = fs.readFileSync(log, 'utf8');
    const [, why] = /^SKIP:? *(.*)/m.exec(said) || [];
    // its exit code alone is not believed: nothing said, or a FAIL said, is no pass
    const bad = code === 124 ? `stopped after ${LIMIT} s` : code !== 0 ? `exit ${code}` : !said.trim() ? 'it said nothing' : /^\s*FAIL\b/m.test(said) ? 'it says FAIL' : null;
    const how = bad ? 'FAIL' : why === undefined ? 'OK  ' : 'SKIP';
    done(`${how} ${name}  ${Math.round((Date.now() - t0) / 1000)} s${bad ? '  ' + bad : how === 'SKIP' ? '  ' + why : ''}`);
  });
});

// a summary's lines → how many of each, and the exit code
const total = (lines) => {
  const of = (how) => lines.filter((l) => l.startsWith(how)).map((l) => l.split(/ +/)[1]);
  const failed = of('FAIL'), skipped = of('SKIP'), unstable = lines.filter((l) => /^OK .* UNSTABLE/.test(l)).map((l) => l.split(/ +/)[1]);
  const names = (ns) => (ns.length ? ` (${ns.join(', ')})` : '');
  return [`${lines.length} checks: ${lines.length - failed.length - skipped.length} ran and passed${unstable.length ? `, ${unstable.length} of them unstable${names(unstable)}` : ''}, ${skipped.length} skipped${names(skipped)}, ${failed.length} failed${names(failed)}`, failed.length ? 1 : 0];
};

const count = (dir) => {
  const lines = fs.readdirSync(dir, { recursive: true }).filter((f) => f.endsWith('.txt'))
    .flatMap((f) => fs.readFileSync(path.join(dir, f), 'utf8').split('\n')).filter((l) => /^(OK|SKIP|FAIL) /.test(l)).sort();
  const seen = lines.map((l) => l.split(/ +/)[1]), all = every();
  const wrong = [...all.filter((n) => !seen.includes(n)).map((n) => `${n} is in no part`),
    // only what needs the private Flow code may be left out before a release
    ...lines.filter((l) => l.startsWith('SKIP') && !/\(FLOW_SRC\)$/.test(l)).map((l) => `${l.split(/ +/)[1]} was skipped`),
    ...seen.filter((n, i) => seen.indexOf(n) !== i).map((n) => `${n} is in two parts`), ...seen.filter((n) => !all.includes(n)).map((n) => `${n} is no check here`)];
  const [words, code] = total(lines);
  console.log([...lines, ...wrong.map((w) => 'WRONG ' + w), `${words}, of ${all.length} here`].join('\n'));
  return wrong.length ? 1 : code;
};

const checks = async (server, part, times) => {
  const [i, n] = part.split('/').map(Number);
  const names = [...(split(every(), n, times)[i - 1] || [])];
  if (!names.length) throw new Error(`no check in part ${part}`);
  fs.mkdirSync(OUT, { recursive: true });
  const lines = [];
  const say = (l) => { console.log(l); lines.push(l); fs.writeFileSync(SUMMARY, lines.join('\n') + '\n'); };
  const worker = async () => { while (names.length) say(await run(names.shift(), server)); };
  await Promise.all(Array.from({ length: +process.env.J || 8 }, worker));
  const [words, code] = total(lines);
  say(words);
  return code;
};

module.exports = { every, split, ELSEWHERE };
if (require.main === module) {
  const arg = (k) => { const i = process.argv.indexOf(k); return i < 0 ? null : process.argv[i + 1]; };
  (async () => {
    if (arg('--count')) return count(arg('--count'));
    if (arg('--build')) { build(path.resolve(arg('--build'))); return 0; }
    fs.rmSync(SUMMARY, { force: true }); // an older run's says nothing of this one
    let server = arg('--server') && path.resolve(arg('--server'));
    if (!server) {
      // the app is tested as it was built: not one older than its sources
      const js = path.join(ROOT, 'public/js/main.js'), src = path.join(ROOT, 'src');
      const newest = Math.max(...fs.readdirSync(src, { recursive: true }).map((f) => fs.statSync(path.join(src, f)).mtimeMs));
      if (!fs.existsSync(js) || fs.statSync(js).mtimeMs < newest) throw new Error('public/js/main.js is missing or older than src/: npx shadow-cljs compile app');
      server = path.join(require('./lib/tmp'), 'server');
      process.on('exit', () => fs.rmSync(server, { recursive: true, force: true })); // a failed run's folder stays, not its classes
      build(server);
    }
    const times = arg('--times');
    return checks(server, arg('--part') || '1/1', times && fs.existsSync(times) ? fs.readFileSync(times, 'utf8') : '');
  })().then((code) => process.exit(code), (e) => { console.error(e.message); process.exit(1); });
}
