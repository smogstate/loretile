(ns loretile.processes
  "PROCESSES — Flow made visible (wiki/Flow.md § 1, wiki/Code.md § PROCESSES).
   NOTHING here renders unless the Flow add-on is installed (`store/flow?`, the
   server's backend meta): the callers gate every entry, route and tile on it.
   Installed but its edge not answering, the views stay and say «Processes are
   unavailable right now» where Start and the actions would be.

   Three views, read by the server off the graphs as the viewer
   (`POST /api/processes {op list|process|step|case}`, loretile.server.processes):
   - #/processes — every process of the definitions graphs the person reads:
     its graph, latest approved release, cases by state, «Start» (the add-on
     actions door, `actions/section`); an operator's health line;
   - #/g/<definitions>/process/<id> — the DIAGRAM: steps as boxes in layers
     along `next` (branches side by side, loops back drawn on the right,
     deadline ways dashed), each kind's glyph; a tap opens the step's popup
     (`popup`, the map's own) and, on an AI or decision step, its AI panel —
     the ladder, the measured figures per outcome, the release's checks;
   - #/g/<cases>/case/<id> — the CASE: the diagram with its position, the
     operator actions (the same door), the timeline of step runs."
  (:require [cljs.reader :as reader]
            [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.actions :as actions]
            [loretile.notice :as notice]
            [loretile.conversations :as conv]
            [loretile.fields :as fields]
            [loretile.final :as final]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.identity :as identity]
            [loretile.listing :as listing]
            [loretile.profile :as profile]
            [loretile.store :as store]
            [loretile.typing :as typing]))

(defn- call!
  "POST api/processes `body` (EDN both ways) → a promise of the answer."
  [body]
  (-> (js/fetch "api/processes" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str body)})
      (p/then (fn [^js r] (p/let [text (.text r)
                                  v (try (reader/read-string text) (catch :default _ {:error text}))]
                            (if (.-ok r) v (p/rejected (ex-info (or (:error v) (str "HTTP " (.-status r))) {:status (.-status r)}))))))))

(defonce listed (r/atom nil))   ; the list's answer — nil before it
(defonce ^:private again (atom nil))

(defn refresh!
  "The processes asked again; while Flow's edge does not answer, asked again
   when the server says (`:again-ms`). A promise."
  []
  (-> (call! {:op "list"})
      (p/then (fn [v] (reset! listed v)
                (js/clearTimeout @again)
                (when (pos-int? (:again-ms v)) (reset! again (js/setTimeout refresh! (:again-ms v))))))
      (p/catch (fn [_] (when (nil? @listed) (reset! listed {:processes []}))))))

(defn- asking
  "An r/atom holding `body`'s answer (`:loading` first, nil when it fails),
   asked again after each action the add-on answered (`actions/answered`) —
   at once and once more a moment later, the engine's own write may land
   after its answer (Start's new case, Retry's state). → [the atom, stop!,
   ask! — asked again now and a few times over the next seconds (the engine
   moves a case after a decision in its own time)]."
  [body]
  (let [v (r/atom :loading) k (gensym "asking") timers (atom [])
        load! #(-> (call! body) (p/then (fn [x] (reset! v x))) (p/catch (fn [_] (when (= :loading @v) (reset! v nil)))))]
    (load!)
    (add-watch actions/answered k (fn [_ _ _ _] (load!) (swap! timers conj (js/setTimeout load! 1500))))
    [v (fn [] (remove-watch actions/answered k) (run! js/clearTimeout @timers))
     (fn [] (load!) (doseq [ms [1000 2500 5000 10000]] (swap! timers conj (js/setTimeout load! ms))))]))

(defn available?
  "Did Flow's edge answer when last asked? True before the first answer (no
   notice flashes on)."
  []
  (not (false? (:available? @listed))))

(defn unavailable
  "The quiet notice standing where Start and the actions would be."
  []
  [:p.muted.proc-unavailable {:role "status"} (t :ui/proc-unavailable)])

(defn- enc [s] (js/encodeURIComponent s))
(defn process-href [gid pid] (str "#/g/" (enc gid) "/process/" (enc pid)))
(defn case-href [gid cid] (str "#/g/" (enc gid) "/case/" (enc cid)))
(defn- when-said [s] (when s (let [d (js/Date. s)] (if (js/isNaN (.getTime d)) (str s) (.toLocaleString d (name @i18n/locale))))))

(def case-title "A case as a reader names it (conv/case-title)." conv/case-title)

;; the open case page's names for the top bar (ui/graph-switch): {:graph :case :title :process}, nil elsewhere
(defonce heading (r/atom nil))

;; a case just started (actions/started): the person stays where they are; a done notice says it, with «Open»
;; (its case page), once its title is read — and the mark on it in a Cases tab fades after a few seconds
(defonce ^:private _started-said
  (add-watch actions/started ::said
             (fn [_ _ _ [g c :as now]]
               (when now
                 (let [say! #(notice/notice! {:kind :done :text % :action {:label (t :ui/action-open) :run (fn [] (set! js/location.hash (case-href g c)))}})]
                   (-> (call! {:op "case" :graph g :case c})
                       (p/then #(say! (if-let [x (:case %)] (t :ui/proc-case-started {"{title}" (case-title x)}) (t :ui/proc-case-started-bare))))
                       (p/catch #(say! (t :ui/proc-case-started-bare))))
                   (js/setTimeout #(when (= now @actions/started) (reset! actions/started nil)) 6000))))))

(defn- version-no "A release id «r7» as its number «7»." [v] (str/replace (str v) #"^r(?=\d)" ""))
(defn- day [s] (when s (let [d (js/Date. s)] (when-not (js/isNaN (.getTime d)) (.toLocaleDateString d (name @i18n/locale) #js {:day "numeric" :month "short"})))))

(defn- start-opts
  "What Flow's Start says in its dialog: the process and its version, «Start case», «Starting…»."
  [title release]
  {:name title :subtitle (when release (t :ui/proc-version {"{n}" (version-no (:version release))}))
   :submit {"start" (t :ui/proc-start-case)} :busy {"start" (t :ui/proc-starting)}})

(def ^:private states ["running" "parked" "failed" "completed" "cancelled"])
(defn- state-label [s] (i18n/enum-label "proc-state" (keyword s)))
(def ^:private state-glyphs {"running" :loader "parked" :pause "failed" :triangle-alert "completed" :check "cancelled" :circle-x})
(defn- state-glyph "A case state's small glyph (Lucide), beside its word." [s]
  (when-let [g (state-glyphs s)] [icons/icon g "st-ico"]))
(defn- end-label "How a case ended (pack 1.10.0's `end-state`) in words." [e] (i18n/enum-label "proc-end" (keyword e)))

(defn- count-tags
  "A process's cases by state as the row's tags — a state with none absent;
   the completed ones by how they ended where an end step said (`ends`), the
   rest (cases of a release without end states) as completed."
  [cs ends]
  (doall (concat
          (for [s states :let [n (cond-> (get cs s 0) (= "completed" s) (- (reduce + (vals ends))))] :when (pos? n)]
            ^{:key s} [:span.kind-tag.proc-count {:class (str "st-" s) :data-state s} [state-glyph s] (state-label s) " " [:b n]])
          (for [[e n] (sort-by key ends) :when (pos? n)]
            ^{:key (str "end-" e)} [:span.kind-tag.proc-count.st-completed {:data-end e} [state-glyph "completed"] (end-label e) " " [:b n]]))))

(defn- release-line
  "A process's version as a person reads it: «Version 7 · in use since 23 Dec»."
  [rel]
  (if rel
    (let [n (version-no (:version rel)) since (day (or (:approved-at rel) (:at rel)))]
      [:span.proc-release (if since (t :ui/proc-version-since {"{n}" n "{date}" since}) (t :ui/proc-version {"{n}" n}))])
    [:span.proc-release.muted (t :ui/proc-no-release)]))

(defn- details-lines
  "What an author or operator may want: the release's own id (and who
   approved it), the graph that keeps it."
  [rel graph]
  [:<>
   (when rel [:div.proc-release-id (t :ui/proc-release {"{version}" (:version rel)})
              (when-let [who (:approved-by-name rel)] [:<> " · " (t :ui/proc-approved-by {"{name}" who})])])
   (when graph [:div.proc-graph (t :ui/proc-in-graph {"{graph}" graph})])])

(defn- details "`details-lines` folded under «Details»." [rel graph]
  [:details.proc-details [:summary (t :ui/proc-details)] [details-lines rel graph]])

(defn health
  "Operators' status: does Flow's edge answer, when it last did, cases parked."
  [{:keys [available? seen parked]}]
  ;; one short line, as the Graphs view's notices: when it last answered on hover
  [:p.muted.proc-health {:class (if available? "ok" "down") :title (when seen (t :ui/proc-seen {"{when}" (when-said seen)}))}
   [:span.proc-dot] (if available? (t :ui/proc-health-ok) (t :ui/proc-unavailable))
   (when (pos? (or parked 0)) [:span " · " (t :ui/proc-parked {"{n}" parked})])])

(def ^:private filters
  "The list's chips, as the Graphs view's (`listing/filter-bar`): [key label test]."
  [[:all :ui/filter-all (constantly true)]
   [:running :ui/proc-filter-running #(pos? (get-in % [:counts "running"] 0))]
   [:attention :ui/proc-filter-attention #(pos? (+ (get-in % [:counts "parked"] 0) (get-in % [:counts "failed"] 0)))]
   [:unused :ui/proc-filter-unused #(nil? (:release %))]])

(def ^:private filter-key "loretile-processes-filter")
(defonce ^:private chosen (listing/remembered filter-key))
(defn- choose! [k] (listing/choose! chosen filter-key k))

(defn- row-title [row] (profile/shown row :title))

(defn- process-row
  "One process, laid out as the Graphs view's row: the title (the whole row
   leads to the process page — its link stretched over the row), the version
   and the cases by state as tags; since when it is in use; the details
   (release, approver, graph) behind «⋯». No Start here (Denis 2026-12-24):
   a case starts on the process page."
  [{:keys [graph id release ends] cs :counts :as row} graph-name]
  (let [since (some-> release ((fn [r] (day (or (:approved-at r) (:at r))))))]
    [:li.entity-row.proc-row {:data-process id}
     [:span.entity-head
      ;; the kind glyph, as a graph row's (`ui/kind-mark`): the Processes heading's play
      (into [:svg.ico.kind-ico.proc-kind {:viewBox "0 0 24 24" :aria-hidden true}] (for [d (icons/icon-paths :play)] [:path {:d d}]))
      [:a.entity-title.proc-title {:href (process-href graph id)} (row-title row)]
      (when release [:span.kind-tag.proc-release (t :ui/proc-version {"{n}" (version-no (:version release))})])
      (count-tags cs ends)]
     [:span.muted.entity-meta
      (cond (nil? release) (t :ui/proc-no-release) since (t :ui/proc-in-use-since {"{date}" since}))
      (when-not (available?) [:span.proc-unavailable {:role "status"} (when release " · ") (t :ui/proc-unavailable)])]
     [:span.entity-actions
      [listing/more-menu [details-lines release graph-name]]]]))

(defn page
  "#/processes — laid out as the Graphs view (Denis 2026-12-24: «exactly the
   same», `listing`): the heading, a line on what a process is, the
   operators' notice, the chips and the title search, one row per process.
   `graph-name` names a graph as the app does."
  [{:keys [graph-name]}]
  (r/with-let [_ (refresh!)
               _ (add-watch actions/answered ::list (fn [_ _ _ _] (refresh!) (js/setTimeout refresh! 1500)))
               query (r/atom "")]
    (let [{:keys [processes operator?] :as v} @listed
          {:keys [counts f rows]} (listing/filtered filters processes @chosen @query row-title)]
      [:div.settings-page.processes-page
       [:h2 (t :ui/processes)]
       [:p.muted.proc-intro (t :ui/proc-intro)]
       ;; where the Graphs view says its notices
       (when operator? [health v])
       (cond (nil? v) [:p.muted (t :ui/home-loading)]
             (empty? processes) [:p.muted.proc-none (t :ui/proc-none)]
             :else
             [:<>
              [listing/filter-bar filters {:counts counts :f f :on-choose choose! :query query :label (t :ui/processes)}]
              (when (empty? rows) [listing/filter-none (t :ui/proc-filter-none) query choose!])
              [:ul.entity-list.proc-list
               (for [{:keys [graph graph-title id] :as row} rows]
                 ^{:key (str graph "/" id)} [process-row row (or (when graph-name (graph-name graph)) graph-title)])]])])
    (finally (js/clearTimeout @again) (remove-watch actions/answered ::list))))

;; --- the diagram ------------------------------------------------------------------------

(def ^:private glyphs {"HumanStep" :person "DecisionStep" :filter "CallStep" :send "PutStep" :send
                       "TakeStep" :inbox "AIStep" :spark "CallProcessStep" :graphs})
(def ^:private bw 172) (def ^:private bh 46) (def ^:private gx 28) (def ^:private gy 40)

(defn layout
  "Steps in LAYERS along the ways between them: a loop back (a way to a step
   still being walked) is set aside, each step one layer below the furthest
   step leading to it; within a layer, in the order first met (branches side
   by side by `order`). → {:at {id [x y]} :back #{[from to]} :w :h}."
  [{:keys [start steps edges]}]
  (let [ids (mapv :id steps)
        outs (group-by :from edges)
        order (atom []) on (atom #{}) seen (atom #{}) back (atom #{})
        walk (fn walk [v]
               (swap! seen conj v) (swap! on conj v) (swap! order conj v)
               (doseq [{w :to} (outs v)]
                 (cond (@on w) (swap! back conj [v w])
                       (not (@seen w)) (walk w)))
               (swap! on disj v))
        _ (doseq [v (cons start ids) :when (and v (not (@seen v)))] (walk v))
        fwd (remove #(@back [(:from %) (:to %)]) edges)
        ins (group-by :to fwd)
        layer (memoize (fn lay [v] (reduce max 0 (map #(inc (lay (:from %))) (ins v)))))
        rank (into {} (map-indexed (fn [i v] [v i]) @order))
        rows (->> ids (group-by layer) (sort-by key) (map (fn [[_ vs]] (sort-by rank vs))))
        widest (reduce max 1 (map count rows))
        w (+ (* widest bw) (* (dec widest) gx))]
    {:at (into {} (for [[i vs] (map-indexed vector rows)
                        :let [rw (+ (* (count vs) bw) (* (dec (count vs)) gx)) x0 (/ (- w rw) 2)]
                        [j v] (map-indexed vector vs)]
                    [v [(+ x0 (* j (+ bw gx))) (* i (+ bh gy))]]))
     :back @back :w w :h (- (* (count rows) (+ bh gy)) gy)}))

(defn- clip [s n] (if (> (count s) n) (str (subs s 0 (dec n)) "…") s))

(defonce ^:private words-memo (atom [nil {}]))

(defn outcome-words
  "Every enum value's words under graph `gid`'s ontology (its types' fields'
   `labels`, `fields/label`): value → label — what an outcome id reads as on
   the diagram, the timeline and a task's buttons. Kept per profile."
  [gid]
  (let [p (some-> (store/kg-of gid) store/profile-of)
        [was m] @words-memo]
    (if (and p (identical? p was))
      m
      (let [m (into {} (for [t (:node-types p) :when (typing/checked? p (:id t))
                             f (:fields (try (typing/describe p (:id t)) (catch :default _ nil)))
                             :let [ls (:labels f)] [k _] ls]
                         [(str k) (fields/label ls k)]))]
        (when p (reset! words-memo [p m]))
        m))))

(defn- word "Outcome `o` in `ws` (`outcome-words`), else its id in words." [ws o]
  (or (get ws (str o)) (fields/humanize o)))

(defn- bez "Cubic Bézier [p0 p1 p2 p3] at `t` → [x y]." [[[x0 y0] [x1 y1] [x2 y2] [x3 y3]] t]
  (let [u (- 1 t) a (* u u u) b (* 3 u u t) c (* 3 u t t) d (* t t t)]
    [(+ (* a x0) (* b x1) (* c x2) (* d x3)) (+ (* a y0) (* b y1) (* c y2) (* d y3))]))

(defn- label-box "The box of a label of `w` px at [x y] (its baseline), anchored `anchor`." [w [x y] anchor]
  (let [x1 (case anchor "start" x "end" (- x w) (- x (/ w 2)))] [x1 (- y 10) (+ x1 w) (+ y 3)]))

(defn- meets? [[a1 b1 a2 b2] [c1 d1 c2 d2]] (and (< a1 c2) (< c1 a2) (< b1 d2) (< d1 b2)))

(defn- place-labels
  "Each edge's label spot, greedily, in the edges' order: the first candidate
   [[x y] anchor] whose box clears every step, every way's line (its own too:
   a name on its line reads struck through) and every label placed before it
   — else the one that meets the fewest. `es` [{:i :label :cands :pts}] →
   {i [[x y] anchor]}."
  [es steps]
  (let [lines (vec (for [{:keys [pts]} es [x y] pts] [(- x 1) (- y 1) (+ x 1) (+ y 1)]))]
    (loop [[{:keys [i label cands]} & more] (filter :label es) placed [] out {}]
      (if (nil? i)
        out
        (let [w (+ 4 (* 6.2 (count label)))
              hits (fn [[at anchor]]
                     (let [b (label-box w at anchor)]
                       (+ (* 4 (count (filter #(meets? b %) steps)))
                          (* 4 (count (filter #(meets? b %) placed)))
                          (count (filter #(meets? b %) lines)))))
              [at anchor :as c] (or (some #(when (zero? (hits %)) %) cands) (apply min-key hits (reverse cands)))]
          (recur more (conj placed (label-box w at anchor)) (assoc out i c)))))))

(def ^:private trigger-glyphs {"schedule" :clock "webhook" :plug "graph-event" :workflow})

(defn- start-event
  "The START EVENT, BPMN-like: a thin ring left of the first step at [sx sy]
   with an arrow to it, «Start» under it, the process's triggers on it as
   small badges (a clock, a plug, the graph glyph — each its tooltip). Click
   or Enter: `on-start`."
  [[sx sy] {:keys [label title on-start triggers words busy?]}]
  (let [cx (- sx 46) cy (+ sy (/ bh 2)) r 13]
    ;; it starts a case for good; a key on it is a press like any other (an svg's group has no `.click`)
    [final/button :g.proc-start
     {:role "button" :tab-index 0 :aria-label title :aria-busy (boolean busy?)
      :on-click #(when (and on-start (not busy?)) (on-start))
      :on-key-down #(when (#{"Enter" " "} (.-key %))
                      (.preventDefault %)
                      (.dispatchEvent (.-currentTarget %) (js/MouseEvent. "click" #js {:bubbles true})))}
     [:title title]
     [:path.proc-start-way {:d (str "M" (+ cx r) " " cy " L" (- sx 1) " " cy) :marker-end "url(#proc-arrow)"}]
     [:circle.proc-start-ring {:cx cx :cy cy :r r}]
     [:text.proc-start-label {:x cx :y (+ cy r 15) :text-anchor "middle"} label]
     (for [[i {:keys [id kind schedule] :as tr}] (map-indexed vector triggers)
           :let [[bx by] (nth [[(- cx 13) (- cy 13)] [(+ cx 13) (- cy 13)] [cx (- cy 19)] [(- cx 19) cy]] (min i 3))
                 tip (str (word words kind) " — " (profile/shown tr :title) (when schedule (str " (" schedule ")")))]]
       ^{:key id}
       [:g.proc-trigger {:data-trigger kind :transform (str "translate(" bx "," by ")")}
        [:title tip]
        [:circle {:r 8}]
        (into [:g.proc-trigger-glyph {:transform "translate(-6,-6) scale(0.5)"}]
              (for [d (icons/icon-paths (get trigger-glyphs kind :clock))] [:path {:d d}]))])]))

(defn diagram
  "Process diagram `d` ({:start :steps :edges :triggers}) as an SVG; `opts`
   {:current step :done #{steps} :selected step :on-step (fn [id]) :words
   (`outcome-words`) :start (`start-event`'s, absent: no start event)}. Ways'
   names over every line, each placed clear of the steps, the other ways and
   each other (`place-labels`); an end step (pack 1.10.0) a thick ring named
   by its end state."
  [d {:keys [current done selected on-step words start]}]
  (let [{:keys [at back w h]} (layout d)
        done (set done)
        pad 24 side 60 lane (+ w 18)
        n-back (atom 0) n-skip (atom 0)
        es (vec (for [[i {:keys [from to kind outcomes]}] (map-indexed vector (:edges d))
                      :let [[x1 y1] (at from) [x2 y2] (at to)] :when (and x1 x2)]
                  (let [loop? (back [from to])
                        ;; a way past a layer goes round a side — the side its box is on — so it never runs under a box;
                        ;; a loop back always on the right
                        skip? (and (not loop?) (> (- y2 y1) (* 1.5 (+ bh gy))))
                        right? (or loop? (and skip? (> (+ x1 (/ bw 2)) (/ w 2))))
                        xs (cond right? (+ lane (* 12 (swap! n-back inc))) skip? (- -14 (* 12 (swap! n-skip inc))))
                        [ex1 ex2] (if right? [(+ x1 bw) (+ x2 bw)] [x1 x2])
                        ps (if xs
                             [[ex1 (+ y1 (/ bh 2))] [xs (+ y1 (/ bh 2))] [xs (+ y2 (/ bh 2))] [ex2 (+ y2 (/ bh 2))]]
                             (let [ax (+ x1 (/ bw 2)) ay (+ y1 bh) bx (+ x2 (/ bw 2)) m (/ (+ ay y2) 2)]
                               [[ax ay] [ax m] [bx m] [bx y2]]))
                        [[a b] [c e] [f g] [k l]] ps
                        label (cond (= "deadline" kind) (t :ui/proc-deadline)
                                    (seq outcomes) (clip (str/join ", " (map #(word words %) outcomes)) 28))
                        side (if right? "start" "end")
                        dx (if right? 6 -6)]
                    {:i i :kind kind :loop? loop? :skip? skip? :label label
                     :path (str "M" a " " b " C" c " " e " " f " " g " " k " " l)
                     :pts (mapv #(bez ps (/ % 24)) (range 25))
                     :cands (if xs
                              ;; a side way's name beside the step it reaches, else further back along it
                              (concat (for [n (range 6)] [[(+ k dx) (- l 7 (* 13 n))] side])
                                      (for [n (range 1 4)] [[(+ k dx) (+ l (* 13 n))] side])
                                      (for [tt [0.85 0.7 0.5 0.3 0.15] o [dx (- dx)]] [(update (bez ps tt) 0 + o) (if (pos? o) "start" "end")]))
                              ;; beside the line from its middle out: right, left, above, below
                              (for [tt [0.5 0.4 0.6 0.3 0.7 0.2 0.8] [ox oy anchor] [[6 4 "start"] [-6 4 "end"] [0 -6 "middle"] [0 15 "middle"]]]
                                [(let [[x y] (bez ps tt)] [(+ x ox) (+ y oy)]) anchor]))})))
        spots (place-labels es (for [{:keys [id]} (:steps d) :let [[x y] (at id)] :when x] [(- x 2) (- y 2) (+ x bw 2) (+ y bh 2)]))]
    [:svg.proc-diagram {:viewBox (str (- (+ pad side)) " " (- pad) " " (+ w (* 2 (+ pad side))) " " (+ h (* 2 pad)))
                        :aria-label (t :ui/proc-diagram)
                        :style {:max-width (str (+ w (* 2 (+ pad side))) "px")}}
     [:defs [:marker {:id "proc-arrow" :viewBox "0 0 10 10" :refX 9 :refY 5 :markerWidth 7 :markerHeight 7 :orient "auto-start-reverse"}
             [:path {:d "M0 0L10 5L0 10z" :class "proc-arrow"}]]]
     (for [{:keys [i kind loop? skip? path]} es]
       ^{:key i}
       [:g.proc-edge {:class [(str "k-" kind) (when loop? "loop") (when skip? "skip")]}
        [:path {:d path :marker-end "url(#proc-arrow)"}]])
     ;; the names over every line: drawn after them, their halo covers what passes under
     [:g.proc-edge-labels
      (for [{:keys [i label]} es :when label :let [[[lx ly] anchor] (spots i)]]
        ^{:key i} [:text.proc-edge-label {:x lx :y ly :text-anchor anchor :data-edge i} label])]
     (when-let [at0 (and start (at (:start d)))] [start-event at0 (assoc start :triggers (:triggers d) :words words)])
     (for [{:keys [id kind] :as st} (:steps d) :let [[x y] (at id) title (profile/shown st :title)] :when x]
       ^{:key id}
       [:g.proc-step {:class [(when (= id current) "current") (when (done id) "done") (when (= id selected) "selected")]
                      :data-step id :data-kind kind :role "button" :tab-index 0
                      :transform (str "translate(" x "," y ")")
                      :on-click #(when on-step (on-step id))
                      :on-key-down #(when (and on-step (#{"Enter" " "} (.-key %))) (.preventDefault %) (on-step id))}
        [:title title]
        (if (= "EndStep" kind)
          ;; an END: a thick ring, named by how the case ends there
          [:<> [:rect.proc-end-hit {:width bw :height bh}]
           [:circle.proc-end-ring {:cx (/ bw 2) :cy 16 :r 14}]
           [:text.proc-end-label {:x (/ bw 2) :y 44 :text-anchor "middle"} (clip (end-label (:end-state st)) 22)]]
          [:<> [:rect {:width bw :height bh :rx 8}]
           (when-let [g (glyphs kind)]
             (into [:g.proc-glyph {:transform "translate(10,13) scale(0.8)"}] (for [d (icons/icon-paths g)] [:path {:d d}])))
           [:text.proc-step-title {:x 38 :y (+ (/ bh 2) 5)} (clip (str title) 18)]])
        (when (done id) [:text.proc-step-mark {:x (- bw 10) :y 16 :text-anchor "end"} "✓"])])]))

;; --- the AI panel of a step -----------------------------------------------------------------

(defn- pct [x] (if (number? x) (.format (js/Intl.NumberFormat. (name @i18n/locale) #js {:style "percent" :minimumFractionDigits 1 :maximumFractionDigits 1}) x) "—"))

(defn ai-panel
  "An AI or decision step's ladder, the figures its decisions recorded per
   outcome, and the latest approved release's checks — absent on another step."
  [gid pid sid]
  (r/with-let [v (r/atom :loading)
               _ (-> (call! {:op "step" :graph gid :process pid :step sid}) (p/then #(reset! v %)) (p/catch #(reset! v nil)))]
    (let [{:keys [ladder thresholds accuracy decisions checks] :as x} @v]
      (cond
        (= :loading x) [:p.muted (t :ui/home-loading)]
        (nil? x) nil
        :else
        [:section.proc-ai {:data-step sid}
         [:h3 (t :ui/proc-ladder)]
         [:ol.proc-ladder
          (for [[i {:keys [rung model samples] :as l}] (map-indexed vector ladder) :let [title (profile/shown l :title)]]
            ^{:key i} [:li {:data-rung rung} [:b (i18n/enum-label "proc-rung" (keyword rung))] " · " title
                       (when model [:span.muted " · " model]) (when samples [:span.muted " × " samples])])]
         ;; what the AI may decide alone: only on a step whose ladder has an AI
         (when-let [{:keys [auto-threshold min-labels spot-check person-only]} (when (some #(= "ai" (:rung %)) ladder) (or thresholds {}))]
           [:p.muted.proc-thresholds
            (if auto-threshold
              (t :ui/proc-auto-threshold {"{th}" (pct auto-threshold) "{n}" (or min-labels 30)})
              (t :ui/proc-never-auto))
            (when (seq person-only) [:<> " · " (t :ui/proc-person-only {"{list}" (str/join ", " person-only)})])
            (when spot-check [:<> " · " (t :ui/proc-spot {"{p}" (pct spot-check)})])])
         [:h4 (t :ui/proc-accuracy)]
         (if (seq accuracy)
           [:table.query-table.proc-accuracy
            [:thead [:tr [:th (t :ui/proc-col-outcome)] [:th (t :ui/proc-col-labels)] [:th (t :ui/proc-col-bound)] [:th (t :ui/proc-col-threshold)]]]
            [:tbody (for [[o {:keys [labels correct lower-bound threshold]}] (sort-by key accuracy)]
                      ^{:key o} [:tr {:data-outcome o} [:td (word (outcome-words gid) o)] [:td.num (str (i18n/num correct) " / " (i18n/num labels))] [:td.num (pct lower-bound)] [:td.num (pct threshold)]])]]
           [:p.muted (t :ui/proc-accuracy-none)])
         [:p.muted.proc-gap (t :ui/proc-accuracy-gap)]
         (when (seq decisions)
           [:<> [:h4 (t :ui/proc-recent)]
            [:ul.proc-recent (for [[i {:keys [at outcome rung]}] (map-indexed vector decisions)]
                               ^{:key i} [:li (when-said at) " · " [:b (word (outcome-words gid) outcome)] " · " (i18n/enum-label "proc-rung" (keyword (or rung "person")))])]])
         (when (seq checks)
           [:<> [:h4 (t :ui/proc-checks)]
            [:ul.proc-checks (for [[n {:keys [status summary]}] checks]
                               ^{:key n} [:li {:data-check n :class (str "st-" status)} [:b n] " · " status (when summary [:span.muted " — " summary])])]])]))))

;; --- the process page -----------------------------------------------------------------------

(defn- narrow? [] (.-matches (js/matchMedia "(max-width: 700px)")))

(defn- pick!
  "Step `id` tapped on the diagram: selected (`sel`); narrow, where its popup
   is a bottom sheet, the step scrolled to the top so the sheet leaves it in sight."
  [sel id]
  (let [same? (= id @sel)
        up! #(some-> (js/document.querySelector (str ".proc-step[data-step=\"" (js/CSS.escape id) "\"]"))
                     (as-> el (.scrollBy js/window 0 (- (.-top (.getBoundingClientRect el)) 72))))]
    (reset! sel id)
    ;; after the render that opens the sheet (and pads the page so it can scroll that far); open already: now
    (when (narrow?) (if same? (up!) (r/after-render up!)))))

(defn- step-sheet
  "A tapped step's popup (`popup`, the map's — read as its reader reads it)
   beside the diagram; at ≤ 700 px a bottom sheet over it (CSS). × or Escape
   closes it. `extra` under it (the AI panel)."
  [sel s popup extra]
  [:aside.proc-step-panel {:on-key-down #(when (= "Escape" (.-key %)) (reset! sel nil))}
   [popup s {:on-close #(reset! sel nil)}]
   extra])

(def ^:private case-filters
  "A process's Cases tab's chips (`listing/filter-bar`, as the Graphs view's): [key label test]."
  [[:all :ui/filter-all (constantly true)]
   [:running :ui/proc-filter-running #(= "running" (:state %))]
   [:mine :ui/proc-cf-mine :waiting-me?]
   [:started-me :ui/proc-cf-started-me :mine?]
   [:held :ui/proc-cf-held #(= "parked" (:state %))]
   [:ended :ui/proc-cf-ended #(#{"completed" "cancelled" "failed"} (:state %))]])

(def ^:private cases-key "loretile-cases-filter")
(defonce ^:private cases-chosen (listing/remembered cases-key))
(defn- choose-case! [k] (listing/choose! cases-chosen cases-key k))

(defn- case-row
  "One case, laid out as the Graphs view's row: its title (the whole row
   opens its case page), its state (or how it ended) as a tag; the step it
   is at, who it waits for, when it started."
  [{:keys [graph id state end-state started waiting] :as c} ws fresh?]
  [:li.entity-row.proc-row.proc-case-row {:data-case id :class (when fresh? "fresh")}
   [:span.entity-head
    [:a.entity-title.proc-title {:href (case-href graph id) :title id} (case-title c)]
    [:span.kind-tag.proc-count {:class (str "st-" state) :data-state state} [state-glyph state] (if end-state (end-label end-state) (state-label state))]]
   [:span.muted.entity-meta
    (str/join " · " (remove nil? [(when (and (:step-title c) (not= "completed" state)) (profile/shown {:title (:step-title c) :i18n (:step-i18n c)} :title))
                                   (when (seq waiting) (t :ui/proc-case-waits {"{who}" (str/join ", " (map fields/humanize waiting))}))
                                   (when-let [d (day started)] (t :ui/proc-case-started-on {"{date}" d}))]))]])

(defn- cases-tab
  "Every case of the process across all its versions' cases graphs, newest
   first — the one just started here (`actions/started`) first, marked for a
   moment; chips and the title search as the Graphs view's."
  [cases ws query]
  (let [just @actions/started
        fresh? (fn [{:keys [graph id]}] (= just [graph id]))
        all (sort-by (fn [c] [(if (fresh? c) 0 1) (- (or (some-> (:started c) js/Date. .getTime) 0))]) cases)
        {:keys [counts f rows]} (listing/filtered case-filters all @cases-chosen @query case-title)]
    (if (empty? cases)
      [:p.muted (t :ui/proc-no-cases)]
      [:<>
       [listing/filter-bar case-filters {:counts counts :f f :on-choose choose-case! :query query :label (t :ui/proc-cases)}]
       (when (empty? rows) [listing/filter-none (t :ui/proc-case-filter-none) query choose-case!])
       [:ul.entity-list.proc-case-list
        (for [c rows] ^{:key (str (:graph c) "/" (:id c))} [case-row c ws (fresh? c)])]])))

(defn- start-popover
  "What the start event says to one who may not start a case here: how cases
   start — by a person, or automatically (the triggers)."
  [d ws close!]
  (let [trs (:triggers d)]
    [:div.proc-start-pop {:role "dialog" :aria-label (t :ui/proc-start)}
     [:p (if (seq trs)
           (t :ui/proc-start-here-auto {"{list}" (str/join "; " (for [tr trs] (str (word ws (:kind tr)) " — " (profile/shown tr :title))))})
           (t :ui/proc-start-here))]
     (when-not (available?) [unavailable])
     [:button.btn.link {:type "button" :on-click close!} (t :ui/close)]]))

(defn process-page
  "#/g/<definitions>/process/<id>: two tabs — «Definition» (the diagram; its
   START EVENT the way to start a case — the Start form for whoever may, how
   cases start for anyone else; a tapped step's popup, `popup`, the map's,
   beside it with its AI panel) and «Cases» (every case of it, `cases-tab`)."
  [gid pid popup]
  (r/with-let [[v stop!] (asking {:op "process" :graph gid :process pid}) sel (r/atom nil)
               tab (r/atom :definition) pop (r/atom false) query (r/atom "")]
    (let [{:keys [release cases] d :diagram :as x} @v
          title (profile/shown x :title)
          ws (outcome-words gid)
          a (actions/action-of gid pid "start")
          up? (:available? x)
          on-start #(if (and a up?) (actions/begin! gid pid a) (swap! pop not))]
      [:div.page.proc-page.proc-process
       (cond
         (= :loading x) [:p.muted (t :ui/home-loading)]
         (nil? x) [:p.muted (t :ui/proc-not-found)]
         :else
         [:<>
          [:p.proc-crumb [:a {:href "#/processes"} (t :ui/processes)] " ›"]
          [:h2 title]
          [:div.proc-row-meta [release-line release]]
          ;; no Start button: the start event is the way in; the dialog and its answer still come from the door
          (if up? [actions/section gid pid (assoc (start-opts title release) :hide #{"start"})] [unavailable])
          [details release (store/graph-title gid)]
          [:div.conv-tabs.proc-tabs {:role "tablist"}
           (doall (for [[k label n] [[:definition :ui/proc-tab-definition] [:cases :ui/proc-cases (count cases)]]]
                    ^{:key k}
                    [:button.conv-tab {:role "tab" :class (str (name k) (when (= k @tab) " on")) :aria-selected (= k @tab) :data-tab (name k)
                                       :on-click #(reset! tab k)}
                     (t label) (when (pos? (or n 0)) [:span.chip-n n])]))]
          (case @tab
            :cases [cases-tab cases ws query]
            [:div.proc-split
             [:div.proc-diagram-wrap
              [diagram d {:selected @sel :on-step #(pick! sel %) :words ws
                          :start {:label (if (actions/busy? gid pid "start") (t :ui/proc-starting) (if a (actions/label a) (t :ui/proc-start)))
                                  :busy? (actions/busy? gid pid "start")
                                  :title (t :ui/proc-start-aria {"{name}" title}) :on-start on-start}}]
              (when @pop [start-popover d ws #(reset! pop false)])]
             (when-let [s @sel]
               ^{:key s}
               [step-sheet sel s popup
                (when (#{"AIStep" "DecisionStep"} (some #(when (= s (:id %)) (:kind %)) (:steps d)))
                  [ai-panel gid pid s])])])])])
    (finally (stop!))))

;; --- the case page --------------------------------------------------------------------------

(defn- who-line [{:keys [kind name model rung]}]
  (case kind
    nil nil
    "person" [:span.proc-who.person [icons/icon :person] name]
    "ai" [:span.proc-who.ai [icons/icon :spark] (t :ui/proc-who-ai {"{name}" (or model "")})
          (when rung [:span.muted " · " (i18n/enum-label "proc-rung" (keyword rung))])]
    [:span.proc-who.system [icons/icon :gear] (or name (t :ui/proc-who-system))]))

(defn- evidence-line [{:strs [labels correct lower-bound threshold climbed]}]
  [:span.proc-evidence
   (when labels (t :ui/proc-evidence {"{labels}" (str (i18n/num correct) " / " (i18n/num labels)) "{lb}" (pct lower-bound) "{th}" (pct threshold)}))
   (when climbed [:<> " · " (t :ui/proc-climbed {"{why}" climbed})])])

(defn- timeline [runs ws]
  [:ol.proc-timeline
   (for [{:keys [id step-title step-i18n title kind started ended outcome who decision receipts documents]} runs
        :let [step-title (profile/shown {:title step-title :i18n step-i18n} :title)]]
     ^{:key id}
     [:li.proc-run {:data-run id :class (if ended "ended" "running")}
      [:div.proc-run-head
       [:b (or step-title title)] " " [who-line who]]
      [:div.muted.proc-run-time (when-said started) (if ended (str " → " (when-said ended)) [:<> " · " (t :ui/proc-running-now)])]
      (when outcome [:div.proc-run-outcome (t :ui/proc-outcome {"{o}" (word ws outcome)})])
      (when (= "AIStep" kind) [:div.proc-advice (t :ui/proc-advice)])
      (when decision
        [:div.proc-decision
         [:span (i18n/enum-label "proc-rung" (keyword (or (:rung decision) "rules")))]
         (when (:row decision) [:span.muted (str " · #" (:row decision))])
         (when-let [ev (:evidence decision)] [:<> " · " [evidence-line ev]])])
      (when (seq receipts)
        [:ul.proc-receipts
         (for [{rid :id :keys [title status channel by message]} receipts]
           ^{:key rid}
           [:li.proc-receipt {:class (str "st-" status)}
            [:span.proc-receipt-status (i18n/enum-label "proc-status" (keyword (or status "success")))]
            " " title (when channel [:span.muted " · " channel]) (when (and message (not by)) [:span.muted " — " message])])])
      (when (seq documents)
        [:ul.proc-documents
         (for [{did :id :keys [name size]} documents] ^{:key did} [:li [icons/icon :clip] name (when size [:span.muted (str " · " size " B")])])])])])

(defn- facts
  "Fields `fs` ([[name value]] as the server read them) of a node of type
   `kind` as a reader reads them: each by its declaration's label, its value
   by its enum's words (`fields/shown-text`); a field the type does not
   declare by its name in words."
  [p kind node fs]
  (let [by (into {} (for [f (when (and kind (typing/checked? p kind)) (:fields (typing/describe p kind)))] [(:name f) f]))]
    [:dl.proc-fields
     (for [[k v] fs :let [f (get by k)]]
       ^{:key k} [:<> [:dt {:data-field k} (if f (fields/field-label f) (fields/humanize k))]
                  [:dd (if f (fields/shown-text node f v) (fields/shown-value node v))]])]))

(defn- who-decides "A card's roles in words, or «anyone»." [{:keys [roles]}]
  (if (seq roles) (str/join ", " (map fields/humanize roles)) (t :ui/proc-anyone)))

(defn- waiting
  "What the case waits on: per card, «Waiting for: <roles> — step <step> ·
   due <in …>» (the date on hover); then its decision — the task card itself
   (conv/task-card) when this person may decide it, else in one line why not:
   they started the case, decided an earlier step, lack the role, it is past
   its deadline, or someone decided it already (who, when). `reload!` after a
   decision: the case moves on."
  [cards d ws reload!]
  (let [step-title (fn [sid] (or (some #(when (= sid (:id %)) (profile/shown % :title)) (:steps d)) sid))]
    [:<>
     (for [{:keys [id status deadline step may why decider-name decided-by claimed-at outcome] :as c} cards
           :let [role (who-decides c) open? (= "open" status)]]
       ^{:key id}
       [:section.proc-waiting {:data-card id :class (when-not open? "settled")}
        [:p.proc-waiting-head {:role "status"}
         [icons/icon (if open? :clock :person)]
         [:span (t (if open? :ui/proc-waiting :ui/proc-waited) {"{who}" role "{step}" (step-title step)})]
         (when (and open? deadline)
           [:<> " · " [:time.proc-due {:date-time (.toISOString (js/Date. deadline)) :title (when-said deadline)}
                       (t :ui/proc-due {"{when}" (i18n/relative deadline)})]])]
        (cond
          may [:ul.task-cards [conv/task-card c (constantly nil) {:here? true :on-decided reload! :words ws}]]
          :else
          [:p.muted.proc-why {:data-why why}
           (case why
             "initiator" (t :ui/proc-why-initiator {"{role}" role})
             "excluded" (t :ui/proc-why-excluded {"{role}" role})
             "role" (t :ui/proc-why-role {"{role}" role})
             "expired" (t :ui/task-expired)
             "withdrawn" (t :ui/task-withdrawn)
             "decided" (t :ui/proc-why-decided {"{name}" (or (not-empty decider-name) decided-by) "{when}" (when-said claimed-at) "{outcome}" (word ws outcome)})
             (t :ui/proc-why-role {"{role}" role}))])])]))

(defn- step-strip
  "The case's diagram FOLDED: its steps in the diagram's order (layer by
   layer) on one line — done ✓, the current one marked, the rest to come;
   a tap anywhere on it unfolds the diagram (`open!`)."
  [d current done open!]
  (let [{:keys [at]} (layout d)
        done (set done)
        steps (sort-by (fn [{:keys [id]}] (let [[x y] (at id)] [(or y 1e9) (or x 0)])) (:steps d))]
    [:button.proc-strip {:aria-expanded false :aria-label (t :ui/proc-diagram-unfold) :title (t :ui/proc-diagram-unfold) :on-click open!}
     ;; the current step brought into sight (the strip scrolls sideways; a tap unfolds)
     (into [:span.proc-strip-steps {:ref (fn [^js el] (when-let [^js c (some-> el (.querySelector ".current"))]
                                                       (set! (.-scrollLeft el) (max 0 (- (.-offsetLeft c) (.-offsetLeft el) 48)))))}]
           (for [{:keys [id] :as st} steps :let [title (profile/shown st :title)]]
             [:span.proc-strip-step {:data-step id :class (cond (= id current) "current" (done id) "done")}
              (when (and (done id) (not= id current)) [:span.proc-strip-mark "✓"]) title]))
     [:span.proc-strip-open (t :ui/proc-diagram-unfold)]]))

(defn case-page
  "#/g/<cases>/case/<id>: the case — its fields by their labels, the Start
   form's parts each a group under its relation's name, its references — its
   actions, the diagram with its position, the timeline."
  [gid cid popup]
  (r/with-let [[v stop! reload!] (asking {:op "case" :graph gid :case cid :author (identity/current)}) sel (r/atom nil)
               whole? (r/atom false)   ; the diagram unfolded from its strip
               ;; the top bar names the case and its process, never the cases graph (`heading`)
               _ (add-watch v ::heading (fn [_ _ _ x] (reset! heading (when-let [c (and (map? x) (:case x))]
                                                                         {:graph gid :case cid :title (case-title c)
                                                                          :process (profile/shown {:title (:process-title c) :i18n (:process-i18n c)} :title)}))))]
    (let [{c :case d :diagram :keys [runs current done cards] :as x} @v
          kg (store/kg-of gid) p (some-> kg store/profile-of)
          ws (outcome-words gid)
          node-href #(str "#/g/" (enc %1) "/c/" (enc %2))]
      [:div.page.proc-page.proc-case
       (cond
         (= :loading x) [:p.muted (t :ui/home-loading)]
         (nil? x) [:p.muted (t :ui/proc-not-found)]
         :else
         [:<>
          [:p.proc-crumb [:a {:href "#/processes"} (t :ui/processes)] " ›"]
          [:h2 [:span.proc-case-title {:title cid} (case-title c)] " " (when (:state c) [:span.proc-count {:class (str "st-" (:state c))} [state-glyph (:state c)] (state-label (:state c))])
           ;; how it ended, when an end step said so (pack 1.10.0)
           (when-let [e (:end-state c)] [:span.kind-tag.proc-end-state {:data-end e} (t :ui/proc-end-state {"{state}" (end-label e)})])]
          [:p.muted.proc-case-meta
           [:a.proc-conv-link {:href (node-href gid cid)} [icons/icon :chat] (t :ui/proc-conversation)]]
          ;; what it waits on, and the decision right here when it is this person's
          (when (seq cards) [waiting cards d ws reload!])
          (when (seq (:fields c)) [facts p (get-in kg [:concepts cid :kind]) cid (:fields c)])
          ;; the Start form's parts (in this graph): a group per relation, each part its name, type and fields
          (for [[rel ps] (group-by :relation (:parts c))]
            ^{:key rel}
            [:section.proc-parts {:data-relation rel}
             [:h4 (profile/heading (profile/label p (keyword rel)))]
             (for [{:keys [id title type fields]} ps :let [k (some-> type keyword)]]
               ^{:key id}
               [:div.proc-part
                [:div.proc-part-head [:a {:href (node-href gid id)} title]
                 (when k [:span.type-chip (profile/kind-label p k)])]
                (when (seq fields) [facts p k id fields])])])
          ;; its references: ids in the graph Start ran on (an edge cannot cross graphs), named by their titles there
          (when-let [{g :graph ids :ids} (:references c)]
            (let [rk (store/kg-of g)]
              [:dl.proc-fields.proc-refs
               (for [[rel xs] ids]
                 ^{:key rel} [:<> [:dt (profile/heading (profile/label p (if (keyword? rel) rel (keyword rel))))]
                              [:dd (for [x xs] ^{:key x} [:<> [:a {:href (node-href g x)} (or (some-> (get-in rk [:concepts x]) (profile/shown :title)) x)] " "])]])]))
          ;; Cancel undoes the case: asked in place, set apart from «Where is it»
          (if (:available? x) [actions/section gid cid {:confirm {"cancel" (t :ui/proc-cancel-confirm)} :apart #{"cancel"}
                                                         :icons {"where-is-it" :map-pin "retry" :rotate-cw "cancel" :circle-x "reconcile" :refresh-ccw-dot}}]
            [unavailable])
          (when d
            (if @whole?
              [:<>
               [:button.btn.proc-fold {:aria-expanded true :on-click #(reset! whole? false)} (t :ui/proc-diagram-fold)]
               [:div.proc-split
                [:div.proc-diagram-wrap [diagram d {:current current :done done :selected @sel :on-step #(pick! sel %) :words ws}]]
                (when-let [s @sel] ^{:key s} [step-sheet sel s popup nil])]]
              [step-strip d current done #(reset! whole? true)]))
          [:h3 (t :ui/proc-timeline)]
          [timeline runs ws]
          [details (when-let [r (:release c)] {:version r}) (store/graph-title gid)]])])
    ;; a Cancel left asking must not greet the next visit (`actions/confirming` outlives a page)
    (finally (stop!) (actions/forget-confirm!) (reset! heading nil))))
