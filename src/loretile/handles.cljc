(ns loretile.handles
  "RESULTS AS HANDLES and FOLDS (wiki/Harness.md § 11, from Vis): a read
   tool's result bigger than `budget` tokens is not put whole into the
   model's context. It is KEPT under a handle (`@r3`) and the model reads a
   PREVIEW — how many rows, the columns (a JSON result's), the first rows —
   and asks for what it needs: `result {handle offset limit fields?}` pages
   it, `result-find {handle query}` filters it. Pure: a STORE
   {:n :results {handle entry}} goes in, the new store comes out; the
   caller keeps it for the sitting or the run (the browser's tool loop —
   loretile.tools — in memory, never in localStorage).

   A result's ROWS: a JSON array of objects, or every such array of an object
   (validate-json's `items` and `gaps`) — each object a row, its keys the
   columns, `list` naming the array it is of when there are several; the rest
   of the object is told in the preview; otherwise its lines."
  (:require [clojure.string :as str]
            [loretile.llm-wire :as wire]
            #?(:clj [clojure.data.json :as json])))

(def budget "Tokens a tool result may take in the context whole; past it, a handle." 2000)
(def preview-tokens "Tokens of a handle's preview." 400)
(def keep-max "Handles a store keeps — the oldest forgotten past it." 20)
(def entry-chars "Characters of one kept result, at most — its rows past it are cut (and said so)." 200000)

(defn tokens "About how many tokens `s` is." [s] (wire/estimate s))

(def empty-store {:n 0 :results {}})

(defn- parse [s]
  (try #?(:cljs (js->clj (js/JSON.parse s)) :clj (json/read-str s))
       (catch #?(:cljs :default :clj Exception) _ nil)))

(defn- write [v] #?(:cljs (js/JSON.stringify (clj->js v)) :clj (json/write-str v :escape-unicode false)))

(defn- maps? [v] (and (sequential? v) (seq v) (every? map? v)))

(defn rows-of
  "A result's text → {:rows [...] :json? :columns :others (an object's other
   parts)}. A row that names problems comes first: it is what a check of many
   was asked for (2026-12-25: only the longest array was kept — forty missing
   links hid the one wrong field, and the «ok: false» with it)."
  [text]
  (let [v (when (re-find #"^\s*[\[{]" text) (parse text))
        lists (when (map? v) (seq (filter (comp maps? val) v)))
        rows (cond (maps? v) v
                   (next lists) (for [[k xs] lists x xs] (assoc x "list" k))
                   lists (val (first lists)))]
    (if rows
      {:rows (vec (sort-by #(if (seq (get % "problems")) 0 1) rows)) :json? true
       :columns (vec (distinct (mapcat keys (concat (take 50 rows) (map (comp first val) lists)))))
       :others (not-empty (apply dissoc v (map key lists)))}
      {:rows (vec (remove str/blank? (str/split-lines text))) :json? false})))

(defn- row-text [{:keys [json?]} row fields]
  (if json? (write (if (seq fields) (select-keys row fields) row)) (str row)))

(defn- fitting
  "Rows of `entry` as text lines, as many as fit `toks` tokens (one at least)."
  [entry rows fields toks]
  (loop [[r & more] rows acc [] n 0]
    (let [line (when r (row-text entry r fields)) k (tokens line)]
      (if (and r (or (empty? acc) (<= (+ n k) toks)))
        (recur more (conj acc line) (+ n k))
        acc))))

(defn- cut [s n] (let [s (str/trim (str s))] (if (> (count s) n) (str (subs s 0 n) "…") s)))

(defn- args-text [args] (if (seq args) (str " " (write args)) ""))

(defn preview
  "What the model reads in place of a kept result."
  [{:keys [handle name args rows columns tokens json? others] :as e}]
  (let [shown (fitting e (take 20 rows) nil preview-tokens)]
    (str "[" handle ": the result of " name (args-text args) " — " (count rows) " rows, ~" tokens
         " tokens: too big for the context, kept under its handle]\n"
         (when others (str "beside its rows: " (cut (write others) 600) "\n"))
         (when json? (str "columns: " (str/join ", " columns) "\n"))
         (when-let [all (:cut e)] (str "(only its first " (count rows) " of " all " rows are kept: narrow the call to see the rest)\n"))
         "first rows:\n" (str/join "\n" shown)
         (when (> (count rows) (count shown))
           (str "\n… " (- (count rows) (count shown)) " more. Page it: result {\"handle\":\"" handle "\",\"offset\":" (count shown)
                ",\"limit\":50" (when json? ",\"fields\":[…]") "}; filter it: result-find {\"handle\":\"" handle "\",\"query\":\"…\"}")))))

(defn- capped
  "An entry's rows within `entry-chars`: {:rows :cut n-of-all} when some were cut."
  [{:keys [rows] :as e}]
  (let [kept (loop [[r & more] rows acc [] n 0]
               (let [k (when r (count (row-text e r nil)))]
                 (if (and r (or (empty? acc) (<= (+ n k) entry-chars))) (recur more (conj acc r) (+ n k)) acc)))]
    (cond-> (assoc e :rows kept) (< (count kept) (count rows)) (assoc :cut (count rows)))))

(defn kept
  "Tool `name`'s result `text` (asked with `args`) on graph `graph` through
   `store`: → [store text-for-the-model] — the text itself when it fits
   `budget`, else the preview of a new handle (its rows within
   `entry-chars`). The entry remembers its graph: another graph's read of
   the handle is refused (`run`)."
  [store graph name args text]
  (let [text (str text) n (tokens text)]
    (if (<= n budget)
      [store text]
      (let [k (inc (:n store)) h (str "@r" k)
            e (capped (merge {:handle h :graph graph :name (str name) :args args :tokens n :k k} (rows-of text)))
            rs (assoc (:results store) h e)
            rs (if (> (count rs) keep-max) (dissoc rs (key (apply min-key (comp :k val) rs))) rs)]
        [{:n k :results rs} (preview e)]))))

(defn- entry-of [store handle]
  (let [h (str handle) h (if (str/starts-with? h "@") h (str "@" h))]
    (get-in store [:results h])))

(defn- gone [handle] (str "no result " handle " here: its handle is gone (a new sitting or a reload) — call the tool again"))

(defn- as-num [v d] (let [n (cond (number? v) v (string? v) (parse v))] (if (number? n) (max 0 (long n)) d)))

(defn page
  "Rows `offset`… of a kept result, at most `limit`, within `budget`;
   `fields` the columns to show (a JSON result's)."
  [store {:keys [handle offset limit fields]}]
  (if-let [{:keys [rows json?] :as e} (entry-of store handle)]
    (let [off (as-num offset 0) lim (min 200 (max 1 (as-num limit 50)))
          fields (when (and json? (sequential? fields)) (vec (map str fields)))
          shown (fitting e (take lim (drop off rows)) fields budget)]
      (str (:handle e) " rows " off "–" (+ off (count shown) -1) " of " (count rows)
           (when (and (seq fields) (not json?)) " (fields apply to JSON results only)") ":\n"
           (str/join "\n" shown)
           (when (< (+ off (count shown)) (count rows)) (str "\n… next: offset " (+ off (count shown))))))
    (gone handle)))

;; explicit separators: a CLJS regex has no \p{L}
(defn- words [s] (filter #(> (count %) 1) (str/split (str/lower-case (str s)) #"[\s,;:!?()\[\]{}\"'«»„“”]+")))

(defn find-rows
  "The rows of a kept result holding every word of `query` (any of them when
   none holds all), within `budget`."
  [store {:keys [handle query limit]}]
  (if-let [{:keys [rows] :as e} (entry-of store handle)]
    (let [ws (words query)
          low (fn [r] (str/lower-case (row-text e r nil)))
          all (filter (fn [r] (let [t (low r)] (every? #(str/includes? t %) ws))) rows)
          hits (if (seq all) all (filter (fn [r] (let [t (low r)] (some #(str/includes? t %) ws))) rows))
          shown (fitting e (take (min 200 (max 1 (as-num limit 50))) hits) nil budget)]
      (if (empty? ws)
        "say what to find (query)"
        (str (:handle e) ": " (count hits) " of " (count rows) " rows match" (when (and (seq hits) (empty? all)) " (some of the words)") ":\n"
             (str/join "\n" shown)
             (when (> (count hits) (count shown)) (str "\n… " (- (count hits) (count shown)) " more: narrow the query")))))
    (gone handle)))

(def tools
  "The two read tools over kept results, as MCP describes a tool."
  [{:name "result" :effect :read
    :description "Page a big tool result kept under its handle (@r1 …, named in its preview): rows from offset, at most limit; for a JSON result, only the fields (columns) asked."
    :inputSchema {:type "object" :additionalProperties false
                  :properties {:handle {:type "string" :description "the handle, e.g. @r1"}
                               :offset {:type "number" :description "first row (default 0)"}
                               :limit {:type "number" :description "rows (default 50)"}
                               :fields {:type "array" :items {:type "string"} :description "columns to show (JSON results)"}}
                  :required ["handle"]}}
   {:name "result-find" :effect :read
    :description "Filter a big tool result kept under its handle: the rows holding the query's words."
    :inputSchema {:type "object" :additionalProperties false
                  :properties {:handle {:type "string"} :query {:type "string"} :limit {:type "number" :description "rows (default 50)"}}
                  :required ["handle" "query"]}}])

(def tool-names (set (map :name tools)))

;; --- FOLDS: a compaction kept as a record, the handles still in use with it ----------

(def fold-keys [:facts :decisions :open :handles])

(defn handles-in
  "The result handles (@r3) messages name ({:text :result}) — kept in a fold."
  [msgs]
  (vec (distinct (mapcat #(re-seq #"@r\d+" (str (:text %) " " (:result %))) msgs))))

(defn fold-of
  "A compaction's reply → the FOLD {:gist :facts :decisions :open :handles}
   (each a vector of short strings), the handles `named` added where the
   model left them out; nil when the reply holds no such JSON (it is then
   kept as prose)."
  [reply named]
  (let [s (str reply) i (str/index-of s "{") j (str/last-index-of s "}")
        v (when (and i j (< i j)) (parse (subs s i (inc j))))
        strs (fn [x] (vec (keep #(when (or (string? %) (number? %)) (cut % 400)) (if (sequential? x) x (when x [x])))))]
    (when (and (map? v) (or (string? (get v "gist")) (some #(sequential? (get v (name %))) fold-keys)))
      (let [f (into {:gist (cut (get v "gist") 600)} (for [k fold-keys] [k (strs (get v (name k)))]))
            told (str/join " " (:handles f))]
        (update f :handles into (remove #(str/includes? told %) named))))))

(defn fold-text
  "A fold as the next turn reads it: its gist, then its JSON."
  [f]
  (str (:gist f) "\n" (write (into {} (for [k fold-keys] [(name k) (get f k)])))))

(defn run
  "Tool `name` (of `tools`) on `store`, asked on graph `graph` → the text
   the model reads. A handle kept on another graph is not read here."
  [store graph name args]
  (let [args (into {} (for [[k v] args] [(keyword k) v]))
        e (entry-of store (:handle args))]
    (cond
      (and e (not= graph (:graph e))) (str "no result " (:handle args) " here: it was kept on another graph — call the tool again on this one")
      :else (case name "result" (page store args) "result-find" (find-rows store args) (str "unknown tool: " name)))))
