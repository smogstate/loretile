(ns loretile.server.versions-test
  "Published versions (wiki/Ontology-Includes.md § 2.0, slice 1b): an
   immutable snapshot per version; an ontology's semver checked against the
   change (additions minor, anything breaking major); a data graph's releases
   counted, hashed per node; a versioned URN read back; a viewer refused; the
   hash stable across a re-seed of the same declarations."
  (:require [clojure.test :refer [deftest is testing]]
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

(deftest a-data-graph-publishes-counted-releases
  (let [O "urn:test:versions:model" D "urn:test:versions:loans"]
    (onto! O)
    (write! D [:graph-set {:ontology O :title "Loans"}])
    (write! D [:node-set "l1" {:kind :Loan :title "Loan 1"}] [:node-set "p1" {:kind :Party :title "Anna"}] [:edge-set "l1" :owed-by "p1" {}])
    (let [[s b] (publish! D "9.9.9")]
      (is (= 200 s) (pr-str b))
      (is (= "r1" (:version b)) "the server counts; a number sent is not used")
      (is (nil? (:urn b))))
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
