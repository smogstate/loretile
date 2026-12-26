(ns loretile.ui
  "M0.2 manual editor, kintale UI language throughout: stroke icons,
   physics graph (d3-force, draggable, halos, glyphs-in-nodes), dashed =
   «not yet real» (ghost proposals), command palette, notices (loretile.notice)."
  (:require [clojure.string :as str]
            [cljs.reader :as reader]
            ["d3-force-3d" :as d3f]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.actions :as actions]
            [loretile.blobs :as blobs]
            [loretile.chat :as chat]
            [loretile.exercise :as ex]
            [loretile.guide :as guide]
            [loretile.fields :as fields]
            [loretile.filters :as filters]
            [loretile.final :as final]
            [loretile.home :as home]
            [loretile.kpi :as kpi]
            [loretile.trajectory :as trajectory]
            [loretile.fold :as fold]
            [loretile.ops :as ops]
            [loretile.parts :as parts]
            [loretile.person :as person]
            [loretile.graph-tools :as gt]
            [loretile.i18n :as i18n :refer [t tn]]
            [loretile.icons :as icons]
            [loretile.notice :as notice]
            [loretile.overlay :as overlay :refer [dialog]]
            [loretile.identity :as who]
            [loretile.learn :as learn]
            [loretile.llm :as llm]
            [loretile.palette :as palette]
            [loretile.listing :as listing]
            [loretile.processes :as proc]
            [loretile.profile :as profile]
            [loretile.query :as query]
            [loretile.results :as results]
            [loretile.watches :as watches]
            [loretile.typing :as typing]
            [loretile.wizard :as wizard]
            [loretile.wizard-card :as wizard-card]
            [loretile.changesets :as cs]
            [loretile.conversations :as conv]
            [loretile.review :as review]
            [loretile.scene :as scene]
            [loretile.schema :as schema]
            [loretile.store :as store]
            [loretile.sync :as sync]
            [loretile.tour :as tour]))

;; --- routing ---------------------------------------------------------------

(declare fly-to! graph-sel)   ; the route watcher brings an opened topic into view (and selects it)
(declare duplicating prop-filter prop-keys filter-passes? undo-asked! redo-asked! dialog-open? error-banner link-written!)
(declare writable? error-text)   ; the views menu and the view bar (watch, act) use them; defined below   ; the map's property filter (with the rail, below)
(defonce route (r/atom {:view :map}))
;; the topic tapped on the map (node-click); a route to another topic clears it
(defonce graph-sel (r/atom nil))

(defn- decoded "`s` percent-decoded; as it is when it cannot be." [s]
  (try (js/decodeURIComponent s) (catch :default _ s)))

(defn- with-graph
  "Map address `h` as graph `g`'s DEEP LINK (2026-12-15: «share a URL with the
   graph opened»): the map `#/g/<urn>`, a node `#/g/<urn>/c/<node>`, a Flow
   process `#/g/<urn>/process/<id>` or case `#/g/<urn>/case/<id>` — the URN
   percent-encoded once. `#/`, `#/c/<node>` (the open graph's, as the app
   writes them) and `g`'s own link spelt otherwise are named so; any other
   address — another graph's link among them — is left as it is."
  [h g]
  (let [e (str "#/g/" (js/encodeURIComponent g))
        [_ lg tail] (re-find #"^#/g/([^/]+)(/.*)?$" h)
        ;; a node, and the Flow views' process and case pages, keep their graph too
        node (if lg (when (and (= g (decoded lg)) (re-find #"^/(c|process|case)/" (str tail))) tail)
                 (when (re-find #"^#/(c|process|case)/" h) (subs h 1)))]
    (cond (nil? g) h
          node (str e node)
          (if lg (and (= g (decoded lg)) (#{nil "/"} tail)) (contains? #{"" "#" "#/"} h)) e
          :else h)))

(defn- href-of "Address `h` whole: origin, path, the hash." [h]
  (str js/location.origin js/location.pathname js/location.search h))

(defn goto! [hash] (set! js/location.hash (with-graph hash @store/current)))

;; the address Back / Forward last reached onto a map entry: its place, a #/v/
;; view's included, is the map history's (`restore-map!`), not read-route!'s
(defonce ^:private popped (atom nil))

(declare entry-of-state open-entry-graph! listed-row graph-name read-route!)

(defn- open-linked!
  "A link names graph `g`, not the open one: this device's opened at once
   (true), else the server's brought here (`open-entry-graph!`, an example
   as its read-only original) and the address `h` read again once it is open
   (false meanwhile); the server's list asked again when it lacks `g`. A graph
   the server does not hold — deleted, mistyped — leaves for the Graphs view
   with the «deleted» notice."
  [g h]
  (if (store/graph-on-device? g)
    (boolean (store/switch-graph! g))
    (let [gone! #(when (= h js/location.hash) (.replace js/location "#/graphs"))]
      (reset! store/opening g)   ; «loading» meanwhile; the history writes nothing (`remember!`)
      (.replaceState js/history #js {:opening true} "")   ; a reload meanwhile opens it all the same (`boot-route!`)
      ;; the list asked again when it lacks `g`: a graph made since it was read (a teammate's,
      ;; a link from a conversation) is no deleted one (the exploratory test 2026-12-20)
      (-> (p/let [_ (when-not (and (sequential? @sync/listed) (listed-row g)) (sync/refresh-list!))]
            (if (and (schema/graph-id? g) (or (not (sequential? @sync/listed)) (listed-row g)))
              (open-entry-graph! g)
              (do (reset! store/last-error {:error :graph-deleted :detail g}) nil)))
          (p/finally #(reset! store/opening nil))
          (p/then #(if % (when (= h js/location.hash) (read-route!)) (gone!))))
      false)))

(defn boot-route!
  "The address read at boot. A RELOAD keeps the tab's own graph: a link left
   in the bar to another graph (its storage changed under it — a check's
   seed) is this tab's map then; any other start opens what the link names —
   and so does a reload while a link just followed is still opening (its entry
   says so, `open-linked!`): it is opened, not lost."
  []
  (let [g (some->> js/location.hash (re-find #"^#/g/([^/]+)") second decoded)]
    (when (and g (not= g @store/current) (not (some-> ^js js/history.state .-opening))
               (= "reload" (some-> (js/performance.getEntriesByType "navigation") first .-type)))
      (.replaceState js/history nil "" "#/")))
  (read-route!))

(defn read-route! []
  (let [popped? (= @popped js/location.href)
        _ (reset! popped nil)
        h0 (or js/location.hash "")
        [_ lg tail] (re-find #"^#/g/([^/]+)(/.*)?$" h0)
        g (some-> lg decoded)
        ;; Back / Forward onto another graph's entry: restore-map! opens it
        here? (or (nil? g) popped? (= g @store/current) (open-linked! g h0))
        map? (or (nil? tail) (= "/" tail) (str/starts-with? tail "/c/"))
        ;; a process or a case page names its graph as the map does: a link to one opens it in a fresh tab
        named? (or map? (some? (re-find #"^/(process|case)/" (str tail))))
        h (cond (not here?) "#/"
                ;; any other screen of a linked graph is its plain route (Back leaves the link)
                (and g (not named?)) (let [p (str "#" tail)] (.replaceState js/history nil "" p) p)
                g (if (#{nil "/"} tail) "#/" (str "#" tail))
                :else h0)]
    ;; the map and a node keep their graph in the address — the graph of the
    ;; entry (its place's), else the open one
    (when (and here? (or (nil? g) named?))
      (let [named (with-graph h0 (or (when-not (re-find #"^#/(g/[^/]+/)?(process|case)/" h0) (:g (entry-of-state))) @store/current))]
        (when (not= named h0) (.replaceState js/history js/history.state "" named))))
    (reset! route
            (cond
              (str/starts-with? h "#/c/") {:view :concept :id (js/decodeURIComponent (subs h 4))}
              (str/starts-with? h "#/src/")
              (let [[id q] (str/split (subs h 6) #"\?" 2)]
                {:view :source :id (js/decodeURIComponent id)
                 :anchor (second (re-find #"a=([^&]+)" (or q "")))})
              (= h "#/course/new") {:view :course :id nil}
              (str/starts-with? h "#/course/") {:view :course :id (js/decodeURIComponent (subs h 9))}
              (str/starts-with? h "#/chat") {:view :chat}
              (= h "#/settings") {:view :settings}
              (= h "#/ontology") {:view :ontology}
              (= h "#/graphs") {:view :graphs}
              ;; the person's Home of tiles (loretile.home): across graphs, no graph needed
              (= h "#/home") {:view :home}
              ;; the core's KPIs (loretile.kpi): across the graphs the person reads, or one
              ;; the period and graph in the address (#/kpi?days=30&graph=…): loretile.kpi reads them
              (re-matches #"#/kpi(\?.*)?" h) {:view :kpi}
              ;; conversations (2026-12-16): the person's own list; the open graph's own ones
              (= h "#/conversations") {:view :conversations}
              ;; «Waiting for me» (the top bar's count): every graph's, no graph needed
              (= h "#/waiting") {:view :waiting}
              ;; a server session's transcript page: its conversation and its trajectory (loretile.trajectory)
              (str/starts-with? h "#/sessions/") {:view :session :id (js/decodeURIComponent (subs h 11))}
              (= h "#/conversations/graph") {:view :graph-conversations}
              ;; the Flow add-on's views (loretile.processes) — no route at all where it is not installed
              (and (store/flow?) (= h "#/processes")) {:view :processes}
              (and (store/flow?) (str/starts-with? h "#/process/")) {:view :process :id (js/decodeURIComponent (subs h 10))}
              (and (store/flow?) (str/starts-with? h "#/case/")) {:view :case :id (js/decodeURIComponent (subs h 7))}
              (str/starts-with? h "#/learn/") {:view :learn :id (js/decodeURIComponent (subs h 8))}
              ;; a saved view (wiki/Views.md): replayed on the graph as it stands
              ;; (Back / Forward onto one: restore-map! puts its place back)
              (str/starts-with? h "#/v/") (do (when-not popped? (scene/open-saved! (js/decodeURIComponent (subs h 4)))) {:view :map})
              (str/starts-with? h "#/courses") {:view :catalog}
              ;; an address that names no screen says so rather than silently
              ;; opening the map (learning review 2026-11-20 B4: #/catalog)
              (not (#{"" "#" "#/"} h)) (do (reset! store/last-error {:error :unknown-route :detail h}) {:view :map})
              :else {:view :map}))
    ;; screen context for the author's assistant (design #2): the topic or
    ;; course last in view — the chat replaces that panel when it opens
    (case (:view @route)
      :concept (do (reset! chat/focus {:kind :topic :id (:id @route)})
                   ;; opened from search, a chip or a link: it IS the selection — a topic
                   ;; selected before outranked it, so the big map stayed centred on the old
                   ;; one and a big graph's window followed that one (focus-root)
                   (reset! graph-sel (:id @route))
                   ;; bring it into view (after the panel renders)
                   (let [id (:id @route)] (js/setTimeout #(fly-to! id) 60)))
      :course (reset! chat/focus (when (:id @route) {:kind :course :id (:id @route)}))
      ;; the chat keeps what was in view; any other screen leaves it
      :chat nil
      (reset! chat/focus nil))))

;; --- ephemeral ui state -----------------------------------------------------

(defonce link-mode (r/atom nil))   ; nil | {:from id}
;; views (wiki/Views.md): the node menu open on a topic {:id :x :y}, and a
;; path asked from a topic — the next topic tapped or found is its other end
(defonce node-menu (r/atom nil))
(defonce path-from (r/atom nil))
(defn- open-node-menu! [id x y] (reset! node-menu {:id id :x x :y y}))
(defonce link-draft (r/atom nil))  ; {:from :to} awaiting type choice
(defonce show-new-concept (r/atom false))
(def palette-open palette/open)   ; the palette's state and sub-views: loretile.palette
(defonce drawer-open (r/atom false))
;; window chrome for the right column (kintale gpopup: :min | :normal | :max).
;; Sticky across routes on purpose — a minimized panel stays minimized when
;; the next topic opens, exactly as kintale's popup does.
(defonce win-size (r/atom :normal))

(defn win-tools
  "Windows-style min / max·restore / close for a panel head. `size` is the
   atom that owns the state (panels share win-size, the chat has its own);
   `before` buttons of the head's own go first, in the SAME row (one size, one gap)."
  [size & before]
  [:span.ptools
   (into [:<>] before)
   [:button.rbtn.sm.pt-min {:title (t :ui/minimize) :aria-label (t :ui/minimize)
                            :on-click #(swap! size (fn [s] (if (= s :min) :normal :min)))}
    [icons/icon :minus]]
   [:button.rbtn.sm.pt-max {:title (if (= @size :max) (t :ui/restore) (t :ui/maximize))
                            :aria-label (t :ui/maximize)
                            :on-click #(swap! size (fn [s] (if (= s :max) :normal :max)))}
    [icons/icon (if (= @size :max) :restore :expand)]]
   [:button.rbtn.sm.pt-close {:title (t :ui/close) :aria-label (t :ui/close) :on-click #(goto! "#/")}
    [icons/icon :close]]])

;; a minimized window is just its title strip — clicking the title restores
(defn- win-title [size text]
  [:h2 {:class (when (= :min @size) "restore")
        :on-click (when (= :min @size) #(reset! size :normal))} text])

;; theme: same localStorage key as the landing, so one choice follows the
;; visitor across both pages; absent = follow the system
(def ^:private theme-key "loretile-theme")
(defonce theme (r/atom (.getItem js/localStorage theme-key)))

(def ^:private pill-icons {:nodes :plus :links :link :props :pencil :removed :trash})

(defn- peer-pills
  "What others did on the last sync (wiki/Graph-Sync.md phase C, vintry's
   peer toasts): equal pills bottom-right, a round icon, a bold count, a
   label; red for what needs a person; gone after 8 s. The app's own notice
   (loretile.notice) is the column's last pill."
  []
  (let [{:keys [key items]} @sync/activity]
    [:div.peer-pills
     (for [{:keys [kind n hot?]} items]
       ^{:key (str key kind)}
       [:div.peer-pill {:class [(name kind) (when hot? "hot")]}
        [:span.peer-pill-ico [icons/icon (pill-icons kind)]]
        [:span.peer-pill-n n]
        [:span.peer-pill-label (t (i18n/plural n (mapv #(keyword "ui" (str "peer-" (name kind) "-" %)) ["1" "2" "5"])))]])
     [notice/view]]))

(defn apply-theme! []
  (if-let [t @theme]
    (set! (.. js/document -documentElement -dataset -theme) t)
    (js-delete (.. js/document -documentElement -dataset) "theme")))
(defn- dark? []
  (or (= "dark" @theme)
      (and (nil? @theme) (.-matches (js/matchMedia "(prefers-color-scheme: dark)")))))
(defn- set-theme! [t]
  (reset! theme t)
  (if t (.setItem js/localStorage theme-key t) (.removeItem js/localStorage theme-key))
  (apply-theme!))
(defn- toggle-theme! []
  (let [next (if (dark?) "light" "dark")]
    (reset! theme next)
    (.setItem js/localStorage theme-key next)
    (apply-theme!)))
(defn snack!
  "A notice (loretile.notice) in the peer pills' look: `text` done, or with
   `action` {:label :run} — an edit's «Undo», an undo's «Redo» — an undoable
   change. A kind of its own goes through `notice/notice!`."
  ([text] (notice/notice! {:kind :done :text text}))
  ([text action] (notice/notice! {:kind (if action :undo :done) :text text :action action})))

(defn- local-day
  "A timestamp (ms) as a day in the UI's language — «11 Dec 2026», «11.12.2026» by locale — nil for none."
  [ts]
  (when ts (.toLocaleDateString (js/Date. ts) (name @i18n/locale) #js {:day "numeric" :month "short" :year "numeric"})))

(defn- local-n "A number grouped in the UI's language: «400 000»." [n]
  (if (number? n) (.toLocaleString n (name @i18n/locale)) n))

;; --- physics (kintale graph.cljs pattern: d3-force driven by us) -------------

(defonce sim-state (atom {:sim nil :sig nil}))
(declare vb fit-all! fit-unless-moved! grounds-memo home-map)   ; the viewport and framing, defined with the pan/zoom code below
;; id -> {:x :y :node} — what renders subscribe to. AT SCALE (2026-11-20): a
;; tick no longer re-renders the map through React (500 nodes ran at 6 fps):
;; it writes the moved nodes and edges straight into the svg (`draw-live!`),
;; every render reads the LIVE spot off the sim's node object (`pos`), and
;; this atom is republished every tick only for small graphs — past
;; `live-only` nodes AND edges only when the layout settles (measured 2026-11-20,
;; release build, 1000 nodes: 2 → 15 fps, a tap 1 s → 0.1 s). Edges count:
;; an 80-type ontology with 321 relations re-rendered every tick at 4 fps
;; (2026-12-02) — each edge is a line and a label to React too.
(defonce positions (r/atom {}))
(def ^:private live-only 150)

;; … and even a small graph's tick publishes only once a node has moved
;; `publish-step` graph units since the last publish: a cooling layout creeps
;; under a pixel a tick for hundreds of ticks, and each publish re-rendered
;; the whole map and placed the relation names anew — the Platform demo
;; (dev build) re-rendered 7–16 times a second for 20–45 s looking still,
;; names flipping between shown and crowded (2026-12-07). The end of the run
;; publishes the settled spots.
(def ^:private publish-step 4)

(defn- moved?
  "Has a node of the sim's `nodes` moved `publish-step` since `positions` was published?"
  [nodes]
  (let [ps @positions]
    (some (fn [^js n] (let [{:keys [x y]} (get ps (.-id n))]
                        (or (nil? x) (> (max (js/Math.abs (- (.-x n) x)) (js/Math.abs (- (.-y n) y))) publish-step))))
          nodes)))
(defonce ^:private node-els (js/Map.))   ; id -> the node's <g> (and a ghost's)
(defonce ^:private edge-els (js/Map.))   ; key -> #js [el from to kind] kind: "line" | "loop" | "text"
(defonce drag-id (atom nil))

(defn- live [{:keys [node] :as p}]
  (if node {:x (.-x ^js node) :y (.-y ^js node) :node node} p))

(defn- pos
  "Where node `id` is now (subscribes the render to `positions`)."
  [id]
  (some-> (get @positions id) live))

(def R 27)                                ; node radius (× its size: `node-r`)
(def ^:private leaf-scale 0.36)           ; a small graph's least node: ~10 units drawn (its tap target `hit-r`)
(def ^:private hit-r 22)                  ; a disc's invisible tap target at least: 44 px at 1:1
(defn- chip-d
  "How far the selected node's orbit chips stand from its centre (`rr` its drawn radius): their
   22-unit targets wholly OUTSIDE its tap target (`max hit-r rr`) — a chip over it turns a second
   tap on the selection into a removal (2026-11-27, again 2026-12-24 with the small leaves)."
  [rr]
  (+ (max hit-r rr) 24))
(defonce canvas-w (atom 900))            ; the svg's width in px, for the zoom level

;; layout: :layers (prerequisites flow left → right, read like a syllabus) or
;; :free (the physics alone). Remembered on the device (graph review 2026-10-03)
(def ^:private layout-key "loretile-layout")
(defonce layout-mode (r/atom (if (= "free" (try (.getItem js/localStorage layout-key) (catch :default _ nil))) :free :layers)))
(def ^:private col-w 200)

;; where the author PUT nodes (Denis 2026-12-02: «drag node over and it's
;; there … rearrange button rearranges … local storage is ok»): a dropped node
;; stays where it was dropped, on this device, per graph — {graph {id [x y]}}.
;; The layout never moves it; Reset layout and a layout switch forget the graph's.
(def ^:private places-key "loretile-positions")
(defonce ^:private places
  (r/atom (try (js->clj (js/JSON.parse (or (.getItem js/localStorage places-key) "{}"))) (catch :default _ {}))))
(defn- place-of [id] (get-in @places [@store/current id]))
(defn- save-places! [] (store/write! places-key (js/JSON.stringify (clj->js @places))))
(defn- place!
  "Remember where nodes stand ({id [x y]}) in the open graph; `replace?`
   forgets its other places first."
  [xy & [replace?]]
  (swap! places (fn [m] (assoc m @store/current (merge (when-not replace? (get m @store/current)) xy))))
  (save-places!))
(defn- forget-places! [] (swap! places dissoc @store/current) (save-places!))

;; «Hide included» (wiki/Ontology-Includes.md § 2.6): an ontology's map without
;; the declarations its includes wrote — per graph, remembered on this device
(def ^:private hide-included-key "loretile-hide-included")
(defonce ^:private hide-included
  (r/atom (try (set (js->clj (js/JSON.parse (or (.getItem js/localStorage hide-included-key) "[]")))) (catch :default _ #{}))))
(defn- includes-here? "An ontology graph holding includes?" [kg] (and (:ontology-graph? kg) (seq (get-in kg [:graph :includes]))))
(defonce ^:private no-records-memo (atom nil))
(defn- without-records
  "`kg` as the DEFAULT map draws it (no view on): without its RECORDS
   (wiki/Flow.md § 14, E8 — what happened, not the graph's shape) and every
   link touching them; a view shows them when it asks for them."
  [kg]
  (let [p (fold/defined kg)]
    (if (or (:ontology-graph? kg) (not-any? :record (:node-types p)))
      kg
      (let [[k r] @no-records-memo]
        (if (identical? k kg)
          r
          (let [gone (set (keep (fn [[id c]] (when (fold/record-node? p c) id)) (:concepts kg)))
                r (-> (apply dissoc kg (filter #(= "loretile.fold" (namespace %)) (filter keyword? (keys kg))))
                      (update :concepts #(apply dissoc % gone))
                      (update :edges #(into #{} (remove (fn [e] (or (gone (:from e)) (gone (:to e))))) %)))]
            (reset! no-records-memo [kg r])
            r))))))

(defonce ^:private own-only-memo (atom nil))
(defn- without-included
  "`kg` as the map draws it: with «Hide included» on for the open graph, its
   included nodes and every link touching them left out (the fold's indexes
   dropped: rebuilt from what is left)."
  [kg]
  (if-not (and (includes-here? kg) (contains? @hide-included @store/current))
    kg
    (let [[k r] @own-only-memo]
      (if (identical? k kg)
        r
        (let [gone (set (keep (fn [[id c]] (when (fold/included? c) id)) (:concepts kg)))
              r (-> (apply dissoc kg (filter #(= "loretile.fold" (namespace %)) (filter keyword? (keys kg))))
                    (update :concepts #(apply dissoc % gone))
                    (update :edges #(into #{} (remove (fn [e] (or (gone (:from e)) (gone (:to e))))) %)))]
          (reset! own-only-memo [kg r])
          r)))))

(defonce ^:private depths-cache (atom [nil nil]))

(defn- depths
  "id -> length of its longest :requires chain down to a foundation (0 = needs
   nothing). The fold refuses cycles; `seen` guards anyway."
  [kg ids]
  (let [ord (profile/ordering-relation (fold/profile kg))
        ;; kept per edge set: depths only change when an edge does
        [k cached] @depths-cache
        {:keys [req memo]} (if (= k [(:edges kg) ord])
                             cached
                             (let [c {:req (reduce (fn [m {:keys [from to type]}] (if (= ord type) (update m from (fnil conj []) to) m))
                                                   {} (:edges kg))
                                      :memo (atom {})}]
                               (reset! depths-cache [[(:edges kg) ord] c])
                               c))]
    (letfn [(d [id seen]
              (or (@memo id)
                  (let [v (if (seen id) 0
                              (inc (apply max -1 (map #(d % (conj seen id)) (req id)))))]
                    (swap! memo assoc id v) v)))]
      (into {} (map (fn [id] [id (d id #{})]) ids)))))

(declare hood-marks)

;; an ONTOLOGY's map is a schema (2026-12-22): its types are boxes — id -> #js [hw hh]
;; their half sizes (`boxes!`); a node not in it is a circle. Read by every tick.
(defonce ^:private box-of (js/Map.))

(declare focus-root)

;; the selection as the map last drew it (`map-view` sets it before its children):
;; a plain atom, so an edge's render does not subscribe to the selection — a tap
;; re-renders only the links of the old and the new selection
(defonce ^:private sel-now (atom nil))

;; BOLD ONLY FOR THE TOP FEW (the calmer map): of the nodes drawn, the 5 most
;; important (`:top`, titles 600) and a few more (`:titled`, at least 12 or a tenth:
;; the titles a busy map keeps at mid zoom) — by `hood-marks` :scale, only those
;; above a leaf. `map-view` sets it before its children (a plain atom, like `sel-now`)
(defonce ^:private rank-now (atom nil))
(defonce ^:private crowd-now (atom #{}))   ; titles left to hover (`crowded`)
(defonce ^:private rank-memo (atom nil))

(defn- ranked [{:keys [scale] :as hm} ids]
  (let [[k v] @rank-memo n (count ids)]
    (if (and (identical? (first k) scale) (= (second k) n))
      v
      (let [floor (* 1.001 (:default hm 1))
            order (->> ids (filter #(> (get scale % 0) floor)) (sort-by (juxt #(- (get scale %)) str)))
            v {:top (set (take 5 order)) :titled (set (take (max 12 (quot n 10)) order))}]
        (reset! rank-memo [[scale n] v])
        v))))

(defn- node-r
  "Node `id`'s radius as drawn: R × its size — a small graph's by how many build
   on it (`importance`), a star system's or a scene's by its links (`hood-marks`
   :scale; absent: `:default`) — and a quarter more while it is the selection
   (`sel-now`; the halo, chips and edges follow)."
  [id]
  (let [hm @hood-marks]
    (* R (get (:scale hm) id (:default hm 1)) (if (= id @sel-now) 1.25 1))))

(defn- base-r "Node `id`'s radius unselected (`node-r`)." [id] (let [hm @hood-marks] (* R (get (:scale hm) id (:default hm 1)))))

(defn- rim
  "Node `id`'s shape as drawn: an ontology's box (#js [hw hh]), else its radius
   (`node-r`) — an edge stops at THAT rim, or its arrow hides under the circle
   (2026-12-04: «I don't see edge directions in a view»)."
  [id]
  (or (.get box-of id) (node-r id)))

(defn- reach
  "How far a node's rim is from its centre along unit (ux, uy): `s` a radius or a box's #js [hw hh]."
  [s ux uy]
  (if (number? s)
    s
    (min (/ (aget s 0) (max 1e-6 (js/Math.abs ux))) (/ (aget s 1) (max 1e-6 (js/Math.abs uy))))))

(defn- outer-r
  "The radius of the circle round shape `s` (a box's half diagonal): what must clear it."
  [s]
  (if (number? s) s (js/Math.hypot (aget s 0) (aget s 1))))

;; GENTLE CURVES (the calmer map, 2026-12-23): every link a quadratic arc bent
;; sideways by `bend` of its length (at most 500 units of it) — a little for the
;; ordering relation, more for any other; bent to the left of from → to, so a
;; link back the other way curves apart from it
(defn- bend-of [ord?] (if ord? 0.18 0.32))

(defn- ctrl
  "The control point of the arc from spot `q` (an edge's `from`) to `p` (its `to`)."
  [p q bend]
  (let [dx (- (:x p) (:x q)) dy (- (:y p) (:y q))
        k (* bend (min 1 (/ 500 (max 1 (js/Math.hypot dx dy)))))]
    [(- (/ (+ (:x p) (:x q)) 2) (* dy k)) (+ (/ (+ (:y p) (:y q)) 2) (* dx k))]))

(defn- curve-at
  "The arc's point `t` of the way from `p` (its `to`) to `q` (its `from`)."
  [p q bend t]
  (let [[cx cy] (ctrl p q bend) u (- 1 t)]
    [(+ (* u u (:x p)) (* 2 u t cx) (* t t (:x q)))
     (+ (* u u (:y p)) (* 2 u t cy) (* t t (:y q)))]))

(defn- edge-geom
  "The shape of an edge between spots `p` (its `to`) and `q` (its `from`):
   {:d} — a loop (a type related to itself), else the arc (`ctrl`) with its ends
   {:x1 :y1 :x2 :y2} trimmed to the node rims along it (`rp` / `rq` their
   shapes — `rim` — R by default)."
  [p q loop? & [rp rq bend]]
  (if loop?
    (let [{:keys [x y]} p
          r (if (or (nil? rp) (number? rp)) (or rp R) (aget rp 1))]
      {:d (str "M" (- x 7) "," (- y r) " C" (- x 28) "," (- y r 38) " "
               (+ x 28) "," (- y r 38) " " (+ x 7) "," (- y r))})
    (let [[cx cy] (ctrl p q (or bend 0))
          end (fn [{:keys [x y]} s gap]
                (let [dx (- cx x) dy (- cy y) d (max 1e-6 (js/Math.hypot dx dy))
                      ux (/ dx d) uy (/ dy d) r (+ (reach (or s R) ux uy) gap)]
                  [(+ x (* ux r)) (+ y (* uy r))]))
          ;; 2 units off each rim: an arrowhead's tip (`defs`, refX at its tip) stands just clear of the node
          [x1 y1] (end p rp 2) [x2 y2] (end q rq 2)]
      {:x1 x1 :y1 y1 :x2 x2 :y2 y2
       :d (let [f #(.toFixed ^js % 1)] (str "M" (f x1) "," (f y1) "Q" (f cx) "," (f cy) " " (f x2) "," (f y2)))})))

(defn- text-spot
  "Where a relation's name stands (its baseline's middle): `at` #js [t dx dy] —
   `t` of the way along the arc from `p` (its `to`) to `q`, moved by dx dy; none:
   the middle, just above the line. Above a loop."
  [p q loop? & [^js at bend]]
  (if loop?
    [(:x p) (- (:y p) R 38)]
    (let [[x y] (curve-at p q (or bend 0) (if at (aget at 0) 0.5))]
      [(+ x (if at (aget at 1) 0)) (+ y (if at (aget at 2) -4))])))

;; where each relation's name was put (`place-edge-labels`): label key -> #js [t dx dy],
;; read by the render and by `draw-live!` alike, so a tick and a render agree
(defonce ^:private label-at (js/Map.))

(defn- draw-live!
  "One tick: move the drawn nodes and edges to the sim's spots in the svg
   itself — React is not asked (it re-renders only when the graph changes
   or `positions` is published)."
  [by-id]
  (let [at (fn [id] (when-let [^js n (get by-id id)] {:x (.-x n) :y (.-y n)}))]
    (.forEach node-els (fn [^js el id] (when-let [{:keys [x y]} (at id)]
                                          (.setAttribute el "transform" (str "translate(" x "," y ")")))))
    (.forEach edge-els
              (fn [^js v _]
                (let [[^js el from to kind] v
                      p (at to) q (at from)]
                  (when (and p q)
                    (case kind
                      "sel" (do (.setAttribute el "x" (:x p)) (.setAttribute el "y" (+ (:y p) (js/Number (.getAttribute el "data-dy")))))
                      "text" (let [^js at (.get label-at (aget v 4))
                                   [x y] (text-spot p q (= from to) at (aget v 5))]
                               (.setAttribute el "x" x) (.setAttribute el "y" y))
                      "loop" (.setAttribute el "d" (:d (edge-geom p q true (rim to))))
                      ;; an arc: its `bend` kept with it
                      (.setAttribute el "d" (:d (edge-geom p q false (rim to) (rim from) (aget v 4)))))))))))

(defn- el-ref
  "A ref callback keeping `k`'s element in `m` (nil — React 19 treats a
   returned function as the cleanup)."
  [^js m k & [v]]
  (fn [el] (if el (.set m k (if v (to-array (cons el v)) el)) (.delete m k)) nil))

(declare hood big? starry? scene-kg? scene-layout in-view? edges-among hood-layout edge-label mount-map! min-w)

;; a big graph's map as a star system: the arcs, orbits and sizes `build-hood!` laid out
(defonce ^:private hood-marks (r/atom nil))
(defonce ^:private zoom-max (atom 8000))   ; the farthest out the map zooms, graph units
;; when the person last moved the view of the open graph's map (a zoom, a pan; performance.now ms), or nil:
;; a framing that comes by itself, once a layout settles, never undoes it (`fit-unless-moved!`)
(defonce ^:private own-view (atom nil))
(defn- own-view! [] (reset! own-view (js/performance.now)))

(defn- degree [kg id] (count (remove #(= :grounded-in (:type %)) (fold/edges-at kg id))))

;; a star opened from a galaxy: [id [x y]] — its system forms around that spot
(defonce ^:private hood-anchor (atom nil))
(defonce ^:private system-framed (atom nil))   ; the centre whose build ran to its end, framed (`build-hood!`)

;; a framing ends READABLE (2026-12-04 review: a one-topic view was a dot, a
;; five-topic one had 8 px titles): titles (.node-label, 12.5 graph units) at
;; ≥ 11 px on screen, and never zoomed in past `max-scale`
(def ^:private readable-scale (/ 11 12.5))
(def ^:private max-scale 1.5)

(defn- scale-now "Screen px per graph unit as the map stands." [] (/ (or @canvas-w 900) (max 1 (:w @vb))))

(defn- framed-clear
  "A view showing every world point of `pts` with `pad` around, centred in what
   an open panel or the chat leaves of the map (beside it when wide); never
   zoomed in past 1:1 — or `:max` px per unit, and with `:min` never out past
   that: then centred on `:focus` (a world point) when it cannot show them all."
  [pts pad & [{lo :min hi :max focus :focus}]]
  (let [xs (map first pts) ys (map second pts)
        {:keys [w h]} @vb aspect (/ w (max 1 h))
        ^js svg (js/document.querySelector ".map-wrap svg.graph")
        ^js pane (js/document.querySelector ".gpopup, .split > .panel, .split > .chat")
        sr (some-> svg .getBoundingClientRect) pr (some-> pane .getBoundingClientRect)
        ;; the share of the map's width the pane hides on the right (wide screens only)
        hidden (if (and sr pr (> (.-innerWidth js/window) 700) (pos? (.-width sr)))
                 (-> (/ (- (.-right sr) (.-left pr)) (.-width sr)) (max 0) (min 0.6)) 0)
        x0 (- (apply min xs) pad) x1 (+ (apply max xs) pad)
        y0 (- (apply min ys) pad) y1 (+ (apply max ys) pad)
        cw (or @canvas-w 900)
        fit (max (/ (- x1 x0) (- 1 hidden)) (* (- y1 y0) aspect) (/ cw (or hi 1)))
        fw (if lo (min fit (/ cw lo)) fit)
        [fx fy] (if (and focus (< fw fit)) focus [(/ (+ x0 x1) 2) (/ (+ y0 y1) 2)])]
    {:cx (+ fx (* hidden fw 0.5)) :cy fy :w fw :h (/ fw aspect)}))

(defn- frame-readable
  "`framed-clear` of `pts` at a readable zoom (`readable-scale` … `hi`, `max-scale`
   by default), round `focus` when they do not all fit."
  [pts focus & [hi]]
  (framed-clear pts 90 {:min readable-scale :max (or hi max-scale) :focus focus}))

(defn- frame-around
  "A view with world point [ax ay] where it is on screen now (kept off the
   edges), wide enough to show every point of `pts` with `pad` around."
  [[ax ay] pts pad]
  (let [{:keys [cx cy w h]} @vb
        aspect (/ w (max 1 h))
        fx (-> (/ (- ax (- cx (/ w 2))) w) (max 0.2) (min 0.8))
        fy (-> (/ (- ay (- cy (/ h 2))) h) (max 0.2) (min 0.8))
        need (reduce (fn [m [x y]]
                       (let [dx (- x ax) dy (* aspect (- y ay)) p (* aspect pad)]
                         (max m (if (pos? dx) (/ (+ dx pad) (- 1 fx)) (/ (- pad dx) fx))
                              (if (pos? dy) (/ (+ dy p) (- 1 fy)) (/ (- p dy) fy)))))
                     (* 2 min-w) pts)]
    {:cx (+ ax (* (- 0.5 fx) need)) :cy (+ ay (* (- 0.5 fy) (/ need aspect))) :w need :h (/ need aspect)}))

(defn- give-way!
  "Topics `fresh` (ids) just arrived in a star system (`build-hood!`: a «+N»
   opened): they and what they landed on push apart in a short d3 run (≈1 s;
   at once when `instant?`), each drawn back toward its slot, everything
   else fixed — `pinned` (the centre, the opened planet) always — then fixed
   where they stopped. Nothing when no arrival overlaps anything. `nodes`:
   the sim's (at their slots), `rad` id → its disc, `draw!` a tick, `done!`
   the end, `live?` false once another layout replaced this one."
  [nodes fresh pinned rad draw! done! live? instant?]
  (let [rad* #(+ 4 (rad (.-id ^js %)))
        near? (fn [^js a ^js b k] (and (not (identical? a b))
                                       (< (js/Math.hypot (- (.-x a) (.-x b)) (- (.-y a) (.-y b))) (* k (+ (rad* a) (rad* b))))))
        arrived (filter #(fresh (.-id ^js %)) nodes)
        others (remove #(fresh (.-id ^js %)) nodes)
        ;; what an arrival landed on moves with it; past that, fixed obstacles
        hit (filter (fn [^js n] (and (not (pinned (.-id n))) (some #(near? n % 1) arrived))) others)
        moving (concat arrived hit)]
    (when (some (fn [a] (some #(near? a % 1) nodes)) arrived)
      (let [mv (set moving)
            fixed (filter (fn [n] (and (not (mv n)) (some #(near? n % 3) moving))) nodes)
            arr (into-array (concat moving fixed))
            ;; the slots, before the forces read them (forceX reads its targets once)
            _ (doseq [^js n arr] (set! (.-sx n) (.-x n)) (set! (.-sy n) (.-y n)) (set! (.-vx n) 0) (set! (.-vy n) 0))
            sim (-> (d3f/forceSimulation arr) (.stop) (.alphaDecay 0.08) (.velocityDecay 0.5)
                    (.force "collide" (-> (d3f/forceCollide rad*) (.iterations 3)))
                    (.force "x" (-> (d3f/forceX #(.-sx ^js %)) (.strength 0.04)))
                    (.force "y" (-> (d3f/forceY #(.-sy ^js %)) (.strength 0.04))))
            stop! (fn [] (.stop sim)
                    (doseq [^js n moving] (set! (.-fx n) (.-x n)) (set! (.-fy n) (.-y n)))
                    (draw!) (done!))]
        (doseq [^js n moving] (set! (.-fx n) nil) (set! (.-fy n) nil))
        (if instant?
          (do (.tick sim 120) (stop!))
          (-> sim (.on "tick" #(if (live?) (draw!) (.stop sim))) (.on "end" #(when (live?) (stop!))) (.restart)))))))

(defn- springs!
  "A topic dragged on a big graph's star system (not its centre): what
   hangs off it there (`hood`'s :parent — a planet's moons) follows on
   springs, each drawn toward its spot beside it, and is fixed again where
   the run ends after the drop; nothing else moves."
  [kg id]
  (let [hd (hood kg) ^js sim (:sim @sim-state)]
    (when (and sim (not (:kind hd)) (not= id (:centre hd)))
      (let [by (into {} (map (fn [^js n] [(.-id n) n])) (.nodes sim))
            ^js p (by id)
            ms (keep (fn [[k v]] (when (= v id) (by k))) (:parent hd))]
        (when (and p (seq ms))
          (doseq [^js m ms]
            (set! (.-ox m) (- (.-x m) (.-x p))) (set! (.-oy m) (- (.-y m) (.-y p)))
            (set! (.-fx m) nil) (set! (.-fy m) nil))
          (-> sim (.alphaDecay 0.06)
              (.force "springs" (fn [_] (doseq [^js m ms]
                                          (set! (.-vx m) (+ (.-vx m) (* 0.12 (- (+ (.-x p) (.-ox m)) (.-x m)))))
                                          (set! (.-vy m) (+ (.-vy m) (* 0.12 (- (+ (.-y p) (.-oy m)) (.-y m))))))))
              (.on "end.springs" (fn []
                                   (doseq [^js m ms]
                                     (set! (.-x m) (+ (.-x p) (.-ox m))) (set! (.-y m) (+ (.-y p) (.-oy m)))
                                     (set! (.-fx m) (.-x m)) (set! (.-fy m) (.-y m)))
                                   (.force sim "springs" nil) (.on sim "end.springs" nil)
                                   (reset! positions (into {} (map (fn [^js n] [(.-id n) {:x (.-x n) :y (.-y n) :node n}])) (.nodes sim)))))))))))

(defn- build-hood!
  "A big graph's neighbourhood (`hood`), laid out by `hood-layout` — no
   forces: the sim only carries drags. The centre stays where it stands on
   screen; the rest moves to its new spots in a short tween written to the
   svg like `draw-live!` (kept nodes glide, new ones grow out of the centre,
   leaving ones fade), or at once under prefers-reduced-motion. A star
   opened from a galaxy (`hood-anchor`) stays where it was tapped: the
   view frames its system around it and the system grows out of it."
  [kg ids sig]
  (let [{:keys [centre depth] :as hd} (hood kg)
        ;; a scene (loretile.scene) is laid out by its kind (`scene-layout`)
        scene? (:kind hd)
        ;; a scene coming over a small graph's map: that map as it stands, put back when the
        ;; scene goes (`build-sim!`) — never rebuilt round the scene's few spots, at its zoom
        _ (when (and scene? (not (:scene? @sim-state)) (not (big? (store/kg))))
            (reset! home-map {:graph @store/current :vb @vb
                              :at (into {} (map (fn [[id p]] [id (select-keys (live p) [:x :y])])) @positions)}))
        [aid aat] @hood-anchor
        anchor (when (= aid centre) (reset! hood-anchor nil) aat)
        ;; from a galaxy nothing of the old system is on screen: all of it new
        old (if anchor {} @positions)
        kept-at (fn [id] (some-> (get old id) live (dissoc :node)))
        ;; not on the map yet (search, a link, a graph opened): the viewport's middle
        [ax ay] (or anchor (some-> (kept-at centre) ((juxt :x :y))) (let [{:keys [cx cy]} @vb] [cx cy]))
        {:keys [at arcs orbits reach]} (if scene? (scene-layout kg hd [ax ay] ids kept-at) (hood-layout kg hd [ax ay] ids))
        in? (set ids)
        leaving (filter #(and (not (in? %)) (contains? (:concepts kg) %)) (keys old))
        mk (fn [id [x y] from kind] #js {:id id :x (:x from) :y (:y from) :x0 (:x from) :y0 (:y from) :fx x :fy y :kind kind})
        arr (into-array (concat (for [id ids :let [k (kept-at id)]]
                                  ;; every topic where the layout puts it: a remembered place (`places`, world
                                  ;; spots) belongs to a small graph's map — here the system forms wherever its
                                  ;; centre stands, and an old drag tore a node out of it, far off (Denis 2026-12-03)
                                  ;; a new one grows out of what it hangs off (a planet's opened moons out of it)
                                  (mk id (at id) (or k (some-> (get-in hd [:parent id]) kept-at) {:x ax :y ay}) (if k "stay" "new")))
                                (for [id leaving :let [k (kept-at id)]] (mk id [(:x k) (:y k)] k "leave"))))
        by-id (into {} (map (fn [^js n] [(.-id n) n]) arr))
        sim (-> (d3f/forceSimulation arr) (.stop))
        publish! #(reset! positions (into {} (map (fn [^js n] [(.-id n) {:x (.-x n) :y (.-y n) :node n}])) (.nodes sim)))
        deg (into {} (map (fn [id] [id (degree kg id)]) (filter (:concepts kg) ids)))
        reduced? (.-matches (js/matchMedia "(prefers-reduced-motion: reduce)"))
        opening? (and (seq old) (not anchor) (= centre (:key @hood-marks)))
        ;; where the view ends (nil: it stays), tweened with the layout
        target (when (seq at)
                 (cond
                   ;; from a galaxy: its system framed round the star, where it was tapped
                   anchor (frame-around anchor (vals at) 90)
                   ;; a cycles scene IS its rings: framed whole, in the part of the map an open
                   ;; panel or the chat leaves clear (2026-12-03: two small rings pushed against the chat)
                   (= :cycles scene?) (framed-clear (vals at) 120)
                   ;; a «+N» opened: the view stays while what arrived is in it, else
                   ;; it frames them by their planet, never zoomed in (once this centre
                   ;; was framed: a build cut short by the next — «Open its star system» — frames anew)
                   (and opening? (not scene?) (= centre @system-framed))
                   (let [fresh (remove kept-at ids)
                         pts (keep at fresh)]
                     (when-not (in-view? pts)
                       (framed-clear (concat pts (keep #(some-> (get-in hd [:parent %]) at) fresh)) 90 {:max (scale-now)})))
                   ;; a scene's step: the view stays while its topics are in it and
                   ;; readable; else framed whole at a readable zoom, round its centre
                   scene? (when-not (and (seq old) (in-view? (vals at)) (<= readable-scale (scale-now) max-scale))
                            (frame-readable (vals at) [ax ay]))
                   ;; a star system: its centre in the middle and its inner ring in
                   ;; view (2026-12-04: «Центр здесь» left it above the top edge) — a
                   ;; phone too, at whatever zoom that takes; never past 1:1
                   :else (let [inner (keep (fn [[id p]] (when (<= (get depth id 9) 1) p)) at)
                               {:keys [cx cy w h]} @vb]
                           (when-not (and (seq old) (in-view? inner)
                                          (< (js/Math.abs (- ax cx)) (* 0.2 w)) (< (js/Math.abs (- ay cy)) (* 0.2 h)))
                             (framed-clear inner 90 {:focus [ax ay]})))))
        ;; (from a galaxy at once: nothing of the old view is on screen to glide from)
        _ (when anchor (reset! vb target))
        vb0 @vb
        settle! (fn []
                  (reset! system-framed centre)
                  (.nodes sim (into-array (remove #(= "leave" (.-kind ^js %)) arr)))
                  (doseq [^js n (.nodes sim)]
                    (set! (.-x n) (.-fx n)) (set! (.-y n) (.-fy n))
                    (some-> ^js (.get node-els (.-id n)) .-style (.removeProperty "opacity")))
                  (draw-live! by-id)
                  (publish!)
                  ;; a «+N» opened (the same centre, topics new beside kept ones):
                  ;; what they landed on gives way; what arrived pulses once (.arrived)
                  (when (and opening? (not scene?))
                    (let [sc (:scale @hood-marks)
                          fresh (set (keep #(when (= "new" (.-kind ^js %)) (.-id ^js %)) arr))
                          mark! (fn [f] (doseq [id fresh] (some-> ^js (.get node-els id) .-classList f)))]
                      (mark! #(.add ^js % "arrived"))
                      (js/setTimeout #(mark! (fn [^js c] (.remove c "arrived"))) 1700)
                      (give-way! (.nodes sim) fresh (into #{centre} (keep #(get-in hd [:parent %])) fresh)
                                 #(* R (get sc % 1)) #(draw-live! by-id) publish! #(identical? sim (:sim @sim-state))
                                 reduced?)))
                  ;; zoomed all the way out (about the viewport's middle) the whole
                  ;; neighbourhood fits: 8000 units cut a wide one off
                  (let [{:keys [cx cy w h]} @vb
                        aspect (/ w (max 1 h))
                        far (apply max 0 (for [^js n (.nodes sim)]
                                           (max (js/Math.abs (- (.-x n) cx)) (* aspect (js/Math.abs (- (.-y n) cy))))))]
                    (reset! zoom-max (max 8000 (* 2.4 (+ far (* 3 R))))))
                  )
        dur (if (or (and (empty? old) (not anchor)) reduced?) 0 350)
        t0 (js/performance.now)]
    (reset! hood-marks {:centre [ax ay] :key centre :arcs arcs :orbits orbits
                        ;; the arcs' words readable when the whole system is in view
                        :font (max 13 (min 36 (/ reach 45)))
                        ;; size by links, the centre a star — only of a map about ONE node
                        ;; (a star system, an expand): a scene of results has no anchor,
                        ;; equal results look equal (#20); further out, small moons
                        :scale (into {} (map (fn [[id d]] [id (cond-> (min 2 (+ 1 (/ (js/Math.log10 (max 1 d)) 2)))
                                                               (and (= id centre) (#{nil :ego} scene?)) (-> (* 1.3) (max 1.6))
                                                               (> (get depth id 0) 1) (* 0.7))])
                                             deg))
                        :moon (set (filter #(> (get depth % 0) 1) ids))
                        ;; a planet's moons not on the map
                        ;; (a scene's «+N» are the server's: links leading out of it)
                        :more (into {} (keep (fn [id] (when (and (not scene?) (or (= 1 (get depth id)) (some #(= id (first %)) (:extra hd))))
                                                        (let [n (- (deg id) (count (filter #(in? (if (= id (:from %)) (:to %) (:from %)))
                                                                                           (remove (fn [e] (= :grounded-in (:type e))) (fold/edges-at kg id)))))]
                                                          (when (pos? n) [id n]))))
                                             ids))})
    (.on sim "tick" #(draw-live! by-id))
    (.on sim "end.publish" publish!)
    (reset! sim-state {:sim sim :sig sig :scene? (boolean scene?)})
    (publish!)
    (letfn [(step [now]
              (when (identical? sim (:sim @sim-state))
                (let [u (if (pos? dur) (min 1 (/ (- now t0) dur)) 1)
                      e (- 1 (js/Math.pow (- 1 u) 3))]
                  (when target
                    (reset! vb (if (< u 1) (merge-with (fn [a b] (+ a (* e (- b a)))) vb0 target) target)))
                  (if (< u 1)
                    (do (doseq [^js n arr]
                          (set! (.-x n) (+ (.-x0 n) (* e (- (.-fx n) (.-x0 n)))))
                          (set! (.-y n) (+ (.-y0 n) (* e (- (.-fy n) (.-y0 n))))))
                        (draw-live! by-id)
                        (doseq [^js n arr :let [k (.-kind n) ^js el (.get node-els (.-id n))] :when (and el (not= "stay" k))]
                          (set! (.. el -style -opacity) (if (= k "new") e (- 1 e)))
                          (when (= k "new")
                            (.setAttribute el "transform" (str "translate(" (.-x n) "," (.-y n) ") scale(" (+ 0.4 (* 0.6 e)) ")"))))
                        (js/requestAnimationFrame step))
                    (settle!)))))]
      (if (pos? dur) (js/requestAnimationFrame step) (step t0)))))

(defonce ^:private importance-memo (atom nil))

(defn- importance
  "SIZE BY IMPORTANCE (the calmer map): id -> a small graph's node size, × R —
   how many build on it (its incoming links of the ordering relation, where the
   graph has any), else how connected it is (its links but one). A leaf 0.36
   (~10 units drawn; its tap target `hit-r`), growing on √ to at most 3× that, so only real hubs
   grow big. Once per edge set; a node not in it is a leaf (`:default`)."
  [kg]
  (let [ord (profile/ordering-relation (fold/profile kg))
        [k v] @importance-memo]
    (if (= k [(:edges kg) ord])
      v
      (let [es (remove #(= :grounded-in (:type %)) (:edges kg))
            by-ord? (and ord (some #(= ord (:type %)) es))
            n (frequencies (if by-ord? (keep #(when (= ord (:type %)) (:to %)) es) (mapcat (juxt :from :to) es)))
            v {:default leaf-scale
               :scale (into {} (map (fn [[id c]] [id (* leaf-scale (min 3 (+ 1 (* (if by-ord? 0.5 0.3) (js/Math.sqrt (max 0 (if by-ord? c (dec c))))))))]))
                            n)}]
        (reset! importance-memo [[(:edges kg) ord] v])
        v))))

;; GROUPS FIRST (the calmer map, 2026-12-23: «It is not how was advertised» — the
;; grounds overlapped or vanished, one open in two): where a small data graph's
;; types get grounds, each type is an AREA of its own laid out before its nodes
(def ^:private group-gap 120)   ; between two areas: both grounds' padding (`ground-pad`) and a name

(defn- group-areas
  "Where each type's area stands: `gs` [{:r …} …] (sorted: biggest first), `links`
   {[i j] count} between them. A small deterministic layout of the areas
   themselves — seeded on a golden-angle spiral, linked areas pulled to touching,
   a weak gravity (toward `want-x` i, a layered graph's mean depth), and overlaps
   (closer than both radii + `group-gap`) pushed apart every step, then 60 steps
   of that alone. `at0` (vec of [x y] or nil each): an area whose nodes already
   stand somewhere starts there, and then only overlaps move. Each gets `:c` [x y]."
  [gs links at0 want-x]
  (let [n (count gs) r (mapv :r gs) x (make-array n) y (make-array n)
        sep! (fn [] (dotimes [i n]
                      (loop [j (inc i)]
                        (when (< j n)
                          (let [dx (- (aget x j) (aget x i)) dy (- (aget y j) (aget y i))
                                d (js/Math.hypot dx dy) want (+ (r i) (r j) group-gap)]
                            (when (< d want)
                              (let [ux (if (< d 1e-6) (js/Math.cos (+ i j)) (/ dx d)) uy (if (< d 1e-6) (js/Math.sin (+ i j)) (/ dy d))
                                    h (/ (- want d) 2)]
                                (aset x i (- (aget x i) (* ux h))) (aset y i (- (aget y i) (* uy h)))
                                (aset x j (+ (aget x j) (* ux h))) (aset y j (+ (aget y j) (* uy h))))))
                          (recur (inc j))))))]
    (dotimes [i n]
      (let [[x0 y0] (get at0 i)
            a (* i 2.39996) d (* (+ (r 0) (r i) group-gap) (js/Math.sqrt i))]
        (aset x i (or x0 (* d (js/Math.cos a)))) (aset y i (or y0 (* d (js/Math.sin a))))))
    (when-not (some some? at0)
      (dotimes [_ 300]
        ;; sorted: `links` is a map built in the order the rows came (an array map up to 8)
        (doseq [[[i j] w] (sort links)]
          (let [dx (- (aget x j) (aget x i)) dy (- (aget y j) (aget y i)) d (max 1e-6 (js/Math.hypot dx dy))
                k (* 0.02 (min 1 (/ w 3)) (/ (- d (+ (r i) (r j) group-gap)) d))]
            (aset x i (+ (aget x i) (* k dx))) (aset y i (+ (aget y i) (* k dy)))
            (aset x j (- (aget x j) (* k dx))) (aset y j (- (aget y j) (* k dy)))))
        (dotimes [i n]
          (aset x i (- (aget x i) (* 0.03 (- (aget x i) (or (get want-x i) 0)))))
          (aset y i (* 0.97 (aget y i))))
        (sep!)))
    (dotimes [_ 60] (sep!))
    (mapv (fn [g i] (assoc g :c [(aget x i) (aget y i)])) gs (range))))

(defn- type-groups
  "GROUPS FIRST, the ONE rule (Denis 2026-12-24: «Sometimes nodes grouped sometimes
   not — WHY»): a data graph's nodes `ids` (its topics; proposals left out) by type
   whenever 2+ groups stand among them — untyped ones a group of their own
   (`::untyped`), past 8 types the 7 biggest and the rest one `::other` — else nil
   (one type: nothing to group). Never an ontology's (its nodes ARE types, boxes);
   a big graph's window and a scene never come here (`build-sim!`: starry).
   → {group [id …]}. The layout (`build-sim!`), the grounds (`ground-shapes`) and
   Reset layout read it; `group-of` inverts it."
  [kg ids]
  (when-not (:ontology-graph? kg)
    (let [g (group-by #(or (get-in kg [:concepts % :kind]) ::untyped) (filter #(contains? (:concepts kg) %) ids))
          typed (sort-by (juxt (comp - count val) (comp str key)) (dissoc g ::untyped))
          g (if (> (count typed) 8)
              (cond-> (into {::other (vec (mapcat val (drop 7 typed)))} (take 7 typed))
                (g ::untyped) (assoc ::untyped (g ::untyped)))
              g)]
      (when (<= 2 (count g)) g))))

(defn- group-of "Node id → its group, from `type-groups`' answer `gs`." [gs]
  (into {} (for [[k ms] gs id ms] [id k])))

(defonce ^:private home-map (atom nil))   ; {:graph :at {id {:x :y}} :vb}: the map a scene came over (`build-hood!`)

(defn- degenerate?
  "Spots `ps` ({:x :y} …) no layout should start from: one not finite, or 3+
   heaped (fewer than half of them on distinct units)."
  [ps]
  (let [ps (vec ps) n (count ps)]
    (boolean (or (some #(not (and (js/isFinite (:x %)) (js/isFinite (:y %)))) ps)
                 (and (>= n 3) (< (count (set (map (fn [{:keys [x y]}] [(js/Math.round x) (js/Math.round y)]) ps))) (/ n 2)))))))

(defn- jitter
  "A spot within ±`k` of [x y] that only id `id` decides — the same on every open, every browser."
  [id [x y] k]
  (let [h (js/Math.abs (hash (str id)))]
    [(+ x (- (mod h (* 2 k)) k)) (+ y (- (mod (quot h 4096) (* 2 k)) k))]))

(defn- build-sim!
  "(Re)build the simulation when the node/edge signature changes; keep
   surviving nodes at their old spots so the graph doesn't reshuffle.
   A tick writes the svg directly (`draw-live!`, see `positions`).
   ponytail: one svg element per node and edge — past ~1000 nodes a canvas
   or level-of-detail culling is the next step."
  [kg w h]
  ;; a small graph's nodes are sized by `importance`: a big graph's sizes (`rim`) must not outlive it
  (when-not (starry? kg)
    (let [v (importance kg)] (when-not (identical? v @hood-marks) (reset! hood-marks v))))
  (let [ids (concat (or (:ids (hood kg)) (keys (:concepts kg)))
                    (when-not (scene-kg? kg) (map key (filter #(= :concept (:of (val %))) (:proposals kg)))))
        in? (set ids)
        links (if (starry? kg)
                (edges-among kg in?)
                (->> (:edges kg)
                     (remove #(= :grounded-in (:type %)))
                     (filter #(and (in? (:from %)) (in? (:to %))))))
        sig [(set ids) (set (map (juxt :from :to :type) links)) @layout-mode (boolean (some #(= (profile/ordering-relation (fold/profile kg)) (:type %)) (:edges kg)))
             ;; the same topics in another kind of scene are laid out anew
             (when (scene-kg? kg) (scene/drawn-recipe))]
        ;; layers only where there is something to column by: a graph with no
        ;; ordering relation (any ontology graph, a fresh data graph) is free
        ;; physics — one column of piled nodes hid every link (UX 2026-11-19)
        ord (profile/ordering-relation (fold/profile kg))
        ;; a big graph's neighbourhood is never in columns (`hood-layout`)
        layers? (and (= :layers @layout-mode) (not (starry? kg)) (some #(= ord (:type %)) (:edges kg)))
        dep (when layers? (depths kg (filter (:concepts kg) ids)))
        maxd (apply max 0 (vals dep))
        ;; 2+ types (an ontology's nodes are types: none): GROUPS FIRST — each
        ;; type an area of its own (`group-areas`), its nodes kept inside it, so
        ;; the soft grounds behind them (`grounds`) never overlap
        by-kind (when-not (starry? kg) (type-groups kg ids))
        grouped? (some? by-kind)
        gap (if (and layers? (not grouped?)) 16 34)   ; an area has room: titles side by side
        ;; a disc's room in the layout (collide): a quarter more to grow when selected, a gap round it
        coll-r (fn [id] (+ (* 1.25 (base-r id)) gap))]
    (when (not= sig (:sig @sim-state))
      (some-> (:sim @sim-state) (.stop))
      (if (starry? kg)
        (build-hood! kg ids sig)
      (let [;; a first layout still running when the graph's rows grow (they arrive in
            ;; parts while it loads) starts again from the start: where it had got to
            ;; depends on the machine's speed, and the same graph must open the same
            ;; — only while they arrive (`store/loading?`): a live pull or the person's own add
            ;; during the first layout keeps every node where it has got to
            ;; a scene left: the map it came over, as it stood (`home-map`; its view put back below)
            ;; — never the scene's few spots as the graph's, the rest heaped round them
            back (when (:scene? @sim-state)
                   (let [h @home-map] (reset! home-map nil) (when (= (:graph h) @store/current) h)))
            old (cond (:scene? @sim-state) (:at back {})
                      (and (:young @sim-state) (store/loading?)) {}
                      :else @positions)
            ;; since when a move of the view is the person's say on this layout: a first
            ;; one started again as its rows arrive counts from its first start
            since (or (when (and (:young @sim-state) (store/loading?)) (:since @sim-state)) (js/performance.now))
            ;; never a layout from heaped or NaN spots: the first layout's, framed whole
            old (if (degenerate? (map live (vals old)))
                  (do (when ^boolean goog.DEBUG (js/console.warn "loretile: map spots heaped or NaN — laid out anew"))
                      {})
                  old)
            ;; where a kept node IS: its live spot, without `:node`, or each
            ;; new d3 node held the previous one: a chain growing with every rebuild
            kept-at (fn [id] (some-> (get old id) live (dissoc :node)))
            ;; where a node already stands: a remembered place, else its spot on the map
            known (into {} (keep (fn [id] (when-let [p (or (some->> (place-of id) (zipmap [:x :y])) (kept-at id))] [id p]))) ids)
            centre (fn [ps] (when (seq ps) {:x (/ (reduce + (map :x ps)) (count ps)) :y (/ (reduce + (map :y ps)) (count ps))}))
            ;; what the map gathers round: the nodes already standing (pinned ones too) —
            ;; the canvas middle drew new nodes away from a graph whose places lie elsewhere
            ;; nothing standing yet: the world's origin — never the canvas middle, so the
            ;; same graph is laid out the same on every open and every screen (the d3
            ;; sim's own randomness is a fixed-seed generator; ids hashed for the rest)
            {mx :x my :y} (or (centre (vals known)) {:x 0 :y 0})
            col-x (fn [id] (when-let [d (get dep id)] (+ mx (* (- d (/ maxd 2)) col-w))))
            nbrs (reduce (fn [m {:keys [from to]}] (-> m (update from conj to) (update to conj from))) {} links)
            ;; GROUPS FIRST: each type's area, sized by its members' room, laid out as areas (`group-areas`)
            gs (when grouped?
                 (let [gs (->> by-kind
                               (map (fn [[k ms]]
                                      {:k k :ids (vec (sort-by (juxt (comp - base-r) str) ms))
                                       :r (+ 30 (js/Math.sqrt (/ (reduce + (map #(let [c (coll-r %)] (* c c)) ms)) 0.8)))}))
                               (sort-by (juxt (comp - count :ids) (comp str :k)))
                               vec)
                       ix (zipmap (map :k gs) (range))
                       gof (group-of by-kind)
                       between (frequencies (keep (fn [{:keys [from to]}]
                                                    (let [a (ix (gof from)) b (ix (gof to))]
                                                      (when (and a b (not= a b)) [(min a b) (max a b)])))
                                                  links))
                       at0 (when (seq known)
                             (mapv (fn [{:keys [ids]}] (when-let [c (centre (keep known (remove place-of ids)))] [(- (:x c) mx) (- (:y c) my)])) gs))
                       ;; layers: an area by its members' mean depth, prerequisites left
                       mean-d (fn [ids] (/ (reduce + (map #(get dep % 0) ids)) (count ids)))
                       want-x (when layers? (mapv #(* 0.8 col-w (- (mean-d (:ids %)) (/ maxd 2))) gs))]
                   (mapv (fn [g] (update g :c (fn [[x y]] [(+ x mx) (+ y my)]))) (group-areas gs between at0 want-x))))
            ;; id -> its area's centre, its reach (the area less its own radius), its spot to start
            ;; from (a sunflower: the biggest in the middle) and, layered, its x by depth within the area
            garea (into {} (for [{:keys [k ids r] [cx cy] :c} gs
                                 :let [m (count ids) ds (keep #(get dep %) ids)
                                       lo (if (seq ds) (apply min ds) 0) hi (if (seq ds) (apply max ds) 0)
                                       step (min col-w (/ (* 1.5 r) (max 1 (- hi lo))))]
                                 [i id] (map-indexed vector ids)
                                 :let [rho (* 0.85 r (js/Math.sqrt (/ (+ i 0.5) m))) a (* i 2.39996)
                                       lx (when layers? (+ cx (* step (- (get dep id lo) (/ (+ lo hi) 2)))))]]
                             [id {:gx cx :gy cy :gr (- r (base-r id)) :kind (str k) :lx lx
                                  :start [(or lx (+ cx (* rho (js/Math.cos a)))) (+ cy (* rho (js/Math.sin a)))]}]))
            nodes (clj->js (map (fn [id]
                                  (let [g (garea id)]
                                    (merge {:id id}
                                           (or (kept-at id)
                                               ;; a first layout: each node at its area's spot for it
                                               (when (and g (empty? known)) (zipmap [:x :y] (:start g)))
                                               ;; a new node lands by what it links to (a patch's
                                               ;; types beside their neighbours), else where the
                                               ;; author is looking: the canvas centre put proposals
                                               ;; half off a panned map
                                               (let [{:keys [x y]} (or (centre (keep known (get nbrs id)))
                                                                       ;; nothing standing yet (a first layout): the layout's own
                                                                       ;; origin — the canvas is wherever the last graph left it
                                                                       (when (empty? known) {:x mx :y my})
                                                                       (let [{:keys [cx cy]} (or @vb {:cx mx :cy my})] {:x cx :y cy}))
                                                     [jx jy] (jitter id [x y] 80)]
                                                 {:x (or (when-not g (col-x id)) jx) :y jy}))
                                           ;; layers: the column is PINNED (fx); physics only orders
                                           ;; each column vertically — a pull alone lost to 100
                                           ;; nodes' repulsion and the long links (2026-10-03).
                                           ;; Grouped: the area holds it, the column is a pull within it
                                           (when-not grouped? (when-let [cx (col-x id)] {:col cx :x cx :fx cx}))
                                           (some-> g (dissoc :start))
                                           ;; put there by the author: stays there, whatever the layout
                                           (when-let [[x y] (place-of id)] {:x x :y y :fx x :fy y}))))
                                ;; in one order: the layout reads them in it
                                (sort-by str ids)))
            ;; ONE spring per pair of nodes, however many relations join them, and
            ;; none for a loop: an ontology's 321 edges over 80 types pulled as
            ;; 321 springs and crushed the map into one heap (2026-12-02)
            jl (vec (for [e (sort-by (juxt (comp str :from) (comp str :to) (comp str :type))
                                     (vals (into {} (for [e links :when (not= (:from e) (:to e))]
                                                      [#{(:from e) (:to e)} e]))))]
                      {:source (:to e) :target (:from e) :type (name (:type e))}))
            jdeg (frequencies (mapcat (juxt :source :target) jl))
            sim (-> (d3f/forceSimulation nodes 2)
                    (.force "link" (cond-> (-> (d3f/forceLink (clj->js jl))
                                               (.id (fn [n] (.-id n)))
                                               ;; boxes are wider than discs: room for a relation's name between them
                                               (.distance (if (pos? (.-size box-of)) 210 150)))
                                     ;; free: d3's own strength, 1 / the busier end's links —
                                     ;; a hub's many springs no longer outpull the repulsion;
                                     ;; grouped: a link between two areas barely pulls (the areas hold)
                                     grouped? (.strength (fn [^js l]
                                                           (let [^js s (.-source l) ^js t (.-target l)]
                                                             (cond (not= (.-kind s) (.-kind t)) 0.01
                                                                   layers? 0.15
                                                                   :else (/ 1 (min (jdeg (.-id s)) (jdeg (.-id t))))))))
                                     (and layers? (not grouped?)) (.strength 0.15)))
                    (.force "charge" (cond-> (-> (d3f/forceManyBody) (.strength (cond layers? -160 grouped? -150 :else -520)))
                                       grouped? (.distanceMax 400)))
                    ;; NO forceCenter: it shifts every node each tick until their mean is the
                    ;; middle, and a pinned node (a remembered place) snaps back — so the
                    ;; free ones took the whole shift and flew off, a patch's new types
                    ;; 600–1500 units out of view (2026-12-10). Weak gravity alone:
                    ;; layers: each topic pulled to its depth's column; grouped: to its
                    ;; area's middle (layered: its depth's x in it); free: toward the graph
                    (.force "x" (-> (d3f/forceX (fn [^js n] (or (.-col n) (.-lx n) (.-gx n) mx)))
                                    (.strength (fn [^js n] (cond (.-col n) 0.7 (.-lx n) 0.25 (.-gx n) 0.12 :else 0.06)))))
                    (.force "y" (-> (d3f/forceY (fn [^js n] (or (.-gy n) my)))
                                    (.strength (fn [^js n] (if (.-gy n) 0.12 0.08)))))
                    (.force "collide" (-> (d3f/forceCollide
                                           ;; an ontology's box: round its corners, a little closer; a disc: `coll-r`
                                           (fn [^js n] (if-let [b (.get box-of (.-id n))] (+ (outer-r b) (* 0.6 gap)) (coll-r (.-id n)))))
                                          (.iterations 3)))
                    ;; LAST: a node never leaves its area — where its next step would take it
                    ;; past the rim, it stops on the rim (d3 moves a node by vx × 0.6, the
                    ;; velocity decay); a node the author put somewhere stays there
                    (.force "contain" (when grouped?
                                        (fn [_]
                                          (doseq [^js n nodes :when (and (.-gr n) (nil? (.-fx n)))]
                                            (let [dx (- (+ (.-x n) (* 0.6 (.-vx n))) (.-gx n))
                                                  dy (- (+ (.-y n) (* 0.6 (.-vy n))) (.-gy n))
                                                  d (js/Math.hypot dx dy) lim (.-gr n)]
                                              (when (> d lim)
                                                (let [k (/ lim d)]
                                                  (set! (.-vx n) (/ (- (+ (.-gx n) (* dx k)) (.-x n)) 0.6))
                                                  (set! (.-vy n) (/ (- (+ (.-gy n) (* dy k)) (.-y n)) 0.6))))))))))]
        (let [publish! #(reset! positions
                                ;; no clamp to the canvas any more: the map pans and
                                ;; zooms, and a clamp flattened the ring layout's
                                ;; outer rings into one row at the bottom edge
                                (into {} (map (fn [n] [(.-id n) {:x (.-x n) :y (.-y n) :node n}])
                                              nodes)))
              by-id (into {} (map (fn [n] [(.-id n) n]) nodes))
              small? (<= (+ (count ids) (count links)) live-only)]
          (.on sim "tick"
               (fn []
                 (draw-live! by-id)
                 ;; a publish re-renders every node and edge: ~1 s at 1000
                 ;; nodes — a big graph publishes only once it has settled,
                 ;; a small one when it moved (`publish-step`)
                 (when (and small? (moved? nodes)) (publish!))))
          (.on sim "end.publish" publish!)
          (publish!))
        (reset! zoom-max 8000)
        (reset! sim-state {:sim sim :sig sig :young (empty? known) :since since})
        (.on sim "end.young" #(when (identical? sim (:sim @sim-state)) (swap! sim-state assoc :young false)))
        ;; the view as it was before the scene (a scene's zoom framed its few nodes);
        ;; every node back where it stood: a cool start, so the map stays as it was
        (when (and (seq (:at back)) (:vb back)) (reset! vb (:vb back)))
        (when (and (seq (:at back)) (every? (:at back) ids)) (.alpha sim 0.05))
        ;; settled heaped or NaN all the same: laid out anew from nothing (which cannot heap)
        (when (seq known)
          (.on sim "end.guard" (fn []
                                 (when (and (identical? sim (:sim @sim-state)) (degenerate? (map (fn [^js n] {:x (.-x n) :y (.-y n)}) (.nodes sim))))
                                   (when ^boolean goog.DEBUG (js/console.warn "loretile: the layout settled heaped or NaN — laid out anew"))
                                   (swap! sim-state assoc :sig nil :young false)
                                   (reset! positions {})))))
        ;; a graph seen for the first time (nothing survives from the old
        ;; positions) opens framed whole, not at 1:1 on its middle
        ;; framed once the layout has SETTLED — a timer framed a layout
        ;; still spreading, and the frame came out too small — and never over the
        ;; view the person has zoomed or panned to meanwhile (up to 5 s)
        (when (and (seq ids) (not-any? #(contains? old %) ids))
          (.on sim "end.fit" (fn [] (.on sim "end.fit" nil) (fit-unless-moved! since 90 true)))))))))

(defn- reheat! [] (some-> (:sim @sim-state) (.alphaTarget 0.3) (.restart)))
(defn- cool! [] (some-> (:sim @sim-state) (.alphaTarget 0)))

(def status-class
  {:minimum-viable "tile-ready" :accepted "tile-accepted"
   :stale "tile-stale" :deprecated "tile-deprecated" :draft "tile-draft"})

;; --- map --------------------------------------------------------------------

;; ONE FAMILY OF COLOURS (the calmer map, 2026-12-23): a type without a colour of
;; its own takes one of eight harmonised hues of its ONTOLOGY's palette — the
;; ontology graph's `:palette` (an engine graph field like `:color-scheme`, set
;; on #/ontology, carried to every data graph in its copy: `fold/vocabulary*`);
;; «calm» by default. Tokens `--pal-<name>-1` … `-8` (app.css, light and dark).
(def palettes fold/palettes)

(defn palette-color
  "Hue `i` (from 0, round the eight) of palette `pal` (unknown or nil: calm)."
  [pal i]
  (str "var(--pal-" (if (some #{pal} palettes) pal "calm") "-" (inc (mod i 8)) ")"))

(defn- hex-of
  "A colour for `<input type=color>`: a palette token resolved to its hex as drawn now."
  [c]
  (let [v (if (and c (str/starts-with? c "var("))
            (.trim (.getPropertyValue (js/getComputedStyle js/document.documentElement) (subs c 4 (dec (count c)))))
            c)]
    (if (and v (re-matches #"#[0-9a-fA-F]{6}" v)) v "#8a8a8a")))

(defn- type-style
  "A type's style as its ontology gives it: `:color` (else a palette colour
   by its place in the vocabulary — the same in the ontology and in every
   graph that uses it) and `:icon`."
  [p kind]
  (let [ts (profile/node-types p)
        i (first (keep-indexed #(when (= kind (:id %2)) %1) ts))]
    (when i
      (let [t (nth ts i)]
        ;; by its place in the vocabulary: the same in the ontology and in every graph on it
        {:color (or (:color t) (palette-color (:palette p) i)) :icon (:icon t)}))))

(defn graph-type-style
  "A type's style in this graph: the graph's own `:type-style` overrides
   (its meta) over the ontology's defaults."
  [kg kind]
  (let [onto? (:ontology-graph? kg)
        base (type-style (if onto? (fold/defined kg) (fold/profile kg)) kind)
        own (when-not onto? (get-in kg [:graph :type-style kind]))]
    (merge base (into {} (remove (comp nil? val)) own))))

(defn node-style
  "How a node is drawn, most specific first (Denis 2026-11-19): the node's
   own `:color` / `:icon`, else its graph's style for its type, else the
   ontology's, else the palette."
  [kg c]
  (let [kind (if (:ontology-graph? kg) (keyword (:id c)) (:kind c))
        t (graph-type-style kg kind)]
    {:color (or (:color c) (:color t)) :icon (or (:icon c) (:icon t))}))

(defn type-color [p kind] (:color (type-style p kind)))

(def ^:private type-icons
  [:person :customer :globe :alert :pin :clock :notes :link :photo :chat :graph :rows :mic :camera :inbox :info :gear :question :bug :clip :filter :locate :lineage])

(defn- icon-picker
  "The app's icons as a row of buttons; «—» clears."
  [current on-pick]
  [:div.icon-picker
   (for [ic type-icons]
     ^{:key ic}
     [:button.icon-pick {:class (when (= (name ic) current) "on") :title (name ic) :aria-label (name ic)
                         :on-click #(on-pick (name ic))}
      [icons/icon ic]])
   [:button.icon-pick.icon-none {:title (t :ui/icon-none) :aria-label (t :ui/icon-none) :on-click #(on-pick nil)} "—"]])

(defn- style-controls
  "Colour and icon for a node or a type. `style` is what is drawn now,
   `own` what is set at this level (a reset × clears it back to inherited)."
  [_ _ _]
  (let [open? (r/atom false)]
    (fn [style own put!]
      [:div.style-controls
       [:label.style-color
        ;; uncontrolled, keyed by the colour drawn now: a controlled picker
        ;; would snap back mid-drag. The browser's own `change` fires once,
        ;; when a colour is chosen (React's onChange fires on every step)
        ^{:key (str "c" (:color style))}
        [:input.prop-color {:type "color" :default-value (hex-of (:color style))
                            :ref (fn [el]
                                   (when el (set! (.-onchange el) #(put! {:color (.. % -target -value)})))
                                   ;; React 19 runs a function returned by a ref as its cleanup
                                   nil)}]
        (t :ui/prop-color)]
       (when (:color own)
         [:button.style-reset {:title (t :ui/style-reset) :aria-label (t :ui/style-reset) :on-click #(put! {:color nil})}
          [icons/icon :close]])
       [:button.icon-current {:class (when @open? "on") :title (t :ui/prop-icon) :on-click #(swap! open? not)}
        (if-let [ic (:icon style)] [icons/icon (keyword ic)] "—")
        [:span (t :ui/prop-icon)]]
       (when (:icon own)
         [:button.style-reset {:title (t :ui/style-reset) :aria-label (t :ui/style-reset) :on-click #(put! {:icon nil})}
          [icons/icon :close]])
       (when @open? [icon-picker (:icon style) #(do (put! {:icon %}) (reset! open? false))])])))

(declare edge-open hover-labels! label-key)   ; the edge whose properties are open (below, with the popup); relation names (below)

(defn edge-line
  "On the model's ordering relation the arrow points prerequisite →
   dependent (from = dependent, to = prerequisite); on any other the reading
   direction, at its `to` end. A gentle arc (`ctrl`) trimmed to the node rims.
   `state`: :lit (an end is the selection), :dim (outside the focus) or nil;
   `cross?` it runs between two grounds (drawn as their band while not lit)."
  [{:keys [from to type ghost?] :as e} state & [cross?]]
  (let [p (pos to) q (pos from)
        ord? (= type (profile/ordering-relation (store/profile)))
        bend (bend-of ord?)
        hover #(hover-labels! (fn [v] (= (label-key e) (aget v 4))) %)
        cls (str "edge edge-" (name type) (case state :dim " dim" :lit " lit" nil) (when cross? " cross"))]
    (cond
      (not (and p q)) nil
      ;; a relation from a type to itself (an ontology graph: process
      ;; triggers process) — a loop over the node, a line would be invisible
      (= from to)
      [:path {:d (:d (edge-geom p q true (rim to)))
              :ref (el-ref edge-els [from type to ghost?] [from to "loop"])
              :on-pointer-enter #(hover true)
              :on-pointer-leave #(hover false)
              :fill "none"
              :class (str cls " edge-loop")}]
      :else
      (let [arrow (if (= state :lit) "url(#arrow-hi)" "url(#arrow)")]
        [:path {:d (:d (edge-geom p q false (rim to) (rim from) bend))
                :ref (el-ref edge-els [from type to ghost?] [from to "line" bend])
                ;; its name shows while the pointer is on it
                :on-pointer-enter #(hover true)
                :on-pointer-leave #(hover false)
                :class (str cls (when ghost? " edge-ghost"))
                :marker-end (when ord? arrow)
                ;; any other relation: the reading direction —
                ;; role —performs→ process points at the process (the `to` end)
                :marker-start (when-not ord? arrow)}]))))


;; --- relation names: placed where they cover no node -------------------------
;; (Denis 2026-12-04: «broken edge labels … e.g. writes to» — drawn under the
;; nodes at the edge's middle, a node standing there ate them: «ishes to»)

(defn- label-key [{:keys [from type to]}] (str from "|" (name type) "|" to))

(declare text-w)   ; with the galaxy pictures below: a label's width at a font size
;; a label's width, measured once per text and size
(defonce ^:private label-ws (js/Map.))
(defn- label-w [s fs]
  (let [k (str fs " " s)]
    (or (.get label-ws k) (let [w (text-w s fs)] (.set label-ws k w) w))))

;; --- an ontology's map is a schema: boxes, not discs (2026-12-22) ----------------

(defn- fields-line
  "A type's second line: its first fields by name (« · ») while they fit, else «N fields», else nil."
  [c]
  (let [f (get-in c [:properties "fields"])
        ns (when (map? f) (map name (keys f)))
        joined (str/join " · " ns)]
    (cond (empty? ns) nil
          (and (<= (count ns) 3) (<= (count joined) 30)) joined
          :else (tn (count ns) [:ui/n-fields-1 :ui/n-fields-2 :ui/n-fields-5]))))

(defonce ^:private boxes-memo (atom nil))   ; [concepts {id box}]

(defn- boxes!
  "On an ontology's map, each node's box: {id {:hw :hh :title :sub :pill?}} —
   a type or an interface a box sized to its title with its fields under it, a
   value type a small pill; nil on any other map. Kept in `box-of` for the ticks,
   once per graph state."
  [kg onto?]
  (if-not onto?
    (do (when @boxes-memo (reset! boxes-memo nil) (.clear box-of)) nil)
    (let [[k bs lc] @boxes-memo]
      (if (and (identical? k (:concepts kg)) (= lc @i18n/locale))
        bs
        (let [bs (into {} (for [[id c] (:concepts kg)
                                :let [t (str (profile/shown c :title))
                                      t (if (> (count t) 26) (str (subs t 0 25) "…") t)
                                      pill? (= :value-type (:kind c))
                                      sub (when-not pill? (fields-line c))]]
                            [id (if pill?
                                  {:hw (+ 12 (/ (label-w t 11.5) 2)) :hh 12 :title t :pill? true}
                                  {:hw (max 46 (+ 13 (/ (max (* 1.08 (label-w t 13)) (if sub (label-w sub 10.5) 0)) 2)))
                                   :hh (if sub 23 15) :title t :sub sub})]))]
          (.clear box-of)
          (doseq [[id {:keys [hw hh]}] bs] (.set box-of id #js [hw hh]))
          (reset! boxes-memo [(:concepts kg) bs @i18n/locale])
          bs)))))

(defn- box-now "Node `id`'s box on the map drawn now, or nil (a circle)." [id] (get (second @boxes-memo) id))

;; a spatial grid: what a box may hit is looked up in the cells it covers, not
;; among every node — a pass is ~O(labels × tries), not O(labels × nodes)
(def ^:private cell 64)
(defn- hits? [^js b ^js it]
  (let [x1 (aget b 0) y1 (aget b 1) x2 (aget b 2) y2 (aget b 3)]
    (if (= 3 (.-length it))
      (let [cx (aget it 0) cy (aget it 1) r (aget it 2)
            dx (- cx (max x1 (min cx x2))) dy (- cy (max y1 (min cy y2)))]
        (< (+ (* dx dx) (* dy dy)) (* r r)))
      (and (< x1 (aget it 2)) (< (aget it 0) x2) (< y1 (aget it 3)) (< (aget it 1) y2)))))
(defn- grid-cells
  "Each cell box `b` covers, to `f` with the cell's key; stops at the first truthy answer."
  [^js b f]
  (let [i0 (js/Math.floor (/ (aget b 0) cell)) i1 (js/Math.floor (/ (aget b 2) cell))
        j0 (js/Math.floor (/ (aget b 1) cell)) j1 (js/Math.floor (/ (aget b 3) cell))]
    (loop [i i0 j j0]
      (cond (> i i1) false
            (> j j1) (recur (inc i) j0)
            :else (or (f (+ (* i 1048576) j)) (recur i (inc j)))))))
(defn- grid-add!
  "File `it` — #js [cx cy r] a circle, #js [x1 y1 x2 y2] a box — under the cells box `b` covers."
  [^js g ^js it ^js b]
  (grid-cells b (fn [k] (if-let [^js a (.get g k)] (.push a it) (.set g k #js [it])) false)))
(defn- clear? [^js g ^js b]
  (not (grid-cells b (fn [k] (when-let [^js a (.get g k)] (.some a #(hits? b %)))))))

;; along the edge from its middle outwards: on it, then beside it — below a
;; flat line, left or right of a steep one: [t side dy], side × (half width + 4)
(def ^:private flat-tries
  (vec (for [t [0.5 0.42 0.58 0.34 0.66 0.26 0.74 0.18 0.82] o [[0 -4] [0 13]]] (into [t] o))))
(def ^:private steep-tries
  (vec (for [t [0.5 0.42 0.58 0.34 0.66 0.26 0.74 0.18 0.82] o [[0 -4] [1 4] [-1 4]]] (into [t] o))))

(defn- place-edge-labels
  "Where each relation's name goes: the first spot along its edge (`flat-tries` /
   `steep-tries`;
   where it stood last time first, so names do not hop while the map moves)
   whose box clears every node's circle and title (the selected one's orbit
   chips, a star system's arc names) and every name placed before it (the selected topic's own
   names first, then short edges — they have the fewest spots). None clear:
   CROWDED — shown only on hover or selection of an end or the edge, stacked
   at the middle once every clear name is placed (names are in graph units:
   zooming in never pulls two apart).
   `labelled` [[edge name] …]; `hm` a star system's marks (sizes, the star).
   Returns label key -> [#js [t dx dy] crowded?] and keeps it in `label-at` for ticks."
  [kg ids labelled hm sel]
  (let [nodes (js/Map.) placed (js/Map.) crowd (js/Map.)
        prev (js/Map. label-at)
        ;; every spot read once: `pos` subscribes the render each time
        at (into {} (keep (fn [id] (when-let [p (pos id)] [id p]))) ids)]
    (doseq [[id {:keys [x y]}] at
            :let [^js bx (.get box-of id)]]
      (if bx
        ;; an ontology's box holds its title: the box (and the selected one's chips) is what to clear
        (let [hw (+ 3 (aget bx 0)) hh (+ 3 (aget bx 1)) d (chip-d (outer-r bx))]
          (grid-add! nodes #js [(- x hw) (- y hh) (+ x hw) (+ y hh)] #js [(- x hw) (- y hh) (+ x hw) (+ y hh)])
          (when (= id sel)
            (doseq [ang [-35 35 145] :let [a (* (/ js/Math.PI 180) ang) cx (+ x (* d (js/Math.cos a))) cy (+ y (* d (js/Math.sin a)))]]
              (grid-add! nodes #js [cx cy 22] #js [(- cx 22) (- cy 22) (+ cx 22) (+ cy 22)]))))
      (let [r (node-r id)
            t (str (some-> (get-in kg [:concepts id]) (profile/shown :title)))
            t (if (or (= id sel) (<= (count t) 20)) t (str (subs t 0 19) "…"))
            fs (if (= id (:key hm)) 15 12.5)
            hw (+ 3 (* 0.54 (label-w t fs)))   ; bold: a little wider
            by (+ y r 16)
            rr (+ r 3)
            b #js [(- x hw) (- by (* 0.8 fs) 2) (+ x hw) (+ by (* 0.25 fs) 2)]]
        (grid-add! nodes #js [x y rr] #js [(- x rr) (- y rr) (+ x rr) (+ y rr)])
        (grid-add! nodes b b)
        ;; the selected topic's orbit chips (`orbit-chip`: at `chip-d`, 44 px targets)
        (when (= id sel)
          (doseq [ang [-35 35 145] :let [a (* (/ js/Math.PI 180) ang) d (chip-d r) cx (+ x (* d (js/Math.cos a))) cy (+ y (* d (js/Math.sin a)))]]
            (grid-add! nodes #js [cx cy 22] #js [(- cx 22) (- cy 22) (+ cx 22) (+ cy 22)]))))))
    ;; a star system's arc names and their «+M» (`hood-marks`, drawn at its own font size)
    (doseq [{:keys [lx ly label n more mx my]} (:arcs hm)
            :let [f (:font hm)
                  w (+ (* 0.5 (label-w (str label " · " n) f)) 4)
                  b #js [(- lx w) (- ly (* 0.7 f)) (+ lx w) (+ ly (* 0.7 f))]]]
      (grid-add! nodes b b)
      (when (pos? more)
        (let [b #js [(- mx (* 1.5 f)) (- my (* 0.7 f)) (+ mx (* 1.5 f)) (+ my (* 2 f))]] (grid-add! nodes b b))))
    (.clear label-at)
    (let [ord (profile/ordering-relation (fold/profile kg))
          ;; the box of `e`'s name at #js [t dx dy] (`text-spot`, along its arc)
          box (fn [{:keys [from to type]} hw p q ^js sp]
                (let [[x y] (text-spot p q (= from to) sp (bend-of (= ord type)))]
                  #js [(- x hw) (- y 10.5) (+ x hw) (+ y 4.5)]))
          ;; the selected topic's names first, then short edges: they have the fewest spots
          els (sort-by (fn [[{:keys [from to]} _ _ _ len]] (if (or (= sel from) (= sel to)) (- len 1e6) len))
                       (keep (fn [[{:keys [from to]} label :as el]]
                               (let [p (at to) q (at from)]
                                 (when (and p q (seq label))
                                   (conj el p q (js/Math.hypot (- (:x q) (:x p)) (- (:y q) (:y p)))))))
                             labelled))
          ;; pass 1: every name that has a clear spot along its edge
          tried (mapv (fn [[{:keys [from to] :as e} label p q]]
                        (let [hw (+ 2 (/ (label-w label 11) 2))
                              loop? (= from to)
                              fits (fn [^js sp] (let [b (box e hw p q sp)] (when (and (clear? nodes b) (clear? placed b)) [sp b])))
                              side (+ hw 4)
                              ok (or (some-> (.get prev (label-key e)) fits)
                                     (if loop?
                                       (fits #js [0.5 0 -4])   ; above its loop: one spot
                                       (some (fn [[t o dy]] (fits #js [t (* o side) dy]))
                                             (if (> (js/Math.abs (- (:y q) (:y p))) (js/Math.abs (- (:x q) (:x p)))) steep-tries flat-tries))))]
                          (when ok (grid-add! placed (second ok) (second ok)))
                          [e hw p q ok]))
                      els)]
      ;; pass 2, CROWDED — shown only with an end selected or hovered, then often
      ;; beside another (two relations of one pair: «publishes to» over «consumes»
      ;; read «putconsumes», 2026-12-04): stacked at the middle clear of every
      ;; name of pass 1 and of the other crowded ones — after pass 1, so a name
      ;; placed later never lands on a crowded one («writes to» on «reads from»)
      (reduce
       (fn [m [e hw p q ok]]
         (let [k (label-key e)
               [^js sp b] (or ok
                              (when-not (= (:from e) (:to e))
                                ;; clear of the nodes too where there is such a spot
                                (let [stack (fn [nodes?] (some (fn [dy] (let [sp #js [0.5 0 dy] b (box e hw p q sp)]
                                                                          (when (and (clear? placed b) (clear? crowd b) (or (not nodes?) (clear? nodes b))) [sp b])))
                                                               [-4 11 -19 26 -34 41 -49 56 -64 71]))]
                                  (or (stack true) (stack false))))
                              [#js [0.5 0 -4]])]
           (when (and b (not ok)) (grid-add! crowd b b))
           (.set label-at k sp)
           (assoc m k [sp (not ok)])))
       {}
       tried))))

(defn- hover-labels!
  "Show — or hide again — the crowded names of the relations `f` picks
   (`f` gets an `edge-els` entry #js [el from to kind key])."
  [f on?]
  (.forEach edge-els (fn [^js v _]
                       (when (and (= "text" (aget v 3)) (f v))
                         (if on? (.setAttribute (aget v 0) "data-hover" "") (.removeAttribute (aget v 0) "data-hover"))))))

(defn- edge-text
  "A relation's name where `place-edge-labels` put it ([#js [t dx dy] crowded?]); above
   the loop of a type → same type. `lit?`: an end or the edge is selected."
  [{:keys [from to type] :as e} label [at crowded?] lit?]
  (let [p (pos to) q (pos from)
        bend (bend-of (= type (profile/ordering-relation (store/profile))))]
    (when (and p q (seq label))
      (let [[x y] (text-spot p q (= from to) at bend)]
        ;; tapping it opens the edge's properties in its source node's popup
        [:text.edge-text {:x x :y y :text-anchor "middle"
                          :class (str (when crowded? "crowded") (when lit? " lit"))
                          :ref (el-ref edge-els [:text from type to] [from to "text" (label-key e) bend])
                          :on-pointer-down #(.stopPropagation %)
                          :on-click #(do (reset! edge-open [from type to]) (goto! (str "#/c/" (js/encodeURIComponent from))))}
         label]))))

;; kintale tap semantics: a single tap SELECTS (halo) or feeds link mode;
;; a second tap on the selected node opens the concept as a popup window
;; over the map (Denis 2026-09-08)

;; a big graph's star system is rebuilt round a topic only when asked —
;; «Центр здесь», the hubs list, the palette, an address — never by a tap
;; on the map, which only selects it (Denis 2026-12-03: «hubs expanding only
;; by clicking the label with nodes amount»). `tapped`: the topic a map tap
;; selected, which `hood` does not centre on
;; a ratom: «Центр здесь» on the topic already selected only clears it — the map must redraw
(defonce ^:private tapped (r/atom nil))
(defonce ^:private tapped-cleared
  (add-watch graph-sel ::tapped (fn [_ _ _ n] (when (not= n @tapped) (reset! tapped nil)))))

(defn- centre-on! "Build the star system round topic `id`." [id] (reset! tapped nil) (reset! graph-sel id))

(defn- node-click [id]
  ;; «double» = tapping the node that is already selected — no clock, so
  ;; a thumb gets there too (Denis 2026-09-08: «double tapping on Handy is
  ;; hard»); a mouse double-click is the same thing twice, fast
  (let [double? (= id @graph-sel)]
    (cond
      ;; «path to…»: this is the other end
      @path-from
      (let [from @path-from] (reset! path-from nil) (when (not= from id) (scene/path! from id)))

      (and @link-mode (nil? (:from @link-mode)))
      (reset! link-mode {:from id})

      (and @link-mode (= id (:from @link-mode)))
      (reset! link-mode nil)

      @link-mode
      (do (reset! link-draft {:from (:from @link-mode) :to id})
          (reset! link-mode nil))

      double? (goto! (str "#/c/" (js/encodeURIComponent id)))

      :else (do (reset! tapped id) (reset! graph-sel id)))))

;; a finger held still on a node (~500 ms, under 6 px) opens its menu, as a
;; right-click does: {:timer :fired?}
(defonce ^:private press (atom nil))
(defonce ^:private held-lift (atom false))   ; the finger lifted off a long-press: its click is swallowed

(defn- end-press!
  "Forget the press held on a node; true when its long-press opened the menu."
  []
  (let [{:keys [timer fired?]} @press]
    (some-> timer js/clearTimeout)
    (reset! press nil)
    (boolean fired?)))

(defn- start-press! [id x y]
  (end-press!)
  (reset! press {:timer (js/setTimeout (fn [] (swap! press assoc :fired? true) (reset! drag-id nil) (open-node-menu! id x y)) 500)}))

(defn- node-key!
  "The keyboard on a focused node: Enter selects it (a second Enter opens it),
   Space opens it, Shift+F10 or the menu key its node menu, an arrow focuses
   the nearest node that way (by position: within 60° of the arrow, the
   sideways distance counting double)."
  [^js e id]
  (let [k (.-key e)
        menu! #(let [b (.getBoundingClientRect (.-currentTarget e))] (open-node-menu! id (.-left b) (.-bottom b)))
        dir ({"ArrowRight" [1 0] "ArrowLeft" [-1 0] "ArrowDown" [0 1] "ArrowUp" [0 -1]} k)]
    (cond
      (or (.-altKey e) (.-ctrlKey e) (.-metaKey e)) nil   ; Alt+← is the browser's Back
      (= "Enter" k) (do (.preventDefault e) (node-click id))
      (= " " k) (do (.preventDefault e) (goto! (str "#/c/" (js/encodeURIComponent id))))
      (or (= "ContextMenu" k) (and (.-shiftKey e) (= "F10" k))) (do (.preventDefault e) (menu!))
      dir (let [at #(some-> (get @positions %) live)
                {x0 :x y0 :y} (at id)
                [dx dy] dir
                best (when x0
                       (->> (.keys node-els) es6-iterator-seq
                            (keep (fn [o] (when-let [{:keys [x y]} (and (not= o id) (at o))]
                                            (let [along (+ (* dx (- x x0)) (* dy (- y y0)))
                                                  side (js/Math.abs (- (* dx (- y y0)) (* dy (- x x0))))]
                                              (when (and (pos? along) (<= side (* 1.8 along))) [(+ along (* 2 side)) o])))))
                            (reduce (fn [a b] (if (or (nil? a) (< (first b) (first a))) b a)) nil)))]
            (.preventDefault e)
            (some-> best second (->> (.get node-els)) .focus))
      :else nil)))

(defn- svg-point
  "Screen → graph coordinates, through the svg's CTM so the viewBox
   (pan/zoom) is honoured."
  [^js svg-el e]
  (let [pt (.createSVGPoint svg-el)]
    (set! (.-x pt) (.-clientX e)) (set! (.-y pt) (.-clientY e))
    (let [w (.matrixTransform pt (.inverse (.getScreenCTM svg-el)))]
      [(.-x w) (.-y w)])))

;; --- pan / zoom (kintale graph.cljs's viewBox-driven vb, reduced) ---------
;; {:cx :cy :w :h} in graph units; nil until the map has a size
(defonce vb (r/atom nil))

;; another graph opened: its map starts fresh. The old viewport and spots
;; stayed, so a new graph's first nodes landed where the LAST graph was
;; being looked at — half off a phone's screen (UX walk 2026-11-19)
;; a big graph's map has three LEVELS (wiki/Big-Graphs.md § Galaxies): nil — the
;; star system (`hood`); [:galaxy {:hub id}] — one galaxy, the one topic `hub`
;; is in (a galaxy's id is its top hub's); [:universe] — every galaxy. Each is
;; what a scene step will name (wiki/Views.md): `galaxy {hub}` is this picture.
(defonce level (r/atom nil))
;; where a level's picture stands: its `anchor` (a topic or a galaxy id) at
;; world point `at`, the whole sized to the view `fit` [w h] it opened in —
;; a level forms around what was there, and the view does not move
(defonce ^:private level-at (atom nil))
(defonce ^:private drawn-at (atom {}))     ; galaxy id → its world spot, as last drawn
(defonce ^:private system-vb (atom nil))   ; the star system's view when the map went up
;; a zoom OUT (`zoom!`, turns with pauses under 1.5 s): when its last turn came,
;; the view it began on — a zoom out past the bound went up from a view already
;; pushed far out (novice walk 2026-12-05: Escape came back there), so the
;; system keeps the one before
(defonce ^:private gesture (atom {:t -1e9}))
(defonce ^:private push (atom 0))          ; how far a zoom pushed past its level's bound (log)
(def ^:private push-at (js/Math.log 2.5))  ; … this far, and the map changes level
(defonce ^:private tap-from (atom nil))    ; where a one-finger press on the map began
;; a galaxy disc or a star dragged on a level's picture (Denis 2026-12-03: «universe
;; and star system get physics, all look same»): where each was moved to, this
;; visit — {id [x y]} in the picture's units, forgotten when the level changes —
;; and the press: {:id :x0 :y0 :at0 :moved?}. `level-shown`: the picture as last
;; drawn — {:at :r :e :gap :s} — what a drag pushes against
(defonce ^:private level-moved (r/atom {}))
(defonce ^:private level-drag (atom nil))
(defonce ^:private level-shown (atom nil))
(defonce ^:private level-moved-reset (add-watch level ::moved (fn [_ _ o n] (when (not= o n) (reset! level-moved {})))))

(defonce ^:private view-reset
  (add-watch store/current ::view-reset
             ;; the sim too: two graphs of the same ids and links have the same signature, and the new one was never laid out
             (fn [_ _ old new] (when (not= old new) (reset! vb nil) (reset! own-view nil) (reset! positions {}) (swap! sim-state assoc :sig nil) (reset! level nil)))))
(defonce ^:private pointers (atom {}))   ; pointer-id -> [clientX clientY]
(def ^:private min-w 200)
;; the farthest out: `zoom-max` (a big graph's neighbourhood can be wider than 8000)

(defn- zoom-bounds
  "[nearest farthest] width of the view: a star system's from its layout
   (`zoom-max`); a galaxy's or the universe's from the view it opened in."
  []
  (if-let [[w] (and @level (:fit @level-at))]
    ;; the universe out no further than about its picture: never a speck
    [(/ w 8) (* (if (= :universe (first @level)) 1.25 2.5) w)]
    [min-w @zoom-max]))

(defn- zoom-at
  "vb scaled by `factor` (>1 out, <1 in), the graph point (px,py) fixed."
  [{:keys [cx cy w h]} px py factor]
  (let [new-w (let [[lo hi] (zoom-bounds)] (max lo (min hi (* w factor))))
        scale (/ new-w w)
        new-h (* h scale)
        fx (/ (- px (- cx (/ w 2))) w)
        fy (/ (- py (- cy (/ h 2))) h)]
    {:cx (- px (* (- fx 0.5) new-w)) :cy (- py (* (- fy 0.5) new-h)) :w new-w :h new-h}))

(defn- px->world
  "How many graph units one screen pixel is at the current zoom."
  [^js svg-el]
  (/ (:w @vb) (max 1 (.-clientWidth svg-el))))

(declare level-up! open-hit!)

;; until when a zoom does nothing (`zoom!`, performance.now ms): a level just changed, the gesture goes on
(defonce ^:private zoom-hold (atom 0))
(defonce ^:private level-time
  (add-watch level ::time (fn [_ _ o n] (when (not= o n) (reset! push 0) (reset! zoom-hold (+ (js/performance.now) 500))))))

(defn- zoom!
  "Zoom the view by `factor` about graph point (px,py). Pushed on past its
   level's bound (by `push-at`), a big graph's map changes level: out — up
   (star system → galaxy → universe); in — down into the galaxy or star
   under the pointer (client point [x y], its `data-hit`). Each level takes a
   push of its own: after a change the gesture does nothing until it pauses
   (250 ms; half a second at least), told by the events' own time `t` — a
   render holding the page must not end it — one fling went from a star
   system to the universe, past the galaxy."
  [px py factor [x y] t]
  ;; a zoom out begins after a pause or a zoom in: the view it began on is where Escape returns
  (swap! gesture (fn [g] (if (> factor 1)
                           {:t t :vb (if (> (- t (:t g)) 1500) @vb (:vb g))}
                           {:t -1e9})))
  (let [{:keys [w]} @vb
        [lo hi] (zoom-bounds)
        f (js/Math.log factor)
        lv @level]
    (cond
      (< t @zoom-hold) (swap! zoom-hold max (+ t 250))
      (or (and (pos? f) (>= w (* 0.999 hi))) (and (neg? f) (<= w (* 1.001 lo))))
      (let [p (if (= (pos? f) (pos? @push)) (+ @push f) f)]
        (if (< (js/Math.abs p) push-at)
          (reset! push p)
          (do (reset! push 0)
              (if (pos? f)
                (level-up!)
                (some-> (js/document.elementFromPoint x y) (.closest "[data-hit]") open-hit!)))))
      :else (reset! push 0))
    ;; a new level opens sized to the view as it was: this turn's zoom is spent on it
    (when (and (= lv @level) (>= t @zoom-hold)) (own-view!) (swap! vb zoom-at px py factor))))

(defn- wheel! [^js e]
  ;; a native listener ({passive false}), not React's — React marks wheel
  ;; passive and preventDefault is ignored, so the page scrolled instead
  (.preventDefault e)
  (when @vb
    (let [svg (.-currentTarget e)
          [px py] (svg-point svg e)
          factor (js/Math.pow 1.0015 (.-deltaY e))]
      (zoom! px py factor [(.-clientX e) (.-clientY e)] (.-timeStamp e)))))

(declare unoverlap)

(defn- bg-down! [^js e]
  (.setPointerCapture (.-currentTarget e) (.-pointerId e))
  ;; on a galaxy's disc or a star: it may be dragged (`level-moved`)
  (reset! level-drag (when-let [el (and @level (empty? @pointers) (some-> (.-target e) (.closest ".gx-disc, .gx-star")))]
                       (let [id (.. el -dataset -id)]
                         (when-let [at0 (get-in @level-shown [:at id])]
                           {:id id :x0 (.-clientX e) :y0 (.-clientY e) :at0 at0}))))
  ;; a tap on a galaxy or a star is told at the end of the press (`bg-up!`):
  ;; the map holds the pointer, so a click never reaches them
  (reset! tap-from (when (empty? @pointers) [(.-clientX e) (.-clientY e)]))
  (swap! pointers assoc (.-pointerId e) [(.-clientX e) (.-clientY e)]))

(defn- bg-move! [^js e]
  (when (and @vb (contains? @pointers (.-pointerId e)))
    (let [svg (.closest (.-currentTarget e) "svg")
          before @pointers
          after (assoc before (.-pointerId e) [(.-clientX e) (.-clientY e)])
          k (px->world svg)]
      (reset! pointers after)
      (case (count after)
        ;; one finger / mouse on a disc or a star: it moves, the ones round it give way
        ;; (pushed clear, it pinned: `unoverlap`); past 6 px, so a tap still opens it
        1 (if-let [{:keys [id x0 y0 at0 moved?]} @level-drag]
            (let [dx (- (.-clientX e) x0) dy (- (.-clientY e) y0)]
              (when (or moved? (> (js/Math.hypot dx dy) 6))
                (swap! level-drag assoc :moved? true)
                (let [{:keys [at r e gap s]} @level-shown
                      [ax ay] at0
                      at (assoc at id [(+ ax (/ (* k dx) s)) (+ ay (/ (* k dy) s))])]
                  (reset! level-moved (unoverlap (keys at) at r e gap id)))))
          (let [[[x0 y0]] (vals before) [[x1 y1]] (vals after) [tx ty] @tap-from]
            ;; past a tap's 6 px (`bg-up!`), or the rest of a pinch
            (when-not (and tx (< (js/Math.hypot (- x1 tx) (- y1 ty)) 6)) (own-view!))
            (swap! vb #(assoc % :cx (- (:cx %) (* k (- x1 x0))) :cy (- (:cy %) (* k (- y1 y0)))))))
        ;; two fingers: pinch about the midpoint, and the midpoint's drift pans
        2 (let [[[ax0 ay0] [bx0 by0]] (vals before) [[ax1 ay1] [bx1 by1]] (vals after)
                d0 (max 1 (js/Math.hypot (- bx0 ax0) (- by0 ay0)))
                d1 (max 1 (js/Math.hypot (- bx1 ax1) (- by1 ay1)))
                mid #js {:clientX (/ (+ ax1 bx1) 2) :clientY (/ (+ ay1 by1) 2)}
                [px py] (svg-point svg mid)
                mdx (- (/ (+ ax1 bx1) 2) (/ (+ ax0 bx0) 2))
                mdy (- (/ (+ ay1 by1) 2) (/ (+ ay0 by0) 2))]
            (zoom! px py (/ d0 d1) [(.-clientX mid) (.-clientY mid)] (.-timeStamp e))
            (swap! vb #(-> % (update :cx - (* k mdx)) (update :cy - (* k mdy)))))
        nil))))

(defn- bg-up! [^js e]
  (swap! pointers dissoc (.-pointerId e))
  (reset! level-drag nil)
  (let [[x0 y0] @tap-from x (.-clientX e) y (.-clientY e)]
    (reset! tap-from nil)
    (when (and x0 (empty? @pointers) (< (js/Math.hypot (- x x0) (- y y0)) 6))
      (if @level
        (some-> (js/document.elementFromPoint x y) (.closest "[data-hit]") open-hit!)
        ;; a tap on the map's ground clears the selection: the map undims (the calmer map)
        ;; — and closes the node's popup with it: the popup is the selection's
        (when-not (or @link-mode @path-from)
          (reset! graph-sel nil) (reset! edge-open nil)
          (when (= :concept (:view @route)) (goto! "#/")))))))

(defn- glyph
  "Stroke icon inside the node, kintale style: drawn in the node's paper
   color so shape, not color alone, tells the status."
  ([ic stroke] (glyph ic stroke R))
  ([ic stroke size]
   (when-let [ps (icons/icon-paths ic)]
     [:g {:style {:pointer-events "none"}
          :transform (str "scale(" (/ size 24) ") translate(-12,-12)")}
      (for [[j d] (map-indexed vector ps)]
        ^{:key j} [:path {:d d :fill "none" :stroke stroke
                          :stroke-width 2.2 :stroke-linecap "round"
                          :stroke-linejoin "round"}])])))

;; --- delayed removal (kintale rel-del): × arms a countdown, nothing is
;; written until the ring closes, ↺ inside the ring takes it back

(def ^:private del-ms 6000)
(defonce del-pending (r/atom {}))   ; key -> timeout id

(defn- del-toggle!
  "Arm or cancel the removal `ev` under key `k`. A removal the guard would
   refuse (a course target) says so at once instead of after the ring.
   `done` = the snack once written (default «removed»). `ev` may be a
   function, called when it is armed and again when it fires: a removal
   that rewrites a whole property (a declared field) is built from the
   graph as it stands then, so an edit during the ring is kept."
  [k ev & [done]]
  (if-let [tid (get @del-pending k)]
    (do (js/clearTimeout tid) (swap! del-pending dissoc k))
    (if-let [err (fold/guard (store/kg) (assoc (if (fn? ev) (ev) ev) :ev/id "probe" :ev/ns "" :ev/actor "" :ev/ts 0))]
      (reset! store/last-error err)
      (swap! del-pending assoc k
             (let [home @store/current]
             (js/setTimeout (fn []
                              (swap! del-pending dissoc k)
                              ;; the ring belongs to the graph it was armed in:
                              ;; after a switch it removed the same id from the
                              ;; graph open by then (review 2026-10-16 A7)
                              (when (store/append-to? home)
                                (let [ev (if (fn? ev) (ev) ev)]
                                (store/after! (store/append! ev)
                                              #(when (nil? %)
                                                 (when (= (:id ev) @graph-sel) (reset! graph-sel nil))
                                                 (snack! (t (or done :ui/removed))))))))
                            del-ms))))))

(defn- rm-btn
  "Panel-row removal: trash, or the revert ring while armed."
  [k ev]
  (let [pending? (contains? @del-pending k)]
    [:button.rbtn.sm.pt-rm {:title (t (if pending? :ui/cancel :ui/remove))
                            :aria-label (t (if pending? :ui/cancel :ui/remove))
                            :class (when pending? "pending")
                            :on-click #(del-toggle! k ev)}
     (if pending?
       [:svg {:width 20 :height 20 :viewBox "0 0 20 20"}
        [:circle.rel-ring {:cx 10 :cy 10 :r 8.5 :fill "none" :stroke "var(--danger, #d03b3b)"
                           :stroke-width 2 :transform "rotate(-90 10 10)" :pathLength 100}]
        [:text {:x 10 :y 10.5 :text-anchor "middle" :dominant-baseline "middle"
                :font-size 10 :fill "currentColor"} "↺"]]
       [icons/icon :trash])]))

(defn- orbit-chip
  "Kintale orbit chip: a small round button on the selected node's rim."
  [cls ang rr title on-click body]
  ;; far enough that the 44 px target clears the node (d − 22 > R): at R+16 it
  ;; covered the node's own rim, and a second tap to open a selected topic
  ;; armed its removal — «a course teaches this topic» on a course target, a
  ;; silent 6 s countdown on any other (2026-11-27)
  (let [a (* (/ js/Math.PI 180) ang) d (chip-d rr)]
    [:g {:class (str "orbit " cls)
         :transform (str "translate(" (* d (js/Math.cos a)) "," (* d (js/Math.sin a)) ")")
         ;; the node under the chip must not start a drag or a select
         :on-pointer-down #(.stopPropagation %)
         :on-pointer-up #(.stopPropagation %)
         :on-click (fn [^js e] (.stopPropagation e) (on-click))}
     [:title title]
     [:circle {:r 11}]
     ;; the visible chip stays small; the target is thumb-sized (44 px)
     [:circle.orbit-hit {:r 22}]
     body]))

;; --- neighbourhood + reset layout (kintale graph tools) -------

(defonce ^:private adjacency-cache (atom [nil nil]))

(defn- adjacency
  "id -> neighbour set over every edge but grounded-in, both directions.
   Kept for the last graph value: the big map asks on every render."
  [kg]
  (let [[k v] @adjacency-cache]
    (if (identical? k (:edges kg))
      v
      (let [v (persistent!
               (reduce (fn [m {:keys [from to]}] (-> m (assoc! from (conj (get m from #{}) to)) (assoc! to (conj (get m to #{}) from))))
                       (transient {}) (remove #(= :grounded-in (:type %)) (:edges kg))))]
        (reset! adjacency-cache [(:edges kg) v])
        v))))

(defn- edges-among
  "The edges (but grounded-in) between topics of the set `shown` — off the
   fold's per-node index, never a scan of every edge."
  [kg shown]
  (distinct (for [id shown, e (fold/edges-at kg id)
                  :when (and (not= :grounded-in (:type e)) (shown (:from e)) (shown (:to e)))]
              e)))

;; --- a big graph's map: a neighbourhood (wiki/Graph-Store.md, wiki/UX.md «no
;; global hairball») — past `big-at` topics the map shows one topic and what
;; lies 1–2 links away, nearest first, at most `hood-cap`; tapping a topic
;; re-centres it, the palette jumps anywhere. Below, the whole graph as ever.
(def ^:private big-at 500)
(def ^:private hood-cap 300)
(defonce ^:private hood-centre (atom nil))

(declare focus-root)

(defn- big? [kg] (> (count (:concepts kg)) big-at))

;; a SCENE on the map (wiki/Views.md, loretile.scene): the map is handed the
;; scene's graph — its topics and the links among them — and lays it out by
;; the scene's kind, never by forces, whatever its size
(defn- scene-kg? [kg] (scene/scene-kg? kg))
(defn- starry? "Laid out without forces: a big graph's star system, or a scene." [kg] (or (scene-kg? kg) (big? kg)))

(defonce ^:private top-hubs-cache (atom nil))

(defn- top-hubs
  "The 20 most connected topics, [[id title links] …] most first: the
   server's count for a graph held as a window (over the whole graph), else
   counted here off the fold's per-node index — once per edge set."
  [kg]
  (or (seq (:hubs (store/window-of)))
      (let [[k v] @top-hubs-cache]
        (if (identical? k (:edges kg))
          v
          (let [v (->> (fold/neighbour-index kg)
                       (keep (fn [[id ks]] (when (contains? (:concepts kg) id)
                                             (let [n (count (remove #(= :grounded-in (nth % 2)) ks))]
                                               (when (pos? n) [id n])))))
                       (sort-by (fn [[id n]] [(- n) id]))
                       (take 20)
                       (mapv (fn [[id n]] [id (some-> (get-in kg [:concepts id]) (profile/shown :title)) n])))]
            (reset! top-hubs-cache [(:edges kg) v])
            v)))))

;; the most connected: the views drop-down's last section (`views-dd`), collapsed
;; until opened (Denis 2026-12-02: it covered the map's left side); whether it
;; is open is remembered on this device
(def ^:private hubs-open-key "loretile-hubs-open")
(defonce ^:private hubs-open
  (r/atom (= "1" (try (.getItem js/localStorage hubs-open-key) (catch :default _ nil)))))

;; what the author opened of the star system: [planet n] — a planet's moons
;; past the first `moon-cap`, n of them (a moon can be opened too); {arc-key n}
;; — an arc's planets past the first `arc-cap`. Kept while the system keeps
;; its centre, forgotten when it changes (Denis 2026-12-03: «allow user to
;; open and close those, so user can shrink view or expand»)
(def ^:private arc-cap 60)   ; an arc of the neighbourhood shows its first 60, then «+M»
(def ^:private moon-cap 8)   ; and each node of it its first 8 further out, then «+N»
(def ^:private open-step 300) ; one tap on a «+N» opens at most this many more
(defonce ^:private opened (r/atom nil))   ; {:centre id :moons [[id n] …] :arcs {key n}}

(defn- opened-of "What is opened round `centre`." [centre] (let [o @opened] (when (= centre (:centre o)) o)))

(defn- open!
  "Open `open-step` more of planet `id`'s moons (`kind` :moons) or of arc `id`'s
   planets (:arcs) round `centre`; with `fold?`, fold them back."
  [centre kind id & [fold?]]
  (swap! opened (fn [o]
                  (let [o (if (= centre (:centre o)) o {:centre centre :moons [] :arcs {}})]
                    (case kind
                      :arcs (if fold? (update o :arcs dissoc id) (update-in o [:arcs id] (fnil + 0) open-step))
                      :moons (let [ms (filterv #(not= id (first %)) (:moons o))
                                   n (+ open-step (or (some #(when (= id (first %)) (second %)) (:moons o)) 0))]
                               ;; in the order opened: each opened node's fan its own band (`hood-layout`)
                               (assoc o :moons (if fold? ms (if (some #(= id (first %)) (:moons o))
                                                              (mapv #(if (= id (first %)) [id n] %) (:moons o))
                                                              (conj ms [id n]))))))))))

(defn- ego-groups
  "`x`'s neighbours by relation and direction — [{:type :out? :ids}], `:ids`
   sorted by title, every one of them. A neighbour by two relations sits in
   the first group (outgoing first, then by relation name)."
  [kg x]
  (let [title #(or (some-> (get-in kg [:concepts %]) (profile/shown :title)) "")
        rank (fn [[type out?]] [(if out? 0 1) (name type)])]
    (->> (fold/edges-at kg x)
         (keep (fn [{:keys [from to type]}]
                 (let [out? (= x from) o (if out? to from)]
                   (when (and (not= :grounded-in type) (not= o x) (contains? (:concepts kg) o))
                     [[type out?] o]))))
         (sort-by (comp rank first))
         (reduce (fn [[seen m] [k o]] (if (seen o) [seen m] [(conj seen o) (update m k (fnil conj []) o)]))
                 [#{} {}])
         second
         (sort-by (comp rank key))
         (mapv (fn [[[type out?] os]] {:type type :out? out? :ids (vec (sort-by (juxt title identity) os))})))))

(defonce ^:private hood-cache (atom nil))

(declare scene-hood)

(defn- hood
  "{:centre id :ids [id …] :depth {id hops} :groups (ego-groups of the
   centre)} of a big graph's map, or nil for a small one; a scene's
   (`scene-hood`, with its :kind) when `kg` is the scene's."
  [kg]
  (if (scene-kg? kg)
    (scene-hood kg)
  (when (big? kg)
    (let [known? #(contains? (:concepts kg) %)
          ;; a topic a map tap selected is not centred on (`tapped`)
          sel (let [s (focus-root)] (when (not= s @tapped) s))
          _ (when (known? sel) (reset! hood-centre sel))
          ;; a big graph held as a window: the window follows the focus (after this render)
          _ (when (and sel (store/windowed?)) (js/setTimeout #(sync/recentre! sel) 0))
          centre (if (known? @hood-centre)
                   @hood-centre
                   ;; nothing chosen yet: the most connected topic (Denis
                   ;; 2026-12-02: «find nodes with most connections and build around them»)
                   (or (ffirst (filter #(known? (first %)) (top-hubs kg))) (first (keys (:concepts kg)))))
          ;; what was opened round another centre is forgotten
          _ (when (some-> @opened :centre (not= centre)) (reset! opened nil))
          op (opened-of centre)
          [ckg ccentre cached cop] @hood-cache]
      ;; asked several times a render: once per graph value, centre and what is opened
      (if (and (identical? ckg kg) (= ccentre centre) (= cop op))
        cached
        (let [groups (ego-groups kg centre)
              ;; ring 1 is the centre's arcs, each its first `arc-cap` (more when
              ;; opened, `opened`); the rest stay off the map (not pulled into a
              ;; ring further out). An arc too long keeps its most connected: the planets with moons
              more (reduce + 0 (vals (:arcs op)))
              cap (+ hood-cap more)
              ring1 (vec (take (dec cap) (mapcat #(take (+ arc-cap (get-in op [:arcs (str (name (:type %)) (:out? %))] 0))
                                                        (sort-by (fn [id] (- (degree kg id))) (:ids %)))
                                                 groups)))
              ;; neighbours off the fold's per-node index (no whole-graph pass)
              adj (fn [id] (keep #(when (not= :grounded-in (:type %)) (if (= id (:from %)) (:to %) (:from %)))
                                 (fold/edges-at kg id)))
              ;; 1–2 links out; further while the map would show fewer than 40
              v (loop [out (into [centre] ring1)
                       seen (into #{centre} (mapcat :ids groups))
                       depth (into {centre 0} (map #(vector % 1) ring1))
                       parent (zipmap ring1 (repeat centre))
                       frontier ring1 d 1]
                  (if (or (and (>= d 2) (>= (count out) 40)) (empty? frontier) (>= (count out) cap))
                    {:centre centre :ids out :depth depth :parent parent :groups groups}
                    ;; moons: each node its first `moon-cap` not yet on the map
                    (let [[nxt par] (reduce (fn [[v par] id]
                                              (let [ks (->> (adj id) (filter known?) (remove seen) (remove par)
                                                            distinct sort (take moon-cap))]
                                                [(into v ks) (into par (map #(vector % id) ks))]))
                                            [[] {}] frontier)
                          nxt (vec (take (- cap (count out)) nxt))]
                      (recur (into out nxt) (into seen nxt) (into depth (map #(vector % (inc d)) nxt))
                             (into parent (select-keys par nxt)) nxt (inc d)))))
              ;; an opened node's moons past those shown: its next n neighbours
              ;; off the map, each fanned beside it (`hood-layout`'s :extra)
              v (reduce (fn [{:keys [ids depth] :as v} [x n]]
                          (if (or (= x centre) (not (depth x)))
                            v
                            (let [have (set ids)
                                  ks (->> (adj x) (filter known?) (remove have) distinct sort (take n) vec)]
                              (-> v (update :ids into ks)
                                  (update :depth into (map #(vector % (inc (depth x))) ks))
                                  (update :parent into (map #(vector % x) ks))
                                  (update :extra (fnil conj []) [x ks])))))
                        v (:moons op))]
          (reset! hood-cache [kg centre v op])
          v))))))

(defn- scene-hood
  "The scene on as `hood`'s shape plus its :kind — how the map lays it out,
   by the recipe's last step: :ego (an expand — the star system around that
   topic; a scene of one topic), :path (the chains, left → right), :cycles
   (each cycle a ring, in the order the server walked it), :grid (a
   select, a find, a galaxy — by relevance) or :keep (a hide, an add: what
   is shown stays where it is). Once per scene graph and recipe."
  [kg]
  (let [rc (scene/drawn-recipe) [ck crc cv] @hood-cache]
    (if (and (identical? ck kg) (= crc rc))
      cv
      (let [i (scene/info)
            known? #(contains? (:concepts kg) %)
            ids (filterv known? (get i "ids"))
            st (peek (scene/steps rc))
            paths (seq (filter seq (get (peek (get i "steps")) "paths")))
            cycles (seq (filter seq (map #(filterv known? %) (get (peek (get i "steps")) "cycles"))))
            star (when (= "query" (:step st)) (query/star-of (:text st)))
            kind (cond (empty? ids) :keep
                       (= "cycles" (:step st)) (if cycles :cycles :keep)
                       ;; CALL cycles() alone: its rings
                       (and (= "query" (:step st)) cycles) :cycles
                       (or (= "expand" (:step st)) star) :ego
                       (= "path" (:step st)) (if paths :path :keep)
                       (#{"select" "find" "galaxy" "filter" "query"} (:step st)) :grid
                       (and (= "show" (:step st)) (= 1 (count ids))) :ego
                       :else :keep)
            centre (let [c (case (:step st) "expand" (:id st) "path" (:from st) "galaxy" (:hub st) "query" (:id star) nil)]
                     (if (known? c) c (first ids)))
            v (case kind
                :ego (let [adj (adjacency kg) in? (set ids)
                           ;; breadth-first from the centre over the scene: rings and who each hangs off
                           [depth parent] (loop [depth {centre 0} parent {} frontier [centre] d 1]
                                            (let [nxt (reduce (fn [m a] (reduce (fn [m b] (if (or (depth b) (m b) (not (in? b))) m (assoc m b a)))
                                                                                m (sort (get adj a #{}))))
                                                              {} frontier)]
                                              (if (empty? nxt)
                                                [depth parent]
                                                (recur (into depth (map #(vector % d) (keys nxt))) (merge parent nxt) (vec (sort (keys nxt))) (inc d)))))]
                       {:depth depth :parent parent :groups (ego-groups kg centre)})
                :path {:paths paths :tree (set (for [p paths [a b] (partition 2 1 p)] #{a b}))}
                ;; each cycle a ring; the links inside one drawn, the rest faint
                :cycles (let [ring (into {} (for [[k c] (map-indexed vector cycles) id c] [id k]))]
                          {:cycles (vec cycles)
                           :tree (set (for [{:keys [from to type]} (:edges kg)
                                            :when (and (not= :grounded-in type) (some? (ring from)) (= (ring from) (ring to)))]
                                        #{from to}))})
                {})
            v (assoc v :kind kind :centre centre :ids ids)]
        (reset! hood-cache [kg rc v])
        v))))

;; --- the neighbourhood's layout (Denis 2026-12-02 on 3 576 topics: «I click a
;; node and it teleports somewhere I can't even see», «we need better
;; grouping», «I can't scroll out»): no physics. The centre stays where it
;; was on screen; its neighbours sit on a ring around it in ARCS, one per
;; relation and direction, labelled with the relation and its count; what
;; lies further sits on rings outside, each near the node it hangs off. A
;; ring too long for its circle staggers into up to three rows. Layers never
;; apply here: columns by depth over the WHOLE graph put the neighbourhood in
;; one row, its nodes hundreds of columns apart.
(def ^:private slot 130)       ; a node and its label side by side on a ring
(def ^:private row-step 110)   ; between the staggered rows of one ring

(defn- ring-of
  "[rows radius] of a ring of `n` slots at least `rmin` out, with room to
   spare (moons keep near their planet); one row up to 900 units out."
  [n rmin]
  (let [need (/ (* 1.3 n slot) (* 2 js/Math.PI))
        k (-> (/ need (max rmin 900)) js/Math.ceil (max 1) (min 3))]
    [k (max rmin (/ need k))]))

(defn- pack-angles
  "Angles for the wished angles `as` (sorted), at least `s` apart around the
   circle, each as near its wish as the others allow; evenly spread when
   they do not fit."
  [as s]
  (let [n (count as) tau (* 2 js/Math.PI)
        ;; in their order, turned to sit on their wishes on the whole
        even #(let [base (mapv (fn [i] (* tau (/ i n))) (range n))
                    off (/ (reduce + (map - as base)) n)]
                (mapv (fn [b] (+ b off)) base))]
    (if (>= (* n s) tau)
      (even)
      ;; start after the widest gap, so no push wraps round into the first
      (let [gaps (map-indexed (fn [i a] [(- (if (< (inc i) n) (nth as (inc i)) (+ (first as) tau)) a) i]) as)
            i0 (mod (inc (second (apply max-key first gaps))) n)
            rot (mapv #(if (< % i0) (+ (nth as %) tau) (nth as %)) (concat (range i0 n) (range 0 i0)))
            pushed (reduce (fn [v a] (conj v (if (seq v) (max a (+ (peek v) s)) a))) [] rot)]
        (if (> (- (peek pushed) (first pushed)) (- tau s))
          (even)
          ;; pushes only go forward: shift back onto the wishes
          (let [shift (/ (- (reduce + rot) (reduce + pushed)) n)]
            ;; back in the order asked: rot started at i0
            (mapv #(+ shift (nth pushed (mod (- % i0) n))) (range n))))))))

(defn- hood-layout
  "Where each of `ids` stands around the centre at `[ax ay]`:
   {:at {id [x y]} :arcs [{:key :d :lx :ly :label :n :more :mx :my}] :size}."
  [kg {:keys [centre depth parent groups extra]} [ax ay] ids]
  (let [;; an opened node's further moons (`hood`'s :extra) go last, outside
        ;; all of it: opening one moves nothing else
        extra? (set (mapcat second extra))
        ids (remove extra? ids)
        tau (* 2 js/Math.PI)
        polar (fn [a r] [(+ ax (* r (js/Math.cos a))) (+ ay (* r (js/Math.sin a)))])
        ;; ring 1: the arcs, one empty slot after each (where «+M» goes)
        arcs (keep #(let [shown (filterv (fn [id] (= 1 (get depth id))) (:ids %))] (when (seq shown) (assoc % :shown shown))) groups)
        n1 (+ (reduce + (map (comp count :shown) arcs)) (count arcs))
        [k1 r1] (ring-of n1 240)
        ang1 (fn [i] (+ (- (/ js/Math.PI 2)) (* tau (/ i (max n1 1)))))
        [at1 arc-marks] (reduce (fn [[at marks i] {:keys [type out? ids shown]}]
                                  (let [n (count shown)
                                        half (/ tau (max n1 1) 2.6)
                                        a0 (- (ang1 i) half) a1 (+ (ang1 (+ i n -1)) half)
                                        ra (- r1 R 26)
                                        [x0 y0] (polar a0 ra) [x1 y1] (polar a1 ra)
                                        [lx ly] (polar (/ (+ a0 a1) 2) (- ra 24))
                                        [mx my] (polar (ang1 (+ i n)) r1)
                                        fwd (edge-label kg type false)
                                        label (if out? fwd (let [l (edge-label kg type true)] (if (= l fwd) (str "← " l) l)))]
                                    [(into at (map-indexed (fn [j id] [id (polar (ang1 (+ i j)) (+ r1 (* row-step (mod (+ i j) k1))))]) shown))
                                     (conj marks {:key (str (name type) out?)
                                                  :d (str "M" x0 "," y0 " A" ra "," ra " 0 " (if (> (- a1 a0) js/Math.PI) 1 0) " 1 " x1 "," y1)
                                                  :lx lx :ly ly :label label :n (count ids)
                                                  :more (- (count ids) n) :mx mx :my my})
                                     (+ i n 1)]))
                                [{centre [ax ay]} [] 0] arcs)
        ;; further orbits: moons, each fanned out beside the node it hangs off
        [at orbits rout outs] (loop [at at1 orbits (when (seq arcs) [r1]) d 2 rin (+ r1 (* row-step (dec k1))) outs {1 (+ r1 (* row-step (dec k1)))}]
                      (let [ms (filter #(and (= d (get depth %)) (not (at %))) ids)]
                        (if (empty? ms)
                          [at orbits rin outs]
                          (let [[k r] (ring-of (count ms) (+ rin (if (< (count ms) 3) slot 170)))
                                s (/ slot (* k r))
                                angle (fn [[x y]] (js/Math.atan2 (- y ay) (- x ax)))
                                fans (group-by #(some-> (get parent %) at angle) ms)
                                wish (sort-by first (for [[pa kids] fans, [j id] (map-indexed vector kids)]
                                                      [(+ (or pa 0) (* s (- j (/ (dec (count kids)) 2)))) id]))
                                as (pack-angles (mapv first wish) s)]
                            (recur (into at (map-indexed (fn [i [_ id]] [id (polar (nth as i) (+ r (* row-step (mod i k))))]) wish))
                                   (cond-> orbits (> (count ms) 2) (conj r)) (inc d) (+ r (* row-step (dec k)))
                                   (assoc outs d (+ r (* row-step (dec k)))))))))
        ;; anything else (a proposal, a topic no ring reached): one more ring
        ;; outside — a row below ran off far to both sides with many of them
        rest (vec (remove at ids))
        [kr rr] (ring-of (count rest) (+ rout 170))
        at (into at (map-indexed (fn [i id] [id (polar (+ (- (/ js/Math.PI 2)) (* tau (/ i (max 1 (count rest)))))
                                                       (+ rr (* row-step (mod i kr))))])
                                 rest))
        orbits (cond-> orbits (> (count rest) 2) (conj rr))
        ;; each opened node's fan: rows outward from just past its own moons'
        ;; ring, centred on its bearing, at most half the circle wide — what
        ;; it lands on gives way when it arrives (`build-hood!`'s settle)
        at (reduce (fn [at [x ks]]
                     (if-let [[px py] (at x)]
                       (let [th (js/Math.atan2 (- py ay) (- px ax))
                             r0 (max (+ (js/Math.hypot (- px ax) (- py ay)) 170) (+ (get outs (inc (get depth x)) 0) row-step))]
                         (loop [at at ks ks r r0]
                           (if (empty? ks)
                             at
                             (let [s (/ slot r)
                                   k (min (count ks) (inc (js/Math.floor (/ js/Math.PI s))))
                                   row (take k ks)]
                               (recur (into at (map-indexed (fn [i id] [id (polar (+ th (* s (- i (/ (dec k) 2)))) r)]) row))
                                      (drop k ks) (+ r row-step))))))
                       at))
                   at extra)]
    {:at at :arcs arc-marks :orbits orbits
     ;; the farthest any node stands from the centre, for the arcs' type size
     :reach (apply max 300 (map (fn [[x y]] (js/Math.hypot (- x ax) (- y ay))) (vals at)))}))

(defn- in-view?
  "Do world points `pts` all stand inside the view, clear of its edges?"
  [pts]
  (let [{:keys [cx cy w h]} @vb m (* 1.5 R)]
    (every? (fn [[x y]] (and (< (+ (- cx (/ w 2)) m) x (- (+ cx (/ w 2)) m)) (< (+ (- cy (/ h 2)) m) y (- (+ cy (/ h 2)) m)))) pts)))

(defn- scene-layout
  "Where each of a scene's `ids` stands, the centre at `[ax ay]` (`hood-layout`'s
   shape): :ego — the star system around it; :path — each chain a row, left
   → right from the centre (its `from`), a topic on several chains once, at
   their mean height; :cycles — each cycle a ring, the rings in rows, biggest
   first; :grid — rows by relevance from the centre; :keep —
   every topic shown stays where it is (`kept-at`). What the kind leaves
   unplaced goes in rows below."
  [kg {:keys [kind paths cycles] :as hd} [ax ay] ids kept-at]
  (if (= :ego kind)
    (hood-layout kg hd [ax ay] ids)
    (let [grid (fn [ids x0 y0] (let [cols (max 1 (js/Math.ceil (js/Math.sqrt (* 1.5 (count ids)))))]
                                 (into {} (map-indexed (fn [i id] [id [(+ x0 (* 170 (mod i cols))) (+ y0 (* 140 (quot i cols)))]]) ids))))
          at (case kind
               :path (let [n (count paths)
                           occ (reduce (fn [m [r p]] (reduce (fn [m [j id]] (update m id (fnil conj []) [j r])) m (map-indexed vector p)))
                                       {} (map-indexed vector paths))]
                       (into {} (for [[id os] occ]
                                  [id [(+ ax (* 230 (apply min (map first os))))
                                       (+ ay (* 160 (- (/ (reduce + (map second os)) (count os)) (/ (dec n) 2))))]])))
               :grid (grid ids ax ay)
               ;; rings side by side in rows, biggest first (the server's order): each
               ;; its topics round a circle sized to their count, from the top, clockwise;
               ;; the scene's first topic (the first ring's top) stays where it stands
               :cycles (let [gap 150
                             rad (fn [n] (if (= 1 n) 0 (max 110 (/ (* n slot) (* 2 js/Math.PI)))))
                             r0 (rad (count (first cycles)))
                             x0 (- ax r0) width (max 1800 (* 2 r0))]
                         (loop [cs cycles left x0 top ay row-h 0 at {}]
                           (if-let [c (first cs)]
                             (let [n (count c) r (rad n) d (* 2 r)
                                   [left top row-h] (if (and (> left x0) (> (+ left d) (+ x0 width))) [x0 (+ top row-h gap) 0] [left top row-h])
                                   cx (+ left r) cy (+ top r)]
                               (recur (rest cs) (+ left d gap) top (max row-h d)
                                      (into at (map-indexed (fn [i id] (let [a (+ (- (/ js/Math.PI 2)) (/ (* 2 js/Math.PI i) n))]
                                                                         [id [(+ cx (* r (js/Math.cos a))) (+ cy (* r (js/Math.sin a)))]]))
                                                            c))))
                             at)))
               (into {} (keep (fn [id] (when-let [{:keys [x y]} (kept-at id)] [id [x y]]))) ids))
          rest (remove at ids)
          at (if (seq rest)
               (let [ys (map second (vals at)) xs (map first (vals at))]
                 (merge at (grid rest (if (seq xs) (apply min xs) ax) (if (seq ys) (+ 180 (apply max ys)) ay))))
               at)]
      {:at at :reach (apply max 300 (map (fn [[x y]] (js/Math.hypot (- x ax) (- y ay))) (vals at)))})))

;; the note «showing n of m topics near …» says once what the map shows, then
;; gets out of the way (Denis 2026-12-02: «it's permanent»): it comes when the
;; map is centred somewhere new, goes after a few seconds, or at once with ×
(defonce ^:private hood-note-gone (r/atom nil))   ; the centre whose note went
(defonce ^:private hood-note-timer (atom nil))    ; [centre timeout]

(defn- hood-note [centre n m title]
  (when (not= centre @hood-note-gone)
    (when (not= centre (first @hood-note-timer))
      (some-> (second @hood-note-timer) js/clearTimeout)
      (reset! hood-note-timer [centre (js/setTimeout #(reset! hood-note-gone centre) 6000)]))
    [:div.hood-note
     (i18n/tk (fold/graph-kind (store/kg)) :ui/hood-note {"{n}" n "{m}" m "{title}" title})
     [:button.hood-note-x {:title (t :ui/close) :aria-label (t :ui/close)
                           :on-pointer-down #(.stopPropagation %)
                           :on-click #(reset! hood-note-gone centre)}
      [icons/icon :close]]]))

;; --- GALAXIES: a big graph's map has three levels (wiki/Big-Graphs.md §
;; Galaxies; Denis 2026-12-02: «like galaxies»): the UNIVERSE (every galaxy —
;; a group of densely linked topics the server found — as a disc), a GALAXY
;; (its main stars and where it links out to) and the STAR SYSTEM (`hood`).
;; Zooming out past a level's bound goes up, zooming in on a disc or a star
;; (or tapping it) goes down; the breadcrumb names the three; Escape is back
;; to the star system. Each level forms around what was on screen (`level-at`)
;; — the view itself never jumps. Asked of the server only when shown
;; (`sync/galaxies`, `sync/galaxy`, kept per head).

(defn- show-level!
  "Show level `lv` ([:galaxy {:hub id}] or [:universe]) formed around world
   point `at` — `anchor` (a topic or a galaxy id) standing there — and
   sized to the view as it is."
  [lv anchor at]
  (when-not @level
    (reset! system-vb (or (when (< (- (js/performance.now) (:t @gesture)) 1500) (:vb @gesture)) @vb)))
  (let [{:keys [cx cy w h]} @vb]
    ;; :px — the map's width on screen, so a picture's names stay readable on a phone
    (reset! level-at {:anchor anchor :at (or at [cx cy]) :fit [w h] :px (some-> (js/document.querySelector "svg.graph") .-clientWidth)})
    (reset! push 0)
    (reset! level lv)))

(defn- here-at
  "The star system's centre and its spot: [centre [x y]]."
  [kg]
  (let [{:keys [centre]} (hood kg) p (pos centre)]
    [centre (if p [(:x p) (:y p)] (:centre @hood-marks))]))

(defn- level-up!
  "One level up: a star system → its galaxy (its centre stays where it
   stands), a galaxy → the universe (its disc where the galaxy was)."
  []
  (let [kg (store/kg)]
    ;; a scene has no levels: it is what it shows (Home has them)
    (when (and (big? kg) (not (scene/on?)))
      (case (first @level)
        nil (let [[c at] (here-at kg)] (show-level! [:galaxy {:hub c}] c at))
        :galaxy (let [id (:galaxy @drawn-at)] (show-level! [:universe] id (get @drawn-at id)))
        nil))))

(defn- to-universe! [kg]
  (case (first @level)
    :galaxy (level-up!)
    nil (let [[c at] (here-at kg)] (show-level! [:universe] c at))
    nil))

(defn- to-system!
  "Back to the star system, as it was left — before the zoom that went up
   (Escape, the breadcrumb, Back: `restore-map!`)."
  []
  (when @level
    (some->> @system-vb (reset! vb))
    (reset! level nil)))

(defn- open-system!
  "Star `id`'s star system, formed around the spot `at` it stands on in its
   galaxy (`hood-anchor`, `build-hood!`)."
  [id at]
  (reset! hood-anchor [id at])
  (swap! sim-state assoc :sig nil)
  (reset! level nil)
  (reset! graph-sel id))

(defn- open-hit!
  "A galaxy (`data-hit` g) or a star (s) tapped, zoomed into or chosen with
   Enter: its galaxy or its star system, formed where it stands (`data-x`,
   `data-y`, world units)."
  [^js el]
  (let [d (.-dataset el) id (.-id d) at [(js/Number (.-x d)) (js/Number (.-y d))]]
    (case (.-hit d)
      "g" (show-level! [:galaxy {:hub id}] id at)
      "s" (do (sync/here! @store/current id (:galaxy @drawn-at)) (open-system! id at))
      nil)))

;; a level reached, then a topic chosen (a hub in the list, the palette, an address): its star system
(defonce ^:private level-watch
  (do (add-watch graph-sel ::level (fn [_ _ o n] (when (and n (not= o n)) (to-system!))))
      (add-watch route ::level (fn [_ _ o n] (when (and (= :concept (:view n)) (not= (:id o) (:id n))) (to-system!))))
      true))

;; a scene (wiki/Views.md) has no levels: one put on screen from a galaxy (the
;; palette) leaves it. And an open saved view is its address, #/v/<id>, while
;; it is what the scene is; a step taken from it (a draft now) or Home leaves it
(defonce ^:private scene-watch
  (add-watch scene/state ::map
             (fn [_ _ o {:keys [recipe saved] :as n}]
               (when (seq recipe) (to-system!))
               ;; (nothing changed — a boot's reset — leaves a #/v/ link to be read)
               (when (not= o n)
               (let [h js/location.hash
                     addr (when (and saved (= recipe (:recipe saved))) (str "#/v/" (js/encodeURIComponent (:id saved))))]
                 (cond
                   (and addr (not= h addr) (= :map (:view @route))) (.replaceState js/history js/history.state "" addr)
                   ;; left for the map of the entry's graph (a switch resets the scene: not the new one's)
                   (and (str/starts-with? h "#/v/") (not= h addr))
                   (.replaceState js/history js/history.state "" (with-graph "#/" (or (:g (entry-of-state)) @store/current)))))))))

;; --- the map's HISTORY (2026-12-04 review: Back after universe → galaxy → a
;; neighbour galaxy → a star system left for #/graphs): every level, star
;; system centre and scene step is an entry of the browser's history — the
;; same address, the place in its state ({:map "<edn>"}) — so Back, Forward and
;; Alt+←/→ walk the map's places. An entry made by an address (#/c/…) is
;; annotated with the place it shows (replaceState), never pushed twice. An
;; entry is its graph's: Back onto another graph's opens that graph, and no
;; entry is ever written with another graph's place (2026-12-07).

(defn- map-entry
  "Where the map is: the graph, the level, a big graph's star system's centre,
   the scene's recipe, the selection."
  []
  (let [kg (store/kg)]
    {:g @store/current :lv @level :c (when (big? kg) (:centre (hood kg))) :rc (scene/recipe) :sel @graph-sel}))

(defonce ^:private entry-read (atom [nil nil]))   ; [history.state its entry]
(defonce ^:private restored-at (atom 0))          ; when Back or Forward last restored a place
;; an entry Back / Forward reached, waiting for its graph to open ({:g :lv :c
;; :rc :sel :switching}): the map writes no history meanwhile
(defonce ^:private pending (atom nil))

(defn- entry-of-state []
  (let [st js/history.state [k v] @entry-read]
    (if (identical? k st)
      v
      (let [v (some-> st .-map reader/read-string)] (reset! entry-read [st v]) v))))

(defn- map-address?
  "Is `h` an address the map is on screen at? (#/graphs, #/settings, the
   ontology page … are not — their entries never carry a place: a deep link
   to one of them is rewritten to its plain route as it is read.) The map's
   own: `#/`, `#/c/…`, `#/v/…`, `#/g/<urn>`, `#/g/<urn>/c/…`."
  [h]
  (or (contains? #{"" "#" "#/"} h) (str/starts-with? h "#/c/") (str/starts-with? h "#/v/")
      (some? (re-find #"^#/g/[^/]+/?(/c/.*)?$" h))))

(defn- apply-entry!
  "Entry `e`'s place on the open graph: its scene — walked on the draft's own
   back / forward when it is there (a saved view stays one), else put on
   directly (a #/v/ entry by its view, `v`: the address as Back reached it —
   a graph switch's scene reset rewrites it) — its selection (a small
   graph's), its centre, its level."
  [{:keys [lv c rc sel v]}]
  (reset! restored-at (js/Date.now))
  (when (not= rc (scene/recipe))
    (let [{:keys [back fwd]} @scene/state]
      ;; Home first: an empty stack's (peek) is nil too — it walked onto nothing
      (cond (nil? rc) (scene/home!)
            (= rc (not-empty (:recipe (peek back)))) (scene/back!)
            (= rc (not-empty (:recipe (peek fwd)))) (scene/forward!)
            v (scene/open-saved! (js/decodeURIComponent v))
            :else (scene/draft! rc))))
  (let [kg (store/kg)]
    ;; a big graph's selection is its centre (graph-sel builds the star system)
    (when-not (big? kg) (reset! graph-sel sel))
    (when (and c (big? kg) (not= c (:centre (hood kg)))) (centre-on! c))
    (when (not= lv @level)
      (case (first lv)
        nil (to-system!)
        :galaxy (let [h (:hub (second lv))] (show-level! lv h (get @drawn-at h)))
        :universe (if-let [gx (:galaxy @drawn-at)]
                    (show-level! lv gx (get @drawn-at gx))
                    (let [[c at] (here-at kg)] (show-level! lv c at)))
        nil))))

(declare listed-row graph-name demo-title)

(defn- open-entry-graph!
  "Open graph `g` for an entry Back / Forward reached, as the Graphs view
   opens one: this device's, else brought from the server (a demo as its
   read-only original). A promise of the id opened, nil when it could not be
   (a graph gone — the banner says so)."
  [g]
  (if (store/graph-on-device? g)
    (p/resolved (when (store/switch-graph! g) g))
    (sync/open-server-graph! (assoc (listed-row g) :id g :title (graph-name g)))))

(defn- settle-pending!
  "An entry waiting for its graph: applied once that graph is open and here;
   dropped when another graph was opened meanwhile."
  [{:keys [g switching] :as p}]
  (cond (and (= g @store/current) (not (store/loading?))) (do (reset! pending nil) (apply-entry! p))
        (and (not= g @store/current) (not switching)) (reset! pending nil)))

(defn- remember!
  "The place on screen into the history: a new entry when it moved (or the
   entry is another graph's — never written over), the entry it is on
   annotated when that has none, only its selection changed, or a restore is
   settling. Nothing while a restore or a graph is on its way (`pending`,
   loading — a push then would drop every Forward entry), nor on an address
   the map is not the screen of."
  []
  (if-let [p @pending]
    (settle-pending! p)
    (when (and (#{:map :concept} (:view @route)) (map-address? js/location.hash) (not (store/loading?))
               ;; a #/v/ address is its view's once that view is on screen — not
               ;; while it is being opened (the address read before the view is)
               (let [v (second (re-find #"^#/v/(.+)$" js/location.hash))]
                 (or (nil? v) (= (js/decodeURIComponent v) (:id (:saved @scene/state))))))
      (let [e (map-entry) was (entry-of-state)
            ;; the address names the entry's graph: another's (the graph switched
            ;; without an address — the assistant, another tab) becomes this one's map
            m (with-graph "#/" (:g e))
            h (with-graph js/location.hash (:g e))
            other (when (and (str/starts-with? h "#/g/") (not= h m) (not (str/starts-with? h (str m "/"))))
                    (some-> (re-find #"^#/g/([^/]+)" h) second decoded))
            h (if other m h)]
        ;; another graph's address on an entry not its: a link a render landed
        ;; before the hashchange of — read-route!'s to open, never written over
        (when (and (not= e was) (or (nil? other) (= other (:g was))))
          (let [st #js {:map (pr-str e)}]
            (if (and (or (nil? was) (= (dissoc e :sel) (dissoc was :sel)) (< (- (js/Date.now) @restored-at) 1500))
                     (= (:g was (:g e)) (:g e)))
              (.replaceState js/history st "" (href-of h))
              (.pushState js/history st "" (href-of h)))))))))

(defn- restore-map!
  "Back or Forward onto a map entry: its graph opened when another is open
   (`open-entry-graph!`; one gone → the Graphs view), then its place
   (`apply-entry!`) once that graph is here."
  [^js ev]
  (when-let [{:keys [g] :as e} (some-> ev .-state .-map reader/read-string)]
    (reset! popped js/location.href)
    (let [e (assoc e :v (second (re-find #"^#/v/(.+)$" js/location.hash)))]
      (if (and (= g @store/current) (not (store/loading?)))
        (do (reset! pending nil) (apply-entry! e))
        (let [mine (assoc e :switching (not= g @store/current))]
          (reset! pending mine)
          (when (:switching mine)
            (p/then (open-entry-graph! g)
                    (fn [id]
                      (when (identical? @pending mine)
                        (if id
                          (reset! pending (assoc mine :g id :switching false))
                          (do (reset! pending nil) (.replace js/location "#/graphs"))))))))))))

(defonce ^:private history-watch (do (js/window.addEventListener "popstate" restore-map!) true))

(defn- hit
  "What a tap, a zoom or Enter opens (`open-hit!`)."
  [kind id [x y] label]
  {:data-hit kind :data-id id :data-x x :data-y y :tab-index 0 :role "button" :aria-label label
   :on-key-down #(when (= "Enter" (.-key %)) (open-hit! (.-currentTarget %)))})

(defn- short-title [s n] (let [s (str s)] (if (> (count s) n) (str (subs s 0 (dec n)) "…") s)))

(defn- run-layout!
  "Run a force layout of `nodes` (#js, with `.id`) to its end at once and
   read {id [x y]}. Deterministic: d3's own seeded random, the given order."
  [^js sim nodes]
  (.tick (.stop sim) 300)
  (into {} (map (fn [^js n] [(.-id n) [(.-x n) (.-y n)]])) nodes))

(defonce ^:private universe-memo (atom nil))

(def ^:private disc-gap 30)   ; universe units kept clear between two discs
(def ^:private named-n 15)    ; the biggest galaxies whose names always have room

(defn- disc-r
  "A galaxy's disc: ∝ √topics, within [24 100] — one giant does not swallow
   the picture, a small one is still a target."
  [size]
  (-> (* 7 (js/Math.sqrt size)) (max 24) (min 100)))

(defonce ^:private measure (delay (.getContext (js/document.createElement "canvas") "2d")))

(defn- text-w
  "How wide `s` is set at font size `fs` in the map's font (a label's box)."
  [s fs]
  (let [^js c @measure]
    (set! (.-font c) "100px system-ui, sans-serif")
    (* 1.05 fs 0.01 (.-width (.measureText c s)))))

(defn- unoverlap
  "Discs `at` ({id [x y]}) pushed apart pair by pair until each pair stands
   clear: `e` (an id's room: its disc, or its disc and its name) of one
   plus the other's disc `r` plus `gap` — or 400 rounds; `pin` stays put.
   In the given order: deterministic."
  [ids at r e gap & [pin]]
  (let [n (count ids)
        ids (vec ids)
        xs (into-array (map #(first (at %)) ids)) ys (into-array (map #(second (at %)) ids))
        rs (into-array (map r ids)) es (into-array (map e ids))]
    (loop [round 0]
      (let [moved (volatile! false)]
        (dotimes [i n]
          (loop [j (inc i)]
            (when (< j n)
              (let [dx (- (aget xs j) (aget xs i)) dy (- (aget ys j) (aget ys i))
                    d (js/Math.hypot dx dy)
                    need (+ gap (max (+ (aget es i) (aget rs j)) (+ (aget rs i) (aget es j))
                                     ;; two names: their rooms apart
                                     (if (and (> (aget es i) (aget rs i)) (> (aget es j) (aget rs j))) (+ (aget es i) (aget es j)) 0)))]
                (when (< d need)
                  (vreset! moved true)
                  ;; two on one spot: apart along a direction of their own
                  ;; `pin` (a disc being dragged) stays: the other goes the whole way
                  (let [[ux uy] (if (< d 1e-6) [(js/Math.cos (+ i j)) (js/Math.sin (+ i j))] [(/ dx d) (/ dy d)])
                        full (+ (- need d) 0.5)
                        pi (if (= pin (nth ids i)) 0 (if (= pin (nth ids j)) full (/ full 2)))
                        pj (- full pi)]
                    (aset xs i (- (aget xs i) (* ux pi))) (aset ys i (- (aget ys i) (* uy pi)))
                    (aset xs j (+ (aget xs j) (* ux pj))) (aset ys j (+ (aget ys j) (* uy pj))))))
              (recur (inc j)))))
        (when (and @moved (< round 400)) (recur (inc round)))))
    (into {} (map-indexed (fn [i id] [id [(aget xs i) (aget ys i)]])) ids)))

(defn- universe-layout
  "Where each galaxy of `uni` stands, in the universe picture's own units:
   {:at {id [x y]} :r {id r} :fs :extent :named #{id} :strong #{#{a b}}} —
   discs sized by topics (`disc-r`), pulled together by their bridges, then
   pushed apart until none overlaps (`unoverlap`). The `named-n` biggest
   and the one the star system is in (`named`) keep room for their name
   round the disc, at the font size `fs` fixed before the layout from the
   discs' area; `strong`, the bridges drawn in full: each galaxy's 2
   thickest, and any half as thick as the thickest. Once per answer."
  [uni]
  (let [gs (get uni "galaxies") bridges (get uni "bridges") here (get uni "here")
        [k v] @universe-memo]
    (if (identical? k gs)
      v
      (let [ids (map #(get % "id") gs)
            r (into {} (map (fn [g] [(get g "id") (disc-r (get g "size"))])) gs)
            fs (/ (js/Math.sqrt (/ (reduce + (map #(let [x (+ % disc-gap)] (* x x)) (vals r))) 0.5)) 24)
            named (into #{} (comp (map #(get % "id")) (filter #(or (= here %) (contains? (set (map (fn [g] (get g "id")) (take named-n (sort-by (fn [g] (- (get g "size"))) gs)))) %)))) gs)
            ;; a name's room: a circle round the disc holding its name below (and «you are here» above)
            e (into {} (map (fn [g] (let [id (get g "id") rr (r id)]
                                      [id (if (named id)
                                            (max (+ rr (* 1.6 fs)) (js/Math.hypot (+ (/ (text-w (short-title (get g "name") 26) fs) 2) (* 0.2 fs)) (+ rr (* 1.5 fs))))
                                            rr)])))
                    gs)
            nodes (clj->js (map (fn [id] {:id id}) ids))
            top (apply max 1 (map #(nth % 2) bridges))
            links (clj->js (for [[a b n] bridges :when (and (r a) (r b))] {:source a :target b :w (/ n top)}))
            at (run-layout! (-> (d3f/forceSimulation nodes 2)
                                (.force "link" (-> (d3f/forceLink links) (.id #(.-id ^js %))
                                                   (.distance (fn [^js l] (+ (e (.. l -source -id)) (e (.. l -target -id)) disc-gap 30)))
                                                   (.strength (fn [^js l] (* 0.6 (.-w l))))))
                                (.force "charge" (-> (d3f/forceManyBody) (.strength (fn [^js n] (* -8 (e (.-id n)))))))
                                (.force "collide" (-> (d3f/forceCollide (fn [^js n] (+ (e (.-id n)) (/ disc-gap 2)))) (.iterations 4)))
                                (.force "x" (-> (d3f/forceX 0) (.strength 0.05)))
                                (.force "y" (-> (d3f/forceY 0) (.strength 0.05))))
                            nodes)
            at (unoverlap ids at r e disc-gap)
            ;; centred on the discs' middle, so the extent is the picture's own
            [mx my] (let [ps (vals at) n (max 1 (count ps))] [(/ (reduce + (map first ps)) n) (/ (reduce + (map second ps)) n)])
            at (into {} (map (fn [[id [x y]]] [id [(- x mx) (- y my)]])) at)
            by (group-by first (mapcat (fn [[a b n]] [[a #{a b} n] [b #{a b} n]]) bridges))
            strong (into (set (for [[a b n] bridges :when (>= n (* 0.5 top))] #{a b}))
                         (mapcat (fn [[_ es]] (map second (take 2 (sort-by #(- (nth % 2)) es))))) by)
            v {:at at :r r :e e :fs fs :named named :strong strong
               :extent (apply max 100 (for [[id [x y]] at] (+ (js/Math.hypot x y) (e id))))}]
        (reset! universe-memo [gs v])
        v))))

(defonce ^:private galaxy-memo (atom nil))

(defn- galaxy-layout
  "A galaxy's main stars (`d`'s hubs) in its picture's own units, star
   `mid` in the middle — the one it formed around (the star system's
   centre, so the galaxy opens all round where it was) when it is one of
   them, else the top hub — the links among them pulling: {:at :r :extent}.
   Once per answer and middle."
  [d mid]
  (let [[k m v] @galaxy-memo]
    (if (and (identical? k d) (= m mid))
      v
      (let [hubs (get d "hubs") top (if (some #(= mid (first %)) hubs) mid (ffirst hubs))
            r (into {} (map (fn [[id _ deg]] [id (min 60 (+ 8 (* 4 (js/Math.sqrt deg))))])) hubs)
            nodes (clj->js (map (fn [[id]] (cond-> {:id id} (= id top) (assoc :fx 0 :fy 0))) hubs))
            links (clj->js (for [[a b] (get d "links") :when (and (r a) (r b))] {:source a :target b}))
            at (run-layout! (-> (d3f/forceSimulation nodes 2)
                                ;; spread so the knot opens: room between stars for a name (2026-12-03)
                                (.force "link" (-> (d3f/forceLink links) (.id #(.-id ^js %)) (.distance 170)))
                                (.force "charge" (-> (d3f/forceManyBody) (.strength -320)))
                                (.force "collide" (-> (d3f/forceCollide (fn [^js n] (+ 55 (r (.-id n))))) (.iterations 3)))
                                (.force "x" (-> (d3f/forceX 0) (.strength 0.06)))
                                (.force "y" (-> (d3f/forceY 0) (.strength 0.06))))
                            nodes)
            v {:at at :r r :extent (apply max 200 (for [[id [x y]] at] (+ (js/Math.hypot x y) (r id))))}]
        (reset! galaxy-memo [d mid v])
        v))))

(defn- placed
  "Where a level's picture of `extent` (its own units, `[ax ay]` the spot
   of its anchor in them) stands in the world: [ox oy s] — the anchor at
   `level-at`'s point, the whole about 90% of the view it opened in."
  [extent [ax ay]]
  (let [{[lx ly] :at [fw fh] :fit} @level-at
        s (/ (* 0.45 (min fw fh)) extent)]
    [(- lx (* s ax)) (- ly (* s ay)) s]))

(defonce ^:private framed (atom nil))   ; the `level-at` whose galaxy or universe the view was fitted to

(defn- place-labels
  "Where each of `items` ([id x y r name in? must?], in the order they claim room)
   has its name: {id [:in] | [:out x y anchor]} — inside its disc when `in?`
   and it fits there, else beside it (below, above, right, left: the first
   then the four corners: the first spot clear of every disc of `discs`
   ([[x y r]]) and of the boxes taken,
   `boxes` first); past `most` names, or where no spot is clear, none (it
   shows on hover and focus) — unless `must?`: then clear of the names only. Font size `fs`, the picture's units."
  [items discs boxes fs most]
  (let [hits-disc? (fn [[x0 y0 x1 y1]]
                     (some (fn [[x y rr]] (let [dx (- x (max x0 (min x x1))) dy (- y (max y0 (min y y1)))]
                                            (< (+ (* dx dx) (* dy dy)) (* rr rr))))
                           discs))
        ;; names keep a GAP between them (a fifth of a line): the box is an estimate of
        ;; what the browser draws, and two names placed edge to edge touched by a
        ;; fraction of a pixel once drawn (2026-12-19, universe-check)
        g (* 0.2 fs)
        meets? (fn [[a0 b0 a1 b1] [c0 d0 c1 d1]] (and (< a0 (+ c1 g)) (< c0 (+ a1 g)) (< b0 (+ d1 g)) (< d0 (+ b1 g))))
        h (* 1.4 fs)]   ; a line's box as the browser measures it
    (loop [[[id x y rr nm in? must?] & more :as all] items boxes (vec boxes) out {}]
      (if (or (empty? all) (>= (count out) most))
        out
        (let [w (text-w nm fs)]
          (if (and in? (<= w (* 1.7 rr)) (>= rr (* 1.4 fs)))
            (recur more boxes (assoc out id [:in]))
            (let [d (+ (* 0.7 rr) (* 0.2 fs))
                  spots [[x (+ y rr (* 0.8 fs)) "middle"] [x (- y rr (* 0.8 fs)) "middle"]
                         [(+ x rr (* 0.4 fs)) y "start"] [(- x rr (* 0.4 fs)) y "end"]
                         [(+ x d) (+ y d (* 0.5 fs)) "start"] [(- x d) (+ y d (* 0.5 fs)) "end"]
                         [(+ x d) (- y d (* 0.5 fs)) "start"] [(- x d) (- y d (* 0.5 fs)) "end"]]
                  box (fn [[sx sy anchor]] (let [x0 (case anchor "start" sx "end" (- sx w) (- sx (/ w 2)))]
                                             [x0 (- sy (/ h 2)) (+ x0 w) (+ sy (/ h 2))]))
                  ok (first (filter (fn [sp] (let [b (box sp)] (and (not (hits-disc? b)) (not-any? #(meets? b %) boxes)))) spots))]
              (if-let [ok (or ok
                              ;; a name that must show (`must?`): clear of the names at least
                              (when must? (or (first (filter #(not-any? (partial meets? (box %)) boxes) spots)) (first spots))))]
                (recur more (conj boxes (box ok)) (assoc out id (into [:out] ok)))
                (recur more boxes out)))))))))

(def ^:private star-names 12)   ; a galaxy's most linked stars, always named; the rest on hover and focus

(defn- galaxy-picture
  "One galaxy (`d`, `sync/galaxy`): its main stars sized by their links
   inside a faint rim, the `star-names` most linked named (and the star
   system's centre, marked), the rest on hover and focus — names clear of
   each other and of the stars (`place-labels`); the links among them faint,
   the strongest few drawn stronger; round the rim each of its 12 most linked
   neighbouring galaxies as a small disc — where the universe (`uni`) has it,
   kept apart by `pack-angles`, sized by its topics (`disc-r`), named by its
   top hub — on a band from the rim as thick as √links, the count on it. A
   tap on a disc opens that galaxy where it stood; a star or a disc may be
   dragged. Entering it, the view fits it, the anchor staying where it
   stands on screen. A scene's `galaxy {hub border}` (wiki/Views.md) draws
   this picture plus `d`'s members and border (asked with a limit:
   `sync/galaxy`)."
  [d uni centre]
  (let [{laid :at :keys [r extent]} (galaxy-layout d (:anchor @level-at))
        gal (get d "id")
        u (when uni (universe-layout uni))
        sizes (into {} (map (juxt #(get % "id") #(get % "size"))) (get uni "galaxies"))
        kind (fold/graph-kind (store/kg))
        names (merge (into {} (map (juxt #(get % "galaxy") #(get % "name"))) (get d "border"))
                     (into {} (map (juxt #(get % "id") #(get % "name"))) (get uni "galaxies")))
        ;; ponytail: the 12 most linked neighbours get a disc; «+N» if a real graph needs more
        nb (take 12 (sort-by (comp - val) (get d "bridges")))
        top-nb (apply max 1 (map val nb))
        [ux uy] (get-in u [:at gal] [0 0])
        wish (sort-by first (map-indexed (fn [i [g n]] [(if-let [[x y] (get-in u [:at g])]
                                                          (js/Math.atan2 (- y uy) (- x ux))
                                                          (* 2 js/Math.PI (/ i (max 1 (count nb)))))
                                                        g n])
                                         nb))
        e (+ extent 30)                       ; the rim
        fs (/ e 20)
        ;; a neighbour's disc: the universe's (`disc-r`), scaled to this picture's names,
        ;; never under ~14 px on screen (a phone: still a target) — the picture spans
        ;; about 1.45 e of the 45% of the view it opened in
        least (let [{[fw fh] :fit px :px} @level-at]
                (/ (* 14 1.45 e) (* 0.45 (min fw fh) (/ (or px fw) (max 1 fw)))))
        nr (into {} (map (fn [[g]] [g (max least (* fs (/ (disc-r (get sizes g 0)) 50)))])) nb)
        big (apply max 0 (vals nr))
        ring (+ e (* 3 fs) big)               ; where the neighbours' discs stand
        angles (when (seq wish) (pack-angles (mapv first wish) (max 0.3 (/ (* 2 (+ big (* 2 fs))) ring))))
        laid (into laid (map-indexed (fn [i [_ g]] (let [a (nth angles i)] [g [(* ring (js/Math.cos a)) (* ring (js/Math.sin a))]]))) wish)
        r (merge r nr)
        ;; placed by the layout's spots: a drag does not move the picture
        [ox oy s] (placed (+ ring big (* 4 fs)) (get laid (:anchor @level-at) [0 0]))
        ;; the stars and discs dragged this visit where they were dropped (`level-moved`)
        at (merge laid @level-moved)
        world (fn [[x y]] [(+ ox (* s x)) (+ oy (* s y))])
        ;; the names' size: `fs`, but never under 12 px as the view now stands —
        ;; zoomed out, fewer names find room
        lfs-at (fn [w] (let [{[fw] :fit px :px} @level-at] (max fs (/ (* 12 w) (* s (or px fw))))))
        ;; entering it, the view fits the picture, the anchor where it is on screen
        ;; (before the names are sized by the view)
        _ (when (and (seq at) (not (identical? @framed @level-at)))
            (reset! framed @level-at)
            ;; twice: a neighbour's name below or above its disc, as wide as the first fit sets it
            (let [box (fn [[x y] w h] [(world [(- x w) (- y h)]) (world [(+ x w) (+ y h)])])
                  pts (into (vec (concat (box [0 0] e e) (mapcat (fn [[id p]] (box p (+ (r id) (* 2 fs)) (+ (r id) (* 2 fs)))) at))))
                  fit #(reset! vb (frame-around (:at @level-at) % (* s fs)))
                  lf (do (fit pts) (lfs-at (:w @vb)))]
              (fit (into pts (mapcat (fn [[_ g]] (box (at g) (max (nr g) (/ (text-w (short-title (or (get names g) "") 24) lf) 2)) (+ (nr g) (* 1.6 lf)))) wish)))))
        lfs (lfs-at (:w @vb))
        hubs (get d "hubs")
        named (set (cons centre (map first (take star-names (sort-by #(- (nth % 2)) hubs)))))
        ;; a band from the rim toward its disc, the count half-way
        bands (for [[_ g n] wish :let [[x y] (at g) dd (max 1 (js/Math.hypot x y)) ux (/ x dd) uy (/ y dd)
                                       a (min e (- dd (nr g))) b (- dd (nr g)) m (/ (+ a b) 2)]]
                {:g g :n n :x1 (* ux a) :y1 (* uy a) :x2 (* ux b) :y2 (* uy b) :mx (* ux m) :my (* uy m)})
        cfs (* 0.9 lfs)
        count-boxes (for [{:keys [n mx my]} bands :let [w (text-w (str n) cfs) h (* 1.4 cfs)]]
                      [(- mx (/ w 2)) (- my (/ h 2)) (+ mx (/ w 2)) (+ my (/ h 2))])
        labels (place-labels (concat (for [[id title] hubs :when (= id centre) :let [[x y] (at id)]] [id x y (r id) (short-title title 24) false true])
                                     (for [[_ g] wish :let [[x y] (at g)]] [g x y (nr g) (short-title (or (get names g) (t :ui/level-galaxy)) 24) true])
                                     (for [[id title] hubs :when (and (named id) (not= id centre)) :let [[x y] (at id)]] [id x y (r id) (short-title title 24) false]))
                             (map (fn [[id p]] (conj p (r id))) at)
                             count-boxes lfs 40)
        ;; the strongest links among the stars drawn stronger: by count, then by how linked their ends are
        deg (into {} (map (juxt first #(nth % 2))) hubs)
        strong (set (map (fn [[a b]] #{a b}) (take 8 (sort-by (fn [[a b n]] [(- n) (- (+ (deg a 0) (deg b 0)))]) (get d "links")))))]
    (reset! drawn-at (into {:galaxy gal gal [ox oy]} (map (fn [[_ g]] [g (world (at g))])) wish))
    (reset! level-shown {:at at :r r :e r :gap 30 :s s})
    [:g.level.gx-galaxy {:transform (str "translate(" ox "," oy ") scale(" s ")") :style {:font-size lfs}}
     [:circle.gx-rim {:r e}]
     (for [[a b n] (get d "links") :let [[x1 y1] (at a) [x2 y2] (at b)] :when (and x1 x2)]
       ^{:key (str a " " b)} [:line.gx-link {:class (when (strong #{a b}) "strong") :x1 x1 :y1 y1 :x2 x2 :y2 y2
                                             :stroke-width (if (strong #{a b}) (+ 1.5 (js/Math.log n)) 1)}])
     (for [{:keys [g n x1 y1 x2 y2 mx my]} bands]
       ^{:key (str "b" g)}
       [:g.gx-band
        [:line.gx-bridge-line {:x1 x1 :y1 y1 :x2 x2 :y2 y2 :stroke-width (+ 1 (* 5 (js/Math.sqrt (/ n top-nb))))}]
        [:text.gx-count {:x mx :y my :style {:font-size cfs}} n]])
     (for [[_ g n] wish :let [[x y] (at g) rr (nr g) nm (or (get names g) (t :ui/level-galaxy))
                              [where lx ly anchor] (get labels g)]]
       ^{:key g}
       [:g.gx-disc.gx-nb (merge (hit "g" g (world [x y]) (t :ui/galaxy-neighbour {"{name}" nm "{n}" n}))
                                {:transform (str "translate(" x "," y ")")})
        [:circle {:r rr}]
        (case where
          :in [:text.gx-name (short-title nm 24)]
          :out [:text.gx-name {:x (- lx x) :y (- ly y) :style {:text-anchor anchor}} (short-title nm 24)]
          [:text.gx-name.gx-hover {:y (+ rr (* 0.8 lfs))} (short-title nm 24)])
        [:title (if-let [size (sizes g)] (str nm " · " (i18n/tk kind :ui/galaxy-size {"{n}" size})) nm)]])
     (for [[id title deg] hubs :let [[x y] (at id) rr (r id) [where lx ly anchor] (get labels id)]]
       ^{:key id}
       [:g.gx-star (merge (hit "s" id (world [x y]) title)
                          {:class (when (= id centre) "here") :transform (str "translate(" x "," y ")")})
        [:circle {:r rr}]
        (if (= where :out)
          [:text.gx-name {:x (- lx x) :y (- ly y) :style {:text-anchor anchor}} (short-title title 24)]
          [:text.gx-name.gx-hover {:y (+ rr (* 0.8 lfs))} (short-title title 24)])
        [:title (str title " · " deg)]])]))

(defn- universe-labels
  "Where each galaxy's name goes (`place-labels`): the one the star system is
   in first, then by size — so the `named` ones of `universe-layout` find the
   room kept for them; «you are here» above its disc kept clear too."
  [gs at r fs here]
  (let [h (* 1.4 fs)
        here-box (when-let [[x y] (at here)]
                   (let [w (text-w (t :ui/level-here) fs) yy (- y (r here) (* 0.7 fs))]
                     [(- x (/ w 2)) (- yy (/ h 2)) (+ x (/ w 2)) (+ yy (/ h 2))]))
        order (sort-by (fn [g] [(if (= here (get g "id")) 0 1) (- (get g "size"))]) gs)]
    (place-labels (map (fn [g] (let [id (get g "id") [x y] (at id)] [id x y (r id) (short-title (get g "name") 26) true])) order)
                  (mapv (fn [g] (let [id (get g "id") [x y] (at id)] [x y (r id)])) gs)
                  (if here-box [here-box] []) fs 40)))

(defn- universe-picture
  "Every galaxy (`uni`, `sync/galaxies`) as a disc sized by its topics, none
   over another (`universe-layout`), named where a name fits clear of the
   rest (`universe-labels`; the others on hover and focus), the bridges
   between them as lines as thick as they are many — the strongest drawn
   in full, the rest faint (the 400 thickest). Entering it, the view widens
   until the whole universe is in it, the galaxy it came from staying where
   it stands on screen."
  [uni]
  (let [gs (get uni "galaxies")
        kind (fold/graph-kind (store/kg))
        {:keys [at r e fs extent strong]} (universe-layout uni)
        here (get uni "here")
        ;; placed by the layout's spots: a drag does not move the picture
        [ox oy s] (placed (+ extent (* 2 fs)) (or (get at (:anchor @level-at)) (get at here) [0 0]))
        ;; the discs dragged this visit where they were dropped (`level-moved`)
        at (merge at @level-moved)
        world (fn [[x y]] [(+ ox (* s x)) (+ oy (* s y))])
        bridges (take 400 (sort-by #(- (nth % 2)) (get uni "bridges")))
        top (apply max 1 (map #(nth % 2) bridges))
        labels (universe-labels gs at r fs here)]
    (reset! drawn-at (into {} (map (fn [[id p]] [id (world p)])) at))
    (reset! level-shown {:at at :r r :e e :gap disc-gap :s s})
    (when (and (seq at) (not (identical? @framed @level-at)))
      (reset! framed @level-at)
      (let [pts (mapcat (fn [[id [x y]]] (let [rr (+ (r id) (* 2 fs))] [(world [(- x rr) (- y rr)]) (world [(+ x rr) (+ y rr)])])) at)]
        (when-not (in-view? pts)
          (reset! vb (frame-around (:at @level-at) pts 20)))))
    [:g.level.gx-universe {:transform (str "translate(" ox "," oy ") scale(" s ")") :style {:font-size fs}}
     (for [[a b n] bridges :let [[x1 y1] (at a) [x2 y2] (at b) full? (strong #{a b})] :when (and x1 x2)]
       ^{:key (str a " " b)} [:line.gx-bridge-line {:class (when-not full? "weak") :x1 x1 :y1 y1 :x2 x2 :y2 y2
                                                    :stroke-width (if full? (+ 1 (* 5 (js/Math.sqrt (/ n top)))) 1)}])
     (for [g gs :let [id (get g "id") [x y] (at id) rr (r id) nm (get g "name") size (get g "size") here? (= id here)
                      [where lx ly anchor] (get labels id)
                      sfs (min fs (* 0.6 rr))]]
       ^{:key id}
       [:g.gx-disc (merge (hit "g" id (world [x y]) nm)
                          {:class (when here? "here") :transform (str "translate(" x "," y ")")})
        [:circle {:r rr}]
        (case where
          :in [:<>
               [:text.gx-name {:y (* -0.35 fs)} (short-title nm 26)]
               [:text.gx-size {:y (* 0.65 fs) :style {:font-size (* 0.8 fs)}} size]]
          :out [:<>
                [:text.gx-name {:x (- lx x) :y (- ly y) :style {:text-anchor anchor}} (short-title nm 26)]
                (when (>= sfs (* 0.5 fs)) [:text.gx-size {:style {:font-size sfs}} size])]
          ;; no room: the name on hover and focus only
          [:text.gx-name.gx-hover {:y (+ rr (* 0.8 fs))} (short-title nm 26)])
        (when here? [:text.gx-here {:y (- 0 rr (* 0.7 fs))} (t :ui/level-here)])
        [:title (str nm " · " (i18n/tk kind :ui/galaxy-size {"{n}" size}))]])]))

(defn- answered [x] (when (and x (not (:error x))) x))

(defn- level-picture
  "The galaxy or the universe on the map, once the server has answered."
  [kg]
  (let [[lv {:keys [hub]}] @level
        gid @store/current
        centre (:centre (hood kg))
        ;; the universe at the galaxy level too: where its neighbours' discs stand, their names and sizes
        uni (answered (sync/galaxies gid centre))]
    (case lv
      :universe (when uni [universe-picture uni])
      :galaxy (when-let [d (answered (sync/galaxy gid hub))] [galaxy-picture d uni centre])
      nil)))

(defn- level-note
  "What a galaxy or the universe shows — or that it is being computed, or why it failed."
  [kg]
  (let [[lv {:keys [hub]}] @level
        gid @store/current
        uni (sync/galaxies gid (:centre (hood kg)))
        gal (when (= lv :galaxy) (sync/galaxy gid hub))
        err (or (:error gal) (:error uni))]
    [:div.hood-note.level-note
     (cond
       ;; a topic in no galaxy (too few links): the server has none for it
       (= err "HTTP 404") (i18n/tk (fold/graph-kind (store/kg)) :ui/galaxy-none)
       err (t :ui/galaxies-failed {"{why}" err})
       (or (nil? uni) (and (= lv :galaxy) (nil? gal))) (t :ui/galaxies-loading)
       (= lv :universe) (i18n/tk (fold/graph-kind (store/kg)) :ui/universe-note {"{n}" (count (get uni "galaxies")) "{unlinked}" (get uni "unlinked") "{other}" (get uni "other")})
       :else (i18n/tk (fold/graph-kind (store/kg)) :ui/galaxy-note {"{name}" (get gal "name") "{n}" (get gal "size")}))]))

(defn- levels-crumb
  "Where the map is: «Universe › Billing › Topic 8», the level shown not a
   button, the others are. The galaxy is named once known (at the star
   system level only peeked at — never asked for a name)."
  [kg centre]
  (let [[lv {:keys [hub]}] @level
        gid @store/current
        uni (sync/galaxies gid centre (nil? lv))
        here (get uni "here")
        gal (when (= lv :galaxy) (answered (sync/galaxy gid hub)))
        shown (if (= lv :galaxy) (get gal "id") here)
        ;; known to be in no galaxy (too few links): no middle part
        no-galaxy? (and (answered uni) (contains? uni "here") (or (nil? here) (= "other" here)) (not= lv :galaxy))
        ;; «Group «Billing 2.2»» — never the star system's own crumb word for word
        ;; (a galaxy is named by its top hub, often the centre itself), nor a bare
        ;; «Galaxy» while the names load: the hub's or the centre's title meanwhile
        named (or (get gal "name") (some #(when (= here (get % "id")) (get % "name")) (get uni "galaxies")))
        around (some-> (get-in kg [:concepts (if (= lv :galaxy) hub centre)]) (profile/shown :title))
        nm (cond named (t :ui/level-group {"{name}" (short-title named 22)})
                 around (t :ui/level-group-around {"{name}" (short-title around 16)})
                 :else (t :ui/level-galaxy))
        part (fn [label on cur? kind]
               (let [dot [:span.lvl-dot {:class kind :aria-hidden true}]]
                 (if cur?
                   [:span.level-cur {:aria-current "location"} dot label]
                   [:button {:on-click on} dot label])))]
    [:nav.levels {:aria-label (t :ui/levels)}
     (part (t :ui/level-universe) #(to-universe! kg) (= lv :universe) "universe")
     (when-not no-galaxy?
       [:<> [:span.level-sep "›"]
        (part nm #(if (= lv :universe) (show-level! [:galaxy {:hub shown}] shown (get @drawn-at shown)) (level-up!))
              (= lv :galaxy) "galaxy")])
     ;; the star system — unless the galaxy shown is not the one it is in
     (when (or (not= lv :galaxy) (nil? shown) (= shown here))
       [:<> [:span.level-sep "›"]
        (part (short-title (some-> (get-in kg [:concepts centre]) (profile/shown :title)) 32) to-system! (nil? lv) "system")])]))

;; --- VIEWS (wiki/Views.md): the bar over the map — what the scene shows in
;; words, back / forward through the draft, Save, Home — the saved views'
;; menu, and the node menu. The scene itself is loretile.scene.

(declare focus!)
(def ^:private views-open-key "loretile-views-open")
(defonce ^:private views-open   ; the views drop-down, open or closed — remembered on this device
  (r/atom (= "1" (try (.getItem js/localStorage views-open-key) (catch :default _ nil)))))
(defonce ^:private view-more (r/atom nil))   ; the view whose «⋯» is open
(defonce ^:private views-asked (atom #{}))   ; graphs whose views the open list asked for
(defonce ^:private save-open (r/atom false))
(defonce ^:private pin-open (r/atom nil))   ; nil | {:query :name}: «Pin to Home» asks the tile's name
(defonce ^:private vb-more (r/atom false))   ; the view bar's «⋯» open (narrow screens)
;; ONE panel under the view bar at a time (novice walk 2026-12-20: the save form, the
;; query editor, a table, Compare and Change piled up over half the map): opening
;; one closes the others — whichever control opened it
(defonce ^:private one-panel
  (let [panels [save-open pin-open filters/query-open results/compare-open results/act-open]]
    (doseq [a panels]
      (add-watch a ::one-panel (fn [_ this o n] (when (and n (not o))
                                                   (doseq [b panels :when (not (identical? this b))] (reset! b nil))))))))
;; another graph: the save form closes; an open views list lists the new graph's
(defonce ^:private views-close-watch
  (add-watch store/current ::views-close (fn [_ _ a b] (when (not= a b)
                                                         (reset! save-open false) (reset! pin-open nil)
                                                         (when (and b @views-open) (p/catch (scene/views! b) (fn [_] nil)))))))

(defn- view-href "A saved view's address, whole." [v]
  (href-of (str "#/v/" (js/encodeURIComponent (:id v)))))

(defn- copy-text!
  "`text` to the clipboard inside the click that asked (the Clipboard API
   wants the gesture), else by selecting it in a hidden field — in the open
   dialog, if any: outside one nothing can be selected, and `copy` says yes
   all the same; a snack says `done`, the last resort — a prompt with it —
   asks as `ask`."
  [text done ask]
  (let [done! #(snack! done)
        by-hand! (fn []
                   (let [ta (js/document.createElement "textarea")
                         ^js home (or (js/document.querySelector "dialog[open]") js/document.body)]
                     (set! (.-value ta) text)
                     (.setAttribute ta "readonly" "")
                     (set! (.. ta -style -position) "fixed") (set! (.. ta -style -opacity) "0")
                     (.appendChild home ta)
                     (.focus ta) (.select ta)
                     (let [ok (and (identical? ta js/document.activeElement) (try (js/document.execCommand "copy") (catch :default _ false)))]
                       (.removeChild home ta)
                       (if ok (done!) (js/prompt ask text)))))]
    (if-let [cb (some-> js/navigator .-clipboard)]
      (-> (.writeText cb text) (.then done!) (.catch by-hand!))
      (by-hand!))))

(defn- copy-link!
  "A link to the clipboard: a saved view's (`v`), or an address whole."
  [v]
  (copy-text! (if (string? v) v (view-href v)) (t :ui/view-link-copied) (t :ui/view-copy-link)))

(defn- copy-words! "What was not saved, to the clipboard." [text]
  (copy-text! text (t :ui/words-copied) (t :ui/copy-words)))

(defn- title-of
  "Topic `id`'s title: the scene's graph's, the open graph's, else the id."
  [id]
  (or (some-> (get-in (scene/kg) [:concepts id]) (profile/shown :title)) (some-> (get-in (store/kg) [:concepts id]) (profile/shown :title)) id))

(defn step-words
  "Recipe `rc` in words, «Topic 8 · neighbours · path → Topic 40»: a step about the
   topic the step before was about does not name it again."
  [rc]
  (let [kg (store/kg)
        ;; every view is a query: its parts read back as steps
        rc (scene/steps rc)
        subject (fn [{:keys [step id ids from text]}] (case step "expand" id "path" from "show" (when (= 1 (count ids)) (first ids)) "query" (:id (query/star-of text)) nil))]
    (->> (map vector rc (cons nil (map subject rc)))
         (mapcat (fn [[{:keys [step] :as st} prev]]
                   (let [named #(when (not= % prev) (title-of %))]
                     (case step
                       "show" (cond (= "union" (:op st)) [(t :ui/view-added {"{n}" (count (:ids st))})]
                                    (= 1 (count (:ids st))) [(named (first (:ids st)))]
                                    :else [(i18n/tk (fold/graph-kind kg) :ui/view-topics {"{n}" (count (:ids st))})])
                       "expand" [(named (:id st)) (if-let [rel (:relation st)]
                                                    (t :ui/view-neighbours-by {"{rel}" (edge-label kg (keyword rel))})
                                                    (t :ui/view-neighbours))]
                       "path" [(named (:from st)) (t :ui/view-path {"{to}" (title-of (:to st))})]
                       "select" [(t :ui/view-select {"{type}" (profile/kind-label (store/profile-of kg) (keyword (:type st)))})]
                       "find" [(t :ui/view-find {"{q}" (:query st)})]
                       "query" (if-let [{:keys [id relation]} (query/star-of (:text st))]
                                 ;; the star system: as «add neighbours» always read
                                 [(named id) (if relation (t :ui/view-neighbours-by {"{rel}" (edge-label kg (keyword relation))}) (t :ui/view-neighbours))]
                                 [(t :ui/view-query {"{q}" (let [q (str/replace (str (:text st)) #"\s+" " ")] (if (> (count q) 60) (str (subs q 0 60) "…") q))})])
                       "filter" [(t :ui/view-filter {"{f}" (or (some #(when (= (:where st) (:text %)) (:title %)) (filters/of-graph)) (:where st))})]
                       "cycles" [(if-let [rel (:relation st)] (t :ui/view-cycles-by {"{rel}" (edge-label kg (keyword rel))}) (t :ui/view-cycles))]
                       "galaxy" [(t :ui/view-galaxy {"{name}" (title-of (:hub st))})]
                       "hide" [(t :ui/view-hidden {"{n}" (count (:ids st))})]
                       "all" [(t :ui/view-all)]
                       "window" [(t :ui/view-window {"{name}" (title-of (:id st))})]
                       ("conversations" "questions") [(t :ui/view-conversations)]
                       "unreviewed" [(if-let [ty (:type st)]
                                       (str (t :ui/view-select {"{type}" (profile/kind-label (store/profile-of kg) (keyword ty))}) " · " (t :ui/view-unreviewed))
                                       (t :ui/view-unreviewed))]
                       [step]))))
         (remove nil?)
         (str/join " · "))))

(defn- scene-note
  "What the scene's last step could not do — no path, topics not found, cut
   at the window's size — or that it failed; nil when nothing to say."
  [{:keys [steps error]}]
  (let [{:strs [reason missing problems why]} (peek steps) i (scene/info) kind (fold/graph-kind (store/kg))]
    (cond
      error (t :ui/view-failed {"{why}" error})
      (seq problems) (t :ui/view-problems {"{why}" (filters/problems-text problems why)})
      ;; a table says what it found itself (`query-table`)
      (get (peek steps) "table") nil
      reason (t :ui/view-no-path {"{why}" reason})
      (seq missing) (i18n/tk kind :ui/view-missing {"{ids}" (str/join ", " missing)})
      (and i (empty? (get i "ids")) (= "cycles" (:step (peek (scene/steps))))) (t :ui/view-no-cycles)
      (get i "truncated") (i18n/tk kind :ui/view-truncated {"{n}" (count (get i "ids")) "{m}" (get i "truncated")})
      (and i (empty? (get i "ids"))) (i18n/tk kind :ui/view-empty))))

(defn- open-view!
  "Saved view `v` on the map, at its address."
  [v]
  (let [h (str "#/v/" (js/encodeURIComponent (:id v)))]
    (if (= h js/location.hash) (scene/open! v) (goto! h))))

(defn- views-dd
  "The map's VIEWS drop-down, top-left on every graph (Denis 2026-12-04: «instead
   of the Most connected drop-down … a drop-down with VIEWS»): the open graph's
   saved views — this author's and the pinned ones — each opened by a tap, its
   link copied, a view the assistant made asked again; «⋯» pins, renames,
   deletes. None yet: how to make one. `hubs?` (a big graph's star system): the
   most connected topics as its last section, collapsed. Open or closed is
   remembered on this device."
  [kg centre hubs?]
  (let [gid @store/current
        listed @scene/listed
        vs (get listed gid)
        on (:id (:saved (scene/current)))
        ;; read once here: the rows below are a lazy `for`
        ws (watches/of-graph)
        open? @views-open
        more @view-more
        ;; the review count is asked when the pointer reaches the button (or it
        ;; is focused) — before the tap that opens it, so its row does not arrive
        ;; late and shift the rows under the tap; never on every edit (one
        ;; request per edit, sync-check)
        unreviewed (when open? (let [n (review/unreviewed-count)] (when (pos? n) n)))
        talks (when open? (let [n (conv/open-count)] (when (pos? n) n)))]
    ;; opened before (remembered), or on another graph: its views asked for once
    (when (and open? gid (not (contains? listed gid)) (not (@views-asked gid)))
      (swap! views-asked conj gid)
      (p/catch (scene/views! gid) (fn [_] (sync/ask-again! #(swap! views-asked disj gid)))))
    ;; currentTarget: React passes the inner «Самые связанные» toggle up to this
    ;; handler too — its target's open would close the drop-down
    [:details.views-dd {:open open? :class (when hubs? "has-hubs")
                        :on-toggle #(let [o (.. % -currentTarget -open)]
                                      (when (not= o @views-open)
                                        (reset! views-open o)
                                        (store/write! views-open-key (if o "1" "0"))
                                        (when o (p/catch (scene/views!) (fn [_] nil)) (conv/refresh!))))}
     [:summary.views-btn {:on-pointer-enter #(review/unreviewed-count) :on-focus #(review/unreviewed-count)
                          :on-pointer-down #(review/unreviewed-count)}
      (t :ui/views)]
     (when open?
       [:div.views-menu
        ;; a view written as a query (loretile.query): the editor over the map — FIRST, as it is
        ;; always there: the rows that arrive late (the counts below) never shift it under a tap
        ^{:key "new-query"} [:button.view-new-query {:on-click #(reset! filters/query-open {:text ""})} (t :ui/query-new)]
        ;; what no person reviewed yet, counted by the server: a view like any (savable); absent at 0
        (when-let [n unreviewed]
          ^{:key "unreviewed"} [:button.view-unreviewed {:on-click #(scene/draft! [{:step "unreviewed"}])}
                                (t :ui/review-view {"{n}" (i18n/num n)})])
        ;; the open conversations (an expert question is one), the same way: a view of their nodes
        (when-let [n talks]
          ;; none about a node (all about the graph or a view): their page, never an empty map
          ^{:key "conversations"} [:button.view-conversations {:on-click #(if (pos? (- n (conv/open-on-graph)))
                                                                             (scene/draft! [{:step "conversations"}])
                                                                             (goto! "#/conversations/graph"))}
                                   (t :ui/conv-open-view {"{n}" (i18n/num n)})])
        (if (empty? vs)
          [:div.views-none [:p (t :ui/views-none)] [:p.muted (i18n/tk (fold/graph-kind (store/kg)) :ui/views-none-hint)]]
          [:ul
           (for [{:keys [id title pinned] :as v} vs]
             ^{:key id}
             [:li {:class (when (= id on) "on")}
              [:div.view-row
               [:button.view-open {:title title :on-click #(open-view! v)} (when pinned [icons/icon :pin "view-pinned"]) [:span.view-title title]]
               [:button.view-link {:title (t :ui/view-copy-link) :aria-label (t :ui/view-copy-link)
                                   :on-click #(copy-link! v)}
                [icons/icon :link]]
               ;; a view the assistant made keeps the request: asked again, it is rebuilt as a draft
               (when (seq (:prompt v))
                 [:button.view-ask {:title (t :ui/view-ask-again-hint {"{prompt}" (:prompt v)}) :aria-label (t :ui/view-ask-again)
                                    :on-click #(do (scene/home!) (goto! "#/chat") (chat/send! (:prompt v)))}
                  [icons/icon :chat]])
               [:button.view-more {:title (t :ui/more) :aria-label (t :ui/more) :aria-expanded (= id more)
                                   :on-click #(swap! view-more (fn [m] (when (not= m id) id)))}
                "⋯"]]
              (when (= id more)
                [:div.view-acts
                 ;; a viewer pins nothing for everyone, and changes only views of their own
                 (when-not store/viewer?
                   [:button.view-pin {:class (when pinned "on") :on-click #(scene/pin! v (not pinned))}
                    [icons/icon :pin] (t (if pinned :ui/view-unpin :ui/view-pin))])
                 ;; Home (loretile.home): the view as a tile, by reference
                 [:button.view-home-pin {:on-click #(home/pin! {:kind "view" :graph gid :view-id id :title title} snack!)}
                  [icons/icon :pin] (t :ui/pin-to-home)]
                 (when (scene/own? v)
                 [:button.view-rename {:on-click #(when-let [s (js/prompt (t :ui/view-rename) title)]
                                                    (when-not (str/blank? s) (scene/rename! v (str/trim s))))}
                  [icons/icon :pencil] (t :ui/view-rename)])
                 ;; told in a conversation when its nodes change
                 (when (writable?)
                   (let [w (watches/watching ws "view" id)]
                     [watches/choice "view" id w snack!]))
                 (when (scene/own? v)
                   [:button.view-del {:on-click #(when (js/confirm (t :ui/view-delete-confirm {"{title}" title})) (scene/delete! v))}
                    [icons/icon :trash] (t :ui/view-delete)])])])])
        ;; a big graph's star map: a tap builds the map around one (the window moves there too: `hood`)
        (when-let [hs (and hubs? (seq (top-hubs kg)))]
          [:details.hubs {:open @hubs-open
                          :on-toggle #(let [o (.. % -currentTarget -open)]
                                        (when (not= o @hubs-open)
                                          (reset! hubs-open o)
                                          (store/write! hubs-open-key (if o "1" "0"))))}
           [:summary {:title (i18n/tk (fold/graph-kind (store/kg)) :ui/hubs-hint)} (t :ui/hubs)]
           [:ol
            (for [[id title n] hs]
              ^{:key id}
              [:li [:button {:class (when (= id centre) "on") :on-click #(centre-on! id)}
                    [:span.hub-t title] [:span.hub-n n]]])]])])]))

(defn- save-view-form
  "Save the scene on: its title (the steps in words to start with) and
   whether it is pinned for everyone; under the title of the view it came
   from it replaces that view, under another it is a new one (scene/save!)."
  [{:keys [saved recipe]}]
  [:form.view-save {:on-key-down #(when (= "Escape" (.-key %)) (.stopPropagation %) (reset! save-open false))
                    :on-submit (fn [^js e]
                                 (.preventDefault e)
                                 (let [els (.. e -target -elements)
                                       title (str/trim (.-value (.namedItem els "title")))
                                       pinned (some-> (.namedItem els "pinned") .-checked)]
                                   (when-not (str/blank? title)
                                     (reset! save-open false)
                                     (p/then (scene/save! title {:pinned pinned}) #(snack! (t :ui/view-saved {"{title}" (:title %)}))))))}
   ;; a short title to start with: the first step's words, not the whole recipe
   [:input {:name "title" :ref focus! :default-value (or (:title saved) (when-not (= "query" (:step (first (scene/steps recipe)))) (short-title (step-words [(first (scene/steps recipe))]) 40))) :aria-label (t :ui/view-title)
            :placeholder (t :ui/view-title) :max-length 200}]
   (when-not store/viewer?
     [:label.view-pinned-label [:input {:type "checkbox" :name "pinned" :default-checked (boolean (:pinned saved))}] (t :ui/view-pinned-label)])
   [:button.primary {:type "submit"} (t :ui/view-save)]])

;; --- reviewed (loretile.review): marked on a topic, or all of a view at once -----------

(defn- writable? [] (not (or (store/read-only? @store/current) @store/as-of)))

(defn- review-row
  "Whether a person reviewed topic `c` (id `id`) since it last changed, and the
   button that marks it — or takes the mark off."
  [kg c id]
  (let [{:keys [by at]} (:reviewed c)
        ;; a person, never a device code (novice walk 2026-12-11: «Просмотрено: a-39aeb3a5»)
        day (or (local-day at) "")]
    [:p.review-row {:class (if by "is-reviewed" "not-reviewed")}
     [:span.muted (cond (nil? by) (t :ui/not-reviewed)
                        (= by (:id @store/author)) (t :ui/reviewed-by-you {"{day}" day})
                        :else (t :ui/reviewed-by {"{who}" (or (not-empty (get-in kg [:authors by])) (t :ui/someone)) "{day}" day}))]
     ;; a demo's original and the past take no write: no button
     (when (writable?)
       [:button.review-btn {:class (when-not by "primary")
                            :on-click #(store/after! (review/mark! [id] nil by)
                                                     (fn [err] (when (and (nil? err) (not by)) (snack! (t :ui/review-marked {"{n}" 1})))))}
        (t (if by :ui/review-unmark :ui/review-mark))])]))

(defonce ^:private bulk-ask (r/atom nil))   ; the recipe whose «mark all» waits for its confirmation

(defn- view-review
  "What the view on leaves to review: its accepted topics no person reviewed,
   and the unreviewed links among its topics — {:ids :edges}."
  []
  (let [skg (scene/kg)
        ids (get (scene/info) "ids")
        in? (set ids)]
    ;; what an include wrote is read-only — nobody reviews it here (wiki/Ontology-Includes.md § 2.6)
    ;; nor a record (E8): what happened, a client's — never a person's to review
    {:ids (filterv #(let [c (get-in skg [:concepts %])] (and (= :accepted (:status c)) (not (fold/reviewed? c)) (not (fold/included? c))
                                                             (not (fold/record-node? (fold/defined skg) c)))) ids)
     :edges (vec (for [{:keys [from type to] :as e} (:edges skg)
                       :when (and (in? from) (in? to) (not= :grounded-in type) (not (fold/reviewed? e)) (not (fold/included? e)))]
                   [from type to]))}))

(defn- query-table
  "A query's TABLE (RETURN with counts or fields — loretile.query): its
   columns and rows under the view bar; a node a link to it. The first 200 rows."
  [{:strs [columns rows]}]
  [:div.query-table-wrap
   [:table.query-table
    [:thead [:tr (for [[i c] (map-indexed vector columns)] ^{:key i} [:th c])]]
    [:tbody
     (for [[i row] (map-indexed vector (take 200 rows))]
       ^{:key i}
       [:tr (for [[j c] (map-indexed vector row)]
              ^{:key j}
              [:td {:class (when (number? c) "num")}
               (cond (map? c) [:a {:href (str "#/c/" (js/encodeURIComponent (get c "id")))} (or (get c "title") (get c "id"))]
                     (nil? c) [:span.muted "—"]
                     (number? c) (i18n/num c)
                     :else (str c))])])]]
   (when (> (count rows) 200) [:p.muted (t :ui/query-table-more {"{n}" (count rows)})])])

(defn- view-bar
  "Over the map, top-left: what the scene shows in words, back / forward,
   Save, Home, its link; at a galaxy level, «save as view». The saved views
   are the drop-down under it (`views-dd`). What the view leaves unreviewed is
   marked reviewed at once, confirmed in place with the count."
  []
  (let [{:keys [saved dirty? recipe] :as cur} (scene/current)
        gal (when (= :galaxy (first @level)) (:hub (second @level)))
        {rids :ids redges :edges} (when cur (view-review))]
    ;; Home with nothing to go back to: no bar (the saved views are `views-dd`)
    (when (or cur gal (scene/can-back?) (scene/can-forward?))
    [:div.view-bar-wrap
     [:div.view-bar {:role "toolbar" :aria-label (t :ui/views)}
      ;; back, forward and the words keep one line together; the words cut with «…»
      (when (or cur (scene/can-back?) (scene/can-forward?))
        [:span.vb-main
         (when (scene/can-back?) [:button.vb-btn.vb-back {:title (t :ui/view-back) :aria-label (t :ui/view-back) :on-click scene/back!} "←"])
         (when (scene/can-forward?) [:button.vb-btn.vb-fwd {:title (t :ui/view-forward) :aria-label (t :ui/view-forward) :on-click scene/forward!} "→"])
         (when cur
           [:span.vb-words {:title (step-words recipe)}
            ;; a view as saved reads its title; changed since, the steps
            (if (and saved (not dirty?)) [:b.vb-title (:title saved)] (step-words recipe))])])
      ;; the open conversations' view shows their nodes; those about the whole graph have none — linked here
      (when-let [n (and cur (some #(#{"conversations" "questions"} (:step %)) (scene/steps recipe))
                        (let [n (conv/open-on-graph)] (when (pos? n) n)))]
        [:a.vb-btn.vb-graph-convs {:href "#/conversations/graph"} (t :ui/conv-plus-graph {"{n}" n})])
      ;; the actions as icons (their words the tooltip and the name read aloud, a count beside
      ;; the ones that change N); narrow, all but Save and Home behind «⋯» (CSS), each with its words
      (let [more? @vb-more
            btn (fn [cls ico words on-click & [{:keys [n title]}]]
                  [:button {:class (str "vb-btn vb-ico " cls) :title (or title words) :aria-label words
                            :on-click #(do (reset! vb-more false) (on-click))}
                   [icons/icon ico] (when n [:span.vb-n n]) [:span.vb-lbl words]])
            ;; nothing to keep in an empty scene — but a query's table of counts is something
            save? (and cur (or dirty? (nil? saved))
                       (or (not (and (:ids cur) (empty? (:ids cur)))) (get (peek (:steps cur)) "table")))
            extra (remove nil?
                    [(when (and cur saved (not dirty?))
                       (btn "vb-link" :link (t :ui/view-copy-link) #(copy-link! saved)))
                     (when (and cur (writable?) (seq rids))
                       (btn "vb-review-all" :check-double (t :ui/review-all {"{n}" (count rids)}) #(reset! bulk-ask recipe) {:n (count rids)}))
                     ;; a view of one query or filter: what changed since a date
                     (when (and cur (results/comparable))
                       (btn "vb-compare" :clock (t :ui/cmp-btn) results/open-compare!))
                     ;; act on what the view shows: one change, asked with its count
                     (when (and cur (writable?) (seq (:ids cur)) (not (:ontology-graph? (store/kg))))
                       (btn "vb-act" :pencil (t :ui/act-btn {"{n}" (count (:ids cur))}) #(reset! results/act-open {:kind :field}) {:n (count (:ids cur))}))
                     ;; Home (loretile.home): this view's query copied into a tile
                     (when-let [qt (and cur (filters/query-of))]
                       (btn "vb-pin-home" :pin (t :ui/pin-to-home)
                                      #(swap! pin-open (fn [o] (when-not o {:query qt :name (or (when (and saved (not dirty?)) (:title saved))
                                                                                               (home/suggest-name qt (filters/vocabulary)))})))))
                     (when cur
                       (btn "vb-query" :code (t :ui/query-btn) #(reset! filters/query-open {:text (or (filters/query-of) "") :edit? (some? (filters/query-of))})
                                    {:title (t :ui/query-title)}))])]
        [:span.vb-acts
         (when save? (btn "vb-save" :bookmark (t :ui/view-save) #(swap! save-open not)))
         (when cur (btn "vb-home" :home (t :ui/view-home) scene/home! {:title (t :ui/view-home-hint)}))
         (when (seq extra)
           [:<>
            [:button.vb-btn.vb-ico.vb-more {:title (t :ui/more) :aria-label (t :ui/more) :aria-expanded more? :on-click #(swap! vb-more not)}
             [icons/icon :more]]
            (into [:span.vb-extra {:class (when more? "open")}] extra)])
         (when gal
           (btn "vb-save-galaxy" :bookmark (t :ui/view-save-galaxy)
            #(let [nm (or (get (answered (sync/galaxy @store/current gal)) "name") (title-of gal))]
               (p/then (scene/save-recipe! [{:step "galaxy" :hub gal :border true}] (t :ui/view-galaxy {"{name}" nm}))
                       ;; opened at its address: it is plainly saved, and a second tap saves no twin
                       (fn [v] (snack! (t :ui/view-saved {"{title}" (:title v)})) (open-view! v))))))])]
     (when (and cur @save-open) [save-view-form cur])
     (when-let [{:keys [query name]} (and cur @pin-open)]
       ^{:key query} [filters/name-ask name #(home/pin! {:kind "query" :graph @store/current :query query :title %} snack!) #(reset! pin-open nil)])
     (when (and cur (seq rids) (= recipe @bulk-ask))
       [:div.vb-note.review-ask
        [:span (t :ui/review-all-ask {"{n}" (count rids) "{m}" (count redges)})]
        [:button.vb-btn.review-yes {:on-click #(do (reset! bulk-ask nil)
                                                   (store/after! (review/mark! rids redges)
                                                                 (fn [err] (when (nil? err) (snack! (t :ui/review-marked {"{n}" (count rids)}))))))}
         (t :ui/review-all-yes)]
        [:button.vb-btn.review-no {:on-click #(reset! bulk-ask nil)} (t :ui/cancel)]])
     (when-let [n (and cur (scene-note cur))] [:div.vb-note n])
     (when-let [tb (and cur (get (peek (:steps cur)) "table"))] [query-table tb])
     (when cur [results/compare-panel query-table])
     (when cur [results/act-panel error-text])])))

(defn- node-menu-view
  "The node menu (views): show only this topic, add its neighbours (by one
   relation when it has several), a path to another, hide it from the scene."
  [kg]
  (when-let [{:keys [id x y]} @node-menu]
    (let [skg (store/kg)
          rels (->> (concat (fold/edges-at kg id) (fold/edges-at skg id)) (map :type) (remove #{:grounded-in}) distinct (sort-by name))
          close! #(reset! node-menu nil)
          item (fn [cls label f] [:button {:class cls :role "menuitem" :on-click #(do (close!) (f))} label])]
      [:div.node-menu-scrim {:on-click close! :on-context-menu #(do (.preventDefault %) (close!))}
       [:div.node-menu {:role "menu" :style {:left (max 8 (min x (- (.-innerWidth js/window) 250))) :top (max 8 (min y (- (.-innerHeight js/window) 280)))}
                        ;; taller than the 280 px guessed (a node of several relations, the
                        ;; cycles and type entries): lifted so its last entries stay on screen
                        :ref (fn [^js el] (when el
                                            (let [b (.getBoundingClientRect el) room (- (.-innerHeight js/window) 8)]
                                              (when (> (.-bottom b) room)
                                                (set! (.. el -style -top) (str (max 8 (- room (.-height b))) "px"))))))
                        :on-click #(.stopPropagation %)}
        [:div.node-menu-t (title-of id)]
        ;; a big graph's map: the star system round it (a tap only selects)
        (when (big? skg)
          (if (scene/on?)
            ;; in a view: leave it for the whole graph's star system round it
            (item "nm-system" (t :ui/view-open-system) #(do (scene/home!) (centre-on! id)))
            (item "nm-centre" (t :ui/view-centre) #(centre-on! id))))
        ;; reviewed: marked (or the mark taken off) on an accepted topic
        (when-let [c (let [c (or (get-in skg [:concepts id]) (get-in kg [:concepts id]))]
                       (when (and (= :accepted (:status c)) (writable?) (not (fold/included? c)) (not (fold/record-node? (fold/defined skg) c))) c))]
          (item "nm-review" (t (if (fold/reviewed? c) :ui/review-unmark :ui/review-mark))
                #(store/after! (review/mark! [id] nil (fold/reviewed? c))
                               (fn [err] (when (and (nil? err) (not (fold/reviewed? c))) (snack! (t :ui/review-marked {"{n}" 1})))))))
        ;; the add-ons' actions on it (E2): run from its popup, where the form and the answer show
        (for [a (sync/addon-actions @store/current id)]
          (with-meta (item "nm-action" (actions/label a) #(do (goto! (str "#/c/" (js/encodeURIComponent id))) (actions/begin! @store/current id a)))
            {:key (str (:addon a) "/" (:id a))}))
        (item "nm-only" (t :ui/view-only-this) #(scene/show! [id]))
        (item "nm-neighbours" (t :ui/view-add-neighbours) #(scene/expand! id))
        (when (> (count rels) 1)
          (for [r rels]
            ;; with-meta: reader metadata on a call form is lost — React warned of keys
            (with-meta (item "nm-rel" (t :ui/view-neighbours-by {"{rel}" (edge-label skg r)}) #(scene/expand! id {:relation (name r)})) {:key r})))
        (item "nm-path" (t :ui/view-path-to) #(reset! path-from id))
        (item "nm-link" (t :ui/node-copy-link) #(copy-link! (href-of (with-graph (str "#/c/" (js/encodeURIComponent id)) @store/current))))
        ;; from Home too: the map becomes a draft of everything but it
        (item "nm-hide" (t :ui/view-hide) #(scene/hide! [id]))
        ;; the whole graph's loops, and every node of this one's type
        (item "nm-cycles" (t :ui/view-find-cycles) #(scene/cycles!))
        (when-let [kind (get-in skg [:concepts id :kind])]
          (item "nm-type" (t :ui/view-all-of-type {"{type}" (profile/kind-label (store/profile-of skg) kind)}) #(scene/select! (name kind))))]])))

(defonce ^:private hub-cache (atom nil))
(defn- hubs
  "Topics with three or more links: they keep their titles when zoomed far
   out. Cached per graph value — the map re-renders every physics tick."
  [kg]
  (let [{c-kg :kg ids :ids} @hub-cache]
    (if (identical? c-kg (:edges kg))
      ids
      ;; off the fold's per-node edge index: no adjacency of the whole graph
      (let [ids (set (keep (fn [[id ks]] (when (>= (count (remove #(= :grounded-in (nth % 2)) ks)) 3) id))
                           (fold/neighbour-index kg)))]
        (reset! hub-cache {:kg (:edges kg) :ids ids})
        ids))))

(defn- focus-root []
  (or @graph-sel (when (= :concept (:view @route)) (:id @route))))

(defn- sel-focus
  "NEIGHBOURHOOD ON SELECTION (the calmer map, 2026-12-23 — it replaced the rail's
   ego mode): the selected node and its depth-1 neighbours are lit, the map dims
   the rest; `:sel` the selection. Only for a node on the map (`shown`: a big
   graph's drawn part). Computed at render, so re-selecting re-focuses by itself."
  [kg shown]
  (when-let [root (focus-root)]
    (when (and (contains? (:concepts kg) root) (or (nil? shown) (contains? shown root)))
      {:sel root :ids (conj (get (adjacency kg) root #{}) root)})))

(defn- fit-all!
  "Frame every node shown (kintale fit-to-ids): a layout switch,
   «Fit» and the key 0; `readable?` (a graph's first open): at a readable zoom
   (`frame-readable`), round its middle when it cannot show them all."
  [pad & [readable?]]
  (let [pts (mapcat (fn [[id p]] (let [{:keys [x y]} (live p)]
                                   ;; an ontology's box: its corners, it is wider than a disc
                                   (if-let [^js b (.get box-of id)]
                                     (let [hw (aget b 0) hh (aget b 1)] [[(- x hw) (- y hh)] [(+ x hw) (+ y hh)]])
                                     [[x y]])))
                    @positions)
        ;; and the grounds behind them, with their names (`ground-shapes`, as last drawn)
        pts (into pts (mapcat (fn [{[x y] :c r :r}] [[(- x r) (- y r 30)] [(+ x r) (+ y r)]]))
                  (let [[k v] @grounds-memo] (when (identical? (get k 1) (:concepts (store/kg))) (:gs v))))]
    (when (seq pts)
      (reset! vb (if readable? (frame-readable pts nil 1) (framed-clear pts pad))))))

(defn- fit-unless-moved!
  "`fit-all!`, unless the person has moved the view since `since` (`own-view`)."
  [since & args]
  (when-not (some-> @own-view (> since)) (apply fit-all! args)))

(defn- fit!
  "«Fit» and the key 0: everything shown in view — at a galaxy or the universe,
   its picture fitted again (`framed`). While a first layout still runs, the
   one that ends it may follow: the person asked for all of it."
  []
  (reset! own-view nil)
  (if (and @level (big? (store/kg)))
    (do (reset! framed nil) (swap! vb update :w * 1.000001))
    (fit-all! 90)))

(defn- fit-btn []
  [:button.rbtn.nav-fit {:title (t :ui/fit) :aria-label (t :ui/fit) :on-click fit!} [icons/icon :fit]])

(defonce ^:private touched (r/atom #{}))   ; graphs whose star system or scene a drag moved this session (not remembered)

(defn- resettable?
  "Has the open graph's map moved off its first look — dragged places, or a drag
   in a star system or a scene? Only then is «Reset layout» rendered."
  []
  (or (seq (get @places @store/current)) (contains? @touched @store/current)))

(defn- reset-layout!
  "«Reset layout» (Denis 2026-12-24: Rearrange never came back to the first look):
   EXACTLY the first open's look — the same deterministic layout (`build-sim!` from
   nothing known: grouped or not) and, once it settles, the same framing (`fit-all!`
   readable, as on a first open) — this graph's dragged places forgotten; then a
   notice whose Undo puts every place and the view back."
  [kg]
  (let [g @store/current before (get @places g) view @vb]
    (when-not (scene-kg? kg) (forget-places!))
    (swap! touched disj g)
    (reset! positions {})
    (swap! sim-state assoc :sig nil :young false)
    (mount-map! kg)
    (snack! (t :ui/layout-reset)
            {:label (t :ui/undo)
             :run (fn []
                    (when (and (= g @store/current) (seq before)) (place! before true))
                    ;; the places pinned again where they were, every other node from where it is now
                    (swap! sim-state assoc :sig nil)
                    (mount-map! (or (scene/kg) (store/kg)))
                    (reset! vb view))})))

(defn- course-focus
  "When a course is open: its targets and their requires-closure — the map
   dims everything else (the gap view's shape, curator side)."
  [kg]
  (when-let [c (and (= :course (:view @route)) (get-in kg [:courses (:id @route)]))]
    (let [targets (set (map first (:targets c)))]
      {:targets targets :closure (fold/requires-closure kg targets (fold/course-order kg c))})))

(defonce ^:private in-courses-memo (atom nil))   ; [courses edges ids]

(defn- in-courses
  "Every node some course of the graph deals (its targets and their
   prerequisites by the course's own order) — remembered per graph state:
   every node of the map asks on every frame."
  [kg]
  (let [[c e ids] @in-courses-memo]
    (if (and (identical? c (:courses kg)) (identical? e (:edges kg)))
      ids
      (let [ids (reduce (fn [acc crs] (into acc (fold/requires-closure kg (map first (:targets crs)) (fold/course-order kg crs))))
                        #{} (vals (:courses kg)))]
        (reset! in-courses-memo [(:courses kg) (:edges kg) ids])
        ids))))

(defn node [kg id focus mark selected? near?]
  ;; `mark` = :edit | :remove | :other — a merge-file change waiting on its card;
  ;; `selected?` it is the selection, `near?` in the selection's neighbourhood
  ;; (`sel-focus`: the svg's `has-sel` dims the rest in CSS) — arguments, so a tap
  ;; re-renders only the nodes whose part changed
  (let [c (get-in kg [:concepts id])
        p (pos id)
        ;; status, glyph and material counts are LEARNING marks: on a node with
        ;; material or in a course's reach; any other node is just a node (UX 2026-11-19)
        n-lo (count (fold/concept-objects kg id))
        n-it (count (fold/concept-items kg id))
        in-course? (contains? (in-courses kg) id)
        learnable? (and (not (:ontology-graph? kg)) (or (pos? n-lo) (pos? n-it) in-course?))
        status (if learnable? (fold/concept-status kg id) :plain)
        empty? (and in-course? (= :accepted status) (zero? n-lo) (zero? n-it))
        linking? (= id (:from @link-mode))
        ;; an open course's reach (`course-focus`): its rings, the rest dimmed — and the
        ;; selection's neighbourhood (`near`) on top: dimmed outside either
        focus-class (str (when near? " near")
                         (when focus
                           (cond ((:targets focus #{}) id) " in-target"
                                 ((:closure focus #{}) id) " in-closure"
                                 :else " dim"))
                         ;; the property filter (a map tool) dims the rest
                         (when-let [f @prop-filter]
                           (when-not (filter-passes? f c) " dim filtered-out")))
        map-prop (get-in kg [:graph :map-prop])
        ;; a big graph's map is a star system: size by links, moons small
        hm (when (starry? kg) @hood-marks)
        hub? ((hubs kg) id)
        in-scene? (scene-kg? kg)
        ;; an ontology's map: a box (`boxes!`), its chips round its half diagonal
        bx (box-now id)
        rr (if bx (js/Math.hypot (:hw bx) (:hh bx)) (node-r id))
        ;; a box drawn `k` units out from its rim
        rect (fn [k attrs] [:rect (merge {:x (- (+ (:hw bx) k)) :y (- (+ (:hh bx) k)) :width (* 2 (+ (:hw bx) k)) :height (* 2 (+ (:hh bx) k))
                                          :rx (if (:pill? bx) (+ (:hh bx) k) (+ 7 k))} attrs)])]
    (when p
      [:g {:class (str "node " (status-class status) (when empty? " node-empty") focus-class
                       (when selected? " selected")
                       (when mark (str " pending-" (name mark)))
                       ;; well-connected topics keep their titles when zoomed far out
                       (when hub? " hub")
                       ;; the few most important bold, a few more titled on a busy map (`ranked`)
                       (let [rk @rank-now] (str (when (contains? (:top rk) id) " top") (when (contains? (:titled rk) id) " titled")))
                       (when (contains? @crowd-now id) " crowd")
                       (when (get-in hm [:moon id]) " moon")
                       (when (= id (:key hm)) " star")
                       ;; an ontology's interfaces and value types are told by their mark (the legend's)
                       (when (and (:ontology-graph? kg) (#{:interface :value-type} (:kind c))) (str " kind-" (name (:kind c)))))
           :transform (str "translate(" (:x p) "," (:y p) ")")
           :ref (el-ref node-els id)
           :tab-index 0
           ;; the names of its relations crowded off the map show while hovered
           :on-pointer-enter #(hover-labels! (fn [v] (or (= id (aget v 1)) (= id (aget v 2)))) true)
           :on-pointer-leave #(hover-labels! (fn [v] (or (= id (aget v 1)) (= id (aget v 2)))) false)
           ;; the node menu (views, wiki/Views.md) at the pointer
           ;; — at once, nothing selected: a selection re-centred a big graph's star system
           :on-context-menu (fn [^js e] (.preventDefault e) (end-press!) (open-node-menu! id (.-clientX e) (.-clientY e)))
           ;; the keyboard: Enter selects (again: opens), Space opens, Shift+F10 or the
           ;; menu key the node menu, arrows the nearest node that way (`map-keys!`)
           :on-key-down #(node-key! % id)
           ;; a node reached by Tab or an arrow comes into view (a click focuses too: not that)
           :on-focus (fn [^js e] (when (.matches (.-currentTarget e) ":focus-visible") (fly-to! id)))
           :on-pointer-down (fn [^js e]
                              (.stopPropagation e)
                              ;; a right (or middle) button is not a tap: the menu is `on-context-menu`'s
                              (when (zero? (.-button e))
                              (.setPointerCapture (.-currentTarget e) (.-pointerId e))
                              ;; a finger held still is the node menu (long-press)
                              (when (= "touch" (.-pointerType e)) (start-press! id (.-clientX e) (.-clientY e)))
                              ;; the map counts this finger too: a pinch that
                              ;; starts on a node is still a pinch
                              (swap! pointers assoc (.-pointerId e) [(.-clientX e) (.-clientY e)])
                              (reset! drag-id id)
                              (let [n ^js (:node p)]
                                (set! (.-dragged n) false)
                                (set! (.-down n) #js [(.-clientX e) (.-clientY e)]))))
           ;; a finger never holds still: travel under 6px is a TAP, not a
           ;; drag (kintale's threshold) — before this every touch «moved»
           :on-pointer-move (fn [^js e]
                              ;; the map's own handler must not see it: it took a
                              ;; node's drag for a pan, and the whole map slid along
                              ;; under the pointer — the node never moved among the
                              ;; others (2026-12-02). A pinch is passed on below.
                              (.stopPropagation e)
                              (if (> (count @pointers) 1)
                                ;; second finger down → this is a pinch, not a drag
                                (do (set! (.-dragged ^js (:node (pos id))) true)
                                    (bg-move! e))
                              (when (= @drag-id id)
                                (let [n ^js (:node (pos id))
                                      [x0 y0] (.-down n)
                                      far? (or (.-dragged n)
                                               (> (js/Math.hypot (- (.-clientX e) x0) (- (.-clientY e) y0)) 6))]
                                  (when far?
                                    (end-press!)
                                    (let [svg (.closest (.-currentTarget e) "svg")
                                          [x y] (svg-point svg e)]
                                      ;; the physics wake up on the first real
                                      ;; drag movement, not on the touch
                                      (when-not (.-dragged n)
                                        ;; a star system: a planet's moons follow on springs
                                        (when (starry? kg) (springs! kg id))
                                        (reheat!))
                                      (set! (.-dragged n) true)
                                      (set! (.-fx n) x) (set! (.-fy n) y)))))))
           :on-pointer-up (fn [^js e]
                            (swap! pointers dissoc (.-pointerId e))
                            ;; held long, the menu opened: the lift is no tap (nor a click on
                            ;; the menu now under the finger: `on-touch-end`); a right button never is
                            (when (and (not (reset! held-lift (end-press!))) (zero? (.-button e)) (= @drag-id id))
                            (reset! drag-id nil)
                            (let [n ^js (:node (pos id))]
                              ;; a TAP leaves the node exactly as it was — a
                              ;; rearranged (pinned) node stayed pinned; only
                              ;; a drag releases it (Denis 2026-09-08: «selecting
                              ;; nodes shoots them to the moon»)
                              (if (.-dragged n)
                                ;; dropped: it stays where the author put it, remembered
                                ;; on this device (Reset layout or a layout switch forgets it)
                                (do (cool!)
                                    ;; a star system or a scene is laid out anew each time: a drag there lasts until then
                                    (if (starry? kg) (swap! touched conj @store/current) (place! {id [(.-fx n) (.-fy n)]})))
                                (node-click id)))))
           :on-pointer-cancel #(end-press!)
           :on-touch-end (fn [^js e] (when @held-lift (reset! held-lift false) (.preventDefault e)))}
       ;; selection halo — kintale: a ring offset from the node, in the node's
       ;; own colour (Denis 2026-11-19: the accent brown looked foreign on a
       ;; blueprint map and around coloured types); accent when it has none
       ;; sized for the EYE, not the graph (Denis 2026-12-23: «a link to a node in a big graph — I am lost» — then
       ;; «too big, like the PoE2 passive tree»): a bright ring HUGGING the node, 4 px clear and 3 px thick on screen,
       ;; never under 20 px across however far out (`k` graph units per screen px), with a soft breathing glow
       (when (or selected? linking?)
         (let [k (or (when-let [{:keys [w]} @vb] (/ w (max 1 @canvas-w))) 1)
               color (if bx "var(--kind, var(--accent))" (or (:color (node-style kg c)) "var(--accent)"))
               sw (* 3 k)
               attrs {:fill "none" :stroke color :stroke-width sw :stroke-dasharray (when linking? (str (* 6 k) " " (* 4 k)))}]
           [:g.halo-g {:style {"--halo-c" color}}
            (if bx
              (rect (* 4 k) (assoc attrs :class "halo"))
              [:circle.halo (assoc attrs :r (max (+ rr (* 4 k)) (* 10 k)))])]))
       ;; a disc's tap target: never under 44 px at 1:1 however small it is drawn (invisible)
       (when-not bx [:circle.node-hit {:r (max hit-r rr)}])
       ;; a taught node's readiness (ready, stale, nothing yet) is its fill; else its type's colour
       (if bx
         ;; its border in its type's colour — the colour its nodes have in every data graph (the legend's)
         (rect 0 (cond-> {:class "node-body"}
                   (and (not (:pill? bx)) (:color (node-style kg c))) (assoc :style {:stroke (:color (node-style kg c))})))
       [:circle.node-body (if-let [color (and (not (and learnable? (or empty? (#{:minimum-viable :stale} status))))
                                              (:color (node-style kg c)))]
                            {:r rr :style {:fill color}}
                            {:r rr})])
       (when bx
         [:<>
          [:text.box-title {:y (if (:sub bx) -3 (if (:pill? bx) 4 4.5))} (:title bx)]
          (when-let [sub (:sub bx)] [:text.box-sub {:y 13} sub])])
       ;; an open conversation on it (only where the graph has some)
       (when (contains? (conv/marked) id)
         (let [[cx cy] (if bx [(:hw bx) (- (:hh bx))] [(* rr 0.72) (- (* rr 0.72))])]
           [:circle.conv-mark {:r 5 :cx cx :cy cy} [:title (t :ui/conv-mark-title)]]))
       ;; a merge-file edit or removal waiting on its card: a dashed halo,
       ;; the same ring the selection uses, coloured by what is coming
       (when mark
         (if bx
           (rect 5 {:class "pending-ring" :fill "none" :stroke-width 2.2 :stroke-dasharray "5 4"})
           [:circle.pending-ring {:r (+ rr 7) :fill "none" :stroke-width 2.2 :stroke-dasharray "5 4"}]))
       (when (and selected? (not @link-mode) (nil? @store/as-of))
         (let [pending? (contains? @del-pending id)
               ;; a demo's original takes no write: no link or remove chip on it;
               ;; nor an included declaration (only its include changes it)
               ro? (or (store/read-only? @store/current) (fold/included? c))]
           [:<>
            (when-not ro?
              [orbit-chip "orbit-link" -35 rr (t :ui/link) #(reset! link-mode {:from id})
               [glyph :link "currentColor" 13]])
            ;; views (wiki/Views.md): show only this, its neighbours, a path, hide
            [orbit-chip "orbit-views" 145 rr (t :ui/view-menu)
             #(let [b (some-> ^js (.get node-els id) .getBoundingClientRect)]
                (open-node-menu! id (if b (.-left b) 0) (if b (.-bottom b) 0)))
             [glyph :rows "currentColor" 13]]
            (when-not ro?
              [orbit-chip (str "orbit-del" (when pending? " pending")) 35 rr
               (t (if pending? :ui/cancel :ui/remove))
               #(del-toggle! id (ops/discard-node id (fold/material-ids kg id)))
               (if pending?
                 [:<>
                  [:circle.rel-ring {:r 11 :fill "none" :transform "rotate(-90)" :pathLength 100}]
                  [:text {:y 0.5 :text-anchor "middle" :dominant-baseline "middle" :font-size 11} "↺"]]
                 [glyph :trash "currentColor" 13])])]))
       ;; an included declaration carries its pack's badge: the prefix it lives under
       (when (fold/included? c)
         [:text.pack-badge {:y (- (+ (if bx (:hh bx) rr) 5)) :text-anchor "middle"} (first (str/split (str id) #"/"))])
       ;; a style's icon draws in the node; else learning's status glyph
       (if-let [ic (when-not bx (:icon (node-style kg c)))]
         [glyph (keyword ic) "var(--card)" rr]
         ;; an empty topic's «+» invites material — on a map that takes no write (a shared
         ;; example, the past) it read as an add button: the disc stays empty there
         (when-let [g (when learnable?
                        (case status
                          :minimum-viable :notes :stale :clock :deprecated :minus
                          (cond (not empty?) :pencil
                                (not (or @store/as-of (store/read-only? @store/current))) :plus)))]
           [glyph g "var(--card)" rr]))
       ;; the selected node shows its whole title; every node tells it on hover
       [:title (profile/shown c :title)]
       ;; in a scene: its links leading out of the scene — a tap adds those neighbours.
       ;; On a big graph's map (Denis 2026-12-03: «allow user to open and close
       ;; those»): a planet's moons left off it (`build-hood!`) — «+N» opens the
       ;; next `open-step` beside it, «−» folds them back to the first `moon-cap`;
       ;; a hub whose links the window capped (server hub-cap) — «+N» fetches
       ;; them (sync/expand!) and opens them alike. Centring is the node menu's.
       ;; Top-left: the orbit chips are right.
       (let [hidden (if in-scene? (get (scene/hidden) id) (get-in (store/window-of) [:hidden id]))
             centre (:key hm)
             open? (and (not in-scene?) (some #(= id (first %)) (:moons (opened-of centre))))
             more (or (when-not in-scene? (get-in hm [:more id])) 0)
             open-more! #(when (not= id centre) (open! centre :moons id))
             chips (cond-> []
                     open? (conj ["moons-badge fold" "−" (t :ui/fold-back) #(open! centre :moons id true)])
                     (pos? more) (conj ["moons-badge" (str "+" more) (t :ui/moons-more {"{n}" more}) open-more!])
                     hidden
                     (conj ["hidden-badge" (str "+" hidden)
                            (t (if in-scene? :ui/view-hidden-links :ui/hidden-links) {"{n}" hidden})
                            (if in-scene?
                              #(scene/expand! id)
                              #(-> (sync/expand! id open-step) (p/then open-more!)
                                   (p/catch (fn [e] (js/console.warn "loretile: expand failed:" (ex-message e))))))]))]
         ;; the same size on screen at any zoom (novice walk 2026-12-05: ~10 px,
         ;; missed): drawn in px, scaled by the svg's --chip-k (graph units per px);
         ;; the visible chip 20 px tall, its target 28
         (for [[i [cls label title act]] (map-indexed vector chips)
               :let [w (+ 14 (* 8 (count label)))]]
           ^{:key cls}
           [:g {:class cls :role "button" :tab-index 0 :aria-label title
                :transform (if bx
                             (str "translate(" (- (:hw bx)) "," (- (:hh bx)) ")")
                             (str "translate(" (- (* 0.75 rr)) "," (- (* 0.75 rr)) ")"))
                :on-pointer-down #(.stopPropagation %) :on-pointer-up #(.stopPropagation %)
                :on-key-down #(when (= "Enter" (.-key %)) (.stopPropagation %) (act))
                :on-click (fn [^js e] (.stopPropagation e) (act))}
            [:title title]
            [:g.chip-k {:style {:transform (str "scale(var(--chip-k, 1)) translateY(" (* i 24) "px)")}}
             [:rect {:x (- (/ w 2)) :y -10 :width w :height 20 :rx 10}]
             [:text {:y 0.5} label]
             [:rect.chip-hit {:x (- (- (/ w 2)) 4) :y -14 :width (+ w 8) :height 28}]]]))
       (when-not bx
         [:text.node-label {:y (+ rr 16)}
          ;; the selected one is drawn whole in the top layer (map-view)
          (when-not selected? (let [t (str (profile/shown c :title))] (if (> (count t) 20) (str (subs t 0 19) "…") t)))])
       ;; the graph's chosen property, under the title (2026-11-20)
       (when-let [v (and map-prop (get-in c [:properties map-prop]))]
         [:text.node-prop {:y (if bx (+ (:hh bx) 16) (+ rr (if learnable? 44 30)))} (let [v (str v)] (if (> (count v) 22) (str (subs v 0 21) "…") v))])
       (when learnable?
         [:text.node-sub {:y (+ rr 30)}
          (str (tn n-lo [:ui/n-materials-1 :ui/n-materials-2 :ui/n-materials-5]) " · "
               (tn n-it [:ui/n-questions-1 :ui/n-questions-2 :ui/n-questions-5])
               (when (fold/stale? kg (:id c)) (t :ui/node-stale-suffix)))])])))

(defn ghost-node
  "Chat proposal on the map before accept: kintale's dashed-ring ghost."
  [[id prop]]
  (let [p (pos id)]
    (when p
      [:g.node.node-ghost {:transform (str "translate(" (:x p) "," (:y p) ")")
                           :ref (el-ref node-els id)
                           ;; the map captures the pointer on press, which ate this
                           ;; click — a ghost never opened anything
                           :on-pointer-down #(.stopPropagation %)
                           ;; the sitting that proposed it, even a shelved one
                           :on-click #(do (chat/open-proposal! id) (goto! "#/chat"))}
       [:circle {:r R :fill "var(--bg)" :opacity 0.6}]
       [:circle {:r (+ R 4) :fill "none" :stroke "var(--accent)"
                 :stroke-width 1.6 :stroke-dasharray "5 4" :opacity 0.9}]
       [glyph :question "var(--muted)"]
       [:text.node-label {:y (+ R 16) :opacity 0.75} (:title prop)]
       [:text.node-sub {:y (+ R 30)} (t :ui/ghost-hint)]])))

(declare catalog-entries open-course! own-copy-note graph-kind guarded-x rail fullscreen-btn legend-btn layout-btn hide-included-btn demos demos-on? open-example! demos-here changeset-badge asof-btn asof-banner color-scheme node-words edge-label edge-open filter-btn prop-filter)

(defonce ^:private tour-looked (atom nil)) ; the graph whose opening map was looked at for the tour

(defn- look-for-tour!
  "The map tour when a graph's map OPENS with nodes on it — never set off by
   the first node added to an empty one (novice walk 2026-12-05: it rose over
   her open dialog). Looked at once per graph opened, after its rows arrived
   (a graph still loading is looked at again); the kind is the graph's, not a scene's."
  []
  (when-let [g @store/current]
    (when (not= @tour-looked g)
      (reset! tour-looked g)
      (if (store/loading?)
        (js/setTimeout #(do (reset! tour-looked nil) (look-for-tour!)) 300)
        (when (seq (:concepts (store/kg))) (tour/maybe-map-tour! (graph-kind (store/kg))))))))

(defn- mount-map!
  "Size the sim to the svg, seed the viewport once, bind the wheel once.
   Runs on mount AND update: the svg only exists once the graph has a
   node (the empty state has none), so mount alone would miss it."
  [kg]
  (let [^js el (js/document.querySelector ".map-wrap svg.graph")
        ;; hidden (the assistant maximised) it is 0 wide: it keeps the width it had —
        ;; 0 froze the page for good at its next render (the grid's `loop`, 2026-12-26)
        w (or (some-> el .-clientWidth (as-> n (when (pos? n) n))) @canvas-w)
        h (if el (max 400 (.-clientHeight el)) 560)]
    (look-for-tour!)
    (when el
      (reset! canvas-w w)
      (when (nil? @vb) (reset! vb {:cx 0 :cy 0 :w w :h h}))   ; the layout's origin (`build-sim!`)
      (when-not (.-wheelBound el)
        (set! (.-wheelBound el) true)
        (.addEventListener el "wheel" wheel! #js {:passive false})))
    (build-sim! kg w h)
    (when el (remember!))))

(declare graph-type-style)

(def ^:private ground-pad 28)   ; a member's rim to its ground's circle

(defonce ^:private grounds-memo (atom nil))

(defn- ground-shapes
  "SOFT CLUSTER GROUNDS (the calmer map, 2026-12-23; round — Denis: «Can we turn
   these groups round?»): on a small data graph with 2–8 types among its nodes,
   each type of 2+ nodes ONE soft disc behind its members — centred on their
   extent, as wide as the farthest member's rim plus `ground-pad` — in its type's
   colour at low alpha. The layout gives each type a disc-shaped area of its own
   (`build-sim!`, `group-areas`), so the discs are tight and stand apart; NONE AT
   ALL when two still touch (dragged nodes can do it) — no ground is better than
   a mess. → {:gs [{:kind :n :c [x y] :r}] :bands [{:a :b :n}]} or nil; `:bands`
   the links between two grounds, one per pair (drawn bundled while nothing is
   selected). Once per publish of `positions` (`ps`): a big map's ticks do not move them."
  [kg ids edges ps]
  ;; ponytail: once per publish of `positions` — past 150 nodes (`live-only`) that is only when
  ;; the layout settles, so the grounds lag a running layout or a drag and catch up at its end
  ;; (end.publish); per-tick grounds from the sim's nodes if a big grouped map needs them live
  (let [[k v] @grounds-memo]
    (if (and k (identical? (k 0) ps) (identical? (k 1) (:concepts kg)) (identical? (k 2) (:edges kg)) (= (k 3) (count ids)))
      v
      (let [groups (type-groups kg ids)
            gof (group-of groups)
            ;; a node the author dragged (a remembered place, or held now): out of its area —
            ;; its ground stays where the area is, a faint tether to it (`grounds`)
            held? (fn [id] (or (place-of id) (some-> ^js (:node (get ps id)) .-fx some?)))
            v (when groups
                (let [gs (vec (for [[kind ms] (sort-by (comp str key) groups)
                                    :when (>= (count ms) 2)
                                    :let [at (keep (fn [id] (when-let [q (and (not (held? id)) (pos id))] [(:x q) (:y q) (base-r id)])) ms)]
                                    :when (seq at)
                                    :let [cx (/ (+ (apply min (map first at)) (apply max (map first at))) 2)
                                          cy (/ (+ (apply min (map second at)) (apply max (map second at))) 2)]]
                                {:kind kind :n (count ms) :c [cx cy] :held (filterv held? ms)
                                 :r (+ ground-pad (apply max (map (fn [[x y r]] (+ r (js/Math.hypot (- x cx) (- y cy)))) at)))}))
                      touch? (some (fn [[a b]] (< (js/Math.hypot (- (first (:c a)) (first (:c b))) (- (second (:c a)) (second (:c b)))) (+ (:r a) (:r b))))
                                   (for [i (range (count gs)) j (range (inc i) (count gs))] [(gs i) (gs j)]))
                      on (set (map :kind gs))]
                  (when (and (>= (count gs) 2) (not touch?))
                    {:gs gs :of gof
                     :bands (for [[[a b] n] (sort-by (comp str key) (frequencies (keep (fn [{:keys [from to]}]
                                                                                         (let [a (gof from) b (gof to)]
                                                                                           (when (and a b (not= a b) (on a) (on b)) (vec (sort-by str [a b])))))
                                                                                       edges)))]
                              {:a a :b b :n n})})))]
        (reset! grounds-memo [[ps (:concepts kg) (:edges kg) (count ids)] v])
        v))))

(defn- grounds
  "The grounds `ground-shapes` gave (`g`): a disc each, its name and count over
   its top, and the bundled links between them — one faint band per pair of
   grounds, as wide as its links are many (Denis's mockup: «the links between
   groups merge into one faint band per pair»); a selection's own type's bands
   step back (`sel-kind`, CSS `.of-sel`)."
  [kg {:keys [gs bands]} sel-kind]
  (let [p (store/profile-of kg)
        c-of (into {} (map (juxt :kind :c) gs))]
    [:g.grounds {:aria-hidden true}
     ;; realized here: `pos` derefs `positions`, never inside a lazy seq (it would never re-render)
     (doall
     (for [{:keys [kind n held] [cx cy] :c r :r} gs
           :let [own? (not (#{::untyped ::other} kind))
                 c (or (when own? (:color (graph-type-style kg kind))) "var(--muted)")]]
       ^{:key (str kind)}
       [:g.ground {:data-group (case kind ::untyped "untyped" ::other "other" (str kind))}
        [:circle {:cx cx :cy cy :r r :style {:fill c}}]
        ;; a dragged member's faint tether back to its ground's rim
        (doall
         (for [id held :let [q (pos id)] :when q
               :let [dx (- (:x q) cx) dy (- (:y q) cy) d (js/Math.hypot dx dy)] :when (> d r)]
           ^{:key id} [:line.tether {:x1 (:x q) :y1 (:y q) :x2 (+ cx (* r (/ dx d))) :y2 (+ cy (* r (/ dy d)))}]))
        [:text.ground-name {:x cx :y (- cy r 20)}
         (case kind ::untyped (t :ui/ground-untyped) ::other (t :ui/ground-other) (profile/kind-label p kind))]
        [:text.ground-n {:x cx :y (- cy r 7)} (tn n [:ui/n-nodes-1 :ui/n-nodes-2 :ui/n-nodes-5])]]))
     (for [{:keys [a b n]} bands
           :let [[ax ay] (c-of a) [bx by] (c-of b) f #(.toFixed ^js % 1)]]
       ^{:key (str a "|" b)}
       [:path.band {:class (when (and sel-kind (or (= a sel-kind) (= b sel-kind))) "of-sel")
                    :d (str "M" (f ax) "," (f ay) "Q" (f (+ (/ (+ ax bx) 2) (* 0.12 (- by ay)))) "," (f (- (/ (+ ay by) 2) (* 0.12 (- bx ax))))
                            " " (f bx) "," (f by))
                    :style {:stroke-width (str "calc(" (min 14 (+ 1 (/ n 4))) "px * var(--ek, 1))")}}])]))

;; CROWDED TITLES (the calmer map): a title that would cover a more important
;; one's is left to hover or selection (`.crowd`), as the mockup's quiet — placed
;; greedily by `hood-marks` :scale. Once per publish of `positions` (never per tap)
(defonce ^:private crowd-memo (atom nil))

(defn- crowded
  [kg ids ps]
  (let [[k v] @crowd-memo]
    (if (and k (identical? (k 0) ps) (identical? (k 1) (:concepts kg)))
      v
      (let [scale (:scale @hood-marks)
            g (js/Map.)
            v (persistent!
               (reduce (fn [out id]
                         (if-let [q (pos id)]
                           (let [t (str (profile/shown (get-in kg [:concepts id]) :title))
                                 t (if (> (count t) 20) (subs t 0 20) t)
                                 hw (+ 4 (/ (label-w t 12) 2)) y (+ (:y q) (node-r id) 16)
                                 b #js [(- (:x q) hw) (- y 11) (+ (:x q) hw) (+ y 4)]]
                             (if (clear? g b) (do (grid-add! g b b) out) (conj! out id)))
                           out))
                       (transient #{})
                       (sort-by (juxt #(- (get scale % 0)) str) ids)))]
        (reset! crowd-memo [[ps (:concepts kg)] v])
        v))))

(defn map-view [kg]
  (r/create-class
   {:component-did-mount
    (fn [_] (mount-map! kg))
    :component-did-update
    (fn [this _] (mount-map! (second (r/argv this))))
    :reagent-render
    (fn [kg]
      ;; build-sim! reads the layout in did-update, outside the render: deref'd
      ;; here so a switch re-renders and lays out at once — not at the next
      ;; publish, which a cooling small graph no longer makes every tick
      (let [_ @layout-mode
            ;; the big graph's neighbourhood, ONCE a render (`hood` moves its centre and the window)
            hd (hood kg)]
      ;; the map's colour scheme is a graph property (Denis 2026-11-19); a
      ;; graph describing types defaults to the blueprint look
      [:div.map-wrap {:class (str "scheme-" (color-scheme kg))}
       [:div.map-tools [legend-btn] [layout-btn] [hide-included-btn] [fit-btn] [fullscreen-btn] [asof-btn] [filter-btn] [changeset-badge]]
       ;; backend mode: the graph's seed is on its way from the server
       (when (store/loading?) [:div.hood-note.graph-loading (t :ui/server-graphs-loading)])
       ;; a big graph says what part of it the map shows, and how to move;
       ;; the view bar (wiki/Views.md) is over every map — a scene's in place of the levels
       (let [{:keys [centre ids kind] :as h} hd
             home-hood? (and h (not kind))]
         ;; {}: a nil in the props' place is read as props, and the panel after it would move up a child and be made again
         [:<> {}
          (when home-hood?
            (if @level
              [level-note kg]
              [hood-note centre (count ids) (or (:total (store/window-of)) (count (:concepts kg)))
               (some-> (get-in kg [:concepts centre]) (profile/shown :title))]))
          [:div.map-left
           [asof-banner]
           ;; (not over an empty graph, nor in the past view: a scene is of the graph as it stands)
           (when (and (nil? @store/as-of) (or kind (seq (:concepts kg)))) [view-bar])
           ;; a view written as a query: its editor (opened from the bar or the Views menu)
           (when-let [q (and (nil? @store/as-of) @filters/query-open)] ^{:key (:text q)} [filters/query-panel (:text q) (:edit? q)])
           (when home-hood? [levels-crumb kg centre])
           (when (and (nil? @store/as-of) (or kind (seq (:concepts kg)))) [views-dd kg centre (and home-hood? (not @level))])]])
       [node-menu-view kg]
       ;; the past is for looking at: no tools that write
       (when (nil? @store/as-of) [rail])
       ;; (an empty scene is an empty map: the bar says why)
       (if (and (empty? (:concepts kg)) (empty? (:proposals kg)) (not (scene-kg? kg)))
         [:div.empty
          [icons/icon :graph "empty-ico"]
          ;; the ONLY screen with no tour (it needs a graph to point at), so
          ;; it has to explain itself in a sentence
          (cond
            (:ontology-graph? kg) [:<> [:h2.empty-t (t :ui/empty-onto-title)] [:p (t :ui/empty-onto-text)]]
            :else [:<> [:h2.empty-t (t :ui/empty-graph-title)] [:p (t :ui/empty-graph-text)]])
          [:div.btnrow
           [:button.primary {:on-click #(reset! show-new-concept true)}
            [icons/icon :plus] (t (:button (node-words kg)))]
           [:a.btn {:href "#/chat"} [icons/icon :chat] (t :ui/assistant)]]
          ;; kintale's «load demo» — three subjects, one per pitch (not on an
          ;; ontology's map: a demo is content, never a vocabulary)
          (when-let [ds (when-not (:ontology-graph? kg) (seq (demos-here)))]
            [:<>
             [:p.muted.empty-or (t :ui/empty-or)]
             [:div.demo-pick
              (for [[slug kt kb] ds]
                ^{:key slug}
                [:button.primary.demo-row {:on-click #(open-example! (schema/demo-id (name slug)))}
                 [:b (t kt)] [:span (t kb)]])]])]
         [:svg.graph {:width "100%" :height "calc(var(--vh) - 55px)"
                      ;; level of detail: counts only when zoomed in (or on hover /
                      ;; selection); far out, only the well-connected keep titles
                      :class (str (when-let [{:keys [w]} @vb]
                                    (let [k (/ w (max 1 @canvas-w))]
                                      (cond (> k 2.2) "lod-far" (> k 0.85) "lod-mid" :else "lod-near")))
                                  ;; the level's ground: where the map is, at a glance (a view: the system's)
                                  (when-not (scene/on?) (case (first @level) :galaxy " lvl-galaxy" :universe " lvl-universe" nil))
                                  ;; a selection on the map: CSS dims all but its neighbourhood (`.near`, `.edge.lit`)
                                  (when (and (not @level) (sel-focus kg (some-> hd :ids set))) " has-sel"))
                      ;; graph units per screen px — a «+N» chip's own scale (kept within reason far out)
                      :style (merge {"--chip-k" (when-let [{:keys [w]} @vb] (-> (/ w (max 1 @canvas-w)) (max 0.5) (min 2.5)))
                                     ;; a link's width: graph units at 1:1 and closer, never under its px far out
                                     "--ek" (when-let [{:keys [w]} @vb] (-> (/ w (max 1 @canvas-w)) (max 1) (min 8)))}
                                    ;; the blueprint's grid pans and zooms with the map (a cell 28 units, never under 14 px)
                                    (when-let [{:keys [cx cy w h]} @vb]
                                      (let [k (/ (or @canvas-w 900) (max 1 w))
                                            g (loop [g (* 28 k)] (if (< 0 g 14) (recur (* 2 g)) g))
                                            off #(str (- g (mod (* % k) g)) "px")]
                                        {"--grid" (str g "px") "--grid-x" (off (- cx (/ w 2))) "--grid-y" (off (- cy (/ h 2)))})))
                      :viewBox (when-let [{:keys [cx cy w h]} @vb]
                                 (str (- cx (/ w 2)) " " (- cy (/ h 2)) " " w " " h))
                      :on-pointer-down bg-down! :on-pointer-move bg-move!
                      :on-pointer-up bg-up! :on-pointer-cancel bg-up!}
          [:defs
           ;; slim arrowheads (Denis 2026-12-24: «a bit more elegant»): a narrow, slightly
           ;; concave head, 5 × 4 units on a 1.1-unit link — in stroke widths, so it
           ;; scales with its link (and the zoom); its tip at the path's end, solid on a
           ;; dashed link; the link's colour (a lit link's), its opacity (the path's own)
           (for [id ["arrow" "arrow-hi"]]
             ^{:key id}
             [:marker {:id id :viewBox "0 0 10 8" :refX 10 :refY 4 :markerUnits "strokeWidth"
                       :markerWidth 4.5 :markerHeight 3.6 :orient "auto-start-reverse"}
              [:path {:d "M0,0 L10,4 L0,8 L2.5,4 z"}]])]
          ;; a big graph's galaxy or universe instead of the star system
          (if (and @level (big? kg))
            [level-picture kg]
          (let [_ (boxes! kg (:ontology-graph? (store/kg)))   ; an ontology's map: boxes, before any node or edge asks
                ps @positions   ; deref: a publish re-renders (a tick only moves elements — draw-live!)
                marks (chat/pending-marks)
                ;; a big graph: only the neighbourhood is drawn
                shown (some-> hd :ids set)
                sf (sel-focus kg shown)
                cf (course-focus kg)
                sel (:sel sf)
                near (:ids sf #{})
                _ (reset! sel-now sel)
                ;; a course's reach: a link dims unless both its ends are in it
                reach (some-> (:closure cf) set (into (:targets cf)))
                ;; … and, while they fade (build-hood!), the topics leaving it
                drawn (when shown (into shown (filter (:concepts kg)) (keys ps)))
                hm (when shown @hood-marks)
                edges (if shown
                        (edges-among kg shown)
                        (remove #(= :grounded-in (:type %)) (:edges kg)))
                node-ids (if shown (filter drawn (keys (:concepts kg))) (keys (:concepts kg)))
                _ (reset! rank-now (ranked @hood-marks node-ids))
                _ (reset! crowd-now (if (or shown (:ontology-graph? kg)) #{} (crowded kg node-ids ps)))
                ;; a small data graph: each type's soft ground behind its nodes, the links
                ;; between two grounds bundled into one band per pair (`ground-shapes`)
                gr (when-not (or shown (:ontology-graph? kg)) (ground-shapes kg node-ids edges ps))
                gk (some->> (:gs gr) (map :kind) set)
                ;; a node's group (its type, «Untyped», «Other types»: `type-groups`)
                kind-of (if gr (:of gr) #(get-in kg [:concepts % :kind]))]
            ;; FAINTER LINKS when nothing is selected: on a dense map (more than two
            ;; links a node) fainter still; `quiet` — a busy map keeps only its top
            ;; titles at mid zoom (`ranked`); `bundled` — links between grounds as bands
            [:g.map-layer {:class (str (when (> (count edges) (* 2 (count node-ids))) "dense")
                                       (when (> (count node-ids) 40) " quiet")
                                       (when gr " bundled"))}
             (when gr [grounds kg gr (when sel (kind-of sel))])
             ;; the star system: faint orbits, an arc per relation with its count
             (when-let [[cx cy] (:centre hm)]
               (let [centre (:key hm)
                     open-arcs (:arcs (opened-of centre))
                     ;; an arc's «+M» opens `open-step` more of its planets, «−» folds it back to `arc-cap`
                     btn (fn [cls x y dy label title act]
                           [:text {:class cls :x x :y y :dy dy :role "button" :tab-index 0 :aria-label title
                                   :on-pointer-down #(.stopPropagation %) :on-pointer-up #(.stopPropagation %)
                                   :on-key-down #(when (= "Enter" (.-key %)) (.stopPropagation %) (act))
                                   :on-click #(do (.stopPropagation %) (act))}
                            [:title title] label])]
                 [:g.ego {:key centre :style {:font-size (:font hm)}}
                  (for [r (:orbits hm)] ^{:key r} [:circle.ego-orbit {:cx cx :cy cy :r r}])
                  (for [{:keys [key d lx ly label n more mx my]} (:arcs hm)]
                    ^{:key key}
                    [:g.ego-arc
                     [:path {:d d}]
                     [:text.ego-arc-label {:x lx :y ly} (str label " · " n)]
                     (when (pos? more)
                       (btn "ego-more" mx my 0 (str "+" more) (t :ui/ego-more {"{n}" more}) #(open! centre :arcs key)))
                     (when (contains? open-arcs key)
                       (btn "ego-more ego-less" mx my (if (pos? more) "1.3em" 0) "−" (t :ui/fold-back) #(open! centre :arcs key true)))])]))
             ;; a star system: the links that hold it (star — planet — moon) drawn,
             ;; the ones across it faint — they crossed it every which way
             (let [h hd
                   tree (when shown (or (:tree h) (when-let [par (or (:parent h) (when-not (:kind h) {}))] (set (map (fn [[k v]] #{k v}) par)))))]
               (for [e edges
                     :let [{:keys [from to]} e
                           on-sel? (and sel (or (= sel from) (= sel to)))]]
                 ^{:key (str e)} [edge-line e (cond on-sel? :lit
                                                    ;; (a selection dims the rest in CSS: `has-sel`)
                                                    (or (and reach (not (and (reach from) (reach to))))
                                                        (and tree (not (tree #{from to})))) :dim)
                                  ;; between two grounds: drawn as their band unless lit (CSS `.bundled`)
                                  (and gk (not= (kind-of from) (kind-of to)) (gk (kind-of from)) (gk (kind-of to)))]))
             ;; a proposed link, dashed like a ghost topic (a merge file's or the chat's)
             (for [[k p] (:proposals kg) :when (= :edge (:of p))]
               ^{:key (str k)} [edge-line (assoc p :ghost? true) false])
             (for [id node-ids] ^{:key id} [node kg id cf (get marks id) (= id sel) (contains? near id)])
             ;; the selected node's whole title, drawn on top of its neighbours'
             ;; labels — re-ordering the nodes instead moved the tapped one mid-tap
             ;; and swallowed the click that completes a link
             (let [sel (focus-root)]
               (when-let [p (and sel (not (box-now sel)) (pos sel))]
                 (let [dy (+ 16 (node-r sel))]
                 [:text.node-label.sel-label {:x (:x p) :y (+ (:y p) dy) :data-dy dy :pointer-events "none"
                                              :ref (el-ref edge-els :sel-label [sel sel "sel"])}
                  (some-> (get-in kg [:concepts sel]) (profile/shown :title))])))
             ;; the relations' names ON DEMAND (the calmer map, 2026-12-23): only the
             ;; selected node's links (and an open link's), placed clear of nodes and
             ;; titles in the top layer (`place-edge-labels`; Denis 2026-12-04: under
             ;; the nodes «publishes to» read «ishes to»); any other while its link or
             ;; an end is hovered, at its middle
             (do
               (let [sel (focus-root) eo @edge-open
                     lit? (fn [{:keys [from type to]}] (or (= sel from) (= sel to) (= eo [from type to])))
                     labelled (mapv (fn [e] [e (edge-label kg (:type e))]) edges)
                     spots (place-edge-labels kg node-ids (filterv (comp lit? first) labelled) hm sel)]
                 [:g.edge-labels
                  (for [[e label] labelled
                        :let [l? (lit? e)]]
                    ^{:key (str "lbl" e)} [edge-text e label (let [[at crowded?] (get spots (label-key e))] [at (or crowded? (not l?))]) l?])]))]))
          (when-not (or @level (scene-kg? kg))
            (for [g (filter #(= :concept (:of (val %))) (:proposals kg))]
              ^{:key (key g)} [ghost-node g]))])]))}))

;; --- forms ------------------------------------------------------------------

(defn- slug [s]
  ;; the letters fold/tokens keeps (Latin-1 + Latin Extended, Greek,
  ;; Cyrillic): «[a-zа-яё]» dropped ä ö ü ß — «Größe» and «Grüße» were one
  ;; id, «gr-e» (review 2026-10-16 A6). No `u` flag in CLJS regex literals.
  (-> s str/lower-case
      (str/replace #"[^0-9a-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F\u0370-\u03FF\u0400-\u04FF]+" "-")
      (str/replace #"(^-|-$)" "")))

(defn- fresh-id
  "`(slug title)`, or `prefix-<time>` when the title has no letters slug
   keeps; suffixed -2, -3 … past the ids in `taken`."
  [title prefix taken]
  (let [base (not-empty (slug title))
        base (or base (str prefix "-" (.toString (js/Date.now) 36)))]
    (first (remove taken (cons base (map #(str base "-" %) (iterate inc 2)))))))

;; the first focus of what just appeared; `autofocus`, as a dialog reads it when it opens (overlay/dialog)
(defn- focus! [el] (when el (.setAttribute el "autofocus" "") (.focus el)))

(defn- fresher
  "A new node's id maker for one write of several nodes: (fn [title parent-id])
   → `fresh-id` of «parent title» past every id of `kg` and those it made."
  [kg & [made]]
  (let [taken (atom (into (set (keys (:concepts kg))) made))]
    (fn [title parent]
      (let [id (fresh-id (str parent " " title) "t" @taken)] (swap! taken conj id) id))))

(defn- node-type-select
  "The model names its node types: the author picks one. Nothing is picked for her
   (novice walk 2026-12-05: on a phone her service silently became the first
   type, a queue): «Choose a type…» until she does; `need` — she pressed Add
   without one."
  [kind need]
  (let [p (store/profile)]
    [:select.node-type {:value (if @kind (name @kind) "") :class (when @need "need") :aria-label (t :ui/type-word)
                        :on-change #(do (reset! need false) (reset! kind (keyword (.. % -target -value))))}
     (when-not @kind [:option {:value "" :disabled true} (t :ui/pick-type)])
     (for [nt (profile/node-types p)]
       ^{:key (:id nt)} [:option {:value (name (:id nt))} (profile/shown nt :label)])]))

;; the type last added in each graph, on this device — the add dialog starts on it
(def ^:private last-type-key "loretile-last-type")
(defonce ^:private last-types
  (atom (try (js->clj (js/JSON.parse (or (.getItem js/localStorage last-type-key) "{}"))) (catch :default _ {}))))
(defn- remember-type! [k]
  (swap! last-types assoc @store/current (name k))
  (store/write! last-type-key (js/JSON.stringify (clj->js @last-types))))

(defn- default-kind
  "The kind a new node starts with: an ontology graph's one kind (a type);
   in a data graph the type last added there, if the model still has it —
   else none, to be chosen."
  []
  (let [p (store/profile)]
    (cond (:ontology-graph? (store/kg)) (:id (first (profile/node-types p)))
          :else (let [k (get @last-types @store/current)]
                  (some #(when (= k (name (:id %))) (:id %)) (profile/node-types p))))))

(defn- type-word
  "A type's label as the object of «Добавить …» (`:ui/add-of-type`): the first
   letter lower-cased, except in German (nouns keep it) and in an acronym
   («API»); in Russian one word in -а/-я takes the accusative («Добавить
   команду»), a phrase is quoted rather than declined."
  [label]
  (let [l (str label)
        w (if (or (= :de @i18n/locale) (< (count l) 2) (not= (subs l 1 2) (str/lower-case (subs l 1 2))))
            l
            (str (str/lower-case (subs l 0 1)) (subs l 1)))
        stem (subs w 0 (max 0 (dec (count w))))]
    (cond (not= :ru @i18n/locale) w
          (re-find #"\s" w) (str "«" l "»")
          (re-find #"[а-яё]а$" w) (str stem "у") ; i18n-ignore (Russian grammar, not a UI string)
          (re-find #"[а-лн-яё]я$" w) (str stem "ю") ; i18n-ignore
          :else w)))

(defn- node-words
  "The add dialog speaks the graph's language: a type in an ontology graph,
   a topic where the graph has a course or questions, else a node."
  [kg]
  (cond (:ontology-graph? kg) {:heading :ui/new-type-heading :name :ui/type-name-placeholder :def :ui/type-def-placeholder :button :ui/type-word}
        (= :learning (fold/graph-kind kg)) {:heading :ui/new-topic-heading :name :ui/topic-name-placeholder :def :ui/definition-placeholder :button :ui/topic}
        :else {:heading :ui/new-node-heading :name :ui/node-name-placeholder :def :ui/node-def-placeholder :button :ui/node-word}))

(defn- focus-field!
  "The add dialog's input for field `n` focused (a list of choices: its first box)."
  [n]
  (when-let [el (some->> (js/document.querySelector (str ".modal .field-name[data-field=\"" (js/CSS.escape n) "\"]"))
                         .-htmlFor (.getElementById js/document))]
    (.focus (or (.querySelector el "input,select,button") el))))

(defn new-concept-form
  "The add dialog. A typed graph's node is created whole (novice walk
   2026-12-05: a «Сервис» was refused for the slug and tier it never asked
   for): once a type is chosen, its REQUIRED fields (inherited ones too,
   `typing/describe`) as the popup's form, held here (fields/held) and written
   with the title in ONE `node-set`. Add with one empty or wrong does not write: an
   alert sums up which are missing and which are wrong (each field's own
   words stay under it) and the first is focused. The optional fields wait in the new node's
   popup, which opens on success. Values are kept by field name across a type
   switch and through a refusal. Its OWNED PARTS and link-ruled REFERENCES
   (loretile.parts: sub-forms, pickers) are filled here too and written with
   it — the node, its parts and every edge as ONE change (`ops/accept-whole`);
   a part short of its fields or a relation short of its min stops Add, said
   in place and summed up."
  []
  ;; a graph never written, on no model, is written now: on the Learning model
  (sync/start-unwritten! @store/current)
  (let [title (r/atom "") definition (r/atom "") kind (r/atom (default-kind)) need (r/atom false)
        tried (r/atom nil)
        ;; the fields' values, parts and references (loretile.parts' item)
        whole (r/atom (parts/item @kind))
        flat (r/atom false)   ; a type's wizard set aside: «All on one page»
        gid @store/current
        ;; read from the atoms at the moment asked — a click comes right after the
        ;; blur that put its field's value, before any re-render
        now (fn []
              (let [kg (store/kg) p (store/profile) k @kind
                    typed? (not (:ontology-graph? kg))
                    dp (fold/defined kg)
                    req (when (and typed? k (typing/checked? dp k))
                          (filterv :required (:fields (typing/describe dp k))))
                    names (map :name req)
                    props (select-keys (:props @whole) names)]
                {:kg kg :p p :k k :typed? typed? :req req :props props
                 ;; what stops Add: the values held, and what is typed over them
                 :stops (when (seq req) (fields/with-typed (select-keys (typing/node-problems dp {:kind k :properties props} false) names) (:whys @whole) names))}))]
    ;; another type remounts the fields (keyed by it): they show the held values, judged afresh —
    ;; the name, description and same-named values go with it (a wizard's item too)
    (add-watch kind ::item #(when (not= %3 %4) (swap! whole (fn [w] (assoc (parts/item %4) :title @title :definition @definition :props (:props w))))))
    (fn []
      (let [{:keys [kg p k typed? req props stops]} (now)
            tried? (and (some? k) (= k @tried))]
      [:div.form
       [:h3 [icons/icon :plus] (t (:heading (node-words kg)))]
       [error-banner true]
       (when-not (:ontology-graph? kg) [node-type-select kind need])
       (when @need [:p.need-type {:role "alert"} (t :ui/pick-type-first)])
       (if-let [pages (when (and typed? k (not @flat)) (wizard/pages (fold/defined kg) k))]
         ;; a type with a WIZARD: its form walked in pages (loretile.wizard-card) — the
         ;; same item, the same ONE change on submit
         (let [dp (fold/defined kg)]
           ^{:key (str "wz-" k)}
           [wizard-card/card {:st whole :pages pages :p dp :kind k :graph @store/current :title? true :relations? true
                              :fields req :all-fields (:fields (typing/describe dp k))
                              :draft (str "type " @store/current " " (typing/key-name k))
                              :on-cancel #(reset! show-new-concept false)
                              :on-flat #(let [w (swap! whole fields/settled)] (reset! title (:title w)) (reset! definition (str (:definition w))) (reset! flat true))
                              :submits [{:label (t :ui/add-of-type {"{type}" (type-word (profile/kind-label p k))})
                                         ;; the wizard asked the server which pages apply first: the graph may be gone, or another open
                                         :on-submit (fn [it]
                                                      (when-let [kg (when (store/append-to? gid) (store/kg))]
                                                        (let [tt (str/trim (:title it)) id (fresh-id tt "t" #{})]
                                                        (store/after! (store/append! (ops/accept-whole (parts/tree-of it id (fresher kg [id]))))
                                                                      #(when (nil? %)
                                                                         (remember-type! k)
                                                                         (snack! (t :ui/topic-added {"{title}" tt}))
                                                                         (reset! show-new-concept false)
                                                                         (goto! (str "#/c/" (js/encodeURIComponent id)))
                                                                         true)))))}]}])
       [:<>
       ;; semi-controlled (CLAUDE.md gotcha): the map redraws every physics tick,
       ;; and a controlled field dropped keystrokes («Фильтры WHERE» → «иe»);
       ;; the form unmounts on save, so a reopen starts empty
       [:input {:placeholder (t (:name (node-words kg))) :default-value @title :ref focus!
                :on-change #(reset! title (.. % -target -value))}]
       [:textarea {:placeholder (t (:def (node-words kg))) :default-value @definition
                   :on-change #(reset! definition (.. % -target -value))}]
       (when (seq req)
         ^{:key (str k)} [fields/held req whole [] (when tried? (:fields stops)) {:scope ::new-node}])
       ;; its parts and references (typed ontologies, loretile.parts)
       (when (and typed? k)
         ^{:key (str "parts-" k)} [parts/links-editor {:st whole :path [] :depth 1 :tried? tried? :p (fold/defined kg)}])
       ;; a SUMMARY: each field's own words are under it (novice walk 2026-12-05)
       (when-let [w (when tried? (fields/stops-line req stops))] [:p.need-type {:role "alert"} w])
       ;; and what of its parts and references is not whole (each said in place too)
       (when tried?
         (when-let [w (parts/summary (fold/defined kg) @whole)] [:p.need-type.parts-summary {:role "alert"} w]))
       [:div.row
        [:button.primary
         {:on-click (fn [_]
                      (fields/commit-typed!)
                      ;; «added» only when it was: a refused id or a full
                      ;; storage keeps the form and what was typed in it
                      (let [{:keys [kg k typed? req props stops]} (now)
                            bad (some #(when (some (fn [m] (contains? m (:name %))) (vals stops)) %) req)
                            part-bad (when (and typed? k) (seq (parts/blocking (fold/defined kg) @whole)))]
                      (cond
                        (and typed? (nil? k)) (do (reset! need true) (some-> (js/document.querySelector ".modal select.node-type") .focus))
                        bad (do (reset! tried k) (focus-field! (:name bad)))
                        part-bad (do (reset! tried k) (r/after-render #(parts/focus-first-problem! ".modal")))
                        (seq @title)
                        (let [tt @title id (fresh-id tt "t" #{})
                              node (cond-> {:id id :title tt :definition @definition}
                                     k (assoc :kind k)
                                     (seq props) (assoc :properties props))]
                          (store/after! (store/append! (if (seq (:links @whole))
                                                         ;; the node, its parts and every edge: ONE change
                                                         (ops/accept-whole (parts/tree-of (assoc @whole :title tt :definition @definition :props props)
                                                                                          id (fresher kg [id])))
                                                         (ops/accept-node node)))
                                        #(when (nil? %)
                                           (when typed? (remember-type! k))
                                           (snack! (t :ui/topic-added {"{title}" tt}))
                                           (reset! show-new-concept false)
                                           ;; the optional fields are in its popup
                                           (when (seq req) (goto! (str "#/c/" (js/encodeURIComponent id))))))))))}
         ;; the button names the type it adds («Добавить сервис»)
         (if (and typed? k)
           (t :ui/add-of-type {"{type}" (type-word (profile/kind-label p k))})
           (t :ui/add))]
        [:button {:on-click #(reset! show-new-concept false)} (t :ui/cancel)]]])]))))

;; --- editing (kintale's pencil): every entity edits IN PLACE and writes a
;; version-created event — never a re-accept (the guard refuses that)

(defonce ^:private last-field
  ;; the field of the page the focus was in last: a pressed button takes the focus
  (let [at (atom nil)]
    (.addEventListener js/document "focusin" (fn [^js e] (when (.matches (.-target e) "input, textarea, select") (reset! at (.-target e)))))
    at))

(defn- send-form!
  "The write of a form that waits for the server's yes, on the press `e`:
   `write!` closes the form once stored, else answers the refusal. ONE at a time:
   until then the form takes no press and no typing (`inert`; it looks so after
   600 ms, as «Saving…» comes — app.css). Refused or no connection, it is open
   again as typed, the focus in the field it was in."
  [^js e write!]
  (let [^js button (.-currentTarget e) ^js form (.closest button ".form")]
    (when-not (.-inert form)
      (set! (.-inert form) true)
      (p/finally (p/do (write!))
                 (fn [refused thrown]
                   (when (or refused thrown)
                     (set! (.-inert form) false)
                     (let [now js/document.activeElement ^js field @last-field]
                       ;; (elsewhere meanwhile: it stays there)
                       (when (or (= now js/document.body) (.contains form now))
                         (.focus (if (.contains form field) field button))))))))))

(defn- add-once!
  "The write of `x`, a new one in the graph's `class` (`op`: its change). Its id is
   made when its form opens, so a second press, after an answer that never came,
   makes no second one; and what the graph holds already as it is here is a yes."
  [class x op]
  (when-not (= x (select-keys (get-in (store/kg) [class (:id x)]) (keys x)))
    (store/append! op)))

(defn- version!
  "An edit form's write (by `send-form!`): the form (`open`) closes once it is stored; a refusal
   or no connection leaves it as typed. The answer."
  [id change payload open]
  (store/after! (store/append! (ops/edit id payload change))
                #(or % (do (snack! (t :ui/saved)) (reset! open false)))))

(defn- edit-btn [open]
  [:button.rbtn.sm.pt-edit {:title (t :ui/edit) :aria-label (t :ui/edit)
                            :on-click #(swap! open not)}
   [icons/icon :pencil]])

(defn- material-check
  "A change of MEANING versus a typo — the editor declares it (Data Model:
   declared, not computed). A material change waits for the next publication;
   a patch reaches pinned learners at once."
  [material]
  [:label.check [:input.material {:type "checkbox" :checked @material
                                  :on-change #(reset! material (.. % -target -checked))}]
   " " (i18n/tk (fold/graph-kind (store/kg)) :ui/material-change)])

(defn- unshown
  "An edit's texts `d` of node `c` with each one left as shown (its shipped
   translation, profile/shown) back to the stored text: only what the person
   CHANGED is written (fold/own-words drops the translations of that alone)."
  [c d]
  (reduce (fn [d k] (cond-> d (and (contains? d k) (= (get d k) (str (profile/shown c k))) (not= (get d k) (str (get c k)))) (assoc k (get c k))))
          d [:title :definition]))

(defn- concept-edit-form [c open]
  (let [d (r/atom (assoc (select-keys c [:title :definition :kind]) :title (profile/shown c :title) :definition (profile/shown c :definition)))
        material (r/atom false)]
    (fn [c open]
      [:div.form.edit
       ;; semi-controlled (the gotcha in CLAUDE.md): nothing else writes these
       [:input {:default-value (:title @d) :placeholder (t (:name (node-words (store/kg)))) :ref focus!
                :on-change #(swap! d assoc :title (.. % -target -value))}]
       [:textarea {:default-value (:definition @d) :placeholder (t (:def (node-words (store/kg))))
                   :on-change #(swap! d assoc :definition (.. % -target -value))}]
       (let [p (store/profile)]
         [:select.node-type {:value (name (or (:kind @d) (:id (first (profile/node-types p)))))
                             :on-change #(swap! d assoc :kind (keyword (.. % -target -value)))}
          (for [nt (profile/node-types p)]
            ^{:key (:id nt)} [:option {:value (name (:id nt))} (profile/shown nt :label)])])
       ;; the compliance payoff: a change of MEANING flags the topic for
       ;; review downstream; a typo does not — a course's notion, absent elsewhere
       (when (let [kg (store/kg)] (or (fold/material? kg (:id c)) (fold/coursed? kg)))
         [:label.check [:input {:type "checkbox" :checked @material
                                :on-change #(reset! material (.. % -target -checked))}]
          " " (i18n/tk (fold/graph-kind (store/kg)) :ui/material-change)])
       [:div.row
        [:button.primary {:on-click (fn [e]
                                      (when (seq (:title @d))
                                        (send-form! e #(version! (:id c) (if @material :material :patch) (unshown c @d) open))))}
         (t :ui/save)]
        [:button {:on-click #(reset! open false)} (t :ui/cancel)]]])))

(defn- object-edit-form [o open]
  (let [d (r/atom (select-keys o [:text :kind :level])) material (r/atom false)]
    (fn [o open]
      [:div.form.edit
       [:textarea {:default-value (:text @d) :ref focus!
                   :on-change #(swap! d assoc :text (.. % -target -value))}]
       [:p.muted.marks-hint (t :ui/marks-hint)]
       [:div.row
        [:select {:value (name (:kind @d)) :on-change #(swap! d assoc :kind (keyword (.. % -target -value)))}
         (for [k [:explanation :worked-example :diagram :video :audio :interactive :reading]]
           ^{:key k} [:option {:value (name k)} (i18n/enum-label "okind" k)])]
        [:select {:value (name (:level @d)) :on-change #(swap! d assoc :level (keyword (.. % -target -value)))}
         (for [l [:novice :apprentice :professional]]
           ^{:key l} [:option {:value (name l)} (i18n/enum-label "level" l)])]]
       [material-check material]
       [:div.row
        [:button.primary {:on-click (fn [e] (send-form! e #(version! (:id o) (if @material :material :patch) @d open)))}
         (t :ui/save)]
        [:button {:on-click #(reset! open false)} (t :ui/cancel)]]])))

(defn- exercise-error-view [err]
  (when err
    [:pre.ex-out.err {:class (when (ex/prose-error? err) "prose")} (ex/error-text err)]))

(def ^:private runtimes
  ;; language names are names, not copy: the same in every locale
  [[:python "Python"] [:pglite "SQL (Postgres)"]])

(defn- exercise-edit-form
  "An exercise's pencil edits what an author fixes in place — the task text
   and the reference solution. Setup and grading options ride along
   untouched; the choice-question form below would have erased them."
  [i open]
  (let [spec (:spec i) stem (r/atom (:stem spec)) sol (r/atom (:solution spec)) test (r/atom (:test spec))
        checking (r/atom false) err (r/atom nil) material (r/atom false)]
    (fn [i open]
      [:div.form.edit
       [:input {:default-value @stem :ref focus! :on-change #(reset! stem (.. % -target -value))}]
       [:textarea.ex-code {:default-value @sol :rows 4 :spell-check false :placeholder (t :ui/exercise-solution)
                           :on-change #(reset! sol (.. % -target -value))}]
       (when (= :assert (ex/check-kind spec))
         [:textarea.ex-code.ex-test {:default-value @test :rows 3 :spell-check false
                                     :placeholder (t :ui/exercise-test-placeholder)
                                     :on-change #(reset! test (.. % -target -value))}])
       [exercise-error-view @err]
       [material-check material]
       [:div.row
        [:button.primary {:on-click (fn [e]
                                      (send-form! e (fn []
                                      (reset! checking true) (reset! err nil)
                                      (let [spec' (cond-> (assoc spec :stem @stem :solution @sol)
                                                    (= :assert (ex/check-kind spec)) (assoc :test @test))]
                                        (-> (ex/check-solution! spec')
                                            (p/then (fn [{:keys [error schema] :as res}]
                                                      (if error
                                                        (reset! err res)
                                                        (version! (:id i) (if @material :material :patch)
                                                                  {:spec (cond-> spec' schema (assoc :schema schema))} open))))
                                            (p/finally #(reset! checking false)))))))}
         (if @checking (t :ui/exercise-checking) (t :ui/save))]
        [:button {:on-click #(reset! open false)} (t :ui/cancel)]]])))

(defn- new-rows [options] (mapv (fn [s] {:id (str (random-uuid)) :text s}) options))

(defn- rows->choice
  "Option rows → {:options :key}, or nil while the question cannot be
   answered: at least two options, all different, the marked one filled."
  [rows right]
  (let [rs (keep (fn [{:keys [id text]}] (let [s (str/trim (str text))] (when (seq s) [id s]))) rows)
        opts (mapv second rs)
        k (first (keep-indexed (fn [i [id _]] (when (= id right) i)) rs))]
    (when (and (>= (count opts) 2) (apply distinct? opts) k)
      {:options opts :key k})))

(defn- option-rows
  "A choice question's options as rows: the radio marks the right one, ×
   removes a row, «+ вариант» adds one (UX review 2026-10-02 #2 — options
   typed with «;» and the answer as a number saved wrong keys silently).
   `rows` [{:id :text}], `right` the right row's :id. Semi-controlled
   inputs, keyed by row id (a controlled input here drops keystrokes)."
  [rows right]
  (let [grp (str "opts-" (random-uuid))]
    (fn [rows right]
      [:div.opt-rows
       (for [{:keys [id text]} @rows]
         ^{:key id}
         [:div.opt-row
          [:input.opt-right {:type "radio" :name grp :checked (= id @right)
                             :title (t :ui/option-right) :aria-label (t :ui/option-right)
                             :on-change #(reset! right id)}]
          [:input.opt-text {:default-value text :placeholder (t :ui/option-placeholder)
                            :on-change (fn [e] (let [v (.. e -target -value)]
                                                 (swap! rows (fn [rs] (mapv #(if (= id (:id %)) (assoc % :text v) %) rs)))))}]
          (when (> (count @rows) 2)
            [:button.opt-x {:title (t :ui/remove) :aria-label (t :ui/remove)
                            :on-click (fn [_] (swap! rows (fn [rs] (vec (remove #(= id (:id %)) rs))))
                                        (when (= id @right) (reset! right nil)))} "×"])])
       [:button.opt-add {:on-click #(swap! rows conj {:id (str (random-uuid)) :text ""})}
        [icons/icon :plus] (t :ui/option-add)]
       (when-not (rows->choice @rows @right) [:p.muted.opt-hint (t :ui/option-hint)])])))

(defn- choice-edit-form [i open]
  (let [cloze? (= :cloze (:kind i))
        spec (:spec i)
        stem (r/atom (or (:stem spec) (:text spec) ""))
        rows (r/atom (new-rows (:options spec)))
        right (r/atom (:id (get @rows (or (:key spec) 0))))
        key* (r/atom (str (:key spec)))
        material (r/atom false)]
    (fn [i open]
      [:div.form.edit
       [:input {:default-value @stem :ref focus! :on-change #(reset! stem (.. % -target -value))}]
       (if cloze?
         [:input {:default-value @key* :placeholder (t :ui/answer-placeholder)
                  :on-change #(reset! key* (.. % -target -value))}]
         [option-rows rows right])
       [material-check material]
       [:div.row
        [:button.primary
         {:disabled (and (not cloze?) (nil? (rows->choice @rows @right)))
          :on-click (fn [e]
                      (send-form! e #(version! (:id i) (if @material :material :patch)
                                               {:spec (if cloze?
                                                        {:text @stem :key @key*}
                                                        (merge {:stem @stem} (rows->choice @rows @right)))} open)))}
         (t :ui/save)]
        [:button {:on-click #(reset! open false)} (t :ui/cancel)]]])))

(defn- item-edit-form [i open]
  (if (= :exercise (:kind i))
    [exercise-edit-form i open]
    [choice-edit-form i open]))

(defn- editable
  "Row wrapper: the pencil toggles the row's edit form in place."
  [form entity]
  (let [open (r/atom false)]
    (fn [form entity & body]
      (into [:<>
             (when @open [form entity open])]
            (when-not @open
              (conj (vec body) [edit-btn open]))))))

(defn edge-label
  "A relation's label in the UI: the model's own words; `inverse?` = read
   from the receiving end."
  ([kg type] (edge-label kg type false))
  ([kg type inverse?]
   (let [p (fold/profile kg)]
     (cond
       ;; the one relation every profile shares is the dictionary's, not the file's
       (= :grounded-in type) (t (if inverse? :ui/edge-grounds :ui/edge-grounded-in))
       ;; the two that build a model's shared fields: words, never their ids
       (= :implements type) (t (if inverse? :ui/edge-implemented-by :ui/edge-implements))
       (= :extends type) (t (if inverse? :ui/edge-extended-by :ui/edge-extends))
       :else (profile/label p type inverse?)))))

(defn- offered-relations
  "What the chooser lists for from → to: the relations whose node types fit
   these two endpoints, the ordering one first."
  [kg from to]
  (let [p (fold/profile kg)
        ord (profile/ordering-relation p)
        kind-of #(get-in kg [:concepts % :kind])]
    (sort-by #(if (= ord %) 0 1)
             (for [r (profile/relations p)
                   :when (and (not= :grounded-in (:id r))
                              (profile/fits? p (:id r) (kind-of from) (kind-of to)))]
               (:id r)))))

(defn- new-relation-row
  "In an ontology graph: draw type A → type B and name a new relation; its
   words live on the edge (wiki/Property-Graph.md)."
  [from to]
  (let [label (r/atom "") inverse (r/atom "")]
    (fn [from to]
      [:div.new-relation
       [:input.new-relation-label {:placeholder (t :ui/new-relation-placeholder) :default-value ""
                                   :on-change #(reset! label (.. % -target -value))}]
       [:input.new-relation-inverse {:placeholder (t :ui/rel-inverse-placeholder) :default-value ""
                                     :on-change #(reset! inverse (.. % -target -value))}]
       [:button.primary.new-relation-add
        {:on-click (fn [_]
                     (let [l (str/trim @label) id (keyword (slug l))]
                       (when (seq (name id))
                         (link-written! #(store/append!
                                         {:ev/type :change
                                          :ops [[:edge-set from id to (cond-> {:label l}
                                                                        (seq (str/trim @inverse)) (assoc :inverse (str/trim @inverse)))]]})))))}
        (t :ui/add)]])))

(defn- link-written!
  "The link dialog's write (`write!` → its answer): it closes once stored; a
   refusal or no connection keeps it open, the reason inside it. One write
   at a time (a second tap meanwhile is ignored)."
  [write!]
  (when-not (:busy @link-draft)
    (let [draft (swap! link-draft assoc :busy true)]
      (store/after! (write!) #(if (nil? %)
                              (do (snack! (t :ui/link-added)) (when (= draft @link-draft) (reset! link-draft nil)))
                              (when (= draft @link-draft) (swap! link-draft dissoc :busy)))))))

(defn edge-type-chooser [kg]
  (when-let [{:keys [from to]} @link-draft]
    (let [t* (fn [id] (or (some-> (get-in kg [:concepts id]) (profile/shown :title)) id))
          offered (offered-relations kg from to)]
      [dialog {:class "modal" :label (str (t :ui/new-link) ": «" (t* from) "» → «" (t* to) "»") :on-close #(reset! link-draft nil)}
       [:div.form
        [:h3 [icons/icon :link] (str " «" (t* from) "» → «" (t* to) "»")]
        [error-banner true]
        (when (and (empty? offered) (not (:ontology-graph? kg))) [:p.muted (t :ui/no-relation-fits)])
        ;; an ontology graph names its relations as they are drawn
        (when (:ontology-graph? kg) [new-relation-row from to])
        (for [edge-t offered]
          ^{:key edge-t}
          [:button.edge-btn
           {:on-click (fn [_]
                        (link-written! #(store/append! (ops/accept-edge {:from from :to to :type edge-t :provenance :authored}))))}
           (edge-label kg edge-t)])
        [:button {:on-click #(reset! link-draft nil)} (t :ui/cancel)]]])))

(defn- parse-tags [s]
  (set (remove str/blank? (map str/trim (str/split (or s "") #"[,;\s]+")))))

(defn- known-audiences [kg]
  (sort (into #{} (mapcat :audience) (vals (:objects kg)))))

(defn src-href [src-id anchor]
  (str "#/src/" (js/encodeURIComponent src-id) (when (seq anchor) (str "?a=" anchor))))

(defn- object-label [o]
  (let [s (fold/plain-text (or (:text o) ""))]
    (str (i18n/enum-label "okind" (:kind o)) " · " (if (> (count s) 40) (str (subs s 0 40) "…") s))))

(defn- object-links
  "Links from this object to others on its topic (2026-10-07, after Онто's
   typed relations): «example of», «simpler version of», «read after». The
   learner's topic card reads in that order. Chips with ×; + opens a form."
  [kg o]
  (let [open (r/atom false) typ (r/atom :example-of) target (r/atom nil)]
    (fn [kg o]
      (let [mine (filter #(= (:id o) (:from %)) (:object-links kg))
            others (remove #(= (:id %) (:id o)) (fold/concept-objects kg (:concept-id o)))]
        [:div.lo-links
         (for [l (sort-by (juxt :type :to) mine)
               :let [to (get-in kg [:objects (:to l)])]
               :when (= :active (:status to))]
           ^{:key (str (name (:type l)) (:to l))}
           [:span.chip.lo-link (i18n/enum-label "olink" (:type l)) ": " (object-label to)
            [guarded-x [:object-link (:from l) (:type l) (:to l)] (ops/unlink-objects l)]])
         (when (seq others)
           (if-not @open
             [:button.lo-link-add {:on-click #(do (reset! target (:id (first others))) (reset! open true))}
              [icons/icon :link] (t :ui/link-add)]
             [:div.row.lo-link-form
              [:select.lo-link-type {:value (name @typ) :on-change #(reset! typ (keyword (.. % -target -value)))}
               (for [k [:example-of :simpler-of :follows]]
                 ^{:key k} [:option {:value (name k)} (i18n/enum-label "olink" k)])]
              [:select.lo-link-target {:value (or @target "") :on-change #(reset! target (.. % -target -value))}
               (for [x others] ^{:key (:id x)} [:option {:value (:id x)} (object-label x)])]
              [:button.primary {:on-click (fn [_]
                                            (store/after! (store/append! (ops/link-objects {:from (:id o) :to @target :type @typ}))
                                                          #(when (nil? %) (reset! open false))))}
               (t :ui/link-save)]
              [:button {:on-click #(reset! open false)} (t :ui/cancel)]]))]))))

(defn add-object-form [kg concept-id]
  (let [open (r/atom nil)   ; the new one's id while the form stands (`add-once!`)
        text (r/atom "") kind (r/atom :explanation) level (r/atom :apprentice)
        audience (r/atom "") source (r/atom "") anchor (r/atom "")]
    (fn [kg _]
      (if-not @open
        [:button.addbtn {:on-click #(reset! open (str "o-" (random-uuid)))} [icons/icon :plus] (t :ui/learning-object)]
        [:div.form
         [:div.row
          [:select {:value (name @kind) :on-change #(reset! kind (keyword (.. % -target -value)))}
           ;; object kinds, not item kinds: "ikind" showed raw English tokens
           (for [k [:explanation :worked-example :diagram :reading]]
             ^{:key k} [:option {:value (name k)} (i18n/enum-label "okind" k)])]
          [:select {:value (name @level) :on-change #(reset! level (keyword (.. % -target -value)))}
           (for [l [:novice :apprentice :professional]]
             ^{:key l} [:option {:value (name l)} (i18n/enum-label "level" l)])]]
         ;; for whom — open role tags; datalist offers what the namespace already uses
         ;; semi-controlled (CLAUDE.md gotcha): controlled, fast typing dropped
         ;; characters; the form closes on save, so a reopen starts empty
         [:input {:placeholder (t :ui/audience-placeholder)
                  :default-value @audience :list "audience-list"
                  :on-change #(reset! audience (.. % -target -value))}]
         [:datalist#audience-list
          (for [a (known-audiences kg)] ^{:key a} [:option {:value a}])]
         ;; where it comes from: a stored source and a place in it
         (when (seq (:sources kg))
           [:div.row
            [:select {:value @source :on-change #(reset! source (.. % -target -value))}
             [:option {:value ""} (t :ui/no-source)]
             (for [[sid s] (sort-by (comp :title val) (:sources kg))]
               ^{:key sid} [:option {:value sid} (:title s)])]
            (when (seq @source)
              [:input.short {:placeholder (t :ui/anchor-placeholder) :default-value @anchor
                             :on-change #(reset! anchor (.. % -target -value))}])])
         ;; a material has no title: its text is what is read — said in words
         ;; (novice walk 2026-12-06: the only label was the marks syntax)
         [:label.material-text-label (t :ui/material-text-label)
          [:textarea {:placeholder (t :ui/object-text-placeholder) :default-value @text :ref focus!
                      :on-change #(reset! text (.. % -target -value))}]]
         [:p.muted.marks-hint (t :ui/marks-hint)]
         [:div.row
          [:button.primary
           {:on-click (fn [e]
                        (when (seq @text)
                          (send-form! e (fn []
                            (let [o (cond-> {:id @open
                                             :concept-id concept-id :kind @kind
                                             :level @level :locale (store/locale-for-new)
                                             :origin :authored :text @text}
                                      (seq (parse-tags @audience))
                                      (assoc :audience (parse-tags @audience))
                                      (seq @source) (assoc :grounded-in @source)
                                      (and (seq @source) (seq @anchor)) (assoc :anchor @anchor))]
                              (store/after! (add-once! :objects o (ops/add-object o))
                                            #(or % (do (snack! (t :ui/lo-added))
                                                       (reset! text "") (reset! audience "") (reset! anchor "") (reset! open nil)))))))))}
           (t :ui/add-lo)]
          [:button {:on-click #(reset! open nil)} (t :ui/cancel)]]]))))

(defn- draft-exercises-row
  "The drafting bench's door: the model drafts exercises for this topic,
   the runtime judges them, survivors arrive as cards in the assistant.
   The runtime defaults to the one this graph's exercises already use."
  [kg concept-id]
  (let [rt (r/atom (ex/graph-runtime kg))]
    (fn [kg concept-id]
      (when (llm/ready?)
        [:div.row.draft-ex
         [:select.ex-runtime {:value (name @rt) :on-change #(reset! rt (keyword (.. % -target -value)))}
          (for [[k label] runtimes] ^{:key k} [:option {:value (name k)} label])]
         [:button.draft-ex-btn {:on-click #(do (chat/draft-exercises! concept-id @rt) (goto! "#/chat"))}
          [icons/icon :chat] (t :chat/draft-exercises)]]))))

(defn add-item-form [kg concept-id]
  (let [open (r/atom nil)   ; the new one's id while the form stands (`add-once!`)
        kind (r/atom :single-choice) level (r/atom :apprentice)
        stem (r/atom "") rows (r/atom (new-rows ["" "" ""])) right (r/atom nil) key* (r/atom "")
        rt (r/atom :python) chk (r/atom :output) test (r/atom "")
        setup (r/atom nil) sol (r/atom "") ordered? (r/atom false) checking (r/atom false) err (r/atom nil)
        ;; stored, the form closes; the refusal otherwise (`send-form!`). A promise
        add! (fn [spec]
               (let [i {:id @open :primary-concept-id concept-id
                        :level @level :kind @kind :locale (store/locale-for-new) :spec spec}]
                 (store/after! (add-once! :items i (ops/add-item i :active))
                               #(or % (do (snack! (t :ui/question-added))
                                          (reset! stem "") (reset! rows (new-rows ["" "" ""])) (reset! right nil) (reset! key* "")
                                          (reset! sol "") (reset! test "") (reset! setup nil) (reset! ordered? false) (reset! open nil))))))]
    (fn [kg _]
      (if-not @open
        [:button.addbtn {:on-click #(reset! open (str "i-" (random-uuid)))} [icons/icon :plus] (t :ui/question)]
        [:div.form
         [:div.row
          [:select {:value (name @kind) :on-change #(do (reset! kind (keyword (.. % -target -value))) (reset! err nil))}
           [:option {:value "single-choice"} (t :ui/single-choice-option)]
           [:option {:value "cloze"} (t :ui/cloze-option)]
           [:option {:value "exercise"} (i18n/enum-label "ikind" :exercise)]]
          ;; a course target at any level needs questions AT that level
          [:select.item-level {:value (name @level) :on-change #(reset! level (keyword (.. % -target -value)))}
           (for [l [:novice :apprentice :professional]]
             ^{:key l} [:option {:value (name l)} (i18n/enum-label "level" l)])]]
         [:input {:placeholder (case @kind :cloze (t :ui/cloze-text-placeholder)
                                     :exercise (t :ui/exercise-task-placeholder)
                                     (t :ui/question-placeholder))
                  ;; semi-controlled (CLAUDE.md gotcha): :value here dropped fast keystrokes
                  :default-value @stem :ref focus!
                  :on-change #(reset! stem (.. % -target -value))}]
         (when (= @kind :exercise)
           (when (nil? @setup) (reset! setup (ex/graph-setup kg @rt concept-id)))
           (let [sql? (= :pglite @rt)]
             ;; semi-controlled: a controlled textarea in this panel drops fast
             ;; keystrokes. Keyed by runtime so a switch shows that runtime's seed.
             [:<>
              [:div.row
               [:select.ex-runtime {:value (name @rt)
                                    :on-change #(let [v (keyword (.. % -target -value))]
                                                  (reset! rt v) (reset! err nil)
                                                  (reset! setup (ex/graph-setup kg v concept-id)))}
                (for [[k label] runtimes] ^{:key k} [:option {:value (name k)} label])]
               (when-not sql?
                 [:select.ex-check {:value (name @chk) :on-change #(do (reset! chk (keyword (.. % -target -value))) (reset! err nil))}
                  [:option {:value "output"} (t :ui/exercise-check-output)]
                  [:option {:value "assert"} (t :ui/exercise-check-assert)]])]
              ^{:key (str "setup-" (name @rt))}
              [:textarea.ex-code.ex-setup {:default-value @setup :rows (if sql? 5 3) :spell-check false
                                           :placeholder (if sql? (t :ui/exercise-setup-placeholder)
                                                            (t :ui/exercise-py-setup-placeholder))
                                           :on-change #(reset! setup (.. % -target -value))}]
              [:textarea.ex-code.ex-solution {:default-value "" :rows 3 :spell-check false
                                              :placeholder (t :ui/exercise-solution)
                                              :on-change #(reset! sol (.. % -target -value))}]
              (when (and (not sql?) (= :assert @chk))
                [:textarea.ex-code.ex-test {:default-value "" :rows 3 :spell-check false
                                            :placeholder (t :ui/exercise-test-placeholder)
                                            :on-change #(reset! test (.. % -target -value))}])
              (when sql?
                [:label.ex-ordered
                 [:input {:type "checkbox" :checked @ordered? :on-change #(swap! ordered? not)}]
                 (t :ui/exercise-ordered)])
              [exercise-error-view @err]]))
         (when (= @kind :single-choice) [option-rows rows right])
         (when (= @kind :cloze)
           [:input {:placeholder (t :ui/answer-placeholder)
                    :default-value @key* :on-change #(reset! key* (.. % -target -value))}])
         [:div.row
          [:button.primary
           {:disabled (and (= @kind :single-choice) (nil? (rows->choice @rows @right)))
            :on-click
            (fn [e]
              (if (= @kind :exercise)
                ;; the runtime is the judge: nothing is saved until the
                ;; reference solution has passed its own check in it
                (when (and (seq @stem) (seq (str/trim @sol)))
                  (send-form! e (fn []
                  (reset! checking true) (reset! err nil)
                  (let [sql? (= :pglite @rt)
                        spec (cond-> {:runtime @rt :check (if sql? :rows @chk)
                                      :stem @stem :setup @setup :solution @sol}
                               sql? (assoc :ordered? @ordered?)
                               (and (not sql?) (= :assert @chk)) (assoc :test @test))]
                  (-> (ex/check-solution! spec)
                      (p/then (fn [{:keys [error schema] :as res}]
                                (if error
                                  (reset! err res)
                                  (add! (cond-> spec schema (assoc :schema schema))))))
                      (p/finally #(reset! checking false)))))))
              (when (seq @stem)
                (send-form! e #(add! (if (= @kind :cloze)
                                       {:text @stem :key @key*}
                                       (merge {:stem @stem} (rows->choice @rows @right))))))))}
           (if @checking (t :ui/exercise-checking) (t :ui/add-question))]
          [:button {:on-click #(reset! open nil)} (t :ui/cancel)]]]))))

;; --- concept panel (deep-linked mini page) ----------------------------------

(defn- guarded-x
  "A chip's ×: the same countdown as any removal (2026-12-02: «deleting a
   relation in the popup is not guarded») — nothing is written until the
   ring closes, a tap on ↺ takes it back. `k` keys the countdown, `ev` is
   the removal."
  [k ev]
  (let [pending? (contains? @del-pending k)]
    [:button.chip-x {:title (t (if pending? :ui/cancel :ui/remove)) :aria-label (t (if pending? :ui/cancel :ui/remove))
                     :class (when pending? "pending")
                     :on-click (fn [^js e] (.stopPropagation e) (del-toggle! k ev))}
     (if pending?
       [:svg {:width 16 :height 16 :viewBox "0 0 20 20"}
        [:circle.rel-ring {:cx 10 :cy 10 :r 8.5 :fill "none" :stroke "var(--danger, #d03b3b)"
                           :stroke-width 2 :transform "rotate(-90 10 10)" :pathLength 100}]
        [:text {:x 10 :y 10.5 :text-anchor "middle" :dominant-baseline "middle" :font-size 11 :fill "currentColor"} "↺"]]
       [icons/icon :close])]))

(defn- edge-x "A relation's ×, guarded." [{:keys [from type to] :as e}]
  [guarded-x [:edge from type to] (ops/discard-edge e)])

(defn- removed-material
  "Material taken out of use (object-demoted) stays in the log; it can be
   put back — `object-promoted`. Collapsed: it is the exception."
  [kg id]
  (let [gone (sort-by :id (filter #(and (= id (:concept-id %)) (= :demoted (:status %))) (vals (:objects kg))))]
    (when (seq gone)
      [:details.removed-material
       [:summary (t :ui/removed-material {"{n}" (count gone)})]
       (for [o gone]
         ^{:key (:id o)}
         [:div.lo.lo-removed
          [:span.lo-kind (i18n/enum-label "okind" (:kind o)) " · " (i18n/enum-label "level" (:level o))]
          [:p.muted (let [x (fold/plain-text (str (:text o)))] (if (> (count x) 160) (str (subs x 0 159) "…") x))]
          [:button.restore {:on-click #(store/after! (store/append! (ops/object-status (:id o) :active))
                                                     (fn [err] (when (nil? err) (snack! (t :ui/restored)))))}
           (t :ui/restore-material)]])])))

(defn- split-form
  "One topic becomes several (concept-split): new titles and definitions,
   and where each piece of material and each question goes. Learners keep
   their record — attempts follow their item. The old topic's links are
   dropped by the fold; they are listed here so the author can redraw them."
  [_ c done]
  (let [rows (r/atom [{:title (:title c) :definition (:definition c)} {:title "" :definition ""}])
        assign (r/atom {})]                          ; item/object id -> row index
    (fn [kg c done]
      (let [id (:id c)
            items (sort-by :id (filter #(= id (:primary-concept-id %)) (vals (:items kg))))
            objs (sort-by :id (filter #(= id (:concept-id %)) (vals (:objects kg))))
            live-items (filter #(= :active (:status %)) items)
            live-objs (filter #(= :active (:status %)) objs)
            ;; the first part keeps the topic's id: links and bookmarks to it still land
            ids (assoc (mapv #(slug (:title %)) @rows) 0 id)
            filled (filter (comp seq str/trim :title) @rows)
            taken (some #(and (seq %) (not= id %) (get-in kg [:concepts %])) ids)
            dup (not= (count (remove str/blank? ids)) (count (distinct (remove str/blank? ids))))
            ok? (and (= (count filled) (count @rows)) (>= (count @rows) 2) (not taken) (not dup))
            row-of (fn [k] (get @assign k 0))
            edges (filter #(and (not= :grounded-in (:type %)) (or (= id (:from %)) (= id (:to %)))) (:edges kg))
            select (fn [k]
                     [:select.split-to {:value (str (row-of k))
                                        :on-change #(swap! assign assoc k (js/parseInt (.. % -target -value)))}
                      (for [[i r] (map-indexed vector @rows)]
                        ^{:key i} [:option {:value (str i)} (if (str/blank? (:title r)) (str "#" (inc i)) (:title r))])])]
        [:div.form.split-form
         [:h3 (t :ui/split-heading)]
         [:p.muted (t :ui/split-hint)]
         (for [[i r] (map-indexed vector @rows)]
           ^{:key i}
           [:div.split-row
            [:input {:placeholder (t :ui/topic-name-placeholder) :default-value (:title r)
                     :on-change #(swap! rows assoc-in [i :title] (.. % -target -value))}]
            [:textarea {:placeholder (t :ui/definition-placeholder) :default-value (:definition r)
                        :on-change #(swap! rows assoc-in [i :definition] (.. % -target -value))}]])
         [:button.split-add {:on-click #(swap! rows conj {:title "" :definition ""})} (t :ui/split-add-row)]
         (when (or (seq live-objs) (seq live-items))
           [:div.split-assign
            [:h4 (t :ui/split-assign)]
            (for [o live-objs]
              ^{:key (:id o)}
              [:div.split-piece [:span.muted (i18n/enum-label "okind" (:kind o)) " · "]
               (let [x (fold/plain-text (str (:text o)))] (if (> (count x) 70) (str (subs x 0 69) "…") x))
               (select (:id o))])
            (for [i live-items]
              ^{:key (:id i)}
              [:div.split-piece [:span.muted (i18n/enum-label "ikind" (:kind i)) " · "]
               (or (get-in i [:spec :stem]) (get-in i [:spec :text]))
               (select (:id i))])])
         (when (or (not= (count items) (count live-items)) (not= (count objs) (count live-objs)))
           [:p.muted (t :ui/split-inactive-first)])
         (when (seq edges)
           [:p.muted.split-edges (t :ui/split-edges-dropped)
            (str/join ", " (for [e edges] (str (edge-label kg (:type e)) " "
                                               (some-> (get-in kg [:concepts (if (= id (:from e)) (:to e) (:from e))]) (profile/shown :title)))))])
         (when taken [:p.error-inline (t :ui/split-id-taken {"{id}" taken})])
         (when dup [:p.error-inline (t :ui/split-dup)])
         [:div.row
          [:button.primary.split-save
           {:disabled (not ok?)
            :on-click (fn [_]
                        (let [parts (vec (for [[i r] (map-indexed vector @rows)]
                                           (cond-> {:id (nth ids i) :title (str/trim (:title r))
                                                    :definition (str/trim (str (:definition r)))}
                                             (:kind c) (assoc :kind (:kind c)))))
                              remap (fn [xs] (into {} (for [x xs] [(:id x) (:id (nth parts (row-of (:id x))))])))]
                          (store/after! (store/append! (ops/split id parts (remap items) (remap objs)))
                                        #(when (nil? %)
                                           (snack! (t :ui/split-done {"{n}" (count parts)}))
                                           (reset! done false)
                                           (goto! (str "#/c/" (js/encodeURIComponent (:id (first parts)))))))))}
           (t :ui/split-save)]
          [:button {:on-click #(reset! done false)} (t :ui/cancel)]]]))))

(defn- topic-actions
  "The topic's rare, structural moves: split it, or mark it deprecated —
   kept on the map and in history, never published again (one-way, behind
   the same 6 s ring as a removal)."
  [_ _]
  (let [splitting (r/atom false)]
    (fn [kg c]
      (let [id (:id c)
            dep? (= :deprecated (:status c))
            k (str "dep-" id)
            pending? (contains? @del-pending k)]
        [:div.topic-actions
         (when @splitting [split-form kg c splitting])
         (when-not @splitting
           [:div.row
            ;; a type in an ontology graph is not split; its relations are its edges
            (when-not (:ontology-graph? kg)
              [:button.split-open {:on-click #(reset! splitting true)} (i18n/tk (fold/graph-kind kg) :ui/split-open)])
            (if dep?
              [:span.muted.deprecated-note (i18n/tk (fold/graph-kind kg) :ui/deprecated-note)]
              [:button.deprecate {:class (when pending? "pending")
                                  :on-click #(del-toggle! k (ops/deprecate-node id) :ui/deprecated-done)}
               (if pending? (t :ui/cancel) (i18n/tk (fold/graph-kind kg) :ui/deprecate))])])]))))

;; --- node properties (wiki/Property-Graph.md) --------------------------------

(defn- kv-editor
  "Properties as an aligned grid (Cloudscape's attribute-editor shape): key
   and value side by side, × at the row's end, the last row adds (+, or
   Enter). `ev-of` builds the write from a property map — string names (free
   properties, any name: they live apart from the node's own fields) — an
   emptied value removes (nil), a renamed key moves its value. A value that
   is an object or a list is a tree (fields/json-tree; «{ }» for its JSON),
   and so is a text holding JSON (fields/json-in-text), its edits written
   back as text; its removals are guarded and built from `now` (fn [] the
   properties as stored) when the ring closes. `scope` is the popup's node. Inputs are
   semi-controlled — the map redraws every tick and a controlled input drops
   keys there."
  [_ _ _]
  (let [new-k (r/atom "") new-v (r/atom "") gen (r/atom 0)]
    (fn [rkey props {:keys [ev-of now scope unsaved read-only?]}]
      (let [put! #(store/append! (ev-of %))
            add! (fn []
                   (let [k (str/trim @new-k) v (str/trim @new-v)]
                     (when (and (seq k) (seq v))
                       ;; held for want of a connection: the row shows it, marked
                       (store/after! (put! {k v}) #(when (or (nil? %) (:held? %)) (reset! new-k "") (reset! new-v "") (swap! gen inc))))))
            enter-blurs #(when (= "Enter" (.-key %)) (.blur (.-target %)))
            key-in (fn [k v] [:input.prop-key {:default-value (name k) :aria-label (t :ui/prop-key)
                                                :on-key-down enter-blurs
                                                :on-blur #(let [nk (str/trim (.. % -target -value))]
                                                            (when (and (seq nk) (not= nk k))
                                                              (put! {k nil nk v})))}])
            x-btn (fn [k] [:button.icon-btn.prop-x {:title (t :ui/delete) :aria-label (t :ui/delete) :on-click #(put! {k nil})}
                           [icons/icon :close]])]
        (if (or read-only? (not (writable?)))
          ;; read only (a viewer, a demo's original, the graph as it stood, an include): the values as text
          [:dl.record-props
           (doall (for [[k v] props] ^{:key (str rkey k)} [:<> [:dt k] [:dd (fields/shown-value scope v)]]))]
        [:div.kv-grid
         (for [[k v] props :let [jt (fields/json-in-text v)]]
           (if (or (coll? v) jt)
             ;; kept mounted across its own edits: the tree's folds and focus stay
             ^{:key (str rkey k)}
             [:div.kv-row.prop-row.prop-tree-row
              (key-in k v)
              [fields/json-tree {:v (or jt v) :text (when jt v) :scope scope :where [rkey k] :put! #(put! {k %}) :end (x-btn k) :folded? true
                                 :x (fn [path rm] [guarded-x [:json rkey k path] #(ev-of {k (rm (get (now) k))})])}]
              (when-let [discard! (get unsaved k)] [fields/unsaved-mark discard!])]
             ^{:key (str rkey k v)}
             [:div.kv-row.prop-row
              (key-in k v)
              [:input.prop-value {:default-value (str v) :aria-label (t :ui/prop-value)
                                  :on-key-down enter-blurs
                                  :on-blur #(let [x (str/trim (.. % -target -value))]
                                              (when (not= x (str v)) (put! {k (when (seq x) x)})))}]
              (x-btn k)
              (when-let [discard! (get unsaved k)] [fields/unsaved-mark discard!])]))
         ^{:key (str "add-" rkey "-" @gen)}
         [:div.kv-row.prop-add
          [:input.prop-new-key {:placeholder (t :ui/prop-key) :default-value ""
                                :on-change #(reset! new-k (.. % -target -value))}]
          [:input.prop-new-value {:placeholder (t :ui/prop-value) :default-value ""
                                  :on-change #(reset! new-v (.. % -target -value))
                                  :on-key-down #(when (= "Enter" (.-key %)) (add!))}]
          [:button.icon-btn.prop-add-btn {:title (t :ui/add) :aria-label (t :ui/add) :on-click #(add!)}
           [icons/icon :plus]]]])))))

(defn- value-types
  "An ontology's value types for a declaration's choice: [{:id :label :value}]."
  [p]
  (vec (for [{:keys [id label decl]} (:value-types p)] {:id (name id) :label label :value (:value decl)})))

(def ^:private look-key "loretile-node-look")

(defn- look-open? []
  (try (= "1" (.getItem js/localStorage look-key)) (catch :default _ false)))

(defn- look-open!
  "The «look» fold open or closed, remembered on this device (a convenience:
   nothing breaks without storage)."
  [open?]
  (store/write! look-key (if open? "1" "0")))

(defonce ^:private wizard-editing (r/atom nil))   ; the node whose popup walks its form in pages

(defn- edit-wizard
  "A typed node's fields (and name) walked in its type's wizard
   (loretile.wizard-card) — its parts and references stay the popup's own —
   written as ONE `node-set` of what changed on Save. A field only a skipped
   page asks keeps its value: an edit never removes what it did not ask."
  [p c]
  (let [st (r/atom {:kind (:kind c) :title (str (profile/shown c :title)) :definition (str (profile/shown c :definition))
                    ;; the type's fields alone: a free property is not the wizard's, and no draft keeps one
                    :props (select-keys (:properties c) (map :name (:fields (typing/describe p (:kind c))))) :links {}})
        gid @store/current]
    (fn [p c]
      (let [fs (:fields (typing/describe p (:kind c))) names (set (map :name fs))]
        [wizard-card/card
         {:st st :pages (wizard/pages p (:kind c)) :p p :kind (:kind c) :graph @store/current :title? true :relations? false
          :fields fs :all-fields fs :draft (str "edit " @store/current " " (:id c))
          :on-cancel #(reset! wizard-editing nil)
          :submits [{:label (t :ui/save)
                     :on-submit (fn [it]
                                  (let [old (:properties c)
                                        props (merge (into {} (for [[n v] (:props it) :when (and (names n) (not= v (get old n)))] [n v]))
                                                     ;; cleared on a page it asked
                                                     (into {} (for [n (keys old) :when (and (names n) (not (contains? (:props @st) n)))] [n nil])))
                                        ch (cond-> {}
                                             (not= (:title it) (str (profile/shown c :title))) (assoc :title (:title it))
                                             (not= (:definition it) (str (profile/shown c :definition))) (assoc :definition (:definition it))
                                             (seq props) (assoc :properties props))]
                                    (cond
                                      ;; the graph went while the server was asked which pages apply
                                      (not (store/append-to? gid)) nil
                                      (empty? ch) (do (reset! wizard-editing nil) true)
                                      :else
                                      (store/after! (store/append! (ops/change [[:node-set (:id c) ch]]))
                                                    #(when (nil? %) (reset! wizard-editing nil) (snack! (t :ui/saved)) true)))))}]}]))))

(defn- held-apart
  "Held edits of `target` (store/unsaved) in a graph this person may only read
   by now: the popup shows the graph's own values, and what was typed is
   offered here, not saved — to copy or to give up. `fields`: the
   declarations that name them."
  [target fields]
  (when (store/read-only? @store/current)
    (when-let [held (seq (store/unsaved-props target))]
      [:div.held-apart {:role "status"}
       (doall
        (for [[n v] held :let [f (some #(when (= n (:name %)) %) fields)]]
          ^{:key n}
          [:div.held-row {:data-field n}
           [:span.held-name (if f (fields/field-label f) n)]
           [:span.held-value (if (nil? v) "—" (fields/shown-text target f v))]
           [:span.unsaved-mark (t :ui/unsaved)
            (when (some? v) [:button.unsaved-copy {:on-click #(copy-words! (store/word v))} (t :ui/copy-words)])
            [:button.unsaved-discard {:on-click #(store/discard! target n)} (t :ui/discard)]]]))])))

(declare openable?)

(defn- type-props
  "What every node of `c`'s type shares, under its fields (issue #25): the
   type's FREE properties (never a declaration, `typing/decl-name?`), read only,
   out of the ontology graph as it stands today — pinned graphs too — and only
   for who may open it: anyone else sees nothing, nor that there is something.
   Asked again once the ontology changed — the version of the copy here says so,
   or what this tab holds of the ontology itself — and by an entry opened 10 s
   after the last ask: a pinned copy, one the graph refused and an ontology with
   a problem say nothing.
   An answer that comes later than half a second after the popup opened waits
   for the mouse to leave it: nothing moves under the pointer (a finger rests
   nowhere, a maximised popup is never left)."
  [kg c]
  (r/with-let [opened (js/Date.now)
               up? (r/atom false)
               up! #(when-not @up? (final/rest!) (reset! up? true))]
    (let [oid (get-in kg [:ontology :graph])]
      (when (and oid (:kind c) (nil? @store/as-of) (sequential? @sync/listed) (openable? oid))
        (let [type (typing/key-name (:kind c))
              {:keys [node at]} (sync/type-node oid type [(get-in kg [:ontology :version]) (store/seed-head oid) (quot opened 10000)])
              ps (for [[k v] (fold/node-props node)
                       :when (and (not (typing/decl-name? nil k)) (or (number? v) (boolean? v) (and (string? v) (not (str/blank? v)))))]
                   [k v])]
          (cond
            (empty? ps) nil
            (or @up? (<= at opened))
            [:section.type-props {:ref #(when % (reset! up? true))}
             [:h3 (t :ui/type-props {"{type}" (profile/kind-label (store/profile-of kg) (:kind c))})]
             [:p.muted (t :ui/type-props-same) " "
              [:a {:href (with-graph (str "#/c/" (js/encodeURIComponent type)) oid)}
               (t (if (or (store/read-only? oid) (fold/included? node)) :ui/open-model :ui/type-props-change))]]
             [:dl (doall (for [[k v] ps] ^{:key k} [:<> [:dt k] [:dd (fields/shown-text nil nil v)]]))]]
            :else
            [:span {:ref (fn [^js el]
                           (when-let [^js popup (some-> el (.closest ".panel"))]
                             (if (and (< 500 (- at opened)) (not= :max @win-size) (not (.-matches (js/matchMedia "(pointer: coarse)"))) (.matches popup ":hover")) (.addEventListener popup "mouseleave" up! #js {:once true}) (up!))))}]))))))

(defn- node-props
  "A node's properties in the popup: its own properties first (a typed
   node's form), then how it is drawn — colour and icon, overriding its
   graph's and ontology's (in an ontology graph the type's defaults) —
   folded under «look» (not for one who only reads it: `reading?`). Every edit is one `node-set` op."
  [kg c & [reading?]]
  (let [id (:id c)
        ;; edits of these fields that found no connection: their values shown, marked «not saved»
        held (when (writable?) (store/unsaved-props id))
        c (cond-> c held (update :properties store/with-props held))
        ;; the inputs that save themselves show the stored value again after a take-back; its
        ;; wizard, as the popup's other forms, stands as typed
        back @store/taken-back
        put! (fn [props] (store/append! {:ev/type :change :ops [[:node-set id props]]}))]
    [:section.node-props
     ;; «Properties» are a node's own; what its type declares are its fields
     [:h3 (t (if (and (not (:ontology-graph? kg)) (seq (:fields (typing/describe (fold/profile kg) (:kind c))))) :ui/fields :ui/properties))]
     ;; a type that declares fields (typed ontologies): its form — inputs by value
     ;; type, required marked, the write check's words per field — and what it
     ;; holds the type does not declare, removable; else the free grid
     [held-apart id (:fields (typing/describe (fold/defined kg) (:kind c)))]
     (let [p (fold/defined kg)]
       (cond
         ;; a record (E8): its fields as written, read only — a person changes none
         (and (not (:ontology-graph? kg)) (fold/record-node? p c))
         [:dl.record-props
          (doall (for [[k v] (fold/node-props c)]
                   ^{:key k} [:<> [:dt k] [:dd (fields/shown-value id v)]]))]
         ;; «Edit as wizard»: its form walked in its type's pages, ONE change on Save
         (and (= id @wizard-editing) (writable?) (wizard/pages p (:kind c)))
         ^{:key (str "wz-" id)} [edit-wizard p c]
         (typing/checked? p (:kind c))
         (let [fs (:fields (typing/describe p (:kind c))) put-prop! (fn [n v] (put! {:properties {n v}}))]
           ^{:key (str "f" back)}
           [:<>
            (when (and (writable?) (not (fold/included? c)) (wizard/pages p (:kind c)))
              [:button.btn.link.wizard-edit-btn {:type "button" :on-click #(reset! wizard-editing id)} (t :ui/wizard-edit)])
            [fields/form fs (:properties c) put-prop! (typing/node-problems p c false)
             {:scope id :unsaved (store/unsaved-fields id) :read-only? (not (writable?))
              ;; a map or list field's key or item: guarded, built from the value as it stands
              :x (fn [n path rm] [guarded-x [:json-field id n path]
                                  (fn [] {:ev/type :change
                                          :ops [[:node-set id {:properties {n (rm (get-in (store/kg) [:concepts id :properties n]))}}]]})])}]
            [fields/stray fs (:properties c) put-prop!]])
         :else
         ;; an ontology graph's type or interface: its declarations as rows,
         ;; out of the free grid (a `fields` that is no object stays there,
         ;; as written, for the model check to name)
         (let [props (fold/node-props c)
               type? (not (#{:interface :value-type} (:kind c)))
               decl? (and (:ontology-graph? kg) (not= :value-type (:kind c))
                          (let [f (get (:properties c) "fields")] (or (nil? f) (map? f))))
               own? #(or (= "fields" %) (and type? (= "identity" %)))
               ;; an ontology graph's value type: its base and limits as a form
               ;; read only (the read-only CSS hides inputs): a value type's keys stay in the grid, as text
               ro? (or (not (writable?)) (fold/included? c))
               vt? (and (:ontology-graph? kg) (= :value-type (:kind c)) (not ro?))
               vts (value-types p)
               shown (when vt? (fields/value-type-keys (:properties c) vts))]
           ^{:key (str "f" back)}
           [:<>
            (when vt?
              [:<>
               [:h4.decl-head (t :ui/vt-head)]
               [fields/value-type {:props (:properties c) :vts vts :own id :put! #(put! {:properties %})}]])
            [kv-editor id (cond decl? (remove (comp own? key) props) vt? (remove (comp shown key) props) :else props)
             {:ev-of (fn [ps] {:ev/type :change :ops [[:node-set id {:properties ps}]]})
              :now #(get-in (store/kg) [:concepts id :properties]) :scope id :unsaved (store/unsaved-fields id) :read-only? ro?}]
            (when decl?
              [:<>
               [:h4.decl-head (t :ui/decl-fields)]
               ;; the JSON tree, schema-aware (Denis 2026-12-04: «keep the JSON editor»)
              [fields/decl-tree {:fields (get (:properties c) "fields") :identity (get (:properties c) "identity")
                                 :identity? type? :own id :vts (value-types p) :read-only? ro? :p p :problems (typing/problems p) :explain error-text
                                 :eff (try (:fields (typing/describe p (keyword id))) (catch :default _ nil))
                                 :put! #(put! {:properties %})
                                 ;; a field's removal also drops it as the key
                                 :x (fn [path rm]
                                      [guarded-x [:json id "fields" path]
                                       #(let [ps (get-in (store/kg) [:concepts id :properties])]
                                          {:ev/type :change
                                           :ops [[:node-set id {:properties (cond-> {"fields" (rm (get ps "fields"))}
                                                                              (and type? (= [(get ps "identity")] path)) (assoc "identity" nil))}]]})])}]])])))
     (when-not (:ontology-graph? kg) [type-props kg c])
     ;; how it is drawn — colour and icon over its graph's and ontology's (in an
     ;; ontology graph the type's defaults) — after what it says
     (when-not reading?
       [:details.node-look {:open (look-open?) :on-toggle #(look-open! (.. % -target -open))}
        [:summary (t :ui/node-look)]
        ^{:key back} [style-controls (node-style kg c) (select-keys c [:color :icon]) put!]])]))

;; the edge whose properties are open in its source node's popup: [from type to]
(defonce edge-open (r/atom nil))

(defn- edge-props-panel
  "An edge's own properties (2026-11-19): the same grid as a node's, under
   the link chip; every edit is one `edge-set` op."
  [kg {:keys [from to type] :as e}]
  [:div.edge-props
   [:p.muted.edge-props-head (str (or (some-> (get-in kg [:concepts from]) (profile/shown :title)) from) " — " (edge-label kg type) " → "
                                  (or (some-> (get-in kg [:concepts to]) (profile/shown :title)) to))]
   [held-apart [from type to] (:fields (typing/describe-relation (fold/defined kg) type))]
   ^{:key (str "f" @store/taken-back)}
   [:<>
   (let [ev-of (fn [ps] {:ev/type :change :ops [[:edge-set from type to {:properties ps}]]})
         put! #(store/append! (ev-of %))
         p (fold/defined kg)
         held (when (writable?) (store/unsaved-props [from type to]))
         props (cond-> (into {} (fold/edge-props e)) held (store/with-props held))
         kv {:ev-of ev-of :scope from :unsaved (store/unsaved-fields [from type to])
             :now #(into {} (some (fn [x] (when (and (= from (:from x)) (= type (:type x)) (= to (:to x))) (fold/edge-props x)))
                                  (:edges (store/kg))))}]
     (cond
       ;; an ontology graph's edge: its link rule — how many edges of the relation
       ;; a node of the from type has to nodes of the to type — then the rest
       (:ontology-graph? kg)
       [:<>
        [fields/form [{:name "min" :base "integer" :value "integer" :min 0 :description (t :ui/link-min)}
                      {:name "max" :base "integer" :value "integer" :min 0 :description (t :ui/link-max)}
                      ;; a composition (loretile.parts): the to node is made with the from node, belongs to it
                      {:name "owns" :base "boolean" :value "boolean" :description (t :ui/link-owns)}]
         props (fn [n v] (put! {n v})) nil {:unsaved (:unsaved kv) :read-only? (not (writable?))}]
        (let [f (get props "fields") decl? (or (nil? f) (map? f))]
          [:<>
           [kv-editor (str from type to) (sort-by key (apply dissoc props "min" "max" "owns" (when decl? ["fields"]))) kv]
           (when decl?
             [:<>
              [:h4.decl-head (t :ui/decl-fields)]
              [fields/decl-tree {:fields f :own (name type) :vts (value-types p) :read-only? (or (not (writable?)) (fold/included? e)) :p p :problems (typing/problems p) :explain error-text
                                 :eff (try (:fields (typing/describe-relation p type)) (catch :default _ nil))
                                 :put! put!
                                 :x (fn [path rm]
                                      [guarded-x [:json-edge from type to "fields" path]
                                       #(let [e (first (filter (fn [x] (and (= from (:from x)) (= type (:type x)) (= to (:to x)))) (:edges (store/kg))))]
                                          {:ev/type :change
                                           :ops [[:edge-set from type to {:properties {"fields" (rm (get-in e [:properties "fields"]))}}]]})])}]])])]
       ;; a relation that declares fields (typed ontologies): its form
       (typing/relation-checked? p type)
       [fields/form (:fields (typing/describe-relation p type)) props (fn [n v] (put! {n v})) (typing/edge-problems p e)
        {:scope from :unsaved (:unsaved kv) :read-only? (not (writable?)) :x (fn [n path rm] [guarded-x [:json-edge-field from type to n path] #(ev-of {n (rm (get ((:now kv)) n))})])}]
       :else [kv-editor (str from type to) (sort-by key props) kv]))]
   ^{:key (str "conv-" from type to)}
   [conv/section {:gid @store/current :target {:kind "edge" :from from :type (name type) :to to}
                  :pred #(conv/on-edge? [from type to] %) :start :ui/conv-discuss-link}]])

(defn- chip-props-btn
  "A link chip's ☰: opens (or closes) edge `ek` [from type to]'s own properties under the chips."
  [ek]
  [:button.chip-props {:title (t :ui/properties) :aria-label (t :ui/properties)
                       :on-click #(do (.stopPropagation %) (.preventDefault %)
                                      (swap! edge-open (fn [o] (when (not= o ek) ek))))}
   [icons/icon :rows]])

(defonce ^:private rel-folds (r/atom {}))   ; [node relation :out|:in] → open? (this session)

(defn- relation-groups
  "Node `id`'s links grouped by relation and direction — «depends on → 14 ▸»,
   one group a fold (open by default up to 5 links), each target a chip that
   opens its popup, with its ☰ (the edge's own properties) and its guarded ×.
   `only` (a relation id) limits it to one relation (an ontology graph's
   relation row)."
  [kg id & [only]]
  (let [es (remove #(= :grounded-in (:type %)) (fold/edges-at kg id))
        ;; a typed node's parts and references are in their own section (loretile.parts)
        shown (when-not only (set (map :relation (parts/relations (store/profile-of kg) (get-in kg [:concepts id :kind])))))
        outs (remove #(contains? shown (:type %)) (filter #(= id (:from %)) es))
        ins (filter #(= id (:to %)) es)
        groups (for [[dir xs] [[:out outs] [:in ins]]
                     [rel g] (sort-by (comp str key) (group-by :type xs))
                     :when (or (nil? only) (= only rel))]
                 [dir rel g])
        ;; read once here: a deref inside the lazy `for` below would never re-render it
        folds @rel-folds
        open-ek @edge-open
        talked (set (for [{{:keys [kind from type to]} :target :as c} (:conversations (conv/of-graph))
                          :when (and (= "edge" kind) (= "open" (:status c)))]
                      [from type to]))]
    (when (seq groups)
      [:div.links.rel-groups
       (for [[dir rel g] groups
             :let [k [id rel dir] open? (get folds k (<= (count g) 5))
                   label (edge-label kg rel (= :in dir))]]
         ^{:key (str (name dir) rel)}
         [:div.rel-group {:class (name dir)}
          [:button.rel-group-head {:aria-expanded open? :on-click #(swap! rel-folds assoc k (not open?))}
           [:span.rel-group-label (profile/heading label) (if (= :out dir) " →" " ←")]
           [:span.rel-group-n (count g)]
           [:span.rel-group-tw {:aria-hidden true} (if open? "▾" "▸")]]
          (when open?
            [:div.rel-group-body
             (for [{:keys [from to type] :as e} (sort-by #(some-> (get-in kg [:concepts (if (= :out dir) (:to %) (:from %))]) (profile/shown :title)) g)
                   :let [other (if (= :out dir) to from) ek [from type to]]]
               ^{:key (str other)}
               [:span.chip {:class (str (when (= :in dir) "chip-in") (when (= open-ek ek) " on"))
                            :title (str label " " (or (some-> (get-in kg [:concepts other]) (profile/shown :title)) other))
                            :on-click #(goto! (str "#/c/" (js/encodeURIComponent other)))}
                [:span.chip-t (or (some-> (get-in kg [:concepts other]) (profile/shown :title)) other)]
                (when-let [n (not-empty (fold/edge-props e))] [:span.chip-n (count n)])
                [chip-props-btn ek]
                ;; its conversations are in the same panel: «Discuss this link»
                [:button.chip-talk {:title (t :ui/conv-discuss-link) :aria-label (t :ui/conv-discuss-link)
                                    :class (when (talked [from (name type) to]) "on")
                                    :on-click #(do (.stopPropagation %) (reset! edge-open ek))}
                 [icons/icon :chat]]
                [edge-x e]])])])])))

(defn- relation-props
  "In an ontology graph, the relations touching this type, edited in place:
   their words and flags are properties of every edge of the relation, so
   one edit writes them all in one `change`."
  [kg id]
  (let [mine (into #{} (comp (filter #(or (= id (:from %)) (= id (:to %))))
                             (map :type) (remove #{:grounded-in}))
                   (:edges kg))
        back @store/taken-back   ; its inputs save themselves
        ro? (or (not (writable?)) (fold/included? (get-in kg [:concepts id])))]
    (when (seq mine)
      [:section.relation-props
       [:h3 (t :ui/relations)]
       (for [rt (sort-by str mine)
             :let [all (filter #(= rt (:type %)) (:edges kg))
                   w (apply merge (map #(select-keys % [:label :inverse :ordering? :acyclic?]) all))
                   put! (fn [props] (store/append! {:ev/type :change
                                                    :ops (vec (for [e all] [:edge-set (:from e) rt (:to e) props]))}))
                   text (fn [cls k ph]
                          [:input {:class cls :placeholder ph :default-value (or (get w k) "")
                                   :on-key-down #(when (= "Enter" (.-key %)) (.blur (.-target %)))
                                   :on-blur #(let [v (str/trim (.. % -target -value))]
                                               (when (not= v (or (get w k) "")) (put! {k (when (seq v) v)})))}])
                   flag (fn [cls k label]
                          [:label.check [:input {:class cls :type "checkbox" :checked (true? (get w k))
                                                 :on-change #(put! {k (when (.. % -target -checked) true)})}]
                           " " label])]]
         (if ro?
           ;; read only (the read-only CSS hides inputs): its id, words and flags as text
           ^{:key (str rt (:label w) (:inverse w))}
           [:div.relation-row
            [:div.relation-head [:code.rel-id-shown (name rt)]]
            [:dl.record-props
             (doall (for [[k ph] [[:label :ui/rel-label-placeholder] [:inverse :ui/rel-inverse-placeholder]] :when (get w k)]
                      ^{:key k} [:<> [:dt (t ph)] [:dd (get w k)]]))
             (doall (for [[k l] [[:ordering? :ui/rel-ordering] [:acyclic? :ui/rel-acyclic]] :when (true? (get w k))]
                      ^{:key k} [:<> [:dt (t l)] [:dd (t :ui/field-yes)]]))]
            [relation-groups kg id rt]]
         ^{:key (str rt (:label w) (:inverse w) back)}
         [:div.relation-row
          [:div.relation-head
           ;; its id (what exports and the agent read): renamed here, the links
           ;; of every graph using this ontology follow (store/rename-relation!)
           [:input.rel-id {:default-value (name rt) :aria-label (t :ui/rel-id) :title (t :ui/rel-id)
                           :spell-check false
                           :on-key-down #(when (= "Enter" (.-key %)) (.blur (.-target %)))
                           :on-blur #(store/rename-relation! rt (.. % -target -value))}]
           ;; the whole relation: every edge of it, in one change
           [:button.icon-btn.rel-delete
            {:title (t :ui/delete) :aria-label (t :ui/delete)
             :on-click #(when (js/confirm (t :ui/rel-delete-confirm {"{label}" (or (:label w) (name rt))}))
                          (store/append! {:ev/type :change
                                          :ops (vec (for [e all] [:edge-remove (:from e) rt (:to e)]))}))}
            [icons/icon :trash]]]
          (text "rel-label" :label (t :ui/rel-label-placeholder))
          (text "rel-inverse" :inverse (t :ui/rel-inverse-placeholder))
          (flag "rel-ordering" :ordering? (t :ui/rel-ordering))
          (flag "rel-acyclic" :acyclic? (t :ui/rel-acyclic))
          ;; its links from and to this type, once: here, under its words
          [relation-groups kg id rt]]))])))

(defn- include-origin
  "Where included declaration `c` comes from: {:title :version} of the pin
   of the graph that declares it (a root of the ontology's includes or what
   one brings), nil for one of the graph's own."
  [kg c]
  (when-let [g (get-in c [:included-from :graph])]
    (let [pins (filter map? (get-in kg [:graph :includes]))
          pin (some #(when (= g (schema/urn-base (:urn %))) %) (concat pins (mapcat :brings pins)))]
      {:title (or (:title pin) (graph-name g)) :version (some-> (:urn pin) schema/urn-version)})))

(defn concept-panel
  "Node `id`'s popup. `opts` {:reading? — for someone who only reads it (a
   process page's step on a graph they cannot change): no authoring detail
   (empty part groups, review, authorship, gaps, the look, the read-only
   notes); :on-close — its × (a process page's sheet), no min / max}."
  [kg id & [{:keys [reading? on-close]}]]
  (let [c (get-in kg [:concepts id])]
    (if-not c
      (if (and (store/windowed?) (not (sync/unknown? id)))
        ;; outside the window a big graph's browser holds: the window around it is on its way
        (do (js/setTimeout #(sync/recentre! id) 0)
            [:div.panel [:p.muted (t :ui/server-graphs-loading)]])
        [:div.panel [:p (i18n/tk (fold/graph-kind kg) :ui/topic-not-found)] [:a {:href "#/"} (t :ui/back-to-map)]])
      (let [status (fold/concept-status kg id)
            p (store/profile-of kg)   ; an ontology graph's kinds in words
            data? (not (:ontology-graph? kg))
            objs (fold/concept-objects kg id)
            items (fold/concept-items kg id)
            ;; a node taught: it has material or questions — the topic's moves
            ;; (split, deprecate, propose exercises) are only for those (novice
            ;; walk 2026-12-06: «Разделить тему…» on a service in a course's graph)
            taught? (and data? (or (seq objs) (seq items)))
            ;; «+ материал» / «+ вопрос» only where courses are made: a graph on «Обучение»,
            ;; or one that already has a course (novice walk 2026-12-11: course words on a data graph)
            teach? (and data? (or (fold/learning-model? kg) (fold/coursed? kg)))
            ;; its status means something where it is taught or a course deals it
            statused? (or taught? (and data? (contains? (in-courses kg) id)))
            ;; an included declaration: read-only, from its pinned version (no edit control, CSS `.panel.included`)
            from (include-origin kg c)
            ;; a record (wiki/Flow.md § 14, E8): written by a client, never a person's to edit or review
            record? (and data? (fold/record-node? (fold/defined kg) c))]
        [:div.panel {:class (cond from "included" record? "record")}
         [:div.panel-head
          [win-title win-size (profile/shown c :title)]
          ;; the node's type — in a model: Тип, Общие поля or Формат значения (store/profile-of)
          [:span.badge.node-type-badge (profile/kind-label p (if (and (:ontology-graph? kg) (not (#{:interface :value-type} (:kind c)))) :type (:kind c)))]
          ;; a status means something on a taught node only; elsewhere «accepted» is every node
          (when (or statused? (#{:stale :deprecated} status))
            [:span.badge {:class (status-class status)}
             (t ({:minimum-viable :ui/status-ready :accepted :ui/status-accepted
                  :stale :ui/status-stale :deprecated :ui/status-deprecated :draft :ui/status-draft} status))])
          ;; a type, interface or value type the model check names: how many, to the ontology page
          (when (:ontology-graph? kg)
            (when-let [n (not-empty (filter #(= id (first (fields/problem-at %))) (typing/problems (fold/defined kg))))]
              [:a.badge.problem-badge {:href "#/ontology" :title (t :ui/model-problems-badge {"{n}" (count n)})}
               (t :ui/model-problems-badge {"{n}" (count n)})]))
          (if on-close
            [:span.ptools [:button.rbtn.sm.pt-close {:title (t :ui/close) :aria-label (t :ui/close) :on-click on-close} [icons/icon :close]]]
            [win-tools win-size
             [:button.rbtn.sm.node-link {:title (t :ui/node-copy-link) :aria-label (t :ui/node-copy-link)
                                         :on-click #(copy-link! (href-of (with-graph (str "#/c/" (js/encodeURIComponent id)) @store/current)))}
              [icons/icon :link]]])]
         (when from
           [:p.include-origin (t :ui/included-from-version {"{title}" (:title from) "{v}" (or (:version from) "?")})])
         (when record?
           [:p.include-origin.record-note (t :ui/record-note {"{who}" (fold/author-name kg (:added-by c))})])
         [:div.def-row
          [editable concept-edit-form c
           [:p.def (profile/shown c :definition)]]]
         ^{:key (str "props-" id)} [node-props kg c reading?]
         ;; its owned parts and references (typed ontologies): sub-forms, chips, the picker
         (when (and data? (not record?))
           ^{:key (str "parts-" id)} [parts/section {:kg kg :c c :writable? (and (writable?) (not (fold/included? c))) :x guarded-x :fresher fresher :reading? reading? :props-btn chip-props-btn}])
         (when (:ontology-graph? kg) [relation-props kg id])
         ;; the competency questions this node leaves unanswered (wiki/Profiles.md)
         (when-let [qs (and (not reading?) (seq (get (fold/cq-gaps kg) id)))]
           [:p.node-gaps (t :ui/node-gaps) ": " (str/join " · " (map :question qs))])
         ;; the link rules with a min it falls short of (typed ontologies)
         (when-let [gs (and (not reading?) (seq (get (fold/link-gaps kg) id)))]
           [:p.node-gaps.link-gaps (t :ui/link-gaps) ": "
            (str/join " · " (for [{:keys [relation to min have]} gs]
                              (str (profile/heading (edge-label kg relation)) " → " (profile/kind-label (store/profile-of kg) to) " (" have "/" min ")")))])
         ;; what the server's add-ons say of it (E13), each marked with its add-on's name
         (when-not reading? [fields/addon-gaps (filter #(= id (:node %)) (sync/addon-problems @store/current))])
         ;; what the add-ons offer to do with it (E2): only the actions that apply, for this person
         (when data? [actions/section @store/current id])
         ;; who added and changed it — once anyone in this graph has a name
         ;; (an anonymous device id alone is noise, not an answer)
         (when (and (:added-by c) (seq (:authors kg)) (not reading?))
           [:p.muted.authorship
            (t :ui/authorship {"{a}" (fold/author-name kg (:added-by c))
                               "{b}" (fold/author-name kg (:changed-by c))
                               "{d}" (or (gt/day (:changed-at c)) "")})])
         ;; whether a person looked at it since it last changed (loretile.review)
         (when (and (= :accepted (:status c)) (not (fold/included? c)) (not record?) (not reading?)) [review-row kg c id])
         ;; links grouped by relation and direction (an ontology graph's are in its relation rows)
         (when-not (:ontology-graph? kg) [relation-groups kg id])
         ;; the open edge's own properties, under the chips
         (when-let [[f ty to] @edge-open]
           (when-let [e (first (filter #(= [f ty to] [(:from %) (:type %) (:to %)]) (:edges kg)))]
             (when (#{f to} id) ^{:key (str "ep" f ty to)} [edge-props-panel kg e])))
         ;; material on any node of a data graph — never on a type of an ontology
         ;; graph: its section when it has some, «add» where courses are made (`teach?`)
         (when data?
          [:<>
         (when (seq objs) [:h3 [icons/icon :notes] (t :ui/lo-heading {"{n}" (count objs)})])
         (for [o objs]
           ^{:key (:id o)}
           [:div.lo
            [editable object-edit-form o
             [:span.lo-kind (i18n/enum-label "okind" (:kind o)) " · " (i18n/enum-label "level" (:level o))
                     (when (seq (:audience o)) (str (t :ui/audience-prefix) (str/join ", " (sort (:audience o)))))
                     (case (:origin o)
                       :drafted (t :ui/origin-drafted)
                       :generated (t :ui/origin-generated)
                       nil)
                     (when-let [src (:grounded-in o)]
                       [:<> " · " [:a.srclink {:href (src-href src (:anchor o))}
                                   (str (t :ui/source-word) (when (:anchor o) (str " · " (:anchor o))))]])]
             ;; the author always sees the marks: they are the author's to check
             [:p (fold/marks->hiccup (:text o) true)]
             (learn/object-media o (:title c))]
            [rm-btn (:id o) (ops/object-status (:id o) :demoted)]
            ^{:key (str "links-" (:id o))} [object-links kg o]])
         ^{:key (str "removed-" id)} [removed-material kg id]
         ;; keyed by topic: the panel swaps topics in place, and an unkeyed form
         ;; kept the FIRST topic it was opened on — a new question went there
         (when teach? ^{:key (str "lo-" id)} [add-object-form kg id])])
         (let [srcs (for [e (:edges kg) :when (and (= id (:from e)) (= :grounded-in (:type e)))] (:to e))]
           (when (seq srcs)
             [:<>
              [:h3 [icons/icon :clip] (t :ui/sources-heading)]
              (for [sid (distinct srcs)]
                ^{:key sid} [:a.chip {:href (src-href sid (:anchor (get-in kg [:concepts id])))}
                             (get-in kg [:sources sid :title] sid)])]))
         ;; questions on any node of a data graph: the section when it has some,
         ;; «add» where courses are made; the bench where the node is taught
         (when data?
           [:<>
            (when (seq items) [:h3 [icons/icon :question] (t :ui/questions-heading {"{n}" (count items)})])
            (for [i items]
              ^{:key (:id i)}
              [:div.item
               [editable item-edit-form i
                [:span.lo-kind (i18n/enum-label "ikind" (:kind i))]
                [:p (or (get-in i [:spec :stem]) (get-in i [:spec :text]))]]
               [rm-btn (:id i) (ops/item-status (:id i) :retired)]])
            (when teach? ^{:key (str "item-" id)} [add-item-form kg id])
            (when taught? ^{:key (str "bench-" id)} [draft-exercises-row kg id])])
         ;; what people say about it (2026-12-16: an expert question is a conversation)
         (when-not reading?
           ^{:key (str "conv-" id)} [conv/section {:gid @store/current :target {:kind "node" :id id} :pred #(conv/on-node? id %)}])
         ;; split and deprecate are the learning events (wiki/Data-Model.md)
         (when taught? ^{:key (str "actions-" id)} [topic-actions kg c])]))))

;; --- source viewer: the stored extraction, page-marked, plus who cites it ----

(defn- pages
  "Split page-marked text into [n text]; unmarked text is one page 0."
  [text]
  ;; i18n-ignore: "[стр. N]" is the ingestion's stored page-marker format, not UI copy
  (let [parts (str/split text #"(?=\[стр\. \d+\])")]
    (for [p parts :when (seq (str/trim p))]
      ;; i18n-ignore: same page-marker format, matched back out of the text
      [(or (some-> (re-find #"^\[стр\. (\d+)\]" p) second js/parseInt) 0) p])))

(defn source-panel [_ _ _]
  (let [text (r/atom nil) url (r/atom nil)
        load! (fn [id ref]
                (p/let [t (blobs/get-text (str id ".md"))
                        f (when ref (blobs/get-file ref))]
                  (reset! text (or t ""))
                  (reset! url (when f (js/URL.createObjectURL f)))))
        jump! (fn [anchor]
                (when-let [el (and (seq anchor) (js/document.getElementById (str "src-" anchor)))]
                  (.scrollIntoView el #js {:block "start"})))]
    (r/create-class
     {:component-did-mount
      (fn [this] (let [[_ kg id] (r/argv this)] (load! id (get-in kg [:sources id :ref]))))
      :component-did-update
      (fn [this] (let [[_ _ _ anchor] (r/argv this)] (when @text (jump! anchor))))
      :reagent-render
      (fn [kg id anchor]
        (if-let [s (get-in kg [:sources id])]
          (let [concepts (distinct (for [e (fold/edges-at kg id) :when (and (= id (:to e)) (= :grounded-in (:type e)))] (:from e)))
                objects (filter #(= id (:grounded-in %)) (vals (:objects kg)))
                ;; a big source has thousands drafted from it: 52 000 chips held this page 5 s at 40k
                shown 200
                more (fn [xs] (when (> (count xs) shown) [:span.muted (t :ui/chips-more {"{n}" (- (count xs) shown)})]))]
            [:div.panel.source
             [:div.panel-head
              [win-title win-size (:title s)]
              [win-tools win-size]]
             [:p.muted (str (t :ui/version-word) " " (or (:version s) 1) " · " id
                            (when @text (str " · " (count @text) (t :ui/chars-suffix))))
              (when @url [:<> " · " [:a {:href @url :download (:ref s)} (t :ui/download-original)]])]
             (when (seq concepts)
               [:<> [:h3 [icons/icon :notes] (i18n/tk (fold/graph-kind kg) :ui/topics-on-source-heading)]
                (for [cid (take shown concepts)]
                  ^{:key cid} [:span.chip {:on-click #(goto! (str "#/c/" (js/encodeURIComponent cid)))}
                               (or (some-> (get-in kg [:concepts cid]) (profile/shown :title)) cid)])
                (more concepts)])
             (when (seq objects)
               [:<> [:h3 [icons/icon :notes] (t :ui/lo-heading-plain)]
                (for [o (take shown objects)]
                  ^{:key (:id o)} [:span.chip {:on-click #(goto! (str "#/c/" (js/encodeURIComponent (:concept-id o))))}
                                   (str (some-> (get-in kg [:concepts (:concept-id o)]) (profile/shown :title)) " · " (i18n/enum-label "okind" (:kind o))
                                        (when (:anchor o) (str " · " (:anchor o))))])
                (more objects)])
             [:h3 [icons/icon :clip] (t :ui/text-heading)]
             (cond
               (nil? @text) [:p.muted (t :ui/loading-text)]
               (= "" @text) [:p.muted (t :ui/no-extracted-text)]
               :else (for [[n p] (pages @text)]
                       ^{:key n} [:pre.srcpage {:id (str "src-p" n)
                                                :class (when (= anchor (str "p" n)) "hit")} p]))])
          [:div.panel [:p (t :ui/source-not-found)] [:a {:href "#/"} (t :ui/back-to-map)]]))})))

;; --- course panel: compose (new) or inspect (existing) -----------------------

(defn level-labels [l] (i18n/enum-label "level" l))

(defn- have-words
  "What a target has toward the rule, in words: «1 material, 1 question»."
  [{:keys [objects items]}]
  (str (if (pos? objects) (tn objects [:ui/n-materials-1 :ui/n-materials-2 :ui/n-materials-5]) (t :ui/no-material))
       ", " (tn items [:ui/n-questions-1 :ui/n-questions-2 :ui/n-questions-5])))

(defn- missing-words
  "Why target `r` is not ready, against the rule (1 material + 3 questions
   at its level — fold/publishable-at?) and what it has."
  [kg {:keys [concept level] :as r}]
  (t :ui/publish-missing {"{title}" (or (some-> (get-in kg [:concepts concept]) (profile/shown :title)) concept)
                          "{level}" (i18n/enum-label "level" level) "{have}" (have-words r)}))

(defn- ready-badge
  "Ready, stale, or how far from the rule: «1/3» questions (novice walk
   2026-12-06: «не готова» said nothing), «нет материала» when that is
   missing; the whole rule in its tooltip."
  [kg {:keys [ready? stale? objects items] :as r}]
  [:span.badge {:class (cond ready? "tile-ready" stale? "tile-stale" :else "tile-empty")
                :title (when-not (or ready? stale?) (missing-words kg r))}
   (cond ready? (t :ui/ready) stale? (t :ui/status-stale)
         (and objects (zero? objects)) (t :ui/no-material)
         items (str (min items 3) "/3")
         :else (t :ui/not-ready))])

(defn- order-choices
  "The relations a course may order by or read its parts from: the model's
   directed ones (a symmetric relation has no before and after)."
  [kg]
  (for [r (profile/relations (fold/profile kg)) :when (and (not= :grounded-in (:id r)) (not (:symmetric? r)))] r))

(defn- course-relations
  "A course's «Порядок» and «Части»: its order relation (`order`, a name or
   \"none\") and the one its parts are read from (`part`, a name or \"\")."
  [kg order part]
  ;; options in words (novice walk 2026-12-06: «Порядок: требует» meant nothing,
  ;; and «Части» offered the same list): what each choice does
  (let [rels (order-choices kg)
        opt (fn [k r] ^{:key (:id r)} [:option {:value (name (:id r))} (t k {"{rel}" (edge-label kg (:id r))})])
        o @order p @part]
    [:div.row.course-relations
     [:label.pair [:span.muted (t :ui/course-order-label)]
      [:select.course-order {:value o :on-change #(reset! order (.. % -target -value))}
       (doall (map #(opt :ui/course-order-by %) rels))
       [:option {:value "none"} (t :ui/course-order-none)]]]
     [:label.pair [:span.muted (t :ui/course-parts-label)]
      [:select.course-part {:value p :on-change #(reset! part (.. % -target -value))}
       [:option {:value ""} (t :ui/course-parts-none)]
       (doall (map #(opt :ui/course-parts-by %) rels))]]]))

(defn- with-relations
  "Course `c` with the order and parts chosen (`order-value`, `part-value`)."
  [c order-value part-value]
  (cond-> (assoc c :order (keyword order-value))
    (seq part-value) (assoc :part (keyword part-value))
    (empty? part-value) (dissoc :part)))

(defn- order-gone-note
  "Said when the relation the course ordered by has left the model."
  [kg course]
  (when-let [rel (fold/course-order-gone kg course)]
    [:p.course-order-gone (t :ui/course-order-gone {"{rel}" (name rel)})]))

(defn new-course-form [kg]
  ;; the course's language defaults to the graph's: a course deals only items
  ;; in its own language, so "ru" on an English graph dealt nothing
  (let [title (r/atom "") threshold (r/atom 80) locale (r/atom (store/locale-for-new))
        ;; the model's ordering relation preselected; none in the model: «без порядка»
        order (r/atom (or (some-> (profile/ordering-relation (fold/profile kg)) name) "none"))
        part (r/atom "")
        picked chat/course-draft]                   ; concept-id -> level, shared with the intake
    (fn [kg]
      (let [concepts (sort-by (comp :title val) (:concepts kg))]
        [:div.panel
         [:div.panel-head
          [win-title win-size (t :ui/new-course)]
          [win-tools win-size]]
         ;; uncontrolled: nothing else writes the title, and a controlled input
         ;; here dropped keystrokes while the (heavier) panel re-rendered
         [:input {:placeholder (t :ui/course-name-placeholder) :default-value "" :ref focus!
                  :on-change #(reset! title (.. % -target -value))}]
         [:div.row
          [:label.pair [:span.muted (t :ui/pass-threshold-label)]
           [:input.short {:type "number" :min 1 :max 100 :value @threshold
                          :on-change #(reset! threshold (js/parseInt (.. % -target -value)))}]]
          [:label.pair [:span.muted (t :ui/language-label)]
          [:select {:value @locale :on-change #(reset! locale (.. % -target -value))}
           ;; the graph's content languages first, then the interface ones
           (for [l (distinct (concat (sort (distinct (keep :locale (concat (vals (:items kg)) (vals (:objects kg)) (vals (:courses kg))))))
                                     (map name i18n/locales)))]
             ^{:key l} [:option {:value l} (i18n/lang-name l)])]]]
         [course-relations kg order part]
         ;; the assistant door: describe the course, accept target cards
         [chat/course-composer kg]
         [:h3 [icons/icon :notes] (t :ui/course-goals-heading)]
         (if (empty? concepts)
           [:p.muted (t :ui/add-topics-first)]
           (for [[id c] concepts]
             (let [lvl (get @picked id)]
               ^{:key id}
               [:div.crow {:data-id id}
                [:input {:type "checkbox" :checked (some? lvl)
                         :on-change #(swap! picked (fn [m] (if lvl (dissoc m id) (assoc m id :apprentice))))}]
                [:span.crow-title {:title (profile/shown c :definition)} (profile/shown c :title)]
                [:select {:value (name (or lvl :apprentice)) :disabled (nil? lvl)
                          :on-change #(swap! picked assoc id (keyword (.. % -target -value)))}
                 (for [l [:novice :apprentice :professional]]
                   ^{:key l} [:option {:value (name l)} (level-labels l)])]
                (when lvl [ready-badge kg (first (fold/course-readiness kg {:targets [[id lvl]] :locale @locale}))])])))
         ;; only picks whose topic is in THIS graph: the draft is shared and
         ;; outlives a graph switch or a removed topic, and an invisible pick
         ;; (no row to untick) blocked publishing (review 2026-10-16)
         (let [targets (vec (for [[id lvl] @picked :when (contains? (:concepts kg) id)] [id lvl]))
               plan (fold/plan-readiness kg (with-relations {:targets targets :locale @locale} @order @part))
               ready (count (filter :ready? (filter :target? plan)))
               prereqs (remove :target? plan)]
           [:div.course-summary
            (when (seq targets)
              [:p.muted (str (t :ui/course-summary {"{targets}" (tn (count targets) [:ui/n-targets-1 :ui/n-targets-2 :ui/n-targets-5]) "{m}" ready})
                             (when (seq prereqs)
                               (t :ui/course-summary-prereqs
                                  {"{n}" (count prereqs) "{m}" (count (filter :ready? prereqs))})))])
            ;; PUBLISHING IS GATED ON READINESS: a target with no question at
            ;; its level cannot be examined, so a course carrying one can only
            ;; issue an incomplete verdict. Name the blockers rather than just
            ;; greying the button out.
            (let [blocking (remove :ready? (filter :target? plan))
                  names #(str/join ", " (map (fn [r] (get-in kg [:concepts (:concept r) :title] (:concept r))) %))
                  ;; a deprecated PREREQUISITE blocks too: its learners were
                  ;; taught a retired topic with no word (review 2026-10-16 A14)
                  dep (filter :deprecated? plan)
                  {stale true thin false} (group-by (comp boolean :stale?) (remove :deprecated? blocking))]
              [:<>
               (when (seq dep) [:p.muted.untested.deprecated-block (t :ui/publish-blocked-deprecated {"{list}" (names dep)})])
               ;; the rule and how far each target is from it (novice walk 2026-12-06:
               ;; «нет вопросов нужного уровня» after she had added one)
               (when (seq thin) [:p.muted.untested (t :ui/publish-blocked {"{list}" (str/join " " (map #(missing-words kg %) thin))})])
               (when (seq stale) [:p.muted.untested.stale-block (t :ui/publish-blocked-stale {"{list}" (names stale)})])])
            [:div.row
             [:button.primary
              {:disabled (or (str/blank? @title) (empty? targets)
                             (seq (remove :ready? (filter :target? plan)))
                             (some :deprecated? plan))
               :on-click (fn [_]
                           ;; a NEW course never takes an existing id: course-published
                           ;; folds as an assoc, and «SQL: основы» replaced «SQL — основы»
                           ;; with everyone's runs and progress (review 2026-10-16 A6)
                           (let [id (fresh-id @title "c" (set (keys (:courses kg)))) tt @title]
                             (store/after! (store/append!
                                            (ops/publish-course (with-relations {:id id :title tt :targets targets
                                                                                 :locale @locale :pass-threshold @threshold}
                                                                                @order @part)))
                                           #(when-not %
                                              (snack! (t :ui/course-published {"{title}" tt}))
                                              (reset! picked {})
                                              (reset! chat/target-cards [])
                                              (goto! (str "#/course/" (js/encodeURIComponent id)))))))}
              (t :ui/publish-course)]
             [:a.btn {:href "#/"} (t :ui/cancel)]]])]))))

(defn- course-view
  "A published course: its order and parts (changed, they go out with a
   republish), its targets and the prerequisites they pull in."
  [kg course]
  (let [order (r/atom (if-let [o (:order course)] (name o) (or (some-> (fold/course-order kg course) name) "none")))
        part (r/atom (or (some-> (:part course) name) ""))]
    (fn [kg course]
      (let [id (:id course)
            chosen (with-relations course @order @part)
            moved? (or (not= (fold/course-order kg chosen) (fold/course-order kg course)) (not= (:part chosen) (:part course)))
            ;; an order or parts change is a change too: counted and named (novice
            ;; walk 2026-12-06: it offered «Издать обновление (0)»)
            edits (or (:changes (sync/view @store/current {:course id})) 0)
            changed (+ edits (if moved? 1 0))
            what (str/join ", " (cond-> []
                                  (pos? edits) (conj (t :ui/republish-edits {"{n}" edits}))
                                  moved? (conj (t :ui/republish-order))))
            plan (fold/plan-readiness kg chosen)
            targets (filter :target? plan)
            prereqs (remove :target? plan)
            ready (count (filter :ready? targets))
            row (fn [{:keys [concept level] :as r}]
                  ^{:key concept}
                  [:div.crow
                   [:span.crow-title {:on-click #(goto! (str "#/c/" (js/encodeURIComponent concept)))}
                    (or (some-> (get-in kg [:concepts concept]) (profile/shown :title)) concept)]
                   [:span.lo-kind (level-labels level)]
                   [ready-badge kg r]])]
        [:div.panel
         [:div.panel-head
          [win-title win-size (:title course)]
          [:span.badge {:class (if (= ready (count targets)) "tile-ready" "tile-empty")}
           (t :ui/course-ready-count {"{n}" ready "{m}" (count targets)})]
          [win-tools win-size]]
         (order-gone-note kg course)
         ;; the learner's door — the course is only real once someone can take it
         [:div.row
          [:a.btn.primary.take-course {:href (str "#/learn/" id)} [icons/icon :graph] (t :ui/take-course)]
          ;; the other half of publish-and-pin: without this the cut can never
          ;; advance, so edits made after publishing reach NOBODY, ever
          ;; the server counts them (no log here); 0 while it answers
          [:button.btn.republish
             {:disabled (or (zero? changed) (not (every? :ready? targets)) (some :deprecated? prereqs))
              :title (if (and (every? :ready? targets) (not-any? :deprecated? prereqs))
                       (t :ui/republish-hint {"{n}" changed})
                       (t :ui/republish-blocked))
              :on-click (fn [_]
                          (store/after! (store/append!
                                         (ops/publish-course (select-keys chosen [:id :title :targets :locale
                                                                                  :pass-threshold :diagnostic-items
                                                                                  :final-items :series :order :part])))
                                        #(when (nil? %) (snack! (t :ui/republished {"{n}" changed})))))}
             [icons/icon :open-ext]
             (if (zero? changed) (t :ui/republish-none) (t :ui/republish {"{n}" changed}))]]
         (when (pos? changed) [:p.muted.republish-what (t :ui/republish-what {"{list}" what})])
         [:p.muted (t :ui/course-meta {"{n}" (or (:pass-threshold course) "—")
                                        "{lang}" (if (:locale course) (i18n/lang-name (:locale course)) (t :ui/any))})]
         [course-relations kg order part]
         [:h3 [icons/icon :notes] (t :ui/goals-heading)]
         (map row targets)
         (when (seq prereqs)
           [:<>
            [:h3 [icons/icon :link] (t :ui/prereqs-heading {"{n}" (count prereqs)})]
            [:p.muted (t :ui/prereqs-note)]
            (map row prereqs)])]))))

(defn course-panel [kg id]
  ;; the panel narrows the map beside it: frame it again once the split is laid
  ;; out (novice walk 2026-12-06: half the graph sat under the panel)
  (r/with-let [_ (js/setTimeout #(fit-all! 90) 80)]
  (if (nil? id)
    ;; no composer on a read-only original: its publish could only fail
    (if (store/read-only? @store/current)
      [:div.panel [own-copy-note]]
      [new-course-form kg])
    (if-let [course (get-in kg [:courses id])]
      ^{:key id} [course-view kg course]
      [:div.panel [:p (t :ui/course-not-found)] [:a {:href "#/"} (t :ui/back-to-map)]]))))

;; --- command palette (kintale cmd-*) -----------------------------------------

;; One action makes any graph (Denis 2026-11-19 — no kind of graph is
;; special): a title and what it describes — your own model, a ready one, or
;; a course (the novice walk, 2026-12-05).
(defonce new-graph-form (r/atom nil))   ; nil | {:ontology "model" | "learning" | id}

(defn- new-graph-asked!
  ([] (new-graph-asked! "model"))
  ([ontology] (reset! new-graph-form {:ontology ontology})))

;; --- naming a graph: its title, its kind (the app shell, 2026-12-04) -----------

(declare demo-title)

(defn- listed-row
  "Graph `id` as the server's list has it, or nil."
  [id]
  (let [l @sync/listed] (when (sequential? l) (some #(when (= id (:id %)) %) l))))

(defn- graph-name
  "A graph's title: the server's list (the truth for titles), a demo's title
   in the UI's language, else as `store/graph-title` finds it."
  [id]
  (or (some-> (listed-row id) (profile/shown :title)) (demo-title id) (store/graph-title id)))

(defn- openable?
  "Can this person open graph `id`? On this device or in the server's list —
   signed in, that names only the graphs they have a role on, and a role on a
   data graph gives none on its ontology (loretile.server.access). Before the
   list has come: yes, the link asks for it itself (`open-linked!`)."
  [id]
  (or (not (sequential? @sync/listed)) (some? (listed-row id)) (store/graph-on-device? id)))

(defn- ontology-user-ids
  "The graphs that use the ontology graph `oid` — opened here or not (where
   a graph is kept is never the person's concern, novice walk 2026-12-05)."
  [oid]
  (let [l @sync/listed]
    (distinct (concat (keep #(when (= oid (:ontology %)) (:id %)) @store/graphs)
                      (when (sequential? l) (keep #(when (and (= oid (:ontology %)) (not= oid (:id %))) (:id %)) l))))))

(defn- kind-tag
  "What kind of graph a graph on `ontology` is: an ontology (it describes
   types), or data on <its model>."
  [ontology]
  (cond (= fold/types-ontology ontology) (t :ui/kind-ontology)
        (nil? ontology) (t :ui/kind-data {"{o}" "—"})
        :else (t :ui/kind-data {"{o}" (graph-name ontology)})))

(defn- kind-class
  "The CSS class of a graph's kind colour (2026-12-22): an ontology's, else data's —
   a course and a learning graph are data too."
  [onto?]
  (if onto? "k-onto" "k-data"))

(defn- kind-mark
  "A graph's kind as a small glyph in its colour: an ontology a hierarchy of boxes,
   data three linked dots."
  [onto?]
  (into [:svg.ico.kind-ico {:viewBox "0 0 24 24" :class (kind-class onto?) :role "img"
                            :aria-label (t (if onto? :ui/kind-ico-onto :ui/kind-ico-data))}]
        (map (fn [d] [:path {:d d}]) (icons/icon-paths (if onto? :kind-ontology :kind-data)))))

(defonce ^:private favicon-kind (atom :default))

(defn- favicon!
  "The tab's icon names the open graph's kind (`:ontology` / `:data`); nil — the default."
  [kind]
  (when (not= kind @favicon-kind)
    (reset! favicon-kind kind)
    (when-let [^js l (js/document.querySelector "link[rel~=icon]")]
      (set! (.-href l)
            (if kind
              (str "data:image/svg+xml,"
                   (js/encodeURIComponent
                    (str "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='"
                         (if (= kind :ontology) "#5b5bd6" "#12a594")
                         "' stroke-width='2.6' stroke-linecap='round' stroke-linejoin='round'>"
                         (apply str (map #(str "<path d='" % "'/>") (icons/icon-paths (if (= kind :ontology) :kind-ontology :kind-data))))
                         "</svg>")))
              "icon.svg")))))

(defn- graph-kind
  "The open graph's kind: :ontology, :learning or :data (a custom ontology)."
  [kg]
  (fold/graph-kind kg))

(defn- courses-word
  "«2 courses» — nil for none."
  [n]
  (when (pos? n) (tn n [:ui/n-courses-1 :ui/n-courses-2 :ui/n-courses-5])))

(defn- open-kind-tag
  "The open graph's kind: a model, or data on its model by name — the
   Learning model's too («Обучение» names only the model, novice walk
   2026-12-06) — with its courses counted when it has some."
  [kg]
  (str (if (= :ontology (graph-kind kg))
         (t :ui/kind-ontology)
         (t :ui/kind-data {"{o}" (if-let [oid (get-in kg [:ontology :graph])] (graph-name oid) (:title (fold/profile kg)))}))
       (some->> (courses-word (count (:courses kg))) (str " · "))))

;; a graph's URN, offered from its title (Denis 2026-12-04): urn:<org>:<slug>,
;; the org the one of the last URN typed here (default «local»)
(def ^:private urn-org-key "loretile-urn-org")

(def ^:private translit
  ;; i18n-ignore: letters to transliterate, not UI copy
  (zipmap "абвгдеёжзийклмнопрстуфхцчшщъыьэюяäöüß"
          ["a" "b" "v" "g" "d" "e" "e" "zh" "z" "i" "y" "k" "l" "m" "n" "o" "p" "r" "s" "t" "u" "f" "kh" "ts" "ch" "sh" "sch" "" "y" "" "e" "yu" "ya" "ae" "oe" "ue" "ss"]))

(defn- slug-of [title]
  (let [s (-> (apply str (map #(get translit % %) (str/lower-case title)))
              (str/replace #"[^a-z0-9]+" "-")
              (str/replace #"^-+|-+$" ""))]
    (if (str/blank? s) "graph" (subs s 0 (min 60 (count s))))))

(defn- urn-of [title]
  (str "urn:" (or (try (not-empty (.getItem js/localStorage urn-org-key)) (catch :default _ nil)) "local") ":" (slug-of title)))

(defn- urn-problem
  "Why `id` cannot name a new graph — :ui/graph-id-bad, :ui/graph-id-in-use — or nil."
  [id]
  (let [l @sync/listed
        taken (into (set (map :id @store/graphs)) (when (sequential? l) (map :id l)))]
    (cond (not (schema/graph-id? id)) :ui/graph-id-bad
          (taken id) :ui/graph-id-in-use)))

(defn- server-ontologies
  "The ontology graphs the server holds that this device has not opened."
  []
  (let [l @sync/listed here (set (map :id @store/graphs))]
    (when (sequential? l)
      (map :id (filter #(and (= fold/types-ontology (:ontology %)) (not (:archived %)) (not (here (:id %)))) l)))))

(defn- ready-models
  "Every whole model a graph can be on: the ontology graphs opened here and
   those the server holds (asked for as they are listed — judged whole once
   their rows are here). A shipped pack is none: it is included, never bound
   (wiki/Ontology-Includes.md § 2.1 — «Flow» declares types, yet a graph on it
   alone has no case type for its processes)."
  []
  (doseq [id (server-ontologies)] (store/kg-of id))
  (remove schema/pack?
          (distinct (concat (map :id (filter #(store/whole-ontology? (:id %)) (store/ontology-graphs)))
                            (filter store/whole-ontology? (server-ontologies))))))

(defn- listed-model?
  "Does the «new graph» form list ontology graph `oid` — asked of a shared
   example's own, without reading its rows: the example carries its copy, so
   it is whole (`ready-models`)."
  [oid]
  (and (some? oid) (not (schema/pack? oid))
       (some #{oid} (concat (map :id (store/ontology-graphs)) (server-ontologies)))))

(defn- new-graph-body
  "The «new graph» form (novice walk 2026-12-05): a title, then WHAT the
   graph describes — your own model (TWO graphs: the model, an ontology
   graph, and the data graph bound to it; the model opens), the model alone
   («Model only»: an ontology graph, opened on its map), a ready model
   (any whole ontology graph here or on the server: a data graph on it —
   «Обучение», the Learning model, is one). The URN waits under
   «Дополнительно», offered from the title and checked as it is typed. `form`
   holds {:ontology} — \"model\" or an ontology graph's id; `close!` (the
   modal) adds Cancel."
  [form close!]
  (let [title (r/atom "")
        urn (r/atom "")
        typed? (r/atom false)]   ; the URN typed by hand: the title no longer offers one
    (fn [form close!]
      ;; the server's ontologies are asked for as the list comes (a first visit renders before it)
      (let [{:keys [ontology start] :or {start "empty"}} @form
            models (ready-models)
            fibo (sync/pack-offer sync/fibo-pack)
            ;; chosen from an example's note, its rows may still be on their way: a graph made now
            ;; would be refused its ontology (a pack's page opens this form too, though no choice lists it)
            arriving? (and ontology (not (#{"model" "model-only"} ontology)) (nil? (store/kg-of ontology)))
            id (str/trim @urn)
            problem (when (seq id) (urn-problem id))
            choice (fn [v label hint]
                     ^{:key v}
                     [:label.kind-choice {:class [(when (= v ontology) "on") (when-not hint "bare")]}
                      [:input.new-graph-kind {:type "radio" :name "new-graph-kind" :value v :checked (= v ontology)
                                              :on-change #(swap! form assoc :ontology v)}]
                      [:span [:b label] (when hint [:span.muted hint])]])]
        [:div.form.new-graph-form
         [:h3 [icons/icon :graph] " " (t :ui/new-graph)]
         (when close! [error-banner true])
         [:input.new-graph-title {:placeholder (t :ui/new-graph-prompt) :default-value "" :ref (when close! focus!)
                                  :aria-label (t :ui/new-graph-name)
                                  :on-change #(let [v (.. % -target -value)]
                                                (reset! title v)
                                                (when-not @typed? (reset! urn (if (str/blank? v) "" (urn-of v)))))}]
         [:fieldset.kind-choices
          [:legend (t :ui/new-graph-what)]
          ;; the word first met here, said once (novice walk 2026-12-20)
          [:p.muted.onto-gloss (t :ui/ontology-gloss)]
          (choice "model" (t :ui/new-graph-model) (t :ui/new-graph-model-hint))
          (choice "model-only" (t :ui/new-graph-model-only) (t :ui/new-graph-model-only-hint))
          ;; realised here: the labels read atoms, a lazy seq warned (and missed updates)
          ;; their one hint said once, under them: repeated per ontology it pushed the
          ;; examples off a 1280×800 first screen (Lending made five)
          (doall (for [o models] (choice o (t :ui/new-graph-on-model {"{title}" (graph-name o)}) nil)))
          (when (seq models) [:p.muted.on-model-hint (t :ui/new-graph-on-model-hint)])]
         ;; an ontology of one's own may start from FIBO — only where the opt-in pack is installed (issue #17)
         (when (and (#{"model" "model-only"} ontology) fibo)
           [:fieldset.kind-choices.start-choices
            [:legend (t :ui/start-from)]
            (for [[v label] [["empty" (t :ui/start-empty)] ["fibo" (t :ui/start-fibo)]]]
              ^{:key v}
              [:label.kind-choice.bare {:class (when (= v start) "on")}
               [:input.new-graph-start {:type "radio" :name "new-graph-start" :value v :checked (= v start)
                                        :on-change #(swap! form assoc :start v)}]
               [:span [:b label]]])
            [:p.muted.fibo-notice (t :ui/fibo-notice)]])
         ;; graph ids are URNs, named by whoever makes the graph (Denis 2026-11-30) —
         ;; offered, so a novice never has to read one
         [:details.new-graph-more
          [:summary (t :ui/new-graph-more)]
          [:label (t :ui/graph-id) " "
           [:input.new-graph-id {:placeholder "urn:acme:architecture:prod" :value @urn :spell-check false
                                 :auto-capitalize "off" :auto-complete "off" :aria-invalid (boolean problem)
                                 :on-change #(do (reset! urn (.. % -target -value)) (reset! typed? true))}]]]
         (when problem [:p.form-problem (t problem {"{id}" id})])
         (when arriving? [:p.muted.onto-arriving (t :ui/server-graphs-loading)])
         [:div.row
          (when-not arriving? [:button.primary.new-graph-create
           {:on-click (fn [_]
                        (let [tt (str/trim @title)]
                          (when (and (seq tt) (not (urn-problem id)))
                            (when @typed?
                              (store/write! urn-org-key (second (str/split id #":"))))
                            ;; the form stays until the graph is made: a refusal shows in it
                            (store/after! (case ontology
                                            "model" (store/create-model-and-data! tt (t :ui/model-title {"{title}" tt}) id)
                                            ;; a model graph alone, opened on its map; a graph on it comes later
                                            "model-only" (store/new-ontology-graph! tt nil id)
                                            (store/create-graph! tt ontology id))
                                          #(when %
                                             ;; started from FIBO: the new ontology includes the pack
                                             (when (and fibo (= "fibo" (:start @form)) (#{"model" "model-only"} ontology))
                                               (sync/start-from-pack! % fibo))
                                             (some-> close! (apply []))
                                             (goto! "#/"))))))}
           (t :ui/create)])
          (when close! [:button {:on-click close!} (t :ui/cancel)])]]))))

(defn new-graph-modal []
  (when @new-graph-form
    [dialog {:class "modal" :label (t :ui/new-graph) :on-close #(reset! new-graph-form nil)}
     [new-graph-body new-graph-form #(reset! new-graph-form nil)]]))

(declare help-command)

(defn- learner-palette
  "On the learner's screens the palette is the learner's (learning review
   2026-11-20 D2: it led with new topic, new graph, undo…): every course on
   this device, past runs, and the way back to the author's map."
  [kg]
  (concat
   (map #(assoc % :cmd true)
        (remove nil? [{:label (t :ui/courses) :icon :notes :run #(goto! "#/courses")} (help-command)]))
   ;; every course a learner can take, opened here or not (`catalog-entries`)
   ;; found by the word «курс» too (its hint): «курс» found nothing (novice walk 2026-12-06)
   (for [e (catalog-entries)]
     {:label (:title (:course e)) :icon :notes :hint (t :ui/course-word) :props [(t :ui/course-word)]
      :run #(open-course! e)})
   (for [s (reverse (learn/past-runs kg))]
     {:label (str (:title s) " · " (t :learn/round {"{n}" (:round s)}))
      :icon :notes
      :group (t :ui/hat-learn)
      :hint (str (t :learn/session-word) " · "
                 (t (case (:status s) :passed :learn/session-status-passed :failed :learn/session-status-failed :learn/session-status-open))
                 (when (:current? s) (str " · " (t :ui/session-now))))
      :run #(do (learn/open-run! s) (goto! (str "#/learn/" (:course s))))})
   [{:label (t :ui/palette-to-author) :icon :graph :cmd true :run #(goto! "#/")}]))

(declare author-palette topic-rows)

(defn- sub-view-rows
  "Every sub-view offered now (loretile.palette) as a menu command «Label ›»."
  []
  (for [v (palette/offered)]
    {:label (str ((:label v)) " ›") :icon (or (:icon v) :open-ext) :cmd true :run #(palette/open-at! (:id v))}))

(defn palette-actions [kg]
  (if (#{:catalog :learn} (:view @route))
    (learner-palette kg)
    (author-palette kg)))

(defn- author-palette [kg]
  (concat
   ;; «Курсы» where a course is, «Новый курс» where one can be made; the new
   ;; node is named as the add dialog names it (`node-words`)
   ;; a read-only original offers nothing that writes (novice walk 2026-12-06)
   (let [writable? (and @store/current (not (store/read-only? @store/current)))
         courseable? (and writable? (fold/courseable? kg))]
     (keep #(some-> % (assoc :cmd true))
             [(when @store/current {:label (t :ui/map) :icon :graph :run #(goto! "#/")})
              (when (seq (catalog-entries)) {:label (t :ui/courses) :icon :notes :run #(goto! "#/courses")})
              (when @store/current {:label (t :ui/assistant-intake) :icon :chat :run #(goto! "#/chat")})
              (when writable? {:label (str/trim (t (:heading (node-words kg)))) :icon :plus :run #(reset! show-new-concept true)})
              (when writable? {:label (t :ui/new-link) :icon :link :run #(reset! link-mode {:from nil})})
              (when courseable? {:label (t :ui/new-course) :icon :plus :run #(goto! "#/course/new")})]))
   (map #(assoc % :cmd true)
        (remove nil?
                [{:label (t :ui/home) :icon :rows :run #(goto! "#/home")}
                 {:label (t :ui/kpi) :icon :chart :run #(goto! "#/kpi")}
                 {:label (t :ui/graphs) :icon :graphs :run #(goto! "#/graphs")}
                 {:label (t :ui/conversations) :icon :chat :run #(goto! "#/conversations")}
                 {:label (t :ui/waiting) :icon :inbox :run #(goto! "#/waiting")}
                 (when-not store/viewer? {:label (t :ui/new-graph) :icon :graph :run #(new-graph-asked!)})
                 {:label (t :ui/undo) :icon :back :hint "Ctrl+Z" :run #(undo-asked!)}
                 {:label (t :ui/redo) :icon :back :hint "Ctrl+Shift+Z" :run #(redo-asked!)}
                 {:label (t :ui/export-copy) :icon :open-ext :run store/export-edn!}
                 ;; blobs never go to git: copy them to a folder of the curator's choosing — where
                 ;; the browser can write one (Chrome's; none has it on plain http)
                 (when js/window.showDirectoryPicker
                 {:label (t :ui/save-sources-to-folder) :icon :inbox
                  :run #(-> (blobs/save-all-to-folder!)
                            (p/then (fn [n] (snack! (t :ui/files-saved {"{n}" n}))))
                            (p/catch (fn [_] nil)))})
                 (help-command)]))
   (sub-view-rows)
   (for [[id s] (:sources kg)]
     {:label (:title s) :icon :clip :hint (t :ui/source-word)
      :run #(goto! (src-href id nil))})
   (for [[id c] (:courses kg)]
     {:label (:title c) :icon :notes :hint (t :ui/course-word) :props [(t :ui/course-word)]
      :run #(goto! (str "#/course/" id))})
   ;; the courses of every other graph: found here too, opened as a learner would
   ;; (novice walk 2026-12-06: «курс» found nothing)
   (for [e (catalog-entries) :when (not= @store/current (:id (:graph e)))]
     {:label (:title (:course e)) :icon :notes :hint (str (t :ui/course-word) " · " (:title (:graph e)))
      :props [(str (t :ui/course-word) " · " (:title (:graph e)))]
      :run #(open-course! e)})
   ;; sessions are grouped by HAT, not interleaved: learning runs belong to
   ;; the learner, assistant sittings to the author
   (for [s (reverse (learn/past-runs kg))]
     {:label (str (:title s) " · " (t :learn/round {"{n}" (:round s)}))
      :icon :notes
      :group (t :ui/hat-learn)
      :hint (str (t :learn/session-word) " · "
                 (t (case (:status s) :passed :learn/session-status-passed :failed :learn/session-status-failed :learn/session-status-open))
                 (when (:current? s) (str " · " (t :ui/session-now))))
      :run #(do (learn/open-run! s) (goto! (str "#/learn/" (:course s))))})
   (for [s (reverse (chat/past-sessions))]
     {:label (:title s) :icon :chat
      :group (t :ui/hat-author)
      :hint (if (:current? s) (t :ui/session-now) (t :ui/session-word))
      :run #(do (chat/open-past! s) (goto! "#/chat"))})
   (topic-rows kg)))

;; every topic as a palette row, built once per graph value — rebuilt per
;; keystroke it cost seconds at 40k topics
(defonce ^:private topic-rows-cache (atom [nil nil]))

;; …and a scene's topics, in a cache of their own (wiki/Views.md)
(defonce ^:private scene-rows-cache (atom [nil nil]))
;; the palette's scope per view: :view or :graph (default) — (or saved id :draft) → scope
(defonce ^:private palette-scope (r/atom {}))

(defn- own-props
  "Node `c`'s properties that are data — `fold/node-props`, without an
   ontology graph's declarations: what the palette, the map's filter and the
   property under titles list."
  [kg c]
  (cond->> (fold/node-props c)
    (:ontology-graph? kg) (remove (comp (partial typing/decl-name? (:kind c)) key))))

(defn- field-words
  "Declared fields `fs` (nested ones too) as the palette finds them:
   [[«Field: its label» [its id, label, description and allowed values]] …]."
  [fs]
  (mapcat (fn [[n d]]
            (let [ds (filter map? [d (:items d) (:values d)])
                  f {:name n :descriptions (:description d)} label (fields/field-label f)]
              (cons [(t :ui/field-named {"{name}" label})
                     (concat [n label (fields/description-of f)] (for [x ds v (:enum x) w [v (fields/label (:labels x) v)]] w))]
                    (mapcat (comp field-words :fields) ds))))
          fs))

(defn- declared-words
  "What an ontology graph's node declares, in words, as `field-words` — a
   value type's by its description and allowed values. The rest (its key,
   wizard, limits …) is not found: it is no text to show."
  [{:keys [kind properties]}]
  (if (= :value-type kind)
    (let [{:keys [enum labels description]} (typing/->decl properties)]
      (for [[k shown raw] [[:ui/decl-description (profile/text description)] [:ui/decl-k-enum (str/join ", " (map #(fields/label labels %) enum)) enum]]
            :when (seq shown)]
        [(str (t k) ": " shown) (cons shown raw)]))
    (field-words (typing/->fields (get properties "fields")))))

(defn- topic-rows [kg & [cache]]
  (let [cache (or cache topic-rows-cache)
        [k v lc] @cache]
    (if (and (identical? k (:concepts kg)) (= lc @i18n/locale))
      v
      (let [p (fold/profile kg)
            ;; a row says what the node is: a topic, a type, or its type's name
            hint (cond (:ontology-graph? kg) (constantly (t :ui/type-lower))
                       :else #(or (some->> (:kind %) (profile/kind-label p)) (t :ui/node-lower)))
            v (vec (for [[id c] (:concepts kg)
                         ;; [as the hint says it, the words it is found by]
                         :let [ps (concat (for [[pk pv] (own-props kg c) :when (not (typing/vault-ref? pv)) :let [s (str (name pk) ": " pv)]] [s [s]])
                                          (when (:ontology-graph? kg) (declared-words c)))]]
                     {:label (profile/shown c :title) :icon :notes :hint (hint c) :topic id
                      ;; a node is found by its properties too (2026-11-20), and by its stored title beside the shown one
                      :props (mapv first ps) :lc (str/lower-case (str (profile/shown c :title) " " (:title c)))
                      :lprops (mapv #(str/lower-case (str/join "\n" (second %))) ps)
                      :run #(goto! (str "#/c/" (js/encodeURIComponent id)))}))]
        (reset! cache [(:concepts kg) v @i18n/locale])
        v))))

(defn- server-topic-rows
  "A big graph held as a window (wiki/Big-Graphs.md slice 3): the server's
   search over the whole graph, as palette rows — a material hit opens its
   topic (`parent`); other classes are held here whole and found above."
  [hits]
  (->> hits
       (keep (fn [{:keys [id class title short parent]}]
               (case class
                 "concepts" {:topic id :label title :hint (t (case (fold/graph-kind (store/kg)) :learning :ui/topic-lower :ontology :ui/type-lower :ui/node-lower))}
                 ("objects" "items") (when parent {:topic parent :label (or (not-empty title) short) :hint (t :ui/palette-in-material)})
                 nil)))
       (filter (comp seq :label))
       (map (fn [{:keys [topic] :as r}] (assoc r :icon :notes :run #(goto! (str "#/c/" (js/encodeURIComponent topic))))))))

(defn- conversation-row
  "A conversation the palette found (the server's index): what it is on, the
   message that matched (else its first); a pick opens it on its entity."
  [c]
  (let [{:keys [name text]} (or (get-in c [:match :message]) (first (:messages c)))]
    {:key (str "conv-" (:id c)) :label (:title c) :icon :chat :group (t :ui/conversations)
     :hint (str name ": " (if (> (count text) 60) (str (subs text 0 60) "…") text))
     :run #(conv/go! c)}))

(defn palette [kg]
  (let [q (r/atom "") sel (r/atom 0)
        found (r/atom nil)   ; {:q :rows} — the server's answer for query q (a windowed graph)
        convs (r/atom nil)   ; {:q :rows} — the open graph's conversations that query q finds
        timer (atom nil)
        ask! (fn [text]
               (js/clearTimeout @timer)
               (when-not (str/blank? text)
                 (let [gid @store/current]
                   (reset! timer (js/setTimeout
                                  (fn []
                                    (when (store/windowed?)
                                      (-> (sync/search gid text 12)
                                          (p/then (fn [hits] (reset! found {:q text :rows (vec (server-topic-rows hits))})))
                                          (p/catch (fn [_] nil))))
                                    (when (and gid (not (#{:catalog :learn} (:view @route))))
                                      (-> (conv/search! gid text 3)
                                          (p/then (fn [cs] (reset! convs {:q text :rows (mapv conversation-row cs)})))
                                          (p/catch (fn [_] nil)))))
                                  200)))))]
    (fn [_]
      (let [lq (str/lower-case @q)
            ;; a scene on the map (wiki/Views.md): its topics come first, marked
            ;; «in view»; the scope is this view or the whole graph (Tab flips it)
            in-view (some-> (scene/info) (get "ids") set)
            scope-key (or (:id (:saved @scene/state)) :draft)
            scope (if in-view (get @palette-scope scope-key :graph) :graph)
            flip! #(swap! palette-scope assoc scope-key (if (= scope :view) :graph :view))
            pool (if in-view
                   (concat (topic-rows (scene/kg) scene-rows-cache) (when (= :graph scope) (palette-actions kg)))
                   (concat
                    ;; nothing typed on a big graph: its most connected first — a pick
                    ;; builds the star system round it (as the views drop-down's section)
                    (when (and (str/blank? lq) (big? kg) (not (#{:catalog :learn} (:view @route))))
                      (for [[id title n] (take 8 (top-hubs kg))]
                        {:label title :icon :graph :group (t :ui/hubs) :hint (str n) :topic id
                         :run #(do (when (not= :map (:view @route)) (goto! "#/")) (centre-on! id))}))
                    (palette-actions kg)))
            ;; one row per topic, at most the 12 shown: the scan stops once it has them
            add (fn [out a] (cond (>= (count out) 12) (reduced out)
                                  (and (:topic a) (some #(= (:topic a) (:topic %)) out)) out
                                  :else (conj out a)))
            ;; a title match, else a property «key: value» or an ontology's field that
            ;; holds the query — shown as the row's hint, so the person sees why it matched
            match (fn [a]
                    (cond
                      (str/includes? (or (:lc a) (str/lower-case (:label a))) lq) a
                      (seq lq) (when-let [i (first (keep-indexed (fn [i p] (when (str/includes? p lq) i))
                                                                 (or (:lprops a) (map str/lower-case (:props a)))))]
                                 (assoc a :hint (nth (:props a) i)))))
            ;; typed: what was FOUND first, the commands after under «Actions» —
            ;; «онтология» ran «Новая онтология» on Enter (novice walk 2026-12-05);
            ;; nothing typed: the commands lead, as before
            typed? (not (str/blank? lq))
            ;; this graph's own nodes before what is found elsewhere (a course, a graph):
            ;; «граф» found the guide's «Запросы: как спросить граф» above «Граф платежей»
            acts (reduce add [] (keep match (if typed? (sort-by #(if (:topic %) 0 1) (remove :cmd pool)) pool)))
            ;; a window's topics are found here; the rest of the graph by the server
            acts (let [{fq :q rows :rows} @found]
                   (if (and (= fq @q) (= :graph scope)) (reduce add acts rows) acts))
            acts (if in-view
                   (vec (sort-by #(if (:in-view %) 0 1) (map #(cond-> % (in-view (:topic %)) (assoc :in-view true)) acts)))
                   acts)
            ;; the conversations the query finds, after the topics (a «Conversations» group)
            crows (let [{cq :q rows :rows} @convs] (when (= cq @q) rows))
            acts (if typed?
                   (let [cmds (vec (keep match (filter :cmd pool)))]
                     (vec (take 12 (concat (take (- 12 (min 4 (count cmds)) (count crows)) acts) crows cmds))))
                   acts)
            ;; a topic outside the scene: added to it (Enter), or a new draft of its own
            ;; (Shift+Enter); «path to…» asked: it is the other end
            run! (fn [a & [alone?]]
                   (reset! palette-open false)
                   (let [id (:topic a)]
                     (cond
                       (and id @path-from) (let [from @path-from] (reset! path-from nil) (scene/path! from id))
                       (and id in-view (not (in-view id))) (if alone? (scene/open-alone! id) (scene/add! [id]))
                       :else ((:run a)))))]
        [dialog {:class "cmd-scrim" :label (i18n/tk (graph-kind kg) :ui/palette-title) :on-close #(reset! palette-open false)}
         [:div.cmd-palette
          [:div.cmd-title (i18n/tk (graph-kind kg) :ui/palette-title)
           (when in-view
             [:span.cmd-scope {:role "group" :aria-label (t :ui/view-scope-hint) :title (t :ui/view-scope-hint)}
              [:button {:class (when (= :view scope) "on") :aria-pressed (= :view scope) :on-click #(when (not= :view scope) (flip!))} (t :ui/view-scope-view)]
              [:button {:class (when (= :graph scope) "on") :aria-pressed (= :graph scope) :on-click #(when (not= :graph scope) (flip!))} (t :ui/view-scope-graph)]])]
          ;; semi-controlled (grow-textarea's reason): nothing else writes q,
          ;; and a controlled input here dropped fast keystrokes — a truncated
          ;; query then matched the wrong row (session-check, 2026-09-08)
          [:input.cmd-input
           {:default-value "" :ref focus! :placeholder (t (case (graph-kind kg) :learning :ui/palette-placeholder
                                                              :ontology :ui/palette-placeholder-type :ui/palette-placeholder-node))
            :on-change #(let [v (.. % -target -value)] (reset! q v) (reset! sel 0) (ask! v))
            :on-key-down
            (fn [e]
              (case (.-key e)
                "ArrowDown" (do (.preventDefault e) (swap! sel #(min (inc %) (max 0 (dec (count acts))))))
                "ArrowUp" (do (.preventDefault e) (swap! sel #(max (dec %) 0)))
                "Enter" (when-let [a (nth acts @sel nil)] (run! a (.-shiftKey e)))
                "Tab" (when in-view (.preventDefault e) (flip!) (reset! sel 0))
                nil))}]
          (if (empty? acts)
            [:p.cmd-empty (t :ui/nothing-found)]
            ;; what was found, then — after a heading, once something was found
            ;; above them — the commands: two lists, one selection running through both
            (let [cur @sel   ; read once: a deref inside the lazy rows below warned on every key
                  row (fn [i a]
                        (let [outside? (and in-view (:topic a) (not (:in-view a)))]
                          ^{:key (or (:key a) (str (:topic a) (:label a)))}
                          [:li {:class (str (when (= i cur) "sel") (when (:in-view a) " in-view"))
                                :on-click #(run! a)}
                           [icons/icon (:icon a) "cmd-ico"] [:span.cmd-label (:label a)]
                           (when (:in-view a) [:span.cmd-in-view (t :ui/view-in)])
                           (when (:group a) [:span.cmd-group (:group a)])
                           (when (:hint a) [:span.muted {:title (:hint a)} (str "  " (:hint a))])
                           (when outside?
                             [:span.cmd-choice
                              [:button.cmd-add {:title "Enter" :on-click (fn [^js e] (.stopPropagation e) (run! a))} (t :ui/view-add)]
                              [:button.cmd-alone {:title "Shift+Enter" :on-click (fn [^js e] (.stopPropagation e) (run! a true))} (t :ui/view-open-alone)]])]))
                  shown (map-indexed vector (take 12 acts))
                  split (if typed? (count (take-while (comp not :cmd second) shown)) (count shown))]
              [:<>
               (when (pos? split) [:ul.cmd-list (doall (for [[i a] (take split shown)] (row i a)))])
               (when (< split (count shown))
                 [:<>
                  (when (pos? split) [:div.cmd-head (t :ui/palette-actions)])
                  [:ul.cmd-list (doall (for [[i a] (drop split shown)] (row i a)))]])]))]]))))

;; a palette SUB-VIEW (loretile.palette): the top of its stack, rows with their
;; own filter; Enter runs a row or pushes its view, Backspace on an empty
;; filter pops a level, Escape closes. Keyed by the stack: a push starts fresh
(defn palette-view []
  (let [q (r/atom "") sel (r/atom 0)]
    (some-> (palette/view-of (peek @palette/stack)) :load (apply []))
    (fn []
      (let [st @palette/stack
            v (palette/view-of (peek st))
            all (some-> (:rows v) (apply []))
            terms (remove str/blank? (str/split (str/lower-case @q) #"\s+"))
            ;; capped: a provider's catalogue runs to hundreds; the filter narrows it
            rows (when all (vec (take 50 (filter (fn [r] (let [h (str/lower-case (str (:label r) " " (:hint r)))]
                                                          (every? #(str/includes? h %) terms)))
                                                 all))))
            cur (min @sel (max 0 (dec (count rows))))
            close! #(reset! palette-open false)
            run! (fn [r] (if (:view r) (palette/push! (:view r)) (do (close!) ((:run r)))))
            title #(let [w (palette/view-of %)] ((or (:title w) (:label w))))]
        [dialog {:class "cmd-scrim" :label (title (peek st)) :on-close close!}
         [:div.cmd-palette.cmd-sub
          [:div.cmd-title
           [:button.cmd-back {:title (t :ui/palette-back) :aria-label (t :ui/palette-back) :on-click palette/pop!} "‹"]
           [:span.cmd-crumb (str/join " › " (map title st))]]
          [:input.cmd-input
           {:default-value "" :ref focus! :placeholder (t :ui/palette-filter) :aria-label (title (peek st))
            :on-change #(do (reset! q (.. % -target -value)) (reset! sel 0))
            :on-key-down
            (fn [e]
              (case (.-key e)
                "ArrowDown" (do (.preventDefault e) (swap! sel #(min (inc %) (max 0 (dec (count rows))))))
                "ArrowUp" (do (.preventDefault e) (swap! sel #(max (dec %) 0)))
                "Enter" (do (.preventDefault e) (when-let [r (nth rows cur nil)] (run! r)))
                "Backspace" (when (str/blank? (.. e -target -value)) (.preventDefault e) (palette/pop!))
                nil))}]
          (cond
            (nil? rows) [:p.cmd-empty (t :ui/palette-loading)]
            (empty? rows) [:p.cmd-empty (t :ui/nothing-found)]
            :else
            [:ul.cmd-list {:role "listbox"}
             (doall
              (for [[i r] (map-indexed vector rows)]
                ^{:key (str i (:label r))}
                [:li {:class (str (when (= i cur) "sel") (when (:on r) " on")) :role "option" :aria-selected (boolean (:on r))
                      :on-mouse-enter #(reset! sel i) :on-click #(run! r)}
                 (when (:icon r) [icons/icon (:icon r) "cmd-ico"])
                 [:span.cmd-label (str (:label r) (when (:view r) " ›"))]
                 (when (:hint r) [:span.muted (str "  " (:hint r))])
                 (when (:on r) [:span.cmd-on "✓"])]))])]]))))

;; the sub-views the palette offers — each one a map (loretile.palette/view!)
(palette/view! :model
  {:label #(t :ui/palette-model) :icon :chat :when llm/choosable?
   :load chat/refresh-models!
   :rows #(when-let [ms @llm/catalogue]
            (let [c @llm/choice same? (fn [e] (and c (= (:provider c) (:provider e)) (= (:model c) (:model e))))]
              (cons {:label (t :ui/palette-model-auto) :on (nil? c) :run (fn [] (chat/choose-model! nil))}
                    (for [e ms] {:label (llm/choice-label e) :hint (:name e) :on (same? e) :run (fn [] (chat/choose-model! e))}))))})

(palette/view! :graph
  {:label #(t :ui/palette-graph) :icon :graphs :load sync/refresh-list!
   :rows #(let [cur @store/current]
            (for [g (chat/graph-choices)] {:label (:title g) :on (= cur (:id g)) :run (fn [] (chat/go-graph! g))}))})

(palette/view! :view
  {:label #(t :ui/palette-view) :icon :graph :when #(some? @store/current)
   :load #(p/catch (scene/views!) (constantly nil))
   :rows #(when-let [vs (get @scene/listed @store/current)]
            (for [v vs] {:label (:title v) :run (fn [] (when (not= :map (:view @route)) (goto! "#/")) (scene/open! v))}))})

;; /sessions: the person's own sessions on the server (newest first: what they read, how
;; far, what was found), then this device's shelved sittings — choosing one loads it
(palette/view! :sessions
  {:label #(t :ui/palette-sessions) :icon :chat :load chat/refresh-sessions!
   :rows #(when-let [ss @chat/server-sessions]
            (concat
             (for [s ss]
               {:label (str (:title s)) :on (= (:session s) (:session @chat/run))
                :hint (t :chat/session-row {"{when}" (chat/session-when (:at s)) "{docs}" (or (:documents s) 0)
                                            "{c}" (or (:candidates s) 0) "{state}" (chat/session-state-label s)})
                :run (fn [] (chat/load-session! s))})
             (for [s (reverse (chat/past-sessions)) :when (not (:current? s))]
               {:label (str (:title s)) :hint (t :chat/session-sitting) :run (fn [] (chat/open-past! s))})))})

(palette/view! :lang
  {:label #(t :ui/language) :icon :open-ext
   :rows #(let [cur @i18n/locale]
            (for [l i18n/locales] {:label (str/upper-case (name l)) :hint (t (keyword "ui" (str "lang-" (name l)))) :on (= l cur)
                                   :run (fn [] (i18n/set-locale! l))}))})

(declare role-label)

;; the Flow add-on's processes (loretile.processes) — offered only where it is installed
(palette/view! :processes
  {:label #(t :ui/processes) :icon :play :when store/flow? :load proc/refresh!
   :rows #(when-let [{ps :processes} @proc/listed]
            (cons {:label (t :ui/proc-all) :run (fn [] (goto! "#/processes"))}
                  (for [x ps] {:label (:title x) :hint (:graph-title x) :run (fn [] (set! js/location.hash (proc/process-href (:graph x) (:id x))))})))})

;; several roles (wiki/Sign-In.md § 3c): act as one, or all — the top bar's drop-down's choice
(palette/view! :act-as
  {:label #(t :ui/act-as) :icon :person :when #(> (count (store/held-roles)) 1)
   :rows #(let [cur (:acting store/signed-in)]
            (cons {:label (t :ui/all-my-roles) :on (nil? cur) :run (fn [] (store/act-as! nil))}
                  (for [r (store/held-roles)] {:label (role-label r) :hint (when (not= r (role-label r)) r) :on (= r cur) :run (fn [] (store/act-as! r))})))})

;; --- shell -------------------------------------------------------------------

(defonce ^:private tracker-cache (atom [nil nil]))

(defn tracker [kg]
  ;; what a course is made of: the nodes a course deals and those with material
  ;; or questions — never every node (novice walk 2026-12-06: a person counted
  ;; toward «0 / 3 готовы к публикации»). Counted once per graph value: per
  ;; render it cost 0.7 s at 40k topics
  (let [[ids ready] (let [[k v] @tracker-cache]
                      (if (identical? k kg) v
                          (let [dealt (in-courses kg)
                                ids (filter #(or (dealt %) (fold/material? kg %)) (keys (:concepts kg)))
                                v [ids (count (filter #(and (fold/publishable? kg %) (not (fold/stale? kg %))) ids))]]
                            (reset! tracker-cache [kg v]) v)))]
    (r/with-let [open (r/atom false)]
      ;; the list only when it is open: sorting 40k titles on every render cost 0.5 s an edit
      (let [missing (when @open
                      (sort-by :title (keep #(when-not (and (fold/publishable? kg %) (not (fold/stale? kg %)))
                                               (get-in kg [:concepts %])) ids)))]
        [:span.tracker-wrap
         [:button.tracker {:aria-expanded @open :title (i18n/tk (fold/graph-kind kg) :ui/tracker-open)
                           :on-click #(swap! open not)}
          (t :ui/tracker {"{n}" ready "{m}" (count ids)})]
         (when (and @open (seq missing))
           [:div.tracker-list {:on-click #(reset! open false)}
            [:b (t :ui/tracker-missing)]
            (for [c missing]
              ^{:key (:id c)}
              [:a {:href (str "#/c/" (js/encodeURIComponent (:id c)))}
               (profile/shown c :title) (when (fold/stale? kg (:id c)) (t :ui/node-stale-suffix))])])]))))

(defn- id-words
  "Ids as a reader sees them: a type or relation by its name (never «:Service»),
   several joined."
  [x]
  (cond (keyword? x) (typing/key-name x)
        (map? x) (str/join "; " (for [[k v] x :when (some? v)] (str (name k) ": " (id-words v))))
        (sequential? x) (str/join ", " (map id-words x))
        :else (str x)))

(defn- edge-words
  "An edge [from to relation] in words: «from» —relation→ «to», by their titles."
  [[from to rel]]
  (str "«" (title-of from) "» —" (profile/label (store/profile) (keyword rel)) "→ «" (title-of to) "»"))

(defn- schema-problems
  "A humanized explanation (malli's, or the guard's own {:key [why]}) as
   [path messages] pairs: a vector of texts is the messages at its path, any
   other vector indexes its items (nil = that one is fine)."
  [x path]
  (cond (map? x) (mapcat (fn [[k v]] (schema-problems v (conj path k))) x)
        (and (sequential? x) (every? string? x)) [[path x]]
        (sequential? x) (apply concat (map-indexed #(when (some? %2) (schema-problems %2 (conj path %1))) x))
        (some? x) [[path [(str x)]]]))

(defn- schema-words
  "What a broken shape says, in the page's language: where (field › № of an
   item) and what is wrong, one reason per place; malli's own English stays
   in the banner's details (`error-raw`)."
  [x]
  (str/join "; "
            (for [[path ms] (schema-problems x [])
                  :let [why (distinct (for [m ms]
                                        (condp re-find m
                                          #"^missing required key" (t :ui/schema-missing-key)
                                          #"^disallowed key" (t :ui/schema-extra-key)
                                          #"^unknown event type" (t :ui/schema-unknown-event)
                                          #"^should have at least" (t :ui/schema-too-few)
                                          #"^invalid tuple size|^should be :" (t :ui/schema-wrong-shape)
                                          #"^should be|^invalid type" (t :ui/schema-wrong-kind)
                                          (t :ui/schema-invalid))))]]
              (str (if (seq path)
                     (str/join " › " (for [k path] (if (number? k) (t :ui/schema-nth {"{n}" (inc k)}) (typing/key-name k))))
                     (t :ui/schema-whole))
                   " — " (str/join ", " why)))))

(defn- error-text [{:keys [error detail id]}]
     (case error
       ;; server-first graphs (wiki/Graph-Store.md): the server's guard said no,
       ;; in its own words; or the server was out of reach and the edits went back
       :server-refused (t :ui/error-server-refused {"{why}" (error-text detail)})
       :signed-out (t (if (:another-person? @store/lost) :ui/error-another-person :ui/error-signed-out))
       :server-unreachable (t :ui/error-server-unreachable)
       :another-site (t :ui/error-another-site)
       ;; a view step the server could not replay: taken back (scene/ask!)
       :view-failed (t :ui/view-failed {"{why}" detail})
       :store-refused (t :ui/error-store-refused {"{why}" (error-text detail)})
       :requires-cycle (t :ui/error-cycle {"{detail}" (edge-words detail)})
       ;; a card or a confirmed action made against an older graph (ops/based)
       :stale-base (t :chat/stale-card)
       :was-discarded (i18n/tk (fold/graph-kind (store/kg)) :ui/error-discarded)
       :missing-endpoint (i18n/tk (fold/graph-kind (store/kg)) :ui/error-missing-endpoint)
       :exists (i18n/tk (fold/graph-kind (store/kg)) :ui/error-exists {"{detail}" (title-of detail)})
       :duplicate (t :ui/error-duplicate)
       :in-course (t :ui/error-in-course)
       :storage-full (t :ui/error-storage-full)
       :unknown-route (t :ui/error-unknown-route {"{route}" detail})
       :relation-exists (t :ui/error-relation-exists {"{id}" detail})
       :invalid-schema (t :ui/error-invalid-schema {"{detail}" (schema-words detail)})
       :unknown-relation (t :ui/error-unknown-relation {"{detail}" (id-words detail)})
       :bad-query (t :ui/error-bad-query {"{detail}" (str/join "; " detail)})
       :relation-misfit (t :ui/error-relation-misfit {"{detail}" (edge-words detail)})
       :unknown-node-type (t :ui/error-unknown-node-type {"{detail}" (id-words detail)})
       :profile-locked (t :ui/error-profile-locked)
       :ontology-graph-only (t :ui/error-ontology-graph-only)
       :ontology-elsewhere (t :ui/error-ontology-elsewhere {"{title}" (store/graph-title detail)})
       :ontology-breaks-data (t :ui/error-ontology-breaks-data {"{detail}" (id-words detail)})
       :no-whole-ontology (t :ui/error-no-whole-ontology)
       ;; signed in: hidden from this person or never here — the server does not say which
       :no-ontology (t :ui/error-no-ontology {"{id}" detail})
       :ontology-in-use (if-let [ids (seq (ontology-user-ids detail))]
                          (t :ui/error-ontology-in-use {"{graphs}" (str/join ", " (map #(str "«" (graph-name %) "»") ids))})
                          ;; signed in: only graphs this person may not see
                          (t :ui/error-ontology-in-use-hidden))
       ;; signed in, the server says the same of a graph deleted and of one they have no role on
       :graph-deleted (t (if store/signed-in :ui/error-graph-not-yours :ui/error-graph-deleted) {"{title}" detail})
       ;; their role on it was lowered while they worked
       :role-viewer (t :ui/error-role-viewer {"{title}" detail})
       :graph-id-taken (t :ui/error-graph-id-taken {"{id}" detail})
       :bad-profile (t :ui/error-bad-profile {"{detail}" (schema-words detail)})
       :bad-ontology (t :ui/error-bad-ontology {"{detail}" (str detail)})
       :bad-split (t :ui/error-bad-split {"{detail}" (t (keyword "ui" (str "split-why-" (name detail))))})
       :missing (t :ui/error-missing {"{detail}" (if (sequential? detail) (edge-words detail) (title-of detail))})
       ;; which event, and why: its shape in words, or the guard's refusal
       :bad-import (let [{:keys [event why refused]} detail]
                     (t :ui/error-bad-import
                        {"{detail}" (str (when event (str (t :ui/schema-event {"{id}" event}) ": "))
                                         (cond why (schema-words why) refused (error-text refused) :else ""))}))
       :bad-edn (t :ui/error-bad-edn)
       :duplicate-failed (t :ui/error-duplicate-failed)
       :include-failed (t :ui/error-include-failed)
       :demo-read-only (t :ui/error-demo-read-only)
       ;; an ontology's included declarations (wiki/Ontology-Includes.md): only an include changes them
       :included-read-only (t :ui/error-included-read-only {"{detail}" (if (vector? detail) (edge-words detail) (id-words detail))})
       :own-name-slash (t :ui/error-own-name-slash {"{detail}" (str detail)})
       :unreadable-id (t :ui/error-unreadable-id {"{id}" id})
       ;; records, writers, personal values (wiki/Flow.md § 14: E8, E14)
       :record-read-only (t :ui/error-record-read-only {"{node}" (str "«" (title-of detail) "»")})
       :record-immutable (t :ui/error-record-immutable {"{node}" (str "«" (title-of (first detail)) "»")})
       :field-written-by (let [[n f w] detail] (t :ui/error-field-written-by {"{node}" (str "«" (title-of n) "»") "{field}" f "{client}" w}))
       :personal-not-vaulted (let [[n f] detail] (t :ui/error-personal-not-vaulted {"{node}" (str "«" (title-of n) "»") "{field}" f}))
       ;; a file's (or a hand-made copy's) reference into another graph's vault
       :vault-ref-foreign (let [[n f] detail] (t :ui/error-vault-ref-foreign {"{node}" (str "«" (title-of n) "»") "{field}" f}))
       :vault-unavailable (let [[n f] detail] (t :ui/error-vault-unavailable {"{node}" (str "«" (title-of n) "»") "{field}" f}))
       :bad-object-link (t :ui/error-bad-object-link)
       :past-view (t :ui/error-past-view)
       :not-loaded (t :ui/error-not-loaded)
       :view-not-found (t :ui/error-view-not-found {"{id}" detail})
       ;; typed ontologies (loretile.typing): the first misfit or model problem, and how many
       ;; the reasons in the app's words (their rule codes), never malli's English
       :property-misfit (let [[id kind why coded] (first detail)]
                          (t :ui/error-property-misfit
                             {"{n}" (count detail)
                              "{detail}" (str "«" (title-of id) "»" (when kind (str " (" (profile/kind-label (store/profile) (keyword kind)) ")"))
                                              ": " (fields/misfit-words coded why))}))
       :edge-misfit (let [[from rel to why coded] (first detail)]
                      (t :ui/error-edge-misfit
                         {"{n}" (count detail)
                          "{detail}" (str "«" (title-of from) "» —" (profile/label (store/profile) (keyword rel)) "→ «" (title-of to) "»: "
                                          (fields/misfit-words coded why))}))
       ;; in words: the type's label, the field's, the holder's title (a refused add showed «Service с slug»)
       :identity-taken (let [[kind field v [holder]] (first detail)
                             kg (store/kg) dp (fold/defined kg)
                             f (try (some #(when (= field (:name %)) %) (:fields (typing/describe dp (keyword kind)))) (catch :default _ nil))]
                         (t :ui/error-identity-taken {"{type}" (profile/kind-label (store/profile) (keyword kind))
                                                      "{field}" (if f (fields/field-label f) field) "{value}" (str v)
                                                      "{node}" (or (some-> (get-in kg [:concepts holder]) (profile/shown :title)) holder)}))
       :too-many-links (let [[from rel to mx] detail]
                         ;; in words: the node's title, the relation's and the type's labels, never ids
                         (t :ui/error-too-many-links {"{node}" (str "«" (title-of from) "»") "{relation}" (profile/label (store/profile) (keyword rel))
                                                      "{type}" (str "«" (profile/kind-label (store/profile) (keyword to)) "»") "{max}" mx}))
       ;; in words: where, and how to fix it (loretile.design), e.g. min above max
       :bad-model (let [{[h f] :at fix :fix} (fields/explained (first detail))]
                    (t :ui/error-bad-model {"{n}" (count detail)
                                            "{detail}" (str h (when f (str " · " f)) ": " fix)}))
       (pr-str [error detail])))

;; a refused card in the assistant says why in these same words
(reset! store/error-words error-text)

(defn- error-raw
  "The validator's own text of a broken shape, for an expert — under the
   banner's «details»; nil for any other error."
  [err]
  (let [{:keys [error detail text]} (if (#{:server-refused :store-refused} (:error err)) (:detail err) err)]
    (case error
      :include-failed text
      (:invalid-schema :bad-profile) (pr-str detail)
      :bad-import (some-> (or (:why detail) (:detail (:refused detail))) pr-str)
      nil)))

(defn- dialog-open?
  "Is a dialog open over the page? Its errors show inside it (2026-12-05: a
   banner behind a dimmed backdrop went unseen — «Add» seemed to do nothing)."
  []
  (boolean (or @show-new-concept @link-draft @new-graph-form @duplicating)))

(defn close-dialogs!
  "Every dialog and menu closed — on Escape and on any change of the address (a
   dialog used to stay open and follow to the next page)."
  []
  (overlay/close-menu!)
  (reset! palette-open false) (reset! show-new-concept false) (reset! drawer-open false)
  (reset! link-draft nil) (reset! new-graph-form nil) (reset! duplicating nil))

;; a dialog never follows to another page
;; (nor does a snack's «Undo» leave the map: it belongs to the graph shown there)
(add-watch route ::dialogs (fn [_ _ o n] (when (not= o n)
                                           (close-dialogs!)
                                           (when (and (= :undo (:kind @notice/current)) (not (#{:map :concept} (:view n)))) (notice/dismiss!)))))
;; nor into another graph: «Добавлено: «Сервис»» followed into the next one (novice walk 2026-12-11)
(add-watch store/current ::snack (fn [_ _ o n] (when (not= o n) (notice/dismiss!))))
;; a dialog that writes into the open graph never outlives it (Back to another graph's same page moves no route)
(add-watch store/current ::dialogs (fn [_ _ o n] (when (not= o n) (reset! show-new-concept false) (reset! link-draft nil))))

(defn- losses-banner
  "What went with a graph, or with the right to write to one (`store/losses`):
   a line per graph, its words cut to a few lines, «Copy» for all of them.
   Its × takes it away, no later error, no other graph's loss; by itself goes
   only what is no longer so (`store/revise-loss!`)."
  []
  (when-let [ls (seq @store/losses)]
    [:div.error.losses {:role "alert"}
     [:div.error-text
      (doall
       (for [[gid {:keys [error title words]}] ls]
         ^{:key gid}
         ;; the role is back: no reason any more, only what is not saved in it
         [:div.loss (if error (error-text {:error error :detail title}) (str "«" title "»"))
          (when (seq words)
            (let [said (str/join "; " (map store/said-as words))]
              [:div.loss-words (t :ui/error-lost-with-it {"{list}" said}) (when-not (re-find #"[.!?…]$" said) ".")]))]))]
     (when (some (comp seq :words val) ls)
       [:button.retry.copy-words {:on-click #(copy-words! (str/join "\n\n" (for [{:keys [title words]} (vals ls) :when (seq words)] (str/join "\n" (cons title (map store/said-as words))))))}
        (t :ui/copy-words)])
     [:button {:on-click #(reset! store/losses {}) :title (t :ui/close) :aria-label (t :ui/close)} [icons/icon :close]]]))

(defn error-banner
  "The ONE banner (one error at a time, the latest), under what was lost
   (`losses-banner`). `in-dialog?`: the copy an
   open dialog shows inside it — the page's own stays away meanwhile. No
   connection (`store/lost`): over a minute of it is said in plain words, with
   the operator's address where the site is started again ([:app :start-url]);
   «Retry» says it is trying and when it asked in vain; closed, it stays
   closed until something changes (`sync/lost!`)."
  [& [in-dialog?]]
  (when (= (boolean in-dialog?) (dialog-open?))
   [:<>
    [losses-banner]
    (when-let [err @store/last-error]
    (let [out? (= :server-unreachable (:error err)) signed-out? (= :signed-out (:error err))
          {:keys [long? trying? tried]} (when out? @store/lost)
          start-url (when long? (:start-url llm/backend))]
      [:div.error {:role "alert"}
       [:div.error-text
        (if long? (t :ui/error-unreachable-long) (error-text err))
        (when (and tried (not trying?))
          (str " " (t :ui/retry-failed {"{time}" (.toLocaleTimeString (js/Date. tried) (name @i18n/locale) #js {:timeStyle "medium"})})))
        (when (and (or out? signed-out?) (store/unsaved-personal?)) (str " " (t :ui/unsaved-personal)))
        (when-let [raw (error-raw err)]
          [:details.error-raw [:summary (t :ui/error-details)] [:pre raw]])]
       (when start-url
         [:a.retry.start-again {:href start-url :target "_blank" :rel "noopener"} (t :ui/start-again)])
       (when out?
         [:button.retry {:on-click #(sync/retry!) :aria-busy (boolean trying?)} (t (if trying? :ui/retrying :ui/retry))])
       ;; the page goes through the sign-in again: our own, or one in front of the server — or is
       ;; loaded for who is signed in now
       (when signed-out?
         [:button.retry.sign-in-again {:on-click #(.reload js/location)} (t (if (:another-person? @store/lost) :ui/load-anew :ui/sign-in-again))])
       [:button {:on-click #(do (when (or out? signed-out?) (swap! store/lost assoc :closed? true)) (reset! store/last-error nil))
                 :title (t :ui/close) :aria-label (t :ui/close)} [icons/icon :close]]]))]))

;; kintale's graph-side rail: icon-only round buttons stacked at the
;; map's bottom-right, assistant at the bottom (Denis 2026-09-08 — the
;; header row of labelled buttons was the thing he asked to lose).
(defn- layout-btn
  "Layers (prerequisites left → right) or free physics; switching frames the map.
   Absent where layers change nothing: a graph with no edge of an ordering
   relation (any ontology graph, the platform demo) is free physics either way."
  []
  (let [kg (store/kg)
        ord (profile/ordering-relation (fold/profile kg))
        layers? (= :layers @layout-mode)]
   (when (and ord (some #(= ord (:type %)) (:edges kg)))
    [:button.rbtn.nav-layout {:title (i18n/tk (fold/graph-kind kg) (if layers? :ui/layout-to-free :ui/layout-to-layers))
                              :aria-label (i18n/tk (fold/graph-kind kg) (if layers? :ui/layout-to-free :ui/layout-to-layers))
                              :aria-pressed layers?
                              :on-click (fn []
                                          (let [next (if layers? :free :layers)]
                                            ;; a new layout lays out everything: the places dragged to go
                                            (forget-places!)
                                            (reset! layout-mode next)
                                            (try (.setItem js/localStorage layout-key (name next)) (catch :default _ nil))
                                            (js/setTimeout (partial fit-unless-moved! (js/performance.now) 90) 900)))}
     [icons/icon (if layers? :rows :graph)]])))

(defn- hide-included-btn
  "«Hide included» on an ontology's map that holds includes: its own
   declarations alone, or with what its includes brought. Per graph,
   remembered on this device."
  []
  (when (includes-here? (store/kg))
    (let [gid @store/current
          on? (contains? @hide-included gid)
          label (t (if on? :ui/show-included :ui/hide-included))]
      [:button.rbtn.nav-included {:title label :aria-label label :aria-pressed on?
                                  :on-click (fn []
                                              (let [v (swap! hide-included #(if on? (disj % gid) (conj % gid)))]
                                                (store/write! hide-included-key (js/JSON.stringify (clj->js (vec v))))))}
       [icons/icon :eye]])))

(defn fly-to!
  "Bring a topic into view when it is off screen or under the open panel
   (search, the not-ready list): pans, keeps the zoom. The panel's real
   rectangle is left clear — beside it on a wide screen, below it on a phone."
  [id]
  (when-let [p (and @vb (pos id))]
    (let [{:keys [cx cy w h]} @vb
          k (/ w (max 1 @canvas-w))
          ^js svg (js/document.querySelector ".map-wrap svg.graph")
          ^js pane (js/document.querySelector ".gpopup, .split > .panel, .split > .chat")
          sr (some-> svg .getBoundingClientRect)
          pr (some-> pane .getBoundingClientRect)
          wide? (> (.-innerWidth js/window) 700)
          ;; world units hidden on the right (wide) or at the top (phone)
          right (if (and sr pr wide?) (* k (max 0 (- (.-right sr) (.-left pr)))) 0)
          top (if (and sr pr (not wide?)) (* k (max 0 (- (.-bottom pr) (.-top sr)))) 0)
          x0 (- cx (/ w 2)) x1 (- (+ cx (/ w 2)) right)
          y0 (+ (- cy (/ h 2)) top) y1 (+ cy (/ h 2))
          m (* 1.5 R)]
      (when-not (and (< (+ x0 m) (:x p) (- x1 m)) (< (+ y0 m) (:y p) (- y1 m)))
        (let [tx (+ (:x p) (/ right 2)) ty (- (:y p) (/ top 2)) sx cx sy cy t0 (js/performance.now)]
          (letfn [(step [now]
                    (let [u (min 1 (/ (- now t0) 320)) e (- 1 (js/Math.pow (- 1 u) 3))]
                      (swap! vb assoc :cx (+ sx (* e (- tx sx))) :cy (+ sy (* e (- ty sy))))
                      (when (< u 1) (js/requestAnimationFrame step))))]
            (js/requestAnimationFrame step)))))))

(defn- local-dt
  "A datetime-local input's value (local wall clock) ↔ epoch ms."
  ([ms] (when ms
          (let [d (js/Date. ms) pad #(if (< % 10) (str "0" %) (str %))]
            (str (.getFullYear d) "-" (pad (inc (.getMonth d))) "-" (pad (.getDate d))
                 "T" (pad (.getHours d)) ":" (pad (.getMinutes d))))))
  ([s _] (let [ms (.getTime (js/Date. s))] (when-not (js/isNaN ms) ms))))

(defn- asof-btn
  "The graph as it stood (wiki/Data-Model.md § Bitemporal): two clocks over
   the same log — «as of» = what the changes themselves say (`:ev/ts`), «as
   known by» = what this log had taken in (`:ev/recorded`). Set either and
   every reader shows the past; the rail and the pencils are absent until
   «Now». A native datetime input: the demo's whole history is one morning.
   A novice reads ONE question (novice walk 2026-12-05): «what was the graph
   like on a date» — the second clock waits under «More», in one sentence."
  []
  (r/with-let [open (r/atom false)]
    (let [at @store/as-of
          set-at! (fn [k s] (swap! store/as-of (fn [a] (let [a (if (local-dt s nil) (assoc a k (local-dt s nil)) (dissoc a k))]
                                                        (when (seq a) a)))))]
      [:div.asof-wrap
       [:button.rbtn.nav-asof {:title (t :ui/asof) :aria-label (t :ui/asof) :aria-expanded @open
                               :class (when at "on") :on-click #(swap! open not)}
        [icons/icon :clock]]
       (when @open
         [:div.asof-pop
          [:b (t :ui/asof)]
          [:input.asof-valid {:type "datetime-local" :default-value (local-dt (:valid at)) :aria-label (t :ui/asof)
                              :on-change #(set-at! :valid (.. % -target -value))}]
          (when at
            [:button.primary.asof-now {:on-click #(do (reset! store/as-of nil) (reset! open false))} (t :ui/asof-now)])
          [:details.asof-more {:open (some? (:recorded at))}
           [:summary (t :ui/asof-more)]
           [:p.muted (t :ui/asof-recorded-lead)]
           [:label (t :ui/asof-recorded)
            [:input.asof-recorded {:type "datetime-local" :default-value (local-dt (:recorded at))
                                   :on-change #(set-at! :recorded (.. % -target -value))}]]]])])))

(defn- asof-banner
  "While the map shows the past, it says so in words, with the way back."
  []
  (when-let [at @store/as-of]
    [:div.asof-banner {:role "status"}
     [:span (t :ui/asof-banner {"{at}" (.toLocaleString (js/Date. (or (:valid at) (:recorded at))) (name @i18n/locale)
                                                         #js {:dateStyle "long" :timeStyle "short"})})]
     [:button.primary {:on-click #(reset! store/as-of nil)} (t :ui/asof-back)]]))

(defn- changeset-badge
  "Changesets waiting for the open graph (wiki/Changesets.md): a count on the
   map, the list in the drawer. Absent when nothing waits."
  []
  (let [n (count @cs/pending)]
    (when (pos? n)
      [:button.changeset-badge.nav-changesets {:title (t :ui/changesets) :on-click #(reset! drawer-open true)}
       [icons/icon :inbox] (t :ui/changeset-badge {"{n}" n})])))

(defn- legend-btn
  "What the colours and glyphs mean, one tap away — it lived only in the
   tour (UX review 2026-10-02 #11). Reuses the tour's legend text."
  []
  (r/with-let [open (r/atom false)]
    [:div.legend-wrap
     [:button.rbtn.nav-legend {:title (t :ui/legend) :aria-label (t :ui/legend) :aria-expanded @open
                               :on-click #(swap! open not)} "?"]
     (when @open
       (let [p (store/profile) kg (store/kg)]
         [:div.legend-card {:on-click #(reset! open false)}
          (cond
            ;; an ontology graph: its nodes are types (each coloured as the map does),
            ;; interfaces and value types — told by the marks the map draws
            (:ontology-graph? kg)
            [:<>
             [:b (:title p)]
             [:p.legend-onto
              [:span.legend-type [:i.swatch.sw-type {:style {:background (str "conic-gradient(" (str/join "," (map #(palette-color (:palette p) %) (range 4))) ")")}}] (t :ui/legend-onto-type)]
              [:span.legend-type [:i.swatch.sw-interface] (t :ui/legend-onto-interface)]
              [:span.legend-type [:i.swatch.sw-value-type] (t :ui/legend-onto-value-type)]]
             ;; the relations by their words — «берёт общие поля из», never `implements`
             [:p (str/join " · " (for [r (profile/relations p) :when (not= :grounded-in (:id r))] (edge-label kg (:id r))))]]
            :else
            ;; a custom ontology's legend IS its vocabulary
            [:<>
             [:b (:title p)]
             [:p (for [nt (profile/node-types p)]
                   ^{:key (:id nt)}
                   [:span.legend-type [:i.swatch {:style {:background (or (:color (graph-type-style kg (:id nt))) "var(--muted)")}}] (profile/shown nt :label) " "])]
             [:p (str/join " · " (for [r (profile/relations p) :when (not= :grounded-in (:id r))]
                                   (str (profile/shown r :label) (when (:ordering? r) " →"))))]
             ;; where the graph has a course, the readiness colours and glyphs too
             (when (fold/coursed? kg)
               [:<> [:b (t :tour/legend-t)] [:p (i18n/tk (fold/graph-kind kg) :tour/legend)]])])]))]))

(defn- fullscreen-btn []
  ;; the DOCUMENT, not .map-wrap: fullscreening a container hides every
  ;; sibling (modals, palette) — kintale learned that 2026-07-31
  (r/with-let [fs? (r/atom (boolean (.-fullscreenElement js/document)))
               on-change #(reset! fs? (boolean (.-fullscreenElement js/document)))
               _ (.addEventListener js/document "fullscreenchange" on-change)]
    [:button.rbtn.nav-fs {:title (t :ui/fullscreen) :aria-label (t :ui/fullscreen)
                   :style {:font-size "17px" :line-height 1}
                   :on-click (fn []
                               (if (.-fullscreenElement js/document)
                                 (some-> js/document (.exitFullscreen))
                                 (some-> (.requestFullscreen js/document.documentElement)
                                         (.catch (fn [_])))))}
     (if @fs? "\u29c9" "\u26f6")]
    (finally (.removeEventListener js/document "fullscreenchange" on-change))))

(defonce demos-on?
  ;; an organisation's build ships no demo graphs (`make dist-enterprise`
  ;; writes <meta name="loretile-demos" content="off"> into index.html): every
  ;; demo control is then ABSENT — a picker over files that are not there
  ;; would only fail (Denis 2026-10-20: release without demo graphs)
  (not= "off" (some-> (js/document.querySelector "meta[name=loretile-demos]")
                      (.getAttribute "content"))))

(def demos store/demos)
(def ^:private demo-title store/demo-title)

(defn- demos-here
  "The demos the server holds (it seeds them once, into an empty database):
   a demo it lacks is not offered — picking it opened an empty graph."
  []
  (let [l @sync/listed]
    (when (and demos-on? (sequential? l))
      (let [ids (set (map :id l))]
        (filter #(ids (schema/demo-id (name (first %)))) demos)))))

(defn- open-example!
  "A demo opens as its shared ORIGINAL, read-only (2026-12-09: opening one
   made a copy per browser, in everyone's list — «I did not create copies»);
   `own-copy-note` offers «Дублировать…» (`duplicate-asked!`)."
  [id]
  (-> (sync/open-demo! id (assoc (listed-row id) :title (graph-name id)))
      (.then #(when % (goto! "#/")))))

(defonce duplicating (r/atom nil))   ; nil | [the graph's id, :duplicate | :fork | :extend]

(defn- duplicate-asked!
  "«Дублировать…» on graph `id` (any graph that opens — a read-only example
   among them, 2026-12-09): the form asks its name; nothing marks the new
   graph a copy («a different id, a different name, done»). On an ontology
   (2026-12-24) the same form is FORK (`:fork`, the same copy) or EXTEND
   (`:extend`: a new ontology including `id`'s latest published version)."
  [id & [mode]]
  (reset! duplicating [id (or mode :duplicate)]))

(defn- extend-urn
  "Ontology `id`'s latest published version as an include names it
   (urn:…:1.0.0), or nil — none published: no Extend (absence, never disabled)."
  [id]
  (when-let [v (:version (listed-row id))] (str id ":" v)))

(defn- onto-ways
  "An ontology's two ways on, Extend (when it has a published version) and
   Fork — as `[class mode icon label tip]`; none for a viewer, who makes no graph."
  [id]
  (when-not store/viewer?
    (cond-> []
      (extend-urn id) (conj ["extend-graph" :extend :extend (t :ui/extend) (t :ui/extend-tip)])
      true (conj ["fork-graph" :fork :fork (t :ui/fork) (t :ui/fork-tip)]))))

(defn- duplicate-heading [gid mode]
  (t (case mode :extend :ui/extend-heading :fork :ui/fork-heading :ui/duplicate-heading) {"{title}" (graph-name gid)}))

(defn- duplicate-form
  "The «Дублировать…» form: a name, prefilled «<title> (2)», and under
   «Дополнительно» the URN offered from it (as the «new graph» form's), checked
   as typed. «Создать» makes the graph (sync/duplicate!) and opens it. EXTEND
   whose include failed keeps the form and says so: the ontology is `made`,
   and «Создать» includes into it again."
  [gid mode close!]
  (let [title (r/atom (if (= :extend mode)
                        (t :ui/extend-name {"{title}" (graph-name gid)})
                        (str (graph-name gid) " (2)")))
        urn (r/atom (urn-of @title))
        typed? (r/atom false)
        made (r/atom nil)]
    (fn [gid mode close!]
      (let [id (str/trim @urn)
            problem (when (and (seq id) (not @made)) (urn-problem id))
            done #(when % (close!) (goto! "#/"))
            go! (fn []
                  (let [tt (str/trim @title)]
                    (when (and (seq tt) (or @made (not (urn-problem id))))
                      (when @typed? (store/write! urn-org-key (second (str/split id #":"))))
                      (if (= :extend mode)
                        ;; a new ontology, opened, that INCLUDES the latest published version
                        ;; (POST api/graph/include — wiki/Ontology-Includes.md): its own types go beside
                        (when-let [inc (extend-urn gid)]
                          (when-let [oid (or @made (store/new-ontology-graph! tt nil id))]
                            (p/then (sync/start-from-pack! oid inc)
                                    (fn [err]
                                      (cond (nil? err) (done true)
                                            (= :include-failed (:error err)) (reset! made oid)
                                            ;; its first write never stored: nothing left behind, «Создать» makes it anew
                                            :else (store/delete-graph! oid))))))
                        (-> (sync/duplicate! gid id tt) (p/then done))))))]
        [:div.form.duplicate-form {:class (when (= :extend mode) "extend-form")}
         [:h3 [icons/icon (case mode :extend :extend :fork :fork :graph)] " " (duplicate-heading gid mode)]
         [error-banner true]
         [:input.duplicate-name {:default-value @title :ref focus! :aria-label (t :ui/new-graph-name)
                                 :on-key-down #(when (= "Enter" (.-key %)) (go!))
                                 :on-change #(let [v (.. % -target -value)]
                                               (reset! title v)
                                               (when-not @typed? (reset! urn (if (str/blank? v) "" (urn-of v)))))}]
         [:details.new-graph-more
          [:summary (t :ui/new-graph-more)]
          [:label (t :ui/graph-id) " "
           [:input.duplicate-id {:value @urn :spell-check false :auto-capitalize "off" :auto-complete "off"
                                 :aria-invalid (boolean problem)
                                 :on-change #(do (reset! urn (.. % -target -value)) (reset! typed? true))}]]]
         (when problem [:p.form-problem (t problem {"{id}" id})])
         [:div.row
          [:button.primary.duplicate-go {:on-click go!} (t :ui/create)]
          [:button.duplicate-cancel {:on-click close!} (t :ui/cancel)]]]))))

(defn- duplicate-modal []
  (when-let [[gid mode] @duplicating]
    [dialog {:class "modal" :label (duplicate-heading gid mode) :on-close #(reset! duplicating nil)}
     ^{:key (str gid mode)} [duplicate-form gid mode #(reset! duplicating nil)]]))

(defn- help-command
  "«Справка» (novice walk 2026-12-05): the guide course — a demo graph —
   opened as a LEARNER takes it, on its start page (2026-12-06: it dropped
   her into the author's map of the original), brought here first when it is
   not yet: the ORIGINAL, read-only — a learner's attempts are not graph
   writes (learn.cljs). nil (absent) where the server holds no guide."
  []
  (let [id (schema/demo-id "guide")]
    (when (or (some #(= id (:id %)) @store/graphs) (some #(= :guide (first %)) (demos-here)))
      {:label (t :ui/help) :icon :info
       ;; the guide holds two courses: Help opens the team's (kg/demo/build_courses.py
       ;; COURSES — «loretile-guide»; the IT one is beside it in the catalog)
       :run #(let [ids (concat (map :id (:courses (listed-row id))) (keys (:courses (store/kg-of id))))
                   cid (or (some #{"loretile-guide"} ids) (first ids))]
               (-> (sync/open-demo! id (assoc (listed-row id) :title (demo-title id)))
                   (p/then (fn [ok] (when ok (goto! (if cid (str "#/learn/" (js/encodeURIComponent cid)) "#/courses")))))))})))

(declare demo-slug)

(defn- own-copy-note
  "A demo's shared original is read-only: instead of controls that can only
   fail (add, link, the course door — novice walk 2026-12-06), one way on —
   «Дублировать…»'s form (2026-12-09), said as what it gives — «Сделать свой
   граф…» (#12): a graph of the person's own, named by them. Beside it,
   quieter, on a data example whose ontology the «new graph» form lists: that
   form with the ontology chosen, for an EMPTY graph on it. An ONTOLOGY
   example (2026-12-24, Denis: «make nice icons in the Graphs view», not
   buttons in a banner) says only where its ways on are — Extend and Fork
   in the graph menu above (and in the Graphs view)."
  []
  (let [id @store/current]
    (when (and (store/demo-original? id) (not store/viewer?))
      (let [kind (fold/graph-kind (store/kg)) oid (get-in (store/kg) [:ontology :graph])]
        (if (= :ontology kind)
          [:div.hint.original-note {:role "note"}
           [:span (t (if (extend-urn id) :ui/original-read-only-onto :ui/original-read-only-onto-fork))]]
          [:div.hint.original-note {:role "note"}
           [:span (i18n/tk kind :ui/original-read-only)] " "
           [:button.primary.duplicate-open {:on-click #(duplicate-asked! id)} (i18n/tk kind :ui/make-own)]
           (when (and (= :data kind) (listed-model? oid))
             [:button.empty-open {:on-click #(new-graph-asked! oid)} (t :ui/start-on-ontology)])])))))

(defn- app-version
  "The release a bundle was built as (`make dist` stamps
   <meta name=\"loretile-version\"> — a zip, a tar.gz, the Docker image), else
   the deploy's cache-busted bundle name (main-<sha>.js), else dev. Without the
   meta every release said «v dev» (2026-11-25)."
  []
  (or (some-> (js/document.querySelector "meta[name='loretile-version']") (.getAttribute "content") not-empty)
      (some->> (js/document.querySelector "script[src*='main']") (.-src)
               (re-find #"main-([a-z0-9+]+)\.js") second)
      "dev"))

;; kintale's settings page: general first, then one section per feature
;; that has something to configure — the assistant key today, more later
(defn- author-section
  "Your name on every change from this device (2026-10-21: every change was
   «denis»). Written into each graph you change, so an exported graph says
   who added what. Semi-controlled like every form here."
  []
  (let [d (r/atom nil)]
    (fn []
      ;; signed in by the proxy: nothing to set — the top bar names the person
      (when-not store/signed-in
      [:section.author
       [:h3 (t :ui/author-heading)]
       [:p.muted (t :ui/author-lead)]
       [:div.row
        [:input.author-name {:placeholder (t :ui/author-placeholder) :default-value (:name @store/author)
                             :on-change #(reset! d (.. % -target -value))}]
        [:button.primary.author-save
         {:on-click (fn [_] (when (store/set-author-name! (or @d (:name @store/author) "")) (snack! (t :ui/author-saved))))}
         (t :ui/owner-save)]]]))))

(defn- server-cap
  "The server's own cap ([:llm :daily-tokens]), all its callers together —
   only when one is set."
  []
  (r/with-let [u (r/atom nil) _ (p/then (llm/server-usage) #(reset! u %))]
    (when-let [{:keys [used cap]} @u]
      [:p.muted.server-cap (t :ui/server-cap-usage {"{used}" (local-n used) "{cap}" (local-n cap)})])))

(defn- budget-section
  "Caps day one (Ethics): the day's tokens against the budget, editable."
  []
  (let [{:keys [tokens calls corrupt]} (llm/usage) budget (llm/daily-budget)]
    [:section.budget
     [:h3 (t :ui/budget-heading)]
     [:input.budget-input {:type "number" :min 1000 :step 10000 :default-value budget
                           :on-change #(llm/set-daily-budget! (js/parseInt (.. % -target -value)))}]
     [:p.muted.budget-usage (t :ui/budget-usage {"{used}" (local-n tokens) "{budget}" (local-n budget) "{calls}" (local-n calls)})]
     (when (or corrupt (nil? budget)) [:p.budget-corrupt (t :ui/budget-corrupt)])
     [server-cap]]))

(defn- cq-form
  "A competency question (wiki/Profiles.md): the question in words, and —
   so the fold can CHECK it — the relation that answers it, from which node
   type, read from which end. Semi-controlled like every form on the map."
  [_]
  (let [q (r/atom "") rel (r/atom "") from (r/atom "") dir (r/atom "out") as-query (r/atom false) qtext (r/atom "")]
    (fn [kg]
      (let [p (fold/defined kg)
            query-ok? (and @as-query (not (str/blank? @qtext)) (:plan (filters/check-query @qtext)))]
      [:div.onto-form.cq-form
       [:input.cq-q {:placeholder (t :ui/cq-question-placeholder) :default-value @q :aria-label (t :ui/cq-question-placeholder)
                     :on-change #(reset! q (.. % -target -value))}]
       ;; asked as a QUERY (loretile.query): the nodes it returns are where the graph is silent
       [:label.check.cq-as-query [:input {:type "checkbox" :checked @as-query :on-change #(swap! as-query not)}] " " (t :ui/cq-as-query)]
       (when @as-query
         [:<> [:p.muted.cq-query-hint (t :ui/cq-query-hint)]
          [filters/editor {:lang :query :example :gap :rows 4 :initial @qtext :on-change #(reset! qtext %)}]])
       (when-not @as-query
       [:select.cq-rel {:value @rel :on-change #(reset! rel (.. % -target -value))}
        [:option {:value ""} (t :ui/cq-no-pattern-opt)]
        (for [r (profile/relations p) :when (not= :grounded-in (:id r))]
          ^{:key (:id r)} [:option {:value (name (:id r))} (str (t :ui/cq-pattern) " " (profile/shown r :label))])])
       (when (and (not @as-query) (seq @rel))
         [:<>
          [:select.cq-dir {:value @dir :on-change #(reset! dir (.. % -target -value))}
           [:option {:value "out"} (t :ui/cq-dir-out)]
           [:option {:value "in"} (t :ui/cq-dir-in)]]
          [:select.cq-from {:value @from :on-change #(reset! from (.. % -target -value))}
           [:option {:value ""} (t :ui/cq-any-type)]
           (for [nt (profile/node-types p)]
             ^{:key (:id nt)} [:option {:value (name (:id nt))} (profile/shown nt :label)])]])
       ;; absent until there is a question to add (never a disabled button) — and, asked as a query, one that fits
       (when (and (not (str/blank? @q)) (or (not @as-query) query-ok?))
       [:button.primary.cq-add
        {:on-click (fn [_]
                     (store/after! (store/append!
                                    (ops/raise-cq (cond-> {:id (str "cq-" (random-uuid)) :question (str/trim @q)}
                                                    @as-query (assoc :query (str/trim @qtext))
                                                    (and (not @as-query) (seq @rel)) (assoc :pattern (cond-> {:relation (keyword @rel)}
                                                                                 (seq @from) (assoc :from-type (keyword @from))
                                                                                 (= "in" @dir) (assoc :inverse? true))))))
                                   #(when (nil? %)
                                      (snack! (t :ui/cq-added))
                                      (reset! q "") (reset! qtext ""))))}
        (t :ui/add-cq)])]))))

(defn- whole-graph-report
  "A graph held as a window: the server's count over the whole graph
   (`sync/report`); nil for a graph held whole (the fold counts it here)."
  []
  (when (store/windowed?) (or (sync/report @store/current) {})))

(defn- report-note
  "A graph held as a window whose report has not come yet: a line saying it
   is asked for, or that the server could not count it; nil otherwise."
  []
  (when (and (store/windowed?) (nil? (sync/report @store/current)))
    [:p.muted.report-note (t (if (sync/report-failed? @store/current) :ui/report-failed :ui/server-graphs-loading))]))

(defn- title-in
  "Topic `id`'s title: in the graph here, else as the server's report names it."
  [kg id]
  (or (some-> (get-in kg [:concepts id]) (profile/shown :title)) (get-in (whole-graph-report) [:titles id]) id))

(defn- cq-section
  "Competency questions with their check — what the graph must answer and
   where it is silent. Computed by the fold (never the model's opinion) — by
   the server over the whole graph when the browser holds a window of it."
  [kg]
  (let [;; a question asked as a query is counted by the server (it runs queries): the server's report then
        server? (or (store/windowed?) (some :query (vals (:cqs kg))))
        report (if server? (:cqs (sync/report @store/current)) (fold/cq-report kg))
        answered (reduce + (keep (comp :answered :check) report))
        asked (reduce + (keep (comp :asked :check) report))
        ;; read once here: the rows below are a lazy `for`
        ws (watches/of-graph)]
    [:section.cqs
     [:h3 (t :ui/cqs) (when (pos? asked) [:span.muted.cq-tracker " · " (t :ui/cq-tracker {"{a}" answered "{n}" asked})])]
     [:p.muted (t :ui/cqs-hint)]
     (when (and server? (nil? (sync/report @store/current)))
       [:p.muted.report-note (t (if (sync/report-failed? @store/current) :ui/report-failed :ui/server-graphs-loading))])
     (for [{:keys [id question pattern query check]} report
           :let [inherited? (get-in kg [:cqs id :inherited?])
                 check (when-not (:ontology-graph? kg) check)]]
       ^{:key id}
       [:div.cq-row {:class (when inherited? "inherited")}
        [:span.q question
         (when pattern [:span.muted (str " [" (edge-label kg (:relation pattern))
                                        (when (:from-type pattern) (str " · " (profile/kind-label (store/profile-of kg) (:from-type pattern))))
                                        (when (:inverse? pattern) " ←") "]")])
         (when query [:code.cq-query query])]
        (cond
          ;; asked as a query: what it returns, counted
          (and query (seq (:problems check))) [:span.gap (t :ui/cq-query-broken {"{why}" (filters/problems-text (:problems check) (:why check))})]
          (and query (:ontology-graph? kg)) [:span.muted (t :ui/cq-checked-in-graphs)]
          (and query (zero? (:count check 0)) check) [:span.ok (t :ui/cq-query-none)]
          (and query check)
          [:span.gap (t :ui/cq-query-gaps {"{n}" (:count check)})
           (for [g (:gaps check)]
             ^{:key g} [:a {:href (str "#/c/" (js/encodeURIComponent g))} (title-in kg g) " "])]
          query nil
          :else
        (if check
          [:span {:class (if (seq (:gaps check)) "gap" "ok")}
           (t :ui/cq-answered {"{a}" (:answered check) "{n}" (:asked check)})
           (when (seq (:gaps check))
             [:span.muted " · " (t :ui/cq-gaps)
              (for [g (:gaps check)]
                ^{:key g} [:a {:href (str "#/c/" (js/encodeURIComponent g))} (title-in kg g) " "])])]
          (cond (:ontology-graph? kg) [:span.muted (t :ui/cq-checked-in-graphs)]
                :else [:span.muted (t :ui/cq-no-pattern)])))
        ;; told in a conversation when its gaps change (not on an ontology graph: asked of the graphs on it)
        (when (and check (writable?) (not (:ontology-graph? kg)))
          (let [w (watches/watching ws "question" id)]
            [:span.cq-watch [watches/choice "question" id w snack!]]))
        (if inherited?
          [:span.muted.cq-inherited (t :ui/cq-inherited)]
          [rm-btn id (ops/retire-cq id)])])
     ^{:key (str "cq-form-" (count report))} [cq-form kg]]))

(defn- pitfalls-section
  "What the fold sees without a model (both-ways use of a directed relation,
   isolated nodes, unused types and relations), and the one tap that asks
   the model for the questions the vocabulary cannot answer yet."
  [kg]
  (let [pits (if-let [r (whole-graph-report)] (:pitfalls r) (fold/ontology-pitfalls kg))
        tname (fn [k] (or (profile/kind-label (store/profile-of kg) k) (name k)))]
    [:section.pitfalls
     [:h3 (t :ui/pitfalls)]
     (cond
       (report-note) (report-note)
       (empty? pits) [:p.muted (t :ui/pitfalls-none)]
       :else
       (for [[i {:keys [kind detail]}] (map-indexed vector pits)]
         ^{:key i}
         [:div.pit-row
          (case kind
            :symmetric-use (let [[a b type] detail]
                             (t :ui/pit-symmetric {"{a}" (title-in kg a) "{b}" (title-in kg b)
                                                   "{rel}" (edge-label kg type)}))
            :isolated [:<> (t :ui/pit-isolated) " " [:a {:href (str "#/c/" (js/encodeURIComponent detail))} (title-in kg detail)]]
            :unused-type (t :ui/pit-unused-type {"{t}" (tname detail)})
            :unused-relation (t :ui/pit-unused-relation {"{rel}" (edge-label kg detail)})
            (pr-str detail))]))
     (let [more (- (or (:isolated-total (whole-graph-report)) 0) (count (filter #(= :isolated (:kind %)) pits)))]
       (when (pos? more) [:div.pit-row.muted (t :ui/pit-isolated-more {"{n}" more})]))
     (when (llm/ready?)
       [:button.probe-ontology {:on-click (fn [] (chat/probe-ontology!) (goto! "#/chat"))} (t :ui/probe-ontology)])]))

(defn- owner-section
  "Who answers for the graph (Netflix UDA: every domain model has an
   owner) — a team and how to reach it, in the log, so it exports and an
   agent reads it first in describe-ontology."
  [_]
  (let [team (r/atom nil) contact (r/atom nil)]
    (fn [kg]
      (let [o (:owner kg)]
        (if (store/read-only? @store/current)
          ;; a shared original takes no write: who answers for it, read only — or nothing
          (when (seq (:team o))
            [:section.owner
             [:h3 (t :ui/owner)]
             [:p.owner-read (:team o) (when (seq (:contact o)) (str " · " (:contact o)))]])
        [:section.owner
         [:h3 (t :ui/owner)]
         [:p.muted (t :ui/owner-hint)]
         [:div.onto-form.owner-form
          [:input.owner-team {:placeholder (t :ui/owner-team-placeholder) :default-value (or (:team o) "")
                              :on-change #(reset! team (.. % -target -value))}]
          [:input.owner-contact {:placeholder (t :ui/owner-contact-placeholder) :default-value (or (:contact o) "")
                                 :on-change #(reset! contact (.. % -target -value))}]
          [:button.primary.owner-save
           {:on-click (fn [_]
                        (let [tm (str/trim (or @team (:team o) "")) ct (str/trim (or @contact (:contact o) ""))]
                          (when (seq tm)
                            (store/after! (store/append! (ops/set-owner (cond-> {:team tm} (seq ct) (assoc :contact ct))))
                                          #(when (nil? %) (snack! (t :ui/owner-saved)))))))}
           (t :ui/owner-save)]]])))))

(def color-schemes ["default" "blueprint" "warm"])

(defn color-scheme
  "How a graph's map is drawn: its `:color-scheme` property, else blueprint
   for a graph describing types, else the default."
  [kg]
  (or (get-in kg [:graph :color-scheme]) (if (:ontology-graph? kg) "blueprint" "default")))

(defn- type-style-rows
  "The graph's own style per type (its meta, `:type-style`): colour and icon
   over what the ontology gives; × goes back to the ontology's."
  [kg]
  (let [p (fold/profile kg)
        styles (or (get-in kg [:graph :type-style]) {})
        put! (fn [kind props]
               (let [m (into {} (remove (comp nil? val)) (merge (get styles kind) props))]
                 (store/append! {:ev/type :change
                                 :ops [[:graph-set {:type-style (if (seq m) (assoc styles kind m) (dissoc styles kind))}]]})))]
    (when-not (:ontology-graph? kg)
      [:div.type-styles
       [:h4 (t :ui/type-styles)]
       (for [nt (profile/node-types p)]
         ^{:key (:id nt)}
         [:div.type-style-row
          [:span.type-style-name (profile/shown nt :label)]
          [style-controls (graph-type-style kg (:id nt)) (get styles (:id nt)) #(put! (:id nt) %)]])])))

(defn- graph-props-section
  "The open graph's own properties: its map's colour scheme, the property
   shown under node titles, and its style per type — `graph-set` ops."
  [kg]
  [:section.graph-props
   [:h3 (t :ui/graph-props)]
   (when-let [ks (seq (prop-keys kg))]
     [:label (t :ui/map-prop) " "
      [:select.map-prop {:value (or (some-> (get-in kg [:graph :map-prop]) name) "")
                         :on-change #(store/append! {:ev/type :change
                                                     :ops [[:graph-set {:map-prop (let [v (.. % -target -value)] (when (seq v) v))}]]})}
       [:option {:value ""} (t :ui/map-prop-none)]
       (for [k ks] ^{:key k} [:option {:value (name k)} (name k)])]])
   [type-style-rows kg]
   [:label (t :ui/color-scheme) " "
    [:select.color-scheme {:value (color-scheme kg)
                           :on-change #(store/append! {:ev/type :change
                                                       :ops [[:graph-set {:color-scheme (.. % -target -value)}]]})}
     (for [c color-schemes] ^{:key c} [:option {:value c} (t (keyword "ui" (str "scheme-" c)))])]]])

(defn- migration-section
  "The open graph is held on an old ontology version (it would lose types
   or relations its data uses): choose what each dropped one becomes, then
   take the new version — retyping and the new copy in one change
   (2026-11-20; the graph used to stay stuck)."
  []
  (let [plan (r/atom {:types {} :relations {}})]
    (fn []
      (when-let [{:keys [breaks latest]} (store/stuck)]
        (let [k (store/kg)
              old (fold/profile k)
              n-kind (frequencies (keep :kind (vals (:concepts k))))
              n-rel (frequencies (map :type (:edges k)))
              types (:node-types latest)
              rels (remove #(= :grounded-in (:id %)) (:relations latest))
              chosen-type #(get-in @plan [:types %] (:id (first types)))
              chosen-rel #(get-in @plan [:relations %] :remove)]
          [:section.migration
           [:h3 (t :ui/migration-heading)]
           [:p.muted (t :ui/migration-lead {"{onto}" (store/graph-title (get-in k [:ontology :graph]))})]
           (for [kind (:node-types breaks)]
             ^{:key (str "t" kind)}
             [:div.migration-row
              [:span (t :ui/migration-type {"{type}" (profile/kind-label old kind) "{n}" (get n-kind kind 0)})]
              [:select.migrate-type {:value (name (chosen-type kind))
                                     :on-change #(swap! plan assoc-in [:types kind] (keyword (.. % -target -value)))}
               (for [nt types] ^{:key (:id nt)} [:option {:value (name (:id nt))} (profile/shown nt :label)])]])
           (for [rel (:relations breaks)]
             ^{:key (str "r" rel)}
             [:div.migration-row
              [:span (t :ui/migration-relation {"{rel}" (profile/label old rel) "{n}" (get n-rel rel 0)})]
              [:select.migrate-relation {:value (if (= :remove (chosen-rel rel)) "" (name (chosen-rel rel)))
                                         :on-change #(swap! plan assoc-in [:relations rel]
                                                            (let [v (.. % -target -value)] (if (seq v) (keyword v) :remove)))}
               [:option {:value ""} (t :ui/migration-remove-links)]
               (for [r rels] ^{:key (:id r)} [:option {:value (name (:id r))} (profile/shown r :label)])]])
           [:button.primary.migrate-go
            {:on-click (fn []
                         (let [p {:types (into {} (for [kind (:node-types breaks)] [kind (chosen-type kind)]))
                                  :relations (into {} (for [rel (:relations breaks)] [rel (chosen-rel rel)]))}]
                           (store/after! (store/migrate! p)
                                         #(if % (reset! store/last-error %) (snack! (t :ui/migration-done))))))}
            (t :ui/migration-go)]])))))

(defonce ^{:doc "«Сменить онтологию…» open: {:graph gid :target oid?} — the panel on
  graph gid's model page (2026-12-06), `target` preselected."}
  rebind (r/atom nil))

(defn- rebind-asked!
  "«Сменить онтологию…» for graph `gid` (onto `target`, when given): its model
   page with the panel open — the graph brought here first if it is not."
  [gid & [target]]
  (let [go! #(do (reset! rebind {:graph gid :target target})
                 (goto! (str "#/g/" (js/encodeURIComponent gid) "/ontology")))]
    (if (store/graph-on-device? gid)
      (go!)
      (-> (sync/open-server-graph! (assoc (listed-row gid) :title (graph-name gid)))
          (.then (fn [g] (when g (go!))))))))

(defn- rebind-words
  "What moving graph `kg` (on profile `old`) onto profile `new` with
   `mapping` would still break — the guard's problems (`store/rebind-problems`)
   in plain words, one line each. `ro?`: the new model is a shared example
   (read-only) — what it would need is never asked of it: duplicate it."
  [kg old new mapping problems ro?]
  (let [title #(or (some-> (get-in kg [:concepts %]) (profile/shown :title)) %)
        kind-of #(let [k (get-in kg [:concepts % :kind])] (get mapping k k))
        n-rel (frequencies (map :type (:edges kg)))]
    (mapcat
     (fn [{:keys [error detail] :as x}]
       (case error
         :ontology-breaks-data
         (concat (for [k (:node-types detail)] (t :ui/rebind-unmapped {"{type}" (profile/kind-label old k)}))
                 (for [r (:relations detail)] (t (if ro? :ui/rebind-lost-relation-ro :ui/rebind-lost-relation) {"{rel}" (profile/label old r) "{n}" (get n-rel r 0)})))
         :unknown-node-type [(t :ui/rebind-untyped)]
         :relation-misfit
         (let [[from to rel] detail]
           [(t (if ro? :ui/rebind-misfit-edge-ro :ui/rebind-misfit-edge) {"{from}" (title from) "{to}" (title to) "{rel}" (profile/label new rel)
                                       "{a}" (profile/kind-label new (kind-of from)) "{b}" (profile/kind-label new (kind-of to))})])
         :property-misfit
         (for [[id kind why coded] detail]
           (str "«" (title id) "» (" (profile/kind-label new (keyword kind)) "): " (fields/misfit-words coded why)))
         [(error-text x)]))
     problems)))

(defn- rebind-section
  "«Сменить онтологию…» (2026-12-06): any whole model the server holds, the
   types this graph uses that it lacks — each mapped to one of its types
   (offered: the same label, else a type of the same interface) — and a
   PREVIEW, nothing written: what would still break, in words. «Сменить»
   only when nothing does (absence: what to fix is said instead) — ONE
   change, undone like any edit."
  [kg]
  (r/with-let [choice (r/atom {})]   ; {:target oid, oid {kind new-kind-or-nil}}
    (let [here (get-in kg [:ontology :graph])
          models (vec (remove #{here} (ready-models)))
          oid (or (some (set models) [(:target @choice) (:target @rebind)]) (first models))
          new (some-> oid store/ontology-latest profile/normalize)
          old (fold/profile kg)
          used (fold/used-kinds kg)
          lacking (when new (sort-by name (remove #(profile/node-type-of new %) (keys used))))
          ;; a type the new model has under another id (the same name): moved over, never asked
          ;; (novice walk 2026-12-11: «Сервис» listed as missing, «Сервис» preselected)
          norm #(str/lower-case (str/trim (str %)))
          same (fn [k] (let [l (norm (profile/kind-label old k))]
                         (:id (first (filter #(= l (norm (:label %))) (profile/node-types new))))))
          asked (remove same lacking)
          picked (fn [k] (let [m (get @choice oid)] (if (contains? m k) (get m k) (or (same k) (fold/rebind-suggestion old new k)))))
          mapping (into {} (for [k lacking :let [v (picked k)] :when v] [k v]))
          ;; ponytail: judged on the rows held here — a big graph held as a window
          ;; is judged whole by the server when «Сменить» writes
          words (when new (rebind-words kg old new mapping (store/rebind-problems oid mapping) (store/demo-original? oid)))]
      [:section.rebind {:role "dialog" :aria-label (t :ui/rebind-heading)}
       [:h3 (t :ui/rebind-heading)]
       [:p.muted (t :ui/rebind-lead) " " (t (if (openable? here) :ui/rebind-undoable :ui/rebind-one-way))]
       (if (empty? models)
         [:p.muted.rebind-no-models (t :ui/rebind-no-models)]
         [:<>
          [:label (t :ui/rebind-target) " "
           [:select.rebind-target {:value oid :on-change #(swap! choice assoc :target (.. % -target -value))}
            (for [m models] ^{:key m} [:option {:value m} (graph-name m)])]]
          (if-not new
            [:p.muted (t :ui/server-graphs-loading)]
            [:<>
             (when (seq asked)
               [:div.rebind-types
                [:p (t :ui/rebind-types)]
                (doall
                 (for [k asked]
                   ^{:key k}
                   [:div.migration-row.rebind-row
                    [:span (t :ui/rebind-type {"{type}" (profile/kind-label old k) "{n}" (get used k)})]
                    [:select.rebind-type {:data-kind (name k) :value (or (some-> (get mapping k) name) "")
                                          :on-change #(swap! choice assoc-in [oid k] (let [v (.. % -target -value)] (when (seq v) (keyword v))))}
                     [:option {:value ""} (t :ui/rebind-choose)]
                     (for [nt (profile/node-types new)] ^{:key (:id nt)} [:option {:value (name (:id nt))} (profile/shown nt :label)])]]))])
             (if (seq words)
               [:div.rebind-breaks
                [:p (t :ui/rebind-breaks)]
                [:ul (for [[i w] (map-indexed vector words)] ^{:key i} [:li.rebind-problem w])]]
               [:<>
                [:p.rebind-ok (t :ui/rebind-ok)]
                [:button.primary.rebind-go
                 {:on-click #(store/after! (store/rebind! oid mapping)
                                           (fn [err]
                                             (if err
                                               (reset! store/last-error err)
                                               (do (reset! rebind nil)
                                                   (snack! (t :ui/rebind-done {"{title}" (graph-name oid)}))))))}
                 (t :ui/rebind-go)]])])])
       [:button.rebind-cancel {:on-click #(reset! rebind nil)} (t :ui/cancel)]])))

(defn- ontology-users-section
  "An ontology graph's own page: the graphs on this device that use it, and
   a new graph that does."
  []
  (let [oid @store/current
        users (ontology-user-ids oid)]
    [:section.ontology-users
     [:h3 (t :ui/ontology-users)]
     (if (seq users)
       [:ul (for [id users] ^{:key id}
              [:li (if (store/graph-on-device? id)
                     [:a {:href (str "#/g/" (js/encodeURIComponent id) "/")} (graph-name id)]
                     [:button.link {:on-click #(-> (sync/open-server-graph! (assoc (listed-row id) :title (graph-name id)))
                                                   (.then (fn [gid] (when gid (goto! "#/")))))}
                      (graph-name id)])])]
       [:p.muted (t :ui/ontology-users-none)])
     [:button.new-graph-from-ontology
      ;; refused BEFORE a graph is made: an unfinished ontology left an
      ;; empty unbound graph behind
      {:on-click (fn []
                   (if-not (store/whole-ontology? oid)
                     (reset! store/last-error {:error :no-whole-ontology})
                     (new-graph-asked! oid)))}
      (t :ui/new-graph-from-ontology)]]))

(defn- onto-id
  "A type's, relation's or format's id as a muted second line under its
   label — what exports and agents read; nothing when it says the same."
  [id label]
  (when (not= (name id) (str label))
    [:code.onto-id {:title (t :ui/onto-id-hint)} (name id)]))

(defn- open-graph!
  "Open graph `id`: by its link when opened here, else brought here first."
  [id]
  (if (store/graph-on-device? id)
    (goto! (str "#/g/" (js/encodeURIComponent id) "/"))
    (-> (sync/open-server-graph! (assoc (listed-row id) :title (graph-name id)))
        (.then (fn [gid] (when gid (goto! "#/")))))))

(defn- holder-href
  "Where a type, interface or value type `h` (its id as text) opens: its
   node's popup in an ontology graph, in the bound graph's ontology for a
   data graph; nil for anything else (a relation) and where this person may
   not open that ontology."
  [kg h]
  (let [bound (get-in kg [:ontology :graph])]
    (cond (and (:ontology-graph? kg) (get-in kg [:concepts h])) (str "#/c/" (js/encodeURIComponent h))
          (and bound (openable? bound)
                     (or (some #(= h (name (:id %))) (:node-types (fold/profile kg)))
                         (some #(= h (name (:id %))) (:interfaces (fold/profile kg)))
                         (some #(= h (name (:id %))) (:value-types (fold/profile kg)))))
          (str "#/g/" (js/encodeURIComponent bound) "/c/" (js/encodeURIComponent h)))))

(defn- model-check-section
  "The ontology's model check (loretile.typing/problems) in words: each
   problem where it is (a link to its type or field), how to fix it and the
   principle it breaks (loretile.design). Nothing while the model is clean."
  [kg p]
  (when-let [ps (seq (typing/problems p))]
    [:section.model-check
     [:h3 (t :ui/model-check) [:span.badge.problem-badge (count ps)]]
     [:p.muted (t :ui/model-check-hint)]
     [:ul.model-problems
      (for [[i pr] (map-indexed vector ps)
            :let [{[h f] :at :keys [fix rule]} (fields/explained pr)
                  href (holder-href kg h)
                  where (str h (when f (str " · " f)))]]
        ^{:key i}
        [:li.model-problem
         (if href [:a.mp-where {:href href} where] [:b.mp-where where])
         [:span.mp-fix " — " fix]
         (when rule [:span.mp-rule.muted (t :ui/model-check-principle {"{rule}" rule})])])]]))

(defn- interfaces-section
  "An ontology's interfaces: what each extends, the types that implement it
   and the fields it declares. Nothing when it has none."
  [kg p]
  (when-let [is (seq (:interfaces p))]
    [:section.onto-interfaces
     [:h3 (t :ui/interfaces)]
     [:table.onto
      [:thead [:tr [:th] [:th (t :ui/iface-members)] [:th (t :ui/iface-fields)]]]
      [:tbody
       (for [{:keys [id label extends fields]} is
             :let [members (for [nt (profile/node-types p) :when (contains? (set (:implements nt)) id)] (profile/shown nt :label))
                   href (holder-href kg (name id))]]
         ^{:key id}
         [:tr
          [:td.onto-name (if href [:a {:href href} label] label)
           (when (seq extends) [:span.muted (str " ⊂ " (str/join ", " (map #(or (:label (first (filter (fn [i] (= % (:id i))) is))) (name %)) extends)))])
           (onto-id id label)]
          [:td.muted (if (seq members) (str/join ", " members) "—")]
          [:td.muted (if (map? fields) (str/join ", " (sort (keys fields))) "—")]])]]]))

(defn- value-type-words
  "A value type's declaration in words: its base, limits, an example, its
   values; a pattern by its example, the pattern itself behind an ⓘ."
  [{:keys [value min max pattern enum example]}]
  (let [ex (when (some? example) (t :ui/vt-example {"{x}" (str example)}))
        info (when (seq pattern)
               [:span.vt-pattern {:title (t :ui/vt-pattern-hint {"{p}" pattern}) :aria-label (t :ui/vt-pattern-hint {"{p}" pattern})
                                  :tab-index 0 :role "note"} "ⓘ"])
        parts (remove nil? [(if (typing/base-types value) (i18n/enum-label "base" value) value)
                            (when (or (number? min) (number? max))
                              (str (if (number? min) min "…") "–" (if (number? max) max "…")))
                            (when (sequential? enum) (str/join ", " (map str enum)))
                            (cond ex ex pattern (t :ui/vt-pattern))])]
    [:<> (str/join " · " parts) (when info " ") info]))

(defn- value-types-section
  "An ontology's value types — a rule for one value — with their base and
   limits. Nothing when it has none."
  [kg p]
  (when-let [vs (seq (:value-types p))]
    [:section.onto-value-types
     [:h3 (t :ui/value-types)]
     [:table.onto
      [:tbody
       (for [{:keys [id label decl description]} vs :let [href (holder-href kg (name id))]]
         ^{:key id}
         [:<>
          [:tr {:class (when (seq description) "has-desc")}
           [:td.onto-name (if href [:a {:href href} label] label) (onto-id id label)]
           [:td.muted.vt-words (value-type-words decl)]]
          (when (seq description)
            [:tr.desc-row [:td.desc-cell {:col-span 2} [:span.describe [:span.desc description]]]])])]]]))

(defn- version-refusal
  "Why the server refused to publish (loretile.server.versions), in words."
  [{:keys [error reasons last suggest text ontology]}]
  (let [reason (fn [{:keys [code what field]}]
                 (let [w (if (and field (not= :implements code)) (str what "." field) what)]
                   (case code
                     :removed (t :ui/vr-removed {"{what}" w})
                     :kind-changed (t :ui/vr-kind-changed {"{what}" w})
                     :identity-changed (t :ui/vr-identity-changed {"{what}" w})
                     :implements (t :ui/vr-implements {"{what}" what "{iface}" field})
                     :field-removed (t :ui/vr-field-removed {"{what}" w})
                     :required (t :ui/vr-required {"{what}" w})
                     :ends-narrowed (t :ui/vr-ends-narrowed {"{what}" w})
                     :question-removed (t :ui/vr-question-removed {"{what}" w})
                     (t :ui/vr-narrowed {"{what}" w}))))]
    (case error
      :needs-major [:<> [:p (t :ui/vr-needs-major {"{v}" suggest})] [:ul (for [[i x] (map-indexed vector reasons)] ^{:key i} [:li (reason x)])]]
      :not-semver [:p (t :ui/vr-not-semver)]
      :unchanged [:p (t :ui/vr-unchanged {"{v}" last})]
      :not-greater [:p (t :ui/vr-not-greater {"{v}" last})]
      :model-problems [:p (t :ui/vr-model-problems)]
      :ontology-unpublished [:p (cond
                                  ;; publishing the ontology would not help a copy that is given nothing newer of it
                                  (= :cut-off (:error (get @store/sync-refused @store/current))) (t :ui/sync-cut-off)
                                  (string? ontology) (t :ui/vr-ontology-unpublished {"{onto}" (graph-name ontology)})
                                  :else (t :ui/vr-no-ontology))]
      [:p (or text (str error))])))

;; --- a release's approval, checks, export and import (E11, wiki/Flow.md § 3) ---------

(defn- refusal-of
  "A rejected graph-op's answer: the server's map (its EDN), else {:text};
   no answer (`fetch`'s TypeError): `error-text`'s no connection."
  [e]
  (let [d (ex-data e)
        body (or (:body d) (try (reader/read-string (:text d)) (catch :default _ nil)))]
    (cond (map? body) body
          (instance? js/TypeError e) {:error {:error :server-unreachable}}
          :else {:text (ex-message e)})))

(defn- release-refusal
  "Why a release's approval or import was refused, in the app's words — the
   guard's own refusal of what the import writes too —; else the server's."
  [{:keys [error what checks ontology text last]}]
  (case (if (map? error) (:error error) error)
    :in-course (t :ui/rel-import-in-course {"{node}" (title-of (:detail error))})
    :bad-split (t :ui/rel-import-material {"{node}" what})
    :unchanged (t :ui/rel-import-unchanged {"{v}" last})
    :authored (t :ui/rel-authored {"{what}" what})
    :checks (t :ui/rel-checks {"{checks}" (str/join ", " checks)})
    :decided (t :ui/rel-decided)
    :no-person (t :ui/rel-no-person)
    :ontology-missing (t :ui/rel-ontology-missing {"{urn}" ontology})
    (:bad-hash :not-a-bundle) (t :ui/rel-bad-bundle)
    (cond (map? error) (error-text error) text text :else (str error))))

(defn- release-state
  "A data graph's release (`v`, a versions row): its status, who approved
   or rejected it, its checks; «Approve» and «Reject» while it is proposed,
   for whoever may write the graph (the server judges the rest: never its
   author, every required check passed — a refusal shown in words);
   «Export», a bundle another server imports."
  [gid v reload!]
  (r/with-let [state (r/atom {}) reason (atom "")]
    (let [{:keys [refusal rejecting]} @state
          {:keys [status checks version]} v
          act! (fn [op body] (-> (sync/graph-op op (merge {:graph gid :version version} body))
                                 (p/then (fn [_] (reset! state {}) (reload!)))
                                 (p/catch (fn [e] (swap! state assoc :refusal (refusal-of e))))
                                 (p/finally conv/refresh-waiting!)))
          export! #(-> (sync/graph-op "release-export" {:graph gid :version version})
                       (p/then (fn [text] (store/download! text "application/json"
                                                           (str (last (str/split gid #":")) "-" version ".json"))))
                       (p/catch (fn [e] (swap! state assoc :refusal (refusal-of e)))))]
      [:div.release-state
       [:span {:class (str "release-status release-" status)} (t (case status "approved" :ui/rel-approved "rejected" :ui/rel-rejected :ui/rel-proposed))]
       (case status
         "approved" [:span.muted.release-approver " "
                     (if (:auto-approved v)
                       (t :ui/rel-auto)
                       (t :ui/rel-approved-by {"{who}" (or (:approved-by-name v) (:approved-by v)) "{day}" (gt/day (:approved-at v))}))]
         "rejected" [:span.muted.release-approver " " (t :ui/rel-rejected-by {"{who}" (or (:rejected-by-name v) (:rejected-by v)) "{reason}" (:reason v)})]
         nil)
       (when (seq checks)
         [:ul.release-checks
          (for [[n c] checks]
            ^{:key n}
            [:li {:class (str "release-check check-" (:status c))}
             [:b (str n)] " " (t (case (:status c) "passed" :ui/rel-check-passed "failed" :ui/rel-check-failed :ui/rel-check-pending))
             (when-not (str/blank? (:summary c)) (str " — " (:summary c)))
             (when (re-find #"^https?://" (str (:url c))) [:<> " " [:a {:href (:url c) :target "_blank" :rel "noopener"} (t :ui/rel-check-run)]])])])
       (when (:provenance v)
         [:span.muted.release-provenance (t :ui/rel-imported {"{graph}" (get-in v [:provenance :source :graph]) "{version}" (get-in v [:provenance :source :version])})])
       [:div.row
        (when (and (= "proposed" status) (not (store/read-only? gid)))
          [:<>
           [final/button :button.release-approve {:on-click #(act! "release-approve" {})} (t :ui/rel-approve)]
           (if rejecting
             [:<>
              [:input.release-reason {:placeholder (t :ui/rel-reason) :on-change #(reset! reason (.. % -target -value))}]
              [final/button :button.release-reject-confirm {:on-click #(when-not (str/blank? @reason) (act! "release-reject" {:reason (str/trim @reason)}))} (t :ui/rel-reject)]
              [:button.cancel {:on-click #(swap! state dissoc :rejecting)} (t :ui/cancel)]]
             [:button.release-reject {:on-click #(do (reset! reason "") (swap! state assoc :rejecting true))} (t :ui/rel-reject)])])
        [:button.release-export {:on-click export!} (t :ui/rel-export)]]
       (when refusal [:div.release-refusal (release-refusal refusal)])])))

(defn- release-import
  "«Import release…»: a bundle another server exported, into this graph —
   published here as a new proposed release (it needs its own approval). It
   REPLACES what the graph holds and pins it to the release's ontology, and
   the app's undo does not reach it: so it is asked first, in a dialog naming
   the graph and what goes, comes and changes (the server's preview, which
   refuses a wrong file before anything is asked); the focus starts on Cancel.
   The graph changed since (409): asked again, with the new numbers. While the
   import runs nothing closes the dialog: it would go on unseen."
  [gid reload!]
  (r/with-let [state (r/atom {})
               refused! (fn [e] (swap! state assoc :busy? false :refusal (refusal-of e)))
               post! (fn [b more] (sync/graph-op "release-import" (merge {:graph gid :bundle b} more)))
               ask! (fn [b moved?] (p/then (post! b {:preview true}) #(reset! state {:bundle b :ask (reader/read-string %) :moved? moved?})))]
    (let [{:keys [ask bundle busy? refusal moved?]} @state close! #(when-not (:busy? @state) (reset! state {}))]
    [:<>
     [:span.release-import
      [:button.release-import-open {:on-click #(.click (.. % -currentTarget -nextSibling))} (t :ui/rel-import)]
      [:input.release-import-file
       {:type "file" :accept ".json,application/json" :style {:display "none"}
        :on-change (fn [e]
                     (when-let [f (aget (.. e -target -files) 0)]
                       (set! (.. e -target -value) "")
                       (-> (.text f)
                           (p/then (fn [text]
                                     (let [b (try (js->clj (js/JSON.parse text)) (catch :default _ nil))]
                                       (if-not (map? b)
                                         (reset! state {:refusal {:error :not-a-bundle}})
                                         (ask! b false)))))
                           (p/catch refused!))))}]]
     (if-not ask
       (when refusal [:div.release-refusal (release-refusal refusal)])
       (let [{:keys [nodes removed added changed links ontology source head]} ask title (graph-name gid)]
         [dialog {:class "modal" :label (t :ui/rel-import-ask {"{title}" title}) :on-close close!}
          [:div.form.release-import-ask
           [:h3 (t :ui/rel-import-ask {"{title}" title})]
           (when moved? [:p.release-import-moved {:role "alert"} (t :ui/rel-import-moved)])
           [:p (t :ui/rel-import-replaces {"{title}" title "{n}" nodes "{version}" (:version source) "{source}" (or (:title source) (:graph source))})]
           [:ul.release-import-counts
            [:li (t :ui/rel-import-removed {"{n}" removed})]
            [:li (t :ui/rel-import-changed {"{n}" changed})]
            [:li (t :ui/rel-import-added {"{n}" added})]
            (when (some pos? (vals links))
              [:li (t :ui/rel-import-links {"{removed}" (:removed links) "{changed}" (:changed links) "{added}" (:added links)})])]
           [:p (t :ui/rel-import-pins {"{ontology}" ontology})]
           (when refusal [:div.release-refusal {:role "alert"} (release-refusal refusal)])
           (if busy?
             [:p.muted.release-import-busy {:role "status"} (t :ui/saving)]
             [:div.row
              [final/button :button.danger.release-import-yes
               {:on-click #(do (swap! state assoc :busy? true :refusal nil)
                               (-> (post! bundle {:base head})
                                   (p/then (fn [_] (reset! state {}) (reload!)))
                                   (p/catch (fn [e] (if (= :graph-moved (:error (refusal-of e))) (ask! bundle true) (p/rejected e))))
                                   (p/catch refused!)))}
               (t :ui/rel-import-yes)]
              [:button.release-import-no {:ref focus! :on-click close!} (t :ui/cancel)]])]]))])))

;; a release opened from «Waiting for me»: its row brought into view once it shows
(defonce ^:private release-to (atom nil))
(defn- open-release! [gid version]
  (reset! release-to [gid version])
  (set! js/location.hash (str "#/g/" (js/encodeURIComponent gid) "/ontology")))

(defn- versions-section
  "Published versions (wiki/Ontology-Includes.md § 2.0): the list, newest
   first, and — for whoever may write the graph — «Publish version…» (an
   ontology: a number, the next minor offered, checked by the server against
   the last) or «Publish release» (a data graph: the server counts). A
   version is never changed: the server keeps it beside the graph."
  [kg]
  (r/with-let [gid @store/current
               state (r/atom {:list nil :form false :refusal nil})
               num (atom nil) note (atom "")
               load! (fn [] (-> (sync/graph-op "versions" {:graph gid})
                                (p/then #(swap! state assoc :list (reader/read-string %)))
                                (p/catch (fn [_] nil))))
               _ (load!)]
    (let [onto? (:ontology-graph? kg)
          {:keys [list form refusal]} @state
          next-minor (if-let [[_ a b] (re-matches #"(\d+)\.(\d+)\.\d+" (str (:version (first list))))] (str a "." (inc (js/parseInt b 10)) ".0") "1.0.0")
          publish! (fn [version note]
                     (-> (sync/graph-op "publish" (cond-> {:graph gid :actor (let [{:keys [id name]} (who/current)] (or (not-empty name) id))}
                                                    version (assoc :version version)
                                                    (seq note) (assoc :note note)))
                         (p/then (fn [_] (swap! state assoc :form false :refusal nil) (load!)))
                         (p/catch (fn [e] (let [d (ex-data e)
                                                body (or (:body d) (try (reader/read-string (:text d)) (catch :default _ nil)))]
                                            (swap! state assoc :refusal (if (map? body) body {:text (ex-message e)})))))))]
      [:section.versions
       [:h3 (t (if onto? :ui/versions :ui/releases))]
       [:p.muted (t (if onto? :ui/versions-hint :ui/releases-hint))]
       (if (seq list)
         [:ul.version-list
          (for [v list]
            ^{:key (:version v)}
            [:li.version-row {:ref (fn [^js el] (when (and el (= [gid (:version v)] @release-to))
                                                  (reset! release-to nil)
                                                  (js/setTimeout #(.scrollIntoView el #js {:block "center"}) 250)))}
             [:b.version-number (:version v)] " "
             [:span.muted (str/join " · " (remove str/blank? [(gt/day (:at v)) (:who v) (:note v)]))] " "
             [:code.version-hash {:title (:hash v)} (subs (str (:hash v)) 0 8)]
             (when-not onto? [release-state gid v load!])])]
         (when (some? list) [:p.muted (t :ui/versions-none)]))
       (when-not (store/read-only? gid)
         (cond
           (not onto?) [:<>
                        [:button.publish-release {:on-click #(publish! nil nil)} (t :ui/publish-release)]
                        [release-import gid load!]
                        (when refusal [:div.version-refusal [version-refusal refusal]])]
           (not form) [:button.publish-version-open {:on-click #(do (reset! num nil) (reset! note "") (swap! state assoc :form true :refusal nil))} (t :ui/publish-version)]
           :else
           [:div.publish-version-form
              [:label (t :ui/version-number) " "
               [:input.version-input {:default-value next-minor :on-change #(reset! num (.. % -target -value))}]]
              [:label (t :ui/version-note) " "
               [:input.version-note {:on-change #(reset! note (.. % -target -value))}]]
              [:div.row
               [:button.publish-version {:on-click #(publish! (str/trim (or @num next-minor)) (str/trim @note))} (t :ui/publish)]
               [:button.cancel {:on-click #(swap! state assoc :form false :refusal nil)} (t :ui/cancel)]]
              (when refusal [:div.version-refusal [version-refusal refusal]])]))])))

(defn- include-problem-words
  "An include's refusal (loretile.server.includes) in the app's words; else the server's."
  [{:keys [error detail text]}]
  (case error
    :include-in-use (t :ui/inc-in-use {"{what}" (str/join ", " (concat (for [[a b r] (:edges detail)] (str a " —" (profile/qname r) "→ " b))
                                                                       (:questions detail)))})
    :include-diamond (t :ui/inc-diamond {"{what}" (graph-name (first detail))})
    :include-prefix-taken (t :ui/inc-prefix-taken {"{prefix}" (first detail)})
    :include-cycle (t :ui/inc-cycle)
    :include-model-first (t :ui/inc-model-first)
    (or text (str error))))

(defn- semver-newer?
  "Is version text `a` (x.y.z) past `b`?"
  [a b]
  (let [n #(mapv js/parseInt (str/split (str %) #"\."))]
    (and (re-matches #"\d+\.\d+\.\d+" (str a)) (re-matches #"\d+\.\d+\.\d+" (str b)) (pos? (compare (n a) (n b))))))

(defn- includes-section
  "An ontology's INCLUDES (wiki/Ontology-Includes.md § 2.4): each root pinned
   at a published version — its URN, prefix, what it brings, «newer version»
   when the server holds a higher one — and, for whoever may write it, Update
   / Update all / Remove and «Include an ontology…» (a graph, a version, a
   prefix). Every action is PREVIEWED first (`preview`: nothing written) —
   the ontology's problems and what its data graphs would refuse, in words —
   then applied. The server builds the change; the data graphs follow."
  [kg]
  (r/with-let [gid @store/current
               state (r/atom {})
               prefix (atom "")]
    (let [{:keys [pick versions version previewed problems data busy]} @state
          pins (filter map? (get-in kg [:graph :includes]))
          rows (when (sequential? @sync/listed) @sync/listed)
          latest (into {} (for [r rows :when (:version r)] [(:id r) (:version r)]))
          write? (not (store/read-only? gid))
          newer (fn [x] (let [l (get latest (schema/urn-base (:urn x)))]
                          (when (semver-newer? l (schema/urn-version (:urn x))) l)))
          updates (vec (keep (fn [x] (when-let [l (newer x)] {:urn (str (schema/urn-base (:urn x)) ":" l)})) pins))
          taken (set (map (comp schema/urn-base :urn) pins))
          choices (filter #(and (= fold/types-ontology (:ontology %)) (:version %) (not= gid (:id %)) (not (taken (:id %)))) rows)
          act! (fn [body]
                 (swap! state assoc :busy true :problems nil :data nil)
                 (-> (sync/graph-op "include" (assoc body :graph gid :actor (:id @store/author)))
                     (p/then (fn [text]
                               (let [r (reader/read-string text)]
                                 (if (:preview body)
                                   (swap! state assoc :previewed body :problems (:problems r) :data (:data r))
                                   (do (reset! state {}) (sync/sync! gid))))))
                     (p/catch (fn [e] (let [d (ex-data e)
                                            b (or (:body d) (try (reader/read-string (:text d)) (catch :default _ nil)))]
                                        (swap! state assoc :problems (or (:problems b) [{:text (or (:text b) (ex-message e))}])))))
                     (p/finally #(swap! state assoc :busy false))))
          preview! (fn [body] (act! (assoc body :preview true)))]
      [:section.includes
       [:h3 (t :ui/includes)]
       [:p.muted (t :ui/includes-hint)]
       (if (seq pins)
         [:ul.include-list
          (for [x pins :let [b (schema/urn-base (:urn x)) l (newer x)
                             ;; its source not in this person's list — deleted, or no role on it: the pinned copy stays (§ 2.6)
                             gone? (and rows (not-any? #(= b (:id %)) rows))]]
            ^{:key b}
            [:li.include-row
             [:b.include-title (or (:title x) (graph-name b))] " "
             [:code.include-urn (:urn x)] " "
             [:span.muted (t :ui/include-prefix-is {"{p}" (:prefix x)})]
             (when (seq (:brings x)) [:span.muted " · " (t :ui/include-brings {"{list}" (str/join ", " (map :urn (:brings x)))})])
             (when l [:span.include-newer " · " (t :ui/include-newer {"{v}" l})])
             (when gone? [:span.include-gone " · " (t :ui/include-source-absent)])
             (when (and write? (not busy))
               [:<>
                (when l [:button.include-update {:on-click #(preview! {:includes [{:urn (str b ":" l)}]})} (t :ui/include-update)])
                [:button.include-remove {:on-click #(preview! {:remove [b]})} (t :ui/include-remove)]])])]
         [:p.muted (t :ui/includes-none)])
       (when (and write? (not busy) (< 1 (count updates)))
         [:button.include-update-all {:on-click #(preview! {:includes updates})} (t :ui/include-update-all)])
       (when write?
         (cond
           (nil? pick) [:button.include-open {:on-click #(do (reset! prefix "") (swap! state assoc :pick ""))} (t :ui/include-open)]
           (empty? choices) [:p.muted (t :ui/include-none-available)]
           :else
           [:div.include-form
            [:label (t :ui/include-which) " "
             [:select.include-graph
              {:value pick
               :on-change (fn [e]
                            (let [b (.. e -target -value)]
                              (swap! state assoc :pick b :versions nil :version nil)
                              (when (seq b)
                                (-> (sync/graph-op "versions" {:graph b})
                                    (p/then #(let [vs (filterv (fn [v] (= "ontology" (:kind v))) (reader/read-string %))]
                                               (swap! state assoc :versions vs :version (:version (first vs)))))
                                    (p/catch (fn [_] nil))))))}
              [:option {:value ""} "—"]
              (for [r choices] ^{:key (:id r)} [:option {:value (:id r)} (or (:title r) (:id r))])]]
            (when (seq versions)
              [:label (t :ui/include-version) " "
               [:select.include-version {:value version :on-change #(swap! state assoc :version (.. % -target -value))}
                (for [v versions] ^{:key (:version v)} [:option {:value (:version v)} (:version v)])]])
            (when (seq versions)
              [:label (t :ui/include-prefix) " "
               [:input.include-prefix {:placeholder (fold/suggested-prefix pick) :on-change #(reset! prefix (.. % -target -value))}]])
            [:div.row
             (when (and (seq versions) (not busy))
               [:button.include-preview {:on-click #(preview! {:includes [(cond-> {:urn (str pick ":" version)}
                                                                             (seq (str/trim @prefix)) (assoc :prefix (str/trim @prefix)))]})}
                (t :ui/include-preview)])
             [:button.cancel {:on-click #(reset! state {})} (t :ui/cancel)]]]))
       ;; the preview — or a refusal — in words, then Apply
       (when (or previewed (seq problems))
         [:div.include-result
          (if (seq problems)
            [:ul.include-problems (for [[i x] (map-indexed vector problems)] ^{:key i} [:li (include-problem-words x)])]
            [:p.include-ok (t :ui/include-ok)])
          (for [{g :graph ps :problems} data]
            ^{:key g}
            [:p.include-data (t :ui/include-data-refuses {"{graph}" (graph-name g)}) " " (str/join "; " (map :text ps))])
          [:div.row
           (when (and previewed (empty? problems) (not busy))
             [:button.include-apply {:on-click #(act! (dissoc previewed :preview))} (t :ui/include-apply)])
           [:button.cancel {:on-click #(reset! state {})} (t :ui/cancel)]]])])))

(defn- copy-settled
  "A data graph's page asks the server how its ontology's newest copy went
   (`sync/copy-settled!`): taken, or refused and why (`store/sync-refused`)."
  [gid]
  (r/with-let [_ (sync/copy-settled! gid)] nil))

(defn- palette-section
  "An ontology's colours (Denis 2026-12-23: «Colour schemes selectable in the
   ontology»): the palette its types without a colour of their own take, here
   and in every data graph on it — `[:graph-set {:palette name}]` on the
   ontology graph, one change; each scheme shown by its eight hues."
  [kg]
  (let [cur (or (some #{(get-in kg [:graph :palette])} palettes) "calm")]
    [:section.palette-section
     [:h3 (t :ui/palette)]
     [:p.muted (t :ui/palette-lead)]
     [:div.palettes {:role "radiogroup" :aria-label (t :ui/palette)}
      (for [pal palettes]
        ^{:key pal}
        [:label.palette {:class (when (= pal cur) "on")}
         [:input {:type "radio" :name "palette" :value pal :checked (= pal cur)
                  :on-change #(store/append! {:ev/type :change :ops [[:graph-set {:palette pal}]]})}]
         [:span.palette-name (t (keyword "ui" (str "palette-" pal)))]
         [:span.palette-swatches {:aria-hidden true}
          (for [i (range 8)] ^{:key i} [:i.swatch {:style {:background (palette-color pal i)}}])]])]]))

(defn ontology-page
  "The graph's vocabulary, read like Settings (sections, no modals): node
   types and relations with their inverse, endpoints, and how many nodes
   and edges use each; the competency questions it must answer, checked."
  [kg]
  (let [p (fold/defined kg)
        onto? (:ontology-graph? kg)
        bound (get-in kg [:ontology :graph])
        ;; a bound graph's vocabulary is edited in its ontology graph
        ;; (wiki/Ontology-Graph.md); an ontology graph on its map (wiki/Property-Graph.md)
        fixed? (or bound onto?)
        loose (set (fold/unjustified-relations kg))
        n-kind (frequencies (map :kind (vals (:concepts kg))))
        n-rel (frequencies (map :type (:edges kg)))
        pinned? (some? (get-in kg [:graph :pinned-ontology]))
        {:keys [error detail] :as err} (when-not pinned? (get @store/sync-refused @store/current))]
    [:div.settings-page.ontology-page
     [:a.back {:href "#/"} (t :ui/back-to-map)]
     [:h2 (t :ui/ontology)]
     (if bound
       ;; the model by its name, never its URN (in the tooltip, for experts)
       [:div.bound-note
        [:p (t :ui/bound-to) " " [:b.bound-title {:title bound} "«" (graph-name bound) "»"] " "
         (when (openable? bound) [:button.open-model {:on-click #(open-graph! bound)} (t :ui/open-model)])]
        (if-let [pin (get-in kg [:graph :pinned-ontology])]
          ;; PINNED (E20): the copy of one published version, never synced — no banner, no move
          [:p.pinned-note (t :ui/pinned-to {"{onto}" (graph-name bound) "{version}" (schema/urn-version (:urn pin))})]
          ;; a copy none of whose owners may read the ontology (graphs/cut-off?): no change arrives by itself
          (if (= :cut-off error) [:p.sync-refused (t :ui/sync-cut-off)] [:p.muted (t :ui/bound-lead)]))
        (when-not pinned? ^{:key @store/current} [copy-settled @store/current])
        ;; another model (2026-12-06) — never for a shared original
        (when-not (or pinned? (store/read-only? @store/current) (= @store/current (:graph @rebind)))
          [:button.rebind-open {:on-click #(reset! rebind {:graph @store/current})} (t :ui/rebind-open)])
        ;; what the newest version would break, in words — never a code (2026-12-09: «property-misfit» showed)
        (when (and err (not= :cut-off error))
          (let [old (fold/profile kg)]
            [:p.sync-refused
             ;; an ontology this person may not open: what to choose or mend there is not theirs to do
             (if (openable? bound)
               (t :ui/sync-refused {"{detail}" (str/join " · " (rebind-words kg old (or (some-> bound store/ontology-latest profile/normalize) old) {}
                                                                             [(if (= :server-refused error) detail err)] nil))})
               (t :ui/sync-refused-closed))]))]
       [:p.muted (if onto? (t :ui/ontology-graph-hint) (t :ui/ontology-hint))])
     (when (and bound (= @store/current (:graph @rebind)) (not (store/read-only? @store/current))) [rebind-section kg])
     (when (and bound (not pinned?)) [migration-section])
     (when onto? [:p.edit-on-map (t :ui/ontology-edit-on-map)])
     (when onto? [ontology-users-section])
     ;; the model check, in words — absent while the model is clean
     [model-check-section kg p]
     [graph-props-section kg]
     (when (and onto? (not (store/read-only? @store/current)) (nil? @store/as-of)) [palette-section kg])
     [owner-section kg]
     (when-not fixed? [:p.muted.vocab-hint (t :ui/vocab-hint)])
     [:section
      [:h3 (t :ui/node-types)]
      [:table.onto
       [:tbody
        (for [nt (profile/node-types p)]
          ^{:key (:id nt)}
          [:<>
           [:tr.has-desc
            [:td [:i.swatch {:style {:background (or (:color (graph-type-style kg (:id nt))) "var(--muted)")}}]]
            [:td.onto-name (profile/shown nt :label) (onto-id (:id nt) (profile/shown nt :label))]
            [:td.muted.n (if onto? "" (get n-kind (:id nt) 0))]]
           ;; what it means, on its own full-width line (a column was cut off) —
           ;; read-only: words are edited in the ontology graph
           (when (seq (profile/shown nt :description))
             [:tr.desc-row [:td] [:td.desc-cell {:col-span 2} [:span.describe [:span.desc (profile/shown nt :description)]]]])])]]]
     [:section
      [:h3 (t :ui/relations)]
      [:table.onto
       [:thead [:tr [:th (t :ui/rel-label)] [:th (t :ui/rel-inverse)] [:th (t :ui/rel-from-to)] [:th] [:th]]]
       [:tbody
        ;; «based on the document» is every graph's own link, never the model's
        (for [r (profile/relations p) :when (not= :grounded-in (:id r))
              :let [label (if (:reserved? r) (edge-label kg (:id r)) (profile/shown r :label))
                    kinds #(str/join " | " (for [k %] (or (some-> (profile/node-type-of p k) (profile/shown :label)) (some (fn [i] (when (= k (:id i)) (profile/shown i :label))) (:interfaces p)) (name k))))]]
          ^{:key (:id r)}
          [:<>
          [:tr {:class (when-not (:reserved? r) "has-desc")}
           [:td.onto-name label (onto-id (:id r) label)]
           [:td (if (:reserved? r) (edge-label kg (:id r) true) (or (profile/shown r :inverse) "—"))]
           [:td.muted (if (and (seq (:from r)) (seq (:to r)))
                        (str (kinds (:from r)) " → " (kinds (:to r)))
                        "—")]
           [:td.muted (str/join " · " (remove nil? [(when (:ordering? r) (t :ui/rel-ordering))
                                                    (when (and (:acyclic? r) (not (:ordering? r))) (t :ui/rel-acyclic))
                                                    (when (:symmetric? r) (t :ui/rel-symmetric))
                                                    ;; the «no relation without a reader» rule, mechanical
                                                    (when (and (loose (:id r)) (seq (:cqs kg))) (t :ui/rel-unjustified))]))]
           [:td.muted.n (if onto? "" (get n-rel (:id r) 0))]]
          (when (and (seq (profile/shown r :description)) (not (:reserved? r)))
            [:tr.desc-row [:td.desc-cell {:col-span 5} [:span.describe [:span.desc (profile/shown r :description)]]]])])]]
      ]
     [interfaces-section kg p]
     [value-types-section kg p]
     ;; questions and pitfalls are checked over DATA — in the graphs that use it
     [cq-section kg]
     (when-not onto? [pitfalls-section kg])
     ;; what the server's add-ons say of this graph (E13) — Flow's definition checker first
     (when-let [ps (seq (sync/addon-problems @store/current))]
       [:section.addon-section
        [:h3 (t :ui/addon-problems-head {"{n}" (count ps)})]
        [fields/addon-gaps ps #(some-> (get-in kg [:concepts %]) (profile/shown :title))]])
     ;; a demo original publishes nothing and lists nothing of its own here
     ;; a pack's versions are what includers pin: listed (its buttons absent, read-only)
     (when (or (not (store/demo-original? @store/current)) (schema/pack? @store/current)) ^{:key @store/current} [versions-section kg])
     (when onto? ^{:key (str "inc-" @store/current)} [includes-section kg])]))

;; --- graphs and ontologies, managed (Denis 2026-11-19) -------------------------
;; The drawer only navigates; the Graphs view is where a graph is opened,
;; renamed, archived, exported and deleted — ONE list (2026-12-04): this
;; device's graphs and the server's not opened here, the same row for both.
;; Delete is absent for an ontology another graph uses.

(declare demo-slug)

(defn- graph-rows
  "Every graph: this device's (`:here?`) with what the server lists of it —
   its title and archived win, another device may have changed them — and
   the server's not opened here; the most recently changed first (one made
   here and not yet stored: first)."
  []
  (let [l @sync/listed
        srv (when (sequential? l) (into {} (map (juxt :id identity)) l))
        here (for [g @store/graphs :let [s (get srv (:id g))]]
               (merge g (select-keys s [:nodes :updated :courses :includes :version :cases?])
                      {:here? true
                       ;; the server's title, else a demo's in the UI's language
                       :title (or (some-> s (profile/shown :title)) (demo-title (:id g)) (:title g))
                       :ontology (or (:ontology g) (:ontology s))
                       :archived (boolean (if s (:archived s) (:archived g)))}))
        mine (set (map :id here))]
    ;; the examples after the person's own graphs
    (sort-by (fn [g] [(if (demo-slug (:id g)) 1 0) (- (or (:updated g) js/Number.MAX_SAFE_INTEGER))])
             (concat here (remove (comp mine :id) (vals srv))))))

(defn- demo-slug
  "The demo graph `id` is, as its slug (:sql …), or nil — none on a server
   without demos (the Learning model it holds anyway is a plain model there)."
  [id]
  (when demos-on? (some (fn [[slug]] (when (= id (schema/demo-id (name slug))) slug)) demos)))

(defn- row-title
  "The title a Graphs row shows — and the filter searches (an example's rows
   carry none: its title in the UI's language)."
  [g]
  (or (profile/shown g :title) (demo-title (:id g)) (:id g)))

(defn- graph-row
  "One graph: title, kind (a demo tagged «example», with its line), size,
   last change; Open, Rename (in place), Archive, Delete (asked in the row);
   the downloads behind «⋯»."
  [g users refresh!]
  (r/with-let [editing (r/atom false) asking (r/atom false)]
    (let [id (:id g)
          here? (:here? g)
          open? (= id @store/current)
          title (row-title g)
          slug (demo-slug id)
          onto? (= fold/types-ontology (:ontology g))
          href (str "#/g/" (js/encodeURIComponent id) "/")
          ;; a demo opens as its read-only original; a graph opened here by its link; any other is brought here first
          open! #(cond
                   (store/demo-original? id) (open-example! id)
                   here? (goto! href)
                   :else (-> (sync/open-server-graph! (assoc g :title title)) (.then (fn [gid] (when gid (goto! "#/"))))))
          rename! (fn [v]
                    (reset! editing false)
                    (let [v (str/trim (str v))]
                      (when (and (seq v) (not= v title)) (-> (store/rename-graph! id v) (p/then refresh!)))))]
      [:li.entity-row {:class (str (when open? "on") (when-not here? " server-row") (when slug " demo-graph"))}
       [:span.entity-head
        [kind-mark (= fold/types-ontology (:ontology g))]
        (cond
          @editing [:input.rename-input {:default-value title :ref focus! :aria-label (t :ui/rename)
                                         :on-key-down (fn [^js e]
                                                        (case (.-key e)
                                                          "Enter" (rename! (.. e -target -value))
                                                          "Escape" (do (.stopPropagation e) (reset! editing false))
                                                          nil))
                                         :on-blur #(when @editing (rename! (.. % -target -value)))}]
          (and here? (not slug)) [:a.entity-title {:href href} title]
          ;; a demo not opened yet keeps the classes the checks pick it by
          :else [:button.entity-title {:class (when slug "demo-row") :on-click open!} title])
        [:span.kind-tag {:class (kind-class (= fold/types-ontology (:ontology g)))} (kind-tag (:ontology g))]
        (when slug [:span.kind-tag.example-tag (t :ui/example)])
        (when (:cases? g) [:span.kind-tag.cases-tag (t :ui/cases-tag)])]
       [:span.muted.entity-meta
        (str/join " · " (remove nil? [(when slug (t (nth (first (filter #(= slug (first %)) demos)) 2)))
                                      (when (:nodes g) (t :ui/graph-nodes {"{n}" (:nodes g)}))
                                      ;; a graph with courses says so (novice walk 2026-12-06)
                                      (courses-word (count (:courses g)))
                                      (when-let [d (gt/day (:updated g))] (t :ui/graph-changed {"{d}" d}))
                                      (when (seq users) (t :ui/used-by {"{n}" (count users)}))
                                      (when-let [n (:included-by g)] (t :ui/included-by {"{n}" n}))
                                      (when open? (t :ui/open-now))]))]
       [:span.entity-actions
        ;; the open row too (2026-12-24: without it a row showed only «⋯» and a bare «open»)
        [:button.open-graph {:class (when-not here? "open-server") :on-click open!} (t :ui/open)]
        ;; a demo is everyone's and read-only: no rename, archive or delete (its copy has them);
        ;; a viewer (of the site, or of this graph) changes none
        ;; an ontology's ways on, as icons beside Open (Denis 2026-12-24); in «⋯» too
        (when onto?
          (doall (for [[cls mode ic _ tip] (onto-ways id)]
                   ^{:key cls}
                   [:button.icon-way {:class cls :title tip :aria-label tip :on-click #(duplicate-asked! id mode)}
                    [icons/icon ic]])))
        (when-not (or slug (store/read-only? id))
          [:<>
           [:button.rename {:title (t :ui/rename) :aria-label (t :ui/rename) :on-click #(swap! editing not)}
            [icons/icon :pencil]]
           ;; an icon like rename and delete (Denis 2026-12-24: «Open» the row's one text button)
           (let [w (t (if (:archived g) :ui/unarchive :ui/archive))]
             [:button.archive {:title w :aria-label w :class (when (:archived g) "unarchive")
                               :on-click #(-> (store/archive-graph! id (not (:archived g))) (p/then refresh!))}
              [icons/icon :archive]])])
        (when (and (empty? users) (not store/viewer?) (store/may-delete? id))
          [:button.delete {:title (t :ui/delete) :aria-label (t :ui/delete) :aria-expanded @asking
                           :on-click #(swap! asking not)}
           [icons/icon :trash]])
        [listing/more-menu
          ;; a data graph moves onto another model (2026-12-06) — never a shared original
          (when (and (schema/graph-id? (:ontology g)) (not slug) (not (store/read-only? id)))
            [:button.rebind-graph {:on-click #(rebind-asked! id)} (t :ui/rebind-open)])
          ;; any graph that opens can be duplicated: a new id, a name of the person's own (2026-12-09)
          ;; — not by a viewer, who makes no graph
          (if onto?
            (doall (for [[cls mode ic label tip] (onto-ways id)]
                     ^{:key cls}
                     [:button {:class (str cls "-item") :title tip :on-click #(duplicate-asked! id mode)} [icons/icon ic] label]))
            (when-not store/viewer?
              [:button.duplicate-graph {:on-click #(duplicate-asked! id)} (t :ui/duplicate)]))
          ;; personal values stay in the vault: a copy holding them does not load back (:vault-ref-foreign)
          [:button.export-log {:on-click #(store/export-edn! id)}
           (t (if (some-> (get-in @store/seeds [id :kg]) fold/defined typing/personal?) :ui/export-copy-personal :ui/export-copy))]
          ;; md and Turtle are written from the graph's rows, held for a graph opened here
          (when here?
            [:<>
             [:button.export-agent {:on-click #(store/export-md! id)} (t :ui/export-text)]
             [:button.export-ttl {:on-click #(store/export-ttl! id (:version g))} (t :ui/export-rdf)]])]]
       ;; asked in the row, never window.confirm (novice walk 2026-12-05)
       (when (and @asking (empty? users))
         [:div.confirm-new.delete-confirm {:role "alertdialog" :aria-label (t :ui/delete)}
          [:p (t :ui/delete-confirm {"{title}" title})]
          [:div.row
           [final/button :button.danger.delete-yes {:on-click #(do (reset! asking false) (-> (sync/delete-graph! id) (p/then refresh!)))}
            (t :ui/delete-forever)]
           [:button.delete-copy {:on-click #(store/export-edn! id)} (t :ui/export-copy)]
           [:button.delete-no {:on-click #(reset! asking false)} (t :ui/cancel)]]])])))

(defn- import-graph-button
  "«Load from a file»: a graph's log, or an ontology's file (`store/import-file!`)."
  []
  [:label.btn.import-graph {:role "button" :tab-index 0} [icons/icon :inbox] (t :ui/import)
   [:input {:type "file" :accept ".edn,.ttl" :style {:display "none"}
            :on-change (fn [ev]
                         (when-let [f (aget (.. ev -target -files) 0)]
                           ;; the same file again after a refusal is a change too
                           (let [el (.-target ev)] (js/setTimeout #(set! (.-value el) "") 0))
                           (-> (.text f)
                               (.then #(store/after! (store/import-file! (.-name f) %)
                                                     (fn [r] (when-let [{:keys [types relations left-out]} r]
                                                               ;; an ontology's file: what came in, and what of it did not
                                                               (cond types (notice/notice! {:kind (if left-out :warning :done)
                                                                                            :text (str (t :ui/onto-imported {"{t}" types "{r}" relations}) (when left-out (str " " left-out)))})
                                                                     @store/last-import-forked (notice/notice! {:kind :warning :text (t :ui/import-forked)}))
                                                               (goto! "#/"))))))))}]])

(defn- first-visit
  "No graph opened here yet (Denis 2026-12-04: no «My graph» made behind
   its back): the «new graph» form inline, above the list — the examples
   are rows of that list (novice walk 2026-12-05: they were shown thrice)."
  []
  (r/with-let [form (r/atom {:ontology "model"})]
    [:section.first-visit
     [new-graph-body form nil]]))

(def ^:private graph-filters
  "The Graphs view's chips (2026-12-09, «the list of graphs is growing
   fast»): [key label test-of-a-row]. Tags, not kinds: a row may pass several."
  [[:all :ui/filter-all #(not (:cases? %))]
   [:models :ui/filter-models #(= fold/types-ontology (:ontology %))]
   [:data :ui/filter-data #(and (not= fold/types-ontology (:ontology %)) (not (:cases? %)))]
   [:courses :ui/filter-courses #(seq (:courses %))]
   [:examples :ui/filter-examples #(demo-slug (:id %))]
   ;; Flow's cases graphs (the server marks them, only while Flow is installed): out of All and Data, their own chip
   [:cases :ui/filter-cases :cases?]])

(def ^:private filter-key "loretile-graphs-filter")

;; the chip chosen, remembered in this browser
(defonce ^:private graphs-filter (listing/remembered filter-key))

(defn- choose-filter! [k] (listing/choose! graphs-filter filter-key k))

(defn graphs-page
  "Every graph in one list, archived ones apart at the end; a device with
   none starts here."
  []
  (let [refresh! (fn [& _] (sync/refresh-list!))
        query (r/atom "")]
    (refresh!)
    (fn []
      (let [all (graph-rows)
            first? (empty? @store/graphs)
            ;; a chip that passes nothing is absent: one remembered so reads as All
            {:keys [counts f rows]} (listing/filtered graph-filters all @graphs-filter @query row-title)
            row (fn [g]
                  (let [id (:id g)
                        users (filter #(and (= id (:ontology %)) (not= id (:id %))) all)
                        ;; the ontologies that include it (wiki/Ontology-Includes.md § 2.6)
                        by (count (filter (fn [r] (some #(= id (schema/urn-base %)) (:includes r))) all))]
                    ^{:key id} [graph-row (cond-> g (pos? by) (assoc :included-by by)) users refresh!]))]
        [:div.settings-page.graphs-page
         (when @store/current [:a.back {:href "#/"} (t :ui/back-to-map)])
         [:h2 (t :ui/graphs)]
         ;; a lead only when there is truly nothing to list (novice walk 2026-12-05)
         (when (and first? (sequential? @sync/listed) (empty? all))
           [:p.first-visit-lead (t :ui/first-visit-lead)])
         ;; a first visit on a wide screen: the form beside the list, the examples on the
         ;; first screen too (novice walk 2026-12-11: at 1280×800 the form pushed them below)
         [:div.graphs-body {:class (when first? "with-form")}
         (when (and first? (not store/viewer?)) [first-visit])
         [:div.graphs-rest
         [:div.page-actions
          (when-not (or first? store/viewer?)
            [:button.primary.new-graph {:on-click #(new-graph-asked!)} [icons/icon :plus] (t :ui/new-graph)])
          (when-not store/viewer? [import-graph-button])
          ;; no graph open: the assistant is reached from here (a document → a model)
          (when (and (nil? @store/current) (llm/ready?) (not= :chat (:view @route)))
            [:a.btn.graphs-assistant {:href "#/chat"} [icons/icon :chat] (t :ui/assistant)])]
         ;; no connection: the list as last loaded stays, said to be possibly stale
         ;; (the banner says why); never loaded at all, the same words
         (let [l @sync/listed]
           (cond (nil? l) [:p.muted (t :ui/server-graphs-loading)]
                 (or (= :error l) (:stale (meta l))) [:p.muted.list-stale (t :ui/server-graphs-offline)]))
         (when (seq all)
           [listing/filter-bar graph-filters {:counts counts :f f :on-choose choose-filter! :query query :label (t :ui/graphs)}])
         ;; a choice that hides everything says so, with the way back
         (when (and (seq all) (empty? rows))
           [listing/filter-none (t :ui/filter-none) query choose-filter!])
         [:ul.entity-list.graph-list (for [g (remove :archived rows)] (row g))]
         (when-let [as (seq (filter :archived rows))]
           [:section.archived-graphs
            [:h3 (t :ui/archived-graphs)]
            [:ul.entity-list (for [g as] (row g))]])]]]))))

(defn settings-page []
  [:div.settings-page
   [:a.back {:href "#/"} (t :ui/back-to-map)]
   [:h2 (t :ui/settings)]
   [:section
    [:h3 (t :ui/general)]
    [:div.row {:style {:align-items "center"}}
     [:span.muted {:style {:min-width "100px"}} (t :ui/language)]
     (for [l i18n/locales]
       ^{:key l}
       [:button {:class (when (= l @i18n/locale) "on") :on-click #(i18n/set-locale! l)}
        (str/upper-case (name l))])]
    [:div.row {:style {:align-items "center" :margin-top "8px"}}
     [:span.muted {:style {:min-width "100px"}} (t :ui/color-theme)]
     (for [[theme-val label-key] [["light" :ui/theme-light] ["dark" :ui/theme-dark] [nil :ui/theme-system]]]
       ^{:key (str theme-val)}
       [:button {:class (when (= theme-val @theme) "on") :on-click #(set-theme! theme-val)} (t label-key)])]]
   [:section
    [:h3 [icons/icon :chat] (t :ui/assistant-heading)]
    (if-let [ts (:tasks llm/backend)]
      ;; several providers (loretile.server.llm-route): which serves each task, read-only — never a key
      [:table.llm-tasks
       [:tbody
        (for [k (cons :default llm/tasks) :let [{:keys [provider model]} (get ts k)]]
          ^{:key k} [:tr [:td (i18n/enum-label "llm-task" k)] [:td.muted (str provider " · " model)]])]]
      [:p.muted (t :chat/model-prefix) (:model (llm/config))])
    ;; the open sitting on a model of its own (/model)
    (when-let [c @llm/choice] [:p.muted.llm-this (t :ui/model-this-conversation {"{model}" (llm/choice-label c)})])]
   [budget-section]
   [author-section]
   ;; signed in: your absence and stand-in, your channels (E9, E10)
   [person/settings-sections]])

(defn drawer []
  (when @drawer-open
    (let [close! #(reset! drawer-open false)
          go (fn [h] (close!) (goto! h))
          open? (some? @store/current)]
      [:<>
       [:div.drawer-scrim {:on-click close!}]
       [:div.drawer
        [:a.dbrand {:href "/"} [:img {:src "icon.svg" :alt ""}] "Loretile"]
        ;; the entries are role=button anchors without href: only a[href]
        ;; activates on a key, so Enter and Space did nothing (review 2026-10-16)
        [:nav {:on-key-down (fn [^js e]
                              (let [el (.-target e)]
                                (when (and (#{"Enter" " "} (.-key e)) (= "button" (.getAttribute el "role")))
                                  (.preventDefault e)
                                  (.click el))))}
         ;; what needs an open graph is absent while none is (a first visit)
         (when open?
           [:a {:role "button" :tab-index 0 :on-click #(go "#/")} [icons/icon :graph] (t :ui/map)])
         ;; every graph's courses, opened here or not (novice walk 2026-12-06)
         (when (seq (catalog-entries))
           [:a.nav-courses {:role "button" :tab-index 0 :on-click #(go "#/courses")} [icons/icon :notes] (t :ui/courses)])
         ;; the person's Home of tiles: every graph's, no graph needed
         [:a.nav-home {:role "button" :tab-index 0 :on-click #(go "#/home")} [icons/icon :rows] (t :ui/home)]
         ;; the core's KPIs, every graph's
         [:a.nav-kpi {:role "button" :tab-index 0 :on-click #(go "#/kpi")} [icons/icon :chart] (t :ui/kpi)]
         ;; graphs and ontologies are managed in their own views (Denis
         ;; 2026-11-19): open, rename, export, delete — the drawer only navigates
         [:a.nav-graphs {:role "button" :tab-index 0 :on-click #(go "#/graphs")} [icons/icon :graphs] (t :ui/graphs)]
         ;; the Flow add-on's processes — only where it is installed (wiki/Flow.md § 1)
         (when (store/flow?)
           [:a.nav-processes {:role "button" :tab-index 0 :on-click #(go "#/processes")} [icons/icon :play] (t :ui/processes)])
         ;; the person's conversations; how many of theirs have news
         [:a.nav-conversations {:role "button" :tab-index 0 :on-click #(go "#/conversations")} [icons/icon :chat] (t :ui/conversations)
          (let [n (conv/unread)] (when (pos? n) [:span.conv-badge n]))]
         [:div.dsep]
         ;; changesets the server holds for the open graph (wiki/Changesets.md)
         (when-let [css (seq @cs/pending)]
           [:<>
            [:div.dsec (t :ui/changesets)]
            (for [{:keys [id title]} css]
              ^{:key id}
              [:a.changeset-row {:role "button" :tab-index 0
                                 :on-click (fn [] (close!) (cs/pick! id) (goto! "#/chat"))}
               [icons/icon :inbox] title])])
         (when open?
           [:<>
            [:a {:role "button" :tab-index 0 :on-click #(go "#/chat")} [icons/icon :chat] (t :ui/assistant)]
            (when (and (fold/courseable? (store/kg)) (not (store/read-only? @store/current)))
              [:a {:role "button" :tab-index 0 :on-click #(go "#/course/new")} [icons/icon :notes] (t :ui/new-course)])
            [:a.nav-ontology {:role "button" :tab-index 0 :on-click #(go "#/ontology")} [icons/icon :lineage] (t :ui/ontology)]
            [:a {:role "button" :tab-index 0
                 :on-click (fn [] (close!) (goto! "#/") (js/setTimeout #(tour/start-map-tour! (graph-kind (store/kg))) 200))}
             [icons/icon :info] (t :ui/show-tour)]])
         [:a {:role "button" :tab-index 0 :on-click #(go "#/settings")} [icons/icon :gear] (t :ui/settings)]
         ;; the guide course, on its map (novice walk 2026-12-05) — absent without it
         (when-let [{:keys [run]} (help-command)]
           [:a.nav-help {:role "button" :tab-index 0 :on-click #(do (close!) (run))} [icons/icon :info] (t :ui/help)])]
        [:div.dfoot
         [:div.row
          (for [l i18n/locales]
            ^{:key l}
            [:button {:class (when (= l @i18n/locale) "on") :on-click #(i18n/set-locale! l)}
             (str/upper-case (name l))])
          [:button {:on-click toggle-theme! :title (t :ui/theme-title)}
           [icons/icon (if (dark?) :sun :moon)]]]
         ;; the source, as AGPL §13 asks of a network service — offered to every user
         [:span.muted.dmeta "© 2026 Loretile · v " (app-version) " · AGPL-3.0 · "
          [:a.source-link {:href "https://github.com/smogstate/loretile" :target "_blank" :rel "noopener"} (t :ui/source-code)]]]]])))

;; the map's property filter, a view, never saved: {:k key} and ONE of :v (a
;; property's text), :lo / :hi (a declared number's range), :in (a declared
;; enum's values), :yes (a declared boolean) — or nil
(defonce prop-filter (r/atom nil))

(defn- filter-passes?
  "Does node `c` pass the map's filter `f`? A filter that picks nothing yet
   passes everyone."
  [{:keys [k v lo hi in yes]} c]
  (let [x (get-in c [:properties k])]
    (cond (some? v) (= (str x) v)
          (or lo hi) (and (number? x) (or (nil? lo) (>= x lo)) (or (nil? hi) (<= x hi)))
          (seq in) (boolean (if (sequential? x) (some in x) (in x)))
          (some? yes) (= yes (true? x))
          :else true)))

(defn- declared-fields
  "The fields the graph's types declare (typed ontologies), by name — a name
   means one thing in the whole ontology; an enum narrowed per type offers
   every type's values."
  [kg]
  (let [p (fold/defined kg)
        fs (for [t (:node-types p) :when (typing/checked? p (:id t)) f (:fields (typing/describe p (:id t)))] f)]
    (reduce (fn [m f] (update m (:name f) #(if % (-> % (update :enum (comp not-empty vec distinct concat) (:enum f))
                                                     (update :item-enum (comp not-empty vec distinct concat) (:item-enum f))
                                                     (update :labels merge (:labels f)) (update :item-labels merge (:item-labels f)))
                                                f)))
            {} fs)))

(defonce ^:private prop-keys-cache (atom [nil nil]))

(defn- prop-keys
  "Every free property key the graph's nodes carry (`own-props`), sorted —
   kept per topics value (the filter button asks on every render)."
  [kg]
  (let [[k v] @prop-keys-cache]
    (if (identical? k (:concepts kg))
      v
      (let [v (sort-by name (distinct (mapcat (comp (partial map key) (partial own-props kg)) (vals (:concepts kg)))))]
        (reset! prop-keys-cache [(:concepts kg) v])
        v))))

(defonce ^:private some-props-cache (atom [nil nil]))

(defn- some-props?
  "Does any node carry a free property? A scan that stops at the first, kept
   per topics value: with none it walked all 40k topics every render (0.2 s)."
  [kg]
  (let [[k v] @some-props-cache]
    (if (identical? k (:concepts kg))
      v
      (let [v (boolean (some (comp seq (partial own-props kg)) (vals (:concepts kg))))]
        (reset! some-props-cache [(:concepts kg) v])
        v))))

(defn- filter-num [s] (let [n (js/parseFloat s)] (when-not (js/isNaN n) n)))

(defn- typed-filter
  "The filter's inputs for declared field `f`: a range for a number, a
   choice for an enum (its labels shown), yes / no for a boolean; nil for
   any other — its text is filtered as an undeclared property's."
  [{:keys [base enum labels item-enum item-labels]} flt change!]
  (let [labels (if (seq item-enum) item-labels labels)
        enum (or (seq enum) (seq item-enum))]
    (cond
      (and (#{"integer" "number"} base) (not enum))
      [:div.filter-range
       (for [[side lbl] [[:lo (t :ui/filter-from)] [:hi (t :ui/filter-to)]]]
         ^{:key side}
         [:label lbl " "
          [:input {:type "number" :step "any" :class (str "filter-" (name side))
                   :default-value (get flt side)
                   :on-change #(let [n (filter-num (.. % -target -value))]
                                 (change! (fn [f] (if n (assoc f side n) (dissoc f side)))))}]])]
      enum
      [:div.filter-choices
       (for [x enum :let [on (set (:in flt))]]
         ^{:key (str x)}
         [:label.check [:input {:type "checkbox" :checked (contains? on x)
                                :on-change #(let [add? (.. % -target -checked)]
                                              (change! (fn [f] (update f :in (fn [s] ((if add? conj disj) (set s) x))))))}]
          " " (fields/label labels x)])]
      (= "boolean" base)
      [:select.filter-value {:value (case (:yes flt) true "yes" false "no" "")
                             :on-change #(let [v (.. % -target -value)]
                                           (change! (fn [f] (if (seq v) (assoc f :yes (= "yes" v)) (dissoc f :yes)))))}
       [:option {:value ""} (t :ui/prop-filter-any)]
       [:option {:value "yes"} (t :ui/filter-yes)]
       [:option {:value "no"} (t :ui/filter-no)]])))

(defn- filter-btn
  "The map's filters, two levels (2026-12-22: «the preset filter list»
   first): the saved filters of the graph's ontology (written by hand or by
   the assistant, applied as a view — loretile.filters `panel`) with «Clear
   filter», «New filter…» and «By field ›»; that last a level of its own —
   the quick property filter (2026-11-20): dim every node whose property is
   not the chosen value; a declared field (typed ontologies) by its kind — a
   number's range, an enum's values, yes / no. An ontology graph keeps no
   saved filters: there the field level is all. Present when the graph has nodes."
  []
  (r/with-let [open (r/atom false) open-on (atom nil)
               level (r/atom :list)]   ; :list | :fields
    ;; the quick filter's keys only once the menu opens (per edit it cost 0.25 s at 40k)
    (let [kg (store/kg)
          ;; another graph: the card closes (its filters were the other ontology's)
          _ (when (not= @open-on @store/current) (reset! open-on @store/current) (reset! open false))
          flt @prop-filter
          fk (:k flt)
          saved? (not (:ontology-graph? kg))
          ;; one filter for every graph: while it is on, the way to clear it stays
          props? (or fk (some-props? kg))]
      (when (and (seq (:concepts kg)) (or saved? props?))
        [:div.filter-wrap
         [:button.rbtn.nav-filter {:title (t :ui/fx-saved) :aria-label (t :ui/fx-saved) :aria-expanded @open
                                   :class (when (or @open fk (and saved? (filters/active))) "on")
                                   :on-click #(do (reset! level :list) (swap! open not))}
          [icons/icon :filter]]
         (when @open
           [:div.filter-card {:on-key-down #(when (= "Escape" (.-key %)) (.stopPropagation %) (reset! open false))}
            (if (and saved? (= :list @level))
              [filters/panel (when props? {:on? (some? fk) :open! #(reset! level :fields)})]
              (when props?
                (let [decl (when saved? (declared-fields kg))   ; an ontology's own nodes hold none of the fields it declares
                      ks (sort (distinct (concat (map name (prop-keys kg)) (keys decl))))
                      k (or fk (first ks))
                      typed (some-> (get decl k) (typed-filter flt (fn [g] (swap! prop-filter #(g (assoc % :k k))))))]
                  [:div.filter-quick
                   (if saved?
                     [:div.fx-head [:b (t :ui/fx-quick)]
                      [:button.link.fx-back {:on-click #(reset! level :list)} (t :ui/fx-back)]]
                     [:b (t :ui/fx-quick)])
                   [:select.filter-key {:value k
                                        :on-change #(reset! prop-filter {:k (.. % -target -value)})}
                    (for [x ks] ^{:key x} [:option {:value x} x])]
                   (if typed
                     ^{:key k} [:div.filter-typed typed]
                     [:select.filter-value {:value (or (:v flt) "")
                                            :on-change #(let [v (.. % -target -value)]
                                                          (reset! prop-filter (when (seq v) {:k k :v v})))}
                      [:option {:value ""} (t :ui/prop-filter-any)]
                      (for [v (sort (distinct (keep #(some-> (get-in % [:properties k]) str) (vals (:concepts kg)))))]
                        ^{:key v} [:option {:value v} v])])
                   (when (store/windowed?) [:p.muted.filter-note (t :ui/filter-windowed)])
                   (when fk
                     [:button.filter-clear {:on-click #(reset! prop-filter nil)} (t :ui/prop-filter-clear)])])))])]))))

(defn rail []
  ;; on an empty graph only the two doors that CAN do something are shown
  ;; (kintale's rule: absence, never a disabled button). Exploration must
  ;; not be rewarded with silence.
  ;; an ontology graph is edited like any graph: its nodes are types, its
  ;; links relations (wiki/Property-Graph.md)
  ;; every button names itself to a screen reader too (aria-label: a title
  ;; alone is not read everywhere); the add button speaks the graph (`node-words`)
  (let [kg (store/kg)
        empty? (empty? (:concepts kg))
        ;; a demo's original takes no write: no add, link or course door (`own-copy-note` instead)
        writable? (not (store/read-only? @store/current))
        named (fn [k] (let [s (i18n/tk (fold/graph-kind kg) k)] {:title s :aria-label s}))]
    [:div.rail
     ;; present only while this session has an edit of this graph to undo (absence, never disabled)
     (when (store/can-undo?)
       [:button.rbtn.nav-undo {:title (str (t :ui/undo) " (Ctrl+Z)") :aria-label (t :ui/undo) :on-click #(undo-asked!)}
        [icons/icon :undo]])
     (when writable?
       [:button.rbtn.nav-add (assoc (named (:button (node-words kg))) :on-click #(reset! show-new-concept true))
        [icons/icon :plus]])
     (when-not empty?
       [:<>
        (when writable?
          [:button.rbtn.nav-link (assoc (named :ui/link) :class (when @link-mode "on") :aria-pressed (boolean @link-mode)
                                        :on-click #(swap! link-mode (fn [m] (when-not m {:from nil}))))
           [icons/icon :link]])
        ;; only when the map has moved off its first look (absence, never disabled)
        (when (resettable?)
          [:button.rbtn.nav-reset (assoc (named :ui/reset-layout) :on-click #(reset-layout! (or (scene/kg) (store/kg))))
           [icons/icon :tidy]])
        (when (and writable? (fold/courseable? kg))
          [:a.rbtn.nav-course (assoc (named :ui/course) :href "#/course/new") [icons/icon :notes]])
        [:button.rbtn.nav-search (assoc (named (case (graph-kind kg) :learning :ui/search :ontology :ui/search-type :ui/search-node))
                                        :on-click #(reset! palette-open true))
         [icons/icon :search]]])
   ;; a toggle (kintale chat/toggle!): open → the map, so a second press
   ;; does something even when the panel is where you cannot see it
     [:a.rbtn.nav-chat (assoc (named :ui/assistant) :href (if (= :chat (:view @route)) "#/" "#/chat")
                              :class (when (= :chat (:view @route)) "on"))
      [icons/icon :chat]]]))

(defn- undo-action [] {:label (t :ui/undo-short) :run #(undo-asked!) :undo? true})

;; «nothing to undo» only when there was nothing: a reversal that found no
;; connection is said by the banner, not as an empty stack
(defn- undo-asked! []
  (if-some [r (store/undo!)]
    (store/after! r #(when % (snack! (t :ui/undone) {:label (t :ui/redo-short) :run redo-asked!})))
    (notice/notice! {:kind :info :text (t :ui/nothing-to-undo)})))

(defn- redo-asked! []
  (if-some [r (store/redo!)]
    (store/after! r #(when % (snack! (t :ui/redone) (undo-action))))
    (notice/notice! {:kind :info :text (t :ui/nothing-to-redo)})))

;; every undoable edit of the open graph, once stored: «Changed · Undo» (2026-12-05 —
;; Ctrl+Z alone was invisible, and a phone has none); the edit's own words may follow
(reset! store/on-edit (fn [_ _] (snack! (t :ui/edited) (undo-action))))

(defonce ^:private esc-at (atom 0))   ; when Escape was last pressed over a scene

(defn global-keys! []
  (js/window.addEventListener
   "keydown"
   (fn [e]
     (cond
       ;; the key's PLACE, not its letter: «л» on a Russian layout, «K» with Caps Lock
       (and (or (.-ctrlKey e) (.-metaKey e)) (= "KeyK" (.-code e)))
       (do (.preventDefault e) (swap! palette-open not))

       ;; what lies on top takes Escape: a dialog closes itself (overlay/dialog), then the
       ;; open menu or drop-down — never from a text field, whose own list it may be closing
       (and (= "Escape" (.-key e))
            (or (overlay/dialog-up?)
                (and (not (#{"INPUT" "TEXTAREA" "SELECT"} (.. e -target -tagName))) (overlay/escape!))))
       nil

       ;; Alt+← / Alt+→: back and forward through the map's places (and the app's addresses)
       (and (.-altKey e) (#{"ArrowLeft" "ArrowRight"} (.-key e))
            (not (#{"INPUT" "TEXTAREA" "SELECT"} (.. e -target -tagName))))
       (do (.preventDefault e) (if (= "ArrowLeft" (.-key e)) (.back js/history) (.forward js/history)))

       ;; undo / redo of the graph's edits — outside text fields, where the
       ;; browser's own text undo belongs (2026-11-20)
       (and (or (.-ctrlKey e) (.-metaKey e))
            (#{"KeyZ" "KeyY"} (.-code e))
            (not (#{"INPUT" "TEXTAREA" "SELECT"} (.. e -target -tagName))))
       (do (.preventDefault e)
           (if (or (= "KeyY" (.-code e)) (.-shiftKey e)) (redo-asked!) (undo-asked!)))

       ;; a big graph's galaxy or universe on the map, nothing open over it:
       ;; back to the star system (wiki/Big-Graphs.md § Galaxies)
       (and (= "Escape" (.-key e)) @level
            (not (or @palette-open @drawer-open @link-mode (dialog-open?))))
       (to-system!)

       ;; views: a menu or a «path to…» is cancelled first
       (and (= "Escape" (.-key e)) (or @node-menu @path-from))
       (do (reset! node-menu nil) (reset! path-from nil))

       ;; a scene on the map, nothing open over it: Escape twice is Home (wiki/Views.md)
       ;; — the first press says so; at a galaxy level one press was already back
       (and (= "Escape" (.-key e)) (scene/on?)
            (not (or @palette-open @drawer-open @link-mode (dialog-open?)))
            (not (#{"INPUT" "TEXTAREA" "SELECT"} (.. e -target -tagName))))
       (let [now (js/Date.now)]
         (if (< (- now @esc-at) 1500)
           (do (reset! esc-at 0) (scene/home!))
           (do (reset! esc-at now) (notice/notice! {:kind :info :text (t :ui/view-esc-again)}))))

       ;; a topic open over the map, nothing above it: Escape closes it
       (and (= "Escape" (.-key e)) (= :concept (:view @route))
            (not (or @palette-open @drawer-open @link-mode (dialog-open?)))
            (not (#{"INPUT" "TEXTAREA" "SELECT"} (.. e -target -tagName))) (not (.. e -target -isContentEditable)))
       (goto! "#/")

       ;; 0: everything shown in view (outside text fields)
       (and (= "0" (.-key e)) (not (or (.-ctrlKey e) (.-metaKey e) (.-altKey e)))
            (not (#{"INPUT" "TEXTAREA" "SELECT"} (.. e -target -tagName))) (not (.. e -target -isContentEditable))
            (not @palette-open) (js/document.querySelector ".map-wrap svg.graph"))
       (fit!)

       (= "Escape" (.-key e))
       (do (close-dialogs!) (reset! link-mode nil) (notice/dismiss!))))))

;; --- the catalog: the LEARNER's home, separate from the author's map ---------
;; Two hats, one switch (Denis 2026-09-11): the map is where courses are
;; made, the catalog is where they are taken. Learning runs live here, on
;; the course they belong to — the palette used to interleave them with the
;; assistant's sittings, which reads as one undifferentiated history.

(defonce catalog-q (r/atom ""))

(defn- course-matches?
  "Search over the course AND its target topics: typing JOIN must find the
   SQL course even though no course is called JOIN."
  [kg course q]
  (let [q (str/lower-case (str/trim q))
        hay (str/lower-case
             (str (:title course) " "
                  (str/join " " (map #(or (some-> (get-in kg [:concepts (first %)]) (profile/shown :title)) "") (:targets course)))))]
    (or (empty? q) (str/includes? hay q))))

(defn- progress-line [p]
  (case (:state p)
    :passed (t :ui/cat-passed {"{pct}" (or (:pct p) 100)})
    :in-progress (t :ui/cat-progress {"{n}" (:closed p) "{m}" (:total p) "{r}" (or (:round p) 1)})
    ;; never taken, yet topics are already closed → they were proven in
    ;; another course of this graph. That subtraction is the whole thesis,
    ;; so the card says it before the learner starts.
    (if (pos? (:closed p))
      (tn (:closed p) [:ui/cat-credit-1 :ui/cat-credit-2 :ui/cat-credit-5] {"{m}" (:total p) "{left}" (- (:total p) (:closed p))})
      (t :ui/cat-fresh {"{m}" (:total p)}))))

(defn- catalog-entries
  "Every course a learner can take (novice walk 2026-12-06: «Курсы» was empty
   on a first visit while the server held four graphs with courses): those of
   the graphs opened here, folded — {:graph :kg :course} — and those the
   server lists of graphs not opened here yet — {:graph :course :listed? true},
   the course {:id :title :targets n}."
  []
  (let [local (store/graph-kgs)
        l @sync/listed
        here (set (map :id local))]
    (vec (concat
          (for [g local c (vals (:courses (:kg g)))]
            {:graph g :kg (:kg g) :course c})
          (when (sequential? l)
            (for [g l :when (and (seq (:courses g)) (not (:archived g)) (not (here (:id g))))
                  c (:courses g)]
              {:graph (assoc g :title (graph-name (:id g))) :course c :listed? true}))))))

(defn- open-course!
  "Open a course's start page; a listed one's graph is brought here first —
   a demo as its read-only original: learning writes nothing to the graph
   (attempts live in the browser, learn.cljs), so no copy is made (2026-12-09)."
  [{:keys [graph course listed?]}]
  (let [go! #(goto! (str "#/learn/" (js/encodeURIComponent (:id course))))]
    (if-not listed?
      (go!)
      (-> (sync/open-server-graph! graph)
          (p/then #(when % (go!)))))))

(defn- course-card [kg course graph]
  (let [p (learn/course-progress kg (:id graph) course)]
    [:div.course-card {:class (name (:state p))}
     [:div.cc-head
      [:h3 (:title course)]
      [:span.badge {:class (case (:state p) :passed "tile-ready" :in-progress "tile-stale" "tile-empty")}
       (t (case (:state p) :passed :ui/cat-state-passed :in-progress :ui/cat-state-open :ui/cat-state-new))]]
     [:p.muted (progress-line p)]
     [:div.cc-meta
      [:span.chip (tn (count (:targets course)) [:ui/n-targets-1 :ui/n-targets-2 :ui/n-targets-5])]
      (when (> (count @store/graphs) 1) [:span.chip.cc-graph {:title (t :ui/cat-graph-title)} (:title graph)])
      ;; the learner's own graph: progress there certifies nothing
      (when (:personal? graph) [:span.chip.cc-self {:title (t :learn/self-checked)} (t :ui/cat-self-checked)])
      (when (:locale course) [:span.chip (i18n/lang-name (:locale course))])
      (when (:pass-threshold course) [:span.chip (t :ui/cat-threshold {"{n}" (:pass-threshold course)})])]
     [:div.row
      [:a.btn.primary.cc-go {:href (str "#/learn/" (:id course))}
       [icons/icon (if (= :passed (:state p)) :notes :play)]
       ;; a passed course opens its RESULT; «continue» promised more to do
       ;; (learning review 2026-11-20 D4)
       (t (case (:state p) :not-started :ui/cat-start :passed :ui/cat-open-result :ui/cat-continue))]
      (when (= :passed (:state p))
        [:button.btn.cc-again {:on-click #(do (learn/restart-from-head! (:id course))
                                             (goto! (str "#/learn/" (:id course))))}
         (t :ui/cat-take-again)])]
     ;; no author's door here: the learner's hat (UX review 2026-10-02 #10);
     ;; authors reach the course from the map
     (when (seq (:runs p))
       [:div.cc-runs
        [:div.dsec (t :ui/cat-history)]
        (for [r (:runs p)]
          ^{:key (:id r)}
          [:button.cc-run {:on-click #(do (learn/open-run! (assoc r :current? (:current? r)))
                                          (goto! (str "#/learn/" (:id course))))}
           [:span (t :learn/round {"{n}" (:round r)})]
           [:span.muted (t (case (:status r) :passed :learn/session-status-passed
                                 :failed :learn/session-status-failed :learn/session-status-open))]
           (when (:current? r) [:span.muted (str " · " (t :ui/session-now))])])])]))

(defn- listed-course-card
  "A course of a graph not opened here yet (the server lists its courses):
   its title, its graph, how many targets — «Начать» brings the graph here
   (a demo as the person's copy) and opens the course's start page."
  [{:keys [graph course] :as e}]
  [:div.course-card.not-started.listed-course
   [:div.cc-head
    [:h3 (:title course)]
    [:span.badge.tile-empty (t :ui/cat-state-new)]]
   [:div.cc-meta
    [:span.chip (tn (:targets course) [:ui/n-targets-1 :ui/n-targets-2 :ui/n-targets-5])]
    [:span.chip.cc-graph {:title (t :ui/cat-graph-title)} (:title graph)]]
   [:div.row
    [:button.btn.primary.cc-go {:on-click #(open-course! e)} [icons/icon :play] (t :ui/cat-start)]]])

(defn catalog [_]
  (let [entries (catalog-entries)
        courses (map :course entries)
        q @catalog-q
        hits (filter #(if (:listed? %)
                        (let [lq (str/lower-case (str/trim q))]
                          (or (str/blank? lq) (str/includes? (str/lower-case (str (:title (:course %)))) lq)))
                        (course-matches? (:kg %) (:course %) q))
                     entries)]
    [:div.catalog
     [:div.cat-head
      [:h2 (t :ui/courses)]
      [:input.cat-search {:default-value @catalog-q :placeholder (t :ui/cat-search)
                          :on-change #(reset! catalog-q (.. % -target -value))}]
      ;; on a phone the assistant sits under every course card: this brings it
      ;; up (learning review 2026-11-20 D3; hidden by CSS where it is beside)
      ;; the panel itself (without a key it says how to get one), its field focused when there is one
      [:button.btn.ask-guide {:on-click #(when-let [^js g (js/document.querySelector ".guide")]
                                           (.scrollIntoView g #js {:block "start"})
                                           (some-> (.querySelector g "textarea") .focus))}
       [icons/icon :chat] (t :ui/cat-ask-guide)]]
     (cond
       ;; while the server's list is on its way nothing is said to be missing
       (and (empty? courses) (nil? @sync/listed)) [:p.muted (t :ui/server-graphs-loading)]
       ;; truly none, anywhere: how one is made (the button only where it can be)
       (empty? courses)
       [:div.empty
        [icons/icon :notes "empty-ico"]
        [:p (t :ui/cat-none)]
        (when (and (fold/courseable? (store/kg)) (not (store/read-only? @store/current)))
          [:a.btn.primary {:href "#/course/new"} [icons/icon :plus] (t :ui/new-course)])]
       (empty? hits) [:p.muted (t :ui/nothing-found)]
       :else
       [:div.cat-grid
        (doall
         (for [e (sort-by #(:title (:course %)) hits)
               :let [k (str (:id (:graph e)) "/" (:id (:course e)))]]
           (if (:listed? e)
             ^{:key k} [listed-course-card e]
             ^{:key k} [course-card (:kg e) (:course e) (:graph e)])))])]))

(def ^:private recent-key "loretile-recent")

(defonce ^:private recent
  (r/atom (try (vec (js->clj (js/JSON.parse (or (.getItem js/localStorage recent-key) "[]")))) (catch :default _ []))))

;; the graphs opened on this device, the latest first (the top bar's list)
(defonce ^:private recent-watch
  (add-watch store/current ::recent
             (fn [_ _ _ id]
               (when id
                 (let [v (vec (take 20 (distinct (cons id @recent))))]
                   (reset! recent v)
                   (store/write! recent-key (js/JSON.stringify (clj->js v))))))))

(defn- recent-graphs
  "This device's graphs but the open one, the most recently opened first (8)."
  []
  (let [reg (into {} (map (juxt :id identity)) @store/graphs)]
    (->> (distinct (concat @recent (reverse (map :id @store/graphs))))
         (keep reg)
         (remove #(or (= (:id %) @store/current) (:archived %)))
         (take 8))))

(defn- graph-switch
  "The open graph, named in the top bar (2026-12-04: no screen said which
   graph was open, nor whether it was an ontology): its title and kind; a
   tap lists this device's recent graphs and «All graphs…»."
  [kg]
  (if-let [{:keys [title process]} (when (= :case (:view @route)) (let [h @proc/heading] (when (= (:graph h) @store/current) h)))]
      ;; a case page: the case and its process, never the cases graph's own title (Flow names it by release);
      ;; a heading of another graph's case (a late answer): the open graph as anywhere, never an empty bar
      [:div.graph-switch.case-switch
       [:a.graph-name {:href "#/processes" :title (str title " — " process)}
        (into [:svg.ico.kind-ico.proc-kind {:viewBox "0 0 24 24" :aria-hidden true}] (map (fn [d] [:path {:d d}]) (icons/icon-paths :play)))
        [:span.graph-title title]
        (when process [:span.kind-tag process])]]
    (when-let [gid @store/current]
      (let [close! #(overlay/close-menu!)
            open? (overlay/menu? :graph)
            title (graph-name gid)]
        [:div.graph-switch {:class (kind-class (:ontology-graph? kg))}
         [:button.graph-name {:aria-haspopup "menu" :aria-expanded open? :title title
                              :on-click #(overlay/toggle-menu! :graph %)}
          [kind-mark (:ontology-graph? kg)]
          [:span.graph-title title]
          [:span.kind-tag {:class (kind-class (:ontology-graph? kg))} (open-kind-tag kg)]
          [:span.caret {:aria-hidden true} "▾"]]
         (when open?
           [:<>
            [:div.menu-scrim {:on-click close!}]
            [:div.graph-menu {:role "menu"}
             ;; only the graphs opened in this browser: «Recent», not «all» (novice walk 2026-12-05)
             (when (seq (recent-graphs)) [:div.graph-menu-head {:role "presentation"} (t :ui/recent)])
             (doall (for [g (recent-graphs)]
               ^{:key (:id g)}
               (let [o (or (:ontology g) (:ontology (listed-row (:id g))))
                     onto? (= fold/types-ontology o)]
                 [:a.graph-pick {:role "menuitem" :href (str "#/g/" (js/encodeURIComponent (:id g)) "/") :on-click close!}
                  [kind-mark onto?]
                  [:span.graph-title (graph-name (:id g))]
                  [:span.kind-tag {:class (kind-class onto?)} (kind-tag o)]])))
             [:a.graph-conversations {:role "menuitem" :href "#/conversations/graph" :on-click close!}
              [icons/icon :chat] (t :ui/conv-about-graph)]
             ;; an ontology's ways on, with the Graphs view's icons (2026-12-24)
             (when (:ontology-graph? kg)
               (doall (for [[cls mode ic label tip] (onto-ways gid)]
                        ^{:key cls}
                        [:button.graph-way {:class (str cls "-item") :role "menuitem" :title tip
                                  :on-click #(do (overlay/close-menu! true) (duplicate-asked! gid mode))}
                         [icons/icon ic] label])))
             [:a.all-graphs {:role "menuitem" :href "#/graphs" :on-click close!} (t :ui/all-graphs)]
             [:button.graph-link {:role "menuitem" :on-click #(do (close!) (copy-link! (href-of (with-graph "#/" gid))))}
              [icons/icon :link] (t :ui/view-copy-link)]]])
         ;; a model with types leads to the data graph made with it (novice walk
         ;; 2026-12-05: types and a relation added, nothing said where the data goes)
         (when-let [d (when (and (:ontology-graph? kg) (store/whole-ontology? gid))
                        (first (filter #(= gid (:ontology %)) @store/graphs)))]
           [:a.to-data {:href (str "#/g/" (js/encodeURIComponent (:id d)) "/")}
            (t :ui/to-data {"{title}" (graph-name (:id d))})])]))))

(defn- open-conversation!
  "A conversation from the Conversations page, on its entity (its graph's
   deep link, the conversation open there): a node's popup — material and a
   question are on a node — a link's panel in its from-node's popup, the
   graph's own page (a saved view's too, and when the entity is gone)."
  [{{:keys [kind id node from type to]} :target graph :graph removed :removed}]
  (let [g (str "#/g/" (js/encodeURIComponent graph))]
    (set! js/location.hash
          (case (if removed "graph" kind)
            ("node" "object" "item") (str g "/c/" (js/encodeURIComponent (if (= "node" kind) id node)))
            "edge" (do (reset! edge-open [from (keyword type) to]) (str g "/c/" (js/encodeURIComponent from)))
            (str g "/conversations/graph")))))

;; the palette and an answer's chip open a conversation the same way (conv/go!)
(reset! conv/opener open-conversation!)

(defn- hats
  "The one switch between the two homes."
  []
  (let [view (:view @route)
        learner? (#{:catalog :learn} view)]
    [:div.hats
     [:a.hat {:class (when-not learner? "on") :href "#/" :title (t :ui/hat-author)} [icons/icon :graph] [:span.hat-label (t :ui/hat-author)]]
     [:a.hat {:class (when learner? "on") :href "#/courses" :title (t :ui/hat-learn)} [icons/icon :notes] [:span.hat-label (t :ui/hat-learn)]]]))


(defn role-label
  "A role as a person reads it: `loan-advisor` → «Loan advisor» (roles are the
   IdP's free strings; the raw name on hover)."
  [r]
  (let [w (str/trim (str/replace (str r) #"[-_]+" " "))]
    (if (seq w) (str (str/upper-case (subs w 0 1)) (subs w 1)) (str r))))

(defn- sign-out!
  "Signed in here (not by a proxy): the session ends on the server, then at the
   IdP; the edits held on this device wait there for this person (`store/unsaved`).
   No answer: the session goes on — the banner says there is no connection."
  []
  (-> (js/fetch "auth/logout" #js {:method "POST" :signal (js/AbortSignal.timeout 12000)})
      (.then (fn [^js r] (if (.-ok r) (.json r) (throw (js/Error. (str "HTTP " (.-status r)))))))
      (.then (fn [^js d] (set! (.-location js/window) (or (.-to d) "/"))))
      (.catch sync/lost!)))

(defn- role-hue "A role's stable hue: the same name, the same colour." [r]
  (reduce (fn [h c] (mod (+ (* 31 h) (.charCodeAt c 0)) 360)) 7 (str r)))

(defn- account-avatar
  "The person as a round initials avatar, its colour a hue from their id (as
   conversations draw people); acting as one role, a ring and a dot in the role's colour."
  [p cls]
  [:span.account-avatar {:class [cls (when (:acting p) "acting")] :aria-hidden true
                         :style (cond-> {"--h" (conv/hue (:id p))} (:acting p) (assoc "--role-h" (role-hue (:acting p))))}
   (conv/initials (:name p))
   (when (:acting p) [:span.role-dot])])

(defn- account-menu
  "The top bar's ACCOUNT MENU (wiki/Sign-In.md § 3c), Gmail-like: the button is
   a round initials avatar only, at every width — a ring and a dot in the role's
   colour while acting as one (its name in the title, the label and the menu,
   never colour alone). The menu, a card under it on the right: the avatar
   larger, the name and the full address, «Act as» (past one role,
   `store/act-as!`), Settings and, signed in by OIDC, Sign out."
  [p]
  (r/with-let [btn (atom nil) menu (atom nil)]
    (let [acting (:acting p)
          open? (overlay/menu? :account)
          roles (store/held-roles)
          email (or (:email p) (:name p))
          close! overlay/close-menu!
          items #(some-> @menu (.querySelectorAll "[role^=menuitem]") array-seq vec)
          move! (fn [f] (let [is (items) i (.indexOf (to-array is) js/document.activeElement)]
                          (when (seq is) (.focus (nth is (mod (f i (count is)) (count is)))))))
          key! (fn [e]
                 (case (.-key e)
                   "ArrowDown" (do (.preventDefault e) (move! (fn [i _] (inc i))))
                   "ArrowUp" (do (.preventDefault e) (move! (fn [i n] (if (neg? i) (dec n) (dec i)))))
                   "Home" (do (.preventDefault e) (move! (fn [_ _] 0)))
                   "End" (do (.preventDefault e) (move! (fn [_ n] (dec n))))
                   "Escape" (do (.preventDefault e) (.stopPropagation e) (close! true))
                   "Tab" (close! false)
                   nil))
          pick! (fn [r] (close! false) (when (not= r acting) (store/act-as! r)))
          radio (fn [r label]
                  [:button.account-role {:role "menuitemradio" :aria-checked (= r acting) :tab-index -1
                                         :on-click #(pick! r)}
                   [:span.account-check {:aria-hidden true} (when (= r acting) "✓")] label])]
      [:span.header-user
       [:button.account-btn
        {:ref #(reset! btn %) :aria-haspopup "menu" :aria-expanded open?
         :aria-label (str (t :ui/account {"{name}" (:name p)})
                          (when acting (str " · " (t :ui/acting-as {"{role}" (role-label acting)}))))
         :title (str/join "\n" (distinct (remove nil? [(:name p) email
                                                        (when acting (t :ui/acting-as {"{role}" (role-label acting)}))
                                                        (when (seq roles) (t :ui/author-roles {"{roles}" (str/join ", " roles)}))])))
         :on-click #(overlay/toggle-menu! :account %)
         :on-key-down #(when (= "ArrowDown" (.-key %)) (.preventDefault %) (overlay/open-menu! :account @btn))}
        [account-avatar p nil]]
       (when open?
         [:<>
          [:div.menu-scrim {:on-click #(close! false)}]
          [:div.account-menu {:role "menu" :aria-label (:name p) :on-key-down key!
                              :ref (fn [el] (reset! menu el)
                                     (when el (js/setTimeout #(some-> (or (.querySelector el "[aria-checked=true]")
                                                                          (.querySelector el "[role^=menuitem]")) .focus) 0)))}
           [:div.account-who {:role "presentation"}
            [account-avatar p "lg"]
            [:div.account-name (:name p)]
            (when (not= email (:name p)) [:div.account-email email])
            (when acting [:div.account-acting (t :ui/acting-as {"{role}" (role-label acting)})])]
           ;; several roles: act as one — one role, nothing to choose
           (when (> (count roles) 1)
             [:div {:role "group" :aria-label (t :ui/act-as)}
              [:div.graph-menu-head {:role "presentation"} (t :ui/act-as)]
              [radio nil (t :ui/all-my-roles)]
              (for [r roles] ^{:key r} [radio r (role-label r)])
              [:div.account-note.muted {:role "presentation"} (t :ui/still-you)]])
           [:a.account-home {:role "menuitem" :tab-index -1 :href "#/home" :on-click #(close! false)}
            [icons/icon :rows] (t :ui/home)]
           [:a.account-settings {:role "menuitem" :tab-index -1 :href "#/settings" :on-click #(close! false)}
            [icons/icon :gear] (t :ui/settings)]
           (when (:sign-out llm/backend)
             [:button.nav-sign-out {:role "menuitem" :tab-index -1 :on-click sign-out!}
              [icons/icon :back] (t :ui/sign-out)])]])])))

(defn app []
  ;; the tab names the open graph too (a shared view link said nothing)
  (set! (.-title js/document) (if-let [g @store/current] (str (graph-name g) " — Loretile") "Loretile"))
  (let [kg (store/kg)
        ;; the open graph's kind (2026-12-22): its colour on the map's band, its glyph the tab's icon
        kind (when @store/current (if (:ontology-graph? kg) :ontology :data))
        _ (favicon! (when-not (= :graphs (:view @route)) kind))
        ;; the map draws the scene on, when there is one (wiki/Views.md; the
        ;; past view is the graph as it stood); everything else reads the graph
        mkg (without-included (or (when (nil? @store/as-of) (scene/kg)) (without-records kg)))]
    ;; .past: the as-of view — CSS removes every control that writes; .read-only:
    ;; a demo's shared original, the same (novice walk 2026-12-06)
    [:div.app {:class (str (when @store/as-of "past") (when (store/read-only? @store/current) " read-only")
                           (when kind (str " " (kind-class (= kind :ontology)))))}
     [:header
      [:button.rbtn.sm.burger {:title (t :ui/menu) :aria-label (t :ui/menu)
                              :on-click #(do (reset! drawer-open true) (conv/refresh-mine!))}
       [icons/icon :burger]
       (let [n (conv/unread)] (when (pos? n) [:span.conv-badge.burger-badge {:aria-label (t :ui/conv-new)} n]))]
      [:h1 {:on-click #(goto! "#/")} "Loretile"]
      [graph-switch kg]
      ;; a graph with no course has no learner's hat and nothing to count
      ;; toward one (wiki/Profiles.md) — absent, never disabled
      (when (and @store/current (fold/coursed? kg)) [hats])
      ;; nothing to count on an empty graph, and "0 / 0" is noise on the one
      ;; screen that should read as an invitation
      ;; course chrome where a course is (novice walk 2026-12-06: one question
      ;; turned her own graph into «0 / 3 готовы к публикации», a person counted);
      ;; never on a read-only original — nothing there is the person's to ready
      (when (and (fold/coursed? kg)
                 (not (store/read-only? @store/current))
                 (not (#{:catalog :learn} (:view @route)))
                 ;; a window's count would be the window's, not the graph's
                 (not (store/windowed?)))
        [tracker kg])
      ;; what waits for the person, from every page (loretile.server.waiting)
      (let [{n :count more :more} @conv/waiting label (if (pos? n) (t :ui/waiting-n {"{n}" (str n (when more "+"))}) (t :ui/waiting))]
        [:a.rbtn.sm.waiting-btn {:href "#/waiting" :title label :aria-label label :aria-current (when (= :waiting (:view @route)) "page")}
         [icons/icon :inbox]
         (when (pos? n) [:span.conv-badge.burger-badge {:aria-hidden true} n (when more "+")])])
      ;; signed in (the proxy's headers or OIDC): who, on the right — the account menu
      (when-let [p store/signed-in] [account-menu p])]
     [drawer]
     [new-graph-modal]
     [duplicate-modal]
     [error-banner]
     ;; an edit the server has not answered for 600 ms+ (server-first, wiki/Graph-Sync.md)
     (when @store/saving [:div.saving-sign {:role "status"} (t :ui/saving)])
     (when @show-new-concept
       [dialog {:class "modal" :label (str/trim (t (:heading (node-words kg)))) :on-close #(reset! show-new-concept false)}
        [:div [new-concept-form]]])
     [edge-type-chooser kg]
     (when @palette-open (if-let [st (not-empty @palette/stack)] ^{:key (pr-str st)} [palette-view] [palette kg]))
     (when @link-mode
       [:div.hint.link-hint (i18n/tk (fold/graph-kind kg) :ui/link-mode-hint)])
     (when-let [from @path-from]
       [:div.hint.path-hint (i18n/tk (fold/graph-kind kg) :ui/view-path-hint {"{title}" (title-of from)})])
     ;; a process or case page is read, not authored: running a process needs no copy (Flow's views)
     (when-not (#{:catalog :learn :settings :graphs :ontology :conversations :waiting :graph-conversations :home :kpi :session :processes :process :case} (:view @route))
       [own-copy-note])
     (let [view (:view @route)
           split {:class (str "win-" (name (if (= :chat view) @chat/size @win-size)))}]
       (cond
         ;; no graph open: the assistant beside the Graphs view — it takes a
         ;; document (a model extracted from it) or /ontology <title>
         (and (nil? @store/current) (= :chat view))
         [:div.split split [graphs-page] [chat/chat-view]]
         ;; no graph open (a first visit, the last one deleted): the Graphs view
         ;; stands for every screen of a graph (the learner's catalog spans graphs)
         (and (nil? @store/current) (not (#{:settings :graphs :catalog :learn :conversations :waiting :home :kpi :session :processes} view)))
         [graphs-page]
         :else
       (case view
         ;; the concept is a WINDOW over the map (kintale gpopup), not a column
         :concept [:div.map-page
                   [map-view mkg]
                   [:div.gpopup split
                    ;; others changed the graph while a field here was typed in: asked, never remounted under the hands
                    (when @sync/remote-note
                      [:div.remote-note {:role "status"} (t :ui/remote-changed) " "
                       [:button.remote-refresh {:on-click sync/take-remote!} (t :ui/remote-refresh)]])
                    ;; remounted by others' edits (sync/remote-rev): its fields keep their DOM (after a
                    ;; take-back they alone are, store/taken-back: a form stands as typed) — and in
                    ;; another graph, which may hold a node of the same id (a duplicate's)
                    ^{:key (str @store/current "#" (:id @route) "#" @sync/remote-rev)} [concept-panel kg (:id @route)]]]
         :course [:div.split split [map-view mkg] [course-panel kg (:id @route)]]
         :source [:div.split split [map-view mkg] ^{:key (:id @route)} [source-panel kg (:id @route) (:anchor @route)]]
         :chat [:div.split split [map-view mkg] [chat/chat-view]]
         :settings [settings-page]
         :ontology [ontology-page kg]
         :graphs [graphs-page]
         :home [home/page]
         :kpi [kpi/page]
         :session ^{:key (:id @route)} [trajectory/page (:id @route)]
         ;; the Flow add-on's (routed only where it is installed): a step's popup is the map's own
         :processes [proc/page {:graph-name graph-name}]
         ;; read as its reader reads it when the graph takes no write from them (no authoring detail)
         :process ^{:key (str @store/current "/" (:id @route))} [proc/process-page @store/current (:id @route) (fn [id opts] [concept-panel kg id (assoc opts :reading? (not (writable?)))])]
         :case ^{:key (str @store/current "/" (:id @route))} [proc/case-page @store/current (:id @route) (fn [id opts] [concept-panel kg id (assoc opts :reading? (not (writable?)))])]
         :conversations [conv/page {:graph-name graph-name :open! open-conversation!}]
         :waiting [conv/waiting-page {:graph-name graph-name :open-release! open-release!}]
         ;; the graph's own conversations (and its saved views'), from the top bar
         :graph-conversations [:div.page.conv-page
                               [:h2 [icons/icon :chat] (t :ui/conv-about-graph)]
                               ^{:key @store/current}
                               [conv/section {:gid @store/current :target {:kind "graph"} :empty (t :ui/conv-graph-empty)
                                              :pred conv/on-graph?}]]
         ;; the assistant lives where you already are (Assistant design #1):
         ;; on the catalog, in learner mode, beside the courses
         :catalog [:div.split.catalog-split {:class "win-normal"} [catalog kg] [guide/view]]
         :learn [learn/view (:id @route)]
         [map-view mkg])))
     [peer-pills]]))
