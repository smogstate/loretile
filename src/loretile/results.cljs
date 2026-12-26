(ns loretile.results
  "What a view's results can be asked and given (wiki/Views.md § Compare ·
   § Acting on results):

   COMPARE — a view that is ONE query or filter, against the graph as it was
   recorded on a date (`POST /api/graph/compare`): what came in, what is
   gone, what changed since; a table's then and now.

   ACT — on the nodes a view shows: a field set on every one, their type
   changed, each linked to one node. Each is ONE change (ops/set-field,
   retype, link-each) written as this person through the guard — refused
   whole when any node does not fit, taken back whole by Undo — and asked
   with its count before it is written."
  (:require [cljs.reader]
            [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.fold :as fold]
            [loretile.fields :as fields]
            [loretile.filters :as filters]
            [loretile.final :as final]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.ops :as ops]
            [loretile.profile :as profile]
            [loretile.query :as query]
            [loretile.scene :as scene]
            [loretile.store :as store]
            [loretile.sync :as sync]))

;; --- compare ---------------------------------------------------------------------------

(defn comparable
  "The scene on, as compare takes it — {:text} (every view is a query) — or
   nil when a part CALLs the graph's algorithms (they read it only as it is now)."
  []
  (when-let [text (:text (first (scene/recipe)))]
    (let [{:keys [parts]} (query/parse-view text)]
      (when (and (seq parts) (not-any? (fn [p] (some :call (:matches (:query p)))) parts))
        {:text text}))))

(defonce compare-open (r/atom nil))   ; nil | {:at ms :answer … :error …}
(defonce act-open (r/atom nil))       ; nil | {:kind :field|:type|:link …}

;; a panel answers for ONE view of one graph as it stands: another graph,
;; another view or the past view closes both (an open Act would otherwise
;; write to the new view's nodes)
(defonce ^:private close-on-change
  (doseq [[a k] [[store/current ::graph] [scene/state ::scene] [store/as-of ::as-of]]]
    (add-watch a k (fn [_ _ o n] (when (not= o n) (reset! compare-open nil) (reset! act-open nil))))))

(defn- day-ago [n] (- (js/Date.now) (* n 24 3600 1000)))
(defn- local-date
  "Day `ms` as the person's calendar has it (YYYY-MM-DD, local time — never UTC's day)."
  [ms]
  (let [d (js/Date. ms) two #(.padStart (str %) 2 "0")]
    (str (.getFullYear d) "-" (two (inc (.getMonth d))) "-" (two (.getDate d)))))

(defn- run-compare! [at]
  (let [{:keys [text filter?]} (comparable)]
    (swap! compare-open assoc :at at :busy true :answer nil :error nil)
    ;; an answer to an older date is dropped: only the date asked last is shown
    (-> (sync/graph-op "compare" {:graph @store/current :text text :filter? (boolean filter?) :at at})
        (p/then #(when (= at (:at @compare-open)) (swap! compare-open assoc :answer (js->clj (js/JSON.parse %) :keywordize-keys true) :busy false)))
        (p/catch #(when (= at (:at @compare-open)) (swap! compare-open assoc :error (ex-message %) :busy false))))))

(defn- node-links [pairs]
  (for [[id title] (take 100 pairs)]
    ^{:key id} [:a.cmp-node {:href (str "#/c/" (js/encodeURIComponent id))} title]))

(defn- clj->js-table
  "A table as the server answers it (keywordized) → as the view bar draws
   one (string keys, like a scene's info)."
  [{:keys [columns rows]}]
  {"columns" columns "rows" (mapv (fn [row] (mapv #(if (map? %) {"id" (:id %) "title" (:title %)} %) row)) rows)})

(defn compare-panel
  "Under the view bar: the date to compare with and what changed since."
  [table-view]
  (when-let [{:keys [at answer error busy]} @compare-open]
    [:div.compare-panel {:role "region" :aria-label (t :ui/cmp-title)
                         :on-key-down #(when (= "Escape" (.-key %)) (.stopPropagation %) (reset! compare-open nil))}
     [:div.fx-head [:b (t :ui/cmp-title)]
      [:button.link.cmp-close {:on-click #(reset! compare-open nil)} (t :ui/fx-cancel)]]
     [:label.cmp-date (t :ui/cmp-since) " "
      [:input {:type "date" :default-value (local-date (or at (day-ago 7))) :max (local-date (js/Date.now))
               :on-change #(let [v (.. % -target -value)]
                             ;; the end of that day: what was recorded by then
                             (when (seq v) (run-compare! (+ (.getTime (js/Date. (str v "T23:59:59.999"))) 0))))}]]
     (cond
       busy [:p.muted (t :ui/server-graphs-loading)]
       error [:p.fx-problems error]
       (:then-table answer) [:div.cmp-tables
                             [:p.muted (t :ui/cmp-then {"{date}" (local-date at)})] [table-view (clj->js-table (:then-table answer))]
                             [:p.muted (t :ui/cmp-now)] [table-view (clj->js-table (:now-table answer))]]
       answer (let [{:keys [added removed changed then now]} answer]
                [:div.cmp-lists
                 [:p (t :ui/cmp-summary {"{then}" then "{now}" now "{a}" (count added) "{r}" (count removed) "{c}" (count changed)})]
                 (when (seq added) [:p.cmp-added [:b (t :ui/cmp-added)] " " (node-links added)])
                 (when (seq removed) [:p.cmp-removed [:b (t :ui/cmp-removed)] " " (for [[id title] (take 100 removed)] ^{:key id} [:span.cmp-node title])])
                 (when (seq changed) [:p.cmp-changed [:b (t :ui/cmp-changed)] " " (node-links changed)])]))]))

(defn open-compare!
  "The compare panel, asked at once for a week ago."
  []
  (reset! compare-open {})
  (run-compare! (day-ago 7)))

;; --- act -------------------------------------------------------------------------------

(defn- complete-ids
  "The view's COMPLETE nodes — the server runs its recipe up to the action
   bound, never the map's 2 000 — a promise of {:ids :truncated?} or {:problems}."
  []
  (p/then (sync/graph-op "result" {:graph @store/current :recipe (scene/recipe)}) cljs.reader/read-string))

(defn- judged
  "Change `e` judged by the server's guard, nothing written: a promise of its problems."
  [e]
  (p/then (sync/graph-op "check-change" {:graph @store/current :ops (:ops e) :actor (:id @store/author)})
          #(:problems (cljs.reader/read-string %))))

(defn- field-input
  "The value input for field `f` as the ontology declares it: a number, yes /
   no, one of an enum's values (by its label), else text. `change!` gets the
   value, `::clear` when the person chose to take the field off, or nil while
   nothing is chosen — an empty box never means «take it off»."
  [{:keys [bases enum labels]} change!]
  (let [kinds (set bases)
        pick #(case % "" nil "::clear" ::clear %)
        clear [:option {:value "::clear"} (t :ui/act-clear)]]
    (cond
      (seq enum) [:select.act-value {:on-change #(change! (pick (.. % -target -value)))}
                  [:option {:value ""} (t :ui/act-pick-value)]
                  (for [v (sort enum)] ^{:key v} [:option {:value v} (fields/label labels v)])
                  clear]
      (= #{"boolean"} kinds) [:select.act-value {:on-change #(change! (case (.. % -target -value) "yes" true "no" false "::clear" ::clear nil))}
                              [:option {:value ""} (t :ui/act-pick-value)]
                              [:option {:value "yes"} (t :ui/filter-yes)] [:option {:value "no"} (t :ui/filter-no)]
                              clear]
      :else
      (r/with-let [cleared (r/atom false) typed (atom nil)]
        [:span.act-row
         (when-not @cleared
           (if (some #{"integer" "number"} kinds)
             [:input.act-value {:type "number" :step "any"
                                :on-change #(change! (reset! typed (let [n (js/parseFloat (.. % -target -value))] (when-not (js/isNaN n) n))))}]
             [:input.act-value {:type "text" :on-change #(change! (reset! typed (let [v (.. % -target -value)] (when-not (str/blank? v) v))))}]))
         [:label.check.act-clear [:input {:type "checkbox" :checked @cleared
                                          :on-change #(do (swap! cleared not) (change! (if @cleared ::clear @typed)))}]
          " " (t :ui/act-clear)]]))))

(defn- target-search
  "The node to link to: the server's search, a tap picks one."
  [picked]
  (r/with-let [hits (r/atom []) timer (atom nil)]
    [:div.act-target
     (if-let [{:keys [title]} @picked]
       [:span.act-picked title " " [:button.link {:on-click #(reset! picked nil)} "×"]]
       [:<>
        [:input.act-search {:type "search" :placeholder (t :ui/act-target) :aria-label (t :ui/act-target)
                            :on-change #(let [v (.. % -target -value)]
                                          (js/clearTimeout @timer)
                                          (reset! timer (js/setTimeout (fn [] (when (seq v)
                                                                                (p/then (sync/search @store/current v 8)
                                                                                        (fn [hs] (reset! hits (filterv (fn [h] (= "concepts" (:class h))) hs))))))
                                                                       150)))}]
        (for [h @hits] ^{:key (:id h)} [:button.act-hit {:on-click #(reset! picked h)} (:title h)])])]))

(defn- change-of
  "The ONE change the form describes for nodes `ids`, or nil while it is not complete."
  [{:keys [kind field value type relation direction]} picked ids]
  (case kind
    :field (when (and (seq field) (some? value)) (ops/set-field ids field (when-not (= ::clear value) value)))
    :type (when type (ops/retype ids (keyword type)))
    :link (when (and relation picked) (ops/link-each ids (keyword relation) (:id picked) (if (= "in" direction) :in :out)))
    nil))

(defn- prepare!
  "Apply pressed: the view's complete nodes (refused past the bound), the
   change for all of them judged by the server — what would not fit listed,
   nothing written — then the question with its count."
  [picked error-text]
  (swap! act-open assoc :busy true :error nil :problems nil :reasons nil :confirm nil)
  (-> (complete-ids)
      (p/then (fn [{:keys [ids truncated problems why]}]
                (cond
                  (seq problems) (swap! act-open assoc :busy false :error (filters/problems-text problems why))
                  truncated (swap! act-open assoc :busy false :error (t :ui/act-too-many {"{n}" (i18n/num 5000)}))
                  :else
                  (let [e (change-of @act-open @picked ids)]
                    (if (empty? (:ops e))
                      (swap! act-open assoc :busy false :error (t :ui/act-nothing))
                      (p/then (judged e)
                              (fn [ps]
                                (if (seq ps)
                                  (swap! act-open assoc :busy false :problems ps
                                         ;; one line per REASON: its first case and how many more there are
                                         :reasons (vec (for [[_ g] (group-by :error ps)] [(error-text (first g)) (dec (count g))])))
                                  ;; the question is asked of the nodes as they stand: the write is made against them (ops/based)
                                  (swap! act-open assoc :busy false :confirm {:n (count ids) :ops (count (:ops e)) :base (store/seed-head @store/current)})))))))))
      (p/catch #(swap! act-open assoc :busy false :error (ex-message %)))))

(defn- write!
  "Write pressed: the complete nodes asked AGAIN — a view that changed since
   the question asks again with its new count — then the one change."
  [picked error-text]
  (let [{asked :n base :base} (:confirm @act-open)]
    (swap! act-open assoc :busy true)
    (-> (complete-ids)
        (p/then (fn [{:keys [ids truncated]}]
                  (cond
                    truncated (swap! act-open assoc :busy false :confirm nil :error (t :ui/act-too-many {"{n}" (i18n/num 5000)}))
                    (not= asked (count ids)) (swap! act-open assoc :busy false :confirm {:n (count ids) :changed true})
                    ;; a node changed since the question: refused (:stale-base), asked again on Apply
                    :else (store/after! (store/append! (ops/based (change-of @act-open @picked ids) base))
                                        (fn [err] (if (nil? err)
                                                    (reset! act-open nil)
                                                    (swap! act-open assoc :busy false :confirm nil :error (error-text err))))))))
        (p/catch #(swap! act-open assoc :busy false :error (ex-message %))))))

(defn- misfit-count
  "How many NODES or links the problems name: a misfit is one problem for all
   it refuses (it said «(1)» for 16 nodes, the exploratory test 2026-12-20)."
  [problems]
  (reduce + (map #(if (#{:property-misfit :edge-misfit} (:error %)) (count (:detail %)) 1) problems)))

(defn- act-form
  [error-text]
  (r/with-let [picked (r/atom nil)]
    (let [{:keys [kind field value type relation direction confirm error problems busy] :as st} @act-open
          n (count (get (scene/info) "ids"))
          kg (store/kg) p (store/profile-of kg)
          voc (filters/vocabulary)
          ;; what the view's own nodes can take: their types' fields, relations that may start or end at them
          in-view (set (keep #(get-in kg [:concepts % :kind]) (get (scene/info) "ids")))
          ftypes (if (seq in-view) (select-keys (:types voc) (map name in-view)) (:types voc))
          fields (->> ftypes vals (mapcat (comp keys :fields)) distinct sort)
          fits? (fn [rel] (or (empty? in-view)
                              ;; an end at an interface stands for the types implementing it
                              (some (set (map name in-view))
                                    (mapcat #(or (get-in voc [:interfaces (name %)]) [(name %)]) (concat (:from rel) (:to rel))))
                              (and (empty? (:from rel)) (empty? (:to rel)))))
          ;; a choice made again asks again, and a new field starts with no value
          put! (fn [k v] (swap! act-open #(-> % (assoc k v) (dissoc :confirm :error :problems :reasons) (cond-> (= :field k) (dissoc :value)))))
          ready? (case kind :field (and (seq field) (some? value)) :type type :link (and relation @picked) false)]
      [:div.act-panel {:role "region" :aria-label (t :ui/act-title {"{n}" n})
                       :on-key-down #(when (= "Escape" (.-key %)) (.stopPropagation %) (reset! act-open nil))}
       [:div.fx-head [:b (t :ui/act-title {"{n}" n})]
        [:button.link.act-close {:on-click #(reset! act-open nil)} (t :ui/fx-cancel)]]
       [:select.act-kind {:value (name kind) :on-change #(reset! act-open {:kind (keyword (.. % -target -value))})}
        [:option {:value "field"} (t :ui/act-field)]
        [:option {:value "type"} (t :ui/act-type)]
        [:option {:value "link"} (t :ui/act-link)]]
       (case kind
         :field [:div.act-row
                 [:select.act-field {:value (or field "") :on-change #(put! :field (.. % -target -value))}
                  [:option {:value ""} (t :ui/act-pick-field)]
                  (for [f fields] ^{:key f} [:option {:value f} f])]
                 (when (seq field)
                   ^{:key field} [field-input (some #(get-in % [:fields field]) (vals ftypes)) #(put! :value %)])]
         :type [:select.act-type {:value (or type "") :on-change #(put! :type (not-empty (.. % -target -value)))}
                [:option {:value ""} (t :ui/act-pick-type)]
                (for [nt (profile/node-types p)] ^{:key (:id nt)} [:option {:value (name (:id nt))} (profile/shown nt :label)])]
         :link [:div.act-row
                [:select.act-relation {:value (or relation "") :on-change #(put! :relation (not-empty (.. % -target -value)))}
                 [:option {:value ""} (t :ui/act-pick-relation)]
                 (for [rel (profile/relations p) :when (and (not= :grounded-in (:id rel)) (fits? rel))]
                   ^{:key (:id rel)} [:option {:value (name (:id rel))} (profile/shown rel :label)])]
                [:select.act-direction {:value (or direction "out") :on-change #(put! :direction (.. % -target -value))}
                 [:option {:value "out"} (t :ui/act-out)] [:option {:value "in"} (t :ui/act-in)]]
                [target-search picked]])
       (when error [:p.fx-problems error])
       ;; judged before it is asked: what would not fit, each said why — nothing written
       (when (seq problems)
         [:div.act-problems [:p.fx-problems (t :ui/act-would-not-fit {"{n}" (misfit-count problems)})]
          [:ul.fx-problems (for [[i [x more]] (map-indexed vector (:reasons st))]
                             ^{:key i} [:li x (when (pos? more) [:span.muted " " (t :ui/act-more-like {"{n}" more})])])]])
       (cond
         busy [:p.muted (t :ui/server-graphs-loading)]
         confirm [:div.row
                  [:span (cond (:changed confirm) (t :ui/act-view-changed {"{n}" (:n confirm)})
                               (and (= :field kind) (= ::clear value)) (t :ui/act-confirm-clear {"{n}" (:n confirm) "{field}" field})
                               :else (t :ui/act-confirm {"{n}" (:n confirm)}))]
                  (if (:changed confirm)
                    [:button.primary.act-apply {:on-click #(prepare! picked error-text)} (t :ui/act-apply {"{n}" (:n confirm)})]
                    [final/button :button.primary.act-do {:on-click #(write! picked error-text)} (t :ui/act-do)])
                  [:button.act-back {:on-click #(swap! act-open dissoc :confirm)} (t :ui/fx-cancel)]]
         ;; absent until the form says what to do, and the view has nodes
         (and ready? (pos? n)) [:button.primary.act-apply {:on-click #(prepare! picked error-text)} (t :ui/act-apply {"{n}" n})])])))

(defn act-panel
  "Under the view bar: what to do with the nodes the view shows — ALL of them,
   asked of the server (up to 5 000), judged before it is asked, asked with
   its count, asked again if the view changed meanwhile. `error-text` words a
   refusal of the guard."
  [error-text]
  (when @act-open [act-form error-text]))
