(ns loretile.server.demos
  "The demo graphs (kg/demo, served as public/demo/), seeded ONCE: when
   [:app :demos] is on and the database never held a graph, each demo log in
   [:app :demos-locale] becomes a server graph urn:loretile:demo:<slug>, appended like any
   POST — judged by the guard, projected. Everyone shares them, READ-ONLY
   (graphs/demo?: only this seeding writes them); a person opening one gets
   their own copy (POST /api/graph/copy, the browser's sync/open-demo!). Their titles
   are the UI's own (:ui/demo-*-t): the log stays as the generator wrote it.
   A data demo names its ontology graph in its first op ([:graph-set
   {:ontology <a demo id>}]) and gets that graph's copy here, as seeded
   (`bound`): the copy is the fold's to compute, never the generator's."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.fold :as fold]
            [loretile.schema :as schema]))

;; an ontology before the data graph on it (kg/demo/build_platform.py)
(def slugs ["sql" "infosec" "vineyard" "platform-model" "platform" "guide"])

(defn- read-log [f]
  (into [] (comp (remove #(or (str/blank? %) (str/starts-with? % ";"))) (map edn/read-string))
        (str/split-lines (slurp f :encoding "UTF-8"))))

(defn- bound
  "The log with its ontology graph's copy where a graph-set names one
   without it (`fold/ontology-copy-op`, the ontology graph as seeded)."
  [events]
  (mapv (fn [e]
          (update e :ops (fn [ops]
                           (mapv (fn [[op a :as o]]
                                   (let [oid (:ontology a)]
                                     (if (and (= :graph-set op) (schema/graph-id? oid) (not (:ontology-copy a)))
                                       (let [{:keys [kg last-id]} (graphs/kg-of oid)]
                                         (or (fold/ontology-copy-op kg oid last-id)
                                             (throw (ex-info (str "demo ontology " oid " is not whole") {}))))
                                       o)))
                                 ops))))
        events))

(defn seed!
  "Seed the demo graphs into an empty database. → the ids seeded."
  []
  (when (and (graphs/configured?) (config/get-in-config [:app :demos])
             (empty? (events/graph-ids (graphs/event-store)))
             (empty? (events/deleted-ids (graphs/event-store))))
    (let [loc (config/get-in-config [:app :demos-locale])
          dir (io/file (config/get-in-config [:server :public-dir]) "demo")]
      (vec (for [slug slugs
                 :let [f (io/file dir (str slug "." loc ".edn"))
                       gid (schema/demo-id slug)]
                 :when (.isFile f)]
             (let [r (binding [graphs/*seeding* true] (graphs/append! gid (bound (read-log f)) 0))]
               (if (:error r)
                 (throw (ex-info (str "demo " gid " was refused: " (pr-str r)) {}))
                 (do (log "demo graph" gid "seeded:" (:stored r) "events") gid))))))))
