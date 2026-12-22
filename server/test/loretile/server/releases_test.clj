(ns loretile.server.releases-test
  "Releases (wiki/Flow.md § 3, E11): MAKER-CHECKER — a data graph's release
   proposed, approved by another editor who changed nothing in its diff,
   never by its author or a viewer, only once every required check passed;
   rejected; the state in the versions rows. RELEASE CHECKS by a named
   client. EXPORT and IMPORT of a release as a bundle — the ontology version
   needed here, the provenance kept, the target's own approval. Shipped
   releases approved at seed; with sign-in off, at once."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.access :as access]
            [loretile.server.config :as config]
            [loretile.server.demos :as demos]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.versions :as versions])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-releases" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def ^:dynamic *checks* nil)

(defn- signed-in [f]
  (let [cfg (merge-with merge (assoc-in @config/current [:auth :trust-headers] true)
                        {:auth {:new-graph-access :none} :api {:clients {"flow" "tok-flow"}}})]
    (with-redefs [config/get-in-config (fn [path] (if (= path [:releases :required-checks]) *checks* (get-in cfg path)))]
      (f))))

(defn- id-of [login] (:id (#'main/person (proxy [HttpExchange] [] (getRequestHeaders [] (doto (Headers.) (.add "LORETILE_USER" login)))))))

(defn- call
  "POST /api/graph/<op> through the server's routes, as `login` or with
   client `token`: [status body] (EDN read, or JSON for an export)."
  [op body & {:keys [login token]}]
  (let [h (doto (Headers.) (.add "Content-Type" (if (string? body) "application/json" "application/edn")))
        out (ByteArrayOutputStream.) status (atom nil) rh (Headers.)]
    (when login (.add h "LORETILE_USER" login))
    (when token (.add h "Authorization" (str "Bearer " token)))
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] "POST")
                     (getRequestURI [] (URI. (str "/api/graph/" op)))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (.getBytes (if (string? body) body (pr-str body)) "UTF-8")))
                     (getResponseHeaders [] rh)
                     (sendResponseHeaders [s _] (reset! status s))
                     (getResponseBody [] out)
                     (close [])))
    (let [t (.toString out "UTF-8")]
      [@status (if (= "release-export" op) (if (= 200 @status) t (edn/read-string t)) (try (edn/read-string t) (catch Exception _ t)))])))

(defn- write! [gid actor & ops]
  (let [r (graphs/append! gid [{:ev/id (str (random-uuid)) :ev/ns gid :ev/actor actor :ev/ts (System/currentTimeMillis) :ev/type :change :ops (vec ops)}] nil)]
    (assert (nil? (:error r)) (pr-str r))))

(defn- uniq [s] (str "urn:test:releases:" s "-" (subs (str (random-uuid)) 0 8)))

(defn- ontology! [O]
  (write! O "a-admin" [:graph-set {:ontology "ontology" :title "Lending"}]
          [:node-set "Loan" {:title "Loan" :properties {"fields" {"state" {"value" "text"}}}}]
          [:node-set "Party" {:title "Party"}]
          [:edge-set "Loan" :owed-by "Party" {:label "is owed by"}])
  (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "admin"})))))

(defn- row [gid v] (some #(when (= v (:version %)) %) (versions/versions gid)))

(deftest maker-checker
  (signed-in
   #(let [O (uniq "onto") D (uniq "defs")
          maker (id-of "maker@acme.com") checker (id-of "checker@acme.com")]
      (ontology! O)
      (write! D maker [:graph-set {:ontology O :title "Definitions"}])
      (write! D maker [:node-set "l1" {:kind :Loan :title "Loan 1" :properties {"state" "open"}}] [:node-set "p1" {:kind :Party :title "Anna"}]
              [:edge-set "l1" :owed-by "p1" {}])
      (access/created! D {:id maker})
      (access/grant! D checker :editor maker)
      (access/grant! D (id-of "viewer@acme.com") :viewer maker)
      (access/grant! D "client:flow" :viewer maker)
      (testing "published: proposed"
        (let [[s b] (call "publish" {:graph D} :login "maker@acme.com")]
          (is (= [200 "r1"] [s (:version b)]) (pr-str b)))
        (is (= {:status "proposed" :checks {}} (select-keys (row D "r1") [:status :checks :approved-by]))))
      (testing "the author may not approve: the refusal names what they changed"
        (let [[s b] (call "release-approve" {:graph D :version "r1"} :login "maker@acme.com")]
          (is (= [403 :authored] [s (:error b)]) (pr-str b))
          (is (re-find #"you changed «(Definitions|Loan 1|the graph's settings)»" (:text b)) (:text b))))
      (testing "a viewer may not approve"
        (is (= 403 (first (call "release-approve" {:graph D :version "r1"} :login "viewer@acme.com")))))
      (binding [*checks* ["flow-tests"]]
        (testing "a required check not passed: refused"
          (let [[s b] (call "release-approve" {:graph D :version "r1"} :login "checker@acme.com")]
            (is (= [409 :checks ["flow-tests"]] [s (:error b) (:checks b)]) (pr-str b)))
          (is (= 403 (first (call "release-check" {:graph D :version "r1" :check "flow-tests" :status "passed"} :login "checker@acme.com")))
              "a person posts no check")
          (is (= 200 (first (call "release-check" {:graph D :version "r1" :check "flow-tests" :status "pending" :summary "running"} :token "tok-flow"))))
          (is (= 400 (first (call "release-check" {:graph D :version "r1" :check "flow-tests" :status "great"} :token "tok-flow"))))
          (is (= 400 (first (call "release-check" {:graph D :version "r1" :check "flow-tests" :status "passed" :url "javascript:alert(1)"} :token "tok-flow"))))
          (is (= 409 (first (call "release-approve" {:graph D :version "r1"} :login "checker@acme.com"))) "pending is not passed"))
        (testing "passed: another editor approves"
          (is (= 200 (first (call "release-check" {:graph D :version "r1" :check "flow-tests" :status "passed" :summary "12 of 12"
                                                   :url "https://flow.acme.com/runs/7"} :token "tok-flow"))))
          (let [[s b] (call "release-approve" {:graph D :version "r1" :note "looks right"} :login "checker@acme.com")]
            (is (= [200 "approved" checker] [s (:status b) (:approved-by b)]) (pr-str b)))))
      (testing "the versions rows carry status, approver and checks"
        (let [r (row D "r1")]
          (is (= ["approved" checker "checker@acme.com"] [(:status r) (:approved-by r) (:approved-by-name r)]))
          (is (number? (:approved-at r)))
          (is (= {:status "passed" :summary "12 of 12" :url "https://flow.acme.com/runs/7"}
                 (select-keys (get-in r [:checks "flow-tests"]) [:status :summary :url])))))
      (testing "decided once"
        (is (= [409 :decided] ((juxt first (comp :error second)) (call "release-approve" {:graph D :version "r1"} :login "checker@acme.com")))))
      (testing "the diff starts at the last APPROVED release: the maker approves the checker's own change"
        (write! D checker [:node-set "l2" {:kind :Loan :title "Loan 2"}])
        (is (= "r2" (:version (second (call "publish" {:graph D} :login "checker@acme.com")))))
        (let [[s b] (call "release-approve" {:graph D :version "r2"} :login "checker@acme.com")]
          (is (= 403 s))
          (is (re-find #"Loan 2" (:text b)) (:text b)))
        (is (= 200 (first (call "release-approve" {:graph D :version "r2"} :login "maker@acme.com")))))
      (testing "rejected, with a reason"
        (write! D maker [:node-set "l3" {:kind :Loan :title "Loan 3"}])
        (is (= "r3" (:version (second (call "publish" {:graph D} :login "maker@acme.com")))))
        (is (= 400 (first (call "release-reject" {:graph D :version "r3"} :login "checker@acme.com"))) "a reason is needed")
        (let [[s b] (call "release-reject" {:graph D :version "r3" :reason "wrong row"} :login "checker@acme.com")]
          (is (= [200 "rejected" "wrong row"] [s (:status b) (:reason b)])))
        (is (= 409 (first (call "release-approve" {:graph D :version "r3"} :login "maker@acme.com"))))
        (is (= "rejected" (:status (row D "r3")))))
      (testing "a client reads the states"
        (let [[s rows] (call "versions" {:graph D} :token "tok-flow")]
          (is (= 200 s))
          (is (= {"r1" "approved" "r2" "approved" "r3" "rejected"} (into {} (map (juxt :version :status) rows)))))))))

(deftest export-and-import
  (signed-in
   (fn [] (let [O (uniq "onto") D (uniq "defs") T (uniq "target")
          maker (id-of "maker@acme.com") checker (id-of "checker@acme.com")]
      (ontology! O)
      (write! D maker [:graph-set {:ontology O :title "Definitions"}])
      (write! D maker [:node-set "l1" {:kind :Loan :title "Loan 1" :properties {"state" "open"}}] [:node-set "p1" {:kind :Party :title "Anna"}]
              [:edge-set "l1" :owed-by "p1" {}])
      (access/created! D {:id maker})
      (access/grant! D checker :editor maker)
      (call "publish" {:graph D} :login "maker@acme.com")
      (is (= 200 (first (call "release-approve" {:graph D :version "r1"} :login "checker@acme.com"))))
      (let [[s text] (call "release-export" {:graph D :version "r1"} :login "checker@acme.com")
            bundle (json/read-str text)]
        (testing "the bundle"
          (is (= 200 s))
          (is (= "loretile-release/1" (get bundle "format")))
          (is (= [D "r1" (:hash (row D "r1"))] (map #(get-in bundle ["source" %]) ["graph" "version" "hash"])))
          (is (= (str O ":1.0.0") (get-in bundle ["ontology" "urn"])))
          (is (= (:snapshot (versions/version {:graph D :version "r1"})) (get bundle "snapshot")) "the snapshot as stored")
          (is (= [{"role" "editor"}] (map #(dissoc % "at") (get bundle "approvals"))) "an approval names no one")
          (is (not (re-find #"checker|maker|u-[0-9a-f]{16}" text)) "no person's id or name anywhere")
          (let [gic config/get-in-config]
            (with-redefs [config/get-in-config (fn [path] (if (= path [:auth :public-url]) "https://internal.bank" (gic path)))]
              (is (not (re-find #"internal\.bank|server-url" (json/write-str (second (versions/export D "r1"))))) "nor the server's URL"))))
        (testing "an ontology version the target lacks: refused, named"
          (let [o9 (assoc (get bundle "ontology") "urn" (str O ":9.9.9") "version" "9.9.9")
                snap (assoc (get bundle "snapshot") "ontology" o9)
                bad (-> bundle (assoc "ontology" o9 "snapshot" snap)
                        (assoc-in ["source" "hash"] (versions/hash-of (into {} (for [[k v] snap] [(keyword k) v])))))
                [s b] (call "release-import" (json/write-str {"graph" T "bundle" bad}) :login "checker@acme.com")]
            (is (= [409 :ontology-missing] [s (:error b)]) (pr-str b))
            (is (= (str "publish " O ":9.9.9 here first") (:text b)))))
        (testing "a bundle changed after export: refused"
          (is (= 400 (first (call "release-import" (json/write-str {"graph" T "bundle" (assoc-in bundle ["snapshot" "nodes" 0 "title"] "X")})
                                  :login "checker@acme.com")))))
        (testing "imported under another graph id: one change, a new PROPOSED release, its provenance"
          (let [[s b] (call "release-import" (json/write-str {"graph" T "bundle" bundle}) :login "checker@acme.com")]
            (is (= [200 "r1" true] [s (:version b) (:created? b)]) (pr-str b))
            (is (= (get-in bundle ["source" "hash"]) (:hash b)) "the same content, the same hash"))
          (let [r (row T "r1")]
            (is (= "proposed" (:status r)))
            (is (= {:graph D :version "r1" :hash (get-in bundle ["source" "hash"])} (select-keys (get-in r [:provenance :source]) [:graph :version :hash])))
            (is (= [{:role "editor"}] (map #(dissoc % :at) (get-in r [:provenance :approvals])))))
          (is (= 1 (count (:events (graphs/events-after T 0)))) "one change")
          (is (= (str O ":1.0.0") (get-in (graphs/kg-of T) [:kg :graph :pinned-ontology :urn])) "pinned to the version")
          (is (= :owner (access/role T {:id checker})) "the importer owns the graph it made")
          (testing "the importer is its author: another person approves it"
            (is (= 403 (first (call "release-approve" {:graph T :version "r1"} :login "checker@acme.com"))))
            (access/grant! T maker :editor checker)
            (is (= 200 (first (call "release-approve" {:graph T :version "r1"} :login "maker@acme.com"))))))
        (testing "a later release imported into the existing graph: brought to its snapshot"
          (write! D maker [:node-set "l1" {:kind :Loan :title "Loan one" :properties {}}] [:node-remove "p1"] [:node-set "l2" {:kind :Loan :title "Loan 2"}])
          (call "publish" {:graph D} :login "maker@acme.com")
          (is (= 409 (first (call "release-export" {:graph D :version "r2"} :login "maker@acme.com"))) "proposed: not exported")
          (is (= 200 (first (call "release-approve" {:graph D :version "r2"} :login "checker@acme.com"))))
          (let [[_ text] (call "release-export" {:graph D :version "r2"} :login "maker@acme.com")
                [s b] (call "release-import" (str "{\"graph\":\"" T "\",\"bundle\":" text "}") :login "maker@acme.com")]
            (is (= [200 "r2" false] [s (:version b) (:created? b)]) (pr-str b))
            (is (= (get-in (json/read-str text) ["source" "hash"]) (:hash b)) "the same hash as the source's r2")
            (is (= #{"l1" "l2"} (set (keys (get-in (graphs/kg-of T) [:kg :concepts]))))))))))))

(deftest shipped-releases-are-approved-at-seed
  (let [O "urn:loretile:demo:releases-test-onto" D "urn:loretile:demo:releases-test-defs"
        ev (fn [gid ops] {:ev/id (str (random-uuid)) :ev/ns gid :ev/actor "seed" :ev/ts 1 :ev/type :change :ops ops})
        oe [(ev O [[:graph-set {:ontology "ontology" :title "Lending" :shipped-version "1.0.0"}] [:node-set "Loan" {:title "Loan"}]])]
        de [(ev D [[:graph-set {:ontology O :title "Definitions" :shipped-version "r1"}] [:node-set "l1" {:kind :Loan :title "Loan 1"}]])]]
    (binding [graphs/*seeding* true]
      (graphs/append! O oe 0) (#'demos/publish-shipped! O oe)
      (graphs/append! D de 0) (#'demos/publish-shipped! D de))
    (is (= ["approved" "loretile"] ((juxt :status :approved-by) (row D "r1"))))
    (is (nil? (:status (row O "1.0.0"))) "an ontology's version has no approval")))

(deftest with-sign-in-off-approved-at-once
  (let [O (uniq "onto") D (uniq "defs")]
    (ontology! O)
    (write! D "a-anna" [:graph-set {:ontology O :title "D"}] [:node-set "l1" {:kind :Loan :title "Loan 1"}])
    (is (= 200 (first (call "publish" {:graph D}))))
    (is (= ["approved" true] ((juxt :status :auto-approved) (row D "r1"))))))
