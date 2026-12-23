(ns loretile.server.drafts
  "A WIZARD's DRAFTS (wiki/Typed-Ontology.md § Wizards): an unfinished
   wizard (loretile.wizard-card) kept per person and per TARGET — a type in a
   graph («type <graph> <type>»), an action on a node, a task card — beside
   Home's tables (the `drafts` table, loretile.server.events), never in a
   graph's events, so it resumes on another device. Only its owner reads,
   writes or discards it; another person's is as absent (404). A draft not
   written for `ttl-ms` (30 days) is gone: never answered, deleted on the next
   write.

   One door, `POST /api/drafts {op get|put|discard target draft?}`
   (loretile.server.main): the draft is the card's own data (EDN), at most
   `max-chars` of it."
  (:require [clojure.edn :as edn]
            [loretile.server.graphs :as graphs]
            [loretile.server.projection :as proj]))

(def ttl-ms "How long a draft not written again is kept." (* 30 24 3600 1000))
(def max-chars "A draft's size, at most (its EDN)." 200000)

(defn- db [] (graphs/event-store) @graphs/db)
(defn- q [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/rows d sql ps))))
(defn- x! [sql & ps] (let [d (db)] (locking (:lock d) (apply proj/exec! d sql ps))))

(def ^:dynamic *now* "The clock (a test moves it)." #(System/currentTimeMillis))

(defn api
  "POST /api/drafts as `who` {:id} — the signed-in person, or with sign-in
   off this device's author. → [status body]."
  [who {:keys [op target draft]}]
  (let [owner (:id who) now (*now*)]
    (cond
      (not (and (string? target) (<= 1 (count target) 512))) [400 {:error "target: what the draft is of (1–512 characters)"}]
      :else
      (case (some-> op name)
        "get" (if-let [[d at] (first (q "SELECT draft, updated FROM drafts WHERE owner=? AND target=? AND updated>?" owner target (- now ttl-ms)))]
                [200 {:draft (edn/read-string d) :updated at}]
                [404 {:error "no draft"}])
        "put" (let [s (pr-str draft)]
                (if (< max-chars (count s))
                  [413 {:error (str "a draft is at most " max-chars " characters")}]
                  (do (x! "DELETE FROM drafts WHERE updated<=?" (- now ttl-ms))
                      (x! "INSERT INTO drafts (owner, target, draft, updated) VALUES (?,?,?,?)
                           ON CONFLICT(owner, target) DO UPDATE SET draft=excluded.draft, updated=excluded.updated"
                          owner target s now)
                      [200 {:updated now}])))
        "discard" (do (x! "DELETE FROM drafts WHERE owner=? AND target=?" owner target) [200 {}])
        [400 {:error "op: get | put | discard"}]))))
