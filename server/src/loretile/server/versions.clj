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
            [loretile.patch :as patch]
            [loretile.profile :as profile]
            [loretile.schema :as schema]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [passed-over]]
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

;; `:i18n` (a shipped text in other languages, profile/shown) travels and is hashed:
;; absent on everything but shipped graphs, it changes no other graph's hash
(def ^:private node-keys [:id :kind :title :definition :status :color :icon :properties :i18n])
(def ^:private edge-keys [:from :type :to :label :inverse :description :ordering? :acyclic? :symmetric? :properties :i18n])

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
     :cqs (into {} (for [q (get snap "cqs")] [(get q "id") (let [q (dissoc (top q) :id)] (cond-> q (:pattern q) (assoc :pattern (fold/cq-pattern q))))]))}))

;; --- the semver check ---------------------------------------------------------------

(defn- semver [s] (when-let [[_ a b c] (and (string? s) (re-matches #"(\d{1,6})\.(\d{1,6})\.(\d{1,6})" s))] (mapv parse-long [a b c])))

(defn- field-narrowed?
  "Does declaration `b` accept less than `a` — a field made required or not
   nullable, an enum narrowed, a limit tightened, a pattern or value changed?"
  [a b]
  (let [lost? (fn [k] (let [x (get a k) y (get b k)] (and (some? y) (or (nil? x) (seq (set/difference (set x) (set y)))))))
        num (fn [k] (get a k)) num2 (fn [k] (get b k))
        ;; `a` an enum every value of which `b`'s limits and patterns still take
        ;; (a min 1 an interface adds over an enum of words): those took nothing away
        held? (and (seq (:enum a)) (#{"text" "integer" "number"} (:base b)) (nil? (#'typing/contradiction (assoc b :enum (:enum a)))))]
    (boolean
     (or (and (:required b) (not (:required a)))
         (and (:nullable a) (false? (:nullable b)))
         (lost? :enum) (lost? :item-enum)
         (and (not held?) (some? (num2 :min)) (or (nil? (num :min)) (> (num2 :min) (num :min))))
         (and (not held?) (some? (num2 :max)) (or (nil? (num :max)) (< (num2 :max) (num :max))))
         (and (not held?) (seq (set/difference (set (concat (:patterns b) (some-> (:pattern b) vector))) (set (concat (:patterns a) (some-> (:pattern a) vector))))))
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

(defn- effective [p id] (into {} (for [f (:fields (typing/describe p id))] [(:name f) (dissoc f :name :origin :label :labels :description :example :value-example :value-label :value-description)])))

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
        ;; a node of kind `k` existed before (a type that is or implements it)
        ;; and — `ends` given — could sit at one of those ends of a relation
        held? (fn [k & [ends]] (some #(let [ks (profile/kinds-of p (:id %))]
                                        (and (contains? ks k) (or (nil? ends) (seq (set/intersection ks (set ends))))))
                                     (:node-types p)))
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
                                           (if o
                                             (or (and (some? min) (> min (or (:min o) 0)))
                                                 (and (some? max) (or (nil? (:max o)) (< max (:max o)))))
                                             ;; a rule on a new pair of ends: a min leaves short the nodes
                                             ;; already there, a max cuts the edges that could already be
                                             ;; there — neither when no such node or edge could exist
                                             (or (and (some? min) (pos? min) (held? from))
                                                 (and (some? max) (held? from (:from r)) (held? to (:to r)))))))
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

(def ^:private cols "graph, version, kind, event_id, hash, who, at, note, provenance")
(defn- ->row [[g v k e h w a n pv]] (cond-> {:graph g :version v :kind k :event-id e :hash h :who w :at a :note n
                                             :urn (when (= "ontology" k) (str g ":" v))}
                                      pv (assoc :provenance (walk/keywordize-keys (json/read-str pv)))))

(declare states)

(defn versions
  "Graph `gid`'s published versions, newest first, without their snapshots —
   a data graph's release with its state (`state`: status, approver, checks)."
  [gid]
  (let [rows (mapv ->row (q (str "SELECT " cols " FROM versions WHERE graph=? ORDER BY at DESC, rowid DESC") gid))
        st (when (some #(= "data" (:kind %)) rows) (states gid))]
    (mapv #(if (= "data" (:kind %)) (merge % (get st (:version %) {:status "proposed" :checks {}})) %) rows)))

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
            (= "data" (nth r 2)) (-> (assoc :node-hashes (node-hashes snap)) (merge (get (states g) (str v) {:status "proposed" :checks {}})))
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

(defn- copy-for
  "The copy op this request's writer may have of ontology version `urn` —
   published as `ov` (`version`'s), or nil: it is not — → {:op op-or-nil}: as
   published (`copy-op-of`), for who may view that ontology (graphs/viewed?).
   Anyone else is given nothing they do not have: the op of data graph `gid`'s
   OWN log that brought that version's copy, as it stands there, while the
   graph is on that ontology; no such op → {:refusal [422 …]}, one answer for
   a version hidden and one never published. The snapshot is never read for
   them: the version beside a copy is its writer's word, and a newer one, named
   on a copy of a graph, came with an import (2026-12-26). Not under a graph's
   lock (graphs/viewed?).
   ponytail: it reads the whole log, as `diff-events` does — for someone with
   no role on the ontology, nothing more frequent."
  [gid urn ov]
  (let [o (schema/urn-base urn)]
    (if (graphs/viewed? o)
      {:op (copy-op-of ov)}
      (if-let [own (when (and gid ov (= o (get-in (graphs/heads gid) [:graph :ontology])))
                     (last (for [e (:events (graphs/events-after gid 0)) [op a] (:ops e)
                                 :when (and (= :graph-set op) (:ontology-copy a) (= o (:ontology a)) (= (:event-id ov) (:ontology-version a)))]
                             (select-keys a [:ontology :ontology-version :ontology-copy :ontology-cqs :ontology-includes]))))]
        {:op [:graph-set own]}
        {:refusal [422 {:error {:error :no-ontology :detail o}}]}))))

(defn- as-published
  "What a version of `kg` published as it stands keeps: its `snapshot` — a
   data graph's with the ontology version its copy is (`ontology-pin`)."
  [kg]
  (let [pin (when-not (:ontology-graph? kg) (ontology-pin kg))]
    (cond-> (snapshot kg) pin (assoc :ontology pin))))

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
  [gid {:keys [version note who provenance]}]
  (let [no (fn [st error text & [more]] [st (merge {:error error :text text} more)])]
    (if (and (graphs/demo? gid) (not graphs/*seeding*))
      (no 403 :read-only "a demo original or a pack is published only when the server seeds it")
      (graphs/read-graph
       gid
       (fn [_ _]
         (if-let [{:keys [kg last-id]} (graphs/kg-of gid)]
           (let [onto? (boolean (:ontology-graph? kg))
                 snap (as-published kg)
                 pin (:ontology snap)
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
                 (x! "INSERT INTO versions (graph, version, kind, event_id, hash, snapshot, who, at, note, provenance) VALUES (?,?,?,?,?,?,?,?,?,?)"
                     gid v (if onto? "ontology" "data") last-id hash text (some-> who str) at (some-> note str str/trim not-empty)
                     (some-> provenance canonical-text))
                 [200 (cond-> {:graph gid :version v :hash hash :at at}
                        onto? (assoc :urn (str gid ":" v))
                        pin (assoc :ontology pin))])))
           (no 404 :no-graph (str "no graph " gid))))))))

;; --- a PINNED data graph (E20, wiki/Flow.md § 3–4) -----------------------------------

(defn- node-op "The op that writes snapshot node `n` (canonical, string keys) as it was." [n]
  (let [kw #(some-> % keyword)]
    ;; no definition is said as such (nil): a node made without the word would get an empty one
    [:node-set (get n "id") (cond-> {:status (or (kw (get n "status")) :accepted) :definition (get n "definition")}
                              (get n "kind") (assoc :kind (kw (get n "kind")))
                              (get n "title") (assoc :title (get n "title"))
                              (get n "color") (assoc :color (get n "color"))
                              (get n "icon") (assoc :icon (get n "icon"))
                              (get n "i18n") (assoc :i18n (get n "i18n"))
                              (map? (get n "properties")) (assoc :properties (get n "properties")))]))

(defn- edge-op "The op that writes snapshot edge `e`." [e]
  [:edge-set (get e "from") (keyword (get e "type")) (get e "to")
   (into {:status :accepted} (for [k (drop 3 edge-keys) :let [v (get e (key-str k))] :when (if (= :properties k) (map? v) (some? v))] [k v]))])

(defn create-pinned!
  "A NEW data graph `gid` PINNED to published ontology version `ontology` (a
   versioned URN; with `from-release` and none named, the one that release
   was made on): one change — its copy of that version (`copy-op-of`), its
   title, the pin `:pinned-ontology {:urn :hash}` — and, with `from-release`
   {:graph :version} (a DATA graph's release, «r3»), every node and edge of
   that release's snapshot but those of a type declared `copy: false` (test
   data: Flow's TestCase — its sample personal data never reaches a cases
   graph) and their edges. The server's ontology sync never reaches it
   (`graphs/data-graphs-of`). Made for someone who may not view the ontology,
   it is on the version its release was and takes the copy that release's graph
   holds (`copy-for`). → [status body]. ponytail: moving the pin is a
   deliberate change nobody makes yet (a graph-set of a new copy and pin)."
  [gid {:keys [ontology title from-release actor]}]
  (let [no (fn [st text] [st {:error text}])
        rel (when from-release (version {:graph (some-> (:graph from-release) str) :version (some-> (:version from-release) str)}))
        urn (or (some-> ontology str) (get-in rel [:ontology :urn]))
        ov (when (schema/versioned-urn? urn) (version {:urn urn}))
        {:keys [op refusal]} (when (schema/versioned-urn? urn) (copy-for (when (= urn (get-in rel [:ontology :urn])) (:graph rel)) urn ov))]
    (cond
      (not (schema/graph-id? gid)) (no 400 ":graph names the new graph by its URN")
      (graphs/demo? gid) (no 400 "a pinned graph is never a demo graph")
      (or (graphs/deleted? gid) (graphs/exists? gid)) (no 409 (str "graph " gid " exists"))
      (and from-release (not= "data" (:kind rel))) (no 404 (str "no release " (:version from-release) " of " (:graph from-release)))
      ;; maker-checker (E11): only what a second person approved (or, sign-in off, approved at once) runs
      (and from-release (not= "approved" (:status rel))) (no 409 (str "release " (:version rel) " of " (:graph rel) " is " (:status rel) ": a pinned graph is made from an approved release"))
      (not (schema/versioned-urn? urn)) (no 400 ":ontology names a published version by its versioned URN (urn:…:1.2.0)")
      refusal refusal
      (not= "ontology" (:kind ov)) (no 404 (str "no published ontology version " urn))
      (nil? op) (no 422 (str urn " is no whole model a data graph can be bound to"))
      :else
      (let [now (System/currentTimeMillis)
            snap (:snapshot rel)
            ;; a type declared `copy: false` (test data — Flow's TestCase) stays in the release:
            ;; read off the copy it is given, so whatever prefix its pack was included under
            skip (set (keep #(when (false? (:copy %)) (typing/key-name (:id %)))
                            (get-in op [1 :ontology-copy :node-types])))
            left (set (keep #(when (skip (get % "kind")) (get % "id")) (get snap "nodes")))
            nodes (for [n (get snap "nodes") :when (not (left (get n "id")))] (node-op n))
            edges (for [e (get snap "edges") :when (not (or (left (get e "from")) (left (get e "to"))))] (edge-op e))
            props (cond-> (assoc (second op) :pinned-ontology {:urn urn :hash (:hash ov)})
                    (not (str/blank? title)) (assoc :title (str title)))
            ev {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor (or (some-> actor str) "pinned") :ev/ts now :ev/recorded now
                :ev/type :change :ops (into [[:graph-set props]] (concat nodes edges))}
            ;; the ontology the release's graph is on: who views that graph has its declarations, as for a copy (graphs/copy!)
            on (when rel (get-in (graphs/heads (:graph rel)) [:graph :ontology]))
            views? graphs/*views?*
            r (binding [graphs/*carrying* true graphs/*views?* #(or (= on %) (views? %))] (graphs/append! gid [ev] nil nil true))]
        (if (:error r)
          [(or (:status r) 422) r]
          [200 (cond-> {:graph gid :pinned-ontology {:urn urn :hash (:hash ov)} :head (:head r)}
                 rel (assoc :from-release (select-keys rel [:graph :version :hash])))])))))

;; --- MAKER-CHECKER: a release approved by a second person (E11, wiki/Flow.md § 3) -----
;; A data graph's release is PROPOSED when published; an editor who authored no
;; change in its diff approves it (or anyone of them rejects it); every required
;; CHECK ([:releases :required-checks], Flow's test runs) must have passed first.
;; Versions stay insert-only: each decision and check is a row of
;; `release_events`, and a release's state is read off them.

(defn- record! [gid v actor kind data]
  (x! "INSERT INTO release_events (graph, version, at, actor, kind, data) VALUES (?,?,?,?,?,?)"
      gid v (System/currentTimeMillis) (some-> actor str) kind (canonical-text (or data {}))))

(defn- release-events "{version [{:at :actor :kind :data}] …} of graph `gid`, oldest first." [gid]
  (group-by :version (for [[v at actor kind data] (q "SELECT version, at, actor, kind, data FROM release_events WHERE graph=? ORDER BY rowid" gid)]
                       {:version v :at at :actor actor :kind kind :data (json/read-str data)})))

(defn- state-of
  "A release's state from its events: {:status proposed|approved|rejected
   :approved-by? :approved-by-name? :approved-at? :auto-approved? (sign-in was
   off) :rejected-by? :rejected-at? :reason? :checks {name {:status :summary
   :url? :at}}} — the FIRST decision stands; the latest of each check wins."
  [evs]
  (let [d (first (filter #(#{"approved" "rejected"} (:kind %)) evs))
        dd (:data d)]
    (cond-> {:status (or (:kind d) "proposed")
             :checks (into (sorted-map) (for [e evs :when (= "check" (:kind e)) :let [x (:data e)]]
                                          [(get x "check") (cond-> {:status (get x "status") :summary (get x "summary") :at (:at e) :by (:actor e)}
                                                             (get x "url") (assoc :url (get x "url")))]))}
      (= "approved" (:kind d)) (cond-> true (assoc :approved-by (:actor d) :approved-at (:at d))
                                 (get dd "name") (assoc :approved-by-name (get dd "name"))
                                 (get dd "note") (assoc :approval-note (get dd "note"))
                                 (get dd "auto") (assoc :auto-approved true))
      (= "rejected" (:kind d)) (assoc :rejected-by (:actor d) :rejected-at (:at d) :reason (get dd "reason")
                                      :rejected-by-name (get dd "name")))))

(defn states "{version state} of graph `gid`'s releases that have any event." [gid]
  (into {} (for [[v evs] (release-events gid)] [v (state-of evs)])))

(defn- release-row "Release `v` of data graph `gid`: [rowid event-id hash] or nil." [gid v]
  (first (q "SELECT rowid, event_id, hash FROM versions WHERE graph=? AND version=? AND kind='data'" gid (str v))))

(defn approved!
  "Release `v` of `gid` approved by `actor` with no person's check: a shipped
   demo's at seed («loretile»), or any release while sign-in is off
   (`{\"auto\" true}`). Only a release with no decision yet."
  [gid v actor & [data]]
  (when (and (release-row gid v) (= "proposed" (:status (state-of (get (release-events gid) (str v))))))
    (record! gid (str v) actor "approved" data)))

;; [graph version] → {:at :by :writers}. ponytail: never dropped — a few ids per release
(defonce ^:private published-kept (atom {}))

(defn- published
  "What publishing fixed for good of a release (`releases`), read once per
   process, so that asking what waits reads no log: {:at :by :writers — who
   wrote its events, those after the release before it; the graph's first write
   is its `maker`'s too (graph → who, access/maker): who made the graph brought
   what it holds, whoever its events say — an imported history keeps its own
   actors}. A release's event is the last of its batch (`publish!`); an actor
   is read off the batches' text — inside a text its quotes are escaped."
  [{:keys [graph version event-id after]} maker]
  (let [k [graph version]
        batch #(ffirst (q "SELECT batch FROM event_ids WHERE graph=? AND id=?" graph %))]
    (or (@published-kept k)
        (locking published-kept   ; many ask at once after a start: one reads
          (or (@published-kept k)
              (let [[[by at]] (q "SELECT who, at FROM versions WHERE graph=? AND version=?" graph version)
                    ws (into #{} (comp (mapcat #(re-seq #":ev/actor \"([^\"]+)\"" (first %))) (map second))
                             (q "SELECT body FROM events WHERE graph=? AND batch>? AND batch<=?" graph (or (some-> after batch) 0) (or (batch event-id) Long/MAX_VALUE)))]
                (get (swap! published-kept assoc k {:at at :by by :writers (cond-> ws (nil? after) (conj (maker graph)))}) k)))))))

(defn- releases
  "Data graph `gid`'s releases, oldest first, as an approval judges them:
   [{:graph :version :event-id :after (the release before it's event id) :state
   (`state-of`) :published (a delay of `published`) :diff — the releases whose
   events its diff holds: its own and those since the last APPROVED one}].
   `maker`: graph → who made it (access/maker)."
  [gid maker]
  (let [evs (release-events gid)]
    (loop [[[v eid] & more] (q "SELECT version, event_id FROM versions WHERE graph=? AND kind='data' ORDER BY rowid" gid)
           after nil diff [] out []]
      (if (nil? v)
        out
        (let [r {:graph gid :version v :event-id eid :after after :state (state-of (evs v))}
              r (assoc r :published (delay (published r maker)))
              diff (conj diff r)]
          (recur more eid (if (= "approved" (get-in r [:state :status])) [] diff) (conj out (assoc r :diff diff))))))))

(defn- first-change
  "The first event `who` answers for in release `r`'s diff (`published`), read
   from the log for the words of a refusal."
  [{:keys [graph event-id diff]} who maker]
  (let [prev (:after (first diff))
        evs (:events (graphs/events-after graph 0))
        evs (if prev (rest (drop-while #(not= prev (:ev/id %)) evs)) evs)]
    (if (and (nil? prev) (= who (maker graph)))
      (first evs)
      (let [[before at] (split-with #(not= event-id (:ev/id %)) evs)]
        (some #(when (= who (:ev/actor %)) %) (concat before (take 1 at)))))))

(defn- touched
  "What event `e` changed, in words: the first node it set or removed (its
   title in `snap`, else its id), else the graph's settings."
  [e snap]
  (let [title (fn [id] (or (some #(when (= id (get % "id")) (get % "title")) (get snap "nodes")) id))]
    (or (some (fn [[op a]] (case op (:node-set :node-remove :edge-set :edge-remove) (title a) nil)) (:ops e))
        "the graph's settings")))

(defn- decided [gid v] (let [s (:status (state-of (get (release-events gid) (str v))))] (when (not= "proposed" s) s)))

(defn required-checks
  "The names of the checks a release must have passed ([:releases
   :required-checks]): a map {name client} — each posted only by its client
   (`check!`) — or a plain list of names (any named client posts them)."
  []
  (let [rc (config/get-in-config [:releases :required-checks])]
    (vec (if (map? rc) (map name (keys rc)) rc))))

(defn- approval-problem
  "Why person `who` ({:id :name}) may not approve release `r` (`releases`) now,
   as [status body], or nil: they may. THE ONE CHECK of an approval: `approve!`
   writes only past it, `awaiting` names only what passes it."
  [{:keys [version state diff]} who]
  (let [no (fn [st error text & [more]] [st (merge {:error error :text text} more)])
        status #(get-in state [:checks % :status])
        open (when (:id who) (vec (remove #(= "passed" (status %)) (required-checks))))]
    (cond
      (not= "proposed" (:status state)) (no 409 :decided (str version " is already " (:status state)) {:status (:status state)})
      (not (:id who)) (no 403 :no-person "a release is approved by a person, signed in")
      (some #(contains? (:writers @(:published %)) (:id who)) diff) (no 403 :authored "you changed this release: another editor approves it")
      (seq open) (no 409 :checks (str "every required check passes first: " (str/join ", " (map #(str % " (" (or (status %) "not run") ")") open)))
                     {:checks open}))))

(defonce ^:private undecided-kept (atom nil))   ; [rows written when asked, [release …]]

(defn- undecided
  "Every graph's releases that ask for a decision (`releases`): proposed, and
   after the last approved one — an older one's changes were approved with it.
   Read again only when something was written since (SQLite's own count: one connection writes
   here). One graph whose releases cannot be read hides no other's."
  [maker]
  (let [n (ffirst (q "SELECT total_changes()")) [at rs] @undecided-kept]
    (if (= n at)
      rs
      (let [rs (vec (for [[gid] (q "SELECT DISTINCT graph FROM versions v WHERE kind='data' AND NOT EXISTS
                                    (SELECT 1 FROM release_events e WHERE e.graph=v.graph AND e.version=v.version AND e.kind IN ('approved','rejected'))")
                          r (passed-over (str "graph " gid ": its releases that wait")
                                         (fn [] (vec (take-while #(not= "approved" (get-in % [:state :status])) (rseq (releases gid maker))))))
                          :when (= "proposed" (get-in r [:state :status]))]
                      r))]
        (reset! undecided-kept [n rs])
        rs))))

(defn awaiting
  "The releases person `who` may approve NOW (`approval-problem`) on the graphs
   `may?` lets them: [{:graph :version :at :by}]. (`maker`: `releases`.)"
  [who may? maker]
  (vec (for [{:keys [graph version] :as r} (undecided maker)
             :when (may? graph)
             found (passed-over (str "release " version " of graph " graph)
                                #(when-not (approval-problem r who) [(merge {:graph graph :version version} (select-keys @(:published r) [:at :by]))]))]
         found)))

(defn approve!
  "Person `who` ({:id :name}) approves release `v` of data graph `gid`. →
   [status body]: 200 the release's state; else {:error :text …}: no such
   release (404), already decided (409 :decided), no person (403 :no-person),
   they authored a change in its diff (403 :authored {:what}) — or made the
   graph (`maker`, graph → who) it begins with —, a required check not passed
   (409 :checks {:checks [names]})."
  [gid v {:keys [who note maker]}]
  (let [v (some-> v str)]
    (locking graphs/db
      (let [r (some #(when (= v (:version %)) %) (releases gid maker))
            [st body] (if r (approval-problem r who) [404 {:error :no-release :text (str "no release " v " of " gid)}])]
        (cond
          (= :authored (:error body)) (let [w (touched (first-change r (:id who) maker) (:snapshot (version {:graph gid :version v})))]
                                        [st (assoc body :what w :text (str "you changed «" w "» in this release: another editor approves it"))])
          st [st body]
          :else (do (record! gid v (:id who) "approved" (cond-> {"name" (:name who)} (not (str/blank? note)) (assoc "note" (str/trim note))))
                    [200 (assoc (state-of (get (release-events gid) v)) :graph gid :version v)]))))))

(defn reject!
  "Person `who` rejects release `v` of `gid` for `reason`. → [status body]."
  [gid v {:keys [who reason]}]
  (let [v (some-> v str)]
    (locking graphs/db
      (cond
        (nil? (release-row gid v)) [404 {:error :no-release :text (str "no release " v " of " gid)}]
        (str/blank? reason) [400 {:error :no-reason :text "a rejection says why: {reason}"}]
        (decided gid v) [409 {:error :decided :text (str v " is already " (decided gid v)) :status (decided gid v)}]
        :else (do (record! gid v (or (:id who) "anonymous") "rejected" {"name" (:name who) "reason" (str/trim reason)})
                  [200 (assoc (state-of (get (release-events gid) v)) :graph gid :version v)])))))

(defn check!
  "Named client `client` reports check `check` on release `v`: status
   pending | passed | failed, a summary, a link to the run. The latest per
   check name wins. A required check bound to a client ([:releases
   :required-checks] {name client}) is that client's alone. → [status body]."
  [gid v {:keys [client check status summary url]}]
  (let [v (some-> v str) status (some-> status name) url (some-> url str str/trim not-empty)
        rc (config/get-in-config [:releases :required-checks])
        owner (when (and (map? rc) (string? check)) (some (fn [[k c]] (when (= check (name k)) (name c))) rc))]
    (cond
      (str/blank? client) [403 {:error :no-client :text "a release check is posted by a named client, with its [:api :clients] Bearer"}]
      (and owner (not= owner client)) [403 {:error :not-the-checker :text (str "check " check " is posted by client " owner " ([:releases :required-checks])")}]
      (nil? (release-row gid v)) [404 {:error :no-release :text (str "no release " v " of " gid)}]
      (or (not (string? check)) (str/blank? check)) [400 {:error :no-check :text "a check is named: {check \"flow-tests\"}"}]
      (not (#{"pending" "passed" "failed"} status)) [400 {:error :bad-status :text "a check's status is pending, passed or failed"}]
      (and url (not (re-find #"^https?://" url))) [400 {:error :bad-url :text "a check's url is http(s)://…"}]
      :else (do (record! gid v (str "client:" client) "check" (cond-> {"check" check "status" status "summary" (some-> summary str)} url (assoc "url" url)))
                [200 (assoc (state-of (get (release-events gid) v)) :graph gid :version v)]))))

;; --- ENVIRONMENTS: a release exported from one server, imported into another ----------

(def bundle-format "loretile-release/1")

(defn- vault-ref-in
  "The first node id (or edge [from type to]) of snapshot `snap` (string keys)
   with a vault reference {\"vault\" id} anywhere in its properties, or nil.
   Personal values never travel in a bundle: an export refuses such a release,
   an import such a bundle — a reference names a vault row of ONE server, and
   carrying it over would let a crafted bundle hold another graph's row."
  [snap]
  (first (for [x (concat (get snap "nodes") (get snap "edges"))
               :when (some typing/vault-ref? (tree-seq coll? seq (get x "properties")))]
           (or (get x "id") [(get x "from") (get x "type") (get x "to")]))))

(defn export
  "Release `v` of `gid` as a BUNDLE another server imports: its snapshot as
   stored, where it came from, the ontology version it was made on, its
   approvals — only an APPROVED release (sign-in off: approved at once). It
   names no one and no server: an approval is its time and the approver's
   role (or :auto), never a person's id or name, and the source carries no
   server URL. A release holding personal values (vault references) is
   refused: personal data never travels in a bundle. → [status body]."
  [gid v]
  (let [r (version {:graph gid :version (some-> v str)})]
    (cond
      (not= "data" (:kind r)) [404 {:error :no-release :text (str "no release " v " of " gid)}]
      (not= "approved" (:status r)) [409 {:error :not-approved :text (str "release " (:version r) " is " (:status r) ": only an approved release is exported")}]
      (vault-ref-in (:snapshot r))
      [422 {:error :personal-values :detail (vault-ref-in (:snapshot r))
            :text (str "release " (:version r) " holds personal values (at " (pr-str (vault-ref-in (:snapshot r)))
                       "): personal data never leaves this server in a bundle")}]
      :else
      [200 {:format bundle-format
            :source (cond-> {:graph gid :version (:version r) :hash (:hash r) :event-id (:event-id r) :at (:at r)}
                      (get-in (graphs/kg-of gid) [:kg :graph :title]) (assoc :title (get-in (graphs/kg-of gid) [:kg :graph :title])))
            :ontology (get-in r [:snapshot "ontology"])
            :snapshot (:snapshot r)
            :approvals (vec (for [e (get (release-events gid) (:version r)) :when (= "approved" (:kind e))]
                              (if (get-in e [:data "auto"]) {:at (:at e) :auto true} {:at (:at e) :role "editor"})))}])))

(def ^:private edge-id "A snapshot edge's identity: [from type to]." (juxt #(get % "from") #(get % "type") #(get % "to")))

(defn- replace-counts
  "How many of the items `old` (each itself by `id`) `new` lacks, holds
   changed, and adds."
  [id old new]
  (let [by #(into {} (map (juxt id identity)) %) old (by old) new (by new)]
    {:removed (count (remove new (keys old))) :added (count (remove old (keys new)))
     :changed (count (for [[k x] old :when (not= x (get new k x))] k))}))

(defn- gone-nodes "The nodes of data graph `kg` that snapshot `snap` lacks: a set of ids." [kg snap]
  (set (remove (into #{} (map #(get % "id")) (get snap "nodes")) (keys (:concepts kg)))))

(defn- replace-ops
  "The ops that turn data graph `kg` into snapshot `snap`'s nodes and edges:
   a node gone removed (its links with it), then every node and edge the
   snapshot has that the graph lacks as it is — one that changed written IN
   PLACE (`patch/replaced`: a field or a property the snapshot lacks goes),
   never removed and made again: that took all a release does not hold — the
   links to documents, tags, evidence, the version, who added it — and was
   refused for a course's target. `actor`, who writes them, has not read what
   they bring: their own review mark, which outlives an edit of their own
   (fold/reopened), is taken off with the words it was put on."
  [kg snap actor]
  (let [cur (snapshot kg) gone (gone-nodes kg snap)
        by (fn [f xs] (into {} (map (juxt f identity)) xs))
        mine (set (for [[k x] (concat (:concepts kg) (by (juxt :from :to :type) (:edges kg))) :when (= actor (get-in x [:reviewed :by]))] k))
        ;; over the item as it is — or over a proposal of it that waits: accepted by this
        ;; write, it would bring properties no release holds
        onto (fn [op old new k ks]
               (conj (pop op) (cond-> (patch/replaced (if old (update-keys old keyword) (select-keys (get-in kg [:proposals k]) ks)) (peek op))
                                (and (mine k) (fold/content-changed? (update-keys old keyword) (update-keys new keyword))) (assoc :reviewed nil))))
        old (by #(get % "id") (:nodes cur)) new (by #(get % "id") (get snap "nodes"))
        old-e (by edge-id (remove #(or (gone (get % "from")) (gone (get % "to"))) (:edges cur)))
        new-e (by edge-id (get snap "edges"))]
    (vec (concat (for [id (sort gone)] [:node-remove id])
                 (for [[id n] (sort-by key new) :when (not= n (old id))] (onto (node-op n) (old id) n id node-keys))
                 (for [[f t to :as k] (sort (keys old-e)) :when (not (new-e k))] [:edge-remove f (keyword t) to])
                 (for [[[f t to :as k] e] (sort-by key new-e) :when (not= e (old-e k))] (onto (edge-op e) (old-e k) e [f to (keyword t)] edge-keys))))))

(defn import!
  "Bundle `bundle` (`export`'s, read as JSON or EDN) into graph `gid` on this
   server, by `actor` (the importer: an author of the release's diff, so
   another person approves it): the ontology version it names must be
   published HERE with the same hash — for who may not view that ontology the
   graph itself must hold its copy, and is given that one back (`copy-for`: one
   judge for preview and import) —; the graph — made, or brought to the
   snapshot — PINNED to that version in ONE change; then published as a new
   PROPOSED release whose provenance names the source graph, version, hash
   and approvals. → [status body] — publish!'s answer, with :created?.
   `preview`: every check, the guard's too, nothing written — what the import
   would do to the graph as it stands: {:preview true :nodes (it holds)
   :removed :added :changed (of them) :links {:removed (a removed node's links
   to documents too) :added :changed} :ontology (it is pinned to) :source
   {:graph :version :title} :head (the graph's event count)}. `base` — the
   :head the person was asked with —: the graph past it is refused, 409
   :graph-moved with its :head. The graph IS its last release, and that is
   the bundle's: 409 :unchanged, before anything is written; edited since, it
   is brought back to it, and no new release is made: 200, that :version."
  [gid bundle {:keys [actor who preview base]}]
  (let [b (canonical bundle)
        src (get b "source") onto (get b "ontology") snap (get b "snapshot")
        ;; the hash covers the snapshot's top level as `snapshot` makes it: keyword keys
        top (when (map? snap) (into {} (for [[k v] snap] [(keyword k) v])))
        named (get onto "urn")
        ov (when (string? named) (version {:urn named}))
        ;; before the graph's lock; another's hash is no version published here
        {:keys [op refusal]} (when (string? named) (copy-for gid named (when (= (get onto "hash") (:hash ov)) ov)))
        ex (graphs/kg-of gid)
        no (fn [st error text & [more]] [st (merge {:error error :text text} more)])
        already (fn [kg] (let [[lv lh] (first (q "SELECT version, hash FROM versions WHERE graph=? ORDER BY rowid DESC LIMIT 1" gid))]
                           (when (and (= lh (get src "hash")) (= lh (hash-of (as-published kg))))
                             (no 409 :unchanged (str "this release is " gid "'s last one, " lv ", already: nothing is imported") {:last lv}))))]
    (cond
      (not= bundle-format (get b "format")) (no 400 :not-a-bundle (str "a release bundle is {format \"" bundle-format "\" source ontology snapshot approvals}"))
      (not (and (map? src) (map? onto) (sequential? (get snap "nodes")))) (no 400 :not-a-bundle "the bundle lacks its source, ontology or snapshot")
      refusal refusal
      ;; a reference names a vault row of THIS server: foreign data never names one (it would hold it)
      (vault-ref-in snap) (no 422 :personal-values (str "the bundle holds a personal value reference (at " (pr-str (vault-ref-in snap))
                                                        "): personal data never travels in a bundle"))
      (not= (get src "hash") (hash-of top)) (no 400 :bad-hash "the bundle's snapshot does not match its hash: changed after export")
      (not= onto (get snap "ontology")) (no 400 :bad-hash "the bundle's ontology is not the one its snapshot was made on")
      (not (and (= "ontology" (:kind ov)) (= (:hash ov) (get onto "hash"))))
      (no 409 :ontology-missing (str "publish " (get onto "urn") " here first"
                                     (when ov " — the version here has another hash: it is another ontology"))
          {:ontology (get onto "urn")})
      (graphs/demo? gid) (no 403 :read-only "a demo original takes no import")
      (and ex (:ontology-graph? (:kg ex))) (no 409 :not-data (str gid " is an ontology: a release imports into a data graph"))
      (already (:kg ex)) (already (:kg ex))
      :else
      (let [title (get src "title")
            props (cond-> (assoc (second op) :pinned-ontology {:urn (get onto "urn") :hash (:hash ov)})
                    (and (nil? ex) (string? title)) (assoc :title title))
            by (or (some-> actor str) "import")
            ops (fn [kg] (into [[:graph-set props]] (replace-ops kg snap by)))
            now (System/currentTimeMillis)
            ev {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor by :ev/ts now :ev/recorded now :ev/type :change}]
        (if preview
          ;; ONE read: what the import would do, and what the guard says of it, are of the same
          ;; graph — a colleague's edit between two reads was refused as this import's :missing
          (let [look (fn [r ex]
                       (let [kg (:kg ex fold/empty-kg) {:keys [nodes edges]} (snapshot kg) gone (gone-nodes kg snap)
                             ;; a personal value is vaulted by the write, before the guard: no reason to refuse
                             why (first (remove #(= :personal-not-vaulted (:error %)) (:problems (fold/every-problem r (assoc ev :ops (ops kg)) []))))]
                         (if why
                           ;; learning material goes with no import: `:what` names the node that has some
                           [422 (cond-> {:error (dissoc why :op)}
                                  (= :bad-split (:error why)) (assoc :what (some #(when (seq (fold/material-ids kg %)) (get-in kg [:concepts % :title])) (sort gone))))]
                           [200 (merge {:preview true :nodes (count nodes) :head (:events ex 0)
                                        :links (update (replace-counts edge-id edges (get snap "edges")) :removed +
                                                       (count (filter #(and (= :grounded-in (:type %)) (or (gone (:from %)) (gone (:to %)))) (:edges kg))))
                                        :ontology (get onto "urn") :source (select-keys (walk/keywordize-keys src) [:graph :version :title])}
                                       (replace-counts #(get % "id") nodes (get snap "nodes")))])))]
            (or (graphs/with-reader gid #(look % (graphs/kg-of gid)))
                (look (fold/map-reader fold/empty-kg) nil)))
          (do
            ;; ONE lock over the graph read again — another import may have come first —, the write
            ;; and the release made of it: no colleague's edit between them
            (graphs/read-graph
             gid
             (fn [_ g]
               (let [{:keys [kg events] :or {kg fold/empty-kg events 0}} (graphs/kg-of gid)]
                 (or (already kg)
                     (when (and base (not= base events))
                       (no 409 :graph-moved "the graph changed since: ask with preview again" {:head events}))
                     (let [r (binding [graphs/*carrying* true] (graphs/append! gid [(assoc ev :ops (ops kg))] (:seq g) nil (nil? ex)))]
                       (if (:error r)
                         [(or (:status r) 422) r]
                         (let [prov {:source (select-keys (walk/keywordize-keys src) [:graph :version :hash :event-id :at])
                                     :approvals (vec (for [a (get b "approvals") :when (map? a)] (select-keys (walk/keywordize-keys a) [:at :role :auto])))
                                     :imported-by (some-> actor str) :imported-at now}
                               [st body] (publish! gid {:who (or who actor) :note (str "imported: " (get src "graph") " " (get src "version"))
                                                        :provenance prov})]
                           (if (= :unchanged (:error body))   ; its last release again
                             [200 {:graph gid :version (:last body) :hash (get src "hash") :created? false}]
                             [st (cond-> (assoc body :created? (nil? ex)) (= 200 st) (assoc :provenance prov))]))))))))))))))
