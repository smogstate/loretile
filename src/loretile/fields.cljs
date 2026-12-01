(ns loretile.fields
  "A typed node's fields as a FORM (typed ontologies, 2026-12-01): one input
   per calculated field (loretile.typing/describe), by its base — text, a
   number, a checkbox, a choice from its enum, a date, a list, a JSON object
   — the value converted before it is written, the required ones marked, where
   each comes from, and what the write check says about it. The node popup
   (ui) and the assistant's node card (chat) both use it: the app's property
   grid wrote text only, so a typed integer or boolean could not be set."
  (:require [clojure.string :as str]
            [loretile.i18n :refer [t]]))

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

(defn- hint [{:keys [base value enum min max patterns]}]
  (str/join " · " (remove nil? [value
                                (when (= "list" base) (t :ui/field-list-hint))
                                (when (= "map" base) (t :ui/field-map-hint))
                                (when min (str "≥ " min)) (when max (str "≤ " max))
                                (when (seq patterns) (first patterns))
                                (when (and (seq enum) (not= "text" base)) (str/join " | " enum))])))

(defn field-row
  "One field: `f` from typing/describe, its value `v`, `put` (fn [value-or-nil]),
   `problem` — the write check's words for it, or nil. Semi-controlled (the
   map redraws every tick): written on blur, Enter or a choice."
  [f v put problem]
  (let [{:keys [name base enum required origin description]} f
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
                  (for [x enum] ^{:key (str x)} [:option {:value (str x)} (str x)])]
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
