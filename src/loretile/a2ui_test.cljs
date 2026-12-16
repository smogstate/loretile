(ns loretile.a2ui-test
  "A2UI v1.0 for the assistant's answers (loretile.a2ui): what a reply's
   `ui` may hold, what rejects it (the answer keeps its text), data binding,
   updates in order, and the functions — an unsafe regex among them."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.walk]
            [loretile.a2ui :as a]))

(defn- msg [k body] {"version" "1.0" k body})
(defn- create [comps & [data]]
  (msg "createSurface" (cond-> {"surfaceId" "s1" "catalogId" a/catalog "components" comps} data (assoc "dataModel" data))))
(defn- c [id kind & kvs] (apply assoc {"id" id "component" kind} kvs))

(def card
  [(c "root" "Card" "child" "col")
   (c "col" "Column" "children" ["list" "name" "echo" "go"])
   (c "list" "List" "children" {"path" "/nodes" "componentId" "chip"})
   (c "chip" "NodeChip" "node" {"@path" "id"})
   (c "name" "TextField" "label" "Name" "value" {"@path" "/form/name"}
      "@checks" [{"condition" {"@call" "required" "args" {"value" {"@path" "/form/name"}}} "message" "needed"}])
   (c "echo" "Text" "text" {"@call" "formatString" "args" {"value" "Hi ${/form/name}!"}})
   (c "go_label" "Text" "text" "Send")
   (c "go" "Button" "child" "go_label" "variant" "primary"
      "action" {"event" {"name" "submit" "context" {"name" {"@path" "/form/name"}}}})])

(defn- rejected [ui] (:error (a/ingest {} ui)))

(deftest a-valid-surface-is-taken
  (let [{:keys [surfaces sid created? error]} (a/ingest {} [(create card {"nodes" [{"id" "a"} {"id" "b"}] "form" {"name" ""}})])]
    (is (nil? error))
    (is (and (= "s1" sid) created?))
    (is (= 8 (count (get-in surfaces ["s1" :components]))))
    (testing "keywordized keys (the chat's JSON reading) read back as the JSON's strings"
      (is (nil? (:error (a/ingest {} (clojure.walk/keywordize-keys [(create card {"form" {}})]))))))
    (testing "the basic catalog's id works for basic components, not for ours"
      (is (nil? (rejected [(msg "createSurface" {"surfaceId" "x" "catalogId" a/basic-catalog "components" [(c "root" "Text" "text" "hi")]})])))
      (is (rejected [(msg "createSurface" {"surfaceId" "x" "catalogId" a/basic-catalog "components" [(c "root" "NodeChip" "node" "a")]})])))
    (testing "a conversation the answer found: its id and a label"
      (is (nil? (rejected [(create [(c "root" "ConversationChip" "conversation" "c1" "label" "Кто владелец?")])])))
      (is (re-find #"label" (str (rejected [(create [(c "root" "ConversationChip" "conversation" "c1")])])))))))

(deftest what-rejects-a-ui
  (let [one (fn [& comps] [(create (vec comps))])]
    (is (re-find #"unsupported component Chart" (rejected (one (c "root" "Chart")))))
    (is (re-find #"unsupported component Image" (rejected (one (c "root" "Image" "url" "https://x")))))
    (is (re-find #"Modal" (rejected (one (c "root" "Modal" "trigger" "a" "content" "a")))))
    (is (re-find #"openUrl" (rejected (one (c "root" "Text" "text" {"@call" "openUrl" "args" {"url" "https://x"}})))))
    (is (re-find #"missing component nope" (rejected (one (c "root" "Card" "child" "nope")))))
    (is (re-find #"cycle" (rejected (one (c "root" "Card" "child" "a") (c "a" "Card" "child" "root")))))
    (is (re-find #"deeper than 8" (rejected [(create (conj (vec (for [i (range 9)] (c (if (zero? i) "root" (str "k" i)) "Card" "child" (str "k" (inc i)))))
                                                          (c "k9" "Text" "text" "deep")))])))
    (is (nil? (rejected [(create (conj (vec (for [i (range 7)] (c (if (zero? i) "root" (str "k" i)) "Card" "child" (str "k" (inc i)))))
                                       (c "k7" "Text" "text" "eight levels")))])))
    (is (re-find #"more than 200" (rejected [(create (into [(c "root" "Column" "children" (mapv #(str "t" %) (range 201)))]
                                                           (for [i (range 201)] (c (str "t" i) "Text" "text" "x"))))])))
    (is (re-find #"4 KB" (rejected (one (c "root" "Text" "text" (apply str (repeat 5000 "a")))))))
    (is (re-find #"64 KB" (rejected [(create [(c "root" "Text" "text" "x")] {"big" (vec (repeat 30 (apply str (repeat 3000 "b"))))})])))
    (is (re-find #"version" (rejected [{"version" "0.9" "createSurface" {"surfaceId" "s1" "components" []}}])))
    (is (re-find #"exactly one key" (rejected [{"version" "1.0" "createSurface" {"surfaceId" "s1"} "deleteSurface" {"surfaceId" "s1"}}])))
    (is (re-find #"no component \"root\"" (rejected (one (c "main" "Text" "text" "x")))))
    (is (re-find #"id" (rejected (one (c "root" "Card" "child" "user-card") (c "user-card" "Text" "text" "x")))))
    (is (re-find #"event" (rejected (one (c "root" "Button" "child" "root" "action" {"functionCall" {"@call" "required" "args" {"value" "x"}}})))))
    (is (re-find #"one surface" (rejected [(create [(c "root" "Text" "text" "x")]) (msg "deleteSurface" {"surfaceId" "s2"})])))
    (is (re-find #"no theme" (rejected [(msg "createSurface" {"surfaceId" "s1" "theme" {} "components" [(c "root" "Text" "text" "x")]})])))
    (is (re-find #"recipe" (rejected (one (c "root" "ViewButton" "label" "Go" "recipe" [{"step" "drop-table"}])))))
    (testing "a surface twice is an INTEGRITY_ERROR, and the surfaces stay as they were"
      (let [ss (:surfaces (a/ingest {} (one (c "root" "Text" "text" "x"))))
            r (a/ingest ss (one (c "root" "Text" "text" "y")))]
        (is (re-find #"INTEGRITY_ERROR" (:error r)))
        (is (= "x" (get-in ss ["s1" :components "root" "text"])))))))

(deftest updates-in-order-and-binding
  (let [ss (:surfaces (a/ingest {} [(create card {"nodes" [{"id" "a"}] "form" {"name" "Ann" "age" 3}})]))
        env #(hash-map :data (get-in % ["s1" :data]) :locale "en")
        echo #(a/value (env %) {"@call" "formatString" "args" {"value" "Hi ${/form/name}!"}})]
    (is (= "Hi Ann!" (echo ss)))
    (is (= "a" (a/value (assoc (env ss) :scope "/nodes/0") {"@path" "id"})) "a relative path inside a template")
    (let [r (a/ingest ss [(msg "updateDataModel" {"surfaceId" "s1" "path" "/form/name" "value" "Bo"})
                          (msg "updateDataModel" {"surfaceId" "s1" "path" "/form/age" "value" nil})
                          (msg "updateDataModel" {"surfaceId" "s1" "path" "/nodes/1" "value" {"id" "b"}})])
          ss2 (:surfaces r)]
      (is (and (nil? (:error r)) (not (:created? r))))
      (is (= "Hi Bo!" (echo ss2)))
      (is (not (contains? (get-in ss2 ["s1" :data "form"]) "age")) "null deletes")
      (is (= 2 (count (get-in ss2 ["s1" :data "nodes"])))))
    (testing "updateComponents upserts by id; a dangling one rejects it"
      (is (= "New" (get-in (:surfaces (a/ingest ss [(msg "updateComponents" {"surfaceId" "s1" "components" [(c "go_label" "Text" "text" "New")]})]))
                           ["s1" :components "go_label" "text"])))
      (is (:error (a/ingest ss [(msg "updateComponents" {"surfaceId" "s1" "components" [(c "col" "Column" "children" ["ghost"])]})]))))
    (testing "deleteSurface; replay rebuilds the surfaces from stored answers"
      (is (not (contains? (:surfaces (a/ingest ss [(msg "deleteSurface" {"surfaceId" "s1"})])) "s1")))
      (let [u1 (:ui (a/ingest {} [(create card {"form" {"name" "Ann"}})]))
            u2 [(msg "updateDataModel" {"surfaceId" "s1" "path" "/form/name" "value" "Cy"})]]
        (is (= "Cy" (get-in (a/replay [{:ui u1} {:text "x"} {:ui u2}]) ["s1" :data "form" "name"])))))
    (testing "the checks"
      (is (= ["needed"] (a/check-errors {:data {"form" {"name" ""}}} (get-in ss ["s1" :components "name"]))))
      (is (empty? (a/check-errors {:data {"form" {"name" "x"}}} (get-in ss ["s1" :components "name"])))))))

(deftest the-functions
  (let [env {:data {"n" 3 "s" "abc" "d" "2026-12-05" "m" "a@b.co" "price" 1234.5} :locale "en"}
        f (fn [nm args] (a/value env {"@call" nm "args" args}))]
    (is (= "1,234.50" (f "formatNumber" {"value" {"@path" "/price"} "decimals" 2})))
    (is (= "1234.5" (f "formatNumber" {"value" 1234.5 "grouping" false})))
    (is (= "$1,234.50" (f "formatCurrency" {"value" {"@path" "/price"} "currency" "USD"})))
    (is (= "2026-12-05 Dec" (f "formatDate" {"value" {"@path" "/d"} "format" "yyyy-MM-dd MMM"})))
    (is (= "3 items" (f "formatString" {"value" "${/n} ${pluralize(value:${/n}, one:'item', other:'items')}"})))
    (is (= "one" (f "pluralize" {"value" 1 "one" "one" "other" "many"})))
    (is (= "none" (f "pluralize" {"value" 0 "zero" "none" "other" "many"})))
    (is (= "d: 2026" (f "formatString" {"value" "d: ${formatDate(value:${/d}, format:'yyyy')}"})))
    (is (= "literal ${x}" (f "formatString" {"value" "literal \\${x}"})))
    (is (true? (f "required" {"value" {"@path" "/s"}})))
    (is (false? (f "required" {"value" {"@path" "/missing"}})))
    (is (true? (f "regex" {"value" {"@path" "/s"} "pattern" "^a[bc]+$"})))
    (is (false? (f "regex" {"value" "xyz" "pattern" "^a"})))
    (is (true? (f "length" {"value" {"@path" "/s"} "min" 1 "max" 3})))
    (is (false? (f "length" {"value" {"@path" "/s"} "max" 2})))
    (is (true? (f "numeric" {"value" {"@path" "/n"} "min" 1 "max" 5})))
    (is (true? (f "email" {"value" {"@path" "/m"}})))
    (is (false? (f "email" {"value" "nope"})))
    (is (true? (f "and" {"values" [true {"@call" "not" "args" {"value" false}}]})))
    (is (true? (f "or" {"values" [false "true"]})))
    (is (nil? (f "openUrl" {"url" "https://x"})) "openUrl does nothing even if reached")
    (testing "an unsafe regex is refused at the door, and never run"
      (is (re-find #"regex" (rejected [(create [(c "root" "TextField" "value" {"@path" "/s"}
                                                  "@checks" [{"condition" {"@call" "regex" "args" {"value" {"@path" "/s"} "pattern" "(a+)+$"}}}])])])))
      (is (re-find #"regex" (rejected [(create [(c "root" "TextField" "value" {"@path" "/s"}
                                                  "@checks" [{"condition" {"@call" "regex" "args" {"value" {"@path" "/s"} "pattern" "a*a*a*c"}}}])])])))
      (is (some? (a/pattern-problem (apply str (repeat 300 "a")))))
      (is (false? (f "regex" {"value" "aaaa" "pattern" "a*a*a*a*b"}))))))
