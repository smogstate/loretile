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
            [loretile.server.demos :as demos]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.mcp :as mcp]
            [loretile.server.projection :as proj]
            [loretile.server.sessions :as s]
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
  (if (str/includes? system "одно и то же")
    {:text "{\"same\": true, \"why\": \"один комитет\"}" :tokens-in 10 :tokens-out 5 :ms 1}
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
    (let [cs (s/candidates gid)
          by (group-by :title cs)]
      (testing "the candidates of both documents, one committee — the engine merged the same name"
        (is (= #{"Кредитный комитет" "Скоринг" "Залог"} (set (keys by))) (pr-str (map :title cs)))
        (is (= #{"handbook.md" "policy.md"} (set (map :doc (:passages (first (by "Кредитный комитет")))))) "it cites both documents")
        (is (every? #(seq (:passages %)) cs) "no candidate without a passage"))
      (testing "the status counts them off the projection"
        (is (= (count cs) (:candidates (s/status gid)))))
      (testing "the transcript: a turn, step and tool call per model call"
        (let [ts (s/transcript gid)]
          (is (= 3 (count ts)) "two parts and the merge")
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
      (is (= 3 (count (s/transcript gid))) "each part once")))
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
          (is (= 2 (count (s/candidates gid))) "the part was read, not skipped"))))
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
          (is (= why (:error (s/status gid)))))))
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
          (is (= 1 (count (s/candidates gid))) "judged the same after the retry: merged"))))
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
        (is (= 403 (first (call {:path "/api/patch" :type "application/json"
                                 :json (str "{\"graph\":\"" gid "\",\"id\":\"p-1\",\"set\":{\"title\":\"x\"}}")}))))
        (is (= 403 (first (call {:path "/api/patch" :type "application/json"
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
    (is (= "changeset-evil" (:id (first (s/candidates gid)))) "a model's slug made a safe id: no reserved prefix"))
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
