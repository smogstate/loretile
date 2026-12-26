(ns loretile.server.drafts
  "A WIZARD's DRAFTS (wiki/Typed-Ontology.md § Wizards): an unfinished
   wizard (loretile.wizard-card) kept per person and per TARGET — a type in a
   graph («type <graph> <type>»), a node's edit («edit <graph> <node>»), an
   action on a node («action <graph> <node> <add-on>/<action>»), a task card
   («task <card>») — beside Home's tables (the `drafts` table,
   loretile.server.events), never in a graph's events, so it resumes on
   another device. Only its owner reads, writes or discards it; another
   person's is as absent (404).

   A PERSONAL VALUE IS NEVER KEPT (wiki/Flow.md § 2.5): the table is in the
   graphs file, past the vault, its erasure and its retention, so what was
   typed in a field the graph's ontology declares personal — or does not
   declare: one renamed or removed since may have been — is taken out here,
   whoever sends it, and named in the draft's `:unkept` — the card says it is
   to be entered again. A target that names no graph the person may view (a
   task card's is its card's) is refused: its personal fields cannot be known.

   A draft goes with its graph (events/delete-graph!) and when nothing was
   written to it for `ttl-ms` (30 days: never answered; `sweep!`, daily); a
   person keeps at most `max-drafts`, the oldest giving way.

   One door, `POST /api/drafts {op get|put|discard target draft?}`
   (loretile.server.main): the draft is the card's own data (EDN), at most
   `max-chars` of it."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [malli.core :as m]
            [loretile.fold :as fold]
            [loretile.typing :as typing]
            [loretile.server.cards :as cards]
            [loretile.server.graphs :as graphs]
            [loretile.server.projection :as proj]))

(def ttl-ms "How long a draft not written again is kept." (* 30 24 3600 1000))
(def max-chars "A draft's size, at most (its EDN)." 200000)
(def max-drafts "Drafts one person keeps, at most: past it the one longest unwritten goes." 100)

(defn- db [] (graphs/event-store) @graphs/db)
(defn- q [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/rows d sql ps))))
(defn- x! [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/exec! d sql ps))))

(def ^:dynamic *now* "The clock (a test moves it)." #(System/currentTimeMillis))

(defn- of
  "What `target` is of: [graph, the type its form asks when the form's item
   does not say (a task card's)] — nil when it names none."
  [target]
  (let [[what a] (str/split target #" ")]
    (case what
      ("type" "edit" "action") (when a [a nil])
      "task" (when-let [c (some-> a cards/card-of)] [(:graph c) (:form c)])
      nil)))

(defn- without-personal
  "Draft `d` of graph `gid` without the personal values typed in it — in its
   item and in every part's — their fields named in `:unkept`. A vault
   reference (an edit's untouched field) is no value: it stays. A field the
   item's type does not declare TODAY goes the same way, whatever it holds: it
   was renamed or removed since, or sent in another case, and whether it was
   personal nobody can say. Of the `:unkept` a draft comes with only the names
   its types declare stay: anything else there may be a value."
  [gid form d]
  (let [p (fold/profile (graphs/heads gid))
        known (atom #{})
        unkept (atom (sorted-set))
        clean (walk/prewalk
               (fn [x]
                 (if (and (map? x) (map? (:props x)))
                   (let [kind (some-> (or (:kind x) form) keyword)
                         declared (into #{} (map :name) (:fields (typing/describe p kind)))
                         personal (:personal (typing/field-marks p kind))
                         gone (for [[n v] (:props x)
                                    :when (or (not (declared n))
                                              (and (contains? personal n) (some? v) (not (typing/vault-ref? v))))] n)]
                     (swap! known into declared)
                     (swap! unkept into gone)
                     (update x :props #(apply dissoc % gone)))
                   x))
               d)
        names (into @unkept (filter @known) (:unkept d))]
    (cond-> (dissoc clean :unkept) (seq names) (assoc :unkept (vec names)))))

(defn- item-of [kind entry]
  [:map {:closed true} [:kind kind] [:title {:optional true} [:maybe :string]] [:definition {:optional true} [:maybe :string]]
   [:props [:map-of :string :any]] [:links {:optional true} [:map-of :keyword [:sequential entry]]]])

(def ^:private card-draft?
  "Is it what the card sends (loretile.wizard-card, its item loretile.parts') or this table
   gave back? Every key said: one nobody knows may hold a personal value nobody would find."
  (m/validator [:schema {:registry {::entry [:or [:map {:closed true} [:key :int] [:node (item-of :keyword [:ref ::entry])]]
                                                 [:map {:closed true} [:key :int] [:to :string] [:title [:maybe :string]] [:kind [:maybe :keyword]]]]}}
                [:map {:closed true} [:item (item-of [:maybe :keyword] [:ref ::entry])] [:at {:optional true} [:or :int [:= :review]]]
                 [:unkept {:optional true} [:sequential :string]]]]))

(defn- items "Every item of draft `d`: the form's, and its parts at any depth." [d]
  (tree-seq map? #(keep :node (mapcat val (:links %))) (:item d)))

(defn- read-edn "What text `s` says, nil when nobody can read it." [s]
  (try (edn/read-string s) (catch Exception _ nil) (catch StackOverflowError _ nil)))

(defn- kept
  "Draft `d` of graph `gid` as the table keeps it — EDN, `without-personal` —,
   or nil when it is none the card sends (`card-draft?`), has fields of a type
   the graph does not know — which of them is personal nobody can say —, or
   would not be read back as it was written. One rule at the door and for what
   is stored already."
  [gid form d]
  (when (card-draft? d)
    (let [types (into #{} (map :id) (:node-types (fold/profile (graphs/heads gid))))]
      (when (every? #(or (empty? (:props %)) (types (some-> (or (:kind %) form) keyword))) (items d))
        (let [d (without-personal gid form d) s (pr-str d)]
          (when (= d (read-edn s)) s))))))

(defn api
  "POST /api/drafts as `who` {:id} — the signed-in person, or with sign-in
   off this device's author; `visible?` graph id → may they view it (default
   every graph). → [status body]."
  [who {:keys [op target draft]} & [visible?]]
  (let [owner (:id who) now (*now*)]
    (cond
      (not (and (string? target) (<= 1 (count target) 512))) [400 {:error "target: what the draft is of (1–512 characters)"}]
      :else
      (case (some-> op name)
        "get" (if-let [[d at] (first (q "SELECT draft, updated FROM drafts WHERE owner=? AND target=? AND updated>?" owner target (- now ttl-ms)))]
                [200 {:draft (edn/read-string d) :updated at}]
                [404 {:error "no draft"}])
        "put" (let [[gid form] (of target)]
                (cond
                  (not (and gid (graphs/exists? gid) (or (nil? visible?) (visible? gid))))
                  [404 {:error "target: type | edit | action <graph> …, or task <card> — of a graph that is here"}]
                  (< max-chars (count (pr-str draft))) [413 {:error (str "a draft is at most " max-chars " characters")}]
                  :else
                  (if-let [s (kept gid form draft)]
                      (do (x! "INSERT INTO drafts (owner, target, draft, updated, graph) VALUES (?,?,?,?,?)
                               ON CONFLICT(owner, target) DO UPDATE SET draft=excluded.draft, updated=excluded.updated, graph=excluded.graph"
                              owner target s now gid)
                          (x! "DELETE FROM drafts WHERE owner=? AND target NOT IN (SELECT target FROM drafts WHERE owner=? ORDER BY updated DESC LIMIT ?)"
                              owner owner max-drafts)
                          [200 {:updated now}])
                      [400 {:error "draft: {:item {:kind :title :props {\"field\" value} :links} :at}, as EDN, its :kind a type of the graph"}])))
        "discard" (do (x! "DELETE FROM drafts WHERE owner=? AND target=?" owner target) [200 {}])
        [400 {:error "op: get | put | discard"}]))))

(defn sweep!
  "At start and daily (main): the drafts not written for `ttl-ms` go, those of
   a graph or a card that is not here and those the door would not take (`kept`)
   too — a draft is a convenience, a personal value left in one is not —, and
   what is personal in the others: kept by a server before 2026-12-25, or in a
   field made personal since. Each row judged alone; one whose GRAPH could not
   be read just now stays for the next day. → how many went or were cleaned."
  []
  (let [old (x! "DELETE FROM drafts WHERE updated<=?" (- (*now*) ttl-ms))]
    (reduce + old
            (for [[owner target s was] (q "SELECT owner, target, draft, graph FROM drafts")
                  :let [d (read-edn s)
                        [gid clean] (try (let [[gid form] (of target)]
                                           [gid (when (and gid (graphs/exists? gid)) (kept gid form d))])
                                         (catch Exception _ [was s])
                                         (catch StackOverflowError _ nil))]
                  :when (not= [clean gid] [s was])]
              ;; only as read: one written meanwhile is clean already
              (if clean
                (x! "UPDATE drafts SET draft=?, graph=? WHERE owner=? AND target=? AND draft=?" clean gid owner target s)
                (x! "DELETE FROM drafts WHERE owner=? AND target=? AND draft=?" owner target s))))))
