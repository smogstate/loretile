(ns loretile.server.graphs-test
  "Graphs kept by the server (loretile.server.graphs), through its API."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.fold]
            [loretile.graph-store]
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

(deftest a-graph-stored-before-summaries-is-listed-and-written
  ;; a site's database from an earlier release: events but no summary — the
  ;; list reads its events once, makes the summary, and writes go on from it
  (let [st (graphs/event-store)
        gid "urn:test:old"]
    (events/write-batch! st gid 1 [(assoc-in (ev "a" gid) [:ops 0] [:graph-set {:title "Старый"}]) (ev "b" gid)])
    (is (nil? (events/summary st gid)) "stored the old way: no summary")
    (is (= {:id gid :title "Старый" :events 2 :seq 1}
           (select-keys (some #(when (= gid (:id %)) %) (graphs/list-graphs)) [:id :title :events :seq]))
        "listed with its title and count, read off its events")
    (is (= 1 (:seq (events/summary st gid))) "and the summary is kept")
    (is (= 2 (:seq (graphs/append! gid [(ev "c" gid)] 1))) "a write goes on from it")
    (is (= 3 (:events (:meta (events/summary st gid)))))
    (is (= {:stored 0} (select-keys (graphs/append! gid [(ev "b" gid)] 2) [:stored])) "an event already stored is told without the events in memory")))

(deftest the-graph-read-after-writes-is-the-fold-of-its-events
  ;; kg-of keeps the graph it built and applies only the rows changed since
  ;; (wiki/Big-Graphs.md slice 2) — it must stay the fold of every event
  (let [gid "urn:test:kept"
        comparable #(into {} (remove (fn [[k v]] (or (nil? v) (#{:loretile.fold/eidx :loretile.fold/nbr} k)))) %)]
    (graphs/append! gid [(ev "a" gid) (ev "b" gid)] 0)
    (graphs/kg-of gid)                                   ; built whole, kept
    (graphs/append! gid [(assoc (ev "c" gid) :ops [[:node-set "c" {:title "C"}] [:edge-set "c" :requires "a" {}]])] 1)
    (graphs/append! gid [(assoc (ev "d" gid) :ops [[:node-remove "b"]])] 2)
    (let [k (:kg (graphs/kg-of gid))
          whole (loretile.fold/kg (mapcat second (events/batches (graphs/event-store) gid)))]
      (is (= (comparable whole) (comparable k)) "after two writes, the kept graph is the fold")
      (is (= #{"a" "c"} (set (keys (:concepts k)))))
      (is (= [["c" :requires "a"]] (map (juxt :from :type :to) (:edges k)))))))

(defn- wait-until
  "Polls `f` until it is truthy, at most 30 s → its last value."
  [f]
  (loop [i 0] (or (f) (when (< i 600) (Thread/sleep 50) (recur (inc i))))))

(defn- mark-stale!
  "Graph `gid`'s rows as another fold left them: one node's row gone (so a
   rebuild is seen), the head's fold another."
  [db gid id]
  (proj/exec! db "DELETE FROM nodes_fts WHERE rowid IN (SELECT rowid FROM nodes WHERE graph=? AND id=?)" gid id)
  (proj/exec! db "DELETE FROM nodes WHERE graph=? AND id=?" gid id)
  (proj/exec! db "UPDATE heads SET fold='an-old-fold' WHERE graph=?" gid))

(deftest rows-of-another-fold-answer-while-they-are-rebuilt-aside
  ;; wiki/Big-Graphs.md slice 6: a release that changes the fold no longer
  ;; makes the first request wait for the rebuild — the old rows answer, the new
  ;; ones are built aside, writes meanwhile are carried over, then swapped in
  (let [gid "urn:test:refold"
        db @graphs/db
        comparable #(into {} (remove (fn [[k v]] (or (nil? v) (#{:loretile.fold/eidx :loretile.fold/nbr} k)))) %)]
    (graphs/append! gid (mapv #(ev (str "n" %) gid) (range 50)) 0)
    (mark-stale! db gid "n0")
    (is (proj/stale-fold? db gid 50))
    (is (some? (graphs/structure gid)) "a read answers from the old rows")
    (graphs/append! gid [(ev "late" gid)] 1)
    ;; a write keeps the old fold on the head: only the swap sets this one's
    (is (wait-until #(= @proj/fold-hash (:fold (proj/head db gid)))) "rebuilt by this fold")
    (is (= (comparable (loretile.fold/kg (mapcat second (events/batches (graphs/event-store) gid))))
           (comparable (loretile.graph-store/rows->kg (proj/dump db gid))))
        "the rows are the fold of every event — the row lost and the write made meanwhile included")
    (is (empty? (proj/rows db "SELECT 1 FROM nodes WHERE graph=?" (proj/aside-name gid))) "nothing left aside")))

(deftest a-graph-deleted-while-it-is-rebuilt-aside-stays-deleted
  ;; the rebuild built its rows aside, the graph was deleted before the swap:
  ;; swapped in, they would bring it back
  (let [gid "urn:test:refold-doomed"
        db @graphs/db
        aside (proj/aside-name gid)
        n-rows (fn [g] (ffirst (proj/rows db "SELECT (SELECT count(*) FROM nodes WHERE graph=?) + (SELECT count(*) FROM heads WHERE graph=?)" g g)))]
    (graphs/append! gid (mapv #(ev (str "n" %) gid) (range 50)) 0)
    (mark-stale! db gid "n0")
    ;; the graph's lock held: the rebuild builds aside, then waits for it to swap
    (locking (#'graphs/lock-of gid)
      (graphs/rebuild-later! gid)
      (is (wait-until #(= 50 (:seq (proj/head db aside)))) "built aside")
      (is (= {:deleted gid} (graphs/delete! gid))))
    (is (wait-until #(zero? (n-rows aside))) "the rows built aside are dropped, not swapped in")
    (is (zero? (n-rows gid)) "the deleted graph has no rows")))
