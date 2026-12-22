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
            [loretile.rdf :as rdf]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.patch :as patch]
            [loretile.server.projection :as proj]
            [loretile.server.vault :as vault])
  (:import (java.nio.file Files)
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
      (is (= ["c1"] (graphs/personal-find D "email" "anna@bank.de")))
      (is (= [] (graphs/personal-find D "email" "anna@bank.com"))))
    (testing "a new value is a new version: the old reference still reads (the past view), the search follows the new"
      (let [old (get-in p ["email" "vault"])]
        (write! {:graph D :nodes [{:id "c1" :properties {:email "anna@neu.de"}}]})
        (is (not= old (get-in (props D "c1") ["email" "vault"])))
        (is (= "anna@bank.de" (get (graphs/personal-values D "c1" [old] nil) old)))
        (is (= [] (graphs/personal-find D "email" "anna@bank.de")))
        (is (= ["c1"] (graphs/personal-find D "email" "anna@neu.de")))))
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
