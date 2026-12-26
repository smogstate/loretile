(ns loretile.i18n
  "UI strings, kintale shape: ru first (the product's voice), de/en
   secondary. One dictionary, split across two files so the editor and
   the chat can be translated side by side: i18n_ui.cljs (:ui/…) and
   i18n_chat.cljs (:chat/…). The current locale is a reagent atom, so
   every `(t …)` in a render re-runs when it changes — no reload.
   Persisted under `loretile-locale`, the key the landing uses too, so
   one choice follows the visitor across both pages."
  (:require [clojure.string :as str]
            [reagent.core :as r]
            [loretile.i18n-ui :as ui]
            [loretile.i18n-chat :as chat]
            [loretile.profile :as profile]))

(def locales [:ru :de :en])

(def dict (merge ui/strings chat/strings))

(def ^:private storage-key "loretile-locale")

(defn- pick []
  (let [saved (keyword (or (.getItem js/localStorage storage-key) ""))]
    (or (some #{saved} locales)
        (some (fn [l] (some #{(keyword (str/lower-case (subs (str l) 0 2)))} locales))
              (or (seq (.-languages js/navigator)) [(.-language js/navigator)]))
        :en)))

(defonce locale (r/atom (pick)))

;; shipped text follows the reader (profile/shown, profile/text): read through
;; the atom, so a render that shows it re-runs when the locale changes
(reset! profile/reader-locale #(name @locale))

(defn set-locale! [l]
  (reset! locale l)
  (.setItem js/localStorage storage-key (name l))
  (set! (.-lang js/document.documentElement) (name l)))

(declare plural)

(defn- counted
  "The words of `s` that follow a number: «{n} {n|time|times}» → «times» — the
   form the value of {n} asks for (`plural`: one|many in de and en, one|few|many
   in ru). The value may be written for a reader already («1 234»)."
  [s replacements]
  (str/replace s #"\{(\w+)\|([^{}]*)\}"
               (fn [[_ k forms]]
                 (plural (js/parseInt (str/replace (str (get replacements (str "{" k "}"))) #"\D" "") 10)
                         (str/split forms #"\|")))))

(defn t
  "Look up k for the current locale, falling back to :en, then to (str k)
   — a missing key shows up on screen, never crashes. Optional replacements
   {\"{n}\" 3} are substituted into the resolved string, the words that count
   them put in their form (`counted`)."
  [k & [replacements]]
  (let [entry (get dict k)
        s (or (get entry @locale) (get entry :en) (str k))]
    (if (seq replacements)
      (reduce (fn [acc [from to]] (str/replace acc from (str to))) (counted s replacements) replacements)
      s)))

(defn tk
  "t in the words of a graph's `kind` (:learning, :data, :ontology —
   `fold/graph-kind`): `k` with -data or -onto appended when the dictionary
   has it (an ontology falls back to the data words), else `k` itself —
   learning's words are the base keys."
  [kind k & [replacements]]
  (let [v #(let [kk (keyword (namespace k) (str (name k) %))] (when (contains? dict kk) kk))]
    (t (or (case kind :ontology (or (v "-onto") (v "-data")) :data (v "-data") nil) k) replacements)))

(defn lang-name
  "A content language code (\"ru\", \"fr\" …) named in the interface
   language, by the browser's own Intl.DisplayNames; the code itself when
   the browser cannot name it."
  [code]
  (let [c (str code)]
    (try (or (.of (js/Intl.DisplayNames. #js [(name @locale)] #js {:type "language"}) c) c)
         (catch :default _ c))))

(defn enum-label
  "Label for a closed-vocabulary keyword: (enum-label \"okind\" :diagram)
   → (t :ui/okind-diagram). Falls back to the bare name for unknowns."
  [prefix k]
  (let [key (keyword "ui" (str prefix "-" (name k)))]
    (if (contains? dict key) (t key) (name k))))

(defn plural
  "Russian has three forms picked by the last digit (teens excepted);
   de/en have two. `forms` = [one few many]."
  [n [one few many]]
  (if (= :ru @locale)
    (let [n (js/Math.abs n) d (mod n 10) h (mod n 100)]
      (cond (and (= d 1) (not= h 11)) one
            (and (<= 2 d 4) (not (<= 12 h 14))) few
            :else (or many few)))
    (if (= n 1) one (or few many))))

(defn tn
  "t for a counted thing: `ks` = [one few many] keys; {n} substituted."
  [n ks & [replacements]]
  (t (plural n ks) (merge {"{n}" (str n)} replacements)))

(defn num
  "Number `x` as the reader writes it — «250 000» ru, «250.000» de,
   «250,000» en (Intl.NumberFormat); `integer?` no fraction. Anything else as text."
  ([x] (num x false))
  ([x integer?]
   (if (and (number? x) (js/isFinite x))
     (.toLocaleString x (name @locale) (if integer? #js {:maximumFractionDigits 0} #js {}))
     (str x))))

(defn relative
  "Epoch ms `at` from now in the reader's words — «in 58 minutes», «3 hours ago»."
  [at]
  (let [s (/ (- at (js/Date.now)) 1000) a (js/Math.abs s)
        [n unit] (cond (< a 3600) [(/ s 60) "minute"] (< a 86400) [(/ s 3600) "hour"] :else [(/ s 86400) "day"])]
    (.format (js/Intl.RelativeTimeFormat. (name @locale) #js {:numeric "auto"}) (js/Math.round n) unit)))
