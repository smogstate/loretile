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
            [loretile.conversations :as conv]
            [loretile.fields :as fields]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.identity :as identity]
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

(defn- start-opts
  "What Flow's Start says in its dialog: the process and its release, «Start case», «Starting…»."
  [title release]
  {:name title :subtitle (when release (t :ui/proc-release {"{version}" (:version release)}))
   :submit {"start" (t :ui/proc-start-case)} :busy {"start" (t :ui/proc-starting)}})

(def ^:private states ["running" "parked" "failed" "completed" "cancelled"])
(defn- state-label [s] (i18n/enum-label "proc-state" (keyword s)))

(defn- counts [cs]
  [:span.proc-counts
   (for [s states :let [n (get cs s 0)] :when (or (pos? n) (#{"running" "parked" "failed" "completed"} s))]
     ^{:key s} [:span.proc-count {:class (when (pos? n) (str "st-" s)) :data-state s} (state-label s) " " [:b n]])])

(defn- release-line [rel]
  (if rel
    [:span.proc-release (t :ui/proc-release {"{version}" (:version rel)})]
    [:span.proc-release.muted (t :ui/proc-no-release)]))

(defn health
  "Operators' status: does Flow's edge answer, when it last did, cases parked."
  [{:keys [available? seen parked]}]
  [:p.proc-health {:class (if available? "ok" "down")}
   [:span.proc-dot] (if available? (t :ui/proc-health-ok) (t :ui/proc-unavailable))
   (when seen [:span.muted " · " (t :ui/proc-seen {"{when}" (when-said seen)})])
   (when parked [:span " · " (t :ui/proc-parked {"{n}" parked})])])

(defn page
  "#/processes — one row per process; `graph-name` names a graph as the app does."
  [{:keys [graph-name]}]
  (r/with-let [_ (refresh!)
               _ (add-watch actions/answered ::list (fn [_ _ _ _] (refresh!) (js/setTimeout refresh! 1500)))]
    (let [{:keys [processes operator?] :as v} @listed]
      [:div.page.proc-page
       [:h2 [icons/icon :play] (t :ui/processes)]
       (when operator? [health v])
       (cond (nil? v) [:p.muted (t :ui/home-loading)]
             (empty? processes) [:p.muted.proc-none (t :ui/proc-none)]
             :else
             [:ul.proc-list
              (for [{:keys [graph graph-title id release] cs :counts :as row} processes :let [title (profile/shown row :title)]]
                ^{:key (str graph "/" id)}
                [:li.proc-row {:data-process id}
                 [:div.proc-row-head
                  [:a.proc-title {:href (process-href graph id)} title]
                  [:span.muted.proc-graph (or (when graph-name (graph-name graph)) graph-title)]]
                 [:div.proc-row-meta [release-line release] [counts cs]]
                 (if (available?) [actions/section graph id (start-opts title release)] [unavailable])])])])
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

(defn diagram
  "Process diagram `d` ({:start :steps :edges}) as an SVG; `opts` {:current step
   :done #{steps} :selected step :on-step (fn [id]) :words (`outcome-words`)}.
   Ways' names over every line, each placed clear of the steps, the other
   ways and each other (`place-labels`)."
  [d {:keys [current done selected on-step words]}]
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
     (for [{:keys [id kind] :as st} (:steps d) :let [[x y] (at id) title (profile/shown st :title)] :when x]
       ^{:key id}
       [:g.proc-step {:class [(when (= id current) "current") (when (done id) "done") (when (= id selected) "selected")]
                      :data-step id :data-kind kind :role "button" :tab-index 0
                      :transform (str "translate(" x "," y ")")
                      :on-click #(when on-step (on-step id))
                      :on-key-down #(when (and on-step (#{"Enter" " "} (.-key %))) (.preventDefault %) (on-step id))}
        [:title title]
        [:rect {:width bw :height bh :rx 8}]
        (when-let [g (glyphs kind)]
          (into [:g.proc-glyph {:transform "translate(10,13) scale(0.8)"}] (for [d (icons/icon-paths g)] [:path {:d d}])))
        [:text.proc-step-title {:x 38 :y (+ (/ bh 2) 5)} (clip (str title) 18)]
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
         (let [{:keys [auto-threshold min-labels spot-check person-only]} thresholds]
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

(defn process-page
  "#/g/<definitions>/process/<id>: the diagram; a tapped step's popup (`popup`,
   the map's) beside it, with its AI panel."
  [gid pid popup]
  (r/with-let [[v stop!] (asking {:op "process" :graph gid :process pid}) sel (r/atom nil)]
    (let [{:keys [release cases] d :diagram :as x} @v
          title (profile/shown x :title)
          ws (outcome-words gid)]
      [:div.page.proc-page.proc-process
       (cond
         (= :loading x) [:p.muted (t :ui/home-loading)]
         (nil? x) [:p.muted (t :ui/proc-not-found)]
         :else
         [:<>
          [:p.proc-crumb [:a {:href "#/processes"} (t :ui/processes)] " ›"]
          [:h2 title]
          [:div.proc-row-meta [release-line release]]
          (if (:available? x) [actions/section gid pid (start-opts title release)] [unavailable])
          [:div.proc-split
           [:div.proc-diagram-wrap [diagram d {:selected @sel :on-step #(pick! sel %) :words ws}]]
           (when-let [s @sel]
             ^{:key s}
             [step-sheet sel s popup
              (when (#{"AIStep" "DecisionStep"} (some #(when (= s (:id %)) (:kind %)) (:steps d)))
                [ai-panel gid pid s])])]
          [:h3 (t :ui/proc-cases)]
          (if (seq cases)
            [:ul.proc-cases
             (for [{:keys [graph id state] :as c} cases]
               ^{:key (str graph "/" id)}
               [:li [:a.proc-case-link {:href (case-href graph id) :title id} (case-title c)] " " [:span.proc-count {:class (str "st-" state)} (state-label state)]])]
            [:p.muted (t :ui/proc-no-cases)])])])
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
               ;; just started here (actions/started): said once its title is read
               said! (fn [x] (when (and (not= :loading x) (= @actions/started [gid cid]))
                               (reset! actions/started nil)
                               (@actions/say! (if-let [c (:case x)] (t :ui/proc-case-started {"{title}" (case-title c)}) (t :ui/proc-case-started-bare)))))
               _ (add-watch v ::started (fn [_ _ _ x] (said! x)))
               _ (said! @v)]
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
          [:h2 [:span.proc-case-title {:title cid} (case-title c)] " " (when (:state c) [:span.proc-count {:class (str "st-" (:state c))} (state-label (:state c))])]
          [:p.muted.proc-case-meta
           (when (:release c) [:span (t :ui/proc-release {"{version}" (:release c)})])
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
          (if (:available? x) [actions/section gid cid {:confirm {"cancel" (t :ui/proc-cancel-confirm)} :apart #{"cancel"}}] [unavailable])
          (when d
            (if @whole?
              [:<>
               [:button.btn.proc-fold {:aria-expanded true :on-click #(reset! whole? false)} (t :ui/proc-diagram-fold)]
               [:div.proc-split
                [:div.proc-diagram-wrap [diagram d {:current current :done done :selected @sel :on-step #(pick! sel %) :words ws}]]
                (when-let [s @sel] ^{:key s} [step-sheet sel s popup nil])]]
              [step-strip d current done #(reset! whole? true)]))
          [:h3 (t :ui/proc-timeline)]
          [timeline runs ws]])])
    ;; a Cancel left asking must not greet the next visit (`actions/confirming` outlives a page)
    (finally (stop!) (actions/forget-confirm!))))
