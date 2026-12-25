(ns loretile.server.files-test
  "The file store for originals (loretile.server.files, harness H2): the
   file:// backend — the same bytes stored once, an upload in parts (a part
   re-sent, a wrong sha256 refused, abort cleaning up), holding (a file
   deleted only when nothing holds it; a graph deleted, a node erased); the
   door POST /api/files and a session reading a document from the store;
   and the s3:// backend against a FAKE S3 that checks every request's
   SigV4 signature — never real AWS."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.access :as access]
            [loretile.server.aws :as aws]
            [loretile.server.config :as config]
            [loretile.server.demos :as demos]
            [loretile.server.files :as files]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.projection :as proj]
            [loretile.server.sessions :as s]
            [loretile.fold :as fold])
  (:import (com.sun.net.httpserver Headers HttpExchange HttpHandler HttpServer)
           (java.io ByteArrayInputStream ByteArrayOutputStream File)
           (java.net InetSocketAddress URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)
           (java.security MessageDigest)
           (java.util Base64)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-files" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(defn- sha [^bytes b] (apply str (map #(format "%02x" %) (.digest (MessageDigest/getInstance "SHA-256") b))))
(defn- utf8 ^bytes [s] (.getBytes (str s) "UTF-8"))
(defn- b64 [^bytes b] (.encodeToString (Base64/getEncoder) b))
(defn- n-rows [sql & ps] (ffirst (apply proj/rows @graphs/db sql ps)))
(defn- root ^File [] (:root (files/store)))
(defn- stored-count [] (count (filter #(.isFile ^File %) (file-seq (File. (root) "sha256")))))

(def vera {:id "a-vera"})
(def anna {:id "a-anna"})

(deftest the-same-bytes-are-stored-once
  (let [b (utf8 (str "Политика кредитования " (random-uuid)))
        before (stored-count)
        r1 (files/put! b vera "policy.md")
        r2 (files/put! (ByteArrayInputStream. b) anna "copy.md")]
    (is (= r1 r2) "the same key, sha256, type and size")
    (is (= (str "sha256/" (sha b)) (:key r1)))
    (is (= "text/markdown" (:type r1)) "text, named .md")
    (is (= (inc before) (stored-count)) "one object for both")
    (is (= 1 (n-rows "SELECT count(*) FROM files WHERE sha256=?" (:sha256 r1))))
    (is (and (files/brought? (:sha256 r1) vera) (files/brought? (:sha256 r1) anna)) "each holds it as their upload")
    (is (= (String. b "UTF-8") (files/text-of (:key r1))))))

(deftest media-types-by-magic-bytes
  (is (= "application/pdf" (files/sniff (utf8 "%PDF-1.7\n…") "a.bin")))
  (is (= files/docx (files/sniff (byte-array (map byte [80 75 3 4 0 0])) "Report.DOCX")))
  (is (= "application/zip" (files/sniff (byte-array (map byte [80 75 3 4 0 0])) "a.zip")))
  (is (= "image/png" (files/sniff (byte-array (map unchecked-byte [0x89 0x50 0x4e 0x47 13 10])) nil)))
  (is (= "text/html" (files/sniff (utf8 "  <!DOCTYPE html><html>") "x")))
  (is (= "text/plain" (files/sniff (utf8 "Привет, мир") "notes.txt")))
  (is (= "application/octet-stream" (files/sniff (byte-array (map unchecked-byte [0 1 2 0xff 0xfe 0])) "x"))))

(defn- upload! [who ^bytes b & [part]]
  (let [[st {:keys [upload part-bytes]}] (files/api who {:op "start" :size (alength b) :name "big.txt"})
        n (or part part-bytes)]
    (is (= 200 st))
    (doseq [[i off] (map-indexed vector (range 0 (alength b) n))]
      (is (= 200 (first (files/api who {:op "part" :upload upload :index i
                                        :data (b64 (java.util.Arrays/copyOfRange b (int off) (int (min (alength b) (+ off n)))))})))))
    upload))

(deftest an-upload-in-parts
  (with-redefs [files/part-bytes (constantly 1000)]
    (let [b (utf8 (apply str (str (random-uuid)) (repeat 700 "строка ")))
          up (upload! vera b)
          dir (File. (.getParentFile (root)) (str "file-uploads/" up))]
      (testing "a part re-sent replaces itself: still the same file"
        (is (= 200 (first (files/api vera {:op "part" :upload up :index 1 :data (b64 (java.util.Arrays/copyOfRange b 1000 2000))})))))
      (testing "someone else's upload is none of theirs"
        (is (= 404 (first (files/api anna {:op "part" :upload up :index 0 :data (b64 (byte-array 1))}))))
        (is (= 404 (first (files/api anna {:op "finish" :upload up :sha256 (sha b)})))))
      (testing "more than its start stated, or a part too big: refused"
        (is (= 413 (first (files/api vera {:op "part" :upload up :index 99 :data (b64 (byte-array 10))}))))
        (is (= 413 (first (files/api vera {:op "part" :upload up :index 0 :data (b64 (byte-array 1001))})))))
      (testing "a wrong sha256: refused, nothing stored, the parts kept"
        (is (= 409 (first (files/api vera {:op "finish" :upload up :sha256 (apply str (repeat 64 "0"))}))))
        (is (nil? (files/row-of (str "sha256/" (sha b)))))
        (is (.isDirectory dir)))
      (testing "the right one: stored, the staging gone"
        (let [[st r] (files/api vera {:op "finish" :upload up :sha256 (sha b)})]
          (is (= 200 st))
          (is (= {:key (str "sha256/" (sha b)) :sha256 (sha b) :type "text/plain" :size (alength b)} r))
          (is (= (String. b "UTF-8") (files/text-of (:key r))))
          (is (not (.exists dir)))
          (is (= 404 (first (files/api vera {:op "finish" :upload up :sha256 (sha b)}))) "finished: gone")))
      (testing "abort cleans up; a late part does not bring it back"
        (let [up2 (upload! vera (utf8 "x y z"))
              d2 (File. (.getParentFile (root)) (str "file-uploads/" up2))]
          (is (.isDirectory d2))
          (is (= 200 (first (files/api vera {:op "abort" :upload up2}))))
          (is (not (.exists d2)))
          (is (zero? (n-rows "SELECT count(*) FROM uploads WHERE id=?" up2)))
          (is (= 404 (first (files/api vera {:op "part" :upload up2 :index 0 :data (b64 (utf8 "x"))}))))
          (is (not (.exists d2)) "no folder made again")))
      (testing "a part's index is bounded, a name cut"
        (let [[_ {u :upload}] (files/api vera {:op "start" :size 10 :name (apply str (repeat 400 "n"))})]
          (is (= 400 (first (files/api vera {:op "part" :upload u :index 10001 :data (b64 (utf8 "x"))}))))
          (is (= 400 (first (files/api vera {:op "part" :upload u :index 1.5 :data (b64 (utf8 "x"))}))))
          (is (= 255 (count (ffirst (proj/rows @graphs/db "SELECT name FROM uploads WHERE id=?" u)))))
          (files/api vera {:op "abort" :upload u})))
      (testing "uploads open at once are capped per person"
        (let [who {:id (str "a-many-" (random-uuid))}
              ups (vec (for [_ (range files/open-max)] (second (files/api who {:op "start" :size 10}))))]
          (is (every? :upload ups))
          (is (= 429 (first (files/api who {:op "start" :size 10}))))
          (doseq [u ups] (files/api who {:op "abort" :upload (:upload u)}))
          (let [big {:id (str "a-big-" (random-uuid))} mx (* 1024 1024 (config/get-in-config [:files :max-mb]))
                ok (vec (for [_ (range 2)] (files/api big {:op "start" :size mx})))]
            (is (every? #(= 200 (first %)) ok) "two of the largest at once")
            (is (= 429 (first (files/api big {:op "start" :size 10}))) "but nothing past twice [:files :max-mb] staged")
            (doseq [[_ u] ok] (files/api big {:op "abort" :upload (:upload u)})))))
      (testing "an upload is aged by its LAST part: the sweep leaves one still being sent"
        (let [[_ {u :upload}] (files/api vera {:op "start" :size 4})]
          (proj/exec! @graphs/db "UPDATE uploads SET at=0 WHERE id=?" u)
          (is (= 200 (first (files/api vera {:op "part" :upload u :index 0 :data (b64 (utf8 "ab"))}))))
          (files/sweep!)
          (is (= 1 (n-rows "SELECT count(*) FROM uploads WHERE id=?" u)) "a part a moment ago: kept")
          (proj/exec! @graphs/db "UPDATE uploads SET at=0 WHERE id=?" u)
          (files/sweep!)
          (is (zero? (n-rows "SELECT count(*) FROM uploads WHERE id=?" u)) "a day past its last part: gone")
          (is (not (.exists (File. (.getParentFile (root)) (str "file-uploads/" u)))))))
      (testing "too big at its start"
        (is (= 413 (first (files/api vera {:op "start" :size (* 1024 1024 (inc (config/get-in-config [:files :max-mb])))}))))))))

(deftest a-file-goes-only-when-nothing-holds-it
  (let [b (utf8 (str "Залог " (random-uuid)))
        {k :key h :sha256} (files/put! b vera "pledge.md")
        g1 "urn:test:files:one" g2 "urn:test:files:two"]
    (files/hold! h g1 "n1" vera)
    (is (not (files/brought? h vera)) "a graph holds it now: the upload's hold let go")
    (files/hold! h g2 "n2")
    (is (= #{g1 g2} (set (files/holders-of h))))
    (files/let-go! g1)
    (is (some? (files/row-of k)) "the other graph still holds it")
    (is (files/exists? (files/store) k))
    (files/let-go! g2 "other-node")
    (is (some? (files/row-of k)) "another node let go: still held")
    (files/let-go! g2 "n2")
    (is (nil? (files/row-of k)) "nothing holds it: its row gone")
    (is (not (files/exists? (files/store) k)) "and its bytes")
    (testing "a file without its row is held by nothing (a sweep won the race)"
      (is (false? (files/hold! h g1 "n1")))
      (is (empty? (files/holders-of h))))
    (testing "a hold left without its file's row is swept"
      (proj/exec! @graphs/db "INSERT INTO file_holds (sha256, holder, node, at) VALUES (?,?,?,?)" h g1 "x" 0)
      (files/sweep!)
      (is (empty? (files/holders-of h))))))

(deftest a-store-that-will-not-delete-keeps-the-row
  (let [{k :key h :sha256} (files/put! (utf8 (str "Удалить " (random-uuid))) vera "x.txt")
        real (files/store)
        refusing (reify files/Store
                   (put-object! [_ a b c d] (files/put-object! real a b c d))
                   (open [_ a] (files/open real a))
                   (delete! [_ _] (throw (ex-info "s3: DELETE answered HTTP 500" {})))
                   (exists? [_ a] (files/exists? real a)))]
    (files/hold! h "urn:test:files:refusing" "n" vera)
    (with-redefs [files/store (constantly refusing)]
      (is (zero? (files/let-go! "urn:test:files:refusing")))
      (is (some? (files/row-of k)) "kept: the next sweep tries again"))
    (files/sweep!)
    (is (nil? (files/row-of k)) "the store takes it now: gone")))

(deftest an-expired-session-lets-go-even-unwritten
  (let [gid (str "urn:loretile:session:" (random-uuid))
        {h :sha256 k :key} (files/put! (utf8 (str "Сессия " (random-uuid))) vera "s.txt")]
    (s/owner-of gid)   ; the sessions tables made
    (proj/exec! @graphs/sessions-db "INSERT INTO session_meta (graph, owner, home, title, created, changed, kept) VALUES (?,?,?,?,0,0,0)" gid "a-vera" "urn:x:y" "t")
    (files/hold! h gid "d0" vera)
    (is (not (graphs/exists? gid)) "its run never wrote the graph")
    (s/expire!)
    (is (nil? (files/row-of k)) "its file went with it")))

(deftest a-graph-deleted-or-a-node-erased-lets-go
  (let [t (System/currentTimeMillis)
        gid (str "urn:test:files:" (random-uuid))
        _ (demos/seed-log! fold/learning-model-id (slurp "../kg/demo/learning-model.ru.edn" :encoding "UTF-8") false "")
        _ (graphs/append! gid [{:ev/id (str gid "-1") :ev/ns gid :ev/actor "a-vera" :ev/ts t :ev/recorded t :ev/type :change
                                :ops [[:graph-set {:ontology fold/learning-model-id :title "Файлы"}]]}] nil)
        a (files/put! (utf8 (str "Паспорт " (random-uuid))) vera "id.txt")
        b (files/put! (utf8 (str "Договор " (random-uuid))) vera "contract.txt")]
    (files/hold! (:sha256 a) gid "person-1" vera)
    (files/hold! (:sha256 b) gid "deal-1" vera)
    (testing "a node's personal data erased: its files that nothing else holds go"
      (is (not (:error (graphs/personal-erase! gid "person-1" nil))))
      (is (nil? (files/row-of (:key a))))
      (is (some? (files/row-of (:key b))) "another node's stays"))
    (testing "the graph deleted: every file it held"
      (is (= {:deleted gid} (graphs/delete! gid)))
      (is (nil? (files/row-of (:key b)))))))

;; --- the doors -----------------------------------------------------------------------------

(def ^:private last-headers (atom nil))

(defn- call [body & [headers]]
  (let [out (ByteArrayOutputStream.) st (atom nil) h (doto (Headers.) (.add "Content-Type" "application/edn")) rh (Headers.)]
    (doseq [[k v] headers] (.add h k v))
    (reset! last-headers rh)
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] "POST") (getRequestURI [] (URI. (or (:path body) "/api/files")))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (utf8 (pr-str (dissoc body :path)))))
                     (getResponseHeaders [] rh) (sendResponseHeaders [s _] (reset! st s))
                     (getResponseBody [] out) (close [])))
    [@st (if (str/includes? (str (.getFirst rh "Content-Type")) "edn") (edn/read-string (.toString out "UTF-8")) (.toString out "UTF-8"))
     (.getFirst rh "Content-Type")]))

(def home "urn:test:files:lending")

(defn- set-cookies [] (vec (.get ^Headers @last-headers "Set-Cookie")))

(defn- fake [{:keys [user]}]
  (if (str/includes? user "Часть ")
    {:text "{\"candidates\": [{\"id\":\"pledge\",\"title\":\"Залог\",\"type\":\"Concept\",\"definition\":\"обеспечение\",\"quote\":\"Термин: Залог — обеспечение\"}]}"
     :tokens-in 10 :tokens-out 5 :ms 1}
    {:text "{\"same\": false}" :tokens-in 1 :tokens-out 1 :ms 1}))

(defn- seed-home! []
  (doseq [[gid f] [[fold/learning-model-id "../kg/demo/learning-model.ru.edn"] [s/ontology "../kg/demo/session-model.ru.edn"]]]
    (demos/seed-log! gid (slurp f :encoding "UTF-8") false ""))
  (when-not (graphs/exists? home)
    (let [t (System/currentTimeMillis)]
      (graphs/append! home [{:ev/id "fh-1" :ev/ns home :ev/actor "a-vera" :ev/ts t :ev/recorded t :ev/type :change
                             :ops [[:graph-set {:ontology fold/learning-model-id :title "Кредиты"}]]}] nil))))

(deftest a-session-reads-its-document-from-the-store
  (seed-home!)
  (reset! @#'s/ask fake)
  (let [author {:id "a-vera" :name "Вера"}
        text (str "Залоги " (random-uuid) ".\nТермин: Залог — обеспечение\n")
        orig (byte-array (concat (utf8 "%PDF-1.7 ") (map unchecked-byte [0xe2 0xe3 0xcf 0xd3]) (utf8 text)))   ; binary, as a PDF is
        set-cookie (atom nil)
        up (fn [^bytes b cookie]
             (let [[_ {:keys [upload]}] (call {:op "start" :size (alength b) :author author} cookie)
                   _ (when-not cookie (reset! set-cookie (.getFirst ^Headers @last-headers "Set-Cookie")))
                   cookie (or cookie {"Cookie" (first (str/split (str @set-cookie) #";"))})]
               (call {:op "part" :upload upload :index 0 :data (b64 b) :author author} cookie)
               [(second (call {:op "finish" :upload upload :sha256 (sha b) :author author} cookie)) cookie]))
        [f-ref cookie] (up orig nil)
        [t-ref _] (up (utf8 text) cookie)]
    (is (= "application/pdf" (:type f-ref)))
    (is (re-find #"^loretile-browser=\w+; Path=/api;" (str @set-cookie))
        "the browser's secret for both doors — made by the first upload, sign-in off")
    (testing "the uploader reads it back; another browser does not"
      (let [[st body ct] (call {:op "get" :key (:key f-ref) :author author} cookie)]
        (is (= 200 st)) (is (= "application/pdf" ct)) (is (= (String. orig "UTF-8") body))
        (is (= ["nosniff" "sandbox" "attachment"] (map #(.getFirst ^Headers @last-headers %) ["X-Content-Type-Options" "Content-Security-Policy" "Content-Disposition"]))
            "never run as the app's: no sniffing, a sandbox; a PDF downloads (the sandbox blanks Chrome's viewer)"))
      (testing "html is served as plain text, to download"
        (let [[{hk :key}] (up (utf8 "<!DOCTYPE html><script>alert(1)</script>") cookie)
              [st _ ct] (call {:op "get" :key hk :author author} cookie)]
          (is (= 200 st))
          (is (= "text/plain; charset=utf-8" ct))
          (is (= "attachment" (.getFirst ^Headers @last-headers "Content-Disposition")))))
      (is (= 404 (first (call {:op "get" :key (:key f-ref) :author author}))) "no secret")
      (is (= 404 (first (call {:op "get" :key (:key f-ref) :author {:id "a-anna"}} cookie))) "another author"))
    (testing "a session started on the references: its Document holds the original, its text read from the store"
      (let [[st {gid :session}] (call {:path "/api/session" :op "start" :graph home :author author
                                       :documents [{:name "pledge.pdf" :file {:key (:key f-ref)} :text-key (:key t-ref)}]} cookie)]
        (is (= 200 st))
        (is (not (str/includes? (ffirst (proj/rows @graphs/sessions-db "SELECT input FROM session_meta WHERE graph=?" gid)) "Термин"))
            "the text is not kept twice: the store has it")
        (is (= #{gid} (set (files/holders-of (:sha256 f-ref)))))
        (s/tick!)
        (loop [i 0] (when (and (< i 500) (not (#{"done" "failed"} (:state (s/status gid))))) (Thread/sleep 20) (recur (inc i))))
        (is (= "done" (:state (s/status gid))))
        (let [d (get-in (graphs/kg-of gid) [:kg :concepts "d0"])]
          (is (= {"file" (:key f-ref) "sha256" (:sha256 f-ref) "media-type" "application/pdf" "size" (:size f-ref)}
                 (select-keys (:properties d) ["file" "sha256" "media-type" "size"]))))
        (is (= ["Залог"] (map :title (:candidates (s/candidates gid)))) "read from the store's text")
        (testing "readable through the session it is held by"
          (is (= 200 (first (call {:op "get" :key (:key f-ref) :author author} cookie)))))
        (testing "a text-key must be a text file within [:files :max-text-mb] — never read whole otherwise"
          (is (= 413 (first (call {:path "/api/session" :op "estimate" :graph home :author author
                                   :documents [{:name "x" :text-key (:key f-ref)}]} cookie))) "a PDF as a text")
          (testing "an extracted TEXT that starts with a binary's magic is a text"
            (doseq [magic ["ID3 — " "GIF8 " "%PDF " "OggS " "PK\u0003\u0004 "]
                    :let [[r] (up (utf8 (str magic text)) cookie)]]
              (is (not (str/starts-with? (:type r) "text/")) "its first bytes alone say a binary")
              (is (= 200 (first (call {:path "/api/session" :op "estimate" :graph home :author author
                                       :documents [{:name "x" :text-key (:key r)}]} cookie))) magic)
              (is (= (str magic text) (files/text-of (:key r))))))
          (with-redefs [files/max-text-bytes (constantly 10)]
            (is (= 413 (first (call {:path "/api/session" :op "estimate" :graph home :author author
                                     :documents [{:name "x" :text-key (:key t-ref)}]} cookie))) "too large")))
        (testing "someone else's file named in a start: no such file"
          (is (= 404 (first (call {:path "/api/session" :op "estimate" :graph home :author {:id "a-anna"}
                                   :documents [{:name "x" :text-key (:key t-ref)}]})))))
        (testing "the session expired: its files go"
          (graphs/delete! gid)
          (is (nil? (files/row-of (:key f-ref))))
          (is (nil? (files/row-of (:key t-ref)))))))))

(deftest an-h1-browsers-cookie-moves-to-api
  (seed-home!)
  (reset! @#'s/ask fake)
  (let [author {:id (str "a-h1-" (random-uuid)) :name "Вера"}
        old (apply str (repeat 40 "o"))
        ;; H1: a session started from this browser, its secret at Path=/api/session
        [st0 {gid :session}] (call {:path "/api/session" :op "start" :graph home :author author
                                    :documents [{:name "a.md" :text "Термин: Залог — обеспечение"}]} {"Cookie" (str "loretile-browser=" old)})
        _ (is (= 200 st0))
        moved (set-cookies)
        ;; the files door never saw the old cookie: its first upload makes another secret
        b (utf8 (str "Залог " (random-uuid)))
        [_ {u :upload}] (call {:op "start" :size (alength b) :author author})
        new (second (re-find #"loretile-browser=(\w+);" (first (set-cookies))))
        _ (call {:op "part" :upload u :index 0 :data (b64 b) :author author} {"Cookie" (str "loretile-browser=" new)})
        [_ t-ref] (call {:op "finish" :upload u :sha256 (sha b) :author author} {"Cookie" (str "loretile-browser=" new)})]
    (testing "the old cookie on the sessions door: set again at /api, the /api/session copy expired"
      (is (some #(str/starts-with? % (str "loretile-browser=" old "; Path=/api;")) moved))
      (is (some #(re-find #"^loretile-browser=; Path=/api/session;.*Max-Age=0" %) moved)))
    (testing "both secrets at once: the one owning her session wins, the upload becomes its"
      (let [both {"Cookie" (str "loretile-browser=" old "; loretile-browser=" new)}
            [st body] (call {:path "/api/session" :op "estimate" :graph home :author author
                             :documents [{:name "b.md" :text-key (:key t-ref)}]} both)]
        (is (= 200 st) (pr-str body))
        (is (some #(str/starts-with? % (str "loretile-browser=" old "; Path=/api;")) (set-cookies)))
        (is (= 200 (first (call {:path "/api/session" :op "status" :session gid :author author} both))) "her H1 session still hers")
        (is (= 200 (first (call {:op "get" :key (:key t-ref) :author author} {"Cookie" (str "loretile-browser=" old)})))
            "the file read with the secret she keeps")))
    (s/stop! gid)))   ; never taken by another test's tick

;; --- s3:// against a fake S3 ------------------------------------------------------------

(defn- b64-sha [^bytes b] (.encodeToString (Base64/getEncoder) (.digest (MessageDigest/getInstance "SHA-256") b)))
(defn- query-of [raw] (into {} (for [kv (str/split (str raw) #"&") :when (seq kv) :let [[k v] (str/split kv #"=" 2)]]
                                 [(java.net.URLDecoder/decode k "UTF-8") (java.net.URLDecoder/decode (str v) "UTF-8")])))

(defn- fake-s3
  "An in-process S3 that CHECKS: every request's SigV4 — the Authorization
   header, or a PRESIGNED query (its expiry too) — recomputed with the same
   secret; a signed x-amz-checksum-sha256 against the bytes (BadDigest
   otherwise); multipart create / part / complete (each part's ETag and
   checksum) / abort / list; CopyObject computing the full SHA-256; HEAD
   with the checksum; Range GETs; response-content-type on a GET.
   → {:srv :objects :uploads :requests :refuse-delete}."
  []
  (let [objects (atom {}) uploads (atom {}) requests (atom []) refuse-delete (atom false)
        srv (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)
        xml (fn [s] (utf8 (str "<?xml version=\"1.0\"?>" s)))]
    (.createContext srv "/"
      (reify HttpHandler
        (handle [_ ex]
          (let [hs (.getRequestHeaders ex)
                method (.getRequestMethod ex)
                path (.getRawPath (.getRequestURI ex))
                q (query-of (.getRawQuery (.getRequestURI ex)))
                body (.readAllBytes (.getRequestBody ex))
                auth (str (.getFirst hs "Authorization"))
                presigned? (contains? q "X-Amz-Signature")
                [ak scope-date region service names date ph sig]
                (if presigned?
                  (let [[_ ak d r sv] (re-find #"^([^/]+)/(\d{8})/([^/]+)/([^/]+)/aws4_request$" (str (get q "X-Amz-Credential")))]
                    [ak d r sv (str/split (str (get q "X-Amz-SignedHeaders")) #";") (get q "X-Amz-Date") "UNSIGNED-PAYLOAD" (get q "X-Amz-Signature")])
                  (let [[_ ak d r sv signed sg] (re-find #"^AWS4-HMAC-SHA256 Credential=([^/]+)/(\d{8})/([^/]+)/([^/]+)/aws4_request, SignedHeaders=([^,]+), Signature=([0-9a-f]{64})$" auth)]
                    [ak d r sv (some-> signed (str/split #";")) (.getFirst hs "x-amz-date") (.getFirst hs "x-amz-content-sha256") sg]))
                expected (when (and names date)
                           (:signature (aws/signature-of {:method method :path path :query (aws/canonical-query (dissoc q "X-Amz-Signature"))
                                                          :headers (into {} (for [n names] [n (.getFirst hs n)]))
                                                          :payload-hash ph :region region :service service
                                                          :secret-key "test-secret" :amz-date date})))
                fresh? (or (not presigned?)
                           (> (+ (.toEpochMilli (.toInstant (java.time.ZonedDateTime/parse date (.withZone (java.time.format.DateTimeFormatter/ofPattern "yyyyMMdd'T'HHmmss'Z'") java.time.ZoneOffset/UTC))))
                                 (* 1000 (parse-long (str (get q "X-Amz-Expires")))))
                              (System/currentTimeMillis)))
                ok? (and sig (= sig expected) fresh? (= "s3" service) (= "eu-central-1" region) (= "test-key" ak)
                         (every? (set names) ["host"])
                         (or presigned? (= ph (sha body))))
                claimed (.getFirst hs "x-amz-checksum-sha256")
                signed-claim? (some #{"x-amz-checksum-sha256"} names)
                _ (swap! requests conj {:method method :path path :q (set (keys q)) :ok ok? :presigned presigned? :signed names
                                        :sse (.getFirst hs "x-amz-server-side-encryption") :kms (.getFirst hs "x-amz-server-side-encryption-aws-kms-key-id")})
                [st out headers]
                (cond
                  (not ok?) [403 (xml "<Error><Code>SignatureDoesNotMatch</Code></Error>")]
                  (and (= "POST" method) (contains? q "uploads"))
                  (let [uid (str "mp-" (random-uuid))]
                    (swap! uploads assoc uid {:path path :parts {} :at (System/currentTimeMillis) :sha256? (= "SHA256" (.getFirst hs "x-amz-checksum-algorithm"))})
                    [200 (xml (str "<InitiateMultipartUploadResult><UploadId>" uid "</UploadId></InitiateMultipartUploadResult>"))])
                  (and (= "GET" method) (contains? q "uploads"))
                  [200 (xml (str "<ListMultipartUploadsResult>"
                                 (apply str (for [[uid {p :path at :at}] @uploads
                                                  :let [k (java.net.URLDecoder/decode (subs p (count "/bucket/")) "UTF-8")]
                                                  :when (str/starts-with? k (str (get q "prefix")))]
                                              (str "<Upload><Key>" k "</Key><UploadId>" uid "</UploadId><Initiated>" (java.time.Instant/ofEpochMilli at) "</Initiated></Upload>")))
                                 "</ListMultipartUploadsResult>"))]
                  (and (= "PUT" method) (get q "uploadId"))
                  (cond (not (contains? @uploads (get q "uploadId"))) [404 (xml "<Error><Code>NoSuchUpload</Code></Error>")]
                        (not (and claimed signed-claim?)) [400 (xml "<Error><Code>InvalidRequest</Code></Error>")]
                        (not= claimed (b64-sha body)) [400 (xml "<Error><Code>BadDigest</Code></Error>")]
                        :else (let [etag (str "\"" (subs (sha body) 0 32) "\"")]
                                (swap! uploads assoc-in [(get q "uploadId") :parts (parse-long (get q "partNumber"))] {:body body :checksum claimed :etag etag})
                                [200 nil {"ETag" etag}]))
                  (and (= "POST" method) (get q "uploadId"))
                  (let [{:keys [parts] p :path} (get @uploads (get q "uploadId"))
                        listed (for [[_ n e c] (re-seq #"<Part><PartNumber>(\d+)</PartNumber><ETag>([^<]*)</ETag><ChecksumSHA256>([^<]*)</ChecksumSHA256></Part>" (String. body "UTF-8"))]
                                 [(parse-long n) (str/replace e "&quot;" "\"") c])]
                    (if (and p (seq listed) (every? (fn [[n e c]] (and (= e (:etag (parts n))) (= c (:checksum (parts n))))) listed))
                      (let [bs (map #(:body (parts (first %))) listed)
                            whole (byte-array (mapcat seq bs))
                            composite (str (b64-sha (byte-array (mapcat #(seq (.decode (Base64/getDecoder) ^String (nth % 2))) listed))) "-" (count listed))]
                        (swap! objects assoc p {:body whole :checksum composite})
                        (swap! uploads dissoc (get q "uploadId"))
                        [200 (xml "<CompleteMultipartUploadResult></CompleteMultipartUploadResult>")])
                      [200 (xml "<Error><Code>InvalidPart</Code></Error>")]))
                  (and (= "DELETE" method) (get q "uploadId")) (do (swap! uploads dissoc (get q "uploadId")) [204 nil])
                  (and (= "PUT" method) (.getFirst hs "x-amz-copy-source"))
                  (let [src (.getFirst hs "x-amz-copy-source") o (get @objects src)]
                    (cond (nil? o) [404 (xml "<Error><Code>NoSuchKey</Code></Error>")]
                          ;; S3: a copy onto itself must change something (metadata, …)
                          (and (= src path) (not= "REPLACE" (.getFirst hs "x-amz-metadata-directive"))) [400 (xml "<Error><Code>InvalidRequest</Code></Error>")]
                          ;; S3: «With a copy command, the checksum of the object is a direct checksum of the full object»;
                          ;; with no algorithm named, the source's checksum is copied (a multipart one stays composite)
                          :else (do (swap! objects assoc path {:body (:body o) :checksum (if (= "SHA256" (.getFirst hs "x-amz-checksum-algorithm")) (b64-sha (:body o)) (:checksum o))})
                                    (swap! requests conj {:method "COPY" :from src :to path})
                                    [200 (xml "<CopyObjectResult></CopyObjectResult>")])))
                  (= "PUT" method)
                  (if (and claimed (not= claimed (b64-sha body)))
                    [400 (xml "<Error><Code>BadDigest</Code></Error>")]
                    (do (swap! objects assoc path {:body body :checksum claimed}) [200 nil]))
                  (and (= "DELETE" method) @refuse-delete) [500 (xml "<Error><Code>InternalError</Code></Error>")]
                  (= "DELETE" method) (do (swap! objects dissoc path) [204 nil])
                  (not (contains? @objects path)) [404 nil]
                  (= "HEAD" method) (let [o (get @objects path)]
                                      [200 nil (cond-> {"Content-Length" (str (alength ^bytes (:body o)))}
                                                 (and (:checksum o) (= "ENABLED" (.getFirst hs "x-amz-checksum-mode"))) (assoc "x-amz-checksum-sha256" (:checksum o)))])
                  :else (let [b ^bytes (:body (get @objects path))
                              [_ from to] (re-find #"bytes=(\d+)-(\d+)" (str (.getFirst hs "Range")))]
                          (if from
                            [206 (java.util.Arrays/copyOfRange b (int (parse-long from)) (int (min (alength b) (inc (parse-long to)))))]
                            [200 b (when-let [t (get q "response-content-type")]
                                     {"Content-Type" t "Content-Disposition" (get q "response-content-disposition")})])))]
            (doseq [[k v] headers] (.set (.getResponseHeaders ex) k v))
            (cond (= "HEAD" method) (do (.sendResponseHeaders ex st -1) (.close ex))
                  (and out (pos? (alength ^bytes out))) (do (.sendResponseHeaders ex st (alength ^bytes out)) (with-open [o (.getResponseBody ex)] (.write o ^bytes out)))
                  :else (do (.sendResponseHeaders ex st -1) (.close ex)))))))
    (.start srv)
    {:srv srv :objects objects :uploads uploads :requests requests :refuse-delete refuse-delete}))

(defn- send-to
  "What the BROWSER does with a presigned request {:url :headers}: `method`
   with those headers and `body` → [status headers]."
  [method {:keys [url headers]} ^bytes body]
  (let [r (.send (java.net.http.HttpClient/newHttpClient)
                 ;; content-length is the body's own, as a browser sends it (never set by hand)
                 (.build (reduce (fn [^java.net.http.HttpRequest$Builder b [k v]] (if (= "content-length" k) b (.header b k v)))
                                 (.method (java.net.http.HttpRequest/newBuilder (URI. url)) method
                                          (if body (java.net.http.HttpRequest$BodyPublishers/ofByteArray body) (java.net.http.HttpRequest$BodyPublishers/noBody)))
                                 headers))
                 (java.net.http.HttpResponse$BodyHandlers/ofByteArray))]
    [(.statusCode r) (.headers r) (.body r)]))

(def ^:private s3-env {"AWS_ACCESS_KEY_ID" "test-key" "AWS_SECRET_ACCESS_KEY" "test-secret" "AWS_SESSION_TOKEN" "tok"})

(defmacro ^:private with-fake-s3 [[fake st] & body]
  `(let [f# (fake-s3)
         ~fake f#
         ~st (files/->S3Store "bucket" "my originals+x/" "eu-central-1" (str "http://127.0.0.1:" (.getPort (.getAddress ^HttpServer (:srv f#)))) "kms-key-1")]
     (try (binding [aws/*env* s3-env]
            (with-redefs [files/store (constantly ~st)] ~@body))
          (finally (.stop ^HttpServer (:srv f#) 0)))))

(deftest the-server-writes-the-bucket-signed
  (with-fake-s3 [{:keys [objects requests refuse-delete]} st]
    (let [b (utf8 (str "Кредитная политика " (random-uuid)))
          r (files/put! b vera "policy.md")
          again (files/put! b anna "policy.md")
          path (str "/bucket/my%20originals%2Bx/" (:key r))]
      (is (= r again))
      (is (= [path] (keys @objects)) "path-style under its prefix — each segment encoded as S3 signs it —, stored ONCE")
      (is (= 2 (count (filter #(= "PUT" (:method %)) @requests))) "the second put PUT again: content-addressed, idempotent")
      (is (not-any? #(= "HEAD" (:method %)) @requests) "no HEAD first: nobody learns what was here")
      (is (every? :ok @requests) "every request signed as SigV4 says")
      (let [put (first (filter #(= "PUT" (:method %)) @requests))]
        (is (= "aws:kms" (:sse put))) (is (= "kms-key-1" (:kms put)))
        (is (some #{"x-amz-security-token"} (:signed put))))
      (is (= (String. b "UTF-8") (files/text-of (:key r))) "read back with GET")
      (is (nil? (files/open st "sha256/none")) "absent: nil")
      (files/hold! (:sha256 r) "urn:test:files:s3" "n" vera)
      (files/hold! (:sha256 r) "urn:test:files:s3" "n" anna)
      (reset! refuse-delete true)
      (files/let-go! "urn:test:files:s3")
      (is (some? (files/row-of (:key r))) "the bucket refused the DELETE: the row kept")
      (reset! refuse-delete false)
      (files/sweep!)
      (is (nil? (files/row-of (:key r))))
      (is (empty? @objects) "the next sweep: DELETEd from the bucket")))
  (testing "a wrong secret: the fake refuses, the store says so"
    (with-fake-s3 [_ st]
      (binding [aws/*env* (assoc s3-env "AWS_SECRET_ACCESS_KEY" "wrong")]
        (is (thrown? Exception (files/exists? st "sha256/x")))))))

(deftest the-browser-uploads-straight-to-the-bucket
  (with-fake-s3 [{:keys [objects uploads requests]} st]
    (testing "a small file: ONE presigned PUT, its checksum signed — S3 refuses other bytes"
      (let [b (utf8 (str "# Политика\nТермин: Залог " (random-uuid)))
            [s0 {:keys [upload put]}] (files/api vera {:op "start" :size (alength b) :name "policy.md" :sha256 (sha b)})]
        (is (= 200 s0))
        (is (re-find #"X-Amz-Signature=[0-9a-f]{64}" (:url put)) "presigned")
        (is (re-find #"X-Amz-Expires=900" (:url put)) "for 15 minutes")
        (is (= (b64-sha b) (get (:headers put) "x-amz-checksum-sha256")))
        (is (= (str (alength b)) (get (:headers put) "content-length")) "its length signed")
        (is (re-find #"/incoming/up-" (:url put)) "to incoming/, never to its key")
        (is (= 400 (first (send-to "PUT" put (byte-array (alength b) (byte 65))))) "other bytes of its length: BadDigest")
        (is (= 403 (first (send-to "PUT" put (byte-array (* 2 (alength b)) (byte 65))))) "more bytes: the signed length refuses them")
        (is (= 403 (first (send-to "PUT" (assoc-in put [:headers "x-amz-checksum-sha256"] (b64-sha (utf8 "x"))) (utf8 "x"))))
            "its checksum header changed: the signature fails")
        (is (= 409 (first (files/api vera {:op "finish" :upload upload :sha256 (sha b)}))) "nothing in the bucket yet: not finished")
        (is (= 200 (first (send-to "PUT" put b))))
        (is (not-any? #(str/includes? % "sha256/") (keys @objects)) "nothing under its key before finish")
        (let [[st1 r] (files/api vera {:op "finish" :upload upload :sha256 (sha b)})]
          (is (= 200 st1))
          (is (= {:key (str "sha256/" (sha b)) :sha256 (sha b) :type "text/markdown" :size (alength b)} r) "its type sniffed by a Range GET")
          (is (files/brought? (sha b) vera))
          (is (not-any? #(str/includes? % "incoming") (keys @objects)) "the incoming object deleted")
          (testing "the same bytes again: NO «already stored» — they are sent, checked; only the copy to the key is skipped"
            (let [copies #(count (filter (fn [r] (and (= "COPY" (:method r)) (str/includes? (:to r) "/sha256/"))) @requests))
                  before (copies)
                  [s2 {up2 :upload put2 :put}] (files/api anna {:op "start" :size (alength b) :sha256 (sha b)})]
              (is (= 200 s2)) (is put2)
              (is (= 409 (first (files/api anna {:op "finish" :upload up2 :sha256 (sha b)}))) "its key exists, but finish never answers from that")
              (is (= 200 (first (send-to "PUT" put2 b))))
              (is (= r (second (files/api anna {:op "finish" :upload up2 :sha256 (sha b)}))))
              (is (= before (copies)) "stored already: no second copy")
              (is (files/brought? (sha b) anna))))
          (testing "a download: a short-lived presigned GET, S3 naming the type and disposition"
            (let [url (files/download-url (files/row-of (:key r)) "text/plain; charset=utf-8" "attachment")
                  [gs gh gb] (send-to "GET" {:url url :headers {}} nil)]
              (is (= 200 gs))
              (is (= (String. b "UTF-8") (String. ^bytes gb "UTF-8")))
              (is (= "attachment" (.orElse (.firstValue gh "content-disposition") nil)))
              (is (= "text/plain; charset=utf-8" (.orElse (.firstValue gh "content-type") nil))))))))
    (testing "a large one: a multipart upload, each part presigned with its checksum, finished by the server"
      (with-redefs [files/single-max 10 files/s3-part-bytes (constantly 10)]
        (let [b (utf8 (str "Архив " (random-uuid) " — большой файл"))
              parts (vec (map byte-array (partition-all 10 (seq b))))
              [s0 {:keys [upload multipart part-bytes] n :parts}] (files/api vera {:op "start" :size (alength b) :name "archive.md" :sha256 (sha b)})]
          (is (= 200 s0)) (is multipart) (is (= 10 part-bytes)) (is (= (count parts) n))
          (is (= 1 (count @uploads)) "CreateMultipartUpload")
          (is (= 400 (first (files/api vera {:op "urls" :upload upload :from 1 :checksums ["nope"]}))))
          (let [[_ {urls :parts}] (files/api vera {:op "urls" :upload upload :from 1 :checksums (mapv b64-sha parts)})
                _ (is (= 400 (first (send-to "PUT" (first urls) (utf8 "0123456789")))) "a part's bytes not its checksum: refused")
                etags (vec (for [[u p] (map vector urls parts)]
                             (let [[ps ph] (send-to "PUT" u p)] (is (= 200 ps)) (.orElse (.firstValue ph "etag") nil))))
                [st1 r] (files/api vera {:op "finish" :upload upload :sha256 (sha b) :etags etags})]
            (is (= 200 st1) (pr-str r))
            (is (= (sha b) (:sha256 r)))
            (is (= (seq b) (seq (:body (get @objects (str "/bucket/my%20originals%2Bx/sha256/" (sha b))))))) "completed, checked whole, copied to its key")
            (is (not-any? #(str/includes? % "incoming") (keys @objects)) "the incoming object deleted")
            (is (empty? @uploads)))))
    (testing "parts whose bytes are not the stated SHA-256: refused at finish, nothing recorded"
      (with-redefs [files/single-max 10 files/s3-part-bytes (constantly 10)]
        (let [b (utf8 (str "Подмена " (random-uuid) " ........"))
              claimed (sha (utf8 "something else entirely"))
              parts (vec (map byte-array (partition-all 10 (seq b))))
              [_ {:keys [upload]}] (files/api vera {:op "start" :size (alength b) :sha256 claimed})
              [_ {urls :parts}] (files/api vera {:op "urls" :upload upload :from 1 :checksums (mapv b64-sha parts)})
              etags (vec (for [[u p] (map vector urls parts)] (.orElse (.firstValue (second (send-to "PUT" u p)) "etag") nil)))]
          (is (= 409 (first (files/api vera {:op "finish" :upload upload :sha256 claimed :etags etags}))))
          (is (nil? (files/row-of (str "sha256/" claimed))))
          (is (not-any? #(str/includes? % "incoming") (keys @objects)) "the incoming object deleted"))))
    (testing "abort of a small one: its incoming object deleted"
      (let [b (utf8 (str "Брошено " (random-uuid)))
            [_ {:keys [upload put]}] (files/api vera {:op "start" :size (alength b) :sha256 (sha b)})]
        (send-to "PUT" put b)
        (is (some #(str/includes? % upload) (keys @objects)))
        (is (= 200 (first (files/api vera {:op "abort" :upload upload}))))
        (is (not-any? #(str/includes? % upload) (keys @objects)))))
    (testing "the sweep's stale row: its incoming object deleted too"
      (let [b (utf8 (str "Забыто мелкое " (random-uuid)))
            [_ {:keys [upload put]}] (files/api vera {:op "start" :size (alength b) :sha256 (sha b)})]
        (send-to "PUT" put b)
        (proj/exec! @graphs/db "UPDATE uploads SET at=0 WHERE id=?" upload)
        (files/sweep!)
        (is (not-any? #(str/includes? % upload) (keys @objects)))))
    (testing "a bucket's file at most 5 GB (CopyObject's limit), whatever [:files :max-mb] says"
      (let [orig config/get-in-config]
        (with-redefs [config/get-in-config (fn [p] (if (= p [:files :max-mb]) 10240 (orig p)))]
          (is (= 413 (first (files/api vera {:op "start" :size (* 6 1024 1024 1024) :sha256 (apply str (repeat 64 "a"))})))))))
    (testing "abort: AbortMultipartUpload"
      (with-redefs [files/single-max 10 files/s3-part-bytes (constantly 10)]
        (let [b (utf8 (str "Отмена " (random-uuid) " ........"))
              [_ {:keys [upload]}] (files/api vera {:op "start" :size (alength b) :sha256 (sha b)})]
          (is (= 1 (count @uploads)))
          (is (= 200 (first (files/api vera {:op "abort" :upload upload}))))
          (is (empty? @uploads)))))
    (testing "the sweep aborts multipart uploads a day old — ours, and those only the bucket lists"
      (with-redefs [files/single-max 10 files/s3-part-bytes (constantly 10)]
        (let [b (utf8 (str "Забыто " (random-uuid) " ........"))
              [_ {:keys [upload]}] (files/api vera {:op "start" :size (alength b) :sha256 (sha b)})]
          (proj/exec! @graphs/db "UPDATE uploads SET at=0 WHERE id=?" upload)
          (swap! uploads assoc "mp-orphan" {:path "/bucket/my%20originals%2Bx/incoming/up-orphan" :parts {} :at 0})
          (files/sweep!)
          (is (empty? @uploads))
          (is (zero? (n-rows "SELECT count(*) FROM uploads WHERE id=?" upload))))))
    (testing "an expired presigned request: refused"
      (let [{:keys [url]} (with-redefs [aws/amz-date (constantly "20200101T000000Z")] (files/presigned st "GET" "sha256/x" {} {}))]
        (is (= 403 (first (send-to "GET" {:url url :headers {}} nil))))))
    (is (every? :ok (remove #(or (= "COPY" (:method %)) (and (not (:ok %)) (or (:presigned %) (= "PUT" (:method %))))) @requests)) "the server's own requests all signed")))

(deftest role-keys-outlive-a-failed-refresh-and-a-failure-is-not-asked-again-at-once
  (let [t (System/currentTimeMillis)
        keys {:access-key "role-key" :secret-key "role-secret" :token "tok" :expires (+ t 120000)}]
    (reset! @#'aws/cached keys)
    (reset! @#'aws/failed-at 0)
    (binding [aws/*env* {"AWS_CONTAINER_CREDENTIALS_FULL_URI" "http://127.0.0.1:1/credentials"}]
      (is (= keys (aws/credentials)) "inside the refresh window, the refetch failed: the cached keys, still valid")
      (is (pos? @@#'aws/failed-at) "the failure noted")
      (let [t0 (System/nanoTime)]
        (is (= keys (aws/credentials)))
        (is (< (- (System/nanoTime) t0) 5000000) "not asked again for a while: no wait"))
      (reset! @#'aws/cached (assoc keys :expires (- t 1)))
      (is (nil? (aws/credentials)) "expired and no fetch: none"))
    (reset! @#'aws/cached nil)
    (reset! @#'aws/failed-at 0)))


(deftest the-servers-own-bounds-hold-however-many-browsers
  (let [orig config/get-in-config
        open (ffirst (proj/rows @graphs/db "SELECT count(*) FROM uploads"))]
    (with-redefs [config/get-in-config (fn [p] (case p [:files :uploads-max] (inc open) (orig p)))]
      (let [[s1 {u :upload}] (files/api {:id "a-x" :browser (str (random-uuid))} {:op "start" :size 10})]
        (is (= 200 s1))
        (is (= 429 (first (files/api {:id "a-x" :browser (str (random-uuid))} {:op "start" :size 10}))) "another made-up browser: the server's count holds")
        (files/api {:id "a-x" :browser "?"} {:op "abort" :upload u})))
    (with-redefs [config/get-in-config (fn [p] (case p [:files :pending-mb] 1 (orig p)))]
      (is (= 429 (first (files/api {:id "a-y" :browser (str (random-uuid))} {:op "start" :size (* 2 1024 1024)}))) "the bytes they state, server-wide"))))

(deftest finished-uploads-count-until-something-takes-them
  ;; a finished upload stays a day through its hold: a loop of them filled the disk, counted against nothing
  (let [orig config/get-in-config
        who {:id (str "a-loop-" (random-uuid))}
        start #(first (files/api % {:op "start" :size 10}))
        big #(byte-array (* 1024 1024) (byte %))]
    (with-redefs [config/get-in-config (fn [p] (if (= p [:files :max-mb]) 1 (orig p)))]
      (let [{h :sha256} (files/put! (big 1) who "1.bin")]
        (files/put! (big 2) who "2.bin")
        (is (= 429 (start who)) "two of the largest finished, taken by nothing: no third")
        (is (= 200 (start {:id (str "a-other-" (random-uuid))})) "someone else's own count")
        (files/hold! h "urn:test:files:loop" "n" who)
        (is (= 200 (start who)) "one read by a session: it counts no more")
        (files/let-go! "urn:test:files:loop")))
    (testing "tiny ones too, each as 1 MB"
      (let [who {:id (str "a-tiny-" (random-uuid))}]
        (with-redefs [config/get-in-config (fn [p] (if (= p [:files :max-mb]) 1 (orig p)))]
          (dotimes [i 2] (files/put! (utf8 (str i (random-uuid))) who))
          (is (= 429 (start who))))))
    (testing "server-wide, whoever brought them"
      (let [held (n-rows "SELECT count(*) FROM file_holds h JOIN files f ON f.sha256=h.sha256 WHERE holder LIKE 'upload:%'")]
        (with-redefs [config/get-in-config (fn [p] (if (= p [:files :pending-mb]) held (orig p)))]
          (is (= 429 (start {:id "a-z" :browser (str (random-uuid))}))))))))

(deftest an-upload-needs-a-graph-to-read-it-into
  (seed-home!)
  (let [cfg (-> @config/current (assoc-in [:auth :trust-headers] true) (assoc-in [:auth :new-graph-access] :viewer))
        start (fn [login roles] (first (call {:op "start" :size 10} {"LORETILE_USER" login "LORETILE_ROLES" roles})))]
    (with-redefs [config/get-in-config (fn [p] (get-in cfg p))
                  ;; the groups alone: other tests give «*» graphs to edit in the same database
                  access/principals (fn [who] (mapv #(str "group:" %) (:roles who)))]
      (access/grant! home "group:files-editors" :editor "test")
      (access/grant! home "group:files-viewers" :viewer "test")
      (is (= 403 (start "eve@x.de" "files-nobody")) "no role on any graph")
      (is (= 403 (start "rita@x.de" "files-viewers")) "a viewer reads nothing into a graph")
      (is (= 200 (start "ed@x.de" "files-editors")))
      (is (= 200 (start "root@x.de" "admin"))))))

(deftest finishes-whose-ids-and-shas-cross-never-deadlock
  (let [n 24
        results (doall (for [i (range n)]
                         (future (let [who {:id (str "a-many-" i)} b (utf8 (str "Параллельно " (mod i 3)))   ; three shas, 24 uploads
                                       [_ {u :upload}] (files/api who {:op "start" :size (alength b)})]
                                   (files/api who {:op "part" :upload u :index 0 :data (b64 b)})
                                   (first (files/api who {:op "finish" :upload u :sha256 (sha b)}))))))
        sweeper (future (dotimes [_ 5] (files/sweep!)))]
    (is (= (repeat n 200) (map #(deref % 20000 :deadlocked) results)))
    (is (not= :deadlocked (deref sweeper 20000 :deadlocked)))))

(deftest small-things
  (testing "canonical-query sorts by the encoded name, then the value"
    (is (= "a=2&a-b=1" (aws/canonical-query {"a-b" "1" "a" "2"})))
    (is (= "k=1&k%20x=2" (aws/canonical-query {"k x" "2" "k" "1"}))))
  (testing "max-text-bytes never overflows an int"
    (let [orig config/get-in-config]
      (with-redefs [config/get-in-config (fn [p] (if (= p [:files :max-text-mb]) 100000 (orig p)))]
        (is (< (files/max-text-bytes) Integer/MAX_VALUE)))))
  (testing "a let-go whose hold delete failed is done again by the sweep"
    (let [{h :sha256 k :key} (files/put! (utf8 (str "Повтор " (random-uuid))) vera "r.txt")
          g "urn:test:files:retry"
          orig proj/exec!]
      (files/hold! h g "n" vera)
      (with-redefs [proj/exec! (fn [d sql & ps] (if (str/starts-with? sql "DELETE FROM file_holds WHERE holder=?") (throw (ex-info "db busy" {})) (apply orig d sql ps)))]
        (is (thrown? Exception (files/let-go! g))))
      (is (some? (files/row-of k)) "still held")
      (files/sweep!)
      (is (nil? (files/row-of k)) "the sweep let go")))
  (testing "holds of a graph deleted for good are swept (a let-go lost with a restart)"
    (let [t (System/currentTimeMillis)
          gid (str "urn:test:files:lost-" (random-uuid))
          {h :sha256 k :key} (files/put! (utf8 (str "Потеряно " (random-uuid))) vera "l.txt")]
      (graphs/append! gid [{:ev/id (str gid "-1") :ev/ns gid :ev/actor "a-vera" :ev/ts t :ev/recorded t :ev/type :change
                            :ops [[:graph-set {:ontology fold/learning-model-id :title "Л"}]]}] nil)
      (graphs/delete! gid)
      (proj/exec! @graphs/db "INSERT INTO file_holds (sha256, holder, node, at) VALUES (?,?,'',?)" h gid t)
      (proj/exec! @graphs/db "DELETE FROM file_holds WHERE holder LIKE 'upload:%' AND sha256=?" h)
      (files/sweep!)
      (is (nil? (files/row-of k))))))
