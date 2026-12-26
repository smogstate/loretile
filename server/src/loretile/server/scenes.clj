(ns loretile.server.scenes
  "Scenes and saved views (wiki/Views.md): what the map shows is a SCENE —
   EVERY VIEW IS A QUERY (2026-12-20): one text of the graph's language
   (loretile.query), queries joined by UNION / EXCEPT / INTERSECT, run part by
   part against the graph as it stands (`run-view`); a view's answer is a
   window's rows (`proj/scene-json`), so a browser shows a scene as it shows a window.
   The STEPS a client may still send are each a part of that text
   (`query/step-text`, `checked` makes every recipe ONE query step):

     all {}                                       MATCH (n) RETURN n ORDER BY n.title, n.id
     show {ids}                                   MATCH (n) WHERE n.id IN [...] RETURN n
     expand {id relation? direction? depth? limit?}  UNION the star system (`query/star-text`)
     path {from to max-length? max-paths? relation? directed?}  UNION CALL path(from, to, …)
     select {type where? limit? from?}            UNION MATCH (n:Type) WHERE n.field = … RETURN n ORDER BY …
     find {query limit? mode?}                    UNION CALL find(words, limit, mode)
     galaxy {hub border?}                         UNION CALL galaxy(hub, border)
     cycles {relation? limit?}                    UNION CALL cycles(relation)
     window {id}                                  CALL window(id): the 2 000 nodes the map of a big graph holds there
     hide {ids? type?}                            EXCEPT MATCH (n) WHERE n.id IN [...] OR n:Type RETURN n
     query {text}                                 the text itself — a query or a whole view
     filter {where limit? from?}                  INTERSECT MATCH (n) WHERE <the filter> RETURN n (first: a page, by title)
     unreviewed {type? limit? from?}              INTERSECT MATCH (n) WHERE NOT n.reviewed RETURN n (the same way)
     conversations {limit? from?}                 INTERSECT CALL conversations() (`questions`, saved before 2026-12-16, reads as it)
   A SAVED VIEW is a recipe with a title, kept in the `views` table beside the
   graph (loretile.server.events) — never in its events: a way of looking, not
   knowledge. No sign-in yet: `owner` is the name a client states; a personal
   view is only UNLISTED for others (anyone with its id reads it)."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [malli.core :as m]
            [malli.error :as me]
            [loretile.query :as query]
            [loretile.schema :as schema]
            [loretile.server.query-sql :as qsql]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.graph-tools :as gt]
            [loretile.server.conversations :as conversations]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log passed-over]]
            [loretile.server.projection :as proj]
            [loretile.wizard :as wizard]))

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
                     [:fn {:error/fn (fn [{:keys [value]} _] (:msg (first (:problems (query/parse-view value)))))} #(nil? (:problems (query/parse-view %)))]]]]]
   ["window" [:map {:closed true} [:step :string] [:id id-s]]]
   ["filter" [:map {:closed true} [:step :string]
              [:where [:and [:string {:min 1 :max query/max-length}]
                       [:fn {:error/fn (fn [{:keys [value]} _] (:msg (first (:problems (query/parse-filter value)))))} #(nil? (:problems (query/parse-filter %)))]]]
              [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   ["unreviewed" [:map {:closed true} [:step :string] [:type {:optional true} id-s] [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   ["conversations" [:map {:closed true} [:step :string] [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   ["questions" [:map {:closed true} [:step :string] [:limit {:optional true} lim] [:from {:optional true} [:int {:min 0}]]]]
   [::m/default [:map [:step [:enum "all" "show" "expand" "path" "select" "find" "galaxy" "cycles" "hide" "query" "filter" "unreviewed" "conversations" "questions" "window"]]]]])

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
  "`recipe` normalized → [recipe nil], or [nil problems] (malli's, humanized).
   EVERY VIEW IS A QUERY (wiki/Views.md): the checked recipe is ONE query step,
   its steps written as the parts of one view (`query/view-text`) — however
   it was sent (a step, the assistant's, MCP's, a view saved before)."
  [recipe]
  (let [r (if (sequential? recipe) (mapv normalize recipe) recipe)
        ;; counted together before one is read: fifty texts of 10 KB held a core for a minute
        big (when (sequential? r) (query/too-big (str/join "\n" (filter string? (mapcat (juxt :text :where) (filter map? r))))))]
    (or (when big [nil [(:msg big)]])
        (when-let [e (m/explain recipe-schema r)] [nil (me/humanize e)])
        ;; the steps joined are judged as they will be opened: two may each read and be too many together
        (let [text (query/view-text r)]
          (if-let [ps (:problems (query/parse-view text))]
            [nil (mapv :msg ps)]
            [[{:step "query" :text text}] nil])))))

;; --- the steps -------------------------------------------------------------------------
;; each → {:ids [topic …] :info {…}}: its own topics (hide: the scene left)

(defn- reading [gid f] (graphs/read-graph gid (fn [db _] (f db))))

(defn- missing [db gid ids] (not-empty (vec (remove (proj/topics-of db gid ids) (distinct ids)))))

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

(defn- call!
  "A query's CALL on graph `gid` → {:ids :info}: the graph's own algorithms
   (loretile.query/procedures)."
  [gid {:keys [proc args]}]
  (let [[a b c d e f] args]
    (case proc
      "galaxy" (galaxy-step gid {:hub a :border (if (some? b) b true)})
      "find" (if (and c (not (#{"hybrid" "semantic" "verbatim"} c)))
               {:ids [] :info {:problems [(str "find(…): how is 'hybrid', 'semantic' or 'verbatim', not '" c "'")]}}
               (find-step gid {:query a :limit (some-> b long (max 1) (min 200)) :mode c}))
      "cycles" (cycles-step gid {:relation a})
      "path" (reading gid #(path % gid {:from a :to b :max-length (some-> c long (max 1) (min 12)) :relation (not-empty d) :directed (true? e)
                                       :max-paths (some-> f long (max 1) (min 10))}))
      "window" (reading gid #(if-let [m (missing % gid [a])]
                               {:ids [] :info {:missing m}}
                               {:ids (vec (:ids (proj/window-ids % gid a graphs/window-limit)))}))
      "conversations" (reading gid #(let [on (conversations/node-ids gid) live (proj/topics-of % gid on)]
                                      {:ids (filterv live on) :info {}})))))

(defn clock "This moment, epoch ms — what now() is when a run is not given one." [] (System/currentTimeMillis))

(defn- run-part
  "One part of a view — its checked `plan` — on graph `gid` → {:ids :info}:
   its CALLs run (their nodes, in their order, what it goes on from), then ONE
   SQL statement on the projection's read-only connection under the time
   budget. `scene` (the nodes the parts before it showed, for EXCEPT /
   INTERSECT) narrows it when it returns one node — the same answer, read only
   among them; `as-of` reads the graph as recorded then (a CALL refused: the
   graph's algorithms read it as it is now); `now` the instant now() is. {:ids (in the order met, once
   each, at most `cap`) :info {:total :rows :more? :truncated? :table?, what a
   lone CALL found}}, or {:ids [] :info {:problems}}."
  [gid plan {:keys [cap as-of scene now]}]
  (if (and as-of (seq (:calls plan)))
    {:ids [] :info {:total 0 :problems ["CALL reads the graph as it is now: a view with CALL is not compared"]}}
    (let [called (mapv #(call! gid %) (:calls plan))
          missing (seq (mapcat #(get-in % [:info :missing]) called))
          refused (seq (mapcat #(get-in % [:info :problems]) called))]
      (cond
        refused {:ids [] :info {:total 0 :problems (vec refused)}}
        missing {:ids [] :info {:total 0 :missing (vec missing) :problems [(str "no node «" (first missing) "»")]}}
        :else
        (let [row-cap (* 5 cap)
              [one & more] (get-in plan [:return :vars])
              narrowed (when (and scene one (nil? more) (contains? (:nodes plan) one) (not (get-in plan [:nodes one :call]))) [[one scene]])
              {:keys [sql params cols table]} (qsql/statement plan gid {:rows row-cap :as-of as-of :now now
                                                                        :within (into (mapv (fn [c r] [(:var c) (:ids r)]) (:calls plan) called) narrowed)})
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
                 :info (cond-> (merge (select-keys lone [:cycles :count :topics :galaxy :name :shown :border :hits :meaning :paths :length :reason :visited])
                                      {:total (count ids) :rows (count rows)})
                         ;; cut: more nodes than the cap, or the rows ran out before the plan did
                         (or (> (count ids) cap) (and (nil? (:limit plan)) (>= (count rows) row-cap))) (assoc :truncated true)
                         (and (:limit plan) (>= (count rows) (:limit plan))) (assoc :more true))}))
            (catch clojure.lang.ExceptionInfo e
              (if (:timeout (ex-data e))
                {:ids [] :info {:total 0 :problems [(str (ex-message e) ": narrow it — a type, a field's value, a shorter range")]}}
                (throw e)))))))))

(defn run-view
  "View `text` — one query, or several joined by UNION / EXCEPT / INTERSECT
   (`query/check-view`) — on graph `gid`, checked against its ontology as it
   stands, part by part, left to right: the first part's nodes, then UNION
   adds a part's nodes after them, EXCEPT takes its nodes away, INTERSECT
   keeps those among its → {:ids (at most `cap`) :steps [info …] — one per
   part — :truncated n|true?}. A text the ontology does not answer finds
   nothing and says why (its one step's :problems / :why). `opts` {:cap :as-of
   :now} — now() is ONE instant for the whole run, every part: `now`, else
   this moment (`clock`), read once here; a watch's next run reads it anew."
  [gid text & [{:keys [cap as-of now] :or {cap scene-cap}}]]
  (let [{:keys [parts problems]} (query/check-view (str text) (vocabulary gid))
        now (or now (clock))]
    (if problems
      {:ids [] :steps [{:step "query" :total 0 :problems (mapv :msg problems) :why (why problems)}]}
      (let [{:keys [ids] :as r}
            (reduce (fn [{:keys [ids] :as acc} {:keys [op plan step]}]
                      (let [{new :ids info :info} (run-part gid plan {:cap cap :as-of as-of :now now :scene (when (#{"except" "intersect"} op) ids)})
                            has (set new)
                            ;; the nodes a part names by id that the graph does not have, said
                            named (case (:step step) "show" (:ids step) "expand" [(:id step)] nil)
                            gone (when (seq named) (reading gid #(missing % gid named)))]
                        (-> acc
                            (assoc :ids (case op
                                          nil new
                                          "union" (into ids (remove (set ids)) new)
                                          "except" (filterv (complement has) ids)
                                          "intersect" (filterv has ids)))
                            (update :steps conj (cond-> (assoc info :step (:step step))
                                                  (= "except" op) (assoc :hidden (count (filter has ids)))
                                                  gone (assoc :missing gone))))))
                    {:ids [] :steps []} parts)]
        (cond-> (assoc r :ids (vec (take cap ids)))
          (> (count ids) cap) (assoc :truncated (count ids))
          (some :truncated (:steps r)) (update :truncated #(or % true)))))))

(defn holds?
  "Does FILTER `text` (a WHERE on one node `n`, `query/check-filter`) hold of
   node `id` of graph `gid` as it stands? The filter's own plan, read only
   among [id]; nil when the text does not read against the ontology."
  [gid text id]
  (let [{:keys [plan problems]} (query/check-filter (str text) (vocabulary gid))]
    (when-not problems
      (boolean (seq (:ids (run-part gid plan {:cap 1 :scene [id] :now (clock)})))))))

(defn wizard-hidden
  "Which of type `kind`'s wizard pages (loretile.wizard) on graph `gid` are
   NOT asked of form values `values` {:title :definition :props} — a node not
   yet written. Each page's show-if is its filter's plan
   (`wizard/show-if-plan`) run by THE backend (query_sql) over one row made
   from the values in the projection's shape (`graph-store/node-row`,
   `qsql/over-row`), on the read-only connection under the time budget.
   True → asked; false or unknown → not (the language's three-valued
   meaning). A page without a show-if, or one that does not read, is asked.
   → {:hidden [page name]}."
  [gid kind {:keys [title definition props]}]
  (let [p (fold/profile (or (graphs/heads gid) fold/empty-kg))
        k (some-> kind keyword)
        row (gs/node-row :concepts "wizard-values"
                         (cond-> {:kind k :status :accepted :title (some-> title str not-empty)}
                           (seq definition) (assoc :definition (str definition))
                           (map? props) (assoc :properties props)))]
    {:hidden (vec (for [pg (wizard/pages p k) :when (:where pg)
                        :let [{:keys [plan]} (wizard/show-if-plan p (:show-if pg))
                              {:keys [sql params]} (qsql/over-row (qsql/statement plan gid {:rows 1 :now (clock)}) gid row)]
                        :when (empty? (proj/rows-within @graphs/db query-ms sql params))]
                    (:name pg)))}))

(defn run-query
  "Query or view `text` on graph `gid` (`run-view`) → {:ids :info} — the info
   of its last part, every problem when it does not read."
  [gid text & [{:keys [cap] :or {cap scene-cap}}]]
  (let [{:keys [ids steps truncated]} (run-view gid text {:cap cap})]
    {:ids ids :info (cond-> (peek steps) truncated (assoc :truncated true))}))

(defn changed-in
  "Of nodes `ids` of graph `gid`, those whose CONTENT changed after event `n`
   (`fold/content-changed?` on the row then and now: what a node SAYS — not a
   review mark, a stamp or a colour) — compare's «changed», a watch's changes.
   Call inside a read of the graph (`db` its projection)."
  [db gid ids n]
  (let [written (vec (proj/changed-since db gid ids n))
        then-data (proj/data-at db gid written n)
        now-data (proj/data-at db gid written nil)
        read-node #(some-> % json/read-str gs/decode)]
    (set (filter #(fold/content-changed? (read-node (then-data %)) (read-node (now-data %))) written))))

(defn compare-at
  "What query `text` (a FILTER's with `filter?`) shows now against what it
   showed on graph `gid` AS RECORDED at time `at` (ms; `graphs/seq-at`: what
   the graph had taken in by then, not what was true then) —
   the same plan run at that version (now() = `at`: «older than 2 days» then)
   and at the head → {:seq :head :then n
   :now n :added [[id title]] :removed [[id title]] :changed [[id title]]}
   (changed: in both, its content written since), or, for a TABLE, {:seq
   :head :then-table :now-table}; or {:problems [msg …]}. A CALL is refused:
   the graph's algorithms read the graph only as it is now."
  [gid {:keys [text filter? at]}]
  (let [voc (vocabulary gid)
        ;; a filter is the query of the one node it is a condition on
        ;; (its problems worded as a filter's: no «n» named)
        fproblems (when filter? (:problems (query/check-filter (str text) voc)))
        text (if filter? (str "MATCH (n) WHERE " (str/trim (str text)) " RETURN n") (str text))
        {:keys [parts problems]} (if fproblems {:problems fproblems} (query/check-view text voc))
        table? (some #(get-in % [:plan :return :columns]) parts)]
    (cond
      problems {:problems (mapv :msg problems) :why (why problems)}
      (some #(seq (get-in % [:plan :calls])) parts) {:problems ["CALL reads the graph as it is now: a view with CALL is not compared"]}
      (not (number? at)) {:problems ["at: a time (ms)"]}
      :else
      (let [n (graphs/seq-at gid (long at)) head (graphs/head gid)
            ;; the view run at that version and at the head: every node, up to five maps' worth
            run (fn [opts] (let [{:keys [ids steps]} (run-view gid text (merge {:cap (* 5 scene-cap)} opts))]
                             (when-let [ps (seq (mapcat :problems steps))] (throw (ex-info (first ps) {:timeout true})))
                             (if table? (:table (peek steps)) ids)))]
        (try
          (if table?
            {:seq n :head head :then-table (run {:as-of n :now (long at)}) :now-table (run {})}
            (let [then (run {:as-of n :now (long at)}) now (run {})
                  was (set then) is (set now)
                  added (filterv (complement was) now)
                  removed (filterv (complement is) then)
                  both (filterv was now)
                  {:keys [changed now-titles then-titles]}
                  (reading gid (fn [db] {:changed (changed-in db gid both n)
                                         :now-titles (into {} (for [[id _ t] (proj/rows-of db gid (concat added both))] [id t]))
                                         :then-titles (proj/titles-at db gid removed n)}))]
              {:seq n :head head :then (count then) :now (count now)
               :added (mapv (fn [id] [id (get now-titles id id)]) added)
               :removed (mapv (fn [id] [id (get then-titles id id)]) removed)
               :changed (vec (for [id both :when (changed id)] [id (get now-titles id id)]))}))
          (catch clojure.lang.ExceptionInfo e
            (if (:timeout (ex-data e)) {:problems [(ex-message e)]} (throw e))))))))

(defn replay
  "A checked recipe (`checked`: ONE query step, the view's text) on graph
   `gid` → `run-view`'s {:ids :steps :truncated?}. At most `cap` nodes
   (`scene-cap` unless given — a watch or an action asks more: the COMPLETE result)."
  ([gid recipe] (replay gid recipe {}))
  ([gid recipe {:keys [cap] :or {cap scene-cap}}]
   (run-view gid (:text (first recipe)) {:cap cap})))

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
        (str "- " (named id) (when (:kind c) (str " [" (subs (str (:kind c)) 1) "]"))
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
   already taken by another graph's view: 409. Its owner stays who made it.
   Kept as its QUERY (`checked`: one query step, its text), however it was sent."
  [gid view]
  (let [v (cond-> view (sequential? (:recipe view)) (update :recipe #(mapv normalize %)))
        [as-query qp] (when (sequential? (:recipe v)) (checked (:recipe v)))]
    (if-let [p (or (some-> (m/explain view-schema v) me/humanize) qp)]
      [400 {:error "not a view: {title, recipe [steps], prompt?, pinned?, owner?, id?}" :problems p}]
      (let [old (when (:id v) (saved-view (:id v)))
            now (System/currentTimeMillis)
            recipe (json/write-str as-query)]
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

(defn as-queries!
  "Every saved view kept as its query (`checked`) — the views saved before
   2026-12-20 held steps. Once per start; a view already one query step is
   left as it is, one that no longer reads is left too (it says why when opened)."
  []
  (doseq [[id recipe] (q "SELECT id, recipe FROM views")
          :let [rc (try (json/read-str recipe :key-fn keyword) (catch Exception _ nil))
                [r _] (when (sequential? rc) (passed-over (str "view " id) #(checked rc)))]
          :when (and r (not= r (mapv normalize rc)))]
    (x! "UPDATE views SET recipe=? WHERE id=?" (json/write-str r) id)))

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
;; own id) to those who may have it — the row names the graph it was saved on
;; (access/filter-right). Verified against the ontology before it is stored — a filter the
;; ontology does not answer is refused with every problem.

(defn filter-scope
  "Where graph `gid`'s filters are kept: its ontology's id, else its own."
  [gid]
  (let [o (:ontology (graphs/heads gid)) o (if (map? o) (:graph o) o)] (if (schema/graph-id? o) o gid)))

(def ^:private fcols "id, scope, title, text, owner, created, changed, graph")

(defn- right
  "What the asker may do with filter `row` (`fcols`): :change, :use or nil —
   `may`: access/filter-right of who asks (none given: anything)."
  [may [_ scope _ _ owner _ _ graph]]
  (if may (may {:scope scope :owner owner :graph graph}) :change))

(defn- ->filter [voc [id scope title text owner created changed]]
  (let [ps (:problems (query/check-filter text voc))]
    (cond-> {:id id :scope scope :title title :text text :owner owner :created created :changed changed}
      ;; the ontology changed under it: listed, named broken, never silently empty
      ps (assoc :problems (mapv :msg ps) :why (why ps)))))

(defn filters
  "The filters graph `gid` lists — those of its ontology the asker has
   (`right`) — by title; each checked against the ontology as it stands
   (:problems when it no longer fits), :fixed true when it is not the asker's
   to change."
  [gid & [may]]
  (let [voc (vocabulary gid)]
    (vec (for [row (q (str "SELECT " fcols " FROM filters WHERE scope=? ORDER BY title, id") (filter-scope gid))
               :let [r (right may row)] :when r]
           (cond-> (->filter voc row) (= :use r) (assoc :fixed true))))))

(def ^:private filter-schema
  [:map [:id {:optional true} [:fn {:error/message "letters, digits, . _ - (at most 128)"} graphs/valid-id?]]
   [:title [:string {:min 1 :max 200}]] [:text [:string {:min 1 :max query/max-length}]]
   [:owner {:optional true} [:maybe [:string {:max 100}]]]])

(defn check-filter
  "Filter `text` against graph `gid`'s ontology → {:ok true} or {:problems [msg …]}."
  [gid text]
  (if-let [ps (:problems (query/check-filter (str text) (vocabulary gid)))] {:problems (mapv :msg ps) :why (why ps)} {:ok true}))

(defn- fixed
  "The refusal of a change to filter `row` (`fcols`) its asker may not make, or
   nil: one they do not have is none (404), whatever its id says it is."
  [may [id :as row]]
  (when row
    (case (right may row)
      :change nil
      :use [403 {:error "others use this filter too: its author or an editor of the ontology changes it — save yours as a new one"}]
      [404 {:error (str "no filter " id)}])))

(defn save-filter!
  "Create or update (by its id) a filter of graph `gid`'s ontology →
   [status filter-or-{:error :problems}]: 400 when its text does not read or
   names what the ontology does not declare — nothing stored; 403 to change
   one that is not the asker's to change, 404 one they do not have (`fixed`).
   The graph it was saved on (access/filter-right) is `gid` when it is new or
   its author saves it (`:owner f`, who saves: main/as-person); saved by
   somebody else it stays that of its author, or none."
  [gid f & [may]]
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
        (fixed may old) (fixed may old)
        (and old (not= scope (second old))) [409 {:error (str "filter " (:id f) " belongs to another ontology")}]
        old (do (x! "UPDATE filters SET title=?, text=?, changed=?, graph=CASE WHEN owner=? THEN ? ELSE graph END WHERE id=?" (:title f) (:text f) now (:owner f) gid (:id f))
                [200 (->filter voc (first (q (str "SELECT " fcols " FROM filters WHERE id=?") (:id f))))])
        :else (let [id (or (:id f) (subs (str/replace (str (random-uuid)) "-" "") 0 12))]
                (x! (str "INSERT INTO filters (" fcols ") VALUES (?,?,?,?,?,?,?,?)") id scope (:title f) (:text f) (not-empty (:owner f)) now now gid)
                [200 (->filter voc (first (q (str "SELECT " fcols " FROM filters WHERE id=?") id)))])))))

;; SHIPPED filters (kg/demo/<ontology>.filters.edn, loretile.server.demos): a demo
;; ontology's ready-made ones, seeded at start. `shipped_filters` keeps the hash
;; of what was last seeded of each: no record → inserted (owner «loretile»); the
;; row gone but its record kept → a person deleted it, never brought back; the
;; row still as seeded and the release changed it → updated; edited → left alone.
(defn ontology-vocabulary
  "What a filter of ontology graph `gid` may name — the vocabulary read out of
   it, as a graph on it sees it (`vocabulary` of the ontology graph itself is
   the language of ontologies: types, interfaces, implements)."
  [gid]
  (query/vocabulary (fold/defined (or (:kg (graphs/kg-of gid)) fold/empty-kg))))

(defn seed-filters!
  "Ontology graph `gid`'s shipped filters [{:id :title :text}] (`:id` already
   the table's) seeded under it as above; one that no longer fits the ontology
   is logged and skipped. → the ids inserted or updated."
  [gid shipped]
  (let [voc (ontology-vocabulary gid)
        hash-of (fn [title text] (str (hash [title text])))]
    (vec (for [{:keys [id title text]} shipped
               :let [ps (:problems (query/check-filter text voc))
                     _ (when ps (log "shipped filter" id "of" gid "does not fit its ontology:" (mapv :msg ps)))
                     h (hash-of title text)
                     [[seeded]] (q "SELECT hash FROM shipped_filters WHERE id=?" id)
                     [[t0 x0]] (q "SELECT title, text FROM filters WHERE id=?" id)
                     now (System/currentTimeMillis)
                     act (cond ps nil
                               (nil? seeded) (when-not t0 :insert)
                               (nil? t0) nil                                  ; deleted: stays gone
                               (= h seeded) nil                               ; unchanged
                               (= seeded (hash-of t0 x0)) :update             ; as seeded: follows the release
                               :else nil)]                                    ; edited: left alone
               :when act]
           (do (case act
                 :insert (x! (str "INSERT INTO filters (" fcols ") VALUES (?,?,?,?,?,?,?,?)") id gid title text "loretile" now now gid)
                 :update (x! "UPDATE filters SET title=?, text=?, changed=? WHERE id=?" title text now id))
               (x! "INSERT OR REPLACE INTO shipped_filters (id, scope, hash) VALUES (?,?,?)" id gid h)
               id)))))

(defn delete-filter!
  "Filter `id` of graph `gid`'s ontology gone → [status body]; 403 when it is
   not the asker's to delete, 404 when they have none such (`fixed`)."
  [gid id & [may]]
  (let [row (first (q (str "SELECT " fcols " FROM filters WHERE scope=? AND id=?") (filter-scope gid) (str id)))]
    (cond
      (nil? row) [404 {:error (str "no filter " id)}]
      (fixed may row) (fixed may row)
      :else (do (x! "DELETE FROM filters WHERE id=?" (str id)) [200 {:deleted id}]))))
