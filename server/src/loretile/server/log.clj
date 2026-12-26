(ns loretile.server.log
  (:import (java.time Instant)))

(defn log [& parts]
  (binding [*out* *err*]
    (println (str (Instant/now)) (apply str (interpose " " parts)))))

(defn passed-over
  "(f), or — it failed — `what` and why in the log, and nil: no graph's row, and
   no pass of the start, keeps the server from starting or the others from
   theirs (2026-12-26: one bad row, and it never came up again)."
  [what f]
  (try (f) (catch Throwable e (log what "passed over:" (or (ex-message e) (class e))))))
