(ns loretile.identity
  "WHO the person is, for everything conversation-related (2026-12-16): the
   browser's author id (`store/author`, «a-…») and the name set in Settings.
   ONE small module on purpose — sign-in through the company's identity
   provider (wiki/Sign-In.md) replaces its body, not its callers."
  (:require [clojure.string :as str]
            [loretile.store :as store]))

(defn current
  "The person: {:id :name} — the name \"\" until they give one; signed in
   through the company's proxy, also their :roles."
  []
  (merge (select-keys @store/author [:id :name]) (select-keys store/signed-in [:roles])))

(defn named?
  "Has the person said their name?"
  []
  (not (str/blank? (:name (current)))))

(defn ensure-name!
  "The person, named: as they are when Settings has their name; else with
   `typed` — asked inline before their first message, «your name, as
   colleagues will see it» — saved as Settings' name (the one written into the
   graphs they change, `ops/name-author`; saving also keeps the author id, so
   what they wrote stays theirs after a reload). nil while there is no name."
  [& [typed]]
  (cond (named?) (current)
        (and (not (str/blank? typed)) (store/set-author-name! typed)) (current)))
