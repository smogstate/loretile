(ns loretile.server.demos
  "The demo graphs (kg/demo, served as public/demo/), seeded at start while
   [:app :demos] is on: each demo the server lacks and never deleted (a demo
   added in a later release reaches a database that already holds graphs;
   one an operator deleted stays gone; one seeded from another shipped log —
   a release changed it — is replaced, `seed!`) — its log in
   [:app :demos-locale] becomes a server graph urn:loretile:demo:<slug>, appended like any
   POST — judged by the guard, projected. Everyone shares them, READ-ONLY
   (graphs/demo?: only this seeding writes them); a person opening one gets
   their own copy (POST /api/graph/copy, the browser's sync/open-demo!). Their titles
   are the UI's own (:ui/demo-*-t): the log stays as the generator wrote it.
   A data demo names its ontology graph in its first op ([:graph-set
   {:ontology <a demo id>}]) and gets that graph's copy as seeded — the
   append fills it in (`fold/bound`): the copy is the fold's to compute,
   never the generator's.
   «Обучение», the Learning model (urn:loretile:demo:learning-model), is
   seeded ALWAYS when absent — demos on or off, the database empty or not:
   courses and the graphs written before models existed bind to it.

   PACKS (wiki/Ontology-Includes.md § 2.6, slice 5): ontologies of
   declarations others include, urn:loretile:pack:<name> from
   kg/demo/pack-<name>.<locale>.edn — seeded FIRST and ALWAYS, demos on or
   off (a pack is no example: an ontology including it needs it on every
   server), read-only like a demo original, and their VERSION (the log's
   graph property :pack-version) published at seed — and a demo's whose log
   names a :shipped-version («Lending»: its ontology 1.0.0, then its
   definitions' release r1, `publish-shipped!`). A shipped log may carry
   an include INTENT, [:graph-set {:includes [\"urn:loretile:pack:core:1.1.0\"]}],
   expanded at seed into the real include change (`fold/include-ops` from the
   published snapshot) — the builders never compute a hash. A graph's seed
   fingerprint chains those of its model and of the packs it includes: a
   re-seeded pack re-seeds its includers.
   An OPTIONAL pack (`optional-packs`: «FIBO: credit risk») is domain content,
   seeded the same way but only where [:app :packs] names it; dropped from
   the setting, the graph stays and is no longer refreshed.

   ADD-ONS CARRY THEIR OWN (`loretile.server.packages`): the core ships only
   general content — Core, the Learning model, the examples, the guide. An
   add-on's packs, demos and courses come from the add-on and are seeded
   through `seed-log!`, the same read-only path."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log passed-over]]
            [loretile.server.scenes :as scenes]
            [loretile.server.versions :as versions]
            [loretile.fold :as fold]
            [loretile.schema :as schema]))

;; an ontology before the data graphs on it (kg/demo/build_platform.py,
;; build_learning_model.py, build_lending.py); a model no data demo uses goes anywhere (build_business_model.py)
(def slugs ["learning-model" "platform-model" "platform" "guide" "business-model"])

;; demos a release no longer ships (2026-12-24: the three example courses —
;; Loretile ships its own, the guide): `retire!` deletes each one THE CORE seeded
(def retired ["sql" "infosec" "vineyard"])

;; shipped packs, before everything that may include them — a pack before the packs
;; including it (kg/demo/build_pack_core.py)
(def packs ["core"])

;; shipped packs seeded only where [:app :packs] names them — domain content, not
;; every installation's (kg/demo/build_pack_fibo.py: «FIBO: credit risk»)
(def optional-packs ["fibo-credit"])

(defn- packs-on
  "Core, then each optional pack the installation turns on, in `optional-packs`' order."
  []
  (concat packs (filter (set (config/get-in-config [:app :packs])) optional-packs)))

;; the core's own ontologies (urn:loretile:model:<slug>): seeded ALWAYS, demos on
;; or off, read-only; the session's memory (kg/demo/build_session_model.py), file <slug>-model
(def core-models ["session"])

(defn core-ids
  "The graphs the core itself ships: no add-on's package may take one's id."
  []
  (set (concat (map schema/pack-id (concat packs optional-packs)) (map schema/demo-id slugs) (map schema/model-id core-models))))

(defn- read-log [text]
  (into [] (comp (remove #(or (str/blank? %) (str/starts-with? % ";"))) (map edn/read-string))
        (str/split-lines text)))

(defn- seed-one!
  "A refusal throws into an empty database (a broken demo log — smoke and the
   tests see it) and is only logged into one that holds graphs (a data demo
   whose model an operator deleted): a start never fails over a demo."
  [gid evs strict?]
  (let [r (binding [graphs/*seeding* true fold/*including* true] (graphs/append! gid evs 0))]
    (cond
      (not (:error r)) (do (log "demo graph" gid "seeded:" (:stored r) "events") gid)
      strict? (throw (ex-info (str "demo " gid " was refused: " (pr-str r)) {}))
      :else (do (log "demo graph" gid "not seeded:" (pr-str r)) nil))))

(defn- replace-one!
  "An original seeded from another shipped log than this one: replaced
   (`graphs/replace!`). Refused — logged, the stored one kept."
  [gid evs]
  (let [r (binding [graphs/*seeding* true fold/*including* true] (graphs/replace! gid evs))]
    (if (:error r)
      (do (log "demo graph" gid "not replaced, the stored one kept:" (pr-str r)) nil)
      (do (log "demo graph" gid "replaced:" (:stored r) "events") gid))))

(defn- intents
  "The versioned URNs a shipped log's include intents name, in order."
  [evs]
  (vec (for [e evs [op a] (:ops e) :when (and (= :graph-set op) (map? a))
             u (:includes a) :when (string? u)]
         u)))

(defn expand-intents
  "`evs` with each include INTENT — a graph-set whose :includes are versioned
   URNs — turned into the real include change: `fold/include-ops` on the graph
   as the log stands before it, from each version's published snapshot. A
   version not published → {:error}."
  [evs]
  (loop [[e & more] evs kg fold/empty-kg out []]
    (if-not e
      out
      (let [ops (:ops e)
            intent? (fn [[op a]] (and (= :graph-set op) (map? a) (seq (:includes a)) (every? string? (:includes a))))]
        (if-not (some intent? ops)
          (recur more (fold/apply-event kg e) (conj out e))
          (let [res (reduce (fn [acc [op a :as o]]
                              (if-not (intent? o)
                                (update acc :ops conj o)
                                (let [vs (for [u (:includes a)] [u (versions/version {:urn u})])]
                                  (if-let [[u] (first (remove #(= "ontology" (:kind (second %))) vs))]
                                    (reduced {:error (str "include intent: no published version " u)})
                                    (let [{built :ops} (fold/include-ops (fold/apply-event kg (assoc e :ops (:ops acc)))
                                                                         (vec (for [[u v] vs] {:urn u :hash (:hash v) :snapshot (:snapshot v)})) [])
                                          rest-a (dissoc a :includes)]
                                      (update acc :ops into (concat (when (seq rest-a) [[:graph-set rest-a]]) built)))))))
                            {:ops []} ops)]
            (if (:error res)
              res
              (let [e2 (assoc e :ops (:ops res))]
                (recur more (fold/apply-event kg e2) (conj out e2))))))))))

(defn- publish-shipped!
  "A pack's version (:pack-version) or a demo's (:shipped-version — an
   ontology's semver, a data graph's first release «r1»: its releases are
   counted), as its log names it, published from the graph as seeded — once:
   the same declarations again answer «unchanged». A demo's DATA graph is
   published after its ontology (`slugs`' order), so its release's ontology
   pin holds (E20): «Lending»'s definitions are Flow's release r1 on the
   lending ontology 1.0.0. A changed shipped ontology needs a greater
   version, as a pack does."
  [gid evs]
  (when-let [v (some (fn [e] (some (fn [[op a]] (when (= :graph-set op) (or (:pack-version a) (:shipped-version a)))) (:ops e))) (reverse evs))]
    (let [[st body] (binding [graphs/*seeding* true] (versions/publish! gid {:version v :who "seed" :note "shipped"}))]
      (if-not (or (= 200 st) (= :unchanged (:error body)))
        (log "shipped graph" gid "version" v "not published:" (:text body))
        ;; a shipped release is approved by «loretile» itself (E11): nobody's change to check
        (when-let [rv (or (:version body) (:last body))] (versions/approved! gid rv "loretile"))))))

(defn- sha256 [^String s]
  (format "%064x" (BigInteger. 1 (.digest (java.security.MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8")))))

(defn seed-filters-of!
  "Graph `gid`'s shipped filters, `text` one map a line ({:id :title {:ru :de
   :en} :text}), seeded under it in `loc` (`scenes/seed-filters!`: an unedited
   one follows a release, an edited one is left, a deleted one stays gone).
   Its id in the table is <slug>.<id>."
  [gid slug text loc]
  (scenes/seed-filters! gid (for [m (read-log text)]
                              {:id (str slug "." (:id m)) :title (or (get-in m [:title (keyword loc)]) (get-in m [:title :en])) :text (:text m)})))

(defn- seed-filters!
  "Each demo ontology's shipped filters (kg/demo/<slug>.filters.edn)."
  [dir loc]
  (doseq [s slugs
          :let [f (io/file dir (str s ".filters.edn")) gid (schema/demo-id s)]
          :when (and (.isFile f) (graphs/exists? gid))]
    (passed-over (str "demo graph " gid ": its filters") #(seed-filters-of! gid s (slurp f :encoding "UTF-8") loc))))

(defn seed-log!
  "Shipped log `text` as graph `gid`: seeded when the server lacks it,
   REPLACED when its fingerprint — `tag` (who ships it: \"\" the core,
   \"addon:<name>:\" an add-on) and a hash of the text and the stored
   fingerprints of its model and of the packs it includes (a model replaced:
   the graphs on it take its new copy) — differs from the one kept when it was
   last written. Refused into an empty database (`strict?`) it throws, else
   it is logged. → `gid` when written, else nil."
  [gid text strict? tag]
  (let [st (graphs/event-store)
        shipped (read-log text)
        model (some (fn [[op a]] (when (= :graph-set op) (:ontology a))) (:ops (first shipped)))
        fp-of #(when % (events/demo-log st %))
        fp (str tag (sha256 (apply str text (fp-of model) (map #(fp-of (schema/urn-base %)) (intents shipped)))))
        stale? (or (not (graphs/exists? gid)) (not= fp (events/demo-log st gid)))
        evs (when stale? (expand-intents shipped))
        written (cond
                  (not stale?) nil
                  (:error evs) (if strict? (throw (ex-info (str "demo " gid ": " (:error evs)) {}))
                                   (do (log "demo graph" gid "not seeded:" (:error evs)) nil))
                  (not (graphs/exists? gid)) (seed-one! gid evs strict?)
                  :else (replace-one! gid evs))]
    (when written (events/put-demo-log! st gid fp))
    ;; publish on EVERY seed, not only when written: a version refused once (an older core's
    ;; semver check) must be published by the next start, though the graph is unchanged —
    ;; the same declarations answer «unchanged», so this costs a snapshot and writes nothing
    (when (or written (graphs/exists? gid)) (publish-shipped! gid shipped))
    written))

(defn- retire!
  "Each `retired` demo the core seeded (its fingerprint not an add-on's —
   test/lib/app.js's fake add-on seeds the SQL and vineyard fixtures under the
   same ids) deleted for good (`graphs/delete!`: its id answers 410 and is
   never seeded again; refused while another graph has it as its ontology —
   logged, kept). A person's duplicate is their own graph under its own id,
   untouched. Once: a deleted one is gone at the next start."
  [st]
  (doseq [s retired
          :let [gid (schema/demo-id s) fp (events/demo-log st gid)]
          :when (and (graphs/exists? gid) (not (str/starts-with? (str fp) "addon:")))]
    (passed-over (str "retired demo " gid)
                 #(let [r (graphs/delete! gid)]
                    (log "retired demo" gid (if (:deleted r) "deleted" (str "kept: " (:error r))))))))

(defn seed!
  "Demos on, every demo of `slugs` (the Learning model always): seeded when
   the server lacks it and never deleted; REPLACED when it was seeded from
   another shipped log — the file's fingerprint (its text, and its model's
   fingerprint when its model is a demo: a model replaced, the graphs on it
   take its new copy) differs from the one kept when it was last written, or
   none was kept (a database from before fingerprints). Since 0.107.0 nobody
   edits an original (read-only, nothing copies it unasked) and progress
   lives in browsers: replacing one loses nothing; its saved views stay.
   Then each demo ontology's SHIPPED FILTERS (`seed-filters!`). First, the
   demos a release retired go (`retire!`).
   → the ids seeded or replaced."
  []
  (when (graphs/configured?)
    (let [st (graphs/event-store)
          gone (events/deleted-ids st)
          strict? (and (empty? (events/graph-ids st)) (empty? gone))
          on? (config/get-in-config [:app :demos])
          loc (config/get-in-config [:app :demos-locale])
          dir (io/file (config/get-in-config [:server :public-dir]) "demo")]
      (retire! st)
      (loop [[[gid file always?] & more] (concat (for [p (packs-on)] [(schema/pack-id p) (str "pack-" p) true])
                                                 (for [m core-models] [(schema/model-id m) (str m "-model") true])
                                                 (for [s slugs] [(schema/demo-id s) s (= s "learning-model")]))
             done []]
        (if-not gid
          (do (seed-filters! dir loc) done)
          (let [f (io/file dir (str file "." loc ".edn"))]
            (if-not (and (or on? always?) (not (gone gid)) (.isFile f))
              (recur more done)
              (let [seed #(seed-log! gid (slurp f :encoding "UTF-8") strict? "")]
                ;; into an empty database a broken shipped log stops the start (`seed-one!`); into one that holds graphs nothing does
                (recur more (cond-> done (if strict? (seed) (passed-over (str "demo graph " gid) seed)) (conj gid)))))))))))
