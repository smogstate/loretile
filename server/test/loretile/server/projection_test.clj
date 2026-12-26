(ns loretile.server.projection-test
  "The gate of the server's projection (wiki/Graph-Store.md): every log in
   kg/, replayed into SQLite, reads back (graph-store/rows->kg of the current
   rows) as the fold's own graph; the guard through the tables refuses what
   the guard over the folded graph refuses. Run: `cd server && clojure -M:test`."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pp]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [clojure.test :refer [deftest is testing run-tests]]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.graph-rows :as rows]
            [loretile.server.projection :as proj]
            [loretile.server.test-model :as tm])
  (:import (java.io File PushbackReader)))

(def logs
  (sort (for [d ["../kg/demo" "../kg/loretile" "../kg/ontologies"]
              ^File f (.listFiles (io/file d))
              ;; a demo ontology's shipped filters and tiles (<slug>.filters.edn, .tiles.edn) are no log
              :when (and (.endsWith (.getName f) ".edn") (not (.endsWith (.getName f) ".filters.edn")) (not (.endsWith (.getName f) ".tiles.edn")))]
          (.getPath f))))

(defn read-log [path]
  (with-open [r (PushbackReader. (io/reader path))]
    (vec (take-while some? (repeatedly #(edn/read {:eof nil} r))))))

(defn- comparable [kg]
  (into {} (remove (fn [[k v]] (or (nil? v) (#{:loretile.fold/eidx :loretile.fold/nbr} k)))) kg))

(defn- temp-db []
  (let [f (File/createTempFile "projection-test" ".sqlite3")]
    (.deleteOnExit f)
    (proj/open (.getPath f))))

(deftest every-log-reads-back-as-the-fold
  (let [db (temp-db)]
    (doseq [path logs
            :let [evs (read-log path) g path
                  t (System/nanoTime)]]
      (proj/rebuild! db g evs)
      (let [ms (quot (- (System/nanoTime) t) 1000000)]
        (println (format "  %-32s %5d events  rebuild %5d ms" path (count evs) ms)))
      (is (= (comparable (fold/kg evs)) (comparable (gs/rows->kg (proj/dump db g)))) path)
      (is (= (count evs) (:seq (proj/head db g))) path))))

(deftest the-tables-judge-like-the-fold
  (let [db (temp-db)
        evs (tm/bound (read-log "../test/fixtures/sql.ru.edn"))
        g "sql"
        _ (proj/rebuild! db g evs)
        kg (fold/kg evs)
        {:keys [from to]} (first (filter #(= :requires (:type %)) (:edges kg)))
        ev (fn [id ops] {:ev/id id :ev/ns g :ev/actor "t" :ev/ts 1 :ev/type :change :ops ops})
        cycle (ev "c1" [[:edge-set to :requires from {}]])
        fine (ev "c2" [[:node-set from {:definition "Новое определение"}]])]
    (testing "a cycle is refused by both, nothing is written"
      (is (some? (fold/guard kg cycle)))
      (is (= (:error (fold/guard kg cycle))
             (:error (:error (proj/append! db g (count evs) [fine cycle] #(throw (ex-info "persisted" {})))))))
      (is (= (count evs) (:seq (proj/head db g)))))
    (testing "an accepted batch is projected and persisted"
      (let [persisted (atom false)]
        (is (nil? (proj/append! db g (count evs) [fine] #(reset! persisted true))))
        (is @persisted)
        (is (= (inc (count evs)) (:seq (proj/head db g))))
        (is (= (comparable (fold/kg (conj evs fine))) (comparable (gs/rows->kg (proj/dump db g)))))
        (is (= 1 (count (:nodes (proj/delta-since db g (count evs))))) "the row the event opened, current")
        (is (seq (proj/search db g {:text "новое определение" :limit 5})) "hybrid without a vector: words")
        (is (seq (proj/search db g {:text "новое определение" :mode "verbatim" :limit 5})) "verbatim: the phrase")
        (is (empty? (proj/search db g {:text "определение новое" :mode "verbatim" :limit 5})) "verbatim: words out of order are not the phrase")
        (is (empty? (proj/search db g {:text "новое определение" :mode "semantic" :limit 5})) "semantic without a vector: nothing")))
    ;; the cycle check's relation cache (in memory) never outlives a rollback
    (testing "a refused batch leaves no edge behind in the cycle check's cache"
      (let [n (inc (count evs))
            nodes [[:node-set "n1" {:title "Эн один" :kind :Concept}] [:node-set "n2" {:title "Эн два" :kind :Concept}]]
            e1 (ev "r1" (conj nodes [:edge-set "n1" :requires "n2" {}]))
            e2 (ev "r2" [[:edge-set "n2" :requires "n1" {}]])
            e3 (ev "r3" (conj nodes [:edge-set "n2" :requires "n1" {}]))
            e4 (ev "r4" [[:edge-set "n1" :requires "n2" {}]])]
        (is (some? (:error (proj/append! db g n [e1 e2] (fn [])))) "n1→n2 then n2→n1: refused whole")
        (is (nil? (proj/append! db g n [e3] (fn []))) "n2→n1 alone is fine: n1→n2 was never stored")
        (is (some? (:error (proj/append! db g (inc n) [e4] (fn [])))) "and now n1→n2 closes a cycle")))))

;; the server's view of a FILTERED log (graphs/view) answers a folded kg in the
;; dump's shape: read back as rows, it must be the fold's own graph
(defn- read-dump [s]
  (let [d (json/read-str s)]
    {:nodes (for [[id c data] (get d "nodes")] [id c (json/write-str data)])
     :edges (for [[st data] (get d "edges")] [st (json/write-str data)])
     :discarded (get d "discarded")
     :heads (edn/read-string (get d "heads"))}))

(deftest a-folded-graph-dumps-and-reads-back
  (doseq [path logs :let [evs (read-log path) kg (fold/kg evs)]]
    (is (= (comparable kg) (comparable (gs/rows->kg (read-dump (proj/kg->dump-json kg {}))))) path))
  (testing "a learner pinned at a publication: the graph of fold/events-at, read back"
    (let [evs (read-log "../test/fixtures/sql.ru.edn")
          course (first (keys (:courses (fold/kg evs))))
          cut (fold/publication-cut evs course)
          kg (fold/kg (fold/events-at evs cut))]
      (is (some? cut))
      (is (= (comparable kg) (comparable (gs/rows->kg (read-dump (proj/kg->dump-json kg {"cut" cut})))))))))

;; backend mode, step 3: a browser holding the graph at event n applies the
;; projection's rows since n (proj/delta-since → graph-rows/rows->delta →
;; fold/apply-delta) instead of folding — and must end at the fold of the log
(deftest rows-since-a-head-bring-a-graph-up-to-the-fold
  (let [db (temp-db)]
    (doseq [path logs
            :let [evs (read-log path) g (str "rows:" path) whole (fold/kg evs)]]
      (proj/rebuild! db g evs)
      (doseq [n (distinct [0 (quot (count evs) 3) (quot (* 2 (count evs)) 3) (count evs)])
              :let [at (fold/kg (subvec evs 0 n))
                    r (proj/delta-since db g n)]]
        (is (= (comparable whole) (comparable (fold/apply-delta at (rows/rows->delta at r))))
            (str path " from event " n))
        (is (= (count evs) (:head r)) path)))))

(defn -main [& _]
  (let [{:keys [fail error]} (run-tests 'loretile.server.projection-test)]
    (shutdown-agents)
    (System/exit (if (zero? (+ fail error)) 0 1))))

(deftest a-file-of-an-older-layout-is-remade
  ;; a site's database kept the search index of an earlier layout: every
  ;; rebuild failed (2026-12-02, «table nodes_fts has no column title»)
  (let [f (File/createTempFile "projection-old" ".sqlite3")
        path (.getPath f)
        evs (read-log "../test/fixtures/sql.ru.edn")]
    (.delete f)
    (with-open [c (java.sql.DriverManager/getConnection (str "jdbc:sqlite:" path))
                s (.createStatement c)]
      (.executeUpdate s "CREATE VIRTUAL TABLE nodes_fts USING fts5(text, content='', contentless_delete=1)")
      (.executeUpdate s "CREATE TABLE heads (graph TEXT PRIMARY KEY, seq INTEGER, last_id TEXT, fold TEXT, props TEXT)")
      (.executeUpdate s "INSERT INTO heads VALUES ('urn:loretile:demo:sql', 3, 'x', 'old', NULL)"))
    (let [db (proj/open path)
          g "urn:loretile:demo:sql"]
      (is (nil? (proj/head db g)) "the old rows went with the old tables")
      (is (some? (proj/ensure! db g (count evs) (constantly evs))) "the graph is rebuilt from its events")
      (is (= (comparable (fold/kg evs)) (comparable (gs/rows->kg (proj/dump db g)))) "and reads back as the fold's graph")
      (is (seq (proj/search db g {:text "SELECT" :mode "verbatim" :limit 5})) "its search works")
      (proj/close db)
      (let [db2 (proj/open path)]
        (is (= (count evs) (:seq (proj/head db2 g))) "opened again with the same layout: nothing is remade")
        (proj/close db2)))
    (.delete (File. path))))


;; one row of `heads` that does not read back, and the server never started again (2026-12-26)
(deftest a-row-that-does-not-read-back-keeps-no-file-shut
  (let [f (File/createTempFile "projection-bad" ".sqlite3")
        path (.getPath f)
        heads! (fn [db g text] (proj/exec! db "INSERT INTO heads (graph, seq, last_id, fold, props) VALUES (?,1,'x','6',?)" g text))]
    (.delete f)
    (let [db (proj/open path)]
      (heads! db "urn:test:odd-forms" "{:profile {:relations [{:id :works in}]}}")   ; the parser fails
      (heads! db "urn:test:a-word" "{:graph {:title foo}}")   ; a value somebody sent: it reads, as before
      (heads! db "urn:test:cut-off" "{:profile {:node-ty")
      (heads! db "urn:test:whole" "{:profile {:node-types [{:id :Person :identity \"badge\"}]}}")
      (proj/close db))
    (let [db (proj/open path)]
      (is (= {:node-types [{:id :Person :identity "badge"}]} (:profile (proj/heads-of db "urn:test:whole"))) "the others are read")
      (is (seq (proj/rows db "SELECT 1 FROM sqlite_master WHERE type='index' AND name LIKE 'nodes_key_%'")) "and what the start makes for them is made")
      (is (= {:graph {:title 'foo}} (proj/heads-of db "urn:test:a-word")))
      (doseq [g ["urn:test:odd-forms" "urn:test:cut-off"]
              :let [e (is (thrown? clojure.lang.ExceptionInfo (proj/heads-of db g)))]]
        (is (= g (:unreadable (ex-data e))))
        (is (re-find (re-pattern (str "graph " g " cannot be read")) (str (some-> e ex-message)))))
      (proj/close db))
    (.delete (File. path))))

(deftest a-window-holds-the-neighbourhood-of-its-centre
  ;; wiki/Big-Graphs.md slice 3: past the limit a browser holds the topics
  ;; around a centre — found by walking edges in SQL — with what they need
  (let [db (temp-db)
        evs (read-log "../test/fixtures/sql.ru.edn")
        g "urn:test:win"
        whole (fold/kg evs)]
    (proj/rebuild! db g evs)
    (let [{:keys [centre ids]} (proj/window-ids db g "join" 5)
          d (json/read-str (proj/window-json db g {:centre centre :ids ids}))
          k (gs/rows->kg (read-dump (proj/window-json db g {:centre centre :ids ids})))
          adj (fn [id] (set (for [e (:edges whole) :when (not= :grounded-in (:type e))
                                  :let [o (cond (= id (:from e)) (:to e) (= id (:to e)) (:from e))] :when o] o)))]
      (is (= "join" centre))
      (is (= 5 (count ids)) "as many topics as the limit")
      (is (every? #(or (= % "join") (contains? (adj "join") %) (some (fn [x] (contains? (adj x) %)) (adj "join"))) ids)
          "nearest first: the centre's neighbours, then theirs")
      (is (every? #(contains? (:concepts k) %) ids) "each topic is in the window's graph")
      (is (every? (fn [[_ o]] (contains? (set ids) (:concept-id o))) (filter (fn [[_ o]] (contains? (set ids) (:concept-id o))) (:objects k))))
      (is (= (set (for [[oid o] (:objects whole) :when (contains? (set ids) (:concept-id o))] oid))
             (set (for [[oid o] (:objects k) :when (contains? (set ids) (:concept-id o))] oid)))
          "with all their material")
      (is (every? (fn [e] (and (contains? (:concepts k) (:from e)) (or (contains? (:concepts k) (:to e)) (contains? (:sources k) (:to e)))))
                  (filter #(contains? (set ids) (:from %)) (:edges k)))
          "an edge's far end is in the window too")
      (is (= (count (:courses whole)) (count (:courses k))) "the small classes whole")
      (is (= {"centre" "join" "total" (count (:concepts whole)) "whole" false "ids" ids}
             (dissoc (get d "window") "hubs")))
      (is (= (mapv vec (proj/hubs db g)) (get-in d ["window" "hubs"])) "with the graph's hubs"))
    ;; Denis 2026-12-02: «find nodes with most connections and build around them»
    (let [deg (fn [id] (count (filter #(and (not= :grounded-in (:type %)) (or (= id (:from %)) (= id (:to %)))) (:edges whole))))
          order (sort-by (juxt (comp - deg) identity) (keys (:concepts whole)))]
      (is (= (take proj/hubs-n order) (map first (proj/hubs db g)))
          "the hubs: the most connected topics, most first, ties by id")
      (is (= (map deg (take proj/hubs-n order)) (map #(nth % 2) (proj/hubs db g))) "with their degrees")
      (is (= (first order) (:centre (proj/window-ids db g "nope" 3)))
          "an unknown centre: the most connected topic"))))

(deftest a-window-of-a-sparse-graph-is-filled
  ;; review 2026-12-02: topics without accepted links (a fresh intake) gave a
  ;; window of one topic — the walk runs out, the rest is filled
  (let [db (temp-db)
        evs [{:ev/id "e1" :ev/ns "g" :ev/actor "t" :ev/ts 1 :ev/type :change
              :ops (vec (for [i (range 10)] [:node-set (str "n" i) {:title (str "Тема " i) :status :accepted}]))}]
        g "urn:test:sparse"]
    (proj/rebuild! db g evs)
    (is (= 5 (count (:ids (proj/window-ids db g "n3" 5)))) "as many topics as the limit, linked or not")
    (is (= "n3" (first (:ids (proj/window-ids db g "n3" 5)))) "the centre first")
    (is (= 10 (count (:ids (proj/window-ids db g "n3" 50)))) "and every topic when there are fewer")))

(deftest a-window-caps-a-hub
  ;; a hub's links to topics outside the window: the first `hub-cap` of them,
  ;; and how many were left out; links between topics walked come all
  (let [db (temp-db)
        n 120
        evs [{:ev/id "e1" :ev/ns "g" :ev/actor "t" :ev/ts 1 :ev/type :change
              :ops (vec (concat (for [i (range n)] [:node-set (str "n" i) {:title (str "Тема " i) :status :accepted}])
                                [[:node-set "hub" {:title "Хаб" :status :accepted}]]
                                (for [i (range n)] [:edge-set "hub" :requires (str "n" i) {:provenance :authored}])
                                (for [i (range 1 5)] [:edge-set (str "n" i) :requires "n0" {:provenance :authored}])))}]
        g "urn:test:hub"
        ids ["hub" "n0" "n1" "n2" "n3" "n4"]
        _ (proj/rebuild! db g evs)
        d (json/read-str (proj/window-json db g {:centre "hub" :ids ids}))
        k (gs/rows->kg (read-dump (proj/window-json db g {:centre "hub" :ids ids})))
        hub-out (filter #(and (= "hub" (:from %)) (not (contains? (set ids) (:to %)))) (:edges k))]
    (is (= proj/hub-cap (count hub-out)) "the hub brings hub-cap links out of the window")
    (is (= (take proj/hub-cap (sort (remove (set ids) (map #(str "n" %) (range n))))) (sort (map :to hub-out)))
        "the same ones every time: by type, far end")
    (is (= {"hub" (- n 5 proj/hub-cap)} (get-in d ["window" "hidden"])) "and says how many it left out")
    (is (= 9 (count (filter #(and (contains? (set ids) (:from %)) (contains? (set ids) (:to %))) (:edges k))))
        "links between topics walked come all")
    (is (= (+ (count ids) proj/hub-cap) (count (:concepts k))) "far ends only of the links brought")
    (is (= n (count (:edges (gs/rows->kg (proj/window-rows db g ["hub"])))))
        "without a cap (MCP's open-node) every link")))

(deftest an-edge-page-lists-grounded-in-when-asked
  (let [db (temp-db)
        evs (read-log "../test/fixtures/sql.ru.edn")
        g "urn:test:page"
        whole (fold/kg evs)]
    (proj/rebuild! db g evs)
    (is (pos? (:total (proj/edge-page db g "grounded-in" nil 10))) "grounded-in when asked for")
    (is (= (count (remove #(= :grounded-in (:type %)) (:edges whole))) (:total (proj/edge-page db g nil nil 10))) "and left out otherwise")))

;; --- the safety net of `proj/projection-version` --------------------------------------
;; The version is bumped by hand when the rows the fold writes would differ; a
;; forgotten bump would leave old rows in place after a release. So the rows
;; of every log in kg/demo and kg/ontologies — history, heads, discarded keys
;; and the full-text entries (read back through fts5vocab) — are hashed, in a
;; form that ignores key order, and compared with the hashes committed beside
;; this file, taken at the current version. A comment or a refactoring that
;; writes the same rows changes nothing. kg/loretile is left out: it is
;; regenerated from the code's docstrings, so a comment changes the log itself.
;; Update the file with `UPDATE_FINGERPRINT=1 make test-server`.

(def ^:private fingerprint-file "test/loretile/server/projection-fingerprint.edn")
(def ^:private fingerprinted (remove #(str/includes? % "/kg/loretile/") logs))

(defn- sha [^String s]
  (subs (format "%064x" (BigInteger. 1 (.digest (java.security.MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8")))) 0 16))

(defn- canonical
  "`x` with every map and set in one order, whatever order it was built in."
  [x]
  (walk/postwalk (fn [v] (cond (map? v) (into (sorted-map-by #(compare (pr-str %1) (pr-str %2))) v)
                               (set? v) (vec (sort-by pr-str v))
                               :else v))
                 x))

(defn- rows-hash [db g]
  (let [json-col #(some-> % json/read-str)
        q (fn [sql f] (sort-by pr-str (map f (proj/rows db sql g))))]
    (sha (pr-str (canonical
                  {:nodes (q "SELECT id, from_seq, to_seq, class, status, title, short, parent, text, text_hash, data FROM nodes WHERE graph=?"
                             #(update % 10 json-col))
                   :edges (q "SELECT \"from\", type, \"to\", from_seq, to_seq, status, data FROM edges WHERE graph=?"
                             #(update % 6 json-col))
                   :discarded (q "SELECT key, seq FROM discarded WHERE graph=?" identity)
                   :heads (q "SELECT seq, last_id, props FROM heads WHERE graph=?" #(update % 2 (fn [p] (some-> p edn/read-string))))
                   :fts (q "SELECT n.id, n.from_seq, v.col, v.term, v.\"offset\" FROM fts_instances v JOIN nodes n ON n.rowid = v.doc WHERE n.graph=?"
                           identity)})))))

(deftest a-graphs-heads-are-read-once-while-they-stand
  ;; a bound graph's heads carry its ontology's copy; a build asks for them once per
  ;; event — read again only when they changed (100k typed topics: 155 s → 35 s, 2026-12-21)
  (let [db (temp-db)
        evs (tm/bound (read-log "../test/fixtures/sql.ru.edn"))]
    (proj/rebuild! db "urn:test:heads" evs)
    (let [a (proj/heads-of db "urn:test:heads") b (proj/heads-of db "urn:test:heads")]
      (is (seq (:profile a)) "a bound graph's heads hold its profile")
      (is (identical? a b) "unchanged: the same value, not read again — what is keyed by it stays found"))
    (proj/transact! db #(proj/exec! db "UPDATE heads SET props=? WHERE graph=?" (pr-str {:graph {:title "Другой"}}) "urn:test:heads"))
    (is (= "Другой" (get-in (proj/heads-of db "urn:test:heads") [:graph :title])) "changed: read again")))

(deftest the-rows-match-their-fingerprint
  (let [db (temp-db)
        _ (proj/exec! db "CREATE VIRTUAL TABLE IF NOT EXISTS temp.fts_instances USING fts5vocab(main, nodes_fts, 'instance')")
        now {:projection-version proj/projection-version
             :logs (into (sorted-map)
                         (for [path fingerprinted :let [evs (read-log path)]]
                           (do (proj/rebuild! db path evs)
                               [path {:events (sha (slurp path)) :rows (rows-hash db path)}])))}
        update-cmd "UPDATE_FINGERPRINT=1 make test-server"]
    (if (System/getenv "UPDATE_FINGERPRINT")
      (do (spit fingerprint-file (with-out-str (pp/pprint now)))
          (println "  projection fingerprint written:" fingerprint-file))
      (let [was (edn/read-string (slurp fingerprint-file))]
        (is (= (:projection-version was) proj/projection-version)
            (str "projection-version is " proj/projection-version ", the fingerprint was taken at "
                 (:projection-version was) ": update the fingerprint (" update-cmd ")"))
        (doseq [[path {:keys [events rows]}] (:logs now)
                :let [w (get-in was [:logs path])]]
          (if (not= events (:events w))
            (is false (str path " is new or changed: update the fingerprint (" update-cmd
                           ") — no bump needed when only the log changed"))
            (is (= (:rows w) rows)
                (str path ": the rows changed for the same events — bump projection-version "
                     "(server/src/loretile/server/projection.clj) and update the fingerprint (" update-cmd ")"))))))))


(deftest meaning-search-in-bytes-finds-what-floats-find
  ;; wiki/Big-Graphs.md slice 7: the kept matrix is 8-bit integers (a scale per
  ;; row) — on clustered vectors (a shared direction, topics, noise: like
  ;; sentence embeddings) its top 10 is the exact cosine top 10, give or take
  ;; a neighbour whose score differs by less than the rounding
  (let [dim 384 rng (java.util.Random. 1)
        unit (fn [^floats a] (let [s (Math/sqrt (areduce a j s 0.0 (+ s (* (aget a j) (aget a j)))))]
                               (amap a j _ (float (/ (aget a j) s)))))
        gauss #(unit (let [a (float-array dim)] (dotimes [j dim] (aset a j (float (.nextGaussian rng)))) a))
        shared (gauss) topics (vec (repeatedly 20 gauss))
        member #(let [^floats t (topics (.nextInt rng 20)) ^floats e (gauss) ^floats s shared]
                  (unit (amap t j _ (float (+ (* 0.5 (aget s j)) (aget t j) (* 0.8 (aget e j)))))))
        vs (vec (for [i (range 2000)] [(str "n" i) (member)]))
        mx (#'proj/quantize vs dim)
        cos (fn [^floats a ^floats b] (areduce a j s 0.0 (+ s (* (aget a j) (aget b j)))))
        exact (fn [q] (set (take 10 (map first (sort-by #(- (cos q (second %))) vs)))))
        hits (vec (for [_ (range 20) :let [q (member)]]
                    (count (filter (exact q) (#'proj/nearest-in mx (vec q) 10)))))]
    (is (= (* 2000 dim) (alength ^bytes (:m mx))) "a byte a value")
    (is (every? #(>= % 9) hits) (str "at least 9 of the exact 10: " hits))
    (is (= "n7" (first (#'proj/nearest-in mx (vec (second (vs 7))) 3))) "a row's own vector finds it first")
    (is (= [] (#'proj/nearest-in mx [1.0 2.0] 3)) "a vector of another size: nothing")))

(deftest a-statement-that-failed-runs-again
  (let [db (temp-db)
        big (apply str (repeat 5000 "z"))
        add (fn [t] (proj/exec! db "INSERT INTO llm_spend (day, tokens) VALUES (?, 1)" (str t (random-uuid))))
        ;; the disk is full: no page more than the file has
        full (fn [f] (proj/rows db (str "PRAGMA max_page_count=" (ffirst (proj/rows db "PRAGMA page_count"))))
               (let [said (try (dotimes [_ 50] (f)) (catch Exception e (ex-message e)))]
                 (proj/rows db "PRAGMA max_page_count=1000000")
                 said))]
    (doseq [[what f] [["alone" #(add big)] ["in a transaction" #(proj/transact! db (fn [] (add "") (dotimes [_ 50] (add big))))]]]
      (is (re-find #"database or disk is full" (str (full f))) (str what ": why it failed is told"))
      (is (= 1 (add "")) (str what ": with space again the same statement writes")))))

;; a type's identity names ONE node (2026-12-02): looked up through an index
(deftest an-identity-is-looked-up-through-its-index
  (let [f (File/createTempFile "projection-keys" ".sqlite3")
        path (.getPath f)
        db (proj/open path)
        ev (fn [id ops] {:ev/id id :ev/ns "t" :ev/actor "t" :ev/ts 1 :ev/type :change :ops ops})
        okg (fold/kg [(ev "o1" [[:graph-set {:ontology "ontology" :title "Releases"}]
                                [:node-set "Candidate" {:title "Candidate" :properties {"identity" "digest" "fields" {"digest" {"value" "text" "required" true}}}}]
                                [:node-set "Release" {:title "Release"}]])])
        g "urn:test:graph:keys"
        cand (fn [d] {:title d :kind :Candidate :properties {"digest" d}})
        evs [(ev "d1" [[:graph-set {:title "Поставка"}] (fold/ontology-copy-op okg "urn:test:releases" "v1")])
             (ev "d2" [[:node-set "c1" (cand "abc")] [:node-set "c2" (cand ":odd")]
                       [:node-set "r1" {:title "R1" :kind :Release :properties {"digest" "abc"}}]])]
        _ (proj/rebuild! db g evs)
        kg (fold/kg evs)
        r (proj/reader db g)
        key-indexes #(proj/rows % "SELECT name FROM sqlite_master WHERE type='index' AND name LIKE 'nodes_key_%'")]
    (testing "the reader finds a node by its type and key, like the fold's"
      (is (= ["c1"] (vec (fold/keyed r :Candidate "digest" "abc"))))
      (is (= ["c2"] (vec (fold/keyed r :Candidate "digest" ":odd"))) "a value stored tagged")
      (is (empty? (fold/keyed r :Candidate "digest" "zzz")))
      (is (= (vec (fold/keyed (fold/map-reader kg) :Candidate "digest" "abc")) (vec (fold/keyed r :Candidate "digest" "abc")))))
    (testing "the lookup uses the identity's index"
      (let [plan (str/join " " (map last (proj/rows db (str "EXPLAIN QUERY PLAN " (#'proj/keyed-sql "digest")) g ":Candidate" "abc")))]
        (println "  identity lookup plan:" plan)
        (is (re-find #"USING INDEX nodes_key_" plan) plan)))
    (testing "the tables refuse a second node with a taken key, like the fold"
      (let [dup (ev "d3" [[:node-set "c3" (cand "abc")]])
            err (fold/guard kg dup)]
        (is (= {:error :identity-taken :detail [["Candidate" "digest" "abc" ["c1" "c3"]]]} err))
        (is (= err (:error (proj/append! db g (count evs) [dup] #(throw (ex-info "persisted" {}))))))
        (is (nil? (proj/append! db g (count evs) [(ev "d4" [[:node-set "c3" (cand "def")]])] (constantly nil))) "a new key is stored")))
    (testing "a file from before the indexes gets them when it is opened"
      (doseq [[n] (key-indexes db)] (proj/exec! db (str "DROP INDEX " n)))
      (proj/close db)
      (let [db2 (proj/open path)]
        (is (= 1 (count (key-indexes db2))))
        (proj/close db2)))
    (.delete f)))
