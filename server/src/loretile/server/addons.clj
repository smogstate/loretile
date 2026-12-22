(ns loretile.server.addons
  "ADD-ONS' PROBLEMS SHOWN AS GAPS (wiki/Flow.md § 14, E13): an add-on — Flow's
   definition checker first — is named in [:addons {name {:url :token}}]; the
   core asks it `POST <url>/problems {graph node?}` (Bearer its token) and
   shows what it answers, [{node? text severity}], beside its own gaps, each
   marked with the add-on's name. Asked with a short timeout, the answer kept
   per graph head (a graph that did not change is never asked again), and
   failing QUIETLY: an add-on down or answering nonsense shows no problems,
   logged once until it answers again.

   ponytail: the answers kept in one map, dropped whole past 2 000 entries."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.log :refer [log]])
  (:import (java.net URI)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers)
           (java.time Duration)))

(def timeout-ms "How long an add-on may take to answer." 2000)
(def max-problems "At most this many problems are taken from one answer." 500)

(defonce ^:private client
  (delay (-> (HttpClient/newBuilder) (.connectTimeout (Duration/ofMillis timeout-ms)) .build)))
(defonce ^:private answers (atom {}))   ; [name url graph head node] → problems
(defonce ^:private down (atom #{}))     ; add-ons logged as failing, until they answer again
(defonce ^:private failed (atom {}))    ; name → when it last failed: not asked again for `retry-ms`
(def retry-ms "A failed add-on is not asked again for this long." 30000)

(def severities #{"error" "warning" "info"})

(defn- clean
  "An add-on's answer as problems: maps with a text, a node id or none, a
   severity (`severities`, else «warning»), the add-on's name; the rest dropped."
  [name body]
  (vec (for [x (take max-problems (if (sequential? body) body (:problems body)))
             :when (and (map? x) (string? (:text x)) (not (str/blank? (:text x))))]
         (cond-> {:addon name :text (subs (:text x) 0 (min 2000 (count (:text x))))
                  :severity (if (severities (:severity x)) (:severity x) "warning")}
           (string? (:node x)) (assoc :node (:node x))))))

(defn- ask
  "Add-on `name`'s problems for {graph node?}, or nil when it fails (logged once)."
  [name {:keys [url token]} body]
  (try
    (let [req (cond-> (-> (HttpRequest/newBuilder (URI. (str (str/replace url #"/+$" "") "/problems")))
                          (.timeout (Duration/ofMillis timeout-ms))
                          (.header "Content-Type" "application/json")
                          (.POST (HttpRequest$BodyPublishers/ofString (json/write-str body))))
                (seq token) (.header "Authorization" (str "Bearer " token)))
          r (.send ^HttpClient @client (.build req) (HttpResponse$BodyHandlers/ofString))]
      (if (= 200 (.statusCode r))
        (let [ps (clean name (json/read-str (.body r) :key-fn keyword))]
          (swap! failed dissoc name)
          (when (contains? @down name) (swap! down disj name) (log "add-on" name "answers again"))
          ps)
        (throw (ex-info (str "HTTP " (.statusCode r)) {}))))
    (catch Exception e
      (swap! failed assoc name (System/currentTimeMillis))
      (when-not (contains? (first (swap-vals! down conj name)) name)
        (log "add-on" name "did not answer for its problems:" (or (ex-message e) (str (class e))) "— shown as none until it does"))
      nil)))

(defn problems
  "Every configured add-on's problems on graph `gid` at event count `head`
   (node `node`'s only, when given) — asked side by side, each answer kept for
   that head; one that fails answers nothing (not kept: asked again next time)."
  [gid head node]
  (let [addons (sort-by key (config/get-in-config [:addons]))
        body (cond-> {:graph gid} node (assoc :node node))
        futs (doall (for [[n a] addons
                          :let [n (clojure.core/name n) k [n (:url a) gid head node]]]
                      (if-let [hit (or (get @answers k)
                                       (when (< (- (System/currentTimeMillis) (get @failed n 0)) retry-ms) []))]
                        (delay hit)
                        (future (let [ps (ask n a body)]
                                  (when ps (swap! answers #(assoc (if (> (count %) 2000) {} %) k ps)))
                                  ps)))))]
    (vec (mapcat deref futs))))
