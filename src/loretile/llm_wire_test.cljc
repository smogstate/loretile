(ns loretile.llm-wire-test
  "An AI model call's body and reply in both providers' shapes
   (loretile.llm-wire), on the same fixtures in the browser's build
   (`npm test`) and on the server (`make test-server`)."
  (:require #?(:clj [clojure.data.json :as json])
            [clojure.test :refer [deftest is testing]]
            [loretile.llm-wire :as w]))

(defn- sent
  "`body` as it leaves: through JSON, string keys."
  [body]
  #?(:cljs (js->clj (js/JSON.parse (js/JSON.stringify (clj->js body))))
     :clj (json/read-str (json/write-str body))))

(defn- reply
  "A provider's JSON as both sides read it: keyword keys."
  [m]
  #?(:cljs (js->clj (js/JSON.parse (js/JSON.stringify (clj->js m))) :keywordize-keys true)
     :clj (json/read-str (json/write-str m) :key-fn keyword)))

(def turns
  "A round of two calls — one beside words, one with no arguments — and their answers."
  [{:role :user :text "есть ли «a/b»?"}
   {:role :assistant :text "Смотрю." :calls [{:id "c1" :name "search-nodes" :args {:query "a/b" :reviewed true}} {:id "c2" :name "check-model" :args nil}]}
   {:role :results :results [{:id "c1" :result "a — «A»"} {:id "c2" :result nil}]}
   {:role :assistant :text "" :calls [{:id "c3" :name "open-node" :args {:id "a"}}]}
   {:role :results :results [{:id "c3" :result "definition: …"}]}])

(def tools
  [{:name "search-nodes" :doc "Find nodes" :input {:type "object" :additionalProperties false :properties {"query" {:type "string"}} :required ["query"]}}])

(def input {"type" "object" "additionalProperties" false "properties" {"query" {"type" "string"}} "required" ["query"]})

(deftest a-conversation-in-anthropics-shape
  (is (= {"system" "Ты — ассистент."
          "messages" [{"role" "user" "content" "есть ли «a/b»?"}
                      {"role" "assistant" "content" [{"type" "text" "text" "Смотрю."}
                                                     {"type" "tool_use" "id" "c1" "name" "search-nodes" "input" {"query" "a/b" "reviewed" true}}
                                                     {"type" "tool_use" "id" "c2" "name" "check-model" "input" {}}]}
                      {"role" "user" "content" [{"type" "tool_result" "tool_use_id" "c1" "content" "a — «A»"}
                                                {"type" "tool_result" "tool_use_id" "c2" "content" ""}]}
                      {"role" "assistant" "content" [{"type" "tool_use" "id" "c3" "name" "open-node" "input" {"id" "a"}}]}
                      {"role" "user" "content" [{"type" "tool_result" "tool_use_id" "c3" "content" "definition: …"}]}]
          "tools" [{"name" "search-nodes" "description" "Find nodes" "input_schema" input}]}
         (sent (w/wire :anthropic "Ты — ассистент." turns tools))))
  (is (= {"system" "s" "messages" [{"role" "user" "content" "u"}]} (sent (w/wire :anthropic "s" [{:role :user :text "u"}] nil)))
      "no tools: none named"))

(deftest a-conversation-in-openais-shape
  (is (= {"messages" [{"role" "system" "content" "Ты — ассистент."}
                      {"role" "user" "content" "есть ли «a/b»?"}
                      {"role" "assistant" "content" "Смотрю."
                       "tool_calls" [{"id" "c1" "type" "function" "function" {"name" "search-nodes" "arguments" "{\"query\":\"a/b\",\"reviewed\":true}"}}
                                     {"id" "c2" "type" "function" "function" {"name" "check-model" "arguments" "{}"}}]}
                      {"role" "tool" "tool_call_id" "c1" "content" "a — «A»"}
                      {"role" "tool" "tool_call_id" "c2" "content" ""}
                      {"role" "assistant" "content" nil
                       "tool_calls" [{"id" "c3" "type" "function" "function" {"name" "open-node" "arguments" "{\"id\":\"a\"}"}}]}
                      {"role" "tool" "tool_call_id" "c3" "content" "definition: …"}]
          "tools" [{"type" "function" "function" {"name" "search-nodes" "description" "Find nodes" "parameters" input}}]}
         (sent (w/wire :openai-compat "Ты — ассистент." turns tools))))
  (is (= {"messages" [{"role" "system" "content" "s"} {"role" "user" "content" "u"}]} (sent (w/wire :openai-compat "s" [{:role :user :text "u"}] nil)))))

(deftest a-reply-in-either-shape-reads-the-same
  (let [said {:text "Смотрю." :calls [{:id "c1" :name "search-nodes" :args {:query "a/b"}} {:id "c2" :name "check-model" :args {}}]}]
    (is (= said (w/answer :anthropic (reply {:content [{:type "thinking" :thinking "…"} {:type "text" :text "Смо"} {:type "text" :text "трю."}
                                                       {:type "tool_use" :id "c1" :name "search-nodes" :input {:query "a/b"}}
                                                       {:type "tool_use" :id "c2" :name "check-model"}]}))))
    (is (= said (w/answer :openai-compat (reply {:choices [{:message {:content "Смотрю."
                                                                      :tool_calls [{:id "c1" :function {:name "search-nodes" :arguments "{\"query\":\"a/b\"}"}}
                                                                                   {:id "c2" :function {:name "check-model" :arguments ""}}]}}]})))
        "arguments that are not JSON read as none"))
    (testing "an answer without calls; a reply with nothing in it"
      (is (= {:text "Да." :calls []} (w/answer :anthropic (reply {:content [{:type "text" :text "Да."}]}))
             (w/answer :openai-compat (reply {:choices [{:message {:content "Да."}}]}))))
      (is (= {:text "" :calls []} (w/answer :anthropic nil) (w/answer :openai-compat nil)
             (w/answer :openai-compat (reply {:choices [{:message {:content nil}}]}))))))

(deftest neighbours-of-one-role-join
  (is (= [{:role :user :text "a\n\nb"} {:role :assistant :text "c"} {:role :user :text "d"}]
         (w/joined [{:role :user :text "a"} {:role :user :text "b"} {:role :assistant :text "c"} {:role :user :text "d"}])))
  (testing "a round of calls and its results stay as they are"
    (let [ts [{:role :assistant :text "x"} {:role :assistant :text "" :calls [{:id "1"}]} {:role :assistant :text "y"}
              {:role :results :results [{:id "1"}]} {:role :results :results [{:id "2"}]}]]
      (is (= ts (w/joined ts))))))

(deftest three-characters-a-token
  (is (= [0 1 1 2 2] [(w/estimate) (w/estimate "abc") (w/estimate "a" nil "b") (w/estimate "abcd") (w/estimate "ab" "cd")])))
