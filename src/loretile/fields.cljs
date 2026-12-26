(ns loretile.fields
  "A typed node's fields as a FORM (typed ontologies, 2026-12-01): one input
   per calculated field (loretile.typing/describe), by its base — text, a
   number, a checkbox, a choice from its enum, a date, a list, a JSON object
   — the value converted before it is written, the required ones marked, where
   each comes from, and what the write check says about it. The node popup
   (ui) and the assistant's node card (chat) both use it: the app's property
   grid wrote text only, so a typed integer or boolean could not be set."
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.design :as design]
            [loretile.profile :as profile]
            [loretile.store :as store]
            [loretile.sync :as sync]
            [loretile.typing :as typing]))

(defn label
  "Enum value `x` as a reader sees it: its label in the app's locale, else
   in English, else in any; else the value itself. Only what is shown — the
   value written stays the raw one."
  [labels x]
  ;; keyed by the value's text — or, read from JSON with keywords (a task card's form), by its keyword
  (let [l (or (get labels (str x)) (get labels (keyword (str x))))]
    (cond (string? l) l
          (map? l) (let [lc (name @i18n/locale)] (or (get l lc) (get l (keyword lc)) (get l "en") (get l :en) (first (vals l)) (str x)))
          :else (str x))))

(defn- parse-number [base s]
  (let [n (js/Number s)]
    (cond (or (str/blank? s) (js/isNaN n)) ::bad
          (and (= "integer" base) (not (js/Number.isInteger n))) ::bad
          :else n)))

(def ^:private date-example "A date-time a reader can copy." "2026-12-03T10:00")

(defn- limits
  "A field's min / max in words, read by its base: a text's characters, a
   list's items, a number's value — «от 1 до 50 символов»; nil without either."
  [{:keys [base min max]}]
  (let [[u1 un] (case base "text" [:ui/fc-char-1 :ui/fc-char-n] "list" [:ui/fc-item-1 :ui/fc-item-n] nil)
        unit (fn [n] (when u1 (str " " (t (i18n/plural n [u1 un un])))))]
    (cond (and min max) (str (t :ui/fc-range {"{min}" min "{max}" max}) (unit max))
          min (str (t :ui/fc-from {"{min}" min}) (unit min))
          max (str (t :ui/fc-to {"{max}" max}) (unit max)))))

(defn check
  "What is wrong with the text `s` typed into field `f` (typing/describe's),
   in a few words — its declaration's own rules, checked while one types:
   required, a number or a whole one, min / max (a text's length, a number's
   value), its patterns (checked safe by the model check), its allowed
   values, a date's shape. nil when it fits. The server's write check stays
   the final word."
  [{:keys [base required min max patterns enum labels example]} s]
  (let [s (str/trim (str s))
        out (fn [ok?] (when-not ok? (t :ui/fc-one-of {"{vs}" (str/join ", " (map #(label labels %) enum))})))]
    (cond
      (str/blank? s) (when required (t :ui/fc-required))
      (#{"integer" "number"} base)
      (let [n (js/Number s)]
        (cond (js/isNaN n) (t :ui/fc-number)
              (and (= "integer" base) (not (js/Number.isInteger n))) (t :ui/fc-integer)
              (and min (< n min)) (t :ui/fc-at-least {"{n}" min})
              (and max (> n max)) (t :ui/fc-at-most {"{n}" max})
              (seq enum) (out (some #{n} enum))))
      (= "text" base)
      (let [c (typing/text-length s)
            ;; a pattern never runs on a longer text (typing/pattern-text-max)
            mx (if (seq patterns) (cljs.core/min (or max typing/pattern-text-max) typing/pattern-text-max) max)]
        (cond (and min (< c min)) (i18n/tn (- min c) [:ui/fc-more-1 :ui/fc-more-2 :ui/fc-more-5])
              (and mx (> c mx)) (str (t :ui/fc-at-most {"{n}" mx}) " " (t (i18n/plural mx [:ui/fc-char-1 :ui/fc-char-n :ui/fc-char-n])))
              (some #(not (re-find (typing/compile-pattern %) s)) patterns)
              (t :ui/fc-format {"{f}" (if (some? example) (str example) (first (remove #(re-find (typing/compile-pattern %) s) patterns)))})
              (seq enum) (out (some #{s} enum))))
      (= "date-time" base) (when-not (re-find typing/iso-date-time s) (t :ui/fc-format {"{f}" (or (some-> example str) date-example)})))))

(defn why-text
  "One reason a value does not fit — typing/node-problems' {:rule :limit
   :value :path} — in the app's language, never malli's English: «обязательное
   поле», «не больше 30 символов», «одно из: …», after its place inside the
   field when it has one. `f` (optional, typing/describe's) gives an enum's
   labels and a pattern's example."
  [{:keys [rule limit value path]} & [f]]
  (let [unit (fn [n] (cond (string? value) (str " " (t (i18n/plural n [:ui/fc-char-1 :ui/fc-char-n :ui/fc-char-n])))
                           (sequential? value) (str " " (t (i18n/plural n [:ui/fc-item-1 :ui/fc-item-n :ui/fc-item-n])))))
        w (case rule
            "required" (t :ui/fc-required)
            "unknown-field" (t :ui/fc-unknown-field)
            "min" (str (t :ui/fc-at-least {"{n}" limit}) (unit limit))
            "max" (str (t :ui/fc-at-most {"{n}" limit}) (unit limit))
            "pattern" (t :ui/fc-format {"{f}" (if (and (empty? path) (some? (:example f))) (str (:example f)) limit)})
            "enum" (t :ui/fc-one-of {"{vs}" (str/join ", " (map #(if (empty? path) (label (:labels f) %) (str %)) limit))})
            "distinct" (t :ui/fc-no-repeats)
            "type-ref" (t :ui/fc-type-ref {"{vs}" (str/join ", " limit)})
            "kind" (if limit (t :ui/fc-kind {"{base}" (i18n/enum-label "base" limit)}) (t :ui/fc-invalid))
            (t :ui/fc-invalid))]
    (if (seq path) (str (str/join "." (map #(if (number? %) (inc %) %) path)) ": " w) w)))

(defn misfit-words
  "A refused node's or edge's reasons — fold/misfits' `coded` {field
   [reason]} — in words, «field — why; …»; only the field names (`why`'s
   keys) when no reasons came."
  [coded why]
  ;; a check of every problem (POST check-change, validate) brings the reasons with their
  ;; rules as `why` itself: read them so — never only the field names («Сменить тип», 2026-12-21)
  (let [coded (or (not-empty coded) (when (and (map? why) (seq why) (every? map? (mapcat val why))) why))]
    (str/join "; " (if (seq coded)
                     (for [[f xs] coded] (str f " — " (str/join ", " (map why-text xs))))
                     (map key why)))))

(declare explained)

(defn refusal-words
  "What a write's refusal `err` (the guard's, or the server's around it) says
   of the value refused, in words: a misfit's reasons, a model problem's
   fix, else that the server did not take it."
  [err]
  (let [{:keys [error detail]} (if (= :server-refused (:error err)) (:detail err) err)]
    (case error
      :property-misfit (str/join "; " (for [[_ _ why coded] detail] (misfit-words coded why)))
      :edge-misfit (str/join "; " (for [[_ _ _ why coded] detail] (misfit-words coded why)))
      :bad-model (str/join "; " (map (comp :fix explained) detail))
      (t :ui/json-draft-refused))))

(defn value-of
  "The input's text as the field's value: nil when emptied (the property
   goes), ::bad when it breaks the field's rules (`check`) — nothing is
   written then."
  [{:keys [base] :as f} s]
  (let [s (str/trim (str s))]
    (cond
      (check f s) ::bad
      (str/blank? s) nil
      (#{"integer" "number"} base) (parse-number base s)
      :else s)))

(defn text-of "A stored value as the input shows it." [_ v] (if (nil? v) "" (str v)))

(defn humanize
  "A field's name as words for its label: snake_case, kebab-case and
   camelCase split, the first letter capital — «on_call_rota» → «On call
   rota»; an included name's prefix dropped — «flow/business-deadline» →
   «Business deadline». The raw name stays in the ⓘ (it is what is written
   and exported)."
  [n]
  (let [w (-> (last (str/split (str n) #"/")) (str/replace #"([a-z0-9])([A-Z])" "$1 $2") (str/replace #"[_\-]+" " ") str/trim)
        w (if (re-find #"[a-z]" w) (str/lower-case w) w)]
    (if (str/blank? w) (str n) (str (str/upper-case (subs w 0 1)) (subs w 1)))))

(defn description-of
  "Field `f`'s description (typing/describe's) in the reader's language: a
   shipped declaration's per language (`:descriptions`), else as described."
  [f]
  (or (some-> (:descriptions f) profile/text) (:description f)))

(defn- field-label* [name description]
  (if (and (string? description) (<= 1 (count (str/trim description)) 40) (not (str/includes? description ".")))
    (str/trim description)
    (humanize name)))

(defn field-label
  "What a field's label reads: its declaration's description when that is
   short enough to be a label, else its name in words (`humanize`)."
  [{:keys [name] :as f}]
  (if-let [description (description-of f)] (field-label* name description) (humanize name)))

(defn about
  "What field `f` (typing/describe's) asks of its value, in words, one line
   each — [[class text-or-hiccup]]: its value type (a value type by its
   title, with what it is), required, its limits by base, an example (else
   its pattern, under «format»), its description. Allowed values are not
   repeated: every field with them is a choice. Its raw name always comes
   first: the label reads it in words (`field-label`)."
  [{:keys [base value value-label value-description required items distinct patterns example] :as f}]
  (let [description (description-of f)
        vt? (not (typing/base-types value))
        lim (limits f)
        ex (or (some-> example str) (when (= "date-time" base) date-example))
        own-desc (when (and (not= description value-description) (not= description (field-label f))) description)]
    (vec (remove nil?
                [;; the name as written — what a write, an export and an agent use
                 ["id" [:code (:name f)]]
                 (when (or vt? required lim (seq patterns) ex own-desc value-description items distinct (= "integer" base))
                   ["base" (str (when vt? (str (or value-label value) " — "))
                                (i18n/enum-label "base" base)
                                (when items (str ", " (t :ui/fc-items-of {"{base}" (i18n/enum-label "base" items)}))))])
                 (when value-description ["vt" value-description])
                 (when required ["req" (t :ui/field-required)])
                 (when lim ["lim" lim])
                 (when distinct ["lim" (t :ui/fc-distinct)])
                 (cond ex ["ex" (t :ui/fc-example {"{v}" ex})]
                       (seq patterns) ["pat" [:<> (t :ui/fc-pattern) " " [:code (str/join " · " patterns)]]])
                 (when own-desc ["desc" own-desc])]))))

(defn- info
  "The ⓘ after a field's name and its tooltip (role=tooltip, the button's
   aria-describedby): shown on hover (it stays while the pointer is over the
   tooltip), on keyboard focus and on a tap — a tap again, a tap outside,
   Escape or scrolling closes it. Placed fixed under the button (above when
   there is no room), kept inside the popup (or card) across and the screen."
  [tid _ _]
  (let [open (r/atom false) btn (atom nil) tip (atom nil) timer (atom nil)
        ptype (atom nil) was (atom false)
        show! #(do (js/clearTimeout @timer) (reset! open true))
        hide! #(do (js/clearTimeout @timer) (reset! open false))
        soon! #(do (js/clearTimeout @timer) (reset! timer (js/setTimeout hide! 150)))
        out (fn [^js e] (when (and @open (not (some-> @btn (.contains (.-target e)))) (not (some-> @tip (.contains (.-target e)))))
                          (hide!)))
        scrolled (fn [^js e] (when (and @open (not (some-> @tip (.contains (.-target e))))) (hide!)))
        place! (fn []
                 (when-let [^js t @tip]
                   (when (and @open @btn)
                     ;; across: inside the box that scrolls it (the popup, the chat) —
                     ;; what lies beside that box (the map's rail) may paint over it
                     (let [b (.getBoundingClientRect @btn)
                           vw js/window.innerWidth vh js/window.innerHeight
                           box (loop [e (.-parentElement @btn)]
                                 (cond (nil? e) nil
                                       (not= "visible" (.-overflowX (js/getComputedStyle e))) (.getBoundingClientRect e)
                                       :else (recur (.-parentElement e))))
                           lo (js/Math.max 8 (if box (+ (.-left box) 4) 0))
                           hi (js/Math.min (- vw 8) (if box (- (.-right box) 4) vw))
                           _ (set! (.. t -style -maxWidth) (str (js/Math.min 300 (- hi lo)) "px"))
                           w (.-offsetWidth t) h (.-offsetHeight t)
                           below (+ (.-bottom b) 6)]
                       (set! (.. t -style -left) (str (js/Math.max lo (js/Math.min (.-left b) (- hi w))) "px"))
                       (set! (.. t -style -top) (str (if (and (> (+ below h) (- vh 8)) (> (- (.-top b) h 6) 8)) (- (.-top b) h 6) below) "px"))))))]
    (r/create-class
     {:component-did-mount (fn []
                             (js/document.addEventListener "pointerdown" out true)
                             (js/document.addEventListener "scroll" scrolled true))
      :component-will-unmount (fn []
                                (js/clearTimeout @timer)
                                (js/document.removeEventListener "pointerdown" out true)
                                (js/document.removeEventListener "scroll" scrolled true))
      :component-did-update place!
      :reagent-render
      (fn [tid label lines]
        [:<>
         [:button.field-info {:type "button" :ref #(reset! btn %) :aria-label label :aria-describedby tid
                              :aria-expanded @open
                              :on-pointer-enter #(when (= "mouse" (.-pointerType %)) (show!))
                              :on-pointer-leave #(when (= "mouse" (.-pointerType %)) (soon!))
                              :on-pointer-down #(do (reset! ptype (.-pointerType %)) (reset! was @open))
                              :on-focus show!
                              :on-blur hide!
                              ;; a tap toggles (its focus opened it a moment before); a
                              ;; click keeps it; a key (detail 0) toggles
                              :on-click (fn [^js e]
                                          (cond (zero? (.-detail e)) (swap! open not)
                                                (= "mouse" @ptype) (show!)
                                                :else (reset! open (not @was))))
                              :on-key-down #(when (and (= "Escape" (.-key %)) @open)
                                              (.preventDefault %) (.stopPropagation %) (hide!))}
          [:span {:aria-hidden true} "i"]]
         [:span.field-tip {:role "tooltip" :id tid :ref #(reset! tip %) :class (when @open "on")
                           :on-pointer-enter #(when (= "mouse" (.-pointerType %)) (show!))
                           :on-pointer-leave #(when (= "mouse" (.-pointerType %)) (soon!))}
          (for [[i [cls text]] (map-indexed vector lines)]
            ^{:key i} [:span {:class (str "tip-" cls)} text])]])})))

(defonce ^:private row-n (atom 0))

(defn- base-kind "A declared base as the kind of a new item." [b]
  (case b ("integer" "number") "number" "boolean" "yes-no" "map" "object" "list" "list" "text"))

(declare json-tree)

(defn unsaved-mark
  "Beside a field whose edit found no connection (store/unsaved): its value
   stays as typed, «not saved», and «Retry» sends what is held (2026-12-05 —
   it used to snap back to the stored value); «Discard» (`discard!`) gives
   this one up — a reload does not."
  [discard!]
  [:span.unsaved-mark {:role "status"} (t :ui/unsaved)
   [:button.unsaved-retry {:on-click #(store/retry!)} (t :ui/retry)]
   [:button.unsaved-discard {:on-click discard!} (t :ui/discard)]])

(defn upload!
  "File `file` sent to an add-on's edge (wiki/Flow.md slice 7): an E18
   ticket for the person (`api/ticket`, for the add-on's `client`), then
   `POST url` with the bytes — Authorization, Content-Type, X-File-Name
   (percent-encoded) and `headers` (X-Graph + X-Process for an action's
   form, X-Card for a task card). A promise of the edge's {ref name type
   size}; a refusal rejects with its words (too large, a type it does not
   take, else what it said)."
  [{:keys [client url headers]} ^js file]
  (-> (p/let [^js tr (js/fetch "api/ticket" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str {:client client :locale (name @i18n/locale)})})
              tt (.text tr)
              _ (when-not (.-ok tr) (p/rejected (ex-info (str "HTTP " (.-status tr)) {})))
              ^js r (js/fetch url #js {:method "POST" :body file
                                       :headers (clj->js (merge {"authorization" (str "Bearer " (.-ticket (js/JSON.parse tt)))
                                                                 "content-type" (or (not-empty (.-type file)) "application/octet-stream")
                                                                 "x-file-name" (js/encodeURIComponent (.-name file))}
                                                                headers))})
              text (.text r)
              v (try (js->clj (js/JSON.parse text) :keywordize-keys true) (catch :default _ nil))]
        (cond (and (.-ok r) (map? v) (string? (:ref v))) v
              (= 413 (.-status r)) (p/rejected (ex-info (t :ui/upload-too-large) {}))
              (= 415 (.-status r)) (p/rejected (ex-info (t :ui/upload-bad-type) {}))
              :else (p/rejected (ex-info (t :ui/upload-failed {"{why}" (or (when (map? v) (some #(when (string? %) %) [(:error v) (:message v)]))
                                                                           (not-empty text) (str "HTTP " (.-status r)))})
                                         {}))))
      (p/catch (fn [e] (p/rejected (if (instance? js/TypeError e) (ex-info (t :ui/action-unreachable) {}) e))))))

(defn- bytes-text "A size in the reader's words: 12 kB, 1.4 MB." [n]
  (let [[x u] (cond (< n 1024) [n "byte"] (< n 1048576) [(/ n 1024) "kilobyte"] :else [(/ n 1048576) "megabyte"])]
    (.format (js/Intl.NumberFormat. (name @i18n/locale) #js {:style "unit" :unit u :maximumFractionDigits 1}) x)))

(defn- upload-input
  "A field whose value type declares `upload`: a file input; the chosen file
   goes to the add-on's edge (`upload!` with `to`), its answer's `ref` becomes
   the value, its name and size shown; a refusal said in the form and the
   refused file off the input — what is shown is what is held. `on-why` hears
   that a file is on its way: a held form is not sent without it."
  [_ _ _ _ _ _]
  (let [st (r/atom {})]
    (fn [id {:keys [required]} v put to on-why]
      (let [{:keys [busy? error shown]} @st]
        [:span.field-input.field-upload
         [:input {:id id :type "file" :aria-required required :disabled busy?
                  :on-change (fn [^js e]
                               (when-let [file (some-> e .-target .-files (aget 0))]
                                 (let [el (.-target e)]
                                   (swap! st #(-> % (assoc :busy? true) (dissoc :error)))
                                   (when on-why (on-why (t :ui/upload-busy)))
                                   (-> (upload! to file)
                                       (p/then (fn [{:keys [ref name size]}]
                                                 (reset! st {:shown [ref (str (or name (.-name file)) " · " (bytes-text (or size (.-size file))))]})
                                                 (put ref)))
                                       (p/catch (fn [e] (set! (.-value el) "")
                                                  (swap! st #(-> % (dissoc :busy?) (assoc :error (ex-message e))))))
                                       (p/finally #(when on-why (on-why nil)))))))}]
         (cond busy? [:span.muted.upload-busy (t :ui/upload-busy)]
               (and shown (= v (first shown))) [:span.upload-done (second shown)]
               (some? v) [:span.upload-done.muted (str v)])
         (when error [:span.field-why.upload-error {:role "alert"} error])]))))

(defn field-row
  "One field: `f` from typing/describe, its value `v`, `put` (fn [value-or-nil]),
   `problem` — the write check's reasons for it (typing/node-problems',
   said by `why-text`), or nil. Its name, «*» when
   required, an ⓘ with what it asks in words (`about`; none when it asks
   nothing). Semi-controlled (the map redraws every tick): written on blur,
   Enter or a choice; checked while typed (`check`) — a red line under it
   and nothing written while wrong. A map or a list (but a list of chosen
   values) is edited as a JSON tree: `scope` its popup's node, `x` (fn [path
   rm]) a guarded removal inside it; `on-why` (fn [words-or-nil]) hears what
   stands in the field and was not taken — a text the live check refuses, JSON
   that does not read, a file on its way: a form whose values WAIT to be sent
   (`held`) never sends the older value under it. With `upload`
   (an add-on's edge, `upload!`'s first argument) a field whose value type
   declares `upload` takes a file."
  [_ _ _ _ & _]
  (let [id (str "fld-" (swap! row-n inc)) msg (r/atom nil) timer (atom nil)]
    (fn [f v put problem & [{:keys [scope x unsaved? on-why upload]}]]
      (let [;; a personal value (E14): the graph holds its vault reference — the value read
            ;; for this viewer; typed over, the raw value goes back and the server vaults it
            got (when (typing/vault-ref? v) (sync/personal @store/current scope v))
            erased? (= ::sync/erased got)
            v (if (typing/vault-ref? v) (when-not erased? got) v)
            {:keys [name base enum labels item-enum item-labels required origin example]} f
            ;; a type-ref (E12) is a choice of the names its ontology allows
            enum (or enum (:type-refs f))
            item-enum (or item-enum (:item-type-refs f))
            k (str name "=" (pr-str v))
            lines (about f)
            ;; what the live check said belongs to the value it was typed over
            [at w] @msg
            typed? (and (some? @msg) (= at v))
            why (when typed? w)
            judge (fn [^js el] (if (some-> el .-validity .-badInput) (t :ui/fc-number) (check f (.-value el))))
            said! (fn [w] (reset! msg [v w]) (when on-why (on-why w)))
            commit! (fn [^js el]
                      (js/clearTimeout @timer)
                      (let [w (judge el) x (value-of f (.-value el))]
                        (said! w)
                        (when (and (not w) (not= ::bad x) (not= x v)) (put x))))]
        [:div.field-row {:class (str (when required "required") (when problem " has-problem"))}
         [:span.field-head
          [:label.field-name {:for id :data-field name :title (t :ui/field-from {"{origin}" (str/join ", " origin)})}
           (field-label f) (when required [:span.field-req {:aria-hidden true} "\u00a0*"])
           (when (:personal f) [:span.field-personal {:title (t :ui/field-personal-about)} (t :ui/field-personal)])]
          (when (seq lines) [info (str id "-tip") (t :ui/field-about {"{name}" name}) lines])]
         (cond
           (and (:upload f) upload)
           ^{:key name} [upload-input id f v put upload on-why]
           (= "boolean" base)
           ^{:key k} [:input.field-input {:id id :type "checkbox" :checked (true? v)
                                          :on-change #(put (.. % -target -checked))}]
           (seq enum)
           ^{:key k} [:select.field-input {:id id :value (if (nil? v) "" (str v)) :aria-required required
                                           :on-change #(let [s (.. % -target -value)]
                                                         (put (when (seq s) (some (fn [x] (when (= s (str x)) x)) enum))))}
                      [:option {:value ""} (t :ui/field-unset)]
                      (doall (for [x enum] ^{:key (str x)} [:option {:value (str x)} (label labels x)]))]
           ;; a list of enum values: one checkbox each, the list written in the
           ;; declaration's order (the write check still judges min / max items)
           (and (= "list" base) (seq item-enum))
           (let [on (set v)]
             ^{:key k} [:span.field-input.field-choices {:id id :role "group" :aria-label name}
                        (doall
                         (for [x item-enum]
                          ^{:key (str x)}
                          [:label.check [:input {:type "checkbox" :checked (contains? on x)
                                                 :on-change #(let [now (if (.. % -target -checked) (conj on x) (disj on x))]
                                                               (put (not-empty (filterv now item-enum))))}]
                           " " (label item-labels x)]))])
           ;; kept mounted across its own edits: its folds and the edit in hand stay
           (#{"map" "list"} base)
           ^{:key name} [:div.field-input.field-json {:id id}
                         [json-tree {:v (if (coll? v) v (if (= "list" base) [] {})) :put! put :x x
                                     :scope scope :where [:field name] :decl f :folded? true :on-why on-why}]]
           :else
           ^{:key k} [:input.field-input {:id id :type (case base ("integer" "number") "number" "text")
                                          :step (when (= "number" base) "any")
                                          :default-value (text-of f v)
                                          ;; an example, never the rules' notation (those are in the ⓘ); a NUMBER its
                                          ;; value type gives (money's 25000 on every amount) reads as a default — its
                                          ;; own only; a format's (a version, a date, an IBAN) stays the hint it is
                                          :placeholder (when-not (and (:value-example f) (#{"integer" "number"} base)) (some-> example str))
                                          :aria-required required
                                          :aria-invalid (boolean why)
                                          :aria-describedby (not-empty (str/join " " (remove nil? [(when (seq lines) (str id "-tip")) (when why (str id "-why"))])))
                                          :class (when why "bad")
                                          :on-key-down #(when (= "Enter" (.-key %)) (.blur (.-target %)))
                                          :on-input (fn [^js e]
                                                      (let [el (.-target e)]
                                                        (js/clearTimeout @timer)
                                                        (reset! timer (js/setTimeout #(when (.-isConnected el) (said! (judge el))) 150))))
                                          :on-blur #(commit! (.-target %))}])
         (when why [:span.field-why {:id (str id "-why") :aria-live "polite"} why])
         (when erased? [:span.field-why (t :ui/field-erased)])
         (when unsaved? [unsaved-mark unsaved?])
         ;; one problem at a time: once typed into, the live check alone says it — a wrong text
         ;; is not «empty» as well, a right one no longer has the problem of the value under it
         (when (and problem (not typed?)) [:span.field-problem (str/join "; " (map #(why-text % f) problem))])]))))

(defn addon-gaps
  "Problems the server's add-ons name (wiki/Flow.md § 14, E13), shown with
   the core's gaps: each its text, marked with the add-on's name, coloured by
   its severity; with `title-of` (fn [node-id] → title or nil), the node it
   is about, a link. Nothing when there are none."
  [ps & [title-of]]
  (when (seq ps)
    [:ul.node-gaps.addon-gaps
     (doall
      (for [[i {:keys [addon text severity node]}] (map-indexed vector ps)]
        ^{:key i}
        [:li {:class (str "addon-" severity)}
         (when (and title-of node)
           [:<> [:a {:href (str "#/c/" (js/encodeURIComponent node))} (or (title-of node) node)] " — "])
         text [:span.muted " · " (t :ui/addon-from {"{addon}" addon})]]))]))

(defn shown-value
  "A stored value as a reader sees it, read-only: a personal value's vault
   reference (E14) read for this viewer («…» while asked, the erased mark
   once gone), a signed-in person's id («u-…», an engine's «who started the
   case») by their name (`sync/person-name`), anything else as text."
  [node v]
  (if (typing/vault-ref? v)
    (let [got (sync/personal @store/current node v)]
      (cond (nil? got) "…" (= ::sync/erased got) (t :ui/field-erased) :else (str got)))
    (cond (and (string? v) (re-matches #"u-[0-9a-f]{16}" v)) (sync/person-name @store/current node v)
          (string? v) v
          (number? v) (i18n/num v)
          :else (js/JSON.stringify (clj->js v)))))

(defn shown-text
  "Field `f`'s value `v` as a reader reads it: an enum value by its label,
   a yes/no in words, a list item by item, the rest as `shown-value` says."
  [node f v]
  (cond (boolean? v) (t (if v :ui/field-yes :ui/field-no))
        (and (sequential? v) (seq (:item-labels f))) (str/join ", " (map #(label (:item-labels f) %) v))
        (and (some? v) (seq (:labels f))) (label (:labels f) v)
        ;; in the reader's format, an integer field without a fraction (no currency: none is declared)
        (number? v) (i18n/num v (= "integer" (:base f)))
        :else (shown-value node v)))

(defn shown-row
  "Field `f` with its value `v`, read only — its label and the value as text,
   no input (a viewer, a demo's original, the graph as it stood, a field an
   engine writes)."
  [node f v]
  [:div.field-row.field-shown {:data-field (:name f)}
   [:span.field-name (field-label f)]
   [:span.field-value (shown-text node f v)]])

(defn form
  "Every field of `fields` (typing/describe's), values from `props`, `put`
   (fn [name value-or-nil]), `problems` {name [reason]} (typing/node-problems).
   `opts` {:scope the popup's node, :x (fn [name path rm]) a guarded removal
   inside a map or list field, :unsaved the names held «not saved», :on-why
   (fn [name words-or-nil]) what stands in a field and was not taken (a form
   whose values wait to be sent is `held`, which keeps it), :read-only? every field's value shown as text, no input
   :upload where a file field's file goes — `upload!`'s {client url headers},
   the field's name added as X-Field}. A field a
   client writes (`:written-by`, the engine's — Flow's state, initiator,
   release) is never a person's input: its value shown, absent while unset."
  [fields props put problems & [{:keys [scope x unsaved on-why upload read-only?]}]]
  [:div.fields-form
   (for [f fields :let [n (:name f) v (get props n) shown? (or read-only? (:written-by f))]
         :when (or (not shown?) (some? v))]
     (if shown?
       ^{:key n} [shown-row scope f v]
       ^{:key n} [field-row f v #(put n %) (get problems n)
                  {:scope scope :x (when x (partial x n)) :unsaved? (get unsaved n) :on-why (when on-why (partial on-why n))
                   :upload (when upload (assoc-in upload [:headers "x-field"] n))}]))])

;; --- a form whose values WAIT to be sent ----------------------------------------------
;; (2026-12-25) A dialog, a part, a task card, a proposal hold their values until a
;; button sends them, and a text typed wrong never becomes a value: the older one
;; stayed under it and went out — a decision of 50 000 while the screen said 500 000.
;; So such a form is `held`, never `form` with a `put` of its own: the words stay
;; beside the values, and who sends judges both (`with-typed`), the field in hand
;; taken first (`commit-typed!`).

(declare at)

(defn held
  "`form` over the item at `path` of atom `st` ([]: all of it): its values in
   `:props`, and in `:whys` {name words} what stands in a field and was not
   taken. A put answers nil: nothing written, nothing to take back."
  [fields st path problems & [opts]]
  (let [path (vec path)
        change! (fn [f] (swap! st #(if (some? (get-in % path)) (at % path f) %)) nil)
        over (fn [k n v] (fn [it] (let [m (store/with-props (get it k) {n v})] (if (or (seq m) (= :props k)) (assoc it k m) (dissoc it k)))))]
    [form fields (:props (get-in @st path)) (fn [n v] (change! (over :props n v))) problems
     (assoc opts :on-why (fn [n w] (change! (over :whys n w))))]))

(defn settled
  "Held item `it`, and every item inside it, without what stands typed and was
   not taken (`:whys`; a reference's search, loretile.parts' `:typed`): a form
   shown anew (a page left, a draft kept or resumed) shows the values held."
  [it]
  (walk/postwalk #(cond-> % (and (map? %) (contains? % :props)) (dissoc :whys :typed)) it))

(defn with-typed
  "`problems` ({name [reason]}) of values held, judged with what stands typed
   over them (`whys`, `held`'s) in the fields `names`: {:fields problems :bad
   {name words}}, empty when all fit. A field typed wrong is `:bad` alone — its
   value never came, the older one is not judged; one emptied though required
   is missing, whatever it held."
  [problems whys names]
  (let [said (select-keys whys names)
        gone (set (keep (fn [[n w]] (when (= w (t :ui/fc-required)) n)) said))
        bad (into {} (remove (comp gone key)) said)
        fps (into (apply dissoc problems (keys bad)) (for [n gone] [n [{:rule "required"}]]))]
    (cond-> {} (seq fps) (assoc :fields fps) (seq bad) (assoc :bad bad))))

(defn stops-line
  "What stops a form (`with-typed`'s) in one line, by the labels of its
   `fields` and in their order: the ones to fill, the ones to correct."
  [fields {fps :fields :keys [bad]}]
  (let [missing? (fn [{n :name}] (boolean (some #(= "required" (:rule %)) (get fps n))))
        {missing true wrong false} (group-by missing? (filter (fn [{n :name}] (or (contains? fps n) (contains? bad n))) fields))
        names #(str/join ", " (map field-label %))]
    (not-empty (str/join " " (cond-> []
                               (seq missing) (conj (t :ui/add-fill {"{fields}" (names missing)}))
                               (seq wrong) (conj (t :ui/add-fix {"{fields}" (names wrong)})))))))

(defn commit-typed!
  "The field in hand gives up its value, as it does when it loses the focus —
   before a held form is read: a mouse moves the focus to the button by
   itself, a tap on some phones or a script does not."
  []
  (when-let [^js el js/document.activeElement]
    (when (.matches el "input, textarea, select") (.blur el))))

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

(def base-order "The bases in the order a choice offers them." ["text" "integer" "number" "boolean" "date-time" "list" "map" "type-ref"])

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

(def ^:private holder-field-kinds
  "Model problems whose detail is [holder field] (typing/problems' second
   and third rounds)."
  #{:narrows-nothing :loosens-required :loosens-nullable :widens-enum :lowers-min :raises-max :retypes :adds-field
    :empty-enum :min-above-max :enum-breaks-a-limit :bad-identity :unknown-value :value-type-cycle})

(defn problem-at
  "Where model problem `pr` (typing/problems') is: [holder field-or-nil] —
   the type, interface, value type or relation (its id as text) and the
   field, read from its detail."
  [{:keys [error detail]}]
  (let [[a b] detail]
    (cond (= :two-owners error) [(str (first b)) (str a)]
          (and (string? a) (str/includes? a ".")) (let [[h f] (str/split a #"\." 2)] [h f])
          (and (holder-field-kinds error) (string? b)) [(str a) b]
          :else [(str a) nil])))

(defn- not-a-declaration? "A field written as a bare value, not `{\"value\" …}`?" [{:keys [error detail]}]
  (and (= :bad-declaration error) (= "a declaration is an object" (last detail))))

(defn explained
  "Model problem `pr` for a reader in the app's language: {:at [holder field]
   :fix how to fix it :rule the principle it breaks :principle its id}
   (loretile.design, in the page's language). A field written as a bare
   value (typing's «a declaration is an object») reads plainly: choose its
   value type."
  [pr]
  (cond-> (merge {:at (problem-at pr) :fix (str (some-> (:error pr) name) " " (str/join " · " (map str (:detail pr))))}
                 (design/explain pr @i18n/locale))
    (not-a-declaration? pr) (assoc :fix (t :ui/decl-needs-type))))

(defn written-words
  "What declaration `d` (string keys, as stored) breaks of itself, given its
   base — min above max, an example its own rules refuse, a label for a value
   it does not allow (typing/written-problems) — as the fix in words, each
   with its kind; empty when it holds."
  [d base]
  (vec (for [pr (typing/written-problems (typing/->decl d) base "")]
         [(:error pr) (:fix (design/explain pr @i18n/locale))])))

(defn- decl-body
  "What a declaration of `base` takes beyond its value: allowed values with
   their labels, a list's or a map's item type, limits, a pattern, a
   description — what it states shown, the rest folded under «more»; each
   input under its short label. Limits and the example are checked while
   typed against the declaration as it would become (`written-words`, the
   ontology's own rule: min not above max, an example that fits): a red line
   says why and nothing is written until it holds — then what was typed is
   written at once. `save!` gets the declaration changed."
  [_ _ _ _]
  (let [draft (r/atom {})]
    (fn [d base vts save!]
      (let [num (fn [s] (when s (let [n (js/Number s)] (when-not (js/isNaN n) n))))
            ex-of #(if (and % (#{"integer" "number"} base) (not (js/isNaN (js/Number %)))) (js/Number %) %)
            would (reduce-kv put-key d @draft)
            why (written-words would base)
            bad? (fn [k] (some (fn [[kind]] (case kind :crossed-limits (#{"min" "max"} k) :example-misfit (= "example" k) false)) why))
            ;; typed: kept as a draft; on blur the whole draft is written once the declaration holds
            commit! #(let [w (reduce-kv put-key d @draft)]
                       (when (and (empty? (written-words w base)) (not= w d)) (save! w)))
            live (fn [k cap ph conv & [type]]
                   [:label.decl-cap-in {:class (when (bad? k) "bad")}
                    [:span.decl-cap cap]
                    [:input {:class (str "decl-" k (when (bad? k) " bad")) :placeholder ph :aria-label cap
                             :aria-invalid (boolean (bad? k))
                             :default-value (let [v (get d k)] (if (nil? v) "" (str v)))
                             :type (or type "text") :step (when (= "number" type) "any")
                             :on-key-down enter-blurs
                             :on-input #(swap! draft assoc k (conv (not-empty (str/trim (.. % -target -value)))))
                             :on-blur commit!}]])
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
                     ;; min / max: a text's length, a list's items, a number's value
                     (when (#{"text" "integer" "number" "list"} base)
                       [(or (get d "min") (get d "max")) ^{:key "limits"}
                        [:div.decl-limits
                         [:span.decl-limits-of (t (case base "text" :ui/decl-length "list" :ui/decl-count :ui/decl-range))]
                         (live "min" (t :ui/decl-min) nil num "number")
                         (live "max" (t :ui/decl-max) nil num "number")]])
                     (when (= "text" base)
                       [(get d "pattern") ^{:key "pattern"}
                        [:label.decl-cap-in [:span.decl-cap (t :ui/decl-pattern-cap)]
                         [text-in "decl-pattern" (t :ui/decl-pattern) (get d "pattern") #(save! (put-key d "pattern" %))]]])
                     ;; shown as the form's placeholder and in its ⓘ (a number kept a number)
                     (when (#{"text" "integer" "number" "date-time"} base)
                       [(some? (get d "example")) ^{:key "example"}
                        (live "example" (t :ui/decl-example-cap) (t :ui/decl-example) ex-of)])
                     [(get d "description") ^{:key "desc"}
                      [:label.decl-cap-in [:span.decl-cap (t :ui/decl-description)]
                       [text-in "decl-desc" (t :ui/decl-description-ph) (get d "description") #(save! (put-key d "description" %))]]]])
            stated (keep #(when (first %) (second %)) parts)
            unstated (keep #(when-not (first %) (second %)) parts)]
        [:div.decl-more
         stated
         (when (seq unstated)
           [:details.decl-extra
            [:summary (t :ui/decl-more)]
            [:div.decl-more unstated]])
         (when (seq why)
           [:p.decl-problem.decl-live {:aria-live "polite"} (str/join "; " (map second why))])]))))

(def decl-key-names
  "The keys a declaration takes (typing's), in the order «+ add key» offers them."
  ["value" "required" "nullable" "enum" "labels" "pattern" "min" "max" "items" "values" "fields" "distinct" "description" "example" "search" "implements" "kinds" "personal" "retention" "written-by"])

(def ^:private decl-key-words
  "A declaration key as the tree's key column and «+ add key» name it (novice
   walk 2026-12-11: «required: true» read as raw English JSON)."
  {"value" :ui/decl-type "required" :ui/field-required "nullable" :ui/decl-k-nullable
   "enum" :ui/decl-k-enum "labels" :ui/decl-k-labels "pattern" :ui/decl-pattern-cap
   "min" :ui/decl-min "max" :ui/decl-max "items" :ui/decl-items "values" :ui/decl-values
   "fields" :ui/decl-k-fields "distinct" :ui/decl-k-distinct "description" :ui/decl-description
   "example" :ui/decl-example-cap "search" :ui/decl-k-search
   "implements" :ui/decl-k-implements "kinds" :ui/decl-k-kinds
   ;; wiki/Flow.md § 14: E14, E8
   "personal" :ui/decl-k-personal "retention" :ui/decl-k-retention "written-by" :ui/decl-k-written-by})

(def ^:private search-modes
  "How a field is found (typing's `search`), in words."
  [["words" :ui/decl-search-words] ["meaning" :ui/decl-search-meaning] ["none" :ui/decl-search-none]])

(def ^:private decl-flags #{"required" "nullable" "distinct" "personal"})

(defn- decl-path?
  "Is the object at `path` of a `fields` value a declaration: a field's
   ([name]), an item's or a value's (… items / values), a nested field's
   (… fields name)?"
  [path]
  (let [n (count path)]
    (or (= 1 n)
        (and (> n 1) (#{"items" "values"} (peek path)))
        (and (> n 2) (= "fields" (nth path (- n 2)))))))

(defn- key-default
  "A declaration key's first value when «+ add key» adds it to `d`: a flag
   true, a limit that keeps min ≤ max, one allowed value of its base."
  [d k]
  (let [num? (#{"integer" "number"} (get d "value"))]
    (case k
      ("required" "nullable" "distinct" "personal") true
      "retention" "erasable"
      "min" (if (number? (get d "max")) (min 0 (get d "max")) 0)
      "max" (if (number? (get d "min")) (max 0 (get d "min")) 0)
      "enum" [(if num? 0 "")]
      ("labels" "fields") {}
      ("items" "values" "value") "text"
      ;; how it is found: what its kind would choose anyway, made explicit to be changed
      "search" "words"
      "")))

(declare refused-vals)

(defn- as-key
  "What choosing field `n` as the type's key also writes, in the same change:
   a key is required and never null (typing's :bad-identity), so the field —
   its own declaration, or a narrowing of the one an interface brings — is
   made so; nothing when it already is. `eff` the calculated fields."
  [fields eff n]
  (let [own (get fields n)
        e (or (some #(when (= n (:name %)) %) eff)
              {:required (true? (get own "required")) :nullable (true? (get own "nullable"))})]
    (when-not (and (:required e) (not (:nullable e)))
      {"fields" (assoc fields n (cond-> (assoc (if (map? own) own {}) "required" true)
                                  true (dissoc "nullable")
                                  (:nullable e) (assoc "nullable" false)))})))

(defn decl-tree
  "The fields an ontology graph's type, interface or relation declares — its
   `fields` property — as the JSON tree (`json-tree`; Denis 2026-12-04: «keep
   the JSON editor»), schema-aware through its hook: a declaration's `value`
   is a choice of the bases (in words) and the graph's value types `vts`
   [{:id :label}]; «+ add key» in a declaration offers the keys it takes;
   each field's model problems (typing/declaration-problems — min above max,
   an example that does not fit, an unknown key … — and those `problems`,
   the model check's, names for it) in words under its row. `put!` (fn
   [properties]) writes and returns the write's answer: a refusal keeps the
   tree as stored, the refused value's problems shown. `p` is the profile
   (its value types), `own` the holder's id, `eff` the calculated fields (the
   ones its interfaces bring are named under the tree), `x` (fn [path rm]) a
   guarded removal; a type also chooses its key field (`identity`), made
   required by the same write (`as-key`). `explain` (fn [err]) words a
   refusal the tree has no words of its own for."
  [{:keys [fields eff vts identity? own put! x p problems explain read-only?] idf :identity}]
  (let [fields (if (map? fields) fields {})
        decl-key? (fn [path] (and (seq path) (decl-path? (pop path))))
        ;; `put-v!`, never `set!`: in ClojureScript `(set! x)` is the assignment special
        ;; form, whatever a local is called — the flags below wrote NOTHING (public issue #15)
        hook {:value-of (fn [path v put-v!]
                          (cond
                            (and (= "value" (peek path)) (decl-key? path) (or (nil? v) (string? v)))
                            [type-select "json-value-select" v vts nil put-v!]
                            ;; how it is found: a choice in words
                            (and (= "search" (peek path)) (decl-key? path) (string? v))
                            [:select.json-search-select {:value v :aria-label (t :ui/decl-k-search)
                                                         :on-change #(put-v! (.. % -target -value))}
                             (for [[m k] search-modes] ^{:key m} [:option {:value m} (t k)])]
                            ;; a flag (required, nullable, distinct): a checkbox, never «true»
                            (and (decl-flags (peek path)) (decl-key? path) (boolean? v))
                            [:input.json-flag {:type "checkbox" :checked v :aria-label (t (decl-key-words (peek path)))
                                               :on-change #(put-v! (.. % -target -checked))}]))
              ;; read only: a declaration's value type and search mode in words
              :value-text (fn [path v]
                            (when (and (decl-key? path) (string? v))
                              (case (peek path)
                                ("value" "items" "values") (if (typing/base-types v) (i18n/enum-label "base" v) (or (some #(when (= v (:id %)) (:label %)) vts) v))
                                "search" (some (fn [[m k]] (when (= m v) (t k))) search-modes)
                                nil)))
              ;; a declaration's keys in words; the key itself stays its tooltip
              :key-label (fn [path] (when (decl-key? path) (some-> (decl-key-words (peek path)) t)))
              ;; a new key here is a field (the type's own, a record's nested one)
              :add-label (fn [path] (when (or (empty? path) (and (= "fields" (peek path)) (decl-path? (pop path)))) (t :ui/decl-add)))
              ;; the keys its base takes (a value type's, a narrowing's: all of them)
              :keys-of (fn [path]
                         (when (decl-path? path)
                           (let [b (get (get-in fields path) "value")
                                 off (case b
                                       "text" #{"items" "values" "fields"}
                                       ("integer" "number") #{"items" "values" "fields" "pattern"}
                                       ("boolean" "date-time") #{"items" "values" "fields" "pattern" "min" "max" "enum" "labels"}
                                       "list" #{"values" "fields" "pattern"}
                                       "map" #{"items" "pattern" "enum" "labels"}
                                       "type-ref" #{"items" "values" "fields" "pattern" "min" "max" "enum" "labels"}
                                       #{})
                                 ;; a type-ref's own constraints, on a type-ref only
                                 off (cond-> off (and b (not= "type-ref" b)) (into ["implements" "kinds"]))]
                             (remove off decl-key-names))))
              :key-default (fn [path k] (key-default (get-in fields path) k))
              ;; a new field (or a nested one) is a declaration from the start
              ;; (a field named `fields` is a declaration: a new key there is one of ITS keys)
              :new-value (fn [path] (when (or (empty? path) (and (= "fields" (peek path)) (decl-path? (pop path)))) {"value" "text"}))
              :open-default (fn [path] (= 1 (count path)))
              :under (fn [value path]
                       (when (= 1 (count path))
                         (let [n (first path)
                               mine (typing/declaration-problems p (get value n) n)
                               stored (filter #(= [own n] (problem-at %)) problems)]
                           (for [pr (concat mine stored)
                                 :let [{:keys [fix]} (explained pr) [_ k why] (:detail pr)]]
                             (str fix (when (and (#{:bad-declaration :unknown-declaration-key} (:error pr)) (string? k) (not (not-a-declaration? pr)))
                                        (str " (" k (when (string? why) (str ": " why)) ")")))))))}]
    [:div.decls.decl-tree
     [json-tree {:v fields :put! #(put! {"fields" %}) :scope own :where [:decl own] :hook hook :x x :explain explain :read-only? read-only?}]
     ;; the fields its interfaces bring, which it does not narrow
     (when-let [up (seq (remove #(or (contains? fields (:name %)) (= [own] (:origin %))) eff))]
       [:p.muted.decl-inherited
        (t :ui/decl-from-interfaces
           {"{fields}" (str/join ", " (for [{:keys [name value base origin]} up]
                                        (str name " — " (if (typing/base-types value) (i18n/enum-label "base" base) value)
                                             " (" (str/join ", " origin) ")")))})])
     (cond
       (and identity? read-only?)
       (when idf [:p.decl-identity [:span (t :ui/decl-identity)] " " [:span.decl-identity-value idf]])
       identity?
       [:label.decl-identity {:title (t :ui/decl-identity-hint)}
        [:span (t :ui/decl-identity)]
        [:select.decl-identity-select {:value (or idf "")
                                       :on-change #(let [n (not-empty (.. % -target -value))]
                                                     (store/after! (put! (cond-> {"identity" n} n (merge (as-key fields eff n))))
                                                                   (fn [err] (when (nil? err) (swap! refused-vals dissoc [own [:decl own]])))))}
         [:option {:value ""} (t :ui/decl-identity-none)]
         (for [n (sort (distinct (concat (keys fields) (map :name eff) (when idf [idf]))))]
           ^{:key n} [:option {:value n} n])]])]))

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
    (#{"text" "integer" "number" "date-time"} base) (conj "example")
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
;; (2026-12-03, redrawn the same day) A value holding an object or a list —
;; a free property, a JSON text, a typed field of base map or list — read
;; like JSON: keys and values coloured by kind, no input until one is
;; clicked, the kind a small badge with a menu, row actions on hover. Every
;; edit writes the WHOLE value back in one change. «{ }» shows raw JSON.

;; the popup's node and the paths toggled in it ([where path] open, [where []]
;; folded, [where :raw]) — another node starts over
(defonce ^:private opened (r/atom {:at nil :on #{}}))

(defn- toggled? [o scope k] (and (= scope (:at o)) (contains? (:on o) k)))

(defn- toggle! [scope k]
  (swap! opened (fn [{:keys [at on]}]
                  (let [on (if (= at scope) on #{})]
                    {:at scope :on (if (on k) (disj on k) (conj on k))}))))

(defn- open! [scope k]
  (swap! opened (fn [{:keys [at on]}] {:at scope :on (conj (if (= at scope) on #{}) k)})))

(def json-kinds "The kinds a value can be switched to." ["text" "number" "yes-no" "empty" "object" "list"])

(def ^:private glyph {"text" "abc" "number" "123" "yes-no" "✓" "empty" "∅" "object" "{}" "list" "[ ]"})

(defn json-kind [v]
  (cond (map? v) "object" (sequential? v) "list" (string? v) "text"
        (number? v) "number" (boolean? v) "yes-no" :else "empty"))

(defn json-in-text
  "A text that holds a JSON object or list (trimmed, it starts with { or [
   and parses), as that value; else nil — it stays a plain text."
  [v]
  (when (string? v)
    (let [s (str/trim v)]
      (when (re-find #"^[\[{]" s)
        (try (let [x (js->clj (js/JSON.parse s))] (when (coll? x) x)) (catch :default _ nil))))))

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

(defn- preview "A folded object's first keys «{ a, b }», a list's length «[ items: 3 ]»." [v]
  (if (map? v)
    (str "{ " (if (seq v)
                (let [ks (sort (keys v))] (str (str/join ", " (take 3 ks)) (when (> (count ks) 3) ", …")))
                (t :ui/json-none)) " }")
    (str "[ " (t :ui/json-items {"{n}" (count v)}) " ]")))

(defn- menu
  "A small menu under its button: `items` [[glyph label f]]. role=menu, the
   first item focused, ↑↓ move, Escape (focus back to the button) or a press
   outside closes (`close!`)."
  [close! _]
  (let [box (atom nil) back (atom nil)
        out (fn [^js e] (let [x (.-target e)]
                          (when-not (or (some-> @box (.contains x)) (some-> @back (.contains x))) (close!))))]
    (r/create-class
     {:component-did-mount (fn []
                             (reset! back (some-> @box .-previousElementSibling))   ; its button
                             (some-> @box (.querySelector "button") .focus)
                             (js/document.addEventListener "pointerdown" out true))
      :component-will-unmount #(js/document.removeEventListener "pointerdown" out true)
      :reagent-render
      (fn [close! items]
        [:div.json-menu {:role "menu" :ref #(reset! box %)
                         :on-key-down (fn [^js e]
                                        (case (.-key e)
                                          "Escape" (do (.preventDefault e) (.stopPropagation e) (close!) (some-> @back .focus))
                                          ("ArrowDown" "ArrowUp")
                                          (let [bs (vec (array-seq (.querySelectorAll @box "button")))
                                                i (.indexOf bs js/document.activeElement)
                                                j (mod (+ i (if (= "ArrowDown" (.-key e)) 1 -1)) (count bs))]
                                            (.preventDefault e) (.focus (bs j)))
                                          nil))}
         (for [[g label f k] items]
           ^{:key label}
           [:button.json-menu-item {:role "menuitem" :data-k k :on-click #(do (close!) (f))}
            [:span.json-menu-g {:aria-hidden true} g] [:span label]])])})))

(defn- edit-in
  "A key or a value being edited: focused, its text selected; Enter or blur
   saves (`save!` gets the text), Escape cancels. `done!` ends the edit.
   `hints` (optional): words offered as it is typed (a datalist)."
  [text label save! done! & [hints]]
  [:<>
  (when (seq hints)
    [:datalist {:id "json-ed-hints"} (for [h hints] ^{:key h} [:option {:value h}])])
  [:input.json-ed {:default-value text :auto-focus true :spell-check false :aria-label label
                   :list (when (seq hints) "json-ed-hints")
                   :on-focus #(.select (.-target %))
                   :on-key-down (fn [^js e]
                                  (case (.-key e)
                                    "Enter" (do (.preventDefault e) (.blur (.-target e)))
                                    "Escape" (do (.preventDefault e) (.stopPropagation e)
                                                 (set! (.. e -target -dataset -cancel) "1") (.blur (.-target e)))
                                    nil))
                   :on-blur (fn [^js e] (let [el (.-target e)]
                                          (done!)
                                          (when-not (= "1" (.. el -dataset -cancel)) (save! (.-value el)))))}]])

(declare tree-rows)

(defn- ro-fold
  "A fold toggle a read-only panel keeps: no <button> (the read-only rule
   hides every one), a role=button span that Enter and Space flip."
  [tag label open? flip! & kids]
  (into [tag {:role "button" :tab-index 0 :aria-label label :title label :aria-expanded open?
              :on-click flip!
              :on-key-down #(when (#{"Enter" " "} (.-key %)) (.preventDefault %) (flip!))}]
        kids))

(defn- entry-row
  "One key or item at `path` holding `v`; `n` the list's length (nil in an object)."
  [{:keys [o scope where root write! x taken! ed edit! mn menu! hook ro?] :as cx} path v n]
  (let [k (peek path) up (pop path) depth (dec (count path))
        kind (json-kind v) coll (coll? v)
        ;; a tap flips what the caller opens by default (a declaration: open)
        open? (and coll (not= (boolean (some-> (:open-default hook) (apply [path]))) (toggled? o scope [where path])))
        set-v! #(write! (assoc-in root path %))
        flip! #(toggle! scope [where path])
        editing (when (= path (first ed)) (second ed))
        done! #(edit! nil nil)
        close! #(menu! nil)
        kind-name (i18n/enum-label "json-kind" kind)
        parent (get-in root up root)
        more (if n
               (cond-> []
                 (pos? k) (conj ["↑" (t :ui/json-up) #(write! (json-swap root up k (dec k)))])
                 (< k (dec n)) (conj ["↓" (t :ui/json-down) #(write! (json-swap root up k (inc k)))])
                 true (conj ["⧉" (t :ui/json-duplicate)
                             #(write! (at root up (fn [xs] (let [xs (vec xs)] (into (conj (subvec xs 0 (inc k)) v) (subvec xs (inc k)))))))]))
               [["⧉" (t :ui/json-duplicate)
                 #(let [nk (loop [nk (str k "_copy")] (if (contains? parent nk) (recur (str nk "_")) nk))]
                    (write! (at root up (fn [m] (assoc m nk v)))))]])]
    [:<>
     (if ro?
     ;; read only (a viewer, a demo's original, the past, an include): text, no
     ;; button but the folds — the read-only CSS hides every button in a panel
     [:div.json-row {:role "treeitem" :aria-level (inc depth) :aria-expanded (when coll open?) :style {"--depth" depth}}
      (if coll [ro-fold :span.json-tw (t (if open? :ui/json-close :ui/json-open)) open? flip! (if open? "▾" "▸")] [:span.json-tw])
      (if n
        [:span.json-k.json-idx (str (inc k))]
        (let [w (some-> (:key-label hook) (apply [path]))]
          [:span.json-k {:title k :data-k k :class (when w "worded")} (or w k)]))
      [:span.json-colon ":"]
      (cond
        coll [:span.json-sum {:on-click flip!} (preview v)]
        :else (let [w (some-> (:value-text hook) (apply [path v]))]
                [:span.json-v {:class (if w "worded" (case kind "number" "num" "empty" "nul" "yes-no" "bool" "str"))}
                 (cond w w
                       (nil? v) (t :ui/json-kind-empty)
                       (boolean? v) (t (if v :ui/field-yes :ui/field-no))
                       :else (str v))]))
      [:span.json-at [:span.json-badge {:title (str (t :ui/json-kind) ": " kind-name)} (glyph kind)]]]
     [:div.json-row {:role "treeitem" :aria-level (inc depth) :aria-expanded (when coll open?) :style {"--depth" depth}}
      (if coll
        [:button.json-tw {:aria-label (t (if open? :ui/json-close :ui/json-open)) :title (t (if open? :ui/json-close :ui/json-open))
                          :on-click flip!} (if open? "▾" "▸")]
        [:span.json-tw])
      (cond n [:span.json-k.json-idx (str (inc k))]
            (= :key editing)
            [edit-in k (t :ui/json-key) #(let [nk (str/trim %)]
                                           (cond (or (str/blank? nk) (= nk k)) nil
                                                 (contains? parent nk) (taken! nk)
                                                 :else (write! (at root up (fn [m] (-> m (dissoc k) (assoc nk v)))))))
             done!
             (when-let [kf (:keys-of hook)] (remove #(contains? parent %) (kf up)))]
            :else (let [w (when-let [kl (:key-label hook)] (kl path))]
                    [:button.json-k {:title (if w (str k " · " (t :ui/json-edit)) (t :ui/json-edit)) :data-k k
                                     :class (when w "worded") :on-click #(edit! path :key)}
                     (or w k)]))
      [:span.json-colon ":"]
      (cond
        coll [:button.json-sum {:tab-index -1 :on-click flip!} (preview v)]
        ;; the caller's own control for this value (a declaration's `value`: a choice)
        (and (:value-of hook) ((:value-of hook) path v set-v!)) ((:value-of hook) path v set-v!)
        (= :value editing)
        [edit-in (if (nil? v) "" (str v)) (t :ui/prop-value)
         (fn [s] (case kind
                   "number" (let [s (str/trim s) x (js/Number s)] (when-not (or (str/blank? s) (js/isNaN x)) (set-v! x)))
                   "empty" (when-not (str/blank? s) (set-v! s))
                   (set-v! s)))
         done!]
        (= "yes-no" kind) [:button.json-v.bool {:title (t :ui/json-flip) :on-click #(set-v! (not v))} (str v)]
        :else [:button.json-v {:class (case kind "number" "num" "empty" "nul" "str") :title (t :ui/json-edit)
                               :on-click #(edit! path :value)}
               (if (nil? v) (t :ui/json-kind-empty) (str v))])
      [:span.json-at
       [:button.json-badge {:title (str (t :ui/json-kind) ": " kind-name) :aria-label (str (t :ui/json-kind) ": " kind-name)
                            :aria-haspopup "menu" :aria-expanded (= mn [path :kind])
                            :on-click #(menu! (when-not (= mn [path :kind]) [path :kind]))} (glyph kind)]
       (when (= mn [path :kind])
         [menu close! (for [kd json-kinds :when (not= kd kind)]
                        [(glyph kd) (i18n/enum-label "json-kind" kd)
                         #(do (when (#{"object" "list"} kd) (open! scope [where path]))
                              (set-v! (json-convert v kd)))])])]
      [:span.json-acts
       [:span.json-at
        [:button.json-more {:title (t :ui/json-more) :aria-label (t :ui/json-more) :aria-haspopup "menu"
                            :aria-expanded (= mn [path :more])
                            :on-click #(menu! (when-not (= mn [path :more]) [path :more]))} "⋯"]
        (when (= mn [path :more]) [menu close! more])]
       (x path v)]])
     ;; what the caller says of this entry (a declaration's model problems), in words
     (when-let [ws (when-let [u (:under hook)] (seq (u path)))]
       [:div.json-under {:style {"--depth" depth} :aria-live "polite"}
        (for [w ws] ^{:key w} [:span.json-problem w])])
     (when open? (tree-rows cx v path))]))

(defn- decl-at
  "The declaration (typing/describe's) of what sits at `path` inside a value
   declared by `d` — a list's item, a record's nested field, a map's value —
   or nil where nothing is declared."
  [d path]
  (reduce (fn [d k] (when d (cond (= "list" (:base d)) (:item d)
                                  (:nested d) (get (:nested d) k)
                                  :else (:entry d))))
          d path))

(defn- draft-value
  "A draft's value: what it typed read as `kind` — a number parsed (::bad
   when it is none), an object or a list empty — or `init` (the caller's
   value for a new key) while it is of that kind and nothing is typed."
  [kind text yes init]
  (let [s (str/trim (str text))]
    (if (and (some? init) (= kind (json-kind init)) (or (coll? init) (str/blank? s)))
      init
      (case kind
        "text" s
        "number" (let [n (js/Number s)] (if (or (str/blank? s) (js/isNaN n)) ::bad n))
        "yes-no" (boolean yes)
        "empty" nil
        "object" {}
        "list" []))))

(defn- draft-of
  "Draft `dr` of a new key or item under the object or list `v` at `path`,
   worked out: the declaration it meets (`d`; `closed?` a record whose
   fields are declared), its kind (the one picked, else the declaration's
   base, else the caller's value for that key — a declaration's known key,
   a new field — else text), the value it would write and what is wrong
   with it — the live check, before anything is written. `field?`: the
   caller's value for a new key there is a declaration (a new field of a
   declarations tree) — the draft is a name and a value type (`vtype`, text
   until chosen), written `{\"value\" vtype}`."
  [{:keys [decl hook]} v path {:keys [key text yes picked vtype]}]
  (let [obj? (map? v) k (str/trim (str key))
        cd (decl-at decl path)
        d (if obj? (if (:nested cd) (get (:nested cd) k) (:entry cd)) (:item cd))
        closed? (and obj? (some? (:nested cd)))
        init (when obj?
               (if (and (:keys-of hook) (some #{k} ((:keys-of hook) path)))
                 ((:key-default hook) path k)
                 (some-> (:new-value hook) (apply [path]))))
        field? (and (map? init) (contains? init "value") (:value-of hook) true)
        init (cond-> init (and field? vtype) (assoc "value" vtype))
        kind (if field? "object" (or picked (when d (base-kind (:base d))) (when (some? init) (json-kind init)) "text"))
        x (draft-value kind text yes init)
        ;; a declared number typed as text is still a number
        x (if (and d (#{"integer" "number"} (:base d)) (string? x)) (parse-number (:base d) x) x)
        typed? (or (seq k) (not (str/blank? (str text))))]
    {:obj? obj? :field? field? :k k :kind kind :value x :d d
     :empty? (if obj? (and (empty? k) (str/blank? (str text))) (and (#{"text" "number"} kind) (str/blank? (str text)) (nil? init)))
     :filled? (or (not (#{"text" "number"} kind)) (not (str/blank? (str text))))
     :problem (when typed?
                (cond (and obj? (empty? k)) (t :ui/json-key-needed)
                      (and obj? (contains? v k)) (t :ui/json-key-taken {"{key}" k})
                      (and closed? (seq k) (nil? d)) (t :ui/fc-unknown-field)
                      (and d (#{"text" "integer" "number" "date-time"} (:base d)) (not (coll? x)) (not (boolean? x)))
                      (check d (if (= ::bad x) (str/trim (str text)) (str x)))
                      (= ::bad x) (t :ui/fc-number)))
     :hints (when obj? (distinct (remove #(contains? v %) (concat (some-> (:keys-of hook) (apply [path])) (sort (keys (:nested cd)))))))}))

(defn- draft-row
  "The draft of a new key (a key and a value) or item (a value) under the
   object or list `v` at `path`: nothing is written until it is committed —
   Enter, ✓, or leaving it with a value — and then the WHOLE value once;
   Escape, ×, or leaving it empty drop it. The kind is chosen beside it,
   preselected (`draft-of`); what the live check or the server's refusal
   says stands under it, the draft kept. A new FIELD of a declarations
   tree (`draft-of`'s `field?`) is its name and its value type instead —
   no raw value, no kind."
  [{:keys [root write! draft draft-now draft! hook scope where decl]} v path]
  (let [{:keys [obj? field? kind value problem hints]} (draft-of {:decl decl :hook hook} v path draft)
        depth (count path)
        ;; read and changed as it stands now — keys typed faster than a render
        upd! (fn [m] (when-let [d (draft-now)] (draft! (merge (dissoc d :why) m))))
        commit! (fn [how]
                  (let [draft (draft-now)
                        {:keys [k value problem empty? filled?]} (draft-of {:decl decl :hook hook} v path draft)]
                  (cond
                    (or (nil? draft) (:pending draft)) nil   ; one write at a time
                    empty? (draft! nil)
                    (and (= how :blur) (or (not filled?) (= [k value] (:sent draft)))) nil   ; kept as it is
                    problem (draft! (assoc draft :why problem))
                    :else
                    (let [np (conj path (if obj? k (count v)))]
                      (draft! (assoc draft :pending true))
                      (write! (at root path #(if obj? (assoc % k value) (conj (vec %) value)))
                              (fn [err]
                                (if (some? err)
                                  (draft! (assoc draft :why (refusal-words err) :sent [k value]))
                                  (do (draft! nil)
                                      (when (and (coll? value) (not (some-> (:open-default hook) (apply [np]))))
                                        (open! scope [where np]))))))))))
        keys! (fn [^js e] (case (.-key e)
                            "Enter" (do (.preventDefault e) (commit! :enter))
                            "Escape" (do (.preventDefault e) (.stopPropagation e) (draft! nil))
                            nil))
        why (or (:why draft) problem)
        hid (str "json-draft-hints-" depth)]
    [:<>
     [:div.json-row.json-draft {:role "treeitem" :aria-level (inc depth) :style {"--depth" depth}
                                ;; leaving the row (not moving inside it) commits a draft with a value
                                :on-blur (fn [^js e] (let [to (.-relatedTarget e)]
                                                       (when-not (and to (.contains (.-currentTarget e) to)) (commit! :blur))))
                                :on-key-down keys!}
      [:span.json-tw]
      (if obj?
        [:<>
         (when (seq hints) [:datalist {:id hid} (for [h hints] ^{:key h} [:option {:value h}])])
         [:input.json-ed.json-draft-key {:default-value (:key draft) :auto-focus (str/blank? (:key draft)) :spell-check false
                                         :placeholder (t (if field? :ui/decl-name :ui/json-key))
                                         :aria-label (t (if field? :ui/decl-name :ui/json-key)) :list (when (seq hints) hid)
                                         :on-input #(upd! {:key (.. % -target -value)})}]]
        [:span.json-k.json-idx (str (inc (count v)))])
      [:span.json-colon ":"]
      (cond
        ;; a new field: its value type — the hook's own choice for a declaration's
        ;; `value` (a declaration sits at [… name]), text preselected
        field? ((:value-of hook) (conj path "" "value") (get value "value") #(upd! {:vtype (or % "text")}))
        (#{"text" "number"} kind)
        [:input.json-ed.json-draft-value {:default-value (:text draft) :spell-check false
                                          :auto-focus (or (not obj?) (not (str/blank? (:key draft))))
                                          :input-mode (when (= "number" kind) "decimal")
                                          :placeholder (t :ui/prop-value) :aria-label (t :ui/prop-value)
                                          :aria-invalid (boolean why)
                                          :on-input #(upd! {:text (.. % -target -value)})}]
        (= "yes-no" kind) [:input.json-draft-yes {:type "checkbox" :checked (boolean (:yes draft)) :aria-label (t :ui/prop-value)
                                                  :on-change #(upd! {:yes (.. % -target -checked)})}]
        :else [:span.json-v.nul (glyph kind)])
      (when-not field?
        [:select.json-draft-kind {:value kind :aria-label (t :ui/json-kind) :title (t :ui/json-kind)
                                  :on-change #(upd! {:picked (.. % -target -value)})}
         (for [kd json-kinds] ^{:key kd} [:option {:value kd} (str (glyph kd) " " (i18n/enum-label "json-kind" kd))])])
      [:button.json-draft-ok {:title (t :ui/json-draft-add) :aria-label (t :ui/json-draft-add) :on-click #(commit! :button)} "✓"]
      [:button.chip-x.json-draft-cancel {:title (t :ui/cancel) :aria-label (t :ui/cancel) :on-click #(draft! nil)}
       [icons/icon :close]]]
     (when why
       [:div.json-under {:style {"--depth" depth} :aria-live "polite"}
        [:span.json-problem.json-draft-why why]])]))

(defn- add-row
  "«+ add key» / «+ add item» under the object or list `v` at `path`: a
   DRAFT row opened (`draft-row`) — nothing is written until it is
   committed, so a constrained item or a closed record is never sent empty.
   A declaration's known keys: a menu, each added with its default (an
   empty text one as a draft), and «another key»."
  [{:keys [root write! edit! hook mn menu! draft!]} v path]
  (let [obj? (map? v)
        known (when-let [kf (and obj? (:keys-of hook))] (seq (remove #(contains? v %) (kf path))))
        open-draft! (fn [& [m]] (draft! (merge {:path path :key "" :text ""} m)))]
    [:div.json-add-row {:style {"--depth" (count path)}}
     (when known
       [:span.json-at
        [:button.json-add.json-add-known {:aria-haspopup "menu" :aria-expanded (= mn [path :add])
                                          :on-click #(menu! (when-not (= mn [path :add]) [path :add]))}
         (str "+ " (t :ui/json-add-key))]
        (when (= mn [path :add])
          [menu #(menu! nil)
           (concat (for [k known :let [dv ((:key-default hook) path k)]]
                     ["+" (or (some-> (:key-label hook) (apply [(conj path k)])) k) #(if (= "" dv)
                               (open-draft! {:key k})
                               (do (write! (at root path (fn [m] (assoc m k dv))))
                                   (when (number? dv) (edit! (conj path k) :value)))) k])
                   [["…" (t :ui/json-other-key) open-draft!]])])])
     (when-not known
       [:button.json-add {:on-click #(open-draft! {})}
        (str "+ " (or (some-> (:add-label hook) (apply [path])) (t (if obj? :ui/json-add-key :ui/json-add-item))))])]))

(defn- tree-rows "The rows of the object or list `v` at `path`, open ones' rows under them." [cx v path]
  [:<>
   (if (map? v)
     (for [[k x] (sort-by key v)] ^{:key k} [entry-row cx (conj path k) x nil])
     (let [n (count v)] (for [[i x] (map-indexed vector v)] ^{:key i} [entry-row cx (conj path i) x n])))
   (cond (:ro? cx) nil
         (= path (:path (:draft cx))) ^{:key "draft"} [draft-row cx v path]
         :else [add-row cx v path])])

;; the last value refused per [node property] (`json-tree`'s :under shows its problems):
;; outside the component — a refusal remounts these inputs (store/taken-back) and the
;; words must outlive that; {:v refused :over the value stored then} — shown only while
;; that value is still the stored one (a write by any path — the raw text, another
;; tab — makes them stale), cleared when a write goes through (decl-tree's key choice too)
(defonce ^:private refused-vals (r/atom {}))
;; the open draft row per [node property] (`draft-row`: {:path :key :text :yes :picked
;; :why :sent}) — outside the component for the same reason: a refused draft stays
(defonce ^:private drafts (r/atom {}))

(defn json-tree
  "Any JSON object or list `v` as an editable tree. `put!` (fn [value]) writes
   the WHOLE new value and returns the write's answer (a refusal puts the
   tree back as stored; nil from the raw text removes). `text`: the stored
   text when `v` is JSON held in a text — edits are written back as compact
   JSON text, «make it an object» writes `v` itself. `x` (fn [path rm]) is a
   guarded removal's button, `rm` (fn [value-now] value-without-it); without
   one a × removes at once. `scope` is the popup's node (open folds are kept
   while it stays), `where` names the value within it, `decl` the
   declaration the value meets (a typed field's, typing/describe's): a new
   item or key is checked against what it declares there and takes its
   kind (`draft-row`). Renders the head (fold, preview,
   «{ }»), then `end` (the property's own ×), then the body — three cells of
   the caller's grid. `hook` (optional, a schema-aware caller): {:value-of
   (fn [path v put-v!]) its own control for a value, or nil; :keys-of (fn
   [path]) the keys an object there is known to take, offered by «+ add key»,
   and :key-default (fn [path k]) a new one's value; :new-value (fn [path])
   what «+ add key» puts under a new key there (else an empty text);
   :key-label (fn [path]) a key's words (the key itself its tooltip and
   `data-k`); :add-label (fn [path]) the words of «+ add key» there;
   :open-default (fn [path]) an object or list shown open; :under (fn [value path])
   words to show under an entry — asked of the value as stored and of the
   last one refused (kept until a write goes through)}. `folded?` — a
   node's value (a field, a free property): folded until opened, so a popup
   reads its heads, not every row; a declaration's tree opens.
   `read-only?` (a viewer, a demo's original, the graph as it stood, an
   include): keys and values as text — the hook's :key-label, and its
   :value-text (fn [path v]) for a value's words, booleans as yes / no —
   the kind glyph as text, the folds still fold (no <button>: the
   read-only CSS hides them all), no edit, kind, «⋯», × nor «+ add» row.
   `on-why` (fn [words-or-nil], a held form's): what stands here and is not in
   the value — JSON that does not read, a draft row not taken; such a draft
   goes with its form."
  [_]
  (let [gen (r/atom 0) bad (r/atom nil) ed (r/atom nil) mn (r/atom nil) unread (atom nil)]
    (fn [{:keys [v text put! x scope where end decl hook folded? explain read-only? on-why]}]
      (r/with-let [k [scope where] held? (some? on-why)]
      (let [o @opened why @bad e @ed m @mn tr (let [r (get @refused-vals [scope where])] (when (= v (:over r)) (:v r))) ; deref'd here, never inside a lazy `for`
            dr (get @drafts [scope where])
            raw? (and (not read-only?) (toggled? o scope [where :raw]))
            ;; `folded?` (a node's value): shown folded until opened — the popup reads the head, not every row
            open? (not= (boolean (not folded?)) (toggled? o scope [where []]))
            out #(if text (js/JSON.stringify (clj->js %)) %)
            stands! (fn [] (when on-why
                             (on-why (or @unread
                                         (when-let [d (get @drafts [scope where])]
                                           (let [{:keys [empty? problem]} (draft-of {:decl decl :hook hook} (get-in v (:path d)) (:path d) d)]
                                             (when-not empty? (or (:why d) problem (t :ui/fc-required)))))))))
            read! (fn [w] (reset! bad w) (reset! unread w) (stands!))   ; the raw text's: nil when it reads
            ;; `then` (optional) gets the write's answer too
            write! (fn [nv & [then]] (read! nil)
                     (when (not= nv v)
                       (store/after! (put! (out nv)) #(do (if (some? %)
                                                            ;; refused: put back as stored, and ALWAYS said why — a problem
                                                            ;; elsewhere in the ontology was silent here (issue #13)
                                                            (do (reset! ed nil) (swap! refused-vals assoc [scope where] {:v nv :over v}) (swap! gen inc)
                                                                ;; its own words for a misfit or a model problem; else the
                                                                ;; caller's (`explain`: the app's — bound data a change would break …)
                                                                (reset! bad (let [{:keys [error]} (if (= :server-refused (:error %)) (:detail %) %)]
                                                                              (or (when (and explain (not (#{:property-misfit :edge-misfit :bad-model} error))) (explain %))
                                                                                  (refusal-words %)))))
                                                            (swap! refused-vals dissoc [scope where]))
                                                          (when then (then %))))))
            hook (when hook
                   (cond-> hook
                     (:under hook) (assoc :under (fn [path] (distinct (concat ((:under hook) v path) (when tr ((:under hook) tr path))))))))
            ;; the removal built from the value as it stands when the ring closes
            rm-of (fn [path was] (fn [now] (if (string? now)
                                             (if-let [p (json-in-text now)] (js/JSON.stringify (clj->js (json-without-armed p path was))) now)
                                             (json-without-armed now path was))))
            cx {:o o :scope scope :where where :root v :write! write! :ed e :mn m :hook hook :decl decl :ro? read-only?
                :draft dr :draft-now #(get @drafts [scope where])
                :draft! #(do (swap! drafts (fn [ds] (if % (assoc ds [scope where] %) (dissoc ds [scope where])))) (stands!))
                :edit! (fn [path part] (reset! ed (when path [path part])))
                :menu! #(reset! mn %)
                :x (fn [path was]
                     [:span.json-x
                      (if x
                        (x path (rm-of path was))
                        [:button.chip-x {:title (t :ui/delete) :aria-label (t :ui/delete)
                                         :on-click #(write! (json-without v path))} [icons/icon :close]])])
                :taken! #(reset! bad (t :ui/json-key-taken {"{key}" %}))}]
        [:<>
         [:div.json-head
          (cond
            raw? [:span.json-summary.muted (preview v)]
            read-only? [ro-fold :span.json-fold (t (if open? :ui/json-close :ui/json-open)) open? #(toggle! scope [where []])
                        [:span.json-caret {:aria-hidden true} (if open? "▾" "▸")] [:span.json-summary (preview v)]]
            :else
            [:button.json-fold {:aria-expanded open? :title (t (if open? :ui/json-close :ui/json-open))
                                :on-click #(toggle! scope [where []])}
             [:span.json-caret {:aria-hidden true} (if open? "▾" "▸")] [:span.json-summary (preview v)]])
          (when text [:span.json-textmark {:title (t :ui/json-in-text-hint)} (t :ui/json-in-text)])
          (when-not read-only?
          [:button.json-raw-toggle {:class (when raw? "on") :aria-pressed raw?
                                    :title (t (if raw? :ui/json-as-tree :ui/json-as-text))
                                    :aria-label (t (if raw? :ui/json-as-tree :ui/json-as-text))
                                    :on-click #(do (read! nil) (toggle! scope [where :raw]))} "{ }"])]
         end
         (when (or raw? open?)
           ^{:key @gen}
           [:div.json-body
            (when (and text (not read-only?))
              [:button.json-make {:on-click #(store/after! (put! v) (fn [r] (when (some? r) (swap! gen inc))))}
               (t (if (map? v) :ui/json-make-object :ui/json-make-list))])
            (if raw?
              ^{:key (pr-str v)}
              [:textarea.json-raw {:default-value (or text (js/JSON.stringify (clj->js v) nil 2)) :aria-label (t :ui/prop-value)
                                   :spell-check false :rows 1
                                   :on-blur #(let [s (str/trim (.. % -target -value))]
                                               (if (str/blank? s)
                                                 (do (read! nil) (put! nil))
                                                 (let [p (try (js->clj (js/JSON.parse s)) (catch :default e {::bad (.-message e)}))]
                                                   (cond (and (map? p) (::bad p)) (read! (t :ui/prop-json-bad {"{why}" (::bad p)}))
                                                         ;; a held map or list shows one: a bare value would go unseen
                                                         (and on-why (not (coll? p))) (read! (t :ui/fc-invalid))
                                                         ;; a JSON text stays a text, as typed
                                                         text (do (reset! bad nil) (when (not= s (str/trim text)) (put! s)))
                                                         :else (write! p)))))}]
              [:div.json-tree {:role "tree" :aria-label (str (peek where))}
               (tree-rows cx v [])])
            (when why [:p.json-bad why])])])
      (finally (when held? (swap! drafts dissoc k)))))))
