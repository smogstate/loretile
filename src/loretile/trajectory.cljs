(ns loretile.trajectory
  "THE TRANSCRIPT PAGE of a server session (`#/sessions/<session>`, wiki/Code.md
   § Sessions): its conversation — the turns, steps and tool calls the run
   wrote (chat/transcript-view) — and its TRAJECTORY (wiki/Harness.md § 3.9,
   from LangSmith): the run as a tree read from the session graph (`POST
   /api/session {op trajectory}`, loretile.server.sessions/trajectory) — run →
   steps → each step's model call and tool call; each row its time, its units
   of text and a status icon; errors and retries marked; a step opens its
   details (the task and AI model, the reply's size, what it produced as chips
   that open the card or the node). Totals on top. First, «Memory used»: the
   topic memory the sitting that started the run offered (loretile.memory) —
   each item offered, dropped by «Don't use», or «may be out of date» — and
   how many no longer held. The WAI-ARIA tree pattern:
   arrow keys, Home / End, Enter. The session's person only: anyone else's
   answer is 404 and the page says so."
  (:require [clojure.string :as str]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.chat :as chat]
            [loretile.context :as context]
            [loretile.i18n :as i18n :refer [t]]
            [loretile.icons :as icons]
            [loretile.memory :as memory]
            [loretile.session :as session]))

(defn href [session] (str "#/sessions/" (js/encodeURIComponent session)))

(defn- n [x] (i18n/num (or x 0)))

(defn- dur [ms]
  (when (number? ms)
    (if (< ms 1000) (t :chat/traj-ms {"{n}" (n ms)}) (t :chat/traj-s {"{n}" (.toFixed (/ ms 1000) 1)}))))

(defn- clock [ms]
  (when (number? ms)
    (.toLocaleTimeString (js/Date. ms) (name @i18n/locale) #js {:hour "2-digit" :minute "2-digit" :second "2-digit"})))

(def ^:private outcome-icons
  {"ok" :lc-circle-check "retried" :lc-rotate-ccw "failed" :lc-circle-x "running" :lc-loader-circle
   "waiting" :lc-hourglass "skipped" :lc-circle-minus "pending" :lc-circle
   "offered" :lc-circle-check "dropped" :lc-circle-minus "stale" :triangle-alert})

(def ^:private kind-icons
  {"setup" :lc-play "part" :lc-file-text "merge" :lc-git-merge "links" :icon-link "settle" :lc-scale
   "model" :lc-bot "tool" :lc-wrench "memory" :lc-history "memory-item" :lc-history})

(defn- labelled-icon
  "An icon that says what it means: a tooltip and its name read aloud."
  [k words cls]
  [:span {:class (str "traj-ico " cls) :role "img" :aria-label words :title words}
   [icons/icon (if (= :icon-link k) :link k)]])

(defn- outcome-words [o] (i18n/enum-label "traj-outcome" (keyword (or o "pending"))))

(defn- label-of [{:keys [kind label]}]
  (case kind
    "part" (or label (t :chat/traj-kind-part))
    "model" (t :chat/traj-kind-model)
    "tool" (if-let [k (get chat/tool-keys label)] (t k) (str label))
    ("memory" "memory-item") label
    (i18n/enum-label "traj-kind" (keyword kind))))

;; --- the memory the sitting used ----------------------------------------------------------

(defn- sitting-msgs
  "The messages of the sitting on this device that started run `session`
   (its «reading on the server» message names it) — the open one, else a
   shelved one; nil when none here."
  [session]
  (let [has? (fn [ms] (some #(= session (:session %)) ms))
        cur @chat/msgs]
    (if (or (has? cur) (= session (:session @chat/run)))
      cur
      (:msgs (session/find-archived #(has? (:msgs %)))))))

(defn- memory-node
  "«Memory used»: what topic memory the sitting offered — each item
   offered, dropped by «Don't use», or «may be out of date» with its
   current value — and how many no longer held. nil when it offered none."
  [session]
  (let [ms (filter #(= :memory (:who %)) (sitting-msgs session))
        items (for [m ms :let [off (set (:dropped m))] x (:items m)] (assoc x ::dropped? (contains? off (context/memory-key x))))
        gone (reduce + 0 (keep :gone ms))]
    (when (or (seq items) (pos? gone))
      {:id "memory" :kind "memory" :outcome (if (some :now items) "stale" "ok") :gone gone
       :label (t :chat/memory-used {"{n}" (count (remove ::dropped? items))})
       :children (vec (map-indexed (fn [i x] {:id (str "memory-" i) :kind "memory-item" :label (:text x) :memory x
                                              :outcome (cond (::dropped? x) "dropped" (:now x) "stale" :else "offered")})
                                   items))})))

(defn- memory-details [{:keys [kind now] :as x} outcome]
  [:<>
   [:p (i18n/enum-label "memory-kind" (keyword kind)) " " (memory/from-text x)]
   [:p {:class (str "traj-memory-" outcome)}
    (case outcome
      "dropped" (t :chat/traj-memory-dropped)
      "stale" (t :chat/memory-stale {"{now}" now})
      (t :chat/traj-memory-offered))]])

(defn- why
  "Why a step failed or waits, in the reader's words; a retried one's why is its retries' note."
  [{:keys [outcome reason]}]
  (when (and (seq reason) (not= "retried" outcome)) (chat/run-why reason)))

;; --- what a step produced, as chips ---------------------------------------------------------

(defn- open-card!
  "The sitting's card for candidate `cid`: the assistant opened, the card in view."
  [cid]
  (set! js/location.hash "#/chat")
  (js/setTimeout #(some-> (js/document.querySelector (str "[data-candidate=\"" cid "\"]")) (.scrollIntoView #js {:block "center"})) 200))

(defn- chip
  "A candidate: the node it became (a link), else its card in the sitting (a
   button), else its name only."
  [{:keys [id title became]}]
  (let [card? (some #(= id (:candidate %)) @chat/cards)]
    (cond
      (:id became) [:a.chip.traj-chip {:href (str "#/g/" (js/encodeURIComponent (:graph became)) "/c/" (js/encodeURIComponent (:id became)))} title]
      card? [:button.chip.traj-chip {:on-click #(open-card! id)} title]
      :else [:span.chip.traj-chip title])))

(defn- produced-view [{:keys [candidates passages contradictions questions documents parts]}]
  [:div.traj-produced
   (when documents [:p (t :chat/traj-documents {"{d}" (n documents) "{p}" (n parts)})])
   (when (seq candidates)
     [:div [:span.muted (t :chat/traj-candidates {"{n}" (count candidates)})]
      [:div.traj-chips (for [c candidates] ^{:key (:id c)} [chip c])]])
   (when (pos? (or passages 0)) [:p.muted (t :chat/traj-passages {"{n}" (n passages)})])
   (when (seq contradictions)
     [:div [:span.muted (t :chat/traj-contradictions {"{n}" (count contradictions)})]
      [:div.traj-chips (for [c contradictions] ^{:key (:id c)} [:span.chip.traj-chip (:title c)])]])
   (when (seq questions)
     [:div [:span.muted (t :chat/traj-questions {"{n}" (count questions)})]
      [:div.traj-chips (for [c questions] ^{:key (:id c)} [:span.chip.traj-chip (:title c)])]])])

(defn- details [{:keys [kind model task reply-chars retries produced children] :as x}]
  [:div.traj-details
   ;; a step's call is its child row: its task, AI model and reply are said there
   (when (empty? children)
     [:<>
      (when (seq task) [:p (t :chat/traj-task {"{task}" task})])
      (when (seq model) [:p (t :chat/traj-model {"{model}" model})])
      (when reply-chars [:p (t :chat/traj-reply {"{n}" (n reply-chars)})])])
   (when (= "tool" kind) [:p (chat/call-words x)])
   (when (pos? (or retries 0))
     [:p.traj-retry-note (if (and (= "retried" (:outcome x)) (seq (:reason x)))
                           (t :chat/traj-retried-why {"{n}" retries "{why}" (chat/run-why (str "retried|" (:reason x)))})
                           (t :chat/traj-retried {"{n}" retries}))])
   ;; a failure's reason stands on its row already
   (when-let [w (when (not= "failed" (:outcome x)) (why x))] [:p.traj-reason w])
   (when produced [produced-view produced])
   (when (:memory x) [memory-details (:memory x) (:outcome x)])
   (when (pos? (or (:gone x) 0)) [:p.traj-memory-gone (t :chat/memory-gone {"{n}" (:gone x)})])])

;; --- the tree ---------------------------------------------------------------------------------

(defn- visible
  "The rows in view, in order: each step, and under an open one its children."
  [steps open]
  (vec (mapcat (fn [s] (cons {:node s :level 1 :parent nil}
                             (when (open (:id s)) (for [c (:children s)] {:node c :level 2 :parent (:id s)}))))
               steps)))

(defn- focus! [tree id] (some-> ^js tree (.querySelector (str "[data-row=\"" id "\"]")) .focus))

(defn- keydown!
  "The WAI-ARIA tree's keys: ↓ ↑ next / previous row, → opens a step or goes
   to its first child, ← closes it or goes to the parent, Home / End, Enter
   and Space open or close."
  [e tree rows open focused]
  (let [i (or (first (keep-indexed #(when (= @focused (:id (:node %2))) %1) rows)) 0)
        {:keys [node parent]} (get rows i)
        branch? (seq (:children node))
        go! (fn [j] (when-let [row (get rows j)] (reset! focused (:id (:node row))) (focus! tree (:id (:node row)))))
        k (.-key e)]
    (when (#{"ArrowDown" "ArrowUp" "ArrowRight" "ArrowLeft" "Home" "End" "Enter" " "} k)
      (.preventDefault e)
      (case k
        "ArrowDown" (go! (inc i))
        "ArrowUp" (go! (dec i))
        "Home" (go! 0)
        "End" (go! (dec (count rows)))
        "ArrowRight" (cond (and branch? (not (@open (:id node)))) (swap! open conj (:id node))
                           branch? (go! (inc i)))
        "ArrowLeft" (cond (and branch? (@open (:id node))) (swap! open disj (:id node))
                          parent (go! (first (keep-indexed #(when (= parent (:id (:node %2))) %1) rows))))
        ("Enter" " ") (when branch? (swap! open #(if (% (:id node)) (disj % (:id node)) (conj % (:id node)))))))))

(defn- row [{:keys [node level]} open focused]
  (let [{:keys [id kind outcome start ms tokens-in tokens-out children]} node
        branch? (seq children)
        open? (boolean (open id))
        ow (outcome-words outcome)]
    [:li {:role "treeitem" :aria-level level :aria-expanded (when branch? open?)
          :aria-selected (= id @focused) :tab-index (if (= id @focused) 0 -1)
          :data-row id :class (str "traj-row traj-" outcome " traj-level-" level)
          :on-focus #(when (= (.-target %) (.-currentTarget %)) (reset! focused id))}
     [:div.traj-line {:on-click #(do (reset! focused id) (when branch? (swap! open (if open? disj conj) id)))}
      (if branch?
        [:span.traj-twisty {:aria-hidden true} [icons/icon (if open? :lc-chevron-down :lc-chevron-right)]]
        [:span.traj-twisty])
      [labelled-icon (outcome-icons outcome :lc-circle) ow (str "traj-status traj-status-" outcome)]
      [labelled-icon (kind-icons kind :lc-circle) (i18n/enum-label "traj-kind" (keyword kind)) "traj-kind"]
      [:span.traj-label (label-of node)]
      [:span.traj-figures
       (when start [:span.traj-at (clock start)])
       (when ms [:span.traj-dur (dur ms)])
       (when (or tokens-in tokens-out)
         [:span.traj-cost {:title (t :chat/traj-cost-title)} (t :chat/traj-units {"{in}" (n tokens-in) "{out}" (n tokens-out)})])
       (when (pos? (or (:retries node) 0))
         [:span.traj-retries {:title (t :chat/traj-retried {"{n}" (:retries node)})} (str "↻ " (:retries node))])]]
     (when (and (= "failed" outcome) (why node)) [:p.traj-reason (why node)])
     (when (or open? (= 2 level)) [details node])]))

(defn- totals-view [{:keys [ms tokens calls retries cost failed]}]
  [:dl.traj-totals
   [:div [:dt (t :chat/traj-total-time)] [:dd (or (dur ms) "—")]]
   [:div [:dt (t :chat/traj-total-units)] [:dd (n tokens)]]
   [:div [:dt (t :chat/traj-total-calls)] [:dd (n calls)]]
   [:div [:dt (t :chat/traj-total-retries)] [:dd (n retries)]]
   [:div [:dt (t :chat/traj-total-cost)] [:dd (t :chat/traj-cost {"{n}" (n cost)})]]
   (when (pos? (or failed 0)) [:div.traj-failed-total [:dt (t :chat/traj-total-failed)] [:dd (n failed)]])])

(defn- tree-view [{:keys [steps]}]
  (r/with-let [open (r/atom (set (keep #(when (or (#{"failed" "retried"} (:outcome %)) (= "memory" (:kind %))) (:id %)) steps)))
               focused (r/atom (:id (first steps)))
               tree (atom nil)]
    (let [rows (visible steps @open)]
      [:ul.traj-tree {:role "tree" :aria-label (t :chat/traj-tree) :ref #(reset! tree %)
                      :on-key-down #(keydown! % @tree rows open focused)}
       (for [x rows] ^{:key (:id (:node x))} [row x @open focused])])))

(def poll-ms "How often a running session's trajectory is read again." 5000)

(defn- trajectory-view [session]
  ;; read again every `poll-ms` while the run goes on (queued, running, waiting); stops when it ends or the page goes
  (r/with-let [data (r/atom nil)
               timer (atom nil)
               gone? (atom false)
               load! (fn load! []
                       (-> (chat/session! {:op "trajectory" :session session})
                           (p/then (fn [v]
                                     (when-not @gone?
                                       (reset! data v)
                                       (when (#{"queued" "running" "waiting"} (:state v))
                                         (reset! timer (js/setTimeout load! poll-ms))))))
                           (p/catch #(when-not @gone? (reset! data {::failed (if (= 404 (:status (ex-data %))) :gone (ex-message %))})))))
               _ (load!)]
    (let [v @data]
      (cond
        (nil? v) [:p.muted (t :ui/palette-loading)]
        (= :gone (::failed v)) [:p.traj-gone (t :chat/traj-gone)]
        (::failed v) [:p.tile-error (str (t :chat/error-prefix) (::failed v))]
        :else [:<>
               [totals-view (:totals v)]
               (when-let [w (chat/run-why (:error v))] [:p.traj-run-why (str (i18n/enum-label "run-state" (keyword (or (:state v) "done"))) " · " w)])
               ;; first, the topic memory the sitting that started the run used — this device's, as the sitting is
               [tree-view (if-let [mn (memory-node session)] (update v :steps #(into [mn] %)) v)]]))
    (finally (reset! gone? true) (some-> @timer js/clearTimeout))))

(defonce ^:private tab (r/atom :trajectory))

(defn page [session]
  [:div.page.traj-page
   [:div.home-head
    [:h2 [icons/icon :lc-route] (t :chat/traj-title)]
    [:a.traj-back {:href "#/chat"} (t :chat/traj-back)]]
   ;; WAI-ARIA tabs: the arrows (and Home / End) move to the other tab and select it; one tab in the tab order
   [:div.traj-tabs {:role "tablist" :aria-label (t :chat/traj-title)
                    :on-key-down (fn [e]
                                   (let [ks [:trajectory :conversation] i (.indexOf (clj->js ks) (clj->js @tab))
                                         to (case (.-key e)
                                              ("ArrowRight" "ArrowDown") (ks (mod (inc i) 2))
                                              ("ArrowLeft" "ArrowUp") (ks (mod (dec i) 2))
                                              "Home" (first ks) "End" (last ks) nil)]
                                     (when to
                                       (.preventDefault e)
                                       (reset! tab to)
                                       (some-> (js/document.getElementById (str "traj-tab-" (name to))) .focus))))}
    (for [[k label] [[:trajectory (t :chat/traj-tab-trajectory)] [:conversation (t :chat/traj-tab-conversation)]]]
      ^{:key k}
      [:button.chip {:role "tab" :id (str "traj-tab-" (name k)) :aria-selected (= k @tab) :aria-controls "traj-panel"
                     :tab-index (if (= k @tab) 0 -1)
                     :class (when (= k @tab) "on") :on-click #(reset! tab k)} label])]
   [:div#traj-panel {:role "tabpanel" :aria-labelledby (str "traj-tab-" (name @tab))}
    (if (= :trajectory @tab)
      ^{:key session} [trajectory-view session]
      ^{:key session} [chat/transcript-view session])]])
