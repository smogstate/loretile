(ns loretile.store
  "Client state. The server holds every graph (wiki/Graph-Store.md § Backend
   mode): a graph here is its SEED — the server's rows at its head — plus the
   edits not yet confirmed. Nothing is folded or stored here but the registry
   of graphs this device opened and small settings (localStorage);
   export/import moves log.edn in and out of the git repo (wiki/Authoring.md)."
  (:require [cljs.reader :as reader]
            [clojure.string :as str]
            [reagent.core :as r]
            [promesa.core :as p]
            [loretile.agent-md :as export]
            [loretile.fold :as fold]
            [loretile.graph-rows :as graph-rows]
            [loretile.ops :as ops]
            [loretile.profile :as profile]
            [loretile.rdf :as rdf]
            [loretile.schema :as schema]
            [loretile.turtle :as turtle]
            [loretile.i18n :as i18n]))

;; SEVERAL GRAPHS (wiki/Continuous-Learning.md §9): `events` is the open
;; graph's queue — its edits the server has not confirmed yet — and `shelf`
;; every other graph's.
(def ^:private graphs-key "loretile-graphs")     ; [{:id :title}]
(def ^:private current-key "loretile-graph")     ; id of the open graph: THIS tab's in sessionStorage,
                                                 ; the last one opened in any tab in localStorage

(defonce events (r/atom []))
(defonce ^:private shelf (atom {}))   ; graph id -> its queue, every graph but the open one
(defonce graphs (r/atom []))
(defonce current (r/atom nil))   ; the open graph's id — nil: none (a first visit, the last one deleted)
(defonce last-error (r/atom nil))
;; called with [graph-id event] after every event stored HERE (an edit, an
;; undo, a copy into another graph) — loretile.sync notes it as pending
(defonce on-append (atom nil))
;; while a unit of work runs (`as-one!`): the graphs it appended to — they
;; are announced once it ends, so its events reach the server as ONE batch
(defonce ^:private held (atom nil))
(defn- appended! [gid e] (if @held (swap! held conj gid) (some-> @on-append (apply [gid e]))))
(declare import-edn! read-log sync-bound! load-registry! kg-of)

;; AS-OF VIEW (2026-10-31): {:valid ms :recorded ms} or nil. While set, EVERY
;; reader of `kg` sees the graph as it stood then (the server folds it) and
;; `append!` refuses — the past is for looking at. Never persisted.
(defonce as-of (r/atom nil))

;; THE SERVER'S GRAPHS (wiki/Graph-Store.md § Backend mode): a graph here is a
;; SEED — the graph as the server's rows give it at its head — plus its queue
;; in `events` / `shelf`. Server-first: unconfirmed is unsaved.
(defonce seeds (r/atom {}))       ; gid → {:kg :head :last-id} — the server's graph at its head
(defonce views (r/atom {}))       ; [gid as-of] → the graph as it stood, folded by the server
;; hooks loretile.sync fills (it requires this namespace, not the other way):
(defonce fetch-seed (atom nil))   ; gid → fetch its seed (the server's rows)
(defonce fetch-log (atom nil))    ; gid → promise of its whole log, from the server

(defn after!
  "`f` on a write's answer `r`: at once for a value (a refusal at the door),
   when it resolves for a promise (the server answers). What `f` returns, or
   a promise of it."
  [r f]
  (if (p/promise? r) (p/then r f) (f r)))

(defn after-all!
  "`f` on the answers `rs` of several writes (in order): at once when every
   one is a value, when all resolve when any is a promise."
  [rs f]
  (let [rs (vec rs)]
    (if (some p/promise? rs) (p/then (p/all rs) f) (f rs))))

;; this session's stored edits with the graph just before each — what undo reads:
;; {:graph id :by [[event kg-before] …]}, the last 50
(defonce ^:private befores (atom nil))

(defn kg
  "The open graph: its seed — the server's rows, kept up to date by the rows
   the server sends back (`apply-rows!`). Nothing is folded here
   (wiki/Graph-Store.md § Backend mode, step 3): an edit shows once the
   server stored it. Empty while the seed is on its way (`loading?`); the
   past view is the server's fold of it (`views`), HEAD until that arrives."
  []
  (let [gid @current at @as-of
        head (or (:kg (get @seeds gid)) fold/empty-kg)]
    (if at (or (get @views [gid at]) head) head)))

;; the graph being duplicated, its duplicate to be opened (sync/duplicate!), or nil
(defonce opening (r/atom nil))

(defn loading?
  "Is the open graph's seed still on its way — or the graph to open still
   being made (a demo's copy)?"
  []
  (or (some? @opening) (nil? (get @seeds @current))))

(defn view-pending?
  "Is the past view asked of the server and not yet here?"
  []
  (boolean (and @as-of (nil? (get @views [@current @as-of])))))

(defn locale-for-new
  "The locale new content in the open graph is stamped with: the graph's own
   content language, else the interface language (an empty graph)."
  []
  (or (fold/content-locale (kg)) (name @i18n/locale)))

(defn- read-ls
  ([k default] (read-ls js/localStorage k default))
  ([^js storage k default]
   (try (or (some-> (.getItem storage k) reader/read-string) default)
        (catch :default _ default))))

;; Every write REPORTS. Swallowing a failed setItem is how a full quota
;; used to destroy a graph in silence: the shelf write failed, the working
;; copy was then replaced by the graph being switched to, and the drawer
;; still listed a graph whose log no longer existed anywhere.
(defn write!
  "true on success; false and a visible error when storage refuses.
   localStorage unless `storage` is given (sessionStorage: this tab's own)."
  ([k v] (write! js/localStorage k v))
  ([^js storage k v]
   (try (.setItem storage k v) true
        (catch :default _
          (reset! last-error {:error :storage-full :detail k})
          false))))

(defn- persist-registry!
  "The registry (shared by every tab), the open graph — this tab's own
   (sessionStorage), and the last one opened, where a new tab starts."
  []
  (and (write! graphs-key (pr-str @graphs))
       (write! js/sessionStorage current-key (pr-str @current))
       (write! current-key (pr-str @current))))

(defn- shelve! [id evs]
  (swap! shelf assoc id evs)
  true)

(defn graph-events
  "Any graph's QUEUE, open or shelved: the edits not yet stored by the
   server, which holds everything else."
  [id]
  (if (= id @current) @events (get @shelf id [])))

(defn seed!
  "Graph `gid` as the server's rows give it at event `head` — whole, or a
   WINDOW of a big graph (`window`: {:centre :total :whole :ids}, wiki/Big-Graphs.md
   slice 3). Rows are state, not events: a later `apply-rows!` over it changes
   nothing twice."
  [gid g head last-id & [window]]
  ;; a window that moved (slice 3) may be answered older than the graph here
  ;; (an edit stored and applied meanwhile): refused — the caller asks again
  (if (and window (< head (or (:head (get @seeds gid)) 0)))
    false
    (do (swap! seeds assoc gid {:kg g :head head :last-id last-id :window window})
        true)))

(defn window-of
  "What the open graph's seed holds: {:centre :total :whole :ids} — `:whole`
   true for a graph of at most 2 000 topics (all of it), else the window
   around `:centre` (`:ids`: the topics walked, nearest first)."
  ([] (window-of @current))
  ([gid] (:window (get @seeds gid))))

(defn windowed?
  "Does the open graph's seed hold only a window of it?"
  []
  (false? (:whole (window-of))))

(defn- seed-new!
  "A graph made here, not yet on the server — empty, at head 0."
  [gid]
  (swap! seeds assoc gid {:kg fold/empty-kg :head 0 :last-id nil}))

(defn seed-head
  "The server event its seed stands at (0: a graph made here)."
  [gid]
  (or (:head (get @seeds gid)) 0))

(defn last-id-of
  "The id of graph `gid`'s newest event — its seed's when the suffix is empty."
  [gid]
  (or (:ev/id (peek (graph-events gid))) (:last-id (get @seeds gid))))


(def demos
  "The demo graphs: [slug title-key description-key] (kg/demo; the server
   seeds them as urn:loretile:demo:<slug>, their logs carry no title)."
  [[:sql :ui/demo-sql-t :ui/demo-sql]
   [:infosec :ui/demo-infosec-t :ui/demo-infosec]
   [:vineyard :ui/demo-vineyard-t :ui/demo-vineyard]
   ;; an ontology and a data graph on it, not learning (kg/demo/build_platform.py)
   [:platform :ui/demo-platform-t :ui/demo-platform]
   [:platform-model :ui/demo-platform-model-t :ui/demo-platform-model]
   ;; «Обучение», the starter model every course demo is on (kg/demo/build_learning_model.py)
   [:learning-model :ui/demo-learning-model-t :ui/demo-learning-model]
   ;; «Бизнес», a ready model of how a business works (kg/demo/build_business_model.py)
   [:business-model :ui/demo-business-model-t :ui/demo-business-model]
   [:guide :ui/demo-guide-t :ui/demo-guide]])

(defn demo-title
  "A demo graph's title in the UI's language, nil for any other graph."
  [id]
  (some (fn [[slug kt _]] (when (= id (schema/demo-id (name slug))) (i18n/t kt))) demos))

(defn graph-title [id]
  (or (:title (first (filter #(= id (:id %)) @graphs))) (demo-title id) id))

(defn load!
  "The registry of graphs this device opened. A promise; the app renders
   after it, the open graph's seed comes from the server (sync/boot-kg!)."
  []
  (load-registry!)
  (js/Promise.resolve nil))

(defn new-graph-id
  "A URN for a graph nobody named (graph ids are URNs, `schema/graph-id?`):
   the «new graph» form asks for one; the rest — the first graph, a learner's
   own, the interview's — get urn:loretile:graph:<time>-<random>."
  []
  (str "urn:loretile:graph:" (.toString (js/Date.now) 36) "-" (subs (str (random-uuid)) 0 4)))

(defn- load-registry! []
  ;; no graph is made for a first visit (Denis 2026-12-04): the device opens
  ;; none — `current` nil — and the app shows the Graphs view (the demos, the
  ;; «new graph» form) until one is opened or made. EACH TAB its own graph:
  ;; this tab's (a reload), else the last one opened in any tab (a new tab)
  (let [gs (vec (read-ls graphs-key nil))
        listed? (fn [id] (some #(= id (:id %)) gs))
        own (read-ls js/sessionStorage current-key nil)
        cur (if (listed? own) own (read-ls current-key nil))]
    (reset! graphs gs)
    (reset! current (if (listed? cur) cur (:id (first gs))))
    (when @current (write! js/sessionStorage current-key (pr-str @current)))))

(declare switch-graph! new-graph! dropped! open!)

(defn watch-other-tabs!
  "Tabs share one origin and one registry (localStorage), but EACH TAB KEEPS
   ITS OWN OPEN GRAPH (sessionStorage; Denis 2026-12-04 — opening a graph in
   one tab used to force every other tab onto it). Another tab's registry is
   re-read rather than written over; when it no longer lists the graph open
   here (deleted there), this tab leaves it — for another graph, as a delete
   here would — and `on-gone` is called with its title (a neutral notice)."
  [on-gone]
  (.addEventListener
   js/window "storage"
   (fn [^js e]
     (when (= graphs-key (.-key e))
       (let [gid @current
             title (graph-title gid)
             had? (some #(= gid (:id %)) @graphs)]
         (reset! graphs (read-ls graphs-key @graphs))
         (when (and had? (not-any? #(= gid (:id %)) @graphs))
           (dropped! gid (map :ev/id @events) {:error :graph-deleted :detail title})
           (when (if-let [other (first @graphs)]
                   (switch-graph! (:id other))
                   ;; none left: none open — the Graphs view, as after a delete here
                   (open! nil [] @graphs))
             (swap! shelf dissoc gid)
             (swap! seeds dissoc gid)
             (some-> on-gone (apply [title])))))))))

(defn- open!
  "Make graph `id` with log `evs` the open one, the registry becoming `gs`:
   the working copy first, then the registry. A refused write puts the
   previous graph back — the working copy and `current` must never name
   different graphs, or the next switch shelves one graph's log over
   another's only copy (review 2026-10-16 A15). The previous graph is
   already on its shelf when this runs. true when opened."
  [id evs gs]
  (let [old-id @current old-evs @events old-gs @graphs]
    (reset! current id) (reset! events evs) (reset! graphs gs)
    ;; its queue lives in `events` now: a copy left on the shelf kept «saving…»
    ;; on for good once its edits were stored (2026-12-05)
    (or (and (persist-registry!)
             (do (swap! shelf dissoc id)
                 ;; another graph: the last one's error is not this one's (novice walk
                 ;; 2026-12-06: a refusal on the guide stayed red over her own graph);
                 ;; no connection is no graph's, it stays
                 (when (and (not= id old-id) (not= :server-unreachable (:error @last-error)))
                   (reset! last-error nil))
                 true))
        (let [err @last-error]
          (reset! current old-id) (reset! events old-evs) (reset! graphs old-gs)
          (persist-registry!)
          (reset! last-error err)
          false))))

(defn switch-graph!
  "Shelve what is open, then open another. ABORTS if the shelf write fails:
   losing the open graph is never an acceptable cost of navigating."
  [id]
  (let [ok (and (not= id @current) (shelve! @current @events)
                (open! id (get @shelf id []) @graphs))]
    (when (and ok (nil? (get @seeds id))) (some-> @fetch-seed (apply [id])))
    ok))

(declare append!)

(defn new-graph!
  "Shelve what is open, start an empty graph. Returns its id, or nil when
   the open graph could not be shelved. `personal?` marks a learner's own
   graph (built from their material): what they accept there is `generated`
   (ruling 2026-10-02) and it stays private (decision #1)."
  [title & [{:keys [personal? id ontology]}]]
  (let [id (or id (new-graph-id))]
    (seed-new! id)
    (when (and (shelve! @current @events)
               ;; :server? — its first write goes now: a graph the server holds (sync/prune!)
               (open! id [] (conj @graphs (cond-> {:id id :title title :server? true}
                                            personal? (assoc :personal? true)
                                            ontology (assoc :ontology ontology)))))
      ;; the title is a graph property too, so it travels with the log (a
      ;; server lists graphs by it — wiki/Graph-Sync.md); `ontology`: an
      ;; ontology graph not whole yet, named now, copied once it is (`sync-bound!`)
      (append! {:ev/type :change :ops [[:graph-set (cond-> {:title title} ontology (assoc :ontology ontology))]]})
      id)))

(defonce ^:private said-memo (atom nil))   ; [profile locale said]

(defn profile-of
  "Graph `k`'s ontology as a person reads it: an ontology graph's three
   kinds (fold's English «type», «interface», «value type», for agents) in
   the UI's words — тип, общие поля, формат значения (wiki/Code.md § WORDS)."
  [k]
  (let [p (fold/profile k)]
    (if-not (:ontology-graph? k)
      p
      (let [[p0 l0 said] @said-memo]
        (if (and (identical? p p0) (= l0 @i18n/locale))
          said
          (let [said (update p :node-types (fn [nts] (mapv #(assoc % :label (i18n/enum-label "ontokind" (:id %))) nts)))]
            (reset! said-memo [p @i18n/locale said])
            said))))))

(defn profile
  "The open graph's ontology (`profile/none` until its log binds one)."
  []
  (profile-of (kg)))

(defn- turtle-file?
  "A .ttl name, or text that opens like Turtle (@prefix, PREFIX, @base, <iri>)."
  [text fname]
  (or (str/ends-with? (str/lower-case (str fname)) ".ttl")
      (boolean (re-find #"^\s*(#[^\n]*\n\s*)*(@prefix|@base|PREFIX|BASE|<)" (str text)))))

(defn read-profile
  "An author's ontology file → {:profile p :report r?} or {:error e}: EDN
   in Loretile's own shape, or Turtle from an ontology editor (OWL/RDFS
   classes and object properties,
   `loretile.turtle`; 2026-10-23). Validated here so the drawer can refuse
   before a graph is created for it."
  ([text] (read-profile text nil))
  ([text fname]
   (if (turtle-file? text fname)
     (try
       (let [{:keys [profile report error]} (turtle/profile (turtle/parse text) {:lang (name @i18n/locale)})]
         (cond
           error {:error {:error :bad-ontology :detail error}}
           (profile/problems profile) {:error {:error :bad-profile :detail (profile/problems profile)}}
           :else {:profile profile :report report}))
       (catch :default e {:error {:error :bad-ontology :detail (ex-message e)}}))
     (try
       (let [p (reader/read-string text)]
         (if-let [why (profile/problems p)]
           {:error {:error :bad-profile :detail why}}
           {:profile p}))
       (catch :default e {:error {:error :bad-edn :detail (str e)}})))))

(defn graph-personal?
  "Is graph `id` a learner's own (built from their material)?"
  [id]
  (boolean (:personal? (first (filter #(= id (:id %)) @graphs)))))

(defn personal?
  "Is the open graph a learner's own?"
  []
  (graph-personal? @current))


(defn forget-graph!
  "Drop a graph and its log. The open one cannot be dropped."
  [id]
  (when (not= id @current)
    (swap! graphs (fn [gs] (vec (remove #(= id (:id %)) gs))))
    (swap! shelf dissoc id)
    (swap! seeds dissoc id)
    (persist-registry!)))

(defn graph-kgs
  "Every graph folded — what the catalog spans. The author edits one graph
   at a time; the learner browses across all of them."
  []
  ;; the open graph is the one already folded (`kg`): a refold per render
  ;; held the catalog 5 s at 40k. ponytail: a shelved graph still folds on
  ;; every call, and the open one in the past view — cache by log if either
  ;; ever shows up. Atoms read HERE, never inside the lazy `for` (a render
  ;; that realised it later would not subscribe to them).
  ;; a graph whose seed has not come yet is left out and asked for
  (let [cur @current head (kg) sd @seeds]
    (keep (fn [g] (cond (= (:id g) cur) (assoc g :kg head)
                        (get sd (:id g)) (assoc g :kg (:kg (get sd (:id g))))
                        :else (do (some-> @fetch-seed (apply [(:id g)])) nil)))
          @graphs)))

(declare demo-original?)

(defn find-course
  "Which graph holds this course? Returns {:id :title :kg :course} or nil.
   The learner's route carries only the course id, so the graph is resolved
   rather than routed: the open graph first, a demo's shared original last —
   a duplicate of it holds the same course (2026-12-09: both can be here)."
  [course-id]
  (let [cur @current]
    (first (for [g (sort-by #(cond (= cur (:id %)) 0 (demo-original? (:id %)) 2 :else 1) (graph-kgs))
                 :let [c (get-in g [:kg :courses course-id])]
                 :when c]
             (assoc g :course c)))))

(defn append-to?
  "Is `graph-id` still the open graph? Long-running work (an LLM round trip)
   captures the graph it started in and checks before writing."
  [graph-id]
  (or (nil? graph-id) (= graph-id @current)))

;; WHO writes (2026-10-21: every event said «denis»). One stable id per
;; device, made once; the person's name is set in Settings and written into
;; each graph they change as `author-named`, so an exported graph still says
;; who added and changed what. Renaming writes a new `author-named`; the id
;; — what every event carries — never changes.
(def ^:private author-key "loretile-author")

(def signed-in
  "The person the company's sign-in proxy named ({:id \"u-…\" :name :roles}),
   written by the server into the page's loretile-backend meta
   ([:auth :trust-headers]); nil otherwise. Then they are the author: no
   device id, no name typed in Settings — the server refuses any other."
  (some-> (js/document.querySelector "meta[name=loretile-backend]")
          (.getAttribute "content") reader/read-string :person))

(defonce author
  (r/atom (let [a (read-ls author-key nil)]
            (cond
              signed-in (select-keys signed-in [:id :name])
              (and (map? a) (seq (:id a))) a
              ;; written on the first change, not here: a page that only reads writes nothing
              :else {:id (str "a-" (subs (str (random-uuid)) 0 8)) :name ""}))))

(defn set-author-name!
  "The person's name for every change from this device. true when saved —
   never when signed in: the sign-in names them."
  [n]
  (let [a (assoc @author :name (str/trim (str n)))]
    (when (and (not signed-in) (write! author-key (pr-str a)))
      (reset! author a)
      true)))

(declare append!)

(defn- name-author!
  "Before a change, the graph learns the author's name when it does not
   know it yet (or knows an older one). Nothing when no name is set."
  []
  (let [{:keys [id name]} @author]
    (when (and (seq name) (not= name (get-in (kg) [:authors id])))
      (append! (ops/name-author id name)))))

(defn- naming?
  "Is `e` the change that names an author (it must not name one first)?"
  [e]
  (some (fn [[op a]] (and (= :graph-set op) (contains? a :authors))) (:ops e)))

(defn- copy?
  "Is `e` a write the app makes itself into graph `gid`, not the author's
   edit — no «Undo» for it (novice walk 2026-12-11: «Изменено · Отменить»
   right after making a graph, and «Отменить» found nothing)? An ontology's
   copy, or the naming of the model a graph is on (`model-for!`); a graph's
   making — its first write, titled, nothing stored yet. A copy of ANOTHER
   model is a move onto it (`rebind!`) — the person's edit, undone like any."
  [gid e]
  (some (fn [[op a]] (and (= :graph-set op)
                          (or (and (contains? a :title) (zero? (seed-head gid)))
                              (and (or (contains? a :ontology-copy) (contains? a :ontology))
                                   ;; a first binding (no model yet) is the app's too
                                   (let [cur (get-in @seeds [gid :kg :ontology :graph])] (or (nil? cur) (= cur (:ontology a))))))))
        (:ops e)))

;; undo / redo (2026-11-20): this session's own edits, per graph, newest
;; last. An undo is a NEW change (fold/undo-ops) — the log stays append-only.
;; reactive: the rail's undo button is there only while there is something to undo
(defonce ^:private undo-stack (r/atom {}))   ; graph id -> [ev-id …]
(defonce ^:private redo-stack (r/atom {}))   ; graph id -> [ev-id of an undo …]
;; (fn [gid ev]) — an undoable edit of the open graph was stored: the snackbar offers its undo
(defonce on-edit (atom nil))
;; the banner's words for an error (`ui/error-text`), set by the UI at load: a
;; refused card says on itself why (chat cannot require the UI)
(defonce error-words (atom nil))
(defonce ^:private replaying? (atom false))

(declare remote-append!)

(defn append!
  "An edit of the open graph, sent to the server (`remote-append!`): a
   PROMISE of its answer — nil once stored, the refusal otherwise; read it
   with `after!`. A refusal at the door (the past view) is a value.
   `:quiet` — the guard's refusals (#{:duplicate …}) the banner leaves to
   the writer: a reading counts them in its «Skipped»."
  [e & [{:keys [quiet]}]]
  (cond
    @as-of (do (reset! last-error {:error :past-view}) @last-error)
    :else (do (when-not (naming? e) (name-author!))
              (remote-append! @current e quiet))))

;; --- the server folds, this browser applies its rows ---------------------------
;; An edit is checked for its shape, queued (`events` / `shelf`) and sent
;; (sync); its promise answers once the server stored it and the rows it sent
;; back are in the graph (`apply-rows!`) — or with the refusal.
(defonce ^:private pending (atom {}))   ; ev-id → {:ok resolve :undo? :graph :ev}

(defonce ^{:doc "Has an edit waited for the server's answer 600 ms or more (any
  graph)? The «saving…» sign; a quick answer never shows it."}
  saving (r/atom false))
(defonce ^:private saving-timer (atom nil))

(defonce ^{:doc "How many times edits were taken back (refused, or the server out of
  reach). A semi-controlled input keeps what was typed in its DOM even when
  the stored value did not change: what holds them (the node popup) is keyed
  by this, so a take-back shows the stored value again."}
  taken-back (r/atom 0))

(defonce ^{:doc "Edits of a field — properties of a node or a link that exist —
  the server could not be reached for (2026-12-05): gid → [event …]. Out of
  the queue, so never sent again by themselves; the popup shows their values
  marked «not saved» (`unsaved-props`) until `retry!` sends them, or a newer
  edit of the same properties is stored."}
  unsaved (r/atom {}))

(defn- prop-touches
  "The [target name] pairs a change sets when it only sets properties —
   target a node id or [from type to] — else nil."
  [e]
  (when (every? (fn [[op & args]] (and (#{:node-set :edge-set} op) (map? (last args)) (= [:properties] (keys (last args))))) (:ops e))
    (not-empty (set (for [[op & args] (:ops e) k (keys (:properties (last args)))]
                      [(if (= :node-set op) (first args) (vec (butlast args))) k])))))

(defn- holdable?
  "Is `e` an edit of fields of what graph `gid` already holds (no creation)?"
  [gid e]
  (let [kg (:kg (get @seeds gid))]
    (and (prop-touches e)
         (every? (fn [[op a b c]] (if (= :node-set op)
                                    (some? (fold/node-at kg a))
                                    (some #(and (= a (:from %)) (= b (:type %)) (= c (:to %))) (:edges kg))))
                 (:ops e)))))

(defn- unhold
  "Held edits `held` without those `evs` replace: the same ids, or every
   property they set set again by `evs`."
  [held evs]
  (let [ids (set (map :ev/id evs)) cover (reduce into #{} (keep prop-touches evs))]
    (vec (remove #(or (ids (:ev/id %)) (every? cover (prop-touches %))) held))))

(defn unsaved-props
  "The properties held edits of the open graph set on `target` (a node id,
   or [from type to]): {name value-or-nil}, nil when none."
  [target]
  (reduce (fn [m e] (reduce (fn [m [op & args]]
                              (if (= target (if (= :node-set op) (first args) (vec (butlast args))))
                                (merge (or m {}) (:properties (last args)))
                                m))
                            m (:ops e)))
          nil (get @unsaved @current)))

(defn with-props
  "`props` (a :properties map) with `over` laid on it — a nil value removes."
  [props over]
  (reduce-kv (fn [m k v] (if (nil? v) (dissoc m k) (assoc m k v))) (or props {}) over))

(defn- queue! [gid f]
  (if (= gid @current) (swap! events f) (swap! shelf update gid (fnil f [])))
  (if (or (seq @events) (some seq (vals @shelf)))
    (when-not @saving-timer (reset! saving-timer (js/setTimeout #(reset! saving true) 600)))
    (do (some-> @saving-timer js/clearTimeout) (reset! saving-timer nil) (reset! saving false))))

(defn- remote-append!
  [gid e & [quiet]]
  (let [e (cond-> (merge {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor (:id @author) :ev/ts (js/Date.now)} e)
            (and (:ev/ts e) (not (:ev/recorded e))) (assoc :ev/recorded (js/Date.now)))
        err (cond (nil? (get @seeds gid)) (do (some-> @fetch-seed (apply [gid])) {:error :not-loaded :detail gid})
                  (not (schema/valid? e)) {:error :invalid-schema :detail (schema/explain e)})]
    (when (nil? (read-ls author-key nil)) (write! author-key (pr-str @author)))
    (if err
      (do (reset! last-error err) err)
      (p/create (fn [ok _]
                  (swap! pending assoc (:ev/id e)
                         {:ok ok :graph gid :ev e :quiet quiet
                          :undo? (and (not @replaying?) (fold/undoable? e) (not (naming? e)) (not (copy? gid e)))})
                  (queue! gid #(conj % e))
                  (appended! gid e))))))

(defonce ^:private refused-at (atom 0))   ; when the banner last said a refusal (ms)

(defn apply-rows!
  "The rows the server sent (projection/delta-since) onto graph
   `gid`'s seed — its graph without a fold here. `stored` = the ids of this
   browser's edits they carry: those leave the queue, go on the undo stack
   (with the graph just before them) and their promises answer nil."
  [gid rows stored]
  (when-let [{before :kg seed-head :head} (get @seeds gid)]
    (let [;; rows older than the seed (it was replaced meanwhile — a window that
          ;; moved): the seed already holds them; only the queue is settled
          older? (< (or (:head rows) 0) (or seed-head 0))
          after (if older? before (fold/apply-delta before (graph-rows/rows->delta before rows)))
          mine (keep #(get @pending %) stored)]
      ;; (nothing new — a live pull's answer: the seed stays identical, nothing re-renders)
      (when-not (or older? (and (identical? after before) (= (:head rows) seed-head)))
        (swap! seeds assoc gid (assoc (get @seeds gid) :kg after :head (:head rows) :last-id (:last-id rows)))
        ;; the registry follows the model the graph is on — a move (`rebind!`), its
        ;; undo, another tab's: `sync-bound!` copies by the registry's binding
        (when-let [o (get-in after [:ontology :graph])]
          (when (some #(and (= gid (:id %)) (not= o (:ontology %))) @graphs)
            (reset! graphs (mapv #(cond-> % (= gid (:id %)) (assoc :ontology o)) @graphs))
            (persist-registry!))))
      (queue! gid (fn [q] (vec (remove (comp (set stored) :ev/id) q))))
      (when (seq mine)
        (swap! befores (fn [m] {:graph gid
                                :by (vec (take-last 50 (into (if (= (:graph m) gid) (:by m) []) (map (fn [x] [(:ev x) before]) mine))))})))
      ;; a stored edit replaces a held one of the same fields
      (when (and (seq mine) (seq (get @unsaved gid))) (swap! unsaved update gid unhold (map :ev mine)))
      (doseq [{:keys [ev undo?]} mine]
        (swap! pending dissoc (:ev/id ev))
        (when undo?
          (swap! undo-stack update gid (fnil conj []) (:ev/id ev))
          (swap! redo-stack dissoc gid)))
      ;; the snackbar's «Undo» first: the writer's own words, on the answer, follow it
      (when-let [e (when (= gid @current) (:ev (last (filter :undo? mine))))]
        (some-> @on-edit (apply [gid e])))
      (doseq [{:keys [ok]} mine] (ok nil))
      ;; a confirmed edit of the user's clears the banner — not the author's naming,
      ;; which rides along with a session's first edit and wiped its refusal at once
      ;; — nor an edit made BEFORE a refusal it shared a batch with («accept all»: the
      ;; others' confirmations wiped the one refusal, split-check 2026-12-15)
      (when (some #(and (not (naming? (:ev %))) (> (or (:ev/ts (:ev %)) 0) @refused-at)) mine) (reset! last-error nil))
      ;; an ontology graph's change flows into the graphs bound to it
      (when (:ontology-graph? after) (sync-bound! gid)))))

(defn add-part!
  "Topics and links of graph `gid` the server sent beside its window (a
   hub's neighbours, sync/expand!) added to the seed — the window stays, a
   later move of it drops them. `hub`'s count of links the window left out
   (:hidden) drops by those now held."
  [gid part hub]
  (when-let [{before :kg w :window} (get @seeds gid)]
    (let [links #(count (remove (fn [e] (= :grounded-in (:type e))) (fold/edges-at % hub)))
          after (fold/apply-delta before {:nodes (into {} (for [[id n] (:concepts part) :when (nil? (fold/node-at before id))] [id [:concepts n]]))
                                          :edges (into {} (map (fn [e] [[(:from e) (:to e) (:type e)] e])) (:edges part))})
          left (- (+ (get-in w [:hidden hub] 0) (links before)) (links after))]
      (swap! seeds update gid assoc :kg after
             :window (if (pos? left) (assoc-in w [:hidden hub] left) (update w :hidden dissoc hub))))))

(defn refused!
  "The server refused edit `id` of graph `gid` with `err`: it
   leaves the queue, its promise answers the refusal and the banner says it
   — unless its writer asked for that refusal quiet (`append!`'s :quiet)."
  [gid id err]
  (queue! gid (fn [q] (vec (remove #(= id (:ev/id %)) q))))
  (swap! taken-back inc)
  (let [{:keys [ok quiet]} (get @pending id)]
    (when ok (swap! pending dissoc id) (ok err))
    (when-not (contains? quiet (get-in err [:detail :error]))
      (reset! refused-at (js/Date.now))
      (reset! last-error err))))

(defn dropped!
  "Edits `ids` of graph `gid` were taken back (the server out of reach, or
   it did not answer in time — sync/sync!): out of the queue, their promises
   answering `err`; the graph is the server's rows, which they never touched."
  [gid ids err]
  (let [gone (set ids)
        ;; no connection: an edit of a field is held, its value kept in the popup
        ;; marked «not saved» (2026-12-05) — never resent but by `retry!`
        kept (when (= :server-unreachable (:error err))
               (filter #(and (gone (:ev/id %)) (holdable? gid %)) (graph-events gid)))
        held? (set (map :ev/id kept))]
    (queue! gid (fn [q] (vec (remove (comp gone :ev/id) q))))
    (when (seq kept) (swap! unsaved update gid #(into (unhold % kept) kept)))
    (when (seq ids) (swap! taken-back inc))
    (doseq [id ids] (when-let [{:keys [ok]} (get @pending id)]
                      (swap! pending dissoc id)
                      (ok (cond-> err (held? id) (assoc :held? true)))))))

(defn retry!
  "Send again the edits held for want of a connection (`unsaved`) — only
   when asked (the banner's or a field's «Retry»): nothing goes by itself."
  []
  (let [all @unsaved]
    (reset! unsaved {})
    (doseq [[gid evs] all :when (seq evs)]
      (doseq [e evs] (swap! pending assoc (:ev/id e) {:ok identity :graph gid :ev e :undo? (fold/undoable? e)}))
      (queue! gid #(into % evs))
      (appended! gid nil))))

(defn as-one!
  "Run `f`, one unit of work (a card: a topic with its material and
   questions): the events it appends are announced when it ends, so they go
   to the server as ONE batch, one request (server-first, wiki/Graph-Store.md
   § Backend mode). ponytail: a refusal takes back only the refused event and
   the rest goes again (sync/sync!) — whole-card take-back if that ever bites;
   the page's guard is the server's, so a refusal there is rare. Nested calls
   join the outer one."
  [f]
  (if @held
    (f)
    (do (reset! held #{})
        (try (f)
             (finally (let [gs @held]
                        (reset! held nil)
                        (doseq [g gs] (some-> @on-append (apply [g nil])))))))))

;; --- the ontology as its own graph (wiki/Ontology-Graph.md) ------------------

(defonce sync-refused (r/atom {}))   ; data graph id -> guard error of the last copy it refused

(defn- stamp [gid e]
  (merge {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor (:id @author) :ev/ts (js/Date.now)} e))

(defn- append-to-log!
  "One event for ANY graph, open or shelved, sent to the server: a promise
   of its answer (`remote-append!`)."
  [gid e]
  (remote-append! gid e))

(defn- set-graph-props!
  "Graph properties `props` of graph `id`, open or not, on its registry row
   and in its log (they travel with it: the server and other browsers see
   them). A graph not held here has its seed fetched first — the server takes
   edits only for a graph this browser holds. A refusal, or a server out of
   reach, puts the row back and says so. A promise of the server's answer."
  [id props]
  (let [row (some #(when (= id (:id %)) %) @graphs)
        set-row! (fn [f] (swap! graphs (fn [gs] (mapv #(if (= id (:id %)) (f %) %) gs))) (persist-registry!))
        ;; refused or out of reach: the row says again what the server holds
        undo! (fn [err]
                (set-row! (fn [g] (reduce (fn [g k] (if (contains? row k) (assoc g k (get row k)) (dissoc g k))) g (keys props))))
                (reset! last-error err)
                err)]
    (set-row! #(merge % props))
    (-> (p/let [_ (when (nil? (get @seeds id)) (some-> @fetch-seed (apply [id])))]
          (append-to-log! id (stamp id {:ev/type :change :ops [[:graph-set props]]})))
        (p/then #(some-> % undo!))
        (p/catch (fn [_] (undo! {:error :server-unreachable :detail 0}))))))

(defn rename-graph! [id title] (set-graph-props! id {:title title}))

(defn archive-graph!
  "Archived (true) or back (false): an archived graph is out of the Graphs
   view's list, kept whole on the server. A promise of the server's answer."
  [id archived?]
  (set-graph-props! id {:archived archived?}))

(defn replace-log!
  "Put a graph's whole queue, open or shelved — what sync does when it takes
   edits back. true."
  [gid evs]
  (if (= gid @current)
    (do (reset! events (vec evs)) true)
    (shelve! gid (vec evs))))

(defn add-server-graph!
  "A graph kept by the server, brought onto this device: its log and a
   registry row, then opened. Its id, or nil when the open graph could not
   be shelved."
  [{:keys [id title ontology]} evs]
  (when (and (shelve! @current @events) (shelve! id (vec evs)))
    (reset! graphs (conj (vec (remove #(= id (:id %)) @graphs))
                         (cond-> {:id id :title (or title id) :server? true} ontology (assoc :ontology ontology))))
    (when (open! id (vec evs) @graphs) id)))

(defn demo-original?
  "Is graph `id` a demo's shared original (read-only on the server), never a
   duplicate? A duplicate takes an id of its own."
  [id]
  (and (string? id) (str/starts-with? id (schema/demo-id ""))))

;; the roles the sign-in proxy names (LORETILE_ROLES; the server enforces them —
;; main/role-refusal): «viewer» reads only, «admin» may delete any graph. With no
;; sign-in, or neither role, a person edits as before.
(defn- role? [r] (boolean (some #(= r (str/lower-case %)) (:roles signed-in))))
(def admin? (role? "admin"))
(def viewer? "Reads only (admin wins over viewer)." (and (role? "viewer") (not admin?)))

(defn read-only?
  "May this person write nothing into graph `id` — a demo's original, or they
   are a viewer?"
  [id]
  (or viewer? (demo-original? id)))

(defn may-delete?
  "May this person delete a graph for good? Signed in by the proxy: admins only."
  []
  (or (not signed-in) admin?))

(defn add-graph-row!
  "A graph the server made for this person (a duplicate, sync/duplicate!):
   its registry row, not yet opened. true when kept."
  [{:keys [id] :as row}]
  (swap! graphs #(conj (vec (remove (fn [g] (= id (:id g))) %)) (assoc row :server? true)))
  (persist-registry!))

(defn ontology-graphs
  "The graphs on this device that describe a vocabulary (their ontology is
   the built-in types one), as registry rows."
  []
  (filter #(= fold/types-ontology (:ontology %)) @graphs))

(defn- copy-event
  "The event that gives a data graph the ontology graph `oid` as it stands:
   a graph property holding the vocabulary read out of it (wiki/Property-Graph.md)."
  [oid]
  (when-let [okg (kg-of oid)]
    (when-let [op (fold/ontology-copy-op okg oid (last-id-of oid))]
      (stamp nil {:ev/type :change :ops [op]}))))

(defn ontology-latest
  "The ontology graph `oid` as a copy would carry it now: the vocabulary, or
   nil when it is not whole."
  [oid]
  (some-> (copy-event oid) :ops first second :ontology-copy))

(defn stuck
  "Is the open graph held on an old version of its ontology — because the
   newest would drop types or relations its data uses? {:breaks :latest}
   or nil. Computed live, so it survives a reload (the refusal note does not)."
  []
  (let [k (kg)]
    (when-let [oid (get-in k [:ontology :graph])]
      (when-let [latest (some-> (ontology-latest oid) profile/normalize)]
        (when-let [b (fold/sync-breaks k latest)] {:breaks b :latest latest})))))

(defn- relink-ops
  "The ops that move every edge of `k` whose relation is in `relations`
   {old new-or-:remove} to the new relation (its own properties kept), or
   remove it."
  [k relations]
  (mapcat (fn [{:keys [from to type] :as edge}]
            (when-let [n (get relations type)]
              (cond-> [[:edge-remove from type to]]
                (not= :remove n)
                (conj [:edge-set from n to (cond-> (select-keys edge [:justification :inferred?])
                                             (seq (:properties edge)) (assoc :properties (:properties edge)))]))))
          (:edges k)))

(defn migrate!
  "Unstick the open graph (2026-11-20): it refused its ontology's newest
   version because the version drops types or relations its data uses.
   `plan` = {:types {old new} :relations {old new-or-:remove}}. ONE change:
   the new copy, the nodes of each dropped type retyped, the links of each
   dropped relation retyped (their own properties kept) or removed — the
   guard judges it whole. nil on success, else the guard error."
  [plan]
  (let [k (kg)
        oid (get-in k [:ontology :graph])
        e (copy-event oid)
        relink (relink-ops k (:relations plan))]
    (if-not e
      {:error :no-whole-ontology}
      (let [gid @current]
        (after! (append! {:ev/type :change :ops (vec (concat (fold/rebind-ops k (first (:ops e)) (:types plan)) relink))})
                (fn [err] (when (nil? err) (swap! sync-refused dissoc gid)) err))))))

(defn rebind!
  "Move the open graph onto the model `oid` (2026-12-06): ONE change — `oid`'s
   copy as it stands, every node of a type in `mapping` {old new} retyped
   (`fold/rebind-ops`) — judged whole by the guard (a migration), undone like
   any edit; the registry follows (`apply-rows!`). A promise: nil once
   stored, else the refusal."
  [oid mapping]
  (if-let [e (copy-event oid)]
    (let [gid @current]
      (after! (append! {:ev/type :change :ops (fold/rebind-ops (kg) (first (:ops e)) mapping)})
              (fn [err] (when (nil? err) (swap! sync-refused dissoc gid)) err)))
    {:error :no-whole-ontology}))

(defn rebind-problems
  "What moving the open graph onto model `oid` with `mapping` would break:
   the guard's every problem (`fold/every-problem`), nothing written — nil
   when `oid` is not whole (or its rows have not come)."
  [oid mapping]
  (when-let [e (copy-event oid)]
    (let [k (kg)]
      (:problems (fold/every-problem (fold/map-reader k)
                                     {:ev/type :change :ev/actor (:id @author) :ops (fold/rebind-ops k (first (:ops e)) mapping)}
                                     [])))))

(defn rename-relation!
  "In the open ontology graph: relation `old` gets the id written `text`
   (2026-11-20). ONE change — every edge of it moved to the new id, its
   words kept — and the rename recorded in the graph property
   `:relation-renames`, so a graph using the ontology moves its own links
   when it takes the new copy (`sync-bound!`). nil when done or nothing to
   do, else the error."
  [old text]
  (let [k (kg)
        new (keyword (str/replace (str/lower-case (str/trim (str text))) #"\s+" "-"))
        taken (set (map :type (:edges k)))]
    (cond
      (or (str/blank? (str text)) (= new old)) nil
      (taken new) (reset! last-error {:error :relation-exists :detail (name new)})
      :else (append! {:ev/type :change
                      :ops (vec (concat
                                 (for [{:keys [from to type] :as e} (:edges k) :when (= old type)
                                       op [[:edge-remove from old to]
                                           [:edge-set from new to (dissoc e :from :to :type :changed-by :changed-at)]]]
                                   op)
                                 [[:graph-set {:relation-renames (assoc (get-in k [:graph :relation-renames]) old new)}]]))}))))

(defn whole-ontology?
  "Can a data graph take the ontology graph `oid` as it stands (a type, the
   one ordering relation, the whole-profile rules)?"
  [oid]
  (some? (copy-event oid)))

(defn graph-on-device? [id] (some #(= id (:id %)) @graphs))

(defn add-to-ontology!
  "Write ops into the ontology graph `oid` — another graph of this device —
   and copy it to every graph bound to it (slice 4: a missing type joins the
   ontology from a data graph's intake). nil on success, else the error."
  [oid ops]
  ;; a vector: callers build ops with concat, and the schema refuses a seq
  (after! (append-to-log! oid (stamp oid {:ev/type :change :ops (vec ops)}))
          ;; answered once the bound graphs hold the copy: what the caller writes
          ;; next may use what the ontology just gained (backend mode judges it there)
          (fn [err] (if err err (after-all! (sync-bound! oid) (constantly nil))))))

(defn bind!
  "Give graph `gid` the ontology graph `oid`: its copy goes into gid's log
   and the registry remembers the binding, so changes flow. nil on success,
   else the guard error (an incomplete ontology: `:no-whole-ontology`)."
  [gid oid]
  (if-let [e (copy-event oid)]
    (after! (append-to-log! gid (assoc e :ev/ns gid))
            (fn [err]
              (when (nil? err)
                (reset! graphs (mapv #(cond-> % (= gid (:id %)) (assoc :ontology oid)) @graphs))
                (persist-registry!))
              err))
    {:error :no-whole-ontology}))

(defonce ^:private copying (atom {}))   ; [graph ontology-version] → the copy's write, in flight

(defn sync-bound!
  "After a change in the ontology graph `oid`: every graph bound to it on
   this device takes the new copy — or refuses it when it would break data,
   and stays on its version (`sync-refused` says why). A bound graph this
   browser has not loaded yet has its seed fetched first (2026-12-03: the
   copy went to a graph with no seed, was refused «not loaded», and that
   banner followed every edit of the ontology). The answers of the copies'
   writes (a copy already on its way is not written twice)."
  [oid]
  (when-let [e (copy-event oid)]
    ;; the ontology graph folded once, not once per bound graph
    (let [renames (delay (get-in (kg-of oid) [:graph :relation-renames]))
          version (get-in e [:ops 0 1 :ontology-version])
          copy! (fn [id]
                  (let [k (or (kg-of id) {})]
                    (when (not= (get-in k [:ontology :version]) version)
                      (or (get @copying [id version])
                          ;; a RENAMED relation (2026-11-20): the graph's own links move to the new
                          ;; id in the same change that takes the copy — never a stuck graph
                          (let [renames @renames
                                now (set (map :id (get-in e [:ops 0 1 :ontology-copy :relations])))
                                follow (fn [r] (loop [r r seen #{}] (if-let [n (and (not (seen r)) (get renames r))] (recur n (conj seen r)) r)))
                                plan (into {} (for [{:keys [type]} (:edges k)
                                                    :let [n (follow type)]
                                                    :when (and (not= n type) (now n) (not (now type)))]
                                                [type n]))
                                e (update e :ops (fn [ops] (vec (concat ops (relink-ops k plan)))))
                                r (after! (append-to-log! id (assoc e :ev/ns id :ev/id (str (random-uuid))))
                                          (fn [err]
                                            (swap! copying dissoc [id version])
                                            (swap! sync-refused (if (and err (:error err)) #(assoc % id err) #(dissoc % id)))
                                            err))]
                            (when (p/promise? r) (swap! copying assoc [id version] r))
                          r)))))]
      ;; never a demo original: read-only, the server gives it its model's copy
      (vec (for [{:keys [id]} (filter #(and (= oid (:ontology %)) (not (demo-original? (:id %)))) @graphs)]
             (if (get @seeds id)
               (copy! id)
               (-> (p/let [_ (some-> @fetch-seed (apply [id]))] (copy! id))
                   (p/catch (fn [_] {:error :server-unreachable :detail 0})))))))))

(defn- vocabulary-ops
  "A vocabulary written as an ontology graph's nodes and edges — what an
   old graph's own ontology becomes when it moves over. A relation open at
   an end (any type) has no edge to draw and is left out."
  [p]
  (concat
   (for [t (:node-types p)]
     [:node-set (name (:id t)) (cond-> {:title (:label t)}
                                 (seq (:description t)) (assoc :definition (:description t))
                                 (:color t) (assoc :color (:color t))
                                 (:icon t) (assoc :icon (:icon t)))])
   (for [r (:relations p) :when (not= :grounded-in (:id r)) f (:from r) to (:to r)]
     [:edge-set (name f) (:id r) (name to)
      (select-keys r [:label :inverse :description :ordering? :acyclic? :symmetric?])])))

(defn new-ontology-graph!
  "Shelve what is open, start an ontology graph (optionally from a
   vocabulary) and open it. An ontology graph is an ordinary graph whose
   graph property says so. Its id, or nil when the open graph could not be
   shelved. `id`: the URN the «new graph» form asked for."
  [title & [p id]]
  (let [id (or id (new-graph-id))
        ev {:ev/type :change
            :ops (into [[:graph-set {:ontology fold/types-ontology :title title}]] (vocabulary-ops p))}]
    (seed-new! id)
    (when (and (shelve! @current @events)
               (open! id [] (conj @graphs {:id id :title title :ontology fold/types-ontology})))
      ;; its first event goes to the server like any edit
      (append! ev)
      id)))

(defn create-graph!
  "A new graph titled `title`, opened: on the Learning model (nil — named
   in its first event, the server fills in the copy), as an ontology graph
   (`fold/types-ontology`), or bound to an ontology graph of this device (its id). Its id, or nil (the open graph
   could not be shelved, or the binding was refused — then `last-error`).
   The Graphs view's form and the assistant's create-graph both make graphs
   here; `id` is the URN the form asked for (none: one is made)."
  [title ontology & [id]]
  (cond
    (or (nil? ontology) (and (= fold/learning-model-id ontology) (not (whole-ontology? ontology))))
    (new-graph! title {:id id :ontology fold/learning-model-id})
    (= fold/types-ontology ontology) (new-ontology-graph! title nil id)
    :else (when-let [gid (new-graph! title {:id id})]
            (after! (bind! gid ontology)
                    (fn [err] (if err (do (reset! last-error err) nil) gid))))))

(defn create-model-and-data!
  "«Свою онтологию» (2026-12-05): an ontology graph titled `model-title` and the
   data graph `title` (URN `id`) bound to it — named in its first event, its
   copy taken when the model gets its first type and every change after
   (`sync-bound!`, as for any graph bound here). The model is left open. Its
   id, or nil when a graph could not be shelved."
  [title model-title id]
  (when-let [oid (new-ontology-graph! model-title)]
    (when (new-graph! title {:id id :ontology oid})
      (when (switch-graph! oid) oid))))

(defn model-for!
  "«Свою онтологию» for the EMPTY graph `gid` that already exists (the
   assistant's triage card, 2026-12-05 — the «new graph» form's default):
   an ontology graph `model-title` made and opened, and gid named bound to
   it in its log, as `create-model-and-data!` names its data graph — the
   copy comes once the model has a type (`sync-bound!`). A promise of the
   model's id, or nil (a graph could not be shelved, or the naming was
   refused — then `last-error`)."
  [gid model-title]
  (when-let [oid (new-ontology-graph! model-title)]
    (after! (append-to-log! gid (stamp gid {:ev/type :change :ops [[:graph-set {:ontology oid}]]}))
            (fn [err]
              (if err
                (do (reset! last-error err) nil)
                (do (reset! graphs (mapv #(cond-> % (= gid (:id %)) (assoc :ontology oid)) @graphs))
                    (persist-registry!)
                    oid))))))

(defn- download! [text type fname]
  (let [a (js/document.createElement "a")]
    (set! (.-href a) (js/URL.createObjectURL (js/Blob. #js [text] #js {:type type})))
    (set! (.-download a) fname)
    (.click a)))

(defn kg-of
  "Graph `id` (the open one is `kg`): its seed — nil while it has not come
   (it is asked for)."
  [id]
  (cond (= id @current) (kg)
        (get @seeds id) (:kg (get @seeds id))
        :else (do (some-> @fetch-seed (apply [id])) nil)))

(defn- reverse-of!
  "Append the change that reverses the event `id` of the open graph; the id
   of that new change, or nil (nothing to reverse, or the guard said no)."
  [id]
  ;; the edit and the graph just before it, from this session's stored edits
  ;; (apply-rows!) — the reversal goes to the server like any edit
  (when-let [[e g] (some (fn [[e g]] (when (= id (:ev/id e)) [e g])) (when (= (:graph @befores) @current) (:by @befores)))]
    (when-let [ops (fold/undo-ops g e)]
      (let [uid (str (random-uuid))]
        (reset! replaying? true)
        (after! (try (append! {:ev/id uid :ev/type :change :ops ops}) (finally (reset! replaying? false)))
                (fn [err] (when (nil? err) uid)))))))

(defn can-undo? [] (seq (get @undo-stack @current)))
(defn can-redo? [] (seq (get @redo-stack @current)))

(defn undo!
  "Reverse this session's last edit of the open graph. true when done."
  []
  (when-let [id (peek (get @undo-stack @current))]
    (let [gid @current]
      (after! (reverse-of! id)
              (fn [uid]
                (when uid
                  ;; the reversal's own confirmation put it on the undo stack
                  ;; (it is an edit) — it belongs on redo instead
                  (swap! undo-stack update gid (fn [st] (vec (remove #{id uid} st))))
                  (swap! redo-stack update gid (fnil conj []) uid)
                  true))))))

(defn redo!
  "Reverse the last undo. true when done."
  []
  (when-let [uid (peek (get @redo-stack @current))]
    (let [gid @current]
      (after! (reverse-of! uid)
              (fn [rid]
                (when rid
                  (swap! redo-stack update gid pop)
                  (swap! undo-stack update gid (fn [st] (conj (vec (remove #{rid} st)) rid)))
                  true))))))

(defn export-edn!
  "Download a graph's log as log.edn (the open one by default) — the author
   drops it into kg/{ns}/ in git."
  ([] (export-edn! @current))
  ;; the server holds the log — fetched for the download
  ([id] (-> (@fetch-log id)
            (.then #(download! (with-out-str (doseq [e %] (prn e))) "application/edn" "log.edn"))
            (.catch #(reset! last-error {:error :server-unreachable :detail 0})))))

(defn export-md!
  "Download a graph as ONE markdown file for a coding agent
   (wiki/Profiles.md): typed relations in both directions, sources, stale
   flags. Dropped into a repo's docs/ and pointed at from CLAUDE.md."
  ([] (export-md! @current))
  ([id] (download! (export/markdown (kg-of id) (graph-title id)) "text/markdown" "graph.md")))

(defn export-ttl!
  "Download a graph as RDF (Turtle) for an organisation's own graph tools
   (loretile.rdf). The graph's IRI is a URN of its id: nothing pretends to
   be hosted anywhere."
  ([] (export-ttl! @current))
  ([id] (let [k (kg-of id)]
          (download! (rdf/turtle k {:title (graph-title id)
                                    :base (str "urn:loretile:" (js/encodeURIComponent id) "/")
                                    :lang (or (fold/content-locale k) (name @i18n/locale))})
                     "text/turtle" "graph.ttl"))))

;; --- managing graphs (the Graphs and Ontologies views) -----------------------

(defn ontology-users
  "The graphs on this device bound to the ontology graph `oid`."
  [oid]
  (filter #(= oid (:ontology %)) @graphs))

(defn import-as-new-graph!
  "A log file becomes a graph of its own (the Graphs view; importing used to
   REPLACE the open graph). The registry learns its ontology from its log. The file is checked BEFORE a graph is made: a refused log leaves
   the open graph open and nothing behind. Its id, or nil."
  [title text]
  (if-let [err (:error (read-log text))]
    (do (reset! last-error err) nil)
    (when-let [id (new-graph! title)]
      (after! (import-edn! text)
              (fn [ok]
                (when ok
                  (when-let [o (get-in (kg) [:graph :ontology])]
                    (reset! graphs (mapv #(cond-> % (= id (:id %)) (assoc :ontology o)) @graphs))
                    (persist-registry!))
                  id))))))

(defn delete-graph!
  "Remove a graph from this device — after the server deleted it
   (sync/delete-graph!): its queue and its registry row. Refused
   for an ontology graph a graph here still uses (Denis 2026-11-19 — its
   delete is absent then). The open graph is left first — for another data
   graph, else none is open — and a failed switch aborts. true when gone."
  [id]
  (cond
    (seq (ontology-users id)) (do (reset! last-error {:error :ontology-in-use :detail id}) false)
    (and (= id @current)
         (not (if-let [other (first (remove #(= id (:id %)) @graphs))]
                (switch-graph! (:id other))
                ;; the last one: no graph open (the Graphs view), none made
                (open! nil [] @graphs))))
    false
    :else
    (do (swap! sync-refused dissoc id)
        (boolean (forget-graph! id)))))

(defn- read-log
  "log.edn text → {:events evs} or {:error e}. A log from another device is
   untrusted (security review 2026-10-03): every event must pass the
   schema AND the guard, replayed in order onto `base` (default: an empty
   graph) as if appended — the schema alone let a crafted file declare
   `implements` as a relation, a cycle or a dangling edge (review
   2026-10-16 A3). `skip` = ids already in the graph, not replayed."
  [text & [base skip]]
  (try
    (let [evs (vec (reader/read-string (str "[" text "]")))]
      (if-let [bad (first (remove schema/valid? evs))]
        {:error {:error :bad-import :detail {:event (:ev/id bad) :why (schema/explain bad)}}}
        (let [fresh (vec (remove #(contains? (or skip #{}) (:ev/id %)) evs))
              r (fold/replay (or base fold/empty-kg) fresh)]
          (if-let [err (:error r)]
            {:error {:error :bad-import :detail {:event (:ev/id (:bad r)) :refused err}}}
            {:events fresh}))))
    (catch :default e {:error {:error :bad-edn :detail (str e)}})))

(defn import-edn!
  "The log in `text` into the open graph — `append?` skips events it already
   holds by :ev/id. The events go to the server like edits: a promise, true
   once all are stored; false at once when the file is refused."
  ([text] (import-edn! text false))
  ([text append?]
   (let [{evs :events err :error} (if append?
                                     (read-log text (kg) (set (map :ev/id @events)))
                                     (read-log text))]
     (if err
       (do (reset! last-error err) false)
       (p/then (p/all (mapv #(remote-append! @current %) evs)) #(every? nil? %))))))
