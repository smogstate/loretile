(ns loretile.server.llm-cap-test
  "The server's daily cap on AI model calls ([:llm :daily-tokens],
   loretile.server.llm-cap): counted per UTC day, refused past it, kept
   across a restart of the store, fresh on the next day — one count across
   every provider, broken down per provider. And the routes
   (loretile.server.llm-route): each task to its provider and model."
  (:require [clojure.data.json :as json]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.llm-cap :as cap]
            [loretile.server.llm-route :as route]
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
            (is (= {:used 200 :cap 1000 :resets "2026-12-23T00:00:00Z" :providers {"default" 200}} (cap/usage db)))))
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

(deftest one-cap-across-providers
  (let [f (doto (File/createTempFile "llm-cap" ".sqlite3") .deleteOnExit)
        was-cfg @config/current]
    (reset! config/current (config/build {:llm {:daily-tokens 1000
                                                :tasks {:chat {:provider "kimi" :model "k"} :default {:provider "anthropic" :model "a"}}}}
                                         {"LLM_KEYS" "{\"kimi\":\"k1\",\"anthropic\":\"a1\"}"}))
    (try
      (let [db (proj/open (.getPath f))]
        (cap/settle! db (cap/admit! db 400 "kimi") 300)
        (cap/settle! db (cap/admit! db 500 "anthropic") 500)
        (is (= {"kimi" 300 "anthropic" 500} (:providers (cap/usage db))) "each provider counted on its own")
        (is (= 800 (:used (cap/usage db))) "one count for all")
        (is (= {:refused "llm-daily-cap"} (cap/admit! db 201 "kimi")) "the cap holds across providers")
        (proj/close db))
      (finally (reset! config/current was-cfg)))))

(deftest a-task-is-routed-to-its-provider-and-model
  (testing "the single-provider keys are the provider \"default\" for every task"
    (let [llm (:llm (config/build {:llm {:url "http://gw/v1" :shape :anthropic :model "m" :token "t"}} {}))
          r (route/route llm "extract")]
      (is (= ["default" "m" "http://gw/v1" :anthropic :default] ((juxt :provider :model :url :shape :task) r)))
      (is (= ["default"] (route/providers-used llm)))
      (is (nil? (route/browser-tasks llm)) "one provider: nothing for Settings to show")))
  (let [cfg (config/build {:llm {:url "http://gw/v1" :model "legacy"
                                 :providers {"local" {:url "http://127.0.0.1:1/v1/chat/completions" :max-output 9000}
                                             :kimi {:native-tools false}}
                                 :tasks {:extract {:provider "anthropic" :model "a-1"}
                                         "chat" {:provider :kimi :model "k-1"}
                                         :summary {:provider "local" :model "l-1"}}}}
                          {"LLM_KEYS" "{\"anthropic\":\"sk-ant\",\"kimi\":\"sk-kimi\"}"
                           "LLM_PROVIDER_LOCAL_TOKEN" "sk-local"})
        llm (:llm cfg)]
    (testing "per task: the preset, the operator's entry over it, the key from LLM_KEYS"
      (let [a (route/route llm "extract")]
        (is (= ["anthropic" "a-1" "https://api.anthropic.com/v1/messages" :anthropic "x-api-key" "" "sk-ant"]
               ((juxt :provider :model :url :shape :auth-header :auth-prefix :token) a))))
      (let [k (route/route llm :chat)]
        (is (= ["kimi" "k-1" :openai-compat "Authorization" "Bearer " "sk-kimi" false]
               ((juxt :provider :model :shape :auth-header :auth-prefix :token :native-tools) k))))
      (is (= ["local" "l-1" 9000 "sk-local"] ((juxt :provider :model :max-output :token) (route/route llm "summary")))
          "LLM_PROVIDER_<NAME>_TOKEN"))
    (testing "an unknown task, or none, is :default — here the single-provider keys"
      (is (= ["default" "legacy" :default] ((juxt :provider :model :task) (route/route llm "no-such-task"))))
      (is (= "default" (:provider (route/route llm nil)))))
    (testing "the browser learns shapes and names, never a url or a key"
      (let [bt (route/browser-tasks llm)]
        (is (= {:shape :openai-compat :provider "kimi" :model "k-1" :native-tools false} (:chat bt)))
        (is (= :anthropic (get-in bt [:extract :shape])))
        (is (not (re-find #"sk-|https?://" (pr-str bt))))))
    (testing "an explicit :default task"
      (let [llm (:llm (config/build {:llm {:tasks {:default {:provider "openrouter" :model "o-1"}}}} {"LLM_KEYS" "{\"openrouter\":\"sk-or\"}"}))]
        (is (= ["openrouter" "o-1" "https://openrouter.ai/api/v1/chat/completions" "sk-or"]
               ((juxt :provider :model :url :token) (route/route llm "chat"))))))))

(deftest a-key-is-never-in-a-config-error
  (let [msg (fn [file env] (try (config/build file env) nil (catch Exception e (ex-message e))))]
    (testing "a task routed to a provider nothing declares"
      (let [m (msg {:llm {:tasks {:chat {:provider "nowhere" :model "x"}}}} {})]
        (is (re-find #"\[:llm :tasks :chat :provider\]" m))))
    (testing "a task's provider without its key fails at start, naming the provider"
      (let [m (msg {:llm {:tasks {:default {:provider "openrouter" :model "o"}}}} {"LLM_KEYS" "{\"kimi\":\"sk-secret-0\"}"})]
        (is (re-find #"provider openrouter .*has no key" m))
        (is (not (re-find #"sk-secret-0" m)))))
    (testing "a provider entry that does not fit names its path, not its token"
      (let [m (msg {:llm {:providers {"kimi" {:token "sk-secret-1" :shape :nope}}}} {})]
        (is (re-find #"\[:llm :providers\]" m))
        (is (not (re-find #"sk-secret-1" m)))))
    (testing "LLM_KEYS that is not a JSON object of strings"
      (let [m (msg {} {"LLM_KEYS" "{\"kimi\": sk-secret-2"})]
        (is (re-find #"LLM_KEYS" m))
        (is (not (re-find #"sk-secret-2" m)))))
    (testing "LLM_PROVIDERS from the environment, broken"
      (let [m (msg {} {"LLM_PROVIDERS" "{\"kimi\" {:token \"sk-secret-3\" :url 1}}"})]
        (is (not (re-find #"sk-secret-3" m)))))))

(deftest a-sitting-is-put-on-a-model-the-catalogue-lists
  (let [llm (:llm (config/build {:llm {:tasks {:chat {:provider "kimi" :model "k-1"} :default {:provider "anthropic" :model "a-1"}}}}
                                {"LLM_KEYS" "{\"kimi\":\"sk-kimi\",\"anthropic\":\"sk-ant\"}"}))
        listed {"anthropic" [{:id "a-1" :name "A One"} {:id "a-2" :name "A Two"}] "kimi" nil}
        cat (route/catalogue llm listed)]
    (testing "the providers' lists, the routed models first and offered even when a list cannot be read"
      (is (= [{:provider "anthropic" :model "a-1" :name "A One"} {:provider "anthropic" :model "a-2" :name "A Two"}
              {:provider "kimi" :model "k-1"}]
             (sort-by (juxt :provider :model) cat)))
      (is (= "https://api.anthropic.com/v1/models" (route/models-url (route/provider llm "anthropic"))))
      (is (= "https://api.moonshot.ai/v1/models" (route/models-url (route/provider llm "kimi")))))
    (testing "[:llm :choices] narrows it"
      (is (= ["a-2"] (map :model (route/catalogue (assoc llm :choices {:only "^anthropic/" :except "a-1"}) listed)))))
    (testing "a listed choice routes every task to it, with that provider's settings"
      (let [r (route/chosen llm "extract" {"provider" "anthropic" "model" "a-2"} cat)]
        (is (= ["anthropic" "a-2" :anthropic "sk-ant" :extract] ((juxt :provider :model :shape :token :task) r)))))
    (testing "an unlisted one is refused"
      (is (nil? (route/chosen llm "chat" {"provider" "anthropic" "model" "claude-anything"} cat)))
      (is (nil? (route/chosen llm "chat" {"provider" "nowhere" "model" "a-1"} cat))))
    (testing "the browser learns each provider's shape, never a url or a key"
      (let [bp (route/browser-providers llm)]
        (is (= :anthropic (get-in bp ["anthropic" :shape])))
        (is (= :openai-compat (get-in bp ["kimi" :shape])))
        (is (not (re-find #"sk-|https?://" (pr-str bp))))))))

(deftest the-gateway-routes-a-choice-and-refuses-an-unlisted-one
  (require 'loretile.server.main)
  (let [routed @(resolve 'loretile.server.main/routed)
        lists @(resolve 'loretile.server.main/model-lists)
        was-cfg @config/current was-lists @lists
        body #(String. ^bytes % "UTF-8")]
    (reset! config/current (config/build {:llm {:daily-tokens 1000 :tasks {:chat {:provider "kimi" :model "k-1"} :default {:provider "anthropic" :model "a-1"}}}}
                                         {"LLM_KEYS" "{\"kimi\":\"sk-kimi\",\"anthropic\":\"sk-ant\"}"}))
    (reset! lists {"anthropic" {:at (System/currentTimeMillis) :models [{:id "a-2"}]}
                   "kimi" {:at (System/currentTimeMillis) :models [{:id "k-2"}]}})
    (try
      (let [[r b] (routed (bytes-of {:task "extract" :choice {:provider "kimi" :model "k-2"} :messages []}))]
        (is (= ["kimi" "k-2"] ((juxt :provider :model) r)) "a listed choice is routed")
        (is (= {"model" "k-2" "messages" []} (json/read-str (body b))) "task and choice taken out, the model put in"))
      (is (= :loretile.server.main/refused (first (routed (bytes-of {:task "chat" :choice {:provider "kimi" :model "k-9"}}))))
          "an unlisted choice is refused (400)")
      (let [[r b] (routed (bytes-of {:task "chat" :messages []}))]
        (is (= ["kimi" "k-1"] ((juxt :provider :model) r)) "no choice: the per-task map")
        (is (= "k-1" (get (json/read-str (body b)) "model"))))
      (testing "the cap counts a chosen model's call against its provider, as every call"
        (let [f (doto (File/createTempFile "llm-cap" ".sqlite3") .deleteOnExit)
              db (proj/open (.getPath f))
              [r] (routed (bytes-of {:task "chat" :choice {:provider "anthropic" :model "a-2"}}))]
          (cap/settle! db (cap/admit! db 600 (:provider r)) 600)
          (is (= 600 (get-in (cap/usage db) [:providers "anthropic"])))
          (is (= {:refused "llm-daily-cap"} (cap/admit! db 401 "kimi")))
          (proj/close db)))
      (finally (reset! config/current was-cfg) (reset! lists was-lists)))))
