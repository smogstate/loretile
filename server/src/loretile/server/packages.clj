(ns loretile.server.packages
  "ADD-ONS CARRY THEIR OWN GRAPHS (wiki/Flow.md § 14): the core ships only
   general content (demos.clj); an add-on's packs, demo graphs, definitions
   and courses come from the add-on. It serves them at `GET <url>/packages?locale=<loc>`
   (Bearer its token) →

     {\"packages\": [{\"id\": \"urn:loretile:pack:flow\", \"version\": \"1.5.0\",
                     \"sha256\": \"<hex SHA-256 of the log's UTF-8 text>\",
                     \"log\": \"<the log, one event a line>\"   ; or
                     \"url\": \"<absolute, or relative to the add-on's url>\",
                     \"filters\": \"<optional: one filter a line>\",
                     \"tiles\": \"<optional: one tile a line>\",
                     \"requires\": [\"urn:loretile:pack:core:1.1.0\"]}]}

   — the same files the core seeds its demos from (kg/demo/*.edn,
   *.filters.edn, *.tiles.edn), listed dependencies first. Each is VERIFIED
   (its id a shipped one — urn:loretile:demo:* or urn:loretile:pack:* — and
   none the core ships; the hash; every `requires` published, or held) and
   seeded by `demos/seed-log!`: read-only, a changed log replaces, never
   deletes; its kind follows from its content as any graph's does. Asked at
   start and every `retry-ms` until an add-on answers once (one down at start
   is seeded when it first answers); 404 means it carries none. An add-on
   REMOVED: what it seeded stays, as ordinary graphs (one line logged); its
   courses leave the catalog (`listed`), its tiles the Home page."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [loretile.schema :as schema]
            [loretile.server.config :as config]
            [loretile.server.demos :as demos]
            [loretile.server.events :as events]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.server.versions :as versions])
  (:import (java.net URI)
           (java.net.http HttpClient HttpRequest HttpResponse$BodyHandlers)
           (java.time Duration)))

(def timeout-ms 10000)
(def retry-ms "An add-on that has not answered yet is asked again this often." 10000)

(defonce ^:private client
  (delay (-> (HttpClient/newBuilder) (.connectTimeout (Duration/ofMillis timeout-ms)) .build)))
(defonce ^:private answered (atom {}))   ; name → the url it answered from
(defonce ^:private down (atom #{}))      ; logged as not answering, until it does
(defonce owners (atom nil))              ; graph → the add-on that seeded it (from demo_logs)
(defonce ^:private reported (atom false)) ; the graphs of removed add-ons logged once
;; ponytail: a package's tiles held in memory — none until its add-on answers after a restart
(defonce tiles (atom {}))                ; graph → [tile …]

(defn- sha256 [^String s]
  (format "%064x" (BigInteger. 1 (.digest (java.security.MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8")))))

(defn- get-text
  "GET `url` with the add-on's token → [status body]."
  [url token]
  (let [req (cond-> (-> (HttpRequest/newBuilder (URI. url)) (.timeout (Duration/ofMillis timeout-ms)) .GET)
              (seq token) (.header "Authorization" (str "Bearer " token)))
        r (.send ^HttpClient @client (.build req) (HttpResponse$BodyHandlers/ofString))]
    [(.statusCode r) (.body r)]))

(defn- owner-of [fp] (second (re-find #"^addon:([^:]+):" (str fp))))

(defn- scan-owners! []
  (let [st (graphs/event-store)]
    (reset! owners (into {} (for [gid (events/graph-ids st) :when (schema/shipped? gid)
                                  :let [n (owner-of (events/demo-log st gid))] :when n]
                              [gid n])))))

(defn- configured [] (into {} (for [[n a] (config/get-in-config [:addons])] [(name n) a])))

(defn listed
  "The graph list as `/api/graphs` answers it: a graph an add-on seeded keeps
   its courses only while that add-on is configured (an add-on's UI exists
   only where it is installed); the graph itself stays."
  [gs]
  (let [os (or @owners (scan-owners!)) on (configured)]
    (mapv #(if-let [n (os (:id %))] (if (on n) % (dissoc % :courses)) %) gs)))

(defn shipped-tiles
  "{ontology [tile …]} of the configured add-ons' packages (`home/shipped`)."
  []
  (let [os (or @owners (scan-owners!)) on (configured)]
    (into {} (filter (fn [[gid]] (on (os gid)))) @tiles)))

(defn- lines [text] (vec (for [l (str/split-lines (str text)) :when (str/starts-with? l "{")] (edn/read-string l))))

(defn- refusal
  "Why package `p` (keyword keys) with log `text` is not seeded, or nil."
  [p text]
  (let [id (:id p)]
    (cond
      (not (and (string? id) (schema/shipped? id))) "its id is not urn:loretile:demo:* or urn:loretile:pack:*"
      ((demos/core-ids) id) "the core ships that graph itself"
      (not (string? text)) "no log"
      (not= (str/lower-case (str (:sha256 p))) (sha256 text)) "its sha256 does not match its log"
      :else (some (fn [u] (when-not (if (schema/versioned-urn? u) (versions/version {:urn u}) (graphs/exists? u))
                            (str "it requires " u ", not here")))
                  (filter string? (:requires p))))))

(defn- seed-one!
  [n {:keys [url token]} p loc]
  (let [id (:id p)
        text (or (:log p)
                 (when (string? (:url p))
                   (let [[st b] (get-text (str (.resolve (URI. (str (str/replace url #"/+$" "") "/")) ^String (:url p))) token)]
                     (when (= 200 st) b))))]
    (cond
      ((events/deleted-ids (graphs/event-store)) id) nil
      :else
      (if-let [why (refusal p text)]
        (do (log "add-on" n "package" (pr-str id) "refused:" why) nil)
        (let [w (demos/seed-log! id text false (str "addon:" n ":"))
              slug (last (str/split id #":"))]
          (when (graphs/exists? id)
            (swap! owners assoc id n)
            (when (string? (:filters p)) (demos/seed-filters-of! id slug (:filters p) loc))
            (if (string? (:tiles p))
              (swap! tiles assoc id (mapv #(update % :id (fn [x] (str slug "." x))) (lines (:tiles p))))
              (swap! tiles dissoc id)))
          (when w (log "add-on" n "package" id (str (:version p)) "seeded"))
          w)))))

(defn seed-all!
  "Every configured add-on that has not answered yet: its packages fetched,
   verified and seeded. Then one line naming the graphs of add-ons no longer
   configured, kept as they are. → the ids seeded or replaced."
  []
  (when (graphs/configured?)
    (when (nil? @owners) (scan-owners!))
    (let [on (configured)
          loc (config/get-in-config [:app :demos-locale])
          done (vec (for [[n {:keys [url token] :as a}] (sort-by key on)
                          :when (and (string? url) (not= url (get @answered n)))
                          id (try
                               (let [[st b] (get-text (str (str/replace url #"/+$" "") "/packages?locale=" loc) token)]
                                 (case (int st)
                                   200 (let [ps (let [x (json/read-str b :key-fn keyword)] (if (map? x) (:packages x) x))]
                                         (swap! answered assoc n url)
                                         (when (contains? (first (swap-vals! down disj n)) n) (log "add-on" n "answers for its packages"))
                                         (vec (keep #(when (map? %) (seed-one! n a % loc)) ps)))
                                   404 (do (swap! answered assoc n url) [])
                                   (throw (ex-info (str "HTTP " st) {}))))
                               (catch Exception e
                                 (when-not (contains? (first (swap-vals! down conj n)) n)
                                   (log "add-on" n "did not answer for its packages:" (or (ex-message e) (str (class e))) "— asked again every" (quot retry-ms 1000) "s"))
                                 []))]
                      id))]
      (when-not (first (swap-vals! reported (constantly true)))
        (when-let [kept (seq (sort (for [[gid n] @owners :when (not (on n))] gid)))]
          (log "add-on graphs kept as they are, their add-on no longer configured:" (str/join ", " kept))))
      done)))

(defn start!
  "Ask the add-ons for their packages now and every `retry-ms`, in the background."
  []
  (future
    (loop []
      (try (seed-all!) (catch Throwable e (log "add-on packages:" (ex-message e))))
      (Thread/sleep (long retry-ms))
      (recur))))
