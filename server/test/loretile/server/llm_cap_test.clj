(ns loretile.server.llm-cap-test
  "The server's daily cap on AI model calls ([:llm :daily-tokens],
   loretile.server.llm-cap): counted per UTC day, refused past it, kept
   across a restart of the store, fresh on the next day — one count across
   every provider, broken down per provider. And the routes
   (loretile.server.llm-route): each task to its provider and model. And the
   server's own call (main/model-ask!), against a fake gateway."
  (:require [clojure.data.json :as json]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.llm-cap :as cap]
            [loretile.server.llm-route :as route]
            [loretile.server.projection :as proj]
            [loretile.tool-specs :as specs])
  (:import (com.sun.net.httpserver Headers HttpExchange HttpHandler HttpServer)
           (java.io ByteArrayInputStream ByteArrayOutputStream File)
           (java.net InetSocketAddress)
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
          (is (= 650 (cap/used req (bytes-of {:usage {:input_tokens 600 :output_tokens 50}}) 200)))
          (is (= 70 (cap/used req (bytes-of {:usage {:prompt_tokens 60 :completion_tokens 10}}) 200)))
          (is (= (quot (+ (alength req) 5 2) 3) (cap/used req (.getBytes "nope!") 200)))
          (is (every? #(= 0 (cap/used req (bytes-of {:error "busy"}) %)) [400 401 403 404 429 500 502 503 529]) "refused, nothing billed: nothing counted")
          (is (= 40 (cap/used req (bytes-of {:error "cut" :usage {:input_tokens 40}}) 500)) "an error that says what it cost")
          (is (every? #(nil? (cap/used req (.getBytes "timed out") %)) [408 504]) "a gateway that gave up waiting: not known"))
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

(deftest one-failed-read-of-a-list-keeps-the-last-good-one
  (require 'loretile.server.main)
  (let [routed @(resolve 'loretile.server.main/routed) lists @(resolve 'loretile.server.main/model-lists)
        was-cfg @config/current was-lists @lists
        minutes-ago #(- (System/currentTimeMillis) (* 60000 %))
        reads (atom 0) answer (atom nil)
        on #(first (routed (bytes-of {:task "chat" :choice {:provider "kimi" :model %} :messages []})))]
    (reset! config/current (config/build {:llm {:tasks {:default {:provider "kimi" :model "k-1"}}}} {"LLM_KEYS" "{\"kimi\":\"sk-kimi\"}"}))
    (try
      (with-redefs-fn {(resolve 'loretile.server.main/read-model-list) (fn [_ _] (swap! reads inc) @answer)}
        (fn []
          (reset! lists {"kimi" {:at (minutes-ago 61) :models [{:id "k-1"} {:id "k-2"}]}})
          (is (= "k-2" (:model (on "k-2"))) "the hourly read failed: a conversation stays on the model it was put on")
          (is (= "k-2" (:model (on "k-2"))))
          (is (= 1 @reads) "not asked again at once")
          (swap! lists assoc-in ["kimi" :at] (minutes-ago 3))
          (reset! answer [{:id "k-1"}])
          (is (= :loretile.server.main/refused (on "k-2")) "asked again after two minutes: what the provider says now")
          (is (= 2 @reads))
          (reset! lists {})
          (reset! answer nil)
          (is (= :loretile.server.main/refused (on "k-2")) "never read: nothing to go by")))
      (finally (reset! config/current was-cfg) (reset! lists was-lists)))))

(deftest a-browsers-embeddings-are-inside-the-embedders-cap
  (require 'loretile.server.main)
  (let [was-cfg @config/current seen (atom []) status (atom 200)
        db (proj/open (.getPath (doto (File/createTempFile "embed-cap" ".sqlite3") .deleteOnExit)))
        srv (doto (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)
              (.createContext "/" (reify HttpHandler
                                    (handle [_ ex]
                                      (let [b (json/read-str (String. (.readAllBytes (.getRequestBody ex)) "UTF-8"))
                                            out (bytes-of {:data (map-indexed (fn [i _] {:index i :embedding [i 1]}) (get b "input"))})]
                                        (swap! seen conj b)
                                        (.sendResponseHeaders ex @status (alength out))
                                        (.write (.getResponseBody ex) out)
                                        (.close ex)))))
              .start)
        ask (fn [m] (let [st (atom nil) out (ByteArrayOutputStream.)]
                      ((resolve 'loretile.server.main/embed!)
                       (proxy [HttpExchange] []
                         (getRequestMethod [] "POST") (getRequestHeaders [] (Headers.))
                         (getRequestBody [] (ByteArrayInputStream. (bytes-of m)))
                         (getResponseHeaders [] (Headers.)) (sendResponseHeaders [s _] (reset! st s))
                         (getResponseBody [] out) (close [])))
                      [@st (try (json/read-str (.toString out "UTF-8") :key-fn keyword) (catch Exception _ nil))]))
        spent #(proj/spent db (str (java.time.LocalDate/now java.time.ZoneOffset/UTC)))]
    (reset! config/current (config/build {:llm {:embed-url (str "http://127.0.0.1:" (.getPort (.getAddress srv)) "/v1/embeddings")
                                                :embed-model "emb-1" :embed-daily-tokens 100 :token "t"}} {}))
    (try
      (with-redefs-fn {(resolve 'loretile.server.main/llm-db) (constantly db)}
        (fn []
          (let [[st body] (ask {:model "emb-1" :input ["один" "два"]})]
            (is (= [200 "emb-1" [[0 1] [1 1]]] [st (:model body) (map :embedding (:data body))])))
          (is (= 200 (first (ask {:model "the-dearest-one" :input "x"}))))
          (is (= ["emb-1" "emb-1"] (map #(get % "model") @seen)) "the operator's model, whatever the caller names")
          (let [was (spent)]
            (is (pos? was) "counted against the embedder's day")
            (reset! status 503)
            (is (thrown? Exception (ask {:model "emb-1" :input "y"})))
            (is (= was (spent)) "a refusal costs nothing")
            (reset! status 200)
            (is (= [429 {:error "embed-daily-cap"}] (ask {:model "emb-1" :input (apply str (repeat 500 "ы"))})) "past the cap: refused")
            (is (= 3 (count @seen)) "and never sent"))
          (is (= 400 (first (ask {:model "emb-1" :input [1 2]}))))))
      (finally (.stop srv 0) (proj/close db) (reset! config/current was-cfg)))))

(deftest the-servers-own-call-speaks-both-shapes-inside-the-cap
  (require 'loretile.server.main)
  (let [ask! @(resolve 'loretile.server.main/model-ask!)
        lists @(resolve 'loretile.server.main/model-lists)
        was-cfg @config/current was-lists @lists
        db (proj/open (.getPath (doto (File/createTempFile "llm-cap" ".sqlite3") .deleteOnExit)))
        seen (atom []) script (atom nil)
        ;; a fake gateway: it answers `script` ([status body]; ::hangs-up: the connection closed, no answer)
        srv (doto (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)
              (.createContext "/" (reify HttpHandler
                                    (handle [_ ex]
                                      (let [raw (.readAllBytes (.getRequestBody ex)) h #(.getFirst (.getRequestHeaders ex) %)]
                                        (swap! seen conj {:path (str (.getRequestURI ex)) :size (alength raw) :body (json/read-str (String. raw "UTF-8"))
                                                          :task (h "X-Loretile-Task") :key (or (h "x-api-key") (h "Authorization"))})
                                        (when-not (= ::hangs-up @script)
                                          (let [[status m] @script out (bytes-of m)]
                                            (.sendResponseHeaders ex status (alength out))
                                            (.write (.getResponseBody ex) out)))
                                        (.close ex)))))
              .start)
        url #(str "http://127.0.0.1:" (.getPort (.getAddress srv)) %)
        used #(:used (cap/usage db))
        call (fn [answer req] (reset! script answer) (reset! seen []) (let [was (used) r (ask! req)] [(dissoc r :ms) (first @seen) (- (used) was)]))
        est #(quot (+ % 2) 3)]
    (reset! config/current (config/build {:llm {:daily-tokens 100000 :name-task true
                                                :providers {"ant" {:url (url "/v1/messages") :shape :anthropic :auth-header "x-api-key" :auth-prefix "" :token "ka"}
                                                            "oai" {:url (url "/v1/chat/completions") :token "ko"}}
                                                :tasks {:chat {:provider "ant" :model "a-1"} :default {:provider "oai" :model "o-1"}}}} {}))
    (reset! lists {"ant" {:at (System/currentTimeMillis) :models [{:id "a-2"}]} "oai" {:at (System/currentTimeMillis) :models nil}})
    (try
      (with-redefs-fn {(resolve 'loretile.server.main/llm-db) (constantly db)}
        (fn []
          (testing "one user text, OpenAI's shape: the answer is settled to its usage; the task asked for is named to a gateway that wants it"
            (let [[r sent spent] (call [200 {:model "o-1-2026" :choices [{:message {:content "да"}}] :usage {:prompt_tokens 10 :completion_tokens 5}}]
                                       {:task :extract :system "s" :user "ю" :max-tokens 100})]
              (is (= {:text "да" :calls [] :model "o-1-2026" :tokens-in 10 :tokens-out 5} r))
              (is (= {"messages" [{"role" "system" "content" "s"} {"role" "user" "content" "ю"}] "max_tokens" 100 "model" "o-1"} (:body sent)))
              (is (= ["/v1/chat/completions" "extract" "Bearer ko" 15] [(:path sent) (:task sent) (:key sent) spent]))))
          (testing "turns and tools, Anthropic's shape: the calls come back"
            (let [[r sent spent] (call [200 {:content [{:type "text" :text "Смотрю."} {:type "tool_use" :id "c2" :name "open-node" :input {:id "b"}}] :usage {:input_tokens 40 :output_tokens 9}}]
                                       {:task :chat :system "s" :max-tokens 50 :tools [(specs/specs "open-node")]
                                        :turns [{:role :user :text "u"} {:role :assistant :text "" :calls [{:id "c1" :name "open-node" :args {:id "a"}}]}
                                                {:role :results :results [{:id "c1" :result "нет такого"}]}]})]
              (is (= {:text "Смотрю." :calls [{:id "c2" :name "open-node" :args {:id "b"}}] :model "a-1" :tokens-in 40 :tokens-out 9} r))
              (is (= [{"role" "user" "content" "u"} {"role" "assistant" "content" [{"type" "tool_use" "id" "c1" "name" "open-node" "input" {"id" "a"}}]}
                      {"role" "user" "content" [{"type" "tool_result" "tool_use_id" "c1" "content" "нет такого"}]}]
                     (get (:body sent) "messages")))
              (is (= ["open-node" false ["id"]] ((juxt #(get % "name") #(get-in % ["input_schema" "additionalProperties"]) #(get-in % ["input_schema" "required"]))
                                                 (get-in sent [:body "tools" 0]))))
              (is (= ["chat" "ka" 49] [(:task sent) (:key sent) spent]))))
          (testing "a call sent that is never answered keeps its worst case"
            (let [[r sent spent] (call ::hangs-up {:task :chat :system "s" :user "u" :max-tokens 700})]
              (is (= {:error "llm-unreachable"} r))
              (is (= (+ 700 (est (:size sent))) spent))))
          (testing "a provider that refuses uses up nothing (2026-12-25: 18 refused calls closed the day for everyone); a gateway that gave up waiting may have been billed"
            (doseq [status [429 401 403 404 500 503 529]]
              (let [[r sent spent] (call [status {:error "busy"}] {:system "s" :user "u" :max-tokens 700})]
                (is (= [{:error "llm-failed" :status status} "default" 0] [r (:task sent) spent]))))
            (let [[_ sent spent] (call [504 {:error "timeout"}] {:system "s" :user "u" :max-tokens 700})]
              (is (= (+ 700 (est (:size sent))) spent))))
          (testing "a connection never made, or no token: nothing was sent, nothing counted"
            (swap! config/current assoc-in [:llm :providers "gone"] {:url "http://127.0.0.1:9/v1/chat/completions" :token "kg"})
            (swap! config/current assoc-in [:llm :tasks :summary] {:provider "gone" :model "g-1"})
            (is (= [{:error "llm-unreachable"} nil 0] (call [200 {}] {:task :summary :system "s" :user "u" :max-tokens 700})))
            (with-redefs-fn {(resolve 'loretile.server.main/route-token) (fn [_] (throw (java.net.http.HttpTimeoutException. "the token's own server")))}
              #(is (= [{:error "llm-unreachable"} nil 0] (call [200 {}] {:system "s" :user "u" :max-tokens 700})))))
          (testing "a token refused, and its next one not to be had: the call that was answered 401 cost nothing"
            (let [settling @(resolve 'loretile.server.main/settling) was (used) n (atom 0)
                  held (cap/admit! db 500 "oai")
                  ask (fn [send!] (send! "old") (throw (java.io.IOException. "no new token")))]
              (is (thrown? java.io.IOException (settling held (byte-array 0) (fn [_] (swap! n inc)) ask)))
              (is (= [1 was] [@n (used)]))))
          (testing "letters are sent as they are: a Russian text is held at its size, not at five times it"
            (let [[_ sent] (call [200 {:choices [{:message {:content "."}}]}] {:system "" :user (apply str (repeat 3000 "ю")) :max-tokens 10})]
              (is (< 6000 (:size sent) 6400))))
          (testing "a reply holding neither text nor call is unreadable, an empty text is an answer"
            (is (= {:error "llm-unreadable" :status 200} (first (call [200 {:choices [{:message {:content nil}}]}] {:system "s" :user "u"}))
                   (first (call [200 {:content []}] {:task :chat :system "s" :user "u"}))))
            (is (= "" (:text (first (call [200 {:choices [{:message {:content ""}}]}] {:system "s" :user "u"}))))))
          (testing "a sitting's choice: a listed one is taken, any other refused and nothing sent"
            (let [[_ sent] (call [200 {:content [{:type "text" :text "."}]}] {:task :extract :system "s" :user "u" :choice {:provider "ant" :model "a-2"}})]
              (is (= ["/v1/messages" "a-2" "extract"] [(:path sent) (get (:body sent) "model") (:task sent)])))
            (is (= [{:error "llm-choice-not-offered" :status 400} nil 0] (call [200 {}] {:task :chat :system "s" :user "u" :choice {:provider "ant" :model "a-9"}}))))
          (testing "no provider is told our task, unless the operator says so"
            (is (false? (get-in (config/build {} {}) [:llm :name-task])))
            (swap! config/current assoc-in [:llm :name-task] false)
            (let [[r sent] (call [200 {:content [{:type "text" :text "."}]}] {:task :chat :system "s" :user "u"})]
              (is (= ["." "/v1/messages" nil] [(:text r) (:path sent) (:task sent)]))))
          (testing "past the cap nothing is sent"
            (is (= [{:error "llm-daily-cap"} nil 0] (call [200 {}] {:task :chat :system "s" :user "u" :max-tokens 200000}))))))
      (finally (.stop srv 0) (proj/close db) (reset! config/current was-cfg) (reset! lists was-lists)))))
