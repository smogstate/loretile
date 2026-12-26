(ns loretile.server.conversations-test
  "Conversations (loretile.server.conversations): started on a node, a link
   and the graph, replied to, resolved and reopened; the filters and counts;
   @mentions and the people to mention; expert questions migrated once; the
   view step; the read tools; a deleted graph takes its conversations; the
   search index kept current, searched by words and meaning, scoped by a
   view's nodes, backfilled once."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.conversation-store :as cstore]
            [loretile.server.conversations :as conv]
            [loretile.server.embedder :as embedder]
            [loretile.server.graphs :as graphs]
            [loretile.graph-store :as gs]
            [loretile.server.mcp :as mcp]
            [loretile.server.projection :as proj]
            [loretile.server.scenes :as scenes]
            [loretile.server.test-model :as tm])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-conv" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- e [gid id & ops] {:ev/id id :ev/ns gid :ev/actor "a-anna" :ev/ts 1792540800000 :ev/type :change :ops (vec ops)})
(defn- topic [id] [:node-set id {:title (str "Тема " id) :kind :Concept}])

(def g "urn:test:conv:g")
(defonce g-made
  (graphs/append! g [(apply e g "c1" (concat [tm/bind [:graph-set {:title "Беседы"}] [:graph-set {:authors {"a-anna" "Анна"}}]]
                                             (map topic ["a" "b" "c"]) [[:edge-set "b" :requires "a" {}]]))]
                  0))

(def anna {:id "a-anna" :name "Анна"})
(def boris {:id "a-boris" :name "Борис"})
(defn- ok [[status body]] (is (= 200 status) (pr-str body)) body)

(deftest a-conversation-is-started-answered-resolved-and-reopened
  (is (= 1 (:seq g-made)) (pr-str g-made))
  (let [c (ok (conv/start! g {:target {:kind "node" :id "a"} :text "Кто владелец?" :author anna}))]
    (is (= {:kind "node" :id "a"} (:target c)))
    (is (= "open" (:status c)))
    (is (= [["a-anna" "Анна" "Кто владелец?"]] (map (juxt :author :name :text) (:messages c))))
    (let [c (ok (conv/post! g {:id (:id c) :text "  Команда платежей, @Анна " :author boris :mentions ["a-anna"]}))]
      (is (= ["Команда платежей, @Анна"] (map :text (rest (:messages c)))) "trimmed, after the first")
      (is (= ["a-anna"] (:mentions (second (:messages c))))))
    (let [c (ok (conv/resolve! g {:id (:id c) :author anna :note "записано" :change "ev-1"}))]
      (is (= "resolved" (:status c)))
      (is (= {:by "a-anna" :name "Анна" :note "записано" :change "ev-1"} (dissoc (:resolved c) :at))))
    (is (= "open" (:status (ok (conv/reopen! g {:id (:id c) :author boris})))))
    (is (nil? (:resolved (conv/one g (:id c)))))
    (testing "refused"
      (is (= 400 (first (conv/start! g {:target {:kind "node" :id "nope"} :text "?" :author anna}))) "no such node")
      (is (= 400 (first (conv/start! g {:target {:kind "spaceship"} :text "?" :author anna}))))
      (is (= 400 (first (conv/start! g {:target {:kind "node" :id "a"} :text "  " :author anna}))) "nothing said")
      (is (= 400 (first (conv/post! g {:id (:id c) :text (apply str (repeat 4001 "x")) :author anna}))) "too long")
      (is (= 400 (first (conv/post! g {:id (:id c) :text "x" :author {:name "без id"}}))) "an author has an id")
      (is (= 404 (first (conv/post! g {:id "nope" :text "x" :author anna}))))
      (is (= 404 (first (conv/start! "urn:test:conv:none" {:target {:kind "graph"} :text "x" :author anna}))))
      (is (= 400 (first (conv/api g {:op "fly"})))))))

(deftest links-the-graph-and-filters
  (let [edge (ok (conv/start! g {:target {:kind "edge" :from "b" :type "requires" :to "a"} :text "Точно требует?" :author boris}))
        whole (ok (conv/start! g {:target {:kind "graph"} :text "Граф о платежах?" :author anna :mentions ["a-boris"]}))
        about #(:title (conv/fetch g (:id %)))]
    (is (str/starts-with? (about edge) "Тема b → ") "a link in words")
    (is (str/ends-with? (about edge) " → Тема a"))
    (is (= "Беседы" (about whole)) "the graph by its title")
    (is (= 400 (first (conv/start! g {:target {:kind "edge" :from "a" :type "requires" :to "b"} :text "?" :author anna}))) "no such link")
    (let [ids #(set (map :id (:conversations (conv/listed (assoc % :graph g)))))]
      (is (= #{(:id edge)} (ids {:target {:kind "edge" :from "b" :type "requires" :to "a"}})))
      (is (contains? (ids {:node "a"}) (:id edge)) "a node's: its links' too")
      (is (contains? (ids {:mine "a-boris"}) (:id edge)) "mine: started")
      (is (not (contains? (ids {:mine "a-boris"}) (:id whole))))
      (is (= #{(:id whole)} (ids {:mentioned "a-boris"})) "mentioned")
      (is (contains? (ids {:q "ПЛАТЕЖАХ"}) (:id whole)) "words, any case")
      (is (not (contains? (ids {:q "платежах" :status "resolved"}) (:id whole))))
      (ok (conv/post! g {:id (:id whole) :text "Да" :author boris}))
      (is (contains? (ids {:mine "a-boris"}) (:id whole)) "mine: wrote in it"))
    (let [{:keys [counts conversations]} (conv/listed {:graph g :status "open"})]
      (is (= (:open counts) (count conversations)))
      (is (every? #(= "open" (:status %)) conversations)))
    (is (some #{(:id whole)} (map :id (:conversations (conv/listed {:mentioned "a-boris"})))) "across every graph")
    (is (= [{:id "a-anna" :name "Анна"} {:id "a-boris" :name "Борис"}] (filter (comp #{"a-anna" "a-boris"} :id) (conv/people g))) "who can be mentioned")
    (is (not-any? #(= "assistant" (:id %)) (conv/people g)))))

(deftest the-assistant-answers-proposes-and-a-person-decides
  (let [c (ok (conv/start! g {:target {:kind "node" :id "b"} :text "@assistant, связь не в ту сторону?" :author anna}))
        card {:id "k1" :kind "unlink" :from "b" :type "requires" :to "a" :why "наоборот"}
        c (ok (conv/post! g {:id (:id c) :text "Да, наоборот." :author anna :ai true :cards [card {:id "k2" :kind "link" :from "a" :type "requires" :to "b"}]}))
        m (peek (:messages c))]
    (is (= ["assistant" "AI"] ((juxt :author :name) m)) "asked by Анна, said by the assistant")
    (is (= [card] (take 1 (:cards m))) "its cards stored with the message")
    (is (= 400 (first (conv/post! g {:id (:id c) :text "x" :author anna :cards [card]}))) "cards are the assistant's only")
    (is (= 400 (first (conv/post! g {:id (:id c) :text "x" :author anna :ai true :cards [{:id "k" :kind "fly"}]}))))
    ;; what JSON cannot say, or SQLite not read: one such card and nobody's KPIs were read
    (doseq [x [(nth (iterate vector 1) 21) ##NaN ##Inf {:deep [##-Inf]} {1 "a number for a name"} 'sym #{1}]]
      (is (= 400 (first (conv/post! g {:id (:id c) :text "x" :author anna :ai true :cards [(assoc card :x x)]}))) (pr-str x))
      (is (= 400 (first (conv/start! g {:target {:kind "graph"} :text "x" :author anna :ai true :cards [(assoc card :x x)]}))) (pr-str x)))
    (let [c (ok (conv/decide! g {:id (:id c) :message (:id m) :card "k1" :status "accepted" :change "ev-9" :author boris :text "Принято: убрать связь"}))
          d (first (:cards (first (filter #(= (:id m) (:id %)) (:messages c)))))]
      (is (= {:status "accepted" :by "a-boris" :name "Борис" :change "ev-9"} (select-keys d [:status :by :name :change])) "decided by who accepted")
      (is (= ["a-boris" "Принято: убрать связь"] ((juxt :author :text) (peek (:messages c)))) "the note, said by them")
      (is (= "open" (:status c)) "deciding never resolves"))
    (let [[st body] (conv/decide! g {:id (:id c) :message (:id m) :card "k1" :status "discarded" :author anna :text "x"})]
      (is (= 409 st) "decided once")
      (is (= {:decided "accepted" :by-name "Борис"} (select-keys body [:decided :by-name])) "the refusal says who decided it"))
    (testing "an accept the graph refused gives the card back: undecided, its note gone — only the claim's own"
      (let [n (count (:messages (conv/one g (:id c))))
            _ (ok (conv/decide! g {:id (:id c) :message (:id m) :card "k2" :status "accepted" :change "ev-10" :author anna :text "Принято: связь"}))]
        (is (= 409 (first (conv/release! g {:id (:id c) :message (:id m) :card "k2" :change "ev-10" :author boris}))) "not Борис's claim")
        (is (= 409 (first (conv/release! g {:id (:id c) :message (:id m) :card "k2" :change "ev-11" :author anna}))) "not this change")
        (let [c2 (ok (conv/release! g {:id (:id c) :message (:id m) :card "k2" :change "ev-10" :author anna}))]
          (is (= n (count (:messages c2))) "the note taken out")
          (is (nil? (:status (second (:cards (first (filter #(= (:id m) (:id %)) (:messages c2))))))) "undecided again")
          (ok (conv/decide! g {:id (:id c) :message (:id m) :card "k2" :status "discarded" :author boris :text "Отклонено"})))))
    (testing "two at once: exactly one claim"
      (let [c (ok (conv/post! g {:id (:id c) :text "Ещё." :author anna :ai true :cards [{:id "k1" :kind "remove" :node "c"}]}))
            m (peek (:messages c))
            rs (pmap (fn [who] (first (conv/decide! g {:id (:id c) :message (:id m) :card "k1" :status "accepted" :change (str "ev-" (:id who)) :author who :text "Принято"})))
                     (concat (repeat 4 anna) (repeat 4 boris)))]
        (is (= [200] (distinct (filter #{200} rs))) "one 200")
        (is (= 1 (count (filter #{200} rs))) (pr-str rs))))
    (is (= 404 (first (conv/decide! g {:id (:id c) :message (:id m) :card "nope" :status "discarded" :author anna :text "x"}))))
    (is (= 400 (first (conv/decide! g {:id (:id c) :message (:id m) :card "k2" :status "maybe" :author anna :text "x"}))))))

(deftest a-transcript-and-started-once
  (let [c (ok (conv/start! g {:target {:kind "graph"} :author anna
                              :messages [{:text "Что такое a?"} {:text "Тема a — основа." :ai true} {:text "Спасибо"}]}))]
    (is (= [["a-anna" "Что такое a?"] ["assistant" "Тема a — основа."] ["a-anna" "Спасибо"]] (map (juxt :author :text) (:messages c))))
    (is (= "a-anna" (get-in c [:opened :by]))))
  (let [q {:target {:kind "node" :id "a"} :text "Кто утверждает a?" :author anna :ai true :source "a утверждают" :key "q:a:кто утверждает a?"}
        c1 (ok (conv/start! g q))
        c2 (ok (conv/start! g (assoc q :text "Кто утверждает a? (снова)")))]
    (is (= (:id c1) (:id c2)) "the same key: the conversation already started")
    (is (= ["Кто утверждает a?"] (map :text (:messages c2))))
    (is (= "q:a:кто утверждает a?" (:key (first (:messages c1)))))
    (is (not= (:id c1) (:id (ok (conv/start! g (assoc q :key "q:a:другой"))))) "another key: another"))
  (testing "a held item: its card on the first message, the assistant's only"
    (let [c (ok (conv/start! g {:target {:kind "graph"} :text "Предложено: узел «Юрист»" :author anna :ai true :key "held:concept:lawyer"
                                :cards [{:id "k1" :kind "node" :node "lawyer" :title "Юрист"}]}))]
      (is (= [{:id "k1" :kind "node" :node "lawyer" :title "Юрист"}] (:cards (first (:messages c))))))
    (is (= 400 (first (conv/start! g {:target {:kind "graph"} :text "x" :author anna :cards [{:id "k1" :kind "node" :node "x" :title "X"}]}))))))

(deftest the-stamp-moves-with-any-write
  (let [s0 (conv/stamp)
        c (ok (conv/start! g {:target {:kind "graph"} :text "Новое" :author anna}))
        s1 (conv/stamp)]
    (is (not= s0 s1) "a new conversation")
    (is (= s1 (conv/stamp)) "nothing written: the same")
    (Thread/sleep 2)
    (ok (conv/post! g {:id (:id c) :text "Ответ" :author boris}))
    (is (not= s1 (conv/stamp)) "a reply")))

(deftest a-removed-node-keeps-its-conversation
  (let [c (ok (conv/start! g {:target {:kind "node" :id "c"} :text "Нужна ли тема?" :author anna}))]
    (is (= 2 (:seq (graphs/append! g [(e g "c2" [:node-remove "c"])] 1))))
    (is (:removed (conv/fetch g (:id c))))
    (is (= "c" (:title (conv/fetch g (:id c)))) "named by its id")))

(def q-g "urn:test:conv:questions")
(defonce q-made
  (graphs/append! q-g [(apply e q-g "q1" (concat [tm/bind [:graph-set {:title "Вопросы"}] [:graph-set {:authors {"a-anna" "Анна"}}]]
                                                 (map topic ["a" "b" "c"])
                                                 [[:node-set "q-a1" {:is :question :concept-id "a" :question "Кто утверждает?"}]
                                                  [:node-set "q-c1" {:is :question :concept-id "c" :question "Где хранится?"}]]))
                       (assoc (e q-g "q2" [:graph-set {:authors {"a-ivan" "Иван"}}] [:node-set "q-c1" {:answer "В архиве"}]) :ev/actor "a-ivan")]
                  0))

(deftest expert-questions-become-conversations-once
  (is (= 1 (:seq q-made)) (pr-str q-made))
  (is (= 2 (get (conv/migrate!) q-g)))
  (is (nil? (get (conv/migrate!) q-g)) "once per graph")
  (let [cs (:conversations (conv/listed {:graph q-g}))
        on #(first (filter (fn [c] (= % (get-in c [:target :id]))) cs))]
    (is (= 2 (count cs)))
    (is (= "open" (:status (on "a"))))
    (is (= [["assistant" "AI" "Кто утверждает?"]] (map (juxt :author :name :text) (:messages (on "a")))))
    (is (= "a-anna" (get-in (on "a") [:opened :by])) "opened by who kept it")
    (is (= "resolved" (:status (on "c"))))
    (is (= ["Где хранится?" "В архиве"] (map :text (:messages (on "c")))))
    (is (= ["a-ivan" "Иван"] ((juxt :author :name) (second (:messages (on "c"))))) "the answer by who answered")
    (testing "the view step, and `questions` saved before reads as it"
      (let [step #(scenes/replay q-g (first (scenes/checked %)))]
        (is (= ["a"] (:ids (step [{:step "conversations"}]))))
        (is (= ["a"] (:ids (step [{:step "questions"}]))))
        (is (= [] (:ids (step [{:step "show" :ids ["b" "c"]} {:step "conversations"}]))) "after a step: the scene's own")))
    (testing "the read tools (MCP and the app's assistant)"
      (let [call #(get-in (mcp/handle {:id 1 :method "tools/call" :params {:name %1 :arguments (assoc %2 :graph q-g)}}) [:result :content 0 :text])
            open (call "list-conversations" {})]
        (is (str/includes? open "[open] on node «Тема a» (a) · 1 message") open)
        (is (not (str/includes? open "Где хранится?")) "open ones by default")
        (is (str/includes? (call "list-conversations" {:status "all"}) "Где хранится?"))
        (is (= open (call "list-questions" {})) "list-questions: the same, for prompts written before")
        (is (= [open false] (mcp/run-read-tool q-g "list-conversations" {})))
        (is (str/includes? (call "open-conversation" {:id (:id (on "c"))}) "- Иван, ") "every message, by name")
        (is (str/includes? (call "open-conversation" {:id "nope"}) "no conversation"))))))

(deftest agents-write-only-with-writes-on
  (let [tools #(set (map :name (get-in (mcp/handle {:id 1 :method "tools/list"}) [:result :tools])))
        before @config/current]
    (is (not (contains? (tools) "start-conversation")))
    (try (swap! config/current assoc-in [:mcp :writes] true)
         (is (contains? (tools) "start-conversation"))
         (let [r (get-in (mcp/handle {:id 1 :method "tools/call" :params {:name "start-conversation" :arguments {:graph g :node "b" :text "Проверьте"}}})
                         [:result :content 0 :text])]
           (is (str/starts-with? r "Stored. ") r)
           (is (some #(= ["mcp" "Проверьте"] ((juxt :author :text) (first (:messages %)))) (:conversations (conv/listed {:graph g :node "b"})))))
         (is (nil? (mcp/run-read-tool g "start-conversation" {:node "b" :text "x"})) "never from the app's assistant")
         (finally (reset! config/current before)))))

(deftest a-deleted-graph-takes-its-conversations
  (let [d "urn:test:conv:doomed"]
    (is (= 1 (:seq (graphs/append! d [(e d "d1" tm/bind (topic "a"))] 0))))
    (ok (conv/start! d {:target {:kind "graph"} :text "Удалим?" :author anna}))
    (is (= 1 (count (:conversations (conv/listed {:graph d})))))
    (is (= {:deleted d} (graphs/delete! d)))
    (is (empty? (:conversations (conv/listed {:graph d}))))))

;; --- search (words + meaning), scope by a view's nodes, the backfill ------------------

(def s-g "urn:test:conv:search")
(defonce s-made
  (graphs/append! s-g [(apply e s-g "s1" (concat [tm/bind [:graph-set {:title "Поиск"}]] (map topic ["a" "b" "c"])
                                                 [[:edge-set "b" :requires "a" {}]]))]
                  0))

(defn- found [opts] (:conversations (conv/listed (assoc opts :graph s-g))))

(deftest the-index-is-kept-current-and-searched-by-words-and-meaning
  (is (= 1 (:seq s-made)) (pr-str s-made))
  (let [c (ok (conv/start! s-g {:target {:kind "node" :id "a"} :text "Кто владелец процесса?" :author anna}))]
    (is (empty? (found {:q "счёт-фактура"})) "not said yet")
    (ok (conv/post! s-g {:id (:id c) :text "Это про выставление счетов: счёт-фактура уходит в бухгалтерию." :author boris}))
    (let [[hit :as hits] (found {:q "фактура"})]
      (is (= [(:id c)] (map :id hits)) "a message posted is found at once")
      (is (= "words" (get-in hit [:match :why])))
      (is (= ["фактура"] (get-in hit [:match :words])))
      (is (= ["Борис" true] ((juxt :name #(str/includes? (:text %) "бухгалтерию")) (get-in hit [:match :message]))) "the best-matching message quoted"))
    (is (some #{(:id c)} (map :id (found {:q "Тема"}))) "what it is on, by its title (no message says it)")
    (is (= [(:id c)] (map :id (found {:q "борис"}))) "who wrote")
    (is (= [(:id c)] (map :id (found {:q "счет-фактура"}))) "«е» finds a message written with «ё» (graph-store/fold-yo)")
    (is (= [(:id c)] (map :id (:conversations (second (conv/api s-g {:op "search" :query "бухгалтерию"})))))  "the op")
    (is (= 400 (first (conv/api s-g {:op "search" :query " "}))) "nothing to find")
    (is (some #{(:id c)} (map :id (:conversations (second (conv/api g {:op "search" :query "бухгалтерию" :scope "all"}))))) "scope all: every graph")
    (is (empty? (:conversations (second (conv/api g {:op "search" :query "бухгалтерию"})))) "scope graph: that one only")
    (testing "by meaning: the vectors the embedder keeps for the messages, a floor below which nothing is similar"
      (let [texts (map :text (:messages (conv/one s-g (:id c))))
            far (ok (conv/start! s-g {:target {:kind "node" :id "b"} :text "Погода на складе" :author anna}))]
        (is (some #(= [(gs/text-hash "Погода на складе") "Погода на складе"] %) (cstore/pending "m" 10000))
            "the embedder's queue holds the messages' texts")
        (cstore/put-vectors! "m" (concat (map #(vector (gs/text-hash (conv/embed-text %1)) %2) texts [[0.0 1.0] [1.0 0.1]])
                                         [[(gs/text-hash "Погода на складе") [0.0 1.0]]]))
        (is (not-any? #(= (gs/text-hash "Погода на складе") (first %)) (cstore/pending "m" 10000)) "and not once embedded")
        (let [hits (found {:q "инвойсы" :model "m" :vec [1.0 0.0]})]
          (is (= [(:id c)] (map :id hits)) "found by meaning alone, the far one below the floor")
          (is (= "meaning" (get-in (first hits) [:match :why])))
          (is (str/includes? (get-in (first hits) [:match :message :text]) "бухгалтерию") "the nearest message quoted"))
        (is (= [(:id c) (:id far)] (map :id (found {:q "погода владелец" :model "m" :vec [0.9 0.2]})))
            "words and meaning fused: in both first")
        (is (= "both" (get-in (first (found {:q "владелец" :model "m" :vec [1.0 0.0]})) [:match :why])))))))

(deftest a-view-s-nodes-scope-the-list
  (let [on-a (ok (conv/start! s-g {:target {:kind "node" :id "a"} :text "Про a" :author anna}))
        link (ok (conv/start! s-g {:target {:kind "edge" :from "b" :type "requires" :to "a"} :text "Про связь" :author anna}))
        on-c (ok (conv/start! s-g {:target {:kind "node" :id "c"} :text "Про c" :author anna}))
        whole (ok (conv/start! s-g {:target {:kind "graph"} :text "Про граф" :author anna}))
        these #{(:id on-a) (:id link) (:id on-c) (:id whole)}
        ids #(set (filter these (map :id (:conversations (second (conv/api s-g %))))))]
    (is (= #{(:id link)} (ids {:op "list" :node-ids ["b"]})) "a link with an end in the view")
    (is (= #{(:id on-a) (:id link)} (ids {:op "list" :node-ids ["a"]})))
    (is (not (contains? (ids {:op "list" :node-ids ["a" "b"]}) (:id whole))) "the graph's own is not on a node")
    (is (= #{} (ids {:op "list" :node-ids []})) "an empty view: none")
    (is (= #{(:id on-c)} (ids {:op "search" :query "Про" :node-ids ["c"]})) "search, scoped too")
    (let [call #(first (mcp/run-read-tool s-g %1 %2))]
      (is (str/includes? (call "list-conversations" {:scope "view" :node-ids ["c"]}) "Про c"))
      (is (not (str/includes? (call "list-conversations" {:scope "view" :node-ids ["c"]}) "Про связь")))
      (is (str/starts-with? (call "list-conversations" {:scope "view"}) "no view is on") "no view: the whole graph, said")
      (let [t (call "search-conversations" {:query "связь"})]
        (is (str/includes? t (str (:id link) " — [open] on link")) t)
        (is (str/includes? t "matched: words: связь") t))
      (is (str/includes? (call "search-conversations" {:query "связь" :scope "all"}) (str "in graph " s-g))))
    (testing "MCP has no view: its scope is the graph or every graph"
      (let [ts (get-in (mcp/handle {:id 1 :method "tools/list"}) [:result :tools])
            scope #(get-in (first (filter (fn [t] (= % (:name t))) ts)) [:inputSchema :properties :scope :enum])]
        (is (= ["graph"] (scope "list-conversations")))
        (is (= ["graph" "all"] (scope "search-conversations")))))))

(deftest the-index-is-backfilled-once
  (let [c (ok (conv/start! s-g {:target {:kind "node" :id "b"} :text "Старая беседа про архив" :author anna}))
        ]
    ;; a database from before the index: the conversation is there, its rows are not
    (cstore/exec! "DELETE FROM conversations_fts WHERE conv=?" (:id c))
    (is (empty? (found {:q "архив"})))
    (is (pos? (conv/index-all!)))
    (is (= [(:id c)] (map :id (found {:q "архив"}))))
    (is (zero? (conv/index-all!)) "once: what is indexed is left")))

;; --- their own database (E19) -----------------------------------------------------------

(deftest conversations-live-in-their-own-file
  (let [c (ok (conv/start! g {:target {:kind "graph"} :text "Где мы храним беседы?" :author anna}))
        gfile (subs (get-in @config/current [:graphs :url]) (count "sqlite://"))]
    (is (= (str (.getParent (java.io.File. gfile)) "/conversations.sqlite3") (cstore/path-of @config/current))
        "unset: conversations.sqlite3 beside the graphs file")
    (is (= "/x/c.db" (cstore/path-of {:conversations {:url "sqlite:///x/c.db"} :graphs {:url "sqlite:///y/g.db"}})))
    (is (= [[1]] (cstore/rows "SELECT 1 FROM conversations WHERE id=?" (:id c))))
    (is (empty? (proj/rows @graphs/db "SELECT 1 FROM sqlite_master WHERE name IN ('conversations','conversations_fts','conversations_migrated')"))
        "nothing of them in the projection's file")))

(deftest a-file-from-before-has-its-conversations-moved-once
  (let [p @graphs/db
        old-id "old-conv-1"
        msgs "[{\"id\":\"m1\",\"author\":\"a-anna\",\"name\":\"Анна\",\"at\":1,\"text\":\"Старый разговор о складе\"}]"
        h (gs/text-hash (conv/embed-text "Старый разговор о складе"))]
    ;; the projection's file as a release before E19 left it
    (proj/exec! p "CREATE TABLE conversations (id TEXT PRIMARY KEY, graph TEXT, target TEXT, status TEXT, opened TEXT, resolved TEXT, messages TEXT, changed INTEGER)")
    (proj/exec! p "CREATE VIRTUAL TABLE conversations_fts USING fts5(title, text, name, conv UNINDEXED, graph UNINDEXED, msg UNINDEXED, hash UNINDEXED)")
    (proj/exec! p "CREATE TABLE conversations_migrated (graph TEXT PRIMARY KEY, at INTEGER)")
    (proj/exec! p "INSERT INTO conversations VALUES (?,?,?,?,?,?,?,?)" old-id s-g "{\"kind\":\"node\",\"id\":\"c\"}" "open"
                "{\"by\":\"a-anna\",\"name\":\"Анна\",\"at\":1}" nil msgs 1)
    (proj/exec! p "INSERT INTO conversations_migrated VALUES (?,?)" "urn:test:conv:long-ago" 1)
    (proj/put-vectors! p "old-model" [[h [0.5 0.5]]])
    (is (= 1 (conv/moved!)))
    (is (empty? (proj/rows p "SELECT 1 FROM sqlite_master WHERE name IN ('conversations','conversations_fts','conversations_migrated')"))
        "the old tables dropped, once every row is there")
    (is (= ["Старый разговор о складе"] (map :text (:messages (conv/one s-g old-id)))))
    (is (= [[1]] (cstore/rows "SELECT 1 FROM conversations_migrated WHERE graph=?" "urn:test:conv:long-ago")))
    (is (= [[1]] (cstore/rows "SELECT 1 FROM vectors WHERE hash=? AND model=?" h "old-model")) "its vectors with it")
    (is (nil? (conv/moved!)) "once: nothing left to move")
    (conv/index-all!)
    (is (= [old-id] (map :id (found {:q "складе"}))) "and found once indexed")))
