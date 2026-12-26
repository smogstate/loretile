(ns loretile.patch
  "JSON nodes and edges → ONE `change` (Denis 2026-11-30: «client wants nodes
   and edges appended without knowing the fold or events»): the translation
   a PATCH goes through — POST /api/patch and MCP's `change`
   (loretile.server.patch writes it) — and VALIDATION (Denis 2026-12-03: «I
   want to validate json against ontology»): the same translation judged by
   the same write check (`fold/every-problem`, the guard listing every
   problem), nothing written — POST /api/validate and MCP's validate-json,
   on the server and in the stdio server alike.

   A node's own fields sit beside its id (`node-fields`); its free
   properties in `properties` — a field of its own there is refused, and so
   is any other field beside the id. A node or an edge end may be named by
   its type's identity ({type, key}) instead of an id (`key-id`)."
  (:require [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.profile :as profile]
            [loretile.schema :as schema]
            [loretile.typing :as typing]))

(def modes #{"merge" "replace" "snapshot"})

(def node-fields
  "A node's own fields in a patch, beside its id → the node's key. Values of
   `type` and `status` are names (keywords in an op)."
  {:type :kind :title :title :definition :definition :status :status :tags :tags
   :evidence :evidence :source-id :source-id :color :color :icon :icon})

(def edge-fields
  "An edge's own fields beside from / relation / to → the edge's key: its
   status and the relation words an ontology edge carries."
  {:status :status :label :label :inverse :inverse :description :description
   :ordering :ordering? :acyclic :acyclic? :symmetric :symmetric?})

(def ^:private name-fields #{:kind :status})

(def ^:private keep-on-replace
  "What `replace` leaves on a node or edge whatever the patch says: the
   fold's own keys, the class, the identity — and an include's mark (the write
   is then refused as read-only, not as an unknown key)."
  #{:id :is :version :changed-by :changed-at :added-by :stale? :reviewed :provenance :from :to :type
    :concept-id :primary-concept-id :updated :included-from})

(defn id? [x] (and (string? x) (not (str/blank? x))))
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
    (and (= what "set") (contains? m :ontology) (not= "latest" (:ontology m)) (not (schema/graph-id? (:ontology m))))
    "set.ontology is \"latest\" (the graph takes its ontology graph's current copy) or another ontology graph's URN (the graph moves onto it)"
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

(defn- stray-fields
  "The fields item `m` (a node or an edge) carries that it may not: `own` its
   own fields, `ident` its identity. Its free properties may have any name:
   they live apart from its own fields (:properties)."
  [m own ident]
  (remove (into ident (cons :properties (keys own))) (keys m)))

(defn- field-problem
  "Why item `m` carries a field it may not (`stray-fields`), or nil."
  [m own ident what]
  (let [props (:properties m)
        stray (stray-fields m own ident)]
    (cond
      (seq stray) (str "unknown field " (typing/key-name (first stray)) " on " what ": free properties go in \"properties\"")
      (and (some? props) (not (map? props))) (str "\"properties\" of " what " is an object"))))

(defn- shape-problem
  "Why `nodes` and `edges` are not a patch's, or nil: lists, every node with
   an id (or its type and identity), every edge with its ends and relation."
  [{:keys [nodes edges mode]}]
  (cond
    (and mode (not (modes mode))) "\"mode\" is merge, replace or snapshot"
    (not (and (or (nil? nodes) (sequential? nodes)) (or (nil? edges) (sequential? edges)))) "\"nodes\" and \"edges\" are lists"
    (not (every? #(and (map? %) (or (id? (:id %)) (and (nil? (:id %)) (id? (:type %)) (map? (:properties %))))) nodes))
    "every node needs an \"id\" — or its \"type\" and, in \"properties\", the field that identifies a node of it"
    (not (every? edge? edges)) "every edge needs \"from\", \"relation\" and \"to\" — an end is a node id, or {\"type\": …, \"key\": …} naming it by its type's identity"))

(defn problem
  "Why `p` (keywordized JSON) is no patch, or nil."
  [{:keys [nodes edges mode] rm :remove :as p}]
  (or (shape-problem p)
      (settings-problem (:set p) "set")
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
        "nothing to change: nodes, edges or remove")))

(defn- own+props
  "An item's own fields (`own`: patch name → key) and its free properties
   under :properties, as the op's map."
  [m own]
  (cond-> (into {} (for [[k v] m :let [f (own k)] :when f]
                     [f (if (and (name-fields f) (string? v)) (keyword v) v)]))
    (contains? m :properties) (assoc :properties (typing/json-props (:properties m)))))

(defn replaced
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
   it. {:error … :rule …} when the type has no identity, or two nodes share
   the key (`rule`: POST /api/validate's code)."
  [prof keyed kind value]
  (let [t (some #(when (= kind (:id %)) %) (:node-types prof))
        f (:identity t)]
    (cond
      (nil? t) {:error (str "no type " (profile/qname kind) " in the graph's ontology") :rule "unknown-type"}
      (not (string? f)) {:error (str "type " (profile/qname kind) " declares no identity: name its nodes by \"id\"") :rule "no-identity"}
      (nil? value) {:error (str "a " (profile/qname kind) " named by its key needs \"" f "\" in its properties") :rule "required"}
      :else (let [ids (keyed kind f value)]
              (cond (< 1 (count ids)) {:error (str "nodes " (str/join ", " (take 5 ids)) " all have " f " = " (pr-str value) ": name the one meant by its id")
                                       :rule "identity-taken"}
                    (seq ids) (first ids)
                    :else (str (profile/qname kind) ":" (if (string? value) value (pr-str value))))))))

(defn- resolve-ends
  "The patch with every node and edge end named by its type's identity given
   its id (`key-id`) — or, where none can be, `key-id`'s {:error …} in its
   place."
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
          rs (mapv edge (:edges rm))]
      (cond-> (assoc p :nodes ns :edges es) rm (assoc-in [:remove :edges] rs)))))

(defn- resolved
  "`resolve-ends`, or the first {:error …} of an end it could not find."
  [p prof keyed]
  (let [{:keys [nodes edges] rm :remove :as p} (resolve-ends p prof keyed)]
    (or (some #(when (map? %) %) (concat (map :id nodes) (mapcat (juxt :from :to) (concat edges (:edges rm))))) p)))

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
        ;; — but what an include wrote: only an include removes it (fold/*including*)
        [drop-edges drop-nodes]
        (if (= "snapshot" mode)
          (let [k @kg
                named (set (map :id nodes))
                named-edges (set (map (fn [{:keys [from relation to]}] [from (keyword relation) to]) edges))
                gone (set (for [[id c] (:concepts k) :when (not (or (named id) (fold/included? c)))] id))
                material (for [[_ xs] (select-keys k [:objects :items]) [xid x] xs
                               :when (gone (or (:concept-id x) (:primary-concept-id x)))]
                           xid)]
            [(for [{:keys [from type to] :as e} (:edges k)
                   :when (and (not= :grounded-in type) (not (named-edges [from type to])) (not (fold/included? e)))]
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


;; --- validation: every problem, nothing written ----------------------------------------

(def shapes
  "What a validation takes — named in every refusal of its shape."
  (str "validate takes {\"graph\": a data graph's URN — or \"ontology\": an ontology graph's URN} and one of: "
       "{\"nodes\": […], \"edges\": […]} (as POST /api/patch sends them); "
       "{\"type\": T, \"object\": {…}} (one object, its keys the fields of a T); "
       "{\"type\": T, \"objects\": [{…}, …]}"))

(def ^:private validation-keys
  "A validation's fields; `id` and `mode` let a patch be checked as it will be sent."
  #{:graph :ontology :nodes :edges :type :object :objects :id :mode :propose})

(defn validation-problem
  "Why `p` (keywordized JSON) is no validation, or nil — its shape only:
   which graph or ontology it names is the caller's."
  [p]
  (let [has? #(contains? p %)]
    (cond
      (not (map? p)) shapes
      (seq (remove validation-keys (keys p))) (str "unknown field " (typing/key-name (first (remove validation-keys (keys p)))) " — " shapes)
      (and (has? :graph) (has? :ontology)) (str "name the graph or the ontology, not both — " shapes)
      (has? :type)
      (cond (or (has? :nodes) (has? :edges)) (str "\"type\" goes with \"object\" or \"objects\", never with nodes and edges — " shapes)
            (not (id? (:type p))) "\"type\" names a node type of the ontology"
            (= (has? :object) (has? :objects)) (str "with \"type\": \"object\" or \"objects\" — " shapes)
            (and (has? :object) (not (map? (:object p)))) "\"object\" is a JSON object: its keys are its fields"
            (and (has? :objects) (not (and (sequential? (:objects p)) (every? map? (:objects p))))) "\"objects\" is a list of JSON objects")
      (or (has? :object) (has? :objects)) (str "\"object\" and \"objects\" need their \"type\" — " shapes)
      (not (or (has? :nodes) (has? :edges))) shapes
      (and (:mode p) (not (#{"merge" "replace"} (:mode p)))) "\"mode\" is merge or replace: validate checks nodes and edges, never removals"
      :else (some-> (shape-problem p) (str " — " shapes)))))

(defn reader-ctx
  "What the translation reads of the graph (`->ops`' ctx), through reader `r`."
  [r]
  {:node (fn [id] (second (fold/node r id)))
   :edge (fn [from type to] (fold/edge r from type to))
   :profile (:profile (fold/heads r))
   :keyed (fn [kind field value] (fold/keyed r kind field value))})

(defn scratch
  "A graph that holds nothing but the ontology of graph `kg` — an ontology
   graph's vocabulary (`fold/ontology-copy-op`, named `oid` at `last-id`),
   else the copy a data graph carries (none: no type) — to validate
   against the ontology alone; {:error …} when it is no whole ontology yet."
  [kg oid last-id]
  (let [copy (if (:ontology-graph? kg)
               (fold/ontology-copy-op kg oid last-id)
               (when (get-in kg [:graph :ontology-copy])
                 [:graph-set (select-keys (:graph kg) [:ontology :ontology-version :ontology-copy])]))]
    (if (and (:ontology-graph? kg) (nil? copy))
      {:error (str oid " is not a whole ontology yet: it needs at least one type, and no problems")}
      (fold/kg [{:ev/id "scratch" :ev/ns "urn:loretile:scratch" :ev/actor "validate" :ev/ts 0 :ev/recorded 0 :ev/type :change
                 :ops (cond-> [[:graph-set {:title "scratch"}]] copy (conj copy))}]))))

(defn- field-name [f path] (str/join "." (map typing/key-name (cons f path))))

(defn- field-problems
  "A misfit's reasons ({field [{:rule :value :message :path?}]},
   `typing/node-problems`) as the API's problems."
  [why]
  (for [[f ps] why {:keys [path] :as x} ps]
    (merge {:field (field-name f path)} (select-keys x [:rule :value :message]))))

(defn- op-problems
  "An op refused on its own (`fold/every-problem` with :op) as the problems
   of its item (:op here the op itself): `known?` whether an id names a node (stored or sent),
   `kind-of` its type, `p` the profile."
  [{:keys [error detail id] [op a] :op} p known? kind-of]
  (case error
    :unreadable-id
    [{:field (cond (= :edge-set op) "relation" (= id a) "id" :else "type") :rule "unreadable-id" :value id :message detail}]
    :invalid-schema
    (if (map? detail)
      (for [[k ms] (sort-by (comp str key) detail) :let [f (typing/key-name k)]]
        {:field f :rule (case f "title" "required" "status" "enum" "node" "unknown-field" "kind")
         :message (str/join "; " (map str (flatten [ms])))})
      [{:rule "kind" :message (str "not a node or an edge Loretile can write: " (pr-str detail))}])
    :missing [{:field "title" :rule "required" :message "a new node needs a title"}]
    :unknown-node-type
    (if (nil? detail)
      [{:field "type" :rule "required" :message "a node of this ontology names its type"}]
      [{:field "type" :rule "unknown-type" :value (profile/qname detail) :message (str "no type " (profile/qname detail) " in the ontology")}])
    :unknown-relation [{:field "relation" :rule "unknown-relation" :value (profile/qname detail) :message (str "no relation " (profile/qname detail) " in the ontology")}]
    :relation-misfit
    (let [[from to rel] detail r (profile/relation p rel)
          ends #(if (seq %) (str/join " or " (sort (map profile/qname %))) "any type")
          k #(or (some-> (kind-of %) profile/qname) "a node with no type")]
      [{:field "relation" :rule "relation-not-allowed" :value (profile/qname rel)
        :message (str (profile/qname rel) " joins " (ends (:from r)) " → " (ends (:to r)) "; this edge joins " (k from) " → " (k to))}])
    :missing-endpoint
    (let [[from to] detail
          gone (for [[f id] [["from" from] ["to" to]] :when (not (known? id))]
                 {:field f :rule "unknown-node" :value id :message (str "no node " id)})]
      (or (seq gone) [{:rule "unknown-node" :message "an end of this edge is no node of the graph"}]))
    :requires-cycle [{:rule "cycle" :message (str (profile/qname (nth detail 2)) " may not run in a circle: this edge closes one")}]
    :duplicate [{:rule "duplicate" :message "proposed twice, or proposing what is already there"}]
    :was-discarded [{:rule "was-rejected" :message "an author rejected this proposal before"}]
    [{:rule (name error) :message (str (name error) (when (some? detail) (str ": " (pr-str detail))))}]))

(defn validate
  "Validation `p` (keywordized JSON; `validation-problem` nil) against the
   graph read through `r` — `scratch`'s for an ontology, a stored graph's —
   translated as a patch is (`resolve-ends`, `->ops*`) and judged as its
   write would be (`fold/every-problem`), every problem collected:
   {:ok :items [{:ref \"nodes[0]\"|\"edges[2]\"|\"object\"|\"objects[3]\" :id?
   :ok :problems [{:field? :rule :value? :message}]}] :gaps? :problems?} —
   `gaps` the link minima the nodes sent fall short of (never a refusal),
   `problems` what belongs to no one item. Items in the request's order.
   Nothing is written."
  [p r]
  (let [objects? (or (contains? p :object) (contains? p :objects))
        objs (if (contains? p :object) [(:object p)] (:objects p))
        oref (fn [i] (if (contains? p :object) "object" (str "objects[" i "]")))
        nodes (if objects?
                ;; an object is a NEW node of the type: its keys its fields, its identity free
                (vec (map-indexed (fn [i o] {:id (str "validate:" (oref i)) :type (:type p) :title (oref i) :properties o}) objs))
                (vec (:nodes p)))
        edges (if objects? [] (vec (:edges p)))
        nrefs (mapv #(if objects? (oref %) (str "nodes[" % "]")) (range (count nodes)))
        erefs (mapv #(str "edges[" % "]") (range (count edges)))
        ctx (reader-ctx r)
        prof (:profile ctx)
        {rn :nodes re :edges} (resolve-ends {:nodes nodes :edges edges} prof (:keyed ctx))
        key-problem (fn [field {:keys [error rule]}] {:field field :rule (or rule "unknown-node") :message error})
        ;; what an item breaks before any op: a field beside its own, an end not found by its key
        pre (merge
             (into {} (for [[ref n] (map vector nrefs rn)]
                        [ref (concat (when-not objects?
                                       (for [k (stray-fields n node-fields #{:id})]
                                         {:field (typing/key-name k) :rule "unknown-field" :message "not a node's field: free properties go in \"properties\""}))
                                     (when (map? (:id n))
                                       [(key-problem (str "properties." (or (:identity (profile/node-type-of prof (keyword (:type n)))) "?")) (:id n))]))]))
             (into {} (for [[ref e] (map vector erefs re)]
                        [ref (concat (for [k (stray-fields e edge-fields #{:from :relation :to})]
                                       {:field (typing/key-name k) :rule "unknown-field" :message "not an edge's field: free properties go in \"properties\""})
                                     (for [f [:from :to] :when (map? (get e f))] (key-problem (name f) (get e f))))])))
        kept-n (filterv (fn [[_ n]] (string? (:id n))) (map vector nrefs rn))
        kept-e (filterv (fn [[_ e]] (and (string? (:from e)) (string? (:to e)))) (map vector erefs re))
        ops (->ops* {:nodes (mapv second kept-n) :edges (mapv second kept-e) :mode (:mode p) :propose (:propose p)} ctx)
        op-refs (into (mapv first kept-n) (map first kept-e))
        sent (into {} (for [[_ n] kept-n] [(:id n) n]))
        ref-of-id (reduce (fn [m [ref n]] (update m (:id n) (fnil conj []) ref)) {} kept-n)
        ref-of-edge (reduce (fn [m [ref e]] (update m [(:from e) (keyword (:relation e)) (:to e)] (fnil conj []) ref)) {} kept-e)
        ref-of-out (reduce (fn [m [ref e]] (update m [(:from e) (keyword (:relation e))] (fnil conj []) ref)) {} kept-e)
        shown (fn [id] (or (first (ref-of-id id)) id))
        known? #(or (contains? sent %) (some? (fold/node r %)))
        kind-of #(if-let [n (sent %)] (some-> (:type n) keyword) (:kind (second (fold/node r %))))
        now #?(:clj (System/currentTimeMillis) :cljs (.now js/Date))
        e {:ev/id "validate" :ev/ns "urn:loretile:validate" :ev/actor "api" :ev/ts now :ev/recorded now :ev/type :change :ops ops}
        {:keys [problems gaps]} (if (seq ops)
                                  (fold/every-problem r e (if objects? [] (distinct (map (comp :id second) kept-n))))
                                  {:problems [] :gaps {}})
        ;; every problem to the items it belongs to: [ref problem], ref nil for none
        placed
        (mapcat
         (fn [{:keys [error detail op] :as x}]
           (if op
             (let [ref (op-refs op)]
               (for [y (op-problems (assoc x :op (ops op)) prof known? kind-of)] [ref y]))
             (case error
               :property-misfit (for [[id _ why] detail ref (ref-of-id id) y (field-problems why)] [ref y])
               :edge-misfit (for [[from rel to why] detail ref (ref-of-edge [from (keyword rel) to]) y (field-problems why)] [ref y])
               :identity-taken
               (for [[type f v ids] detail id ids ref (ref-of-id id)]
                 [ref {:field f :rule "identity-taken" :value v
                       :message (str "another " type " has " f " = " (pr-str v) ": " (str/join ", " (map shown (remove #{id} ids))))}])
               :too-many-links
               (let [[from rel to max n] detail]
                 (for [ref (or (ref-of-out [from (keyword rel)]) (ref-of-id from))]
                   [ref {:field "relation" :rule "too-many-links" :value rel
                         :message (str "a " (some-> (kind-of from) profile/qname) " has at most " max " " rel " link" (when (not= 1 max) "s")
                                       " to a " to "; this makes " n)}]))
               :requires-cycle
               (let [[a b rel] detail]
                 (for [ref (or (ref-of-edge [a rel b]) [nil])]
                   [ref {:rule "cycle" :message (str (profile/qname rel) " may not run in a circle: " a " → " b " closes one")}]))
               [[nil {:rule (name error) :message (str (name error) (when (some? detail) (str ": " (pr-str detail))))}]])))
         problems)
        by-ref (reduce (fn [m [ref y]] (update m ref (fnil conj []) y)) {} placed)
        items (vec (for [ref (into nrefs erefs)
                         :let [ps (vec (distinct (concat (get pre ref) (get by-ref ref))))
                               n (when-not objects? (some (fn [[r x]] (when (= r ref) x)) kept-n))]]
                     (-> (cond-> {:ref ref} (:id n) (assoc :id (:id n)))
                         (assoc :ok (empty? ps) :problems ps))))
        gap-list (vec (for [[ref n] kept-n g (get gaps (:id n))]
                        {:ref ref :id (:id n) :relation (profile/qname (:relation g)) :to (profile/qname (:to g)) :min (:min g) :have (:have g)
                         :message (str "at least " (:min g) " " (profile/qname (:relation g)) " link" (when (not= 1 (:min g)) "s")
                                       " to a " (profile/qname (:to g)) "; it has " (:have g))}))
        loose (vec (distinct (get by-ref nil)))]
    (cond-> {:ok (and (every? :ok items) (empty? loose)) :items items}
      (seq gap-list) (assoc :gaps gap-list)
      (seq loose) (assoc :problems loose))))

;; --- the patch as JSON Schema: what a client checks locally ----------------------------

(def ^:private draft "https://json-schema.org/draft/2020-12/schema")

(def schema-coverage
  "What the patch-document schema checks, and what only POST /api/validate
   does — the schema's description and the docs say the same."
  (str "A patch's nodes and edges as POST /api/patch takes them. Checked here, item by item: a node carries only its own fields "
       "(id, type, title, definition, status, tags, evidence, source-id, color, icon, properties); its type is one of the "
       "ontology's; its properties fit that type's fields (kinds, limits, patterns, enums; no undeclared name) as a merge meets them — "
       "nothing is required, null removes a property; a node with no id names a type with an identity and holds that field. An edge "
       "carries only its own fields; its relation is one of the ontology's; its properties fit the relation's fields (as a node's); an end "
       "named {type, key} names a type with an identity, and the relation's domain (from) and range (to) hold for it — an interface "
       "expanded to every type implementing it. Only POST /api/validate checks: an end given as a node id (its type is the stored or sent "
       "node's — the schema cannot see it), whether a node or an end exists, whether a node is new (then its title and its type's required "
       "fields — see `types`), identities taken, link counts (x-rules), cycles of an acyclic relation, proposals rejected before."))

(defn- sorted-deep
  "`x` with every map sorted by key, all the way down: one ontology, one text."
  [x]
  (cond (map? x) (into (sorted-map) (for [[k v] x] [k (sorted-deep v)]))
        (sequential? x) (mapv sorted-deep x)
        :else x))

(defn- fnv32
  "FNV-1a over the UTF-16 code units of `s` from `basis` — the same 32 bits
   on the JVM and in JS."
  [s basis]
  (let [imul (fn [a b] #?(:clj (unchecked-int (unchecked-multiply (long a) (long b))) :cljs (js/Math.imul a b)))
        hex (fn [h] #?(:clj (format "%08x" (bit-and (long h) 0xffffffff)) :cljs (.padStart (.toString (unsigned-bit-shift-right h 0) 16) 8 "0")))]
    (loop [i 0 h basis]
      (if (< i (count s))
        (recur (inc i) (imul (bit-xor h #?(:clj (int (.charAt ^String s i)) :cljs (.charCodeAt s i))) 16777619))
        (hex h)))))

(defn- canon
  "`x` with every whole-number double as an integer: the JVM prints 10.0 where
   JS prints 10 (a JSON or EDN number read on either side), and the version
   must be the same on both."
  [x]
  (cond (map? x) (into (sorted-map) (for [[k v] x] [k (canon v)]))
        (sequential? x) (mapv canon x)
        #?(:clj (and (double? x) (== x (Math/rint x)) (< (Math/abs (double x)) 9.007199254740992E15))
           :cljs false) (long x)
        :else x))

(defn- version-of
  "The schema's version: two 32-bit FNV-1a hashes (different offset bases)
   over its canonical text — the same on the JVM and in JS; it changes exactly
   when the schema does (the ontology, or how it is written out)."
  [doc]
  ;; ponytail: numbers past 1e21 print differently on the two sides (1.0E21 / 1e+21); no limit is that big
  (let [s (pr-str (canon doc))] (str (fnv32 s 2166136261) (fnv32 s 84696351))))

(defn- with-null [s] (if (some #{{"type" "null"}} (get s "anyOf")) s {"anyOf" [s {"type" "null"}]}))

(defn- as-merged
  "A type's (or relation's) properties schema as a patch's item meets it: a
   merge adds to what is stored, so nothing is required here; null removes a
   property, so every field — and an undeclared name — may be null."
  [s]
  (if-let [ps (get s "properties")]
    {"type" "object" "properties" (into {} (for [[n f] ps] [n (with-null f)])) "additionalProperties" {"type" "null"}}
    {"type" "object"}))

(defn- concrete
  "The types (names, sorted) a relation end `ends` accepts — each named, or
   implementing a named interface at any depth (`profile/fits?` spelled out);
   nil for any."
  [p ends]
  (when (seq ends)
    (vec (sort (for [t (profile/node-types p) :when (some ends (profile/kinds-of p (:id t)))] (profile/qname (:id t)))))))

(defn json-schema
  "Profile `p` as ONE JSON Schema document (draft 2020-12) — POST
   /api/schema, MCP's get-schema: a patch document {nodes, edges}
   (`$defs/node`, `$defs/edge`; what it checks: `schema-coverage`), each
   type's properties as a new node meets them (`types`, required included)
   and each relation's (`relations`, link rules as x-rules); versioned by its
   own text (`x-version`, `$id` urn:loretile:schema:<version>). Sorted all
   the way down."
  [p]
  (let [types (sort-by (comp profile/qname :id) (profile/node-types p))
        rels (sort-by (comp profile/qname :id) (profile/relations p))
        keyed (vec (sort (for [t types :when (string? (:identity t))] (profile/qname (:id t)))))
        id-schema {"type" "string" "pattern" "\\S"}
        type-branch
        (fn [t]
          (let [f (:identity t)
                props (as-merged (typing/json-schema p (:id t)))]
            {"if" {"properties" {"type" {"const" (profile/qname (:id t))}} "required" ["type"]}
             "then" (merge {"properties" {"properties" props}}
                           ;; with no id, its key names it: the type's identity, in its properties
                           (if (string? f)
                             {"anyOf" [{"required" ["id"]} {"properties" {"properties" {"required" [f] "properties" {f {"not" {"type" "null"}}}}}}]}
                             {"required" ["id"]}))}))
        rel-branch
        (fn [r]
          (let [ends? (not= :grounded-in (:id r))
                dom (when ends? (concrete p (:from r)))
                rng (when ends? (concrete p (:to r)))
                ;; a keyed end's type; plain ids pass (`properties` reads objects only)
                end (fn [ts] {"properties" {"type" (if (seq ts) {"enum" ts} false)}})
                rs (when (typing/relation-checked? p (:id r)) (as-merged (typing/relation-json-schema p (:id r))))
                then (cond-> {}
                       dom (assoc-in ["properties" "from"] (end dom))
                       rng (assoc-in ["properties" "to"] (end rng))
                       rs (assoc-in ["properties" "properties"] rs))]
            (when (seq then)
              {"if" {"properties" {"relation" {"const" (profile/qname (:id r))}} "required" ["relation"]} "then" then})))
        rel-branches (vec (keep rel-branch rels))
        own (fn [fields] (for [k (keys fields)] [(name k) {}]))
        node (cond-> {"type" "object"
                      "description" "A node as a patch sends it: its id — or, with none, its type's identity in its properties."
                      "properties" (into {"id" id-schema "properties" {"type" "object"}
                                          "status" {"enum" ["accepted" "deprecated" "proposed"]}}
                                         (concat (remove #(#{"status"} (first %)) (own node-fields))
                                                 [["type" {"enum" (mapv (comp profile/qname :id) types)}]]))
                      "additionalProperties" false
                      "anyOf" (cond-> [{"required" ["id"]}]
                                (seq keyed) (conj {"required" ["type" "properties"] "properties" {"type" {"enum" keyed}}}))}
               (seq types) (assoc "allOf" (mapv type-branch types)))
        edge (cond-> {"type" "object"
                      "description" (str "An edge as a patch sends it. An end is a node id or {type, key}; the relation's domain and range "
                                         "are checked here for an end named {type, key} only — an end given as an id is checked by POST /api/validate.")
                      "properties" (into {"from" {"$ref" "#/$defs/end"} "to" {"$ref" "#/$defs/end"}
                                          "relation" {"enum" (mapv (comp profile/qname :id) rels)} "properties" {"type" "object"}}
                                         (own edge-fields))
                      "required" ["from" "relation" "to"]
                      "additionalProperties" false}
               (seq rel-branches) (assoc "allOf" rel-branches))
        doc {"$schema" draft
             "title" (str (or (:title p) "Ontology") ": a patch")
             "description" schema-coverage
             "type" "object"
             "properties" {"nodes" {"type" "array" "items" {"$ref" "#/$defs/node"}}
                           "edges" {"type" "array" "items" {"$ref" "#/$defs/edge"}}}
             "$defs" (cond-> {"node" node "edge" edge
                              "end" (if (seq keyed) {"anyOf" [id-schema {"$ref" "#/$defs/keyed-end"}]} id-schema)}
                       (seq keyed) (assoc "keyed-end" {"type" "object" "description" "A node named by its type's identity"
                                                       "properties" {"type" {"enum" keyed} "key" {"not" {"type" "null"}}}
                                                       "required" ["key" "type"] "additionalProperties" false}))
             ;; a new node's properties (required included), and an edge's with its link rules
             "types" (into {} (for [t types] [(profile/qname (:id t)) (typing/json-schema p (:id t))]))
             "relations" (into {} (for [r rels :when (not= :grounded-in (:id r))] [(profile/qname (:id r)) (typing/relation-json-schema p (:id r))]))}
        doc (sorted-deep doc)
        v (version-of doc)]
    (sorted-deep (assoc doc "$id" (str "urn:loretile:schema:" v) "x-version" v))))
