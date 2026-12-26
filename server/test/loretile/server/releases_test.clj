(ns loretile.server.releases-test
  "Releases (wiki/Flow.md § 3, E11): MAKER-CHECKER — a data graph's release
   proposed, approved by another editor who changed nothing in its diff,
   never by its author or a viewer, only once every required check passed;
   rejected; the state in the versions rows. RELEASE CHECKS by a named
   client. EXPORT and IMPORT of a release as a bundle — the ontology version
   needed here, the provenance kept, the target's own approval; what a
   release does not hold (a node's documents, a course on it) stays, a graph
   that changed since the question or holds the release already is refused,
   one edited since is brought back to it.
   Shipped releases approved at seed; with sign-in off, at once."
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

(defn- write! "Ops by a writer who views every graph." [gid actor & ops]
  (let [r (binding [graphs/*views?* (constantly true)]
            (graphs/append! gid [{:ev/id (str (random-uuid)) :ev/ns gid :ev/actor actor :ev/ts (System/currentTimeMillis) :ev/type :change :ops (vec ops)}] nil))]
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
      ;; a release comes in on an ontology of THIS server: who brings it in views that ontology
      (doseq [p [maker checker]] (access/grant! O p :viewer "a-setup"))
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
                head (graphs/head T)
                [ps pb] (call "release-import" (str "{\"graph\":\"" T "\",\"bundle\":" text ",\"preview\":true}") :login "maker@acme.com")
                _ (is (= [200 {:preview true :nodes 2 :removed 1 :changed 1 :added 1 :links {:removed 1 :changed 0 :added 0} :ontology (str O ":1.0.0") :source {:graph D :version "r2" :title "Definitions"} :head head}]
                         [ps pb]) "asked first: what it would replace")
                _ (is (= [head nil] [(graphs/head T) (row T "r2")]) "and nothing is written")
                [s b] (call "release-import" (str "{\"graph\":\"" T "\",\"bundle\":" text "}") :login "maker@acme.com")]
            (is (= [200 "r2" false] [s (:version b) (:created? b)]) (pr-str b))
            (is (= (get-in (json/read-str text) ["source" "hash"]) (:hash b)) "the same hash as the source's r2")
            (is (= #{"l1" "l2"} (set (keys (get-in (graphs/kg-of T) [:kg :concepts])))))))
        (testing "a release that changes links only: the preview counts them — one gone, one changed, one new"
          (let [loan (fn [p note] [:edge-set "l1" :owed-by p (cond-> {} note (assoc :properties {"note" note}))])
                parties (for [p ["p1" "p2" "p3"]] [:node-set p {:kind :Party :title p}])]
            (apply write! T maker (concat parties [(loan "p1" nil) (loan "p2" "old")]))
            (apply write! D maker (concat parties [(loan "p2" "new") (loan "p3" nil)])))
          (is (= "r3" (:version (second (call "publish" {:graph D} :login "maker@acme.com")))))
          (is (= 200 (first (call "release-approve" {:graph D :version "r3"} :login "checker@acme.com"))))
          (let [[_ text] (call "release-export" {:graph D :version "r3"} :login "maker@acme.com")
                [_ b] (call "release-import" (str "{\"graph\":\"" T "\",\"bundle\":" text ",\"preview\":true}") :login "maker@acme.com")]
            (is (= {:removed 0 :changed 0 :added 0 :links {:removed 1 :changed 1 :added 1}} (select-keys b [:removed :changed :added :links]))))))))))

(deftest an-import-keeps-what-a-release-does-not-hold
  (let [O (uniq "onto") D (uniq "defs") T (uniq "target")
        source (fn [] (graphs/kg-of T))
        release! (fn [gid] (let [[s b] (versions/publish! gid {:who "a"})]
                             (is (= 200 s) (pr-str b))
                             (versions/approved! gid (:version b) nil {"auto" true})
                             (json/read-str (json/write-str (second (versions/export gid (:version b)))))))
        import! (fn [bundle & {:as opts}] (versions/import! T bundle (merge {:actor "a-imp"} opts)))
        links (fn [] (set (map (juxt :from :type :to) (:edges (:kg (source))))))]
    (ontology! O)
    (write! D "a-anna" [:graph-set {:ontology O :title "Definitions"}])
    (write! D "a-anna" [:node-set "l1" {:kind :Loan :title "Loan 1"}] [:node-set "p1" {:kind :Party :title "Anna"}] [:edge-set "l1" :owed-by "p1" {:properties {"note" "new"}}])
    (write! T "a-anna" [:graph-set {:ontology O :title "Target"}])
    (write! T "a-anna" [:node-set "l1" {:kind :Loan :title "Old" :color "red" :properties {"state" "open"}}] [:node-set "p1" {:kind :Party :title "Anna"}]
            [:edge-set "l1" :owed-by "p1" {:properties {"note" "old" "rate" 3}}] [:node-set "x1" {:kind :Party :title "Leaves"}]
            [:node-set "doc" {:is :source :title "Contract"}] [:edge-set "l1" :grounded-in "doc" {}] [:edge-set "x1" :grounded-in "doc" {}])
    (write! T "a-anna" [:node-set "l1" {:tags ["core"]}] [:edge-set "l1" :owed-by "p1" {:justification "the contract says so"}])
    ;; a proposal of a node the release brings waits here, with a property nobody released
    (write! D "a-anna" [:node-set "n1" {:kind :Loan :title "New" :definition nil}])
    (write! T "mcp" [:node-set "n1" {:kind :Loan :title "Guess" :status :proposed :provenance :llm-drafted :properties {"state" "guessed"}}])
    (let [r1 (release! D) head (graphs/head T)
          [ps pb] (import! r1 :preview true)]
      (testing "asked first: the links to documents of a node that goes are among those that go; the graph's head"
        (is (= [200 {:nodes 3 :removed 1 :changed 1 :added 1 :links {:removed 1 :changed 1 :added 0} :head head}]
               [ps (select-keys pb [:nodes :removed :changed :added :links :head])]) (pr-str pb)))
      (testing "the graph moved since the question: refused, the colleague's node still there"
        (write! T "a-late" [:node-set "late" {:kind :Party :title "Late"}])
        (is (= [409 :graph-moved (inc head)] ((juxt first (comp :error second) (comp :head second)) (import! r1 :base head))))
        (is (= (inc head) (graphs/head T)))
        (is (= [2 (inc head)] ((juxt :removed :head) (second (import! r1 :preview true)))) "asked again: the new numbers"))
      (testing "a changed node is written in place: what the release does not hold stays, what it lacks goes"
        (let [[s b] (import! r1 :base (inc head)) kg (:kg (source))]
          (is (= [200 "r1"] [s (:version b)]) (pr-str b))
          (is (= (get-in r1 ["source" "hash"]) (:hash b)) "exactly the release")
          (is (= #{["l1" :grounded-in "doc"] ["l1" :owed-by "p1"]} (links)))
          (is (= {:title "Loan 1" :tags ["core"] :added-by "a-anna"} (select-keys (get-in kg [:concepts "l1"]) [:title :tags :added-by :color :properties])))
          (is (= [{"note" "new"} "the contract says so"] ((juxt :properties :justification) (first (filter #(= :owed-by (:type %)) (:edges kg))))))))
      (testing "the same release again: refused before anything is written, asked or not"
        (let [head (graphs/head T)]
          (doseq [r [(import! r1 :preview true) (import! r1 :base head) (import! r1)]]
            (is (= [409 :unchanged "r1"] ((juxt first (comp :error second) (comp :last second)) r))))
          (is (= head (graphs/head T)))))
      (testing "edited since: the last release is brought back, and no new one is made of it — what it changed, its importer has not read"
        (write! T "a-anna" [:node-set "l1" {:title "Spoiled"}] [:edge-set "l1" :owed-by "p1" {:properties {"note" "spoiled"}}])
        (write! T "a-imp" [:node-set "l1" {:reviewed true}] [:node-set "p1" {:reviewed true}] [:edge-set "l1" :owed-by "p1" {:reviewed true}])
        (is (= [200 {:graph T :version "r1" :hash (get-in r1 ["source" "hash"]) :created? false}] (import! r1 :base (:head (second (import! r1 :preview true))))))
        (is (= ["Loan 1" ["r1"]] [(get-in (:kg (source)) [:concepts "l1" :title]) (map :version (versions/versions T))]))
        (let [kg (:kg (source)) l1 (get-in kg [:concepts "l1"])]
          (is (= [nil nil "a-imp"] (map #(get-in % [:reviewed :by]) [l1 (first (filter #(= :owed-by (:type %)) (:edges kg))) (get-in kg [:concepts "p1"])])))))
      (testing "a course's target: changed by a release, or refused by the question itself when the release lacks it"
        (write! T "a-anna" [:node-set "c1" {:is :course :title "Course" :targets [["l1" :novice]]}])
        (write! D "a-anna" [:node-set "l1" {:title "Loan one"}])
        (let [r2 (release! D)]
          (is (= [200 200] [(first (import! r2 :preview true)) (first (import! r2))]))
          (is (= ["Loan one" [["l1" :novice]]] ((juxt #(get-in % [:concepts "l1" :title]) #(get-in % [:courses "c1" :targets])) (:kg (source))))))
        (write! D "a-anna" [:node-remove "l1"])
        (let [r3 (release! D)]
          (is (= [422 {:error :in-course :detail "l1"}] ((juxt first (comp :error second)) (import! r3 :preview true))
                 ((juxt first (comp :error second)) (import! r3)))))))))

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
