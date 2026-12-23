(ns loretile.server.query-sql
  "The SQLite BACKEND of a query's plan (loretile.query): the plan — plain
   data, no database in it — becomes ONE SQL statement over the projection's
   current rows (`nodes`, `edges`; never the events), and its rows become
   node ids. Another database is another namespace like this one, reading
   the same plan.

   A node variable is a `nodes` row (accepted topics: class 'concepts'), a
   link of one step an `edges` row (accepted, its relation or any but
   grounded-in), a link of several steps a RECURSIVE CTE walking those edges
   up to its range's end (its edges NOT MATERIALIZED, so each step looks up
   one node's edges by index; seeded from the end that has a type or {field:
   value}, so a walk starts from few nodes when it can), its path kept only
   when a path or the link itself is returned. Properties are read as the
   projection keeps them (`json_extract(data, '$.properties.\"''name\"')`).

   `as-of` (an event count): the rows as they stood after that event —
   from_seq ≤ n < to_seq — instead of the current ones.

   TIME: a plan's [:time :now ms] is `now` (epoch ms, ONE instant for the
   statement — the caller binds it once per run; under `as-of`, that cut's
   instant) plus ms, [:time nil ms] a fixed instant; the field it is compared
   with read as an instant by `unixepoch(…, 'subsec')` (ISO text, no zone:
   UTC; no date: NULL, unknown)."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.graph-store :as gs]))

(def sep "Between ids in a kept path." (str (char 31)))

(defn- prop-path [f] (str "'" (str/replace (str "$.properties.\"'" f "\"") "'" "''") "'"))

(defn- live
  "[sql params]: row alias `a` is current (or stood at event `as-of`)."
  [a as-of]
  (if as-of
    [(str a ".from_seq <= ? AND (" a ".to_seq IS NULL OR " a ".to_seq > ?)") [as-of as-of]]
    [(str a ".to_seq IS NULL") []]))

(defn- join-parts
  "Parts [sql params] (nils dropped) joined by `glue`."
  [glue parts]
  (let [ps (remove nil? parts)] [(str/join glue (map first ps)) (vec (mapcat second ps))]))

(defn- qs [n] (str/join "," (repeat n "?")))
(defn- kinds [ids] (mapv #(str ":" %) ids))

(defn- node-conds
  "A node row `a`'s conditions: the graph, a topic, live, of `types`, with
   `props`. `scan?`: the row the statement starts from — it may be read
   through the class index; every other is looked up by its id (+class)."
  [a graph as-of {:keys [types props]} & [scan?]]
  (join-parts " AND "
              ;; +class: through the class index SQLite would scan every topic for a row it can look up (Code.md: the planner traps)
              (concat [[(str a ".graph=? AND " (when-not scan? "+") a ".class='concepts'") [graph]]
                       (live a as-of)
                       (when (seq types) [(str "json_extract(" a ".data, '$.kind') IN (" (qs (count types)) ")") (kinds (sort types))])]
                      (for [[f v] (sort-by key props)]
                        (case f
                          "title" [(str a ".title = ?") [v]]
                          "id" [(str a ".id = ?") [v]]
                          "reviewed" [(str "(" a ".reviewed IS NOT NULL) = ?") [(boolean v)]]
                          [(str "json_extract(" a ".data, " (prop-path f) ") = ?") [(gs/encode v)]])))))

(defn- edge-conds
  "An edges row `e`'s conditions: the graph, accepted, live, of `types` (else
   any but grounded-in). `walk?`: the type is not offered to an index (+type) —
   a walk looks a node's edges up by its end (edges_now / edges_to), never
   every edge of a type. `by-rowid?`: nor the graph (+graph) — the row is
   taken by its rowid from a list its ends' indexes made (`one-step`)."
  [e graph as-of types & [walk? by-rowid?]]
  (join-parts " AND "
              [[(str (when by-rowid? "+") e ".graph=? AND " e ".status='accepted'") [graph]]
               (live e as-of)
               (if (seq types)
                 [(str (when walk? "+") e ".type IN (" (qs (count types)) ")") (vec types)]
                 [(str e ".type<>'grounded-in'") []])]))

;; --- the condition (WHERE) -----------------------------------------------------------

(defn- operand-sql
  "[:prop v f] | [:val x] → [sql params json-path-or-nil]."
  [alias-of [k v f :as o]]
  (case k
    :val [(str "?") [(gs/encode v)] nil]
    :prop (let [{:keys [alias edge?]} (alias-of v)]
            (case f
              "title" [(str alias ".title") [] nil]
              "id" [(str alias ".id") [] nil]
              "reviewed" (if edge? [(str "(json_extract(" alias ".data, '$.reviewed') IS NOT NULL)") [] nil] [(str "(" alias ".reviewed IS NOT NULL)") [] nil])
              [(str "json_extract(" alias ".data, " (prop-path f) ")") [] [alias (prop-path f)]]))))

(defn- among
  "Operand `o` equals one of values `vs` (a field without a value: NULL —
   neither equal nor unequal, as in SQL and Cypher)."
  [alias-of o vs]
  (let [[x xp] (operand-sql alias-of o) vs (mapv gs/encode vs)]
    [(str x " IN (" (qs (count vs)) ")") (into (vec xp) vs)]))

(defn- text-of
  "Operand `o` as text to match: a stored field through qtext (as written —
   `graph-store/encode`'s «'» taken off), a column as it is."
  [alias-of o]
  (let [[x xp path] (operand-sql alias-of o)] [(if path (str "qtext(" x ")") x) xp]))

(def ^:dynamic ^:private *ctx*
  "The statement being written: {:graph :as-of :now (epoch ms) :n (an atom: EXISTS numbered)} — `statement` binds it."
  nil)

(defn- one-step
  "A one-step link `r` (its row alias `e`) reached from node alias `a` at its
   end `near` (`b` the other end's alias, `far?` — that end not joined yet):
   the edge joined by `a`'s end, then the far node by the edge → [[sql params] …]."
  [r e near a b far?]
  (let [{:keys [graph as-of]} *ctx*
        ;; a link either way from a node (below): its rows by rowid, the graph no index's
        either (and far? (= :both (:dir r)) (nil? as-of))
        [ec ep] (edge-conds e graph as-of (:types r) false either)
        [pc pp] (join-parts " AND " (for [[f v] (sort-by key (:props r))] [(str "json_extract(" e ".data, " (prop-path f) ") = ?") [(gs/encode v)]]))
        [near-col far-col] (if (= near (:from r)) ["\"from\"" "\"to\""] ["\"to\"" "\"from\""])
        ;; a link either way from a node: its rows found by each end's own index and taken by
        ;; rowid — an OR of the two ends was read through (graph) alone, every link of the
        ;; graph per node (1M topics: «add neighbours» stopped at the 3 s budget, 2026-12-20).
        ;; The graph as it stood keeps the OR: only `to` has an index over every version.
        on (cond
             (not= :both (:dir r)) (str e "." near-col " = " a ".id" (when-not far? (str " AND " e "." far-col " = " b ".id")))
             either (str e ".rowid IN (SELECT rowid FROM edges WHERE graph = ? AND \"from\" = " a ".id AND to_seq IS NULL"
                         " UNION ALL SELECT rowid FROM edges WHERE graph = ? AND \"to\" = " a ".id AND to_seq IS NULL)")
             far? (str "(" e ".\"from\" = " a ".id OR " e ".\"to\" = " a ".id)")
             :else (str "((" e ".\"from\" = " a ".id AND " e ".\"to\" = " b ".id) OR (" e ".\"from\" = " b ".id AND " e ".\"to\" = " a ".id))"))]
    (remove nil?
            [[(str "CROSS JOIN edges " e " ON " on " AND " ec (when (seq pc) (str " AND " pc))) (into (if either [graph graph] []) (into ep pp))]
             (when far?
               [(str "CROSS JOIN nodes " b " ON " b ".graph = ? AND " b ".id = "
                     (if (= :both (:dir r)) (str "CASE WHEN " e ".\"from\" = " a ".id THEN " e ".\"to\" ELSE " e ".\"from\" END") (str e "." far-col)))
                [graph]])])))

(declare cond-sql)

(defn- exists-sql
  "EXISTS { … }: its own nodes and one-step links joined outward from the
   nodes outside it it names (correlated: their aliases as they stand) —
   `EXISTS (SELECT 1 FROM (SELECT 1) …)`."
  [alias-of {:keys [nodes rels outer where]}]
  (let [k (swap! (:n *ctx*) inc)
        own (into {} (map-indexed (fn [i v] [v (str "q" k "n" i)])) (keys nodes))
        a-of (fn [v] (or (own v) (:alias (alias-of v))))
        inner-alias (fn [v] (if-let [a (own v)] {:alias a}
                              (or (some (fn [[i r]] (when (= v (:var r)) {:alias (str "q" k "e" i) :edge? true})) (map-indexed vector rels))
                                  (alias-of v))))
        steps (loop [placed (set outer) left (set (range (count rels))) out []]
                (if-let [i (first (filter #(let [r (nth rels %)] (or (placed (:from r)) (placed (:to r)))) (sort left)))]
                  (let [r (nth rels i) near (if (placed (:from r)) (:from r) (:to r)) other (if (= near (:from r)) (:to r) (:from r))
                        far? (not (placed other))]
                    (recur (conj placed other) (disj left i)
                           (into out (one-step r (str "q" k "e" i) near (a-of near) (a-of other) far?))))
                  out))
        [js jp] (join-parts " " steps)
        [cs cp] (join-parts " AND " (concat (for [[v a] own] (node-conds a (:graph *ctx*) (:as-of *ctx*) (nodes v)))
                                            [(when where (cond-sql inner-alias where))]))]
    [(str "EXISTS (SELECT 1 FROM (SELECT 1) " js (when (seq cs) (str " WHERE " cs)) ")") (into (vec jp) cp)]))

(defn cond-sql
  "A plan's condition → [sql params]. `alias-of`: var → {:alias :edge?}.
   THREE-VALUED, as SQL and Cypher: a node without the field matches neither
   x = v, x <> v, NOT (x = v) nor x < v — ask IS NULL for it."
  [alias-of [tag a b c :as x]]
  (case tag
    (:and :or) (let [[s ps] (join-parts (if (= :and tag) " AND " " OR ") (map #(cond-sql alias-of %) (rest x)))] [(str "(" s ")") ps])
    :not (let [[s ps] (cond-sql alias-of a)] [(str "NOT (" s ")") ps])
    :exists (exists-sql alias-of a)
    ;; [:label v #{type-id}]
    :label [(str "json_extract(" (:alias (alias-of a)) ".data, '$.kind') IN (" (qs (count b)) ")") (kinds (sort b))]
    :in (if (empty? b) ["0" []] (among alias-of a b))
    :null (let [[s ps] (operand-sql alias-of a)] [(str s " IS NULL") ps])
    ;; [:has list-field value]: the list holds it (no list: NULL)
    :has (let [[_ _ path] (operand-sql alias-of a) [v vp] (operand-sql alias-of b)]
           (if-let [[al p] path]
             [(str "CASE WHEN json_type(" al ".data, " p ") IS NULL THEN NULL ELSE EXISTS (SELECT 1 FROM json_each(" al ".data, " p ") WHERE value = " v ") END") (vec vp)]
             ["0" []]))
    :like (let [[s ps] (text-of alias-of a)]
            (case b
              ;; LIKE: % any run, _ one character; letters of EVERY alphabet in any case (ufold)
              :pattern [(str "ufold(" s ") LIKE ufold(?)") (conj ps c)]
              ;; STARTS WITH, ENDS WITH, CONTAINS: exactly, case and all (as Cypher)
              :starts [(str "substr(" s ", 1, length(?)) = ?") (into ps [c c])]
              :ends [(str "substr(" s ", -length(?)) = ?") (into ps [c c])]
              :contains [(str "instr(" s ", ?) > 0") (conj ps c)]))
    ;; [:cmp op left right]
    :cmp (let [op a [l r] [b c]
               ;; a time is a ? of epoch ms; the field beside it read as one
               time (fn [[k base ms :as o]]
                      (if (= :time k)
                        ["?" [(+ ms (if (= :now base) (:now *ctx*) 0))]]
                        (let [[s ps] (operand-sql alias-of o)] [(str "(unixepoch(" s ", 'subsec') * 1000)") ps])))]
           (cond
             (some #(= :time (first %)) [l r]) (let [[ls lp] (time l) [rs rp] (time r)] [(str ls " " op " " rs) (into lp rp)])
             (and (= "=" op) (= :val (first r))) (among alias-of l [(second r)])
             (and (= "=" op) (= :val (first l))) (among alias-of r [(second l)])
             (= "<>" op) (let [[s ps] (cond-sql alias-of [:cmp "=" l r])] [(str "NOT (" s ")") ps])
             :else (let [[ls lp] (operand-sql alias-of l) [rs rp] (operand-sql alias-of r)]
                     [(str ls " " op " " rs) (into lp rp)])))))

;; --- the statement ---------------------------------------------------------------------

(defn- walk-cte
  "Link `i` of several steps as two CTEs: g<i>(s, t) — its edges, each way
   for an undirected one — and r<i>(start, node, depth, path) — the walk from
   the seed end, NEVER revisiting a node (the path it has walked kept as
   ids between char(31); a walk returned or not reaches the same nodes, and
   an undirected one never steps back along the edge it came by). `seed` =
   [var node-plan] of the end it starts from, `seed-y` that end's list of
   known ids (a CALL's, a scene's) when it has one — else its own type and
   {field: value} narrow the start, and failing both the walk starts from
   every edge of the relation (the time budget then bounds it); `back?` when
   that end is the link's `to`."
  [i {:keys [types dir max]} graph as-of [_ seed-node] back? seed-y]
  (let [[ec ep] (edge-conds "e" graph as-of types true)
        [s t] (if back? ["\"to\"" "\"from\""] ["\"from\"" "\"to\""])
        g (if (= :both dir)
            [(str "g" i "(s, t) AS NOT MATERIALIZED (SELECT e.\"from\", e.\"to\" FROM edges e WHERE " ec " UNION ALL SELECT e.\"to\", e.\"from\" FROM edges e WHERE " ec ")") (into ep ep)]
            [(str "g" i "(s, t) AS NOT MATERIALIZED (SELECT e." s ", e." t " FROM edges e WHERE " ec ")") ep])
        constrained? (or (seq (:types seed-node)) (seq (:props seed-node)))
        [nc np] (when (and constrained? (not seed-y)) (node-conds "sn" graph as-of seed-node))
        seed (str "SELECT g.s, g.t, 1, char(31) || g.s || char(31) || g.t || char(31)"
                  (cond seed-y (str " FROM " seed-y " sy CROSS JOIN g" i " g ON g.s = sy.id WHERE g.s <> g.t")
                        constrained? (str " FROM nodes sn CROSS JOIN g" i " g ON g.s = sn.id WHERE " nc " AND g.s <> g.t")
                        :else (str " FROM g" i " g WHERE g.s <> g.t")))
        step (str "SELECT r.start, g.t, r.depth + 1, r.path || g.t || char(31)"
                  " FROM r" i " r CROSS JOIN g" i " g ON g.s = r.node WHERE r.depth < " (long max)
                  " AND instr(r.path, char(31) || g.t || char(31)) = 0")
        ;; EITHER WAY: each step two selects, one per end, each on `edges` through that end's
        ;; own index — through g's UNION ALL a step read every link of the graph (1M topics:
        ;; «add neighbours» at depth 3 stopped at the 3 s budget, 2026-12-21). A recursive CTE
        ;; takes several recursive selects; the graph as it stood (`as-of`) keeps g
        either (and (= :both dir) (nil? as-of))
        sides [["\"from\"" "\"to\""] ["\"to\"" "\"from\""]]
        seed-of (fn [[a b]]
                  (str "SELECT e." a ", e." b ", 1, char(31) || e." a " || char(31) || e." b " || char(31)"
                       (cond seed-y (str " FROM " seed-y " sy CROSS JOIN edges e ON e." a " = sy.id WHERE " ec)
                             constrained? (str " FROM nodes sn CROSS JOIN edges e ON e." a " = sn.id WHERE " nc " AND " ec)
                             :else (str " FROM edges e WHERE " ec))
                       " AND e." a " <> e." b))
        seed-params (fn [] (if (and constrained? (not seed-y)) (into (vec np) ep) ep))
        step-of (fn [[a b]]
                  (str "SELECT r.start, e." b ", r.depth + 1, r.path || e." b " || char(31)"
                       " FROM r" i " r CROSS JOIN edges e ON e." a " = r.node WHERE " ec " AND r.depth < " (long max)
                       " AND instr(r.path, char(31) || e." b " || char(31)) = 0"))]
    (if either
      [g [(str "r" i "(start, node, depth, path) AS (" (str/join " UNION ALL " (concat (map seed-of sides) (map step-of sides))) ")")
          (vec (concat (seed-params) (seed-params) ep ep))]]
      [g [(str "r" i "(start, node, depth, path) AS (" seed " UNION ALL " step ")") (or np [])]])))

(defn- conjuncts
  "The plan's condition as the parts that must ALL hold (its top-level AND)."
  [where]
  (cond (nil? where) [] (= :and (first where)) (vec (rest where)) :else [where]))

(defn- expr-vars
  "The variables condition `x` reads (an EXISTS: the outer ones it names)."
  [x]
  (cond (and (vector? x) (#{:prop :label} (first x))) #{(second x)}
        (and (vector? x) (= :exists (first x))) (set (:outer (second x)))
        (vector? x) (into #{} (mapcat expr-vars) x)
        :else #{}))

(defn- narrowness
  "How few rows node `v` can be, roughly: an id or title given (in its
   pattern or by WHERE … = …), other fields given or compared, a type, nothing."
  [{:keys [types props]} v where]
  (let [cs (filter #(= #{v} (expr-vars %)) (conjuncts where))
        eq-key? (some (fn [[tag op l r]] (and (= :cmp tag) (= "=" op)
                                              (some #(and (= :prop (first %)) (#{"id" "title"} (nth % 2))) [l r])
                                              (some #(= :val (first %)) [l r])))
                      cs)]
    (cond (or eq-key? (some #(contains? props %) ["id" "title"])) 3
          (or (seq props) (some #(not= :label (first %)) cs)) 2
          (or (seq types) (seq cs)) 1
          :else 0)))

(defn- join-order
  "The order the statement joins in — SQLite keeps it (CROSS JOIN): a node
   limited to known ids first (`limited`: a CALL's, a scene's), else the
   narrowest (`narrowness`, its WHERE included; the first such in the
   pattern), then link by link outward, each link's far node after it →
   [start [[i far-or-nil] …]]."
  [plan limited]
  (let [{:keys [nodes rels]} plan
        vs (distinct (mapcat (fn [r] [(:from r) (:to r)]) rels))
        vs (distinct (concat vs (keys nodes)))
        ;; a procedure's nodes first: a list of known ids, in its order
        nw #(narrowness (nodes %) % (:where plan))
        start (if (seq limited) (first limited) (reduce (fn [best v] (if (> (nw v) (nw best)) v best)) (first vs) (rest vs)))]
    (loop [placed #{start} left (set (range (count rels))) steps []]
      (if-let [i (first (filter #(let [r (nth rels %)] (or (placed (:from r)) (placed (:to r)))) (sort left)))]
        (let [r (nth rels i) far (first (remove placed [(:from r) (:to r)]))]
          (recur (cond-> placed far (conj far)) (disj left i) (conj steps [i far])))
        [start steps]))))

(defn statement
  "Plan `plan` on graph `graph` → {:sql :params :cols :table?}: ONE
   statement; each of its columns read back by :cols — :id a node id, :path a
   kept path of ids — or, for a TABLE, by :table (`table`). Joined in
   `join-order` (CROSS JOIN: SQLite keeps the order written — it has no
   statistics to choose by, and left to itself it scanned every topic).
   `within` {var [id …]}: those variables only take those nodes, in that
   order (a CALL's, the scene a filter narrows); `rows` caps the rows (the
   plan's LIMIT under it); `as-of` an event count; `now` the instant now()
   is (epoch ms; this moment when not given)."
  [plan graph {:keys [as-of rows within now]}]
  (binding [*ctx* {:graph graph :as-of as-of :now (or now (System/currentTimeMillis)) :n (atom 0)}]
  (let [{:keys [nodes rels paths where return order skip limit calls]} plan
        within (vec within)
        [start steps] (join-order plan (map first within))
        node-alias (into {} (map-indexed (fn [i v] [v (str "n" i)])) (distinct (cons start (keys nodes))))
        multi? (fn [r] (not= 1 (:min r) (:max r)))
        ret (set (:vars return))
        ;; a several-step link keeps its path when it is shown: returned itself or inside a returned path
        path? (fn [i r] (or (contains? ret (:var r))
                            (some (fn [[p els]] (and (contains? ret p) (some #{[:rel i]} els))) paths)))
        alias-of (fn [v] (if-let [a (node-alias v)]
                           {:alias a}
                           (some (fn [[i r]] (when (= v (:var r)) {:alias (str "e" i) :edge? true})) (map-indexed vector rels))))
        ;; each link is reached from its NEAR end (placed before it): a walk starts there
        near-of (into {} (for [[i far] steps :let [r (nth rels i)]] [i (if (= far (:to r)) (:from r) (if (= far (:from r)) (:to r) (:from r)))]))
        ;; each limited variable's ids, in their order: y<i>(id, pos)
        y-ctes (for [[i [_ ids]] (map-indexed vector within)]
                 [[(str "y" i "(id, pos) AS (" (if (seq ids)
                                                 (str "VALUES " (str/join ", " (map-indexed (fn [k _] (str "(?, " k ")")) ids)))
                                                 "SELECT NULL, NULL WHERE 0") ")")
                   ids]])
        y-of (into {} (map-indexed (fn [i [v _]] [v (str "y" i)])) within)
        ;; each step's joins, in the join order
        step-joins (vec (for [[i far] steps]
                          (let [r (nth rels i) near (near-of i) other (if (= near (:from r)) (:to r) (:from r))
                                a (node-alias near) b (node-alias other)]
                            (if (multi? r)
                              (remove nil?
                                      [(if (path? i r)
                                         [(str "CROSS JOIN r" i " x" i " ON x" i ".start = " a ".id AND x" i ".depth >= " (long (:min r))
                                               (when-not far (str " AND x" i ".node = " b ".id"))) []]
                                         ;; the ends it reaches, once each (its paths are not shown)
                                         [(str "CROSS JOIN (SELECT DISTINCT start, node FROM r" i " WHERE depth >= " (long (:min r)) ") x" i
                                               " ON x" i ".start = " a ".id" (when-not far (str " AND x" i ".node = " b ".id"))) []])
                                       (when far [(str "CROSS JOIN nodes " b " ON " b ".graph = ? AND " b ".id = x" i ".node") [graph]])])
                              (one-step r (str "e" i) near a b far)))))
        joins (mapcat identity step-joins)
        from-start (if-let [y (y-of start)]
                     (str " FROM " y " CROSS JOIN nodes " (node-alias start) " ON " (node-alias start) ".id = " y ".id ")
                     (str " FROM nodes " (node-alias start) " "))
        ;; WHERE PLANNING of a walk: it starts from the nodes its near end CAN be —
        ;; p<i>, the statement so far (the start, the joins before it, the
        ;; conditions on what they bind, the WHERE parts that read only those) —
        ;; never from every link of its relation while a narrow start lies before it
        prefix (fn [k near pname]
                 (let [before (take k steps)
                       placed (into #{start} (keep second before))
                       placed-edges (set (for [[i _] before :let [r (nth rels i)] :when (and (:var r) (not (multi? r)))] (:var r)))
                       [js jp] (join-parts " " (mapcat identity (take k step-joins)))
                       [cs cp] (join-parts " AND " (concat
                                                    (for [v placed] (node-conds (node-alias v) graph as-of (nodes v) (= v start)))
                                                    (for [v placed :let [y (y-of v)] :when (and y (not= v start))] [(str (node-alias v) ".id IN (SELECT id FROM " y ")") []])
                                                    (for [c (conjuncts where) :when (every? #(or (placed %) (placed-edges %)) (expr-vars c))] (cond-sql alias-of c))))]
                   [(str pname "(id) AS (SELECT DISTINCT " (node-alias near) ".id" from-start js " WHERE " cs ")") (into (vec jp) cp)]))
        ctes (vec (for [[k [i _]] (map-indexed vector steps) :let [r (nth rels i)] :when (multi? r)]
                    (let [near (near-of i) back? (= near (:to r))
                          [g rc] (walk-cte i r graph as-of [near (nodes near)] back? (str "p" i))]
                      [(prefix k near (str "p" i)) g rc])))
        ;; a pattern never uses one link twice (Cypher's rule): the one-step links' rows differ
        once (let [es (for [[i r] (map-indexed vector rels) :when (not (multi? r))] (str "e" i))]
               (for [[x & more] (take-while seq (iterate rest es)) y more] [(str x ".rowid <> " y ".rowid") []]))
        conds (join-parts " AND " (concat once (for [[v a] node-alias] (node-conds a graph as-of (nodes v) (= v start)))
                                          (for [[v y] y-of :when (not= v start)] [(str (node-alias v) ".id IN (SELECT id FROM " y ")") []])
                                          [(when where (cond-sql alias-of where))]))
        ;; a TABLE (RETURN names properties, labels(…), counts): one logical column each, SQL aliases c<i>
        agg-sql (fn [[_ f d arg]]
                  (let [[x xp] (cond (nil? arg) ["*" []]
                                     (= :var (first arg)) [(str (:alias (alias-of (second arg))) ".id") []]
                                     :else (let [[x xp] (operand-sql alias-of arg)] [x xp]))]
                    [(str f "(" (when d "DISTINCT ") x ")") xp]))
        tcols (when-let [cs (:columns return)]
                (vec (map-indexed
                      (fn [i {:keys [expr name]}]
                        (let [c (str "c" i)]
                          (case (first expr)
                            ;; a node (the check lets no link or path into a table)
                            :var (let [a (node-alias (second expr))]
                                   {:name name :kind :node :sql [[(str a ".id") c] [(str a ".title") (str c "t")]] :group [(str a ".id") (str a ".title")] :order (str c "t")})
                            :labels (let [x (str "json_extract(" (:alias (alias-of (second expr))) ".data, '$.kind')")]
                                      {:name name :kind :label :sql [[x c]] :group [x] :order c})
                            ;; :stored — read from a node's data (encoded as `graph-store/encode` keeps it), else a column as it is
                            :prop (let [[x xp path] (operand-sql alias-of expr)] {:name name :kind :value :stored (some? path) :sql [[x c xp]] :group [x] :order c :expr expr})
                            :agg (let [[x xp] (agg-sql expr) arg (nth expr 3)]
                                   {:name name :kind :value :sql [[x c xp]] :agg expr :order c
                                    ;; min / max of a stored field give back a stored value
                                    :stored (and (#{"min" "max"} (second expr)) (= :prop (first arg)) (not (#{"title" "id" "reviewed"} (nth arg 2))))})
                            :val {:name name :kind :value :sql [["?" c [(gs/encode (second expr))]]] :order c})))
                      cs)))
        ;; what each returned variable shows
        cols (vec (mapcat (fn [v]
                            (cond
                              (node-alias v) [[(str (node-alias v) ".id") :id]]
                              (contains? paths v)
                              (for [[k x] (paths v)]
                                (if (= :node k)
                                  [(str (node-alias x) ".id") :id]
                                  (let [r (nth rels x)] (if (multi? r) [(str "x" x ".path") :path] [(str "e" x ".\"from\"") :id]))))
                              :else (let [[i r] (some (fn [[i r]] (when (= v (:var r)) [i r])) (map-indexed vector rels))]
                                      (if (multi? r)
                                        [[(str "x" i ".path") :path]]
                                        [[(str "e" i ".\"from\"") :id] [(str "e" i ".\"to\"") :id]]))))
                          (:vars return)))
        order-sql (fn [o] (cond
                            (= :col (first o)) [(some #(when (= (second o) (:name %)) (:order %)) tcols) []]
                            (some #(when (= o (or (:agg %) (:expr %))) %) tcols) [(:order (some #(when (= o (or (:agg %) (:expr %))) %) tcols)) []]
                            (= :agg (first o)) (agg-sql o)
                            (= :labels (first o)) [(str "json_extract(" (:alias (alias-of (second o))) ".data, '$.kind')") []]
                            (= :var (first o)) [(str (:alias (alias-of (second o))) ".title") []]
                            :else (let [[s ps] (operand-sql alias-of o)] [s ps])))
        [os op] (join-parts ", " (for [[o d] order] (let [[s ps] (order-sql o)] [(str s (if (= :desc d) " DESC" " ASC")) ps])))
        [sel-sql sel-ps] (if tcols
                           (join-parts ", " (for [{:keys [sql]} tcols [x c xp] sql] [(str x " AS " c) (or xp [])]))
                           [(str/join ", " (map first cols)) []])
        group (when (seq (:group return)) (distinct (mapcat :group (remove :agg tcols))))
        [cte-sql cte-ps] (join-parts ", " (concat (mapcat identity y-ctes) (mapcat identity ctes)))
        [js jp] (join-parts " " joins)
        [cs cp] conds
        n (min (or limit Long/MAX_VALUE) (or rows 10000))]
    {:sql (str (when (or (seq ctes) (seq y-ctes)) (str "WITH RECURSIVE " cte-sql " "))
               "SELECT " (when (:distinct return) "DISTINCT ") sel-sql
               from-start
               js
               " WHERE " cs
               (when (seq group) (str " GROUP BY " (str/join ", " group)))
               (cond (seq order) (str " ORDER BY " os)
                     ;; the procedure's own order (relevance, most linked first)
                     (y-of start) (str " ORDER BY " (y-of start) ".pos"))
               " LIMIT " (long n) (when skip (str " OFFSET " (long skip))))
     :params (vec (concat cte-ps sel-ps jp cp op))
     :cols (mapv second cols)
     :table (when tcols (mapv #(select-keys % [:name :kind :stored]) tcols))})))

(defn over-row
  "Statement `st` (`statement`'s, a one-node plan's: a filter, a wizard's
   show-if) read over ONE node NOT YET WRITTEN instead of the projection's
   rows: `row` (`graph-store/node-row`'s columns — the projection's own
   shape) put in place of the `nodes` table by a CTE of that name, which
   shadows it in this statement alone. The same SQL, the same meaning; the
   statement still runs on the read-only connection under its budget."
  [{:keys [sql params] :as st} graph {:keys [id title data reviewed]}]
  (let [cte "nodes(graph, class, id, title, data, reviewed, from_seq, to_seq) AS (SELECT ?, 'concepts', ?, ?, ?, ?, 0, NULL)"
        rec "WITH RECURSIVE "]
    (assoc st
           :sql (if (str/starts-with? sql rec) (str rec cte ", " (subs sql (count rec))) (str "WITH " cte " " sql))
           :params (into [graph id title data reviewed] params))))

(defn ids
  "The rows of a statement (`statement`'s :cols) → node ids in the order met, once each."
  [cols rows]
  (let [seen (volatile! #{})]
    (into [] (comp (mapcat (fn [row] (mapcat (fn [c x] (when x (if (= :path c) (remove str/blank? (str/split (str x) (re-pattern sep))) [x]))) cols row)))
                   (filter #(when-not (@seen %) (vswap! seen conj %))))
          rows)))

(defn- stored-value
  "A cell read from a node's data: a list or a map comes as JSON text, a
   value as `graph-store/encode` wrote it — both back to what was written."
  [x]
  (cond (and (string? x) (re-find #"^[\[{]" x)) (gs/decode (json/read-str x))
        (string? x) (gs/decode x)
        :else x))

(defn table
  "The rows of a TABLE statement (`statement`'s :table) → {:columns [name …]
   :rows [[cell …]]}: a node a {:id :title}, a type its id, a stored field as
   it was written (`stored-value`), a column or a count as it is."
  [cols rows]
  {:columns (mapv :name cols)
   :rows (mapv (fn [row]
                 (loop [[c & more] cols xs row out []]
                   (if-not c
                     out
                     (case (:kind c)
                       :node (recur more (drop 2 xs) (conj out (when (first xs) {:id (first xs) :title (second xs)})))
                       :label (recur more (rest xs) (conj out (some-> (first xs) str (subs 1))))
                       (recur more (rest xs) (conj out (if (:stored c) (stored-value (first xs)) (first xs))))))))
               rows)})

(defn table-ids
  "The node ids a table names (its node columns), in the order met, once each."
  [{:keys [rows]}]
  (vec (distinct (for [r rows c r :when (map? c)] (:id c)))))

