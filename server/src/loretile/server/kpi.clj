(ns loretile.server.kpi
  "THE KPI PAGE, the core's (`#/kpi`, wiki/Code.md § KPIs, wiki/Flow.md § 13b):
   KPIs COMPUTED from what the core already records — nothing declared, no
   target, nothing stored. One door, `POST /api/kpi {:days 7|30|90 :graph?}`
   (loretile.server.main), over the graphs the person may read (`visible?`,
   `access/role` behind it; sign-in off — every graph), or that one graph.

   Each KPI: a value, a series over the period (days for 7 and 30, weeks for
   90) and, where it names graphs, its rows per graph. Read from rows only:
   the projection (under each graph's lock), `llm_spend` (llm-cap), the
   conversations' own store (`conversation-store`, never the projection's
   connection), the graphs' summaries. Bounded: at most `graph-cap` graphs,
   and graphs past `budget-ms` are left out (`:partial`)."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.fold :as fold]
            [loretile.graph-store :as gs]
            [loretile.schema :as schema]
            [loretile.typing :as typing]
            [loretile.server.conversation-store :as cs]
            [loretile.server.graphs :as graphs]
            [loretile.server.llm-cap :as llm-cap]
            [loretile.server.config :as config]
            [loretile.server.projection :as proj]
            [loretile.server.questions :as questions])
  (:import (java.time Instant LocalDate ZoneOffset)))

(def periods #{7 30 90})
(def graph-cap "Graphs one answer reads, at most." 200)
(def budget-ms "Past this, the graphs not yet read are left out (`:partial`)." 4000)
(def listed "Graphs a KPI names, at most (the biggest first)." 8)
(def ^:private day-ms 86400000)

(defn buckets
  "The period's buckets, oldest first: [{:from ms :to ms :label \"YYYY-MM-DD\"}]
   — days for 7 and 30, weeks for 90 — the last ending at tomorrow 00:00 UTC."
  [days ^Instant now]
  (let [end (-> (LocalDate/ofInstant now ZoneOffset/UTC) (.plusDays 1) (.atStartOfDay ZoneOffset/UTC) .toInstant .toEpochMilli)
        width (if (> days 30) 7 1)
        n (long (Math/ceil (/ days width)))]
    (vec (for [i (range n) :let [to (- end (* (- n 1 i) width day-ms))]]
           {:from (- to (* width day-ms)) :to to
            :label (str (LocalDate/ofInstant (Instant/ofEpochMilli (- to (* width day-ms))) ZoneOffset/UTC))}))))

(defn- at
  "Time `x` of a row or a summary, nil when no date holds it: a graph stored
   before 2026-12-25 may carry one (`schema/timed` reads it as absent), and
   counting with it was «long overflow» for every graph's figures."
  [x]
  (when (schema/instant? x) x))

(defn- series
  "Counts (or `weights`' sums) of timestamps `tss` per bucket."
  ([bs tss] (series bs tss (repeat 1)))
  ([bs tss weights]
   (let [start (:from (first bs)) width (- (:to (first bs)) start)]
     (reduce (fn [v [ts w]] (let [i (when (number? ts) (quot (- (long ts) start) width))]
                              (if (and i (>= (long ts) start) (< i (count v))) (update v i + w) v)))
             (vec (repeat (count bs) 0)) (map vector tss weights)))))

(defn- median [xs] (when (seq xs) (let [v (vec (sort xs)) n (count v)]
                                    (if (odd? n) (v (quot n 2)) (quot (+ (v (dec (quot n 2))) (v (quot n 2))) 2)))))

;; --- one graph, from its rows ---------------------------------------------------------------

;; a node an include wrote, or a record (E8), is nobody's to review: out of every count
(def ^:private own "(reviewed IS NULL OR reviewed NOT IN ('include','record'))")
(def ^:private at-of "json_extract(data, '$.\"changed-at\"')")

(def checked-cap "Nodes a graph's conformance is checked on, at most (by id: «of N checked»)." 2000)
(def kg-cap "A graph bigger than this (accepted nodes) is not built whole for link rules and the model check." 5000)

(defn- engine-kinds
  "Graph heads `h`'s ENGINE node types as the projection writes a kind
   (\":name\"): a record type (E8) or one with a field a client writes
   (`written-by` — Flow's case: its state, initiator, release). An engine
   keeps such nodes; no person reviews them or links them by hand."
  [h]
  (let [p (fold/profile h)]
    (vec (for [{:keys [id]} (:node-types p)
               :when (or (typing/record-type? p id) (seq (:written-by (typing/field-marks p id))))]
           (str ":" (typing/key-name id))))))

(defn- people-own
  "A condition: for graph heads `h`, nothing of an engine's (`engine-kinds`);
   a record graph (`fold/records-graph?`) has nothing a person reviews.
   `col` the kind's column (an alias's)."
  [h col]
  (let [ks (engine-kinds h)]
    (cond (fold/records-graph? h) "0"
          (seq ks) (str col " NOT IN (" (str/join "," (map #(str "'" (str/replace % "'" "''") "'") ks)) ")")
          :else "1")))

(defn- graph-figures
  "Graph `gid`'s rows since `from` (ms): review coverage and the reviews (with
   when their node was added and who reviewed), reopened reviews, new nodes,
   orphans, stale material, who changed what, a sample of current nodes for
   the type check, whether it holds competency questions. Coverage, reviews,
   reopened reviews and orphans leave an engine's nodes out (`people-own`):
   Flow's cases are no one's to review."
  [gid from]
  (let [h (graphs/heads gid)]
   (graphs/read-graph
   gid
   (fn [db _]
     (let [mine (str own " AND " (people-own h "json_extract(data, '$.kind')"))
           mine-r (people-own h "json_extract(r.data, '$.kind')")
           mine-p (people-own h "json_extract(p.data, '$.kind')")
           mine-n (str own " AND " (people-own h "json_extract(n.data, '$.kind')"))
           one (fn [sql & ps] (first (apply proj/rows db sql ps)))
           col (fn [sql & ps] (mapv first (apply proj/rows db sql ps)))
           times (fn [sql & ps] (filterv at (apply col sql ps)))
           cnt (fn [sql & ps] (or (ffirst (apply proj/rows db sql ps)) 0))
           [accepted reviewed oldest]
           (one (str "SELECT count(*), count(reviewed), min(CASE WHEN reviewed IS NULL AND " at-of " > 0 THEN " at-of " END)"
                     " FROM nodes WHERE graph=? AND class='concepts' AND status='accepted' AND to_seq IS NULL AND " mine) gid)
           first-row "(SELECT json_extract(f.data, '$.\"changed-at\"') FROM nodes f WHERE f.graph=r.graph AND f.id=r.id AND f.class='concepts' ORDER BY f.from_seq LIMIT 1)"]
       {:accepted (or accepted 0) :reviewed (or reviewed 0) :oldest (at oldest)
        ;; each mark once: it is carried on by the rows after it (one version per change)
        :reviews (filterv (comp at second)
                  (proj/rows db (str "SELECT DISTINCT r.id, json_extract(r.data, '$.reviewed.at') AS at, json_extract(r.data, '$.reviewed.by'), " first-row
                                         " FROM nodes r WHERE r.graph=? AND r.class='concepts' AND r.reviewed IS NOT NULL AND r.reviewed NOT IN ('include','record') AND " mine-r
                                         " AND at >= ? ORDER BY at, r.id") gid from))
        ;; a review taken off by a change of what the node says (fold/reopened): the row
        ;; after a reviewed one, unreviewed, its words or properties changed
        :reopened (times (str "SELECT json_extract(n.data, '$.\"changed-at\"') AS at FROM nodes p JOIN nodes n ON n.graph=p.graph AND n.id=p.id AND n.from_seq=p.to_seq"
                            " WHERE p.graph=? AND p.class='concepts' AND n.class='concepts' AND p.reviewed IS NOT NULL AND p.reviewed NOT IN ('include','record') AND " mine-p
                            " AND n.reviewed IS NULL AND (n.title IS NOT p.title OR n.text_hash IS NOT p.text_hash"
                            " OR json_extract(n.data, '$.properties') IS NOT json_extract(p.data, '$.properties')) AND at >= ? ORDER BY at") gid from)
        ;; a node's first accepted row: when it was added
        :added (times (str "SELECT json_extract(n.data, '$.\"changed-at\"') AS at FROM nodes n WHERE n.graph=? AND n.class='concepts'"
                         " AND (n.reviewed IS NOT 'include') AND n.from_seq = (SELECT min(m.from_seq) FROM nodes m WHERE m.graph=n.graph AND m.id=n.id AND m.class='concepts')"
                         " AND at >= ? ORDER BY at") gid from)
        :orphans (cnt (str "SELECT count(*) FROM nodes n WHERE n.graph=? AND n.class='concepts' AND n.status='accepted' AND n.to_seq IS NULL AND " mine-n
                           " AND NOT EXISTS (SELECT 1 FROM edges e WHERE e.graph=n.graph AND e.\"from\"=n.id AND e.to_seq IS NULL)"
                           " AND NOT EXISTS (SELECT 1 FROM edges e WHERE e.graph=n.graph AND e.\"to\"=n.id AND e.to_seq IS NULL)") gid)
        :stale (cnt "SELECT count(*) FROM nodes WHERE graph=? AND class='objects' AND to_seq IS NULL AND json_extract(data, '$.\"stale?\"') = 1" gid)
        ;; every node or link version written in the period, by its writer (:ev/actor)
        :actors (vec (sort (concat (proj/rows db (str "SELECT json_extract(data, '$.\"changed-by\"') AS who, count(*) FROM nodes WHERE graph=? AND " at-of " >= ? GROUP BY who ORDER BY who") gid from)
                                   (proj/rows db (str "SELECT json_extract(data, '$.\"changed-by\"') AS who, count(*) FROM edges WHERE graph=? AND " at-of " >= ? GROUP BY who ORDER BY who") gid from))))
        :sample (col (str "SELECT data FROM nodes WHERE graph=? AND class='concepts' AND status='accepted' AND to_seq IS NULL AND " own " ORDER BY id LIMIT " checked-cap) gid)
        :cqs? (pos? (cnt "SELECT count(*) FROM nodes WHERE graph=? AND class='cqs' AND to_seq IS NULL" gid))})))))

(defn- questions-of
  "Graph `gid`'s competency questions (loretile.server.questions, counted in
   SQL, kept per head): how many, how many answered (no gap), the open gaps."
  [gid]
  (let [gs (for [{{:keys [count asked answered]} :check} (:cqs (questions/report gid))]
             (or count (max 0 (- (or asked 0) (or answered 0)))))]
    {:cqs (clojure.core/count gs) :answered (clojure.core/count (filter zero? gs)) :gaps (reduce + 0 gs)}))

(defn- typed-figures
  "Graph `gid` checked against its ontology: of `sample` (current rows' JSON),
   the typed nodes and those `typing/node-problem` refuses; built whole (up to
   `kg-cap`), the nodes short of a link rule's min (`fold/link-gaps`) and, for
   an ontology graph, the model check's problems (`typing/problems`)."
  [gid sample accepted]
  (let [h (graphs/heads gid)
        p (fold/profile h)
        onto? (:ontology-graph? h)
        typed (when-not onto? (keep #(let [n (gs/decode (json/read-str %))] (when (typing/checked? p (:kind n)) n)) sample))
        kg (when (<= accepted kg-cap) (:kg (graphs/kg-of gid)))]
    (cond-> {:typed (count typed) :bad (count (filter #(typing/node-problem p % false) typed))
             :whole? (some? kg) :onto? (boolean onto?)}
      (and kg (not onto?)) (assoc :link-gaps (count (fold/link-gaps kg)))
      (and kg onto?) (assoc :model (count (typing/problems (fold/defined kg)))))))

;; --- the page --------------------------------------------------------------------------------

(defn- top [rows k] (vec (take listed (sort-by (juxt #(- (k %)) :title :id) (filter #(pos? (or (k %) 0)) rows)))))

(defn- tokens
  "AI tokens: the period's per bucket, today's against [:llm :daily-tokens],
   today's per provider (llm_spend rows; server-wide — a call names no graph)."
  [bs now]
  (let [today (str (LocalDate/ofInstant now ZoneOffset/UTC))
        rows (llm-cap/spend-rows @graphs/db (:label (first bs)) today)
        days (for [[d n] rows :when (not (re-find #"/" d))] [d n])
        ms #(.toEpochMilli (.toInstant (.atStartOfDay (LocalDate/parse %) ZoneOffset/UTC)))]
    {:value (reduce + 0 (map second days))
     :series (series bs (map (comp ms first) days) (map second days))
     :today (or (some (fn [[d n]] (when (= d today) n)) days) 0)
     :cap (config/get-in-config [:llm :daily-tokens])
     :providers (vec (for [[d n] rows :when (.startsWith ^String d (str today "/"))] {:name (subs d (inc (count today))) :value n}))
     :server-wide true}))

(defn- conversations-of
  "Conversations of `gids`: open now and the oldest, opened and resolved in
   the period, the median time to resolve those resolved in it; the
   assistant's change cards in them (decided in the period, or proposed in it
   and left); the held items a reading started (`key` held:…) and how long a
   decision took."
  [bs gids now-ms]
  (let [from (:from (first bs))
        in (json/write-str (vec gids))
        rows (when (seq gids)
               (cs/rows (str "SELECT graph, status, json_extract(opened, '$.at'), json_extract(resolved, '$.at'), key FROM conversations"
                             " WHERE graph IN (SELECT value FROM json_each(?)) ORDER BY id") in))
        cards (when (seq gids)
                (cs/rows (str "SELECT json_extract(m.value, '$.at'), json_extract(k.value, '$.status'), json_extract(k.value, '$.at')"
                              " FROM conversations c, json_each(c.messages) m, json_each(m.value, '$.cards') k"
                              " WHERE c.graph IN (SELECT value FROM json_each(?)) AND json_extract(m.value, '$.author') = 'assistant'"
                              " ORDER BY c.id, m.key, k.key") in))
        open (filter #(= "open" (second %)) rows)
        opened (keep #(nth % 2) rows)
        done (filter #(and (= "resolved" (second %)) (number? (nth % 3)) (>= (nth % 3) from)) rows)
        held (filter #(and (string? (nth % 4)) (.startsWith ^String (nth % 4) "held:") (number? (nth % 2)) (>= (nth % 2) from)) rows)
        decided (fn [st] (count (filter (fn [[_ s at]] (and (= st s) (number? at) (>= at from))) cards)))
        oldest (some->> (seq (keep #(nth % 2) open)) (reduce min))]
    {:conversations {:value (count open)
                     :series (series bs opened)
                     :opened (count (filter #(>= % from) opened))
                     :resolved (count done)
                     :median-ms (median (keep (fn [[_ _ o r]] (when (number? o) (- r o))) done))
                     :oldest-ms (when oldest (- now-ms oldest))}
     :acceptance (let [a (decided "accepted") r (decided "discarded")
                       left (count (filter (fn [[mat s]] (and (nil? s) (number? mat) (>= mat from))) cards))]
                   {:value (when (pos? (+ a r)) (quot (* 100 a) (+ a r))) :accepted a :refused r :left left
                    :series (series bs (keep (fn [[_ s at]] (when (= "accepted" s) at)) cards))})
     :held {:value (count held) :series (series bs (map #(nth % 2) held))
            :open (count (filter #(= "open" (second %)) held))
            :median-ms (median (keep (fn [[_ s o r]] (when (and (= "resolved" s) (number? r)) (- r o))) held))}}))

(defn- who-of
  "Writers of the period's node and link versions ([[actor n]]): people
   (`fold/person?`) and every other writer (an API client, MCP, a changeset's
   applier, the server) by name; reviewers are people too."
  [actors reviewers]
  (let [by (reduce (fn [m [a n]] (update m (str a) (fnil + 0) n)) {} actors)
        people (into (set (filter fold/person? (keys by))) (filter fold/person? reviewers))]
    {:contributors {:value (count people) :authors (count (filter fold/person? (keys by))) :reviewers (count (set (filter fold/person? reviewers)))}
     :mix {:value (reduce + 0 (vals by))
           :people (reduce + 0 (for [[a n] by :when (fold/person? a)] n))
           :others (vec (take listed (sort-by (juxt #(- (:value %)) :name) (for [[a n] by :when (not (fold/person? a))] {:name a :value n}))))}}))

(defn figures
  "The KPIs of graphs `gids` (rows of the list) over the last `days` days."
  [days gids all? now]
  (let [now-ms (.toEpochMilli ^Instant now)
        bs (buckets days now)
        from (:from (first bs))
        started (System/currentTimeMillis)
        read-one (fn [g] (let [f (graph-figures (:id g) from)]
                           (merge (select-keys g [:id :title]) (dissoc f :sample)
                                  (typed-figures (:id g) (:sample f) (:accepted f))
                                  (if (:cqs? f) (questions-of (:id g)) {:cqs 0 :answered 0 :gaps 0})
                                  {:changesets (count (graphs/pending-changesets (:id g)))})))
        read (loop [[g & more] (take graph-cap gids) acc []]
               (cond (nil? g) acc
                     (> (- (System/currentTimeMillis) started) budget-ms) (with-meta acc {:partial true})
                     ;; over every graph, one that cannot be read is left out; asked alone, it says so
                     :else (recur more (if-let [r (if all? (graphs/if-readable #(read-one g)) (read-one g))] (conj acc r) acc))))
        per (fn [k] (mapv #(select-keys % [:id :title k]) read))
        sum (fn [k] (reduce + 0 (keep k read)))
        added (mapv #(assoc (select-keys % [:id :title]) :added (count (:added %))) read)
        cov (mapv (fn [{:keys [accepted reviewed oldest] :as g}]
                    (cond-> (assoc (select-keys g [:id :title :accepted :reviewed]) :unreviewed (- accepted reviewed))
                      oldest (assoc :oldest-ms (- now-ms oldest))))
                  read)
        reviews (mapcat :reviews read)
        acc (sum :accepted) rev (sum :reviewed)
        typed (sum :typed) bad (sum :bad)
        cqs (sum :cqs) answered (sum :answered)
        convs (conversations-of bs (map :id read) now-ms)]
    (cond-> {:days days :buckets (mapv :label bs)
             :kpis (cond-> {:tokens (tokens bs now)
                            :coverage {:value (when (pos? acc) (quot (* 100 rev) acc)) :accepted acc :reviewed rev
                                       :unreviewed (- acc rev)
                                       :oldest-ms (some->> (seq (keep :oldest-ms cov)) (reduce max))
                                       :graphs (top cov :unreviewed)}
                            :reviews {:value (count reviews) :series (series bs (map second reviews))}
                            :review-lag {:value (median (keep (fn [[_ t _ added]] (when (at added) (- t added))) reviews))}
                            :reopened {:value (reduce + 0 (map (comp count :reopened) read)) :series (series bs (mapcat :reopened read))}
                            :new-nodes {:value (reduce + 0 (map :added added))
                                        :series (series bs (mapcat :added read))
                                        :graphs (top added :added)}
                            :stale {:value (sum :stale) :graphs (top (per :stale) :stale)}
                            :orphans {:value (sum :orphans) :of acc :graphs (top (per :orphans) :orphans)}
                            :conformance {:value (when (pos? typed) (quot (* 100 (- typed bad)) typed)) :bad bad :checked typed
                                          :capped (boolean (some #(> (:accepted %) checked-cap) read))
                                          :graphs (top (per :bad) :bad)}
                            :link-gaps {:value (sum :link-gaps) :graphs (top (per :link-gaps) :link-gaps)
                                        :skipped (count (remove #(or (:whole? %) (:onto? %)) read))}
                            :model {:value (sum :model) :ontologies (count (filter :model read)) :graphs (top (per :model) :model)}
                            :gaps {:value (sum :gaps) :graphs (top (per :gaps) :gaps)}
                            :answered {:value (when (pos? cqs) (quot (* 100 answered) cqs)) :answered answered :cqs cqs}
                            :changesets {:value (sum :changesets) :graphs (top (per :changesets) :changesets)}}
                     true (merge convs (who-of (mapcat :actors read) (keep #(nth % 2) reviews)))
                     ;; new graphs: only across graphs (one graph selected is no list of them)
                     all? (assoc :new-graphs (let [new (sort-by (juxt :created :id) (filter #(some-> (at (:created %)) (>= from)) gids))]
                                               {:value (count new) :series (series bs (map :created new))
                                                :graphs (vec (take listed (reverse (map #(select-keys % [:id :title]) new))))})))}
      (:partial (meta read)) (assoc :partial true)
      (> (count gids) graph-cap) (assoc :truncated graph-cap))))

(defn api
  "POST /api/kpi {:days 7|30|90 :graph urn?} → [status body]: `visible?` a
   graph id → may the person read it. The answer names the graphs they may
   pick (`:graphs`, by title) and the KPIs of all of them or of `graph`."
  [{:keys [days graph]} visible?]
  (let [days (or days 30)
        stored (graphs/list-graphs)
        mine (->> stored
                  (filter #(and (not (:archived %)) (not (schema/shipped? (:id %))) (visible? (:id %))))
                  (sort-by (juxt :title :id)) vec)]
    (cond
      (not (periods days)) [400 {:error "days: 7, 30 or 90"}]
      (and (some? graph) (not (string? graph))) [400 {:error "graph: a graph id"}]
      (and graph (or (graphs/deleted? graph) (not (graphs/exists? graph)) (not (visible? graph)))) [404 {:error (str "no graph " graph)}]
      :else (let [gs (if graph [(or (some #(when (= graph (:id %)) %) stored) {:id graph})] mine)]
              [200 (cond-> (assoc (figures days gs (nil? graph) (@llm-cap/clock))
                                  :graphs (mapv #(select-keys % [:id :title]) mine))
                     graph (assoc :graph graph))]))))
