(ns loretile.server.cards-test
  "Task cards (loretile.server.cards, wiki/Cards.md): the door idempotent by
   the command id (the first answer again, `409 id-reused`), a key started
   once; the claim — roles, exclusions, the deadline, two claims at once and
   a claim against a withdraw with ONE winner, the 409 naming the decider;
   the inbox and the per-person stamp; record graphs uncapped and unindexed,
   a phase past 500 messages; E18 tickets."
  (:require [clojure.test :refer [deftest is testing]]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.conversation-store :as cstore]
            [loretile.server.conversations :as conv]
            [loretile.server.graphs :as graphs]
            [loretile.server.people :as people]
            [loretile.server.scenes :as scenes]
            [loretile.server.test-model :as tm]
            [loretile.server.ticket :as ticket])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-cards" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- e [gid id & ops] {:ev/id id :ev/ns gid :ev/actor "a-anna" :ev/ts 1792540800000 :ev/type :change :ops (vec ops)})
(defn- topic [id] [:node-set id {:title (str "Дело " id) :kind :Concept}])

(def g "urn:test:cards:cases")
(def rec "urn:test:cards:records")
(defonce made
  [(graphs/append! g [(apply e g "k1" (concat [tm/bind [:graph-set {:title "Дела"}]] (map topic ["case1" "case2" "case3"])))] 0)
   (graphs/append! rec [(apply e rec "k2" (concat [tm/bind [:graph-set {:title "Записи" :records true}]] (map topic ["r1"])))] 0)])

(def ^:private n (atom 0))
(defn- cmd [] (str "cmd-" (swap! n inc) "-" (random-uuid)))
(defn- door [b & [check?]] (cards/api "flow" b (boolean check?)))
(defn- ok [[status body]] (is (= 200 status) (pr-str body)) body)

(defn- case-conversation [node]
  (:conversation (ok (door {:op "start" :id (cmd) :graph g :target {:kind "node" :id node} :title (str "Дело " node)}))))

(defn- task [conv-id card & [id]]
  (let [id (or id (cmd))]
    (ok (door {:op "post" :id id :conversation conv-id :card (merge {:task true :title "Одобрить кредит" :outcomes ["approve" "reject"]} card)}))
    id))

(deftest the-door-is-idempotent-by-the-command-id
  (is (every? #(= 1 (:seq %)) made) (pr-str made))
  (let [id (cmd)
        b {:op "start" :id id :graph g :target {:kind "node" :id "case1"} :title "Заявка 1" :key "case-1"}
        first-answer (door b)]
    (is (= 200 (first first-answer)))
    (testing "the same id, the same body (keys in another order): the first answer"
      (is (= first-answer (door (into (sorted-map-by #(compare (str %2) (str %1))) b)))))
    (testing "the same id, another body: 409 id-reused"
      (let [[st body] (door (assoc b :title "Другая"))]
        (is (= 409 st)) (is (= "id-reused" (:error body)))))
    (testing "a reused key, a new command: the conversation that exists"
      (let [{c :conversation} (ok (door (assoc b :id (cmd))))]
        (is (= (get-in first-answer [1 :conversation :id]) (:id c)))
        (is (:existing c))))
    (testing "the key is a column: found without a scan"
      (is (= (get-in first-answer [1 :conversation :id]) (:id (conv/keyed g "case-1"))))))
  (testing "post: a message, then a task card — the same id twice posts once"
    (let [cid (:id (case-conversation "case2"))
          pid (cmd)
          p {:op "post" :id pid :conversation cid :text "Документы получены" :via "telegram" :external-id "tg-7"}]
      (is (= (door p) (door p)))
      (is (= 2 (count (:messages (conv/one g cid)))) "posted once")
      (testing "a mirror never duplicates: the same external id under another command"
        (ok (door (assoc p :id (cmd))))
        (is (= 2 (count (:messages (conv/one g cid))))))
      (let [card-id (task cid {:roles ["credit-officer"] :deadline (+ (System/currentTimeMillis) 60000)})
            c (ok (door {:op "get" :id (cmd) :card card-id}))]
        (is (= ["open" ["approve" "reject"] ["credit-officer"]] ((juxt :status :outcomes :roles) c)))
        (is (= card-id (:card (last (:messages (conv/one g cid))))) "the message holds only the card's id")
        (is (nil? (:outcomes (last (:messages (conv/one g cid))))) "the card is kept out of the messages' JSON")
        (is (= "open" (get-in (last (:messages (conv/fetch g cid))) [:task :status])) "a fetched conversation shows its state"))))
  (testing "refused"
    (is (= 400 (first (door {:op "start" :graph g :target {:kind "node" :id "case1"} :title "x"}))) "no command id")
    (is (= 400 (first (door {:op "post" :id (cmd) :conversation (:id (case-conversation "case3")) :card {:title "x" :outcomes []}}))) "no outcomes")
    (is (= 400 (first (door {:op "post" :id (cmd) :conversation (:id (case-conversation "case3")) :card {:title "x" :outcomes ["a"] :form "Nope"}}))) "no such type")))

(deftest a-claim-has-one-winner-and-one-clock
  (let [cid (:id (case-conversation "case1"))
        dl (+ (System/currentTimeMillis) 60000)]
    (testing "decided: the claim time is the core's; a second claim is told who decided"
      (let [card-id (task cid {:deadline dl})
            t0 (System/currentTimeMillis)
            d-id (cmd)
            {:keys [decision claimed-at]} (ok (door {:op "decide" :id d-id :card card-id :outcome "approve" :on-behalf-of "a-vera"}))]
        (is (<= t0 claimed-at (System/currentTimeMillis)))
        (is (= ["approve" "a-vera"] ((juxt :outcome :decided-by) decision)))
        (is (= 200 (first (door {:op "decide" :id d-id :card card-id :outcome "approve" :on-behalf-of "a-vera"}))) "its retry: the first answer")
        (let [[st body] (door {:op "decide" :id (cmd) :card card-id :outcome "reject" :on-behalf-of "a-ivan"})]
          (is (= 409 st))
          (is (= ["a-vera" d-id "approve"] ((juxt :decided-by :decision :outcome) body)) "409 names the decider and the decision"))
        (is (= 400 (first (door {:op "decide" :id (cmd) :card (task cid {}) :outcome "maybe" :on-behalf-of "a-vera"}))) "an outcome it does not offer")))
    (testing "past its deadline: 409 expired, and it is"
      (let [card-id (task cid {:deadline (- (System/currentTimeMillis) 1)})]
        (is (= [409 "expired"] (let [[s b] (door {:op "decide" :id (cmd) :card card-id :outcome "approve" :on-behalf-of "a-vera"})] [s (:error b)])))
        (is (= "expired" (:status (cards/card-of card-id))))))
    (testing "excluded: 403, even with sign-in off"
      (let [card-id (task cid {:exclude ["a-ivan"]})]
        (is (= 403 (first (door {:op "decide" :id (cmd) :card card-id :outcome "approve" :on-behalf-of "a-ivan"}))))
        (is (= "open" (:status (cards/card-of card-id))))))
    (testing "roles, with a sign-in mode on: as of the person's last sign-in"
      (let [officer (str "u-" (random-uuid)) clerk (str "u-" (random-uuid)) stranger (str "u-" (random-uuid))
            card-id (task cid {:roles ["Credit-Officer"]})]
        (people/signed-in! {:id officer :name "Ольга" :roles ["credit-officer"]})
        (people/signed-in! {:id clerk :name "Кирилл" :roles ["clerk"]})
        (is (= 403 (first (door {:op "decide" :id (cmd) :card card-id :outcome "approve" :on-behalf-of clerk} true))) "a role the card does not name")
        (is (= 403 (first (door {:op "decide" :id (cmd) :card card-id :outcome "approve" :on-behalf-of stranger} true))) "never signed in")
        (is (= 400 (first (door {:op "decide" :id (cmd) :card card-id :outcome "approve" :on-behalf-of "a-vera"} true))) "not a u- id")
        (ok (door {:op "decide" :id (cmd) :card card-id :outcome "approve" :on-behalf-of officer} true))
        (is (= "Ольга" (:decider-name (cards/card-of card-id))) "an officer decides, under the name she signed in with")))
    (testing "withdraw is a claim: refused once decided"
      (let [card-id (task cid {})]
        (ok (door {:op "withdraw" :id (cmd) :card card-id :reason "timeout"}))
        (let [[st body] (door {:op "decide" :id (cmd) :card card-id :outcome "approve" :on-behalf-of "a-vera"})]
          (is (= 409 st)) (is (= "withdrawn" (:status body))))))
    (testing "two claims at once, and a claim racing a withdraw: exactly one winner"
      (dotimes [_ 10]
        (let [card-id (task cid {})
              go (fn [b] (future (door (assoc b :id (cmd) :card card-id))))
              rs (map deref (doall (concat (for [p ["a-vera" "a-ivan" "a-olga"]] (go {:op "decide" :outcome "approve" :on-behalf-of p}))
                                           [(go {:op "withdraw" :reason "cancelled"})])))]
          (is (= 1 (count (filter #(= 200 (first %)) rs))) (pr-str rs))
          (is (every? #(= 409 (first %)) (remove #(= 200 (first %)) rs))))))))

(deftest the-inbox-and-a-stamp-per-person
  (let [cid (:id (case-conversation "case2"))
        olga (str "u-" (random-uuid)) kirill (str "u-" (random-uuid))
        role (str "approver-" (random-uuid))
        now (System/currentTimeMillis)]
    (people/signed-in! {:id olga :name "Ольга" :roles [role]})
    (people/signed-in! {:id kirill :name "Кирилл" :roles ["clerk-x"]})
    (let [s-olga (cards/stamp {:id olga} true) s-kirill (cards/stamp {:id kirill} true)
          later (task cid {:roles [role] :deadline (+ now 90000) :title "Позже"})
          sooner (task cid {:roles [role] :deadline (+ now 30000) :title "Раньше" :form "Concept"})
          _ (task cid {:roles [role] :exclude [olga] :title "Не ей"})]
      (is (not= s-olga (cards/stamp {:id olga} true)) "her stamp moved")
      (is (= s-kirill (cards/stamp {:id kirill} true)) "his did not: no card of his roles")
      (let [mine (cards/inbox {:id olga} true)]
        (is (= [sooner later] (map :id (filter #(#{sooner later} (:id %)) mine))) "by deadline")
        (is (not-any? #(= "Не ей" (:title %)) mine) "not a card that excludes her")
        (is (vector? (:fields (first (filter #(= sooner (:id %)) mine)))) "the form's fields from its type"))
      (is (not-any? #(#{sooner later} (:id %)) (cards/inbox {:id kirill} true)) "not his roles")
      (testing "decided: out of the inbox, the stamp moves"
        (let [s (cards/stamp {:id olga} true)]
          (ok (cards/tasks-api {:id olga :name "Ольга"} {:op "decide" :id (cmd) :card sooner :outcome "approve"} true))
          (is (not= s (cards/stamp {:id olga} true)))
          (is (not-any? #(= sooner (:id %)) (cards/inbox {:id olga} true)))))
      (testing "a client that decides at its own edge: the app is sent there"
        (with-redefs [config/get-in-config (let [f config/get-in-config] (fn [p] (if (= [:clients] p) {"flow" {:decide-url "https://flow.test/decide"}} (f p))))]
          (is (= "https://flow.test/decide" (:decide-url (first (filter #(= later (:id %)) (cards/inbox {:id olga} true))))))
          (is (= [409 "decide-at-client"] (let [[s b] (cards/tasks-api {:id olga :name "Ольга"} {:op "decide" :id (cmd) :card later :outcome "approve"} true)] [s (:error b)]))))))))

(deftest record-graphs-are-uncapped-and-unindexed-and-phase
  (is (conv/records? rec))
  (is (not (conv/records? g)))
  (let [{cid :id} (:conversation (ok (door {:op "start" :id (cmd) :graph rec :target {:kind "node" :id "r1"} :title "Запись"})))]
    (is (empty? (cstore/rows "SELECT 1 FROM conversations_fts WHERE conv=?" cid)) "no search index for a record graph")
    (with-redefs [conv/max-messages 3]
      (let [answers (vec (for [i (range 4)] (ok (door {:op "post" :id (cmd) :conversation cid :text (str "шаг " i)}))))
            nxt (:conversation (last answers))]
        (is (= cid (:conversation (first answers))))
        (is (not= cid nxt) "the 4th message: a new PHASE")
        (is (= cid (:phase-of (nth answers 2))) "started at the cap")
        (is (= cid (ffirst (cstore/rows "SELECT prev FROM conversations WHERE id=?" nxt))) "linked to the one before")
        (is (= nxt (:conversation (ok (door {:op "post" :id (cmd) :conversation cid :text "дальше"})))) "a post to the first goes to the latest phase")
        (testing "resolve: the conversation and every later phase"
          (ok (door {:op "resolve" :id (cmd) :conversation cid}))
          (is (= ["resolved" "resolved"] (map #(:status (conv/one rec %)) [cid nxt]))))))
    (with-redefs [conv/max-per-graph 1]
      (is (= 200 (first (door {:op "start" :id (cmd) :graph rec :target {:kind "node" :id "r1"} :title "ещё"}))) "no conversation cap")
      (is (= 409 (first (conv/start! g {:target {:kind "node" :id "case1"} :text "?" :author {:id "a-x" :name "X"}}))) "an ordinary graph keeps it"))))

;; the one order: a graph's lock, then the conversations database's (cs/transact!). The other
;; way round every conversation, card and that graph hung until a restart (2026-12-25)
(deftest no-graph-is-read-inside-the-conversations-transaction
  (let [bad (atom #{}) lock-of @#'graphs/lock-of
        cid (:id (case-conversation "case1"))]
    (with-redefs [graphs/lock-of (fn [gid] (when (Thread/holdsLock (:lock @cstore/db)) (swap! bad conj gid)) (lock-of gid))
                  conv/max-messages 2]
      (testing "the door: start, post, a card, the next phase, decide, withdraw, resolve"
        (case-conversation "case2")
        (dotimes [_ 3] (ok (door {:op "post" :id (cmd) :conversation cid :text "Ещё"})))
        (ok (door {:op "decide" :id (cmd) :card (task cid {}) :outcome "approve" :on-behalf-of "a-vera"}))
        (ok (door {:op "withdraw" :id (cmd) :card (task cid {}) :reason "timeout"}))
        (ok (door {:op "resolve" :id (cmd) :conversation cid})))
      (testing "the app's own: start, post, resolve"
        (let [a {:id "a-vera" :name "Вера"} c (ok (conv/start! g {:target {:kind "graph"} :text "Вопрос" :author a}))]
          (ok (conv/post! g {:id (:id c) :text "Ответ" :author a}))
          (ok (conv/resolve! g {:id (:id c) :author a})))))
    (is (empty? @bad) "a graph read while the conversations database is held")
    (when (empty? @bad)
      (testing "cases started while the open-conversations view is read and graphs are deleted: all end"
        (let [starts (future (dotimes [_ 60] (case-conversation "case3")) :done)
              views (future (dotimes [_ 60] (scenes/run-view g "CALL conversations() YIELD n RETURN n")) :done)
              gone (future (dotimes [i 15] (let [x (str "urn:test:cards:gone-" i)]
                                             (graphs/append! x [(e x (str "x" i) tm/bind (topic "t"))] 0)
                                             (door {:op "start" :id (cmd) :graph x :target {:kind "node" :id "t"} :title "Дело"})
                                             (graphs/delete! x))) :done)]
          (is (= [:done :done :done] (mapv #(deref % 60000 :hung) [starts views gone]))))))))

(deftest a-client-resolves-its-own-conversation
  (let [cid (:id (case-conversation "case3"))
        id (cmd)
        b {:op "resolve" :id id :conversation cid :note "Кредит выдан"}
        first-answer (door b)]
    (is (= "resolved" (get-in (ok first-answer) [:conversation :status])))
    (is (= {:by "flow" :note "Кредит выдан"} (select-keys (:resolved (conv/one g cid)) [:by :note])) "by the client, with its note")
    (testing "the same command again: its first answer; another body: id-reused"
      (is (= first-answer (door b)))
      (is (= 409 (first (door (assoc b :note "другое"))))))
    (testing "resolved already: 200, unchanged"
      (let [was (:resolved (conv/one g cid))]
        (is (= "resolved" (get-in (ok (door {:op "resolve" :id (cmd) :conversation cid :note "снова"})) [:conversation :status])))
        (is (= was (:resolved (conv/one g cid))))))
    (testing "only a conversation the client started"
      (is (= 403 (first (cards/api "crm" {:op "resolve" :id (cmd) :conversation cid} false))) "another client's")
      (let [[_ c] (conv/start! g {:target {:kind "node" :id "case3"} :text "Вопрос" :author {:id "a-anna" :name "Анна"}})]
        (is (= 403 (first (door {:op "resolve" :id (cmd) :conversation (:id c)}))) "a person's")
        (is (= "open" (:status (conv/one g (:id c)))))))
    (is (= 404 (first (door {:op "resolve" :id (cmd) :conversation "nope"}))))))

(deftest a-ticket-names-a-person-to-one-client
  (let [k (apply str (repeat 40 "k"))
        t (ticket/sign k {:sub "u-1" :aud "flow"})
        nonces (atom {})]
    (is (= "u-1" (:sub (ticket/verify k t {:aud "flow" :nonces nonces}))))
    (is (= ["advisor" "clerk"] (:roles (ticket/verify k (ticket/sign k {:sub "u-1" :aud "flow" :roles ["advisor" "clerk"]}) {:aud "flow"}))) "the person's roles, signed")
    (is (= ["advisor" "de"] ((juxt :acting :locale) (ticket/verify k (ticket/sign k {:sub "u-1" :aud "flow" :acting "advisor" :locale "de"}) {:aud "flow"}))) "the active role and locale, signed")
    (is (= "replayed" (:error (ticket/verify k t {:aud "flow" :nonces nonces}))))
    (is (= "for another client" (:error (ticket/verify k t {:aud "crm"}))))
    (is (= "bad signature" (:error (ticket/verify (apply str (repeat 40 "x")) t {:aud "flow"}))))
    (is (= "expired" (:error (ticket/verify k t {:aud "flow" :now (+ (System/currentTimeMillis) 301000)}))))
    (is (<= (- (:exp (ticket/verify k (ticket/sign k {:sub "u-1" :aud "flow" :seconds 3600}) {:aud "flow"})) (quot (System/currentTimeMillis) 1000)) 300)
        "never more than 5 minutes")
    (testing "the setting is checked"
      (is (thrown? Exception (config/build {:clients {"flow" {:ticket-key "short"}}} {})))
      (is (= "https://f/d" (get-in (config/build {} {"CLIENTS" "{\"flow\" {:decide-url \"https://f/d\"}}"}) [:clients "flow" :decide-url]))))))

(deftest a-case-page-reader-who-may-not-decide-sees-the-narrow-card
  (let [cid (:id (case-conversation "case3"))
        p (str "u-" (random-uuid)) boss (str "u-" (random-uuid))
        role (str "officer-" (random-uuid))
        card-id (task cid {:roles [role] :exclude [p boss] :context-ref "run-x" :title "Решить"})]
    (people/signed-in! {:id p :name "Пётр" :roles [role]})
    (let [c (first (filter #(= card-id (:id %)) (cards/on-node {:id p} true g "case3" "run-x")))]
      (is (= "excluded" (:why c)))
      (is (= #{:id :graph :status :title :outcomes :roles :context-ref :node :why} (set (keys c)))
          (str "only what a conversation shows, never :exclude, :client, :reason …: " (pr-str c))))))

(deftest why-not-judges-as-the-claim-does
  (let [cid (:id (case-conversation "case3"))
        p (str "u-" (random-uuid)) d (str "u-" (random-uuid)) stranger (str "u-" (random-uuid))
        role (str "officer-" (random-uuid))
        why (fn [card-id who] (:why (first (filter #(= card-id (:id %)) (cards/on-node {:id who} true g "case3" "none")))))]
    (testing "(a) the only stand-in whose roles fit is excluded: «excluded», as claim! answers"
      (with-redefs [people/roles-of (fn [id] (get {p ["clerk"] d [role]} id))
                    people/held-roles (fn [_] [role "clerk"])
                    people/delegators (fn [id] (when (= id p) [{:id d :name "Дора"}]))]
        (let [ex (task cid {:roles [role] :exclude [d]})
              ok-card (task cid {:roles [role]})]
          (is (= "excluded" (why ex p)))
          (is (= [403 true] (let [[s b] (cards/decide! "loretile" {:id p :name "Пётр"} {:id (cmd) :card ex :outcome "approve"} true)]
                              [s (boolean (re-find #"excluded" (:error b)))]))
              "the claim refuses it the same way")
          (is (= d (:id (:for (first (filter #(= ok-card (:id %)) (cards/on-node {:id p} true g "case3" "none"))))))
              "not excluded: they may, for the absent one"))))
    (testing "(b) never signed in (no roles known), roles checked: «role» — even on a card naming none"
      (let [any-card (task cid {})]
        (is (= "role" (why any-card stranger)))
        (is (= 403 (first (cards/decide! "loretile" {:id stranger :name "Кто-то"} {:id (cmd) :card any-card :outcome "approve"} true))))))))

(deftest my-tasks-reads-each-cards-node-in-its-one-query
  (let [role (str "bench-" (random-uuid)) olga (str "u-" (random-uuid))
        cid (:id (case-conversation "case1"))]
    (people/signed-in! {:id olga :name "Ольга" :roles [role]})
    (let [bench-ids (set (doall (for [_ (range 200)] (task cid {:roles [role] :deadline (+ (System/currentTimeMillis) 3600000)}))))
          run #(cards/inbox {:id olga} true)
          _ (dotimes [_ 3] (run))
          ts (sort (for [_ (range 15)] (let [t0 (System/nanoTime)] (run) (/ (- (System/nanoTime) t0) 1e6))))
          xs (run)]
      (println (format "inbox of %d cards: median %.1f ms" (count xs) (nth ts 7)))
      ;; the inbox holds at most 200, other tests' open cards (no roles: everyone's) among them
      (let [mine (filter #(bench-ids (:id %)) xs)]
        (is (>= (count mine) 150) (str (count mine) " of the 200"))
        (is (every? #(= "case1" (:node %)) mine) "each with its node")))))
