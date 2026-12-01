(ns loretile.server.graphs-test
  "Graphs kept by the server (loretile.server.graphs), through its API."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.projection :as proj])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; graphs.clj opens its database once per process, from the config
(reset! config/current
        (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-graphs" (make-array FileAttribute 0))
                                          "/loretile.sqlite3")}}
                      {}))

(defn- ev [id & [ns]]
  {:ev/id id :ev/ns (or ns "g") :ev/actor "t" :ev/ts 1 :ev/type :change
   :ops [[:node-set id {:title (str "Узел " id)}]]})

(deftest a-deleted-graph-is-not-brought-back-by-an-edit-in-flight
  ;; the route checks `deleted?` before the lock; an edit that passed it while
  ;; `delete!` ran reaches `append!` after the delete — and must not land
  (is (= 1 (:seq (graphs/append! "urn:test:doomed" [(ev "a")] 0))))
  (is (= {:deleted "urn:test:doomed"} (graphs/delete! "urn:test:doomed")))
  (is (= 410 (:status (graphs/append! "urn:test:doomed" [(ev "b")] 1))))
  (is (= [] (events/batches (graphs/event-store) "urn:test:doomed")))
  (is (not-any? #{"urn:test:doomed"} (map :id (graphs/list-graphs)))))

(deftest a-graph-made-in-a-browser-may-not-take-a-urn-in-use
  (is (= 1 (:seq (graphs/append! "urn:test:taken" [(ev "t1")] 0 nil true))))
  (testing "another browser making a graph with the same URN is refused"
    (is (= 409 (:status (graphs/append! "urn:test:taken" [(ev "t2")] 0 nil true))))
    (is (= 1 (count (events/batches (graphs/event-store) "urn:test:taken")))))
  (testing "a resend of its own first edits (the answer lost) is not"
    (is (nil? (:error (graphs/append! "urn:test:taken" [(ev "t1")] 0 nil true))))))

(deftest search-fields-are-indexed-and-a-change-reindexes
  (let [g "urn:test:fields"
        ev (fn [id & ops] {:ev/id id :ev/ns g :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)})
        text-of (fn [id] (ffirst (proj/rows @graphs/db "SELECT text FROM nodes WHERE graph=? AND id=? AND to_seq IS NULL" g id)))
        found (fn [q] (set (map first (graphs/search g q 20 "verbatim"))))]
    (is (= 1 (:seq (graphs/append! g [(ev "e1" [:graph-set {:title "Поля" :search-fields ["owner"] :embed-fields ["about"]}]
                                         [:node-set "svc" {:title "Платежи" :properties {"owner" "команда-альфа" "about" "принимает оплату картой"}}])]
                                   0))))
    (is (contains? (found "команда") "svc") "a search field is found by its words")
    (is (contains? (found "картой") "svc") "an embed field is words too")
    (is (re-find #"принимает оплату картой" (text-of "svc")) "an embed field goes into the text a vector is made of")
    (is (not (re-find #"команда-альфа" (text-of "svc"))) "a search field does not")
    (testing "the settings changed: the graph is re-indexed in the same write"
      (graphs/append! g [(ev "e2" [:graph-set {:search-fields [] :embed-fields nil}])] 1)
      (is (empty? (found "команда")) "a field no longer named is no longer found")
      (is (not (re-find #"картой" (text-of "svc"))) "nor embedded"))
    (testing "a title outranks a search field outranks the rest"
      (graphs/append! g [(ev "e3" [:graph-set {:search-fields ["owner"]}]
                             [:node-set "a" {:title "Сверка"}]
                             [:node-set "b" {:title "Другое" :properties {"owner" "сверка"}}]
                             [:node-set "c" {:title "Третье" :definition "здесь сверка в описании"}])] 2)
      (is (= ["a" "b" "c"] (vec (filter #{"a" "b" "c"} (map first (graphs/search g "сверка" 20 "verbatim")))))))
    (is (= :invalid-schema (:error (:error (graphs/append! g [(ev "e4" [:graph-set {:search-fields "owner"}])] 3))))
        "search fields are a list of names")))
