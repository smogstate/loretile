(ns loretile.server.main-test
  "The doors of loretile.server.main that need no running server."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.main :as main])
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
