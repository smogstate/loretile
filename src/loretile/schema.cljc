(ns loretile.schema
  "Malli schemas for KG-stream events — the one contract, shared by the
   fold (cljc), the UI, and (later) the backend appender. Event vocabulary
   is wiki/Data-Model.md's canonical inventory, KG stream only (M0)."
  (:require #?(:cljs [cljs.reader :as edn] :clj [clojure.edn :as edn])
            [clojure.string :as str]
            [loretile.profile :as profile]
            [malli.core :as m]
            [malli.error :as me]))

;; STORED TEXT READS BACK (2026-12-26): events and a graph's heads are kept as
;; EDN in UTF-8, where a keyword is written bare — one with a space falls apart
;; into two words, and a file holding one could not be read again
;; (fold/unreadable); the rows are JSON, which SQLite reads to 1 000 levels
(def max-depth "How many levels deep a stored value may nest." 100)

(defn leaf
  "The first value in `x`, at any depth and map keys too, that is no
   collection — or is one `room` levels down, never looked into — and that
   `pred` holds of, or nil."
  [pred x room]
  (cond (or (not (coll? x)) (zero? room)) (when (pred x) x)
        (map? x) (reduce-kv (fn [_ k v] (some-> (or (leaf pred k (dec room)) (leaf pred v (dec room))) reduced)) nil x)
        :else (reduce (fn [_ y] (some-> (leaf pred y (dec room)) reduced)) nil x)))

(defn- whole-text?
  "Is `s` the same after a file in UTF-8 — no half of a surrogate pair in it,
   which comes back as «?»? A browser has sent U+FFFD in its place already."
  [s]
  #?(:clj (= s (String. (.getBytes ^String s "UTF-8") "UTF-8")) :cljs true))

(defn- reads-back?
  "Is keyword `k`, written as text, read as `k` again? The plain ones by their
   letters (an import of 40 000 nodes: 0.3 s, where reading its text back took
   4 s), any other — dots, umlauts, a digit first — by the reader itself, but
   for the four marks it takes in a word and the browser's takes for a space.
   The store is the server's: what its reader takes and the browser's does
   not, a second «/», is an id here too."
  [k]
  (let [k #?(:clj k :cljs (keyword (str/replace (subs (str k) 1) #"/(?=.*/)" "_")))
        s (subs (str k) 1)]
    (or (some? (re-matches #"[A-Za-z][A-Za-z0-9_-]*(/[A-Za-z][A-Za-z0-9_-]*)?" s))
        (and (not (re-find #"[\u00a0\u2007\u202f\ufeff]" s))
             (whole-text? s)
             (= k (try (edn/read-string (pr-str k)) (catch #?(:clj Exception :cljs :default) _ nil)))))))

(defn unstorable
  "The first thing in op or event `x` that its stored text would not give
   back: a keyword — a relation, a type, a field's name — that does not read
   back (`reads-back?`), a symbol (nothing here writes one: a word fallen off
   an id reads as one), a text with half of a surrogate pair, or a collection
   deeper than `max-depth` under an op's own three levels (op, fields,
   properties) — or nil."
  [x]
  (leaf #(cond (string? %) (not (whole-text? %))
               (keyword? %) (not (reads-back? %))
               :else (or (symbol? %) (coll? %)))
        x (+ 3 max-depth)))

;; GRAPH IDS ARE URNs (Denis 2026-11-30):
;; urn:<namespace>:<part>[:<part>…] — the namespace as RFC 8141's NID (2–32
;; lower-case letters, digits, hyphens), each part letters, digits and . _ ~ -
;; (no «/»: an id sits in a URL path). Browser and server check the same rule.
(def graph-id-re #"urn:[a-z0-9][a-z0-9-]{0,30}[a-z0-9](?::[A-Za-z0-9._~-]+)+")

(defn- urn? [s] (boolean (and (string? s) (<= (count s) 255) (re-matches graph-id-re s))))

;; A VERSIONED URN (wiki/Ontology-Includes.md § 2.0a): a last part shaped like a
;; version names one published version of the ontology the rest names (its
;; BASE URN, the namespace of its names) — so no graph's own URN ends in one
(def ^:private version-part #"(.*):(\d+\.\d+\.\d+)")

(defn versioned-urn?
  "Is `s` a URN naming one published version — `urn:…:flow:1.3.0`?"
  [s]
  (boolean (and (urn? s) (re-matches version-part s))))

(defn urn-base
  "The base URN of a versioned URN (`urn:…:flow:1.3.0` → `urn:…:flow`); any
   other string as it is."
  [s]
  (or (when (versioned-urn? s) (second (re-matches version-part s))) s))

(defn urn-version "The version a versioned URN names (\"1.3.0\"), or nil." [s]
  (when (versioned-urn? s) (nth (re-matches version-part s) 2)))

(defn graph-id?
  "Is `s` a graph id — a URN by the rule above, at most 255 chars, whose
   last part is no version (`versioned-urn?`)?"
  [s]
  (and (urn? s) (not (versioned-urn? s))))

(defn demo-id "The demo graph of `slug` (guide, platform …)." [slug] (str "urn:loretile:demo:" slug))

(defn pack-id
  "The shipped pack `n` (core): an ontology of declarations others include
   (wiki/Ontology-Includes.md § 2.6), seeded with its version, read-only."
  [n]
  (str "urn:loretile:pack:" n))

(defn pack? [id] (let [p (pack-id "")] (= p (subs (str id) 0 (min (count (str id)) (count p))))))

(defn model-id
  "A CORE ontology of the assistant's own (`session`: a sitting's memory,
   wiki/Harness.md § 3.2) — shipped, seeded always, read-only; no example,
   so never in the Graphs view."
  [slug]
  (str "urn:loretile:model:" slug))

(defn core-model? [id] (let [p (model-id "") s (str id)] (= p (subs s 0 (min (count s) (count p))))))

(defn session-id?
  "Is `id` a SESSION graph (urn:loretile:session:<id>) — a sitting's memory,
   kept in the sessions database, never in the Graphs view?"
  [id]
  (let [p "urn:loretile:session:" s (str id)] (and (> (count s) (count p)) (= p (subs s 0 (count p))))))

(defn shipped?
  "Is graph `id` one the server ships and seeds — a demo original, a pack or
   a core ontology? Read-only: only the seeding writes it."
  [id]
  (let [d (demo-id "") s (str id)]
    (or (pack? s) (core-model? s) (= d (subs s 0 (min (count s) (count d)))))))

(def level [:enum :novice :apprentice :professional])
;; node types and relations come from the graph's model (wiki/Profiles.md):
;; the shape here is open (:keyword) and the GUARD checks ids against the
;; graph's profile — `loretile.profile` holds the schema of a profile
(def edge-type :keyword)
(def node-kind :keyword)
(def object-kind [:enum :explanation :worked-example :diagram :video :audio :interactive :reading])
;; :exercise = an item whose answer is EXECUTED (wiki/Exercises.md); its spec:
;; {:stem :setup :solution :schema? :ordered?} — runtime is PGlite for now
;; links BETWEEN learning objects (2026-10-07, after looking at Онто's typed
;; relations): from → to reads «from is an example OF to», «from is a simpler
;; version OF to», «read from AFTER to». Within one topic (the guard).
(def object-link-type [:enum :example-of :simpler-of :follows])
(def object-link [:map [:from :string] [:to :string] [:type object-link-type]])
(def item-kind [:enum :single-choice :multi-choice :order :match :cloze :numeric :scenario :explain-back :exercise])
(def provenance [:enum :authored :llm-drafted :inferred-from-data])
;; :drafted = LLM-drafted, curator-accepted (review A4); :generated = unreviewed variant
(def origin [:enum :authored :oer :drafted :generated])

(def ^:private max-ms "The last moment a date holds (JavaScript's Date), in ms; minus it, the first." 8640000000000000)
(defn instant? "Is `x` a time in ms that a date can hold?" [x] (and (int? x) (<= (- max-ms) x max-ms)))
(def ^:private instant [:int {:min (- max-ms) :max max-ms}])

(defn timed
  "Event `e` as a log holds it, a time that is no `instant?` — taken in before
   2026-12-25 — read as absent: when it was taken in, else 1970."
  [{:ev/keys [ts recorded] :as e}]
  (cond-> e
    (not (instant? recorded)) (dissoc :ev/recorded)
    (not (instant? ts)) (assoc :ev/ts (if (instant? recorded) recorded 0))))

(def base
  "Every event carries these (:ev/type is added per event by `ev`)."
  [:map
   [:ev/id :string]
   [:ev/ns :string]                 ; namespace (team) — the KG stream key
   [:ev/actor :string]
   [:ev/ts instant]
   [:ev/recorded {:optional true} instant]])   ; when this log took it in

(defn ev [type & kvs]
  (into base (cons [:ev/type [:= type]] (map vec (partition 2 kvs)))))

(def concept-payload
  [:map
   [:id :string]
   [:title :string]
   [:definition :string]
   [:kind {:optional true} node-kind]
   [:tags {:optional true} [:vector :string]]
   [:evidence {:optional true} :string]        ; source quote the proposal rests on
   [:source-id {:optional true} :string]])     ; on accept the fold adds concept→source grounded-in

(def edge-payload
  [:map
   [:from :string] [:to :string]
   [:type edge-type]
   [:provenance provenance]
   [:justification {:optional true} :string]
   ;; the model said the source does NOT state this link — its own inference,
   ;; accepted by a person. An agent reading the graph is told (2026-10-21)
   [:inferred? {:optional true} :boolean]
   ;; requires only: depth the prerequisite is needed at; absent = the
   ;; dependent's own level (review A1)
   [:min-level {:optional true} level]])

;; a learning object's picture (2026-12-04, the guide demo): a SAME-ORIGIN
;; path under the app's own static img/ or demo/ (public/, served beside the
;; app) — no scheme, no host, no «..» or hidden segment — so no graph makes a
;; reader's browser fetch from elsewhere. Checked by the guard with the shape.
;; An add-on's course names its own verified media under addon-media/<add-on>/
;; (server/…/packages.clj serves them there, same-origin). :media-alt is the
;; picture's words in the object's locale (else the topic's title);
;; :media-still a still of an animation, shown under prefers-reduced-motion.
(def media-ref-re #"^(?:img|demo|addon-media)/(?:[A-Za-z0-9_-][A-Za-z0-9._-]*/)*[A-Za-z0-9_-][A-Za-z0-9._-]*\.(?:png|jpe?g|webp|gif|mp4)$")

(def object-payload
  [:map
   [:id :string] [:concept-id :string]
   [:kind object-kind] [:level level] [:locale :string]
   [:origin origin]
   ;; for whom (open role tags, org vocabulary); empty/absent = general.
   ;; Orthogonal to :level (how deep) and :namespace (who wrote it)
   [:audience {:optional true} [:set :string]]
   [:text {:optional true} :string]
   [:media-ref {:optional true} [:re media-ref-re]]
   [:media-alt {:optional true} :string]
   [:media-still {:optional true} [:re media-ref-re]]
   [:grounded-in {:optional true} :string]     ; source id
   [:anchor {:optional true} :string]])        ; where in it: "p12" (page) or a heading slug

(def item-payload
  [:map
   [:id :string]
   [:primary-concept-id :string]
   [:secondary-concept-ids {:optional true} [:vector :string]]
   [:level level] [:kind item-kind]
   [:origin {:optional true} origin]           ; :drafted = bench draft a curator accepted (2026-10-02)
   [:locale :string]                           ; the stem is in a language (review B5)
   [:spec :map]                                ; typed per kind; widget renders this
   [:template-id {:optional true} :string]])

(def change-op
  [:or
   [:tuple [:= :graph-set] [:map-of :keyword :any]]
   [:tuple [:= :node-set] :string [:map-of :keyword :any]]
   [:tuple [:= :node-remove] :string]
   [:tuple [:= :edge-set] :string :keyword :string [:map-of :keyword :any]]
   [:tuple [:= :edge-remove] :string :keyword :string]])

(defn op-explain
  "Why `op` is not one of a change's operations (humanized), or nil."
  [op]
  (when-not (m/validate change-op op) (me/humanize (m/explain change-op op))))

(def course-payload
  [:map [:id :string] [:title :string]
   [:targets [:vector [:tuple :string level]]]
   [:locale {:optional true} :string]           ; which pools/objects it deals
   [:pass-threshold {:optional true} :int]      ; overall %, wiki/MVP.md
   [:diagnostic-items {:optional true} :int]
   [:final-items {:optional true} :int]
   [:series {:optional true} :string]
   ;; the relation the course orders its topics by (prerequisites first;
   ;; :none — chosen without one) and the one its parts are read from —
   ;; stored at publish; absent = the graph's ordering relation, and no
   ;; parts (fold/course-order)
   [:order {:optional true} :keyword]
   [:part {:optional true} :keyword]])

;; a COMPETENCY QUESTION: what the graph must be able to answer. Its :pattern
;; is the query that answers it — a relation from a node type — so the fold
;; can CHECK it over the graph, not a model
(def cq-payload
  [:map [:id :string] [:question :string]
   ;; or a QUERY (loretile.query, 2026-12-19): the nodes it returns are where
   ;; the graph is silent — the server counts it; checked against the ontology at the write
   [:query {:optional true} [:string {:min 1 :max 4000}]]
   [:pattern {:optional true}
    ;; :inverse? = the node is the relation's `to` end («who performs X?»)
    [:map [:relation :keyword] [:from-type {:optional true} :keyword]
     [:inverse? {:optional true} :boolean]]]])

(def class-schemas
  "What a node of each class must hold (wiki/Property-Graph.md, the learning
   slice): checked on the node as it would stand after a node-set."
  {:object object-payload
   :item item-payload
   :source [:map [:id :string] [:title :string] [:ref {:optional true} :string]]
   :question [:map [:id :string] [:concept-id :string] [:question :string] [:answer {:optional true} :string]]
   :course course-payload
   :cq cq-payload})

(defn node-problem
  "Why a node of class `cls` does not hold its shape, or nil."
  [cls m]
  (when-let [s (class-schemas cls)]
    (when-not (m/validate s m) (some-> (m/explain s m) me/humanize))))

(defn object-link-type? [t] (m/validate object-link-type t))

(def events
  {;; THE PROPERTY-GRAPH CORE (wiki/Property-Graph.md): the ONE event, a list
   ;; of operations applied atomically and guarded together. Meaning lives in
   ;; properties; a node's `:is` names its class (absent = an ordinary node).
   ;; Every graph names its ontology in `:ontology`: absent = none yet (no
   ;; node accepted), "ontology" = the built-in one for describing vocabularies,
   ;; any other = a graph of the set, carried as `:ontology-copy` at
   ;; `:ontology-version`. A nil value removes a property. `:edit` marks an
   ;; edit's level for publish and pin. `:ev/base`: the graph's event count
   ;; the change was made against (a card proposed then, ops/based) — the
   ;; guard refuses it when what it writes changed since (fold/stale-problems).
   :change (conj (ev :change :ops [:vector {:min 1} change-op])
                 [:edit {:optional true} [:enum :patch :material]]
                 [:ev/base {:optional true} [:int {:min 1}]])})

(defn valid? [e] (when-let [s (get events (:ev/type e))] (m/validate s e)))

(defn explain [e]
  (if-let [s (get events (:ev/type e))]
    (some-> (m/explain s e) me/humanize)
    {:ev/type ["unknown event type"]}))
