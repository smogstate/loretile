(ns loretile.actions
  "An add-on's ACTIONS on a node (wiki/Flow.md § 14, E2): the buttons the
   server says apply to it for this person (`sync/addon-actions` — the type,
   the condition, the roles, the requirements judged there), in the node's
   popup and its menu. Running one: its form first when it has one (the
   type's fields, `fields/form`), then `POST <edge>/action` with an E18
   ticket for the person (`api/ticket`) and {action node graph values} — with
   {parts links} beside `values` when the form's type has owned parts or
   link-ruled references (loretile.parts, `parts/input-of`); a form type
   with a wizard walks it in pages (loretile.wizard-card), the same body — a
   file field's file first to `<edge>/upload` (`fields/upload!`); the
   answer said under the buttons — done, with a link to what it made ({graph
   case|node}), a `view-text` opened as a query view, or the edge's refusal
   in its words."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.fields :as fields]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.parts :as parts]
            [loretile.scene :as scene]
            [loretile.store :as store]
            [loretile.sync :as sync]
            [loretile.wizard-card :as wizard-card]))

(defonce ^:private forms (r/atom {}))     ; [gid node] → {:action id :values {} :whole item :tried? bool}
(defonce ^:private answers (r/atom {}))   ; [gid node] → {:label :busy? :href :text :error}
;; how many actions the add-on answered done: a view of what they change (a process's
;; cases, a case's state) watches it and asks again (loretile.processes)
(defonce answered (r/atom 0))

(defn label "An action's label in the app's language, else English, else any." [{l :label id :id}]
  (or (get l @i18n/locale) (:en l) (first (vals l)) id))

(defn- words
  "An edge's answer `text` (JSON {error|text|message} or text) as words."
  [text status]
  (let [v (try (js->clj (js/JSON.parse text) :keywordize-keys true) (catch :default _ nil))]
    (or (when (map? v) (some #(when (string? %) %) [(:error v) (:text v) (:message v)]))
        (not-empty text)
        (str "HTTP " status))))

(defn- link-of
  "What an answer made — {graph node|case} (Flow's Start: {case graph release}) — as a deep link."
  [{:keys [graph node case]}]
  (let [node (or node case)]
    (when (string? graph)
      (str "#/g/" (js/encodeURIComponent graph) (when (string? node) (str "/c/" (js/encodeURIComponent node)))))))

(defn- open-view!
  "An answer's `view-text` opened as a query view (a draft, never saved) on
   graph `g` — the open one, or `g` opened first."
  [g text]
  (let [draft! #(scene/draft! [{:step "query" :text text}])]
    (if (or (not (string? g)) (= g @store/current))
      (draft!)
      (do (add-watch store/current ::view (fn [_ _ _ now] (when (= now g) (remove-watch store/current ::view) (js/setTimeout draft! 0))))
          (set! js/location.hash (str "#/g/" (js/encodeURIComponent g)))))))

(defn run-action!
  "Action `a` on node `node` of graph `gid`, with its form's `values` (and
   `more` — the form's {\"parts\" \"links\"}, `parts/input-of`): a ticket for
   the person, then the add-on's edge. A promise."
  [gid node a values & [more]]
  (let [k [gid node]]
    (swap! forms dissoc k)
    (swap! answers assoc k {:label (label a) :busy? true})
    (-> (p/let [^js tr (js/fetch "api/ticket" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str {:client (:addon a) :locale (name @i18n/locale)})})
                tt (.text tr)
                _ (when-not (.-ok tr) (p/rejected (ex-info (words tt (.-status tr)) {})))
                ^js r (js/fetch (:url a) #js {:method "POST"
                                              :headers #js {"content-type" "application/json" "authorization" (str "Bearer " (.-ticket (js/JSON.parse tt)))}
                                              :body (js/JSON.stringify (clj->js (merge {:action (:id a) :node node :graph gid :values (or values {})} more)))})
                text (.text r)]
          (if (.-ok r)
            (let [v (try (js->clj (js/JSON.parse text) :keywordize-keys true) (catch :default _ nil))]
              (if (and (map? v) (string? (:view-text v)))
                ;; «where is it»: its view shown on the map, its title said
                (do (swap! answers assoc k {:label (label a) :text (:title v)})
                    (open-view! (or (:graph v) gid) (:view-text v)))
                (swap! answers assoc k {:label (label a) :href (when (map? v) (link-of v)) :text (when (map? v) (:text v))}))
              (swap! answered inc))
            (swap! answers assoc k {:label (label a) :error (words text (.-status r))})))
        (p/catch (fn [e] (swap! answers assoc k {:label (label a)
                                                  :error (if (instance? js/TypeError e) (t :ui/action-unreachable) (ex-message e))}))))))

(defn- profile-of
  "Graph `gid`'s ontology — the ACTION's graph's, never the open one's: on
   #/processes a Start form's type lives in the definitions graph (its copy
   of the case type's ontology), as the server read it for the action. nil
   while its rows have not come (`store/kg-of` asks for them)."
  [gid]
  (some-> (store/kg-of gid) store/profile-of))

(defn begin!
  "Action `a` started on node `node`: its form opened when it has fields,
   else run at once."
  [gid node a]
  (if (or (seq (:fields a)) (parts/relations (profile-of gid) (some-> (:form a) keyword)))
    (do (swap! answers dissoc [gid node]) (swap! forms assoc [gid node] {:action (:id a) :values {} :whole (parts/item (some-> (:form a) keyword))}))
    (run-action! gid node a nil)))

(defonce ^:private confirming (r/atom nil))   ; [gid node action-id] asking to be confirmed

(defn section
  "The node's actions — absent when none applies — the open form, the last
   answer. `opts` {:confirm {action-id words} — those asked to be confirmed
   in place first (never window.confirm), :apart #{action-id} — set apart
   from the others, at the row's end}: the caller knows which of an add-on's
   actions undo work (Flow's Cancel, loretile.processes)."
  [gid node & [{:keys [confirm apart]}]]
  (let [as (sync/addon-actions gid node)
        k [gid node]
        {:keys [action values tried?]} (get @forms k)
        p (profile-of gid)
        open (some #(when (= action (:id %)) %) as)
        {:keys [busy? href text error] :as ans} (get @answers k)
        sure (some #(when (= @confirming (conj k (:id %))) %) as)
        button (fn [a] ^{:key (str (:addon a) "/" (:id a))}
                 [:button.btn.addon-action {:data-action (:id a) :disabled busy?
                                            :on-click #(if (get confirm (:id a)) (reset! confirming (conj k (:id a))) (begin! gid node a))} (label a)])]
    (when (or (seq as) ans)
      [:div.addon-actions
       [:div.row
        (for [a (remove #(contains? apart (:id %)) as)] (button a))
        (when-let [xs (seq (filter #(contains? apart (:id %)) as))]
          [:span.addon-actions-apart (for [a xs] (button a))])]
       (when sure
         [:div.addon-action-confirm {:role "alertdialog" :aria-label (label sure)}
          [:p (get confirm (:id sure))]
          [:div.row
           [:button.btn.danger.addon-action-confirm-yes {:on-click #(do (reset! confirming nil) (begin! gid node sure))} (t :ui/confirm)]
           [:button.btn.addon-action-confirm-back {:on-click #(reset! confirming nil)} (t :ui/confirm-back)]]])
       (when (and open (seq (:wizard open)))
         ;; the form type's WIZARD: the same values and parts, walked in pages; the same body
         ^{:key (str (:addon open) "/" (:id open))}
         [:div.addon-action-form
          [wizard-card/card {:st (r/cursor forms [k :whole]) :pages (:wizard open) :p p :kind (keyword (:form open)) :graph gid
                             :fields (:fields open) :all-fields (:fields open) :relations? true
                             :draft (str "action " gid " " node " " (:addon open) "/" (:id open))
                             :upload {:client (:addon open) :url (str/replace (:url open) #"/action$" "/upload")
                                      :headers {"x-graph" gid "x-process" node}}
                             :on-cancel #(swap! forms dissoc k)
                             :submits [{:label (label open)
                                        :attrs {:class "addon-action-send"}
                                        :on-submit (fn [it] (run-action! gid node open (:props it) (when (seq (:links it)) (parts/input-of p it))) true)}]}]])
       (when (and open (empty? (:wizard open)))
         [:div.addon-action-form
          [fields/form (:fields open) values (fn [n v] (swap! forms update-in [k :values] #(if (nil? v) (dissoc % n) (assoc % n v)))) {}
           ;; a file field's file goes to the same edge: <edge>/upload, the graph and the node it is on
           {:upload {:client (:addon open) :url (str/replace (:url open) #"/action$" "/upload")
                     :headers {"x-graph" gid "x-process" node}}}]
          ;; the form type's owned parts and references, sent beside its values
          [parts/links-editor {:st forms :path [k :whole] :depth 1 :tried? tried? :p p :create? true :graph gid}]
          (when tried? (when-let [w (parts/summary p (get-in @forms [k :whole]))] [:p.conv-error.parts-summary {:role "alert"} w]))
          [:div.row
           [:button.btn.primary.addon-action-send
            {:on-click #(let [{:keys [values whole]} (get @forms k)]
                          (if (seq (parts/blocking p whole))
                            (do (swap! forms assoc-in [k :tried?] true) (r/after-render (fn [] (parts/focus-first-problem! ".addon-action-form"))))
                            (run-action! gid node open values (when (seq (:links whole)) (parts/input-of p whole)))))}
            (label open)]
           [:button.btn.addon-action-cancel {:on-click #(swap! forms dissoc k)} (t :ui/cancel)]]])
       (cond
         busy? [:p.muted.addon-action-busy (t :ui/action-busy {"{label}" (:label ans)})]
         error [:p.conv-error.addon-action-error {:role "alert"} (t :ui/action-failed {"{label}" (:label ans) "{why}" error})]
         ans [:p.addon-action-done (t :ui/action-done {"{label}" (:label ans)})
              (when text [:<> " " text])
              (when href [:<> " " [:a.addon-action-link {:href href} (t :ui/action-open)]])])])))
