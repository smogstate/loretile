(ns loretile.parts
  "A typed node's OWNED PARTS and REFERENCES in a form (wiki/Typed-Ontology.md
   § Owned parts and references; 2026-12-23). What a form fills beside a
   type's fields is `typing/form-relations`: a composition (`owns`) is a
   repeatable group of sub-forms «+ Add <type>», each a nested typed form of
   the part's type (its required fields, its own parts — to `max-depth`); a
   relation with a link rule is a PICKER, a combobox over the graph's nodes of
   its range types (the server's word search on their search fields, as the
   viewer reads), multiple when its max is above 1, «New <type>» a sub-form
   inline. The relation's min / max decide: below min is an error at submit,
   max hides «+ Add». Generic — the add dialog, the popup and an add-on
   action's form (Flow's Start) use the same pieces.

   A form's state is plain data, one ITEM: {:kind :title :props :links {rel
   [entry]}}, an entry {:key n :node item} (a part, or a new node a reference
   names) or {:key n :to id :title :kind} (a node picked); `:whys` beside its
   `:props` while something typed there was not taken (fields/held), `:typed`
   {rel text} a name typed into a reference's search and not picked. `tree-of` turns it
   into `ops/accept-whole`'s tree — ONE change — and `input-of` into what an
   add-on's action receives."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.fields :as fields]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.ops :as ops]
            [loretile.profile :as profile]
            [loretile.store :as store]
            [loretile.sync :as sync]
            [loretile.typing :as typing]))

(def max-depth "How deep parts nest in one form; deeper ones are filled in the part's popup." 3)

(defonce ^:private n (atom 0))
(defn- new-key [] (swap! n inc))

(defn item "A new, empty item of type `kind`." [kind] {:kind kind :title "" :props {} :links {}})

(defonce ^:private relations-memo (atom [nil {}]))

(defn relations
  "What a form for `kind` fills beside its fields under profile `p` — owned
   parts and link-ruled references (`typing/form-relations`), nil for a type
   that has none."
  [p kind]
  (when kind
    ;; asked on every render of a popup and a form: kept per profile (a new graph state, a new profile)
    (let [[was m] @relations-memo m (if (identical? was p) m {})]
      (if (contains? m kind)
        (get m kind)
        (let [v (not-empty (typing/form-relations p kind))] (reset! relations-memo [p (assoc m kind v)]) v)))))

(defn required-fields "The required fields of `kind` a form asks for, or nil." [p kind]
  (when (and kind (typing/checked? p kind)) (not-empty (filterv :required (:fields (typing/describe p kind))))))

(defn- type-label [p k] (profile/kind-label p k))

(defn- per-rule
  "Entry `rel`'s rules on ends apart (`typing/form-relations` :rules), each
   with `:n` — how many of `kinds` (the linked nodes' types) it counts."
  [rel kinds]
  (vec (for [r (:rules rel) :let [ts (set (:to r))]] (assoc r :n (count (filter ts kinds))))))

(defn- short-rule "The first of `rs` (`per-rule`'s) short of its min: [have min], or nil." [rs]
  (some (fn [{:keys [n min]}] (when (and min (< n min)) [n min])) rs))

;; --- what is wrong ------------------------------------------------------------------

(defn problems
  "What is wrong with item `it` itself (not its parts) under profile `p`:
   {:title? true when a sub-item has no name, :fields {name [reason]} and :bad
   {name words} of its required fields (fields/with-typed), :few {rel [have
   min]}, :unpicked {rel text} a name standing in its search} — empty when it
   is whole. `top?`: the form's own node, whose name
   the caller asks for."
  [p it top?]
  (let [req (required-fields p (:kind it))
        names (map :name req)
        fps (when req (select-keys (typing/node-problems p {:kind (:kind it) :properties (select-keys (:props it) names)} false) names))
        few (into {} (for [{:keys [relation min] :as rel} (relations p (:kind it))
                           :let [es (get-in it [:links relation])
                                 have (count es)
                                 short (if (:rules rel)
                                         (short-rule (per-rule rel (map #(or (:kind %) (get-in % [:node :kind])) es)))
                                         (when (and min (< have min)) [have min]))]
                           :when short]
                       [relation short]))]
    (cond-> (fields/with-typed fps (:whys it) names)
      (and (not top?) (str/blank? (:title it))) (assoc :title? true)
      (seq (:typed it)) (assoc :unpicked (:typed it))
      (seq few) (assoc :few few))))

(defn all-problems
  "Every item of the form under `it` (itself first) that is not whole:
   [[path problems]], `path` into the state (`[]` the top)."
  [p it]
  (letfn [(walk [it path top?]
            (let [here (problems p it top?)]
              (concat (when (seq here) [[path here]])
                      (for [[rel es] (:links it) [i e] (map-indexed vector es) :when (:node e)
                            x (walk (:node e) (into path [:links rel i :node]) false)]
                        x))))]
    (vec (walk it [] true))))

(defn blocking
  "`all-problems` but the top item's own fields and name — the caller's form
   judges those: what of the PARTS and REFERENCES stops a submit."
  [p it]
  (vec (keep (fn [[path ps]] (let [ps (if (seq path) ps (select-keys ps [:few :unpicked]))] (when (seq ps) [path ps])))
             (all-problems p it))))

;; --- the one change, the add-on's input --------------------------------------------

(defn tree-of
  "Item `it` as `ops/accept-whole`'s tree, node id `id`; every new node under
   it gets `(fresh title parent-id)` — a part's id after its owner's."
  [it id fresh]
  (cond-> {:id id :kind (:kind it) :title (str/trim (str (:title it)))
           :links (vec (for [[rel es] (sort-by (comp str key) (:links it)) e es]
                         (if-let [x (:node e)]
                           {:relation rel :node (tree-of x (fresh (:title x) id) fresh)}
                           {:relation rel :to (:to e)})))}
    (seq (:definition it)) (assoc :definition (:definition it))
    (seq (:props it)) (assoc :properties (:props it))))

(defn input-of
  "What an add-on's action receives of item `it` beside its own values
   (wiki/Typed-Ontology.md § What an add-on receives): {\"parts\" [part]
   \"links\" [link]} — a part {\"relation\" \"type\" \"title\" \"values\"
   \"parts\" \"links\"} (the same, nested), a link {\"relation\" \"to\" id}
   or {\"relation\" \"node\" part} (a new node it names). Owned or not as
   the ontology `p` says."
  [p it]
  (letfn [(owned? [rel] (true? (:owns? (profile/relation p rel))))
          (node-of [x] (merge {"type" (typing/key-name (:kind x)) "title" (str/trim (str (:title x))) "values" (:props x)}
                              (rest-of x)))
          (rest-of [x]
            (let [es (for [[rel es] (sort-by (comp str key) (:links x)) e es] [rel e])
                  {own true other false} (group-by (fn [[rel e]] (boolean (and (:node e) (owned? rel)))) es)]
              {"parts" (vec (for [[rel e] own] (assoc (node-of (:node e)) "relation" (typing/key-name rel))))
               "links" (vec (for [[rel e] other]
                              (if (:node e)
                                {"relation" (typing/key-name rel) "node" (node-of (:node e))}
                                {"relation" (typing/key-name rel) "to" (:to e)})))}))]
    (rest-of it)))

;; --- the picker -----------------------------------------------------------------------

(defonce ^:private pick-n (atom 0))

(defn- key-of
  "Node `c`'s key field's value (its type's identity), for the picker's line."
  [p c]
  (when-let [idf (:identity (profile/node-type-of p (:kind c)))]
    (let [v (get-in c [:properties idf])] (when (and (some? v) (not (typing/vault-ref? v))) (str v)))))

(defn- local-hits
  "Nodes of `kinds` this browser holds, by title, those matching `q` (empty: all)."
  [kg kinds q]
  (let [q (str/lower-case (str/trim (str q)))]
    (->> (vals (:concepts kg))
         (filter #(and (contains? kinds (:kind %)) (not= :deprecated (:status %))
                       (or (= "" q) (str/includes? (str/lower-case (str (:title %))) q))))
         (sort-by #(str/lower-case (str (:title %))))
         (take 8)
         (mapv #(select-keys % [:id :title :kind])))))

(defn picker
  "A combobox over the graph's nodes of types `kinds` (a set): typed words
   go to the server's search on their search fields (as this person reads
   the graph); nothing typed lists those this browser holds. Each option its
   title, its type and its key; ↑ ↓ Enter Escape, a tap. `taken` ids are
   left out; `on-pick` (fn [{:id :title :kind}]). `label` names it for a
   screen reader. `graph`: the graph searched (nil: the open one) — an
   action's form picks in the action's graph. `on-typed` (fn [text]) hears what
   stands in it, \"\" once picked: a name typed is no node yet."
  [_]
  (let [id (str "pick-" (swap! pick-n inc))
        st (r/atom {:q "" :open? false :hits [] :at 0})
        timer (atom nil)]
    (fn [{:keys [kinds taken on-pick on-typed label graph] :or {on-typed identity}}]
      (let [g (or graph @store/current)
            kg (if (= g @store/current) (store/kg) (store/kg-of g)) p (store/profile-of kg)
            {:keys [q open? hits at busy?]} @st
            hits (vec (remove #(contains? taken (:id %)) hits))
            ;; what this browser holds at once, the server's answer when it comes (from the first
            ;; letter; nothing typed — the first of the types): an action's graph may not be here at all
            ask! (fn [q]
                   (js/clearTimeout @timer)
                   (let [local (local-hits kg kinds q)]
                     (swap! st assoc :q q :open? true :at 0 :hits local :busy? true)
                     (reset! timer
                             (js/setTimeout
                              #(-> (sync/search g (str/trim q) 12 nil (map typing/key-name kinds))
                                   (p/then (fn [hs]
                                             (when (= q (:q @st))
                                               (let [cs (:concepts kg)
                                                     found (for [h hs :when (= "concepts" (:class h))]
                                                             {:id (:id h) :title (:title h) :kind (or (get-in cs [(:id h) :kind]) (some (fn [x] (when (= (:id h) (:id x)) (:kind x))) local)
                                                                                 (when (= 1 (count kinds)) (first kinds)))})
                                                     ids (set (map :id found))]
                                                 (swap! st assoc :busy? false :hits (vec (take 12 (concat found (remove (comp ids :id) local)))))))))
                                   (p/catch (fn [_] (swap! st assoc :busy? false))))
                              (if (str/blank? q) 0 150)))))
            pick! (fn [h] (when h (on-typed "") (on-pick h) (reset! st {:q "" :open? false :hits [] :at 0}) (when-let [el (js/document.getElementById id)] (set! (.-value el) ""))))]
        [:div.picker
         [:input.picker-input
          {:id id :type "search" :role "combobox" :autoComplete "off"
           :aria-label label :placeholder label
           :aria-expanded (boolean (and open? (seq hits))) :aria-controls (str id "-list") :aria-autocomplete "list"
           :aria-activedescendant (when (and open? (seq hits)) (str id "-o" at))
           ;; semi-controlled: the map redraws every tick (CLAUDE.md gotcha)
           :default-value ""
           :on-focus #(when-not open? (ask! (.. % -target -value)))
           :on-input #(let [q (.. % -target -value)] (on-typed (str/trim q)) (ask! q))
           :on-blur #(js/setTimeout (fn [] (swap! st assoc :open? false)) 150)
           :on-key-down (fn [^js e]
                          (case (.-key e)
                            "ArrowDown" (do (.preventDefault e) (if open? (swap! st update :at #(min (dec (count hits)) (inc %))) (ask! q)))
                            "ArrowUp" (do (.preventDefault e) (swap! st update :at #(max 0 (dec %))))
                            "Enter" (do (.preventDefault e) (pick! (get hits at)))
                            "Escape" (when open? (.preventDefault e) (.stopPropagation e) (swap! st assoc :open? false))
                            nil))}]
         (when open?
           (if (seq hits)
             [:ul.picker-list {:id (str id "-list") :role "listbox" :aria-label label}
              (doall
               (for [[i h] (map-indexed vector hits) :let [c (get-in kg [:concepts (:id h)])]]
                 ^{:key (:id h)}
                 [:li.picker-opt {:id (str id "-o" i) :role "option" :aria-selected (= i at) :class (when (= i at) "on")
                                  ;; the input keeps its focus; a tap or a click picks
                                  :on-pointer-down #(.preventDefault %)
                                  :on-click #(pick! h)}
                  [:span.picker-title (or (:title h) (:id h))]
                  (when-let [k (:kind h)] [:span.type-chip (type-label p k)])
                  (when-let [v (some->> c (key-of p))] (when (not= v (:title h)) [:span.picker-key.muted v]))]))]
             [:p.picker-none.muted {:role "status"} (if busy? "…" (t :ui/ref-none))]))]))))


;; --- the sub-forms ----------------------------------------------------------------------

(declare links-editor)

(defn- why-line [ps f] (str/join "; " (map #(fields/why-text % f) ps)))

(defn- few-line [[have mn]] (t :ui/parts-too-few {"{min}" mn "{have}" have}))

(defn- unpicked-line [q] (t :ui/ref-unpicked {"{q}" q}))

(defn- sub-item
  "One part (or a new node a reference names) at `path` of the form `st`:
   its type when the relation allows several, its name, its required fields,
   its own parts; × removes it."
  [{:keys [st path depth tried? to p on-remove graph]}]
  (let [it (get-in @st path)
        k (:kind it)
        ps (when tried? (problems p it false))
        req (required-fields p k)
        title-id (str "part-" (str/join "-" (map #(if (keyword? %) (typing/key-name %) %) path)))]
    [:div.part-item {:data-type (typing/key-name k) :class (when (seq ps) "has-problem")}
     [:div.part-head
      (if (< 1 (count to))
        [:select.part-type {:value (typing/key-name k) :aria-label (t :ui/type-word)
                            :on-change #(let [nk (keyword (.. % -target -value))]
                                          (swap! st assoc-in path (assoc (item nk) :title (:title it))))}
         (for [x to] ^{:key (str x)} [:option {:value (typing/key-name x)} (type-label p x)])]
        [:span.type-chip (type-label p k)])
      [:button.icon-btn.part-x {:type "button" :title (t :ui/remove) :aria-label (t :ui/remove) :on-click on-remove}
       [icons/icon :close]]]
     ;; semi-controlled (the gotcha in CLAUDE.md)
     [:input.part-title {:id title-id :default-value (:title it) :placeholder (t :ui/node-name-placeholder)
                         :aria-label (t :ui/node-name-placeholder) :aria-invalid (boolean (:title? ps)) :class (when (:title? ps) "bad")
                         :on-change #(swap! st assoc-in (conj path :title) (.. % -target -value))}]
     (when (:title? ps) [:span.field-why {:role "alert"} (t :ui/parts-name-it)])
     (when req
       ^{:key (str k)}
       ;; its folds and drafts its own: by its entry's key, never shared with another part
       [fields/held req st path (:fields ps) {:scope [::part (:key (get-in @st (pop path)))]}])
     (when (< depth max-depth)
       [links-editor {:st st :path path :depth (inc depth) :tried? tried? :p p :graph graph}])]))

(defn- owned-group
  "An owned relation's parts: each a sub-form, «+ Add <type>» while below its max."
  [{:keys [st path depth tried? p rel graph]}]
  (let [{:keys [relation label to min max]} rel
        es (get-in @st (conj path :links relation))
        few (when tried? (get-in (problems p (get-in @st path) (= [] path)) [:few relation]))]
    [:fieldset.parts-group {:data-relation (typing/key-name relation) :class (when few "has-problem")}
     [:legend (profile/heading label) (when (and min (pos? min)) [:span.field-req {:aria-hidden true} " *"])
      (when (or min max) [:span.muted.parts-count (str " " (count es) (when max (str "/" max)))])]
     (doall
      (for [[i e] (map-indexed vector es)]
        ^{:key (:key e)}
        [sub-item {:st st :path (into path [:links relation i :node]) :depth depth :tried? tried? :to to :p p :graph graph
                   :on-remove #(swap! st update-in (conj path :links relation) (fn [xs] (vec (concat (subvec xs 0 i) (subvec xs (inc i))))))}]))
     (when few [:p.field-why.parts-few {:role "alert"} (few-line few)])
     (when (or (nil? max) (< (count es) max))
       [:button.btn.part-add {:type "button"
                              :on-click #(swap! st update-in (conj path :links relation) (fnil conj []) {:key (new-key) :node (item (first to))})}
        (t :ui/parts-add {"{type}" (if (= 1 (count to)) (type-label p (first to)) label)})])]))

(defn- ref-group
  "A reference: the nodes picked, each a chip with ×, the picker while below
   its max (multiple when max > 1), «New <type>» a sub-form when `create?`."
  [{:keys [st path depth tried? p rel create? graph]}]
  (let [{:keys [relation label to min max]} rel
        es (get-in @st (conj path :links relation))
        {few :few unpicked :unpicked} (when tried? (update-vals (select-keys (problems p (get-in @st path) (= [] path)) [:few :unpicked]) #(get % relation)))
        typed (get-in @st (conj path :typed relation))
        typed! (fn [q] (swap! st (fn [s] (let [m (cond-> (dissoc (get-in s (conj path :typed)) relation) (seq q) (assoc relation q))]
                                           (if (seq m) (assoc-in s (conj path :typed) m)
                                               (if (seq path) (update-in s path dissoc :typed) (dissoc s :typed)))))))
        drop! (fn [i] (swap! st update-in (conj path :links relation) (fn [xs] (vec (concat (subvec xs 0 i) (subvec xs (inc i)))))))
        open? (or (nil? max) (< (count es) max))]
    [:fieldset.refs-group {:data-relation (typing/key-name relation) :class (when (or few unpicked) "has-problem")}
     [:legend (profile/heading label) (when (and min (pos? min)) [:span.field-req {:aria-hidden true} " *"])]
     (when (some :to es)
       [:div.ref-chips
        (doall
         (for [[i e] (map-indexed vector es) :when (:to e)]
           ^{:key (:key e)}
           [:span.chip.ref-chip [:span.chip-t (or (:title e) (:to e))]
            (when (:kind e) [:span.type-chip (type-label p (:kind e))])
            [:button.chip-x {:type "button" :title (t :ui/remove) :aria-label (t :ui/remove) :on-click #(drop! i)} [icons/icon :close]]]))])
     (doall
      (for [[i e] (map-indexed vector es) :when (:node e)]
        ^{:key (:key e)}
        [sub-item {:st st :path (into path [:links relation i :node]) :depth depth :tried? tried? :to to :p p :graph graph :on-remove #(drop! i)}]))
     (when open?
       [:div.ref-pick
        [picker {:kinds (set to) :graph graph :taken (set (keep :to es)) :on-typed typed! :label (t :ui/ref-search {"{type}" (if (= 1 (count to)) (type-label p (first to)) label)})
                 :on-pick (fn [{:keys [id title kind]}] (swap! st update-in (conj path :links relation) (fnil conj []) {:key (new-key) :to id :title title :kind kind}))}]
        (when (and create? (<= depth max-depth))
          ;; the name typed into the search is the new one's
          [:button.btn.link.ref-new {:type "button"
                                     :on-click (fn [^js e]
                                                 (when-let [^js el (.querySelector (.closest (.-currentTarget e) ".ref-pick") ".picker-input")] (set! (.-value el) ""))
                                                 (typed! "")
                                                 (swap! st update-in (conj path :links relation) (fnil conj []) {:key (new-key) :node (assoc (item (first to)) :title (str typed))}))}
           (t :ui/ref-new {"{type}" (if (= 1 (count to)) (type-label p (first to)) label)})])])
     (when unpicked [:p.field-why.ref-unpicked {:role "alert"} (unpicked-line unpicked)])
     (when (and few (not unpicked)) [:p.field-why.parts-few {:role "alert"} (few-line few)])]))

(defn links-editor
  "The parts and references of the item at `path` of form `st` (an r/atom
   holding an item): one group per `relations` entry. Nothing when its type
   has none. `create?` (default true): «New <type>» offered beside a picker.
   `only` (a set of relation ids): just those — a wizard's page. `graph`:
   where references are picked (nil: the open graph)."
  [{:keys [st path p only] :as o}]
  (let [it (get-in @st path)]
    (when-let [rels (relations p (:kind it))]
      [:div.parts-form
       (for [rel rels :when (or (nil? only) (contains? only (:relation rel)))]
         (if (:owns? rel)
           ^{:key (str (:relation rel))} [owned-group (assoc o :rel rel)]
           ^{:key (str (:relation rel))} [ref-group (merge {:create? true} o {:rel rel})]))])))

(defn summary
  "The problems of a form's PARTS and REFERENCES in one line (each said in
   place too), or nil: «Parts: Endpoint — name it; …»."
  [p it]
  (let [xs (for [[path {:keys [title? fields bad few unpicked]}] (blocking p it)
                 :let [x (get-in it path) f-label #(or (some (fn [f] (when (= % (:name f)) (fields/field-label f))) (required-fields p (:kind x))) %)]]
             (str (if (seq path) (str (type-label p (:kind x)) (when (seq (:title x)) (str " «" (:title x) "»"))) "")
                  (when (seq path) " — ")
                  (str/join "; " (concat (when title? [(t :ui/parts-name-it)])
                                         (for [[f ps] fields] (str f ": " (str/join ", " (map #(fields/why-text % {:name f}) ps))))
                                         (for [[f w] bad] (str (f-label f) ": " w))
                                         (for [[rel q] unpicked] (str (profile/heading (profile/label p rel)) ": " (unpicked-line q)))
                                         (for [[rel x] (apply dissoc few (keys unpicked))] (str (profile/heading (profile/label p rel)) ": " (few-line x)))))))]
    (when (seq xs) (str/join " · " xs))))

(defn focus-first-problem!
  "The first part's name or field that is wrong, focused (inside `root`, a selector)."
  [root]
  (some-> (js/document.querySelector (str root " .part-item.has-problem input, " root " .has-problem input, " root " [aria-invalid=true]")) .focus))

;; --- the popup: an existing node's parts and references --------------------------------

(defn owned-under
  "Node `id`'s owned parts at any depth in graph `kg` (the ids removed with
   it), its own first."
  [kg id]
  (let [p (store/profile-of kg)
        owning (set (keep #(when (true? (:owns? %)) (:id %)) (profile/relations p)))]
    (loop [todo [id] seen #{} out []]
      (if-let [x (first todo)]
        (let [kids (for [e (:edges kg) :when (and (= x (:from e)) (owning (:type e)) (not (seen (:to e))))] (:to e))]
          (recur (into (vec (rest todo)) kids) (into seen kids) (into out kids)))
        out))))

(defn- adder
  "«+ Add <type>» under a node's parts in its popup: a sub-form, written with
   its edge from `from` as ONE change on Add."
  [_]
  (let [st (r/atom nil) tried (r/atom false)]
    (fn [{:keys [from rel p label fresher]}]
      (let [{:keys [relation to]} rel]
        (if-not @st
          [:button.btn.part-add {:type "button" :on-click #(reset! st {:kind nil :links {relation [{:key (new-key) :node (item (first to))}]}})}
           (t :ui/parts-add {"{type}" label})]
          (let [x (get-in @st [:links relation 0 :node])]
            [:div.part-new
             [sub-item {:st st :path [:links relation 0 :node] :depth 1 :tried? @tried :to to :p p :on-remove #(reset! st nil)}]
             [:div.row
              [:button.btn.primary.part-save
               {:type "button"
                :on-click (fn [_]
                            (fields/commit-typed!)
                            (let [x (get-in @st [:links relation 0 :node])]
                            (if (seq (all-problems p x))
                              (do (reset! tried true) (r/after-render #(focus-first-problem! ".part-new")))
                              (let [fresh (fresher (store/kg)) tree (tree-of x (fresh (:title x) from) fresh)]
                                (store/after! (store/append! (ops/change (concat (:ops (ops/accept-whole tree))
                                                                                 [[:edge-set from relation (:id tree) {:status :accepted :provenance :authored}]])))
                                              #(when (nil? %) (reset! st nil) (reset! tried false)))))))}
               (t :ui/add)]
              [:button.btn {:type "button" :on-click #(reset! st nil)} (t :ui/cancel)]]]))))))

(defn section
  "A typed node's parts and references in its popup: each owned part its
   name (a link to its popup), its type and its fields as the popup's form,
   removed — with its own parts — by a guarded ×; «+ Add <type>» below the
   max, ONE change. Each reference its chips (a guarded × each) and the
   picker below the max (at a max of 1, a pick replaces the one there, one
   change). Read only (`writable?` false): names and chips, no input.
   `x` (fn [key event]) is the popup's guarded removal; `fresher` (fn [kg])
   → (fn [title parent-id]) a new node's id. `reading?` — for one who only
   reads it: a relation with no link is left out, no count, no gap. Nothing
   when the type has none. `props-btn` (fn [[from type to]]) → a reference
   chip's ☰, which opens the edge's own fields (the popup's edge panel)."
  [{:keys [kg c writable? x fresher reading? props-btn]}]
  (let [p (store/profile-of kg)
        back @store/taken-back   ; a part's fields save themselves
        id (:id c)]
    (when-let [rels (relations p (:kind c))]
      [:section.node-parts
       (for [{:keys [relation label owns? to min max] :as rel} rels
             :let [tos (set to)
                   es (filter #(and (= id (:from %)) (= relation (:type %))) (:edges kg))
                   n (count es)
                   ;; rules on ends apart: each counts its own end's links (Step uses one Channel AND one Mapping)
                   rs (when (:rules rel) (per-rule rel (map #(get-in kg [:concepts (:to %) :kind]) es)))
                   few (if rs (short-rule rs) (when (and min (< n min)) [n min]))
                   open-rs (filter #(or (nil? (:max %)) (< (:n %) (:max %)) (= 1 (:max %))) rs)
                   tl (if (= 1 (count to)) (type-label p (first to)) label)]
             :when (not (and reading? (zero? n)))]
         ^{:key (str relation)}
         [:div {:class (if owns? "parts-group" "refs-group") :data-relation (typing/key-name relation)}
          [:h4 (profile/heading label)
           (cond reading? nil
                 rs [:span.muted.parts-count
                     (str " " (str/join " · " (for [{:keys [end n max]} rs] (str (or (some #(when (= end (:id %)) (profile/shown % :label)) (:interfaces p)) (type-label p end)) " " n (when max (str "/" max))))))]
                 (or min max) [:span.muted.parts-count (str " " n (when max (str "/" max)))])]
          (if owns?
            [:<>
             (doall
              (for [e (sort-by #(some-> (get-in kg [:concepts (:to %)]) (profile/shown :title)) es)
                    :let [pc (get-in kg [:concepts (:to e)]) pid (:id pc)
                          fs (when (typing/checked? p (:kind pc)) (:fields (typing/describe p (:kind pc))))]]
                ^{:key pid}
                [:div.part-item {:data-type (typing/key-name (:kind pc))}
                 [:div.part-head
                  [:a.part-link {:href (str "#/c/" (js/encodeURIComponent pid))} (or (:title pc) pid)]
                  [:span.type-chip (type-label p (:kind pc))]
                  (when writable?
                    [x [:part id pid] (ops/change (for [y (cons pid (owned-under kg pid))] [:node-remove y]))])]
                 (when (seq fs)
                   ^{:key back}
                   [fields/form fs (:properties pc) (fn [f v] (store/append! (ops/change [[:node-set pid {:properties {f v}}]])))
                    (typing/node-problems p pc false) {:scope pid :read-only? (not writable?)}])]))
             (when (and writable? (or (nil? max) (< n max)))
               [adder {:from id :rel rel :p p :label tl :fresher fresher}])]
            [:<>
             (when (seq es)
               [:div.ref-chips
                (doall
                 (for [e es :let [o (get-in kg [:concepts (:to e)])]]
                   ^{:key (:to e)}
                   [:span.chip.ref-chip
                    [:a.chip-t {:href (str "#/c/" (js/encodeURIComponent (:to e)))} (or (:title o) (:to e))]
                    [:span.type-chip (type-label p (:kind o))]
                    (when props-btn [props-btn [id relation (:to e)]])
                    (when writable? [x [:edge id relation (:to e)] (ops/discard-edge e)])]))])
             (when (and writable? (if rs (seq open-rs) (or (nil? max) (< n max) (= 1 max))))
               [picker {:kinds (if rs (set (mapcat :to open-rs)) tos) :taken (set (map :to es))
                        :label (t :ui/ref-search {"{type}" tl})
                        :on-pick (fn [{to-id :id kind :kind}]
                                   ;; at a max of 1 a pick replaces the one there — of its own rule's end
                                   (let [r (some #(when (some #{kind} (:to %)) %) rs)
                                         was (if rs
                                               (when (and (= 1 (:max r)) (= 1 (:n r)))
                                                 (some #(when (some #{(get-in kg [:concepts (:to %) :kind])} (:to r)) (:to %)) es))
                                               (when (and (= 1 max) (= 1 n)) (:to (first es))))]
                                     (store/append! (ops/change (concat (when was [[:edge-remove id relation was]])
                                                                        [[:edge-set id relation to-id {:status :accepted :provenance :authored}]])))))}])])
          (when (and few (not reading?)) [:p.node-gaps.parts-few (few-line few)])])])))
