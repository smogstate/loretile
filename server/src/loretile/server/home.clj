(ns loretile.server.home
  "HOME (wiki/Code.md § Home and tiles, wiki/Views.md § Tiles): a person's page
   of TILES. A tile is a query (or a saved view, by reference) and how it is
   shown, evaluated AS THE VIEWER each time it is shown — no AI model at render
   time, nothing cached. Kept beside the graphs (the `tiles` and `homes`
   tables, loretile.server.events), never in a graph's events; a tile is only
   ever read or changed by its owner (the signed-in person, or this device's
   author id with sign-in off).

   One door, `POST /api/home {op …}` (loretile.server.main): list · add ·
   update · undo · watch · remove · reorder · run · seen · examples · vocabulary.
   A query is checked against its graph's ontology at every save (an invalid
   one is never stored) and at every run (one the ontology no longer answers
   is «needs a fix», never wrong data)."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.profile :as profile]
            [loretile.query :as query]
            [loretile.schema :as schema]
            [loretile.server.access :as access]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.conversations :as conversations]
            [loretile.server.demos :as demos]
            [loretile.server.packages :as packages]
            [loretile.server.graphs :as graphs]
            [loretile.server.processes :as processes]
            [loretile.server.projection :as proj]
            [loretile.server.scenes :as scenes]
            [loretile.server.watches :as watches]))

(def kinds #{"query" "view" "my-tasks" "mentions" "not-reviewed" "watches" "processes" "flow-health"})
(def flow-kinds "The kinds that exist only while the Flow add-on is installed (wiki/Flow.md § 1)." #{"processes" "flow-health"})
(def displays "How a tile shows what it found." #{"number" "list" "table" "bar" "map"})
(def sizes #{"small" "wide"})
(def made-bys #{"pin" "assistant" "default" "shipped" "person"})
(def per-person "Tiles one person keeps, at most." 100)
(def history-depth "Query texts a tile remembers for Undo." 5)
(def shown-rows "Rows of a list or a table a tile shows (the rest: «Show all»)." 20)
(def bar-cap "Bars a tile draws; the rest are one «Other»." 12)
(def drill-cap "Node ids one bar opens, at most." 500)

(defn- db [] (graphs/event-store) @graphs/db)
(defn- q [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/rows d sql ps))))
(defn- x! [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/exec! d sql ps))))

(def ^:private cols "id, owner, title, kind, graph, query, view_id, display, size, watch, made_by, history, seen, created, updated")

(defn- ->tile [[id owner title kind graph query view-id display size watch made-by history seen created updated]]
  {:id id :owner owner :title title :kind kind :graph graph :query query :view-id view-id :display display :size (or size "small")
   :watch watch :made-by made-by :history (or (some-> history json/read-str) []) :seen (some-> seen json/read-str)
   :created created :updated updated})

(defn- one [owner id]
  (some-> (first (q (str "SELECT " cols " FROM tiles WHERE id=? AND owner=?") (str id) owner)) ->tile))

(defn- order-of [owner] (some-> (ffirst (q "SELECT tiles FROM homes WHERE owner=?" owner)) json/read-str))

(defn- ordered
  "Person `owner`'s tiles in their Home's order (one missing from it last)."
  [owner]
  (let [ts (mapv ->tile (q (str "SELECT " cols " FROM tiles WHERE owner=? ORDER BY created, id") owner))
        at (into {} (map-indexed (fn [i id] [id i]) (order-of owner)))]
    (vec (sort-by #(get at (:id %) 1e9) ts))))

(defn- set-order! [owner ids]
  (x! "INSERT INTO homes (owner, tiles, made) VALUES (?,?,?) ON CONFLICT(owner) DO UPDATE SET tiles=excluded.tiles"
      owner (json/write-str (vec ids)) (System/currentTimeMillis)))

;; --- who may read what ----------------------------------------------------------------

(defn- readable
  "Graph `gid` as `who` may read it: :ok, :deleted, or :no-access (no role —
   with sign-in on, `access/role`, the one check; off, a session graph, its
   starter's alone — or no such graph)."
  [gid who]
  (cond (graphs/deleted? gid) :deleted
        (not (graphs/exists? gid)) :no-access
        (if (access/on?) (nil? (access/role gid who)) (schema/session-id? gid)) :no-access
        :else :ok))

;; --- the examples demo ontologies ship (kg/demo/<ontology>.tiles.edn) -------------------

(defn shipped
  "{ontology-graph-id [{:id :title {ru de en} :query :display} …]} — the tiles
   each demo ontology ships with, read from its file (build_platform.write_tiles)."
  []
  (let [dir (io/file (config/get-in-config [:server :public-dir]) "demo")]
    (into (packages/shipped-tiles)
          (for [s demos/slugs
                :let [f (io/file dir (str s ".tiles.edn"))]
                :when (.isFile f)]
               [(schema/demo-id s)
                (vec (for [l (str/split-lines (slurp f :encoding "UTF-8")) :when (str/starts-with? l "{")]
                       (update (edn/read-string l) :id #(str s "." %))))]))))

(defn examples
  "The shipped tiles that fit graphs `who` may read: one per tile and graph on
   that ontology, titled in `locale`."
  [who locale]
  (let [sh (shipped)]
    (vec (for [{gid :id title :title onto :ontology} (sort-by (juxt #(not (schema/shipped? (:id %))) :title) (graphs/list-graphs))
               :let [o (if (map? onto) (:graph onto) onto)]
               :when (and (get sh o) (= :ok (readable gid who)))
               t (get sh o)]
           {:id (str (:id t) "@" gid) :title (or (get-in t [:title (keyword locale)]) (get-in t [:title :en]))
            :graph gid :graph-title title :query (:query t) :display (:display t)}))))

;; --- running a tile --------------------------------------------------------------------

;; the map's palette (ui/type-palette): a type's colour by its place in the ontology
(def ^:private palette ["#4f7cff" "#2fa36b" "#c94f7c" "#d9822b" "#7c5cd6" "#1f9bb0" "#b08a1f" "#5b6b7c"])

(defn- items
  "Nodes `ids` of graph `gid` as a list shows them: {:id :title :type :color :field [name value]?}."
  [gid ids]
  (let [p (fold/profile (graphs/heads gid))
        ts (vec (profile/node-types p))
        voc (scenes/vocabulary gid)
        data (graphs/read-graph gid (fn [db _] (proj/data-at db gid ids nil)))]
    (vec (for [id ids :let [n (some-> (data id) json/read-str gs/decode)] :when n]
           (let [k (:kind n) i (first (keep-indexed #(when (= k (:id %2)) %1) ts))
                 tn (some-> k profile/qname)
                 f (first (filter #(some? (get-in n [:properties %])) (sort (keys (get-in voc [:types tn :fields])))))]
             (cond-> {:id id :title (or (:title n) id)}
               tn (assoc :type (or (get-in voc [:types tn :title]) tn)
                         :color (when i (or (:color (nth ts i)) (nth palette (mod i (count palette))))))
               f (assoc :field [f (let [v (get-in n [:properties f])] (cond (coll? v) (str/join ", " v) (number? v) v :else (str v)))])))))))

(defn- one-value? [{:keys [columns rows]}] (and (= 1 (count columns)) (= 1 (count rows)) (number? (ffirst rows))))
(defn- bars? [{:keys [columns rows]}]
  (and (= 2 (count columns)) (seq rows) (every? #(number? (second %)) rows) (not-any? #(or (number? (first %)) (map? (first %))) rows)))

(defn shape
  "What a query's answer is: :one (one value), :nodes, :pairs (label + number), :table."
  [table]
  (cond (nil? table) :nodes (one-value? table) :one (bars? table) :pairs :else :table))

(def ^:private defaults {:one "number" :nodes "list" :pairs "bar" :table "table"})

(defn fitting
  "The displays that fit an answer of `shape`, its default first."
  [shape]
  (case shape
    :one ["number" "table"]
    :nodes ["list" "number" "table" "map"]
    :pairs ["bar" "table" "number"]
    ["table" "number"]))

(defn- return-split
  "Query `text` → [what comes before its RETURN, its first item as written],
   or nil (several parts, or a RETURN this does not find)."
  [text]
  (let [m (re-matcher #"(?i)\bRETURN\b" text)
        at (loop [last nil] (if (.find m) (recur (.start m)) last))]
    (when at
      (let [after (subs text (+ at 6))
            first-item (loop [i 0 depth 0 quote nil]
                         (if (>= i (count after))
                           after
                           (let [c (.charAt after i)]
                             (cond quote (recur (inc i) depth (when (not= c quote) quote))
                                   (#{\' \" \`} c) (recur (inc i) depth c)
                                   (#{\( \[ \{} c) (recur (inc i) (inc depth) nil)
                                   (#{\) \] \}} c) (recur (inc i) (dec depth) nil)
                                   (and (= c \,) (zero? depth)) (subs after 0 i)
                                   :else (recur (inc i) depth nil)))))]
        [(subs text 0 at) (str/trim (str/replace first-item #"(?is)\s+AS\s+\S+\s*$" ""))]))))

(defn- drill
  "For a table of label + number: {label-string [node id …]} — the nodes each
   row counted, by the same query asked for its nodes and their label —
   or nil when the label is no field or type of one node."
  [gid text plan]
  (let [e (:expr (first (get-in plan [:return :columns])))
        var (when (#{:prop :labels} (first e)) (second e))
        [before item] (when (and var (= 1 (count (:parts (query/parse-view text))))) (return-split text))]
    (when before
      (let [{:keys [steps]} (scenes/run-view gid (str before " RETURN DISTINCT " var ", " item " AS bar_label") {:cap scenes/scene-cap})
            t (:table (peek steps))]
        (when (and t (not (seq (:problems (peek steps)))))
          (reduce (fn [m [n l]] (if (map? n) (update m (str l) #(if (< (count %) drill-cap) (conj (or % []) (:id n)) %)) m))
                  {} (:rows t)))))))

(defn- bar-data [table ids-of]
  (let [rows (sort-by (comp - second) (:rows table))
        top (take bar-cap rows) rest (drop bar-cap rows)]
    (cond-> (mapv (fn [[l n]] (cond-> {:label (if (nil? l) "—" (if (map? l) (:title l) (str l))) :value n}
                                (get ids-of (str l)) (assoc :ids (get ids-of (str l)))))
                  top)
      (seq rest) (conj {:label :other :value (reduce + (map second rest)) :count (count rest)}))))

(defn- qsql-ids [{:keys [rows]}] (vec (distinct (for [r rows c r :when (map? c)] (:id c)))))

(defn- run-query-tile
  "Query tile `t` on graph `gid` → its answer as the tile shows it."
  [gid {:keys [query display seen watch]}]
  (let [{:keys [parts problems]} (query/check-view (str query) (scenes/vocabulary gid))]
    (if problems
      {:state "needs-fix" :problems (mapv :msg problems) :why (mapv #(select-keys % [:key :args]) problems)}
      (let [{:keys [ids steps truncated]} (scenes/run-view gid query {:cap scenes/scene-cap})
            last-step (peek steps)
            ps (seq (mapcat :problems steps))]
        (if ps
          {:state "needs-fix" :problems (vec ps)}
          (let [table (:table last-step)
                sh (shape table)
                fit (fitting sh)
                d (if (some #{display} fit) display (first fit))
                total (if table (count (:rows table)) (count ids))
                ans (case d
                      "number" {:value (if (= :one sh) (ffirst (:rows table)) total)}
                      "list" {:items (items gid (take shown-rows (if table (qsql-ids table) ids))) :total (if table (count (qsql-ids table)) total)}
                      "table" (if table
                                {:columns (:columns table) :rows (vec (take shown-rows (:rows table))) :total total}
                                {:columns ["title"] :rows (mapv (fn [it] [{:id (:id it) :title (:title it)}]) (items gid (take shown-rows ids))) :total total})
                      "bar" {:bars (bar-data table (drill gid query (:plan (first parts))))}
                      "map" {:value total})]
            (cond-> (merge {:state "ok" :display d :displays fit :shape (name sh)} ans)
              truncated (assoc :truncated true)
              ;; watched: what came and went since the owner last looked
              (and watch seen) (assoc :added (count (remove (set seen) ids)) :removed (count (remove (set ids) seen))))))))))

(defn- unreviewed [gid] (let [{:keys [topics reviewed]} (graphs/review gid)] (- (or topics 0) (or reviewed 0))))

(defn- run-tile
  "Tile `t` evaluated as `who` (`visible?` a graph id → may they view it) →
   {:state ok|needs-fix|no-access|deleted …}."
  [t who visible?]
  (let [{:keys [kind graph]} t
        r (when graph (readable graph who))]
    (cond
      (and graph (not= :ok r)) {:state (name r)}
      (= "query" kind) (run-query-tile graph t)
      (= "view" kind)
      (let [v (scenes/saved-view (:view-id t))]
        (if-not (and v (= graph (:graph v)))
          {:state "needs-fix" :problems ["the saved view was deleted"] :gone true}
          (let [{:keys [ids problems]} (scenes/result graph (:recipe v) scenes/scene-cap)]
            (if problems
              {:state "needs-fix" :problems problems}
              {:state "ok" :display (if (= "number" (:display t)) "number" "map") :displays ["map" "number"]
               :value (count ids) :open {:kind "view" :id (:id v)} :view-title (:title v)}))))
      (= "my-tasks" kind)
      (let [ts (cards/inbox who (access/on?) visible?)]
        (cond-> {:state "ok" :display "number" :value (count ts)
                 :links (vec (for [c (take 5 ts)] {:label (or (:title c) (:id c)) :href "#/conversations"}))}
          (:more (meta ts)) (assoc :truncated true)))
      (= "mentions" kind)
      (let [cs (:conversations (conversations/listed {:mentioned (:id who) :status "open" :visible? visible?}))]
        {:state "ok" :display "number" :value (count cs)
         :links (vec (for [c (take 5 cs)] {:label (or (:title c) (:id c)) :href "#/conversations"}))})
      (= "not-reviewed" kind)
      (if graph
        {:state "ok" :display "number" :value (unreviewed graph) :open {:kind "unreviewed" :graph graph}}
        ;; every graph the person may read and review — a shipped one is reviewed by nobody
        ;; ponytail: counted per graph each run; a sum table when a site keeps thousands of graphs
        (let [gs (for [{:keys [id title]} (graphs/list-graphs)
                       :when (and (not (schema/shipped? id)) (visible? id))
                       :let [n (or (graphs/if-readable #(unreviewed id)) 0)] :when (pos? n)]
                   {:label title :graph id :n n})]
          {:state "ok" :display "number" :value (reduce + (map :n gs))
           :links (vec (for [g (take 5 (sort-by (comp - :n) gs))] {:label (:label g) :n (:n g) :open {:kind "unreviewed" :graph (:graph g)}}))}))
      (= "watches" kind)
      (let [ws (filter #(visible? (first %)) (q "SELECT graph, kind, ref FROM watches WHERE owner=? ORDER BY created" (:id who)))]
        {:state "ok" :display "number" :value (count ws)
         :links (vec (for [[g k ref] (take 5 ws)] {:label (str k " " ref) :graph g}))})
      ;; the Flow add-on's (wiki/Flow.md § 1): read only while it is installed — the app shows none otherwise
      (and (flow-kinds kind) (nil? (processes/installed))) {:state "no-access"}
      (= "processes" kind)
      (let [{:keys [processes]} (processes/listed who)]
        {:state "ok" :display "number" :value (count processes)
         :links (vec (for [x (take 5 processes)]
                       {:label (:title x) :href "#/processes" :n (get-in x [:counts "running"] 0)}))})
      (= "flow-health" kind)
      (let [{:keys [operator? available? seen parked]} (processes/listed who)]
        (if operator?
          {:state "ok" :display "number" :value parked :health {:available? available? :seen seen}}
          {:state "no-access"}))
      :else {:state "needs-fix" :problems [(str "no kind " kind)]})))

(defn run
  "`run-tile`, a tile on a graph that cannot be read saying so in its place."
  [t who visible?]
  (or (graphs/if-readable #(run-tile t who visible?))
      {:state "needs-fix" :problems [(str "the graph " (:graph t) " cannot be read")]}))

;; --- writing ----------------------------------------------------------------------------

(defn- refused [msg] [400 {:error msg}])

(defn- problem
  "Why tile `t` (as sent, or `old` changed by it) may not be stored, as [status
   body] — nil when it may: its kind, title, display, size; its graph one
   `who` may read; a query its graph's ontology answers; a view of its graph."
  [t who]
  (let [{:keys [kind title graph query view-id display size made-by]} t]
    (cond
      (not (kinds kind)) (refused (str "kind: " (str/join " | " (sort kinds))))
      (and (flow-kinds kind) (nil? (processes/installed))) (refused "no Flow add-on is installed")
      (and (some? title) (not (and (string? title) (<= (count title) 200)))) (refused "title: at most 200 characters")
      (and display (not (displays display))) (refused (str "display: " (str/join " | " (sort displays))))
      (and size (not (sizes size))) (refused "size: small | wide")
      (and made-by (not (made-bys made-by))) (refused (str "made-by: " (str/join " | " (sort made-bys))))
      (or (and (#{"query" "view"} kind) (nil? graph)) (and graph (not (schema/graph-id? graph)))) (refused "graph: the graph's URN")
      (and graph (not= :ok (readable graph who))) [404 {:error (str "no graph " graph)}]
      (= "query" kind)
      (let [ps (if (and (string? query) (<= 1 (count query) query/max-length))
                 (:problems (query/check-view query (scenes/vocabulary graph)))
                 [{:msg (str "query: 1 to " query/max-length " characters")}])]
        (when ps [400 {:error "the query does not fit the ontology" :problems (mapv :msg ps) :why (mapv #(select-keys % [:key :args]) ps)}]))
      (= "view" kind) (let [v (scenes/saved-view view-id)]
                        (when-not (and v (= graph (:graph v))) [404 {:error (str "no view " view-id " of " graph)}])))))

(defn- insert! [owner t]
  (let [id (subs (str/replace (str (random-uuid)) "-" "") 0 12)
        now (System/currentTimeMillis)]
    (x! (str "INSERT INTO tiles (" cols ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
        id owner (not-empty (:title t)) (:kind t) (:graph t) (when (= "query" (:kind t)) (:query t)) (when (= "view" (:kind t)) (:view-id t))
        (:display t) (or (:size t) "small") nil (or (:made-by t) "person") "[]" nil now now)
    id))

(defn- first-visit!
  "A person's first Home: My tasks, Mentions, Not reviewed — and two examples
   from a demo graph they may read, when there is one. Once: the `homes` row
   says it was made (an emptied Home stays empty)."
  [who locale]
  (when-not (seq (q "SELECT 1 FROM homes WHERE owner=?" (:id who)))
    (let [ex (let [[g] (map :graph (filter #(schema/shipped? (:graph %)) (examples who locale)))]
               (take 2 (filter #(= g (:graph %)) (examples who locale))))
          ids (doall (concat (for [k ["my-tasks" "mentions" "not-reviewed"]] (insert! (:id who) {:kind k :made-by "default"}))
                             (for [e ex] (insert! (:id who) {:kind "query" :title (:title e) :graph (:graph e) :query (:query e)
                                                              :display (:display e) :made-by "shipped"}))))]
      (set-order! (:id who) ids))))

(defn- retitled
  "Tile `t` titled in `locale` when it is a shipped example (made-by
   «shipped») whose title is still one of the example's own, in any
   language — the reader's language follows; a person's rename stays."
  [locale shipped-of t]
  (if-let [e (and locale (= "shipped" (:made-by t))
                  (some #(when (and (= (:query %) (:query t)) (some #{(:title t)} (vals (:title %)))) %) (shipped-of (:graph t))))]
    (assoc t :title (or (get-in e [:title (keyword locale)]) (:title t)))
    t))

(defn- listed [who & [locale]]
  (let [sh (delay (shipped))
        onto (delay (into {} (for [{:keys [id ontology]} (graphs/list-graphs)] [id (if (map? ontology) (:graph ontology) ontology)])))
        shipped-of #(get @sh (get @onto %))]
    (mapv #(retitled locale shipped-of (assoc (dissoc % :owner :seen) :watchable (boolean (and (= "query" (:kind %)) (:graph %) (not (graphs/demo? (:graph %)))))))
          (ordered (:id who)))))

(defn api
  "POST /api/home {op …} as `who` {:id :name :roles} — the signed-in person,
   or with sign-in off the author the body names. `visible?` a graph id → may
   they view it; `may-watch` gid → nil or [status why] (the watches op's
   roles). → [status body]."
  [who {:keys [op id tile] :as b} visible? may-watch]
  (let [owner (:id who)
        mine (when id (one owner id))
        gone [404 {:error (str "no tile " id)}]]
    (case (some-> op name)
      "list" (do (first-visit! who (:locale b)) [200 {:tiles (listed who (:locale b))}])
      "add" (let [_ (first-visit! who (:locale b))
                  t (merge {:display nil} (select-keys tile [:kind :title :graph :query :view-id :display :size :made-by]))]
              (or (problem t who)
                  (when (>= (count (ordered owner)) per-person) [409 {:error (str "at most " per-person " tiles")}])
                  (let [nid (insert! owner t)]
                    (set-order! owner (conj (mapv :id (ordered owner)) nid))
                    [200 (some #(when (= nid (:id %)) %) (listed who (:locale b)))])))
      "update" (if-not mine gone
                 (let [t (merge mine (select-keys b [:title :query :display :size]))
                       new-query? (and (contains? b :query) (not= (:query b) (:query mine)))]
                   (or (problem t who)
                       (do (x! "UPDATE tiles SET title=?, query=?, display=?, size=?, history=?, updated=? WHERE id=?"
                               (not-empty (:title t)) (:query t) (:display t) (:size t)
                               (json/write-str (if new-query? (vec (take history-depth (cons (:query mine) (:history mine)))) (:history mine)))
                               (System/currentTimeMillis) id)
                           [200 (some #(when (= id (:id %)) %) (listed who (:locale b)))]))))
      ;; the query before the last change back (the history one shorter)
      "undo" (cond (not mine) gone
                   (empty? (:history mine)) [409 {:error "nothing to undo"}]
                   :else (do (x! "UPDATE tiles SET query=?, history=?, updated=? WHERE id=?"
                                 (first (:history mine)) (json/write-str (vec (rest (:history mine)))) (System/currentTimeMillis) id)
                             [200 (some #(when (= id (:id %)) %) (listed who (:locale b)))]))
      ;; an ordinary watch on the tile's query (loretile.server.watches, kind tile)
      "watch" (cond
                (not mine) gone
                (not= "query" (:kind mine)) (refused "only a query tile is watched")
                (and (:on b) (:watch mine)) [200 (some #(when (= id (:id %)) %) (listed who (:locale b)))]
                (:on b) (or (may-watch (:graph mine))
                            (let [[st w] (watches/watch! (:graph mine) {:kind "tile" :ref id :author (select-keys who [:id :name])})]
                              (if (not= 200 st)
                                [st w]
                                (let [{:keys [ids]} (scenes/run-view (:graph mine) (:query mine) {:cap scenes/scene-cap})]
                                  (x! "UPDATE tiles SET watch=?, seen=? WHERE id=?" (:id w) (json/write-str (vec ids)) id)
                                  [200 (some #(when (= id (:id %)) %) (listed who (:locale b)))]))))
                :else (do (when (:watch mine) (watches/unwatch! (:graph mine) (:watch mine)))
                          (x! "UPDATE tiles SET watch=NULL, seen=NULL WHERE id=?" id)
                          [200 (some #(when (= id (:id %)) %) (listed who (:locale b)))]))
      ;; looked at: «+N · −M» starts again from what it shows now
      "seen" (if-not mine gone
               (let [{:keys [ids]} (when (and (:watch mine) (= :ok (readable (:graph mine) who)))
                                     (scenes/run-view (:graph mine) (:query mine) {:cap scenes/scene-cap}))]
                 (when ids (x! "UPDATE tiles SET seen=? WHERE id=?" (json/write-str (vec ids)) id))
                 [200 {:seen id}]))
      "remove" (if-not mine gone
                 (do (when (:watch mine) (watches/unwatch! (:graph mine) (:watch mine)))
                     (x! "DELETE FROM tiles WHERE id=?" id)
                     (set-order! owner (remove #{id} (mapv :id (ordered owner))))
                     [200 {:removed id}]))
      "reorder" (let [have (set (map :id (ordered owner)))
                      ids (filterv have (distinct (map str (:ids b))))]
                  (if (not= (set ids) have)
                    (refused "ids: every tile of this Home, once each, in the new order")
                    (do (set-order! owner ids) [200 {:tiles (listed who (:locale b))}])))
      ;; a stored tile by its id, or one not stored yet (a card's preview, a pin)
      "run" (cond mine [200 (run mine who visible?)]
                  id gone
                  (map? tile) (let [t (select-keys tile [:kind :title :graph :query :view-id :display])]
                                (if-let [[st body] (when-not (= "query" (:kind t)) (problem t who))]
                                  [st body]
                                  [200 (if (and (= "query" (:kind t)) (not (and (string? (:query t)) (schema/graph-id? (:graph t)))))
                                         {:state "needs-fix" :problems ["a query and its graph"]}
                                         (run t who visible?))]))
                  :else (refused "run: {id} or {tile}"))
      "examples" [200 {:examples (examples who (:locale b))}]
      ;; what a query on graph `graph` may name — the editor colours and checks with it
      "vocabulary" (let [g (:graph b)]
                     (if (and (schema/graph-id? g) (= :ok (readable g who)))
                       [200 {:graph g :vocabulary (scenes/vocabulary g)}]
                       [404 {:error (str "no graph " g)}]))
      (refused "op: list | add | update | undo | watch | seen | remove | reorder | run | examples | vocabulary"))))
