(ns loretile.server.aws
  "AWS without an SDK: Signature Version 4 (`authorization`) — the Cognito
   directory's and the S3 file store's — and the CREDENTIALS a request is
   signed with (`credentials`): AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY /
   AWS_SESSION_TOKEN, else the ECS task role (AWS_CONTAINER_CREDENTIALS_*),
   else the EC2 instance role over IMDSv2 — never config, never logged."
  (:require [clojure.data.json :as json]
            [clojure.string :as str])
  (:import (java.net URI)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers)
           (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.time Duration Instant ZoneOffset ZonedDateTime)
           (java.time.format DateTimeFormatter)
           (javax.crypto Mac)
           (javax.crypto.spec SecretKeySpec)))

(defn hex [^bytes b] (apply str (map #(format "%02x" %) b)))
(defn sha256-hex [^String s] (hex (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s StandardCharsets/UTF_8))))
(defn- hmac ^bytes [^bytes k ^String s]
  (let [m (Mac/getInstance "HmacSHA256")] (.init m (SecretKeySpec. k "HmacSHA256")) (.doFinal m (.getBytes s StandardCharsets/UTF_8))))

(defn signing-key "SigV4's derived key for `date` (yyyyMMdd), `region`, `service`." ^bytes [secret date region service]
  (reduce hmac (.getBytes (str "AWS4" secret) StandardCharsets/UTF_8) [date region service "aws4_request"]))

(defn amz-date "Now as SigV4 writes it (yyyyMMdd'T'HHmmss'Z')." []
  (.format (ZonedDateTime/now ZoneOffset/UTC) (DateTimeFormatter/ofPattern "yyyyMMdd'T'HHmmss'Z'")))

(defn signature-of
  "SigV4's signature of a canonical request → {:signed :scope :signature}."
  [{:keys [method path query headers payload-hash region service secret-key amz-date]}]
  (let [hs (into (sorted-map) (map (fn [[k v]] [(str/lower-case (name k)) (str/trim (str v))])) headers)
        signed (str/join ";" (keys hs))
        creq (str/join "\n" [method path (or query "") (apply str (map (fn [[k v]] (str k ":" v "\n")) hs)) signed payload-hash])
        date (subs amz-date 0 8)
        scope (str date "/" region "/" service "/aws4_request")
        sts (str/join "\n" ["AWS4-HMAC-SHA256" amz-date scope (sha256-hex creq)])]
    {:signed signed :scope scope :signature (hex (hmac (signing-key secret-key date region service) sts))}))

(defn authorization
  "The SigV4 Authorization header of a request: `method`, `path` (\"/\",
   URI-encoded already), `query` (canonical already, \"\" for none), `headers`
   {name value} — host and x-amz-date among them, every one signed —, the
   `payload` (its SHA-256 hashed here) or its `payload-hash` given (S3's
   x-amz-content-sha256), at `amz-date`, with `access-key` / `secret-key`."
  [{:keys [method path query headers payload payload-hash region service access-key secret-key amz-date]}]
  (let [{:keys [signed scope signature]} (signature-of {:method method :path path :query query :headers headers
                                                        :payload-hash (or payload-hash (sha256-hex (or payload "")))
                                                        :region region :service service :secret-key secret-key :amz-date amz-date})]
    (str "AWS4-HMAC-SHA256 Credential=" access-key "/" scope ", SignedHeaders=" signed ", Signature=" signature)))

(defn uri-encode
  "A string as SigV4 encodes a URI part (RFC 3986): every byte but
   A-Z a-z 0-9 - . _ ~ percent-encoded (a space %20, never +); a path is
   encoded segment by segment."
  [s]
  (apply str (for [b (.getBytes (str s) StandardCharsets/UTF_8)
                   :let [c (char (bit-and b 0xff))]]
               (if (or (<= (int \a) (int c) (int \z)) (<= (int \A) (int c) (int \Z)) (<= (int \0) (int c) (int \9)) (#{\- \. \_ \~} c))
                 (str c)
                 (format "%%%02X" (bit-and b 0xff))))))

(defn canonical-query "Query parameters {name value} as SigV4 orders and encodes them: by encoded name, then value." [m]
  (str/join "&" (map (fn [[k v]] (str k "=" v)) (sort (for [[k v] m] [(uri-encode (name k)) (uri-encode (str v))])))))

(defn presign
  "A PRESIGNED request (SigV4 in the query string): `method` on `url` (its
   path URI-encoded already; `host` its authority as signed), `query`
   {name value} more parameters (partNumber, uploadId,
   response-content-disposition …), `headers` {name value} the client MUST
   send as they are (signed — x-amz-checksum-sha256, the SSE ones), valid
   `expires` seconds, with credentials `creds` ({:access-key :secret-key
   :token?}) → the full URL."
  [{:keys [method url host path query headers region service expires creds at]}]
  (let [date (or at (amz-date))
        scope (str (subs date 0 8) "/" region "/" service "/aws4_request")
        q (cond-> (merge query {"X-Amz-Algorithm" "AWS4-HMAC-SHA256" "X-Amz-Credential" (str (:access-key creds) "/" scope)
                                "X-Amz-Date" date "X-Amz-Expires" (str expires)
                                "X-Amz-SignedHeaders" (str/join ";" (sort (map str/lower-case (keys (assoc headers "host" host)))))})
            (:token creds) (assoc "X-Amz-Security-Token" (:token creds)))
        {:keys [signature]} (signature-of {:method method :path path :query (canonical-query q) :headers (assoc headers "host" host)
                                           :payload-hash "UNSIGNED-PAYLOAD" :region region :service service
                                           :secret-key (:secret-key creds) :amz-date date})]
    (str url "?" (canonical-query q) "&X-Amz-Signature=" signature)))

;; --- credentials -------------------------------------------------------------------------

(def ^:dynamic *env* "The environment credentials are read from (tests bind it)." nil)
(defn env [n] (if *env* (get *env* n) (System/getenv n)))

(def ^:private http (delay (-> (HttpClient/newBuilder) (.connectTimeout (Duration/ofSeconds 2)) .build)))

(defn- fetch [^HttpRequest req]
  (let [r (.send ^HttpClient @http req (HttpResponse$BodyHandlers/ofString))]
    (when (= 200 (.statusCode r)) (.body r))))

(defn- role-keys
  "A role's keys as ECS and EC2 answer them ({AccessKeyId SecretAccessKey Token Expiration})."
  [body]
  (when-let [m (some-> body json/read-str)]
    {:access-key (get m "AccessKeyId") :secret-key (get m "SecretAccessKey") :token (get m "Token")
     :expires (some-> (get m "Expiration") Instant/parse .toEpochMilli)}))

(defn- ecs-keys []
  (let [rel (env "AWS_CONTAINER_CREDENTIALS_RELATIVE_URI") full (env "AWS_CONTAINER_CREDENTIALS_FULL_URI")]
    (when (or rel full)
      (role-keys (fetch (cond-> (-> (HttpRequest/newBuilder (URI. (or full (str "http://169.254.170.2" rel)))) (.timeout (Duration/ofSeconds 2)) .GET)
                          (env "AWS_CONTAINER_AUTHORIZATION_TOKEN") (.header "Authorization" (env "AWS_CONTAINER_AUTHORIZATION_TOKEN"))
                          true .build))))))

(defn- imds-keys
  "The EC2 instance role over IMDSv2: a session token first, then the role's name, then its keys."
  []
  (let [base "http://169.254.169.254/latest"
        get! (fn [tok path] (fetch (-> (HttpRequest/newBuilder (URI. (str base path))) (.timeout (Duration/ofSeconds 2)) .GET
                                       (.header "X-aws-ec2-metadata-token" tok) .build)))]
    (when-let [tok (fetch (-> (HttpRequest/newBuilder (URI. (str base "/api/token"))) (.timeout (Duration/ofSeconds 2))
                              (.PUT (HttpRequest$BodyPublishers/noBody)) (.header "X-aws-ec2-metadata-token-ttl-seconds" "21600") .build))]
      (when-let [role (some-> (get! tok "/meta-data/iam/security-credentials/") str/split-lines first str/trim not-empty)]
        (role-keys (get! tok (str "/meta-data/iam/security-credentials/" role)))))))

(defonce ^:private cached (atom nil))     ; the role's keys last fetched
(defonce ^:private failed-at (atom 0))   ; when a fetch last failed: not asked again for `retry-ms`
(def ^:private retry-ms 30000)

(defn credentials
  "{:access-key :secret-key :token?} to sign with — the environment's keys,
   else the ECS task role, else the EC2 instance role. A role's keys are
   fetched again five minutes before they expire; a fetch that fails keeps
   the cached keys while they are still valid, and is not tried again for
   30 s (no call waits out the metadata timeouts each time). → nil: none."
  []
  (if (and (env "AWS_ACCESS_KEY_ID") (env "AWS_SECRET_ACCESS_KEY"))
    {:access-key (env "AWS_ACCESS_KEY_ID") :secret-key (env "AWS_SECRET_ACCESS_KEY") :token (not-empty (env "AWS_SESSION_TOKEN"))}
    (let [t (System/currentTimeMillis)
          c @cached
          valid (when (and c (> (or (:expires c) 0) t)) c)]
      (cond
        (and valid (> (:expires c) (+ t 300000))) c
        (< (- t @failed-at) retry-ms) valid
        :else (if-let [k (try (or (ecs-keys) (imds-keys)) (catch Exception _ nil))]
                (reset! cached k)
                (do (reset! failed-at t) valid))))))
