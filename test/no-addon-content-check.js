// The core ships only general content (CLAUDE.md, the packs rule): an add-on
// carries its own packs, demos and courses (server/…/packages.clj). This fails
// when Flow's content creeps back into the repository — its builders, its
// shipped logs, or any shipped log naming the Flow pack (a log including it,
// or the pack itself). Code that merely knows about add-ons is fine.
// Usage: node test/no-addon-content-check.js (in `make test`)
const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const root = path.join(__dirname, '..');
const files = execFileSync('git', ['ls-files', '--cached', '--others', '--exclude-standard'], { cwd: root, encoding: 'utf8' })
  .split('\n').filter((f) => f && fs.existsSync(path.join(root, f)));
const bad = [];
for (const f of files) {
  const base = path.basename(f);
  if (/^build_(pack_flow|lending|flow_guide)\.py$/.test(base) || /^(pack-flow|lending|flow-guide)[^/]*\.edn$/.test(base)) {
    bad.push(f + ': a Flow builder or shipped log');
    continue;
  }
  // a shipped log: one EDN event a line (kg/…, test fixtures)
  if (/\.edn$/.test(base) && fs.existsSync(path.join(root, f))) {
    const text = fs.readFileSync(path.join(root, f), 'utf8');
    if (/:ev\/type :change/.test(text) && /"urn:loretile:pack:flow[":]/.test(text)) bad.push(f + ': a shipped log naming the Flow pack');
  }
}
if (bad.length) {
  console.error('Flow content in the core (it belongs to the add-on, loretile-flow packs/):\n  ' + bad.join('\n  '));
  process.exit(1);
}
console.log('no add-on content: ok (' + files.length + ' files)');
