(ns loretile.listing
  "The Graphs view's list pieces, shared by every list laid out like it — the
   Graphs view and #/processes (Denis 2026-12-24: «the layout exactly the same
   as the Graphs view»): chips with counts and a title search, the chip
   remembered in this browser, «nothing matches» with the way back, the
   row's «⋯» menu. The rows themselves are `.entity-row`s (app.css)."
  (:require [clojure.string :as str]
            [reagent.core :as r]
            [loretile.i18n :refer [t]]
            [loretile.store :as store]))

(defn remembered
  "An r/atom of the chip chosen in this browser under localStorage `key`, :all before."
  [key]
  (r/atom (or (try (some-> (js/localStorage.getItem key) keyword) (catch :default _ nil)) :all)))

(defn choose! "Chip `k` chosen: remembered under `key` (`store/write!`), then shown." [chosen key k]
  (when (store/write! key (name k)) (reset! chosen k)))

(defn filtered
  "`rows` through `filters` ([key label test]) and the title search `query`
   (`title-of` a row, case ignored) → {:counts {key n} :f the chip in force
   (a remembered one that passes nothing reads as :all) :rows}."
  [filters rows chosen query title-of]
  (let [counts (into {} (for [[k _ ok?] filters] [k (count (filter ok? rows))]))
        f (if (pos? (get counts chosen 0)) chosen :all)
        q (str/lower-case (str/trim (str query)))
        ;; a search under All looks through everything — what All leaves out by default too (a cases graph)
        ok? (if (and (= :all f) (seq q)) (constantly true) (nth (some #(when (= f (first %)) %) filters) 2))]
    {:counts counts :f f
     :rows (filter #(and (ok? %) (or (empty? q) (str/includes? (str/lower-case (str (title-of %))) q))) rows)}))

(defn filter-bar
  "The chips (a chip of 0 absent) and the title search."
  [filters {:keys [counts f on-choose query label]}]
  [:div.graph-filter
   [:div.filter-chips {:role "group" :aria-label label}
    ;; realised here: `t` reads the locale atom, a lazy seq warned and flashed English
    (doall (for [[k lk] filters :let [n (get counts k 0)] :when (pos? n)]
             ^{:key k}
             [:button.chip.filter-chip {:class (when (= k f) "on") :data-filter (name k) :aria-pressed (= k f)
                                        :on-click #(on-choose k)}
              (t lk) [:span.chip-n n]]))]
   [:input.graph-search {:type "search" :value @query :placeholder (t :ui/filter-search) :aria-label (t :ui/filter-search)
                         :on-change #(reset! query (.. % -target -value))}]])

(defn filter-none
  "A choice that hides everything says so (`words`), with the way back."
  [words query on-choose]
  [:p.muted.filter-none words " "
   [:button.link.filter-show-all {:on-click #(do (reset! query "") (on-choose :all))} (t :ui/filter-show-all)]])

(defn more-menu
  "A row's «⋯»: a native disclosure — no state to keep, the keyboard for free; Escape closes it (overlay/escape!)."
  [& items]
  [:details.more-menu
   [:summary {:title (t :ui/more) :aria-label (t :ui/more)} "⋯"]
   (into [:div.more-items] items)])
