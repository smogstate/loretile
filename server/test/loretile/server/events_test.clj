(ns loretile.server.events-test
  "The event store behind its protocol (loretile.server.events): every store
   keeps this contract; SQLite is the one there is."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.events :as events]
            [loretile.server.projection :as proj])
  (:import (java.io File)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(defn- temp-dir ^File [] (.toFile (Files/createTempDirectory "loretile-events" (make-array FileAttribute 0))))

(defn- sqlite-store [] (events/sqlite (proj/open (str (temp-dir) "/loretile.sqlite3"))))

(defn- ev [id & [text]]
  {:ev/id id :ev/ns "g" :ev/actor "t" :ev/ts 1 :ev/type :change
   :ops [[:node-set id {:title (or text (str "Узел " id))}]]})

(defn- contract [st]
  (testing "batches come back in order, events as written"
    (events/write-batch! st "g-1" 1 [(ev "a") (ev "b")])
    (events/write-batch! st "g-1" 2 [(ev "c")])
    (events/write-batch! st "g-2" 1 [(ev "x")])
    (is (= [[1 [(ev "a") (ev "b")]] [2 [(ev "c")]]] (events/batches st "g-1")))
    (is (= ["g-1" "g-2"] (events/graph-ids st)))
    (is (= [] (events/batches st "nobody"))))
  (testing "a batch number is taken once — a second writer fails loudly"
    (is (thrown? Exception (events/write-batch! st "g-1" 2 [(ev "d")])))
    (is (= [[2 [(ev "c")]]] (rest (events/batches st "g-1")))))
  (testing "changesets: stored once, listed, read back; never a graph id"
    (events/put-changeset! st "cs-1" "---\ngraph: g-1\n---\n# Правка")
    (is (= ["cs-1"] (events/changeset-ids st)))
    (is (= "---\ngraph: g-1\n---\n# Правка" (events/changeset st "cs-1")))
    (is (nil? (events/changeset st "nope")))
    (is (thrown? Exception (events/put-changeset! st "cs-1" "again")))
    (is (= ["g-1" "g-2"] (events/graph-ids st))))
  (testing "a deleted graph is gone with the changesets named, the others stay"
    (events/put-changeset! st "cs-2" "---\ngraph: g-2\n---\nx")
    (events/delete-graph! st "g-2" ["cs-2"])
    (is (= [] (events/batches st "g-2")))
    (is (= ["g-1"] (events/graph-ids st)))
    (is (nil? (events/changeset st "cs-2")))
    (is (some? (events/changeset st "cs-1")))
    (is (= #{"g-2"} (events/deleted-ids st)) "its id is kept as deleted"))
  (testing "a big batch (many items' worth, non-ASCII) comes back whole"
    (let [big (mapv #(ev (str "n" %) (apply str "Длинный текст " % " " (repeat 400 "ж"))) (range 1200))]
      (events/write-batch! st "big" 1 big)
      (is (= [[1 big]] (events/batches st "big"))))))

(deftest sqlite-store-keeps-the-contract (contract (sqlite-store)))

(deftest events-are-found-without-holding-them
  ;; wiki/Big-Graphs.md slice 2: the server keeps no events in memory — a
  ;; resend is told by `event_ids`, later batches are read, the list by `summary`
  (let [st (sqlite-store)]
    (events/write-batch! st "g" 1 [(assoc (ev "a") :ev/request "h1") (ev "b")] {:id "g" :events 2 :title "Г"})
    (events/write-batch! st "g" 2 [(ev "c")] {:id "g" :events 3 :title "Г2"})
    (is (= {"a" "h1" "c" nil} (events/known st "g" ["a" "c" "zz"])) "the ids held, with a request's hash")
    (is (= {} (events/known st "other" ["a"])) "per graph")
    (is (= [2] (map first (events/batches-after st "g" 1))) "the batches after one")
    (is (= {:seq 2 :meta {:id "g" :events 3 :title "Г2"}} (events/summary st "g")) "the summary after the last batch")
    (events/delete-graph! st "g" [])
    (is (and (= {} (events/known st "g" ["a"])) (nil? (events/summary st "g"))) "a deleted graph leaves no ids, no summary")))

(deftest a-file-from-before-the-id-index-gets-it-once
  (let [path (str (temp-dir) "/loretile.sqlite3")
        db (proj/open path)]
    ;; events stored the old way: the table alone
    (proj/exec! db "CREATE TABLE IF NOT EXISTS events (graph TEXT, batch INTEGER, body TEXT, PRIMARY KEY (graph, batch))")
    (proj/exec! db "INSERT INTO events VALUES (?,?,?)" "g" 1 (str (pr-str (ev "a")) "\n" (pr-str (ev "b")) "\n"))
    ;; a batch that does not read back, of another graph, is passed over (2026-12-26: the store never opened again)
    (proj/exec! db "INSERT INTO events VALUES (?,?,?)" "bad" 1 "{:ev/id \"z\" :ops [[:edge-set \"x\" :works in \"y\" {:a 1 :b}]]}\n")
    (let [st (events/sqlite db)]
      (is (= #{"a" "b"} (set (keys (events/known st "g" ["a" "b" "c"])))) "the ids of the stored events are indexed when the store opens")
      (is (= "bad" (:unreadable (ex-data (is (thrown? clojure.lang.ExceptionInfo (events/batches st "bad"))))))
          "asked itself, the graph says it cannot be read")
      ;; «works 5», «works in»: the text parses, the op is another one
      (doseq [[i rel] (map-indexed vector ["works 5" "works in" "works \"x\""])
              :let [g (str "apart" i)]]
        (events/write-batch! st g 1 [(assoc (ev "z") :ops [[:edge-set "x" (keyword rel) "y" {}]])])
        (is (= g (:unreadable (ex-data (is (thrown? clojure.lang.ExceptionInfo (events/batches st g)))))) rel))
      (testing "a word standing where a value stands spoils nothing: what the build before read is read"
        (let [e (assoc (ev "w") :note 'foo :ops [[:graph-set {:title 'foo}] [:node-set "a" {:title "A" :tags ['x]}] [:edge-set "a" :to "a" {:i18n '{foo bar}}]
                                                 [:edge-remove "a" :to "a"] [:node-remove "a"]])]
          (events/write-batch! st "words" 1 [e])
          (is (= [[1 [e]]] (events/batches st "words"))))))))
