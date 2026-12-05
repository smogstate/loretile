(ns loretile.server.test-model
  "«Обучение», the Learning model (kg/demo/build_learning_model.py), for the
   server's tests: a graph needs a model before it takes a node."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [loretile.fold :as fold]))

(def events
  (into [] (comp (remove #(or (str/blank? %) (str/starts-with? % ";"))) (map edn/read-string))
        (str/split-lines (slurp "../kg/demo/learning-model.en.edn" :encoding "UTF-8"))))

(def bind
  "The op that binds a graph to the Learning model — its copy, as the server
   fills it in for a graph-set naming the model."
  (fold/ontology-copy-op (fold/kg events) fold/learning-model-id (:ev/id (last events))))

(defn kinded
  "Event `e` with every node-set that names a topic (a title, no class, no
   type) made a Concept."
  [e]
  (update e :ops (fn [ops] (mapv (fn [[op _ b :as o]]
                                   (if (and (= :node-set op) (map? b) (contains? b :title)
                                            (not (contains? b :is)) (not (contains? b :kind)))
                                     (assoc o 2 (assoc b :kind :Concept))
                                     o))
                                 ops))))

(defn learning
  "The first events of a graph on the Learning model: bound in the first,
   every topic a Concept."
  [evs]
  (let [evs (mapv kinded evs)]
    (update-in evs [0 :ops] #(into [bind] %))))

(def ^:private model-kg (fold/kg events))

(defn bound
  "A log naming the Learning model with its copy filled in, as the server's
   append fills it (`fold/bound`)."
  [evs]
  (fold/bound evs (fn [oid] (when (= oid fold/learning-model-id) {:kg model-kg :last-id (:ev/id (last events))}))))

(def loose-bind
  "`bind` with no relation acyclic: a graph where loops may be drawn (the
   cycle finder's tests)."
  (update-in bind [1 :ontology-copy :relations] (fn [rs] (mapv #(dissoc % :acyclic? :ordering?) rs))))
