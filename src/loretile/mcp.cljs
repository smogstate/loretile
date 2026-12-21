(ns loretile.mcp
  "An MCP server over one graph's log.edn, for coding agents
   (wiki/Profiles.md — the second consumer of a curated graph). Stdio
   transport, newline-delimited JSON-RPC 2.0, the handful of methods the
   protocol needs (initialize, tools/list, tools/call, ping) written by
   hand — no SDK, no new dependency. Every tool is a pure read from
   loretile.graph-tools; nothing here writes, so an agent can be handed a
   graph without being able to change it.

     node out/mcp.js /path/to/log.edn [--sources /folder/of/documents]
     claude mcp add loretile -- node /abs/out/mcp.js /abs/log.edn

   The file is re-read when it changes on disk (mtime), so an author
   exporting a new log.edn is seen by the next call. With --sources, each
   source of the graph is looked up in that folder by its title (then its
   ref) — text files only, never outside the folder — and two more tools
   open the document behind a node (read-source, search-sources): measured
   2026-10-21, the raw document answered what the graph had lost."
  (:require [clojure.string :as str]
            [cljs.reader :as reader]
            [loretile.design :as design]
            [loretile.fold :as fold]
            [loretile.graph-tools :as gt]
            [loretile.schema :as schema]))

(def protocol-version "2025-03-26")

(defonce ^:private fs (js/require "fs"))
(defonce ^:private state (atom {:path nil :mtime nil :kg nil :bad nil :sources nil :texts {}}))
(defonce ^:private node-path (js/require "path"))

(defn- source-file
  "The file in `dir` named by a source's title or ref — a relative path that
   stays inside `dir`, a regular file, text (no NUL in its first KB), under
   20 MB. nil otherwise."
  [dir names]
  (some (fn [n]
          (when (seq n)
            (let [inside? (fn [base p] (let [rel (.relative node-path base p)]
                                         (and (seq rel) (not (str/starts-with? rel "..")) (not (.isAbsolute node-path rel)))))
                  p (.resolve node-path dir n)]
              ;; and its real path too: a symlink in the folder never leads out of it
              (when (and (inside? dir p)
                         (try (inside? (.realpathSync fs dir) (.realpathSync fs p)) (catch :default _ false)))
                (try (let [st (.statSync fs p)]
                       (when (and (.isFile st) (< (.-size st) 20000000))
                         (let [t (.readFileSync fs p "utf8")]
                           (when-not (str/includes? (subs t 0 (min 1024 (count t))) "\u0000") t))))
                     (catch :default _ nil))))))
        names))

(defn- load-texts [kg dir]
  (if-not dir
    {}
    (into {} (keep (fn [[sid s]] (when-let [t (source-file dir [(:title s) (:ref s)])] [sid t]))) (:sources kg))))

(defn- read-log [path] (vec (reader/read-string (str "[" (.readFileSync fs path "utf8") "]"))))

(defn- sibling-model
  "A demo log names its model graph by its demo id (urn:loretile:demo:<slug>)
   and the server fills in the copy: here, the model's log beside the file
   (<slug>.<locale>.edn, the locale of `path`'s name) folded — {:kg :last-id}
   or nil."
  [path oid]
  (let [slug (when (str/starts-with? (str oid) (schema/demo-id "")) (subs oid (count (schema/demo-id ""))))
        loc (second (re-find #"\.([a-z]{2})\.edn$" path))
        f (when (and slug loc) (str (.dirname (js/require "path") path) "/" slug "." loc ".edn"))]
    (when (and f (.existsSync fs f))
      (let [evs (read-log f)] {:kg (fold/kg evs) :last-id (:ev/id (last evs))}))))

(defn- load-log!
  "Fold the file into `state` when it is new or changed. Every event must
   pass the schema and the guard (a log from elsewhere is untrusted, as in
   the app's import); a bad file keeps the previous graph and reports. A
   model named without its copy is filled in from beside it (`sibling-model`)."
  []
  (let [{:keys [path mtime]} @state
        now (try (.-mtimeMs (.statSync fs path)) (catch :default _ nil))]
    (when (and now (not= now mtime))
      (try
        (let [evs (fold/bound (read-log path) #(sibling-model path %))
              bad (first (remove schema/valid? evs))
              ;; and the guard, replayed in order, as the app's import does — what an
              ;; include wrote read as written (only read here: nothing is stored)
              r (when-not bad (binding [fold/*including* true] (fold/replay fold/empty-kg evs)))]
          (cond
            bad (swap! state assoc :mtime now :bad (str "invalid event " (:ev/id bad) ": " (pr-str (schema/explain bad))))
            (:error r) (swap! state assoc :mtime now :bad (str "refused event " (:ev/id (:bad r)) ": " (pr-str (:error r))))
            :else (swap! state assoc :mtime now :bad nil :kg (:kg r)
                         :texts (load-texts (:kg r) (:sources @state)))))
        (catch :default e (swap! state assoc :mtime now :bad (str "unreadable log.edn: " (ex-message e))))))
    (:kg @state)))

(defn- offered
  "The tools this server offers: the source tools only with --sources; never
   the conversations' (they live beside a graph on the server, not in a log)."
  []
  (filter #(and (or (not (:sources? %)) (:sources @state)) (not (:conversations? %))) gt/tools))

(defn- result-text [text & [error?]]
  (cond-> {:content [{:type "text" :text (str text)}]} error? (assoc :isError true)))

(defn- call-tool [{:keys [name arguments]}]
  (if-let [tool (first (filter #(= name (:name %)) (offered)))]
    (let [kg (load-log!)
          {:keys [bad]} @state]
      (cond
        (nil? kg) (result-text (or bad "no graph loaded") true)
        :else (try (cond-> (result-text ((:run tool) kg (or arguments {}) {:texts (:texts @state)}))
                     bad (update-in [:content 0 :text] #(str "(note: the file on disk is " bad "; answering from the last good read)\n" %)))
                   (catch :default e (result-text (str "tool failed: " (ex-message e)) true)))))
    (result-text (str "unknown tool " name) true)))

(defn handle
  "One JSON-RPC request (as a clj map) → response map, or nil for a
   notification."
  [{:keys [id method params]}]
  (let [reply (fn [result] {:jsonrpc "2.0" :id id :result result})
        fail (fn [code msg] {:jsonrpc "2.0" :id id :error {:code code :message msg}})]
    (cond
      (nil? id) nil                                   ; notifications/initialized and friends
      (= method "initialize")
      (reply {:protocolVersion protocol-version
              :capabilities {:tools {}}
              :serverInfo {:name "loretile" :version "0.1"}
              :instructions (str "A curated knowledge graph: relations are typed by the graph's ontology. "
                                 "Start with describe-ontology, then search-nodes / open-node. A node marked STALE was written from a source that has since changed; a link marked «inferred» is the model's conclusion, not a quote — say so when you rely on it. Each node and link says whether a person reviewed it since it last changed («reviewed by …» or «not reviewed»): say so when you lean on unreviewed ones; reviewed: true on list-nodes, search-nodes or list-edges reads only what a person checked."
                                 (when (:sources @state)
                                   " The source documents are here too: when a node lacks a detail, read-source opens the passage it was written from, and search-sources searches the documents themselves.")
                                 "\n\nDESIGNING AN ONTOLOGY (check-model judges an ontology and names the principle a problem breaks):\n"
                                 (design/lines design/ontology :en)
                                 "\n\nFILLING A GRAPH:\n" (design/lines design/data :en))})
      (= method "ping") (reply {})
      (= method "tools/list")
      (reply {:tools (mapv #(select-keys % [:name :description :inputSchema]) (offered))})
      (= method "tools/call")
      (reply (call-tool params))
      :else (fail -32601 (str "method not found: " method)))))

(defn- send! [m]
  (.write js/process.stdout (str (js/JSON.stringify (clj->js m)) "\n")))

(defn- on-line [line]
  (when-not (str/blank? line)
    (let [req (try (js->clj (js/JSON.parse line) :keywordize-keys true) (catch :default _ nil))]
      (if (nil? req)
        (send! {:jsonrpc "2.0" :id nil :error {:code -32700 :message "parse error"}})
        (when-let [res (handle req)] (send! res))))))

(defn main [& args]
  (let [path (first (remove #(str/starts-with? % "--") (remove (set (map second (filter #(= "--sources" (first %)) (partition 2 1 args)))) args)))
        sources (second (first (filter #(= "--sources" (first %)) (partition 2 1 args))))]
    (when sources (swap! state assoc :sources (.resolve node-path sources)))
    (when-not path
      (.write js/process.stderr "usage: node out/mcp.js /path/to/log.edn [--sources /folder/of/documents]\n")
      (js/process.exit 2))
    (swap! state assoc :path path)
    (when (nil? (load-log!))
      (.write js/process.stderr (str "loretile mcp: " (or (:bad @state) (str "cannot read " path)) "\n")))
    (let [buf (atom "")]
      (.setEncoding js/process.stdin "utf8")
      (.on js/process.stdin "data"
           (fn [chunk]
             (swap! buf str chunk)
             (let [parts (str/split @buf #"\n" -1)]
               (reset! buf (last parts))
               (doseq [l (butlast parts)] (on-line l)))))
      (.on js/process.stdin "end" (fn [] (js/process.exit 0))))))
