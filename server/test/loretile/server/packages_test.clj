(ns loretile.server.packages-test
  "Add-ons carry their own graphs (loretile.server.packages, wiki/Flow.md § 14):
   a fake add-on serves GET /packages — a pack, an ontology including it, a
   data graph on that with its filters and tiles, and a course — and the core
   fetches, verifies and seeds them read-only; again unchanged: nothing; a
   changed log replaces; a bad hash, an unmet requirement or an id the core
   ships is refused; an add-on down at start is seeded when it first answers;
   removed, what it seeded stays, its courses and tiles gone. Without any
   add-on nothing of Flow's is on the server. MEDIA: a package's pictures
   fetched, verified, kept and served same-origin; refused on a bad hash,
   type or size; gone with the add-on."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.schema :as schema]
            [loretile.server.config :as config]
            [loretile.server.demos :as demos]
            [loretile.server.graphs :as graphs]
            [loretile.server.home :as home]
            [loretile.server.main :as main]
            [loretile.server.packages :as packages]
            [loretile.server.scenes :as scenes]
            [loretile.server.versions :as versions])
  (:import (com.sun.net.httpserver HttpHandler HttpServer)
           (java.net InetSocketAddress ServerSocket)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-packages" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def P (schema/pack-id "addon-test"))
(def M (schema/demo-id "addon-test-model"))
(def D (schema/demo-id "addon-test"))
(def C (schema/demo-id "addon-test-course"))

(defn- ev [id & ops] (pr-str {:ev/id id :ev/ns "demo" :ev/actor "demo-author" :ev/ts 1757000000000 :ev/type :change :ops (vec ops)}))
(defn- text [& lines] (str ";; a test add-on's package\n" (str/join "\n" lines) "\n"))

(defn- pack-log [version]
  (text (ev "pa-0" [:graph-set {:ontology "ontology" :title "Addon test" :prefix "at" :pack-version version}]
            [:graph-set {:includes ["urn:loretile:pack:core:1.1.0"]}])
        (ev "pa-1" [:node-set "Widget" {:title (str "Widget " version)}])))
(def model-log (text (ev "am-0" [:graph-set {:ontology "ontology" :title "Addon model"}] [:graph-set {:includes [(str P ":1.0.0")]}])
                     (ev "am-1" [:node-set "Gadget" {:title "Gadget"}])))
(def data-log (text (ev "ad-0" [:graph-set {:ontology M :title "Addon data"}])
                    (ev "ad-1" [:node-set "g1" {:title "G1" :kind :Gadget :status :accepted}]
                        [:node-set "g2" {:title "G2" :kind :Gadget :status :accepted}])))
(def course-log (text (ev "ac-0" [:graph-set {:ontology "urn:loretile:demo:learning-model" :title "Addon course"}])
                      (ev "ac-1" [:node-set "t1" {:title "Topic one" :definition "The first thing." :kind :Concept :status :accepted :locale "en"}])
                      (ev "ac-2" [:node-set "addon-course" {:order :requires :title "Working with the add-on" :targets [["t1" :apprentice]] :locale "en" :is :course}])))

(defn- sha [^String s]
  (format "%064x" (BigInteger. 1 (.digest (java.security.MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8")))))

(defn- pkg [id version log & {:as more}]
  (merge {:id id :version version :sha256 (sha log) :log log} more))

(defn- packages [pack-version]
  [(pkg P pack-version (pack-log pack-version) :requires ["urn:loretile:pack:core:1.1.0"])
   (pkg M "1" model-log :requires [P]
        :filters "{:id \"gadgets\" :title {:en \"Gadgets\" :ru \"Гаджеты\" :de \"Gadgets\"} :text \"n:Gadget\"}\n"
        :tiles "{:id \"all-gadgets\" :title {:en \"All gadgets\" :ru \"Все гаджеты\" :de \"Alle Gadgets\"} :query \"MATCH (n:Gadget) RETURN n ORDER BY n.title\" :display \"list\"}\n")
   (pkg D "1" data-log :requires [M])
   (pkg C "1" course-log :requires ["urn:loretile:demo:learning-model"])])

(defn- fake-addon
  "A server answering GET /packages with @served (nil → 404), the token kept in `seen`."
  [port served seen]
  (let [s (HttpServer/create (InetSocketAddress. "127.0.0.1" (int port)) 0)]
    (.createContext s "/packages"
                    (reify HttpHandler
                      (handle [_ ex]
                        (swap! seen conj [(.getRawQuery (.getRequestURI ex)) (.getFirst (.getRequestHeaders ex) "Authorization")])
                        (let [b @served out (.getBytes (json/write-str {:packages (or b [])}) "UTF-8")]
                          (.sendResponseHeaders ex (if b 200 404) (if b (alength out) -1))
                          (with-open [o (.getResponseBody ex)] (when b (.write o out)))))))
    (.start s)
    s))

(defn- free-port [] (with-open [s (ServerSocket. 0)] (.getLocalPort s)))
(defn- forget! [] (reset! @#'packages/answered {}))
(defn- addon! [port] (swap! config/current assoc :addons {"testaddon" {:url (str "http://127.0.0.1:" port) :token "tok-a"}}))
(defn- listed [id] (some #(when (= id (:id %)) %) (packages/listed (graphs/list-graphs))))

(deftest an-addons-packages-are-fetched-verified-and-seeded
  (let [was @config/current
        port (free-port)
        served (atom (packages "1.0.0"))
        seen (atom [])]
    (swap! config/current #(-> % (assoc-in [:app :demos] true) (assoc-in [:app :demos-locale] "ru")
                                 (assoc-in [:server :public-dir] "../public") (dissoc :addons)))
    (try
      (demos/seed!)
      (testing "no add-on: nothing of an add-on's, nothing of Flow's"
        (forget!)
        (is (= [] (packages/seed-all!)))
        (is (not-any? graphs/exists? [P M D C (schema/pack-id "flow") (schema/demo-id "lending") (schema/demo-id "lending-model")])))
      (testing "configured but down at start: nothing yet, asked again"
        (addon! port)
        (is (= [] (packages/seed-all!)))
        (is (not (graphs/exists? P))))
      (let [s (fake-addon port served seen)]
        (try
          (testing "it answers: every package verified and seeded, dependencies first"
            (is (= [P M D C] (packages/seed-all!)))
            (is (= ["locale=ru" "Bearer tok-a"] (last @seen)) "asked in the demos' locale, with its token")
            (is (every? graphs/demo? [P M D C]) "read-only, like a shipped graph")
            (is (= "1.0.0" (:version (first (versions/versions P)))) "the pack's version published at seed")
            (is (= [(str P ":1.0.0")] (map :urn (get-in (graphs/heads M) [:graph :includes]))) "the include intent expanded")
            (is (= M (get-in (:kg (graphs/kg-of D)) [:ontology :graph])) "the data graph on its ontology")
            (is (= ["n:Gadget"] (keep #(when (= "addon-test-model.gadgets" (:id %)) (:text %)) (scenes/filters D))) "its filters seeded")
            (is (= ["addon-test-model.all-gadgets"] (map :id (get (home/shipped) M))) "its tiles shipped")
            (is (= ["Working with the add-on"] (map :title (:courses (listed C)))) "its course in the catalog"))
          (testing "asked again (a restart): unchanged, nothing written"
            (forget!)
            (is (= [] (packages/seed-all!))))
          (testing "a changed version replaces it — and what is on it"
            (reset! served (packages "1.1.0"))
            (forget!)
            (is (= [P M D] (packages/seed-all!)))
            (is (= "Widget 1.1.0" (get-in (:kg (graphs/kg-of P)) [:concepts "Widget" :title])))
            (is (= ["1.1.0" "1.0.0"] (mapv :version (versions/versions P)))))
          (testing "a bad hash, an unmet requirement, an id the core ships: refused"
            (reset! served [(assoc (pkg (schema/demo-id "addon-bad") "1" data-log) :sha256 (sha "something else"))
                            (pkg (schema/demo-id "addon-needy") "1" data-log :requires ["urn:loretile:pack:nothing:1.0.0"])
                            (pkg (schema/demo-id "platform") "1" data-log)
                            (pkg "urn:acme:not-shipped" "1" data-log)])
            (forget!)
            (is (= [] (packages/seed-all!)))
            (is (not-any? graphs/exists? [(schema/demo-id "addon-bad") (schema/demo-id "addon-needy") "urn:acme:not-shipped"]))
            (is (not= "Addon data" (get-in (graphs/heads (schema/demo-id "platform")) [:graph :title])) "the core's own untouched"))
          (finally (.stop s 0))))
      (testing "the add-on removed: its graphs stay, untouched; its course and tiles gone"
        (swap! config/current dissoc :addons)
        (forget!)
        (let [before (graphs/head P)]
          (is (= [] (packages/seed-all!)))
          (is (every? graphs/exists? [P M D C]))
          (is (= before (graphs/head P))))
        (is (some? (listed C)) "the graph listed")
        (is (nil? (:courses (listed C))) "its course not offered")
        (is (nil? (get (home/shipped) M)) "its tiles not offered"))
      (finally (forget!) (reset! config/current was)))))

(deftest a-version-refused-once-is-published-by-the-next-seed
  ;; the tester's box: an older core's semver check refused a pack's version though its graph
  ;; was written; the next start found the graph unchanged and never tried again, so whatever
  ;; required that version was refused for good (2026-12-23)
  (let [id (schema/pack-id "addon-retry")
        log (text (ev "pr-0" [:graph-set {:ontology "ontology" :title "Retry pack" :prefix "rp" :pack-version "1.0.0"}]
                      [:graph-set {:includes ["urn:loretile:pack:core:1.1.0"]}])
                  (ev "pr-1" [:node-set "Thing" {:title "Thing"}]))
        urn (str id ":1.0.0")]
    (with-redefs [versions/publish! (fn [& _] [409 {:text "refused (simulated older core)"}])]
      (is (= id (demos/seed-log! id log false "addon:retry:")) "the graph is written")
      (is (nil? (versions/version {:urn urn})) "its version is not published"))
    (is (nil? (demos/seed-log! id log false "addon:retry:")) "the next seed writes nothing: the graph is unchanged")
    (is (some? (versions/version {:urn urn})) "but it publishes the version refused before")))

;; --- media ------------------------------------------------------------------------------

(def png (byte-array (concat [0x89 0x50 0x4E 0x47 0x0D 0x0A 0x1A 0x0A] (range 100))))
(def webp (byte-array (concat (map int "RIFF") [40 0 0 0] (map int "WEBPVP8 ") (range 28))))

(defn- bsha [^bytes b] (format "%064x" (BigInteger. 1 (.digest (java.security.MessageDigest/getInstance "SHA-256") b))))
(defn- entry [path type ^bytes b & {:as more}] (merge {:path path :type type :bytes (alength b) :sha256 (bsha b)} more))

(defn- media-addon
  "GET /packages → @served; GET /media/<path> → (@files path)."
  [port served files]
  (let [s (HttpServer/create (InetSocketAddress. "127.0.0.1" (int port)) 0)
        send (fn [ex st ^bytes out] (.sendResponseHeaders ex st (if out (alength out) -1)) (with-open [o (.getResponseBody ex)] (when out (.write o out))))]
    (.createContext s "/packages" (reify HttpHandler (handle [_ ex] (send ex 200 (.getBytes (json/write-str {:packages @served}) "UTF-8")))))
    (.createContext s "/media/" (reify HttpHandler
                                  (handle [_ ex] (if-let [b (@files (subs (.getPath (.getRequestURI ex)) (count "/media/")))]
                                                   (send ex 200 b) (send ex 404 nil)))))
    (.start s)
    s))

(defn- http-get [url]
  (let [r (.send (java.net.http.HttpClient/newHttpClient) (.build (java.net.http.HttpRequest/newBuilder (java.net.URI. url)))
                 (java.net.http.HttpResponse$BodyHandlers/ofByteArray))]
    [(.statusCode r) (.orElse (.firstValue (.headers r) "content-type") nil) (.body r)]))

(deftest an-addons-media-is-verified-kept-and-served
  (let [was @config/current
        port (free-port) web (free-port)
        cid (schema/demo-id "addon-media-course")
        log (text (ev "mc-0" [:graph-set {:ontology "urn:loretile:demo:learning-model" :title "Media course"}]))
        files (atom {"shots/start.webp" webp "a.png" png "bad-hash.png" png "liar.webp" png "big.png" png})
        good [(entry "shots/start.webp" "image/webp" webp) (entry "a.png" "image/png" png)]
        served (atom [(pkg cid "1" log :requires ["urn:loretile:demo:learning-model"]
                           :media (into good [(assoc (entry "bad-hash.png" "image/png" png) :sha256 (bsha webp))
                                              (entry "liar.webp" "image/webp" png)          ; png bytes called webp
                                              (entry "script.svg" "image/svg+xml" png)      ; not a type it takes
                                              (entry "../escape.png" "image/png" png)       ; not a plain path
                                              (entry "big.png" "image/png" png :bytes (* 9 1024 1024))]))])]
    (swap! config/current #(-> % (assoc-in [:app :demos] true) (assoc-in [:server :public-dir] "../public")
                                 (assoc-in [:server :port] web)
                                 (assoc :addons {"media" {:url (str "http://127.0.0.1:" port) :token "tok-m"}})))
    (let [a (media-addon port served files) srv (main/start!)
          at (fn [p] (http-get (str "http://127.0.0.1:" web "/addon-media/media/" p)))]
      (try
        (demos/seed!)
        (forget!)
        (packages/seed-all!)
        (testing "the verified ones kept and served same-origin, with their type"
          (let [[st ct b] (at "shots/start.webp")] (is (= [200 "image/webp"] [st ct])) (is (= (seq webp) (seq b))))
          (is (= [200 "image/png"] (take 2 (at "a.png")))))
        (testing "a bad hash, a type its bytes are not, a type it does not take, a path out, too large: refused"
          (doseq [p ["bad-hash.png" "liar.webp" "script.svg" "../escape.png" "big.png"]]
            (is (= 404 (first (at p))) p))
          (is (not (.exists (java.io.File. (packages/media-root) "escape.png")))))
        (testing "a file the package no longer lists is gone"
          (swap! served (fn [ps] [(assoc (first ps) :media [(first good)])]))
          (forget!)
          (packages/seed-all!)
          (is (= 200 (first (at "shots/start.webp"))))
          (is (= 404 (first (at "a.png")))))
        (testing "the add-on removed: its media gone, from the door and the disk"
          (swap! config/current dissoc :addons)
          (is (= 404 (first (at "shots/start.webp"))))
          (packages/seed-all!)
          (is (not (.exists (java.io.File. (packages/media-root) "media")))))
        (finally (.stop a 0) (.stop srv 0) (forget!) (reset! config/current was))))))
