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
      \"nodes\":  [{\"id\": \"join\", \"type\": \"concept\", \"title\": \"JOIN\", \"definition\": \"…\",
                  \"properties\": {\"owner\": \"platform\"}}],
      \"edges\":  [{\"from\": \"group-by\", \"relation\": \"requires\", \"to\": \"join\",
                  \"properties\": {\"weight\": 2}}],
      \"remove\": {\"nodes\": [\"x\"], \"edges\": [{\"from\": …, \"relation\": …, \"to\": …}]},
      \"base\":   1240,                           optional: refused (409) when the graph moved past it
      \"propose\": true,                          optional: as proposals for an author to review
      \"set\":    {\"title\": \"…\", \"search\": [\"owner\"], \"embed\": [\"description\"]},   optional: graph settings
      \"create\": {\"title\": \"…\", \"ontology\": \"learning\", \"search\": […], \"embed\": […]}}   optional: the graph is new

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
   POST /api/patch (main.clj) and MCP's `change` (mcp.clj)."
  (:require [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.schema :as schema]
            [loretile.server.graphs :as graphs]
            [loretile.typing :as typing])
  (:import (java.math BigInteger)
           (java.security MessageDigest)))

(def modes #{"merge" "replace" "snapshot"})

(def node-fields
  "A node's own fields in a patch, beside its id → the node's key. Values of
   `type` and `status` are names (keywords in an op)."
  {:type :kind :title :title :definition :definition :status :status :tags :tags
   :evidence :evidence :source-id :source-id :color :color :icon :icon :learnable :learnable?})

(def edge-fields
  "An edge's own fields beside from / relation / to → the edge's key: its
   status and the relation words an ontology edge carries."
  {:status :status :label :label :inverse :inverse :description :description
   :ordering :ordering? :acyclic :acyclic? :symmetric :symmetric?})

(def ^:private name-fields #{:kind :status})

(def ^:private keep-on-replace
  "What `replace` leaves on a node or edge whatever the patch says: the
   fold's own keys, the class, the identity."
  #{:id :is :version :changed-by :changed-at :added-by :stale? :provenance :from :to :type
    :concept-id :primary-concept-id :updated})

(defn- id? [x] (and (string? x) (not (str/blank? x))))
(defn- names? [x] (or (nil? x) (and (sequential? x) (every? id? x))))

(def ^:private settings
  "A graph's settings a patch may give (`set`, `create`) → its graph property."
  {:title :title :search :search-fields :embed :embed-fields})

(defn- settings-problem [m what]
  (cond
    (nil? m) nil
    (not (map? m)) (str what " is an object")
    (seq (remove (set (concat (keys settings) [:ontology])) (keys m)))
    (str "unknown " what " field " (name (first (remove (set (concat (keys settings) [:ontology])) (keys m)))))
    (and (= what "set") (contains? m :ontology) (not= "latest" (:ontology m)))
    "set.ontology is \"latest\": the graph takes its ontology graph's current copy"
    (not (and (names? (:search m)) (names? (:embed m)))) (str what ".search and " what ".embed are lists of property names")
    (and (contains? m :title) (not (id? (:title m)))) (str what ".title is a text")))

(defn- settings-op
  "`set` (or `create`'s settings) as a graph-set op, or nil."
  [m]
  (let [a (into {} (for [[k p] settings :when (contains? m k)] [p (get m k)]))]
    (when (seq a) [:graph-set a])))
(defn- keyed? [x] (and (map? x) (id? (:type x)) (some? (:key x)) (= #{:type :key} (set (keys x)))))
(defn- end? [x] (or (id? x) (keyed? x)))
(defn- edge? [e] (and (map? e) (end? (:from e)) (id? (:relation e)) (end? (:to e))))

(defn- field-problem
  "Why item `m` (a node or an edge) carries a field it may not, or nil:
   `own` its own fields, `ident` its identity. Its free properties may have
   any name: they live apart from its own fields (:properties)."
  [m own ident what]
  (let [props (:properties m)
        stray (remove (into ident (cons :properties (keys own))) (keys m))]
    (cond
      (seq stray) (str "unknown field " (name (first stray)) " on " what ": free properties go in \"properties\"")
      (and (some? props) (not (map? props))) (str "\"properties\" of " what " is an object"))))

(defn problem
  "Why `p` (keywordized JSON) is no patch, or nil."
  [{:keys [nodes edges mode] rm :remove :as p}]
  (cond
    (and mode (not (modes mode))) "\"mode\" is merge, replace or snapshot"
    (not (every? #(and (map? %) (or (id? (:id %)) (and (nil? (:id %)) (id? (:type %)) (map? (:properties %))))) nodes))
    "every node needs an \"id\" — or its \"type\" and, in \"properties\", the field that identifies a node of it"
    (not (every? edge? edges)) "every edge needs \"from\", \"relation\" and \"to\" — an end is a node id, or {\"type\": …, \"key\": …} naming it by its type's identity"
    :else
    (or (settings-problem (:set p) "set")
        (settings-problem (:create p) "create")
        (some #(field-problem % node-fields #{:id} (str "node " (or (:id %) (:type %)))) nodes)
        (some #(field-problem % edge-fields #{:from :relation :to} "an edge") edges)
        (cond
          (not (every? id? (:nodes rm))) "remove.nodes holds node ids"
          (not (every? edge? (:edges rm))) "every removed edge needs \"from\", \"relation\" and \"to\""
          (and (= "snapshot" mode) (or (seq (:nodes rm)) (seq (:edges rm))))
          "a snapshot removes what it does not name: no \"remove\" with it"
          (and (empty? nodes) (empty? edges) (empty? (:nodes rm)) (empty? (:edges rm)) (nil? (:create p)) (nil? (:set p))
               (not= "snapshot" mode))
          "nothing to change: nodes, edges or remove"))))

(defn- own+props
  "An item's own fields (`own`: patch name → key) and its free properties
   under :properties, as the op's map."
  [m own]
  (cond-> (into {} (for [[k v] m :let [f (own k)] :when f]
                     [f (if (and (name-fields f) (string? v)) (keyword v) v)]))
    (contains? m :properties) (assoc :properties (typing/json-props (:properties m)))))

(defn- replaced
  "`props` made the WHOLE of `current` (a node or edge as it stands, or nil):
   every own field and every property it has that `props` does not name,
   removed (nil)."
  [current props]
  (let [own (merge (into {} (for [k (keys current) :when (not (or (keep-on-replace k) (= :properties k) (contains? props k)))] [k nil]))
                   (dissoc props :properties))
        ps (merge (into {} (for [k (keys (:properties current)) :when (not (contains? (:properties props) k))] [k nil]))
                  (:properties props))]
    (cond-> own (seq ps) (assoc :properties ps))))

(defn- key-id
  "The node of type `kind` whose identity field holds `value`: its id — found
   through `keyed` — or, when there is none, the id it is given: «Type:value»,
   the same for every patch naming it, so a resend or a second patch finds
   it. {:error …} when the type has no identity, or two nodes share the key."
  [prof keyed kind value]
  (let [t (some #(when (= kind (:id %)) %) (:node-types prof))
        f (:identity t)]
    (cond
      (nil? t) {:error (str "no type " (name kind) " in the graph's ontology")}
      (not (string? f)) {:error (str "type " (name kind) " declares no identity: name its nodes by \"id\"")}
      (nil? value) {:error (str "a " (name kind) " named by its key needs \"" f "\" in its properties")}
      :else (let [ids (keyed kind f value)]
              (cond (< 1 (count ids)) {:error (str "nodes " (str/join ", " (take 5 ids)) " all have " f " = " (pr-str value) ": name the one meant by its id")}
                    (seq ids) (first ids)
                    :else (str (name kind) ":" (if (string? value) value (pr-str value))))))))

(defn- resolved
  "The patch with every node and edge end named by its type's identity given
   its id (`key-id`), or {:error …}."
  [{:keys [nodes edges] rm :remove :as p} prof keyed]
  (if-not (or (some #(nil? (:id %)) nodes) (some #(or (map? (:from %)) (map? (:to %))) (concat edges (:edges rm))))
    p
    (let [ident (fn [kind] (:identity (some #(when (= kind (:id %)) %) (:node-types prof))))
          ;; a node this patch names by its id is found by its key here too: it is not stored yet
          local (into {} (for [n nodes :when (:id n) :let [kind (some-> (:type n) keyword) f (ident kind)]
                               :when (and f (some? (get-in n [:properties (keyword f)])))]
                           [[kind (get (typing/json-props (:properties n)) f)] (:id n)]))
          keyed (fn [kind f value] (if-let [id (local [kind value])] [id] (keyed kind f value)))
          node-id (fn [n] (if (:id n) (:id n)
                            (let [kind (keyword (:type n))]
                              (key-id prof keyed kind (get (typing/json-props (:properties n)) (ident kind))))))
          end (fn [x] (if (map? x) (key-id prof keyed (keyword (:type x)) (:key x)) x))
          edge (fn [e] (let [f (end (:from e)) t (end (:to e))] (assoc e :from f :to t)))
          ns (mapv #(assoc % :id (node-id %)) nodes)
          es (mapv edge edges)
          rs (mapv edge (:edges rm))
          bad (some #(when (map? %) %) (concat (map :id ns) (mapcat (juxt :from :to) (concat es rs))))]
      (or bad (cond-> (assoc p :nodes ns :edges es) rm (assoc-in [:remove :edges] rs))))))

(defn- ->ops*
  [{:keys [nodes edges propose mode] rm :remove set-graph :set} {:keys [node edge kg]}]
  (let [status (if propose {:status :proposed :provenance :inferred-from-data} {:status :accepted})
        whole? (#{"replace" "snapshot"} mode)
        node-ops (for [{:keys [id] :as n} nodes
                       :let [props (merge status (own+props n node-fields))]]
                   [:node-set id (if whole? (replaced (node id) props) props)])
        edge-ops (for [{:keys [from relation to] :as e} edges
                       :let [rel (keyword relation)
                             props (merge status (own+props e edge-fields))]]
                   [:edge-set from rel to (if whole? (replaced (edge from rel to) props) props)])
        ;; a snapshot: every topic and edge it does not name goes (a topic with its material)
        [drop-edges drop-nodes]
        (if (= "snapshot" mode)
          (let [k @kg
                named (set (map :id nodes))
                named-edges (set (map (fn [{:keys [from relation to]}] [from (keyword relation) to]) edges))
                gone (set (remove named (keys (:concepts k))))
                material (for [[_ xs] (select-keys k [:objects :items]) [xid x] xs
                               :when (gone (or (:concept-id x) (:primary-concept-id x)))]
                           xid)]
            [(for [{:keys [from type to]} (:edges k)
                   :when (and (not= :grounded-in type) (not (named-edges [from type to])))]
               [:edge-remove from type to])
             (concat (for [x material] [:node-remove x]) (for [id (sort gone)] [:node-remove id]))])
          [nil nil])]
    (vec (concat
          ;; the graph's settings first: the rows below are indexed under them
          (some-> (settings-op set-graph) vector)
          (for [{:keys [from relation to]} (:edges rm)] [:edge-remove from (keyword relation) to])
          drop-edges
          node-ops
          edge-ops
          drop-nodes
          (for [id (:nodes rm)] [:node-remove id])))))

(defn ->ops
  "Patch `p`'s ops on the graph as it stands — `ctx` {:node (fn [id] node)
   :edge (fn [from rel to] edge) :profile :keyed (fn [kind field value] ids)
   :kg (delay folded-graph)}: edge removals, nodes, edges, then the material
   and topics a snapshot drops, node removals. Nodes and edge ends named by
   their type's identity are found (or given their id) first; {:error …}
   when one cannot be."
  [p {:keys [profile keyed] :as ctx}]
  (let [p (resolved p profile (or keyed (constantly nil)))]
    (if (:error p) p (->ops* p ctx))))

(defn creation
  "The ops that start a graph titled `title` on `ontology` — \"learning\"
   (default), \"ontology\" (it describes types), or an ontology graph's URN
   (a copy of its vocabulary, `fold/ontology-copy-op`) — with its search
   settings (`search`, `embed`), or {:error …}. Read BEFORE the new graph's
   lock: it reads the ontology graph."
  [{:keys [title ontology search embed]}]
  (let [ontology (if (str/blank? ontology) "learning" ontology)
        o (when-not (#{"learning" fold/types-ontology} ontology) (graphs/kg-of ontology))
        copy (when o (fold/ontology-copy-op (:kg o) ontology (:last-id o)))]
    (cond
      (str/blank? title) {:error "a new graph needs a title"}
      (and (not (#{"learning" fold/types-ontology} ontology)) (nil? o)) {:error (str "no graph " ontology " on this server")}
      (and o (nil? copy)) {:error (str ontology " is not a whole ontology yet: it needs at least one type, and no problems")}
      :else (cond-> [[:graph-set (cond-> {:title title}
                                   (= fold/types-ontology ontology) (assoc :ontology ontology)
                                   search (assoc :search-fields search)
                                   embed (assoc :embed-fields embed))]]
              copy (conj copy)))))

(defn- latest-copy
  "The op that moves graph `gid` to its ontology graph's current copy
   (`fold/ontology-copy-op` at that graph's head) — judged on the data as a
   migration: a field newly required that nodes lack is refused, naming
   them — or {:error …}."
  [gid]
  (let [oid (:ontology (some #(when (= gid (:id %)) %) (graphs/list-graphs)))
        o (when (schema/graph-id? oid) (graphs/kg-of oid))]
    (cond
      (not (schema/graph-id? oid)) {:error (str gid " is on no ontology graph: nothing to update")}
      (nil? o) {:error (str "its ontology graph " oid " is not on this server")}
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
        latest (when (= "latest" (get-in p [:set :ontology])) (latest-copy gid))]
    (cond
      (not (schema/graph-id? gid)) [400 {:error "\"graph\" names the graph by its URN: urn:<namespace>:<name>[:<name>…]"}]
      (problem p) [400 {:error (problem p)}]
      (not (id? id)) [400 {:error "a patch needs an \"id\": the request's own id, so a resend is never stored twice"}]
      (and (:base p) (not (integer? (:base p)))) [400 {:error "base is an event count"}]
      (:error made) [400 made]
      (:error latest) [400 latest]
      :else
      (let [now (System/currentTimeMillis)
            exists? (graphs/exists? gid)
            e {:ev/id id :ev/ns gid :ev/actor actor :ev/ts now :ev/recorded now :ev/type :change
               :ev/request (request-hash p)}
            r (if (and (not exists?) (nil? made) (not (graphs/deleted? gid)))
                {:status 404 :error (str "no graph " gid " — send \"create\" to start it")}
                (graphs/patch! gid e (:base p) (not exists?)
                               (fn [ctx]
                                 ;; the profile the patch's nodes meet: a new graph's copy, a moved one's latest
                                 (let [copy (some (fn [[op a]] (when (= :graph-set op) (:ontology-copy a))) (concat (when-not exists? made) (when latest [latest])))
                                       ops (->ops p (cond-> ctx copy (assoc :profile copy)))]
                                   (if (:error ops) ops (vec (concat (when-not exists? made) (when latest [latest]) ops)))))))]
        (cond
          (:duplicate r) [200 {:stored false :head (:head r) :seq (:seq r)}]
          (:error r) [(or (:status r) 422) (cond-> {:error (let [x (:error r)] (if (map? x) (:error x) x))}
                                             (map? (:error r)) (assoc :detail (:detail (:error r)))
                                             (:event r) (assoc :event (:event r))
                                             (:head r) (assoc :head (:head r)))]
          (:empty r) [200 {:stored false :head (:head r) :seq (:seq r) :unchanged true}]
          :else [200 {:stored true :head (:head r) :seq (:seq r)}])))))

;; --- the feed: what changed, in the patch's own shape ---------------------------------

(defn- ->json-item
  "A node or edge as a patch names it: its own fields under their patch
   names (`own`), values that are names as text, its free properties."
  [x own]
  (cond-> (into {} (for [[pk k] own :let [v (get x k)] :when (some? v)] [pk (if (keyword? v) (name v) v)]))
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
             (assoc (->json-item (second (gs/row->node class data)) node-fields) :id id))
        es (for [[status data] edges :when (#{"accepted" "proposed"} status)
                 :let [e (gs/row->edge data)] :when (not= :grounded-in (:type e))]
             (merge {:from (:from e) :relation (name (:type e)) :to (:to e)} (->json-item e edge-fields)))
        current (set (map (juxt :from :relation :to) es))]
    {:graph gid :since since :head head :lastId last-id :more (boolean more)
     :nodes (vec ns) :edges (vec es)
     :removed {:nodes (vec removed)
               :edges (vec (distinct (for [[f t to status] removed-edges
                                           :let [rel (str/replace-first (str t) #"^:" "")]
                                           :when (and (#{"accepted" "proposed"} status) (not= "grounded-in" rel)
                                                      (not (current [f rel to])))]
                                       {:from f :relation rel :to to})))}}))

