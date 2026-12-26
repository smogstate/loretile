(ns loretile.typing
  "TYPED ONTOLOGIES (wiki/Typed-Ontology.md, 2026-12-01): an ontology declares
   the fields of its types — on the type, or once in an INTERFACE several
   types implement, over reusable VALUE TYPES. This namespace calculates a
   type's fields from its own and its interfaces', judges the model (the
   «model check»), compiles a type's schema to Malli and checks a node's free
   properties against it — the same in the browser and on the JVM.

   Declarations are DATA Loretile compiles itself (never a Malli form from a
   request or a log): a field is {:value base-or-value-type, :required,
   :nullable, :enum, :pattern, :min, :max, :items, :values, :fields,
   :distinct, :description, :labels, :example}. :labels names enum values for a
   reader — {value label}, a label a text or {locale text} — never what is
   written: the value stays raw. Bases: text integer number boolean date-time
   list map type-ref — a TYPE-REF names a type or an interface of the graph's
   own ontology by its qualified name («core/Party», «Case»), optionally only
   one that is (or implements, at any depth) the interface `:implements`, and
   only of `:kinds` [type interface] (both when unstated): its allowed names
   are calculated from the profile (`type-refs`), never stored. A field name means one thing in the whole ontology: the
   declaration that introduces it owns it; every other declaration of it sits
   in a type or interface that inherits it, and only NARROWS it (required,
   not nullable, a smaller enum, a higher min, a lower max, one more pattern,
   distinct, a value type derived from it). Nothing is overridden.

   The profile (a data graph's copy) carries :value-types [{:id :decl}],
   :interfaces [{:id :fields :extends}] and on each node type :fields,
   :implements, :identity. A RELATION may declare :fields too — its edges'
   properties, checked like a node's (no inheritance: declared once, on the
   relation) — and :rules [{:from :to :min :max}]: how many edges of it a node
   of type `from` has to nodes of type `to` (either may be an interface).
   Max is refused at the write (loretile.fold); min is a gap the fold
   computes — a node is written before its edges. A relation marked
   :owns? true is a COMPOSITION: its to nodes are the from node's PARTS,
   created with it in one change and removed with it (`form-relations`: what
   a form for a type offers — its parts, and its references, the relations
   with a link rule from it)."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [loretile.profile :as profile]
            [malli.core :as m]
            [malli.error :as me]
            #?(:clj [clojure.data.json :as json])))

(def base-types #{"text" "integer" "number" "boolean" "date-time" "list" "map" "type-ref"})

(defn text-length
  "A text's length as JSON Schema counts it (minLength, maxLength): its code
   points — an emoji is one character, not two UTF-16 units. The write
   check, the app's live check and the schema count alike."
  [s]
  #?(:clj (.codePointCount ^String s 0 (count s)) :cljs (.-length (js/Array.from s))))

#?(:clj
   (def ^:private js-space
     "What JS (and so JSON Schema, and the app's live check) counts as \\s
      beyond Java's ASCII whitespace."
     "\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff"))

#?(:clj
   (defn- as-js
     "Pattern `p` rewritten so Java reads it as JS does: `$` (outside a
      class) is the end of the text — Java's also matches before a final
      line break, so \"AB-1\\n\" passed «^[A-Z]{2}-\\d$» on the server and
      failed in the app and in JSON Schema — and \\s / \\S take JS's
      Unicode spaces (a no-break space), inside a class as well ([^\\s],
      [\\s\\S], [a\\S])."
     [p]
     (loop [cs (seq p) in-class? false out (StringBuilder.)]
       (if-let [c (first cs)]
         (cond
           (= c \\) (let [n (second cs)]
                       (cond (= n \s) (recur (nnext cs) in-class? (.append out (if in-class? js-space (str "[" js-space "]"))))
                             ;; in a class too: Java nests a class there as a union, [a[^…]]
                             (= n \S) (recur (nnext cs) in-class? (.append out (str "[^" js-space "]")))
                             :else (recur (nnext cs) in-class? (cond-> (.append out c) n (.append n)))))
           in-class? (recur (next cs) (not= c \]) (.append out c))
           (= c \[) (recur (next cs) true (.append out c))
           (= c \$) (recur (next cs) false (.append out "\\z"))
           :else (recur (next cs) false (.append out c)))
         (str out)))))

(defn compile-pattern
  "A declared pattern (or Loretile's own) compiled to match as JS matches
   it — the app's live check, JSON Schema's validators and the write check
   give one verdict."
  [p]
  #?(:clj (re-pattern (as-js p)) :cljs (re-pattern p)))

(def ^:private decl-keys #{:value :required :nullable :enum :pattern :min :max :items :values :fields :distinct :description :labels :example :search :implements :kinds
                            ;; wiki/Flow.md § 14: E8 (who writes the field), E14 (a personal value, kept in the vault, how long)
                            :written-by :personal :retention
                            ;; a VALUE TYPE's alone (Flow slice 7): the value is the reference an add-on's edge returns for an uploaded file
                            :upload})

(def ^:private type-decl-names
  (into #{} (map name) (remove #{:id :label :color :icon :description} (keep #(when (vector? %) (first %)) profile/node-type-schema))))
(def ^:private value-type-decl-names (into #{"base"} (map name) decl-keys))

(defn decl-name?
  "Is property `k` of an ontology graph's node of `kind` a DECLARATION: what the
   profile reads of a type (`profile/node-type-schema`; its id, words and look
   are no properties), of a value type its `base` and `decl-keys`? Any other is
   the node's own — a type's «description» or «min» too."
  [kind k]
  (contains? (if (= :value-type kind) value-type-decl-names type-decl-names) k))

;; --- JSON in: property names as sent ------------------------------------------------

(defn key-name
  "A JSON key back as the name that was sent: JSON is read with keyword keys
   (the server's data.json, the browser's js->clj), and `name` would drop
   what stands before a «/»."
  [k]
  (if (keyword? k) (subs (str k) 1) (str k)))

#?(:clj
   (defn json-str
     "`x` as JSON (`opts`: data.json's), a keyword key by its whole `key-name`:
      THE writer of an answer or a store that may hold names people gave as
      keyword keys. data.json's own takes the key's `name`: a conversation's
      card with «km/h» went out, and was stored at the next message, as «h» —
      and Accept wrote «h» into the graph (2026-12-26)."
     [x & opts]
     (apply json/write-str x :key-fn key-name opts)))

(defn json-props
  "Free properties from keywordized JSON: string names all the way down, so
   «Display Name» or «a/b» round-trip — the patch's, MCP's and the in-app
   assistant's node proposals alike. A whole number sent as 7.0 is stored as
   7 (the JVM reads it as a double): one value whichever way a client writes
   it — an identity of 7 is the same key as 7.0, an integer field holds an
   integer."
  [v]
  (cond (map? v) (into {} (for [[k x] v] [(key-name k) (json-props x)]))
        (sequential? v) (mapv json-props v)
        #?@(:clj [(and (double? v) (Double/isFinite v) (== v (Math/rint v)) (< (Math/abs (double v)) 9.0E15)) (long v)])
        :else v))

;; --- declarations as an ontology graph's nodes hold them (JSON, string keys) -----

(defn ->decl
  "A field declaration from an ontology node's properties (JSON: string keys)
   → keyword keys; `items` / `values` given as a name become {:value name};
   nested `fields` likewise. Unknown keys are kept aside for the model check."
  [m]
  (when (map? m)
    (into {} (for [[k v] m :let [kk (keyword k)]]
               [kk (case kk
                     :fields (when (map? v) (into {} (for [[n d] v] [n (->decl d)])))
                     (:items :values) (if (map? v) (->decl v) {:value v})
                     ;; labels are looked up by the value's text, in a locale's name
                     :labels (if (map? v)
                               (into {} (for [[x l] v] [(key-name x) (if (map? l) (into {} (for [[lc w] l] [(key-name lc) w])) l)]))
                               v)
                     v)]))))

(defn ->fields
  "A node's «fields» property → {name decl}; a declaration that is no object
   is kept as written, for the model check to name."
  [m]
  (when (map? m) (into {} (for [[n d] m] [n (if (map? d) (->decl d) d)]))))

(defn ->value-type
  "A value type node's properties ({\"base\": …, limits}) → its declaration
   (:value = its base, a base name or another value type's id)."
  [props]
  (-> (->decl props) (dissoc :base) (assoc :value (get props "base"))))

;; --- the context: a profile's value types, interfaces and types ------------------

(defn- ctx [p]
  {:vts (into {} (for [v (:value-types p)] [(key-name (:id v)) (:decl v)]))
   :vt-words (into {} (for [v (:value-types p)] [(key-name (:id v)) (into {} (for [k [:label :description] :let [x (profile/shown v k)] :when x] [k x]))]))
   :ifaces (into {} (for [i (:interfaces p)] [(:id i) i]))
   :types (into {} (for [t (:node-types p)] [(:id t) t]))
   :rels (into {} (for [r (:relations p)] [(:id r) r]))})

(defn typed?
  "Does profile `p` declare anything a node or an edge is checked against?"
  [p]
  (boolean (or (seq (:interfaces p)) (seq (:value-types p))
               (some #(or (seq (:fields %)) (seq (:implements %))) (:node-types p))
               (some #(or (seq (:fields %)) (seq (:rules %)) (some? (:owns? %))) (:relations p)))))

(defn- interfaces-of
  "Every interface a holder reaches (a type's `implements`, an interface's
   `extends`, at any depth), or {:cycle iface}."
  [{:keys [ifaces]} start-ids]
  (loop [todo (vec start-ids) seen #{} path-guard 0]
    (cond
      (> path-guard 10000) {:cycle (first todo)}
      (empty? todo) seen
      :else (let [i (peek todo) todo (pop todo)]
              (if (seen i)
                (recur todo seen (inc path-guard))
                (recur (into todo (:extends (get ifaces i))) (conj seen i) (inc path-guard)))))))

(defn- extends-cycle
  "An interface on a cycle of `extends`, or nil."
  [{:keys [ifaces]}]
  (letfn [(walk [i path]
            (cond (some #{i} path) i
                  :else (some #(walk % (conj path i)) (:extends (get ifaces i)))))]
    (some #(walk % []) (keys ifaces))))

;; --- a type-ref's allowed names (E12, wiki/Flow.md § 2.4) ----------------------------

(defn- type-refs
  "The names a type-ref declaration `d` allows in context `c`: every type
   and interface of the profile (as `:kinds` says, both when unstated) that
   is the interface `:implements` or implements it at any depth (every one
   when unstated), qualified names, sorted. An `implements` naming no
   interface allows nothing (the model check names it)."
  [c {:keys [implements kinds]}]
  (let [kinds (set (or (seq kinds) ["type" "interface"]))
        i (when (string? implements) (some #(when (= implements (key-name %)) %) (keys (:ifaces c))))
        ok? (fn [ids] (or (nil? implements)
                          (and i (let [r (interfaces-of c ids)] (and (set? r) (contains? r i))))))]
    (vec (sort (concat (when (kinds "type") (for [[id t] (:types c) :when (ok? (:implements t))] (key-name id)))
                       (when (kinds "interface") (for [id (keys (:ifaces c)) :when (ok? [id])] (key-name id))))))))

;; --- a value: its value type chain down to a base ------------------------------------

(defn- chain
  "[value-type-ids… base] from `v` (a base or a value type id), or {:error …}."
  [{:keys [vts]} v]
  (loop [v v out []]
    (cond
      (base-types v) (conj out v)
      (some #{v} out) {:error :value-type-cycle :detail v}
      (contains? vts v) (recur (:value (get vts v)) (conj out v))
      :else {:error :unknown-value :detail v})))

(defn- narrow
  "Two declarations of one field applied together: required if either is,
   nullable only if every one that says so allows it, the enum's
   intersection, the higher min, the lower max, every pattern, distinct if
   either; nested items, values and fields alike. A key neither states
   stays unstated. Bases must agree (the model check says why when not)."
  [a b]
  (let [both (fn [k f] (let [x (get a k) y (get b k)] (cond (nil? x) y (nil? y) x :else (f x y))))
        has? (fn [k] (or (contains? a k) (contains? b k)))]
    (cond-> (merge a b)
      (has? :required) (assoc :required (boolean (or (:required a) (:required b))))
      (has? :nullable) (assoc :nullable (boolean (if (and (contains? a :nullable) (contains? b :nullable))
                                                    (and (:nullable a) (:nullable b))
                                                    (if (contains? a :nullable) (:nullable a) (:nullable b)))))
      (has? :enum) (assoc :enum (both :enum (fn [x y] (vec (filter (set y) x)))))
      (has? :min) (assoc :min (both :min max))
      (has? :max) (assoc :max (both :max min))
      (has? :patterns) (assoc :patterns (vec (distinct (concat (:patterns a) (:patterns b)))))
      (or (:distinct a) (:distinct b)) (assoc :distinct true)
      ;; personal once is personal everywhere below (a narrowing never lets a value into the log);
      ;; the writer and the retention are the introducing declaration's (E8, E14)
      (or (:personal a) (:personal b)) (assoc :personal true)
      (has? :written-by) (assoc :written-by (both :written-by (fn [x _] x)))
      (has? :retention) (assoc :retention (both :retention (fn [x _] x)))
      ;; the narrower's labels over the inherited ones, value by value
      (has? :labels) (assoc :labels (merge (:labels a) (:labels b)))
      (has? :items) (assoc :items (both :items narrow))
      (has? :values) (assoc :values (both :values narrow))
      (has? :fields) (assoc :fields (merge-with narrow (:fields a) (:fields b))))))

(defn- expand
  "A declaration with its value resolved: :base, :chain (the value types it
   is, most specific first), the value types' limits applied under its own,
   one :patterns list; nested items, values and fields expanded too —
   whether or not it names a value (a narrowing may omit it). An unknown or
   cyclic value: {:error …} in its place."
  [c d]
  (let [own (cond-> (dissoc d :value :pattern) (:pattern d) (assoc :patterns [(:pattern d)]))
        own (cond-> own
              (:items own) (update :items #(expand c %))
              (:values own) (update :values #(expand c %))
              (:fields own) (update :fields (fn [fs] (into {} (for [[n x] fs] [n (expand c x)])))))]
    (if-not (:value d)
      own
      (let [ch (chain c (:value d))]
        (if (:error ch)
          ch
          (let [from-vts (reduce (fn [acc id] (narrow acc (expand c (dissoc (get (:vts c) id) :value)))) {} (reverse (butlast ch)))]
            (assoc (narrow from-vts own) :base (last ch) :chain (vec (butlast ch)))))))))

(defn- first-error [d]
  (or (when (:error d) d)
      (some first-error (keep d [:items :values]))
      (some first-error (vals (:fields d)))))

;; --- the calculation: a holder's fields with their origin ------------------------------

(defn- holder [c id] (or (get (:types c) id) (get (:ifaces c) id)))

(defn- loosening
  "Why declaration `d` (as its holder wrote it, expanded) would loosen or
   retype `inherited` (expanded): [kind path] — `path` \"\" or the nested
   place, «.items», «.fields-name» … — or nil. Nested declarations alike:
   a nested field the inherited record does not declare is :adds-field (the
   record is closed: a node of the type would break the interface), and
   null stays refused where the inherited nested field says nothing (its
   default)."
  ([d inherited] (loosening d inherited true))
  ([d inherited top?]
   (or (some-> (cond
                 (and (:base d) (:base inherited) (not= (:base d) (:base inherited))) :retypes
                 (and (:base d) (seq (:chain inherited)) (not (some #{(first (:chain inherited))} (:chain d)))) :retypes
                 (and (false? (:required d)) (:required inherited)) :loosens-required
                 ;; top level: fields-of states false; nested: unstated is false
                 (and (true? (:nullable d)) (if top? (false? (:nullable inherited)) (not (:nullable inherited)))) :loosens-nullable
                 (and (:enum d) (:enum inherited) (not (set/subset? (set (:enum d)) (set (:enum inherited))))) :widens-enum
                 (and (:min d) (:min inherited) (< (:min d) (:min inherited))) :lowers-min
                 (and (:max d) (:max inherited) (> (:max d) (:max inherited))) :raises-max)
               (vector ""))
       (some (fn [k] (when (and (map? (get d k)) (map? (get inherited k)))
                       (when-let [[why at] (loosening (get d k) (get inherited k) false)] [why (str "." (name k) at)])))
             [:items :values])
       (when (map? (:fields d))
         (some (fn [[n x]]
                 (cond (and (map? (:fields inherited)) (not (contains? (:fields inherited) n))) [:adds-field (str "." n)]
                       (and (map? x) (map? (get-in inherited [:fields n])))
                       (when-let [[why at] (loosening x (get-in inherited [:fields n]) false)] [why (str "." n at)])))
               (sort-by key (:fields d)))))))

(defn- vt-loosenings
  "Where declaration `d` (as written) loosens the value type it names — a
   limit the value type already holds tighter, which its expansion would
   drop silently (a max of 200 on a percent of max 100): [[kind path]];
   nested declarations alike. A declaration over a value type narrows it."
  [c d]
  (concat
   (when (and (string? (:value d)) (not (base-types (:value d))) (not (:error (chain c (:value d)))))
     (some-> (loosening (expand c (dissoc d :value)) (expand c {:value (:value d)})) vector))
   (mapcat (fn [k] (when (map? (get d k)) (for [[why at] (vt-loosenings c (get d k))] [why (str "." (name k) at)]))) [:items :values])
   (when (map? (:fields d))
     (mapcat (fn [[n x]] (when (map? x) (for [[why at] (vt-loosenings c x)] [why (str "." n at)]))) (sort-by key (:fields d))))))

(defn- contradiction
  "Why an effective declaration accepts no value, or nil."
  [d]
  (cond
    (and (:enum d) (empty? (:enum d))) :empty-enum
    (and (:min d) (:max d) (> (:min d) (:max d))) :min-above-max
    (and (:enum d) (:base d) (#{"text" "integer" "number" "boolean"} (:base d))
         (not-every? (fn [v] (case (:base d)
                               "text" (and (string? v) (every? #(re-find (compile-pattern %) v) (:patterns d))
                                           (or (nil? (:min d)) (>= (text-length v) (:min d))) (or (nil? (:max d)) (<= (text-length v) (:max d))))
                               ("integer" "number") (and (number? v) (or (nil? (:min d)) (>= v (:min d))) (or (nil? (:max d)) (<= v (:max d))))
                               "boolean" (boolean? v)))
                     (:enum d)))
    :enum-breaks-a-limit))

(declare fields-of)

(defn- inherited-fields
  "The fields a holder inherits: its interfaces' (each counted once, a field
   reached on two paths narrowed by both)."
  [c ids memo]
  (let [join (fn [x y] {:decl (narrow (:decl x) (:decl y))
                        :origin (vec (distinct (concat (:origin x) (:origin y))))})]
    (reduce (fn [acc i] (merge-with join acc (fields-of c i memo))) {} ids)))

(defn fields-of
  "Holder `id`'s (a type's or an interface's) effective fields: {name {:decl
   expanded :origin [holders]}} — its interfaces' fields narrowed by its own
   declarations. Assumes a sound model (`problems` first)."
  ([c id] (fields-of c id (atom {})))
  ([c id memo]
   (or (get @memo id)
       (let [h (holder c id)
             up (inherited-fields c (concat (:implements h) (:extends h)) memo)
             mine (into {} (for [[n d] (:fields h)]
                             (let [e (expand c d)]
                               [n (if-let [i (get up n)]
                                    {:decl (narrow (:decl i) e) :origin (conj (:origin i) id)}
                                    {:decl (merge {:required false :nullable false} e) :origin [id]})])))
             r (merge up mine)]
         (swap! memo assoc id r)
         r))))

;; --- the model check -----------------------------------------------------------------

(def ^:private pattern-max 200)

(def pattern-text-max
  "The longest text a pattern is ever run on: longer is refused unmatched.
   With the quantifier limits below this bounds a check's time."
  4096)

(defn- parse-long* [s] #?(:clj (Long/parseLong s) :cljs (js/parseInt s 10)))

(defn- quantifiers
  "The variable quantifiers of pattern `p` — :unbounded (*, +, {n,}, or a
   range wider than 10) or :bounded (?, a narrow range) — read outside
   character classes and escapes."
  [p]
  (loop [cs (seq p) in-class? false out []]
    (if-let [c (first cs)]
      (cond
        (= c \\) (recur (nnext cs) in-class? out)
        in-class? (recur (next cs) (not= c \]) out)
        (= c \[) (recur (next cs) true out)
        (#{\* \+} c) (recur (next cs) false (conj out :unbounded))
        (= c \?) (recur (next cs) false (conj out :bounded))
        (= c \{) (let [body (apply str (take-while #(not= % \}) (next cs)))
                       [_ lo comma hi] (re-matches #"(\d+)(,?)(\d*)" body)
                       rest (drop (inc (count body)) (next cs))
                       kind (cond (nil? lo) nil
                                  (= "" comma) nil
                                  (= "" hi) :unbounded
                                  (> (- (parse-long* hi) (parse-long* lo)) 10) :unbounded
                                  :else :bounded)]
                   (recur rest false (cond-> out kind (conj kind))))
        :else (recur (next cs) false out))
      out)))

(defn pattern-problem
  "Why `p` is outside the pattern subset — characters, classes, escapes
   (\\d \\w \\s and escaped punctuation), anchors, quantifiers, alternation;
   no groups, backreferences or lookaround; at most 3 variable quantifiers,
   at most 2 of them unbounded (a pattern of many backtracks: «a*a*a*…c»
   took 18 s on 28 characters, holding the graph's write lock) — or nil."
  [p]
  (let [qs (when (string? p) (quantifiers p))]
    (cond
      (not (string? p)) "a pattern is text"
      (> (count p) pattern-max) (str "a pattern is at most " pattern-max " characters")
      (re-find #"[()]" p) "a pattern has no groups: ( and ) are not allowed"
      (re-find #"\\[1-9bBpPkQE]" p) "a pattern uses no backreferences, \\b, \\p or quoting"
      (> (count qs) 3) "a pattern has at most 3 variable quantifiers (* + ? {n,m})"
      (> (count (filter #{:unbounded} qs)) 2) "a pattern has at most 2 unbounded quantifiers (* + {n,} or a wide {n,m})"
      :else (try (compile-pattern p) nil (catch #?(:clj Exception :cljs :default) _ "a pattern that does not compile")))))

(def ^:private value-checks
  "What each declaration key's value must be."
  {:value [string? "a base or a value type's id"]
   :required [boolean? "true or false"]
   :nullable [boolean? "true or false"]
   :distinct [boolean? "true or false"]
   :enum [#(and (sequential? %) (seq %) (every? (some-fn string? number? boolean?) %)) "a non-empty list of texts, numbers or true/false"]
   :pattern [string? "text"]
   :min [number? "a number"]
   :max [number? "a number"]
   :items [map? "a value or a declaration"]
   :values [map? "a value or a declaration"]
   :fields [map? "an object of field declarations"]
   ;; a shipped one per language, like labels: {"ru" … "en" … "de" …}
   :description [#(or (string? %) (and (map? %) (seq %) (every? string? (vals %)))) "a text, or an object of language → text"]
   ;; a type-ref's constraints (E12): the interface named types implement, the kinds named
   :implements [string? "an interface's name"]
   :kinds [#(and (sequential? %) (seq %) (every? #{"type" "interface"} %)) "a non-empty list of type, interface"]
   ;; how the field is found (2026-12-20): by its words, by its meaning (it is embedded too), or not
   :search [#{"words" "meaning" "none"} "words, meaning or none"]
   ;; a value a reader is shown as a model (a form's placeholder, «for example»)
   :example [#(or (string? %) (number? %)) "a text or a number"]
   ;; E8: only this client (an API or MCP client's name) sets or changes the field
   :written-by [#(and (string? %) (not (str/blank? %))) "a client's name"]
   ;; E14: the value is kept in the vault, a reference in the graph; how long it is kept
   :personal [boolean? "true or false"]
   :upload [boolean? "true or false"]
   :retention [#(and (string? %) (or (= "erasable" %) (boolean (re-matches #"P(?=\d)(\d+Y)?(\d+M)?(\d+D)?" %))))
               "erasable, or how long it is kept: P10Y, P6M, P30D"]
   :labels [#(and (map? %) (every? (fn [l] (or (string? l) (and (map? l) (seq l) (every? string? (vals l))))) (vals %)))
            "an object of value → label, a label a text or an object of language → text"]})

(declare iso-date-time)

(defn- written-base
  "The base declaration `d` names as written (through its value types), or
   nil — a narrowing names none, an unknown or cyclic value is named apart."
  [c d]
  (when (string? (:value d)) (let [ch (chain c (:value d))] (when-not (:error ch) (last ch)))))

(defn- example-misfit?
  "Does `ex` break declaration `d` as written — its base `base` (nil when it
   names none), its own limits, pattern and allowed values?"
  [d base ex]
  (let [lo (when (number? (:min d)) (:min d)) hi (when (number? (:max d)) (:max d))
        size (case base ("integer" "number") ex "text" (text-length ex) nil)
        pat (when (and (string? (:pattern d)) (nil? (pattern-problem (:pattern d)))) (:pattern d))]
    (boolean
     (or (case base
           "integer" (not (and (number? ex) (== ex (#?(:clj Math/floor :cljs js/Math.floor) ex))))
           "number" (not (number? ex))
           ("text" "date-time") (not (string? ex))
           ("boolean" "list" "map") true
           false)
         (and (= "date-time" base) (string? ex) (not (re-find iso-date-time ex)))
         (and (number? size) lo (< size lo))
         (and (number? size) hi (> size hi))
         (and pat (string? ex) (not (re-find (compile-pattern pat) ex)))
         (and (sequential? (:enum d)) (seq (:enum d)) (not (some #(= % ex) (:enum d))))))))

(defn written-problems
  "What declaration `d` breaks of itself, as written — whatever else the
   ontology says (Denis 2026-12-04: a max of 50 under a min of 90 was kept
   silently): min above max (a text's length, a list's items, a number's
   value), an example its own declaration refuses, a label for a value its
   own enum does not have. Malformed values are named apart (`value-checks`)."
  [d base where]
  (concat
   (when (and (number? (:min d)) (number? (:max d)) (> (:min d) (:max d)))
     [{:error :crossed-limits :detail [where (:min d) (:max d)]}])
   (when (and (or (string? (:example d)) (number? (:example d))) (example-misfit? d base (:example d)))
     [{:error :example-misfit :detail [where (:example d)]}])
   (when (and (map? (:labels d)) (sequential? (:enum d)) (seq (:enum d)))
     (for [x (sort (keys (:labels d))) :when (not (some #(= x (str %)) (:enum d)))]
       {:error :label-without-value :detail [where x]}))))

(defn- decl-problems
  "Problems in one declaration as written: unknown keys, a pattern outside
   the subset, a value or base unknown or cyclic, what it breaks of itself
   (`written-problems`; `base` when its value is held apart, a value type's)."
  [c d where & [base]]
  (concat
   (written-problems d (or base (written-base c d)) where)
   (for [k (keys d) :when (not (decl-keys k))] {:error :unknown-declaration-key :detail [where (name k)]})
   ;; a declaration's values have their types: "min": "5" made the check throw,
   ;; "required": "no" read as true
   (for [[k v] d :let [[ok? what] (value-checks k)] :when (and ok? (some? v) (not (ok? v)))]
     {:error :bad-declaration :detail [where (name k) (str "should be " what)]})
   (when-let [why (and (string? (:pattern d)) (pattern-problem (:pattern d)))] [{:error :bad-pattern :detail [where why]}])
   (when (string? (:value d)) (let [ch (chain c (:value d))] (when (:error ch) [(assoc ch :detail [where (:detail ch)])])))
   ;; a type-ref's `implements` names an interface of the ontology
   (when (and (string? (:implements d)) (not (some #(= (:implements d) (key-name %)) (keys (:ifaces c)))))
     [{:error :type-ref-not-interface :detail [where (:implements d)]}])
   (mapcat (fn [k] (when-let [x (get d k)] (when (map? x) (decl-problems c x (str where "." (name k)))))) [:items :values])
   (when (map? (:fields d)) (mapcat (fn [[n x]] (if (map? x) (decl-problems c x (str where "." n)) [{:error :bad-declaration :detail [(str where "." n) "a declaration is an object"]}])) (:fields d)))))

(defn declaration-problems
  "Declaration `d` (string keys, as an ontology graph stores it) judged as
   written, in profile `p` (its value types): what `problems` reports of it
   as `where` — unknown keys, wrong values, an unsafe pattern, an unknown
   value, what it breaks of itself. The field editor shows them under the
   field while it is edited."
  [p d where]
  (if (map? d)
    (vec (decl-problems (ctx p) (->decl d) where))
    [{:error :bad-declaration :detail [where "a declaration is an object"]}]))

(defn- relation-fields
  "Relation `rid`'s fields: {name {:decl expanded :origin [rid]}} — declared
   there, nothing inherited."
  [c rid]
  (into {} (for [[n d] (:fields (get (:rels c) rid)) :when (map? d)]
             [n {:decl (merge {:required false :nullable false} (expand c d)) :origin [rid]}])))

(defn- label-problems
  "A label declaration `d` (as written) gives for a value its effective
   declaration `e` does not allow; nested items, values and fields alike."
  [d e where]
  (concat
   (when (map? (:labels d))
     (for [x (sort (keys (:labels d))) :when (not (some #(= x (str %)) (:enum e)))]
       {:error :label-not-in-enum :detail [where x]}))
   (mapcat (fn [k] (when (and (map? (get d k)) (map? (get e k))) (label-problems (get d k) (get e k) (str where "." (name k))))) [:items :values])
   (when (map? (:fields d))
     (mapcat (fn [[n x]] (when (and (map? x) (map? (get-in e [:fields n]))) (label-problems x (get-in e [:fields n]) (str where "." n)))) (:fields d)))))

(defn- count? [x] (and (integer? x) (>= x 0)))

(defn- rule-problem
  "Why a link rule {:from :to :min :max} cannot hold, or nil."
  [{:keys [min max] :as r}]
  (cond
    (not (and (:from r) (:to r))) "a rule joins a from type and a to type"
    (and (nil? min) (nil? max)) "a rule gives min, max or both"
    (and (some? min) (not (count? min))) "min is a whole number, 0 or more"
    (and (some? max) (not (count? max))) "max is a whole number, 0 or more"
    (and min max (> min max)) "min above max"))

(def wizard-page-keys "What a wizard's page says (loretile.wizard)." #{"name" "label" "fields" "relations" "show-if"})

(defn wizard-shape-problem
  "Why declaration `w` — a type's `wizard` — is no list of pages, or nil:
   each page {\"name\" (its own, unique) \"label\"? \"fields\"? [name]
   \"relations\"? [name] \"show-if\"? a filter's text}, at most 20."
  [w]
  (let [strs? #(or (nil? %) (and (sequential? %) (every? string? %)))]
    (cond (not (and (sequential? w) (seq w) (every? map? w))) "a wizard is a list of pages, each an object"
          (< 20 (count w)) "a wizard has at most 20 pages"
          :else (or (some (fn [pg] (cond (seq (remove wizard-page-keys (map key-name (keys pg))))
                                         (str "a page has " (str/join ", " (sort wizard-page-keys)))
                                         (not (and (string? (get pg "name")) (not (str/blank? (get pg "name"))))) "every page has a name"
                                         (not (let [l (get pg "label")] (or (nil? l) (string? l) (and (map? l) (seq l) (every? string? (vals l)))))) "a page's label is text, or an object of language → text"
                                         (not (and (strs? (get pg "fields")) (strs? (get pg "relations")))) "a page's fields and relations are lists of names"
                                         (not (or (nil? (get pg "show-if")) (string? (get pg "show-if")))) "a page's show-if is a filter's text"))
                    w)
                (when (not= (count w) (count (distinct (map #(get % "name") w)))) "two pages have one name")))))

(defn staged-problems
  "The model check in its three STAGES — :shape (what the declarations name
   exists, no cycle), :model (who owns each field, narrowing only), :effect
   (each field's calculated declaration holds) — each run only when the one
   before passes: [stage problems] of the first that fails, or nil. An
   include compares before and after (loretile.fold, the include check): an
   earlier stage's problems hide a later one's."
  [p]
  (let [c (ctx p)
        types (:types c) ifaces (:ifaces c)
        all-ids (set (concat (keys types) (keys ifaces)))
        shape (concat
               (for [[t h] types i (:implements h) :when (not (contains? ifaces i))]
                 {:error :implements-no-interface :detail [(key-name t) (key-name i)]})
               (for [[i h] ifaces x (:extends h) :when (not (contains? ifaces x))]
                 {:error :extends-no-interface :detail [(key-name i) (key-name x)]})
               (when-let [i (extends-cycle c)] [{:error :extends-cycle :detail [(key-name i)]}])
               (for [[id vd] (:vts c) :let [ch (chain c (:value vd))] :when (:error ch)]
                 (assoc ch :detail [id (:detail ch)]))
               (for [[id vd] (:vts c) pr (decl-problems c (dissoc vd :value) id (written-base c vd))] pr)
               ;; `upload` says what a VALUE TYPE's values are: a field names such a value type, never declares it
               (for [hid (concat all-ids (keys (:rels c)))
                     [n d] (:fields (or (holder c hid) (get (:rels c) hid))) :when (and (map? d) (contains? d :upload))]
                 {:error :upload-on-field :detail [(str (key-name hid) "." n)]})
               (for [hid all-ids [n d] (:fields (holder c hid))
                     pr (if (map? d)
                          (decl-problems c d (str (key-name hid) "." n))
                          [{:error :bad-declaration :detail [(str (key-name hid) "." n) "a declaration is an object"]}])]
                 pr)
               (for [[rid r] (:rels c) [n d] (:fields r)
                     pr (if (map? d)
                          (decl-problems c d (str (key-name rid) "." n))
                          [{:error :bad-declaration :detail [(str (key-name rid) "." n) "a declaration is an object"]}])]
                 pr)
               ;; a relation's `written-by` names the client that writes its links
               (for [[rid r] (:rels c) :when (contains? r :written-by)
                     :let [w (:written-by r)] :when (not (and (string? w) (not (str/blank? w))))]
                 {:error :bad-declaration :detail [(key-name rid) "written-by names a client"]})
               ;; a wizard's shape (loretile.wizard judges what it names)
               (for [[t h] types :when (contains? h :wizard) :let [why (wizard-shape-problem (:wizard h))] :when why]
                 {:error :bad-wizard :detail [(key-name t) why]})
               (for [[rid r] (:rels c) {:keys [from to] :as rule} (:rules r)
                     :let [why (rule-problem rule)] :when why]
                 {:error :bad-link-rule :detail [(key-name rid) (some-> from key-name) (some-> to key-name) why]})
               ;; `owns` says yes or no; a symmetric relation has no owner end
               (for [[rid r] (:rels c) :when (contains? r :owns?)
                     :let [o (:owns? r)
                           why (cond (not (boolean? o)) "owns is true or false"
                                     (and o (:symmetric? r)) "a symmetric relation owns nothing: neither end is the owner")]
                     :when why]
                 {:error :bad-owns :detail [(key-name rid) why]}))]
    (if (seq shape)
      [:shape (vec shape)]
      (let [memo (atom {})
            ;; who introduces each name, and is every other declaration a narrowing?
            inherited (fn [hid] (inherited-fields c (concat (:implements (holder c hid)) (:extends (holder c hid))) memo))
            intros (for [hid all-ids [n d] (:fields (holder c hid)) :when (not (contains? (inherited hid) n))] [n hid d])
            by-name (group-by first intros)
            model (concat
                   (for [[n xs] by-name :when (< 1 (count xs))]
                     {:error :two-owners :detail [n (vec (sort (map (comp key-name second) xs)))]})
                   (for [[n hid d] intros :when (not (:value d))]
                     {:error :narrows-nothing :detail [(key-name hid) n]})
                   (for [hid all-ids [n d] (:fields (holder c hid))
                         :let [up (get (inherited hid) n)] :when up
                         :let [[why at] (loosening (expand c d) (:decl up))] :when why]
                     {:error why :detail [(key-name hid) (str n at)]})
                   ;; a declaration over a value type narrows it: never a looser limit
                   (for [hid (concat all-ids (keys (:rels c)))
                         [n d] (:fields (or (holder c hid) (get (:rels c) hid))) :when (map? d)
                         [why at] (vt-loosenings c d)]
                     {:error why :detail [(key-name hid) (str n at)]})
                   (for [[id vd] (:vts c) [why at] (vt-loosenings c vd)]
                     {:error why :detail (cond-> [id] (seq at) (conj (subs at 1)))})
                   ;; a relation's field is declared there, once: it names its value
                   (for [[rid r] (:rels c) [n d] (:fields r) :when (not (:value d))]
                     {:error :narrows-nothing :detail [(key-name rid) n]}))]
        (if (seq model)
          [:model (vec model)]
          (let [eff (concat
                     (for [hid (concat all-ids (keys (:rels c)))
                           [n {:keys [decl]}] (if (contains? (:rels c) hid) (relation-fields c hid) (fields-of c hid memo))
                           :let [why (or (some-> (first-error decl) :error) (contradiction decl))] :when why]
                       {:error why :detail [(key-name hid) n]})
                     (for [[t h] types :let [idf (:identity h)] :when idf
                           :let [f (get (fields-of c t memo) idf)]
                           :when (not (and f (:required (:decl f)) (not (:nullable (:decl f)))))]
                       {:error :bad-identity :detail [(key-name t) idf]})
                     ;; a label names a value the field allows (after its narrowing)
                     (for [[id vd] (:vts c) pr (label-problems vd (expand c vd) (key-name id))] pr)
                     (for [hid all-ids [n d] (:fields (holder c hid)) :when (map? d)
                           pr (label-problems d (get-in (fields-of c hid memo) [n :decl]) (str (key-name hid) "." n))] pr)
                     (for [[rid r] (:rels c) [n d] (:fields r) :when (map? d)
                           pr (label-problems d (get-in (relation-fields c rid) [n :decl]) (str (key-name rid) "." n))] pr))]
            (when (seq eff) [:effect (vec eff)])))))))

(defn problems
  "The model check: every problem of profile `p`'s declarations, each
   {:error kind :detail [holder field …]}, or nil when it calculates."
  [p]
  (second (staged-problems p)))

;; --- draft and whole (Denis 2026-12-01: «the draft/whole split») -------------------
;; An ontology is WRITTEN in its graph one change at a time: an interface comes
;; after the type that narrows its field, a value type after the field naming
;; it. So the ontology graph refuses only what can never become right as
;; written; the rest is reported (check-model) and enforced where a data graph
;; takes a copy — a whole model.

(def draft-kinds
  "Model problems the ontology graph refuses at once: malformed as written."
  #{:bad-declaration :unknown-declaration-key :bad-pattern :value-type-cycle
    :extends-cycle :implements-no-interface :extends-no-interface :bad-link-rule :bad-owns
    :crossed-limits :example-misfit :label-without-value :upload-on-field :bad-wizard})

(defn draft-problems
  "The problems of profile `p` an ontology graph refuses while it is written
   (`draft-kinds`), or nil. `problems` — all of them — guards a copy."
  [p]
  (not-empty (filterv (comp draft-kinds :error) (problems p))))

;; --- compiling a type's schema --------------------------------------------------------

(def iso-date-time-source
  "A date-time's shape, as JSON Schema's pattern says it."
  "^\\d{4}-\\d{2}-\\d{2}(T\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?(Z|[+-]\\d{2}:\\d{2})?)?$")

(def iso-date-time (compile-pattern iso-date-time-source))

(defn vault-ref?
  "Is `v` a vault REFERENCE — {\"vault\" id} — the value a personal field
   holds in the graph (wiki/Flow.md § 2.5, E14)?"
  [v]
  (and (map? v) (= 1 (count v)) (string? (get v "vault"))))

(def ^:private vault-ref-schema
  [:fn {:error/message "a personal value is kept in the vault" :rule "personal"} vault-ref?])

(defn- ->malli
  "One expanded declaration → a Malli form, built by Loretile (no form from
   data); `c` the profile's context (a type-ref's allowed names)."
  [c d]
  (let [lim (fn [base] (cond-> base (:min d) (conj [:>= (:min d)]) (:max d) (conj [:<= (:max d)])))
        s (case (:base d)
            "text" (let [chars (fn [n] (str n " character" (when (not= 1 n) "s")))
                         ;; a length in code points (`text-length`), as JSON Schema counts it
                         len (fn [rule n ok?] [:fn {:error/message (str "should be at " (if (= "min" rule) "least " "most ") (chars n)) :rule rule :limit n}
                                               (fn [v] (or (not (string? v)) (ok? (text-length v) n)))])
                         mx (if (seq (:patterns d)) (min (or (:max d) pattern-text-max) pattern-text-max) (:max d))]
                     (into [:and :string]
                           (concat (when (:min d) [(len "min" (:min d) >=)])
                                   (when mx [(len "max" mx <=)])
                                   ;; a pattern never runs on more than pattern-text-max characters
                                   (for [p (:patterns d) :let [re (compile-pattern p)]]
                                     [:fn {:error/message (str "should match " p) :rule "pattern" :limit p}
                                      (fn [v] (or (not (string? v)) (and (<= (text-length v) pattern-text-max) (boolean (re-find re v)))))]))))
            "integer" (lim [:and :int])
            "number" (lim [:and number?])
            "boolean" :boolean
            "date-time" [:and :string [:re iso-date-time]]
            "list" (cond-> [:and [:vector (cond-> {} (:min d) (assoc :min (:min d)) (:max d) (assoc :max (:max d)))
                                  (if (:items d) (->malli c (:items d)) :any)]]
                     (:distinct d) (conj [:fn {:error/message "should not repeat a value" :rule "distinct"} #(or (empty? %) (apply distinct? %))]))
            "map" (cond
                    (:fields d) (into [:map {:closed true}]
                                      (for [[n f] (sort-by key (:fields d))]
                                        [n {:optional (not (:required f))} (->malli c f)]))
                    (:values d) [:map-of :string (->malli c (:values d))]
                    :else [:map-of :string :any])
            ;; one of the names the profile allows (`type-refs`), read as text
            "type-ref" (let [ok (type-refs c d) ok? (set ok)]
                         [:and :string [:fn {:error/message (str "should name one of: " (str/join ", " ok)) :rule "type-ref" :limit ok}
                                        (fn [v] (or (not (string? v)) (contains? ok? v)))]])
            :any)
        s (if (:enum d) [:and s (into [:enum] (:enum d))] s)
        ;; a personal value (E14) is stored as its vault reference: the write check takes either —
        ;; the raw value is judged by this schema before the server vaults it, and
        ;; loretile.fold refuses one that reaches the log raw
        s (if (:personal d) [:or vault-ref-schema s] s)]
    (if (:nullable d) [:maybe s] s)))

(defn- fields-schema [c fs lenient?]
  (m/schema (into [:map {:closed true}]
                  (for [[n {:keys [decl]}] (sort-by key fs)]
                    [n {:optional (or lenient? (not (:required decl)))} (->malli c decl)]))))

(defonce ^:private compiled (atom {}))

(defn- validator
  "Type `type-id`'s compiled schema under profile `p` (lenient: no field
   required — a proposal's), cached per profile and type; `[:relation id]`
   for a relation's edges."
  [p type-id lenient?]
  ;; the profile itself in the key, not its hash: two copies colliding on a
  ;; hash must never share a schema
  (let [k [p type-id lenient?]]
    (or (get @compiled k)
        (let [c (ctx p)
              s (fields-schema c (if (vector? type-id) (relation-fields c (second type-id)) (fields-of c type-id)) lenient?)]
          (swap! compiled #(assoc (if (> (count %) 512) {} %) k s))
          s))))

(defn- normal
  "JSON numbers as one: 7.0 is 7 (a Double on the JVM, which :int refuses)."
  [v]
  (cond (map? v) (into {} (for [[k x] v] [k (normal x)]))
        (sequential? v) (mapv normal v)
        (and (number? v) (not (integer? v)) #?(:clj (Double/isFinite (double v)) :cljs (js/isFinite v))
             (== v (Math/floor v)) (< (Math/abs (double v)) 9.0E15))
        (long v)
        :else v))

(defn checked?
  "Is a node of `kind` checked under profile `p`: its type declares fields or
   implements an interface (a type that declares nothing stays open)?"
  [p kind]
  (when-let [t (first (filter #(= kind (:id %)) (:node-types p)))]
    (boolean (or (seq (:fields t)) (seq (:implements t))))))

(defn node-problem
  "Why node `n`'s free properties do not fit its type under profile `p` — a
   humanized map {name [why]} — or nil. `lenient?`: a proposal, whose
   required fields wait for its acceptance."
  [p n lenient?]
  (let [kind (:kind n)]
    (when (checked? p kind)
      (let [s (validator p kind lenient?)
            v (normal (or (:properties n) {}))]
        (when-not (m/validate s v)
          (me/humanize (m/explain s v)))))))

(def ^:private kind-of-head
  "The base a schema's head expects (a `kind` problem's :limit)."
  {:int "integer" 'number? "number" :string "text" :boolean "boolean" :vector "list"
   :map "map" :map-of "map" :re "date-time"})

(defn- problem-of
  "One Malli error of a field schema (`->malli` built it) → {:path :rule
   :value :message :limit?}: `rule` a stable code (required, unknown-field,
   kind, min, max, pattern, enum, distinct), read off the schema that
   failed; `limit` what the rule asks — a min's or max's number, a pattern,
   the allowed values, the base a `kind` expects — so the app says it in
   its own words (loretile.fields/why-text)."
  [{:keys [in schema value type] :as err}]
  (let [form (m/form schema)
        [head props] (if (vector? form) [(first form) (when (map? (second form)) (second form))] [form nil])
        n (when (or (and (= :string head) (string? value)) (and (= :vector head) (vector? value))) (count value))
        rule (cond (= type ::m/missing-key) "required"
                   (= type ::m/extra-key) "unknown-field"
                   (= head :enum) "enum"
                   (= head :>=) "min"
                   (= head :<=) "max"
                   (= head :fn) (:rule props)
                   n (if (and (:min props) (< n (:min props))) "min" "max")
                   :else "kind")
        limit (cond (= head :enum) (vec (rest form))
                    (#{:>= :<=} head) (second form)
                    (= head :fn) (:limit props)
                    n (get props (keyword rule))
                    (= rule "kind") (kind-of-head head))]
    (cond-> {:path (vec in) :rule rule
             :message (cond (= rule "required") "a required field, missing"
                            (= rule "unknown-field") "not a field of this type"
                            (= head :re) "should be a date-time: YYYY-MM-DD, optionally THH:MM[:SS] and a zone"
                            :else (me/error-message err))}
      (not= type ::m/missing-key) (assoc :value value)
      (some? limit) (assoc :limit limit))))

(defn- problems-of
  "Why value `v` does not meet field schema `s`: {field [{:rule :value
   :message :path?}]} (`path` inside a nested field), or nil."
  [s v]
  (when-not (m/validate s v)
    (->> (:errors (m/explain s v))
         ;; a nullable field's [:maybe …] reports its «should be nil» branch too
         (remove #(= :nil (let [f (m/form (:schema %))] (if (vector? f) (first f) f))))
         (map problem-of)
         ;; a value of the wrong kind: its limits say nothing more
         (group-by :path)
         (mapcat (fn [[_ ps]] (if-let [k (seq (filter #(= "kind" (:rule %)) ps))] k ps)))
         (group-by #(first (:path %)))
         (map (fn [[f ps]] [f (mapv (fn [x] (let [p (vec (rest (:path x)))] (if (seq p) (assoc x :path p) (dissoc x :path)))) ps)]))
         (into (sorted-map))
         not-empty)))

(defn node-problems
  "`node-problem`, each reason with its rule: {name [{:rule :value :message
   :path?}]} or nil — what POST /api/validate answers."
  [p n lenient?]
  (when (checked? p (:kind n))
    (problems-of (validator p (:kind n) lenient?) (normal (or (:properties n) {})))))

(defn relation-checked?
  "Are edges of relation `rel` checked under profile `p` (it declares fields)?"
  [p rel]
  (boolean (some #(when (= rel (:id %)) (seq (:fields %))) (:relations p))))

(defn edge-problem
  "Why edge `e`'s free properties do not fit its relation's fields under
   profile `p` — {name [why]} — or nil (a relation declaring none is open)."
  [p e]
  (when (relation-checked? p (:type e))
    (let [s (validator p [:relation (:type e)] false)
          v (normal (or (:properties e) {}))]
      (when-not (m/validate s v)
        (me/humanize (m/explain s v))))))

(defn edge-problems
  "`edge-problem`, each reason with its rule (`node-problems`)."
  [p e]
  (when (relation-checked? p (:type e))
    (problems-of (validator p [:relation (:type e)] false) (normal (or (:properties e) {})))))

;; --- JSON Schema: what another system checks a record against ------------------------

(defn- labels-of
  "An expanded declaration's labels for the values it allows (a narrowing
   drops values; their inherited labels go with them)."
  [d]
  (not-empty (select-keys (:labels d) (map str (:enum d)))))

(defn- ->json-schema
  "One expanded declaration → JSON Schema (draft 2020-12), the same rules the
   write check applies: bases, limits, patterns, enums, lists, nested records,
   a type-ref as a string enum of the names it allows."
  [c d]
  (let [s (case (:base d)
            "text" (cond-> {"type" "string"}
                     (:min d) (assoc "minLength" (:min d)) (:max d) (assoc "maxLength" (:max d))
                     (seq (:patterns d)) (assoc "maxLength" (min (or (:max d) pattern-text-max) pattern-text-max))
                     (= 1 (count (:patterns d))) (assoc "pattern" (first (:patterns d)))
                     (< 1 (count (:patterns d))) (assoc "allOf" (mapv #(hash-map "pattern" %) (:patterns d))))
            "integer" (cond-> {"type" "integer"} (:min d) (assoc "minimum" (:min d)) (:max d) (assoc "maximum" (:max d)))
            "number" (cond-> {"type" "number"} (:min d) (assoc "minimum" (:min d)) (:max d) (assoc "maximum" (:max d)))
            "boolean" {"type" "boolean"}
            "date-time" {"type" "string" "pattern" iso-date-time-source}
            "list" (cond-> {"type" "array"}
                     (:items d) (assoc "items" (->json-schema c (:items d)))
                     (:min d) (assoc "minItems" (:min d)) (:max d) (assoc "maxItems" (:max d))
                     (:distinct d) (assoc "uniqueItems" true))
            "map" (cond
                    (:fields d) {"type" "object"
                                 "properties" (into (sorted-map) (for [[n f] (:fields d)] [n (->json-schema c f)]))
                                 "required" (vec (sort (for [[n f] (:fields d) :when (:required f)] n)))
                                 "additionalProperties" false}
                    (:values d) {"type" "object" "additionalProperties" (->json-schema c (:values d))}
                    :else {"type" "object"})
            "type-ref" {"type" "string" "enum" (type-refs c d) "x-type-ref" (cond-> {} (:implements d) (assoc "implements" (:implements d)) (:kinds d) (assoc "kinds" (vec (:kinds d))))}
            {})
        s (cond-> s
            (:enum d) (assoc "enum" (vec (:enum d)))
            (and (:enum d) (seq (labels-of d))) (assoc "x-enum-labels" (labels-of d))
            (seq (profile/text (:description d))) (assoc "description" (profile/text (:description d)))
            (some? (:example d)) (assoc "examples" [(:example d)])
            (seq (:chain d)) (assoc "x-value-type" (first (:chain d)))
            ;; sent raw; the server keeps it in its vault (E14), and who may write it (E8)
            (:personal d) (assoc "x-personal" true)
            (:written-by d) (assoc "x-written-by" (:written-by d)))]
    (if (:nullable d) {"anyOf" [s {"type" "null"}]} s)))

(defn- top-json-schema
  "A node's or an edge's own field → JSON Schema as a write meets it: a null
   at the top REMOVES the property (fold/merge-props), so a required field
   never takes null, `nullable` or not — the write check refuses it as
   missing. Nested fields keep their `nullable`: a null there is stored. (An
   optional field's null — a removal — stays refused unless it is nullable:
   a record has no use for it; the patch document's `$defs/node` takes it.)"
  [c d]
  (->json-schema c (cond-> d (:required d) (assoc :nullable false))))

(defn json-schema
  "Type `type-id`'s schema for a node's `properties` under profile `p`, as
   JSON Schema (draft 2020-12) — what another system checks a record against
   before it sends it: the fields calculated from the type and its
   interfaces, closed; a type that declares nothing is open ({\"type\":
   \"object\"}). nil for an unknown type."
  [p type-id]
  (when-let [t (first (filter #(= type-id (:id %)) (:node-types p)))]
    (merge {"$schema" "https://json-schema.org/draft/2020-12/schema"
            "title" (:label t)}
           (when (seq (:description t)) {"description" (:description t)})
           (if-not (checked? p type-id)
             {"type" "object"}
             (let [c (ctx p) fs (fields-of c type-id)]
               {"type" "object"
                "properties" (into (sorted-map) (for [[n {:keys [decl]}] fs] [n (top-json-schema c decl)]))
                "required" (vec (sort (for [[n {:keys [decl]}] fs :when (:required decl)] n)))
                "additionalProperties" false})))))

;; --- what a reader sees -------------------------------------------------------------

(defn- describe-decl
  "One expanded declaration as a reader sees it (`describe`'s field without
   its origin); a list's item (:item), a map's values (:entry) and a
   record's nested fields (:nested {name field}) described alike — what the
   app's JSON tree checks a new item or key against."
  [c n decl]
  (let [vt (get (:vt-words c) (first (:chain decl)))]
    (cond-> {:name n :value (or (first (:chain decl)) (:base decl)) :base (:base decl)
             :required (boolean (:required decl)) :nullable (boolean (:nullable decl))}
      ;; its value type in words: its title, what it is
      (:label vt) (assoc :value-label (:label vt))
      (:description vt) (assoc :value-description (:description vt))
      (some? (:example decl)) (assoc :example (:example decl))
      ;; its example is its value type's, not its own (a money type's 25000 on every amount):
      ;; a form does not show a number so given as each such field's placeholder
      (and (some? (:example decl)) (some #(= (:example decl) (:example (get (:vts c) %))) (:chain decl))) (assoc :value-example true)
      (:enum decl) (assoc :enum (:enum decl))
      (:min decl) (assoc :min (:min decl))
      (:max decl) (assoc :max (:max decl))
      (seq (:patterns decl)) (assoc :patterns (:patterns decl))
      ;; a shipped declaration's description may be {language text}: the reader's
      (seq (profile/text (:description decl))) (assoc :description (profile/text (:description decl)))
      ;; …and every language's, for a reader the describer does not know (a task card the server describes)
      (map? (:description decl)) (assoc :descriptions (:description decl))
      (:search decl) (assoc :search (:search decl))
      (:personal decl) (assoc :personal true)
      (:retention decl) (assoc :retention (:retention decl))
      (:written-by decl) (assoc :written-by (:written-by decl))
      ;; its value type declares `upload`: a form takes a file, the add-on's edge answers its reference
      (:upload decl) (assoc :upload true)
      (labels-of decl) (assoc :labels (labels-of decl))
      (:items decl) (assoc :items (:base (:items decl)))
      (:enum (:items decl)) (assoc :item-enum (:enum (:items decl)))
      (labels-of (:items decl)) (assoc :item-labels (labels-of (:items decl)))
      (:distinct decl) (assoc :distinct true)
      ;; a type-ref: the names it allows (a form's choice), and why
      (= "type-ref" (:base decl)) (assoc :type-refs (type-refs c decl))
      (:implements decl) (assoc :implements (:implements decl))
      (:kinds decl) (assoc :kinds (vec (:kinds decl)))
      (= "type-ref" (:base (:items decl))) (assoc :item-type-refs (type-refs c (:items decl)))
      (map? (:items decl)) (assoc :item (describe-decl c "" (:items decl)))
      (map? (:values decl)) (assoc :entry (describe-decl c "" (:values decl)))
      (map? (:fields decl)) (assoc :nested (into {} (for [[k d] (:fields decl) :when (map? d)] [k (describe-decl c k d)]))))))

(defn- describe-fields [c fs]
  (vec (for [[n {:keys [decl origin]}] (sort-by key fs)]
         (assoc (describe-decl c n decl) :origin (mapv key-name origin)))))

(defn describe-relation
  "Relation `rid`'s edge fields (as `describe`'s) and its link rules."
  [p rid]
  (let [c (ctx p)]
    (cond-> {:fields (describe-fields c (relation-fields c rid))
             :rules (vec (:rules (get (:rels c) rid)))}
      (true? (:owns? (get (:rels c) rid))) (assoc :owns true))))

(defn form-relations
  "What a form for type `type-id` fills beside its fields (wiki/Typed-Ontology.md
   § Owned parts and references): every relation FROM it (or from an interface
   it implements) that is a composition (`:owns? true`) — its PARTS, made in
   the form — or that has a link rule from it — a REFERENCE, picked among the
   graph's nodes. A relation the ontology says nothing more of is the map's
   to link, not the form's, and a relation a client writes (`written-by` —
   an engine's own links, Flow's flow/current …) no person's. Each
   [{:relation :label :owns? :to :min :max}]:
   `:to` the types a part may be or a reference may name (sorted; an
   interface end gives the types implementing it), `:min` / `:max` the
   strictest of its link rules that apply (a node counted against each), nil
   when unbounded. Rules on ends that share no type count apart: `:rules`
   [{:end :to :min :max}] each its own end's links, `:min` / `:max` their
   sums. Owned first, then by label."
  [p type-id]
  (let [c (ctx p)
        kinds-of (fn [t] (let [ifs (interfaces-of c (:implements (get (:types c) t)))]
                           (conj (if (:cycle ifs) #{} ifs) t)))
        mine (kinds-of type-id)
        types-under (fn [end] (set (filter #(contains? (kinds-of %) end) (keys (:types c)))))]
    (when (contains? (:types c) type-id)
      (->> (for [[rid r] (:rels c)
                 :let [owns? (true? (:owns? r))
                       rules (filter #(contains? mine (:from %)) (:rules r))
                       ends (if (seq rules) (map :to rules) (when (and owns? (some mine (:from r))) (:to r)))]
                 :when (and (seq ends) (or owns? (seq rules)) (nil? (:written-by r)))
                 :let [sets (map types-under ends)
                       both (reduce set/intersection sets)
                       to (if (seq both) both (reduce set/union sets))
                       ;; rules on DIFFERENT ends (Step uses Channel ≤ 1, Step uses Mapping ≤ 1)
                       ;; each count their own end's links — together a node may hold both
                       apart (when (and (empty? both) (< 1 (count rules)))
                               (vec (for [{:keys [min max] :as rule} rules :let [ts (types-under (:to rule))] :when (seq ts)]
                                      (cond-> {:end (:to rule) :to (vec (sort-by key-name ts))} min (assoc :min min) max (assoc :max max)))))
                       mins (keep :min rules) maxs (keep :max rules)]
                 :when (seq to)]
             (cond-> {:relation rid :label (or (profile/shown r :label) (key-name rid)) :owns? owns? :to (vec (sort-by key-name to))}
               apart (assoc :rules apart)
               (and apart (seq mins)) (assoc :min (reduce + mins))
               (and apart (seq maxs) (= (count maxs) (count rules))) (assoc :max (reduce + maxs))
               (and (not apart) (seq mins)) (assoc :min (apply max mins))
               (and (not apart) (seq maxs)) (assoc :max (apply min maxs))))
           (sort-by (juxt (comp not :owns?) :label))
           vec))))

(defn rule-text
  "A link rule in words: «Candidate → Build: exactly 1»."
  [{:keys [from to min max]}]
  (str (key-name from) " → " (key-name to) ": "
       (cond (and min max (= min max)) (str "exactly " min)
             (and min max) (str min " to " max)
             min (str "at least " min)
             :else (str "at most " max))))

(defn relation-json-schema
  "Relation `rid`'s schema for an edge's `properties` (JSON Schema), with its
   link rules as x-rules and a composition as x-owns (wiki/Typed-Ontology.md
   § Owned parts and references); nil for an unknown relation."
  [p rid]
  (when-let [r (get (:rels (ctx p)) rid)]
    (merge {"$schema" "https://json-schema.org/draft/2020-12/schema" "title" (:label r)}
           (when (seq (:description r)) {"description" (:description r)})
           (when (true? (:owns? r)) {"x-owns" true})
           (when (seq (:rules r)) {"x-rules" (vec (for [{:keys [from to min max]} (:rules r)]
                                                     (cond-> {"from" (key-name from) "to" (key-name to)}
                                                       min (assoc "min" min) max (assoc "max" max))))})
           (if-not (relation-checked? p rid)
             {"type" "object"}
             (let [c (ctx p) fs (relation-fields c rid)]
               {"type" "object"
                "properties" (into (sorted-map) (for [[n {:keys [decl]}] fs] [n (top-json-schema c decl)]))
                "required" (vec (sort (for [[n {:keys [decl]}] fs :when (:required decl)] n)))
                "additionalProperties" false})))))

(defn describe
  "Type `type-id`'s fields for a reader (MCP, forms): [{:name :value
   :required :nullable :enum :labels :min :max :patterns :items :item-enum
   :item-labels :distinct :origin :example :value-label :value-description}]
   sorted by name (`:value-label` / `:value-description`: its value type's
   title and what it is),
   and the interfaces it implements (at any depth)."
  [p type-id]
  (let [c (ctx p)
        ifs (interfaces-of c (:implements (get (:types c) type-id)))]
    {:interfaces (if (:cycle ifs) [] (vec (sort (map key-name ifs))))
     :fields (describe-fields c (fields-of c type-id))}))

;; --- how a field is found (2026-12-20) -------------------------------------------------

(defn search-of
  "How field `f` (`describe`'s) of a type whose key is `identity` is found:
   its declared `search`, else by its kind — the key, text, a closed set of
   values, a list of texts by their words; numbers, dates and yes/no not at
   all. Meaning is chosen, never guessed: a declaration cannot tell a short
   code from a long description, and every embedded field costs vectors.
   A PERSONAL field is never indexed (its value is in the vault; found by
   `vault`'s exact lookup alone); a RECORD type's fields (`record?`) are not
   unless declared (E8, E14)."
  [f identity & [record?]]
  (cond
    (:personal f) "none"
    (:search f) (:search f)
    record? "none"
    :else
      (cond (= identity (:name f)) "words"
            (or (#{"text" "type-ref"} (:base f)) (seq (:enum f))) "words"
            (and (= "list" (:base f)) (= "text" (:items f))) "words"
            :else "none")))

(defn search-fields
  "What the graph on profile `p` indexes beside each node's own words —
   {:search [field names found by their words] :embed [those found by
   meaning: in its vector, and its words too]} over every type's fields
   (`search-of`), names sorted; nil for a profile that types nothing."
  [p]
  (when (typed? p)
    (let [modes (for [t (:node-types p) :when (checked? p (:id t))
                      f (:fields (describe p (:id t)))]
                  [(:name f) (search-of f (:identity t) (:record t))])
          names (fn [m] (vec (sort (distinct (keep (fn [[n x]] (when (= m x) n)) modes)))))]
      {:search (names "words") :embed (names "meaning")})))

;; --- records, writers, personal values (wiki/Flow.md § 14: E8, E14) -------------------

(defn record-type?
  "Is node type `kind` of profile `p` a RECORD type — its type node's
   `record: true` (E8): written by a named client only, immutable, never a
   person's to edit or review?"
  [p kind]
  (boolean (some #(and (= kind (:id %)) (true? (:record %))) (:node-types p))))

(defonce ^:private marks-memo (atom {}))

(defn field-marks
  "Type `kind`'s fields under profile `p` that carry a writer or are
   personal: {:written-by {name client} :personal {name retention-or-nil}}
   (each empty when none) — what the write check asks of every node-set,
   calculated once per profile and type."
  [p kind]
  (let [k [p kind]]
    (or (get @marks-memo k)
        (let [fs (when (checked? p kind) (try (fields-of (ctx p) kind) (catch #?(:clj Exception :cljs :default) _ nil)))
              m {:written-by (into {} (for [[n {:keys [decl]}] fs :when (string? (:written-by decl))] [n (:written-by decl)]))
                 :personal (into {} (for [[n {:keys [decl]}] fs :when (:personal decl)] [n (:retention decl)]))}]
          (swap! marks-memo #(assoc (if (> (count %) 512) {} %) k m))
          m))))

(defn personal?
  "Does profile `p` declare any personal field?"
  [p]
  (boolean (some (fn [t] (seq (:personal (field-marks p (:id t))))) (:node-types p))))
