(ns loretile.server.kpi-test
  "The KPI page's door (loretile.server.kpi): counts from rows, the period,
   one graph alone, a graph without a role is neither listed nor counted."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.access :as access]
            [loretile.server.config :as config]
            [loretile.server.conversations :as conversations]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.kpi :as kpi]
            [loretile.server.llm-cap :as llm-cap])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)
           (java.time Instant)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-kpi" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def now (Instant/parse "2026-12-23T12:00:00Z"))
(def day 86400000)
(def t-now (.toEpochMilli now))

(defn- e [gid id ts actor & ops] {:ev/id id :ev/ns gid :ev/actor actor :ev/ts ts :ev/type :change :ops (vec ops)})
(defn- topic [id] [:node-set id {:title (str "Type" id)}])

(def a "urn:test:kpi:a")
(def b "urn:test:kpi:b")

(defonce made
  (do
    ;; graph A: three topics 40 days ago, two today; one reviewed 3 days ago, one 60 days ago
    (graphs/append! a [(e a "a1" (- t-now (* 40 day)) "a-t" [:graph-set {:title "Альфа" :ontology "ontology"}]
                          (topic "x1") (topic "x2") (topic "x3"))
                       (e a "a2" t-now "a-t" (topic "y1") (topic "y2"))
                       (e a "a3" (- t-now (* 3 day)) "a-vera" [:node-set "x1" {:reviewed true}])
                       (e a "a4" (- t-now (* 60 day)) "a-vera" [:node-set "x2" {:reviewed true}])] 0)
    ;; graph B, someone else's: one topic today
    (graphs/append! b [(e b "b1" t-now "a-t" [:graph-set {:title "Бета" :ontology "ontology"}] (topic "z1"))] 0)
    (conversations/start! a {:target {:kind "graph"} :text "Вопрос" :author {:id "a-t" :name "Т"}})
    true))

(defn- api [b visible?] (with-redefs [llm-cap/clock (atom (constantly now))] (kpi/api b visible?)))
(defn- ok [[st body]] (is (= 200 st) (pr-str body)) body)
(def all #{a b})   ; the test database is shared: only these two

(deftest the-kpis-count-from-rows
  (is made)
  (let [r (ok (api {:days 30} all)) k (:kpis r)]
    (is (= 30 (count (:buckets r))) "days for 30")
    (is (= 6 (get-in k [:coverage :accepted])) (pr-str (:coverage k)))
    (is (= 2 (get-in k [:coverage :reviewed])))
    (is (= 4 (get-in k [:coverage :unreviewed])))
    (is (= a (:id (first (get-in k [:coverage :graphs])))) "the graph with the most to review first")
    (is (= 1 (get-in k [:reviews :value])) "a review 60 days ago is outside 30 days")
    (is (= 1 (last (butlast (butlast (butlast (get-in k [:reviews :series])))))) "the review three days ago, in its day")
    (is (= 3 (get-in k [:new-nodes :value])) "today's: two in A, one in B")
    (is (= 3 (last (get-in k [:new-nodes :series]))))
    (is (= 1 (get-in k [:conversations :value])) "one open conversation")
    (is (= 1 (get-in k [:new-graphs :value])) "B is new; A started 40 days ago")
    (is (true? (get-in k [:tokens :server-wide])))
    (testing "the period: 90 days are weeks, and reach the old ones"
      (let [k90 (:kpis (ok (api {:days 90} all)))]
        (is (= 13 (count (:buckets (ok (api {:days 90} all))))))
        (is (= 2 (get-in k90 [:reviews :value])))
        (is (= 6 (get-in k90 [:new-nodes :value])))
        (is (= 2 (get-in k90 [:new-graphs :value])))))
    (testing "7 days: days, and only this week's"
      (is (= 7 (count (:buckets (ok (api {:days 7} all))))))
      (is (= 1 (get-in (ok (api {:days 7} all)) [:kpis :reviews :value]))))
    (testing "another period is refused"
      (is (= 400 (first (api {:days 14} all)))))))

(deftest one-graph-alone
  (is made)
  (let [r (ok (api {:days 30 :graph b} all)) k (:kpis r)]
    (is (= b (:graph r)))
    (is (= 1 (get-in k [:coverage :accepted])))
    (is (= 1 (get-in k [:new-nodes :value])))
    (is (= 0 (get-in k [:conversations :value])) "A's conversation is not B's")
    (is (nil? (:new-graphs k)) "no «new graphs» for one graph")
    (is (= 404 (first (api {:days 30 :graph "urn:test:kpi:none"} all))))))

(deftest a-graph-without-a-role-is-not-seen
  (is made)
  (let [cfg (assoc-in @config/current [:auth :trust-headers] true)
        vera {:id "u-000000000000a1b2" :name "Вера"}]
    (with-redefs [config/get-in-config (fn [path] (get-in cfg path))]
      (access/grant! b "group:admin" :owner "test")
      (doseq [{p :principal} (access/grants b) :when (not= "group:admin" p)] (access/grant! b p nil "test"))
      (is (nil? (access/role b vera)) (pr-str (access/grants b)))
      (access/grant! a (:id vera) :viewer "test")
      (let [visible? #(and (#{a b} %) (some? (access/role % vera)))
            r (ok (api {:days 30} visible?))]
        (is (= [a] (filterv #{a b} (map :id (:graphs r)))) "only A in the picker")
        (is (= 5 (get-in r [:kpis :coverage :accepted])) "B's topic not counted")
        (is (= 2 (get-in r [:kpis :new-nodes :value])))
        (is (= 404 (first (api {:days 30 :graph b} visible?))) "B named: 404, as a missing graph"))
      (access/grant! a (:id vera) nil "test"))))

;; --- data quality, AI, review, who, questions --------------------------------------------------

(def o "urn:test:kpi:onto")
(def d "urn:test:kpi:data")
(defn- onto-kg [required?]
  (loretile.fold/kg [(e o "o1" 1 "a-t" [:graph-set {:ontology "ontology" :title "Сервисы"}]
                        [:node-set "Service" {:title "Service" :properties {"fields" {"name" {"value" "text" "required" required?}}}}]
                        [:node-set "Team" {:title "Team"}]
                        [:edge-set "Service" :owned-by "Team" {:label "owned by" :properties {"min" 1}}])]))

(defonce made2
  (do
    ;; an ontology with a problem: a type loosening what its interface requires
    (graphs/append! o [(e o "o1" t-now "a-t" [:graph-set {:ontology "ontology" :title "Сервисы"}]
                          [:node-set "Named" {:title "Named" :kind :interface :properties {"fields" {"name" {"value" "text" "required" true}}}}]
                          [:node-set "Service" {:title "Service" :properties {"fields" {"name" {"value" "text" "required" false}}}}]
                          [:edge-set "Service" :implements "Named" {}])] 0)
    (graphs/append! d [(e d "d1" t-now "a-t" [:graph-set {:title "Данные"}] (loretile.fold/ontology-copy-op (onto-kg false) o "v1"))
                       (e d "d2" t-now "client:etl" [:node-set "t1" {:title "Команда" :kind :Team}]
                          [:node-set "s1" {:title "С1" :kind :Service :properties {"name" "s1"}}]
                          [:node-set "s2" {:title "С2" :kind :Service}]
                          [:edge-set "s1" :owned-by "t1" {}])
                       (e d "d3" t-now "a-anna" [:node-set "s1" {:reviewed true}] [:node-set "t1" {:reviewed true}])
                       ;; s1's words change after its review: reopened
                       (e d "d4" t-now "a-boris" [:node-set "s1" {:title "С1 новый"}])
                       ;; two competency questions asked as queries: one silent on s2, one answered
                       (e d "d6" t-now "t" [:node-set "cq-1" {:question "Q1" :query "MATCH (s:Service) WHERE s.title = 'С2' RETURN s" :is :cq}]
                          [:node-set "cq-2" {:question "Q2" :query "MATCH (s:Service) WHERE s.title = 'нет' RETURN s" :is :cq}])] 0)
    true))

(def all2 #{o d})

(deftest data-quality-who-and-review
  (is made2)
  (let [ra (graphs/append! d [(e d "d5" t-now "a-t" (loretile.fold/ontology-copy-op (onto-kg true) o "v2"))] (graphs/head d))
        r (ok (api {:days 30 :graph d} all2)) k (:kpis r)]
    (is (some? (:error ra)) "a copy that would break stored nodes is refused: data written never misfits its type")
    (is (= 1 (get-in k [:coverage :reviewed])) "t1 stays reviewed; s1's review was taken off")
    (is (= 1 (get-in k [:reopened :value])) "s1 changed by another after its review")
    (is (number? (get-in k [:review-lag :value])))
    (is (= 1 (get-in k [:orphans :value])) "s2 has no link")
    (is (= 1 (get-in k [:link-gaps :value])) "s2 has no owner (min 1)")
    (is (= 2 (get-in k [:conformance :checked])) "two typed services checked")
    (is (= [0 100] [(get-in k [:conformance :bad]) (get-in k [:conformance :value])]))
    (is (= {:value 2 :authors 2 :reviewers 1} (:contributors k)) "Anna (her reviews) and Boris; the API client is no person")
    (is (= "client:etl" (:name (first (get-in k [:mix :others])))) "an API client among the writers")
    (is (pos? (get-in k [:mix :people])))
    (is (= 0 (get-in k [:changesets :value])))
    (graphs/post-changeset! (str "---\nid: kpi-cs-1\ngraph: " d "\ntitle: Правка\n---\nтекст"))
    (is (= 1 (get-in (ok (api {:days 30 :graph d} all2)) [:kpis :changesets :value])) "a changeset posted, not applied: pending")
    (is (= {:value 50 :answered 1 :cqs 2} (:answered k)) "one question answered of two")
    (is (= 1 (get-in k [:gaps :value]))))
  (testing "the model check, per ontology graph"
    (is (pos? (get-in (ok (api {:days 30 :graph o} all2)) [:kpis :model :value])))))

;; stored before 2026-12-25, a time no date holds: «long overflow», no figures for any graph (2026-12-26)
(deftest a-time-no-date-holds-counts-as-none
  (is made)
  (let [w "urn:test:kpi:wild"
        evs [(e w "w1" Long/MIN_VALUE "a-t" [:graph-set {:title "Дикий" :ontology "ontology"}] (topic "x1") (topic "x2"))
             (e w "w2" (- t-now (* 2 day)) "a-t" (topic "x3"))
             (e w "w3" Long/MAX_VALUE "a-vera" [:node-set "x1" {:reviewed true}])
             (e w "w4" (- t-now day) "a-vera" [:node-set "x2" {:reviewed true}])
             (e w "w5" Long/MAX_VALUE "a-t" (topic "x4") [:node-set "x2" {:title "X2"}])]
        ;; as an older server left it: past today's schema, straight into the log
        _ (events/write-batch! (graphs/event-store) w 1 evs {:id w :title "Дикий" :ontology "ontology" :events 5 :created Long/MAX_VALUE :updated Long/MAX_VALUE})
        k (:kpis (ok (api {:days 30} (conj all w))))
        k1 (:kpis (ok (api {:days 30 :graph w} (conj all w))))]
    (is (= 10 (get-in k [:coverage :accepted])) "the other graphs' figures are there, and this one's")
    (is (= (* 2 day) (get-in k1 [:coverage :oldest-ms])) "the oldest unreviewed: of the times that are times")
    (is (= [1 1] [(get-in k1 [:reviews :value]) (reduce + (get-in k1 [:reviews :series]))]))
    (is (nil? (get-in k1 [:review-lag :value])) "added nobody knows when: no lag")
    (is (= [1 1] [(get-in k1 [:new-nodes :value]) (reduce + (get-in k1 [:new-nodes :series]))]))
    (is (= 0 (get-in k1 [:reopened :value])))
    (is (= 1 (get-in k [:new-graphs :value])) "B alone is new")))

(deftest the-assistants-cards-and-held-items
  (is made2)
  (let [[st c] (conversations/start! d {:target {:kind "graph"} :text "Предлагаю" :ai true :author {:id "a-t" :name "Т"}
                                        :cards [{:id "k1" :kind "node"} {:id "k2" :kind "node"} {:id "k3" :kind "node"}]})
        mid (:id (first (:messages c)))]
    (is (= 200 st) (pr-str c))
    (conversations/decide! d {:id (:id c) :card "k1" :status "accepted" :text "Принято" :message mid :author {:id "a-t" :name "Т"}})
    (conversations/decide! d {:id (:id c) :card "k2" :status "discarded" :text "Нет" :message mid :author {:id "a-t" :name "Т"}})
    (let [[_ h] (conversations/start! d {:target {:kind "graph"} :text "Не уверен" :key "held:concept:s9" :author {:id "a-t" :name "Т"}})]
      (conversations/resolve! d {:id (:id h) :author {:id "a-t" :name "Т"}}))
    (let [k (:kpis (ok (api {:days 7 :graph d} all2)))]
      (is (= {:accepted 1 :refused 1 :left 1} (select-keys (:acceptance k) [:accepted :refused :left])) (pr-str (:acceptance k)))
      (is (= 50 (get-in k [:acceptance :value])))
      (is (= 1 (get-in k [:held :value])))
      (is (number? (get-in k [:held :median-ms]))))))

(deftest an-engines-nodes-are-no-ones-to-review
  ;; the walkthrough 2026-12-23: Flow's cases graph pulled «Review coverage 0%» and
  ;; «Orphans: needs attention» — a node of a type an engine writes (a `written-by`
  ;; field, a record type) is out of coverage, reviews and orphans
  (let [c "urn:test:kpi:cases"
        okg (loretile.fold/kg [{:ev/id "o1" :ev/ns "o" :ev/actor "a-t" :ev/ts t-now :ev/type :change
                                :ops [[:graph-set {:ontology "ontology" :title "Cases"}]
                                      [:node-set "Case" {:title "Case" :properties {"fields" {"state" {"value" "text" "written-by" "flow"}}}}]
                                      [:node-set "Note" {:title "Note"}]]}])]
    (graphs/append! c [(e c "c1" t-now "a-t" [:graph-set {:title "Дела"}] (loretile.fold/ontology-copy-op okg "urn:test:kpi:cases-model" "v1"))
                       (e c "c2" t-now "flow" [:node-set "case1" {:title "Дело" :kind :Case :properties {"state" "running"}}])
                       (e c "c3" t-now "a-t" [:node-set "n1" {:title "Заметка" :kind :Note}])] 0)
    (let [k (:kpis (ok (api {:days 30 :graph c} (conj all c))))]
      (is (= 1 (get-in k [:coverage :accepted])) (pr-str (:coverage k)))
      (is (= 1 (get-in k [:orphans :value])) "the note alone: the case is the engine's"))))
