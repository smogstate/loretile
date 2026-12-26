(ns loretile.graph-store
  "The graph store (wiki/Graph-Store.md): an EVENT STORE (the truth, append
   only), a GRAPH (the projection — rows of nodes and edges with their
   history, rebuildable from the events) and an EMBEDDING PROVIDER, switched
   together: local (the browser) or backend (the server). This namespace is
   what both sides share — the protocols, the row codec (a delta from
   `fold/delta` → row changes; a row → a node again) and the in-memory graph
   over a folded kg (the oracle the SQLite stores are checked against, and
   what small graphs and the MCP server use). Every protocol call returns a
   promesa promise, whichever side answers it."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [loretile.fold :as fold]
            [loretile.typing :as typing]
            #?(:cljs [cljs.reader :as edn] :clj [clojure.edn :as edn])
            #?(:clj [clojure.data.json :as json])))

(defprotocol EventStore
  (streams [s] "the list of graphs: [{:id :title :events :updated}]")
  (append! [s graph events] "guard, append, project → {:seq n} | {:error …}")
  (events-after [s graph seq] "the log after seq: undo, export, the past view"))

(defprotocol Graph
  (structure [g graph] "{:nodes [[id class status title short parent] …] :edges [[from type to status] …] :head n}")
  (node [g graph id] "{:node [class node] :children [[class id node] …] :out [edge …] :in [edge …]} or nil")
  (search [g graph opts] "{:text :vec :model :mode :limit} → [{:id :class :title :short :parent :score}] best first.
    The store calls nothing: the caller brings the query's vector. mode: :verbatim (the text as a phrase),
    :semantic (cosine of :vec against :model's vectors), :hybrid (default: words fused with meaning; words only without :vec)")
  (head [g graph] "the seq applied up to")
  (changes-since [g graph seq] "rows opened or closed after seq: {:nodes [row] :edges [row] :head n}")
  (apply-changes! [g graph changes] "the ONLY write — row changes for one or more events, one transaction")
  (pending [g graph model limit] "[{:hash :text}] — texts with no vector for this model")
  (put-vectors! [g graph model vecs] "{hash → vector}"))

(defprotocol EmbeddingProvider
  (model [p] "the vectors table's model key")
  (embed! [p texts] "→ promise of vectors, inside a spend cap that fails closed"))

;; --- data as JSON: plain where JSON has the type, tagged where it has not ----
;; keyword → ":name" · a string that starts with ":" or "'" → "'" + it · set →
;; {"#set": [...]} · map keys: keyword → "name", string → "'name", anything
;; else → {"#map": [[k v] ...]}. Readable, `json_extract`-able, exact — a
;; topic has no class schema, so decoding by schema would lose its keywords.

(defn- kw-str [k] (if-let [n (namespace k)] (str n "/" (name k)) (name k)))
;; the same keys and keyword values repeat across thousands of nodes: interned once
(defonce ^:private key-cache #?(:cljs (js/Map.) :clj (atom {})))

(defn- make-key [s] (if-let [i (str/index-of s "/" 1)]   ; from 1: «/» alone is a name
                       (keyword (subs s 0 i) (subs s (inc i))) (keyword s)))

(defn- str-key [s]
  #?(:cljs (or (.get key-cache s) (let [k (make-key s)] (.set key-cache s k) k))
     :clj (or (get @key-cache s) (let [k (make-key s)] (swap! key-cache assoc s k) k))))

(defn encode
  "EDN data → JSON-shaped data (string keys, vectors, strings, numbers)."
  [x]
  (cond
    (keyword? x) (str ":" (kw-str x))
    (string? x) (if (or (str/starts-with? x ":") (str/starts-with? x "'")) (str "'" x) x)
    (map? x) (if (every? #(or (keyword? %) (string? %)) (keys x))
               (into {} (map (fn [[k v]] [(if (keyword? k) (kw-str k) (str "'" k)) (encode v)])) x)
               {"#map" (mapv (fn [[k v]] [(encode k) (encode v)]) x)})
    (set? x) {"#set" (mapv encode x)}
    (sequential? x) (mapv encode x)
    :else x))

(defn decode
  "JSON-shaped data (as parsed, string keys) → the EDN it was."
  [x]
  (cond
    (string? x) (cond (str/starts-with? x "'") (subs x 1)
                      (str/starts-with? x ":") (str-key (subs x 1))
                      :else x)
    (map? x) (cond (contains? x "#set") (set (map decode (get x "#set")))
                   (contains? x "#map") (into {} (map (fn [[k v]] [(decode k) (decode v)])) (get x "#map"))
                   :else (into {} (map (fn [[k v]] [(if (str/starts-with? k "'") (subs k 1) (str-key k)) (decode v)])) x))
    (sequential? x) (mapv decode x)
    :else x))

#?(:cljs
   (defn decode-js
     "A parsed JSON value (JS objects, as JSON.parse gives) → the EDN it was,
      in one pass — `decode` after js->clj walks everything twice (a 40k-topic
      log loads at boot: every event goes through here)."
     [x]
     (cond
       (string? x) (cond (str/starts-with? x "'") (subs x 1)
                         (str/starts-with? x ":") (str-key (subs x 1))
                         :else x)
       (array? x) (persistent! (reduce (fn [v y] (conj! v (decode-js y))) (transient []) x))
       (object? x) (cond (.hasOwnProperty x "#set") (set (map decode-js (aget x "#set")))
                         (.hasOwnProperty x "#map") (into {} (map (fn [[k v]] [(decode-js k) (decode-js v)])) (aget x "#map"))
                         :else (persistent! (reduce (fn [m k] (assoc! m (if (str/starts-with? k "'") (subs k 1) (str-key k)) (decode-js (aget x k))))
                                                    (transient {}) (js-keys x))))
       :else x)))

(defn ->json [x]
  #?(:cljs (js/JSON.stringify (clj->js (encode x)))
     :clj (json/write-str (encode x))))

(defn <-json [s]
  (when s
    #?(:cljs (decode-js (js/JSON.parse s))
       :clj (decode (json/read-str s)))))

;; --- a node or an edge as a row ----------------------------------------------------

(defn text-hash
  "The same hex on the JVM and in the browser (vectors are keyed by it)."
  [s]
  (let [h (reduce (fn [h c] (mod (+ (* h 33) c) 4294967296)) 5381 (map #?(:cljs #(.charCodeAt % 0) :clj int) s))]
    #?(:cljs (.toString h 16) :clj (Long/toHexString h))))

(defn- field-text
  "A property's value as words: a string as it is, a number or a name as
   text, a list joined; anything else (a map) is no words."
  [v]
  (cond (string? v) v
        (keyword? v) (name v)
        (or (number? v) (boolean? v)) (str v)
        (sequential? v) (str/join ", " (keep field-text v))))

(defn fields-text
  "The values of node `n`'s properties named in `ks` (strings), as words."
  [n ks]
  (str/join ". " (remove str/blank? (keep #(some-> (get-in n [:properties %]) field-text str/trim) ks))))

(defn- body-text [n]
  (str/join ". " (remove str/blank? (map #(some-> % str str/trim) [(:definition n) (:question n) (:text n) (:answer n)]))))

(defn node-text
  "What the embedder embeds (and what a vector is keyed by): the node's words
   — title, definition, question, material, answer — and the values of the
   properties the graph names to EMBED too (`embed`, its :embed-fields).
   Loretile decides this, the store does not."
  ([n] (node-text n nil))
  ([n embed]
   (str/join ". " (remove str/blank? [(some-> (:title n) str str/trim) (body-text n) (fields-text n embed)]))))

(def ^:private derived (atom [nil nil]))   ; [profile its typing/search-fields]: one profile at a time

(defn search-config
  "A graph's search settings — {:search [property names] :embed [property
   names]}: what full-text search indexes beside a node's own words, and what
   goes into its vector. The ONTOLOGY decides (each field's `search`,
   `typing/search-fields`; 2026-12-20); the graph's own :search-fields /
   :embed-fields, when it sets either, override it for that graph."
  [heads]
  (let [g (:graph heads)
        p (:profile heads)
        [k v] @derived
        ;; asked once per event at a projection's build: the profile's answer kept
        [fields records] (if (identical? k p)
                           v
                           (let [v [(typing/search-fields p)
                                    ;; E8: the record types, whose rows the `reviewed` column marks «record»
                                    (not-empty (set (keep #(when (:record %) (:id %)) (:node-types p))))]]
                             (reset! derived [p v]) v))]
    (cond-> (if (or (seq (:search-fields g)) (seq (:embed-fields g)))
              {:search (:search-fields g) :embed (:embed-fields g)}
              (or fields {:search nil :embed nil}))
      records (assoc :records records))))

(defn fold-yo
  "Text as the word index holds it and is asked: «ё» as «е» — Russian writes
   either, and the index (fts5 unicode61) folds diacritics in Latin letters
   only («платеж» found no «Платёжный», the exploratory test 2026-12-20)."
  [s]
  (some-> s (str/replace #"[ёЁ]" #(if (= "ё" %) "е" "Е"))))

(defn- short-of [n]
  (let [s (or (:definition n) (:text n) (:question n) "")]
    (if (> (count s) 120) (subs s 0 120) s)))

(defn- reviewer
  "The `reviewed` column: who reviewed node or edge `x` — and for what an
   INCLUDE wrote, read-only here, the include itself (wiki/Ontology-Includes.md
   § 2.6), and for a node of a RECORD type (`records`, E8) «record»: out of
   «Not reviewed (N)», the review queue and the galaxies."
  [x & [records]]
  (or (get-in x [:reviewed :by]) (when (:included-from x) "include")
      (when (and records (contains? records (:kind x))) "record")))

(defn node-row
  "A node filed under `at` as the columns of `nodes`, and its full-text
   columns — title, the graph's search fields, the rest (with the embed
   fields: they are words too) — weighted apart by the store's search.
   `cfg`: the graph's `search-config`."
  ([at id n] (node-row at id n nil))
  ([at id n {:keys [search embed records]}]
   (let [text (node-text n embed)]
     {:id id :class (name at) :status (some-> (:status n) kw-str)
      :title (:title n) :short (short-of n)
      :parent (or (:concept-id n) (:primary-concept-id n))
      :text text :text_hash (text-hash text) :data (->json n) :reviewed (reviewer n records)
      :fts-title (fold-yo (str (:title n))) :fts-fields (fold-yo (fields-text n search))
      :fts-text (fold-yo (str/join ". " (remove str/blank? [(body-text n) (fields-text n embed)])))})))

(defn edge-row
  "An edge (status \"accepted\"), a proposed edge (\"proposed\") or an object
   link (\"link\") as the columns of `edges`. Its identity is [from type to]."
  [e status]
  {:from (:from e) :type (kw-str (:type e)) :to (:to e) :status status :data (->json e) :reviewed (reviewer e)})

(def head-keys [:graph :profile :ontology :ontology-graph? :authors :owner])

(defn changes
  "One event's delta (fold/delta) as row changes. `heads` = the graph-level
   state before the event; the changes carry it whole when the event touched it."
  [delta heads n]
  (let [{:keys [nodes edges props links discarded]} delta
        row-key (fn [[from to type]] [from (kw-str type) to])
        after (if (seq (:heads delta)) (reduce-kv (fn [m k v] (if (nil? v) (dissoc m k) (assoc m k v))) heads (:heads delta)) heads)
        cfg (search-config after)]
    {:seq n
     ;; the graph's search settings changed: every row's texts again (the store re-indexes)
     :reindex (when (not= cfg (search-config heads)) cfg)
     :nodes (vec (for [[id [at n]] nodes :when n] (node-row at id n cfg)))
     :removed-nodes (vec (for [[id [_ n]] nodes :when (nil? n)] id))
     :edges (vec (concat (for [[_ e] edges :when e] (edge-row e "accepted"))
                         (for [[_ p] props :when p] (edge-row p "proposed"))
                         (for [[l v] links :when v] (edge-row l "link"))))
     ;; a key written in the same delta is replaced, so removals go first
     :removed-edges (vec (concat (for [[k e] edges :when (nil? e)] (row-key k))
                                 (for [[k p] props :when (nil? p)] (row-key k))
                                 (for [[l v] links :when (not v)] [(:from l) (kw-str (:type l)) (:to l)])))
     :discarded (mapv pr-str discarded)
     :heads (when (seq (:heads delta))
              (reduce-kv (fn [m k v] (if (nil? v) (dissoc m k) (assoc m k v))) heads (:heads delta)))}))

(defn row->node "[filed-key node] from a `nodes` row's class and data." [class data]
  [(keyword class) (<-json data)])

(defn row->edge [data] (<-json data))

;; --- the in-memory graph: a folded kg behind the Graph protocol ----------------

(defn- lexical-score [q text]
  (let [t (str/lower-case (or text ""))]
    (count (filter #(str/includes? t %) q))))

(defn kg-structure [kg]
  {:nodes (vec (for [at [:concepts :proposals :objects :items :sources :questions :courses :cqs]
                     [id n] (get kg at)
                     :when (string? id)]
                 [id (name at) (some-> (:status n) kw-str) (:title n) (short-of n)
                  (or (:concept-id n) (:primary-concept-id n))]))
   :edges (vec (concat (for [e (:edges kg)] [(:from e) (kw-str (:type e)) (:to e) "accepted"])
                       (for [[k p] (:proposals kg) :when (vector? k)] [(:from p) (kw-str (:type p)) (:to p) "proposed"])))})

(defrecord MemoryGraph [kg-of]   ; kg-of: graph id → its folded kg
  Graph
  (structure [_ graph] (p/resolved (kg-structure (kg-of graph))))
  (node [_ graph id]
    (let [kg (kg-of graph)]
      (p/resolved
       (when-let [[at n] (fold/node-at kg id)]
         {:node [at n]
          :children (vec (fold/children (fold/map-reader kg) id))
          :out (vec (filter #(= id (:from %)) (:edges kg)))
          :in (vec (filter #(= id (:to %)) (:edges kg)))}))))
  (search [_ graph {:keys [text limit]}]
    (let [kg (kg-of graph)
          q (remove str/blank? (str/split (str/lower-case (or text "")) #"\s+"))]
      (p/resolved
       (->> (for [[id n] (:concepts kg) :let [s (lexical-score q (node-text n))] :when (pos? s)]
              {:id id :class "concepts" :title (:title n) :short (short-of n) :score s})
            (sort-by (comp - :score)) (take (or limit 20)) vec))))
  (head [_ _] (p/resolved nil))
  (changes-since [_ _ _] (p/resolved nil))   ; no history in memory: callers re-read the structure
  (apply-changes! [_ _ _] (p/resolved nil))  ; fed by the fold itself
  (pending [_ _ _ _] (p/resolved []))
  (put-vectors! [_ _ _ _] (p/resolved nil)))

(defn memory-graph [kg-of] (->MemoryGraph kg-of))

;; --- the projection, read back: rows → a kg, for the equivalence check ----------

#?(:cljs
   (defn kg-from-dump
     "The graph from the projection's dump (`dumpJson`: one JSON string, data
      inline) — what boot builds instead of refolding the log. Same result as
      `rows->kg`; the equivalence check holds both to the fold."
     [s]
     (let [^js d (js/JSON.parse s)
           kg (merge fold/empty-kg (some-> (.-heads d) edn/read-string))
           kg (reduce (fn [kg ^js r] (let [n (decode-js (aget r 2))] (assoc-in kg [(keyword (aget r 1)) (aget r 0)] n)))
                      kg (.-nodes d))
           kg (reduce (fn [kg ^js r]
                        (let [e (decode-js (aget r 1))]
                          (case (aget r 0)
                            "accepted" (update kg :edges conj e)
                            "proposed" (assoc-in kg [:proposals [(:from e) (:to e) (:type e)]] e)
                            "link" (update kg :object-links conj e))))
                      kg (.-edges d))]
       (fold/with-indexes (assoc kg :discarded (into #{} (map edn/read-string) (.-discarded d)))))))

(defn rows->kg
  "A folded kg rebuilt from current rows (nodes [[class data]], edges
   [[status data]], discarded [edn], heads) — must equal the fold's kg (less
   its edge index): the gate every SQLite store is checked by. Nodes come as
   [id class data] — the row's id, since an inherited cq is copied without one."
  [{:keys [nodes edges discarded heads]}]
  (let [kg (merge fold/empty-kg heads)
        kg (reduce (fn [kg [id class data]] (let [[at n] (row->node class data)] (assoc-in kg [at id] n)))
                   kg nodes)
        kg (reduce (fn [kg [status data]]
                     (let [e (row->edge data)]
                       (case status
                         "accepted" (update kg :edges conj e)
                         "proposed" (assoc-in kg [:proposals [(:from e) (:to e) (:type e)]] e)
                         "link" (update kg :object-links conj e))))
                   kg edges)]
    (assoc kg :discarded (into #{} (map edn/read-string) discarded))))
