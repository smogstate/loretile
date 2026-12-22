(ns loretile.server.versions
  "Published VERSIONS (wiki/Ontology-Includes.md § 2.0, slice 1b): a graph's
   state kept as an IMMUTABLE SNAPSHOT in the `versions` table beside it —
   like saved views and conversations, never a graph event; gone only with the
   graph. An ONTOLOGY graph publishes semver numbers, CHECKED against the
   previous version: only additions take a minor or patch; whatever could
   break an includer takes a major. A DATA graph publishes RELEASES (Flow's,
   wiki/Flow.md § 3): a counter r1, r2 …, a hash per node, no semver.

   The snapshot is the graph's declarations in a CANONICAL form (§ 2.1): maps
   sorted, keys strings, numbers JSON's — never Clojure's `hash` or a raw
   `pr-str` — and its SHA-256 the version's hash: stamps, authors, reviewed
   marks, provenance, the include mark and event ids are left out, so a
   re-seed that yields the same declarations hashes the same.

   A data graph's release records the ONTOLOGY version it was made on (E20,
   wiki/Flow.md § 3): its copy must be a published version's, kept in the
   snapshot as :ontology {urn version hash} (and hashed: a release on another
   ontology version is another release). A PINNED data graph is made from one
   (`create-pinned!`): the copy of a published version, never synced."
  (:require [clojure.data.json :as json]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [loretile.fold :as fold]
            [loretile.profile :as profile]
            [loretile.schema :as schema]
            [loretile.server.graphs :as graphs]
            [loretile.server.projection :as proj]
            [loretile.typing :as typing])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

;; --- the canonical form and its hash -------------------------------------------------

(defn- key-str [k] (if (keyword? k) (subs (str k) 1) (str k)))

(defn canonical
  "`x` as plain JSON data in ONE form: map keys strings, sorted by UTF-16
   code units (RFC 8785), nil values dropped (absent and null say the same),
   keywords as their names (`flow/Case` whole), sets sorted, a whole double
   an integer. ponytail: other doubles print as Java does — RFC 8785's ES6
   form differs only for exponents; declarations hold none."
  [x]
  (cond
    (map? x) (into (sorted-map) (for [[k v] x :when (some? v)] [(key-str k) (canonical v)]))
    (set? x) (vec (sort-by pr-str (map canonical x)))
    (sequential? x) (mapv canonical x)
    (keyword? x) (key-str x)
    (and (double? x) (== x (Math/rint x)) (< (Math/abs ^double x) 9.0E15)) (long x)
    :else x))

(defn canonical-text [x] (json/write-str (canonical x) :escape-unicode false :escape-slash false))

(defn sha256 [^String s]
  (let [d (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) d))))

(def ^:private node-keys [:id :kind :title :definition :status :color :icon :properties])
(def ^:private edge-keys [:from :type :to :label :inverse :description :ordering? :acyclic? :symmetric? :properties])

(defn snapshot
  "What a version of `kg` keeps: its nodes and edges (an ontology's: its
   declarations) and, for an ontology, its competency questions — each in
   the canonical form, sorted. A document's link (`grounded-in`) is
   provenance, never a declaration. What an includer needs beside them
   (wiki/Ontology-Includes.md § 2.4) is kept too but never HASHED
   (`hashed`): each declaration's include mark, the ontology's own pins
   (`includes` — what it brings), its relation renames, its suggested
   prefix and its title."
  [kg]
  (let [g (:graph kg)]
    (cond-> {:nodes (vec (sort-by #(get % "id") (for [[id n] (:concepts kg)] (canonical (select-keys (assoc n :id id) (conj node-keys :included-from))))))
             :edges (vec (sort-by (juxt #(get % "from") #(get % "type") #(get % "to"))
                                  (for [e (:edges kg) :when (not= :grounded-in (:type e))] (canonical (select-keys e (conj edge-keys :included-from))))))}
      (:ontology-graph? kg)
      (assoc :cqs (vec (for [[id q] (sort-by key (:cqs kg)) :when (not (:inherited? q))]
                         (canonical (assoc (select-keys q [:question :query :pattern :included-from]) :id id))))
             :includes (some-> (:includes g) canonical)
             :renames (some-> (not-empty (:relation-renames g)) canonical)
             :prefix (:prefix g)
             :title (:title g)))))

(defn hashed
  "Of snapshot `snap` what its hash covers: the declarations, without
   include marks, pins, renames, prefix or title (two copies of one
   declaration hash alike wherever they came from)."
  [snap]
  (let [strip (fn [xs] (mapv #(dissoc % "included-from") xs))]
    (cond-> (-> (reduce dissoc snap [:includes :renames :prefix :title "includes" "renames" "prefix" "title"])
                (update :nodes strip) (update :edges strip))
      (:cqs snap) (update :cqs strip))))

(defn hash-of "A snapshot's hash: SHA-256 of what it covers (`hashed`), canonical." [snap]
  (sha256 (canonical-text (hashed snap))))

(defn node-hashes "Each node's own hash: {id sha256}." [snap]
  (into (sorted-map) (for [n (get snap :nodes (get snap "nodes"))] [(get n "id") (sha256 (canonical-text (dissoc n "included-from")))])))

(defn- snapshot-kg
  "A stored snapshot back as a graph the vocabulary reads (`fold/vocabulary`):
   names as keywords where the fold keeps keywords, properties as stored."
  [snap]
  (let [kw (fn [m ks] (reduce (fn [m k] (if-let [v (get m k)] (assoc m k (keyword v)) m)) m ks))
        top (fn [m] (into {} (for [[k v] m] [(keyword k) v])))]
    {:ontology-graph? true
     ;; what an ontology copy reads of the graph itself: its title, the pins it includes
     :graph (cond-> {}
              (get snap "title") (assoc :title (get snap "title"))
              (get snap "includes") (assoc :includes (walk/keywordize-keys (get snap "includes"))))
     :concepts (into {} (for [n (get snap "nodes")] [(get n "id") (kw (top n) [:kind :status])]))
     :edges (vec (for [e (get snap "edges")] (kw (top e) [:type])))
     :cqs (into {} (for [q (get snap "cqs")] [(get q "id") (dissoc (top q) :id)]))}))

;; --- the semver check ---------------------------------------------------------------

(defn- semver [s] (when-let [[_ a b c] (and (string? s) (re-matches #"(\d{1,6})\.(\d{1,6})\.(\d{1,6})" s))] (mapv parse-long [a b c])))

(defn- field-narrowed?
  "Does declaration `b` accept less than `a` — a field made required or not
   nullable, an enum narrowed, a limit tightened, a pattern or value changed?"
  [a b]
  (let [lost? (fn [k] (let [x (get a k) y (get b k)] (and (some? y) (or (nil? x) (seq (set/difference (set x) (set y)))))))
        num (fn [k] (get a k)) num2 (fn [k] (get b k))]
    (boolean
     (or (and (:required b) (not (:required a)))
         (and (:nullable a) (false? (:nullable b)))
         (lost? :enum) (lost? :item-enum)
         (and (some? (num2 :min)) (or (nil? (num :min)) (> (num2 :min) (num :min))))
         (and (some? (num2 :max)) (or (nil? (num :max)) (< (num2 :max) (num :max))))
         (seq (set/difference (set (concat (:patterns b) (some-> (:pattern b) vector))) (set (concat (:patterns a) (some-> (:pattern a) vector)))))
         (and (:distinct b) (not (:distinct a)))
         (some #(not= (get a %) (get b %)) [:value :base :items :values :fields])))))

(defn- field-reasons
  "What changed in holder `what`'s fields (`fs` before, `gs` after: {name decl})."
  [what fs gs]
  (concat
   (for [[n _] fs :when (not (contains? gs n))] {:code :field-removed :what what :field n})
   (for [[n d] gs :when (and (not (contains? fs n)) (:required d))] {:code :required :what what :field n})
   (for [[n d] gs :let [o (get fs n)] :when (and o (:required d) (not (:required o)))] {:code :required :what what :field n})
   (for [[n d] gs :let [o (get fs n)] :when (and o (not (and (:required d) (not (:required o)))) (field-narrowed? o d))]
     {:code :narrowed :what what :field n})))

(defn- effective [p id] (into {} (for [f (:fields (typing/describe p id))] [(:name f) (dissoc f :name :origin :label :labels :description :example :value-label :value-description)])))

(defn breaking
  "Why going from snapshot `old` to `new` (canonical, string keys) could
   break an includer — [{:code :what :field?}], empty when it only ADDS:
   a declaration removed (deprecated counts) or turned into another kind, a
   type's identity changed or an interface it implemented dropped, a field
   removed, made required (or added required), narrowed; a relation removed,
   its ends narrowed, a link rule or a flag tightened; a question removed."
  [old new]
  (let [p (fold/vocabulary (snapshot-kg old))
        q (fold/vocabulary (snapshot-kg new))
        holders (fn [p] (merge (into {} (for [t (:node-types p)] [(:id t) [:type t]]))
                               (into {} (for [t (:interfaces p)] [(:id t) [:interface t]]))
                               (into {} (for [t (:value-types p)] [(:id t) [:value-type t]]))))
        hp (holders p) hq (holders q)
        nm typing/key-name
        rp (into {} (for [r (:relations p) :when (not (:reserved? r))] [(:id r) r]))
        rq (into {} (for [r (:relations q)] [(:id r) r]))]
    (vec
     (concat
      (for [[id [k h]] (sort-by (comp str key) hp)
            :let [[k2 h2] (get hq id) what (nm id)]
            r (cond
                (nil? h2) [{:code :removed :what what}]
                (not= k k2) [{:code :kind-changed :what what}]
                (= :value-type k) (when (field-narrowed? (:decl h) (:decl h2)) [{:code :narrowed :what what}])
                :else (concat
                       (when (and (= :type k) (not= (:identity h) (:identity h2))) [{:code :identity-changed :what what}])
                       (when (= :type k)
                         (for [i (sort (set/difference (set (:interfaces (typing/describe p id))) (set (:interfaces (typing/describe q id)))))]
                           {:code :implements :what what :field i}))
                       (field-reasons what (effective p id) (effective q id))))]
        r)
      (for [[id r] (sort-by (comp str key) rp)
            :let [r2 (get rq id) what (nm id)
                  rule (fn [x from to] (some #(when (and (= from (:from %)) (= to (:to %))) %) (:rules x)))]
            x (cond
                (nil? r2) [{:code :removed :what what}]
                :else (concat
                       (when (or (seq (set/difference (set (:from r)) (set (:from r2))))
                                 (seq (set/difference (set (:to r)) (set (:to r2)))))
                         [{:code :ends-narrowed :what what}])
                       (when (or (some #(and (% r2) (not (% r))) [:acyclic? :symmetric? :ordering?])
                                 (some (fn [{:keys [from to min max]}]
                                         (let [o (rule r from to)]
                                           (or (and (some? min) (> min (or (:min o) 0)))
                                               (and (some? max) (or (nil? (:max o)) (< max (:max o)))))))
                                       (:rules r2)))
                         [{:code :narrowed :what what}])
                       (field-reasons what (:fields r) (:fields r2))))]
        x)
      (let [qs (set (map #(get % "id") (get new "cqs")))]
        (for [c (get old "cqs") :when (not (qs (get c "id")))] {:code :question-removed :what (get c "question")}))))))

(defn reason-text
  "A reason in English words, for an API client (the app says its own)."
  [{:keys [code what field]}]
  (str (case code
         :removed "removed: " :kind-changed "another kind: " :identity-changed "identity changed: "
         :implements "no longer implements " :field-removed "field removed: " :required "field required: "
         :narrowed "narrowed: " :ends-narrowed "relation's ends narrowed: " :question-removed "question removed: "
         (str (name code) ": "))
       (if (= :implements code) (str field " — " what) (str what (when field (str "." field))))))

;; --- the table ----------------------------------------------------------------------

(defn- db [] (graphs/event-store) @graphs/db)   ; the store made: its `versions` table with it
(defn- q [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/rows d sql ps))))
(defn- x! [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/exec! d sql ps))))

(def ^:private cols "graph, version, kind, event_id, hash, who, at, note")
(defn- ->row [[g v k e h w a n]] {:graph g :version v :kind k :event-id e :hash h :who w :at a :note n
                                  :urn (when (= "ontology" k) (str g ":" v))})

(defn versions
  "Graph `gid`'s published versions, newest first, without their snapshots."
  [gid]
  (mapv ->row (q (str "SELECT " cols " FROM versions WHERE graph=? ORDER BY at DESC, rowid DESC") gid)))

(defn latest-all "{graph its newest version}." []
  (into {} (q "SELECT graph, version FROM versions v WHERE rowid = (SELECT max(rowid) FROM versions w WHERE w.graph=v.graph)")))

(defn version
  "One version — {:urn} a versioned URN, or {:graph :version} — with its
   snapshot (and, for a data graph's release, each node's hash), or nil."
  [{:keys [urn graph version]}]
  (let [[g v] (if urn [(schema/urn-base urn) (schema/urn-version urn)] [graph version])]
    (when (and g v)
      (when-let [r (first (q (str "SELECT " cols ", snapshot FROM versions WHERE graph=? AND version=?") g (str v)))]
        (let [snap (json/read-str (peek r))]
          (cond-> (assoc (->row (pop r)) :snapshot snap)
            (= "data" (nth r 2)) (assoc :node-hashes (node-hashes snap))
            (get snap "ontology") (assoc :ontology (walk/keywordize-keys (get snap "ontology")))))))))

(defn copy-op-of
  "The copy op of published ontology version `v` (`version`'s): its
   declarations as published, :ontology-version the event id it was
   published at — what a PINNED data graph carries (E20) — or nil (not an
   ontology's version, or not a whole model)."
  [v]
  (when (= "ontology" (:kind v))
    (fold/ontology-copy-op (snapshot-kg (:snapshot v)) (:graph v) (:event-id v))))

(defn- ontology-pin
  "The published version data graph `kg`'s copy is: {:urn :version :hash}
   of its ontology's version at the event id its copy names, or nil."
  [kg]
  (let [{:keys [ontology ontology-version]} (:graph kg)]
    (when (and (string? ontology) ontology-version)
      (when-let [[v h] (first (q "SELECT version, hash FROM versions WHERE graph=? AND kind='ontology' AND event_id=? ORDER BY rowid DESC LIMIT 1"
                                 ontology (str ontology-version)))]
        {:urn (str ontology ":" v) :version v :hash h}))))

(defn- next-minor [v] (if-let [[a b] (semver v)] (str a "." (inc b) ".0") "1.0.0"))

(defn publish!
  "Publish graph `gid` as it stands — `version` (an ontology's semver; a data
   graph's is the next counter), `note`, `who` — under its lock. → [status
   body]: 200 {:graph :version :urn :hash :at}; else 4xx {:error :reasons?
   :text}. Refused: a demo original or a pack but while seeding, an empty
   graph, a model that fails its check, a number not past the last, a hash
   the last version already has, a minor or patch over a change that could
   break an includer (every reason), and a data graph's release whose
   ontology copy is no published version (:ontology-unpublished — «publish
   the ontology first»)."
  [gid {:keys [version note who]}]
  (let [no (fn [st error text & [more]] [st (merge {:error error :text text} more)])]
    (if (and (graphs/demo? gid) (not graphs/*seeding*))
      (no 403 :read-only "a demo original or a pack is published only when the server seeds it")
      (graphs/read-graph
       gid
       (fn [_ _]
         (if-let [{:keys [kg last-id]} (graphs/kg-of gid)]
           (let [onto? (boolean (:ontology-graph? kg))
                 pin (when-not onto? (ontology-pin kg))
                 snap (cond-> (snapshot kg) pin (assoc :ontology pin))
                 text (canonical-text snap)
                 hash (hash-of snap)
                 [lv lh lsnap] (first (q "SELECT version, hash, snapshot FROM versions WHERE graph=? ORDER BY rowid DESC LIMIT 1" gid))
                 n (count (q "SELECT 1 FROM versions WHERE graph=?" gid))
                 v (if onto? (some-> version str str/trim) (str "r" (inc n)))
                 voc (when onto? (fold/vocabulary kg))
                 model (when onto? (or (profile/draft-problems voc) (typing/problems voc)))
                 [sv slv] [(semver v) (semver lv)]
                 reasons (when (and onto? lsnap sv slv (<= (first sv) (first slv))) (breaking (json/read-str lsnap) (json/read-str text)))]
             (cond
               (and (not onto?) (nil? pin))
               (let [o (get-in kg [:graph :ontology])]
                 (no 409 :ontology-unpublished
                     (if (string? o)
                       (str "publish the ontology first: «" (or (not-empty (get-in kg [:profile :title])) o) "» (" o ") — this graph's copy of it is no published version")
                       "a release is made on a published ontology: bind the graph to one and publish it first")
                     {:ontology o}))
               (and onto? (nil? sv)) (no 400 :not-semver "an ontology's version is a number x.y.z (semantic versioning)" {:suggest (next-minor lv)})
               model (no 422 :model-problems "the ontology's model check fails: fix it first" {:problems (pr-str model)})
               (= hash lh) (no 409 :unchanged (str "nothing changed since " lv) {:last lv})
               (and onto? slv (not (pos? (compare sv slv)))) (no 409 :not-greater (str "the version must be greater than " lv) {:last lv})
               (seq reasons) (no 409 :needs-major (str "only a major version (" (inc (first slv)) ".0.0) may: " (str/join "; " (map reason-text reasons)))
                                 {:reasons reasons :last lv :suggest (str (inc (first slv)) ".0.0")})
               :else
               (let [at (System/currentTimeMillis)]
                 ;; INSERT, never REPLACE: (graph, version) is the key — a version once published stays
                 (x! "INSERT INTO versions (graph, version, kind, event_id, hash, snapshot, who, at, note) VALUES (?,?,?,?,?,?,?,?,?)"
                     gid v (if onto? "ontology" "data") last-id hash text (some-> who str) at (some-> note str str/trim not-empty))
                 [200 (cond-> {:graph gid :version v :hash hash :at at}
                        onto? (assoc :urn (str gid ":" v))
                        pin (assoc :ontology pin))])))
           (no 404 :no-graph (str "no graph " gid))))))))

;; --- a PINNED data graph (E20, wiki/Flow.md § 3–4) -----------------------------------

(defn create-pinned!
  "A NEW data graph `gid` PINNED to published ontology version `ontology` (a
   versioned URN; with `from-release` and none named, the one that release
   was made on): one change — its copy of that version (`copy-op-of`), its
   title, the pin `:pinned-ontology {:urn :hash}` — and, with `from-release`
   {:graph :version} (a DATA graph's release, «r3»), every node and edge of
   that release's snapshot but those of a type declared `copy: false` (test
   data: Flow's TestCase — its sample personal data never reaches a cases
   graph) and their edges. The server's ontology sync never reaches it
   (`graphs/data-graphs-of`). → [status body]. ponytail: moving the pin is a
   deliberate change nobody makes yet (a graph-set of a new copy and pin)."
  [gid {:keys [ontology title from-release actor]}]
  (let [no (fn [st text] [st {:error text}])
        rel (when from-release (version {:graph (some-> (:graph from-release) str) :version (some-> (:version from-release) str)}))
        urn (or (some-> ontology str) (get-in rel [:ontology :urn]))
        ov (when (schema/versioned-urn? urn) (version {:urn urn}))
        op (copy-op-of ov)]
    (cond
      (not (schema/graph-id? gid)) (no 400 ":graph names the new graph by its URN")
      (graphs/demo? gid) (no 400 "a pinned graph is never a demo graph")
      (or (graphs/deleted? gid) (graphs/exists? gid)) (no 409 (str "graph " gid " exists"))
      (and from-release (not= "data" (:kind rel))) (no 404 (str "no release " (:version from-release) " of " (:graph from-release)))
      (not (schema/versioned-urn? urn)) (no 400 ":ontology names a published version by its versioned URN (urn:…:1.2.0)")
      (not= "ontology" (:kind ov)) (no 404 (str "no published ontology version " urn))
      (nil? op) (no 422 (str urn " is no whole model a data graph can be bound to"))
      :else
      (let [now (System/currentTimeMillis)
            snap (:snapshot rel)
            kw #(some-> % keyword)
            ;; a type declared `copy: false` (test data — Flow's TestCase) stays in the release:
            ;; read off the version's declarations, so whatever prefix its pack was included under
            skip (set (keep #(when (false? (:copy %)) (typing/key-name (:id %)))
                            (:node-types (fold/vocabulary (snapshot-kg (:snapshot ov))))))
            left (set (keep #(when (skip (get % "kind")) (get % "id")) (get snap "nodes")))
            nodes (for [n (get snap "nodes") :when (not (left (get n "id")))]
                    [:node-set (get n "id") (cond-> {:status (or (kw (get n "status")) :accepted)}
                                              (get n "kind") (assoc :kind (kw (get n "kind")))
                                              (get n "title") (assoc :title (get n "title"))
                                              (get n "definition") (assoc :definition (get n "definition"))
                                              (get n "color") (assoc :color (get n "color"))
                                              (get n "icon") (assoc :icon (get n "icon"))
                                              (seq (get n "properties")) (assoc :properties (get n "properties")))])
            edges (for [e (get snap "edges") :when (not (or (left (get e "from")) (left (get e "to"))))]
                    [:edge-set (get e "from") (kw (get e "type")) (get e "to")
                     (cond-> {:status :accepted} (seq (get e "properties")) (assoc :properties (get e "properties")))])
            props (cond-> (assoc (second op) :pinned-ontology {:urn urn :hash (:hash ov)})
                    (not (str/blank? title)) (assoc :title (str title)))
            ev {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor (or (some-> actor str) "pinned") :ev/ts now :ev/recorded now
                :ev/type :change :ops (into [[:graph-set props]] (concat nodes edges))}
            r (graphs/append! gid [ev] nil nil true)]
        (if (:error r)
          [(or (:status r) 422) r]
          [200 (cond-> {:graph gid :pinned-ontology {:urn urn :hash (:hash ov)} :head (:head r)}
                 rel (assoc :from-release (select-keys rel [:graph :version :hash])))])))))
