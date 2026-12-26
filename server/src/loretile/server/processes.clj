(ns loretile.server.processes
  "PROCESSES — what the Flow add-on's views read (wiki/Flow.md § 1, wiki/Code.md
   § PROCESSES). Only where the add-on is installed ([:addons flow]): with none,
   `POST /api/processes` answers 404 and the app renders nothing of Flow.
   Everything here is READ off Loretile's own graphs as the viewer — the
   definitions graphs (a node of the pack's `Process`), their cases graphs
   (`…:cases:<process>:<8 hex of the definitions URN>:r<n>`, Flow's naming), the
   releases (`versions`) — and Flow's edge is only asked whether it answers
   (`addons/reach`). Pack names are read under the graph's own prefix for the
   pack (`prefix-of`), never as the literal `flow/`.

   ponytail: every definitions graph and each of its cases graphs is built
   whole (`graphs/kg-of`, cached per head) on each list; a cross-graph count
   table when a site keeps hundreds of releases."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.schema :as schema]
            [loretile.typing :as typing]
            [loretile.server.access :as access]
            [loretile.server.addons :as addons]
            [loretile.server.cards :as cards]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.people :as people]
            [loretile.server.scenes :as scenes]
            [loretile.server.versions :as versions])
  (:import (java.security MessageDigest)))

(def pack "Flow's pack, whose names the views read." "urn:loretile:pack:flow")


(defn- shipped
  "Map `m` (a title for the app) with node `n`'s shipped translations
   (`:i18n`, profile/shown), when it has some."
  [m n]
  (cond-> m (:i18n n) (assoc :i18n (:i18n n))))

(defn installed
  "The Flow add-on as configured — [name settings] of the [:addons] entry named
   «flow» — or nil: then nothing of Flow exists here."
  []
  (some (fn [[n a]] (when (= "flow" (name n)) [(name n) a])) (config/get-in-config [:addons])))

(def cases-re "A cases graph's id: its process, the definitions graph's hash, the release." #":cases:([^:]+):([0-9a-f]{8}):(r\d+)$")

(defn- h8 [^String s]
  (subs (apply str (map #(format "%02x" %) (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8")))) 0 8))

(defn prefix-of
  "The prefix graph `gid`'s ontology includes Flow's pack under, or nil when
   it does not include it."
  [gid]
  (let [o (get-in (graphs/heads gid) [:graph :ontology])
        pins (when (string? o) (fold/include-closure (get-in (graphs/heads o) [:graph :includes])))
        pin (some #(when (= pack (schema/urn-base (:urn %))) %) pins)]
    (when pin (or (:prefix pin) (fold/suggested-prefix pack (get-in (graphs/heads pack) [:graph :prefix]))))))

(defn- may? "May `who` read graph `gid`? Signed in: a role on it; sign-in off: yes." [gid who]
  (or (not (access/on?)) (some? (access/role gid who))))

;; --- reading a graph's pack names -----------------------------------------------------

(defn- reader
  "Functions over kg `kg` whose pack prefix is `p`: `kind` a node's pack kind
   («HumanStep», nil for another), `prop` a node's or edge's pack field,
   `out` / `in` a node's edges of a pack relation."
  [kg p]
  (let [pre (str p "/")
        short #(let [s (some-> % typing/key-name)] (when (and s (str/starts-with? s pre)) (subs s (count pre))))
        by-rel (group-by #(short (:type %)) (:edges kg))]
    {:kind #(short (:kind %))
     :prop (fn [x f] (get-in x [:properties (str pre f)]))
     :out (fn [id rel] (filter #(= id (:from %)) (by-rel rel)))
     :in (fn [id rel] (filter #(= id (:to %)) (by-rel rel)))
     :of-kind (fn [k] (for [[id n] (:concepts kg) :when (= k (short (:kind n)))] [id n]))}))

(defn diagram
  "Process `pid` of kg `kg` (pack prefix `p`) as a flow: {:start :steps [{:id
   :title :kind :definition :end-state?}] :edges [{:from :to :kind next|deadline|call
   :outcomes :order}] :triggers [{:id :title :kind :schedule}]} — its steps (`step-of`), the ways between them (`next`
   with its outcomes and order, `on-deadline`)."
  [kg p pid]
  (let [{:keys [kind prop out in]} (reader kg p)
        cs (:concepts kg)
        steps (set (map :from (in pid "step-of")))
        e (fn [k x] {:from (:from x) :to (:to x) :kind k :outcomes (vec (prop x "outcomes")) :order (prop x "order")})]
    {:start (:to (first (out pid "starts-with")))
     :steps (vec (for [s (sort steps) :let [n (cs s)] :when n]
                   (shipped (cond-> {:id s :title (or (:title n) s) :kind (kind n) :definition (:definition n)}
                              ;; pack 1.10.0: an end step names how the case ends
                              (prop n "end-state") (assoc :end-state (prop n "end-state")))
                            n)))
     ;; what starts a case without a person (pack 1.6.0): the start event's badges
     :triggers (vec (for [x (sort-by :from (in pid "triggers")) :let [n (cs (:from x))] :when n]
                      (shipped {:id (:from x) :title (or (:title n) (:from x)) :kind (prop n "trigger-kind") :schedule (prop n "schedule")} n)))
     :edges (vec (concat (for [s (sort steps) x (sort-by #(or (prop % "order") 0) (out s "next")) :when (steps (:to x))] (e "next" x))
                         (for [s (sort steps) x (out s "on-deadline") :when (steps (:to x))] (e "deadline" x))))}))

(defn- latest-approved "Graph `gid`'s newest APPROVED release, or nil." [gid]
  (first (filter #(and (= "data" (:kind %)) (= "approved" (:status %))) (versions/versions gid))))

(defn- release-row [v] (when v (select-keys v [:version :at :approved-at :approved-by-name :auto-approved :checks])))

(defn cases-graphs
  "The cases graphs of process `pid` of definitions graph `gid` that `who` may
   read, among graph ids `ids` — newest release last."
  [ids gid pid who]
  (let [h (h8 gid)]
    (sort-by #(parse-long (subs (nth (re-find cases-re %) 3) 1))
             (filter #(when-let [[_ q x] (re-find cases-re %)] (and (= q pid) (= x h) (may? % who))) ids))))

(defn- state-counts
  "Cases by state in cases graph `cg` — ONE query, as the viewer: {state n}."
  [cg p]
  (let [{:keys [steps]} (graphs/if-readable #(scenes/run-view cg (str "MATCH (c:`" p "/Case`) RETURN c.`" p "/state` AS state, count(c) AS cases") {:cap 50}))]
    (into {} (for [[s n] (:rows (:table (peek steps))) :when (and (string? s) (number? n))] [s n]))))

(defn- end-counts
  "The ENDED cases of cases graph `cg` by how they ended (pack 1.10.0, the case's `ended-as`), as the viewer: {end n} —
   {} on a graph pinned to an older pack (no such field: the query is refused). The ONE place ended cases are
   counted by their end (the list's tags, Home's tile)."
  [cg p]
  (let [{:keys [steps]} (try (scenes/run-view cg (str "MATCH (c:`" p "/Case`) WHERE c.`" p "/ended-as` IS NOT NULL RETURN c.`" p "/ended-as` AS ended, count(c) AS cases") {:cap 50})
                             (catch Exception _ nil))]
    (into {} (for [[s n] (:rows (:table (peek steps))) :when (and (string? s) (number? n))] [s n]))))

(defn- operator?
  "Is `who` one of Flow's operators: the roles its retry / cancel / reconcile
   actions name (an admin, or anyone with sign-in off, too)."
  [who [n a]]
  (or (not (access/on?)) (access/admin? who)
      (let [mine (set (map str/lower-case (:roles who)))]
        (boolean (some #(mine (str/lower-case %))
                       (mapcat :roles (filter #(#{"retry" "cancel" "reconcile"} (:id %)) (addons/declarations n a))))))))

(defn listed
  "Every process in the definitions graphs `who` may read: {:graph :graph-title
   :id :title :release :counts {state n} :cases-graphs}, with the edge's
   reachability {:available? :seen :again-ms?} and, for an operator,
   {:operator? true :parked n}."
  [who]
  (let [[n a :as fl] (installed)
        {:keys [reachable? seen]} (addons/reach n a)
        gs (graphs/list-graphs)
        ids (mapv :id gs)
        rows (vec (for [{:keys [id title archived]} (sort-by #(str/lower-case (str (:title %))) gs)
                        :when (and (not archived) (not (re-find cases-re id)) (may? id who))
                        :let [h (graphs/if-readable #(graphs/heads id))]
                        :when (and h (not (:ontology-graph? h)) (not (fold/records-graph? h)))
                        :let [p (prefix-of id)] :when p
                        :let [kg (:kg (graphs/kg-of id))
                              rel (release-row (latest-approved id))]
                        [pid node] (sort-by first ((:of-kind (reader kg p)) "Process"))
                        :let [cgs (cases-graphs ids id pid who)]]
                    {:graph id :graph-title (or title (get-in h [:graph :title]) id) :id pid :title (or (:title node) pid) :i18n (:i18n node) :release rel
                     :counts (apply merge-with + {} (map #(state-counts % p) cgs)) :ends (apply merge-with + {} (map #(end-counts % p) cgs))
                     :cases-graphs (vec cgs)}))
        op? (operator? who fl)]
    (cond-> {:available? reachable? :processes rows}
      seen (assoc :seen seen)
      (not reachable?) (assoc :again-ms addons/unknown-ms)
      op? (assoc :operator? true :parked (reduce + (map #(get-in % [:counts "parked"] 0) rows))))))

;; --- one process, one step, one case ----------------------------------------------

(defn- readable-kg [gid who]
  (when (and (string? gid) (may? gid who)) (when-let [p (prefix-of gid)] (when-let [kg (:kg (graphs/kg-of gid))] [kg p]))))

(defn- naming
  "What a reader names case `cid` (node `n`, `prop` its kg's reader) by:
   Flow titles a case «<process> <id>» — its own id or its entity's — so
   beside `:title` it says `:raw?` (only that), the process's title
   (`:process-title`, `:process-i18n`: the reader's language), an entity
   case's entity's own title in its graph when `who` may read it
   (`:entity-title`), and `:started` (its first step run's start) — the
   browser names it from these (loretile.processes/case-title)."
  [kg gid prop who cid n started]
  (let [pid (when (string? gid) (second (re-find cases-re gid)))
        pn (get-in kg [:concepts pid])
        eg (prop n "entity-graph") en (prop n "entity-node")
        title (:title n)
        et (when (and (string? eg) (string? en) (may? eg who)) (:title (get-in (:kg (graphs/kg-of eg)) [:concepts en])))]
    (cond-> {:title (or title cid)
             :raw? (or (nil? title) (= title cid) (str/ends-with? title (str " " cid)) (and (string? en) (str/ends-with? title (str " " en))))}
      pn (assoc :process-title (:title pn) :process-i18n (:i18n pn))
      et (assoc :entity-title et)
      started (assoc :started started))))

(defn- cases-in
  "The cases of cases graph `cg` (the nodes with a pack `state`): [{:graph :id :title :state}
   and `naming`'s]."
  [cg who]
  (when-let [[kg p] (readable-kg cg who)]
    (let [{:keys [prop of-kind]} (reader kg p)
          ;; each case's first step run's start (a run's id is «<case>/…»)
          started (reduce (fn [m [rid r]] (let [i (str/index-of rid "/") at (prop r "started-at")]
                                            (if (and i (string? at)) (update m (subs rid 0 i) #(if (and % (neg? (compare % at))) % at)) m)))
                          {} (of-kind "StepRun"))]
      (let [{:keys [out]} (reader kg p)
            ;; what each case waits for: its open cards (one query per cases graph)
            waits (cards/open-by-node who (access/on?) cg)]
        (for [[id n] (:concepts kg) :let [s (prop n "state")] :when (string? s)]
          (let [run (:to (first (out id "current")))
                step (when run (:to (first (out run "run-of"))))
                sn (get-in kg [:concepts step])
                ws (get waits id)]
            (cond-> (merge {:graph cg :id id :state s :mine? (boolean (and (:id who) (= (:id who) (prop n "initiator"))))} (naming kg cg prop who id n (started id)))
              (prop n "ended-as") (assoc :end-state (prop n "ended-as"))
              sn (assoc :step-title (:title sn) :step-i18n (:i18n sn))
              (seq ws) (assoc :waiting (vec (distinct (mapcat :roles ws))) :waiting-me? (boolean (some :may? ws))))))))))

(defn process
  "Process `pid` of definitions graph `gid`: {:title :graph :diagram :release
   :cases (the newest releases' first, at most 50)}, or nil."
  [gid pid who]
  (when-let [[kg p] (readable-kg gid who)]
    (when-let [n (get-in kg [:concepts pid])]
      {:graph gid :id pid :title (or (:title n) pid) :i18n (:i18n n) :diagram (diagram kg p pid) :release (release-row (latest-approved gid))
       :cases (vec (take 500 (mapcat #(sort-by :id (cases-in % who)) (reverse (cases-graphs (mapv :id (graphs/list-graphs)) gid pid who)))))})))

(defn- json-of [s] (when (string? s) (try (json/read-str s) (catch Exception _ nil))))

(defn- decisions-of
  "The Decision records of step `sid` in kg `kg` (pack prefix `p`), newest first:
   [{:run :at :outcome :rung :evidence}]."
  [kg p sid]
  (let [{:keys [prop out kind of-kind]} (reader kg p)
        cs (:concepts kg)]
    (->> (for [[rid r] (of-kind "StepRun")
               :when (some #(= sid (:to %)) (out rid "run-of"))
               x (out rid "decided-by")
               :let [d (cs (:to x))] :when (and d (= "Decision" (kind d)))]
           {:run rid :at (prop r "started-at") :outcome (prop r "outcome") :rung (prop d "rung") :evidence (json-of (prop d "evidence"))})
         (sort-by :at #(compare %2 %1)))))

(defn- accuracy
  "The latest MEASURED figures per outcome the decisions recorded — an AI
   rung's own (its run's outcome), or those the rungs had measured before a
   person decided (`earlier`, paired with its `candidates`): {outcome
   {:labels :correct :lower-bound :threshold :min-labels :decisions n}}."
  [ds]
  (let [seen (for [{:keys [rung outcome evidence]} ds
                   [o ev] (if (= "ai" rung)
                            [[outcome evidence]]
                            (map vector (get evidence "candidates") (get evidence "earlier")))
                   :when (and (string? o) (map? ev) (contains? ev "labels"))]
               [o ev])]
    (reduce (fn [m [o ev]]
              (if (contains? m o)
                (update-in m [o :decisions] inc)
                (assoc m o (assoc (into {} (for [k ["labels" "correct" "lower-bound" "threshold" "min-labels"] :when (contains? ev k)] [(keyword k) (get ev k)]))
                                  :decisions 1))))
            {} seen)))

(defn step
  "Step `sid` of process `pid` in definitions graph `gid`, for its AI panel:
   {:kind :ladder [{:rung rules|ai|person :title :model? :samples?}] :thresholds
   :decisions (the latest ten, from the process's cases graphs) :accuracy
   {outcome {…}} :checks (the latest approved release's)}, or nil."
  [gid pid sid who]
  (when-let [[kg p] (readable-kg gid who)]
    (when-let [s (get-in kg [:concepts sid])]
      (let [{:keys [kind prop out]} (reader kg p)
            cs (:concepts kg)
            task (fn [id] (let [t (cs id)] (cond-> (shipped {:id id :title (or (:title t) id)} t)
                                             (prop t "model") (assoc :model (prop t "model"))
                                             (prop t "model-task") (assoc :model-task (prop t "model-task"))
                                             (prop t "samples") (assoc :samples (prop t "samples")))))
            k (kind s)
            ladder (case k
                     "DecisionStep" (vec (concat (for [x (out sid "table")] (shipped {:rung "rules" :title (or (:title (cs (:to x))) (:to x))} (cs (:to x))))
                                                 (for [x (sort-by #(or (prop % "order") 0) (out sid "escalates-to"))] (assoc (task (:to x)) :rung "ai"))
                                                 (for [x (out sid "human-task")] (shipped {:rung "person" :title (or (:title (cs (:to x))) (:to x))} (cs (:to x))))))
                     "AIStep" (vec (for [x (out sid "ai-task")] (assoc (task (:to x)) :rung "ai")))
                     nil)
            ds (vec (mapcat (fn [cg] (when-let [[ckg cp] (readable-kg cg who)] (decisions-of ckg cp sid)))
                            (cases-graphs (mapv :id (graphs/list-graphs)) gid pid who)))
            ds (vec (take 10 (sort-by :at #(compare %2 %1) ds)))]
        (when ladder
          {:kind k :ladder ladder
           :thresholds (into {} (for [f ["auto-threshold" "min-labels" "spot-check" "person-only"] :let [v (prop s f)] :when (some? v)] [(keyword f) v]))
           :decisions (mapv #(dissoc % :evidence) ds)
           :accuracy (accuracy ds)
           :checks (:checks (latest-approved gid))})))))

(defn- who-did
  "Who or what did a step run, off its receipts and its decision: a person
   (by name), an AI (its model, the rung), or the system (a channel)."
  [receipts decision]
  (let [person (some :by receipts) model (some :ai-model receipts)
        ev (:evidence decision)]
    (cond person {:kind "person" :name (or (not-empty (:name (people/person person))) person)}
          model {:kind "ai" :model model :rung (:rung decision)}
          (= "ai" (:rung decision)) {:kind "ai" :model (or (get ev "model") (get ev "task")) :rung "ai"}
          (= "rules" (:rung decision)) {:kind "system" :name "rules"}
          (seq receipts) {:kind "system" :name (some :channel receipts)})))

(defn- ending
  "The outcomes of the step run `run` (`out` its kg's reader) that END its case:
   those whose `next` way leads DIRECTLY to a last step — an END step (pack
   1.10.0), one with no way on at all, or one whose every way on reaches an end
   step (Notify → Closed); a deadline way counts as onward, never as an end.
   → [outcome …].
   ponytail: one hop — an outcome reaching a last step only through automatic
   steps (Approve → Book → Done) is not told; walking them needs the pack to say
   which steps a case never waits at (every way here reaches Notify)."
  [out d run]
  (let [step (:to (first (out run "run-of")))
        ways (group-by :from (filter #(#{"next" "deadline"} (:kind %)) (:edges d)))
        end? (set (keep #(when (= "EndStep" (:kind %)) (:id %)) (:steps d)))
        last? (fn [s] (or (end? s) (every? (comp end? :to) (ways s))))]
    (vec (distinct (for [e (ways step) :when (and step (= "next" (:kind e)) (last? (:to e)))
                         o (:outcomes e)]
                     o)))))

(defn ^:private case-graph
  "What `with-case` reads of cases graph `gid`, once: {:kg :out :d} or nil."
  [gid]
  (let [pid (when (string? gid) (second (re-find cases-re gid)))
        p (when pid (prefix-of gid))
        kg (when p (:kg (graphs/kg-of gid)))]
    (when kg
      (let [rd (reader kg p)] {:kg kg :out (:out rd) :rd rd :p p :d (diagram kg p pid) :prof (fold/profile (graphs/heads gid))}))))

(def ^:private summary-max "How many of a case's fields its task card shows." 4)

(defn- card-case
  "What a task card shows of case `cid` (kg `kg`, reader `rd`, pack prefix
   `p`, profile `prof`): `naming`'s (its title), `:summary` — up to four of
   its type's REQUIRED fields it has, never a personal or pack one, each
   {:field (typing/describe's) :value} — `:advice`, the outcome the latest
   AI step of the case gave (advice, never a decision), and `:labels` {value
   {locale words}}: the ontology's words for `outcomes` and the advice (a
   card on My tasks has no form naming them)."
  [{:keys [kg rd p prof]} gid cid who outcomes]
  (let [{:keys [kind prop out of-kind]} rd
        cs (:concepts kg) n (cs cid) pre (str p "/")
        runs (sort-by :started (for [[rid r] (of-kind "StepRun") :when (str/starts-with? rid (str cid "/"))]
                                 {:started (prop r "started-at") :outcome (prop r "outcome")
                                  :ai? (= "AIStep" (kind (cs (:to (first (out rid "run-of"))))))}))
        fs (when (and (:kind n) (typing/checked? prof (:kind n))) (:fields (typing/describe prof (:kind n))))]
    (cond-> (naming kg gid prop who cid n (:started (first runs)))
      true (assoc :summary (vec (take summary-max
                                      (for [f fs :let [v (get-in n [:properties (:name f)])]
                                            :when (and (:required f) (some? v) (not (coll? v)) (not (typing/vault-ref? v))
                                                       (not (str/starts-with? (str (:name f)) pre)))]
                                        {:field f :value v}))))
      (some :ai? runs) (assoc :advice (:outcome (last (filter #(and (:ai? %) (:outcome %)) runs))))
      true (as-> x (let [wanted (set (keep #(some-> % str) (cons (:advice x) outcomes)))]
                     (assoc x :labels (into {} (for [t (:node-types prof) :when (typing/checked? prof (:id t))
                                                     f (:fields (typing/describe prof (:id t))) [k l] (:labels f)
                                                     :let [k (if (keyword? k) (name k) (str k))] :when (wanted k)]
                                                 [k l]))))))))

(defn with-case
  "Task card `c`, when it is a case's (its graph a cases graph, its
   conversation on a node there), with that case — `:case` {:graph :id},
   `:step` it waits at (its `context-ref` run's step; with no context-ref,
   the case's current one's) — and `:ends`, the outcomes that end the case
   (`ending`): they ask to be confirmed — only off the card's OWN run (a
   context-ref not written yet: none, never another step's). The case also as
   its card shows it (`card-case`: its title, summary, the AI's advice), read
   as `who`. Another card as it is. `graph-of` gid → `case-graph` (memoised
   by the caller over a list)."
  ([c] (with-case case-graph c nil))
  ([graph-of c] (with-case graph-of c nil))
  ([graph-of c who]
   (if-let [{:keys [kg out d] :as g} (when (:node c) (graph-of (:graph c)))]
     (let [own (when (get-in kg [:concepts (:context-ref c)]) (:context-ref c))
           run (or own (when (nil? (:context-ref c)) (:to (first (out (:node c) "current")))))]
       (assoc c :case (merge (when (and (:rd g) (get-in kg [:concepts (:node c)])) (card-case g (:graph c) (:node c) who (:outcomes c)))
                             {:graph (:graph c) :id (:node c)})
              :step (:to (first (out run "run-of")))
              :ends (if own (ending out d own) [])))
     c)))

(defn with-cases "Task cards `cs` each `with-case` as `who`, each cases graph read once." [cs & [who]]
  (let [g (memoize case-graph)] (mapv #(with-case g % who) cs)))

(defn case-of
  "Case `cid` of cases graph `gid`: {:case {:id :title :state :initiator :release
   :fields [[name value]]} :runs [{:id :title :step :kind :started :ended
   :outcome :branch :who :decision :receipts :documents}] :diagram :current
   :done :process :cards}, or nil — `:cards` those it waits on
   (cards/on-node, `with-case`), each `:may` or `:why` not for `who`
   (\"initiator\" when they started it)."
  [gid cid who]
  (when-let [[kg p] (readable-kg gid who)]
    (when-let [c (get-in kg [:concepts cid])]
      (let [{:keys [kind prop out in of-kind]} (reader kg p)
            cs (:concepts kg)
            pre (str p "/")
            pid (or (second (re-find cases-re gid)) (ffirst (of-kind "Process")))
            runs (sort-by :started (for [[rid r] (of-kind "StepRun") :when (str/starts-with? rid (str cid "/"))]
                                     (let [step (:to (first (out rid "run-of")))
                                           d (some #(let [d (cs (:to %))] (when (= "Decision" (kind d)) d)) (out rid "decided-by"))
                                           dec (when d {:title (:title d) :rung (prop d "rung") :row (prop d "row")
                                                        :inputs (json-of (prop d "input-values")) :evidence (json-of (prop d "evidence"))})
                                           by-kind (fn [k] (for [x (in rid "caused-by") :let [n (cs (:from x))] :when (= k (kind n))] [(:from x) n]))
                                           rs (vec (for [[xid x] (by-kind "Receipt")]
                                                     (into {:id xid :title (:title x)}
                                                           (for [[f k] [["status" :status] ["channel" :channel] ["by" :by] ["at" :at] ["message" :message]
                                                                        ["error-class" :error-class] ["ai-model" :ai-model] ["tokens-in" :tokens-in] ["tokens-out" :tokens-out]]
                                                                 :let [v (prop x f)] :when (some? v)] [k v]))))]
                                       {:id rid :title (:title r) :step step :kind (kind (cs step)) :step-title (:title (cs step)) :step-i18n (:i18n (cs step))
                                        :started (prop r "started-at") :ended (prop r "ended-at") :outcome (prop r "outcome") :branch (prop r "branch")
                                        :who (when (or (prop r "ended-at") (seq rs)) (who-did rs dec)) :decision dec :receipts (vec (sort-by :at rs))
                                        :documents (vec (for [[did dn] (by-kind "Document")] {:id did :name (prop dn "file-name") :type (prop dn "media-type") :size (prop dn "size-bytes")}))})))
            cur (:to (first (out cid "current")))
            fields-of (fn [x] (vec (for [[k v] (sort-by key (:properties x))
                                         :when (and (string? k) (not (str/starts-with? k pre)) (not (map? v)) (some? v))]
                                     [k v])))
            ;; the Start form's parts (wiki/Typed-Ontology.md § Owned parts): the case's own edges, not the pack's
            parts (for [e (:edges kg) :let [rel (typing/key-name (:type e)) n (cs (:to e))]
                        :when (and (= cid (:from e)) n (not (str/starts-with? rel pre)))]
                    {:relation rel :id (:to e) :title (or (:title n) (:to e)) :type (some-> (:kind n) typing/key-name) :fields (fields-of n)})]
        {:case (cond-> (merge {:id cid :state (prop c "state") :initiator (prop c "initiator") :release (prop c "release")
                               :end-state (prop c "ended-as") :fields (fields-of c)}
                              (naming kg gid prop who cid c (:started (first runs))))
                 (seq parts) (assoc :parts (vec (sort-by (juxt :relation :id) parts)))
                 ;; what the form picked in the graph Start ran on: ids there (an edge cannot cross graphs)
                 (seq (prop c "references")) (assoc :references {:graph (prop c "references-graph") :ids (prop c "references")}))
         :runs (vec runs)
         :process pid
         :diagram (when pid (diagram kg p pid))
         :current (some #(when (= cur (:id %)) (:step %)) runs)
         ;; the cards the case waits on, each with whether THIS person may decide it, else why not
         :cards (mapv (fn [k] (cond-> k
                                (and (= "excluded" (:why k)) (some? (:id who)) (= (:id who) (prop c "initiator"))) (assoc :why "initiator")))
                      (with-cases (cards/on-node who (access/on?) gid cid cur) who))
         :done (vec (distinct (keep #(when (:ended %) (:step %)) runs)))}))))

(defn api
  "POST /api/processes {op list|process|step|case …} as `who` → [status body].
   404 while Flow is not installed: nothing of it exists here."
  [who b]
  (let [op (some-> (:op b) name)
        up #(assoc % :available? (:reachable? (apply addons/reach (installed))))]
    (cond
      (nil? (installed)) [404 {:error "no Flow add-on is installed"}]
      (= "list" op) [200 (listed who)]
      (= "process" op) (if-let [x (process (:graph b) (str (:process b)) who)] [200 (up x)] [404 {:error "no such process"}])
      (= "step" op) (if-let [x (step (:graph b) (str (:process b)) (str (:step b)) who)] [200 x] [404 {:error "no AI on that step"}])
      (= "case" op) (if-let [x (case-of (:graph b) (str (:case b)) who)] [200 (up x)] [404 {:error "no such case"}])
      :else [400 {:error "op: list | process | step | case"}])))
