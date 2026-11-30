(ns loretile.server.graphs-test
  "Graphs kept by the server (loretile.server.graphs), through its API."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs])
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

(deftest graph-ids-from-before-urns-move-once
  (let [st (graphs/event-store)
        bind {:ev/id "b" :ev/ns "g-data" :ev/actor "t" :ev/ts 1 :ev/type :change
              :ops [[:graph-set {:ontology "o-shop" :ontology-copy {:id "o-shop" :title "Магазин"} :title "Данные"}]]}]
    (events/write-batch! st "o-shop" 1 [(ev "o1" "o-shop")])
    (events/write-batch! st "g-data" 1 [bind (ev "d1" "g-data")])
    (events/write-batch! st "demo-sql" 1 [(ev "s1" "demo")])
    (events/delete-graph! st "g-gone" [])
    (events/put-changeset! st "cs-urn" "---\ngraph: g-data\ntitle: Правка\n---\nтекст")
    (is (= {"o-shop" "urn:loretile:graph:o-shop" "g-data" "urn:loretile:graph:g-data"
            "demo-sql" "urn:loretile:demo:sql" "g-gone" "urn:loretile:graph:g-gone"}
           (graphs/migrate-ids!)))
    (let [ids (set (events/graph-ids st))]
      (is (ids "urn:loretile:graph:g-data"))
      (is (ids "urn:loretile:demo:sql"))
      (is (not-any? #{"g-data" "o-shop" "demo-sql"} ids) "no old id left"))
    (testing "the events point at the new ids: :ev/ns, the bound ontology, its copy"
      (let [[[_ [b d]]] (events/batches st "urn:loretile:graph:g-data")
            a (second (first (:ops b)))]
        (is (= "urn:loretile:graph:g-data" (:ev/ns b) (:ev/ns d)))
        (is (= "urn:loretile:graph:o-shop" (:ontology a) (get-in a [:ontology-copy :id])))
        (is (= "Данные" (:title a)) "everything else as it was")
        (is (= "demo" (:ev/ns (first (second (first (events/batches st "urn:loretile:demo:sql"))))))
            "an :ev/ns that is no graph id stays")))
    (testing "the server lists the binding under the new ids"
      (is (= "urn:loretile:graph:o-shop" (:ontology (some #(when (= "urn:loretile:graph:g-data" (:id %)) %) (graphs/list-graphs))))))
    (is (graphs/deleted? "urn:loretile:graph:g-gone") "a deleted id stays deleted under its URN")
    (is (= "urn:loretile:graph:g-data" (:graph (graphs/changeset "cs-urn"))) "a changeset follows its graph")
    (is (= {} (graphs/migrate-ids!)) "once: a second start moves nothing")))
