(ns loretile.wizard
  "WIZARDS (wiki/Typed-Ontology.md § Wizards, 2026-12-23): one typed form
   walked in PAGES. Declared in the ontology, on the type node, as data — its
   `wizard` property, a list of pages {\"name\" \"label\" \"fields\" [name]
   \"relations\" [name] \"show-if\" filter-text} (`typing/wizard-shape-problem`
   judges the shape). A page names the type's fields (and `title` /
   `definition`, the node's own), the relations its form fills
   (`typing/form-relations`: owned parts, references) and, optionally, a
   condition in the graph language's FILTER syntax on what was filled before
   it (`query/check-filter` — the same checker, the same plan). Read here
   for the server (an add-on action's form, a task card's) and the browser
   alike; the card is loretile.wizard-card. Which pages a form's values ask
   is the SERVER's answer (`POST /api/graph/wizard`, scenes/wizard-hidden):
   the plan run by the one backend over a row of those values."
  (:require [loretile.profile :as profile]
            [loretile.query :as query]
            [loretile.typing :as typing]))

(def own-fields "Names a page may give beside the type's fields: the node's own." #{"title" "definition"})

(defn declared "Type `kind`'s wizard as declared under profile `p`, or nil." [p kind]
  (when kind (let [w (:wizard (profile/node-type-of p kind))] (when-not (typing/wizard-shape-problem w) w))))

(defn show-if-plan
  "A page's show-if checked as a filter against profile `p`: {:plan :where}
   (the filter's plan, its condition), or {:problems} — and a condition naming
   more than the node's own fields (EXISTS, a time) is refused: a wizard judges
   values not yet written. The SERVER runs the plan (loretile.server.scenes/
   wizard-hidden, through the one backend); nothing here evaluates it."
  [p text]
  (let [{:keys [plan problems]} (query/check-filter text (query/vocabulary p))
        w (:where plan)
        beyond? (some #(and (vector? %) (#{:exists :time} (first %))) (tree-seq vector? seq w))]
    (cond problems {:problems (mapv :msg problems)}
          beyond? {:problems ["a show-if reads the node's own fields only (no EXISTS, no time)"]}
          :else {:plan plan :where w})))

(defn- pages*
  [p kind]
  (when-let [w (declared p kind)]
    (let [rels (into {} (for [r (typing/form-relations p kind)] [(typing/key-name (:relation r)) (:relation r)]))]
      (vec (for [pg w :let [s (get pg "show-if") {:keys [where]} (when (seq s) (show-if-plan p s))]]
             (cond-> {:name (get pg "name") :label (or (not-empty (get pg "label")) (get pg "name"))
                      :fields (vec (get pg "fields")) :relations (vec (keep rels (get pg "relations")))}
               (seq s) (assoc :show-if s)
               where (assoc :where where)))))))

(defonce ^:private memo (atom [nil {}]))

(defn pages
  "Type `kind`'s wizard under profile `p`, resolved: [{:name :label :fields
   [name] :relations [relation-id] :show-if text :where plan-condition}] —
   the condition only read and checked here; whether it holds of a form's
   values is the server's (scenes/wizard-hidden) —
   nil for a type with none. A show-if that does not read is dropped (the
   page always shown: nothing is skipped by a mistake); `problems` says it.
   Kept per profile (a form asks it on every render)."
  [p kind]
  (let [[was m] @memo m (if (identical? was p) m {})]
    (if (contains? m kind)
      (get m kind)
      (let [v (pages* p kind)] (reset! memo [p (assoc m kind v)]) v))))

(defn problems
  "What type wizards under profile `p` name that is not there: a field the
   type does not have, a relation its form does not fill, a show-if that does
   not read, a REQUIRED field on a page with a show-if (skipped, it would leave
   the node short) — each {:error :wizard-names :detail [type why]}, or nil.
   Reported by the model check (`graph-tools/check-model`), never refused: a
   wizard is how a form is shown, never what the data is."
  [p]
  (not-empty
   (vec (for [t (:node-types p) :let [w (declared p (:id t))] :when w
              :let [fs (into {} (for [f (:fields (typing/describe p (:id t)))] [(:name f) f]))
                    rels (set (map (comp typing/key-name :relation) (typing/form-relations p (:id t))))
                    tn (typing/key-name (:id t))]
              pg w :let [n (get pg "name") s (get pg "show-if")]
              why (concat
                   (for [f (get pg "fields") :when (not (or (own-fields f) (contains? fs f)))] (str "page «" n "»: no field «" f "»"))
                   (for [r (get pg "relations") :when (not (rels r))] (str "page «" n "»: its form fills no relation «" r "»"))
                   (when (seq s) (for [m (:problems (show-if-plan p s))] (str "page «" n "» show-if: " m)))
                   (when (seq s) (for [f (get pg "fields") :when (or (= "title" f) (:required (get fs f)))]
                                   (str "page «" n "» has a show-if: it asks no required field («" f "»)"))))]
          {:error :wizard-names :detail [tn why]}))))
