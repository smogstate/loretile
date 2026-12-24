(ns loretile.kpi
  "THE KPI PAGE, the core's (`#/kpi`, wiki/Code.md § KPIs): what the core
   records, computed by the server (`POST /api/kpi {:days :graph?}`,
   loretile.server.kpi) over the graphs the person reads — or one of them.
   A period (7 / 30 / 90 days) and a graph picker, both named in the address
   (#/kpi?days=30&graph=…: a link opens what it shows); each KPI a tile (Home's
   tiles and number) with a sparkline, a status in words beside any colour,
   and where it names graphs, a click into them. Nothing Flow-specific."
  (:require [cljs.reader :as reader]
            [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.home :as home]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.scene :as scene]
            [loretile.store :as store]))

(def ^:private period-key "loretile-kpi-days")   ; localStorage (the default) and this tab's sessionStorage
(def ^:private graph-key "loretile-kpi-graph")   ; this tab's sessionStorage

(defn- read-st [^js st k] (try (some-> (.getItem st k) reader/read-string) (catch :default _ nil)))

(defonce days (r/atom (let [d (or (read-st js/sessionStorage period-key) (read-st js/localStorage period-key))]
                        (if (#{7 30 90} d) d 30))))
(defonce graph (r/atom (let [g (read-st js/sessionStorage graph-key)] (when (string? g) g))))
(defonce data (r/atom nil))   ; the server's answer, :loading, or {:error}
(defonce ^:private known (r/atom []))   ; the graphs to pick from, kept while the next answer loads
(defonce ^:private asked (atom 0))

(defn load! []
  (let [n (swap! asked inc)]
    (reset! data :loading)
    (-> (js/fetch "api/kpi" #js {:method "POST" :headers #js {"content-type" "application/edn"}
                                 :body (pr-str (cond-> {:days @days} @graph (assoc :graph @graph)))})
        (p/then (fn [^js res] (p/let [text (.text res)]
                                (let [v (try (reader/read-string text) (catch :default _ {:error text}))]
                                  (cond (.-ok res) v
                                        ;; a graph gone or no longer readable: back to all of them
                                        (and (= 404 (.-status res)) @graph) (do (reset! graph nil) ::again)
                                        :else {:error (or (:error v) (str "HTTP " (.-status res)))})))))
        (p/then (fn [v] (when (= n @asked) (cond (= ::again v) (load!)
                                                  :else (do (when (:graphs v) (reset! known (:graphs v))) (reset! data v))))))
        (p/catch (fn [e] (when (= n @asked) (reset! data {:error (ex-message e)})))))))

(defn- address
  "#/kpi with period `d` and graph `g` (nil: all) — a link names what it shows."
  [d g]
  (str "#/kpi?days=" d (when g (str "&graph=" (js/encodeURIComponent g)))))

(defn- from-address!
  "The period and graph the address names (#/kpi?days=…&graph=…), over what
   this tab chose last."
  []
  (let [q (js/URLSearchParams. (or (second (re-find #"^#/kpi\?(.*)$" (str js/location.hash))) ""))
        d (js/parseInt (.get q "days") 10)
        g (.get q "graph")]
    (when (#{7 30 90} d) (reset! days d))
    (when (.has q "graph") (reset! graph (not-empty g)))))

(defn- name-address!
  "The address names what the page shows (replaced: no history entry) — also
   after a plain #/kpi reached it (the drawer's)."
  []
  (let [a (address @days @graph)]
    (when (and (str/starts-with? (str js/location.hash) "#/kpi") (not= a js/location.hash))
      (.replaceState js/history js/history.state "" a))))

(defn- chose! [d g]
  (reset! days d) (reset! graph g)
  (store/write! period-key (pr-str d))
  (store/write! js/sessionStorage period-key (pr-str d))
  (store/write! js/sessionStorage graph-key (pr-str g))
  (name-address!)
  (load!))

;; --- pieces ----------------------------------------------------------------------------------

(defn- n [x] (i18n/num (or x 0)))

(defn- age [ms]
  (when (number? ms)
    (let [m (quot ms 60000)]
      (cond (>= m 1440) (t :ui/kpi-age-d {"{n}" (quot m 1440)})
            (>= m 60) (t :ui/kpi-age-h {"{n}" (quot m 60)})
            :else (t :ui/kpi-age-m {"{n}" m})))))

(defn sparkline
  "The series `vs` as a line, inline SVG; read aloud as its values."
  [vs]
  (when (seq vs)
    (let [top (max 1 (apply max vs)) k (max 1 (dec (count vs)))
          pts (map-indexed (fn [i v] (str (* 100 (/ i k)) "," (- 22 (* 20 (/ v top))))) vs)]
      [:svg.kpi-spark {:viewBox "0 0 100 24" :preserve-aspect-ratio "none" :role "img"
                       :aria-label (t :ui/kpi-trend {"{values}" (apply str (interpose ", " vs))})}
       [:polyline {:points (apply str (interpose " " pts)) :fill "none" :vector-effect "non-scaling-stroke"}]])))

(defn- status [s]
  (when s
    [:span.kpi-status {:class s}
     (case s "ok" (t :ui/kpi-status-ok) "warn" (t :ui/kpi-status-warn) (t :ui/kpi-status-low))]))

(defn- graph-href [gid] (str "#/g/" (js/encodeURIComponent gid)))

(defn- graph-rows
  "A KPI's graphs, the biggest first: each a link (`href`) or a button (`f`)."
  [rows k {:keys [f]}]
  (when (seq rows)
    [:ul.tile-links
     (for [{:keys [id title] :as g} rows]
       ^{:key id}
       [:li (if f
              [:button.link.kpi-open {:on-click #(f id)} (or title id)]
              [:a {:href (graph-href id)} (or title id)])
        (when k [:span.muted (str " · " (n (get g k)))])])]))

(defn- tile [{:keys [cls title value sub status-of series extra]}]
  [:li.tile.small {:class (str "kpi-" cls)}
   [:div.tile-head [:h3.tile-title {:title title} title] [status status-of]]
   [:div.tile-body
    [:div.tile-number value]
    (for [[i s] (map-indexed vector (if (sequential? sub) sub [sub])) :when s] ^{:key i} [:p.muted.kpi-sub s])
    [sparkline series]
    extra]])

(defn- pct [v] (if (number? v) (str v "%") "—"))
(defn- with-age [k ms] (some->> (age ms) (hash-map "{age}") (t k)))

(defn- group [title & ts]
  [:section.kpi-group
   [:h3.kpi-group-title title]
   (into [:ul.home-grid.kpi-grid] (remove nil? ts))])

(defn- tiles [{:keys [kpis]}]
  (let [{:keys [tokens coverage reviews review-lag reopened conversations new-nodes new-graphs stale gaps
                orphans conformance link-gaps model answered acceptance held contributors mix changesets]} kpis
        in (t :ui/kpi-in-period {"{n}" @days})
        now (t :ui/kpi-now)
        warn-if (fn [v] (if (pos? (or v 0)) "warn" "ok"))
        unreviewed! (fn [gid] (home/open-graph! gid #(scene/draft! [{:step "unreviewed"}])))
        ontology! (fn [gid] (home/open-graph! gid #(set! (.-hash js/location) "#/ontology")))]
    [:<>
     [group (t :ui/kpi-group-review)
      [tile {:cls "coverage" :title (t :ui/kpi-coverage) :value (pct (:value coverage))
             :status-of (when-let [v (:value coverage)] (cond (>= v 80) "ok" (>= v 50) "warn" :else "low"))
             :sub [now
                   (if (pos? (:accepted coverage))
                     (t :ui/kpi-coverage-of {"{reviewed}" (n (:reviewed coverage)) "{accepted}" (n (:accepted coverage)) "{n}" (n (:unreviewed coverage))})
                     (t :ui/kpi-nothing))
                   (with-age :ui/kpi-oldest (:oldest-ms coverage))]
             :extra [graph-rows (:graphs coverage) :unreviewed {:f unreviewed!}]}]
      [tile {:cls "reviews" :title (t :ui/kpi-reviews) :value (n (:value reviews)) :sub in :series (:series reviews)}]
      [tile {:cls "review-lag" :title (t :ui/kpi-review-lag) :value (or (age (:value review-lag)) "—") :sub [in (t :ui/kpi-review-lag-sub)]}]
      [tile {:cls "reopened" :title (t :ui/kpi-reopened) :value (n (:value reopened)) :series (:series reopened)
             :sub [in (t :ui/kpi-reopened-sub)]}]]
     [group (t :ui/kpi-group-quality)
      [tile {:cls "conformance" :title (t :ui/kpi-conformance) :value (pct (:value conformance))
             :status-of (when (:value conformance) (if (pos? (:bad conformance)) "low" "ok"))
             :sub [now (t :ui/kpi-conformance-sub {"{bad}" (n (:bad conformance)) "{n}" (n (:checked conformance))})
                   (when (:capped conformance) (t :ui/kpi-conformance-capped {"{n}" 2000}))]
             :extra [graph-rows (:graphs conformance) :bad {}]}]
      [tile {:cls "link-gaps" :title (t :ui/kpi-link-gaps) :value (n (:value link-gaps)) :status-of (warn-if (:value link-gaps))
             :sub [now (t :ui/kpi-link-gaps-sub)
                   (when (pos? (:skipped link-gaps)) (t :ui/kpi-link-gaps-skipped {"{n}" (:skipped link-gaps)}))]
             :extra [graph-rows (:graphs link-gaps) :link-gaps {}]}]
      [tile {:cls "orphans" :title (t :ui/kpi-orphans) :value (n (:value orphans)) :status-of (warn-if (:value orphans))
             :sub [now (t :ui/kpi-orphans-sub {"{n}" (n (:of orphans))})]
             :extra [graph-rows (:graphs orphans) :orphans {}]}]
      [tile {:cls "model" :title (t :ui/kpi-model) :value (n (:value model)) :status-of (warn-if (:value model))
             :sub [now (t :ui/kpi-model-sub {"{n}" (:ontologies model)})]
             :extra [graph-rows (:graphs model) :model {:f ontology!}]}]
      [tile {:cls "stale" :title (t :ui/kpi-stale) :value (n (:value stale)) :status-of (warn-if (:value stale)) :sub now
             :extra [graph-rows (:graphs stale) :stale {}]}]]
     [group (t :ui/kpi-group-questions)
      [tile {:cls "answered" :title (t :ui/kpi-answered) :value (pct (:value answered))
             :status-of (when-let [v (:value answered)] (cond (= v 100) "ok" (>= v 50) "warn" :else "low"))
             :sub [now (t :ui/kpi-answered-sub {"{a}" (n (:answered answered)) "{n}" (n (:cqs answered))})]}]
      [tile {:cls "gaps" :title (t :ui/kpi-gaps) :value (n (:value gaps)) :status-of (warn-if (:value gaps)) :sub now
             :extra [graph-rows (:graphs gaps) :gaps {:f ontology!}]}]]
     [group (t :ui/kpi-group-ai)
      [tile {:cls "tokens" :title (t :ui/kpi-tokens) :value (n (:value tokens)) :series (:series tokens)
             :status-of (when-let [cap (:cap tokens)] (let [f (/ (:today tokens) cap)] (cond (>= f 1) "low" (>= f 0.8) "warn" :else "ok")))
             :sub [in
                   (if (:cap tokens)
                     (t :ui/kpi-tokens-today {"{used}" (n (:today tokens)) "{cap}" (n (:cap tokens))})
                     (t :ui/kpi-tokens-no-cap {"{used}" (n (:today tokens))}))
                   (when @graph (t :ui/kpi-tokens-server))]
             :extra (when (seq (:providers tokens))
                      [:ul.tile-links (for [{nm :name v :value} (:providers tokens)] ^{:key nm} [:li nm [:span.muted (str " · " (n v))]])])}]
      [tile {:cls "acceptance" :title (t :ui/kpi-acceptance) :value (pct (:value acceptance)) :series (:series acceptance)
             :sub [in (t :ui/kpi-acceptance-sub {"{a}" (n (:accepted acceptance)) "{r}" (n (:refused acceptance)) "{l}" (n (:left acceptance))})
                   (t :ui/kpi-acceptance-source)]}]
      [tile {:cls "held" :title (t :ui/kpi-held) :value (n (:value held)) :series (:series held)
             :sub [in (t :ui/kpi-held-open {"{n}" (n (:open held))}) (with-age :ui/kpi-held-median (:median-ms held))]}]]
     [group (t :ui/kpi-group-people)
      [tile {:cls "contributors" :title (t :ui/kpi-contributors) :value (n (:value contributors))
             :sub [in (t :ui/kpi-contributors-sub {"{a}" (n (:authors contributors)) "{r}" (n (:reviewers contributors))})]}]
      [tile {:cls "mix" :title (t :ui/kpi-mix) :value (if (pos? (:value mix)) (pct (quot (* 100 (:people mix)) (:value mix))) "—")
             :sub [in (t :ui/kpi-mix-sub {"{p}" (n (:people mix)) "{n}" (n (:value mix))}) (t :ui/kpi-mix-note)]
             :extra (when (seq (:others mix))
                      [:ul.tile-links (for [{nm :name v :value} (:others mix)] ^{:key nm} [:li nm [:span.muted (str " · " (n v))]])])}]
      [tile {:cls "changesets" :title (t :ui/kpi-changesets) :value (n (:value changesets)) :status-of (warn-if (:value changesets)) :sub now
             :extra [graph-rows (:graphs changesets) :changesets {}]}]]
     [group (t :ui/kpi-group-activity)
      [tile {:cls "new-nodes" :title (t :ui/kpi-new-nodes) :value (n (:value new-nodes)) :sub in :series (:series new-nodes)
             :extra [graph-rows (:graphs new-nodes) :added {}]}]
      ;; across graphs only (the server sends none for one graph)
      (when new-graphs
        [tile {:cls "new-graphs" :title (t :ui/kpi-new-graphs) :value (n (:value new-graphs)) :sub in :series (:series new-graphs)
               :extra [graph-rows (:graphs new-graphs) nil {}]}])
      [tile {:cls "conversations" :title (t :ui/kpi-conversations) :value (n (:value conversations)) :series (:series conversations)
             :sub [(str in " · " (t :ui/kpi-conv-sub {"{opened}" (n (:opened conversations)) "{resolved}" (n (:resolved conversations))}))
                   (with-age :ui/kpi-conv-median (:median-ms conversations))
                   (with-age :ui/kpi-conv-oldest (:oldest-ms conversations))]
             :extra [:a.kpi-conversations-link {:href "#/conversations"} (t :ui/conversations)]}]]]))

(defn page []
  (r/with-let [_ (from-address!) _ (load!)]
    (let [v @data
          gs @known
          _ (js/setTimeout name-address! 0)
          ;; the open graph first
          gs (concat (filter #(= @store/current (:id %)) gs) (remove #(= @store/current (:id %)) gs))]
      [:div.page.home-page.kpi-page
       [:div.home-head [:h2 (t :ui/kpi)]]
       [:div.kpi-controls
        [:div.kpi-period {:role "group" :aria-label (t :ui/kpi-period)}
         (for [d [7 30 90]]
           ^{:key d} [:button.chip {:class (when (= d @days) "on") :aria-pressed (= d @days)
                                    :on-click #(chose! d @graph)} (t :ui/kpi-days {"{n}" d})])]
        [:label.kpi-graph-pick [:span.muted (t :ui/kpi-graph)]
         [:select.kpi-graph {:value (or @graph "") :on-change #(chose! @days (not-empty (.. % -target -value)))}
          [:option {:value ""} (t :ui/kpi-all-graphs)]
          (for [{:keys [id title]} gs] ^{:key id} [:option {:value id} (or title id)])]]]
       (cond (or (nil? v) (= :loading v)) [:p.muted (t :ui/home-loading)]
             (:error v) [:p.tile-error (t :ui/home-error {"{why}" (:error v)})]
             :else [:<>
                    (when (:partial v) [:p.muted.kpi-partial {:role "status"} (t :ui/kpi-partial)])
                    (when (:truncated v) [:p.muted.kpi-truncated (t :ui/kpi-truncated {"{n}" (:truncated v)})])
                    [tiles v]])])))
