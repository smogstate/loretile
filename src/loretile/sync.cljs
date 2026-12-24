(ns loretile.sync
  "Graphs kept by the server, SERVER-FIRST (wiki/Graph-Store.md): the app has
   no other persistence (2026-11-28: no browser-only mode). Every edit goes to
   the server at once; here it is provisional until the server confirms it.
   The server's guard judges it on the graph as it stands there — a refusal
   takes the edit back at once and the banner says why; a server out of
   reach, or silent for `answer-ms` (frozen), takes back every provisional
   edit (no offline) — and a request it reads after that is refused there
   (`:deadline`), so nothing taken back lands later. Others' edits are
   pulled and laid BEFORE the provisional ones; nothing is rebased, nothing
   waits for a person.

   Per graph, in localStorage `loretile-sync`: {gid {:seq n :confirmed k}} —
   the server's batch seq, and how many events of the local log the server
   holds (a prefix). A provisional edit never survives a reload: at boot a
   log longer than its confirmed prefix is cut back. A graph with no entry
   has never synced: its whole log goes up with its first push — and stays
   on the device when that push fails (it is local work, not a provisional
   edit: taking it back emptied a demo or an imported graph on a blip)."
  (:require [cljs.reader :as reader]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.i18n :as i18n]
            [loretile.schema :as schema]
            [loretile.store :as store]
            [loretile.sync-merge :as m]
            [promesa.core :as p]
            [reagent.core :as r]))

(def ^:private state-key "loretile-sync")

(defn- read-ls [k d]
  (try (or (some-> (js/localStorage.getItem k) reader/read-string) d) (catch :default _ d)))

(defonce sync-state (r/atom (read-ls state-key {})))
(defonce status (r/atom {}))   ; gid -> :syncing | :ok | :offline — a view, never saved
(defonce ^:private busy (atom #{}))
(defonce ^:private again (atom #{}))   ; graphs edited while a cycle ran: one more cycle
;; what OTHERS did, from the last sync that brought anything (phase C):
;; {:key :items [{:kind :n}]} — vintry's peer pills, gone after 8 s
(defonce activity (r/atom nil))

(defonce ^{:doc "Bumped when others' edits were laid into the open graph: what keys
  the node popup — its fields are semi-controlled (they keep what is in their
  DOM), so a remount shows the new values."}
  remote-rev (r/atom 0))
(defonce ^{:doc "Others changed the open graph while a field of the popup was being
  typed in: not remounted under the person's hands — a note offers «Обновить»
  (`take-remote!`)."}
  remote-note (r/atom false))

(defn- typing?
  "Is a field of the node popup focused (an edit in progress)?"
  []
  (let [^js a js/document.activeElement]
    (boolean (and a (.closest a ".gpopup") (or (#{"INPUT" "TEXTAREA" "SELECT"} (.-tagName a)) (.-isContentEditable a))))))

(defn take-remote!
  "Show others' edits in the popup now (its «Обновить»): remounted, what was
   being typed there let go."
  []
  (reset! remote-note false)
  (swap! remote-rev inc))

(defn- show-activity!
  "Others' events `remote` arrived on graph `kg` (as it stood before them)."
  [kg remote]
  (if (typing?) (reset! remote-note true) (take-remote!))
  (let [items (m/summary kg remote)
        k (random-uuid)]
    (when (seq items)
      (reset! activity {:key k :items (vec (take 5 items))})
      (js/setTimeout #(when (= k (:key @activity)) (reset! activity nil)) 8000))))

(defn- save! [] (store/write! state-key (pr-str @sync-state)))

(defn- entry
  "A graph's sync state: the server's batch seq it stands at, how many events
   the server holds."
  [gid]
  (get @sync-state gid {:seq 0 :confirmed 0}))

;; --- talking to the server ---------------------------------------------------

(defn- server-reason
  "A failed answer's text in words: its JSON `error` and `problems`, else the
   text itself (short), else nil."
  [t]
  (let [t (str/trim (str t))
        d (try (js->clj (js/JSON.parse t)) (catch :default _ nil))]
    (cond
      ;; problems as «where: what» (malli's humanized shape: nested maps and vectors, nil for fine positions)
      (map? d) (let [leaves (fn leaves [k x]
                              (cond (string? x) [(if k (str k ": " x) x)]
                                    (map? x) (mapcat (fn [[k2 v]] (leaves k2 v)) x)
                                    (sequential? x) (mapcat #(leaves k %) (remove nil? x))))
                     ps (distinct (leaves nil (get d "problems")))]
                 (str (get d "error") (when (seq ps) (str ": " (str/join "; " (take 3 ps))))))
      (seq t) (subs t 0 (min 300 (count t))))))

(defonce ^:private clock-skew (atom 0))   ; the server's clock minus this one's, ms (its answers' Date header)

(defn- note-clock!
  "The server's clock, read off answer `r` to a request sent at `t0`."
  [^js r t0]
  (let [d (js/Date.parse (.get (.-headers r) "date"))]
    (when-not (js/isNaN d) (reset! clock-skew (- d (/ (+ t0 (js/Date.now)) 2))))))

(defn graph-op
  "POST api/graph/<op> with `body` — EDN naming the graph ({:graph urn …}):
   no id is ever in a URL. A promise of the answer's text; a 422 (the
   server's guard refused) rejects with the reason read, any other failure
   with its status. `timeout` (ms): no answer by then rejects."
  [op body & [{:keys [timeout]}]]
  (-> (p/let [t0 (js/Date.now)
              ^js r (js/fetch (str "api/graph/" op) (cond-> {:method "POST" :headers {"content-type" "application/edn"} :body (pr-str body)}
                                                      timeout (assoc :signal (js/AbortSignal.timeout timeout))
                                                      true clj->js))]
        (note-clock! r t0)
        r)
      (p/then (fn [^js r] (cond (.-ok r) (.text r)
                                (= 422 (.-status r)) (p/then (.text r) #(p/rejected (ex-info "refused" {:status 422 :body (reader/read-string %)})))
                                ;; the server's own words (its JSON {error, problems} or text), never a bare «HTTP 400»
                                :else (p/then (.text r)
                                              (fn [t] (p/rejected (ex-info (or (server-reason t) (str "HTTP " (.-status r))) {:status (.-status r) :text t})))))))))

(defn- graph-edn [op body & [opts]] (p/then (graph-op op body opts) reader/read-string))

(defn- answer-ms
  "How long a sync request waits for the server (sending `n` events): no
   answer by then takes the edits back (`sync!`), as a refusal does."
  [n]
  (+ 12000 (* 5 n)))

(defn server-graphs
  "Promise of every graph the server keeps: [{:id :title :ontology …}]."
  []
  (-> (js/fetch "api/graphs")
      (p/then (fn [^js r] (if (.-ok r) (.text r) (p/rejected (ex-info (str "HTTP " (.-status r)) {:status (.-status r)})))))
      (p/then reader/read-string)))

(defonce ^{:doc "The server's graphs as last listed ([{:id :title :archived …}]),
  :error when it did not answer, nil before the first answer. The truth for
  titles, archived and which demos exist."}
  listed (r/atom nil))

(defn- prune!
  "Forget this device's graphs the server does not hold — its database was
   replaced, or the graph deleted elsewhere: listed here, they opened empty
   (2026-12-01: demos seen but not opening on a site whose database never
   had them). Only graphs known to have been the server's — a demo, one
   opened from the server or made by the «new graph» form (`:server?`) — not
   a first visit's graph, kept here until its first edit; and only those
   whose queue was empty when the list was asked (`idle`) and still is: a
   graph stored meanwhile is kept, an edit waiting is never dropped."
  [srv idle]
  (let [ids (set (map :id srv))]
    (doseq [{:keys [id server?]} @store/graphs
            :when (and (or server? (schema/shipped? id))
                       (idle id) (not (ids id)) (empty? (store/graph-events id)))]
      (store/delete-graph! id))))

(defn- online!
  "The server answered: a «no connection» banner goes (what it held back
   stays held — `store/retry!` is asked for, never automatic)."
  []
  (when (#{:server-unreachable :signed-out} (:error @store/last-error)) (reset! store/last-error nil)))

(defonce ^:private probing (atom false))

(defn- probe-sign-in!
  "Requests fail: is the server out of reach, or does a sign-in in front of it
   answer instead (2026-12-16: a site behind a company SSO proxy showed «No
   connection» every morning — the proxy's session had ended overnight and it
   redirected every request to its login page, which the browser refuses
   inside the page; a reload fixed it)? One ask of api/health that does not
   follow redirects: a redirect or 401/403/407 → the banner says the sign-in
   ended and offers Reload; a network failure → «No connection» stays."
  []
  (when-not @probing
    (reset! probing true)
    (-> (js/fetch "api/health" #js {:redirect "manual" :cache "no-store"})
        (.then (fn [^js r]
                 (when (and (or (= "opaqueredirect" (.-type r)) (#{401 403 407} (.-status r)))
                            (= :server-unreachable (:error @store/last-error)))
                   (reset! store/last-error {:error :signed-out}))))
        (.catch (fn [_] nil))
        (.finally #(reset! probing false)))))

(defn refresh-list!
  "List the server's graphs again — and forget those this device lists that
   the server no longer holds (`prune!`). A promise, settled either way."
  []
  (let [idle (set (for [{:keys [id]} @store/graphs :when (empty? (store/graph-events id))] id))]
    (-> (server-graphs)
        (p/then #(do (reset! listed (vec %))
                     ;; signed in: the person's role on each (store/read-only?, may-delete?)
                     (reset! store/roles (into {} (keep (fn [g] (when (:role g) [(:id g) (:role g)]))) %))
                     (prune! % idle) (online!)))
        ;; no connection: the list as last loaded stays, marked stale (2026-12-05:
        ;; it shrank to the graphs opened here, as if the others were gone)
        (p/catch (fn [_]
                   (swap! listed #(if (sequential? %) (vary-meta % assoc :stale true) :error))
                   (reset! store/last-error {:error :server-unreachable}))))))

(defn- gone!
  "Graph `gid` cannot be written: deleted on the server (`kind`
   :graph-deleted), or a graph made here whose URN another graph took first
   (:graph-id-taken). Its queued edits answer so, it leaves this device, the
   banner names it."
  ([gid] (gone! gid :graph-deleted))
  ([gid kind]
   (let [detail (if (= kind :graph-id-taken) gid (store/graph-title gid))]
     (store/dropped! gid (map :ev/id (store/graph-events gid)) {:error kind :detail detail})
     (store/delete-graph! gid)
     (reset! store/last-error {:error kind :detail detail})
     (refresh-list!))))

(defn search
  "The server's search over graph `gid` in `mode` (:hybrid by default,
   :semantic, :verbatim — the server's projection/search): [{:id :class :title :short
   :parent :score}] best first. `kinds` (type names): only nodes of those
   types, by words (a form's picker)."
  [gid text limit & [mode kinds]]
  (-> (graph-op "search" (cond-> {:graph gid :q text :limit limit :mode (name (or mode :hybrid))} (seq kinds) (assoc :kinds (vec kinds))))
      (p/then (fn [text] (vec (for [[id class title short parent score] (js->clj (js/JSON.parse text))]
                                {:id id :class class :title title :short short :parent parent :score score}))))))

;; This browser keeps no log (wiki/Graph-Store.md § Backend mode). A graph is a
;; SEED — the server's rows at its head — and a suffix of the events since
;; (loretile.store). The seed comes with its batch seq, so the sync entry
;; stands exactly where it stands.

(defonce ^:private seeding (atom {}))   ; gid → the seed's fetch in flight

(defn- fetch-seed!
  "Graph `gid`'s seed — the server's rows: all of them up to 2 000 topics,
   else the window around `centre` (wiki/Big-Graphs.md slice 3) — and its
   sync entry at exactly that head. A promise of the window it seeded; one
   fetch per graph at a time (a call while one is on its way gets THAT one's
   promise, whatever its centre)."
  [gid & [centre]]
  (or (get @seeding gid)
      (let [pr (-> (p/let [rows (-> (graph-op "window" (cond-> {:graph gid} centre (assoc :centre centre)))
                                    ;; signed in, a graph the server never held — or one this person has
                                    ;; no role on — answers 404 (loretile.server.access): an empty graph,
                                    ;; as the server's answer without sign-in; the next list forgets it here
                                    (p/catch (fn [e] (if (= 404 (:status (ex-data e)))
                                                       "{\"seq\":0,\"head\":0,\"nodes\":[],\"edges\":[],\"discarded\":[]}"
                                                       (p/rejected e)))))
                           ^js d (js/JSON.parse rows)
                           ;; hidden: {topic id → links left out}, its keys stay ids
                           w (when-let [^js jw (.-window d)]
                               (assoc (js->clj jw :keywordize-keys true) :hidden (js->clj (.-hidden jw))))]
                     (if (store/seed! gid (gs/kg-from-dump rows) (.-head d) (.-lastId d) w)
                       (do (swap! sync-state assoc gid {:seq (.-seq d) :confirmed (.-head d)})
                           (save!)
                           ;; the window this answer seeded (recentre! reads its centre)
                           (or w {}))
                       ;; answered older than the graph here (an edit landed meanwhile): again
                       ::again))
                   (p/finally #(swap! seeding dissoc gid))
                   (p/then (fn [r] (if (= ::again r) (fetch-seed! gid centre) r))))]
        (swap! seeding assoc gid pr)
        pr)))

(defonce ^:private reports (r/atom {}))   ; gid → {:head :report :failed-head :failed-at}
(defonce ^:private reporting (atom #{}))

(defn report
  "The ontology page's whole-graph sections of a graph held as a window —
   competency questions and pitfalls counted by the server over the whole
   graph (`POST /api/graph/report`, wiki/Big-Graphs.md slice 4). Asks for the
   head the browser stands at and answers the last report that came (an
   older head's while the newer one is asked for); nil until one came. A
   failed ask is not repeated for the same head for 5 s."
  [gid]
  (let [head (store/seed-head gid)
        {:keys [failed-head failed-at] :as s} (get @reports gid)]
    (when (and (not= head (:head s))
               (not (contains? @reporting gid))
               (not (and (= head failed-head) (< (- (js/Date.now) failed-at) 5000))))
      (swap! reporting conj gid)
      (-> (graph-edn "report" {:graph gid})
          (p/then #(swap! reports update gid assoc :head head :report % :failed-head nil))
          (p/catch #(swap! reports update gid assoc :failed-head head :failed-at (js/Date.now)))
          (p/finally #(swap! reporting disj gid))))
    (:report s)))

(defonce ^:private addon-asks (r/atom {}))   ; gid → {:head :problems :asking? :failed-at}
(defonce ^:private addons?
  ;; the server names add-ons (its loretile-backend meta): only then is it asked
  (boolean (and (exists? js/document) (some-> (js/document.querySelector "meta[name=loretile-backend]") (.getAttribute "content") reader/read-string :addons?))))

(defn addon-problems
  "What the server's add-ons say of graph `gid` (wiki/Flow.md § 14, E13 —
   `POST /api/graph/addon-problems`, in the reader's language):
   [{:addon :node? :text :severity}], asked once per head and language the
   browser stands at; the last answer meanwhile, [] before any. A failed ask
   waits 30 s; no add-on configured: never asked, []."
  [gid]
  (let [head [(store/seed-head gid) @i18n/locale]
        {:keys [asking? failed-at] :as s} (get @addon-asks gid)]
    (when (and addons? gid (not= head (:head s)) (not asking?) (not (and failed-at (< (- (js/Date.now) failed-at) 30000))))
      (swap! addon-asks assoc-in [gid :asking?] true)
      (-> (graph-op "addon-problems" {:graph gid :locale (name @i18n/locale)})
          (p/then #(swap! addon-asks update gid assoc :head head :asking? false :failed-at nil
                          :problems (vec (get (js->clj (js/JSON.parse %) :keywordize-keys true) :problems))))
          (p/catch #(swap! addon-asks update gid assoc :asking? false :failed-at (js/Date.now)))))
    (or (:problems s) [])))

(defonce ^:private action-asks (r/atom {}))   ; [gid node] → {:head :actions :asking?}

(defn wizard-hidden
  "Which of type `kind`'s wizard pages on graph `gid` the form's `values`
   {:title :definition :props} do not ask — the server runs each show-if
   through the one query backend (`POST /api/graph/wizard`,
   scenes/wizard-hidden). A promise of a set of page names."
  [gid kind values]
  (p/then (graph-edn "wizard" {:graph gid :type kind :values values} {:timeout 8000}) #(set (:hidden %))))

(defn addon-actions
  "The add-ons' actions on node `node` of graph `gid` that apply for this
   person (wiki/Flow.md § 14, E2 — `POST /api/graph/addon-actions`):
   [{:addon :id :label :url :form? :fields?}], asked once per head; [] before
   the answer, after a failure and with no add-on configured. An answer
   with `:again-ms` (an add-on that did not answer for its declarations —
   still starting) is asked again then. ponytail: a release published (no
   new head) shows on the next change or reload."
  [gid node]
  (let [head (store/seed-head gid)
        k [gid node]
        s (get @action-asks k)]
    (when (and addons? gid node (not= head (:head s)) (not (:asking? s)))
      (swap! action-asks assoc-in [k :asking?] true)
      (-> (graph-edn "addon-actions" {:graph gid :node node :locale (name @i18n/locale)})
          (p/then (fn [{:keys [actions again-ms]}]
                    (swap! action-asks update k assoc :head head :asking? false :actions (vec actions))
                    (when (pos-int? again-ms) (js/setTimeout #(swap! action-asks update k dissoc :head) again-ms))))
          (p/catch #(swap! action-asks update k assoc :head head :asking? false))))
    (or (:actions s) [])))

(defonce ^:private personal-values (r/atom {}))   ; reference id → value, ::erased, or ::asking

(defn personal
  "The value vault reference `v` ({\"vault\" id}) of node `node` in graph
   `gid` stands for (E14 — `POST /api/graph/vault {op read}`): the value, or
   nil while it is asked for; `::erased` when the vault holds it no more, may
   not show it, or did not answer."
  [gid node v]
  (let [rid (get v "vault") got (get @personal-values rid)]
    (when (and rid (nil? got) gid node)
      (swap! personal-values assoc rid ::asking)
      (-> (graph-op "vault" {:graph gid :op "read" :node node :refs [rid]})
          (p/then (fn [t] (let [vs (get (js->clj (js/JSON.parse t)) "values")]
                            (swap! personal-values assoc rid (if (contains? vs rid) (get vs rid) ::erased)))))
          (p/catch #(swap! personal-values assoc rid ::erased))))
    (when-not (= ::asking got) got)))

(defonce ^:private person-names (r/atom {}))   ; [gid node] → {id name}, or ::asking

(defn person-name
  "The name of the signed-in person `id` («u-…») node `node` of graph `gid`
   names in a field (an engine's «who started the case») — the server reads
   it off the node (`POST /api/graph/conversations {op people node}`); the
   id itself until it answers, or when it knows no name."
  [gid node id]
  (let [k [gid node] got (get @person-names k)]
    (when (and (nil? got) gid node)
      (swap! person-names assoc k ::asking)
      (-> (graph-op "conversations" {:graph gid :op "people" :node node})
          (p/then (fn [t] (swap! person-names assoc k (into {} (for [{:strs [id name]} (js->clj (js/JSON.parse t))] [id name])))))
          (p/catch #(swap! person-names assoc k {}))))
    (or (when (map? got) (get got id)) id)))

(defn report-failed?
  "Did the ask for graph `gid`'s report (`report`) at the head here fail?"
  [gid]
  (let [h (get-in @reports [gid :failed-head])]
    (and (some? h) (= h (store/seed-head gid)))))

(defonce ^:private unknown (atom {}))    ; gid → ids the server answered no window for (no such topic)
(defonce ^:private wanted (atom #{}))    ; [gid id] a window is asked for

(defn unknown?
  "Did the server answer that topic `id` of the open graph does not exist (a
   window asked around it came back centred elsewhere)?"
  [id]
  (contains? (get @unknown @store/current) id))

(defn recentre!
  "A big graph's window follows the author (wiki/Big-Graphs.md slice 3): when
   topic `id` is not in the inner part of the window the open graph holds
   (the nearest quarter of the topics walked — the map shows 1–2 links out),
   the window around it is asked for — once at a time per graph (a request
   while another is on its way waits for it), never twice for the same id
   at once, and never again for an id the server has no topic for. A hub
   whose links the window capped (`:hidden`) gets its own window wherever it
   is. Nothing for a graph held whole. Called from renders: cheap when there
   is nothing to do."
  [id]
  (let [gid @store/current
        {:keys [whole centre ids hidden]} (store/window-of gid)]
    (when (and (false? whole) id (not= id centre) (not (unknown? id)) (not (contains? @wanted [gid id]))
               (or (contains? hidden id) (not (contains? (set (take (quot (count ids) 4) ids)) id))))
      (swap! wanted conj [gid id])
      ;; wait until no fetch is on its way, then ask FOR this id: a fetch in
      ;; flight is another centre's, and its answer says nothing about this id
      (letfn [(ask [& _] (if-let [busy (get @seeding gid)] (p/then busy ask) (fetch-seed! gid id)))]
        (-> (ask)
            ;; «no such topic» only from the window asked for it, centred elsewhere
            (p/then (fn [w] (when (and (not= id (:centre w)) (not (contains? (:concepts (store/kg-of gid)) id)))
                              (swap! unknown update gid (fnil conj #{}) id))))
            (p/finally #(swap! wanted disj [gid id])))))))

(defn expand!
  "Hub `id` of the open graph, held as a window that capped its links
   (`:hidden`): its neighbours, `n` past those held (`POST /api/graph/expand`,
   a scene's step — the topics and the links among them), added to what this
   browser holds (store/add-part!) — the window stays where it is. A promise."
  [id n]
  (let [gid @store/current
        held (count (fold/edges-at (store/kg-of gid) id))]
    (p/let [text (graph-op "expand" {:graph gid :id id :limit (min 2000 (+ held n))})]
      (store/add-part! gid (gs/kg-from-dump text) id))))

(defn- fetch-log!
  "Graph `gid`'s whole log: the server's, then this browser's unconfirmed events."
  [gid]
  (p/let [{evs :events} (graph-edn "events" {:graph gid :after 0})]
    (let [have (set (map :ev/id evs))]
      (into (vec evs) (remove #(have (:ev/id %)) (store/graph-events gid))))))

;; a graph folded from a FILTERED log, by the server (…/view): what a learner
;; pinned at a publication sees, the changes since — keyed by the graph's
;; newest event, so an edit or a republish asks again
(defonce ^:private view-cache (r/atom {}))   ; [gid params last-id] → {:kg :cut :newest :changes}
(defonce ^:private view-asked (atom #{}))

(defn view!
  "Promise of the server's fold of graph `gid`'s log filtered by `params`
   ({:course :pin} or {:valid :recorded}): {:kg :cut :newest :changes}."
  [gid params]
  (p/let [text (graph-op "view" (assoc params :graph gid))
          ^js d (js/JSON.parse text)]
    {:kg (gs/kg-from-dump text) :cut (.-cut d) :newest (.-newest d) :changes (.-changes d)}))

(defn view
  "`view!`, cached: the answer, or nil while it is on its way (asked for once)."
  [gid params]
  (let [k [gid params (store/last-id-of gid)]]
    (or (get @view-cache k)
        (do (when-not (@view-asked k)
              (swap! view-asked conj k)
              (-> (view! gid params)
                  (p/then #(swap! view-cache assoc k %))
                  (p/catch (fn [e] (swap! view-asked disj k) (js/console.warn "loretile: a view failed:" (ex-message e))))))
            nil))))

;; --- galaxies (wiki/Big-Graphs.md § Galaxies): the whole picture of a big
;; graph, asked only when the map goes up to a galaxy or the universe — the
;; first ask on a big graph makes the server find them (seconds). Kept per
;; head: an answer at an older head is dropped when a newer one comes.
;; Answers stay JSON-shaped (string keys): topic ids are keys inside them.

(defonce ^:private galaxy-answers (r/atom {}))   ; [what gid head arg] → answer | {::error msg ::at ms}
(defonce ^:private galaxy-asked (atom #{}))

(defn- galaxy-ask
  "The answer kept under `k` = [what gid head arg]; asks `op` with `body`
   once when there is none (an error is asked again after 5 s), `keep`
   turning the parsed answer into {key value} to keep. nil while asked,
   {:error msg} when it failed. `peek?`: never asks."
  [k op body keep & [peek?]]
  (let [[_ gid head] k
        v (get @galaxy-answers k)]
    (when (and (not peek?) (not (@galaxy-asked k))
               (or (nil? v) (and (::error v) (> (- (js/Date.now) (::at v)) 5000))))
      (swap! galaxy-asked conj k)
      (-> (graph-op op body)
          ;; an answer for a head the graph has left is not kept
          (p/then (fn [text] (when (= head (store/seed-head gid))
                               (let [kept (keep (js->clj (js/JSON.parse text)))]
                                 (swap! galaxy-answers #(into (into {} (remove (fn [[[_ g h]]] (and (= g gid) (not= h head)))) %) kept))))))
          (p/catch #(swap! galaxy-answers assoc k {::error (ex-message %) ::at (js/Date.now)}))
          (p/finally #(swap! galaxy-asked disj k))))
    (if (::error v) {:error (::error v)} v)))

(defn galaxies
  "Graph `gid`'s galaxies, and the one `topic` is in: {\"galaxies\" [{\"id\"
   \"name\" \"size\" \"hubs\" \"kinds\"} …] \"bridges\" [[a b n] …] \"unlinked\"
   \"other\" \"here\"} (no \"here\" while the topic's is asked) — nil while
   asked, {:error msg} when it failed. The
   galaxies are kept once per head, `here` per topic. `peek?`: only what is
   here already, never asked (the breadcrumb names a galaxy it knows)."
  [gid topic & [peek?]]
  (let [head (store/seed-head gid)
        uk [:universe gid head nil] hk [:here gid head topic]
        u (galaxy-ask uk "galaxies" {:graph gid :topic topic}
                      #(hash-map uk (dissoc % "here") hk (get % "here"))
                      peek?)]
    (cond
      (or (nil? u) (:error u)) u
      ;; the galaxies are here but not this topic's: ask for it
      (not (contains? @galaxy-answers hk)) (let [h (galaxy-ask hk "galaxies" {:graph gid :topic topic} #(hash-map hk (get % "here")) peek?)]
                                             (if (:error h) h u))
      :else (assoc u "here" (let [h (get @galaxy-answers hk)] (when (string? h) h))))))

(defn here!
  "Topic `topic` is known to be in galaxy `galaxy` (a star opened from it):
   `galaxies` answers so without asking."
  [gid topic galaxy]
  (swap! galaxy-answers assoc [:here gid (store/seed-head gid) topic] galaxy))

(defn galaxy
  "One galaxy up close — the one topic `hub` is in now (a galaxy's id is its
   top hub's): {\"id\" \"name\" \"size\" \"hubs\" [[id title degree {galaxy n}] …50]
   \"links\" [[a b n] …] \"bridges\" {galaxy n} \"border\" … \"members\" …} with
   `limit` members (1 by default: the picture needs only the hubs; a view of
   the galaxy with its border asks for them). nil while asked, {:error msg}."
  [gid hub & [limit]]
  (let [k [:galaxy gid (store/seed-head gid) [hub (or limit 1)]]]
    (galaxy-ask k "galaxy" {:graph gid :hub hub :limit (or limit 1)} #(hash-map k %))))

;; --- changesets (wiki/Changesets.md): text that changes a graph, held by the server

(defn changesets
  "Promise of graph `gid`'s pending changesets: [{:id :title :source}]."
  [gid]
  (graph-edn "changesets" {:graph gid}))

(defn changeset
  "Promise of one changeset: {:id :graph :title :source :text}."
  [id]
  (-> (js/fetch "api/changeset" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str {:id id})})
      (p/then (fn [^js r] (if (.-ok r) (.text r) (p/rejected (ex-info (str "HTTP " (.-status r)) {:status (.-status r)})))))
      (p/then reader/read-string)))

(defn delete-graph!
  "Graph `id` gone for good: deleted on the server, then here. Refused (the
   banner says why) while another graph uses it as its ontology. A promise
   of true when gone."
  [id]
  (if (seq (store/ontology-users id))
    (do (reset! store/last-error {:error :ontology-in-use :detail id}) (p/resolved false))
  (-> (js/fetch "api/graph/delete" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str {:graph id})})
      (p/then (fn [^js r]
                (cond
                  ;; 404: the server never had it (a graph whose first edit never
                  ;; reached it) — gone from here too
                  (or (.-ok r) (= 404 (.-status r))) (store/delete-graph! id)
                  (= 409 (.-status r)) (do (reset! store/last-error {:error :ontology-in-use :detail id}) false)
                  :else (do (reset! store/last-error {:error :server-unreachable :detail (.-status r)}) false))))
      (p/catch (fn [_] (reset! store/last-error {:error :server-unreachable :detail 0}) false)))))

(defn open-server-graph!
  "Bring a server graph onto this device and open it: its seed (the
   server's rows) — no log is fetched or kept here. Promise of the id."
  [{:keys [id] :as meta}]
  (-> (p/let [_ (fetch-seed! id)]
        (when (store/add-server-graph! meta []) id))
      (p/catch (fn [e]
                 (if (= 410 (:status (ex-data e)))
                   (do (reset! store/last-error {:error :graph-deleted :detail (or (:title meta) id)}) (refresh-list!))
                   (reset! store/last-error {:error :server-unreachable :detail 0}))
                 nil))))

;; --- a demo opens as its ORIGINAL, read-only (2026-12-09: opening one made a
;; copy per browser, «моя копия», in everyone's list — «I did not create
;; copies»). The originals are read-only on the server (graphs/demo?). To
;; change one, the person DUPLICATES it: an ordinary new graph, a new id and a
;; name of their own — nothing marks it a copy («a different id, a different
;; name, done»).

(defn open-demo!
  "Open demo `demo`'s shared ORIGINAL, read-only — never a copy behind the
   person's back: brought here first when it is not (`meta`: its row of the
   server's list, a title). A promise of its id; nil when it could not be
   opened (the banner says why)."
  [demo meta]
  (cond (= demo @store/current) (p/resolved demo)
        (store/graph-on-device? demo) (p/resolved (when (store/switch-graph! demo) demo))
        :else (open-server-graph! (assoc meta :id demo))))

(defn duplicate!
  "Graph `gid` duplicated as a NEW graph `to` titled `title` — the server
   copies its log (POST /api/graph/copy, ids kept): a data graph stays on its
   model, a model is just another model. Kept in the registry and opened. A
   promise of `to`; nil when it could not be made (the banner says why)."
  [gid to title]
  (let [row (or (some #(when (= gid (:id %)) %) @store/graphs)
                (let [l @listed] (when (sequential? l) (some #(when (= gid (:id %)) %) l))))]
    (reset! store/opening gid)   ; the map says «loading» meanwhile
    (-> (p/let [_ (graph-edn "copy" {:graph gid :to to :title title})]
          (store/add-graph-row! (cond-> {:id to :title title} (:ontology row) (assoc :ontology (:ontology row))))
          (refresh-list!)
          (when (or (= to @store/current) (store/switch-graph! to)) to))
        (p/catch (fn [e]
                   (reset! store/last-error {:error (if (:status (ex-data e)) :duplicate-failed :server-unreachable) :detail 0})
                   nil))
        (p/finally #(reset! store/opening nil)))))

(declare sync!)

;; «Start from FIBO (finance)» (issue #17): the opt-in pack a new ontology may include
(def fibo-pack (schema/pack-id "fibo-credit"))

(defn pack-offer
  "Shipped pack `pack` (its base URN) as a new ontology may start from it: its
   latest published version's URN, when this server holds the pack (an
   opt-in pack exists only where [:app :packs] turned it on) — else nil, and
   nothing offers it."
  [pack]
  (let [l @listed]
    (when (sequential? l)
      (some #(when (and (= pack (:id %)) (:version %)) (str pack ":" (:version %))) l))))

(defn start-from-pack!
  "Ontology graph `oid` just made (`store/new-ontology-graph!`) INCLUDES pack
   version `urn` once the server holds the graph — the include path (POST
   api/graph/include): the pack's declarations read-only in it, extended by
   its own. A promise of nil when included and pulled, else the refusal
   (in the banner)."
  [oid urn]
  (p/let [err (store/first-write oid)]
    (if err
      err
      (-> (graph-op "include" {:graph oid :includes [{:urn urn}] :actor (:id @store/author)})
          (p/then (fn [_] (sync! oid) nil))
          (p/catch (fn [e] (let [r {:error :include-failed :text (ex-message e)}] (reset! store/last-error r) r)))))))

(defonce ^:private booted (atom nil))   ; how this boot built the graph: :rows | nil

(defn start-unwritten!
  "Graph `gid` on no model yet (never written — an old first visit's graph, a
   check's empty one — or holding only sources: a document dropped on
   «nothing open»), as it is about to take a node: put on the model its
   registry row names, else the Learning model — so the add dialog
   (`ui/new-concept-form`) has the model's types before the first node, and
   typed text is read in them (`chat/send!`). Its title too when it was
   never written. A document dropped on it is asked about first instead (the
   triage card)."
  [gid]
  (let [kg (store/kg)
        row (some #(when (= gid (:id %)) %) @store/graphs)]
    (when (and (= gid @store/current) (nil? (:ontology kg))
               (not (:ontology-graph? kg)) (empty? (store/graph-events gid)))
      (store/append! {:ev/type :change
                      :ops [[:graph-set (cond-> {:ontology (or (:ontology row) fold/learning-model-id)}
                                          (zero? (or (store/seed-head gid) 0)) (assoc :title (store/graph-title gid)))]]}))))

(defn boot-kg!
  "Boot: the open graph's seed from the server's rows. A promise."
  []
  (if-let [gid @store/current]
    (-> (fetch-seed! gid) (p/then #(reset! booted :rows)) (p/catch (fn [_] nil)))
    (p/resolved nil)))

;; the checks read how the graph was built at boot, the log as the server holds
;; it (plus what is unconfirmed here), and whether the open graph is the server's
(set! (.-loretileBootedFrom js/window) (fn [] (some-> @booted name)))
(set! (.-loretileLog js/window) (fn [id] (p/then (fetch-log! (or id @store/current)) pr-str)))
;; an edit as the release build can be driven: EDN in, a promise of nil (stored, in
;; the graph) or the refusal printed; and whether the open graph's seed is here
(set! (.-loretileAppend js/window) (fn [edn] (p/then (store/append! (reader/read-string edn)) #(some-> % pr-str))))
(set! (.-loretileLoading js/window) (fn [] (store/loading?)))
(set! (.-loretileAppGraphIsServers js/window)
      (fn []
        ;; the same rows the seed came from: all of them, or the same window
        (p/let [rows (graph-op "window" (cond-> {:graph @store/current}
                                          (:centre (store/window-of)) (assoc :centre (:centre (store/window-of)))))]
          (let [norm (fn [kg] (into {} (remove (fn [[k v]] (or (nil? v) (#{::fold/eidx ::fold/nbr} k)))) kg))]
            (= (norm (gs/kg-from-dump rows)) (norm (store/kg)))))))

;; --- one cycle: pull what others stored, push what is provisional ---------------

(defn- lay-in!
  "A pull's answer: the rows others' events changed, onto the seed; their
   events show as the pills. Returns how many came."
  [gid {new-seq :seq remote :events rows :rows}]
  (let [before (store/kg-of gid)]
    (when rows (store/apply-rows! gid rows []))
    (when (and (seq remote) (= gid @store/current)) (show-activity! before remote))
    (swap! sync-state assoc gid {:seq new-seq :confirmed (store/seed-head gid)})
    (save!)
    (count remote)))

(defn- push!
  "Send the queue (this browser's edits not yet stored). The answer's rows —
   these edits and whatever others stored before them — go onto the seed,
   and the edits' promises answer (store/apply-rows!). How many went."
  [gid]
  (let [tail (store/graph-events gid)
        {known :seq} (entry gid)]
    (if (empty? tail)
      0
      (p/let [ms (answer-ms (count tail))
              {pushed-seq :seq events :events rows :rows}
              (graph-edn "append"
                         ;; a graph made here (its seed at 0) is CREATED by this push: the
                         ;; server refuses it (409) when its URN is taken
                         (cond-> {:graph gid :events tail :after known :since (store/seed-head gid)
                                  ;; by the server's clock: a request it reads after this (it was
                                  ;; frozen) is refused — the edits were taken back here by then;
                                  ;; 2 s before this side gives up, so a late store is answered in time
                                  :deadline (js/Math.round (+ (js/Date.now) @clock-skew ms -2000))}
                           (zero? (store/seed-head gid)) (assoc :create true))
                         {:timeout ms})]
        (let [sent (mapv :ev/id tail)
              others (remove (comp (set sent) :ev/id) events)
              before (store/kg-of gid)]
          (store/apply-rows! gid rows sent)
          (when (and (seq others) (= gid @store/current)) (show-activity! before others))
          (swap! sync-state assoc gid {:seq pushed-seq :confirmed (store/seed-head gid)})
          (save!)
          (count sent))))))

(defn sync!
  "Pull, then push the provisional edits. Promise of {:pulled n :pushed n};
   one cycle per graph at a time (an edit during one asks for another).
   `push-only?` (an edit): no pull first — ONE request, the POST's answer
   already brings what others stored (wiki/Graph-Store.md § Backend mode)."
  [gid & [{:keys [push-only?]}]]
  (cond
    ;; no graph open (a first visit): nothing to sync
    (nil? gid) (p/resolved nil)
    ;; no seed yet: events pulled now would land before it — the seed comes first
    (nil? (get @store/seeds gid)) (do (fetch-seed! gid) (p/resolved nil))
    (@busy gid) (do (swap! again conj gid) (p/resolved nil))
    :else
    (do
      (swap! busy conj gid)
      (swap! status assoc gid :syncing)
      (-> (p/let [pulled (if push-only?
                           0
                           (p/let [answer (-> (graph-edn "events" {:graph gid :after (:seq (entry gid)) :since (store/seed-head gid)}
                                                         {:timeout (answer-ms 0)})
                                              ;; signed in, a graph not on the server yet (its first edit on its
                                              ;; way) answers 404 (loretile.server.access): nothing to pull
                                              (p/catch (fn [e] (if (= 404 (:status (ex-data e)))
                                                                 {:seq (or (:seq (entry gid)) 0) :events []}
                                                                 (p/rejected e)))))]
                             (if (:reset answer)
                               ;; its log was replaced (a demo a release changed): nothing to lay
                               ;; on the rows held — fetched whole, its head may be lower than theirs
                               (do (swap! store/seeds assoc-in [gid :head] 0)
                                   (p/let [_ (fetch-seed! gid)] 0))
                               (lay-in! gid answer))))
                  pushed (push! gid)]
            (swap! status assoc gid :ok)
            (online!)
            {:pulled pulled :pushed pushed})
          (p/catch (fn [e]
                     (let [{code :status body :body} (ex-data e)]
                       (cond
                         ;; deleted on the server (another browser, or this one before)
                         (= 410 code) (gone! gid)
                         ;; signed in, an edit to a graph this person has no role on (any more)
                         (= 404 code) (gone! gid)
                         ;; a graph made here whose URN another graph took first
                         (= 409 code) (gone! gid :graph-id-taken)
                         (= 422 code)
                         ;; refused on the graph as it stands there: that edit goes, now;
                         ;; the rest of the batch was not judged — it goes again
                         (let [err {:error :server-refused :detail (:error body)}]
                             (store/refused! gid (:event body) err)
                             (swap! again conj gid)
                             (swap! status assoc gid :ok))
                         ;; out of reach, or no answer in time (`answer-ms`: a frozen server):
                         ;; nothing provisional may stay in the queue (no offline), the graph
                         ;; stays the server's rows; an edit of a field is HELD, its value kept
                         ;; marked «not saved» until Retry (store/dropped!), anything else taken
                         ;; back (store/taken-back) — but a graph never synced keeps its log for
                         ;; the next cycle; either way ONE banner says there is no connection
                         :else
                         (let [q (store/graph-events gid)]
                           (js/console.warn "loretile sync" gid (ex-message e))
                           (when (contains? @sync-state gid)
                             (store/dropped! gid (map :ev/id q) {:error :server-unreachable :detail (count q)}))
                           (reset! store/last-error {:error :server-unreachable})
                           (swap! status assoc gid :offline)))
                       nil)))
          (p/finally (fn []
                       (swap! busy disj gid)
                       (when (@again gid) (swap! again disj gid) (sync! gid))))))))

;; --- ontology sync: the server's (wiki/Ontology-Includes.md § 2.5) -------------------

(defn copy-settled!
  "Data graph `gid` as the server's ontology sync leaves it: asks once the
   syncs queued so far have run (`POST api/graph/synced`) — its refusal, if
   the newest copy would break its data, kept in `store/sync-refused` — then
   pulls its rows. The browser writes no copy. A promise, settled either way."
  [gid]
  (-> (p/let [{:keys [refused]} (graph-edn "synced" {:graph gid} {:timeout 20000})]
        (swap! store/sync-refused (if refused #(assoc % gid refused) #(dissoc % gid)))
        (sync! gid))
      (p/catch (fn [_] nil))))

;; --- the loop (vintry's rhythm) ---------------------------------------------------

(defn start!
  "Wire the hook and the timers."
  []
  ;; «No connection» — or a sign-in in front of the server that ended (`probe-sign-in!`)
  (add-watch store/last-error ::sign-in
             (fn [_ _ old e] (when (and (= :server-unreachable (:error e)) (not= :server-unreachable (:error old)))
                               (probe-sign-in!))))
  ;; the store asks here for what the server holds: a graph's seed, its whole log
  (reset! store/fetch-seed fetch-seed!)
  (reset! store/fetch-log fetch-log!)
  (reset! store/await-copy copy-settled!)
  ;; the past view: the server folds the log as it stood (…/view)
  (add-watch store/as-of ::view
             (fn [_ _ _ at]
               (if (nil? at)
                 (reset! store/views {})
                 (let [gid @store/current]
                   (when-not (get @store/views [gid at])
                     (-> (graph-op "view" (assoc at :graph gid))
                         (p/then #(swap! store/views assoc [gid at] (gs/kg-from-dump %)))
                         (p/catch (fn [e] (js/console.warn "loretile: the past view failed:" (ex-message e))))))))))
  ;; every edit, in any graph, goes to the server now
  (reset! store/on-append (fn [gid _] (sync! gid {:push-only? true})))
  ;; others' edits show without a reload (2026-12-05): the open graph's new rows
  ;; pulled every 10 s while the tab is visible — none while hidden, one at once
  ;; when it shows again — and laid in quietly (`show-activity!`)
  (js/setInterval #(when-not js/document.hidden (sync! @store/current)) 10000)
  (.addEventListener js/document "visibilitychange" #(when-not js/document.hidden (sync! @store/current)))
  (.addEventListener js/window "focus" #(sync! @store/current))
  (add-watch store/current ::open (fn [_ _ o n] (when (not= o n) (sync! n))))
  (sync! @store/current))
