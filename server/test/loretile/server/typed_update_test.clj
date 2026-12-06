(ns loretile.server.typed-update-test
  "Updating a typed node's properties against its ontology's COMPOSED schema
   (wiki/Typed-Ontology.md; loretile.typing calculates it, loretile.fold
   judges every write): value types built on value types, an interface
   extending another, a type implementing two interfaces that declare one
   field (the narrowest rule wins), a type narrowing an inherited field, a
   list of a value type, a list of enum values, a map with nested fields,
   nullable and required, an identity on a value-type field, a relation with
   edge fields and link rules. Every write path judges an update alike: the
   guard (graphs/append!), POST /api/patch (merge, replace, by key), POST
   /api/validate (the same verdict, every problem), MCP `change` and
   `validate-json`. An edit is refused for what it BREAKS (fold/broken): a
   misfit a node already holds in a property the edit leaves alone does not
   block it; a create, a retype and an acceptance are judged whole. The
   compiled schema follows the copy a graph holds — two graphs on two copies
   never share one."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.fold :as fold]
            [loretile.server.config :as config]
            [loretile.server.graphs :as graphs]
            [loretile.server.mcp :as mcp]
            [loretile.server.patch :as patch]
            [loretile.server.projection :as proj]
            [loretile.typing :as typing])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(when-not (graphs/configured?)
  (reset! config/current
          (config/build {:graphs {:url (str "sqlite://" (Files/createTempDirectory "loretile-typed" (make-array FileAttribute 0))
                                            "/loretile.sqlite3")}}
                        {})))

(def O "urn:test:typed:onto")
(def D "urn:test:typed:data")
(def D2 "urn:test:typed:later")

(defn- json-in "A request as main/read-body parses it." [m] (json/read-str (json/write-str m) :key-fn keyword))
(defn- apply* [m] (patch/apply! (json-in (merge {:id (str (random-uuid))} m)) "t"))
(defn- write! [m] (let [[status body] (apply* m)] (assert (= 200 status) (pr-str body)) body))

(def ontology
  "The composed model — the same one test/typed-update-check.js builds."
  {:nodes [{:id "code" :type "value-type" :title "Code"
            :properties {:base "text" :pattern "^[A-Z]{2,4}-[0-9]{1,4}$" :min 4 :max 9 :example "AB-12"}}
           ;; a value type BUILT ON a value type: code's pattern and min, a lower max
           {:id "short-code" :type "value-type" :title "Short code" :properties {:base "code" :max 6 :example "AB-1"}}
           {:id "percent" :type "value-type" :title "Percent" :properties {:base "integer" :min 0 :max 100 :example 50}}
           {:id "tag" :type "value-type" :title "Tag" :properties {:base "text" :min 1 :max 8 :pattern "^[a-z]+$"}}
           {:id "Named" :type "interface" :title "Named"
            :properties {:fields {:name {:value "text" :required true :min 2 :max 40} :code {:value "code"}}}}
           ;; extends Named: code required, name shorter
           {:id "Coded" :type "interface" :title "Coded" :properties {:fields {:code {:required true} :name {:max 30}}}}
           {:id "Ranked" :type "interface" :title "Ranked"
            :properties {:fields {:level {:value "integer" :min 0 :max 10}
                                  :status {:value "text" :enum ["draft" "active" "retired"]
                                           :labels {:draft "Draft" :active {:ru "Активен" :en "Active"} :retired "Retired"}}}}}
           ;; extends Ranked: a higher min, a lower max, a smaller enum, both required
           {:id "Strict" :type "interface" :title "Strict"
            :properties {:fields {:level {:min 1 :max 5 :required true} :status {:enum ["draft" "active"] :required true}}}}
           {:id "Service" :title "Service"
            :properties {:identity "code"
                         :fields {:level {:max 4}                         ; the type narrows an inherited field itself
                                  :code {:value "short-code"}             ; to a value type derived from the inherited one
                                  :email {:value "text" :pattern "^[a-z]+@[a-z]+[.][a-z]{2,6}$"}
                                  :city {:value "text" :pattern "^[A-Za-z\\s]+$"}
                                  :tags {:value "list" :items "tag" :distinct true :min 1 :max 3}
                                  :regions {:value "list" :items {:value "text" :enum ["eu" "us" "asia"]} :distinct true}
                                  :limits {:value "map" :fields {:cpu {:value "percent" :required true}
                                                                 :mem {:value "integer" :min 1}
                                                                 :note {:value "text" :nullable true}}}
                                  :since {:value "date-time"}
                                  :ratio {:value "number" :min 0 :max 1 :nullable true}}}}
           {:id "Team" :title "Team" :properties {:fields {:size {:value "integer" :min 1}}}}]
   :edges [{:from "Coded" :relation "extends" :to "Named"}
           {:from "Strict" :relation "extends" :to "Ranked"}
           ;; two interfaces declaring `name` and `code`, one narrowing the other
           {:from "Service" :relation "implements" :to "Named"}
           {:from "Service" :relation "implements" :to "Coded"}
           {:from "Service" :relation "implements" :to "Strict"}
           {:from "Team" :relation "implements" :to "Named"}
           {:from "Service" :relation "depends-on" :to "Service" :label "depends on"
            :properties {:min 1 :max 2 :fields {:weight {:value "percent" :required true} :note {:value "text" :max 20}}}}]})

(def s1 {:name "Payments" :code "PAY-1" :level 2 :status "active"})
(def s2 {:name "Ops" :code "OPS-1" :level 1 :status "draft"})

(defn- setup! []
  (when-not (graphs/exists? D)
    (write! (merge {:graph O :create {:title "Typed" :ontology "ontology"}} ontology))
    (write! {:graph D :create {:title "Fleet" :ontology O}
             :nodes [{:id "s1" :type "Service" :title "S1" :properties s1}
                     {:id "s2" :type "Service" :title "S2" :properties s2}
                     {:id "s3" :type "Service" :title "S3" :properties {:name "Mail" :code "ML-7" :level 3 :status "active"}}
                     {:id "t1" :type "Team" :title "T1" :properties {:name "Core"}}]
             :edges [{:from "s1" :relation "depends-on" :to "s2" :properties {:weight 50}}]})))

(defn- props [gid id] (graphs/with-reader gid #(:properties (second (fold/node % id)))))
(defn- profile-of [gid] (graphs/with-reader gid #(:profile (fold/heads %))))

;; --- the composed schema ---------------------------------------------------------------

(deftest the-schema-is-composed-narrowest-first
  (setup!)
  (let [p (profile-of D)
        fs (into {} (for [f (:fields (typing/describe p :Service))] [(:name f) f]))
        team (into {} (for [f (:fields (typing/describe p :Team))] [(:name f) f]))]
    (is (nil? (typing/problems p)) "the model calculates")
    (is (= #{"name" "code" "level" "status" "email" "city" "tags" "regions" "limits" "since" "ratio"} (set (keys fs)))
        "fields inherited through the interface chain (Coded → Named, Strict → Ranked) and the type's own")
    (testing "name: Named's, narrowed by Coded (reached on two paths: Service implements both)"
      (is (= [true 2 30] ((juxt :required :min :max) (fs "name"))))
      (is (= ["Named" "Coded"] (:origin (fs "name"))))
      (is (= 40 (:max (team "name"))) "a type implementing Named alone keeps 40"))
    (testing "code: required by Coded, short-code's max over code's, code's pattern and min"
      (is (= [true "short-code" "text" 4 6] ((juxt :required :value :base :min :max) (fs "code"))))
      (is (= ["^[A-Z]{2,4}-[0-9]{1,4}$"] (:patterns (fs "code"))))
      (is (false? (:required (team "code"))) "optional where Coded is not implemented"))
    (testing "level: Ranked 0..10, Strict 1..5 required, Service max 4 — the narrowest each"
      (is (= [true 1 4] ((juxt :required :min :max) (fs "level"))))
      (is (= ["Ranked" "Strict" "Service"] (:origin (fs "level")))))
    (testing "status: Strict's smaller enum, its labels only for what is left"
      (is (= ["draft" "active"] (:enum (fs "status"))))
      (is (true? (:required (fs "status"))))
      (is (= #{"draft" "active"} (set (keys (:labels (fs "status")))))))
    (testing "a list of a value type, a list of enum values, nullable"
      (is (= ["text" true 1 3] ((juxt :items :distinct :min :max) (fs "tags"))))
      (is (= ["eu" "us" "asia"] (:item-enum (fs "regions"))))
      (is (true? (:nullable (fs "ratio"))))
      (is (false? (:nullable (fs "code")))))))

(defn- model [interfaces vts own]
  (typing/problems {:value-types (vec (for [[id d] vts] {:id id :decl (typing/->value-type d)}))
                    :interfaces (vec (for [[id fs] interfaces] {:id id :fields (typing/->fields fs)}))
                    :node-types [{:id :T :implements (set (keys interfaces)) :fields (typing/->fields own)}]}))

(deftest a-narrowing-never-loosens-nested-or-over-a-value-type
  (let [box {:Box {"box" {"value" "map" "fields" {"a" {"value" "integer" "max" 5} "b" {"value" "text"}}}
                   "xs" {"value" "list" "items" {"value" "integer" "max" 10}}}}
        pct {:pct {"base" "integer" "min" 0 "max" 100}}]
    (testing "a nested field: null where the interface's says nothing (not nullable) — Liskov"
      (is (= [{:error :loosens-nullable :detail ["T" "box.b"]}] (model box {} {"box" {"fields" {"b" {"nullable" true}}}}))))
    (testing "a nested field the interface's closed record does not have"
      (is (= [{:error :adds-field :detail ["T" "box.c"]}] (model box {} {"box" {"fields" {"c" {"value" "text"}}}}))))
    (testing "a nested limit raised: refused, not dropped silently"
      (is (= [{:error :raises-max :detail ["T" "box.a"]}] (model box {} {"box" {"fields" {"a" {"max" 50}}}})))
      (is (= [{:error :raises-max :detail ["T" "xs.items"]}] (model box {} {"xs" {"items" {"max" 50}}}))))
    (testing "a nested narrowing is fine"
      (is (nil? (model box {} {"box" {"fields" {"a" {"max" 3 "required" true}}} "xs" {"items" {"min" 1}}}))))
    (testing "a declaration over a value type narrows it — a looser limit is refused, never dropped"
      (is (= [{:error :raises-max :detail ["T" "a"]}] (model {} pct {"a" {"value" "pct" "max" 150}})))
      (is (= [{:error :lowers-min :detail ["T" "b.items"]}] (model {} pct {"b" {"value" "list" "items" {"value" "pct" "min" -1}}})))
      (is (= [{:error :raises-max :detail ["wide"]}] (model {} (assoc pct :wide {"base" "pct" "max" 200}) {"a" {"value" "wide"}})))
      (is (nil? (model {} (assoc pct :low {"base" "pct" "max" 10}) {"a" {"value" "low" "min" 1}}))))))

(deftest the-type-schema-agrees-on-null
  (setup!)
  (let [p (-> (profile-of D) (update :node-types conj {:id :N :fields (typing/->fields {"must" {"value" "text" "required" true "nullable" true}
                                                                                       "may" {"value" "text" "nullable" true}})}))
        s (typing/json-schema p :N)]
    (is (= {"type" "string"} (get-in s ["properties" "must"]))
        "a required field never takes null: null removes a property, and the write check refuses it as missing")
    (is (= {"anyOf" [{"type" "string"} {"type" "null"}]} (get-in s ["properties" "may"])) "an optional nullable one does (a removal)")
    (is (= "required" (:rule (first (get (typing/node-problems p {:kind :N :properties (#'loretile.fold/merge-props {} {"must" nil})} false) "must")))))))

;; --- one property updated, through every path ---------------------------------------------

(defn- verdict
  "Patch `nodes` judged by POST /api/validate, then written by POST /api/patch:
   {:ok validate's verdict :rules #{[field rule]} :stored the patch's verdict
    :refused {field why} the patch's refusal (the first node's)}."
  [nodes & [extra]]
  (let [[vs v] (patch/validate (json-in (merge {:graph D :nodes nodes} (dissoc extra :id))))
        [status body] (apply* (merge {:graph D :nodes nodes} extra))]
    (assert (= 200 vs) (pr-str v))
    {:ok (:ok v)
     :rules (set (for [it (:items v) x (:problems it)] [(:field x) (:rule x)]))
     :stored (= 200 status)
     :error (:error body)
     :refused (when (= :property-misfit (:error body)) (nth (first (:detail body)) 2))}))

(defn- norm "JSON numbers as one: 2.0 is 2." [x]
  (cond (map? x) (into {} (for [[k v] x] [k (norm v)])) (sequential? x) (mapv norm x)
        (and (double? x) (== x (Math/floor x))) (long x) :else x))

(defn- upd [id m] (verdict [{:id id :properties m}]))

(deftest a-pattern-reads-spaces-as-js-does
  ;; \s and \S inside a class too: the same table as fold_test (run in JS)
  (doseq [[pat v ok] [
     ["^[\\s\\S]+$" "a\u00a0b" true] ["^[\\s\\S]+$" "a b" true]
     ["^[^\\s]+$" "a\u00a0b" false] ["^[^\\s]+$" "a b" false] ["^[^\\s]+$" "ab" true]
     ["^[a\\S]+$" "a\u00a0b" false] ["^[a\\S]+$" "a b" false] ["^[a\\S]+$" "ab" true]
     ["^[^\\S]+$" "\u00a0" true] ["^[^\\S]+$" " " true] ["^[^\\S]+$" "ab" false]]]
    (is (= ok (boolean (re-find (typing/compile-pattern pat) v))) (pr-str pat v))))

(deftest one-property-at-a-time
  (setup!)
  (doseq [[what id m ok rules]
          [["level 4: Service's own max" "s1" {:level 4} true #{}]
           ["level 5: Strict allows it, Service's max 4 wins" "s1" {:level 5} false #{["level" "max"]}]
           ["level 0: Ranked allows it, Strict's min 1 wins" "s1" {:level 0} false #{["level" "min"]}]
           ["level 2.0 is the integer 2" "s1" {:level 2.0} true #{}]
           ["level 2.5 is no integer" "s1" {:level 2.5} false #{["level" "kind"]}]
           ["status retired: Ranked's, not in Strict's smaller enum" "s1" {:status "retired"} false #{["status" "enum"]}]
           ["status draft" "s1" {:status "draft"} true #{}]
           ["name of 31: Coded's max 30 over Named's 40" "s1" {:name (apply str (repeat 31 "x"))} false #{["name" "max"]}]
           ["a Team's name of 31: Named's 40" "t1" {:name (apply str (repeat 31 "x"))} true #{}]
           ["name of 1: Named's min" "s1" {:name "x"} false #{["name" "min"]}]
           ["name of 30 emoji: a length counts characters (code points), as JSON Schema does" "s1" {:name (apply str (repeat 30 "🚀"))} true #{}]
           ["name of 31 emoji" "s1" {:name (apply str (repeat 31 "🚀"))} false #{["name" "max"]}]
           ["name back" "s1" {:name "Payments"} true #{}]
           ["code of 8 matching code's pattern and max 9: short-code's max 6" "s1" {:code "ABCD-123"} false #{["code" "max"]}]
           ["code against code's pattern" "s1" {:code "ab-12"} false #{["code" "pattern"]}]
           ["code too short and off the pattern: both said" "s1" {:code "A-1"} false #{["code" "min"] ["code" "pattern"]}]
           ["code with a final line break: $ ends the text, as in JS and JSON Schema" "s1" {:code "PAY-2\n"} false #{["code" "pattern"]}]
           ["code changed to a free key" "s1" {:code "PAY-2"} true #{}]
           ["code changed to s2's: an identity names one node" "s1" {:code "OPS-1"} false #{["code" "identity-taken"]}]
           ["code set to its own value" "s1" {:code "PAY-2"} true #{}]
           ["email" "s1" {:email "ops@acme.io"} true #{}]
           ["email off its pattern" "s1" {:email "Ops@acme"} false #{["email" "pattern"]}]
           ["city with a no-break space: \\s as JS reads it" "s1" {:city "New\u00a0York"} true #{}]
           ["city with a digit" "s1" {:city "N3w"} false #{["city" "pattern"]}]
           ["tags: a list of tag" "s1" {:tags ["web" "api"]} true #{}]
           ["tags repeated" "s1" {:tags ["web" "web"]} false #{["tags" "distinct"]}]
           ["tags: an item past tag's max 8" "s1" {:tags ["toolongtag"]} false #{["tags.0" "max"]}]
           ["tags: an item off tag's pattern" "s1" {:tags ["Web"]} false #{["tags.0" "pattern"]}]
           ["tags: none, under min 1" "s1" {:tags []} false #{["tags" "min"]}]
           ["tags: four, over max 3" "s1" {:tags ["a" "b" "c" "d"]} false #{["tags" "max"]}]
           ["regions: enum items" "s1" {:regions ["eu" "us"]} true #{}]
           ["regions: an item not allowed" "s1" {:regions ["eu" "mars"]} false #{["regions.1" "enum"]}]
           ["regions repeated" "s1" {:regions ["eu" "eu"]} false #{["regions" "distinct"]}]
           ["limits: nested fields" "s1" {:limits {:cpu 50 :mem 2 :note nil}} true #{}]
           ["limits: a nested value past percent's max" "s1" {:limits {:cpu 150}} false #{["limits.cpu" "max"]}]
           ["limits: a nested required field missing" "s1" {:limits {:mem 2}} false #{["limits.cpu" "required"]}]
           ["limits: a nested field undeclared" "s1" {:limits {:cpu 5 :disk 1}} false #{["limits.disk" "unknown-field"]}]
           ["limits: a nested min" "s1" {:limits {:cpu 5 :mem 0}} false #{["limits.mem" "min"]}]
           ["limits: a null where the nested field is not nullable" "s1" {:limits {:cpu nil}} false #{["limits.cpu" "kind"]}]
           ["since: a date-time" "s1" {:since "2026-12-04T10:00:00Z"} true #{}]
           ["since: no date-time" "s1" {:since "yesterday"} false #{["since" "kind"]}]
           ["since: a date and a final line break" "s1" {:since "2026-12-04\n"} false #{["since" "kind"]}]
           ["ratio" "s1" {:ratio 0.5} true #{}]
           ["ratio past max 1" "s1" {:ratio 1.5} false #{["ratio" "max"]}]
           ["ratio removed (null): optional" "s1" {:ratio nil} true #{}]
           ["email removed (null): optional" "s1" {:email nil} true #{}]
           ["level removed (null): required" "s1" {:level nil} false #{["level" "required"]}]
           ["code removed (null): required (Coded)" "s1" {:code nil} false #{["code" "required"]}]
           ["an undeclared property: the schema is closed" "s1" {:colour "red"} false #{["colour" "unknown-field"]}]]]
    (testing what
      (let [before (props D id)
            v (upd id m)]
        (is (= ok (:ok v) (:stored v)) (str "validate and the patch agree: " (pr-str v)))
        (is (= rules (:rules v)) "validate names exactly these rules")
        (if ok
          (is (= (norm (into {} (for [[k x] (typing/json-props m) :when (some? x)] [k x])))
                 (norm (select-keys (props D id) (for [[k x] (typing/json-props m) :when (some? x)] k))))
              "stored")
          (do (is (= before (props D id)) "nothing stored")
              (when (:refused v)
                (is (= (set (map #(first (str/split % #"\.")) (map first rules))) (set (keys (:refused v))))
                    "the patch's refusal names the same fields"))))))))

(deftest the-refusal-is-in-words
  (setup!)
  (let [w (fn [m] (pr-str (:refused (upd "s1" m))))]
    (is (re-find #"at most 4" (w {:level 9})))
    (is (re-find #"draft.*active" (w {:status "retired"})))
    (is (re-find #"at most 6 characters" (w {:code "ABCD-123"})))
    (is (re-find #"should match" (w {:code "ab-12"})))
    (is (re-find #"disallowed key" (w {:colour "red"})))
    (is (re-find #"missing required key" (w {:level nil})))))

;; --- what an edit breaks ------------------------------------------------------------------

(defn- plant!
  "A misfit stored under older rules: the projection's row edited by hand
   (an import replays a log guard-less; a type gained its fields later)."
  [id k v]
  (proj/exec! @graphs/db (str "UPDATE nodes SET data = json_set(data, '$.properties.\"''" k "\"', json(?)) WHERE graph = ? AND id = ? AND to_seq IS NULL")
              (json/write-str v) D id))

(deftest an-edit-is-refused-for-what-it-breaks
  (setup!)
  (plant! "s3" "level" 9)
  (plant! "s3" "legacy" "x")
  (is (= 9 (get (props D "s3") "level")) "s3 holds a level past max 4 and an undeclared property")
  (testing "an unrelated valid edit is stored beside both misfits"
    (let [v (upd "s3" {:email "mail@acme.io"})]
      (is (and (:ok v) (:stored v)) (pr-str v))))
  (testing "an unrelated INVALID edit is refused for itself only"
    (is (= #{["email" "pattern"]} (:rules (upd "s3" {:email "X"})))))
  (testing "touching the misfit — even with its own value — is refused"
    (let [v (upd "s3" {:level 9})]
      (is (= [false false #{["level" "max"]}] [(:ok v) (:stored v) (:rules v)]))))
  (testing "touching the undeclared one"
    (is (= #{["legacy" "unknown-field"]} (:rules (upd "s3" {:legacy "y"})))))
  (testing "a misfit it ADDS elsewhere counts: retyping a node judges it whole"
    (let [v (verdict [{:id "s3" :type "Team" :properties {:email nil}}])]
      (is (not (:ok v)))
      (is (not (:stored v)))
      (is (contains? (:rules v) ["level" "unknown-field"]))))
  (testing "fixing them is stored: a valid level, the undeclared one removed"
    (is (:stored (upd "s3" {:level 3})))
    (is (:stored (upd "s3" {:legacy nil})))
    (is (= {"name" "Mail" "code" "ML-7" "level" 3 "status" "active" "email" "mail@acme.io"} (props D "s3")))))

(deftest create-accept-and-update
  (setup!)
  (testing "a create is judged whole: every required field"
    (let [v (verdict [{:id "n1" :type "Service" :title "N1" :properties {:name "New" :code "NEW-1" :level 1}}])]
      (is (= [false false #{["status" "required"]}] [(:ok v) (:stored v) (:rules v)])))
    (is (:stored (verdict [{:id "n1" :type "Service" :title "N1" :properties {:name "New" :code "NEW-1" :level 1 :status "draft"}}]))))
  (testing "a proposal waits for its required fields; its acceptance is judged whole"
    (is (:stored (verdict [{:id "n2" :type "Service" :title "N2" :properties {:name "Prop" :code "PRO-1"}}] {:propose true})))
    (is (= #{["level" "max"]} (:rules (verdict [{:id "n3" :type "Service" :title "N3" :properties {:name "Prop" :code "PRO-3" :level 7}}] {:propose true})))
        "a proposal's values are checked when it is written")
    (let [v (verdict [{:id "n2" :type "Service" :title "N2"}])]
      (is (= [false false #{["level" "required"] ["status" "required"]}] [(:ok v) (:stored v) (:rules v)])))
    (is (:stored (verdict [{:id "n2" :type "Service" :title "N2" :properties {:level 1 :status "draft"}}]))))
  (testing "an update touching no required field does not need them sent"
    (is (:stored (upd "n1" {:email "new@acme.io"})))))

;; a change carrying a copy is judged whole as a migration: a node in it with NO
;; type slipped past (2026-12-06) — a patch's create, a first change the server binds
(deftest a-first-change-types-every-node
  (setup!)
  (let [[status body] (apply* {:graph "urn:test:typed:untyped" :create {:title "Untyped" :ontology O}
                               :nodes [{:id "x" :title "X"}]})]
    (is (= [422 "unknown-node-type"] [status (name (:error body))]) "a create with an untyped node: refused")
    (is (not (graphs/exists? "urn:test:typed:untyped")) "nothing stored"))
  (let [[_ v] (patch/validate (json-in {:ontology O :nodes [{:id "x" :title "X"}]}))]
    (is (= [["type" "required"]] (for [it (:items v) x (:problems it)] [(:field x) (:rule x)])) "the validation agrees"))
  (let [r (graphs/append! "urn:test:typed:first" [{:ev/id "f1" :ev/ns "t" :ev/actor "t" :ev/ts 1 :ev/type :change
                                                    :ops [[:graph-set {:title "First" :ontology O}]
                                                          [:node-set "x" {:title "X"}]]}] 0)]
    (is (= :unknown-node-type (get-in r [:error :error])) "a first change naming the model: the copy filled in, the node judged"))
  (is (= 200 (first (apply* {:graph "urn:test:typed:typed" :create {:title "Typed" :ontology O}
                             :nodes [{:id "t" :type "Team" :title "T" :properties {:name "Core"}}]})))
      "typed, it is stored"))

;; an agent moves a graph onto another model with one `change` (MCP, POST
;; /api/graph/append): the graph-set names the model, the server fills in its
;; copy (fold/bound), the guard judges the move whole (2026-12-06)
(deftest a-graph-moves-onto-another-model
  (setup!)
  (let [O2 "urn:test:typed:onto2" M "urn:test:typed:mover"
        move (fn [id & ops] (graphs/append! M [{:ev/id id :ev/ns M :ev/actor "t" :ev/ts 1 :ev/type :change :ops (vec ops)}] 0))]
    (is (nil? (:error (graphs/copy! O O2 {:title "Typed 2"}))))
    (write! {:graph M :create {:title "Mover" :ontology O} :nodes [{:id "t" :type "Team" :title "T" :properties {:name "Core"}}]})
    (is (nil? (:error (graphs/append! O2 [{:ev/id "o2" :ev/ns O2 :ev/actor "t" :ev/ts 1 :ev/type :change
                                            :ops [[:node-set "Crew" {:title "Crew" :status :accepted}]]}] 0))))
    (is (= :ontology-breaks-data (get-in (move "mv0" [:graph-set {:ontology O2}] [:node-set "t" {:kind :Nope}]) [:error :error]))
        "a type the new model lacks: refused whole")
    (is (nil? (:error (move "mv1" [:graph-set {:ontology O2}] [:node-set "t" {:kind :Crew :properties {"name" nil}}]))))
    (is (= O2 (get-in (graphs/heads M) [:ontology :graph])) "on the new model, its copy filled in")
    (is (= :Crew (graphs/with-reader M #(:kind (second (fold/node % "t"))))))
    (testing "a patch (MCP's change too): set.ontology names the model, the nodes carry their new type"
      (is (= 422 (first (apply* {:graph M :set {:ontology O}}))) "Crew is no type of O: refused whole")
      (is (= 200 (first (apply* {:graph M :set {:ontology O} :nodes [{:id "t" :type "Team" :properties {:name "Core"}}]}))))
      (is (= O (get-in (graphs/heads M) [:ontology :graph])))
      (is (= 400 (first (apply* {:graph M :set {:ontology D}}))) "a data graph is no model"))))

(deftest replace-and-keyed-nodes
  (setup!)
  (write! {:graph D :nodes [{:id "k1" :type "Service" :title "K1" :properties {:name "Keyed" :code "KEY-1" :level 2 :status "draft" :email "k@acme.io" :ratio 0.1}}]})
  (testing "replace: what it does not name is removed — a required field so is refused"
    (let [v (verdict [{:id "k1" :type "Service" :title "K1" :properties {:name "Keyed" :code "KEY-1" :status "draft"}}] {:mode "replace"})]
      (is (= [false false #{["level" "required"]}] [(:ok v) (:stored v) (:rules v)]))))
  (testing "replace with every required field: the optional ones go"
    (is (:stored (verdict [{:id "k1" :type "Service" :title "K1" :properties {:name "Keyed" :code "KEY-1" :level 3 :status "draft"}}] {:mode "replace"})))
    (is (= {"name" "Keyed" "code" "KEY-1" "level" 3 "status" "draft"} (props D "k1"))))
  (testing "a node named by its key ({type, key}): an update of one property"
    (let [v (verdict [{:type "Service" :properties {:code "KEY-1" :level 4}}])]
      (is (and (:ok v) (:stored v)) (pr-str v)))
    (is (= 4 (get (props D "k1") "level")))
    (let [v (verdict [{:type "Service" :properties {:code "KEY-1" :level 5}}])]
      (is (= [false false #{["level" "max"]}] [(:ok v) (:stored v) (:rules v)]) "found by its key, judged as an update"))
    (is (not (graphs/with-reader D #(fold/node % "Service:KEY-1"))) "no second node made"))
  (testing "an edge's end named by its key; the edge's fields and link rules"
    (is (:stored (verdict [] {:edges [{:from {:type "Service" :key "KEY-1"} :relation "depends-on" :to "s2" :properties {:weight 10}}]})))
    (is (= #{["weight" "max"]} (:rules (verdict [] {:edges [{:from "k1" :relation "depends-on" :to "s1" :properties {:weight 150}}]}))))
    (is (= #{["weight" "required"]} (:rules (verdict [] {:edges [{:from "k1" :relation "depends-on" :to "s2" :properties {:weight nil}}]})))
        "an edge's required field removed")
    (is (:stored (verdict [] {:edges [{:from "k1" :relation "depends-on" :to "s2" :properties {:note "fine"}}]})) "one edge property updated")
    (is (= #{["note" "max"]} (:rules (verdict [] {:edges [{:from "k1" :relation "depends-on" :to "s2" :properties {:note (apply str (repeat 21 "n"))}}]}))))
    (is (:stored (verdict [] {:edges [{:from "k1" :relation "depends-on" :to "s1" :properties {:weight 5}}]})))
    (let [v (verdict [] {:edges [{:from "k1" :relation "depends-on" :to "s3" :properties {:weight 5}}]})]
      (is (= [false false #{["relation" "too-many-links"]}] [(:ok v) (:stored v) (:rules v)]) "a third depends-on past max 2"))))

;; --- the guard itself and MCP --------------------------------------------------------------

(deftest the-guard-and-mcp-judge-alike
  (setup!)
  (let [n (atom 0)
        append (fn [ops] (graphs/append! D [{:ev/id (str "g" (swap! n inc) "-" (random-uuid)) :ev/ns D :ev/actor "t" :ev/ts 1 :ev/recorded 1
                                             :ev/type :change :ops ops}] nil))]
    (testing "graphs/append! — the popup's node-set — judges the composed schema"
      (is (nil? (:error (append [[:node-set "s2" {:properties {"level" 4}}]]))))
      (is (:stored (upd "s2" {:level 3.0})))
      (is (instance? Long (get (props D "s2") "level")) "a whole number sent as 3.0 is stored as the integer 3")
      (is (:stored (upd "s2" {:level 4})))
      (let [r (append [[:node-set "s2" {:properties {"level" 5}}]])]
        (is (= :property-misfit (get-in r [:error :error])))
        (is (= ["s2" "Service" {"level" ["should be at most 4"]}] (subvec (first (get-in r [:error :detail])) 0 3)))
        (is (= {"level" [{:rule "max" :value 5 :limit 4 :message "should be at most 4"}]} (get (first (get-in r [:error :detail])) 3))
            "beside the words, the reasons with their rule and limit: what the app says in its own language"))
      (is (= :property-misfit (get-in (append [[:node-set "s2" {:properties {"status" "retired"}}]]) [:error :error])))
      (is (= :property-misfit (get-in (append [[:node-set "s2" {:properties {"level" nil}}]]) [:error :error])) "a required one removed")
      (is (nil? (:error (append [[:node-set "s2" {:properties {"ratio" 0.25}}]]))))
      (is (nil? (:error (append [[:node-set "s2" {:properties {"ratio" nil}}]]))) "an optional one removed")
      (is (= :identity-taken (get-in (append [[:node-set "s2" {:properties {"code" "PAY-2"}}]]) [:error :error]))))
    (testing "MCP change (writes on) answers as the patch"
      (let [was (config/get-in-config [:mcp :writes])
            call (fn [nm a] (:result (mcp/handle {:jsonrpc "2.0" :id 1 :method "tools/call" :params {:name nm :arguments (json-in a)}})))]
        (swap! config/current assoc-in [:mcp :writes] true)
        (try
          (let [ok (call "change" {:graph D :nodes [{:id "s2" :properties {:level 3}}]})
                bad (call "change" {:graph D :nodes [{:id "s2" :properties {:level 5 :colour "red"}}]})]
            (is (nil? (:isError ok)) (pr-str ok))
            (is (= 3 (get (props D "s2") "level")))
            (is (:isError bad))
            (is (re-find #"property-misfit.*colour.*level|property-misfit.*level.*colour" (get-in bad [:content 0 :text])) (get-in bad [:content 0 :text]))
            (is (= 3 (get (props D "s2") "level")) "nothing stored"))
          (let [args {:graph D :nodes [{:id "s2" :properties {:level 5 :colour "red"}}]}
                [_ v] (patch/validate (json-in args))]
            (is (= (json/write-str v) (get-in (call "validate-json" args) [:content 0 :text])) "validate-json is POST /api/validate")
            (is (= #{["level" "max"] ["colour" "unknown-field"]} (set (map (juxt :field :rule) (:problems (first (:items v))))))
                "every problem listed"))
          (finally (swap! config/current assoc-in [:mcp :writes] was)))))))

;; --- the compiled schema follows the copy ---------------------------------------------------

(deftest the-schema-follows-the-copy-a-graph-holds
  (setup!)
  (is (:stored (upd "s1" {:level 4})) "level 4 fits the copy D holds")
  ;; the ontology narrows Service's level to 3; D keeps its copy until it moves
  (write! {:graph O :nodes [{:id "Service" :title "Service"
                             :properties {:fields (assoc (get-in (nth (:nodes ontology) 8) [:properties :fields]) :level {:max 3})}}]})
  (write! {:graph D2 :create {:title "Later" :ontology O}
           :nodes [{:id "x1" :type "Service" :title "X1" :properties {:name "Later" :code "LAT-1" :level 2 :status "draft"}}]})
  (testing "two graphs on two copies: each its own compiled schema"
    (is (= 3 (:max (some #(when (= "level" (:name %)) %) (:fields (typing/describe (profile-of D2) :Service))))))
    (is (= 4 (:max (some #(when (= "level" (:name %)) %) (:fields (typing/describe (profile-of D) :Service))))))
    (let [[_ v] (patch/validate (json-in {:graph D2 :nodes [{:id "x1" :properties {:level 4}}]}))]
      (is (false? (:ok v)) "4 refused on the later copy"))
    (is (:stored (upd "s1" {:level 4})) "and still stored on the earlier one"))
  (testing "the graph moves to the later copy: an update valid before is refused now"
    (let [[status body] (apply* {:graph D :set {:ontology "latest"}})]
      (is (= 422 status) "s1 holds 4: the move is refused, naming it")
      (is (some #(= "s1" (first %)) (:detail body)) (pr-str body)))
    (is (:stored (upd "s1" {:level 3})))
    (doseq [[id p] (graphs/with-reader D #(into {} (for [[id n] (fold/all-of % :concepts)] [id (:properties n)])))
            :when (and (number? (get p "level")) (< 3 (get p "level")))]
      (is (:stored (upd id {:level 3}))))
    (let [[status body] (apply* {:graph D :set {:ontology "latest"}})]
      (is (= 200 status) (pr-str body)))
    (let [v (upd "s1" {:level 4})]
      (is (= [false false #{["level" "max"]}] [(:ok v) (:stored v) (:rules v)]) "the old compiled schema is not used"))))

(defn test-ns-hook
  "In order: each part leaves the graph as the next expects it."
  []
  (the-schema-is-composed-narrowest-first) (a-narrowing-never-loosens-nested-or-over-a-value-type) (the-type-schema-agrees-on-null)
  (one-property-at-a-time) (the-refusal-is-in-words)
  (an-edit-is-refused-for-what-it-breaks) (create-accept-and-update) (replace-and-keyed-nodes)
  (the-guard-and-mcp-judge-alike) (the-schema-follows-the-copy-a-graph-holds))
