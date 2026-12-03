(ns loretile.fields
  "A typed node's fields as a FORM (typed ontologies, 2026-12-01): one input
   per calculated field (loretile.typing/describe), by its base — text, a
   number, a checkbox, a choice from its enum, a date, a list, a JSON object
   — the value converted before it is written, the required ones marked, where
   each comes from, and what the write check says about it. The node popup
   (ui) and the assistant's node card (chat) both use it: the app's property
   grid wrote text only, so a typed integer or boolean could not be set."
  (:require [clojure.string :as str]
            [reagent.core :as r]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.store :as store]
            [loretile.typing :as typing]))

(defn label
  "Enum value `x` as a reader sees it: its label in the app's locale, else
   in English, else in any; else the value itself. Only what is shown — the
   value written stays the raw one."
  [labels x]
  (let [l (get labels (str x))]
    (cond (string? l) l
          (map? l) (or (get l (name @i18n/locale)) (get l "en") (first (vals l)) (str x))
          :else (str x))))

(defn- parse-number [base s]
  (let [n (js/Number s)]
    (cond (or (str/blank? s) (js/isNaN n)) ::bad
          (and (= "integer" base) (not (js/Number.isInteger n))) ::bad
          :else n)))

(defn value-of
  "The input's text as the field's value: nil when emptied (the property
   goes), ::bad when it cannot be read as the field's base."
  [{:keys [base items]} s]
  (let [s (str/trim (str s))]
    (cond
      (str/blank? s) nil
      (#{"integer" "number"} base) (parse-number base s)
      (= "list" base) (let [xs (vec (remove str/blank? (map str/trim (str/split s #","))))
                            xs (if (#{"integer" "number"} items) (mapv #(parse-number items %) xs) xs)]
                        (if (some #{::bad} xs) ::bad xs))
      (= "map" base) (try (let [v (js->clj (js/JSON.parse s))] (if (map? v) v ::bad)) (catch :default _ ::bad))
      :else s)))

(defn text-of
  "A stored value as the input shows it."
  [{:keys [base]} v]
  (cond (nil? v) ""
        (= "list" base) (str/join ", " (map str v))
        (= "map" base) (js/JSON.stringify (clj->js v))
        :else (str v)))

(defn- hint [{:keys [base value enum labels min max patterns]}]
  (str/join " · " (remove nil? [value
                                (when (= "list" base) (t :ui/field-list-hint))
                                (when (= "map" base) (t :ui/field-map-hint))
                                (when min (str "≥ " min)) (when max (str "≤ " max))
                                (when (seq patterns) (first patterns))
                                (when (and (seq enum) (not= "text" base)) (str/join " | " (map #(label labels %) enum)))])))

(defn field-row
  "One field: `f` from typing/describe, its value `v`, `put` (fn [value-or-nil]),
   `problem` — the write check's words for it, or nil. Semi-controlled (the
   map redraws every tick): written on blur, Enter or a choice."
  [f v put problem]
  (let [{:keys [name base enum labels item-enum item-labels required origin description]} f
        k (str name "=" (pr-str v))
        commit! (fn [s] (let [x (value-of f s)]
                          (when (and (not= ::bad x) (not= x v)) (put x))))
        bad? (fn [s] (= ::bad (value-of f s)))]
    [:div.field-row {:class (str (when required "required") (when problem " has-problem"))}
     [:label.field-name {:title (str/join "\n" (remove nil? [description (t :ui/field-from {"{origin}" (str/join ", " origin)})]))}
      name (when required [:span.field-req {:title (t :ui/field-required)} " *"])]
     (cond
       (= "boolean" base)
       ^{:key k} [:input.field-input {:type "checkbox" :checked (true? v)
                                      :on-change #(put (.. % -target -checked))}]
       (seq enum)
       ^{:key k} [:select.field-input {:value (if (nil? v) "" (str v))
                                       :on-change #(let [s (.. % -target -value)]
                                                     (put (when (seq s) (some (fn [x] (when (= s (str x)) x)) enum))))}
                  [:option {:value ""} (t :ui/field-unset)]
                  (for [x enum] ^{:key (str x)} [:option {:value (str x)} (label labels x)])]
       ;; a list of enum values: one checkbox each, the list written in the
       ;; declaration's order (the write check still judges min / max items)
       (and (= "list" base) (seq item-enum))
       (let [on (set v)]
         ^{:key k} [:span.field-input.field-choices
                    (for [x item-enum]
                      ^{:key (str x)}
                      [:label.check [:input {:type "checkbox" :checked (contains? on x)
                                             :on-change #(let [now (if (.. % -target -checked) (conj on x) (disj on x))]
                                                           (put (not-empty (filterv now item-enum))))}]
                       " " (label item-labels x)])])
       (= "map" base)
       ^{:key k} [:textarea.field-input {:default-value (text-of f v) :rows 2 :placeholder (hint f)
                                         :on-blur #(commit! (.. % -target -value))}]
       :else
       ^{:key k} [:input.field-input {:type (case base ("integer" "number") "number" "text")
                                      :step (when (= "number" base) "any")
                                      :default-value (text-of f v) :placeholder (hint f)
                                      :on-key-down #(when (= "Enter" (.-key %)) (.blur (.-target %)))
                                      :on-input #(.toggle (.-classList (.-target %)) "bad" (bad? (.. % -target -value)))
                                      :on-blur #(commit! (.. % -target -value))}])
     (when problem [:span.field-problem (str/join "; " (if (sequential? problem) problem [problem]))])]))

(defn form
  "Every field of `fields` (typing/describe's), values from `props`, `put`
   (fn [name value-or-nil]), `problems` {name [why]} (typing/node-problem)."
  [fields props put problems]
  [:div.fields-form
   (for [f fields]
     ^{:key (:name f)} [field-row f (get props (:name f)) #(put (:name f) %) (get problems (:name f))])])

(defn stray
  "A typed node's free properties its type does NOT declare — written before
   the type declared its fields, or under older rules (2026-12-03). The form
   shows declared fields only, so these are listed apart, «not in the type»,
   each with its value and a remove button (`put` (fn [name nil])) — the
   ontology may declare one instead. The write check refuses only an edit
   that touches one (loretile.fold/broken). Nothing when there are none."
  [fields props put]
  (let [declared (set (map :name fields))
        xs (sort-by key (remove #(declared (key %)) props))]
    (when (seq xs)
      [:div.fields-stray
       [:p.fields-stray-head (t :ui/fields-stray)]
       (for [[n v] xs]
         ^{:key n}
         [:div.stray-row
          [:span.field-name n]
          [:span.stray-value (if (string? v) v (js/JSON.stringify (clj->js v)))]
          [:button.icon-btn.stray-x {:title (t :ui/delete) :aria-label (t :ui/delete) :on-click #(put n nil)}
           [icons/icon :close]]])
       [:p.muted.fields-stray-hint (t :ui/fields-stray-hint)]])))

;; --- declarations: an ontology graph's `fields` property, edited ---------------------
;; (2026-12-03, «Fields property rendered as json»): a type's, an interface's
;; or a relation's `fields` — {name {"value" …, "required" …, limits}}, string
;; keys as the design assistant and the patch write them — as rows. Every
;; edit writes the whole property back in one change; what a row does not
;; show (nullable, distinct, nested fields …) is kept as it was.

(def base-order "The bases in the order a choice offers them." ["text" "integer" "number" "boolean" "date-time" "list" "map"])

(defn- base-of
  "The base `v` (a base or a value type's id) comes down to through `vts`
   {id its value}, or nil (unknown, or a cycle)."
  [vts v]
  (loop [v v n 0]
    (cond (typing/base-types v) v
          (or (> n 32) (not (contains? vts v))) nil
          :else (recur (get vts v) (inc n)))))

(defn- put-key "`d` with `k` set to `v`; nil, \"\" or an empty list removes it." [d k v]
  (if (or (nil? v) (= "" v) (and (coll? v) (empty? v))) (dissoc d k) (assoc d k v)))

(def ^:private enter-blurs #(when (= "Enter" (.-key %)) (.blur (.-target %))))

(defn- text-in
  "A semi-controlled input (the map redraws every tick): `commit!` gets the
   trimmed text, nil when emptied, on blur or Enter — only when it changed."
  [cls ph v commit! & [type]]
  [:input {:class cls :placeholder ph :aria-label ph :title ph :default-value (if (nil? v) "" (str v))
           :type (or type "text") :step (when (= "number" type) "any")
           :on-key-down enter-blurs
           :on-blur #(let [x (str/trim (.. % -target -value))]
                       (when (not= x (if (nil? v) "" (str v))) (commit! (not-empty x))))}])

(defn- type-select
  "A declaration's value: a base, in words, or one of the graph's value
   types (`vts` [{:id :label}]); `blank` labels the empty choice."
  [cls v vts blank on-pick]
  [:select {:class cls :value (or v "") :aria-label (t :ui/decl-type) :title (t :ui/decl-type)
            :on-change #(on-pick (not-empty (.. % -target -value)))}
   (when blank [:option {:value ""} blank])
   (for [b base-order] ^{:key b} [:option {:value b} (i18n/enum-label "base" b)])
   (when (seq vts)
     [:optgroup {:label (t :ui/decl-value-types)}
      (for [{:keys [id label]} vts] ^{:key id} [:option {:value id} label])])
   ;; a value no base or value type names (yet): shown as written
   (when (and v (not (typing/base-types v)) (not (some #(= v (:id %)) vts)))
     [:option {:value v} v])])

(defn- enum-of
  "The enum input's text as values of `base` — numbers for a number base —
   or ::bad."
  [base s]
  (let [xs (vec (distinct (remove str/blank? (map str/trim (str/split (str s) #",")))))]
    (if (#{"integer" "number"} base)
      (let [ns (mapv #(parse-number base %) xs)] (if (some #{::bad} ns) ::bad ns))
      xs)))

(defn- enum-controls
  "Declaration `d`'s allowed values (a comma list) and a label for each in
   the app's locale (a label given as one text stays one text)."
  [d base save!]
  (let [enum (get d "enum") labels (get d "labels") lc (name @i18n/locale)]
    [:<>
     [:input.decl-enum {:placeholder (t :ui/decl-enum) :aria-label (t :ui/decl-enum) :title (t :ui/decl-enum)
                        :default-value (str/join ", " (map str enum))
                        :on-key-down enter-blurs
                        :on-input #(.toggle (.-classList (.-target %)) "bad" (= ::bad (enum-of base (.. % -target -value))))
                        :on-blur #(let [xs (enum-of base (.. % -target -value))]
                                    (when (and (not= ::bad xs) (not= xs (vec enum)))
                                      ;; a value gone takes its label along
                                      (save! (-> d (put-key "enum" xs)
                                                (put-key "labels" (not-empty (select-keys labels (map str xs))))))))}]
     (when (seq enum)
       [:div.decl-labels
        (for [x enum :let [l (get labels (str x)) shown (if (map? l) (get l lc) l)]]
          ^{:key (str x)}
          [:label.decl-label [:span.decl-label-value (str x)]
           [text-in "decl-label-input" (t :ui/decl-label {"{v}" (str x)}) shown
            (fn [w] (save! (put-key d "labels"
                                   (not-empty (put-key labels (str x)
                                                       (if (map? l) (not-empty (put-key l lc w)) w))))))]])])]))

(defn- decl-body
  "What a declaration of `base` takes beyond its value: allowed values with
   their labels, a list's or a map's item type, limits, a pattern, a
   description — what it states shown, the rest folded under «more».
   `save!` gets the declaration changed."
  [d base vts save!]
  (let [num (fn [s] (when s (let [n (js/Number s)] (when-not (js/isNaN n) n))))
        items-key (case base "list" "items" "map" (when-not (map? (get d "fields")) "values") nil)
        items (when items-key (get d items-key))
        item-v (if (map? items) (get items "value") items)
        item-base (base-of vts item-v)
        ;; [stated? control] — a control for each thing this base takes
        parts (remove nil?
                [(when (or (#{"text" "integer" "number"} base) (seq (get d "enum")))
                   [(seq (get d "enum")) ^{:key "enum"} [enum-controls d base save!]])
                 (when items-key
                   [true ^{:key "items"}
                    [:label.decl-items (t (if (= "list" base) :ui/decl-items :ui/decl-values))
                     [type-select "decl-items-type" item-v vts (t :ui/field-unset)
                      #(save! (put-key d items-key (cond (nil? %) (when (map? items) (not-empty (dissoc items "value")))
                                                         (map? items) (assoc items "value" %)
                                                         :else %)))]]])
                 ;; a list of chosen values: the items' own allowed values
                 (when (and items-key (#{"text" "integer" "number"} item-base))
                   [(seq (get items "enum")) ^{:key "item-enum"}
                    [enum-controls (if (map? items) items {}) item-base
                     #(save! (assoc d items-key (if (and (not (map? items)) item-v) (assoc % "value" item-v) %)))]])
                 (when-let [nested (and (= "map" base) (map? (get d "fields")) (keys (get d "fields")))]
                   [true ^{:key "nested"} [:span.muted.decl-nested (t :ui/decl-nested {"{names}" (str/join ", " (sort nested))})]])
                 (when (#{"text" "integer" "number" "list"} base)
                   [(or (get d "min") (get d "max")) ^{:key "limits"}
                    [:span.decl-limits
                     (t (case base "text" :ui/decl-length "list" :ui/decl-count :ui/decl-range))
                     [text-in "decl-min" (t :ui/decl-min) (get d "min") #(save! (put-key d "min" (num %))) "number"]
                     [text-in "decl-max" (t :ui/decl-max) (get d "max") #(save! (put-key d "max" (num %))) "number"]]])
                 (when (= "text" base)
                   [(get d "pattern") ^{:key "pattern"} [text-in "decl-pattern" (t :ui/decl-pattern) (get d "pattern") #(save! (put-key d "pattern" %))]])
                 [(get d "description") ^{:key "desc"} [text-in "decl-desc" (t :ui/decl-description) (get d "description") #(save! (put-key d "description" %))]]])
        stated (keep #(when (first %) (second %)) parts)
        unstated (keep #(when-not (first %) (second %)) parts)]
    [:div.decl-more
     stated
     (when (seq unstated)
       [:details.decl-extra
        [:summary (t :ui/decl-more)]
        [:div.decl-more unstated]])]))

(defn decls
  "The fields an ontology graph's type, interface or relation declares, as
   rows: name, value type in words, required, then what its base takes —
   editable; a type also names its key field (`identity`). `fields` is the
   stored property (string keys), `eff` the calculated fields
   (typing/describe's, for a narrowing's inherited base and the fields an
   interface brings), `vts` the graph's value types [{:id :label}].
   `put!` (fn [properties]) writes and returns the write's answer; a refusal
   (the model check, in the error banner) puts the rows back as stored. `x`
   (fn [name]) is a field's guarded removal."
  [_]
  (let [gen (r/atom 0) taken (r/atom nil) new-n (r/atom "")]
    (fn [{:keys [fields eff vts identity? own put! x] idf :identity}]
      (let [fields (if (map? fields) fields {})
            vt-of (into {} (for [{:keys [id value]} vts] [id value]))
            eff-of (into {} (for [f eff] [(:name f) f]))
            ;; a refusal: the rows go back to what is stored
            write! (fn [props ok] (store/after! (put! props) #(if (some? %) (swap! gen inc) (when ok (ok)))))
            put-field! (fn [n d] (write! {"fields" (assoc fields n d)} nil))
            add! #(let [nn (str/trim @new-n)]
                    (cond (str/blank? nn) nil
                          (contains? fields nn) (reset! taken nn)
                          ;; the add row starts over either way (a refusal remounts it too)
                          :else (do (reset! taken nil) (reset! new-n "")
                                    (write! {"fields" (assoc fields nn {"value" "text"})} (fn [] (swap! gen inc))))))]
        ^{:key @gen}
        [:div.decls
         (if (empty? fields)
           [:p.muted.decl-none (t :ui/decl-none)]
           (for [[n d] (sort-by key fields) :let [d (if (map? d) d {}) v (get d "value")
                                                   base (or (base-of vt-of v) (:base (eff-of n)))]]
             ^{:key (str n (hash d))}
             [:div.decl-field
              [:div.decl-main
               [:input.decl-name {:default-value n :aria-label (t :ui/decl-name) :title (t :ui/decl-name) :spell-check false
                                  :on-key-down enter-blurs
                                  :on-blur #(let [nn (str/trim (.. % -target -value))]
                                              (cond (or (str/blank? nn) (= nn n)) nil
                                                    (contains? fields nn) (do (reset! taken nn) (set! (.. % -target -value) n))
                                                    :else (do (reset! taken nil)
                                                              (write! (cond-> {"fields" (-> fields (dissoc n) (assoc nn d))}
                                                                        (= n idf) (assoc "identity" nn))
                                                                      nil))))}]
               [type-select "decl-type" v vts (t :ui/decl-inherited) #(put-field! n (put-key d "value" %))]
               [:label.check.decl-required
                [:input {:type "checkbox" :checked (true? (get d "required"))
                         ;; unticked removes it: «required: false» would loosen an inherited field
                         :on-change #(put-field! n (put-key d "required" (when (.. % -target -checked) true)))}]
                " " (t :ui/field-required)]
               [x n]]
              [decl-body d base vts #(put-field! n %)]]))
         ;; the fields its interfaces bring, which it does not narrow
         (when-let [up (seq (remove #(or (contains? fields (:name %)) (= [own] (:origin %))) eff))]
           [:p.muted.decl-inherited
            (t :ui/decl-from-interfaces
               {"{fields}" (str/join ", " (for [{:keys [name value base origin]} up]
                                            (str name " — " (if (typing/base-types value) (i18n/enum-label "base" base) value)
                                                 " (" (str/join ", " origin) ")")))})])
         (when @taken [:p.decl-problem (t :ui/decl-name-taken {"{name}" @taken})])
         [:div.decl-add
          [:input.decl-new-name {:placeholder (t :ui/decl-name) :aria-label (t :ui/decl-name) :default-value "" :spell-check false
                                 :on-change #(reset! new-n (.. % -target -value))
                                 :on-key-down #(when (= "Enter" (.-key %)) (add!))}]
          [:button.icon-btn.decl-add-btn {:title (t :ui/decl-add) :aria-label (t :ui/decl-add) :on-click add!}
           [icons/icon :plus]]]
         (when identity?
           [:label.decl-identity {:title (t :ui/decl-identity-hint)}
            [:span (t :ui/decl-identity)]
            [:select.decl-identity-select {:value (or idf "")
                                           :on-change #(write! {"identity" (not-empty (.. % -target -value))} nil)}
             [:option {:value ""} (t :ui/decl-identity-none)]
             (for [n (sort (distinct (concat (keys fields) (map :name eff) (when idf [idf]))))]
               ^{:key n} [:option {:value n} n])]])]))))
