(ns loretile.server.graphs-test
  "Graphs kept by the server (loretile.server.graphs), through its API."
  (:require [clojure.data.json :as json]
            [clojure.java.io :as io]
            [clojure.edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.fold]
            [loretile.graph-store]
            [loretile.ops :as ops]
            [loretile.query]
            [loretile.schema]
            [loretile.server.cache :as cache]
            [loretile.server.config :as config]
            [loretile.server.conversation-store :as conversation-store]
            [loretile.server.conversations :as conversations]
            [loretile.server.demos]
            [loretile.server.events :as events]
            [loretile.server.galaxies :as galaxies]
            [loretile.server.graphs :as graphs]
            [loretile.server.home :as home]
            [loretile.server.kpi :as kpi]
            [loretile.server.main :as main]
            [loretile.server.migrate :as migrate]
            [loretile.server.patch :as patch]
            [loretile.server.projection :as proj]
            [loretile.server.scenes]
            [loretile.server.test-model :as tm]
            [loretile.server.versions])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; graphs.clj opens its database once per process, from the config
(reset! config/current
        (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-graphs" (make-array FileAttribute 0))
                                          "/loretile.sqlite3")}}
                      {}))

;; every event binds its graph to the Learning model (a copy: the same each time)
(defn- ev [id & [ns]]
  {:ev/id id :ev/ns (or ns "g") :ev/actor "t" :ev/ts 1 :ev/type :change
   :ops [tm/bind [:node-set id {:title (str "Узел " id) :kind :Concept}]]})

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
        ;; Sections: a type that declares no field takes any property
        ev (fn [id & ops] (update (tm/kinded {:ev/id id :ev/ns g :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)}) :ops
                                  (partial mapv (fn [[op _ b :as o]] (if (= :Concept (:kind b)) (assoc-in o [2 :kind] :Section) o)))))
        text-of (fn [id] (ffirst (proj/rows @graphs/db "SELECT text FROM nodes WHERE graph=? AND id=? AND to_seq IS NULL" g id)))
        found (fn [q] (set (map first (graphs/search g q 20 "verbatim"))))]
    (is (= 1 (:seq (graphs/append! g [(ev "e1" tm/bind [:graph-set {:title "Поля" :search-fields ["owner"] :embed-fields ["about"]}]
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

(deftest the-ontology-says-what-is-searched
  ;; 2026-12-20: a typed graph's search fields come from its ontology (typing/search-fields) —
  ;; the graph names none; a new copy that changes them re-indexes it in the same write
  (let [g "urn:test:fields:typed"
        onto (fn [about-search]
               (loretile.fold/kg [{:ev/id "o1" :ev/ns "o" :ev/actor "t" :ev/ts 1 :ev/type :change
                                   :ops [[:graph-set {:ontology "ontology" :title "Сервисы"}]
                                         [:node-set "Service" {:title "Service" :properties {"identity" "code"
                                                                                             "fields" {"code" {"value" "text" "required" true}
                                                                                                       "about" {"value" "text" "search" about-search}
                                                                                                       "replicas" {"value" "integer"}}}}]]}]))
        copy #(loretile.fold/ontology-copy-op (onto %) "urn:test:fields:onto" "v1")
        ev (fn [id & ops] {:ev/id id :ev/ns g :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)})
        text-of (fn [id] (ffirst (proj/rows @graphs/db "SELECT text FROM nodes WHERE graph=? AND id=? AND to_seq IS NULL" g id)))
        found (fn [q] (set (map first (graphs/search g q 20 "verbatim"))))]
    (is (nil? (:error (graphs/append! g [(ev "t1" [:graph-set {:title "Парк"}] (copy "meaning")
                                            [:node-set "pay" {:title "Платежи" :kind :Service
                                                              :properties {"code" "SVC-PAY-7" "about" "принимает оплату картой" "replicas" 3}}])]
                                      0))))
    (is (contains? (found "SVC-PAY-7") "pay") "the key: found by its words, no graph setting")
    (is (contains? (found "картой") "pay") "a field found by meaning is words too")
    (is (re-find #"принимает оплату картой" (text-of "pay")) "and goes into the text its vector is made of")
    (is (not (re-find #"SVC-PAY-7" (text-of "pay"))) "a code is never embedded")
    (testing "«ё» and «е» are one letter to search (the exploratory test 2026-12-20: «платеж» found no «Платёжный»)"
      (graphs/append! g [(ev "t1b" [:node-set "yo" {:title "Платёжный шлюз" :kind :Service :properties {"code" "SVC-YO"}}])] 1)
      (is (contains? (found "платежный") "yo") "«е» finds «ё»")
      (is (contains? (found "платёжи") "pay") "«ё» finds «е»: «Платежи»")
      (is (= "Платёжный шлюз" (ffirst (proj/rows @graphs/db "SELECT title FROM nodes WHERE graph=? AND id='yo' AND to_seq IS NULL" g)))
          "the title shown stays as written"))
    (testing "the ontology says «none» now: the new copy re-indexes the graph in the same write"
      (graphs/append! g [(ev "t2" (copy "none"))] 2)
      (is (empty? (found "картой")) "no longer found")
      (is (not (re-find #"картой" (text-of "pay"))) "nor embedded")
      (is (contains? (found "SVC-PAY-7") "pay") "the key still is"))))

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
    (graphs/append! gid [(assoc (ev "c" gid) :ops [[:node-set "c" {:title "C" :kind :Concept}] [:edge-set "c" :requires "a" {}]])] 1)
    (graphs/append! gid [(assoc (ev "d" gid) :ops [[:node-remove "b"]])] 2)
    (let [k (:kg (graphs/kg-of gid))
          whole (loretile.fold/kg (mapcat second (events/batches (graphs/event-store) gid)))]
      (is (= (comparable whole) (comparable k)) "after two writes, the kept graph is the fold")
      (is (= #{"a" "c"} (set (keys (:concepts k)))))
      (is (= [["c" :requires "a"]] (map (juxt :from :type :to) (:edges k)))))))

(deftest a-card-made-against-an-older-graph-is-refused
  ;; a card's change carries the event count its rows stood at when it was
  ;; proposed (:ev/base, ops/based): the guard refuses it — a write and a
  ;; validation alike — when a node or link it writes says something else
  ;; since; never for a review mark, a node it makes, or a change with no base
  (let [g "urn:test:stale-base"
        e (fn [id base & ops] (ops/based {:ev/id id :ev/ns g :ev/actor "a-ann" :ev/ts 1 :ev/type :change :ops (vec ops)} base))
        refused (fn [x] (:error (graphs/append! g [x] nil)))]
    (is (nil? (refused (e "e1" nil tm/bind [:node-set "x" {:title "X" :kind :Concept :definition "one"}]
                          [:node-set "y" {:title "Y" :kind :Concept}] [:edge-set "x" :requires "y" {}]))))
    ;; event 1: the cards are proposed; then x is edited (2), y reviewed (3)
    (is (nil? (refused (e "e2" nil [:node-set "x" {:definition "two"}]))))
    (is (nil? (refused (assoc (e "e3" nil [:node-set "y" {:reviewed true}]) :ev/actor "a-rev"))))
    (testing "a card on x proposed at 1 is refused: x says something else since"
      (is (= {:error :stale-base :detail "x"} (refused (e "c1" 1 [:node-set "x" {:definition "card"}]))))
      (is (= [:stale-base] (map :error (:problems (graphs/with-reader g #(loretile.fold/every-problem % (e "c1" 1 [:node-set "x" {:definition "card"}]) [])))))
          "validation lists it"))
    (testing "made again on the current base, it goes through"
      (is (nil? (refused (e "c2" 3 [:node-set "x" {:definition "card"}]))))
      (is (= "card" (graphs/with-reader g #(:definition (second (loretile.fold/node % "x")))))))
    (testing "a review mark is no change, a node the card makes is not judged, no base judges nothing"
      (is (nil? (refused (e "c3" 1 [:node-set "y" {:definition "why"}]))))
      (is (nil? (refused (e "c4" 1 [:node-set "z" {:title "Z" :kind :Concept}]))))
      (is (nil? (refused (e "c5" nil [:node-set "x" {:definition "popup"}])))))
    (testing "a link removed since: a card on it is stale"
      (is (nil? (refused (e "e6" nil [:edge-remove "x" :requires "y"]))))
      (is (= {:error :stale-base :detail ["x" :requires "y"]} (refused (e "c6" 1 [:edge-set "x" :requires "y" {:justification "j"}])))))))

(defn- wait-until
  "Polls `f` until it is truthy, at most 30 s → its last value."
  [f]
  (loop [i 0] (or (f) (when (< i 600) (Thread/sleep 50) (recur (inc i))))))

(defn- mark-stale!
  "Graph `gid`'s rows as an older projection version left them: one node's
   row gone (so a rebuild is seen), the head's version another."
  [db gid id]
  (proj/exec! db "DELETE FROM nodes_fts WHERE rowid IN (SELECT rowid FROM nodes WHERE graph=? AND id=?)" gid id)
  (proj/exec! db "DELETE FROM nodes WHERE graph=? AND id=?" gid id)
  (proj/exec! db "UPDATE heads SET fold='0' WHERE graph=?" gid))

(deftest rows-of-this-version-are-not-rebuilt
  ;; the version is bumped by hand, not hashed off the sources: a release that
  ;; only changed a comment or a docstring of the fold finds every head current
  (let [gid "urn:test:current"
        db @graphs/db]
    (graphs/append! gid (mapv #(ev (str "n" %) gid) (range 5)) 0)
    (is (= (str proj/projection-version) (:fold (proj/head db gid))) "stamped with the version")
    (is (not (proj/stale-version? db gid 5)))
    (is (not-any? #{gid} (proj/graphs-of-another-version db)) "start finds nothing to rebuild")
    (graphs/structure gid)
    (is (not-any? #{gid} (proj/rebuilds-left db)) "and a read queues nothing")))

(deftest rows-of-another-version-answer-while-they-are-rebuilt-aside
  ;; wiki/Big-Graphs.md slice 6: a release that changes the fold no longer
  ;; makes the first request wait for the rebuild — the old rows answer, the new
  ;; ones are built aside, writes meanwhile are carried over, then swapped in
  (let [gid "urn:test:refold"
        db @graphs/db
        comparable #(into {} (remove (fn [[k v]] (or (nil? v) (#{:loretile.fold/eidx :loretile.fold/nbr} k)))) %)]
    (graphs/append! gid (mapv #(ev (str "n" %) gid) (range 50)) 0)
    (mark-stale! db gid "n0")
    (is (proj/stale-version? db gid 50))
    (is (some? (graphs/structure gid)) "a read answers from the old rows")
    (graphs/append! gid [(ev "late" gid)] 1)
    ;; a write keeps the old version on the head: only the swap sets this one's
    (is (wait-until #(= (str proj/projection-version) (:fold (proj/head db gid)))) "rebuilt to this version")
    (is (wait-until #(not-any? #{gid} (proj/rebuilds-left db))) "the rebuild noted in the database is over")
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

(deftest a-rebuild-a-crash-left-is-taken-up-at-start
  ;; the process died while graph X was rebuilt aside: its rebuild is noted in
  ;; the database, its aside rows half built. The next start takes it up again
  ;; from a clean slate and swaps it in
  (let [gid "urn:test:crashed"
        db @graphs/db
        aside (proj/aside-name gid)
        evs (fn [] (mapcat second (events/batches (graphs/event-store) gid)))
        comparable #(into {} (remove (fn [[k v]] (or (nil? v) (#{:loretile.fold/eidx :loretile.fold/nbr} k)))) %)]
    (graphs/append! gid (mapv #(ev (str "n" %) gid) (range 50)) 0)
    (mark-stale! db gid "n0")
    (proj/exec! db "UPDATE heads SET fold=? WHERE graph=?" (str proj/projection-version) gid) ; current, yet lost a row
    (proj/rebuild-aside! db gid (take 20 (evs)))            ; half built when it died
    (proj/exec! db "UPDATE nodes SET title='половина' WHERE graph=?" aside)
    (proj/rebuild-queued! db gid)                           ; …and noted, as `rebuild-later!` does
    (is (some #{gid} (proj/rebuilds-left db)))
    (is (not-any? #{gid} (proj/graphs-of-another-version db)) "only the note tells it apart")
    (graphs/rebuild-stale!)                                 ; the start
    (is (wait-until #(not-any? #{gid} (proj/rebuilds-left db))) "taken up and over")
    (is (= (comparable (loretile.fold/kg (evs))) (comparable (loretile.graph-store/rows->kg (proj/dump db gid))))
        "the rows are the fold of every event — the half-built ones did not leak in")
    (is (empty? (proj/rows db "SELECT 1 FROM nodes WHERE graph=?" aside)) "nothing left aside")))

(deftest an-evicted-cache-is-rebuilt-to-the-same-answer
  ;; every cache under the budget holds only what the tables hold: dropped, the
  ;; next use builds the same answer
  (let [gid "urn:test:evicted"
        e (fn [id & ops] (tm/kinded {:ev/id id :ev/ns gid :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)}))
        comparable #(into {} (remove (fn [[k v]] (or (nil? v) (#{:loretile.fold/eidx :loretile.fold/nbr} k)))) %)
        db @graphs/db]
    (graphs/append! gid [(e "e1" tm/bind [:node-set "a" {:title "Альфа"}] [:node-set "b" {:title "Бета"}] [:edge-set "b" :requires "a" {}])] 0)
    (proj/put-vectors! db "m" (for [[h i] (map vector (map first (proj/rows db "SELECT text_hash FROM nodes WHERE graph=? AND to_seq IS NULL ORDER BY id" gid)) (range))]
                                [h (if (zero? i) [1.0 0.0] [0.0 1.0])]))
    (let [semantic #(proj/search db gid {:vec [1.0 0.1] :model "m" :mode "semantic" :limit 2})
          before [(comparable (:kg (graphs/kg-of gid))) (graphs/report gid) (semantic)]]
      (is (= "a" (ffirst (last before))) "the matrix answers")
      (cache/forget! (constantly true))
      (is (= before [(comparable (:kg (graphs/kg-of gid))) (graphs/report gid) (semantic)]) "dropped and built again: the same")
      (with-redefs [cache/budget (constantly 0)]
        (is (= before [(comparable (:kg (graphs/kg-of gid))) (graphs/report gid) (semantic)]) "nothing kept at all: the same")))
    (testing "the cycle check, its relation dropped by the budget, still refuses a cycle"
      (graphs/append! gid [(e "e2" [:node-set "c" {:title "Гамма"}] [:edge-set "c" :requires "b" {}])] 1)
      (with-redefs [cache/budget (constantly 0)]
        (is (some? (:error (graphs/append! gid [(e "e3" [:edge-set "a" :requires "c" {}])] 2)))))
      (is (some? (:error (graphs/append! gid [(e "e3" [:edge-set "a" :requires "c" {}])] 2))) "and kept again, too"))))

(deftest the-feed-in-pages-adds-up-to-the-whole
  ;; POST /api/changes from `since: 0` on a big graph is read in pages, each the
  ;; rows as they stood after the event it reached — applied in order, they are
  ;; the graph as it stands
  (let [gid "urn:test:feed"
        e (fn [id & ops] (tm/kinded {:ev/id id :ev/ns gid :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)}))
        evs [(e "f1" tm/bind [:node-set "a" {:title "A"}] [:node-set "b" {:title "B"}] [:node-set "c" {:title "C"}] [:edge-set "b" :requires "a" {}])
             (e "f2" [:node-set "d" {:title "D"}] [:node-set "a" {:title "A2"}])
             (e "f3" [:edge-remove "b" :requires "a"] [:node-remove "b"])
             (e "f4" [:node-set "e" {:title "E"}])
             (e "f5" [:node-set "b" {:title "B again"}] [:edge-set "c" :requires "d" {}])
             (e "f6" [:node-set "e" {:title "E2"}] [:node-remove "c"])]
        _ (doseq [[i ev] (map-indexed vector evs)] (is (nil? (:error (graphs/append! gid [ev] i)))))
        whole (patch/feed gid 0)
        apply-page (fn [st {:keys [nodes edges removed]}]
                     (as-> st st
                       (update st :nodes #(apply dissoc % (:nodes removed)))
                       (update st :edges #(apply dissoc % (map (juxt :from :relation :to) (:edges removed))))
                       (update st :nodes (fnil into {}) (map (juxt :id identity) nodes))
                       (update st :edges (fnil into {}) (map (juxt (juxt :from :relation :to) identity) edges))))
        pages (loop [since 0 out []]
                (let [p (patch/feed gid since 2)]
                  (if (or (not (:more p)) (> (count out) 20)) (conj out p) (recur (:head p) (conj out p)))))]
    (is (and (= 6 (:head whole)) (false? (:more whole)) (= "f6" (:lastId whole))) "one answer: the whole graph")
    (is (< 2 (count pages)) "in pages of 2")
    (is (apply < (map :head pages)) "each page reaches further")
    (is (= 1 (:head (first pages))) "an event bigger than the page comes whole, alone")
    (is (every? nil? (map :lastId (butlast pages))))
    (is (= "A" (:title (first (filter #(= "a" (:id %)) (:nodes (first pages)))))) "a page is the rows as they stood where it ends, not as they stand")
    (is (some #(some #{"b"} (get-in % [:removed :nodes])) pages) "a node removed then, and back since, is removed on that page")
    (is (= [6 false "f6"] ((juxt :head :more :lastId) (last pages))))
    (is (= (apply-page {} whole) (reduce apply-page {} pages)) "the pages, applied in order, are the whole")
    (is (= #{"a" "b" "d" "e"} (set (keys (:nodes (reduce apply-page {} pages))))))))

;; --- E17: the event-level feed (wiki/Flow.md § 8a) ---------------------------------

(deftest the-event-feed-says-each-event-who-wrote-it-and-what-it-set
  (let [o "urn:test:event-feed:onto" gid "urn:test:event-feed"
        w! (fn [actor m] (let [[st b] (patch/apply! (json/read-str (json/write-str m) :key-fn keyword) actor)] (is (= 200 st) (pr-str b)) b))
        _ (w! "a-anna" {:graph o :id "o1" :create {:title "Feed" :ontology "ontology"}
                        :nodes [{:id "Borrower" :type "type" :title "Borrower" :properties {:fields {:status {:value "text"} :limit {:value "integer"}}}}
                                {:id "Note" :type "type" :title "Note"}]})
        _ (w! "a-anna" {:graph gid :id "g1" :create {:title "Data" :ontology o}
                        :nodes [{:id "b1" :type "Borrower" :title "B1" :properties {:status "open" :limit 5}}]})
        _ (w! "flow" {:graph gid :id "g2" :nodes [{:id "b1" :properties {:status "closed"}}]})
        _ (w! "a-otto" {:graph gid :id "g3" :nodes [{:id "n1" :type "Note" :title "N"}]})
        _ (w! "a-otto" {:graph gid :id "g4" :remove {:nodes ["n1"]}})
        _ (w! "a-otto" {:graph gid :id "g5" :set {:title "renamed"}})
        all (patch/event-feed gid 0 nil)
        ev (fn [id] (first (filter #(= id (:id %)) (:events all))))]
    (is (= ["g1" "g2" "g3" "g4"] (map :id (:events all))) "an event that touches no node is not one")
    (is (= [5 false] ((juxt :head :more) all)))
    (is (= {:batch 2 :actor "flow" :nodes [{:id "b1" :type "Borrower" :set {"status" "closed"}}]}
           (select-keys (ev "g2") [:batch :actor :nodes])) "what it set, not the node as it stands")
    (is (integer? (:recorded (ev "g2"))) "when it was taken in")
    (is (= {"status" "open" "limit" 5} (:set (first (:nodes (ev "g1"))))))
    (is (= [{:id "n1" :type nil :removed true}] (:nodes (ev "g4"))))
    (testing "read on from the head; by type; in pages of whole batches"
      (is (= ["g3" "g4"] (map :id (:events (patch/event-feed gid 2 nil)))))
      (is (= ["g1" "g2"] (map :id (:events (patch/event-feed gid 0 ["Borrower"])))))
      (let [p (patch/event-feed gid 0 nil 1)] (is (= [1 true ["g1"]] [(:head p) (:more p) (map :id (:events p))]))))))

;; --- galaxies (wiki/Big-Graphs.md § Galaxies) --------------------------------------

(defn- planted
  "`groups` groups of `per` topics \"g<group>-<i>\": each topic linked to
   `inside` random topics of its group, `across` random links between groups,
   and one topic with no link."
  [groups per inside across seed]
  (let [r (java.util.Random. seed)
        id (fn [g i] (str "g" g "-" i))]
    {:ids (conj (vec (for [g (range groups) i (range per)] (id g i))) "lonely")
     :edges (doall (concat (for [g (range groups) i (range per) _ (range inside)] [(id g i) (id g (.nextInt r (int per)))])
                           (for [_ (range across)] [(id (.nextInt r (int groups)) (.nextInt r (int per))) (id (.nextInt r (int groups)) (.nextInt r (int per)))])))}))

(defn- group-of [id] (second (re-find #"^g(\d+)-" id)))

(deftest galaxies-recover-a-planted-partition
  (let [{:keys [ids edges]} (planted 8 60 4 40 1)
        build #(galaxies/build (galaxies/input %1 (repeat nil) %2) (fn [ids] (zipmap ids (map str/upper-case ids))))
        b (build ids edges)
        members (group-by #(galaxies/here b %) (butlast ids))]
    (is (= 8 (count (:galaxies b))) "one galaxy a group")
    (is (= 1 (:unlinked b)) "the topic with no link counted, in no galaxy")
    (is (nil? (galaxies/here b "lonely")))
    (is (= (set (map :id (:galaxies b))) (set (keys members))) "every linked topic is in a galaxy")
    (doseq [[g ms] members]
      (is (>= (apply max (vals (frequencies (map group-of ms)))) (* 0.9 (count ms))) (str g ": nine in ten of a galaxy from one group")))
    (is (every? #(= (:name %) (str/upper-case (:id %))) (:galaxies b)) "named by its top hub")
    (is (= (:id (first (:galaxies b))) (ffirst (:hubs (first (:galaxies b))))) "a galaxy's id is its top hub's")
    (testing "the same graph in another order: the same galaxies"
      (let [b2 (build (shuffle ids) (shuffle edges))]
        (is (= (map (juxt :id :size :hubs) (:galaxies b)) (map (juxt :id :size :hubs) (:galaxies b2))))
        (is (= (:bridges b) (:bridges b2)))))))

(deftest galaxies-count-their-bridges
  ;; two cliques of 12 joined by 3 links, two topics alone
  (let [a (mapv #(str "a" %) (range 12)) z (mapv #(str "z" %) (range 12))
        clique (fn [xs] (for [i (range (count xs)) j (range i)] [(xs i) (xs j)]))
        b (galaxies/build (galaxies/input (concat a z ["x" "y"]) (concat (repeat 12 "kind-a") (repeat 12 "kind-z"))
                                          (concat (clique a) (clique z) [["a0" "z0"] ["a1" "z0"] ["z5" "a7"] ["a2" "a3"]]))
                          (fn [ids] (zipmap ids ids)))
        ga (galaxies/here b "a3") gz (galaxies/here b "z3")]
    (is (= 2 (count (:galaxies b))))
    (is (= 2 (:unlinked b)))
    (is (and ga gz (not= ga gz)))
    (is (= [[3]] (map #(subvec % 2) (:bridges b))) "three links between the two; the second a2–a3 link is inside")
    (is (= #{ga gz} (set (take 2 (first (:bridges b))))))
    (is (= {"kind-a" 12} (:kinds (some #(when (= ga (:id %)) %) (:galaxies b)))))))

(deftest galaxies-through-the-api
  (let [gid "urn:test:galaxies"
        e (fn [id & ops] (tm/kinded {:ev/id id :ev/ns gid :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)}))
        topics (fn [p] (for [i (range 12)] [:node-set (str p i) {:title (str "Тема " p i) :kind :Procedure}]))
        ;; requires from the later to the earlier: no cycle
        clique (fn [p] (for [i (range 12) j (range i)] [:edge-set (str p i) :requires (str p j) {}]))]
    (is (= 1 (:seq (graphs/append! gid [(apply e "e1" (concat [tm/bind [:node-set "solo" {:title "Один"}]] (topics "a") (topics "b") (clique "a") (clique "b")
                                                              [[:edge-set "a11" :requires "b0" {}]]))] 0))))
    (let [r (graphs/galaxies gid "a5")
          state (second (#'graphs/galaxy-state gid))
          ga (galaxies/here state "a5")
          gb (galaxies/here state "b5")]
      (is (= #{:head :galaxies :bridges :unlinked :other :here} (set (keys r))))
      (is (= ga (:here r)))
      (is (= 2 (count (:galaxies r))))
      (is (= 1 (:unlinked r)) "solo")
      (is (= #{:id :name :size :hubs :kinds} (set (keys (first (:galaxies r))))))
      (is (= 10 (count (:hubs (first (:galaxies r))))) "ten hubs a galaxy")
      (is (= {"Procedure" 12} (:kinds (first (:galaxies r)))) "the types as the browser names them")
      (is (= [ga gb 1] (let [[x y c] (first (:bridges r))] (if (= x ga) [x y c] [y x c]))))
      (is (string? (json/write-str r)) "the answer goes out as JSON")
      (let [g (graphs/galaxy gid {:id ga})]
        (is (= 12 (count (:hubs g))) "every topic of a small galaxy is its hub")
        (is (= 66 (reduce + (map last (:links g)))) "the links among them: a clique of 12")
        (is (= {gb 1} (:bridges g)))
        (is (= {gb 1} (last (some #(when (= "a11" (first %)) %) (:hubs g)))) "which galaxy a hub links out to")
        (is (= (str "Тема " ga) (:name g))))
      (is (nil? (graphs/galaxy gid {:id "nowhere"})))
      (testing "a saved view finds its galaxy by a hub it holds"
        (is (= ga (:id (graphs/galaxy gid {:hub "a7"}))))
        (is (nil? (graphs/galaxy gid {:hub "solo"})) "a topic with no link is in no galaxy"))
      (testing "the view: members paged, the border by galaxy"
        (let [g (graphs/galaxy gid {:id ga :limit 5})]
          (is (= [12 5] [(:total g) (:next g)]))
          (is (= 5 (count (:members g))))
          (is (= [{:galaxy gb :name (str "Тема " gb) :total 1 :links 1 :topics [["b0" "Тема b0" 12]]}] (:border g))
              "b0, linked from a11, the one topic outside")
          (is (= 12 (count (distinct (mapcat :members (map #(graphs/galaxy gid {:id ga :from % :limit 5}) [0 5 10]))))))))
      (testing "a write: the galaxies of the new state"
        (graphs/append! gid [(e "e2" [:edge-set "a10" :requires "b1" {}])] 1)
        (let [r2 (graphs/galaxies gid nil)]
          (is (> (:head r2) (:head r)))
          (is (not (contains? r2 :here)))
          (is (= 2 (last (first (:bridges r2))))))))))

(deftest a-galaxy-is-viewed-whole-with-its-border
  (let [{:keys [ids edges]} (planted 8 60 4 40 2)
        b (galaxies/build (galaxies/input ids (repeat nil) edges) (fn [ids] (zipmap ids ids)))
        here #(galaxies/here b %)]
    (is (every? (fn [[_ ms]] (= 1 (count (distinct (map group-of ms))))) (group-by here (butlast ids)))
        "this partition is recovered exactly: a galaxy is a group")
    (doseq [{gid :id size :size} (:galaxies b)]
      (let [v (galaxies/view b gid 0 2000 (fn [ids] (zipmap ids ids)))
            crossing (for [[x y] edges [in out] [[x y] [y x]] :when (and (= gid (here in)) (not= gid (here out)))] out)]
        (is (= size (:total v) (count (:members v))) "a galaxy under the page size comes whole")
        (is (nil? (:next v)))
        (is (= (sort-by (juxt (comp - last) first) (:members v)) (:members v)) "by degree, then id")
        (is (= (set crossing) (set (map first (mapcat :topics (:border v))))) "the border: exactly the outside ends of the links that leave it")
        (is (every? (fn [{g :galaxy ts :topics}] (every? #(= g (here (first %))) ts)) (:border v)) "each under the galaxy it is in")
        (is (= (count crossing) (reduce + (map :links (:border v)))) "the links counted")
        (is (= (count (distinct crossing)) (reduce + (map :total (:border v)))))
        (let [pages (take-while some? (iterate (fn [p] (when-let [nx (:next p)] (galaxies/view b gid nx 7 (fn [ids] (zipmap ids ids)))))
                                               (galaxies/view b gid 0 7 (fn [ids] (zipmap ids ids)))))]
          (is (= (:members v) (vec (mapcat :members pages))) "pages of 7 add up to the members"))))))

(deftest a-demo-is-read-only-and-opens-as-a-copy
  ;; the platform demo: an ontology graph and a data graph bound to it (the append fills in the copy, fold/bound)
  (let [model "urn:loretile:demo:platform-model" data "urn:loretile:demo:platform"
        demo-log (fn [slug] (#'loretile.server.demos/read-log (slurp (str "../kg/demo/" slug ".ru.edn") :encoding "UTF-8")))
        node-rows (fn [gid] (set (proj/rows @graphs/db "SELECT id, class, title, data FROM nodes WHERE graph=? AND to_seq IS NULL" gid)))
        edge-rows (fn [gid] (set (proj/rows @graphs/db "SELECT \"from\", type, \"to\", data FROM edges WHERE graph=? AND to_seq IS NULL" gid)))
        size (fn [gid] (get-in (:kg (graphs/kg-of gid)) [:concepts "team-payments" :properties "size"]))
        a-change (fn [gid id] {:ev/id id :ev/ns gid :ev/actor "t" :ev/ts 1 :ev/type :change :ops [[:node-set "team-payments" {:properties {"size" 10}}]]})]
    ;; the model includes «Core»: the pack seeded and published first, the intent expanded — as demos/seed! does
    (binding [graphs/*seeding* true loretile.fold/*including* true]
      (let [core (loretile.schema/pack-id "core")]
        (when-not (graphs/exists? core)
          (is (nil? (:error (graphs/append! core (demo-log "pack-core") 0))))
          (is (= 200 (first (loretile.server.versions/publish! core {:version "1.0.0" :who "seed"}))))))
      (is (nil? (:error (graphs/append! model (loretile.server.demos/expand-intents (demo-log "platform-model")) 0))))
      (is (nil? (:error (graphs/append! data (demo-log "platform") 0)))))
    (testing "a change to a demo original is refused in words — a POST, a patch, MCP: all through append!"
      (let [r (graphs/append! data [(a-change data "w1")] 1)]
        (is (= :demo-read-only (get-in r [:error :error])))
        (is (re-find #"copy" (get-in r [:error :detail]))))
      (is (= 422 (first (patch/apply! {:graph data :id "p1" :nodes [{:id "team-payments" :properties {"size" 10}}]} "t"))))
      (is (= 1 (count (events/batches (graphs/event-store) data))) "nothing stored"))
    (testing "the model copied as its own graph, the data copied and bound to THAT copy"
      (let [mc (graphs/copy! model "urn:test:my-model" {:title "Модель — моя копия"})
            dc (graphs/copy! data "urn:test:my-platform" {:title "Платформа — моя копия" :ontology "urn:test:my-model"})
            dkg (:kg (graphs/kg-of "urn:test:my-platform"))]
        (is (= "urn:test:my-model" (:id mc)))
        (is (= {:id "urn:test:my-platform" :title "Платформа — моя копия" :ontology "urn:test:my-model"} (dissoc dc :head)))
        (is (seq (node-rows data)))
        (is (= (node-rows data) (node-rows "urn:test:my-platform")) "the same nodes")
        (is (= (edge-rows data) (edge-rows "urn:test:my-platform")) "the same edges")
        (is (= (node-rows model) (node-rows "urn:test:my-model")))
        (is (= (get-in (:kg (graphs/kg-of data)) [:concepts "team-payments" :properties])
               (get-in dkg [:concepts "team-payments" :properties])) "the same properties")
        (is (= "urn:test:my-model" (get-in dkg [:ontology :graph])) "bound to the copy of the model")
        (is (= (:last-id (graphs/kg-of "urn:test:my-model")) (get-in dkg [:ontology :version]))
            "at the copy's version: a browser does not copy it again")
        (is (= {:id "urn:test:my-platform" :title "Платформа — моя копия" :ontology "urn:test:my-model"}
               (select-keys (some #(when (= "urn:test:my-platform" (:id %)) %) (graphs/list-graphs)) [:id :title :ontology])))
        (testing "the copy is the person's to edit; the original does not move"
          (is (nil? (:error (graphs/append! "urn:test:my-platform" [(a-change "urn:test:my-platform" "w2")] 0))))
          (is (= 10 (size "urn:test:my-platform")))
          (is (= 7 (size data))))
        (testing "a URN in use, or a demo URN, is never a copy's"
          (is (= 409 (:status (graphs/copy! data "urn:test:my-model" {}))))
          (is (= 400 (:status (graphs/copy! data "urn:loretile:demo:mine" {}))))
          (is (= 404 (:status (graphs/copy! "urn:test:nothing" "urn:test:x" {})))))))))

;; a demo added in a later release reaches a database that already holds
;; graphs (the guide course on a site seeded before it); one deleted stays gone
(deftest a-missing-demo-is-seeded-a-deleted-one-is-not
  (graphs/append! "urn:test:before-the-guide" [(ev "x1")] 0)
  (let [was @config/current
        guide (loretile.schema/demo-id "guide")
        vineyard (loretile.schema/demo-id "vineyard-once")
        ;; the shipped demos and, beside them, a fixture shipped as one more under an id no other test uses
        ;; (deleted for good here)
        pub (str (Files/createTempDirectory "loretile-demos" (make-array FileAttribute 0)))
        dir (doto (java.io.File. pub "demo") .mkdirs)]
    (doseq [^java.io.File f (.listFiles (java.io.File. "../public/demo")) :when (.endsWith (.getName f) ".edn")]
      (io/copy f (java.io.File. dir (.getName f))))
    (io/copy (java.io.File. "../test/fixtures/vineyard.ru.edn") (java.io.File. dir "vineyard-once.ru.edn"))
    (swap! config/current #(-> % (assoc-in [:app :demos] true) (assoc-in [:app :demos-locale] "ru")
                                 (assoc-in [:server :public-dir] pub)))
    (try
      (with-redefs [loretile.server.demos/slugs (conj loretile.server.demos/slugs "vineyard-once")
                    loretile.server.demos/retired []]
        (loretile.server.demos/seed!)
        (is (graphs/exists? guide) "seeded into a database that already held graphs")
        (is (= {:deleted vineyard} (graphs/delete! vineyard)))
        (is (not-any? #{vineyard} (loretile.server.demos/seed!)) "a deleted demo is never seeded again")
        (is (not (graphs/exists? vineyard))))
      (finally (reset! config/current was)))))

;; a demo a release retired (2026-12-24: SQL, infosec, vineyard) is deleted at
;; the next start — the one the core seeded; a person's duplicate stays theirs
(deftest a-retired-demo-goes-its-duplicate-stays
  (let [was @config/current
        sql (loretile.schema/demo-id "sql-retired")
        pub (str (Files/createTempDirectory "loretile-demos" (make-array FileAttribute 0)))
        dir (doto (java.io.File. pub "demo") .mkdirs)]
    (doseq [^java.io.File f (.listFiles (java.io.File. "../public/demo")) :when (.endsWith (.getName f) ".edn")]
      (io/copy f (java.io.File. dir (.getName f))))
    (io/copy (java.io.File. "../test/fixtures/sql.ru.edn") (java.io.File. dir "sql-retired.ru.edn"))
    (swap! config/current #(-> % (assoc-in [:app :demos] true) (assoc-in [:app :demos-locale] "ru")
                                 (assoc-in [:server :public-dir] pub)))
    (try
      ;; an older release shipped it
      (with-redefs [loretile.server.demos/slugs (conj loretile.server.demos/slugs "sql-retired")
                    loretile.server.demos/retired []]
        (loretile.server.demos/seed!))
      (is (graphs/exists? sql))
      (is (= "urn:test:my-sql" (:id (graphs/copy! sql "urn:test:my-sql" {}))))
      ;; this release retires it (an id of its own: deleted for good here)
      (with-redefs [loretile.server.demos/retired ["sql-retired"]]
        (loretile.server.demos/seed!)
        (is (graphs/deleted? sql) "retired: deleted for good")
        (is (graphs/exists? "urn:test:my-sql") "the duplicate stays")
        (is (empty? (filter #{sql} (loretile.server.demos/seed!))) "and never seeded again"))
      (finally (reset! config/current was)))))

;; the saved filters a demo ontology ships with (kg/demo/<slug>.filters.edn): each
;; fits its ontology and finds what its name says
(defn- seed-demos! []
  (swap! config/current #(-> % (assoc-in [:app :demos] true) (assoc-in [:app :demos-locale] "ru")
                               (assoc-in [:server :public-dir] "../public")))
  (loretile.server.demos/seed!))

(deftest every-shipped-filter-fits-its-ontology
  (let [was @config/current]
    (try
      (seed-demos!)
      (let [files (filter #(str/ends-with? (.getName %) ".filters.edn") (.listFiles (java.io.File. "../kg/demo")))]
        (is (= #{"platform-model" "business-model"} (set (map #(str/replace (.getName %) ".filters.edn" "") files))))
        (doseq [f files
                :let [slug (str/replace (.getName f) ".filters.edn" "") gid (loretile.schema/demo-id slug)]
                line (str/split-lines (slurp f :encoding "UTF-8")) :when (str/starts-with? line "{")
                :let [{:keys [id title text]} (clojure.edn/read-string line)]]
          (is (nil? (:problems (loretile.query/check-filter text (loretile.server.scenes/ontology-vocabulary gid))))
              (str slug "/" id ": " (pr-str (:problems (loretile.query/check-filter text (loretile.server.scenes/ontology-vocabulary gid))))))
          (is (every? #(not (str/blank? (get title %))) [:ru :de :en]) (str slug "/" id ": a title in every locale"))))
      (testing "on the data demos each finds what its name says"
        (let [found (fn [demo text] (let [[r p] (loretile.server.scenes/checked [{:step "filter" :where text}])]
                                      (is (nil? p)) (count (:ids (loretile.server.scenes/replay (loretile.schema/demo-id demo) r)))))
              of (fn [slug] (into {} (for [f (loretile.server.scenes/filters (loretile.schema/demo-id slug))] [(:id f) (:text f)])))
              plat (of "platform")]
          (is (= {"critical" 10 "experimental" 2 "personal-data" 3 "slo-below-999" 6 "us-east" 6}
                 (into {} (for [[id t] plat :when (str/starts-with? id "platform-model.")] [(subs id 15) (found "platform" t)]))))))
      (finally (reset! config/current was)))))

;; seeded like the demos: once; an unedited one follows a release, an edited one is
;; left alone, a deleted one stays gone; a person's own filters never touched
(deftest shipped-filters-are-seeded-once-and-a-persons-choice-stands
  (let [was @config/current
        pm (loretile.schema/demo-id "platform-model")
        data (loretile.schema/demo-id "platform")
        by-id #(into {} (for [f (loretile.server.scenes/filters data)] [(:id f) f]))
        shipped [{:id "platform-model.critical" :title "Критичные" :text "tier = \"critical\""}
                 {:id "platform-model.experimental" :title "Экспериментальные сервисы" :text "n:Service and tier = \"experimental\""}
                 {:id "platform-model.personal-data" :title "Хранят персональные данные" :text "n:Store and pii"}]
        seed! #(loretile.server.scenes/seed-filters! pm %)]
    (try
      (seed-demos!)
      (let [fs (by-id)]
        (is (= {:title "Критичные" :text "tier = \"critical\"" :owner "loretile" :scope pm}
               (select-keys (fs "platform-model.critical") [:title :text :owner :scope])) "seeded at start, under the ontology, by «loretile»")
        (is (= 5 (count (filter #(str/starts-with? % "platform-model.") (keys fs))))))
      (let [[_ mine] (loretile.server.scenes/save-filter! data {:title "Мой" :text "replicas > 5" :owner "Аня"})]
        (is (= [] (seed! shipped)) "once: nothing written again")
        (is (= [] (seed-demos!)))
        (testing "a deleted one stays gone"
          (is (= 200 (first (loretile.server.scenes/delete-filter! data "platform-model.experimental"))))
          (is (= [] (seed! shipped)))
          (seed-demos!)
          (is (nil? ((by-id) "platform-model.experimental"))))
        (testing "an edited one is left alone when a release changes it"
          (is (= 200 (first (loretile.server.scenes/save-filter! data {:id "platform-model.personal-data" :title "ПДн" :text "pii"}))))
          (is (= [] (seed! (assoc-in shipped [2 :text] "n:Store and pii = true"))))
          (is (= ["ПДн" "pii"] ((juxt :title :text) ((by-id) "platform-model.personal-data")))))
        (testing "an unedited one follows the release"
          (is (= ["platform-model.critical"] (seed! (assoc-in shipped [0 :text] "tier in (\"critical\")"))))
          (is (= "tier in (\"critical\")" (:text ((by-id) "platform-model.critical"))))
          (is (= [] (seed! (assoc-in shipped [0 :text] "tier in (\"critical\")"))) "once"))
        (testing "one that does not fit the ontology is not seeded"
          (is (= [] (seed! [{:id "platform-model.broken" :title "x" :text "tean = 1"}])))
          (is (nil? ((by-id) "platform-model.broken"))))
        (is (= "replicas > 5" (:text ((by-id) (:id mine)))) "a person's own filter untouched"))
      (finally
        ;; as shipped again, for the tests after
        (proj/exec! @graphs/db "DELETE FROM filters WHERE scope=?" pm)
        (proj/exec! @graphs/db "DELETE FROM shipped_filters WHERE scope=?" pm)
        (seed-demos!)
        (reset! config/current was)))))

;; a release that changes a demo's shipped log replaces the original at start
;; (the site kept the one-course guide after 0.107.0 split it in two)
(deftest a-changed-demo-log-replaces-the-original
  (let [was @config/current
        pub (str (Files/createTempDirectory "loretile-demos" (make-array FileAttribute 0)))
        dir (doto (java.io.File. pub "demo") .mkdirs)
        file #(java.io.File. dir (str % ".ru.edn"))
        ship! (fn [slug text] (spit (file slug) text :encoding "UTF-8"))
        ;; the Learning model as shipped and two data graphs on it — test fixtures, once shipped demos
        real #(slurp (str (if (= % "learning-model") "../kg/demo/" "../test/fixtures/") % ".ru.edn") :encoding "UTF-8")
        model loretile.fold/learning-model-id
        sql (loretile.schema/demo-id "sql")
        vineyard (loretile.schema/demo-id "vineyard")
        st (graphs/event-store)
        batches #(events/batches st %)
        title-of (fn [gid id] (let [k (:kg (graphs/kg-of gid))] (or (get-in k [:concepts id :title]) (get-in k [:sources id :title]))))
        seed! (fn [on?] (swap! config/current assoc-in [:app :demos] on?) (loretile.server.demos/seed!))]
    (swap! config/current #(-> % (assoc-in [:app :demos-locale] "ru") (assoc-in [:server :public-dir] pub)))
    (doseq [s ["learning-model" "sql" "vineyard"]] (ship! s (real s)))
    (with-redefs [loretile.server.demos/slugs ["learning-model" "sql" "vineyard"]
                  loretile.server.demos/retired []]
    (try
      (seed! true)   ; whatever an earlier test left: now seeded from these files
      (proj/exec! @graphs/db "INSERT OR REPLACE INTO views (id, graph, title, recipe, pinned, created, changed) VALUES ('v-sql', ?, 'Мой вид', '[]', 1, 1, 1)" sql)
      (graphs/append! "urn:test:on-the-model-2" [{:ev/id "m1" :ev/ns "t" :ev/actor "t" :ev/ts 1 :ev/type :change
                                                  :ops [[:graph-set {:title "Мой курс" :ontology model}] [:node-set "a" {:title "A" :kind :Fact}]]}] 0)
      (testing "unchanged: untouched, nothing rewritten"
        (let [before (mapv batches [model sql vineyard])]
          (is (= [] (seed! true)))
          (is (= before (mapv batches [model sql vineyard])))))
      (testing "a changed log replaces the original; the graphs on its model with it"
        (ship! "sql" (str/replace (real "sql") "Учебник SQL для аналитиков" "Учебник SQL, издание второе"))
        (ship! "learning-model" (str/replace (real "learning-model") "Короткое название в одну строку." "Название в одну строку."))
        (let [old-seq (first (last (batches sql)))
              old-head (:events (graphs/kg-of sql))
              old-vineyard (batches vineyard)]
          (is (= [model sql vineyard] (seed! true)) "the model changed: every graph on it takes its new copy")
          (is (= "Учебник SQL, издание второе" (title-of sql "src-sql-book")) "the events changed under the same ids")
          (is (= "Название в одну строку." (get-in (:kg (graphs/kg-of model)) [:concepts "phrase" :definition])))
          (is (= 1 (count (batches sql))) "the old batches gone")
          (is (< old-seq (ffirst (batches sql))) "numbered after them")
          (is (not= old-vineyard (batches vineyard)))
          (is (not (graphs/deleted? sql)) "never kept as deleted")
          (is (= ["v-sql"] (mapv :id (loretile.server.scenes/views sql nil))) "its saved views kept")
          (testing "a browser pulling from before is told to fetch it whole"
            (is (:reset (graphs/events-after sql old-seq old-head)))
            (is (not (:reset (graphs/events-after sql (ffirst (batches sql)) 1)))))
          (is (= [] (seed! true)) "once")))
      (testing "a graph bound to the replaced model still reads and takes writes"
        (is (= "A" (title-of "urn:test:on-the-model-2" "a")))
        (is (nil? (:error (graphs/append! "urn:test:on-the-model-2" [{:ev/id "m2" :ev/ns "t" :ev/actor "t" :ev/ts 2 :ev/type :change
                                                                       :ops [[:node-set "b" {:title "B" :kind :Concept}]]}] 1))))
        (is (= "B" (title-of "urn:test:on-the-model-2" "b"))))
      (testing "demos off: only the Learning model is replaced"
        (ship! "sql" (real "sql"))
        (ship! "learning-model" (real "learning-model"))
        (let [s (batches sql)]
          (is (= [model] (seed! false)))
          (is (= s (batches sql)))))
      (testing "a refused replacement keeps the stored one"
        (let [s (batches sql)]
          (ship! "sql" (str (real "sql") "{:ev/id \"bad\" :ev/ns \"demo\" :ev/actor \"t\" :ev/ts 1 :ev/type :change :ops [[:graph-set {:search-fields \"x\"}]]}\n"))
          (is (not-any? #{sql} (seed! true)))
          (is (= s (batches sql)))
          (is (= "Учебник SQL, издание второе" (title-of sql "src-sql-book")))))
      (testing "a deleted demo stays gone, its log changed or not"
        (is (= {:deleted vineyard} (graphs/delete! vineyard)))
        (ship! "vineyard" (str (real "vineyard") "\n"))
        (seed! true)
        (is (not (graphs/exists? vineyard))))
      (finally
        (ship! "sql" (real "sql"))
        (seed! true)
        (reset! config/current was))))))

;; «Обучение» (the Learning model) is on every server: seeded when absent —
;; demos off, the database already holding graphs — and never deleted
(deftest the-learning-model-is-seeded-always-and-kept
  (let [model loretile.fold/learning-model-id]
    (graphs/append! "urn:test:before-the-model" [(ev "x1")] 0)
    (let [was @config/current]
      (swap! config/current #(-> % (assoc-in [:app :demos] false) (assoc-in [:server :public-dir] "../public")))
      (try
        ;; the shipped packs too, demos on or off (wiki/Ontology-Includes.md § 2.6)
        (is (= (if (graphs/exists? model) [] [model]) (remove loretile.schema/pack? (loretile.server.demos/seed!))) "seeded with demos off, into a database with graphs")
        (is (graphs/exists? model))
        (is (graphs/exists? (loretile.schema/pack-id "core")) "a pack is no example: seeded with demos off")
        (is (= [] (loretile.server.demos/seed!)) "once")
        (finally (reset! config/current was))))
    (is (:ontology-graph? (:kg (graphs/kg-of model))))
    (testing "a graph naming it gets its copy as it stands"
      (let [r (graphs/append! "urn:test:on-the-model" [{:ev/id "b1" :ev/ns "t" :ev/actor "t" :ev/ts 1 :ev/type :change
                                                         :ops [[:graph-set {:title "Курс" :ontology model}]
                                                               [:node-set "a" {:title "A" :kind :Fact}]]}] 0)
            k (:kg (graphs/kg-of "urn:test:on-the-model"))]
        (is (nil? (:error r)))
        (is (= {:graph model :version (:last-id (graphs/kg-of model))} (:ontology k)))
        (is (= "Курс" (get-in k [:graph :title])) "the graph-set's other properties kept")))
    (testing "read-only, never removed"
      (is (= :demo-read-only (get-in (graphs/append! model [(ev "w1" model)] 1) [:error :error])))
      (is (= 409 (:status (graphs/delete! model)))))
    ;; nor a pack: its id kept as deleted, it would never be seeded again (an example demo may go: below)
    (testing "a shipped pack is kept"
      (let [core (loretile.schema/pack-id "core")]
        (is (= 409 (:status (graphs/delete! core))))
        (is (graphs/exists? core))
        (is (not (graphs/deleted? core)))))))

;; a site's graph from before models existed — stored unbound, its topics
;; tagged — binds to the Learning model at start, once; one the model cannot
;; take stays as it was (after the model is seeded: the test above)
(deftest an-unbound-graph-is-migrated-at-start
  (let [old "urn:test:old-learning" odd "urn:test:old-odd"
        st (graphs/event-store)
        e (fn [gid id & ops] {:ev/id id :ev/ns gid :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)})
        log-of (fn [gid] [(e gid "o1" [:graph-set {:title "Старый курс"}]
                             [:node-set "a" {:title "A" :definition "d" :kind :definition :status :accepted}]
                             [:node-set "b" {:title "B" :definition "d" :kind :procedure :status :accepted}]
                             [:node-set "c" {:title "C" :definition "d" :status :accepted}]
                             [:edge-set "b" :requires "a" {}])
                          (e gid "o2" [:node-set "k" {:is :course :title "K" :targets [["b" :novice]]}])])]
    (events/write-batch! st old 1 (log-of old))
    (events/write-batch! st odd 1 (conj (log-of odd) (e odd "o3" [:edge-set "c" :depends-on "a" {}])))
    (let [r (migrate/migrate!)
          k (:kg (graphs/kg-of old))]
      (is (= :bound (get r old)))
      (is (= loretile.fold/learning-model-id (get-in k [:ontology :graph])))
      (is (= {"a" :Concept "b" :Procedure "c" :Concept} (into {} (for [[id c] (:concepts k)] [id (:kind c)]))))
      (is (= [["b" "novice"]] (mapv (fn [[t l]] [t (name l)]) (get-in k [:courses "k" :targets]))) "the course untouched")
      (is (nil? (get-in k [:courses "k" :order])) "it orders by the model's ordering relation")
      (is (= :ontology-breaks-data (:error (get r odd))) "a relation the model lacks: refused whole")
      (is (nil? (:ontology (graphs/heads odd))) "and left unbound")
      (is (not (contains? r "urn:loretile:demo:learning-model")) "never the model itself"))
    (testing "a second start stores nothing"
      (let [n (:events (graphs/kg-of old))]
        (is (not (contains? (migrate/migrate!) old)))
        (is (= n (:events (graphs/kg-of old))))))))

;; S1 (2026-12-26): a relation «works in» written through the patch API was stored as
;; :works in; a graph made on it answered with a parser's message, and the next start failed
(defn- patch! [m] (patch/apply! (json/read-str (json/write-str (assoc m :id (str (random-uuid)))) :key-fn keyword) "api"))

(deftest nothing-is-stored-that-does-not-read-back
  (let [o "urn:test:reads:onto" d "urn:test:reads:data"
        types [{:id "Person" :title "Person"} {:id "Firma.Größe" :title "Firma"}]
        said #(re-find #"\"works in\" cannot be stored as an id: a relation or type id has no spaces" (str %))]
    (testing "the patch: 422 in words that name the id, and no graph is made"
      (let [[st body] (patch! {:graph o :create {:title "O" :ontology "ontology"} :nodes types :edges [{:from "Person" :relation "works in" :to "Firma.Größe"}]})]
        (is (= [422 :unreadable-id] [st (:error body)]))
        (is (said (:detail body)))
        (is (not (graphs/exists? o)))))
    (testing "events appended (the browser, a session, a copy, an import): the same guard"
      (let [e {:ev/id "r1" :ev/ns o :ev/actor "t" :ev/ts 1 :ev/type :change
               :ops [[:graph-set {:title "O" :ontology "ontology"}] [:node-set "a" {:title "A"}] [:edge-set "a" (keyword "works in") "a" {}]]}]
        (is (= :unreadable-id (:error (:error (graphs/append! o [e] 0)))))
        (is (= :unreadable-id (:error (:error (binding [graphs/*seeding* true] (graphs/append! o [e] 0))))) "the shipped logs' path too")))
    (testing "half of a surrogate pair, wherever a text or an id stands: UTF-8 has none, it came back as «?»"
      (doseq [n [{:id "h" :title "R\ud83d"} {:id "h" :title "R" :properties {"a\ud800" 1 "a\ud801" 2}} {:id "h" :title "R" :properties {:a ["\ud800"]}}]
              :let [[st body] (patch! {:graph o :create {:title "O" :ontology "ontology"} :nodes [n]})]]
        (is (= [422 :invalid-schema] [st (:error body)]) (pr-str n))
        (is (re-find #"surrogate pair" (str (:detail body)))))
      (doseq [m [{:nodes [{:id "h\udc00" :title "R"}]} {:nodes types :edges [{:from "Person" :relation "a\ud800" :to "Person"}]}]]
        (is (= [422 :unreadable-id] ((juxt first (comp :error second)) (patch! (assoc m :graph o :create {:title "O" :ontology "ontology"})))) "a type's id, a relation's")))
    (testing "the four marks this reader takes in a word and the browser's for a space"
      (doseq [r ["a\u00a0b" "a\u2007b" "a\u202fb" "a\ufeffb"]]
        (is (= [422 :unreadable-id] ((juxt first (comp :error second)) (patch! {:graph o :create {:title "O" :ontology "ontology"} :nodes types :edges [{:from "Person" :relation r :to "Person"}]}))) (pr-str r))))
    (testing "odd ids that read back are ids as before, through a stored graph and back"
      (is (= 200 (first (patch! {:graph o :create {:title "O" :ontology "ontology"} :nodes types :edges [{:from "Person" :relation "работает-в.фирме" :to "Firma.Größe"}]}))))
      (is (= 200 (first (patch! {:graph d :create {:title "D" :ontology o} :nodes [{:id "a b" :type "Person" :title "A"} {:id "f" :type "Firma.Größe" :title "F"}]
                                 :edges [{:from "a b" :relation "работает-в.фирме" :to "f"}]}))))
      (is (= [(keyword "работает-в.фирме")] (for [e (:events (graphs/events-after d 0)) [op _ rel] (:ops e) :when (= :edge-set op)] rel))))
    (is (= [422 :invalid-schema] ((juxt first (comp :error second)) (patch! {:graph d :nodes [{:id "h\udc00" :type "Person" :title "R"}]}))) "a data node's id")
    (graphs/delete! d) (graphs/delete! o)))

(deftest an-old-bad-id-is-taken-out
  (doseq [[i id] (map-indexed vector ["works in" "a\"b" "a {" "/"])
          :let [o (str "urn:test:oldid:onto" i) d (str "urn:test:oldid:data" i)
                works {:from "Person" :relation id :to "Firm"}]]
    ;; as a build before the check stored it
    (with-redefs [loretile.schema/unstorable (constantly nil) loretile.fold/included-name? (constantly false)]
      (is (= 200 (first (patch! {:graph o :create {:title "O" :ontology "ontology"} :nodes [{:id "Person" :title "Person"} {:id "Firm" :title "Firm"}]
                                 :edges [works {:from "Person" :relation "knows" :to "Person"}]})))))
    (is (= (if (= "/" id) 200 422) (first (patch! {:graph d :create {:title "D" :ontology o} :nodes [{:id "a" :type "Person" :title "A"}]}))) (str id ": its copy is refused; «/» reads back"))
    (is (= [200 true] ((juxt first (comp :stored second)) (patch! {:graph o :remove {:edges [works]}}))) (str id ": stored, and answered so"))
    (is (= [:knows] (map :type (:edges (:kg (graphs/kg-of o))))))
    (is (= 200 (first (patch! {:graph d :create {:title "D" :ontology o} :nodes [{:id "a" :type "Person" :title "A"}]}))) "a data graph is made on it now")
    (is (true? (graphs/sync-settled! 10000)))
    (is (= #{:knows :grounded-in} (set (map :id (:relations (:profile (graphs/heads d)))))))
    (graphs/delete! d) (graphs/delete! o)))

(deftest an-identity-by-any-name
  ;; no JSON path of SQLite's names one with a backslash or a zero byte: 502, or the copy never came
  (doseq [[i f] (map-indexed vector ["a\\" "a\\b" "a\u0000b" "a\"b"])
          :let [o (str "urn:test:oddkey:onto" i) d (str "urn:test:oddkey:data" i)
                type* (fn [id] {:id "T" :title "T" :properties {:fields {f {:value "text" :required true} "code" {:value "text" :required true}} :identity id}})
                x (fn [id v] {:id id :type "T" :title id :properties {f v :code v}})]]
    (is (= 200 (first (patch! {:graph o :create {:title "O" :ontology "ontology"} :nodes [(type* "code")]}))) (pr-str f))
    (is (= 200 (first (patch! {:graph d :create {:title "D" :ontology o} :nodes [(x "a" "1")]}))))
    (is (= 200 (first (patch! {:graph o :nodes [(type* f)]}))) "its identity from now on")
    (is (true? (graphs/sync-settled! 10000)))
    (is (= f (:identity (first (:node-types (:profile (graphs/heads d)))))) "the data graph has the copy")
    (is (= [422 :identity-taken] ((juxt first (comp :error second)) (patch! {:graph d :nodes [(x "b" "1")]}))) "and keeps it")
    (is (= 200 (first (patch! {:graph d :nodes [(x "b" "2")]}))))
    (graphs/delete! d) (graphs/delete! o)))

(deftest a-broken-graph-breaks-only-itself
  (let [bad "urn:test:broken:data" odd "urn:test:broken:summary" good "urn:test:broken:good"
        st (graphs/event-store)
        row! (fn [sql & ps] (apply proj/exec! @graphs/db sql ps))
        text "{:ev/id \"b1\" :ev/ns \"g\" :ev/actor \"t\" :ev/ts 1 :ev/type :change :ops [[:edge-set \"a\" :works in \"b\" {}] [:node-set \"q\" {:is :question}]]}\n"
        broken? (fn [gid f] (= gid (:unreadable (ex-data (try (f) (catch Exception e e))))))]
    (graphs/append! good [(assoc (ev "a" good) :ev/id "g1")] 0)
    ;; as an older server left them: its events, its heads — and one whose summary went the same way
    (row! "INSERT INTO events (graph, batch, body) VALUES (?,1,?)" bad text)
    (row! "INSERT INTO graph_summary (graph, seq, meta) VALUES (?,1,?)" bad (pr-str {:id bad :title "Сломан" :events 1 :ontology "urn:test:broken:onto"}))
    (row! "INSERT INTO heads (graph, seq, last_id, fold, props) VALUES (?,1,'b1',?,?)" bad (str proj/projection-version) "{:profile {:relations [{:id :works in}]}}")
    (row! "INSERT INTO events (graph, batch, body) VALUES (?,1,?)" odd text)
    (row! "INSERT INTO graph_summary (graph, seq, meta) VALUES (?,1,?)" odd "{:id \"x\" :works in :b}")
    (testing "asked itself it says so in plain words, whatever is read of it"
      (doseq [f [#(graphs/heads bad) #(graphs/events-after bad 0) #(graphs/view bad {}) #(graphs/kg-of bad) #(graphs/kg-of odd)
                 #(patch! {:graph bad :nodes [{:id "n" :title "N"}]})]]
        (is (or (broken? bad f) (broken? odd f)))))
    (testing "the lists hold every graph, it among them"
      (let [by (into {} (map (juxt :id identity)) (graphs/list-graphs))]
        (is (= "Сломан" (:title (by bad))))
        (is (= odd (:title (by odd))) "no summary: its id for a title")
        (is (some? (by good)))
        (is (= [] (graphs/data-graphs-of odd)) "what a write asks: which graphs an ontology's copies go to"))
      (is (true? (graphs/exists? odd))))
    (testing "the passes of the start go over it"
      (is (map? (migrate/migrate!)))
      (is (map? (conversations/migrate!)))
      (is (not (contains? (set (map first (conversation-store/rows "SELECT graph FROM conversations_migrated"))) bad))
          "not marked done: its questions are still its own, should it be restored")
      (is (contains? (set (map first (conversation-store/rows "SELECT graph FROM conversations_migrated"))) good)))
    (testing "the KPIs, Home and the conversations of every graph"
      (conversation-store/exec! "INSERT INTO conversations (id, graph, target, status, opened, messages, changed) VALUES ('cb',?,?,'open',?,?,1)"
                                bad (json/write-str {:kind "node" :id "a"}) (json/write-str {:by "a-t" :at 1}) (json/write-str [{:id "m" :author "a-t" :name "T" :at 1 :text "про сломанный"}]))
      (is (= 200 (first (kpi/api {:days 30} #{bad odd good}))))
      (is (broken? bad #(kpi/api {:days 30 :graph bad} #{bad odd good})) "asked alone, it says so")
      (is (= "ok" (:state (home/run {:kind "not-reviewed"} {:id "a-t"} #{bad odd good}))))
      (is (= "needs-fix" (:state (home/run {:kind "query" :graph bad :query "MATCH (n) RETURN n"} {:id "a-t"} (constantly true)))))
      (is (= [["a" nil]] (map (juxt :title :removed) (:conversations (conversations/listed {:visible? #{bad good}}))))
          "listed under the node's id, not as removed"))
    (testing "the door's answer: 500 and the words, not a parser's message under 502"
      (let [out (java.io.ByteArrayOutputStream.) st (atom nil)
            ex (proxy [com.sun.net.httpserver.HttpExchange] []
                 (getRequestMethod [] "POST") (getRequestURI [] (java.net.URI. "/api/graph/events"))
                 (getRequestHeaders [] (doto (com.sun.net.httpserver.Headers.) (.add "Content-Type" "application/json")))
                 (getRequestBody [] (java.io.ByteArrayInputStream. (.getBytes (json/write-str {:graph bad}) "UTF-8")))
                 (getResponseHeaders [] (com.sun.net.httpserver.Headers.)) (sendResponseHeaders [s _] (reset! st s))
                 (getResponseBody [] out) (close []))]
        (.handle ^com.sun.net.httpserver.HttpHandler (#'main/handler) ex)
        (is (= 500 @st))
        (is (re-find #"^graph urn:test:broken:data cannot be read" (get (json/read-str (.toString out "UTF-8")) "error")))))
    (testing "it can be deleted"
      (is (= {:deleted bad} (graphs/delete! bad)))
      (is (= {:deleted odd} (graphs/delete! odd)))
      (is (not-any? #{bad odd} (map :id (graphs/list-graphs)))))))

(deftest a-graph-lists-its-courses
  ;; the learner's catalog lists the courses of graphs not opened yet (novice walk 2026-12-06)
  (let [gid "urn:test:coursed"]
    (graphs/append! gid [(ev "a" gid)] 0)
    (is (nil? (:courses (some #(when (= gid (:id %)) %) (graphs/list-graphs)))) "no course: no key")
    (graphs/append! gid [{:ev/id "pub" :ev/ns gid :ev/actor "t" :ev/ts 2 :ev/type :change
                          :ops [[:node-set "c1" {:is :course :title "Курс А" :targets [["a" :novice]]}]]}] 1)
    (is (= [{:id "c1" :title "Курс А" :targets 1}]
           (:courses (some #(when (= gid (:id %)) %) (graphs/list-graphs)))))))
