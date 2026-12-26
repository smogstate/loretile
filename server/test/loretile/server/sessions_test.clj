(ns loretile.server.sessions-test
  "The assistant's sessions on the server (loretile.server.sessions, harness
   slice 1): a read of two documents into a session graph — every write
   through the guard, the engine's merge across documents, the transcript;
   the runs table — a lease taken, a heartbeat, a stale holder's late write
   refused, a run resumed from its cursor after a crash, a stop; expiry; and a
   session its starter's alone."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.access :as access]
            [loretile.server.config :as config]
            [loretile.server.conversations :as conversations]
            [loretile.server.patch :as patch]
            [clojure.data.json :as json]
            [loretile.server.demos :as demos]
            [loretile.server.graphs :as graphs]
            [loretile.server.home :as home-page]
            [loretile.server.log :as log]
            [loretile.server.main :as main]
            [loretile.server.mcp :as mcp]
            [loretile.server.projection :as proj]
            [loretile.server.sessions :as s]
            [loretile.reading :as reading]
            [loretile.fold :as fold]
            [loretile.schema :as schema])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-sessions" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def vera {:id "a-vera" :name "Вера"})
(def anna {:id "a-anna" :name "Анна"})
(def home "urn:test:sessions:lending")

(defn- seed! []
  (doseq [[gid f] [[fold/learning-model-id "../kg/demo/learning-model.ru.edn"] [s/ontology "../kg/demo/session-model.ru.edn"]]]
    (demos/seed-log! gid (slurp f :encoding "UTF-8") false ""))
  (when-not (graphs/exists? home)
    (let [t (System/currentTimeMillis)]
      (graphs/append! home [{:ev/id "home-1" :ev/ns home :ev/actor "a-vera" :ev/ts t :ev/recorded t :ev/type :change
                             :ops [[:graph-set {:ontology fold/learning-model-id :title "Кредиты"}]]}] nil))))

(def calls (atom []))

(defn- pr-str-json [t d line]
  (str "{\"id\":\"" (str/replace (str/lower-case (str/trim t)) #"[^a-zа-я0-9]+" "-") "-" (count @calls) "\",\"title\":\"" (str/trim t)
       "\",\"type\":\"Concept\",\"definition\":\"" (str/trim d) "\",\"quote\":\"" (str/trim line) "\",\"confidence\":0.9}"))

;; the model, faked: a part names each «Термин: X — определение» line as a candidate

(defn- fake [{:keys [system user]}]
  (swap! calls conj user)
  (cond
    (str/includes? system "одно и то же")
    {:text "{\"same\": true, \"why\": \"один комитет\"}" :tokens-in 10 :tokens-out 5 :ms 1}
    ;; step 2's pairs: no link (the slice-2 test judges links)
    (str/includes? system "Для КАЖДОЙ пары") {:text "{\"edges\": []}" :tokens-in 1 :tokens-out 1 :ms 1}
    :else
    (let [part (subs user (str/index-of user "Часть "))
          terms (re-seq #"Термин: ([^—\n]+) — ([^\n]+)" part)]
      {:text (str "Вот: {\"candidates\": ["
                  (str/join "," (for [[line t d] terms]
                                  (pr-str-json t d line)))
                  "]}")
       :tokens-in 100 :tokens-out 20 :ms 2})))

(def doc-a {:name "handbook.md" :text "Кредиты.\nТермин: Кредитный комитет — решает о кредитах выше лимита\nТермин: Скоринг — оценка заёмщика" :source "src-a"})
(def doc-b {:name "policy.md" :text "Политика.\nТермин: кредитный  комитет — утверждает лимиты\nТермин: Залог — обеспечение кредита" :source "src-b"})

(defn- wait-state [gid states ms]
  (loop [i 0]
    (let [st (:state (s/status gid))]
      (if (or (states st) (> i (quot ms 20))) st (do (Thread/sleep 20) (recur (inc i)))))))

(defn- run-id [gid] (ffirst (proj/rows @graphs/sessions-db "SELECT id FROM runs WHERE graph=?" gid)))

(deftest a-read-writes-a-session-graph-merges-and-keeps-its-transcript
  (seed!)
  (reset! @#'s/ask fake) (reset! calls [])
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a doc-b] "Кредиты")]
    (is (schema/session-id? gid))
    (s/tick!)
    (is (= "done" (wait-state gid #{"done" "failed"} 10000)) (str (s/status gid)))
    (let [cs (:candidates (s/candidates gid))
          by (group-by :title cs)]
      (testing "the candidates of both documents, one committee — the engine merged the same name"
        (is (= #{"Кредитный комитет" "Скоринг" "Залог"} (set (keys by))) (pr-str (map :title cs)))
        (is (= #{"handbook.md" "policy.md"} (set (map :doc (:passages (first (by "Кредитный комитет")))))) "it cites both documents")
        (is (every? #(seq (:passages %)) cs) "no candidate without a passage"))
      (testing "the status counts them off the projection"
        (is (= (count cs) (:candidates (s/status gid)))))
      (testing "the transcript: a turn, step and tool call per model call"
        (let [ts (s/transcript gid)]
          (is (= 5 (count ts)) "two parts, the merge, the links, the settling")
          (is (every? #(= 1 (count (:steps %))) ts))
          (is (= "read-part" (get-in (first ts) [:steps 0 :calls 0 :tool])))
          (is (= 100 (get-in (first ts) [:steps 0 :tokens-in])))))
      (testing "kept in the sessions database, never in the main one nor the list"
        (is (empty? (proj/rows @graphs/db "SELECT 1 FROM events WHERE graph=?" gid)))
        (is (seq (proj/rows @graphs/sessions-db "SELECT 1 FROM events WHERE graph=?" gid)))
        (is (not-any? #(= gid (:id %)) (graphs/list-graphs))))
      (testing "every write through the guard: a candidate of no kind the ontology has is refused"
        (let [t (System/currentTimeMillis)
              r (binding [graphs/*session-run* true] (graphs/append! gid [{:ev/id "bad-1" :ev/ns gid :ev/actor "x" :ev/ts t :ev/type :change
                                      :ops [[:node-set "c-bad" {:kind :Candidate :status :accepted :title "x" :properties {"kind" "poem" "proposal" "{}"}}]]}] nil))]
          (is (:error r)))))))

(deftest the-runs-table-leases-fences-resumes-and-stops
  (seed!)
  (reset! @#'s/ask fake)
  (testing "a stale holder's late write is refused once another took the run over"
    (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "fence")
          id (run-id gid)
          t1 (s/take! id "holder-a")]
      (is (some? t1))
      (is (nil? (s/take! id "holder-b")) "a live lease is not taken")
      (proj/exec! @graphs/sessions-db "UPDATE runs SET heartbeat=0 WHERE id=?" id)
      (let [t2 (s/take! id "holder-b")
            r (s/run-of id)
            m (merge (#'s/meta-of gid) (#'s/plan-of gid))]
        (is (= (inc t1) t2) "a new fencing token")
        (is (= :stale (s/commit! r t1 0 (#'s/setup-events r m))) "the old token writes nothing")
        (is (not (graphs/exists? gid)))
        (is (false? (s/heartbeat! id t1)) "nor beats")
        (is (true? (s/heartbeat! id t2)))
        (is (= :ok (s/commit! r t2 0 (#'s/setup-events r m))))
        (is (= 1 (:cursor (s/run-of id))))
        (s/stop! gid))))
  (testing "a crash after two steps: the next process resumes from the cursor"
    (reset! calls [])
    (let [{gid :session} (s/start-read! (:id vera) home [doc-a doc-b] "crash")
          id (run-id gid)
          tok (s/take! id "dead-process")
          r (s/run-of id) m (merge (#'s/meta-of gid) (#'s/plan-of gid))]
      (s/commit! r tok 0 (#'s/setup-events r m))
      (s/commit! r tok 1 (:events (#'s/part-step r m 1)))
      (is (= 1 (count @calls)))
      ;; the step after it was read again before its cursor moved: the same events, skipped
      (is (= :ok (s/commit! r tok 1 (:events (#'s/part-step r m 1)))))
      (proj/exec! @graphs/sessions-db "UPDATE runs SET cursor=2 WHERE id=?" id)
      (reset! calls [])
      (is (pos? (s/recover!)) "a restart: the dead process's lease is over")
      (s/tick!)   ; another holder: this process
      (is (= "done" (wait-state gid #{"done" "failed"} 10000)))
      (is (str/includes? (first @calls) "policy.md") "the second document only: nothing re-read")
      (is (= 5 (count (s/transcript gid))) "each part once")))
  (testing "stop: at the next step"
    (let [slow (fn [x] (Thread/sleep 300) (fake x))
          _ (reset! @#'s/ask slow)
          {gid :session} (s/start-read! (:id vera) home [doc-a doc-b] "stop")]
      (s/tick!)
      (Thread/sleep 100)
      (is (true? (s/stop! gid)))
      (Thread/sleep 800)
      (is (= "stopped" (:state (s/status gid))))
      (is (< (:cursor (s/run-of (run-id gid))) (:total (s/run-of (run-id gid)))) "it did not go on")
      (reset! @#'s/ask fake))))

(def ^:private last-headers (atom nil))   ; the response headers of the latest `call`

(defn- call [body & [headers]]
  (let [out (ByteArrayOutputStream.) st (atom nil) h (doto (Headers.) (.add "Content-Type" (or (:type body) "application/edn")))
        rh (Headers.)]
    (doseq [[k v] headers] (.add h k v))
    (reset! last-headers rh)
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] "POST") (getRequestURI [] (URI. (or (:path body) "/api/session")))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (.getBytes (if (:json body) ^String (:json body) (pr-str (dissoc body :path :type))) "UTF-8")))
                     (getResponseHeaders [] rh) (sendResponseHeaders [s _] (reset! st s))
                     (getResponseBody [] out) (close [])))
    [@st (try (edn/read-string (.toString out "UTF-8")) (catch Exception _ (.toString out "UTF-8")))]))

(defn- cookie-of "The browser secret the latest `call` set, as a Cookie header." []
  (some-> @last-headers (.getFirst "Set-Cookie") (str/split #";") first))

(deftest a-session-is-its-starters-alone-and-expires
  (seed!)
  (reset! @#'s/ask fake)
  (let [[st {gid :session}] (call {:op "start" :graph home :documents [doc-a] :title "Кредитный комитет" :author vera})
        mine (cookie-of)
        as-vera (fn [b] (call (assoc b :author vera) {"Cookie" mine}))]
    (is (= 200 st))
    (is (re-find #"^loretile-browser=[A-Za-z0-9]{32,64}$" (str mine)) "sign-in off: the start made this browser's secret")
    (is (re-find #"HttpOnly" (str (.getFirst ^Headers @last-headers "Set-Cookie"))))
    (s/tick!)
    (wait-state gid #{"done" "failed"} 10000)
    (testing "the starter reads it, finds it, lists it — from her browser"
      (is (= 200 (first (as-vera {:op "status" :session gid}))))
      (is (seq (:candidates (second (as-vera {:op "candidates" :session gid})))))
      (is (some #(= gid (:session %)) (:sessions (second (as-vera {:op "list"})))))
      (is (some #(= gid (:session %)) (:sessions (second (as-vera {:op "list" :query "скоринг"})))) "by its memory's words"))
    (testing "sign-in off: another browser naming the same author reads none of it"
      (is (= 404 (first (call {:op "status" :session gid :author vera}))) "no secret")
      (is (= 404 (first (call {:op "status" :session gid :author vera} {"Cookie" (str "loretile-browser=" (apply str (repeat 32 "a")))}))) "another secret")
      (is (empty? (:sessions (second (call {:op "list" :author vera}))))))
    (testing "another person: as if it did not exist"
      (doseq [op ["status" "candidates" "transcript" "stop" "resume" "offered" "shown"]]
        (is (= 404 (first (call {:op op :session gid :author anna} {"Cookie" mine}))) op))
      (is (not-any? #(= gid (:session %)) (:sessions (second (call {:op "list" :author anna} {"Cookie" mine})))))
      (is (empty? (:sessions (second (call {:op "list" :query "скоринг" :author anna} {"Cookie" mine}))))))
    (testing "its cards offered once, across tabs: one claim wins; a claim never shown lapses"
      (is (true? (:first (second (as-vera {:op "offered" :session gid})))))
      (is (false? (:first (second (as-vera {:op "offered" :session gid})))) "another tab: not now")
      (is (false? (:offered (second (as-vera {:op "status" :session gid})))) "claimed, not yet shown")
      (proj/exec! @graphs/sessions-db "UPDATE session_meta SET offered_at=0 WHERE graph=?" gid)
      (is (true? (:first (second (as-vera {:op "offered" :session gid})))) "the claimer closed before showing: claimed again")
      (is (true? (:offered (second (as-vera {:op "shown" :session gid})))))
      (proj/exec! @graphs/sessions-db "UPDATE session_meta SET offered_at=0 WHERE graph=?" gid)
      (is (false? (:first (second (as-vera {:op "offered" :session gid})))) "shown: never again"))
    (testing "signed in: no role on it but its starter's — no admin, no grant"
      (is (= :viewer (access/role gid {:id "a-vera" :roles []})))
      (is (nil? (access/role gid {:id "a-anna" :roles ["admin"]})))
      (is (nil? (access/role gid {:client "flow"}))))
    (testing "the graph door only reads it: its run writes it"
      (is (= 403 (first (call {:path "/api/graph/append" :graph gid :after 0 :events []})))))
    (testing "not kept, past [:sessions :days]: gone"
      (proj/exec! @graphs/sessions-db "UPDATE session_meta SET changed=0 WHERE graph=?" gid)
      (is (pos? (s/expire!)))
      (is (not (graphs/exists? gid)))
      (is (= 404 (first (as-vera {:op "status" :session gid})))))))

;; --- the review's findings (2026-12-24) -------------------------------------------------

(defn- drive!
  "Tick the loop until session `gid`'s run is in one of `states` (waits and backoffs included)."
  [gid states ms]
  (loop [i 0]
    (let [st (:state (s/status gid))]
      (if (or (states st) (> i (quot ms 20))) st (do (s/tick!) (Thread/sleep 20) (recur (inc i)))))))

(defn- with-setting [k v f]
  (let [was (config/get-in-config [:sessions k])]
    (swap! config/current assoc-in [:sessions k] v)
    (try (f) (finally (swap! config/current assoc-in [:sessions k] was)))))

(defn- part? [x] (str/includes? (str (:user x)) "Часть "))

(deftest a-stop-is-never-undone
  (seed!)
  (testing "stopped during a call the cap refuses: it stays stopped"
    (let [in (promise) go (promise)]
      (reset! @#'s/ask (fn [x] (if (part? x) (do (deliver in true) @go {:error "llm-daily-cap"}) (fake x))))
      (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "stop-cap")]
        (s/tick!)
        (is (deref in 5000 false) "the call is under way")
        (is (true? (s/stop! gid)))
        (deliver go true)
        (Thread/sleep 300)
        (is (= "stopped" (:state (s/status gid))))
        (s/tick!) (Thread/sleep 100)
        (is (= "stopped" (:state (s/status gid))) "never taken again"))))
  (testing "stopped during a call that throws: stopped, not failed"
    (let [in (promise) go (promise)]
      (reset! @#'s/ask (fn [x] (if (part? x) (do (deliver in true) @go (throw (ex-info "boom" {}))) (fake x))))
      (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "stop-throw")]
        (s/tick!)
        (is (deref in 5000 false))
        (s/stop! gid)
        (deliver go true)
        (Thread/sleep 300)
        (is (= "stopped" (:state (s/status gid)))))))
  (reset! @#'s/ask fake))

(deftest the-model-failing-for-a-while-is-waited-for-never-skipped
  (seed!)
  (reset! @#'s/backoff-ms 10)
  (try
    (testing "unreachable twice, then it answers: done, every part read"
      (let [n (atom 0)]
        (reset! @#'s/ask (fn [x] (if (and (part? x) (< (swap! n inc) 3)) {:error "llm-unreachable"} (fake x))))
        (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "flaky")]
          (s/tick!)
          (is (= "waiting" (wait-state gid #{"waiting" "done"} 5000)) "a failed call: waiting, with a backoff")
          (is (str/starts-with? (str (:error (s/status gid))) "retry|llm-unreachable"))
          (is (= "done" (drive! gid #{"done" "failed"} 10000)))
          (is (= 2 (count (:candidates (s/candidates gid)))) "the part was read, not skipped")
          (testing "the trajectory: the part retried twice and why, the totals its steps' sum"
            (let [{:keys [steps totals]} (s/trajectory gid)
                  part (second steps)]
              (is (= ["setup" "part" "merge" "links" "settle"] (mapv :kind steps)))
              (is (= ["retried" 2 "llm-unreachable"] [(:outcome part) (:retries part) (:reason part)]) (pr-str part))
              (is (= ["model" "tool"] (mapv :kind (:children part))))
              (is (= 1 (:calls part)))
              (is (= "extract" (:task part)))
              (is (pos? (:reply-chars part)))
              (is (= 2 (count (get-in part [:produced :candidates]))))
              (is (= (:tokens totals) (reduce + (keep #(when (:tokens-in %) (+ (:tokens-in %) (:tokens-out %))) steps))))
              (is (= (:tokens totals) (:tokens (s/status gid))) "the run's spend")
              (is (= 2 (:retries totals))))))))
    (testing "429, 5xx, the cap unreadable, a reply with no JSON: each a wait"
      (doseq [r [{:error "llm-failed" :status 429} {:error "llm-failed" :status 503} {:error "llm-cap-unreadable"} {:text "no json here"}]]
        (is (:retry (#'s/trouble r true)) (pr-str r))))
    (testing "always unreachable: the RUN fails after the retries, saying why — never a done"
      (reset! @#'s/ask (fn [x] (if (part? x) {:error "llm-unreachable"} (fake x))))
      (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "dead")]
        (is (= "failed" (drive! gid #{"done" "failed"} 20000)))
        (is (= "retries|1|llm-unreachable" (:error (s/status gid))))
        (is (= 1 (:cursor (s/run-of (run-id gid)))) "the part's cursor did not move")))
    (testing "no model configured, or a request it refuses: failed at once"
      (doseq [[r why] [[{:error "llm-not-configured"} "not-configured"] [{:error "llm-failed" :status 400} "model-refused|400"]]]
        (reset! @#'s/ask (fn [x] (if (part? x) r (fake x))))
        (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "nomodel")]
          (s/tick!)
          (is (= "failed" (wait-state gid #{"done" "failed"} 5000)))
          (is (= why (:error (s/status gid))))
          (let [{:keys [steps totals]} (s/trajectory gid)]
            (is (= ["ok" "failed" "skipped" "skipped" "skipped"] (mapv :outcome steps)))
            (is (= why (:reason (second steps))))
            (is (= 1 (:failed totals)))))))
    (testing "the merge's same-as call failing is tried again, never «not the same»"
      (let [same-calls (atom 0)
            a {:name "a.md" :text "Термин: Кредитный комитет — решает"}
            b {:name "b.md" :text "Термин: Кредитный — комитет банка"}]
        (reset! @#'s/ask (fn [x] (if (and (str/includes? (:system x) "одно и то же") (= 1 (swap! same-calls inc)))
                                   {:error "llm-unreachable"}
                                   (fake x))))
        (let [{gid :session} (s/start-read! (:id vera) home [a b] "merge-retry")]
          (is (= "done" (drive! gid #{"done" "failed"} 10000)))
          (is (= 2 @same-calls) "asked again")
          (is (= 1 (count (:candidates (s/candidates gid)))) "judged the same after the retry: merged"))))
    (finally
      (reset! @#'s/ask fake)
      (reset! @#'s/backoff-ms 15000))))

(deftest a-session-graph-is-written-by-its-run-alone
  (seed!)
  (reset! @#'s/ask fake)
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "doors")
        t (System/currentTimeMillis)
        ev {:ev/id "x-1" :ev/ns gid :ev/actor "a-vera" :ev/ts t :ev/type :change :ops [[:graph-set {:title "x"}]]}
        other (str "urn:loretile:session:" (random-uuid))]
    (s/tick!)
    (is (= "done" (wait-state gid #{"done" "failed"} 10000)))
    (let [head (:events (graphs/kg-of gid))]
      (testing "graphs/append!: refused outside the run"
        (is (= :session-graph-run-only (get-in (graphs/append! gid [ev] nil) [:error :error])))
        (is (= :session-graph-run-only (get-in (graphs/append! other [(assoc ev :ev/ns other)] nil nil true) [:error :error])) "nor made"))
      (testing "POST /api/patch"
        (is (= 404 (first (call {:path "/api/patch" :type "application/json"
                                 :json (str "{\"graph\":\"" gid "\",\"id\":\"p-1\",\"set\":{\"title\":\"x\"}}")}))))
        (is (= 404 (first (call {:path "/api/patch" :type "application/json"
                                 :json (str "{\"graph\":\"" other "\",\"id\":\"p-2\",\"create\":{\"title\":\"x\"}}")})))
            "nor a new one"))
      (testing "MCP's create-graph and change"
        (let [was (config/get-in-config [:mcp :writes])
              mcp (fn [nm a] (:result (mcp/handle {:jsonrpc "2.0" :id 1 :method "tools/call" :params {:name nm :arguments a}})))]
          (swap! config/current assoc-in [:mcp :writes] true)
          (try
            (is (:isError (mcp "create-graph" {:graph other :title "x"})))
            (is (:isError (mcp "change" {:graph gid :set {:title "x"}})))
            (finally (swap! config/current assoc-in [:mcp :writes] was)))))
      (testing "the graph door's copy, :to a session id"
        (is (= 403 (first (call {:path "/api/graph/copy" :graph home :to other})))))
      (is (= head (:events (graphs/kg-of gid))) "nothing written to it")
      (is (not (graphs/exists? other)) "nothing made"))))

(deftest a-session-id-opens-no-other-door
  (seed!)
  (reset! @#'s/ask fake)
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "named")
        post (fn [path m] (call {:path path :type "application/json" :json (json/write-str m)}))]
    (s/tick!)
    (is (= "done" (wait-state gid #{"done" "failed"} 10000)))
    (testing "sign-in off, the id named: as a graph that is not here — its quotes are its starter's (POST /api/session)"
      (is (not (access/on?)))
      (doseq [[path m] [["/api/changes" {:graph gid :since 0}] ["/api/changes" {:graph gid :events true :after 0}]
                        ["/api/patch" {:graph gid :id "p-1" :set {:title "x"}}]
                        ["/api/schema" {:graph gid}] ["/api/schema" {:ontology gid}]
                        ["/api/validate" {:graph gid :nodes []}] ["/api/validate" {:ontology (str gid ":1.0.0") :nodes []}]]]
        (is (= 404 (first (post path m))) (str path " " m)))
      (is (= 404 (first (call {:path "/api/kpi" :days 7 :graph gid}))))
      (doseq [op ["events" "rows" "structure" "node" "search" "report"]]
        (is (= [404 {:error (str "no graph " gid)}] (call {:path (str "/api/graph/" op) :graph gid :q "комитет" :id "d0"})) op))
      (doseq [tool ["search-nodes" "describe-ontology" "get-schema"]
              :let [r (:result (mcp/handle {:jsonrpc "2.0" :id 1 :method "tools/call" :params {:name tool :arguments {:graph gid :query "комитет"}}}))]]
        (is (and (:isError r) (str/starts-with? (get-in r [:content 0 :text]) "No graph ")) tool))
      (is (= "no-access" (:state (home-page/run {:kind "query" :graph gid :query "MATCH (n:Passage) RETURN n"} vera (constantly true)))) "a Home tile"))
    (testing "an ordinary graph answers as before"
      (is (= 200 (first (post "/api/changes" {:graph home :since 0}))))
      (is (= 200 (first (call {:path "/api/kpi" :days 7 :graph home})))))))

(deftest a-model-supplied-id-is-used-only-for-its-kind
  (seed!)
  (reset! @#'s/ask (fn [{:keys [system] :as x}]
                     (if (str/includes? system "одно и то же")
                       (fake x)
                       {:text (str "{\"candidates\":[{\"id\":\"changeset:evil\",\"title\":\"Залог\",\"type\":\"Concept\",\"definition\":\"d\",\"quote\":\"Залог\"}],"
                                   "\"contradictions\":[{\"about\":\"a\",\"quote\":\"q\",\"passage\":\"d0\"},"
                                   "{\"about\":\"b\",\"quote\":\"q\",\"passage\":\"t-1\"},{\"about\":\"c\",\"quote\":\"q\",\"passage\":\"no-such\"}]}")
                        :tokens-in 1 :tokens-out 1 :ms 1})))
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a doc-b] "hostile")]
    (s/tick!)
    (is (= "done" (wait-state gid #{"done" "failed"} 10000)) (str (s/status gid)))
    (let [kg (:kg (graphs/kg-of gid))
          contra (filter #(= :contradicts (:type %)) (:edges kg))]
      (is (seq contra))
      (is (every? #(= :Passage (get-in kg [:concepts (:to %) :kind])) contra) "contradicts only ever a passage")
      (is (re-find #"3 references dropped" (str (get-in (first (s/transcript gid)) [:steps 0 :calls 0 :result]))) "the step says so"))
    (is (= "changeset-evil" (:id (first (:candidates (s/candidates gid))))) "a model's slug made a safe id: no reserved prefix"))
  ;; nor does half of a character in the model's own reply fail it: raw or escaped, in a text or a name, «?»
  (is (= {:candidates [{:title "Залог ?" :definition "ok 😀" :properties {(keyword "a?") 1}}]}
         (@#'s/reply-json (str "Вот: {\"candidates\":[{\"title\":\"Залог \\ud83d\",\"definition\":\"ok 😀\",\"properties\":{\"a" (char 0xd83d) "\":1}}]}"))))
  ;; a cut never leaves half of a character: the write check refuses one, and the run would fail
  (is (= ["ab" "ab😀"] (map #(@#'s/clip "ab😀c" %) [3 4])))
  (is (= (apply str (repeat 79 "x")) (@#'s/slug (str (apply str (repeat 79 "x")) "𝒜") "none")))
  (reset! @#'s/ask fake))

(deftest status-never-parses-the-documents-and-a-run-parses-them-once
  (seed!)
  (reset! @#'s/ask fake)
  (let [n (atom 0)
        orig @#'s/input-of]
    (with-redefs [s/input-of (fn [gid] (swap! n inc) (orig gid))]
      (let [{gid :session} (s/start-read! (:id vera) home [doc-a doc-b] "once")]
        (s/tick!)
        (is (= "done" (wait-state gid #{"done" "failed"} 10000)))
        (is (= 1 @n) "one run: its documents read once")
        (dotimes [_ 5] (s/status gid))
        (s/listed (:id vera) nil)
        (is (= 1 @n) "status and the list read none")))))

(deftest a-heartbeat-that-throws-beats-again
  (let [n (atom 0) alive (atom true)]
    (reset! s/lease-ms 300)
    (try
      (with-redefs [s/heartbeat! (fn [_ _] (if (= 1 (swap! n inc)) (throw (ex-info "db busy" {})) true))]
        (let [t (Thread/startVirtualThread #(#'s/beat-loop "r" 1 alive))]
          (Thread/sleep 450)
          (is (.isAlive t) "the loop goes on")
          (is (>= @n 3) "beats after the one that threw")
          (reset! alive false)
          (.interrupt t)))
      (finally (reset! s/lease-ms 30000)))))

(deftest a-takeover-never-lets-a-stale-step-land
  (seed!)
  (reset! @#'s/ask fake)
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "race")
        id (run-id gid)
        t1 (s/take! id "holder-a")
        r (s/run-of id)
        m (merge (#'s/meta-of gid) (#'s/plan-of gid))
        in-write (promise)
        order (atom [])
        append graphs/append!]
    (proj/exec! @graphs/sessions-db "UPDATE runs SET heartbeat=0 WHERE id=?" id)   ; A's lease looks over
    (with-redefs [graphs/append! (fn [& args] (deliver in-write true) (Thread/sleep 300)
                                   (let [x (apply append args)] (swap! order conj :a-wrote) x))]
      (let [a (future (s/commit! r t1 0 (#'s/setup-events r m)))
            _ (deref in-write 5000 nil)
            b (future (let [t (s/take! id "holder-b")] (swap! order conj :b-took) t))
            early @b]
        (is (= :ok @a) "A's token was the run's when it wrote")
        (is (= [:a-wrote :b-took] @order) "B's take waited for A's write — never between A's check and its write")
        (is (nil? early) "and A's write renewed its lease"))
      (proj/exec! @graphs/sessions-db "UPDATE runs SET heartbeat=0 WHERE id=?" id)
      (let [t2 (s/take! id "holder-b")]
        (is (= (inc t1) t2))
        (is (= :stale (s/commit! r t1 1 (:events (#'s/part-step r m 1)))) "A's next step: stale, nothing written")))
    (is (= 1 (:cursor (s/run-of id))))
    (s/stop! gid)))

(deftest budgets-bound-a-run
  (seed!)
  (reset! @#'s/ask fake)
  (testing "an estimate before a start: parts, tokens, share of today's cap"
    (let [[st e] (call {:op "estimate" :graph home :documents [doc-a doc-b] :author vera})]
      (is (= 200 st))
      (is (= 2 (:parts e)))
      (is (pos? (:tokens e)))
      (is (contains? e :share))))
  (testing "[:sessions :max-parts]: a larger start refused"
    (with-setting :max-parts 1
      #(do (is (= 413 (first (call {:op "start" :graph home :documents [doc-a doc-b] :author vera}))))
           (is (:refusal (second (call {:op "estimate" :graph home :documents [doc-a doc-b] :author vera})))))))
  (testing "[:sessions :runs-per-person]: a third at once refused"
    (with-setting :runs-per-person 2
      #(let [cookie (do (call {:op "start" :graph home :documents [doc-a] :author {:id "a-olga"}}) (cookie-of))
             go (fn [] (first (call {:op "start" :graph home :documents [doc-a] :author {:id "a-olga"}} {"Cookie" cookie})))]
         (is (= 200 (go)))
         (is (= 429 (go)))
         (is (= 200 (first (call {:op "start" :graph home :documents [doc-a] :author {:id "a-pyotr"}}))) "another person's own")))
    (doseq [[g] (proj/rows @graphs/sessions-db "SELECT graph FROM session_meta WHERE owner IN ('a-olga','a-pyotr')")] (s/stop! g)))
  (testing "[:sessions :runs]: at most that many read at once on this server"
    (let [slow (promise)]
      (reset! @#'s/ask (fn [x] @slow (fake x)))
      (with-setting :runs 1
        #(let [g1 (:session (s/start-read! (:id vera) home [doc-a] "one"))
               g2 (:session (s/start-read! (:id vera) home [doc-a] "two"))]
           (s/tick!) (s/tick!) (Thread/sleep 100)
           (is (= #{"running" "queued"} (set (map (comp :state s/status) [g1 g2]))))
           (deliver slow true)
           (is (= "done" (drive! g2 #{"done" "failed"} 10000)) "the second once the first is done")))
      (deliver slow true)
      (reset! @#'s/ask fake)))
  (testing "[:sessions :max-tokens]: past it, the run fails and says so"
    (with-setting :max-tokens 50
      #(let [{gid :session} (s/start-read! (:id vera) home [doc-a doc-b] "tokens")]
         (is (= "failed" (drive! gid #{"done" "failed"} 10000)))
         (is (= "token-limit|50" (:error (s/status gid)))))))
  (testing "capped: it waits within the day, stops once that day is over, and is resumed"
    (let [day (atom "2026-12-24")]
      (with-redefs [s/today (fn [] @day)]
        (reset! @#'s/ask (fn [x] (if (part? x) {:error "llm-daily-cap"} (fake x))))
        (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "cap")
              id (run-id gid)]
          (s/tick!)
          (is (= "waiting" (wait-state gid #{"waiting"} 5000)))
          (is (= "daily-cap" (:error (s/status gid))))
          (reset! day "2026-12-25")
          (reset! @#'s/ask fake)
          (proj/exec! @graphs/sessions-db "UPDATE runs SET next_run=0 WHERE id=?" id)
          (is (= "stopped" (drive! gid #{"stopped" "done"} 5000)) "the cap's day over: stopped, nothing spent on the next")
          (is (= "cap-day-ended|2026-12-24" (:error (s/status gid))))
          (is (true? (:resumable (s/status gid))))
          (is (true? (s/resume! gid)))
          (is (= "done" (drive! gid #{"done" "failed"} 10000)) "resumed when asked")))))
  (reset! @#'s/ask fake))

(deftest a-reading-goes-into-a-data-graph
  (seed!)
  (doseq [g [s/ontology fold/learning-model-id "urn:test:none"]]
    (is (#{400 404} (first (call {:op "start" :graph g :documents [doc-a] :author vera}))) g)))

(deftest one-process-holds-the-sessions-file
  (seed!)
  (let [me (.pid (java.lang.ProcessHandle/current))
        t (System/currentTimeMillis)]
    (s/tick!)   ; the tables made
    (proj/exec! @graphs/sessions-db "DELETE FROM holders")
    (proj/exec! @graphs/sessions-db "INSERT INTO holders VALUES ('p-other', ?, ?, ?)" me t t)
    (is (re-find #"another server process" (str (s/claim-holder!))) "a fresh note of a live process: refused")
    (proj/exec! @graphs/sessions-db "UPDATE holders SET heartbeat=0 WHERE holder='p-other'")
    (is (nil? (s/claim-holder!)) "its heartbeat stale: claimed")
    (is (= [[s/holder]] (proj/rows @graphs/sessions-db "SELECT holder FROM holders")))))

(deftest merges-chain-and-the-assistants-ontology-is-hidden
  (testing "a winner merged later hands its evidence on to the end of the chain"
    (is (= [["a" "b" "c" "model" "x"] ["a" "a" "b" "model" "y"]]
           (#'s/chained [["b" "c" "model" "x"] ["a" "b" "model" "y"]])))
    (is (= [["a" "a" "b" "engine" "x"]] (#'s/chained [["a" "b" "engine" "x"] ["b" "a" "model" "y"]])) "never a cycle"))
  (testing "the session ontology is in no list a person reads"
    (seed!)
    (is (graphs/exists? s/ontology))
    (is (not-any? #(= s/ontology (:id %)) (graphs/list-graphs)))))

;; --- harness slice 2, part A: as capable as the browser's intake -------------------------

(def ^:private O2 "urn:test:sessions:clients-onto")
(def ^:private D2 "urn:test:sessions:clients")

(defn- patch! [m]
  (let [[st body] (patch/apply! (json/read-str (json/write-str (merge {:id (str (random-uuid))} m)) :key-fn keyword) "a-vera")]
    (assert (= 200 st) (pr-str body))))

(defn- seed-clients! []
  (seed!)
  (when-not (graphs/exists? D2)
    (patch! {:graph O2 :create {:title "Клиенты" :ontology "ontology"}
             :nodes [{:id "Customer" :title "Клиент"
                      :properties {:fields {:limit {:value "integer"} :email {:value "text" :personal true}}}}
                     {:id "Branch" :title "Филиал"}]
             :edges [{:from "Customer" :relation "serves" :to "Customer"}]})
    (patch! {:graph D2 :create {:title "Клиенты банка" :ontology O2}
             :nodes [{:id "acme" :type "Customer" :title "ACME" :properties {:limit 50000}}
                     ;; a node of ANOTHER type under an id a document's customer takes: not that customer
                     {:id "gamma" :type "Branch" :title "Gamma"}]})))

(defn- conv-count [gid] (count (filter #(str/includes? (str (:text (first (:messages %)))) "Beta") (:conversations (conversations/listed {:graph gid})))))

;; a part names each «Клиент: X [id]? — лимит N[, почта E]» line; its definition and the question
;; repeat the e-mail (a model does); a pair call links every pair it is asked about
(defn- clients-fake [{:keys [system user]}]
  (cond
    (str/includes? system "одно и то же") {:text "{\"same\": false, \"why\": \"нет\"}" :tokens-in 1 :tokens-out 1 :ms 1}
    (str/includes? system "Для КАЖДОЙ пары")
    (let [ids (map second (re-seq #"(?m)^ {0,2}-? ?(\S+) \(«" user))]
      {:text (json/write-str {:edges (for [[a b] (partition 2 ids)] {:from a :to b :type "serves" :why "the engine's pair"})})
       :tokens-in 5 :tokens-out 5 :ms 1})
    :else
    (let [part (subs user (str/index-of user "Часть "))
          rows (re-seq #"Клиент: (\S+)(?: \[(\S+)\])? — лимит (\d+)(?:, почта (\S+))?" part)]
      {:text (json/write-str {:candidates (for [[line nm id lim mail] rows]
                                            {:id (or id (str/lower-case nm)) :title nm :type "Customer"
                                             :definition (str "клиент " nm (when mail (str ", пишет на " mail)))
                                             :properties (cond-> {:limit (Long/parseLong lim)} mail (assoc :email mail))
                                             :quote line :confidence 0.9})
                              :contradictions (when (str/includes? part "beta@bank.de")
                                                [{:about "почта beta@bank.de" :quote "почта beta@bank.de"}])
                              :questions (when (str/includes? part "Beta") [{:concept "beta" :question "Кто утверждает лимит Beta (beta@bank.de)?"}])})
       :tokens-in 10 :tokens-out 10 :ms 1})))

(def ^:private doc-clients {:name "a.md" :text "Клиенты.\nКлиент: ACME — лимит 100000, почта acme@x.de\nКлиент: Beta — лимит 10, почта beta@bank.de\nКлиент: Gamma — лимит 5\nКлиент: Delta — лимит 1"})
(def ^:private doc-policy {:name "b.md" :text "Политика.\nКлиент: Beta — лимит 20\nКлиент: Delta [delta-b] — лимит 2"})

(defn- keyed! [] (swap! config/current assoc-in [:vault :key] (.encodeToString (java.util.Base64/getEncoder) (byte-array (range 32)))))

(defn- read-clients! [opts]
  (keyed!)
  (reset! @#'s/ask clients-fake)
  (let [{gid :session} (s/start-read! (:id vera) D2 [doc-clients doc-policy] "Клиенты" nil (merge {:locale "ru" :author-name "Вера"} opts))]
    (s/tick!)
    (is (= "done" (wait-state gid #{"done" "failed"} 15000)) (str (s/status gid)))
    gid))

(deftest a-reading-reads-as-the-browsers-intake-does
  (seed-clients!)
  (let [gid (read-clients! {:auto true})
        {cs :candidates xs :contradictions} (s/candidates gid)
        by (group-by :id (filter #(= "node" (:kind %)) cs))
        beta (first (by "beta")) acme (first (by "acme"))]
    (testing "typed fields: what the type declares rides on the candidate"
      (is (= "Customer" (:type beta)) (pr-str cs))
      (is (= ["limit"] (:contested beta)) "a field two documents disagree on is proposed by neither"))
    (testing "a personal value is the owner's to read back, kept in the vault — never the log, the projection or a passage"
      (is (= "beta@bank.de" (get-in beta [:properties "email"])))
      (let [log (pr-str (:events (graphs/events-after gid 0)))
            rows (pr-str (proj/rows @graphs/sessions-db "SELECT data FROM nodes WHERE graph=?" gid))]
        (is (not (str/includes? log "beta@bank.de")) "nor through a definition, a contradiction or a question")
        (is (not (str/includes? rows "beta@bank.de"))))
      (is (some #(str/includes? (str (:personal-quote %)) "beta@bank.de") (:passages beta)) "its owner reads the quote whole")
      (is (not-any? #(str/includes? (str (:quote %)) "beta@bank.de") (:passages beta)) "what a card writes as evidence is redacted")
      (is (not (str/includes? (pr-str (conversations/listed {:graph D2})) "beta@bank.de")) "nor reaches a conversation"))
    (testing "against the graph: a node it holds is that node, its other value a contradiction the graph wins"
      (is (= "acme" (:existing acme)))
      (is (nil? (get-in acme [:properties "limit"])) "the graph's 50 000 stands")
      (is (nil? (get-in acme [:properties "email"])) "a personal value never edits a node the graph holds: its reference would go")
      (let [x (first (filter #(= "acme" (:id %)) xs))]
        (is (= "50000" (:graph-value x)))
        (is (= "a-vera" (:graph-by x)))))
    (testing "a node of another type under the id is not the candidate's"
      (is (nil? (:existing (first (by "gamma"))))))
    (testing "a merge by name keeps both values: a contradiction, not one dropped"
      (is (some #(and (= "Delta: limit" (:about %)) (= #{"1" "2"} (set (map :value (:sides %))))) xs) (pr-str (map :about xs))))
    (testing "two-step links: the engine's pair, judged into one of the ontology's relations"
      (is (some #(and (= "link" (:kind %)) (= "serves" (get-in % [:proposal :type]))) cs)))
    (testing "accept everything: questions put to people as a conversation on the graph, once"
      (is (= 1 (conv-count D2)))
      (#'s/settle-step (s/run-of (run-id gid)) (merge (#'s/meta-of gid) (#'s/plan-of gid)) 99)
      (is (= 1 (conv-count D2)) "its key: never twice")
      (is (empty? (:questions (s/candidates gid))) "asked: no question card"))
    (testing "read through: the documents' text is no longer kept"
      (is (nil? (ffirst (proj/rows @graphs/sessions-db "SELECT input FROM session_meta WHERE graph=?" gid)))))
    (testing "a contradiction's answer: a Decision, and only the winner proposed"
      (let [x (first (filter #(= "Beta: limit" (:about %)) xs))
            twenty (some #(when (= "20" (:value %)) (:passage %)) (:sides x))
            r (s/decide! gid "a-vera" (:contradiction x) twenty "the policy is newer")]
        (is (some? twenty) (pr-str x))
        (is (= 20 (get-in r [:candidate :properties "limit"])) "typed as the field wants")
        (let [kg (:kg (graphs/kg-of gid))
              d (first (filter #(= "answered" (get-in % [:properties "outcome"])) (vals (:concepts kg))))]
          (is (= "a-vera" (get-in d [:properties "by"])))
          (is (some #(and (= :chose (:type %)) (= twenty (:to %))) (:edges kg))))
        (is (:error (s/decide! gid "a-vera" (:contradiction x) twenty nil)) "decided once")))
    (testing "«Keep the graph's»: the document's value leaves the proposal for every later read"
      (let [x (first (filter #(= "acme" (:id %)) xs))]
        (is (map? (s/decide! gid "a-vera" (:contradiction x) nil nil)))
        (let [a (first (filter #(= "acme" (:id %)) (:candidates (s/candidates gid))))]
          (is (nil? (get-in a [:properties "limit"])) (pr-str a)))))
    (testing "an accepted card: what it became, by whom — once"
      (is (= :ok (s/decided! gid "a-vera" (:candidate beta) "accepted" {:graph D2 :id "beta"} nil)))
      (let [c (get-in (:kg (graphs/kg-of gid)) [:concepts (:candidate beta)])]
        (is (= "accepted" (get-in c [:properties "status"])))
        (is (= {"graph" D2 "id" "beta"} (get-in c [:properties "became"]))))
      (is (:error (s/decided! gid "a-vera" (:candidate beta) "rejected" nil nil)) "a decided candidate is decided no more"))
    (testing "decided after its card was accepted: the candidate comes back with what it became"
      (let [delta (first (filter #(= "Delta: limit" (:about %)) xs))
            cid (:candidate delta)]
        (s/decided! gid "a-vera" cid "accepted" {:graph D2 :id "delta"} nil)
        (let [r (s/decide! gid "a-vera" (:contradiction delta) (some #(when (= "2" (:value %)) (:passage %)) (:sides delta)) nil)]
          (is (= {:graph D2 :id "delta"} (get-in r [:candidate :became])) (pr-str r))
          (is (= 2 (get-in r [:candidate :properties "limit"]))))))
    (testing "status carries the reading's «accept everything»"
      (is (true? (:auto (s/status gid))))))
  (reset! @#'s/ask fake))

(deftest without-accept-everything-questions-wait-as-cards
  (seed-clients!)
  (let [before (conv-count D2)
        gid (read-clients! {})]
    (is (= before (conv-count D2)) "nothing posted to the team by itself")
    (let [qs (:questions (s/candidates gid))]
      (is (= 1 (count qs)))
      (is (= "beta" (:concept (first qs))))
      (is (not (str/includes? (str (:text (first qs))) "beta@bank.de")) "scrubbed as the rest")))
  (reset! @#'s/ask fake))

(deftest an-ontology-graph-takes-types-and-relations-with-its-perspective
  (seed-clients!)
  (let [seen (atom nil)]
    (reset! @#'s/ask (fn [{:keys [system task] :as x}]
                       (if (str/includes? system "ВИДЫ вещей")
                         (do (reset! seen [system task])
                             {:text (json/write-str {:types [{:id "Branch" :label "Филиал" :description "отделение" :evidence "Филиал банка"
                                                              :fields {"l/100km" {:value "number"} "max speed" {:value "number"}}}]
                                                     :relations [{:id "located-in" :label "находится в" :from "Customer" :to "Branch" :evidence "клиент филиала"}]})
                              :tokens-in 1 :tokens-out 1 :ms 1})
                         (clients-fake x))))
    (let [{gid :session} (s/start-read! (:id vera) O2 [{:name "o.md" :text "Филиал банка обслуживает клиент филиала."}] "o" nil {:perspective "business"})]
      (s/tick!)
      (is (= "done" (wait-state gid #{"done" "failed"} 10000)) (str (s/status gid)))
      (is (str/includes? (first @seen) "КАК РАБОТАЕТ БИЗНЕС") "the file card's perspective")
      (is (= "design" (second @seen)))
      (is (= #{"type" "relation"} (set (map :kind (:candidates (s/candidates gid))))))
      (testing "a field's name is a text: the page's reader takes no «:l/100km» and no «:max speed»"
        (is (= {"l/100km" {"value" "number"} "max speed" {"value" "number"}}
               (get-in (first (filter #(= "type" (:kind %)) (:candidates (s/candidates gid)))) [:proposal :fields])))))
    (reset! @#'s/ask fake)))

(deftest a-conversations-session-is-never-expired-by-days
  (seed-clients!)
  (let [[_ cv] (conversations/start! D2 {:target {:kind "graph"} :text "обсудим" :author vera})
        [_ other] (conversations/start! home {:target {:kind "graph"} :text "чужое" :author vera})
        {gid :session} (s/start-read! (:id vera) D2 [doc-a] "conv" nil {:conversation [D2 (:id cv)]})]
    (s/stop! gid)
    (proj/exec! @graphs/sessions-db "UPDATE session_meta SET changed=0 WHERE graph=?" gid)
    (s/expire!)
    (is (some? (#'s/meta-of gid)) "kept while its conversation is")
    (testing "a start pins only to a conversation of its own home graph"
      (is (nil? (:conversation (#'s/opts-of {:graph D2 :conversation {:graph home :id (:id other)}} vera))))
      (is (= [D2 (:id cv)] (:conversation (#'s/opts-of {:graph D2 :conversation {:graph D2 :id (:id cv)}} vera)))))))

(deftest a-failed-attempts-tokens-count
  (seed!)
  (reset! @#'s/backoff-ms 10)
  (try
    (let [n (atom 0)]
      (reset! @#'s/ask (fn [x] (if (and (part? x) (< (swap! n inc) 3)) {:text "no json" :tokens-in 700 :tokens-out 300 :ms 1} (fake x))))
      (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "tokens")]
        (is (= "done" (drive! gid #{"done" "failed"} 10000)))
        (is (>= (:tokens (s/status gid)) 2000) (str "two failed attempts' 2 000 counted: " (:tokens (s/status gid))))))
    (testing "the estimate: no link calls for an ontology graph"
      (is (< (:tokens (s/estimate [doc-a] nil true)) (:tokens (s/estimate [doc-a] nil false)))))
    (finally (reset! @#'s/backoff-ms 15000) (reset! @#'s/ask fake))))

(deftest a-slice-1-session-is-read-never-continued
  (seed!)
  (reset! @#'s/ask fake)
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a doc-b] "h1")
        id (run-id gid)]
    ;; as slice 1 left it: no reading options, two steps besides the parts, stopped after a part
    (proj/exec! @graphs/sessions-db "UPDATE session_meta SET opts=NULL WHERE graph=?" gid)
    (proj/exec! @graphs/sessions-db "UPDATE runs SET state='stopped', cursor=2, total=4 WHERE id=?" id)
    (is (= 2 (:parts (s/status gid))) "its parts counted as slice 1 counted them")
    (is (false? (:resumable (s/status gid))))
    (is (false? (s/resume! gid)))
    (is (= 409 (first (s/api {:id (:id vera)} {:op "resume" :session gid}))) "refused, saying why")
    (is (re-find #"session-1.0" (str (:error (s/decided! gid "a-vera" "c-1-0" "accepted" nil nil)))) "no decision written to it")
    ;; … or RUNNING when the server was upgraded: taken over, and the log says what became of it
    (proj/exec! @graphs/sessions-db "UPDATE runs SET state='running', holder='old-process', heartbeat=? WHERE id=?" (System/currentTimeMillis) id)
    (let [lines (atom [])
          said? #(some (fn [l] (and (str/includes? l id) (str/includes? l "failed") (str/includes? l "session-1.0"))) @lines)]
      (with-redefs [log/log (fn [& xs] (swap! lines conj (str/join " " xs)))]
        (is (pos? (s/recover!)))
        (s/tick!)
        (is (= "failed" (wait-state gid #{"failed" "done"} 5000)) "a run taken up again fails, never writes its old steps anew")
        (loop [i 0] (when (and (< i 100) (not (said?))) (Thread/sleep 20) (recur (inc i)))))
      (is (said?) (str "the failure is in the log, with its reason: " (pr-str @lines))))
    (is (str/starts-with? (str (:error (s/status gid))) "session-1.0"))))

(defn- big-session
  "A session graph of `n` parts, as a run leaves it: a turn, a step and a tool
   call each, 15 candidates and passages, a contradiction and a question a part."
  [n]
  (let [nd (fn [id kind ps] [id {:id id :kind kind :title id :properties ps}])
        ks (range (+ n 4))]
    {:concepts (into {} (concat
                         (for [j (range n)] (nd (str "d0-p" j) :Part {"index" j}))
                         (mapcat (fn [k]
                                   (concat [(nd (str "t-" k) :Turn {"index" k "who" "assistant" "message" (str "part " k) "at" "2026-12-24T10:00:00Z"})
                                            (nd (str "s-" k) :Step {"index" 0 "tokens-in" 100 "tokens-out" 20 "duration" 5})
                                            (nd (str "tc-" k) :ToolCall {"tool" "read-part" "status" "ok"})
                                            (nd (str "x-" k "-0") :Contradiction {"status" "open"}) (nd (str "qn-" k "-0") :Question {"status" "open"})]
                                           (mapcat (fn [i] [(nd (str "c-" k "-" i) :Candidate {"kind" "node" "status" "open"})
                                                            (nd (str "q-" k "-" i) :Passage {"quote" "x"})]) (range 15)))) ks)))
     :edges (into #{} (mapcat (fn [k]
                                (concat [{:from (str "s-" k) :type :step-of :to (str "t-" k)} {:from (str "tc-" k) :type :call-of :to (str "s-" k)}]
                                        (mapcat (fn [i] [{:from (str "tc-" k) :type :produced :to (str "c-" k "-" i)} {:from (str "tc-" k) :type :produced :to (str "q-" k "-" i)}
                                                         {:from (str "c-" k "-" i) :type :supported-by :to (str "q-" k "-" i)} {:from (str "q-" k "-" i) :type :quotes :to (str "d0-p" k)}])
                                                (range 15))))) ks)}))

(deftest a-400-part-sessions-transcript-is-read-at-once
  ;; every Step scanned for each turn and every edge for each Step: 59 s at 200 parts — and the page asks for the trajectory every 5 s
  (seed!)
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "big")
        kg (big-session 400)
        in-2s (fn [f] (deref (future (f)) 2000 :too-slow))]
    (proj/exec! @graphs/sessions-db "UPDATE runs SET state='done', cursor=404, total=404 WHERE graph=?" gid)
    (with-redefs [graphs/kg-of (fn [_] {:kg kg})]
      (let [tj (in-2s #(s/trajectory gid)) ts (in-2s #(s/transcript gid))]
        (is (not= :too-slow tj) "the trajectory in under 2 s")
        (when (map? tj)
          (is (= 404 (count (:steps tj))))
          (is (= [15 15 1 1] ((juxt (comp count :candidates) :passages (comp count :contradictions) (comp count :questions)) (:produced (nth (:steps tj) 7)))) "each step its own"))
        (is (not= :too-slow ts) "the transcript in under 2 s")
        (when (vector? ts)
          (is (= (range 404) (map :index ts)))
          (is (every? #(= [1 1] [(count (:steps %)) (count (:calls (first (:steps %))))]) ts) "each turn its own step, each step its own call")
          (is (= "tc-7" (get-in ts [7 :steps 0 :calls 0 :id]))))))))

(deftest a-prefixed-relation-is-named-whole-to-the-model
  (is (str/includes? (reading/pairs-block (fn [_] {:title "x"}) [{:a "a" :b "b" :from "a" :to "b" :why [] :fits [:core/owned-by]}] nil)
                     "core/owned-by")))

;; --- the verification's findings (2026-12-24) --------------------------------------------

(def ^:private old-model "urn:test:sessions:session-model-1.0.0")

(deftest a-real-slice-1-session-graph-is-read-never-continued
  (seed!)
  (when-not (graphs/exists? old-model)
    (let [evs (#'demos/read-log (slurp "test/loretile/server/fixtures/session-model-1.0.0.ru.edn" :encoding "UTF-8"))]
      (is (nil? (:error (graphs/append! old-model (mapv #(assoc % :ev/ns old-model) evs) 0))) "the 1.0.0 ontology as it shipped")))
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a] "h1-real")
        id (run-id gid)
        t (System/currentTimeMillis)
        ev (fn [eid ops] {:ev/id eid :ev/ns gid :ev/actor "assistant" :ev/ts t :ev/recorded t :ev/type :change :ops ops})
        nd (fn [nid kind ps] [:node-set nid {:kind kind :status :accepted :title nid :properties ps}])
        ed (fn [a r b] [:edge-set a r b {:status :accepted}])]
    ;; written as slice 1 wrote it: a passage with no kind, `became` a text, no reading options
    (is (nil? (:error (binding [graphs/*session-run* true]
                        (graphs/append! gid [(ev "h1-0a" [[:graph-set {:ontology old-model :title "h1"}]])
                                             (ev "h1-0b" [(nd "d0" :Document {"source" "src-a" "document-kind" "other"})
                                                          (nd "d0-p0" :Part {"index" 0}) (ed "d0-p0" :part-of "d0")])
                                             (ev "h1-1" [(nd "q-1-0" :Passage {"quote" "Термин: Скоринг — оценка заёмщика"}) (ed "q-1-0" :quotes "d0-p0")
                                                         (nd "c-1-0" :Candidate {"kind" "node" "status" "open" "became" "x"
                                                                                 "proposal" "{\"id\":\"scoring\",\"title\":\"Скоринг\",\"type\":\"Concept\"}"})
                                                         (ed "c-1-0" :supported-by "q-1-0")
                                                         (nd "t-1" :Turn {"index" 1 "who" "assistant" "message" "handbook.md · 1/1"})])] nil))))
        "a slice-1 session graph on its own 1.0.0 copy")
    (proj/exec! @graphs/sessions-db "UPDATE session_meta SET opts=NULL WHERE graph=?" gid)
    (proj/exec! @graphs/sessions-db "UPDATE runs SET state='stopped', cursor=2, total=3 WHERE id=?" id)
    (testing "read: its cards, passages and transcript"
      (is (= "Скоринг" (:title (first (:candidates (s/candidates gid))))))
      (is (= "Термин: Скоринг — оценка заёмщика" (:quote (first (:passages (first (:candidates (s/candidates gid))))))))
      (is (= 1 (count (s/transcript gid))))
      (is (= 1 (:parts (s/status gid))) "its parts as slice 1 counted them")
      (is (= ["setup" "part" "merge"] (mapv :kind (:steps (s/trajectory gid)))) "its trajectory: slice 1's steps, labelled as such"))
    (testing "never continued, never written: saying why"
      (is (false? (:resumable (s/status gid))))
      (is (= 409 (first (s/api {:id (:id vera)} {:op "resume" :session gid}))))
      (is (re-find #"session-1.0" (str (:error (s/decided! gid "a-vera" "c-1-0" "accepted" {:graph home :id "scoring"} nil))))))))

(deftest every-personal-value-is-scrubbed-from-every-quote
  (seed-clients!)
  (keyed!)
  (reset! @#'s/ask (fn [{:keys [system user] :as x}]
                     (if (or (str/includes? system "одно и то же") (str/includes? system "Для КАЖДОЙ пары"))
                       (clients-fake x)
                       ;; one sentence names two customers; each candidate quotes it whole
                       {:text (json/write-str {:candidates [{:id "anna" :title "Anna" :type "Customer" :definition "клиент"
                                                             :properties {:email "anna@bank.de" :limit 10 :note "пишет с anna@bank.de"}
                                                             :quote "Anna (anna@bank.de) и Boris (boris@bank.de) — лимит 10"}
                                                            {:id "boris" :title "Boris" :type "Customer" :definition "клиент"
                                                             :properties {:email "boris@bank.de" :limit 10}
                                                             :quote "Anna (anna@bank.de) и Boris (boris@bank.de) — лимит 10"}]})
                        :tokens-in 1 :tokens-out 1 :ms 1})))
  (let [{gid :session} (s/start-read! (:id vera) D2 [{:name "two.md" :text "Anna и Boris."}] "two" nil {})]
    (s/tick!)
    (is (= "done" (wait-state gid #{"done" "failed"} 10000)) (str (s/status gid)))
    (let [log (pr-str (:events (graphs/events-after gid 0)))]
      (is (not (str/includes? log "anna@bank.de")) "the other person's e-mail is not in the passage either")
      (is (not (str/includes? log "boris@bank.de")))
      (is (str/includes? log "лимит 10") "a short number is no personal value: the words around stay"))
    (is (= "пишет с […]" (get-in (first (filter #(= "anna" (:id %)) (:candidates (s/candidates gid)))) [:properties "note"]))
        "a plain field's text scrubbed too"))
  (reset! @#'s/ask fake))

(deftest a-question-decided-is-offered-no-more
  (seed-clients!)
  (let [gid (read-clients! {})
        [q] (:questions (s/candidates gid))]
    (is (= :ok (s/question-decided! gid "a-vera" (:question q) "dismissed" nil)))
    (is (empty? (:questions (s/candidates gid))) "dismissed: not offered again")
    (is (:error (s/question-decided! gid "a-vera" (:question q) "asked" nil)) "decided once")
    (is (= 400 (first (s/api {:id (:id vera)} {:op "question" :session gid :question "qn-x" :outcome "asked"}))) "no such question"))
  (reset! @#'s/ask fake))

(deftest a-merge-by-name-carries-what-only-the-losers-say
  (seed-clients!)
  (keyed!)
  ;; three documents name «Omega» under three ids: one gives a limit of 1, one of 2 and an e-mail, one of 3
  (reset! @#'s/ask (fn [{:keys [system user] :as x}]
                     (if (or (str/includes? system "одно и то же") (str/includes? system "Для КАЖДОЙ пары"))
                       (clients-fake x)
                       (let [[_ id lim mail] (re-find #"Omega (\S+) (\d+)(?: (\S+))?" (subs user (str/index-of user "Часть ")))]
                         {:text (json/write-str {:candidates [{:id id :title "Omega" :type "Customer" :definition "клиент"
                                                               :properties (cond-> {:limit (Long/parseLong lim)} mail (assoc :email mail))
                                                               :quote (str "Omega " id)}]})
                          :tokens-in 1 :tokens-out 1 :ms 1}))))
  (let [{gid :session} (s/start-read! (:id vera) D2 [{:name "1.md" :text "Omega o1 1"} {:name "2.md" :text "Omega o2 2 omega@x.de"}
                                                     {:name "3.md" :text "Omega o3 3"}] "omega" nil {})]
    (s/tick!)
    (is (= "done" (wait-state gid #{"done" "failed"} 10000)) (str (s/status gid)))
    (let [{cs :candidates xs :contradictions} (s/candidates gid)
          om (filter #(= "Omega" (:title %)) cs)
          x (filter #(= "Omega: limit" (:about %)) xs)]
      (is (= 1 (count om)) "one Omega")
      (is (= "omega@x.de" (get-in (first om) [:properties "email"])) "a loser's personal value carried, from the vault")
      (is (= 1 (count x)) "ONE contradiction for the field, not one a loser")
      (is (= #{"1" "2" "3"} (set (map :value (:sides (first x))))) "every value a side")))
  (reset! @#'s/ask fake))

(def ^:private model-1-1 "urn:test:sessions:session-model-1.1.0")

(deftest a-session-on-an-older-ontology-copy-is-continued
  ;; a session started before 1.2.0: its copy (fixed at creation, never synced) lacks the Step's
  ;; `calls`, `model`, `task`, `reply-chars`, `retries` — the run taken over takes the current copy first
  (seed!)
  (reset! @#'s/ask fake)
  (when-not (graphs/exists? model-1-1)
    (let [evs (#'demos/read-log (slurp "test/loretile/server/fixtures/session-model-1.1.0.ru.edn" :encoding "UTF-8"))]
      (is (nil? (:error (graphs/append! model-1-1 (mapv #(assoc % :ev/ns model-1-1) evs) 0))) "the 1.1.0 ontology as it shipped")))
  (let [{gid :session} (s/start-read! (:id vera) home [doc-a doc-b] "older copy")
        id (run-id gid)
        tok (s/take! id "old-process")
        r (s/run-of id) m (merge (#'s/meta-of gid) (#'s/plan-of gid))
        old-setup (mapv (fn [e] (update e :ops (fn [ops] (mapv (fn [[o a :as op]] (if (= :graph-set o) [o (assoc a :ontology model-1-1)] op)) ops))))
                        (#'s/setup-events r m))]
    (is (= :ok (s/commit! r tok 0 old-setup)))
    (is (= model-1-1 (get-in (graphs/heads gid) [:ontology :graph])) "made on the 1.1.0 copy")
    ;; that process stopped: this one takes the run over at step 1
    (proj/exec! @graphs/sessions-db "UPDATE runs SET heartbeat=0 WHERE id=?" id)
    (s/tick!)
    (is (= "done" (wait-state gid #{"done" "failed"} 10000)) (str (s/status gid)))
    (is (= s/ontology (get-in (graphs/heads gid) [:ontology :graph])) "on the session ontology's current copy")
    (is (= (:last-id (graphs/kg-of s/ontology)) (get-in (graphs/heads gid) [:ontology :version])))
    (is (= 1 (:calls (second (:steps (s/trajectory gid))))) "its steps record their calls")))
