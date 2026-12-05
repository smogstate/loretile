(ns loretile.server.demos
  "The demo graphs (kg/demo, served as public/demo/), seeded ONCE: when
   [:app :demos] is on and the database never held a graph, each demo log in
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
;; build_learning_model.py)
(def slugs ["learning-model" "sql" "infosec" "vineyard" "platform-model" "platform" "guide"])

(defn- read-log [f]
  (into [] (comp (remove #(or (str/blank? %) (str/starts-with? % ";"))) (map edn/read-string))
        (str/split-lines (slurp f :encoding "UTF-8"))))

(defn- seed-one! [dir loc slug]
  (let [f (io/file dir (str slug "." loc ".edn"))
        gid (schema/demo-id slug)]
    (when (.isFile f)
      (let [r (binding [graphs/*seeding* true] (graphs/append! gid (read-log f) 0))]
        (if (:error r)
          (throw (ex-info (str "demo " gid " was refused: " (pr-str r)) {}))
          (do (log "demo graph" gid "seeded:" (:stored r) "events") gid))))))

(defn seed!
  "Seed the Learning model when the server lacks it, and the demo graphs
   into an empty database. → the ids seeded."
  []
  (when (graphs/configured?)
    (let [st (graphs/event-store)
          empty-db? (and (empty? (events/graph-ids st)) (empty? (events/deleted-ids st)))
          loc (config/get-in-config [:app :demos-locale])
          dir (io/file (config/get-in-config [:server :public-dir]) "demo")
          model (when-not (graphs/exists? fold/learning-model-id) (seed-one! dir loc "learning-model"))]
      (vec (cond-> (if model [model] [])
             (and empty-db? (config/get-in-config [:app :demos]))
             (into (keep #(seed-one! dir loc %) (rest slugs))))))))
