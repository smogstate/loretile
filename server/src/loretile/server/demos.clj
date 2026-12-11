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
   courses and the graphs written before models existed bind to it."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.fold :as fold]
            [loretile.schema :as schema]))

;; an ontology before the data graphs on it (kg/demo/build_platform.py,
;; build_learning_model.py); a model no data demo uses goes anywhere (build_business_model.py)
(def slugs ["learning-model" "sql" "infosec" "vineyard" "platform-model" "platform" "guide" "business-model"])

(defn- read-log [text]
  (into [] (comp (remove #(or (str/blank? %) (str/starts-with? % ";"))) (map edn/read-string))
        (str/split-lines text)))

(defn- seed-one!
  "A refusal throws into an empty database (a broken demo log — smoke and the
   tests see it) and is only logged into one that holds graphs (a data demo
   whose model an operator deleted): a start never fails over a demo."
  [gid evs strict?]
  (let [r (binding [graphs/*seeding* true] (graphs/append! gid evs 0))]
    (cond
      (not (:error r)) (do (log "demo graph" gid "seeded:" (:stored r) "events") gid)
      strict? (throw (ex-info (str "demo " gid " was refused: " (pr-str r)) {}))
      :else (do (log "demo graph" gid "not seeded:" (pr-str r)) nil))))

(defn- replace-one!
  "An original seeded from another shipped log than this one: replaced
   (`graphs/replace!`). Refused — logged, the stored one kept."
  [gid evs]
  (let [r (binding [graphs/*seeding* true] (graphs/replace! gid evs))]
    (if (:error r)
      (do (log "demo graph" gid "not replaced, the stored one kept:" (pr-str r)) nil)
      (do (log "demo graph" gid "replaced:" (:stored r) "events") gid))))

(defn- sha256 [^String s]
  (format "%064x" (BigInteger. 1 (.digest (java.security.MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8")))))

(defn seed!
  "Demos on, every demo of `slugs` (the Learning model always): seeded when
   the server lacks it and never deleted; REPLACED when it was seeded from
   another shipped log — the file's fingerprint (its text, and its model's
   fingerprint when its model is a demo: a model replaced, the graphs on it
   take its new copy) differs from the one kept when it was last written, or
   none was kept (a database from before fingerprints). Since 0.107.0 nobody
   edits an original (read-only, nothing copies it unasked) and progress
   lives in browsers: replacing one loses nothing; its saved views stay.
   → the ids seeded or replaced."
  []
  (when (graphs/configured?)
    (let [st (graphs/event-store)
          gone (events/deleted-ids st)
          strict? (and (empty? (events/graph-ids st)) (empty? gone))
          on? (config/get-in-config [:app :demos])
          loc (config/get-in-config [:app :demos-locale])
          dir (io/file (config/get-in-config [:server :public-dir]) "demo")]
      (loop [[slug & more] slugs fps {} done []]
        (if-not slug
          done
          (let [gid (schema/demo-id slug)
                f (io/file dir (str slug "." loc ".edn"))]
            (if-not (and (or on? (= slug "learning-model")) (not (gone gid)) (.isFile f))
              (recur more fps done)
              (let [text (slurp f :encoding "UTF-8")
                    evs (read-log text)
                    model (some (fn [[op a]] (when (= :graph-set op) (:ontology a))) (:ops (first evs)))
                    fp (sha256 (str text (get fps model)))
                    written (cond
                              (not (graphs/exists? gid)) (seed-one! gid evs strict?)
                              (not= fp (events/demo-log st gid)) (replace-one! gid evs))]
                (when written (events/put-demo-log! st gid fp))
                (recur more (assoc fps gid fp) (cond-> done written (conj written)))))))))))
