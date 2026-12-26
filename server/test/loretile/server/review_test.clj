(ns loretile.server.review-test
  "The doors hold what the access rules say (a security review, 2026-12-22):
   a version is judged on the graph it is OF; a search of every graph, its
   counts and the tasks' stamp name only graphs the person may view; a card
   is acted on in ITS graph, decided or withdrawn at the cards door only by
   the client that posted it (an editor); an include reads the version it
   includes; a person's write comes from this site in every sign-in mode; a
   required check is its client's; an event's actor is never the body's; the
   pin is the server's; a new graph is stored with its owner; config errors
   keep secrets; tickets from the future, bad vault references and an
   oversized model call are refused; a deleted graph takes its commands."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.access :as access]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.conversation-store :as cstore]
            [loretile.server.conversations :as conversations]
            [loretile.server.graphs :as graphs]
            [loretile.server.includes :as includes]
            [loretile.server.main :as main]
            [loretile.server.people :as people]
            [loretile.server.ticket :as ticket]
            [loretile.server.versions :as versions])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-review" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def ^:dynamic *cfg* nil)

(defn- signed-in
  "Run `f` with the header sign-in on, no access for everyone on a new graph,
   the clients flow, other and ro, plus `more` config."
  [f & [more]]
  (let [cfg (merge-with merge (assoc-in @config/current [:auth :trust-headers] true)
                        {:auth {:new-graph-access :none}
                         :api {:clients {"flow" "tok-f" "other" "tok-o" "ro" "tok-r"}}}
                        more)]
    (binding [*cfg* cfg]
      (with-redefs [config/get-in-config (fn [path] (get-in *cfg* path))]
        (f)))))

(defn- login->id [login] (:id (#'main/person (proxy [HttpExchange] [] (getRequestHeaders [] (doto (Headers.) (.add "LORETILE_USER" login)))))))
(defn- who [login] {:id (login->id login) :name login :roles []})

(defn- call
  "A request through the server's routes: [status body-text]. `headers`: more
   request headers (Origin, Sec-Fetch-Site …)."
  [method path & {:keys [login token body headers]}]
  (let [h (doto (Headers.) (.add "Content-Type" (if (string? body) "application/json" "application/edn")))
        out (ByteArrayOutputStream.) status (atom nil) rh (Headers.)]
    (when login (.add h "LORETILE_USER" login))
    (when token (.add h "Authorization" (str "Bearer " token)))
    (doseq [[k v] headers] (.add h k v))
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] method)
                     (getRequestURI [] (URI. path))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (if (bytes? body) body (.getBytes (if (string? body) body (pr-str (or body {}))) "UTF-8"))))
                     (getResponseHeaders [] rh)
                     (sendResponseHeaders [s _] (reset! status s))
                     (getResponseBody [] out)
                     (close [])))
    [@status (.toString out "UTF-8")]))

(defn- st [[s]] s)

(defn- graph! [gid actor & ops]
  (let [r (graphs/append! gid [{:ev/id (str (random-uuid)) :ev/ns gid :ev/actor actor :ev/ts 1 :ev/type :change
                                :ops (vec (or (seq ops) [[:graph-set {:title gid}]]))}] nil)]
    (is (nil? (:error r)) (pr-str r))
    r))

(defn- uniq [s] (str "urn:test:review:" s "-" (subs (str (random-uuid)) 0 8)))

(defn- owned [gid login] (access/created! gid (who login)))

;; --- C1 --------------------------------------------------------------------------------

(deftest a-version-is-judged-on-its-own-graph
  (signed-in
   #(let [X (uniq "private-onto") Y (uniq "mine")]
      (graph! X "a-1" [:graph-set {:ontology "ontology" :title "Secret"}] [:node-set "Thing" {:title "Thing"}])
      (is (= 200 (first (versions/publish! X {:version "1.0.0" :who "q"}))))
      (owned X "q@acme.com")
      (graph! Y "a-1")
      (owned Y "p@acme.com")
      (is (= 400 (st (call "POST" "/api/graph/version" :login "p@acme.com" :body {:graph Y :urn (str X ":1.0.0")})))
          "a :graph of theirs beside another graph's :urn: refused")
      (is (= 404 (st (call "POST" "/api/graph/version" :login "p@acme.com" :body {:urn (str X ":1.0.0")})))
          "the version's own graph is judged: none for them")
      (is (= 200 (st (call "POST" "/api/graph/version" :login "q@acme.com" :body {:urn (str X ":1.0.0")})))))))

;; --- C2 + L5 -----------------------------------------------------------------------------

(deftest a-search-of-every-graph-names-only-what-they-may-view
  (signed-in
   #(let [G1 (uniq "open") G2 (uniq "closed") word (str "zebrafinch" (rand-int 100000))
          q {:id (login->id "q@acme.com") :name "q"}]
      (graph! G1 "a-1") (graph! G2 "a-1")
      (owned G1 "p@acme.com") (owned G2 "q@acme.com")
      (is (= 200 (first (conversations/api G2 {:op "start" :target {:kind "graph"} :text (str word " in the closed graph") :author q}))))
      (testing "a graph's search with scope all"
        (let [[s txt] (call "POST" "/api/graph/conversations" :login "p@acme.com" :body {:graph G1 :op "search" :query word :scope "all"})
              b (json/read-str txt :key-fn keyword)]
          (is (= 200 s) txt)
          (is (empty? (:conversations b)) txt)
          (is (= 0 (get-in b [:counts :open])) "the counts too")))
      (testing "the person's list across graphs: the counts"
        (let [b (json/read-str (second (call "POST" "/api/conversations" :login "p@acme.com" :body {:q word})) :key-fn keyword)]
          (is (empty? (:conversations b)))
          (is (= 0 (get-in b [:counts :open])))))
      (testing "the owner finds it"
        (is (= 1 (count (:conversations (json/read-str (second (call "POST" "/api/graph/conversations" :login "q@acme.com" :body {:graph G2 :op "search" :query word})) :key-fn keyword))))))
      (testing "L5: a card on a graph they may not view moves no stamp of theirs"
        (let [stamp (fn [] (:stamp (json/read-str (second (call "POST" "/api/tasks" :login "p@acme.com" :body {:op "stamp"})) :key-fn keyword)))
              before (stamp)
              [_ {c :conversation}] (cards/api "flow" {:op "start" :id (str (random-uuid)) :graph G2 :target {:kind "graph"} :title "Case"} true)]
          (cards/api "flow" {:op "post" :id (str (random-uuid)) :conversation (:id c) :card {:task true :title "Approve" :outcomes ["ok"]}} true)
          (is (= before (stamp))))))))

;; --- H1 + H2 + L3 + L10 ---------------------------------------------------------------------

(defn- door [token b] (let [[s txt] (call "POST" "/api/cards" :token token :body (json/write-str b))] [s (json/read-str txt :key-fn keyword)]))

(defn- card-on [token gid]
  (let [[s b] (door token {:op "start" :id (str (random-uuid)) :graph gid :target {:kind "graph"} :title "Case"})
        id (str (random-uuid))]
    (is (= 200 s) (pr-str b))
    (is (= 200 (first (door token {:op "post" :id id :conversation (get-in b [:conversation :id]) :card {:task true :title "Approve" :outcomes ["ok"]}}))))
    id))

(deftest a-card-is-acted-on-in-its-graph-by-its-client
  (signed-in
   #(let [G (uniq "cases") G3 (uniq "theirs") pid (login->id "olga@acme.com")]
      (graph! G "a-1") (graph! G3 "a-1")
      (owned G "boss@acme.com") (owned G3 "boss@acme.com")
      (doseq [c ["flow" "other" "ro"]] (access/grant! G (str "client:" c) :editor (login->id "boss@acme.com")))
      (access/grant! G3 "client:other" :editor (login->id "boss@acme.com"))
      (access/grant! G pid :viewer (login->id "boss@acme.com"))
      (people/signed-in! {:id pid :name "Olga" :roles []})
      (testing "H1: a card of another graph, named with one's own graph: no card"
        (let [c3 (card-on "tok-o" G3)]
          (is (= 404 (first (door "tok-f" {:op "get" :id "g1" :card c3 :graph G}))))
          (is (= 404 (first (door "tok-f" {:op "get" :id "g2" :card c3}))) "flow has no role on the card's graph")
          (is (= 200 (first (door "tok-o" {:op "get" :id "g3" :card c3}))))
          (is (= 404 (first (door "tok-o" {:op "get" :id "g4" :card c3 :graph G}))) "a :graph that disagrees finds no card")))
      (testing "H2: decided and withdrawn at the door only by the client that posted it"
        (let [c (card-on "tok-o" G)]
          (is (= 403 (first (door "tok-f" {:op "withdraw" :id "w1" :card c :reason "mine now"}))))
          (is (= 403 (first (door "tok-f" {:op "decide" :id "d1" :card c :on-behalf-of pid :outcome "ok"}))))
          (is (= 200 (first (door "tok-o" {:op "decide" :id "d2" :card c :on-behalf-of pid :outcome "ok"}))))))
      (testing "H2: deciding through the door needs editor"
        (let [c (card-on "tok-r" G)]
          (access/grant! G "client:ro" :viewer (login->id "boss@acme.com"))
          (is (= 403 (first (door "tok-r" {:op "decide" :id "d3" :card c :on-behalf-of pid :outcome "ok"}))))
          (is (= 200 (first (door "tok-r" {:op "get" :id "g5" :card c}))) "reading it a viewer may")))
      (testing "L3: a values-ref is a vault reference"
        (let [c (card-on "tok-f" G)]
          (is (= 400 (first (door "tok-f" {:op "decide" :id "d4" :card c :on-behalf-of pid :outcome "ok" :values-ref "../../etc"}))))
          (is (= 200 (first (door "tok-f" {:op "decide" :id "d5" :card c :on-behalf-of pid :outcome "ok"
                                           :values-ref (str "v-" (random-uuid))}))))))
      (testing "L10: a deleted graph takes the clients' commands on it"
        (is (pos? (ffirst (cstore/rows "SELECT count(*) FROM commands WHERE graph=?" G))))
        (is (= 200 (st (call "POST" "/api/graph/delete" :login "boss@acme.com" :body {:graph G}))))
        (is (zero? (ffirst (cstore/rows "SELECT count(*) FROM commands WHERE graph=?" G))))))))

;; --- H4 + M10 -----------------------------------------------------------------------------

(deftest an-include-reads-the-version-it-includes
  (let [K (uniq "core") A (uniq "lending") DA (uniq "loans")]
    (graph! K "a-1" [:graph-set {:ontology "ontology" :title "Core"}] [:node-set "Thing" {:title "Thing"}])
    (is (= 200 (first (versions/publish! K {:version "1.0.0" :who "q"}))))
    (graph! A "a-1" [:graph-set {:ontology "ontology" :title "Lending"}] [:node-set "Loan" {:title "Loan"}])
    (graph! DA "a-1" [:graph-set {:ontology A :title "Loans"}])
    (signed-in
     #(do (owned K "q@acme.com") (owned A "p@acme.com") (owned DA "q@acme.com")
          (is (= 404 (st (call "POST" "/api/graph/include" :login "p@acme.com"
                               :body {:graph A :includes [{:urn (str K ":1.0.0")}] :preview true})))
              "no role on the included version's graph: no version")))
    (testing "M10: the data graphs synced are only those the caller views"
      (let [[s b] (includes/include! A {:includes [{:urn (str K ":1.0.0")}] :actor "a-1" :visible? #(not= DA %)})]
        (is (= 200 s) (pr-str b))
        (is (= [DA] (graphs/data-graphs-of A)) "there is one")
        (is (= [] (:synced b)))))))

;; --- H5 ------------------------------------------------------------------------------------

(deftest a-persons-write-comes-from-this-site
  (signed-in
   #(let [G (uniq "csrf")]
      (graph! G "a-1")
      (owned G "p@acme.com")
      (let [post (fn [headers] (st (call "POST" "/api/graph/rows" :login "p@acme.com" :headers headers :body {:graph G})))]
        (is (= 403 (post {"Origin" "https://evil.example"})) "another site's Origin, header sign-in")
        (is (= 403 (post {"Sec-Fetch-Site" "cross-site"})))
        (is (= 403 (post {"Referer" "https://evil.example/page"})))
        (is (= 200 (post {"Sec-Fetch-Site" "same-origin"})))
        (is (= 200 (post {"Origin" "http://loretile.local:8080" "X-Loretile" "1"})) "the app's own header, on plain http")
        (is (= 200 (post {})) "no browser at all: no ambient credential to abuse")
        (is (= 200 (st (call "GET" "/api/graphs" :login "p@acme.com" :headers {"Origin" "https://evil.example"}))) "a GET is no write")))))

;; --- M3 -------------------------------------------------------------------------------------

(deftest a-required-check-is-its-clients
  (let [O (uniq "onto") D (uniq "defs")]
    (graph! O "a-1" [:graph-set {:ontology "ontology" :title "M"}] [:node-set "Loan" {:title "Loan"}])
    (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
    (graph! D "a-1" [:graph-set {:ontology O :title "D"}] [:node-set "l1" {:kind :Loan :title "Loan 1"}])
    (is (= 200 (first (versions/publish! D {:who "a"}))))
    (testing "the config takes a map {check client}, and still a list"
      (is (= {"flow-tests" "flow"} (get-in (config/build {:releases {:required-checks {"flow-tests" "flow"}}} {}) [:releases :required-checks])))
      (is (= {"flow-tests" "flow"} (get-in (config/build {} {"RELEASES_REQUIRED_CHECKS" "{\"flow-tests\" \"flow\"}"}) [:releases :required-checks])))
      (is (= ["flow-tests"] (get-in (config/build {:releases {:required-checks ["flow-tests"]}} {}) [:releases :required-checks]))))
    (signed-in
     #(do (owned D "p@acme.com")
          (doseq [c ["flow" "other"]] (access/grant! D (str "client:" c) :viewer (login->id "p@acme.com")))
          (let [check (fn [tok] (st (call "POST" "/api/graph/release-check" :token tok
                                          :body (json/write-str {:graph D :version "r1" :check "flow-tests" :status "passed"}))))]
            (is (= 403 (check "tok-o")) "another client's post of a bound check: refused")
            (is (= 200 (check "tok-f")))
            (is (= 200 (st (call "POST" "/api/graph/release-check" :token "tok-o"
                                 :body (json/write-str {:graph D :version "r1" :check "lint" :status "passed"}))))
                "a check no one is bound to: any named client")
            (is (= ["flow-tests"] (versions/required-checks)))))
     {:releases {:required-checks {"flow-tests" "flow"}}})))

;; --- M6 + M7 + M8 ---------------------------------------------------------------------------

(deftest the-actor-is-who-signed-in-and-the-pin-the-servers
  (let [O (uniq "onto") D (uniq "defs") C (uniq "cases")]
    (graph! O "a-1" [:graph-set {:ontology "ontology" :title "M"}] [:node-set "Loan" {:title "Loan"}])
    (is (= 200 (first (versions/publish! O {:version "1.0.0" :who "a"}))))
    (graph! D "a-1" [:graph-set {:ontology O :title "D"}] [:node-set "l1" {:kind :Loan :title "Loan 1"}])
    (is (= 200 (first (versions/publish! D {:who "a"}))))
    (versions/approved! D "r1" "checker")
    (signed-in
     #(do (owned D "p@acme.com")
          (access/grant! D "client:flow" :viewer (login->id "p@acme.com"))
          (testing "M6: a client's create-pinned is the client's, whatever the body says"
            (let [[s txt] (call "POST" "/api/graph/create-pinned" :token "tok-f"
                                :body (json/write-str {:graph C :title "Cases" :author {:id "u-0000000000000bad"} :actor "evil"
                                                       :from-release {:graph D :version "r1"}}))]
              (is (= 200 s) txt)
              (is (= #{"flow"} (set (map :ev/actor (:events (graphs/events-after C 0 nil))))))))
          (testing "M6: a person's copy is the person's"
            (let [to (uniq "copy")]
              (is (= 200 (st (call "POST" "/api/graph/copy" :login "p@acme.com" :body {:graph D :to to :title "Mine" :actor "u-0000000000000bad"}))))
              (is (= (login->id "p@acme.com") (:ev/actor (last (:events (graphs/events-after to 0 nil))))))))
          (testing "M8: a new graph is stored with its owner, or not at all"
            (let [g (uniq "atomic") me (login->id "maker@acme.com")
                  ev {:ev/id (str (random-uuid)) :ev/ns g :ev/actor me :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "New"}]]}]
              (with-redefs [access/owned! (fn [& _] (throw (ex-info "the grants table is gone" {})))]
                (is (thrown? Exception (call "POST" "/api/graph/append" :login "maker@acme.com" :body {:graph g :events [ev]}))))
              (is (not (graphs/exists? g)) "the grant failed: no graph without an owner")
              (is (= 200 (st (call "POST" "/api/graph/append" :login "maker@acme.com" :body {:graph g :events [ev]}))))
              (is (= :owner (access/role g {:id me})))))))
    (testing "M7: only create-pinned and import set or unset the pin, and only to a published version of its hash"
      (let [set-pin (fn [pin] (graphs/append! D [{:ev/id (str (random-uuid)) :ev/ns D :ev/actor "a-1" :ev/ts 1 :ev/type :change
                                                  :ops [[:graph-set {:pinned-ontology pin}]]}] nil))
            good {:urn (str O ":1.0.0") :hash (:hash (versions/version {:urn (str O ":1.0.0")}))}]
        (is (= :pinned-ontology-read-only (get-in (set-pin good) [:error :error])))
        (is (= :pinned-ontology-read-only (get-in (set-pin nil) [:error :error])) "nor unset")
        (is (= :pinned-ontology-unknown (get-in (binding [graphs/*carrying* true] (set-pin (assoc good :hash (apply str (repeat 64 "0")))))
                                                [:error :error])))))))

;; --- M12, L1, L8 ------------------------------------------------------------------------------

(deftest config-errors-keep-secrets
  (let [msg (fn [f] (try (f) nil (catch Exception e (ex-message e))))]
    (is (not (str/includes? (str (msg #(config/build {:api {:clients {"a-x" "s3cret-token-value"}}} {}))) "s3cret")))
    (is (not (str/includes? (str (msg #(config/build {:llm {:token 12345678}} {}))) "12345678")))
    (is (str/includes? (str (msg #(config/build {:llm {:token 12345678}} {}))) "[:llm :token]") "the path is named")
    (is (not (str/includes? (str (msg #(config/build {} {"API_CLIENTS" "{\"u-bad\" \"s3cret-token-value\"}"}))) "s3cret")))
    (is (str/includes? (str (msg #(config/build {:server {:port "x"}} {}))) "\"x\"") "a value that is no secret is shown")))

(deftest a-ticket-from-the-future-is-refused
  (let [k (apply str (repeat 40 "k")) now (System/currentTimeMillis)
        t (ticket/sign k {:sub "u-1" :aud "flow" :now (+ now (* 10 60 1000))})]
    (is (= "issued in the future" (:error (ticket/verify k t {:aud "flow" :now now}))))
    (is (= "u-1" (:sub (ticket/verify k (ticket/sign k {:sub "u-1" :aud "flow" :now (+ now 30000)}) {:aud "flow" :now now}))) "half a minute of drift passes")))

(deftest a-model-call-is-cut-at-the-size-cap
  (with-redefs [config/get-in-config (let [cfg (-> @config/current (assoc-in [:llm :url] "http://127.0.0.1:9/never") (assoc-in [:server :max-request-mb] 1))]
                                       (fn [path] (get-in cfg path)))]
    (is (= 413 (st (call "POST" "/api/llm" :body (byte-array (inc (* 1024 1024)) (byte 32))))))))

;; --- names with a slash ------------------------------------------------------------------

(deftest a-name-with-a-slash-is-answered-and-kept-whole
  (signed-in
   #(let [G (uniq "units") props {"km/h" "50" "a/b/c" "1" "/x" "2"}
          talk (fn [b] (json/read-str (second (call "POST" "/api/graph/conversations" :login "p@acme.com" :body (json/write-str (assoc b :graph G))))))]
      (graph! G "a-1") (owned G "p@acme.com")
      (let [id (get (talk {:op "start" :target {:kind "graph"} :text "?" :ai true
                           :cards [{:id "k1" :kind "node" :node "n1" :title "N" :properties props}]}) "id")]
        ;; a watch's report into it, its nodes named by id; then a message: what is stored is read and written again
        (conversations/notify! G {:id id :text "+1" :data {:named props} :mentions []})
        (talk {:op "post" :id id :text "!"})
        (is (= [props props]
               (let [[a b] (get-in (json/read-str (second (call "POST" "/api/conversations" :login "p@acme.com" :body {}))) ["conversations" 0 "messages"])]
                 [(get-in a ["cards" 0 "properties"]) (get-in b ["watch" "named"])]))
            "a card's properties and a watch's names, stored again and answered: as they were given")))))
