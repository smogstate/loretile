(ns loretile.server.active-role-test
  "The ACTIVE ROLE (wiki/Sign-In.md § 3c): a person with several roles acts
   as one — the `loretile-active-role` cookie — and every check follows it:
   only ever narrowing, an unheld role ignored, «all» back to every role;
   tasks, actions and tickets follow; admin dropped while narrowed."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.access :as access]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.people :as people]
            [loretile.server.test-model :as tm]
            [loretile.server.ticket :as ticket])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-active-role" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def ^:private key40 (apply str (repeat 40 "k")))

(defn- signed-in [f]
  (let [cfg (-> @config/current (assoc-in [:auth :trust-headers] true) (assoc-in [:clients "flow" :ticket-key] key40))]
    (with-redefs [config/get-in-config (fn [path] (get-in cfg path))]
      (f))))

(defn- call
  "A request through the server's routes as `login` with `roles`, acting as
   `acting` (the cookie) → [status body-text]."
  [path body & {:keys [login roles acting method lang] :or {method "POST"}}]
  (let [h (doto (Headers.) (.add "Content-Type" "application/edn") (.add "LORETILE_USER" login) (.add "LORETILE_ROLES" roles))
        _ (when lang (.add h "Accept-Language" lang))
        out (ByteArrayOutputStream.)
        status (atom nil)]
    (when acting (.add h "Cookie" (str "other=1; loretile-active-role=" (java.net.URLEncoder/encode ^String acting "UTF-8"))))
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] method)
                     (getRequestURI [] (URI. path))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (.getBytes (pr-str body) "UTF-8")))
                     (getResponseHeaders [] (Headers.))
                     (sendResponseHeaders [s _] (reset! status s))
                     (getResponseBody [] out)
                     (close [])))
    [@status (.toString out "UTF-8")]))

(deftest narrowing-never-adds
  (is (= ["Clerk"] (people/narrow ["advisor" "Clerk"] "clerk")) "one held role, any case")
  (is (= ["advisor" "Clerk"] (people/narrow ["advisor" "Clerk"] "admin")) "an unheld role is ignored")
  (is (= ["advisor" "Clerk"] (people/narrow ["advisor" "Clerk"] nil)) "none: all")
  (let [p (main/acting {:id "u-1" :roles ["admin" "advisor"]} "advisor")]
    (is (= ["advisor"] (:roles p)))
    (is (= ["admin" "advisor"] (:held p)))
    (is (= "advisor" (:acting p)))
    (is (not (access/admin? p)) "admin dropped while narrowed"))
  (is (nil? (:acting (main/acting {:id "u-1" :roles ["admin" "advisor"]} "owner"))) "an unheld role: not acting")
  (is (nil? (:acting (main/acting {:id "u-1" :roles ["advisor"]} "advisor"))) "one role: nothing to narrow"))

(deftest acting-never-lifts-viewer
  (let [p (main/acting {:id "u-1" :roles ["viewer" "credit-officer"]} "credit-officer")]
    (is (= ["credit-officer"] (:roles p)))
    (is (= 403 (first (main/role-refusal p "append" {}))) "acting as another role: still a viewer")
    (is (= 403 (first (main/role-refusal p "conversations" {:op "post"})))))
  (is (nil? (main/role-refusal (main/acting {:id "u-1" :roles ["viewer" "admin"]} nil) "append" {})) "admin wins over viewer")
  (is (= 403 (first (main/role-refusal (main/acting {:id "u-1" :roles ["viewer" "admin"]} "viewer") "append" {}))))
  (is (nil? (main/role-refusal (main/acting {:id "u-1" :roles ["credit-officer"]} "credit-officer") "append" {}))))

(defn- e [gid id & ops] {:ev/id id :ev/ns gid :ev/actor "a-anna" :ev/ts 1792540800000 :ev/type :change :ops (vec ops)})

(deftest tasks-tickets-and-roles-follow-the-active-role
  (signed-in
   (fn []
     (let [login (str "olga-" (random-uuid) "@acme.com")
           roles "admin,advisor,clerk"
           g (str "urn:test:active-role:" (subs (str (random-uuid)) 0 8))
           _ (is (nil? (:error (graphs/append! g [(e g (str (random-uuid)) tm/bind [:graph-set {:title "Дела"}]
                                                     [:node-set "case1" {:title "Дело" :kind :Concept}])] 0))))
           _ (access/grant! g "*" :viewer "u-0")
           id (:id (main/person (proxy [HttpExchange] [] (getRequestHeaders [] (doto (Headers.) (.add "LORETILE_USER" login))))))
           _ (people/signed-in! {:id id :name login :roles ["admin" "advisor" "clerk"]})
           conv (:id (:conversation (second (cards/api "flow" {:op "start" :id (str (random-uuid)) :graph g :target {:kind "node" :id "case1"} :title "Дело"} true))))
           card (fn [role] (let [cid (str "ar-" (random-uuid))]
                             (is (= 200 (first (cards/api "flow" {:op "post" :id cid :conversation conv
                                                                  :card {:task true :title "Одобрить" :outcomes ["approve"] :roles [role]}} true))))
                             cid))
           adv (card "advisor") clk (card "clerk")
           inbox (fn [acting] (set (map :id (:tasks (json/read-str (second (call "/api/tasks" {:op "inbox"} :login login :roles roles :acting acting)) :key-fn keyword)))))
           claims (fn [acting & [body lang]]
                    (let [[st b] (call "/api/ticket" (merge {:client "flow"} body) :login login :roles roles :acting acting :lang lang)]
                      (is (= 200 st) b)
                      (ticket/verify key40 (:ticket (json/read-str b :key-fn keyword)) {:aud "flow"})))
           roles-in (comp :roles claims)]
       (testing "all my roles: both cards, every role on the ticket"
         (is (every? (inbox nil) [adv clk]))
         (is (= ["admin" "advisor" "clerk"] (roles-in nil))))
       (testing "acting as the advisor: the advisor's card only, the ticket narrowed"
         (is (contains? (inbox "advisor") adv))
         (is (not (contains? (inbox "advisor") clk)))
         (is (= ["advisor"] (roles-in "advisor")))
         (is (= "advisor" (:acting (claims "advisor"))) "the active role, signed: the client passes it on as the cards door's acting")
         (is (nil? (:acting (claims nil)))))
       (testing "the reader's locale on the ticket: the body's, else Accept-Language's first known, else the demos' language"
         (is (= "de" (:locale (claims nil {:locale "de"} "en-US,en"))))
         (is (= "en" (:locale (claims nil {:locale "fr"} "fr-FR, en-GB;q=0.8, ru;q=0.5"))))
         (is (= (get-in @config/current [:app :demos-locale]) (:locale (claims nil nil "fr")))))
       (testing "an unheld role is ignored: all roles"
         (is (= ["admin" "advisor" "clerk"] (roles-in "owner"))))
       (testing "people/roles-of narrows only the acting person's"
         (binding [people/*acting* {:id id :role "clerk"}]
           (is (= ["clerk"] (people/roles-of id)))
           (is (= ["admin" "advisor" "clerk"] (binding [people/*acting* {:id "u-other" :role "clerk"}] (people/roles-of id))))))
       (testing "admin dropped while narrowed: a graph only an admin sees is gone"
         (let [h (str "urn:test:active-role:hidden-" (subs (str (random-uuid)) 0 8))]
           (graphs/append! h [(e h (str (random-uuid)) [:graph-set {:title "Hidden"}])] 0)
           (let [listed? (fn [acting] (str/includes? (second (call "/api/graphs" nil :method "GET" :login login :roles roles :acting acting)) h))]
             (is (listed? nil) "an admin owns every graph")
             (is (not (listed? "clerk"))))))
       (testing "the groups stored stay every role held"
         (is (= ["admin" "advisor" "clerk"] (:groups (people/person id)))))))))
