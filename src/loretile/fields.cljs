(ns loretile.fields
  "A typed node's fields as a FORM (typed ontologies, 2026-12-01): one input
   per calculated field (loretile.typing/describe), by its base — text, a
   number, a checkbox, a choice from its enum, a date, a list, a JSON object
   — the value converted before it is written, the required ones marked, where
   each comes from, and what the write check says about it. The node popup
   (ui) and the assistant's node card (chat) both use it: the app's property
   grid wrote text only, so a typed integer or boolean could not be set."
  (:require [clojure.string :as str]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]))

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
