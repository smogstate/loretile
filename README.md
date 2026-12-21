# Loretile

**A self-hosted knowledge-graph tool: you define the ontology, people and an AI
assistant fill the graph, and every change is checked against the ontology.**

Loretile keeps a graph of typed nodes and typed relations on your own server.
The ontology is a graph you edit like any other. Documents, other systems and
an AI assistant feed it, and nothing is stored that the ontology does not allow.
It is built for big graphs too, and measured with up to a million topics.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/smogstate/loretile/master/docs/img/hero-map-dark.png">
  <img src="https://raw.githubusercontent.com/smogstate/loretile/master/docs/img/hero-map.png" alt="A platform's services, data stores, queues, teams and releases on the map, linked by calls, reads, writes, ownership and releases">
</picture>

Website: [loretile.com](https://loretile.com) · run it yourself: [Quick start](#quick-start)

## Key features

- **[Your ontology, as a graph](#ontologies)**: types, relations, typed fields and link rules, with an ontology check that says which design principle a mistake breaks.
- **[Every change judged](#graphs)**: one event per change, checked by schema and guard before it is stored. Refusals come in words. Undo, and the graph as it stood at any time.
- **[Big graphs you can navigate](#big-graphs)**: universe → galaxies → star systems. The browser holds a window, the server holds everything in SQLite.
- **[Views](#views)**: show only this, neighbours, paths, cycles, find by words and meaning. Saved on the server, shared by link, built by talking.
- **[An assistant that works on the graph](#the-assistant)**: reads documents into proposal cards you accept, and answers from the graph with the same tools agents use.
- **[Built for other systems](#for-other-systems)**: an MCP server, a JSON patch API with a change feed, dry-run validation, and a versioned JSON Schema.
- **[Guard rails for LLMs](#guard-rails-for-llms)**: the model proposes, people accept, the graph's rules decide.
- **[Self-hosted](#quick-start)**: one container, one SQLite file, open source (AGPL-3.0).

## Ontologies

An ontology is itself a graph: each type is a node, each relation an edge
between two types. You edit it on the map, by talking to the assistant, or
through the API. Data graphs take a copy of it, and every write to them is
checked against that copy.

![A type's declared fields in the ontology graph: each field's value type, whether it is required, its allowed values and labels](docs/img/ontology-type.png)

- **Typed fields.** Value types (`text`, `integer`, `number`, `boolean`,
  `date-time`, `list`, `map`, or your own, such as a version number with a
  pattern). Interfaces that several types implement. Enums with a label per
  value and language. Identity keys that are unique per type. Required
  fields, limits, patterns, examples and descriptions.
- **Relation rules.** Which types a relation joins (domain and range),
  fields on its edges, and how many links a node must or may have
  (`min` / `max`). A write past `max` is refused. A node below `min` is shown
  as a gap.
- **An ontology check that explains.** Two owners of one field name, a loosened
  rule, a label for an enum value that does not exist: each problem is named,
  with the design principle it breaks and how to fix it.
- **Competency questions.** Write down what the graph must answer. The
  unanswered nodes are computed from the graph, never guessed by a model.
- **Build it by talking.** The assistant interviews you about the domain and
  proposes the ontology and its competency questions as cards.
- **Import Turtle** from the ontology editor you already use, and export a
  graph as RDF (Turtle).

A typed node's popup is a form built from its type: a choice of labelled
values for an enum, checkboxes for a list of them, number fields with their
limits. The ⓘ next to a field says its rules in words.

![A service's popup: language, on-call rota, regions as checkboxes, replicas and an availability target, with the target's rules shown in a tooltip](docs/img/typed-node.png)

## Graphs

A graph is a property graph: nodes with a type, a title, a description and
free properties; edges with a relation and their own properties. The truth is
the log of changes. What you see is computed from it.

- **One event per change.** An edit in the app, a card the assistant
  proposed, a patch from another system, an MCP write: each is one `change`
  event, checked against the schema and the graph's rules (types, fields,
  domain and range, link limits, unique identities, no cycles on acyclic
  relations) before it is stored. A refusal says what broke, in words.
- **Undo and redo.** An undo is a new change that reverses the last one;
  nothing is erased. Ctrl+Z and Ctrl+Shift+Z.
- **The graph as it stood.** Every change has two clocks: when it was made
  and when this graph took it in. Turn the clock on the map back and see the
  graph at any moment.
- **Who changed what.** Every change carries its author: a person's name, an
  API client's name, or `mcp`.

### Views

What the map shows is a recipe of steps: **show only this**, **add
neighbours**, **path to…**, **cycles**, **find** (by words and by meaning),
**select** by type and field, **hide**. Start one from a node's menu, or ask
the assistant: «how does the checkout reach notifications?». Save a view on
the server, pin it for everyone, and share it by link. Opening a view replays
its steps on the graph as it is today.

![Asked «How does the checkout reach notifications?», the assistant puts a path view on the map: two chains of calls, laid out left to right, and names them in its answer](docs/img/view-by-talking.png)

### Big graphs

Past 500 topics the map has three levels:

- **Universe**: the graph's galaxies, groups of densely linked topics found
  by community detection (Louvain), as discs sized by their topics, with the
  bridges between them.
- **Galaxy**: one galaxy's most connected topics, and its neighbouring
  galaxies as discs around its rim.
- **Star system**: a topic and its neighbourhood, where you read and edit.

Zoom out to go up a level, tap a disc or a star to go down.

![The universe of a graph of 3 600 components: 29 galaxies as discs sized by their topics, the bridges between them, and «you are here»](docs/img/universe.png)

![One galaxy: its most connected topics inside a rim, the neighbouring galaxies as discs around it with the number of links to each](docs/img/galaxy.png)

The browser holds a window of at most 2 000 topics around where you are; the
server keeps every graph in one SQLite file (an append-only event store and a
projection with full-text search and vectors) and answers windows, paths,
searches and galaxies in SQL. Measured on generated graphs on one 16-core
machine with 30 GB of RAM, December 2026:

| | 100 000 topics | 1 000 000 topics |
|---|---|---|
| an edit, checked and stored | 21–31 ms | 14–64 ms |
| a patch of 10 000 nodes | 3.4 s | 3.0 s |
| word search | 4–74 ms | 5–624 ms |
| shortest path between two topics | 7–29 ms | — |
| finding the galaxies (the algorithm alone) | 1.3 s | 11 s |
| the browser: open the graph · a popup · its JS heap | ≈ 10 s · ≈ 0.1 s · under 50 MB | — |

At a million topics, when last measured, the projection's first build took
about 22 minutes with an 8 GB peak, and a window about a minute; both are the
next things being worked on.

### The assistant

- **Documents into the graph.** Attach a PDF, a Word file, a web page,
  Markdown or text. The assistant proposes topics, the links between them and
  material as cards; nothing enters the graph until you accept a card. A long
  file is read in parts of 20 000 characters, up to 1 000 000 characters in
  all; before it starts, the assistant names the size, the parts and about
  how many tokens of today's limit it costs, and offers to read all of it or
  only the first 100 000 characters (or a PDF's pages from–to).
- **Views by talking.** «Find everything about deployment», «show its
  neighbours», «save this as Payments overview».
- **Reads the whole graph on the server**, with the same read tools MCP
  offers: search, open a node, list edges, find cycles, check the ontology,
  check the competency questions. Native tool calling where the model
  supports it.
- **Answers with small interactive views.** A list of the nodes found, a
  comparison, a short form for missing values, rendered in the chat from
  A2UI; a button there sends your choice back to the assistant, and nothing
  in it writes to the graph.
- **Slash commands and @-mentions.** `/find`, `/save`, `/view`, `/graph`,
  `/budget` run without a model call; `@` completes a topic by name.
- **Your model, behind your server.** Any chat-completions or messages
  endpoint. The server holds the token; the browser never sees a key. A daily
  token budget refuses a call before it is made.

### For other systems

- **MCP.** `POST /api/mcp` on the server (MCP over HTTP; read tools, and
  write tools when the operator enables them), or a read-only stdio server
  over a log file (`make mcp`).
- **Patch.** `POST /api/patch` writes nodes and edges in plain JSON, the
  graph named in the body, so a queue message is a whole request. One patch
  is one change: stored whole or refused whole. A resend with the same `id`
  is recognised.
- **Change feed.** `POST /api/changes {graph, since}` answers what changed,
  in the patch's own shape.
- **Validate first.** `POST /api/validate` runs the very check a write meets
  and answers every problem, storing nothing. `POST /api/schema` answers the
  ontology as one JSON Schema (draft 2020-12) with a version, for local
  validation with ajv or Python's jsonschema.

```sh
curl -X POST http://localhost:8080/api/validate -H 'content-type: application/json' -d '{
  "graph": "urn:acme:platform:prod", "type": "Service",
  "object": {"slug": "Billing API", "tier": "urgent", "replicas": 0}}'
```
```json
{"ok": false, "items": [{"ref": "object", "ok": false, "problems": [
  {"field": "replicas", "rule": "min", "value": 0, "message": "should be at least 1"},
  {"field": "slug", "rule": "pattern", "value": "Billing API", "message": "should match ^[a-z][a-z0-9-]{1,40}$"},
  {"field": "tier", "rule": "enum", "value": "urgent", "message": "should be either \"critical\", \"standard\" or \"experimental\""}]}]}
```

Until a token is configured these endpoints are open; with one, send it as
`Authorization: Bearer <token>`.

## Use cases

- **A living map of a platform.** Services, stores, queues, teams and
  releases in a typed graph, kept current by the systems that know them
  through the patch API, and read back through the change feed.
- **Documents into a graph you can ask.** Policies, runbooks and specs read
  by the assistant into typed, linked nodes, each grounded in the passage it
  came from, so an answer can cite its source and say when the source changed.
- **An ontology for a new domain.** Built by talking with the assistant,
  imported from Turtle, or written by hand, then held to its design
  principles by the ontology check.
- **A curated source for AI agents.** Agents read a graph over MCP: the
  vocabulary in words, typed fields, saved views, competency questions with
  their gaps.
- **A gate for incoming data.** Other systems check their JSON against the
  ontology before it lands, locally with the versioned schema or on the server
  with `/api/validate`.
- **Courses on the graph.** Learning is one profile among others: courses
  as targets in the graph, a per-learner mastery model, an AI tutor, and
  executed exercises (SQL in PGlite, Python in Pyodide, in a locked-down
  worker).

## Why ontology matters for LLMs

A model reads a graph one tool call at a time, so every answer has to carry
its own meaning. A declared ontology gives it that: each node has a type,
each relation a defined meaning and direction, and `describe-ontology` gives
the model the whole vocabulary in words before it reads a single node.

- **Precise values, not prose.** Typed fields make an answer exact: an enum
  value, a number within its limits, a unique key, instead of a sentence to
  interpret.
- **Known questions, computed gaps.** Competency questions say what the
  graph must answer; which nodes do not answer them yet is computed from the
  graph, not left to a model's opinion.
- **Quoted versus concluded.** A link the model inferred is marked
  «inferred». Each node keeps the sources it came from, and a node whose
  source has changed is marked stale, so a model can say what it quotes and
  what it concludes.
- **Descriptions and owners.** Types and relations carry one-sentence
  descriptions; nodes carry who added and changed them.
- **Counts, not answers.** In the learning profile, tools tell a model how
  many questions a topic has, never their stems, options or keys.

## Guard rails for LLMs

- **The model proposes, people accept.** What the assistant reads out of a
  document arrives as cards; only an accepted card writes to the graph.
- **Every write is judged.** A person's edit, an accepted card, a patch and
  an MCP write all become one change, checked by schema and guard (types,
  fields, domain and range, link limits, unique identities, cycles on acyclic
  relations) before it is stored. A refusal names what broke.
- **No free-form edges over a document.** Intake is two steps: topics first,
  then the engine proposes candidate pairs and the model only judges them.
- **The assistant never writes on its own.** Its tools on the server are
  read tools only, whatever the MCP settings say; whatever changes the graph
  is a card or an action a person confirms.
- **MCP writes are off by default.** The operator turns them on.
- **Spending fails closed.** A daily token budget refuses a call that would
  cross it, before the call is made.
- **No key in the browser.** The server holds the model's token.
- **Exercise verdicts in a locked-down worker.** Learners' code runs
  sandboxed, apart from the page.
- **Check before it lands.** Dry-run validation and a versioned JSON Schema
  let other systems and agents check their data first.
- **Attributed and reversible.** Every change has an author, and an edit is
  undone by a change that reverses it, never by erasing history.

## Quick start

### Docker

    docker run -p 8080:8080 -v loretile:/var/lib/loretile \
      -e LLM_URL=https://llm.example.com/v1/chat/completions \
      -e LLM_MODEL=your-model \
      -e LLM_TOKEN=sk-... \
      ghcr.io/smogstate/loretile:latest

Open http://localhost:8080/. The browser calls the server's `api/`, which
adds the token; users never see a key. `LLM_URL` is any chat-completions
endpoint; for a messages endpoint add `-e LLM_SHAPE=anthropic`. There is no
login: run it behind your auth proxy.

For more than a few settings, put them in one EDN file and point
`LORETILE_CONFIG` at it, as `file:///…` (mount it into the container). It
is re-read every 10 seconds. Every key in it can be overridden from the
environment: `[:llm :token-ttl-ms]` is `LLM_TOKEN_TTL_MS`. Graphs live in
one SQLite file (`GRAPHS_URL=sqlite:///var/lib/loretile/loretile.sqlite3`;
mount a volume there). All settings, including a token provider function,
are in [server/config.example.edn](server/config.example.edn); installation
and every setting, explained: [docs/installation.md](docs/installation.md).

    docker run -p 8080:8080 -v loretile:/var/lib/loretile \
      -v /etc/loretile:/etc/loretile:ro \
      -e LORETILE_CONFIG=file:///etc/loretile/config.edn \
      ghcr.io/smogstate/loretile:latest

## Build

Needs Node 26 and Java 25 (shadow-cljs and the server).

    make dev                      # rebuild the app as you edit (shadow-cljs watch) …
    make server CONFIG=file:///…  # … and, in a second terminal, serve it behind its server
    make test                     # unit tests + codebase-graph check
    make test-server              # the server's tests
    make checks                   # every browser check (each starts a server)
    make docker                   # the Docker image

Installing, configuring and every API in detail: [docs/installation.md](docs/installation.md).

## Licence

Copyright © 2026 Denis Muraviev. Licensed under the GNU Affero General Public
License v3.0 or later — see [LICENSE](LICENSE). Third-party files are listed
in [THIRD_PARTY.md](THIRD_PARTY.md).

A **commercial licence** is also available, for using Loretile without the
AGPL's obligations (in a closed product, as a modified service, or where
AGPL software isn't allowed): see [LICENSING.md](LICENSING.md).
Contributions are welcome under the [Contributor License
Agreement](CLA.md) — see [CONTRIBUTING.md](CONTRIBUTING.md).

Additional permission under GNU AGPL version 3 section 7: if you modify this
Program, or any covered work, by linking or combining it with ClojureScript,
malli, or any other library licensed under the Eclipse Public License 1.0 or
2.0 (or a modified version of such a library), containing parts covered by
the terms of the Eclipse Public License, the licensors of this Program grant
you additional permission to convey the resulting work. Corresponding Source
for a non-source form of such a combination shall include the source code for
the parts of those libraries used as well as that of the covered work.
