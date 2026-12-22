(ns loretile.server.includes
  "POST /api/graph/include (wiki/Ontology-Includes.md § 2.4, slice 2): an
   ontology graph A includes, re-pins or drops PUBLISHED versions of other
   ontologies. The snapshots are read BEFORE A's lock (`versions/version`,
   never B's head); the change is built under it on A as it stands
   (`graphs/patch!` with a build — `fold/include-ops`) and judged by the
   guard with `fold/*including*` bound, the only writer of the marks and
   pins. Several in one request («Update all»). `preview` writes nothing: A's
   problems, and what each data graph on A would refuse of A's new copy. The
   data graphs are synced by the server after the write (graphs/sync-later!)."
  (:require [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.profile :as profile]
            [loretile.schema :as schema]
            [loretile.server.graphs :as graphs]
            [loretile.server.versions :as versions]))

(defn problem-text
  "A guard refusal of an include in English words (the app says its own)."
  [{:keys [error detail]}]
  (let [q profile/qname
        edge (fn [[a b t]] (str a " —" (q t) "→ " b))]
    (case error
      :include-in-use (str "still used by the ontology's own declarations: "
                           (str/join ", " (concat (map edge (:edges detail)) (map #(str "question " %) (:questions detail)))))
      :include-prefix-taken (str "the prefix «" (first detail) "» would name more than one ontology: " (str/join ", " (second detail)))
      :include-diamond (str "two versions of " (first detail) " would be included (" (str/join ", " (second detail)) ") — update them together")
      :include-cycle (str "an ontology cannot include itself (through " detail ")")
      :include-model-first "the ontology's own model fails its check: fix it first"
      :include-bad-name (str "an included name is not under its ontology's prefix: " (pr-str detail))
      :include-edge-taken (str "an included link would land on one of the ontology's own: " (edge detail))
      :included-read-only "only an include changes what an include wrote"
      (:bad-model :bad-profile) (str "the ontology would fail its model check: " (str/join "; " (map pr-str (take 3 (if (sequential? detail) detail [detail])))))
      (str (if (keyword? error) (name error) error) ": " (pr-str detail)))))

(defn- with-text [p] (assoc (select-keys p [:error :detail]) :text (problem-text p)))

(def ^:private data-cap "Data graphs a preview judges." 20)
(def ^:private problem-cap "Problems a preview lists per data graph." 10)

(defn- data-problems
  "What each data graph on `gid` would refuse of copy op `op` (the ontology
   as the change leaves it, `after`) — the guard's migration branch, every
   problem, capped; only those with any."
  [gid after op visible?]
  (let [plan (fold/rename-plan (fold/relation-renames after) op)]
    (vec (for [d (take data-cap (filter visible? (graphs/data-graphs-of gid)))
               :let [k (when (seq plan) (:kg (graphs/kg-of d)))
                     e {:ev/id (str (random-uuid)) :ev/ns d :ev/actor graphs/sync-actor :ev/ts (System/currentTimeMillis)
                        :ev/type :change :ops (fold/sync-ops k op plan)}
                     ps (graphs/with-reader d #(:problems (fold/every-problem % e [])))]
               :when (seq ps)]
           {:graph d :problems (mapv #(assoc (select-keys % [:error :detail]) :text (problem-text %)) (take problem-cap ps))}))))

(defn include!
  "Graph `gid` (an ontology) moves its includes: `includes` [{:urn
   versioned-URN :prefix?}], `remove` [base URN …], `preview`; `actor` writes
   it; `visible?` (a graph id → may the caller view it; signed in, their
   role) bounds the data graphs the answer names. → [status body]: 200 {:graph :includes :head :synced [data graph …]}
   (preview: {:graph :includes :problems [..] :data [{:graph :problems}]});
   400 a body that names no version, 404 an unpublished one, 422 the guard's
   refusal {:error :problems [{:error :detail :text}]}."
  [gid {:keys [includes remove preview actor visible?] :or {visible? (constantly true)}}]
  (let [asks (when (sequential? includes) includes)
        removes (when (sequential? remove) (mapv str remove))
        no (fn [st error text] [st {:error error :text text}])
        h (graphs/heads gid)]
    (cond
      (not (or (nil? includes) asks)) (no 400 :bad-request ":includes is a list of {urn prefix?}")
      (not (or (nil? remove) removes)) (no 400 :bad-request ":remove is a list of base URNs")
      (some #(not (and (map? %) (schema/versioned-urn? (str (:urn %))))) asks)
      (no 400 :bad-request "each include names a published version by its URN: urn:…:name:1.3.0")
      (and (empty? asks) (empty? removes)) (no 400 :bad-request "include or remove something")
      (nil? h) (no 404 :no-graph (str "no graph " gid))
      (not (:ontology-graph? h)) (no 400 :not-ontology "only an ontology graph includes another")
      :else
      ;; the published snapshots, read before A's lock
      (let [found (for [{:keys [urn prefix]} asks] [urn prefix (versions/version {:urn (str urn)})])
            missing (first (filter (fn [[_ _ v]] (not (= "ontology" (:kind v)))) found))]
        (if missing
          (no 404 :no-version (str "no published version of an ontology " (first missing)))
          (let [adds (vec (for [[urn prefix v] found]
                            {:urn (str urn) :prefix (some-> prefix str not-empty) :hash (:hash v) :snapshot (:snapshot v)}))
                now (System/currentTimeMillis)
                e {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor (str (or actor "include")) :ev/ts now :ev/recorded now :ev/type :change}
                built (volatile! nil)
                build (fn [kg] (vreset! built (fold/include-ops kg adds removes)))]
            (if preview
              (let [{:keys [kg]} (graphs/kg-of gid)
                    {:keys [ops includes]} (build kg)
                    ev (assoc e :ops ops)
                    ps (binding [fold/*including* true] (graphs/with-reader gid #(:problems (fold/every-problem % ev []))))
                    after (fold/apply-event kg ev)
                    op (when (empty? ps) (fold/ontology-copy-op after gid (str "preview-" now)))]
                [200 (cond-> {:graph gid :includes includes :problems (mapv with-text ps)}
                       op (assoc :data (data-problems gid after op visible?)))])
              (let [r (binding [fold/*including* true]
                        (graphs/patch! gid e nil false (fn [{:keys [kg]}] (:ops (build @kg)))))]
                (cond
                  (map? (:error r)) [422 {:error :refused :problems [(with-text (:error r))]}]
                  (:status r) [(:status r) {:error (:error r) :text (str (:error r))}]
                  :else [200 {:graph gid :includes (:includes @built) :head (:head r)
                              :synced (filterv visible? (graphs/data-graphs-of gid))}])))))))))
