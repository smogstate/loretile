(ns loretile.server.migrate
  "At start, after the demos and the Learning model are seeded: every graph
   written before models existed — no :ontology, not an ontology graph —
   binds to «Обучение», the Learning model (urn:loretile:demo:learning-model),
   in ONE change: its copy, and each topic typed by its old tag
   (`fold/learning-migration-ops`), judged whole as a migration. Its id is
   fixed (\"bind-learning-model\"), so a second start stores nothing. A graph
   refused is logged and left unbound: it reads, and its writes are refused
   until a person binds it. No course is touched."
  (:require [loretile.fold :as fold]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log passed-over]]))

(def event-id "bind-learning-model")

(defn- bind-to-learning! "Graph `gid`, at batch `n`, takes the Learning model's `copy`. → [gid :bound | error]." [gid n copy]
  (let [t0 (System/currentTimeMillis)
        ops (fold/learning-migration-ops (:kg (graphs/kg-of gid)) copy)
        now (System/currentTimeMillis)
        e {:ev/id event-id :ev/ns gid :ev/actor "loretile" :ev/ts now :ev/recorded now :ev/type :change :ops ops}
        ;; a demo original too: only the seeding path writes one
        r (binding [graphs/*seeding* true] (graphs/append! gid [e] n))]
    (if (:error r)
      (do (log "graph" gid "stays unbound — the Learning model was refused:" (pr-str (:error r)))
          [gid (:error r)])
      (do (log "graph" gid "bound to the Learning model:" (dec (count ops)) "topics typed in"
               (- (System/currentTimeMillis) t0) "ms")
          [gid :bound]))))

(defn migrate!
  "Bind every unbound graph to the Learning model. → {gid :bound | error}."
  []
  (let [model (graphs/kg-of fold/learning-model-id)
        copy (when model (fold/ontology-copy-op (:kg model) fold/learning-model-id (:last-id model)))]
    (into {}
          (for [{gid :id n :seq} (graphs/list-graphs)]
            (passed-over (str "graph " gid ": its binding to the Learning model")
                         #(let [h (graphs/heads gid)]
                            (when (and copy h (nil? (:ontology h)) (not (:ontology-graph? h)))
                              (bind-to-learning! gid n copy))))))))
