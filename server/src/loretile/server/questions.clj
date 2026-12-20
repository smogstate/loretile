(ns loretile.server.questions
  "Competency questions over a whole graph (wiki/Profiles.md § Competency
   questions): `graphs/report` counts those asked as a PATTERN in SQL; one
   asked as a QUERY (loretile.query, 2026-12-19) is run here — the nodes it
   returns are where the graph is silent. The report endpoint and MCP's
   check-cqs read `report`."
  (:require [loretile.server.cache :as cache]
            [loretile.server.graphs :as graphs]
            [loretile.server.scenes :as scenes]))

(def gap-cap "Gaps named per question, at most." 20)

(defn query-check
  "Question text `query` on graph `gid` → {:count n :gaps [≤ `gap-cap` ids]},
   or {:problems [msg …] :why [{:key :args} …]} when the ontology no longer answers it (or it ran
   too long)."
  [gid query]
  ;; counted whole up to the cap a watch follows: past it, «N+» (:more)
  (let [cap 20000
        {:keys [ids info]} (scenes/run-query gid query {:cap cap})]
    (if (seq (:problems info))
      (cond-> {:problems (:problems info)} (:why info) (assoc :why (:why info)))
      (cond-> {:count (if (:table info) (count (:rows (:table info))) (:total info (count ids))) :gaps (vec (take gap-cap ids))}
        (:truncated info) (assoc :more true)))))

(defn report
  "`graphs/report` with every question asked as a query counted, gaps first;
   kept per head, as the report is."
  [gid]
  (let [n (graphs/head gid)
        k [:questions gid]
        [h v] (cache/fetch k)]
    (if (= h n)
      v
      (let [r (graphs/report gid)
            ;; an ontology graph's nodes are its types: its questions are asked of the graphs on it
            onto? (:ontology-graph? (graphs/heads gid))
            cqs (->> (:cqs r)
                     (map (fn [cq] (if (and (:query cq) (not onto?)) (assoc cq :check (query-check gid (:query cq))) cq)))
                     (sort-by (fn [{:keys [id check]}] [(- (or (:count check) (count (:gaps check)))) id]))
                     vec)
            v (assoc r :cqs cqs)]
        (cache/keep! k [n v] (* 2 (count (pr-str cqs))))
        v))))
