(ns loretile.filters
  "Saved filters (wiki/Views.md § Filters): a named condition in the filter
   language (loretile.filter), kept on the server under the open graph's
   ONTOLOGY (`POST /api/graph/filters | filter-save | filter-delete`), seen by
   who may open the graph it was saved on, and listed under the map's Filter
   button. Written by hand in `editor` — the
   text coloured as it is typed and checked against the ontology at every
   keystroke — or proposed by the assistant as a card (`card`), which the
   person edits, applies or saves. Nothing is saved that the ontology does
   not answer: the editor says why, and the server checks again.

   Applying one is a scene step, `filter {where}` (loretile.scene): from
   Home a view of the matching nodes, in a view it narrows it."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.chat :as chat]
            [loretile.final :as final]
            [loretile.fold :as fold]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.query :as query]
            [loretile.scene :as scene]
            [loretile.store :as store]
            [loretile.sync :as sync]))

(defonce listed (r/atom {}))   ; gid → [filter …] as last listed

(defn- owner [] (not-empty (:name @store/author)))
(defn- json [text] (js->clj (js/JSON.parse text) :keywordize-keys true))

(defn list!
  "The open graph's filters (those of its ontology). A promise of them."
  ([] (list! @store/current))
  ([gid] (-> (sync/graph-op "filters" {:graph gid})
             (p/then #(let [fs (json %)] (swap! listed assoc gid fs) fs)))))

(defn of-graph "The filters last listed for the open graph (asked once when none are)." []
  (let [gid @store/current]
    (when (and gid (not (contains? @listed gid)))
      (swap! listed assoc gid [])
      (-> (list! gid) (p/catch (fn [_] (sync/ask-again! #(swap! listed dissoc gid))))))
    (get @listed gid)))

(defn save!
  "Store filter {:id? :title :text} under the open graph's ontology. A promise
   of the stored filter; rejected with the server's reason (its problems)."
  [f]
  (let [gid @store/current]
    (-> (sync/graph-op "filter-save" {:graph gid :filter (cond-> (select-keys f [:id :title :text]) (owner) (assoc :owner (owner)))})
        (p/then (fn [text] (list! gid) (json text))))))

(defn delete! [f]
  (let [gid @store/current]
    (-> (sync/graph-op "filter-delete" {:graph gid :id (:id f)}) (p/then #(list! gid)))))

(defonce ^:private voc-of (atom [nil nil]))

(defn vocabulary
  "What a query or a filter on the open graph may name (loretile.query), kept per profile."
  []
  (let [p (fold/profile (store/kg)) [k v] @voc-of]
    (if (identical? k p) v (let [v (query/vocabulary p)] (reset! voc-of [p v]) v))))

(defonce ^:private examples-of (atom nil))   ; [profile examples]

(defn examples
  "`query/examples` of the open graph's ontology, kept per profile."
  []
  (let [p (fold/profile (store/kg)) [k v] @examples-of]
    (if (identical? k p) v (let [v (query/examples p)] (reset! examples-of [p v]) v))))

(defn check "A filter's text against the open graph's ontology: {:plan} | {:problems}." [text] (query/check-filter text (vocabulary)))
(defn check-query "Query `text` against the open graph's ontology: {:plan} | {:problems}." [text] (query/check text (vocabulary)))
(defn check-view-with "View `text` against vocabulary `voc` (another graph's): {:parts} | {:problems}." [text voc] (query/check-view text voc))
(defn check-view "View `text` — one query or several joined — against the open graph's ontology: {:parts} | {:problems}." [text] (query/check-view text (vocabulary)))

;; --- a problem in the reader's words ---------------------------------------------------

(defn problem-text
  "A query or filter problem in this locale: {:key :args} worded by
   `:q/<key>` (query/messages), else its English :msg; a string as it is.
   Keys keywords or — from JSON — strings."
  [p]
  (if (string? p)
    p
    (let [g #(or (get p %) (get p (name %)))
          k (some-> (g :key) name (->> (keyword "q")))]
      (if (contains? i18n/dict k)
        (t k (into {} (map (fn [[a v]] [(name a) v])) (g :args)))
        (g :msg)))))

(defn problems-text
  "Problems as one line: the server's strings `problems`, worded from `why`
   ([{:key :args}], beside them) when it came."
  [problems why]
  (str/join "; " (if (seq why)
                   (map #(problem-text (assoc %1 :msg %2)) why (concat problems (repeat nil)))
                   (map problem-text problems))))

;; ONE language: a filter is a condition on one node in it (query/check-filter)
(def ^:private langs
  {:filter {:spans #(query/spans %1 %2 {:filter? true}) :check query/check-filter :placeholder :ui/fx-placeholder}
   :query {:spans query/spans :check query/check :placeholder :ui/query-placeholder}
   ;; a VIEW: one query, or several joined by UNION / EXCEPT / INTERSECT (every view is a query)
   :view {:spans query/spans :check query/check-view :placeholder :ui/query-placeholder}})

(defn apply!
  "Filter text `text` on the map: a scene step — from Home a view of what
   matches, in a view it narrows it; over a filter it replaces that one."
  [text]
  (let [st {:step "filter" :where (str/trim text)} ss (scene/steps)]
    ;; a filter applied over a filter takes its place — filters never pile up unseen
    (if (and (seq ss) (= "filter" (:step (peek ss))))
      (scene/rewrite! (conj (pop ss) (assoc st :op (:op (peek ss)))))
      (scene/step! st))))

;; --- the editor ------------------------------------------------------------------------

(defn- coloured
  "The text as pieces coloured by kind; the place a reading stopped marked."
  [spans text voc bad-at]
  (let [pieces (spans text voc)]
    (loop [[[kind piece] & more] pieces at 0 out []]
      (if-not piece
        ;; a trailing newline would not be drawn: the textarea's last line needs one
        (seq (conj out ^{:key "end"} [:span " "]))
        (recur more (+ at (count piece))
               (conj out ^{:key at} [:span {:class (str "fx-" (name kind) (when (and bad-at (<= at bad-at) (< bad-at (+ at (max 1 (count piece))))) " fx-stop"))} piece]))))))

(defn- words
  "The open graph's own words, for help: «title (id)» each — types with their
   fields, relations."
  []
  (let [voc (vocabulary)
        nm (fn [id title] (if (and (seq title) (not= title id)) (str title " (" id ")") id))]
    [:dl.fx-words
     [:dt (t :ui/fx-words-types)]
     [:dd (for [[id {:keys [title fields]}] (sort-by key (:types voc))]
            ^{:key id} [:div [:code (nm id title)]
                        (when (seq fields) [:span.muted " — " (str/join ", " (sort (keys fields)))])])]
     (when (seq (:relations voc))
       [:<> [:dt (t :ui/fx-words-relations)]
        [:dd (str/join ", " (for [[id {:keys [label]}] (sort-by key (:relations voc))] (nm id label)))]])]))

(defn- help
  "How to write `lang` (:query | :filter): the shape, a sample in this graph's
   words, and the words themselves."
  [lang]
  (let [ex (examples)]
    [:div.fx-help
     (when ex [:pre.query-example (if (#{:query :view} lang)
                                     (str (:query ex) "\n" (:gap ex) "\n" (t :ui/query-count-example))
                                     (:filter ex))])
     [:pre.query-example (t (if (#{:query :view} lang) :ui/query-example :ui/fx-example))]
     [words]]))

(defn editor
  "The filter's text, coloured as typed (a transparent textarea over its
   coloured copy), checked against the ontology at every keystroke — what is
   wrong said under it. `on-change` gets the text; semi-controlled: `initial`
   is read once."
  [{:keys [initial on-change autofocus lang rows example vocabulary-of]}]
  (r/with-let [text (r/atom (str initial))
               scroll (r/atom 0)
               helping (r/atom false)]
    (let [{:keys [spans check placeholder]} (langs (or lang :filter))
          ;; another graph's words (a Home tile's), else the open graph's
          voc (or vocabulary-of (vocabulary))
          {:keys [problems]} (when-not (str/blank? @text) (check @text voc))]
      [:div.fx
       [:a.muted.query-help {:href "#" :role "button" :aria-expanded @helping
                             :on-click #(do (.preventDefault %) (swap! helping not))} (t :ui/query-help)]
       (when @helping [help (or lang :filter)])
       [:div.fx-box
        [:pre.fx-shadow {:aria-hidden true :style {:transform (str "translateY(-" @scroll "px)")}}
         (coloured spans @text voc (:pos (first problems)))]
        [:textarea.fx-input {:default-value @text :spell-check false :auto-complete "off" :auto-capitalize "off"
                             :auto-focus autofocus :rows (or rows 3) :aria-label (t (if (#{:query :view} lang) :ui/query-text :ui/fx-text))
                             ;; an example in this graph's own words (`query/examples`), else the general one
                             :placeholder (or (get (examples) (or example (if (#{:query :view} lang) :query :filter))) (t placeholder))
                             :on-scroll #(reset! scroll (.. % -target -scrollTop))
                             :on-change #(let [v (.. % -target -value)] (reset! text v) (when on-change (on-change v)))}]]
       (if (seq problems)
         [:ul.fx-problems (for [[i p] (map-indexed vector problems)] ^{:key i} [:li (problem-text p)])]
         (when-not (str/blank? @text) [:p.fx-ok (t :ui/fx-fits)]))])))

(defn- form
  "A filter's title and text with Apply, Save and Cancel; `f` the filter
   edited (nil: a new one). `done` is called once it is saved or cancelled."
  [f done & [{:keys [save-label]}]]
  (r/with-let [title (r/atom (or (:title f) ""))
               text (r/atom (or (:text f) ""))
               err (r/atom nil)
               busy (r/atom false)]
    (let [ok? (and (not (str/blank? @text)) (:plan (check @text)))]
      [:div.fx-form
       [:input.fx-title {:type "text" :default-value @title :placeholder (t :ui/fx-title) :aria-label (t :ui/fx-title)
                         :on-change #(reset! title (.. % -target -value))}]
       [editor {:initial @text :on-change #(do (reset! text %) (reset! err nil)) :autofocus (nil? f)}]
       (when @err [:p.fx-problems @err])
       [:div.row
        ;; absence, never disabled: what cannot act is not shown
        (when ok? [:button.fx-apply {:on-click #(apply! @text)} (t :ui/fx-apply)])
        (when (and ok? (not (str/blank? @title)))
          [final/button :button.primary.fx-save
           {:disabled @busy
            :on-click #(do (reset! busy true)
                           (-> (save! (assoc (select-keys f [:id]) :title (str/trim @title) :text (str/trim @text)))
                               (p/then (fn [saved] (done saved)))
                               (p/catch (fn [e] (reset! err (ex-message e))))
                               (p/finally (fn [] (reset! busy false)))))}
           (or save-label (t :ui/fx-save))])
        [final/button :button.fx-cancel {:on-click #(done nil)} (t :ui/fx-cancel)]]
       ;; Save appears with a name: say so, rather than leave it to be guessed
       (when (and ok? (str/blank? @title)) [:p.muted.fx-name-hint (t :ui/fx-name-to-save)])
       ;; … and who sees it once saved: on every graph of the ontology, who may open the one it was saved on
       (when ok? [:p.muted.fx-shared (t :ui/fx-shared)])])))

(defonce pin-hook (atom nil))   ; (fn [filter]) → a promise of nil | why not — «Pin to Home» on a saved filter (loretile.home sets it)

(defn name-ask
  "«Pin to Home»'s short name, asked at the pin: `initial` offered (selected),
   Enter → (save name), a promise of nil (pinned: `done`) or why not (shown
   here); Escape or Cancel → (done)."
  [initial save done]
  (r/with-let [err (r/atom nil) busy (r/atom false)]
    [:form.view-save.pin-name {:role "dialog" :aria-label (t :ui/pin-name)
                               :on-key-down #(when (= "Escape" (.-key %)) (.stopPropagation %) (done))
                               :on-submit (fn [^js e]
                                            (.preventDefault e)
                                            (let [s (str/trim (.-value (.namedItem (.. e -target -elements) "name")))]
                                              (when-not (or (str/blank? s) @busy)
                                                (reset! busy true)
                                                (p/let [why (save s)]
                                                  (reset! busy false)
                                                  (if why (reset! err why) (done))))))}
     [:input.pin-name-input {:name "name" :default-value initial :aria-label (t :ui/pin-name) :placeholder (t :ui/pin-name)
                             :max-length 200 :ref #(when % (.focus %) (.select %))}]
     [:button.primary.pin-name-ok {:type "submit" :disabled @busy} (t :ui/pin-to-home)]
     [:button.pin-name-cancel {:type "button" :on-click done} (t :ui/fx-cancel)]
     (when @err [:p.fx-problems.pin-name-err @err])]))

(defn active
  "The filter the scene on ends with — its text — or nil."
  []
  (let [st (peek (scene/steps))] (when (= "filter" (:step st)) (:where st))))

(defn clear!
  "The scene without the filter it ends with (Home when that was all of it)."
  []
  (let [ss (pop (scene/steps))] (if (seq ss) (scene/rewrite! ss) (scene/home!))))

(defn- icon-btn
  "An action of the panel as an icon button: its words its tooltip and its
   name for a screen reader; `label?` also shows them beside the icon (the
   footer, where the panel is wide enough — CSS hides them where it is not)."
  [cls ico words on-click & [{:keys [label? on?]}]]
  [:button {:class (str "icon-btn " cls (when on? " on")) :title words :aria-label words :on-click on-click}
   [icons/icon ico] (when label? [:span.fx-lbl words])])

(defn panel
  "The Filter button's first level: the ontology's saved filters by name —
   one tap on a row applies it, a second takes it off (the applied one a
   filled check and «Applied» in words); each row's actions are icons (edit,
   pin to Home, delete — delete asks inside the row); a filter the ontology
   no longer answers is marked with why. Below, icons too: «Clear filter»
   while one is on, «New filter…» (an empty form), and `by-field`
   ({:open! :on?}) — the quick field filter, a level of its own — when the
   graph has fields."
  [& [by-field]]
  (r/with-let [editing (r/atom nil)    ; nil | :new | a filter's id
               deleting (r/atom nil)   ; the filter asked «delete?» about
               pinning (r/atom nil)]   ; the filter whose tile's name is asked
    (let [fs (of-graph)
          on (active)
          asked @deleting
          naming @pinning
          ed @editing
          pin! @pin-hook]   ; read once: never inside the lazy `for` below
      [:div.fx-panel
       [:div.fx-head [:b (t :ui/fx-saved)]]
       (if (empty? fs)
         (when-not (= :new @editing) [:p.muted.fx-none (t :ui/fx-none)])
         [:ul.fx-list
          (doall
          (for [f fs :let [on? (= on (:text f)) broken? (seq (:problems f))]]
            ^{:key (:id f)}
            [:li.fx-item {:class [(when broken? "broken") (when on? "on")]}
             (if (= (:id f) ed)
               [form f #(reset! editing nil)]
               [:<>
                [:div.fx-row
                 ;; the row is the tap target: it applies the filter, or takes the applied one off
                 (into (if broken?
                         [:div.fx-pick]
                         [:button.fx-pick {:title (:text f) :aria-pressed on? :on-click #(if on? (clear!) (apply! (:text f)))}])
                       [(when on? [icons/icon :check-circle "fx-on-ico"])
                        [:span.fx-pick-body [:span.fx-name (:title f)] [:code.fx-text (:text f)]]
                        (when on? [:span.fx-sr (t :ui/fx-applied)])])
                 (when-not (= (:id f) asked)
                   [:div.fx-acts
                    ;; one that is not this person's to change (`:fixed`, the server's word): applied, never edited
                    (when-not (:fixed f) [icon-btn "fx-edit" :pencil (t :ui/fx-edit) #(reset! editing (:id f))])
                    ;; Home (loretile.home sets the hook): its count as a tile
                    (when (and pin! (not broken?))
                      [icon-btn "fx-pin-home" :pin (t :ui/pin-to-home) #(reset! pinning (:id f))])
                    (when-not (:fixed f) [icon-btn "fx-delete" :trash (t :ui/fx-delete) #(reset! deleting (:id f))])])]
                (when (= (:id f) asked)
                  [:div.fx-confirm {:role "group" :aria-label (t :ui/fx-delete-ask)}
                   [:span (t :ui/fx-delete-ask)]
                   [final/button :button.danger.fx-delete-yes {:on-click #(do (reset! deleting nil) (delete! f))} (t :ui/fx-delete)]
                   [:button.fx-delete-no {:on-click #(reset! deleting nil)} (t :ui/fx-cancel)]])
                (when (and pin! (= (:id f) naming))
                  [name-ask (:title f) #(pin! (assoc f :title %)) #(reset! pinning nil)])
                (when broken?
                  [:p.fx-problems (t :ui/fx-broken {"{why}" (problems-text (:problems f) (:why f))})])])]))])
       (when (= :new @editing) [form nil #(reset! editing nil)])
       [:div.fx-actions
        (when on [icon-btn "fx-clear" :reset (t :ui/fx-clear) clear! {:label? true}])
        (when-not (= :new @editing) [icon-btn "fx-new" :plus (t :ui/fx-new) #(reset! editing :new) {:label? true}])
        (when by-field
          [icon-btn "fx-by-field" :sliders (t :ui/fx-by-field) (:open! by-field) {:label? true :on? (:on? by-field)}])]])))

;; --- a view as a query ------------------------------------------------------------------

(defonce query-open (r/atom nil))   ; nil | {:text initial}: the query panel over the map

(defn run-query!
  "Query `text` on the map: a new draft whose one step is the query — a view
   IS its query (saved, it is replayed as written). `edit?`: the scene's own
   query changed — the view it came from stays its view, so Save keeps it in place."
  [text & [edit?]]
  (let [rc [{:step "query" :text (str/trim text)}]]
    (if edit? (scene/rewrite! rc) (scene/draft! rc))))

(defn query-of
  "The text of the scene on — every view is a query — or nil on Home."
  []
  (:text (first (scene/recipe))))

(defn query-panel
  "The query editor over the map: the text coloured and checked against the
   ontology as typed; «Show» runs it as a draft view (Save keeps it, as for
   any view)."
  [text edit?]
  (r/with-let [cur (r/atom text)]
      (let [ok? (and (not (str/blank? @cur)) (:parts (check-view @cur)))]
        [:div.query-panel {:role "dialog" :aria-label (t :ui/query-title)
                           :on-key-down #(when (= "Escape" (.-key %)) (.stopPropagation %) (reset! query-open nil))}
         [:div.fx-head [:b (t :ui/query-title)]]
         [editor {:initial text :lang :view :rows 5 :autofocus true :on-change #(reset! cur %)}]
         [:div.row
          (when ok? [:button.primary.query-run {:on-click #(run-query! @cur edit?)} (t :ui/query-run)])
          [:button.query-close {:on-click #(reset! query-open nil)} (t :ui/fx-cancel)]]
         ;; the other way in: say what to see, the assistant writes the query
         [:p.muted.query-ask [:a {:href "#/chat"} (t :ui/query-ask)]]])))

;; --- the assistant's card ----------------------------------------------------------------

(defmethod chat/card-view :filter [{:keys [data] :as c}]
  [:div.card.card-filter
   [:span.card-tag (t :chat/filter-tag)]
   (when (seq (:why data)) [:p.muted (:why data)])
   [form data (fn [saved] (chat/resolve-card! c) (when saved (swap! chat/msgs conj {:who :sys :text (t :chat/filter-saved {"{title}" (:title saved)})})))
    {:save-label (t :ui/fx-save)}]])

(defn propose!
  "The assistant's card for filter text `text` titled `title` (why: a line
   for the person). The text is checked first: the model hears every problem
   and no card is shown until it fits the ontology."
  [{:keys [title text why]}]
  (let [{:keys [problems]} (check (str text))]
    (if problems
      (str "the filter does not fit the ontology — fix it and propose again:\n" (str/join "\n" (map :msg problems)))
      (do (swap! chat/cards conj {:card :filter :data {:id (str "f-" (random-uuid)) :title (str title) :text (str/trim (str text)) :why why}})
          "shown to the user as a card: they can edit it, apply it to the map or save it — say nothing more about it"))))
