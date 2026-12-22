(ns loretile.server.addons-test
  "An add-on's problems shown as gaps (wiki/Flow.md § 14, E13;
   loretile.server.addons): a tiny fake add-on answers POST /problems; the core
   asks it with its token, keeps the answer per graph head, marks each
   problem with the add-on's name, and an add-on that is down answers nothing
   — quickly, and quietly."
  (:require [clojure.data.json :as json]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.addons :as addons]
            [loretile.server.config :as config])
  (:import (com.sun.net.httpserver HttpHandler HttpServer)
           (java.net InetSocketAddress ServerSocket)))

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
