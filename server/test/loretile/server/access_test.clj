(ns loretile.server.access-test
  "Per-graph roles (loretile.server.access, wiki/Sign-In.md § 4, slice 3):
   the one check, the op table, the doors, grants and their log, the turn-on."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.fold :as fold]
            [loretile.schema :as schema]
            [loretile.server.access :as access]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.directory :as directory]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.patch :as patch]
            [loretile.server.people :as people]
            [loretile.server.projection :as proj]
            [loretile.server.scenes :as scenes]
            [loretile.server.versions :as versions])
  (:import (com.sun.net.httpserver Headers HttpExchange HttpHandler)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; graphs.clj opens its database once per process (whichever test set the config first)
(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-access" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- signed-in
  "Run `f` with the header sign-in on, plus `auth` and `more` config."
  [f & [auth more]]
  (let [cfg (merge-with merge (assoc-in @config/current [:auth :trust-headers] true)
                        {:auth (merge {:new-graph-access :viewer} auth)} more)]
    (with-redefs [config/get-in-config (fn [path] (get-in cfg path))]
      (f))))

(defn- login->id [login] (:id (#'main/person (proxy [HttpExchange] [] (getRequestHeaders [] (doto (Headers.) (.add "LORETILE_USER" login)))))))

(defn- who [login & roles] {:id (login->id login) :name login :roles (vec roles)})

(defn- call
  "A request through the server's routes: [status body-text]."
  [method path & {:keys [login roles body token headers]}]
  (let [h (doto (Headers.) (.add "Content-Type" (if (string? body) "application/json" "application/edn")))
        out (ByteArrayOutputStream.)
        status (atom nil)
        rh (Headers.)]
    (when login (.add h "LORETILE_USER" login))
    (when roles (.add h "LORETILE_ROLES" roles))
    (when token (.add h "Authorization" (str "Bearer " token)))
    (doseq [[k v] headers] (.add h k v))
    (.handle ^HttpHandler (#'main/handler)
             (proxy [HttpExchange] []
               (getRequestMethod [] method)
               (getRequestURI [] (URI. path))
               (getRequestHeaders [] h)
               (getRequestBody [] (ByteArrayInputStream. (.getBytes (if (string? body) body (pr-str (or body {}))) "UTF-8")))
               (getResponseHeaders [] rh)
               (sendResponseHeaders [s _] (reset! status s))
               (getResponseBody [] out)
               (close [])))
    [@status (.toString out "UTF-8")]))

(defn- graph! "A graph of these ops, by a writer who views every graph." [gid actor & ops]
  (is (nil? (:error (binding [graphs/*views?* (constantly true)]
                      (graphs/append! gid [{:ev/id (str (random-uuid)) :ev/ns gid :ev/actor actor :ev/ts 1 :ev/type :change
                                            :ops (vec (or (seq ops) [[:graph-set {:title gid}]]))}] nil))))))

(defn- ontology-of "The ontology graph `g` stands on." [g] (:ontology (:graph (graphs/heads g))))

(defn- uniq [s] (str "urn:test:access:" s "-" (subs (str (random-uuid)) 0 8)))

;; «taken in» is the server's clock (main/taken-in), not the sender's (2026-12-25: one
;; edit dated 2099 stopped Compare on its graph for good)
(deftest the-server-says-when-it-took-an-event-in
  (let [g (uniq "clock") far 4070908800000 t0 (System/currentTimeMillis)
        ev (fn [id m] (merge {:ev/id id :ev/ns g :ev/actor "t" :ev/ts 10 :ev/type :change :ops [[:graph-set {:title id}]]} m))
        post (fn [b] (let [[st t] (call "POST" "/api/graph/append" :body (merge {:graph g :after 0} b))] (is (= 200 st) t)))
        recorded (fn [gid] (into {} (map (juxt :ev/id :ev/recorded)) (:events (graphs/events-after gid 0))))
        now? #(and (number? %) (<= t0 % (System/currentTimeMillis)))]
    (testing "a new graph — an import: its history keeps its times, none later than now"
      (post {:create true :events [(ev "i1" {:ev/recorded 20}) (ev "i2" {}) (ev "i3" {:ev/recorded far}) (ev "i4" {:ev/ts far})]})
      (is (= {"i1" 20 "i2" nil} (select-keys (recorded g) ["i1" "i2"])))
      (is (now? ((recorded g) "i3")))
      (is (now? ((recorded g) "i4"))))
    (testing "a time that is no whole number — kept, and Compare on that graph answered 502 — is refused, nothing stored"
      (doseq [bad ["soon" [1] 1.5 nil] :let [to (uniq "clock-bad")]]
        (is (= 422 (first (call "POST" "/api/graph/append" :body {:graph to :after 0 :create true :events [(assoc (ev "b1" {:ev/recorded bad}) :ev/ns to)]}))) (pr-str bad))
        (is (not (graphs/exists? to)))))
    (testing "a time no date holds — nanoseconds: the Graphs page was blank for everyone — is refused too"
      (doseq [bad [{:ev/ts 1757202520000000000} {:ev/ts -8640000000000001} {:ev/recorded -8640000000000001}] :let [to (uniq "clock-ns")]]
        (is (= 422 (first (call "POST" "/api/graph/append" :body {:graph to :after 0 :create true :events [(assoc (ev "b1" bad) :ev/ns to)]}))) (pr-str bad))
        (is (not (graphs/exists? to)))))
    (testing "one stored before that is read as absent: such a graph is compared, and copied"
      (doseq [bad [{:ev/recorded "soon"} {:ev/recorded [1]} {:ev/recorded nil} {:ev/recorded 1.5} {:ev/recorded 99999999999999999999999} {:ev/ts 1757202520000000000}]
              :let [from (uniq "clock-old") to (uniq "clock-old-copy") e (merge (ev "o1" bad) {:ev/ns from :ops [[:graph-set {:title "old" :ontology "ontology"}] [:node-set "n1" {:title "N1" :kind :type}]]})]]
        (with-redefs [schema/valid? (constantly true)] (is (nil? (:error (graphs/append! from [e] 0 nil true)))))
        (is (= 200 (first (call "POST" "/api/graph/compare" :body {:graph from :text "MATCH (n) RETURN n" :at 1000}))) (pr-str bad))
        (is (nil? (:error (graphs/copy! from to {:title "Копия"}))) (pr-str bad))
        (is (every? schema/instant? (map :ev/ts (:events (graphs/events-after to 0)))))))
    (testing "a graph that is here: the server's own time, whatever was sent; its maker's stays"
      (post {:events [(ev "e1" {:ev/recorded far}) (ev "e2" {:ev/recorded 5}) (ev "e3" {})]})
      (is (every? now? (map (recorded g) ["e1" "e2" "e3"])))
      (is (= 10 (:ev/ts (some #(when (= "e2" (:ev/id %)) %) (:events (graphs/events-after g 0)))))))
    (testing "a resend (its answer lost) changes nothing"
      (let [was (recorded g)]
        (post {:create true :events [(ev "i1" {:ev/recorded 20}) (ev "i2" {})]})
        (is (= was (recorded g)))))
    (testing "a copy keeps the past as the original's log has it"
      (let [to (uniq "clock-copy")]
        (with-redefs [graphs/copy-batch 2] (is (nil? (:error (graphs/copy! g to {:title "Копия"})))))
        (is (= (recorded g) (select-keys (recorded to) (keys (recorded g)))))))))

(deftest every-op-for-every-role
  (signed-in
   #(let [g (uniq "ops")
          owner (who "owner@acme.com") editor (who "editor@acme.com") viewer (who "viewer@acme.com") nobody (who "nobody@acme.com")]
      (graph! g (:id owner))
      (access/created! g owner)
      (is (nil? (access/grant! g (:id editor) :editor (:id owner))))
      (is (nil? (access/grant! g "*" nil (:id owner))) "nobody else by «everyone»")
      (is (nil? (access/grant! g (:id viewer) :viewer (:id owner))))
      (doseq [[op _] access/op-roles
              :let [b (case op "conversations" {:op "list"} "watches" {:op "list"} "vault" {:op "read"} "view-save" {:view {:title "mine"}} "view-delete" {:id "none"} {})
                    need (access/needed op viewer b)]]
        (doseq [[p r] [[owner :owner] [editor :editor] [viewer :viewer]]]
          (is (= (when-not (access/at-least? r need) 403) (first (access/refusal g p op b)))
              (str op " as " (name r) " (needs " (name need) ")")))
        (is (= 404 (first (access/refusal g nobody op b))) (str op " with no role: 404, as for no graph")))
      (testing "the rows that depend on the body"
        (is (= :viewer (access/needed "conversations" viewer {:op "post"})) "a reader talks")
        (is (= :editor (access/needed "conversations" viewer {:op "decide"})) "a card's decision writes the graph")
        (is (= :viewer (access/needed "conversations" viewer {:op "list"})))
        (is (= :editor (access/needed "watches" viewer {:op "watch"})))
        (is (= :editor (access/needed "view-save" viewer {:view {:title "t" :pinned true}})) "a pinned view is the editors'")
        (is (= :viewer (access/needed "view-save" viewer {:view {:title "t"}})) "a personal one a viewer's")
        (is (= :editor (access/needed "view-delete" viewer {:id "no-such-view"}))))
      (testing "every graph op the server answers has a row (signed in, one without is refused to all)"
        (is (empty? (remove access/op-roles @#'main/graph-ops))))
      (testing "an op without a row is refused, whatever the role"
        (is (= 403 (first (access/refusal g owner "brand-new-op" {}))))
        (is (= 403 (first (access/refusal g (who "boss@acme.com" "admin") "brand-new-op" {})))))
      (testing "no one: 401"
        (is (= 401 (first (access/refusal g nil "rows" {})))))
      (testing "an admin owns every graph"
        (is (= :owner (access/role g (who "boss@acme.com" "Admin")))))
      (testing "a group's grant, and the highest of all"
        (is (nil? (access/grant! g "group:team-a" :editor (:id owner))))
        (is (= :editor (access/role g (who "someone@acme.com" "team-a"))))
        (is (= :editor (access/role g (assoc viewer :roles ["team-a"]))) "viewer by name, editor by group: editor"))
      (testing "a client is never «everyone»"
        (is (nil? (access/grant! g "*" :viewer (:id owner))))
        (is (nil? (access/role g {:client "billing"})))
        (is (= :viewer (access/role g nobody))))
      (testing "creating: a graph not there yet takes an append from anyone signed in"
        (is (nil? (access/refusal (uniq "new") nobody "append" {})))
        (is (= 404 (first (access/refusal (uniq "new") nobody "rows" {}))))))))

(deftest grants-are-kept-logged-and-an-owner-stays
  (signed-in
   #(let [g (uniq "grants") a (who "a@acme.com") b (who "b@acme.com")
          log-count (fn [] (ffirst (proj/rows @graphs/db "SELECT count(*) FROM access_log WHERE graph=?" g)))]
      (graph! g (:id a))
      (access/created! g a)
      (is (= [{:principal (:id a) :role :owner} {:principal "*" :role :viewer}]
             (map (fn [x] (select-keys x [:principal :role])) (access/grants g))) "the maker owns it, everyone views it")
      (access/created! g b)
      (is (= 2 (count (access/grants g))) "a second maker of the same URN is no owner")
      (is (re-find #"at least one owner" (str (access/grant! g (:id a) :editor (:id a)))) "the last owner cannot go")
      (is (re-find #"at least one owner" (str (access/grant! g (:id a) nil (:id a)))))
      (is (re-find #"principal" (str (access/grant! g "bob" :viewer (:id a)))))
      (is (re-find #"role" (str (access/grant! g (:id b) :admin (:id a)))))
      (is (some? (access/grant! g "*" :owner (:id a))) "everyone never owns")
      (is (nil? (access/grant! g (:id b) "owner" (:id a))))
      (is (nil? (access/grant! g (:id a) nil (:id b))) "with another owner, the first may go")
      (is (= :owner (access/role g b)))
      (is (= :viewer (access/role g a)) "… and is left with what everyone has")
      (is (= 4 (log-count)) "every change logged: 2 at create, b owner, a revoked — and not the refusals")
      (let [[at actor gid p before after] (first (proj/rows @graphs/db "SELECT at, actor, graph, principal, role_before, role_after FROM access_log WHERE graph=? ORDER BY at DESC, rowid DESC" g))]
        (is (= [(:id b) g (:id a) "owner" nil] [actor gid p before after])))
      (testing "the doors: access and grant are the owner's"
        (is (= 200 (first (call "POST" "/api/graph/access" :login "b@acme.com" :body {:graph g}))))
        (is (= 403 (first (call "POST" "/api/graph/access" :login "a@acme.com" :body {:graph g}))) "a viewer: 403")
        (let [[s text] (call "POST" "/api/graph/grant" :login "b@acme.com" :body {:graph g :principal (:id a) :role "editor"})]
          (is (= 200 s))
          (is (some (fn [x] (= {:principal (:id a) :role :editor} (select-keys x [:principal :role]))) (:grants (edn/read-string text)))))
        (is (= 400 (first (call "POST" "/api/graph/grant" :login "b@acme.com" :body {:graph g :principal (:id b) :role nil})))
            "the last owner through the door: 400")
        (is (= 403 (first (call "POST" "/api/graph/grant" :login "a@acme.com" :body {:graph g :principal (:id a) :role "owner"})))
            "an editor makes no one owner"))
      (testing "a graph deleted takes its grants"
        (is (= 200 (first (call "POST" "/api/graph/delete" :login "b@acme.com" :body {:graph g}))))
        (is (empty? (access/grants g)))
        (is (= 404 (first (call "POST" "/api/graph/rows" :login "b@acme.com" :body {:graph g}))) "and is no one's: 404")))))

(deftest the-doors-answer-by-role
  (signed-in
   #(let [g (uniq "doors") secret (uniq "secret")]
      (testing "a person makes a graph by its first append and owns it"
        (let [me (login->id "maker@acme.com")
              [s _] (call "POST" "/api/graph/append" :login "maker@acme.com"
                          :body {:graph g :events [{:ev/id (str (random-uuid)) :ev/ns g :ev/actor me :ev/ts 1 :ev/type :change
                                                    :ops [[:graph-set {:title "Мой"} ]]}]})]
          (is (= 200 s))
          (is (= :owner (access/role g (who "maker@acme.com"))))))
      (graph! secret "x")
      (access/created! secret (who "private@acme.com"))
      (access/grant! secret "*" nil (login->id "private@acme.com"))
      (testing "no role: 404, as for a graph that never existed"
        (is (= 404 (first (call "POST" "/api/graph/rows" :login "other@acme.com" :body {:graph secret}))))
        (is (= 404 (first (call "POST" "/api/graph/rows" :login "other@acme.com" :body {:graph (uniq "never")})))))
      (testing "a viewer reads, writes nothing"
        (is (= 200 (first (call "POST" "/api/graph/rows" :login "other@acme.com" :body {:graph g}))))
        (is (= 403 (first (call "POST" "/api/graph/append" :login "other@acme.com" :body {:graph g :events []}))))
        (is (= 403 (first (call "POST" "/api/graph/delete" :login "other@acme.com" :body {:graph g})))))
      (testing "the list: only what they may view, each with their role"
        (let [rows (fn [login & [roles]] (into {} (map (juxt :id :role)) (edn/read-string (second (call "GET" "/api/graphs" :login login :roles roles)))))]
          (is (= :owner (get (rows "maker@acme.com") g)))
          (is (= :viewer (get (rows "other@acme.com") g)))
          (is (not (contains? (rows "other@acme.com") secret)) "a private graph is absent")
          (is (= :owner (get (rows "private@acme.com") secret)))
          (is (= :owner (get (rows "boss@acme.com" "admin") secret)) "an admin lists every graph")))
      (testing "no one signed in: 401"
        (is (= 401 (first (call "GET" "/api/graphs"))))))))

;; until 2026-12-26 a viewer of a graph viewed its ontology: a WRITE could give a role, and
;; every way to put a graph on an ontology had to be a way to be given one
(deftest a-graph-gives-no-role-on-its-ontology
  (signed-in
   #(let [o (uniq "onto") d (uniq "data") p (who "reader@acme.com")]
      (graph! o "x" [:graph-set {:ontology "ontology" :title "Сервисы"}]
              [:node-set "Service" {:title "Service"}])
      (graph! d "x" [:graph-set {:ontology o :title "Парк"}])
      (access/created! o (who "modeller@acme.com"))
      (access/grant! o "*" nil (login->id "modeller@acme.com"))
      (access/created! d (who "team@acme.com"))
      (access/grant! d "*" nil (login->id "team@acme.com"))
      (is (nil? (access/role o p)) "neither graph: no ontology")
      (access/grant! d (:id p) :viewer (login->id "team@acme.com"))
      (is (= :viewer (access/role d p)))
      (is (nil? (access/role o p)) "viewer of a graph on it: no role on its ontology")
      (is (= [404 (str "no graph " o)] (access/refusal o p "rows" {})) "no such graph to them")
      (let [[s t] (call "POST" "/api/graph/rows" :login "reader@acme.com" :body {:graph d})]
        (is (= 200 s))
        (is (str/includes? t "Service") "the graph itself is whole: it carries its declarations"))
      (access/grant! o (:id p) :viewer (login->id "modeller@acme.com"))
      (is (= :viewer (access/role o p)) "a role on it is given like any other")
      (testing "demos and packs: everyone reads them"
        (binding [graphs/*seeding* true] (graph! "urn:loretile:demo:access-test" "x"))
        (binding [graphs/*seeding* true] (graph! "urn:loretile:pack:access-test" "x"))
        (is (= :viewer (access/role "urn:loretile:demo:access-test" p)))
        (is (= :viewer (access/role "urn:loretile:pack:access-test" p)))
        (is (= :viewer (access/role "urn:loretile:demo:access-test" {:client "billing"})) "an agent reads them too")))))

(deftest turning-it-on-gives-every-graph-without-grants-two
  (let [old (uniq "old")]
    (graph! old "a-1234abcd")
    (signed-in
     #(do (is (pos? (access/turned-on!)))
          (is (= #{["group:admin" :owner] ["*" :editor] ["client:billing" :editor] ["client:ci" :editor]}
                 (set (map (juxt :principal :role) (access/grants old)))))
          (is (= :editor (access/role old (who "anyone@acme.com"))) "everyone signed in still edits it")
          (is (= :owner (access/role old (who "x@acme.com" "admin"))))
          (is (= :editor (access/role old {:client "billing"})))
          (is (empty? (filter (fn [x] (str/starts-with? (:principal x) "group:")) (access/grants "urn:loretile:demo:access-test")))
              "demos need none")
          (testing "idempotent: a second start changes nothing, and an owner's narrowing stays"
            (access/grant! old "*" :viewer "u-0000000000000000")
            (is (zero? (access/turned-on!)))
            (is (= :viewer (some (fn [x] (when (= "*" (:principal x)) (:role x))) (access/grants old))))))
     nil {:api {:clients {"billing" "tok-b"}} :changesets {:clients {"ci" "tok-ci"}}})))

(deftest clients-by-their-grants
  (signed-in
   #(let [g (uniq "client")]
      (testing "a client's patch makes a graph it then owns"
        (let [[s _] (call "POST" "/api/patch" :token "tok-b" :body (str "{\"graph\":\"" g "\",\"id\":\"p1\",\"create\":{\"title\":\"Billing\",\"ontology\":\"ontology\"}}"))]
          (is (= 200 s))
          (is (= :owner (access/role g {:client "billing"})))))
      (testing "another client: no role, 404; a viewer grant reads but patches not"
        (is (= 404 (first (call "POST" "/api/changes" :token "tok-o" :body (str "{\"graph\":\"" g "\",\"since\":0}")))))
        (access/grant! g "client:other" :viewer "client:billing")
        (is (= 200 (first (call "POST" "/api/changes" :token "tok-o" :body (str "{\"graph\":\"" g "\",\"since\":0}")))))
        (is (= 403 (first (call "POST" "/api/patch" :token "tok-o" :body (str "{\"graph\":\"" g "\",\"id\":\"p2\",\"nodes\":[]}"))))))
      (testing "a person in the browser: «everyone» views it (the new-graph default)"
        (is (= 200 (first (call "POST" "/api/graph/rows" :login "p@acme.com" :body {:graph g}))))))
   nil {:api {:clients {"billing" "tok-b" "other" "tok-o"}}}))

;; Flow (wiki/Flow.md § 3–4) reads a definitions graph's releases and makes its
;; cases graphs pinned from one — as the named client `flow`, no person there
(deftest a-client-reads-releases-and-makes-pinned-graphs
  (let [O (uniq "defs-model") D (uniq "defs") C (uniq "cases")
        body #(str "{\"graph\":\"" %1 "\"" %2 "}")]
    (graph! O "a-1234abcd" [:graph-set {:ontology "ontology" :title "M"}] [:node-set "Loan" {:title "Loan"}])
    (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
    (graph! D "a-1234abcd" [:graph-set {:ontology O :title "Definitions"}])
    (graph! D "a-1234abcd" [:node-set "l1" {:kind :Loan :title "Loan 1"}])
    (is (= 200 (first (versions/publish! D {:who "a"}))))
    (versions/approved! D "r1" "b-approver")
    (signed-in
     #(do
        (testing "no person and no client token: 401; a client token opens only the client graph ops"
          (is (= 401 (first (call "POST" "/api/graph/versions" :body (body D "")))))
          (is (= 401 (first (call "POST" "/api/graph/rows" :token "tok-f" :body (body D ""))))))
        (testing "judged by the client's grants: none on the graph — 404, as for a person"
          (is (= 404 (first (call "POST" "/api/graph/versions" :token "tok-f" :body (body D ""))))))
        (access/grant! D "client:flow" :viewer "a-1234abcd")
        (testing "a viewer reads the releases and one release's snapshot"
          (let [[s txt] (call "POST" "/api/graph/versions" :token "tok-f" :body (body D ""))]
            (is (= 200 s) txt)
            (is (= "r1" (:version (first (edn/read-string txt))))))
          (let [[s txt] (call "POST" "/api/graph/version" :token "tok-f" :body (body D ",\"version\":\"r1\""))]
            (is (= 200 s) txt)
            (is (str/includes? txt "\"l1\""))))
        (testing "the ontology's version, by its versioned URN: by a grant on the ontology alone"
          (is (= 404 (first (call "POST" "/api/graph/version" :token "tok-f" :body (str "{\"urn\":\"" O ":1.0.0\"}"))))))
        (testing "create-pinned from the release: the client owns the new graph, its change is the client's"
          (let [[s txt] (call "POST" "/api/graph/create-pinned" :token "tok-f"
                              :body (body C (str ",\"title\":\"Cases\",\"from-release\":{\"graph\":\"" D "\",\"version\":\"r1\"}")))]
            (is (= 200 s) txt)
            (is (= :owner (access/role C {:client "flow"})))
            (is (= #{"flow"} (set (map :ev/actor (:events (graphs/events-after C 0 nil))))))
            (is (nil? (access/role O {:client "flow"})) "made on the ontology its source is on, which the client does not view"))
          (access/grant! O "client:flow" :viewer "a-1234abcd")
          (is (= 200 (first (call "POST" "/api/graph/version" :token "tok-f" :body (str "{\"urn\":\"" O ":1.0.0\"}"))))))
        (testing "another client sees none of it"
          (is (= 404 (first (call "POST" "/api/graph/version" :token "tok-o" :body (body D ",\"version\":\"r1\""))))))
        (testing "a node of a graph the client views (an entity's shadow case, Flow.md § 8a); none of one it does not"
          (let [[s txt] (call "POST" "/api/graph/node" :token "tok-f" :body (body D ",\"id\":\"l1\""))]
            (is (= 200 s) txt)
            (is (str/includes? txt "Loan 1")))
          (is (= 404 (first (call "POST" "/api/graph/node" :token "tok-o" :body (body D ",\"id\":\"l1\""))))))
        (testing "a client that OWNS a graph shares it with another client; a viewer may not"
          (is (= 404 (first (call "POST" "/api/graph/grant" :token "tok-o" :body (body C ",\"principal\":\"client:other\",\"role\":\"viewer\"")))))
          (is (= 200 (first (call "POST" "/api/graph/grant" :token "tok-f" :body (body C ",\"principal\":\"client:other\",\"role\":\"viewer\"")))))
          (is (= :viewer (access/role C {:client "other"})))
          (is (= 403 (first (call "POST" "/api/graph/grant" :token "tok-o" :body (body C ",\"principal\":\"client:other\",\"role\":\"owner\""))))))
        (testing "a person needs no token: the client's token does not stand in for one"
          (is (= 404 (first (call "POST" "/api/graph/versions" :login "p@acme.com" :token "tok-f" :body (body D ""))))
              "a person is judged as that person — no grant on D, so no graph")))
     {:new-graph-access :none} {:api {:clients {"flow" "tok-f" "other" "tok-o"}}})))

(deftest a-pinned-graph-read-only-by-its-readers
  (let [O (uniq "r-model") D (uniq "r-defs") C (uniq "r-cases") C2 (uniq "r-open")
        body #(str "{\"graph\":\"" %1 "\",\"from-release\":{\"graph\":\"" D "\",\"version\":\"r1\"}" %2 "}")]
    (graph! O "a-1234abcd" [:graph-set {:ontology "ontology" :title "M"}] [:node-set "Loan" {:title "Loan"}])
    (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
    (graph! D "a-1234abcd" [:graph-set {:ontology O :title "Definitions"}])
    (is (= 200 (first (versions/publish! D {:who "a"}))))
    (versions/approved! D "r1" "b-approver")
    (signed-in
     #(do
        (access/grant! D "client:flow" :viewer "a-1234abcd")
        (testing ":readers — not a list of role names: 400, nothing made"
          (doseq [bad ["\"credit-officer\"" "[\"\"]" "[\" x\"]" "[1]" (str "[" (str/join "," (repeat 101 "\"r\"")) "]")]]
            (is (= 400 (first (call "POST" "/api/graph/create-pinned" :token "tok-f" :body (body C (str ",\"readers\":" bad))))) bad))
          (is (not (graphs/exists? C))))
        (testing "with :readers: no grant for everyone, each role a viewer as its group"
          (let [[s txt] (call "POST" "/api/graph/create-pinned" :token "tok-f" :body (body C ",\"readers\":[\"credit-officer\",\"ops\"]"))]
            (is (= 200 s) txt))
          (is (= #{["client:flow" :owner] ["group:credit-officer" :viewer] ["group:ops" :viewer]}
                 (set (map (juxt :principal :role) (access/grants C)))))
          (is (= :viewer (access/role C (who "co@acme.com" "credit-officer"))))
          (is (nil? (access/role C (who "else@acme.com" "clerk"))) "anyone else: no graph"))
        (testing "without :readers: [:auth :new-graph-access] for everyone, as before"
          (is (= 200 (first (call "POST" "/api/graph/create-pinned" :token "tok-f" :body (body C2 "")))))
          (is (= :viewer (access/role C2 (who "else@acme.com" "clerk"))))))
     {:new-graph-access :viewer} {:api {:clients {"flow" "tok-f"}}})))

(deftest off-is-exactly-today
  (let [g (uniq "off")]
    (graph! g "a-1234abcd")
    (is (not (access/on?)))
    (is (nil? (access/refusal g nil "delete" {})) "no checks")
    (is (= 200 (first (call "POST" "/api/graph/rows" :body {:graph g}))))
    (is (= 404 (first (call "POST" "/api/graph/access" :body {:graph g}))) "no access op")))

(deftest cards-by-their-grants
  (signed-in
   #(let [g (uniq "cards")]
      (is (= 200 (first (call "POST" "/api/patch" :token "tok-f" :body (str "{\"graph\":\"" g "\",\"id\":\"p1\",\"create\":{\"title\":\"Cases\",\"ontology\":\"ontology\"}}")))))
      (testing "a client with no role on the graph: 404 at the cards door, as anywhere"
        (is (= 404 (first (call "POST" "/api/cards" :token "tok-o"
                                :body (str "{\"op\":\"start\",\"id\":\"o1\",\"graph\":\"" g "\",\"title\":\"x\",\"target\":{\"kind\":\"graph\"}}"))))))
      (let [[s txt] (call "POST" "/api/cards" :token "tok-f"
                          :body (str "{\"op\":\"start\",\"id\":\"f1\",\"graph\":\"" g "\",\"title\":\"Case\",\"target\":{\"kind\":\"graph\"}}"))
            conv-id (second (re-find #"\"conversation\":\{[^}]*\"id\":\"([^\"]+)\"" txt))]
        (is (= 200 s) txt)
        (is (= 200 (first (call "POST" "/api/cards" :token "tok-f"
                                :body (str "{\"op\":\"post\",\"id\":\"f2\",\"conversation\":\"" conv-id "\",\"card\":{\"task\":true,\"title\":\"Approve\",\"outcomes\":[\"approve\"]}}")))))
        (testing "a person without a role on the graph: the card is not in their inbox, nor theirs to decide"
          (let [[_ inbox] (call "POST" "/api/tasks" :login "p@acme.com" :body {:op "inbox"})]
            (is (not (str/includes? inbox "Approve")) inbox))
          (is (= 404 (first (call "POST" "/api/tasks" :login "p@acme.com" :body {:op "decide" :id "d1" :card "f2" :outcome "approve"})))))
        (testing "granted, it is"
          (access/grant! g (login->id "p@acme.com") :viewer "client:flow")
          (let [[_ inbox] (call "POST" "/api/tasks" :login "p@acme.com" :body {:op "inbox"})]
            (is (str/includes? inbox "Approve") inbox)))))
   {:new-graph-access :none} {:api {:clients {"flow" "tok-f" "other" "tok-o"}}}))

(deftest mentions-complete-only-people-with-a-role
  (signed-in
   (fn [] (let [g (uniq "mention")
          person! (fn [login nm & roles] (people/signed-in! (with-meta {:id (login->id login) :name nm :roles (vec roles)} {:email login})) (login->id login))
          owner (person! "zowner@mention.test" "Zowner")
          anna (person! "zanna@mention.test" "Zanna Member")
          _ (person! "zandrei@mention.test" "Zandrei Stranger")
          team (person! "zteam@mention.test" "Ztemp" "zgroup")
          by-mail (person! "zanna.mail@mention.test" "Kirill")
          ask (fn [login q & [roles]] (let [[s b] (call "POST" "/api/graph/conversations" :login login :roles roles
                                                         :body {:graph g :op "people" :q q})]
                                        [s (when (= 200 s) (json/read-str b :key-fn keyword))]))]
      (graph! g owner)
      (access/created! g {:id owner})
      (access/grant! g "*" nil owner)
      (access/grant! g anna :viewer owner)
      (access/grant! g "group:zgroup" :viewer owner)
      (access/grant! g by-mail :editor owner)
      (testing "only people with a role on the graph — a grant, a group's — never the directory"
        (let [[s ps] (ask "zowner@mention.test" "zan")]
          (is (= 200 s))
          (is (= ["Zanna Member" "Kirill"] (map :name ps)) "the name first, then the email's match")
          (is (= "zanna@mention.test" (:email (first ps))))
          (is (not-any? #(= "Zandrei Stranger" (:name %)) ps) "a person without a role is not offered"))
        (is (= ["Ztemp"] (map :name (second (ask "zowner@mention.test" "ztem")))) "through a group")
        (is (= ["Kirill"] (map :name (second (ask "zowner@mention.test" "KIR")))) "any case"))
      (testing "everyone by «*»: the stranger too"
        (access/grant! g "*" :viewer owner)
        (is (some #(= "Zandrei Stranger" (:name %)) (second (ask "zowner@mention.test" "zandrei"))))
        (access/grant! g "*" nil owner))
      (testing "at most 8"
        (doseq [n (range 12)] (access/grant! g (person! (str "zmany" n "@mention.test") (str "Zmany " n)) :viewer owner))
        (is (= 8 (count (second (ask "zowner@mention.test" "zmany"))))))
      (testing "someone without a role on the graph asks nothing: 404"
        (is (= 404 (first (ask "zandrei@mention.test" "zan")))))))))

(deftest a-reader-talks-an-editor-decides
  (signed-in
   (fn []
     (let [g (uniq "talk") demo "urn:loretile:demo:talk-test"
           conv (fn [login roles b] (let [[s t] (call "POST" "/api/graph/conversations" :login login :roles roles :body b)]
                                      [s (when (= 200 s) (json/read-str t :key-fn keyword))]))
           owner (login->id "talk-owner@acme.com")]
       (graph! g owner)
       (access/created! g {:id owner})
       (access/grant! g "*" nil owner)
       (access/grant! g "group:credit-officer" :viewer owner)
       (testing "a viewer by group (a cases graph's credit officer) starts and posts"
         (let [[s c] (conv "co@acme.com" "credit-officer,advisor" {:graph g :op "start" :target {:kind "graph"} :text "Why this rate?"})]
           (is (= 200 s))
           (is (= 200 (first (conv "co@acme.com" "credit-officer" {:graph g :op "post" :id (:id c) :text "@talk-owner look"}))))
           (testing "cannot decide a card — that writes the graph"
             (is (= 403 (first (conv "co@acme.com" "credit-officer" {:graph g :op "decide" :id (:id c) :message "m" :card "k" :status "accepted"}))))
             (is (= 403 (first (conv "co@acme.com" "credit-officer" {:graph g :op "release" :id (:id c) :message "m" :card "k" :change "x"})))))
           (testing "resolves and reopens the one they started"
             (is (= 200 (first (conv "co@acme.com" "credit-officer" {:graph g :op "resolve" :id (:id c)}))))
             (is (= 200 (first (conv "co@acme.com" "credit-officer" {:graph g :op "reopen" :id (:id c)})))))
           (testing "another viewer may not resolve it; an editor may"
             (is (= 403 (first (conv "co2@acme.com" "credit-officer" {:graph g :op "resolve" :id (:id c)}))))
             (is (= 200 (first (conv "talk-owner@acme.com" nil {:graph g :op "resolve" :id (:id c)})))))))
       (testing "the global viewer role writes nothing, conversations included"
         (is (= 403 (first (conv "v@acme.com" "credit-officer,viewer" {:graph g :op "start" :target {:kind "graph"} :text "hi"})))))
       (testing "no role: 404"
         (is (= 404 (first (conv "else@acme.com" "clerk" {:graph g :op "start" :target {:kind "graph"} :text "hi"})))))
       (testing "a demo original takes a conversation, never a graph write"
         (binding [graphs/*seeding* true] (graph! demo "x"))
         (is (= 200 (first (conv "reader@acme.com" nil {:graph demo :op "start" :target {:kind "graph"} :text "A question"}))))
         (let [me (login->id "reader@acme.com")
               [s _] (call "POST" "/api/graph/append" :login "reader@acme.com"
                           :body {:graph demo :events [{:ev/id (str (random-uuid)) :ev/ns demo :ev/actor me :ev/ts 1 :ev/type :change
                                                        :ops [[:graph-set {:title "Mine"}]]}]})]
           (is (not= 200 s) "the graph stays read-only")))))))

;; --- the review of 2026-12-25: ways in that went around the role table -----------------

(defn- append-as
  "POST append of one change `ops` to `gid` as `login`: [status body-text]."
  [login gid ops & [create?]]
  (call "POST" "/api/graph/append" :login login
        :body (cond-> {:graph gid :events [{:ev/id (str (random-uuid)) :ev/ns gid :ev/actor (login->id login) :ev/ts 1 :ev/type :change :ops ops}]}
                create? (assoc :create true))))

(defn- private!
  "A graph of `ops` only `login` has a role on."
  [gid login & ops]
  (apply graph! gid (login->id login) ops)
  (access/created! gid (who login))
  (access/grant! gid "*" nil (login->id login)))

(defn- tool [token tname args]
  (let [[s t] (call "POST" "/api/mcp" :token token
                    :body (json/write-str {:jsonrpc "2.0" :id 1 :method "tools/call" :params {:name tname :arguments args}}))
        r (:result (json/read-str t :key-fn keyword))]
    (is (= 200 s) t)
    [(boolean (:isError r)) (get-in r [:content 0 :text])]))

(deftest naming-an-ontology-gives-nobody-a-role
  (signed-in
   #(let [S (uniq "hr") O (uniq "hr-model") N (uniq "never-made") M (uniq "shared-model")
          alice "alice@acme.com" mallory "mallory@acme.com"
          same (fn [[s a] [t b]] (= [s (str/replace a S "X")] [t (str/replace b N "X")]))
          rows (fn [g] (first (call "POST" "/api/graph/rows" :login mallory :body {:graph g})))
          changes (fn [g] (first (call "POST" "/api/changes" :token "tok-c" :body (json/write-str {:graph g :since 0}))))
          patch (fn [b] (call "POST" "/api/patch" :token "tok-c" :body (json/write-str (assoc b :id (str (random-uuid))))))]
      (private! O alice [:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Person"}])
      (private! S alice [:graph-set {:ontology O :title "HR data"}] [:node-set "bob" {:kind :Person :title "Bob earns 90000"}])
      (graph! M "x" [:graph-set {:ontology "ontology" :title "Shared"}] [:node-set "Thing" {:title "Thing"}])
      (access/created! M (who alice))
      (access/grant! M "*" :viewer (login->id alice))
      (access/grant! M "client:mal" :viewer (login->id alice))
      (is (= [404 404] [(rows S) (changes S)]) "no role to begin with")

      (testing "a person's append: refused, the same for a hidden graph and one never made — and nothing gained"
        (doseq [hidden [S O]]
          (let [g (uniq "mal") r (append-as mallory g [[:graph-set {:ontology hidden :title "mine"}]] true)]
            (is (= 422 (first r)) (second r))
            (is (str/includes? (second r) ":no-ontology"))
            (is (not (graphs/exists? g)) "nothing stored")
            (is (= {:error :no-ontology :detail N} (:error (edn/read-string (second (append-as mallory (uniq "mal") [[:graph-set {:ontology N :title "mine"}]] true)))))
                "no word of whether it exists")))
        (is (= [404 404] [(rows S) (rows O)])))
      (testing "… nor on a graph of their own already there, nor with a copy of their own beside the name"
        (let [g (uniq "mal")]
          (is (= 200 (first (append-as mallory g [[:graph-set {:ontology M :title "mine"}]] true))) "one they may view: as before")
          (is (= 422 (first (append-as mallory g [[:graph-set {:ontology S}]]))))
          (is (= 422 (first (append-as mallory g [[:graph-set {:ontology S :ontology-copy (:ontology-copy (:graph (graphs/heads g)))}]]))))
          (is (= 200 (first (append-as mallory g [[:graph-set {:ontology M :title "renamed"}]]))) "the one it is on already")
          (is (= 404 (rows S)))))
      (testing "a write nobody is named for fills in nothing: never the check silently absent"
        (let [g (uniq "nobody") ev (fn [o] [{:ev/id (str (random-uuid)) :ev/ns g :ev/actor "x" :ev/ts 1 :ev/type :change :ops [[:graph-set {:ontology o :title "x"}]]}])]
          (is (= :no-ontology (:error (:error (graphs/append! g (ev O) nil)))))
          (is (= :no-ontology (:error (:error (binding [graphs/*seeding* true] (graphs/replace! "urn:loretile:demo:learning-model" (ev O))))))
              "a shipped graph's new log neither (an add-on's package): everyone views that graph")
          (is (nil? (graphs/viewed-kg M)))
          (is (graphs/viewed? "urn:loretile:demo:learning-model") "what is shipped is everyone's")))
      (testing "a client's patch: create and set, in the words of a graph that is not there"
        (let [make (fn [o] (patch {:graph (uniq "mal") :create {:title "x" :ontology o}}))
              mine (uniq "mal")]
          (is (= 400 (first (make O))))
          (is (= (str/replace (second (make O)) O "X") (str/replace (second (make N)) N "X")))
          (is (same (make S) (make N)))
          (is (= 200 (first (patch {:graph mine :create {:title "x" :ontology M}}))) "one it may view: as before")
          (is (= 400 (first (patch {:graph mine :set {:ontology S}}))))
          (is (same (patch {:graph mine :set {:ontology S}}) (patch {:graph mine :set {:ontology N}})))
          (is (= 200 (first (patch {:graph mine :set {:ontology "latest"} :nodes [{:id "t" :type "Thing" :title "T"}]}))) "«latest» of its own")
          (is (= [404 404] [(changes S) (changes O)]))))
      (testing "an agent over MCP: create-graph and change"
        (let [g (uniq "mal") mine (uniq "mal")]
          (is (first (tool "tok-m" "create-graph" {:graph g :title "x" :ontology S})))
          (is (not (graphs/exists? g)))
          (is (not (first (tool "tok-m" "create-graph" {:graph mine :title "x" :ontology "ontology"}))))
          (is (first (tool "tok-m" "change" {:graph mine :set {:ontology O}})))
          (is (first (tool "tok-m" "list-nodes" {:graph S})))
          (is (first (tool "tok-m" "list-nodes" {:graph O})))))
      (testing "a data graph named as an ontology — by a graph stored before this — gives nobody its content"
        (let [g (uniq "old")]
          (graph! g "x" [:graph-set {:ontology S :title "old"}])
          (access/created! g (who mallory))
          (is (= :owner (access/role g (who mallory))))
          (is (= 404 (rows S)))))
      (testing "Alice's own graph is hers to delete: nobody else's graph names it"
        (is (= 200 (first (call "POST" "/api/graph/copy" :login alice :body {:graph S :to (uniq "copy") :title "copy"}))) "she copies it")))
   {:new-graph-access :none} {:api {:clients {"mal" "tok-c"}} :mcp {:writes true :clients {"mal2" "tok-m"}}}))

;; a history that passed through an ontology its writer may not view — hidden, or gone, which is
;; the same to them — is taken as written and gives nothing:
;; a graph is given the declarations of the ontology it STANDS on, and none ever stands on that
;; one, a copy written in several batches neither
(deftest an-ontology-a-history-passed-through-gives-nothing
  (signed-in
   #(let [O (uniq "hr-model") S (uniq "hr") M (uniq "shared-model") gone (uniq "gone") alice "alice@acme.com" mallory "mallory@acme.com"
          op (fn [a] [:graph-set a])
          titles (fn [n] (for [i (range n)] (op {:title (str "t" i)})))
          ev (fn [i o] {:ev/id (str "e" i) :ev/actor (login->id mallory) :ev/ts 1 :ev/type :change :ops [o]})
          load! (fn [g evs] (let [[s t] (call "POST" "/api/graph/append" :login mallory :body {:graph g :create true :events (map (fn [e] (assoc e :ev/ns g)) evs)})]
                              [s (edn/read-string t)]))
          text (fn [g] (pr-str (events/batches (graphs/event-store g) g)))
          ops (fn [g] (map :ops (:events (graphs/events-after g 0))))
          nothing? (fn [] (and (nil? (access/role O (who mallory))) (nil? (access/role S (who mallory)))
                               (= [404 404] (for [g [O S]] (first (call "POST" "/api/graph/rows" :login mallory :body {:graph g}))))))
          ;; `f`'s answer, and [where graph `g` stood, Mallory's role on `o`] after each batch it wrote
          watched (fn [g o f] (let [seen (atom []) append! graphs/append!]
                                (with-redefs [graphs/append! (fn [& as] (let [r (apply append! as)]
                                                                          (swap! seen conj [(ontology-of (g)) (access/role o (who mallory))])
                                                                          r))]
                                  [(f) @seen])))]
      (private! O alice (op {:ontology "ontology" :title "HR"}) [:node-set "Person" {:title "Person"}])
      (private! S alice (op {:ontology O :title "HR data"}) [:node-set "bob" {:kind :Person :title "Bob earns 90000"}])
      (private! gone alice (op {:ontology "ontology" :title "Old"}) [:node-set "Person" {:title "Person"}])
      (graph! M "x" (op {:ontology "ontology" :title "Shared"}) [:node-set "Thing" {:title "Thing"}])
      (access/created! M (who mallory))
      (testing "the file of a graph that moved loads whole, the ontology it was on gone, hidden or never here: one answer"
        (let [file (fn [o copy] (map-indexed ev [(op (merge {:ontology o :title "x"} copy)) [:node-set "ann" {:kind :Person :title "Ann"}]
                                                 [:node-remove "ann"] (op {:ontology M})]))
              held (select-keys (second (fold/ontology-copy-op (:kg (graphs/kg-of O)) O "v1")) [:ontology-copy :ontology-version])]
          (is (= 200 (first (call "POST" "/api/graph/delete" :login alice :body {:graph gone}))))
          (is (not (graphs/exists? gone)))
          (doseq [copy [held {}]]
            (let [to (repeatedly 4 (fn [] (uniq "loaded")))
                  answers (mapv (fn [g o] (let [[s r] (load! g (file o copy))] [s (str/replace (pr-str r) o "X")])) to [gone O S (uniq "never-made")])]
              (is (apply = answers) (pr-str answers))
              (when (seq copy)
                (is (= 200 (ffirst answers)) (pr-str answers))
                (is (every? (fn [g] (= M (ontology-of g))) to))
                (is (= (butlast (map :ops (file gone copy))) (butlast (ops (first to)))) "as it was written"))))
          (is (nothing?))))
      (testing "copied, in however many batches: it stands on that one after none, and nothing of it is filled in"
        (doseq [[was secret] [[O "Person"] [S "Bob earns 90000"]]]
          (let [g (uniq "moved")
                [[s _] seen] (watched (constantly g) was (fn [] (load! g (map-indexed ev (concat [(op {:ontology was :title "x"})] (titles 9) [(op {:ontology M})] (titles 9))))))]
            (is (= 200 s))
            (is (= [[M nil]] seen))
            (access/grant! g (login->id alice) :viewer (login->id mallory))
            ;; Alice views O herself: her copy is not to show it to its other viewers either
            (doseq [w [mallory alice] batch [1 4 5000]]
              (let [to (uniq "copy")
                    [[s _] seen] (watched (constantly to) was (fn [] (with-redefs [graphs/copy-batch batch]
                                                                       (call "POST" "/api/graph/copy" :login w :body {:graph g :to to :title "c"}))))]
                (is (= 200 s))
                (is (= #{[M nil]} (set seen)) (str w ", batches of " batch))
                (is (or (= 5000 batch) (< 1 (count seen))) "still in batches")
                (is (= (ops g) (butlast (ops to))) "the log as it was written")
                (is (not (str/includes? (str (text g) (text to)) secret)))
                (is (nothing?)))))))
      (testing "declarations it took while it was there go along"
        (let [g (uniq "moved") to (uniq "copy")]
          (graph! g "x" (op {:ontology O :title "moved"}) [:node-set "ann" {:kind :Person :title "Ann"}])
          (graph! g "x" [:node-remove "ann"])
          (graph! g "x" (op {:ontology M}))
          (access/created! g (who mallory))
          (is (= 200 (first (with-redefs [graphs/copy-batch 1] (call "POST" "/api/graph/copy" :login mallory :body {:graph g :to to :title "c"})))))
          (is (= (ops g) (butlast (ops to))))))
      (testing "no other door makes more of such a history: sent again whole or in part, a patch, a pinned graph, a release's bundle, a session's graph"
        (let [g (uniq "moved") evs (map-indexed ev [(op {:ontology O :title "x"}) (op {:ontology M})])
              same (fn [answer] (is (= (answer O) (answer (uniq "never-made"))) "hidden or never made: one answer"))
              refused (fn [status f] (same (fn [o] (let [[s t] (f o)] (is (= status s) t) [s (str/replace (str t) o "X")]))))
              versioned (fn [o] (str o ":1.0.0"))]
          (is (= 200 (first (load! g evs))))
          (is (= [200 0] (let [[s r] (load! g evs)] [s (:stored r)])))
          (is (= [200 0] (let [[s r] (load! g (take 1 evs))] [s (:stored r)])) "its first event alone: known, and the graph stays where it is")
          (is (= 422 (first (load! g [(ev 7 (op {:ontology O})) (second evs)]))) "beside a known event that moves it on, one that would leave it there")
          (is (= M (ontology-of g)))
          (versions/publish! O {:version "1.0.0" :who "a"})
          (refused 400 (fn [o] (call "POST" "/api/patch" :token "tok-c" :body (json/write-str {:graph (uniq "mal") :id (str (random-uuid)) :create {:title "x" :ontology o}}))))
          (refused 422 (fn [o] (call "POST" "/api/graph/create-pinned" :login mallory :body {:graph (uniq "mal") :ontology (versioned o)})))
          (refused 422 (fn [o] (call "POST" "/api/graph/release-import" :login mallory
                                     :body {:graph (uniq "mal") :bundle {:format "loretile-release/1" :source {:graph g :version "r1" :hash "h"}
                                                                         :ontology {:urn (versioned o) :version "1.0.0" :hash "h"} :snapshot {:nodes [] :edges []}}})))
          (refused 404 (fn [o] (call "POST" "/api/graph/append" :login mallory
                                     :body {:graph "urn:loretile:session:not-mine" :create true :events [(assoc (ev 1 (op {:ontology o})) :ev/ns "urn:loretile:session:not-mine")]})))
          (is (nothing?)))))
   {:new-graph-access :none} {:api {:clients {"mal" "tok-c"}}}))

;; a copy that is to move to another ontology is written on its source's first, which nobody but
;; its owner may view: who views the copy — everyone, from its first batch — is given nothing of it
;; (2026-12-26: a graph of their own put on it in that moment, they viewed it for good)
(deftest a-copy-on-its-way-gives-nobody-its-sources-ontology
  (signed-in
   #(let [H (uniq "hidden") D (uniq "data") X (uniq "public") c (uniq "copy") alice "alice@acme.com" bob "bob@acme.com" mallory "mallory@acme.com"
          seen (atom []) append! graphs/append!]
      (private! H alice [:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Person"}])
      (private! D alice [:graph-set {:ontology H :title "HR data"}])
      (dotimes [i 5] (graph! D (login->id alice) [:graph-set {:title (str "t" i)}]))
      (access/grant! D (login->id bob) :viewer (login->id alice))
      (is (= 200 (first (append-as alice X [[:graph-set {:ontology "ontology" :title "Public"}] [:node-set "Person" {:title "Person"}]] true))))
      (is (= 200 (first (with-redefs [graphs/copy-batch 2
                                      graphs/append! (fn [g & as]
                                                       (let [r (apply append! g as)]
                                                         (when (= g c)
                                                           (swap! seen conj [(ontology-of c) (some? (access/role c (who mallory))) (access/role H (who mallory))
                                                                             (first (append-as mallory (uniq "mine") [[:graph-set {:ontology H :title "mine"}]] true))]))
                                                         r))]
                          (call "POST" "/api/graph/copy" :login bob :body {:graph D :to c :ontology X :title "Copy"})))))
      (is (< 2 (count @seen)))
      (is (= #{[H true nil 422] [X true nil 422]} (set @seen))))
   {:new-graph-access :viewer}))

;; an old release of a graph the client may view, made on an ontology it may not (any more)
(deftest a-pinned-graph-names-no-hidden-ontology
  (let [O (uniq "p-model") O2 (uniq "p-model2") D (uniq "p-defs") C (uniq "p-cases")]
    (doseq [o [O O2]]
      (graph! o "a-1234abcd" [:graph-set {:ontology "ontology" :title "M"}] [:node-set "Loan" {:title "Loan"}])
      (is (= 200 (first (versions/publish! o {:version "1.0.0" :who "a"})))))
    (graph! D "a-1234abcd" [:graph-set {:ontology O :title "Definitions"}])
    (is (= 200 (first (versions/publish! D {:who "a"}))))
    (versions/approved! D "r1" "b-approver")
    (graph! D "a-1234abcd" [:graph-set {:ontology O2}])
    (signed-in
     #(do (access/grant! D "client:flow" :viewer "a-1234abcd")
          (is (nil? (access/role O {:client "flow"})))
          (let [[s t] (call "POST" "/api/graph/create-pinned" :token "tok-f"
                            :body (json/write-str {:graph C :from-release {:graph D :version "r1"}}))]
            (is (= 422 s) t))
          (is (not (graphs/exists? C)))
          (is (nil? (access/role O {:client "flow"}))))
     {:new-graph-access :none} {:api {:clients {"flow" "tok-f"}}})))

;; the hidden ontology's name as an EDN symbol: asked about only as text, it passed, and its
;; saved filters were read and new ones planted among them (2026-12-26)
(deftest an-ontology-is-named-by-text-or-not-at-all
  (signed-in
   #(let [O (uniq "sym-model") S (uniq "sym-data") M (uniq "sym-mine") old (uniq "sym-old") alice "alice@acme.com" mallory "mallory@acme.com"
          filters (fn [login op g b] (let [[s t] (call "POST" (str "/api/graph/filter" op) :login login :body (assoc b :graph g))] [s (json/read-str t :key-fn keyword)]))
          person [:node-set "Person" {:title "Person"}] id? schema/graph-id?]
      (private! O alice [:graph-set {:ontology "ontology" :title "HR"}] person)
      (private! S alice [:graph-set {:ontology O :title "HR data"}])
      (is (= 200 (first (filters alice "-save" S {:filter {:title "Secret" :text "title = 'earns 80000'"}}))))
      (is (= 200 (first (append-as mallory M [[:graph-set {:ontology "urn:loretile:demo:learning-model" :title "mine"}]] true))))
      (doseq [o [(symbol O) (keyword O) {:graph O} [O]]]
        (is (= 422 (first (append-as mallory M [[:graph-set {:ontology o}]]))) (pr-str o))
        (is (= 422 (first (append-as mallory (uniq "sym-new") [[:graph-set {:ontology o :title "x"}]] true))) (pr-str o)))
      (testing "a copy that is no map, by one who may read the ontology: refused, never a 500"
        (doseq [c [5 "x" [1] true]]
          (is (= 422 (first (append-as alice (uniq "sym-copy") [[:graph-set {:ontology O :ontology-copy c :title "x"}]] true))) (pr-str c))))
      (testing "JSON that is no text, from a client: the same"
        (doseq [o [5 ["x"] {:a 1} true]]
          (is (= 422 (first (call "POST" "/api/patch" :token "tok-c" :body (json/write-str {:graph (uniq "sym-json") :id (str (random-uuid)) :create {:title "x" :ontology o}})))) (pr-str o))
          (let [[failed? text] (tool "tok-m" "create-graph" {:graph (uniq "sym-mcp") :title "x" :ontology o})]
            (is failed?) (is (str/includes? text "are texts") text))))
      (testing "text that is no graph's id names none: a graph on it has the filters of its own alone"
        (doseq [o [(str O ":1.0.0") (str O " ") "software"] :let [g (uniq "sym-text")]]
          (is (= 200 (first (append-as mallory g [[:graph-set {:ontology o :title "x"}]] true))) (pr-str o))
          (is (= [200 []] (filters mallory "s" g {})) (pr-str o))
          (is (nil? (seq (get-in (graphs/heads g) [:profile :node-types]))) "and nothing is filled in")))
      (testing "a graph stored so before: its filters are its own, and an agent's list still reads"
        (with-redefs [schema/unstorable (constantly nil)
                      schema/graph-id? (fn [x] (and (instance? String x) (id? x)))
                      string? (fn [x] (or (symbol? x) (instance? String x)))]
          (graph! old (login->id mallory) [:graph-set {:ontology "urn:loretile:demo:learning-model" :title "old"}])
          (graph! old (login->id mallory) [:graph-set {:ontology (symbol O)}]))
        (is (= (symbol O) (ontology-of old)))
        (access/created! old (who mallory))
        (access/grant! old "client:mal" :viewer (login->id mallory))
        (is (= [200 []] (filters mallory "s" old {})))
        (is (= 200 (first (filters mallory "-save" old {:filter {:title "Planted" :text "title = 'x'"}}))))
        (is (= ["Secret"] (map :title (second (filters alice "s" S {})))))
        (let [[failed? text] (tool "tok-m" "list-graphs" {})]
          (is (not failed?) text)
          (is (str/includes? text old)))))
   {:new-graph-access :none} {:mcp {:writes true :clients {"mal" "tok-m"}} :api {:clients {"mal" "tok-c"}}}))

;; who reads a graph has its ontology's declarations in it: a release made on the version it holds
;; goes in without a role on the ontology (2026-12-26: refused to the graph's own owner); a newer
;; version, hidden, is still asked for — told as one that was never published
(deftest a-release-goes-into-a-graph-that-holds-its-ontology
  (signed-in
   #(let [O (uniq "rel-model") D (uniq "rel-d") D3 (uniq "rel-d3") P (uniq "rel-pinned") alice "alice@acme.com" bob "bob@acme.com" no {:error :no-ontology :detail O}
          op (fn [who o b] (let [[s t] (apply call "POST" (str "/api/graph/" o) (concat who [:body b]))]
                             [s (if (str/starts-with? t "{\"") (json/read-str t) (edn/read-string t))]))
          as-bob (partial op [:login bob]) as-flow (partial op [:token "tok-f"])
          import! (fn [as g b & [more]] (let [[s r] (as "release-import" (merge {:graph g :bundle b} more))] [s (:error r)]))
          release (fn [g] (let [[s b] (op [:login alice] "publish" {:graph g})]
                            (is (= 200 s) (pr-str b))
                            (versions/approved! g (:version b) "b-approver")
                            (second (op [:login alice] "release-export" {:graph g :version (:version b)}))))
          pinned (fn [g v] (is (= 200 (first (op [:login alice] "create-pinned" {:graph g :ontology (str O ":" v)}))))
                   (access/grant! g (login->id bob) :editor (login->id alice)))]
      (private! O alice [:graph-set {:ontology "ontology" :title "Loans"}] [:node-set "Loan" {:title "Loan"}])
      (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
      (doseq [g [D D3]]
        (private! g alice [:graph-set {:ontology O :title g}])
        (doseq [w [(login->id bob) "client:flow"]] (access/grant! g w :editor (login->id alice))))
      (pinned P "1.0.0")
      (graph! D (login->id alice) [:node-set "l1" {:kind :Loan :title "Loan 1"}])
      (let [r1 (release D)
            own (uniq "rel-own")]
        (testing "a pinned graph is made on the version the release was, named or not; on none other"
          (is (= [200 200] (for [o [{} {:ontology (str O ":1.0.0")}]] (first (as-bob "create-pinned" (merge {:graph (uniq "rel-made") :from-release {:graph D :version "r1"}} o))))))
          (is (= [422 {:error no}] (as-bob "create-pinned" {:graph (uniq "rel-made") :ontology (str O ":1.0.0")}))))
        (testing "a new graph's import, a role on the ontology none: the app's own refusal"
          (is (= [422 no] (import! as-bob own r1) (import! as-bob own r1 {:preview true}))))
        ;; the ontology goes on: the graphs on it are given 1.1.0, the pinned one is not
        (graph! O (login->id alice) [:node-set "Fee" {:title "Fee"}])
        (is (= 200 (first (versions/publish! O {:version "1.1.0" :who "a"}))))
        (is (graphs/sync-settled! 10000))
        (graph! D (login->id alice) [:node-set "f1" {:kind :Fee :title "Fee 1"}])
        (let [r2 (release D)
              known (fn [b m] (update b "ontology" merge m))]
          (testing "the version it is pinned to, the version its copy is or an older one: previewed and imported, by a person and a client"
            (is (= [200 nil] (import! as-bob P r1 {:preview true}) (import! as-bob P r1)))
            (doseq [as [as-bob as-flow]] (is (= [200 nil] (import! as D3 r2 {:preview true}))))
            (let [held (atom #{}) role access/role]
              (with-redefs [access/role (fn [g & more] (when (Thread/holdsLock (#'graphs/lock-of D3)) (swap! held conj g)) (apply role g more))]
                (is (= [[200 nil] [409 :unchanged]] (sort-by first (mapv deref (mapv (fn [_] (future (import! as-bob D3 r2))) (range 2))))) "two at once: the second finds the first's"))
              (is (= #{} @held) "no role asked under the graph's lock"))
            (is (= (str O ":1.1.0") (get-in (graphs/heads D3) [:graph :pinned-ontology :urn]))))
          (testing "an older one than its pin, which its log holds: back to that one"
            (is (= [200 nil] (import! as-bob D3 r1 {:preview true}) (import! as-bob D3 r1)))
            (is (= [(str O ":1.0.0") [:Loan]] (let [g (graphs/heads D3)] [(get-in g [:graph :pinned-ontology :urn]) (map :id (get-in g [:profile :node-types]))]))))
          (testing "a newer one needs viewer; hidden, never published or another's hash: one answer"
            (is (= [422 no] (import! as-bob P r2) (import! as-bob P r2 {:preview true})
                   (import! as-bob P (known r2 {"urn" (str O ":9.9.9")})) (import! as-bob P (known r1 {"hash" "0"})) (import! as-bob own r2)
                   (import! as-flow (uniq "rel-flow") r2)))
            (is (= (str O ":1.0.0") (get-in (graphs/heads P) [:graph :pinned-ontology :urn]))))
          (testing "keys of any kind are read as one: symbols told that a hidden version is published here"
            (let [symbols (fn [b] (into {} (for [[k v] b] [(symbol k) (if (map? v) (update-keys v symbol) v)])))]
              (is (= [422 no] (import! as-bob own (symbols r2)) (import! as-bob own (symbols (known r2 {"urn" (str O ":9.9.9")})))))))
          (testing "one with no role on the graph is told of no ontology it is on"
            (is (= [404 (str "no graph " P)] (import! (partial op [:login "mallory@acme.com"]) P r1))))
          (access/grant! O (login->id bob) :viewer (login->id alice))
          (is (= [200 nil] (import! as-bob P r2)) "a role on the ontology opens the newer one"))))
   {:new-graph-access :none} {:api {:clients {"flow" "tok-f"}}}))

;; judged by what the graph ITSELF held (2026-12-26): it did not get its own newer release back after
;; an older one, and one made after a type was removed learned that type from the old version
(deftest a-graph-gets-back-what-it-has-held-and-no-more
  (signed-in
   #(let [O (uniq "held-model") S (uniq "held-s") D (uniq "held-d") K (uniq "held-k") F (uniq "held-f") alice "alice@acme.com" bob "bob@acme.com" no {:error :no-ontology :detail O}
          op (fn [login o b] (let [[s t] (call "POST" (str "/api/graph/" o) :login login :body b)]
                               [s (if (str/starts-with? t "{\"") (json/read-str t) (edn/read-string t))]))
          import! (fn [g b & [more]] (let [[s r] (op bob "release-import" (merge {:graph g :bundle b} more))] [s (:error r)]))
          release (fn [g] (let [[s b] (op alice "publish" {:graph g})]
                            (is (= 200 s) (pr-str b))
                            (versions/approved! g (:version b) "b-approver")
                            (second (op alice "release-export" {:graph g :version (:version b)}))))
          data (fn [g] (private! g alice [:graph-set {:ontology O :title g}] [:node-set "p" {:kind :Person :title g}])
                 (access/grant! g (login->id bob) :editor (login->id alice)))
          tells? (fn [g] (str/includes? (pr-str (graphs/events-after g 0)) "ZQX"))
          pin (fn [g] (get-in (graphs/heads g) [:graph :pinned-ontology :urn]))]
      (private! O alice [:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Person"}] [:node-set "Layoff" {:title "ZQX layoff"}])
      (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
      (private! S alice [:graph-set {:ontology O :title "S"}] [:node-set "p" {:kind :Person :title "Ann"}])
      (data D)
      (let [old (release S)]
        (graph! O (login->id alice) [:node-remove "Layoff"])
        (is (= 200 (first (versions/publish! O {:version "2.0.0" :who "a"}))))
        (is (graphs/sync-settled! 10000))
        (data K)
        (let [own (release D)]
          (testing "made after a type was removed: the version that had it is refused, in the graph and in a copy of it"
            (is (= 200 (first (op bob "copy" {:graph K :to F}))))
            (doseq [g [K F]]
              (is (= [422 no] (import! g old) (import! g old {:preview true})))
              (is (not (tells? g)))))
          (testing "on the ontology since then: the old version is in its log, and its own newer release is its own"
            (is (= [200 nil] (import! D old {:preview true}) (import! D old)))
            (is (= (str O ":1.0.0") (pin D)))
            (is (= [200 nil] (import! D own {:preview true}) (import! D own)))
            (is (= (str O ":2.0.0") (pin D)))
            (is (= [200 nil] (import! D old)) "and the older one again"))
          (testing "a graph that never made a release: the ontology went by its version, so it held it"
            (graph! O (login->id alice) [:node-set "Fee" {:title "Fee"}])
            (is (= 200 (first (versions/publish! O {:version "3.0.0" :who "a"}))))
            (is (graphs/sync-settled! 10000))
            (is (= [200 nil] (import! K own))))
          (testing "pinned, by a release of its own that it did not make: that version alone"
            (is (= [422 no] (import! K old)))))))
   {:new-graph-access :none}))

;; the version beside a copy is its writer's word: a viewer's own duplicate, said to be on a newer
;; version, was given that version's declarations by a bundle of their own (2026-12-26). Who has no
;; role on the ontology is given the copy the graph's own log holds, never the published one
(deftest a-claimed-version-gives-back-what-was-claimed
  (signed-in
   #(let [O (uniq "claim-model") D (uniq "claim-d") P (uniq "claim-p") F (uniq "claim-f") F2 (uniq "claim-f2") F3 (uniq "claim-f3") C (uniq "claim-c")
          alice "alice@acme.com" bob "bob@acme.com" no {:error :no-ontology :detail O}
          op (fn [as o b] (let [[s t] (apply call "POST" (str "/api/graph/" o) (concat as [:body b]))]
                            [s (if (str/starts-with? t "{\"") (json/read-str t) (edn/read-string t))]))
          as-bob [:login bob] as-mal [:token "tok-c"]
          v (fn [n] (versions/version {:urn (str O ":" n)}))
          ;; an empty graph's release on O's version `n`, as anyone can write one
          bundle (fn [n] (let [onto {"urn" (str O ":" n) "version" n "hash" (:hash (v n))} snap {"nodes" [] "edges" [] "ontology" onto}]
                           {"format" versions/bundle-format "source" {"graph" "urn:x:y" "version" "r1" "hash" (versions/hash-of (update-keys snap keyword))}
                            "ontology" onto "snapshot" snap}))
          import! (fn [as g n & [more]] (let [[s r] (op as "release-import" (merge {:graph g :bundle (bundle n)} more))] [s (:error r)]))
          tells? (fn [g] (str/includes? (pr-str (graphs/events-after g 0)) "ZQX"))
          nothing? (fn [as g] (and (= [422 no] (import! as g "3.0.0" {:preview true}) (import! as g "3.0.0")) (not (tells? g))))
          release (fn [g] (let [[s b] (op as-bob "publish" {:graph g})]
                            (is (= 200 s) (pr-str b))
                            (versions/approved! g (:version b) "b-approver")
                            {:graph g :version (:version b)}))]
      (private! O alice [:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Person"}] [:node-set "Case" {:title "Case"}])
      (is (= 200 (first (versions/publish! O {:version "2.0.0" :who "a"}))))
      (private! D alice [:graph-set {:ontology O :title "HR data"}] [:node-set "p" {:kind :Person :title "Ann"}])
      (is (= 200 (first (op [:login alice] "create-pinned" {:graph P :ontology (str O ":2.0.0")}))))
      (doseq [g [D P]] (access/grant! g (login->id bob) :viewer (login->id alice)))
      ;; the type D has a node of is gone from the next version: D keeps the copy it has
      (graph! O (login->id alice) [:node-remove "Person"] [:node-set "Layoff" {:title "ZQX layoff"}] [:node-set "Case" {:properties {"copy" false}}])
      (is (= 200 (first (versions/publish! O {:version "3.0.0" :who "a"}))))
      (is (graphs/sync-settled! 10000))
      (doseq [[g to] [[P F] [D F2]]]
        (is (= 200 (first (op as-bob "copy" {:graph g :to to}))))
        (doseq [c ["client:mal" "client:mal2"]] (access/grant! to c :editor (login->id bob))))
      (let [newer (:event-id (v "3.0.0")) held (select-keys (:graph (graphs/heads F2)) [:ontology :ontology-copy :ontology-version])]
        (testing "the newer version's id alone, appended to a duplicate of a pinned graph and of a live one"
          (doseq [g [F F2]]
            (is (= 200 (first (append-as bob g [[:graph-set {:ontology-version newer}]]))))
            (doseq [as [as-bob as-mal]] (is (nothing? as g)))))
        (testing "in a copy of such a graph, and in its file loaded"
          (is (= 200 (first (op as-bob "copy" {:graph F2 :to F3}))))
          (is (nothing? as-bob F3))
          (let [g (uniq "claim-file")]
            (is (= 200 (first (append-as bob g [[:graph-set (assoc held :title "x")] [:graph-set {:ontology-version newer}]] true))))
            (is (nothing? as-bob g))))
        (testing "a client's patch and an agent's change name no version at all"
          (is (= 400 (first (call "POST" "/api/patch" :token "tok-c" :body (json/write-str {:graph F2 :id (str (random-uuid)) :set {:ontology-version newer}})))))
          (is (first (tool "tok-m" "change" {:graph F2 :set {:ontology-version newer}})))
          (is (nothing? as-mal F2)))
        (testing "a pinned graph made of a release published so"
          (doseq [g [F F2] :let [r (release g)] as [as-bob as-mal] named [{} {:ontology (str O ":3.0.0")}]]
            (is (= [422 {:error no}] (op as "create-pinned" (merge {:graph C :from-release r} named))))
            (is (not (graphs/exists? C)))))
        (testing "with a copy beside it: that copy comes back, and nothing of the version it is not"
          (is (= 200 (first (append-as bob F2 [[:graph-set (assoc held :ontology-version newer)] [:node-set "c" {:kind :Case :title "Case 1"}]]))))
          (is (= [200 {:graph C :pinned-ontology {:urn (str O ":3.0.0") :hash (:hash (v "3.0.0"))}}]
                 (update (op as-bob "create-pinned" {:graph C :from-release (release F2)}) 1 select-keys [:graph :pinned-ontology])))
          (is (= #{"p" "c"} (set (keys (:concepts (:kg (graphs/kg-of C)))))) "nor which of its types are test data")
          (is (= [200 nil] (import! as-bob F2 "3.0.0" {:preview true}) (import! as-bob F2 "3.0.0")))
          (doseq [g [C F2]]
            (is (= (:ontology-copy held) (get-in (graphs/heads g) [:graph :ontology-copy])))
            (is (not (tells? g)))))
        (testing "a role on the ontology: the version as published"
          (access/grant! O (login->id bob) :viewer (login->id alice))
          (let [g (uniq "claim-new")]
            (is (= [200 nil] (import! as-bob g "3.0.0" {:preview true}) (import! as-bob g "3.0.0")))
            (is (tells? g))))))
   {:new-graph-access :none} {:api {:clients {"mal" "tok-c"}} :mcp {:writes true :clients {"mal2" "tok-m"}}}))

;; a graph's own release, once the graph moved off its ontology: the preview said what it would do,
;; and the import was refused (2026-12-26)
(deftest a-preview-refuses-what-the-import-does
  (signed-in
   #(let [O (uniq "moved-model") M (uniq "moved-to") G (uniq "moved-g") alice "alice@acme.com" bob "bob@acme.com" no {:error :no-ontology :detail O}
          op (fn [login o b] (let [[s t] (call "POST" (str "/api/graph/" o) :login login :body b)]
                               [s (if (str/starts-with? t "{\"") (json/read-str t) (edn/read-string t))]))
          import! (fn [b & [more]] (let [[s r] (op bob "release-import" (merge {:graph G :bundle b} more))] [s (:error r)]))]
      (doseq [o [O M]] (private! o alice [:graph-set {:ontology "ontology" :title o}] [:node-set "Person" {:title "Person"}]))
      (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
      (private! G alice [:graph-set {:ontology O :title "G"}] [:node-set "p" {:kind :Person :title "Ann"}])
      (access/grant! G (login->id bob) :editor (login->id alice))
      (is (= 200 (first (op alice "publish" {:graph G}))))
      (versions/approved! G "r1" "b-approver")
      (graph! G (login->id alice) [:node-set "q" {:kind :Person :title "Bob"}])
      (let [r1 (second (op alice "release-export" {:graph G :version "r1"}))]
        (is (= 200 (first (import! r1 {:preview true}))))
        (graph! G (login->id alice) [:graph-set {:ontology M}])
        (is (= [422 no] (import! r1 {:preview true}) (import! r1)))
        (graph! G (login->id alice) [:graph-set {:ontology O}])
        (is (= [200 nil] (import! r1 {:preview true}) (import! r1)) "back on it: as before")))
   {:new-graph-access :none}))

;; a version's id is the same after an upgrade, the copy a graph took of it may not be: a relation
;; told on many links in the words of another of them, or a shipped ontology seeded in another
;; language. Nothing compares the two, so such a graph goes on: released, brought back, loaded again
(deftest a-copy-in-other-words-is-its-versions-still
  (signed-in
   #(let [alice "alice@acme.com" bob "bob@acme.com" eve "eve@acme.com" S (str "urn:loretile:demo:words-" (subs (str (random-uuid)) 0 8)) O (uniq "words-model")
          op (fn [login o b] (let [[s t] (call "POST" (str "/api/graph/" o) :login login :body b)]
                               [s (if (str/starts-with? t "{\"") (json/read-str t) (edn/read-string t))]))
          import! (fn [login g b & [more]] (let [[s r] (op login "release-import" (merge {:graph g :bundle b} more))] [s (:error r)]))
          release (fn [g] (let [[s b] (op alice "publish" {:graph g})]
                            (is (= 200 s) (pr-str b))
                            (versions/approved! g (:version b) "b-approver")
                            (second (op alice "release-export" {:graph g :version (:version b)}))))
          label (fn [g] (some (fn [r] (when (= :signed-by (:id r)) (:label r))) (get-in (graphs/heads g) [:graph :ontology-copy :relations])))
          ops (fn [w] [[:graph-set {:ontology "ontology" :title (str "M " w)}] [:node-set "Loan" {:title "Loan"}] [:node-set "Contract" {:title "Contract"}] [:node-set "Party" {:title "Party"}]
                       [:edge-set "Loan" :signed-by "Party" {:label w}] [:edge-set "Contract" :signed-by "Party" {:label w}]])
          log (fn [w] [{:ev/id "shipped" :ev/ns S :ev/actor "seed" :ev/ts 1 :ev/type :change :ops (ops w)}])
          seeding (fn [f] (binding [graphs/*seeding* true] (f)))
          ;; bob an editor with no role on the ontology, eve one with it (on what is shipped everyone has one)
          data (fn [o] (let [g (uniq "words-data")]
                         (private! g alice [:graph-set {:ontology o :title "Data"}] [:node-set "p" {:kind :Party :title "Ann"}])
                         (doseq [w [bob eve]] (access/grant! g (login->id w) :editor (login->id alice)))
                         g))
          other-words (fn [g w] (graph! g "older-server" [:graph-set (update (select-keys (:graph (graphs/heads g)) [:ontology :ontology-version :ontology-copy]) :ontology-copy
                                                                             (fn [c] (update c :relations (partial mapv (fn [r] (cond-> r (= :signed-by (:id r)) (assoc :label w)))))))]))
          ;; its own older release brought back, its newer one again, and its file loaded and released into
          goes-on (fn [g login]
                    (let [r1 (release g)]
                      (graph! g (login->id alice) [:node-set (str "n" (random-uuid)) {:kind :Loan :title "New"}])
                      (let [r2 (release g) to (uniq "words-file")]
                        (is (= 200 (first (call "POST" "/api/graph/append" :login login
                                                :body {:graph to :create true :events (map-indexed (fn [i e] (assoc e :ev/ns to :ev/id (str to i))) (:events (graphs/events-after g 0)))}))))
                        (doseq [[to b] [[g r1] [g r2] [to r1]]] (is (= [200 nil] (import! login to b {:preview true}) (import! login to b)) login)))))]
      (private! O alice)
      (apply graph! O (login->id alice) (ops "is signed by"))
      (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
      (access/grant! O (login->id eve) :viewer (login->id alice))
      (is (nil? (access/role O (who bob))))
      (testing "a relation's words, read off its links in another order by an older server"
        (doseq [[login label-after] [[bob "signed, in other words"] [eve "is signed by"]] :let [g (data O)]]
          (other-words g "signed, in other words")
          (goes-on g login)
          (is (= label-after (label g)) "without a role the graph keeps its own copy; with one it takes the published")))
      (testing "a shipped ontology seeded in another language: its version is not published again"
        (seeding (fn [] (graphs/append! S (log "подписан") 0) (versions/publish! S {:version "1.0.0" :who "seed"})))
        (let [before [(data S) (data S)]]
          (seeding (fn [] (graphs/replace! S (log "is signed by"))
                     (is (= :not-greater (:error (second (versions/publish! S {:version "1.0.0" :who "seed"})))))))
          (is (graphs/sync-settled! 10000))
          (access/grant! S (login->id eve) :editor "x")
          (doseq [login [bob eve] g [(if (= login bob) (first before) (second before)) (data S)]] (goes-on g login)))))
   {:new-graph-access :none}))

;; the preview's ops were of one read and judged on another: a node a colleague removed between the
;; two was «:missing» (2026-12-26)
(deftest a-preview-reads-the-graph-once
  (let [O (uniq "once-model") S (uniq "once-s") T (uniq "once-t") reader graphs/with-reader edited (atom 0)]
    (graph! O "x" [:graph-set {:ontology "ontology" :title "O"}] [:node-set "Person" {:title "Person"}])
    (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
    (doseq [g [S T]] (graph! g "x" [:graph-set {:ontology O :title g}] [:node-set "p" {:kind :Person :title g}]))
    (graph! T "x" [:node-set "gone" {:kind :Person :title "Gone"}])
    (is (= 200 (first (versions/publish! S {:who "a"}))))
    (versions/approved! S "r1" "b-approver")
    (let [bundle (second (versions/export S "r1"))
          [s b] (with-redefs [graphs/with-reader (fn [g f] (when (= 1 (swap! edited inc)) (graph! T "colleague" [:node-remove "gone"])) (reader g f))]
                  (versions/import! T bundle {:actor "y" :preview true}))]
      (is (= [200 1 0 1 (graphs/head T)] [s (:nodes b) (:removed b) (:changed b) (:head b)]) (pr-str b))
      (is (= 1 @edited)))))

;; what «Export» gave a person loads again as «Duplicate» of the same graph is allowed: they view
;; a graph on that ontology, and the file brings its own copy of the declarations
(deftest a-graphs-own-file-loads-as-its-duplicate-does
  (signed-in
   #(let [O (uniq "file-model") D (uniq "file-data") P (uniq "file-pinned") alice "alice@acme.com" bob "bob@acme.com" eve "eve@acme.com" mallory "mallory@acme.com"
          file (fn [g] (:events (graphs/events-after g 0)))
          load! (fn [login evs & [to]] (let [to (or to (uniq "file-loaded"))]
                                         [(first (call "POST" "/api/graph/append" :login login
                                                       :body {:graph to :create true :events (map-indexed (fn [i e] (assoc e :ev/ns to :ev/id (str to i))) evs)})) to]))
          bare (fn [evs] (mapv (fn [e] (update e :ops (fn [ops] (mapv (fn [[o a :as x]] (if (= :graph-set o) [o (dissoc a :ontology-copy :ontology-cqs :ontology-version)] x)) ops)))) evs))]
      (private! O alice [:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Person"}])
      (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
      (private! D alice [:graph-set {:ontology O :title "HR data"}] [:node-set "p1" {:kind :Person :title "P1"}])
      (is (= 200 (first (call "POST" "/api/graph/create-pinned" :login alice :body {:graph P :ontology (str O ":1.0.0")}))))
      (access/grant! D (login->id bob) :viewer (login->id alice))
      (access/grant! P (login->id eve) :viewer (login->id alice))
      (let [[s g] (load! bob (file D))]
        (is (= 200 s))
        (is (= (map :ops (file D)) (map :ops (file g))) "as it was written, nothing filled in")
        (is (= 200 (first (append-as bob g [[:node-set "p2" {:kind :Person :title "P2"}]])))))
      (testing "its ontology named again, without the copy it kept: the last one the file gives counts"
        (let [again [{:ev/id "again" :ev/ns D :ev/actor "a" :ev/ts 1 :ev/type :change :ops [[:graph-set {:ontology O}]]}]]
          (is (= 200 (first (load! bob (concat (file D) again)))))
          (is (= 422 (first (load! bob (concat (bare (file D)) again)))) "none given: refused")))
      (is (nil? (access/role O (who bob))))
      (testing "without its copy, onto a graph already there, or by who views no such graph: refused as before"
        (is (= 422 (first (load! bob (bare (file D))))))
        (let [mine (uniq "file-mine")]
          (is (= 200 (first (append-as bob mine [[:graph-set {:title "mine"}]] true))))
          (is (= 422 (first (append-as bob mine (:ops (first (file D))))))))
        (is (= 422 (first (load! mallory (file D))))))
      (testing "who views only a pinned graph has that version alone: a graph of theirs would be given each newer one"
        (is (= 422 (first (load! eve (file D)))))))
   {:new-graph-access :none}))

;; the sync read where a graph stood, then took its lock: one moved to another ontology in between
;; was moved back, or — sign-in on — kept a refusal of the one it had left (2026-12-26)
(deftest a-graph-that-moved-is-not-synced-back
  (doseq [run [(fn [f] (f)) signed-in]]
    (run
     #(let [A (uniq "sync-a") B (uniq "sync-b") D (uniq "sync-d") alice "alice@acme.com" bound fold/bound moved (atom false)]
        (doseq [o [A B]] (graph! o "x" [:graph-set {:ontology "ontology" :title o}] [:node-set "T" {:title "T"}]))
        (graph! D "x" [:graph-set {:ontology A :title "D"}])
        (is (graphs/sync-settled! 10000))
        (let [{:keys [kg]} (graphs/kg-of A) op (fold/ontology-copy-op kg A "newer")]
          (with-redefs [fold/bound (fn [& as]
                                     (when (compare-and-set! moved false true)
                                       (deref (future (graph! D "x" [:graph-set (assoc (second (fold/ontology-copy-op (:kg (graphs/kg-of B)) B "b1")) :title "D")])) 5000 nil))
                                     (apply bound as))]
            (is (nil? (graphs/sync-one! D A "newer" op nil)) "nothing to do")))
        (is @moved)
        (is (= B (ontology-of D)))
        (is (nil? (graphs/sync-refusal D)))))))

(deftest an-edit-is-signed-by-who-sends-it
  (signed-in
   #(let [g (uniq "signed") bob "bob@acme.com" alice (login->id "alice@acme.com")
          ev (fn [gid id actor ops] {:ev/id id :ev/ns gid :ev/actor actor :ev/ts 1 :ev/type :change :ops ops})
          send! (fn [gid login create? & evs] (first (call "POST" "/api/graph/append" :login login :body (cond-> {:graph gid :events (vec evs)} create? (assoc :create true)))))
          l1 (ev g "L1" alice [[:graph-set {:title "Limits" :ontology "ontology"}]])
          forged (ev g "L2" alice [[:node-set "limit" {:title "90 000"}]])]
      (graph! g alice)
      (is (nil? (:error (graphs/append! g [l1] nil))))
      (access/created! g {:id alice})
      (access/grant! g (login->id bob) :editor alice)
      (is (= 403 (send! g bob false forged)))
      (testing "a :create beside an event the graph holds makes it no import"
        (is (= 403 (send! g bob true l1 forged)))
        (is (= 403 (send! g bob true forged)))
        (is (not (graphs/node g "limit")) "nothing stored under her name"))
      (testing "a resend — an import's answer lost — is stored once, whoever its history names"
        (let [n (uniq "import") a (ev n "I1" alice [[:graph-set {:title "Imported" :ontology "ontology"}]]) b (ev n "I2" (login->id bob) [[:node-set "t" {:title "T"}]])]
          (is (= 200 (send! n bob true a b)))
          (is (= 200 (send! n bob true a b)) "the same events again")
          (is (= 200 (send! n bob true a b (ev n "I3" (login->id bob) [[:node-set "u" {:title "U"}]]))))
          (is (= 403 (send! n bob true a b (ev n "I4" alice [[:node-set "v" {:title "V"}]]))) "and nobody else's after"))))
   {:new-graph-access :none}))

(deftest who-brings-a-history-does-not-approve-it
  (let [O (uniq "imp-model")]
    (graph! O "a-1234abcd" [:graph-set {:ontology "ontology" :title "M"}] [:node-set "Loan" {:title "Loan"}])
    (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
    (signed-in
     #(let [g (uniq "imp") alice (login->id "alice@acme.com")
            op (fn [login o b] (let [[s t] (call "POST" (str "/api/graph/" o) :login login :body (assoc b :graph g))] [s (edn/read-string t)]))]
        (access/grant! O "*" :viewer "a-1234abcd")
        (is (= 200 (first (op "mallory@acme.com" "append" {:create true :events [{:ev/id (str (random-uuid)) :ev/ns g :ev/actor alice :ev/ts 1 :ev/type :change
                                                                                  :ops [[:graph-set {:ontology O :title "Rules"}] [:node-set "l" {:kind :Loan :title "Loan"}]]}]}))))
        (is (= 200 (first (op "mallory@acme.com" "publish" {}))))
        (let [[s b] (op "mallory@acme.com" "release-approve" {:version "r1"})]
          (is (= [403 :authored] [s (:error b)]) "every event says Alice, but Mallory brought them"))
        (access/grant! g (login->id "carol@acme.com") :editor (login->id "mallory@acme.com"))
        (is (= 200 (first (op "carol@acme.com" "release-approve" {:version "r1"}))) "another editor does"))
     {:new-graph-access :none})))

(deftest a-global-viewer-starts-no-reading
  (signed-in
   #(let [g (uniq "read") docs [{:name "a.txt" :text "Loans are paid monthly."}]
          go (fn [path roles b] (call "POST" path :login "vic@acme.com" :roles roles :body b))]
      (graph! g "x" [:graph-set {:ontology "ontology" :title "M"}])
      (access/created! g (who "owner@acme.com"))
      (access/grant! g "*" :editor (login->id "owner@acme.com"))
      (testing "an editor by «everyone», but a viewer here: nothing that writes or spends"
        (is (= 403 (first (go "/api/session" "viewer" {:op "start" :graph g :documents docs}))))
        (is (= 403 (first (go "/api/files" "viewer" {:op "start" :name "a.txt" :size 3 :sha256 (apply str (repeat 64 "a")) :type "text/plain"})))))
      (testing "without the role: started, and gone on with while the role on its graph lasts"
        (let [[s t] (go "/api/session" "clerk" {:op "start" :graph g :documents docs})
              sid (:session (edn/read-string t))]
          (is (= 200 s) t)
          (is (= 200 (first (go "/api/session" "clerk" {:op "stop" :session sid}))))
          (is (= 403 (first (go "/api/session" "viewer" {:op "resume" :session sid}))))
          (is (= 403 (first (go "/api/session" "viewer" {:op "decide" :session sid :contradiction "x"}))) "nor decided")
          (access/grant! g "*" nil (login->id "owner@acme.com"))
          (is (= 404 (first (go "/api/session" "clerk" {:op "resume" :session sid}))) "it would read on in a graph no longer theirs")
          (access/grant! g "*" :editor (login->id "owner@acme.com"))
          (is (= 200 (first (go "/api/session" "clerk" {:op "resume" :session sid}))))
          (go "/api/session" "clerk" {:op "stop" :session sid}))))
   {:new-graph-access :none}))

;; until 2026-12-26 everyone with a graph on the ontology read every filter: its title, the values
;; it compares with, its author
(deftest a-saved-filter-is-its-authors-and-of-who-may-open-its-graph
  (signed-in
   #(let [O (uniq "f-model") A (uniq "f-a") M (uniq "f-m") M2 (uniq "f-m2") alice "alice@acme.com" mallory "mallory@acme.com" modeller "modeller@acme.com"
          op (fn [login o b & [roles]] (let [[s t] (call "POST" (str "/api/graph/" o) :login login :roles roles :body b)] [s (json/read-str t :key-fn keyword)]))
          save! (fn [login g f] (op login "filter-save" {:graph g :filter f}))
          listed (fn [login g & [roles]] (into {} (map (juxt :title (fn [f] (boolean (:fixed f))))) (second (op login "filters" {:graph g} roles))))
          share! (fn [g login role] (is (nil? (access/grant! g (login->id login) role "x"))))
          text-of (fn [id] (ffirst (proj/rows @graphs/db "SELECT text FROM filters WHERE id=?" id)))]
      (graph! O "x" [:graph-set {:ontology "ontology" :title "M"}] [:node-set "Loan" {:title "Loan"}])
      (access/created! O (who modeller))
      (access/grant! O "*" :viewer (login->id modeller))
      (doseq [[g login] [[A alice] [M mallory] [M2 mallory]]]
        (is (= 200 (first (append-as login g [[:graph-set {:ontology O :title g}]] true)))))
      (let [[s f] (save! alice A {:title "Big" :text "title = 'big'"})
            id (:id f) none [404 {:error (str "no filter " id)}]]
        (is (= [200 (login->id alice)] [s (:owner f)]) "its author kept, whatever the browser said")
        (is (not (contains? f :graph)) "nor is the graph it was saved on told")
        (testing "one with no role on its graph: through a graph of their own on the ontology there is none, its id guessed or not"
          (is (= {} (listed mallory M)))
          (is (= none (save! mallory M {:id id :title "Big" :text "title = 'none'"}) (op mallory "filter-delete" {:graph M :id id})))
          (is (= [404 {:error "no filter nothing"}] (op mallory "filter-delete" {:graph M :id "nothing"})) "as for an id nobody has")
          (testing "an editor of the ontology, and a client, no more than they"
            (share! M modeller :editor)
            (is (= {} (listed modeller M)))
            (is (= none (op modeller "filter-delete" {:graph M :id id})))
            (is (nil? (access/filter-right {:client "crm"} {:owner "crm" :scope O :graph A})))
            (is (nil? (access/grant! A "client:crm" :viewer "x")))
            (is (= :use (access/filter-right {:client "crm"} {:owner "crm" :scope O :graph A})) "a client is never its author"))
          (is (= "title = 'big'" (text-of id))))
        (testing "who may open its graph sees it on any graph of the ontology, never changes it"
          (share! A mallory :viewer)
          (is (= {"Big" true} (listed mallory M) (listed mallory A)))
          (is (= 403 (first (save! mallory M {:id id :title "Big" :text "title = 'none'"}))))
          (is (= 403 (first (op mallory "filter-delete" {:graph M :id id}))))
          (is (= "title = 'big'" (text-of id))))
        (testing "a new one of their own: saved, changed, deleted; on a graph nobody else opens, nobody else's"
          (let [[s mine] (save! mallory M2 {:title "Mine" :text "title = 'm'"})]
            (is (= 200 s))
            (is (= {"Big" true "Mine" false} (listed mallory M)))
            (is (= {} (listed modeller M)))
            (is (= {"Big" false} (listed alice A)))
            (is (= 200 (first (save! mallory M {:id (:id mine) :title "Mine" :text "title = 'n'"}))))
            (is (= {"Mine" false} (listed modeller M)) "its author saved it again on a graph they share: theirs too")
            (is (= 200 (first (op mallory "filter-delete" {:graph M :id (:id mine)}))))))
        (testing "its author keeps it without the graph; an admin has every one"
          (share! A modeller :owner)
          (share! A alice nil)
          (is (= 200 (first (append-as alice (str A "-2") [[:graph-set {:ontology O :title "2"}]] true))))
          (is (= {"Big" false} (listed alice (str A "-2"))))
          (is (= {"Big" false} (listed "boss@acme.com" M "admin")))
          (is (= {"Big" false} (listed modeller M)))
          (is (= 200 (first (save! alice (str A "-2") {:id id :title "Big" :text "title = 'BIG'"}))))
          (is (= {} (listed modeller M) (listed modeller A)) "saved on another graph by its author, it is that one's"))
        (testing "an editor of the ontology who may open its graph changes it, through any graph: it stays where its author saved it"
          (share! (str A "-2") modeller :viewer)
          (is (= {"Big" false} (listed modeller M)))
          (is (= 200 (first (save! modeller M {:id id :title "Big" :text "title = 'big!'"}))))
          (is (= ["title = 'big!'" {}] [(text-of id) (listed mallory M)]) "not the graph's it was changed through")
          (is (= {"Big" false} (listed alice (str A "-2")) (listed modeller M)))
          (is (= 200 (first (op modeller "filter-delete" {:graph M :id id}))))
          (is (nil? (text-of id))))
        (testing "one that names no graph, from before: everyone's on the ontology — till its author saves it again"
          (let [[_ {:keys [id]}] (save! modeller A {:title "Old" :text "title = 'old'"})]
            (share! A mallory nil)
            (is (= {} (listed mallory M2)))
            (proj/exec! @graphs/db "UPDATE filters SET graph=NULL WHERE id=?" id)
            (is (= {"Old" true} (listed mallory M2)))
            (is (= 403 (first (op mallory "filter-delete" {:graph M2 :id id}))))
            (is (= 200 (first (op "boss@acme.com" "filter-save" {:graph M :filter {:id id :title "Old" :text "title = 'old!'"}} "admin"))))
            (is (= ["title = 'old!'" {"Old" true}] [(text-of id) (listed mallory M2)]) "somebody else's change takes it from nobody")
            (is (= 200 (first (save! modeller A {:id id :title "Old" :text "title = 'older'"}))))
            (is (= {} (listed mallory M2)))
            (testing "sign-in off: everyone's, as ever"
              (with-redefs [access/on? (constantly false)]
                (is (= ["Old"] (map :title (scenes/filters M2 (fn [f] (access/filter-right nil f))))))))))
        (testing "a shipped one: everyone's to use, an admin's to change"
          (let [f {:owner "loretile" :scope "urn:loretile:demo:access-test" :graph "urn:loretile:demo:access-test"}]
            (is (= :use (access/filter-right (who mallory) f)))
            (is (= :change (access/filter-right (who "boss@acme.com" "admin") f)))))))
   {:new-graph-access :none}))

;; a file made before: its filters name no graph, but for the shipped ones — their ontology, everyone's,
;; or an admin's edit of one would have made it theirs alone
(deftest the-filters-of-an-older-file-gain-their-graph
  (let [db (proj/open (str (Files/createTempDirectory "loretile-old-filters" (make-array FileAttribute 0)) "/old.sqlite3"))
        x! (fn [& as] (apply proj/exec! db as))]
    (try
      (x! "CREATE TABLE filters (id TEXT PRIMARY KEY, scope TEXT, title TEXT, text TEXT, owner TEXT, created INTEGER, changed INTEGER)")
      (x! "CREATE TABLE shipped_filters (id TEXT PRIMARY KEY, scope TEXT, hash TEXT)")
      (x! "INSERT INTO filters VALUES ('p.old','urn:loretile:demo:platform','Old','type = Service','loretile',1,1)")
      (x! "INSERT INTO shipped_filters VALUES ('p.old','urn:loretile:demo:platform','1')")
      (x! "INSERT INTO filters VALUES ('mine','urn:acme:model','Mine','title = 1','u-1',1,1)")
      (dotimes [_ 2] (events/sqlite db))
      (is (= [["mine" nil] ["p.old" "urn:loretile:demo:platform"]] (map vec (proj/rows db "SELECT id, graph FROM filters ORDER BY id"))))
      (finally (proj/close db)))))

;; whoever lost all access went on reading each newer version of an ontology in a copy made before
;; (2026-12-26, decided); a graph that is no copy goes on as ever, whoever owns it
(deftest a-copy-follows-its-ontology-while-an-owner-may-read-it
  (signed-in
   #(let [O (uniq "cut-model") O2 (uniq "cut-other") D (uniq "cut-data") E (uniq "cut-honest") C (uniq "cut-copy") C2 (uniq "cut-copy2") CC (uniq "cut-chain") G (uniq "cut-team") K (uniq "cut-client")
          alice "alice@acme.com" bob "bob@acme.com" carol "carol@acme.com" eve "eve@acme.com" n (atom 0)
          op (fn [login o b & [roles]] (let [[s t] (call "POST" (str "/api/graph/" o) :login login :roles roles :body b)]
                                         [s (if (str/starts-with? t "{\"") (json/read-str t) (edn/read-string t))]))
          share! (fn [g p role] (is (= 200 (first (op alice "grant" {:graph g :principal (if (str/includes? p "@") (login->id p) p) :role role} "admin"))) (str g p role)))
          copy! (fn [login from to & [roles]] (is (= 200 (first (op login "copy" {:graph from :to to :title "Copy"} roles)))))
          ;; the ontology gains a type; the graphs that have it once the sync has run
          has? (fn [g t] (boolean (some (fn [x] (= t (:id x))) (get-in (graphs/heads g) [:profile :node-types]))))
          grow! (fn [] (let [t (str "T" (swap! n inc))]
                         (is (= 200 (first (append-as alice O [[:node-set t {:title t}]]))))
                         (is (graphs/sync-settled! 10000))
                         (into #{} (filter (fn [g] (has? g (keyword t)))) [D E C C2 CC G K])))
          state (fn [login g] (:error (:refused (second (op login "synced" {:graph g})))))]
      (doseq [o [O O2]] (private! o alice [:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Person"}]))
      (doseq [g [D E]] (private! g alice [:graph-set {:ontology O :title "HR data"}] [:node-set "p1" {:kind :Person :title "P1"}]))
      (testing "an honest data graph: its owner has no role on the ontology"
        (access/grant! E (login->id eve) :owner "x")
        (access/grant! E (login->id alice) nil "x")
        (is (nil? (access/role O (who eve)))))
      (share! D bob :viewer)
      (copy! bob D C)
      (is (= D (:copy-of (:meta (events/summary (graphs/event-store) C)))) "kept with its summary, past a restart")
      (is (not (str/includes? (second (call "GET" "/api/graphs" :login bob)) "copy-of")) "and said to nobody")
      (is (not-any? (fn [e] (str/includes? (pr-str e) "copy-of")) (:events (graphs/events-after C 0))))
      (share! C carol :viewer)
      (copy! carol C CC)
      (testing "he may read the graph it was copied from, and so on along the chain"
        (is (= #{D E C CC} (grow!)))
        (is (= [nil nil] [(state bob C) (state carol CC)])))
      (testing "that graph closed to him: the copy, and the copies of it, are given nothing newer; the others are"
        (share! D bob nil)
        (is (= #{D E} (grow!)))
        (is (= [:cut-off :cut-off :cut-off] [(state bob C) (state carol CC) (state carol C)]) "its owner is told, and whoever else may open it")
        (is (= [404 nil] [(first (op eve "synced" {:graph C})) (state eve C)]) "nobody else")
        (is (nil? (state eve E)))
        (testing "by no other door: a client's «latest», a copy of the copy, its file loaded as a new graph"
          (access/grant! C "client:crm" :editor "x")
          (let [[s t] (call "POST" "/api/patch" :token "tok-c" :body (json/write-str {:graph C :id (str (random-uuid)) :set {:ontology "latest"}}))]
            (is (= 400 s) t))
          (copy! bob C C2)
          (is (= 422 (first (call "POST" "/api/graph/append" :login bob
                                  :body {:graph (uniq "cut-file") :create true
                                         :events (map-indexed (fn [i e] (assoc e :ev/id (str "f" i))) (:events (graphs/events-after C 0)))}))))
          (is (= #{D E} (grow!)))
          (is (not-any? (fn [g] (has? g :T2)) [C C2 CC]))
          (is (= 200 (first (append-as bob C [[:node-set "p2" {:kind :Person :title "P2"}]]))) "it works on, as it stands")))
      (testing "access come back — a role, a group, admin — and the copy, asked how it stands, catches up by itself; so does the next sync"
        (is (= :cut-off (state bob C)))
        (is (not (has? C :T2)) "asking brings nothing while he may not read it")
        (share! O bob :viewer)
        (is (= [nil true true] [(state bob C) (has? C :T2) (has? C :T3)]) "nobody changed the ontology since")
        (let [asked (atom 0)]
          (with-redefs [graphs/sync-later! (fn [_] (swap! asked inc))] (state bob C) (state alice D))
          (is (= 0 @asked) "nothing is behind: no sync is asked for"))
        (with-redefs [people/gone? (fn [id] (= id (login->id bob)))] (is (= #{D E} (grow!)) "one the directory says is gone reads nothing"))
        (is (= #{D E C C2 CC} (grow!)))
        (share! O bob nil)
        (is (= #{D E} (grow!)))
        (share! O "group:hr" :viewer)
        (is (= #{D E} (grow!)))
        (op bob "synced" {:graph C} "hr")
        (is (= #{D E C C2 CC} (grow!)))
        (op bob "synced" {:graph C} "clerk")
        (is (= #{D E} (grow!)))
        (op bob "synced" {:graph C} "Admin")
        (is (= #{D E C C2 CC} (grow!)))
        (op bob "synced" {:graph C} "clerk")
        (is (= #{D E} (grow!))))
      (testing "another owner who may read it does"
        (access/grant! C (login->id alice) :owner "x")
        (is (= #{D E C C2 CC} (grow!)))
        (access/grant! C (login->id alice) nil "x"))
      (testing "owned by a group: it, or any person who holds it"
        (share! D bob :viewer) (copy! bob D G) (share! D bob nil)
        (access/grant! G "group:team" :owner "x") (access/grant! G (login->id bob) nil "x")
        (op eve "synced" {:graph E} "team")
        (is (= #{D E} (grow!)))
        (share! O eve :viewer)
        (is (= #{D E G} (grow!)))
        (op eve "synced" {:graph E} "clerk")
        (is (= #{D E} (grow!)) "no longer of the team")
        (share! O "group:team" :viewer)
        (is (= #{D E G} (grow!)))
        (share! O "group:team" nil))
      (testing "owned by a client: while the configuration has it"
        (share! D bob :viewer) (copy! bob D K) (share! D bob nil)
        (access/grant! K "client:crm" :owner "x") (access/grant! K (login->id bob) nil "x")
        (is (= #{D E} (grow!)))
        (share! O "client:crm" :viewer)
        (is (= #{D E K} (grow!)))
        (with-redefs [access/clients (constantly [])] (is (= #{D E} (grow!))))
        (share! O "client:crm" nil))
      (testing "the graph it was copied from is open to him again, but on another ontology now: nothing of the old one"
        (share! D bob :viewer)
        (is (= #{D E C C2 CC} (grow!)))
        (is (= 200 (first (append-as alice D [(fold/ontology-copy-op (:kg (graphs/kg-of O2)) O2 "v")]))))
        (is (= #{E} (grow!)))
        (is (= :cut-off (state bob C))))
      (testing "sign-in off: every copy follows, as ever"
        (with-redefs [access/on? (constantly false)]
          (is (not (graphs/cut-off? C))))))
   {:new-graph-access :none} {:api {:clients {"crm" "tok-c"}}}))

;; who may read a graph is asked before its lock, or two writes wait for each other for good
(deftest a-copys-owners-are-asked-under-no-lock
  (signed-in
   #(let [O (uniq "lock-model") D (uniq "lock-data") C (uniq "lock-copy") alice "alice@acme.com" bob "bob@acme.com" held (atom #{}) asked (atom 0) reads access/owner-reads?]
      (private! O alice [:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Person"}])
      (private! D alice [:graph-set {:ontology O :title "HR data"}])
      (access/grant! D (login->id bob) :viewer (login->id alice))
      (is (= 200 (first (call "POST" "/api/graph/copy" :login bob :body {:graph D :to C}))))
      (with-redefs [access/owner-reads? (fn [& as] (swap! asked inc) (doseq [g [O D C]] (when (Thread/holdsLock (#'graphs/lock-of g)) (swap! held conj g))) (apply reads as))]
        (is (= 200 (first (append-as alice O [[:node-set "Fee" {:title "Fee"}]]))))
        (is (graphs/sync-settled! 10000))
        (call "POST" "/api/graph/synced" :login bob :body {:graph C}))
      (is (pos? @asked))
      (is (= #{} @held)))
   {:new-graph-access :none}))

;; each copy's owner was asked of the directory before the first graph was synced: one that hung
;; kept every graph on the ontology waiting for minutes (2026-12-26)
(deftest a-directory-that-hangs-keeps-no-other-graph-waiting
  (with-redefs [directory/lookup (constantly {:error "no answer"})]
    (signed-in
     #(let [O (uniq "dir-model") D (uniq "dir-data") E (uniq "dir-z") alice "alice@acme.com" people ["bob@acme.com" "carol@acme.com"]
            copies (into {} (map (fn [p] [(login->id p) (uniq "dir-copy")])) people)
            have (fn [t] (into #{} (filter (fn [g] (some (fn [x] (= t (:id x))) (get-in (graphs/heads g) [:profile :node-types])))) (into [D E] (vals copies))))
            ;; the ontology gains type `t`, nobody looked up yet → [who the sync asked of, the graphs that had `t` by then]
            grow! (fn [t] (let [seen (atom [])]
                            (reset! @#'people/looked-up {})
                            (with-redefs [directory/lookup (fn [_ p] (when (not= (login->id alice) (:id p)) (swap! seen conj [(:id p) (have t)])) {:error "no answer"})]
                              (is (= 200 (first (append-as alice O [[:node-set (name t) {:title (name t)}]]))))
                              (is (graphs/sync-settled! 10000)))
                            @seen))]
        (private! O alice [:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Person"}])
        (doseq [g [D E]] (private! g alice [:graph-set {:ontology O :title "HR data"}]))
        (doseq [p people]
          (access/grant! D (login->id p) :viewer "x")
          (is (= 200 (first (call "POST" "/api/graph/copy" :login p :body {:graph D :to (get copies (login->id p))})))))
        (testing "the graphs that are no copies first, then each copy as soon as its own owner is answered for"
          (let [[[a had-a] [b had-b] :as seen] (grow! :T1)]
            (is (= (set (keys copies)) (set (map first seen))))
            (is (= 2 (count seen)))
            (is (= #{D E} had-a))
            (is (= #{D E (copies a)} had-b))
            (is (= (into #{D E} (vals copies)) (have :T1)))))
        (testing "an ontology open to everyone: nobody is asked for"
          (access/grant! O "*" :viewer "x")
          (is (= [] (grow! :T2)))
          (is (= (into #{D E} (vals copies)) (have :T2)))))
     {:new-graph-access :none :directory {:source "scim"}})))

;; two requests of one person make the same graph at once (two tabs, a resend): the second
;; asked «may they?» twice and got two answers — a refusal with nothing to say, an exception
(deftest a-new-graphs-first-writes-come-together
  (signed-in
   #(let [bob "bob@acme.com" me (login->id bob)]
      (dotimes [_ 30]
        (let [g (uniq "race") go (promise)
              write (fn [i] (future @go (first (call "POST" "/api/graph/append" :login bob
                                                     :body {:graph g :events [{:ev/id (str "a" i) :ev/ns g :ev/actor me :ev/ts 1 :ev/type :change
                                                                               :ops [[:graph-set {:title "raced"}]]}]}))))
              writes (mapv write (range 6))]
          (deliver go true)
          (is (= (repeat 6 200) (map deref writes))))))
   {:new-graph-access :none}))

;; a write that held its graph's lock while it asked for its writer's role, which took every
;; graph's lock in turn, or for the ontology it named: two such at once waited for each other
;; for good, and with them every list of the graphs (2026-12-26)
(deftest a-write-waits-for-no-other-graph-while-it-holds-its-own
  (signed-in
   #(let [O (uniq "lk-model") A (uniq "lk-a") B (uniq "lk-b") alice "alice@acme.com" patch! graphs/patch! bound fold/bound
          soon (fn [f] (deref (future (f)) 5000 :waits))
          ;; graph `g`'s lock held by another thread, until the fn answered is called — at most 10 s
          hold! (fn [g] (let [in (promise) out (promise)]
                          (future (graphs/read-graph g (fn [_ _] (deliver in true) (deref out 10000 nil))))
                          @in
                          (fn [] (deliver out true))))]
      (is (= 200 (first (append-as alice O [[:graph-set {:ontology "ontology" :title "Model"}] [:node-set "T" {:title "T"}]] true))))
      (doseq [g [A B]] (is (= 200 (first (append-as alice g [[:graph-set {:ontology O :title g}]] true)))))
      (access/grant! A "client:flow" :editor (login->id alice))
      (testing "a client's patch onto its ontology's latest copy, a role given meanwhile (what was known of its own is asked anew): written while another graph is held"
        (is (= 200 (with-redefs [graphs/patch! (fn [& as] (access/grant! B (login->id "bob@acme.com") :viewer (login->id alice))
                                                 (let [let-go (hold! B)] (try (apply patch! as) (finally (let-go)))))]
                     (soon (fn [] (first (call "POST" "/api/patch" :token "tok-f"
                                               :body (json/write-str {:graph A :id "p1" :set {:ontology "latest"} :nodes [{:id "n" :type "T" :title "N"}]})))))))))
      (testing "a write that names an ontology being written waits for it, and keeps nobody from its graph"
        (let [held (promise)
              w (with-redefs [fold/bound (fn [& as] (when-not (realized? held) (deliver held (hold! O))) (apply bound as))]
                  (let [w (future (first (append-as alice A [[:graph-set {:ontology O :title "A"}]])))]
                    @held (Thread/sleep 200)
                    (is (= O (soon (fn [] (ontology-of A)))))
                    w))]
          (@held)
          (is (= 200 (deref w 5000 :waits))))))
   {:new-graph-access :none} {:api {:clients {"flow" "tok-f"}}}))

;; a door lets anyone signed in name a graph that is not there: one that is MADE between that
;; judgement and what the request then does is its maker's (2026-12-25: whoever knew its URN
;; and kept asking read a private graph as it was imported, or wrote a node into it)
(deftest a-graph-made-meanwhile-is-no-graph
  (let [alice "alice@acme.com" mal "mallory@acme.com"
        secret [[:graph-set {:ontology "ontology" :title "HR"}] [:node-set "Person" {:title "Redundancy list"}]]
        ev (fn [g login id ops] {:ev/id id :ev/ns g :ev/actor (login->id login) :ev/ts 1 :ev/type :change :ops ops})
        append (fn [login g evs & [more]] (call "POST" "/api/graph/append" :login login :body (merge {:graph g :after 0 :events evs} more)))
        ;; `ask` of a new graph g, which Alice makes just before `at` runs in it for the first time
        ;; (on a thread of her own: her request shares nothing with this one)
        beside (fn [at ask]
                 (let [g (uniq "meanwhile") first? (atom true) was @at]
                   (with-redefs-fn {at (fn [& args]
                                         (when (compare-and-set! first? true false)
                                           (doto (Thread. #(append alice g [(ev g alice (str g "-1") secret)] {:create true})) .start .join))
                                         (apply was args))}
                     #(let [[status text] (ask g)]
                        ;; its status, whether it told of the graph, the graph's events, whether X is in it
                        [status (when (str/includes? (str text) "edundancy") :told) (graphs/head g) (some? (graphs/node g "X"))]))))
        judged #'main/role-refusal
        x (fn [g login] (ev g login (str g "-x") [[:node-set "X" {:title "By Mallory"}]]))
        client (fn [path token b] (call "POST" path :token token :body (json/write-str b)))
        none [404 nil 1 false]]
    (signed-in
     #(do
        (testing "a stranger who knows its name: nothing read, nothing stored, as on any graph they have no role on"
          (is (= none (beside judged (fn [g] (append mal g [])))) "an append of no events")
          (is (= none (beside judged (fn [g] (append mal g [] {:since 0})))))
          (is (= none (beside judged (fn [g] (append mal g [(x g mal)])))) "one of their own")
          (is (= none (beside judged (fn [g] (append mal g [(x g mal)] {:create true})))))
          (is (= none (beside judged (fn [g] (append mal g [(ev g alice (str g "-1") secret) (x g alice)] {:create true})))) "as an import of hers")
          (is (= none (beside judged (fn [g] (call "POST" "/api/graph/create-pinned" :login mal :body {:graph g :title "Mine"})))))
          (is (= none (beside judged (fn [g] (call "POST" "/api/graph/release-import" :login mal :body {:graph g :preview true :bundle {}}))))))
        (testing "two copies of one graph to one name at once: the first is its maker's, title and all"
          (let [src (uniq "copied") to (uniq "copy") copy (fn [login title] (first (call "POST" "/api/graph/copy" :login login :body {:graph src :to to :title title})))
                first? (atom true) was graphs/append!]
            (append alice src [(ev src alice (str src "-1") secret)] {:create true})
            (access/grant! src "*" :viewer (login->id alice))
            (is (= 404 (with-redefs [graphs/append! (fn [& args]
                                                      (when (compare-and-set! first? true false) (doto (Thread. (fn [] (copy alice "Hers"))) .start .join))
                                                      (apply was args))]
                         (copy mal "Mine"))))
            (is (= "Hers" (:title (:graph (graphs/heads to)))))))
        (testing "a client's doors"
          (is (= none (beside #'patch/apply! (fn [g] (client "/api/patch" "tok-m" {:graph g :id "p1" :create {:title "Mine" :ontology "ontology"} :nodes [{:id "X" :title "By Mallory"}]})))))
          (is (= none (beside #'patch/apply! (fn [g] (client "/api/patch" "tok-m" {:graph g :id "p1" :base 0 :create {:title "Mine" :ontology "ontology"}})))) "nor how far it is")
          (is (= 404 (first (beside #'cards/api (fn [g] (client "/api/cards" "tok-m" {:op "start" :id (str g "-c") :graph g :title "Hello" :target {:kind "graph"}})))))
              "a conversation makes no graph: none there, none let through")
          (is (= [200 nil 1 false] (beside #'patch/apply! (fn [g] (let [[s t] (client "/api/mcp" "tok-a" {:jsonrpc "2.0" :id 1 :method "tools/call" :params {:name "create-graph" :arguments {:graph g :title "Mine" :ontology "ontology"}}})]
                                                                    (is (str/includes? t (str "tool failed: no graph " g)) t)
                                                                    [s t]))))))
        (testing "its maker's own second request goes through"
          (is (= [200 :told 2 true] (beside judged (fn [g] (append alice g [(x g alice)]))))))
        (testing "nobody made it: an append of no events is answered with none, and makes none"
          (let [g (uniq "nobody") [s t] (append mal g [])]
            (is (= [200 {:seq 0 :stored 0 :events [] :head 0}] [s (edn/read-string t)]))
            (is (not (graphs/exists? g))))))
     {:new-graph-access :none} {:api {:clients {"mal" "tok-m"}} :mcp {:writes true :clients {"mal2" "tok-a"}}})
    (signed-in
     #(let [at (atom nil)]
        (is (= none (beside judged (fn [g] (reset! at g) (append mal g [(x g mal)])))) "one everyone edits too: that request was not judged on it")
        (is (= 200 (first (append mal @at [(x @at mal)]))) "… the next is"))
     {:new-graph-access :editor})))

(deftest a-page-of-another-site-writes-nothing
  (let [g (uniq "csrf")
        evil {"Origin" "https://evil.example" "Sec-Fetch-Site" "cross-site" "Host" "loretile.acme.com"}
        rows (fn [headers] (first (call "POST" "/api/graph/rows" :body {:graph g} :headers headers)))
        create (fn [gid] (str "{\"graph\":\"" gid "\",\"id\":\"p1\",\"create\":{\"title\":\"x\",\"ontology\":\"ontology\"}}"))]
    (testing "sign-in off, its doors open: a script passes, another site's page does not"
      (is (= 200 (first (call "POST" "/api/patch" :body (create g)))) "no browser's headers")
      (doseq [[path b] {"/api/patch" (create (uniq "csrf")) "/api/graph/delete" {:graph g} "/api/changesets" "---\n" "/api/cards" "{}"
                        "/api/mcp" "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}" "/api/tasks" {:op "inbox"}}]
        (is (= 403 (first (call "POST" path :body b :headers evil))) path))
      (is (= 403 (first (call "POST" "/api/graph/delete" :body {:graph g} :headers {"Origin" "https://evil.example" "Host" "loretile.acme.com"})))
          "an older browser: by its Origin")
      (is (graphs/exists? g)))
    (testing "the app's own page: by Sec-Fetch-Site; on plain http, where a browser sends none, by the app's header — whatever a proxy made of Host"
      (is (= 200 (rows {"Sec-Fetch-Site" "same-origin"})))
      (doseq [host ["loretile.acme.com" "127.0.0.1:8080" "LORETILE.acme.com:80"]]
        (is (= 200 (rows {"Origin" "http://loretile.acme.com" "Host" host "X-Loretile" "1"})) host))
      (testing "… or, a page opened before the app sent one, by its Origin: the very Host it asks"
        (doseq [[origin host] {"http://loretile.acme.com" "loretile.acme.com" "http://10.0.0.5:8080" "10.0.0.5:8080" "https://loretile.acme.com" "loretile.acme.com"}]
          (is (= 200 (rows {"Origin" origin "Host" host})) origin))
        (doseq [[origin host] [["http://loretile.acme.com:8081" "loretile.acme.com"] ["http://loretile.acme.com" "loretile.acme.com:8080"]
                               ["http://loretile.acme.com.evil.example" "loretile.acme.com"] ["http://evil.example" "loretile.acme.com"]
                               ["http://acme.com" "loretile.acme.com"] ["null" "loretile.acme.com"] ["null" "null"]]]
          (is (= 403 (rows {"Origin" origin "Host" host})) origin))
        (is (= 403 (rows {"Origin" "http://evil.example"})) "no Host")
        (is (= 403 (rows {"Referer" "http://loretile.acme.com/" "Host" "loretile.acme.com"})) "a browser says Origin on every write")
        (is (= 403 (rows {"Origin" "http://loretile.acme.com" "Host" "loretile.acme.com" "Sec-Fetch-Site" "same-site"}))))
      (is (= 403 (rows (assoc evil "X-Loretile" "1"))) "the browser's own word settles it")
      (is (= 200 (rows {"Sec-Fetch-Site" "none"})) "«none»: no page asks, a desktop agent built on a browser")
      (is (= 403 (rows {"Sec-Fetch-Site" "none" "Origin" "https://evil.example"}))))
    (testing "a bearer token excuses no browser: a gateway in front may add one to every request"
      (is (= 403 (first (call "POST" "/api/graph/delete" :body {:graph g} :token "the-gateways" :headers evil))))
      (is (= 200 (first (call "POST" "/api/patch" :body (create (uniq "csrf")) :token "any"))) "a client's own passes: no browser")
      (is (graphs/exists? g)))
    (testing "asked beforehand, the server allows no page of another site any header"
      (is (= 403 (first (call "OPTIONS" "/api/graph/rows" :headers (assoc evil "Access-Control-Request-Headers" "x-loretile"))))))
    (testing "reading a page stays open"
      (is (= 200 (first (call "GET" "/api/graphs" :headers evil)))))))

(deftest a-page-served-for-another-person-is-refused
  (signed-in
   #(let [g (uniq "two") anna "anna@acme.com" boris "boris@acme.com" said [401 "another person is signed in"]
          page (fn [who] {"X-Loretile" (login->id who) "Sec-Fetch-Site" "same-origin"})
          start {:graph g :op "start" :target {:kind "graph"} :text "Anna's words"}
          told (fn [] (count (get (json/read-str (second (call "POST" "/api/graph/conversations" :login boris :body {:graph g :op "list"}))) "conversations")))]
      (graph! g (login->id anna))
      (access/grant! g (login->id boris) :editor (login->id anna))
      (testing "Anna's page, Boris signed in since: neither reads nor writes, and nothing of it is run"
        (is (= said (call "POST" "/api/graph/conversations" :login boris :body start :headers (page anna))))
        (is (= said (call "POST" "/api/graph/rows" :login boris :body {:graph g} :headers (page anna))))
        (is (= said (call "GET" "/api/graphs" :login boris :headers (page anna))))
        (is (= said (call "POST" "/auth/logout" :login boris :headers (page anna))) "nor ends his session")
        (is (zero? (told))))
      (testing "his own page, acting as one of his roles too"
        (is (= 200 (first (call "POST" "/api/graph/rows" :login boris :body {:graph g} :headers (page boris)))))
        (is (= 200 (first (call "POST" "/api/graph/rows" :login boris :roles "editor, risk" :body {:graph g}
                                :headers (assoc (page boris) "Cookie" "loretile-active-role=risk"))))))
      (testing "a request that names nobody: a page from before the name, a program"
        (is (= 200 (first (call "POST" "/api/graph/conversations" :login boris :body start :headers {"X-Loretile" "1"}))))
        (is (= 200 (first (call "POST" "/api/graph/rows" :login boris :body {:graph g}))))
        (is (= 1 (told))))
      (testing "nobody signed in is told that, not this"
        (is (re-find #"^no LORETILE_USER" (second (call "GET" "/api/graphs" :headers (page anna))))))
      (testing "a named client is no page"
        (is (= 200 (first (call "POST" "/api/patch" :token "tok-f" :headers (page anna)
                                :body (str "{\"graph\":\"" (uniq "client") "\",\"id\":\"p1\",\"create\":{\"title\":\"x\",\"ontology\":\"ontology\"}}")))))))
   {} {:api {:clients {"flow" "tok-f"}}})
  (testing "sign-in off: a page left from when it was on is asked nothing"
    (let [g (uniq "off")]
      (graph! g "a-dev")
      (is (= 200 (first (call "POST" "/api/graph/rows" :body {:graph g} :headers {"X-Loretile" "u-0123456789abcdef"})))))))

(defn- card!
  "Client `token`'s conversation on graph `g` and a task card in it for `roles`: [conversation-id card-id]."
  [token g title & [more]]
  (let [cmd (fn [b] (let [[s t] (call "POST" "/api/cards" :token token :body (json/write-str (assoc b :id (str (random-uuid)))))]
                      (is (= 200 s) t)
                      (json/read-str t :key-fn keyword)))
        c (get-in (cmd {:op "start" :graph g :title title :target {:kind "graph"}}) [:conversation :id])]
    [c (get-in (cmd {:op "post" :conversation c :card (merge {:task true :title title :outcomes ["approve"]} more)}) [:card :id])]))

(deftest an-inbox-is-cut-after-the-graphs-are-asked
  (signed-in
   #(let [berlin (uniq "berlin") munich (uniq "munich") alice "alice-b@acme.com"
          role (str "officer-" (subs (str (random-uuid)) 0 8))
          soon (+ (System/currentTimeMillis) 3600000)
          inbox (fn [] (json/read-str (second (call "POST" "/api/tasks" :login alice :roles role :body {:op "inbox"})) :key-fn keyword))]
      (doseq [g [berlin munich]]
        (is (= 200 (first (call "POST" "/api/patch" :token "tok-f" :body (str "{\"graph\":\"" g "\",\"id\":\"p1\",\"create\":{\"title\":\"Cases\",\"ontology\":\"ontology\"}}"))))))
      (access/grant! berlin (login->id alice) :viewer "client:flow")
      (card! "tok-f" berlin "hers" {:roles [role] :deadline (+ soon 1000)})
      (let [[c _] (card! "tok-f" munich "m0" {:roles [role] :deadline soon})]
        (dotimes [n cards/inbox-cap]
          (cards/api "flow" {:op "post" :id (str (random-uuid)) :conversation c :card {:task true :title (str "m" n) :outcomes ["approve"] :roles [role] :deadline soon}} false)))
      (is (= ["hers"] (map :title (:tasks (inbox)))) "the other branch's cards are not hers, however many")
      (is (nil? (:more (inbox))))
      (testing "past the most an inbox shows: said"
        (access/grant! munich (login->id alice) :viewer "client:flow")
        (is (= [cards/inbox-cap true] ((juxt (comp count :tasks) :more) (inbox))))))
   {:new-graph-access :none} {:api {:clients {"flow" "tok-f"}}}))

(deftest an-answer-names-no-graph-its-asker-may-not-view
  (signed-in
   #(let [O (uniq "l-model") D (uniq "l-secret") seen (uniq "l-seen") mine (uniq "l-mine") alice "alice-l@acme.com" stranger "stranger-l@acme.com"
          stamp (fn [login] (second (call "POST" "/api/conversations" :login login :body {:stamp true})))
          say (fn [login g] (first (call "POST" "/api/graph/conversations" :login login :body {:graph g :op "start" :target {:kind "graph"} :text "hi"})))
          cmd (fn [token b] (call "POST" "/api/cards" :token token :body (json/write-str (merge {:id (str (random-uuid))} b))))]
      (graph! O "x" [:graph-set {:ontology "ontology" :title "M"}] [:node-set "Loan" {:title "Loan"}])
      (access/created! O (who alice))
      (graph! D "x" [:graph-set {:ontology O :title "D"}]) (access/created! D (who "dora@acme.com"))
      (graph! seen "x" [:graph-set {:ontology O :title "S"}]) (access/created! seen (who alice))
      (testing "a delete refused: the graphs its owner may view, and how many more"
        (let [[s t] (call "POST" "/api/graph/delete" :login alice :body {:graph O})]
          (is (= 409 s))
          (is (str/includes? t seen))
          (is (not (str/includes? t D)) t)
          (is (str/includes? t "1 you cannot see"))))
      (testing "the conversations' stamp moves with those of one's own graphs alone"
        (let [a (stamp stranger) b (stamp "dora@acme.com")]
          (is (= 200 (say "dora@acme.com" D)))
          (is (= a (stamp stranger)))
          (is (not= b (stamp "dora@acme.com")))))
      (testing "a card or conversation of a graph a client has no role on: as one never made"
        (is (= 200 (first (call "POST" "/api/patch" :token "tok-f" :body (str "{\"graph\":\"" mine "\",\"id\":\"p1\",\"create\":{\"title\":\"Cases\",\"ontology\":\"ontology\"}}")))))
        (let [[c k] (card! "tok-f" mine "hers")
              no (fn [b] (let [[s t] (cmd "tok-o" b)] (is (= 404 s) t) (is (not (str/includes? t mine)) t) t))]
          (doseq [[known unknown id] [[{:op "get" :card k} {:op "get" :card "nope"} k]
                                      [{:op "decide" :card k :outcome "approve"} {:op "decide" :card "nope" :outcome "approve"} k]
                                      [{:op "post" :conversation c :text "x"} {:op "post" :conversation "nope" :text "x"} c]
                                      [{:op "resolve" :conversation c} {:op "resolve" :conversation "nope"} c]]]
            (is (= (str/replace (no known) id "nope") (no unknown))))
          (testing "… and a card of its own beside another graph's name opens none"
            (let [own (uniq "l-own")]
              (is (= 200 (first (call "POST" "/api/patch" :token "tok-o" :body (str "{\"graph\":\"" own "\",\"id\":\"p1\",\"create\":{\"title\":\"Own\",\"ontology\":\"ontology\"}}")))))
              (let [[c2 k2] (card! "tok-o" own "own")]
                (is (= 404 (first (cmd "tok-o" {:op "start" :graph mine :title "in" :target {:kind "graph"} :card k2}))))
                (is (= 404 (first (cmd "tok-o" {:op "start" :graph mine :title "in" :target {:kind "graph"} :conversation c2}))))
                (is (= 404 (first (cmd "tok-o" {:op "post" :conversation c :text "in" :card k2})))))))))
      (testing "a saved view of a hidden graph, by its id over MCP"
        (let [[_ v] (scenes/save! D {:title "v" :recipe [{:step "query" :text "MATCH (n) RETURN n"}]})
              [err t] (tool "tok-m" "open-view" {:id (:id v)})]
          (is err)
          (is (= (str "No view " (:id v) ".") t)))))
   {:new-graph-access :none} {:api {:clients {"flow" "tok-f" "other" "tok-o"}} :mcp {:clients {"mal2" "tok-m"}}}))
