(ns loretile.palette
  "The command palette's state and its SUB-VIEWS (kintale's palette, Denis
   2026-12-22: «multi-level»): a command may open a list of its own —
   rows with their own filter — instead of running. The palette keeps a
   STACK of views above its menu: Enter on a row runs it or pushes the next
   view, Backspace on an empty filter (or «‹») pops one level, Escape closes.
   `ui/palette-view` draws a view; `ui/palette` the menu, which lists every
   view offered now as «Label ›».

   Adding a sub-view = adding a map: `(view! :id {…})` — see `view!`."
  (:refer-clojure :exclude [pop!])
  (:require [reagent.core :as r]))

(defonce open (r/atom false))   ; is the palette open (Ctrl+K)
(defonce stack (r/atom []))     ; the sub-views above the menu, ids — empty: the menu
(defonce ^:private views (atom []))

;; closed, it opens on its menu next time
(defonce ^:private stack-reset
  (add-watch open ::stack (fn [_ _ _ v] (when-not v (reset! stack [])))))

(defn view!
  "Declare sub-view `id` (again: replaced), as a map:
     :label (fn [] text) — its command in the menu, shown «label ›»
     :title (fn [] text) — its step in the breadcrumb (default: :label)
     :icon  an icon name for the menu row
     :when  (fn [] bool) — offered now (absent: always; absence, never disabled)
     :load  (fn []) — run on entering it (fetch what :rows reads)
     :rows  (fn [] rows) — nil while loading; a row is {:label :hint :on
            (the current one) :run (fn [])} or {:label :view <id>} (pushes it)
   e.g. (view! :act-as {:label #(t :ui/act-as) :when #(> (count (roles)) 1)
                        :rows #(for [r (roles)] {:label r :on (= r @acting) :run (fn [] (act-as! r))})})"
  [id m]
  (swap! views #(conj (vec (remove (fn [v] (= id (:id v))) %)) (assoc m :id id))))

(defn view-of [id] (some #(when (= id (:id %)) %) @views))

(defn offered "The views the menu lists now, in the order declared." []
  (filter #((or (:when %) (constantly true))) @views))

(defn open-at!
  "The palette, open straight at view `id` (the composer's /model)."
  [id]
  (reset! stack [id])
  (reset! open true))

(defn push! [id] (swap! stack conj id))
(defn pop! "One level up; from the first view, the menu." [] (swap! stack #(if (seq %) (pop %) %)))
