(ns loretile.server.patch
  "Writes from outside in plain JSON (Denis 2026-11-30: «client wants nodes
   and edges appended without knowing the fold or events»). A PATCH names
   nodes and edges; the server turns it into ONE `change` event — the one
   write path — judged by the graph's rules like an author's edit: stored
   whole or refused whole.

     {\"graph\": \"urn:acme:architecture:prod\",  the graph — in the body, never the URL: a
                                               queue message is a whole request
      \"id\": \"…\",                              the request id = the event id: a resend is skipped
      \"mode\": \"merge\",                        merge (default) · replace · snapshot
      \"nodes\":  [{\"id\": \"join\", \"type\": \"Concept\", \"title\": \"JOIN\", \"definition\": \"…\",
                  \"properties\": {\"owner\": \"platform\"}}],
      \"edges\":  [{\"from\": \"group-by\", \"relation\": \"requires\", \"to\": \"join\",
                  \"properties\": {\"weight\": 2}}],
      \"remove\": {\"nodes\": [\"x\"], \"edges\": [{\"from\": …, \"relation\": …, \"to\": …}]},
      \"base\":   1240,                           optional: refused (409) when the graph moved past it
      \"propose\": true,                          optional: as proposals for an author to review
      \"set\":    {\"title\": \"…\", \"search\": [\"owner\"], \"embed\": [\"description\"]},   optional: graph settings
      \"create\": {\"title\": \"…\", \"ontology\": \"urn:…\", \"search\": […], \"embed\": […]}}   optional: the graph is new

   A node's own fields sit beside its id (`node-fields`); its free
   properties in `properties` — a field of its own there is refused, and so
   is any other field beside the id. MODES (Denis 2026-11-30): `merge` — the
   fields and properties sent replace those, null removes one, the rest
   stay; `replace` — each node and edge sent becomes exactly what the patch
   says (what it does not name is removed); `snapshot` — `replace`, and the
   patch is the WHOLE graph: every topic and edge it does not name is removed
   (a topic with its material). A node or edge named is in the graph (status
   accepted, as an author's accept writes it). SEARCH FIELDS (Denis 2026-11-30):
   `search` names the properties full-text search indexes beside a node's
   own words (a column of their own, weighted between title and the rest);
   `embed` those that go into its vector too — graph properties
   :search-fields / :embed-fields, set at `create` or by `set`; changing them
   re-indexes the graph in the same transaction. The patch is translated under
   the graph's lock (replace and snapshot read the graph as it stands), and
   its event keeps the request's hash (:ev/request): a resend is told by it.
   POST /api/patch (main.clj) and MCP's `change` (mcp.clj). The translation
   — shapes, modes, nodes named by key, ops — is loretile.patch (cljc), which
   VALIDATES too (`validate` here: POST /api/validate, MCP's validate-json)."
  (:require [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.patch :as lp]
            [loretile.schema :as schema]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.projection :as proj]
            [loretile.typing :as typing])
  (:import (java.math BigInteger)
           (java.security MessageDigest)))

(defn creation
  "The ops that start a graph titled `title` on `ontology` — an ontology
   graph's URN (a copy of its vocabulary, `fold/ontology-copy-op`; default
   the Learning model, `fold/learning-model-id`) or \"ontology\" (it
   describes types) — with its search
   settings (`search`, `embed`), or {:error …}. Read BEFORE the new graph's
   lock (graphs/asked): it reads the ontology graph. One the writer may not view
   (graphs/viewed?) is no graph on this server, in the same words. JSON that is
   no text in either's place: refused (:status 422)."
  [{:keys [title ontology search embed]}]
  (let [text? (every? #(or (nil? %) (string? %)) [title ontology])
        ontology (if (and text? (str/blank? ontology)) fold/learning-model-id ontology)
        o (when (and text? (not= fold/types-ontology ontology)) (graphs/viewed-kg ontology))
        copy (when o (fold/ontology-copy-op (:kg o) ontology (:last-id o)))]
    (cond
      (not text?) {:status 422 :error "\"title\" and \"ontology\" of a new graph are texts"}
      (str/blank? title) {:error "a new graph needs a title"}
      (and (not= fold/types-ontology ontology) (nil? o)) {:error (str "no graph " ontology " on this server")}
      (and o (nil? copy)) {:error (str ontology " is not a whole ontology yet: it needs at least one type, and no problems")}
      :else (cond-> [[:graph-set (cond-> {:title title}
                                   (= fold/types-ontology ontology) (assoc :ontology ontology)
                                   search (assoc :search-fields search)
                                   embed (assoc :embed-fields embed))]]
              copy (conj copy)))))

(defn- latest-copy
  "The op that moves graph `gid` to its ontology graph's current copy — `to`
   \"latest\" — or onto ANOTHER ontology graph, `to` its URN (2026-12-06)
   (`fold/ontology-copy-op` at that graph's head) — judged on the data as a
   migration: a type the model lacks (the patch's nodes retype them), a
   field newly required that nodes lack is refused, naming them — or
   {:error …}: one the writer may not view, unless the graph is on it (and is
   given its changes: graphs/cut-off?), is not on this server."
  [gid to]
  (let [on (when (schema/graph-id? gid) (get-in (graphs/heads gid) [:graph :ontology]))
        oid (if (= "latest" to) on to)
        o (when (schema/graph-id? oid) (if (and (= oid on) (not (graphs/cut-off? gid))) (graphs/kg-of oid) (graphs/viewed-kg oid)))]
    (cond
      (not (schema/graph-id? oid)) {:error (str gid " is on no ontology graph: nothing to update")}
      (nil? o) {:error (str "its ontology graph " oid " is not on this server")}
      (not (:ontology-graph? (:kg o))) {:error (str oid " is a data graph, not an ontology graph")}
      :else (or (fold/ontology-copy-op (:kg o) oid (:last-id o))
                {:error (str oid " is not a whole ontology: a type at least, and no problems")}))))

(defn- canon [x]
  (cond (map? x) (into (sorted-map) (for [[k v] x] [k (canon v)]))
        (sequential? x) (mapv canon x)
        :else x))

(defn request-hash
  "The patch as sent, hashed: kept on its event (:ev/request) so a resend —
   the same id, the same patch — is told from the same id reused for another."
  [p]
  (let [md (MessageDigest/getInstance "SHA-256")]
    (subs (format "%064x" (BigInteger. 1 (.digest md (.getBytes ^String (pr-str (canon p)) "UTF-8")))) 0 32)))

(defn apply!
  "Patch `p` (keywordized JSON: its :graph, its :id — the event's) written by
   `actor` → [status body]: 200 {:stored true|false :head :seq} (false: this id
   was stored before — a resend), or an error {:error :detail? :event?} with
   400 (no patch), 404 (no such graph, no `create`), 409 (the URN taken, the
   id reused for another patch, the graph past `base`), 410 (deleted), 422
   (the graph's rules refused it: nothing stored)."
  [p actor]
  (let [p (if (map? p) p {})
        {gid :graph id :id} p
        made (when (map? (:create p)) (creation (:create p)))
        ;; set.ontology "latest": the copy of the graph's ontology graph as it stands,
        ;; read before the graph's lock (it reads the ontology graph)
        latest (when-let [to (get-in p [:set :ontology])] (latest-copy gid to))]
    (cond
      (not (schema/graph-id? gid)) [400 {:error "\"graph\" names the graph by its URN: urn:<namespace>:<name>[:<name>…]"}]
      (lp/problem p) [400 {:error (lp/problem p)}]
      (not (lp/id? id)) [400 {:error "a patch needs an \"id\": the request's own id, so a resend is never stored twice"}]
      (and (:base p) (not (integer? (:base p)))) [400 {:error "base is an event count"}]
      (:error made) [(:status made 400) (dissoc made :status)]
      (:error latest) [400 latest]
      :else
      (let [now (System/currentTimeMillis)
            exists? (graphs/exists? gid)
            ;; what puts the graph on an ontology: a new graph's start, a move to another or the latest
            onto (vec (concat (when-not exists? made) (when latest [latest])))
            e {:ev/id id :ev/ns gid :ev/actor actor :ev/ts now :ev/recorded now :ev/type :change
               :ev/request (request-hash p) :ops onto}
            r (if (and (not exists?) (nil? made) (not (graphs/deleted? gid)))
                {:status 404 :error (str "no graph " gid " — send \"create\" to start it")}
                (graphs/patch! gid e (:base p) (not exists?)
                               ;; the profile the patch's nodes meet: a new graph's copy, a moved one's latest
                               (let [copy (some (fn [[op a]] (when (= :graph-set op) (:ontology-copy a))) onto)]
                                 #(lp/->ops p (cond-> % copy (assoc :profile copy))))))]
        (cond
          (:duplicate r) [200 {:stored false :head (:head r) :seq (:seq r)}]
          (:error r) [(or (:status r) 422) (cond-> {:error (let [x (:error r)] (if (map? x) (:error x) x))}
                                             (map? (:error r)) (assoc :detail (:detail (:error r)))
                                             (:event r) (assoc :event (:event r))
                                             (:head r) (assoc :head (:head r)))]
          (:empty r) [200 {:stored false :head (:head r) :seq (:seq r) :unchanged true}]
          :else [200 {:stored true :head (:head r) :seq (:seq r)}])))))

;; --- validation: every problem, nothing written ---------------------------------------

(defn validate
  "POST /api/validate and MCP's validate-json: request `p` (keywordized
   JSON) → [status body]: 200 with `loretile.patch/validate`'s answer —
   against ontology graph `ontology` alone (a scratch graph holding its copy:
   edges only among the nodes sent) or data graph `graph` as it stands (its
   projection's rows, read under its lock for as long as the read takes:
   edges to its nodes, its links counted, its identities taken) — or 400 (no
   validation, or a data graph named as an ontology), 404 (no such graph),
   410 (deleted). Nothing is written."
  [p]
  (let [p (if (map? p) p {})
        {gid :graph oid :ontology} p
        id (or gid oid)]
    (cond
      (lp/validation-problem p) [400 {:error (lp/validation-problem p)}]
      (not (schema/graph-id? id)) [400 {:error (str "\"graph\" or \"ontology\" names it by its URN: urn:<namespace>:<name>[:<name>…] — " lp/shapes)}]
      (graphs/deleted? id) [410 {:error (str "graph " id " was deleted")}]
      oid (let [o (graphs/kg-of oid)
                s (when (:ontology-graph? (:kg o)) (lp/scratch (:kg o) oid (:last-id o)))]
            (cond (nil? o) [404 {:error (str "no graph " oid)}]
                  (nil? s) [400 {:error (str oid " is a data graph: name it as \"graph\" (its ontology and its nodes), or name its ontology graph")}]
                  (:error s) [400 s]
                  :else [200 (lp/validate p (fold/map-reader s))]))
      :else (or (graphs/with-reader gid #(vector 200 (lp/validate p %)))
                [404 {:error (str "no graph " gid)}]))))

(defn schema
  "POST /api/schema and MCP's get-schema: {graph | ontology, type?,
   version?} → [status body]: the ontology as one JSON Schema document
   (`loretile.patch/json-schema`: a patch's nodes and edges, every type's and
   relation's properties, `x-version`) — of data graph `graph`'s copy (an
   ontology graph named so: its vocabulary as written) or of ontology graph
   `ontology` as a data graph would take it; with `type`, that type's
   properties alone (and the version); `version` the client's: when it is
   current, {:unchanged true :version} — a cheap check: a data graph's copy
   read off the projection's heads, no graph built (an ontology graph, small,
   is). 400 (a bad request, a data graph
   named as an ontology, an ontology not whole), 404, 410."
  [p]
  (let [p (if (map? p) p {})
        {gid :graph oid :ontology type :type version :version} p
        id (or gid oid)
        h (when (and (schema/graph-id? id) (not (graphs/deleted? id))) (graphs/heads id))
        ;; an ontology graph's types are its rows, not its heads: it is built (it is small)
        okg (when (:ontology-graph? h) (:kg (graphs/kg-of id)))
        prof (cond (nil? h) nil
                   oid (some-> okg (fold/ontology-copy-op oid nil) second :ontology-copy)
                   okg (fold/defined okg)
                   :else (fold/defined h))]
    (cond
      (and gid oid) [400 {:error "name the graph or the ontology, not both"}]
      (not (schema/graph-id? id)) [400 {:error "\"graph\" (a data graph) or \"ontology\" (an ontology graph) names it by its URN"}]
      (not (or (nil? type) (lp/id? type))) [400 {:error "\"type\" names a node type of the ontology"}]
      (not (or (nil? version) (string? version))) [400 {:error "\"version\" is the x-version of the schema you hold"}]
      (graphs/deleted? id) [410 {:error (str "graph " id " was deleted")}]
      (nil? h) [404 {:error (str "no graph " id)}]
      (and oid (not (:ontology-graph? h))) [400 {:error (str oid " is a data graph: name it as \"graph\", or name its ontology graph")}]
      (nil? prof) [400 {:error (str oid " is not a whole ontology yet: it needs at least one type, and no problems")}]
      :else (let [doc (lp/json-schema prof)
                  v (get doc "x-version")]
              (cond
                (= version v) [200 {:unchanged true :version v}]
                type (if-let [s (typing/json-schema prof (keyword type))]
                       [200 (assoc s "x-version" v)]
                       [404 {:error (str "no type " type " in the graph's ontology")}])
                :else [200 doc])))))

;; --- the feed: what changed, in the patch's own shape ---------------------------------

(defn- ->json-item
  "A node or edge as a patch names it: its own fields under their patch
   names (`own`), values that are names as text, its free properties."
  [x own]
  (cond-> (into {} (for [[pk k] own :let [v (get x k)] :when (some? v)] [pk (if (keyword? v) (typing/key-name v) v)]))
    (seq (:properties x)) (assoc :properties (:properties x))))

(def feed-limit
  "Row changes one answer of the feed carries at most (more: read on from its
   `head`) — `since: 0` on a 100 000-topic graph is not built in memory at once."
  10000)

(defn feed
  "What changed in graph `gid` after event `since` (0: everything), in the
   shape a patch sends — so another system reads what it would write:
   {:graph :since :head :lastId :more :nodes [{:id :type :title … :properties}]
    :edges [{:from :relation :to … :properties}]
    :removed {:nodes [id] :edges [{:from :relation :to}]}}. Topics and their
   proposals, and the links between them; material, sources and the rest are
   the app's. One page: as far as `limit` (at most `feed-limit`) row changes
   reach, whole events — :head is where it reached, :more says the graph is
   past it, :lastId is given on the last page. Read it again from `head` for
   what comes next."
  [gid since & [limit]]
  (let [limit (min feed-limit (max 1 (or limit feed-limit)))
        {:keys [head last-id more nodes removed edges removed-edges]} (graphs/delta-since gid since limit)
        ns (for [[id class data] nodes :when (#{"concepts" "proposals"} class)]
             (assoc (->json-item (second (gs/row->node class data)) lp/node-fields) :id id))
        es (for [[status data] edges :when (#{"accepted" "proposed"} status)
                 :let [e (gs/row->edge data)] :when (not= :grounded-in (:type e))]
             (merge {:from (:from e) :relation (typing/key-name (:type e)) :to (:to e)} (->json-item e lp/edge-fields)))
        current (set (map (juxt :from :relation :to) es))]
    {:graph gid :since since :head head :lastId last-id :more (boolean more)
     :nodes (vec ns) :edges (vec es)
     :removed {:nodes (vec removed)
               :edges (vec (distinct (for [[f t to status] removed-edges
                                           :let [rel (str/replace-first (str t) #"^:" "")]
                                           :when (and (#{"accepted" "proposed"} status) (not= "grounded-in" rel)
                                                      (not (current [f rel to])))]
                                       {:from f :relation rel :to to})))}}))

;; --- E17: the event-level feed (wiki/Flow.md § 8a, § 14) ----------------------------

(def event-feed-limit "Events one answer of the event feed carries at most." 1000)

(defn- touched
  "{id {:id :set? :removed?}} of the nodes event `e`'s ops write: the free properties each node-set SETS (a merge:
   the fields named, null removing one), a node removed."
  [e]
  (reduce (fn [m [op a b]]
            (case op
              :node-set (update m a #(cond-> (assoc % :id a)
                                       (seq (:properties b)) (update :set merge (:properties b))
                                       (:kind b) (assoc :kind (:kind b))))
              :node-remove (assoc m a {:id a :removed true})
              m))
          {} (when (vector? (:ops e)) (:ops e))))

(defn event-feed
  "E17 — graph `gid`'s EVENTS after batch `after` (0: all), one by one, for a system that reacts to changes (Flow's
   entity workflows): {:graph :after :head :more :events [{:batch :id :actor :recorded
   :nodes [{:id :type :set {field value} :removed?}]}]} — each event's id, who wrote it, when it was TAKEN IN
   (`:ev/recorded`), and per node it touched its type and the properties it set (a personal field's value is its
   vault reference: no value leaves the vault). `types` (names as a patch gives them): only nodes of those types,
   only events touching one. Read on from :head. A node's type is the op's, else its current row's (a removed
   node's: none). ponytail: reads every batch after `after` before it cuts the page — a subscriber polls often;
   a LIMIT in the events table when backlogs are long."
  [gid after types & [limit]]
  (let [limit (min event-feed-limit (max 1 (or limit event-feed-limit)))
        bs (events/batches-after (graphs/event-store) gid after)
        ;; whole batches (read on from a batch: never half of one), at least one
        kept (loop [[b & more] bs n 0 acc []] (if (and b (or (empty? acc) (< (+ n (count (second b))) limit))) (recur more (+ n (count (second b))) (conj acc b)) acc))
        page (for [[n es] kept e es] [n e])
        ts (graphs/read-graph gid (fn [db _] (proj/data-at db gid (distinct (mapcat (comp keys touched second) page)) nil)))
        type-of (fn [{:keys [id kind]}]
                  (some-> (or kind (some-> (get ts id) gs/<-json :kind)) typing/key-name))
        want (when (seq types) (set types))
        out (for [[n e] page
                  :let [ns (for [x (vals (touched e)) :let [t (type-of x)] :when (or (nil? want) (want t))]
                             (cond-> {:id (:id x) :type t}
                               (:set x) (assoc :set (:set x))
                               (:removed x) (assoc :removed true)))]
                  :when (seq ns)]
              {:batch n :id (:ev/id e) :actor (:ev/actor e) :recorded (:ev/recorded e) :nodes (vec (sort-by :id ns))})]
    {:graph gid :after after :head (if (seq kept) (first (last kept)) after)
     :more (> (count bs) (count kept)) :events (vec out)}))
