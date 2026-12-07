(ns loretile.server.demos
  "The demo graphs (kg/demo, served as public/demo/), seeded at start while
   [:app :demos] is on: each demo the server lacks and never deleted (a demo
   added in a later release reaches a database that already holds graphs;
   one an operator deleted stays gone) — its log in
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

(defn- seed-one!
  "A refusal throws into an empty database (a broken demo log — smoke and the
   tests see it) and is only logged into one that holds graphs (a data demo
   whose model an operator deleted): a start never fails over a demo."
  [dir loc slug strict?]
  (let [f (io/file dir (str slug "." loc ".edn"))
        gid (schema/demo-id slug)]
    (when (.isFile f)
      (let [r (binding [graphs/*seeding* true] (graphs/append! gid (read-log f) 0))]
        (cond
          (not (:error r)) (do (log "demo graph" gid "seeded:" (:stored r) "events") gid)
          strict? (throw (ex-info (str "demo " gid " was refused: " (pr-str r)) {}))
          :else (do (log "demo graph" gid "not seeded:" (pr-str r)) nil))))))

(defn seed!
  "Seed the Learning model when the server lacks it, and — demos on — every
   demo the server lacks and never deleted. → the ids seeded."
  []
  (when (graphs/configured?)
    (let [st (graphs/event-store)
          gone (events/deleted-ids st)
          strict? (and (empty? (events/graph-ids st)) (empty? gone))
          on? (config/get-in-config [:app :demos])
          loc (config/get-in-config [:app :demos-locale])
          dir (io/file (config/get-in-config [:server :public-dir]) "demo")
          want? #(let [gid (schema/demo-id %)]
                   (and (or on? (= % "learning-model")) (not (graphs/exists? gid)) (not (gone gid))))]
      (vec (keep #(seed-one! dir loc % strict?) (filter want? slugs))))))
