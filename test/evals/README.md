# Evals: ontology extraction with a real model

What a REAL AI model, through the app's whole pipeline, makes of a document. The checks (`make checks`) fake the model; these do not. They spend tokens, so they are not part of `make test` or `make checks`.

## Running

```sh
npx shadow-cljs compile app                 # a DEV build of public/ (once, or after a change)
make evals CONFIG=~/loretile/config.edn     # a server config whose [:llm …] names a real gateway
make evals CONFIG=… N=1 CASES=cew DOORS=file,words
make evals CONFIG=… COMPARE=out/evals/<earlier>.json
N=1 node test/evals/run.js --fake           # the runner itself, with canned replies: a smoke test, not a measurement
```

**Through a Claude subscription** (no API key): `claude-proxy.js` answers Anthropic Messages requests with the Claude Code CLI (`claude -p`), one call at a time, each in an empty temporary directory with no tools, MCP servers, settings or saved session. Start it with `node test/evals/claude-proxy.js` (`PORT` 8765, `CLAUDE_MODEL` sonnet, `CLAUDE_BIN`, `CALL_TIMEOUT_S` 300; `CLAUDE_PROXY_DUMP=<dir>` saves each request and reply there, so keep that dir out of the repo). Then point a config outside the repo at it:

```edn
{:llm {:shape :anthropic :url "http://127.0.0.1:8765/v1/messages" :model "sonnet"
       :native-tools false :timeout-ms 1800000 :max-output 16000}}
```

The CLI takes no tools from the request, so `:native-tools false` makes the app ask in the reply's text. The long `:timeout-ms` covers calls waiting in the proxy's queue. The CLI ignores `max_tokens`, so a reply is never cut. Once the subscription reports a usage or rate limit, the proxy answers 429 to that call and to every later one, and the run ends without spending more.

Only the config's `[:llm …]` section is used. The server runs on a free port over a fresh SQLite file (`test/lib/app.js`), so the config's graphs, sign-in and vault are never touched. The gateway can also come from the environment (`LLM_URL`, `LLM_TOKEN`, …), as for the server. With no gateway the runner says so and exits 2: it never falls back to the fake. The app's daily token budget is raised for the run.

`N` runs (default 3) per case × door. Each run is a fresh browser context in English, with «Accept everything it proposes» on:

| door | what it does |
|---|---|
| `file` (a) | no graph open; the document dropped in the assistant; the file card's «Extract an ontology from it» |
| `drop` (b) | an empty «Ontology only» graph; the document dropped into it («Add its types to this ontology») |
| `words` (c) | `/ontology <title>` with the document's text on the lines after it (cut at `WORDS_CHARS`, 12 000). This door has no «Accept everything», so the runner taps «Accept all» and then each card left, skipping cards the model is unsure about and refused ones. That is a little more permissive than «Accept everything», which also holds back a type whose field needs an unsure value format |

A run that crashes (a click that misses, a browser that dies) is tried once more, in a new browser if needed, and then left out; the others go on. A run waits until the reading is done (not busy, no progress for 3 s; at most `RUN_TIMEOUT_S`, 1 200 s). Then the RESULTING ONTOLOGY GRAPH is read from the server (`POST api/graph/rows`) and scored.

## The scores

Names are matched case-blind, without separators, a plural «s» dropped, synonyms allowed (`score.js`, `norm`). No model judges.

| score | meaning |
|---|---|
| `types` | share of the expected types found, by id or title |
| `rels` | share of the expected relations found: a relation of the graph between the two types in either direction, an end matching as the type or an interface it implements. An expected type's node is its best-declared match, the one with the most fields and `implements`, so a relation on a bare duplicate does not count |
| `rels·rev` | the same, AFTER REVIEW: found in the graph or among the relation cards left pending or held for a person (see below) |
| `ends` | share of the graph's relations whose both ends are declared: an interface, a type with fields or `implements`, or an expected type's node. `-` when there are no relations |
| `bare` | types with no fields and no `implements` that are not an expected type's node |
| `dups` | extra declarations sharing a normalised name with another |
| `fields` | share of the expected fields found on the type or an interface it implements |
| `fields` · review, `types` · review | `fieldRecallReview`, `typeRecallReview`: in the JSON and the summary, not the table |
| `refused` / `held` | type and relation cards left: refused by the guard (the reason is in the JSON), or held back (the model unsure, a possible duplicate, waiting for a type) |
| `tokens` / `secs` / `calls` | the app's own budget counter in the page, wall time, `api/llm` requests |

**Auto against after review.** «Accept everything» holds back what the model is unsure about, an inference, a possible duplicate, and a card that waits on an unsure type. That is wanted: a doubtful item goes to a person. So the auto scores (`types`, `rels`, `fields`) read only the graph the run left, and the after-review scores (`typeRecallReview`, `relationRecallReview`, `fieldRecallReview`) read the graph together with the type and relation cards still pending or held at the end of the run (from `loretile.chat/cards`, saved under `details.pending` with each one's reason; refused cards never count). A pending type card declares its type, its fields joined onto a node of the same id. A held relation counts only when its ends stand for the expected types, matched the same way as in the graph. `ends` and `bare` stay on the graph alone.

The table shows mean/worst for each case × door. Worst is the least share, or the most of a count. Thresholds are checked on the mean. The defaults are `relationRecallReview ≥ 0.8`, `endsDeclared = 1.0` and `bare = 0`. The auto `relationRecall` is reported with no threshold unless a case gives one. A case can change them or add more (`relationRecall`, `typeRecall`, `typeRecallReview`, `fieldRecallReview`, `fieldRecall`, `duplicates`, `refused`, `held`) under `"thresholds"`. The exit code is 1 when a threshold fails, and 2 on a setup error.

Results go to `out/evals/<timestamp>.json`: the model's name, every run's metrics and details (missing types, relations and fields, bare types, duplicates, each refused card with its reason, each held card, the last messages), and the summary that `COMPARE` reads (a score an older file lacks shows as `-`).

## Adding a case

A JSON file in `cases/`. Put the document in `docs/` (or use a fixture), and add canned replies for `--fake` in `fake/`, as an array of model replies.

```json
{ "title": "…", "doc": "test/evals/docs/x.md", "fake": "test/evals/fake/x.json",
  "types": [{ "name": "Order", "synonyms": ["Purchase"], "fields": [["order number", "number", "id"], "order date"] }],
  "relations": [{ "from": "Customer", "to": "Order" }, { "from": "Order", "to": "Product", "verb": ["contains"] }],
  "thresholds": { "relationRecall": 0.8 } }
```

Write the expectations from the document text, never from what a model happened to produce. Expect only what the document states: a type it describes, a link it states, and a field it says a type must have or is identified by. A field is a string or a list of synonyms. Things the document merely allows are not expected, and not penalised either.

`node test/evals/score-test.js` (in `make test`) proves the scorer on synthetic graphs. That includes the case from before 010f58c, relations on bare duplicate types, which must score low.
