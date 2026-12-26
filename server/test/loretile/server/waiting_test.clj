(ns loretile.server.waiting-test
  "«Waiting for me» (wiki/Harness-H3.md § H3.2b): the releases named are those
   `versions/approve!` takes from that person, none older than the last approved;
   the conversations' poll never waits with them; a conversation
   waits from the message naming them until they answer or it is resolved;
   tasks by the inbox's rule; only graphs they read, none archived or deleted;
   cut at 200 and said so; the count is the list's; titles alone go out; one
   broken row hides no other."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.access :as access]
            [loretile.server.config :as config]
            [loretile.server.conversation-store :as cs]
            [loretile.server.conversations :as conv]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.processes :as processes]
            [loretile.server.versions :as versions])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-waiting" (make-array FileAttribute 0))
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
  "POST `path` as `login` (its `roles`), or as the client of `token`: [status the answer read]."
  [path body & {:keys [login roles token]}]
  (let [h (doto (Headers.) (.add "Content-Type" "application/json"))
        out (ByteArrayOutputStream.) status (atom nil)]
    (when login (.add h "LORETILE_USER" login))
    (when roles (.add h "LORETILE_ROLES" roles))
    (when token (.add h "Authorization" (str "Bearer " token)))
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] "POST")
                     (getRequestURI [] (URI. path))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (.getBytes (json/write-str body) "UTF-8")))
                     (getResponseHeaders [] (Headers.))
                     (sendResponseHeaders [s _] (reset! status s))
                     (getResponseBody [] out)
                     (close [])))
    (let [t (.toString out "UTF-8")]
      [@status (try (json/read-str t :key-fn keyword) (catch Exception _ t))])))

(defn- waits
  "What waits for `who` (call's own arguments): the list — and the count says
   the same."
  [who & [body]]
  (let [[s {:keys [rows more]}] (apply call "/api/waiting" (or body {}) (mapcat identity who))
        [s2 w] (apply call "/api/waiting" (assoc body :count true) (mapcat identity who))]
    (is (= [200 200] [s s2]))
    (is (= {:count (count rows)} (dissoc w :more)) "the count is the list's")
    (is (= more (:more w)))
    (with-meta rows {:more more})))

(defn- write! "Ops by a writer who views every graph." [gid actor & ops]
  (let [r (binding [graphs/*views?* (constantly true)]
            (graphs/append! gid [{:ev/id (str (random-uuid)) :ev/ns gid :ev/actor actor :ev/ts (System/currentTimeMillis) :ev/type :change :ops (vec ops)}] nil))]
    (assert (nil? (:error r)) (pr-str r))))

(defn- uniq [s] (str "urn:test:waiting:" s "-" (subs (str (random-uuid)) 0 8)))

(defn- graph!
  "A graph on an ontology of its own, one loan in it, made by `maker`, the
   others granted their role → its id."
  [maker & grants]
  (let [O (uniq "onto") D (uniq "data")]
    (write! O "a-admin" [:graph-set {:ontology "ontology" :title "Lending"}]
            [:node-set "Loan" {:title "Loan" :properties {"fields" {"state" {"value" "text"}}}}])
    (assert (= 200 (first (versions/publish! O {:version "1.0.0" :who "admin"}))))
    (write! D maker [:graph-set {:ontology O :title "Loans"}])
    (write! D maker [:node-set "l1" {:kind :Loan :title "Loan 1"}])
    (access/created! D {:id maker})
    (doseq [[who role] (partition 2 grants)] (access/grant! D who role maker))
    D))

(defn- of [gid rows] (mapv (juxt :kind #(or (:version %) (:title %))) (filter #(= gid (:graph %)) rows)))

(deftest a-release-waits-for-whom-may-approve-it
  (signed-in
   #(let [logins ["w-maker@acme.com" "w-editor@acme.com" "w-reader@acme.com" "w-stranger@acme.com"]
          [maker editor reader] (map id-of logins)
          D (graph! maker editor :editor reader :viewer "client:flow" :viewer (id-of "w-third@acme.com") :editor)
          ;; the list and the door, asked of everyone: never one without the other
          agree! (fn [v expected]
                   (doseq [login logins
                           :let [listed? (boolean (some #{["release" v]} (of D (waits {:login login}))))]]
                     (is (= (contains? expected login) listed?) (str login " " v))
                     (when-not listed?
                       (is (not= 200 (first (call "/api/graph/release-approve" {:graph D :version v} :login login))) (str login " " v)))))]
      (is (= 200 (first (call "/api/graph/publish" {:graph D} :login "w-maker@acme.com"))))
      (testing "an editor who changed nothing in it — not its maker, a viewer, a stranger or a site-wide viewer"
        (agree! "r1" #{"w-editor@acme.com"})
        (is (empty? (of D (waits {:login "w-editor@acme.com" :roles "viewer"}))))
        (let [[r] (filter (comp #{D} :graph) (waits {:login "w-editor@acme.com"}))]
          (is (= {:kind "release" :version "r1" :name "w-maker@acme.com"} (select-keys r [:kind :version :name])))
          (is (number? (:at r)))))
      (testing "a required check open: nobody's; passed: the editor's"
        (binding [*checks* ["tests"]]
          (agree! "r1" #{})
          (is (= 200 (first (call "/api/graph/release-check" {:graph D :version "r1" :check "tests" :status "passed"} :token "tok-flow"))) "a check")
          (agree! "r1" #{"w-editor@acme.com"})))
      (testing "archived, it waits for nobody; back, it does"
        (write! D "a-admin" [:graph-set {:archived true}])
        (is (empty? (of D (waits {:login "w-editor@acme.com"}))))
        (write! D "a-admin" [:graph-set {:archived nil}]))
      (testing "approved: off; the next is judged from the last approved one on"
        (is (= 200 (first (call "/api/graph/release-approve" {:graph D :version "r1"} :login "w-editor@acme.com"))))
        (agree! "r1" #{})
        (write! D editor [:node-set "l2" {:kind :Loan :title "Loan 2"}])
        (is (= 200 (first (call "/api/graph/publish" {:graph D} :login "w-editor@acme.com"))))
        (agree! "r2" #{"w-maker@acme.com"}))
      (testing "a second release holds the first's changes while that is not approved: neither author's"
        (write! D maker [:node-set "l3" {:kind :Loan :title "Loan 3"}])
        (is (= 200 (first (call "/api/graph/publish" {:graph D} :login "w-maker@acme.com"))))
        (agree! "r3" #{})
        (is (= [["release" "r2"]] (of D (waits {:login "w-maker@acme.com"})))))
      (testing "approved, it takes the older one it contains off everyone's list"
        (is (= #{["release" "r2"] ["release" "r3"]} (set (of D (waits {:login "w-third@acme.com"})))))
        (is (= 200 (first (call "/api/graph/release-approve" {:graph D :version "r3"} :login "w-third@acme.com"))))
        (is (empty? (for [login (conj logins "w-third@acme.com") r (of D (waits {:login login}))] r)))))))

(deftest a-long-graph-write-holds-up-no-conversation
  (signed-in
   #(let [held (promise) done (promise)
          poll (fn [] (call "/api/conversations" {:stamp true} :login "p-anna@acme.com"))
          before (poll)
          write (future (locking (:lock @graphs/db) (deliver held true) @done))]   ; as graphs/append! holds it for 40 000 nodes
      @held
      (try (is (= before (deref (future (poll)) 3000 :waits)))
           (finally (deliver done true) @write)))))

(deftest a-conversation-waits-until-answered
  (signed-in
   #(let [[anna boris] (map id-of ["c-anna@acme.com" "c-boris@acme.com"])
          A {:id anna :name "Anna"} B {:id boris :name "Boris"}
          D (graph! anna boris :viewer)
          his (fn [] (filter (comp #{D} :graph) (waits {:login "c-boris@acme.com"})))
          c (second (conv/start! D {:target {:kind "node" :id "l1"} :text "What is this loan?" :author A :mentions [boris]}))
          say! (fn [who text & [mentions]] (is (= 200 (first (conv/post! D {:id (:id c) :text text :author who :mentions mentions})))))]
      (is (= [["conversation" "Loan 1"]] (of D (his))))
      (is (= {:name "Anna" :conversation (:id c) :target {:kind "node" :id "l1"}} (select-keys (first (his)) [:name :conversation :target])))
      (is (empty? (of D (waits {:login "c-anna@acme.com"}))) "who asked waits, nothing waits for them")
      (is (empty? (of D (waits {:login "c-boris@acme.com" :roles "viewer"}))) "who may write nothing could never answer")
      (say! A "And this one?")
      (is (= 1 (count (his))) "a word after it, to nobody: still unanswered")
      (say! B "A loan.")
      (is (empty? (his)) "answered")
      (say! B "For you too, myself." [boris])
      (is (empty? (his)) "their own word names them")
      (say! A "Sure?" [boris])
      (is (= 1 (count (his))) "named again")
      (conv/resolve! D {:id (:id c) :author A})
      (is (empty? (his)) "resolved")
      (is (= 401 (first (call "/api/waiting" {:author B}))) "signed in or nobody: never who the body names")
      (conv/reopen! D {:id (:id c) :author A})
      (testing "only titles go out, short; one that does not read back hides no other"
        (let [bad (second (conv/start! D {:target {:kind "graph"} :text "broken" :author A :mentions [boris]}))]
          (cs/exec! "UPDATE conversations SET messages='[{\"author\": NaN' WHERE id=?" (:id bad))
          (let [other (second (conv/start! D {:target {:kind "graph"} :text "broken too" :author A :mentions [boris]}))]
            (cs/exec! "UPDATE conversations SET target='{' WHERE id=?" (:id other))))
        (is (= [["conversation" "Loan 1"]] (of D (his))))
        (is (not (str/includes? (pr-str (his)) "Sure?")) "no message")
        (write! D anna [:node-set "l1" {:kind :Loan :title (apply str (repeat 500 "x"))}])
        (is (>= 201 (count (:title (first (his)))))))
      (testing "not theirs to read any more: gone; and the graph deleted"
        (access/grant! D boris nil anna)
        (is (empty? (his)))
        (access/grant! D boris :viewer anna)
        (is (= 1 (count (his))))
        (graphs/delete! D)
        (is (empty? (his)))))))

(deftest tasks-and-the-cut
  (cs/exec! "UPDATE cards SET status='withdrawn' WHERE status='open'")   ; other tests' cards would fill the 200
  (testing "sign-in off: who the body names; releases are approved at once, so none waits"
    (let [D (graph! "a-anna")
          me {:author {:id "a-boris" :name "Boris"}}
          mine #(filter (comp #{D} :graph) (waits {} me))
          c (second (conv/start! D {:target {:kind "node" :id "l1"} :text "Loan 1" :author {:id "a-anna" :name "Anna"}}))
          task! (fn [id card] (is (= 200 (first (call "/api/cards" {:op "post" :id id :conversation (:id c) :card (merge {:outcomes ["yes" "no"]} card)})))))
          t (System/currentTimeMillis) hour 3600000 k (str "t-" (subs D (- (count D) 8)) "-")]
      (is (= 200 (first (call "/api/graph/publish" {:graph D}))))
      (task! (str k 1) {:title "No deadline"})
      (task! (str k 2) {:title "Tomorrow" :deadline (+ t (* 24 hour))})
      (task! (str k 3) {:title "Overdue, still open" :deadline (- t hour) :decidable-until (+ t hour)})
      (task! (str k 4) {:title "Expired" :deadline (- t hour)})
      (task! (str k 5) {:title "Not Boris's" :exclude ["a-boris"]})
      (is (= ["Overdue, still open" "Tomorrow" "No deadline"] (map :title (mine))) "the nearest deadline first, those without one last")
      (is (= {:kind "task" :conversation (:id c) :name "api"} (select-keys (first (mine)) [:kind :conversation :name])))
      (is (not-any? #(or (:outcomes %) (:roles %) (:exclude %)) (mine)))
      (testing "a case's task names its case only where Flow is installed (its page exists there alone)"
        (is (not-any? :case (mine)))
        (with-redefs [processes/installed (constantly ["flow" {}]) processes/cases-re (re-pattern (java.util.regex.Pattern/quote D))]
          (is (= ["l1" "l1" "l1"] (map :case (mine))))))
      (testing "decided: off"
        (is (= 200 (first (call "/api/tasks" (assoc me :op "decide" :id (str k "d") :card (str k 2) :outcome "yes")))))
        (is (= 2 (count (mine)))))
      (testing "past 200 the list is cut and says so"
        (dotimes [i 205] (conv/start! D {:target {:kind "graph"} :text (str "q" i) :author {:id "a-anna" :name "Anna"} :mentions ["a-boris"]}))
        (let [rs (waits {} me)]
          (is (= [200 true] [(count rs) (:more (meta rs))]))
          (is (= "Overdue, still open" (:title (first rs)))))))
    (is (= 400 (first (call "/api/waiting" {}))) "nobody named")))
