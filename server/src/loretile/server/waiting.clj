(ns loretile.server.waiting
  "«WAITING FOR ME» (wiki/Harness-H3.md § H3.2b): what waits for ONE person's
   decision or answer, over every graph they read, as a plain list. It is READ
   from where it is kept and stores nothing: a task (`cards/decidable`), a
   release they may approve (`versions/awaiting`), a conversation whose latest
   word to them they have not answered (`conversations/waiting`). So deciding,
   answering or resolving takes a row off — having seen it does not.

   `counted` and `listed` ask the one `rows`: they cannot disagree. Only
   TITLES go out — no message, no card, no value."
  (:require [loretile.server.cards :as cards]
            [loretile.server.conversations :as conversations]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [passed-over]]
            [loretile.server.processes :as processes]
            [loretile.server.sessions :as sessions]
            [loretile.server.versions :as versions]))

(def cap "Rows at most, counted or listed." 200)

(defn- rows
  "What waits for `person` ({:id :name :roles}): a deadline first, the nearest
   of them, then the longest waiting; at most `cap`, `:more` in its meta when
   that is not all. Signed in (`on?`), the rest are as main judges them: the
   graphs they may view (`visible?`) and approve releases of (`approves?`),
   whether they may write in a conversation (`answers?`), a graph's `maker`.
   An archived or deleted graph has none; a kind that fails hides no other."
  [{:keys [person on? visible? approves? answers? maker]}]
  (let [here? (memoize #(boolean (when (visible? %) (when-let [g (graphs/summary %)] (not (:archived g))))))
        flow? (processes/installed)
        tasks (passed-over "the tasks that wait" #(cards/decidable person on? here?))
        all (concat (for [{:keys [id graph title deadline created conversation node] :as c} tasks]
                      {:kind "task" :id id :graph graph :title title :due deadline :at created :conversation conversation
                       :for (get-in c [:for :name]) :case (when (and flow? (re-find processes/cases-re graph)) node)})
                    (when on? (for [{:keys [graph version by at]} (passed-over "the releases that wait" #(versions/awaiting person (memoize (fn [g] (and (here? g) (approves? g)))) maker))]
                                {:kind "release" :id (str graph " " version) :graph graph :version version :name by :at at}))
                    (when answers? (map #(assoc % :kind "conversation" :conversation (:id %))
                                        (passed-over "the conversations that wait" #(vec (conversations/waiting (:id person) here? (inc cap)))))))]
    (with-meta (vec (take cap (sort-by (juxt #(nil? (:due %)) #(or (:due %) 0) #(or (:at %) 0) :id) all)))
      {:more (or (:more (meta tasks)) (> (count all) cap))})))

(defn counted "→ {:count :more?}: how many rows `listed` gives." [asker]
  (let [rs (rows asker)] (cond-> {:count (count rs)} (:more (meta rs)) (assoc :more true))))

(defn listed
  "→ {:rows [{:kind task|release|conversation :id :graph :at (since when) :title?
   :author? :name? (who asks) :due? :conversation? :case? (a task's, its node)
   :for? (whom they stand in for) :version? :target? :removed?}] :more?}"
  [asker]
  (let [rs (rows asker)
        ;; what a conversation is on in words, graph by graph: one that cannot be read keeps its row
        about (into {} (for [[gid cs] (group-by :graph (filter #(= "conversation" (:kind %)) rs))
                             c (passed-over (str "graph " gid ": what its conversations are on") #(vec (conversations/annotated gid cs)))]
                         [(:id c) c]))
        by (passed-over "who posted the tasks that wait" #(cards/posters (map :id (filter (comp #{"task"} :kind) rs))))]
    (cond-> {:rows (vec (for [{:keys [kind id] :as r} rs
                              :let [r (case kind "task" (merge r (get by id)) "conversation" (get about id r) r)]]
                          (into {} (remove (comp nil? val)) (reduce #(if (%2 %1) (update %1 %2 sessions/clip 200) %1) r [:title :name :for]))))}
      (:more (meta rs)) (assoc :more true))))
