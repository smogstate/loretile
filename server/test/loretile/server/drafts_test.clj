(ns loretile.server.drafts-test
  "A wizard's drafts (loretile.server.drafts): kept per owner and target,
   another person's absent (404), gone after 30 days, through the door with
   sign-in off (who the body's author says)."
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.drafts :as drafts]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-drafts" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def vera {:id "a-vera" :name "Вера"})
(def anna {:id "a-anna" :name "Анна"})
(def target "type urn:test:drafts:fleet Service")

(defn- call [body]
  (let [out (ByteArrayOutputStream.) st (atom nil) h (doto (Headers.) (.add "Content-Type" "application/edn"))]
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] "POST") (getRequestURI [] (URI. "/api/drafts"))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (.getBytes (pr-str body) "UTF-8")))
                     (getResponseHeaders [] (Headers.)) (sendResponseHeaders [s _] (reset! st s))
                     (getResponseBody [] out) (close [])))
    [@st (edn/read-string (.toString out "UTF-8"))]))

(deftest a-draft-is-its-owners-alone-and-expires
  (let [d {:item {:kind :Service :title "Pay" :props {"tier" "critical"} :links {}} :page "owner"}]
    (testing "kept, read back whole by its owner"
      (is (= 200 (first (call {:op "put" :target target :draft d :author vera}))))
      (is (= d (:draft (second (call {:op "get" :target target :author vera}))))))
    (testing "another person: as if there were none"
      (is (= 404 (first (call {:op "get" :target target :author anna}))))
      (is (= 200 (first (call {:op "discard" :target target :author anna}))))
      (is (= d (:draft (second (call {:op "get" :target target :author vera})))) "and their discard took nothing of hers"))
    (testing "no one, no target: refused"
      (is (= 400 (first (call {:op "get" :target target}))))
      (is (= 400 (first (call {:op "get" :author vera})))))
    (testing "too big: refused"
      (is (= 413 (first (drafts/api vera {:op "put" :target "big" :draft (apply str (repeat (inc drafts/max-chars) "x"))})))))
    (testing "30 days unwritten: gone"
      (let [later (+ (System/currentTimeMillis) drafts/ttl-ms 1000)]
        (binding [drafts/*now* (constantly later)]
          (is (= 404 (first (drafts/api vera {:op "get" :target target}))))
          (drafts/api anna {:op "put" :target "other" :draft {}}))
        (is (= 404 (first (drafts/api vera {:op "get" :target target}))) "and deleted on the next write")))
    (testing "discarded"
      (drafts/api vera {:op "put" :target target :draft d})
      (is (= 200 (first (drafts/api vera {:op "discard" :target target}))))
      (is (= 404 (first (drafts/api vera {:op "get" :target target})))))))
