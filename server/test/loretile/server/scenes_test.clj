(ns loretile.server.scenes-test
  "Scenes and saved views (loretile.server.scenes, wiki/Views.md): each step
   on a demo log and on a made graph, a recipe replayed, the views table."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.fold :as fold]
            [loretile.graph-tools :as gt]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.mcp :as mcp]
            [loretile.server.patch :as patch]
            [loretile.server.projection :as proj]
            [loretile.server.scenes :as scenes]
            [loretile.server.test-model :as tm])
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
      (is (= [["c5" "c4" "c6"] {:shown 2 :more false}] (ex {:id "c5"})))
      (is (= ["c5" "c4" "c6" "c3" "c7"] (first (ex {:id "c5" :depth 2}))))
      (is (= [["c5" "c4" "c6" "c3"] {:shown 3 :more true}] (ex {:id "c5" :depth 2 :limit 3}))))
    (testing "direction and relation"
      (is (= ["c5" "c4"] (first (ex {:id "c5" :direction "out"}))) "c5 requires c4")
      (is (= ["c5" "c6"] (first (ex {:id "c5" :direction "in"}))))
      (is (= ["h" "x"] (first (ex {:id "h" :relation "see-also"})))))
    (testing "a hub: capped, the rest counted as links out of the scene"
      (let [[ids info] (ex {:id "h"})
            d (json/read-str (scenes/scene-json gen (step gen {:step "expand" :id "h"})))]
        (is (= 51 (count ids)))
        (is (= {:shown 50 :more true} info))
        (is (= ids (get-in d ["scene" "ids"])))
        (is (= 71 (get-in d ["scene" "hidden" "h"])) "120 spokes + x, 50 shown")
        (is (= 50 (count (d "edges"))) "only the links among the scene")
        (is (= (set ids) (set (keep (fn [[id c]] (when (= "concepts" c) id)) (d "nodes")))) "its topics' rows, no far ends")))
    (is (= {:missing ["nope"]} (second (ex {:id "nope"}))))))

(deftest a-recipe-replays-as-its-steps-one-by-one
  (let [recipe [{:step "show" :ids ["c0" "lone" "nope"]}
                {:step "expand" :id "c0"}
                {:step :path :from "d0" :to "d2"}
                {:step "hide" :ids ["lone"]}
                {:step "expand" :id "h" :limit 5}
                {:step "hide" :ids ["s0"]}]
        [r p] (scenes/checked recipe)
        by-hand (reduce (fn [ids st] (let [{new :ids} (scenes/run-step gen st ids)]
                                       (case (:step st) ("show" "hide") new (vec (distinct (concat ids new))))))
                        [] r)
        out (scenes/replay gen r)]
    (is (nil? p))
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
    (is (= [["auth" "mail" "pay" "ship"] {:total 4}] (sel {})) "by title")
    (is (= ["auth" "pay"] (first (sel {:where {:team "alpha"}}))) "a value (a JSON key comes keywordized)")
    (is (= ["auth" "mail" "pay"] (first (sel {:where {"team" ["alpha" "beta"]}}))) "one of values")
    (is (= ["mail" "pay"] (first (sel {:where {"replicas" {:min 2 :max 3}}}))) "a range")
    (is (= ["pay"] (first (sel {:where {"team" "alpha" "replicas" {:min 2}}}))) "both")
    (is (= [["mail"] {:total 4 :next 2}] (sel {:limit 1 :from 1})) "paged")
    (is (= [[] {:total 0}] (sel {:where {"team" "nobody"}})))
    (testing "the identity field is read through its index"
      (let [[w ps] (#'proj/select-where typed "Service" {"name" "pay"})
            plan (str/join " " (map last (apply proj/rows @graphs/db (str "EXPLAIN QUERY PLAN SELECT id FROM nodes WHERE " w) ps)))]
        (is (re-find #"USING INDEX nodes_key_" plan) plan)
        (is (= ["pay"] (first (sel {:where {"name" "pay"}}))))))
    (testing "hide a type"
      (let [hide (fn [t] (:ids (scenes/replay typed (first (scenes/checked [{:step "show" :ids ["pay" "auth"]} {:step "hide" :type t}])))))]
        (is (= [] (hide "Service")))
        (is (= ["pay" "auth"] (hide "Other")))))))

(deftest find-says-why-each-matched
  (let [g "urn:test:scenes:find"]
    (graphs/append! g (tm/learning [(e g "f1" [:node-set "dep" {:title "Deployment pipeline"}] [:node-set "roll" {:title "Rollout"}]
                          [:node-set "other" {:title "Billing"}]
                          [:node-set "o1" {:concept-id "roll" :kind :explanation :level :novice :locale "en" :origin :authored
                                           :text "a rollout is a staged deployment" :is :object}])])
                    0)
    (let [r (step g {:step "find" :query "deployment"})
          info (info r)]
      (is (= #{"dep" "roll"} (set (:ids r))) "a hit on material counts for its topic")
      (is (false? (:meaning info)) "no model here: words only, and said so")
      (is (every? #(= "words" (second %)) (:hits info))))))

(deftest galaxy-step-takes-members-and-border
  (let [gid "urn:test:scenes:galaxy"
        topics (fn [p] (for [i (range 12)] [:node-set (str p i) {:title (str "Тема " p i) :kind :Concept}]))
        clique (fn [p] (for [i (range 12) j (range i)] (req (str p i) (str p j))))]
    (graphs/append! gid (tm/learning [(apply e gid "e1" (concat (topics "a") (topics "b") (clique "a") (clique "b") [(req "a11" "b0")]))]) 0)
    (let [r (step gid {:step "galaxy" :hub "a5"})
          info (info r)]
      (is (= (set (concat (map #(str "a" %) (range 12)) ["b0"])) (set (:ids r))))
      (is (= [12 12] [(:total info) (:shown info)]))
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
        (is (true? (:truncated i)))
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
        evs (tm/bound (read-log "../kg/demo/sql.en.edn"))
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

;; --- saved views ---------------------------------------------------------------------------

(deftest views-are-kept-beside-the-graph
  (let [recipe [{:step "expand" :id "h" :limit 3}]
        save (fn [v] (scenes/save! gen v))
        [s1 mine] (save {:title "Хаб" :recipe recipe :owner "Аня"})
        [_ team] (save {:title "Для всех" :prompt "покажи хаб" :recipe recipe :owner "Аня" :pinned true})
        [_ other] (save {:title "Чужой" :recipe recipe :owner "Борис"})]
    (is (= 200 s1))
    (is (= {:title "Хаб" :owner "Аня" :pinned false :graph gen :recipe recipe} (select-keys mine [:title :owner :pinned :graph :recipe])))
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
    (is (= #{"describe-ontology" "list-nodes" "search-nodes" "open-node" "list-edges" "check-model" "check-cqs" "find-cycles" "validate-json" "get-schema" "list-questions"}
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
  (is (= {:topics 4 :reviewed 0 :questions 0} (graphs/review rev)) "a fresh graph: nothing reviewed")
  (let [mark (assoc (e rev "r2" [:node-set "a" {:reviewed true}] [:node-set "b" {:reviewed true}] [:edge-set "b" :requires "a" {:reviewed true}])
                    :ev/actor "a-anna" :ev/ts 1792540800000)]
    (is (= 2 (:seq (graphs/append! rev [mark] 1)))))
  (is (:error (graphs/append! rev [(e rev "r3" [:node-set "c" {:reviewed true}])] 2)) "only a person marks a review")
  (testing "the counter and the queue, off the projection"
    (is (= {:topics 4 :reviewed 2 :questions 0} (graphs/review rev)))
    (is (= ["c" "d"] (:ids (step rev {:step "unreviewed"}))) "first: the graph's unreviewed topics, by title")
    (is (= 2 (:total (info (step rev {:step "unreviewed" :limit 1})))))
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
    (is (= {:topics 4 :reviewed 1 :questions 0} (graphs/review rev)))
    (is (not (fold/reviewed? (get-in (:kg (graphs/kg-of rev)) [:concepts "a"]))))
    (is (fold/reviewed? (get-in (:kg (graphs/kg-of rev)) [:concepts "b"])) "what it did not change keeps its mark")))

;; --- open expert questions (2026-12-15): counted, a view step and a read tool, off the projection ---

(def qg "urn:test:scenes:questions")
(defonce qg-made
  (graphs/append! qg [(apply e qg "q1" (concat [tm/bind [:graph-set {:title "Вопросы"}]] (map topic ["a" "b" "c"])
                                         [[:node-set "q-a1" {:is :question :concept-id "a" :question "Кто утверждает?"}]
                                          [:node-set "q-a2" {:is :question :concept-id "a" :question "Какой срок?"}]
                                          [:node-set "q-c1" {:is :question :concept-id "c" :question "Где хранится?"}]]))]
                  0))

(deftest open-questions-are-counted-viewed-and-listed
  (is (= 1 (:seq qg-made)) (pr-str qg-made))
  (is (= 3 (:questions (graphs/review qg))) "three open questions")
  (is (= ["a" "c"] (:ids (step qg {:step "questions"}))) "first: the topics with an open question, by title")
  (is (= 2 (:total (info (step qg {:step "questions" :limit 1})))))
  (is (= ["c"] (:ids (scenes/replay qg (first (scenes/checked [{:step "show" :ids ["b" "c"]} {:step "questions"}]))))) "after a step: the scene's own")
  (let [call #(get-in (mcp/handle {:id 1 :method "tools/call" :params {:name "list-questions" :arguments (assoc % :graph qg)}}) [:result :content 0 :text])]
    (is (str/includes? (call {}) "q-c1 — Где хранится? · node «Тема c» (c)"))
    (is (= [(call {}) false] (mcp/run-read-tool qg "list-questions" {})) "the app's assistant reads the same")
    (is (= 2 (:seq (graphs/append! qg [(e qg "q2" [:node-set "q-c1" {:answer "В архиве"}])] 1))))
    (is (= 2 (:questions (graphs/review qg))) "an answer lowers the count")
    (is (= ["a"] (:ids (step qg {:step "questions"}))))
    (is (not (str/includes? (call {}) "Где хранится?")) "open ones by default")
    (is (str/includes? (call {:answered true}) "q-c1 — Где хранится? · node «Тема c» (c) → В архиве") "all, with answers")))
