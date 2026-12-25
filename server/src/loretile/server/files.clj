(ns loretile.server.files
  "THE FILE STORE for originals (wiki/Harness.md § 5.1 «Originals in the
   file store», harness H2): every file a person brings — a document, an
   image, audio, video — kept AS RECEIVED in an object store, never in
   SQLite. One setting, [:files :url]: `file:///path` (unset: `files/`
   beside the graphs file) or `s3://bucket/prefix` (SigV4 signed here,
   loretile.server.aws — no SDK; SSE-KMS on every object).

   CONTENT-ADDRESSED: a file's key is `sha256/<hex>` — the same bytes are
   stored once and the hash proves sameness. A graph or a session holds only
   a REFERENCE {key sha256 type size}.

   THE ROWS live in the GRAPHS database (not the sessions one): a file
   outlives any session that read it — a data graph will hold its evidence —
   and the graphs file is the one backed up first. `files` (sha256, key,
   type, size, who first brought it, when) and `file_holds` (sha256, holder
   — a graph or session id, or `upload:<who>` for a fresh upload not yet
   taken by anything —, node, at): a file is deleted only when NOTHING holds
   it — like the vault's `vault_refs`. A graph deleted (a session expired)
   or a node's personal data erased (graphs/personal-erase!) lets go of its
   holds (`let-go!`); an upload nobody took is let go a day after its last
   part — `sweep!` runs hourly (main). Today only SESSIONS hold files; a
   data graph holding evidence is a later slice.

   ONE SHA'S BYTES, ROW AND HOLDS change under that sha's own lock
   (`stripe`): a store write (PUT, then the row and the hold in one
   transaction), a hold (only of a file that has its row) and the delete of
   one file (bytes first — a store that refuses keeps the row, so the next
   sweep retries — then the row) never cross; nothing else waits. No HEAD
   before a PUT: the key is the content's hash, so a PUT is idempotent (and
   nobody learns whether some bytes were here already).

   UPLOADS IN PARTS (`api`, POST /api/files): start → an upload id and the
   part size; part {index data(base64)} — each ≤ [:server :max-request-mb],
   staged in `file-uploads/` beside the graphs file, a part re-sent replaces
   itself (resumable); finish {sha256} checks the whole hash and size, then
   stores it; abort cleans up. A file at most [:files :max-mb]; one person
   at most `open-max` uploads open.

   ponytail: parts are staged on the server's disk and the whole file sent to
   S3 in one PUT (≤ 5 GB) — S3's multipart upload when files outgrow that or
   the disk; a part travels base64 in EDN (a third larger) — a raw body when
   that matters. Range requests (media playback) are H3b's."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [loretile.server.aws :as aws]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.log :refer [log]]
            [loretile.server.projection :as proj])
  (:import (java.io File FileInputStream FileOutputStream InputStream)
           (java.net URI)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers)
           (java.nio ByteBuffer)
           (java.nio.charset CodingErrorAction StandardCharsets)
           (java.nio.file Files StandardCopyOption)
           (java.security MessageDigest)
           (java.time Duration)
           (java.util Base64)))

(defprotocol Store
  (put-object! [s key file sha type] "The bytes of File `file` (SHA-256 `sha`, media `type`) stored under `key`.")
  (open [s key] "An InputStream of `key`'s bytes, or nil when there are none.")
  (delete! [s key] "`key`'s bytes gone (absent already: fine); throws when the store refused.")
  (exists? [s key] "Are `key`'s bytes stored?"))

;; --- file:// -----------------------------------------------------------------------------

(defrecord FolderStore [^File root]
  Store
  (put-object! [_ key file _ _]
    (let [f (File. root ^String key) tmp (File. (str f ".tmp-" (random-uuid)))]
      (.mkdirs (.getParentFile f))
      (io/copy file tmp)
      (Files/move (.toPath tmp) (.toPath f) (into-array [StandardCopyOption/ATOMIC_MOVE StandardCopyOption/REPLACE_EXISTING]))))
  (open [_ key] (let [f (File. root ^String key)] (when (.isFile f) (FileInputStream. f))))
  (delete! [_ key] (Files/deleteIfExists (.toPath (File. root ^String key))))
  (exists? [_ key] (.isFile (File. root ^String key))))

;; --- s3:// -------------------------------------------------------------------------------
;; The server's own requests are signed in the Authorization header; what the
;; BROWSER sends straight to the bucket (an upload, a download) is PRESIGNED
;; (aws/presign) for 15 minutes, its checksum and SSE headers signed with it.

(def ^:private http (delay (-> (HttpClient/newBuilder) (.connectTimeout (Duration/ofSeconds 10)) .build)))
(def ^:private empty-sha (aws/sha256-hex ""))
(def presign-s "How long a presigned request holds (renewed by asking again)." 900)

(defn- no-default-port "An endpoint without its scheme's default port (Host is signed without it)." [e]
  (-> (str/replace (str e) #"/+$" "") (str/replace #"^(https://[^/:]+):443$" "$1") (str/replace #"^(http://[^/:]+):80$" "$1")))

(defn- location
  "Where `key` of store `s` is: {:url :host :path} — path-style under an
   endpoint, else virtual-hosted; each path segment encoded as S3 signs it."
  [{:keys [bucket prefix region endpoint]} key]
  (let [path (str "/" (when endpoint (str (aws/uri-encode bucket) "/"))
                  ;; no key: the bucket itself (a listing)
                  (when key (str/join "/" (map aws/uri-encode (str/split (str prefix key) #"/")))))
        base (if endpoint (no-default-port endpoint) (str "https://" bucket ".s3." region ".amazonaws.com"))
        uri (URI. (str base path))]
    {:url (str base path) :host (.getAuthority uri) :path (.getRawPath uri)}))

(defn- creds []
  (or (aws/credentials) (throw (ex-info "s3: no AWS credentials (AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY, or a task or instance role)" {}))))

(defn- sse [{:keys [kms]}]
  (cond-> {"x-amz-server-side-encryption" "aws:kms"} kms (assoc "x-amz-server-side-encryption-aws-kms-key-id" kms)))

(defn- s3-req
  "One request the server signs (Authorization): `method` on `key`, `query`
   {name value}, `headers`, `body` (bytes, or a File with its SHA-256 `sha`)
   → the HttpResponse (body a stream)."
  [{:keys [region] :as s} method key & [{:keys [query headers body sha]}]]
  (let [c (creds)
        {:keys [url host path]} (location s key)
        qs (when (seq query) (aws/canonical-query query))
        ph (or sha (if (bytes? body) (aws/hex (.digest (MessageDigest/getInstance "SHA-256") ^bytes body)) empty-sha))
        date (aws/amz-date)
        hs (cond-> (merge headers {"host" host "x-amz-date" date "x-amz-content-sha256" ph})
             (:token c) (assoc "x-amz-security-token" (:token c)))
        auth (aws/authorization {:method method :path path :query (or qs "") :headers hs :payload-hash ph
                                 :region region :service "s3" :amz-date date :access-key (:access-key c) :secret-key (:secret-key c)})
        b (reduce (fn [^java.net.http.HttpRequest$Builder b [k v]] (if (= "host" k) b (.header b k v)))
                  (-> (HttpRequest/newBuilder (URI. (str url (when qs (str "?" qs))))) (.timeout (Duration/ofMinutes 30)) (.header "authorization" auth)
                      (.method method (cond (bytes? body) (HttpRequest$BodyPublishers/ofByteArray body)
                                            body (HttpRequest$BodyPublishers/ofFile (.toPath ^File body))
                                            :else (HttpRequest$BodyPublishers/noBody))))
                  hs)]
    (.send ^HttpClient @http (.build b) (HttpResponse$BodyHandlers/ofInputStream))))

(defn- answer "A response's status and body text." [^java.net.http.HttpResponse r]
  [(.statusCode r) (with-open [^InputStream in (.body r)] (String. (.readAllBytes in) StandardCharsets/UTF_8))])

(defn- ok! "Throws unless S3 answered `st` in `oks` with no <Error> (CompleteMultipartUpload and CopyObject can answer 200 with one)." [what [st body] oks]
  (when (or (not (oks st)) (str/includes? (str body) "<Error>"))
    (throw (ex-info (str "s3: " what " answered HTTP " st (some->> (re-find #"<Code>([^<]+)</Code>" (str body)) second (str " "))) {:status st})))
  body)

(defn- xml-of [tag body] (some-> (re-find (re-pattern (str "<" tag ">([^<]*)</" tag ">")) (str body)) second))

(defrecord S3Store [bucket prefix region endpoint kms]
  Store
  (put-object! [s key file sha type]
    (ok! "PUT" (answer (s3-req s "PUT" key {:body file :sha sha :headers (assoc (sse s) "content-type" type)})) #{200}))
  (open [s key]
    (let [r (s3-req s "GET" key)]
      (case (.statusCode r)
        200 (.body r)
        404 (do (.close ^InputStream (.body r)) nil)
        (do (.close ^InputStream (.body r)) (throw (ex-info (str "s3: GET answered HTTP " (.statusCode r)) {}))))))
  (delete! [s key] (ok! "DELETE" (answer (s3-req s "DELETE" key)) #{200 204 404}))
  (exists? [s key]
    (let [[st] (answer (s3-req s "HEAD" key))]
      (case st 200 true 404 false (throw (ex-info (str "s3: HEAD answered HTTP " st) {}))))))

(defn presigned
  "A request the browser sends to the bucket itself: `method` on `key` with
   `query` and `headers` (signed: the browser must send them as they are),
   valid `presign-s` → {:url :headers}."
  [s method key query headers]
  (let [{:keys [url host path]} (location s key)]
    {:url (aws/presign {:method method :url url :host host :path path :query query :headers headers
                        :region (:region s) :service "s3" :expires presign-s :creds (creds)})
     :headers headers}))

(defn- b64-of-hex "A hex SHA-256 as S3's x-amz-checksum-sha256 writes it (base64)." [hex]
  (.encodeToString (Base64/getEncoder) (byte-array (map #(unchecked-byte (Integer/parseInt (apply str %) 16)) (partition 2 hex)))))

(defn- create-multipart! "CreateMultipartUpload of `key`, SHA-256 checksums and SSE-KMS → its UploadId." [s key]
  (xml-of "UploadId" (ok! "CreateMultipartUpload"
                          (answer (s3-req s "POST" key {:query {"uploads" ""}
                                                        :headers (assoc (sse s) "content-type" "application/octet-stream" "x-amz-checksum-algorithm" "SHA256")}))
                          #{200})))

(defn- complete-multipart!
  "CompleteMultipartUpload of `key`: `parts` [{:n :etag :checksum}] in order."
  [s key uid parts]
  (ok! "CompleteMultipartUpload"
       (answer (s3-req s "POST" key {:query {"uploadId" uid}
                                     :body (.getBytes (str "<CompleteMultipartUpload>"
                                                           (apply str (for [{:keys [n etag checksum]} parts]
                                                                        (str "<Part><PartNumber>" n "</PartNumber><ETag>" (str/escape (str etag) {\< "&lt;" \& "&amp;" \" "&quot;"})
                                                                             "</ETag><ChecksumSHA256>" checksum "</ChecksumSHA256></Part>")))
                                                           "</CompleteMultipartUpload>") StandardCharsets/UTF_8)}))
       #{200}))

(defn- abort-multipart! [s key uid] (ok! "AbortMultipartUpload" (answer (s3-req s "DELETE" key {:query {"uploadId" uid}})) #{200 204 404}))

(defn- head-object
  "HEAD of `key` with its checksum → {:status :size :checksum} (checksum:
   base64 SHA-256 of the whole object — or, after a multipart upload, of its
   parts' checksums with a -N suffix)."
  [s key]
  (let [r (s3-req s "HEAD" key {:headers {"x-amz-checksum-mode" "ENABLED"}})
        h (.headers ^java.net.http.HttpResponse r)]
    (.close ^InputStream (.body r))
    {:status (.statusCode r)
     :size (some-> (.firstValue h "content-length") (.orElse nil) parse-long)
     :checksum (some-> (.firstValue h "x-amz-checksum-sha256") (.orElse nil))}))

(defn- copy-object!
  "CopyObject `from` → `to` inside the bucket, the copy's FULL-OBJECT SHA-256
   computed by S3 (a single-part object: ≤ 5 GB) and SSE-KMS."
  [s from to]
  (ok! "CopyObject"
       (answer (s3-req s "PUT" to {:headers (merge (sse s) {"x-amz-copy-source" (str "/" (aws/uri-encode (:bucket s)) "/" (str/join "/" (map aws/uri-encode (str/split (str (:prefix s) from) #"/"))))
                                                            "x-amz-checksum-algorithm" "SHA256" "x-amz-metadata-directive" "REPLACE"
                                                            "content-type" "application/octet-stream"})}))
       #{200}))

(defn- head-bytes "The first 512 bytes of `key` (a Range GET: its type sniffed)." ^bytes [s key]
  (let [r (s3-req s "GET" key {:headers {"range" "bytes=0-511"}})]
    (with-open [^InputStream in (.body r)]
      (when-not (#{200 206} (.statusCode r)) (throw (ex-info (str "s3: GET answered HTTP " (.statusCode r)) {})))
      (.readNBytes in 512))))

(defn- stale-multiparts
  "Multipart uploads under `incoming/` begun before `before` (ms) → [[key uid]]."
  [s before]
  (let [[_ body] (answer (s3-req s "GET" nil {:query {"uploads" "" "prefix" (str (:prefix s) "incoming/")}}))]
    (for [[_ u] (re-seq #"<Upload>(.*?)</Upload>" (str/replace (str body) "\n" ""))
          :let [k (xml-of "Key" u) id (xml-of "UploadId" u) at (some-> (xml-of "Initiated" u) java.time.Instant/parse .toEpochMilli)]
          :when (and k id at (< at before))]
      [(subs k (count (:prefix s))) id])))

;; --- which store ---------------------------------------------------------------------------

(defn- beside-graphs ^File [name]
  (File. (.getParentFile (.getAbsoluteFile (File. (subs (str (config/get-in-config [:graphs :url])) (count "sqlite://"))))) ^String name))

(defn store-of
  "The store [:files :url] `u` names: file:///path, s3://bucket/prefix, unset files/ beside the graphs file."
  [u]
  (cond
    (str/blank? u) (->FolderStore (beside-graphs "files"))
    (str/starts-with? u "file://") (->FolderStore (File. (subs u (count "file://"))))
    (str/starts-with? u "s3://")
    (let [[bucket prefix] (str/split (subs u (count "s3://")) #"/" 2)
          prefix (str/replace (str prefix) #"^/+|/+$" "")]
      (->S3Store bucket (if (str/blank? prefix) "" (str prefix "/"))
                 (or (config/get-in-config [:files :region]) (aws/env "AWS_REGION") (aws/env "AWS_DEFAULT_REGION") "us-east-1")
                 (config/get-in-config [:files :endpoint]) (config/get-in-config [:files :kms-key])))
    :else (throw (ex-info (str "[:files :url] is file:///path or s3://bucket/prefix, got " u) {}))))

(defonce ^:private stores (atom {}))
(defn store "The configured store (one per setting)." []
  (let [k [(config/get-in-config [:files :url]) (config/get-in-config [:files :region]) (config/get-in-config [:files :endpoint]) (config/get-in-config [:files :kms-key])]]
    (or (get @stores k) (get (swap! stores assoc k (store-of (first k))) k))))

;; --- what a file is ------------------------------------------------------------------------

(def docx "application/vnd.openxmlformats-officedocument.wordprocessingml.document")

(defn sniff
  "The media type `head` (a file's first bytes) says — by magic bytes; a
   zip named .docx is a Word document; text by its UTF-8 (html by its first
   tag, markdown by the `name`'s extension); else application/octet-stream."
  [^bytes head name]
  (let [n (alength head)
        s (String. head 0 (int (min 16 n)) "ISO-8859-1")
        nm (str/lower-case (str name))
        ;; the head may cut its last character in two: decoded up to that character's start
        end (loop [i (dec n)] (if (and (pos? i) (= 0x80 (bit-and 0xC0 (aget head i)))) (recur (dec i)) (max 0 i)))
        text? (fn [] (try (-> (.newDecoder StandardCharsets/UTF_8) (.onMalformedInput CodingErrorAction/REPORT)
                              (.decode (ByteBuffer/wrap head 0 end)))
                          (not (some #(= 0 %) head))
                          (catch Exception _ false)))]
    (cond (str/starts-with? s "%PDF") "application/pdf"
          (str/starts-with? s "PK\u0003\u0004") (if (str/ends-with? nm ".docx") docx "application/zip")
          (str/starts-with? s "\u0089PNG") "image/png"
          (str/starts-with? s "GIF8") "image/gif"
          (str/starts-with? s "ÿØÿ") "image/jpeg"
          (and (>= n 12) (str/starts-with? s "RIFF") (= "WEBP" (subs s 8 12))) "image/webp"
          (and (>= n 12) (str/starts-with? s "RIFF") (= "WAVE" (subs s 8 12))) "audio/wav"
          (and (>= n 12) (= "ftyp" (subs s 4 8))) "video/mp4"
          (str/starts-with? s "OggS") "audio/ogg"
          (or (str/starts-with? s "ID3") (str/starts-with? s "ÿû")) "audio/mpeg"
          (and (pos? n) (text?))
          (let [t (str/lower-case (str/triml (String. head 0 (int (min 64 n)) StandardCharsets/UTF_8)))]
            (cond (or (str/starts-with? t "<!doctype html") (str/starts-with? t "<html")) "text/html"
                  (re-find #"\.(md|markdown)$" nm) "text/markdown"
                  :else "text/plain"))
          :else "application/octet-stream")))

(defn- head-of ^bytes [^File f]
  (with-open [in (FileInputStream. f)] (.readNBytes in 512)))

(defn- hex [^bytes b] (apply str (map #(format "%02x" %) b)))

;; TWO sets of locks, never one: an upload's and a sha's, always taken in that order
;; (upload → sha) — one set for both deadlocked two finishes whose ids and shas cross-hashed
(def ^:private upload-stripes (vec (repeatedly 64 #(Object.))))
(def ^:private sha-stripes (vec (repeatedly 64 #(Object.))))
(defn- upload-lock "The lock of one upload: its parts, urls, finish, abort and sweep never cross." [id]
  (nth upload-stripes (mod (hash id) 64)))
(defn- sha-lock "The lock of one sha: its store write, holds and delete never cross. Taken inside an upload's, never around one." [sha]
  (nth sha-stripes (mod (hash sha) 64)))

(defn- staged-hashing!
  "Every stream of `ins` copied into a new temp file of `dir`, hashed on the way → [File sha]."
  [ins ^File dir]
  (.mkdirs dir)
  (let [f (File/createTempFile "staged-" ".bin" dir)
        md (MessageDigest/getInstance "SHA-256")
        buf (byte-array 65536)]
    (with-open [out (FileOutputStream. f)]
      (doseq [^InputStream in ins]
        (with-open [in in]
          (loop [] (let [k (.read in buf)] (when (pos? k) (.update md buf 0 k) (.write out buf 0 k) (recur)))))))
    [f (hex (.digest md))]))

;; --- the rows ----------------------------------------------------------------------------

(defonce ^:private made (atom nil))

(defn- db []
  (let [d @graphs/db]
    (when-not (identical? @made (:conn d))
      (doseq [sql ["CREATE TABLE IF NOT EXISTS files (sha256 TEXT PRIMARY KEY, key TEXT, type TEXT, size INTEGER, brought_by TEXT, at INTEGER)"
                   "CREATE TABLE IF NOT EXISTS file_holds (sha256 TEXT, holder TEXT, node TEXT NOT NULL DEFAULT '', at INTEGER,
                     PRIMARY KEY (sha256, holder, node))"
                   "CREATE INDEX IF NOT EXISTS file_holds_holder ON file_holds (holder, node)"
                   ;; at: the upload's LAST part (else its start) — it is aged by that
                   "CREATE TABLE IF NOT EXISTS uploads (id TEXT PRIMARY KEY, brought_by TEXT, size INTEGER, name TEXT, at INTEGER,
                     sha TEXT, s3 TEXT, part_bytes INTEGER, checksums TEXT)"]]   ; s3: the multipart UploadId (direct to S3); checksums: {part base64}
        (proj/exec! d sql))
      (reset! made (:conn d)))
    d))

(defn- q [sql & ps] (apply proj/rows (db) sql ps))
(defn- x! [sql & ps] (apply proj/exec! (db) sql ps))
(defn- now [] (System/currentTimeMillis))
(def ^:private day-ms 86400000)

(defn who-key "Who brought a file, as a row names them: the person, and with sign-in off their browser." [{:keys [id browser]}]
  (str id (when browser (str "|" browser))))

(defn row-of "File `key`'s row {:key :sha256 :type :size :by :at}, or nil." [key]
  (when-let [[sha k t n by at] (first (q "SELECT sha256, key, type, size, brought_by, at FROM files WHERE key=?" (str key)))]
    {:sha256 sha :key k :type t :size n :by by :at at}))

(defn holders-of "The graphs and sessions holding the file of `sha` (no upload holds)." [sha]
  (mapv first (q "SELECT DISTINCT holder FROM file_holds WHERE sha256=? AND holder NOT LIKE 'upload:%'" sha)))

(defn brought? "Did `who` bring the file of `sha` — an upload of theirs nothing has taken yet?" [sha who]
  (boolean (seq (q "SELECT 1 FROM file_holds WHERE sha256=? AND holder=?" sha (str "upload:" (who-key who))))))

(defn hold!
  "Graph or session `holder` (its node `node`) holds the file of `sha` — only
   a file that has its row: checked and held in one statement, under the
   sha's lock; when `who` brought it, their upload's hold is let go (the
   holder keeps it now). → true when held."
  [sha holder node & [who]]
  (locking (sha-lock sha)
    (proj/transact! (db)
                    #(let [n (x! "INSERT OR REPLACE INTO file_holds (sha256, holder, node, at)
                                  SELECT ?,?,?,? WHERE EXISTS (SELECT 1 FROM files WHERE sha256=?)" sha holder (str node) (now) sha)]
                       (when (and who (pos? n)) (x! "DELETE FROM file_holds WHERE sha256=? AND holder=?" sha (str "upload:" (who-key who))))
                       (pos? n)))))

(defn migrate-who!
  "Uploads and upload holds of `from` become `to`'s (one browser's two
   secrets merged — main's cookie move)."
  [from to]
  (let [f (who-key from) t (who-key to)]
    (when (not= f t)
      (proj/transact! (db) #(do (x! "UPDATE OR REPLACE file_holds SET holder=? WHERE holder=?" (str "upload:" t) (str "upload:" f))
                                (x! "UPDATE uploads SET brought_by=? WHERE brought_by=?" t f)
                                nil)))))

(defn- remove-tree! [^File f] (when (.isDirectory f) (run! remove-tree! (.listFiles f))) (.delete f))
(defn- staging ^File [] (beside-graphs "file-uploads"))

(defn- drop-file!
  "The file of `sha` deleted — under its lock, only while nothing holds it:
   its bytes first (a store that refuses throws: the row stays, the next
   sweep tries again), then its row. → true when deleted."
  [sha]
  (locking (sha-lock sha)
    (when-let [key (ffirst (q "SELECT key FROM files f WHERE sha256=? AND NOT EXISTS (SELECT 1 FROM file_holds h WHERE h.sha256=f.sha256)" sha))]
      (delete! (store) key)
      (pos? (x! "DELETE FROM files WHERE sha256=? AND NOT EXISTS (SELECT 1 FROM file_holds h WHERE h.sha256=files.sha256)" sha)))))

(defn- drop-files!
  "Each file of `shas` nothing holds deleted; one the store refused logged
   and kept for the next sweep. → how many deleted."
  [shas]
  (let [n (count (filter (fn [sha] (try (drop-file! sha)
                                        (catch Exception e (log "file" sha "not deleted, the next sweep tries again:" (ex-message e)) false)))
                         (distinct shas)))]
    (when (pos? n) (log n "files nothing holds deleted"))
    n))

(defonce ^:private unlet (atom #{}))   ; [holder node] whose holds a failure kept: the sweep tries again

(declare let-go!)

(defn sweep!
  "Holds of files without a row, upload holds and unfinished uploads a day
   past their last part (a bucket's multipart ones aborted, those it lists
   under incoming/ too), stray staged files — gone; then every file NOTHING
   holds deleted, bytes then row. → how many files. Run hourly by main, on
   its own thread, outside any graph lock."
  []
  (let [cut (- (now) day-ms)]
    ;; a let-go that failed midway (its holds kept): again
    (doseq [[holder node] @unlet]
      (try (let-go! holder node) (catch Exception e (log "files of" holder "not let go yet:" (ex-message e)))))
    ;; holds of a graph deleted for good (a let-go lost with a restart)
    (doseq [[holder] (q "SELECT DISTINCT holder FROM file_holds WHERE holder NOT LIKE 'upload:%'")
            :when (try (graphs/deleted? holder) (catch Exception _ false))]
      (let-go! holder))
    (x! "DELETE FROM file_holds WHERE NOT EXISTS (SELECT 1 FROM files f WHERE f.sha256=file_holds.sha256)")
    (x! "DELETE FROM file_holds WHERE holder LIKE 'upload:%' AND at<?" cut)
    (doseq [[id uid] (q "SELECT id, s3 FROM uploads WHERE at<?" cut)]
      (locking (upload-lock id)
        (when (instance? S3Store (store))
          (try (when uid (abort-multipart! (store) (str "incoming/" id) uid))
               (delete! (store) (str "incoming/" id))   ; a small one's PUT, a completed one a finish never copied
               (catch Exception e (log "upload" id "not cleared from the bucket:" (ex-message e)))))
        (remove-tree! (File. (staging) ^String id))
        (x! "DELETE FROM uploads WHERE id=?" id)))
    ;; the bucket's own: multipart uploads under incoming/ a day old (a row lost, a crash)
    (when (instance? S3Store (store))
      (try (doseq [[k uid] (stale-multiparts (store) cut)] (abort-multipart! (store) k uid))
           (catch Exception e (log "stale multipart uploads not listed:" (ex-message e)))))
    ;; a finish that died midway left its staged file; a folder whose upload has no row
    (doseq [^File f (.listFiles (staging))
            :when (and (< (.lastModified f) cut)
                       (or (re-matches #"staged-.*\.bin" (.getName f))
                           (and (.isDirectory f) (empty? (q "SELECT 1 FROM uploads WHERE id=?" (.getName f))))))]
      (remove-tree! f))
    (drop-files! (map first (q "SELECT sha256 FROM files f WHERE NOT EXISTS (SELECT 1 FROM file_holds h WHERE h.sha256=f.sha256)")))))

(defn let-go!
  "Graph or session `holder` (only its node `node`, when given) holds no file
   any more — a graph deleted, a session expired, a node's personal data
   erased; each of ITS files nothing else holds is deleted. Called outside
   any graph lock. A failure (the database, the store) is noted and the
   hourly sweep lets go again. → how many files."
  [holder & [node]]
  (swap! unlet conj [holder node])
  (let [shas (mapv first (if node
                           (q "SELECT DISTINCT sha256 FROM file_holds WHERE holder=? AND node=?" holder (str node))
                           (q "SELECT DISTINCT sha256 FROM file_holds WHERE holder=?" holder)))]
    (if node
      (x! "DELETE FROM file_holds WHERE holder=? AND node=?" holder (str node))
      (x! "DELETE FROM file_holds WHERE holder=?" holder))
    (swap! unlet disj [holder node])
    (drop-files! shas)))

(defn max-text-bytes "[:files :max-text-mb] in bytes — at most 2 GB, what one Java array holds." []
  (min (dec Integer/MAX_VALUE) (* 1024 1024 (long (config/get-in-config [:files :max-text-mb])))))

(defn- utf8-text?
  "Do ALL of file `key`'s bytes decode as UTF-8 text (no NUL)? Read as a
   stream, stopped at the first that does not."
  [key]
  (when-let [^InputStream in (open (store) key)]
    (with-open [r (java.io.InputStreamReader. in (.onMalformedInput (.newDecoder StandardCharsets/UTF_8) CodingErrorAction/REPORT))]
      (let [buf (char-array 65536)]
        (try (loop []
               (let [n (.read r buf)]
                 (cond (neg? n) true
                       (str/includes? (String. buf 0 n) "\u0000") false
                       :else (recur))))
             (catch java.nio.charset.CharacterCodingException _ false))))))

(defn text-refusal
  "Why file row `row` is no document text a reading takes, or nil: larger
   than [:files :max-text-mb] (it is read whole), or not a text file — by its
   type, else by its bytes: an extracted text may start with a binary's magic
   («ID3», «GIF8», «%PDF»), which is all `sniff` reads."
  [row]
  (cond (> (or (:size row) 0) (max-text-bytes)) (str "a document's text is at most " (config/get-in-config [:files :max-text-mb]) " MB ([:files :max-text-mb])")
        (not (or (str/starts-with? (str (:type row)) "text/") (utf8-text? (:key row)))) (str "a document's text is a text file, not " (:type row))))

(defn text-of
  "File `key`'s bytes as UTF-8 text — only a text file within
   [:files :max-text-mb] (`text-refusal`), never more read — or nil."
  [key]
  (let [row (row-of key)]
    (when (and row (nil? (text-refusal row)))
      (when-let [^InputStream in (open (store) key)]
        (with-open [in in] (String. (.readNBytes in (int (max-text-bytes))) StandardCharsets/UTF_8))))))

(defn- recorded!
  "File `key` (SHA-256 `sha`, `type`, `size`) has its row and `who`'s upload
   hold — one transaction — → the row as the first who brought them wrote it."
  [key sha type size who]
  (proj/transact! (db) #(do (x! "INSERT OR IGNORE INTO files (sha256, key, type, size, brought_by, at) VALUES (?,?,?,?,?,?)"
                                sha key type size (who-key who) (now))
                            (x! "INSERT OR REPLACE INTO file_holds (sha256, holder, node, at) VALUES (?,?,'',?)"
                                sha (str "upload:" (who-key who)) (now))
                            nil))
  (or (some-> (row-of key) (select-keys [:key :sha256 :type :size])) {:key key :sha256 sha :type type :size size}))

(defn- stored!
  "Staged File `f` (SHA-256 `sha`) into the store under its key — a PUT
   always (content-addressed: idempotent) — then its row and `who`'s upload
   hold, under the sha's lock → {:key :sha256 :type :size}."
  [^File f sha name who]
  (let [key (str "sha256/" sha) type (sniff (head-of f) name)]
    (locking (sha-lock sha)
      (put-object! (store) key f sha type)
      (recorded! key sha type (.length f) who))))

(defn put!
  "Bytes or a stream into the store, brought by `who` (held as their upload
   for a day, until something holds it) → {:key :sha256 :type :size}."
  [x who & [name]]
  (let [[f sha] (staged-hashing! [(if (bytes? x) (java.io.ByteArrayInputStream. x) x)] (staging))]
    (try (stored! f sha name who)
         (finally (.delete ^File f)))))

;; --- POST /api/files: uploads ------------------------------------------------------------
;; file:// — the bytes come through the server in parts (staged, hashed, stored);
;; s3:// — the browser sends them STRAIGHT TO THE BUCKET, presigned: one PUT up to
;; `single-max` (its x-amz-checksum-sha256 signed: S3 refuses other bytes), else a
;; multipart upload under `incoming/<upload>` (each part's checksum signed), which
;; finish completes, has S3 checksum whole (a copy in place) and copies to its key.

(def open-max "Uploads one person (one browser, sign-in off) may have open at once." 8)
(def ^:private index-max 10000)
(def single-max "Up to this many bytes, one presigned PUT; past it, a multipart upload." (* 16 1024 1024))
(def copy-max "A bucket's file at most: CopyObject's 5 GB (its key is written by a copy — no UploadPartCopy)." (* 5 1024 1024 1024))

(defn part-bytes
  "A part's size through the server: 8 MB, or less when
   [:server :max-request-mb] would not carry it base64 in EDN (a third larger)."
  []
  (min (* 8 1024 1024) (quot (* 1024 1024 (long (config/get-in-config [:server :max-request-mb])) 3) 5)))

(defn- s3-part-bytes "A multipart part of a `size`-byte file: 8 MB, more so that at most 1 000 parts (≤ 64 MB)." [size]
  (let [mb (* 1024 1024)] (min (* 64 mb) (max (* 8 mb) (* mb (long (Math/ceil (/ size 1000.0 mb))))))))

(defn- s3? [] (instance? S3Store (store)))

(defn- held-bytes
  "The bytes of the finished uploads nothing has taken yet (their `upload:`
   holds, `where` with `ps`), each counted as 1 MB at least — a loop of tiny
   files is bounded too."
  [where & ps]
  (ffirst (apply q (str "SELECT COALESCE(sum(max(f.size,1048576)),0) FROM file_holds h JOIN files f ON f.sha256=h.sha256 WHERE " where) ps)))

(defn- upload-of [id who]
  (when (string? id)
    (when-let [[by size name sha s3 pb cs] (first (q "SELECT brought_by, size, name, sha, s3, part_bytes, checksums FROM uploads WHERE id=?" id))]
      (when (= by (who-key who))
        {:id id :size size :name name :sha sha :s3 s3 :part-bytes pb :checksums (if cs (clojure.edn/read-string cs) {})
         :dir (File. (staging) ^String id)}))))

(defn- parts-in "The parts staged in `dir`: {index File}." [^File dir]
  (into (sorted-map) (keep #(when-let [[_ i] (re-matches #"(\d+)" (.getName ^File %))] [(Long/parseLong i) %])) (.listFiles dir)))

(defn- part!
  "Part `index` of upload `u` staged — under the upload's lock (its size
   check and write one step), only while its row and folder are there (a
   swept or aborted upload takes no late part) → [status body]."
  [who u index ^bytes b]
  (locking (upload-lock (:id u))
    (cond (or (nil? (upload-of (:id u) who)) (not (.isDirectory ^File (:dir u)))) [404 {:error (str "no upload " (:id u))}]
          (> (+ (reduce + (for [[i ^File f] (parts-in (:dir u)) :when (not= i index)] (.length f))) (alength b)) (:size u))
          [413 {:error (str "more than the " (:size u) " bytes its start stated")}]
          :else (let [f (File. ^File (:dir u) (str index)) tmp (File. ^File (:dir u) (str index ".tmp"))]
                  (io/copy b tmp)
                  (Files/move (.toPath tmp) (.toPath f) (into-array [StandardCopyOption/ATOMIC_MOVE StandardCopyOption/REPLACE_EXISTING]))
                  (x! "UPDATE uploads SET at=? WHERE id=?" (now) (:id u))
                  [200 {:upload (:id u) :index index :size (alength b)}]))))

(defn- incoming [u] (str "incoming/" (:id u)))
(defn- n-parts [u] (long (Math/ceil (/ (:size u) (double (:part-bytes u))))))
(defn- part-size "Part `n` (1…) of upload `u`: its exact size (the last one the rest)." [u n]
  (min (:part-bytes u) (- (:size u) (* (dec n) (:part-bytes u)))))

(defn- put-url
  "The presigned PUT of a small file to `incoming/<upload>` — its checksum,
   exact length and SSE signed: S3 takes those bytes only."
  [s u]
  (presigned s "PUT" (incoming u) {}
             (merge (sse s) {"x-amz-checksum-sha256" (b64-of-hex (:sha u)) "content-type" "application/octet-stream"
                             "content-length" (str (:size u))})))

(defn- urls
  "Fresh presigned requests of upload `u` (s3): the PUT of a small one, or
   UploadPart of parts `from`… for `checksums` (base64 SHA-256 of each part,
   kept for the completion) — each part's checksum and exact length signed —,
   at most 100 a call → [status body]."
  [s u from checksums]
  (if-not (:s3 u)
    [200 {:upload (:id u) :put (put-url s u)}]
    (let [n (n-parts u)
          cs (vec (take 100 checksums))]
      (cond (not (and (int? from) (<= 1 from) (<= (+ from (count cs) -1) n) (every? #(and (string? %) (re-matches #"[A-Za-z0-9+/]{43}=" %)) cs)))
            [400 {:error (str "urls takes {upload from checksums}: parts 1…" n ", each checksum base64 SHA-256")}]
            :else
            (locking (upload-lock (:id u))
              (let [all (merge (some-> (ffirst (q "SELECT checksums FROM uploads WHERE id=?" (:id u))) clojure.edn/read-string)
                               (zipmap (iterate inc from) cs))]
                (x! "UPDATE uploads SET checksums=?, at=? WHERE id=?" (pr-str all) (now) (:id u))
                [200 {:upload (:id u)
                      :parts (vec (for [[i c] (map-indexed vector cs) :let [pn (+ from i)]]
                                    (assoc (presigned s "PUT" (incoming u) {"partNumber" (str pn) "uploadId" (:s3 u)}
                                                      {"x-amz-checksum-sha256" c "content-length" (str (part-size u pn))})
                                           :n pn)))}]))))))

(defn- finish-s3!
  "Upload `u` (s3) is in the bucket under `incoming/<upload>` — never yet
   under its key. A multipart one is completed first (its parts' ETags as
   reported, their checksums as signed) and copied IN PLACE with SHA-256 —
   S3: «With a copy command, the checksum of the object is a direct checksum
   of the full object» (a multipart upload's own SHA-256 is only COMPOSITE:
   FULL_OBJECT is for CRC checksums alone) — then, under the sha's lock, the
   incoming object HEADed: its size and S3's SHA-256 the stated ones, or
   409; copied to `sha256/<hex>` (metadata REPLACED — no header its first
   uploader set survives; skipped when the file is stored already), its row
   and hold written, the incoming object deleted. → [status body]."
  [s u who etags]
  (let [key (str "sha256/" (:sha u)) want (b64-of-hex (:sha u))
        checked? #(let [h (head-object s (incoming u))] (and (= 200 (:status h)) (= (:size u) (:size h)) (= want (:checksum h))))
        n (when (:s3 u) (n-parts u))
        cs (:checksums u)]
    (cond
      (and n (not (and (sequential? etags) (= n (count etags)) (every? string? etags)))) [400 {:error (str "finish takes {upload sha256 etags}: " n " ETags, in order")}]
      (and n (not= (set (keys cs)) (set (range 1 (inc n))))) [409 {:error "parts without their checksum: ask urls for them"}]
      :else
      (do (when n
            (complete-multipart! s (incoming u) (:s3 u) (for [i (range 1 (inc n))] {:n i :etag (nth etags (dec i)) :checksum (get cs i)}))
            (copy-object! s (incoming u) (incoming u)))
          (let [r (locking (sha-lock (:sha u))
                    (when (checked? )
                      (when-not (and (row-of key) (exists? s key)) (copy-object! s (incoming u) key))
                      (recorded! key (:sha u) (sniff (head-bytes s key) (:name u)) (:size u) who)))]
            (if r
              (do (delete! s (incoming u)) [200 r])
              (do (when n (delete! s (incoming u)))   ; completed, it can take no part again
                  [409 {:error (if n "the parts are not the bytes of the stated SHA-256" "the bucket does not hold these bytes: PUT again (urls), or abort")}])))))))

(defn api
  "POST /api/files {op …} as `who` ({:id}, with sign-in off {:id :browser})
   → [status body]. start {size name? sha256?} — EVERY upload sends its
   bytes (no «already stored»: that answered whoever named a hash); file:// →
   {upload part-bytes}; s3:// (sha256 needed) →
   {upload put} or {upload multipart part-bytes parts} · urls {upload from?
   checksums?} (s3: fresh presigned requests — the parts', or renewed) · part
   {upload index data} (file://: base64; re-sent: replaced) · finish {upload
   sha256 etags?} → {key sha256 type size} · abort {upload}. An upload is
   its starter's alone (anyone else: 404); one person has at most `open-max`
   open — with their finished ones nothing has taken yet (`held-bytes`) at
   most twice [:files :max-mb] together; the server at most
   [:files :uploads-max] open, with the finished ones [:files :pending-mb].
   `get` is main's."
  [who {:keys [op upload index data size name sha256 from checksums etags]}]
  (let [op (some-> op clojure.core/name)
        max-bytes (* 1024 1024 (long (config/get-in-config [:files :max-mb])))
        u (upload-of upload who)
        sha? (and (string? sha256) (re-matches #"[0-9a-f]{64}" sha256))
        mb #(* 1024 1024 (long (config/get-in-config [:files %])))]
    (cond
      (nil? (:id who)) [401 {:error "who brings a file: sign in, or name the author"}]
      (= "start" op)
      (let [[n staged] (first (q "SELECT count(*), COALESCE(sum(size),0) FROM uploads WHERE brought_by=?" (who-key who)))
            [all pending] (first (q "SELECT count(*), COALESCE(sum(size),0) FROM uploads"))
            ;; the finished ones nothing has taken stay a day (`sweep!`): on the disk as the open ones are
            staged (+ staged (held-bytes "h.holder=?" (str "upload:" (who-key who))))
            pending (+ pending (held-bytes "h.holder>='upload:' AND h.holder<'upload;'"))
            s3 (s3?)
            max-bytes (if s3 (min max-bytes copy-max) max-bytes)]
        (cond (not (and (int? size) (pos? size))) [400 {:error "start takes {size name? sha256?}: the file's size in bytes"}]
              (and s3 (not sha?)) [400 {:error "start takes the file's sha256 (64 hex): it goes straight to the bucket under it"}]
              (> size max-bytes) [413 {:error (str "a file is at most " (quot max-bytes (* 1024 1024)) " MB ([:files :max-mb]" (when s3 "; a bucket: 5 GB, CopyObject's limit") ")")}]
              ;; however many browsers a client makes up (sign-in off: one per start without the cookie), the server's own bounds hold
              (>= all (config/get-in-config [:files :uploads-max])) [429 {:error "too many uploads under way on this server: try again shortly"}]
              (> (+ pending size) (mb :pending-mb)) [429 {:error "too many bytes uploaded to this server and not read yet ([:files :pending-mb]; what nothing reads is let go after a day): try again later"}]
              (>= n open-max) [429 {:error (str "at most " open-max " uploads of yours at once: finish or abort one")}]
              (> (+ staged size) (* 2 max-bytes)) [429 {:error "your uploads not read yet are too large together (what nothing reads is let go after a day): read them, abort one, or try again later"}]
              :else (let [id (str "up-" (random-uuid))
                          nm (when name (let [s (str name)] (subs s 0 (min 255 (count s)))))
                          multi (and s3 (> size single-max))
                          pb (if multi (s3-part-bytes size) (part-bytes))
                          uid (when multi (create-multipart! (store) (str "incoming/" id)))]
                      (when-not s3 (.mkdirs (File. (staging) id)))
                      (x! "INSERT INTO uploads (id, brought_by, size, name, at, sha, s3, part_bytes) VALUES (?,?,?,?,?,?,?,?)"
                          id (who-key who) size nm (now) (when sha? sha256) uid pb)
                      (let [u (upload-of id who)]
                        [200 (cond multi {:upload id :multipart true :part-bytes pb :parts (n-parts u)}
                                   s3 {:upload id :put (put-url (store) u)}
                                   :else {:upload id :part-bytes pb})]))))
      (not (#{"part" "urls" "finish" "abort"} op)) [400 {:error "op is start, urls, part, finish, abort or get"}]
      (nil? u) [404 {:error (str "no upload " upload)}]
      (= "abort" op)
      (locking (upload-lock (:id u))
        (when (s3?)
          (when (:s3 u) (abort-multipart! (store) (incoming u) (:s3 u)))
          (delete! (store) (incoming u)))
        (remove-tree! (:dir u))
        (x! "DELETE FROM uploads WHERE id=?" (:id u))
        [200 {:aborted (:id u)}])
      (= "urls" op) (if (s3?) (urls (store) u (or from 1) (or checksums [])) [400 {:error "urls is for a bucket: this store takes parts"}])
      (= "part" op)
      (let [b (try (.decode (Base64/getDecoder) (str data)) (catch Exception _ nil))]
        (cond (s3?) [400 {:error "the bucket takes the parts itself: urls"}]
              (not (and (int? index) (<= 0 index index-max) b)) [400 {:error (str "part takes {upload index data}: index 0…" index-max ", data base64")}]
              (> (alength ^bytes b) (part-bytes)) [413 {:error (str "a part is at most " (part-bytes) " bytes")}]
              :else (part! who u index b)))
      (not sha?) [400 {:error "finish takes {upload sha256}: the whole file's, 64 hex"}]
      (and (:sha u) (not= sha256 (:sha u))) [409 {:error "not the sha256 its start stated"}]
      (s3?)
      (locking (upload-lock (:id u))
        (if-let [u (upload-of (:id u) who)]   ; read again under its lock: the checksums urls kept
          (let [[st :as r] (finish-s3! (store) u who etags)]
            (when (= 200 st) (x! "DELETE FROM uploads WHERE id=?" (:id u)))
            r)
          [404 {:error (str "no upload " (:id u))}]))
      :else ; finish, through the server
      (locking (upload-lock (:id u))
        (let [ps (parts-in (:dir u))
              total (reduce + (map #(.length ^File %) (vals ps)))]
          (cond (nil? (upload-of (:id u) who)) [404 {:error (str "no upload " (:id u))}]
                (not= (keys ps) (range (count ps))) [409 {:error (str "parts missing: " (count ps) " staged, not 0…" (dec (count ps)))}]
                (not= total (:size u)) [409 {:error (str total " bytes staged of " (:size u))}]
                :else
                (let [[f sha] (staged-hashing! (map #(FileInputStream. ^File %) (vals ps)) (staging))]
                  (try
                    (if (not= sha sha256)
                      [409 {:error "its sha256 is not the bytes': send the parts again, or abort"}]
                      (let [r (stored! f sha (:name u) who)]
                        (x! "DELETE FROM uploads WHERE id=?" (:id u))
                        (remove-tree! (:dir u))
                        [200 r]))
                    (finally (.delete ^File f))))))))))

(defn download-url
  "A short-lived presigned GET of file row `row` from the bucket — S3 answers
   it with `type` and `disposition` (response-content-*) — or nil when the
   store is no bucket (main streams it then)."
  [row type disposition]
  (when (s3?)
    (:url (presigned (store) "GET" (:key row) {"response-content-type" type "response-content-disposition" disposition} {}))))
