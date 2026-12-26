(ns loretile.server.validate-test
  "Validating JSON against an ontology (POST /api/validate, MCP's
   validate-json — loretile.patch/validate): each shape, every rule code,
   every problem of an item, nothing stored; a data graph's nodes, links and
   identities counted; 400 on a bad shape; the MCP tool answers as the
   endpoint does."
  (:require [clojure.data.json :as json]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.mcp :as mcp]
            [loretile.server.patch :as patch])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-validate" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def O "urn:test:validate:onto")
(def D "urn:test:validate:data")
(def d1 (apply str (repeat 64 "a")))
(def d2 (apply str (repeat 64 "b")))

(defn- json-in "A request as main/read-body parses it." [m] (json/read-str (json/write-str m) :key-fn keyword))
(defn- write! [m] (let [[status body] (patch/apply! (json-in m) "t")] (assert (= 200 status) (pr-str body)) body))
(defn- check [m] (patch/validate (json-in m)))

(defn- setup! []
  (when-not (graphs/exists? D)
    (write! {:graph O :id "o1" :create {:title "Releases" :ontology "ontology"}
             :nodes [{:id "sha256" :type "value-type" :title "SHA-256" :properties {:base "text" :pattern "^[a-f0-9]{64}$"}}
                     {:id "Candidate" :title "Candidate"
                      :properties {:identity "digest"
                                   :fields {:digest {:value "sha256" :required true}
                                            :version {:value "integer" :min 1 :max 999 :required true}
                                            :environment {:value "text" :enum ["dev" "prod"] :labels {:dev "Development" :prod "Production"}}
                                            :notes {:value "text" :max 10}
                                            :tags {:value "list" :items "text" :distinct true}}}}
                     {:id "Release" :title "Release"}
                     {:id "Team" :title "Team"}]
             :edges [{:from "Candidate" :relation "ships-in" :to "Release" :label "ships in"
                      :properties {:min 1 :max 1 :fields {:approved {:value "boolean" :required true}}}}]})
    (write! {:graph D :id "d1" :create {:title "Delivery" :ontology O}
             :nodes [{:id "c1" :type "Candidate" :title "C1" :properties {:digest d1 :version 1}}
                     {:id "r1" :type "Release" :title "R1"}]
             :edges [{:from "c1" :relation "ships-in" :to "r1" :properties {:approved true}}]})))

(defn- item [answer ref] (some #(when (= ref (:ref %)) %) (:items answer)))
(defn- rules [it] (set (map :rule (:problems it))))
(defn- of [it rule] (some #(when (= rule (:rule %)) %) (:problems it)))

(def every-rule #{"required" "kind" "min" "max" "pattern" "enum" "distinct" "unknown-field" "unknown-type" "unknown-relation"
                  "relation-not-allowed" "too-many-links" "identity-taken" "unknown-node" "no-identity" "unreadable-id"})

(def seen (atom #{}))
(defn- note! [[_ body :as r]] (swap! seen into (mapcat #(map :rule (:problems %)) (:items body))) r)

(deftest one-object-many-problems
  (setup!)
  (let [[status a] (note! (check {:ontology O :type "Candidate"
                                  :object {:digest "abc" :version 0 :environment "qa" :notes "far too long" :extra 1 :tags ["x" "x"]}}))
        it (item a "object")]
    (is (= 200 status))
    (is (false? (:ok a)))
    (is (= ["object"] (map :ref (:items a))) "one item, named «object»; no id of its own")
    (is (nil? (:id it)))
    (is (= #{"pattern" "min" "enum" "max" "unknown-field" "distinct"} (rules it)) "every field's problem, all at once")
    (is (= {:field "digest" :rule "pattern" :value "abc"} (select-keys (of it "pattern") [:field :rule :value])))
    (is (= "version" (:field (of it "min"))))
    (is (re-find #"dev" (:message (of it "enum"))))
    (is (= "extra" (:field (of it "unknown-field"))) "the object's own keys are its fields: an unknown one is named")
    (is (every? #(string? (:message %)) (:problems it))))
  (testing "a request's keys never mix with the object's: an object may have a field called type or graph"
    (let [[_ a] (check {:ontology O :type "Candidate" :object {:digest d1 :version 3 :type "x"}})]
      (is (= [{:field "type" :rule "unknown-field"}] (map #(select-keys % [:field :rule]) (:problems (item a "object")))))))
  (testing "a whole object: ok"
    (is (= {:ok true :items [{:ref "object" :ok true :problems []}]} (second (check {:ontology O :type "Candidate" :object {:digest d1 :version 3}}))))))

(deftest objects-each-against-the-type
  (setup!)
  (let [[status a] (note! (check {:ontology O :type "Candidate"
                                  :objects [{:digest d1 :version 1} {:version 2} {:digest d2 :version "seven"} {:digest d1 :version 4}]}))]
    (is (= 200 status))
    (is (= ["objects[0]" "objects[1]" "objects[2]" "objects[3]"] (map :ref (:items a))) "in the request's order")
    (is (= {:field "digest" :rule "required"} (select-keys (first (:problems (item a "objects[1]"))) [:field :rule])))
    (is (= #{"kind"} (rules (item a "objects[2]"))))
    (is (= #{"identity-taken"} (rules (item a "objects[0]")) (rules (item a "objects[3]")))
        "two objects with one identity: both named, each naming the other")
    (is (re-find #"objects\[3\]" (:message (of (item a "objects[0]") "identity-taken")))))
  (testing "an unknown type: every object says so"
    (let [[_ a] (note! (check {:ontology O :type "Nope" :objects [{:a 1}]}))]
      (is (= {:field "type" :rule "unknown-type" :value "Nope"} (select-keys (first (:problems (item a "objects[0]"))) [:field :rule :value]))))))

(deftest nodes-and-edges-against-an-ontology
  (setup!)
  (let [full (fn [d] {:digest d :version 2})
        [status a] (note! (check {:ontology O
                                  :nodes [{:id "a" :type "Candidate" :title "A" :properties (full d1)}
                                          {:id "x" :type "Nope" :title "X"}
                                          {:id "r" :type "Release" :title "R"}
                                          {:id "b" :type "Candidate" :title "B" :properties (full d2)}
                                          {:id "t" :type "Team" :title "T" :colour "red"}
                                          {:id "r2" :type "Release" :title "R2"}
                                          {:type "Release" :properties {:name "R3"}}]
                                  :edges [{:from "a" :relation "ships-in" :to "r" :properties {:approved true}}
                                          {:from "a" :relation "ships-in" :to "r2" :properties {:approved "yes"}}
                                          {:from "a" :relation "nope" :to "r"}
                                          {:from "t" :relation "ships-in" :to "r" :properties {:approved true}}
                                          {:from "b" :relation "ships-in" :to "c1" :properties {:approved true}}
                                          {:from "b" :relation "ships-in" :to {:type "Release" :key "x"}}]}))]
    (is (= 200 status))
    (is (= (concat (map #(str "nodes[" % "]") (range 7)) (map #(str "edges[" % "]") (range 6))) (map :ref (:items a))))
    (is (= "a" (:id (item a "nodes[0]"))) "a node's item carries its id")
    (is (:ok (item a "nodes[0]")) (pr-str (item a "nodes[0]")))
    (is (= #{"unknown-type"} (rules (item a "nodes[1]"))))
    (is (:ok (item a "nodes[3]")) "a node short of a link minimum is ok…")
    (is (some #(and (= "b" (:id %)) (= "ships-in" (:relation %)) (= 1 (:min %)) (= 0 (:have %))) (:gaps a))
        "…and its gap is reported apart")
    (is (= {:field "colour" :rule "unknown-field"} (select-keys (first (:problems (item a "nodes[4]"))) [:field :rule])))
    (is (= #{"no-identity"} (rules (item a "nodes[6]"))) "a type with no identity cannot be named by a key")
    (is (= #{"too-many-links"} (rules (item a "edges[0]"))) "a's two ships-in break max 1: each edge says so")
    (is (= #{"too-many-links" "kind"} (rules (item a "edges[1]"))) "and its own field's kind, both")
    (is (re-find #"this makes 2" (:message (of (item a "edges[1]") "too-many-links"))))
    (is (= {:field "relation" :rule "unknown-relation" :value "nope"} (select-keys (first (:problems (item a "edges[2]"))) [:field :rule :value])))
    (is (= #{"relation-not-allowed"} (rules (item a "edges[3]"))))
    (is (re-find #"Candidate → Release" (:message (of (item a "edges[3]") "relation-not-allowed"))))
    (is (= {:field "to" :rule "unknown-node" :value "c1"} (select-keys (of (item a "edges[4]") "unknown-node") [:field :rule :value]))
        "against the ontology alone an edge reaches only the nodes sent")
    (is (= #{"no-identity"} (rules (item a "edges[5]"))))
    (is (false? (:ok a)))))

(deftest an-id-that-does-not-read-back-is-named-per-item
  (setup!)
  (let [[status a] (note! (check {:graph O :nodes [{:id "Person" :title "Person"} {:id "Big Firm" :title "Firm"} {:id "Firma.Größe" :title "F"}]
                                  :edges [{:from "Person" :relation "works in" :to "Firma.Größe"} {:from "Person" :relation "работает-в" :to "Firma.Größe"}]}))]
    (is (= 200 status))
    (is (= {"nodes[0]" #{} "nodes[1]" #{"unreadable-id"} "nodes[2]" #{} "edges[0]" #{"unreadable-id"} "edges[1]" #{}}
           (into {} (map (juxt :ref rules)) (:items a))))
    (is (= {:field "relation" :value "works in"} (select-keys (of (item a "edges[0]") "unreadable-id") [:field :value])))
    (is (= {:field "id" :value "Big Firm"} (select-keys (of (item a "nodes[1]") "unreadable-id") [:field :value])))
    (is (re-find #"\"works in\".* no spaces" (:message (of (item a "edges[0]") "unreadable-id"))))))

(deftest a-data-graph-counts-its-nodes-links-and-identities
  (setup!)
  (let [head (:events (graphs/kg-of D))
        [status a] (note! (check {:graph D
                                  :nodes [{:id "c2" :type "Candidate" :title "C2" :properties {:digest d1 :version 5}}
                                          {:id "r2" :type "Release" :title "R2"}
                                          {:id "c3" :type "Candidate" :title "C3" :properties {:digest d2 :version 1}}]
                                  :edges [{:from "c3" :relation "ships-in" :to "r2" :properties {:approved true}}
                                          {:from "c3" :relation "ships-in" :to "r1" :properties {:approved true}}]}))
        [_ k] (check {:graph D :nodes [{:id "r2" :type "Release" :title "R2"}]
                      :edges [{:from {:type "Candidate" :key d1} :relation "ships-in" :to "r2" :properties {:approved true}}]})]
    (is (= 200 status))
    (is (= {:field "digest" :rule "identity-taken" :value d1} (select-keys (of (item a "nodes[0]") "identity-taken") [:field :rule :value])))
    (is (re-find #"c1" (:message (of (item a "nodes[0]") "identity-taken"))) "names the stored holder")
    (is (re-find #"this makes 2" (:message (of (item k "edges[0]") "too-many-links")))
        "an edge from the stored node by {type, key}: its stored link counts")
    (is (= #{"too-many-links"} (rules (item a "edges[1]"))) "an edge to a stored node by id: found, counted with the other sent")
    (is (:ok (item a "nodes[2]")))
    (is (empty? (filter #(= "c3" (:id %)) (:gaps a))) "c3's minimum met by the edges sent")
    (is (= head (:events (graphs/kg-of D))) "nothing stored: the graph's head unchanged")
    (is (nil? (get-in (graphs/kg-of D) [:kg :concepts "c3"]))))
  (testing "a stored node updated by key (merge): only what the change breaks"
    (let [[_ a] (check {:graph D :nodes [{:type "Candidate" :properties {:digest d1 :version 1000}}]})]
      (is (= "c1" (:id (item a "nodes[0]"))) "found by its key")
      (is (= #{"max"} (rules (item a "nodes[0]"))))))
  (testing "a whole patch body validates as it will be sent (id, mode)"
    (is (true? (:ok (second (check {:graph D :id "p-9" :mode "merge" :nodes [{:id "c1" :properties {:notes "ok"}}]})))))))

(deftest bad-shapes-are-400
  (setup!)
  (doseq [[why m] [["nothing to check" {:graph D}]
                   ["graph and ontology both" {:graph D :ontology O :nodes []}]
                   ["type with nodes" {:graph D :type "Candidate" :nodes []}]
                   ["object without type" {:graph D :object {}}]
                   ["object and objects" {:graph D :type "Candidate" :object {} :objects []}]
                   ["objects not objects" {:graph D :type "Candidate" :objects [1]}]
                   ["an edge with no relation" {:graph D :edges [{:from "a" :to "b"}]}]
                   ["nodes not a list" {:graph D :nodes {:id "a"}}]
                   ["an unknown field" {:graph D :nodes [] :remove {:nodes ["c1"]}}]
                   ["a snapshot" {:graph D :mode "snapshot" :nodes []}]
                   ["no URN" {:graph "data" :nodes []}]
                   ["a data graph as an ontology" {:ontology D :nodes []}]]]
    (let [[status body] (check m)]
      (is (= 400 status) why)
      (is (string? (:error body)) why)))
  (is (re-find #"\"object\"" (:error (second (check {:graph D})))) "the 400 names the shapes")
  (is (= 404 (first (check {:graph "urn:test:validate:none" :nodes []}))))
  (is (= 404 (first (check {:ontology "urn:test:validate:none" :type "X" :object {}})))))

(deftest the-mcp-tool-answers-as-the-endpoint
  (setup!)
  (let [args {:graph D :type "Candidate" :objects [{:digest "zz" :version 0} {:digest d2 :version 1}]}
        call (fn [a] (:result (mcp/handle {:jsonrpc "2.0" :id 1 :method "tools/call" :params {:name "validate-json" :arguments a}})))
        r (call (json-in args))
        tool (some #(when (= "validate-json" (:name %)) %) (:tools (:result (mcp/handle {:jsonrpc "2.0" :id 2 :method "tools/list"}))))]
    (is (= (json/write-str (second (check args))) (get-in r [:content 0 :text])))
    (is (nil? (:isError r)))
    (is (and tool (empty? (get-in tool [:inputSchema :required]))) "listed, with neither graph nor ontology required alone")
    (is (:isError (call {:graph D})) "a bad shape is the tool's error")
    (testing "the app's assistant reads it too (POST /api/graph/tools): its open graph, or an ontology"
      (is (= (json/write-str (second (check args))) (first (mcp/run-read-tool D "validate-json" (dissoc (json-in args) :graph)))))
      (is (= (json/write-str (second (check {:ontology O :type "Candidate" :object {:version 1}})))
             (first (mcp/run-read-tool D "validate-json" (json-in {:ontology O :type "Candidate" :object {:version 1}}))))))))

(deftest every-rule-code-comes-up
  (is (empty? (set/difference every-rule @seen)) (str "never produced: " (str/join ", " (sort (set/difference every-rule @seen))))))

(defn test-ns-hook
  "In order: every rule code is counted after the others ran."
  []
  (one-object-many-problems) (objects-each-against-the-type) (nodes-and-edges-against-an-ontology)
  (an-id-that-does-not-read-back-is-named-per-item) (a-data-graph-counts-its-nodes-links-and-identities) (bad-shapes-are-400) (the-mcp-tool-answers-as-the-endpoint)
  (every-rule-code-comes-up))
