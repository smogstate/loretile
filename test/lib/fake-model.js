// The model, faked in the page: `await page.evaluateOnNewDocument(fakeModel)`
// gives a check's api/llm fake `window.__llm`, which answers a scripted reply in
// the shape the app asked in — Anthropic's or OpenAI's — and, where the call
// offers native tools, a scripted {tools: [{name, args} …]} as native tool
// calls (tool_use blocks / tool_calls). Anything else is the reply's text.
function fakeModel() {
  let n = 0;
  const openai = (body) => Array.isArray(body.messages) && body.messages[0] && body.messages[0].role === 'system';
  const text = (c) => (typeof c === 'string' ? c : (c || []).map((b) => (b.type === 'text' ? b.text
    : b.type === 'tool_result' ? (typeof b.content === 'string' ? b.content : (b.content || []).map((x) => x.text).join('\n')) : '')).join('\n'));
  window.__llm = {
    system: (body) => (openai(body) ? body.messages[0].content : body.system),
    // what the model was handed after the system: the user's turns and the tools' results
    flat: (body) => body.messages.filter((m) => m.role !== 'system' && m.role !== 'assistant').map((m) => text(m.content)).join('\n\n'),
    // the tools offered as native calls, by name
    tools: (body) => (body.tools || []).map((t) => t.name || (t.function && t.function.name)),
    respond(body, reply, usage) {
      const calls = reply && typeof reply === 'object' && Array.isArray(reply.tools) && reply.tools.length && body.tools ? reply.tools : null;
      const t = typeof reply === 'string' ? reply : JSON.stringify(reply);
      const json = openai(body)
        ? { choices: [{ message: calls
          ? { role: 'assistant', content: null, tool_calls: calls.map((c) => ({ id: 'call_' + (++n), type: 'function', function: { name: c.name, arguments: JSON.stringify(c.args || {}) } })) }
          : { role: 'assistant', content: t } }], usage }
        : { content: calls ? calls.map((c) => ({ type: 'tool_use', id: 'toolu_' + (++n), name: c.name, input: c.args || {} })) : [{ type: 'text', text: t }], usage };
      return Promise.resolve(new Response(JSON.stringify(json), { status: 200 }));
    },
  };
}
module.exports = { fakeModel };
