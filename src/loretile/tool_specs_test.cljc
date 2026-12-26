(ns loretile.tool-specs-test
  "The assistant's tools as declared (loretile.tool-specs): every one with an
   effect, a place, an output kind and a closed typed input; declared once and
   handled once; and a call's arguments checked in words the model reads. In
   the browser's build (`npm test`) and on the server (`make test-server`);
   the registry as the app fills it: tools-check."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.graph-tools :as gt]
            [loretile.handles :as handles]
            [loretile.tool-specs :as specs]))

(defn- schemas "Schema `s` and every schema inside it." [s]
  (cons s (mapcat schemas (concat (vals (:properties s)) (when (:items s) [(:items s)])))))

(deftest every-tool-is-declared-whole
  (doseq [[n {:keys [name effect place output doc input]}] specs/specs]
    (testing n
      (is (= n name))
      (is (#{:read :write :propose} effect) "no tool reaches outside the installation yet (:call)")
      (is (#{:browser :server} place))
      (is (#{:text :json :card} output))
      (is (or (not= :propose effect) (= :card output)) "a proposal is a card")
      (is (not (str/blank? doc)))
      (is (and (= "object" (:type input)) (false? (:additionalProperties input))) "nothing beyond its arguments is taken")
      (is (set/subset? (set (:required input)) (set (map #(if (keyword? %) (subs (str %) 1) %) (keys (:properties input))))))
      ;; a type `arg-problems` does not know would throw on a call
      (is (every? #{"object" "array" "string" "number" "boolean"} (map :type (schemas input))))))
  (is (= #{"view-save" "view-rename" "view-pin"} (set (keep (fn [[n s]] (when (= :write (:effect s)) n)) specs/specs)))
      "saved views are all the assistant writes")
  (is (= #{"go-to-node" "open-graph" "start-course" "load-session"}
         (set (keep (fn [[n s]] (when (and (= :card (:output s)) (= :read (:effect s))) n)) specs/specs)))
      "a card that only moves the person's own view is a read"))

(deftest every-declaration-has-one-handler
  (let [src #?(:clj (slurp (first (filter #(.exists (java.io.File. ^String %)) ["../src/loretile/tool_defs.cljs" "src/loretile/tool_defs.cljs"])))
               :cljs (.readFileSync (js/require "fs") "src/loretile/tool_defs.cljs" "utf8"))
        handled (map second (re-seq #"\(tools/register!\s+\{:name \"([^\"]+)\"" src))
        at (fn [place] (set (keep (fn [[n s]] (when (= place (:place s)) n)) specs/specs)))]
    (is (apply distinct? handled))
    (is (= (count handled) (count (re-seq #"\(tools/register!" src))) "every handler is read here")
    ;; kept in the browser too, for a tutor's fence and a server that does not answer
    (is (= (set handled) (conj (at :browser) "search-nodes" "open-node")))
    (is (= (at :server) (into handles/tool-names (map :name (filter :run (remove #(or (:sources? %) (:alias? %)) gt/tools))))))
    (is (nil? (re-find #":(doc|args|confirm|effect) " src)) "nothing of a declaration beside a handler")))

(deftest arguments-are-strict
  (let [no #(specs/arg-problems %1 %2)]
    (testing "what fits runs"
      (is (nil? (no "open-node" {:id "a"})))
      (is (nil? (no "open-node" {"id" "a"})) "string keys too: a reply's JSON either way")
      (is (nil? (no "list-graphs" nil)))
      (is (nil? (no "view-expand" {:node "a" :direction "out" :depth 2 :relation nil})) "an optional argument sent as null is one not sent")
      (is (nil? (no "view-select" {:type "Service" :where {:team "alpha" :replicas {:min 2}}})) "a free object takes any key")
      (is (nil? (no "validate-json" {:nodes [{:id "a" :type "T"}]}))))
    (testing "what does not is refused, naming it and what the tool takes"
      (is (= "open-node was not run: no argument is named node; id is required. It takes id (string, required)." (no "open-node" {:node "a"})))
      (is (re-find #"no argument is named q\. It takes no arguments\.$" (no "list-graphs" {:q "x"})))
      (is (re-find #"no argument is named x/id;" (no "open-node" {:x/id "a"})) "a slash in a name is read whole")
      (is (re-find #"title is required" (no "view-save" {:pinned true})))
      (is (re-find #"id is required" (no "open-node" {:id nil})))
      (is (re-find #"depth must be a number" (no "view-expand" {:node "a" :depth "two"})))
      (is (re-find #"nodes must be an array" (no "view-show" {:nodes {:id "a"}})))
      (is (re-find #"nodes must be an array" (no "view-show" {:nodes ""})) "a required one sent empty is not guessed")
      (is (re-find #"nodes\[1\] must be a string" (no "view-show" {:nodes ["a" 2]})))
      (is (re-find #"direction must be one of: out, in, both" (no "view-expand" {:node "a" :direction "up"})))
      (is (re-find #"the arguments must be an object" (no "open-node" "a")))
      (is (re-find #"the arguments must be an object" (no "open-node" ["a"]))))
    (is (= "unknown tool: change" (no "change" {:graph "g"})) "a tool nobody declared is never run")))

(deftest a-plain-meaning-is-read
  ;; a call that ran before arguments were checked, and says only one thing (2026-12-25)
  (doseq [[tool sent read] [["view-expand" {:node "a" :depth "2"} {:node "a" :depth 2}]
                            ["view-expand" {"node" "a" "depth" " 1 " "direction" "Both"} {"node" "a" "depth" 1 "direction" "both"}]
                            ["view-expand" {:node "a" :direction "" :limit "" :relation ""} {:node "a" :relation ""}]
                            ["view-show" {:nodes "Alpha"} {:nodes ["Alpha"]}]
                            ["view-pin" {:view "Overview" :pinned "false"} {:view "Overview" :pinned false}]
                            ["view-save" {:title "5"} {:title "5"}]
                            ["view-select" {:type "Service" :where {:replicas "3"}} {:type "Service" :where {:replicas "3"}}]
                            ["list-graphs" nil {}]]]
    (testing (str tool " " (pr-str sent))
      (is (= read (specs/fitted tool sent)) "what its handler gets")
      (is (nil? (specs/arg-problems tool sent)) "it runs"))))
