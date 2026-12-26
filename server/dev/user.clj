(ns user
  "The REPL's helpers (`make repl`; from a shell: python3 server/repl_eval.py '(t …)')."
  (:require [clojure.string :as str]
            [clojure.test :as test]))

(defn fresh
  "Every loretile namespace loaded anew from the files, with whatever was
   edited: its open databases, caches and locks with it (`defonce` too), so a
   test finds the empty server it expects. Libraries stay as they are."
  [& nss]
  (let [ours (filter #(str/starts-with? (name %) "loretile.") (loaded-libs))]
    (dosync (alter @#'clojure.core/*loaded-libs* #(reduce disj % ours)))
    (run! remove-ns ours)
    (apply require nss)))

(defn t
  "Test namespaces, or single tests, on fresh code: (t 'loretile.server.access-test),
   (t 'loretile.server.access-test/roles-and-their-order). true when all passed."
  [& xs]
  (apply fresh (distinct (map #(symbol (or (namespace %) (name %))) xs)))
  (let [[tests nss] ((juxt filter remove) namespace xs)
        counts (cons (binding [test/*report-counters* (ref test/*initial-report-counters*)]
                       (test/test-vars (map #(or (resolve %) (throw (ex-info (str "no such test: " %) {}))) tests))
                       @test/*report-counters*)
                     (when (seq nss) [(apply test/run-tests nss)]))
        sum (apply merge-with + (map #(select-keys % [:test :pass :fail :error]) counts))]
    (println sum)
    (zero? (+ (:fail sum 0) (:error sum 0)))))
