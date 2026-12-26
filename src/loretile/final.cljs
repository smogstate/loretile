(ns loretile.final
  "A BUTTON THAT DECIDES SOMETHING FOR GOOD (wiki/Code.md, «Two presses within
   half a second never decide two things»): the second press of a double one was
   meant for what stood there before — the wizard's last «Next» pressed twice
   decided «Reject», the shade beside the menu the card under it.

   A press is judged by WHEN IT WAS MADE — its pointer went down, or its key was
   pressed, by the events' own clock —, never by when the page got to it: the
   click comes later (60–140 ms on a phone), and the pointer going down may
   leave a field and so bring or take a button. It decides when it was made more
   than 0.5 s after both
   - THE PAGE'S REST began: the last press anywhere, or `rest!`;
   - THIS button came. Another one coming or going is no reason to refuse it."
  (:require [reagent.core :as r]))

(defonce ^:private resting (r/atom nil))   ; the page's rest, for the eye and the checks: its timer
(defonce ^:private since (atom -1000))     ; when that rest began
(defonce ^:private at (atom 0))            ; when the press being handled was made
(defonce ^:private early (atom false))     ; was that in the page's rest?

(defn- made
  "When event `e` was made: its timeStamp, on the clock of performance.now. Off
   it by more than 5 s (the page hung, or the two clocks came apart) it counts as
   made now — never a button that takes no press again."
  [^js e]
  (let [now (js/performance.now) t (.-timeStamp e)]
    (if (<= (- now 5000) t now) t now)))

(defn- soon?
  "Was the press being handled made within 0.5 s of `t` — or BEFORE it: a page
   that hung hands a press to what came under it meanwhile."
  [t]
  (<= (- @at t) 500))

(defn- start! [t]
  (reset! since t)
  (js/clearTimeout @resting)
  (reset! resting (js/setTimeout #(reset! resting nil) (max 0 (- (+ t 500) (js/performance.now))))))

(defonce ^:private presses
  ;; heard on the way down to the button: a menu or a map chip lets no click out again
  (do (js/window.addEventListener "pointerdown" #(reset! at (made %)) true)
      (js/window.addEventListener
       "click"
       (fn [^js e]
         ;; no pointer went down for a click of a key, or of code (`.click()`)
         (when (zero? (.-detail e)) (reset! at (made e)))
         (when-not (.closest (.-target e) "input, select, textarea, label")
           (reset! early (soon? @since))
           (start! @at)))
       true)
      true))

(defn rest!
  "What such buttons stand on just moved by itself, or gave the keys back to
   one: a wizard's page turned, a dialog closed."
  []
  (start! (js/performance.now)))

(defn button
  "[final/button :button.a {…} & content] — a <button> that takes no press made
   in the page's rest or in the 0.5 s after it came itself. Meanwhile
   `aria-disabled`, never `disabled`: that would drop the focus, and look like a
   flash."
  [tag {:keys [on-click] :as attrs} & content]
  (r/with-let [came (js/performance.now)
               fresh (r/atom true)
               timer (js/setTimeout #(reset! fresh false) 500)]
    (into [tag (assoc attrs :aria-disabled (when (or @fresh @resting) true)
                            :on-click #(when-not (or @early (soon? came)) (on-click %)))] content)
    (finally (js/clearTimeout timer))))
