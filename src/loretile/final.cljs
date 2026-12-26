(ns loretile.final
  "A BUTTON THAT DECIDES SOMETHING FOR GOOD (wiki/Code.md, «Two presses within
   half a second never decide two things»): the second press of a double one was
   meant for what stood there before — the wizard's last «Next» pressed twice
   decided «Reject», the shade beside the menu the card under it.

   ONE rest of 0.5 s for all of them: every press on the page starts it, and
   whatever brings or takes such a button by itself, for the others may have
   moved under the finger with it."
  (:require [reagent.core :as r]))

(defonce ^:private resting (r/atom nil))   ; its timer while no such button takes a press
(defonce ^:private early (atom false))     ; came the press being handled during a rest?

(defn- start! []
  (js/clearTimeout @resting)
  (reset! resting (js/setTimeout #(reset! resting nil) 500)))

(defonce ^:private presses
  ;; heard on the way down to the button: a menu or a map chip lets no click out again
  (do (js/window.addEventListener
       "click"
       (fn [^js e]
         (when-not (.closest (.-target e) "input, select, textarea, label")
           (reset! early (some? @resting))
           (start!)))
       true)
      true))

(defn rest!
  "What such buttons stand on just moved. A button coming or going says it
   itself; what else moves them calls this. During a press's rest it is that
   press's own doing and the rest grows no longer, or who decides card after
   card every 0.6 s would lose presses."
  []
  (when-not @resting (start!)))

(defn button
  "[final/button :button.a {…} & content] — a <button> that takes no press
   during the rest. Meanwhile `aria-disabled`, never `disabled`: that would drop
   the focus, and look like a flash."
  [tag {:keys [on-click] :as attrs} & content]
  (r/with-let [_ (rest!)]
    (into [tag (assoc attrs :aria-disabled (when @resting true) :on-click #(when-not @early (on-click %)))] content)
    (finally (rest!))))
