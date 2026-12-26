(ns loretile.server.sessions
  "The assistant's SESSIONS on the server (wiki/Harness.md §§ 3–4,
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
   A session the assistant keeps for a CONVERSATION lives as long as that
   conversation (never expired by days). Its documents' texts (session_meta)
   are kept as read for those days; a PASSAGE quoting a personal field's value
   (the field its candidate's type declares personal) is kept in the vault and
   shown redacted, never in the log, the projection or the search, and the
   candidate's personal values likewise.

   SLICE 2 (wiki/Order.md § 3 H2, part A): as capable as the browser's
   intake — a data graph's nodes with their TYPED fields, then the two-step
   links (the engine's pairs, `fold/edge-candidates`, judged by the model —
   never free-form edges); an ontology graph's types, interfaces, value types
   and relations with the file card's PERSPECTIVE; questions back to people
   as conversations; contradictions within the documents AND against what
   the graph holds (the graph's value stands until a person decides); a
   person's decisions written back as Decisions (`decided!`, `decide!`).

   ponytail: one loop polls `runs` every second and runs each run it takes on
   a virtual thread — ONE SCHEDULER for watches, sittings and reminders
   (§ 3d) is a later slice; the documents' texts are kept in `session_meta`
   for a resume (a run reads them again, once), never in the graph."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [loretile.design :as design]
            [loretile.graph-tools :as gt]
            [loretile.reading :as reading]
            [loretile.typing :as typing]
            [loretile.server.config :as config]
            [loretile.server.conversations :as conversations]
            [loretile.server.files :as files]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log passed-over]]
            [loretile.server.projection :as proj]
            [loretile.server.vault :as vault]
            [loretile.fold :as fold]
            [loretile.profile :as profile]
            [loretile.schema :as schema]))

(def ontology (schema/model-id "session"))
(def read-kind "read-documents")
(def chunk-chars "A part's size — as the browser's intake cuts (chat/chunk-chars)." 20000)
(def memory-max "Candidates of the session handed to the model with each part, at most." 40)
(def merge-pairs-max "Ambiguous pairs one merge asks the model about, at most." 12)
(def retries-max "A step the model failed for a while is tried at most this many times; then the run fails." 6)
(def extra-steps "A run's steps besides its parts: setup, merge, links, settle." 4)

(defonce lease-ms (atom 30000))     ; a heartbeat older than this: the run is taken over (tests shorten it)
(defonce tick-ms (atom 1000))       ; how often the loop looks for runs
(defonce backoff-ms (atom 15000))   ; the first wait after a failed model call; doubled each time, at most `backoff-max-ms`
(def ^:private backoff-max-ms (* 15 60000))
(def ^:private cap-wait-ms 60000)   ; a capped run looks again a minute later
(defonce holder (str "p-" (random-uuid)))   ; this process, as a lease holder
(defonce ^:private ask (atom nil))  ; the model call (main/model-ask!), given at start

(defn- now [] (System/currentTimeMillis))

;; the model calls of the step under way (execute! binds it): what its Step records
;; for the trajectory — the model, the task, the reply's size
(def ^:dynamic ^:private *calls* nil)
(defn- call-model! [req]
  (let [r (@ask req)]
    (when (and *calls* (:text r)) (swap! *calls* conj {:task (:task req) :model (:model r) :chars (count (:text r))}))
    r))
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
      ;; slice 2: how the reading reads (perspective, auto, locale, the author's name — NULL: a
      ;; slice-1 session, `h1?`) and the conversation a session is kept for ("<graph> <id>")
      (let [has (set (map second (proj/rows d "PRAGMA table_info(session_meta)")))]
        (doseq [[col ty] [["opts" "TEXT"] ["conversation" "TEXT"]] :when (not (has col))]
          (proj/exec! d (str "ALTER TABLE session_meta ADD COLUMN " col " " ty))))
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

(declare meta-of)

(defn mine?
  "Is session `gid` `who`'s — they started it, and (sign-in off: `who`
   names a :browser, maybe none) from that browser?"
  [gid who]
  (and (string? gid) (schema/session-id? gid) (some? (:id who))
       (let [m (meta-of gid)]
         (and (= (:id who) (:owner m))
              (or (not (contains? who :browser)) (and (:browser who) (= (:browser who) (:browser m))))))))

(defn browser-owns?
  "Has `owner` a session started from the browser whose secret hashes to `browser`?"
  [owner browser]
  (boolean (seq (q "SELECT 1 FROM session_meta WHERE owner=? AND browser=? LIMIT 1" owner browser))))

(defn- meta-of
  "Session `gid`'s record — never its documents' texts (`input-of` reads those, once per run)."
  [gid]
  (when-let [[o b h t c ch k n off op cv] (first (q "SELECT owner, browser, home, title, created, changed, kept, documents, offered, opts, conversation FROM session_meta WHERE graph=?" gid))]
    {:owner o :browser b :home h :title t :created c :changed ch :kept (= 1 k) :documents n :offered (= 2 off)
     :opts (or (some-> op edn/read-string) {}) :conversation cv :h1? (nil? op)}))

(def ^:private h1-why
  "A session slice 1 read (on the session ontology 1.0.0, steps of its own) is read, never written again."
  "session-1.0")

(defn- extra-of "A run's steps besides its parts: slice 1's runs had two (setup, merge)." [m] (if (:h1? m) 2 extra-steps))

(defn- input-of
  "The documents a run reads, parsed — a document's text read from the
   file store when it came as a `text-key` (files.clj)."
  [gid]
  (some-> (ffirst (q "SELECT input FROM session_meta WHERE graph=?" gid)) (->> (proj/read-stored gid "documents"))
          (update :documents (fn [ds] (mapv #(if (and (:text-key %) (nil? (:text %))) (assoc % :text (files/text-of (:text-key %))) %) ds)))))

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
  (let [n (if (:h1? (meta-of gid))
            0   ; a slice-1 session's ontology and steps are not this run's: read, never continued
            (x! "UPDATE runs SET state='queued', attempts=0, error=NULL, day=NULL, next_run=NULL, changed=?
                 WHERE graph=? AND state IN ('stopped','failed') AND cursor<total" (now) gid))]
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

(defn- kg-of
  "Session graph `gid` folded, its edges grouped by either end ONCE per call
   (`edges-from`, `edges-to`): a scan of every edge per step made the
   transcript of a 200-part session take a minute."
  [gid]
  (when-let [kg (:kg (graphs/kg-of gid))]
    (vary-meta kg assoc ::by-end {:from (delay (group-by :from (:edges kg))) :to (delay (group-by :to (:edges kg)))})))
(defn- of-kind [kg k] (filter #(= k (:kind %)) (vals (:concepts kg))))
(defn- props [n] (:properties n))
(defn- edges-at "The edges whose `end` (:from | :to) is `id` — by `kg-of`'s index." [kg end id] (get @(get-in (meta kg) [::by-end end]) id))
(defn- edges-from [kg id rel] (keep #(when (= rel (:type %)) (:to %)) (edges-at kg :from id)))
(defn- edges-to [kg id rel] (keep #(when (= rel (:type %)) (:from %)) (edges-at kg :to id)))
(defn- proposal
  "A candidate's proposal, its fields' names as written (strings) — a proposed
   type's `:fields` too: as keywords «l/100km» or «max speed» went out as EDN
   the page cannot read, and every card of the reading was lost (2026-12-26)."
  [n]
  (let [p (try (json/read-str (str (get (props n) "proposal")) :key-fn keyword) (catch Exception _ {}))]
    (reduce #(cond-> %1 (map? (%2 %1)) (update %2 typing/json-props)) p [:properties :fields])))
(defn- ckind "A candidate's kind: node, link, type, relation, interface, value-type …" [n] (get (props n) "kind"))

(defn- open-candidates [kg] (filter #(= "open" (get (props %) "status")) (of-kind kg :Candidate)))

(defn- ordered-id
  "A node's place in reading order: c-<step>-<k>, l-<step>-<k> …"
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

(defn- vault-values
  "Node `id` of session `gid`: its vaulted fields' values, {field value},
   read for the session's `owner` (graphs/personal-values: the reference
   bound to this graph); nil without any."
  [gid n owner]
  (let [refs (into {} (for [[f v] (props n) :when (typing/vault-ref? v)] [f (get v "vault")]))]
    (when (seq refs)
      (let [vs (graphs/personal-values gid (:id n) nil {:id owner})]
        (not-empty (into {} (for [[f r] refs :let [v (get vs r)] :when (some? v)] [f v])))))))

(defn- passage-of
  "A passage as a card shows it: its quote as kept (redacted where it quotes
   personal data — that one read back for the owner as `:personal-quote`),
   the document it is from, the value it states."
  [gid kg owner pid]
  (let [n (get-in kg [:concepts pid])
        secret (get (vault-values gid n owner) "personal-quote")]
    (cond-> {:passage pid :quote (get (props n) "quote") :doc (doc-of-passage kg pid)
             :kind (get (props n) "passage-kind")}
      ;; the owner's to read; never what a card writes as a node's evidence
      secret (assoc :personal-quote secret)
      (get (props n) "value") (assoc :value (get (props n) "value")))))

(defn- open-contradictions [kg] (filter #(= "open" (get (props %) "status")) (of-kind kg :Contradiction)))

(defn- contested
  "candidate id → the fields an OPEN contradiction disputes: until a person
   decides, the candidate proposes none of them (the graph's value stands)."
  [kg]
  (reduce (fn [m x] (let [f (get (props x) "field") c (first (edges-from kg (:id x) :concerns))]
                      (cond-> m (and f c) (update c (fnil conj #{}) f))))
          {} (open-contradictions kg)))

(defn- candidate-view
  "Candidate `c` as a card takes it: {:candidate :kind :id :title :definition
   :type :properties :contested :unsure :existing :became :status :proposal
   :passages} — its personal values read back for `owner` (never for a node
   the graph holds already: its vault reference would be overwritten), a
   field an open contradiction disputes (`fights`) left out."
  [gid kg owner fights c]
  (let [p (proposal c)
        secret (when-not (:existing p) (some-> (get (vault-values gid c owner) "personal") (json/read-str)))
        off (get fights (:id c))
        ps (cond-> (merge (:properties p) secret) (seq off) (#(apply dissoc % off)))
        b (get (props c) "became")]
    (cond-> {:candidate (:id c) :kind (ckind c) :id (:id p) :title (or (:title p) (:title c))
             :definition (str (or (:definition p) (:description p))) :status (get (props c) "status")
             :proposal (dissoc p :properties)
             :passages (vec (for [pid (sort (edges-from kg (:id c) :supported-by))] (passage-of gid kg owner pid)))}
      (:type p) (assoc :type (:type p))
      (seq ps) (assoc :properties ps)
      (seq off) (assoc :contested (vec (sort off)))
      (seq (str (:unsure p))) (assoc :unsure (:unsure p))
      (:existing p) (assoc :existing (:existing p))
      (map? b) (assoc :became {:graph (get b "graph") :id (get b "id")}))))

(defn candidates
  "Session `gid`'s open candidates as the assistant's cards take them, in
   reading order: [{:candidate :kind :id :title :definition :type
   :properties :unsure :existing :proposal :passages [{:quote :doc}]}] —
   a node's personal values read back from the vault for the session's
   owner, a field an open contradiction disputes left out (`:contested`) —
   the open questions not yet put to people (a reading in «accept everything»
   mode put them to conversations itself), and the open contradictions, each
   with its sides: {:candidates […] :questions [{:question :text :concept :evidence}]
   :contradictions [{:contradiction :about :field :candidate :title
   :graph-value :graph-by :sides [{:passage :quote :doc :value}]}]}."
  [gid]
  (let [kg (kg-of gid)
        owner (owner-of gid)
        fights (contested kg)]
    {:candidates (vec (for [c (sort-by (comp ordered-id :id) (open-candidates kg))] (candidate-view gid kg owner fights c)))
     :questions
     (vec (for [qn (sort-by (comp ordered-id :id) (of-kind kg :Question))
                ;; asked by the run, or decided by the person (put to colleagues, or dismissed): offered no more
                :when (and (= "open" (get (props qn) "status")) (nil? (get (props qn) "conversation"))
                           (empty? (edges-to kg (:id qn) :decides)))
                :let [about (get-in kg [:concepts (first (edges-from kg (:id qn) :asks-about))])]]
            (cond-> {:question (:id qn) :text (get (props qn) "text")}
              about (assoc :concept (str (:id (proposal about)))
                           :evidence (some #(get (props (get-in kg [:concepts %])) "quote") (sort (edges-from kg (:id about) :supported-by)))))))
     :contradictions
     (vec (for [x (sort-by (comp ordered-id :id) (open-contradictions kg))
                :let [cid (first (edges-from kg (:id x) :concerns))]]
            (cond-> {:contradiction (:id x) :about (get (props x) "about")
                     :sides (vec (for [pid (sort (edges-from kg (:id x) :contradicts))] (passage-of gid kg owner pid)))}
              (get (props x) "field") (assoc :field (get (props x) "field"))
              cid (assoc :candidate cid :title (get-in kg [:concepts cid :title]) :id (:id (proposal (get-in kg [:concepts cid]))))
              (get (props x) "graph-value") (assoc :graph-value (get (props x) "graph-value") :graph-by (get (props x) "graph-by")))))}))

(defn transcript
  "Session `gid`'s transcript: its turns in order, under each its steps and
   under each step its tool calls."
  [gid]
  (let [kg (kg-of gid)
        under (fn [rel parent] (sort-by #(get (props %) "index" 0) (keep #(get-in kg [:concepts %]) (edges-to kg parent rel))))
        pick (fn [n ks] (into {:id (:id n)} (for [k ks :let [v (get (props n) k)] :when (some? v)] [(keyword k) v])))]
    (vec (for [t (sort-by #(get (props %) "index" 0) (of-kind kg :Turn))]
           (assoc (pick t ["index" "who" "message" "at"])
                  :steps (vec (for [s (under :step-of (:id t))]
                                (assoc (pick s ["index" "status" "tokens-in" "tokens-out" "duration"])
                                       :calls (vec (for [c (under :call-of (:id s))]
                                                     (pick c ["tool" "input" "status" "result" "graph" "duration"])))))))))))

(defn- ms-of [iso-at] (try (.toEpochMilli (java.time.Instant/parse (str iso-at))) (catch Exception _ nil)))

(defn trajectory
  "Session `gid`'s run as a TREE (wiki/Harness.md § 3.9): the run
   → its steps in order (setup, each part, merge, links, settle) → each step's
   model call and tool call. A node: {:id :kind :label :start :end :ms
   :tokens-in :tokens-out :model :task :calls :reply-chars :retries :outcome
   :reason :produced :children}; outcome ok · retried · running · waiting ·
   failed (its reason, the run's error) · skipped (the run ended before it) ·
   pending. Read from the session graph and the run's row; a step's model,
   task, calls and retries only where it recorded them (ontology 1.2.0).
   `:totals` add up its steps; `:cost` in the daily cap's units (tokens)."
  [gid]
  (let [kg (kg-of gid)
        {:keys [state cursor total error attempts]} (run-of-graph gid)
        m (meta-of gid)
        ;; a slice-1 run had two steps besides its parts (setup, merge): its kinds are those
        x (extra-of m)
        cursor (or cursor 0) total (or total x) p (- total x)
        ended? (#{"failed" "stopped" "done"} state)
        pr (fn [id] (props (get-in kg [:concepts id])))
        brief (fn [id] (let [n (get-in kg [:concepts id]) b (get (props n) "became")]
                         (cond-> {:id id :title (:title n) :type (some-> (:kind n) name)}
                           (get (props n) "kind") (assoc :candidate-kind (get (props n) "kind"))
                           (map? b) (assoc :became {:graph (get b "graph") :id (get b "id")}))))
        parts (vec (sort-by (comp ordered-id :id) (of-kind kg :Part)))
        ;; the contradictions and questions by the step their id names (x-<k>-…, xg-<k>-…, qn-<k>-…): grouped once
        by-step (group-by #(re-find #"^[a-z]+-\d+-" %) (map :id (concat (of-kind kg :Contradiction) (of-kind kg :Question))))
        prefixed (fn [pre] (sort-by ordered-id (by-step pre)))
        steps
        (vec
         (for [k (range total)
               :let [kind (cond (zero? k) "setup" (<= k p) "part" (= k (+ p 1)) "merge" (= k (+ p 2)) "links" :else "settle")
                     t (pr (str "t-" k)) s (pr (str "s-" k)) c (pr (str "tc-" k))
                     done? (< k cursor)
                     retries (if done? (long (or (get s "retries") 0)) (if (= k cursor) (long (or attempts 0)) 0))
                     outcome (cond done? (if (pos? retries) "retried" "ok")
                                   (and (= k cursor) (= "failed" state)) "failed"
                                   (and (= k cursor) (#{"running" "waiting"} state)) state
                                   ended? "skipped"
                                   :else "pending")
                     ms (get s "duration")
                     end (ms-of (get t "at"))
                     tin (get s "tokens-in") tout (get s "tokens-out")
                     made (when c (edges-from kg (str "tc-" k) :produced))
                     cands (sort-by ordered-id (filter #(= :Candidate (get-in kg [:concepts % :kind])) made))
                     xs (case kind "part" (prefixed (str "x-" k "-")) "settle" (prefixed (str "xg-" k "-")) [])
                     qs (if (= "part" kind) (prefixed (str "qn-" k "-")) [])
                     calls (or (get s "calls") (when (pos? (+ (or tin 0) (or tout 0))) 1) 0)]]
           (cond-> {:id (str "step-" k) :index k :kind kind :outcome outcome :retries retries
                    ;; a part not read yet has no turn: its Part names it
                    :label (when (= "part" kind) (or (get t "message") (:title (nth parts (dec k) nil))))
                    :children (vec (concat
                                    (when (and s (pos? calls))
                                      [(cond-> {:id (str "model-" k) :kind "model" :outcome "ok" :calls calls
                                                :ms ms :tokens-in tin :tokens-out tout}
                                         (get s "model") (assoc :model (get s "model"))
                                         (get s "task") (assoc :task (get s "task"))
                                         (get s "reply-chars") (assoc :reply-chars (get s "reply-chars")))])
                                    (when c
                                      [(cond-> {:id (str "tool-" k) :kind "tool" :label (get c "tool") :input (get c "input")
                                                :result (get c "result") :ms (get c "duration")
                                                :outcome (if (= "ok" (get c "status")) "ok" "failed")})])))}
             s (assoc :ms ms :tokens-in tin :tokens-out tout :calls calls)
             (get s "model") (assoc :model (get s "model"))
             (get s "task") (assoc :task (get s "task"))
             (get s "reply-chars") (assoc :reply-chars (get s "reply-chars"))
             (and end ms) (assoc :start (- end ms) :end end)
             (and done? (pos? retries) (get s "retried-for")) (assoc :reason (get s "retried-for"))
             (and (= k cursor) (#{"failed" "waiting"} state) error) (assoc :reason error)
             (and (zero? k) done?) (assoc :produced {:documents (count (of-kind kg :Document)) :parts (count (of-kind kg :Part))})
             (seq made) (assoc :produced {:candidates (mapv brief cands)
                                          :passages (count (filter #(= :Passage (get-in kg [:concepts % :kind])) made))
                                          :contradictions (mapv brief xs) :questions (mapv brief qs)}))))
        sum (fn [k] (reduce + (keep k steps)))
        tokens (+ (sum :tokens-in) (sum :tokens-out))]
    {:session gid :title (:title m) :state state :error error
     :totals {:ms (sum :ms) :tokens-in (sum :tokens-in) :tokens-out (sum :tokens-out) :tokens tokens
              :calls (sum :calls) :retries (sum :retries) :cost tokens
              :steps (count steps) :failed (count (filter #(= "failed" (:outcome %)) steps))
              :start (some :start steps) :end (last (keep :end steps))}
     :steps steps}))

(defn status
  "What a sitting shows of session `gid`: {:session :state :parts :done
   :candidates :title :error :documents :offered :tokens :auto}. Reads no
   document text, builds no graph."
  [gid]
  (let [{:keys [state cursor total error tokens]} (run-of-graph gid)
        m (meta-of gid)
        x (extra-of m)
        n (- (or total x) x)]
    {:session gid :state state :title (:title m) :documents (:documents m) :home (:home m)
     :parts n :done (max 0 (min n (dec (or cursor 0)))) :error error :tokens (or tokens 0)
     :offered (:offered m) :resumable (boolean (and (not (:h1? m)) (#{"stopped" "failed"} state) (< (or cursor 0) (or total 0))))
     :auto (boolean (get-in m [:opts :auto])) :candidates (open-count gid) :at (:changed m) :kept (:kept m)}))

;; --- the model's part: prompts (Russian, as the app's) ---------------------------------

(defn- norm [s] (-> (str/lower-case (str s)) (str/replace "ё" "е") (str/replace #"[^\p{L}\p{N}]+" " ") str/trim))

(defn- clip
  "Text `s` cut at `n` characters — never through one written as a surrogate pair (the write check refuses a half)."
  [s n]
  (let [s (str s)]
    (if (> (count s) n) (subs s 0 (if (Character/isHighSurrogate (.charAt ^String s (dec n))) (dec n) n)) s)))

(defn- slug
  "A model-supplied id made a safe node id: lower-case letters, digits and
   dashes only (no `:` — never a reserved prefix such as `changeset:`), at
   most 80; nothing left → `fallback`."
  [s fallback]
  (let [x (clip (str/replace (norm s) " " "-") 80)]
    (if (str/blank? x) fallback x)))

(defn- home-of
  "What a step knows of the home graph: its heads, title, the profile it is
   read in (an ontology graph's own vocabulary), its node types [[name label
   definition]] and their ids by name, whether it is an ontology graph."
  [home]
  (let [h (or (graphs/heads home) fold/empty-kg)
        onto? (boolean (:ontology-graph? h))
        p (fold/profile h)]
    {:heads h :onto? onto? :profile p :defined (fold/defined h)
     :title (or (get-in h [:graph :title]) home)
     :types (vec (for [t (profile/node-types p)] [(profile/qname (:id t)) (str (:label t)) (str (:description t))]))
     :type-ids (into {} (for [t (profile/node-types p)] [(profile/qname (:id t)) (:id t)]))}))

(defn- words-of [text n]
  (->> (str/split (norm text) #" ") (filter #(> (count %) 3)) distinct (take n) (str/join " ")))

(defn- memory
  "The candidates of the session RELEVANT to `text` — found by the
   projection's word search over their titles (graphs/search), the first
   `memory-max` — with one passage each."
  [gid kg text]
  (let [words (words-of text 300)
        hits (when (seq words) (graphs/search gid words memory-max "hybrid" ["Candidate"]))
        cs (keep #(get-in kg [:concepts (first %)]) hits)]
    (for [c cs :when (= "open" (get (props c) "status"))]
      (let [p (proposal c) pid (first (sort (edges-from kg (:id c) :supported-by)))]
        {:id (:id p) :title (:title c) :type (or (:type p) (ckind c)) :definition (or (:definition p) (:description p)) :passage pid
         :quote (get (props (get-in kg [:concepts pid])) "quote")}))))

(defn- in-graph
  "The home graph's nodes RELEVANT to `text`, found by word search: [[id
   title] …] (at most 30) — named to the model so it reuses their ids."
  [home {:keys [type-ids]} text]
  (let [words (words-of text 200)]
    (when (and (seq words) (seq type-ids))
      (vec (for [[id _ title] (graphs/search home words 30 "hybrid" (vec (keys type-ids)))] [id title])))))

(defn- content-language [{:keys [locale]}]
  (when (seq locale)
    ;; i18n-ignore
    (str "\nНазвания и определения пиши на языке: " locale ". Цитаты приводи дословно, на языке материала.")))

(defn- part-system
  "A data graph's part: its types and, typed, their fields (graph-tools/
   typed-lines), how a graph is filled (loretile.design), questions to the
   person, the doubt to mark — links are asked about apart (step 2)."
  [{:keys [title types defined]} opts]
  ;; i18n-ignore
  (str "Ты читаешь ОДНУ часть документа и выписываешь вещи, которые он называет, — для графа «" title "».\n"
       ;; i18n-ignore
       "Типы узлов графа (type бери ТОЛЬКО из них):\n"
       (str/join "\n" (for [[n l d] types] (str "- " n " — " l (when (seq d) (str ": " d)))))
       (when-let [typed (not-empty (gt/typed-lines defined))]
         ;; i18n-ignore
         (str "\nПОЛЯ ТИПОВ (запись, где не хватает обязательного поля, есть лишнее или значение не того вида, не сохранится):" typed))
       ;; i18n-ignore
       "\n\nКак наполнять граф:\n" (design/lines design/data :ru)
       ;; i18n-ignore
       "\n\nОтветь ТОЛЬКО JSON без пояснений:\n"
       ;; i18n-ignore
       "{\"candidates\":[{\"id\":\"латинский-slug\",\"title\":\"название\",\"type\":\"тип\",\"definition\":\"одно-два предложения\","
       ;; i18n-ignore
       "\"properties\":{\"поле\":\"значение\"},\"quote\":\"ТОЧНАЯ цитата из этой части, до 300 символов\",\"confidence\":0.8}],"
       ;; i18n-ignore
       "\"questions\":[{\"concept\":\"id узла, о котором вопрос (пусто, если узла нет)\",\"question\":\"что уточнить у владельца процесса\"}],"
       ;; i18n-ignore
       "\"contradictions\":[{\"about\":\"о чём\",\"quote\":\"цитата из этой части\",\"passage\":\"id цитаты из памяти\"}]}\n"
       ;; i18n-ignore
       "Память сессии — что уже найдено в прочитанных частях. Если эта часть говорит о том же (даже другими словами) — возьми тот же id и дай новую цитату; новых id для того же не заводи.\n"
       ;; i18n-ignore
       "Узел, который уже есть в графе (список ниже), — бери его id.\n"
       ;; i18n-ignore
       reading/material-note
       ;; i18n-ignore
       "Если эта часть ПРОТИВОРЕЧИТ цитате из памяти (другой порог, срок, ответственный) — запиши противоречие, ничего не сливай.\n"
       ;; i18n-ignore
       "Связи между узлами НЕ предлагай — их спросят отдельно. Не выдумывай фактов — чего не хватает, спрашивай через questions.\n"
       reading/unsure-instruction
       (content-language opts)
       ;; i18n-ignore
       "\nБез цитаты кандидата нет."))

(defn- vocab-system
  "An ontology graph's part: the vocabulary intake (reading/vocab-instruction),
   the file card's perspective, what the ontology declares already."
  [{:keys [defined heads]} opts]
  (str reading/vocab-instruction (reading/perspective-block opts) reading/material-note
       (content-language opts)
       ;; i18n-ignore
       "\n\nУже в онтологии — типы:\n" (profile/node-type-lines defined)
       (when-let [xs (seq (sort (keep (fn [[id c]] (when (fold/included? c) (str id))) (:concepts heads))))]
         ;; i18n-ignore
         (str "\nВКЛЮЧЕНО из других онтологий (только читать — реализуй или сужай, не меняй и не предлагай заново): " (str/join ", " xs)))
       ;; i18n-ignore
       "\nсвязи:\n" (profile/relation-lines defined)
       (when-let [d (gt/declared-lines defined)]
         ;; i18n-ignore
         (str "\nобъявления онтологии (поле, которое уже есть, не вводи второй раз; общее нескольким типам — через интерфейс):" d))
       ;; i18n-ignore
       "\nКаждому типу и связи дай \"evidence\" — ТОЧНУЮ цитату из этой части. Память сессии ниже — что найдено в прочитанных частях: то же под другим именем — тот же id."))

(defn- part-user [mem known {:keys [doc-title part n text]}]
  ;; i18n-ignore
  (str (if (seq mem)
         ;; i18n-ignore
         (str "Память сессии (относящееся к этой части):\n"
              (str/join "\n" (for [m mem] (str "- " (:id m) " «" (:title m) "» [" (:type m) "]: " (:definition m)
                                                (when (:quote m) (str " — «" (:quote m) "» (" (:passage m) ")"))))))
         ;; i18n-ignore
         "Память сессии пуста.")
       (when (seq known)
         ;; i18n-ignore
         (str "\n\nУже в графе (не дублируй, ссылайся по id): " (str/join "; " (for [[id t] known] (str id " («" t "»)")))))
       ;; i18n-ignore
       "\n\nЧасть " (inc part) " из " n " документа «" doc-title "»:\n" text))

(defn- same-system []
  ;; i18n-ignore
  (str "Два кандидата из документов — это одно и то же? Ответь ТОЛЬКО JSON: {\"same\":true,\"why\":\"коротко почему\"}"))

(defn- reply-json
  "The JSON in a model's reply, or nil. Half of a surrogate pair in it — raw or
   as «\\ud83d» — becomes «?», as UTF-8 writes it: one broken character fails no
   reading (the write check refuses a half)."
  [text]
  (let [s (str text) i (str/index-of s "{") j (str/last-index-of s "}")
        whole #(String. (.getBytes ^String % "UTF-8") "UTF-8")]
    (when (and i j (< i j))
      (try (walk/postwalk #(if (string? %) (whole %) %) (json/read-str (subs s i (inc j)) :key-fn (comp keyword whole)))
           (catch Exception _ nil)))))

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
(defn- iso [ms] (str (java.time.Instant/ofEpochMilli ms)))

(defn- value-pattern
  "How a personal value is found in text: a word or code (letters and digits
   only) as a whole token, anything else (an e-mail, a phone) verbatim — case
   ignored; nil for a value too short to stand for anyone (under 3
   characters, or a number of up to 4 digits), so «12» or «Al» never blanks
   the words around it."
  [v]
  (let [v (str/trim (str v))]
    (when-not (or (< (count v) 3) (re-matches #"\d{1,4}" v))
      (re-pattern (if (re-matches #"[\p{L}\p{N}]+" v)
                    (str "(?iu)(?<![\\p{L}\\p{N}])" (java.util.regex.Pattern/quote v) "(?![\\p{L}\\p{N}])")
                    (str "(?iu)" (java.util.regex.Pattern/quote v)))))))

(defn- scrub
  "Text `t` with each of the personal `values` it holds replaced by «[…]» (`value-pattern`)."
  [t values]
  (reduce (fn [x re] (str/replace x re "[…]")) (str t) (keep value-pattern (distinct (map str (filter some? values))))))

(defn- redacted
  "Quote `q` that is the evidence for personal values `own`, with every
   personal value of `all` (the part's and the session's) replaced by «[…]»
   — wholly «[…]» when it holds none of its `own` verbatim (a paraphrase may still)."
  [q own all]
  (if (some #(when-let [re (value-pattern %)] (re-find re (str q))) own)
    (scrub q (concat own all))
    "[…]"))

(defn- passage-ops
  "Passage `q` quoting part `pid` (nil: an inference, quoting nothing). When
   `personal` (the values of personal fields it is the evidence for) is
   non-empty, its words are a PERSONAL quote: kept in the vault
   (`personal-quote`, graphs/vaulted puts it there) and shown redacted —
   never in the log, the projection or the search; with no vault key the
   personal words are not kept at all. `all`: every personal value of the
   part and the session, scrubbed from what is shown whatever it is the
   evidence for."
  [q pid quote & [{:keys [personal value kind all]}]]
  (let [quote (clip quote 1000)
        ;; every personal value the part and the session hold scrubbed, not only its own
        shown (if (seq personal) (redacted quote (vals personal) all) (scrub quote all))]
    (cond-> [(node q :Passage (clip shown 80)
                   (cond-> {"passage-kind" (or kind (if pid "quote" "inference")) "quote" (if (str/blank? shown) "…" shown) "value" value}
                     (and (seq personal) (vault/keyed?)) (assoc "personal-quote" quote)))]
      pid (conj (edge q :quotes pid)))))

(defn- setup-events
  "Step 0: the graph on the session ontology, then its documents and their parts."
  [{:keys [id graph]} {:keys [title docs parts]}]
  [(event graph (str id "-0a") [[:graph-set {:ontology ontology :title (str title)}]])
   (event graph (str id "-0b")
          (concat (for [[i d] (map-indexed vector docs)]
                    (node (str "d" i) :Document (:name d)
                          (let [{:keys [key sha256 type size]} (:file d)]   ; the original in the file store, when it came there
                            {"source" (str (or (:source d) (:name d))) "document-kind" "other"
                             "file" key "sha256" sha256 "media-type" type "size" size})))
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

(defn- stepped
  "Step `k`'s `events` with what its Step records for the trajectory: its
   model `calls` (model, task, the reply's size) and how many times run `r`
   tried it again before (its `attempts`) and why (its last `error`)."
  [events k calls {:keys [attempts error]}]
  (let [s (str "s-" k)
        join #(not-empty (str/join ", " (distinct (keep (fn [c] (some-> (% c) str not-empty)) calls))))
        extra (into {} (remove (comp nil? val))
                    {"calls" (count calls) "model" (join :model) "task" (join :task)
                     "reply-chars" (when (seq calls) (reduce + (map :chars calls)))
                     "retries" (long (or attempts 0))
                     "retried-for" (when (pos? (or attempts 0)) (some-> error (str/replace #"^retry\|" "") not-empty))})]
    (mapv (fn [e] (update e :ops (fn [ops] (mapv (fn [[o id m :as op]] (if (and (= :node-set o) (= s id)) [o id (update m :properties merge extra)] op)) ops))))
          events)))

(defn- unsure [x] (let [u (:unsure x)] (when (string? u) (not-empty (str/trim u)))))

(defn- data-items
  "A data part's reply → items {:key :kind :title :description :confidence
   :quote :proposal :personal}: each candidate of a type the graph has, with
   a quote; its fields as sent, those its type declares PERSONAL apart."
  [j {:keys [type-ids profile]} k]
  (vec (for [[i c] (map-indexed vector (:candidates j))
             :when (and (map? c) (seq (str (:title c))) (seq (str (:quote c))) (type-ids (str (:type c))))
             :let [sl (slug (:id c) (str "n-" k "-" i))
                   ps (when (map? (:properties c)) (typing/json-props (:properties c)))
                   pf (:personal (typing/field-marks profile (type-ids (str (:type c)))))
                   personal (not-empty (select-keys ps (keys pf)))]]
         {:key sl :kind "node" :title (str (:title c)) :description (:definition c) :confidence (:confidence c) :quote (:quote c)
          :personal personal
          :proposal (cond-> {:id sl :title (str (:title c)) :definition (str (:definition c)) :type (str (:type c))}
                      (seq (apply dissoc ps (keys pf))) (assoc :properties (apply dissoc ps (keys pf)))
                      (unsure c) (assoc :unsure (unsure c)))})))

(defn- vocab-items
  "An ontology part's reply → items: each type, interface, value type and
   relation, its `evidence` its quote (none: an inference); a relation keyed
   by its id and ends, the ordering one marked."
  [j k]
  (let [ord (str (:ordering j))]
    (vec (for [[kind xs] [["type" (:types j)] ["interface" (:interfaces j)] ["value-type" (:value_types j)] ["relation" (:relations j)]]
               [i x] (map-indexed vector xs)
               :when (and (map? x) (seq (str (:id x))))
               :let [id (str (:id x))
                     rel? (= "relation" kind)
                     x (cond-> x (and rel? (= ord id)) (assoc :ordering? true))]]
           {:key (if rel? (str id "|" (:from x) "|" (:to x)) (str kind "|" id)) :kind kind
            :title (str (or (not-empty (str (:label x))) id)) :description (:description x) :quote (or (:evidence x) (:quote x))
            :proposal (assoc x :id id)}))))

(defn- candidate-key
  "What makes two candidates the same proposal: a node's id, a vocabulary
   item's kind and id (a relation's with its ends)."
  [c]
  (let [p (proposal c)]
    (case (ckind c)
      "node" (:id p)
      "relation" (str (:id p) "|" (:from p) "|" (:to p))
      "link" (str (:from p) "|" (:type p) "|" (:to p))
      (str (ckind c) "|" (:id p)))))

(defn- value-str "A field's value as a passage or contradiction keeps it: its JSON (a decision reads it back typed)." [v] (typing/json-str v))

(defn- held-values
  "The personal values session `gid` holds already — every candidate's,
   whatever its status (open, merged, decided) — read from the vault for its
   owner: a later part's words are scrubbed of them too."
  [gid kg owner]
  (mapcat (fn [c] (some-> (get (vault-values gid c owner) "personal") json/read-str vals))
          (filter #(typing/vault-ref? (get (props %) "personal")) (of-kind kg :Candidate))))

(defn personal-scrubber
  "A function taking text to that text with every personal value session
   `gid` (folded: `kg`) holds scrubbed — for what is indexed and embedded of
   it (a title from a file name can carry a person's name)."
  [gid kg]
  (let [vs (vec (held-values gid kg (owner-of gid)))] #(scrub % vs)))

(defn- spent
  "Trouble `tr` with what model answers `rs` cost: tokens spent on a failed
   attempt count toward [:sessions :max-tokens] too (`waited!`)."
  [tr & rs]
  (when tr (assoc tr :tokens (reduce + (map #(+ (:tokens-in % 0) (:tokens-out % 0)) rs)))))

(defn- part-step
  "Step `k` (1…): part `k`-1 read by one model call against the session's
   relevant memory and the home graph's nodes it names → its passages and
   candidates — a data graph's nodes with their typed fields, an ontology
   graph's types, interfaces, value types and relations — an id the memory
   holds gets the passage as more evidence, and a FIELD it gives another
   value a Contradiction (the engine's: both passages, the candidate it
   concerns); the model's contradictions; its questions; the call in the
   transcript. A model trouble → that (`trouble`); else {:events :tokens}.
   An id the model names is used only for a node of the kind its relation
   takes (a passage for `contradicts`) — any other dropped, the step says how many."
  [{:keys [id graph]} {:keys [home docs parts opts]} k]
  (let [part (nth parts (dec k))
        doc-title (:name (nth docs (:doc part)))
        pid (str "d" (:doc part) "-p" (:part part))
        kg (kg-of graph)
        ctx (home-of home)
        onto? (:onto? ctx)
        mem (memory graph kg (:text part))
        known (when-not onto? (in-graph home ctx (:text part)))
        ;; the earliest open candidate of a proposal is the one more evidence joins
        by-key (into {} (for [c (reverse (sort-by (comp ordered-id :id) (open-candidates kg)))] [(candidate-key c) c]))
        r (call-model! {:task (if onto? "design" "extract")
                 :system (if onto? (vocab-system ctx opts) (part-system ctx opts))
                 :user (part-user mem known (assoc part :doc-title doc-title))})
        message (str "«" doc-title "» · " (inc (:part part)) "/" (:n part))]
    (or (spent (trouble r true) r)
        (let [j (reply-json (:text r))
              raw (if onto? (vocab-items j k) (data-items j ctx k))
              ;; every personal value this part's items carry — and those the session holds
              ;; already (the model saw them in its memory) — scrubbed from every word the model
              ;; sent: titles, descriptions, quotes, contradictions, questions
              owner (owner-of graph)
              pv (concat (mapcat (comp vals :personal) raw)
                         (held-values graph kg owner))
              sc #(scrub % pv)
              sc-props (fn [ps] (when ps (into {} (for [[f v] ps] [f (if (string? v) (sc v) v)]))))
              items (for [it raw]
                      (-> it (update :title sc) (update :description #(some-> % sc))
                          (update :proposal #(cond-> % (:title %) (update :title sc) (:definition %) (update :definition sc)
                                               (:properties %) (update :properties sc-props)))))
              made (map-indexed
                    (fn [i {:keys [key kind title description confidence quote personal] prop :proposal}]
                      (let [q (str "q-" k "-" i)
                            old (get by-key key)
                            cid (or (:id old) (str "c-" k "-" i))
                            ;; a field the memory's candidate gives another value: the engine's
                            ;; contradiction, each side a passage stating its value
                            was (when old (:properties (proposal old)))
                            fights (when old (for [[f v] (:properties prop)
                                                   :when (and (contains? was f) (not= (value-str v) (value-str (get was f))))]
                                               [f v (get was f)]))
                            old-q (when old (get-in kg [:concepts (first (sort (edges-from kg (:id old) :supported-by)))]))
                            at (when (seq (str quote)) pid)
                            ;; an item's own personal words are vaulted and redacted by `passage-ops`
                            shown (or (not-empty (str quote)) (str title ": " description))]
                        {:passage q :candidate cid
                         :ops (concat (passage-ops q at shown {:personal personal :all pv})
                                      (when-not old
                                        [(node cid :Candidate title
                                               {"kind" kind "status" "open" "description" (clip description 1000)
                                                "confidence" (when (number? confidence) (max 0.0 (min 1.0 (double confidence))))
                                                "proposal" (typing/json-str prop)
                                                "personal" (when (and (seq personal) (vault/keyed?)) (json/write-str personal))})])
                                      [(edge cid :supported-by q)]
                                      (apply concat
                                             (for [[fi [f v w]] (map-indexed vector fights)
                                                   :let [xid (str "x-" k "-" i "-" fi) a (str q "-f" fi) b (str q "-o" fi)]]
                                               (concat [(node xid :Contradiction (str title ": " f)
                                                              {"about" (clip (str title ": " f) 400) "status" "open" "field" f})
                                                        (edge xid :concerns cid)]
                                                       (passage-ops a at shown {:personal personal :all pv :value (value-str v)})
                                                       [(edge xid :contradicts a)]
                                                       (when old-q
                                                         (concat (passage-ops b (first (edges-from kg (:id old-q) :quotes)) (get (props old-q) "quote")
                                                                              {:value (value-str w) :kind (get (props old-q) "passage-kind")})
                                                                 [(edge xid :contradicts b)]))))))}))
                    items)
              by-new (into {} (map (fn [it m] [(:key it) (:candidate m)]) items made))
              passage? #(= :Passage (get-in kg [:concepts (str %) :kind]))
              contra (keep-indexed
                      (fn [i x]
                        (when (and (map? x) (seq (str (:about x))) (seq (str (:quote x))))
                          (let [xid (str "x-" k "-" i) q (str "q-" k "-c" i) named (:passage x)]
                            {:dropped (and (some? named) (not= "" (str named)) (not (passage? named)))
                             :ops (concat (passage-ops q pid (:quote x) {:all pv})
                                          [(node xid :Contradiction (sc (:about x)) {"about" (clip (sc (:about x)) 400) "status" "open"})
                                           (edge xid :contradicts q)]
                                          (when (passage? named) [(edge xid :contradicts (str named))]))})))
                      (:contradictions j))
              asked-before (set (map #(norm (get (props %) "text")) (of-kind kg :Question)))
              asks (keep-indexed
                    (fn [i x]
                      ;; a question asked in an earlier part is not asked again
                      (when (and (map? x) (seq (str/trim (str (:question x)))) (not (asked-before (norm (sc (:question x))))))
                        (let [qid (str "qn-" k "-" i)
                              about (let [s (slug (:concept x) "")] (or (by-new s) (:id (get by-key s))))]
                          (concat [(node qid :Question (clip (sc (:question x)) 80) {"text" (clip (sc (str/trim (str (:question x)))) 2000) "status" "open"})]
                                  (when about [(edge qid :asks-about about)])))))
                    (when-not onto? (:questions j)))
              dropped (count (filter :dropped contra))]
          {:tokens (+ (:tokens-in r 0) (:tokens-out r 0))
           :events [(event graph (str id "-" k)
                           (concat (mapcat :ops made) (mapcat :ops contra) (apply concat asks)
                                   (transcript-ops k {:message message :status "done"
                                                      :tokens-in (:tokens-in r 0) :tokens-out (:tokens-out r 0) :ms (:ms r 0)
                                                      :tool "read-part" :input message :home home
                                                      :result (str (count made) " candidates, " (count contra) " contradictions, " (count asks) " questions"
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

(defn- merge-fold
  "Node candidates `losers` merged into `root` by name, folded into it — no
   value dropped unseen: a field only the losers give is CARRIED onto the
   root (the first in reading order; its evidence came along with the
   merge's passages), personal ones too (the root's vaulted `personal`,
   written again); a field the root and the losers give DIFFERENT values is
   ONE Contradiction concerning the root, each candidate giving it a side —
   a passage stating its value (personal fields are never compared: a
   passage's value is in clear). Step `k`; `gid` and `owner` to read the
   vault."
  [kg k gid owner root losers]
  (let [r (get-in kg [:concepts root])
        cs (cons r (keep #(get-in kg [:concepts %]) losers))
        first-q (fn [c] (get-in kg [:concepts (first (sort (edges-from kg (:id c) :supported-by)))]))
        secret (fn [c] (when (typing/vault-ref? (get (props c) "personal"))
                         (some-> (get (vault-values gid c owner) "personal") json/read-str)))]
    (when (every? #(= "node" (ckind %)) cs)
      (let [ps (map #(:properties (proposal %)) cs)
            carried (reduce (fn [m p] (merge p m)) {} (reverse ps))   ; the root first, then each loser's own
            personal (reduce (fn [m c] (merge (secret c) m)) {} (reverse cs))
            fields (sort (distinct (mapcat keys ps)))
            fights (for [f fields
                         :let [givers (filter #(contains? (:properties (proposal %)) f) cs)
                               vals* (distinct (map #(value-str (get (:properties (proposal %)) f)) givers))]
                         :when (> (count vals*) 1)]
                     [f givers])
            p (proposal r)]
        (concat
         (when (or (not= carried (:properties p)) (not= personal (or (secret r) {})))
           [[:node-set root {:properties (cond-> (assoc (props r) "proposal" (typing/json-str (assoc p :properties carried)))
                                           (and (seq personal) (vault/keyed?)) (assoc "personal" (json/write-str personal)))}]])
         (apply concat
                (for [[fi [f givers]] (map-indexed vector fights)
                      :let [xid (str "xm-" k "-" root "-" fi)]]
                  (concat [(node xid :Contradiction (str (:title r) ": " f)
                                 {"about" (clip (str (:title r) ": " f) 400) "status" "open" "field" f})
                           (edge xid :concerns root)]
                          (apply concat
                                 (for [[gi c] (map-indexed vector givers)
                                       :let [q (first-q c) id (str xid "-" gi)]
                                       :when q]
                                   (concat (passage-ops id (first (edges-from kg (:id q) :quotes)) (get (props q) "quote")
                                                        {:value (value-str (get (:properties (proposal c)) f)) :kind (get (props q) "passage-kind")})
                                           [(edge xid :contradicts id)])))))))))))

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
  "The ENGINE merges candidates of one normalised name (and type — a
   relation of the same id and ends); a pair one name holds the other's
   words of goes to the model for a same-as judgement (at most
   `merge-pairs-max`) — a judgement that failed is a trouble (tried again),
   never «not the same». The lists kept as a Result (a handle), the calls in
   the transcript."
  [{:keys [id graph]} {:keys [home]} k]
  (let [kg (kg-of graph)
        open (sort-by (comp ordered-id :id) (remove #(= "link" (ckind %)) (open-candidates kg)))
        typ #(or (:type (proposal %)) (ckind %))
        mkey #(if (= "relation" (ckind %)) [(candidate-key %)] [(norm (:title %)) (typ %)])
        groups (sort-by (comp ordered-id :id first) (vals (group-by mkey open)))
        engine (for [g groups :when (> (count g) 1) l (rest g)] [(:id (first g)) (:id l) "engine" "the same name"])
        gone (set (map second engine))
        left (remove #(or (gone (:id %)) (= "relation" (ckind %))) open)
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
                   (let [r (call-model! {:task "extract" :system (same-system)
                                  :user (str "A «" (:title a) "»: " (:definition (proposal a)) "\nB «" (:title b) "»: " (:definition (proposal b)))})]
                     (if-let [tr (trouble r true)]
                       (apply spent tr r (map :r out))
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
                                 ;; each root once, with all it absorbed: one contradiction a field
                                 (mapcat (fn [[root ms]] (merge-fold kg k graph (owner-of graph) root (map #(nth % 2) ms)))
                                         (sort-by (comp ordered-id key) (group-by first merges)))
                                 [(node result :Result "merged" {"query" "engine merge by normalised name and type; model same-as for names one contains"
                                                                 "ids" (vec (map #(nth % 2) merges)) "count" (count merges)
                                                                 "taken-at" (iso (now)) "summary" (str (count merges) " merged, " (count pairs) " pairs judged")})]
                                 (transcript-ops k {:message "merge" :status "done" :tool "merge" :input (str (count open) " open candidates")
                                                    :tokens-in (reduce + (map #(:tokens-in (:r %) 0) judged))
                                                    :tokens-out (reduce + (map #(:tokens-out (:r %) 0) judged))
                                                    :ms (reduce + (map #(:ms (:r %) 0) judged)) :home home
                                                    :result (str (count merges) " merged") :produced []})
                                 [(edge (str "tc-" k) :returned result)]))]}))))

(def ^:private links-max "Pairs one run's link step judges, at most (`reading/pair-cap` per call)." 400)

(defn- link-step
  "Step 2 of the intake, over the whole session (a data graph's; an ontology
   graph's relations came from its parts): the ENGINE proposes pairs among
   the open node candidates and the home graph's nodes they mention
   (`fold/edge-candidates` — signals from the documents: page order, a
   definition naming another, numbered steps, one sentence), the model
   judges them in batches of `reading/pair-cap` and picks one of the
   ontology's relations or none — never a free-form edge. Each link a
   candidate supported by its ends' passages."
  [{:keys [id graph]} {:keys [home docs]} k]
  (let [kg (kg-of graph)
        ctx (home-of home)
        nodes (when-not (:onto? ctx)
                (vals (into {} (for [c (sort-by (comp ordered-id :id) (filter #(= "node" (ckind %)) (open-candidates kg)))
                                     :let [p (proposal c)] :when (and (seq (:id p)) ((:type-ids ctx) (:type p)))]
                                 [(:id p) c]))))
        quote-of (fn [c] (some #(get (props (get-in kg [:concepts %])) "quote") (sort (edges-from kg (:id c) :supported-by))))
        doc-of (fn [c] (some #(some-> (re-find #"^d(\d+)-" (str (first (edges-from kg % :quotes)))) second Long/parseLong)
                             (sort (edges-from kg (:id c) :supported-by))))
        steps (memoize (fn [i] (fold/numbered-steps (:text (nth docs i)))))
        concept (fn [c]
                  (let [p (proposal c) i (doc-of c) text (when i (:text (nth docs i)))
                        x {:id (:id p) :title (:title p) :definition (str (:definition p)) :kind ((:type-ids ctx) (:type p))
                           :evidence (str (quote-of c))}]
                    (cond-> x
                      (and text (fold/step-of (steps i) text x)) (assoc :step (fold/step-of (steps i) text x))
                      (and text (fold/sentence-of text x)) (assoc :sentence (fold/sentence-of text x)))))
        batch (mapv concept nodes)
        by-id (into {} (map (juxt (comp :id proposal) identity)) nodes)
        existing (when (seq batch)
                   (into {} (for [[nid] (in-graph home ctx (str/join " " (map :title batch)))
                                  :when (not (by-id nid))
                                  :let [n (graphs/with-reader home #(second (fold/node % nid)))] :when n]
                              [nid (assoc n :id nid)])))
        hkg (assoc (:heads ctx) :concepts existing)
        cands (when (seq batch) (fold/edge-candidates hkg batch (min links-max (* reading/pair-cap (max 1 (quot (+ (count batch) 24) 25))))))
        p (:profile ctx)
        rels (into {} (for [r (profile/relations p)] [(profile/qname (:id r)) (:id r)]))
        default-rel (some-> (profile/ordering-relation p) profile/qname)
        word (fn [nid] (or (some-> (get by-id nid) concept (select-keys [:title :definition :evidence])) (get existing nid) {:id nid}))
        judged (loop [[b & more] (partition-all reading/pair-cap cands) out []]
                 (if-not b
                   out
                   (let [r (call-model! {:task "extract" :system (reading/edges-instruction p false)
                                  ;; i18n-ignore
                                  :user (str (reading/pairs-block word b default-rel) "\n\nОцени каждую пару.")})]
                     (if-let [tr (trouble r true)]
                       (apply spent tr r (map :r out))
                       (recur more (conj out {:r r :pairs b :edges (:edges (reply-json (:text r)))}))))))]
    (if (map? judged)
      judged
      (let [links (vec (distinct
                        (for [{:keys [pairs edges]} judged
                              :let [asked (into {} (map (fn [c] [#{(:a c) (:b c)} c])) pairs)]
                              e edges :when (map? e)
                              :let [c (get asked #{(str (:from e)) (str (:to e))})
                                    t (or (not-empty (str (:type e))) default-rel)]
                              :when (and c (rels t))]
                          {:from (str (:from e)) :to (str (:to e)) :type t :why (str (:why e)) :signals (:why c)
                           :unsure (unsure e)})))
            made (map-indexed
                  (fn [i {:keys [from to type] :as l}]
                    (let [lid (str "l-" k "-" i)
                          title (str (or (:title (get by-id from)) (:title (get existing from)) from) " —" type "→ " (or (:title (get by-id to)) (:title (get existing to)) to))
                          ev (distinct (keep #(some-> (get by-id %) :id (as-> cid (first (sort (edges-from kg cid :supported-by))))) [from to]))]
                      {:candidate lid
                       :ops (concat [(node lid :Candidate title
                                           {"kind" "link" "status" "open" "description" (clip (:why l) 1000)
                                            "proposal" (json/write-str (cond-> (select-keys l [:from :to :type :why :signals]) (:unsure l) (assoc :unsure (:unsure l))))})]
                                    (for [q ev] (edge lid :supported-by q)))}))
                  links)
            tin (reduce + (map #(:tokens-in (:r %) 0) judged))
            tout (reduce + (map #(:tokens-out (:r %) 0) judged))]
        {:tokens (+ tin tout)
         :events [(event graph (str id "-" k)
                         (concat (mapcat :ops made)
                                 (transcript-ops k {:message "links" :status "done" :tool "link" :input (str (count cands) " pairs")
                                                    :tokens-in tin :tokens-out tout :ms (reduce + (map #(:ms (:r %) 0) judged)) :home home
                                                    :result (str (count made) " links") :produced (map :candidate made)})))]}))))

(defn- settle-step
  "The last step, no model call: (1) AGAINST THE GRAPH — an open node
   candidate whose id (or name and type) the home graph holds already is
   that node (`existing`), and each field the graph gives another value is a
   Contradiction («the graph says …, accepted by …»): the graph's value
   stands until a person decides; (2) QUESTIONS BACK TO PEOPLE — only for a
   reading in «accept everything» mode (as the browser's auto mode does): each
   open Question starts a conversation on the home graph (on its node when
   the graph holds it), the assistant's words kept by the session's owner,
   once (`key` q:<node>:<question>, as chat/question-asked!: a step run again
   answers the one that exists). Otherwise they wait as question cards
   (`candidates` :questions) the person puts to colleagues — or not."
  [{:keys [id graph]} {:keys [home opts]} k]
  (let [kg (kg-of graph)
        owner (owner-of graph)
        ctx (home-of home)
        found (fn [p]
                (when-let [tid ((:type-ids ctx) (:type p))]
                  (or (when (seq (:id p))
                        (when-let [n (graphs/with-reader home #(second (fold/node % (:id p))))]
                          (when (= tid (:kind n)) [(:id p) n])))
                      (first (for [[nid _ title] (graphs/search home (str (:title p)) 5 "hybrid" [(:type p)])
                                   :when (= (norm title) (norm (:title p)))
                                   :let [n (graphs/with-reader home #(second (fold/node % nid)))]
                                   :when (and n (= tid (:kind n)))]
                               [nid n])))))
        ops (when-not (:onto? ctx)
              (apply concat
                     (for [c (sort-by (comp ordered-id :id) (filter #(= "node" (ckind %)) (open-candidates kg)))
                           :let [p (proposal c)
                                 [nid n] (when-not (:existing p) (found p))]
                           :when n
                           :let [pf (:personal (typing/field-marks (:profile ctx) (:kind n)))
                                 q (first (sort (edges-from kg (:id c) :supported-by)))
                                 fights (for [[f v] (:properties p) :let [g (get (:properties n) f)]
                                              :when (and (some? g) (not (contains? pf f)) (not (typing/vault-ref? g)) (not= (value-str v) (value-str g)))]
                                          [f v g])]]
                       (concat [[:node-set (:id c) {:properties (assoc (props c) "proposal" (typing/json-str (assoc p :existing nid :id nid)))}]]
                               (apply concat
                                      (for [[i [f v g]] (map-indexed vector fights)
                                            :let [xid (str "xg-" k "-" (:id c) "-" i)]]
                                        (concat [(node xid :Contradiction (str (:title p) ": " f)
                                                       {"about" (clip (str (:title p) ": " f) 400) "status" "open" "field" f
                                                        "graph-value" (clip (value-str g) 1000) "graph-by" (str (or (:changed-by n) (:added-by n)))})
                                                 (edge xid :concerns (:id c))]
                                                ;; the document's side: a passage stating its value (the graph's is the node itself)
                                                (when-let [qn (get-in kg [:concepts q])]
                                                  (let [a (str "qg-" k "-" (:id c) "-" i)]
                                                    (concat (passage-ops a (first (edges-from kg q :quotes)) (get (props qn) "quote")
                                                                         {:value (value-str v) :kind (get (props qn) "passage-kind")})
                                                            [(edge xid :contradicts a)]))))))))))
        author {:id owner :name (:author-name opts)}
        asked (for [qn (sort-by (comp ordered-id :id) (of-kind kg :Question))
                    :when (and (:auto opts) (= "open" (get (props qn) "status")) (nil? (get (props qn) "conversation")))
                    :let [about (get-in kg [:concepts (first (edges-from kg (:id qn) :asks-about))])
                          nid (str (:id (proposal about)))
                          text (get (props qn) "text")
                          on-node? (and (seq nid) (some? (graphs/with-reader home #(fold/node % nid))))
                          src (some #(get (props (get-in kg [:concepts %])) "quote") (sort (edges-from kg (:id about) :supported-by)))
                          [st cv] (conversations/start! home (cond-> {:target (if on-node? {:kind "node" :id nid} {:kind "graph"})
                                                                      :text text :author author :ai true
                                                                      :key (str "q:" nid ":" (str/lower-case (str/trim text)))}
                                                               (seq src) (assoc :source (clip src 2000))))]
                    :when (= 200 st)]
                [:node-set (:id qn) {:properties (assoc (props qn) "conversation" (str (:id cv)))}])
        asked (vec asked)
        n-x (count (filter #(and (= :node-set (first %)) (str/starts-with? (second %) "xg-")) ops))]
    {:events [(event graph (str id "-" k)
                     (concat ops asked
                             (transcript-ops k {:message "settle" :status "done" :tool "settle" :input home :home home :ms 0
                                                :tokens-in 0 :tokens-out 0
                                                :result (str n-x " contradictions with the graph, " (count asked) " questions asked")
                                                :produced []})))]}))

;; --- what a person decided, written back -----------------------------------------------

(defn- record!
  "A person's decision into session `gid`: `f` reads the session graph as it
   stands — UNDER its run's lock, so two decisions of one thing never both
   pass — and gives the ops (one event) or {:error}. Written by the
   session's own code (graphs/*session-run*), never through a door. A
   slice-1 session (its ontology 1.0.0) takes none. → :ok, {:error} or the refusal."
  [gid f]
  (let [rid (ffirst (q "SELECT id FROM runs WHERE graph=? ORDER BY changed DESC LIMIT 1" gid))]
    (if (:h1? (meta-of gid))
      {:error (str h1-why ": a session read before slice 2 takes no decisions")}
      (locking (run-lock rid)
        (let [ops (f (kg-of gid))]
          (if (map? ops)
            ops
            (let [r (binding [graphs/*session-run* true]
                      (graphs/append! gid [(event gid (str "dec-" (random-uuid)) ops)] nil))]
              (if (:error r) r (do (x! "UPDATE session_meta SET changed=? WHERE graph=?" (now) gid) :ok)))))))))

(defn decided!
  "A person (`who`) accepted or rejected session `gid`'s OPEN candidate
   `cid`: a Decision (outcome, by, at, note) deciding it, the candidate's
   status, and — accepted — what it `became` in the real graph ({graph id}).
   → :ok, or {:error} (no such open candidate: decided once)."
  [gid who cid outcome became note]
  (record! gid
           (fn [kg]
             (let [c (get-in kg [:concepts (str cid)])]
               (if-not (and c (= :Candidate (:kind c)) (= "open" (get (props c) "status")) (#{"accepted" "rejected"} outcome))
                 {:error (str "no open candidate " cid " to decide (accepted or rejected)")}
                 (let [did (str "dc-" (random-uuid))]
                   [(node did :Decision (str outcome " " (:title c))
                          {"outcome" outcome "by" (str who) "at" (iso (now)) "note" (some-> note (clip 1000))})
                    (edge did :decides (:id c))
                    [:node-set (:id c) {:properties (cond-> (assoc (props c) "status" outcome)
                                                      (and (= "accepted" outcome) (map? became) (string? (:graph became)) (string? (:id became)))
                                                      (assoc "became" {"graph" (:graph became) "id" (:id became)}))}]]))))))

(defn question-decided!
  "A person (`who`) put session `gid`'s open question `qid` to colleagues
   (`outcome` \"asked\", the conversation's id when known) or dismissed it
   (\"dismissed\"): a Decision (accepted / rejected, by, at) deciding it —
   so it is offered no more, after a resume too — and, dismissed, the
   question dropped. → :ok or {:error} (no such open question, decided once)."
  [gid who qid outcome conversation]
  (record! gid
           (fn [kg]
             (let [qn (get-in kg [:concepts (str qid)])]
               (if-not (and qn (= :Question (:kind qn)) (= "open" (get (props qn) "status"))
                            (empty? (edges-to kg (:id qn) :decides)) (#{"asked" "dismissed"} outcome))
                 {:error (str "no open question " qid " to decide (asked or dismissed)")}
                 (let [did (str "dc-" (random-uuid))]
                   [(node did :Decision (str outcome " " (:title qn))
                          {"outcome" (if (= "asked" outcome) "accepted" "rejected") "by" (str who) "at" (iso (now))})
                    (edge did :decides (:id qn))
                    [:node-set (:id qn) {:properties (cond-> (props qn)
                                                       (= "dismissed" outcome) (assoc "status" "dropped")
                                                       (and (= "asked" outcome) (string? conversation) (seq conversation))
                                                       (assoc "conversation" (clip conversation 100)))}]]))))))

(defn decide!
  "A person (`who`) settled session `gid`'s OPEN contradiction `xid`:
   `passage` the side found right (nil: the graph's value stands), `note`
   why. A Decision (answered, by, at, note) that `chose` the passage, the
   contradiction resolved — and only the WINNER proposed: the candidate it
   concerns takes the chosen passage's value for its field; with no passage
   the field leaves its proposal (the graph's value stands, for every later
   read too). → {:candidate the candidate, whatever its status — accepted
   already, it names what it `became`} or {:error}."
  [gid who xid passage note]
  (let [cid (atom nil)
        r (record! gid
                   (fn [kg]
                     (let [x (get-in kg [:concepts (str xid)])
                           sides (set (edges-from kg (str xid) :contradicts))]
                       (cond
                         (not (and x (= :Contradiction (:kind x)) (= "open" (get (props x) "status"))))
                         {:error (str "no open contradiction " xid)}
                         (and (some? passage) (not (sides (str passage))))
                         {:error (str passage " is no side of " xid)}
                         :else
                         (let [did (str "dc-" (random-uuid))
                               c (get-in kg [:concepts (first (edges-from kg (:id x) :concerns))])
                               f (get (props x) "field")
                               v (when passage (some-> (get (props (get-in kg [:concepts (str passage)])) "value") (json/read-str)))
                               p (when c (proposal c))]
                           (reset! cid (:id c))
                           (concat [(node did :Decision (str "answered " (:title x))
                                          {"outcome" "answered" "by" (str who) "at" (iso (now)) "note" (some-> note (clip 1000))})
                                    (edge did :decides (:id x))
                                    [:node-set (:id x) {:properties (assoc (props x) "status" "resolved")}]]
                                   (when passage [(edge did :chose (str passage))])
                                   (when (and c f)
                                     [[:node-set (:id c) {:properties (assoc (props c) "proposal"
                                                                             (typing/json-str (if (some? v)
                                                                                                (assoc-in p [:properties f] v)
                                                                                                (update p :properties dissoc f))))}]])))))))]
    (if (map? r)
      r
      (let [kg (kg-of gid)]
        {:candidate (when-let [c (get-in kg [:concepts @cid])] (candidate-view gid kg (owner-of gid) (contested kg) c))}))))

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
  (when (pos? (long (or (:tokens tr) 0)))
    (x! "UPDATE runs SET tokens=tokens+? WHERE id=? AND token=?" (long (:tokens tr)) id token))
  (cond
    (:fail tr) (do (set-state! id token "failed" (:fail tr)) (log "session run" id "failed:" (:fail tr)))
    ;; its day first: «waiting» without one would go on tomorrow, unasked
    (:cap tr) (do (x! "UPDATE runs SET day=COALESCE(day, ?) WHERE id=? AND token=?" (today) id token)
                  (set-state! id token "waiting" "daily-cap" (+ (now) cap-wait-ms))
                  (log "session run" id "waits: the daily cap"))
    (>= (inc attempts) retries-max)
    (do (set-state! id token "failed" (str "retries|" cursor "|" (:retry tr)))
        (log "session run" id "failed: step" cursor "—" (:retry tr) retries-max "times"))
    :else (let [wait (min backoff-max-ms (* @backoff-ms (bit-shift-left 1 (min 20 attempts))))]
            (x! "UPDATE runs SET attempts=attempts+1 WHERE id=? AND token=? AND state='running'" id token)
            (set-state! id token "waiting" (str "retry|" (:retry tr)) (+ (now) wait))
            (log "session run" id "waits" wait "ms:" (:retry tr)))))

(defn- recopied!
  "Session graph `graph` of run `id` (held with `token`) on the session
   ontology as it stands now: a session's copy is fixed when it is made and
   the server's sync never reaches session graphs, so a run continued after
   the ontology grew (a Step's `calls`, `model` … in 1.2.0) would be refused
   at its next step. Written as `bind!` writes one — a graph-set naming the
   ontology, its copy filled in by the append (`fold/bound`) — by the
   session's own writer, under the run's lock and token. Compared by the
   copy itself, not its version: a shipped log's last event id is the same
   from one version to the next. The event's id names the copy, so a retry
   is skipped."
  [id token graph]
  (when-let [{:keys [kg last-id]} (when (graphs/exists? graph) (graphs/kg-of ontology))]
    (let [copy (some-> (fold/ontology-copy-op kg ontology last-id) second :ontology-copy)
          g (:graph (graphs/heads graph))]
      (when (and copy (not (and (= ontology (:ontology g)) (= copy (:ontology-copy g)))))
        (locking (run-lock id)
          (when (= token (:token (run-of id)))
            (let [r (binding [graphs/*session-run* true]
                      (graphs/append! graph [(event graph (str id "-copy-" (Integer/toHexString (hash copy))) [[:graph-set {:ontology ontology}]])] nil))]
              (when (:error r) (throw (ex-info (str "the session graph refused the session ontology's copy: " (pr-str (:error r))) {:refused r})))
              (log "session" graph "now on the session ontology's current copy"))))))))

(defn- execute!
  "Run `id` held with `token`, step after step from its cursor, until it is
   done, stopped, taken over, waiting or failed. Its documents read once. A
   heartbeat beside it every third of the lease. A session made on an
   older session ontology takes its current copy first (`recopied!`)."
  [id token]
  (let [alive (atom true)
        beat (Thread/startVirtualThread #(beat-loop id token alive))]
    (try
      (let [{:keys [graph]} (run-of id)
            m (merge (meta-of graph) (plan-of graph))]
        (when-not (:h1? m) (recopied! id token graph))
        (loop []
          (let [{:keys [cursor total state tokens error day] :as r} (run-of id)]
            (cond
              (not= token (:token r)) (log "session run" id "taken over: this holder stops")
              (not= "running" state) (log "session run" id state)
              (:h1? m) (do (set-state! id token "failed" (str h1-why "|" (:title m)))
                           (log "session run" id "failed: read before slice 2 (" h1-why "): kept to read, never continued"))
              (>= cursor total) (do (set-state! id token "done")
                                    ;; read through: its documents' text is no longer kept
                                    (x! "UPDATE session_meta SET input=NULL WHERE graph=?" graph))
              ;; it waited for the cap of a day that is over: it stops — tomorrow's budget is spent only when asked
              (and (= "daily-cap" error) day (not= day (today)))
              (do (set-state! id token "stopped" (str "cap-day-ended|" day)) (log "session run" id "stopped: the cap of" day "is over"))
              (>= tokens (setting :max-tokens 5000000))
              (do (set-state! id token "failed" (str "token-limit|" (setting :max-tokens 5000000)))
                  (log "session run" id "failed:" tokens "tokens spent, [:sessions :max-tokens] reached"))
              :else
              (let [p (count (:parts m))
                    calls (atom [])
                    out (binding [*calls* calls]
                          (cond (zero? cursor) {:events (setup-events r m)}
                                (<= cursor p) (part-step r m cursor)
                                (= cursor (+ p 1)) (merge-step r m cursor)
                                (= cursor (+ p 2)) (link-step r m cursor)
                                :else (settle-step r m cursor)))
                    events (stepped (:events out) cursor @calls r)]
                (if (or (:cap out) (:fail out) (:retry out))
                  (waited! r token cursor out)
                  (when (= :ok (commit! r token cursor events (:tokens out)))
                    (x! "UPDATE runs SET error=NULL, day=NULL WHERE id=? AND token=?" id token)
                    (recur))))))))
      (catch Throwable e
        (log "session run" id "failed:" (ex-message e) (some->> (.getStackTrace e) (filter #(str/starts-with? (.getClassName ^StackTraceElement %) "loretile")) first str))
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

(defonce ^:private on-expired (atom (fn [_])))
(defn on-expired!
  "`f` called with the sessions each `expire!` let go — what keeps a cache of
   them (session-memory's index) drops theirs. One hook: the last one given."
  [f]
  (reset! on-expired f))

(defn expire!
  "Sessions not kept whose last write is older than [:sessions :days]: their
   graph, runs and record gone — and what caches them (`on-expired!`). → how many."
  []
  (let [cut (- (now) (* 86400000 (setting :days 30)))
        ;; a conversation's session lives as long as its conversation (§ 3c SESSION PRIVACY (2))
        alive? (fn [cv] (when-let [[g id] (some-> cv (str/split #" " 2))] (and (graphs/exists? g) (some? (conversations/one g id)))))
        old (for [[gid cv] (q "SELECT graph, conversation FROM session_meta WHERE kept=0 AND changed<?" cut)
                  :when (passed-over (str "session " gid ": is it to expire?") #(not (alive? cv)))]
              gid)]
    (doseq [gid old]
      (passed-over (str "session " gid ": its expiry")
                   #(do (stop! gid)
                        (when (graphs/exists? gid) (graphs/delete! gid))
                        ;; its files, whether or not its graph was ever written (a run that never took step 0)
                        (try (files/let-go! gid) (catch Exception e (log "session" gid "expired; its files are left to the sweep:" (ex-message e))))
                        (x! "DELETE FROM runs WHERE graph=?" gid)
                        (x! "DELETE FROM session_meta WHERE graph=?" gid)
                        (log "session" gid "expired"))))
    (when (seq old)
      (try (@on-expired (vec old)) (catch Exception e (log "expired sessions' caches left for the next round:" (ex-message e)))))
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
    (let [n (recover!)] (when (pos? n) (log n "session runs a stopped process held: taken over — each goes on from its last step, or says here why not")))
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
   refused (too many parts). `usage` is llm-cap/usage's {:used :cap};
   `onto?`: an ontology graph's reading (its relations come from its parts:
   no link calls)."
  [documents usage & [onto?]]
  (let [ps (parts-of documents)
        chars (reduce + (map (comp count :text) ps))
        out (long (or (config/get-in-config [:llm :max-output]) 4096))
        ;; the links: about 15 candidates a part, `pair-cap` per 25 of them, each call
        ;; `pair-cap` pairs of two ends' words and evidence (~400 tokens a pair), its instructions and answer
        pairs (min links-max (* reading/pair-cap (max 1 (quot (+ (* 15 (count ps)) 24) 25))))
        link-calls (if onto? 0 (quot (+ pairs reading/pair-cap -1) reading/pair-cap))
        ;; each part, its instructions and memory, its answer; the merge's pairs; the links' calls
        tokens (+ (quot chars 3) (* (count ps) 4500) (* merge-pairs-max 400)
                  (* link-calls (+ (* reading/pair-cap 400) 1500 out)))
        {:keys [used cap]} usage
        mx (setting :max-parts 400)]
    (cond-> {:parts (count ps) :tokens tokens :used used :cap cap
             :share (when (and cap (pos? cap)) (double (/ tokens (max 1 (- cap (or used 0))))))}
      (> (count ps) mx) (assoc :refusal (str "at most " mx " parts per run ([:sessions :max-parts]); these documents have " (count ps))))))

(defn start-read!
  "A new session reading `documents` [{:name :text :source?}] for `owner`
   (bound to `browser`, with sign-in off) into graph `home` → {:session gid
   :run id}. Queued: the loop takes it. `opts`: {:perspective :own (what an
   ontology read describes — the file card's choice), :auto («Accept
   everything it proposes»), :locale (new content's language), :author-name,
   :conversation [graph id] (the session kept for it, never expired while it is)}."
  [owner home documents title & [browser opts]]
  (let [gid (str "urn:loretile:session:" (random-uuid))
        rid (str "run-" (random-uuid))
        docs (mapv #(select-keys % [:name :text :source :file :text-key]) documents)
        t (now)]
    (proj/transact! (db)
                    #(do (x! "INSERT INTO session_meta (graph, owner, browser, home, title, created, changed, kept, documents, input, opts, conversation) VALUES (?,?,?,?,?,?,?,0,?,?,?,?)"
                             gid owner browser home title t t (count docs)
                             ;; a text in the file store is read from there (`input-of`), never kept twice
                             (pr-str {:documents (mapv (fn [d] (cond-> d (:text-key d) (dissoc :text))) docs)})
                             (pr-str (select-keys opts [:perspective :own :auto :locale :author-name]))
                             (some->> (:conversation opts) (str/join " ")))
                         (x! "INSERT INTO runs (id, graph, kind, state, token, cursor, total, changed) VALUES (?,?,?,'queued',0,0,?,?)"
                             rid gid read-kind (+ extra-steps (count (parts-of docs))) t)
                         nil))
    ;; the session holds its documents' files (their originals, their texts): kept while it is
    (doseq [[i d] (map-indexed vector docs)
            sha (distinct (keep identity [(get-in d [:file :sha256]) (some-> (:text-key d) (str/replace #"^sha256/" ""))]))]
      (files/hold! sha gid (str "d" i) {:id owner :browser browser}))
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
   `status` (searched by words and meaning: session-memory/searched)."
  [owner browser]
  (let [gids (map first (if browser
                          (q "SELECT graph FROM session_meta WHERE owner=? AND browser=? ORDER BY changed DESC" owner browser)
                          (q "SELECT graph FROM session_meta WHERE owner=? ORDER BY changed DESC" owner)))
        days (setting :days 30)]
    (vec (for [gid gids :let [m (meta-of gid)]]
           (assoc (status gid) :expires (+ (:changed m) (* 86400000 days)) :kept (:kept m))))))

;; --- POST /api/session -------------------------------------------------------------------

(defn- documents-problem [documents]
  (when-not (and (sequential? documents) (seq documents) (every? #(and (map? %) (string? (:text %)) (seq (:text %))) documents))
    "documents: [{name text source?}], each with its text"))

(defn- home-problem
  "Why graph `graph` cannot take a session's reading, or nil: none such, a
   shipped one, a session. A data graph takes nodes and links, an ontology
   graph types and relations."
  [graph]
  (let [h (when (and (string? graph) (not (schema/session-id? graph)) (graphs/exists? graph)) (graphs/heads graph))]
    (cond (nil? h) [404 (str "no graph " graph)]
          (schema/shipped? graph) [400 (str graph " is a shipped graph: no reading goes into it")])))

(defn- opts-of
  "A start's reading options from its body, checked: unknown values dropped."
  [{:keys [perspective own auto locale conversation graph]} who]
  (cond-> {:author-name (:name who)}
    (#{"data" "business" "own"} perspective) (assoc :perspective perspective)
    (and (string? own) (<= (count own) 2000)) (assoc :own own)
    (true? auto) (assoc :auto true)
    (and (string? locale) (re-matches #"[a-z]{2}" locale)) (assoc :locale locale)
    ;; a conversation OF THE HOME GRAPH (whose role the start checks), one that exists
    (and (map? conversation) (string? (:graph conversation)) (string? (:id conversation))
         (= (:graph conversation) graph)
         (some? (conversations/one (:graph conversation) (:id conversation))))
    (assoc :conversation [(:graph conversation) (:id conversation)])))

(defn api
  "POST /api/session {op …} as person `who` ({:id}, signed in; {:id :browser}
   with sign-in off — `browser` the hash of its secret, nil when it has none) → [status
   body]. estimate {graph documents} · start {graph documents title?
   perspective? own? auto? locale? conversation?} ·
   status | stop | resume | offered | shown | candidates | transcript | trajectory {session} ·
   decided {session candidate outcome became? note?} · question {session
   question outcome asked|dismissed conversation?} · decide {session
   contradiction passage? note?} · keep {session kept?} ·
   list (with a query: session-memory/api's). Every op on a session but start, estimate and list on one
   `who` started (and, with :browser, from that browser) — anyone else is
   answered as if it did not exist (404). `usage`: today's cap (llm-cap/usage)."
  [who {:keys [op session graph documents title candidate outcome became note contradiction passage] :as body} & [usage]]
  (let [op (some-> op name)
        mine? #(mine? session who)]
    (cond
      (nil? (:id who)) [401 {:error "who starts a session: sign in, or name the author"}]
      (#{"start" "estimate"} op)
      (let [e (when-not (documents-problem documents) (estimate documents usage (boolean (:ontology-graph? (when (and (string? graph) (graphs/exists? graph)) (graphs/heads graph))))))]
        (cond (home-problem graph) (let [[st why] (home-problem graph)] [st {:error why}])
              (documents-problem documents) [400 {:error (documents-problem documents)}]
              (= "estimate" op) [200 e]
              (:refusal e) [413 {:error (:refusal e)}]
              (>= (active-of (:id who)) (setting :runs-per-person 2))
              [429 {:error (str "at most " (setting :runs-per-person 2) " runs of yours at once ([:sessions :runs-per-person]): stop one, or wait for it")}]
              :else [200 (start-read! (:id who) graph documents (or (not-empty (str title)) (str/join ", " (map :name documents))) (:browser who)
                                      (opts-of body who))]))
      (= "list" op) [200 {:sessions (if (and (contains? who :browser) (nil? (:browser who))) [] (listed (:id who) (:browser who)))}]
      (not (mine?)) [404 {:error (str "no session " session)}]
      :else
      (case op
        "status" [200 (status session)]
        "stop" [200 (assoc (status session) :stopped (stop! session))]
        "resume" (if (:h1? (meta-of session))
                   [409 {:error (str h1-why ": read before slice 2 — its cards and transcript stay, start a new reading to continue")}]
                   [200 (assoc (status session) :resumed (resume! session))])
        "offered" [200 {:session session :first (offered! session)}]
        "shown" (do (shown! session) [200 (status session)])
        "candidates" [200 (assoc (candidates session) :session session)]
        "decided" (let [r (decided! session (:id who) candidate (some-> outcome name) became note)]
                    (if (map? r) [400 {:error (str (or (:error r) "refused"))}] [200 {:session session :decided candidate}]))
        "question" (let [r (question-decided! session (:id who) (:question body) (some-> outcome name) (:conversation body))]
                     (if (map? r) [400 {:error (str (or (:error r) "refused"))}] [200 {:session session :question (:question body)}]))
        "decide" (let [r (decide! session (:id who) contradiction passage note)]
                   (if (:error r) [400 {:error (str (:error r))}] [200 (assoc r :session session)]))
        "transcript" [200 {:session session :turns (transcript session)}]
        "trajectory" [200 (trajectory session)]
        ;; KEEP (§ 3c): exempt from [:sessions :days]; its memory offered to its owner's next sittings (session-memory)
        ;; its last write stays its last write: letting go never restarts the days it has left
        "keep" (do (x! "UPDATE session_meta SET kept=? WHERE graph=?" (if (false? (:kept body)) 0 1) session)
                   [200 (status session)])
        [400 {:error "op is estimate, start, status, stop, resume, offered, shown, candidates, decided, question, decide, transcript, trajectory, keep, memory or list"}]))))
