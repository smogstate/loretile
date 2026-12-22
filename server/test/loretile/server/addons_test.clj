(ns loretile.server.addons-test
  "An add-on's problems shown as gaps (wiki/Flow.md § 14, E13;
   loretile.server.addons): a tiny fake add-on answers POST /problems; the core
   asks it with its token, keeps the answer per graph head, marks each
   problem with the add-on's name, and an add-on that is down answers nothing
   — quickly, and quietly. Its ACTIONS per type (E2): declared in config,
   offered only where the type, the condition, the roles and the
   requirements (no gaps, a release) hold."
  (:require [clojure.data.json :as json]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.addons :as addons]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.versions :as versions])
  (:import (com.sun.net.httpserver HttpHandler HttpServer)
           (java.net InetSocketAddress ServerSocket)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-addons" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- fake-addon
  "A server answering POST /problems with (answer body-read) as JSON; every
   request's body and Authorization header kept in `seen`."
  [seen answer]
  (let [s (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)]
    (.createContext s "/problems"
                    (reify HttpHandler
                      (handle [_ ex]
                        (let [b (json/read-str (slurp (.getRequestBody ex)) :key-fn keyword)
                              out (.getBytes (json/write-str (answer b)) "UTF-8")]
                          (swap! seen conj [b (.getFirst (.getRequestHeaders ex) "Authorization")])
                          (.sendResponseHeaders ex 200 (alength out))
                          (with-open [o (.getResponseBody ex)] (.write o out))))))
    (.createContext s "/actions"
                    (reify HttpHandler
                      (handle [_ ex]
                        (let [out (.getBytes (json/write-str [{:id "where-is-it" :type "Step" :title "Where is it"}
                                                              {:id "nameless"}]) "UTF-8")]
                          (swap! seen conj [:actions (.getFirst (.getRequestHeaders ex) "Authorization")])
                          (.sendResponseHeaders ex 200 (alength out))
                          (with-open [o (.getResponseBody ex)] (.write o out))))))
    (.start s)
    s))

(defn- free-port [] (with-open [s (ServerSocket. 0)] (.getLocalPort s)))

(deftest an-addons-problems-are-asked-kept-and-marked
  (let [seen (atom [])
        s (fake-addon seen (fn [{:keys [node]}]
                             (cond-> [{:node "step-1" :text "the table names no row for «gold»" :severity "error"}
                                      {:text "no release yet"}
                                      {:severity "error"}]   ; no text: dropped
                               node (->> (filter #(= node (:node %))) vec))))
        url (str "http://127.0.0.1:" (.getPort (.getAddress s)))
        before @config/current]
    (try
      (swap! config/current assoc :addons {"flow" {:url url :token "tk-1"}
                                           "gone" {:url (str "http://127.0.0.1:" (free-port))}})
      (let [ps (addons/problems "urn:test:addons" 7 nil)]
        (is (= [{:addon "flow" :node "step-1" :text "the table names no row for «gold»" :severity "error"}
                {:addon "flow" :text "no release yet" :severity "warning"}]
               ps) "the add-on's name on each; a severity it did not give is a warning; one without text dropped")
        (is (= [[{:graph "urn:test:addons"} "Bearer tk-1"]] @seen) "asked once, with its token"))
      (testing "kept per head: the same head asks nobody again, a new one asks again"
        (addons/problems "urn:test:addons" 7 nil)
        (is (= 1 (count @seen)))
        (addons/problems "urn:test:addons" 8 nil)
        (is (= 2 (count @seen))))
      (testing "a node's problems: the node named in the question"
        (is (= ["step-1"] (map :node (addons/problems "urn:test:addons" 8 "step-1"))))
        (is (= {:graph "urn:test:addons" :node "step-1"} (first (last @seen)))))
      (testing "an add-on that is down answers nothing, at once the next time"
        (let [t0 (System/currentTimeMillis)]
          (addons/problems "urn:test:addons" 9 nil)
          (is (< (- (System/currentTimeMillis) t0) 1000) "not waited for again within its retry time")))
      (finally
        (reset! config/current before)
        (.stop s 0)))))

(deftest the-addons-setting-is-checked
  (is (= {"flow" {:url "https://flow.acme.com" :token "t"}}
         (:addons (config/build {:addons {"flow" {:url "https://flow.acme.com" :token "t"}}} {}))))
  (is (thrown? Exception (config/build {:addons {"flow" {:url "ftp://x"}}} {})))
  (is (= {"flow" {:url "http://localhost:9"}} (:addons (config/build {} {"ADDONS" "{\"flow\" {:url \"http://localhost:9\"}}"})))))

;; --- actions per type (E2) ------------------------------------------------------------

(defn- write! [gid & ops]
  (let [r (graphs/append! gid [{:ev/id (str (random-uuid)) :ev/ns gid :ev/actor "a-anna" :ev/ts (System/currentTimeMillis) :ev/type :change :ops (vec ops)}] nil)]
    (assert (nil? (:error r)) (pr-str r))
    r))

(deftest an-addons-actions-apply-where-declared
  (let [O "urn:test:actions:model" D "urn:test:actions:defs"
        seen (atom [])
        s (fake-addon seen (fn [_] [{:node "p4" :text "the table names no row" :severity "error"}
                                         {:node "p4" :text "a warning blocks nothing"}
                                         {:node "p1" :text "a warning blocks nothing"}]))
        before @config/current
        start {:id "start" :title {:en "Start" :ru "Начать"} :type "Runnable" :when "state = \"active\"" :form "case-type"
               :roles ["Advisor"] :requires [:no-gaps :released]}
        anna {:id "a-anna" :roles ["advisor"]}
        on (fn [id & [who]] (mapv :id (addons/actions D id (or who anna))))]
    (write! O [:graph-set {:ontology "ontology" :title "Processes"}]
            [:node-set "Runnable" {:kind :interface :title "Runnable"}]
            [:node-set "Process" {:title "Process" :properties {"fields" {"case-type" {"value" "type-ref"} "state" {"value" "text"}}}}]
            [:node-set "Application" {:title "Application" :properties {"fields" {"amount" {"value" "integer" "required" true}}}}]
            [:node-set "Step" {:title "Step"}]
            [:edge-set "Process" :implements "Runnable" {}]
            [:edge-set "Process" :starts-with "Step" {:label "starts with" :properties {"min" 1}}])
    (is (= 200 (first (versions/publish! O {:version "1.0.0"}))))
    (write! D [:graph-set {:ontology O :title "Definitions"}])
    (graphs/sync-settled! 15000)
    (write! D [:node-set "s1" {:kind :Step :title "S1"}]
            [:node-set "p1" {:kind :Process :title "P1" :properties {"case-type" "Application" "state" "active"}}]
            [:node-set "p2" {:kind :Process :title "P2" :properties {"case-type" "Application" "state" "draft"}}]
            [:node-set "p3" {:kind :Process :title "P3" :properties {"case-type" "Application" "state" "active"}}]
            [:node-set "p4" {:kind :Process :title "P4" :properties {"case-type" "Application" "state" "active"}}]
            [:edge-set "p1" :starts-with "s1" {}] [:edge-set "p2" :starts-with "s1" {}] [:edge-set "p4" :starts-with "s1" {}])
    (try
      (swap! config/current assoc
             :addons {"flow" {:url (str "http://127.0.0.1:" (.getPort (.getAddress s))) :edge "https://flow.test/edge/"
                              :actions [start {:id "look" :title "Look" :type "Step"}]}}
             :clients {"flow" {:ticket-key (apply str (repeat 40 "k"))}})
      (testing "not released: Start is absent; an action requiring nothing is there"
        (is (= [] (on "p1")))
        (is (= ["look"] (on "s1"))))
      (is (= "r1" (:version (second (versions/publish! D {})))))
      (testing "released, active, no gaps, the person an advisor: Start, its form the type its field names"
        (let [[a :as as] (addons/actions D "p1" anna)]
          (is (= 1 (count as)))
          (is (= {:addon "flow" :id "start" :label {:en "Start" :ru "Начать"} :url "https://flow.test/edge/action" :form "Application"}
                 (dissoc a :fields)))
          (is (= ["amount"] (mapv :name (:fields a))))))
      (testing "the condition, the gaps, an add-on's error (a warning blocks nothing), the roles"
        (is (= [] (on "p2")) "draft: its condition fails")
        (is (= [] (on "p3")) "starts with nothing: a link rule short of its min")
        (is (= [] (on "p4")) "the add-on names an error on it")
        (is (= [] (on "p1" {:id "a-bob" :roles ["clerk"]})) "not an advisor")
        (is (= [] (addons/actions D "p1" nil)) "nobody signed in"))
      (testing "no actions in config: what the add-on serves at GET /actions, asked once and kept"
        (swap! config/current update-in [:addons "flow"] dissoc :actions)
        (is (= [{:addon "flow" :id "where-is-it" :label {:en "Where is it"} :url "https://flow.test/edge/action"}]
               (addons/actions D "s1" anna)) "a declaration naming no type dropped")
        (addons/actions D "s1" anna)
        (is (= 1 (count (filter #(= :actions (first %)) @seen))) "kept, not asked again"))
      (testing "an add-on with no ticket key offers nothing: its actions could not be run"
        (swap! config/current assoc :clients {})
        (is (= [] (on "p1"))))
      (finally
        (reset! config/current before)
        (.stop s 0)))))

(deftest an-action-is-checked-as-declared
  (let [ok {:id "start" :title "Start" :type "flow/Process" :form "case-type" :requires [:no-gaps :released]}
        cfg (fn [a] (config/build {:addons {"flow" {:url "https://flow.acme.com" :edge "https://flow.acme.com/edge" :actions [a]}}} {}))]
    (is (= [ok] (get-in (cfg ok) [:addons "flow" :actions])))
    (is (some? (cfg (assoc ok :title {:en "Start" :ru "Начать"}))) "a title per language")
    (is (thrown? Exception (cfg (dissoc ok :type))))
    (is (thrown? Exception (cfg (assoc ok :requires [:everything]))))
    (is (thrown? Exception (config/build {:addons {"flow" {:url "https://flow.acme.com" :edge "ftp://x"}}} {})))))

(deftest a-problems-request-names-the-readers-language
  (let [seen (atom [])
        s (fake-addon seen (fn [_] []))
        before @config/current]
    (try
      (swap! config/current assoc :addons {"flow" {:url (str "http://127.0.0.1:" (.getPort (.getAddress s)))}})
      (addons/problems "urn:test:addons:lang" 1 nil "de")
      (addons/problems "urn:test:addons:lang" 1 nil "xx")
      (is (= [{:graph "urn:test:addons:lang" :locale "de"} {:graph "urn:test:addons:lang"}] (mapv first @seen))
          "ru, de or en sent along; another language not")
      (finally (reset! config/current before) (.stop s 0)))))

(deftest a-down-addons-declarations-are-asked-again-soon
  ;; the Docker walkthrough 2026-12-22: Flow not up yet at Loretile's start, its
  ;; empty answer was kept 60 s — «Start» absent for a minute
  (let [seen (atom [])
        s (fake-addon seen (fn [_] []))
        up {:url (str "http://127.0.0.1:" (.getPort (.getAddress s)))}
        down {:url (str "http://127.0.0.1:" (free-port))}
        before @config/current]
    (try
      (swap! config/current assoc :addons {"booting" down})
      (is (= [] (addons/declarations "booting" down)) "down: no actions")
      (is (addons/unknown?) "… said as not known, so the browser asks again")
      (is (= [] (addons/declarations "booting" up)) "kept a moment: not asked on every popup")
      (with-redefs [addons/unknown-ms 0]
        (is (= ["where-is-it"] (mapv :id (addons/declarations "booting" up))) "past `unknown-ms`: asked again, its actions"))
      (swap! config/current assoc :addons {"booting" up})
      (is (not (addons/unknown?)))
      (is (= ["where-is-it"] (mapv :id (addons/declarations "booting" up))))
      (is (= 1 (count (filter #(= :actions (first %)) @seen))) "a real answer kept")
      (finally (reset! config/current before) (.stop s 0)))))
