(ns loretile.server.cache-test
  "The caches' one memory budget (loretile.server.cache)."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.cache :as cache]))

(deftest the-cache-drops-the-least-recently-used-past-its-budget
  (with-redefs [cache/budget (constantly 1000)]
    (cache/forget! #(= :t (first %)))
    (cache/keep! [:t "g" 1] :a 400)
    (cache/keep! [:t "g" 2] :b 400)
    (is (= :a (cache/fetch [:t "g" 1])) "1 used after 2")
    (cache/keep! [:t "g" 3] :c 400)
    (is (nil? (cache/fetch [:t "g" 2])) "past the budget, the least recently used went")
    (is (= [:a :c] [(cache/fetch [:t "g" 1]) (cache/fetch [:t "g" 3])]) "the rest stay")
    (is (<= (:bytes (cache/held)) 1000))
    (testing "a value bigger than the whole budget is answered, not kept"
      (is (= :d (cache/keep! [:t "g" 4] :d 2000)))
      (is (nil? (cache/fetch [:t "g" 4])))
      (is (= :a (cache/fetch [:t "g" 1])) "and drops nothing"))
    (testing "an edit keeps the entry; a graph's entries go together"
      (cache/edit! [:t "g" 1] (constantly :a2))
      (is (= :a2 (cache/fetch [:t "g" 1])))
      (cache/keep! [:t "h" 1] :h 10)
      (cache/forget-graph! "g")
      (is (= [nil nil :h] (map cache/fetch [[:t "g" 1] [:t "g" 3] [:t "h" 1]]))))))
