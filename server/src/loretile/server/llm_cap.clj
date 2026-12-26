(ns loretile.server.llm-cap
  "The server's daily token cap for AI model calls ([:llm :daily-tokens],
   wiki/Code.md § Token budget) — every call through api/llm, whoever makes
   it: a browser, another person, an evals run. Counted per UTC day in the
   graphs file's `llm_spend` table (as the embedder's `spend`), so a restart
   does not reopen it. A call is admitted by holding its WORST case — the
   request's size (~3 bytes per token) plus its max_tokens — and settled to
   what the provider reports (else the request and reply sizes) when it
   answers. A call the provider REFUSED — an error with no usage, a
   connection never made — cost nothing and counts nothing; one that was SENT
   and never answered may have been billed and keeps its worst case. Past the
   cap, and when the count cannot be read, a call is refused (fails closed).
   With no cap every call is still counted, and none refused. The cap is ONE
   count across every provider ([:llm :providers]); each call is counted
   again under its provider (the row `<day>/<provider>`), for `usage`."
  (:require [clojure.data.json :as json]
            [loretile.server.config :as config]
            [loretile.server.llm-route :as route]
            [loretile.server.log :refer [log]]
            [loretile.server.projection :as proj])
  (:import (java.net ConnectException)
           (java.net.http HttpConnectTimeoutException)
           (java.nio.charset StandardCharsets)
           (java.time Instant LocalDate ZoneOffset)
           (javax.net.ssl SSLHandshakeException)))

(def ^:private table "llm_spend")

(defonce clock (atom #(Instant/now)))   ; tests put another clock here

(defn- today [] (LocalDate/ofInstant ^Instant (@clock) ZoneOffset/UTC))
(defn- resets [] (str (.plusDays (today) 1) "T00:00:00Z"))
(defn- estimate [n-bytes] (quot (+ n-bytes 2) 3))

(defn- json-of [^bytes b] (try (json/read-str (String. b StandardCharsets/UTF_8)) (catch Exception _ nil)))

(defn worst
  "The most request `body` can cost: its size plus its max_tokens (else
   `max-output`, the provider's, else [:llm :max-output], else 4096)."
  [^bytes body & [max-output]]
  (let [mx (get (json-of body) "max_tokens")]
    (+ (estimate (alength body))
       (if (and (integer? mx) (pos? mx)) mx (or max-output (config/get-in-config [:llm :max-output]) 4096)))))

(defn unsent?
  "Did a call fail with `e` before its request left — no connection made?"
  [e]
  (or (instance? ConnectException e) (instance? HttpConnectTimeoutException e) (instance? SSLHandshakeException e)))

(defn used
  "What reply `resp` (bytes) with `status` cost for request bytes `req`: the
   provider's usage (Anthropic's input/output and cache tokens, OpenAI's
   prompt/completion or total); without one, an answer is estimated from both
   sizes and a refusal (429, 401, 5xx …) cost nothing — but a gateway that
   gave up waiting (408, 504) may have had the model at work: nil, the worst
   case stays."
  [^bytes req ^bytes resp status]
  (let [u (get (json-of resp) "usage")
        n (fn [& ks] (let [vs (keep #(let [v (get u %)] (when (integer? v) v)) ks)] (when (seq vs) (reduce + vs))))]
    (or (n "total_tokens")
        (n "input_tokens" "output_tokens" "cache_creation_input_tokens" "cache_read_input_tokens")
        (n "prompt_tokens" "completion_tokens")
        (cond (<= 200 status 299) (estimate (+ (alength req) (alength resp)))
              (#{408 504} status) nil
              :else 0))))

(def ^:private lock (Object.))
(defonce ^:private closed-day (atom nil))

(defn- row [day provider] (str day "/" provider))

(defn admit!
  "Hold `n` tokens against today's cap → {:day :held :provider} to `settle!`
   with, or {:refused code} — \"llm-daily-cap\" past the cap,
   \"llm-cap-unreadable\" when the count cannot be read or written while a
   cap is set. `provider` (default \"default\") is counted on its own too."
  [db n & [provider]]
  (let [cap (config/get-in-config [:llm :daily-tokens])
        day (str (today))]
    (locking lock
      (try (if (and cap (> (+ (proj/spent db table day) n) cap))
             (do (when-not (= day @closed-day)
                   (reset! closed-day day)
                   (log "llm cap reached:" cap "tokens on" day "(UTC) — calls are refused until tomorrow"))
                 {:refused "llm-daily-cap"})
             (let [pn (or provider "default")]
               (proj/spend! db table day n)
               (proj/spend! db table (row day pn) n)
               {:day day :held n :provider pn}))
           (catch Exception e
             (log "llm cap: the count cannot be read —" (.getMessage e))
             (if cap {:refused "llm-cap-unreadable"} {}))))))

(defn settle!
  "A call admitted by `admit!` cost `n`: the day it was held on counts that
   (nil: not known — what was held stays)."
  [db {:keys [day held provider]} n]
  (when (and day n)
    (try (proj/spend! db table day (- n held))
         (proj/spend! db table (row day provider) (- n held))
         (catch Exception e (log "llm cap: a call's cost not recorded —" (.getMessage e))))))

(defn usage
  "Today: {:used :cap :resets :providers {name used}} (cap nil: none set;
   :providers each one a task routes to); throws when the count cannot be
   read."
  [db]
  (let [day (str (today))]
    {:used (proj/spent db table day)
     :cap (config/get-in-config [:llm :daily-tokens])
     :resets (resets)
     :providers (into {} (for [p (route/providers-used (config/get-in-config [:llm]))] [p (proj/spent db table (row day p))]))}))

(defn spend-rows
  "Every `llm_spend` row of the UTC days `from`..`to` (\"YYYY-MM-DD\", both
   included), sorted: [[row tokens]] — a day's own row `<day>` and its
   providers' `<day>/<provider>` (the KPI page, loretile.server.kpi)."
  [db from to]
  (proj/rows db (str "SELECT day, tokens FROM " table " WHERE day >= ? AND day < ? ORDER BY day") from (str to "~")))
