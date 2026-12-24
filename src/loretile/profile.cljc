(ns loretile.profile
  "An ONTOLOGY PROFILE: the vocabulary a graph is written in (wiki/Profiles.md).
   A graph = a profile + its event log. Every profile is READ OUT of an
   ontology graph (`fold/vocabulary`) and carried by the graphs that use it
   as a copy in their log (the graph property `:ontology-copy`), so it
   versions and exports with the graph. «Обучение» (Learning) is one such
   model, a starter graph (urn:loretile:demo:learning-model); a course sits
   on any data graph and follows the relation it stored (`:order`, `:part`)."
  (:require [clojure.string :as str]
            [malli.core :as m]
            [malli.error :as me]))

;; `grounded-in` joins any node to a source in EVERY profile: staleness
;; rides on it, and that is why a business graph beats a wiki page
(def grounded-in
  {:id :grounded-in :label "grounded in" :inverse "grounds" :from #{} :to #{} :reserved? true
   :description "node → source: the document the node was written from; the node goes STALE when it changes."})

(def none
  "The vocabulary of a graph bound to no whole model: no type, `grounded-in`
   only — it accepts no node, as a graph whose model is not whole yet."
  {:id "none" :title "" :node-types [] :relations [grounded-in]})

(def node-type-schema
  [:map
   [:id :keyword]
   [:label :string]
   [:color {:optional true} :string]
   ;; a name from the app's icon set, drawn in the node (2026-11-19)
   [:icon {:optional true} :string]
   ;; one sentence a MODEL reads: what a node of this type is (2026-10-21 —
   ;; a label alone is how `triggers` came to be read backwards)
   [:description {:optional true} :string]
   ;; TYPED ONTOLOGIES (loretile.typing, 2026-12-01): the fields it declares,
   ;; the interfaces it implements, the field that identifies a node
   [:fields {:optional true} [:map-of :string :any]]   ; typing/problems judges each declaration
   [:implements {:optional true} [:set :keyword]]
   [:identity {:optional true} :string]
   ;; a RECORD type (wiki/Flow.md § 14, E8): its nodes are written by a named client, never by a person
   [:record {:optional true} :boolean]
   ;; `copy: false` — its nodes are left out of a graph seeded from a release (versions/create-pinned!)
   [:copy {:optional true} :boolean]
   ;; a WIZARD (loretile.wizard): its form in pages — [{"name" "label" "fields" "relations" "show-if"}], typing judges the shape
   [:wizard {:optional true} :any]])

(def interface-schema
  "An interface (loretile.typing): a role or an ability — a named group of
   fields, no nodes of its own; it may extend interfaces and end a relation."
  [:map
   [:id :keyword]
   [:label :string]
   [:description {:optional true} :string]
   [:fields {:optional true} [:map-of :string :any]]
   [:extends {:optional true} [:set :keyword]]])

(def value-type-schema
  "A value type (loretile.typing): a named rule for one value — its :decl
   holds :value (a base or another value type) and the limits."
  [:map
   [:id :keyword]
   [:label :string]
   [:description {:optional true} :string]
   [:decl :map]])

(def relation-schema
  [:map
   [:id :keyword]
   [:label :string]
   [:inverse {:optional true} :string]
   [:from {:optional true} [:set :keyword]]     ; node types; empty/absent = any
   [:to {:optional true} [:set :keyword]]
   [:acyclic? {:optional true} :boolean]
   [:ordering? {:optional true} :boolean]
   [:symmetric? {:optional true} :boolean]
   [:reserved? {:optional true} :boolean]
   ;; one sentence: what the relation means and which way it reads
   [:description {:optional true} :string]
   ;; typed ontologies (loretile.typing): its edges' fields, and how many edges
   ;; of it a node has — judged by the model check, not here
   [:fields {:optional true} :any]
   [:rules {:optional true} [:vector :map]]
   ;; a composition: its to node is created with and belongs to its from node
   ;; (any value here; the model check refuses one that is not a boolean)
   [:owns? {:optional true} :any]
   ;; its links are this client's to write (an engine's own), never a form's
   [:written-by {:optional true} :any]])

(def schema
  [:map
   [:id :string]
   [:title :string]
   [:brief {:optional true} :string]
   [:node-types [:vector {:min 1} node-type-schema]]
   [:relations [:vector relation-schema]]
   [:interfaces {:optional true} [:vector interface-schema]]
   [:value-types {:optional true} [:vector value-type-schema]]
   ;; the palette its types without a colour take (ui/palettes)
   [:palette {:optional true} :string]])


(defn heading
  "A word of the ontology — a relation's, read with `label` — as a HEADING or a label
   (a popup's link group, a form's section, a case page's part group): its first
   letter upper-cased, in any alphabet, the rest as written. Display only: the
   stored word stays; in a sentence (a name on the map, «X requires Y») it is
   shown as written."
  [s]
  (let [s (str s)] (if (= "" s) s (str (str/upper-case (subs s 0 1)) (subs s 1)))))
(defn qname
  "An id's whole name: a keyword without its colon, its prefix kept — an
   INCLUDED declaration is `prefix/name` (wiki/Ontology-Includes.md § 2.0b),
   and `name` would drop the prefix. A string stays as it is."
  [x]
  (if (keyword? x) (subs (str x) 1) (str x)))

(defn relations [p] (:relations p))
(defn node-types [p] (:node-types p))
(defn relation [p type] (first (filter #(= type (:id %)) (relations p))))
(defn node-type-of [p kind] (first (filter #(= kind (:id %)) (node-types p))))

(defn ordering-relation
  "The relation the layers layout columns by, and a course's order where the
   course names none — nil when the profile has no ordering relation."
  [p]
  (:id (first (filter :ordering? (relations p)))))

(defn acyclic?
  "Must this relation stay a DAG? An ordering relation always must."
  [p type]
  (let [r (relation p type)] (boolean (or (:acyclic? r) (:ordering? r)))))

(defn kinds-of
  "A node type and every interface it implements, at any depth (an
   interface's `extends`): what a relation end or a competency question
   naming any of them accepts."
  [p kind]
  (let [ifaces (into {} (map (juxt :id identity)) (:interfaces p))
        start (:implements (node-type-of p kind))]
    (loop [todo (vec start) seen #{kind}]
      (if-let [i (peek todo)]
        (if (seen i) (recur (pop todo) seen) (recur (into (pop todo) (:extends (get ifaces i))) (conj seen i)))
        seen))))

(defn fits?
  "Do the endpoint node types fit the relation's from/to? Absent or empty
   sets mean any; a missing kind (an old concept) fits anything; an end that
   names an interface accepts every type implementing it."
  [p type from-kind to-kind]
  (when-let [r (relation p type)]
    (let [ok (fn [ends kind] (or (empty? ends) (nil? kind) (contains? ends kind)
                                 (boolean (some ends (kinds-of p kind)))))]
      (and (ok (:from r) from-kind) (ok (:to r) to-kind)))))

;; --- shipped text in the reader's language (2026-12-23) ----------------------------
;; A shipped graph (a pack, a demo, an add-on's package) is seeded in ONE
;; language; its builder puts the other two beside each text as the engine
;; field `:i18n` {"ru" {:title … :definition …} …} on nodes and edges (the
;; vocabulary carries it as {lc {:label :description :inverse}}) and a field
;; declaration's `description` may be {lc text}, like `labels`. Only what is
;; SHOWN follows the reader; search, exports and the server read the stored text.

(defonce ^{:doc "The reader's language as a function (the browser's i18n sets it: it derefs
   the locale, so a render re-runs when it changes); nil on the server."}
  reader-locale (atom (constantly nil)))

(defn- lc-of [m lc]
  (when (and lc (map? m)) (or (get m lc) (get m (keyword lc)))))

(defn shown
  "Text `k` of `x` (a node, an edge, a profile's type or relation) as a reader
   sees it: its shipped translation in the reader's language (`:i18n`), else
   the stored text. `lc` defaults to the reader's."
  ([x k] (shown x k (@reader-locale)))
  ([x k lc]
   (let [m (lc-of (:i18n x) lc)
         v (when (map? m) (or (get m k) (get m (name k))))]
     (if (and (string? v) (seq v)) v (get x k)))))

(defn text
  "A text that may be given per language ({lc text} — a declaration's
   `description`, a wizard page's `label`): the reader's, else English, else
   any; a plain text as it is."
  ([v] (text v (@reader-locale)))
  ([v lc]
   (if (map? v)
     (let [s (or (lc-of v lc) (lc-of v "en") (first (vals v)))] (when (string? s) s))
     v)))

(defn label
  "A relation's label in reading direction; `inverse?` = seen from `to`."
  ([p type] (label p type false))
  ([p type inverse?]
   (let [r (relation p type)]
     (or (when inverse? (shown r :inverse)) (shown r :label) (qname type)))))

(defn kind-label [p kind]
  (or (some-> (node-type-of p kind) (shown :label)) (some-> kind qname)))

(defn reserved-ids
  "Relation ids no profile may use: the two that build a typed ontology. A
   course follows its own stored relation (`:order`, `:part`), never one by id."
  []
  #{:implements :extends})

(def draft-schema
  "An ontology while it is written in its own graph (wiki/Ontology-Graph.md):
   it may still be empty."
  [:map
   [:id :string]
   [:title :string]
   [:brief {:optional true} :string]
   [:node-types [:vector node-type-schema]]
   [:relations [:vector relation-schema]]
   [:interfaces {:optional true} [:vector interface-schema]]
   [:value-types {:optional true} [:vector value-type-schema]]])

(defn- reserved-problem [p]
  (when (some #(contains? (reserved-ids) (:id %)) (:relations p))
    {:relations ["implements and extends build a typed ontology: no relation takes those ids"]}))

(defn- shape-problem [p]
  (cond
    (let [ids (into (set (map :id (:node-types p))) (map :id (:interfaces p)))]
      (some (fn [r] (some #(not (ids %)) (concat (:from r) (:to r)))) (:relations p)))
    {:relations ["from/to name node types or interfaces that do not exist"]}
    (not= (count (:node-types p)) (count (distinct (map :id (:node-types p)))))
    {:node-types ["duplicate ids"]}
    (not= (count (:relations p)) (count (distinct (map :id (:relations p)))))
    {:relations ["duplicate ids"]}
    :else nil))

(defn problems
  "nil when `p` is a sound custom profile, else a humanized explanation.
   Reserved ids keep a typed ontology's own words; at most one ordering
   relation at most keeps the layout decidable; from/to must name node types."
  [p]
  (cond
    (not (m/validate schema p)) (me/humanize (m/explain schema p))
    (reserved-problem p) (reserved-problem p)
    ;; at most one (2026-11-19: an ontology drawn on its map need not pick
    ;; one; without it the layers layout has nothing to column by and the
    ;; map stays free physics)
    (< 1 (count (filter :ordering? (:relations p))))
    {:relations ["at most one relation may be the ordering one (:ordering? true)"]}
    :else (shape-problem p)))

(defn draft-problems
  "The rules that hold WHILE an ontology is written in its own graph:
   reserved ids, endpoints that exist, no duplicates, at most one ordering
   relation. «At least one type» and «exactly one ordering relation» wait
   until a data graph takes it — `problems` then."
  [p]
  (cond
    (not (m/validate draft-schema p)) (me/humanize (m/explain draft-schema p))
    (reserved-problem p) (reserved-problem p)
    (< 1 (count (filter :ordering? (:relations p))))
    {:relations ["at most one relation may be the ordering one (:ordering? true)"]}
    :else (shape-problem p)))

(defn normalize
  "A profile as read from the author's file: `grounded-in` added when
   absent (every profile has sources), reserved flags stripped."
  [p]
  (let [rels (vec (remove #(= :grounded-in (:id %)) (:relations p)))]
    (-> p
        (update :node-types (fn [ts] (mapv #(dissoc % :reserved?) ts)))
        (assoc :relations (conj (mapv #(dissoc % :reserved?) rels) grounded-in)))))

;; --- the prompt's view of a profile -----------------------------------------

(defn relation-lines
  "One line per relation the model may use: id, label, from → to."
  [p]
  (str/join "\n"
            (for [r (relations p) :when (not= :grounded-in (:id r))]
              (str "- " (qname (:id r)) " — " (:label r)
                   (when (seq (:from r)) (str " (" (str/join "|" (map qname (:from r))) " → "
                                              (str/join "|" (map qname (:to r))) ")"))
                   (when (:ordering? r) " [ordering]")
                   (when (seq (:description r)) (str ": " (:description r)))))))

(defn node-type-lines [p]
  (str/join "\n" (for [t (node-types p)] (str "- " (qname (:id t)) " — " (:label t)
                                              (when (seq (:description t)) (str ": " (:description t)))))))
