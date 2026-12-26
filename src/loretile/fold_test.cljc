(ns loretile.fold-test
  "The paper simulations (wiki, 2026-09-01) as fixtures.
   Sim A: clean authoring of «SQL для аналитиков».
   Sim B: prerequisite closure reaches outside the course targets.
   Sim C: regulation update — material source change → stale concepts.
   Plus the guards: cycle rejection, discard dedup, schema at the door."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            #?(:cljs [cljs.reader :as reader] :clj [clojure.edn :as reader])
            [loretile.agent-md :as export]
            [loretile.design :as design]
            [loretile.query :as query]
            [loretile.fold :as f]
            [loretile.graph-store :as gs]
            [loretile.graph-tools :as gt]
            [loretile.ops :as ops]
            [loretile.patch :as lp]
            [loretile.profile :as profile]
            [loretile.rdf :as rdf]
            [loretile.schema :as schema]
            [loretile.turtle :as turtle]
            [loretile.typing :as typing]
            [loretile.wizard :as wizard]))

;; The tests say WHAT happens — a topic accepted, an item retired — and `e`
;; builds the `change` the app writes for it, through the app's own
;; constructors (loretile.ops): every write is a `change` since the learning
;; slice (wiki/Property-Graph.md, 2026-11-20). `:ev/*` keys pass through.
(defn e [type & kvs]
  (let [m (apply hash-map kvs)
        body (case type
               :change (ops/change (:ops m) (:edit m))
               :source-added (ops/add-source (:source m))
               :source-updated (ops/update-source (:id m) (:change m) (:concepts m))
               :concept-proposed (ops/propose-node (:concept m) (:provenance m))
               :concept-accepted (ops/accept-node (:concept m))
               :concept-discarded (ops/discard-node (:id m) (:material m))
               :concept-deprecated (ops/deprecate-node (:id m))
               :concept-split (ops/split (:id m) (:into m) (:item-remap m) (:object-remap m))
               :edge-proposed (ops/propose-edge (:edge m))
               :edge-accepted (ops/accept-edge (:edge m))
               :edge-discarded (ops/discard-edge (:edge m))
               :object-added (ops/add-object (:object m))
               :object-promoted (ops/object-status (:id m) :active)
               :object-demoted (ops/object-status (:id m) :demoted)
               :object-linked (ops/link-objects (:link m))
               :object-unlinked (ops/unlink-objects (:link m))
               :item-added (ops/add-item (:item m))
               :item-accepted (ops/item-status (:id m) :active)
               :item-retired (ops/item-status (:id m) :retired)
               :version-created (ops/edit (:id m) (:payload m) (:change m))
               :question-raised (ops/raise-question (:id m) (:concept-id m) (:question m))
               :question-answered (ops/answer-question (:id m) (:answer m))
               :cq-raised (ops/raise-cq (:cq m))
               :cq-retired (ops/retire-cq (:id m))
               :course-published (ops/publish-course (:course m))
               :author-named (ops/name-author (get-in m [:author :id]) (get-in m [:author :name]))
               :graph-owner-set (ops/set-owner (:owner m))
               ;; a graph's ontology is a copy of an ontology graph's vocabulary
               :profile-set (ops/change [[:graph-set {:ontology "custom" :ontology-copy (:profile m)}]]))]
    (merge {:ev/id (str (gensym "ev")) :ev/ns "demo" :ev/actor "denis" :ev/ts 1}
           (select-keys m [:ev/id :ev/ns :ev/actor :ev/ts :ev/recorded])
           body)))

;; does event `ev` publish a course (write a course node)?
(defn- publishes? [ev] (some (fn [[op _ b]] (and (= :node-set op) (= :course (:is b)))) (:ops ev)))

;; a vocabulary's words travel in the copy (an ontology graph's description of a type or relation)
(defn- describe [p of id d]
  (update p (if (= :relation of) :relations :node-types)
          (fn [xs] (mapv #(if (= id (:id %)) (assoc % :description d) %) xs))))

(defn concept [id title] {:id id :title title :definition (str title " — определение") :kind :Concept})

;; «Обучение», the starter model (kg/demo/build_learning_model.py): a learning
;; log binds to it first, as a graph the server migrated or a demo does
(defn read-log [file]
  (reader/read-string (str "[" #?(:cljs (.readFileSync (js/require "fs") file "utf8") :clj (slurp file)) "]")))
(def learning-model-evs (read-log "kg/demo/learning-model.en.edn"))
(def learning-model (f/kg learning-model-evs))
(def learning-copy (f/ontology-copy-op learning-model f/learning-model-id (:ev/id (last learning-model-evs))))
(def bind-learning (e :change :ops [learning-copy] :ev/id "bind-learning-model"))

;; «SQL для аналитиков»: select ← where ← group-by; join requires keys (outside course)
(def sql-events
  [bind-learning
   (e :source-added :source {:id "src-sql-book" :title "Учебник SQL"})
   (e :concept-accepted :concept (concept "select" "SELECT: выборка"))
   (e :concept-accepted :concept (concept "where" "Фильтры WHERE"))
   (e :concept-accepted :concept (concept "group-by" "GROUP BY"))
   (e :concept-accepted :concept (concept "join" "JOIN"))
   (e :concept-accepted :concept (concept "agg" "Агрегатные функции"))
   (e :concept-accepted :concept (concept "keys" "Ключи и связи таблиц"))
   (e :edge-accepted :edge {:from "where" :to "select" :type :requires :provenance :authored})
   (e :edge-accepted :edge {:from "group-by" :to "where" :type :requires :provenance :authored})
   (e :edge-accepted :edge {:from "agg" :to "group-by" :type :requires :provenance :authored})
   (e :edge-accepted :edge {:from "join" :to "keys" :type :requires :provenance :authored})
   (e :object-added :object {:id "o-gb-1" :concept-id "group-by" :kind :explanation
                             :level :apprentice :locale "ru" :origin :authored
                             :text "GROUP BY складывает строки в корзины…"
                             :grounded-in "src-sql-book"})
   (e :item-added :item {:id "i-gb-1" :primary-concept-id "group-by" :level :apprentice
                         :kind :single-choice :locale "ru" :spec {:stem "Что вернёт запрос…" :options ["A" "B"] :key 1}})
   (e :item-added :item {:id "i-gb-2" :primary-concept-id "group-by" :level :apprentice
                         :kind :cloze :locale "ru" :spec {:text "GROUP BY идёт после ___" :key "WHERE"}})
   (e :item-added :item {:id "i-gb-3" :primary-concept-id "group-by" :level :apprentice
                         :kind :single-choice :locale "ru" :spec {:stem "HAVING нужен когда…" :options ["A" "B"] :key 0}})
   (e :item-accepted :id "i-gb-1")
   (e :item-accepted :id "i-gb-2")
   (e :item-accepted :id "i-gb-3")
   (e :course-published :course {:id "sql-analyst" :title "SQL для аналитиков"
                                 :targets [["select" :apprentice] ["where" :apprentice]
                                           ["group-by" :apprentice] ["join" :apprentice]
                                           ["agg" :apprentice]]})])

(deftest sim-a-clean-authoring
  (let [kg (f/kg sql-events)]
    (testing "every event passed the schema guard"
      (is (every? schema/valid? sql-events)))
    (testing "graph folded"
      (is (= 6 (count (:concepts kg))))
      (is (= 1 (count (:courses kg)))))
    (testing "GROUP BY reached minimum-viable (1 object + 3 items)"
      (is (f/publishable? kg "group-by"))
      (is (= :minimum-viable (f/concept-status kg "group-by"))))
    (testing "SELECT is accepted but not publishable yet"
      (is (= :accepted (f/concept-status kg "select"))))))

(deftest intake-provenance-grounds-concepts
  (let [kg (f/kg (into sql-events
                       [(e :source-added :source {:id "src-reg" :title "Регламент v1"})
                        (e :concept-accepted :concept (assoc (concept "kyc" "KYC") :source-id "src-reg"))]))]
    (testing "accepting a concept with a source-id adds the grounded-in edge"
      (is (some #(and (= "kyc" (:from %)) (= "src-reg" (:to %)) (= :grounded-in (:type %)))
                (:edges kg))))
    (testing "…so a material source update flags it stale (the compliance payoff)"
      (is (= :stale (f/concept-status
                     (f/apply-event kg (e :source-updated :id "src-reg" :change :material))
                     "kyc"))))))

(deftest concept-search-not-dump
  (let [kg (f/kg sql-events)]
    (testing "small namespace: everything is a candidate"
      (is (= 6 (count (f/concept-candidates kg "что угодно" 60)))))
    (testing "large namespace (cap below size): lexical hits plus 1-hop neighbours, capped"
      (let [c (f/concept-candidates kg "GROUP BY и агрегатные функции" 3)]
        (is (<= (count c) 3))
        (is (contains? c "group-by"))))
    (testing "vector search: nearest concept wins, its neighbours follow, unvectored ignored"
      (let [vectors {"agg" {:vec [1.0 0.0]} "join" {:vec [0.0 1.0]} "keys" {:vec [0.1 0.9]}}
            c (f/concept-candidates-by-vector kg [0.9 0.1] vectors 2)]
        (is (= 1.0 (f/cosine [1 0] [2 0])))
        (is (= 0.0 (f/cosine [1 0] [0 1])))
        (is (contains? c "agg"))
        (is (contains? c "group-by"))          ; agg's requires-neighbour, via 1-hop
        (is (not (contains? c "join")))))))

(deftest prerequisite-signals
  (let [gb {:id "group-by" :title "GROUP BY" :definition "складывает строки в корзины"
            :evidence "[стр. 4] GROUP BY groups rows"}
        hv {:id "having" :title "HAVING" :definition "фильтр по корзинам после GROUP BY"
            :evidence "[стр. 9] HAVING filters groups"}
        wf {:id "window" :title "Оконные функции" :definition "вычисления по окну строк"
            :evidence "[стр. 9] OVER (PARTITION BY …)"}]
    (testing "earlier mention + definition mention → dependent requires prerequisite, with reasons"
      (let [s (f/pair-signals hv gb)]
        (is (= "having" (:from s)))
        (is (= "group-by" (:to s)))
        (is (= 2 (count (:why s))))))
    (testing "argument order doesn't matter"
      (is (= (dissoc (f/pair-signals gb hv) :why) (dissoc (f/pair-signals hv gb) :why))))
    (testing "same page, no mention → no signal"
      (is (nil? (f/pair-signals hv wf))))
    (testing "candidates: signalled pairs first, unsignalled in-batch pairs still offered, capped"
      (let [c (f/edge-candidates (f/kg [bind-learning]) [gb hv wf] 10)]
        (is (= 3 (count c)))
        (is (:signalled? (first c)))
        (is (= ["having" "group-by"] [(:from (first c)) (:to (first c))]))
        (is (not (:signalled? (last c))))))
    (testing "a batch concept mentioning an existing concept yields a cross pair"
      (let [kg (f/kg sql-events)                      ; has "select" titled «SELECT: выборка»
            nc {:id "cte" :title "CTE" :definition "именованный подзапрос перед SELECT: выборка" :evidence ""}
            c (f/edge-candidates kg [nc] 10)]
        (is (= [{:from "cte" :to "select"}] (map #(select-keys % [:from :to]) c)))))))

(deftest course-readiness-is-level-aware
  (let [kg (f/kg sql-events)
        course (get-in kg [:courses "sql-analyst"])]
    (testing "GROUP BY is publishable at apprentice (its items' level), not at novice"
      (is (f/publishable-at? kg "group-by" :apprentice))
      (is (not (f/publishable-at? kg "group-by" :novice))))
    (testing "per-target readiness: only GROUP BY ready"
      (let [r (f/course-readiness kg course)]
        (is (= 5 (count r)))
        (is (= #{"group-by"} (set (map :concept (filter :ready? r)))))))
    (testing "locale narrows readiness: ru items don't serve a de course"
      (is (f/publishable-at? kg "group-by" :apprentice "ru"))
      (is (not (f/publishable-at? kg "group-by" :apprentice "de"))))
    (testing "plan readiness covers the prerequisite outside the course, targets first"
      (let [r (f/plan-readiness kg course)]
        (is (= 6 (count r)))
        (is (every? :target? (take 5 r)))
        (is (= {:concept "keys" :level :apprentice :target? false :ready? false :stale? false :deprecated? false
                :objects 0 :items 0} (last r)))))
    (testing "an object can point into its source: grounded-in + anchor"
      (let [kg2 (f/kg (conj sql-events
                            (e :object-added :object {:id "o-x" :concept-id "select" :kind :reading
                                                      :level :novice :locale "ru" :origin :authored
                                                      :grounded-in "src-sql-book" :anchor "p12" :text "…"})))]
        (is (= "p12" (get-in kg2 [:objects "o-x" :anchor])))
        (is (some #(and (= "select" (:from %)) (= "src-sql-book" (:to %)) (= :grounded-in (:type %)))
                  (:edges kg2)))))
    (testing "audience is an open tag set on objects, orthogonal to level"
      (is (schema/valid? (e :object-added
                            :object {:id "o-t" :concept-id "group-by" :kind :explanation
                                     :level :apprentice :locale "ru" :origin :authored
                                     :audience #{"trader" "teller"} :text "…"})))
      ;; an object's shape is the guard's (a node of class :object), not the event schema's
      (is (= :invalid-schema (:error (f/guard (f/kg sql-events)
                                              (e :object-added
                                                 :object {:id "o-t" :concept-id "group-by" :kind :explanation
                                                          :level :apprentice :locale "ru" :origin :authored
                                                          :audience "trader" :text "…"}))))))
    (testing "an object's picture is a same-origin path under img/ or demo/, never a URL or a way out"
      (let [obj (fn [ref] (e :object-added :object {:id "o-m" :concept-id "group-by" :kind :explanation
                                                   :level :apprentice :locale "ru" :origin :authored
                                                   :text "…" :media-ref ref}))
            kg0 (f/kg sql-events)]
        (is (nil? (f/guard kg0 (obj "img/guide/ru/path.png"))))
        (is (nil? (f/guard kg0 (obj "demo/x.webp"))))
        (is (nil? (f/guard kg0 (obj "addon-media/flow/shots/start.webp"))) "an add-on's verified media")
        (is (nil? (f/guard kg0 (e :object-added :object {:id "o-m" :concept-id "group-by" :kind :explanation
                                                         :level :apprentice :locale "ru" :origin :authored :text "…"
                                                         :media-ref "addon-media/flow/a.webp" :media-alt "Страница «Процессы»"
                                                         :media-still "addon-media/flow/a.still.webp"}))))
        (is (= :invalid-schema (:error (f/guard kg0 (e :object-added :object {:id "o-m" :concept-id "group-by" :kind :explanation
                                                                              :level :apprentice :locale "ru" :origin :authored :text "…"
                                                                              :media-ref "addon-media/flow/a.webp" :media-still "https://evil.example/x.webp"})))))
        (doseq [bad ["addon-media/../x.png" "addon-media/flow/x.svg"
                     "https://evil.example/x.png" "//evil.example/x.png" "/demo/img/x.png"
                     "demo/../index.html" "demo/img/../../x.png" "demo/.hidden.png" "demo/img/x.svg"
                     "javascript:alert(1)" "img/x.png?y=1" "data:image/png;base64,AAAA" "js/x.png" "img/../js/main.js"]]
          (is (= :invalid-schema (:error (f/guard kg0 (obj bad)))) bad))))
    (testing "course config fields pass the schema"
      (is (schema/valid? (e :course-published
                            :course {:id "x" :title "X" :targets [["select" :novice]]
                                     :pass-threshold 80 :diagnostic-items 10 :final-items 20}))))))

(deftest sim-b-closure-reaches-outside-course
  (let [kg (f/kg sql-events)
        targets (map first (get-in kg [:courses "sql-analyst" :targets]))
        closure (f/requires-closure kg targets :requires)]
    (testing "Pavel's foreign keys: closure pulls in a concept no target names"
      (is (contains? closure "keys")))
    (testing "certificate scope stays targets-only"
      (is (not (some #{"keys"} targets))))
    (testing "level-aware closure: prerequisite inherits the dependent's level…"
      (let [need (f/requires-closure-levels kg (get-in kg [:courses "sql-analyst" :targets]) :requires)]
        (is (= :apprentice (need "keys")))
        (is (= :apprentice (need "select")))))
    (testing "…unless the edge sets :min-level; the higher demand wins across paths"
      (let [kg2 (f/kg (conj sql-events
                            (e :edge-accepted :edge {:from "agg" :to "keys" :type :requires
                                                     :provenance :authored :min-level :novice})))
            need (f/requires-closure-levels kg2 [["agg" :professional]] :requires)]
        (is (= :novice (need "keys")))                      ; via the min-level edge only
        (is (= :professional (need "group-by")))            ; inherited
        (let [need2 (f/requires-closure-levels kg2 [["agg" :professional] ["join" :apprentice]] :requires)]
          (is (= :apprentice (need2 "keys"))))))            ; join@apprentice outranks novice
    (testing "topo puts prerequisites before dependents"
      (let [order (f/topo-order kg closure :requires)
            pos (zipmap order (range))]
        (is (< (pos "select") (pos "where")))
        (is (< (pos "where") (pos "group-by")))
        (is (< (pos "keys") (pos "join")))))))

(deftest sim-c-regulation-update
  (let [kg (f/kg (conj sql-events (e :source-updated :id "src-sql-book" :change :material)))]
    (testing "material source change marks grounded concepts stale"
      (is (= :stale (f/concept-status kg "group-by"))))
    (testing "ungrounded concepts untouched"
      (is (= :accepted (f/concept-status kg "select"))))
    (testing "patch change would not"
      (let [kg2 (f/kg (conj sql-events (e :source-updated :id "src-sql-book" :change :patch)))]
        (is (= :minimum-viable (f/concept-status kg2 "group-by")))))))

(deftest guards
  (let [kg (f/kg sql-events)]
    (testing "requires cycle rejected at the door"
      (is (some? (f/guard kg (e :edge-accepted
                                :edge {:from "select" :to "group-by"
                                       :type :requires :provenance :authored})))))
    (testing "non-cycle accepted"
      (is (nil? (f/guard kg (e :edge-accepted
                               :edge {:from "join" :to "select"
                                      :type :requires :provenance :authored})))))
    (testing "schema violation rejected"
      (is (some? (f/guard kg (e :concept-accepted :concept {:id "x"})))))
    (testing "discarded concept never re-proposed"
      (let [kg2 (f/kg (conj sql-events (e :concept-proposed :concept (concept "cte" "CTE") :provenance :llm-drafted)
                            (e :concept-discarded :id "cte")))]
        (is (some? (f/guard kg2 (e :concept-proposed
                                   :concept (concept "cte" "CTE")
                                   :provenance :llm-drafted))))))
    (testing "re-ingesting the same material: existing concept not re-proposed"
      (is (= :duplicate (:error (f/guard kg (e :concept-proposed
                                              :concept (concept "select" "SELECT снова")
                                              :provenance :llm-drafted))))))
    (testing "pending proposal not proposed twice"
      (let [kg2 (f/kg (conj sql-events (e :concept-proposed
                                          :concept (concept "cte" "CTE")
                                          :provenance :llm-drafted)))]
        (is (= :duplicate (:error (f/guard kg2 (e :concept-proposed
                                                  :concept (concept "cte" "CTE ещё раз")
                                                  :provenance :llm-drafted)))))))
    (testing "existing edge not re-proposed"
      (is (= :duplicate (:error (f/guard kg (e :edge-proposed
                                              :edge {:from "where" :to "select" :type :requires
                                                     :provenance :llm-drafted}))))))
    (testing "discarded edge never re-proposed"
      (let [kg2 (f/kg (conj sql-events
                            (e :edge-proposed :edge {:from "agg" :to "join" :type :requires :provenance :llm-drafted})
                            (e :edge-discarded :edge {:from "agg" :to "join" :type :requires
                                                      :provenance :llm-drafted})))]
        (is (= :duplicate (:error (f/guard kg2 (e :edge-proposed
                                                  :edge {:from "agg" :to "join" :type :requires
                                                         :provenance :llm-drafted})))))))
    (testing "no dangling edges: unknown endpoint rejected, source endpoint ok for grounded-in"
      (is (= :missing-endpoint
             (:error (f/guard kg (e :edge-accepted
                                   :edge {:from "select" :to "nope" :type :requires
                                          :provenance :authored})))))
      (is (nil? (f/guard kg (e :edge-accepted
                               :edge {:from "select" :to "src-sql-book" :type :grounded-in
                                      :provenance :authored})))))
    (testing "accepting an existing node again only sets its properties (every write is a change)"
      (is (nil? (f/guard kg (e :concept-accepted :concept (concept "select" "SELECT again")))))
      (is (= "SELECT again" (get-in (f/apply-event kg (e :concept-accepted :concept (concept "select" "SELECT again")))
                                    [:concepts "select" :title]))))
    (testing "a genuinely new proposal still passes"
      (is (nil? (f/guard kg (e :concept-proposed
                              :concept (assoc (concept "cte" "CTE") :evidence "[стр. 3] WITH …")
                              :provenance :llm-drafted)))))))

(deftest text-chunks-cut-between-pages
  (let [pages (str/join "\n" (for [i (range 1 11)] (str "[стр. " i "] " (apply str (repeat 90 "x")))))
        parts (f/text-chunks pages 300)]
    (is (every? #(<= (count (:text %)) 300) parts))
    (is (= [1 3] ((juxt :from :to) (first parts))) "a part never splits a page")
    (is (= 10 (:to (peek parts))))
    (is (= pages (str/join "\n" (map :text parts))) "nothing lost, nothing reordered"))
  (testing "unmarked text cuts at paragraphs; an oversized paragraph is cut hard"
    (let [parts (f/text-chunks (str "aaa\n\nbbb\n\n" (apply str (repeat 25 "c"))) 10)]
      (is (= ["aaa\n\nbbb" "cccccccccc" "cccccccccc" "ccccc"] (map :text parts)))
      (is (nil? (:from (first parts))))))
  (is (= 1 (count (f/text-chunks "short" 100)))))

(deftest manual-removal
  (let [kg (f/kg sql-events)
        rm (fn [kg ev] (is (nil? (f/guard kg ev))) (f/apply-event kg ev))]
    (testing "a link removed by hand leaves the map"
      (let [g (rm kg (e :edge-discarded :edge {:from "join" :to "keys" :type :requires :provenance :authored}))]
        (is (not-any? #(= ["join" "keys"] [(:from %) (:to %)]) (:edges g)))))
    (testing "a topic outside every course goes, and its edges with it"
      (let [g (-> kg
                  (f/apply-event (e :edge-accepted :edge {:from "keys" :to "select" :type :see-also :provenance :authored}))
                  (as-> g (rm g (e :concept-discarded :id "keys"))))]
        (is (nil? (get-in g [:concepts "keys"])))
        (is (not-any? #(or (= "keys" (:from %)) (= "keys" (:to %))) (:edges g)))
        (is (nil? (f/guard g (e :concept-accepted :concept (concept "keys" "Ключи")))) "re-adding by hand is allowed")))
    (testing "a course target cannot be removed"
      (is (= :in-course (:error (f/guard kg (e :concept-discarded :id "select"))))))))

(deftest split-remaps-history
  (let [kg (f/kg (conj sql-events
                       (e :concept-split :id "group-by"
                          :into [(concept "group-basics" "GROUP BY: основы")
                                 (concept "having" "HAVING")]
                          :item-remap {"i-gb-1" "group-basics" "i-gb-2" "group-basics" "i-gb-3" "having"}
                          :object-remap {"o-gb-1" "group-basics"})))]
    (testing "items re-point to the new concepts, history preserved"
      (is (= "group-basics" (get-in kg [:items "i-gb-1" :primary-concept-id])))
      (is (= "having" (get-in kg [:items "i-gb-3" :primary-concept-id])))
      (is (nil? (get-in kg [:concepts "group-by"]))))))

;; The shipped guide and the checks' course fixtures (test/fixtures/build_sql.py,
;; build_vineyard.py — once shipped demos): every event passes the schema AND the
;; guard in order, and the graph shows what it promises — ready topics, the course.
#?(:cljs
   (deftest demo-log-is-sound
     (doseq [file (for [slug ["test/fixtures/sql" "test/fixtures/vineyard" "kg/demo/guide"] loc ["ru" "de" "en"]]
                    (str slug "." loc ".edn"))]
      ;; its first op names the Learning model; the copy is filled in as the server seeds it
      (let [evs (f/bound (read-log file) (fn [oid] (when (= oid f/learning-model-id)
                                                     {:kg learning-model :last-id (:ev/id (last learning-model-evs))})))
           kg (reduce (fn [kg e]
                        (is (schema/valid? e) (str file " schema: " (:ev/id e) " " (schema/explain e)))
                        (is (nil? (f/guard kg e)) (str file " guard: " (:ev/id e) " " (f/guard kg e)))
                        (f/apply-event kg e))
                      (f/kg []) evs)]
       (testing "folded"
         (is (>= (count (:concepts kg)) 14))
         (is (pos? (count (:courses kg)))))
       (testing "EVERY course's targets are ready to publish at their level"
         (doseq [course (vals (:courses kg))
                 [cid level] (:targets course)]
           (is (f/publishable-at? kg cid level (:locale course))
               (str file " " (:id course) " target " cid " @" level))))
       (testing "every concept is grounded in a source"
         (is (every? (fn [id] (some #(and (= id (:from %)) (= :grounded-in (:type %))) (:edges kg)))
                     (keys (:concepts kg)))))
       ;; wiki/Graph-Store.md § The delta fold: an edge IS its [from type to] —
       ;; the old fold kept a second `grounded-in` beside one already there
       (testing "an edge key is held once"
         (is (= (count (:edges kg)) (count (set (map (juxt :from :type :to) (:edges kg)))))))
       (testing "the delta, read through a reader, is the fold: every event re-folded from its delta"
         (let [half (f/kg (take (quot (count evs) 2) evs))]
           (doseq [e (drop (quot (count evs) 2) evs)]
             (is (= (f/guard half e) (f/guard-with (f/map-reader half) e))))
           (is (= kg (reduce #(f/apply-delta %1 (f/delta (f/map-reader %1) %2)) half (drop (quot (count evs) 2) evs))))))
       ;; a live pull with nothing new still brings the heads whole: equal heads keep
       ;; the graph IDENTICAL, or every 10 s pull re-rendered the map (2026-12-07)
       (testing "a delta of equal heads changes nothing, not even the graph's identity"
         (let [heads (reader/read-string (pr-str (select-keys kg [:graph :profile :ontology :authors :owner])))]
           (is (identical? kg (f/apply-delta kg {:heads (assoc heads :ontology-graph? (:ontology-graph? kg))})))))))))

;; A shipped log's include INTENT ([:graph-set {:includes ["urn:…:core:1.0.0"]}])
;; expanded as loretile.server.demos/expand-intents does at seed — here from
;; the pack's own shipped log folded into a snapshot of the server's shape
;; (string keys; the hash is the server's, unused by the fold). Replayed with
;; the flag the seed binds (`f/*including*`).
;; A pack that itself includes one (Flow includes Core) keeps each declaration's
;; mark and its own pins, as the server's snapshot does: an includer reads what
;; the pack brings from them.
(defn- pack-snapshot [kg]
  (let [s #(if (keyword? %) (name %) %)
        pick (fn [m ks] (cond-> (into {} (for [k ks :let [v (get m k)] :when (some? v)] [(name k) (s v)]))
                          (:included-from m) (assoc "included-from" {"graph" (get-in m [:included-from :graph])})))]
    {"nodes" (vec (for [[id n] (:concepts kg)] (assoc (pick n [:kind :title :definition :status :properties]) "id" id)))
     "edges" (vec (for [x (:edges kg)] (pick x [:from :type :to :label :inverse :description :properties])))
     "cqs" [] "prefix" (get-in kg [:graph :prefix]) "title" (get-in kg [:graph :title])
     "includes" (get-in kg [:graph :includes])}))

(declare expand-packs)
(defn- pack-snap
  "Shipped pack `urn` (versioned)'s snapshot in `loc`, its own intents expanded."
  [loc urn]
  (let [nm (last (str/split (schema/urn-base urn) #":"))]
    (pack-snapshot (f/kg (expand-packs loc (read-log (str "kg/demo/pack-" nm "." loc ".edn")))))))

(defn- expand-packs [loc evs]
  (let [intent? (fn [[op a]] (and (= :graph-set op) (seq (:includes a)) (every? string? (:includes a))))]
    (first (reduce (fn [[out kg] ev]
                     (let [ops (reduce (fn [acc [_ a :as o]]
                                         (if-not (intent? o)
                                           (conj acc o)
                                           (into (cond-> acc (seq (dissoc a :includes)) (conj [:graph-set (dissoc a :includes)]))
                                                 (:ops (f/include-ops (f/apply-event kg (assoc ev :ops acc))
                                                                      (mapv (fn [u] {:urn u :hash "h" :snapshot (pack-snap loc u)}) (:includes a)) [])))))
                                       [] (:ops ev))
                           ev (assoc ev :ops ops)]
                       [(conj out ev) (f/apply-event kg ev)]))
                   [[] (f/kg [])] evs))))

(defn- expand-core [loc evs] (expand-packs loc evs))

;; the ontology + data demo (kg/demo/build_platform.py): the model, including
;; «Core», replays as a whole typed ontology graph; the data graph, given the
;; model's copy where its first op names it — as loretile.server.demos seeds it —
;; replays with every node accepted against its type and no link rule left short
#?(:cljs
   (deftest platform-demo-is-sound
     (doseq [loc ["ru" "de" "en"]]
       (let [read-log #(cond->> (reader/read-string (str "[" (.readFileSync (js/require "fs") (str "kg/demo/" % "." loc ".edn") "utf8") "]"))
                         (= % "platform-model") (expand-core loc))
             replay (fn [file kg evs]
                      (binding [f/*including* true]
                        (reduce (fn [kg e]
                                  (is (schema/valid? e) (str file " " loc " schema: " (:ev/id e) " " (schema/explain e)))
                                  (is (nil? (f/guard kg e)) (str file " " loc " guard: " (:ev/id e) " " (f/guard kg e)))
                                  (f/apply-event kg e))
                                kg evs)))
             model-evs (read-log "platform-model")
             model (replay "platform-model" (f/kg []) model-evs)
             oid (schema/demo-id "platform-model")
             copy (f/ontology-copy-op model oid (:ev/id (last model-evs)))
             data-evs (update-in (read-log "platform") [0 :ops]
                                 (fn [ops] (mapv #(if (= oid (:ontology (second %))) copy %) ops)))
             data (replay "platform" (f/kg []) data-evs)]
         (is (:ontology-graph? model) "the model is an ontology graph")
         (is (some? copy) "and a whole one: a data graph can take it")
         (is (= 36 (count (:concepts data))) "31 and five endpoints")
         (is (= oid (get-in data [:ontology :graph])) "the data graph is bound to the model")
         (is (= [:has-endpoint :core/owned-by] (mapv :relation (typing/form-relations (:profile data) :Service)))
             "a service's form: its endpoints (owned), its owner team (a link rule)")
         (is (empty? (f/link-gaps data)) "every service, store and queue has its owner, every release ships")
         ;; the shapes the team's course teaches on it: an interface extends one, a
         ;; relation ends at an interface, a type narrows an inherited field
         (let [v (f/vocabulary model)
               ch (fn [& ops] (e :change :ops (vec ops)))]
           (is (nil? (typing/problems v)) "the model check finds nothing")
           (is (= ["urn:loretile:pack:core:1.1.0"] (map :urn (get-in model [:graph :includes]))) "it includes «Core» 1.1.0")
           (is (= {:graph "urn:loretile:pack:core"} (get-in model [:concepts "core/Owned" :included-from])) "Owned is Core's")
           (is (nil? (get-in model [:concepts "Owned"])) "and no own Owned beside it")
           (is (= #{:core/Owned} (:extends (some #(when (= :Operated (:id %)) %) (:interfaces v)))) "Operated extends core/Owned")
           (is (contains? (:from (profile/relation v :core/owned-by)) :core/Owned) "core/owned-by starts at the interface")
           (is (= "core/semver" (get-in model [:concepts "Release" :properties "fields" "version" "value"])) "a release's version is Core's semver")
           (is (some? (f/guard data (ch [:node-set "rel-x" {:kind :Release :status :accepted :title "x" :properties {"version" "v1.0.0"}}])))
               "1.0.0, never v1.0.0")
           (is (some? (f/guard data (ch [:edge-set "fraud-scoring" :core/owned-by "team-shop" {}]))) "one owner: a second is refused")
           (is (some? (f/guard data (ch [:edge-set "team-shop" :core/owned-by "team-payments" {}]))) "a team is not Owned")
           (is (some? (f/guard data (ch [:node-set "svc-x" {:kind :Service :status :accepted :title "x"
                                                             :properties {"slug" "svc-x" "tier" "standard"}}])))
               "a service names its on-call rota: Service narrows it to required")
           (is (nil? (f/guard data (ch [:node-set "db-x" {:kind :Store :status :accepted :title "x"
                                                          :properties {"tier" "standard" "engine" "document"}}])))
               "a store may leave it out")
           ;; the Service's WIZARD (loretile.wizard): declared on the type, read into the data graph's copy
           (let [dp (:profile data)
                 pgs (wizard/pages dp :Service)
                 prod (some #(when (= "production" (:name %)) %) pgs)]
             (is (nil? (wizard/problems v)) "every page names what the type has; the show-if reads")
             (is (= ["basics" "owner" "endpoints" "production"] (mapv :name pgs)) "four pages, in order")
             (is (= [:core/owned-by] (:relations (second pgs))) "a relation by its included name")
             (is (= [:cmp "<>" [:prop "n" "tier"] [:val "experimental"]] (:where prod)) "the show-if, planned by the filter's checker")
             ;; whether it holds of a form's values is the server's: scenes_test `a-wizard-condition-means-what-the-language-means`
             (is (nil? (wizard/pages dp :Store)) "a type without one has none")
             (is (some? (f/guard model (ch [:node-set "Store" {:properties {"wizard" [{"label" "x"}]}}])))
                 "a page without a name is refused in the ontology graph at once")
             (let [bad (f/vocabulary (f/apply-event model (ch [:node-set "Store" {:properties {"wizard" [{"name" "a" "fields" ["nope" "engine"] "show-if" "tier = 'x'"}]}}])))]
               (is (= #{"page «a»: no field «nope»" "page «a» has a show-if: it asks no required field («engine»)"
                        "page «a» show-if: «tier» is one of critical, experimental, standard — not \"x\""}
                      (set (map (comp second :detail) (wizard/problems bad))))
                   "what it names that is not there, a show-if the ontology does not answer, a required field on a conditional page"))))))))

(deftest a-relation-a-client-writes-is-no-forms
  (let [ch (fn [& ops] (e :change :ops (vec ops)))
        v (f/vocabulary (f/kg [(ch [:graph-set {:ontology "ontology"}]
                                   [:node-set "Case" {:kind :interface :title "Case"}]
                                   [:node-set "Run" {:title "Run"}] [:node-set "Loan" {:title "Loan"}] [:node-set "Car" {:title "Car"}]
                                   [:edge-set "Loan" :implements "Case" {}]
                                   [:edge-set "Case" :current "Run" {:properties {"max" 1 "written-by" "flow"}}]
                                   [:edge-set "Loan" :pledges "Car" {:properties {"owns" true}}])]))]
    (is (= "flow" (:written-by (profile/relation v :current))) "read onto the relation")
    (is (= [:pledges] (mapv :relation (typing/form-relations v :Loan))) "the engine's link is never offered to a person")
    (is (nil? (typing/problems v)))
    (is (some #(= :bad-declaration (:error %))
              (typing/problems (f/vocabulary (f/kg [(ch [:graph-set {:ontology "ontology"}] [:node-set "A" {:title "A"}]
                                                        [:edge-set "A" :x "A" {:properties {"written-by" ""}}])]))))
        "it names a client")))

;; «FIBO: credit risk», the opt-in pack (kg/demo/build_pack_fibo.py): replays
;; through schema + guard as a whole typed ontology the model check passes,
;; every declaration carries its FIBO IRI, and an ontology that INCLUDES it and
;; adds its own type (one implementing fibo/CreditAgreement) gives a data graph
;; loans, parties in roles and ownership — each judged by FIBO's declarations
#?(:cljs
   (deftest fibo-pack-is-sound
     (doseq [loc ["ru" "de" "en"]]
       (let [ch (fn [& ops] (e :change :ops (vec ops)))
             replay (fn [kg evs]
                      (binding [f/*including* true]
                        (reduce (fn [kg ev]
                                  (is (schema/valid? ev) (str "fibo " loc " schema: " (:ev/id ev) " " (schema/explain ev)))
                                  (is (nil? (f/guard kg ev)) (str "fibo " loc " guard: " (:ev/id ev) " " (f/guard kg ev)))
                                  (f/apply-event kg ev))
                                kg evs)))
             pack (replay (f/kg []) (read-log (str "kg/demo/pack-fibo-credit." loc ".edn")))
             v (f/vocabulary pack)]
         (is (:ontology-graph? pack))
         (is (= ["fibo" "1.0.0"] [(get-in pack [:graph :prefix]) (get-in pack [:graph :pack-version])]))
         (is (str/includes? (get-in pack [:graph :attribution]) "Enterprise Data Management Council") "the licence notice travels with it")
         (is (nil? (typing/problems v)) "the model check finds nothing")
         (is (every? #(str/starts-with? (get-in % [:properties "iri"]) "https://") (remove #(= :value-type (:kind %)) (vals (:concepts pack)))) "every type and interface names its IRI")
         (let [model (replay (f/kg []) (expand-packs loc [(ch [:graph-set {:ontology "ontology" :title "EWS"
                                                                           :includes ["urn:loretile:pack:fibo-credit:1.0.0"]}])
                                                          (ch [:node-set "SyndicatedLoan" {:status :accepted :title "Syndicated loan"}]
                                                              [:edge-set "SyndicatedLoan" :implements "fibo/CreditAgreement" {}])]))
               mv (f/vocabulary model)
               oid "urn:x:ews"
               copy (f/ontology-copy-op model oid "x")
               data (replay (f/kg []) [(ch copy)
                                       (ch [:node-set "acme" {:kind :fibo/LegalEntity :status :accepted :title "ACME"
                                                              :properties {"fibo/isIdentifiedBy" "5493001KJTIIGC8Y1R12"}}]
                                           [:node-set "p1" {:kind :fibo/Person :status :accepted :title "Owner"}]
                                           [:node-set "acme-b" {:kind :fibo/Borrower :status :accepted :title "ACME as borrower"}]
                                           [:node-set "l1" {:kind :fibo/Loan :status :accepted :title "Loan 1"
                                                            :properties {"fibo/hasPrincipalAmount" 1000000 "fibo/hasMaturityDate" "2030-06-30"}}]
                                           [:node-set "s1" {:kind :SyndicatedLoan :status :accepted :title "Club deal"
                                                            :properties {"fibo/hasDebtAmount" 5}}]
                                           [:edge-set "acme-b" :fibo/isPlayedBy "acme" {}]
                                           [:edge-set "acme" :fibo/isOwnedBy "p1" {:properties {"fibo/hasOwnershipPercentage" 60}}]
                                           [:edge-set "l1" :fibo/hasBorrower "acme-b" {}]
                                           [:edge-set "s1" :fibo/hasBorrower "acme-b" {}])])]
           (is (nil? (typing/problems mv)) "an ontology including it and adding a type passes the model check")
           (is (= {:graph "urn:loretile:pack:fibo-credit"} (get-in model [:concepts "fibo/Loan" :included-from])) "Loan is FIBO's")
           (is (contains? (:from (profile/relation mv :fibo/hasBorrower)) :fibo/CreditAgreement) "hasBorrower starts at the interface")
           (is (some? (f/guard model (ch [:node-set "fibo/Loan" {:status :accepted :title "mine"}]))) "an included type is read-only")
           (is (some? (f/guard data (ch [:node-set "l2" {:kind :fibo/Loan :status :accepted :title "x" :properties {"fibo/hasPrincipalAmount" -1}}])))
               "a principal is never negative")
           (is (some? (f/guard data (ch [:node-set "x" {:kind :fibo/LegalEntity :status :accepted :title "x" :properties {"fibo/isIdentifiedBy" "LEI-1"}}])))
               "an LEI has 20 characters")
           (is (some? (f/guard data (ch [:edge-set "acme" :fibo/isOwnedBy "acme" {:properties {"fibo/hasOwnershipPercentage" 150}}])))
               "no stake above 100 %")
           (is (some? (f/guard data (ch [:edge-set "acme-b" :fibo/isPlayedBy "l1" {}]))) "a role is played by a party, not a loan"))))))

;; «Бизнес», the ready model of how a business works (kg/demo/build_business_model.py):
;; a model only, so not course-shaped like demo-log-is-sound's logs — it replays
;; through schema + guard as a whole typed ontology the model check passes, and a
;; data graph on its copy takes processes, steps, roles, systems and business
;; objects as nodes with links, its link rules and order held
#?(:cljs
   (deftest business-model-is-sound
     (doseq [loc ["ru" "de" "en"]]
       (let [evs (expand-core loc (read-log (str "kg/demo/business-model." loc ".edn")))
             model (binding [f/*including* true]
                     (reduce (fn [kg e]
                               (is (schema/valid? e) (str "business-model " loc " schema: " (:ev/id e) " " (schema/explain e)))
                               (is (nil? (f/guard kg e)) (str "business-model " loc " guard: " (:ev/id e) " " (f/guard kg e)))
                               (f/apply-event kg e))
                             (f/kg []) evs))
             v (f/vocabulary model)
             ch (fn [& ops] (e :change :ops (vec ops)))
             copy (f/ontology-copy-op model (schema/demo-id "business-model") (:ev/id (last evs)))
             node (fn [id kind & [props]] [:node-set id (cond-> {:title id :status :accepted :kind kind} props (assoc :properties props))])
             data (f/kg [(ch [:graph-set {:title "Продажи"}] copy)
                         (ch (node "o2c" :Process {"core/criticality" "high"}) (node "take-order" :Step) (node "invoice" :Step)
                             (node "sales" :Role) (node "sales-team" :Team) (node "crm" :System) (node "order" :BusinessObject)
                             (node "order-line" :BusinessObject) (node "invoice-doc" :Document) (node "limit" :Rule)
                             (node "dso" :Measure {"unit" "days" "target" "under 30"})
                             [:edge-set "o2c" :consists-of "take-order" {}] [:edge-set "o2c" :consists-of "invoice" {}]
                             [:edge-set "invoice" :follows "take-order" {}] [:edge-set "sales" :performs "take-order" {}]
                             [:edge-set "o2c" :core/owned-by "sales-team" {}] [:edge-set "take-order" :uses "crm" {}]
                             [:edge-set "take-order" :changes "order" {}] [:edge-set "order" :lives-in "crm" {}]
                             [:edge-set "order-line" :part-of "order" {}] [:edge-set "invoice" :produces "invoice-doc" {}]
                             [:edge-set "take-order" :governed-by "limit" {}] [:edge-set "o2c" :measured-by "dso" {}]
                             [:edge-set "sales" :belongs-to "sales-team" {}]
                             ;; what a wiki would have held (Harness § 8.1): how, why, what goes wrong
                             (node "take-an-order" :HowTo) (node "limit-50k" :Decision {"reason" "Above it money was lost" "decided" "2024-03-01T00:00:00Z"})
                             (node "no-stock-list" :Problem {"effect" "Orders are promised that cannot be delivered"})
                             [:edge-set "take-an-order" :explains "take-order" {}] [:edge-set "limit-50k" :reason-for "limit" {}]
                             [:edge-set "limit-50k" :decided-by "sales-team" {}] [:edge-set "no-stock-list" :occurs-in "take-order" {}])])]
         (is (:ontology-graph? model) "an ontology graph")
         (is (nil? (typing/problems v)) "the model check finds nothing")
         (is (= #{:Process :Step :Role :Team :System :BusinessObject :Document :Rule :Measure :HowTo :Decision :Problem} (set (map :id (:node-types v)))))
         (is (= :follows (profile/ordering-relation v)) "the steps' order is the one ordering relation")
         (is (some? copy) "whole: a data graph can take it")
         (is (= 14 (count (:concepts data))) "a data graph on it takes nodes of its types")
         (is (= 17 (count (remove #(= :grounded-in (:type %)) (:edges data)))) "and links of its relations")
         (is (some? (f/guard data (ch [:edge-set "no-stock-list" :reason-for "limit" {}]))) "a problem is nobody's reason: only a decision is")
         (is (= #{"core/Rated" "core/Owned" "core/Party"} (set (filter #(str/starts-with? % "core/") (map :to (filter #(#{:implements} (:type %)) (:edges model))))))
             "its criticality and owner are Core's: Process and System rated, Process, System and BusinessObject owned, Team a party")
         (is (nil? (get-in model [:concepts "Rated"])) "no own Rated beside core/Rated")
         (is (= :too-many-links (:error (f/guard data (ch (node "ops" :Team) [:edge-set "o2c" :core/owned-by "ops" {}])))) "one owner at most")
         (is (some? (f/guard data (ch [:edge-set "take-order" :follows "invoice" {}]))) "the steps' order has no cycle")
         (is (some? (f/guard data (ch (node "x" :System {"core/criticality" "urgent"})))) "criticality is one of its values")))))

;; the SESSION ONTOLOGY (kg/demo/build_session_model.py, wiki/Harness.md § 3.2):
;; replays through schema + guard, passes the model check, and a session graph on
;; its copy takes a document, a part, a passage and a candidate supported by it —
;; a candidate's kind one of its values, a part of ONE document
#?(:cljs
   (deftest session-model-is-sound
     (doseq [loc ["ru" "de" "en"]]
       (let [evs (read-log (str "kg/demo/session-model." loc ".edn"))
             model (reduce (fn [kg e]
                             (is (schema/valid? e) (str "session-model " loc " schema: " (:ev/id e) " " (schema/explain e)))
                             (is (nil? (f/guard kg e)) (str "session-model " loc " guard: " (:ev/id e) " " (f/guard kg e)))
                             (f/apply-event kg e))
                           (f/kg []) evs)
             v (f/vocabulary model)
             ch (fn [& ops] (e :change :ops (vec ops)))
             copy (f/ontology-copy-op model (schema/model-id "session") (:ev/id (last evs)))
             node (fn [id kind props] [:node-set id {:title id :status :accepted :kind kind :properties props}])
             data (f/kg [(ch [:graph-set {:title "session"}] copy)
                         (ch (node "d1" :Document {"source" "src-1"}) (node "p1" :Part {"index" 0})
                             (node "q1" :Passage {"passage-kind" "quote" "quote" "the credit committee approves"})
                             (node "c1" :Candidate {"kind" "node" "proposal" "{}" "status" "open"})
                             [:edge-set "p1" :part-of "d1" {}] [:edge-set "q1" :quotes "p1" {}] [:edge-set "c1" :supported-by "q1" {}])])]
         (is (:ontology-graph? model) "an ontology graph")
         (is (nil? (typing/problems v)) "the model check finds nothing")
         (is (= 13 (count (:node-types v))) "thirteen types")
         (is (some? copy) "whole: a session graph can take it")
         (is (= 4 (count (:concepts data))) "a session graph takes its nodes")
         (is (some? (f/guard data (ch (node "c2" :Candidate {"kind" "poem" "proposal" "{}"})))) "a candidate's kind is one of its values")
         (is (some? (f/guard data (ch (node "d2" :Document {"source" "s"}) [:edge-set "p1" :part-of "d2" {}]))) "a part of one document")
         (is (= "session" (get-in model [:graph :prefix])) "its names are session/… where included")
         (is (some? (f/guard data (ch (node "q2" :Passage {"quote" "x"})))) "a passage says what kind it is: quote, turn or inference")
         (is (nil? (f/guard data (ch (node "q3" :Passage {"passage-kind" "inference" "quote" "nobody approves above 10 m"})
                                     [:edge-set "q3" :inferred-from "q1" {}])))
             "an inference rests on passages, quoting no part")
         (is (nil? (f/guard data (ch [:node-set "c1" {:properties {"kind" "node" "proposal" "{}" "status" "accepted"
                                                                   "became" {"graph" "urn:x:y" "id" "n1"}}}])))
             "became: the accepted node's graph and id")))))

;; --- publish and pin (wiki/Data-Model.md) ------------------------------------
;; A published version is a CUT in the log, not a copy: a learner pinned at
;; the cut is blind to later material edits but still receives patch-level
;; corrections — otherwise they are graded by a question the author has
;; already fixed.
#?(:cljs
   (deftest publish-and-pin
     (let [published (e :course-published :course {:id "c1" :title "Курс"
                                                   :targets [["group-by" :apprentice]]})
           after-material (e :version-created :entity :concept :id "group-by"
                             :change :material :payload {:title "ПЕРЕПИСАНО"})
           after-patch (e :version-created :entity :item :id "i-gb-1"
                          :change :patch :payload {:spec {:stem "исправленная формулировка"}})
           log (concat sql-events [published after-material after-patch])
           cut (:ev/id published)
           head (f/kg log)
           pinned (f/kg (f/events-at (vec log) cut))]
       (testing "the cut is the newest publication of that course"
         (is (= cut (f/publication-cut (vec log) "c1"))))
       (testing "the author at HEAD sees the material rewrite"
         (is (= "ПЕРЕПИСАНО" (get-in head [:concepts "group-by" :title]))))
       (testing "a pinned learner does NOT — the ground must not move mid-course"
         (is (= "GROUP BY" (get-in pinned [:concepts "group-by" :title]))))
       (testing "but a pinned learner DOES get the patch-level correction"
         (is (= "исправленная формулировка" (get-in pinned [:items "i-gb-1" :spec :stem])))
         (is (= (get-in head [:items "i-gb-1" :spec :stem])
                (get-in pinned [:items "i-gb-1" :spec :stem]))))
       (testing "the course itself is present at the cut"
         (is (some? (get-in pinned [:courses "c1"]))))
       (testing "no cut means HEAD"
         (is (= "ПЕРЕПИСАНО" (get-in (f/kg (f/events-at (vec log) nil))
                                     [:concepts "group-by" :title])))))))

#?(:cljs
   ;; review 2026-10-16 A4: the edit forms send the WHOLE entity, so a patch
   ;; after a material rewrite carried the rewrite to pinned learners, and a
   ;; patch on an entity born after the cut built it from nothing
   (deftest a-patch-never-carries-a-rewrite
     (let [published (e :course-published :course {:id "c1" :title "Курс"
                                                   :targets [["group-by" :apprentice]]})
           rewrite (e :version-created :entity :concept :id "group-by" :change :material
                      :payload {:title "GROUP BY" :definition "ПЕРЕПИСАННОЕ ОПРЕДЕЛЕНИЕ"})
           typo (e :version-created :entity :concept :id "group-by" :change :patch
                   :payload {:title "GROUP BY!" :definition "ПЕРЕПИСАННОЕ ОПРЕДЕЛЕНИЕ"})
           born (e :concept-accepted :concept (concept "late" "Поздняя тема"))
           late-patch (e :version-created :entity :concept :id "late" :change :patch :payload {:title "ПОЗДНЯЯ"})
           key-fix (e :version-created :entity :item :id "i-gb-1" :change :patch
                      :payload {:spec {:stem "исправленная формулировка"}})
           log (vec (concat sql-events [published rewrite typo born late-patch key-fix]))
           pinned (f/kg (f/events-at log (:ev/id published)))]
       (is (not= "ПЕРЕПИСАННОЕ ОПРЕДЕЛЕНИЕ" (get-in pinned [:concepts "group-by" :definition]))
           "the patch after a material rewrite stays with the rewrite")
       (is (nil? (get-in pinned [:concepts "late"])) "no ghost of a topic born after the cut")
       (is (= "исправленная формулировка" (get-in pinned [:items "i-gb-1" :spec :stem]))
           "a patch on what the learner has still reaches them"))))

(deftest guards-need-their-subject-and-one-edge-per-key
  ;; review 2026-10-16 A16 A17
  (let [kg (f/kg sql-events)
        ed (first (filter #(= :requires (:type %)) (:edges kg)))]
    (doseq [ev [(e :item-accepted :id "nope") (e :item-retired :id "nope") (e :object-demoted :id "nope")
                (e :version-created :entity :concept :id "nope" :change :patch :payload {:title "x"})
                (e :source-updated :id "nope" :change :patch)]]
      (is (= :missing (:error (f/guard kg ev))) (str (:ev/type ev))))
    ;; one edge per key: accepting a link again sets its properties, it never draws a second line
    (let [kg2 (f/apply-event kg (e :edge-accepted :edge (assoc ed :provenance :authored :justification "ещё раз")))]
      (is (= (count (:edges kg)) (count (:edges kg2))))
      (is (some #(= "ещё раз" (:justification %)) (:edges kg2))))))

(deftest the-cycle-guard-is-linear
  ;; review 2026-10-16 A12: 40 diamonds were 2^40 paths for the per-path walk
  (let [n 40
        node #(str "n" %)
        evs (concat (for [i (range (inc n))] (e :concept-accepted :concept (concept (node i) (node i))))
                    (for [i (range n) side ["a" "b"]] (e :concept-accepted :concept (concept (str (node i) side) side)))
                    (for [i (range n) side ["a" "b"]
                          ed [{:from (str (node i) side) :to (node i)} {:from (node (inc i)) :to (str (node i) side)}]]
                      (e :edge-accepted :edge (assoc ed :type :requires :provenance :authored))))
        kg (f/kg evs)]
    (is (false? (f/cycle? kg :requires "elsewhere" (node n))) "no cycle: answered without walking every path down from the top")
    (is (true? (f/cycle? kg :requires (node 0) (node n))) "a real cycle is still found")))

(deftest an-import-replays-the-guard
  ;; security review 2026-10-03 #3, review 2026-10-16 A3
  (let [bad-profile {:id "x" :title "X" :node-types [{:id :thing :label "thing"}]
                     :relations [{:id :implements :label "implements" :ordering? true}]}
        r (f/replay f/empty-kg [(e :profile-set :profile bad-profile)])]
    (is (= :bad-profile (get-in r [:error :error])) "no model takes a reserved id"))
  (let [r (f/replay f/empty-kg (conj (vec sql-events) (e :edge-accepted :edge {:from "group-by" :to "nowhere" :type :requires :provenance :authored})))]
    (is (= :missing-endpoint (get-in r [:error :error]))))
  (is (some? (:kg (f/replay f/empty-kg sql-events))) "a sound log folds"))

(deftest content-locale-is-the-graphs-language
  ;; new content is stamped with it: a course deals only items in its language
  (is (nil? (f/content-locale f/empty-kg)) "an empty graph has no language of its own")
  (let [kg {:items {"a" {:locale "en"} "b" {:locale "en"} "c" {:locale "ru"}}
            :objects {"o" {:locale "en"}}
            :courses {"k" {:locale "en"}}}]
    (is (= "en" (f/content-locale kg)) "the most common locale wins"))
  (is (= "de" (f/content-locale {:objects {"o" {:locale "de"}}})) "objects alone are enough"))

(deftest staleness-lives-on-material
  ;; decided 2026-10-02 (review B3): a source change stales what was written
  ;; from it; a topic shows stale while any ACTIVE object on it is
  (let [base (into sql-events
                   [(e :source-added :source {:id "src-team-b" :title "Team B handbook"})
                    (e :object-added :object {:id "o-gb-b" :concept-id "group-by" :kind :worked-example
                                              :level :apprentice :locale "ru" :origin :authored
                                              :text "Team B's example" :grounded-in "src-team-b"})])
        book (f/kg (conj base (e :source-updated :id "src-sql-book" :change :material)))
        team-b (f/kg (conj base (e :source-updated :id "src-team-b" :change :material)))]
    (testing "the changed source's object is stale, the other team's is not"
      (is (get-in book [:objects "o-gb-1" :stale?]))
      (is (not (get-in book [:objects "o-gb-b" :stale?]))))
    (testing "the topic shows stale through its object — the concept itself is not marked"
      (is (f/stale? book "group-by"))
      (is (= :stale (f/concept-status book "group-by")))
      (is (nil? (get-in book [:concepts "group-by" :stale?]))))
    (testing "team B's update stales only team B's object"
      (is (get-in team-b [:objects "o-gb-b" :stale?]))
      (is (not (get-in team-b [:objects "o-gb-1" :stale?]))))
    (testing "a demoted object no longer speaks for its topic"
      (is (not (f/stale? (f/apply-event book (e :object-demoted :id "o-gb-1")) "group-by"))))
    (testing "re-versioning the stale object clears it: the author reviewed it"
      (let [fixed (f/apply-event book (e :version-created :entity :object :id "o-gb-1" :change :patch
                                         :payload {:text "GROUP BY, rewritten for the new edition"}))]
        (is (not (get-in fixed [:objects "o-gb-1" :stale?])))
        (is (not (f/stale? fixed "group-by")))))
    (testing "untouched topics stay untouched"
      (is (not (f/stale? book "select"))))))

(deftest reader-marks
  (testing "essence and example marks split into segments, plain text around them"
    (is (= [[:plain "Ripeness is a balance: "] [:essence "sugar rises, acid falls"] [:plain ". E.g. "]
            [:example "22 °Bx at 6 g/L"] [:plain "."]]
           (f/mark-segments "Ripeness is a balance: ==sugar rises, acid falls==. E.g. ++22 °Bx at 6 g/L++."))))
  (testing "plain text drops the marks, keeps the words"
    (is (= "a b c" (f/plain-text "a ==b== c")))
    (is (= "no marks here" (f/plain-text "no marks here"))))
  (testing "an unpaired marker is just text"
    (is (= [[:plain "1 == 2 or a++"]] (f/mark-segments "1 == 2 or a++")))
    (is (not (f/marked? "1 == 2 or a++"))))
  (testing "code is not a mark: delimiters must hug their text (review 2026-10-02)"
    (doseq [code ["x == 1 and y == 2" "i++; j++" "=====" "a==b==c" "+++" "if (a == b) { i++ }"]]
      (is (not (f/marked? code)) code)
      (is (= code (f/plain-text code)) code)
      (is (= [:span.marked code] (f/marks->hiccup code true)) code)))
  (testing "a real mark next to code"
    (is (= [[:essence "Ключ уникален"] [:plain ": x == 1 and i++"]]
           (f/mark-segments "==Ключ уникален==: x == 1 and i++")))
    (is (= "while i == 0: i++ then sum" (f/plain-text "while i == 0: i++ then ++sum++")))
    (is (= [[:plain "y==z and "] [:essence "w"]] (f/mark-segments "y==z and ==w=="))))
  (testing "hiccup: marks when on, plain text when off"
    (is (= [:span.marked "x " [:mark.mk-essence "y"]] (f/marks->hiccup "x ==y==" true)))
    (is (= "x y" (f/marks->hiccup "x ==y==" false)))))

(deftest source-update-scoped-to-topics
  ;; the re-upload card asks per topic: «material» for one topic stales only
  ;; that topic's material from the source (decided 2026-10-02, #7)
  (let [base (into sql-events
                   [(e :object-added :object {:id "o-where-1" :concept-id "where" :kind :explanation
                                              :level :apprentice :locale "ru" :origin :authored
                                              :text "WHERE фильтрует строки" :grounded-in "src-sql-book"})])
        kg (f/kg (conj base (e :source-updated :id "src-sql-book" :change :material :concepts ["group-by"])))]
    (testing "the answered topic's material is stale"
      (is (get-in kg [:objects "o-gb-1" :stale?]))
      (is (f/stale? kg "group-by")))
    (testing "another topic written from the same source is not"
      (is (not (get-in kg [:objects "o-where-1" :stale?])))
      (is (not (f/stale? kg "where"))))
    (testing "the scoped event passes the schema"
      (is (schema/valid? (assoc (e :source-updated :id "src-sql-book" :change :patch :concepts ["where"]) :ev/ts 1))))))

(deftest a-topic-re-versioned-clears-its-own-stale-flag
  ;; review 2026-10-02: the author acting on a topic clears ITS flag.
  ;; A topic's own rewrite stales nothing else: staleness lives on
  ;; material (Decisions #5) — a material edit only waits for the next cut
  (let [ver (fn [id change] (e :version-created :entity :concept :id id :change change :payload {:definition "new"}))
        kg (f/kg (into sql-events [(e :source-added :source {:id "src-reg" :title "Reg"})
                                   (e :concept-accepted :concept (assoc (concept "kyc" "KYC") :source-id "src-reg"))
                                   (e :source-updated :id "src-reg" :change :material)]))]
    (is (f/stale? kg "kyc") "stale by its source")
    (is (not (f/stale? (f/apply-event kg (ver "kyc" :patch)) "kyc")) "re-versioned → own flag clears")
    (let [kg2 (f/apply-event (f/kg sql-events) (ver "where" :material))]
      (is (not-any? #(f/stale? kg2 %) ["where" "group-by" "select"]) "a topic's material edit stales no topic"))))

(deftest stale-target-is-not-ready
  (let [course (get-in (f/kg sql-events) [:courses "sql-analyst"])
        stale (f/kg (conj sql-events (e :source-updated :id "src-sql-book" :change :material)))
        row (fn [kg] (first (filter #(= "group-by" (:concept %)) (f/course-readiness kg course))))]
    (is (:ready? (row (f/kg sql-events))))
    (is (not (:ready? (row stale))))
    (is (:stale? (row stale)))
    (is (not (:ready? (first (filter #(= "group-by" (:concept %)) (f/plan-readiness stale course))))))))

(deftest material-order-is-stable
  (let [objs (for [i (range 12)]
               (e :object-added :object {:id (str "o-" (- 20 i)) :concept-id "where" :kind :explanation
                                         :level :apprentice :locale "ru" :origin :authored :text "t"}))]
    (is (= (sort (for [i (range 12)] (str "o-" (- 20 i))))
           (map :id (f/concept-objects (f/kg (into sql-events objs)) "where"))))))

(deftest tokenizer-keeps-every-letter
  (let [c (fn [id t] (e :concept-accepted :concept {:id id :title t :definition t}))
        kg (f/kg [(c "a" "Säuregehalt") (c "b" "Zuckergrad") (c "c" "Ώριμος καρπός") (c "d" "Reife")])]
    (is (= #{"a"} (f/concept-candidates kg "säuregehalt" 1)))
    (is (= #{"c"} (f/concept-candidates kg "Ώριμος" 1)))))

(deftest objects-arrange-by-their-links
  ;; 2026-10-07: an example sits under what it illustrates, a simpler version
  ;; under what it restates, «read after» orders the rest; links stay in a topic
  (let [o (fn [id cid kind] (e :object-added :object {:id id :concept-id cid :kind kind :level :novice
                                                      :locale "ru" :origin :authored :text id}))
        link (fn [from to type] (e :object-linked :link {:from from :to to :type type}))
        base [(e :concept-accepted :concept (concept "c" "C"))
              (e :concept-accepted :concept (concept "d" "D"))
              (o "a-expl" "c" :explanation) (o "b-ex" "c" :worked-example)
              (o "c-easy" "c" :explanation) (o "d-read" "c" :reading) (o "z-other" "d" :explanation)]
        kg (f/kg (into base [(link "b-ex" "a-expl" :example-of)
                             (link "c-easy" "a-expl" :simpler-of)
                             (link "a-expl" "d-read" :follows)]))
        arr (f/arrange-objects kg (f/concept-objects kg "c"))]
    (is (= ["d-read" "a-expl"] (map (comp :id :object) arr)) "«read after» puts a-expl behind d-read; children are not main entries")
    (is (= ["b-ex"] (map :id (:examples (second arr)))) "the example sits under what it illustrates")
    (is (= ["c-easy"] (map :id (:simpler (second arr)))) "the simpler version sits under what it restates")
    (is (= ["d-read" "a-expl" "c-easy" "b-ex"] (map :id (f/arranged-flat kg (f/concept-objects kg "c")))) "one list for prompts")
    (testing "a child whose target the reader can't see stands on its own"
      (is (= ["b-ex" "c-easy" "d-read"] (map (comp :id :object) (f/arrange-objects kg (remove #(= "a-expl" (:id %)) (f/concept-objects kg "c")))))))
    (testing "unlinking restores the plain order"
      (let [kg2 (f/apply-event kg (e :object-unlinked :link {:from "b-ex" :to "a-expl" :type :example-of}))]
        (is (some #(= "b-ex" (:id (:object %))) (f/arrange-objects kg2 (f/concept-objects kg2 "c"))))))
    (testing "the guard: two existing objects of one topic, never itself"
      (let [kg0 (f/kg base)]
        (is (nil? (f/guard kg0 (link "b-ex" "a-expl" :example-of))))
        (is (= :bad-object-link (:error (f/guard kg0 (link "b-ex" "z-other" :example-of)))) "across topics")
        (is (= :bad-object-link (:error (f/guard kg0 (link "a-expl" "a-expl" :follows)))) "itself")
        (is (= :bad-object-link (:error (f/guard kg0 (link "b-ex" "nope" :simpler-of)))) "a missing object")))))

;; --- profiles: one graph tool, several ontologies (wiki/Profiles.md) --------

(def shop-profile
  {:id "shop" :title "How the shop works"
   :node-types [{:id :process :label "процесс"} {:id :role :label "роль"} {:id :rule :label "правило"}]
;; the ordering relation reads from the LATER node to the EARLIER one, like
   ;; `requires`: invoicing comes after checkout, so invoice → checkout reads
   ;; «запускается после»; the inverse is «запускает»
   :relations [{:id :triggers :label "запускается после" :inverse "запускает" :from #{:process} :to #{:process} :ordering? true}
               {:id :performs :label "выполняет" :inverse "выполняется" :from #{:role} :to #{:process}}
               {:id :governed-by :label "регулируется" :inverse "регулирует" :from #{:process} :to #{:rule}}]})

(defn- typed [id title kind] (assoc (concept id title) :kind kind))

(def shop-events
  [(e :profile-set :profile shop-profile)
   (e :concept-accepted :concept (typed "checkout" "Оформление заказа" :process))
   (e :concept-accepted :concept (typed "invoice" "Выставление счёта" :process))
   (e :concept-accepted :concept (typed "accountant" "Бухгалтер" :role))
   (e :concept-accepted :concept (typed "vat" "НДС на цифровые товары" :rule))
   (e :edge-accepted :edge {:from "invoice" :to "checkout" :type :triggers :provenance :authored})
   (e :edge-accepted :edge {:from "accountant" :to "invoice" :type :performs :provenance :authored})
   (e :edge-accepted :edge {:from "invoice" :to "vat" :type :governed-by :provenance :authored})])

;; business dogfood 2026-10-15: on a real process document a quarter of the
;; candidate pairs joined types no relation connects, and every hint named
;; the ordering relation (process → process) for pairs like process · system
(deftest pairs-in-a-custom-ontology-fit-its-types
  (let [kg (f/kg [(e :profile-set :profile shop-profile)])
        cashier {:id "cashier" :title "Кассир" :kind :role :definition "сотрудник на кассе"}
        refund {:id "refund" :title "Возврат" :kind :process :definition "возврат денег покупателю; ведёт Кассир"}
        rule {:id "refund-rule" :title "Правило возврата" :kind :rule :definition "Кассир принимает возврат только с чеком"}
        cs (f/edge-candidates kg [cashier refund rule] 10)
        by (into {} (map (juxt (juxt :from :to) :fits) cs))]
    (testing "the relations a pair of types allows, by direction"
      (is (= [:performs] (f/fitting-relations shop-profile :role :process)))
      (is (= [] (f/fitting-relations shop-profile :process :role)))
      (is (= [] (f/fitting-relations shop-profile :role :rule))))
    (testing "a pair no relation can join is never asked (role · rule)"
      (is (= 2 (count cs)))
      (is (not-any? #(= #{"cashier" "refund-rule"} #{(:from %) (:to %)}) cs)))
    (testing "the signal's direction turns to one a relation fits, and the hint names it"
      (is (= [:performs] (by ["cashier" "refund"])) "refund mentions the cashier; only role → process fits")
      (is (= [:governed-by] (by ["refund" "refund-rule"])) "the rule mentions the refund; only process → rule fits"))
    (testing "a learning graph is untouched: no :fits"
      (is (every? #(nil? (:fits %)) (f/edge-candidates f/empty-kg [cashier refund rule] 10))))))

(deftest the-same-question-is-asked-once
  (let [cq (fn [id q] (e :cq-raised :cq {:id id :question q :pattern {:relation :performs :from-type :process :inverse? true}}))
        kg (f/kg [(e :profile-set :profile shop-profile) (cq "q1" "Who performs this process?")])]
    (is (= :duplicate (:error (f/guard kg (cq "q2" "  who performs this   process? ")))))
    (is (nil? (f/guard kg (cq "q3" "Which rule governs this process?"))))))

(deftest numbered-headings-give-step-order
  (let [text (str "## Procurement\n### Vendor Lifecycle\n#### 1. RFP and Vendor Selection\nAll new spend follows the RFP.\n"
                  "#### 2. Negotiation\nProcurement negotiates terms.\n"
                  "### Review Steps\n#### 1. Sanctions Screening\nRisk Rate screens the vendor name.\n"
                  "#### 2.A. Buyer Review\nThe buyer checks documents.\n#### 2.B. New Supplier Onboarding\nCoupa asks for banking data.\n"
                  "#### 3.A. FP&A Review\nFP&A checks the budget.\n### Other\nNo steps here.\n")
        steps (f/numbered-steps text)
        at (fn [ev title] {:id title :title title :evidence ev :step (f/step-of steps text {:evidence ev :title title})})
        sanctions (at "Risk Rate screens the vendor name" "Sanctions screening")
        buyer (at "The buyer checks documents" "Buyer review")
        onboarding (at "Coupa asks for banking data" "Supplier onboarding")
        fpa (at "FP&A checks the budget" "FP&A review")
        rfp (at "All new spend follows the RFP" "RFP")
        other (at "No steps here" "Other")]
    (testing "numbered headings, their numbers and the list they belong to"
      (is (= [nil nil 1 2 nil 1 2 2 3 nil] (map :n steps)))
      (is (= {:parent "Review Steps" :n 2 :sub "A"} (select-keys (:step buyer) [:parent :n :sub])))
      (is (nil? (:step other)) "text under an unnumbered heading has no step"))
    (testing "a later step comes after an earlier one of the same list"
      (is (= {:from "FP&A review" :to "Buyer review"} (select-keys (f/pair-signals fpa buyer) [:from :to])))
      (is (= :step-after (:sig (first (:why (f/pair-signals buyer sanctions)))))))
    (testing "2.A and 2.B are parallel; two lists do not order each other"
      (is (nil? (f/pair-signals buyer onboarding)))
      (is (nil? (f/pair-signals rfp sanctions))))
    (testing "only ADJACENT steps carry order: 1 → 3.A follows from 1 → 2.A → 3.A"
      (is (nil? (f/pair-signals fpa sanctions))))
    ;; business dogfood A8: no node for steps 4.B and 5 — nothing could order them
    (testing "the numbered steps no node sits under, list by list"
      (let [role (assoc (at "Coupa asks for banking data" "Coupa") :kind :system)
            step? #(not= :system (:kind %))
            miss (f/missing-steps text [sanctions buyer fpa role] step?)
            review (first (filter #(= "Review Steps" (:parent %)) miss))]
        (is (= [["2" "B"]] (map (juxt (comp str :n) :sub) (:steps review)))
            "2.B has no node: a system quoted under it is not the step")
        (is (= "#### 2.B. New Supplier Onboarding\nCoupa asks for banking data.\n" (:text (first (:steps review)))))
        (is (re-find #"^### Review Steps\n#### 1\. Sanctions" (:list-text review)) "the list's whole section comes along")
        (is (not (re-find #"### Other" (:list-text review))))
        (is (nil? (first (filter #(= "Vendor Lifecycle" (:parent %)) miss)))
            "a list no step of which has a node was not read — never reported")
        (is (= [] (f/missing-steps text [sanctions buyer onboarding fpa] (constantly true))))))
    ;; business dogfood A7: steps 1 → 2.A → 3.A were never asked — roles and
    ;; systems quoted under a step heading filled the pair budget with
    ;; «step 1 → step 2» hints, and a later part never met an earlier one's steps
    (let [kg (f/kg [(e :profile-set :profile shop-profile)])
          as (fn [c kind] (assoc c :kind kind :definition ""))
          cands (fn [batch kg] (f/edge-candidates kg batch 40))
          signals (fn [cs] (into {} (for [c cs] [#{(:from c) (:to c)} (set (map :sig (:why c)))])))]
      (testing "step order is a signal only where the ordering relation fits"
        (let [cs (signals (cands [(as sanctions :process) (as buyer :process)
                                  (assoc (as {:id "Counsel" :title "Counsel" :evidence "Risk Rate screens the vendor name"} :role)
                                         :step (:step sanctions))]
                                 kg))]
          (is (= #{:step-after} (cs #{"Buyer review" "Sanctions screening"})))
          (is (= #{} (cs #{"Counsel" "Buyer review"})) "a role «in step 1» is no earlier step")))
      (testing "adjacent steps pair across parts: the earlier part's topics come in kg"
        (let [kg2 (assoc-in kg [:concepts "Buyer review"] (as buyer :process))
              cs (cands [(as fpa :process)] kg2)]
          (is (= [["FP&A review" "Buyer review"]] (map (juxt :from :to) cs)))
          (is (= [:step-after] (map :sig (:why (first cs))))))))))

(deftest decimals-and-normalised-profiles
  ;; review 2026-10-16 (lower list)
  (is (not= (f/title-tokens "Step 4.1 Review") (f/title-tokens "Step 4.2 Review")) "4.1 and 4.2 are two steps")
  (is (= (f/title-tokens "over 5,000") (f/title-tokens "over 5k")) "amounts still read alike")
  (let [p {:id "x" :title "X" :node-types [{:id :thing :label "thing"}]
           :relations [{:id :grounded-in :label "grounded" :ordering? true}]}]
    (is (nil? (f/guard f/empty-kg (e :profile-set :profile p)))
        "a profile whose only ordering relation is grounded-in loses it in normalisation — and stands without one (2026-11-19)")
    (is (nil? (:ordering? (first (filter #(= :grounded-in (:id %)) (:profile (f/kg [(e :profile-set :profile p)]))))))
        "the flag does not survive on grounded-in")))

(deftest two-lists-under-one-heading-text-stay-two
  ;; review 2026-10-16 A23: lists were told apart by their parent's TEXT
  (let [text (str "## Purchase\n### Steps\n#### 1. Request\nThe buyer files a request.\n#### 2. Approve\nThe manager approves.\n"
                  "## Invoice\n### Steps\n#### 1. Receive\nAP receives the invoice.\n#### 2. Pay\nAP pays the invoice.\n"
                  "## Code\n```python\n# 1. load data\nx = 1\n```\n## 2024 Roadmap\nPlans.\n")
        steps (f/numbered-steps text)
        at (fn [ev] {:id ev :title ev :evidence ev :kind :process :step (f/step-of steps text {:evidence ev})})
        approve (at "The manager approves.") receive (at "AP receives the invoice.") request (at "The buyer files a request.")]
    (is (= [1 2 1 2] (keep :n steps)) "a code comment and a year are no steps")
    (is (nil? (f/pair-signals approve receive)) "step 2 of one list is not after step 1 of the other")
    (is (= :step-after (:sig (first (:why (f/pair-signals approve request))))))
    (let [miss (f/missing-steps text [request approve receive] (constantly true))]
      (is (= [["Steps" 2]] (for [l miss st (:steps l)] [(:parent l) (:n st)])) "Invoice step 2 is missing, Purchase is whole")
      (is (re-find #"Receive" (:list-text (first miss))))
      (is (not (re-find #"Request" (:list-text (first miss)))) "the list text is the Invoice list's"))))

(deftest near-duplicates-are-flagged-not-refused
  (let [kg (f/kg [(e :profile-set :profile shop-profile)
                  (e :concept-accepted :concept (typed "po-required-over-5000" "PO required above $5,000 contract value" :rule))
                  (e :concept-accepted :concept (typed "invoice" "Invoice processing" :process))
                  (e :cq-raised :cq {:id "q1" :question "Which rule is enforced in which system (e.g. contract required before work starts)?"
                                     :pattern {:relation :governed-by}})])]
    (testing "amounts read alike: 5,000 · 5000 · 5k · $5K"
      (is (= #{"po" "required" "above" "5000"} (f/title-tokens "PO required above $5K")))
      (is (= (f/title-tokens "over 5,000") (f/title-tokens "over 5k"))))
    (testing "the same rule from another part of the document, by id"
      (is (= "po-required-over-5000" (:id (f/near-duplicate kg {:id "po-required-over-5k" :title "PO required above $5K"})))))
    (testing "numbered siblings are not duplicates"
      (is (< (f/similarity "Step 1" "Step 2") f/near-duplicate-at))
      (is (< (f/similarity "Tier 1 review" "Tier 2 review") f/near-duplicate-at)))
    (testing "a related but different node is not a duplicate"
      (is (nil? (f/near-duplicate kg {:id "payroll-invoice" :title "Payroll invoice processing"})))
      (is (nil? (f/near-duplicate kg {:id "invoice" :title "Invoice processing"})) "never itself"))
    (testing "a paraphrased competency question, not a different one"
      (is (= "q1" (:id (f/similar-question kg "Which rule is enforced by or checked in which system (e.g. contract required before work starts)?"))))
      (is (nil? (f/similar-question kg "Which team performs step X?"))))))

(deftest a-gap-reads-the-source-where-its-node-came-from
  (let [text (str (apply str (repeat 300 "a")) " Invoices are subject to a 10% PO tolerance. " (apply str (repeat 300 "b")))]
    (testing "a window around the node's evidence, not the start of the text"
      (let [w (f/source-window text ["[стр. 3] invoices are subject to a 10% PO tolerance"] 100)]
        (is (= 100 (count w)))
        (is (str/includes? w "10% PO tolerance"))))
    (testing "the title is the second anchor"
      (is (str/includes? (f/source-window text [nil "PO tolerance"] 100) "PO tolerance")))
    (testing "no anchor found, or a short text: the start"
      (is (= (subs text 0 100) (f/source-window text ["nowhere to be found"] 100)))
      (is (= "short" (f/source-window "short" ["x"] 100))))
    (testing "an anchor near the end still gives a full window"
      (is (= 100 (count (f/source-window (str text "the very end") ["the very end"] 100)))))))

(deftest a-graph-carries-its-own-ontology
  (testing "every event passes the schema"
    (is (every? schema/valid? shop-events) (pr-str (map schema/explain (remove schema/valid? shop-events)))))
  (let [kg (f/kg shop-events)
        p (f/profile kg)]
    (testing "the profile folded, grounded-in joined it"
      (is (= "shop" (:id p)))
      (is (some #(= :grounded-in (:id %)) (:relations p)))
      (is (= :triggers (profile/ordering-relation p))))
    (testing "the guard speaks the profile's vocabulary"
      (is (= :unknown-relation (:error (f/guard kg (e :edge-accepted :edge {:from "invoice" :to "checkout" :type :requires :provenance :authored})))))
      (is (= :relation-misfit (:error (f/guard kg (e :edge-accepted :edge {:from "vat" :to "checkout" :type :performs :provenance :authored})))))
      (is (= :unknown-node-type (:error (f/guard kg (e :concept-accepted :concept (typed "x" "X" :metric))))))
      (is (= :unknown-node-type (:error (f/guard kg (e :concept-accepted :concept (concept "y" "Y")))))))
    (testing "the ordering relation stays a DAG"
      (is (= :requires-cycle (:error (f/guard kg (e :edge-accepted :edge {:from "checkout" :to "invoice" :type :triggers :provenance :authored}))))))
    (testing "a new copy of the ontology is taken unless it drops what the data uses"
      (is (nil? (f/guard kg (e :profile-set :profile shop-profile))))
      (is (= :ontology-breaks-data
             (:error (f/guard kg (e :profile-set :profile (update shop-profile :relations #(vec (remove (comp #{:triggers} :id) %)))))))))
    (testing "reserved relations are refused; an ontology without an ordering relation stands (2026-11-19)"
      (is (= :bad-profile (:error (f/guard f/empty-kg (e :profile-set :profile (update shop-profile :relations conj {:id :implements :label "x"}))))))
      (is (nil? (f/guard f/empty-kg (e :profile-set :profile (update shop-profile :relations conj {:id :requires :label "x"}))))
          "a model may use `requires` with any meaning")
      (is (nil? (f/guard f/empty-kg (e :profile-set :profile (update shop-profile :relations #(mapv (fn [r] (dissoc r :ordering?)) %)))))))
    (testing "labels read in both directions"
      (is (= "запускается после" (profile/label p :triggers)))
      (is (= "запускает" (profile/label p :triggers true))))
    (testing "a course's closure follows its own relation: the graph's ordering one by default"
      (is (= #{"invoice" "checkout"} (set (f/requires-closure kg #{"invoice"} (f/course-order kg {}))))))))

(deftest a-learning-graph-is-an-ordinary-model
  (let [kg (f/kg sql-events)]
    (is (= f/learning-model-id (:id (f/profile kg))))
    (is (= :requires (profile/ordering-relation (f/profile kg))))
    (is (= :learning (f/graph-kind kg)) "course words: it is on the Learning model")
    (is (f/learning-model? kg))
    (testing "a topic is one of the model's types; a tag is no type"
      (is (nil? (f/guard kg (e :concept-accepted :concept (typed "cte" "CTE" :Procedure)))))
      (is (= :unknown-node-type (:error (f/guard kg (e :concept-accepted :concept (typed "cte2" "CTE 2" :procedure)))))))
    (testing "a graph bound to no model accepts no node"
      (is (= :unknown-node-type (:error (f/guard f/empty-kg (e :concept-accepted :concept (concept "x" "X")))))))))

;; a course carries its own order (2026-12-05): the relation stored at publish,
;; else the graph's ordering one; none — the targets as listed
(deftest a-course-orders-by-its-own-relation
  (let [kg (f/kg sql-events)
        plan (fn [c] (set (map :concept (f/plan-readiness kg (merge {:targets [["agg" :apprentice]]} c)))))]
    (is (= :requires (f/course-order kg {})) "no :order: the model's ordering relation")
    (is (= :generalizes (f/course-order kg {:order :generalizes})))
    (is (nil? (f/course-order kg {:order :none})) ":none — published without an order")
    (testing "the warning: the course's relation has left the model"
      (is (nil? (f/course-order-gone kg {})))
      (is (nil? (f/course-order-gone kg {:order :none})))
      (is (= :gone (f/course-order-gone kg {:order :gone}))))
    (is (= #{"agg" "group-by" "where" "select"} (plan {})))
    (is (= #{"agg" "group-by" "where" "select"} (plan {:order :requires})))
    (is (= #{"agg"} (plan {:order :part-of})) "a relation with no edges from it: the targets alone")
    (is (nil? (f/guard kg (e :course-published :course {:id "c2" :title "C" :targets [["agg" :apprentice]]
                                                        :order :requires :part :part-of}))))
    (testing "a graph whose model has no ordering relation: no prerequisites"
      (let [flat (f/kg [(e :profile-set :profile (update shop-profile :relations #(mapv (fn [r] (dissoc r :ordering?)) %)))
                        (e :concept-accepted :concept (typed "a" "A" :process))])]
        (is (nil? (f/course-order flat {})))
        (is (= :requires (f/course-order-gone flat {})) "an old course on a model with no ordering relation is told so")
        (is (= #{"a"} (f/requires-closure flat ["a"] (f/course-order flat {}))))))))

(deftest material-on-any-type
  (let [kg (f/kg shop-events)
        obj (e :object-added :object {:id "o-inv" :concept-id "invoice" :kind :explanation :level :novice :locale "ru"
                                      :origin :authored :text "Счёт выставляют после оформления."})
        item (e :item-added :item {:id "i-inv" :primary-concept-id "invoice" :level :novice :kind :single-choice
                                   :locale "ru" :spec {:stem "?" :options ["A" "B"] :key 0}})
        kg2 (f/kg (into shop-events [obj item]))]
    (is (= :data (f/graph-kind kg)) "no course, no questions: data words")
    (is (f/courseable? kg))
    (is (not (f/coursed? kg)))
    (is (not (f/courseable? (f/kg [(e :change :ops [[:graph-set {:ontology "ontology"}] [:node-set "t" {:title "t"}]])]))) "never an ontology graph")
    (is (nil? (f/guard kg obj)) "material on a process")
    (is (nil? (f/guard (f/apply-event kg obj) item)) "and a question")
    (is (f/material? kg2 "invoice"))
    (is (not (f/material? kg2 "checkout")))
    (is (= :data (f/graph-kind kg2)) "questions on another model keep its own words")
    (let [pub (e :course-published :course {:id "c" :title "Счета" :targets [["invoice" :novice]] :order :triggers})]
      (is (nil? (f/guard kg2 pub)) "a course on any data graph")
      (is (f/coursed? (f/apply-event kg2 pub)))
      (is (= :data (f/graph-kind (f/apply-event kg2 pub))) "a course keeps the model's own words")
      (is (= [{:concept "invoice" :objects 1 :items (count (f/concept-items kg2 "invoice")) :ready? false}]
             (map #(select-keys % [:concept :objects :items :ready?]) (f/course-readiness kg2 {:targets [["invoice" :novice]]})))
          "readiness says how far a target is from 1 material + 3 questions")
      (is (= #{"invoice" "checkout"} (set (map :concept (f/plan-readiness kg2 {:targets [["invoice" :novice]] :order :triggers}))))))))

;; a graph written before models existed (no :ontology) binds to the Learning
;; model at server start: one change — the copy, each topic typed by its tag
(deftest a-learning-graph-is-migrated
  (let [old [(e :source-added :source {:id "s" :title "S"})
             (e :concept-accepted :concept {:id "a" :title "A" :definition "d" :kind :definition :source-id "s"})
             (e :concept-accepted :concept {:id "b" :title "B" :definition "d" :kind :procedure})
             (e :concept-accepted :concept {:id "c" :title "C" :definition "d"})
             (e :concept-proposed :concept {:id "p" :title "P" :definition "d" :kind :fact} :provenance :llm-drafted)
             (e :edge-accepted :edge {:from "b" :to "a" :type :requires :provenance :authored})
             (e :edge-accepted :edge {:from "c" :to "a" :type :is-confused-with :provenance :authored})
             (e :edge-proposed :edge {:from "p" :to "a" :type :see-also :provenance :llm-drafted})
             (e :course-published :course {:id "k" :title "K" :targets [["b" :novice]]})]
        kg (f/kg old)
        ops (f/learning-migration-ops kg learning-copy)
        mig (e :change :ops ops :ev/id "bind-learning-model" :ev/actor "loretile")
        after (f/apply-event kg mig)]
    (is (= learning-copy (first ops)) "the copy first")
    (is (= {"a" :Concept "b" :Procedure "c" :Concept "p" :Fact}
           (into {} (for [[_ id m] (rest ops)] [id (:kind m)]))) "each topic and proposal typed by its tag")
    (is (nil? (f/guard kg mig)) "judged whole, accepted")
    (is (= f/learning-model-id (get-in after [:ontology :graph])))
    (is (= :Procedure (get-in after [:concepts "b" :kind])))
    (is (= (get-in kg [:courses "k"]) (get-in after [:courses "k"])) "no course touched")
    (is (= :requires (f/course-order after (get-in after [:courses "k"]))) "an old course orders by the model's requires")
    (is (= [learning-copy] (f/learning-migration-ops f/empty-kg learning-copy)) "an empty graph: the copy alone")
    (testing "a graph using a relation the model lacks is refused whole and stays unbound"
      (let [odd (f/kg (conj old (e :edge-accepted :edge {:from "b" :to "c" :type :depends-on :provenance :authored})))]
        (is (= :ontology-breaks-data (:error (f/guard odd (e :change :ops (f/learning-migration-ops odd learning-copy))))))))))

;; a change that carries a copy is judged whole as a migration — a node in it
;; with NO type used to slip past (`sync-breaks` counts only kinds held): a
;; patch's create, or a first topic the server binds to the Learning model
(deftest a-first-change-types-every-node
  (let [first-change #(e :change :ops (into [learning-copy] %&))
        fresh (f/map-reader f/empty-kg)]
    (is (= :unknown-node-type (:error (f/guard f/empty-kg (first-change [:node-set "a" {:title "A"}])))) "no kind: refused")
    (is (= :ontology-breaks-data (:error (f/guard f/empty-kg (first-change [:node-set "a" {:title "A" :kind :Nope}])))) "an unknown kind: refused")
    (is (nil? (f/guard f/empty-kg (first-change [:node-set "a" {:title "A" :kind :Concept}]))) "a type of the model: stored")
    (is (= [:unknown-node-type] (map :error (:problems (f/every-problem fresh (first-change [:node-set "a" {:title "A"}]) ["a"]))))
        "the validation says the same")
    (is (= :unknown-node-type (:error (f/guard f/empty-kg (first-change [:node-set "p" {:title "P" :status :proposed}]))))
        "a proposal too")))

;; a data graph moves onto another model (2026-12-06): ONE change — the new
;; copy, the nodes of each type the new model lacks retyped — judged whole
(deftest a-graph-moves-onto-another-model
  (let [old-p (:ontology-copy (second learning-copy))
        lt #{:LearningTopic}
        new-p (-> old-p
                  (update :node-types (fn [ts] (vec (concat (remove #(#{:Fact :Procedure} (:id %)) ts)
                                                            [{:id :Claim :label "fact" :implements lt}
                                                             {:id :Step :label "Step" :implements lt}]))))
                  (assoc :id "urn:test:my-model"))
        copy2 [:graph-set {:ontology "urn:test:my-model" :ontology-version "v1" :ontology-copy new-p :ontology-cqs []}]
        kg (f/kg [(e :change :ops [learning-copy
                                   [:node-set "a" {:title "A" :kind :Fact}]
                                   [:node-set "b" {:title "B" :kind :Procedure}]
                                   [:node-set "m" {:title "M" :kind :Misconception}]
                                   [:edge-set "b" :requires "a" {}]
                                   [:edge-set "m" :misconception-of "a" {}]])
                  (e :course-published :course {:id "k" :title "K" :targets [["b" :novice]]})])
        move (fn [mapping] (e :change :ops (f/rebind-ops kg copy2 mapping)))]
    (is (= {:Fact 1 :Procedure 1 :Misconception 1} (f/used-kinds kg)))
    (testing "the mapping offered: the same label, else a type of the same interface, else none"
      (is (= :Claim (f/rebind-suggestion old-p new-p :Fact)))
      (is (= :Concept (f/rebind-suggestion old-p new-p :Procedure)) "the first type implementing LearningTopic")
      (is (nil? (f/rebind-suggestion old-p {:node-types [{:id :X :label "X"}]} :Section))))
    (is (= [copy2 [:node-set "a" {:kind :Claim}]] (f/rebind-ops kg copy2 {:Fact :Claim})) "only the mapped types' nodes")
    (is (= :ontology-breaks-data (:error (f/guard kg (move {:Fact :Claim})))) "a type left unmapped: refused")
    (let [ok (move {:Fact :Claim :Procedure :Step})
          after (f/apply-event kg ok)]
      (is (nil? (f/guard kg ok)) "every type mapped: accepted")
      (is (= "urn:test:my-model" (get-in after [:ontology :graph])))
      (is (= [:Claim :Step :Misconception] (map #(get-in after [:concepts % :kind]) ["a" "b" "m"])))
      (is (= (get-in kg [:courses "k"]) (get-in after [:courses "k"])) "no course touched")
      (testing "undone like any change: the old model and the old types back"
        (let [back (f/apply-event after (e :change :ops (f/undo-ops kg ok)))]
          (is (= f/learning-model-id (get-in back [:ontology :graph])))
          (is (= [:Fact :Procedure] (map #(get-in back [:concepts % :kind]) ["a" "b"]))))))
    (testing "what still breaks is listed: a link whose ends no longer fit"
      (let [bad (move {:Fact :Claim :Procedure :Misconception})]
        (is (= :relation-misfit (:error (f/guard kg bad))))
        (is (= [{:error :relation-misfit :detail ["b" "a" :requires]}]
               (:problems (f/every-problem (f/map-reader kg) bad []))))))))

(deftest markdown-for-the-agent
  (let [kg (f/kg shop-events)
        md (export/markdown kg "Магазин")]
    (testing "header names the ontology"
      (is (str/includes? md "# Магазин"))
      (is (str/includes? md "`triggers` запускается после / запускает")))
    (testing "foundations first: checkout precedes invoice"
      (is (< (str/index-of md "## Оформление заказа") (str/index-of md "## Выставление счёта"))))
    (testing "relations in both directions with the inverse label"
      (is (str/includes? md "- запускается после → [Оформление заказа](#checkout)"))
      (is (str/includes? md "- запускает ← [Выставление счёта](#invoice)"))
      (is (str/includes? md "- выполняется ← [Бухгалтер](#accountant)"))
      (is (str/includes? md "- type: rule")))))

(deftest competency-questions-are-checked-by-the-fold
  (let [events (into shop-events
                     [(e :cq-raised :cq {:id "cq-who" :question "Кто выполняет процесс?"
                                         :pattern {:relation :performs :from-type :process :inverse? true}})
                      (e :cq-raised :cq {:id "cq-rule" :question "Какие правила регулируют процесс?"
                                         :pattern {:relation :governed-by :from-type :process}})
                      (e :cq-raised :cq {:id "cq-free" :question "Зачем компании этот процесс?"})])
        kg (f/kg events)]
    (testing "every event passes the schema"
      (is (every? schema/valid? events) (pr-str (map schema/explain (remove schema/valid? events)))))
    (testing "a pattern is checked over the graph: nodes of the type without the relation are the gaps"
      (let [{:keys [asked answered gaps]} (f/cq-check kg (get-in kg [:cqs "cq-rule"]))]
        (is (= 2 asked)) (is (= 1 answered)) (is (= ["checkout"] gaps))))
    (testing "an inverse pattern asks from the receiving end: the process with no performer is the gap"
      (let [{:keys [asked answered gaps]} (f/cq-check kg (get-in kg [:cqs "cq-who"]))]
        (is (= 2 asked)) (is (= 1 answered)) (is (= ["checkout"] gaps))))
    (testing "a question without a pattern is a person's to judge"
      (is (nil? (f/cq-check kg (get-in kg [:cqs "cq-free"])))))
    (testing "the report puts the widest gap first (ties by id); the node work queue is derived"
      (is (= ["cq-rule" "cq-who" "cq-free"] (map :id (f/cq-report kg))))
      (is (= ["cq-rule" "cq-who"] (map :id (get (f/cq-gaps kg) "checkout"))))
      (is (not (contains? (f/cq-gaps kg) "invoice")))
      (is (not (contains? (f/cq-gaps kg) "vat"))))
    (testing "the «no relation without a reader» rule, mechanical: triggers has no question"
      (is (= [:triggers] (f/unjustified-relations kg))))
    (testing "a pattern must name the profile's relation and type"
      (is (= :unknown-relation (:error (f/guard kg (e :cq-raised :cq {:id "x" :question "?" :pattern {:relation :requires}})))))
      (is (= :unknown-relation (:error (f/guard kg (e :cq-raised :cq {:id "x" :question "?" :pattern {:relation :performs :from-type :metric}}))))))
    (testing "retiring drops it"
      (is (nil? (get-in (f/kg (conj events (e :cq-retired :id "cq-free"))) [:cqs "cq-free"]))))))

(defn- ch [& ops] (e :change :ops (vec ops)))
(defn- ch-ops [ops] (e :change :ops (vec ops)))

(deftest a-palette-is-one-of-five
  (let [kg (f/kg [(ch [:graph-set {:ontology "ontology" :title "Т"}])])]
    (doseq [p f/palettes] (is (nil? (f/guard kg (ch [:graph-set {:palette p}]))) p))
    (is (nil? (f/guard kg (ch [:graph-set {:palette nil}]))) "nil clears it")
    (doseq [bad ["neon" "" 3 {:a 1}]]
      (is (= :invalid-schema (:error (f/guard kg (ch [:graph-set {:palette bad}])))) (pr-str bad)))))

(def shop-ontology
  [(ch [:graph-set {:ontology "ontology" :title "Магазин"}]
       [:node-set "process" {:title "процесс" :definition "Шаг работы." :color "#2fa36b"}]
       [:node-set "role" {:title "роль"}]
       [:node-set "rule" {:title "правило"}]
       [:edge-set "process" :triggers "process" {:label "запускается после" :inverse "запускает" :ordering? true}]
       [:edge-set "role" :performs "process" {:label "выполняет" :inverse "выполняется"}]
       [:edge-set "process" :governed-by "rule" {:label "регулируется"}])])

;; the same URN as a symbol was asked about by nobody who asks for its text (graphs/unseen)
(deftest an-ontology-is-named-by-its-id
  (let [g (fn [o] (f/guard (f/kg []) (ch [:graph-set {:ontology o}])))]
    (is (every? nil? (map g [nil f/types-ontology "urn:loretile:model:hr"])))
    (is (nil? (g "software")) "text that is no graph's id: a file's own vocabulary (kg/loretile/loretile.edn)")
    (is (= [:invalid-schema] (distinct (map (comp :error g) ['urn:loretile:model:hr :urn:loretile:model:hr {:graph "urn:loretile:model:hr"} ["urn:loretile:model:hr"] 7 false]))))))

;; «works in» was stored as :works in, two words: the graph never read again, and the
;; server never started again (2026-12-26). One check, where every write is judged
(deftest an-id-is-stored-only-when-it-reads-back
  (let [onto (f/kg shop-ontology)
        rel (fn [r] (f/guard onto (ch [:edge-set "role" (keyword r) "rule" {}])))
        type* (fn [id] (f/guard onto (ch [:node-set id {:title "T"}])))]
    (testing "an odd id that reads back is an id: dots, slashes, umlauts, Cyrillic, a digit first"
      (doseq [id ["works-in" "a.b.c" "a/b" "a/b/c" "Größe" "über/x.y" "работает-в" "Лицо" "a_b" "a:b" "a#b" "a'b" "x1" "1a" "nil" "true"]]
        (is (contains? #{nil :own-name-slash} (:error (rel id))) (str id ": stored, or refused for its «/» as before"))
        ;; the store's reader is the server's: the browser's takes no second «/»
        #?(:clj (is (= id (subs (str (reader/read-string (pr-str (keyword id)))) 1)) (str id " is read back")))))
    (testing "as a type too (a «/» is an include's)"
      (doseq [id ["a.b.c" "Größe" "Лицо" "a_b" "1a"]] (is (nil? (type* id)) id)))
    (testing "one that would not is refused in words that name it"
      ;; the last four: a word to the server's reader, a space to the browser's
      (doseq [id ["works in" "a,b" "a(b)" "a[b" "a{b}" "a\"b" "a;b" "a@b" "a~b" "a`b" "a^b" "a\\b" "a\nb" "a:" ""
                  "a\u00a0b" "a\u2007b" "a\u202fb" "a\ufeffb"]]
        (is (= :unreadable-id (:error (rel id))) (pr-str id))
        (is (= id (:id (rel id))))
        (is (str/includes? (:detail (rel id)) (pr-str id)))
        (when (seq id) (is (= :unreadable-id (:error (type* id))) (pr-str id)))))
    (testing "wherever it stands in the event: a property's name, a language, beside the ops"
      (is (= "my key" (:id (f/guard onto (ch [:graph-set {(keyword "my key") 1}])))))
      (is (= :unreadable-id (:error (f/guard onto (assoc (ch [:node-set "a" {:title "A"}]) (keyword "ev" "my key") 1))))))
    (testing "no op or event holds what its text would not give back: a bare word, a value nested past 100 levels"
      (let [nested (fn [n] (nth (iterate vector "x") n))
            why (fn [e] (let [{:keys [error detail]} (f/guard onto e)] (when error [error (re-find #"bare word|nested more than 100" (str detail))])))]
        (is (= [:invalid-schema "bare word"] (why (ch [:graph-set {:title 'foo}])) (why (ch [:node-set "role" {:tags ['foo]}]))
               (why (ch [:edge-set "role" :performs "process" {:justification 'foo}])) (why (assoc (ch [:node-set "role" {:title "R"}]) :note 'foo))))
        (is (nil? (why (ch [:node-set "role" {:properties {"p" (nested 100)}}]))))
        (is (= [:invalid-schema "nested more than 100"] (why (ch [:node-set "role" {:properties {"p" (nested 101)}}]))
               (why (ch [:edge-set "role" :performs "process" {:properties {"p" (nested 999)}}]))))
        (is (nil? (why (ch [:node-set "role" {:title "R \ud83d\ude00"}]))) "an emoji is a letter (half of one: graphs_test, the server alone meets it)")))
    (testing "a relation named «/» is no name of an ontology's own, as a type is not"
      (is (= :own-name-slash (:error (type* "/")) (:error (rel "/")))))
    (testing "a bad id already there can be taken out"
      (let [old (f/apply-event onto (ch [:edge-set "role" (keyword "works in") "rule" {}]))]
        (is (nil? (f/guard old (ch [:edge-remove "role" (keyword "works in") "rule"]))))))
    (testing "a string is a string: free properties, titles and a data graph's ids hold anything"
      (is (nil? (f/guard onto (ch [:node-set "role" {:title "a b, (c)" :properties {"my key" "x y"}}])))))
    (testing "validation names every item"
      (is (= [[0 "works in"] [2 "Big Firm"]]
             (for [{:keys [op id error]} (:problems (f/every-problem (f/map-reader onto) (ch [:edge-set "role" (keyword "works in") "rule" {}] [:node-set "ok" {:title "Ok"}] [:node-set "Big Firm" {:title "F"}]) []))
                   :when (= :unreadable-id error)] [op id]))))))

(deftest an-ontology-is-an-ordinary-graph
  (let [onto (f/kg shop-ontology)
        v (f/vocabulary onto)]
    (testing "a graph property makes it an ontology graph; its nodes and edges are real"
      (is (:ontology-graph? onto))
      (is (= #{"process" "role" "rule"} (set (keys (:concepts onto)))))
      (is (= 3 (count (:edges onto)))))
    (testing "its vocabulary is read out of them, properties and all"
      (is (= [:process :role :rule] (mapv :id (:node-types v))))
      (is (= {:id :process :label "процесс" :description "Шаг работы." :color "#2fa36b"}
             (first (:node-types v))))
      (let [perf (profile/relation v :performs)]
        (is (= {:label "выполняет" :inverse "выполняется" :from #{:role} :to #{:process}}
               (select-keys perf [:label :inverse :from :to]))))
      (is (= :triggers (profile/ordering-relation v)))
      (is (nil? (profile/problems v)) "whole, so a data graph can take it"))
    (testing "the same events edit it: properties merge, nil removes, a second pair widens a relation"
      (let [k (f/kg (conj shop-ontology
                          (ch [:node-set "role" {:title "исполнитель" :color "#c94f7c"}]
                              [:node-set "process" {:color nil}]
                              [:node-set "system" {:title "система"}]
                              [:edge-set "system" :performs "process" {}])))
            v (f/vocabulary k)]
        (is (= "исполнитель" (:label (profile/node-type-of v :role))))
        (is (nil? (:color (profile/node-type-of v :process))))
        (is (= #{:role :system} (:from (profile/relation v :performs))))))
    (testing "removing a type takes its relations' edges with it"
      (let [v (f/vocabulary (f/kg (conj shop-ontology (ch [:node-remove "rule"]))))]
        (is (nil? (profile/node-type-of v :rule)))
        (is (nil? (profile/relation v :governed-by)))))
    (testing "an ontology graph has no conformance rules: any relation id, no usage checks"
      (is (nil? (f/guard onto (ch [:edge-set "rule" :mentions "role" {:label "упоминает"}]))))
      (is (nil? (f/guard onto (ch [:node-remove "process"])))))
    (testing "the vocabulary it would leave stays sound: no reserved id, one ordering relation at most"
      (is (= :bad-profile (:error (f/guard onto (ch [:edge-set "role" :performs "process" {:ordering? true}]))))))
    (testing "the structural rules hold everywhere"
      (is (= :missing-endpoint (:error (f/guard onto (ch [:edge-set "process" :x "nowhere" {}])))))
      (is (= :missing (:error (f/guard onto (ch [:node-remove "nowhere"])))))
      (is (= :invalid-schema (:error (f/guard onto (ch [:node-set "role" {:version 9}])))) "the fold's own keys are not set by ops")
      (is (= :missing-endpoint (:error (f/guard onto (ch [:node-set "a" {:title "A"}] [:edge-set "a" :x "b" {}]))))
          "a change is refused whole at its first bad op"))
    (testing "an ontology graph's edges read by their relation's name"
      (is (= "выполняет" (profile/label (f/profile onto) :performs)) "its edges read by their relation's name"))
    (testing "a data graph binds by a copy, reads it, and keeps vocabulary edits out"
      (let [bind (ch [:graph-set {:ontology "o-shop" :ontology-version "v1" :ontology-copy (assoc v :id "o-shop")}])
            bound (f/kg (into [bind] (rest shop-events)))]
        (is (= {:graph "o-shop" :version "v1"} (:ontology bound)))
        (is (= 4 (count (:concepts bound))))
        (testing "a node property edit passes; a kind outside the ontology does not"
          (is (nil? (f/guard bound (ch [:node-set "invoice" {:sla "2 дня" :owner "финансы"}]))))
          (is (= "2 дня" (get-in (f/kg (into [bind] (conj (vec (rest shop-events)) (ch [:node-set "invoice" {:sla "2 дня"}])))) [:concepts "invoice" :sla])))
          (is (= :unknown-node-type (:error (f/guard bound (ch [:node-set "invoice" {:kind :planet}]))))))
        (testing "conformance holds for new edges in a data graph"
          (is (= :relation-misfit (:error (f/guard bound (ch [:edge-set "vat" :performs "invoice" {}]))))))
        (testing "a copy that drops a type or relation in use is refused, with what it would break"
          (let [no-rule (-> v (assoc :id "o-shop")
                            (update :node-types #(vec (remove (comp #{:rule} :id) %)))
                            (update :relations #(vec (remove (comp #{:governed-by} :id) %))))
                err (f/guard bound (ch [:graph-set {:ontology-version "v2" :ontology-copy no-rule}]))]
            (is (= :ontology-breaks-data (:error err)))
            (is (= {:node-types [:rule] :relations [:governed-by]} (:detail err)))))
        (testing "competency questions are raised in the ontology, travel in the copy and are checked over the data"
          (let [q {:id "cq-who" :question "Кто выполняет процесс?" :pattern {:relation :performs :from-type :process :inverse? true}}]
            (is (nil? (f/guard onto (e :cq-raised :cq q))) "an ontology graph asks of its own vocabulary")
            (let [with-q (f/kg (into [(ch [:graph-set {:ontology "o-shop" :ontology-version "v2"
                                                       :ontology-copy (assoc v :id "o-shop") :ontology-cqs [q]}])]
                                     (rest shop-events)))
                  check (:check (first (filter #(= "cq-who" (:id %)) (f/cq-report with-q))))]
              (is (:inherited? (get-in with-q [:cqs "cq-who"])))
              (is (= 2 (:asked check)) "asked of every process in THIS graph")
              (is (= #{"checkout"} (set (:gaps check))) "and the one nobody performs is the gap")
              (is (= :ontology-elsewhere (:error (f/guard with-q (e :cq-retired :id "cq-who"))))
                  "an inherited question is retired in its ontology graph"))))
        (testing "a MIGRATION — the new copy with the data retyped — is judged whole (2026-11-20)"
          (let [no-rule (-> v (assoc :id "o-shop")
                            (update :node-types #(-> (vec (remove (comp #{:rule} :id) %)) (conj {:id :law :label "закон"})))
                            (update :relations #(-> (vec (remove (comp #{:governed-by} :id) %))
                                                    (conj {:id :bound-by :label "подчиняется" :from #{:process} :to #{:law}}))))
                copy [:graph-set {:ontology-version "v2" :ontology-copy no-rule}]]
            (is (nil? (f/guard bound (ch copy [:node-set "vat" {:kind :law}]
                                         [:edge-remove "invoice" :governed-by "vat"]
                                         [:edge-set "invoice" :bound-by "vat" {}])))
                "retyped to a type only the new version has, relinked by a new relation: accepted")
            (is (nil? (f/guard bound (ch copy [:node-set "vat" {:kind :law}] [:edge-remove "invoice" :governed-by "vat"])))
                "or the dropped relation's links simply removed")
            (is (= :ontology-breaks-data (:error (f/guard bound (ch copy [:node-set "vat" {:kind :law}]))))
                "a dropped relation still used is not left without meaning")
            (is (= :relation-misfit (:error (f/guard bound (ch copy [:node-set "vat" {:kind :law}]
                                                             [:edge-remove "invoice" :governed-by "vat"]
                                                             [:edge-set "vat" :bound-by "invoice" {}]))))
                "and every edge must fit its relation in the new version")))
        (testing "a copy that only adds passes"
          (is (nil? (f/guard bound (ch [:graph-set {:ontology-version "v2"
                                                    :ontology-copy (update (assoc v :id "o-shop") :node-types conj {:id :metric :label "метрика"})}])))))))))

;; «Свою онтологию» (2026-12-05): a model and its data graph made together — the
;; data graph names the model before the model has a type to copy
(deftest a-graph-waits-for-its-model
  (let [k (f/kg [(ch [:graph-set {:title "Системы" :ontology "urn:test:model"}])])]
    (is (= "urn:test:model" (get-in k [:ontology :graph])) "bound to the model, no version yet")
    (is (empty? (profile/node-types (f/profile k))) "an empty vocabulary")
    (is (= :unknown-node-type (:error (f/guard k (ch [:node-set "ivan" {:title "Иван" :kind :person}])))) "no node before the model has its type")
    (let [p (assoc (f/vocabulary (f/kg shop-ontology)) :id "urn:test:model")
          k2 (f/apply-event k (ch [:graph-set {:ontology "urn:test:model" :ontology-version "v1" :ontology-copy p}]))]
      (is (= "v1" (get-in k2 [:ontology :version])) "the first copy binds it whole")
      (is (nil? (f/guard k2 (ch [:node-set "pay" {:title "Оплата" :kind :process}])))))))

(deftest an-edit-is-reversed-not-erased
  ;; undo (2026-11-20): a new change whose ops put back what an event did
  (let [base (f/kg shop-events)
        undo (fn [evs e] (let [before (f/kg evs) ops (f/undo-ops before e)]
                           (f/kg (conj (conj evs e) (ch-ops ops)))))
        same? (fn [a b] (and (= (set (keys (:concepts a))) (set (keys (:concepts b))))
                             (= (set (map (juxt :from :type :to) (:edges a))) (set (map (juxt :from :type :to) (:edges b))))))]
    (testing "a property set, then undone"
      (let [e (ch [:node-set "invoice" {:sla "2 дня" :title "Счёт"}])
            k (undo shop-events e)]
        (is (nil? (get-in k [:concepts "invoice" :sla])))
        (is (= "Выставление счёта" (get-in k [:concepts "invoice" :title])))))
    (testing "a node removed — with its links — comes back"
      (let [k (undo shop-events (ch [:node-remove "invoice"]))]
        (is (same? base k))))
    (testing "the editor's own events"
      (is (same? base (undo shop-events (e :concept-accepted :concept (typed "x" "Икс" :process)))))
      (is (same? base (undo shop-events (e :concept-discarded :id "invoice"))))
      (is (same? base (undo shop-events (e :edge-accepted :edge {:from "accountant" :to "checkout" :type :performs :provenance :authored}))))
      (is (= "Выставление счёта" (get-in (undo shop-events (e :version-created :entity :concept :id "invoice" :change :patch
                                                              :payload {:title "Новое имя"}))
                                         [:concepts "invoice" :title]))))
    (testing "a change of several ops is reversed as a whole, last op first"
      (let [k (undo shop-events (ch [:node-set "z" {:title "Зет" :kind :rule}] [:edge-set "invoice" :governed-by "z" {}]))]
        (is (same? base k))))
    (testing "an undo is itself a valid change"
      (let [e (ch [:node-remove "invoice"])
            evs (conj shop-events e)]
        (is (nil? (f/guard (f/kg evs) (ch-ops (f/undo-ops (f/kg shop-events) e)))))))))

(deftest a-review-is-a-second-marker
  ;; 2026-12-09: accepted = usable; reviewed = a person looked at it since it last changed
  (let [by (fn [actor ts ev] (assoc ev :ev/actor actor :ev/ts ts))
        mark (by "a-anna" 100 (merge (e :change :ops []) (ops/mark-reviewed ["invoice" "vat"] [["invoice" :governed-by "vat"]])))
        guarded (fn [evs ev] (or (f/guard (f/kg evs) ev) (f/kg (conj evs ev))))
        k (guarded shop-events mark)
        evs (conj shop-events mark)
        edge #(first (filter (fn [x] (= ["invoice" :governed-by "vat"] [(:from x) (:type x) (:to x)])) (:edges %)))]
    (testing "marked in one change: who, when"
      (is (= {:by "a-anna" :at 100} (get-in k [:concepts "invoice" :reviewed])))
      (is (f/reviewed? (get-in k [:concepts "vat"])))
      (is (= {:by "a-anna" :at 100} (:reviewed (edge k))))
      (is (not (f/reviewed? (get-in k [:concepts "checkout"]))) "everything else is unreviewed")
      (is (nil? (get-in k [:concepts "invoice" :properties])) "never a free property"))
    (testing "a content change by someone else takes the mark off; the reviewer's own keeps it"
      (let [k2 (guarded evs (by "a-boris" 200 (ch [:node-set "invoice" {:definition "иначе"}])))]
        (is (not (f/reviewed? (get-in k2 [:concepts "invoice"]))))
        (is (f/reviewed? (get-in k2 [:concepts "vat"])) "the others stay"))
      (is (f/reviewed? (get-in (guarded evs (by "a-anna" 200 (ch [:node-set "invoice" {:definition "иначе"}]))) [:concepts "invoice"])))
      (is (not (f/reviewed? (get-in (guarded evs (by "api" 200 (ch [:node-set "invoice" {:properties {"sla" "2 дня"}}]))) [:concepts "invoice"])))
          "a property through the API: unreviewed again")
      (is (not (f/reviewed? (edge (guarded evs (by "a-boris" 200 (ch [:edge-set "invoice" :governed-by "vat" {:properties {"since" 2024}}])))))))
      (is (f/reviewed? (get-in (guarded evs (by "a-boris" 200 (ch [:node-set "invoice" {:title "Выставление счёта"}]))) [:concepts "invoice"]))
          "the same words again change nothing"))
    (testing "colour and icon never take it off"
      (is (f/reviewed? (get-in (guarded evs (by "a-boris" 200 (ch [:node-set "invoice" {:color "#123456" :icon "x"}]))) [:concepts "invoice"]))))
    (testing "unmarked"
      (let [k2 (guarded evs (by "a-anna" 300 (merge (e :change :ops []) (ops/unmark-reviewed ["invoice"]))))]
        (is (not (f/reviewed? (get-in k2 [:concepts "invoice"]))))))
    (testing "the guard: a person, an accepted node or link that is there"
      (is (= :invalid-schema (:error (f/guard (f/kg shop-events) (by "api" 1 (merge (e :change :ops []) (ops/mark-reviewed ["invoice"])))))) "not by an API client")
      (is (= :invalid-schema (:error (f/guard (f/kg shop-events) (by "a-anna" 1 (ch [:node-set "invoice" {:reviewed {:by "a-boris" :at 1}}]))))) "never a forged mark")
      (let [k (f/kg (conj shop-events (e :concept-proposed :concept (typed "p1" "Предложение" :process) :provenance :llm-drafted)))]
        (is (= :invalid-schema (:error (f/guard k (by "a-anna" 1 (ch [:node-set "p1" {:reviewed true}]))))) "a proposal is not reviewed")
        (is (nil? (f/guard k (by "a-anna" 1 (ch [:node-set "p1" {:status :accepted :reviewed true}])))) "accepted and reviewed at once"))
      (is (= :missing (:error (f/guard (f/kg shop-events) (by "a-anna" 1 (merge (e :change :ops []) (ops/mark-reviewed ["nope"])))))))
      (is (= :missing (:error (f/guard (f/kg shop-events) (by "a-anna" 1 (merge (e :change :ops []) (ops/mark-reviewed [] [["vat" :governed-by "invoice"]]))))))
          "a mark never makes a link"))
    (testing "undo: a reversing change"
      (let [undo (fn [evs ev] (let [ops (f/undo-ops (f/kg evs) ev)] (by (:ev/actor ev) 500 (ch-ops ops))))
            u (undo shop-events mark)
            k2 (guarded evs u)]
        (is (nil? (f/guard k u)))
        (is (not (f/reviewed? (get-in k2 [:concepts "invoice"]))))
        (is (not (f/reviewed? (edge k2))))
        (let [unmark (by "a-anna" 300 (merge (e :change :ops []) (ops/unmark-reviewed ["invoice"])))
              k3 (guarded (conj evs unmark) (undo evs unmark))]
          (is (= {:by "a-anna" :at 500} (get-in k3 [:concepts "invoice" :reviewed])) "an unmark undone marks it again"))
        (let [rm (by "a-anna" 300 (ch [:node-remove "invoice"]))
              k3 (guarded (conj evs rm) (undo evs rm))]
          (is (f/reviewed? (get-in k3 [:concepts "invoice"])) "a removed node comes back with its mark")
          (is (f/reviewed? (edge k3))))))))

(deftest an-ontology-that-can-grow-hears-about-unfitting-pairs
  ;; slice 4 (2026-11-20): role ↔ rule has no relation in the shop ontology;
  ;; a signalled pair of them is asked only when the ontology can grow
  (let [kg (f/kg shop-events)
        batch [{:id "boss" :title "Главный бухгалтер" :definition "Ведёт учёт." :kind :role}
               {:id "tax" :title "Налог" :definition "Его проверяет Главный бухгалтер." :kind :rule}]
        pair? (fn [cs] (some #(= #{"boss" "tax"} #{(:a %) (:b %)}) cs))]
    (is (not (pair? (f/edge-candidates kg batch 20))) "closed: no relation fits, never asked")
    (let [c (first (filter #(= #{"boss" "tax"} #{(:a %) (:b %)}) (f/edge-candidates kg batch 20 {:open? true})))]
      (is (some? c) "open: the signalled pair is asked")
      (is (= [] (:fits c)) "with no relation to suggest"))))

(deftest properties-reach-every-reader
  ;; 2026-11-19: what a person sets on a node or an edge in the popup must
  ;; reach the agent export, the RDF and the read tools — not only the app
  (let [kg (f/kg (conj shop-events
                       (ch [:node-set "invoice" {:properties {"sla" "2 дня" "owner" "финансы"}}]
                           [:edge-set "accountant" :performs "invoice" {:properties {"since" "2024" "share" "30 %"}}])))
        md (export/markdown kg "Магазин")
        ttl (rdf/turtle kg {:title "Магазин" :base "urn:loretile:shop/" :lang "ru"})
        node (gt/open-node {:kg kg} "invoice")
        edges (gt/list-edges kg :performs nil)]
    (testing "the fold keeps them, apart from its own keys"
      (is (= [["owner" "финансы"] ["sla" "2 дня"]] (vec (f/node-props (get-in kg [:concepts "invoice"])))))
      (let [e (first (filter #(= :performs (:type %)) (:edges kg)))]
        (is (= [["share" "30 %"] ["since" "2024"]] (vec (f/edge-props e))))
        (is (= "denis" (:changed-by e)) "an edge-set says who changed the edge")))
    (testing "the agent markdown"
      (is (str/includes? md "- owner: финансы"))
      (is (str/includes? md "- sla: 2 дня"))
      (is (str/includes? md "{share: 30 %; since: 2024}") "an edge's properties ride on its line"))
    (testing "the RDF: node properties under their key, edge properties on a reified statement"
      (is (str/includes? ttl "@prefix vp: <urn:loretile:shop/vocab/prop#>"))
      (is (re-find #"vp:sla \"2 дня\"@ru" ttl))
      (is (re-find #"(?s)rdf:Statement ;\s+rdf:subject <urn:loretile:shop/node/accountant> ;\s+rdf:predicate v:performs ;\s+rdf:object <urn:loretile:shop/node/invoice> ;\s+vp:share \"30 %\"@ru ;\s+vp:since \"2024\"@ru" ttl)))
    (testing "the read tools"
      (is (str/includes? node "properties: owner = финансы; sla = 2 дня"))
      (is (str/includes? edges "{share = 30 %; since = 2024}")))))

(deftest the-fold-sees-ontology-pitfalls
  (let [profile (update shop-profile :relations conj {:id :related :label "связан с" :from #{:process} :to #{:process}})
        events [(e :profile-set :profile profile)
                (e :concept-accepted :concept (typed "a" "A" :process))
                (e :concept-accepted :concept (typed "b" "B" :process))
                (e :concept-accepted :concept (typed "lonely" "Один" :process))
                (e :edge-accepted :edge {:from "a" :to "b" :type :related :provenance :authored})
                (e :edge-accepted :edge {:from "b" :to "a" :type :related :provenance :authored})]
        kg (f/kg events)
        pits (f/ontology-pitfalls kg)
        kinds (frequencies (map :kind pits))]
    (testing "a directed relation used both ways between two nodes, once"
      (is (= 1 (:symmetric-use kinds)))
      (is (= ["b" "a" :related] (:detail (first (filter #(= :symmetric-use (:kind %)) pits))))))
    (testing "a node with no edge; types and relations nobody uses"
      (is (= ["lonely"] (map :detail (filter #(= :isolated (:kind %)) pits))))
      (is (= #{:role :rule} (set (map :detail (filter #(= :unused-type (:kind %)) pits)))))
      (is (= #{:triggers :performs :governed-by} (set (map :detail (filter #(= :unused-relation (:kind %)) pits))))))
    (testing "an empty graph reports none"
      (is (empty? (f/ontology-pitfalls (f/kg [(e :profile-set :profile shop-profile)])))))))

(deftest the-read-tools-speak-any-ontology
  (let [kg (f/kg (into shop-events
                       [(e :cq-raised :cq {:id "cq-who" :question "Кто выполняет процесс?"
                                           :pattern {:relation :performs :from-type :process :inverse? true}})]))]
    (testing "open-node reads a custom graph's relations both ways, in its words"
      (let [s (gt/open-node {:kg kg} "invoice")]
        (is (str/includes? s "[process: процесс]"))
        (is (str/includes? s "запускается после: Оформление заказа"))
        (is (str/includes? s "выполняется ← Бухгалтер"))
        (is (str/includes? s "регулируется: НДС на цифровые товары"))
        (is (not (str/includes? s "questions:")) "no question counts where it has none")))
    (testing "material: clipped for a prompt, whole for an agent, with its level"
      (let [long-list (str "Exceptions: " (str/join "; " (map #(str "case " %) (range 1 40))))
            kg2 (f/kg (conj shop-events (e :object-added :object {:id "o-ex" :concept-id "invoice" :kind :explanation
                                                                   :level :novice :locale "ru" :text long-list})))
            short-view (gt/open-node {:kg kg2} "invoice")
            agent-view (gt/open-node {:kg kg2 :material-chars 4000} "invoice")]
        (is (not (str/includes? short-view "case 39")))
        (is (str/includes? agent-view "case 39"))
        (is (str/includes? agent-view "[explanation, novice, ru]"))))
    (testing "the node's unanswered competency questions ride along"
      (is (str/includes? (gt/open-node {:kg kg} "checkout") "unanswered competency questions: Кто выполняет процесс?"))
      (is (not (str/includes? (gt/open-node {:kg kg} "invoice") "unanswered"))))
    (testing "search, list (foundations first, by type), describe, check"
      (is (str/starts-with? (gt/search-nodes kg nil "счёт") "invoice — Выставление счёта [process]"))
      (is (= ["checkout — Оформление заказа [process] · not reviewed" "invoice — Выставление счёта [process] · not reviewed"]
             (str/split-lines (gt/list-nodes kg :process))))
      (is (str/includes? (gt/describe-ontology kg) "- triggers — запускается после (process → process) [ordering]"))
      (is (str/includes? (gt/describe-ontology kg) "reads from the LATER node to the EARLIER one"))
      (is (str/includes? (gt/check-cqs kg) "answered 1/2; gaps: Оформление заказа"))
      (is (= "Бухгалтер (accountant) —выполняет→ Выставление счёта (invoice) · not reviewed" (gt/list-edges kg :performs nil)))
      (is (= 3 (count (str/split-lines (gt/list-edges kg nil "invoice")))) "every relation around one node")
      (is (str/includes? (gt/list-edges kg nil nil 1) "… and 2 more")))
    (testing "a learning graph reads in its model's words"
      (let [s (gt/open-node {:kg (f/kg sql-events)} "group-by")]
        (is (str/includes? s "[Concept]"))
        (is (str/includes? s "requires: Фильтры WHERE"))
        (is (str/includes? s "unlocks ← Агрегатные функции"))
        (is (str/includes? s "questions: 3"))))))

;; What a MODEL reads (2026-10-21, after Netflix's UDA): what each type and
;; relation means, who owns the graph, which links are the model's own
;; inference, material that search can reach — and the same graph as RDF.
(deftest the-graph-tells-a-model-what-it-means
  (let [inferred {:from "accountant" :to "checkout" :type :performs :provenance :llm-drafted
                  :justification "the handbook says accounting closes every order" :inferred? true}
        evs (into shop-events
                  [(e :profile-set :profile (-> shop-profile
                                                (describe :relation :performs "Роль → процесс: роль делает этот процесс.")
                                                (describe :node-type :rule "Обязательное условие.")))
                   (e :graph-owner-set :owner {:team "Финансы" :contact "fin@example.com"})
                   (e :edge-accepted :edge inferred)
                   (e :object-added :object {:id "o-tol" :concept-id "invoice" :kind :explanation :level :novice :locale "ru"
                                             :text "Счёт оплачивается, если расхождение с заказом не больше 10% (tolerance)."})])
        kg (f/kg evs)]
    (testing "a description is words on the vocabulary — it travels in the copy"
      (is (= "Роль → процесс: роль делает этот процесс." (:description (profile/relation (f/profile kg) :performs))))
      (is (= "Обязательное условие." (:description (profile/node-type-of (f/profile kg) :rule))))
      )
    (testing "describe-ontology: the owner first, then each word with its meaning"
      (let [d (gt/describe-ontology kg)]
        (is (str/includes? d "owner: Финансы (fin@example.com)"))
        (is (str/includes? d "- performs — выполняет (role → process): Роль → процесс: роль делает этот процесс."))
        (is (str/includes? d "- rule — правило: Обязательное условие."))))
    (testing "an owner names a team"
      (is (= :invalid-schema (:error (f/guard kg (e :graph-owner-set :owner {:team "  "})))))
      (is (= {:team "Финансы"} (:owner (f/kg (conj evs (e :graph-owner-set :owner {:team " Финансы " :contact ""}))))))
      (is (str/includes? (gt/describe-ontology (f/kg sql-events)) "ontology: Learning") "no owner, no owner line")
      (is (not (str/includes? (gt/describe-ontology (f/kg sql-events)) "owner:"))))
    (testing "the learning profile explains its own relations"
      (is (str/includes? (gt/describe-ontology (f/kg sql-events)) "B is a prerequisite of A")))
    (testing "an inferred link says so, with its reason, everywhere an agent reads"
      (is (str/includes? (gt/open-node {:kg kg} "checkout")
                         "выполняется ← Бухгалтер (inferred: the handbook says accounting closes every order)"))
      (is (str/includes? (gt/list-edges kg :performs nil) "Оформление заказа (checkout) (inferred: the handbook"))
      (is (not (str/includes? (gt/open-node {:kg kg} "invoice") "inferred")) "a stated link reads as before")
      (let [md (export/markdown kg "Магазин")]
        (is (str/includes? md "Owner: Финансы (fin@example.com)"))
        (is (str/includes? md "- `performs` выполняет / выполняется: Роль → процесс"))
        (is (str/includes? md "*inferred, not stated in the source*: the handbook says"))))
    (testing "search reaches material, and shows the words that matched"
      (let [s (gt/search-nodes kg nil "tolerance")]
        (is (str/starts-with? s "invoice — Выставление счёта [process]"))
        (is (str/includes? s "material: …") s)
        (is (str/includes? s "10% (tolerance)")))
      (is (not (str/includes? (gt/search-nodes kg nil "счёт") "material:")) "a title hit needs no snippet"))
    (testing "search forgives ё and word endings, and says where to go when it finds nothing"
      (doseq [q ["счет" "счета" "счёту" "выставлении счетов"]]
        (is (str/starts-with? (gt/search-nodes kg nil q) "invoice — Выставление счёта") q))
      (is (= ["счет" "счет" "invoice" "ро"] (vec (gt/stems "Счёт счета invoices ро"))))
      (let [none (gt/search-nodes kg nil "zzzz")]
        (is (str/includes? none "no node matches «zzzz» (4 nodes in the graph)"))
        (is (str/includes? none "list-nodes"))))
    (testing "the graph as RDF: classes, properties, nodes, edges, the inference, the owner"
      (let [ttl (rdf/turtle kg {:title "Магазин" :base "urn:loretile:shop/" :lang "ru"})]
        (is (str/includes? ttl "@prefix v: <urn:loretile:shop/vocab#> ."))
        (is (str/includes? ttl "v:rule a owl:Class ;\n    rdfs:label \"правило\"@ru ;\n    rdfs:comment \"Обязательное условие.\"@ru ."))
        (is (str/includes? ttl "v:performs a owl:ObjectProperty ;"))
        (is (str/includes? ttl "rdfs:domain v:role ;"))
        (is (str/includes? ttl "lt:ordering true"))
        (is (str/includes? ttl "<urn:loretile:shop/node/invoice> a v:process ;\n    rdfs:label \"Выставление счёта\"@ru"))
        (is (str/includes? ttl "lt:material \"Счёт оплачивается, если расхождение с заказом не больше 10% (tolerance).\"@ru"))
        (is (str/includes? ttl "<urn:loretile:shop/node/invoice> v:triggers <urn:loretile:shop/node/checkout> ."))
        (is (str/includes? ttl "rdf:subject <urn:loretile:shop/node/accountant> ;\n    rdf:predicate v:performs ;\n    rdf:object <urn:loretile:shop/node/checkout> ;\n    lt:inferred true"))
        (is (str/includes? ttl "lt:owner [ a lt:Owner ; lt:team \"Финансы\" ; lt:contact \"fin@example.com\" ]"))
        (is (= 1 (count (re-seq #"rdf:Statement" ttl))) "only the inferred link is reified")))
    (testing "RDF of a learning graph: its model's types and words, escaped text"
      (let [ttl (rdf/turtle (f/kg (conj sql-events (e :concept-accepted :concept {:id "q\"t" :title "Кавычка \" и\nстрока" :definition "d"})))
                            {:title "SQL" :base "urn:loretile:sql/" :lang "ru"})]
        (is (str/includes? ttl "v:requires a owl:ObjectProperty ;\n    rdfs:label \"requires\"@ru"))
        (is (str/includes? ttl "a v:Concept ;"))
        (is (str/includes? ttl "<urn:loretile:sql/node/q%22t>"))
        (is (str/includes? ttl "rdfs:label \"Кавычка \\\" и\\nстрока\"@ru"))))))

;; A new version of a source flags what changed, not the whole page (the
;; change test 2026-10-23: 207 topics flagged where 5 facts had changed).
(deftest a-new-version-flags-only-what-changed
  (let [old-text "# AP\n\nAll invoices are subject to a 10% PO tolerance.\n\nPayment Runs are completed on Thursdays.\n\nVendors email ap@example.com."
        new-text "# AP\n\nAll invoices are subject to a 5% PO tolerance.\n\nPayment   Runs are completed on Thursdays.\n\nVendors email ap@example.com."
        kg (f/kg [(e :profile-set :profile shop-profile)
                  (e :source-added :source {:id "src-ap" :title "ap.md" :ref "src-ap.md"})
                  (e :concept-accepted :concept (assoc (typed "tolerance" "10% tolerance" :rule) :source-id "src-ap" :evidence "All invoices are subject to a 10% PO tolerance."))
                  (e :concept-accepted :concept (assoc (typed "run" "Weekly run" :process) :source-id "src-ap" :evidence "Payment Runs are completed on Thursdays."))
                  (e :concept-accepted :concept (assoc (typed "inbox" "AP inbox" :process) :source-id "src-ap"))
                  (e :concept-accepted :concept (assoc (typed "ghost" "Ghost" :process) :source-id "src-ap" :evidence "A sentence that was never in the page at all."))])
        topics ["tolerance" "run" "inbox" "ghost"]]
    (testing "a quote gone from the new text changed; one still there (spaces aside) is kept"
      (is (= {:changed ["tolerance"] :kept ["run"] :unchecked ["inbox" "ghost"]}
             (f/sort-by-quote kg topics old-text new-text))))
    (testing "without the old text, a quote missing from the new text counts as changed"
      (is (= {:changed ["tolerance" "ghost"] :kept ["run"] :unchecked ["inbox"]}
             (f/sort-by-quote kg topics nil new-text))))
    (testing "without the new text nothing can be checked"
      (is (= {:unchecked topics} (f/sort-by-quote kg topics old-text nil))))
    (testing "an agent lists what is stale and reads the quote each was written from"
      (let [kg2 (f/kg [(e :profile-set :profile shop-profile)
                       (e :source-added :source {:id "src-ap" :title "ap.md" :ref "src-ap.md"})
                       (e :concept-accepted :concept (assoc (typed "tolerance" "10% tolerance" :rule) :source-id "src-ap" :evidence "All invoices are subject to a 10% PO tolerance."))
                       (e :concept-accepted :concept (assoc (typed "run" "Weekly run" :process) :source-id "src-ap" :evidence "Payment Runs are completed on Thursdays."))
                       (e :source-updated :id "src-ap" :change :material :concepts ["tolerance"])
                       (e :source-updated :id "src-ap" :change :patch :concepts ["run"])])]
        (is (= "tolerance — 10% tolerance [rule] · not reviewed" (gt/list-nodes kg2 nil true)))
        (is (= "no stale nodes: no source changed under what the graph says" (gt/list-nodes (f/kg shop-events) nil true)))
        (is (str/includes? (gt/open-node {:kg kg2} "tolerance") "quote from its source: «All invoices are subject to a 10% PO tolerance.»"))))))

;; An ontology from an ontology editor, saved as Turtle, becomes
;; a graph's profile (2026-10-23 — the reverse of the RDF export).
(def editor-ttl "
@prefix : <http://example.org/shop#> .
@prefix owl: <http://www.w3.org/2002/07/owl#> .
@prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
@prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
@prefix skos: <http://www.w3.org/2004/02/skos/core#> .

<http://example.org/shop> rdf:type owl:Ontology ;
    rdfs:label \"Shop operations\"@en , \"Как работает магазин\"@ru ;
    rdfs:comment '''How the shop runs;
its processes and roles.'''@en .

# classes
:Process rdf:type owl:Class ; rdfs:label \"process\"@en , \"процесс\"@ru ;
    skos:definition \"A sequence of work.\"@en .
:Role a owl:Class ; rdfs:label \"role\"@en .
:BusinessRule a owl:Class .
:Team a owl:Class ; rdfs:subClassOf :Role .

# object properties
:comesAfter a owl:ObjectProperty ; rdfs:label \"comes after\"@en ;
    rdfs:domain :Process ; rdfs:range :Process .
:performs a owl:ObjectProperty ; rdfs:label \"performs\" ;
    rdfs:domain [ a owl:Class ; owl:unionOf ( :Role :Team ) ] ; rdfs:range :Process ;
    owl:inverseOf :performedBy .
:performedBy a owl:ObjectProperty ; rdfs:label \"is performed by\" .
:governedBy a owl:ObjectProperty ; rdfs:range :BusinessRule ; rdfs:comment \"X must follow the rule.\" .
:extends a owl:ObjectProperty , owl:TransitiveProperty ; rdfs:domain :Process ; rdfs:range :Process .
:relatedTo a owl:ObjectProperty , owl:SymmetricProperty .

# what Loretile does not model
:amount a owl:DatatypeProperty ; rdfs:range xsd:decimal .
:Checkout a :Process ; :amount 12.5 .
[] a owl:Restriction ; owl:onProperty :performs ; owl:someValuesFrom :Role .
")

(deftest an-ontology-comes-in-as-turtle
  (testing "the parser reads what a modelling tool writes"
    (let [{:keys [triples]} (turtle/parse editor-ttl)]
      (is (some #(= % ["http://example.org/shop#Team" "http://www.w3.org/2000/01/rdf-schema#subClassOf" "http://example.org/shop#Role"]) triples))
      (is (some #(= (nth % 2) {:value "How the shop runs;\nits processes and roles." :lang "en"}) triples) "long strings keep their newline")
      (is (some #(= (nth % 2) {:value "12.5" :datatype "http://www.w3.org/2001/XMLSchema#decimal"}) triples))
      (is (= 2 (count (filter #(= "http://www.w3.org/1999/02/22-rdf-syntax-ns#first" (second %)) triples))) "the union is a collection")))
  (let [{:keys [profile report error]} (turtle/profile (turtle/parse editor-ttl) {:lang "ru"})
        rel (fn [id] (first (filter #(= id (:id %)) (:relations profile))))]
    (testing "classes become node types, labels in the graph's language first"
      (is (nil? error))
      (is (= [:process :role :business-rule :team] (mapv :id (:node-types profile))))
      (is (= "процесс" (:label (first (:node-types profile)))))
      (is (= "A sequence of work." (:description (first (:node-types profile)))))
      (is (= "business rule" (:label (nth (:node-types profile) 2))) "no label: the local name, in words")
      (is (= "Как работает магазин" (:title profile)))
      (is (= "How the shop runs;\nits processes and roles." (:brief profile)) "the English comment when there is no Russian one"))
    (testing "object properties become relations: endpoints, unions, inverse, flags"
      (is (= {:id :performs :label "performs" :from #{:role :team} :to #{:process} :inverse "is performed by"} (rel :performs)))
      (is (nil? (rel :performed-by)) "the inverse is the same relation read backwards, not a second one")
      (is (= #{:business-rule} (:to (rel :governed-by))))
      (is (nil? (:from (rel :governed-by))) "no domain: any type")
      (is (= "X must follow the rule." (:description (rel :governed-by))))
      (is (:symmetric? (rel :related-to)))
      (is (:acyclic? (rel :extends-x)) "transitive → acyclic"))
    (testing "the order: a relation from a type to itself whose name reads later → earlier"
      (is (:ordering? (rel :comes-after)))
      (is (= 1 (count (filter :ordering? (:relations profile)))))
      (is (= "comes-after" (:ordering report))))
    (testing "the reserved ids are renamed, and the report says so"
      (is (rel :extends-x))
      (is (= ["extends → extends-x"] (:renamed report))))
    (testing "what Loretile does not model is counted, never silently dropped"
      (is (= {:subclasses 1 :data-properties 1 :individuals 1 :restrictions 1} (:skipped report))))
    (testing "the profile is sound and folds into a graph"
      (is (nil? (profile/problems profile)))
      (is (nil? (profile/problems (profile/normalize profile))))
      (is (nil? (f/guard f/empty-kg (e :profile-set :profile profile))))))
  (testing "no order relation in the file: a neutral one is added, never a guessed direction"
    (let [{:keys [profile report]} (turtle/profile (turtle/parse "@prefix : <http://x#> . @prefix owl: <http://www.w3.org/2002/07/owl#> .
:A a owl:Class . :precedes a owl:ObjectProperty ; <http://www.w3.org/2000/01/rdf-schema#domain> :A ; <http://www.w3.org/2000/01/rdf-schema#range> :A .") {})]
      (is (not (:ordering? (first (:relations profile)))) "«precedes» reads earlier → later: never the order")
      (is (= {:id :comes-after :label "comes after" :inverse "comes before"} (select-keys (last (:relations profile)) [:id :label :inverse])))
      (is (:ordering-added report))
      (is (nil? (profile/problems profile)))))
  (testing "a file with no class, and a broken file, are refused in words"
    (is (= "no classes (owl:Class or rdfs:Class) in the file" (:error (turtle/profile (turtle/parse "@prefix : <http://x#> . :a :b :c .") {}))))
    (is (thrown-with-msg? #?(:cljs js/Error :clj Exception) #"unknown prefix" (turtle/parse ":a :b :c .")))
    (is (thrown-with-msg? #?(:cljs js/Error :clj Exception) #"unclosed string" (turtle/parse "<a> <b> \"oops ."))))
  (testing "round trip: a Loretile graph's RDF export comes back as the same vocabulary"
    (let [kg (f/kg (into shop-events [(e :profile-set :profile (describe shop-profile :relation :performs "Роль → процесс."))]))
          ttl (rdf/turtle kg {:title "Магазин" :base "urn:loretile:shop/" :lang "ru"})
          {:keys [profile report]} (turtle/profile (turtle/parse ttl) {:lang "ru"})
          strip (fn [p] {:types (mapv #(select-keys % [:id :label :description]) (:node-types p))
                         :rels (mapv #(select-keys % [:id :label :inverse :from :to :ordering? :acyclic? :symmetric? :description])
                                     (remove #(= :grounded-in (:id %)) (:relations p)))})]
      (is (= (strip (profile/normalize shop-profile)) (update (strip profile) :rels #(mapv (fn [r] (dissoc r :description)) %)))
          "types, relations, labels, inverses, endpoints and the order survive")
      (is (= "Роль → процесс." (:description (first (filter #(= :performs (:id %)) (:relations profile))))))
      (is (= 4 (get-in report [:skipped :individuals])) "the graph's own nodes are counted, not imported"))))

;; Who changed what (2026-10-21: every event said «denis»). The actor is a
;; device id; `author-named` in the graph's own log says whose it is.
(deftest every-change-names-its-author
  (let [evs [(e :profile-set :profile shop-profile)
             (e :author-named :author {:id "a-anna" :name "Анна"} :ev/actor "a-anna")
             (e :concept-accepted :concept (typed "invoice" "Счёт" :process) :ev/actor "a-anna" :ev/ts 1792540800000)
             (e :object-added :object {:id "o1" :concept-id "invoice" :kind :explanation :level :novice :locale "ru" :text "текст"}
                :ev/actor "a-boris" :ev/ts 1792627200000)]
        kg (f/kg evs)
        c (get-in kg [:concepts "invoice"])]
    (testing "the fold keeps who added a topic and who changed it last, and when"
      (is (= ["a-anna" "a-boris" 1792627200000] [(:added-by c) (:changed-by c) (:changed-at c)]))
      (is (= "Анна" (f/author-name kg "a-anna")))
      (is (= "a-boris" (f/author-name kg "a-boris")) "an unnamed author reads as their id")
      (is (= "denis" (f/author-name (f/kg sql-events) "denis")) "old logs read as before"))
    (testing "only an author names themself, and with a name"
      (is (= :invalid-schema (:error (f/guard kg (e :author-named :author {:id "a-boris" :name "Борис"} :ev/actor "a-anna")))))
      (is (= :invalid-schema (:error (f/guard kg (e :author-named :author {:id "a-boris" :name "  "} :ev/actor "a-boris")))))
      (is (nil? (f/guard kg (e :author-named :author {:id "a-boris" :name "Борис"} :ev/actor "a-boris")))))
    (testing "a rewrite of the topic changes «last changed by»"
      (let [kg2 (f/kg (conj evs (e :version-created :entity :concept :id "invoice" :change :patch
                                   :payload {:definition "новое"} :ev/actor "a-anna" :ev/ts 1792713600000)))]
        (is (= ["a-anna" "a-anna"] ((juxt :added-by :changed-by) (get-in kg2 [:concepts "invoice"]))))))
    (testing "every reader says it: open-node, the markdown export, RDF"
      (is (str/includes? (gt/open-node {:kg kg} "invoice") "added by Анна; last changed by a-boris on 2026-10-22"))
      (is (str/includes? (export/markdown kg "Магазин") "- added by Анна; last changed by a-boris on 2026-10-22"))
      (let [ttl (rdf/turtle kg {:title "Магазин" :base "urn:loretile:shop/" :lang "ru"})]
        (is (str/includes? ttl "dcterms:creator \"Анна\""))
        (is (str/includes? ttl "lt:lastChangedBy \"a-boris\""))
        (is (str/includes? ttl "dcterms:modified \"2026-10-22\"^^xsd:date"))))))

;; The graph navigates, the document answers (2026-10-21: the raw handbook
;; page scored ~70/70 against the graph's ~55/70 — the intake loses detail).
(deftest a-node-opens-onto-its-source
  (let [doc (str "# Accounts payable\n\nVendors send invoices to ap@example.com.\n\n"
                 "## Payment runs\n\nPayment runs happen every Thursday. Invoices must be fully approved by Wednesday EOD.\n\n"
                 "## Methods\n\nWe pay by NetSuite electronic payment, ACH or wire; no checks.\n")
        evs [(e :profile-set :profile shop-profile)
             (e :source-added :source {:id "src-ap" :title "ap.md" :ref "src-ap.md"})
             (e :concept-accepted :concept (assoc (typed "pay-run" "Payment run" :process)
                                                  :source-id "src-ap" :evidence "Payment runs happen every Thursday."))
             (e :concept-accepted :concept (typed "manual" "Manual step" :process))]
        kg (f/kg evs)
        texts {"src-ap" doc}]
    (testing "read-source opens the passage the node was written from"
      (let [s (gt/read-source kg texts "pay-run" nil 120)]
        (is (str/starts-with? s "source «ap.md» (chars "))
        (is (str/includes? s "around the node's quote"))
        (is (str/includes? s "every Thursday"))))
    (testing "or around words the agent asks for (stems, ё as е)"
      (let [s (gt/read-source kg texts "pay-run" "methods ACH" 600)]
        (is (str/includes? s "around «methods ACH»"))
        (is (str/includes? s "no checks"))))
    (testing "a quote whose words are gone: the closest paragraph, and the agent is told the source changed"
      (let [changed (str/replace doc "Payment runs happen every Thursday." "Payment runs now happen on Tuesdays.")
            s (gt/read-source kg {"src-ap" (str (apply str (repeat 40 "Filler paragraph about something else.\n\n")) changed)} "pay-run" nil 200)]
        (is (str/includes? s "its exact words are no longer in the source: it CHANGED"))
        (is (str/includes? s "Tuesdays"))))
    (testing "a node with no source, a source with no text, an unknown node"
      (is (str/includes? (gt/read-source kg texts "manual" nil nil) "has no source"))
      (is (str/includes? (gt/read-source kg {} "pay-run" nil nil) "its text is not available"))
      (is (str/includes? (gt/read-source kg {} "pay-run" nil nil) "«Payment runs happen every Thursday.»"))
      (is (= "no node with id nope" (gt/read-source kg texts "nope" nil nil))))
    (testing "search-sources finds passages and names the nodes written from them"
      (let [s (gt/search-sources kg texts "Thursday approved")]
        (is (str/starts-with? s "«ap.md» @ "))
        (is (str/includes? s "Wednesday EOD"))
        (is (str/includes? s "nodes written from here: pay-run")))
      (is (str/includes? (gt/search-sources kg texts "wire") "NetSuite electronic payment"))
      (is (not (str/includes? (gt/search-sources kg texts "wire") "nodes written from here")) "no node came from that paragraph")
      (is (= "no source passage matches «zzzz»" (gt/search-sources kg texts "zzzz")))
      (is (= "no source texts are loaded on this server" (gt/search-sources kg {} "wire"))))))

;; The loretile codebase as a graph (kg/loretile/build.py): every event
;; passes schema AND guard in order, under its own `software` ontology.
#?(:cljs
   (deftest loretile-graph-is-sound
     (let [file "kg/loretile/loretile.edn"
           evs (reader/read-string (str "[" (.readFileSync (js/require "fs") file "utf8") "]"))
           kg (reduce (fn [kg e]
                        (is (schema/valid? e) (str file " schema: " (:ev/id e) " " (schema/explain e)))
                        (is (nil? (f/guard kg e)) (str file " guard: " (:ev/id e) " " (f/guard kg e)))
                        (f/apply-event kg e))
                      (f/kg []) evs)]
       (is (= "software" (:id (f/profile kg))))
       (is (> (count (:concepts kg)) 150))
       (testing "every module and gate is grounded in its file"
         (is (every? (fn [[id c]] (or (not (#{:module :gate} (:kind c)))
                                      (some #(and (= id (:from %)) (= :grounded-in (:type %))) (:edges kg))))
                     (:concepts kg)))))))

;; The four events nothing wrote until 2026-10-14 (the loretile graph's
;; check-cqs found them): their guards, and a split that keeps history.
(deftest the-four-events-have-guards
  (let [kg (f/kg sql-events)
        split (fn [& kvs] (apply e :concept-split :id "agg"
                                 :into [(concept "agg-basic" "COUNT/SUM") (concept "agg-more" "MIN/MAX")]
                                 :item-remap {} :object-remap {} kvs))]
    (testing "each needs its subject"
      (is (= :missing (:error (f/guard kg (e :concept-deprecated :id "nope")))))
      (is (nil? (f/guard kg (e :object-promoted :id "o-gb-1"))) "an active object set active again is a no-op")
      (is (nil? (f/guard (f/kg (conj sql-events (e :object-demoted :id "o-gb-1"))) (e :object-promoted :id "o-gb-1"))))
      (is (= :missing (:error (f/guard kg (e :question-answered :id "q-x" :answer "да")))))
      (let [kg2 (f/kg (conj sql-events (e :question-raised :id "q1" :concept-id "where" :question "?")))]
        (is (= :missing (:error (f/guard kg2 (e :question-answered :id "q1" :answer "  ")))) "a blank answer is no answer")
        (is (nil? (f/guard kg2 (e :question-answered :id "q1" :answer "да"))))))
    (testing "a split may not orphan, collide or shrink to one; a course target cannot be split"
      (is (= :in-course (:error (f/guard kg (split)))))
      (let [kg3 (f/kg (conj (vec (remove publishes? sql-events))))]
        (is (nil? (f/guard kg3 (split))) "agg has no items or objects: nothing to assign")
        ;; a split is ordinary ops now: the editor picks fresh ids; the rule that
        ;; stays is the material — every object and item of the old topic goes on
        (is (= :material-unassigned (:detail (f/guard kg3 (e :concept-split :id "group-by"
                                                         :into [(concept "g1" "A") (concept "g2" "B")]
                                                         :item-remap {"i-gb-1" "g1" "i-gb-2" "g2"}
                                                         :object-remap {"o-gb-1" "g1"})))))))
    (testing "a deprecated target is not ready to publish"
      (let [kg4 (f/kg (conj sql-events (e :concept-deprecated :id "group-by")))]
        (is (= :deprecated (f/concept-status kg4 "group-by")))
        (is (not (:ready? (first (filter #(= "group-by" (:concept %)) (f/course-readiness kg4 {:targets [["group-by" :apprentice]]}))))))))
    (testing "an attempt counts for its item's CURRENT topic: a split keeps the record"
      (let [kg5 (f/kg (conj (vec (remove publishes? sql-events))
                            (e :concept-split :id "group-by"
                               :into [(concept "group-basics" "GROUP BY: основы") (concept "having" "HAVING")]
                               :item-remap {"i-gb-1" "group-basics" "i-gb-2" "group-basics" "i-gb-3" "having"}
                               :object-remap {"o-gb-1" "group-basics"})))]
        (is (= "having" (f/attempt-concept kg5 {:item "i-gb-3" :concept "group-by"})))
        (is (= "group-by" (f/attempt-concept kg {:item "i-gb-3" :concept "group-by"})) "before the split")
        (is (= "x" (f/attempt-concept kg5 {:item "gone" :concept "x"})) "an unknown item keeps its logged topic")))))

(deftest the-graph-as-it-stood
  ;; two clocks over one log (2026-10-31): :ev/ts = when the change was MADE
  ;; (a merge file keeps its dates), :ev/recorded = when this log took it in
  (let [log [(e :concept-accepted :concept (concept "a" "A") :ev/ts 10)
             (e :concept-accepted :concept (concept "b" "B") :ev/ts 20)
             ;; made on day 15 elsewhere, merged here on day 30
             (e :concept-accepted :concept (concept "c" "C") :ev/ts 15 :ev/recorded 30)
             (e :concept-discarded :id "a" :ev/ts 25)]]
    (testing "a time no date holds (nanoseconds, a word) is no day: it blanked the page that listed it"
      (is (= ["2025-09-06" nil nil nil] (map gt/day [1757202520000 1757202520000000000 "soon" nil]))))
    (testing "nil = the whole log, HEAD"
      (is (= #{"b" "c"} (set (keys (:concepts (f/kg (f/events-as-of log nil))))))))
    (testing "as of day 20: c already existed by its own clock, a not yet removed"
      (is (= #{"a" "b" "c"} (set (keys (:concepts (f/kg (f/events-as-of log {:valid 20}))))))))
    (testing "as known by day 20: c had not arrived yet"
      (is (= #{"a" "b"} (set (keys (:concepts (f/kg (f/events-as-of log {:recorded 20}))))))))
    (testing "both bounds compose"
      (is (= #{"b"} (set (keys (:concepts (f/kg (f/events-as-of log {:valid 26 :recorded 26}))))))))
    (testing "a retroactive removal (dated before the topic it removes) is nonsense in, nonsense out — but invisible before it was KNOWN"
      (let [log [(e :concept-accepted :concept (concept "a" "A") :ev/ts 10)
                 (e :concept-discarded :id "a" :ev/ts 5 :ev/recorded 50)]]
        (is (= #{} (set (keys (:concepts (f/kg (f/events-as-of log {:valid 8})))))))
        (is (= #{"a"} (set (keys (:concepts (f/kg (f/events-as-of log {:recorded 20})))))))))))

(deftest signals-from-a-real-regulation
  ;; real-model run 2026-11-20 (wiki/Real-Model-Run-2026-11-20.md)
  (testing "a title counts as mentioned with other endings"
    (let [scale {:id "vesovaya" :title "Весовая"}
          weigh {:id "vzv" :title "Взвешивание" :definition "Взвешивание партии на весовой."}]
      (is (= "vzv" (:from (f/pair-signals weigh scale))))
      (is (nil? (f/pair-signals {:id "x" :title "Весовая"} {:id "y" :title "Сбор" :definition "Сбор урожая."})))))
  (testing "numbered list items are steps of one list"
    (let [text "# Регламент\n\n## Порядок\n1. Взвешивание на весовой.\n2. Отбор пробы и анализ.\n3. Решение технолога.\n"
          steps (f/numbered-steps text)
          at (fn [ev] (f/step-of steps text {:evidence ev}))]
      (is (= [1 2 3] (keep :n steps)))
      (is (= "Порядок" (:parent (at "Отбор пробы и анализ"))))
      (is (f/step-next? (at "Отбор пробы и анализ") (at "Взвешивание на весовой")))))
  (testing "two nodes quoted from one sentence: a weak signal, ranked after the strong ones"
    (let [text "Технолог переводит вино в ёмкость для выдержки: дубовую бочку на 225 литров. Погребщик доливает бочки."
          node (fn [id title ev] {:id id :title title :definition "" :evidence ev :sentence (f/sentence-of text {:evidence ev})})
          move (node "move" "Перевод в ёмкость" "переводит вино в ёмкость для выдержки")
          barrel (node "barrel" "Дубовая бочка 225 л" "дубовую бочку на 225 литров")
          topup (node "topup" "Долив" "Погребщик доливает бочки")
          strong (assoc topup :id "t2" :title "Долив бочек" :definition "Перевод в ёмкость закончен")]
      (is (= (:sentence move) (:sentence barrel)))
      (is (not= (:sentence move) (:sentence topup)))
      (is (:weak? (f/pair-signals move barrel)))
      (is (nil? (f/pair-signals barrel topup)))
      (let [cs (f/edge-candidates (f/kg [bind-learning]) [move barrel strong] 10)]
        (is (= #{"move" "t2"} (set [(:a (first cs)) (:b (first cs))])) "the strong pair first")
        (is (= #{"move" "barrel"} (set [(:a (second cs)) (:b (second cs))])) "then the weak one")))))

(deftest a-course-counts-only-its-own-changes
  ;; learning review 2026-11-20 B1: «Издать обновление (n)» counted every event after the cut
  (let [pub (e :course-published :course {:id "gb" :title "GROUP BY" :targets [["group-by" :apprentice]]})
        other (e :course-published :course {:id "j" :title "JOIN" :targets [["join" :apprentice]]})
        unrelated (e :version-created :entity :concept :id "join" :change :patch :payload {:definition "Другое."})
        material (e :version-created :entity :object :id "o-gb-1" :change :patch :payload {:text "Новый текст."})
        prereq (e :version-created :entity :concept :id "where" :change :material :payload {:definition "WHERE — фильтр."})
        count-at (fn [extra] (let [log (into (conj sql-events pub) extra)]
                               (f/course-changes (f/kg log) log (:ev/id pub) {:id "gb" :targets [["group-by" :apprentice]]})))]
    (is (= 0 (count-at [other unrelated])) "another course's publication and an edit elsewhere are not this course's changes")
    (is (= 1 (count-at [other material])) "its material changed")
    (is (= 2 (count-at [material prereq])) "and a prerequisite it deals counts too")))

(deftest one-change-is-checked-for-cycles-once
  ;; a change's new edges of an acyclic relation are checked together at its
  ;; end (fold/new-edge-on-cycle): one walk, not one per edge
  (let [n 3000
        topics (for [i (range n)] [:node-set (str "t" i) {:title (str "Тема " i) :kind :Concept :status :accepted}])
        k0 (f/kg [bind-learning])
        chain (for [i (range 1 n)] [:edge-set (str "t" i) :requires (str "t" (dec i)) {:status :accepted}])
        t0 #?(:clj (System/currentTimeMillis) :cljs (js/Date.now))
        ok (f/guard k0 (ch-ops (concat topics chain)))
        ms (- #?(:clj (System/currentTimeMillis) :cljs (js/Date.now)) t0)]
    (is (nil? ok) "a 3 000-topic prerequisite chain in one change is accepted")
    (is (< ms 15000) (str "and judged in linear time, not per edge (" ms " ms)"))
    (testing "a cycle among the change's own new edges is refused, naming one of them"
      (let [err (f/guard k0 (ch-ops (concat (take 4 topics)
                                                     [[:edge-set "t1" :requires "t0" {:status :accepted}]
                                                      [:edge-set "t2" :requires "t1" {:status :accepted}]
                                                      [:edge-set "t0" :requires "t2" {:status :accepted}]])))]
        (is (= :requires-cycle (:error err)))
        (is (contains? #{["t1" "t0" :requires] ["t2" "t1" :requires] ["t0" "t2" :requires]} (:detail err)))))
    (testing "a cycle closed onto edges already in the graph is refused too"
      (let [kg (f/kg [bind-learning (ch-ops (concat (take 3 topics) [[:edge-set "t1" :requires "t0" {:status :accepted}]
                                                       [:edge-set "t2" :requires "t1" {:status :accepted}]]))])
            err (f/guard kg (ch [:edge-set "t0" :requires "t2" {:status :accepted}]))]
        (is (= {:error :requires-cycle :detail ["t0" "t2" :requires]} err))))
    (testing "an edge set and removed again in the same change makes no cycle"
      (is (nil? (f/guard k0 (ch-ops (concat (take 2 topics)
                                                     [[:edge-set "t1" :requires "t0" {:status :accepted}]
                                                      [:edge-set "t0" :requires "t1" {:status :accepted}]
                                                      [:edge-remove "t0" :requires "t1"]]))))))))

(deftest search-settings-are-names
  (let [kg (f/kg [(ch [:graph-set {:title "Г"}])])]
    (is (nil? (f/guard kg (ch [:graph-set {:search-fields ["owner" "system"] :embed-fields ["about"]}]))))
    (is (nil? (f/guard kg (ch [:graph-set {:search-fields nil}]))) "nil clears them")
    (is (= :invalid-schema (:error (f/guard kg (ch [:graph-set {:search-fields "owner"}])))))
    (is (= :invalid-schema (:error (f/guard kg (ch [:graph-set {:embed-fields ["ok" ""]}])))))))

(deftest free-properties-live-apart-from-own-fields
  ;; 2026-12-01 (typed ontologies): a node's free properties sit under
  ;; :properties with string names, so they may be named like an own field
  (let [kg (f/kg (conj shop-events (ch [:node-set "invoice" {:properties {"version" 7 "status" "draft" "Display Name" "Счёт"}}])))
        n (get-in kg [:concepts "invoice"])]
    (is (= 7 (get-in n [:properties "version"])) "the record's version")
    (is (= 1 (:version n)) "Loretile's own, untouched by it")
    (is (= :accepted (:status n)) "and its own status")
    (testing "a property set, one removed by nil, the rest kept"
      (let [k2 (f/kg (conj shop-events
                           (ch [:node-set "invoice" {:properties {"a" 1 "b" 2}}])
                           (ch [:node-set "invoice" {:properties {"b" nil "c" 3}}])))]
        (is (= {"a" 1 "c" 3} (get-in k2 [:concepts "invoice" :properties])))))
    (testing "undo puts back each property it changed, and removes one it added"
      (let [log (conj shop-events (ch [:node-set "invoice" {:properties {"a" 1}}]))
            before (f/kg log)
            e (ch [:node-set "invoice" {:properties {"a" 2 "b" 3}}])
            after (f/kg (conj log e))
            back (f/kg (conj log e (ch-ops (f/undo-ops before e))))]
        (is (= {"a" 2 "b" 3} (get-in after [:concepts "invoice" :properties])))
        (is (= {"a" 1} (get-in back [:concepts "invoice" :properties])))))
    (testing "the guard refuses what is no properties map"
      (is (= :invalid-schema (:error (f/guard kg (ch [:node-set "invoice" {:properties ["x"]}])))))
      (is (= :invalid-schema (:error (f/guard kg (ch [:node-set "invoice" {:properties {:kw 1}}])))) "names are strings")
      (is (= :invalid-schema (:error (f/guard kg (ch [:edge-set "accountant" :performs "invoice" {:properties {"x" :kw}}])))) "values are JSON"))))

;; --- typed ontologies (wiki/Typed-Ontology.md, 2026-12-01) ----------------------

(def ^:private digest-7 "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08")

(def release-ontology
  [(ch [:graph-set {:ontology "ontology" :title "Releases"}]
       [:node-set "sha256" {:title "SHA-256" :kind :value-type :properties {"base" "text" "pattern" "^[a-f0-9]{64}$"}}]
       [:node-set "Digested" {:title "Digested" :kind :interface :properties {"fields" {"digest" {"value" "sha256"}}}}]
       [:node-set "Versioned" {:title "Versioned" :kind :interface :properties {"fields" {"version" {"value" "integer" "min" 1 "required" true}}}}]
       [:node-set "Scoped" {:title "Scoped" :kind :interface
                            :properties {"fields" {"environment" {"value" "text" "min" 1} "account" {"value" "text" "min" 1}}}}]
       [:node-set "Candidate" {:title "Candidate"
                               :properties {"identity" "digest"
                                            "fields" {"digest" {"required" true} "environment" {"required" true}
                                                      "manifest_ref" {"value" "text" "min" 1 "required" true}
                                                      "inventory_complete" {"value" "boolean" "required" true}}}}]
       [:node-set "Actor" {:title "Actor" :kind :interface}]
       [:node-set "Person" {:title "Person" :properties {"fields" {"name" {"value" "text" "required" true}}}}]
       [:node-set "Release" {:title "Release"}]
       [:edge-set "Versioned" :extends "Digested" {}]
       [:edge-set "Candidate" :implements "Versioned" {}]
       [:edge-set "Candidate" :implements "Scoped" {}]
       [:edge-set "Person" :implements "Actor" {}]
       [:edge-set "Actor" :approves "Release" {:label "approves"}])])

(defn- release-data
  "A data graph bound to the release ontology, with `events` after the copy."
  [& events]
  (let [okg (f/kg release-ontology)
        copy (f/ontology-copy-op okg "urn:test:releases" "v1")]
    (f/kg (into [(ch [:graph-set {:title "Поставка"}] copy)] events))))

(def ^:private candidate
  {:title "Candidate 7" :kind :Candidate
   :properties {"digest" digest-7 "version" 7 "environment" "DEV13" "manifest_ref" "manifests/7.json" "inventory_complete" true}})

(defn- misfit [kg & ops] (let [r (f/guard kg (ch-ops ops))] (when (= :property-misfit (:error r)) (nth (first (:detail r)) 2))))

(deftest a-typed-ontology-calculates-and-copies
  (let [okg (f/kg release-ontology)
        v (f/vocabulary okg)]
    (is (nil? (typing/problems v)) "the release model calculates")
    (is (= #{:Candidate :Person :Release} (set (map :id (:node-types v)))) "only types are types")
    (is (= #{:Digested :Versioned :Scoped :Actor} (set (map :id (:interfaces v)))))
    (is (= #{:approves} (set (map :id (remove #(= :grounded-in (:id %)) (:relations v))))) "implements and extends are no relations")
    (let [d (typing/describe v :Candidate)
          by (into {} (map (juxt :name identity)) (:fields d))]
      (is (= ["Digested" "Scoped" "Versioned"] (:interfaces d)))
      (is (= #{"digest" "version" "environment" "account" "manifest_ref" "inventory_complete"} (set (keys by))))
      (is (:required (by "digest")) "a narrowing makes Digested's digest required")
      (is (= "sha256" (:value (by "digest"))) "its value type kept")
      (is (= ["Digested" "Candidate"] (:origin (by "digest"))) "with where it came from")
      (is (not (:required (by "account")))))
    (is (some? (f/ontology-copy-op okg "urn:test:releases" "v1")) "a sound model is copied")))

(deftest a-node-is-checked-against-its-type
  (let [kg (release-data)]
    (is (nil? (f/guard kg (ch [:node-set "candidate-7" candidate]))) "a complete Candidate is stored")
    (is (= {"environment" ["missing required key"]}
           (misfit kg [:node-set "c" (update candidate :properties dissoc "environment")])))
    (is (= ["disallowed key"] (get (misfit kg [:node-set "c" (update candidate :properties assoc "digets" "x")]) "digets")))
    (is (contains? (misfit kg [:node-set "c" (assoc-in candidate [:properties "digest"] "abc")]) "digest") "a value outside its value type")
    (is (nil? (f/guard kg (ch [:node-set "c" (assoc-in candidate [:properties "version"] 7.0)]))) "7.0 is the integer 7")
    (let [kg2 (f/apply-event kg (ch [:node-set "c" (assoc-in candidate [:properties "account"] "acc")]))]
      (is (nil? (f/guard kg2 (ch [:node-set "c" {:properties {"account" nil}}]))) "null removes an optional field")
      (is (= {"environment" ["missing required key"]} (misfit kg2 [:node-set "c" {:properties {"environment" nil}}])) "but not a required one"))
    (testing "a type with no declarations stays open; a node of an interface is no node"
      (is (nil? (f/guard kg (ch [:node-set "r" {:title "R1" :kind :Release :properties {"anything" 1}}]))))
      (is (= :unknown-node-type (:error (f/guard kg (ch [:node-set "a" {:title "A" :kind :Actor}]))))))
    (testing "a relation whose end is an interface accepts the types implementing it"
      (let [kg2 (f/apply-event kg (ch [:node-set "p" {:title "Аня" :kind :Person :properties {"name" "Аня"}}]
                                   [:node-set "r" {:title "R1" :kind :Release}]))]
        (is (nil? (f/guard kg2 (ch [:edge-set "p" :approves "r" {}]))))
        (is (some? (f/guard kg2 (ch [:edge-set "r" :approves "r" {}]))) "and no other type")))
    (testing "a proposal's required fields wait for its acceptance"
      (let [lean (assoc (update candidate :properties dissoc "environment") :status :proposed :provenance :inferred-from-data)]
        (is (nil? (f/guard kg (ch [:node-set "q" lean]))))
        (is (contains? (misfit kg [:node-set "q" (assoc-in lean [:properties "digets"] 1)]) "digets") "unknown fields do not")
        (let [kg2 (f/apply-event kg (ch [:node-set "q" lean]))]
          (is (= {"environment" ["missing required key"]} (misfit kg2 [:node-set "q" {:status :accepted}]))))))
    (testing "every misfit of a change is named, not only the first"
      (is (= 2 (count (:detail (f/guard kg (ch [:node-set "x1" (update candidate :properties dissoc "environment")]
                                               [:node-set "x2" (update candidate :properties dissoc "environment")])))))))
    (testing "a competency question about an interface counts its types' nodes"
      (let [kg2 (f/apply-event kg (ch [:node-set "p" {:title "Аня" :kind :Person :properties {"name" "Аня"}}]))]
        (is (= 1 (:asked (f/cq-check kg2 {:pattern {:relation :approves :from-type :Actor}}))))))))

;; a misfit the node already held (written before the type declared its
;; fields, or under older rules) blocks only the edits that touch it (2026-12-03)
(deftest an-edit-is-refused-only-for-what-it-breaks
  (let [kg (release-data (ch [:node-set "c" (assoc-in candidate [:properties "provenance"] "web")]))
        kg (f/apply-event kg (ch [:node-set "lean" (-> candidate (update :properties dissoc "environment") (assoc-in [:properties "digest"] (apply str (repeat 64 "c"))))]))]
    (is (= ["disallowed key"] (get (typing/node-problem (:profile kg) (get-in kg [:concepts "c"]) false) "provenance"))
        "the stray property is there, folded without the guard")
    (is (nil? (f/guard kg (ch [:node-set "c" {:properties {"account" "acc"}}]))) "an unrelated field is stored")
    (is (nil? (f/guard kg (ch [:node-set "c" {:title "Seven"}]))) "so is the title")
    (is (nil? (f/guard kg (ch [:node-set "c" {:properties {"provenance" nil}}]))) "removing the stray property is stored")
    (is (= {"provenance" ["disallowed key"]} (misfit kg [:node-set "c" {:properties {"provenance" "manual"}}]))
        "writing the stray property again is refused")
    (is (contains? (misfit kg [:node-set "c" {:properties {"version" 0}}]) "version") "a new misfit is refused")
    (is (contains? (misfit kg [:node-set "c" {:properties {"other" 1}}]) "other") "and so is another undeclared one")
    (is (nil? (f/guard kg (ch [:node-set "lean" {:properties {"account" "acc"}}]))) "a missing required field does not block another")
    (is (= {"environment" ["missing required key"]} (misfit kg [:node-set "lean" {:properties {"environment" nil}}]))
        "but the field itself is judged when touched")
    (is (nil? (f/guard kg (ch [:node-set "lean" {:properties {"environment" "DEV"}}]))) "and filling it is stored")
    (testing "a node made, retyped or accepted is judged whole"
      (is (contains? (misfit kg [:node-set "c2" (-> candidate (assoc-in [:properties "provenance"] "web") (assoc-in [:properties "digest"] (apply str (repeat 64 "d"))))]) "provenance"))
      (let [kg2 (f/apply-event kg (ch [:node-set "r" {:title "R" :kind :Release :properties {"provenance" "web"}}]))]
        (is (contains? (misfit kg2 [:node-set "r" (-> candidate (select-keys [:kind]) (assoc :properties (assoc (:properties candidate) "digest" (apply str (repeat 64 "e")))))]) "provenance")))
      (let [kg2 (f/apply-event kg (ch [:node-set "q" (-> candidate (assoc-in [:properties "provenance"] "web") (assoc-in [:properties "digest"] (apply str (repeat 64 "f"))) (assoc :status :proposed))]))]
        (is (contains? (misfit kg2 [:node-set "q" {:status :accepted}]) "provenance"))))
    (testing "a migration stays strict"
      (is (= :property-misfit (:error (f/guard kg (ch (f/ontology-copy-op (f/kg release-ontology) "urn:test:releases" "v2")))))))))

;; a type's identity names ONE node (2026-12-02): every write keeps it unique
(deftest an-identity-names-one-node
  (let [digest-8 (apply str (repeat 64 "b"))
        kg (release-data (ch [:node-set "c7" candidate]))
        taken (fn [k & ops] (f/guard k (ch-ops ops)))]
    (is (nil? (taken kg [:node-set "c8" (assoc-in candidate [:properties "digest"] digest-8)])) "another value is stored")
    (is (= {:error :identity-taken :detail [["Candidate" "digest" digest-7 ["c7" "x"]]]} (taken kg [:node-set "x" candidate]))
        "the same value, another id: refused, naming the holder")
    (is (= {:error :identity-taken :detail [["Candidate" "digest" digest-8 ["a" "b"]]]}
           (taken kg [:node-set "a" (assoc-in candidate [:properties "digest"] digest-8)]
                  [:node-set "b" (assoc-in candidate [:properties "digest"] digest-8)]))
        "two new nodes of one change")
    (is (nil? (taken kg [:node-set "c7" {:title "Seven"}])) "the holder itself rewritten")
    (is (nil? (taken kg [:node-remove "c7"] [:node-set "x" candidate])) "a key freed and taken in one change")
    (is (nil? (taken kg [:node-set "c7" {:properties {"digest" digest-8}}] [:node-set "x" candidate])) "or handed over")
    (let [kg2 (f/apply-event kg (ch [:node-set "c8" (assoc-in candidate [:properties "digest"] digest-8)]))]
      (is (= {:error :identity-taken :detail [["Candidate" "digest" digest-7 ["c7" "c8"]]]}
             (taken kg2 [:node-set "c8" {:properties {"digest" digest-7}}])) "an identity field changed onto a taken value"))
    (let [kg2 (f/apply-event kg (ch [:node-set "r" {:title "R1" :kind :Release :properties {"digest" digest-7}}]))]
      (is (nil? (taken kg2 [:node-set "r" {:title "R one"}])) "another type's node may hold the value")
      (is (= :identity-taken (:error (taken kg2 [:node-set "r" (select-keys candidate [:kind :properties])]))) "but not retyped into the holder's type"))
    (testing "a proposal holds its key too: accepted, it is the same node"
      (let [prop (assoc candidate :status :proposed :provenance :inferred-from-data)]
        (is (= :identity-taken (:error (taken kg [:node-set "q" prop]))))
        (let [kg2 (release-data (ch [:node-set "q" (assoc-in prop [:properties "digest"] digest-8)]))]
          (is (= :identity-taken (:error (taken kg2 [:node-set "x" (assoc-in candidate [:properties "digest"] digest-8)]))))
          (is (nil? (taken kg2 [:node-set "q" {:status :accepted}])) "and its own acceptance is no duplicate"))))
    (is (= ["c7"] (vec (f/keyed (f/map-reader kg) :Candidate "digest" digest-7))) "the reader looks a key up")
    (testing "a migration to an identity the data already shares is refused, the sharers named"
      (let [loose (f/kg (conj release-ontology (ch [:node-set "Candidate" {:properties {"identity" nil}}])))
            okg (f/kg release-ontology)
            data (f/kg [(ch [:graph-set {:title "Поставка"}] (f/ontology-copy-op loose "urn:test:releases" "v1"))
                        (ch [:node-set "c1" candidate] [:node-set "c2" candidate])])]
        (is (= 2 (count (:concepts data))) "no identity yet: both stored")
        (is (= {:error :identity-taken :detail [["Candidate" "digest" digest-7 ["c1" "c2"]]]}
               (f/guard data (ch (f/ontology-copy-op okg "urn:test:releases" "v2")))))
        (is (nil? (f/guard (f/apply-event data (ch [:node-remove "c2"])) (ch (f/ontology-copy-op okg "urn:test:releases" "v2"))))
            "unique data migrates")))))

;; relation rules (2026-12-01): a relation's edges carry declared fields, and
;; link rules bound how many edges of it a node has — max refused, min a gap
(def ^:private shipping
  (conj release-ontology
        (ch [:edge-set "Candidate" :ships-in "Release" {:label "ships in"
                                                       :properties {"min" 1 "max" 1
                                                                    "fields" {"note" {"value" "text" "max" 40}
                                                                              "approved" {"value" "boolean" "required" true}}}}])))

(deftest links-follow-their-relation-rules
  (let [okg (f/kg shipping)
        v (f/vocabulary okg)
        rel (profile/relation v :ships-in)
        kg (f/kg [(ch [:graph-set {:title "Поставка"}] (f/ontology-copy-op okg "urn:test:releases" "v1"))
                  (ch [:node-set "c7" candidate] [:node-set "c8" (assoc-in candidate [:properties "digest"] (apply str (repeat 64 "b")))]
                      [:node-set "r1" {:title "R1" :kind :Release}] [:node-set "r2" {:title "R2" :kind :Release}])])
        ok {:properties {"approved" true}}]
    (testing "read out of the ontology graph: the edge's min, max and fields"
      (is (= [{:from :Candidate :to :Release :min 1 :max 1}] (:rules rel)))
      (is (= #{"note" "approved"} (set (keys (:fields rel)))))
      (is (nil? (typing/problems v)))
      (is (= "Candidate → Release: exactly 1" (typing/rule-text (first (:rules rel))))))
    (testing "an edge's properties are checked against its relation's fields"
      (is (nil? (f/guard kg (ch [:edge-set "c7" :ships-in "r1" ok]))))
      (is (= :edge-misfit (:error (f/guard kg (ch [:edge-set "c7" :ships-in "r1" {}])))) "a required field missing")
      (is (= :edge-misfit (:error (f/guard kg (ch [:edge-set "c7" :ships-in "r1" {:properties {"approved" true "notes" "x"}}])))) "an undeclared one")
      (is (= {"note" ["should be at most 40 characters"]}
             (nth (first (:detail (f/guard kg (ch [:edge-set "c7" :ships-in "r1" {:properties {"approved" true "note" (apply str (repeat 41 "x"))}}])))) 3)))
      (is (nil? (f/guard kg (ch [:node-set "p" {:title "Аня" :kind :Person :properties {"name" "Аня"}}]
                                [:edge-set "p" :approves "r1" {:properties {"any" 1}}]))) "a relation declaring no fields stays open"))
    (let [kg2 (f/apply-event kg (ch [:edge-set "c7" :ships-in "r1" ok]))]
      (testing "max: a second edge from the same node is refused, a move in one change is not"
        (is (= {:error :too-many-links :detail ["c7" "ships-in" "Release" 1 2]} (f/guard kg2 (ch [:edge-set "c7" :ships-in "r2" ok]))))
        (is (nil? (f/guard kg2 (ch [:edge-remove "c7" :ships-in "r1"] [:edge-set "c7" :ships-in "r2" ok]))))
        (is (nil? (f/guard kg2 (ch [:edge-set "c8" :ships-in "r1" ok]))) "counted per from-node"))
      (testing "min: a gap the fold computes, never a refusal"
        (is (= {"c8" [{:relation :ships-in :to :Release :min 1 :have 0}]} (f/link-gaps kg2)))
        (is (= {} (f/link-gaps (f/apply-event kg2 (ch [:edge-set "c8" :ships-in "r2" ok])))))))
    (testing "the model check judges the rules; the ontology graph refuses a malformed one"
      (let [bad (fn [props] (set (map :error (typing/problems (f/vocabulary (f/kg (conj release-ontology (ch [:edge-set "Candidate" :ships-in "Release" {:properties props}]))))))))]
        (is (= #{:bad-link-rule} (bad {"min" "1"})))
        (is (= #{:bad-link-rule} (bad {"min" 2 "max" 1})))
        (is (= #{:narrows-nothing} (bad {"fields" {"note" {"required" true}}})) "a relation's field names its value"))
      (is (= :bad-model (:error (f/guard okg (ch [:edge-set "Candidate" :ships-in "Release" {:properties {"max" -1}}]))))))
    (testing "a migration to rules the data breaks is refused"
      (let [loose (f/kg (conj release-ontology (ch [:edge-set "Candidate" :ships-in "Release" {:properties {"fields" {"approved" {"value" "boolean"}}}}])))
            k (f/kg [(ch [:graph-set {:title "Поставка"}] (f/ontology-copy-op loose "urn:test:releases" "v1"))
                     (ch [:node-set "c7" candidate] [:node-set "r1" {:title "R1" :kind :Release}] [:node-set "r2" {:title "R2" :kind :Release}]
                         [:edge-set "c7" :ships-in "r1" ok] [:edge-set "c7" :ships-in "r2" ok])])]
        (is (= :too-many-links (:error (f/guard k (ch (f/ontology-copy-op okg "urn:test:releases" "v2"))))))))))

;; link rules on ends apart (the walkthrough 2026-12-23: «uses 2/1» on a step
;; with one Channel and one Mapping): each rule counts its own end's links —
;; the fold's max and min, and what a form or popup offers
(deftest link-rules-on-ends-apart-count-apart
  (let [okg (f/kg [(ch [:graph-set {:ontology "ontology" :title "Steps"}]
                       [:node-set "Step" {:title "Step"}] [:node-set "Channel" {:title "Channel"}] [:node-set "Mapping" {:title "Mapping"}]
                       [:edge-set "Step" :uses "Channel" {:label "uses" :properties {"max" 1}}]
                       [:edge-set "Step" :uses "Mapping" {:label "uses" :properties {"min" 1 "max" 1}}])])
        v (f/vocabulary okg)
        ok {:status :accepted :provenance :authored}
        kg (f/kg [(ch [:graph-set {:title "P"}] (f/ontology-copy-op okg "urn:test:steps" "v1"))
                  (ch [:node-set "s" {:title "S" :kind :Step}] [:node-set "c" {:title "C" :kind :Channel}]
                      [:node-set "c2" {:title "C2" :kind :Channel}] [:node-set "m" {:title "M" :kind :Mapping}])])
        both (f/apply-event kg (ch [:edge-set "s" :uses "c" ok] [:edge-set "s" :uses "m" ok]))]
    (is (= [{:relation :uses :label "uses" :owns? false :to [:Channel :Mapping] :min 1 :max 2
             :rules [{:end :Channel :to [:Channel] :max 1} {:end :Mapping :to [:Mapping] :min 1 :max 1}]}]
           (typing/form-relations v :Step))
        "each rule its own end, the sums for the relation")
    (is (nil? (f/guard kg (ch [:edge-set "s" :uses "c" ok] [:edge-set "s" :uses "m" ok]))) "one Channel and one Mapping: within both rules")
    (is (= {} (f/link-gaps both)))
    (is (= :too-many-links (:error (f/guard both (ch [:edge-set "s" :uses "c2" ok])))) "a second Channel breaks its own rule")
    (is (= {"s" [{:relation :uses :to :Mapping :min 1 :have 0}]} (f/link-gaps (f/apply-event kg (ch [:edge-set "s" :uses "c" ok]))))
        "a Channel does not fill the Mapping's min")))

;; owned parts and references (2026-12-23): `owns` makes a relation a
;; composition; a form fills its parts and its link-ruled references, written
;; as ONE change (ops/accept-whole) the guard judges whole
(def ^:private catalog-ontology
  [(ch [:graph-set {:ontology "ontology" :title "Catalog"}]
       [:node-set "Party" {:title "Party" :kind :interface}]
       [:node-set "Team" {:title "Team"}]
       [:node-set "Service" {:title "Service"}]
       [:node-set "Endpoint" {:title "Endpoint" :properties {"fields" {"path" {"value" "text" "required" true}
                                                                     "token" {"value" "text" "personal" true}}}}]
       [:edge-set "Team" :implements "Party" {}]
       [:edge-set "Service" :has-endpoint "Endpoint" {:label "has endpoint" :properties {"owns" true "min" 1 "max" 2}}]
       [:edge-set "Service" :owned-by "Party" {:label "owned by" :properties {"max" 1}}]
       [:edge-set "Service" :calls "Service" {:label "calls"}])])

(deftest a-node-is-made-whole
  (let [okg (f/kg catalog-ontology)
        v (f/vocabulary okg)
        kg (f/kg [(ch [:graph-set {:title "Prod"}] (f/ontology-copy-op okg "urn:test:catalog" "v1"))
                  (ch [:node-set "t1" {:title "T1" :kind :Team}] [:node-set "t2" {:title "T2" :kind :Team}])])
        ep (fn [id path] {:relation :has-endpoint :node {:id id :kind :Endpoint :title id :properties {"path" path}}})
        whole (fn [& links] (ch-ops (:ops (ops/accept-whole {:id "s1" :kind :Service :title "S1" :links (vec links)}))))]
    (testing "read out of the ontology graph: owns, and what a form offers"
      (is (true? (:owns? (profile/relation v :has-endpoint))))
      (is (= [{:relation :has-endpoint :label "has endpoint" :owns? true :to [:Endpoint] :min 1 :max 2}
              {:relation :owned-by :label "owned by" :owns? false :to [:Team] :max 1}]
             (typing/form-relations v :Service))
          "calls has no rule: the map's link, not the form's; an interface end gives its types")
      (is (nil? (typing/problems v)))
      (is (= [true nil] (mapv #(get (typing/relation-json-schema v %) "x-owns") [:has-endpoint :owned-by]))
          "the schema a client validates with says which relation is a composition (Flow's Start reads it)"))
    (testing "ONE change: the node, its parts, the edges to them and its references"
      (let [e (whole (ep "e1" "/pay") {:relation :owned-by :to "t1"})]
        (is (= [[:node-set "s1" {:kind :Service :title "S1" :status :accepted}]
                [:node-set "e1" {:kind :Endpoint :title "e1" :properties {"path" "/pay"} :status :accepted}]
                [:edge-set "s1" :has-endpoint "e1" {:status :accepted :provenance :authored}]
                [:edge-set "s1" :owned-by "t1" {:status :accepted :provenance :authored}]]
               (:ops e)))
        (is (nil? (f/guard kg e)))
        (is (= {} (f/link-gaps (f/apply-event kg e))))))
    (testing "a part is checked like any node; max refused; min a gap"
      (is (= :property-misfit (:error (f/guard kg (whole (ep "e1" nil))))) "a part's required field")
      (is (= :too-many-links (:error (f/guard kg (whole (ep "e1" "/a") (ep "e2" "/b") (ep "e3" "/c"))))))
      (is (= :too-many-links (:error (f/guard kg (whole {:relation :owned-by :to "t1"} {:relation :owned-by :to "t2"})))))
      (is (= {"s1" [{:relation :has-endpoint :to :Endpoint :min 1 :have 0}]} (f/link-gaps (f/apply-event kg (whole))))))
    (testing "the model check reads owns"
      (let [bad (fn [props] (set (map :error (typing/problems (f/vocabulary (f/kg (conj catalog-ontology (ch [:edge-set "Service" :has-endpoint "Endpoint" {:properties props}]))))))))]
        (is (= #{:bad-owns} (bad {"owns" "yes"})))
        (is (= :bad-model (:error (f/guard okg (ch [:edge-set "Service" :has-endpoint "Endpoint" {:properties {"owns" 1}}])))))))))

(defn- prof
  "A profile from declarations as an ontology graph writes them."
  [{:keys [types ifaces vts]}]
  {:id "t" :title "t"
   :node-types (vec (for [[id m] types] (cond-> {:id id :label (name id)}
                                           (:fields m) (assoc :fields (typing/->fields (:fields m)))
                                           (:implements m) (assoc :implements (set (:implements m)))
                                           (:identity m) (assoc :identity (:identity m)))))
   :interfaces (vec (for [[id m] ifaces] (cond-> {:id id :label (name id)}
                                            (:fields m) (assoc :fields (typing/->fields (:fields m)))
                                            (:extends m) (assoc :extends (set (:extends m))))))
   :value-types (vec (for [[id m] vts] {:id id :label (name id) :decl (typing/->value-type m)}))
   :relations []})

(defn- kinds [p] (set (map :error (typing/problems p))))

(deftest the-model-check
  (let [versioned {:fields {"version" {"value" "integer" "min" 1 "required" true}}}]
    (testing "a diamond counts the shared interface once"
      (let [p (prof {:types {:T {:implements [:A :B]}}
                     :ifaces {:S {:fields {"x" {"value" "text"}}} :A {:extends [:S]} :B {:extends [:S] :fields {"x" {"required" true}}}}})]
        (is (nil? (typing/problems p)))
        (is (= [{:name "x" :value "text" :base "text" :required true :nullable false :origin ["S" "B"]}] (:fields (typing/describe p :T))))))
    (is (= #{:two-owners} (kinds (prof {:types {:T {:implements [:A :B]}}
                                        :ifaces {:A {:fields {"digest" {"value" "text"}}} :B {:fields {"digest" {"value" "text"}}}}})))
        "two interfaces of one type both introduce digest")
    (is (= #{:two-owners} (kinds (prof {:types {:T {:fields {"name" {"value" "text"}}} :U {:fields {"name" {"value" "text"}}}}})))
        "two types declare name without an interface owning it")
    (is (= #{:loosens-required} (kinds (prof {:types {:T {:implements [:S] :fields {"digest" {"required" false}}}}
                                              :ifaces {:S {:fields {"digest" {"value" "text" "required" true}}}}}))))
    (is (= #{:retypes} (kinds (prof {:types {:T {:implements [:V] :fields {"version" {"value" "text"}}}} :ifaces {:V versioned}}))))
    (is (= #{:enum-breaks-a-limit} (kinds (prof {:types {:T {:implements [:V] :fields {"version" {"enum" [0]}}}} :ifaces {:V versioned}}))))
    (is (= #{:extends-cycle} (kinds (prof {:types {} :ifaces {:A {:extends [:B]} :B {:extends [:A]}}}))))
    (is (= #{:implements-no-interface} (kinds (prof {:types {:T {:implements [:U]} :U {}}}))))
    (is (= #{:extends-no-interface} (kinds (prof {:types {:T {}} :ifaces {:A {:extends [:T]}}}))))
    (is (= #{:narrows-nothing} (kinds (prof {:types {:T {:fields {"x" {"required" true}}}}}))) "a narrowing of a field no interface passes on")
    (is (= #{:bad-pattern} (kinds (prof {:types {:T {:fields {"x" {"value" "text" "pattern" "^(a+)+$"}}}}}))) "a pattern with groups")
    (is (= #{:bad-identity} (kinds (prof {:types {:T {:identity "x" :fields {"x" {"value" "text"}}}}}))) "an identity that is not required")
    (is (= #{:unknown-value} (kinds (prof {:types {:T {:fields {"x" {"value" "sha512"}}}}}))))
    (is (= #{:value-type-cycle} (kinds (prof {:types {} :vts {:a {"base" "b"} :b {"base" "a"}}}))))
    (is (= #{:crossed-limits} (kinds (prof {:types {:T {:fields {"x" {"value" "integer" "min" 5 "max" 2}}}}}))) "min above max as written")
    (is (= #{:min-above-max} (kinds (prof {:types {:T {:implements [:V] :fields {"version" {"max" 0}}}} :ifaces {:V versioned}})))
        "min above max only once narrowed: kept while written, refused at a copy")))

(deftest a-types-free-properties-are-no-declarations
  (is (= ["Owner" "base" "min" "example" "description"]
         (remove #(typing/decl-name? nil %) ["Owner" "fields" "implements" "identity" "record" "copy" "wizard" "base" "min" "example" "description"]))
      "what an entry shows of its type (#25) is what nobody declared")
  (is (= ["Owner" "wizard"]
         (remove #(typing/decl-name? :value-type %) ["Owner" "base" "min" "pattern" "enum" "labels" "upload" "example" "description" "wizard"]))))

(deftest a-declaration-holds-of-itself
  (let [k #(kinds (prof {:types {:T {:fields {"x" %}}}}))
        draft #(set (map :error (typing/draft-problems (prof {:types {:T {:fields {"x" %}}}}))))]
    (testing "min above max — a text's length, a list's items, a number's value — refused while the ontology is written"
      (doseq [b ["text" "integer" "number" "list"]]
        (is (= #{:crossed-limits} (draft {"value" b "min" 90 "max" 50})) b))
      (is (= #{:crossed-limits} (set (map :error (typing/draft-problems (prof {:types {} :vts {:pct {"base" "number" "min" 90 "max" 50}}}))))) "a value type's own")
      (is (nil? (typing/problems (prof {:types {:T {:fields {"x" {"value" "number" "min" 50 "max" 50}}}}}))) "min = max holds"))
    (testing "an example fits its own declaration: kind, limits, pattern, allowed values"
      (is (= #{:example-misfit} (k {"value" "integer" "example" "ten"})))
      (is (= #{:example-misfit} (k {"value" "integer" "example" 2.5})))
      (is (= #{:example-misfit} (k {"value" "number" "min" 90 "max" 100 "example" 50})))
      (is (= #{:example-misfit} (k {"value" "text" "max" 3 "example" "abcd"})))
      (is (= #{:example-misfit} (k {"value" "text" "pattern" "^[a-z]+$" "example" "ABC"})))
      (is (= #{:example-misfit} (k {"value" "text" "enum" ["a" "b"] "example" "c"})))
      (is (= #{:example-misfit} (k {"value" "date-time" "example" "tomorrow"})))
      (is (= #{:example-misfit} (set (map :error (typing/draft-problems (prof {:types {} :vts {:slug {"base" "text" "pattern" "^[a-z-]+$" "example" "Not A Slug"}}}))))))
      (is (nil? (typing/problems (prof {:types {:T {:fields {"x" {"value" "number" "min" 90 "max" 100 "example" 99.9}
                                                             "y" {"value" "text" "pattern" "^[a-z]+$" "example" "abc"}
                                                             "z" {"value" "date-time" "example" "2026-12-04T10:00"}}}}})))
          "examples that fit"))
    (testing "a label names only a value its own enum has"
      (is (= #{:label-without-value} (draft {"value" "text" "enum" ["a"] "labels" {"a" "A" "b" "B"}}))))
    (testing "upload is a value type's: a field names such a value type, never declares it"
      (let [p (prof {:types {:T {:fields {"doc" {"value" "file"}}}} :vts {:file {"base" "text" "upload" true}}})]
        (is (nil? (typing/problems p)))
        (is (true? (:upload (first (:fields (typing/describe p :T)))))))
      (is (= #{:upload-on-field} (draft {"value" "text" "upload" true})))
      (is (= #{:bad-declaration} (set (map :error (typing/draft-problems (prof {:types {} :vts {:file {"base" "text" "upload" "yes"}}})))))))
    (testing "every one of them explained: the principle it breaks and the fix, in Russian, German and English"
      (doseq [kind [:crossed-limits :example-misfit :label-without-value]
              lang [:ru :de :en]]
        (is (seq (:fix (design/explain {:error kind :detail ["T.x"]} lang))) (str kind lang))
        (is (= :sound (:principle (design/explain {:error kind :detail ["T.x"]} lang)))))
      (doseq [lang [:ru :de :en]] (is (seq (:fix (design/explain {:error :upload-on-field :detail ["T.x"]} lang))))))))

(deftest an-ontology-graph-refuses-an-unsound-model-and-a-copy-is-migrated
  (let [okg (f/kg release-ontology)]
    (testing "draft and whole: the ontology graph keeps what may still become right; a copy takes only a whole model"
      (let [build (ch [:node-set "Build" {:title "Build" :properties {"fields" {"digest" {"value" "text"}}}}])]
        (is (nil? (f/guard okg build)) "a second owner of digest is kept while the ontology is written")
        (is (nil? (f/ontology-copy-op (f/apply-event okg build) "urn:test:releases" "v2")) "but no data graph takes that model")
        (is (re-find #"two-owners digest" (gt/check-model (f/apply-event okg build))) "and check-model says why"))
      (let [onto (f/kg [(ch [:graph-set {:ontology "ontology" :title "O"}] [:node-set "Release" {:title "Release"}])])]
        (is (nil? (f/guard onto (ch [:node-set "Candidate" {:title "Candidate" :properties {"fields" {"digest" {"required" true}}}}]
                                    [:node-set "Digested" {:title "Digested" :kind :interface}]
                                    [:edge-set "Candidate" :implements "Digested" {}])))
            "a type narrowing a field before its interface declares it: kept (written in any order)")
        (is (nil? (f/guard onto (ch [:node-set "Digested" {:title "Digested" :kind :interface :properties {"fields" {"digest" {"value" "sha256"}}}}])))
            "a field naming a value type not written yet: kept")
        (is (= :bad-model (:error (f/guard onto (ch [:node-set "T" {:title "T" :properties {"fields" {"x" {"value" "text" "pattern" "^(a+)+$"}}}}]))))
            "an unsafe pattern can never become right: refused at once")
        (is (= :bad-model (:error (f/guard onto (ch [:node-set "T" {:title "T" :properties {"fields" {"x" {"value" "text" "required" "yes"}}}}]))))
            "nor a malformed declaration")
      (testing "a problem already there refuses only what adds one (issue #13): a later edit elsewhere goes through"
        ;; a model problem left by an earlier write (folded without the guard, as a log from before can hold one)
        (let [stuck (f/kg [(ch [:graph-set {:ontology "ontology" :title "O"}] [:node-set "Release" {:title "Release"}]
                               [:node-set "T" {:title "T" :properties {"fields" {"x" {"value" "text" "required" "yes"}}}}])])]
          (is (seq (typing/draft-problems (f/vocabulary stuck))) "the ontology holds a malformed declaration")
          (is (nil? (f/guard stuck (ch [:node-set "Release" {:title "Release" :properties {"fields" {"version" {"value" "text" "required" true}}}}])))
              "an unrelated field made required: written, not refused for T's problem")
          (is (nil? (f/guard stuck (ch [:node-set "T" {:title "T" :properties {"fields" {"x" {"value" "text" "required" true}}}}])))
              "the edit that fixes it: written")
          (is (= :bad-model (:error (f/guard stuck (ch [:node-set "U" {:title "U" :properties {"fields" {"y" {"value" "text" "pattern" "^(a+)+$"}}}}]))))
              "a NEW problem is still refused, while the old one stands")))))
    (is (some? (f/guard okg (ch [:node-set "Release" {:properties {"fields" "digest: text"}}])))
        "fields given as text (as the app's property grid writes) are refused, not silently ignored")
    (testing "a new copy that adds an optional field passes; one that requires a missing field lists the nodes"
      (let [data (release-data (ch [:node-set "c1" candidate]))
            okg2 (f/kg (conj release-ontology (ch [:node-set "Candidate" {:properties {"fields" (assoc (get-in (f/kg release-ontology) [:concepts "Candidate" :properties "fields"])
                                                                                                 "notes" {"value" "text"})}}])))
            okg3 (f/kg (conj release-ontology (ch [:node-set "Candidate" {:properties {"fields" (assoc (get-in (f/kg release-ontology) [:concepts "Candidate" :properties "fields"])
                                                                                                 "account" {"required" true})}}])))]
        (is (nil? (f/guard data (ch (f/ontology-copy-op okg2 "urn:test:releases" "v2")))))
        (let [r (f/guard data (ch (f/ontology-copy-op okg3 "urn:test:releases" "v3")))]
          (is (= :property-misfit (:error r)))
          (is (= "c1" (ffirst (:detail r)))))))))

;; --- E12: a field whose value names a type or an interface (wiki/Flow.md § 2.4) ----

(defn- cases-ontology
  "Parties (Person, Org implement Party), a Case naming them by type-refs;
   `drop-org?`: the next version, without Org."
  [& [drop-org? party-ref]]
  [(apply ch (cond-> [[:graph-set {:ontology "ontology" :title "Cases"}]
                [:node-set "Party" {:title "Party" :kind :interface}]
                [:node-set "Person" {:title "Person"}]
                [:node-set "Case" {:title "Case"
                                   :properties {"fields" {"party_type" (merge {"value" "type-ref" "implements" "Party" "kinds" ["type"]} party-ref)
                                                          "about" {"value" "type-ref"}
                                                          "roles" {"value" "list" "items" {"value" "type-ref" "kinds" ["interface"]}}}}}]
                [:edge-set "Person" :implements "Party" {}]]
         (not drop-org?) (into [[:node-set "Org" {:title "Org"}] [:edge-set "Org" :implements "Party" {}]])))])

(deftest a-type-ref-names-a-type-of-the-ontology
  (let [okg (f/kg (cases-ontology))
        v (f/vocabulary okg)
        copy (f/ontology-copy-op okg "urn:test:cases" "v1")
        kg (f/kg [(ch [:graph-set {:title "Cases data"}] copy)])
        a-case (fn [props] [:node-set "c1" {:title "C1" :kind :Case :properties props}])
        rules (fn [props] (get (typing/node-problems (:profile kg) {:kind :Case :properties props} false) "party_type"))]
    (is (nil? (typing/problems v)) "the model calculates")
    (testing "the names it allows: implements (at any depth) and kinds"
      (let [by (into {} (map (juxt :name identity)) (:fields (typing/describe v :Case)))]
        (is (= ["Org" "Person"] (:type-refs (by "party_type"))))
        (is (= ["Case" "Org" "Party" "Person"] (:type-refs (by "about"))) "every type and interface when unstated")
        (is (= ["Party"] (:item-type-refs (by "roles"))) "a list's items alike")))
    (testing "the write check resolves the name against the copy"
      (is (nil? (f/guard kg (ch (a-case {"party_type" "Person" "about" "Party" "roles" ["Party"]})))))
      (is (contains? (misfit kg (a-case {"party_type" "Case"})) "party_type") "a type that does not implement Party")
      (is (contains? (misfit kg (a-case {"party_type" "Party"})) "party_type") "an interface where only types are named")
      (is (contains? (misfit kg (a-case {"about" "Nope"})) "about") "an unknown name")
      (is (contains? (misfit kg (a-case {"roles" ["Person"]})) "roles") "a list item of the wrong kind")
      (is (= [{:rule "type-ref" :value "Case" :limit ["Org" "Person"]}] (mapv #(dissoc % :message) (rules {"party_type" "Case"})))
          "its rule and what it allows, for the app's words")
      (is (= "kind" (:rule (first (rules {"party_type" 7})))) "a name is text"))
    (testing "JSON Schema and describe-ontology spell out the names"
      (is (= {"type" "string" "enum" ["Org" "Person"] "x-type-ref" {"implements" "Party" "kinds" ["type"]}}
             (get-in (typing/json-schema v :Case) ["properties" "party_type"])))
      (is (str/includes? (gt/typed-lines v) "party_type: type-ref, names a type implementing Party: one of \"Org\" | \"Person\"")))
    (testing "the query language compares it as text"
      (is (empty? (:problems (query/check "MATCH (c:Case) WHERE c.party_type = 'Person' RETURN c" (query/vocabulary v))))))
    (testing "a new copy without a type a node names is a misfit: never-break sync refuses it"
      (let [data (f/apply-event kg (ch (a-case {"party_type" "Org"})))
            r (f/guard data (ch (f/ontology-copy-op (f/kg (cases-ontology true)) "urn:test:cases" "v2")))]
        (is (= :property-misfit (:error r)))
        (is (= "c1" (ffirst (:detail r))))))
    (testing "the model check: implements names an interface"
      (is (= [{:error :type-ref-not-interface :detail ["Case.party_type" "Person"]}]
             (typing/problems (f/vocabulary (f/kg (cases-ontology false {"implements" "Person"})))))))))

;; --- E20: a PINNED data graph keeps its copy (wiki/Flow.md § 3) --------------------

(deftest a-pinned-graph-takes-a-copy-only-with-a-new-pin
  (let [okg (f/kg (cases-ontology))
        copy (f/ontology-copy-op okg "urn:test:cases" "v1")
        pin {:urn "urn:test:cases:1.0.0" :hash "h1"}
        kg (f/kg [(ch [:graph-set {:title "Cases data"}] copy)])
        pinned (f/apply-event kg (ch [:graph-set {:pinned-ontology pin}]))]
    (is (nil? (f/guard kg (ch [:graph-set {:pinned-ontology pin}]))) "a version of its own ontology")
    (is (= :invalid-schema (:error (f/guard kg (ch [:graph-set {:pinned-ontology {:urn "urn:test:other:1.0.0" :hash "h"}}])))) "another ontology's")
    (is (= :invalid-schema (:error (f/guard kg (ch [:graph-set {:pinned-ontology {:urn "urn:test:cases" :hash "h"}}])))) "an unversioned URN")
    (is (= pin (get-in pinned [:graph :pinned-ontology])))
    (is (= :pinned-ontology (:error (f/guard pinned (ch copy)))) "a new copy alone is refused")
    (is (nil? (f/guard pinned (ch (update copy 1 assoc :pinned-ontology (assoc pin :urn "urn:test:cases:1.1.0"))))) "with a new pin it is taken")))

(deftest a-pattern-reads-spaces-as-js-does
  ;; the same table in server/test/…/typed_update_test.clj: the JVM agrees
  (doseq [[pat v ok] [
     ["^[\\s\\S]+$" "a\u00a0b" true] ["^[\\s\\S]+$" "a b" true]
     ["^[^\\s]+$" "a\u00a0b" false] ["^[^\\s]+$" "a b" false] ["^[^\\s]+$" "ab" true]
     ["^[a\\S]+$" "a\u00a0b" false] ["^[a\\S]+$" "a b" false] ["^[a\\S]+$" "ab" true]
     ["^[^\\S]+$" "\u00a0" true] ["^[^\\S]+$" " " true] ["^[^\\S]+$" "ab" false]]]
    (is (= ok (boolean (re-find (typing/compile-pattern pat) v))) (pr-str pat v))))

(deftest typed-checks-are-bounded-and-declarations-checked
  (testing "a pattern that backtracks is refused; one that may runs on bounded text"
    (is (some? (typing/pattern-problem "^a*a*a*a*a*a*a*a*a*a*c$")) "many unbounded quantifiers")
    (is (some? (typing/pattern-problem "^a?a?a?a?a?a?a?aaaaaaa$")) "many optional ones")
    (is (some? (typing/pattern-problem "^a{0,1000}a{0,1000}a{0,1000}c$")) "wide ranges count as unbounded")
    (is (nil? (typing/pattern-problem "^[a-f0-9]{64}$")))
    (is (nil? (typing/pattern-problem "^[^@]+@[^@]+\\.[a-z]{2,6}$")))
    (let [p (prof {:types {:T {:fields {"x" {"value" "text" "pattern" "^a*a*c$"}}}}})
          t0 #?(:clj (System/currentTimeMillis) :cljs (js/Date.now))]
      (is (some? (typing/node-problem p {:kind :T :properties {"x" (apply str (repeat 4096 "a"))}} false)))
      (is (< (- #?(:clj (System/currentTimeMillis) :cljs (js/Date.now)) t0) 5000) "the worst a sound pattern does on the longest text it runs on")
      (is (contains? (typing/node-problem p {:kind :T :properties {"x" (str (apply str (repeat 5000 "a")) "c")}} false) "x")
          "text longer than a pattern runs on is refused")))
  (testing "a declaration's values have their types"
    (is (= #{:bad-declaration} (kinds (prof {:types {:T {:fields {"x" {"value" "integer" "min" "5" "max" 2}}}}}))) "min as text: refused, not thrown")
    (is (= #{:bad-declaration} (kinds (prof {:types {:T {:fields {"x" {"value" "text" "required" "no"}}}}}))) "required as text")
    (is (= #{:bad-declaration} (kinds (prof {:types {:T {:fields {"x" {"value" "text" "enum" []}}}}}))))
    (is (= #{:bad-declaration} (kinds (prof {:types {:T {:fields {"x" "text"}}}}))) "a declaration is an object"))
  (testing "date-time, distinct lists and nested records"
    (let [p (prof {:types {:T {:fields {"at" {"value" "date-time"}
                                        "tags" {"value" "list" "items" "text" "distinct" true "max" 3}
                                        "owner" {"value" "map" "fields" {"team" {"value" "text" "required" true}
                                                                          "size" {"value" "integer" "min" 1}}}}}}})
          ok? #(nil? (typing/node-problem p {:kind :T :properties %} false))]
      (is (ok? {"at" "2026-12-01T10:00:00Z" "tags" ["a" "b"] "owner" {"team" "core" "size" 3}}))
      (is (not (ok? {"at" "1 December"})))
      (is (not (ok? {"tags" ["a" "a"]})) "a repeated value in a distinct list")
      (is (not (ok? {"tags" ["a" "b" "c" "d"]})) "past max items")
      (is (not (ok? {"owner" {"size" 3}})) "a nested record's required field")
      (is (not (ok? {"owner" {"team" "core" "colour" "red"}})) "a nested record is closed too")
      (testing "each reason carries its rule and what it asks (the app's own words come from these)"
        (let [why (fn [props] (set (for [[_ xs] (typing/node-problems p {:kind :T :properties props} false) x xs] [(:rule x) (:limit x) (:path x)])))]
          (is (= #{["max" 3 nil]} (why {"tags" ["a" "b" "c" "d"]})))
          (is (= #{["kind" "date-time" nil]} (why {"at" "1 December"})))
          (is (= #{["kind" "list" nil]} (why {"tags" "a"})))
          (is (= #{["required" nil ["team"]]} (why {"owner" {"size" 3}})))
          (is (= #{["unknown-field" nil ["colour"]]} (why {"owner" {"team" "core" "colour" "red"}})))
          (is (= #{["min" 1 ["size"]]} (why {"owner" {"team" "core" "size" 0}}))))))))

(deftest enum-values-have-labels
  (let [env {"value" "text" "enum" ["dev" "stage" "prod"]
             "labels" {"dev" {"ru" "Разработка" "en" "Development"} "prod" "Production"}}]
    (testing "labels are accepted, kept by describe, and named in JSON Schema; the value stays raw"
      (let [p (prof {:types {:T {:fields {"env" env}}}})
            f (first (:fields (typing/describe p :T)))]
        (is (nil? (typing/problems p)))
        (is (= {"dev" {"ru" "Разработка" "en" "Development"} "prod" "Production"} (:labels f)))
        (is (= ["dev" "stage" "prod"] (get-in (typing/json-schema p :T) ["properties" "env" "enum"])))
        (is (= "Production" (get-in (typing/json-schema p :T) ["properties" "env" "x-enum-labels" "prod"])))
        (is (nil? (typing/node-problem p {:kind :T :properties {"env" "prod"}} false)))
        (is (some? (typing/node-problem p {:kind :T :properties {"env" "Production"}} false)) "a label is not a value")))
    (testing "a label for a value not in the enum, or not text, is refused"
      (is (= #{:label-without-value} (kinds (prof {:types {:T {:fields {"env" (assoc-in env ["labels" "qa"] "QA")}}}}))) "against its own enum: refused as written")
      (is (= #{:label-not-in-enum} (kinds (prof {:types {:T {:fields {"env" {"value" "text" "labels" {"dev" "Dev"}}}}}}))) "no enum, no labels")
      (is (= #{:bad-declaration} (kinds (prof {:types {:T {:fields {"env" (assoc env "labels" ["dev"])}}}}))))
      (is (= #{:bad-declaration} (kinds (prof {:types {:T {:fields {"env" (assoc env "labels" {"dev" 5})}}}}))))
      (is (= #{:label-without-value} (kinds (prof {:types {:T {:fields {"envs" {"value" "list" "items" {"value" "text" "enum" ["a"] "labels" {"b" "B"}}}}}}})))
          "an item's labels too"))
    (testing "a narrowing merges its labels over the inherited ones, and drops those of values it drops"
      (let [p (prof {:types {:T {:implements [:E] :fields {"env" {"enum" ["dev" "prod"] "labels" {"dev" {"de" "Entwicklung"}}}}}}
                     :ifaces {:E {:fields {"env" env}}}})
            f (first (:fields (typing/describe p :T)))]
        (is (nil? (typing/problems p)))
        (is (= {"dev" {"de" "Entwicklung"} "prod" "Production"} (:labels f)))
        (is (= ["dev" "prod"] (:enum f))))
      (is (= #{:label-without-value} (kinds (prof {:types {:T {:implements [:E] :fields {"env" {"enum" ["dev"] "labels" {"prod" "P"}}}}}
                                                :ifaces {:E {:fields {"env" env}}}})))
          "a narrowing's own label for a value it drops"))
    (testing "a list of enum values: describe names its items' values and labels"
      (let [p (prof {:types {:T {:fields {"envs" {"value" "list" "distinct" true "max" 2 "items" env}}}}})
            f (first (:fields (typing/describe p :T)))]
        (is (= ["dev" "stage" "prod"] (:item-enum f)))
        (is (= "Production" (get-in f [:item-labels "prod"])))
        (is (some? (typing/node-problem p {:kind :T :properties {"envs" ["dev" "stage" "prod"]}} false)) "past max items")))))

(deftest the-assistant-designs-by-the-principles
  (testing "one list, in both languages"
    (is (every? #(and (seq (:ru %)) (seq (:en %))) (concat design/ontology design/data)))
    (is (= (count design/ontology) (count (re-seq #"\n- " (str "\n" (design/lines design/ontology :en))))))
  (testing "the app's screens in German too: every principle and every model problem's fix"
    (is (every? #(seq (:de %)) design/ontology))
    (doseq [kind (keys @#'design/advice-by-kind)]
      (is (seq (:fix (design/explain {:error kind} :de))) kind)
      (is (not= (:fix (design/explain {:error kind} :de)) (:fix (design/explain {:error kind} :en))) kind))))
  (testing "check-model: a sound model calculates; a broken one names the principle it breaks and how to fix it"
    (is (re-find #"The ontology calculates" (gt/check-model (f/kg release-ontology))))
    (let [broken (f/kg (conj release-ontology (ch [:node-set "Build" {:title "Build" :properties {"fields" {"digest" {"value" "text"}}}}])))
          out (gt/check-model broken)]
      (is (re-find #"two-owners digest" out))
      (is (re-find #"\[principle: kernel\]" out))
      (is (re-find #"move the field into ONE interface" out)))
    (is (re-find #"declares no fields" (gt/check-model (f/kg shop-ontology))) "an untyped ontology says so")))

(deftest cycles-are-deterministic
  ;; the graph of the server's scenes_test `cycles-finds-exactly-the-looped-topics`:
  ;; the stdio server (here, cljs) answers what the server's SQL read answers, byte for byte
  (let [gen (fn [a b] {:from a :type :generalizes :to b})
        ids ["a1" "a2" "a3" "a4" "a5" "b1" "b2" "b3" "d1" "d2" "d3" "p1" "p2" "me" "lone"]
        kg {:concepts (zipmap (reverse ids) (repeat {}))
            :edges (into [(gen "a3" "a4") (gen "a1" "a2") (gen "a2" "a3") (gen "a4" "a5") (gen "a5" "a1") (gen "a2" "a4")
                          (gen "b2" "b3") (gen "b3" "b1") (gen "b1" "b2")
                          (gen "a1" "d1") (gen "d1" "d2") (gen "d1" "d3") (gen "d3" "d2") (gen "b1" "d3")
                          {:from "p1" :type :part-of :to "p2"} {:from "p2" :type :part-of :to "p1"} (gen "me" "me")
                          {:from "d2" :type :grounded-in :to "d1"} {:from "d1" :type :grounded-in :to "d2"}])}
        all {:cycles [["a1" "a2" "a3" "a4" "a5"] ["b1" "b2" "b3"] ["p1" "p2"] ["me"]] :count 4 :topics 11 :truncated? false :partial? false}]
    (is (= all (gt/kg-cycles kg nil 2000)) "grounded-in aside; biggest first, each from its smallest id along its links")
    (is (= all (gt/kg-cycles (update kg :edges reverse) nil 2000)) "the links in another order: the same answer")
    (is (= [["p1" "p2"]] (:cycles (gt/kg-cycles kg :part-of 2000))))
    (is (= {:cycles [["a1" "a2" "a3" "a4" "a5"] ["b1"]] :count 4 :topics 11 :truncated? true :partial? false} (gt/kg-cycles kg nil 6)))
    (testing "a long ring and a long chain: no recursion depth"
      (let [n 20000 id #(str "t" (+ 100000 %))
            ring {:concepts (zipmap (map id (range n)) (repeat {})) :edges (map (fn [i] {:from (id i) :type :requires :to (id (mod (inc i) n))}) (range n))}]
        (is (= [n (id 0) (id 1) (id (dec n))] (let [c (first (:cycles (gt/kg-cycles ring nil n)))] [(count c) (first c) (second c) (last c)])))
        (is (= 0 (:count (gt/kg-cycles (update ring :edges butlast) nil n))))))))

(deftest the-patch-schema-spells-out-domain-and-range
  (let [p {:id "urn:x:o" :title "Releases"
           :interfaces [{:id :Shippable :label "Shippable"}]
           :node-types [{:id :Candidate :label "Candidate" :identity "digest" :implements #{:Shippable}
                         :fields {"digest" {:value "text" :required true}}}
                        {:id :Release :label "Release" :identity "name" :fields {"name" {:value "text" :required true}}}
                        {:id :Team :label "Team"}]
           :relations [{:id :ships-in :label "ships in" :from #{:Shippable} :to #{:Release}}]}
        d (lp/json-schema p)
        then (some #(when (= "ships-in" (get-in % ["if" "properties" "relation" "const"])) (% "then")) (get-in d ["$defs" "edge" "allOf"]))]
    (is (= ["Candidate"] (get-in then ["properties" "from" "properties" "type" "enum"])) "an interface's end: the types implementing it")
    (is (= ["Release"] (get-in then ["properties" "to" "properties" "type" "enum"])))
    (is (= ["Candidate" "Release"] (get-in d ["$defs" "keyed-end" "properties" "type" "enum"])) "a keyed end: a type with an identity")
    (is (= (str "urn:loretile:schema:" (d "x-version")) (d "$id")))
    (is (= d (lp/json-schema p)) "one ontology, one document")
    (is (not= (d "x-version") (get (lp/json-schema (assoc-in p [:node-types 2 :identity] "x")) "x-version")) "the ontology changed: a new version")
    (testing "the version's hash is FNV-1a over UTF-16 code units — the same on the JVM and in JS"
      (is (= "bf9cf968" (#'lp/fnv32 "foobar" 2166136261)))
      (is (= "e0368010" (#'lp/fnv32 "Сборка é" 2166136261)))
      ;; the version is the same as the JVM's (schema_test: 10.0 there, 10 here)
      (is (= "251870d157e9eeeb" (#'lp/version-of {"min" 0.5 "max" 10}))))))

(deftest a-long-documents-digest-names-what-earlier-parts-proposed
  ;; the rolling digest (chat/intake-part!, chat/ontology-intake!): built from
  ;; what was gathered, capped, the most recent and the most linked kept
  (testing "one line per item — id, title, kind, a clipped meaning — then the links"
    (let [d (gt/digest [{:id "customer" :title "Клиент" :meaning "Тот, кто покупает." :kind :type}
                        {:id "order" :title "order" :meaning (apply str (repeat 300 "з"))}]
                       [{:from "customer" :rel :places :to "order" :label "оформляет"}
                        {:from "order" :rel "ships-to" :to "address"}     ; an end already in the graph
                        {:from "x" :rel "y" :to "z"}]                    ; nothing of this document's
                       6000)]
      (is (str/includes? d "- customer «Клиент» [type]: Тот, кто покупает."))
      (is (str/includes? d "- order: зззз") "a title like its id is not repeated")
      (is (< (count (second (str/split-lines d))) 140) "a meaning clipped to 120")
      (is (str/includes? d "- customer —places→ order («оформляет»)"))
      (is (str/includes? d "- order —ships-to→ address"))
      (is (not (str/includes? d "—y→")))
      (is (not (str/includes? d "ещё")))))
  (testing "nothing proposed yet: no digest"
    (is (nil? (gt/digest [] [{:from "a" :rel "r" :to "b"}] 6000))))
  (testing "over the cap: the most recent and the most linked stay, the rest counted"
    (let [items (for [i (range 200)] {:id (str "t-" i) :title (str "Тема " i) :meaning (str "Определение темы номер " i ", довольно длинное.")})
          links (for [i (range 1 200)] {:from (str "t-" i) :rel "requires" :to "t-0"})   ; t-0 the most linked
          d (gt/digest items links 6000)]
      (is (<= (count d) 6000))
      (is (str/includes? d "- t-199 «Тема 199»") "the most recent")
      (is (str/includes? d "- t-0 «Тема 0»") "the most linked")
      (is (not (str/includes? d "- t-50 «")) "an old, little linked one left out")
      (is (re-find #"…и ещё \d+$" d)))))

(deftest a-filter-is-a-condition-in-the-query-language
  (let [voc (query/vocabulary (f/profile (release-data)))
        w #(get-in (query/check-filter % voc) [:plan :where])
        probs #(mapv :msg (:problems (query/check-filter % voc)))]
    (testing "a condition on one node, n: its fields named bare, type a type's name"
      (is (= [:or [:and [:label "n" #{"Candidate"}] [:cmp ">=" [:prop "n" "version"] [:val 7]]] [:not [:in [:prop "n" "environment"] ["DEV13" "PROD"]]]]
             (w "type = Candidate AND version >= 7 or environment not in ('DEV13', \"PROD\")")))
      (is (= [:and [:cmp "=" [:prop "n" "inventory_complete"] [:val true]] [:not [:null [:prop "n" "account"]]]] (w "inventory_complete and account is not null")))
      (is (= [:like [:prop "n" "environment"] :pattern "D%"] (w "WHERE environment LIKE 'D%'")) "LIKE, and a leading WHERE")
      (is (= [:label "n" #{"Candidate"}] (w "type = 'candidate'")) "a type by any case, quoted or bare")
      (is (= [:not [:label "n" #{"Candidate" "Person"}]] (w "type not in (Candidate, Person)")))
      (is (= [:not [:label "n" #{"Release"}]] (w "type <> Release")))
      (is (= [:cmp "=" [:prop "n" "title"] [:val "say \"hi\""]] (w "title = \"say \\\"hi\\\"\"")) "an escaped quote")
      (is (= [:cmp "=" [:prop "n" "environment"] [:val "x"]] (w "n.environment = 'x'")) "n named, as in a query")
      (is (some? (w "EXISTS { (n)<-[:approves]-(:Person) }")) "EXISTS from n"))
    (testing "where the reading stopped"
      (doseq [bad ["" "version =" "version = 1 version = 2" "(version = 1" "version in 1" "title like x" "version is 1" "and" "title = \"x"]]
        (is (:pos (first (:problems (query/check-filter bad voc)))) bad)))
    (testing "every problem the ontology names"
      (is (= 1 (count (probs "type = Build"))))
      (is (= ["«environment» is text, not 3"] (probs "environment = 3")) "a text field takes text")
      (is (= 1 (count (probs "version = 'seven'"))))
      (is (= 2 (count (probs "inventory_complete > 1"))) "a yes/no has no order, and 1 is not yes or no")
      (is (= 1 (count (probs "version like '7%'"))) "LIKE reads text")
      (is (= ["reviewed is yes or no"] (probs "reviewed = 3")))
      (is (= ["type is compared with =, <> or IN"] (probs "type > Candidate")))
      (is (re-find #"^no field «alpha».*\(a value is quoted: \"alpha\"\)"
                   (:msg (first (:problems (query/check-filter "team = alpha" {:types {"Service" {:title "Service" :fields {"team" {:bases #{"text"}}} :open? false}} :interfaces {} :relations {}})))))
          "a bare word meant as a value (every type declared)")
      (is (empty? (probs "anything = 1")) "a type that declares nothing is open: a free field cannot be refused"))
    (testing "colouring: bare names are fields; what type is compared with, a type"
      (let [voc2 {:types {"Service" {:title "Service" :fields {"team" {:bases #{"text"}}} :open? false}} :interfaces {} :relations {}}]
        (doseq [x ["team = \"al" "type in (a, 'b') AND tean > 3" "`x y` like \"%\"" "!!" ""]]
          (is (= x (apply str (map second (query/spans x voc2 {:filter? true})))) x))
        (is (= [:builtin :op :label :kw :field :kw :kw :punct :str :punct :str :punct :kw :unknown :op :num]
               (remove #{:space} (map first (query/spans "type = Service and team not in ('a', 'b') AND tean > 3" voc2 {:filter? true})))))))))

(deftest every-view-is-a-query
  ;; wiki/Views.md § Every view is a query: each kind of step is a part of ONE text
  (let [voc (query/vocabulary (f/profile (release-data)))
        rcs [[{:step "all"} {:step "hide" :ids ["a" "b"]}]
             [{:step "show" :ids ["x" "y's"]} {:step "expand" :id "x" :relation "approves" :direction "out" :depth 2 :limit 50}]
             [{:step "select" :type "Candidate" :where {"environment" "DEV" "version" {:min 1 :max 3}} :limit 20}
              {:step "find" :query "build" :limit 10 :mode "verbatim"} {:step "galaxy" :hub "c1" :border false}]
             [{:step "path" :from "a" :to "b" :max-length 4 :relation "approves" :directed true}]
             [{:step "cycles" :relation "approves" :limit 30}]
             [{:step "filter" :where "environment = 'DEV' and not reviewed"} {:step "hide" :type "Person"}
              {:step "unreviewed"} {:step "conversations"}]
             [{:step "unreviewed" :type "Release" :limit 50 :from 100}]
             [{:step "window" :id "c1"} {:step "hide" :ids ["c2"] :type "Release"}]
             [{:step "query" :text "MATCH (r:Release)<-[:approves]-(p) RETURN r, p"} {:step "filter" :where "type = Release"}]]]
    (doseq [rc rcs]
      (let [text (query/view-text rc)
            {:keys [parts problems]} (query/check-view text voc)]
        (is (nil? problems) (str text " — " (pr-str problems)))
        (is (= (count parts) (inc (count (remove #(#{"all" "show" "window"} (:step %)) (rest rc))))) "one part a step (all, show and window begin anew)")
        (is (= text (query/view-text (query/steps-of text))) (str "read back to the same text: " text))))
    (testing "the steps read back as they were written"
      (is (= [{:step "all" :op nil} {:step "hide" :ids ["a" "b"] :op "except"}] (query/steps-of (query/view-text [{:step "all"} {:step "hide" :ids ["a" "b"]}]))))
      (is (= {:step "expand" :id "x" :relation "approves" :direction "out" :depth 2 :limit 50 :op nil}
             (first (query/steps-of (query/star-text "x" {:relation "approves" :direction "out" :depth 2 :limit 50})))))
      (is (= {:step "filter" :where "environment = 'DEV' and not reviewed" :op "intersect"}
             (second (query/steps-of (query/view-text [{:step "all"} {:step "filter" :where "environment = 'DEV' and not reviewed"}])))))
      (is (= "show" (:step (first (query/steps-of "MATCH (n) WHERE n.id IN ['a'] RETURN n")))))
      (is (= {:step "query" :text "MATCH (c:Candidate) RETURN c" :op "union"} (second (query/steps-of "MATCH (n) RETURN n ORDER BY n.title, n.id UNION MATCH (c:Candidate) RETURN c")))))
    (testing "how parts join; a table answers alone"
      (is (= ["union" "except" "intersect"] (keep :op (:parts (query/parse-view "MATCH (a) RETURN a union MATCH (b) RETURN b Except MATCH (c) RETURN c INTERSECT MATCH (d) RETURN d")))))
      (is (= ["a table (counts, fields) answers alone: it is joined to no other part by UNION, EXCEPT or INTERSECT"]
             (mapv :msg (:problems (query/check-view "MATCH (a) RETURN count(*) AS n UNION MATCH (b) RETURN b" voc)))))
      (is (= :union (keyword (:op (second (:parts (query/check-view "MATCH (a:Release) RETURN a UNION CALL path('a', 'b') YIELD n RETURN n" voc))))))))
    (testing "a query of one node reads a bare name as its field — a filter's way"
      (is (empty? (:problems (query/check "MATCH (n:Candidate) WHERE environment = 'DEV' RETURN n" voc))))
      (is (= ["«environment»: say whose field it is — v.environment"] (mapv :msg (:problems (query/check "MATCH (n:Candidate)-->(m) WHERE environment = 'DEV' RETURN n" voc))))))
    (testing "the new procedures are checked like the others"
      (is (empty? (:problems (query/check "CALL path('a', 'b', 4, 'approves', true) YIELD n RETURN n" voc))))
      (is (= "approves" (get-in (:plan (query/check "CALL path('a', 'b', 4, 'APPROVES') YIELD n RETURN n" voc)) [:calls 0 :args 3])) "a relation by id or title, any case")
      (is (seq (:problems (query/check "CALL path('a', 'b', 4, 'approve') YIELD n RETURN n" voc))))
      (is (empty? (:problems (query/check "CALL conversations() YIELD n RETURN n" voc))))
      (is (empty? (:problems (query/check "CALL window('c1') YIELD n RETURN n" voc)))))))

(deftest the-ontology-says-how-each-field-is-found
  ;; 2026-12-20: a field's `search` — words, meaning or none — with defaults by its kind
  (let [p (f/profile (release-data))]
    (is (= {:search ["account" "digest" "environment" "manifest_ref" "name"] :embed []} (typing/search-fields p))
        "by kind: the key and text by their words; a number, a yes/no not at all; meaning only when chosen")
    (let [onto (conj release-ontology (ch [:node-set "Person" {:title "Person" :properties {"fields" {"name" {"value" "text" "required" true "search" "meaning"}}}}]
                                          [:node-set "Candidate" {:properties {"identity" "digest"
                                                                               "fields" {"digest" {"required" true} "environment" {"required" true "search" "none"}
                                                                                         "manifest_ref" {"value" "text" "min" 1 "required" true}
                                                                                         "inventory_complete" {"value" "boolean" "required" true}}}}]))
          p2 (f/profile (f/kg [(ch [:graph-set {:title "Поставка"}] (f/ontology-copy-op (f/kg onto) "urn:test:releases" "v2"))]))]
      (is (= {:search ["account" "digest" "manifest_ref"] :embed ["name"]} (typing/search-fields p2))
          "declared: a name found by meaning (and its words), an environment not searched"))
    (is (= :bad-model (:error (f/guard (f/kg release-ontology) (ch [:node-set "T" {:title "T" :properties {"fields" {"x" {"value" "text" "search" "often"}}}}]))))
        "a search that is none of the three is refused as written")
    (is (= {:search ["owner"] :embed nil} (gs/search-config {:graph {:search-fields ["owner"]} :profile p}))
        "a graph's own settings override its ontology's")
    (is (= {:search ["account" "digest" "environment" "manifest_ref" "name"] :embed []} (gs/search-config {:graph {} :profile p}))
        "else the ontology decides")))

(deftest a-query-takes-the-names-a-person-sees
  ;; the novice walk 2026-12-20: the map says «Сервис» and «принадлежит» — a query may too
  (let [voc {:types {"Service" {:title "Сервис" :open? false
                                :fields {"tier" {:bases #{"text"} :enum #{"critical" "standard"} :labels {"critical" {"ru" "Критичный" "en" "Critical"}}}}}
                     "Team" {:title "Команда" :open? false :fields {}}}
             :interfaces {} :interface-titles {}
             :relations {"owned-by" {:label "принадлежит"}}}
        probs #(mapv :msg (:problems (query/check % voc)))
        fprobs #(mapv :msg (:problems (query/check-filter % voc)))]
    (is (= #{"Service"} (get-in (:plan (query/check "MATCH (s:Сервис) RETURN s" voc)) [:nodes "s" :types])) "a type by the title the map shows")
    (is (empty? (probs "MATCH (s:Service)-[:owned-by]->(t:Team) RETURN s, t")) "a hyphen inside a name, no backticks")
    (is (empty? (probs "MATCH (s:Сервис)-[:принадлежит]->(t:Команда) RETURN s, t")))
    (is (empty? (fprobs "type = Сервис AND tier = \"critical\"")))
    (is (= ["no field «teir» — fields here: tier" "did you mean «tier»?"] (fprobs "teir = \"critical\"")) "a filter never names «n»; a slip is named")
    (is (= ["no field «тип» — fields here: tier"] (fprobs "тип = \"x\"")) "the left of = is a field: no «a value is quoted» there")
    (is (= ["«tier» is one of critical, standard — not \"критичный\"" "did you mean «critical»?"] (fprobs "tier = \"критичный\"")) "a value's label leads to its code")
    (is (re-find #"a filter is a condition" (first (fprobs "сервисы и что они"))) "a sentence: what a filter looks like")
    (is (= ["it breaks off: finish it"] (fprobs "tier >")) "a text cut short says so — never quotes nothing")
    (is (= ["no type «Servise» in the ontology — it has: Service, Team" "did you mean «Service»?"] (probs "MATCH (s:Servise) RETURN s"))))
  (testing "examples in the ontology's own words all read and check"
    (let [p (f/profile (release-data)) voc (query/vocabulary p) ex (query/examples p)]
      (is (every? #(empty? (:problems (query/check % voc))) [(:query ex) (:gap ex)]) (pr-str ex))
      (is (empty? (:problems (query/check-filter (:filter ex) voc))) (:filter ex))
      (is (re-find #"NOT EXISTS" (:gap ex)) "a competency question's sample finds the nodes WITHOUT an answer"))))

(deftest a-query-reads-into-a-plan-checked-against-the-ontology
  (let [voc (query/vocabulary (f/profile (release-data)))
        plan #(:plan (query/check % voc))
        probs #(mapv :msg (:problems (query/check % voc)))]
    (is (= #{"Candidate" "Person" "Release"} (set (keys (:types voc)))))
    (is (= #{"Candidate"} (get-in voc [:interfaces "Versioned"])) "an interface stands for the types implementing it")
    (let [p (plan "MATCH (a:Actor)-[:approves]->(r:Release) WHERE a.name STARTS WITH 'А' RETURN a, r ORDER BY a.title DESC LIMIT 5")]
      (is (= #{"Person"} (get-in p [:nodes "a" :types])) "Actor → Person")
      (is (= [{:var nil :from "a" :to "r" :dir :out :types ["approves"] :min 1 :max 1 :props nil}] (:rels p)))
      (is (= [:like [:prop "a" "name"] :starts "А"] (:where p)))
      (is (= [[[:prop "a" "title"] :desc]] (:order p)))
      (is (= 5 (:limit p))))
    (testing "a link pointing back is turned round; a range; a path"
      (let [p (plan "MATCH p = (r:Release)<-[:approves*1..2]-(x) RETURN p")]
        (is (= {:from "x" :to "r" :dir :out :min 1 :max 2} (select-keys (first (:rels p)) [:from :to :dir :min :max])))
        (is (= {"p" [[:node "r"] [:rel 0] [:node "x"]]} (:paths p))))
      (is (= 3 (:max (first (:rels (plan "MATCH (a)-[*]-(b) RETURN a"))))) "* alone: 1..3")
      (is (= [:out :both] (map :dir (:rels (plan "MATCH (a)-->(b)--(c) RETURN a"))))))
    (testing "what the ontology does not answer — every problem"
      (is (= ["no type «Candidat» in the ontology — it has: Actor, Candidate, Digested, Person, Release, Scoped, Versioned" "did you mean «Candidate»?"
              "no relation «approve» in the ontology — it has: approves" "did you mean «approves»?" "«c» has no field «version»" "«z» is not in any MATCH"]
             (probs "MATCH (c:Candidat)-[:approve]->(r) WHERE c.version = 'seven' RETURN c, z")) "every problem, a slip with the name meant")
      (is (seq (probs "MATCH (c:Candidate) WHERE c.verson > 1 RETURN c")) "a typed type's unknown field")
      (is (= ["«environment» is text, not 3"] (probs "MATCH (c:Candidate) WHERE c.environment = 3 RETURN c")) "a text field takes text")
      (is (empty? (probs "MATCH (c:Candidate) WHERE c.environment CONTAINS 'DEV' RETURN c")))
      (is (empty? (probs "MATCH (r:Release) WHERE r.anything = 1 RETURN r")) "a type that declares nothing is open")
      (is (seq (probs "MATCH (a)-[*1..9]->(b) RETURN a")) (str "at most " query/max-hops " steps"))
      (is (seq (probs "MATCH (a), (b) RETURN a")) "patterns share a node")
      (is (seq (probs "MATCH (a) RETURN a LIMIT 999999"))))
    (testing "text that does not read says where"
      (is (= 9 (:pos (first (:problems (query/parse "MATCH (a RETURN a"))))))
      (is (:problems (query/parse "MATCH (a) DELETE a")) "no writes: not in the grammar"))
    (testing "CALL: the graph's algorithms yield nodes a query goes on from"
      (let [p (plan "CALL find('release') YIELD n WHERE n.title CONTAINS 'R' MATCH (n)<-[:approves]-(a) RETURN n, a")]
        (is (= [{:proc "find" :var "n" :args ["release"]}] (:calls p)))
        (is (= 0 (get-in p [:nodes "n" :call])))
        (is (= [:like [:prop "n" "title"] :contains "R"] (:where p)) "a WHERE right after YIELD"))
      (is (= [{:proc "cycles" :var "n" :args ["approves"]}] (:calls (plan "call CYCLES('approves') yield n return n"))) "any case")
      (is (seq (probs "CALL galaxy() YIELD n RETURN n")) "its arguments")
      (is (seq (probs "CALL nope('x') YIELD n RETURN n")))
      (is (seq (probs "CALL cycles('nothing') YIELD n RETURN n")) "a relation it names is the ontology's")
      (is (= :proc (first (second (remove #(= :space (first %)) (query/spans "CALL galaxy('x') YIELD n" voc)))))))
    (testing "inside EXISTS { … } a pattern is coloured as a pattern, not a {field: value} map"
      (is (= :label (some (fn [[k p]] (when (= p "Person") k)) (query/spans "MATCH (r) WHERE EXISTS { (r)<-[:approves]-(:Person) } RETURN r" voc))))
      (is (= :field (some (fn [[k p]] (when (= p "version") k)) (query/spans "MATCH (c {version: 7}) RETURN c" voc)))))
    (testing "the star system is a query, and reads back as one"
      (let [t (query/star-text "a b" {:relation "see-also" :direction "out" :depth 2 :limit 50})]
        (is (= "MATCH (c {id: 'a b'})-[:`see-also`*1..2]->(n) RETURN DISTINCT c, n ORDER BY n.id LIMIT 50" t))
        (is (= {:id "a b" :relation "see-also" :direction "out" :depth 2} (query/star-of t))))
      (is (= "it's" (:id (query/star-of (query/star-text "it's" {})))) "a quote in an id")
      (is (nil? (query/star-of "MATCH (c {id: 'x'})-[]-(n)-[]-(m) RETURN c")) "two links: not a star"))
    (testing "colouring cuts any text into pieces that join back"
      (doseq [x ["MATCH (a:Rel" "MATCH (a)-[:approves*1..]->(b {name: 'x" "" "`odd"]]
        (is (= x (apply str (map second (query/spans x voc)))) x))
      (is (= [:kw :punct :var :op :label :punct :op :punct :op :rel :punct :op :punct :var :punct]
             (remove #{:space} (map first (query/spans "MATCH (a:Candidate)-[:approves]->(b)" voc))))))))

(deftest a-views-results-are-acted-on-in-one-change
  (let [kg (release-data (ch [:node-set "p1" {:title "Аня" :kind :Person :properties {"name" "Аня"}}]
                             [:node-set "p2" {:title "Боря" :kind :Person :properties {"name" "Боря"}}]
                             [:node-set "r1" {:title "R1" :kind :Release}]))
        ;; the store stamps an event (id, actor, time) as it appends it: here `ch-ops` does
        ev #(ch-ops (:ops %))
        ok? #(nil? (f/guard kg (ev %)))]
    (testing "a field on every node: one change; a misfit refuses all of it"
      (let [e (ops/set-field ["p1" "p2"] "name" "X")]
        (is (= 2 (count (:ops e))))
        (is (ok? e))
        (is (= #{"X"} (set (map #(get-in (f/apply-event kg (ev e)) [:concepts % :properties "name"]) ["p1" "p2"])))))
      (is (not (ok? (ops/set-field ["p1" "p2"] "name" 7))) "a number where text is declared")
      (is (not (ok? (ops/set-field ["p1"] "name" nil))) "a required field cannot be taken off"))
    (testing "a type for every node, checked against its fields"
      (is (ok? (ops/retype ["r1"] :Release)))
      (is (not (ok? (ops/retype ["p1" "r1"] :Candidate))) "Candidate requires fields they lack"))
    (testing "each linked to one node, written by hand"
      (let [e (ops/link-each ["p1" "p2"] :approves "r1" :out)
            kg2 (f/apply-event kg (ev e))]
        (is (ok? e))
        (is (= #{["p1" :approves "r1"] ["p2" :approves "r1"]} (set (map (juxt :from :type :to) (filter #(= :approves (:type %)) (:edges kg2))))))
        (is (every? #(= :authored (:provenance %)) (filter #(= :approves (:type %)) (:edges kg2)))))
      (is (empty? (:ops (ops/link-each ["r1"] :approves "r1" :out))) "never to itself")
      (is (not (ok? (ops/link-each ["r1"] :approves "p1" :out))) "a Release approves nothing: refused"))))

(deftest a-query-reads-names-and-numbers-as-meant
  (let [voc {:types {"S" {:title "S" :fields {"note" {:bases #{"text"}} "notes" {:bases #{"text"}} "order" {:bases #{"integer"}}
                                              "tags" {:bases #{"list"}}} :open? false}}
             :interfaces {} :relations {"calls" {:label "c" :fields {}}}}
        w #(get-in (query/check-filter % voc) [:plan :where])
        probs #(mapv :msg (:problems (query/check % voc)))]
    (testing "a keyword ends where a name could not go on: «note» is a name, never NOT + «e»"
      (is (= [:cmp "=" [:prop "n" "note"] [:val "x"]] (w "note = 'x'")))
      (is (= [:like [:prop "n" "notes"] :contains "a"] (w "notes CONTAINS 'a'")))
      (is (empty? (probs "MATCH (notes:S) WHERE notes.note = 'a' RETURN notes")))
      (is (empty? (probs "MATCH (a:S) RETURN a ORDER BY a.order ASCENDING")) "ASC is no prefix of ASCENDING")
      (is (re-find #"«order» is a word of the language" (:msg (first (:problems (query/check-filter "order > 1" voc))))) "a reserved word as a field: told how")
      (is (= [:cmp ">" [:prop "n" "order"] [:val 1]] (w "`order` > 1")) "in backticks it is a name"))
    (testing "a number has at most 9 digits where it counts; never a crash"
      (is (= ["a number here has at most 9 digits"] (probs "MATCH (a) RETURN a LIMIT 99999999999999999999"))))
    (testing "a link has its fields, no title, id or type; no count, no order of a link or a path"
      (is (re-find #"a link has no title" (first (probs "MATCH (a)-[r:calls]->(b) WHERE r.title = 'x' RETURN a"))))
      (is (re-find #"count\(\*\) counts the rows" (first (probs "MATCH (a)-[r:calls]->(b) RETURN count(r)"))))
      (is (re-find #"has no order" (first (probs "MATCH p = (a)-[:calls]->(b) RETURN a ORDER BY p")))))
    (testing "a second CALL is joined by a pattern"
      (is (re-find #"second CALL" (first (probs "CALL find('a') YIELD x CALL find('b') YIELD y RETURN x, y"))))
      (is (empty? (probs "CALL find('a') YIELD x CALL find('b') YIELD y MATCH (x)-[:calls]->(y) RETURN x, y"))))
    (testing "a list is asked by IN, a value by ="
      (is (= [:has [:prop "n" "tags"] [:val "x"]] (w "'x' IN tags")))
      (is (re-find #"is a list" (first (probs "MATCH (s:S) WHERE s.tags = 'x' RETURN s"))))
      (is (re-find #"is not a list" (first (probs "MATCH (s:S) WHERE 'x' IN s.note RETURN s")))))
    (testing "an ontology's own field «type» wins over the built-in"
      (let [voc2 (assoc-in voc [:types "S" :fields "type"] {:bases #{"text"}})]
        (is (= [:cmp "=" [:prop "n" "type"] [:val "big"]] (get-in (query/check-filter "type = 'big'" voc2) [:plan :where])))
        (is (= [:label "n" #{"S"}] (get-in (query/check-filter "n:S" voc2) [:plan :where])) "a type test, then, is n:Type")
        (is (= [:label "n" #{"S"}] (w "type = S")) "without the field, type is the built-in")))
    (testing "a question's other words are saved without re-judging its query"
      (let [kg (release-data (ch [:node-set "q1" {:question "Q?" :query "MATCH (c:Candidate) RETURN c" :is :cq}]))]
        (is (nil? (f/guard kg (ch [:node-set "q1" {:question "Q, reworded?"}]))))
        (is (= :bad-query (:error (f/guard kg (ch [:node-set "q1" {:query "MATCH (c:Nope) RETURN c"}])))))))
    (testing "*1.. in a star query reaches as far as a range may"
      (is (= query/max-hops (:depth (query/star-of "MATCH (c {id: 'x'})-[*1..]-(n) RETURN c, n")))))))

(deftest a-time-is-an-instant-and-now-is-the-runs
  (let [voc {:types {"Step" {:title "Step" :fields {"started" {:bases #{"date-time"}} "name" {:bases #{"text"}}} :open? false}}
             :interfaces {} :relations {}}
        w #(get-in (query/check-filter % voc) [:plan :where])
        probs #(set (map :key (:problems (query/check-filter % voc))))
        day 86400000]
    (testing "now() ± a duration: the plan keeps now's offset, bound by the backend per run"
      (is (= [:cmp "<" [:prop "n" "started"] [:time :now (* -2 day)]] (w "started < now() - duration('P2D')")))
      (is (= [:cmp ">" [:prop "n" "started"] [:time :now (+ day (* 12 3600000))]] (w "started > NOW() + duration('P1DT12H')")))
      (is (= [:cmp "<" [:time :now 0] [:prop "n" "started"]] (w "now() < started")) "either side"))
    (testing "date(…) / datetime(…): a fixed instant, epoch ms UTC (no zone: UTC)"
      (is (= [:time nil 1796083200000] (nth (w "started >= date('2026-12-01')") 3)))
      (is (= [:time nil (+ 1796083200000 (* 7 day))] (nth (w "started >= date('2026-12-01') + duration('P1W')") 3)))
      (is (= [:time nil (+ 1796083200000 (* 8 3600000))] (nth (w "started >= datetime('2026-12-01T10:00:00+02:00')") 3)))
      (is (= [:time nil (+ 1796083200000 (* 10 3600000))] (nth (w "started >= datetime('2026-12-01T10:00')") 3)))
      (is (= 1709251199500 (query/instant-ms "2024-02-29T23:59:59.5Z")) "a leap day, a fraction")
      (is (= #{:bad-date} (probs "started > date('2026-02-30')")) "no rolling over into March")
      (is (= #{:bad-datetime} (probs "started > datetime('soon')"))))
    (testing "durations: weeks, days, hours, minutes, seconds — never months or years"
      (is (= [(* 7 day) 300000 1500] (map query/duration-ms ["P1W" "PT5M" "PT1.5S"])))
      (is (= #{:duration-months} (probs "started < now() - duration('P1M')")))
      (is (= #{:duration-months} (probs "started < now() - duration('P1Y')")))
      (is (= #{:bad-duration} (probs "started < now() - duration('PT')"))))
    (testing "a time is compared only with a date-time field"
      (is (= #{:not-date-time} (probs "name < now()")))
      (is (= #{:not-date-time} (probs "title < now()")) "a built-in is no date-time")
      (is (= #{:not-date-time} (set (map :key (:problems (query/check "MATCH (s:Step) WHERE s.name > date('2026-01-01') RETURN s" voc))))))
      (is (seq (:problems (query/check-filter "now() < now()" voc))) "two times: no field — it does not read"))
    (testing "the words are the language's only before «(»: a field may be called now or date"
      (let [voc2 (assoc-in voc [:types "Step" :fields "date"] {:bases #{"text"}})]
        (is (= [:cmp "=" [:prop "n" "date"] [:val "x"]] (get-in (query/check-filter "date = 'x'" voc2) [:plan :where]))))
      (is (= [[:kw "now"] [:punct "("] [:punct ")"] [:space " "] [:op "-"]] (take 5 (drop 4 (query/spans "started < now() - duration('P2D')" voc {:filter? true}))))))))


;; --- ontology includes, slice 1 (wiki/Ontology-Includes.md) -----------------------
;; The include itself (fold/include-ops, POST /api/graph/include) is slice 2: these
;; write its change by hand, under the flag only an include binds.

(def ^:private flow-g "urn:loretile:pack:flow")
(def ^:private flow-pin {:urn "urn:loretile:pack:flow:1.0.0" :prefix "flow"})
(def ^:private flow-mark {:included-from {:graph flow-g}})
(defn- marked [m] (merge m flow-mark))

(defn- lending-ns [ev] (assoc ev :ev/ns "urn:acme:lending" :ev/actor "a-anna"))

(def ^:private lending-base
  [(lending-ns (ch [:graph-set {:ontology "ontology" :title "Lending"}]
                   [:node-set "Loan" {:title "Loan"}]
                   [:node-set "Case" {:title "Case"}]))])

(def ^:private flow-include
  (lending-ns
   (ch [:graph-set {:includes [flow-pin]}]
       [:node-set "flow/Stateful" (marked {:title "Stateful" :kind :interface
                                           :properties {"fields" {"flow/state" {"value" "text" "enum" ["open" "closed"]}}}})]
       [:node-set "flow/Case" (marked {:title "Case"})]
       [:node-set "flow/Step" (marked {:title "Step"})]
       [:edge-set "flow/Case" :implements "flow/Stateful" flow-mark]
       [:edge-set "flow/Case" :flow/next "flow/Step" (marked {:label "next" :inverse "comes after"})]
       [:node-set "flow/cq-steps" (marked {:is :cq :question "Which steps does a case go through?"
                                           :pattern {:relation :flow/next :from-type :flow/Case}})])))

(defn- including [kg ev] (binding [f/*including* true] (f/guard kg ev)))
(defn- err [kg & ops] (:error (f/guard kg (lending-ns (ch-ops ops)))))

(deftest an-ontology-includes-another-read-only
  (let [base (f/kg lending-base)
        lending (f/kg (conj lending-base flow-include))]
    (testing "an include is written only under the flag an include binds"
      (is (nil? (including base flow-include)))
      (is (= :included-read-only (:error (f/guard base flow-include))) "unbound: refused at its pins"))
    (testing "the mark is the engine's own field, never a property"
      (is (= {:graph flow-g} (get-in lending [:concepts "flow/Case" :included-from])))
      (is (f/included? (first (filter #(= :flow/next (:type %)) (:edges lending)))))
      (is (f/included? (get-in lending [:cqs "flow/cq-steps"])))
      (is (= [flow-pin] (get-in lending [:graph :includes]))))
    (testing "A uses what it included: implements, narrows, links — ordinary edges and fields of its own"
      (is (nil? (err lending [:edge-set "Loan" :implements "flow/Stateful" {}]
                             [:node-set "Loan" {:properties {"fields" {"flow/state" {"required" true}}}}])))
      (is (nil? (err lending [:edge-set "Loan" :flow/next "flow/Step" {}])) "an included relation between A's own type and an included one")
      (is (nil? (err lending [:edge-set "flow/Case" :handles "Loan" {:label "handles"}])) "A's own relation from an included type"))
    (testing "read-only, op by op"
      (is (= :included-read-only (err lending [:node-set "flow/Case" {:title "Fall"}])) "node-set")
      (is (= :included-read-only (err lending [:node-set "Loan" flow-mark])) "the mark set by hand")
      (is (= :included-read-only (err lending [:node-remove "flow/Case"])) "node-remove")
      (is (= :included-read-only (err lending [:node-remove "flow/cq-steps"])) "an included question")
      (is (= :included-read-only (err lending [:edge-set "flow/Case" :flow/next "flow/Step" {:label "then"}])) "edge-set on an included edge")
      (is (= :included-read-only (err lending [:edge-remove "flow/Case" :implements "flow/Stateful"])) "edge-remove")
      (is (= :included-read-only (err lending [:edge-set "flow/Step" :implements "flow/Stateful" {}])) "an included type implements only what it brought")
      (is (= :included-read-only (err lending [:edge-set "Loan" :flow/next "flow/Step" {:label "goes to"}])) "an included relation's words are its own")
      (is (= :included-read-only (err lending [:edge-set "Loan" :flow/next "flow/Step" {:properties {"fields" {"why" {"value" "text"}}}}])) "and its fields")
      (is (= :included-read-only (err lending [:edge-set "flow/Case" :handles "Loan" {:properties {"max" 1}}])) "a link rule from a type not A's own")
      (is (= :included-read-only (err lending [:graph-set {:includes []}])) "the pins"))
    (testing "every path to a write meets the same guard: review marks, results actions, undo"
      (is (= :included-read-only (:error (f/guard lending (lending-ns (merge (ch) (ops/mark-reviewed ["flow/Case"])))))))
      (is (= :included-read-only (:error (f/guard lending (lending-ns (merge (ch) (ops/set-field ["flow/Case"] "color" "red")))))))
      (is (= :included-read-only (:error (f/guard lending (lending-ns (merge (ch) (ops/retype ["flow/Step"] :interface)))))))
      (let [undo (f/undo-ops base flow-include)]
        (is (seq undo))
        (is (= :included-read-only (:error (f/guard lending (lending-ns (ch-ops undo))))) "an include is never undone by an undo")))
    (testing "a pending proposal an include wrote is read-only too"
      (let [k (f/kg (conj lending-base flow-include
                          (lending-ns (ch [:node-set "flow/Draft" (marked {:title "Draft" :status :proposed :provenance :llm-drafted})]))))]
        (is (f/included? (get-in k [:proposals "flow/Draft"])))
        (is (= :included-read-only (err k [:node-set "flow/Draft" {:status :accepted}])))))
    (testing "an ontology's OWN names hold no «/»"
      (is (= :own-name-slash (err lending [:node-set "my/Thing" {:title "Thing"}])))
      (is (= :own-name-slash (err lending [:edge-set "Loan" :my/rel "Case" {}])) "nor its relations")
      (is (= :own-name-slash (err lending [:node-set "q/1" {:is :cq :question "Who?"}])) "nor its questions")
      (is (nil? (err lending [:node-set "Thing" {:title "Thing" :properties {"fields" {"note/x" {"value" "text"}}}}])) "field names are no own names")
      (is (nil? (f/guard (f/kg [(ch [:graph-set {:ontology "custom" :ontology-copy {:id "custom" :title "" :node-types [{:id :T :label "T"}] :relations []}}])])
                         (ch [:node-set "a/b" {:title "AB" :kind :T}])))
          "and a data graph names its nodes as it likes"))))

(deftest included-names-are-qualified
  (let [lending (f/kg (conj lending-base flow-include
                            (lending-ns (ch [:edge-set "Loan" :implements "flow/Stateful" {}]
                                            [:edge-set "Loan" :flow/next "flow/Step" {}]))))
        v (f/vocabulary lending)]
    (testing "the vocabulary keeps the prefix: prefix/name beside A's own bare names"
      (is (= #{:Loan :Case :flow/Case :flow/Step} (set (map :id (:node-types v)))))
      (is (= [:flow/Stateful] (mapv :id (:interfaces v))))
      (is (= {:label "next" :from #{:flow/Case :Loan} :to #{:flow/Step}} (select-keys (profile/relation v :flow/next) [:label :from :to])))
      (is (= "flow/next" (profile/label (assoc-in v [:relations 0 :label] nil) (:id (first (:relations v))))))
      (is (nil? (typing/problems v))))
    (testing "typing: an inherited prefixed field, its origin by its whole name"
      (let [d (typing/describe v :Loan)
            st (first (filter #(= "flow/state" (:name %)) (:fields d)))]
        (is (= ["flow/Stateful"] (:interfaces d)))
        (is (= ["flow/Stateful"] (:origin st)))
        (is (= ["open" "closed"] (:enum st)))))
    (let [copy (f/ontology-copy-op lending "urn:acme:lending" "v1")
          data (f/kg [(ch [:graph-set {:title "Loans"}]) (ch copy)])]
      (testing "a data graph's copy carries them; nodes and edges name them; the copy's questions lose the mark"
        (is (some? copy))
        (is (not (f/included? (first (:ontology-cqs (second copy))))))
        (is (nil? (f/guard data (ch [:node-set "c1" {:title "C1" :kind :flow/Case :properties {"flow/state" "open"}}]
                                    [:node-set "s1" {:title "S1" :kind :flow/Step}]
                                    [:edge-set "c1" :flow/next "s1" {}]))))
        (is (= :property-misfit (:error (f/guard data (ch [:node-set "c1" {:title "C1" :kind :flow/Case :properties {"flow/state" "lost"}}]))))))
      (testing "the row codec keeps them"
        (let [n {:kind :flow/Case :properties {"flow/state" "open"} :included-from {:graph flow-g}}]
          (is (= n (gs/<-json (gs/->json n))))))
      (testing "the query language: a label, a relation and a field with one «/»"
        (let [voc (query/vocabulary (:profile data))
              r (query/check "MATCH (c:flow/Case)-[:flow/next]->(s) WHERE c.flow/state = 'open' RETURN c" voc)]
          (is (empty? (:problems r)) (pr-str (:problems r)))
          (is (= ["flow/next"] (vec (query/relations-used (:plan r)))))
          (is (seq (:problems (query/check "MATCH (c:flow/Nope) RETURN c" voc))) "an unknown one is still unknown")
          (is (some #{[:label "flow/Case"]} (query/spans "MATCH (c:flow/Case) RETURN c" voc)))
          (is (some #{[:rel "flow/next"]} (query/spans "MATCH (c)-[:flow/next]->(s) RETURN c" voc)))))
      (testing "the patch's JSON: type \"flow/Case\", a property \"flow/state\""
        (let [r (f/map-reader data)
              ops (lp/->ops {:nodes [{:id "c2" :type "flow/Case" :title "C2" :properties {:flow/state "closed"}}]
                             :edges [{:from "c2" :relation "flow/next" :to "s1"}]}
                            (lp/reader-ctx r))]
          (is (= [:node-set "c2" {:status :accepted :kind :flow/Case :title "C2" :properties {"flow/state" "closed"}}] (first ops)))
          (is (= :flow/next (nth (second ops) 2)))))
      (testing "the read tools name them whole"
        (is (str/includes? (gt/describe-ontology data) "flow/Case"))
        (is (str/includes? (gt/describe-ontology data) "flow/next"))))))

(deftest an-include-is-checked-whole
  (let [base (f/kg lending-base)
        lending (f/kg (conj lending-base flow-include))
        pins (fn [& xs] [:graph-set {:includes (vec xs)}])
        incl (fn [kg & ops] (:error (including kg (lending-ns (ch-ops ops)))))
        incl* (fn [kg & ops] (including kg (lending-ns (ch-ops ops))))]
    (testing "the pins' shape"
      (is (= :invalid-schema (incl base (pins {:urn "urn:loretile:pack:flow" :prefix "flow"}))) "a pin names a published version")
      (is (= :invalid-schema (incl base (pins {:urn "urn:loretile:pack:flow:1.0.0" :prefix "fl/ow"}))))
      (is (= :invalid-schema (incl (f/kg [(ch [:graph-set {:title "data"}])]) (pins flow-pin))) "only an ontology includes"))
    (testing "NAMES: one prefix names one URN; a marked declaration under its graph's prefix"
      (is (= :include-prefix-taken (incl base (pins flow-pin {:urn "urn:other:flow:1.0.0" :prefix "flow"}))))
      (is (= :include-prefix-taken (incl base (pins {:urn "urn:xx:b:1.0.0" :prefix "b" :brings [{:urn "urn:other:flow:2.0.0" :prefix "b"}]}))))
      (is (= :include-bad-name (incl base (pins flow-pin) [:node-set "Step" (marked {:title "Step"})])) "an included name has its prefix")
      (is (= :include-bad-name (incl base (pins flow-pin {:urn "urn:xx:b:1.0.0" :prefix "b"}) [:node-set "b/Step" (marked {:title "Step"})]))
          "the prefix of the graph that declares it")
      (is (= :include-edge-taken (incl (f/apply-event lending (lending-ns (ch [:edge-set "flow/Case" :flow/handles "flow/Step" {}])))
                                       (pins flow-pin) [:edge-set "flow/Case" :flow/handles "flow/Step" flow-mark]))
          "an included edge never lands on one of A's own"))
    (testing "DIAMONDS and CYCLES"
      (is (= :include-diamond (incl base (pins {:urn "urn:xx:b:1.0.0" :prefix "b" :brings [{:urn "urn:xx:c:1.0.0" :prefix "c"}]}
                                               {:urn "urn:xx:c:2.0.0" :prefix "c"}))))
      (is (nil? (incl base (pins {:urn "urn:xx:b:1.0.0" :prefix "b" :brings [{:urn "urn:xx:c:2.0.0" :prefix "c"}]}
                                 {:urn "urn:xx:c:2.0.0" :prefix "c"})))
          "one version of each, both roots moved together")
      (is (= :include-cycle (incl base (pins {:urn "urn:xx:b:1.0.0" :prefix "b" :brings [{:urn "urn:acme:lending:1.0.0" :prefix "l"}]}))))
      (is (= :include-cycle (incl base (pins {:urn "urn:acme:lending:2.0.0" :prefix "l"}))) "directly"))
    (testing "IN USE, read before the change: A's own edges, relations and questions"
      (let [using (f/apply-event lending (lending-ns (ch [:edge-set "Loan" :implements "flow/Stateful" {}])))
            r (incl* using (pins flow-pin) [:node-remove "flow/Stateful"])]
        (is (= :include-in-use (:error r)))
        (is (= {:edges [["Loan" "flow/Stateful" :implements]]} (:detail r)) "the edge the removal would have taken along"))
      (let [using (f/apply-event lending (lending-ns (ch [:edge-set "Loan" :flow/next "flow/Step" {}])))]
        (is (= {:edges [["Loan" "flow/Step" :flow/next]]}
               (:detail (incl* using (pins flow-pin) [:edge-remove "flow/Case" :flow/next "flow/Step"])))
            "a relation gone that A's own edge still is"))
      (let [asking (f/apply-event lending (lending-ns (ch [:node-set "cq-loans" {:is :cq :question "Which steps does a loan take?"
                                                                                  :pattern {:relation :flow/next}}]
                                                          [:node-set "cq-cases" {:is :cq :question "Which cases are there?"
                                                                                 :query "MATCH (c:flow/Case) RETURN c"}])))]
        (is (= {:questions ["cq-loans"]} (:detail (incl* asking (pins flow-pin) [:edge-remove "flow/Case" :flow/next "flow/Step"]))))
        (is (= {:questions ["cq-cases" "cq-loans"]} (:detail (incl* asking (pins flow-pin) [:node-remove "flow/Case"]))) "by pattern and by query"))
      (is (nil? (incl lending (pins flow-pin) [:node-remove "flow/Stateful"])) "nothing of A's uses it: removed"))
    (testing "the model: a draft after it, and only NEW problems — staged"
      (is (= :bad-profile (incl (f/apply-event lending (lending-ns (ch [:edge-set "Loan" :follows "Case" {:ordering? true}])))
                                (pins flow-pin) [:edge-set "flow/Step" :flow/after "flow/Case" (marked {:ordering? true})]))
          "two ordering relations: no vocabulary")
      (let [two-owners (f/kg (conj lending-base flow-include
                                   (lending-ns (ch [:node-set "Loan" {:properties {"fields" {"x" {"value" "text"}}}}]
                                                   [:node-set "Case" {:properties {"fields" {"x" {"value" "text"}}}}]))))]
        (is (= [:model] (take 1 (typing/staged-problems (f/vocabulary two-owners)))))
        (is (= :include-model-first (incl two-owners (pins flow-pin))) "an earlier stage failing before: fix the model first"))
      (let [bad-id (f/kg (conj lending-base flow-include (lending-ns (ch [:node-set "Loan" {:properties {"identity" "nope"}}]))))]
        (is (= [:effect] (take 1 (typing/staged-problems (f/vocabulary bad-id)))))
        (is (nil? (incl bad-id (pins flow-pin))) "the last stage's problems left as they were: no new one")
        (is (= :bad-model (incl bad-id (pins flow-pin) [:node-set "flow/Step" (marked {:properties {"identity" "nada"}})]))
            "a new one refuses it")))))

(deftest an-imported-including-ontology-is-a-fork
  (let [[evs forked?] (f/fork-includes (into lending-base [flow-include (lending-ns (ch [:edge-set "Loan" :implements "flow/Stateful" {}]))]))
        r (f/replay f/empty-kg evs)
        k (:kg r)]
    (is forked?)
    (is (nil? (:error r)) (pr-str (:error r)))
    (is (some? k) "replayed through the guard, unbound")
    (is (= {"flow" flow-g} (get-in k [:graph :forked])))
    (is (nil? (get-in k [:graph :includes])))
    (is (not-any? f/included? (vals (:concepts k))) "its declarations its own")
    (is (nil? (f/guard k (ch [:node-set "flow/Case" {:title "Fall"}]))) "and editable")
    (is (= :own-name-slash (:error (f/guard k (ch [:node-set "other/X" {:title "X"}])))) "a prefix it never forked stays refused")
    (is (= :include-prefix-taken (:error (including k (lending-ns (ch [:graph-set {:includes [flow-pin]}])))))
        "its forked prefix names its own declarations: no include takes it")
    (is (= [lending-base false] (f/fork-includes lending-base)) "a log with no include is left alone")))

(deftest a-versioned-urn-names-a-version-never-a-graph
  (is (schema/versioned-urn? "urn:loretile:pack:flow:1.3.0"))
  (is (not (schema/graph-id? "urn:loretile:pack:flow:1.3.0")) "no graph's own URN ends in a version")
  (is (schema/graph-id? "urn:loretile:pack:flow"))
  (is (schema/graph-id? "urn:acme:v1.3") "a part that is no x.y.z is a name")
  (is (= "urn:loretile:pack:flow" (schema/urn-base "urn:loretile:pack:flow:1.3.0")))
  (is (= "1.3.0" (schema/urn-version "urn:loretile:pack:flow:1.3.0")))
  (is (= "urn:acme:x" (schema/urn-base "urn:acme:x"))))

;; --- ontology includes, slice 2: the include's change (fold/include-ops) ---------
;; Snapshots as loretile.server.versions stores them: canonical, string keys.

(def ^:private gb "urn:xx:b")
(def ^:private gc "urn:xx:c")

(defn- c-snap [v]
  {"nodes" (cond-> [{"id" "Named" "kind" "interface" "title" "Named" "definition" ""
                     "properties" {"fields" {"name" {"value" "text"}}}}]
             (= v 2) (conj {"id" "Tag" "title" "Tag" "definition" ""}))
   "edges" (cond-> [] (= v 2) (conj {"from" "Tag" "type" "implements" "to" "Named"}))
   "cqs" []})

(defn- b-snap
  "B including C at version `cv` (B's own prefix for it: «core»)."
  [cv & [{:keys [note?]}]]
  (let [cm {"included-from" {"graph" gc}}]
    {"nodes" (concat [{"id" "Case" "title" "Case" "definition" "" "properties" (cond-> {"fields" {"state" {"value" "text" "enum" ["open" "closed"]}}}
                                                                                   note? (assoc "note" "a property"))}
                      {"id" "Step" "title" "Step" "definition" ""}]
                     (map #(merge (update % "id" (fn [x] (str "core/" x))) cm) (get (c-snap cv) "nodes")))
     "edges" (concat [{"from" "Case" "type" "implements" "to" "core/Named"}
                      {"from" "Case" "type" "next" "to" "Step" "label" "next"}]
                     (map #(merge (-> % (update "from" (fn [x] (str "core/" x))) (update "to" (fn [x] (str "core/" x)))) cm) (get (c-snap cv) "edges")))
     "cqs" [{"id" "cq-steps" "question" "Which steps does a case take?" "pattern" {"relation" "next" "from-type" "Case"}
             "query" "MATCH (c:Case)-[:next]->(s) WHERE c.state = 'open' RETURN s"}]
     "includes" [{"urn" (str gc ":" cv ".0.0") "prefix" "core" "hash" (str "hc" cv)}]
     "renames" {"follows" "next"}
     "prefix" "flow"
     "title" "B"}))

(defn- b-add [v cv & [o]] {:urn (str gb ":" v ".0.0") :hash (str "hb" v) :snapshot (b-snap cv o)})
(defn- c-add [cv] {:urn (str gc ":" cv ".0.0") :hash (str "hc" cv) :snapshot (c-snap cv)})

(def ^:private a-base
  (f/kg [(assoc (ch [:graph-set {:ontology "ontology" :title "A"}] [:node-set "Loan" {:title "Loan"}])
                :ev/ns "urn:acme:a" :ev/actor "a-anna")]))

(defn- include
  "Ops of include-ops on `kg`, judged under the flag: [kg' ops error]."
  [kg adds removes]
  (let [{:keys [ops]} (f/include-ops kg adds removes)
        ev (assoc (ch-ops ops) :ev/ns "urn:acme:a" :ev/actor "a-anna")
        err (binding [f/*including* true] (f/guard kg ev))]
    [(if err kg (f/apply-event kg ev)) ops err]))

(defn- marked-ids [kg g] (set (concat (for [[id n] (:concepts kg) :when (= g (get-in n [:included-from :graph]))] id)
                                     (for [[id q] (:cqs kg) :when (= g (get-in q [:included-from :graph]))] id))))

(deftest an-include-is-built-from-published-snapshots
  (let [[k1 ops1 err1] (include a-base [(b-add 1 1)] nil)]
    (testing "step 1: include B 1.0 bringing C 1.0 — pins, declarations named and marked by who DECLARES them"
      (is (nil? err1) (pr-str err1))
      (is (= [:graph-set {:includes [{:urn "urn:xx:b:1.0.0" :prefix "flow" :hash "hb1" :title "B"
                                      :brings [{:urn "urn:xx:c:1.0.0" :prefix "core" :hash "hc1"}]
                                      :renames {:flow/follows :flow/next}}]}]
             (first ops1))
          "B's suggested prefix; C under the prefix B gave it; B's renames inside its pin")
      (is (= #{"flow/Case" "flow/Step" "flow/cq-steps"} (marked-ids k1 gb)))
      (is (= #{"core/Named"} (marked-ids k1 gc)) "what B brings, marked with C — its declaring graph")
      (is (= {"flow/state" {"value" "text" "enum" ["open" "closed"]}} (get-in k1 [:concepts "flow/Case" :properties "fields"])) "fields qualified")
      (is (some #(= [:from "flow/Case" :to "core/Named" :type :implements] [:from (:from %) :to (:to %) :type (:type %)]) (:edges k1)))
      (is (= {:relation :flow/next :from-type :flow/Case} (get-in k1 [:cqs "flow/cq-steps" :pattern])))
      (is (= "MATCH (c:flow/Case)-[:flow/next]->(s) WHERE c.flow/state = 'open' RETURN s" (get-in k1 [:cqs "flow/cq-steps" :query])))
      (is (= [:pins :node :edge :cq] (vec (dedupe (for [[o _ b] ops1] (cond (= :graph-set o) :pins (= :edge-set o) :edge (= :cq (:is b)) :cq :else :node)))))
          "order: pins, nodes, edges, questions"))
    (testing "the data graph's copy carries what it was built on"
      (is (= [{:urn gb :version "1.0.0" :hash "hb1"} {:urn gc :version "1.0.0" :hash "hc1"}]
             (:ontology-includes (second (f/ontology-copy-op k1 "urn:acme:a" "v1")))))
      (is (= {:flow/follows :flow/next} (f/relation-renames k1)) "renames read out of the pins"))
    (testing "step 2: C directly at the version B brings — only the pins change; at another, a diamond"
      (let [[k2 ops2 err2] (include k1 [(c-add 1)] nil)]
        (is (nil? err2))
        (is (= 1 (count ops2)) "no node op")
        (is (= [gb gc] (map #(schema/urn-base (:urn %)) (get-in k2 [:graph :includes]))))
        (is (= :include-diamond (:error (nth (include k1 [(c-add 2)] nil) 2))))
        (testing "step 3: C moved to c2 and B re-pinned to b2: alone refused, together written"
          (is (= :include-diamond (:error (nth (include k2 [(c-add 2)] nil) 2))))
          (is (= :include-diamond (:error (nth (include k2 [(b-add 2 2)] nil) 2))))
          (let [[k3 _ err3] (include k2 [(b-add 2 2) (c-add 2)] nil)]
            (is (nil? err3) (pr-str err3))
            (is (= #{"core/Named" "core/Tag"} (marked-ids k3 gc)) "C compared c1→c2: Tag added")
            (is (some #(and (= "core/Tag" (:from %)) (= :implements (:type %))) (:edges k3)))
            (testing "step 4: remove B — B's go, C's stay (the C root brings them)"
              (let [[k4 ops4 err4] (include k3 nil [gb])]
                (is (nil? err4) (pr-str err4))
                (is (empty? (marked-ids k4 gb)))
                (is (= #{"core/Named" "core/Tag"} (marked-ids k4 gc)))
                (is (not-any? #(= "flow/Case" (second %)) (filter #(= :edge-remove (first %)) ops4))
                    "an edge a removed node takes along is not removed again")))
            (testing "step 5: remove C, B stays — only the root entry goes"
              (let [[k5 ops5 err5] (include k3 nil [gc])]
                (is (nil? err5))
                (is (= 1 (count ops5)))
                (is (= #{"core/Named" "core/Tag"} (marked-ids k5 gc)))))
            (testing "step 6: remove B and C together — everything goes"
              (let [[k6 _ err6] (include k3 nil [gb gc])]
                (is (nil? err6))
                (is (empty? (concat (marked-ids k6 gb) (marked-ids k6 gc))))
                (is (nil? (get-in k6 [:graph :includes])))
                (is (= #{"Loan"} (set (keys (:concepts k6)))))))))))
    (testing "an update rewrites what changed: a property gone is written nil"
      (let [[kn _ errn] (include k1 [(b-add 2 1 {:note? true})] nil)
            [_ ops back] (include kn [(b-add 3 1)] nil)]
        (is (nil? errn))
        (is (= "a property" (get-in kn [:concepts "flow/Case" :properties "note"])))
        (is (nil? back))
        (is (= [[:node-set "flow/Case" {:properties {"note" nil}}]] (filter #(= :node-set (first %)) ops)))))
    (testing "in use: A's own edge to a declaration an update drops refuses it"
      (let [using (f/apply-event k1 (assoc (ch [:edge-set "Loan" :implements "core/Named" {}]) :ev/ns "urn:acme:a" :ev/actor "a-anna"))]
        (is (= :include-in-use (:error (nth (include using nil [gb]) 2))))))
    (testing "the includer's prefix: asked, else the root's suggestion"
      (is (= "fl" (:prefix (first (:includes (f/include-ops a-base [(assoc (b-add 1 1) :prefix "fl")] nil))))))
      (is (= "b" (f/suggested-prefix "urn:xx:b")))
      (is (= "flow" (f/suggested-prefix "urn:xx:b" "flow"))))))

(deftest a-data-graph-takes-a-renamed-relation-with-its-copy
  (let [plan (f/rename-plan {:a :b :b :c} [:graph-set {:ontology-copy {:relations [{:id :c}]}}])
        k {:edges #{{:from "x" :to "y" :type :a :properties {"w" 1}}}}]
    (is (= {:a :c :b :c} plan) "followed to the last name the copy has")
    (is (= [[:graph-set {}] [:edge-remove "x" :a "y"] [:edge-set "x" :c "y" {:properties {"w" 1}}]]
           (f/sync-ops k [:graph-set {}] plan)))
    (is (= [[:graph-set {}]] (f/sync-ops nil [:graph-set {}] {})) "no plan: the data graph is not read")))

(deftest included-declarations-leave-review-and-pitfalls-alone
  (let [[k1] (include a-base [(b-add 1 1)] nil)
        pits (set (map :detail (f/ontology-pitfalls k1)))]
    (is (contains? pits "Loan") "A's own isolated type is a pitfall")
    (is (not-any? #(and (string? %) (str/includes? % "/")) pits) "an included one nothing uses is none"))
  (let [old {:node-types [{:id :Loan :label "Loan" :implements #{:a :b}}]}
        new {:node-types [{:id :X :label "X" :implements #{:a}} {:id :Y :label "Y" :implements #{:a :b}}]}]
    (is (= :Y (f/rebind-suggestion old new :Loan)) "ranked by the interfaces they share")))

;; --- ontology includes, slices 3 and 6: noise, RDF ----------------------------------

(deftest an-including-ontology-exports-its-imports-not-their-declarations
  (let [[k1] (include a-base [(b-add 1 1)] nil)
        ttl (rdf/turtle k1 {:title "A" :base (rdf/graph-iri "urn:acme:a") :lang "en" :version "urn:acme:a:1.2.0"})]
    (is (str/includes? ttl "owl:imports <urn:xx:b:1.0.0>") "each root pinned: its version IRI")
    (is (not (str/includes? ttl "owl:imports <urn:xx:c")) "what a root brings is ITS import, not A's")
    (is (str/includes? ttl "owl:versionIRI <urn:acme:a:1.2.0>"))
    (is (str/includes? ttl "node/Loan>") "A's own declarations")
    (is (not (str/includes? ttl "flow%2FCase")) "an included declaration is never repeated under A's vocabulary")
    (is (not (str/includes? ttl "rdfs:label \"Step\"")) "nor its node"))
  (testing "Turtle import names owl:imports and follows none"
    (let [{:keys [report]} (turtle/profile
                            (turtle/parse (str "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                                                        "<urn:x:o> a owl:Ontology ; owl:imports <urn:loretile:pack:core:1.0.0> .\n"
                                                        "<urn:x:o#Thing> a owl:Class .\n"))
                            {:lang "en"})]
      (is (= ["urn:loretile:pack:core:1.0.0"] (:imports report))))))

(deftest an-included-relation-is-its-own-ontologys-to-justify
  (let [[k1] (include a-base [(b-add 1 1)] nil)
        k2 (f/apply-event k1 (assoc (ch [:node-set "cq-loan" {:question "Which loans?" :pattern {:relation :flow/next :from-type :flow/Case}}])
                                    :ev/ns "urn:acme:a" :ev/actor "a-anna"))]
    (is (not-any? #(str/includes? (profile/qname %) "/") (f/unjustified-relations k2)))))

(deftest a-pack-is-shipped-read-only
  (is (= "urn:loretile:pack:core" (schema/pack-id "core")))
  (is (schema/pack? "urn:loretile:pack:core"))
  (is (schema/shipped? "urn:loretile:pack:core"))
  (is (schema/shipped? (schema/demo-id "guide")))
  (is (not (schema/shipped? "urn:acme:pack:core"))))

;; --- shipped text in the reader's language (2026-12-23) ----------------------------

(def ^:private shipped-onto
  [(ch [:graph-set {:ontology "ontology" :title "Lending" :i18n {"ru" {:title "Кредиты"}}}]
       [:node-set "Officer" {:title "Credit officer" :definition "Decides." :i18n {"ru" {:title "Кредитный инспектор" :definition "Решает."}
                                                                                 "de" {:title "Kreditsachbearbeiter"}}
                             :properties {"fields" {"grade" {"value" "text" "description" {"ru" "Разряд" "en" "Grade" "de" "Stufe"}}}}}]
       [:node-set "Case" {:title "Case" :i18n {"ru" {:title "Дело"}}}]
       [:edge-set "Officer" :decides "Case" {:label "decides" :inverse "decided by" :i18n {"ru" {:label "решает" :inverse "решается"}}}])])

(deftest a-shipped-text-follows-the-reader
  (let [okg (f/kg shipped-onto)
        p (f/vocabulary okg)
        officer (first (filter #(= :Officer (:id %)) (:node-types p)))]
    (testing "the vocabulary carries each language's words; shown picks the reader's, else the stored"
      (is (= "Кредитный инспектор" (profile/shown officer :label "ru")))
      (is (= "Kreditsachbearbeiter" (profile/shown officer :label "de")))
      (is (= "Decides." (profile/shown officer :description "de")) "a text not translated: the stored one")
      (is (= "Credit officer" (profile/shown officer :label nil)) "no reader (the server): the stored text")
      (is (= "решается" (profile/shown (profile/relation p :decides) :inverse "ru")))
      (is (= "Credit officer" (profile/kind-label p :Officer)) "the server reads the stored text"))
    (testing "a declaration's description per language, the reader's"
      (is (= "Разряд" (profile/text (get-in officer [:fields "grade" :description]) "ru")))
      (is (= "Grade" (profile/text {"ru" "Разряд" "en" "Grade"} "fr")) "else English")
      (is (= "Grade" (:description (first (:fields (typing/describe p :Officer))))) "described in the reader's (none: English)")
      (is (empty? (typing/problems p)) "the model check takes it"))
    (testing "a person's new title wins in every language; another text's translation stays"
      (let [k2 (f/kg (conj shipped-onto (assoc (ch [:node-set "Officer" {:title "Loan officer"}]) :ev/actor "a-anna")))
            n (get-in k2 [:concepts "Officer"])]
        (is (= "Loan officer" (profile/shown n :title "ru")))
        (is (= "Решает." (profile/shown n :definition "ru")) "the definition kept its translations")
        (is (= "Loan officer" (profile/shown n :title "de"))))
      (let [k2 (f/kg (conj shipped-onto (ch [:node-set "Case" {:title "Case"}])))]
        (is (= "Дело" (profile/shown (get-in k2 [:concepts "Case"]) :title "ru")) "the same words again change nothing"))
      (let [k2 (f/kg (conj shipped-onto (ch [:edge-set "Officer" :decides "Case" {:label "rules on"}])))
            ed (first (filter #(= :decides (:type %)) (:edges k2)))]
        (is (= "rules on" (profile/shown ed :label "ru")))
        (is (= "решается" (profile/shown ed :inverse "ru"))))
      (let [k2 (f/kg (conj shipped-onto (ch [:graph-set {:title "My lending"}])))]
        (is (= "My lending" (profile/shown (:graph k2) :title "ru")) "a graph retitled"))
      (let [edit (assoc (ch [:node-set "Officer" {:title "Loan officer"}]) :ev/actor "a-anna")
            u (f/undo-ops okg edit)
            k3 (f/kg (into shipped-onto [edit (ch-ops u)]))]
        (is (= "Кредитный инспектор" (profile/shown (get-in k3 [:concepts "Officer"]) :title "ru")) "undone: the translations back")))
    (testing "the same words: no review re-opened by a reseed that adds them; the shape is checked"
      (is (not (f/content-changed? {:title "a"} {:title "a" :i18n {"ru" {:title "б"}}})))
      (is (= :invalid-schema (:error (f/guard okg (ch [:node-set "Case" {:i18n {"ru" "Дело"}}]))))))))

;; --- records, writers, personal values (wiki/Flow.md § 14: E8, E14) -------------------

(def ^:private flow-ontology
  [(ch [:graph-set {:ontology "ontology" :title "Flow"}]
       [:node-set "StepRun" {:title "Step run" :properties {"record" true "fields" {"step" {"value" "text"} "outcome" {"value" "text"}}}}]
       [:node-set "Case" {:title "Case" :properties {"fields" {"state" {"value" "text" "written-by" "flow"}
                                                               "email" {"value" "text" "pattern" "^[^@]+@[^@]+$" "personal" true "retention" "erasable"}
                                                               "note" {"value" "text"}}}}]
       [:edge-set "StepRun" :of "Case" {:label "of"}])])

(defn- flow-data [& events]
  (let [copy (f/ontology-copy-op (f/kg flow-ontology) "urn:test:flow" "v1")]
    (f/kg (into [(ch [:graph-set {:title "Cases"}] copy)] events))))

(defn- by [actor & ops] (assoc (ch-ops ops) :ev/actor actor))

(deftest a-record-is-written-by-a-client-and-stays-as-written
  (let [kg (flow-data)
        p (:profile kg)
        run {:title "Run 1" :kind :StepRun :properties {"step" "check"}}]
    (is (typing/record-type? p :StepRun) "record: true on the type node")
    (is (not (typing/record-type? p :Case)))
    (is (f/client? "flow") "a client's name") (is (not (f/client? "a-anna")) "a person") (is (not (f/client? "loretile")) "the core")
    (is (= :record-read-only (:error (f/guard kg (by "a-anna" [:node-set "r1" run])))) "a person writes no record")
    (is (= :record-read-only (:error (f/guard kg (by "loretile" [:node-set "r1" run])))) "nor does the core")
    (is (nil? (f/guard kg (by "flow" [:node-set "r1" run]))) "a named client does")
    (let [kg (f/apply-event kg (by "flow" [:node-set "r1" run]))]
      (is (nil? (f/guard kg (by "flow" [:node-set "r1" {:properties {"outcome" "done"}}]))) "it gains a field it lacked")
      (is (nil? (f/guard kg (by "flow" [:node-set "r1" {:title "Run 1" :properties {"step" "check"}}]))) "the same values again: no change")
      (is (= {:error :record-immutable :detail ["r1" "step"]} (f/guard kg (by "flow" [:node-set "r1" {:properties {"step" "other"}}]))) "never changes one")
      (is (= {:error :record-immutable :detail ["r1" "title"]} (f/guard kg (by "flow" [:node-set "r1" {:title "Run one"}]))))
      (is (= :record-read-only (:error (f/guard kg (by "a-anna" [:node-set "r1" {:reviewed true}])))) "a person reviews none")
      (is (= :record-read-only (:error (f/guard kg (by "a-anna" [:node-set "r1" {:properties {"outcome" "x"}}])))) "nor edits one")
      (is (= :record-read-only (:error (f/guard kg (by "a-anna" [:node-remove "r1"])))))
      (is (= :record-immutable (:error (f/guard kg (by "flow" [:node-remove "r1"])))) "a client removes none")
      (testing "out of the review count and the galaxies: the row says «record»; its fields not indexed"
        (let [cfg (gs/search-config kg)]
          (is (= #{:StepRun} (:records cfg)))
          (is (= "record" (:reviewed (gs/node-row :concepts "r1" (get-in kg [:concepts "r1"]) cfg))))
          (is (nil? (:reviewed (gs/node-row :concepts "c1" {:title "C" :kind :Case} cfg))))
          (is (not-any? #{"step"} (:search cfg)) "a record type's fields are search none unless declared")))
      (testing "the assistant reads it as a record"
        (is (str/includes? (gt/open-node {:kg kg} "r1") "a RECORD written by flow")))))
  (testing "a record graph: the graph property :records"
    (let [kg (flow-data)]
      (is (nil? (f/guard kg (ch [:graph-set {:records true}]))))
      (is (f/records-graph? (f/apply-event kg (ch [:graph-set {:records true}]))))
      (is (= :invalid-schema (:error (f/guard kg (ch [:graph-set {:records "yes"}]))))))))

(deftest a-field-written-by-a-client-is-the-clients
  (let [kg (flow-data (by "flow" [:node-set "c1" {:title "Case 1" :kind :Case :properties {"state" "open"}}]))]
    (is (= {:error :field-written-by :detail ["c1" "state" "flow"]} (f/guard kg (by "a-anna" [:node-set "c1" {:properties {"state" "closed"}}]))))
    (is (= :field-written-by (:error (f/guard kg (by "crm" [:node-set "c1" {:properties {"state" "closed"}}])))) "another client neither")
    (is (= :field-written-by (:error (f/guard kg (by "a-anna" [:node-set "c1" {:properties {"state" nil}}])))) "nor removes it")
    (is (= :field-written-by (:error (f/guard kg (by "a-anna" [:node-set "c2" {:title "Case 2" :kind :Case :properties {"state" "open"}}])))) "nor sets it on a new node")
    (is (nil? (f/guard kg (by "flow" [:node-set "c1" {:properties {"state" "closed"}}]))) "its client changes it")
    (is (nil? (f/guard kg (by "a-anna" [:node-set "c1" {:properties {"note" "call back"}}]))) "a person edits the other fields")
    (is (nil? (f/guard kg (by "a-anna" [:node-set "c1" {:properties {"state" "open" "note" "x"}}]))) "the same value again is no change")))

(deftest a-personal-value-enters-the-log-only-as-a-reference
  (let [kg (flow-data (ch [:node-set "c1" {:title "Case 1" :kind :Case}]))
        p (:profile kg)]
    (is (= {"email" "erasable"} (:personal (typing/field-marks p :Case))))
    (is (typing/personal? p))
    (is (= {:error :personal-not-vaulted :detail ["c1" "email"]} (f/guard kg (ch [:node-set "c1" {:properties {"email" "anna@bank.de"}}])))
        "a raw value is refused: the server's write path puts it in the vault first")
    (is (nil? (f/guard kg (ch [:node-set "c1" {:properties {"email" {"vault" "v-1"}}}]))) "its reference is stored")
    (is (nil? (f/guard kg (ch [:node-set "c1" {:properties {"email" nil}}]))) "and removed")
    (testing "the raw value is judged by the field's own rules before it is vaulted"
      (is (nil? (typing/node-problems p {:kind :Case :properties {"email" "anna@bank.de"}} true)))
      (is (contains? (typing/node-problems p {:kind :Case :properties {"email" "no-at-sign"}} true) "email")))
    (testing "never indexed, said to a reader"
      (is (not-any? #{"email"} (:search (gs/search-config kg))))
      (let [f (some #(when (= "email" (:name %)) %) (:fields (typing/describe p :Case)))]
        (is (= [true "erasable"] ((juxt :personal :retention) f))))
      (is (true? (get-in (typing/json-schema p :Case) ["properties" "email" "x-personal"]))))
    (testing "the declaration keys are checked"
      (let [bad (fn [d] (set (map :error (typing/declaration-problems p d "Case.x"))))]
        (is (= #{:bad-declaration} (bad {"value" "text" "personal" "yes"})))
        (is (= #{:bad-declaration} (bad {"value" "text" "retention" "ten years"})))
        (is (= #{:bad-declaration} (bad {"value" "text" "written-by" ""})))
        (is (empty? (bad {"value" "text" "personal" true "retention" "P10Y" "written-by" "flow"})))))
    (testing "a narrowing never makes a personal field ordinary"
      (let [p2 {:interfaces [{:id :Contact :fields (typing/->fields {"email" {"value" "text" "personal" true}})}]
                :node-types [{:id :T :implements #{:Contact} :fields (typing/->fields {"email" {"personal" false "required" true}})}]}]
        (is (= {"email" nil} (:personal (typing/field-marks p2 :T))))))))
