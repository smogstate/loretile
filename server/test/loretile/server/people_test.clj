(ns loretile.server.people-test
  "Who signed in (loretile.server.people), who is admitted (oidc/refusal), and
   the doors for other systems with a sign-in mode on: named clients only."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.oidc :as oidc]
            [loretile.server.people :as people]
            [loretile.server.projection :as proj])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; graphs.clj opens its database once per process (whichever test set the config first)
(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-people" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- someone [id & {:as m}]
  (with-meta {:id id :name (get m :name "Denis") :roles (get m :roles ["editor"])}
    {:issuer "https://login.acme.test" :sub (str "sub-" id) :email (:email m) :oid (:oid m)}))

(deftest a-person-is-kept-and-their-roles-read
  (let [id (str "u-" (random-uuid))]
    (is (nil? (people/roles-of id)) "nobody known: nil")
    (people/signed-in! (someone id :email "denis@acme.com" :oid "oid-1"))
    (is (= ["editor"] (people/roles-of id)))
    (let [p (people/person id)]
      (is (= ["https://login.acme.test" (str "sub-" id) "denis@acme.com" "oid-1"] [(:issuer p) (:sub p) (:email p) (:oid p)]))
      (is (= (:first-seen p) (:last-seen p))))
    (testing "the next sign-in refreshes the row: new groups, the name; what it did not say is kept"
      (Thread/sleep 2)
      (people/signed-in! (someone id :name "Denis M" :roles ["viewer" "team-a"]))
      (let [p (people/person id)]
        (is (= ["viewer" "team-a"] (people/roles-of id)))
        (is (= "Denis M" (:name p)))
        (is (= "denis@acme.com" (:email p)) "no email this time: the old one kept")
        (is (< (:first-seen p) (:last-seen p)))))
    (testing "seen!: written once a day, again when the groups change"
      (let [id2 (str "u-" (random-uuid))
            writes (atom 0)
            real people/signed-in!]
        (with-redefs [people/signed-in! (fn [p] (swap! writes inc) (real p))]
          (people/seen! (someone id2))
          (people/seen! (someone id2))
          (is (= 1 @writes) "the same person the same day: one write")
          (people/seen! (someone id2 :roles ["admin"]))
          (is (= 2 @writes) "new groups: written again")
          (is (= ["admin"] (people/roles-of id2))))))))

;; the file the process opened (a later test namespace may have changed the config since)
(defn- db-path [] (subs (.getURL (.getMetaData ^java.sql.Connection (:conn @graphs/db))) (count "jdbc:sqlite:")))

(deftest a-session-outlives-a-restart
  (let [p (someone (str "u-" (random-uuid)) :name "Robert")
        h (str "hash-" (random-uuid))]
    (people/signed-in! p)
    (people/session! h p (+ (System/currentTimeMillis) 3600000))
    (is (= {:id (:id p) :name "Robert" :roles ["editor"]} (people/session h)))
    (testing "a new process over the same file: the session read from the table"
      (let [d2 (proj/open (db-path))]
        (try
          (reset! @#'people/live {})
          (with-redefs [graphs/db (delay d2)]
            (is (= {:id (:id p) :name "Robert" :roles ["editor"]} (people/session h)))
            (people/end-session! h)
            (is (nil? (people/session h)) "signed out: gone"))
          (finally (proj/close d2)))))
    (reset! @#'people/live {})
    (is (nil? (people/session h)) "… from the table too")))

(deftest expired-sessions-are-swept
  (let [p (someone (str "u-" (random-uuid)))
        old (str "old-" (random-uuid))
        count-of #(ffirst (proj/rows @graphs/db "SELECT count(*) FROM sessions WHERE id_hash=?" %))]
    (people/signed-in! p)
    (people/session! old p (- (System/currentTimeMillis) 1000))
    (is (= 1 (count-of old)))
    (is (nil? (people/session old)) "an ended session names nobody")
    (is (= 0 (count-of old)) "… and is swept when met")
    (people/session! old p (- (System/currentTimeMillis) 1000))
    (people/session! (str "new-" (random-uuid)) p (+ (System/currentTimeMillis) 3600000))
    (is (= 0 (count-of old)) "a new session sweeps the expired ones")))

(defn- refusal [auth claims]
  (with-redefs [config/get-in-config (fn [path] (get-in {:auth (merge {:roles-claim "roles"} auth)} path))]
    (oidc/refusal claims)))

(deftest admission-by-domain-and-group
  (let [c {"iss" "https://login.acme.test" "sub" "s1" "email" "Denis@Acme.com" "email_verified" true "roles" ["staff" "team-a"]}]
    (testing "nothing set: everyone the IdP signs in"
      (is (nil? (refusal {} c)))
      (is (nil? (refusal {} (dissoc c "email" "email_verified")))))
    (testing "by domain: a verified email in one of them"
      (is (nil? (refusal {:allowed-domains ["acme.com" "acme.de"]} c)))
      (is (re-find #"acme\.com" (str (refusal {:allowed-domains ["other.org"]} c))))
      (is (re-find #"verified" (str (refusal {:allowed-domains ["acme.com"]} (assoc c "email_verified" false)))))
      (is (some? (refusal {:allowed-domains ["acme.com"]} (dissoc c "email")))))
    (testing "by group: the roles claim shares one"
      (is (nil? (refusal {:allowed-groups ["team-a"]} c)))
      (is (re-find #"groups" (str (refusal {:allowed-groups ["team-b"]} c))))
      (is (some? (refusal {:allowed-domains ["acme.com"] :allowed-groups ["team-b"]} c)) "both set: both apply"))
    (testing "the settings: a vector in the file, comma-separated in the environment"
      (is (= ["acme.com" "acme.de"] (get-in (config/build {} {"AUTH_ALLOWED_DOMAINS" " acme.com, acme.de ,"}) [:auth :allowed-domains])))
      (is (= ["g1"] (get-in (config/build {:auth {:allowed-groups ["g1"]}} {}) [:auth :allowed-groups])))
      (is (thrown? Exception (config/build {:auth {:allowed-groups "g1"}} {}))))))

(defn- bearing [token]
  (let [h (Headers.)]
    (when token (.add h "Authorization" (str "Bearer " token)))
    (proxy [HttpExchange] [] (getRequestHeaders [] h))))

(defn- client-under [cfg section token]
  (with-redefs [config/get-in-config (fn [path] (get-in cfg path))]
    (#'main/client (bearing token) section (name section))))

(deftest signed-in-only-named-clients
  (let [doors {:api {:token "shared-api" :clients {"billing" "tok-billing"}}
               :mcp {:token "shared-mcp" :open true}
               :changesets {:token "shared-cs" :clients {"ci" "tok-ci"}}}]
    (testing "sign-in off: the shared tokens and :open as before"
      (is (= "api" (client-under doors :api "shared-api")))
      (is (= "mcp" (client-under doors :mcp nil)) ":open true")
      (is (= "changesets" (client-under doors :changesets "shared-cs"))))
    (doseq [mode [{:trust-headers true} {:oidc true} {:bearer true}]
            :let [cfg (assoc doors :auth mode)]]
      (testing (str "sign-in on " mode ": the shared tokens and :open ignored, named clients write under their names")
        (is (nil? (client-under cfg :api "shared-api")))
        (is (nil? (client-under cfg :api nil)))
        (is (= "billing" (client-under cfg :api "tok-billing")))
        (is (nil? (client-under cfg :mcp nil)) ":open true ignored")
        (is (nil? (client-under cfg :mcp "shared-mcp")))
        (is (nil? (client-under cfg :changesets "shared-cs")))
        (is (= "ci" (client-under cfg :changesets "tok-ci")))
        (with-redefs [config/get-in-config (fn [path] (get-in cfg path))]
          (is (= #{[:api :token] [:mcp :token] [:mcp :open] [:changesets :token]} (set (main/ignored-keys)))))))
    (with-redefs [config/get-in-config (fn [path] (get-in doors path))]
      (is (nil? (main/ignored-keys)) "off: nothing ignored"))))

(deftest a-client-never-passes-for-a-person
  (is (thrown-with-msg? Exception #"a- or u-" (config/build {:api {:clients {"u-0123456789abcdef" "tok"}}} {})))
  (is (thrown-with-msg? Exception #"a- or u-" (config/build {:mcp {:clients {"a-1234abcd" "tok"}}} {})))
  (is (thrown-with-msg? Exception #"a- or u-" (config/build {} {"CHANGESETS_CLIENTS" "{\"u-x\" \"tok\"}"})))
  (is (= {"ci" "tok"} (get-in (config/build {} {"CHANGESETS_CLIENTS" "{\"ci\" \"tok\"}"}) [:changesets :clients]))))
