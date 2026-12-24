(ns loretile.server.include-test
  "Ontology includes, slice 2 (wiki/Ontology-Includes.md § 2.4, § 2.5):
   POST /api/graph/include pins PUBLISHED versions (read from their snapshots),
   previews without writing, updates several roots at once, removes, refuses
   what A's own declarations still use; the server — never a browser — gives
   every data graph on an ontology its new copy after any write to it, and
   keeps what a data graph refused, with why."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.fold :as fold]
            [loretile.schema :as schema]
            [loretile.server.config :as config]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.includes :as includes]
            [loretile.server.main :as main]
            [loretile.server.versions :as versions])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-include" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def C "urn:test:inc:core")
(def B "urn:test:inc:b-pack")   ; it suggests the prefix «flow»
(def A "urn:test:inc:lending")
(def D "urn:test:inc:loans")

(defn- ev [gid ops] {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor "a-anna" :ev/ts (System/currentTimeMillis) :ev/type :change :ops ops})

(defn- write! [gid & ops]
  (let [r (graphs/append! gid [(ev gid (vec ops))] nil)]
    (assert (nil? (:error r)) (pr-str r))
    r))

(defn- publish! [gid v]
  (let [[s b] (versions/publish! gid {:version v :who "Anna"})]
    (assert (= 200 s) (pr-str b))
    b))

(defn- include! [gid & {:as body}] (includes/include! gid (assoc body :actor "a-anna")))
(defn- node [gid id] (graphs/with-reader gid #(second (fold/node % id))))
(defn- pins [gid] (get-in (graphs/heads gid) [:graph :includes]))
(defn- last-event [gid] (last (mapcat second (events/batches (graphs/event-store) gid))))

(defn- setup! []
  (when-not (graphs/exists? C)
    ;; C: a core of one interface; B includes C and declares a flow; both published
    (write! C [:graph-set {:ontology "ontology" :title "Core"}]
            [:node-set "Named" {:title "Named" :kind :interface :properties {"fields" {"name" {"value" "text"}}}}]
            [:node-set "Thing" {:title "Thing"}])
    (publish! C "1.0.0")
    (write! B [:graph-set {:ontology "ontology" :title "Flow" :prefix "flow"}]
            [:node-set "Stateful" {:title "Stateful" :kind :interface :properties {"fields" {"state" {"value" "text" "enum" ["open" "closed"]}}}}]
            [:node-set "Case" {:title "Case"}]
            [:node-set "Step" {:title "Step"}]
            [:edge-set "Case" :implements "Stateful" {}]
            [:edge-set "Case" :next "Step" {:label "next"}])
    (let [[s b] (include! B :includes [{:urn (str C ":1.0.0")}])]
      (assert (= 200 s) (pr-str b)))
    (write! B [:edge-set "Case" :implements "core/Named" {}])
    (publish! B "1.0.0")
    (write! A [:graph-set {:ontology "ontology" :title "Lending"}]
            [:node-set "Loan" {:title "Loan"}])))

(deftest an-ontology-includes-a-published-version
  (setup!)
  (testing "an unpublished version, a data release or a data graph: refused"
    (is (= 404 (first (include! A :includes [{:urn (str B ":9.0.0")}]))))
    (is (= 400 (first (include! A :includes [{:urn B}]))) "a pin names a version")
    (is (= 400 (first (include! A :remove [])))))
  (testing "preview: A's problems and the includes it would hold — nothing written"
    (let [head (:events (graphs/kg-of A))
          [s b] (include! A :includes [{:urn (str B ":1.0.0")}] :preview true)]
      (is (= 200 s) (pr-str b))
      (is (= [] (:problems b)))
      (is (= ["flow"] (map :prefix (:includes b))) "B's suggested prefix")
      (is (= head (:events (graphs/kg-of A))))))
  (testing "include B 1.0.0: its declarations and what it brings, named and marked"
    (let [[s b] (include! A :includes [{:urn (str B ":1.0.0")}])]
      (is (= 200 s) (pr-str b))
      (is (= {:graph B} (:included-from (node A "flow/Case"))))
      (is (= {:graph C} (:included-from (node A "core/Named"))) "brought by B, marked with C: its declaring graph")
      (is (= [{:urn (str C ":1.0.0") :prefix "core"}] (map #(select-keys % [:urn :prefix]) (:brings (first (pins A))))))
      (is (re-matches #"[0-9a-f]{64}" (:hash (first (pins A)))) "the version's hash")
      (is (some #(= :flow/next (:id %)) (:relations (fold/vocabulary (:kg (graphs/kg-of A))))))))
  (testing "C directly at the version B brings: only the pins move"
    (let [n (count (:concepts (:kg (graphs/kg-of A))))
          [s b] (include! A :includes [{:urn (str C ":1.0.0")}])]
      (is (= 200 s) (pr-str b))
      (is (= n (count (:concepts (:kg (graphs/kg-of A))))))
      (is (= [B C] (map #(schema/urn-base (:urn %)) (pins A))))))
  (testing "a newer C: alone a diamond, refused in words; «Update all» with B re-pinned writes both"
    (write! C [:node-set "Tag" {:title "Tag"}] [:edge-set "Tag" :implements "Named" {}])
    (publish! C "1.1.0")
    (let [[s b] (include! A :includes [{:urn (str C ":1.1.0")}])]
      (is (= 422 s))
      (is (= :include-diamond (get-in b [:problems 0 :error])))
      (is (re-find #"two versions" (get-in b [:problems 0 :text]))))
    (is (= 200 (first (include! B :includes [{:urn (str C ":1.1.0")}]))))
    (publish! B "1.1.0")
    (let [[s b] (include! A :includes [{:urn (str B ":1.1.0")} {:urn (str C ":1.1.0")}])]
      (is (= 200 s) (pr-str b))
      (is (= {:graph C} (:included-from (node A "core/Tag"))))
      (is (= [(str B ":1.1.0") (str C ":1.1.0")] (map :urn (pins A))))))
  (testing "in use: A's own type implements an included interface — removing B refused"
    (write! A [:edge-set "Loan" :implements "flow/Stateful" {}])
    (let [[s b] (include! A :remove [B] :preview true)]
      (is (= 200 s))
      (is (= :include-in-use (get-in b [:problems 0 :error])) "the preview says it first"))
    (let [[s b] (include! A :remove [B])]
      (is (= 422 s))
      (is (= :include-in-use (get-in b [:problems 0 :error])))
      (is (some? (node A "flow/Case")) "nothing written")))
  (testing "remove B once nothing of A's uses it: B's go, C's stay (the C root holds them)"
    (write! A [:edge-remove "Loan" :implements "flow/Stateful"])
    (let [[s b] (include! A :remove [B])]
      (is (= 200 s) (pr-str b))
      (is (nil? (node A "flow/Case")))
      (is (some? (node A "core/Named")))
      (is (= [C] (map #(schema/urn-base (:urn %)) (pins A)))))))

(deftest the-server-syncs-every-data-graph
  (setup!)
  (let [O "urn:test:inc:shop"
        DG "urn:test:inc:shop-data"]
    (write! O [:graph-set {:ontology "ontology" :title "Shop"}]
            [:node-set "Order" {:title "Order"}]
            [:node-set "Item" {:title "Item"}])
    (write! DG [:graph-set {:title "Orders" :ontology O}]
            [:node-set "o1" {:title "O1" :kind :Order}])
    (testing "an include in the ontology reaches its data graph, written by the server"
      (is (= 200 (first (include! O :includes [{:urn (str C ":1.0.0")}]))))
      (is (graphs/sync-settled! 10000))
      (let [h (graphs/heads DG)]
        (is (= (:last-id (graphs/kg-of O)) (get-in h [:ontology :version])) "on the ontology's newest version")
        (is (some #(= :core/Thing (:id %)) (:node-types (:profile h))))
        (is (= [{:urn C :version "1.0.0"}] (map #(select-keys % [:urn :version]) (get-in h [:graph :ontology-includes])))
            "the copy carries what it was built on"))
      (is (= graphs/sync-actor (:ev/actor (last-event DG))) "the copy is the server's — no browser writes one"))
    (testing "an ordinary edit of the ontology too"
      (write! O [:node-set "Order" {:title "Order" :definition "What a customer asks for"}])
      (graphs/sync-settled! 10000)
      (is (= "What a customer asks for" (:description (first (filter #(= :Order (:id %)) (:node-types (:profile (graphs/heads DG)))))))))
    (testing "a renamed relation: the data graph's own links move with the copy"
      (write! O [:edge-set "Order" :holds "Item" {:label "holds"}])
      (graphs/sync-settled! 10000)
      (write! DG [:node-set "i1" {:title "I1" :kind :Item}] [:edge-set "o1" :holds "i1" {}])
      (write! O [:edge-remove "Order" :holds "Item"] [:edge-set "Order" :contains "Item" {:label "contains"}]
              [:graph-set {:relation-renames {:holds :contains}}])
      (graphs/sync-settled! 10000)
      (is (some? (graphs/with-reader DG #(fold/edge % "o1" :contains "i1"))))
      (is (nil? (graphs/sync-refusal DG))))
    (testing "a copy that would break the data is refused — the reason kept, then cleared once one is taken"
      (write! O [:node-remove "Order"])
      (graphs/sync-settled! 10000)
      (let [r (graphs/sync-refusal DG)]
        (is (= :ontology-breaks-data (:error r)) (pr-str r))
        (is (= O (:ontology r))))
      (write! O [:node-set "Order" {:title "Order"}] [:edge-set "Order" :contains "Item" {:label "contains"}])
      (graphs/sync-settled! 10000)
      (is (nil? (graphs/sync-refusal DG)))
      (is (= (:last-id (graphs/kg-of O)) (get-in (graphs/heads DG) [:ontology :version]))))
    (testing "a preview says what a data graph would refuse of A's new copy"
      (write! O [:node-set "Shelf" {:title "Shelf"}])
      (graphs/sync-settled! 10000)
      (write! DG [:node-set "s1" {:title "S1" :kind :Shelf}])
      (let [head (:events (graphs/kg-of O))]
        ;; Shelf goes in a change of A's own, judged ahead the same way as an include's
        (write! O [:node-remove "Shelf"])
        (graphs/sync-settled! 10000)
        (is (= :ontology-breaks-data (:error (graphs/sync-refusal DG))))
        (let [[s b] (include! O :remove [C] :preview true)]
          (is (= 200 s) (pr-str b))
          (is (= DG (get-in b [:data 0 :graph])) (pr-str b))
          (is (string? (get-in b [:data 0 :problems 0 :text]))))
        (is (< head (:events (graphs/kg-of O))))))))

(deftest a-viewer-includes-nothing
  (let [as (fn [& roles] {:id "u-0123456789abcdef" :name "x" :roles (vec roles)})]
    (is (some? (main/role-refusal (as "viewer") "include" {:preview true})))
    (is (nil? (main/role-refusal (as "editor") "include" {})))
    (is (nil? (main/role-refusal (as "viewer") "synced" {})))))

;; --- slice 3: a deleted source, «included by N» ------------------------------------

(deftest a-deleted-source-leaves-its-pinned-copy
  (let [X "urn:test:inc:x-src" Y "urn:test:inc:y-user" row #(first (filter (comp #{%} :id) (graphs/list-graphs)))]
    (write! X [:graph-set {:ontology "ontology" :title "X"}]
            [:node-set "Tagged" {:title "Tagged" :kind :interface :properties {"fields" {"tag" {"value" "text"}}}}])
    (publish! X "1.0.0")
    (write! Y [:graph-set {:ontology "ontology" :title "Y"}] [:node-set "Doc" {:title "Doc"}])
    (is (= 200 (first (include! Y :includes [{:urn (str X ":1.0.0")}]))))
    (write! Y [:edge-set "Doc" :implements "x-src/Tagged" {}])
    (is (= [(str X ":1.0.0")] (:includes (row Y))) "the list row carries what it includes — «included by N» on X")
    (is (= {:deleted X} (graphs/delete! X)) "a source others include may be deleted")
    (is (= {:graph X} (:included-from (node Y "x-src/Tagged"))) "the includer keeps its pinned copy")
    (is (= [(str X ":1.0.0")] (:includes (row Y))))
    (is (nil? (:error (graphs/append! Y [(ev Y [[:node-set "Memo" {:title "Memo"}] [:edge-set "Memo" :implements "x-src/Tagged" {}]])] nil)))
        "and goes on using it")))

;; --- slice 5: shipped packs, include intents ----------------------------------------

(deftest an-optional-pack-is-seeded-only-where-turned-on
  (let [was @config/current
        fibo (schema/pack-id "fibo-credit")
        seed! #(do (swap! config/current (fn [c] (-> c (assoc-in [:app :demos] false) (assoc-in [:server :public-dir] "../public")
                                                     (assoc-in [:app :packs] %))))
                   (loretile.server.demos/seed!))]
    (try
      (is (not-any? #{fibo} (seed! nil)) "not listed: not seeded")
      (is (not (graphs/exists? fibo)))
      (is (contains? (loretile.server.demos/core-ids) fibo) "no add-on may take its id")
      (is (some #{fibo} (seed! ["fibo-credit" "no-such-pack"])) "listed: seeded (an unknown name is ignored)")
      (is (graphs/demo? fibo) "read-only like Core")
      (is (= "1.0.0" (:version (first (versions/versions fibo)))) "its version published at seed")
      (is (= "fibo" (get-in (graphs/heads fibo) [:graph :prefix])))
      (testing "an ontology starts from it: includes it at its version, then adds a type of its own"
        (let [U "urn:test:inc:ews"]
          (write! U [:graph-set {:ontology "ontology" :title "EWS"}])
          (is (= 200 (first (include! U :includes [{:urn (str fibo ":1.0.0")}]))))
          (write! U [:node-set "SyndicatedLoan" {:title "Syndicated loan"}] [:edge-set "SyndicatedLoan" :implements "fibo/CreditAgreement" {}])
          (is (= {:graph fibo} (:included-from (node U "fibo/Loan"))))
          (is (:error (graphs/append! U [(ev U [[:node-set "fibo/Loan" {:title "mine"}]])] nil)) "FIBO's declarations stay read-only")))
      (finally (reset! config/current was)))))

(deftest a-shipped-pack-is-seeded-published-and-includable-by-intent
  (let [was @config/current
        core (schema/pack-id "core")]
    (swap! config/current #(-> % (assoc-in [:app :demos] false) (assoc-in [:server :public-dir] "../public")))
    (try
      (loretile.server.demos/seed!)
      (is (graphs/exists? core) "seeded with demos off")
      (is (= "1.1.0" (:version (first (versions/versions core)))) "its version published at seed")
      (is (graphs/demo? core) "read-only like a demo original")
      (is (:error (graphs/append! core [(ev core [[:node-set "X" {:title "X"}]])] nil)))
      (is (= 403 (first (versions/publish! core {:version "1.2.0"}))))
      (is (empty? (graphs/data-graphs-of core)))
      (testing "an intent expands into the real include, from the published snapshot"
        (let [U "urn:test:inc:uses-core"
              evs (loretile.server.demos/expand-intents
                   [(ev U [[:graph-set {:ontology "ontology" :title "Uses core" :includes [(str core ":1.1.0")]}]
                           [:node-set "Service" {:title "Service"}]])
                    (ev U [[:edge-set "Service" :implements "core/Owned" {}]])])
              r (binding [graphs/*seeding* true fold/*including* true] (graphs/append! U evs 0))]
          (is (nil? (:error r)) (pr-str r))
          (is (= [(str core ":1.1.0")] (map :urn (pins U))))
          (is (= {:graph core} (:included-from (node U "core/Owned"))))
          (is (= "Uses core" (get-in (graphs/heads U) [:graph :title])) "the intent's other keys kept")
          (is (:error (loretile.server.demos/expand-intents [(ev U [[:graph-set {:includes [(str core ":9.0.0")]}]])]))
              "an unpublished version: refused")))
      (finally (reset! config/current was)))))
