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
                     \"requires\": [\"urn:loretile:pack:core:1.1.0\"],
                     \"media\": [{\"path\": \"start-1.webp\", \"sha256\": \"<hex of its bytes>\",
                                  \"type\": \"image/webp\", \"bytes\": 48213}]}]}

   — the same files the core seeds its demos from (kg/demo/*.edn,
   *.filters.edn, *.tiles.edn), listed dependencies first. Each is VERIFIED
   (its id a shipped one — urn:loretile:demo:* or urn:loretile:pack:* — and
   none the core ships; the hash; every `requires` published, or held) and
   seeded by `demos/seed-log!`: read-only, a changed log replaces, never
   deletes; its kind follows from its content as any graph's does. Asked at
   start and every `retry-ms` until an add-on answers once (one down at start
   is seeded when it first answers); 404 means it carries none. An add-on
   REMOVED: what it seeded stays, as ordinary graphs (one line logged); its
   courses leave the catalog (`listed`), its tiles the Home page, its media
   files the disk.

   MEDIA: a package's pictures for its courses (png, webp, gif, mp4), each
   fetched at `GET <url>/media/<path>` (Bearer its token), VERIFIED (a plain
   path, the declared type, its extension and its first bytes agreeing, the
   declared size, at most `[:addons-media :file-mb]` each and
   `[:addons-media :package-mb]` a package, the sha256) and kept in
   `addon-media/<add-on>/<path>` beside the graphs file — derived, fetched
   again when missing — served same-origin as static files at
   `/addon-media/<add-on>/<path>` (`media-file`) while the add-on is
   configured: a course's `:media-ref \"addon-media/flow/start-1.webp\"`."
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
  (:import (java.io File)
           (java.net URI)
           (java.nio.file Files StandardCopyOption)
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

(declare configured)

(defn- sha256-bytes [^bytes b]
  (format "%064x" (BigInteger. 1 (.digest (java.security.MessageDigest/getInstance "SHA-256") b))))

;; --- media -------------------------------------------------------------------------

(def media-types {"image/png" "png" "image/webp" "webp" "image/gif" "gif" "video/mp4" "mp4"})
(def ^:private media-path-re #"(?:[A-Za-z0-9_-][A-Za-z0-9._-]*/)*[A-Za-z0-9_-][A-Za-z0-9._-]*\.(?:png|webp|gif|mp4)")
(def ^:private addon-name-re #"[A-Za-z0-9_-]+")

(defn media-root
  "`addon-media/` beside the graphs file, or nil."
  ^File []
  (let [u (str (config/get-in-config [:graphs :url]))]
    (when (str/starts-with? u "sqlite://")
      (File. (.getParentFile (.getAbsoluteFile (File. (subs u (count "sqlite://"))))) "addon-media"))))

(defn- sniffed
  "The media type `b`'s first bytes say, or nil."
  [^bytes b]
  (let [s (String. b 0 (int (min 12 (alength b))) "ISO-8859-1")]
    (cond (str/starts-with? s "\u0089PNG") "image/png"
          (str/starts-with? s "GIF8") "image/gif"
          (and (= 12 (count s)) (str/starts-with? s "RIFF") (= "WEBP" (subs s 8))) "image/webp"
          (and (= 12 (count s)) (= "ftyp" (subs s 4 8))) "video/mp4")))

(defn- mb [k] (* 1024 1024 (long (config/get-in-config [:addons-media k]))))

(defn- media-refusal
  "Why media entry `m` is not taken before it is fetched, or nil."
  [m]
  (let [{:keys [path type bytes]} m]
    (cond
      (not (and (string? path) (re-matches media-path-re path))) "its path is not a plain relative path to a png, webp, gif or mp4"
      (not (media-types type)) "its type is not image/png, image/webp, image/gif or video/mp4"
      (not (str/ends-with? path (str "." (media-types type)))) "its path's extension is not its type's"
      (not (and (integer? bytes) (pos? bytes))) "no size"
      (> bytes (mb :file-mb)) (str "larger than [:addons-media :file-mb] " (config/get-in-config [:addons-media :file-mb]) " MB")
      (not (string? (:sha256 m))) "no sha256")))

(defn- bytes-refusal [m ^bytes b]
  (cond (nil? b) "not fetched"
        (not= (alength b) (:bytes m)) (str "its size is " (alength b) " bytes, not the " (:bytes m) " declared")
        (not= (str/lower-case (:sha256 m)) (sha256-bytes b)) "its sha256 does not match its bytes"
        (not= (:type m) (sniffed b)) (str "its bytes are not " (:type m))))

(defn- get-bytes
  "GET `url` with `token` → its body when 200, at most `cap` + 1 bytes read, else nil."
  [url token cap]
  (let [req (cond-> (-> (HttpRequest/newBuilder (URI. url)) (.timeout (Duration/ofMillis timeout-ms)) .GET)
              (seq token) (.header "Authorization" (str "Bearer " token)))
        r (.send ^HttpClient @client (.build req) (HttpResponse$BodyHandlers/ofInputStream))]
    (with-open [in ^java.io.InputStream (.body r)]
      (when (= 200 (.statusCode r)) (.readNBytes in (int (inc cap)))))))

(defn- delete-tree! [^File f]
  (when (.isDirectory f) (run! delete-tree! (.listFiles f)))
  (.delete f))

(defn- fetch-media!
  "Package `p`'s media from add-on `n` into its folder, each verified; one
   already there with the same bytes is kept. → the paths it holds."
  [n {:keys [url token]} p]
  (let [ms (filter map? (:media p))
        root (media-root)]
    (cond
      (or (empty? ms) (nil? root) (not (re-matches addon-name-re n))) #{}
      (> (reduce + (map #(if (integer? (:bytes %)) (:bytes %) 0) ms)) (mb :package-mb))
      (do (log "add-on" n "package" (pr-str (:id p)) "media refused: larger together than [:addons-media :package-mb]"
               (config/get-in-config [:addons-media :package-mb]) "MB") #{})
      :else
      (set (for [m ms
                 :let [why (media-refusal m)
                       f (when-not why (File. (File. root ^String n) ^String (:path m)))
                       held? (and f (.isFile f) (= (str/lower-case (:sha256 m)) (sha256-bytes (Files/readAllBytes (.toPath f)))))
                       b (when-not (or why held?)
                           (try (get-bytes (str (str/replace url #"/+$" "") "/media/" (:path m)) token (:bytes m))
                                (catch Exception _ nil)))
                       why (or why (when-not held? (bytes-refusal m b)))]
                 :when (if why (do (log "add-on" n "media" (pr-str (:path m)) "refused:" why) false) true)]
             (do (when-not held?
                   (.mkdirs (.getParentFile f))
                   (let [tmp (File. (.getParentFile f) (str "." (.getName f) ".part"))]
                     (Files/write (.toPath tmp) ^bytes b (make-array java.nio.file.OpenOption 0))
                     (Files/move (.toPath tmp) (.toPath f) (into-array [StandardCopyOption/REPLACE_EXISTING StandardCopyOption/ATOMIC_MOVE]))))
                 (:path m)))))))

(defn- prune-media!
  "Add-on `n`'s media folder down to `kept` paths; every folder of an add-on not configured gone."
  [n kept]
  (when-let [root (media-root)]
    (when n
      (let [d (File. root ^String n)]
        (when (.isDirectory d)
          (doseq [^File f (file-seq d) :when (.isFile f)
                  :let [rel (str/replace (str (.relativize (.toPath d) (.toPath f))) File/separator "/")]
                  :when (not (kept rel))]
            (.delete f)))))
    (let [on (set (keys (configured)))]
      (doseq [^File d (.listFiles root) :when (and (.isDirectory d) (not (on (.getName d))))]
        (log "add-on" (.getName d) "no longer configured: its media removed")
        (delete-tree! d)))))

(defn media-file
  "The file served at `/addon-media/<rel>` — an add-on's verified media while
   that add-on is configured — or nil."
  ^File [rel]
  (let [[_ n path] (re-matches #"([^/]+)/(.+)" (str rel))
        root (media-root)]
    (when (and root n (re-matches addon-name-re n) (re-matches media-path-re path) ((configured) n))
      (let [f (File. (File. root ^String n) ^String path)]
        (when (.isFile f) f)))))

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

(def ^:private ^:dynamic *media* nil) ; an atom: the media paths the add-on being asked holds

(defn- seed-one!
  [n {:keys [url token] :as a} p loc]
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
              _ (swap! *media* into (fetch-media! n a p))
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
                                         (binding [*media* (atom #{})]
                                           (let [ids (vec (keep #(when (map? %) (seed-one! n a % loc)) ps))]
                                             (prune-media! n @*media*)
                                             ids)))
                                   404 (do (swap! answered assoc n url) [])
                                   (throw (ex-info (str "HTTP " st) {}))))
                               (catch Exception e
                                 (when-not (contains? (first (swap-vals! down conj n)) n)
                                   (log "add-on" n "did not answer for its packages:" (or (ex-message e) (str (class e))) "— asked again every" (quot retry-ms 1000) "s"))
                                 []))]
                      id))]
      (prune-media! nil nil)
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
