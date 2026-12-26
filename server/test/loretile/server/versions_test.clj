(ns loretile.server.versions-test
  "Published versions (wiki/Ontology-Includes.md § 2.0, slice 1b): an
   immutable snapshot per version; an ontology's semver checked against the
   change (additions minor, anything breaking major); a data graph's releases
   counted, hashed per node; a versioned URN read back; a viewer refused; the
   hash stable across a re-seed of the same declarations."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.fold :as fold]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.versions :as versions])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-versions" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- ev [gid ops] {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor "a-anna" :ev/ts (System/currentTimeMillis) :ev/type :change :ops ops})

(defn- write! [gid & ops]
  (let [r (graphs/append! gid [(ev gid (vec ops))] 0)]
    (assert (nil? (:error r)) (pr-str r))
    r))

(def ^:private model-ops
  [[:graph-set {:ontology "ontology" :title "Lending"}]
   [:node-set "Loan" {:title "Loan" :properties {"fields" {"state" {"value" "text" "enum" ["open" "closed" "late"]}}}}]
   [:node-set "Party" {:title "Party"}]
   [:edge-set "Loan" :owed-by "Party" {:label "is owed by"}]])

(defn- onto! [gid] (graphs/append! gid [(ev gid model-ops)] 0))

(defn- publish! [gid v & [note]] (versions/publish! gid {:version v :note note :who "Anna"}))

(deftest an-ontology-publishes-checked-versions
  (let [O "urn:test:versions:lending"]
    (onto! O)
    (testing "the first version, any number"
      (let [[s b] (publish! O "1.0.0" "first")]
        (is (= 200 s) (pr-str b))
        (is (= "urn:test:versions:lending:1.0.0" (:urn b)))
        (is (re-matches #"[0-9a-f]{64}" (:hash b)))))
    (testing "not semver, unchanged, not greater"
      (is (= :not-semver (:error (second (publish! O "v2")))))
      (is (= :unchanged (:error (second (publish! O "1.1.0")))))
      (write! O [:node-set "Guarantor" {:title "Guarantor"}])
      (is (= :not-greater (:error (second (publish! O "1.0.0")))))
      (is (= :not-greater (:error (second (publish! O "0.9.0"))))))
    (testing "additions — a type, an optional field, a relation, a wider enum — take a minor"
      (write! O [:node-set "Loan" {:title "Loan" :properties {"fields" {"state" {"value" "text" "enum" ["open" "closed" "late" "sold"]}
                                                                       "note" {"value" "text"}}}}]
              [:edge-set "Guarantor" :backs "Loan" {:label "backs"}])
      (is (= 200 (first (publish! O "1.1.0")))))
    (testing "a removal, a required field, a narrowed enum: a minor refused with every reason, a major allowed"
      (write! O [:node-remove "Guarantor"])
      (write! O [:node-set "Loan" {:title "Loan" :properties {"fields" {"state" {"value" "text" "enum" ["open" "closed"]}
                                                                       "note" {"value" "text" "required" true}}}}])
      (let [[s b] (publish! O "1.2.0")]
        (is (= [409 :needs-major] [s (:error b)]))
        (is (= #{[:removed "Guarantor" nil] [:removed "backs" nil] [:required "Loan" "note"] [:narrowed "Loan" "state"]}
               (set (map (juxt :code :what :field) (:reasons b))))
            (pr-str (:reasons b)))
        (is (= "2.0.0" (:suggest b))))
      (is (= 200 (first (publish! O "2.0.0")))))
    (testing "a narrowed relation end is breaking"
      (write! O [:node-set "Bank" {:title "Bank"}] [:edge-set "Loan" :owed-by "Bank" {:label "is owed by"}])
      (is (= 200 (first (publish! O "2.1.0"))))
      (write! O [:edge-remove "Loan" :owed-by "Bank"])
      (is (= [[:ends-narrowed "owed-by"]] (mapv (juxt :code :what) (:reasons (second (publish! O "2.2.0")))))))
    (testing "immutable: listed newest first, each version read back as published"
      (is (= ["2.1.0" "2.0.0" "1.1.0" "1.0.0"] (mapv :version (versions/versions O))))
      (is (= "first" (:note (last (versions/versions O)))))
      (let [v1 (versions/version {:urn "urn:test:versions:lending:1.0.0"})]
        (is (= "1.0.0" (:version v1)))
        (is (= #{"Loan" "Party"} (set (map #(get % "id") (get-in v1 [:snapshot "nodes"]))))
            "the snapshot as it was, though the graph moved on"))
      (is (nil? (versions/version {:urn "urn:test:versions:lending:9.0.0"})))
      (is (thrown? Exception (#'versions/x! "INSERT INTO versions (graph, version) VALUES (?,?)" O "1.0.0"))
          "a version's key is taken for good"))
    (testing "deleting the graph takes its versions"
      (graphs/delete! O)
      (is (empty? (versions/versions O))))))

(deftest a-link-rule-on-a-new-end-is-an-addition
  ;; Flow's pack 1.4.0 (Document → StepRun caused-by, max 1) and 1.5.0
  ;; (DecisionStep → HumanTask human-task, max 1) were refused as «narrowed»
  (let [O "urn:test:versions:rules"]
    (write! O [:graph-set {:ontology "ontology" :title "Rules"}]
            [:node-set "Step" {:kind :interface :title "Step"}]
            [:node-set "Task" {:title "Task"}] [:node-set "Human" {:title "Human"}]
            [:edge-set "Human" :implements "Step" {}]
            [:edge-set "Human" :gives "Task" {:label "gives" :properties {"min" 1 "max" 1}}])
    (is (= 200 (first (publish! O "1.0.0"))))
    (testing "a new type at an end, with a max and a min: a minor"
      (write! O [:node-set "Decision" {:title "Decision"}]
              [:edge-set "Decision" :gives "Task" {:label "gives" :properties {"max" 1}}]
              [:node-set "Robot" {:title "Robot"}]
              [:edge-set "Robot" :gives "Task" {:label "gives" :properties {"min" 1}}])
      (is (= 200 (first (publish! O "1.1.0")))))
    (testing "a max on a pair whose edges could already be there (an interface end), a min on a type already there: a major"
      (write! O [:edge-set "Step" :gives "Task" {:label "gives"}])
      (is (= 200 (first (publish! O "1.2.0"))))
      (write! O [:node-set "Bot" {:title "Bot"}] [:edge-set "Bot" :implements "Step" {}])
      (is (= 200 (first (publish! O "1.3.0"))))
      (write! O [:edge-set "Bot" :gives "Task" {:label "gives" :properties {"max" 1}}])
      (is (= [[:narrowed "gives"]] (mapv (juxt :code :what) (:reasons (second (publish! O "1.4.0"))))))
      (write! O [:edge-set "Bot" :gives "Task" {:label "gives" :properties {"min" 1}}])
      (is (= [[:narrowed "gives"]] (mapv (juxt :code :what) (:reasons (second (publish! O "1.4.0")))))))))

(deftest a-limit-every-enum-value-meets-is-an-addition
  ;; «Lending» 1.5.0: ApprovalDecision came to implement Verdict, whose outcome has min 1 — over an enum of words
  (let [O "urn:test:versions:enum"]
    (write! O [:graph-set {:ontology "ontology" :title "Enum"}]
            [:node-set "Decision" {:title "Decision" :properties {"fields" {"outcome" {"value" "text" "enum" ["approve" "reject"] "required" true}
                                                                            "note" {"value" "text"}}}}])
    (is (= 200 (first (publish! O "1.0.0"))))
    (write! O [:node-set "Verdict" {:kind :interface :title "Verdict" :properties {"fields" {"outcome" {"value" "text" "min" 1 "required" true}
                                                                                            "note" {"value" "text" "min" 1}}}}]
            [:edge-set "Decision" :implements "Verdict" {}])
    (is (= [[:narrowed "Decision" "note"]] (mapv (juxt :code :what :field) (:reasons (second (publish! O "1.1.0")))))
        "the outcome's every value still taken; free text made to have a letter is narrowed")))

(deftest a-data-graph-publishes-counted-releases
  (let [O "urn:test:versions:model" D "urn:test:versions:loans"]
    (onto! O)
    (write! D [:graph-set {:ontology O :title "Loans"}])
    (write! D [:node-set "l1" {:kind :Loan :title "Loan 1"}] [:node-set "p1" {:kind :Party :title "Anna"}] [:edge-set "l1" :owed-by "p1" {}])
    (testing "a release is made on a PUBLISHED ontology version (E20): refused until there is one"
      (let [[s b] (publish! D nil)]
        (is (= [409 :ontology-unpublished O] [s (:error b) (:ontology b)]) (pr-str b))
        (is (re-find #"publish the ontology first: «Lending»" (:text b)))))
    (let [[_ ob] (publish! O "1.0.0")
          [s b] (publish! D "9.9.9")]
      (is (= 200 s) (pr-str b))
      (is (= "r1" (:version b)) "the server counts; a number sent is not used")
      (is (nil? (:urn b)))
      (is (= {:urn (str O ":1.0.0") :version "1.0.0" :hash (:hash ob)} (:ontology b)) "the release's ontology pin")
      (is (= (:ontology b) (:ontology (versions/version {:graph D :version "r1"}))) "recorded with the release"))
    (is (= :unchanged (:error (second (publish! D nil)))))
    (write! D [:node-set "l2" {:kind :Loan :title "Loan 2"}])
    (is (= "r2" (:version (second (publish! D nil)))))
    (let [r1 (versions/version {:graph D :version "r1"})
          r2 (versions/version {:graph D :version "r2"})]
      (is (= #{"l1" "p1"} (set (keys (:node-hashes r1)))))
      (is (= #{"l1" "l2" "p1"} (set (keys (:node-hashes r2)))))
      (is (= (get-in r1 [:node-hashes "l1"]) (get-in r2 [:node-hashes "l1"])) "an unchanged node hashes the same"))))

(deftest a-viewer-publishes-nothing
  (let [as (fn [& roles] {:id "u-0123456789abcdef" :name "x" :roles (vec roles)})]
    (is (some? (main/role-refusal (as "viewer") "publish" {})))
    (is (nil? (main/role-refusal (as "editor") "publish" {})))
    (is (nil? (main/role-refusal (as "viewer") "versions" {})))))

(deftest the-hash-holds-across-a-reseed
  (let [G "urn:loretile:demo:versions-test"
        hash (fn [] (versions/hash-of (versions/snapshot (:kg (graphs/kg-of G)))))]
    (binding [graphs/*seeding* true] (onto! G))
    (is (= :read-only (:error (second (publish! G "1.0.0")))) "a demo original only while seeding")
    (let [h (hash)
          [s b] (binding [graphs/*seeding* true] (publish! G "1.0.0"))]
      (is (= 200 s) (pr-str b))
      (is (= h (:hash b)))
      ;; the same declarations under new event ids and times
      (binding [graphs/*seeding* true] (graphs/replace! G [(ev G model-ops)]))
      (is (= h (hash)))
      (is (= :unchanged (:error (second (binding [graphs/*seeding* true] (publish! G "1.0.1")))))))))

;; --- E20: pinned data graphs (wiki/Flow.md § 3–4) ------------------------------------

(defn- kg [gid] (:kg (graphs/kg-of gid)))
(defn- types [gid] (set (map :id (get-in (kg gid) [:profile :node-types]))))

(deftest a-pinned-graph-keeps-its-version
  (let [O "urn:test:pins:lending" P "urn:test:pins:frozen" D "urn:test:pins:live"]
    (onto! O)
    (publish! O "1.0.0")
    (write! D [:graph-set {:ontology O :title "Live"}])
    (write! O [:node-set "Guarantor" {:title "Guarantor"}])
    (testing "created from a versioned URN: the copy of that version, not the head"
      (let [[s b] (versions/create-pinned! P {:ontology (str O ":1.0.0") :title "Frozen" :actor "a-anna"})]
        (is (= 200 s) (pr-str b))
        (is (= (str O ":1.0.0") (get-in (kg P) [:graph :pinned-ontology :urn])))
        (is (= #{:Loan :Party} (types P)) "Guarantor came after 1.0.0")
        (is (= (:event-id (versions/version {:urn (str O ":1.0.0")})) (get-in (kg P) [:graph :ontology-version])))
        (is (= "Frozen" (get-in (kg P) [:graph :title])))))
    (testing "refused: a taken URN, an unpublished version"
      (is (= 409 (first (versions/create-pinned! P {:ontology (str O ":1.0.0")}))))
      (is (= 404 (first (versions/create-pinned! "urn:test:pins:other" {:ontology (str O ":7.0.0")})))))
    (testing "its ontology's question is counted, though a graph pinned before 2026-12-26 holds the pattern in strings, as the snapshot does"
      (write! "urn:test:pins:asks" [:graph-set {:ontology "ontology" :title "Asks"}] [:node-set "Person" {:title "Person"}] [:node-set "Move" {:title "Move"}]
              [:edge-set "Person" :makes "Move" {:label "makes"}]
              [:node-set "q1" {:is :cq :question "Who makes a move?" :pattern {:relation :makes :from-type :Person}}])
      (is (= 200 (first (publish! "urn:test:pins:asks" "1.0.0"))))
      (doseq [[g copy-op] [["urn:test:pins:asked" versions/copy-op-of]
                           ["urn:test:pins:asked-old" (let [f versions/copy-op-of]
                                                        (fn [v] (update-in (f v) [1 :ontology-cqs 0 :pattern] (fn [p] (into {} (for [[k x] p] [(name k) (name x)]))))))]]]
        (with-redefs [versions/copy-op-of copy-op] (is (= 200 (first (versions/create-pinned! g {:ontology "urn:test:pins:asks:1.0.0"})))))
        (is (= [{:relation :makes :from-type :Person}] (map :pattern (:cqs (graphs/report g)))))
        (is (= [0] (map (comp :asked :check) (:cqs (graphs/report g)))))
        (is (= [0] (map (comp :asked :check) (fold/cq-report (kg g)))))))
    (testing "an ontology write reaches the live graph, never the pinned one"
      (write! O [:node-set "Bank" {:title "Bank"}])
      (graphs/sync-settled! 15000)
      (is (= [D] (graphs/data-graphs-of O)))
      (is (contains? (types D) :Bank))
      (is (= #{:Loan :Party} (types P))))
    (testing "the pinned graph's own release carries its pin"
      (write! P [:node-set "l1" {:kind :Loan :title "Loan 1"}])
      (is (= (str O ":1.0.0") (get-in (second (publish! P nil)) [:ontology :urn]))))))

(deftest a-pinned-graph-is-seeded-from-a-data-release
  (let [O "urn:test:pins:defs-model" D "urn:test:pins:defs" C "urn:test:pins:cases"]
    (onto! O)
    (publish! O "1.0.0")
    (write! D [:graph-set {:ontology O :title "Definitions"}])
    (write! D [:node-set "l1" {:kind :Loan :title "Loan 1" :properties {"state" "open"}}] [:node-set "p1" {:kind :Party :title "Anna"}]
            [:edge-set "l1" :owed-by "p1" {}])
    (is (= "r1" (:version (second (publish! D nil)))))
    (write! D [:node-set "l2" {:kind :Loan :title "Loan 2"}])
    (testing "a release not approved yet makes no pinned graph, nor is it exported (M5)"
      (is (= 409 (first (versions/create-pinned! C {:from-release {:graph D :version "r1"} :title "Cases"}))))
      (is (not (graphs/exists? C)))
      (is (= [409 :not-approved] ((juxt first (comp :error second)) (versions/export D "r1")))))
    (versions/approved! D "r1" "checker")
    (let [[s b] (versions/create-pinned! C {:from-release {:graph D :version "r1"} :title "Cases"})
          k (kg C)]
      (is (= 200 s) (pr-str b))
      (is (= (str O ":1.0.0") (get-in k [:graph :pinned-ontology :urn])) "pinned to the release's ontology version")
      (is (= #{"l1" "p1"} (set (keys (:concepts k)))) "the release's nodes, not the head's")
      (is (= "open" (get-in k [:concepts "l1" :properties "state"])))
      (is (= [["l1" :owed-by "p1"]] (mapv (juxt :from :type :to) (:edges k))))
      (is (= {:graph D :version "r1"} (select-keys (:from-release b) [:graph :version]))))
    (is (= 404 (first (versions/create-pinned! "urn:test:pins:none" {:from-release {:graph D :version "r9"}}))))))

(deftest a-pinned-graph-leaves-test-data-out
  ;; a type declared `copy: false` (Flow's TestCase), included under any prefix: its nodes and their edges stay in the release
  (let [O "urn:test:pins:tc-model" D "urn:test:pins:tc-defs" C "urn:test:pins:tc-cases"]
    (onto! O)
    (write! O [:node-set "TestCase" {:title "Test case" :properties {"copy" false "fields" {"given" {"value" "text"}}}}]
            [:edge-set "TestCase" :tests "Loan" {:label "tests"}])
    (publish! O "1.0.0")
    (write! D [:graph-set {:ontology O :title "Definitions"}])
    (write! D [:node-set "l1" {:kind :Loan :title "Loan 1"}]
            [:node-set "t1" {:kind :TestCase :title "Anna's loan" :properties {"given" "{\"name\": \"Anna Muster\"}"}}]
            [:edge-set "t1" :tests "l1" {}])
    (is (= "r1" (:version (second (publish! D nil)))))
    (is (= 2 (count (get-in (versions/version {:graph D :version "r1"}) [:snapshot "nodes"]))) "the release keeps its test case")
    (versions/approved! D "r1" "checker")
    (let [[s b] (versions/create-pinned! C {:from-release {:graph D :version "r1"} :title "Cases"})
          k (kg C)]
      (is (= 200 s) (pr-str b))
      (is (= #{"l1"} (set (keys (:concepts k)))) "no test case in the cases graph")
      (is (empty? (:edges k)) "nor its edges"))))
