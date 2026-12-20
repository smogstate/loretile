(ns loretile.watches
  "Watches (wiki/Views.md § Watches): the person watches a saved view or a
   competency question; when the nodes it shows change, the server tells them
   in a conversation (loretile.server.watches). This module lists this
   person's watches of the open graph and starts or stops one —
   `POST /api/graph/watches {graph op …}`."
  (:require [promesa.core :as p]
            [reagent.core :as r]
            [loretile.identity :as identity]
            [loretile.store :as store]
            [loretile.sync :as sync]))

(defonce listed (r/atom {}))   ; gid → [watch …] of this person, as last listed

(defn- json [text] (js->clj (js/JSON.parse text) :keywordize-keys true))

(defn list!
  "This person's watches of graph `gid` (the open one). A promise of them."
  ([] (list! @store/current))
  ([gid] (-> (sync/graph-op "watches" {:graph gid :op "list" :owner (:id (identity/current))})
             (p/then #(let [ws (json %)] (swap! listed assoc gid ws) ws)))))

(defn of-graph
  "This person's watches of the open graph, as last listed (asked once when none are)."
  []
  (let [gid @store/current]
    (when (and gid (not (contains? @listed gid)))
      (swap! listed assoc gid [])
      (-> (list! gid) (p/catch #(swap! listed dissoc gid))))
    (get @listed gid)))

(defn watching
  "The watch among `ws` (`of-graph`, read ONCE at the top of a render — never
   inside a lazy `for`) of the view or question `ref` (`kind` \"view\" |
   \"question\"), or nil."
  [ws kind ref]
  (some #(when (and (= kind (:kind %)) (= ref (:ref %))) %) ws))

(defn watch!
  "Watch the view or question `ref`. A promise of the watch; rejected with the server's reason."
  [kind ref]
  (let [gid @store/current]
    (-> (sync/graph-op "watches" {:graph gid :op "watch" :kind kind :ref ref :author (identity/current)})
        (p/then (fn [text] (list! gid) (json text))))))

(defn unwatch! [w]
  (let [gid @store/current]
    (-> (sync/graph-op "watches" {:graph gid :op "unwatch" :id (:id w)}) (p/then #(list! gid)))))

(defn toggle!
  "Watch `ref` when it is not watched, else stop. A promise."
  [kind ref]
  (if-let [w (watching (get @listed @store/current) kind ref)] (unwatch! w) (watch! kind ref)))
