(ns loretile.server.graphs-test
  "Graphs kept by the server (loretile.server.graphs), through its API."
  (:require [clojure.test :refer [deftest is]]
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

(defn- ev [id]
  {:ev/id id :ev/ns "g" :ev/actor "t" :ev/ts 1 :ev/type :change
   :ops [[:node-set id {:title (str "Узел " id)}]]})

(deftest a-deleted-graph-is-not-brought-back-by-an-edit-in-flight
  ;; the route checks `deleted?` before the lock; an edit that passed it while
  ;; `delete!` ran reaches `append!` after the delete — and must not land
  (is (= 1 (:seq (graphs/append! "doomed" [(ev "a")] 0))))
  (is (= {:deleted "doomed"} (graphs/delete! "doomed")))
  (is (= 410 (:status (graphs/append! "doomed" [(ev "b")] 1))))
  (is (= [] (events/batches (graphs/event-store) "doomed")))
  (is (not-any? #{"doomed"} (map :id (graphs/list-graphs)))))
