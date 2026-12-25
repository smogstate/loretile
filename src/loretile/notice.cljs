(ns loretile.notice
  "The app's notices (Denis 2026-12-24: «use the fancy snacks like the graph
   update ones … in the whole app»): one pill in the peer pills' look and
   column, bottom-right — a round icon by its KIND, an optional bold lead,
   the text, an optional action, a ×. One at a time, the latest wins.

   Kinds, each its icon and colour: :info (accent), :done (green), :warning
   (amber), :error (danger), :undo — an undoable change (accent). A warning
   or an error is an `alert`, the rest a polite `status`.

   Timing: 4 s, 8 s with an action or for a warning or an error; paused
   while hovered or focused; Escape closes it."
  (:require [reagent.core :as r]
            [loretile.i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.store :as store]))

(defonce current (r/atom nil))   ; {:n :kind :lead :text :action {:label :run :undo?} :at}
(defonce ^:private counter (atom 0))
(defonce ^:private held (atom false))   ; hovered or focused: no timer closes it

(def ^:private icon-of {:info :info :done :check-circle :warning :triangle-alert :error :circle-x :undo :undo})

(defn- alarm? [kind] (contains? #{:warning :error} kind))

(defn dismiss! [] (reset! current nil))

(defn- arm! [n ms]
  (js/setTimeout #(when (and (= n (:n @current)) (not @held)) (dismiss!)) ms))

(defn notice!
  "Show `{:kind :text :lead :action {:label :run}}`. A notice that follows an
   undoable change's «Changed · Undo» at once (its own words: «Removed»,
   «Topic added») keeps that undo."
  [{:keys [kind action] :as x}]
  ;; each notice owns its timer: the same text twice in a row was hidden early
  ;; by the FIRST one's timer (undo-check, 2026-11-20)
  (let [n (swap! counter inc)
        now (js/Date.now)
        kind (or kind :done)
        prev @current
        keep? (and (nil? action) (not (alarm? kind)) (:undo? (:action prev)) (< (- now (:at prev)) 1000))
        x (cond-> (assoc x :n n :at now :kind kind)
            keep? (assoc :kind :undo :action (:action prev)))]
    (reset! held false)
    (reset! current x)
    (arm! n (if (or (:action x) (alarm? kind)) 8000 4000))
    nil))

(defn view
  "The pill, in the peer pills' column (ui/peer-pills)."
  []
  (when-let [{:keys [n kind lead text action]} @current]
    (let [act? (and action (or (not (:undo? action)) (store/can-undo?)))
          release! #(do (reset! held false) (arm! n 3000))]
      ^{:key n}
      [:div.notice {:class (name kind) :role (if (alarm? kind) "alert" "status") :aria-live (if (alarm? kind) "assertive" "polite")
                    :on-mouse-enter #(reset! held true) :on-mouse-leave release!
                    :on-focus #(reset! held true) :on-blur release!
                    :on-key-down #(when (= "Escape" (.-key %)) (.stopPropagation %) (dismiss!))}
       [:span.notice-ico [icons/icon (icon-of kind)]]
       [:span.notice-body
        (when lead [:span.notice-lead lead " "])
        [:span.notice-text text]]
       ;; an «Undo» is offered only while there is something to undo — never «Nothing to undo»
       (when act? [:button.notice-act {:on-click #(do (dismiss!) ((:run action)))} (:label action)])
       [:button.notice-x {:aria-label (t :ui/close) :title (t :ui/close) :on-click dismiss!} [icons/icon :close]]])))
