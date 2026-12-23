(ns loretile.server.directory
  "A person's groups from the IdP's DIRECTORY (Flow's E9, wiki/Sign-In.md
   § 3b): `[:auth :directory]`, off while its `:source` is unset. ONE
   implementation per source:

   - \"cognito\" — AdminListGroupsForUser (paged by NextToken), signed with
     AWS Signature Version 4 written here (`authorization`; no AWS SDK in the
     core). The keys ONLY from AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY /
     AWS_SESSION_TOKEN — never config, never logged.
   - \"scim\" — GET <url>/Users?filter=<match> eq \"<value>\"&attributes=groups,
     Bearer from `:token-ref` (env:NAME | file:/path); groups[].display.

   `lookup` → {:groups [..]} | {:not-found true} (SCIM: also a user
   `active: false`) | {:error reason}: the reason
   names what failed (a status, a parse), never the person or a secret.
   Caching and the fallback are people/roles-of's."
  (:require [clojure.data.json :as json]
            [clojure.string :as str])
  (:import (java.net URI URLEncoder)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers)
           (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.time Duration ZoneOffset ZonedDateTime)
           (java.time.format DateTimeFormatter)
           (javax.crypto Mac)
           (javax.crypto.spec SecretKeySpec)))

;; --- AWS Signature Version 4 -------------------------------------------------------------

(defn- hex [^bytes b] (apply str (map #(format "%02x" %) b)))
(defn- sha256-hex [^String s] (hex (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s StandardCharsets/UTF_8))))
(defn- hmac ^bytes [^bytes k ^String s]
  (let [m (Mac/getInstance "HmacSHA256")] (.init m (SecretKeySpec. k "HmacSHA256")) (.doFinal m (.getBytes s StandardCharsets/UTF_8))))

(defn signing-key "SigV4's derived key for `date` (yyyyMMdd), `region`, `service`." ^bytes [secret date region service]
  (reduce hmac (.getBytes (str "AWS4" secret) StandardCharsets/UTF_8) [date region service "aws4_request"]))

(defn authorization
  "The SigV4 Authorization header of a request: `method`, `path` (\"/\"),
   `query` (canonical already, \"\" for none), `headers` {name value} — host
   and x-amz-date among them, every one signed —, `payload`, at `amz-date`
   (yyyyMMdd'T'HHmmss'Z'), with `access-key` / `secret-key`."
  [{:keys [method path query headers payload region service access-key secret-key amz-date]}]
  (let [hs (into (sorted-map) (map (fn [[k v]] [(str/lower-case (name k)) (str/trim (str v))])) headers)
        signed (str/join ";" (keys hs))
        creq (str/join "\n" [method path (or query "") (apply str (map (fn [[k v]] (str k ":" v "\n")) hs)) signed (sha256-hex (or payload ""))])
        date (subs amz-date 0 8)
        scope (str date "/" region "/" service "/aws4_request")
        sts (str/join "\n" ["AWS4-HMAC-SHA256" amz-date scope (sha256-hex creq)])]
    (str "AWS4-HMAC-SHA256 Credential=" access-key "/" scope ", SignedHeaders=" signed
         ", Signature=" (hex (hmac (signing-key secret-key date region service) sts)))))

;; --- the sources -------------------------------------------------------------------------

(def ^:private http (delay (-> (HttpClient/newBuilder) (.connectTimeout (Duration/ofSeconds 10)) .build)))

(defn- send! [^HttpRequest req]
  (let [r (.send ^HttpClient @http req (HttpResponse$BodyHandlers/ofString))]
    [(.statusCode r) (.body r)]))

(def ^:dynamic *env* "The environment the keys are read from (tests bind it)." nil)
(defn- env [n] (if *env* (get *env* n) (System/getenv n)))

(defn- cognito-page
  "One page of AdminListGroupsForUser → [status body]."
  [{:keys [region user-pool-id endpoint]} username next-token]
  (let [uri (URI. (or endpoint (str "https://cognito-idp." region ".amazonaws.com/")))
        payload (json/write-str (cond-> {"UserPoolId" user-pool-id "Username" username "Limit" 60} next-token (assoc "NextToken" next-token)))
        amz-date (.format (ZonedDateTime/now ZoneOffset/UTC) (DateTimeFormatter/ofPattern "yyyyMMdd'T'HHmmss'Z'"))
        tok (not-empty (env "AWS_SESSION_TOKEN"))
        hs (cond-> {"content-type" "application/x-amz-json-1.1" "host" (.getAuthority uri) "x-amz-date" amz-date
                    "x-amz-target" "AWSCognitoIdentityProviderService.AdminListGroupsForUser"}
             tok (assoc "x-amz-security-token" tok))
        auth (authorization {:method "POST" :path (or (not-empty (.getRawPath uri)) "/") :query "" :headers hs :payload payload
                             :region region :service "cognito-idp" :amz-date amz-date
                             :access-key (env "AWS_ACCESS_KEY_ID") :secret-key (env "AWS_SECRET_ACCESS_KEY")})
        b (reduce (fn [^java.net.http.HttpRequest$Builder b [k v]] (if (= "host" k) b (.header b k v)))
                  (-> (HttpRequest/newBuilder uri) (.timeout (Duration/ofSeconds 10))
                      (.POST (HttpRequest$BodyPublishers/ofString payload)) (.header "authorization" auth))
                  hs)]
    (send! (.build b))))

(defn- cognito [cfg person]
  (let [username ((if (= "email" (:username cfg)) :email :sub) person)]
    (cond
      (not (and (env "AWS_ACCESS_KEY_ID") (env "AWS_SECRET_ACCESS_KEY"))) {:error "cognito: AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY are not set"}
      (not (and (:region cfg) (:user-pool-id cfg))) {:error "cognito: [:auth :directory :region] and :user-pool-id are needed"}
      (str/blank? username) {:not-found true}
      :else
      (loop [token nil acc [] pages 0]
        (let [[st body] (cognito-page cfg username token)
              m (try (json/read-str body) (catch Exception _ nil))]
          (cond
            (and (= 400 st) (str/ends-with? (str (get m "__type")) "UserNotFoundException")) {:not-found true}
            (not= 200 st) {:error (str "cognito: HTTP " st (some->> (get m "__type") (str " ")))}
            (not (and (map? m) (or (nil? (get m "Groups")) (sequential? (get m "Groups"))))) {:error "cognito: not an AdminListGroupsForUser answer"}
            :else (let [acc (into acc (keep #(get % "GroupName")) (get m "Groups"))
                        nxt (not-empty (get m "NextToken"))]
                    (if (and nxt (< pages 50)) (recur nxt acc (inc pages)) {:groups acc}))))))))

(defn- token-of "A `:token-ref`'s token: env:NAME or file:/path." [ref]
  (let [ref (str ref)]
    (some-> (cond (str/starts-with? ref "env:") (env (subs ref 4))
                  (str/starts-with? ref "file:") (try (slurp (subs ref 5)) (catch Exception _ nil)))
            str/trim not-empty)))

(defn- scim [{:keys [url token-ref match by]} person]
  (let [v ((if (= "sub" by) :sub :email) person)
        tok (token-of token-ref)]
    (cond
      (str/blank? url) {:error "scim: [:auth :directory :url] is needed"}
      (nil? tok) {:error "scim: no token at [:auth :directory :token-ref]"}
      (str/blank? v) {:not-found true}
      :else
      (let [enc #(URLEncoder/encode (str %) StandardCharsets/UTF_8)
            q (str (or match "userName") " eq \"" (str/replace v "\"" "\\\"") "\"")
            uri (URI. (str (str/replace url #"/+$" "") "/Users?filter=" (enc q) "&attributes=groups,active"))
            [st body] (send! (-> (HttpRequest/newBuilder uri) (.timeout (Duration/ofSeconds 10)) .GET
                                 (.header "authorization" (str "Bearer " tok)) (.header "accept" "application/scim+json, application/json") .build))
            m (try (json/read-str body) (catch Exception _ nil))
            rs (get m "Resources")]
        (cond
          (not= 200 st) {:error (str "scim: HTTP " st)}
          (not (and (map? m) (or (nil? rs) (sequential? rs)))) {:error "scim: not a ListResponse"}
          (empty? rs) {:not-found true}
          ;; disabled in the IdP: gone, as one it does not know (people/gone?)
          (false? (get (first rs) "active")) {:not-found true}
          :else {:groups (vec (keep #(get % "display") (get (first rs) "groups")))})))))

(defn lookup
  "Person `person` ({:sub :email}) in directory `cfg` ([:auth :directory]) →
   {:groups} | {:not-found true} | {:error reason}."
  [cfg person]
  (try
    (case (:source cfg)
      "cognito" (cognito cfg person)
      "scim" (scim cfg person)
      {:error (str "unknown source " (pr-str (:source cfg)))})
    (catch Exception e {:error (str (:source cfg) ": " (.getSimpleName (class e)))})))
