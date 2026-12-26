(ns loretile.server.drafts-test
  "A wizard's drafts (loretile.server.drafts): kept per owner and target,
   another person's absent (404), gone after 30 days, through the door with
   sign-in off (who the body's author says) — and never a personal value."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.drafts :as drafts]
            [loretile.server.graphs :as graphs]
            [loretile.server.main :as main]
            [loretile.server.patch :as patch]
            [loretile.server.projection :as proj])
  (:import (com.sun.net.httpserver Headers HttpExchange)
           (java.io ByteArrayInputStream ByteArrayOutputStream)
           (java.net URI)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-drafts" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def vera {:id "a-vera" :name "Вера"})
(def anna {:id "a-anna" :name "Анна"})
(def target "type urn:test:drafts:fleet Service")

(defn- write! [m]
  (let [[st body] (patch/apply! (json/read-str (json/write-str (merge {:id (str (random-uuid))} m)) :key-fn keyword) "t")] (assert (= 200 st) (pr-str body))))
(def fleet "urn:test:drafts:fleet")
(defonce made
  (do (write! {:graph "urn:test:drafts:onto" :create {:title "Fleet" :ontology "ontology"}
               :nodes [{:id "Service" :title "Service" :properties {:fields {:tier {:value "text"}}}}
                       {:id "Contact" :title "Contact" :properties {:fields {:phone {:value "text" :personal true} :role {:value "text"}}}}
                       {:id "Customer" :title "Customer" :properties {:fields {:city {:value "text"} :iban {:value "text" :personal true}}}}]
               :edges [{:from "Customer" :relation "has-contact" :to "Contact" :properties {:owns true}}]})
      (write! {:graph fleet :create {:title "Fleet data" :ontology "urn:test:drafts:onto"} :nodes [{:id "s1" :type "Service" :title "Pay"}]})))
(defn- kept "Every draft the graphs file holds, as text." [] (str/join "\n" (map first (proj/rows @graphs/db "SELECT draft FROM drafts"))))

(defn- call [body]
  (let [out (ByteArrayOutputStream.) st (atom nil) h (doto (Headers.) (.add "Content-Type" "application/edn"))]
    (#'main/route! (proxy [HttpExchange] []
                     (getRequestMethod [] "POST") (getRequestURI [] (URI. "/api/drafts"))
                     (getRequestHeaders [] h)
                     (getRequestBody [] (ByteArrayInputStream. (.getBytes (pr-str body) "UTF-8")))
                     (getResponseHeaders [] (Headers.)) (sendResponseHeaders [s _] (reset! st s))
                     (getResponseBody [] out) (close [])))
    [@st (edn/read-string (.toString out "UTF-8"))]))

(deftest a-draft-is-its-owners-alone-and-expires
  (let [d {:item {:kind :Service :title "Pay" :props {"tier" "critical"} :links {}} :at 1}]
    (testing "kept, read back whole by its owner"
      (is (= 200 (first (call {:op "put" :target target :draft d :author vera}))))
      (is (= d (:draft (second (call {:op "get" :target target :author vera}))))))
    (testing "another person: as if there were none"
      (is (= 404 (first (call {:op "get" :target target :author anna}))))
      (is (= 200 (first (call {:op "discard" :target target :author anna}))))
      (is (= d (:draft (second (call {:op "get" :target target :author vera})))) "and their discard took nothing of hers"))
    (testing "no one, no target: refused"
      (is (= 400 (first (call {:op "get" :target target}))))
      (is (= 400 (first (call {:op "get" :author vera})))))
    (testing "too big: refused"
      (is (= 413 (first (drafts/api vera {:op "put" :target (str "type " fleet " Big") :draft (apply str (repeat (inc drafts/max-chars) "x"))})))))
    (testing "30 days unwritten: gone"
      (let [later (+ (System/currentTimeMillis) drafts/ttl-ms 1000)]
        (binding [drafts/*now* (constantly later)]
          (is (= 404 (first (drafts/api vera {:op "get" :target target}))))
          (is (pos? (drafts/sweep!)) "and deleted by the day's sweep"))
        (is (= 404 (first (drafts/api vera {:op "get" :target target}))))))
    (testing "discarded"
      (drafts/api vera {:op "put" :target target :draft d})
      (is (= 200 (first (drafts/api vera {:op "discard" :target target}))))
      (is (= 404 (first (drafts/api vera {:op "get" :target target})))))))

;; an IBAN typed in a wizard closed unfinished stood in clear in the graphs file, past the
;; vault, past erasure and past its graph (2026-12-25)
(deftest a-draft-keeps-no-personal-value
  (let [t (str "type " fleet " Customer")
        item {:kind :Customer :title "Anna" :props {"city" "Wien" "iban" "DE89 3704 0044 0532 0130 00"}
              :links {:has-contact [{:key 1 :node {:kind :Contact :title "Home" :props {"phone" "+43 664 1234" "role" "home"} :links {}}}]}}]
    (testing "typed in the form or in a part of it: taken out, and the draft says which"
      (is (= 200 (first (call {:op "put" :target t :draft {:item item :at 2} :author vera}))))
      (is (= {:item (-> item (update :props dissoc "iban") (update-in [:links :has-contact 0 :node :props] dissoc "phone")) :at 2 :unkept ["iban" "phone"]}
             (:draft (second (call {:op "get" :target t :author vera})))))
      (is (not (re-find #"DE89|664" (kept)))))
    (testing "an edit's field left as it is keeps its vault reference: no value"
      (let [e {:item {:kind :Customer :title "Anna" :props {"iban" {"vault" "v-1"}} :links {}}} at (str "edit " fleet " c1")]
        (is (= 200 (first (drafts/api vera {:op "put" :target at :draft e}))))
        (is (= e (:draft (second (drafts/api vera {:op "get" :target at})))))))
    (testing "of what graph it is must be known, and be one the person may view"
      (is (= 404 (first (drafts/api vera {:op "put" :target "type urn:test:drafts:nowhere Customer" :draft {:item item}}))))
      (is (= 404 (first (drafts/api vera {:op "put" :target "anything" :draft {:item item}}))))
      (is (= 404 (first (drafts/api vera {:op "put" :target "task no-such-card" :draft {:item item}}))))
      (is (= 404 (first (drafts/api vera {:op "put" :target t :draft {:item item}} (constantly false))))))
    (testing "one kept by an older server is cleaned by the sweep"
      (proj/exec! @graphs/db "UPDATE drafts SET draft=?, graph=NULL WHERE owner=? AND target=?" (pr-str {:item item :at 0}) (:id vera) t)
      (is (re-find #"DE89" (kept)))
      (drafts/sweep!)
      (is (not (re-find #"DE89|664" (kept))))
      (is (= ["iban" "phone"] (:unkept (:draft (second (drafts/api vera {:op "get" :target t})))))))
    (testing "posted as JSON — names as keywords, one of them no EDN reads back —: refused, nothing kept"
      (doseq [d [{"Loan amount" 5} {:item {"Loan amount" 5 "city" "Wien"}} {:item {:kind "Customer" :props {"iban" "DE89"}}}
                 {:item {:links {"has-contact" [{:node {:props {"phone" "664"}}}]}}} {:item {:iban "DE89"}}
                 {:item {:kind "Customer" :fields [{:name "iban" :value "DE89"}]}}]
              :let [at (str "edit " fleet " json")]]
        (is (= 400 (first (drafts/api vera {:op "put" :target at :draft (json/read-str (json/write-str d) :key-fn keyword)}))) (pr-str d))
        (is (= 404 (first (drafts/api vera {:op "get" :target at}))))))
    (testing "what no card sends, or fields of a type the graph does not know: whose field it is cannot be known, refused"
      (doseq [d [{:item (assoc-in item [:links :has-contact 0 :props] {"note" "x"})} {:item item :note "DE89"} {:item (assoc item :iban "DE89")}
                 {:item (assoc item :title {"iban" "DE89"})} {:item (assoc item :kind nil)} {:item (assoc item :kind :Kunde)} {:item (assoc item :kind [:Customer])}
                 {:item (assoc-in item [:links :has-contact 0 :node :kind] :Kontakt)} {:item {"kind" "Customer" "props" {"iban" "DE89"}}}]]
        (is (= 400 (first (drafts/api vera {:op "put" :target t :draft d}))) (pr-str d))))
    (testing "the sweep judges each row alone: one nobody can read, or of a graph not here, goes; the next is cleaned"
      (let [row! (fn [target draft] (proj/exec! @graphs/db "INSERT INTO drafts (owner, target, draft, updated, graph) VALUES ('a-old',?,?,?,NULL)"
                                                target draft (System/currentTimeMillis)))]
        (row! (str "edit " fleet " a") "{:Loan amount 5}")
        (row! (str "edit " fleet " b") "{:item {:kind \"Customer\" :props {:iban \"DE89\"}}}")
        (row! "type urn:test:drafts:never-here Customer" (pr-str {:item item}))
        (row! (str "edit " fleet " c") (pr-str {:item item}))
        (row! (str "edit " fleet " d") (pr-str {:item (assoc item :kind :Old)}))   ; its type gone from the ontology since
        (row! (str "edit " fleet " e") (pr-str {:item {:iban "DE89"}}))
        (testing "— but a graph that cannot be read just now takes no draft with it"
          (with-redefs [graphs/heads (fn [_] (throw (java.sql.SQLException. "[SQLITE_BUSY] the database file is locked")))]
            (is (= 4 (drafts/sweep!)) "those nobody can read or no card sent, the one of no graph"))
          (is (= 2 (ffirst (proj/rows @graphs/db "SELECT count(*) FROM drafts WHERE owner='a-old'")))))
        (is (= 2 (drafts/sweep!)))
        (is (= [(str "edit " fleet " c")] (map first (proj/rows @graphs/db "SELECT target FROM drafts WHERE owner='a-old'"))))
        (is (not (re-find #"DE89|664" (kept))))))
    ;; a field renamed or removed since, or sent in another case, stayed in clear (2026-12-26)
    (testing "a field the type does not declare today may have been personal: taken out and named, at the door and by the sweep"
      (let [at (str "edit " fleet " undeclared")
            d {:item (-> item (assoc :props {"city" "Wien" "IBAN" "DE89" "iban_old" "DE90"}) (assoc-in [:links :has-contact 0 :node :props] {"role" "home" "mobile" "+43 664"}))}
            clean {:item (-> item (assoc :props {"city" "Wien"}) (assoc-in [:links :has-contact 0 :node :props] {"role" "home"}))}]
        (is (= 200 (first (drafts/api vera {:op "put" :target at :draft d}))))
        (is (= (assoc clean :unkept ["IBAN" "iban_old" "mobile"]) (:draft (second (drafts/api vera {:op "get" :target at})))))
        (proj/exec! @graphs/db "UPDATE drafts SET draft=? WHERE target=?" (pr-str d) at)
        (drafts/sweep!)
        (is (= (assoc clean :unkept ["IBAN" "iban_old" "mobile"]) (:draft (second (drafts/api vera {:op "get" :target at})))))
        (is (not (re-find #"DE89|DE90|664" (kept))))))
    (testing "of the `:unkept` sent only names its types declare are kept: anything else there may be a value"
      (let [at (str "edit " fleet " unkept") d {:item (assoc item :props {"city" "Wien"} :links {})}]
        (is (= 200 (first (drafts/api vera {:op "put" :target at :draft (assoc d :unkept ["DE89 3704" "iban" "phone"])}))))
        (is (= (assoc d :unkept ["iban"]) (:draft (second (drafts/api vera {:op "get" :target at})))) "phone: no part in it declares one")
        (is (= 200 (first (drafts/api vera {:op "put" :target at :draft (assoc d :unkept ["DE89 3704"])}))))
        (is (= d (:draft (second (drafts/api vera {:op "get" :target at})))))
        (drafts/sweep!)
        (is (zero? (drafts/sweep!)) "clean already: a second sweep finds nothing")))
    (testing "at most `max-drafts` a person: the longest unwritten gives way"
      (doseq [i (range (+ drafts/max-drafts 5))]
        (binding [drafts/*now* (constantly (+ (System/currentTimeMillis) i))]
          (is (= 200 (first (drafts/api anna {:op "put" :target (str "edit " fleet " n" i) :draft {:item {:kind :Service :props {}}}}))))))
      (is (= drafts/max-drafts (ffirst (proj/rows @graphs/db "SELECT count(*) FROM drafts WHERE owner=?" (:id anna)))))
      (is (= 404 (first (drafts/api anna {:op "get" :target (str "edit " fleet " n0")}))))
      (is (= 200 (first (drafts/api vera {:op "get" :target t}))) "hers alone"))
    (testing "its graph deleted: gone with it"
      (let [g "urn:test:drafts:gone" of-g #(ffirst (proj/rows @graphs/db "SELECT count(*) FROM drafts WHERE target LIKE ?" (str "% " g " %")))]
        (write! {:graph g :create {:title "Gone" :ontology "urn:test:drafts:onto"} :nodes [{:id "s1" :type "Service" :title "Pay"}]})
        (is (= 200 (first (drafts/api vera {:op "put" :target (str "type " g " Customer") :draft {:item item}}))))
        (is (= 1 (of-g)))
        (is (= {:deleted g} (graphs/delete! g)))
        (is (zero? (of-g)))))))
