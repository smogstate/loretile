(ns loretile.wizard-card
  "The WIZARD CARD (wiki/Typed-Ontology.md § Wizards): one typed form walked
   in the pages its type declares (loretile.wizard) — wherever a typed form
   appears: the add dialog, the popup's «Edit as wizard», an add-on action's
   form, a task card's. A progress line «Step 2 of 5 · Owner» (announced),
   Back / Next in a footer that stays in view, each page judged on Next
   (required fields, the write check's words, parts' min and their own
   fields — said in place), a page whose show-if does not hold skipped and
   what was filled on it dropped from the submit (said on Review) — whether
   it holds is the SERVER's answer, asked on every page turn
   (`sync/wizard-hidden`: the one query backend over a row of the values;
   a failed ask shows every page and says so quietly), REVIEW
   last with «Edit» back to a page. What it submits is the flat form's item
   ({:kind :title :definition :props :links}, loretile.parts): the caller
   writes it as before — ONE change, or the action's body.

   A field or relation the flat form asks and no page names comes on a page
   of its own before Review: nothing required is skipped. An unfinished card
   is a DRAFT on the server, per person and target (`POST /api/drafts`,
   loretile.server.drafts): saved on every page turn and when the card
   closes, offered — «Resume draft» · «Discard» — when the same form opens."
  (:require [cljs.reader :as reader]
            [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.fields :as fields]
            [loretile.final :as final]
            [loretile.i18n :refer [t]]
            [loretile.identity :as identity]
            [loretile.parts :as parts]
            [loretile.profile :as profile]
            [loretile.sync :as sync]
            [loretile.typing :as typing]
            [loretile.wizard :as wizard]))

;; --- drafts ----------------------------------------------------------------------------

(defn drafts!
  "POST api/drafts `body` as this person → a promise of the answer; a
   refusal (404: none) rejects."
  [body]
  (-> (js/fetch "api/drafts" #js {:method "POST" :headers #js {"content-type" "application/edn"}
                                  :body (pr-str (assoc body :author (select-keys (identity/current) [:id :name])))})
      (p/then (fn [^js r] (p/let [text (.text r)]
                            (if (.-ok r) (reader/read-string text) (p/rejected (ex-info text {:status (.-status r)}))))))))

(defn resumed
  "The item of draft `d` taken up again in a form opened with item `start`. A
   personal value typed is not kept in a draft (loretile.server.drafts names
   its fields in `:unkept`): the field stays as the form opened with it — an
   edit resumed and saved removes nothing."
  [start {:keys [item unkept]}]
  (update item :props #(merge (select-keys (:props start) unkept) %)))

(defn unkept-note
  "Which fields of draft `d` are to be entered again (`resumed`), by the
   labels of `decls`; nothing when it kept them all."
  [d decls]
  (when (seq (:unkept d))
    (let [by (into {} (map (juxt :name identity)) decls)]
      [:span.wizard-unkept.muted (t :ui/wizard-unkept {"{fields}" (str/join ", " (map #(fields/field-label (by % {:name %})) (:unkept d)))})])))

;; --- the pages ------------------------------------------------------------------------

(defn steps
  "The card's pages for item `it`: [{:name :label :title? :definition?
   :fields [decl] :rels [form-relation] :skip?}] — the declared ones in order,
   then one for what the flat form asks (`fields`, `rels`) and no page names;
   the node's name on the first page when no page names it (`title?`). A
   page left with nothing to ask is dropped; one named in `hidden` (the
   server's answer for the values) skipped."
  [{:keys [pages fields all-fields rels title? hidden]}]
  (let [by-name (into {} (map (juxt :name identity)) (concat all-fields fields))
        rel-by (into {} (map (juxt :relation identity)) rels)
        declared (for [pg pages :let [ns (set (:fields pg))]]
                   ;; a shipped page's label per language ({lc text}): the reader's
                   (assoc pg :label (profile/text (:label pg)) :title? (and title? (contains? ns "title")) :definition? (and title? (contains? ns "definition"))
                          :fields (vec (keep by-name (remove wizard/own-fields (:fields pg))))
                          :rels (vec (keep rel-by (:relations pg)))))
        placed (set (mapcat #(map :name (:fields %)) declared))
        placed-rels (set (mapcat #(map :relation (:rels %)) declared))
        rest-page {:name "_rest" :label (t :ui/wizard-rest)
                   :fields (vec (remove #(placed (:name %)) fields)) :rels (vec (remove #(placed-rels (:relation %)) rels))}
        all (cond-> (vec declared) (or (seq (:fields rest-page)) (seq (:rels rest-page))) (conj rest-page))
        all (if (and title? (seq all) (not-any? :title? all)) (update all 0 assoc :title? true :definition? true) all)]
    (vec (for [pg all :when (or (:title? pg) (:definition? pg) (seq (:fields pg)) (seq (:rels pg)))]
           (assoc pg :skip? (contains? hidden (:name pg)))))))

(defn page-problems
  "What stops page `pg` of item `it`: {:title? :fields {name [reason]} :parts?
   :bad {name words}} — empty when it may be left. `p` the profile (nil: only
   required fields judged); what stands typed and was not taken judged with the
   values (fields/with-typed)."
  [p kind pg it]
  (let [asked (remove :written-by (:fields pg))   ; the engine's own: never a person's input
        names (map :name asked)
        props (select-keys (:props it) names)
        checked (when (and p kind (typing/checked? p kind))
                  (select-keys (typing/node-problems p {:kind kind :properties props} false) names))
        missing (into {} (for [f asked :when (and (:required f) (let [v (get props (:name f))] (or (nil? v) (= "" v) (= [] v))))]
                           [(:name f) [{:rule "required"}]]))
        rel-ids (set (map :relation (:rels pg)))
        parts? (when (and p (seq rel-ids))
                 (some (fn [[path pr]] (if (seq path) (rel-ids (nth path 1)) (some rel-ids (mapcat keys [(:few pr) (:unpicked pr)]))))
                       (parts/all-problems p it)))]
    (cond-> (fields/with-typed (merge missing checked) (:whys it) names)
      (and (:title? pg) (str/blank? (:title it))) (assoc :title? true)
      parts? (assoc :parts? true))))

(defn dropped
  "Item `it` without what only skipped pages of `ss` asked: their fields'
   values and their relations' entries (a field also on a shown page stays)."
  [ss it]
  (let [kept-f (set (for [pg ss :when (not (:skip? pg)) f (:fields pg)] (:name f)))
        kept-r (set (for [pg ss :when (not (:skip? pg)) r (:rels pg)] (:relation r)))
        gone-f (for [pg ss :when (:skip? pg) f (:fields pg) :when (not (kept-f (:name f)))] (:name f))
        gone-r (for [pg ss :when (:skip? pg) r (:rels pg) :when (not (kept-r (:relation r)))] (:relation r))]
    (-> it (update :props #(apply dissoc % gone-f)) (update :links #(apply dissoc % gone-r)))))

;; --- the card -------------------------------------------------------------------------

(defonce ^:private n (atom 0))

(defn- entry-title [e] (or (:title e) (:title (:node e)) (:to e)))

(defn- review
  "Every page asked, what it holds, «Edit» back to it; the skipped ones said."
  [{:keys [ss it go! scope]}]
  [:div.wizard-review
   (doall
    (for [[i pg] (map-indexed vector ss) :when (not (:skip? pg))
          :let [vals (select-keys (:props it) (map :name (:fields pg)))
                any? (or (and (:title? pg) (seq (:title it))) (and (:definition? pg) (seq (:definition it))) (seq vals)
                         (some #(seq (get-in it [:links (:relation %)])) (:rels pg)))]]
      ^{:key (:name pg)}
      [:section.wizard-review-page {:data-page (:name pg)}
       [:div.wizard-review-head
        [:h4 (:label pg)]
        [:button.btn.link.wizard-edit {:type "button" :on-click #(go! i)
                                       :aria-label (str (t :ui/wizard-edit-page) ": " (:label pg))}
         (t :ui/wizard-edit-page)]]
       (when-not any? [:p.muted (t :ui/wizard-nothing)])
       (when (and (:title? pg) (seq (:title it))) [:p.wizard-review-title [:b (:title it)]])
       (when (and (:definition? pg) (seq (:definition it))) [:p.wizard-review-def (:definition it)])
       (when (seq vals) [fields/form (:fields pg) vals (fn [_ _]) nil {:read-only? true :scope scope}])
       (doall
        (for [rel (:rels pg) :let [es (get-in it [:links (:relation rel)])] :when (seq es)]
          ^{:key (str (:relation rel))}
          [:p.wizard-review-rel [:span.muted (profile/heading (profile/shown rel :label)) ": "] (str/join ", " (map entry-title es))]))]))
   (when-let [sk (seq (filter :skip? ss))]
     [:p.muted.wizard-skipped (t :ui/wizard-skipped {"{pages}" (str/join ", " (map :label sk))})])])

(defn card
  "A wizard card over item atom `st` (loretile.parts' item; its `:props` the
   form's values). Options: `pages` (loretile.wizard/pages'), `fields` what
   the flat form asks (decls), `all-fields` every field a page may name,
   `p` the profile (nil: required fields only, no parts), `kind`, `title?`
   (the node's own name and description are asked), `relations?` (its parts
   and references), `submits` [{:label :on-submit (fn [item]) → truthy or a
   promise of it when done}], `on-cancel`, `draft` the draft's target (nil:
   none kept), `upload` a file field's door (`fields/form`'s), `on-flat`
   «All on one page» — the flat form instead (nil: not offered), `graph`
   the graph whose ontology declares `kind` (the server judges the pages'
   show-ifs there; nil: every page asked)."
  [{:keys [draft st] :as first-props}]
  (let [id (str "wz-" (swap! n inc))
        ui (r/atom {:at 0 :tried #{} :offer nil :busy? false :hidden #{}})
        start @st
        done? (atom false)
        ;; which pages the values ask: the SERVER's answer (the one query backend), asked
        ;; on each page turn — the same values not asked twice, only the latest ask's answer kept
        asks (atom 0)
        judged (atom [::none nil])
        now (atom first-props)   ; the latest props: the type may change under the card
        judge! (fn []
                 (let [{:keys [graph kind pages]} @now
                       v (assoc (select-keys @st [:title :definition :props]) ::of [graph kind])
                       [was pending] @judged]
                   (cond (or (nil? graph) (not-any? :where pages)) (p/resolved nil)
                         (= v was) pending
                         :else (let [k (swap! asks inc)
                                     pr (-> (sync/wizard-hidden graph (typing/key-name kind) (dissoc v ::of))
                                            (p/then (fn [h] (when (= k @asks) (swap! ui assoc :hidden h :unjudged? false))))
                                            ;; failed: every page shown, said quietly
                                            (p/catch (fn [_] (when (= k @asks) (reset! judged [::none nil]) (swap! ui assoc :hidden #{} :unjudged? true)))))]
                                 (reset! judged [v pr])
                                 pr))))
        ;; a value changed: asked again once typing pauses (a page turn asks at once)
        timer (atom nil)
        watch-key (keyword (str "wizard-" id))
        focus! (fn [] (r/after-render
                       #(when-let [root (js/document.getElementById id)]
                          (some-> (.querySelector root ".wizard-page input:not([type=hidden]), .wizard-page select, .wizard-page textarea, .wizard-page button")
                                  .focus))))
        save! (fn [] (let [it (fields/settled @st)]
                       (when (and draft (not @done?) (not= start it))
                         (-> (drafts! {:op "put" :target draft :draft {:item it :at (:at @ui)}}) (p/catch (fn [_] nil))))))]
    (when draft
      (-> (drafts! {:op "get" :target draft})
          (p/then (fn [{d :draft at :updated}] (when (and (map? (:item d)) (= (:kind (:item d)) (:kind @st)))
                                                 (swap! ui assoc :offer {:draft d :at at}))))
          (p/catch (fn [_] nil))))
    (r/create-class
     {:display-name "wizard-card"
      :component-did-mount (fn []
                             (focus!) (judge!)
                             (add-watch st watch-key (fn [_ _ a b] (when (not= a b) (js/clearTimeout @timer) (reset! timer (js/setTimeout judge! 100))))))
      ;; closed unfinished: kept as a draft
      :component-will-unmount (fn [] (remove-watch st watch-key) (js/clearTimeout @timer) (save!))
      :reagent-render
      (fn [{:keys [pages fields all-fields p kind title? relations? submits on-cancel upload on-flat] :as props}]
        (reset! now props)
        (let [it @st
              {:keys [at tried offer busy? error hidden unjudged?]} @ui
              opts {:pages pages :fields fields :all-fields all-fields :title? title?
                    :rels (when relations? (parts/relations p kind))}
              shown-of (fn [ss] (vec (keep-indexed (fn [i pg] (when-not (:skip? pg) i)) ss)))
              ss (steps (assoc opts :hidden hidden))
              shown (shown-of ss)
              at (if (or (= at :review) (some #{at} shown)) at (or (first (filter #(> % at) shown)) :review))
              pos (if (= at :review) (count shown) (.indexOf shown at))
              pg (when (not= at :review) (nth ss at))
              tried? (contains? tried (:name pg))
              probs (when pg (page-problems p kind pg it))
              ;; a page left: its fields come back with the values held, never a word about what was typed over them
              go! (fn [i] (swap! st fields/settled) (swap! ui assoc :at i) (final/rest!) (save!) (judge!) (focus!))
              next! (fn []
                      (fields/commit-typed!)
                      (let [ps (page-problems p kind pg @st)]
                        (if (seq ps)
                          (do (swap! ui update :tried conj (:name pg))
                              (r/after-render #(some-> (js/document.getElementById id)
                                                       (.querySelector ".wizard-page .has-problem input, .wizard-page [aria-invalid=true], .wizard-page .bad")
                                                       .focus)))
                          ;; the next page the values ask, once the server has said which
                          (p/then (judge!) (fn [_] (go! (or (first (filter #(> % at) (shown-of (steps (assoc opts :hidden (:hidden @ui)))))) :review)))))))
              submit! (fn [on-submit]
                        (p/let [_ (judge!)]
                        (let [ss (steps (assoc opts :hidden (:hidden @ui)))
                              shown (shown-of ss)
                              it (dropped ss @st)
                              bad (first (filter #(seq (page-problems p kind (nth ss %) it)) shown))]
                          (if bad
                            (do (swap! ui assoc :at bad) (swap! ui update :tried conj (:name (nth ss bad))) (focus!))
                            ;; done before it is sent: a caller that closes the card at once keeps no draft of it
                            (do (swap! ui assoc :busy? true :error nil)
                                (reset! done? true)
                                (-> (p/let [ok (on-submit it)]
                                      (swap! ui assoc :busy? false)
                                      (if ok
                                        (when draft (-> (drafts! {:op "discard" :target draft}) (p/catch (fn [_] nil))))
                                        (reset! done? false)))
                                    (p/catch (fn [e] (reset! done? false) (swap! ui assoc :busy? false :error (ex-message e))))))))))]
          [:div.wizard {:id id :data-kind (typing/key-name kind)}
           (when offer
             [:div.wizard-draft {:role "status"}
              [:span (t :ui/wizard-draft {"{when}" (.toLocaleString (js/Date. (:at offer)))})]
              [:button.btn.wizard-resume {:type "button"
                                          :on-click #(let [{a :at :as d} (:draft offer)]
                                                       (reset! st (resumed start d))
                                                       (swap! ui assoc :offer nil :at (or a 0) :tried #{})
                                                       (judge!)
                                                       (focus!))}
               (t :ui/wizard-resume)]
              [:button.btn.link.wizard-discard {:type "button"
                                                :on-click #(do (swap! ui assoc :offer nil)
                                                               (-> (drafts! {:op "discard" :target draft}) (p/catch (fn [_] nil))))}
               (t :ui/wizard-discard)]
              [unkept-note (:draft offer) all-fields]])
           ;; where a flat form exists (the add dialog): everything on one page, as before
           (when on-flat [:button.btn.link.wizard-flat {:type "button" :on-click on-flat} (t :ui/wizard-flat)])
           [:p.wizard-progress {:aria-live "polite"}
            (t :ui/wizard-step {"{n}" (inc pos) "{of}" (inc (count shown)) "{page}" (if pg (:label pg) (t :ui/wizard-review))})]
           [:div.wizard-bar {:aria-hidden true}
            (for [i (range (inc (count shown)))] ^{:key i} [:span {:class (when (<= i pos) "on")}])]
           ;; keyed by the page (and a resumed draft): semi-controlled inputs start from the item
           ^{:key (str (:name pg "review") "-" (hash (:offer @ui)))}
           [:div.wizard-page {:data-page (or (:name pg) "review")}
            (if-not pg
              [review {:ss ss :it it :go! go! :scope [::review id]}]
              [:<>
               (when (:title? pg)
                 [:label.wizard-own
                  [:span.field-name (t :ui/wizard-name) [:span.field-req {:aria-hidden true} " *"]]
                  [:input.wizard-title {:default-value (:title it) :aria-invalid (boolean (and tried? (:title? probs)))
                                        :class (when (and tried? (:title? probs)) "bad")
                                        :on-change #(swap! st assoc :title (.. % -target -value))}]
                  (when (and tried? (:title? probs)) [:span.field-why {:role "alert"} (t :ui/fc-required)])])
               (when (:definition? pg)
                 [:label.wizard-own
                  [:span.field-name (t :ui/wizard-definition)]
                  [:textarea.wizard-def {:default-value (:definition it) :on-change #(swap! st assoc :definition (.. % -target -value))}]])
               (when (seq (:fields pg))
                 [fields/held (:fields pg) st [] (when tried? (:fields probs)) {:scope [::page id (:name pg)] :upload upload}])
               (when (seq (:rels pg))
                 [parts/links-editor {:st st :path [] :depth 1 :tried? tried? :p p :graph (:graph props) :only (set (map :relation (:rels pg)))}])
               (when (and tried? (seq probs)) [:p.need-type.wizard-fix {:role "alert"} (t :ui/wizard-fix)])])]
           (when error [:p.conv-error.wizard-error {:role "alert"} error])
           (when unjudged? [:p.muted.wizard-unjudged {:role "status"} (t :ui/wizard-unjudged)])
           [:div.wizard-foot
            (when (pos? pos)
              [:button.btn.wizard-back {:type "button" :on-click #(go! (if pg (or (last (filter (fn [i] (< i at)) shown)) at) (peek shown)))}
               (t :ui/wizard-back)])
            (when on-cancel [:button.btn.wizard-cancel {:type "button" :on-click on-cancel} (t :ui/cancel)])
            (if pg
              [:button.btn.primary.wizard-next {:type "button" :on-click next!} (t :ui/wizard-next)]
              (for [{:keys [label on-submit] :as s} submits]
                ^{:key label}
                [final/button :button.btn.primary.wizard-submit (merge {:type "button" :disabled busy? :on-click #(submit! on-submit)} (:attrs s)) label]))]]))})))
