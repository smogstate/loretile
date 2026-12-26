(ns loretile.actions
  "An add-on's ACTIONS on a node (wiki/Flow.md § 14, E2): the buttons the
   server says apply to it for this person (`sync/addon-actions` — the type,
   the condition, the roles, the requirements judged there), in the node's
   popup and its menu. Running one: its form first when it has one — a
   DIALOG over the page, a full-screen sheet on a narrow screen (the type's
   fields, `fields/form`, required ones judged before anything is sent; a
   draft kept when it closes unsent) — else at once, its button saying it
   runs; then `POST <edge>/action` with an E18
   ticket for the person (`api/ticket`) and {action node graph values} — with
   {parts links} beside `values` when the form's type has owned parts or
   link-ruled references (loretile.parts, `parts/input-of`); a form type
   with a wizard walks it in pages (loretile.wizard-card), the same body — a
   file field's file first to `<edge>/upload` (`fields/upload!`); the
   answer: a new CASE ({case graph}) — the person stays; «Case started · Open»
   (loretile.processes), a `view-text` opens as a query view, another is said under the
   buttons with a link to what it made; a refusal in the edge's words —
   inside the dialog (its values kept), else beside the button."
  (:require ["react-dom" :refer [createPortal]]
            [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.fields :as fields]
            [loretile.final :as final]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.notice :as notice]
            [loretile.overlay :as overlay]
            [loretile.parts :as parts]
            [loretile.scene :as scene]
            [loretile.store :as store]
            [loretile.sync :as sync]
            [loretile.wizard-card :as wizard-card]))

(defonce ^:private forms (r/atom {}))     ; [gid node] → {:action id :whole item :tried? :busy? :error :offer}
(defonce ^:private answers (r/atom {}))   ; [gid node] → {:id :label :busy? :href :text :error}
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
  "What an answer made — {graph node|case} — as a deep link: a CASE (Flow's
   Start: {case graph release}) its case page, a node its popup."
  [{:keys [graph node case]}]
  (when (string? graph)
    (str "#/g/" (js/encodeURIComponent graph)
         (cond (string? case) (str "/case/" (js/encodeURIComponent case))
               (string? node) (str "/c/" (js/encodeURIComponent node))))))

(defn- open-view!
  "An answer's `view-text` opened as a query view (a draft, never saved) on
   graph `g` — the open one, or `g` opened first."
  [g text]
  (let [draft! #(scene/draft! [{:step "query" :text text}])]
    (if (or (not (string? g)) (= g @store/current))
      (draft!)
      (do (add-watch store/current ::view (fn [_ _ _ now] (when (= now g) (remove-watch store/current ::view) (js/setTimeout draft! 0))))
          (set! js/location.hash (str "#/g/" (js/encodeURIComponent g)))))))

;; the case an action just started, [graph case]: the person STAYS where they are and a notice says so with
;; «Open» (loretile.processes watches it); a list showing it marks it for a moment
(defonce started (r/atom nil))

(defn- send!
  "Action `a` on node `node` of graph `gid` with `values` (and `more`, the
   form's {\"parts\" \"links\"}): a ticket for the person, then the add-on's
   edge. → a promise of its answer (a map, or nil), rejected with the edge's
   refusal in words."
  [gid node a values more]
  (-> (p/let [^js tr (js/fetch "api/ticket" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str {:client (:addon a) :locale (name @i18n/locale)})})
              tt (.text tr)
              _ (when-not (.-ok tr) (p/rejected (ex-info (words tt (.-status tr)) {})))
              ^js r (js/fetch (:url a) #js {:method "POST"
                                            :headers #js {"content-type" "application/json" "authorization" (str "Bearer " (.-ticket (js/JSON.parse tt)))}
                                            :body (js/JSON.stringify (clj->js (merge {:action (:id a) :node node :graph gid :values (or values {})} more)))})
              text (.text r)]
        (if (.-ok r)
          (let [v (try (js->clj (js/JSON.parse text) :keywordize-keys true) (catch :default _ nil))] (when (map? v) v))
          (p/rejected (ex-info (words text (.-status r)) {}))))
      (p/catch (fn [e] (p/rejected (ex-info (if (instance? js/TypeError e) (t :ui/action-unreachable) (ex-message e)) {}))))))

(defn- done!
  "Action `a` on [gid node] answered `v`: a view shown; a new CASE — the
   person stays where they are (`started`: a notice says «Case started ·
   Open», loretile.processes); else the answer said in a notice, with «Open»
   when it made something."
  [gid node a v]
  (let [said! (fn [text href]
                (notice/notice! {:kind :done :text (str (t :ui/action-done {"{label}" (label a)}) (when text (str " " text)))
                                 :action (when href {:label (t :ui/action-open) :run #(set! js/location.hash href)})}))]
    (swap! answers dissoc [gid node])
    (cond
      ;; «where is it»: its view shown on the map, its title said
      (string? (:view-text v)) (do (said! (:title v) nil)
                                   (open-view! (or (:graph v) gid) (:view-text v)))
      (and (string? (:case v)) (string? (:graph v)))
      (reset! started [(:graph v) (:case v)])
      :else (said! (:text v) (link-of v)))
    (swap! answered inc)))

(defn run-action!
  "Action `a` on node `node` of graph `gid`, at once (no form): its button
   says it is busy, a refusal is said beside it. A promise."
  [gid node a values & [more]]
  (let [k [gid node]]
    (swap! answers assoc k {:id (:id a) :label (label a) :busy? true})
    (-> (send! gid node a values more)
        (p/then #(done! gid node a %))
        (p/catch (fn [e] (swap! answers assoc k {:id (:id a) :label (label a) :error (ex-message e)}))))))

(defn action-of "Action `id` of the add-on's on [gid node] for this person, or nil (it does not apply)." [gid node id]
  (some #(when (= id (:id %)) %) (sync/addon-actions gid node)))

(defn busy? "Is action `id` on [gid node] running (sent, not yet answered)?" [gid node id]
  (let [ans (get @answers [gid node])] (boolean (and (:busy? ans) (= id (:id ans))))))

(defn- profile-of
  "Graph `gid`'s ontology — the ACTION's graph's, never the open one's: on
   #/processes a Start form's type lives in the definitions graph (its copy
   of the case type's ontology), as the server read it for the action. nil
   while its rows have not come (`store/kg-of` asks for them)."
  [gid]
  (some-> (store/kg-of gid) store/profile-of))

(defn- draft-of "The draft target of action `a`'s form on [gid node] (wizard-card's, the same)." [gid node a]
  (str "action " gid " " node " " (:addon a) "/" (:id a)))

(defn begin!
  "Action `a` started on node `node`: its form opened (a dialog) when it asks
   anything, else run at once. A flat form's draft is offered."
  [gid node a]
  (let [k [gid node] kind (some-> (:form a) keyword)]
    ;; a field the engine writes (Flow's state, initiator, release) is no person's: only those asked count
    (if (or (seq (remove :written-by (:fields a))) (parts/relations (profile-of gid) kind))
      (do (swap! answers dissoc k)
          (swap! forms assoc k {:action (:id a) :whole (parts/item kind)})
          (when (empty? (:wizard a))
            (-> (wizard-card/drafts! {:op "get" :target (draft-of gid node a)})
                (p/then (fn [{d :draft at :updated}]
                          (when (and (map? (:item d)) (= (:kind (:item d)) kind) (= (:id a) (get-in @forms [k :action])))
                            (swap! forms assoc-in [k :offer] {:draft d :at at}))))
                (p/catch (fn [_] nil)))))
      (run-action! gid node a nil))))

(defn- close!
  "The form on `k` closed unsent: a flat one's values kept as a draft (a
   wizard keeps its own as it unmounts)."
  [k a]
  ;; a field commits its value as it loses focus: before the form is read
  (some-> js/document.activeElement .blur)
  (when-let [whole (some-> (get-in @forms [k :whole]) fields/settled)]
    (swap! forms dissoc k)
    (when (and (empty? (:wizard a)) (not= whole (parts/item (:kind whole))))
      (-> (wizard-card/drafts! {:op "put" :target (apply draft-of (conj k a)) :draft {:item whole :at 0}}) (p/catch (fn [_] nil))))))

(defn- flat-problems
  "What stops the flat form of `a` sending `whole`: {:fields {name [reason]}
   :bad {name words} :parts? bool} — its fields judged as a wizard page judges
   them (wizard-card/page-problems), parts by `parts/blocking`."
  [p a whole]
  (let [kind (some-> (:form a) keyword)]
    (cond-> (select-keys (wizard-card/page-problems p kind {:fields (:fields a)} whole) [:fields :bad])
      (seq (parts/blocking p whole)) (assoc :parts? true))))

(defn- flat-form
  "The action's own fields, parts and references in one page; a sticky
   footer — Cancel left, the primary right — the missing said beside it."
  [k a p {:keys [submit-label busy-label]}]
  (let [[gid node] k
        {:keys [whole tried? busy? error offer]} (get @forms k)
        probs (when tried? (flat-problems p a whole))
        unfilled? (fn [f] (some #(= "required" (:rule %)) (get (:fields probs) (:name f))))
        n (count (filter unfilled? (:fields a)))
        ;; filled, but not as the type asks
        wrong (filter #(or (contains? (:bad probs) (:name %)) (and (contains? (:fields probs) (:name %)) (not (unfilled? %)))) (:fields a))
        submit! (fn []
                  (fields/commit-typed!)
                  (let [{:keys [whole]} (get @forms k)
                        pr (flat-problems p a whole)]
                    (if (seq pr)
                      (do (swap! forms assoc-in [k :tried?] true)
                          (r/after-render #(parts/focus-first-problem! ".action-dialog")))
                      (do (swap! forms update k assoc :busy? true :error nil)
                          (-> (send! gid node a (:props whole) (when (seq (:links whole)) (parts/input-of p whole)))
                              (p/then (fn [v] (swap! forms dissoc k)
                                        (-> (wizard-card/drafts! {:op "discard" :target (draft-of gid node a)}) (p/catch (fn [_] nil)))
                                        (done! gid node a v)))
                              ;; refused: said inside, the values kept
                              (p/catch (fn [e] (swap! forms update k assoc :busy? false :error (ex-message e)))))))))]
    [:div.addon-action-form
     (when offer
       [:div.wizard-draft {:role "status"}
        [:span (t :ui/wizard-draft {"{when}" (.toLocaleString (js/Date. (:at offer)))})]
        [:button.btn.wizard-resume {:type "button" :on-click #(swap! forms update k assoc :whole (wizard-card/resumed whole (:draft offer)) :offer nil :resumed (inc (get-in @forms [k :resumed] 0)))}
         (t :ui/wizard-resume)]
        [:button.btn.link.wizard-discard {:type "button" :on-click #(do (swap! forms update k dissoc :offer)
                                                                         (-> (wizard-card/drafts! {:op "discard" :target (draft-of gid node a)}) (p/catch (fn [_] nil))))}
         (t :ui/wizard-discard)]
        [wizard-card/unkept-note (:draft offer) (:fields a)]])
     ;; keyed by a resumed draft: semi-controlled inputs start from the item
     ^{:key (get-in @forms [k :resumed] 0)}
     [:div.action-dialog-fields
      [fields/held (:fields a) forms [k :whole] (:fields probs)
       ;; a file field's file goes to the same edge: <edge>/upload, the graph and the node it is on
       {:scope [::form k]
        :upload {:client (:addon a) :url (str/replace (:url a) #"/action$" "/upload")
                 :headers {"x-graph" gid "x-process" node}}}]
      ;; the form type's owned parts and references, sent beside its values
      [parts/links-editor {:st forms :path [k :whole] :depth 1 :tried? tried? :p p :create? true :graph gid}]]
     (when error [:p.conv-error.addon-action-error {:role "alert"} (t :ui/action-failed {"{label}" (label a) "{why}" error})])
     (when (and tried? (or (pos? n) (seq wrong) (:parts? probs)))
       [:p.conv-error.parts-summary.action-dialog-summary {:role "alert"}
        (str/join " · " (remove nil? [(when (pos? n) (t :ui/action-missing {"{n}" n}))
                                      (when (seq wrong) (t :ui/add-fix {"{fields}" (str/join ", " (map fields/field-label wrong))}))
                                      (when (:parts? probs) (parts/summary p whole))]))])
     [:div.wizard-foot
      [:button.btn.addon-action-cancel {:type "button" :on-click #(close! k a)} (t :ui/cancel)]
      [final/button :button.btn.primary.addon-action-send {:type "button" :disabled busy? :on-click submit!}
       (if busy? busy-label submit-label)]]]))

(defn- dialog
  "Action `a`'s form over the page (portalled to the body: a popup's own
   layout never holds it): a dialog, a full-screen sheet at ≤ 700 px. Its
   header names the action and the node (`opts` :name, :subtitle), a close
   icon; then the type's wizard when it declares one, else the flat form.
   Esc, the close icon, Cancel, a click beside it or another address close
   it, keeping a draft."
  [k a p {:keys [name subtitle] :as opts}]
  (r/with-let [hid (str "act-" (random-uuid))
               off! #(close! k a)
               _ (js/window.addEventListener "hashchange" off!)]
    (let [[gid node] k
          name (or name (some-> (store/kg-of gid) (get-in [:concepts node]) :title))]
      (createPortal
       (r/as-element
        [overlay/dialog {:class "modal action-modal" :labelledby hid :on-close #(close! k a)}
         [:div.form.action-dialog {:data-action (:id a)}
          [:div.action-dialog-head
           [:div.action-dialog-titles
            [:h3 {:id hid} (if name (t :ui/action-dialog-title {"{label}" (label a) "{name}" name}) (label a))]
            (when subtitle [:p.muted.action-dialog-sub subtitle])]
           [:button.btn.link.action-dialog-x {:type "button" :aria-label (t :ui/close) :on-click #(close! k a)} [icons/icon :close]]]
          (if (seq (:wizard a))
            ;; the form type's WIZARD: the same values and parts, walked in pages; the same body
            [:div.addon-action-form
             [wizard-card/card {:st (r/cursor forms [k :whole]) :pages (:wizard a) :p p :kind (keyword (:form a)) :graph gid
                                :fields (:fields a) :all-fields (:fields a) :relations? true
                                :draft (draft-of gid node a)
                                :upload {:client (:addon a) :url (str/replace (:url a) #"/action$" "/upload")
                                         :headers {"x-graph" gid "x-process" node}}
                                :on-cancel #(close! k a)
                                :submits [{:label (:submit-label opts)
                                           :attrs {:class "addon-action-send"}
                                           :on-submit (fn [it]
                                                        (p/let [v (send! gid node a (:props it) (when (seq (:links it)) (parts/input-of p it)))]
                                                          (swap! forms dissoc k)
                                                          (done! gid node a v)
                                                          true))}]}]]
            [flat-form k a p opts])]])
       js/document.body))
    (finally (js/window.removeEventListener "hashchange" off!))))

(defonce ^:private confirming (r/atom nil))   ; [gid node action-id] asking to be confirmed

(defn forget-confirm! "No action left asking to be confirmed (a page that offered one is gone)." [] (reset! confirming nil))

(defn section
  "The node's actions — absent when none applies — the open form (a
   dialog: the button stays the one way in), the last answer. `opts`
   {:confirm {action-id words} — those asked to be confirmed in place first
   (never window.confirm), :apart #{action-id} — set apart from the others,
   at the row's end, :submit {action-id words} the form's primary button
   (else the action's name), :busy {action-id words} its button while it
   runs (else «<name>…»), :name the node's name in the dialog's header,
   :subtitle under it, :icons {action-id icon} — a small icon button with
   its name as tooltip and aria-label, :hide #{action-id} — no button, the caller opens it
   with `begin!`}: the caller knows its add-on's actions (Flow's
   Start, Cancel — loretile.processes)."
  [gid node & [opts]]
  (r/with-let [k0 [gid node]]
    (let [{:keys [confirm apart submit busy hide icons]} opts
          as (sync/addon-actions gid node)
          k [gid node]
          {:keys [action]} (get @forms k)
          p (profile-of gid)
          open (some #(when (= action (:id %)) %) as)
          {:keys [busy? error] :as ans} (get @answers k)
          busy-of (fn [a] (or (get busy (:id a)) (t :ui/action-sending {"{label}" (label a)})))
          sure (some #(when (= @confirming (conj k (:id %))) %) as)
          button (fn [a] ^{:key (str (:addon a) "/" (:id a))}
                   (let [ico (get icons (:id a)) running? (and busy? (= (:id a) (:id ans)))]
                     ;; `icons`: a small icon button, its name its tooltip and aria-label (never the tooltip alone)
                     [final/button :button.btn.addon-action
                      {:data-action (:id a) :disabled (boolean busy?) :aria-busy (boolean running?)
                       :class (when ico "icon-action") :title (when ico (if running? (busy-of a) (label a))) :aria-label (when ico (label a))
                       :on-click #(if (get confirm (:id a)) (reset! confirming (conj k (:id a))) (begin! gid node a))}
                      (cond ico [icons/icon ico] running? (busy-of a) :else (label a))]))]
      (when (or (seq as) ans)
        [:div.addon-actions
         [:div.row
          ;; `hide`: actions the caller offers its own way in to (a process's Start: its start circle)
          (for [a (remove #(or (contains? apart (:id %)) (contains? hide (:id %))) as)] (button a))
          (when-let [xs (seq (filter #(contains? apart (:id %)) as))]
            [:span.addon-actions-apart (for [a xs] (button a))])
          ;; a refusal of an action run at once: beside its button, in words
          (when error [:span.conv-error.addon-action-error {:role "alert"} (t :ui/action-failed {"{label}" (:label ans) "{why}" error})])]
         (when sure
           [:div.addon-action-confirm {:role "alertdialog" :aria-label (label sure)}
            [:p (get confirm (:id sure))]
            [:div.row
             [final/button :button.btn.danger.addon-action-confirm-yes {:on-click #(do (reset! confirming nil) (begin! gid node sure))} (t :ui/confirm)]
             [:button.btn.addon-action-confirm-back {:on-click #(reset! confirming nil)} (t :ui/confirm-back)]]])
         (when open
           ^{:key (str (:addon open) "/" (:id open))}
           [dialog k open p (assoc opts :submit-label (or (get submit (:id open)) (label open)) :busy-label (busy-of open))])]))
    ;; gone from the page: its answer with it (no stale «done» when it comes back)
    (finally (swap! answers dissoc k0))))
