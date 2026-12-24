(ns loretile.server.processes-test
  "What a case's card says ends the case (loretile.server.processes `ending`,
   `with-case`): a way straight to a last step ends it — one hop; a step with a
   deadline way on is no last step; a card whose own run is not written yet gets
   no other step's ends."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.processes :as processes]))

;; approve → book (automatic) → done (last); reject → notify (automatic, a deadline way on to chase) → chase (a person's);
;; ask → collect (a person's) → …; park → wait (only a deadline way on, to done)
(def d {:steps (mapv (fn [[id kind]] {:id id :kind kind})
                     [["approve" "HumanStep"] ["book" "CallStep"] ["done" "PutStep"] ["notify" "PutStep"] ["chase" "HumanStep"]
                      ["collect" "HumanStep"] ["wait" "TakeStep"] ["close" "AIStep"]])
        :edges [{:from "approve" :to "book" :kind "next" :outcomes ["approve"]}
                {:from "book" :to "done" :kind "next" :outcomes []}
                {:from "approve" :to "notify" :kind "next" :outcomes ["reject"]}
                {:from "notify" :to "chase" :kind "deadline" :outcomes []}
                {:from "approve" :to "collect" :kind "next" :outcomes ["ask"]}
                {:from "collect" :to "approve" :kind "next" :outcomes []}
                {:from "approve" :to "wait" :kind "next" :outcomes ["park"]}
                {:from "wait" :to "done" :kind "deadline" :outcomes []}
                {:from "approve" :to "close" :kind "next" :outcomes ["drop"]}]})

(defn- out [runs] (fn [id rel] (when (= rel "run-of") (when-let [s (runs id)] [{:from id :to s}]))))

(deftest an-outcome-ends-the-case-when-its-way-reaches-a-last-step
  (let [o (out {"run-1" "approve"})]
    (is (= #{"drop"} (set (#'processes/ending o d "run-1")))
        "drop: straight to a last step; park and reject: a step with only a deadline way on is no end; approve: a step on (one hop); ask: a person")))

(deftest a-card-gets-only-its-own-steps-ends
  (let [cs {:concepts {"case" {} "run-1" {}}}
        o (fn [id rel] (case rel "run-of" (when (= id "run-1") [{:from id :to "approve"}]) "current" (when (= id "case") [{:from id :to "run-1"}]) nil))
        g (fn [_] {:kg cs :out o :d d})]
    (testing "its context-ref a run written: that run's step and ends"
      (is (= ["approve" #{"drop"}] ((juxt :step (comp set :ends)) (processes/with-case g {:graph "x" :node "case" :context-ref "run-1"})))))
    (testing "its context-ref a run not written yet: no step, no ends — never the current step's"
      (is (= [nil []] ((juxt :step :ends) (processes/with-case g {:graph "x" :node "case" :context-ref "run-2"})))))
    (testing "no context-ref: the case's current step to say where it waits, still no ends"
      (is (= ["approve" []] ((juxt :step :ends) (processes/with-case g {:graph "x" :node "case"})))))))

(deftest my-tasks-reads-each-cases-graph-once
  (let [built (atom 0)
        cs {:concepts {"case" {} "run-1" {}}}
        o (fn [id rel] (when (and (= rel "run-of") (= id "run-1")) [{:from id :to "approve"}]))]
    (with-redefs [processes/case-graph (fn [_] (swap! built inc) (Thread/sleep 2) {:kg cs :out o :d d})]
      (let [t0 (System/nanoTime)
            xs (processes/with-cases (vec (for [i (range 200)] {:id (str "c" i) :graph (str "g" (mod i 2)) :node "case" :context-ref "run-1"})))
            ms (/ (- (System/nanoTime) t0) 1e6)]
        (println (format "with-cases over 200 cards of 2 cases graphs: %d graph reads, %.1f ms" @built ms))
        (is (= 2 @built) "one read per cases graph, not per card")
        (is (every? #(= #{"drop"} (set (:ends %))) xs))))))
