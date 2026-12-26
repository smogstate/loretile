(ns loretile.server.vault-test
  "Personal values in the vault (wiki/Flow.md § 2.5, E14; loretile.server.vault):
   a `personal: true` field's value never enters the event log nor the
   projection — the write path stores it encrypted in the vault and writes
   its reference; reads resolve it, an exact value finds its node by HMAC, a
   value is erased (or kept for its retention), purged past it, and a write
   with no key is refused. Exports and copies carry references. And a record
   type (E8) is refused for a person on the server's write path."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.data.json :as json]
            [loretile.fold :as fold]
            [loretile.ops :as ops]
            [loretile.typing :as typing]
            [loretile.server.access :as access]
            [loretile.rdf :as rdf]
            [loretile.server.config :as config]
            [loretile.server.conversations :as conversations]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.patch :as patch]
            [loretile.server.projection :as proj]
            [loretile.server.vault :as vault]
            [loretile.server.versions :as versions])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)
           (java.util Base64)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-vault" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def ^:private the-key (.encodeToString (Base64/getEncoder) (byte-array (range 32))))
(defn- keyed! [k] (swap! config/current assoc-in [:vault :key] k))

(def O "urn:test:vault:onto")
(def D "urn:test:vault:data")

(defn- json-in [m] (json/read-str (json/write-str m) :key-fn keyword))
(defn- apply* [m & [actor]] (patch/apply! (json-in (merge {:id (str (random-uuid))} m)) (or actor "t")))
(defn- write! [m] (let [[status body] (apply* m)] (assert (= 200 status) (pr-str body)) body))

(defn- setup! []
  (keyed! the-key)
  (when-not (graphs/exists? D)
    (write! {:graph O :create {:title "People" :ontology "ontology"}
             :nodes [{:id "Customer" :title "Customer"
                      :properties {:fields {:name {:value "text"}
                                            :email {:value "text" :pattern "^[^@]+@[^@]+$" :personal true}
                                            :tax-id {:value "text" :personal true :retention "P10Y"}}}}
                     {:id "Run" :title "Run" :properties {:record true :fields {:step {:value "text"}}}}]})
    (write! {:graph D :create {:title "Customers" :ontology O}
             :nodes [{:id "c1" :type "Customer" :title "Customer 1"
                      :properties {:name "Anna" :email "anna@bank.de" :tax-id "DE123456789"}}]})))

(defn- props [gid id] (graphs/with-reader gid #(:properties (second (fold/node % id)))))
(defn- vault-rows [] (proj/rows (:db (vault/vault)) "SELECT count(*) FROM vault"))

(deftest a-personal-value-lives-in-the-vault
  (setup!)
  (let [p (props D "c1")
        log (pr-str (:events (graphs/events-after D 0)))
        rows (pr-str (proj/rows @graphs/db "SELECT data FROM nodes WHERE graph=?" D))]
    (testing "the graph holds references"
      (is (= "Anna" (get p "name")) "an ordinary field as written")
      (is (string? (get-in p ["email" "vault"])))
      (is (string? (get-in p ["tax-id" "vault"]))))
    (testing "the value is in neither the log nor the projection nor the vault's file in clear"
      (is (not (str/includes? log "anna@bank.de")))
      (is (not (str/includes? rows "anna@bank.de")))
      (is (not (str/includes? rows "DE123456789")))
      (is (not-any? #(str/includes? (String. ^bytes (nth % 0) "ISO-8859-1") "anna")
                    (proj/rows (:db (vault/vault)) "SELECT ct FROM vault"))))
    (testing "a viewer reads it"
      (is (= #{"anna@bank.de" "DE123456789"} (set (vals (graphs/personal-values D "c1" nil nil))))))
    (testing "an exact value finds its node (HMAC); another does not"
      (is (= ["c1"] (graphs/personal-find D "email" "anna@bank.de" nil)))
      (is (= [] (graphs/personal-find D "email" "anna@bank.com" nil))))
    (testing "a new value is a new version: the old reference still reads (the past view), the search follows the new"
      (let [old (get-in p ["email" "vault"])]
        (write! {:graph D :nodes [{:id "c1" :properties {:email "anna@neu.de"}}]})
        (is (not= old (get-in (props D "c1") ["email" "vault"])))
        (is (= "anna@bank.de" (get (graphs/personal-values D "c1" [old] nil) old)))
        (is (= [] (graphs/personal-find D "email" "anna@bank.de" nil)))
        (is (= ["c1"] (graphs/personal-find D "email" "anna@neu.de" nil)))))
    (testing "exports carry references: the log, the RDF, the copy"
      (let [kg (:kg (graphs/kg-of D))]
        (is (not (str/includes? (rdf/turtle kg {:base "https://x/" :lang "en"}) "anna@"))))
      (let [r (graphs/copy! D "urn:test:vault:copy" {:title "Copy"})]
        (is (nil? (:error r)) (pr-str r))
        (is (= (props D "c1") (props "urn:test:vault:copy" "c1")) "the copy holds the same references")
        (is (= (set (vals (graphs/personal-values D "c1" nil nil)))
               (set (vals (graphs/personal-values "urn:test:vault:copy" "c1" nil nil)))) "and reads the same values")))))

(deftest a-value-its-field-refuses-is-refused-before-the-vault
  (setup!)
  (let [n (vault-rows)
        [status body] (apply* {:graph D :nodes [{:id "c2" :type "Customer" :title "C2" :properties {:email "no-at-sign"}}]})]
    (is (= 422 status) (pr-str body))
    (is (= :property-misfit (get-in body [:error :error] (:error body))) (pr-str body))
    (is (= n (vault-rows)) "nothing kept in the vault")))

(deftest no-key-no-personal-value
  (setup!)
  (try
    (keyed! nil)
    (let [[status body] (apply* {:graph D :nodes [{:id "c3" :type "Customer" :title "C3" :properties {:email "c@d.e"}}]})]
      (is (not= 200 status))
      (is (= :vault-unavailable (get-in body [:error :error] (:error body))) (pr-str body)))
    (is (= 200 (first (apply* {:graph D :nodes [{:id "c4" :type "Customer" :title "C4" :properties {:name "No personal data"}}]})))
        "a write with no personal value goes on")
    (keyed! "too-short")
    (is (not= 200 (first (apply* {:graph D :nodes [{:id "c5" :type "Customer" :title "C5" :properties {:email "c@d.e"}}]})))
        "a key that is not 32 bytes is no key")
    (finally (keyed! the-key))))

(deftest a-value-is-erased-or-kept-for-its-retention
  (setup!)
  (write! {:graph D :nodes [{:id "e1" :type "Customer" :title "E1" :properties {:email "e@x.de" :tax-id "DE999"}}]})
  (let [refs (props D "e1")]
    (testing "a retained value is not erased before its time"
      (let [[status body] (graphs/vault-api D {:op "erase" :node "e1" :field "tax-id"} nil)]
        (is (= 409 status))
        (is (str/includes? (:error body) "retention"))))
    (testing "an erasable one is, every version; its reference reads as nothing"
      (is (= [200 {:erased 1}] (graphs/vault-api D {:op "erase" :node "e1" :field "email"} nil)))
      (is (nil? (get (graphs/personal-values D "e1" nil nil) (get-in refs ["email" "vault"]))))
      (is (= "DE999" (get (graphs/personal-values D "e1" nil nil) (get-in refs ["tax-id" "vault"])))))
    (testing "a value past its retention is purged"
      (let [v (vault/vault)
            id (vault/put-value! v D "e9" "tax-id" "old" "P1D")]
        (is (= 0 (vault/purge! v (System/currentTimeMillis))) "not before its day")
        (is (pos? (vault/purge! v (+ (System/currentTimeMillis) (* 2 24 3600 1000)))))
        (is (empty? (vault/values-of v [id])))))))

(deftest the-file-never-holds-the-key
  (is (thrown-with-msg? Exception #"environment only" (config/build {:vault {:key the-key}} {})))
  (is (= the-key (get-in (config/build {} {"VAULT_KEY" the-key}) [:vault :key]))))

(deftest a-record-is-refused-for-a-person
  (setup!)
  (let [ev (fn [actor id] {:ev/id (str (random-uuid)) :ev/ns D :ev/actor actor :ev/ts 1 :ev/type :change
                           :ops [[:node-set id {:title "Run" :kind :Run :properties {"step" "check"}}]]})
        r (graphs/append! D [(ev "a-anna" "run-1")] nil)]
    (is (= :record-read-only (get-in r [:error :error])) (pr-str r))
    (is (nil? (:error (graphs/append! D [(ev "flow" "run-1")] nil))) "a named client writes it")
    (is (= "record" (ffirst (proj/rows @graphs/db "SELECT reviewed FROM nodes WHERE graph=? AND id='run-1' AND to_seq IS NULL" D)))
        "out of «Not reviewed (N)»")))

(deftest a-reference-is-bound-to-its-graph
  (setup!)
  (let [C (str "urn:test:vault:copy-" (subs (str (random-uuid)) 0 8))
        E (str "urn:test:vault:other-" (subs (str (random-uuid)) 0 8))]
    (write! {:graph D :nodes [{:id "b1" :type "Customer" :title "B1" :properties {:email "b1@bank.de"}}]})
    (let [ref (get-in (props D "b1") ["email" "vault"])]
      (is (nil? (:error (graphs/copy! D C {:title "Copy"}))))
      (testing "another graph names it: refused, and reads nothing by it"
        (write! {:graph E :create {:title "Mine" :ontology O}})
        (let [[status body] (apply* {:graph E :nodes [{:id "b1" :type "Customer" :title "B1" :properties {:email {:vault ref}}}]})]
          (is (= 422 status) (pr-str body))
          (is (= :vault-ref-foreign (get-in body [:error :error] (:error body))) (pr-str body)))
        (is (empty? (graphs/personal-values E "b1" [ref] nil)) "nor by refs a past view would pass"))
      (testing "the copy holds it: it reads and finds it"
        (is (= "b1@bank.de" (get (graphs/personal-values C "b1" nil nil) ref)))
        (is (= ["b1"] (graphs/personal-find C "email" "b1@bank.de" nil))))
      (testing "erased through the copy: the copy lets go, the original keeps it"
        (is (= 200 (first (graphs/vault-api C {:op "erase" :node "b1" :field "email"} nil))))
        (is (empty? (graphs/personal-values C "b1" nil nil)))
        (is (= "b1@bank.de" (get (graphs/personal-values D "b1" nil nil) ref)))))))

(deftest a-deleted-graph-takes-its-values
  (setup!)
  (let [G (str "urn:test:vault:gone-" (subs (str (random-uuid)) 0 8))
        C (str "urn:test:vault:kept-" (subs (str (random-uuid)) 0 8))
        n-of #(ffirst (proj/rows (:db (vault/vault)) "SELECT count(*) FROM vault WHERE graph=?" %))]
    (write! {:graph G :create {:title "Gone" :ontology O}
             :nodes [{:id "g1" :type "Customer" :title "G1" :properties {:email "g1@bank.de"}}
                     {:id "g2" :type "Customer" :title "G2" :properties {:email "g2@bank.de"}}]})
    (is (= 2 (n-of G)))
    (is (nil? (:error (graphs/copy! G C {:title "Kept"}))))
    (is (= {:deleted C} (graphs/delete! C)) "a copy deleted: the original's rows stay")
    (is (= 2 (n-of G)))
    (is (= {:deleted G} (graphs/delete! G)))
    (is (zero? (n-of G)) "its rows go with it")))

(defn- delete-again!
  "POST /api/graph/delete, as a person pressing Delete a second time → the status."
  [gid]
  (let [st (atom nil)]
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] "POST") (getRequestURI [] (URI. "/api/graph/delete"))
                     (getRequestHeaders [] (doto (Headers.) (.add "Content-Type" "application/edn")))
                     (getRequestBody [] (ByteArrayInputStream. (.getBytes (pr-str {:graph gid}) "UTF-8")))
                     (getResponseHeaders [] (Headers.)) (sendResponseHeaders [s _] (reset! st s))
                     (getResponseBody [] (ByteArrayOutputStream.)) (close [])))
    @st))

;; the events went, then the process stopped before the vault (its own file) and the rows:
;; the values had no end date and no graph left to erase them through (2026-12-25)
(deftest a-delete-cut-short-is-finished
  (setup!)
  (doseq [[how finish!] {"a second Delete" #(is (= 200 (delete-again! %)))
                         "the next start" #(is (some #{%} (graphs/finish-deletes!)))}]
    (let [G (str "urn:test:vault:cut-" (subs (str (random-uuid)) 0 8))
          left #(vector (ffirst (proj/rows (:db (vault/vault)) "SELECT count(*) FROM vault WHERE graph=?" G))
                        (ffirst (proj/rows @graphs/db "SELECT count(*) FROM nodes WHERE graph=?" G))
                        (count (:conversations (conversations/listed {:graph G}))))]
      (write! {:graph G :create {:title "Cut" :ontology O} :nodes [{:id "g1" :type "Customer" :title "G1" :properties {:email "g1@bank.de"}}]})
      (is (= 200 (first (conversations/start! G {:target {:kind "graph"} :text "Кто это?" :author {:id "a-vera"}}))))
      (is (thrown? Exception (binding [vault/*vault* (reify vault/Vault (drop-graph! [_ _ _] (throw (ex-info "stopped here" {}))))] (graphs/delete! G))))
      (is (graphs/deleted? G))
      (is (pos? (first (left))) "its value is still there")
      (finish! G)
      (is (= [0 0 0] (left)) how))))

(deftest a-copy-keeps-what-it-holds-when-its-original-goes
  (setup!)
  (let [G (str "urn:test:vault:orig-" (subs (str (random-uuid)) 0 8))
        C (str "urn:test:vault:hold-" (subs (str (random-uuid)) 0 8))]
    (write! {:graph G :create {:title "Orig" :ontology O}
             :nodes [{:id "h1" :type "Customer" :title "H1" :properties {:email "h1@bank.de"}}]})
    (is (nil? (:error (graphs/copy! G C {:title "Copy"}))))
    (graphs/delete! G)
    (is (= #{"h1@bank.de"} (set (vals (graphs/personal-values C "h1" nil nil)))) "the copy reads it still: the row is the copy's now")
    (is (= [200 {:erased 1}] (graphs/vault-api C {:op "erase" :node "h1" :field "email"} nil)))))

(deftest a-write-that-throws-leaves-no-value
  (setup!)
  (let [n (vault-rows)]
    (with-redefs [proj/append! (fn [& _] (throw (ex-info "disk full" {})))]
      (is (thrown? Exception (apply* {:graph D :nodes [{:id "t1" :type "Customer" :title "T1" :properties {:email "t1@bank.de"}}]}))))
    (is (= n (vault-rows)) "the values the vault took went too")))

(deftest find-asks-may-see
  (setup!)
  (write! {:graph D :nodes [{:id "f1" :type "Customer" :title "F1" :properties {:email "f1@bank.de"}}]})
  (is (= ["f1"] (graphs/personal-find D "email" "f1@bank.de" nil)))
  (with-redefs [vault/may-see? (fn [_ _ node] (not= "f1" node))]
    (is (= [] (graphs/personal-find D "email" "f1@bank.de" nil)))))

;; --- references across graphs: only a copy and create-pinned carry them ----------------

(defn- uniq [s] (str "urn:test:vault:" s "-" (subs (str (random-uuid)) 0 8)))
(defn- held-by [ref] (:held-by (get (vault/rows-of (vault/vault) [ref]) ref)))

(defn- released!
  "A published ontology and a data graph on it with a personal value, released r1 and approved → [O G ref]."
  []
  (setup!)
  (let [O2 (uniq "onto") G (uniq "src")]
    (write! {:graph O2 :create {:title "People" :ontology "ontology"}
             :nodes [{:id "Customer" :title "Customer" :properties {:fields {:email {:value "text" :personal true}}}}]})
    (is (= 200 (first (versions/publish! O2 {:version "1.0.0" :who "a"}))))
    (write! {:graph G :create {:title "Customers" :ontology O2}
             :nodes [{:id "p1" :type "Customer" :title "P1" :properties {:email "p1@bank.de"}}]})
    (let [[st b] (versions/publish! G {:who "a"})] (is (= 200 st) (pr-str b)))
    (versions/approved! G "r1" "b-approver")
    [O2 G (get-in (props G "p1") ["email" "vault"])]))

(deftest an-import-never-carries-a-reference
  (let [[_ G] (released!)
        _ (write! {:graph D :nodes [{:id "v1" :type "Customer" :title "Victim" :properties {:email "victim@bank.de"}}]})
        ref (get-in (props D "v1") ["email" "vault"])
        T (uniq "thief")
        ;; a real release's snapshot (its ontology published here), plus the victim's node id and reference
        snap (update (:snapshot (versions/version {:graph G :version "r1"})) "nodes" conj
                     {"id" "v1" "kind" "Customer" "title" "V1" "properties" {"email" {"vault" ref}}})
        bundle {"format" versions/bundle-format "ontology" (get snap "ontology") "snapshot" snap "approvals" []
                ;; well-formed: the hash its snapshot has
                "source" {"graph" "urn:x:src" "version" "r1" "hash" (versions/hash-of (into {} (for [[k v] snap] [(keyword k) v])))}}
        [st body] (versions/import! T bundle {:actor "a-thief"})]
    (is (= [422 :personal-values] [st (:error body)]) (pr-str body))
    (is (not (graphs/exists? T)) "nothing written")
    (is (not (contains? (set (held-by ref)) T)) "the victim's row is not held")
    (is (empty? (graphs/personal-values T "v1" [ref] nil)))))

(deftest an-export-holds-no-personal-value
  (let [[_ G] (released!)
        [st body] (versions/export G "r1")]
    (is (= [422 :personal-values] [st (:error body)]) (pr-str body))
    (is (str/includes? (:text body) "personal"))))

(deftest copy-and-create-pinned-carry-references-for-a-viewer-only
  (let [[O2 G ref] (released!)
        C (uniq "copy") P (uniq "pinned")
        stranger {:id "u-00000000000000aa" :roles []}
        viewer {:id "u-00000000000000bb" :roles []}
        cfg (-> @config/current (assoc-in [:auth :trust-headers] true) (assoc-in [:auth :new-graph-access] :none))]
    (with-redefs [config/get-in-config (fn [path] (get-in cfg path))]
      (testing "no role on the source: both refused (404, as a graph that never was)"
        (is (= 404 (first (access/refusal G stranger "copy" {}))))
        (is (= 404 (first (access/refusal P stranger "create-pinned" {:from-release {:graph G :version "r1"}})))))
      (is (nil? (access/grant! G (:id viewer) :viewer "a-owner")))
      (testing "a viewer of the source may"
        (is (nil? (access/refusal G viewer "copy" {})))
        (is (nil? (access/refusal P viewer "create-pinned" {:from-release {:graph G :version "r1"}})))))
    (testing "and both carry the reference: the new graph holds and reads it"
      (is (nil? (:error (graphs/copy! G C {:title "Copy"}))))
      (is (= 200 (first (versions/create-pinned! P {:from-release {:graph G :version "r1"} :title "Pinned"}))))
      (doseq [g [C P]]
        (is (= ref (get-in (props g "p1") ["email" "vault"])) g)
        (is (= {ref "p1@bank.de"} (graphs/personal-values g "p1" nil nil)) g)))))

;; owned parts and references (2026-12-23, wiki/Typed-Ontology.md § Owned parts
;; and references): a form's node, its parts and every edge are ONE change
;; (ops/accept-whole) through the server's write path — the guard judges it
;; whole, a part's personal value is vaulted like any
(def ^:private OO "urn:test:vault:parts-onto")
(def ^:private OD "urn:test:vault:parts-data")

(deftest a-node-made-whole-is-one-change-through-the-guard
  (keyed! the-key)
  (when-not (graphs/exists? OD)
    (write! {:graph OO :create {:title "Accounts" :ontology "ontology"}
             :nodes [{:id "Account" :title "Account" :properties {:fields {:name {:value "text" :required true}}}}
                     {:id "Holder" :title "Holder" :properties {:fields {:email {:value "text" :personal true}}}}
                     {:id "Branch" :title "Branch"}]
             :edges [{:from "Account" :relation "has-holder" :to "Holder" :properties {:owns true :min 1 :max 2}}
                     {:from "Account" :relation "kept-at" :to "Branch" :properties {:max 1}}]})
    (write! {:graph OD :create {:title "Accounts" :ontology OO}
             :nodes [{:id "b1" :type "Branch" :title "B1"} {:id "b2" :type "Branch" :title "B2"}]}))
  (let [n (atom 0)
        ev (fn [e] (assoc e :ev/id (str "whole-" (swap! n inc) "-" (random-uuid)) :ev/ns OD :ev/actor "t" :ev/ts 1))
        holder (fn [id email] {:relation :has-holder :node {:id id :kind :Holder :title id :properties {"email" email}}})
        whole (fn [id & links] (ev (ops/accept-whole {:id id :kind :Account :title id :properties {"name" id} :links (vec links)})))]
    (testing "the form relations read through the server's copy"
      (is (= [:has-holder :kept-at] (mapv :relation (typing/form-relations (:profile (:kg (graphs/kg-of OD))) :Account)))))
    (testing "ONE change: the node, its parts, the edges; a part's personal value vaulted"
      (let [r (graphs/append! OD [(whole "a1" (holder "h1" "h1@bank.de") {:relation :kept-at :to "b1"})] 0)
            kg (:kg (graphs/kg-of OD))]
        (is (nil? (:error r)) (pr-str r))
        (is (= 1 (:stored r)) "one event")
        (is (= #{["a1" :has-holder "h1"] ["a1" :kept-at "b1"]} (set (for [e (:edges kg) :when (= "a1" (:from e))] [(:from e) (:type e) (:to e)]))))
        (is (string? (get-in (props OD "h1") ["email" "vault"])) "the part's personal value is a reference")
        (is (not (str/includes? (pr-str (:events (graphs/events-after OD 0))) "h1@bank.de")) "never in the log")
        (is (empty? (get (fold/link-gaps kg) "a1")))))
    (testing "max refused, nothing stored; min a gap"
      (let [r (graphs/append! OD [(whole "a2" (holder "h2" nil) (holder "h3" nil) (holder "h4" nil))] 0)]
        (is (= :too-many-links (get-in r [:error :error])) (pr-str r))
        (is (nil? (props OD "a2")) "the whole change refused: no node, no part"))
      (is (= :too-many-links (get-in (graphs/append! OD [(whole "a3" {:relation :kept-at :to "b1"} {:relation :kept-at :to "b2"})] 0) [:error :error])))
      (is (nil? (:error (graphs/append! OD [(whole "a4")] 0))))
      (is (= [{:relation :has-holder :to :Holder :min 1 :have 0}] (get (fold/link-gaps (:kg (graphs/kg-of OD))) "a4"))))))
