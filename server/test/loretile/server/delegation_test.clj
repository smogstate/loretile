(ns loretile.server.delegation-test
  "E9 and E10 (wiki/Sign-In.md § 3b): roles from the IdP's directory —
   Cognito signed with SigV4 (AWS's published vector), paged; SCIM — cached,
   a failure falling back to the groups of the last sign-in, a person the
   directory does not know holding none; absence and delegation — set,
   replace, clear, the audit, the delegate's inbox, stamp and claim within the
   period only, exclusions, `for`; a person's channels."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.aws :as aws]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.directory :as directory]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.people :as people]
            [loretile.server.test-model :as tm])
  (:import (com.sun.net.httpserver Headers HttpExchange HttpHandler HttpServer)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net InetSocketAddress URI)
           (java.nio.charset StandardCharsets)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-delegation" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- uid [] (str "u-" (subs (str/replace (str (random-uuid)) "-" "") 0 16)))
(defn- someone! [id nm roles & [email sub]]
  (people/signed-in! (with-meta {:id id :name nm :roles roles} {:issuer "https://idp.test" :sub (or sub (str "sub-" id)) :email email}))
  id)

(defmacro ^:private with-config [m & body]
  `(let [f# config/get-in-config m# ~m]
     (with-redefs [config/get-in-config (fn [p#] (if (contains? m# (first p#)) (get-in m# p#) (f# p#)))]
       ~@body)))

;; --- a fake directory, served in the test ---------------------------------------------------

(defn- serve!
  "A local HTTP server answering every request with `(f method path query headers body)` → [status body];
   each request kept in `seen`."
  [seen f]
  (let [s (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)]
    (.createContext s "/" (reify HttpHandler
                            (handle [_ ex]
                              (let [^HttpExchange ex ex
                                    body (String. (.readAllBytes (.getRequestBody ex)) StandardCharsets/UTF_8)
                                    hs (into {} (map (fn [[k v]] [(str/lower-case k) (first v)])) (.getRequestHeaders ex))
                                    req {:method (.getRequestMethod ex) :path (.getRawPath (.getRequestURI ex))
                                         :query (.getRawQuery (.getRequestURI ex)) :headers hs :body body}
                                    _ (swap! seen conj req)
                                    [st out] (f req)
                                    b (.getBytes (str out) StandardCharsets/UTF_8)]
                                (.sendResponseHeaders ex st (alength b))
                                (with-open [o (.getResponseBody ex)] (.write o b))))))
    (.start s)
    s))

(defn- url-of [^HttpServer s] (str "http://127.0.0.1:" (.getPort (.getAddress s)) "/"))

(deftest sigv4-matches-awss-published-example
  (testing "the derived signing key (AWS docs: «Examples of how to derive a signing key»)"
    (is (= "f4780e2d9f65fa895f9c67b32ce1baf0b0d8a43505a000a1a9e090d414db404d"
           (apply str (map #(format "%02x" %) (aws/signing-key "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY" "20120215" "us-east-1" "iam"))))))
  (testing "the test suite's get-vanilla"
    (is (= (str "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date, "
                "Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31")
           (aws/authorization {:method "GET" :path "/" :query "" :headers {"Host" "example.amazonaws.com" "X-Amz-Date" "20150830T123600Z"}
                                     :payload "" :region "us-east-1" :service "service" :amz-date "20150830T123600Z"
                                     :access-key "AKIDEXAMPLE" :secret-key "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY"})))))

(deftest roles-from-cognito-paged-and-signed
  (let [seen (atom [])
        sub-known (str "sub-" (random-uuid))
        s (serve! seen (fn [{:keys [body]}]
                         (let [m (json/read-str body)]
                           (cond (not= sub-known (get m "Username")) [400 (json/write-str {"__type" "UserNotFoundException" "message" "User does not exist."})]
                                 (nil? (get m "NextToken")) [200 (json/write-str {"Groups" [{"GroupName" "credit-officer"}] "NextToken" "p2"})]
                                 :else [200 (json/write-str {"Groups" [{"GroupName" "clerk"}]})]))))
        cfg {:source "cognito" :region "eu-central-1" :user-pool-id "eu-central-1_Test" :endpoint (url-of s) :username "sub" :cache-s 300}
        anna (someone! (uid) "Анна" ["from-sign-in"] nil sub-known)
        boris (someone! (uid) "Борис" ["from-sign-in"])]
    (try
      (binding [directory/*env* {"AWS_ACCESS_KEY_ID" "AKIDTEST" "AWS_SECRET_ACCESS_KEY" "secret" "AWS_SESSION_TOKEN" "sess"}]
        (with-config {:auth {:directory cfg}}
          (is (= ["credit-officer" "clerk"] (people/roles-of anna)) "both pages")
          (let [[r1 r2] @seen h (:headers r1)]
            (is (= 2 (count @seen)))
            (is (= "AWSCognitoIdentityProviderService.AdminListGroupsForUser" (get h "x-amz-target")))
            (is (= "application/x-amz-json-1.1" (get h "content-type")))
            (is (= "sess" (get h "x-amz-security-token")))
            (is (re-matches #"AWS4-HMAC-SHA256 Credential=AKIDTEST/\d{8}/eu-central-1/cognito-idp/aws4_request, SignedHeaders=content-type;host;x-amz-date;x-amz-security-token;x-amz-target, Signature=[0-9a-f]{64}"
                            (str (get h "authorization"))) (get h "authorization"))
            (is (= "p2" (get (json/read-str (:body r2)) "NextToken")) "the second page asked by its token")
            (is (= "eu-central-1_Test" (get (json/read-str (:body r1)) "UserPoolId"))))
          (testing "cached: not asked again"
            (people/roles-of anna)
            (is (= 2 (count @seen))))
          (testing "a person the pool does not know: no roles at all"
            (is (= [] (people/roles-of boris))))))
      (testing "no keys in the environment: a failure — the groups of the last sign-in"
        (binding [directory/*env* {}]
          (with-config {:auth {:directory cfg}}
            (let [c (uid)]
              (someone! c "Вера" ["from-sign-in"])
              (is (= ["from-sign-in"] (people/roles-of c)))))))
      (finally (.stop s 0)))))

(deftest roles-from-scim-cached-and-falling-back
  (let [seen (atom [])
        status (atom 200)
        s (serve! seen (fn [{:keys [query headers]}]
                         (cond (not= "Bearer scim-tok" (get headers "authorization")) [401 "{}"]
                               (not= 200 @status) [@status "down"]
                               (str/includes? (java.net.URLDecoder/decode (str query) "UTF-8") "\"olga@acme.test\"")
                               [200 (json/write-str {"totalResults" 1 "Resources" [{"groups" [{"display" "credit-officer" "value" "g1"} {"display" "staff"}]}]})]
                               :else [200 (json/write-str {"totalResults" 0 "Resources" []})])))
        cfg {:source "scim" :url (str (url-of s) "scim/v2") :token-ref "env:SCIM_TOKEN" :match "emails.value" :by "email" :cache-s 300}
        olga (someone! (uid) "Ольга" ["old-group"] "olga@acme.test")
        nobody (someone! (uid) "Никто" ["old-group"] "nobody@acme.test")]
    (try
      (binding [directory/*env* {"SCIM_TOKEN" "scim-tok"}]
        (with-config {:auth {:directory cfg}}
          (is (= ["credit-officer" "staff"] (people/roles-of olga)))
          (let [{:keys [path query]} (first @seen)
                q (java.net.URLDecoder/decode query "UTF-8")]
            (is (= "/scim/v2/Users" path))
            (is (= "filter=emails.value eq \"olga@acme.test\"&attributes=groups,active" q)))
          (is (= [] (people/roles-of nobody)) "not in the directory: no roles")
          (testing "cached per person"
            (people/roles-of olga)
            (is (= 2 (count @seen))))))
      (testing "the directory failing (5xx) after the cache: the groups as of the last sign-in"
        (reset! status 503)
        (binding [directory/*env* {"SCIM_TOKEN" "scim-tok"}]
          (with-config {:auth {:directory (assoc cfg :cache-s 0)}}
            (is (= ["old-group"] (people/roles-of olga))))))
      (testing "unreachable"
        (with-config {:auth {:directory {:source "scim" :url "http://127.0.0.1:1/scim" :token-ref "file:/nonexistent" :cache-s 0}}}
          (is (= ["old-group"] (people/roles-of olga)) "no token, nothing asked: the last sign-in's"))
        (binding [directory/*env* {"T" "x"}]
          (with-config {:auth {:directory {:source "scim" :url "http://127.0.0.1:1/scim" :token-ref "env:T" :cache-s 0}}}
            (is (= ["old-group"] (people/roles-of olga))))))
      ;; every person asked about waited ten seconds, one after another (2026-12-26)
      (testing "one that does not answer is asked about nobody else for half a minute; then again, and what it was not asked is not kept"
        (reset! status 200)
        (binding [directory/*env* {"SCIM_TOKEN" "scim-tok"}]
          (let [hang (java.net.ServerSocket. 0) asked (atom 0) silent @#'directory/silent real @#'directory/send!
                cfg (assoc cfg :url (str "http://127.0.0.1:" (.getLocalPort hang) "/") :cache-s 0)]
            (.close hang)
            (with-redefs [directory/send! (fn [req] (swap! asked inc) (real req))]
              (with-config {:auth {:directory cfg}}
                (is (= ["old-group"] (people/roles-of olga)))
                (dotimes [_ 3] (is (= ["old-group"] (people/roles-of nobody))))
                (is (= 1 @asked))
                (swap! silent assoc 1 0)
                (people/roles-of nobody)
                (is (= 2 @asked)))
              (testing "another address is asked at once"
                (with-config {:auth {:directory (assoc cfg :url (str (url-of s) "scim/v2") :cache-s 300)}}
                  (swap! @#'people/looked-up dissoc olga)
                  (is (= ["credit-officer" "staff"] (people/roles-of olga)))))))))
      (testing "the settings: env names, closed values"
        (is (= "scim" (get-in (config/build {} {"AUTH_DIRECTORY_SOURCE" "scim" "AUTH_DIRECTORY_CACHE_S" "60"}) [:auth :directory :source])))
        (is (= 60 (get-in (config/build {} {"AUTH_DIRECTORY_CACHE_S" "60"}) [:auth :directory :cache-s])))
        (is (thrown? Exception (config/build {:auth {:directory {:source "ldap"}}} {})))
        (is (= "https://f/u" (get-in (config/build {:clients {"flow" {:upload-url "https://f/u"}}} {}) [:clients "flow" :upload-url]))))
      (finally (.stop s 0)))))

;; --- C5: every request reads the roles held NOW, from the directory ---------------------------

(defn- call
  "GET `path` through the server's routes as header-mode `login` with `roles` → [status body-text]."
  [path login roles]
  (let [h (doto (Headers.) (.add "LORETILE_USER" login) (.add "LORETILE_ROLES" roles))
        out (ByteArrayOutputStream.) status (atom nil)]
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] "GET") (getRequestURI [] (URI. path)) (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (byte-array 0))) (getResponseHeaders [] (Headers.))
                     (sendResponseHeaders [s _] (reset! status s)) (getResponseBody [] out) (close [])))
    [@status (.toString out "UTF-8")]))

(deftest roles-in-force-are-the-directorys-and-a-leaver-is-signed-out
  (let [seen (atom [])
        in-dir (atom {"olga@acme.test" {"groups" [{"display" "staff"}]} "ivan@acme.test" {"groups" [{"display" "admin"}] "active" false}})
        s (serve! seen (fn [{:keys [query]}]
                         (let [q (java.net.URLDecoder/decode (str query) "UTF-8")
                               hit (some (fn [[mail u]] (when (str/includes? q (str "\"" mail "\"")) u)) @in-dir)]
                           [200 (json/write-str {"Resources" (if hit [hit] [])})])))
        cfg {:source "scim" :url (str (url-of s) "scim/v2") :token-ref "env:SCIM_TOKEN" :match "emails.value" :by "email" :cache-s 300}
        hidden (str "urn:test:delegation:hidden-" (subs (str (random-uuid)) 0 8))]
    (graphs/append! hidden [{:ev/id (str (random-uuid)) :ev/ns hidden :ev/actor "a-anna" :ev/ts 1 :ev/type :change :ops [[:graph-set {:title "Hidden"}]]}] 0)
    (try
      (binding [directory/*env* {"SCIM_TOKEN" "scim-tok"}]
        (with-config {:auth {:trust-headers true :directory cfg}}
          (testing "the header says admin, the directory says staff: staff — no graph only an admin sees"
            (let [[st body] (call "/api/graphs" "olga@acme.test" "admin")]
              (is (= 200 st))
              (is (not (str/includes? body hidden)))))
          (testing "disabled in the directory: refused, and every session of theirs ended"
            (let [ivan (:id (main/person (proxy [HttpExchange] [] (getRequestHeaders [] (doto (Headers.) (.add "LORETILE_USER" "ivan@acme.test"))))))]
              (someone! ivan "ivan@acme.test" ["admin"] "ivan@acme.test")
              (people/session! "sess-ivan" {:id ivan :name "Иван" :roles ["admin"]} (+ (System/currentTimeMillis) 3600000))
              (is (some? (people/session "sess-ivan")))
              (is (= 401 (first (call "/api/graphs" "ivan@acme.test" "admin"))))
              (is (nil? (people/session "sess-ivan")) "signed out")))))
      (testing "no directory: the header's roles stay the source"
        (with-config {:auth {:trust-headers true}}
          (is (str/includes? (second (call "/api/graphs" (str "h-" (random-uuid) "@acme.test") "admin")) hidden))))
      (finally (.stop s 0)))))

;; --- absence and delegation --------------------------------------------------------------------

(defn- e [gid id & ops] {:ev/id id :ev/ns gid :ev/actor "a-anna" :ev/ts 1792540800000 :ev/type :change :ops (vec ops)})
(def g "urn:test:delegation:cases")
(defonce made (graphs/append! g [(e g "d1" tm/bind [:graph-set {:title "Дела"}] [:node-set "case1" {:title "Дело" :kind :Concept}])] 0))

(def ^:private n (atom 0))
(defn- cmd [] (str "dl-" (swap! n inc) "-" (random-uuid)))
(defn- ok [[status body]] (is (= 200 status) (pr-str body)) body)
(defn- door [b] (cards/api "flow" b true))
(defn- task [conv card] (let [id (cmd)] (ok (door {:op "post" :id id :conversation conv :card (merge {:task true :title "Одобрить" :outcomes ["approve"]} card)})) id))

(deftest absence-is-set-replaced-cleared-and-audited
  (let [a (someone! (uid) "Алла" ["x"]) b (someone! (uid) "Борис" ["x" "y"]) c (someone! (uid) "Сеня" ["X" "z"])
        now (System/currentTimeMillis)]
    (is (re-find #"someone else" (people/set-absence! a {:from now :to (+ now 1000) :delegate a})))
    (is (re-find #"nobody known" (people/set-absence! a {:from now :to (+ now 1000) :delegate (uid)})))
    (is (re-find #"after from" (people/set-absence! a {:from now :to now :delegate b})))
    (is (re-find #"future" (people/set-absence! a {:from (- now 2000) :to (- now 1000) :delegate b})))
    (is (nil? (people/set-absence! a {:from now :to (+ now 60000) :delegate b})))
    (is (= b (:delegate (people/absence-of a))))
    (is (= [a] (map :id (people/delegators b))))
    (testing "set again: replaced — one absence per person"
      (is (nil? (people/set-absence! a {:from now :to (+ now 60000) :delegate c})))
      (is (= c (:delegate (people/absence-of a))))
      (is (empty? (people/delegators b)))
      (is (= [a] (map :id (people/delegators c)))))
    (testing "one hop: c away with a's delegate b — b stands in for c, never for a through c"
      (is (nil? (people/set-absence! c {:from now :to (+ now 60000) :delegate b})))
      (is (= [c] (map :id (people/delegators b)))))
    (testing "not before the period, not after it"
      (is (empty? (people/delegators c (- now 1))))
      (is (empty? (people/delegators c (+ now 60000)))))
    (people/clear-absence! a)
    (is (nil? (people/absence-of a)))
    (is (= [["set" b] ["set" c] ["clear" c]] (map (juxt :action :delegate) (remove #(str/starts-with? (:action %) "refused") (people/absence-log a))))
        "the audit: every set and the clear")
    (is (= ["refused: delegate: someone else" "refused: delegate: nobody known here — they must have signed in once"]
           (take 2 (map :action (people/absence-log a)))) "… and every refusal, with its reason")
    (is (every? #(= a (:by %)) (people/absence-log a)))
    (testing "the browser's door"
      (let [{:keys [absence delegations-to-me person]} (second (people/api {:id b :name "Борис"} {:op "me"}))]
        (is (nil? absence))
        (is (= "Борис" (:name person)))
        (is (= [[c "Сеня"]] (map (juxt :person :name) delegations-to-me))))
      (is (= 400 (first (people/api {:id b :name "Борис"} {:op "absence" :from "x"}))))
      (let [found (:people (second (people/api {:id b} {:op "search" :q "сЕн"})))]
        (is (= [{:id c :name "Сеня"}] found) "by name, any case — names only"))
      (is (not-any? #(= b (:id %)) (:people (second (people/api {:id b} {:op "search" :q "борис"})))) "never oneself"))))

(deftest a-delegate-decides-for-the-absent-within-the-period
  (let [role (str "officer-" (random-uuid))
        officer (someone! (uid) "Ольга" [role])
        ;; the deputy holds the officer's role too (a stand-in never gains one) but acts as the clerk
        deputy (someone! (uid) "Денис" ["clerk" role])
        stranger (someone! (uid) "Пётр" ["clerk"])
        conv (:id (:conversation (ok (door {:op "start" :id (cmd) :graph g :target {:kind "node" :id "case1"} :title "Дело"}))))
        mine (fn [p] (set (map :id (cards/inbox {:id p} true))))
        now (System/currentTimeMillis)
        c1 (task conv {:roles [role] :deadline (+ now 3600000)})]
   (binding [people/*acting* {:id deputy :role "clerk"}]
    (testing "before the absence: not the deputy's"
      (is (not (contains? (mine deputy) c1)))
      (is (= 403 (first (door {:op "decide" :id (cmd) :card c1 :outcome "approve" :on-behalf-of deputy})))))
    (testing "an absence from later: still not"
      (people/set-absence! officer {:from (+ now 600000) :to (+ now 1200000) :delegate deputy})
      (is (not (contains? (mine deputy) c1)))
      (is (= 403 (first (cards/tasks-api {:id deputy :name "Денис"} {:op "decide" :id (cmd) :card c1 :outcome "approve"} true)))))
    (let [s0 (cards/stamp {:id deputy} true)]
      (people/set-absence! officer {:from (- now 1000) :to (+ now 600000) :delegate deputy})
      (is (not= s0 (cards/stamp {:id deputy} true)) "the absence beginning moves the deputy's stamp"))
    (let [excl-officer (task conv {:roles [role] :exclude [officer]})
          excl-deputy (task conv {:roles [role] :exclude [deputy]})
          inbox (cards/inbox {:id deputy} true)]
      (testing "while it holds: the officer's cards in the deputy's inbox, marked for her"
        (is (= {:id officer :name "Ольга"} (:for (first (filter #(= c1 (:id %)) inbox)))))
        (is (not (contains? (set (map :id inbox)) excl-officer)) "not one excluding the officer")
        (is (not (contains? (set (map :id inbox)) excl-deputy)) "nor one excluding the deputy")
        (is (not (contains? (mine stranger) c1)) "nobody else's"))
      (testing "decide: the deputy never excluded himself, never through an excluded officer"
        (is (re-find #"excluded" (:error (second (door {:op "decide" :id (cmd) :card excl-deputy :outcome "approve" :on-behalf-of deputy})))))
        (is (re-find #"stands in for" (:error (second (door {:op "decide" :id (cmd) :card excl-officer :outcome "approve" :on-behalf-of deputy}))))))
      (testing "the deputy decides for her: `for` answered and recorded"
        (let [{:keys [decision]} (ok (door {:op "decide" :id (cmd) :card c1 :outcome "approve" :on-behalf-of deputy}))]
          (is (= [deputy officer] [(:decided-by decision) (:for decision)])))
        (is (= officer (:decided-for (cards/card-of c1))))
        (is (= officer (:decided-for (second (door {:op "get" :id (cmd) :card c1})))) "get names it")
        (let [[st body] (door {:op "decide" :id (cmd) :card c1 :outcome "approve" :on-behalf-of stranger})]
          (is (= 409 st)) (is (= officer (:decided-for body)) "the 409 names it too")))
      (testing "the app's own button, through /api/tasks"
        (let [c2 (task conv {:roles [role]})]
          (is (= officer (get-in (ok (cards/tasks-api {:id deputy :name "Денис"} {:op "decide" :id (cmd) :card c2 :outcome "approve"} true)) [:decision :for])))))
      (testing "a card the deputy's own roles meet: no `for`"
        (let [c3 (task conv {:roles ["clerk"]})]
          (is (nil? (get-in (ok (door {:op "decide" :id (cmd) :card c3 :outcome "approve" :on-behalf-of deputy})) [:decision :for])))
          (is (nil? (:decided-for (cards/card-of c3)))))))
    (testing "after the absence: no longer"
      (people/set-absence! officer {:from (- now 2000) :to (+ (System/currentTimeMillis) 300) :delegate deputy})
      (Thread/sleep 400)
      (let [c4 (task conv {:roles [role]})]
        (is (not (contains? (mine deputy) c4)))
        (is (= 403 (first (door {:op "decide" :id (cmd) :card c4 :outcome "approve" :on-behalf-of deputy}))))))
    (testing "sign-in off: no delegation (every card is everyone's, roles unchecked)"
      (is (nil? (:for (first (cards/inbox {:id deputy} false)))))))))

(deftest acting-narrows-a-decision-at-the-client-door
  ;; the edge passes the ticket's `acting` on: the person decides as that role alone
  (let [officer-role (str "credit-officer-" (random-uuid))
        officer (someone! (uid) "Ольга" [officer-role])
        both (someone! (uid) "Вера" ["advisor" officer-role])
        conv (:id (:conversation (ok (door {:op "start" :id (cmd) :graph g :target {:kind "node" :id "case1"} :title "Дело"}))))
        now (System/currentTimeMillis)]
    (is (nil? (people/set-absence! officer {:from (- now 1000) :to (+ now 600000) :delegate both})))
    (testing "acting as the advisor: decided FOR the absent officer"
      (let [c (task conv {:roles [officer-role]})
            {:keys [decision]} (ok (door {:op "decide" :id (cmd) :card c :outcome "approve" :on-behalf-of both :acting "advisor"}))]
        (is (= [both officer] [(:decided-by decision) (:for decision)]))
        (is (= officer (:decided-for (cards/card-of c))))))
    (testing "without acting: as themself"
      (let [c (task conv {:roles [officer-role]})]
        (is (nil? (get-in (ok (door {:op "decide" :id (cmd) :card c :outcome "approve" :on-behalf-of both})) [:decision :for])))
        (is (nil? (:decided-for (cards/card-of c))))))
    (testing "an unheld role is ignored (narrowing only); acting needs on-behalf-of"
      (let [c (task conv {:roles [officer-role]})]
        (is (nil? (get-in (ok (door {:op "decide" :id (cmd) :card c :outcome "approve" :on-behalf-of both :acting "admin"})) [:decision :for]))))
      (is (= 400 (first (door {:op "decide" :id (cmd) :card "x" :outcome "approve" :acting "advisor"})))))
    (people/clear-absence! officer)))

(deftest an-absence-is-bounded-and-shares-a-role
  (let [a (someone! (uid) "Алла" ["x"]) b (someone! (uid) "Борис" ["x"]) z (someone! (uid) "Зоя" ["z"])
        now (System/currentTimeMillis) day 86400000]
    (is (re-find #"at most 30 days" (people/set-absence! a {:from now :to (+ now (* 31 day)) :delegate b})) "the default cap")
    (is (nil? (people/set-absence! a {:from now :to (+ now (* 29 day)) :delegate b})))
    (is (re-find #"a day ago" (people/set-absence! a {:from (- now (* 2 day)) :to (+ now day) :delegate b})) "no backdating")
    (with-config {:auth {:max-absence-days 2}}
      (is (re-find #"at most 2 days" (people/set-absence! a {:from now :to (+ now (* 3 day)) :delegate b}))))
    (is (re-find #"one of your roles" (people/set-absence! a {:from now :to (+ now day) :delegate z})) "a stand-in holds a role in common")
    (is (= 30 (get-in (config/build {} {}) [:auth :max-absence-days])))
    (is (= 7 (get-in (config/build {} {"AUTH_MAX_ABSENCE_DAYS" "7"}) [:auth :max-absence-days])))))

(deftest a-stand-in-never-gains-a-role
  (let [role (str "officer-" (random-uuid))
        officer (someone! (uid) "Ольга" [role])
        deputy (someone! (uid) "Денис" ["clerk" role])
        conv (:id (:conversation (ok (door {:op "start" :id (cmd) :graph g :target {:kind "node" :id "case1"} :title "Дело"}))))
        now (System/currentTimeMillis)
        c1 (task conv {:roles [role]})]
    (is (nil? (people/set-absence! officer {:from (- now 1000) :to (+ now 600000) :delegate deputy})))
    ;; the deputy loses the officer's role after the absence was set (the directory, a new sign-in)
    (someone! deputy "Денис" ["clerk"])
    (is (not (contains? (set (map :id (cards/inbox {:id deputy} true))) c1)) "not in the inbox")
    (let [[st body] (door {:op "decide" :id (cmd) :card c1 :outcome "approve" :on-behalf-of deputy})]
      (is (= 403 st))
      (is (re-find #"hold themselves" (:error body)) "the refusal says why"))
    (is (= "open" (:status (cards/card-of c1))))))

;; --- channels ------------------------------------------------------------------------------------

(deftest a-persons-channels
  (let [p (someone! (uid) "Мария" ["x"] "maria@acme.test")
        bare (someone! (uid) "Без почты" ["x"])]
    (is (= [200 {:person p :preferred "loretile" :links {:mail "maria@acme.test"}}] (people/client-api {:op "channels" :person p}))
        "the mail link defaults to the IdP's")
    (is (= 400 (first (people/api {:id p} {:op "channels-set" :links {:mail "not-an-address"} :preferred "mail"}))))
    (is (= 400 (first (people/api {:id p} {:op "channels-set" :links {} :preferred "fax"}))))
    (is (= 400 (first (people/api {:id bare} {:op "channels-set" :links {} :preferred "mail"}))) "mail preferred needs an address")
    (let [me (second (people/api {:id p} {:op "channels-set" :links {:mail "m.ivanova@acme.test"} :preferred "mail"}))]
      (is (= ["mail" "m.ivanova@acme.test" true "maria@acme.test"]
             ((juxt :preferred (comp :mail :links) :mail-set? :idp-mail) (:channels me)))))
    (is (= [200 {:person p :preferred "mail" :links {:mail "m.ivanova@acme.test"}}] (people/client-api {:op "channels" :person p})))
    (testing "blank: back to the IdP's"
      (people/api {:id p} {:op "channels-set" :links {:mail " "} :preferred "loretile"})
      (is (= "maria@acme.test" (get-in (people/client-api {:op "channels" :person p}) [1 :links :mail]))))
    (is (= 404 (first (people/client-api {:op "channels" :person (uid)}))) "a person never seen")
    (is (= 400 (first (people/client-api {:op "me"}))) "a client reads channels only")))
