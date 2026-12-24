(ns loretile.server.home-test
  "Home and its tiles (loretile.server.home): kept per owner, run as the
   viewer, checked at every save and run, history and Undo, a watch made and
   removed with its tile, the shipped examples."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.fold :as fold]
            [loretile.query :as query]
            [loretile.schema :as schema]
            [loretile.server.access :as access]
            [loretile.server.config :as config]
            [loretile.server.demos :as demos]
            [loretile.server.graphs :as graphs]
            [loretile.server.home :as home]
            [loretile.server.main :as main]
            [loretile.server.scenes :as scenes]
            [loretile.server.watches :as watches])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-home" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- e [gid id & ops] {:ev/id id :ev/ns gid :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)})

(defn- onto [fields & [type]]
  (fold/kg [(e "o" "o1" [:graph-set {:ontology "ontology" :title "Сервисы"}]
               [:node-set (or type "Service") {:title (or type "Service") :properties {"identity" "name" "fields" fields}}])]))

(def fields1 {"name" {"value" "text" "required" true} "team" {"value" "text"} "replicas" {"value" "integer"}})

(def fleet "urn:test:home:fleet")
(defn- svc [n team replicas] [:node-set n {:title (str "Сервис " n) :kind :Service :properties {"name" n "team" team "replicas" replicas}}])
(defonce made
  (graphs/append! fleet [(e fleet "t1" [:graph-set {:title "Парк"}] (fold/ontology-copy-op (onto fields1) "urn:test:home:onto" "v1"))
                         (e fleet "t2" (svc "pay" "alpha" 3) (svc "auth" "alpha" 1) (svc "mail" "beta" 2) (svc "ship" "gamma" 5))]
                  0))

(def vera {:id "a-vera" :name "Вера"})
(def anna {:id "a-anna" :name "Аня"})
(def all (constantly true))
(defn- api [who b] (home/api who b all (constantly nil)))
(defn- ok [[st body]] (is (= 200 st) (pr-str body)) body)

(deftest a-home-is-its-owners-and-starts-with-defaults
  (is (nil? (:error made)) (pr-str made))
  (let [vera {:id "a-first" :name "Вера"}]
  (let [tiles (:tiles (ok (api vera {:op "list"})))]
    (is (= ["my-tasks" "mentions" "not-reviewed"] (take 3 (map :kind tiles))) "a first visit: My tasks, Mentions, Not reviewed")
    (is (every? #(= "default" (:made-by %)) (take 3 tiles)))
    (testing "removed, they stay removed: the first visit is once"
      (doseq [t tiles] (ok (api vera {:op "remove" :id (:id t)})))
      (is (= [] (:tiles (ok (api vera {:op "list"})))))))
  (let [t (ok (api vera {:op "add" :tile {:kind "query" :title "Альфа" :graph fleet :query "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s"}}))]
    (testing "another person neither reads nor changes it"
      (is (not-any? #(= (:id t) (:id %)) (:tiles (ok (api anna {:op "list"})))))
      (is (= 404 (first (api anna {:op "run" :id (:id t)}))))
      (is (= 404 (first (api anna {:op "update" :id (:id t) :title "Моё"}))))
      (is (= 404 (first (api anna {:op "remove" :id (:id t)}))))
      (is (= "Альфа" (:title (first (:tiles (ok (api vera {:op "list"}))))))))
    (testing "through the door: who it is comes from the body with sign-in off"
      (let [call (fn [body] (let [out (ByteArrayOutputStream.) st (atom nil) h (doto (Headers.) (.add "Content-Type" "application/edn"))]
                              (#'main/route! (proxy [HttpExchange] []
                                               (getRequestMethod [] "POST") (getRequestURI [] (URI. "/api/home"))
                                               (getRequestHeaders [] h)
                                               (getRequestBody [] (ByteArrayInputStream. (.getBytes (pr-str body) "UTF-8")))
                                               (getResponseHeaders [] (Headers.)) (sendResponseHeaders [s _] (reset! st s))
                                               (getResponseBody [] out) (close [])))
                              [@st (edn/read-string (.toString out "UTF-8"))]))]
        (is (= ["Альфа"] (map :title (filter #(= "query" (:kind %)) (:tiles (second (call {:op "list" :author vera})))))))
        (is (= 404 (first (call {:op "run" :id (:id t) :author anna}))))
        (is (= 400 (first (call {:op "list"}))) "no one: refused")))
    (testing "reordered: only its own tiles, each once"
      (let [t2 (ok (api vera {:op "add" :tile {:kind "mentions"}}))]
        (ok (api vera {:op "reorder" :ids [(:id t2) (:id t)]}))
        (is (= [(:id t2) (:id t)] (map :id (:tiles (ok (api vera {:op "list"}))))))
        (is (= 400 (first (api vera {:op "reorder" :ids [(:id t)]})))))))))

(deftest a-tile-runs-as-a-number-a-list-a-table-or-bars
  (is (nil? (:error made)) (pr-str made))
  (let [run (fn [q & [d]] (ok (api vera {:op "run" :tile {:kind "query" :graph fleet :query q :display d}})))]
    (is (= {:state "ok" :display "number" :value 2} (select-keys (run "MATCH (s:Service) WHERE s.team = 'alpha' RETURN count(*) AS n") [:state :display :value]))
        "one value: a number")
    (let [r (run "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s ORDER BY s.title")]
      (is (= ["list" ["list" "number" "table" "map"]] [(:display r) (:displays r)]) "nodes: a list")
      (is (= [["Сервис auth" "Service" ["name" "auth"]] ["Сервис pay" "Service" ["name" "pay"]]]
             (map (juxt :title :type :field) (:items r))))
      (is (string? (:color (first (:items r))))))
    (let [r (run "MATCH (s:Service) RETURN s.team AS team, count(*) AS n")]
      (is (= "bar" (:display r)) "label + number: bars")
      (is (= [["alpha" 2 #{"auth" "pay"}] ["beta" 1 #{"mail"}] ["gamma" 1 #{"ship"}]]
             (map (juxt :label :value (comp set :ids)) (sort-by (juxt (comp - :value) :label) (:bars r))))
          "sorted by value, each bar the nodes it counted")
      (is (= "table" (:display (run "MATCH (s:Service) RETURN s.team AS team, count(*) AS n" "table"))) "switched to a display that fits")
      (is (= "bar" (:display (run "MATCH (s:Service) RETURN s.team AS team, count(*) AS n" "list"))) "one that does not fit: the default"))
    (let [r (run "MATCH (s:Service) RETURN s, s.replicas AS replicas")]
      (is (= {:display "table" :columns ["s" "replicas"] :total 4} (select-keys r [:display :columns :total])) (pr-str r)))))

(deftest an-invalid-query-is-never-stored-and-a-broken-one-needs-a-fix
  (is (nil? (:error made)) (pr-str made))
  (let [[st body] (api vera {:op "add" :tile {:kind "query" :graph fleet :query "MATCH (s:Service) WHERE s.tean = 1 RETURN s"}})]
    (is (= 400 st))
    (is (re-find #"no field «tean»" (first (:problems body)))))
  (is (= 400 (first (api vera {:op "add" :tile {:kind "query" :graph fleet :query "MATCH (s RETURN s"}}))))
  (is (= 404 (first (api vera {:op "add" :tile {:kind "query" :graph "urn:test:home:none" :query "MATCH (s) RETURN s"}}))))
  (let [g "urn:test:home:changing"
        _ (graphs/append! g [(e g "c1" [:graph-set {:title "Меняется"}] (fold/ontology-copy-op (onto fields1) "urn:test:home:onto2" "v1"))
                             (e g "c2" [:node-set "pay" {:title "pay" :kind :Service :properties {"name" "pay" "team" "alpha"}}])] 0)
        t (ok (api vera {:op "add" :tile {:kind "query" :graph g :query "MATCH (s:Service) WHERE s.replicas IS NULL RETURN count(*) AS n"}}))]
    (is (= 1 (:value (ok (api vera {:op "run" :id (:id t)})))))
    (testing "history: an edit keeps the text before, Undo brings it back"
      (let [u (ok (api vera {:op "update" :id (:id t) :query "MATCH (s:Service) RETURN count(*) AS n"}))]
        (is (= ["MATCH (s:Service) WHERE s.replicas IS NULL RETURN count(*) AS n"] (:history u))))
      (is (= 400 (first (api vera {:op "update" :id (:id t) :query "MATCH (s:Servise) RETURN s"}))) "an edit is checked too")
      (let [u (ok (api vera {:op "undo" :id (:id t)}))]
        (is (= "MATCH (s:Service) WHERE s.replicas IS NULL RETURN count(*) AS n" (:query u)))
        (is (= [] (:history u))))
      (is (= 409 (first (api vera {:op "undo" :id (:id t)})))))
    (testing "the ontology drops the field: «needs a fix», never a wrong number"
      (is (nil? (:error (graphs/append! g [(e g "c3" (fold/ontology-copy-op (onto (dissoc fields1 "replicas")) "urn:test:home:onto2" "v2"))] 0))))
      (let [r (ok (api vera {:op "run" :id (:id t)}))]
        (is (= "needs-fix" (:state r)))
        (is (re-find #"replicas" (str (first (:problems r)))) (pr-str r))))))

(deftest a-tile-runs-as-the-viewer
  (is (nil? (:error made)) (pr-str made))
  (let [vera {:id "u-00000000000000ae" :name "Вера"}
        fleet "urn:test:home:private"
        _ (graphs/append! fleet [(e fleet "p1" [:graph-set {:title "Свой"}] (fold/ontology-copy-op (onto fields1) "urn:test:home:onto5" "v1"))
                                 (e fleet "p2" (svc "pay" "alpha" 3) (svc "auth" "alpha" 1) (svc "mail" "beta" 2) (svc "ship" "gamma" 5))] 0)
        t (ok (api vera {:op "add" :tile {:kind "query" :graph fleet :query "MATCH (s:Service) RETURN count(*) AS n"}}))
        cfg (assoc-in @config/current [:auth :trust-headers] true)]
    ;; someone else's graph: one grant, not hers (a graph with none is everyone's at turn-on)
    (with-redefs [config/get-in-config (fn [path] (get-in cfg path))] (access/grant! fleet "group:admin" :owner "test"))
    (with-redefs [config/get-in-config (fn [path] (get-in cfg path))]
      (testing "signed in, a graph the viewer has no role on: «no access»"
        (is (= {:state "no-access"} (ok (api vera {:op "run" :id (:id t)}))))
        (is (= 404 (first (api vera {:op "add" :tile {:kind "query" :graph fleet :query "MATCH (s) RETURN s"}})))))
      (testing "granted, it runs"
        (is (nil? (access/grant! fleet (:id vera) :viewer "test")))
        (is (= 4 (:value (ok (api vera {:op "run" :id (:id t)})))))
        (access/grant! fleet (:id vera) nil "test")))
    (testing "a deleted graph: «graph deleted»"
      (let [g "urn:test:home:gone"]
        (graphs/append! g [(e g "d1" [:graph-set {:title "Уйдёт"}] (fold/ontology-copy-op (onto fields1) "urn:test:home:onto3" "v1"))] 0)
        (let [t (ok (api vera {:op "add" :tile {:kind "query" :graph g :query "MATCH (s:Service) RETURN s"}}))]
          (graphs/delete! g)
          (is (= {:state "deleted"} (ok (api vera {:op "run" :id (:id t)})))))))))

(deftest a-watch-is-made-and-removed-with-its-tile
  (is (nil? (:error made)) (pr-str made))
  (let [g "urn:test:home:watched"
        _ (graphs/append! g [(e g "w1" [:graph-set {:title "Наблюдаемый"}] (fold/ontology-copy-op (onto fields1) "urn:test:home:onto4" "v1"))
                             (e g "w2" (svc "pay" "alpha" 3))] 0)
        t (ok (api vera {:op "add" :tile {:kind "query" :graph g :query "MATCH (s:Service) WHERE s.team = 'alpha' RETURN s"}}))
        w (ok (api vera {:op "watch" :id (:id t) :on true}))]
    (is (string? (:watch w)))
    (is (= [["tile" (:id t)]] (map (juxt :kind :ref) (watches/listed g "a-vera"))) "an ordinary watch, on the tile")
    (graphs/append! g [(e g "w3" (svc "auth" "alpha" 1))] 0)
    (let [r (ok (api vera {:op "run" :id (:id t)}))]
      (is (= [1 0] [(:added r) (:removed r)]) "+1 · −0 since the owner last looked"))
    (with-redefs [watches/quiet-ms 0] (watches/check-graph! g))
    (ok (api vera {:op "seen" :id (:id t)}))
    (is (= [0 0] ((juxt :added :removed) (ok (api vera {:op "run" :id (:id t)})))) "looked at: cleared")
    (ok (api vera {:op "remove" :id (:id t)}))
    (is (empty? (watches/listed g "a-vera")) "the tile removed: its watch too")))

(deftest every-shipped-tile-fits-its-ontology
  (let [was @config/current]
    (try
      (swap! config/current #(-> % (assoc-in [:app :demos] true) (assoc-in [:app :demos-locale] "ru")
                                   (assoc-in [:server :public-dir] "../public")))
      (demos/seed!)
      (let [sh (home/shipped)]
        (is (= #{"platform-model" "business-model"} (set (map #(subs % (count "urn:loretile:demo:")) (keys sh)))))
        (doseq [[o ts] sh {:keys [id title query display]} ts]
          (is (nil? (:problems (query/check-view query (scenes/ontology-vocabulary o)))) (str id ": " (pr-str (:problems (query/check-view query (scenes/ontology-vocabulary o))))))
          (is (every? #(not (str/blank? (get title %))) [:ru :de :en]) (str id ": a title in every locale"))
          (is (home/displays display) id)))
      (testing "on the data demos each runs, shown as it ships"
        (let [ex (home/examples vera "en")
              run (fn [title] (let [x (first (filter #(= title (:title %)) ex))]
                                (is x title)
                                (ok (api vera {:op "run" :tile {:kind "query" :graph (:graph x) :query (:query x) :display (:display x)}}))))]
          (is (= {:display "number" :value 7} (select-keys (run "Critical services") [:display :value])))
          (is (= "bar" (:display (run "Services by tier"))))
          (is (= #{"critical" "standard" "experimental"} (set (map :label (:bars (run "Services by tier"))))))
          (is (= ["table" 6] ((juxt :display :total) (run "SLO below 99.9 %"))))
          (is (= ["list" 3] ((juxt :display :total) (run "Stores with personal data"))))))
      (testing "a first visit adds two examples from a demo graph"
        (let [tiles (:tiles (ok (api {:id "a-new" :name "Новый"} {:op "list" :locale "en"})))]
          (is (= 5 (count tiles)))
          (is (= ["shipped" "shipped"] (map :made-by (drop 3 tiles))))
          (is (every? #(schema/shipped? (:graph %)) (drop 3 tiles)))))
      (testing "a-shipped-example-follows-the-readers-language: made in Russian, read in English; a rename stays"
        (let [who {:id "a-ru" :name "Ру"}
              ru (drop 3 (:tiles (ok (api who {:op "list" :locale "ru"}))))
              en (drop 3 (:tiles (ok (api who {:op "list" :locale "en"}))))]
          (is (= 2 (count ru)))
          (is (every? #(re-find #"[а-яА-Я]" (:title %)) ru) (pr-str (map :title ru)))
          (is (not-any? #(re-find #"[а-яА-Я]" (:title %)) en) (pr-str (map :title en)))
          (ok (api who {:op "update" :id (:id (first en)) :title "Мой счётчик" :locale "en"}))
          (is (= "Мой счётчик" (:title (nth (:tiles (ok (api who {:op "list" :locale "en"}))) 3))) "a person's own title is kept")))
      (finally (reset! config/current was)))))
