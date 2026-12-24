(ns loretile.server.sessions
  "The assistant's SESSIONS on the server (wiki/AI-Platform.md §§ 3c–3d,
   harness slice 1): a sitting that reads large or several documents does it
   HERE, in a RUN that survives the tab, writing what it learns into a SESSION
   GRAPH (urn:loretile:session:<id>, typed by the session ontology
   urn:loretile:model:session) in the sessions database — its own SQLite file
   (graphs/sessions-db), the same event store, projection and guard.

   TWO KINDS OF STATE, two places: the run's CONTROL state is a row of `runs`
   (state, lease holder + fencing token, heartbeat, cursor, attempts, tokens
   spent, next run time, last error — updated in place, often); its MEANING is
   the session graph (documents, parts, passages, candidates, contradictions,
   the transcript — appended once). Every step is WRITTEN TO THE GRAPH FIRST,
   then the cursor moves: a crash between the two re-runs the step, whose
   events carry the same ids and are skipped (graphs/append! knows them). A
   run whose heartbeat stops is TAKEN OVER — the token goes up, and the old
   holder's late write is refused: `commit!` checks the token and writes under
   the run's lock, and `take!` takes that lock too, so no takeover falls
   between the check and the write (one server process per file —
   `claim-holder!` refuses a second — so that lock is the whole story).

   The model failing for a while (unreachable, a timeout, 429/5xx, the cap's
   count unreadable, a reply with no JSON) puts the run to `waiting` with an
   exponential backoff, at most `retries-max` times per step; then the RUN
   fails, saying why — never a «done» with parts skipped. No model configured,
   or one refusing the request (4xx): failed at once. The daily cap: waiting a
   minute at a time — but only within the UTC day it was reached; the day
   over, the run stops (no spending tomorrow's budget unasked) and can be
   resumed.

   A session is PRIVATE TO THE PERSON WHO STARTED IT (`owner-of`; access/role
   gives nobody else a role on it — no group, no «everyone», no admin) and
   never in the Graphs view. With sign-in OFF there are no people to keep
   apart — the author id is whatever a browser says — so a session is also
   bound to the starting browser's secret (`browser`, a cookie main makes):
   another browser naming the same author reads none of it. Not kept, a
   session is deleted [:sessions :days] after its last write (`expire!`).
   Its documents' texts (session_meta) and passages (the graph) are kept
   UNVAULTED for those days: a quote of personal data is not recognised here
   (candidates have no types yet) — slice 2.

   ponytail: one loop polls `runs` every second and runs each run it takes on
   a virtual thread — ONE SCHEDULER for watches, sittings and reminders
   (§ 3d) is a later slice; the documents' texts are kept in `session_meta`
   for a resume (a run reads them again, once), never in the graph."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.server.projection :as proj]
            [loretile.fold :as fold]
            [loretile.profile :as profile]
            [loretile.schema :as schema]))

(def ontology (schema/model-id "session"))
(def read-kind "read-documents")
(def chunk-chars "A part's size — as the browser's intake cuts (chat/chunk-chars)." 20000)
(def memory-max "Candidates of the session handed to the model with each part, at most." 40)
(def merge-pairs-max "Ambiguous pairs one merge asks the model about, at most." 12)
(def retries-max "A step the model failed for a while is tried at most this many times; then the run fails." 6)

(defonce lease-ms (atom 30000))     ; a heartbeat older than this: the run is taken over (tests shorten it)
(defonce tick-ms (atom 1000))       ; how often the loop looks for runs
(defonce backoff-ms (atom 15000))   ; the first wait after a failed model call; doubled each time, at most `backoff-max-ms`
(def ^:private backoff-max-ms (* 15 60000))
(def ^:private cap-wait-ms 60000)   ; a capped run looks again a minute later
(defonce holder (str "p-" (random-uuid)))   ; this process, as a lease holder
(defonce ^:private ask (atom nil))  ; the model call (main/model-ask!), given at start

(defn- now [] (System/currentTimeMillis))
(defn- today "The UTC day, as the cap counts (llm-cap)." [] (str (java.time.LocalDate/now java.time.ZoneOffset/UTC)))
(defn- setting [k default] (long (or (config/get-in-config [:sessions k]) default)))

;; --- the sessions database's own tables ---------------------------------------------

(defonce ^:private made (atom nil))

(defn- db []
  (let [d (do (graphs/event-store "urn:loretile:session:_") @graphs/sessions-db)]
    (when-not (identical? @made (:conn d))
      (doseq [sql ["CREATE TABLE IF NOT EXISTS session_meta (graph TEXT PRIMARY KEY, owner TEXT, browser TEXT, home TEXT, title TEXT,
                     created INTEGER, changed INTEGER, kept INTEGER NOT NULL DEFAULT 0, documents INTEGER,
                     offered INTEGER NOT NULL DEFAULT 0, offered_at INTEGER, input TEXT,
                     workspace TEXT)"   ; workspace: unused until workspaces slice 1 — here now, so no migration then
                   "CREATE INDEX IF NOT EXISTS session_meta_owner ON session_meta (owner, changed)"
                   ;; the run's CONTROL state — nothing else (§ 3d)
                   "CREATE TABLE IF NOT EXISTS runs (id TEXT PRIMARY KEY, graph TEXT, kind TEXT, state TEXT, holder TEXT,
                     token INTEGER NOT NULL DEFAULT 0, heartbeat INTEGER, cursor INTEGER NOT NULL DEFAULT 0, total INTEGER,
                     attempts INTEGER NOT NULL DEFAULT 0, tokens INTEGER NOT NULL DEFAULT 0, day TEXT,
                     next_run INTEGER, error TEXT, changed INTEGER, workspace TEXT)"
                   "CREATE INDEX IF NOT EXISTS runs_state ON runs (state)"
                   "CREATE INDEX IF NOT EXISTS runs_graph ON runs (graph)"
                   ;; which server process holds the file: one at a time (`claim-holder!`)
                   "CREATE TABLE IF NOT EXISTS holders (holder TEXT PRIMARY KEY, pid INTEGER, started INTEGER, heartbeat INTEGER)"]]
        (proj/exec! d sql))
      (reset! made (:conn d)))
    d))

(defn- q [sql & ps] (apply proj/rows (db) sql ps))
(defn- x! [sql & ps] (apply proj/exec! (db) sql ps))

(def ^:private run-cols [:id :graph :kind :state :holder :token :heartbeat :cursor :total :attempts :tokens :day :next_run :error :changed])

(defn run-of "Run `id`'s row as a map, or nil." [id]
  (some->> (first (q (str "SELECT " (str/join "," (map name run-cols)) " FROM runs WHERE id=?") id)) (zipmap run-cols)))

(defn- run-of-graph [gid]
  (some-> (ffirst (q "SELECT id FROM runs WHERE graph=? ORDER BY changed DESC LIMIT 1" gid)) run-of))

(defn owner-of "Who started session graph `gid` (their person id), or nil." [gid]
  (ffirst (q "SELECT owner FROM session_meta WHERE graph=?" gid)))

(defn- meta-of
  "Session `gid`'s record — never its documents' texts (`input-of` reads those, once per run)."
  [gid]
  (when-let [[o b h t c ch k n off] (first (q "SELECT owner, browser, home, title, created, changed, kept, documents, offered FROM session_meta WHERE graph=?" gid))]
    {:owner o :browser b :home h :title t :created c :changed ch :kept (= 1 k) :documents n :offered (= 2 off)}))

(defn- input-of "The documents a run reads, parsed." [gid]
  (some-> (ffirst (q "SELECT input FROM session_meta WHERE graph=?" gid)) edn/read-string))

;; --- the plan: the same parts every time from the same texts -------------------------

(defn parts-of
  "The documents' parts in reading order: [{:doc i :part j :n parts-of-doc :text :from :to}]."
  [docs]
  (vec (for [[i d] (map-indexed vector docs)
             :let [ps (fold/text-chunks (str (:text d)) chunk-chars)]
             [j p] (map-indexed vector ps)]
         (assoc p :doc i :part j :n (count ps)))))

(defn- plan-of
  "Run of session `gid`: its documents and their parts — read and cut ONCE per run."
  [gid]
  (let [docs (:documents (input-of gid))] {:docs docs :parts (parts-of docs)}))

;; --- writing a step: the graph first, then the cursor --------------------------------

(defonce ^:private run-locks (atom {}))
(defn- run-lock [id] (or (get @run-locks id) (get (swap! run-locks update id #(or % (Object.))) id)))

(defn- event [gid id ops]
  (let [t (now)]
    {:ev/id id :ev/ns gid :ev/actor "assistant" :ev/ts t :ev/recorded t :ev/type :change :ops (vec ops)}))

(defn commit!
  "Step `cursor` of run `id` (holding fencing `token`) written: `events` into
   its session graph FIRST, then the cursor moved to `cursor`+1 and `tokens`
   added to its spend — both only while the token is still the run's (a run
   taken over refuses the old holder's late write: :stale, nothing written;
   `take!` waits on the same lock). A refusal of the guard throws (the run
   fails, its error kept). → :ok | :stale."
  [{:keys [id graph]} token cursor events & [tokens]]
  (locking (run-lock id)
    (if (not= token (:token (run-of id)))
      :stale
      (let [r (when (seq events) (binding [graphs/*session-run* true] (graphs/append! graph (vec events) nil)))]
        (when (:error r) (throw (ex-info (str "the session graph refused step " cursor ": " (pr-str (:error r))) {:refused r})))
        (x! "UPDATE runs SET cursor=?, attempts=0, tokens=tokens+?, heartbeat=?, changed=? WHERE id=? AND token=?"
            (inc cursor) (long (or tokens 0)) (now) (now) id token)
        (x! "UPDATE session_meta SET changed=? WHERE graph=?" (now) graph)
        :ok))))

(defn take!
  "Take run `id` for holder `who` when it is free to take — queued, waiting
   past its next run time, or running with a heartbeat older than the lease —
   with a NEW fencing token. Under the run's lock: never between a holder's
   token check and its write (`commit!`). → the token, or nil."
  [id who]
  (locking (run-lock id)
    (let [t (now)]
      (proj/transact! (db)
                      #(when (pos? (x! "UPDATE runs SET state='running', holder=?, token=token+1, heartbeat=?, changed=?
                                        WHERE id=? AND (state='queued' OR (state='waiting' AND next_run<=?)
                                                        OR (state='running' AND heartbeat<?))"
                                       who t t id t (- t @lease-ms)))
                         (:token (run-of id)))))))

(defn heartbeat! "Run `id` still held with `token`: its heartbeat now. → true while it is." [id token]
  (pos? (x! "UPDATE runs SET heartbeat=? WHERE id=? AND token=? AND state='running'" (now) id token)))

(defn stop!
  "Session `gid`'s run stops at its next step (a step under way still writes).
   → true when there was one to stop."
  [gid]
  (pos? (x! "UPDATE runs SET state='stopped', changed=? WHERE graph=? AND state IN ('queued','running','waiting')" (now) gid)))

(defn resume!
  "Session `gid`'s stopped or failed run queued again from its cursor, its
   attempts and error cleared. → true when there was one to resume."
  [gid]
  (let [n (x! "UPDATE runs SET state='queued', attempts=0, error=NULL, day=NULL, next_run=NULL, changed=?
               WHERE graph=? AND state IN ('stopped','failed') AND cursor<total" (now) gid)]
    ;; its candidates offered again once it ends: what it reads next is new
    (when (pos? n) (x! "UPDATE session_meta SET offered=0 WHERE graph=?" gid))
    (pos? n)))

(defn- set-state!
  "Run `id`, still RUNNING under `token`, to `state` — never over a stop
   (or a takeover) that came meanwhile."
  [id token state & [error next-run]]
  (x! "UPDATE runs SET state=?, error=?, next_run=?, changed=? WHERE id=? AND token=? AND state='running'"
      state error next-run (now) id token))

;; --- what the session graph holds ----------------------------------------------------

(defn- kg-of [gid] (:kg (graphs/kg-of gid)))
(defn- of-kind [kg k] (filter #(= k (:kind %)) (vals (:concepts kg))))
(defn- props [n] (:properties n))
(defn- edges-from [kg id rel] (keep #(when (and (= id (:from %)) (= rel (:type %))) (:to %)) (:edges kg)))
(defn- proposal [n] (try (json/read-str (str (get (props n) "proposal")) :key-fn keyword) (catch Exception _ {})))

(defn- open-candidates [kg] (filter #(= "open" (get (props %) "status")) (of-kind kg :Candidate)))

(defn- ordered-id
  "A candidate's place in reading order: c-<step>-<k>."
  [id]
  (mapv #(Long/parseLong %) (re-seq #"\d+" (str id))))

(defn- open-count
  "Session `gid`'s open candidates, counted by the projection — no graph built."
  [gid]
  (or (when (graphs/exists? gid)
        (graphs/read-graph gid (fn [d _] (ffirst (proj/rows d "SELECT count(*) FROM nodes WHERE graph=? AND class='concepts' AND to_seq IS NULL
                                                               AND json_extract(data, '$.kind')=':Candidate'
                                                               AND json_extract(data, '$.properties.\"''status\"')='open'" gid)))))
      0))

(defn- doc-of-passage [kg pid]
  (let [part (first (edges-from kg pid :quotes))
        doc (first (edges-from kg part :part-of))]
    (get-in kg [:concepts doc :title])))

(defn candidates
  "Session `gid`'s open candidates as the assistant's cards take them: [{:id
   :title :definition :type :passages [{:quote :doc}] :candidate}], in reading order."
  [gid]
  (let [kg (kg-of gid)]
    (vec (for [c (sort-by (comp ordered-id :id) (open-candidates kg))
               :let [p (proposal c)]]
           (cond-> {:candidate (:id c) :id (:id p) :title (or (:title p) (:title c)) :definition (str (:definition p))
                    :passages (vec (for [pid (sort (edges-from kg (:id c) :supported-by))]
                                     {:quote (get (props (get-in kg [:concepts pid])) "quote") :doc (doc-of-passage kg pid)}))}
             (:type p) (assoc :type (:type p)))))))

(defn transcript
  "Session `gid`'s transcript: its turns in order, under each its steps and
   under each step its tool calls."
  [gid]
  (let [kg (kg-of gid)
        under (fn [kind rel parent] (sort-by #(get (props %) "index" 0)
                                             (filter #(some #{parent} (edges-from kg (:id %) rel)) (of-kind kg kind))))
        pick (fn [n ks] (into {:id (:id n)} (for [k ks :let [v (get (props n) k)] :when (some? v)] [(keyword k) v])))]
    (vec (for [t (sort-by #(get (props %) "index" 0) (of-kind kg :Turn))]
           (assoc (pick t ["index" "who" "message" "at"])
                  :steps (vec (for [s (under :Step :step-of (:id t))]
                                (assoc (pick s ["index" "status" "tokens-in" "tokens-out" "duration"])
                                       :calls (vec (for [c (filter #(some #{(:id s)} (edges-from kg (:id %) :call-of)) (of-kind kg :ToolCall))]
                                                     (pick c ["tool" "input" "status" "result" "graph" "duration"])))))))))))

(defn status
  "What a sitting shows of session `gid`: {:session :state :parts :done
   :candidates :title :error :documents :offered :tokens}. Reads no
   document text, builds no graph."
  [gid]
  (let [{:keys [state cursor total error tokens]} (run-of-graph gid)
        m (meta-of gid)
        n (- (or total 2) 2)]
    {:session gid :state state :title (:title m) :documents (:documents m) :home (:home m)
     :parts n :done (max 0 (min n (dec (or cursor 0)))) :error error :tokens (or tokens 0)
     :offered (:offered m) :resumable (boolean (and (#{"stopped" "failed"} state) (< (or cursor 0) (or total 0))))
     :candidates (open-count gid) :at (:changed m)}))

;; --- the model's part: prompts (Russian, as the app's) ---------------------------------

(defn- norm [s] (-> (str/lower-case (str s)) (str/replace "ё" "е") (str/replace #"[^\p{L}\p{N}]+" " ") str/trim))

(defn- slug
  "A model-supplied id made a safe node id: lower-case letters, digits and
   dashes only (no `:` — never a reserved prefix such as `changeset:`), at
   most 80; nothing left → `fallback`."
  [s fallback]
  (let [x (str/replace (norm s) " " "-")
        x (subs x 0 (min 80 (count x)))]
    (if (str/blank? x) fallback x)))

(defn- types-of
  "The home graph's node types: [[name label definition]], and its title."
  [home]
  (let [h (or (graphs/heads home) fold/empty-kg)
        p (fold/profile h)]
    {:title (or (get-in h [:graph :title]) home)
     :types (vec (for [t (profile/node-types p)] [(profile/qname (:id t)) (str (:label t)) (str (:description t))]))}))

(defn- memory
  "The candidates of the session RELEVANT to `text` — found by the
   projection's word search over their titles (graphs/search), the first
   `memory-max` — with one passage each."
  [gid kg text]
  (let [words (->> (str/split (norm text) #" ") (filter #(> (count %) 3)) distinct (take 300) (str/join " "))
        hits (when (seq words) (graphs/search gid words memory-max "hybrid" ["Candidate"]))
        cs (keep #(get-in kg [:concepts (first %)]) hits)]
    (for [c cs :when (= "open" (get (props c) "status"))]
      (let [p (proposal c) pid (first (sort (edges-from kg (:id c) :supported-by)))]
        {:id (:id p) :title (:title c) :type (:type p) :definition (:definition p) :passage pid
         :quote (get (props (get-in kg [:concepts pid])) "quote")}))))

(defn- part-system [home-title types]
  ;; i18n-ignore
  (str "Ты читаешь ОДНУ часть документа и выписываешь вещи, которые он называет, — для графа «" home-title "».\n"
       "Типы узлов графа (type бери ТОЛЬКО из них):\n"
       (str/join "\n" (for [[n l d] types] (str "- " n " — " l (when (seq d) (str ": " d)))))
       "\n\nОтветь ТОЛЬКО JSON без пояснений:\n"
       "{\"candidates\":[{\"id\":\"латинский-slug\",\"title\":\"название\",\"type\":\"тип\",\"definition\":\"одно-два предложения\","
       "\"quote\":\"ТОЧНАЯ цитата из этой части, до 300 символов\",\"confidence\":0.8}],"
       "\"contradictions\":[{\"about\":\"о чём\",\"quote\":\"цитата из этой части\",\"passage\":\"id цитаты из памяти\"}]}\n"
       "Память сессии — что уже найдено в прочитанных частях. Если эта часть говорит о том же (даже другими словами) — возьми тот же id и дай новую цитату; новых id для того же не заводи.\n"
       "Если эта часть ПРОТИВОРЕЧИТ цитате из памяти (другой порог, срок, ответственный) — запиши противоречие, ничего не сливай.\n"
       "Без цитаты кандидата нет."))

(defn- part-user [mem {:keys [doc-title part n text]}]
  ;; i18n-ignore
  (str (if (seq mem)
         (str "Память сессии (относящееся к этой части):\n"
              (str/join "\n" (for [m mem] (str "- " (:id m) " «" (:title m) "» [" (:type m) "]: " (:definition m)
                                                (when (:quote m) (str " — «" (:quote m) "» (" (:passage m) ")"))))))
         "Память сессии пуста.")
       "\n\nЧасть " (inc part) " из " n " документа «" doc-title "»:\n" text))

(defn- same-system []
  ;; i18n-ignore
  (str "Два кандидата из документов — это одно и то же? Ответь ТОЛЬКО JSON: {\"same\":true,\"why\":\"коротко почему\"}"))

(defn- reply-json [text]
  (let [s (str text) i (str/index-of s "{") j (str/last-index-of s "}")]
    (when (and i j (< i j)) (try (json/read-str (subs s i (inc j)) :key-fn keyword) (catch Exception _ nil)))))

(defn- trouble
  "What model answer `r` (main/model-ask!) means for the run: nil (it
   answered), {:cap} (the daily cap), {:fail why} (it will not answer:
   none configured, or it refused the request), {:retry code} (it may
   answer later: unreachable, timed out, 429/5xx, the cap unreadable, a
   reply with no JSON when `json?`)."
  [r json?]
  (let [code (:error r) st (:status r)]
    (cond
      (= "llm-daily-cap" code) {:cap true}
      (= "llm-not-configured" code) {:fail "not-configured"}
      (and (= "llm-failed" code) st (<= 400 st 499) (not (#{408 429} st))) {:fail (str "model-refused|" st)}
      code {:retry (str code (when st (str "-" st)))}
      (and json? (nil? (reply-json (:text r)))) {:retry "no-json"}
      :else nil)))

;; --- the steps ------------------------------------------------------------------------

(defn- node [id kind title ps] [:node-set id {:kind kind :status :accepted :title (str title) :properties (into {} (remove (comp nil? val)) ps)}])
(defn- edge [from rel to & [ps]] [:edge-set from rel to (cond-> {:status :accepted} ps (assoc :properties ps))])
(defn- clip [s n] (let [s (str s)] (if (> (count s) n) (subs s 0 n) s)))
(defn- iso [ms] (str (java.time.Instant/ofEpochMilli ms)))

(defn- setup-events
  "Step 0: the graph on the session ontology, then its documents and their parts."
  [{:keys [id graph]} {:keys [title docs parts]}]
  [(event graph (str id "-0a") [[:graph-set {:ontology ontology :title (str title)}]])
   (event graph (str id "-0b")
          (concat (for [[i d] (map-indexed vector docs)]
                    (node (str "d" i) :Document (:name d) {"source" (str (or (:source d) (:name d))) "document-kind" "other"}))
                  (for [{:keys [doc part n from to]} parts
                        :let [pid (str "d" doc "-p" part)]
                        op [(node pid :Part (str (:name (nth docs doc)) " · " (inc part) "/" n)
                                  {"index" part "pages" (when from (str from (when (not= from to) (str "–" to))))})
                            (edge pid :part-of (str "d" doc))]]
                    op)))])

(defn- transcript-ops
  "A Turn, its Step and one Tool call for model call `k` of a run. `result`
   is the model-readable summary; the browser words it in the reader's
   language (chat/transcript-view)."
  [k {:keys [message status tokens-in tokens-out ms tool input result home produced]}]
  (let [t (str "t-" k) s (str "s-" k) c (str "tc-" k)]
    (concat [(node t :Turn message {"index" k "who" "assistant" "message" message "at" (iso (now))})
             (node s :Step (str "step " k) {"index" 0 "status" status "tokens-in" tokens-in "tokens-out" tokens-out "duration" ms})
             (edge s :step-of t)
             (node c :ToolCall tool {"tool" tool "input" (clip input 2000) "status" (if (= "done" status) "ok" "error")
                                     "result" result "graph" home "duration" ms})
             (edge c :call-of s)]
            (for [p produced] (edge c :produced p)))))

(defn- part-step
  "Step `k` (1…): part `k`-1 read by one model call against the session's
   relevant memory → its passages and candidates (an id the memory holds
   gets the new passage as more evidence), its contradictions, and the call
   in the transcript. A model trouble → that (`trouble`); else {:events :tokens}.
   An id the model names is used only for a node of the kind its relation
   takes (a passage for `contradicts`) — any other dropped, the step says how many."
  [{:keys [id graph]} {:keys [home docs parts]} k]
  (let [part (nth parts (dec k))
        doc-title (:name (nth docs (:doc part)))
        pid (str "d" (:doc part) "-p" (:part part))
        kg (kg-of graph)
        {home-title :title types :types} (types-of home)
        type-names (set (map first types))
        mem (memory graph kg (:text part))
        ;; the earliest open candidate of a proposal id is the one more evidence joins
        by-proposal (into {} (for [c (reverse (sort-by (comp ordered-id :id) (open-candidates kg)))] [(:id (proposal c)) c]))
        r (@ask {:task "extract" :system (part-system home-title types) :user (part-user mem (assoc part :doc-title doc-title))})
        message (str "«" doc-title "» · " (inc (:part part)) "/" (:n part))]
    (or (trouble r true)
        (let [j (reply-json (:text r))
              cands (filter #(and (map? %) (seq (str (:title %))) (seq (str (:quote %))) (type-names (str (:type %))))
                            (:candidates j))
              made (map-indexed
                    (fn [i c]
                      (let [q (str "q-" k "-" i)
                            sl (slug (:id c) (str "n-" k "-" i))
                            old (get by-proposal sl)
                            cid (or (:id old) (str "c-" k "-" i))]
                        {:passage q :candidate cid
                         :ops (concat [(node q :Passage (clip (:quote c) 80) {"quote" (clip (:quote c) 1000)})
                                       (edge q :quotes pid)]
                                      (when-not old
                                        [(node cid :Candidate (:title c)
                                               {"kind" "node" "status" "open" "description" (clip (:definition c) 1000)
                                                "confidence" (let [x (:confidence c)] (when (number? x) (max 0.0 (min 1.0 (double x)))))
                                                "proposal" (json/write-str {:id sl :title (str (:title c)) :definition (str (:definition c)) :type (str (:type c))})})])
                                      [(edge cid :supported-by q)])}))
                    cands)
              passage? #(= :Passage (get-in kg [:concepts (str %) :kind]))
              contra (keep-indexed
                      (fn [i x]
                        (when (and (map? x) (seq (str (:about x))) (seq (str (:quote x))))
                          (let [xid (str "x-" k "-" i) q (str "q-" k "-c" i) named (:passage x)]
                            {:dropped (and (some? named) (not= "" (str named)) (not (passage? named)))
                             :ops (concat [(node q :Passage (clip (:quote x) 80) {"quote" (clip (:quote x) 1000)}) (edge q :quotes pid)
                                           (node xid :Contradiction (:about x) {"about" (clip (:about x) 400) "status" "open"})
                                           (edge xid :contradicts q)]
                                          (when (passage? named) [(edge xid :contradicts (str named))]))})))
                      (:contradictions j))
              dropped (count (filter :dropped contra))]
          {:tokens (+ (:tokens-in r 0) (:tokens-out r 0))
           :events [(event graph (str id "-" k)
                           (concat (mapcat :ops made) (mapcat :ops contra)
                                   (transcript-ops k {:message message :status "done"
                                                      :tokens-in (:tokens-in r 0) :tokens-out (:tokens-out r 0) :ms (:ms r 0)
                                                      :tool "read-part" :input message :home home
                                                      :result (str (count made) " candidates, " (count contra) " contradictions"
                                                                   (when (pos? dropped) (str ", " dropped " references dropped")))
                                                      :produced (distinct (concat (map :candidate made) (map :passage made)))})))]}))))

(defn- merge-ops
  "Candidate `loser` merged into `winner` (the end of its chain) after a
   same-as judgement against `judged`: its status, merged-into the winner,
   same-as the one it was judged the same as, and its passages now the
   winner's evidence too."
  [kg winner judged loser by why]
  (let [n (get-in kg [:concepts loser])]
    (concat [[:node-set loser {:properties (assoc (props n) "status" "merged")}]
             (edge loser :merged-into winner)
             (edge loser :same-as judged {"by" by "reason" (clip why 400)})]
            (for [q (edges-from kg loser :supported-by)] (edge winner :supported-by q)))))

(defn- chained
  "Merges [[winner loser by why] …] in order, each loser once, none merged
   into itself → [[final-winner winner loser by why] …]: a winner that was
   itself merged hands its evidence on to the end of the chain."
  [merges]
  (let [kept (reduce (fn [acc [w l :as m]]
                       (let [into-of (into {} (map (juxt second first)) acc)
                             root (loop [x w] (if-let [y (into-of x)] (recur y) x))]
                         (if (or (= root l) (contains? into-of l)) acc (conj acc m))))
                     [] merges)
        into-of (into {} (map (juxt second first)) kept)
        root (fn [x] (loop [x x] (if-let [y (into-of x)] (recur y) x)))]
    (mapv (fn [[w l by why]] [(root w) w l by why]) kept)))

(defn- merge-step
  "The last step: the ENGINE merges candidates of one normalised name (and
   type); a pair one name holds the other's words of goes to the model for a
   same-as judgement (at most `merge-pairs-max`) — a judgement that failed is
   a trouble (tried again), never «not the same». The lists kept as a Result
   (a handle), the calls in the transcript."
  [{:keys [id graph]} {:keys [home]} k]
  (let [kg (kg-of graph)
        open (sort-by (comp ordered-id :id) (open-candidates kg))
        typ #(:type (proposal %))
        groups (sort-by (comp ordered-id :id first) (vals (group-by (juxt (comp norm :title) typ) open)))
        engine (for [g groups :when (> (count g) 1) l (rest g)] [(:id (first g)) (:id l) "engine" "the same name"])
        gone (set (map second engine))
        left (remove #(gone (:id %)) open)
        words #(set (str/split (norm (:title %)) #" "))
        pairs (take merge-pairs-max
                    (for [[i a] (map-indexed vector left) b (drop (inc i) left)
                          :when (and (= (typ a) (typ b))
                                     (let [wa (words a) wb (words b)]
                                       (or (every? wb wa) (every? wa wb))))]
                      [a b]))
        judged (loop [[[a b] & more] pairs out []]
                 (if-not a
                   out
                   (let [r (@ask {:task "extract" :system (same-system)
                                  :user (str "A «" (:title a) "»: " (:definition (proposal a)) "\nB «" (:title b) "»: " (:definition (proposal b)))})]
                     (if-let [tr (trouble r true)]
                       tr
                       (let [j (reply-json (:text r))]
                         (recur more (conj out {:a a :b b :r r :same (true? (:same j)) :why (str (:why j))})))))))]
    (if (map? judged)
      judged
      (let [model (for [{:keys [a b same why]} judged :when same] [(:id a) (:id b) "model" why])
            merges (chained (concat engine model))
            result "r-merge"
            spent (reduce + (map #(+ (:tokens-in (:r %) 0) (:tokens-out (:r %) 0)) judged))]
        {:tokens spent
         :events [(event graph (str id "-" k)
                         (concat (mapcat (fn [[root w l by why]] (merge-ops kg root w l by why)) merges)
                                 [(node result :Result "merged" {"query" "engine merge by normalised name and type; model same-as for names one contains"
                                                                 "ids" (vec (map #(nth % 2) merges)) "count" (count merges)
                                                                 "taken-at" (iso (now)) "summary" (str (count merges) " merged, " (count pairs) " pairs judged")})]
                                 (transcript-ops k {:message "merge" :status "done" :tool "merge" :input (str (count open) " open candidates")
                                                    :tokens-in (reduce + (map #(:tokens-in (:r %) 0) judged))
                                                    :tokens-out (reduce + (map #(:tokens-out (:r %) 0) judged))
                                                    :ms (reduce + (map #(:ms (:r %) 0) judged)) :home home
                                                    :result (str (count merges) " merged") :produced []})
                                 [(edge (str "tc-" k) :returned result)]))]}))))

;; --- one run, start to end -------------------------------------------------------------

(defn- beat-loop
  "The heartbeat beside run `id`: every third of the lease, while `alive`.
   A beat that throws is logged and the next one tried; a beat that finds
   the run no longer this holder's ends it."
  [id token alive]
  (while @alive
    (try (Thread/sleep (long (max 100 (quot @lease-ms 3))))
         (when-not (heartbeat! id token) (reset! alive false))
         (catch InterruptedException _ (reset! alive false))
         (catch Throwable e (log "session run" id "heartbeat failed:" (ex-message e))))))

(defn- waited!
  "Run `id` (under `token`) waits after trouble `tr` at step `cursor`: the
   cap a minute; any other trouble with a backoff, at most `retries-max`
   times, then the run fails saying why."
  [{:keys [id attempts]} token cursor tr]
  (cond
    (:fail tr) (do (set-state! id token "failed" (:fail tr)) (log "session run" id "failed:" (:fail tr)))
    (:cap tr) (do (set-state! id token "waiting" "daily-cap" (+ (now) cap-wait-ms))
                  (x! "UPDATE runs SET day=COALESCE(day, ?) WHERE id=? AND token=?" (today) id token)
                  (log "session run" id "waits: the daily cap"))
    (>= (inc attempts) retries-max)
    (do (set-state! id token "failed" (str "retries|" cursor "|" (:retry tr)))
        (log "session run" id "failed: step" cursor "—" (:retry tr) retries-max "times"))
    :else (let [wait (min backoff-max-ms (* @backoff-ms (bit-shift-left 1 (min 20 attempts))))]
            (x! "UPDATE runs SET attempts=attempts+1 WHERE id=? AND token=? AND state='running'" id token)
            (set-state! id token "waiting" (str "retry|" (:retry tr)) (+ (now) wait))
            (log "session run" id "waits" wait "ms:" (:retry tr)))))

(defn- execute!
  "Run `id` held with `token`, step after step from its cursor, until it is
   done, stopped, taken over, waiting or failed. Its documents read once. A
   heartbeat beside it every third of the lease."
  [id token]
  (let [alive (atom true)
        beat (Thread/startVirtualThread #(beat-loop id token alive))]
    (try
      (let [{:keys [graph]} (run-of id)
            m (merge (meta-of graph) (plan-of graph))]
        (loop []
          (let [{:keys [cursor total state tokens error day] :as r} (run-of id)]
            (cond
              (not= token (:token r)) (log "session run" id "taken over: this holder stops")
              (not= "running" state) (log "session run" id state)
              (>= cursor total) (set-state! id token "done")
              ;; it waited for the cap of a day that is over: it stops — tomorrow's budget is spent only when asked
              (and (= "daily-cap" error) day (not= day (today)))
              (do (set-state! id token "stopped" (str "cap-day-ended|" day)) (log "session run" id "stopped: the cap of" day "is over"))
              (>= tokens (setting :max-tokens 5000000))
              (set-state! id token "failed" (str "token-limit|" (setting :max-tokens 5000000)))
              :else
              (let [{:keys [events] :as out} (cond (zero? cursor) {:events (setup-events r m)}
                                                   (< cursor (dec total)) (part-step r m cursor)
                                                   :else (merge-step r m cursor))]
                (if (or (:cap out) (:fail out) (:retry out))
                  (waited! r token cursor out)
                  (when (= :ok (commit! r token cursor events (:tokens out)))
                    (x! "UPDATE runs SET error=NULL, day=NULL WHERE id=? AND token=?" id token)
                    (recur))))))))
      (catch Throwable e
        (log "session run" id "failed:" (ex-message e))
        (set-state! id token "failed" (str "internal|" (clip (ex-message e) 1000))))
      (finally (reset! alive false) (.interrupt beat)))))

(defn- takeable []
  (let [t (now)]
    (map first (q "SELECT id FROM runs WHERE state='queued' OR (state='waiting' AND next_run<=?)
                   OR (state='running' AND heartbeat<?) ORDER BY changed" t (- t @lease-ms)))))

(defn- running-now [] (ffirst (q "SELECT count(*) FROM runs WHERE state='running' AND heartbeat>=?" (- (now) @lease-ms))))

(defn recover!
  "At start: a run another holder left RUNNING was a process that stopped —
   one server process per file — so its lease is over now, not in a lease's
   time: taken over by the first tick, resumed from its cursor. → how many."
  []
  (x! "UPDATE runs SET heartbeat=0 WHERE state='running' AND holder<>?" holder))

(defn claim-holder!
  "This process the one holding the sessions file — refused (→ why, nothing
   claimed) while ANOTHER process's note is fresh: its heartbeat within the
   lease and, on this machine, its process alive. One server process per
   SQLite file (CLAUDE.md): two would race each other's runs. → nil when claimed."
  []
  (let [t (now)
        me (.pid (java.lang.ProcessHandle/current))
        other (first (for [[h pid started beat] (q "SELECT holder, pid, started, heartbeat FROM holders WHERE holder<>?" holder)
                           :when (and (>= beat (- t @lease-ms))
                                      ;; a process of this machine that is gone holds nothing (a container's pid 1 cannot be told: its heartbeat decides)
                                      (or (= pid me) (.isPresent (java.lang.ProcessHandle/of pid))))]
                       [pid started]))]
    (if-let [[pid started] other]
      (str "another server process (pid " pid ", started " (iso started) ") holds " (graphs/sessions-path)
           " — its heartbeat is fresh. One server process per database file: stop it first.")
      (do (x! "DELETE FROM holders WHERE holder<>?" holder)
          (x! "INSERT OR REPLACE INTO holders (holder, pid, started, heartbeat) VALUES (?,?,?,?)" holder me t t)
          nil))))

(defn- held! [] (x! "UPDATE holders SET heartbeat=? WHERE holder=?" (now) holder))

(defn release-holder! "This process lets go of the sessions file (a clean stop)." []
  (x! "DELETE FROM holders WHERE holder=?" holder))

(defn expire!
  "Sessions not kept whose last write is older than [:sessions :days]: their
   graph, runs and record gone. → how many."
  []
  (let [cut (- (now) (* 86400000 (setting :days 30)))
        old (map first (q "SELECT graph FROM session_meta WHERE kept=0 AND changed<?" cut))]
    (doseq [gid old]
      (stop! gid)
      (when (graphs/exists? gid) (graphs/delete! gid))
      (x! "DELETE FROM runs WHERE graph=?" gid)
      (x! "DELETE FROM session_meta WHERE graph=?" gid)
      (log "session" gid "expired"))
    (count old)))

(defn tick!
  "One round of the loop: runs free to take, taken and run (each on its own
   virtual thread) — at most [:sessions :runs] at once on this server."
  []
  (held!)
  (loop [[id & more] (takeable) room (- (setting :runs 4) (running-now))]
    (when (and id (pos? room))
      (if-let [token (take! id holder)]
        (do (Thread/startVirtualThread #(execute! id token)) (recur more (dec room)))
        (recur more room)))))

(defonce ^:private loop-on (atom false))

(defn start!
  "The loop, once: `model-ask` is how the server calls the model
   (main/model-ask!). main claims the file first (`claim-holder!`)."
  [model-ask]
  (reset! ask model-ask)
  (when (compare-and-set! loop-on false true)
    (let [n (recover!)] (when (pos? n) (log n "session runs a stopped process held: resumed")))
    (Thread/startVirtualThread
     #(loop [n 0]
        (try (when (zero? (mod n 600)) (expire!))
             (tick!)
             (catch Throwable e (log "sessions loop:" (ex-message e))))
        (Thread/sleep (long @tick-ms))
        (recur (inc n))))))

;; --- starting one, finding one --------------------------------------------------------

(defn- active-of [owner]
  (ffirst (q "SELECT count(*) FROM runs r JOIN session_meta m ON m.graph=r.graph
              WHERE m.owner=? AND r.state IN ('queued','running','waiting')" owner)))

(defn estimate
  "What reading `documents` costs, before it starts: {:parts :tokens :used
   :cap :share} — `tokens` a rough upper bound (each part's text, its
   instructions and memory, its answer; the merge's pairs), `share` of
   today's cap left (nil: no cap) — and `:refusal` when a start would be
   refused (too many parts). `usage` is llm-cap/usage's {:used :cap}."
  [documents usage]
  (let [ps (parts-of documents)
        chars (reduce + (map (comp count :text) ps))
        tokens (+ (quot chars 3) (* (count ps) 4500) (* merge-pairs-max 400))
        {:keys [used cap]} usage
        mx (setting :max-parts 400)]
    (cond-> {:parts (count ps) :tokens tokens :used used :cap cap
             :share (when (and cap (pos? cap)) (double (/ tokens (max 1 (- cap (or used 0))))))}
      (> (count ps) mx) (assoc :refusal (str "at most " mx " parts per run ([:sessions :max-parts]); these documents have " (count ps))))))

(defn start-read!
  "A new session reading `documents` [{:name :text :source?}] for `owner`
   (bound to `browser`, with sign-in off) into data graph `home` → {:session gid :run id}. Queued: the loop takes it."
  [owner home documents title & [browser]]
  (let [gid (str "urn:loretile:session:" (random-uuid))
        rid (str "run-" (random-uuid))
        docs (mapv #(select-keys % [:name :text :source]) documents)
        t (now)]
    (proj/transact! (db)
                    #(do (x! "INSERT INTO session_meta (graph, owner, browser, home, title, created, changed, kept, documents, input) VALUES (?,?,?,?,?,?,?,0,?,?)"
                             gid owner browser home title t t (count docs) (pr-str {:documents docs}))
                         (x! "INSERT INTO runs (id, graph, kind, state, token, cursor, total, changed) VALUES (?,?,?,'queued',0,0,?,?)"
                             rid gid read-kind (+ 2 (count (parts-of docs))) t)
                         nil))
    {:session gid :run rid}))

(def ^:private offer-claim-ms "A claim to show a session's cards, never confirmed, lapses after this." 10000)

(defn offered!
  "A tab claims to show session `gid`'s candidates as cards — once across
   tabs and browsers: → true for the one caller that wins. A claim not
   confirmed `shown!` within `offer-claim-ms` (the tab closed between) may
   be taken again."
  [gid]
  (let [t (now)]
    (pos? (x! "UPDATE session_meta SET offered=1, offered_at=? WHERE graph=? AND (offered=0 OR (offered=1 AND offered_at<?))"
              t gid (- t offer-claim-ms)))))

(defn shown! "Session `gid`'s cards are in a sitting: offered for good." [gid]
  (x! "UPDATE session_meta SET offered=2 WHERE graph=? AND offered=1" gid))

(defn listed
  "`owner`'s sessions (of `browser` too, when given), newest first, each its
   `status`; with `query`, only those whose title or memory (candidates,
   documents, turns — the session graph's word search) has its words."
  [owner browser & [query]]
  (let [gids (map first (if browser
                          (q "SELECT graph FROM session_meta WHERE owner=? AND browser=? ORDER BY changed DESC" owner browser)
                          (q "SELECT graph FROM session_meta WHERE owner=? ORDER BY changed DESC" owner)))
        days (setting :days 30)
        hit? (fn [gid m] (or (str/blank? query)
                             (str/includes? (norm (:title m)) (norm query))
                             ;; words only (naming kinds: no query vector is made — a list never waits on the embedder)
                             (and (graphs/exists? gid) (seq (graphs/search gid query 1 "hybrid" ["Candidate" "Passage" "Document" "Turn"])))))]
    (vec (for [gid gids :let [m (meta-of gid)] :when (hit? gid m)]
           (assoc (status gid) :expires (+ (:changed m) (* 86400000 days)) :kept (:kept m))))))

;; --- POST /api/session -------------------------------------------------------------------

(defn- documents-problem [documents]
  (when-not (and (sequential? documents) (seq documents) (every? #(and (map? %) (string? (:text %)) (seq (:text %))) documents))
    "documents: [{name text source?}], each with its text"))

(defn- home-problem
  "Why data graph `graph` cannot take a session's reading, or nil: none such,
   an ontology graph, a shipped one, a session."
  [graph]
  (let [h (when (and (string? graph) (not (schema/session-id? graph)) (graphs/exists? graph)) (graphs/heads graph))]
    (cond (nil? h) [404 (str "no graph " graph)]
          (or (:ontology-graph? h) (schema/shipped? graph)) [400 (str graph " is no data graph a reading can go into: an ontology or a shipped graph")])))

(defn api
  "POST /api/session {op …} as person `who` ({:id}, signed in; {:id :browser}
   with sign-in off — `browser` the hash of its secret, nil when it has none) → [status
   body]. estimate {graph documents} · start {graph documents title?} ·
   status | stop | resume | offered | shown | candidates | transcript {session} ·
   list {query?}. Every op on a session but start, estimate and list on one
   `who` started (and, with :browser, from that browser) — anyone else is
   answered as if it did not exist (404). `usage`: today's cap (llm-cap/usage)."
  [who {:keys [op session graph documents title query]} & [usage]]
  (let [op (some-> op name)
        mine? #(and (string? session) (schema/session-id? session) (some? (:id who))
                    (let [m (meta-of session)]
                      (and (= (:id who) (:owner m))
                           ;; sign-in off (`who` names a :browser, maybe none): that browser's own only
                           (or (not (contains? who :browser)) (and (:browser who) (= (:browser who) (:browser m)))))))]
    (cond
      (nil? (:id who)) [401 {:error "who starts a session: sign in, or name the author"}]
      (#{"start" "estimate"} op)
      (let [e (when-not (documents-problem documents) (estimate documents usage))]
        (cond (home-problem graph) (let [[st why] (home-problem graph)] [st {:error why}])
              (documents-problem documents) [400 {:error (documents-problem documents)}]
              (= "estimate" op) [200 e]
              (:refusal e) [413 {:error (:refusal e)}]
              (>= (active-of (:id who)) (setting :runs-per-person 2))
              [429 {:error (str "at most " (setting :runs-per-person 2) " runs of yours at once ([:sessions :runs-per-person]): stop one, or wait for it")}]
              :else [200 (start-read! (:id who) graph documents (or (not-empty (str title)) (str/join ", " (map :name documents))) (:browser who))]))
      (= "list" op) [200 {:sessions (if (and (contains? who :browser) (nil? (:browser who))) [] (listed (:id who) (:browser who) query))}]
      (not (mine?)) [404 {:error (str "no session " session)}]
      :else
      (case op
        "status" [200 (status session)]
        "stop" [200 (assoc (status session) :stopped (stop! session))]
        "resume" [200 (assoc (status session) :resumed (resume! session))]
        "offered" [200 {:session session :first (offered! session)}]
        "shown" (do (shown! session) [200 (status session)])
        "candidates" [200 {:session session :candidates (candidates session)}]
        "transcript" [200 {:session session :turns (transcript session)}]
        [400 {:error "op is estimate, start, status, stop, resume, offered, shown, candidates, transcript or list"}]))))
