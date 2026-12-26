(ns loretile.server.mcp
  "MCP for agents, over the server's graphs: POST /api/mcp, MCP's Streamable
   HTTP transport answering in plain JSON (no SSE stream: GET is 405). The
   read tools are `graph-tools/tools` — the ones the stdio server offers over
   a log.edn — each taking the graph's URN, plus `list-graphs`, traversal
   (`expand-node`, `find-paths`, `select-nodes` — loretile.server.scenes) and
   the pinned saved views (`list-views`, `open-view`);
   `search-nodes` is the server's own search (words and, with an embedding
   model, meaning). With [:mcp :writes] two write tools are offered: `change`
   (a patch: nodes, edges, removals — loretile.server.patch, as outside
   clients send it) and `create-graph`. A write is one `change` event like
   any browser's, judged by the same guard — refused, nothing is stored. Off ([:mcp :token] unset): the endpoint is absent.

     claude mcp add --transport http loretile https://host/api/mcp \\
       --header \"Authorization: Bearer <[:mcp :token]>\""
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.design :as design]
            [loretile.fold :as fold]
            [loretile.graph-tools :as gt]
            [loretile.profile :as profile]
            [loretile.query :as query]
            [loretile.schema :as schema]
            [loretile.server.access :as access]
            [loretile.server.config :as config]
            [loretile.server.conversations :as conversations]
            [loretile.server.graphs :as graphs]
            [loretile.server.patch :as patch]
            [loretile.server.questions :as questions]
            [loretile.server.scenes :as scenes]
            [loretile.typing :as typing]))

(def versions "The protocol versions this server speaks, newest last." ["2025-03-26" "2025-06-18"])

(def ^:dynamic *actor*
  "Who is writing: the agent's name from [:mcp :clients] (main/client), or
   \"mcp\" for the single [:mcp :token]."
  "mcp")

(def ^:dynamic *who*
  "Who reads, for loretile.server.access: the app's person (POST
   /api/graph/tools binds it); nil — the agent, {:client *actor*}."
  nil)

(def max-body "bytes of one request" (* 1024 1024))

(defn- writes? [] (true? (config/get-in-config [:mcp :writes])))

;; --- tools ----------------------------------------------------------------------------

(def ^:private graph-arg {:type "string" :description "the graph's URN (from list-graphs)"})

(defn- on-graph
  "A read tool of graph-tools, taking the graph's URN — validate-json the
   graph's or an ontology's (`ontology`), neither required alone."
  [tool]
  (if (= "validate-json" (:name tool))
    (assoc-in tool [:inputSchema :properties :graph] graph-arg)
    (cond-> (-> tool
                (assoc-in [:inputSchema :properties :graph] graph-arg)
                (update-in [:inputSchema :required] #(vec (cons "graph" %))))
      ;; no map here: a conversation tool's scope is the graph (or every graph)
      (get-in tool [:inputSchema :properties :scope])
      (update-in [:inputSchema :properties :scope] #(-> % (update :enum (fn [e] (vec (remove #{"view"} e))))
                                                       (update :description str/replace #"; view: [^;]*" ""))))))

(defn- search-run
  "search-nodes by the server's search (FTS, and vectors when a model makes
   them); words in memory when the store finds no topic."
  [gid]
  (fn [kg {:keys [query mode reviewed]} _]
    (let [fence (when (true? reviewed) (gt/reviewed-fence kg))]
      (or (gt/format-hits kg fence (for [[id class _ short parent] (graphs/search gid query 30 mode)]
                                     {:id id :class class :short short :parent parent}))
          (gt/search-nodes kg fence query nil mode)))))

(def ^:private part-cap 500)

(defn- big-run
  "Read tool `tname` on a graph past `graphs/window-limit` topics
   (wiki/Big-Graphs.md): the part of the graph it needs, read from SQL — the
   whole graph is never built. `run` is the tool's own (graph-tools)."
  [tname gid args run]
  (let [part (fn [ids] (graphs/part-kg gid ids))
        more (fn [shown total what] (when (> total shown) (str "\n… " shown " of " total " " what " shown — narrow it (a type, a relation, a node) or search")))]
    (case tname
      ("describe-ontology" "check-model") (run (part []) args {})
      "open-node" (run (part [(str (:id args))]) args {})
      "search-nodes" (let [hits (graphs/search gid (str (:query args)) 30 (:mode args))
                           kg (part (distinct (keep (fn [[id class _ _ parent]] (if (= "concepts" class) id parent)) hits)))]
                       (or (gt/format-hits kg (when (true? (:reviewed args)) (gt/reviewed-fence kg))
                                           (for [[id class _ short parent] hits] {:id id :class class :short short :parent parent}))
                           "nothing found: try other words"))
      "list-nodes" (if (true? (:stale args))
                     (str "Not offered past " graphs/window-limit " topics: search-nodes, or open-node, says whether a node is stale.")
                     (let [{:keys [kg total]} (graphs/node-part gid (not-empty (:type args)) part-cap (true? (:reviewed args)))]
                       (str (run kg (dissoc args :stale) {}) (more (count (:concepts kg)) total "nodes"))))
      "list-edges" (let [rel (some-> (:relation args) not-empty) node (some-> (:node args) not-empty)
                         {:keys [kg total]} (graphs/edge-part gid rel node part-cap (true? (:reviewed args)))]
                     (str (gt/list-edges kg (some-> rel keyword) node part-cap (true? (:reviewed args))) (more (count (:edges kg)) total "relations")))
      "find-cycles" (let [rel (some-> (:relation args) not-empty)
                          kg (part [])]
                      (if (and rel (nil? (profile/relation (fold/profile kg) (keyword rel))))
                        (run kg args {})   ; its own «no relation» answer
                        (let [r (scenes/cycles-of gid rel 2000)
                              named (part (distinct (mapcat #(take 20 %) (take 50 (:cycles r)))))]
                          (gt/cycles-text #(gt/title named %) r))))
      "check-cqs" (let [kg (part [])
                        p (fold/profile kg)
                        title #(or (get-in (graphs/part-kg gid [%]) [:concepts % :title]) %)]
                    ;; the same report as graph-tools/check-cqs: gaps first, then the
                    ;; relations no question needs — counted in SQL over the whole graph
                    (let [checked (sort-by (fn [[id _ c]] [(- (or (:count c) (- (or (:asked c) 0) (or (:answered c) 0)))) id])
                                           (for [[id cq] (:cqs kg)] [id cq (if (:query cq) (questions/query-check gid (:query cq)) (graphs/cq-check gid p cq 20))]))
                          loose (fold/unjustified-relations kg)]
                      (if (and (empty? checked) (empty? loose))
                        "no competency questions in this graph"
                        (str/join "\n" (concat
                                        (for [[id {:keys [question query] :as cq} c] checked :let [pattern (fold/cq-pattern cq)]]
                                          (str id " — " question (when query (str " [asked as a query: " query "]"))
                                               (when pattern (str " [" (profile/qname (:relation pattern)) (when (:from-type pattern) (str " from " (profile/qname (:from-type pattern)))) "]"))
                                               (cond
                                                 (seq (:problems c)) (str ": the ontology no longer answers it — " (str/join "; " (:problems c)))
                                                 (:count c) (str ": " (:count c) " without an answer"
                                                                 (when (seq (:gaps c)) (str " (first " (count (:gaps c)) "): " (str/join ", " (map title (:gaps c))))))
                                                 c
                                                 (str ": answered " (:answered c) "/" (:asked c)
                                                      (when (seq (:gaps c)) (str "; gaps (first " (count (:gaps c)) "): " (str/join ", " (map title (:gaps c))))))
                                                 :else ": no pattern — a person judges it")))
                                        (when (seq loose) [(str "relations no question needs: " (str/join ", " (map profile/qname loose)))]))))))
      (run (part []) args {}))))

(defn- list-graphs-text []
  (let [gs (cond->> (graphs/list-graphs) (access/on?) (access/visible {:client *actor*}))]
    (if (empty? gs)
      "No graphs on this server yet."
      (str/join "\n" (for [{:keys [id title ontology events archived]} (sort-by :id gs)]
                       (str id " — " (or title "(untitled)")
                            (cond (= ontology fold/types-ontology) " [an ontology: types and relations]"
                                  (string? ontology) (str " [ontology: " ontology "]"))
                            " · " events " events" (when archived " · archived")))))))

(def ^:private patch-schema
  "The patch (loretile.server.patch) as MCP arguments."
  {:mode {:type "string" :enum ["merge" "replace" "snapshot"]
          :description "merge (default): the fields and properties sent replace those, null removes one, the rest stay; replace: each node and edge sent becomes exactly what you send; snapshot: replace, and every node and edge you do not send is removed"}
   :nodes {:type "array" :description "nodes to add or update: {\"id\", \"type\" (a node type from describe-ontology), \"title\", \"definition\", \"properties\": {free properties}} — or, for a type with an identity (\"identified by\" in describe-ontology), no id: the node is found by that field in its properties, or created"
           :items {:type "object" :properties {:id {:type "string"} :type {:type "string"} :title {:type "string"} :definition {:type "string"}
                                               :properties {:type "object"}}}}
   :edges {:type "array" :description "edges to add: {\"from\", \"relation\" (a relation id from describe-ontology; an id has no spaces), \"to\", \"properties\": {…}} — an end is a node id, or {\"type\", \"key\"} naming a node by its type's identity"
           :items {:type "object" :properties {:from {} :relation {:type "string"} :to {} :properties {:type "object"}}
                   :required ["from" "relation" "to"]}}
   :remove {:type "object" :description "{\"nodes\": [ids], \"edges\": [{\"from\", \"relation\", \"to\"}]}"}
   :propose {:type "boolean" :description "as proposals for an author to review in the app, not straight into the graph"}
   :base {:type "number" :description "the graph's event count you read; refused if it moved since"}
   :set {:type "object" :description "graph settings: {\"title\", \"search\": [property names full-text search indexes], \"embed\": [property names that go into vectors], \"ontology\": \"latest\" (take the ontology graph's current copy — refused, naming the nodes, when they no longer fit) or another ontology graph's URN (move the graph onto it: nodes of a type it lacks are retyped in the same change by sending them with their new \"type\"; refused whole while anything would not fit)} — changing search or embed re-indexes the graph"}})

(defn- answer
  "patch/apply!'s [status body] as a tool's [text error?]."
  [gid [status body]]
  (if (= 200 status)
    [(str (cond (:stored body) "Stored in " (:unchanged body) "Nothing to change in " :else "Already stored (a resend) in ")
          gid ": the graph has " (:head body) " events.") false]
    [(str "Refused, nothing stored: " (name (:error body)) (some->> (:detail body) pr-str (str " "))
          (when (:event body) (str " (event " (:event body) ")"))) true]))

(defn- said
  "conversations' [status body] as a tool's [text error?]."
  [[status body]]
  (if (= 200 status)
    [(str "Stored. " (gt/conversation-text (conversations/fetch (:graph body) (:id body)))) false]
    [(str "Refused: " (:error body)) true]))

(def ^:private write-tools
  [{:name "change"
    :description "Change a graph: nodes and edges to add or update, and removals — one change, judged by the graph's rules (types, relations, no cycles in an ordering relation, …) exactly like an author's edit in the app: stored whole or refused whole with the reason. Open the nodes you change first."
    :inputSchema {:type "object" :properties (assoc patch-schema :graph graph-arg) :required ["graph"]}
    :run (fn [{:keys [graph] :as args}]
           (if-not (graphs/exists? graph)
             [(str "No graph " graph " on this server (list-graphs).") true]
             (answer graph (patch/apply! (-> args (dissoc :create) (assoc :id (str (random-uuid)))) *actor*))))}
   {:name "create-graph"
    :description "Create a graph: its URN (urn:<namespace>:<name>[:<name>…], e.g. urn:acme:architecture:prod — not taken), a title, and its ontology: the URN of an ontology graph on this server (the new graph takes a copy of its types and relations; the default is urn:loretile:demo:learning-model, «Learning»: topics, prerequisites, misconceptions), or \"ontology\" (the graph describes types and relations for other graphs)."
    :inputSchema {:type "object" :properties {:graph {:type "string" :description "the new graph's URN"}
                                              :title {:type "string"}
                                              :ontology {:type "string" :description "an ontology graph's URN (default: urn:loretile:demo:learning-model) or \"ontology\""}
                                              :search {:type "array" :items {:type "string"} :description "property names full-text search indexes beside the nodes' own words"}
                                              :embed {:type "array" :items {:type "string"} :description "property names that go into the nodes' vectors too (prose, not codes)"}}
                  :required ["graph" "title"]}
    :run (fn [{:keys [graph title ontology search embed]}]
           (cond
             (not (schema/graph-id? graph)) ["A graph id is a URN: urn:<namespace>:<name>[:<name>…], e.g. urn:acme:architecture:prod." true]
             (graphs/deleted? graph) [(str graph " belonged to a deleted graph: it is never used again.") true]
             (graphs/exists? graph) [(str graph " is taken.") true]
             ;; signed in: the agent owns what it creates, stored with the graph (graphs/*on-create*)
             :else (let [r (binding [graphs/*on-create* (access/on-create {:client *actor*})]
                             (patch/apply! {:graph graph :id (str (random-uuid))
                                            :create (cond-> {:title title :ontology ontology} search (assoc :search search) embed (assoc :embed embed))} *actor*))]
                     (answer graph r))))}
   {:name "start-conversation"
    :description "Start a conversation about a node, a link or the whole graph: the first message, visible to the graph's people at once (they answer in the app). Ask, propose or point something out."
    :inputSchema {:type "object" :properties {:graph graph-arg
                                              :node {:type "string" :description "the node it is about"}
                                              :edge {:type "object" :description "the link it is about: {\"from\", \"relation\", \"to\"}"}
                                              :text {:type "string"}}
                  :required ["graph" "text"]}
    :run (fn [{:keys [graph node edge text]}]
           (said (conversations/start! graph {:target (cond (seq node) {:kind "node" :id node}
                                                             (map? edge) {:kind "edge" :from (:from edge) :type (:relation edge) :to (:to edge)}
                                                             :else {:kind "graph"})
                                              :text text :author {:id *actor* :name *actor*}})))}
   {:name "reply-to-conversation"
    :description "Write in a conversation (list-conversations, open-conversation): a message after the others."
    :inputSchema {:type "object" :properties {:graph graph-arg :id {:type "string" :description "the conversation's id"} :text {:type "string"}}
                  :required ["graph" "id" "text"]}
    :run (fn [{:keys [graph id text]}] (said (conversations/post! graph {:id id :text text :author {:id *actor* :name *actor*}})))}])

;; --- traversal: a scene's steps, saved views (wiki/Views.md, loretile.server.scenes) ---

(defn- view-steps
  "A saved view's steps as they read (`query/steps-of` its query) — a view saved as steps, as written."
  [recipe]
  (mapcat #(if (= "query" (:step %)) (or (query/steps-of (:text %)) [%]) [%]) recipe))

(defn- replayed
  "A recipe replayed on graph `gid` as a tool's [text error?]."
  [gid recipe]
  (let [[r problems] (scenes/checked recipe)]
    (cond
      problems [(str "Not a step: " (pr-str problems)) true]
      (not (and (schema/graph-id? gid) (graphs/exists? gid))) [(str "No graph " gid " on this server (list-graphs).") true]
      :else [(scenes/scene-text gid (scenes/replay gid r)) false])))

(defn- step-tool [tname step description props required]
  {:name tname :description description
   :inputSchema {:type "object" :properties (assoc props :graph graph-arg) :required (vec (cons "graph" required))}
   :run (fn [{:keys [graph] :as args}] (replayed graph [(-> args (dissoc :graph) (assoc :step step))]))})

(def ^:private traversal-tools
  [(step-tool "expand-node" "expand" "A node and its neighbours: of one relation, one direction, up to 3 links away; the links among them, and how many more lead out of each. Find the node first (search-nodes)."
              {:id {:type "string" :description "the node's id"}
               :relation {:type "string" :description "only this relation (an id from describe-ontology)"}
               :direction {:type "string" :enum ["out" "in" "both"] :description "out: the node → others; in: others → the node; both (default)"}
               :depth {:type "integer" :description "1 (default) to 3 links away"}
               :limit {:type "integer" :description "at most this many neighbours (default 50, at most 2000)"}}
              ["id"])
   (step-tool "find-paths" "path" "How two nodes are connected: the shortest chains of relations between them (direction ignored unless directed; grounded-in left out), searched over the whole graph. Says so when there is none within max-length."
              {:from {:type "string" :description "a node's id"} :to {:type "string" :description "another node's id"}
               :max-length {:type "integer" :description "at most this many links (default 6, at most 12)"}
               :max-paths {:type "integer" :description "at most this many chains of the shortest length (default 3, at most 10)"}
               :relation {:type "string" :description "only through this relation"}
               :directed {:type "boolean" :description "only along the relations' direction, from → to"}}
              ["from" "to"])
   (step-tool "select-nodes" "select" "Nodes of one type whose properties match: a value, one of several values ([…]) or a range ({\"min\", \"max\"}) per property, all of them at once; by title, paged."
              {:type {:type "string" :description "a node type from describe-ontology"}
               :where {:type "object" :description "{property: value | [values] | {\"min\": x, \"max\": y}}"}
               :limit {:type "integer" :description "at most this many (default 200)"}
               :from {:type "integer" :description "skip this many (the next page)"}}
              ["type"])
   (step-tool "query-graph" "query" (str "Nodes a QUERY returns — a read-only subset of Cypher / ISO GQL over the graph: MATCH patterns of typed nodes and links "
                                         "((s:Service)-[:calls*1..3]->(t), several MATCH or comma patterns that share a node), WHERE (= <> < <= > >= IN [..] IS [NOT] NULL "
                                         "STARTS WITH, ENDS WITH, CONTAINS, v:Type, NOT AND OR), RETURN [DISTINCT] vars | paths | *, ORDER BY, SKIP, LIMIT; the graph's own "
                                         "algorithms as CALL find('words') | galaxy('node id'[, border]) | cycles(['relation']) YIELD n, a MATCH going on from n. Names — types, "
                                         "interfaces, relations, fields — as describe-ontology gives them; built-in node fields: title, id, reviewed. Checked against the "
                                         "ontology first: every problem is named. Answers the nodes (at most 2000), the links among them, how many lead out.")
              {:text {:type "string" :description "the query, e.g. MATCH (s:Service)-[:calls]->(t:Store) WHERE s.team = \"alpha\" RETURN s, t"}}
              ["text"])
   {:name "list-views"
    :description "A graph's pinned views: ways of looking at it the team saved (a title, the request it was made from, its steps). open-view replays one on the graph as it stands."
    :inputSchema {:type "object" :properties {:graph graph-arg} :required ["graph"]}
    :run (fn [{:keys [graph]}]
           (let [vs (filter :pinned (scenes/views graph nil))]
             [(if (empty? vs)
                "No pinned views of this graph."
                (str/join "\n" (for [{:keys [id title prompt recipe]} vs]
                                 (str id " — " title (when (seq prompt) (str " («" prompt "»)")) " · " (str/join ", " (map :step (view-steps recipe)))))))
              false]))}
   {:name "open-view"
    :description "Open a saved view by its id (list-views): its steps replayed on the graph as it stands now — the nodes it shows, the links among them, what each step found."
    :inputSchema {:type "object" :properties {:id {:type "string" :description "the view's id"}} :required ["id"]}
    :run (fn [{:keys [id]}]
           (if-let [{:keys [graph title recipe]} (scenes/saved-view id)]
             ;; every view is a query: its text first — what an agent can run or change itself (query-graph)
             (let [[text error?] (replayed graph recipe)]
               [(str title " (" graph ")\nQuery: " (str/replace (str (:text (first (first (scenes/checked recipe))))) #"\s*\n\s*" " ") "\n" text) error?])
             [(str "No view " id ".") true]))}])

(def ^:private graph-reads
  "graph-tools' read tools this server can run: no source documents here."
  (remove :sources? gt/tools))

(defn- run-read
  "Read tool `t` (of `graph-reads`) on the graph its args name → [text error?]."
  [t {:keys [graph] :as args}]
  (cond
    ;; the endpoint's own answer (POST /api/validate): a read of the rows, never the whole graph
    (= "validate-json" (:name t)) (let [[status body] (patch/validate args)] [(typing/json-str body) (not= 200 status)])
    ;; the endpoint's own answer (POST /api/schema): off the projection's heads
    (= "get-schema" (:name t)) (let [[status body] (patch/schema (select-keys args [:graph :version]))]
                                 [(typing/json-str body) (not= 200 status)])
    (not (and (schema/graph-id? graph) (graphs/exists? graph)))
    [(str "No graph " graph " on this server (list-graphs).") true]
    ;; conversations live beside the graph: the store answers, no graph read
    (:conversations? t) [((:run t) nil (dissoc args :graph)
                          {:conversations (fn [{:keys [id scope] :as f}]
                                            (if id
                                              (some-> (conversations/fetch graph id) vector)
                                              (cond->> (:conversations (conversations/listed (cond-> (dissoc f :scope)
                                                                                               (not= "all" scope) (assoc :graph graph))))
                                                ;; every graph's: signed in, only those the asker may view
                                                (access/on?) (filterv #(access/role (:graph %) (or *who* {:client *actor*}))))))})
                         false]
    ;; a big graph: each tool reads the part it needs from SQL
    (graphs/big? graph) [(big-run (:name t) graph (dissoc args :graph) (:run t)) false]
    :else
    (let [{kg :kg} (graphs/kg-of graph)]
      [((if (= "search-nodes" (:name t)) (search-run graph) (:run t)) kg (dissoc args :graph) {}) false])))

(defn read-tools
  "The graph read tools the app's assistant may call (POST /api/graph/tools):
   names, descriptions and schemas as tools/list gives them, without the
   graph argument — the app names its open graph. Never a write tool, nor an
   alias kept for agents' older prompts (`list-questions`)."
  []
  (mapv #(select-keys % [:name :description :inputSchema]) (remove :alias? graph-reads)))

(defn run-read-tool
  "The app's assistant calls read tool `tname` on graph `gid` — the same run
   as tools/call → [text error?], or nil when `tname` is no read tool (a
   write tool, traversal, an unknown name): the assistant never writes here,
   [:mcp :writes] or not."
  [gid tname args]
  (when-let [t (first (filter #(= tname (:name %)) graph-reads))]
    (try (run-read t (let [args (if (map? args) args {})]
                       ;; validate-json against an ontology names no graph
                       (if (and (= "validate-json" tname) (contains? args :ontology)) args (assoc args :graph gid))))
         (catch Exception e [(str "tool failed: " (ex-message e)) true]))))

(defn- tools
  "What this server offers now: list-graphs, the read tools on a graph (no
   source documents here), traversal and saved views, the write tools with
   [:mcp :writes]."
  []
  (concat [{:name "list-graphs"
            :description "Every graph on this server: its URN, title, ontology, size. Call first; every other tool takes a graph's URN."
            :inputSchema {:type "object" :properties {}}
            :run (fn [_] [(list-graphs-text) false])}]
          (for [t graph-reads] (assoc (on-graph t) :run #(run-read t %)))
          traversal-tools
          (when (writes?) write-tools)))

;; --- JSON-RPC -----------------------------------------------------------------------

(def ^:private writing-tools #{"change" "start-conversation" "reply-to-conversation"})

(defn- refused
  "Signed in (loretile.server.access): why the agent may not call tool `tname`
   with `args` on the graphs they name — [text true] — or nil. No role: as if
   the graph were not here; the writes need editor, the reads viewer. Sign-in
   off: a session graph alone is not here, it is its starter's."
  [tname args]
  (when (map? args)
    (let [who {:client *actor*}
          need (if (writing-tools tname) :editor :viewer)
          gids (cond (= "create-graph" tname) []
                     (= "open-view" tname) (keep :graph [(scenes/saved-view (:id args))])
                     :else (filter schema/graph-id? (keep #(some-> (get args %) str schema/urn-base) [:graph :ontology])))]
      (some (fn [g] (let [r (if (access/on?) (access/role g who) (when-not (schema/session-id? g) :owner))]
                      ;; a view names its graph: of one the agent may not view, no view (open-view's own words)
                      (cond (nil? r) [(if (= "open-view" tname) (str "No view " (:id args) ".") (str "No graph " g " on this server (list-graphs).")) true]
                            (not (access/at-least? r need)) [(str "Your role on " g " is " (clojure.core/name r) ": " tname " needs " (clojure.core/name need) ".") true])))
            gids))))

(defn- call-tool [{:keys [name arguments]}]
  (let [[text error?] (if-let [t (first (filter #(= name (:name %)) (tools)))]
                        (or (refused name arguments)
                            (try (binding [graphs/*views?* (access/views? {:client *actor*})
                                           graphs/*making* (when (= "create-graph" name) (access/making {:client *actor*} (:graph arguments)))]
                                   ((:run t) (or arguments {})))
                                 (catch Exception e [(str "tool failed: " (ex-message e)) true])))
                        [(str "unknown tool " name) true])]
    (cond-> {:content [{:type "text" :text (str text)}]} error? (assoc :isError true))))

(defn handle
  "One JSON-RPC message (keywordized) → its response, or nil for a notification."
  [{:keys [id method params]}]
  (let [reply (fn [result] {:jsonrpc "2.0" :id id :result result})]
    (cond
      (nil? id) nil
      (= method "initialize")
      (reply {:protocolVersion (or (some #{(:protocolVersion params)} versions) (last versions))
              :capabilities {:tools {}}
              :serverInfo {:name "loretile" :version "0.1"}
              :instructions (str "Loretile's graphs: curated knowledge graphs, each typed by its ontology. "
                                 "list-graphs first, then describe-ontology, search-nodes and open-node on a graph's URN. "
                                 "A node marked STALE was written from a source that has since changed; a link marked «inferred» is a model's conclusion, not a quote. "
                                 "Each node and link says whether a person reviewed it since it last changed («reviewed by …» or «not reviewed»): what agents, imports and the API wrote is unreviewed until a person looks — say so when your answer leans on unreviewed nodes, and pass reviewed: true to list-nodes, search-nodes or list-edges to read only what a person checked."
                                 " People discuss nodes, links and the graph in conversations; questions a reading could not settle wait there as open conversations: list-conversations lists the open ones, search-conversations finds them by words and meaning («was this discussed?»), open-conversation reads one whole."
                                 (when (writes?) " Writes (change, create-graph, start-conversation, reply-to-conversation) are judged by the graph's rules like any author's edit and are visible to every user at once.")
                                 ;; the design principles (loretile.design): the same advice the in-app assistant gives
                                 "\n\nDESIGNING AN ONTOLOGY (check-model judges an ontology and names the principle a problem breaks):\n"
                                 (design/lines design/ontology :en)
                                 "\n\nFILLING A GRAPH (describe-ontology lists every type's fields; a write that misses a required one is refused):\n"
                                 (design/lines design/data :en))})
      (= method "ping") (reply {})
      (= method "tools/list") (reply {:tools (mapv #(select-keys % [:name :description :inputSchema]) (tools))})
      (= method "tools/call") (reply (call-tool params))
      :else {:jsonrpc "2.0" :id id :error {:code -32601 :message (str "method not found: " method)}})))

(defn respond
  "A POSTed body, parsed (a message or a batch of them; anything else is a
   parse error) → [status json-or-nil]: 202 with no body when it held only
   notifications."
  [msg]
  (do
    (if (not (or (map? msg) (sequential? msg)))
      [400 (json/write-str {:jsonrpc "2.0" :id nil :error {:code -32700 :message "parse error"}})]
      (let [out (if (map? msg) (handle msg) (not-empty (vec (keep handle msg))))]
        (if out [200 (json/write-str out)] [202 nil])))))
