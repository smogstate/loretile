// The tests' own temporary folder: .tmp/<name>-<pid> in the main checkout, one per
// run, for this process and the servers, JVMs and browsers it starts. Not /tmp: that
// is memory on many machines, and nothing empties it. A run that succeeds removes its
// folder; a failed or killed one's stays a day to be looked at, then the next run
// removes it. All worktrees share the one .tmp.
//   require('./lib/tmp');                 in a check (test/lib/app.js does it)
//   node test/lib/tmp.js <command> …      around any other command (make test-server, repl)
const { spawn, execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const DAY = 24 * 3600 * 1000;
const ROOT = path.resolve(__dirname, '../..');
const wrapped = require.main === module ? process.argv.slice(2) : null;

// a worktree's .git directory is the main checkout's; no git: this folder
const checkout = () => {
  try {
    const git = execFileSync('git', ['rev-parse', '--path-format=absolute', '--git-common-dir'],
      { cwd: ROOT, stdio: ['ignore', 'pipe', 'ignore'] }).toString().trim();
    return path.basename(git) === '.git' ? path.dirname(git) : ROOT;
  } catch (_) { return ROOT; }
};
const remove = (d) => { try { fs.rmSync(d, { recursive: true, force: true }); } catch (_) {} };
const alive = (pid) => { try { process.kill(pid, 0); return true; } catch (e) { return e.code === 'EPERM'; } };

const all = path.join(checkout(), '.tmp');
const name = path.basename((wrapped ? wrapped[0] : process.argv[1]) || 'node', '.js').replace(/-check$/, '');
// short: a browser's socket lies in it, and a socket's path has room for 108 characters
const dir = path.join(all, `${name.slice(0, 20)}-${process.pid}`);
remove(dir); // an older run's that had the same process id
fs.mkdirSync(dir, { recursive: true });

for (const e of fs.readdirSync(all)) {
  const [, pid] = /-(\d+)$/.exec(e) || [];
  const d = path.join(all, e);
  try { if (pid && !alive(+pid) && Date.now() - fs.statSync(d).mtimeMs > DAY) remove(d); } catch (_) {}
}
process.on('exit', (code) => { if (code === 0) remove(dir); });

process.env.TMPDIR = dir;
// the last -D wins; quoted for a path with blanks
process.env.JAVA_TOOL_OPTIONS = `${process.env.JAVA_TOOL_OPTIONS || ''} "-Djava.io.tmpdir=${dir}"`.trim();

if (wrapped) {
  const c = spawn(wrapped[0], wrapped.slice(1), { stdio: 'inherit' });
  for (const s of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.on(s, () => c.kill(s));
  c.on('error', (e) => { console.error(e.message); process.exit(127); });
  c.on('exit', (code) => process.exit(code === null ? 1 : code));
} else {
  // a check's `clojure` never reads this user's own ~/.clojure
  process.env.CLJ_CONFIG = path.join(dir, 'clj');
  fs.mkdirSync(process.env.CLJ_CONFIG);
}
module.exports = dir;
