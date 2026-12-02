(ns loretile.server.cache
  "The server's in-memory caches under ONE memory budget (wiki/Big-Graphs.md,
   decision 4: memory is bounded per process): together they may hold
   [:server :cache-percent] of the JVM's max heap (`Runtime/maxMemory` — on a
   modern JVM sized from the container's limit, not the host's RAM). Each
   entry carries an estimate of its size; past the budget the entries used
   longest ago go first. An evicted entry is only rebuilt on its next use —
   a cache here never holds anything the tables or the events do not.

   Keys are vectors, the cache's name first, the graph second:
   [:rel graph type] [:matrix graph model] [:head-kg graph] [:view graph]
   [:report graph] [:galaxies graph] [:hubs graph]."
  (:require [loretile.server.config :as config])
  (:import (java.util.concurrent.atomic AtomicLong)))

(defn budget
  "Bytes the caches may hold together."
  []
  (long (* (.maxMemory (Runtime/getRuntime))
           (/ (or (config/get-in-config [:server :cache-percent]) 40) 100.0))))

;; key → {:v value :size bytes :used (AtomicLong of the last use)}: a hit marks
;; its use without a swap (the cycle walk asks for its relation per step)
(defonce ^:private entries (atom {}))

(defn fetch
  "The kept value under `k`, or nil."
  [k]
  (when-let [{:keys [v ^AtomicLong used]} (get @entries k)]
    (.set used (System/nanoTime))
    v))

(defn- trim
  "`m` with its least recently used entries dropped until it fits `limit`."
  [m limit]
  (let [total (reduce + 0 (map :size (vals m)))]
    (if (<= total limit)
      m
      (loop [m m total total
             [[k e] & older] (sort-by #(.get ^AtomicLong (:used (val %))) m)]
        (if (or (<= total limit) (nil? k))
          m
          (recur (dissoc m k) (- total (:size e)) older))))))

(defn keep!
  "Keep `v` under `k`, its size estimated at `size` bytes, and return it. A
   value bigger than the whole budget is returned, not kept."
  [k v size]
  (let [limit (budget) size (long (max 1 size))]
    (if (> size limit)
      (swap! entries dissoc k)
      (swap! entries #(trim (assoc % k {:v v :size size :used (AtomicLong. (System/nanoTime))}) limit)))
    v))

(defn edit!
  "Apply `f` to the value kept under `k`, if one is. Its size estimate stays
   (an edit adds or drops an edge; the next build measures it again)."
  [k f]
  (swap! entries (fn [m] (if (contains? m k) (update-in m [k :v] f) m))))

(defn forget!
  "Drop every entry whose key `pred` matches."
  [pred]
  (swap! entries #(into {} (remove (comp pred key)) %)))

(defn forget-graph!
  "Drop every entry of graph `gid` (its rows were cleared, swapped or deleted)."
  [gid]
  (forget! #(= gid (second %))))

(defn held
  "{:entries n :bytes estimate :budget bytes} — what the caches hold now."
  []
  (let [m @entries]
    {:entries (count m) :bytes (reduce + 0 (map :size (vals m))) :budget (budget)}))
