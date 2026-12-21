(ns loretile.server.includes-test
  "Ontology includes, slice 1 (wiki/Ontology-Includes.md): what an include
   wrote — marked `:included-from`, named `prefix/name` — is read-only on
   every write path the server has (POST /api/patch in its three modes, MCP
   `change`, an undo appended like any edit), passes again where the log is
   written as it was (a copy), and its qualified names round-trip through the
   projection, the query backend, the feed and the read tools. The include
   itself (POST /api/graph/include) is slice 2: here its change is appended by
   hand under `fold/*including*`."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.fold :as fold]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.mcp :as mcp]
            [loretile.server.patch :as patch])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-includes" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def O "urn:test:includes:lending")
(def D "urn:test:includes:loans")
(def flow "urn:loretile:pack:flow")
(def mark {:included-from {:graph flow}})

(defn- ev [ops] {:ev/id (str (random-uuid)) :ev/ns O :ev/actor "a-anna" :ev/ts 1 :ev/type :change :ops ops})

(def own
  (ev [[:graph-set {:ontology "ontology" :title "Lending"}]
       [:node-set "Loan" {:title "Loan"}]]))

(def include
  (ev [[:graph-set {:includes [{:urn (str flow ":1.0.0") :prefix "flow"}]}]
       [:node-set "flow/Stateful" (merge mark {:title "Stateful" :kind :interface
                                               :properties {"fields" {"flow/state" {"value" "text" "enum" ["open" "closed"]}}}})]
       [:node-set "flow/Case" (merge mark {:title "Case"})]
       [:node-set "flow/Step" (merge mark {:title "Step"})]
       [:edge-set "flow/Case" :implements "flow/Stateful" mark]
       [:edge-set "flow/Case" :flow/next "flow/Step" (merge mark {:label "next"})]]))

(defn- json-in [m] (json/read-str (json/write-str m) :key-fn keyword))
(defn- patch! [m] (patch/apply! (json-in (merge {:id (str (random-uuid))} m)) "t"))

(defn- setup! []
  (when-not (graphs/exists? O)
    (assert (nil? (:error (graphs/append! O [own] 0))))
    (assert (= :included-read-only (get-in (graphs/append! O [include] 1) [:error :error])) "unbound: refused")
    (let [r (binding [fold/*including* true] (graphs/append! O [include] 1))]
      (assert (nil? (:error r)) (pr-str r)))
    (let [[s b] (patch! {:graph O :edges [{:from "Loan" :relation "implements" :to "flow/Stateful"}]})]
      (assert (= 200 s) (pr-str b)))))

(defn- node [gid id] (graphs/with-reader gid #(second (fold/node % id))))

(deftest included-declarations-are-read-only-on-every-path
  (setup!)
  (testing "POST /api/patch, merge: an included node, edge, a link of its relation with words"
    (is (= [422 :included-read-only] ((juxt first (comp :error second)) (patch! {:graph O :nodes [{:id "flow/Case" :title "Fall"}]}))))
    (is (= :included-read-only (:error (second (patch! {:graph O :edges [{:from "flow/Case" :relation "flow/next" :to "flow/Step" :label "then"}]})))))
    (is (= :included-read-only (:error (second (patch! {:graph O :remove {:nodes ["flow/Step"]}})))))
    (is (= :included-read-only (:error (second (patch! {:graph O :edges [{:from "Loan" :relation "flow/next" :to "flow/Step" :label "goes"}]})))))
    (is (= 200 (first (patch! {:graph O :edges [{:from "Loan" :relation "flow/next" :to "flow/Step"}]}))) "a plain link of it: A's own"))
  (testing "replace keeps the mark: refused as read-only, not as an unknown key"
    (is (= :included-read-only (:error (second (patch! {:graph O :mode "replace" :nodes [{:id "flow/Case" :title "Case"}]}))))))
  (testing "a snapshot leaves what an include wrote out of what it drops"
    (let [[s b] (patch! {:graph O :mode "snapshot" :nodes [{:id "Loan" :title "Loan"}]
                         :edges [{:from "Loan" :relation "implements" :to "flow/Stateful"}]})]
      (is (= 200 s) (pr-str b))
      (is (fold/included? (node O "flow/Case")))
      (is (= {:graph flow} (:included-from (node O "flow/Stateful"))))))
  (testing "an own name holds no «/»"
    (is (= :own-name-slash (:error (second (patch! {:graph O :nodes [{:id "my/Thing" :title "Thing"}]}))))))
  (testing "MCP change answers as the patch"
    (let [was (config/get-in-config [:mcp :writes])]
      (swap! config/current assoc-in [:mcp :writes] true)
      (try
        (let [r (:result (mcp/handle {:jsonrpc "2.0" :id 1 :method "tools/call"
                                      :params {:name "change" :arguments (json-in {:graph O :nodes [{:id "flow/Case" :title "X"}]})}}))]
          (is (:isError r))
          (is (str/includes? (get-in r [:content 0 :text]) "included-read-only")))
        (finally (swap! config/current assoc-in [:mcp :writes] was)))))
  (testing "an undo is an ordinary change: what would take an include back is refused"
    (let [before (fold/kg [own])
          undo (fold/undo-ops before include)]
      (is (= :included-read-only (get-in (graphs/append! O [(ev undo)] nil) [:error :error])))))
  (testing "a copy writes the log as it was: the marks pass again"
    (let [r (graphs/copy! O "urn:test:includes:lending-copy" {:title "Lending 2" :actor "a-anna"})]
      (is (nil? (:error r)) (pr-str r))
      (is (fold/included? (node "urn:test:includes:lending-copy" "flow/Case"))))))

(deftest qualified-names-round-trip-on-the-server
  (setup!)
  (let [[s b] (patch! {:graph D :create {:title "Loans" :ontology O}
                       :nodes [{:id "c1" :type "flow/Case" :title "C1" :properties {"flow/state" "open"}}
                               {:id "s1" :type "flow/Step" :title "S1"}
                               {:id "l1" :type "Loan" :title "L1" :properties {"flow/state" "closed"}}]
                       :edges [{:from "c1" :relation "flow/next" :to "s1"}]})]
    (is (= 200 s) (pr-str b)))
  (testing "the projection keeps the kind and the property whole"
    (is (= :flow/Case (:kind (node D "c1"))))
    (is (= "open" (get-in (node D "c1") [:properties "flow/state"])))
    (is (= :property-misfit (:error (second (patch! {:graph D :nodes [{:id "c1" :properties {"flow/state" "lost"}}]}))))))
  (testing "the feed answers in the patch's shape: type and relation by their whole names"
    (let [f (patch/feed D 0)]
      (is (= "flow/Case" (:type (first (filter #(= "c1" (:id %)) (:nodes f))))))
      (is (= [{:from "c1" :relation "flow/next" :to "s1"}] (map #(select-keys % [:from :relation :to]) (:edges f))))))
  (testing "MCP's read tools and a query through the SQL backend"
    (let [call (fn [nm a] (get-in (mcp/handle {:jsonrpc "2.0" :id 1 :method "tools/call" :params {:name nm :arguments a}})
                                  [:result :content 0 :text]))]
      (is (str/includes? (call "describe-ontology" {:graph D}) "flow/Case"))
      (is (str/includes? (call "describe-ontology" {:graph D}) "flow/next"))
      (let [q (call "query-graph" {:graph D :text "MATCH (c:flow/Case)-[:flow/next]->(s:flow/Step) WHERE c.flow/state = 'open' RETURN c"})]
        (is (str/includes? q "c1") q)
        (is (not (str/includes? q "l1")) q))
      (let [q (call "query-graph" {:graph D :text "MATCH (n:flow/Stateful) WHERE n.flow/state = 'closed' RETURN n"})]
        (is (str/includes? q "l1") q)))))
