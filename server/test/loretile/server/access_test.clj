(ns loretile.server.access-test
  "Per-graph roles (loretile.server.access, wiki/Sign-In.md § 4, slice 3):
   the one check, the op table, the doors, grants and their log, the turn-on."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.access :as access]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.people :as people]
            [loretile.server.projection :as proj]
            [loretile.server.versions :as versions])
  (:import (com.sun.net.httpserver Headers HttpExchange)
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
  [method path & {:keys [login roles body token]}]
  (let [h (doto (Headers.) (.add "Content-Type" (if (string? body) "application/json" "application/edn")))
        out (ByteArrayOutputStream.)
        status (atom nil)
        rh (Headers.)]
    (when login (.add h "LORETILE_USER" login))
    (when roles (.add h "LORETILE_ROLES" roles))
    (when token (.add h "Authorization" (str "Bearer " token)))
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] method)
                     (getRequestURI [] (URI. path))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (.getBytes (if (string? body) body (pr-str (or body {}))) "UTF-8")))
                     (getResponseHeaders [] rh)
                     (sendResponseHeaders [s _] (reset! status s))
                     (getResponseBody [] out)
                     (close [])))
    [@status (.toString out "UTF-8")]))

(defn- graph! [gid actor & ops]
  (is (nil? (:error (graphs/append! gid [{:ev/id (str (random-uuid)) :ev/ns gid :ev/actor actor :ev/ts 1 :ev/type :change
                                          :ops (vec (or (seq ops) [[:graph-set {:title gid}]]))}] nil)))))

(defn- uniq [s] (str "urn:test:access:" s "-" (subs (str (random-uuid)) 0 8)))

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

(deftest models-by-use-demos-and-packs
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
      (is (= :viewer (access/role o p)) "viewer of a graph on it: viewer of its ontology")
      (is (= 403 (first (access/refusal o p "append" {}))) "… and no more")
      (testing "demos and packs: everyone reads them"
        (binding [graphs/*seeding* true] (graph! "urn:loretile:demo:access-test" "x"))
        (binding [graphs/*seeding* true] (graph! "urn:loretile:pack:access-test" "x"))
        (reset! @#'access/cache {})   ; a graph made without a grant moves no cache: the 10 s do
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
        (testing "the ontology's version, by its versioned URN: viewed through the graph on it"
          (is (= 200 (first (call "POST" "/api/graph/version" :token "tok-f" :body (str "{\"urn\":\"" O ":1.0.0\"}"))))))
        (testing "create-pinned from the release: the client owns the new graph, its change is the client's"
          (let [[s txt] (call "POST" "/api/graph/create-pinned" :token "tok-f"
                              :body (body C (str ",\"title\":\"Cases\",\"from-release\":{\"graph\":\"" D "\",\"version\":\"r1\"}")))]
            (is (= 200 s) txt)
            (is (= :owner (access/role C {:client "flow"})))
            (is (= #{"flow"} (set (map :ev/actor (:events (graphs/events-after C 0 nil))))))))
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
         (reset! @#'access/cache {})
         (is (= 200 (first (conv "reader@acme.com" nil {:graph demo :op "start" :target {:kind "graph"} :text "A question"}))))
         (let [me (login->id "reader@acme.com")
               [s _] (call "POST" "/api/graph/append" :login "reader@acme.com"
                           :body {:graph demo :events [{:ev/id (str (random-uuid)) :ev/ns demo :ev/actor me :ev/ts 1 :ev/type :change
                                                        :ops [[:graph-set {:title "Mine"}]]}]})]
           (is (not= 200 s) "the graph stays read-only")))))))
