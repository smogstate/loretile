(ns loretile.home
  "HOME (wiki/Code.md § Home and tiles): the person's page of TILES at #/home.
   A tile is a query of a graph (or a saved view, by reference, or one of the
   person's own lists: My tasks, Mentions, Not reviewed, Watches) and how it is
   shown — a number, a list, a table, bars or a map — evaluated by the server
   AS THE VIEWER each time it is shown (`POST /api/home {op …}`, loretile.
   server.home). Each tile loads on its own; one the ontology no longer answers
   says «Needs a fix» and why, never wrong data.

   Ways in: the first visit's defaults; «Pin to Home» on a saved view, on a
   query's view and on a saved filter; the assistant's tile card
   (`tile-propose`, checked by the server first, with a live preview); the
   «+» menu (the kinds, the examples demo ontologies ship)."
  (:refer-clojure :exclude [run!])
  (:require [cljs.reader :as reader]
            [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.chat :as chat]
            [loretile.filters :as filters]
            [loretile.final :as final]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.identity :as identity]
            [loretile.notice :as notice]
            [loretile.overlay :as overlay]
            [loretile.processes :as proc]
            [loretile.scene :as scene]
            [loretile.store :as store]
            [loretile.sync :as sync]))

(defonce tiles (r/atom nil))      ; [tile …] in the Home's order — nil before the first answer
(defonce results (r/atom {}))     ; tile id → its run's answer, :loading, or {:state "error" :error}
(defonce examples (r/atom nil))   ; the shipped tiles that fit graphs this person may read

(defn- call!
  "POST api/home `body` (EDN both ways) as this person → a promise of the
   answer; a refusal rejects with the server's reason ({:status :body})."
  [body]
  (-> (js/fetch "api/home" #js {:method "POST" :headers #js {"content-type" "application/edn"}
                                :body (pr-str (assoc body :author (identity/current) :locale (name @i18n/locale)))})
      (p/then (fn [^js r] (p/let [text (.text r)
                                  v (try (reader/read-string text) (catch :default _ {:error text}))]
                            (if (.-ok r) v (p/rejected (ex-info (or (:error v) (str "HTTP " (.-status r))) {:status (.-status r) :body v}))))))))

(defn run!
  "Tile `id` evaluated again (its own loading state)."
  [id]
  (swap! results assoc id :loading)
  (-> (call! {:op "run" :id id})
      (p/then #(swap! results assoc id %))
      (p/catch #(swap! results assoc id {:state "error" :error (ex-message %)}))))

(defn load!
  "The Home: its tiles (the first visit's defaults made by the server), each then run."
  []
  (-> (call! {:op "list"})
      (p/then (fn [{ts :tiles}] (reset! tiles (vec ts)) (doseq [x ts] (run! (:id x)))))
      (p/catch (fn [e] (reset! tiles []) (reset! store/last-error {:error :server-unreachable :detail (ex-message e)})))))

(defn- replaced! [x] (swap! tiles (fn [ts] (mapv #(if (= (:id x) (:id %)) x %) ts))) (run! (:id x)) x)

(defn add!
  "Store tile `tile` {:kind :title? :graph? :query? :view-id? :display? :made-by?} on
   this person's Home. A promise of it; rejected with the server's reason."
  [tile]
  (p/let [x (call! {:op "add" :tile tile})]
    (when (some? @tiles) (swap! tiles conj x) (run! (:id x)))
    x))

(defn update! [x changes] (p/let [y (call! (merge {:op "update" :id (:id x)} changes))] (replaced! y)))
(defn undo! [x] (p/let [y (call! {:op "undo" :id (:id x)})] (replaced! y)))
(defn watch! [x on?] (p/let [y (call! {:op "watch" :id (:id x) :on on?})] (replaced! y)))
(defn remove! [x]
  (p/let [_ (call! {:op "remove" :id (:id x)})]
    (swap! tiles (fn [ts] (filterv #(not= (:id x) (:id %)) ts)))))
(defn- reorder! [ids]
  (let [by (into {} (map (juxt :id identity)) @tiles)]
    (reset! tiles (mapv by ids))
    (-> (call! {:op "reorder" :ids ids}) (p/catch (fn [_] (load!))))))
(defn- seen! [x]
  (when (pos? (+ (get-in @results [(:id x) :added] 0) (get-in @results [(:id x) :removed] 0)))
    (-> (call! {:op "seen" :id (:id x)}) (p/then #(run! (:id x))))))

;; --- opening what a tile shows ------------------------------------------------------------

(defn open-graph!
  "Graph `gid` open (brought onto this device when it is not here), the map
   on screen, then `f` — as a #/v/ link opens a view's graph (scene/open-saved!)."
  [gid f]
  (-> (p/let [_ (cond (= gid @store/current) nil
                      (store/graph-on-device? gid) (store/switch-graph! gid)
                      :else (sync/open-server-graph! (or (some #(when (= gid (:id %)) %) (when (sequential? @sync/listed) @sync/listed)) {:id gid})))]
        (when (= gid @store/current)
          (set! (.-hash js/location) "#/")
          (js/setTimeout f 50)))
      (p/catch (fn [_] nil))))

(defn- node-href [gid id] (str "#/g/" (js/encodeURIComponent gid) "/c/" (js/encodeURIComponent id)))

(defn- open! [x {:keys [kind] :as o}]
  (seen! x)
  (case kind
    "view" (set! (.-hash js/location) (str "#/v/" (js/encodeURIComponent (:id o))))
    "unreviewed" (open-graph! (:graph o) #(scene/draft! [{:step "unreviewed"}]))
    "ids" (open-graph! (:graph x) #(scene/draft! [{:step "show" :ids (vec (:ids o))}]))
    (open-graph! (:graph x) #(filters/run-query! (:query x)))))

;; --- pinning ---------------------------------------------------------------------------------

(defn pin!
  "A tile made from what the person is looking at (`tile`, :made-by pin);
   `said!` shows how it went."
  [tile said!]
  (-> (add! (assoc tile :made-by "pin"))
      (p/then (fn [_] (said! (t :ui/home-pinned)) nil))
      (p/catch (fn [e] (t :ui/home-pin-failed {"{why}" (filters/problems-text (get-in (ex-data e) [:body :problems]) (get-in (ex-data e) [:body :why]))
                                              "{error}" (ex-message e)})))))

(defn suggest-name
  "A short name for a tile of `query`, read off its text: «<type> by <field>»
   for a grouped count, «count of <type>», the type alone, else «Query» —
   the type by its title in `voc` (the query vocabulary) when known."
  [query voc]
  ;; ponytail: a regex over the text, not the parsed plan — enough for a name offered to be changed
  (let [q (str query)
        ty (second (re-find #"(?i)\bMATCH\s*\(\s*\w*\s*:\s*([\w/]+)" q))
        ty (when ty (or (get-in voc [:types ty :title]) ty))
        by (second (re-find #"(?i)\bRETURN\s+\w+\.(\w+)(?:\s+AS\s+\w+)?\s*,\s*count\s*\(" q))]
    (cond (and ty by) (t :ui/home-name-by {"{type}" ty "{field}" by})
          (and ty (re-find #"(?i)\bRETURN\s+count\s*\(" q)) (t :ui/home-name-count {"{type}" ty})
          ty ty
          :else (t :ui/home-name-query))))

(defn raw-query? "A title that is a query's text (pinned before names were asked)." [s]
  (boolean (re-find #"(?i)^\s*(MATCH|CALL)\b" (str s))))

(defn- say! "A refusal, in the app's notice." [text] (notice/notice! {:kind :error :text text}))

;; a saved filter's count as a tile (the filter is a WHERE on one node n)
(reset! filters/pin-hook
        (fn [f] (pin! {:kind "query" :graph @store/current :title (:title f) :display "number"
                       :query (str "MATCH (n) WHERE " (str/trim (:text f)) " RETURN count(*) AS n")}
                      (fn [_] nil))))   ; a failure is shown in the name form

;; --- vocabularies: what the editor colours a tile's query with -------------------------------

(defonce ^:private vocabularies (r/atom {}))   ; graph → its vocabulary (the server's)

(defn- vocabulary-of
  "Graph `gid`'s query vocabulary: the open graph's own, else asked once of the server."
  [gid]
  (if (= gid @store/current)
    (filters/vocabulary)
    (do (when-not (contains? @vocabularies gid)
          (swap! vocabularies assoc gid nil)
          (-> (call! {:op "vocabulary" :graph gid}) (p/then #(swap! vocabularies assoc gid (:vocabulary %))) (p/catch (fn [_] nil))))
        (get @vocabularies gid))))

;; --- drawing an answer ------------------------------------------------------------------------

(defn- tile-title [x]
  (let [s (not-empty (:title x))]
    (if (and s (not (raw-query? s)))
      s
      ;; a query's text as its title is shown as a name until renamed (display only)
      (case (:kind x)
        "my-tasks" (t :ui/home-kind-my-tasks) "mentions" (t :ui/home-kind-mentions)
        "not-reviewed" (t :ui/home-kind-not-reviewed) "watches" (t :ui/home-kind-watches)
        "processes" (t :ui/home-kind-processes) "flow-health" (t :ui/home-kind-flow-health)
        (suggest-name (:query x) (vocabulary-of (:graph x)))))))

(defn- cell [x c]
  (cond (map? c) [:a {:href (node-href (:graph x) (:id c)) :on-click #(seen! x)} (or (:title c) (:id c))]
        (nil? c) [:span.muted "—"]
        (number? c) (i18n/num c)
        :else (str c)))

(defn- more-link [x res]
  (when (> (or (:total res) 0) (count (or (:items res) (:rows res))))
    [:button.link.tile-all {:on-click #(open! x {:kind "query"})} (t :ui/home-show-all {"{n}" (i18n/num (:total res))})]))

(defn- bars
  "Horizontal bars, inline SVG: one scale from 0, sorted by value, the value
   beside each; a bar a button — a tap opens the nodes it counted."
  [x {bs :bars}]
  (let [top (reduce max 1 (keep #(when (number? (:value %)) (:value %)) bs))]
    [:div.tile-bars {:role "list"}
     (for [[i {:keys [label value ids count]}] (map-indexed vector bs)
           :let [other? (= :other label)
                 text (if other? (t :ui/home-bar-other {"{n}" count}) label)]]
       ^{:key i}
       [:button.tile-bar {:role "listitem" :class (when-not (seq ids) "still")
                          :aria-label (str text ": " (i18n/num value))
                          :on-click #(when (seq ids) (open! x {:kind "ids" :ids ids}))}
        [:span.tile-bar-label {:title text} text]
        [:svg.tile-bar-svg {:viewBox "0 0 100 10" :preserve-aspect-ratio "none" :aria-hidden true}
         [:rect {:x 0 :y 1 :height 8 :width (max 0.5 (* 100 (/ value top))) :rx 1}]]
        [:span.tile-bar-value (i18n/num value)]])]))

(defn answer
  "What tile `x` found (`res`, the server's run) drawn as its display — the
   same on Home and on the assistant's card."
  [x res]
  (cond
    (or (nil? res) (= :loading res)) [:p.muted.tile-loading (t :ui/home-loading)]
    (= "error" (:state res)) [:p.tile-error (t :ui/home-error {"{why}" (:error res)})]
    (= "no-access" (:state res)) [:p.muted.tile-no-access (t :ui/home-no-access)]
    (= "deleted" (:state res)) [:p.muted.tile-deleted (t :ui/home-deleted)]
    (= "needs-fix" (:state res)) [:div.tile-fix [:b (t :ui/home-needs-fix)]
                                  [:p.muted (filters/problems-text (:problems res) (:why res))]]
    :else
    (case (:display res)
      "number" [:div.tile-number-wrap
                ;; Flow's status (operators): does its edge answer, when it last did — the number is the parked cases
                (when-let [h (:health res)] [proc/health h])
                [:div.tile-number (when (:open res) {:role "button" :tab-index 0 :on-click #(open! x (:open res))})
                 (i18n/num (or (:value res) 0)) (when (:truncated res) "+")]
                (when (seq (:links res))
                  [:ul.tile-links
                   (for [[i {:keys [label href n] o :open}] (map-indexed vector (:links res))]
                     ^{:key i} [:li (if o
                                      [:button.link {:on-click #(open-graph! (:graph o) (fn [] (scene/draft! [{:step "unreviewed"}])))} label]
                                      [:a {:href (or href "#/conversations")} label])
                                (when n [:span.muted (str " · " n)])])])]
      "list" [:div [:ul.tile-list
                    (for [{:keys [id title type color field]} (:items res)]
                      ^{:key id}
                      [:li [:a {:href (node-href (:graph x) id) :on-click #(seen! x)} title]
                       (when type [:span.tile-type [:span.tile-dot {:style {:background color}}] type])
                       (when field [:span.muted.tile-field (str (first field) ": " (let [v (second field)] (if (number? v) (i18n/num v) v)))])])]
              [more-link x res]]
      "table" [:div.tile-table-wrap
               [:table.query-table
                [:thead [:tr (for [[i c] (map-indexed vector (:columns res))] ^{:key i} [:th c])]]
                [:tbody (for [[i row] (map-indexed vector (:rows res))]
                          ^{:key i} [:tr (for [[j c] (map-indexed vector row)] ^{:key j} [:td {:class (when (number? c) "num")} [cell x c]])])]]
               [more-link x res]]
      "bar" [bars x res]
      "map" [:div.tile-map
             [:div.tile-number (i18n/num (or (:value res) 0))]
             [:button.tile-open {:on-click #(open! x (or (:open res) {:kind "query"}))} (t :ui/home-open-map)]]
      [:p.muted (pr-str res)])))

;; --- one tile ---------------------------------------------------------------------------------

(defonce ^:private moving (r/atom nil))     ; the tile the arrow keys move («Move»)
(defonce ^:private dragging (atom nil))

(defn- move-by! [id d]
  (let [ids (mapv :id @tiles) i (.indexOf (to-array ids) id) j (+ i d)]
    (when (and (>= i 0) (< -1 j (count ids)))
      (reorder! (assoc ids i (ids j) j id)))))

(defn- query-edit
  "The tile's query in the coloured editor, checked against its graph's
   ontology as typed; Save keeps the text before in the tile's history."
  [x done]
  (r/with-let [text (r/atom (:query x)) err (r/atom nil)]
    (let [voc (vocabulary-of (:graph x))]
      [:div.tile-edit
       (if voc
         [filters/editor {:initial (:query x) :lang :view :rows 4 :autofocus true :vocabulary-of voc :on-change #(do (reset! text %) (reset! err nil))}]
         [:p.muted (t :ui/home-loading)])
       (when @err [:p.fx-problems @err])
       [:div.row
        (when (and voc (:parts (filters/check-view-with @text voc)))
          [:button.primary.tile-edit-save
           {:on-click #(-> (update! x {:query (str/trim @text)}) (p/then (fn [_] (done)))
                           (p/catch (fn [e] (reset! err (or (some-> (ex-data e) :body :problems (filters/problems-text (get-in (ex-data e) [:body :why]))) (ex-message e))))))}
           (t :ui/save)])
        [:button {:on-click done} (t :ui/cancel)]]])))

(defn- menu
  "The tile's «⋯»: Rename, Edit query, its display among those that fit,
   Small / Wide, Watch, Move, Remove — each only where it can act."
  [x res close! edit!]
  (let [act (fn [f] (fn [] (close!) (-> (f) (p/catch (fn [e] (say! (ex-message e)))))))]
    [:div.tile-menu {:role "menu"}
     [:button.tile-rename {:role "menuitem" :on-click (act #(when-let [s (js/prompt (t :ui/home-rename) (tile-title x))]
                                                              (update! x {:title (str/trim s)})))}
      (t :ui/home-rename)]
     (when (= "query" (:kind x))
       [:button.tile-edit-query {:role "menuitem" :on-click #(do (close!) (edit!))} (t :ui/home-edit-query)])
     (when (and (= "query" (:kind x)) (seq (:history x)))
       [:button.tile-undo {:role "menuitem" :on-click (act #(undo! x))} (t :ui/home-undo)])
     (for [d (:displays res) :when (not= d (:display res))]
       ^{:key d} [:button {:role "menuitem" :class (str "tile-show-" d) :on-click (act #(update! x {:display d}))}
                  (t (keyword "ui" (str "home-show-" d)))])
     [:button.tile-size {:role "menuitem" :on-click (act #(update! x {:size (if (= "wide" (:size x)) "small" "wide")}))}
      (t (if (= "wide" (:size x)) :ui/home-small :ui/home-wide))]
     (when (:watchable x)
       [:button.tile-watch {:role "menuitem" :on-click (act #(watch! x (not (:watch x))))}
        (t (if (:watch x) :ui/unwatch :ui/watch))])
     (when (> (count @tiles) 1)
       [:button.tile-move {:role "menuitem" :on-click #(do (close!) (reset! moving (:id x))
                                                           (js/setTimeout (fn [] (some-> (js/document.querySelector (str "[data-tile='" (:id x) "']")) .focus)) 0))}
        (t :ui/home-move)])
     [:button.tile-remove {:role "menuitem" :on-click (act #(remove! x))} (t :ui/home-remove)]]))

(defn- tile [x]
  (r/with-let [editing (r/atom false)]
    (let [res (get @results (:id x))
          open? (overlay/menu? [:tile (:id x)])
          mv? (= (:id x) @moving)
          added (:added res) removed (:removed res)]
      [:li.tile {:class [(if (= "wide" (:size x)) "wide" "small") (when mv? "moving") (str "tile-" (:kind x))]
                 :data-tile (:id x) :tab-index (if mv? 0 -1) :draggable true
                 :aria-label (tile-title x)
                 :on-drag-start #(do (reset! dragging (:id x)) (.setData (.-dataTransfer %) "text/plain" (:id x)))
                 :on-drag-over #(.preventDefault %)
                 :on-drop (fn [^js e] (.preventDefault e)
                            (let [from @dragging ids (mapv :id @tiles)]
                              (reset! dragging nil)
                              (when (and from (not= from (:id x)))
                                (let [rest (filterv #(not= from %) ids) j (.indexOf (to-array rest) (:id x))
                                      j (if (> (.indexOf (to-array ids) from) (.indexOf (to-array ids) (:id x))) j (inc j))]
                                  (reorder! (vec (concat (subvec rest 0 j) [from] (subvec rest j))))))))
                 :on-key-down (fn [^js e]
                                (when mv?
                                  (case (.-key e)
                                    ("ArrowLeft" "ArrowUp") (do (.preventDefault e) (move-by! (:id x) -1))
                                    ("ArrowRight" "ArrowDown") (do (.preventDefault e) (move-by! (:id x) 1))
                                    ("Enter" "Escape" "Tab") (reset! moving nil)
                                    nil)
                                  (js/setTimeout #(some-> (js/document.querySelector (str "[data-tile='" (:id x) "']")) .focus) 0)))}
       [:div.tile-head
        [:h3.tile-title {:title (tile-title x)} (tile-title x)]
        (when (and (:watch x) (pos? (+ (or added 0) (or removed 0))))
          [:button.tile-badge {:title (t :ui/home-since-seen) :on-click #(seen! x)} (str "+" added " · −" removed)])
        [:button.tile-more {:aria-label (t :ui/more) :title (t :ui/more) :aria-haspopup "menu" :aria-expanded open?
                            :on-click #(overlay/toggle-menu! [:tile (:id x)] %)} "⋯"]]
       (when mv? [:p.muted.tile-move-hint (t :ui/home-move-hint)])
       (when open? [:<> [:div.menu-scrim {:on-click #(overlay/close-menu!)}] [menu x res #(overlay/close-menu!) #(reset! editing true)]])
       (when-let [g (and (:graph x) (some #(when (= (:graph x) (:id %)) (:title %)) (when (sequential? @sync/listed) @sync/listed)))]
         [:p.muted.tile-graph g])
       (if @editing
         [query-edit x #(reset! editing false)]
         [:div.tile-body
          [answer x res]
          (when (= "needs-fix" (:state res))
            [:div.row
             (when (= "query" (:kind x)) [:button.tile-fix-edit {:on-click #(reset! editing true)} (t :ui/home-edit-query)])
             (when (seq (:history x)) [:button.tile-fix-undo {:on-click #(p/catch (undo! x) (fn [e] (say! (ex-message e))))} (t :ui/home-undo)])])])])))

;; --- the page -------------------------------------------------------------------------------

(defn- plus-menu
  "The «+»: a tile of each of the person's own lists, the examples that fit
   their graphs, how to pin from views, the assistant."
  [close!]
  (r/with-let [sub (r/atom nil)]
    (let [have (set (map :kind @tiles))
          add (fn [tile] (close!) (p/catch (add! tile) (fn [e] (say! (ex-message e)))))]
      [:div.tile-menu.home-plus-menu {:role "menu"}
       (if (= :examples @sub)
         [:<>
          [:button.home-back {:role "menuitem" :on-click #(reset! sub nil)} (str "‹ " (t :ui/home-examples))]
          (cond (nil? @examples) [:p.muted (t :ui/home-loading)]
                (empty? @examples) [:p.muted (t :ui/home-examples-none)]
                :else (for [e @examples]
                        ^{:key (:id e)}
                        [:button.home-example {:role "menuitem"
                                               :on-click #(add {:kind "query" :title (:title e) :graph (:graph e) :query (:query e)
                                                                :display (:display e) :made-by "shipped"})}
                         (:title e) [:span.muted (str " · " (:graph-title e))]]))]
         [:<>
          (for [k (cond-> ["my-tasks" "mentions" "not-reviewed" "watches"]
                    ;; the Flow add-on's kinds, only where it is installed; its status for operators
                    (store/flow?) (conj "processes")
                    (and (store/flow?) (:operator? @proc/listed)) (conj "flow-health"))
                :when (not (have k))]
            ^{:key k} [:button {:role "menuitem" :class (str "home-add-" k) :on-click #(add {:kind k})}
                       (t (keyword "ui" (str "home-kind-" k)))])
          [:button.home-examples {:role "menuitem" :on-click #(do (reset! sub :examples)
                                                                  (-> (call! {:op "examples"}) (p/then (fn [r] (reset! examples (:examples r))))
                                                                      (p/catch (fn [_] (reset! examples [])))))}
           (str (t :ui/home-examples) " ›")]
          [:a.home-ask {:role "menuitem" :href "#/chat" :on-click close!} (t :ui/home-ask)]
          [:p.muted.home-pin-hint (t :ui/home-pin-hint)]])])))

(defn page []
  (r/with-let [_ (do (load!) (when (store/flow?) (proc/refresh!)))]
    (let [ts @tiles plus? (overlay/menu? :home-plus)]
      [:div.page.home-page
       [:div.home-head
        [:h2 (t :ui/home)]
        [:span.home-plus-wrap
         [:button.home-plus {:aria-label (t :ui/home-add) :title (t :ui/home-add) :aria-haspopup "menu" :aria-expanded plus?
                             :on-click #(overlay/toggle-menu! :home-plus %)} "+"]
         (when plus? [:<> [:div.menu-scrim {:on-click #(overlay/close-menu!)}] [plus-menu #(overlay/close-menu!)]])]]
       (cond (nil? ts) [:p.muted (t :ui/home-loading)]
             (empty? ts) [:p.muted.home-empty (t :ui/home-empty)]
             ;; a Flow tile left from when the add-on was installed: nothing of it renders now
             :else [:ul.home-grid (for [x ts :when (or (store/flow?) (not (#{"processes" "flow-health"} (:kind x))))] ^{:key (:id x)} [tile x])])])))

;; --- the assistant's card --------------------------------------------------------------------

(defmethod chat/card-view :tile [{:keys [data] :as c}]
  (r/with-let [text (r/atom (:query data)) res (r/atom (:preview data)) busy (r/atom false) timer (atom nil)]
    (let [x (assoc data :kind "query" :query @text)
          voc (vocabulary-of (:graph data))
          ok? (and voc (:parts (filters/check-view-with @text voc)))
          rerun! (fn [v]
                   (js/clearTimeout @timer)
                   (reset! timer (js/setTimeout #(when (and voc (:parts (filters/check-view-with v voc)))
                                                   (reset! res :loading)
                                                   (-> (call! {:op "run" :tile (assoc x :query v)}) (p/then (fn [r] (reset! res r)))
                                                       (p/catch (fn [e] (reset! res {:state "error" :error (ex-message e)})))))
                                                400)))
          add (fn [watch?]
                (reset! busy true)
                (-> (p/let [y (add! (assoc x :made-by "assistant"))
                            _ (when watch? (watch! y true))]
                      (chat/resolve-card! c)
                      (swap! chat/msgs conj {:who :sys :text (t :chat/tile-added {"{title}" (tile-title y)})}))
                    (p/catch (fn [e] (say! (ex-message e)) (swap! chat/msgs conj {:who :sys :text (ex-message e)})))
                    (p/finally #(reset! busy false))))]
      [:div.card.card-tile
       [:span.card-tag (t :chat/tile-tag)]
       [:b.card-tile-title (:title data)]
       (when (seq (:why data)) [:p.muted (:why data)])
       (when voc [filters/editor {:initial (:query data) :lang :view :rows 3 :vocabulary-of voc :on-change #(do (reset! text %) (rerun! %))}])
       [:div.tile.card-tile-preview {:class "small"} [answer x @res]]
       [:div.row
        (when ok? [final/button :button.primary.tile-card-add {:disabled @busy :on-click #(add false)} (t :ui/home-add-to)])
        (when (and ok? (not (store/read-only? (:graph data))))
          [final/button :button.tile-card-watch {:disabled @busy :on-click #(add true)} (t :ui/home-add-watch)])
        [final/button :button.link {:on-click #(chat/resolve-card! c)} (t :ui/cancel)]]])))

(defn propose!
  "The assistant's tile card for {title graph query display why}: the query is
   run by the server first — as the person — and a query its graph's
   ontology does not answer goes back to the model with why; no card then."
  [{:keys [title graph query display why]}]
  (let [gid (or (not-empty (str graph)) @store/current)
        tile {:kind "query" :title (str title) :graph gid :query (str/trim (str query)) :display (not-empty (str display))}]
    (-> (call! {:op "run" :tile tile})
        (p/then (fn [r]
                  (if (#{"needs-fix" "no-access" "deleted"} (:state r))
                    (str "the tile's query does not fit — fix it and propose again:\n" (str/join "\n" (or (:problems r) [(:state r)])))
                    (do (swap! chat/cards conj {:card :tile :data (assoc tile :why why :preview r)})
                        "shown to the user as a card with a live preview: they can edit the query and add it to their Home — say nothing more about it"))))
        (p/catch (fn [e] (str "the server refused it: " (ex-message e)))))))
