(ns loretile.server.main-test
  "The doors of loretile.server.main that need no running server."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.main :as main]
            [loretile.server.scenes])
  (:import (com.sun.net.httpserver Headers HttpExchange)))

(defn- request
  "An exchange carrying only its request headers: `token` as its Bearer, or none."
  [token]
  (let [h (Headers.)]
    (when token (.add h "Authorization" (str "Bearer " token)))
    (proxy [HttpExchange] [] (getRequestHeaders [] h))))

(defn- door
  "What POST /api/changesets answers under `changesets` config for a request
   bearing `token`: nil (it goes on) or the refusal's status."
  [changesets token]
  (with-redefs [config/get-in-config (fn [path] (get-in {:changesets changesets} path))]
    (first (#'main/changeset-refusal (request token)))))

(deftest changesets-follow-the-patch-apis-rule
  (testing "no token configured: open by default (Denis: «without token should be default»)"
    (is (nil? (door {} nil)))
    (is (nil? (door {} "anything"))))
  (testing "a token configured: required"
    (is (= 401 (door {:token "s3cret"} nil)))
    (is (= 401 (door {:token "s3cret"} "wrong")))
    (is (nil? (door {:token "s3cret"} "s3cret"))))
  (testing "[:changesets :open] false: a token always — off without one"
    (is (= 404 (door {:open false} nil)))
    (is (= 401 (door {:open false :token "s3cret"} nil)))
    (is (nil? (door {:open false :token "s3cret"} "s3cret"))))
  (testing "[:changesets :open] true: open even with a token"
    (is (nil? (door {:open true :token "s3cret"} nil))))
  (testing "CHANGESETS_OPEN is read from the environment"
    (is (false? (get-in (config/build {} {"CHANGESETS_OPEN" "false"}) [:changesets :open])))))

(deftest the-page-is-told-where-a-site-is-started-again
  (is (nil? (:start-url (main/browser-config (config/build {} {})))) "unset: nothing")
  (is (= "https://www.acme.com/start" (:start-url (main/browser-config (config/build {} {"APP_START_URL" "https://www.acme.com/start"}))))))

(defn- with-headers
  "An exchange carrying only these request headers."
  [m]
  (let [h (Headers.)]
    (doseq [[k v] m] (.add h k v))
    (proxy [HttpExchange] [] (getRequestHeaders [] h))))

(defn- person-under [trust? headers]
  (with-redefs [config/get-in-config (fn [path] (get-in {:auth {:trust-headers trust?}} path))]
    (main/person (with-headers headers))))

(deftest the-sign-in-proxy-names-the-person
  (testing "off (the default): the headers are ignored"
    (is (nil? (person-under false {"LORETILE_USER" "denis"}))))
  (testing "on: LORETILE_USER is the person, LORETILE_ROLES their roles; the id opaque and stable"
    (let [p (person-under true {"LORETILE_USER" " denis@acme.com " "LORETILE_ROLES" "editor, admin,,"})]
      (is (= "denis@acme.com" (:name p)))
      (is (= ["editor" "admin"] (:roles p)))
      (is (re-matches #"u-[0-9a-f]{16}" (:id p)))
      (is (= (:id p) (:id (person-under true {"LORETILE_USER" "denis@acme.com"}))))
      (is (= p (person-under true {"LORETILE_USER" "Denis@ACME.com" "LORETILE_ROLES" "editor, admin"})) "an email in any case: one person")
      (is (not= (:id p) (:id (person-under true {"LORETILE_USER" "robert@acme.com"}))))))
  (testing "on, but no user named: nobody"
    (is (nil? (person-under true {"LORETILE_ROLES" "admin"})))
    (is (nil? (person-under true {"LORETILE_USER" "  "})))))

(deftest a-signed-in-person-writes-only-as-themself
  (let [p {:id "u-0123456789abcdef" :name "denis"}
        ev (fn [actor & ops] {:ev/id (str (random-uuid)) :ev/actor actor :ops (vec ops)})]
    (is (nil? (main/foreign-write p [(ev "u-0123456789abcdef" [:node-set "x" {:title "X"}])])))
    (is (nil? (main/foreign-write p [(ev "u-0123456789abcdef" [:graph-set {:authors {"u-0123456789abcdef" "denis"}}])]))
        "naming themself, by their true name")
    (is (some? (main/foreign-write p [(ev "a-1234abcd" [:node-set "x" {:title "X"}])])) "another actor")
    (is (some? (main/foreign-write p [(ev "u-0123456789abcdef" [:graph-set {:authors {"u-0123456789abcdef" "Robert"}}])]))
        "another name")
    (is (some? (main/foreign-write p [(ev "u-0123456789abcdef" [:graph-set {:authors {"a-1234abcd" "x"}}])]))
        "naming someone else")))

(deftest the-proxys-roles-are-rights
  (let [as (fn [& roles] {:id "u-0123456789abcdef" :name "x" :roles (vec roles)})
        no? (fn [p op & [b]] (some? (main/role-refusal p op (or b {}))))]
    (testing "no person (the proxy not trusted): no rule"
      (is (not (no? nil "delete"))) (is (not (no? nil "append"))))
    (testing "neither role: edits as before; who deletes is the graph's grants' (access-test)"
      (is (not (no? (as) "append"))) (is (not (no? (as "editor") "copy")))
      (is (not (no? (as) "delete"))))
    (testing "a viewer reads, writes nothing"
      (doseq [op ["rows" "search" "window" "views" "filters" "query"]] (is (not (no? (as "viewer") op)) op))
      (is (not (no? (as "viewer") "conversations" {:op "list"})))
      (is (not (no? (as "viewer") "watches" {:op "list"})))
      (doseq [op ["append" "copy" "delete" "filter-save" "filter-delete"]] (is (no? (as "viewer") op) op))
      (with-redefs [loretile.server.scenes/saved-view {"mine" {:id "mine" :owner "u-0123456789abcdef" :pinned false}
                                                       "pinned" {:id "pinned" :owner "u-0123456789abcdef" :pinned true}
                                                       "theirs" {:id "theirs" :owner "u-fedcba9876543210" :pinned false}}]
        (is (not (no? (as "viewer") "view-save" {:view {:title "t"}})) "a new view of their own")
        (is (not (no? (as "viewer") "view-save" {:view {:id "mine" :title "t"}})) "their own, renamed")
        (is (no? (as "viewer") "view-save" {:view {:title "t" :pinned true}}) "never pinned for everyone")
        (is (no? (as "viewer") "view-save" {:view {:id "pinned" :title "t"}}) "nor a pinned one changed")
        (is (no? (as "viewer") "view-save" {:view {:id "theirs" :title "t"}}) "nor someone else's")
        (is (not (no? (as "viewer") "view-delete" {:id "mine"})))
        (is (no? (as "viewer") "view-delete" {:id "pinned"}))
        (is (no? (as "viewer") "view-delete" {:id "theirs"})))
      (is (no? (as "Viewer") "conversations" {:op "post"}) "roles ignore case")
      (is (no? (as "viewer") "conversations" {:op :start}))
      (is (no? (as "viewer") "watches" {:op "watch"})))
    (testing "an admin deletes, and admin wins over viewer"
      (is (not (no? (as "admin") "delete")))
      (is (not (no? (as "viewer" "admin") "append"))))))

(deftest a-signed-in-query-is-a-step
  ;; `as-person` names the author on every browser body; a step takes none (it was refused: «:author disallowed key»)
  (let [b (binding [main/*person* {:id "u-0123456789abcdef" :name "x"}]
            (#'main/as-person {:graph "urn:test:q" :text "MATCH (n) RETURN n"}))]
    (is (contains? b :author))
    (is (nil? (second (loretile.server.scenes/checked [(main/step-of "query" b)]))))))

(deftest a-reload-is-said-only-when-something-changed
  ;; the Docker walkthrough 2026-12-22: on environment variables alone
  ;; «config reloaded» was logged every 10 s
  (let [saved @config/current
        f (doto (java.io.File/createTempFile "loretile-config" ".edn") .deleteOnExit)]
    (try
      (with-redefs [config/location (constantly nil)]
        (reset! config/current nil)
        (is (true? (config/load!)) "the first load is new")
        (is (false? (config/load!)) "environment variables alone: nothing new, nothing said"))
      (with-redefs [config/location (constantly (str f))]
        (spit f "{:server {:max-request-mb 7}}")
        (is (true? (config/load!)) "a file: new")
        (.setLastModified f (+ 2000 (.lastModified f)))
        (is (false? (config/load!)) "touched, its text the same: nothing new")
        (spit f "{:server {:max-request-mb 8}}")
        (.setLastModified f (+ 4000 (.lastModified f)))
        (is (true? (config/load!)) "changed: new")
        (is (= 8 (config/get-in-config [:server :max-request-mb]))))
      (finally (reset! config/current saved)))))

(deftest a-named-client-reaches-the-ai-gateway
  ;; Flow's typed AI calls (wiki/Flow.md § 9) come through api/llm by the client's own token — the same routes and
  ;; daily cap as a person's; any other path but the client doors stays a person's
  (with-redefs [config/get-in-config (fn [path] (get-in {:api {:clients {"flow" "f-token"}}} path))]
    (is (= "flow" (#'main/graph-client (request "f-token") "/api/llm")))
    (is (nil? (#'main/graph-client (request "wrong") "/api/llm")))
    (is (nil? (#'main/graph-client (request "f-token") "/api/tasks")))))

(deftest a-stop-closes-the-databases-and-waits-for-no-lock-for-ever
  (let [lock (Object.) held (promise) go (promise) closed (atom [])
        _ (future (locking lock (deliver held true) (deref go 20000 nil)))
        _ @held
        t0 (System/currentTimeMillis)
        left (#'main/closed-in-turn! [["sessions" 300 #(swap! closed conj "sessions")]
                                      ["graphs" 300 #(locking lock (swap! closed conj "graphs"))]
                                      ["conversations" 300 #(throw (ex-info "disk" {}))]
                                      ["vault" 300 #(swap! closed conj "vault")]])]
    (is (= ["graphs"] left) "the one whose lock nobody lets go of: named, left")
    (is (= ["sessions" "vault"] @closed) "the others are closed, in their order; one that fails stops none")
    (is (< (- (System/currentTimeMillis) t0) 5000))
    (deliver go true)))

(deftest auth-is-read-once-at-start
  (let [was @config/current
        was-v @@#'config/version
        f (java.io.File/createTempFile "loretile-config" ".edn")
        file! (fn [m stamp] (spit f (pr-str m)) (.setLastModified f stamp))
        base {:graphs {:url (get-in was [:graphs :url])}}]
    (try
      (reset! config/current nil)
      (file! (assoc base :auth {:trust-headers false :new-graph-access :none}) 1000000)
      (config/load! (.getPath f) {})
      (is (false? (config/get-in-config [:auth :trust-headers])))
      (testing "a reload: every other change in force, :auth kept as at start"
        (file! (assoc base :auth {:trust-headers true :new-graph-access :editor} :llm {:model "m-2"}) 2000000)
        (is (true? (config/load! (.getPath f) {})))
        (is (= "m-2" (config/get-in-config [:llm :model])))
        (is (false? (config/get-in-config [:auth :trust-headers])) "sign-in is not turned off (or on) live")
        (is (= :none (config/get-in-config [:auth :new-graph-access]))))
      (is (= {:auth {:a 1} :x 2} (config/kept-auth {:auth {:a 1}} {:auth {:a 2} :x 2})))
      (is (= {:auth {:a 2}} (config/kept-auth nil {:auth {:a 2}})) "the first load takes it")
      (finally (reset! config/current was) (reset! @#'config/version was-v) (.delete f)))))
