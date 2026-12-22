// A local Anthropic Messages endpoint answered by the Claude Code CLI (`claude -p`),
// so the evals can run on a Claude subscription instead of an API key. Node built-ins only.
//
//   node test/evals/claude-proxy.js            # PORT=8765 CLAUDE_MODEL=sonnet CLAUDE_BIN=claude
//   config: {:llm {:shape :anthropic :url "http://127.0.0.1:8765/v1/messages" :model "sonnet"
//                  :native-tools false :timeout-ms 1800000}}
//
// Each call: the system prompt as the CLI's whole system prompt, the conversation
// flattened into stdin, no tools, no MCP servers, no settings, no session saved, in an
// EMPTY temporary directory. `tools` in a request are ignored (run with :native-tools false).
// One call at a time; CALL_TIMEOUT_S (300) each. A usage/rate limit answers 429 to this call
// and every later one (the run stops spending). CLAUDE_PROXY_DUMP=<dir> saves each
// request and reply there (for debugging failing runs; never in the repo).
const http = require('http');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawn } = require('child_process');

const PORT = +(process.env.PORT || 8765);
const MODEL = process.env.CLAUDE_MODEL || 'sonnet';
const BIN = process.env.CLAUDE_BIN || 'claude';
const TIMEOUT_MS = 1000 * +(process.env.CALL_TIMEOUT_S || 300);
const DUMP = process.env.CLAUDE_PROXY_DUMP;
const log = (...a) => console.log(new Date().toISOString(), ...a);

// a message's content as text: a string, or its blocks
const text = (c) => (typeof c === 'string' ? c : (c || []).map((b) =>
  b.type === 'text' ? b.text
  : b.type === 'tool_use' ? `[tool call ${b.name}] ${JSON.stringify(b.input)}`
  : b.type === 'tool_result' ? `[tool result] ${typeof b.content === 'string' ? b.content : JSON.stringify(b.content)}`
  : '').join('\n'));
// one user message goes as it is; a conversation keeps its turns in order, roles marked
const flatten = (messages) => (messages.length === 1 && messages[0].role === 'user' ? text(messages[0].content)
  : messages.map((m) => `[${m.role === 'assistant' ? 'Assistant' : 'User'}]\n${text(m.content)}`).join('\n\n')
    + (messages.at(-1)?.role === 'assistant' ? '\n\n[Continue the assistant\'s last turn.]' : ''));

function claude(system, prompt) {
  return new Promise((ok, no) => {
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'claude-proxy-'));
    const cwd = path.join(tmp, 'cwd'); fs.mkdirSync(cwd);          // empty: nothing to read
    const sys = path.join(tmp, 'system.txt'); fs.writeFileSync(sys, system || ' ');
    const p = spawn(BIN, ['-p', '--output-format', 'json', '--model', MODEL, '--system-prompt-file', sys,
      '--tools', '', '--strict-mcp-config', '--mcp-config', '{"mcpServers":{}}', '--setting-sources', '',
      '--disable-slash-commands', '--no-session-persistence', '--no-chrome'], { cwd, stdio: ['pipe', 'pipe', 'pipe'] });
    let out = '', err = '';
    const timer = setTimeout(() => { p.kill('SIGKILL'); no(new Error(`timeout after ${TIMEOUT_MS / 1000}s`)); }, TIMEOUT_MS);
    p.stdout.on('data', (d) => { out += d; });
    p.stderr.on('data', (d) => { err += d; });
    p.on('error', (e) => { clearTimeout(timer); no(e); });
    p.on('close', (code) => {
      clearTimeout(timer);
      fs.rmSync(tmp, { recursive: true, force: true });
      let j; try { j = JSON.parse(out); } catch (_) { return no(new Error(`exit ${code}: ${(err || out).slice(0, 200)}`)); }
      if (j.is_error || j.subtype !== 'success') {
        const e = new Error(String(j.result || j.subtype || 'error').slice(0, 200));
        e.limit = /limit|quota|rate/i.test(e.message) || j.api_error_status === 429;
        return no(e);
      }
      ok(j);
    });
    p.stdin.end(prompt);
  });
}

let queue = Promise.resolve(), limited = null, n = 0;
const send = (res, status, body) => { res.writeHead(status, { 'content-type': 'application/json' }); res.end(JSON.stringify(body)); };
const error = (res, status, message) => send(res, status, { type: 'error', error: { type: 'api_error', message } });

http.createServer((req, res) => {
  if (req.method !== 'POST') return error(res, 405, 'POST an Anthropic Messages request');
  const chunks = [];
  req.on('data', (c) => chunks.push(c));
  req.on('end', () => {
    let body; try { body = JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch (_) { return error(res, 400, 'not JSON'); }
    const system = Array.isArray(body.system) ? text(body.system) : body.system || '';
    const prompt = flatten(body.messages || []);
    const id = ++n;
    queue = queue.then(async () => {
      if (limited) return error(res, 429, 'subscription limit: ' + limited);
      const t0 = Date.now();
      try {
        const j = await claude(system, prompt);
        const u = j.usage || {};
        const input = (u.input_tokens || 0) + (u.cache_creation_input_tokens || 0) + (u.cache_read_input_tokens || 0)
          || Math.ceil((system.length + prompt.length) / 4);
        const output = u.output_tokens || Math.ceil(j.result.length / 4);
        log(`call ${id}: ok in ${Date.now() - t0} ms, ${system.length}+${prompt.length} chars in, ${j.result.length} out, ${input}/${output} tokens`);
        if (DUMP) fs.writeFileSync(path.join(DUMP, `${String(id).padStart(4, '0')}.json`), JSON.stringify({ system, prompt, reply: j.result }, null, 1));
        send(res, 200, { id: 'msg_proxy_' + id, type: 'message', role: 'assistant', model: MODEL,
          content: [{ type: 'text', text: j.result }], stop_reason: j.stop_reason === 'max_tokens' ? 'max_tokens' : 'end_turn',
          usage: { input_tokens: input, output_tokens: output } });
      } catch (e) {
        if (e.limit) limited = e.message;
        log(`call ${id}: FAILED in ${Date.now() - t0} ms${e.limit ? ' (LIMIT — every later call refused)' : ''}: ${e.message.slice(0, 120)}`);
        error(res, e.limit ? 429 : 502, e.message);
      }
    });
  });
}).listen(PORT, '127.0.0.1', () => log(`claude proxy on http://127.0.0.1:${PORT}/v1/messages, model ${MODEL}`));
