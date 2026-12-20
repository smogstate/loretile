(ns loretile.server.scenes
  "Scenes and saved views (wiki/Views.md): what the map shows is a SCENE — a
   recipe of steps, replayed against the graph as it stands. The steps read
   the projection (`proj/links-from`, `proj/select-page`, the search, the
   galaxies); a recipe's answer is a window's rows (`proj/scene-json`), so a
   browser shows a scene as it shows a window.

     all {}                                       the scene is the whole graph (its first `scene-cap` topics)
     show {ids}                                   the scene is those topics
     expand {id relation? direction? depth? limit?}  + the topic and its neighbours
     path {from to max-length? max-paths? relation? directed?}  + the shortest chains between two topics
     select {type where? limit? from?}            + topics of a type whose properties match
     find {query limit? mode?}                    + the search's hits (words + meaning), why each matched
     galaxy {hub border?}                         + a galaxy's members and its border
     cycles {relation? limit?}                    + the topics on a directed cycle, biggest first
     hide {ids? type?}                            − those topics, or those of a type
     query {text}                                 + the nodes a QUERY returns (loretile.query: a read-only subset of
                                                  Cypher / GQL with CALL galaxy | find | cycles, checked against the
                                                  ontology; its plan turned into SQL by loretile.server.query-sql) —
                                                  a view of one query IS that query; the star system is one
     filter {where limit? from?}                  the topics matching a filter's text (loretile.filter, checked
                                                  against the ontology): first, a page of the graph's, by title;
                                                  after other steps, those of the scene
     unreviewed {type? limit? from?}              the topics no person reviewed (fold/reviewed?): first, a page
                                                  of the graph's, by title; after other steps, the scene's own
     conversations {limit? from?}                 the topics an open conversation is on (a link's ends, material's
                                                  topic), the latest activity first: the same way; `questions`
                                                  (saved before 2026-12-16) reads as it
   A SAVED VIEW is a recipe with a title, kept in the `views` table beside the
   graph (loretile.server.events) — never in its events: a way of looking, not
   knowledge. No sign-in yet: `owner` is the name a client states; a personal
   view is only UNLISTED for others (anyone with its id reads it)."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [malli.core :as m]
            [malli.error :as me]
            [loretile.query :as query]
            [loretile.server.query-sql :as qsql]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.graph-tools :as gt]
            [loretile.server.conversations :as conversations]
            [loretile.server.graphs :as graphs]
            [loretile.server.projection :as proj]))

(def scene-cap
  "At most this many topics in a scene: the browser's window (`graphs/window-limit`)."
  graphs/window-limit)

(def visit-cap
  "A path's search gives up past this many topics visited (both sides): on a
   graph of a million topics two far-apart ones must not walk all of it."
  200000)

;; --- the recipe ----------------------------------------------------------------------

(def ^:private id-s [:string {:min 1 :max 512}])
(def ^:private lim [:int {:min 1 :max scene-cap}])
(def ^:private scalar [:or :string number? :boolean])
(def ^:private field [:re {:error/message "a property name without a double quote"} #"^[^\"]{1,128}$"])

(def step-schema
  "One step of a recipe (the ns docstring), keys as in JSON; closed — a
   misspelt key is refused, not ignored, so a stored view always replays."
  [:multi {:dispatch :step}
   ["all" [:map {:closed true} [:step :string]]]
   ["show" [:map {:closed true} [:step :string] [:ids [:vector {:min 1 :max scene-cap} id-s]]]]
   ["expand" [:map {:closed true} [:step :string] [:id id-s] [:relation {:optional true} id-s]
              [:direction {:optional true} [:enum "out" "in" "both"]] [:depth {:optional true} [:int {:min 1 :max 3}]]
              [:limit {:optional true} lim]]]
   ["path" [:map {:closed true} [:step :string] [:from id-s] [:to id-s] [:max-length {:optional true} [:int {:min 1 :max 12}]]
            [:max-paths {:optional true} [:int {:min 1 :max 10}]] [:relation {:optional true} id-s] [:directed {:optional true} :boolean]]]
   ["select" [:map {:closed true} [:step :string] [:type id-s]
              [:where {:optional true} [:map-of field [:or scalar [:vector {:min 1 :max 100} scalar]
                                                       [:map {:closed true} [:min {:optional true} scalar] [:max {:optional true} scalar]]]]]
              [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   ["find" [:map {:closed true} [:step :string] [:query [:string {:min 1 :max 500}]] [:limit {:optional true} [:int {:min 1 :max 200}]]
            [:mode {:optional true} [:enum "hybrid" "semantic" "verbatim"]]]]
   ["galaxy" [:map {:closed true} [:step :string] [:hub id-s] [:border {:optional true} :boolean]]]
   ["cycles" [:map {:closed true} [:step :string] [:relation {:optional true} id-s] [:limit {:optional true} lim]]]
   ["hide" [:map {:closed true} [:step :string] [:ids {:optional true} [:vector {:max scene-cap} id-s]] [:type {:optional true} id-s]]]
   ["query" [:map {:closed true} [:step :string]
             [:text [:and [:string {:min 1 :max query/max-length}]
                     [:fn {:error/fn (fn [{:keys [value]} _] (:msg (first (:problems (query/parse value)))))} #(nil? (:problems (query/parse %)))]]]]]
   ["filter" [:map {:closed true} [:step :string]
              [:where [:and [:string {:min 1 :max query/max-length}]
                       [:fn {:error/fn (fn [{:keys [value]} _] (:msg (first (:problems (query/parse-filter value)))))} #(nil? (:problems (query/parse-filter %)))]]]
              [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   ["unreviewed" [:map {:closed true} [:step :string] [:type {:optional true} id-s] [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   ["conversations" [:map {:closed true} [:step :string] [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   ["questions" [:map {:closed true} [:step :string] [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   [::m/default [:map [:step [:enum "all" "show" "expand" "path" "select" "find" "galaxy" "cycles" "hide" "query" "filter" "unreviewed" "conversations" "questions"]]]]])

(def recipe-schema [:vector {:min 1 :max 50} step-schema])

(defn- kw->s [x] (if (keyword? x) (subs (str x) 1) x))

(defn normalize
  "A step as JSON or EDN sent it → as `step-schema` reads it: names as
   strings (an EDN :expand, a JSON key turned keyword), lists as vectors."
  [step]
  (if-not (map? step)
    step
    (cond-> (reduce (fn [s k] (if (contains? s k) (update s k kw->s) s)) step [:step :direction :mode :relation :type])
      (sequential? (:ids step)) (update :ids vec)
      (map? (:where step)) (update :where #(into {} (map (fn [[k v]] [(kw->s k) (if (sequential? v) (vec v) v)])) %)))))

(defn checked
  "`recipe` normalized → [recipe nil], or [nil problems] (malli's, humanized)."
  [recipe]
  (let [r (if (sequential? recipe) (mapv normalize recipe) recipe)]
    (if-let [e (m/explain recipe-schema r)] [nil (me/humanize e)] [r nil])))

;; --- the steps -------------------------------------------------------------------------
;; each → {:ids [topic …] :info {…}}: its own topics (hide: the scene left)

(defn- reading [gid f] (graphs/read-graph gid (fn [db _] (f db))))

(defn- missing [db gid ids] (not-empty (vec (remove (proj/topics-of db gid ids) (distinct ids)))))

(defn- expand
  "The topic and its neighbours, nearest first (by depth, then id): of
   `relation` only, `direction` out / in / both (default), up to `depth`
   links away (1–3), at most `limit` neighbours (default `proj/hub-cap`);
   :more when some were left out."
  [db gid {:keys [id relation direction depth limit]}]
  (let [dir (or direction "both") depth (or depth 1) limit (or limit proj/hub-cap)]
    (if-let [m (missing db gid [id])]
      {:ids [] :info {:missing m}}
      (loop [out [id] seen #{id} frontier [id] d 0 more false]
        (if (or (= d depth) (empty? frontier) (>= (dec (count out)) limit))
          {:ids out :info {:shown (dec (count out)) :more more}}
          (let [cand (->> (proj/links-from db gid frontier relation dir visit-cap) (map second) (remove seen) distinct sort vec)
                cand (filterv (proj/topics-of db gid cand) cand)
                room (- (inc limit) (count out))
                nxt (vec (take room cand))]
            (recur (into out nxt) (into seen cand) nxt (inc d) (or more (> (count cand) room)))))))))

(defn- layer
  "One breadth-first layer from `frontier`: {neighbour #{parents}} of the
   neighbours not in `seen`, sorted."
  [db gid frontier rel dir seen]
  (reduce (fn [m [a b]] (if (or (contains? seen b) (= a b)) m (update m b (fnil conj (sorted-set)) a)))
          (sorted-map) (proj/links-from db gid frontier rel dir visit-cap)))

(defn- walks
  "Every chain from the root to `node` through `par` (node → parents; the
   root has none), lazily."
  [par node]
  (let [ps (get par node)]
    (if (empty? ps) [[node]] (for [p ps w (walks par p)] (conj w node)))))

(defn- path
  "The shortest chains between topics `from` and `to`: a breadth-first search
   from both ends at once (the smaller frontier grows), over current accepted
   links (grounded-in aside; `relation` only, when given), direction ignored
   unless `directed` (then from → to). {:paths [[id …] …] — at most
   `max-paths` (3), all of the shortest length — :length :visited}, or no
   paths and :reason: none within `max-length` links (6), or `visit-cap` topics
   visited."
  [db gid {:keys [from to max-length max-paths relation directed]}]
  (let [max-length (or max-length 6) max-paths (or max-paths 3)]
    (if-let [m (missing db gid [from to])]
      {:ids [] :info {:paths [] :missing m}}
      (if (= from to)
        {:ids [from] :info {:paths [[from]] :length 0 :visited 1}}
        (loop [a {:par {from #{}} :dist {from 0} :frontier [from] :d 0}
               b {:par {to #{}} :dist {to 0} :frontier [to] :d 0}]
          (let [visited (+ (count (:dist a)) (count (:dist b)))
                none (fn [reason] {:ids [] :info {:paths [] :visited visited :reason reason}})]
            (cond
              (or (empty? (:frontier a)) (empty? (:frontier b)) (>= (+ (:d a) (:d b)) max-length))
              (none (str "no path within " max-length " links"))
              (> visited visit-cap) (none (str "gave up after visiting " visited " topics"))
              :else
              (let [a? (<= (count (:frontier a)) (count (:frontier b)))
                    [s o] (if a? [a b] [b a])
                    new (layer db gid (:frontier s) relation (cond (not directed) "both" a? "out" :else "in") (:dist s))
                    d (inc (:d s))
                    s (-> s (update :par merge new) (update :dist into (map #(vector % d) (keys new)))
                          (assoc :frontier (vec (keys new)) :d d))
                    meet (keep (fn [x] (when-let [od (get (:dist o) x)] [(+ d od) x])) (keys new))]
                (if (seq meet)
                  (let [len (apply min (map first meet))
                        [pa pb] (if a? [(:par s) (:par o)] [(:par o) (:par s)])
                        paths (vec (take max-paths (for [[l x] (sort meet) :when (= l len)
                                                         up (walks pa x) down (walks pb x)]
                                                     (into up (rest (reverse down))))))]
                    {:ids (vec (distinct (apply concat paths)))
                     :info {:paths paths :length len :visited (+ (count (:dist s)) (count (:dist o)))}})
                  (if a? (recur s o) (recur o s)))))))))))

(defn- select
  "Topics of `type` whose properties match `where`, by title: a page of
   `limit` (200) from `from`; :total, and :next while there are more."
  [db gid {:keys [type where limit from]}]
  (let [limit (or limit 200) from (or from 0)
        {:keys [ids total]} (proj/select-page db gid type where from limit)
        end (+ from (count ids))]
    {:ids ids :info (cond-> {:total total} (< end total) (assoc :next end))}))

(defn- find-step
  "The search's hits (`graphs/search-why`: words and, with vectors, meaning)
   as topics — a hit on material counts for its topic — best first, each with
   why it matched; :meaning false when only words were searched (no model,
   or no vectors yet)."
  [gid {:keys [query limit mode]}]
  (let [{:keys [hits meaning]} (graphs/search-why gid query (or limit 20) mode true)
        topic (fn [[id class _ _ parent]] (if (= "concepts" class) id parent))
        t (reading gid #(proj/topics-of % gid (keep topic hits)))
        by (reduce (fn [acc h] (let [id (topic h)]
                                 (if (or (not (t id)) (some #(= id (first %)) acc)) acc (conj acc [id (peek h)]))))
                   [] hits)]
    {:ids (mapv first by) :info {:hits by :meaning meaning}}))

(defn- galaxy-step
  "Galaxy of topic `hub` (as the galaxies stand now): its members, most
   linked first, and — unless `border` is false — its border, the topics
   outside linked to it, by their galaxy; the members cut so both fit `scene-cap`."
  [gid {:keys [hub border]}]
  (if-let [g (graphs/galaxy gid {:hub hub})]
    (let [bs (when-not (false? border) (:border g))
          bids (mapcat #(map first (:topics %)) bs)
          ms (take (max 0 (- scene-cap (count bids))) (map first (:members g)))]
      {:ids (vec (distinct (concat ms bids)))
       :info {:galaxy (:id g) :name (:name g) :total (:total g) :shown (count ms)
              :border (mapv (fn [b] {:galaxy (:galaxy b) :name (:name b) :total (:total b) :links (:links b) :ids (mapv first (:topics b))}) bs)}})
    {:ids [] :info {:missing [hub]}}))

(defn cycles-of
  "`graph-tools/cycles` over graph `gid` as the projection holds it: its
   topic ids (sorted here, as the fold's are), then its current accepted
   links (grounded-in aside; `relation` only, when given) streamed in
   (from, relation, to) order — no row kept, only the ids and int arrays.
   The stdio server's answer over the same graph is the same, byte for byte."
  [gid relation limit]
  (reading gid
           (fn [db]
             (let [ids (java.util.ArrayList.)]
               (proj/each-row! db (fn [^java.sql.ResultSet rs] (.add ids (.getString rs 1)))
                               "SELECT id FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL" gid)
               (gt/cycles (sort ids)
                          (reify clojure.lang.IReduceInit
                            (reduce [_ f init]
                              (let [acc (volatile! init)]
                                ;; ponytail: a reduced acc stops f, not the stream (past the 5M-link cap the rest is read and skipped)
                                (apply proj/each-row! db (fn [^java.sql.ResultSet rs]
                                                           (when-not (reduced? @acc) (vswap! acc f [(.getString rs 1) (.getString rs 2)])))
                                       (str "SELECT \"from\", \"to\" FROM edges WHERE graph=? AND to_seq IS NULL AND status='accepted'"
                                            (if relation " AND type=?" " AND type<>'grounded-in'") " ORDER BY \"from\", type, \"to\"")
                                       (if relation [gid relation] [gid]))
                                (unreduced @acc))))
                          limit)))))

(defn- cycles-step
  "`cycles-of` as a step: the topics, component after component; :cycles each
   component's topics (in the scene), :count components, :topics on them."
  [gid {:keys [relation limit]}]
  (let [{:keys [cycles truncated? partial?] :as r} (cycles-of gid relation (or limit scene-cap))]
    {:ids (vec (apply concat cycles))
     :info (cond-> (select-keys r [:cycles :count :topics]) truncated? (assoc :truncated true) partial? (assoc :partial true))}))

(defn- unreviewed
  "The topics no person reviewed (of `type`, when given): as the first step
   (`scene` nil), a page of the graph's — `limit` (200) from `from`, by
   title; :total, and :next while there are more — else those of the scene so far."
  [db gid {:keys [type limit from]} scene]
  (if (nil? scene)
    (let [limit (or limit 200) from (or from 0)
          {:keys [ids total]} (proj/unreviewed-page db gid type from limit)
          end (+ from (count ids))]
      {:ids ids :info (cond-> {:total total} (< end total) (assoc :next end))})
    (let [ids (filterv (proj/unreviewed-of db gid scene type) scene)]
      {:ids ids :info {:total (count ids)}})))

(def query-ms "A query's or a filter's time on the database, at most." 3000)

(defn- person-rows
  "The rows of a statement a person wrote, on graph `gid`: the graph caught
   up under ITS lock (its projection current), then the statement run
   OUTSIDE it, on the read-only connection (`proj/rows-within`) — a 3 s
   query never makes a write to the graph wait (WAL: it reads the last
   committed state)."
  [gid sql params]
  (graphs/read-graph gid (fn [_ _] nil))
  (proj/rows-within @graphs/db query-ms sql params))

(defn vocabulary
  "What a query or a filter on graph `gid` may name: its ontology's types,
   relations and fields (loretile.query)."
  [gid]
  (query/vocabulary (fold/profile (or (graphs/heads gid) fold/empty-kg))))

(defn- why
  "Problems of a query or filter as the browser words them: [{:key :args}]
   (the English beside them in :problems)."
  [ps]
  (mapv #(select-keys % [:key :args]) ps))

(defn- filtered
  "The topics matching the filter's text `where` — a condition on one node in
   the query language (`query/check-filter`: «MATCH (n) WHERE …»), checked
   against the graph's ontology as it stands and run as its plan: as the
   first step (`scene` nil) a page of the graph's, by title, and how many
   there are; after other steps, those of the scene. A filter the ontology no
   longer answers (a type or field gone) matches nothing and says why."
  [gid {:keys [where limit from]} scene]
  (let [{:keys [plan problems]} (query/check-filter where (vocabulary gid))
        run (fn [p opts] (let [{:keys [sql params]} (qsql/statement p gid opts)]
                           (person-rows gid sql params)))]
    (cond
      problems {:ids [] :info {:total 0 :problems (mapv :msg problems) :why (why problems)}}
      (nil? scene) (let [limit (or limit scene-cap) from (or from 0)
                         ids (mapv first (run (assoc plan :limit limit :skip from) {}))
                         ;; how many in all: the same plan, counted
                         total (ffirst (run (assoc plan :return {:columns [{:expr [:agg "count" false nil] :name "n"}]} :order [] :limit nil :skip nil) {}))
                         end (+ from (count ids))]
                     {:ids ids :info (cond-> {:total total} (< end total) (assoc :next end))})
      :else (let [in (set (mapv first (run plan {:within [["n" scene]] :rows (count scene)})))
                  ids (filterv in scene)]
              {:ids ids :info {:total (count ids)}}))))

(defn- conversed
  "The topics an open conversation is on (`conversations/node-ids`, the
   latest activity first): as the first step (`scene` nil), a page of the
   graph's (`unreviewed`'s way); after other steps, those of the scene so far."
  [db gid {:keys [limit from]} scene]
  (let [on (conversations/node-ids gid)
        live (proj/topics-of db gid on)]
    (if (nil? scene)
      (let [limit (or limit 200) from (or from 0)
            all (filterv live on)
            end (min (count all) (+ from limit))]
        {:ids (subvec all (min from end) end) :info (cond-> {:total (count all)} (< end (count all)) (assoc :next end))})
      (let [ids (filterv live scene)]
        {:ids ids :info {:total (count ids)}}))))

(defn- call!
  "A query's CALL on graph `gid` → {:ids :info}: the graph's own algorithms
   (loretile.query/procedures), the same as their steps."
  [gid {:keys [proc args]}]
  (case proc
    "galaxy" (galaxy-step gid {:hub (first args) :border (if (some? (second args)) (second args) true)})
    "find" (find-step gid {:query (first args) :limit (some-> (second args) long (max 1) (min 200))})
    "cycles" (cycles-step gid {:relation (first args)})))

(defn run-query
  "Query `text` on graph `gid` as it stands: checked against its ontology,
   its CALLs run (their nodes, in their order, what the query goes on from),
   planned, run as ONE SQL statement under the graph's lock → {:ids (in the
   order met, once each, at most `scene-cap`) :info {:total :rows :more? —
   its LIMIT reached; :cycles / :galaxy … what a lone CALL found}} or {:ids []
   :info {:problems [msg …]}} — a text the ontology does not answer, a CALL
   that found no such node, or one that ran too long, finds nothing and says why."
  [gid text & [{:keys [cap] :or {cap scene-cap}}]]
  (let [{:keys [plan problems]} (query/check text (query/vocabulary (fold/profile (or (graphs/heads gid) fold/empty-kg))))]
    (if problems
      {:ids [] :info {:total 0 :problems (mapv :msg problems) :why (why problems)}}
      (let [called (mapv #(call! gid %) (:calls plan))
            missing (seq (mapcat #(get-in % [:info :missing]) called))]
        (if missing
          {:ids [] :info {:total 0 :problems [(str "no node «" (first missing) "»")]}}
          (let [row-cap (* 5 cap)
                {:keys [sql params cols table]} (qsql/statement plan gid {:rows row-cap
                                                                    :within (mapv (fn [c r] [(:var c) (:ids r)]) (:calls plan) called)})
                lone (when (and (= 1 (count called)) (empty? (:rels plan))) (:info (first called)))]
            (try
              (if table
                ;; a TABLE (counts, fields): its rows, and the nodes it names on the map
                (let [t (qsql/table table (person-rows gid sql params))
                      ids (qsql/table-ids t)]
                  {:ids (vec (take cap ids))
                   :info (cond-> {:total (count (:rows t)) :table t}
                           (and (:limit plan) (>= (count (:rows t)) (:limit plan))) (assoc :more true))})
              (let [rows (person-rows gid sql params)
                    ids (qsql/ids cols rows)]
                {:ids (vec (take cap ids))
                 :info (cond-> (merge (select-keys lone [:cycles :count :topics :galaxy :name :border :hits :meaning])
                                      {:total (count ids) :rows (count rows)})
                         ;; cut: more nodes than the cap, or the rows ran out before the plan did
                         (or (> (count ids) cap) (and (nil? (:limit plan)) (>= (count rows) row-cap))) (assoc :truncated true)
                         (and (:limit plan) (>= (count rows) (:limit plan))) (assoc :more true))}))
              (catch clojure.lang.ExceptionInfo e
                (if (:timeout (ex-data e))
                  {:ids [] :info {:total 0 :problems [(str (ex-message e) ": narrow it — a type, a field's value, a shorter range")]}}
                  (throw e))))))))))

(defn compare-at
  "What query `text` (a FILTER's with `filter?`) shows now against what it
   showed on graph `gid` AS RECORDED at time `at` (ms; `graphs/seq-at`: what
   the graph had taken in by then, not what was true then) —
   the same plan run at that version and at the head → {:seq :head :then n
   :now n :added [[id title]] :removed [[id title]] :changed [[id title]]}
   (changed: in both, its content written since), or, for a TABLE, {:seq
   :head :then-table :now-table}; or {:problems [msg …]}. A CALL is refused:
   the graph's algorithms read the graph only as it is now."
  [gid {:keys [text filter? at]}]
  (let [voc (vocabulary gid)
        {:keys [plan problems]} (if filter? (query/check-filter (str text) voc) (query/check (str text) voc))]
    (cond
      problems {:problems (mapv :msg problems) :why (why problems)}
      (seq (:calls plan)) {:problems ["CALL reads the graph as it is now: a query with CALL is not compared"]}
      (not (number? at)) {:problems ["at: a time (ms)"]}
      :else
      (let [n (graphs/seq-at gid (long at)) head (graphs/head gid)
            run (fn [opts] (let [{:keys [sql params cols table]} (qsql/statement plan gid (assoc opts :rows (* 5 scene-cap)))
                                 rows (person-rows gid sql params)]
                             (if table (qsql/table table rows) (qsql/ids cols rows))))]
        (try
          (if (:columns (:return plan))
            {:seq n :head head :then-table (run {:as-of n}) :now-table (run {})}
            (let [then (run {:as-of n}) now (run {})
                  was (set then) is (set now)
                  added (filterv (complement was) now)
                  removed (filterv (complement is) then)
                  both (filterv was now)
                  {:keys [changed now-titles then-titles]}
                  (reading gid (fn [db] {:changed (let [written (vec (proj/changed-since db gid both n))
                                                        then-data (proj/data-at db gid written n)
                                                        now-data (proj/data-at db gid written nil)
                                                        read-node #(some-> % json/read-str gs/decode)]
                                                    ;; changed in what it SAYS — not a review mark, a stamp or a colour
                                                    (set (filter #(fold/content-changed? (read-node (then-data %)) (read-node (now-data %))) written)))
                                         :now-titles (into {} (for [[id _ t] (proj/rows-of db gid (concat added both))] [id t]))
                                         :then-titles (proj/titles-at db gid removed n)}))]
              {:seq n :head head :then (count then) :now (count now)
               :added (mapv (fn [id] [id (get now-titles id id)]) added)
               :removed (mapv (fn [id] [id (get then-titles id id)]) removed)
               :changed (vec (for [id both :when (changed id)] [id (get now-titles id id)]))}))
          (catch clojure.lang.ExceptionInfo e
            (if (:timeout (ex-data e)) {:problems [(ex-message e)]} (throw e))))))))

(defn run-step
  "One step on graph `gid` with the scene so far (`scene`: topic ids; nil
   before the first step) → {:ids :info}. `cap`: the most nodes a step that
   reads the whole graph (all, query, filter) answers — `scene-cap` for the
   map; more for a watch or an action, which need the COMPLETE result."
  ([gid st scene] (run-step gid st scene scene-cap))
  ([gid {:keys [step] :as st} scene cap]
  (case step
    ;; «everything but …»: the whole graph, then hides; a graph past the cap is cut (:total)
    "all" (reading gid #(let [{:keys [ids total]} (proj/some-topics % gid cap)] {:ids ids :info (cond-> {:total total} (> total cap) (assoc :truncated true))}))
    "show" (reading gid (fn [db] (let [t (proj/topics-of db gid (:ids st))]
                                {:ids (filterv t (distinct (:ids st))) :info (if-let [m (missing db gid (:ids st))] {:missing m} {})})))
    "expand" (reading gid #(expand % gid st))
    "path" (reading gid #(path % gid st))
    "select" (reading gid #(select % gid st))
    "find" (find-step gid st)
    "galaxy" (galaxy-step gid st)
    "cycles" (cycles-step gid st)
    "query" (run-query gid (:text st) {:cap cap})
    "filter" (filtered gid (update st :limit #(or % cap)) scene)
    "unreviewed" (reading gid #(unreviewed % gid st scene))
    ("conversations" "questions") (reading gid #(conversed % gid st scene))
    "hide" (let [gone (into (set (:ids st)) (when (:type st) (reading gid #(proj/of-kind % gid scene (:type st)))))]
             {:ids (filterv (complement gone) scene) :info {:hidden (- (count scene) (count (remove gone scene)))}}))))

(defn replay
  "A checked recipe's steps in order on graph `gid` → {:ids [topic …] :steps
   [info …] :truncated n?}: `all` and `show` make the scene, `hide`,
   `filter`, `unreviewed` and `conversations` take from it (first: make it), every
   other step adds its topics after those already shown. At most `cap`
   topics (`scene-cap` unless given; :truncated: how many there were, or
   true when a step was itself cut at the cap)."
  ([gid recipe] (replay gid recipe {}))
  ([gid recipe {:keys [cap] :or {cap scene-cap}}]
  (let [{:keys [ids] :as r}
        (reduce (fn [{:keys [ids] :as acc} st]
                  (let [{new :ids info :info} (run-step gid st (when (seq (:steps acc)) ids) cap)
                        shown (set ids)]
                    (-> acc
                        (assoc :ids (if (#{"all" "show" "hide" "filter" "unreviewed" "conversations" "questions"} (:step st)) new (into ids (remove shown) new)))
                        (update :steps conj (assoc info :step (:step st))))))
                {:ids [] :steps []} recipe)]
    (cond-> (assoc r :ids (vec (take cap ids)))
      (> (count ids) cap) (assoc :truncated (count ids))
      (some :truncated (:steps r)) (update :truncated #(or % true))))))

(defn result
  "The COMPLETE result of `recipe` on graph `gid`, up to `cap` nodes — what a
   watch compares and an action writes to, never the map's 2 000 → {:ids
   :truncated?} or {:problems [msg …]} (a step that no longer reads or finds
   nothing for a reason)."
  [gid recipe cap]
  (let [[r problems] (checked recipe)]
    (if problems
      {:problems [(pr-str problems)]}
      (let [{:keys [ids steps truncated]} (replay gid r {:cap cap})
            ps (seq (mapcat :problems steps))
            ;; worded by the browser only when every step's problems came with theirs
            why (when (every? #(= (count (:problems %)) (count (:why %))) steps) (seq (mapcat :why steps)))]
        (if ps (cond-> {:problems (vec ps)} why (assoc :why (vec why))) (cond-> {:ids ids} truncated (assoc :truncated true)))))))

(def act-cap "The most nodes one action on a view's results changes (one change; Undo takes it back whole)." 5000)

(defn check-change
  "Change `ops` by `actor` judged on graph `gid` as it stands — every problem
   the guard would refuse it for (`fold/every-problem`), nothing written → {:problems
   [{:error :detail :op?}]}: what an action on a view's results shows before
   it asks to write."
  [gid ops actor]
  (if-not (and (vector? ops) (<= 1 (count ops) act-cap))
    {:problems [{:error :invalid-schema :detail {:ops [(str "1 to " act-cap " ops")]}}]}
    (let [e {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor (str actor) :ev/ts (System/currentTimeMillis) :ev/type :change :ops ops}]
      (or (graphs/with-reader gid #(select-keys (fold/every-problem % e []) [:problems]))
          {:problems [{:error :missing :detail gid}]}))))

(defn scene-json
  "A replayed scene (`replay`) as the browser applies it: a window's rows of
   its topics plus \"scene\" {ids steps truncated? hidden} (`proj/scene-json`)."
  [gid {:keys [ids] :as scene}]
  (graphs/read-graph gid (fn [db _] (proj/scene-json db gid ids (dissoc scene :ids)))))

(defn scene-text
  "A replayed scene as text for an agent (MCP): its topics, the links among
   them, how many lead out, and what each step found."
  [gid {:keys [ids steps truncated]}]
  (let [{:keys [hidden] :as rows} (graphs/read-graph gid (fn [db _] (proj/window-rows db gid ids 0)))
        kg (fold/with-indexes (gs/rows->kg rows))
        title #(or (get-in kg [:concepts % :title]) %)
        named #(str (title %) " (" % ")")
        cap 300]
    (str/join
     "\n"
     (concat
      [(str (count ids) " topics in the scene" (when truncated (str " (the first " (count ids) " of " truncated ")")) ":")]
      (for [id (take cap ids) :let [c (get-in kg [:concepts id])]]
        (str "- " (named id) (when (:kind c) (str " [" (name (:kind c)) "]"))
             (when-let [h (get hidden id)] (str " · " h " more links outside the scene"))))
      (when (> (count ids) cap) [(str "… " (- (count ids) cap) " more")])
      (when (seq ids) ["Links among them:" (let [e (gt/list-edges kg nil nil cap)] (if (str/blank? e) "(none)" e))])
      (for [{:keys [step] :as s} steps]
        (str step ": "
             (str/join "; " (remove nil?
                                    [(when-let [m (:missing s)] (str "not found: " (str/join ", " m)))
                                     (when (= "path" step)
                                       (if (seq (:paths s))
                                         (str "shortest chains (" (:length s) (if (= 1 (:length s)) " link" " links") "): "
                                              (str/join " | " (for [p (:paths s)] (str/join " → " (map named p)))))
                                         (:reason s)))
                                     (when (:more s) "more neighbours than shown")
                                     (when (:total s) (str (:total s) " in all" (when (:next s) (str ", the next page from " (:next s)))))
                                     (when (= "find" step)
                                       (str (if (:meaning s) "words and meaning" "words only (no vectors)") ": "
                                            (str/join ", " (for [[id why] (:hits s)] (str (named id) " — " why)))))
                                     (when (= "galaxy" step)
                                       (str (:name s) (when (seq (:border s)) (str "; border: " (str/join ", " (for [b (:border s)] (str (or (:name b) (:galaxy b)) " · " (:total b))))))))
                                     (when (= "cycles" step) (gt/cycles-text title (assoc s :truncated? (:truncated s) :partial? (:partial s))))
                                     (when-let [{:keys [columns rows]} (:table s)]
                                       (str "a table, " (count rows) " row" (when (not= 1 (count rows)) "s") ":\n" (str/join " | " columns) "\n"
                                            (str/join "\n" (for [r (take 100 rows)]
                                                             (str/join " | " (map #(if (map? %) (str (:title %) " (" (:id %) ")") (str %)) r))))))
                                     (when (seq (:problems s)) (str (if (= "query" step) "the query found nothing: " "the filter does not fit the ontology: ") (str/join "; " (:problems s))))
                                     (when (:hidden s) (str (:hidden s) " hidden"))]))))))))

;; --- saved views -------------------------------------------------------------------------

(defn- db [] (graphs/event-store) @graphs/db)   ; the store made: its `views` table with it
(defn- q [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/rows d sql ps))))
(defn- x! [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/exec! d sql ps))))

(def ^:private cols "id, graph, title, prompt, recipe, owner, pinned, created, changed")

(defn- ->view [[id graph title prompt recipe owner pinned created changed]]
  {:id id :graph graph :title title :prompt prompt :recipe (json/read-str recipe :key-fn keyword)
   :owner owner :pinned (= 1 pinned) :created created :changed changed})

(defn saved-view "One saved view by its id, or nil." [id]
  (some-> (first (q (str "SELECT " cols " FROM views WHERE id=?") (str id))) ->view))

(defn views
  "Graph `gid`'s views `owner` sees listed: every pinned one, and its own — a
   client with no name sees the views saved with none (2026-12-03: saved with
   no name in Settings, a view was stored owner NULL and never listed)."
  [gid owner]
  (mapv ->view (q (str "SELECT " cols " FROM views WHERE graph=? AND (pinned=1 OR owner IS ?) ORDER BY pinned DESC, changed DESC, id")
                  gid (not-empty (str owner)))))

(def ^:private view-schema
  [:map [:id {:optional true} [:fn {:error/message "letters, digits, . _ - (at most 128)"} graphs/valid-id?]]
   [:title [:string {:min 1 :max 200}]] [:prompt {:optional true} [:maybe [:string {:max 4000}]]]
   [:recipe recipe-schema] [:pinned {:optional true} :boolean] [:owner {:optional true} [:maybe [:string {:max 100}]]]])

(defn save!
  "Create or update a view of graph `gid` → [status view-or-{:error}]. An id
   already taken by another graph's view: 409. Its owner stays who made it."
  [gid view]
  (let [v (cond-> view (sequential? (:recipe view)) (update :recipe #(mapv normalize %)))]
    (if-let [p (some-> (m/explain view-schema v) me/humanize)]
      [400 {:error "not a view: {title, recipe [steps], prompt?, pinned?, owner?, id?}" :problems p}]
      (let [old (when (:id v) (saved-view (:id v)))
            now (System/currentTimeMillis)
            recipe (json/write-str (:recipe v))]
        (cond
          (not (graphs/exists? gid)) [404 {:error (str "no graph " gid)}]
          (and old (not= gid (:graph old))) [409 {:error (str "view " (:id v) " belongs to another graph")}]
          old (do (x! "UPDATE views SET title=?, prompt=?, recipe=?, pinned=?, changed=? WHERE id=?"
                      (:title v) (if (contains? v :prompt) (:prompt v) (:prompt old)) recipe
                      (if (if (contains? v :pinned) (:pinned v) (:pinned old)) 1 0) now (:id v))
                  [200 (saved-view (:id v))])
          :else (let [id (or (:id v) (subs (str/replace (str (random-uuid)) "-" "") 0 12))]
                  (x! (str "INSERT INTO views (" cols ") VALUES (?,?,?,?,?,?,?,?,?)")
                      id gid (:title v) (:prompt v) recipe (not-empty (:owner v)) (if (:pinned v) 1 0) now now)
                  [200 (saved-view id)]))))))

(defn delete!
  "View `id` of graph `gid` gone → [status body]."
  [gid id]
  (if (pos? (x! "DELETE FROM views WHERE graph=? AND id=?" gid (str id)))
    [200 {:deleted id}]
    [404 {:error (str "no view " id " of " gid)}]))

;; --- saved filters -------------------------------------------------------------------
;; A FILTER is a named condition (loretile.filter's text), kept in the
;; `filters` table (loretile.server.events) under the ONTOLOGY of the graph it
;; was written on: every graph on that ontology lists it (a graph on none: its
;; own id). Verified against the ontology before it is stored — a filter the
;; ontology does not answer is refused with every problem.

(defn filter-scope
  "Where graph `gid`'s filters are kept: its ontology's id, else its own."
  [gid]
  (let [o (:ontology (graphs/heads gid))] (or (if (map? o) (:graph o) o) gid)))

(def ^:private fcols "id, scope, title, text, owner, created, changed")

(defn- ->filter [voc [id scope title text owner created changed]]
  (let [ps (:problems (query/check-filter text voc))]
    (cond-> {:id id :scope scope :title title :text text :owner owner :created created :changed changed}
      ;; the ontology changed under it: listed, named broken, never silently empty
      ps (assoc :problems (mapv :msg ps) :why (why ps)))))

(defn filters
  "The filters graph `gid` lists — those of its ontology — by title; each
   checked against the ontology as it stands (:problems when it no longer fits)."
  [gid]
  (let [voc (vocabulary gid)]
    (mapv #(->filter voc %) (q (str "SELECT " fcols " FROM filters WHERE scope=? ORDER BY title, id") (filter-scope gid)))))

(def ^:private filter-schema
  [:map [:id {:optional true} [:fn {:error/message "letters, digits, . _ - (at most 128)"} graphs/valid-id?]]
   [:title [:string {:min 1 :max 200}]] [:text [:string {:min 1 :max query/max-length}]]
   [:owner {:optional true} [:maybe [:string {:max 100}]]]])

(defn check-filter
  "Filter `text` against graph `gid`'s ontology → {:ok true} or {:problems [msg …]}."
  [gid text]
  (if-let [ps (:problems (query/check-filter (str text) (vocabulary gid)))] {:problems (mapv :msg ps) :why (why ps)} {:ok true}))

(defn save-filter!
  "Create or update (by its id) a filter of graph `gid`'s ontology →
   [status filter-or-{:error :problems}]: 400 when its text does not read or
   names what the ontology does not declare — nothing stored."
  [gid f]
  (if-let [p (some-> (m/explain filter-schema f) me/humanize)]
    [400 {:error "not a filter: {title, text, owner?, id?}" :problems [(pr-str p)]}]
    (let [scope (when (graphs/exists? gid) (filter-scope gid))
          voc (when scope (vocabulary gid))
          ps (when scope (:problems (query/check-filter (:text f) voc)))
          old (when (:id f) (first (q (str "SELECT " fcols " FROM filters WHERE id=?") (:id f))))
          now (System/currentTimeMillis)]
      (cond
        (nil? scope) [404 {:error (str "no graph " gid)}]
        ps [400 {:error "the filter does not fit the ontology" :problems (mapv :msg ps) :why (why ps)}]
        (and old (not= scope (second old))) [409 {:error (str "filter " (:id f) " belongs to another ontology")}]
        old (do (x! "UPDATE filters SET title=?, text=?, changed=? WHERE id=?" (:title f) (:text f) now (:id f))
                [200 (->filter voc (first (q (str "SELECT " fcols " FROM filters WHERE id=?") (:id f))))])
        :else (let [id (or (:id f) (subs (str/replace (str (random-uuid)) "-" "") 0 12))]
                (x! (str "INSERT INTO filters (" fcols ") VALUES (?,?,?,?,?,?,?)") id scope (:title f) (:text f) (not-empty (:owner f)) now now)
                [200 (->filter voc (first (q (str "SELECT " fcols " FROM filters WHERE id=?") id)))])))))

(defn delete-filter!
  "Filter `id` of graph `gid`'s ontology gone → [status body]."
  [gid id]
  (if (pos? (x! "DELETE FROM filters WHERE scope=? AND id=?" (filter-scope gid) (str id)))
    [200 {:deleted id}]
    [404 {:error (str "no filter " id)}]))
