(ns loretile.complete
  "A completion list under (or above) a text field — the assistant's composer
   (commands, arguments, «@» topics) and a conversation's («@» people) share
   it: the keys on the field and the ARIA listbox.")

(defn on-key
  "Key `e` on a field whose list offers `rows` with row `i` selected: ↑/↓
   move `sel` (an atom), Tab picks, Enter picks unless `enter?` (of the row)
   says no or Shift is held, Escape calls `close!`. → true when the key was
   the list's."
  [^js e rows i {:keys [sel pick! close! enter?]}]
  (let [n (count rows)]
    (when (pos? n)
      (case (.-key e)
        "ArrowDown" (do (.preventDefault e) (reset! sel (mod (inc i) n)) true)
        "ArrowUp" (do (.preventDefault e) (reset! sel (mod (dec i) n)) true)
        "Tab" (do (.preventDefault e) (pick! (nth rows i)) true)
        "Enter" (when (and (not (.-shiftKey e)) (not (.-isComposing e)) (or (nil? enter?) (enter? (nth rows i))))
                  (.preventDefault e) (pick! (nth rows i)) true)
        "Escape" (do (.preventDefault e) (.stopPropagation e) (close!) true)
        nil))))

(defn options
  "The list: `rows` [{:label :hint? :desc?}], row `i` selected, `id` its
   element id (each row `<id>-<n>`, for the field's aria-activedescendant).
   A press picks without taking the focus off the field — mouse and touch
   (a tap's compatibility mousedown)."
  [{:keys [id class label rows i pick! row-class]}]
  [:ul.cmd-list {:id id :class class :role "listbox" :aria-label label}
   (for [[n row] (map-indexed vector rows)]
     ^{:key (str n (:label row))}
     [:li {:id (str id "-" n) :role "option" :aria-selected (= n i)
           :class [(when (= n i) "sel") row-class]
           :on-mouse-down (fn [^js e] (.preventDefault e) (pick! row))}
      [:span.cc-label (:label row)]
      (when (:hint row) [:span.cc-hint (:hint row)])
      (when (seq (:desc row)) [:span.muted.cc-desc (:desc row)])])])
