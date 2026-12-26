(ns loretile.fold
  "The graph IS this fold: kg-state × event → kg-state, pure, cljc.
   S3/git stores events; this namespace is the whole 'database layer'.
   Projections (publishable?, stale set, closure) are further pure fns.

   Fold trusts accepted events — validation (schema, cycle check) happens
   at the door, before an event is appended, via `guard`."
  (:require [clojure.string :as str]
            [clojure.set]
            [loretile.profile :as profile]
            [loretile.query :as query]
            [loretile.typing :as typing]
            [loretile.schema :as schema]))

(def empty-kg
  {:concepts {}      ; id -> concept (+ :status :stale? :version)
   :edges    #{}     ; #{ {:from :to :type ...} }
   :objects  {}      ; id -> object (+ :status :version)
   :object-links #{} ; #{ {:from :to :type} } — between objects of one topic
   :items    {}      ; id -> item   (+ :status :version)
   :sources  {}      ; id -> source
   :courses  {}      ; id -> course
   :questions {}     ; id -> {:concept-id :question :answer}
   :proposals {}     ; id -> pending proposal (concept/edge), by id or edge-key
   :discarded #{}    ; keys of things a curator rejected — never re-propose
   :profile  nil     ; the graph's ontology (wiki/Profiles.md); nil = none yet
   :cqs      {}})    ; id -> competency question {:question :pattern}

(defn- edge-key [{:keys [from to type]}] [from to type])

;; ---------------------------------------------------------------------------
;; the reader (wiki/Graph-Store.md § The delta fold): EVERYTHING the fold and
;; the guard may read of the graph as it stands. Two kinds: over a folded kg
;; (`map-reader`, in memory) and over the projection's tables (SQLite, kept
;; next to them). The fold turns an event into a DELTA — the rows that change —
;; reading only through a reader, so it needs no graph in memory.

(defprotocol Reader
  (heads [r] "graph-level state: {:graph :profile :ontology :ontology-graph? :authors :owner}")
  (node [r id] "[filed-key node] or nil")
  (edge [r from type to] "the edge, or nil")
  (edge-proposal [r from type to] "the proposed edge, or nil")
  (link? [r link] "is {:from :to :type} an object link")
  (edges-of [r id] "every edge touching node id")
  (links-of [r id] "every object link touching object id")
  (edges-of-type [r type] "every edge of one relation")
  (all-edges [r] "every current accepted edge, its data whole (a migration judges each)")
  (successors [r type id] "the `to` ends of node id's edges of one relation — the cycle check walks these")
  (written-from [r source] "{:objects [[id o]] :concepts [[id c]]}: grounded in / drafted from a source")
  (all-of [r k] "[[id node]] filed under k (:cqs, :courses …)")
  (children [r id] "[[k id node]]: the objects and items about topic id")
  (discarded? [r k] "was this proposal key rejected")
  (keyed [r kind field value] "the ids of the current topics and proposals of type `kind` whose free property `field` holds `value` — a type's identity looked up")
  (was [r k n] "node id `k` ([filed-key node]) or edge key `k` [from to type] (the accepted edge) as it stood after event `n`: nil when it was not there, ::now when it stands so still, ::unknown when the reader keeps no history (a folded kg) — a card's base checked (`stale-problems`)")
  (materialize [r] "the whole graph as a kg — only for whole-graph checks (a migration, an ontology graph)"))

;; ---------------------------------------------------------------------------
;; guards — run BEFORE append, not inside the fold

(defn- reaches?
  "Does relation `type` lead from `start` to `goal`?"
  [r type start goal]
  ;; one visited set for the whole walk: a set per PATH walked every path
  ;; of a graph with no cycle — 2^k for k parallel steps (review 2026-10-16 A12)
  ;; asks each node for its own successors: a check touches what is reachable
  ;; from `start`, never the whole relation (grouping every edge per check made
  ;; a bulk upload quadratic — 80k links × 80k edges)
  (loop [stack [start] seen #{start}]
    (if-let [n (peek stack)]
      (if (= n goal)
        true
        (let [next (remove seen (successors r type n))]
          (recur (into (pop stack) next) (into seen next))))
      false)))

(declare map-reader gaps-of)

(defn cycle?
  "Would adding an edge of `type` from->to create a cycle in that relation?"
  [kg type from to]
  (reaches? (map-reader kg) type to from))

(defn- bad-edge-for-profile
  "The profile's say on an edge: an unknown relation, or endpoints whose
   node types it does not join. nil when fine. A proposal's endpoints may
   still be proposals themselves; their kinds are read where they are."
  [r p {:keys [from to type]}]
  (let [kind-of (fn [id] (let [[at n] (node r id)] (when (#{:concepts :proposals} at) (:kind n))))]
    (cond
      (nil? (profile/relation p type)) {:error :unknown-relation :detail type}
      (and (not= :grounded-in type) (not (profile/fits? p type (kind-of from) (kind-of to))))
      {:error :relation-misfit :detail [from to type]}
      :else nil)))

;; --- the ontology as its own graph (wiki/Ontology-Graph.md) -----------------

(defn sync-breaks
  "What a new copy of the ontology would leave without meaning in this data
   graph — node types its nodes are, relations its edges are — or nil."
  [kg p]
  (let [types (set (map :id (:node-types p)))
        rels (set (map :id (:relations p)))
        lost-types (->> (vals (:concepts kg)) (keep :kind) (remove types) distinct sort vec)
        lost-rels (->> (:edges kg) (map :type) (remove rels) distinct sort vec)]
    (when (or (seq lost-types) (seq lost-rels))
      {:node-types lost-types :relations lost-rels})))

(defn- vocabulary-problems
  "An ontology graph is a vocabulary still being written (`draft-problems`);
   anywhere else the profile must be whole (`problems`)."
  [kg p]
  (if (:ontology-graph? kg) (profile/draft-problems p) (profile/problems p)))

;; --- the property-graph core (wiki/Property-Graph.md) -----------------------

;; Every graph has an ontology, named by its `:ontology` graph property:
;; absent = none yet (`profile/none`: no node accepted); `types-ontology` = the built-in one
;; for describing vocabularies (a graph using it has types for nodes and
;; relations for edges — what other graphs then use as their ontology); any
;; other value = a graph of the set, whose vocabulary the graph carries as
;; `:ontology-copy`. No kind of graph is special (Denis 2026-11-19).
(def types-ontology "ontology")

(declare vocabulary)

(def ^:private managed
  "What the fold keeps itself and no op may set."
  #{:id :version :changed-by :changed-at :added-by :stale?})

(defn node-props
  "A node's FREE PROPERTIES (2026-12-01, typed ontologies): its :properties
   map — string keys, apart from Loretile's own fields, so a property may be
   called `version` or `status` — sorted by name: the popup's rows, the
   exports' properties."
  [c]
  (sort-by key (:properties c)))

(defn edge-props "An edge's free properties, as `node-props`." [e] (sort-by key (:properties e)))

(defn- merge-props
  "`props` onto `m`: a nil value removes its key; :properties merges one level
   deeper by the same rule (a property set, removed by nil, the rest kept)."
  [m props]
  (reduce-kv (fn [m k v]
               (cond (nil? v) (dissoc m k)
                     (and (= :properties k) (map? v))
                     (let [ps (merge-props (:properties m) v)]
                       (if (seq ps) (assoc m :properties ps) (dissoc m :properties)))
                     :else (assoc m k v)))
             (or m {}) props))

(defn- json-value? [v]
  (or (nil? v) (string? v) (number? v) (boolean? v)
      (and (sequential? v) (every? json-value? v))
      (and (map? v) (every? string? (keys v)) (every? json-value? (vals v)))))

(defn properties-problem
  "Why `ps` cannot be a node's or an edge's :properties, or nil: a map of
   non-blank string names to JSON values (string, number, boolean, null, a
   list or a map of them)."
  [ps]
  (cond (not (map? ps)) "properties are a map"
        (not (every? #(and (string? %) (not (str/blank? %))) (keys ps))) "a property's name is a non-blank string"
        (not (every? json-value? (vals ps))) "a property's value is text, a number, true/false, a list or a map"))

(defn- same-edge? [[from type to]] #(= [from type to] [(:from %) (:type %) (:to %)]))

;; --- reviewed (2026-12-09): a second marker beside :accepted -------------------
;; A topic or a link is USABLE once accepted; separately a person has LOOKED AT
;; it, or not: `:reviewed {:by actor :at ts}`, the engine's own field (never a
;; free property, never in a type's declarations). An op writes `:reviewed
;; true` (marked by the event's actor at its time) or nil (the mark taken off);
;; a later change of its CONTENT by anyone but the reviewer takes the mark off
;; here, in the fold — the server and every reader agree. What a write through
;; the patch API, MCP, an import or «Accept all» leaves is simply unreviewed.

(defn person?
  "Is `actor` a person — the app's author id (store/author: «a-» and the
   device's own id, or «u-» for one the sign-in proxy named) — not an API
   client, an agent or the app itself?"
  [actor]
  (let [a (str actor)] (or (str/starts-with? a "a-") (str/starts-with? a "u-"))))

(def core-actors
  "Who the server itself writes as (its migrations): no client, no person."
  #{"loretile"})

(defn client?
  "Is `actor` a NAMED CLIENT — an API, MCP or changesets client the server
   wrote the event for (its name in [:api :clients] …, or the door's own
   «api» / «mcp» while no sign-in is on) — not a person (`person?`) and not
   the core itself (`core-actors`)? Record types and `written-by` fields are
   theirs alone (wiki/Flow.md § 14, E8)."
  [actor]
  (let [a (str actor)] (and (not (str/blank? a)) (not (person? a)) (not (core-actors a)))))

(defn records-graph?
  "Is the graph (its heads or folded kg) a RECORD GRAPH — the graph property
   `:records true` (E8): one holding records only, such as Flow's cases graph.
   The ONE place it is read; what it changes (no conversation cap, no
   embedding) is decided by its readers."
  [x]
  (true? (get-in x [:graph :records])))

(defn record-node?
  "Is node `n` a record — its type a record type under profile `p` (E8)?"
  [p n]
  (typing/record-type? p (:kind n)))

(defn- record-problem
  "Why node-set `b` on node `a` (stored as `n`, filed under `at`; of `kind`
   once written) breaks the record rules under `p` for event `e`, or nil
   (E8): a record is written only by a named client (`client?`), and once
   written it only GAINS fields it lacked — an own field or a property that
   holds a value never changes (the same value again is no change)."
  [p e a n at kind b]
  (when (or (typing/record-type? p kind) (and n (typing/record-type? p (:kind n))))
    (cond
      (not (client? (:ev/actor e))) {:error :record-read-only :detail a}
      (#{:concepts :proposals} at)
      (or (some (fn [[k v]] (when (and (not= :properties k) (contains? n k) (not= v (get n k))) {:error :record-immutable :detail [a (name k)]}))
                (sort-by (comp str key) b))
          (some (fn [[k v]] (let [old (get-in n [:properties k])]
                              (when (and (some? old) (not= v old)) {:error :record-immutable :detail [a k]})))
                (sort-by key (:properties b)))))))

(defn- marks-problem
  "Why node-set `b` on node `a` (stored as `n`, of `kind` once written)
   breaks a field's marks under `p` for event `e`, or nil: a `written-by`
   field set or changed by anyone but its client (E8), a PERSONAL value
   written raw — it reaches the log only as its vault reference (E14; the
   server's write path puts it in the vault first)."
  [p e a n kind b]
  (when-let [ps (not-empty (:properties b))]
    (let [{:keys [written-by personal]} (typing/field-marks p kind)]
      (or (some (fn [[f w]] (when (and (contains? ps f) (not= w (str (:ev/actor e))) (not= (get ps f) (get-in n [:properties f])))
                              {:error :field-written-by :detail [a f w]}))
                (sort-by key written-by))
          (some (fn [f] (let [v (get ps f)] (when (and (some? v) (not (typing/vault-ref? v))) {:error :personal-not-vaulted :detail [a f]})))
                (sort (keys personal)))))))

(def ^:private not-content
  "What changes a node or a link without changing what it SAYS: the fold's
   stamps, the mark itself, a type's colour and icon."
  #{:changed-by :changed-at :version :stale? :reviewed :added-by :color :icon
    ;; a shipped text in other languages: the same words (profile/shown) — a reseed reopens no review
    :i18n})

(defn content-changed?
  "Does node or link `new` say something other than `old` — beyond the
   fold's stamps, the review mark, a colour or an icon? (A compare's
   «changed», a review re-opened.)"
  [old new]
  (not= (apply dissoc old not-content) (apply dissoc new not-content)))

(defn- review-stamped
  "Op map `w` with `:reviewed true` as the mark: who wrote the event, when."
  [w e]
  (cond-> w (true? (:reviewed w)) (assoc :reviewed {:by (:ev/actor e) :at (:ev/ts e)})))

(def ^:private shipped-texts
  "The texts a shipped graph carries in every language (`:i18n`, profile/shown)."
  [:title :definition :description :label :inverse])

(defn- i18n-problem
  "Why `v`, written as `:i18n`, is no {language {text-key text}}, or nil."
  [v]
  (when-not (or (nil? v) (and (map? v) (every? (fn [[lc m]] (and (or (string? lc) (keyword? lc)) (map? m) (every? string? (vals m)))) v)))
    {:error :invalid-schema :detail {:i18n ["{language {title|definition|description|label|inverse text}}"]}}))

(defn- own-words
  "`new` (what op `w` left of `old`) without the shipped translations of each
   text `w` CHANGED: once a person writes a title, theirs is shown in every
   language — an op that sets `:i18n` itself (a builder's, a copy's) keeps it."
  [old new w]
  (let [ks (filter #(and (contains? w %) (not= (get old %) (get w %))) shipped-texts)]
    (if (or (empty? ks) (contains? w :i18n) (not (map? (:i18n new))))
      new
      (let [i (into {} (keep (fn [[lc m]] (let [m (if (map? m) (apply dissoc m (concat ks (map name ks))) m)]
                                            (when (seq m) [lc m]))))
                    (:i18n new))]
        (if (seq i) (assoc new :i18n i) (dissoc new :i18n))))))

(defn- reopened
  "`new` (what an op `w` left of `old`) without its review mark when the op
   changed its content, was not the reviewer's and set no mark itself."
  [old new w e]
  (cond-> new
    (and (:reviewed old) (not (contains? w :reviewed))
         (not= (:ev/actor e) (get-in old [:reviewed :by]))
         (content-changed? old new))
    (dissoc :reviewed)))

(defn- review-problem
  "Why op value `v` of `:reviewed` may not be written by event `e` on a node
   or link accepted after the op (`accepted?`), or nil."
  [e v accepted?]
  (cond (not (contains? #{true nil} v)) {:error :invalid-schema :detail {:reviewed ["true marks it reviewed, nil takes the mark off"]}}
        (not (person? (:ev/actor e))) {:error :invalid-schema :detail {:reviewed ["only a person marks what they reviewed"]}}
        (and v (not accepted?)) {:error :invalid-schema :detail {:reviewed ["only an accepted node or link is reviewed"]}}))

(defn reviewed?
  "Has a person reviewed node or edge `x` since it last changed?"
  [x]
  (some? (:reviewed x)))

;; --- classes (the learning slice, 2026-11-20) -----------------------------------
;; Every write is a `change`. A node's `:is` says what the fold FILES it as —
;; absent = an ordinary node (a topic in learning) — so the folded graph keeps
;; one map per class and every reader goes on reading :objects, :items … A
;; node never changes class. A node's lifecycle is its `:status`.

(def ^:private class-map
  {nil :concepts :object :objects :item :items :source :sources
   :question :questions :course :courses :cq :cqs})

(def ^:private class-of (assoc (zipmap (vals class-map) (keys class-map)) :proposals nil))

(def ^:private statuses
  {:concepts #{:proposed :accepted :deprecated}
   :objects #{:active :demoted}
   :items #{:draft :active :retired}})

(def ^:private filed [:concepts :proposals :objects :items :sources :questions :courses :cqs])

(defn node-at
  "Where node `id` is filed and what it holds: [map-key node], or nil."
  [kg id]
  (some (fn [k] (when-let [n (get-in kg [k id])] [k n])) filed))

(defn material-ids
  "The ids of a topic's objects and items — removed with it."
  [kg id]
  (concat (keep (fn [[oid o]] (when (= id (:concept-id o)) oid)) (:objects kg))
          (keep (fn [[iid i]] (when (= id (:primary-concept-id i)) iid)) (:items kg))))

;; --- the two readers ----------------------------------------------------------

;; an edge's identity is [from to type] — the key proposals and rejections use
(defn- edge-index
  "{[from to type] edge} — kept by `apply-delta` as ::eidx; built when a kg
   came from elsewhere."
  [kg]
  (or (::eidx kg) (into {} (map (juxt edge-key identity)) (:edges kg))))

(defn- touching? [id x] (or (= id (:from x)) (= id (:to x))))

(defn neighbour-index
  "{node id → #{[from to type] …}}: the keys of the edges touching each node —
   kept by `apply-delta` as ::nbr; built when a kg came from elsewhere."
  [kg]
  (or (::nbr kg)
      (persistent!
       (reduce (fn [m e] (let [k (edge-key e) f (:from e) t (:to e)
                               m (assoc! m f (conj (get m f #{}) k))]
                           (assoc! m t (conj (get m t #{}) k))))
               (transient {}) (:edges kg)))))

(defn with-indexes
  "A kg that came from elsewhere (the projection's rows) with the indexes the
   fold keeps — edges by key, edge keys by node — built once."
  [kg]
  (assoc kg ::eidx (edge-index kg) ::nbr (neighbour-index kg)))

(defn edges-at
  "The edges touching node `id` — from the index, never a scan: what a big
   graph's map walks (its neighbourhood, the links among what it shows)."
  [kg id]
  (let [idx (edge-index kg)]
    (keep idx (get (neighbour-index kg) id))))

(defn- holds-key? [kind field value n] (and (= kind (:kind n)) (= value (get-in n [:properties field]))))

(defrecord MapReader [kg]
  Reader
  (heads [_] (select-keys kg [:graph :profile :ontology :ontology-graph? :authors :owner]))
  (node [_ id] (node-at kg id))
  (edge [_ from type to] (get (edge-index kg) [from to type]))
  (edge-proposal [_ from type to] (get-in kg [:proposals [from to type]]))
  (link? [_ l] (contains? (:object-links kg) l))
  (edges-of [_ id] (filter #(touching? id %) (:edges kg)))
  (links-of [_ id] (filter #(touching? id %) (:object-links kg)))
  (edges-of-type [_ type] (filter #(= type (:type %)) (:edges kg)))
  (all-edges [_] (:edges kg))
  (successors [_ type id] (keep #(when (and (= type (:type %)) (= id (:from %))) (:to %)) (edges-at kg id)))
  (written-from [_ s] {:objects (filter #(= s (:grounded-in (val %))) (:objects kg))
                       :concepts (filter #(= s (:source-id (val %))) (:concepts kg))})
  (all-of [_ k] (seq (get kg k)))
  (children [_ id] (concat (for [[oid o] (:objects kg) :when (= id (:concept-id o))] [:objects oid o])
                           (for [[iid i] (:items kg) :when (= id (:primary-concept-id i))] [:items iid i])))
  (discarded? [_ k] (contains? (:discarded kg) k))
  ;; ponytail: a scan of the topics and proposals (the projection's is an index,
  ;; proj/keyed); an index in the kg if a big typed log is ever replayed here
  (keyed [_ kind field value] (for [at [:concepts :proposals] [id n] (get kg at) :when (holds-key? kind field value n)] id))
  (was [_ _ _] ::unknown)
  (materialize [_] kg))

(defn map-reader "A reader over a folded kg." [kg] (->MapReader kg))

(declare apply-delta)

;; the delta built so far, seen over the store: later ops of one event read
;; what earlier ones wrote
(defn- over-rows [d rows pred]
  (let [dn (:nodes d)]
    (concat (remove #(contains? dn (first %)) rows)
            (for [[id [at n]] dn :when (and n (pred at n))] [id n]))))

(defn- over-edges [d es pred]
  (let [de (:edges d)]
    (concat (remove #(contains? de (edge-key %)) es)
            (for [[_ e] de :when (and e (pred e))] e))))

(defrecord Overlay [base d]
  Reader
  (heads [_] (merge (heads base) (:heads d)))
  (node [_ id] (if-let [[_ [at n]] (find (:nodes d) id)] (when n [at n]) (node base id)))
  (edge [_ from type to] (if-let [[_ e] (find (:edges d) [from to type])] e (edge base from type to)))
  (edge-proposal [_ from type to] (if-let [[_ p] (find (:props d) [from to type])] p (edge-proposal base from type to)))
  (link? [_ l] (if-let [[_ v] (find (:links d) l)] v (link? base l)))
  (edges-of [_ id] (let [de (:edges d)]
                     (concat (remove #(contains? de (edge-key %)) (edges-of base id))
                             (keep #(get de %) (get-in d [::touch id])))))
  (links-of [_ id] (let [dl (:links d)]
                     (concat (remove #(contains? dl %) (links-of base id))
                             (for [[l v] dl :when (and v (touching? id l))] l))))
  (edges-of-type [_ type] (over-edges d (edges-of-type base type) #(= type (:type %))))
  (all-edges [_] (over-edges d (all-edges base) (constantly true)))
  (successors [_ type id] (let [de (:edges d)]
                            (concat (remove #(contains? de [id % type]) (successors base type id))
                                    (for [t (get-in d [::out [id type]]) :when (get de [id t type])] t))))
  (written-from [_ s] (let [w (written-from base s)]
                        {:objects (over-rows d (:objects w) (fn [at n] (and (= :objects at) (= s (:grounded-in n)))))
                         :concepts (over-rows d (:concepts w) (fn [at n] (and (= :concepts at) (= s (:source-id n)))))}))
  (all-of [_ k] (let [dn (:nodes d)]
                  (concat (remove #(contains? dn (first %)) (all-of base k))
                          (for [id (get-in d [::by-at k]) :let [[at n] (get dn id)] :when (and n (= k at))] [id n]))))
  (children [_ id] (let [dn (:nodes d)]
                     (concat (remove #(contains? dn (second %)) (children base id))
                             (for [nid (get-in d [::kids id])
                                   :let [[at n] (get dn nid)]
                                   :when (and n (or (and (= :objects at) (= id (:concept-id n)))
                                                    (and (= :items at) (= id (:primary-concept-id n)))))]
                               [at nid n]))))
  (discarded? [_ k] (or (boolean (some #{k} (:discarded d))) (discarded? base k)))
  (keyed [_ kind field value] (let [dn (:nodes d)]
                                (concat (remove #(contains? dn %) (keyed base kind field value))
                                        (for [[id [at n]] dn :when (and n (#{:concepts :proposals} at) (holds-key? kind field value n))] id))))
  ;; the store's history: the guard asks it of the graph before the change (`stale-problems`)
  (was [_ k n] (was base k n))
  (materialize [_] (apply-delta (materialize base) d)))

(defn- over [r d] (->Overlay r d))

;; --- a delta: FULL new values of the rows an event changes -----------------------
;; {:nodes {id [filed-key node-or-nil]}   nil = removed from where it was
;;  :edges {[from to type] edge-or-nil}
;;  :props {[from to type] proposed-edge-or-nil}
;;  :links {object-link bool}
;;  :discarded [key …]                    rejections, appended
;;  :heads {kg-key value-or-nil}}         graph-level; nil = gone

;; ::by-at (where a node is filed → its ids) and ::kids (a topic → the ids of
;; its material) index the delta's nodes the same way: a big removal asked
;; every removed node for courses, edges and material by scanning the delta
(defn- d-node [d id at n]
  (let [parent (or (:concept-id n) (:primary-concept-id n))]
    (cond-> (-> d (assoc-in [:nodes id] [at n]) (update-in [::by-at at] (fnil conj #{}) id))
      parent (update-in [::kids parent] (fnil conj #{}) id))))
;; ::out indexes the delta's edges by [from type] → #{to} (written or removed):
;; the cycle check asks an Overlay for successors once per node it walks, and a
;; scan of every edge in the delta made one big change cubic (a patch of 1 000
;; topics and a 999-edge prerequisite chain: 45 s). Consumers of a delta read
;; only the keys they know, so the index rides along unseen.
(defn- d-edge [d [from to type :as k] e]
  (-> d (assoc-in [:edges k] e) (update-in [::out [from type]] (fnil conj #{}) to)
      (update-in [::touch from] (fnil conj #{}) k) (update-in [::touch to] (fnil conj #{}) k)))
(defn- d-prop [d k p] (assoc-in d [:props k] p))
(defn- d-link [d l v] (assoc-in d [:links l] v))
;; a key that would not read back is not kept (an old bad id, taken out): the write check refuses it anyway
(defn- d-discard [d k] (cond-> d (nil? (schema/unstorable k)) (update :discarded (fnil conj []) k)))
(defn- d-heads [d m] (update d :heads merge m))

(defn- material-stale
  "A material change on a source stales what was WRITTEN from it (decided
   2026-10-02, review B3): every object grounded in it, and a concept whose
   own definition was drafted from it (`:source-id`). It never stales a
   concept merely because another team's object on it cites the source —
   that object is stale, the concept shows it through `stale?`."
  [r d source-id scope]
  ;; `scope` = the topics the curator answered «material» for (the re-upload
  ;; card, decided 2026-10-02 #7); nil = every topic written from the source
  (let [in? (fn [cid] (or (nil? scope) (contains? scope cid)))
        {:keys [objects concepts]} (written-from (over r d) source-id)
        d (reduce (fn [d [oid o]] (if (in? (:concept-id o)) (d-node d oid :objects (assoc o :stale? true)) d)) d objects)]
    (reduce (fn [d [cid c]] (if (in? cid) (d-node d cid :concepts (assoc c :stale? true)) d)) d concepts)))

(defn- touched
  "A topic's authorship: who changed it last and when — its words, its
   version or its material."
  [r d cid e]
  (let [[at c] (when cid (node (over r d) cid))]
    (if (= :concepts at)
      (d-node d cid :concepts (assoc c :changed-by (:ev/actor e) :changed-at (:ev/ts e)))
      d)))

(defn- grounded
  "The link to the document a node or an object was written from: a topic
   drafted from a source, an object grounded in one — so a material update
   of the source can flag what was written from it. An edge of that key
   already there stays (the old fold added a second one beside it)."
  [r d cls id]
  (let [ov (over r d)
        n (second (node ov id))
        add (fn [from to prov]
              (if (edge ov from :grounded-in to) d
                  (d-edge d [from to :grounded-in] {:from from :to to :type :grounded-in :provenance prov})))]
    (case cls
      nil (if (:source-id n) (add id (:source-id n) :llm-drafted) d)
      :object (if (:grounded-in n) (add (:concept-id n) (:grounded-in n) :authored) d)
      d)))

(defn- set-node
  "One node-set: a proposal filed aside, a proposal accepted into the graph,
   a new node of its class, or new properties on an existing one."
  [r d a b e]
  (let [stamp #(assoc % :changed-by (:ev/actor e) :changed-at (:ev/ts e))
        [at n] (node (over r d) a)
        p (review-stamped (dissoc (apply dissoc b managed) :is :updated) e)
        edit (:edit e)]
    (cond
      (and (nil? at) (nil? (:is b)) (= :proposed (:status b)))
      (d-node d a :proposals (assoc (merge-props {} (dissoc p :status)) :id a :of :concept))

      (and (= :proposals at) (= :accepted (:status b)))
      (-> d
          (d-node a :concepts (stamp (assoc (merge-props (dissoc n :of :provenance) (dissoc p :status))
                                            :id a :status :accepted :version 1 :added-by (:ev/actor e))))
          (as-> d (grounded r d nil a)))

      (= :proposals at) (d-node d a :proposals (merge-props n (dissoc p :status)))

      (nil? at)
      (let [cls (:is b)
            k (class-map cls)
            base (case k
                   :concepts {:title a :definition "" :status :accepted :version 1 :added-by (:ev/actor e)}
                   :objects {:status :active :version 1}
                   :items {:status :draft :version 1}
                   {})
            node (cond-> (merge-props (assoc base :id a) p) (= :concepts k) stamp)
            d (grounded r (d-node d a k node) cls a)]
        (cond->> d (= :objects k) (#(touched r % (:concept-id node) e))))

      :else
      (let [content? (#{:concepts :objects :items} at)
            n2 (cond-> (merge-props n p)
                 (= :concepts at) stamp
                 (and edit content?) (update :version (fnil inc 1))
                 ;; an author who re-versions a stale object or topic has acted on it
                 (and edit (#{:concepts :objects} at)) (dissoc :stale?))
            n2 (reopened n n2 b e)
            n2 (own-words n n2 b)
            u (:updated b)
            n2 (cond-> n2 (and u (= :sources at)) (update :version (fnil inc 1)))
            d (d-node d a at n2)]
        (cond-> d
          (= :objects at) (#(touched r % (:concept-id n2) e))
          (and u (= :sources at) (= :material (:change u))) (#(material-stale r % a (some-> (:concepts u) set))))))))

(defn- graph-set [r d a e]
  (let [h (heads (over r d))
        ;; authors MERGE: each names only themself
        a (cond-> a (contains? a :authors) (update :authors #(merge-props (get-in h [:graph :authors]) %)))
        g (own-words (:graph h) (merge-props (:graph h) a) a)
        d (d-heads d (cond-> {:graph g :ontology-graph? (= types-ontology (:ontology g))}
                       (contains? a :authors) (assoc :authors (or (:authors g) {}))
                       (contains? a :owner) (assoc :owner (:owner g))))
        drop-inherited (fn [d] (reduce (fn [d [id q]] (if (:inherited? q) (d-node d id :cqs nil) d))
                                       d (all-of (over r d) :cqs)))]
    (cond
      (not (or (contains? a :ontology) (contains? a :ontology-copy))) d
      ;; the ontology's competency questions travel in the copy and are
      ;; checked HERE, over this graph's data; the graph's own stay
      (:ontology-copy g)
      (reduce (fn [d {:keys [id] :as q}] (d-node d id :cqs (assoc (dissoc q :id) :inherited? true)))
              (-> d
                  (d-heads {:profile (profile/normalize (:ontology-copy g))
                            :ontology {:graph (:ontology g) :version (:ontology-version g)}})
                  drop-inherited)
              (:ontology-cqs g))
      ;; bound to an ontology graph that is not whole yet (a model made with
      ;; its data graph, 2026-12-05): an EMPTY vocabulary until the first
      ;; copy comes (the server's, graphs/sync-later!)
      (and (string? (:ontology g)) (not= types-ontology (:ontology g)))
      (-> d (d-heads {:profile (profile/normalize {:id (:ontology g) :title "" :node-types [] :relations []})
                      :ontology {:graph (:ontology g)}})
          drop-inherited)
      :else (-> d (d-heads {:profile nil :ontology nil}) drop-inherited))))

(defn- node-remove [r d a]
  (let [ov (over r d)
        [at _] (node ov a)]
    (case at
      :concepts (reduce (fn [d x] (d-edge d (edge-key x) nil))
                        (-> d (d-node a :concepts nil) (d-discard a))
                        (edges-of ov a))
      :proposals (-> d (d-node a :proposals nil) (d-discard a))
      :objects (reduce (fn [d l] (d-link d l false)) (d-node d a :objects nil) (links-of ov a))
      nil d
      (d-node d a at nil))))

(defn- edge-set [r d a b c w0 e]
  (let [ov (over r d)
        k [a c b]
        obj? #(= :objects (first (node ov %)))
        old (edge ov a b c)
        prop (edge-proposal ov a b c)
        stamp #(assoc % :changed-by (:ev/actor e) :changed-at (:ev/ts e))
        w (review-stamped (dissoc w0 :from :to :type :changed-by :changed-at :status) e)]
    (cond
      (and (obj? a) (obj? c)) (d-link d {:from a :to c :type b} true)
      (and (= :proposed (:status w0)) (nil? old))
      (d-prop d k (merge-props (merge prop {:from a :to c :type b :of :edge}) w))
      prop (-> d (d-prop k nil) (d-edge k (stamp (merge-props (dissoc prop :of) w))))
      :else (d-edge d k (let [base (or old {:from a :type b :to c :provenance :authored})]
                          (stamp (own-words base (reopened base (merge-props base w) w0 e) w0)))))))

(defn- edge-remove [r d a b c]
  (let [ov (over r d)
        k [a c b]
        link {:from a :to c :type b}]
    (cond
      (link? ov link) (d-link d link false)
      (edge-proposal ov a b c) (-> d (d-prop k nil) (d-discard k))
      :else (-> d (d-edge k nil) (d-discard k)))))

(defn- op-delta
  "One operation of a `change` event, applied mechanically: the same for
   every graph. Readers give the properties their meaning."
  [r d [op a b c w] e]
  (case op
    :graph-set (graph-set r d a e)
    :node-set (set-node r d a b e)
    :node-remove (node-remove r d a)
    :edge-set (edge-set r d a b c w e)
    :edge-remove (edge-remove r d a b c)))

(defn delta
  "What event `e` changes, read through reader `r`: a delta (above). Every
   event is a `change`, applied op by op; later ops see earlier ones."
  [r e]
  (if (= :change (:ev/type e))
    (reduce #(op-delta r %1 %2 e) {} (:ops e))
    {}))

(defn apply-delta
  "A delta onto a folded kg (the in-memory store; SQLite applies the same
   delta as rows)."
  [kg {:keys [nodes edges props links discarded heads]}]
  ;; the heads come whole with every delta (a pull with nothing new too): an
  ;; equal one keeps the kg identical, or every 10 s pull re-rendered the map
  (let [kg (reduce-kv (fn [kg k v] (cond (nil? v) (dissoc kg k) (= v (get kg k)) kg :else (assoc kg k v))) kg heads)
        kg (reduce-kv (fn [kg id [at n]]
                        (let [[old] (node-at kg id)
                              kg (if (and old (not= old at)) (update kg old dissoc id) kg)]
                          (if n (assoc-in kg [at id] n) (update kg at dissoc id))))
                      kg nodes)
        kg (if (seq edges)
             (loop [es (:edges kg) idx (edge-index kg) nbr (neighbour-index kg) [[k e] & more :as ds] (seq edges)]
               (if (seq ds)
                 (let [old (get idx k)
                       [from to] k
                       nbr (cond (and e (not old)) (-> nbr (update from (fnil conj #{}) k) (update to (fnil conj #{}) k))
                                 (and old (not e)) (-> nbr (update from disj k) (update to disj k))
                                 :else nbr)]
                   (recur (cond-> es old (disj old) e (conj e)) (if e (assoc idx k e) (dissoc idx k)) nbr more))
                 (assoc kg :edges es ::eidx idx ::nbr nbr)))
             kg)
        kg (reduce-kv (fn [kg k p] (if p (assoc-in kg [:proposals k] p) (update kg :proposals dissoc k))) kg props)
        kg (reduce-kv (fn [kg l v] (update kg :object-links (fnil (if v conj disj) #{}) l)) kg links)]
    (cond-> kg (seq discarded) (update :discarded into discarded))))

(def ^:dynamic *cycles*
  "Bound by `change-problem` to an atom: the change's new edges of acyclic
   relations, [from to type], gathered for ONE check at its end." nil)

;; --- includes (wiki/Ontology-Includes.md, slice 1) ------------------------------
;; An ontology INCLUDES another: the included declarations are written INTO it
;; as ordinary nodes, edges and questions carrying the ENGINE's mark
;; `:included-from {:graph G}` (G the graph that declares it; never a free
;; property, as `:reviewed`), named `prefix/name`. Only an include writes or
;; removes them — under `*including*`; every other write that would touch one
;; is refused (`:included-read-only`), so A implements, extends, narrows and
;; links what it included, never changes it. The pins live in the graph
;; property `:includes`, written the same way.

(def ^:dynamic *including*
  "Bound true by the writers an include's marks may pass through: the include
   itself, a copy of a graph (graphs/copy!), a demo seeded or replaced
   (demos/seed-one!, replace-one!). Unbound, the guard keeps included
   declarations read-only." nil)

(defn included?
  "Was node or edge `x` written by an include (its engine mark)?"
  [x]
  (some? (:included-from x)))

(defn included-name?
  "Does id `x` name an included declaration — `prefix/name` (an ontology's own
   names hold no «/»)?"
  [x]
  (str/includes? (profile/qname x) "/"))

(defn include-closure
  "Every pin of `includes` — each root, then what it brings."
  [includes]
  (mapcat #(when (map? %) (cons % (:brings %))) includes))

(def ^:private relation-words
  "What an ontology edge says of its RELATION — an included relation's own:
   an edge of A may not say it for it."
  [:label :inverse :description :ordering? :acyclic? :symmetric?])

(defn- own-name-problem
  "An ontology's own names hold no «/» — `prefix/name` is an included one's —
   but under a prefix the graph FORKED (`:forked` {prefix base-urn}: an
   including ontology imported, its included declarations made its own)."
  [h x]
  (let [nm (profile/qname x)]
    (when (and (str/includes? nm "/") (not (contains? (get-in h [:graph :forked]) (first (str/split nm #"/")))))
      {:error :own-name-slash :detail nm})))

(defn- unreadable
  "Why `x` — an op, the rest of an event, a type's id as the keyword it is read
   as — may not be stored: it holds what its stored text would not give back
   (`schema/unstorable`) — or nil."
  [x]
  (when-some [v (schema/unstorable x)]
    (if (keyword? v)
      (let [id (subs (str v) 1)]
        {:error :unreadable-id :id id
         :detail (str (pr-str id) " cannot be stored as an id: a relation or type id has no spaces, commas, quotes, brackets or other marks of that kind — letters, digits, \".\", \"_\" and \"-\" are fine")})
      {:error :invalid-schema
       :detail (cond (symbol? v) (str "a bare word where a value belongs: " v " — a text goes in quotes")
                     (string? v) "a text holds one half of a surrogate pair (a character cut in two): it would not read back as it was written"
                     :else (str "a value nested more than " schema/max-depth " levels deep"))})))

(defn- mark-problem
  "Why `v`, written as `:included-from`, is no include's mark, or nil."
  [v]
  (when-not (or (nil? v) (and (map? v) (= #{:graph} (set (keys v))) (schema/graph-id? (:graph v))))
    {:error :invalid-schema :detail {:included-from ["{:graph <the declaring graph's URN>}"]}}))

(defn- included-relation?
  "Is `type` a relation the graph included — has it an edge an include wrote?"
  [r type]
  (boolean (some #(included? (edge r (:from %) type (:to %))) (edges-of-type r type))))

(defn- new-edge-on-cycle
  "Among `cands` — new edges [from to type] of acyclic relation `type` — one
   that lies on a cycle of that relation as `r` stands, or nil. The graph had
   no cycle before the change, so any cycle runs through a new edge. One
   depth-first walk from their `to` ends, each node entered once: linear in
   what is reachable, where an edge-by-edge walk was quadratic on a long
   chain (a patch of 5 000 topics in one prerequisite chain: 36 s)."
  [r type cands]
  (let [cand? (set (map (fn [[a c]] [a c]) cands))
        on-cycle (fn [cyc] (let [pairs (partition 2 1 cyc)]
                             (or (some (fn [[x y]] (when (cand? [x y]) [x y type])) pairs)
                                 (let [[x y] (first pairs)] [x y type]))))]
    (loop [starts (distinct (map second cands)) color {}]
      (when-let [s (first starts)]
        (if (color s)
          (recur (rest starts) color)
          (let [res (loop [stack [[s (seq (successors r type s))]] path [s] color (assoc color s :gray)]
                      (if (empty? stack)
                        {:color color}
                        (let [[n succ] (peek stack)]
                          (if-let [m (first succ)]
                            (let [stack (conj (pop stack) [n (next succ)])]
                              (case (color m)
                                :gray {:cycle (conj (vec (drop-while #(not= m %) path)) m)}
                                :black (recur stack path color)
                                (recur (conj stack [m (seq (successors r type m))]) (conj path m) (assoc color m :gray))))
                            (recur (pop stack) (pop path) (assoc color n :black))))))]
            (if-let [cyc (:cycle res)]
              (on-cycle cyc)
              (recur (rest starts) (:color res)))))))))

(def palettes "The palettes an ontology's types may take (`:palette`, ui/palette-color): calm the default." ["calm" "vivid" "earth" "ocean" "colour-blind"])

(defn- op-problem
  "Why one op may not apply to the graph as it stands (read through `r`), or
   nil. Structure for every graph; conformance to the ontology in a data
   graph only — an ontology graph's edges ARE its relations (no usage checks
   there, Denis 2026-11-19)."
  [r [op a b c d] e & [migration?]]
  (let [h (heads r)
        ;; a MIGRATION (a change carrying a new ontology copy) is judged whole,
        ;; at its end — op by op only structure counts
        onto? (or (:ontology-graph? h) migration?)
        p (or (:profile h) profile/none)
        [at n] (when (#{:node-set :node-remove} op) (node r a))
        filed-as (fn [k id] (= k (first (node r id))))]
    (case op
      :graph-set
      (let [g (merge-props (:graph h) a)]
        (cond
          (and (contains? a :includes) (not *including*)) {:error :included-read-only :detail :includes}
          ;; a graph's ontology is asked about by its text (graphs/unseen): the same URN as a symbol passed (2026-12-26).
          ;; Text that is no graph id names no graph: a file whose vocabulary has none of its own (kg/loretile's «software»)
          (not (or (nil? (:ontology a)) (string? (:ontology a))))
          {:error :invalid-schema :detail {:ontology [(str "\"" types-ontology "\", or an ontology graph's URN as a string")]}}
          (not (or (nil? (:ontology-copy a)) (map? (:ontology-copy a))))
          {:error :invalid-schema :detail {:ontology-copy ["an ontology's declarations: a map"]}}
          ;; an ontology's types' palette (ui/palettes): one of `palettes`, nil to clear
          (and (contains? a :palette) (some? (:palette a)) (not (some #{(:palette a)} palettes)))
          {:error :invalid-schema :detail {:palette [(str "one of " (str/join ", " palettes) ", or nil")]}}
          (and (contains? a :forked) (not (or (nil? (:forked a)) (and (map? (:forked a)) (every? string? (keys (:forked a)))
                                                                         (every? schema/graph-id? (vals (:forked a)))))))
          {:error :invalid-schema :detail {:forked ["{prefix base-URN}: the prefixes an import made the graph's own"]}}
          ;; a PINNED data graph (E20, wiki/Flow.md § 3): {:urn versioned :hash}, a version of its own ontology
          (and (some? (:pinned-ontology a))
               (let [{:keys [urn hash]} (:pinned-ontology a)]
                 (not (and (map? (:pinned-ontology a)) (schema/versioned-urn? urn) (string? hash)
                           (= (schema/urn-base urn) (:ontology g))))))
          {:error :invalid-schema :detail {:pinned-ontology ["{urn hash}: a published version (a versioned URN) of the graph's own ontology"]}}
          ;; it keeps the copy it was made with: a new copy only with a new pin, in the same change
          (and (contains? a :ontology-copy) (:pinned-ontology (:graph h)) (not (contains? a :pinned-ontology)))
          {:error :pinned-ontology :detail (get-in h [:graph :pinned-ontology :urn])}
          (and (not migration?) (contains? a :ontology-copy) (:ontology-copy g))
          (let [v (profile/normalize (:ontology-copy g))]
            (cond (profile/problems v) {:error :bad-profile :detail (profile/problems v)}
                  (sync-breaks (materialize r) v) {:error :ontology-breaks-data :detail (sync-breaks (materialize r) v)}))
          ;; an author names only themself
          (and (contains? a :authors)
               (or (not (map? (:authors a)))
                   (some #(not= (:ev/actor e) %) (keys (:authors a)))
                   (some #(str/blank? (str %)) (vals (:authors a)))))
          {:error :invalid-schema :detail {:author ["an author names only themself"]}}
          (and (contains? a :owner) (some? (:owner a)) (str/blank? (get-in a [:owner :team])))
          {:error :invalid-schema :detail {:owner {:team ["a team is named"]}}}
          ;; a record graph (E8, `records-graph?`): true, or nil to take it off
          (and (contains? a :records) (not (contains? #{true nil} (:records a))))
          {:error :invalid-schema :detail {:records ["true marks a graph of records, nil takes it off"]}}
          ;; search settings (graph-store/search-config): property names, nothing else
          (some (fn [k] (when (contains? a k)
                          (let [v (get a k)]
                            (not (or (nil? v) (and (sequential? v) (every? #(and (string? %) (not (str/blank? %))) v)))))))
                [:search-fields :embed-fields])
          {:error :invalid-schema :detail {:search-fields ["a list of property names"]}}))

      :node-set
      (let [cls (if at (class-of at) (:is b))
            k (if at at (class-map (:is b)))
            sk (if (= :proposals k) :concepts k)
            kind (if (contains? b :kind) (:kind b) (:kind n))
            merged (merge (when (not= :proposals at) n) (dissoc b :is :status :updated))
            ;; a topic accepted as the op leaves it: one already, one it accepts or makes
            accepted? (and (nil? cls) (= :accepted (cond (contains? b :status) (:status b)
                                                         (= :concepts at) (:status n)
                                                         (nil? at) :accepted)))
            review (when (contains? b :reviewed) (review-problem e (:reviewed b) accepted?))
            ;; a question asked as a query: what it does not fit in the vocabulary it asks of (checked once)
            ;; checked when the write sets it — an edit of a question's other words never re-judges its query
            query-misfit (when (and (= :cq cls) (contains? b :query) (:query merged))
                           (some->> (:problems (query/check-now (:query merged) (query/vocabulary (if (:ontology-graph? h) (vocabulary (materialize r)) p))))
                                    (mapv :msg)))]
        (cond
          (and (not *including*) (or (contains? b :included-from) (included? n))) {:error :included-read-only :detail a}
          (and (contains? b :included-from) (mark-problem (:included-from b))) (mark-problem (:included-from b))
          (and (:ontology-graph? h) (nil? at) (contains? #{nil :cq} cls) (not (contains? b :included-from)) (own-name-problem h a))
          (own-name-problem h a)
          ;; a new type's id is a keyword wherever the ontology is read (`vocabulary`)
          (and (:ontology-graph? h) (nil? at) (nil? cls) (unreadable (keyword a))) (unreadable (keyword a))
          (some managed (keys b)) {:error :invalid-schema :detail {:node [(str "managed: " (pr-str (filterv managed (keys b))))]}}
          ;; records, writers, personal values (wiki/Flow.md § 14: E8, E14) — data graphs
          (and (nil? cls) (not (:ontology-graph? h)) (record-problem p e a n at kind b))
          (record-problem p e a n at kind b)
          review review
          (i18n-problem (:i18n b)) (i18n-problem (:i18n b))
          (and (contains? b :properties) (properties-problem (:properties b)))
          {:error :invalid-schema :detail {:properties [(properties-problem (:properties b))]}}
          (and (nil? cls) (not (:ontology-graph? h)) (marks-problem p e a n kind b))
          (marks-problem p e a n kind b)
          (and (contains? b :is) (not (contains? class-map (:is b)))) {:error :invalid-schema :detail {:is [(str "unknown class " (:is b))]}}
          (and at (contains? b :is) (not= (:is b) cls)) {:error :invalid-schema :detail {:is ["a node does not change class"]}}
          (and (:edit e) (nil? at)) {:error :missing :detail a}
          ;; an op on an unknown id that names neither a class nor a title refers
          ;; to nothing — a status for an item that is not there, an answer…
          (and (nil? at) (nil? (:is b)) (not (contains? b :title))) {:error :missing :detail a}
          (and (contains? b :status) (not (contains? (get statuses sk #{}) (:status b))))
          {:error :invalid-schema :detail {:status [(str "not a status of this node: " (:status b))]}}
          (and (contains? b :updated) (not= :sources at)) {:error :missing :detail a}
          (and (contains? b :answer) (or (not= :questions at) (str/blank? (:answer b)))) {:error :missing :detail a}
          ;; proposals: a slug IS the proposal's hash — never twice, never what was rejected
          (and (= :proposed (:status b)) (#{:concepts :proposals} at)) {:error :duplicate :detail a}
          (and (= :proposed (:status b)) (discarded? r a)) {:error :was-discarded :detail a}
          (and (nil? at) (nil? cls) (str/blank? (str (:title b)))) {:error :invalid-schema :detail {:title ["a new node is named"]}}
          ;; the model names its node types: a node of the graph is one of them
          (and (nil? cls) (not onto?) (nil? (profile/node-type-of p kind))) {:error :unknown-node-type :detail kind}
          ;; learning material keeps its shape (an object about one topic, an item's spec…)
          (and cls (schema/node-problem cls (assoc merged :id a))) {:error :invalid-schema :detail (schema/node-problem cls (assoc merged :id a))}
          ;; a competency question asks of the vocabulary — an ontology graph of its OWN
          (and (= :cq cls) (nil? at)
               (let [{:keys [relation from-type]} (:pattern b)
                     v (if (:ontology-graph? h) (vocabulary (materialize r)) p)]
                 (and relation (or (nil? (profile/relation v relation))
                                   (and from-type (nil? (profile/node-type-of v from-type))))))) {:error :unknown-relation :detail (:pattern b)}
          ;; a question asked as a query: it must fit the vocabulary it asks of, now
          query-misfit {:error :bad-query :detail query-misfit}
          (and (= :cq cls) (nil? at)
               (let [norm #(-> (str %) str/lower-case str/trim (str/replace #"\s+" " "))
                     q (norm (:question b))]
                 (some #(= q (norm (:question (second %)))) (all-of r :cqs)))) {:error :duplicate :detail (:question b)}
          (and (= :cqs at) (:inherited? n)) {:error :ontology-elsewhere :detail (get-in h [:ontology :graph])}))

      :node-remove
      (cond (nil? at) {:error :missing :detail a}
            (and (included? n) (not *including*)) {:error :included-read-only :detail a}
            ;; a record stays as written (E8): a person touches none, a client removes none
            (and (not (:ontology-graph? h)) (typing/record-type? p (:kind n)))
            (if (client? (:ev/actor e)) {:error :record-immutable :detail [a]} {:error :record-read-only :detail a})
            (and (= :concepts at) (some (fn [[_ crs]] (some #(= a (first %)) (:targets crs))) (all-of r :courses))) {:error :in-course :detail a}
            (and (= :cqs at) (:inherited? n)) {:error :ontology-elsewhere :detail (get-in h [:ontology :graph])})

      :edge-set
      (let [obj (fn [id] (let [[k x] (node r id)] (when (= :objects k) x)))
            oa (obj a) oc (obj c)
            old-e (edge r a b c)
            new? (nil? old-e)
            proposing? (and new? (= :proposed (:status d)))
            known? #(#{:concepts :proposals} (first (node r %)))
            bad (when (and new? (not onto?)) (bad-edge-for-profile r p {:from a :to c :type b}))
            ;; accepted as the op leaves it: an edge already, or one it makes (a
            ;; proposal accepted, a link written) — never a proposal, never an object
            ;; link; a mark alone names an edge that is there (a bulk mark must not
            ;; bring back a link removed meanwhile)
            review (when (contains? d :reviewed)
                     (if (and new? (= [:reviewed] (keys d)) (nil? (edge-proposal r a b c)))
                       {:error :missing :detail [a c b]}
                       (review-problem e (:reviewed d) (not (or oa oc (= :proposed (:status d)))))))
            ;; included declarations are read-only (wiki/Ontology-Includes.md § 2.2)
            marked-op? (contains? d :included-from)
            marked-end? #(included? (second (node r %)))
            sets? (fn [ks] (some #(some? (get d %)) ks))
            read-only
            (when-not *including*
              (cond
                ;; (marks live in ontology graphs: a data graph's big patch asks no more of its store)
                (or marked-op? (included? old-e) (and (:ontology-graph? h) (included? (edge-proposal r a b c))))
                {:error :included-read-only :detail [a c b]}
                ;; an included type or interface implements and extends only what it brought
                (and new? (#{:implements :extends} b) (marked-end? a))
                {:error :included-read-only :detail [a c b]}
                ;; an own edge of an included relation: its words and fields are the relation's own
                (and (:ontology-graph? h) (namespace b) (or (sets? relation-words) (some? (get-in d [:properties "fields"])))
                     (included-relation? r b))
                {:error :included-read-only :detail [a c b]}
                ;; a link rule counts the links of a type: only of A's own
                (and (:ontology-graph? h) (marked-end? a) (or (some? (get-in d [:properties "min"])) (some? (get-in d [:properties "max"]))))
                {:error :included-read-only :detail [a c b]}))
            ;; an own edge naming «prefix/x» names a relation an include brought
            own-name (when (and (:ontology-graph? h) (included-name? b) (not marked-op?) (not (included-relation? r b)))
                       (own-name-problem h b))]
        (cond
          read-only read-only
          (and (contains? d :included-from) (mark-problem (:included-from d))) (mark-problem (:included-from d))
          own-name own-name
          review review
          (i18n-problem (:i18n d)) (i18n-problem (:i18n d))
          (and (contains? d :properties) (properties-problem (:properties d)))
          {:error :invalid-schema :detail {:properties [(properties-problem (:properties d))]}}
          (or oa oc)
          (when-not (and oa oc (not= a c) (= (:concept-id oa) (:concept-id oc)) (schema/object-link-type? b))
            {:error :bad-object-link :detail {:from a :to c :type b}})
          (and (= :proposed (:status d)) (not new?)) {:error :duplicate :detail [a c b]}
          proposing?
          (cond (not (and (known? a) (known? c))) {:error :missing-endpoint :detail [a c b]}
                (or (edge-proposal r a b c) (discarded? r [a c b])) {:error :duplicate :detail [a c b]}
                bad bad)
          (not (and (filed-as :concepts a)
                    (or (filed-as :concepts c) (and (= :grounded-in b) (filed-as :sources c)))))
          {:error :missing-endpoint :detail [a c b]}
          bad bad
          (and new? (not onto?) (profile/acyclic? p b)
               ;; inside a change the new edges are checked together at its end
               (if *cycles* (do (swap! *cycles* conj [a c b]) false) (reaches? r b c a)))
          {:error :requires-cycle :detail [a c b]}))

      :edge-remove
      (cond (not (or (edge r a b c) (edge-proposal r a b c) (link? r {:from a :to c :type b})))
            {:error :missing :detail [a c b]}
            (and (not *including*) (:ontology-graph? h) (or (included? (edge r a b c)) (included? (edge-proposal r a b c))))
            {:error :included-read-only :detail [a c b]}))))
;; --- undo (2026-11-20): an edit is never erased, it is reversed ---------------
;; The log is append-only, so an undo is a NEW `change` whose ops put back
;; what an event changed, computed from the graph as it stood BEFORE it.

(defn- re-marked
  "Op map `m` writing a stored review mark back: the mark again (true) — an
   op names no reviewer, the person undoing marks it."
  [m]
  (cond-> m (:reviewed m) (assoc :reviewed true)))

(defn- as-props
  "A filed node as the node-set that writes it back."
  [k n]
  (re-marked (cond-> (apply dissoc n managed) (class-of k) (assoc :is (class-of k)))))

(defn restore-node-ops
  "Ops that bring node `id` back as it stood in `kg`: a topic with its
   links, its objects and items; any other node alone (a proposal is not
   restored — it was rejected)."
  [kg id]
  (when-let [[k n] (node-at kg id)]
    (case k
      :proposals nil
      :concepts
      (let [own (fn [m f] (filter #(= id (f (val %))) (get kg m)))
            objs (own :objects :concept-id)
            oids (set (map key objs))]
        (vec (concat [[:node-set id (as-props k n)]]
                     (for [e (:edges kg)
                           :when (and (or (= id (:from e)) (= id (:to e))) (not= :grounded-in (:type e))
                                      (get-in kg [:concepts (if (= id (:from e)) (:to e) (:from e))]))]
                       [:edge-set (:from e) (:type e) (:to e) (re-marked (dissoc e :from :to :type :changed-by :changed-at))])
                     (for [[oid o] objs] [:node-set oid (as-props :objects o)])
                     (for [[iid i] (own :items :primary-concept-id)] [:node-set iid (as-props :items i)])
                     (for [l (:object-links kg) :when (and (oids (:from l)) (oids (:to l)))]
                       [:edge-set (:from l) (:type l) (:to l) {}]))))
      [[:node-set id (as-props k n)]])))

(defn- back
  "What undoes setting keys `ks` of `m` (the op's map) on `old`: each key's old
   value — and inside :properties each property's, nil for one it added."
  [old m ks]
  (into {} (for [k ks]
             (if (and (= :properties k) (map? (get m k)))
               [k (into {} (for [pk (keys (get m k))] [pk (get-in old [:properties pk])]))]
               [k (if (= :reviewed k) (when (get old k) true) (get old k))]))))

(defn- with-shipped
  "Keys `ks` an undo restores, with `:i18n` when op map `m` rewrote a text of
   `old` that carried translations (`own-words` dropped them)."
  [old m ks]
  (cond-> ks (and (:i18n old) (not (contains? m :i18n)) (some #(contains? m %) shipped-texts)) (conj :i18n)))

(defn- inverse-op
  "The ops that undo one op, read off the graph just before it."
  [kg [op a b c d]]
  (case op
    :graph-set [[:graph-set (into {} (for [k (keys a)] [k (get-in kg [:graph k])]))]]
    :node-set (let [[k n] (node-at kg a)]
                (if (and n (not= :proposals k))
                  (when-let [ks (seq (keys (apply dissoc b (concat managed [:is :updated]))))]
                    [[:node-set a (back n b (with-shipped n b ks))]])
                  [[:node-remove a]]))
    :node-remove (restore-node-ops kg a)
    :edge-set (if-let [old (first (filter (same-edge? [a b c]) (:edges kg)))]
                [[:edge-set a b c (back old d (with-shipped old d (keys (dissoc d :from :to :type :status))))]]
                [[:edge-remove a b c]])
    :edge-remove (cond
                   (contains? (:object-links kg) {:from a :to c :type b}) [[:edge-set a b c {}]]
                   :else (when-let [old (first (filter (same-edge? [a b c]) (:edges kg)))]
                           [[:edge-set a b c (re-marked (dissoc old :from :to :type :changed-by :changed-at))]]))))

(defn undoable?
  "Is `e` an edit undo covers? Every write is a `change`."
  [e]
  (= :change (:ev/type e)))

(defn undo-ops
  "The ops of a `change` that reverses event `e`, given the graph as it
   stood before `e`; nil when there is nothing to reverse."
  [kg-before e]
  (when (= :change (:ev/type e))
    (loop [k kg-before [o & more] (:ops e) inv ()]
      (if o
        (recur (apply-delta k (op-delta (map-reader k) {} o e)) more (concat (inverse-op k o) inv))
        (not-empty (vec inv))))))

(defn- coded
  "A misfit's `why` ({field [words]}) beside the same fields' reasons with
   their rule codes and limits (`typing/node-problems` / `edge-problems`
   for `x`): what the app says in its own language, never malli's English
   (loretile.fields/misfit-words)."
  [why reasons]
  (not-empty (select-keys reasons (keys why))))

(defn- misfits
  "The nodes ([id filed-key node]) whose free properties do not fit their
   type under profile `p` — {:error :property-misfit :detail [[id type why
   coded] …]}, the first 50, so a big patch is fixed in one round — or nil
   (`coded`: the reasons with their rules, for the app's words). A
   proposal's required fields wait for its acceptance (open decision 1).
   `judge` (fn [id at n why] → why or nil) keeps only what counts."
  ([p nodes] (misfits p nodes nil))
  ([p nodes judge]
   (let [by-id (into {} (for [[id at n] nodes] [id [at n]]))]
     (some-> (misfits p nodes judge typing/node-problem 50)
             (update :detail (fn [d] (mapv (fn [[id _ why :as x]]
                                             (let [[at n] (by-id id)]
                                               (conj x (coded why (typing/node-problems p n (= :proposals at))))))
                                           d))))))
  ([p nodes judge check cap]
   (let [bad (for [[id at n] nodes
                   :let [why (check p n (= :proposals at))
                         why (if (and why judge) (judge id at n why) why)] :when why]
               [id (some-> (:kind n) profile/qname) why])]
     (when (seq bad) {:error :property-misfit :detail (vec (cond->> bad cap (take cap)))}))))

(defn- broken
  "Of `why` (the misfits of node `id`, filed under `at`, as change `ops`
   leaves it — `n`), what the change BREAKS (2026-12-03): all of them for a
   node it makes, retypes or accepts; else the properties it writes and any
   misfit it adds. A misfit the node already held, in a property the change
   leaves alone, does not block an unrelated edit — the popup shows it to be
   removed. Read through `r`, the graph before the change; `check` judges
   (`typing/node-problem`, or `node-problems` for every rule)."
  [r p ops id at n why check]
  (let [[at0 n0] (node r id)]
    (if (or (nil? n0) (not= at at0) (not= (:kind n) (:kind n0)))
      why
      (let [touched (set (for [[op a b] ops :when (and (= :node-set op) (= id a)) k (keys (:properties b))] k))
            before (check p n0 (= :proposals at0))]
        (not-empty (into {} (filter (fn [[f ms]] (or (touched f) (not= ms (get before f)))) why)))))))

(defn- keys-of
  "[id kind field value] of each node ([id node]) whose type under `p`
   declares an identity it holds a value for."
  [p nodes]
  (for [[id n] nodes
        :let [f (:identity (profile/node-type-of p (:kind n)))
              v (when (string? f) (get-in n [:properties f]))]
        :when (some? v)]
    [id (:kind n) f v]))

(defn- shared-keys
  "[type field value [ids]] of each identity value two of `ks` (`keys-of`) hold."
  [ks]
  (for [[[kind f v] xs] (group-by #(subvec % 1) ks) :when (< 1 (count xs))]
    [(profile/qname kind) f v (vec (sort (map first xs)))]))

(defn- identity-taken
  "A type's identity names ONE node (2026-12-02): the topics and proposals
   change delta `d` writes, against each other and against the stored ones
   (read through `r`, the graph BEFORE the change — a stored node the change
   rewrites or removes counts as it leaves it). A proposal counts: accepted,
   it is the same node under the same id. {:error :identity-taken :detail
   [[type field value [holder writer]]]} — the first, or `all?` every one —
   or nil."
  [r p d & [all?]]
  (let [dn (:nodes d)
        ks (vec (keys-of p (for [[id [at n]] dn :when (and n (#{:concepts :proposals} at))] [id n])))
        stored (fn [[id kind f v]]
                 (when-let [other (first (remove #(or (= id %) (contains? dn %)) (keyed r kind f v)))]
                   [(profile/qname kind) f v [other id]]))
        hits (if all?
               (concat (shared-keys ks) (keep stored ks))
               (some-> (or (first (shared-keys ks)) (some stored ks)) vector))]
    (when (seq hits) {:error :identity-taken :detail (vec hits)})))

(defn- link-excess
  "The first link rule with a max that node `from`'s edges of relation `rel`
   break, read through `r` under profile `p`:
   {:error :too-many-links :detail [from rel to-type max n]}, or nil;
   `all?`: every rule it breaks, a seq."
  [r p from rel & [all?]]
  (when-let [rules (seq (filter :max (:rules (profile/relation p rel))))]
    (let [kinds-of #(some->> (node r %) second :kind (profile/kinds-of p))
          mine (kinds-of from)
          tos (map kinds-of (successors r rel from))
          broke (fn [{:keys [to max] :as rule}]
                  (when (contains? mine (:from rule))
                    (let [n (count (filter #(contains? % to) tos))]
                      (when (> n max) {:error :too-many-links :detail [from (profile/qname rel) (profile/qname to) max n]}))))]
      (if all? (seq (keep broke rules)) (some broke rules)))))

(defn- edge-misfits
  "The edges whose properties do not fit their relation's fields under `p`
   — {:error :edge-misfit :detail [[from rel to why coded] …]}, the first 50
   — or nil (`coded` as `misfits`')."
  ([p edges] (some-> (edge-misfits p edges typing/edge-problem 50)
                     (update :detail (fn [d] (let [by (into {} (for [e edges] [[(:from e) (profile/qname (:type e)) (:to e)] e]))]
                                               (mapv (fn [[from rel to why :as x]] (conj x (coded why (typing/edge-problems p (by [from rel to]))))) d))))))
  ([p edges check cap]
   (let [bad (for [e edges :let [why (check p e)] :when why]
               [(:from e) (profile/qname (:type e)) (:to e) why])]
     (when (seq bad) {:error :edge-misfit :detail (vec (cond->> bad cap (take cap)))}))))

(defn- typed-edges-problem
  "A typed data graph's edges `es` (as they stand after the change), read
   through `r`: their fields, then every max their from-nodes break — the
   first problem, or `all?` a seq of every one (`typing/edge-problems`)."
  [r p es & [all?]]
  (if all?
    (concat (some-> (edge-misfits p es typing/edge-problems nil) vector)
            (mapcat (fn [[from rel]] (link-excess r p from rel true)) (distinct (map (juxt :from :type) es))))
    (or (edge-misfits p es)
        (some (fn [[from rel]] (link-excess r p from rel)) (distinct (map (juxt :from :type) es))))))

(def ^:private prefix-re #"[A-Za-z][A-Za-z0-9_-]{0,31}")

(defn- include-entry-problem
  "Why `x` is no entry of `:includes` (or of an entry's `:brings`), or nil."
  [x]
  (cond (not (map? x)) "an include is a map {:urn :prefix :brings? …}"
        (not (schema/versioned-urn? (:urn x))) "an include names a published version by its URN: urn:…:name:1.3.0"
        (not (and (string? (:prefix x)) (re-matches prefix-re (:prefix x)))) "a prefix is a short name: a letter, then letters, digits, _ or -"
        (not (or (nil? (:brings x)) (sequential? (:brings x)))) ":brings is a list of the includes it brings"))

(defn- cq-fits?
  "Does competency question `q` ask only of what vocabulary `v` names?"
  [v q]
  (let [{:keys [relation from-type]} (:pattern q)]
    (and (or (nil? relation) (and (profile/relation v relation) (or (nil? from-type) (profile/node-type-of v from-type))))
         (or (nil? (:query q)) (empty? (:problems (query/check-now (:query q) (query/vocabulary v))))))))

(defn- include-problem
  "The INCLUDE CHECK (wiki/Ontology-Includes.md § 2.3): a change that writes
   `:includes`, judged whole — `r` the ontology graph before it, `after` as
   it would leave it, `e` the event (its `:ev/ns` the graph's URN). In turn:
   the pins' shape; NAMES — one prefix one URN, every marked declaration
   named `prefix/name` under its declaring graph's prefix, no included edge
   over one of A's own; one VERSION of each URN across every root's closure
   (no diamond) and never A itself (no cycle); IN USE — a marked
   declaration removed that A's own edges touch (read BEFORE the change: a
   node-remove takes its edges along) or a relation gone that A's own edges
   or questions still name; then the vocabulary as a draft, and the model
   check staged: an earlier stage failing BEFORE refuses (fix the model
   first — it would hide the include's problems), else every problem AFTER
   that was not there before. The first problem, or nil."
  [r after ops e]
  (let [incs (get-in (heads after) [:graph :includes])
        closure (when (sequential? incs) (mapcat #(when (map? %) (cons % (:brings %))) incs))
        base (comp schema/urn-base :urn)
        kb (materialize r)
        ka (materialize after)
        shape (cond (not (:ontology-graph? ka)) "only an ontology graph includes another"
                    (not (or (nil? incs) (sequential? incs))) ":includes is a list of the roots included"
                    :else (some include-entry-problem (concat incs closure)))]
    (or
     (when shape {:error :invalid-schema :detail {:includes [shape]}})
     (let [forked (get-in (heads after) [:graph :forked])]
       (some (fn [[pfx xs]] (let [us (sort (distinct (concat (map base xs) (some-> (get forked pfx) vector))))]
                              (when (or (< 1 (count us)) (contains? forked pfx)) {:error :include-prefix-taken :detail [pfx (vec us)]})))
             (group-by :prefix closure)))
     (some (fn [[b xs]] (let [vs (sort (distinct (map :urn xs)))]
                          (when (< 1 (count vs)) {:error :include-diamond :detail [b (vec vs)]})))
           (group-by base closure))
     (some #(when (= (schema/urn-base (:ev/ns e)) (base %)) {:error :include-cycle :detail (:urn %)}) closure)
     (let [ns-of (into {} (map (juxt :prefix base)) closure)
           bases (set (vals ns-of))
           named? (fn [nm] (let [[p x & more] (str/split (profile/qname nm) #"/" -1)]
                             (when (and (seq x) (empty? more)) (ns-of p))))]
       (some (fn [[op a b c d]]
               (case op
                 :node-set (when-let [m (:included-from b)]
                             (when-not (= (:graph m) (named? a)) {:error :include-bad-name :detail a}))
                 :edge-set (when-let [m (:included-from d)]
                             (cond (not (and (bases (:graph m)) (if (namespace b) (named? b) (#{:implements :extends} b))))
                                   {:error :include-bad-name :detail [a c b]}
                                   (some-> (edge r a b c) included? not) {:error :include-edge-taken :detail [a c b]}))
                 nil))
             ops))
     (let [gone (set (for [[op a] ops :when (and (= :node-remove op) (included? (second (node-at kb a))))] a))
           cut (set (for [[op a b c] ops :when (= :edge-remove op)] [a c b]))
           touching (for [id (sort gone) x (edges-at kb id) :when (not (or (included? x) (cut (edge-key x))))] x)
           marked-of (fn [k t] (some #(and (= t (:type %)) (included? %)) (:edges k)))
           lost-rels (set (for [x (:edges kb) :let [t (:type x)] :when (and (namespace t) (included? x) (not (marked-of ka t)))] t))
           stranded (for [x (:edges ka) :when (and (lost-rels (:type x)) (not (included? x)))] x)
           vb (when (:ontology-graph? kb) (vocabulary kb))
           va (vocabulary ka)
           cqs (when vb (for [[id q] (sort-by key (:cqs ka)) :when (and (not (included? q)) (cq-fits? vb q) (not (cq-fits? va q)))] id))
           es (vec (distinct (map edge-key (concat touching stranded))))]
       (when (or (seq es) (seq cqs))
         {:error :include-in-use :detail (cond-> {} (seq es) (assoc :edges es) (seq cqs) (assoc :questions (vec cqs)))}))
     (let [va (vocabulary ka)]
       (or (when-let [why (profile/draft-problems va)] {:error :bad-profile :detail why})
           (let [[stage was] (when (:ontology-graph? kb) (typing/staged-problems (vocabulary kb)))]
             (if (and stage (not= :effect stage))
               {:error :include-model-first :detail (vec (take 20 was))}
               (when-let [new (seq (remove (set was) (typing/problems va)))]
                 {:error :bad-model :detail (vec (take 20 new))}))))))))

(defn fork-includes
  "An imported log (store/read-log) made the graph's OWN (wiki/Ontology-Includes.md § 2.2): only
   an include writes what it marks, and an import is none — so every
   `:included-from` mark is taken off and every `:includes` (the pins) becomes
   `:forked` {prefix base-URN} — the prefixes its declarations keep, now its
   own names. [events forked?]."
  [evs]
  (let [seen (volatile! {})
        hit (volatile! false)
        op (fn [[o a b c d :as x]]
             (case o
               :graph-set (if (and (map? a) (contains? a :includes))
                            (do (vreset! hit true)
                                (doseq [i (mapcat #(when (map? %) (cons % (:brings %))) (:includes a))
                                        :when (and (string? (:prefix i)) (string? (:urn i)))]
                                  (vswap! seen assoc (:prefix i) (schema/urn-base (:urn i))))
                                [o (-> a (dissoc :includes) (assoc :forked @seen))])
                            x)
               :node-set (if (and (map? b) (contains? b :included-from)) (do (vreset! hit true) [o a (dissoc b :included-from)]) x)
               :edge-set (if (and (map? d) (contains? d :included-from)) (do (vreset! hit true) [o a b c (dissoc d :included-from)]) x)
               x))
        ;; the prefixes first: the declarations after them in the change are named under them
        first? (fn [[o a]] (and (= :graph-set o) (map? a) (contains? a :forked)))
        out (mapv #(if (vector? (:ops %))
                     (update % :ops (fn [ops] (let [xs (mapv op ops)] (into (filterv first? xs) (remove first? xs)))))
                     %)
                  evs)]
    [out @hit]))

(defn- includes-change?
  "Does change `ops` write the pins (`:includes`)?"
  [ops]
  (some (fn [[op a]] (and (= :graph-set op) (map? a) (contains? a :includes))) ops))

(defn- stale-problems
  "A change made against the graph at event `(:ev/base e)` — a card proposed
   then, accepted now (ops/based): each node or accepted link `ops` write
   that stood then and SAYS something else now (`content-changed?`: a review
   mark or a stamp is no change), or is gone — {:error :stale-base :detail
   id | [from type to]}. What was not there then is not judged (a card's own
   new node, or one another card made since); no base, nothing judged; a
   reader with no history (a folded kg) judges nothing."
  [r ops e]
  (when-let [n (:ev/base e)]
    (for [k (distinct (keep (fn [[op a b c]] (case op (:node-set :node-remove) a (:edge-set :edge-remove) [a c b] nil)) ops))
          :let [then (was r k n)]
          :when (and (some? then) (not (#{::now ::unknown} then)))
          :let [node? (string? k)
                now (if node? (node r k) (edge r (k 0) (k 2) (k 1)))]
          :when (if node?
                  (or (not= (first then) (first now)) (content-changed? (second then) (second now)))
                  (or (nil? now) (content-changed? then now)))]
      {:error :stale-base :detail (if node? k [(k 0) (k 2) (k 1)])})))

(defn- change-problems
  "The problems of change `ops` read through `r`, in the order the guard
   meets them, and the reader over the graph as the change would leave it:
   [problems after]. Ops are judged in order on the graph as it would stand:
   the delta built so far, seen over `r`; then the change as a whole. The
   first problem stops it (`change-problem`) — unless `all?` (POST
   /api/validate): then an op refused is noted with its index (:op) and
   left out — a node still set, so what follows is judged with it there —
   and every problem at the end is listed (a typed graph's misfits whole,
   each identity taken, each rule broken)."
  [r ops e all?]
  (let [migration? (and (not (:ontology-graph? (heads r)))
                        (some (fn [[op a]] (and (= :graph-set op) (contains? a :ontology-copy) (:ontology-copy a))) ops))
        cycles (atom [])
        ;; made against an older graph (a card's base): judged first, on the graph before the change
        stale (concat (some-> (unreadable (dissoc e :ops)) vector) (stale-problems r ops e))
        [d op-errs]
        (if (and (seq stale) (not all?))
          [nil [(first stale)]]
          (loop [d {} i 0 [o & more] ops errs (vec stale)]
            (if-not o
              [d errs]
              (if-let [x (or (when all? (some->> (schema/op-explain o) (hash-map :error :invalid-schema :detail)))
                             (binding [*cycles* cycles] (op-problem (over r d) o e migration?))
                             ;; whatever else it may be: nothing is stored that does not read back —
                             ;; but a removal names what is there: the way out for an old bad id
                             (when-not (#{:node-remove :edge-remove} (first o)) (unreadable o)))]
                (if all?
                  (recur (if (= :node-set (first o)) (or (try (op-delta r d o e) (catch #?(:clj Exception :cljs :default) _ nil)) d) d)
                         (inc i) more (conj errs (assoc x :op i)))
                  [nil [x]])
                (recur (op-delta r d o e) (inc i) more errs)))))]
    (if (and (not all?) (seq op-errs))
      [op-errs nil]
      (let [after (over r d)
            gone (for [[id [at n]] (:nodes d)
                       :when (and (= :concepts (first (node r id))) (not (and n (= :concepts at))))]
                   id)
            cycle (some (fn [[type cands]] (new-edge-on-cycle after type cands)) (group-by #(nth % 2) @cycles))
            ends
            (concat
             ;; the change's new edges of acyclic relations, checked together
             (when cycle [{:error :requires-cycle :detail cycle}])
             (lazy-seq
              (concat
               ;; a topic removed takes its material with it, or hands it over (a
               ;; split): no object or item is left about nothing
               (when (and (seq gone) (some #(seq (children after %)) gone))
                 [{:error :bad-split :detail :material-unassigned}])
               ;; an include, judged whole (wiki/Ontology-Includes.md § 2.3)
               (when (includes-change? ops) (some-> (include-problem r after ops e) vector))
               (cond
                 (:ontology-graph? (heads after))
                 ;; the CHANGE is judged, not the whole ontology (issue #13, 2026-12-20): a problem
                 ;; already there before it refuses nothing — one left anywhere blocked every
                 ;; later edit, unrelated ones too, and so the very edit that would fix it
                 (some-> (let [v (vocabulary (materialize after))
                               was (when (:ontology-graph? (heads r)) (delay (vocabulary (materialize r))))
                               why (profile/draft-problems v)]
                           (if (and why (not (and was (= why (profile/draft-problems @was)))))
                             {:error :bad-profile :detail why}
                             ;; the model check (loretile.typing) while the model is WRITTEN: only
                             ;; what can never become right is refused; the rest waits for the copy
                             (when-let [why (not-empty (let [now (typing/draft-problems v)]
                                                         (if (and (seq now) was) (vec (remove (set (typing/draft-problems @was)) now)) now)))]
                               {:error :bad-model :detail (vec (take 20 why))})))
                         vector)
                 ;; a migration (2026-11-20): the new copy and the retyped data,
                 ;; judged together — whole, nothing left without meaning, every
                 ;; edge fitting its relation
                 migration?
                 ;; read through the reader — the topics, proposals and edges only: a big
                 ;; graph is never built in memory with its material (Big-Graphs slice 6)
                 ;; `all?` (validation, the rebind preview): every misfitting edge and
                 ;; every later problem listed — once the structure holds
                 (let [p (:profile (heads after))
                       k {:concepts (into {} (all-of after :concepts)) :proposals (into {} (all-of after :proposals))
                          :edges (vec (all-edges after))}
                       kind-of #(get-in k [:concepts % :kind])
                       structure
                       (cond
                         (profile/problems p) {:error :bad-profile :detail (profile/problems p)}
                         (sync-breaks k p) {:error :ontology-breaks-data :detail (sync-breaks k p)}
                         ;; a node with NO type: `sync-breaks` counts only kinds held, and op by op
                         ;; a migration skips the type check — a patch's create, or a first change
                         ;; bound by the server, let a kindless node in (2026-12-06)
                         (some (fn [[_ n]] (and (not= :edge (:of n)) (nil? (profile/node-type-of p (:kind n)))))
                               (mapcat k [:concepts :proposals]))
                         {:error :unknown-node-type :detail nil}
                         (typing/problems p) {:error :bad-model :detail (vec (take 20 (typing/problems p)))})
                       misfit-edges (for [e (:edges k)
                                          :when (and (not= :grounded-in (:type e))
                                                     (not (profile/fits? p (:type e) (kind-of (:from e)) (kind-of (:to e)))))]
                                      {:error :relation-misfit :detail [(:from e) (:to e) (:type e)]})
                       nodes (for [at [:concepts :proposals] [id n] (get k at)] [id at n])
                       ;; a newly declared identity the data already shares: every pair named
                       dup (fn [] (when-let [dup (seq (shared-keys (keys-of p (mapcat k [:concepts :proposals]))))]
                                    {:error :identity-taken :detail (vec (take 50 dup))}))
                       typed-es (remove #(= :grounded-in (:type %)) (:edges k))]
                   (cond
                     structure [structure]
                     all? (concat (take 50 misfit-edges)
                                  ;; every node against the new copy's schemas: the misfits listed
                                  (some-> (misfits p nodes) vector)
                                  (some-> (dup) vector)
                                  ;; every edge against its relation's fields and maxima
                                  (when (typing/typed? p) (typed-edges-problem after p typed-es true)))
                     :else (some-> (or (first misfit-edges)
                                       (misfits p nodes)
                                       (dup)
                                       (when (typing/typed? p) (typed-edges-problem after p typed-es)))
                                   vector)))

                 ;; a typed data graph (loretile.typing): every node the change
                 ;; touched, as it stands after it, against its type's schema —
                 ;; refused for what the change breaks (`broken`)
                 :else
                 (let [p (:profile (heads after))]
                   (when (and p (typing/typed? p))
                     (let [check (if all? typing/node-problems typing/node-problem)
                           nodes (for [[id [at n]] (:nodes d) :when (and n (#{:concepts :proposals} at))] [id at n])
                           judge #(broken r p ops %1 %2 %3 %4 check)
                           ;; the edges the change wrote; a node retyped counts its edges again
                           es (concat (keep val (:edges d))
                                      (for [[id [at n]] (:nodes d) :when (and n (= :concepts at))
                                            e (edges-of after id) :when (= id (:from e))] e))]
                       (if all?
                         (concat (some-> (misfits p nodes judge check nil) vector)
                                 (some-> (identity-taken r p d true) vector)
                                 (typed-edges-problem after p es true))
                         (some-> (or (misfits p nodes judge)
                                     (identity-taken r p d)
                                     (typed-edges-problem after p es))
                                 vector)))))))))]
        [(if all? (into op-errs ends) ends) after]))))

(defn- change-problem
  "The first problem of change `ops` read through `r` (`change-problems`), or nil."
  [r ops e]
  (first (first (change-problems r ops e false))))

(defn every-problem
  "What `guard-with` would refuse of event `e` read through `r`, ALL of it
   (POST /api/validate, MCP's validate-json): {:problems [{:error :detail
   :op?}] — :op the index of an op refused on its own — :gaps {id [{:relation
   :to :min :have}]}}: the link minima nodes `ids` fall short of as the
   change's sound part leaves them (`link-gaps`' rule: a gap, never a
   refusal). Nothing is written."
  [r e ids]
  (let [[ps after] (change-problems r (:ops e) e true)
        p (:profile (heads after))]
    {:problems (vec ps)
     :gaps (if p
             (gaps-of p #(let [[at n] (node after %)] (when (= :concepts at) (:kind n)))
                      (fn [id rel] (successors after rel id)) ids)
             {})}))

(defn guard-with
  "nil when event may be appended, else {:error ...}, judged through reader
   `r` (a folded kg's, or the projection's). Every event is a `change`; its
   ops are checked in order on the graph as it would stand, the whole event
   refused at the first problem."
  [r e]
  (if-not (schema/valid? e)
    {:error :invalid-schema :detail (schema/explain e)}
    (change-problem r (:ops e) e)))

(defn guard
  "`guard-with` over a folded kg."
  [kg e]
  (guard-with (map-reader kg) e))

;; ---------------------------------------------------------------------------
;; the fold

(defn apply-event
  "One event onto a folded graph: its delta, read through the graph itself."
  [kg e]
  (if (= :change (:ev/type e)) (apply-delta kg (delta (map-reader kg) e)) kg))

(defn author-name
  "Who an actor id is: the name the graph's log gives it, else the id."
  [kg actor]
  (or (get-in kg [:authors actor]) actor))

(defn kg
  "The graph IS this fold."
  [events]
  (reduce apply-event empty-kg events))

(defn replay
  "Fold `events` onto `base` (a kg) through the guard, event by event, the
   way they would have been appended: {:kg} or {:bad e :error err} at the
   first refusal. An imported log is untrusted — the schema alone let a
   crafted file declare `implements` as a relation, a cycle or a
   dangling edge (security review 2026-10-03 #3; review 2026-10-16 A3)."
  [base events]
  (reduce (fn [acc e]
            (if-let [err (guard (:kg acc) e)]
              (reduced {:bad e :error err})
              (update acc :kg apply-event e)))
          {:kg base} events))

(defn- vocabulary*
  "An ontology graph's vocabulary, READ OUT of its nodes and edges
   (wiki/Property-Graph.md): each node a type (title = its name, definition
   = what it is, `:color`, `:icon`) — unless its kind says
   `interface` or `value-type` (typed ontologies, wiki/Typed-Ontology.md);
   each edge type a relation whose from/to are the types and interfaces its
   edges join and whose words and flags are its edges' properties (`:label`
   `:inverse` `:description` `:ordering?` `:acyclic?` `:symmetric?`).
   `implements` (type → interface) and `extends` (interface → interface)
   edges are no relations: they build the types. Declarations are free
   properties: `fields` on types and interfaces, `identity`, `record` and `copy` on types, `base`
   and the limits on value types; on a relation's edge `fields` (its edges'
   properties, merged over its edges), `min` / `max` (a link rule: how many
   edges of it a node of the edge's from type has to nodes of its to type) and
   `wizard` on a type (its form in pages, loretile.wizard), `owns` (true: a COMPOSITION — the to node is created with its from node and
   belongs to it, wiki/Typed-Ontology.md § Owned parts; any edge saying so
   makes the relation owning; a value other than true/false reaches the model
   check) and `written-by` (a client's name: its links are that client's to
   write — an engine's own, like a field's `written-by` — never a form's)."
  [kg]
  (let [live (for [c (sort-by :id (vals (:concepts kg))) :when (not= :deprecated (:status c))] c)
        kind-of #(case (:kind %) :interface :interface :value-type :value-type :type)
        ps #(get-in % [:properties %2])
        links (fn [t from] (set (for [e (:edges kg) :when (and (= t (:type e)) (= from (:from e)))] (keyword (:to e)))))
        ;; a shipped declaration's words in every language (profile/shown): {lc {:label :description}}
        i18n (fn [c] (not-empty (into {} (for [[lc m] (:i18n c) :when (map? m)
                                               :let [w (cond-> {}
                                                         (string? (or (:title m) (get m "title"))) (assoc :label (or (:title m) (get m "title")))
                                                         (string? (or (:definition m) (get m "definition"))) (assoc :description (or (:definition m) (get m "definition"))))]
                                               :when (seq w)]
                                           [(name lc) w]))))
        words (fn [c] (cond-> {:id (keyword (:id c)) :label (or (not-empty (:title c)) (:id c))}
                        (seq (:definition c)) (assoc :description (:definition c))
                        (i18n c) (assoc :i18n (i18n c))))
        types (vec (for [c live :when (= :type (kind-of c))]
                     (cond-> (words c)
                       (string? (:color c)) (assoc :color (:color c))
                       (string? (:icon c)) (assoc :icon (:icon c))
                       ;; a declaration that is no object reaches the checks, never vanishes
                       (some? (ps c "fields")) (assoc :fields (or (typing/->fields (ps c "fields")) (ps c "fields")))
                       (seq (links :implements (:id c))) (assoc :implements (links :implements (:id c)))
                       (some? (ps c "identity")) (assoc :identity (ps c "identity"))
                       ;; E8: a record type — `record: true` on the type node
                       (true? (ps c "record")) (assoc :record true)
                       ;; never copied into a graph seeded from a release (test data: Flow's TestCase)
                       (false? (ps c "copy")) (assoc :copy false)
                       ;; a WIZARD: the type's form walked in pages (loretile.wizard)
                       (some? (ps c "wizard")) (assoc :wizard (ps c "wizard")))))
        interfaces (vec (for [c live :when (= :interface (kind-of c))]
                          (cond-> (words c)
                            (some? (ps c "fields")) (assoc :fields (or (typing/->fields (ps c "fields")) (ps c "fields")))
                            (seq (links :extends (:id c))) (assoc :extends (links :extends (:id c))))))
        value-types (vec (for [c live :when (= :value-type (kind-of c))]
                           (assoc (words c) :decl (typing/->value-type (or (:properties c) {})))))
        ends (into (set (map :id types)) (map :id interfaces))
        rels (vec (for [[t es] (sort-by (comp str key) (group-by :type (:edges kg)))
                        :when (not (#{:grounded-in :implements :extends} t))
                        :let [es (filter #(and (ends (keyword (:from %))) (ends (keyword (:to %)))) es)]
                        :when (seq es)
                        :let [w (apply merge (map #(select-keys % [:label :inverse :description :ordering? :acyclic? :symmetric?]) es))
                              ;; its words in every language, merged over its edges like the words themselves
                              wi (not-empty (apply merge-with merge (for [e es :when (map? (:i18n e))]
                                                                      (into {} (for [[lc m] (:i18n e) :when (map? m)]
                                                                                 [(name lc) (into {} (for [[k v] m :when (string? v)] [(keyword k) v]))])))))
                              fields (apply merge (keep #(let [f (ps % "fields")] (if (map? f) (typing/->fields f) (when (some? f) {"fields" f}))) es))
                              owns (let [os (keep #(ps % "owns") es)] (or (first (remove boolean? os)) (some true? os)))
                              ;; written by a client alone (the engine's own links: Flow's flow/current …)
                              wby (first (keep #(ps % "written-by") es))
                              rules (vec (for [e es :let [mn (ps e "min") mx (ps e "max")] :when (or (some? mn) (some? mx))]
                                           (cond-> {:from (keyword (:from e)) :to (keyword (:to e))}
                                             (some? mn) (assoc :min mn) (some? mx) (assoc :max mx))))]]
                    (cond-> {:id t :label (or (not-empty (:label w)) (profile/qname t))
                             :from (set (map (comp keyword :from) es)) :to (set (map (comp keyword :to) es))}
                      (seq fields) (assoc :fields fields)
                      (seq rules) (assoc :rules rules)
                      (some? owns) (assoc :owns? owns)
                      (some? wby) (assoc :written-by wby)
                      (seq (:inverse w)) (assoc :inverse (:inverse w))
                      wi (assoc :i18n wi)
                      (seq (:description w)) (assoc :description (:description w))
                      (true? (:ordering? w)) (assoc :ordering? true)
                      (true? (:acyclic? w)) (assoc :acyclic? true)
                      (true? (:symmetric? w)) (assoc :symmetric? true))))]
    (profile/normalize (cond-> {:id "ontology" :title (or (get-in kg [:graph :title]) "")
                                :node-types types :relations rels}
                         ;; its types' palette (ui/palettes): carried to every data graph in its copy
                         ;; ponytail: a PINNED data graph keeps the copy of its pinned version (the server's
                         ;; sync passes it by), so a palette chosen later reaches it only with a new pin
                         (string? (get-in kg [:graph :palette])) (assoc :palette (get-in kg [:graph :palette]))
                         (seq interfaces) (assoc :interfaces interfaces)
                         (seq value-types) (assoc :value-types value-types)))))


;; the read-out is asked for per node and per edge label on every frame the
;; map draws (an 80-type ontology: ~560 times a frame, 2026-12-02 «slow as
;; fuck»): remembered for the graph state it was read from — :concepts,
;; :edges and :graph are new maps whenever the graph changes
(defonce ^:private vocab-memo (atom nil))
(defn vocabulary
  "`vocabulary*`, remembered for the last graph state it was read from."
  [kg]
  (let [[c e g v] @vocab-memo]
    (if (and v (identical? c (:concepts kg)) (identical? e (:edges kg)) (identical? g (:graph kg)))
      v
      (let [v (vocabulary* kg)]
        (reset! vocab-memo [(:concepts kg) (:edges kg) (:graph kg) v])
        v))))

(defn ontology-copy-op
  "The op that gives a data graph the ontology graph `oid` (folded: `okg`) as
   it stands — a graph property holding the vocabulary read out of it, its
   competency questions and the version (`last-id`, its newest event id) —
   or nil when the ontology is not whole yet (no type, or problems). The
   browser's bind and the server's create-graph tool write the same one."
  [okg oid last-id]
  (let [p (assoc (vocabulary okg) :id oid)
        ;; its competency questions travel too, to be checked over each graph's data
        ;; (what is asked, no more: a question's other words are its ontology's readers')
        cqs (vec (for [[id q] (sort-by key (:cqs okg))] (assoc (select-keys q [:question :query :pattern :i18n]) :id id)))
        ;; what the ontology includes, each {urn version hash}: a module's adapter checks what a graph was built on
        incs (vec (for [[b x] (sort-by key (into {} (for [x (reverse (include-closure (get-in okg [:graph :includes])))] [(schema/urn-base (:urn x)) x])))]
                    (cond-> {:urn b :version (schema/urn-version (:urn x))} (:hash x) (assoc :hash (:hash x)))))]
    (when (and (seq (:node-types p)) (not (profile/problems p)) (not (typing/problems p)))
      [:graph-set (cond-> {:ontology oid :ontology-version last-id :ontology-copy p :ontology-cqs cqs}
                    (seq incs) (assoc :ontology-includes incs))])))

;; --- a data graph takes its ontology's new copy (wiki/Ontology-Includes.md § 2.5) ---
;; ONE path, the server's (graphs/sync-later!): after every write to an ontology
;; graph each data graph on it gets the copy and, in the same change, its own
;; links of a RENAMED relation moved to the new id — never a stuck graph.

(defn relation-renames
  "Every relation rename a data graph follows when it takes ontology graph
   `okg`'s copy {old new}: what each include brought (kept inside its pin,
   wiki/Ontology-Includes.md § 2.4), then the ontology's own
   `:relation-renames` over them."
  [okg]
  (apply merge (concat (keep #(when (map? %) (:renames %)) (get-in okg [:graph :includes]))
                       [(get-in okg [:graph :relation-renames])])))

(defn rename-plan
  "{old new} of each relation in `renames` that copy op `copy-op` no longer
   has while it has its last name (renames followed in a chain)."
  [renames copy-op]
  (let [now (set (map :id (get-in copy-op [1 :ontology-copy :relations])))
        follow (fn [r] (loop [r r seen #{}] (if-let [n (and (not (seen r)) (get renames r))] (recur n (conj seen r)) r)))]
    (into {} (for [r (keys renames) :let [n (follow r)] :when (and (not= n r) (now n) (not (now r)))] [r n]))))

(defn relink-ops
  "The ops that move every edge of `k` whose relation is in `relations`
   {old new-or-:remove} to the new relation (its own properties kept), or
   remove it."
  [k relations]
  (mapcat (fn [{:keys [from to type] :as edge}]
            (when-let [n (get relations type)]
              (cond-> [[:edge-remove from type to]]
                (not= :remove n)
                (conj [:edge-set from n to (cond-> (select-keys edge [:justification :inferred?])
                                             (seq (:properties edge)) (assoc :properties (:properties edge)))]))))
          (:edges k)))

(defn sync-ops
  "The ops of the ONE change that takes copy op `copy-op` into data graph `k`:
   the copy, then its links of each relation renamed by `plan`
   (`rename-plan`) moved — `k` is read only when there is a plan."
  [k copy-op plan]
  (vec (cons copy-op (when (seq plan) (relink-ops k plan)))))

;; --- the include's change (wiki/Ontology-Includes.md § 2.4, slice 2) -------------
;; Built from published versions' SNAPSHOTS (loretile.server.versions: canonical,
;; string keys) by the server, under the including graph's lock and the flag.

(defn suggested-prefix
  "The prefix an ontology suggests for itself: its `:prefix` property, else
   its base URN's last segment made a name (letters, digits, _ and -,
   starting with a letter)."
  [base & [declared]]
  (or (when (and (string? declared) (re-matches #"[A-Za-z][A-Za-z0-9_-]{0,31}" declared)) declared)
      (let [s (str/replace (str (last (str/split (str base) #":"))) #"[^A-Za-z0-9_-]" "")
            s (str/replace s #"^[^A-Za-z]+" "")]
        (if (seq s) (subs s 0 (min 32 (count s))) "inc"))))

(defn- snap-pins
  "A snapshot's `includes` (its graph's own pins, canonical) with keyword keys."
  [xs]
  (vec (for [x xs :when (map? x)
             :let [x (into {} (for [[k v] x] [(keyword k) v]))]]
         (cond-> x
           (:brings x) (update :brings (fn [bs] (mapv #(into {} (for [[k v] %] [(keyword k) v])) bs)))
           (:renames x) (update :renames (fn [r] (into {} (for [[a b] r] [(keyword (profile/qname a)) (keyword (profile/qname b))]))))))))

(defn- renamer
  "A name in root `rb`'s snapshot → as the including ontology names it: one
   under a prefix the root gave graph G (its `pins`) → under A's prefix for G
   (`pfx` base → prefix); a bare one is the root's own → under A's prefix for it."
  [rb pins pfx]
  (let [r-pfx (into {} (for [x (include-closure pins)] [(:prefix x) (schema/urn-base (:urn x))]))]
    (fn [s] (let [s (profile/qname s)
                  [p x] (str/split s #"/" 2)]
              (if-let [g (and x (r-pfx p))] (str (pfx g) "/" x) (str (pfx rb) "/" s))))))

(defn- vt-ref [rn v] (if (and (string? v) (not (typing/base-types v))) (rn v) v))

(defn- qualified-decl
  "A field declaration (JSON, string keys) with the value types it names renamed."
  [rn d]
  (if-not (map? d)
    d
    (into {} (for [[k v] d]
               [k (case k
                    "value" (vt-ref rn v)
                    ;; a type-ref's interface is a declaration's name too (`Case` → `flow/Case`)
                    "implements" (if (string? v) (rn v) v)
                    ("items" "values") (if (map? v) (qualified-decl rn v) (vt-ref rn v))
                    ;; a map value's own shape: its names stay, the types it names move
                    "fields" (if (map? v) (into {} (for [[n x] v] [n (qualified-decl rn x)])) v)
                    v)]))))

(defn- qualified-props
  "A declaration's free properties renamed: its fields' names and the value
   types they name, its identity field, a value type's base."
  [rn props]
  (into {} (for [[k v] props]
             [k (case k
                  "fields" (if (map? v) (into {} (for [[n d] v] [(rn n) (qualified-decl rn d)])) v)
                  "identity" (if (string? v) (rn v) v)
                  "base" (vt-ref rn v)
                  v)])))

(defn- qualified-query
  "A question's query with its labels, relations and fields renamed.
   ponytail: a type named in a string (`type = 'Case'`) stays as written."
  [rn text]
  (apply str (for [[k piece] (query/spans text nil)]
               (if (and (#{:label :rel :field} k) (not (str/starts-with? piece "`"))) (rn piece) piece))))

(defn- snap-decls
  "Graph `g`'s declarations in snapshot `snap` of root `rb` (an unmarked one
   is the root's own), named by `rn` and marked {:graph g}:
   {:nodes {id m} :edges {[from to type] m} :cqs {id m}}."
  [snap rb g rn]
  (let [of (fn [x] (or (get-in x ["included-from" "graph"]) rb))
        rk #(keyword (rn %))
        mark {:included-from {:graph g}}
        kw (fn [m ks] (reduce (fn [m k] (if-some [v (get m k)] (assoc m k (keyword v)) m)) m ks))]
    {:nodes (into {} (for [n (get snap "nodes") :when (= g (of n))]
                       [(rn (get n "id"))
                        (merge (-> (into {} (for [[k v] (dissoc n "id" "included-from")] [(keyword k) v]))
                                   (kw [:kind :status])
                                   (cond-> (map? (get n "properties")) (update :properties #(qualified-props rn %))))
                               mark)]))
     :edges (into {} (for [e (get snap "edges") :when (= g (of e))
                           :let [t (get e "type")
                                 t (if (#{"implements" "extends"} t) (keyword t) (rk t))]]
                       [[(rn (get e "from")) (rn (get e "to")) t]
                        (merge (-> (into {} (for [[k v] (dissoc e "from" "to" "type" "included-from")] [(keyword k) v]))
                                   (cond-> (map? (get e "properties")) (update :properties #(qualified-props rn %))))
                               mark)]))
     :cqs (into {} (for [q (get snap "cqs") :when (= g (of q))
                         :let [pat (get q "pattern")]]
                     [(rn (get q "id"))
                      (merge (cond-> {:is :cq :question (get q "question")}
                               (string? (get q "query")) (assoc :query (qualified-query rn (get q "query")))
                               (map? pat) (assoc :pattern (cond-> (into {} (for [[k v] pat] [(keyword k) v]))
                                                            (get pat "relation") (assoc :relation (rk (get pat "relation")))
                                                            (get pat "from-type") (assoc :from-type (rk (get pat "from-type"))))))
                             mark)]))}))

(defn- diff-map
  "What node-set / edge-set writes to turn `old` (a stored node or edge) into
   `new`: each key of `ks` that differs (nil for one gone) and, one level down,
   each property that differs (nil for one gone)."
  [old new ks]
  (let [po (or (:properties old) {}) pn (or (:properties new) {})
        props (into {} (concat (for [[k v] pn :when (not= v (get po k))] [k v])
                               (for [k (keys po) :when (not (contains? pn k))] [k nil])))]
    (cond-> (into {} (for [k ks :when (and (not= (get old k) (get new k))
                                           ;; a status is never taken away, only changed
                                           (or (some? (get new k)) (not= :status k)))]
                       [k (get new k)]))
      (seq props) (assoc :properties props))))

(def ^:private node-words [:title :definition :kind :status :color :icon])
(def ^:private edge-words [:label :inverse :description :ordering? :acyclic? :symmetric?])

(defn include-ops
  "The ONE change that moves ontology `kg`'s includes (wiki/Ontology-Includes.md
   § 2.4): `adds` — roots to include or re-pin, each {:urn (a versioned URN)
   :prefix (asked, or nil) :hash :snapshot (its published version's, as
   loretile.server.versions stores it)} — and `removes`, base URNs of roots to
   drop. → {:ops :includes}: the new pins first (`:includes`, each root with
   what it `:brings` and the relation renames it carries), then, for every
   graph G whose pinned version changes, G's declarations as A names them —
   `prefix/name`, marked {:graph G} — written, rewritten (a property gone is
   written nil) or removed: edge-removes (of edges no removed node takes
   along), node-removes, then node-sets, edge-sets, questions (a question is
   checked against the vocabulary as it stands at its op). A graph stays while
   some remaining root's closure holds it (reference counting by `:brings`);
   what a root brings comes from ITS snapshot, keeping the declaring graph in
   the mark. A prefix A already gives a graph stays; else the one asked, else
   the root's suggestion, else the prefix the root itself gave it. Diamonds,
   cycles, names in use and the model are the guard's (`include-problem`)."
  [kg adds removes]
  (let [base (comp schema/urn-base :urn)
        old (vec (filter map? (get-in kg [:graph :includes])))
        old-pfx (into {} (for [x (include-closure old)] [(base x) (:prefix x)]))
        removing (set removes)
        adds (vec (for [{:keys [urn prefix snapshot] :as a} adds
                        :let [b (schema/urn-base urn)]]
                    (assoc a :base b :pins (snap-pins (get snapshot "includes"))
                           :asked (suggested-prefix b (or prefix (get snapshot "prefix"))))))
        ;; A's prefix of every graph: A's own, the roots' asked, then what each root gave
        pfx (as-> old-pfx m
              (reduce (fn [m a] (update m (:base a) #(or % (:asked a)))) m adds)
              (reduce (fn [m [b p]] (update m b #(or % p))) m
                      (for [a adds x (include-closure (:pins a))] [(base x) (:prefix x)])))
        rn-of (into {} (for [a adds] [(:base a) (renamer (:base a) (:pins a) pfx)]))
        entry (fn [{:keys [urn hash snapshot pins] b :base}]
                (let [rn (rn-of b)
                      rk #(keyword (rn %))
                      renames (into {} (concat (for [[o n] (get snapshot "renames")] [(rk o) (rk n)])
                                               (for [p pins [o n] (:renames p)] [(rk o) (rk n)])))
                      brings (vals (into (sorted-map) (for [x (reverse (include-closure pins))] [(base x) x])))]
                  (cond-> {:urn urn :prefix (pfx b)}
                    hash (assoc :hash hash)
                    (string? (get snapshot "title")) (assoc :title (get snapshot "title"))
                    (seq brings) (assoc :brings (vec (for [x brings]
                                                       (cond-> {:urn (:urn x) :prefix (pfx (base x))}
                                                         (:hash x) (assoc :hash (:hash x))
                                                         (:title x) (assoc :title (:title x))))))
                    (seq renames) (assoc :renames renames))))
        added (into {} (for [a adds] [(:base a) (entry a)]))
        new (vec (remove (comp removing base)
                         (concat (for [x old] (get added (base x) x))
                                 (for [a adds :when (not-any? #(= (:base a) (base %)) old)] (get added (:base a))))))
        urns (fn [es] (into {} (for [x (reverse (include-closure es))] [(base x) (:urn x)])))
        old-urn (urns old)
        new-urn (urns new)
        moved (sort (filter #(not= (old-urn %) (new-urn %)) (distinct (concat (keys old-urn) (keys new-urn)))))
        ;; G's declarations from a snapshot that holds it at its new version: its own root's first
        source (fn [g] (or (first (filter #(and (= g (:base %)) (= (new-urn g) (:urn %))) adds))
                           (first (filter (fn [a] (some #(and (= g (base %)) (= (new-urn g) (:urn %))) (include-closure (:pins a)))) adds))))
        want (into {} (for [g moved :when (new-urn g) :let [a (source g)] :when a]
                        [g (snap-decls (:snapshot a) (:base a) g (rn-of (:base a)))]))
        mark-of #(get-in % [:included-from :graph])
        moved? (set moved)
        have-nodes (into {} (for [[id n] (:concepts kg) :when (moved? (mark-of n))] [id n]))
        have-cqs (into {} (for [[id q] (:cqs kg) :when (moved? (mark-of q))] [id q]))
        have-edges (into {} (for [e (:edges kg) :when (moved? (mark-of e))] [(edge-key e) e]))
        want-nodes (apply merge {} (map :nodes (vals want)))
        want-cqs (apply merge {} (map :cqs (vals want)))
        want-edges (apply merge {} (map :edges (vals want)))
        gone-nodes (sort (remove #(contains? want-nodes %) (keys have-nodes)))
        gone? (set gone-nodes)
        ops (concat
             [[:graph-set {:includes (not-empty new)}]]
             (for [[a c t :as k] (sort-by str (keys have-edges))
                   :when (and (not (contains? want-edges k)) (not (gone? a)) (not (gone? c)))]
               [:edge-remove a t c])
             (for [id gone-nodes] [:node-remove id])
             (for [id (sort (keys have-cqs)) :when (not (contains? want-cqs id))] [:node-remove id])
             (for [[id m] (sort-by key want-nodes)
                   :let [n (get have-nodes id)
                         d (if n (diff-map n m node-words) (into {} (remove (comp nil? val)) m))]
                   :when (seq d)]
               [:node-set id d])
             (for [[[a c t :as k] m] (sort-by (comp str key) want-edges)
                   :let [e (get have-edges k)
                         d (if e (diff-map e m edge-words) (into {} (remove (comp nil? val)) m))]
                   :when (or (nil? e) (seq d))]
               [:edge-set a t c d])
             (for [[id m] (sort-by key want-cqs)
                   :let [q (get have-cqs id)
                         d (if q (into {} (for [k [:question :query :pattern] :when (not= (get q k) (get m k))] [k (get m k)])) m)]
                   :when (seq d)]
               [:node-set id d]))]
    {:ops (vec ops) :includes new}))

;; a graph-set naming a whole ontology graph without its copy gets the copy
;; filled in — the demos as seeded, and any POST that names its model
(defn bound
  "`events` with the copy of the ontology graph a graph-set names
   (`ontology-copy-op`, as that graph stands) wherever it names one without
   it; the op unchanged when that graph is not whole (the graph then waits
   for its model). `kg-of`: graph id → {:kg :last-id} or nil."
  [events kg-of]
  (mapv (fn [e]
          (if-not (and (map? e) (vector? (:ops e)))
            e
            (update e :ops
                    (fn [ops]
                      (mapv (fn [[op a :as o]]
                              (let [oid (when (map? a) (:ontology a))]
                                (or (when (and (= :graph-set op) (schema/graph-id? oid) (not (contains? a :ontology-copy)))
                                      (when-let [{:keys [kg last-id]} (kg-of oid)]
                                        (some-> (ontology-copy-op kg oid last-id) (update 1 #(merge a %)))))
                                    o)))
                            ops)))))
        events))

(def learning-model-id
  "The starter model «Обучение» (kg/demo/build_learning_model.py), seeded on
   every server: the graphs that were written before models existed bind to it."
  (schema/demo-id "learning-model"))

(def ^:private learning-kind-types
  "An old topic's tag → its type in the Learning model (no tag: a Concept)."
  {:fact :Fact :definition :Concept :procedure :Procedure :principle :Principle :judgment :Judgment})

(defn learning-migration-ops
  "The ops that bind a graph with no model to the Learning model: its copy
   (`copy-op`, `ontology-copy-op` of the seeded model), then each topic and
   proposed topic given its type by its old tag. Judged whole as a
   migration; no course is touched."
  [kg copy-op]
  (into [copy-op]
        (for [at [:concepts :proposals]
              [id n] (sort-by key (filter #(and (string? (key %)) (not= :edge (:of (val %)))) (get kg at)))]
          [:node-set id {:kind (or (learning-kind-types (:kind n))
                                   (#{:Fact :Concept :Procedure :Principle :Judgment :Section :Misconception} (:kind n))
                                   :Concept)}])))

;; --- moving a data graph onto another model (2026-12-06) -----------------------

(defn- typed-nodes
  "[id node] of `kg`'s nodes and proposed nodes (never a proposed edge)."
  [kg]
  (for [at [:concepts :proposals] [id n] (sort-by key (get kg at))
        :when (and (string? id) (not= :edge (:of n)))]
    [id n]))

(defn used-kinds
  "The node types `kg`'s nodes and proposed nodes are: {kind count}."
  [kg]
  (frequencies (keep (comp :kind second) (typed-nodes kg))))

(defn rebind-suggestion
  "What the nodes of type `kind` (of profile `old`) most likely become in
   profile `new`, which lacks it: the type with the same label, else the
   first type implementing an interface `kind` implements — or nil."
  [old new kind]
  (let [norm #(str/lower-case (str/trim (str %)))
        label (norm (profile/kind-label old kind))
        ifaces (set (:implements (profile/node-type-of old kind)))
        shared #(count (filter ifaces (:implements %)))]
    (:id (or (first (filter #(= label (norm (:label %))) (profile/node-types new)))
             ;; the type sharing the most interfaces (an included pack's, most often) — the first of equals
             (let [best (reduce (fn [b t] (if (> (shared t) (shared b)) t b)) nil (profile/node-types new))]
               (when (and best (pos? (shared best))) best))))))

(defn rebind-ops
  "The ops of ONE change that moves data graph `kg` onto another model: its
   copy (`copy-op`, `ontology-copy-op`), then every node and proposed node
   of a type in `mapping` {old-kind new-kind} retyped. Judged whole by the
   guard, as a migration; reversed by undo like any change. No course is
   touched."
  [kg copy-op mapping]
  (into [copy-op]
        (for [[id n] (typed-nodes kg) :let [k (get mapping (:kind n))] :when k]
          [:node-set id {:kind k}])))

(defn- onto-profile
  "An ontology graph's own profile from its vocabulary `v`: its relations, read
   by name, over one node kind (type, interface, value type)."
  [v]
  (-> v
      (dissoc :interfaces :value-types)
      (assoc :node-types [{:id :type :label "type"} {:id :interface :label "interface"} {:id :value-type :label "value type"}])
      (update :relations (fn [rs] (into (mapv #(dissoc % :ordering? :acyclic? :fields :rules :owns?) rs)
                                        [{:id :implements :label "implements" :inverse "is implemented by" :from #{:type} :to #{:interface}
                                          :description "type → interface: the type takes the interface's fields and may end its relations"}
                                         {:id :extends :label "extends" :inverse "is extended by" :from #{:interface} :to #{:interface}
                                          :description "interface → interface: the interface takes the other's fields"}])))))

(defonce ^:private onto-profile-memo (atom nil))   ; [vocabulary profile]

(defn profile
  "The graph's ontology — `profile/none` until its log binds one. An
   ontology graph is described by its OWN vocabulary's relations (so its
   edges read by name) over one node kind: courses live in the graphs that
   use it (remembered with its vocabulary)."
  [kg]
  (if (:ontology-graph? kg)
    (let [v (vocabulary kg) [v0 p0] @onto-profile-memo]
      (if (identical? v v0) p0 (let [p (onto-profile v)] (reset! onto-profile-memo [v p]) p)))
    (or (:profile kg) profile/none)))

(defn defined
  "The vocabulary as written — an ontology graph's own, read out of it;
   else `profile`."
  [kg]
  (if (:ontology-graph? kg) (vocabulary kg) (profile kg)))

(defn coursed?
  "Does the graph carry a course?"
  [kg]
  (boolean (seq (:courses kg))))

(defn courseable?
  "Can a course be made on this graph: a data graph (not an ontology graph)
   with at least one node."
  [kg]
  (boolean (and (not (:ontology-graph? kg)) (seq (:concepts kg)))))

(declare material-index)

(defn material?
  "Has node `id` active objects or items (questions) about it? Off the
   cached index: the tracker asks for every node."
  [kg id]
  (let [idx (material-index kg)]
    (boolean (or (seq (get-in idx [:objects id])) (seq (get-in idx [:items id]))))))

(defn learning-model?
  "Is the graph on «Обучение», the Learning model — the seeded one, or a copy
   or extension of it (its types implement `LearningTopic`)?"
  [kg]
  (let [p (profile kg)]
    (boolean (or (= learning-model-id (:id p))
                 (some #(= :LearningTopic (:id %)) (:interfaces p))))))

(defn graph-kind
  "The graph's kind, for the words the UI speaks: :ontology (its nodes are
   types), :learning (on the Learning model — topics and courses are its own
   words) or :data. A course or questions on any other model leave its words
   the model's own (novice walk 2026-12-06: one question turned «Сервис» into
   a «тема»)."
  [kg]
  (cond (:ontology-graph? kg) :ontology
        (learning-model? kg) :learning
        :else :data))

(defn course-order
  "The relation course `c` orders its topics by: its own `:order` (`:none`:
   chosen without one), else the graph's ordering relation; nil = no
   prerequisites (the targets as listed)."
  [kg c]
  (let [o (:order c)]
    (cond (= :none o) nil
          o o
          :else (profile/ordering-relation (profile kg)))))

(defn course-order-gone
  "The relation course `c` was meant to order by when the model no longer
   has it (or has none, and the course chose none): its id (:requires when
   it named none) — nil while the course orders as published."
  [kg c]
  (when-not (= :none (:order c))
    (let [rel (course-order kg c)]
      (when (or (nil? rel) (nil? (profile/relation (profile kg) rel)))
        (or (:order c) :requires)))))

;; --- competency questions (wiki/Profiles.md): what the graph must answer ---
;; A CQ with a pattern is CHECKED here, mechanically — a model's opinion on
;; completeness misleads as often as it helps (OE-Assist, arXiv 2507.14552).
;; A pattern {relation, from-type?, inverse?} asks: does every node of that
;; type have at least one edge of that relation (as its `from` end, or its
;; `to` end when inverse? — «who performs X?» asks from the process)? The
;; nodes that have none are the GAPS.

(defn cq-pattern
  "Question `cq`'s :pattern, names as keywords. A graph pinned before 2026-12-26 holds
   it as its ontology's snapshot does, in strings: its report failed whole."
  [{:keys [pattern]}]
  (when (map? pattern)
    (into {} (for [[k v] pattern] [(keyword k) (if (string? v) (keyword v) v)]))))

(defn cq-check
  "{:asked n :answered n :gaps [ids]} for one competency question over the
   graph; nil when it has no pattern (a question only a person can judge) or
   is a QUERY (the server counts it: graphs/report)."
  [kg cq]
  (when-let [{:keys [relation from-type inverse?]} (cq-pattern cq)]
    (let [p (profile kg)
          ;; a type, or an interface: every type implementing it (typed ontologies)
          ids (sort (for [[id c] (:concepts kg)
                          :when (or (nil? from-type) (= from-type (:kind c)) (contains? (profile/kinds-of p (:kind c)) from-type))]
                      id))
          end (if inverse? :to :from)
          ;; the nodes that have such an edge, gathered once: asking every
          ;; node to scan every edge was 40k × 40k at scale (2026-12-02)
          has? (into #{} (keep #(when (= relation (:type %)) (end %))) (:edges kg))
          gaps (vec (remove has? ids))]
      {:asked (count ids) :answered (- (count ids) (count gaps)) :gaps gaps})))

(defn cq-report
  "Every CQ with its check: [{:id :question :pattern :check}], gaps first."
  [kg]
  (->> (:cqs kg)
       (map (fn [[id cq]] (cond-> (assoc cq :id id :check (cq-check kg cq)) (:pattern cq) (assoc :pattern (cq-pattern cq)))))
       (sort-by (fn [{:keys [id check]}] [(- (count (:gaps check))) id]))))

(defn unjustified-relations
  "Relations no competency question needs — the «no edge type without a
   reader» rule in mechanical form; only once the graph asks questions."
  [kg]
  (let [voc (delay (query/vocabulary (profile kg)))
        asked (into (set (keep (comp :relation cq-pattern) (vals (:cqs kg))))
                    ;; a question asked as a query needs the relations its checked plan reads
                    (for [q (keep :query (vals (:cqs kg)))
                          rel (some-> (query/check q @voc) :plan query/relations-used)]
                      (keyword rel)))]
    (for [r (when (seq (:cqs kg)) (profile/relations (profile kg)))
          ;; an included relation is its own ontology's to justify (wiki/Ontology-Includes.md § 2.6)
          :when (and (not (:reserved? r)) (not= :grounded-in (:id r)) (not (asked (:id r))) (not (included-name? (:id r))))]
      (:id r))))

;; --- pitfalls the fold can see without a model (VSPO/OOPS!-style, the
;; mechanical part): a directed relation used both ways between the same
;; two nodes, nodes with no edge at all, node types and relations nobody
;; uses. The model's adversarial questions come on top (chat/probe-ontology!).
(defn ontology-pitfalls
  "[{:kind :symmetric-use|:isolated|:unused-type|:unused-relation :detail …}]."
  [kg]
  (let [p (profile kg)
        es (remove #(= :grounded-in (:type %)) (:edges kg))
        ekeys (set (map (juxt :from :to :type) es))
        both-ways (for [{:keys [from to type]} es
                        :let [r (profile/relation p type)]
                        :when (and (not (:symmetric? r)) (pos? (compare from to))
                                   (ekeys [to from type]))]
                    {:kind :symmetric-use :detail [from to type]})
        touched (set (mapcat (juxt :from :to) es))
        ;; an INCLUDED declaration nothing uses is no pitfall (wiki/Ontology-Includes.md § 2.6):
        ;; marked in an ontology, `prefix/name` in a data graph's copy
        isolated (for [id (sort (keys (:concepts kg))) :when (not (or (touched id) (included? (get-in kg [:concepts id]))))]
                   {:kind :isolated :detail id})
        kinds (set (map :kind (vals (:concepts kg))))
        unused-types (for [t (profile/node-types p) :when (and (seq (:concepts kg)) (not (kinds (:id t))) (not (included-name? (:id t))))]
                       {:kind :unused-type :detail (:id t)})
        used-rels (set (map :type es))
        unused-rels (for [r (profile/relations p)
                          :when (and (seq es) (not= :grounded-in (:id r)) (not (used-rels (:id r))) (not (included-name? (:id r))))]
                      {:kind :unused-relation :detail (:id r)})]
    (vec (concat both-ways isolated unused-types unused-rels))))

(defn- memo-kg
  "`f` of `kg`, remembered in `cache` for as long as the parts `ks` of the
   graph are the same maps (a node's popup asks on every render)."
  [cache ks f kg]
  (let [vs (mapv #(get kg %) ks) [vs0 r] @cache]
    (if (and vs0 (every? true? (map identical? vs vs0)))
      r
      (let [r (f kg)] (reset! cache [vs r]) r))))

(defonce ^:private cq-gaps-memo (atom nil))

(declare cq-gaps*)

(defn cq-gaps
  "Node id -> the questions it leaves unanswered. The author's work queue —
   remembered per graph state."
  [kg]
  (memo-kg cq-gaps-memo [:cqs :concepts :edges :profile :graph :ontology-graph?] cq-gaps* kg))

(defn- cq-gaps*
  [kg]
  (reduce (fn [m {:keys [id question pattern check]}]
            (reduce #(update %1 %2 (fnil conj []) {:id id :question question :pattern pattern}) m (:gaps check)))
          {} (cq-report kg)))

(defonce ^:private link-gaps-memo (atom nil))

(declare link-gaps*)

(defn link-gaps
  "Node id → the link rules with a min it falls short of, [{:relation :to
   :min :have}] — computed over a graph's rows (typed ontologies: a node is
   written before its edges, so min is a gap to fill, never a refusal);
   remembered per graph state."
  [kg]
  (memo-kg link-gaps-memo [:concepts :edges :profile :graph :ontology-graph?] link-gaps* kg))

(defn- gaps-of
  "Of nodes `ids`, those short of a link rule's min under profile `p`: id →
   [{:relation :to :min :have}]. `kind-of` id → a topic's type (nil for any
   other node); `out` id rel → the `to` ends of its edges of that relation."
  [p kind-of out ids]
  (let [rels (filter #(some :min (:rules %)) (profile/relations p))
        kinds (memoize #(some->> (kind-of %) (profile/kinds-of p)))]
    (into {} (for [id ids
                   :let [mine (kinds id)
                         gaps (when mine
                                (vec (for [r rels {:keys [from to min]} (:rules r)
                                           :when (and min (pos? min) (contains? mine from))
                                           :let [have (count (filter #(contains? (kinds %) to) (out id (:id r))))]
                                           :when (< have min)]
                                       {:relation (:id r) :to to :min min :have have})))]
                   :when (seq gaps)]
               [id gaps]))))

(defn- link-gaps*
  [kg]
  (let [p (profile kg)
        rels (filter #(some :min (:rules %)) (profile/relations p))]
    (if (empty? rels)
      {}
      (let [out (group-by (juxt :from :type) (filter #(contains? (set (map :id rels)) (:type %)) (:edges kg)))]
        (gaps-of p #(get-in kg [:concepts % :kind]) (fn [id rel] (map :to (get out [id rel]))) (keys (:concepts kg)))))))

;; --- publish and pin (wiki/Data-Model.md) ------------------------------------
;; A published version is a CUT in the log, never a copy: fold up to the
;; publication and you have exactly what was published. Authors keep
;; appending past it; a learner pinned at the cut is blind to what follows.

(defn- publishes? [course-id [op a b]] (and (= :node-set op) (= course-id a) (= :course (:is b))))

(defn publication-cut
  "The `ev/id` of the newest publication of this course (a `change` that
   writes the course node)."
  [events course-id]
  (->> events (filter #(some (partial publishes? course-id) (:ops %))) last :ev/id))

(declare requires-closure)

(defn course-changes
  "How many events after the course's publication `cut` change what the
   course deals: its targets and their prerequisites (by the course's order
   relation, read on the graph as it stands now), their objects and items, or a link
   between two of them. Another course's publication or an edit elsewhere
   is not a change of this course (learning review 2026-11-20 B1: every
   event after the cut was counted)."
  [kg events cut course]
  (let [topics (requires-closure kg (map first (:targets course)) (course-order kg course))
        of-topic (fn [id] (or (topics id)
                              (topics (get-in kg [:objects id :concept-id]))
                              (topics (get-in kg [:items id :primary-concept-id]))))
        touches? (fn [[op a b c]]
                   (case op
                     (:node-set :node-remove) (and (not= (:id course) a) (or (of-topic a) (topics (:concept-id b)) (topics (:primary-concept-id b))))
                     (:edge-set :edge-remove) (and (of-topic a) (of-topic c))
                     false))]
    (count (filter #(some touches? (:ops %)) (rest (drop-while #(not= cut (:ev/id %)) events))))))

(defn- node-ids [e] (keep (fn [[op a]] (when (#{:node-set :node-remove} op) a)) (:ops e)))

(defn events-at
  "The log as a learner pinned at `cut` sees it: everything up to and
   including the cut, PLUS `:patch`-level corrections appended after it.
   A wrong answer key must reach them; a reworked definition must not."
  [events cut]
  (if-not cut
    events
    (let [i (first (keep-indexed #(when (= cut (:ev/id %2)) %1) events))]
      (if (nil? i)
        events                                 ; cut from another graph, or gone
        ;; a patch reaches the pinned learner only for nodes that existed at
        ;; the cut and had no other change since — a material edit, a split, a
        ;; removal would carry the rewrite with it or build a ghost from
        ;; nothing (review 2026-10-16 A4)
        (let [before (take (inc i) events)
              born (set (mapcat node-ids before))]
          (loop [out (vec before) reworked #{} [e & more :as es] (drop (inc i) events)]
            (if (empty? es)
              out
              (let [ids (node-ids e)]
                (if (and (= :patch (:edit e)) (seq ids) (every? born ids) (not-any? reworked ids))
                  (recur (conj out e) reworked more)
                  (recur out (into reworked ids) more))))))))))

;; --- bitemporal cut (2026-10-31) ---------------------------------------------
;; Every event carries TWO clocks once merge files exist: `:ev/ts` is the clock
;; of whoever MADE the change (a file written last month keeps its dates), and
;; `:ev/recorded` is when this log took it in — absent for a change made here,
;; which is recorded the moment it is made. So «what did the graph say on day
;; T» and «what did we know by day R» are two filters over the same log, not a
;; second model.

(defn events-as-of
  "The log cut by valid time (`:ev/ts` ≤ valid) and transaction time
   (`:ev/recorded`, else `:ev/ts`, ≤ recorded). A nil bound is unbounded;
   nil `at` is the whole log. Retroactive events (dated before what they
   touch) simply fold to nothing in the earlier view — the guard judged
   them against HEAD, which is the only state it knows."
  [events {:keys [valid recorded] :as at}]
  (if-not at
    events
    (cond->> events
      recorded (filter #(<= (or (:ev/recorded %) (:ev/ts %)) recorded))
      valid (filter #(<= (:ev/ts %) valid)))))

;; ---------------------------------------------------------------------------
;; projections

;; a topic's ACTIVE material, indexed once per graph value: the map, the
;; tracker and the course panel ask per topic, and each ask scanned every
;; object and item — N topics × all material (2000 topics: 5 s a render)
(defonce ^:private material-cache (atom []))   ; [[kg index] …] — the last few graph values

(defn- material-index [kg]
  (or (some (fn [[k idx]] (when (identical? k kg) idx)) @material-cache)
      (let [by (fn [m f] (persistent! (reduce (fn [acc x] (if (= :active (:status x))
                                                            (assoc! acc (f x) (conj (get acc (f x) []) x))
                                                            acc))
                                              (transient {}) (vals m))))
            idx {:objects (by (:objects kg) :concept-id) :items (by (:items kg) :primary-concept-id)}]
        ;; ponytail: four graph values remembered — the open graph, a learner's cut, a probe
        (swap! material-cache #(vec (take 4 (cons [kg idx] %))))
        idx)))

(defn concept-objects [kg id] (sort-by :id (get-in (material-index kg) [:objects id])))
(defn content-locale
  "The language this graph's content is written in: the most common locale
   among its items, objects and courses; nil for a graph with none. New
   content is stamped with it — a course deals only items in its own
   language, so a German graph's new question stamped \"ru\" was never seen."
  [kg]
  (some->> (concat (vals (:items kg)) (vals (:objects kg)) (vals (:courses kg)))
           (keep :locale) seq frequencies (sort-by (comp - val)) ffirst))

(defn arrange-objects
  "Material in reading order, using the links between objects (2026-10-07).
   `objs` is what the reader may see (already filtered by locale and level);
   links to anything outside it are ignored. Returns
   [{:object o :examples [..] :simpler [..]} ..]: an example sits under what it
   illustrates, a simpler version under what it restates, and «read after»
   moves an entry right behind its predecessor. Unlinked objects keep their
   order. One level deep — a child's own children are not nested."
  [kg objs]
  (let [ids (set (map :id objs))
        links (filter #(and (ids (:from %)) (ids (:to %))) (sort-by (juxt :type :from :to) (:object-links kg)))
        child-of (reduce (fn [m {:keys [from to type]}]
                           (if (and (#{:example-of :simpler-of} type) (not (contains? m from))) (assoc m from [type to]) m))
                         {} links)
        mains (vec (remove #(contains? child-of (:id %)) objs))
        ;; «read after»: move each follower right behind its predecessor
        mains (reduce (fn [v {:keys [from to type]}]
                        (let [a (some #(when (= from (:id %)) %) v)]
                          (if (and (= :follows type) a (some #(= to (:id %)) v) (not= from to))
                            (let [w (vec (remove #(= from (:id %)) v))
                                  k (inc (first (keep-indexed #(when (= to (:id %2)) %1) w)))]
                              (vec (concat (subvec w 0 k) [a] (subvec w k))))
                            v)))
                      mains links)
        kids (fn [main type] (vec (filter #(= [type (:id main)] (child-of (:id %))) objs)))]
    (mapv (fn [m] {:object m :examples (kids m :example-of) :simpler (kids m :simpler-of)}) mains)))

(defn arranged-flat
  "The same reading order as one list — what a model prompt gets."
  [kg objs]
  (mapcat (fn [{:keys [object examples simpler]}] (concat [object] simpler examples)) (arrange-objects kg objs)))

;; --- reader marks in material text (decided 2026-10-02) ----------------------
;; `==…==` marks a piece of material's ESSENCE (the one sentence to take away),
;; `++…++` an EXAMPLE. Signaling: cues to the essential material help novices
;; most; wrong or excessive ones hurt, so drafts carry one essence and a
;; curator sees the marks before accepting. Plain text renders as before.

;; A delimiter counts only where it HUGS its text: the opening one has a
;; non-space (not the delimiter) on its right and no word char, `=` or `+` on
;; its left; the closing one mirrors it. So code — `x == 1 and y == 2`,
;; `i++; j++`, `=====` — stays text. Word chars spelled out: no `u` flag.
(def ^:private mark-re
  #"(?<![0-9A-Za-z_\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF=+])==(?=[^\s=])(.+?)(?<=[^\s=])==(?![0-9A-Za-z_\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF=+])|(?<![0-9A-Za-z_\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF=+])\+\+(?=[^\s+])(.+?)(?<=[^\s+])\+\+(?![0-9A-Za-z_\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF=+])")

(defn- mark-matches
  "[[start end essence example] …] found over the WHOLE text — the
   lookbehind must see what precedes a match, so never on a substring."
  [s]
  #?(:cljs (let [re (js/RegExp. (.-source mark-re) "g")]
             (loop [out []]
               (if-let [m (.exec re s)]
                 (recur (conj out [(.-index m) (+ (.-index m) (count (aget m 0))) (aget m 1) (aget m 2)]))
                 out)))
     :clj (let [m (re-matcher mark-re s)]
            (loop [out []]
              (if (.find m) (recur (conj out [(.start m) (.end m) (.group m 1) (.group m 2)])) out)))))

(defn mark-segments
  "Material text → [[:plain s] [:essence s] [:example s] …] in order."
  [s]
  (let [s (str s)
        [out at] (reduce (fn [[out at] [b e ess ex]]
                           [(cond-> out
                              (< at b) (conj [:plain (subs s at b)])
                              true (conj (if ess [:essence ess] [:example ex])))
                            e])
                         [[] 0] (mark-matches s))]
    (cond-> out (< at (count s)) (conj [:plain (subs s at)]))))

(defn plain-text
  "The text without its marks — what a model or a plain view sees."
  [s]
  (apply str (map second (mark-segments s))))

(defn marked?
  "Does this text carry any mark?"
  [s]
  (some? (re-find mark-re (str s))))

(defn marks->hiccup
  "Hiccup for marked text; with `on?` false, the plain text."
  [s on?]
  (if-not on?
    (plain-text s)
    (into [:span.marked]
          (for [[k t] (mark-segments s)]
            (case k
              :plain t
              :essence [:mark.mk-essence t]
              :example [:mark.mk-example t])))))

(defn concept-items
  ;; sorted: (:items kg) is a hash map, whose order shuffles as it grows
  [kg id]
  (sort-by :id (get-in (material-index kg) [:items id])))

(defn publishable?
  "Minimum viable node: 1 active object + 3 active items (wiki/Authoring.md)."
  [kg id]
  ;; counted off the index, unsorted: the tracker asks for every topic
  (let [idx (material-index kg)]
    (and (>= (count (get-in idx [:objects id])) 1)
         (>= (count (get-in idx [:items id])) 3))))

(defn publishable-at?
  "Minimum viable node AT a level (and locale, when given) — what a course
   target actually needs (review B6/B5): 1 object + 3 items there."
  ([kg id level] (publishable-at? kg id level nil))
  ([kg id level locale]
   (let [fits? #(and (= level (:level %)) (or (nil? locale) (= locale (:locale %))))]
     (and (>= (count (filter fits? (concept-objects kg id))) 1)
          (>= (count (filter fits? (concept-items kg id))) 3)))))

(defn stale?
  "A concept is stale when its own definition is, or when any of its ACTIVE
   objects is — a demoted object no longer speaks for it."
  [kg id]
  (boolean (or (get-in kg [:concepts id :stale?])
               (some :stale? (get-in (material-index kg) [:objects id])))))

(defn- target-readiness
  "{:concept :level :ready? :stale?} — a stale topic is not ready: a course
   must not (re)publish material its author has not reviewed."
  [kg cid lvl locale]
  (let [st (stale? kg cid)
        dep (= :deprecated (get-in kg [:concepts cid :status]))
        fits? #(and (= lvl (:level %)) (or (nil? locale) (= locale (:locale %))))]
    {:concept cid :level lvl :stale? st :deprecated? dep
     ;; what it has toward the rule (1 material + 3 questions at the level),
     ;; so a blocked course says how far each target is (novice walk 2026-12-06)
     :objects (count (filter fits? (concept-objects kg cid)))
     :items (count (filter fits? (concept-items kg cid)))
     ;; a deprecated topic is kept for history, never (re)published
     :ready? (and (not st) (not dep) (publishable-at? kg cid lvl locale))}))

(defn course-readiness
  "Per target {:concept :level :ready? :stale?}; a course can open when all are ready."
  [kg {:keys [targets locale]}]
  (mapv (fn [[cid lvl]] (target-readiness kg cid lvl locale)) targets))

(defn attempt-concept
  "The topic an attempt counts for NOW: its item's current home, else the
   concept it was logged on. Attempts belong to items (wiki/Data-Model.md),
   so a split carries every learner's record to the new topics."
  [kg a]
  (or (get-in kg [:items (:item a) :primary-concept-id]) (:concept a)))

(defn concept-status
  "For the map shading: :draft | :accepted | :minimum-viable | :stale | :deprecated"
  [kg id]
  (let [c (get-in kg [:concepts id])]
    (cond
      (nil? c) :draft
      (= :deprecated (:status c)) :deprecated
      (stale? kg id) :stale
      (publishable? kg id) :minimum-viable
      :else :accepted)))

(defn order-of
  "fn: node id → its edges of relation `rel` out (none when `rel` is nil),
   off the per-node edge index (built once here when the kg has none) —
   grouping every edge per call held a course over a 40k graph 0.65 s a render."
  [kg rel]
  (if (nil? rel)
    (constantly nil)
    (let [idx (edge-index kg) nbr (neighbour-index kg)]
      (fn [id] (filter #(and (= rel (:type %)) (= id (:from %))) (keep idx (get nbr id)))))))

(defn requires-closure
  "All nodes reachable upstream from targets via the order relation `rel`
   (incl. targets) — a course's (`course-order`). The plan's scope
   (simulation B, wiki/Data-Model.md)."
  [kg targets rel]
  (let [req (order-of kg rel)]
    (loop [seen (set targets) frontier (vec targets)]
      (if-let [n (peek frontier)]
        (let [ups (remove seen (map :to (req n)))]
          (recur (into seen ups) (into (pop frontier) ups)))
        seen))))

(def level-rank {:novice 0 :apprentice 1 :professional 2})

(defn requires-closure-levels
  "Level-aware closure (review A1): {concept-id level}. A prerequisite is
   needed at the dependent's level unless the edge sets :min-level; when
   two paths disagree the higher level wins. `rel` the order relation."
  [kg targets rel]
  (let [req (order-of kg rel)
        rank #(level-rank % 0)]
    (loop [need (into {} targets) frontier (vec targets)]
      (if-let [[n lvl] (peek frontier)]
        (let [ups (for [e (req n)
                        :let [l (or (:min-level e) lvl) cur (get need (:to e))]
                        :when (or (nil? cur) (> (rank l) (rank cur)))]
                    [(:to e) l])]
          (recur (into need ups) (into (pop frontier) ups)))
        need))))

(defn plan-readiness
  "Readiness over the whole levelled closure — targets plus the
   prerequisites the plan pulls in, each at its derived level. Targets first."
  [kg {:keys [targets locale] :as course}]
  (let [tset (set (map first targets))]
    (->> (requires-closure-levels kg targets (course-order kg course))
         (map (fn [[cid lvl]] (assoc (target-readiness kg cid lvl locale) :target? (contains? tset cid))))
         (sort-by (juxt (complement :target?) :concept)))))

;; ---------------------------------------------------------------------------
;; concept index search — the model searches, it never loads the whole tree

(defn- tokens [s]
  ;; explicit class: JS regex literals get no `u` flag, so \p{L} is unusable —
  ;; Latin-1 + Latin Extended, Greek, Cyrillic (ä ö ü ß were dropped)
  (->> (re-seq #"[0-9A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F\u0370-\u03FF\u0400-\u04FF]{3,}" (str s))
       (map #(.toLowerCase ^String %))
       set))

(defn- with-neighbours
  "Hits first (at most ¾ of the cap, so structure context always fits),
   then their 1-hop neighbours, capped."
  [kg hits limit]
  (let [hits (take (max 1 (quot (* 3 limit) 4)) hits)
        h (set hits)
        hop (for [e (:edges kg) :when (not= :grounded-in (:type e))
                  :when (or (h (:from e)) (h (:to e)))]
              (if (h (:from e)) (:to e) (:from e)))]
    (set (take limit (distinct (concat hits hop))))))

(defn concept-candidates
  "Concept ids relevant to free text: lexical overlap of the text's words
   with title+definition, plus 1-hop neighbours of hits, capped. Small
   namespaces return everything. The fallback when no vectors exist."
  [kg text limit]
  (let [ids (keys (:concepts kg))]
    (if (<= (count ids) limit)
      (set ids)
      (let [q (tokens text)
            score (fn [id] (let [c (get-in kg [:concepts id])]
                             (count (filter q (tokens (str (:title c) " " (:definition c)))))))
            hits (->> ids (map (juxt identity score)) (filter #(pos? (second %)))
                      (sort-by second >) (map first) (take limit))]
        (with-neighbours kg hits limit)))))

(defn cosine [a b]
  (let [n (min (count a) (count b))]
    (loop [i 0 dot 0.0 na 0.0 nb 0.0]
      (if (< i n)
        (let [x (nth a i) y (nth b i)]
          (recur (inc i) (+ dot (* x y)) (+ na (* x x)) (+ nb (* y y))))
        (if (or (zero? na) (zero? nb)) 0.0 (/ dot (Math/sqrt (* na nb))))))))

(defn concept-candidates-by-vector
  "Same contract as concept-candidates, ranked by cosine against a query
   vector; concepts without a vector are ignored (they get lexical only)."
  [kg qvec vectors limit]
  (let [ids (keys (:concepts kg))]
    (if (<= (count ids) limit)
      (set ids)
      (let [hits (->> ids
                      (keep #(when-let [v (get-in vectors [% :vec])] [% (cosine qvec v)]))
                      (sort-by second >) (map first) (take limit))]
        (with-neighbours kg hits limit)))))

;; ---------------------------------------------------------------------------
;; prerequisite signals — the engine proposes candidate pairs with a
;; direction and a reason; the model only judges them (wiki/Adopted-Features
;; third pass: order of first mention + definition mentions carry most of it)

(defn- evidence-page [c]
  ;; i18n-ignore: the ingestion's stored page-marker format
  (some-> (re-find #"\[стр\. (\d+)\]" (str (:evidence c))) second
          #?(:clj Long/parseLong :cljs js/parseInt)))

(defn- stem
  "A word cut to where Russian (and German) endings start: «весовая» and
   «весовой» → «весов», «бочка»/«бочки»/«бочек» → «боч». Numbers stay whole."
  [w]
  (if (re-matches #"\d+" w) w (subs w 0 (max 3 (min 6 (- (count w) 2))))))

(defn- mentions?
  "Does b's definition or evidence use a's title (case-insensitive)? Also
   when every word of the title occurs with another ending — the whole
   title only missed «на весовой» for «Весовая» (real-model run 2026-11-20)."
  [a b]
  (let [t (str (:title a))
        text (str/lower-case (str (:definition b) " " (:evidence b)))]
    (and (>= (count t) 3)
         (or (str/includes? text (str/lower-case t))
             (let [ws (tokens t)
                   ts (tokens text)]
               (and (seq ws)
                    (every? (fn [w] (let [s (stem w)] (some #(str/starts-with? % s) ts))) ws)))))))

;; --- step order from numbered headings (business dogfood 2026-10-15: a
;; markdown document has no page marks, so the ordering relation stayed thin —
;; 12 `triggers` for 60+ processes — while the text said «#### 1. Sanctions
;; Screening» … «#### 7. Finalize Request Details» in so many words)

(defn numbered-steps
  "The headings of a markdown text, in order: [{:at :level :parent :n :sub}]
   — `:n` and `:sub` only on a numbered heading («#### 2.A. Buyer Review»
   → n 2, sub \"A\"), `:parent` = the text of the nearest heading above it
   with fewer #'s, which names the list the step belongs to."
  [text]
  ;; fenced code is blanked to spaces of the same length (offsets stay
  ;; true): a «# 1. load data» comment is no heading (review 2026-10-16 A23)
  ;; a NUMBERED LIST ITEM («1. Взвешивание на весовой …») is a step too, one
  ;; level below every heading: a regulation numbers its steps so, and their
  ;; order was never asked (real-model run 2026-11-20)
  (let [text (str text)
        scan (str/replace text #"```[\s\S]*?```" #(apply str (map (fn [ch] (if (= ch \newline) ch " ")) %)))]
    (loop [ms (re-seq #"(?m)^(?:(#{1,6})|[ \t]{0,3}(?=\d{1,3}[.)][ \t]))[ \t]*(.+)$" scan) from 0 stack [] out []]
      (if-let [[line hashes title] (first ms)]
        (let [at (str/index-of scan line from)
              level (if hashes (count hashes) 7)
              stack (vec (take-while #(< (:level %) level) stack))
              ;; «2.A Buyer», «3. FP&A», «4) Legal» — a bare «2024 Roadmap» is no step
              [_ n sub] (re-matches #"(\d{1,3})(?:\.([A-Za-z]|\d+)\.?|[.)])\s+.*" (str/trim title))
              ;; the list is named by its parent heading's TEXT and told apart
              ;; by its POSITION: two «### Steps» under two sections are two lists
              h (cond-> {:at at :level level :title (str/trim title)
                         :parent (:title (peek stack)) :parent-at (:at (peek stack))}
                  n (assoc :n #?(:clj (Long/parseLong n) :cljs (js/parseInt n)) :sub sub))]
          (recur (rest ms) (+ at (count line)) (conj stack h) (conj out h)))
        out))))

(defn step-of
  "Where a node sits in a text's numbered steps: {:parent :n :sub} of the
   heading above its evidence quote (else its title), when that heading is
   numbered; nil otherwise."
  [steps text c]
  (let [low (str/lower-case (str text))
        probe (fn [a]
                ;; i18n-ignore: the ingestion's stored page-marker format
                (let [a (-> (str a) (str/replace #"\[стр\. \d+\]" "") str/trim str/lower-case)
                      a (subs a 0 (min 60 (count a)))]
                  (when (>= (count a) 6) (str/index-of low a))))
        at (or (probe (:evidence c)) (probe (:title c)))
        h (when at (last (take-while #(<= (:at %) at) steps)))]
    (when (:n h) (select-keys h [:parent :parent-at :n :sub]))))

(defn sentence-of
  "Where the sentence holding a node's evidence quote starts in `text` (an
   id for «the same sentence»), or nil when the quote is not found."
  [text c]
  (let [low (str/lower-case (str text))
        a (-> (str (:evidence c))
              ;; i18n-ignore: the ingestion's stored page-marker format
              (str/replace #"\[стр\. \d+\]" "") str/trim str/lower-case)
        a (subs a 0 (min 60 (count a)))
        at (when (>= (count a) 6) (str/index-of low a))]
    (when at
      (inc (apply max -1 (keep #(str/last-index-of (subs low 0 at) %) ["." "!" "?" "\n"]))))))

(defn missing-steps
  "The numbered steps no node sits under, list by list: [{:parent :list-text
   :steps [{:n :sub :title :text}]}]. Only lists the model READ — two or
   more numbered steps, at least one with a node — so an index of links is
   never reported. `step?` says which nodes count as a step (a custom
   ontology: kinds its ordering relation joins; a role quoted under a step
   heading is not that step). :text = the step's own section; :list-text =
   the list's whole section, so a re-read pairs the new nodes with their
   neighbours (business dogfood A8: no node for steps 4.B and 5 — a step
   with no node can be ordered by nothing)."
  [text concepts step?]
  (let [text (str text)
        steps (numbered-steps text)
        end-of (fn [h] (or (some #(when (and (> (:at %) (:at h)) (<= (:level %) (:level h))) (:at %)) steps)
                           (count text)))
        has (set (keep #(when (step? %) (some-> (step-of steps text %) (select-keys [:parent-at :n :sub]))) concepts))]
    (vec (for [[[parent parent-at] hs] (group-by (juxt :parent :parent-at) (filter :n steps))
               :let [miss (remove #(has (select-keys % [:parent-at :n :sub])) hs)
                     head (first (filter #(= parent-at (:at %)) steps))]
               :when (and (>= (count hs) 2) (< (count miss) (count hs)) (seq miss))]
           {:parent parent :parent-at parent-at
            :list-text (subs text (if head (:at head) (:at (first hs))) (end-of (or head (last hs))))
            :steps (vec (for [h miss] {:n (:n h) :sub (:sub h) :title (:title h)
                                       :text (subs text (:at h) (end-of h))}))}))))

(defn step-next?
  "Is step `sa` the one directly after `sb` in the same numbered list? Only
   ADJACENT main numbers carry order: 4.x → 7 follows from 4.x → 5 → 6 → 7,
   and the non-adjacent pairs crowded the adjacent ones out of the pair
   budget (business dogfood A7: steps 1 → 2.A → 3.A were never asked)."
  [sa sb]
  (boolean (and sa sb (= (:parent sa) (:parent sb)) (= (:parent-at sa) (:parent-at sb))
                (= (:n sa) (inc (:n sb))))))

(defn pair-signals
  "Signals that a requires b (a = dependent, b = prerequisite). Returns
   {:from a-id :to b-id :why [...]} for the stronger direction, or nil."
  [a b]
  ;; signals are DATA, not prose — the UI localizes them, the intake
  ;; prompt formats them for the model (chat/signal-ru); building strings
  ;; here left Russian on German cards
  (let [pa (evidence-page a) pb (evidence-page b)
        ;; numbered steps of ONE list (same parent heading); 2.A and 2.B are
        ;; parallel, only the main numbers order them
        sa (:step a) sb (:step b)
        a->b (cond-> []
               (and pa pb (< pb pa)) (conj {:sig :earlier :title (:title b) :p1 pb :p2 pa})
               (step-next? sa sb) (conj {:sig :step-after :title (:title b) :n1 (:n sb) :n2 (:n sa)})
               (mentions? b a)       (conj {:sig :in-def :inner (:title b) :outer (:title a)}))
        b->a (cond-> []
               (and pa pb (< pa pb)) (conj {:sig :earlier :title (:title a) :p1 pa :p2 pb})
               (step-next? sb sa) (conj {:sig :step-after :title (:title a) :n1 (:n sa) :n2 (:n sb)})
               (mentions? a b)       (conj {:sig :in-def :inner (:title a) :outer (:title b)}))]
    (cond
      (and (seq a->b) (>= (count a->b) (count b->a))) {:from (:id a) :to (:id b) :why a->b}
      (seq b->a) {:from (:id b) :to (:id a) :why b->a}
      ;; WEAK: both quoted from one sentence — asked after every stronger
      ;; signal, before pure guesses; a barrel and «переводит вино в ёмкость»
      ;; were never paired (real-model run 2026-11-20)
      (and (:sentence a) (= (:sentence a) (:sentence b)))
      {:from (:id a) :to (:id b) :why [{:sig :same-sentence}] :weak? true}
      :else nil)))

;; i18n-ignore: the ingestion's stored page-marker format
(def ^:private page-marker #"\[стр\. (\d+)\]")

(defn text-chunks
  "Material → intake parts of at most `cap` chars, so a long document is
   read in several calls (one reply per part stays short enough to arrive
   whole) and the author sees progress. Cuts between pages when the text is
   page-marked, between paragraphs otherwise; a single unit over the cap is
   cut hard. [{:text :from :to}] — :from/:to page numbers, nil when unmarked."
  [text cap]
  (let [paged? (re-find page-marker text)
        sep (if paged? "\n" "\n\n")
        ;; i18n-ignore
        units (str/split text (if paged? #"\n(?=\[стр\. \d+\])" #"\n\s*\n"))
        units (mapcat #(if (> (count %) cap)
                         (map (fn [i] (subs % i (min (count %) (+ i cap)))) (range 0 (count %) cap))
                         [%])
                      (remove str/blank? units))
        packed (reduce (fn [acc u]
                         (let [cur (peek acc)]
                           (if (and cur (<= (+ (count cur) (count sep) (count u)) cap))
                             (conj (pop acc) (str cur sep u))
                             (conj acc u))))
                       [] units)
        page (fn [s] #?(:clj (Long/parseLong s) :cljs (js/parseInt s)))]
    (mapv (fn [chunk]
            (let [ps (map (comp page second) (re-seq page-marker chunk))]
              {:text chunk :from (first ps) :to (last ps)}))
          packed)))

(defn fitting-relations
  "The relations of profile `p` that may run from a node of kind `ka` to one
   of kind `kb` — by their from/to types, grounded-in (node → source) never.
   A custom ontology's pair search asks the model only about pairs some
   relation can connect, and names those relations in the hint."
  [p ka kb]
  (->> (profile/relations p)
       (remove #(= :grounded-in (:id %)))
       (filter #(profile/fits? p (:id %) ka kb))
       (mapv :id)))

;; --- near-duplicates: the exact-id guard refuses a repeated id, but a
;; repeat under ANOTHER id or a paraphrased competency question passes it
;; (business dogfood 2026-10-15: «Which rule is enforced in which system?»
;; and «… enforced by or checked in which system?» were both raised). Over
;; three real 100–180-node graphs the title/id rule below flagged one pair.

;; stop words of the languages the app speaks — matched, never shown
(def ^:private stop-words
  #{"the" "a" "an" "of" "and" "or" "for" "to" "in" "on" "by" "at" "is" "are" "be" "with" "from" "per"
    ;; i18n-ignore
    "и" "в" "на" "для" "по" "с" "к" "из" "или" "о" "об" "что" "как"
    "der" "die" "das" "und" "oder" "für" "von" "mit" "im" "zu" "ein" "eine"})

(defn- amount
  "«5,000» «5000» «5k» «$5K» → \"5000\"; «1m» → \"1000000\"; else the token."
  [t]
  (if-let [[_ n k] (re-matches #"(\d[\d,.]*)(k|m)?" t)]
    (let [base (str/replace n #"[,]" "")
          mult (case k "k" 1000 "m" 1000000 1)
          v (* mult #?(:clj (Double/parseDouble base) :cljs (js/parseFloat base)))]
      ;; a decimal stays itself: «4.1» and «4.2» were both «4», so
      ;; «Step 4.1» and «Step 4.2» read as one title (review 2026-10-16)
      (if (== v (Math/floor v)) (str (long v)) (str v)))
    t))

(defn- title-tokens*
  [s]
  (->> (re-seq #"[0-9A-Za-z\u00C0-\u024F\u0400-\u04FF][0-9A-Za-z\u00C0-\u024F\u0400-\u04FF,.]*" (str/lower-case (str s)))
       (map #(str/replace % #"[,.]+$" ""))
       (map amount)
       ;; a one-letter word is noise; a one-digit number is not («Step 1» ≠ «Step 2»)
       (remove #(or (stop-words %) (and (< (count %) 2) (not (re-matches #"\d" %)))))
       set))

(def title-tokens
  "The words that make a title (or an id, or a question) what it is: lower
   case, amounts normalised, stop words and one-letter words out. Memoised:
   the pile compares every card with every node on each render."
  (memoize title-tokens*))

(defn similarity
  "Jaccard over title-tokens: 1 = the same words."
  [a b]
  (let [x (title-tokens a) y (title-tokens b)]
    (if (or (empty? x) (empty? y))
      0
      (/ (count (clojure.set/intersection x y)) (count (clojure.set/union x y))))))

(def near-duplicate-at
  "How alike two titles (or ids, or questions) must be to be flagged."
  0.75)

(defn near-duplicate
  "The accepted or proposed node most like `c` ({:id :title}) — by title or
   by id — when it is at least `near-duplicate-at` alike; nil otherwise.
   A card wearing it is left to the author, never accepted in bulk."
  [kg c]
  (let [others (concat (for [[id n] (:concepts kg)] [id (:title n)])
                       (for [[id n] (:proposals kg) :when (:title n)] [id (:title n)]))
        best (->> others
                  (remove #(= (:id c) (first %)))
                  (map (fn [[id title]] {:id id :title title
                                         :score (max (similarity (:title c) title) (similarity (:id c) id))}))
                  (sort-by (comp - :score))
                  first)]
    (when (and best (>= (:score best) near-duplicate-at)) best)))

(defn similar-question
  "The competency question of the graph most like `question`, when at least
   0.7 alike — a paraphrase the exact-match guard lets through («which team
   performs step X» and «… review X» are 0.6 alike and different questions)."
  [kg question]
  (let [best (->> (:cqs kg)
                  (map (fn [[id q]] (assoc q :id id :score (similarity question (:question q)))))
                  (sort-by (comp - :score))
                  first)]
    (when (and best (>= (:score best) 0.7)) best)))

(defn- quote-probe
  "A quote as compared against a text: page marks out, white space folded,
   lower case, its first 60 chars; nil when too short to mean anything."
  [q]
  ;; i18n-ignore: the ingestion's stored page-marker format
  (let [q (-> (str q) (str/replace #"\[стр\. \d+\]" "") (str/replace #"\s+" " ") str/trim str/lower-case)
        q (subs q 0 (min 60 (count q)))]
    (when (>= (count q) 12) q)))

(defn sort-by-quote
  "Topics written from a source, sorted by whether the passage each quotes
   (its :evidence) survives in the source's NEW version: :changed — it was
   in the old text and is gone from the new; :kept — it is still there;
   :unchecked — no quote, or a quote found in neither (when the old text is
   unknown, a quote missing from the new text counts as :changed).
   Change test 2026-10-23: three updated handbook pages, 203 topics written
   from them, 207 flagged when every topic of a new version was marked —
   and exactly the 5 whose quote changed carried the 5 changed facts."
  [kg topics old-text new-text]
  (let [fold-text #(some-> % (str/replace #"\s+" " ") str/lower-case)
        old (fold-text old-text) new (fold-text new-text)]
    (group-by (fn [cid]
                (let [q (quote-probe (get-in kg [:concepts cid :evidence]))]
                  (cond
                    (or (nil? q) (nil? new)) :unchecked
                    (str/includes? new q) :kept
                    (or (nil? old) (str/includes? old q)) :changed
                    :else :unchecked)))
              topics)))

(defn source-window
  "The part of a source text a question about one node should read: `cap`
   chars around the first place an anchor (the node's evidence quote, then
   its title) occurs, a third before it and the rest after; the start of
   the text when none occurs. Business dogfood 2026-10-15: «find the answer»
   read the FIRST 15k chars of a 48k document, so every node from its second
   half was answered «the source never mentions it»."
  [text anchors cap]
  (let [text (str text)
        low (str/lower-case text)
        probe (fn [a]
                ;; i18n-ignore: the ingestion's stored page-marker format
                (let [a (-> (str a) (str/replace #"\[стр\. \d+\]" "") str/trim str/lower-case)
                      a (subs a 0 (min 60 (count a)))]
                  (when (>= (count a) 4) (str/index-of low a))))
        at (some probe anchors)]
    (if (or (<= (count text) cap) (nil? at))
      (subs text 0 (min cap (count text)))
      (let [start (max 0 (min (- at (quot cap 3)) (- (count text) cap)))]
        (subs text start (+ start cap))))))

(defn edge-candidates
  "Candidate pairs among a batch of concepts (maps with :id :title
   :definition :evidence), plus pairs with existing concepts the batch
   mentions. Signalled pairs first, then unsignalled in-batch pairs; capped.
   Direction on signalled pairs is the engine's proposal, for the model to
   confirm, reverse, or reject.
   In a CUSTOM ontology (business dogfood 2026-10-15: a quarter of the
   pairs joined types no relation connects, and every hint named the
   ordering relation) a pair whose node types fit no relation either way is
   never asked, the direction is turned to one a relation fits, and :fits
   names those relations.
   Step order is a signal only where the ORDERING relation fits: a role or
   a system quoted under «#### 2.A. Buyer Review» sits in that step too,
   and its «step 1 → step 2» hints filled the budget (A7). Adjacent steps
   pair across parts too — an earlier part's topics come in `kg` with
   their :step — as definitions that mention each other do.
   `open?` (2026-11-20, wiki/Ontology-Graph.md slice 4): the ontology can
   grow — a SIGNALLED pair whose types no relation connects is still asked,
   so the model can name the missing relation; unsignalled ones stay out."
  ([kg batch limit] (edge-candidates kg batch limit nil))
  ([kg batch limit {:keys [open?]}]
  (let [p (profile kg)
        ordering (profile/ordering-relation p)
        kind (fn [id] (or (some #(when (= id (:id %)) (:kind %)) batch) (get-in kg [:concepts id :kind])))
        no-step (fn [c] (let [why (vec (remove #(= :step-after (:sig %)) (:why c)))]
                          (assoc c :why why :signalled? (boolean (seq why)))))
        typed (fn [{:keys [from to] :as c}]
                (let [fwd (fitting-relations p (kind from) (kind to))
                      bwd (fitting-relations p (kind to) (kind from))
                      c (cond
                          (seq fwd) (assoc c :fits fwd)
                          (seq bwd) (assoc c :from to :to from :fits bwd)
                          (and open? (:signalled? c)) (assoc c :fits [])
                          :else nil)]
                  (cond-> c (and c (not (some #{ordering} (:fits c)))) no-step)))
        ids (set (map :id batch))
        existing (remove #(ids (:id %)) (vals (:concepts kg)))
        pairs (for [i (range (count batch)) j (range (inc i) (count batch))]
                [(nth batch i) (nth batch j)])
        cross (for [a batch b existing
                    :when (or (mentions? a b) (mentions? b a)
                              (step-next? (:step a) (:step b)) (step-next? (:step b) (:step a)))]
                [a b])
        scored (for [[a b] (concat pairs cross)]
                 (if-let [s (pair-signals a b)]
                   (assoc s :a (:id a) :b (:id b) :signalled? true)
                   {:a (:id a) :b (:id b) :from (:id a) :to (:id b) :why [] :signalled? false}))]
    (->> (keep typed scored)
         (sort-by #(cond (not (:signalled? %)) 2 (:weak? %) 1 :else 0)) (take limit) vec))))

(defn topo-order
  "Prerequisites first. Deterministic (sorted tie-break). `type` = the
   ordering relation (nil: sorted ids)."
  [kg ids type]
  (let [ids (set ids)
        deps (fn [n] (->> (:edges kg)
                          (filter #(and (= type (:type %)) (= n (:from %)) (ids (:to %))))
                          (map :to)))]
    (loop [order [] left (sort ids)]
      (if (empty? left)
        order
        (let [ready (filter #(every? (set order) (deps %)) left)]
          (if (empty? ready)
            (into order left)                    ; cycle shouldn't happen (guard) — degrade
            (recur (into order ready) (remove (set ready) left))))))))
