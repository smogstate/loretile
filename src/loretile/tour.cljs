(ns loretile.tour
  "First-time walkthroughs on driver.js (kintale.tour verbatim in shape):
   the MAP tour (controls + the legend — what colours and glyphs mean),
   the CHAT tour (fires with the first proposal cards), and the LEARN tour
   (fires on the first learning session — where the tutor lives, what is
   locked). Selectors are stable CSS classes, never localized titles.
   Flags are set the moment a tour STARTS — an abandoned tour counts as
   seen. Never throws: onboarding is a nice-to-have, not load-bearing."
  (:require ["driver.js" :refer [driver]]
            [loretile.i18n :refer [t]]))

(defn- drive!
  "The steps whose element is on the page, in order — counted, so the
   progress reads «1 of 4» for four (driver.js's skipMissingElement skipped a
   missing one but counted it: «1 of 9», then 1, 2, 3, 6, 7, done at «7 of 9»)."
  [steps]
  (try
    (when-let [steps (seq (filter #(js/document.querySelector (:element %)) steps))]
    (.drive (driver #js {:showProgress true
                         :allowClose true
                         :overlayClickBehavior "close"
                         :nextBtnText (t :tour/next)
                         :prevBtnText (t :tour/prev)
                         :doneBtnText (t :tour/done)
                         ;; driver.js's default is English «1 of 13» in every language
                         :progressText (t :tour/progress)
                         :steps (clj->js steps)})))
    (catch :default e (js/console.error "tour failed:" e))))

(defn- pop* [el title desc] {:element el :popover {:title (t title) :description (t desc)}})

(defn- views-steps []
  ;; views and the big-graph map (2026-12-03): what came after the first tour;
  ;; a step whose element is not there (a small graph: no hubs, no levels) is skipped;
  ;; the most connected are the views drop-down's last section on a big graph
  [(pop* ".views-dd" :tour/views-t :tour/views)
   (pop* "svg.graph" :tour/node-menu-t :tour/node-menu)
   (pop* ".views-dd.has-hubs" :tour/hubs-t :tour/hubs)
   (pop* "nav.levels" :tour/levels-t :tour/levels)])

(defn start-views-tour! [] (drive! (views-steps)))

(defn start-map-tour!
  "The map tour in the open graph's words (`kind`): :learning — topics,
   prerequisites, the publish-ready glyphs; :data — nodes of types,
   relations, the legend; :ontology — types, relations between them, fields."
  [kind]
  (drive!
   (concat
   (case kind
     :ontology [(pop* "svg.graph" :tour/onto-map-t :tour/onto-map)
                (pop* "svg.graph" :tour/onto-legend-t :tour/onto-legend)]
     :data [(pop* "svg.graph" :tour/data-map-t :tour/data-map)
            (pop* ".nav-legend" :tour/data-legend-t :tour/data-legend)]
     [(pop* "svg.graph" :tour/map-t :tour/map)
      (pop* "svg.graph" :tour/legend-t :tour/legend)])
   [
    ;; five steps, not thirteen (UX review 2026-10-02 #7): what the map is,
    ;; what it shows, the flagship, where it leads, the two hats. The rail
    ;; tools explain themselves by tooltip when the author reaches for them
    ;; the assistant is the flagship — kintale learned to never skip it
    (pop* ".rail .nav-chat" :tour/chat-t :tour/chat)
    (pop* ".rail .nav-course" :tour/course-t :tour/course)
    (pop* ".hats" :tour/hats-t :tour/hats)]
   ;; (a step whose element is absent — the course and the hats outside learning — is left out)
   ;; the views steps ride along for a first visit (its flag set with this one's)
   (views-steps))))

(defn start-chat-tour! []
  (drive!
   [(pop* ".cards" :ctour/cards-t :ctour/cards)
    (pop* ".cards .card .row" :ctour/accept-t :ctour/accept)
    (pop* ".composer" :ctour/more-t :ctour/more)]))

(defn start-learn-tour! []
  (drive!
   [(pop* ".feed" :ltour/feed-t :ltour/feed)
    (pop* ".qcard:not(.done)" :ltour/check-t :ltour/check)
    (pop* ".learn .locked" :ltour/locked-t :ltour/locked)
    (pop* ".tutor-composer" :ltour/tutor-t :ltour/tutor)
    (pop* ".learn-head .restart" :ltour/restart-t :ltour/restart)]))

;; --- first-time triggers ------------------------------------------------------

(defn- once! [flag-key start! delay-ms]
  (when-not (try (.getItem js/localStorage flag-key) (catch :default _ true))
    (try (.setItem js/localStorage flag-key "1") (catch :default _ nil))
    (js/setTimeout start! delay-ms)))

(defn maybe-map-tour!
  "The map tour once, in the words of the graph it opens on (`kind`); who saw
   it before views came gets the views tour once."
  [kind]
  (let [seen? #(try (.getItem js/localStorage %) (catch :default _ true))]
    (if (seen? "loretile-tour-done")
      (once! "loretile-views-tour-done" start-views-tour! 1500)
      (do (try (.setItem js/localStorage "loretile-views-tour-done" "1") (catch :default _ nil))
          (once! "loretile-tour-done" #(start-map-tour! kind) 1500)))))
(defn maybe-chat-tour! [] (once! "loretile-chat-tour-done" start-chat-tour! 600))
(defn maybe-learn-tour! [] (once! "loretile-learn-tour-done" start-learn-tour! 800))
