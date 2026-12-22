(ns loretile.server.llm-cap-test
  "The server's daily cap on AI model calls ([:llm :daily-tokens],
   loretile.server.llm-cap): counted per UTC day, refused past it, kept
   across a restart of the store, fresh on the next day."
  (:require [clojure.data.json :as json]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.llm-cap :as cap]
            [loretile.server.projection :as proj])
  (:import (java.io File)
           (java.time Instant)))

(defn- bytes-of [m] (.getBytes ^String (json/write-str m) "UTF-8"))

(deftest a-day-is-counted-capped-kept-and-renewed
  (let [f (doto (File/createTempFile "llm-cap" ".sqlite3") .deleteOnExit)
        was-cfg @config/current was-clock @cap/clock
        now (atom (Instant/parse "2026-12-22T23:59:00Z"))]
    (reset! cap/clock #(deref now))
    (swap! config/current assoc-in [:llm :daily-tokens] 1000)
    (try
      (let [db (proj/open (.getPath f))
            req (bytes-of {:model "m" :max_tokens 300 :messages [{:role "user" :content "hi"}]})]
        (testing "the worst case is the request's size plus its max_tokens"
          (is (= (+ 300 (quot (+ (alength req) 2) 3)) (cap/worst req))))
        (testing "counted from the provider's usage (Anthropic and OpenAI), else from the sizes"
          (is (= 650 (cap/used req (bytes-of {:usage {:input_tokens 600 :output_tokens 50}}))))
          (is (= 70 (cap/used req (bytes-of {:usage {:prompt_tokens 60 :completion_tokens 10}}))))
          (is (= (quot (+ (alength req) 5 2) 3) (cap/used req (.getBytes "nope!")))))
        (testing "a call is held at its worst case and settled to what it cost"
          (let [h (cap/admit! db 500)]
            (is (= 500 (:held h)))
            (is (= 500 (:used (cap/usage db))))
            (cap/settle! db h 200)
            (is (= {:used 200 :cap 1000 :resets "2026-12-23T00:00:00Z"} (cap/usage db)))))
        (testing "a call whose worst case would cross the cap is refused, nothing counted"
          (is (= {:refused "llm-daily-cap"} (cap/admit! db 801)))
          (is (= 200 (:used (cap/usage db))))
          (is (:day (cap/admit! db 800)))
          (is (= {:refused "llm-daily-cap"} (cap/admit! db 1))))
        (proj/close db))
      (testing "a restart of the store keeps the day's count"
        (let [db (proj/open (.getPath f))]
          (is (= 1000 (:used (cap/usage db))))
          (is (:refused (cap/admit! db 1)))
          (testing "the next UTC day starts afresh"
            (reset! now (Instant/parse "2026-12-23T00:00:01Z"))
            (is (= 0 (:used (cap/usage db))))
            (is (:day (cap/admit! db 900))))
          (testing "a count that cannot be read refuses (fails closed) while a cap is set"
            (proj/close db)
            (is (= {:refused "llm-cap-unreadable"} (cap/admit! db 1)))
            (swap! config/current assoc-in [:llm :daily-tokens] nil)
            (is (nil? (:refused (cap/admit! db 1))) "no cap: nothing refused"))))
      (finally (reset! config/current was-cfg) (reset! cap/clock was-clock)))))
