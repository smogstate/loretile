(ns loretile.scene
  "Views (wiki/Views.md): what the map shows is a SCENE — a recipe of steps
   the server replays against the graph as it stands (`POST /api/graph/scene
   {graph recipe}`, loretile.server.scenes). Its answer is a window's rows of
   the scene's topics and the links AMONG them, plus \"scene\" {ids steps
   hidden truncated}; the map draws that graph instead of the open graph's
   (ui/map-view) while a recipe is on. An empty recipe is HOME: the normal map.

   The scene is a DRAFT while it is worked on: every step pushes the state
   before it onto `:back` (back! / forward!); nothing is stored until save!.
   Saved views live on the server beside the graph (views, view-save,
   view-delete; one by its id: `POST /api/saved-view`), an open one is
   `#/v/<id>`.

   What the assistant's tools call (each step returns a promise of the
   answer {:kg :scene}, or of {:error msg}): show! expand! path! select!
   find! cycles! galaxy! hide! add! open-alone! · back! forward! home! · save!
   rename! pin! delete! open! open-saved! · current (what is on screen)."
  (:require [cljs.reader :as reader]
            [promesa.core :as p]
            [reagent.core :as r]
            [loretile.graph-store :as gs]
            [loretile.query :as query]
            [loretile.store :as store]
            [loretile.sync :as sync]))

;; {:gid :recipe [step …] :saved view-it-came-from :back [{:recipe :saved} …] :fwd […]}
;; — steps are maps as the server's `scenes/step-schema` reads them ({:step "expand" :id …})
(defonce state (r/atom nil))
(defonce ^:private answers (r/atom {}))   ; [gid head recipe] → {:kg :scene} | {:error msg}
(defonce ^:private asking (atom {}))      ; the same key → the promise of its answer
(defonce ^:private shown (r/atom nil))    ; the last answer drawn: {:gid :kg :scene} (kept while the next is asked)

(defonce ^:private reset-on-switch
  (add-watch store/current ::scene (fn [_ _ o n] (when (not= o n) (reset! state nil) (reset! shown nil)))))

(defn recipe
  "The open graph's scene — EVERY VIEW IS A QUERY: [{:step \"query\" :text}],
   its text the view (wiki/Views.md) — nil on Home."
  []
  (let [{:keys [gid recipe]} @state]
    (when (= gid @store/current) (not-empty recipe))))

(defn- steps*
  [rc]
  (vec (mapcat (fn [st]
                 (if-let [[p & ps] (when (= "query" (:step st)) (query/steps-of (:text st)))]
                   ;; a query's first part joins as the step it came in (its :op, else by its
                   ;; place: `query/step-op`) — never «begins anew» only because it was first in its text
                   (cons (if (contains? st :op) (assoc p :op (:op st)) (dissoc p :op)) ps)
                   [st]))
               rc)))

;; the last recipes read back: the bar, the map and the filters ask at every
;; render, and parsing a long view anew each time made one «hide» take 2 s (2026-12-25)
(defonce ^:private read-back (atom {}))

(defn steps
  "Recipe `rc` (the scene's, by default) read back as steps — what the map's
   words and layouts read (`query/steps-of`; a part it does not recognise is
   a `query` step of its own text, a step not yet a view stays as it is)."
  ([] (steps (recipe)))
  ([rc] (or (get @read-back rc)
            (let [ss (steps* rc)]
              (swap! read-back #(assoc (if (< (count %) 8) % {}) rc ss))
              ss))))

(defn as-view
  "Recipe `rc` — steps, or a view already — as ONE query step: the view's text
   (`query/view-text`); [] for Home."
  [rc]
  (cond (empty? rc) []
        (and (= 1 (count rc)) (= "query" (:step (first rc)))) (vec rc)
        :else [{:step "query" :text (query/view-text (steps rc))}]))

(declare back!)

(defn- ask!
  "The answer for key `k` = [gid head recipe]: asked once, kept; the newest
   becomes what the map draws when its recipe is still the one on."
  [[gid head rc :as k]]
  (or (get @asking k)
      ;; kept (back / forward): the same answer, not asked again
      (when-let [a (when (:kg (get @answers k)) (get @answers k))]
        (when (and (:kg a) (= rc (recipe)) (= gid @store/current)) (reset! shown (assoc a :gid gid :recipe rc)))
        (p/resolved a))
      (let [pr (-> (sync/graph-op "scene" {:graph gid :recipe rc})
                   (p/then (fn [text]
                             ;; marked: the map tells the scene's graph by it (ui/scene-kg?)
                             (let [v {:kg (with-meta (gs/kg-from-dump text) {::scene true})
                                      :scene (js->clj (.-scene ^js (js/JSON.parse text)))}]
                               ;; one head kept per graph: an older head's answers go
                               (swap! answers #(assoc (into {} (remove (fn [[[g h]]] (and (= g gid) (not= h head)))) %) k v))
                               (when (and (= rc (recipe)) (= gid @store/current)) (reset! shown (assoc v :gid gid :recipe rc)))
                               v)))
                   ;; refused or failed: the step is taken back (the draft as it was) and
                   ;; the reason goes to the app's error banner — never a note left on the
                   ;; map re-asking every 5 s (2026-12-03: «HTTP 400 still hanging on the ui»)
                   (p/catch (fn [e] (let [v {:error (ex-message e) :at (js/Date.now)}]
                                      (when (and (= rc (recipe)) (= gid @store/current))
                                        (reset! store/last-error {:error :view-failed :detail (ex-message e)})
                                        (back!))
                                      v)))
                   (p/finally #(swap! asking dissoc k)))]
        (swap! asking assoc k pr)
        pr)))

(defn- key-of [rc] (let [gid @store/current] [gid (store/seed-head gid) rc]))

(defn answer
  "The server's answer for the scene on, at the graph's head — asked when
   missing (an edit moves the head: the recipe is replayed). nil while asked."
  []
  (when-let [rc (recipe)]
    (let [k (key-of rc) a (get @answers k)]
      (when (and (nil? a) (not (get @asking k)))
        (js/setTimeout #(ask! k) 0))
      a)))

(defn- drawn
  "What the map draws: this recipe's answer, else the last one drawn while it
   is on its way (nil on Home, or before the first answer)."
  []
  (when-let [rc (recipe)]
    (let [a (answer)]
      (if (:kg a) (assoc a :gid @store/current :recipe rc) (let [s @shown] (when (= (:gid s) @store/current) s))))))

(defn on? "Is a scene on (not Home)?" [] (some? (recipe)))
(defn scene-kg? "Is `kg` a scene's graph (not the open graph's)?" [kg] (boolean (::scene (meta kg))))
(defn kg "The scene's graph — its topics and the links among them — or nil." [] (:kg (drawn)))
(defn info
  "The server's \"scene\" of what is drawn: {\"ids\" [topic …] \"steps\" [{\"step\" …
   what it found}] \"hidden\" {topic n} \"truncated\" n}, string keys."
  []
  (:scene (drawn)))
(defn drawn-recipe "The recipe of what is drawn (the one on, once answered)." [] (:recipe (drawn)))
(defn drawn-steps "The steps of what is drawn (`steps`)." [] (steps (drawn-recipe)))
(defn hidden "Topic → its links leading out of the scene." [] (get (info) "hidden"))
(defn error "Why the scene on could not be replayed, or nil." [] (:error (answer)))

(defn current
  "What is on screen, for whoever acts on it (the bar, the assistant): nil on
   Home, else {:gid :recipe :parts (the recipe read back as steps, `steps`)
   :saved (the view it came from) :dirty? (changed since saved) :ids :steps
   :hidden :error}."
  []
  (when-let [rc (recipe)]
    (let [{:keys [saved]} @state i (info)]
      {:gid @store/current :recipe rc :parts (steps rc) :saved saved :dirty? (not= rc (:recipe saved))
       :ids (get i "ids") :steps (get i "steps") :hidden (get i "hidden") :error (error)})))

;; --- moving: every step a new state of the draft ------------------------------------

(defn- go!
  "The scene becomes recipe `rc` (from view `saved`, if any); the state
   before goes onto `:back`. A promise of the answer (nil for Home)."
  [rc saved]
  (let [gid @store/current rc (as-view rc)]
    (swap! state (fn [s] {:gid gid :recipe rc :saved saved :fwd []
                          ;; the first step of a graph's scene: Back is Home
                          :back (if (= gid (:gid s)) (conj (:back s) (select-keys s [:recipe :saved])) [{:recipe [] :saved nil}])}))
    (if (seq rc) (ask! (key-of (vec rc))) (do (reset! shown nil) (p/resolved nil)))))

(def ^:private max-steps 50)   ; the server's recipe-schema: at most 50 steps

(defn- grown
  "Recipe `rc` with step `st`: a `show` or `all` makes the scene anew, so it
   starts the recipe (what came before it no longer counts); past `max-steps`
   the scene so far becomes one `show` of its topics (≤ 2 000) and `st` after it
   — a long session never grows a recipe the server refuses."
  [rc st]
  ;; the view's steps and the new one, as ONE view (`as-view`: how each joins is its own)
  (let [r (conj (steps rc) st)]
    (as-view (if (<= (count r) max-steps)
               r
               [{:step "show" :ids (vec (take 2000 (get (info) "ids")))} (dissoc st :op)]))))

(defn step!
  "Add step `st` to the scene on (from Home: a new draft of that step)."
  [st]
  (go! (grown (recipe) st) (:saved @state)))

(defn show! "Only topics `ids`." [ids] (step! {:step "show" :ids (vec ids)}))
(defn expand!
  "Topic `id` and its neighbours — the STAR SYSTEM around it — as a query
   (`query/star-text`: the view's step is its text, saved as written); `opts`
   {:relation id :direction \"out\"|\"in\"|\"both\" :depth 1–3 :limit n (50)}."
  [id & [opts]]
  (step! {:step "query" :text (query/star-text id (update opts :limit #(or % 50)))}))
(defn path!
  "The shortest chains between `from` and `to`; `opts` {:max-length :max-paths :relation :directed}."
  [from to & [opts]]
  (step! (merge {:step "path" :from from :to to} opts)))
(defn select!
  "Topics of `type`; `opts` {:where {field value|[values]|{:min :max}} :limit :from}."
  [type & [opts]]
  (step! (merge {:step "select" :type type} opts)))
(defn find! "The search's hits for `query`; `opts` {:limit :mode}." [query & [opts]] (step! (merge {:step "find" :query query} opts)))
(defn cycles!
  "A new draft of the topics on directed cycles (of `relation` only, when
   given), each cycle a ring on the map (ui/scene-layout)."
  [& [relation]]
  (go! [(cond-> {:step "cycles"} (seq relation) (assoc :relation relation))] nil))
(defn galaxy! "Topic `hub`'s galaxy with its border (unless {:border false})." [hub & [opts]] (step! (merge {:step "galaxy" :hub hub :border true} opts)))
(defn hide!
  "The scene without topics `ids` (or `opts` {:type t}). From Home, a new draft
   of «everything but them»: the whole graph (`all`) when it is held whole —
   topics added later join the view — else the window the map holds (a big
   graph cannot be one scene: `CALL window(centre)`)."
  [ids & [opts]]
  (let [h (merge {:step "hide"} (when (seq ids) {:ids (vec ids)}) opts)]
    (if (recipe)
      (step! h)
      ;; the window the map holds (≤ 2 000, a scene's cap) — CALL window(centre): not every
      ;; topic held, the far ends of its links came along and passed the cap (2026-12-03: refused)
      (go! [(if (store/windowed?) {:step "window" :id (:centre (store/window-of))} {:step "all"}) h] nil))))
(defn add!
  "Topics `ids` added to what is shown (with their links to it): a `show` of
   them joined by UNION — from Home, a draft of them."
  [ids]
  (if (recipe)
    (step! {:step "show" :ids (vec (distinct (remove (set (get (info) "ids")) ids))) :op "union"})
    (show! ids)))
(defn open-alone! "A new draft of topic `id` alone." [id] (go! [{:step "show" :ids [id]}] nil))
(defn rewrite!
  "The scene's recipe replaced by `rc`, still the view it came from (Save
   writes that view in place). A promise of the answer."
  [rc]
  (go! rc (:saved @state)))

(defn draft! "A new draft of recipe `rc` (an answer's ViewButton) — never saved." [rc] (go! rc nil))

(defn back!
  "The state before (Home included). A promise of its answer."
  []
  (when-let [prev (peek (:back @state))]
    (swap! state (fn [s] (merge s prev {:back (pop (:back s)) :fwd (conj (:fwd s) (select-keys s [:recipe :saved]))})))
    (if-let [rc (recipe)] (ask! (key-of rc)) (do (reset! shown nil) (p/resolved nil)))))

(defn forward!
  "The state back! left. A promise of its answer."
  []
  (when-let [nxt (peek (:fwd @state))]
    (swap! state (fn [s] (merge s nxt {:fwd (pop (:fwd s)) :back (conj (:back s) (select-keys s [:recipe :saved]))})))
    (if-let [rc (recipe)] (ask! (key-of rc)) (do (reset! shown nil) (p/resolved nil)))))

(defn can-back? [] (and (= (:gid @state) @store/current) (seq (:back @state))))
(defn can-forward? [] (and (= (:gid @state) @store/current) (seq (:fwd @state))))

(defn home!
  "Home: the normal map. The draft is not lost — back! returns to it."
  []
  (when (on?) (go! [] nil)))

;; --- saved views (on the server, beside the graph) -----------------------------------

(defonce listed (r/atom {}))   ; gid → [view …] as last listed: the owner's and the pinned ones

(declare owner)

(defn own?
  "May this person change saved view `v` — anyone may, but a viewer (the
   sign-in proxy's role) only their own, unpinned ones (main/role-refusal)."
  [v]
  (or (not store/viewer?) (and (not (:pinned v)) (= (owner) (:owner v)))))

;; whose views: the name set in Settings — signed in by the proxy, the person's id
;; (the server keeps that as the owner: main/as-person)
(defn- owner [] (if store/signed-in (:id @store/author) (not-empty (:name @store/author))))

(defn- json
  "A view (or views) as the server answers: keys keywordized — but a
   `select`'s `where` names properties, strings as the recipe was sent."
  [text]
  (let [step (fn [st] (cond-> st (map? (:where st)) (update :where #(into {} (map (fn [[k v]] [(name k) v])) %))))
        view (fn [v] (cond-> v (:recipe v) (update :recipe #(mapv step %))))
        d (js->clj (js/JSON.parse text) :keywordize-keys true)]
    (if (sequential? d) (mapv view d) (view d))))

(defn views!
  "List graph `gid`'s views this device's author sees (pinned + own). A promise of them."
  ([] (views! @store/current))
  ([gid]
   (-> (sync/graph-op "views" (cond-> {:graph gid} (owner) (assoc :owner (owner))))
       (p/then #(let [vs (json %)] (swap! listed assoc gid vs) vs)))))

(defn- put!
  "Store view `v` of the open graph (created, or updated by its :id). A promise of it."
  [v]
  (let [gid @store/current]
    (-> (sync/graph-op "view-save" {:graph gid :view (cond-> v (owner) (assoc :owner (owner)))})
        (p/then (fn [text]
                  (let [saved (json text)]
                    ;; the scene on came from it: it is that view now
                    (when (and (= gid (:gid @state)) (or (= (:id saved) (:id (:saved @state))) (= (:recipe saved) (recipe))))
                      (swap! state assoc :saved saved))
                    (views! gid)
                    saved))))))

(defn save!
  "Store the scene on as a view titled `title`: in place only under the title
   of the view it came from — another name makes a NEW one, the person's own,
   and leaves the first as it was (2026-12-25: «save this as My cut» renamed
   the team's pinned view, for everyone); to rename one is `rename!`. `opts`
   {:pinned bool :prompt what the user asked the assistant for — «Ask again»
   re-sends it}. A promise of the view."
  [title & [{:keys [pinned prompt]}]]
  (when-let [rc (recipe)]
    ;; a viewer saves another's or a pinned view as a new one of their own
    (let [from (let [sv (:saved @state)] (when (and sv (own? sv) (= title (:title sv))) sv))
          pinned (when-not store/viewer? pinned)]
      (put! (cond-> {:title title :recipe rc}
              from (assoc :id (:id from))
              (seq prompt) (assoc :prompt prompt)
              (some? pinned) (assoc :pinned (boolean pinned))
              (and from (nil? pinned)) (assoc :pinned (:pinned from)))))))

(defn save-recipe!
  "Store recipe `rc` as a new view titled `title` (a galaxy's in one shot). A promise of it."
  [rc title & [{:keys [pinned]}]]
  (put! {:title title :recipe (vec rc) :pinned (boolean pinned)}))

(defn rename! [view title] (put! (assoc (select-keys view [:id :recipe :pinned]) :title title)))
(defn pin! [view pinned?] (put! (assoc (select-keys view [:id :title :recipe]) :pinned (boolean pinned?))))

(defn delete!
  "View `view` gone from the server. A promise."
  [view]
  (let [gid @store/current]
    (-> (sync/graph-op "view-delete" {:graph gid :id (:id view)})
        (p/then (fn [_]
                  (when (= (:id view) (:id (:saved @state))) (swap! state assoc :saved nil))
                  (views! gid))))))

(defn open!
  "Saved view `view` (of the open graph) on screen, replayed on the graph as it stands."
  [view]
  (go! (:recipe view) view))

(defn open-saved!
  "The view with id `id` (a #/v/<id> link names only it): fetched, its graph
   opened (brought onto this device when it is not here), its recipe
   replayed. A promise of the view, or nil when there is none."
  [id]
  (-> (js/fetch "api/saved-view" #js {:method "POST" :headers #js {"content-type" "application/edn"} :body (pr-str {:id id})})
      (p/then (fn [^js r] (if (.-ok r) (.text r) (p/rejected (ex-info (str "HTTP " (.-status r)) {:status (.-status r)})))))
      (p/then (fn [text]
                (let [v (json text) gid (:graph v)]
                  (p/let [_ (cond (= gid @store/current) nil
                                  (store/graph-on-device? gid) (store/switch-graph! gid)
                                  :else (sync/open-server-graph! (or (some #(when (= gid (:id %)) %) (when (sequential? @sync/listed) @sync/listed))
                                                                     {:id gid})))]
                    (when (= gid @store/current) (open! v) v)))))
      (p/catch (fn [e] (reset! store/last-error {:error :view-not-found :detail id}) (js/console.warn "loretile: a view" id (ex-message e)) nil))))

;; the checks drive a scene as the release build can be driven
(set! (.-loretileScene js/window) (fn [] (clj->js (current))))
;; a recipe (as the server keeps it: one query step) read back as steps — for the checks
(set! (.-loretileStepsOf js/window) (fn [rc] (clj->js (steps (js->clj rc :keywordize-keys true)))))
(set! (.-loretileSceneStep js/window) (fn [edn] (step! (reader/read-string edn))))
