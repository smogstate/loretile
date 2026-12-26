(ns loretile.overlay
  "MENUS AND DIALOGS, one way each (wiki/Code.md § Menus and dialogs).

   A menu that opens over the page is a key in `menu`: one open at a time,
   Escape closes it and gives the focus back to its button, any change of the
   address closes it. A native disclosure used as a menu (the «⋯» of a row,
   the map's Views) closes on the same Escape (`escape!`).

   A dialog is the browser's own <dialog>, opened modal (`dialog`): the focus
   is kept inside, Escape and a click beside it close it, the focus goes back
   to what opened it, and it lies in the top layer — over the map, the menus
   and the notices, which are seen through its shade but not reached: an error
   of what a dialog does is said inside it."
  (:require [loretile.final :as final]
            [reagent.core :as r]))

(defonce ^:private menu (r/atom nil))   ; the open menu: {:key k :btn its button}

(defn menu? "Is menu `k` open?" [k] (= k (:key @menu)))

(defn close-menu!
  "The open menu closed; `refocus?` the focus back on its button (Escape, or
   an item that opens a dialog: the dialog then gives it back there)."
  [& [refocus?]]
  (let [^js btn (:btn @menu)]
    (reset! menu nil)
    (when refocus? (some-> btn .focus))))

(defn open-menu! "Menu `k` of button `btn` opened, another one closed." [k btn] (reset! menu {:key k :btn btn}))

(defn toggle-menu! "The click on menu `k`'s button." [k ^js e]
  (if (menu? k) (close-menu!) (open-menu! k (.-currentTarget e))))

;; the disclosures that are menus; the map's Views lies UNDER a node's popup (.map-page): that one closes first
(def ^:private disclosures
  "details.more-menu[open], details.views-dd[open]:not(.map-page *), details.views-dd[open]:focus-within")

(defn escape!
  "Escape, nothing over the menus: the open one closed. true when there was one."
  []
  (if @menu
    (do (close-menu! true) true)
    (when-let [^js d (last (array-seq (js/document.querySelectorAll disclosures)))]
      (set! (.-open d) false)
      (some-> (.querySelector d "summary") .focus)
      true)))

(defn dialog-up? "Is a dialog over the page? Escape is its own then." [] (some? (js/document.querySelector "dialog[open]")))

(defn dialog
  "[dialog {:label words | :labelledby id, :on-close f, …attributes} & content]
   — a modal dialog, up while it is rendered. The focus starts in the field
   marked `autofocus` (ui/focus!), else in the first field, else on the first
   control. Its element is the shade: a press that starts AND ends on it closes
   — a selection dragged out of the box sends its click to the shade too.
   An `on-close` that leaves it rendered (its work still runs) keeps it up."
  [_ & _]
  (let [el (atom nil) gone? (atom false) inside? (atom false)]
    (r/create-class
     {:display-name "dialog"
      :component-did-mount
      (fn [_]
        (let [^js d @el]
          (when-not (.querySelector d "[autofocus]")
            (some-> (.querySelector d "input:not([type=hidden]):not([type=file]), select, textarea") (.setAttribute "autofocus" "")))
          (.showModal d)))
      ;; closed before it leaves the page: that is what gives the focus back — maybe to a button
      ;; that decides something, and the Enter that closed it may be a double one (loretile.final)
      :component-will-unmount (fn [_] (reset! gone? true) (.close ^js @el) (final/rest!))
      :reagent-render
      (fn [{:keys [label labelledby on-close] :as opts} & content]
        ;; a file field inside sends a `cancel` of its own up here: only the dialog's counts
        (let [own (fn [f] (fn [^js e] (when (= (.-target e) (.-currentTarget e)) (f e))))]
          (into [:dialog (merge (dissoc opts :label :labelledby :on-close)
                                {:ref #(when % (reset! el %)) :aria-label label :aria-labelledby labelledby
                                 :on-pointer-down (fn [^js e] (reset! inside? (not= (.-target e) (.-currentTarget e))))
                                 :on-click (fn [^js e]
                                             (let [[from-inside? _] (reset-vals! inside? false)]
                                               (when (and (= (.-target e) (.-currentTarget e)) (not from-inside?)) (on-close))))
                                 :on-cancel (own #(do (.preventDefault ^js %) (on-close)))
                                 ;; the browser closed it by itself (it asks `cancel` once per action of the person):
                                 ;; still rendered after that — its work runs —, it is up again
                                 :on-close (own #(when-not @gone?
                                                   (on-close)
                                                   (r/after-render (fn [] (when-not @gone? (.showModal ^js @el))))))})]
                content)))})))
