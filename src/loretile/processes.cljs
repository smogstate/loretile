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
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.store :as store]))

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
  (r/with-let [_ (refresh!)]
    (let [{:keys [processes operator?] :as v} @listed]
      [:div.page.proc-page
       [:h2 [icons/icon :play] (t :ui/processes)]
       (when operator? [health v])
       (cond (nil? v) [:p.muted (t :ui/home-loading)]
             (empty? processes) [:p.muted.proc-none (t :ui/proc-none)]
             :else
             [:ul.proc-list
              (for [{:keys [graph graph-title id title release] cs :counts} processes]
                ^{:key (str graph "/" id)}
                [:li.proc-row {:data-process id}
                 [:div.proc-row-head
                  [:a.proc-title {:href (process-href graph id)} title]
                  [:span.muted.proc-graph (or (when graph-name (graph-name graph)) graph-title)]]
                 [:div.proc-row-meta [release-line release] [counts cs]]
                 (if (available?) [actions/section graph id] [unavailable])])])])
    (finally (js/clearTimeout @again))))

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

(defn diagram
  "Process diagram `d` ({:start :steps :edges}) as an SVG; `opts` {:current step
   :done #{steps} :selected step :on-step (fn [id])}."
  [d {:keys [current done selected on-step]}]
  (let [{:keys [at back w h]} (layout d)
        done (set done)
        pad 24 side 60 lane (+ w 18)
        n-back (atom 0) n-skip (atom 0) labelled (atom {})]
    [:svg.proc-diagram {:viewBox (str (- (+ pad side)) " " (- pad) " " (+ w (* 2 (+ pad side))) " " (+ h (* 2 pad)))
                        :aria-label (t :ui/proc-diagram)
                        :style {:max-width (str (+ w (* 2 (+ pad side))) "px")}}
     [:defs [:marker {:id "proc-arrow" :viewBox "0 0 10 10" :refX 9 :refY 5 :markerWidth 7 :markerHeight 7 :orient "auto-start-reverse"}
             [:path {:d "M0 0L10 5L0 10z" :class "proc-arrow"}]]]
     (for [[i {:keys [from to kind outcomes]}] (map-indexed vector (:edges d))
           :let [[x1 y1] (at from) [x2 y2] (at to)] :when (and x1 x2)]
       (let [loop? (back [from to])
             ;; a way past a layer goes round a side — the side its box is on — so it never runs under a box;
             ;; a loop back always on the right
             skip? (and (not loop?) (> (- y2 y1) (* 1.5 (+ bh gy))))
             right? (or loop? (and skip? (> (+ x1 (/ bw 2)) (/ w 2))))
             xs (cond right? (+ lane (* 12 (swap! n-back inc))) skip? (- -14 (* 12 (swap! n-skip inc))))
             [ex1 ex2] (if right? [(+ x1 bw) (+ x2 bw)] [x1 x2])
             path (if (or loop? skip?)
                    (str "M" ex1 " " (+ y1 (/ bh 2)) " C" xs " " (+ y1 (/ bh 2)) " " xs " " (+ y2 (/ bh 2)) " " ex2 " " (+ y2 (/ bh 2)))
                    (let [ax (+ x1 (/ bw 2)) ay (+ y1 bh) bx (+ x2 (/ bw 2)) m (/ (+ ay y2) 2)]
                      (str "M" ax " " ay " C" ax " " m " " bx " " m " " bx " " y2)))
             label (cond (= "deadline" kind) (t :ui/proc-deadline) (seq outcomes) (str/join ", " outcomes))]
         ^{:key i}
         [:g.proc-edge {:class [(str "k-" kind) (when loop? "loop") (when skip? "skip")]}
          [:path {:d path :marker-end "url(#proc-arrow)"}]
          (when label
            (let [;; a side way's label beside the step it reaches
                  [lx ly] (if xs [(if right? (+ ex2 6) (- ex2 6)) (- (+ y2 (/ bh 2)) 7 (* 12 (get (swap! labelled update [to right?] (fnil inc -1)) [to right?])))] [(/ (+ x1 x2 bw) 2) (/ (+ y1 bh y2) 2)])]
              [:text.proc-edge-label {:x lx :y ly :text-anchor (cond (nil? xs) "middle" right? "start" :else "end")} (clip label 24)]))]))
     (for [{:keys [id title kind]} (:steps d) :let [[x y] (at id)] :when x]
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

(defn- pct [x] (if (number? x) (str (.toFixed (* 100 x) 1) " %") "—"))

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
          (for [[i {:keys [rung title model samples]}] (map-indexed vector ladder)]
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
                      ^{:key o} [:tr {:data-outcome o} [:td o] [:td.num (str correct " / " labels)] [:td.num (pct lower-bound)] [:td.num (pct threshold)]])]]
           [:p.muted (t :ui/proc-accuracy-none)])
         [:p.muted.proc-gap (t :ui/proc-accuracy-gap)]
         (when (seq decisions)
           [:<> [:h4 (t :ui/proc-recent)]
            [:ul.proc-recent (for [[i {:keys [at outcome rung]}] (map-indexed vector decisions)]
                               ^{:key i} [:li (when-said at) " · " [:b outcome] " · " (i18n/enum-label "proc-rung" (keyword (or rung "person")))])]])
         (when (seq checks)
           [:<> [:h4 (t :ui/proc-checks)]
            [:ul.proc-checks (for [[n {:keys [status summary]}] checks]
                               ^{:key n} [:li {:data-check n :class (str "st-" status)} [:b n] " · " status (when summary [:span.muted " — " summary])])]])]))))

;; --- the process page -----------------------------------------------------------------------

(defn process-page
  "#/g/<definitions>/process/<id>: the diagram; a tapped step's popup (`popup`,
   the map's) beside it, with its AI panel."
  [gid pid popup]
  (r/with-let [v (r/atom :loading) sel (r/atom nil)
               _ (-> (call! {:op "process" :graph gid :process pid}) (p/then #(reset! v %)) (p/catch #(reset! v nil)))]
    (let [{:keys [title release cases] d :diagram :as x} @v]
      [:div.page.proc-page.proc-process
       (cond
         (= :loading x) [:p.muted (t :ui/home-loading)]
         (nil? x) [:p.muted (t :ui/proc-not-found)]
         :else
         [:<>
          [:p.proc-crumb [:a {:href "#/processes"} (t :ui/processes)] " ›"]
          [:h2 title]
          [:div.proc-row-meta [release-line release]]
          (if (:available? x) [actions/section gid pid] [unavailable])
          [:div.proc-split
           [:div.proc-diagram-wrap [diagram d {:selected @sel :on-step #(reset! sel %)}]]
           (when-let [s @sel]
             ^{:key s}
             [:aside.proc-step-panel
              [popup s]
              (when (#{"AIStep" "DecisionStep"} (some #(when (= s (:id %)) (:kind %)) (:steps d)))
                [ai-panel gid pid s])])]
          [:h3 (t :ui/proc-cases)]
          (if (seq cases)
            [:ul.proc-cases
             (for [{:keys [graph id title state]} cases]
               ^{:key (str graph "/" id)}
               [:li [:a.proc-case-link {:href (case-href graph id)} title] " " [:span.proc-count {:class (str "st-" state)} (state-label state)]])]
            [:p.muted (t :ui/proc-no-cases)])])])))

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
   (when labels (t :ui/proc-evidence {"{labels}" (str correct " / " labels) "{lb}" (pct lower-bound) "{th}" (pct threshold)}))
   (when climbed [:<> " · " (t :ui/proc-climbed {"{why}" climbed})])])

(defn- timeline [runs]
  [:ol.proc-timeline
   (for [{:keys [id step-title title kind started ended outcome who decision receipts documents]} runs]
     ^{:key id}
     [:li.proc-run {:data-run id :class (if ended "ended" "running")}
      [:div.proc-run-head
       [:b (or step-title title)] " " [who-line who]]
      [:div.muted.proc-run-time (when-said started) (if ended (str " → " (when-said ended)) [:<> " · " (t :ui/proc-running-now)])]
      (when outcome [:div.proc-run-outcome (t :ui/proc-outcome {"{o}" outcome})])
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

(defn case-page
  "#/g/<cases>/case/<id>: the case, its actions, the diagram with its position, the timeline."
  [gid cid popup]
  (r/with-let [v (r/atom :loading) sel (r/atom nil)
               _ (-> (call! {:op "case" :graph gid :case cid}) (p/then #(reset! v %)) (p/catch #(reset! v nil)))]
    (let [{c :case d :diagram :keys [runs current done] :as x} @v]
      [:div.page.proc-page.proc-case
       (cond
         (= :loading x) [:p.muted (t :ui/home-loading)]
         (nil? x) [:p.muted (t :ui/proc-not-found)]
         :else
         [:<>
          [:p.proc-crumb [:a {:href "#/processes"} (t :ui/processes)] " ›"]
          [:h2 (:title c) " " (when (:state c) [:span.proc-count {:class (str "st-" (:state c))} (state-label (:state c))])]
          [:p.muted.proc-case-meta
           (when (:release c) [:span (t :ui/proc-release {"{version}" (:release c)})])
           [:a.proc-conv-link {:href (str "#/g/" (enc gid) "/c/" (enc cid))} [icons/icon :chat] (t :ui/proc-conversation)]]
          (when (seq (:fields c))
            [:dl.proc-fields (for [[k val] (:fields c)] ^{:key k} [:<> [:dt k] [:dd (str val)]])])
          ;; the Start form's parts (in this graph) and its references (ids in the graph Start ran on)
          (for [{:keys [relation id title fields]} (:parts c)]
            ^{:key id} [:dl.proc-fields [:dt relation] [:dd [:a {:href (str "#/g/" (enc gid) "/c/" (enc id))} title]]
                        (for [[k val] fields] ^{:key k} [:<> [:dt k] [:dd (str val)]])])
          (when-let [{g :graph ids :ids} (:references c)]
            [:dl.proc-fields (for [[rel xs] ids] ^{:key rel} [:<> [:dt (name rel)] [:dd (for [x xs] ^{:key x} [:<> [:a {:href (str "#/g/" (enc g) "/c/" (enc x))} x] " "])]])])
          (if (:available? x) [actions/section gid cid] [unavailable])
          (when d
            [:div.proc-split
             [:div.proc-diagram-wrap [diagram d {:current current :done done :selected @sel :on-step #(reset! sel %)}]]
             (when-let [s @sel] ^{:key s} [:aside.proc-step-panel [popup s]])])
          [:h3 (t :ui/proc-timeline)]
          [timeline runs]])])))
