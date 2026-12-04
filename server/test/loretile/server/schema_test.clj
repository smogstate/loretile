(ns loretile.server.schema-test
  "The ontology as one JSON Schema document (POST /api/schema, MCP's
   get-schema — loretile.server.patch/schema): its shape, the domain and
   range of keyed ends spelled out through interfaces, a version that moves
   exactly when the ontology does, the cheap «unchanged» answer, the MCP tool
   equal to the endpoint. What a validator makes of it — and that it agrees
   with /api/validate — is test/schema-check.js (ajv)."
  (:require [clojure.data.json :as json]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.mcp :as mcp]
            [loretile.server.patch :as patch])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-schema" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def O "urn:test:schema:onto")
(def D "urn:test:schema:data")

(defn- json-in "A request as main/read-body parses it." [m] (json/read-str (json/write-str m) :key-fn keyword))
(defn- write! [m] (let [[status body] (patch/apply! (json-in m) "t")] (assert (= 200 status) (pr-str body)) body))
(defn- schema [m] (patch/schema (json-in m)))

(defn- setup! []
  (when-not (graphs/exists? D)
    (write! {:graph O :id "o1" :create {:title "Releases" :ontology "ontology"}
             :nodes [{:id "Shippable" :type "interface" :title "Shippable"}
                     {:id "Candidate" :title "Candidate" :properties {:identity "digest" :fields {:digest {:value "text" :required true}
                                                                                              :version {:value "integer" :min 1}}}}
                     {:id "Hotfix" :title "Hotfix" :properties {:identity "code" :fields {:code {:value "text" :required true}}}}
                     {:id "Release" :title "Release" :properties {:identity "name" :fields {:name {:value "text" :required true}}}}
                     {:id "Team" :title "Team"}]
             :edges [{:from "Candidate" :relation "implements" :to "Shippable"}
                     {:from "Hotfix" :relation "implements" :to "Shippable"}
                     {:from "Shippable" :relation "ships-in" :to "Release" :label "ships in"
                      :properties {:max 1 :fields {:approved {:value "boolean" :required true}}}}
                     {:from "Team" :relation "owns" :to "Release" :label "owns"}]})
    (write! {:graph D :id "d1" :create {:title "Delivery" :ontology O}
             :nodes [{:id "r1" :type "Release" :title "R1" :properties {:name "r-1"}}]})))

(deftest one-document-for-the-whole-ontology
  (setup!)
  (let [[status doc] (schema {:graph D})
        v (get doc "x-version")
        edge (get-in doc ["$defs" "edge"])
        branch (fn [rel] (some #(when (= rel (get-in % ["if" "properties" "relation" "const"])) (% "then")) (edge "allOf")))]
    (is (= 200 status))
    (is (= "https://json-schema.org/draft/2020-12/schema" (doc "$schema")))
    (is (re-matches #"[0-9a-f]{16}" v))
    (is (= (str "urn:loretile:schema:" v) (doc "$id")))
    (is (= {"$ref" "#/$defs/node"} (get-in doc ["properties" "nodes" "items"])))
    (is (= ["Candidate" "Hotfix" "Release" "Team"] (get-in doc ["$defs" "node" "properties" "type" "enum"])) "an unknown type refused")
    (is (= ["grounded-in" "owns" "ships-in"] (get-in edge ["properties" "relation" "enum"])) "an unknown relation refused (grounded-in: every profile has it); implements and extends are the ontology graph's own")
    (is (= ["Candidate" "Hotfix"] (get-in (branch "ships-in") ["properties" "from" "properties" "type" "enum"]))
        "an interface's end: every type implementing it")
    (is (= ["Release"] (get-in (branch "ships-in") ["properties" "to" "properties" "type" "enum"])))
    (is (= ["Candidate" "Hotfix" "Release"] (get-in doc ["$defs" "keyed-end" "properties" "type" "enum"])) "a keyed end: a type with an identity")
    (is (= ["digest"] (get-in doc ["types" "Candidate" "required"])) "types: a new node's properties, required included")
    (is (nil? (get-in (branch "ships-in") ["properties" "properties" "required"])) "an edge in a patch: a merge, nothing required")
    (is (= 1 (get-in doc ["relations" "ships-in" "x-rules" 0 "max"])))
    (is (= (json/write-str doc) (json/write-str (second (schema {:graph D})))) "the same ontology, the same text")
    (testing "the ontology graph itself: the same schema, the same version, as its data graph takes it"
      (is (= doc (second (schema {:ontology O})))))
    (testing "one type: its properties, stamped with the version"
      (let [[s t] (schema {:graph D :type "Candidate"})]
        (is (= 200 s))
        (is (= v (t "x-version")))
        (is (= ["digest"] (t "required")))))))

(deftest the-version-moves-with-the-ontology-only
  (setup!)
  (let [v0 (get (second (schema {:graph D})) "x-version")]
    (is (= [200 {:unchanged true :version v0}] (schema {:graph D :version v0})) "the version held is current: unchanged, nothing sent")
    (is (= 200 (first (schema {:graph D :version "0000000000000000"}))))
    (is (contains? (second (schema {:graph D :version "0000000000000000"})) "$defs") "an old version: the whole document")
    (write! {:graph D :id "d2" :nodes [{:id "r2" :type "Release" :title "R2" :properties {:name "r-2"}}]})
    (is (= v0 (get (second (schema {:graph D})) "x-version")) "a data node written: the same version")
    (write! {:graph O :id "o2" :nodes [{:id "Candidate" :properties {:fields {:digest {:value "text" :required true}
                                                                             :version {:value "integer" :min 1 :max 99}}}}]})
    (let [v1 (get (second (schema {:ontology O})) "x-version")]
      (is (not= v0 v1) "a type's field changed in the ontology graph: a new version")
      (is (= v0 (get (second (schema {:graph D})) "x-version")) "the data graph keeps its copy until it takes the new one")
      (write! {:graph D :id "d3" :set {:ontology "latest"}})
      (is (= v1 (get (second (schema {:graph D})) "x-version")) "taken: the data graph's version is the ontology's")
      (is (= 99 (get-in (second (schema {:graph D})) ["types" "Candidate" "properties" "version" "maximum"]))))))

(deftest the-version-is-the-same-on-the-jvm-and-in-js
  ;; a whole-number double prints 10.0 on the JVM, 10 in JS: canonical first. The
  ;; value is FNV-1a (two offset bases) of «{"max" 10, "min" 0.5}», worked out
  ;; outside both; fold_test asserts the same value in JS
  (is (= "251870d157e9eeeb" (#'loretile.patch/version-of {"min" 0.5 "max" 10.0})))
  (is (= (#'loretile.patch/version-of {"max" 10.0}) (#'loretile.patch/version-of {"max" 10}))))

(deftest bad-requests
  (setup!)
  (is (= 400 (first (schema {:graph D :ontology O}))))
  (is (= 400 (first (schema {:ontology D}))) "a data graph named as an ontology")
  (is (= 400 (first (schema {:graph "nope"}))))
  (is (= 400 (first (schema {:graph D :version 3}))))
  (is (= 404 (first (schema {:graph "urn:test:schema:none"}))))
  (is (= 404 (first (schema {:graph D :type "Nope"})))))

(deftest the-mcp-tool-answers-as-the-endpoint
  (setup!)
  (let [call (fn [a] (:result (mcp/handle {:jsonrpc "2.0" :id 1 :method "tools/call" :params {:name "get-schema" :arguments a}})))
        v (get (second (schema {:graph D})) "x-version")]
    (is (= (json/write-str (second (schema {:graph D}))) (get-in (call {:graph D}) [:content 0 :text])))
    (is (= (json/write-str {:unchanged true :version v}) (get-in (call {:graph D :version v}) [:content 0 :text])))
    (is (:isError (call {:graph "urn:test:schema:none"})))
    (is (= (json/write-str (second (schema {:graph D}))) (first (mcp/run-read-tool D "get-schema" {}))) "the app's assistant reads it too")))
