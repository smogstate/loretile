(ns loretile.server.scenes-test
  "Scenes and saved views (loretile.server.scenes, wiki/Views.md): each step
   on a demo log and on a made graph, a recipe replayed, the views table."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [instaparse.core :as insta]
            [instaparse.gll :as gll]
            [loretile.fold :as fold]
            [loretile.graph-tools :as gt]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.mcp :as mcp]
            [loretile.server.patch :as patch]
            [loretile.server.projection :as proj]
            [loretile.server.query-sql :as qsql]
            [loretile.server.questions :as questions]
            [loretile.query :as query]
            [loretile.server.scenes :as scenes]
            [loretile.server.conversations :as conversations]
            [loretile.server.watches :as watches]
            [loretile.server.test-model :as tm]
            [loretile.wizard :as wizard])
  (:import (java.io PushbackReader)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; graphs.clj opens its database once per process, from the config (whichever
;; test namespace set it last before the first read)
(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-scenes" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- e [gid id & ops] {:ev/id id :ev/ns gid :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)})
(defn- topic [id] [:node-set id {:title (str "Тема " id) :kind :Concept}])
(defn- req [a b] [:edge-set a :requires b {}])

(defn- step [gid s] (let [[r p] (scenes/checked [s])] (is (nil? p) (pr-str p)) (scenes/replay gid r)))
(defn- info "What a one-step scene's step found." [r] (dissoc (first (:steps r)) :step))

;; a made graph: a chain c10 → … → c0, a diamond d2 → d1a|d1b → d0, a hub h
;; that 120 spokes require (and h see-also x), a topic with no link
(def gen "urn:test:scenes:gen")
(defonce gen-made
  (graphs/append! gen [(apply e gen "g1"
                              (concat [tm/bind [:graph-set {:title "Сцены"}]]
                                      (map topic (concat (for [i (range 11)] (str "c" i)) ["d0" "d1a" "d1b" "d2" "h" "x" "lone"]
                                                         (for [i (range 120)] (str "s" i))))
                                      (for [i (range 10)] (req (str "c" (inc i)) (str "c" i)))
                                      [(req "d1a" "d0") (req "d1b" "d0") (req "d2" "d1a") (req "d2" "d1b")
                                       [:edge-set "h" :see-also "x" {}]]
                                      (for [i (range 120)] (req (str "s" i) "h"))))]
                  0))

(deftest path-finds-the-shortest-chains
  (is (= 1 (:seq gen-made)) (pr-str gen-made))
  (let [path (fn [m] (info (step gen (merge {:step "path"} m))))]
    (testing "found, every shortest one, up to max-paths"
      (is (= {:paths [["d0" "d1a" "d2"] ["d0" "d1b" "d2"]] :length 2} (select-keys (path {:from "d0" :to "d2"}) [:paths :length])))
      (is (= 1 (count (:paths (path {:from "d0" :to "d2" :max-paths 1})))))
      (is (= ["c0" "c1" "c2" "c3"] (first (:paths (path {:from "c0" :to "c3"})))) "direction ignored by default"))
    (testing "max-length"
      (is (= "no path within 6 links" (:reason (path {:from "c0" :to "c10"}))))
      (is (empty? (:paths (path {:from "c0" :to "c10"}))))
      (is (= [(mapv #(str "c" %) (range 11))] (:paths (path {:from "c0" :to "c10" :max-length 10}))))
      (is (= 10 (:length (path {:from "c10" :to "c0" :max-length 12})))))
    (testing "not found"
      (is (= "no path within 6 links" (:reason (path {:from "c0" :to "lone"}))) "no link at all")
      (is (empty? (:paths (path {:from "c0" :to "d2"}))) "another component")
      (is (= ["nope"] (:missing (path {:from "c0" :to "nope"})))))
    (testing "directed: along from → to only"
      (is (= [["d2" "d1a" "d0"] ["d2" "d1b" "d0"]] (:paths (path {:from "d2" :to "d0" :directed true}))))
      (is (empty? (:paths (path {:from "d0" :to "d2" :directed true})))))
    (testing "one relation only"
      (is (empty? (:paths (path {:from "s0" :to "x" :relation "requires"}))))
      (is (= [["s0" "h" "x"]] (:paths (path {:from "s0" :to "x"})))))
    (is (= [["c4"]] (:paths (path {:from "c4" :to "c4"}))))))

(deftest expand-filters-and-caps
  (let [ex (fn [m] (let [r (step gen (merge {:step "expand"} m))] [(:ids r) (info r)]))]
    (testing "depth: nearest first"
      ;; the star system as a query: the centre, then its neighbours by id (a query has no
      ;; «nearest first» — at depth 2 a LIMIT cuts by id; the map's own expand is depth 1)
      (is (= [["c5" "c4" "c6"] {:total 3 :rows 2}] (ex {:id "c5"})))
      (is (= ["c5" "c3" "c4" "c6" "c7"] (first (ex {:id "c5" :depth 2}))))
      (is (= [["c5" "c3" "c4" "c6"] {:total 4 :rows 3 :more true}] (ex {:id "c5" :depth 2 :limit 3}))))
    (testing "direction and relation"
      (is (= ["c5" "c4"] (first (ex {:id "c5" :direction "out"}))) "c5 requires c4")
      (is (= ["c5" "c6"] (first (ex {:id "c5" :direction "in"}))))
      (is (= ["h" "x"] (first (ex {:id "h" :relation "see-also"})))))
    (testing "a hub: capped, the rest counted as links out of the scene"
      (let [[ids info] (ex {:id "h"})
            d (json/read-str (scenes/scene-json gen (step gen {:step "expand" :id "h"})))]
        (is (= 51 (count ids)))
        (is (= {:total 51 :rows 50 :more true} info) "at most 50 neighbours unless asked")
        (is (= ids (get-in d ["scene" "ids"])))
        (is (= 71 (get-in d ["scene" "hidden" "h"])) "120 spokes + x, 50 shown")
        (is (= 50 (count (d "edges"))) "only the links among the scene")
        (is (= (set ids) (set (keep (fn [[id c]] (when (= "concepts" c) id)) (d "nodes")))) "its topics' rows, no far ends")))
    (is (= ["nope"] (:missing (second (ex {:id "nope"})))) "a node named by id that is not there: said")))

(deftest a-recipe-replays-as-its-steps-one-by-one
  (let [recipe [{:step "show" :ids ["c0" "lone" "nope"]}
                {:step "expand" :id "c0"}
                {:step :path :from "d0" :to "d2"}
                {:step "hide" :ids ["lone"]}
                {:step "expand" :id "h" :limit 5}
                {:step "hide" :ids ["s0"]}]
        [r p] (scenes/checked recipe)
        ;; by hand: each step's part run alone, joined as the view joins them
        by-hand (reduce (fn [ids st] (let [{new :ids} (scenes/run-query gen (query/step-text st (empty? ids)))]
                                       (case (:step st) "show" new "hide" (vec (remove (set new) ids)) (vec (distinct (concat ids new))))))
                        [] (map scenes/normalize recipe))
        out (scenes/replay gen r)]
    (is (nil? p))
    (is (= 1 (count r)) "every view is a query: one step, its text")
    (is (= by-hand (:ids out)))
    (is (= ["c0" "c1" "d0" "d1a" "d2" "d1b" "h" "s1" "s10" "s100" "s101"] (:ids out)) "ids sort as text")
    (is (= ["nope"] (:missing (first (:steps out)))))
    (is (= ["show" "expand" "path" "hide" "expand" "hide"] (map :step (:steps out))))))

(deftest everything-but-a-topic
  (let [r (scenes/replay gen (first (scenes/checked [{:step "all"} {:step "hide" :ids ["h"]}])))]
    (is (= 137 (count (:ids r))) "the whole graph (138 topics) less the hidden one")
    (is (not-any? #{"h"} (:ids r)))
    (is (= 138 (:total (first (:steps r)))))))

(deftest a-bad-step-is-refused
  (doseq [bad [[] [{:step "teleport"}] [{:step "expand"}] [{:step "expand" :id "a" :relaton "x"}]
               [{:step "path" :from "a" :to "b" :max-length 99}] [{:step "expand" :id "a" :depth 4}]
               [{:step "select" :type "T" :where {"a\"b" 1}}] [{:step "find" :query ""}] "show"]]
    (is (some? (second (scenes/checked bad))) (pr-str bad)))
  (is (nil? (second (scenes/checked [{:step :expand :id "a" :direction :out}]))) "EDN names are taken as JSON's"))

;; --- select: a tiny typed ontology and a graph of it ------------------------------------

(def typed "urn:test:scenes:typed")
(defonce typed-made
  (let [okg (fold/kg [(e "o" "o1" [:graph-set {:ontology "ontology" :title "Сервисы"}]
                          [:node-set "Service" {:title "Service" :properties {"identity" "name"
                                                                              "fields" {"name" {"value" "text" "required" true}
                                                                                        "team" {"value" "text"}
                                                                                        "replicas" {"value" "integer"}}}}])])
        svc (fn [n team replicas] [:node-set n {:title (str "Сервис " n) :kind :Service :properties {"name" n "team" team "replicas" replicas}}])]
    (graphs/append! typed [(e typed "t1" [:graph-set {:title "Сервисы"}] (fold/ontology-copy-op okg "urn:test:scenes:onto" "v1"))
                           (e typed "t2" (svc "pay" "alpha" 3) (svc "auth" "alpha" 1) (svc "mail" "beta" 2) (svc "ship" "gamma" 5))]
                    0)))

(deftest select-by-typed-fields
  (is (nil? (:error typed-made)) (pr-str typed-made))
  (let [sel (fn [m] (let [r (step typed (merge {:step "select" :type "Service"} m))] [(:ids r) (info r)]))]
    (is (= [["auth" "mail" "pay" "ship"] {:total 4 :rows 4}] (sel {})) "by title")
    (is (= ["auth" "pay"] (first (sel {:where {:team "alpha"}}))) "a value (a JSON key comes keywordized)")
    (is (= ["auth" "mail" "pay"] (first (sel {:where {"team" ["alpha" "beta"]}}))) "one of values")
    (is (= ["mail" "pay"] (first (sel {:where {"replicas" {:min 2 :max 3}}}))) "a range")
    (is (= ["pay"] (first (sel {:where {"team" "alpha" "replicas" {:min 2}}}))) "both")
    ;; a view's info is its query's: what this page holds, and that there is more
    (is (= [["mail"] {:total 1 :rows 1 :more true}] (sel {:limit 1 :from 1})) "paged")
    (is (= [[] {:total 0 :rows 0}] (sel {:where {"team" "nobody"}})))
    (testing "the identity field is read through its index"
      (let [{:keys [sql params]} (qsql/statement (:plan (query/check (query/step-text {:step "select" :type "Service" :where {"name" "pay"}} true)
                                                                   (scenes/vocabulary typed)))
                                                 typed {:rows 100})
            plan (str/join " " (map last (apply proj/rows @graphs/db (str "EXPLAIN QUERY PLAN " sql) params)))]
        (is (re-find #"USING INDEX nodes_key_" plan) plan)
        (is (= ["pay"] (first (sel {:where {"name" "pay"}}))))))
    (testing "hide a type"
      (let [hide (fn [t] (:ids (scenes/replay typed (first (scenes/checked [{:step "show" :ids ["pay" "auth"]} {:step "hide" :type t}])))))]
        (is (= [] (hide "Service")))
        ;; a type the ontology lacks is a problem the view says, not a hide that does nothing
        (is (= [] (hide "Other")))
        (is (re-find #"no type «Other»" (first (:problems (first (:steps (scenes/replay typed (first (scenes/checked [{:step "show" :ids ["pay"]} {:step "hide" :type "Other"}])))))))))))))

(deftest a-filter-is-a-condition-checked-against-the-ontology
  (is (nil? (:error typed-made)) (pr-str typed-made))
  (let [run (fn [& steps] (let [[r p] (scenes/checked (vec steps))] (is (nil? p) (pr-str p)) (scenes/replay typed r)))
        f (fn [text] (:ids (run {:step "filter" :where text})))]
    (is (= ["auth" "pay"] (f "team = \"alpha\"")))
    (is (= ["auth" "pay"] (f "where type = Service and team = 'alpha'")) "a leading WHERE, a bare word as a value")
    (is (= ["mail" "pay" "ship"] (f "replicas >= 2")))
    (is (= ["pay" "ship"] (f "team = \"alpha\" and replicas > 1 or team = 'gamma'")) "AND binds tighter than OR")
    (is (= ["auth"] (f "team = \"alpha\" and not (replicas > 1)")))
    (is (= ["mail" "ship"] (f "team in ('beta', 'gamma')")))
    (is (= ["auth" "pay"] (f "team not in ('beta', 'gamma')")))
    (is (= ["mail" "ship"] (f "team != \"alpha\"")))
    (is (= ["mail"] (f "title like \"%mail\"")))
    (is (= ["pay"] (f "name = \"pay\"")))
    (is (= [] (f "team is null")))
    (is (= 4 (count (f "team is not null and not reviewed"))))
    (is (= [] (f "reviewed")))
    (testing "a type by its title, any case"
      (is (= 4 (count (f "type = service")))))
    (testing "after other steps it narrows the scene; first, it makes it"
      (is (= ["pay"] (:ids (run {:step "show" :ids ["pay" "mail"]} {:step "filter" :where "team = \"alpha\""}))))
      (is (= {:total 2 :rows 2 :step "filter"} (last (:steps (run {:step "filter" :where "team = \"alpha\""}))))))
    (testing "text that does not read is no step; a name the ontology lacks matches nothing and says why"
      (is (some? (second (scenes/checked [{:step "filter" :where "team = "}]))))
      (is (some? (second (scenes/checked [{:step "filter" :where "team = \"a\" replicas = 1"}]))))
      (let [r (run {:step "filter" :where "tean = \"alpha\""})]
        (is (= [] (:ids r)))
        (is (re-find #"no field «tean»" (first (:problems (first (:steps r))))))))
    (testing "every problem is named: an unknown type, a number compared with text"
      (is (= 2 (count (:problems (scenes/check-filter typed "type = Server and replicas = \"three\"")))))
      (is (= {:ok true} (scenes/check-filter typed "type = Service and replicas = 3"))))))

(deftest a-query-is-read-checked-and-run-as-one-statement
  (is (nil? (:error typed-made)) (pr-str typed-made))
  (let [q (fn [g text] (let [r (scenes/run-query g text)] (is (empty? (get-in r [:info :problems])) (str text " → " (pr-str (:info r)))) (:ids r)))
        why (fn [g text] (get-in (scenes/run-query g text) [:info :problems]))]
    (testing "typed nodes, their fields, the built-ins"
      (is (= ["auth" "pay"] (q typed "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s ORDER BY s.title")))
      (is (= ["auth" "mail" "pay" "ship"] (q typed "MATCH (s) WHERE s:Service RETURN s ORDER BY s.id")) "a type test in WHERE")
      (is (= ["auth" "mail" "pay" "ship"] (q typed "MATCH (s) WHERE s.type = Service RETURN s ORDER BY s.id")) "the same as s.type")
      (is (= [] (q typed "MATCH (s) WHERE s.type <> Service RETURN s")))
      (is (= ["mail"] (q typed "MATCH (s:service {team: \"beta\"}) RETURN s")) "a type by any case; {field: value}")
      (is (= ["ship" "pay"] (q typed "MATCH (s:Service) WHERE s.replicas >= 3 RETURN s ORDER BY s.replicas DESC")))
      (is (= ["auth"] (q typed "MATCH (s) WHERE s.title STARTS WITH 'Сервис a' RETURN s")))
      (is (= ["mail" "ship"] (q typed "match (s:Service) where not s.team in ['alpha'] return s order by s.id")))
      (is (= ["auth" "mail" "pay" "ship"] (q typed "MATCH (s:Service) WHERE NOT s.reviewed AND s.name IS NOT NULL RETURN DISTINCT s ORDER BY s.id")))
      (is (= ["pay"] (q typed "MATCH (s:Service) WHERE s.name = 'pay' OR s.replicas > 4 AND s.team = 'nobody' RETURN s")) "AND binds tighter"))
    (testing "the ontology answers first: every problem named, nothing run"
      (let [ps (why typed "MATCH (s:Servise) WHERE s.tean = 1 RETURN s, t")]
        (is (= 4 (count ps)) (pr-str ps))
        (is (some #(re-find #"no type «Servise»" %) ps))
        (is (some #{"did you mean «Service»?"} ps) "a slip names the type meant")
        (is (some #(re-find #"«t» is not in any MATCH" %) ps)))
      (is (re-find #"«replicas» is number" (first (why typed "MATCH (s:Service) WHERE s.replicas = 'three' RETURN s"))))
      (is (re-find #"share a node" (first (why typed "MATCH (a:Service), (b:Service) RETURN a")))))
    (testing "links of one step and of several, each way, paths"
      (is (= ["c3" "c2"] (q gen "MATCH (a {id: 'c3'})-[:requires]->(b) RETURN a, b")))
      (is (= ["c1" "c0"] (q gen "MATCH (a)-[:requires]->(b {id: 'c0'}) RETURN a, b")))
      (is (= #{"c3" "c4" "c5"} (set (q gen "MATCH (a)-[:requires*1..3]->(b {id: 'c2'}) RETURN a"))) "walked back from the end that is narrow")
      (is (= #{"c1" "c0"} (set (q gen "MATCH (a {id: 'c2'})-[*..2]->(b) RETURN b"))) "any relation, up to 2")
      (is (= #{"c3" "c1"} (set (q gen "MATCH (a {id: 'c2'})-[:requires]-(b) RETURN b"))) "either way")
      (is (= #{"d2" "d1a" "d1b" "d0"} (set (q gen "MATCH p = (a {id: 'd2'})-[:requires*2]->(b {id: 'd0'}) RETURN p"))) "a path's every node")
      (is (= ["x"] (q gen "MATCH (h {id: 'h'})-[r:`see-also`]->(t) RETURN t")) "a relation by id, in backticks")
      (is (re-find #"no relation «see_also»" (first (why gen "MATCH (h)-[:see_also]->(t) RETURN t"))))
      (is (= 120 (count (q gen "MATCH (s)-[:requires]->(h {id: 'h'}) RETURN DISTINCT s"))))
      (is (= 5 (count (q gen "MATCH (s)-[:requires]->(h {id: 'h'}) RETURN s LIMIT 5")))))
    (testing "as a view's step: it makes the scene; the text must read"
      (let [[r p] (scenes/checked [{:step "query" :text "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s ORDER BY s.id"}])]
        (is (nil? p))
        (is (= ["auth" "pay"] (:ids (scenes/replay typed r)))))
      (is (some? (second (scenes/checked [{:step "query" :text "MATCH (s RETURN s"}])))))
    (testing "a query that runs too long is stopped and says so"
      (with-redefs [scenes/query-ms 0]
        (is (re-find #"ran longer" (str (first (why gen "MATCH (a)-[*1..6]-(b) RETURN a, b")))))))))

(deftest filters-are-kept-under-the-ontology
  (is (nil? (:error typed-made)) (pr-str typed-made))
  (let [[st made] (scenes/save-filter! typed {:title "Альфа" :text "team = \"alpha\"" :owner "Аня"})]
    (is (= 200 st) (pr-str made))
    (is (= {:title "Альфа" :text "team = \"alpha\"" :owner "Аня" :scope "urn:test:scenes:onto"} (select-keys made [:title :text :owner :scope])))
    (is (= [(:id made)] (map :id (scenes/filters typed))))
    (testing "refused before it is stored when the ontology does not answer it"
      (let [[st2 body] (scenes/save-filter! typed {:title "Нет" :text "tean = 1"})]
        (is (= 400 st2))
        (is (re-find #"no field «tean»" (first (:problems body))))
        (is (= 1 (count (scenes/filters typed))))))
    (testing "updated in place by its id; another ontology's graph does not list it"
      (is (= "replicas > 2" (:text (second (scenes/save-filter! typed {:id (:id made) :title "Большие" :text "replicas > 2"})))))
      (is (= ["Большие"] (map :title (scenes/filters typed))))
      (is (= [] (scenes/filters gen)))
      (is (= 409 (first (scenes/save-filter! gen {:id (:id made) :title "x" :text "not reviewed"})))))
    (is (= 200 (first (scenes/delete-filter! typed (:id made)))))
    (is (= [] (scenes/filters typed)))
    (is (= 404 (first (scenes/delete-filter! typed (:id made)))))))

;; a graph to search: two topics about deployment (one through its material), one not
(def find-g "urn:test:scenes:find")
(defonce find-made
  (graphs/append! find-g (tm/learning [(e find-g "f1" [:node-set "dep" {:title "Deployment pipeline"}] [:node-set "roll" {:title "Rollout"}]
                                          [:node-set "other" {:title "Billing"}]
                                          [:node-set "o1" {:concept-id "roll" :kind :explanation :level :novice :locale "en" :origin :authored
                                                           :text "a rollout is a staged deployment" :is :object}])])
                  0))

;; two cliques of 12 joined by one link: two galaxies, a5's with b0 on its border
(def galaxy-g "urn:test:scenes:galaxy")
(defonce galaxy-made
  (let [topics (fn [p] (for [i (range 12)] [:node-set (str p i) {:title (str "Тема " p i) :kind :Concept}]))
        clique (fn [p] (for [i (range 12) j (range i)] (req (str p i) (str p j))))]
    (graphs/append! galaxy-g (tm/learning [(apply e galaxy-g "e1" (concat (topics "a") (topics "b") (clique "a") (clique "b") [(req "a11" "b0")]))]) 0)))

(deftest find-says-why-each-matched
  (is (nil? (:error find-made)) (pr-str find-made))
  (let [g find-g]
    (let [r (step g {:step "find" :query "deployment"})
          info (info r)]
      (is (= #{"dep" "roll"} (set (:ids r))) "a hit on material counts for its topic")
      (is (false? (:meaning info)) "no model here: words only, and said so")
      (is (every? #(= "words" (second %)) (:hits info))))))

(deftest galaxy-step-takes-members-and-border
  (is (nil? (:error galaxy-made)) (pr-str galaxy-made))
  (let [gid galaxy-g]
    (let [r (step gid {:step "galaxy" :hub "a5"})
          info (info r)]
      (is (= (set (concat (map #(str "a" %) (range 12)) ["b0"])) (set (:ids r))))
      (is (= 13 (:total info)) "its 12 members and its border")
      (is (= [["b0"]] (map :ids (:border info))))
      (is (= 12 (count (:ids (step gid {:step "galaxy" :hub "a5" :border false}))))))
    (is (= ["solo"] (:missing (info (step gid {:step "galaxy" :hub "solo"})))))))

;; --- cycles: the topics on a directed loop ------------------------------------------------

;; a 5-cycle and a 3-cycle (generalizes), a DAG hanging off them, a 2-cycle of
;; part-of, a topic that generalizes itself, a topic in no loop
(def cyc "urn:test:scenes:cycles")
(defonce cyc-made
  (let [gen (fn [a b] [:edge-set a :generalizes b {}])]
    (graphs/append! cyc [(apply e cyc "y1"
                                (concat [tm/loose-bind] (map topic ["a1" "a2" "a3" "a4" "a5" "b1" "b2" "b3" "d1" "d2" "d3" "p1" "p2" "me" "lone"])
                                        [(gen "a3" "a4") (gen "a1" "a2") (gen "a2" "a3") (gen "a4" "a5") (gen "a5" "a1") (gen "a2" "a4")
                                         (gen "b2" "b3") (gen "b3" "b1") (gen "b1" "b2")
                                         (gen "a1" "d1") (gen "d1" "d2") (gen "d1" "d3") (gen "d3" "d2") (gen "b1" "d3")
                                         [:edge-set "p1" :part-of "p2" {}] [:edge-set "p2" :part-of "p1" {}]
                                         (gen "me" "me")]))]
                    0)))

(deftest cycles-finds-exactly-the-looped-topics
  (is (nil? (:error cyc-made)) (pr-str cyc-made))
  (let [run (fn [m] (let [r (step cyc (merge {:step "cycles"} m))] [(:ids r) (info r)]))
        [ids i] (run {})]
    (testing "every component, biggest first, each in the order its links run from its smallest id"
      (is (= [["a1" "a2" "a3" "a4" "a5"] ["b1" "b2" "b3"] ["p1" "p2"] ["me"]] (:cycles i)))
      (is (= ["a1" "a2" "a3" "a4" "a5" "b1" "b2" "b3" "p1" "p2" "me"] ids) "the DAG part and the lone topic are not in it")
      (is (= [4 11] [(:count i) (:topics i)])))
    (testing "of one relation"
      (is (= [["a1" "a2" "a3" "a4" "a5"] ["b1" "b2" "b3"] ["me"]] (:cycles (second (run {:relation "generalizes"})))))
      (is (= [["p1" "p2"]] (:cycles (second (run {:relation "part-of"})))))
      (is (= [] (first (run {:relation "requires"})))))
    (testing "cut at the limit, the last component too"
      (let [[ids i] (run {:limit 6})]
        (is (= ["a1" "a2" "a3" "a4" "a5" "b1"] ids))
        (is (true? (:more i)) "its LIMIT reached")
        (is (= 4 (:count i)))))
    (testing "deterministic: two runs, and the fold's graph (the stdio server) give the same answer"
      (let [kg (:kg (graphs/kg-of cyc))]
        (is (= (scenes/cycles-of cyc nil 2000) (scenes/cycles-of cyc nil 2000) (gt/kg-cycles kg nil 2000)))
        (is (= (scenes/cycles-of cyc "part-of" 2000) (gt/kg-cycles kg :part-of 2000)))))
    (testing "MCP: find-cycles, the same text on a small graph (the fold) and read in parts (SQL)"
      (let [call #(get-in (mcp/handle {:id 1 :method "tools/call" :params {:name "find-cycles" :arguments (merge {:graph cyc} %)}}) [:result :content 0 :text])
            small (call {})]
        (is (str/includes? small "4 cycles") small)
        (is (str/includes? small "1. 5 topics: Тема a1 (a1) → Тема a2 (a2) → Тема a3 (a3) → Тема a4 (a4) → Тема a5 (a5)") small)
        (is (str/includes? small "4. 1 topic: Тема me (me)") small)
        (with-redefs [graphs/big? (constantly true)]
          (is (= small (call {})) "read in SQL parts: byte for byte"))
        (is (str/includes? (call {:relation "nope"}) "no relation nope"))
        (is (str/includes? (call {:relation "requires"}) "no cycles"))))))

;; --- a demo log: the steps agree with the folded graph ---------------------------------

(defn- read-log [path]
  (with-open [r (PushbackReader. (io/reader path))]
    (vec (take-while some? (repeatedly #(edn/read {:eof nil} r))))))

(deftest steps-on-a-demo-log-agree-with-the-fold
  (let [gid "urn:test:scenes:sql"
        evs (tm/bound (read-log "../test/fixtures/sql.en.edn"))
        _ (graphs/append! gid evs 0)
        kg (fold/kg evs)
        links (for [{:keys [from to type]} (:edges kg) :when (not= :grounded-in type)] [from to])
        nbrs (reduce (fn [m [a b]] (-> m (update a (fnil conj #{}) b) (update b (fnil conj #{}) a))) {} links)
        hub (key (apply max-key (comp count val) (sort-by key nbrs)))
        dist (fn [a] (loop [d {a 0} fr [a] k 0]
                       (if (empty? fr) d
                           (let [nx (distinct (remove d (mapcat nbrs fr)))]
                             (recur (into d (map #(vector % (inc k)) nx)) nx (inc k))))))]
    (testing "expand: the hub's neighbours, as the fold has them"
      (is (= (conj (get nbrs hub) hub) (set (:ids (step gid {:step "expand" :id hub :limit 2000}))))))
    (testing "path: as short as a walk over the fold's graph, each step a link"
      (doseq [[a b] (take 12 (partition 2 (let [l (java.util.ArrayList. (sort (keys nbrs)))] (java.util.Collections/shuffle l (java.util.Random. 7)) l)))]
        (let [want (get (dist a) b)
              info (info (step gid {:step "path" :from a :to b :max-length 12}))]
          (if want
            (do (is (= want (:length info)) (str a " → " b))
                (doseq [p (:paths info) [x y] (partition 2 1 p)] (is (contains? (get nbrs x) y))))
            (is (empty? (:paths info)))))))))

;; a 1 KB view of 20 parts filled the server's heap (2026-12-25): the work doubled with
;; every part — counted, not timed: the parser's steps, which no slow machine changes
(deftest a-views-reading-grows-with-its-parts-not-doubles
  (let [steps (fn [text] (let [n (atom 0) f gll/push-message]
                           (with-redefs [gll/push-message (fn [& a] (swap! n inc) (apply f a))] (query/parse-view text))
                           @n))
        parts (fn [n part] (str/join " UNION " (repeat n part)))
        linear? (fn [part tail] (< (steps (str (parts 12 part) tail)) (* 2.5 (steps (str (parts 6 part) tail)))))]
    (doseq [part ["MATCH (n) WHERE n.title = 'a' RETURN n" "MATCH (n) WHERE active RETURN n" "MATCH (n) WHERE n.t IN [a, 'b'] RETURN n" "MATCH (n) RETURN n"]
            tail ["" " UNION x" " "]]   ; read, not readable at its end, a blank behind it
      (is (linear? part tail) (pr-str part tail)))
    (when (linear? "MATCH (n) WHERE active RETURN n" " UNION x")
      (is (= query/max-parts (count (:parts (query/parse-view (parts query/max-parts "MATCH (n) WHERE n.title = 'a' RETURN n"))))))
      (is (= [:too-many-parts] (map :key (:problems (query/parse-view (parts (inc query/max-parts) "MATCH (n) WHERE active RETURN n")))))))))

;; 57 KB of conditions held the whole server for minutes and then its heap (2026-12-25)
(deftest a-huge-query-is-refused-before-it-is-read
  (let [read-steps (atom 0) f gll/push-message
        problems (fn [text] (reset! read-steps 0)
                   (with-redefs [gll/push-message (fn [& a] (swap! read-steps inc) (apply f a))]
                     (first (second (scenes/checked [{:step "query" :text text}])))))
        where #(str "MATCH (n) WHERE " % " RETURN n")
        times (fn [n s] (apply str (repeat n s)))
        named (fn [n] (where (str "n.id IN [" (str/join ", " (map #(str "'t" % "'") (range n))) "]")))]
    (testing "each limit said in a sentence, the reader never started"
      (doseq [[limit text] {"conditions" (where (str/join " AND " (repeat 200 "n.a = 'x' OR b")))
                            ;; a backslash in backticks is a whole name; OR and -1, 1 and OR need no space between
                            "conditions " (where (str "n.`a\\` = 1 " (times 400 "AND n.`b` = 1 ")))
                            "conditions  " (where (str "a" (times 400 " or-1=a")))
                            "conditions   " (where (str "a=1" (times 400 "or a=1")))
                            "nested" (where (str (times 60 "(") "a" (times 60 ")")))
                            "words" (named 4000)
                            "characters" (where (str "n.a = '" (times 5000 "x") "'"))}
              :let [p (problems text)]]
        (is (re-find (re-pattern (str/trim limit)) (pr-str p)) limit)
        (is (zero? @read-steps) limit)))
    (testing "what a long session makes is still read: 2 000 nodes named, 49 steps more"
      (is (nil? (second (scenes/checked (into [{:step "show" :ids (mapv #(str "t-and `or' (not \\" %) (range 2000))}]
                                              (repeat 49 {:step "expand" :id "t1" :relation "requires" :direction "out"})))))))
    (testing "fifty steps, each within the limits, are counted together: none is read"
      (reset! read-steps 0)
      (with-redefs [gll/push-message (fn [& a] (swap! read-steps inc) (apply f a))]
        (is (re-find #"words" (pr-str (second (scenes/checked (vec (repeat 50 {:step "query" :text (named 100)}))))))))
      (is (zero? @read-steps)))
    (testing "links, links of several steps or nested EXISTS past the database's own limits: said, not thrown"
      (doseq [text [(str "MATCH (n)" (times 40 "-->()") " RETURN n") (str "MATCH (n)" (times 5 "-[*1..2]-()") " RETURN n") (where (str (times 48 "EXISTS {(n)-->() WHERE ") "n.a = 1" (times 48 "}")))]]
        (is (re-find #"more links or nested conditions" (str (-> (scenes/run-view gen text) :steps first :problems first))))))
    (testing "a long pattern is refused, and a slow comparison in few rows is stopped at the budget (it ran 49 s past it)"
      (is (re-find #"LIKE pattern has at most 100" (pr-str (:problems (query/check-filter (str "title LIKE '%" (times 100 "a") "'") (scenes/vocabulary gen))))))
      (let [t (System/nanoTime)]
        (is (:timeout (try (proj/rows-within @graphs/db 200 (str "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c WHERE x<150)"
                                                                " SELECT x FROM c WHERE replace(printf('%20000d', x), ' ', 'a') LIKE ?") [(str "%" (times 990 "a") "b")])
                           (catch clojure.lang.ExceptionInfo e (ex-data e)))))
        (is (> 5e9 (- (System/nanoTime) t)) "150 rows whole take over ten seconds")))
    (testing "names the ontology lacks: the first problems told, the name meant looked for that often"
      (let [asked (atom 0) distance @#'query/distance]
        (with-redefs-fn {#'query/distance (fn [& a] (swap! asked inc) (apply distance a))}
          #(let [voc (scenes/vocabulary gen) names (count (:types voc))]
             (is (<= 1 (count (:problems (query/check-view (str "MATCH (n:" (str/join "|" (map (fn [i] (str "Concep" i)) (range 280))) ") RETURN n") voc))) (* 2 query/max-problems)))
             (is (<= @asked (* query/max-problems 3 names)))))))))

;; a view of 500 nodes waited 8.7 s behind another person's large texts (2026-12-25)
(deftest an-ordinary-view-waits-for-no-dear-one
  (let [gate (promise) inside (atom 0) parse insta/parse
        named (fn [n k] (str "MATCH (n) WHERE n.id IN ['" k "'" (apply str (map #(str ",'t" % "'") (range n))) "] RETURN n"))]
    (with-redefs [insta/parse (fn [p s & more] (when (< 20000 (count s)) (swap! inside inc) (deref gate 60000 nil)) (apply parse p s more))]
      (let [dear (mapv #(future (query/parse-view (named 3000 %))) (range 4))]
        (loop [i 0] (when (and (< i 50) (< @inside 2)) (Thread/sleep 100) (recur (inc i))))
        (is (= 1 (count (:parts (deref (future (query/parse-view (named 500 "x"))) 10000 nil)))) "read while the dear ones stand")
        (is (= 2 @inside) "two dear ones at a time: more ran a server out of memory")
        (deliver gate true)
        (is (every? #(:parts (deref % 60000 nil)) dear) "and each has its turn")))))

;; the guard reads a competency question under its graph's lock and the database's: a write that
;; waited there for its turn behind two large texts held up every graph with it (2026-12-26)
(deftest a-write-waits-for-nobodys-dear-text
  (let [gate (promise) inside (atom 0) parse insta/parse
        many (fn [k n] (str "MATCH (s:Service) WHERE s.team = '" k "'" (str/join (repeat n " OR s.team = 'x'")) " RETURN s"))
        cq (fn [id q] {:ev/id id :ev/ns typed :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:node-set id {:question (str "Q " id) :query q :is :cq}]]})
        soon #(deref (future (%)) 10000 :waits)]
    (is (nil? (:error typed-made)) (pr-str typed-made))
    (with-redefs [insta/parse (fn [p s & more] (when (< 4000 (count s)) (swap! inside inc) (deref gate 60000 nil)) (apply parse p s more))]
      (let [dear (mapv #(future (query/parse-view (many % 250))) ["a" "b"])]
        (loop [i 0] (when (and (< i 50) (< @inside 2)) (Thread/sleep 100) (recur (inc i))))
        (is (= 2 @inside) "both turns taken")
        (let [r (soon (fn [] (graphs/append! typed [(cq "cq-dear" (many "beta" 120))] 0)))]
          (is (and (map? r) (nil? (:error r))) (str "written while they stand: " (pr-str r))))
        (is (= [] (:problems (soon (fn [] (scenes/check-change typed (:ops (cq "cq-dear2" (many "beta" 121))) "t"))))))
        (is (= :invalid-schema (get-in (soon (fn [] (graphs/append! typed [(cq "cq-long" (many "beta" 250))] 0))) [:error :error])) "too long to store: refused, not read")
        (is (= 2 @inside))
        (deliver gate true)
        (is (every? #(:parts (deref % 60000 nil)) dear))))))

;; two steps of 40 queries each were saved as one view of 80, which never opened (2026-12-25)
(deftest a-view-is-saved-only-as-it-opens
  (let [recipe (fn [n] (vec (repeat 2 {:step "query" :text (str/join " UNION " (repeat n "MATCH (n) RETURN n"))})))
        save #(scenes/save! gen {:title "big" :recipe (recipe %)})]
    (is (= [400 ["a view joins at most 50 queries"]] (let [[st b] (save 40)] [st (:problems b)])))
    (let [[st v] (save 25)]
      (is (= 200 st))
      (is (nil? (:problems (query/parse-view (:text (first (:recipe v))))))))))

(deftest every-view-is-one-query
  (is (= 1 (:seq gen-made)) (pr-str gen-made))
  (let [ids #(:ids (scenes/run-view gen %))]
    (testing "parts joined left to right: UNION adds, EXCEPT takes away, INTERSECT keeps"
      (is (= ["c0" "c1" "d0" "d1a" "d2" "d1b"]
             (ids "MATCH (n) WHERE n.id IN ['c0', 'c1'] RETURN n UNION CALL path('d0', 'd2') YIELD n RETURN n")))
      (is (= ["c0" "c1" "d0" "d1a" "d2"]
             (ids "MATCH (n) WHERE n.id IN ['c0', 'c1'] RETURN n UNION CALL path('d0', 'd2') YIELD n RETURN n EXCEPT MATCH (n) WHERE n.id IN ['d1b'] RETURN n")))
      (is (= ["c1"] (ids "MATCH (n) WHERE n.id IN ['c0', 'c1', 'd0'] RETURN n INTERSECT MATCH (n)-[:requires]->(:Concept) RETURN n"))
          "INTERSECT read among the nodes shown so far")
      (is (= ["c0" "d0"] (ids "MATCH (n) WHERE n.id IN ['c0'] RETURN n UNION MATCH (n) WHERE n.id IN ['d0'] RETURN n"))
          "UNION adds nodes not yet shown (never read only among them)"))
    (testing "CALL window: the nodes the map holds around a node, it first"
      (let [w (ids "CALL window('c5') YIELD n RETURN n")]
        (is (= "c5" (first w)))
        (is (= (count w) (count (set w))))
        (is (= #{"c4" "c6"} (set (take 2 (rest w)))) "its neighbours next")))
    (testing "each part's info names its step; EXCEPT says how many it took"
      (let [{:keys [steps]} (scenes/run-view gen "MATCH (n) WHERE n.id IN ['c0', 'nope'] RETURN n EXCEPT MATCH (n) WHERE n.id IN ['c0'] RETURN n")]
        (is (= ["show" "hide"] (map :step steps)))
        (is (= ["nope"] (:missing (first steps))) "a node named that is not there: said")
        (is (= 1 (:hidden (second steps))))))
    (testing "a part the ontology does not answer: nothing, and why"
      (is (re-find #"no type «Nope»" (first (:problems (first (:steps (scenes/run-view gen "MATCH (n) RETURN n UNION MATCH (x:Nope) RETURN x")))))))))
  (testing "a view saved as steps (before 2026-12-20) is kept as its query at the next start"
    (let [[_ v] (scenes/save! gen {:title "Старый" :recipe [{:step "show" :ids ["c0"]}]})
          old [{:step "show" :ids ["c0"]} {:step "expand" :id "c0"}]]
      (#'scenes/x! "UPDATE views SET recipe=? WHERE id=?" (json/write-str old) (:id v))
      (is (= old (:recipe (scenes/saved-view (:id v)))) "as stored before")
      (scenes/as-queries!)
      (is (= [{:step "query" :text (query/view-text old)}] (:recipe (scenes/saved-view (:id v)))))
      (is (= ["c0" "c1"] (:ids (scenes/replay gen (:recipe (scenes/saved-view (:id v))))))))))

;; --- saved views ---------------------------------------------------------------------------

(deftest views-are-kept-beside-the-graph
  (let [recipe [{:step "expand" :id "h" :limit 3}]
        save (fn [v] (scenes/save! gen v))
        [s1 mine] (save {:title "Хаб" :recipe recipe :owner "Аня"})
        [_ team] (save {:title "Для всех" :prompt "покажи хаб" :recipe recipe :owner "Аня" :pinned true})
        [_ other] (save {:title "Чужой" :recipe recipe :owner "Борис"})]
    (is (= 200 s1))
    (is (= {:title "Хаб" :owner "Аня" :pinned false :graph gen :recipe [{:step "query" :text (query/view-text recipe)}]}
           (select-keys mine [:title :owner :pinned :graph :recipe])) "kept as its query")
    (is (= 12 (count (:id mine))))
    (testing "listed: every pinned one and the caller's own; another's is unlisted, not hidden"
      (is (= [(:id team) (:id mine)] (filterv #{(:id team) (:id mine) (:id other)} (map :id (scenes/views gen "Аня")))) "pinned first")
      (is (= [(:id team) (:id other)] (filterv #{(:id team) (:id mine) (:id other)} (map :id (scenes/views gen "Борис")))))
      (is (= [(:id team)] (filterv #{(:id team) (:id mine) (:id other)} (map :id (scenes/views gen nil)))))
      (is (= "Хаб" (:title (scenes/saved-view (:id mine)))) "anyone with its id reads it")
      (let [[_ anon] (save {:title "Без имени" :recipe recipe})]
        (is (some #{(:id anon)} (map :id (scenes/views gen nil))) "saved with no name: listed for a client with none")
        (is (some #{(:id anon)} (map :id (scenes/views gen ""))))
        (is (not-any? #{(:id anon)} (map :id (scenes/views gen "Аня"))))))
    (testing "updated in place: same id, its owner kept"
      (let [[s v] (save {:id (:id mine) :title "Хаб, переименован" :recipe recipe :owner "Борис" :pinned true})]
        (is (= [200 (:id mine) "Аня" true] [s (:id v) (:owner v) (:pinned v)]))
        (is (= "Хаб, переименован" (:title (scenes/saved-view (:id mine)))))))
    (testing "a stored view replays"
      (let [[r p] (scenes/checked (:recipe (scenes/saved-view (:id team))))]
        (is (nil? p))
        (is (= ["h" "s0" "s1" "s10"] (:ids (scenes/replay gen r))))))
    (testing "refused"
      (is (= 400 (first (save {:title "Плохой" :recipe [{:step "expand"}]}))) "a step missing its topic")
      (is (= 400 (first (save {:title "" :recipe recipe}))))
      (is (= 400 (first (save {:id "../x" :title "x" :recipe recipe}))))
      (is (= 409 (first (scenes/save! typed {:id (:id mine) :title "x" :recipe recipe}))) "an id of another graph's view")
      (is (= 404 (first (scenes/save! "urn:test:scenes:none" {:title "x" :recipe recipe})))))
    (testing "deleted"
      (is (= [200 {:deleted (:id other)}] (scenes/delete! gen (:id other))))
      (is (nil? (scenes/saved-view (:id other))))
      (is (= 404 (first (scenes/delete! gen (:id other))))))
    (testing "a deleted graph takes its views with it"
      (let [g "urn:test:scenes:doomed"]
        (graphs/append! g (tm/learning [(e g "x1" (topic "a"))]) 0)
        (let [[_ v] (scenes/save! g {:title "Обречённый" :recipe [{:step "show" :ids ["a"]}] :pinned true})]
          (is (some? (scenes/saved-view (:id v))))
          (graphs/delete! g)
          (is (nil? (scenes/saved-view (:id v))))
          (is (empty? (scenes/views g nil))))))))

;; --- MCP: agents traverse, and open the team's views ---------------------------------------

(deftest agents-traverse-over-mcp
  (let [call (fn [tool args] (let [r (:result (mcp/handle {:id 1 :method "tools/call" :params {:name tool :arguments args}}))]
                               [(get-in r [:content 0 :text]) (:isError r)]))
        listed (set (map :name (get-in (mcp/handle {:id 1 :method "tools/list"}) [:result :tools])))]
    (is (every? listed ["expand-node" "find-paths" "select-nodes" "list-views" "open-view"]))
    (let [[text err] (call "find-paths" {:graph gen :from "d0" :to "d2"})]
      (is (not err))
      (is (str/includes? text "shortest chains (2 links): Тема d0 (d0) → Тема d1a (d1a) → Тема d2 (d2) | Тема d0 (d0) → Тема d1b (d1b) → Тема d2 (d2)") text))
    (is (str/includes? (first (call "find-paths" {:graph gen :from "c0" :to "lone"})) "no path within 6 links"))
    (let [[text] (call "expand-node" {:graph gen :id "h" :limit 2})]
      (is (str/includes? text "3 topics in the scene") text)
      (is (str/includes? text "Тема h (h) [Concept] · 119 more links outside the scene") text)
      (is (str/includes? text "more neighbours than shown")))
    (is (str/includes? (first (call "select-nodes" {:graph typed :type "Service" :where {:team "alpha"}})) "Сервис auth (auth) [Service]"))
    (is (second (call "expand-node" {:graph gen})) "a step missing its node is an error")
    (let [[_ v] (scenes/save! gen {:title "Ромб" :prompt "как связаны d0 и d2" :recipe [{:step "path" :from "d0" :to "d2"}] :pinned true})
          [_ mine] (scenes/save! gen {:title "Личный" :recipe [{:step "show" :ids ["c0"]}] :owner "Аня"})
          [text] (call "list-views" {:graph gen})]
      (is (str/includes? text (str (:id v) " — Ромб («как связаны d0 и d2») · path")))
      (is (not (str/includes? text (:id mine))) "a personal view is not listed")
      (is (str/includes? (first (call "open-view" {:id (:id v)})) "shortest chains (2 links)"))
      (is (second (call "open-view" {:id "nope"}))))))

;; --- the in-app assistant: MCP's read tools, same run (POST /api/graph/tools) --------------

(deftest the-app-reads-through-the-mcp-read-tools
  (let [listed (mcp/read-tools)
        via-mcp (fn [tool args] (get-in (mcp/handle {:id 1 :method "tools/call" :params {:name tool :arguments (assoc args :graph gen)}})
                                        [:result :content 0 :text]))]
    (is (= #{"describe-ontology" "list-nodes" "search-nodes" "open-node" "list-edges" "check-model" "check-cqs" "find-cycles" "validate-json" "get-schema" "list-conversations" "search-conversations" "open-conversation"}
           (set (map :name listed))) "graph-tools' reads, no source tools, no traversal, no writes")
    (is (not-any? #(get-in % [:inputSchema :properties :graph]) listed) "the app names its open graph itself")
    (is (every? #(and (seq (:description %)) (= "object" (get-in % [:inputSchema :type]))) listed))
    (doseq [[tool args] [["open-node" {:id "h"}] ["search-nodes" {:query "Тема d1a"}] ["list-edges" {:node "d2"}] ["describe-ontology" {}]]]
      (is (= [(via-mcp tool args) false] (mcp/run-read-tool gen tool args)) (str tool " answers as tools/call does")))
    (is (str/includes? (first (mcp/run-read-tool gen "open-node" {:id "h"})) "Тема h"))
    (is (= true (second (mcp/run-read-tool "urn:test:none" "open-node" {:id "h"}))) "an unknown graph is an error the model reads")
    (let [before @config/current]
      (try (swap! config/current assoc-in [:mcp :writes] true)
           (is (some #{"change"} (map :name (get-in (mcp/handle {:id 1 :method "tools/list"}) [:result :tools]))) "agents have writes on")
           (doseq [tool ["change" "create-graph" "list-graphs" "expand-node" "read-source" "nope"]]
             (is (nil? (mcp/run-read-tool gen tool {:nodes [{:id "w" :title "W"}]})) (str tool " is refused to the app")))
           (is (not (some #{"w"} (keys (:concepts (:kg (graphs/kg-of gen)))))) "nothing was written")
           (finally (reset! config/current before))))))

;; --- reviewed (fold/reviewed?, 2026-12-09): counted, queued and read off the projection ---

(def rev "urn:test:scenes:rev")
(defonce rev-made
  (graphs/append! rev [(apply e rev "r1" (concat [tm/bind [:graph-set {:title "Обзор"}]] (map topic ["a" "b" "c" "d"]) [(req "b" "a") (req "c" "a")]))] 0))

(deftest a-review-is-counted-queued-and-read
  (is (= 1 (:seq rev-made)) (pr-str rev-made))
  (is (= {:topics 4 :reviewed 0 } (graphs/review rev)) "a fresh graph: nothing reviewed")
  (let [mark (assoc (e rev "r2" [:node-set "a" {:reviewed true}] [:node-set "b" {:reviewed true}] [:edge-set "b" :requires "a" {:reviewed true}])
                    :ev/actor "a-anna" :ev/ts 1792540800000)]
    (is (= 2 (:seq (graphs/append! rev [mark] 1)))))
  (is (:error (graphs/append! rev [(e rev "r3" [:node-set "c" {:reviewed true}])] 2)) "only a person marks a review")
  (testing "the counter and the queue, off the projection"
    (is (= {:topics 4 :reviewed 2 } (graphs/review rev)))
    (is (= ["c" "d"] (:ids (step rev {:step "unreviewed"}))) "first: the graph's unreviewed topics, by title")
    (is (= {:total 1 :rows 1 :more true} (info (step rev {:step "unreviewed" :limit 1}))) "a page, and that there is more")
    (is (= ["c"] (:ids (scenes/replay rev (first (scenes/checked [{:step "show" :ids ["a" "b" "c"]} {:step "unreviewed"}]))))) "after a step: the scene's own")
    (is (= [] (:ids (step rev {:step "unreviewed" :type "Nope"})))))
  (testing "a reader asks for reviewed nodes only; by default everything, marked"
    (let [call #(get-in (mcp/handle {:id 1 :method "tools/call" :params {:name %1 :arguments (assoc %2 :graph rev)}}) [:result :content 0 :text])]
      (is (str/includes? (call "open-node" {:id "a"}) "reviewed by a-anna on 2026-10-21"))
      (is (str/includes? (call "open-node" {:id "c"}) "not reviewed"))
      (is (str/includes? (call "list-nodes" {}) "c — Тема c [Concept] · not reviewed"))
      (is (not (str/includes? (call "list-nodes" {:reviewed true}) "Тема c")))
      (is (str/includes? (call "list-nodes" {:reviewed true}) "a — Тема a [Concept] · reviewed by a-anna"))
      (is (str/includes? (call "list-edges" {:relation "requires"}) "Тема c (c) —"))
      (is (not (str/includes? (call "list-edges" {:relation "requires" :reviewed true}) "(c)")))
      (is (not (str/includes? (call "search-nodes" {:query "Тема" :reviewed true}) "Тема c")))
      (is (str/includes? (call "search-nodes" {:query "Тема"}) "· not reviewed")))
    (is (= ["a" "b"] (:ids (proj/node-page @graphs/db rev nil 10 true))) "a big graph's list, in SQL")
    (is (= 1 (:total (proj/edge-page @graphs/db rev "requires" nil 10 true)))))
  (testing "a write through the patch API is unreviewed again"
    (is (= 200 (first (patch/apply! {:graph rev :id "rev-p1" :nodes [{:id "a" :definition "иначе"}]} "api"))))
    (is (= {:topics 4 :reviewed 1 } (graphs/review rev)))
    (is (not (fold/reviewed? (get-in (:kg (graphs/kg-of rev)) [:concepts "a"]))))
    (is (fold/reviewed? (get-in (:kg (graphs/kg-of rev)) [:concepts "b"])) "what it did not change keeps its mark")))

(deftest a-query-calls-the-graphs-algorithms
  (is (nil? (:error cyc-made)) (pr-str cyc-made))
  (is (nil? (:error find-made)) (pr-str find-made))
  (is (nil? (:error galaxy-made)) (pr-str galaxy-made))
  (let [q (fn [g text] (let [r (scenes/run-query g text)] (is (empty? (get-in r [:info :problems])) (str text " → " (pr-str (:info r)))) r))]
    (testing "cycles: the nodes in the procedure's order, what it found kept for the map"
      (let [r (q cyc "CALL cycles() YIELD n RETURN n")]
        (is (= ["a1" "a2" "a3" "a4" "a5" "b1" "b2" "b3" "p1" "p2" "me"] (:ids r)))
        (is (= [["a1" "a2" "a3" "a4" "a5"] ["b1" "b2" "b3"] ["p1" "p2"] ["me"]] (get-in r [:info :cycles]))))
      (is (= [["p1" "p2"]] (get-in (q cyc "CALL cycles('part-of') YIELD n RETURN n") [:info :cycles])) "a relation by id"))
    (testing "find, then a pattern from what it found"
      (let [g find-g]
        (is (= #{"dep" "roll"} (set (:ids (q g "CALL find('deployment') YIELD n RETURN n")))))
        (is (= ["roll"] (:ids (q g "CALL find('deployment') YIELD n WHERE n.title STARTS WITH 'Roll' RETURN n"))) "WHERE right after YIELD"))))
  (testing "galaxy: its members and border; a pattern on from them"
    (let [gid galaxy-g]
      (is (= (set (concat (map #(str "a" %) (range 12)) ["b0"])) (set (:ids (scenes/run-query gid "CALL galaxy('a5') YIELD n RETURN n")))))
      (is (= 12 (count (:ids (scenes/run-query gid "CALL galaxy('a5', false) YIELD n RETURN n")))))
      (is (= ["b0"] (:ids (scenes/run-query gid "CALL galaxy('a5', false) YIELD n MATCH (n)-[:requires]->(o) WHERE o.id STARTS WITH 'b' RETURN o"))) "where the galaxy links out")
      (is (re-find #"no node «solo»" (first (get-in (scenes/run-query gid "CALL galaxy('solo') YIELD n RETURN n") [:info :problems]))))))
  (testing "a CALL is checked first"
    (let [ps #(mapv :msg (:problems (query/check % (query/vocabulary (fold/profile (graphs/heads cyc))))))]
      (is (re-find #"no procedure «galaxi»" (first (ps "CALL galaxi('x') YIELD n RETURN n"))))
      (is (re-find #"takes" (first (ps "CALL galaxy() YIELD n RETURN n"))))
      (is (re-find #"is text, not 3" (first (ps "CALL find(3) YIELD n RETURN n"))) "find takes words, not 3")
      (is (re-find #"no relation «parts»" (first (ps "CALL cycles('parts') YIELD n RETURN n")))))))

(deftest the-star-system-is-a-query
  (is (nil? (:error gen-made)) (pr-str gen-made))
  (let [ids #(:ids (scenes/run-query gen %))]
    (is (= "MATCH (c {id: 'c3'})-[]-(n) RETURN DISTINCT c, n ORDER BY n.id LIMIT 50" (query/star-text "c3" {:limit 50})))
    (is (= #{"c3" "c2" "c4"} (set (ids (query/star-text "c3" {:limit 50})))) "both ways, one link")
    (is (= #{"c3" "c2" "c1"} (set (ids (query/star-text "c3" {:direction "out" :depth 2})))) "out, two links")
    (is (= #{"h" "x"} (set (ids (query/star-text "h" {:relation "see-also"})))) "one relation (a name in backticks)")
    (is (= 51 (count (ids (query/star-text "h" {:limit 50})))) "a hub cut at its limit: rows, the centre in each")
    (is (true? (get-in (scenes/run-query gen (query/star-text "h" {:limit 50})) [:info :more])) "and said so")
    (is (= {:id "it's" :relation "see-also" :direction "in" :depth 3}
           (query/star-of (query/star-text "it's" {:relation "see-also" :direction "in" :depth 3}))) "read back: the map lays it out around its centre")
    (is (nil? (query/star-of "MATCH (c {id: 'x'})-[]-(n) WHERE n.title = 'y' RETURN c, n")) "a condition: not a plain star")
    (testing "after other steps it ADDS, as Add neighbours always did"
      (let [[r p] (scenes/checked [{:step "show" :ids ["d0"]} {:step "query" :text (query/star-text "c3" {})}])]
        (is (nil? p))
        (is (= #{"d0" "c3" "c2" "c4"} (set (:ids (scenes/replay gen r)))))))))

(deftest exists-and-tables
  (is (nil? (:error gen-made)) (pr-str gen-made))
  (is (nil? (:error typed-made)) (pr-str typed-made))
  (let [run #(scenes/run-query %1 %2)
        ids #(:ids (run %1 %2))
        tbl #(get-in (run %1 %2) [:info :table])]
    (testing "EXISTS { … } and NOT EXISTS { … }: a pattern from a node outside"
      (is (= #{"c0" "d0" "h" "x" "lone"} (set (filter #(not (str/starts-with? % "s")) (ids gen "MATCH (a) WHERE NOT EXISTS { (a)-[:requires]->() } RETURN a"))))
          "requires nothing: the chain's end, the diamond's foot, the hub, its see-also, the lone one")
      (is (= ["h"] (ids gen "MATCH (a) WHERE EXISTS { (a)-[:`see-also`]->(b) WHERE b.id = 'x' } RETURN a")) "a WHERE inside")
      (is (= #{"d1a" "d1b"} (set (ids gen "MATCH (a) WHERE EXISTS { (a)-[:requires]->(z {id: 'd0'}) } AND EXISTS { (:Concept {id: 'd2'})-[:requires]->(a) } RETURN a"))))
      (let [ps (get-in (run gen "MATCH (a) WHERE EXISTS { (b)-[:requires]->(c) } RETURN a") [:info :problems])]
        (is (re-find #"starts from a node outside it|share a node" (first ps))))
      (is (re-find #"one step" (first (get-in (run gen "MATCH (a) WHERE EXISTS { (a)-[:requires*1..2]->() } RETURN a") [:info :problems])))))
    (testing "a TABLE: counts grouped by fields, by type, ordered by a count"
      (is (= {:columns ["team" "services"] :rows [["alpha" 2] ["beta" 1] ["gamma" 1]]}
             (tbl typed "MATCH (s:Service) RETURN s.team AS team, count(*) AS services ORDER BY services DESC, team")))
      (is (= {:columns ["labels(s)" "count(*)"] :rows [["Service" 4]]} (tbl typed "MATCH (s) RETURN labels(s), count(*)")))
      (is (= [[11]] (:rows (tbl typed "MATCH (s:Service) RETURN sum(s.replicas)"))))
      (is (= [[5 1]] (:rows (tbl typed "MATCH (s:Service) RETURN max(s.replicas), min(s.replicas)"))))
      (is (= [[3]] (:rows (tbl typed "MATCH (s:Service) RETURN count(DISTINCT s.team)"))))
      (testing "a node in a table: its id and title; it is shown on the map too"
        (let [r (run gen "MATCH (h {id: 'h'})<-[:requires]-(s) RETURN h, count(s) AS spokes")]
          (is (= [[{:id "h" :title "Тема h"} 120]] (:rows (get-in r [:info :table]))))
          (is (= ["h"] (:ids r)))))
      (is (= [["Сервис auth" "alpha"]] (:rows (tbl typed "MATCH (s:Service) WHERE s.replicas = 1 RETURN s.title, s.team")))) "fields alone: a table too")
    (testing "checked: a sum of text, a count of a name no MATCH binds"
      (is (re-find #"not a number" (first (get-in (run typed "MATCH (s:Service) RETURN sum(s.team)") [:info :problems]))))
      (is (re-find #"«z» is not in any MATCH" (first (get-in (run typed "MATCH (s:Service) RETURN count(z)") [:info :problems])))))))

(deftest a-competency-question-can-be-a-query
  (is (nil? (:error typed-made)) (pr-str typed-made))
  (let [cq (fn [id q] {:ev/id id :ev/ns typed :ev/actor "t" :ev/ts 1 :ev/type :change
                       :ops [[:node-set id {:question (str "Q " id) :query q :is :cq}]]})
        stored (fn [id q] (graphs/append! typed [(cq id q)] 0))]
    (testing "checked against the ontology at the write: a misfit is refused"
      (let [r (stored "cq-bad" "MATCH (s:Service) WHERE s.tean = 'x' RETURN s")]
        (is (= :bad-query (get-in r [:error :error] (:error r))) (pr-str r))))
    (testing "the nodes it returns are its gaps, counted by the server's report"
      (is (nil? (:error (stored "cq-team" "MATCH (s:Service) WHERE s.team = 'beta' OR s.team = 'gamma' RETURN s"))))
      (let [row (some #(when (= "cq-team" (:id %)) %) (:cqs (questions/report typed)))]
        (is (= 2 (get-in row [:check :count])))
        (is (= #{"mail" "ship"} (set (get-in row [:check :gaps]))))))))

;; a graph whose events carry their recorded times: 1000, 2000, 3000
(def history-g "urn:test:scenes:history")
(defn- at [id ms & ops] {:ev/id id :ev/ns history-g :ev/actor "t" :ev/ts ms :ev/recorded ms :ev/type :change :ops (vec ops)})
(defonce history-made
  (do (graphs/append! history-g (tm/learning [(at "h1" 1000 [:graph-set {:title "История"}] (topic "a") (topic "b") (req "a" "b"))]) 0)
      (graphs/append! history-g [(at "h2" 2000 (topic "c") (req "c" "b") [:node-set "a" {:title "Тема a, переименована"}])] 0)
      (graphs/append! history-g [(at "h3" 3000 [:node-remove "b"])] 0)))

(deftest a-view-is-compared-with-the-graph-as-recorded-then
  (is (nil? (:error history-made)) (pr-str history-made))
  (is (= [0 1 2 3] (map #(graphs/seq-at history-g %) [500 1500 2500 3500])) "a date → how many events were taken in by then")
  (let [r (scenes/compare-at history-g {:text "MATCH (t) RETURN t" :at 1500})]
    (is (= {:then 2 :now 2} (select-keys r [:then :now])))
    (is (= [["c" "Тема c"]] (:added r)))
    (is (= [["b" "Тема b"]] (:removed r)) "gone since: named as it was")
    (is (= [["a" "Тема a, переименована"]] (:changed r)) "in both, its content written since"))
  (testing "a filter, a table, and what is refused"
    (is (= [["c" "Тема c"]] (:added (scenes/compare-at history-g {:text "title like 'Тема%'" :filter? true :at 1500}))))
    (let [r (scenes/compare-at history-g {:text "MATCH (t)-[:requires]->(u) RETURN u.title AS target, count(*) AS n" :at 2500})]
      (is (= {:columns ["target" "n"] :rows [["Тема b" 2]]} (:then-table r)))
      (is (= {:columns ["target" "n"] :rows []} (:now-table r))))
    (is (re-find #"CALL reads the graph as it is now" (first (:problems (scenes/compare-at history-g {:text "CALL cycles() YIELD n RETURN n" :at 1500})))))))

;; one edit from a laptop whose clock said 2099 was kept as sent: every later Compare on
;; that graph stopped at it, for good (2026-12-25)
(deftest a-wrong-clock-stops-no-compare
  (let [g "urn:test:scenes:clock" t0 (System/currentTimeMillis) far 4070908800000
        ev (fn [id rec & ops] {:ev/id id :ev/ns g :ev/actor "t" :ev/ts 1000 :ev/recorded rec :ev/type :change :ops (vec ops)})]
    (graphs/append! g (tm/learning [(ev "k1" 1000 (topic "a"))]) 0)
    (graphs/append! g [(ev "k2" far (topic "b"))] 0)
    (is (= [0 1 2] (map #(graphs/seq-at g %) [500 2000 (+ t0 60000)])) "the last one: not yet there on any past date")
    (graphs/append! g [(ev "k3" 3000 (topic "c"))] 0)
    (graphs/append! g [(ev "k4" 4000 (topic "d"))] 0)
    (is (= [0 1 3 4] (map #(graphs/seq-at g %) [500 2000 3500 5000])) "it came in just before the one after it")
    (is (= {:then 4 :now 4 :added []} (select-keys (scenes/compare-at g {:text "MATCH (t) RETURN t" :at (- t0 1000)}) [:then :now :added])))))

(deftest a-watch-reports-what-came-and-went-in-a-conversation
  (is (nil? (:error gen-made)) (pr-str gen-made))
  ;; reports here follow each other at once: no quiet minute between them
  (with-redefs [watches/quiet-ms 0]
  (let [g "urn:test:scenes:watched"
        made (graphs/append! g (tm/learning [(e g "w1" [:graph-set {:title "Наблюдаемый"}] (topic "p") (topic "q") (req "p" "q"))]) 0)
        author {:id "a-vera" :name "Вера"}
        [_ v] (scenes/save! g {:title "Без зависимостей" :recipe [{:step "query" :text "MATCH (t) WHERE NOT EXISTS { (t)-[:requires]->() } RETURN t"}] :owner "Вера"})
        [st w] (watches/watch! g {:kind "view" :ref (:id v) :author author})]
    (is (nil? (:error made)) (pr-str made))
    (is (= 200 st) (pr-str w))
    (is (= [(:id w)] (map :id (watches/listed g "a-vera"))))
    (is (= (:id w) (:id (second (watches/watch! g {:kind "view" :ref (:id v) :author author})))) "once per person and thing")
    (watches/check-graph! g)
    (is (empty? (:conversations (conversations/listed {:graph g}))) "nothing changed: nothing said")
    (graphs/append! g [(e g "w2" (topic "r"))] 0)
    (watches/check-graph! g)
    (let [[c :as cs] (:conversations (conversations/listed {:graph g}))
          m (last (:messages c))]
      (is (= 1 (count cs)))
      (is (= {:kind "view" :id (:id v)} (:target c)) "on the view")
      (is (= "watch" (:author m)))
      (is (= ["a-vera"] (:mentions m)) "the person watching is told")
      (is (= {:added ["r"] :removed []} (select-keys (:watch m) [:added :removed])))
      (is (re-find #"\+1: Тема r" (:text m))))
    (graphs/append! g [(e g "w3" (req "r" "q"))] 0)
    (watches/check-graph! g)
    (let [cs (:conversations (conversations/listed {:graph g}))]
      (is (= 1 (count cs)) "the same conversation while it is open")
      (is (= ["r"] (:removed (:watch (last (:messages (first cs))))))))
    (is (= 200 (first (watches/unwatch! g (:id w)))))
    (is (empty? (watches/listed g "a-vera"))))))

;; the language's meaning, pinned (the reviews of 2026-12-19): a typed graph
;; with a list field, a text that begins with «:», Cyrillic titles, a node
;; missing fields, one undirected link
(def sem "urn:test:scenes:semantics")
(defonce sem-made
  (let [okg (fold/kg [(e "o" "s1" [:graph-set {:ontology "ontology" :title "Смысл"}]
                         [:node-set "Service" {:title "Service" :properties {"fields" {"team" {"value" "text"} "note" {"value" "text"}
                                                                                     "tags" {"value" "list" "items" {"value" "text"}}}}}]
                         [:edge-set "Service" :calls "Service" {:label "вызывает"}])])]
    (graphs/append! sem [(e sem "m1" [:graph-set {:title "Смысл"}] (fold/ontology-copy-op okg "urn:test:scenes:semantics-onto" "v1"))
                         (e sem "m2"
                            [:node-set "s1" {:title "Платёжный шлюз" :kind :Service :properties {"team" "alpha" "tags" ["x" "y"] "note" ":colon"}}]
                            [:node-set "s2" {:title "Почта" :kind :Service :properties {"tags" ["y"]}}]
                            [:node-set "s3" {:title "Склад" :kind :Service}]
                            [:edge-set "s1" :calls "s2" {}])]
                    0)))

(deftest the-languages-meaning-is-pinned
  (is (nil? (:error sem-made)) (pr-str sem-made))
  (let [ids #(:ids (scenes/run-query sem %))
        why #(first (get-in (scenes/run-query sem %) [:info :problems]))]
    (testing "three-valued, as SQL and Cypher: a node without the field is neither equal nor unequal"
      (is (= [] (ids "MATCH (s:Service) WHERE s.team <> 'alpha' RETURN s")))
      (is (= [] (ids "MATCH (s:Service) WHERE NOT s.team = 'alpha' RETURN s")))
      (is (= #{"s2" "s3"} (set (ids "MATCH (s:Service) WHERE s.team IS NULL RETURN s")))))
    (testing "a list field: 'v' IN n.list holds it; = is refused on a list"
      (is (= ["s1"] (ids "MATCH (s:Service) WHERE 'x' IN s.tags RETURN s")))
      (is (= #{"s1" "s2"} (set (ids "MATCH (s:Service) WHERE 'y' IN s.tags RETURN s"))))
      (is (= ["s2"] (ids "MATCH (s:Service) WHERE NOT 'x' IN s.tags RETURN s")) "s3 has no list: neither")
      (is (re-find #"is a list" (str (why "MATCH (s:Service) WHERE s.tags = 'x' RETURN s"))))
      (is (re-find #"is not a list" (str (why "MATCH (s:Service) WHERE 'x' IN s.team RETURN s")))))
    (testing "LIKE folds case in every alphabet; STARTS WITH reads a stored text as written"
      (is (= ["s1"] (ids "MATCH (s) WHERE s.title LIKE '%платёж%' RETURN s")))
      (is (= ["s1"] (:ids (scenes/run-query sem "MATCH (s) WHERE s.note STARTS WITH ':co' RETURN s"))))
      (is (= ["s1"] (ids "MATCH (s) WHERE s.note LIKE ':col%' RETURN s"))))
    (testing "one link is never used twice in a pattern; a walk never revisits a node"
      (is (= [] (ids "MATCH (a {id: 's1'})-[:calls]-(b)-[:calls]-(c) RETURN c")))
      (is (= [] (ids "MATCH (a {id: 's1'})-[:calls*2..2]-(b) RETURN b")) "not back along the link it came by")
      (is (= (set (ids "MATCH (a {id: 's1'})-[:calls*1..3]-(b) RETURN b"))
             (disj (set (ids "MATCH p = (a {id: 's1'})-[:calls*1..3]-(b) RETURN p")) "s1"))
          "its path returned or not, a walk reaches the same nodes"))
    (testing "a table: a stored field as it was written, a list as a list, a title as it is"
      (is (= [[":colon" ["x" "y"] "Платёжный шлюз"]] (:rows (get-in (scenes/run-query sem "MATCH (s {id: 's1'}) RETURN s.note, s.tags, s.title") [:info :table])))))
    (testing "a CALL's nodes start the walk"
      (is (= ["s1" "s2"] (ids "CALL find('Платёжный') YIELD n MATCH (n)-[:calls*1..2]->(m) RETURN n, m"))))))

;; relative time: steps started on 1, 10 and 20 December 2026, one never; the last recorded on the 26th, the rest on the 6th
(def timed "urn:test:scenes:timed")
(def dec-1 1796083200000)
(def day-ms 86400000)
(defn- dec-n [n] (+ dec-1 (* (dec n) day-ms)))
(defonce timed-made
  (let [okg (fold/kg [(e "o" "t1" [:graph-set {:ontology "ontology" :title "Шаги"}]
                         [:node-set "Step" {:title "Step" :properties {"fields" {"started" {"value" "date-time"} "name" {"value" "text"}}}}])])]
    [(graphs/append! timed [(assoc (e timed "d1" [:graph-set {:title "Шаги"}] (fold/ontology-copy-op okg "urn:test:scenes:timed-onto" "v1")) :ev/recorded (dec-n 6))
                            (assoc (e timed "d2"
                                      [:node-set "a" {:title "A" :kind :Step :properties {"started" "2026-12-01T00:00:00Z" "name" "a"}}]
                                      [:node-set "b" {:title "B" :kind :Step :properties {"started" "2026-12-10"}}]
                                      [:node-set "c" {:title "C" :kind :Step}])
                                   :ev/recorded (dec-n 6))]
                     0)
     (graphs/append! timed [(assoc (e timed "d3" [:node-set "d" {:title "D" :kind :Step :properties {"started" "2026-12-20T12:00+01:00"}}]) :ev/recorded (dec-n 26))] 0)]))

(deftest now-is-one-instant-per-run-and-a-time-reads-a-date-time-field
  (is (every? #(nil? (:error %)) timed-made) (pr-str timed-made))
  (let [ids (fn [text now] (set (:ids (scenes/run-view timed text {:now now}))))
        older "MATCH (s:Step) WHERE s.started < now() - duration('P2D') RETURN s"]
    (testing "now() minus a duration: older than 2 days on 12 December is a (1st) and b (10th, midnight UTC)"
      (is (= #{"a"} (ids older (+ dec-1 (* 11 day-ms)))))
      (is (= #{"a" "b"} (ids older (+ dec-1 (* 12 day-ms)))))
      (is (= #{"a" "b" "d"} (ids older (+ dec-1 (* 30 day-ms)))) "a zone read: 12:00+01:00 is 11:00 UTC")
      (is (= #{"a" "b" "d"} (ids "MATCH (s:Step) WHERE NOT s.started < now() RETURN s" dec-1)) "a: equal, not less; c has none: unknown, neither")
      (is (= #{"b" "d"} (ids "MATCH (s:Step) WHERE s.started > date('2026-12-01') + duration('PT1H') RETURN s" nil)) "a date ± a duration")
      (let [[r p] (scenes/checked [{:step "filter" :where "started <= datetime('2026-12-01T01:00:00+01:00')"}])]
        (is (nil? p) (pr-str p))
        (is (= ["a"] (:ids (scenes/replay timed r))) "a filter takes it too"))
      (is (= #{"c"} (ids "MATCH (s:Step) WHERE s.started IS NULL RETURN s" nil))))
    (testing "now() is bound ONCE per run — every part of a view the same instant; the next run reads it anew (a watch moves)"
      (let [calls (atom 0)]
        (with-redefs [scenes/clock (fn [] (dec-n (inc (* 10 (swap! calls inc)))))]
          ;; the 11th: a is older than 2 days; were a second part read on the 21st, b would be too
          (is (= ["a"] (:ids (scenes/run-view timed (str older " UNION " older)))))
          (is (= 1 @calls))
          (is (= #{"a" "b"} (set (:ids (scenes/run-view timed older)))) "the next run: the 21st")
          (is (= 2 @calls)))))
    (testing "under Compare (as recorded on a date), now() is that date's instant: «older than 2 days» THEN"
      ;; on the 12th only a was; by any later clock b is too
      (let [r (scenes/compare-at timed {:text older :at (dec-n 12)})]
        (is (= 1 (:then r)) (pr-str r))))
    (testing "refused by the check, said why"
      (let [why #(first (get-in (scenes/run-query timed %) [:info :problems]))]
        (is (re-find #"months and years" (str (why "MATCH (s:Step) WHERE s.started < now() - duration('P1M') RETURN s"))))
        (is (re-find #"«name» is not a date-time" (str (why "MATCH (s:Step) WHERE s.name < now() RETURN s"))))))))

(deftest a-change-is-judged-and-a-view-run-whole-before-an-action
  (is (nil? (:error sem-made)) (pr-str sem-made))
  (testing "check-change: every problem, nothing written"
    (is (empty? (:problems (scenes/check-change sem [[:node-set "s3" {:properties {"team" "beta"}}]] "a-t"))))
    (is (seq (:problems (scenes/check-change sem [[:node-set "s3" {:properties {"team" 7}}] [:node-set "s2" {:properties {"team" 8}}]] "a-t"))))
    (is (nil? (get-in (graphs/part-kg sem ["s3"]) [:concepts "s3" :properties "team"])) "nothing written"))
  (testing "result: the complete result past the map's cap, cut and said at the bound"
    (is (= {:ids ["s1" "s2" "s3"]} (scenes/result sem [{:step "query" :text "MATCH (s:Service) RETURN s ORDER BY s.id"}] 5000)))
    (is (true? (:truncated (scenes/result sem [{:step "query" :text "MATCH (s:Service) RETURN s"}] 2))))))

(deftest a-watch-reports-changes-or-a-count-crossing-its-line
  (with-redefs [watches/quiet-ms 0]
    (let [g "urn:test:scenes:watched3"
          _ (graphs/append! g (tm/learning [(e g "c1" [:graph-set {:title "Третий"}] (topic "p") (topic "q"))]) 0)
          author {:id "a-ivan" :name "Иван"}
          [_ v] (scenes/save! g {:title "Все" :recipe [{:step "query" :text "MATCH (t:Concept) RETURN t"}]})
          last-msg #(last (:messages (first (:conversations (conversations/listed {:graph g})))))
          n-msgs #(count (:messages (first (:conversations (conversations/listed {:graph g})))))]
      (testing "changes: a node in it that changes what it says is reported"
        (let [[st w] (watches/watch! g {:kind "view" :ref (:id v) :author author :report "changes"})]
          (is (= [200 "changes"] [st (:report w)]) (pr-str w))
          (graphs/append! g [(e g "c2" [:node-set "p" {:title "Тема p, переименована"}])] 0)
          (watches/check-graph! g)
          (is (= {:changed ["p"] :added [] :report "changes"} (select-keys (:watch (last-msg)) [:changed :added :report])))
          (is (re-find #"~1: Тема p, переименована" (:text (last-msg))))
          ;; marked reviewed — by a person, as only one may
          (graphs/append! g [(assoc (e g "c3" [:node-set "q" {:reviewed true}]) :ev/actor "a-ivan")] 0)
          (watches/check-graph! g)
          (is (= 1 (n-msgs)) "a review mark is no change of what it says: nothing said")))
      (testing "the same watch with another report starts again from now"
        (let [[st w] (watches/watch! g {:kind "view" :ref (:id v) :author author :report "count" :line {:op ">" :n 2}})]
          (is (= [200 "count" {:op ">" :n 2}] [st (:report w) (:line w)]) (pr-str w))
          (is (= 1 (count (watches/listed g "a-ivan"))) "still one watch")))
      (testing "count: told when it crosses its line, either way — not on every change"
        (graphs/append! g [(e g "c4" (topic "r"))] 0)
        (watches/check-graph! g)
        (is (= {:count 3 :holds true :line {:op ">" :n 2}} (select-keys (:watch (last-msg)) [:count :holds :line])))
        (is (re-find #"3 nodes: > 2" (:text (last-msg))))
        (let [k (n-msgs)]
          (graphs/append! g [(e g "c5" (topic "s"))] 0)
          (watches/check-graph! g)
          (is (= k (n-msgs)) "4 is still past the line: nothing said")
          (graphs/append! g [(e g "c6" [:node-remove "r"] [:node-remove "s"])] 0)
          (watches/check-graph! g)
          (is (= (inc k) (n-msgs)))
          (is (= {:count 2 :holds false} (select-keys (:watch (last-msg)) [:count :holds])) "back under it: said once")))
      (testing "a line that does not read is refused"
        (is (= 400 (first (watches/watch! g {:kind "view" :ref (:id v) :author author :report "count" :line {:op "=" :n 2}}))))
        (is (= 400 (first (watches/watch! g {:kind "view" :ref (:id v) :author author :report "often"}))))))))

(deftest a-watch-follows-only-its-graph-ends-with-its-view-and-tells-a-problem-once
  (with-redefs [watches/quiet-ms 0]
    (let [g "urn:test:scenes:watched2"
          _ (graphs/append! g (tm/learning [(e g "v1" [:graph-set {:title "Второй"}] (topic "p"))]) 0)
          author {:id "a-ann" :name "Аня"}
          [_ other] (scenes/save! sem {:title "Чужой" :recipe [{:step "query" :text "MATCH (s:Service) RETURN s"}]})
          [_ v] (scenes/save! g {:title "Свой" :recipe [{:step "query" :text "MATCH (t) RETURN t"}]})]
      (is (= 400 (first (watches/watch! g {:kind "view" :ref (:id other) :author author}))) "another graph's view is no view here")
      (is (= 400 (first (watches/watch! g {:kind "view" :ref "x" :author {:id "watch"}}))) "the server's signature is no person")
      (let [[_ f] (scenes/save! g {:title "Поиск" :recipe [{:step "find" :query "p"}]})]
        (is (re-find #"search by meaning" (:error (second (watches/watch! g {:kind "view" :ref (:id f) :author author}))))))
      (let [[st w] (watches/watch! g {:kind "view" :ref (:id v) :author author})]
        (is (= 200 st))
        (is (= (:id w) (:id (second (watches/watch! g {:kind "view" :ref (:id v) :author author})))) "one per person and thing")
        (scenes/delete! g (:id v))
        (graphs/append! g [(e g "v2" (topic "q"))] 0)
        (watches/check-graph! g)
        (is (empty? (watches/listed g "a-ann")) "the view gone: the watch ended")
        (let [m (last (:messages (first (:conversations (conversations/listed {:graph g})))))]
          (is (re-find #"the watch ended" (:text m)))
          (is (:ended (:watch m))))))))

(deftest a-link-either-way-is-found-by-its-ends
  ;; «add neighbours» is a query (-[]- from a node by id): its links found through each
  ;; end's own index and taken by rowid — an OR of the ends read every link of the graph
  ;; (1M topics: stopped at the 3 s budget, 2026-12-20)
  (is (nil? (:error gen-made)) (pr-str gen-made))
  (let [text (query/star-text "h" {:limit 50})
        {:keys [sql params]} (qsql/statement (:plan (query/check text (scenes/vocabulary gen))) gen {:rows 1000})
        plan (str/join " | " (map last (apply proj/rows @graphs/db (str "EXPLAIN QUERY PLAN " sql) params)))]
    (is (re-find #"SEARCH e0 USING INTEGER PRIMARY KEY" plan) plan)
    (is (not (re-find #"SEARCH e0 USING INDEX \w+ \(graph=\?\)" plan)) "never every link of the graph")
    (is (= 51 (count (:ids (scenes/run-query gen text)))) "the hub and 50 of its neighbours, as before")
    (is (= ["c5" "c4" "c6"] (:ids (scenes/run-query gen (query/star-text "c5" {})))) "both ways")
    (testing "a WALK either way too: each step through each end's index, never a scan of every link"
      (let [text (query/star-text "c5" {:depth 3 :limit 2000})
            {:keys [sql params]} (qsql/statement (:plan (query/check text (scenes/vocabulary gen))) gen {:rows 1000})
            plan (str/join " | " (map last (apply proj/rows @graphs/db (str "EXPLAIN QUERY PLAN " sql) params)))]
        (is (re-find #"RECURSIVE STEP.*SEARCH e USING INDEX edges_now \(graph=\? AND from=\?\).*SEARCH e USING INDEX edges_to\w* \(graph=\? AND to=\?\)" plan) plan)
        (is (= ["c5" "c2" "c3" "c4" "c6" "c7" "c8"] (:ids (scenes/run-query gen text))) "three steps each way, as before")))))

(deftest a-walk-starts-from-what-the-statement-narrowed
  (is (nil? (:error gen-made)) (pr-str gen-made))
  (let [ids #(:ids (scenes/run-query gen %))
        plan #(:plan (query/check % (scenes/vocabulary gen)))
        sql #(:sql (qsql/statement (plan %) gen {}))]
    (testing "a walk after a narrow start is seeded from the nodes its near end can be — not every link"
      (let [q "MATCH (a {id: 'c5'})-[:requires]->(b)-[:requires*1..2]->(c) RETURN c"]
        (is (= #{"c3" "c2"} (set (ids q))))
        (is (re-find #"p1\(id\) AS \(SELECT DISTINCT n1\.id FROM nodes n0 CROSS JOIN edges e0" (sql q)) (sql q))
        (is (re-find #"FROM p1 sy CROSS JOIN g1" (sql q)) "the walk seeds from p1")))
    (testing "WHERE narrows the start as {field: value} does"
      (let [q "MATCH (a)-[:requires*1..3]->(b) WHERE a.id = 'c5' RETURN b"]
        (is (= #{"c4" "c3" "c2"} (set (ids q))))
        (is (re-find #"p0\(id\) AS \(SELECT DISTINCT n0\.id FROM nodes n0  WHERE .*n0\.id IN \(\?\)" (sql q)) (sql q))))
    (testing "the same answers as before: the walk's own end, a back-walk"
      (is (= #{"c3" "c4" "c5"} (set (ids "MATCH (a)-[:requires*1..3]->(b {id: 'c2'}) RETURN a"))))
      (is (= 120 (count (ids "MATCH (s)-[:requires*1..1]->(h {id: 'h'}) RETURN DISTINCT s")))))))


;; a WIZARD's show-if (loretile.wizard) on values not yet written: the SERVER runs its
;; filter plan through the one backend over a row of the form's values (scenes/wizard-hidden)
(def wiz "urn:test:scenes:wizard")
(def wiz-pages
  [["both" "slo > 99 AND 'eu' IN regions"] ["missing" "replicas = 3"] ["not-missing" "NOT replicas = 3"]
   ["is-null" "replicas IS NULL"] ["false-wins" "NOT (replicas = 3 AND tier = 'standard')"]
   ["true-wins" "replicas = 3 OR tier = 'critical'"] ["like" "name LIKE 'äR%'"] ["starts" "title STARTS WITH 'pa'"]
   ["label" "n:Service"] ["production" "tier <> 'experimental'"]])
(defonce wiz-made
  (let [okg (fold/kg [(e "o" "w1" [:graph-set {:ontology "ontology" :title "Мастер"}]
                         [:node-set "Service" {:title "Service"
                                               :properties {"fields" {"tier" {"value" "text" "enum" ["critical" "standard" "experimental"]}
                                                                      "slo" {"value" "number"} "replicas" {"value" "integer"}
                                                                      "regions" {"value" "list" "items" {"value" "text"}} "name" {"value" "text"}}
                                                            "wizard" (vec (cons {"name" "basics" "fields" ["title" "tier"]}
                                                                                (for [[n s] wiz-pages] {"name" n "fields" ["name"] "show-if" s})))}}])])]
    (graphs/append! wiz [(e wiz "w1" [:graph-set {:title "Мастер"}] (fold/ontology-copy-op okg "urn:test:scenes:wizard-onto" "v1"))] 0)))

(deftest a-wizard-condition-means-what-the-language-means
  (is (nil? (:error wiz-made)) (pr-str wiz-made))
  (let [p (fold/profile (graphs/heads wiz))
        hidden #(set (:hidden (scenes/wizard-hidden wiz "Service" %)))
        h (hidden {:title "Pay" :props {"tier" "critical" "slo" 99.9 "regions" ["eu"] "name" "Ärger"}})]
    (is (every? :where (rest (wizard/pages p :Service))) "every show-if reads: each is planned")
    (is (not (h "basics")) "a page without a show-if is asked")
    (is (not (h "both")))
    (is (h "missing") "a missing field: unknown — not asked")
    (is (h "not-missing") "and its negation too")
    (is (not (h "is-null")))
    (is (not (h "false-wins")) "false wins an AND")
    (is (not (h "true-wins")) "true wins an OR")
    (is (not (h "like")) "LIKE in any case, any alphabet")
    (is (h "starts") "STARTS WITH exactly")
    (is (not (h "label")))
    (testing "the platform's «In production»: asked unless the service is experimental; unknown is no"
      (is (not (h "production")))
      (is ((hidden {:title "x" :props {"tier" "experimental"}}) "production"))
      (is ((hidden {:title "x" :props {}}) "production")))))
