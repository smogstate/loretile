# Installing and configuring Loretile

Loretile is one server that serves the app and its `api/`: it holds the
model gateway and its token, keeps every graph in one SQLite file and judges
every change. The browser holds no key and no data of its own. There is no
login of its own unless you turn one on: run it behind your sign-in proxy —
which can name the person ([Sign-in through your proxy](#sign-in-through-your-proxy))
— or let it sign people in through your identity provider itself
([Sign-in with OpenID Connect and OAuth2 tokens](#sign-in-with-openid-connect-and-oauth2-tokens)).

- [Run it with Docker](#run-it-with-docker)
- [Configuration](#configuration)
- [The model](#the-model)
- [Concept vectors (embeddings)](#concept-vectors-embeddings)
- [Graphs and the database](#graphs-and-the-database)
- [Demo graphs](#demo-graphs)
- [Changesets](#changesets)
- [Writing from other systems](#writing-from-other-systems)
- [Typed ontologies](#typed-ontologies)
- [MCP for agents](#mcp-for-agents)
- [Importing a log of events](#importing-a-log-of-events)
- [All settings](#all-settings)
- [Build and run from source](#build-and-run-from-source)

## Run it with Docker

    docker run -p 8080:8080 -v loretile:/var/lib/loretile \
      -e LLM_URL=https://api.deepseek.com/chat/completions \
      -e LLM_MODEL=deepseek-chat \
      -e LLM_TOKEN=sk-... \
      ghcr.io/smogstate/loretile:latest

Open http://localhost:8080/. `GET /api/health` answers `ok` once it is up;
`GET /api/version` answers `{"version": "0.63.0"}` — the release running
(`"dev"` when run from source). Neither needs a token.

- **Image:** `ghcr.io/smogstate/loretile:<version>` (or `:latest`). Each
  release on GitHub names its image.
- **Data:** the graphs live in `/var/lib/loretile/loretile.sqlite3`, the
  conversations beside them in `/var/lib/loretile/conversations.sqlite3`,
  personal values (if an ontology declares any) in `/var/lib/loretile/vault.sqlite3`.
  Mount a volume there, or every graph is gone with the container.
- **One process per database.** Never run two containers on the same SQLite
  file, a rolling deploy included: stop the old one, then start the new one.
- **Access:** with no sign-in, anyone who reaches the server can read, change,
  archive and delete every graph. Put it behind an auth proxy, or turn a
  sign-in on: then each graph has its own roles ([Access per graph](#access-per-graph)).
- **Other websites:** a page of another site that someone here opens cannot
  write to Loretile, sign-in on or off. A request to `/api/` that is not a GET
  must come from Loretile's own page: the browser says so itself on `https://`
  (`Sec-Fetch-Site: same-origin`), and on plain `http://` the page does, with
  the header `X-Loretile` on each of its requests, or an `Origin` that is the
  request's own `Host`. Anything else a browser sends is refused (403, «a write
  from another site»), a bearer token or not. Scripts and systems send no
  `Origin`, `Referer` or `Sec-Fetch-Site` and pass. A proxy in front may
  rewrite `Host` and add headers of its own; it must let `X-Loretile` through
  and must not answer `OPTIONS` requests for Loretile. With a sign-in on, the
  header also names the person the page was opened for (an internal id, no
  name): a page left open while somebody else signs in in the same browser is
  refused (401, «another person is signed in»), so a proxy passes its value
  unchanged. On plain `http://`
  behind a proxy that rewrites `Host`, reload the pages left open over an
  upgrade from a version without this header. The `Host` itself is not checked:
  a server on a private address without a sign-in should answer only through a
  proxy that serves its own name.

## Sign-in through your proxy

Your company's SSO proxy (oauth2-proxy, an ingress with OIDC, …) signs people
in. Turn on `[:auth :trust-headers]` (`AUTH_TRUST_HEADERS=true`) and the proxy
names the person on every request it passes on:

| header | what |
|---|---|
| `LORETILE_USER` | the person's email (or login) — their name on every change they make, in lower case: `Denis@Acme.com` and `denis@acme.com` are one person |
| `LORETILE_ROLES` | their roles, comma-separated: `viewer`, `admin` (any other is shown, nothing more) |

Then:
- every change the app writes is signed with that person (an id `u-…` made from
  the login) and their name; the server refuses a change signed as anyone else
  (403). Conversations, saved views and filters are theirs the same way. The top
  bar names them (their roles on hover); nobody is asked for a name.
- what each person may do on each graph is the graph's [access](#access-per-graph):
  its maker owns it, others view it (or what its owners granted).
- **`viewer`** changes no graph, whatever its grants: no edits, no new graphs or
  duplicates, no conversations started or answered, no watches, no document
  read on the server and no file uploaded. They do keep
  views of their own — save, rename and delete them, never pinned for everyone.
  A task card is the one thing they may decide: who decides a card is said by
  the card's own roles, so someone with `viewer` and a role the card names
  (`viewer, credit-officer`) decides it.
- **`admin`** owns every graph: sees, changes, shares and deletes each. Admin
  wins over viewer.
- neither: what the graph's grants give them.
- a request to `/api/` without `LORETILE_USER` gets 401 — it did not come
  through the proxy. The doors for other systems and agents (`/api/mcp`,
  `/api/patch`, `/api/changes`, `/api/schema`, `/api/validate`,
  `/api/changesets`) need no person, but only a NAMED client gets in
  ([Named clients only](#named-clients-only)).
- each person is kept in the server's `people` table (id, name, email, roles),
  refreshed on their first request each day.
- a person's request that is not a GET must come from Loretile's own page, as
  with sign-in off («Other websites» above); one with none of a browser's
  headers passes, but not with a session cookie.

**Only turn it on when nothing reaches the server but through the proxy**, and
the proxy REMOVES these headers from what a client sends: anyone who can reach
the server directly can then be anyone. Some proxies drop header names with an
underscore by default — nginx needs `underscores_in_headers on;`.

## Sign-in with OpenID Connect and OAuth2 tokens

Instead of a proxy, Loretile can sign people in through your identity provider
(Keycloak, Entra ID, Okta, Auth0, Google … — anything that speaks OpenID
Connect), and accept OAuth2 access tokens from agents and other systems. Two
switches, either or both:

- **`[:auth :oidc]`** (`AUTH_OIDC=true`) — people in the browser. A first visit
  goes to the IdP's login page and comes back signed in (authorization code with
  PKCE; Loretile is a confidential client). The session is a cookie
  (`__Host-loretile-session`, HttpOnly, Secure, SameSite=Lax) for
  `[:auth :session-hours]` (12); «Sign out» in the menu ends it, at the IdP too
  when it offers an `end_session_endpoint`. Register the client with the
  redirect URI `<public-url>/auth/callback`. While someone signs in, their
  browser holds a second cookie (`__Host-loretile-login`, a random key): only
  the browser that started a sign-in can finish it, within ten minutes, and the
  server keeps nothing of it.
- **`[:auth :bearer]`** (`AUTH_BEARER=true`) — every request may carry
  `Authorization: Bearer <access token>`: a JWT your IdP signed (RS256, checked
  against its `jwks_uri`), for `[:auth :audience]` (else the client id), not
  expired. Its subject is the person.

Either way the person is the same as with the proxy: their name on every
change, and their roles — from the token's claim `[:auth :roles-claim]`
(`roles`; Entra: `roles`, Keycloak: map realm roles into a claim) — mean the
same: `viewer` changes nothing but views of their own, `admin` owns every
graph; the rest is each graph's [access](#access-per-graph). The doors for other systems with their own tokens
(`/api/mcp`, `/api/patch`, `/api/changes`, `/api/schema`, `/api/validate`,
`/api/changesets`) take only named clients
([Named clients only](#named-clients-only)).

**Who may sign in.** Everyone your IdP signs in, unless you narrow it — each
rule only when set, both when both are:
- `[:auth :allowed-domains]` — a verified email (`email_verified` true) in one
  of these domains;
- `[:auth :allowed-groups]` — the roles claim names one of these groups.

Anyone else sees a page saying why they were not signed in, and gets no
session; an access token of theirs is refused (401). Every sign-in (and a
token's first use each day) writes the person into the server's `people`
table: their id, issuer and subject, name, email, groups, Entra's `oid` when
sent, first and last seen.

| setting | environment | default | what |
|---|---|---|---|
| `[:auth :oidc]` | `AUTH_OIDC` | `false` | sign people in through the IdP |
| `[:auth :bearer]` | `AUTH_BEARER` | `false` | accept the IdP's access tokens (JWT) |
| `[:auth :public-url]` | `AUTH_PUBLIC_URL` | — | the site as people reach it, e.g. `https://loretile.acme.com` (needed by oidc; a release bundle names it as its source) |
| `[:auth :issuer]` | `AUTH_ISSUER` | — | the IdP's issuer URL (its `/.well-known/openid-configuration`) |
| `[:auth :client-id]` | `AUTH_CLIENT_ID` | — | Loretile's client id at the IdP |
| `[:auth :client-secret]` | `AUTH_CLIENT_SECRET` | — | its secret — from the environment or a secret store, never a committed file (oidc) |
| `[:auth :audience]` | `AUTH_AUDIENCE` | the client id | what an access token must be for (bearer) |
| `[:auth :scopes]` | `AUTH_SCOPES` | `openid profile email` | what the login asks for |
| `[:auth :roles-claim]` | `AUTH_ROLES_CLAIM` | `roles` | the claim listing a person's roles (Amazon Cognito: `cognito:groups`) |
| `[:auth :logout-url]` | `AUTH_LOGOUT_URL` | — | where «Sign out» sends the browser once the session has ended; unset: the IdP's `end_session_endpoint`, else the site. Amazon Cognito has no `end_session_endpoint` in its discovery: `https://<prefix>.auth.<region>.amazoncognito.com/logout?client_id=<id>&logout_uri=<public-url, encoded>/` (a sign-out URL of the client) |
| `[:auth :session-hours]` | `AUTH_SESSION_HOURS` | `12` | a session's lifetime |
| `[:auth :allowed-domains]` | `AUTH_ALLOWED_DOMAINS` | — | admit only verified emails of these domains: `["acme.com"]`, in the environment `acme.com,acme.de` |
| `[:auth :allowed-groups]` | `AUTH_ALLOWED_GROUPS` | — | admit only members of these groups (the roles claim): a vector, in the environment comma-separated |
| `[:auth :new-graph-access]` | `AUTH_NEW_GRAPH_ACCESS` | `:viewer` | what everyone signed in gets on a NEW graph ([Access per graph](#access-per-graph)): `:none`, `:viewer` or `:editor` — any sign-in mode |
| `[:auth :directory :source]` | `AUTH_DIRECTORY_SOURCE` | — | read a person's roles from the IdP's directory ([Roles from the directory](#roles-from-the-directory-absence-and-channels)): `"cognito"` or `"scim"`; unset: the roles of the last sign-in |
| `[:auth :directory :region]` | `AUTH_DIRECTORY_REGION` | — | cognito: the user pool's region |
| `[:auth :directory :user-pool-id]` | `AUTH_DIRECTORY_USER_POOL_ID` | — | cognito: the user pool's id |
| `[:auth :directory :username]` | `AUTH_DIRECTORY_USERNAME` | `"sub"` | cognito: the person's username in the pool — `"sub"` (also for pools that sign in by email: their username is the sub) or `"email"` |
| `[:auth :directory :endpoint]` | `AUTH_DIRECTORY_ENDPOINT` | — | cognito: another endpoint than `https://cognito-idp.<region>.amazonaws.com/` |
| `[:auth :directory :url]` | `AUTH_DIRECTORY_URL` | — | scim: the SCIM 2.0 base URL, e.g. `https://idp.acme.com/scim/v2` |
| `[:auth :directory :token-ref]` | `AUTH_DIRECTORY_TOKEN_REF` | — | scim: where its Bearer token is — `env:NAME` or `file:/path`, never the token itself |
| `[:auth :directory :match]` | `AUTH_DIRECTORY_MATCH` | `"userName"` | scim: the attribute the filter matches |
| `[:auth :directory :by]` | `AUTH_DIRECTORY_BY` | `"email"` | scim: the person's value it matches — `"email"` or `"sub"` |
| `[:auth :directory :cache-s]` | `AUTH_DIRECTORY_CACHE_S` | `300` | how long a person's groups are kept before the directory is asked again — every request reads them, so a role taken away (or a person removed or disabled) in the IdP takes effect here within this many seconds; a person the directory no longer has is signed out |
| `[:auth :max-absence-days]` | `AUTH_MAX_ABSENCE_DAYS` | `30` | an absence ends at most this many days ahead (and starts no earlier than a day ago) |

**Amazon Cognito** works as the IdP: the issuer is
`https://cognito-idp.<region>.amazonaws.com/<pool id>`, the app client is
confidential with the code flow and the scopes `openid email profile`, its
callback `<public-url>/auth/callback`; `AUTH_ROLES_CLAIM=cognito:groups` (the
pool's groups are the roles), `AUTH_LOGOUT_URL` as above. The person's name is
their email (Cognito sends no `name` unless you set one).

**A page beside the app** behind the same proxy can ask Loretile who is signed
in: `GET /auth/check?role=<role>` (with `[:auth :oidc]`) answers 204 when the
session's person holds the role (any signed-in person without `role`), 403 when
they do not. With nobody signed in, a page being opened (`Accept: text/html`) is
sent to the login and back to the `X-Forwarded-Uri`; what a page asks by itself
gets 401 and starts no sign-in — Caddy's `forward_auth loretile:8080 { uri /auth/check?role=… }`.

### Roles from the directory, absence and channels

**Roles from the directory.** A person's roles are, by default, their groups
as of their last sign-in (the roles claim, or `LORETILE_ROLES`). With
`[:auth :directory]` the server asks the IdP's directory instead, per person
at most every `:cache-s` seconds — for the task cards' inbox and claim and
for tickets:

- `:source "cognito"` — `AdminListGroupsForUser` on `:user-pool-id` in
  `:region`. The AWS keys come ONLY from the environment —
  `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` and, for temporary
  credentials, `AWS_SESSION_TOKEN` — and need
  `cognito-idp:AdminListGroupsForUser` on the pool.
- `:source "scim"` — `GET <url>/Users?filter=<match> eq "<the person's email or sub>"&attributes=groups`
  with `Authorization: Bearer` read from `:token-ref`; the groups' `display`
  names are the roles.

A person the directory does not know has no roles. When it fails
(unreachable, an error, an answer it cannot read) the person keeps the groups
of their last sign-in and the log names the reason — never the person. A
directory that does not answer at all is asked again after 30 seconds, so an
outage holds nobody up for long.

**Absence and stand-ins.** Signed in, a person marks themselves absent in
Settings («Absence»: from, to, a stand-in picked by name — someone who has
signed in here once). While the absence holds, the stand-in gets the absent
person's task cards in «My tasks» (marked «for <name>») and may decide them —
only cards of a role the stand-in holds themself (a stand-in covers an inbox,
never gains a role), never one that excludes either of them; the card records
whom it was decided for. The stand-in must hold at least one of the absent
person's roles, and an absence lasts at most `[:auth :max-absence-days]` (30). It goes ONE step: the cards of someone you stand in for never pass on to
your own stand-in. Every absence set or ended is kept in an audit table
(`absence_log`, beside `people`).

**Channels.** «Channels» in Settings: the person's mail address (their
sign-in's by default) and where they want to be told — Loretile or Mail. A
named client with a `[:clients <name>]` entry reads them with its
`[:api :clients]` token:

```json
POST /api/people {"op": "channels", "person": "u-…"}
→ 200 {"person": "u-…", "preferred": "mail", "links": {"mail": "o.petrova@acme.com"}}
```

`404` for a person never signed in here; `403` for a client without a
`[:clients]` entry. `/api/people` answers `404` with no sign-in mode on.

A server started with a switch on and a setting it needs missing refuses to
start, and so does one with `trust-headers` on as well: choose the proxy or
these. Sessions are kept in the database (only a hash of each session id), so
a restart signs nobody out; ended ones are swept.

## Named clients only

With any sign-in on (`trust-headers`, `oidc` or `bearer`), the doors for other
systems and agents let in only a NAMED client — `[:api :clients]`,
`[:mcp :clients]`, `[:changesets :clients]`, one token per system — so every
write carries the client's name as its author. The single shared tokens
(`[:api :token]`, `[:mcp :token]`, `[:changesets :token]`) and every `:open`
are ignored, and the server says so in one line at start. With no client
configured a door is absent (404). A client's name may not start with `a-` or
`u-` (a person's id): the server refuses such a config.

## Access per graph

With any sign-in on, each graph has its own roles: **viewer** (open, search,
export, duplicate, views of one's own), **editor** (every change to it:
edits, the reviewed mark, rename, archive, changesets, pinned views, filters,
conversations), **owner** (share it, delete it). A role is given to a person,
to a group (`group:<name>` — a role from `LORETILE_ROLES` or the roles claim),
to a client (`client:<name>`), or to `*` — everyone signed in (never a
client). A person has the highest their grants give them, and:
- whoever makes a graph (a new graph, a duplicate, an import, a client's
  `create`) owns it; everyone signed in gets `[:auth :new-graph-access]` on it
  (`:viewer` by default; `:none` — private until shared, `:editor`);
- `admin` owns every graph; the demos and the shipped packs are everyone's to
  read;
- a role on a graph is none on its ONTOLOGY graph: a data graph carries a copy
  of its ontology's declarations, and its map, forms, checks, views, exports
  and the assistant work from that copy, for people and programs alike. The
  ontology graph itself — its page, its releases, `/api/schema` with
  `"ontology"` — needs a role of its own; give one where people or a client
  need it (`client:flow` does: [below](#flow-and-the-ontologies)).
- a graph can be put only on an ontology its writer may read. Naming another, or
  one this server does not hold, is refused in the same words, whichever it is
  (the app, `/api/patch`, MCP, a release's import): import or share the ontology
  before the graphs on it. What a graph holds, or has held, needs no role: a
  release goes into a graph that is on its ontology and has, in its own history,
  a copy of the ontology version the release was made on. The graph gets that
  copy back as its history holds it, never the published version; with no such
  copy the import is refused, whatever version the graph says it is on. A pinned
  graph made from a release (`create-pinned`) takes its copy from the release's
  graph in the same way. Who may read the ontology is given the version as
  published. The file you exported from a graph loads as a new graph while you
  can open a graph (not a pinned one) on that ontology here.
- the server gives a graph every change of its ontology, whoever owns the graph.
  A DUPLICATE is given them only while one of its owners may read the ontology,
  or may read the graph it was duplicated from while that one is given them
  itself. An owner here is who a grant names: a person with the roles they have
  now, a client the configuration still has, or a group — it, or anyone in it who
  has signed in here. ONE owner who may read is enough: a co-owner, a group or
  `admin` named in the duplicate's grants, keeps the changes coming for everyone
  who may open it, those who lost their own access included. To stop them, take
  that owner off the duplicate, or take their access away too. After that the
  duplicate keeps the ontology as it was; its ontology page says so to everyone
  who may open it, and no other door brings the newer one. It can be released
  only while its copy of the ontology is a published version; otherwise «Publish
  release» is refused with that same sentence. Once an owner may read the
  ontology again (a role, a group, `admin`), everything missed comes when the
  duplicate's ontology page is opened, or with the ontology's next change. Only a
  duplicate made by `POST /api/graph/copy` («Duplicate…» uses it) counts, and
  only one made since this version: an older one does not say what it was copied
  from, and an exported file loaded as a new graph is no duplicate. Both go on
  getting every change; to stop one, move it to another ontology or delete it.
- a saved filter belongs to its ontology and is listed on every graph on it, for
  its author and for whoever may open the graph it was saved on; for anyone else
  there is none. That graph is the one its AUTHOR saved it on last: saved again
  through another graph, it goes with them; changed by somebody else, it stays.
  Its author changes or deletes it, and so does an editor of the ONTOLOGY graph
  who has it (a shipped ontology has none: an `admin`). The filters that ship
  with an ontology are everyone's. A filter saved before this version does not
  say its graph: everyone with a graph on its ontology reads it, and its author's
  name, until its author saves it again.

A graph someone has no role on does not exist for them: it is absent from
their list and every request about it answers 404, as for a graph that never
was; a role too low answers 403. Agents and systems (named clients) are
checked the same way: a patch needs editor, `/api/changes`, `/api/schema`,
`/api/validate` and MCP's read tools viewer, a changeset editor on its graph.

**Turning sign-in on for a site that has graphs:** at every start with
sign-in on, each graph that has no grant yet gets the `admin` group as owner
and everyone signed in (`*`) as editor, and each configured client editor —
nothing anyone did before is taken away; owners narrow it from there. The
grants live in the database (`grants`, every change in `access_log`), never in
a graph's log or its export. An owner manages them by
`POST /api/graph/access {graph}` (the list) and
`POST /api/graph/grant {graph, principal, role}` (`role` null revokes; a graph
keeps at least one owner). With sign-in off, none of this exists.

**Upgrading a site where sign-in was on:** earlier versions let whoever could
read a graph read its ontology graph too. That is gone, and nobody is given a
role instead: who read an ontology only that way no longer finds it in the list.
Their data graphs work as before. This query over the graphs file
(`[:graphs :url]`; opened read-only, or on a backup) names them before the
upgrade or after it — the ontology, who (a person, a group, a client, `*`), and
their graphs on it. A person named here may still have it through a group.
Give those who need it `viewer` on the ontology by `/api/graph/grant`; the
client Flow signs in as needs it BEFORE the upgrade, while the old version still
runs ([below](#flow-and-the-ontologies)). Who once moved a graph from such an
ontology to another cannot undo that move until they have `viewer` on the
ontology it was on. Behind a proxy that rewrites `Host`, reload the pages left
open over the upgrade: their writes are refused till then.

```sql
WITH data AS (
  SELECT graph, substr(meta, instr(meta, ':ontology "') + 11) AS rest
  FROM graph_summary WHERE instr(meta, ':ontology "urn:') > 0),
on_model AS (
  SELECT graph, substr(rest, 1, instr(rest, '"') - 1) AS ontology FROM data)
SELECT m.ontology, g.principal, p.name, group_concat(m.graph, ' ') AS graphs
FROM on_model m
JOIN grants g ON g.graph = m.graph
LEFT JOIN people p ON p.id = g.principal
WHERE m.ontology NOT LIKE 'urn:loretile:demo:%'
  AND m.ontology NOT LIKE 'urn:loretile:pack:%'
  AND m.ontology IN (SELECT graph FROM graph_summary)
  AND g.principal <> 'group:admin'
  AND NOT EXISTS (SELECT 1 FROM grants o WHERE o.graph = m.ontology
                  AND (o.principal = g.principal
                       OR (o.principal = '*' AND g.principal NOT LIKE 'client:%')))
GROUP BY m.ontology, g.principal
ORDER BY m.ontology, g.principal;
```

### Flow and the ontologies

Flow reads the published version of the ontology a release was made on. So the
client it signs in as (`client:flow` here) needs `viewer` on the ontology of
EACH graph of process definitions, beside its role on that graph. An owner of
the ontology, or an `admin`, gives it, once per ontology:

    POST /api/graph/grant
    {"graph": "urn:acme:lending:ontology", "principal": "client:flow", "role": "viewer"}

The same on every server a release is promoted to (`clojure -M:promote`), for
the client whose token it uses there and for that server's own Flow. An ontology
the server ships (`urn:loretile:demo:…`, `urn:loretile:pack:…`) needs none.

Give it BEFORE the upgrade, or at the latest before the next release is
published: Flow checks a release as soon as it is there, and one it checked
without the grant stays failed after the grant is given — the graph has to be
changed and released again. Without the grant:

- `POST /api/graph/version {urn}` answers Flow 404 («no graph …»), so it can load
  no release of those definitions. It marks a new one `flow-tests` failed with
  the words «not run: release r1 of urn:acme:lending: its ontology
  urn:acme:lending:ontology:1.0.0 includes no urn:loretile:pack:flow» — the
  ontology does include the pack, Flow may not read it —, and the release cannot
  be approved;
- Start of an approved release answers 500, «internal error»; cases already
  running go on to their end;
- promoting is refused (422, `no-ontology`) — but for a release made on an
  ontology version whose copy the target's graph holds or has held.

## Configuration

Settings come from three places; a later one wins:

1. built-in defaults;
2. an EDN file named by `LORETILE_CONFIG` (`file:///path/config.edn` or a
   plain path) — re-read every 10 seconds, so most changes need no restart
   (the port and the `[:auth …]` section do);
3. the environment: each setting's path, joined with `_` and upper-cased —
   `[:llm :token-ttl-ms]` is `LLM_TOKEN_TTL_MS`.

A config file, mounted read-only:

    docker run -p 8080:8080 -v loretile:/var/lib/loretile \
      -v /etc/loretile:/etc/loretile:ro \
      -e LORETILE_CONFIG=file:///etc/loretile/config.edn \
      ghcr.io/smogstate/loretile:latest

At start, a file the server cannot read or that does not fit the settings
stops it; later, such a file is reported in the log and the last good config
stays in force.
[server/config.example.edn](../server/config.example.edn) shows every
setting with comments.

## The model

Every model call from the browser goes to the server's `api/llm`, which adds
the token and forwards it to `[:llm :url]`.

```edn
:llm {:url "https://api.deepseek.com/chat/completions"
      :shape :openai-compat        ; or :anthropic for a /v1/messages endpoint
      :model "deepseek-chat"
      :max-output 8192}            ; the longest reply the model allows (optional)
```

- **`:shape`** — `:openai-compat` for any OpenAI-style
  `/chat/completions` (OpenAI, DeepSeek, Yandex, OpenRouter, a local vLLM or
  Ollama…), `:anthropic` for Anthropic's `/v1/messages`.
- **The token**, one of:
  - `:token "…"` (or `LLM_TOKEN`) — a fixed token;
  - `:token-provider-file "file:///etc/loretile/token.clj"` — a Clojure file
    whose last form is a function returning the token
    ([server/token.example.clj](../server/token.example.clj));
  - `:token-provider my.ns/fn` — the same function, on the classpath.

  A provider returns a string, or `{:token … :expires-at …}` /
  `{:token … :expires-in-ms n}`; without an expiry the token is kept for
  `:token-ttl-ms` (an hour). It is refreshed at 80% of its life, and at once
  when the gateway answers 401.
- **The header:** `Authorization: Bearer <token>` by default
  (`:auth-header`, `:auth-prefix` change it).
- **Spend:** each browser counts the day's tokens against its own budget
  (Settings → «The assistant's daily limit») and refuses a call that would cross it.
  To cap what the server's token spends — every browser, every person and
  every client of `api/llm` together — set `:daily-tokens 1000000`
  (`LLM_DAILY_TOKENS`): the server counts each call per UTC day (what the
  provider reports, else ~3 bytes per token), keeps the count in the graphs
  file so a restart does not reset it, and refuses a call whose prompt plus
  `max_tokens` would cross the cap (HTTP 429, `{"error": "llm-daily-cap"}`,
  shown in the app's language) until 00:00 UTC. A call the provider refused
  (rate limit, wrong key, an outage) or that never reached it counts nothing;
  one sent and never answered — a timeout — may have been billed and counts
  its prompt plus `max_tokens`. It fails closed: a count that
  cannot be read refuses the call. `POST /api/llm/usage` answers today's
  `{used, cap, resets}`; Settings shows it beside the browser's limit.

### Several providers, a model per task

The server can use several providers at once and pick the provider and model
for each TASK the app asks a model for. The browser names only the task; it
never sees a provider, a url or a key.

```edn
:llm {:tasks {:extract {:provider "anthropic" :model "claude-opus-5-6"}   ; a document read into a graph
              :design  {:provider "anthropic" :model "claude-opus-5-6"}   ; an ontology: from a document, the interview, gaps, probe
              :chat    {:provider "kimi"      :model "kimi-k3.1-pro"}     ; answers to what a person types
              :default {:provider "anthropic" :model "claude-sonnet-5-6"}} ; every other task
      ;; optional: change a preset, or add a provider of your own
      :providers {"kimi" {:max-output 16000}
                  "local" {:url "http://vllm:8000/v1/chat/completions" :token "…" :native-tools false}}}
```

- **Tasks:** `chat` (what a person types to the assistant, its views and
  queries included), `extract` (a document read into a data graph, and the
  links judged over its topics), `design` (an ontology — a document read
  into one, the interview, gaps, probe), `conversation` (the assistant in a
  conversation), `course` (targets, exercises, questions drafted), `tutor`
  (the learner's explanations and guide), `summary` (an assistant
  conversation compacted), and `:default` for the rest. A task left out
  uses `:default`; without `:default`, the single-provider keys above are
  the default (the provider `"default"`).
- **Presets** — a name the server knows needs only its key:
  `anthropic` (`https://api.anthropic.com/v1/messages`, Anthropic's shape,
  the key in `x-api-key`), `openrouter`
  (`https://openrouter.ai/api/v1/chat/completions`, Bearer), `kimi`
  (Moonshot's international `https://api.moonshot.ai/v1/chat/completions`,
  Bearer; in mainland China set `:url` to the `api.moonshot.cn` one). An
  entry in `:providers` overrides any of `:shape :url :token :auth-header
  :auth-prefix :native-tools :max-output :timeout-ms`.
- **Keys**, from the environment, never the file: `LLM_KEYS` — a JSON map
  provider name → key, e.g. `{"anthropic":"sk-ant-…","kimi":"sk-…"}`, as a
  secret store holds it — and `LLM_PROVIDER_<NAME>_TOKEN` (e.g.
  `LLM_PROVIDER_KIMI_TOKEN`) over it. A task routed to a provider without a
  key, or to one nothing declares, stops the server at start with an error
  naming the provider and the task — never a key.
- **Spend:** `:daily-tokens` is ONE cap across every provider;
  `POST /api/llm/usage` adds `providers`, today's count per provider.
  Settings lists which provider and model serve each task.
- **A conversation's own model:** the assistant's «/model» (and the
  palette's «Choose AI model ›») puts one conversation on one model for all
  its calls. The list offered is each provider's own: the server asks its
  `…/models` (beside the call url, `/messages` or `/chat/completions` →
  `/models`) with its key, keeps the answer an hour, and gives the browser
  names only (`POST /api/llm/models`). A call naming a model not on that
  list is refused (400). To narrow the list, `:choices {:only "regex"
  :except "regex"}` over `provider/model`, e.g. `{:only "^anthropic/claude-(opus|sonnet)|^kimi/"}`;
  unset, every listed model is offered. A provider whose list cannot be
  read still offers the models its tasks use.

## Concept vectors (embeddings)

Vectors let search and the assistant find topics by meaning, across
languages. The server makes them, from one of two sources:

1. **An embeddings endpoint**, when `[:llm :embed-url]` is set — any
   OpenAI-style `/embeddings`:

   ```edn
   :llm {:embed-url   "https://api.openai.com/v1/embeddings"
         :embed-model "text-embedding-3-small"
         :embed-daily-tokens 1000000}   ; the server's daily cap (≈ chars/4)
   ```

   It is called with the same token as the model, always for
   `:embed-model`. The daily cap holds the server's own indexing, every
   search and the browsers' calls (`api/embed`) together, and fails closed:
   past it nothing is embedded until the next day (UTC; `api/embed` answers
   429, `embed-daily-cap`), and search goes by words.

2. **The built-in local model**, otherwise:
   `Xenova/paraphrase-multilingual-MiniLM-L12-v2` (int8 ONNX, about 118 MB,
   384 dimensions, 50+ languages), run inside the server — no tokens, no
   network. The image carries it.

   - Another sentence-transformers model in ONNX: set
     `[:embed :local-model]` to its id and put its files in
     `<public-dir>/models/<id>/` — `config.json`, `tokenizer.json`,
     `tokenizer_config.json`, `onnx/model_quantized.onnx`. The vector is the
     mean over the tokens, as sentence-transformers models expect.
   - `:embed {:local-model ""}` turns it off: search then goes by words.

Changing the model is safe: vectors are kept per model, so the graphs are
embedded again under the new one.

DeepSeek, for one, has no embeddings endpoint: with DeepSeek as the model,
leave `:embed-url` unset and the local model makes the vectors.

## Graphs and the database

```edn
:graphs {:url "sqlite:///var/lib/loretile/loretile.sqlite3"}
```

- One SQLite file holds every graph: its events (the truth, append only) and
  the projection the server answers reads from. The projection is rebuilt
  from the events when it is lost or the code that writes it changed — and,
  when a new release changes its tables, they are made again at start (the
  log says so) and each graph rebuilt from its events on first read: an
  upgrade needs no step of yours. Large graphs answer slower for that first
  read.
- **Conversations** (people's discussions of nodes and links, the
  assistant's proposed changes in them) have a file of their own, so their
  writes never wait for a graph's: `[:conversations :url]`, by default
  `conversations.sqlite3` in the graphs file's folder. A database from an
  earlier release has its conversations moved there once, at start. Like the
  graphs file, a write told «stored» survives a power cut.
- **Assistant sessions** (what the assistant learns while it reads large or
  several documents on the server — their parts, quotes, candidates, the
  transcript — and the runs doing it) have a file of their own too:
  `[:sessions :url]`, by default `sessions.sqlite3` in the graphs file's
  folder. Only a document of more than 20 parts (20 000 characters each), or
  several files at once, is read there; anything smaller is read in the
  browser as before. A session belongs to the person who started it — but
  that is a real boundary only with SIGN-IN ON: with it off there are no
  people to keep apart (the author is whatever a browser says), so a session
  is bound to the browser that started it (a secret `loretile-browser`
  cookie, HttpOnly, made at its first start) — another browser cannot read
  it by naming the same author, and the same person on another browser does
  not see it either. One not kept is deleted `[:sessions :days]` (30) days
  after its last write. Until then the quotes taken from the documents are
  kept in that file, and the documents themselves (as received, and their
  text) in the file store below, AS THEY ARE — not in the vault, whatever
  personal data they hold: treat the file and the store like the documents
  themselves. A run survives a restart: it goes on from its last
  finished step. Bounds: a run reads at most `[:sessions :max-parts]` (400)
  parts and spends at most `[:sessions :max-tokens]`; one person has at most
  `[:sessions :runs-per-person]` (2) runs at once, the server reads
  `[:sessions :runs]` (4) at once (the others queue). The browser shows what
  a reading costs (parts, units of text, its share of what is left of today's
  limit) before it starts. The model failing for a while (unreachable, a
  timeout, 429/5xx) is waited for with a growing pause, up to six tries per
  part, then the run fails and says why. A run that reaches the daily cap
  waits — within that UTC day only: once the day is over it stops, so it
  never spends the next day's budget unasked; Resume goes on.
  ONE server process per file: at start the server notes itself (process id,
  start time, heartbeat) in the sessions file and REFUSES TO START, saying
  why, while another live process's note is fresh (30 s) — on a restart
  after a crash, wait half a minute; a clean stop removes the note.
- **Originals — the file store.** Every file a reading on the server takes
  in (a document as received, and the text read out of it) is kept in a FILE
  STORE, never in SQLite: `[:files :url]` — `file:///path` (unset: a
  `files/` folder in the graphs file's folder) or `s3://bucket/prefix`. Files
  are named by their content (`sha256/<hex>`): the same bytes are stored
  once (every upload still sends its bytes — the server never tells anyone
  a file is here). One file is at most `[:files :max-mb]` (2048) MB — with
  s3:// at most 5 GB (5120), CopyObject's limit; one person has at most 8
  uploads open at once, together at most twice that, and the whole server
  at most `[:files :uploads-max]` (200), together at most `[:files :pending-mb]`
  (20480) MB. Both sums count FINISHED uploads too until a reading takes
  them (each as 1 MB at least; one nothing takes is let go after a day):
  this is the bound on what uploads alone may take of the disk. With
  sign-in on, only a person who may edit some graph uploads (403
  otherwise). A document's text a reading takes from
  the store is at most `[:files :max-text-mb]` (32) MB (it is read whole)
  and must decode as UTF-8 text.
  - With **`file://`** the browser sends a file THROUGH THE SERVER in parts
    (8 MB each, or less when `[:server :max-request-mb]` is small), staged in
    `file-uploads/` in the graphs file's folder until the whole file's
    SHA-256 is checked.
  - With **`s3://`** the browser sends it STRAIGHT TO THE BUCKET — the bytes
    never pass the server. The server answers each upload with PRESIGNED
    requests (15 minutes, asked again when they lapse), always to
    `<prefix>/incoming/<upload>`: up to 16 MB one PUT whose
    `x-amz-checksum-sha256` and length are signed, so S3 itself refuses
    other bytes; larger, a MULTIPART upload (8–64 MB parts, each part's
    checksum and length signed), which the server completes and copies in
    place so S3 checksums it whole. Then the server checks the size and
    SHA-256 and copies it to `sha256/<hex>` (metadata replaced).
    Downloads are presigned GETs too (15 minutes, the type and
    `Content-Disposition` named by S3). The bucket needs this **CORS** rule
    (your app's origin in `AllowedOrigins`):
    ```json
    [{"AllowedOrigins": ["https://loretile.example.com"],
      "AllowedMethods": ["PUT", "GET"],
      "AllowedHeaders": ["content-type", "x-amz-checksum-sha256",
                         "x-amz-server-side-encryption",
                         "x-amz-server-side-encryption-aws-kms-key-id"],
      "ExposeHeaders": ["ETag", "x-amz-checksum-sha256"],
      "MaxAgeSeconds": 3000}]
    ```
    and these **lifecycle** rules as the backstop for uploads a crash left
    behind (the server's hourly sweep aborts those it knows of a day old):
    `AbortIncompleteMultipartUpload` after 1 day, and expire objects under
    `<prefix>/incoming/` after 1 day. A file read is never shown as part of
    the app (see below); a PDF downloads.
  A file is kept while something holds it — today only SESSIONS hold files
  (the session that read it; an upload nothing took is let go a day after
  its last part) — and deleted when nothing does: a session expired, or a
  graph deleted, lets go of what it held (a node's personal-data erasure,
  `POST /api/graph/vault {op: "erase", node}`, will let go of the node's
  files once data graphs hold them). The server SWEEPS hourly: uploads
  nobody took, files nothing holds, a delete the store refused (kept and
  tried again). Who may read a file: who brought it, and who may read a
  graph or session holding it (a session only its starter). A file read
  from the server is never shown as part of the app: plain text for html, a
  download unless an image, audio or video (a PDF downloads), `nosniff`, a
  sandbox.
  **S3**: the bucket's region `[:files :region]` (else `AWS_REGION`, else
  `AWS_DEFAULT_REGION`); credentials only from `AWS_ACCESS_KEY_ID` /
  `AWS_SECRET_ACCESS_KEY` / `AWS_SESSION_TOKEN`, else the ECS task role, else
  the EC2 instance role (IMDSv2) — never the config file (a presigned
  request carries the role's session token: it holds at most as long as
  the role's keys). The role needs on the bucket `s3:PutObject`,
  `s3:GetObject`, `s3:DeleteObject`, `s3:AbortMultipartUpload`,
  `s3:ListBucket` (a missing object then answers 404, not 403) and
  `s3:ListBucketMultipartUploads`, and `kms:GenerateDataKey` /
  `kms:Decrypt` on the key. Every object is written with server-side
  encryption `aws:kms` — the key `[:files :kms-key]`, unset the bucket's
  AWS-managed key. Another S3-compatible store (MinIO and the like):
  `[:files :endpoint]` (`https://host:port`), addressed path-style — it
  must support SHA-256 checksums and be reached over https (the page may
  connect only to https origins — its content security policy).
  **Retention** is the bucket's: the server sets no expiry on an original —
  set a LIFECYCLE rule on the bucket (e.g. expire objects under the prefix
  after the period your evidence must be kept, and noncurrent versions after
  30 days). **Backups**: turn on the bucket's VERSIONING — the bucket keeps
  its own history. On a versioned bucket a deleted file (an erasure
  included) is gone only once its noncurrent versions expire: the lifecycle
  rule above completes it. A `file://` folder is backed up with the four
  SQLite files (copy it after them: a file the graphs file names is then there).
- **Personal data** (a field an ontology declares `personal: true`) is kept
  in a THIRD file, the vault — `[:vault :url]`, by default `vault.sqlite3` in
  the graphs file's folder — never in the graphs file: the graph holds a
  reference to it, and an unfinished form's draft leaves the field out, as it
  does any field the type does not declare (the person enters it again). Each value is encrypted (AES-256-GCM) with the key in
  `VAULT_KEY` — the environment only, never the config file: generate it once
  with `openssl rand -base64 32` and keep it in your secret store; without it
  the vault cannot be read. No key set: the server refuses to store a
  personal value (and says why). A field's `retention` decides how long a
  value is kept: `erasable` (the default) is erased on request
  (`POST /api/graph/vault {graph, op: "erase", node, field?}`), a period
  such as `P10Y` is kept that long and then deleted by the server (checked at
  start and daily). The key cannot be rotated yet.
- **Backup:** there are FOUR files — back them up together, in this order:
  the graphs file, the conversations file, the vault, then the sessions file
  (its session graphs and its `runs` table — what each run is doing) — and
  the file store's folder after them when it is `file://` (an S3 bucket
  keeps its own versions). Use SQLite's online backup on each, the server
  running or stopped
  (`sqlite3 loretile.sqlite3 ".backup loretile-backup.sqlite3"`,
  `sqlite3 conversations.sqlite3 ".backup conversations-backup.sqlite3"`,
  `sqlite3 vault.sqlite3 ".backup vault-backup.sqlite3"`,
  `sqlite3 sessions.sqlite3 ".backup sessions-backup.sqlite3"`): it reads the
  file AND the `-wal` file SQLite keeps beside it, where the latest changes
  stand until they are folded in. Never copy a database file alone while a
  `-wal` stands beside it — the copy lacks those changes and nothing says so.
  A plain copy of the four files is whole only after a clean stop (`docker
  stop`, SIGTERM), when the log says `stopped: the databases are closed` and
  no `-wal` is left; after a killed or crashed server, and after a stop whose
  log names a database «still in use», use `.backup`. (A server older than
  2026-12-25 leaves its `-wal` files on every stop: `.backup` them.) Keep
  `VAULT_KEY` apart from the backups: a vault backup without its key reads as
  nothing.
  **Restore** on a stopped server only, all four together: first DELETE the old
  files' `-wal` and `-shm` (`rm -f loretile.sqlite3-wal loretile.sqlite3-shm`,
  and so for the other three) — an old `-wal` beside a restored file is read
  into it and leaves a database that does not open — then put the backups in
  the files' places. A sessions file
  older than the others only means a run reads a part again (it goes on from
  its last finished step); lost, the readings in it are gone and their
  documents are read again — nothing in a graph depends on it.
- **Add-ons** (`[:addons]`) are other systems that judge a graph — Flow's
  definition checker first. The server asks each one `POST <url>/problems`
  with `{graph, node?}` (Bearer its `:token`) and shows what it answers,
  `[{node?, text, severity}]` (severity `error`, `warning` or `info`), with the
  graph's gaps: in a node's window, the assistant's gaps card and the
  ontology page, each marked with the add-on's name. It waits 2 s, asks once
  per state of the graph, and an add-on that is down shows nothing (logged
  once). The request carries the reader's `locale` (`ru`, `de`, `en`) so the
  add-on can answer in it.
- An add-on's **packages** — its own ontology packs, demo graphs, definitions
  and courses (Flow's pack, «Lending», the course «Working with processes»):
  the server asks each add-on `GET <url>/packages?locale=<[:app :demos-locale]>`
  (Bearer its `:token`) at start and every 10 s until it answers once, verifies
  each package (an id `urn:loretile:demo:*` or `urn:loretile:pack:*` that the
  core does not ship itself, the SHA-256 of its log, what it `requires`
  published) and seeds it read-only, as the demos are; a changed package
  replaces the one seeded (log line `add-on … package … seeded`), a refused one
  is logged (`… refused: …`). Nothing else is needed in the config: no add-on,
  nothing of it on the server. An add-on REMOVED from `[:addons]`: what it
  seeded stays as ordinary read-only graphs (one line at start names them); its
  courses leave the catalog and its tiles the Home page.
  A package may list **media** — its course's pictures (`{path, sha256, type,
  bytes}`; PNG, WebP, GIF or MP4): the server fetches each from
  `GET <url>/media/<path>` (Bearer the token), checks its type, size (at most
  `[:addons-media :file-mb]` each, `[:addons-media :package-mb]` a package) and
  SHA-256, keeps it in `addon-media/<add-on>/` beside the graphs file and serves
  it at `/addon-media/<add-on>/<path>` while the add-on is configured (a refused
  file is logged: `… media … refused: …`). That folder needs no backup: a file
  missing is fetched again when the add-on next answers; removed from
  `[:addons]`, the add-on's media are deleted.
- An add-on's **actions** — Flow's «Start», «Where is it», «Retry», «Cancel» —
  are buttons on a node's window and menu. The server asks `GET <url>/actions`
  (Bearer its token) once a minute for `[{id, type, title, when?, form?,
  roles?, requires?}]` (or reads `:actions` from this setting instead) and
  shows each only where it applies: the node is of `type` (or implements it),
  `when` holds of it, the signed-in person has one of `roles`, and `requires`
  (`no-gaps`, `released`) is met. The browser posts it to `<edge>/action`
  (`:edge`, else `:url` — an address the BROWSER reaches: `https:` or
  `http://localhost`) with `{action, node, graph, values}` and an E18 ticket,
  so the add-on needs `[:clients <name> :ticket-key]` too; with sign-in off no
  action is offered.
- **Default:** `sqlite://data/loretile.sqlite3`, relative to the working
  directory; the image sets `/var/lib/loretile/loretile.sqlite3`.
- In the Graphs view a graph can be **archived** (out of the list, kept
  whole, brought back any time) or **deleted** (from the server, for good;
  refused while another graph uses it as its ontology). A deleted graph's id
  is kept: the server answers `410 Gone` for it, so an edit still on its way
  or another browser cannot bring it back.
- **Graph ids are URNs:** `urn:<namespace>:<name>[:<name>…]`, for example
  `urn:acme:architecture:prod` — the namespace lower-case letters, digits and
  hyphens (2–32), each name letters, digits and `. _ ~ -` (no `/`). Whoever
  makes a graph names it in the «new graph» form; the server refuses an id
  that is taken (`409`) or not a URN (`400`).

### Memory

- **The heap.** The server's in-memory caches — the meaning-search matrix of
  each graph (its topics × 384 floats), each relation's links for the cycle
  check, the graph MCP reads of a small graph, the ontology page's report,
  past views — share ONE budget: `[:server :cache-percent]` (default `40`) of
  the JVM's max heap. Past it, what was used longest ago is dropped and
  built again when next asked for. The JVM sizes its heap from the
  container's memory limit — a quarter of it by default; give it more with
  `-e JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=70`.
- **SQLite's own memory**, outside the heap: a 64 MB page cache and up to
  256 MB of the file mapped (the kernel's page cache, given back under
  pressure). Leave the container that much beyond the heap.
- **One request** cannot take the whole graph into memory: a window or a part
  an MCP tool reads holds at most 20 000 rows of each kind (the links of a
  hub topic, proposals waiting, material); the feed (`POST /api/changes`)
  comes in pages of at most 10 000 changes. A whole-graph read of a big graph
  (`rows`, a past view) still builds it whole.

## Demo graphs

With `[:app :demos true]` (the default) the server seeds five demo graphs —
the Learning ontology («Обучение», which courses are built on), an ontology
with a data graph on it (the platform ontology, the platform in
production), «Loretile guides» (two courses on Loretile itself, with
screenshots: «Loretile for your team», which Help opens, and «Running and
connecting Loretile», for whoever runs it) and «Business», a ready ontology of how
a business works (processes and steps, roles and teams, systems, business
objects, documents, rules, measures) to put a graph on — at every start, each demo it lacks and never deleted (a
demo added in a later release reaches a database that already holds graphs; a
demo you deleted stays gone), as
`urn:loretile:demo:learning-model` (seeded whether demos are on or not),
`…:platform-model`, `…:platform`, `…:guide` and `…:business-model`. The
three example courses earlier releases shipped — `urn:loretile:demo:sql`,
`…:infosec`, `…:vineyard` — are retired: a server that holds one deletes it at
its next start (one line in the log; its id is then gone for good, like any
deleted graph), unless another graph uses it as its ontology. A copy someone
made of one («Duplicate…») is their own graph and stays. The
shipped pack `urn:loretile:pack:core` («Core») is seeded at every start whether demos
are on or not, its version published. An add-on's own packs, demos and courses
(Flow's pack, «Lending», «Working with processes») come with the add-on — see
**Add-on packages** below — and exist only where it is configured. Everyone shares them, READ-ONLY: only this
seeding writes them — a change to a demo (from the app, `/api/patch`, MCP or
`/api/graph/append`) is refused (`422`, `demo-read-only`). A person opens a
demo read-only; «Duplicate…» makes a graph of their own from it. An operator
can still delete a demo (`/api/graph/delete`); what is seeded always — a shipped
pack, the Learning ontology — is refused (`409`): deleted, its id would never be
seeded again.

Examples are refreshed on start when a release changes them: a demo whose
shipped log differs from the one it was seeded from is replaced by the new one
(the log line `demo graph … replaced: N events`; the first start of a release
with this check replaces every demo once). Nobody can edit a demo and learners'
progress lives in their browsers, so nothing is lost; saved views on a demo are
kept, an open page picks up the new version by itself. A demo you deleted stays
gone. With `[:app :demos false]` only the Learning ontology is refreshed.

- `[:app :demos-locale]` — their language: `"ru"` (default), `"de"` or `"en"`.
- `[:app :demos false]` — no demo graphs, and the app offers none.
- `[:app :packs ["fibo-credit"]]` — OPT-IN shipped packs, seeded beside «Core»
  at every start (read-only, their version published) only where listed
  (`APP_PACKS=fibo-credit`; default: none). One exists: `fibo-credit`,
  «FIBO: credit risk» (`urn:loretile:pack:fibo-credit`), a curated credit-risk
  slice of FIBO, the Financial Industry Business Ontology (release
  master_2026Q3 — parties and their roles, legal entities, ownership and
  control, loans and credit facilities, collateral, guaranties, currencies,
  ratings, credit events; FIBO's own names under the prefix `fibo/`). Based on
  FIBO © Enterprise Data Management Council, MIT License
  (https://github.com/edmcouncil/fibo — the licence travels in the pack's
  files and in `kg/standards/fibo/LICENSE`). Where it is installed, the «new
  graph» form and «Build the graph by talking» offer «Start from FIBO
  (finance)»: the new ontology INCLUDES the pack at its version and extends
  it. Dropped from the list, the pack's graph stays (an ontology may include
  it) and is no longer refreshed.

## Changesets

Text that changes a graph — posted by CI or a tool, with the graph's id in
its front matter — waits in the graph until an author picks it up.

```edn
:changesets {:token "…"}   ; CHANGESETS_TOKEN
:changesets {:open false}  ; CHANGESETS_OPEN
:changesets {:clients {"ci" "tok-1"}}   ; CHANGESETS_CLIENTS — one token per system (with sign-in on, the only way in)
```

`POST /api/changesets` — like the patch API and MCP, open to anyone while no
token is set. Once `[:changesets :token]` is set, a post needs
`Authorization: Bearer <token>`. `[:changesets :open]` overrides that:
`false` asks for the token always (posting is off without one), `true` keeps
posting open even with a token. The front matter names the graph by its URN:

```
---
graph: urn:acme:architecture:prod
title: Returns are accepted for 30 days
---
```

## Writing from other systems

Another system writes nodes and edges in plain JSON — no knowledge of
Loretile's events needed. Every request is a POST whose body
names everything, the graph too: no id is ever in a URL, so a message taken
from a queue is a whole request.

```edn
:api {:token "…"                                      ; API_TOKEN — one shared token, writes recorded as «api»
      :clients {"billing" "tok-1" "crm" "tok-2"}}      ; API_CLIENTS — one token per system: its writes carry its name
```

**By default no token is asked:** while neither is configured, anyone who
reaches the server may call these endpoints, writes recorded as «api». Set a
token and it is required. A client's writes are recorded under
its name (the graph's history says who changed what); removing its entry
revokes it — the configuration is re-read every 10 seconds. As an environment
variable, the map is EDN: `API_CLIENTS='{"billing" "tok-1"}'`. MCP has the same
`:mcp {:clients {…}}` (`MCP_CLIENTS`) for agents.

**Open or closed.** `:api {:open …}` (`API_OPEN`) and `:mcp {:open …}`
(`MCP_OPEN`) decide it explicitly: `true` lets any request in even when tokens
are configured (a client that sends its own token is still recorded under its
name); `false` always asks for a token — with none configured the endpoints are
absent. Unset, they are open until a token is configured. Open, anyone who
reaches the server can write to and replace every graph: leave them open only
where something else guards it — your own authentication in front, or a network
nobody else reaches. MCP's write tools still need `MCP_WRITES=true`. With sign-in on,
none of this applies: only named clients get in ([Named clients only](#named-clients-only)).

    curl -X POST https://your-host/api/patch \
      -H 'Authorization: Bearer <token>' -H 'content-type: application/json' -d '{
        "graph": "urn:acme:architecture:prod",
        "id": "sync-2026-11-30-0042",
        "mode":   "merge",
        "nodes":  [{"id": "join", "type": "procedure", "title": "JOIN", "definition": "…",
                    "properties": {"owner": "analytics", "sla": 99.9}}],
        "edges":  [{"from": "group-by", "relation": "requires", "to": "join", "properties": {"weight": 2}}],
        "remove": {"nodes": ["old-topic"], "edges": [{"from": "a", "relation": "see-also", "to": "b"}]}
      }'

- **One patch, one change.** It is judged by the graph's rules exactly like an
  author's edit and stored whole, or refused whole: `422` with the reason
  (`{"error": "requires-cycle", "detail": […]}`).
- **An id of a type or a relation** has no spaces (nor the marks that look like
  one: a no-break space, a byte order mark), commas, quotes or brackets:
  letters of any alphabet, digits, `.`, `_` and `-` are fine; any other is
  refused (`422 unreadable-id`, the id named) — the words a person reads are its `title`.
  One an older version stored can still be removed.
- **A value** nests at most 100 levels deep, and a text holds whole characters
  (no half of a surrogate pair); else `422 invalid-schema`, the reason named.
- **`id` is required** — your own request id. Send the same patch again (a
  timeout, a lost answer, a queue delivering twice) and it is recognised:
  `{"stored": false}`, nothing written twice. The same `id` with other content
  is refused (`409 id-reused`).
- **A node's own fields** sit beside its `id`: `type` (see the graph's
  ontology), `title`, `definition`, `status`, `tags`, `evidence`, `source-id`,
  `color`, `icon`, `learnable`. **Free properties** go in `"properties"`, with
  any name — `version`, `status`, `Display Name` and `a/b` included: they are
  kept in a map of their own, apart from the node's own fields, so a property
  never touches them (any other field beside the id is refused). An edge's own
  fields: `from`, `relation`, `to`, `status`, `label`, `inverse`,
  `description`, `ordering`, `acyclic`, `symmetric`; its free properties
  likewise in `"properties"`. Property values are JSON — text, numbers,
  true/false, lists, objects — stored and returned as sent; search indexes the
  ones a graph names (search fields, below).
- **`mode`:**
  - `merge` (default): the fields and properties you send replace those;
    `null` removes one; everything else stays.
  - `replace`: each node and edge you send becomes exactly what you send —
    fields and properties it does not name are removed (its edges stay).
  - `snapshot`: `replace`, and the patch is the whole graph — every node and
    edge you do not send is removed (a topic with its material). No `remove`
    with it. A topic a course uses cannot be removed: the snapshot is refused.
- A node or edge you send is in the graph — with `"propose": true` the patch
  arrives as proposals an author reviews in the app instead.
- **`base`** (optional): the graph's event count you last read. If the graph
  has moved past it the patch is refused — `409 graph-moved` with the current
  `head` — so you re-read before overwriting someone else's edit.
- **Search fields:** by default search finds a node by its title,
  definition and material. `"search": ["owner", "system"]` names properties
  full-text search indexes too (in a column of their own: a word in the title
  counts most, then in a search field, then elsewhere); `"embed": ["about"]`
  names prose properties that also go into the node's vector, so meaning
  search sees them — leave codes and names out of `embed`. Give them in
  `create`, or change them later with `"set": {"search": [...], "embed": [...]}`
  (`set` also takes `title`). A change re-indexes the graph in the same write;
  the vectors follow in the background. Words are searchable as soon as a
  patch is answered; a new node's vector arrives shortly after (meaning
  search finds it from then on, word search at once).
- **A new graph:** add `"create": {"title": "…", "ontology": "learning"}` —
  or `"ontology"` (it describes types), or an ontology graph's URN (the graph
  takes a copy of its types); the nodes may come in the same patch.
- **Nodes named by their key:** a type with an `identity` (say `digest`)
  lets you leave out the node's `id`: `{"type": "Candidate", "properties":
  {"digest": "9f86…", …}}` updates the Candidate with that digest, or creates
  it as `Candidate:9f86…` — the same id for every patch that names it, so
  retries and other senders meet the same node. An edge end may name a node
  the same way: `"from": {"type": "Candidate", "key": "9f86…"}`.
- **The answer:** `{"stored": true, "head": 1241, "seq": 87}`. Keep `head`.

**Reading changes back.** `POST /api/changes` with `{"graph": "urn:…",
"since": 1241}` returns what changed after event 1241 — yours and everyone
else's — in the patch's own shape, so the system that writes can read the
same records back:

```json
{"graph": "urn:…", "since": 1241, "head": 1250, "more": false,
 "nodes":   [{"id": "c7", "type": "Candidate", "title": "…", "status": "accepted", "properties": {…}}],
 "edges":   [{"from": "c7", "relation": "ships-in", "to": "r1", "status": "accepted", "properties": {…}}],
 "removed": {"nodes": ["c3"], "edges": [{"from": "c7", "relation": "ships-in", "to": "r0"}]}}
```

Nodes and edges are given as they stand now, once each, however often they
changed. `since: 0` reads the whole graph. Poll it with the `head` it
returned to follow the graph.

**In pages.** One answer carries at most 10 000 changed nodes and edges
(`"limit": n` asks for fewer). On a bigger change it stops early: `head` is
where it got to, as the records stood there, and `"more": true` says the
graph is past it — post again with `since` set to that `head` until `more`
is `false` (`lastId`, the last event's id, comes on that last page). An
event is never split: one patch larger than the limit comes whole, in a page
of its own. A client that ignores `more` still sees everything — on its
next poll.
- **Size:** up to `[:server :max-request-mb]` (default 64 MB, counted after
  unzipping; `413` beyond). **Gzip it:** send `Content-Encoding: gzip` — a
  patch's JSON shrinks about 17× — and the server reads it as it arrives,
  never whole in memory first. Answers come gzipped to clients that send
  `Accept-Encoding: gzip`. Measured on a laptop, one patch each: 15 000 nodes
  and edges (2.5 MB) in 5 s; 100 000 nodes and 100 000 edges (24 MB, 1.4 MB
  gzipped) in 42 s; removing 5 000 nodes with their edges, 3 s. Other writes
  to that graph wait meanwhile, and the client's timeout must allow for it —
  or send several patches, each with its own `id`.

**Check before sending — locally.** `POST /api/schema` (the same token as
`/api/patch`) answers the graph's ontology as ONE JSON Schema document
(draft 2020-12) that any standard validator compiles:

    {"graph": "urn:acme:delivery"}                        a data graph: the ontology copy it holds
    {"ontology": "urn:acme:releases"}                     an ontology graph: as a data graph would take it
    {"graph": "urn:acme:delivery", "type": "Candidate"}   one type's properties only

The document validates a whole PATCH — `{"nodes": [...], "edges": [...]}`,
as `/api/patch` takes them (its other fields are not looked at):

    {"$schema": "https://json-schema.org/draft/2020-12/schema",
     "$id": "urn:loretile:schema:67174321adfc0923", "x-version": "67174321adfc0923",
     "type": "object",
     "properties": {"nodes": {"type": "array", "items": {"$ref": "#/$defs/node"}},
                    "edges": {"type": "array", "items": {"$ref": "#/$defs/edge"}}},
     "$defs": {"node": …, "edge": …, "end": …, "keyed-end": …},
     "types": {"Candidate": {…}, …},          a new node's properties: required fields included
     "relations": {"ships-in": {…}, …}}       an edge's properties, link rules under x-rules

`$defs/node` and `$defs/edge` can be used alone (one node, one edge:
`<$id>#/$defs/edge`). What the schema checks, and what only
`POST /api/validate` does (the schema's `description` says the same):

| the schema checks | only `/api/validate` checks |
|---|---|
| a node carries only its own fields (`id`, `type`, `title`, `definition`, `status`, `tags`, `evidence`, `source-id`, `color`, `icon`, `learnable`, `properties`) | whether a node is new — then its `title` and its type's required fields (`types` has them: validate a new node's `properties` against `types.<T>` yourself) |
| its `type` is one of the ontology's | whether a node or an edge end exists |
| its `properties` fit that type's fields — kinds, limits, patterns, enums, no undeclared name — as a MERGE meets them: nothing required, `null` removes a property | identities taken (two nodes with one key) |
| a node with no `id` names a type with an identity and holds that field | an end given as a node id: its type is the stored or sent node's — the schema cannot see it, so domain and range are not checked for it |
| an edge's `relation` is one of the ontology's; its `properties` fit the relation's fields | link counts (`x-rules`: max refused, min a gap) |
| an end named `{"type", "key"}` names a type with an identity, and the relation's DOMAIN (`from`) and RANGE (`to`) hold for it — an interface stands for every type implementing it | cycles of an acyclic relation; proposals rejected before |

So whatever the schema refuses, the server refuses too; what it lets by may
still meet a rule only the graph can judge. Name edge ends `{"type", "key"}`
to have domain and range checked locally.

**Versioned — fetch it once, re-check cheaply.** `x-version` (also in `$id`)
is a hash of the schema: it changes exactly when the ontology does — a type,
a field, a relation edited (a data graph: when it takes the new copy,
`set.ontology: "latest"`) — and never for a data write. The answer carries
it as its `ETag`. Keep the file; before a batch send the version you hold:
`{"graph": …, "version": "67174321adfc0923"}` → `{"unchanged": true,
"version": …}` while it is current (else the new document), or send
`If-None-Match: "67174321adfc0923"` → `304` with no body. MCP agents read
the same JSON with the read tool `get-schema` (`version` likewise).

    // JavaScript, ajv 8 (npm i ajv)
    const Ajv2020 = require('ajv/dist/2020');
    const schema = await (await fetch(base + 'api/schema', { method: 'POST', headers: { 'content-type': 'application/json' },
                                                             body: JSON.stringify({ graph: 'urn:acme:delivery' }) })).json();
    const ajv = new Ajv2020({ strict: false, allErrors: true });   // strict: false — x-version, x-rules … are annotations
    const valid = ajv.compile(schema);
    if (!valid(patch)) console.log(ajv.errorsText(valid.errors));  // e.g. data/edges/0/from/type must be equal to one of the allowed values

    # Python, jsonschema ≥ 4.18 (pip install jsonschema)
    import json, urllib.request
    from jsonschema import Draft202012Validator
    req = urllib.request.Request(base + "api/schema", data=json.dumps({"graph": "urn:acme:delivery"}).encode(),
                                 headers={"content-type": "application/json"})
    v = Draft202012Validator(json.load(urllib.request.urlopen(req)))
    for e in v.iter_errors(patch): print(e.json_path, e.message)   # $.edges[0].from.type 'Release' is not one of ['Candidate']

`400` for a bad request (both `graph` and `ontology`, a data graph named as
an `ontology`, an ontology not whole yet), `404` for an unknown graph or
type, `410` for a deleted graph.

**Or let the server check it.** `POST /api/validate` (the same token as
`/api/patch`) runs the very check a write meets — the patch's translation and
the graph's rules — and answers EVERY problem of every item; nothing is
stored. Name a data graph (`"graph"`: its ontology, and its nodes — an edge
may reach them by id or `{"type", "key"}`, its links count toward a maximum,
its identities are taken) or an ontology graph (`"ontology"`: that ontology
alone — edges only among the nodes sent). Three shapes:

    {"graph": "urn:acme:delivery", "nodes": [...], "edges": [...]}      nodes and edges as a patch sends them
    {"ontology": "urn:acme:releases", "type": "Candidate",
     "object": {"digest": "abc", "version": 0, "colour": "red"}}       one object: its keys are its fields
    {"graph": "urn:acme:delivery", "type": "Candidate", "objects": [{…}, {…}]}

An object is checked as a NEW node of the type (its identity must be free);
a patch body may be sent as it is (`id` and `mode` merge or replace are
taken; `remove`, `set`, `create` are not). The answer, in the request's
order:

    {"ok": false,
     "items": [{"ref": "object", "ok": false, "problems": [
        {"field": "colour",  "rule": "unknown-field", "value": "red", "message": "not a field of this type"},
        {"field": "digest",  "rule": "pattern", "value": "abc", "message": "should match ^[a-f0-9]{64}$"},
        {"field": "version", "rule": "min", "value": 0, "message": "should be at least 1"}]}],
     "gaps": [{"ref": "nodes[3]", "id": "c9", "relation": "ships-in", "to": "Release", "min": 1, "have": 0,
               "message": "at least 1 ships-in link to a Release; it has 0"}]}

`ref` is `nodes[i]`, `edges[i]`, `object` or `objects[i]` (a node's item also
has its `id`); `rule` is a stable code — `required`, `kind`, `min`, `max`,
`pattern`, `enum`, `distinct`, `unknown-field`, `unknown-type`,
`unknown-relation`, `relation-not-allowed` (the relation does not join those
types), `unknown-node` (an edge's end), `too-many-links` (a link rule's max),
`identity-taken`, `no-identity` (a node named by a key its type does not
declare), `cycle`, `unreadable-id` (a type's or a relation's id with a space
or another such mark); `gaps` are link minima not met — never a refusal (a node
is written before its edges); `problems` beside `items` holds what belongs
to no one item. A malformed request is a `400` naming the shapes; `404` /
`410` for a graph not held / deleted. MCP agents have the same check as the
read tool `validate-json`.

**From a queue.** A consumer posts each message's body to `/api/patch` as it
is, and decides by the answer:

| answer | meaning | the message |
|---|---|---|
| `200` (`stored` true or false) | stored, or stored before (a redelivery) | acknowledge |
| `422`, `400`, `409 id-reused`, `410` | refused for good: the rules, the shape, an id reused, a deleted graph | to a dead-letter queue — retrying cannot help |
| `409 graph-moved` | only with `base`: the graph changed since the sender read it | back to the sender to re-read, or drop `base` |
| `409` on `create` | the URN is taken | dead-letter |
| `5xx`, network error | the server did not answer | retry with backoff — the `id` makes it safe |

Patches to the same graph are applied in the order they arrive; if your
queue can reorder messages and the order matters, use `base` or one
partition per graph.

## Task cards from other systems

A system (a workflow engine, an approval tool) can ask a PERSON to decide
something in Loretile: it posts a TASK CARD into a conversation, the person
finds it under «My tasks» on the Conversations page and decides it. The door is `POST /api/cards` with the same tokens as
`/api/patch` (`[:api :clients]`; open while none is set and no sign-in is
on). Every request carries `id`, the command's id — a retry with the same id
and body gets the first answer again; the same id with another body
`409 id-reused`.

```json
{"op": "start", "id": "c-1", "graph": "urn:acme:cases", "target": {"kind": "node", "id": "case-17"}, "title": "Loan 17", "key": "case-17"}
{"op": "post", "id": "t-1", "conversation": "<its id>", "card": {"title": "Approve the loan", "form": "LoanDecision",
  "outcomes": ["approve", "reject"], "roles": ["credit-officer"], "exclude": ["u-…"], "deadline": 1797913415499}}
{"op": "decide", "id": "d-1", "card": "t-1", "outcome": "approve", "on-behalf-of": "u-…"}
{"op": "withdraw", "id": "w-1", "card": "t-1", "reason": "timeout"}
{"op": "get", "id": "g-1", "card": "t-1"}
```

A card is decided ONCE: a second decide or a withdraw answers `409` naming
who decided and the decision's command id; past its deadline `409 expired`;
a person not holding one of its roles (as of their last sign-in), or
excluded, `403`. Roles are checked only with a sign-in mode on.
A card is decided or withdrawn at this door only by the client that posted
it (another client: `403`), which needs editor on the card's graph (with a
sign-in mode on; `get` needs viewer); a request naming a `graph` other than
the card's finds no card (`404`). `values-ref` is a vault reference,
`v-<uuid>`.

A system that takes the decision at its own endpoint sets
`:clients {"flow" {:ticket-key "…" :decide-url "https://…"}}`: the app then
sends `{card, graph, outcome, values}` there with an E18 ticket as
`Authorization: Bearer` — a short-lived HS256 JWT `{sub, aud, iat, exp, nonce}`
signed with that client's key over `base64url(header).base64url(payload)`,
`exp − iat` at most 300 s; check the signature, `aud`, `exp` and that the
`nonce` is new — and the system decides through the door with `on-behalf-of` the ticket's `sub`.
Without a `:decide-url` the app decides through the server itself. With
`:upload-url` the inbox entries of that client's cards carry it too: a file
field of the card's form sends its file there.

While a person is absent their stand-in also decides their cards
([Absence and stand-ins](#roles-from-the-directory-absence-and-channels)):
`decide` with the stand-in as `on-behalf-of` is accepted when the stand-in's
own roles do not suffice but the absent person's do, and the answer's
`decision` names whom it was for — `{"card", "id", "outcome", "decided-by":
"u-<stand-in>", "for": "u-<absent>", "claimed-at"}`; `get` and a later `409`
say `decided-for`.

## Releases: approval, checks, environments

A data graph's RELEASE (the ontology page's «Publish release», or
`POST /api/graph/publish {graph}`) is an unchanging snapshot. With a sign-in
mode on it starts PROPOSED and needs a SECOND person: an editor of the graph
who changed nothing in it since the last approved release — nor made the graph,
when the release holds its beginning: an imported graph keeps the names of its
history, so who brought it answers for it — approves it
(«Approve» on the ontology page, `POST /api/graph/release-approve {graph,
version, note?}`), or an editor rejects it (`release-reject {graph, version,
reason}`). With sign-in off a release is approved at once (marked auto —
Flow runs none such); the demos' shipped releases are approved by «loretile».

```edn
:releases {:required-checks {"flow-tests" "flow"}}   ; RELEASES_REQUIRED_CHECKS='{"flow-tests" "flow"}' — none by default
```

Each required check names the ONE named client that posts it; another
client's post of it is refused (403). A plain list (`["flow-tests"]`,
`RELEASES_REQUIRED_CHECKS=flow-tests`) still works, but then any named client
may post the check — bind it.

A check is posted by a named client (`[:api :clients]`, its Bearer; at least
a viewer of the graph): `POST /api/graph/release-check {graph, version,
check, status: pending|passed|failed, summary, url?}` — the latest per check
wins. While a REQUIRED check has not passed, approval is refused. Only an
APPROVED release is exported (`release-export`) or made into a pinned graph
(`create-pinned` with `from-release`, which needs a viewer of the release's
graph, and of an ontology only when the version named is another than the
release's): a proposed or rejected one answers 409.

Releases move between servers (test → production) as BUNDLES:
`POST /api/graph/release-export {graph, version}` → `{format
"loretile-release/1", source {server-url?, graph, version, hash, event-id,
at}, ontology {urn, version, hash}, snapshot, approvals}` (`server-url` is
`[:auth :public-url]` when set); on the target `POST
/api/graph/release-import {bundle, graph?}` (the graph defaults to the
source's id). The ontology version the release was made on must be published
on the target with the SAME hash (else «publish urn:…:1.0.1 here first»), and
with sign-in on the importer needs `viewer` on that ontology — unless the graph
is on it and holds a copy of that version, or has held one, which it then gets
back ([Access per graph](#access-per-graph)); a version changed again at once
after it was published (by a script) may never have reached the graph, and then
needs `viewer` too; the preview answers the same;
without it the answer is one, 422 `no-ontology`, whether that version is here or
not. The graph is made, or its nodes and links brought to the snapshot, PINNED to that
version in one change, and published as a new proposed release: the target
approves it again, and the importer counts as its author. What a release does
not hold stays: the graph's documents and its nodes' links to them, courses,
tags. A node the release lacks goes with its links — refused (422) while a
course teaches it or it has learning material. With `"preview": true` the same
checks run and nothing is written: the answer counts the nodes and the links
the import would remove, change and add (the app asks with it before it
replaces a graph), and `head`, the graph's event count. Sent back as `"base"`
with the import, a graph that changed since is refused (409 `:graph-moved`,
the new `head` beside it) and nothing is written; without `base` the import
replaces the graph as it stands then. A graph that is its last release, and
that release the bundle's, is refused too (409 `:unchanged`); edited since, it
is brought back to that release: 200 with its `version`, no new one is made.

## Typed ontologies

An ontology graph can declare what a node of each type holds, and Loretile
checks every write to the graphs that use it.

- **Value types** — a node of type `value-type`, e.g. `sha256`:
  `"properties": {"base": "text", "pattern": "^[a-f0-9]{64}$"}`. Bases: `text`,
  `integer`, `number`, `boolean`, `date-time`, `list`, `map`.
- **Interfaces** — a node of type `interface` with
  `"properties": {"fields": {"digest": {"value": "sha256"}}}`; an interface may
  extend others (an `extends` edge).
- **Types** — an ordinary node with `"fields"` of its own and `"identity"`
  (the field that names a node of it: required, never null, and UNIQUE per
  type — a write giving a second node of the type a value another holds is
  refused, `422 identity-taken` naming the type, the field, the value and the
  node holding it; a patch can name a node by it); it implements interfaces
  with `implements` edges.
- **Relations** — the edge between two types (or interfaces) may hold
  `"fields"` (what an edge of it holds, under its `properties`, checked like
  a node's) and a link rule: `"min"` and `"max"`, how many edges of the
  relation a node of the from type has to nodes of the to type. A write that
  would exceed `max` is refused (`422 too-many-links`); a node below `min` is
  shown as a gap — in the app's node popup, nothing refused, since a node is
  written before its edges.
- **A field:** `value` (a base or a value type), `required`, `nullable`,
  `enum`, `pattern`, `min`, `max`, `items`, `values`, `fields`, `distinct`,
  `description`, `labels`. A field name means one thing in the whole ontology: it is
  introduced once; every other declaration of it narrows it.
- **Labels** name an enum's values for people, per language:
  `"enum": ["dev", "prod"], "labels": {"dev": {"ru": "Разработка", "en":
  "Development"}, "prod": "Production"}`. The app shows them (a list of enum
  values becomes checkboxes); what is written and checked stays the raw value;
  `/api/schema` gives them as `x-enum-labels`. A label for a value outside the
  enum is refused at the copy (`label-not-in-enum`).

An ontology that does not calculate is refused where it is written (`bad-model`,
naming the type, the field and the rule). A data graph bound to the ontology
checks each node's `properties` against its type — a closed record: a
missing required field, an unknown field or a value outside its type is
refused (`422 property-misfit`, every misfit named); an edge likewise against
its relation's fields (`422 edge-misfit`). A relation whose end is
an interface accepts every type implementing it. `"set": {"ontology":
"latest"}` moves a data graph to the ontology's current version, refused —
naming the nodes — when they no longer fit; `"set": {"ontology":
"urn:…"}` (another ontology graph) moves it onto that ontology in the same
change — send the nodes of a type the new ontology lacks with their new
`"type"` — refused whole while anything would not fit. MCP's `describe-ontology` lists
what each type must hold.

## MCP for agents

Agents (Claude Code, any MCP client) reach the server's graphs at
`POST /api/mcp` — MCP over HTTP — open by default, or with a token once one is set:

```edn
:mcp {:token "…"      ; MCP_TOKEN — none: open to anyone (MCP_OPEN=false: absent)
      :writes false}  ; MCP_WRITES — true offers the write tools
```

    claude mcp add --transport http loretile https://your-host/api/mcp \
      --header "Authorization: Bearer <token>"

- **Read tools:** `list-graphs`, then on a graph's URN `describe-ontology`,
  `search-nodes` (words, and meaning when an embedding model is set up),
  `open-node`, `list-nodes`, `list-edges`, `check-cqs`, `validate-json`
  (JSON checked before a write, on a graph or an `ontology` — the answer of
  `POST /api/validate`), `get-schema` (the ontology as JSON Schema to check
  locally — the answer of `POST /api/schema`); to traverse,
  `expand-node`, `find-paths` (how two nodes are connected), `select-nodes`
  (a type's nodes by their properties); the team's pinned views:
  `list-views`, `open-view` (below).
- **Write tools** (`:writes true`): `create-graph` (a URN, a title, an
  ontology) and `change` (a patch, as above: nodes, edges, removals). A write is judged by the graph's
  rules exactly like an author's edit in the app — refused as a whole with
  the reason, or stored and seen by every user at once. Writes are recorded
  with the author `mcp`.
- Anyone holding the token reads every graph (and, with writes, changes it):
  give it only to agents you trust, and keep the server behind HTTPS.
- **The in-app assistant reads through the same tools**, at the app's own
  `POST /api/graph/tools`: `{graph}` lists the read tools above that take a
  graph (names, descriptions, JSON schemas); `{graph, name, args}` runs one and
  answers its text (`404` for a write tool or an unknown name). It needs no MCP
  token — like every `/api/graph/…` route it is the app's, behind your auth
  proxy — and it never writes, whatever `:writes` says. Map views, graph
  switching and confirmation cards stay in the browser.

## Traversing a graph, saved views

The map's views read a graph in steps, and so can any other system — each a
`POST` naming the graph in its JSON body, each answered with the topics it
found as rows (a window's shape: `nodes`, the `edges` among them, `heads`)
plus `scene`: `{ids, steps, hidden}` — `hidden` counts, per topic, the links
leading out of what was found:

| endpoint | body | finds |
|---|---|---|
| `/api/graph/expand` | `graph, id, relation?, direction? (out, in, both), depth? (1–3), limit? (50)` | a node and its neighbours |
| `/api/graph/path` | `graph, from, to, max-length? (6), max-paths? (3), relation?, directed?` | the shortest chains between two nodes (`steps[0].paths`), or `reason` when none is within `max-length` |
| `/api/graph/select` | `graph, type, where? {field: value \| [values] \| {min, max}}, limit? (200), from?` | a type's nodes whose properties match, by title, paged (`total`, `next`) |
| `/api/graph/find` | `graph, query, limit? (20), mode? (hybrid, semantic, verbatim)` | the search's hits, each with why it matched (`words`, `meaning`, `both`) |
| `/api/graph/cycles` | `graph, relation?, limit? (2 000)` | the nodes on a directed cycle of links (`grounded-in` aside; one relation when given): `steps[0].cycles` each cycle's nodes, biggest first, each in the order its links run from its smallest id; `count` cycles, `topics` on them, `truncated` when cut — deterministic, the same graph gives the same answer |
| `/api/graph/scene` | `graph, recipe: [steps]` | steps in order — each `{"step": "expand", …}` as above, plus `show {ids}`, `hide {ids?, type?}`, `galaxy {hub, border?}` |

At most 2 000 topics an answer. A **saved view** is a recipe with a title, kept
beside the graph (not in its history): `/api/graph/views {graph, owner?}`
lists every pinned view and the owner's; `/api/graph/view-save {graph, view:
{id?, title, prompt?, recipe, pinned?, owner?}}` creates or updates one (a
recipe whose steps do not check is refused, `400`); `/api/graph/view-delete
{graph, id}`; `/api/saved-view {id}` reads one by its id. There is no sign-in:
`owner` is the name a client states, and a personal view is only unlisted —
anyone who has its id, or can reach the server, can read it. Deleting a graph
deletes its views.

## Importing a log of events

Loretile events (a `log.edn` the app exported) go to the server's append
endpoint as they are — the graph named in the body, like every request — in chunks — each chunk judged by the graph's rules and
stored whole or refused whole (`422` names the event and why); events the
graph already holds are skipped, so a chunk can be sent again:

    curl -X POST https://your-host/api/graph/append \
      -H 'content-type: application/edn' \
      --data-binary '{:graph "urn:acme:architecture:prod" :after 0 :create true :events [ … ]}'

`:create true` on the first chunk refuses a URN already taken (`409`).
Send the whole log in one request when it fits (`[:server :max-request-mb]`,
64 MB unzipped): the first request into a new graph keeps the times the log
was recorded at (`:ev/recorded`), so a comparison with an earlier date reads
the history as it was. A later chunk goes into a graph that is here, and is
recorded as taken in now — when each change was made (`:ev/ts`) stays.

## Copying a graph

`POST /api/graph/copy` `{graph, to?, title?, ontology?, actor?}` copies the
graph as it stands into a NEW graph `to` (a URN nobody holds; omitted, the
server makes `urn:loretile:graph:<time>-<random>`): its log — every event,
its id kept, so a course's pins and the graph as it stood read the same —
judged and stored like any append, 5 000 events a batch; then one change
titling it `title` and, with `ontology` (an ontology graph), binding it to
that graph with its copy as it stands. The original is only read. → `200
{id, title?, ontology?, head}`; `404` no such graph, `409` `to` is taken,
`400` a bad `to`, a demo URN, or no whole ontology graph `ontology`. The app
opens a demo this way (one copy per browser).

## All settings

| setting | environment | default | what |
|---|---|---|---|
| `[:server :port]` | `SERVER_PORT` | `8080` | port (read at start) |
| `[:auth :oidc]` · `[:auth :bearer]` and the rest of `[:auth …]` | `AUTH_…` | off | sign-in through your identity provider — [their table](#sign-in-with-openid-connect-and-oauth2-tokens) |
| `[:auth :trust-headers]` | `AUTH_TRUST_HEADERS` | `false` | trust `LORETILE_USER` / `LORETILE_ROLES` from your sign-in proxy ([Sign-in through your proxy](#sign-in-through-your-proxy)) — only when nothing reaches the server but through it |
| `[:auth :new-graph-access]` | `AUTH_NEW_GRAPH_ACCESS` | `:viewer` | signed in: what everyone gets on a new graph, its maker the owner — `:none`, `:viewer`, `:editor` ([Access per graph](#access-per-graph)) |
| `[:server :public-dir]` | `SERVER_PUBLIC_DIR` | `"public"` | the app's files |
| `[:server :max-request-mb]` | `SERVER_MAX_REQUEST_MB` | `64` | a request body at most, after unzipping (a patch, an append) |
| `[:server :cache-percent]` | `SERVER_CACHE_PERCENT` | `40` | the in-memory caches together, % of the JVM's max heap ([Memory](#memory)) |
| `[:config :reload-ms]` | `CONFIG_RELOAD_MS` | `10000` | how often the config file is re-read — every section but `[:auth …]`, which is read at start only (a change to it is ignored and logged until a restart) |
| `[:app :demos]` | `APP_DEMOS` | `true` | seed the demo graphs it lacks (never one you deleted), and replace one a release changed, at every start |
| `[:app :demos-locale]` | `APP_DEMOS_LOCALE` | `"ru"` | their language |
| `[:app :packs]` | `APP_PACKS` | none | opt-in shipped packs seeded beside Core (`"fibo-credit"`: «FIBO: credit risk») |
| `[:app :start-url]` | `APP_START_URL` | none | for a site that switches itself off: the address where it is started again. When the server has not answered for over a minute, an open page's banner links there («Start it again», in a new tab); unset: the banner has no link. The page reads it when it loads |
| `[:llm :url]` | `LLM_URL` | — | the model endpoint |
| `[:llm :shape]` | `LLM_SHAPE` | `:openai-compat` | `:openai-compat` or `:anthropic` |
| `[:llm :model]` | `LLM_MODEL` | — | the model's name |
| `[:llm :max-output]` | `LLM_MAX_OUTPUT` | — | the longest reply the model allows |
| `[:llm :daily-tokens]` | `LLM_DAILY_TOKENS` | — | the server's daily cap on AI model calls, all callers together (UTC day; fails closed); unset: none |
| `[:llm :native-tools]` | `LLM_NATIVE_TOOLS` | `true` | the assistant's graph reads as the provider's native tool calls (Anthropic `tool_use`, OpenAI `tool_calls`); `false` for a model without them: it asks in its reply's text |
| `[:llm :name-task]` | `LLM_NAME_TASK` | `false` | the calls the server makes itself name their task (`chat`, `extract` …) to the gateway in the header `X-Loretile-Task`; only for a gateway of your own that asks for it — no provider needs it |
| `[:llm :context-tokens]` | `LLM_CONTEXT_TOKENS` | `64000` | how much of the assistant's conversation one turn carries at most: a summary of the earlier talk plus the recent turns (set it below the model's context window, leaving room for the instructions and the reply) |
| `[:llm :compact-at]` | `LLM_COMPACT_AT` | `0.7` | past this share of `:context-tokens` the assistant summarizes the older turns in the background (one call, inside the daily budget) |
| `[:llm :timeout-ms]` | `LLM_TIMEOUT_MS` | `300000` | one call's timeout |
| `[:llm :token]` | `LLM_TOKEN` | — | a fixed token |
| `[:llm :token-provider]` | `LLM_TOKEN_PROVIDER` | — | a function on the classpath returning the token |
| `[:llm :token-provider-file]` | `LLM_TOKEN_PROVIDER_FILE` | — | a Clojure file whose last form is that function |
| `[:llm :token-ttl-ms]` | `LLM_TOKEN_TTL_MS` | `3600000` | a token's life when the provider gives none |
| `[:llm :auth-header]` | `LLM_AUTH_HEADER` | `"Authorization"` | the header the token goes in |
| `[:llm :auth-prefix]` | `LLM_AUTH_PREFIX` | `"Bearer "` | what precedes it |
| `[:llm :providers]` | `LLM_PROVIDERS` (EDN) | — | named providers over the presets `anthropic`, `openrouter`, `kimi`: `{name {:shape :url :token :auth-header :auth-prefix :native-tools :max-output :timeout-ms}}` (§ Several providers) |
| `[:llm :tasks]` | `LLM_TASKS` (EDN) | — | `{task {:provider name :model "…"}}` — `chat`, `extract`, `design`, `conversation`, `course`, `tutor`, `summary`, `:default`; unset: the single provider above serves every task |
| `[:llm :choices]` | `LLM_CHOICES` (EDN) | — | the models a conversation may be put on (`/model`): `{:only "regex" :except "regex"}` over `provider/model` of the providers' live lists; unset: all of them (§ Several providers) |
| `[:llm :keys]` | `LLM_KEYS` (JSON) | — | the providers' keys, `{"anthropic":"…","kimi":"…"}`; set it from the environment; `LLM_PROVIDER_<NAME>_TOKEN` overrides one |
| `[:llm :embed-url]` | `LLM_EMBED_URL` | — | an OpenAI-style `/embeddings` (with `embed-model`); unset: the local model |
| `[:llm :embed-model]` | `LLM_EMBED_MODEL` | — | its model's name |
| `[:llm :embed-daily-tokens]` | `LLM_EMBED_DAILY_TOKENS` | `1000000` | the server's daily embedding cap |
| `[:embed :local-model]` | `EMBED_LOCAL_MODEL` | `"Xenova/paraphrase-multilingual-MiniLM-L12-v2"` | the local model; `""` turns it off |
| `[:changesets :token]` | `CHANGESETS_TOKEN` | — | the token to post changesets; none: open (see `CHANGESETS_OPEN`) |
| `[:changesets :open]` | `CHANGESETS_OPEN` | — | unset: open while no token is set; `true`: open always; `false`: a token always (off without one) |
| `[:changesets :clients]` | `CHANGESETS_CLIENTS` | — | one token per system, `{name token}`, to post changesets |
| `[:mcp :token]` | `MCP_TOKEN` | — | the token for MCP at `/api/mcp`; none: open (see `MCP_OPEN`) |
| `[:mcp :writes]` | `MCP_WRITES` | `false` | offer MCP's write tools |
| `[:mcp :open]` | `MCP_OPEN` | — | unset: open while no token is set; `true`: open always; `false`: a token always (absent without one) |
| `[:api :token]` | `API_TOKEN` | — | one shared token for `/api/patch`, `/api/changes`, `/api/schema`, `/api/validate`; none: open (see `API_OPEN`) |
| `[:api :clients]` | `API_CLIENTS` | — | one token per system, `{name token}`; writes carry the name |
| `[:api :open]` | `API_OPEN` | — | unset: open while no token is set (writes as «api»); `true`: open always; `false`: a token always (absent without one) |
| `[:mcp :clients]` | `MCP_CLIENTS` | — | one token per agent, `{name token}`; writes carry the name |
| `[:graphs :url]` | `GRAPHS_URL` | `"sqlite://data/loretile.sqlite3"` | the SQLite file |
| `[:conversations :url]` | `CONVERSATIONS_URL` | — | the conversations' own SQLite file (`sqlite://…`); unset: `conversations.sqlite3` in the graphs file's folder |
| `[:sessions :url]` | `SESSIONS_URL` | — | the assistant's session graphs and runs, their own SQLite file (`sqlite://…`); unset: `sessions.sqlite3` in the graphs file's folder |
| `[:sessions :days]` | `SESSIONS_DAYS` | `30` | a session not kept is deleted this many days after its last write |
| `[:sessions :max-parts]` | `SESSIONS_MAX_PARTS` | `400` | a run reads at most this many parts (20 000 characters each): a larger start is refused |
| `[:sessions :max-tokens]` | `SESSIONS_MAX_TOKENS` | `5000000` | a run spends at most this many model tokens; past it, it fails and says so |
| `[:sessions :runs-per-person]` | `SESSIONS_RUNS_PER_PERSON` | `2` | runs one person may have queued, running or waiting at once |
| `[:sessions :runs]` | `SESSIONS_RUNS` | `4` | runs the server reads at once; the others wait in the queue |
| `[:files :url]` | `FILES_URL` | — | the file store for originals: `file:///path` or `s3://bucket/prefix`; unset: `files/` in the graphs file's folder |
| `[:files :region]` | `FILES_REGION` | — | S3: the bucket's region; unset: `AWS_REGION`, else `AWS_DEFAULT_REGION`, else `us-east-1` |
| `[:files :endpoint]` | `FILES_ENDPOINT` | — | S3: another endpoint (`https://host:port` — MinIO and the like), addressed path-style; unset: AWS, virtual-hosted |
| `[:files :kms-key]` | `FILES_KMS_KEY` | — | S3: the KMS key id objects are encrypted with (always `aws:kms`); unset: the bucket's AWS-managed key |
| `[:files :max-mb]` | `FILES_MAX_MB` | `2048` | one file at most this many MB: a larger upload is refused at its start |
| `[:files :uploads-max]` | `FILES_UPLOADS_MAX` | `200` | uploads open on the whole server at once, however many people or browsers (with sign-in off a client can make up browsers): another start waits (429) |
| `[:files :pending-mb]` | `FILES_PENDING_MB` | `20480` | MB of uploads on the whole server at once — what the open ones state, and the finished ones no reading has taken yet (let go after a day): past it another start waits (429) — the bound on staged (file://), pending (s3://) and unread bytes |
| `[:files :max-text-mb]` | `FILES_MAX_TEXT_MB` | `32` | a document's text a server reading takes from the store (read whole) at most this many MB — `[:sessions :max-parts]` × 20 000 characters, up to 4 bytes each |
| `[:vault :url]` | `VAULT_URL` | — | the vault's own SQLite file (`sqlite://…`) — personal field values; unset: `vault.sqlite3` in the graphs file's folder |
| `[:vault :key]` | `VAULT_KEY` | — | ENVIRONMENT ONLY (refused in the file): 32 random bytes, base64 (`openssl rand -base64 32`) — the key the vault encrypts with; unset: writes of personal fields are refused |
| `[:addons]` | `ADDONS` | — | add-ons asked for a graph's problems, `{name {:url "https://…" :token "…"}}` (EDN): `POST <url>/problems {graph, node?, locale?}` → `[{node?, text, severity}]`, shown with the graph's gaps; their actions per type: `GET <url>/actions` → `[{id, type, title, when?, form?, roles?, requires?}]` (or `:actions [...]` here, the same shape), posted by the browser to `<:edge, else :url>/action` with a ticket (`[:clients <name> :ticket-key]` needed); `:pack "urn:…"` the pack whose names they use; their own graphs (packs, demos, courses) at `GET <url>/packages?locale=…` → `{packages: [{id, version, sha256, log \| url, filters?, tiles?, requires?}]}`, seeded read-only (404: none) |
| `[:addons-media :file-mb]` | `ADDONS_MEDIA_FILE_MB` | 8 | an add-on package's media file (its course's pictures: PNG, WebP, GIF, MP4, fetched from `<url>/media/<path>`, verified by SHA-256, served at `/addon-media/<add-on>/<path>`) at most this many MB; larger: refused |
| `[:addons-media :package-mb]` | `ADDONS_MEDIA_PACKAGE_MB` | 64 | … and one package's media together at most this many MB |
| `[:releases :required-checks]` | `RELEASES_REQUIRED_CHECKS` | — | the checks a data graph's release must have passed before it is approved, each bound to the named client that posts it: `{"flow-tests" "flow"}` (EDN in the environment); a plain list (comma-separated) lets any named client post them ([Releases](#releases-approval-checks-environments)) |
| `[:clients]` | `CLIENTS` | — | per named client, `{name {:ticket-key "…" :decide-url "https://…" :upload-url "https://…"}}` (EDN): the key (≥ 32 characters) its E18 tickets are signed with, where the app sends the decision of a task card that client posted (no `:decide-url` — the app decides through the server), and where a card's file field sends its file; an entry also lets the client read people's channels (`POST /api/people {op channels}`) |

## Build and run from source

Needs Node 26, Java 25 and the Clojure CLI.

    make engines                  # once: exercise engines, the local embedding model
    make dev                      # rebuild the app as you edit …
    make server CONFIG=file:///…  # … and serve it with its server (http://localhost:8080)

    make release                  # the release build of the app
    make smoke                    # boot it behind the server, headless
    make docker                   # the image
