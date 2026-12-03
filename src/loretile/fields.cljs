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

;; --- a value type in an ontology graph, as a form ----------------------------------
;; (2026-12-03) Its `base` and limits are plain properties of its node; the
;; form is a declaration's (`decl-body`) with `base` in place of `value`.

(defn- vt-shown
  "The properties a value type's form shows for its base `base`, as
   decl-body shows them — the rest stays in the free grid."
  [base props]
  (cond-> #{"base" "description"}
    (or (#{"text" "integer" "number"} base) (seq (get props "enum"))) (conj "enum" "labels")
    (#{"text" "integer" "number" "list"} base) (conj "min" "max")
    (= "text" base) (conj "pattern")
    (= "list" base) (conj "items")
    (and (= "map" base) (not (map? (get props "fields")))) (conj "values")))

(defn- vt-bases "`vts` [{:id :value}] as {id its value}." [vts]
  (into {} (for [{:keys [id value]} vts] [id value])))

(defn value-type-keys
  "The properties of a value type node (`props`) its form shows, given the
   graph's value types `vts` [{:id :value}]."
  [props vts]
  (vt-shown (base-of (vt-bases vts) (get props "base")) props))

(defn value-type
  "A value type's form: its base in words (a base, or another value type
   `vts` [{:id :label :value}] but itself, `own`), then what that base takes —
   allowed values with labels, limits, a pattern, a description. `put!`
   (fn [properties]) gets the properties changed (nil removes) and returns
   the write's answer; a refusal puts the form back as stored."
  [_]
  (let [gen (r/atom 0)]
    (fn [{:keys [props vts own put!]}]
      (let [base (base-of (vt-bases vts) (get props "base"))
            ->d (fn [m] (let [b (get m "base")] (cond-> (dissoc m "base") b (assoc "value" b))))
            d (->d (select-keys props (vt-shown base props)))
            save! (fn [d2]
                    (let [as-props #(let [v (get % "value")] (cond-> (dissoc % "value") v (assoc "base" v)))
                          was (as-props d) now (as-props d2)
                          ch (into {} (for [k (distinct (concat (keys was) (keys now))) :when (not= (get was k) (get now k))]
                                        [k (get now k)]))]
                      (when (seq ch) (store/after! (put! ch) #(when (some? %) (swap! gen inc))))))]
        ^{:key (str @gen (hash d))}
        [:div.decls.vt-form
         [:label.vt-base [:span (t :ui/vt-base)]
          [type-select "vt-base-select" (get props "base") (remove #(= own (:id %)) vts) (t :ui/field-unset)
           #(save! (put-key d "value" %))]]
         [decl-body d base vts save!]]))))

;; --- any JSON value as a tree --------------------------------------------------------
;; (2026-12-03) A free property holding an object or a list, in the property
;; grid's look: an object one row per key, a list numbered rows with ↑↓, each
;; scalar with its kind; nested values folded under ▸. Every edit writes the
;; WHOLE value back in one change. «{ }» shows it as raw JSON instead.

;; the popup's node and the paths toggled in it ([where path] open, [where []]
;; folded, [where :raw]) — another node starts over
(defonce ^:private opened (r/atom {:at nil :on #{}}))

(defn- toggled? [o scope k] (and (= scope (:at o)) (contains? (:on o) k)))

(defn- toggle! [scope k]
  (swap! opened (fn [{:keys [at on]}]
                  (let [on (if (= at scope) on #{})]
                    {:at scope :on (if (on k) (disj on k) (conj on k))}))))

(def json-kinds "The kinds a value can be switched to." ["text" "number" "yes-no" "empty" "object" "list"])

(defn json-kind [v]
  (cond (map? v) "object" (sequential? v) "list" (string? v) "text"
        (number? v) "number" (boolean? v) "yes-no" :else "empty"))

(defn json-convert
  "`v` as a value of `kind`, as near as it goes: a number parsed (else 0),
   \"true\" a yes, an object's values a list, a list's items an object by
   position, anything as text its JSON."
  [v kind]
  (let [s (cond (string? v) (str/trim v) (coll? v) (js/JSON.stringify (clj->js v)) (nil? v) "" :else (str v))]
    (case kind
      "text" s
      "number" (cond (number? v) v (true? v) 1 (false? v) 0
                     :else (let [n (js/Number s)] (if (or (str/blank? s) (js/isNaN n)) 0 n)))
      "yes-no" (cond (boolean? v) v (number? v) (not (zero? v)) :else (= "true" (str/lower-case s)))
      "empty" nil
      "object" (cond (map? v) v (sequential? v) (into {} (map-indexed (fn [i x] [(str i) x]) v)) :else {})
      "list" (cond (sequential? v) (vec v) (map? v) (vec (vals v)) (nil? v) [] :else [v]))))

(defn- at "`f` applied to `v` at `path` ([] is `v` itself)." [v path f]
  (if (empty? path) (f v) (update-in v path f)))

(defn json-without "`v` without what is at `path`." [v path]
  (let [k (peek path)]
    (at v (pop path) #(if (map? %) (dissoc % k) (let [xs (vec %)] (into (subvec xs 0 k) (subvec xs (inc k))))))))

(defn json-without-armed
  "`v` without the entry at `path` that held `was` when its removal was armed
   (the ring closes seconds later): a list moved, or another removal closed
   first, meanwhile — the item is found again by its value; gone — unchanged."
  [v path was]
  (let [up (pop path) parent (get-in v up)]
    (cond
      (= was (get parent (peek path))) (json-without v path)
      (vector? parent) (if-let [i (first (keep-indexed #(when (= %2 was) %1) parent))] (json-without v (conj up i)) v)
      :else v)))

(defn json-swap "`v` with the list items `i` and `j` under `path` swapped." [v path i j]
  (at v path #(let [xs (vec %)] (assoc xs i (xs j) j (xs i)))))

(defn- summary
  "An object's first keys or a list's length; `kind?` says its kind first
   (the head, which has no kind select)."
  [v kind?]
  (str (when kind? (str (i18n/enum-label "json-kind" (json-kind v)) " · "))
       (if (map? v)
         (if (seq v) (let [ks (sort (keys v))] (str (str/join ", " (take 3 ks)) (when (> (count ks) 3) ", …")))
             (t :ui/json-none))
         (t :ui/json-items {"{n}" (count v)}))))

(defn- scalar-in
  "A scalar's input by its kind; `put-v` gets the new value. Semi-controlled,
   keyed by the value: written on blur, Enter or a tick."
  [v put-v]
  (case (json-kind v)
    "yes-no" [:input.json-check {:type "checkbox" :checked v :aria-label (t :ui/prop-value)
                                 :on-change #(put-v (.. % -target -checked))}]
    "number" [:input.json-value {:type "number" :step "any" :default-value (str v) :aria-label (t :ui/prop-value)
                                 :on-key-down enter-blurs
                                 :on-input #(.toggle (.-classList (.-target %)) "bad" (js/isNaN (js/parseFloat (.. % -target -value))))
                                 :on-blur #(let [s (str/trim (.. % -target -value)) n (js/Number s)]
                                             (when-not (or (str/blank? s) (js/isNaN n) (= n v)) (put-v n)))}]
    "empty" [:span.json-empty "—"]
    [:input.json-value {:default-value v :aria-label (t :ui/prop-value) :spell-check false
                        :on-key-down enter-blurs
                        :on-blur #(let [s (.. % -target -value)] (when (not= s v) (put-v s)))}]))

(defn- fold-btn [cx path v open?]
  [:button.json-fold {:aria-expanded open? :title (t (if open? :ui/json-close :ui/json-open))
                      :on-click #(toggle! (:scope cx) [(:where cx) path])}
   [:span.json-caret {:aria-hidden true} (if open? "▾" "▸")] [:span.json-summary (summary v (empty? path))]])

(declare tree-rows)

(defn- entry-row
  "One key or item at `path` holding `v`; `n` the list's length (nil in an object)."
  [{:keys [o scope where root write! x taken!] :as cx} path v n]
  (let [k (peek path) up (pop path) depth (dec (count path))
        open? (and (coll? v) (toggled? o scope [where path]))
        set-v! #(write! (assoc-in root path %))]
    [:<>
     [:div.json-row {:class (if n "json-item" "json-entry") :style {"--depth" depth}}
      (if n
        [:span.json-index (str (inc k))]
        [:input.json-key {:default-value k :aria-label (t :ui/json-key) :spell-check false
                          :on-key-down enter-blurs
                          :on-blur #(let [nk (str/trim (.. % -target -value)) parent (get-in root up root)]
                                      (cond (or (str/blank? nk) (= nk k)) (set! (.. % -target -value) k)
                                            (contains? parent nk) (do (set! (.. % -target -value) k) (taken! nk))
                                            :else (write! (at root up (fn [m] (-> m (dissoc k) (assoc nk v)))))))}])
      (if (coll? v)
        [fold-btn cx path v open?]
        ^{:key (pr-str v)} [scalar-in v set-v!])
      ;; the kind and the moves: their own columns, a line under the value when narrow
      [:span.json-tools
       [:select.json-kind {:value (json-kind v) :aria-label (t :ui/json-kind) :title (t :ui/json-kind)
                           :on-change #(set-v! (json-convert v (.. % -target -value)))}
        (for [kd json-kinds] ^{:key kd} [:option {:value kd} (i18n/enum-label "json-kind" kd)])]
       [:span.json-moves
        (when (and n (pos? k))
          [:button.icon-btn.json-up {:title (t :ui/json-up) :aria-label (t :ui/json-up)
                                     :on-click #(write! (json-swap root up k (dec k)))} "↑"])
        (when (and n (< k (dec n)))
          [:button.icon-btn.json-down {:title (t :ui/json-down) :aria-label (t :ui/json-down)
                                       :on-click #(write! (json-swap root up k (inc k)))} "↓"])]]
      [:span.json-x (x path #(json-without-armed % path v))]]
     (when open? (tree-rows cx v path))]))

(defn- add-row
  "The row that adds a key (key and value) or an item to the object or list
   `v` at `path`: + or Enter; the value is text, its kind switched after."
  [{:keys [root write! taken!]} v path]
  (let [obj? (map? v)
        add! (fn [^js e]
               (let [row (.closest (.-target e) ".json-add")
                     ki (.querySelector row ".json-new-key") vi (.querySelector row ".json-new-value")
                     nk (when ki (str/trim (.-value ki))) s (.-value vi)]
                 (cond (and obj? (str/blank? nk)) (.focus ki)
                       (and obj? (contains? v nk)) (taken! nk)
                       :else (do (write! (at root path (constantly (if obj? (assoc v nk s) (conj (vec v) s)))))
                                 (when ki (set! (.-value ki) "") (.focus ki))
                                 (set! (.-value vi) "")))))
        enter #(when (= "Enter" (.-key %)) (add! %))]
    [:div.json-row.json-add {:class (if obj? "json-entry" "json-item") :style {"--depth" (count path)}}
     (if obj?
       [:input.json-new-key {:placeholder (t :ui/json-key) :aria-label (t :ui/json-key) :spell-check false :on-key-down enter}]
       [:span.json-index "+"])
     [:input.json-new-value {:placeholder (t :ui/prop-value) :aria-label (t :ui/prop-value) :on-key-down enter}]
     [:button.icon-btn.json-add-btn {:title (t (if obj? :ui/json-add-key :ui/json-add-item))
                                     :aria-label (t (if obj? :ui/json-add-key :ui/json-add-item)) :on-click add!}
      [icons/icon :plus]]]))

(defn- tree-rows "The rows of the object or list `v` at `path`, open ones' rows under them." [cx v path]
  [:<>
   (if (map? v)
     (for [[k x] (sort-by key v)] ^{:key k} [entry-row cx (conj path k) x nil])
     (let [n (count v)] (for [[i x] (map-indexed vector v)] ^{:key i} [entry-row cx (conj path i) x n])))
   [add-row cx v path]])

(defn json-tree
  "Any JSON object or list `v` as an editable tree. `put!` (fn [value]) writes
   the WHOLE new value and returns the write's answer (a refusal puts the
   tree back as stored; nil from the raw text removes). `x` (fn [path rm]) is
   a guarded removal's button, `rm` (fn [value-now] value-without-it). `scope`
   is the popup's node (open folds are kept while it stays), `where` names
   the value within it. Renders the head (fold, summary, «{ }»), then `end`
   (the property's own ×), then the body — three cells of the caller's grid."
  [_]
  (let [gen (r/atom 0) bad (r/atom nil)]
    (fn [{:keys [v put! x scope where end]}]
      (let [o @opened why @bad          ; deref'd here, never inside a lazy `for`
            raw? (toggled? o scope [where :raw])
            open? (not (toggled? o scope [where []]))
            write! (fn [nv] (reset! bad nil)
                     (when (not= nv v) (store/after! (put! nv) #(when (some? %) (swap! gen inc)))))
            cx {:o o :scope scope :where where :root v :write! write! :x x
                :taken! #(reset! bad (t :ui/json-key-taken {"{key}" %}))}]
        [:<>
         [:div.json-head
          (if raw?
            [:span.json-summary.muted (summary v true)]
            [fold-btn cx [] v open?])
          [:button.json-raw-toggle {:class (when raw? "on") :aria-pressed raw?
                                    :title (t (if raw? :ui/json-as-tree :ui/json-as-text))
                                    :aria-label (t (if raw? :ui/json-as-tree :ui/json-as-text))
                                    :on-click #(do (reset! bad nil) (toggle! scope [where :raw]))} "{ }"]]
         end
         (when (or raw? open?)
           ^{:key @gen}
           [:div.json-body
            (if raw?
              ^{:key (pr-str v)}
              [:textarea.json-raw {:default-value (js/JSON.stringify (clj->js v) nil 2) :aria-label (t :ui/prop-value)
                                   :spell-check false :rows 1
                                   :on-blur #(let [s (str/trim (.. % -target -value))]
                                               (if (str/blank? s)
                                                 (put! nil)
                                                 (let [p (try (js->clj (js/JSON.parse s)) (catch :default e {::bad (.-message e)}))]
                                                   (if-let [w (and (map? p) (::bad p))]
                                                     (reset! bad (t :ui/prop-json-bad {"{why}" w}))
                                                     (write! p)))))}]
              [tree-rows cx v []])
            (when why [:p.json-bad why])])]))))
