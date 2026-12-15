(ns loretile.review
  "REVIEWED (wiki/Data-Model.md § Reviewed): a topic or a link is usable once
   accepted; separately a person has looked at it since it last changed, or
   not (`fold/reviewed?`). Marking writes ONE change (`ops/mark-reviewed`),
   undone like any edit. How many are not reviewed is the server's count
   (`POST /api/graph/review`, off the projection — a windowed graph is never
   loaded for it); the view of them is the scene step `unreviewed`. The
   same answer counts the open expert questions (scene step `questions`)."
  (:require [promesa.core :as p]
            [reagent.core :as r]
            [loretile.ops :as ops]
            [loretile.store :as store]
            [loretile.sync :as sync]))

(defn mark!
  "Mark topics `ids` and links `edge-keys` ([from type to]) reviewed — or, with
   `off?`, take the mark off: one change. Its promise (store/append!)."
  [ids edge-keys & [off?]]
  (when (or (seq ids) (seq edge-keys))
    (store/append! ((if off? ops/unmark-reviewed ops/mark-reviewed) (vec ids) (vec edge-keys)))))

(defonce ^:private counts (r/atom {}))   ; gid → {:head n :topics :reviewed}
(defonce ^:private asking (atom #{}))    ; [gid head]

(defn- counts-now
  "The open graph's {:topics :reviewed :questions}, asked of the server at
   each new head (the last answer kept meanwhile); nil before the first."
  []
  (when-let [gid @store/current]
    (let [head (store/seed-head gid)
          c (get @counts gid)
          k [gid head]]
      (when (and (not= head (:head c)) (not (@asking k)))
        (swap! asking conj k)
        (-> (sync/graph-op "review" {:graph gid})
            (p/then (fn [text] (let [d (js->clj (js/JSON.parse text) :keywordize-keys true)]
                                 (swap! counts assoc gid (assoc d :head head)))))
            (p/catch (fn [_] nil))
            (p/finally #(swap! asking disj k))))
      c)))

(defn unreviewed-count
  "How many accepted topics of the open graph no person reviewed (the
   server's count); nil before the first answer."
  []
  (let [c (counts-now)]
    (when (:topics c) (- (:topics c) (:reviewed c)))))

(defn open-questions-count
  "How many expert questions on the open graph's topics are unanswered (the
   server's count, asked with the review's); nil before the first answer."
  []
  (:questions (counts-now)))
