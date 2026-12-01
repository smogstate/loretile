(ns loretile.server.mcp
  "MCP for agents, over the server's graphs: POST /api/mcp, MCP's Streamable
   HTTP transport answering in plain JSON (no SSE stream: GET is 405). The
   read tools are `graph-tools/tools` — the ones the stdio server offers over
   a log.edn — each taking the graph's URN, plus `list-graphs`;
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
            [loretile.schema :as schema]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.patch :as patch]))

(def versions "The protocol versions this server speaks, newest last." ["2025-03-26" "2025-06-18"])

(def ^:dynamic *actor*
  "Who is writing: the agent's name from [:mcp :clients] (main/client), or
   \"mcp\" for the single [:mcp :token]."
  "mcp")

(def max-body "bytes of one request" (* 1024 1024))

(defn- writes? [] (true? (config/get-in-config [:mcp :writes])))

;; --- tools ----------------------------------------------------------------------------

(def ^:private graph-arg {:type "string" :description "the graph's URN (from list-graphs)"})

(defn- on-graph
  "A read tool of graph-tools, taking the graph's URN."
  [tool]
  (-> tool
      (assoc-in [:inputSchema :properties :graph] graph-arg)
      (update-in [:inputSchema :required] #(vec (cons "graph" %)))))

(defn- search-run
  "search-nodes by the server's search (FTS, and vectors when a model makes
   them); words in memory when the store finds no topic."
  [gid]
  (fn [kg {:keys [query mode]} _]
    (or (gt/format-hits kg nil (for [[id class _ short parent] (graphs/search gid query 30 mode)]
                                 {:id id :class class :short short :parent parent}))
        (gt/search-nodes kg nil query nil mode))))

(defn- list-graphs-text []
  (let [gs (graphs/list-graphs)]
    (if (empty? gs)
      "No graphs on this server yet."
      (str/join "\n" (for [{:keys [id title ontology events archived]} (sort-by :id gs)]
                       (str id " — " (or title "(untitled)")
                            (cond (= ontology fold/types-ontology) " [an ontology: types and relations]"
                                  (seq ontology) (str " [ontology: " ontology "]"))
                            " · " events " events" (when archived " · archived")))))))

(def ^:private patch-schema
  "The patch (loretile.server.patch) as MCP arguments."
  {:mode {:type "string" :enum ["merge" "replace" "snapshot"]
          :description "merge (default): the fields and properties sent replace those, null removes one, the rest stay; replace: each node and edge sent becomes exactly what you send; snapshot: replace, and every node and edge you do not send is removed"}
   :nodes {:type "array" :description "nodes to add or update: {\"id\", \"type\" (a node type from describe-ontology), \"title\", \"definition\", \"properties\": {free properties}} — or, for a type with an identity (\"identified by\" in describe-ontology), no id: the node is found by that field in its properties, or created"
           :items {:type "object" :properties {:id {:type "string"} :type {:type "string"} :title {:type "string"} :definition {:type "string"}
                                               :properties {:type "object"}}}}
   :edges {:type "array" :description "edges to add: {\"from\", \"relation\" (a relation id from describe-ontology), \"to\", \"properties\": {…}} — an end is a node id, or {\"type\", \"key\"} naming a node by its type's identity"
           :items {:type "object" :properties {:from {} :relation {:type "string"} :to {} :properties {:type "object"}}
                   :required ["from" "relation" "to"]}}
   :remove {:type "object" :description "{\"nodes\": [ids], \"edges\": [{\"from\", \"relation\", \"to\"}]}"}
   :propose {:type "boolean" :description "as proposals for an author to review in the app, not straight into the graph"}
   :base {:type "number" :description "the graph's event count you read; refused if it moved since"}
   :set {:type "object" :description "graph settings: {\"title\", \"search\": [property names full-text search indexes], \"embed\": [property names that go into vectors], \"ontology\": \"latest\" (take the ontology graph's current copy — refused, naming the nodes, when they no longer fit)} — changing search or embed re-indexes the graph"}})

(defn- answer
  "patch/apply!'s [status body] as a tool's [text error?]."
  [gid [status body]]
  (if (= 200 status)
    [(str (cond (:stored body) "Stored in " (:unchanged body) "Nothing to change in " :else "Already stored (a resend) in ")
          gid ": the graph has " (:head body) " events.") false]
    [(str "Refused, nothing stored: " (name (:error body)) (some->> (:detail body) pr-str (str " "))
          (when (:event body) (str " (event " (:event body) ")"))) true]))

(def ^:private write-tools
  [{:name "change"
    :description "Change a graph: nodes and edges to add or update, and removals — one change, judged by the graph's rules (types, relations, no cycles in an ordering relation, …) exactly like an author's edit in the app: stored whole or refused whole with the reason. Open the nodes you change first."
    :inputSchema {:type "object" :properties (assoc patch-schema :graph graph-arg) :required ["graph"]}
    :run (fn [{:keys [graph] :as args}]
           (if-not (graphs/exists? graph)
             [(str "No graph " graph " on this server (list-graphs).") true]
             (answer graph (patch/apply! (-> args (dissoc :create) (assoc :id (str (random-uuid)))) *actor*))))}
   {:name "create-graph"
    :description "Create a graph: its URN (urn:<namespace>:<name>[:<name>…], e.g. urn:acme:architecture:prod — not taken), a title, and its ontology: \"learning\" (the default: topics, prerequisites, material), \"ontology\" (the graph describes types and relations for other graphs), or the URN of an ontology graph on this server (the new graph takes a copy of its types and relations)."
    :inputSchema {:type "object" :properties {:graph {:type "string" :description "the new graph's URN"}
                                              :title {:type "string"}
                                              :ontology {:type "string" :description "\"learning\", \"ontology\" or an ontology graph's URN"}
                                              :search {:type "array" :items {:type "string"} :description "property names full-text search indexes beside the nodes' own words"}
                                              :embed {:type "array" :items {:type "string"} :description "property names that go into the nodes' vectors too (prose, not codes)"}}
                  :required ["graph" "title"]}
    :run (fn [{:keys [graph title ontology search embed]}]
           (cond
             (not (schema/graph-id? graph)) ["A graph id is a URN: urn:<namespace>:<name>[:<name>…], e.g. urn:acme:architecture:prod." true]
             (graphs/deleted? graph) [(str graph " belonged to a deleted graph: it is never used again.") true]
             (graphs/exists? graph) [(str graph " is taken.") true]
             :else (answer graph (patch/apply! {:graph graph :id (str (random-uuid))
                                                          :create (cond-> {:title title :ontology ontology} search (assoc :search search) embed (assoc :embed embed))} *actor*))))}])

(defn- tools
  "What this server offers now: list-graphs, the read tools on a graph (no
   source documents here), the write tools with [:mcp :writes]."
  []
  (concat [{:name "list-graphs"
            :description "Every graph on this server: its URN, title, ontology, size. Call first; every other tool takes a graph's URN."
            :inputSchema {:type "object" :properties {}}
            :run (fn [_] [(list-graphs-text) false])}]
          (for [t gt/tools :when (not (:sources? t))]
            (let [t (on-graph t)]
              (assoc t :run (fn [{:keys [graph] :as args}]
                              (if-let [{kg :kg} (when (schema/graph-id? graph) (graphs/kg-of graph))]
                                [((if (= "search-nodes" (:name t)) (search-run graph) (:run t)) kg (dissoc args :graph) {}) false]
                                [(str "No graph " graph " on this server (list-graphs).") true])))))
          (when (writes?) write-tools)))

;; --- JSON-RPC -----------------------------------------------------------------------

(defn- call-tool [{:keys [name arguments]}]
  (let [[text error?] (if-let [t (first (filter #(= name (:name %)) (tools)))]
                        (try ((:run t) (or arguments {}))
                             (catch Exception e [(str "tool failed: " (ex-message e)) true]))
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
                                 "A node marked STALE was written from a source that has since changed; a link marked «inferred» is a model's conclusion, not a quote."
                                 (when (writes?) " Writes (change, create-graph) are judged by the graph's rules like any author's edit and are visible to every user at once.")
                                 ;; the design principles (loretile.design): the same advice the in-app assistant gives
                                 "\n\nDESIGNING AN ONTOLOGY (check-model judges a model and names the principle a problem breaks):\n"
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
