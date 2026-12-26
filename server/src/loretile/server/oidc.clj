(ns loretile.server.oidc
  "Sign-in through the company's identity provider: OpenID Connect, the
   authorization code flow with PKCE, this server the confidential client
   (wiki/Sign-In.md § 2). On with [:auth :oidc]. The browser never sees a
   token from the IdP: the server swaps the code for the ID token on a request
   its client secret authenticates, reads the claims, drops every token and
   keeps a session — a random id in an HttpOnly cookie, only its hash kept
   (loretile.server.people: the `sessions` table, so a restart signs nobody
   out; the person into `people` at every sign-in).

   The person it makes is the one the header mode makes (main/person):
   {:id \"u-<16 hex>\" :name :roles} — the id from issuer + subject, the roles
   from [:auth :roles-claim], so «viewer» and «admin» mean the same in both."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [loretile.server.config :as config]
            [loretile.server.people :as people])
  (:import (java.net URI URLEncoder)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers)
           (java.nio.charset StandardCharsets)
           (java.math BigInteger)
           (java.security KeyFactory MessageDigest SecureRandom Signature)
           (java.security.spec RSAPublicKeySpec)
           (java.time Duration)
           (java.util Arrays Base64)
           (javax.crypto Cipher)
           (javax.crypto.spec GCMParameterSpec SecretKeySpec)))

(defn on? "Sign-in here: the login flow and its session cookie." [] (boolean (config/get-in-config [:auth :oidc])))
(defn bearer? "An OAuth2 access token (a JWT the IdP signed) names the person." [] (boolean (config/get-in-config [:auth :bearer])))

(defn missing
  "What sign-in cannot work without — a server started with one missing refuses
   to start (main/-main), never open by accident: the login flow needs all four;
   bearer tokens the issuer and an audience (theirs, else the client id)."
  []
  (let [blank? #(str/blank? (str (config/get-in-config [:auth %])))]
    (vec (distinct (concat (when (on?) (filter blank? [:public-url :issuer :client-id :client-secret]))
                           (when (bearer?) (concat (filter blank? [:issuer])
                                                   (when (and (blank? :audience) (blank? :client-id)) [:audience]))))))))

(def ^:private http (delay (-> (HttpClient/newBuilder) (.connectTimeout (Duration/ofSeconds 10)) .build)))
(def ^:private rng (SecureRandom.))

(defn- b64url [^bytes b] (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) b))
(defn- b64d ^bytes [^String s] (.decode (Base64/getUrlDecoder) s))
(defn- random [] (let [b (byte-array 32)] (.nextBytes ^SecureRandom rng b) (b64url b)))
(defn- sha256 ^bytes [^String s] (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s StandardCharsets/UTF_8)))
(defn- hex [^bytes b] (apply str (map #(format "%02x" %) b)))
(defn- enc [s] (URLEncoder/encode (str s) StandardCharsets/UTF_8))
(defn- query [m] (str/join "&" (for [[k v] m] (str (enc (name k)) "=" (enc v)))))
(defn- base [] (str/replace (str (config/get-in-config [:auth :public-url])) #"/+$" ""))
(defn redirect-uri [] (str (base) "/auth/callback"))

;; --- the IdP's discovery document, cached an hour -----------------------------------------

(defonce ^:private discovery* (atom nil))   ; {:issuer :at :doc}

(defn- get-json [^String url]
  (let [r (.send ^HttpClient @http (-> (HttpRequest/newBuilder (URI. url)) (.timeout (Duration/ofSeconds 10)) .GET .build)
                 (HttpResponse$BodyHandlers/ofString))]
    (when-not (= 200 (.statusCode r)) (throw (ex-info (str "the identity provider answered " (.statusCode r) " for " url) {})))
    (json/read-str (.body r) :key-fn keyword)))

(defn- discovery []
  (let [iss (str/replace (config/get-in-config [:auth :issuer]) #"/+$" "")
        {:keys [issuer at doc]} @discovery*]
    (if (and (= iss issuer) (< (- (System/currentTimeMillis) at) 3600000))
      doc
      (let [doc (get-json (str iss "/.well-known/openid-configuration"))]
        (reset! discovery* {:issuer iss :at (System/currentTimeMillis) :doc doc})
        doc))))

;; --- a login in flight: kept by the BROWSER that started it, 10 minutes --------------------
;; The `state` that goes to the IdP and back IS the sign-in — begun.verifier.nonce.return —
;; sealed with the key one cookie of this browser holds. So the callback answers only
;; the browser that started it (a callback link sent to someone else signs nobody in),
;; any number of tabs sign in at once, the cookie stays the same 43 characters, and the
;; server keeps nothing a flood of /auth/login could fill.

(def ^:private login-ttl-ms 600000)
(def ^:private login-cookie "__Host-loretile-login")

(defn- cookie-line [cname value max-age]
  (str cname "=" value "; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=" max-age))

(defn- cookie-of "The value of cookie `cname` in Cookie header `header`, or nil." [header cname]
  (some (fn [part] (let [[k v] (str/split (str/trim part) #"=" 2)] (when (= k cname) v)))
        (str/split (str header) #";")))

(defn- safe-return
  "Only a path on this site: «/…», never «//…» (off the site) nor one with a
   backslash or a control character, which a browser reads as if it were not
   there («/<tab>/evil» is «//evil») — else «/». So is one too long to travel
   through the IdP and back in a URL."
  [r]
  (let [r (str r)] (if (and (re-matches #"/(?!/)[^\\\p{Cntrl}]*" r) (<= (alength (.getBytes r StandardCharsets/UTF_8)) 1000)) r "/")))

(defn- login-key "The key this browser (its Cookie header) seals its sign-ins with, or nil." [header]
  (let [k (cookie-of header login-cookie)] (when (re-matches #"[A-Za-z0-9_-]{43}" (str k)) k)))

(defn- cipher ^Cipher [mode k iv]
  (doto (Cipher/getInstance "AES/GCM/NoPadding") (.init (int mode) (SecretKeySpec. (sha256 k) "AES") (GCMParameterSpec. 128 iv))))

(defn login
  "Where GET /auth/login sends the browser whose Cookie header is `header`:
   {:url the IdP's authorization endpoint, with a fresh state, nonce and PKCE
   challenge, :set-cookie the key it keeps}; `return` — where to land after."
  [return header]
  (let [k (or (login-key header) (random)) verifier (random) nonce (random)
        iv (byte-array 12) _ (.nextBytes ^SecureRandom rng iv)
        said (str/join "." [(System/currentTimeMillis) verifier nonce (safe-return return)])
        state (b64url (byte-array (concat iv (.doFinal (cipher Cipher/ENCRYPT_MODE k iv) (.getBytes said StandardCharsets/UTF_8)))))]
    {:url (str (:authorization_endpoint (discovery)) "?"
               (query {:response_type "code" :client_id (config/get-in-config [:auth :client-id])
                       :redirect_uri (redirect-uri) :scope (config/get-in-config [:auth :scopes])
                       :state state :nonce nonce :code_challenge (b64url (sha256 verifier)) :code_challenge_method "S256"}))
     :set-cookie (cookie-line login-cookie k 31536000)}))

(defn- login-of
  "The sign-in started as `state` with a browser's key `k`: [begun verifier
   nonce return], or nil — none, or another browser's."
  [k state]
  (try (let [b (b64d state)]
         (str/split (String. (.doFinal (cipher Cipher/DECRYPT_MODE k (Arrays/copyOf b 12)) b 12 (- (alength b) 12)) StandardCharsets/UTF_8)
                    #"\." 4))
       (catch Exception _ nil)))

;; --- sessions: sha256(id) → the person, in loretile.server.people ----------------------------

(def cookie-name "__Host-loretile-session")

(defn- claims
  "The ID token's payload. Its signature is not checked: the token came straight
   from the token endpoint over TLS on a request our client secret authenticated
   (OIDC Core § 3.1.3.7)."
  [^String id-token]
  (let [[_ payload] (str/split id-token #"\.")]
    (json/read-str (String. (.decode (Base64/getUrlDecoder) ^String payload) StandardCharsets/UTF_8))))

(defn person-of
  "The person a set of ID-token claims names: {:id :name :roles}, its meta
   what `people` keeps of them — {:issuer :sub :email :oid} (oid: Entra's)."
  [c]
  (let [roles (get c (config/get-in-config [:auth :roles-claim]))]
    (with-meta
      {:id (str "u-" (subs (hex (sha256 (str (get c "iss") "\n" (get c "sub")))) 0 16))
       :name (or (some #(not-empty (str (get c %))) ["name" "preferred_username" "email"]) (str (get c "sub")))
       :roles (->> (cond (sequential? roles) roles (string? roles) (str/split roles #"[,\s]+") :else [])
                   (map str) (remove str/blank?) vec)}
      {:issuer (get c "iss") :sub (some-> (get c "sub") str) :email (some-> (get c "email") str not-empty)
       :oid (some-> (get c "oid") str)})))

(defn refusal
  "Why the person claims `c` name is not admitted here — nil when they are
   (wiki/Sign-In.md § 2 step 4). Each rule only when set: [:auth :allowed-domains]
   — a verified email in one of them; [:auth :allowed-groups] — the roles claim
   shares one with it."
  [c]
  (let [{:keys [allowed-domains allowed-groups]} (config/get-in-config [:auth])
        email (str/lower-case (str (get c "email")))
        domain (second (re-find #"@([^@\s]+)$" email))]
    (cond
      (and (seq allowed-domains) (not (contains? #{true "true"} (get c "email_verified"))))
      "the identity provider has not verified your email address, and this site admits people by their email domain"
      (and (seq allowed-domains) (not (some #(= domain (str/lower-case (str/trim %))) allowed-domains)))
      (str "this site does not admit " (if domain (str "the email domain «" domain "»") "people without an email address"))
      (and (seq allowed-groups) (not (some (set allowed-groups) (:roles (person-of c)))))
      "you are in none of the groups this site admits")))

(defn- problem
  "Why claims `c` are not a token for this server — nil when they are. `aud`:
   who it must be for; `nonce` (the login flow's): the sign-in it answers."
  [c aud nonce]
  (let [iss (str/replace (str (config/get-in-config [:auth :issuer])) #"/+$" "")
        a (get c "aud")
        now (System/currentTimeMillis)]
    (cond (not= iss (str/replace (str (get c "iss")) #"/+$" "")) "the token's issuer is not ours"
          (not (if (sequential? a) (some #{aud} a) (= a aud))) "the token is not for this client"
          (not (and (number? (get c "exp")) (> (* 1000 (long (get c "exp"))) now))) "the token has expired"
          (and (number? (get c "nbf")) (> (* 1000 (long (get c "nbf"))) (+ now 60000))) "the token is not valid yet"
          (and nonce (not= nonce (get c "nonce"))) "the token answers another sign-in"
          (str/blank? (str (get c "sub"))) "the token names nobody")))

(defn callback!
  "GET /auth/callback?code&state from the browser whose Cookie header is
   `header` → {:cookie value :max-age s :return path} on a sign-in it started
   (`login`), else {:error why} — or {:again path}: a browser that signs in
   here, but this sign-in is too old, or another tab's first one took the
   place of its key: a new one is started, which its key will open."
  [{:strs [code state error]} header]
  (let [k (login-key header)
        [begun verifier nonce return] (when k (login-of k state))]
    (cond
      error {:error (str "the identity provider refused: " error)}
      (nil? k) {:error "this sign-in was not started in this browser — sign in again"}
      (or (nil? begun) (< (+ (parse-long begun) login-ttl-ms) (System/currentTimeMillis))) {:again (or return "/")}
      :else
      (let [{:keys [client-id client-secret]} (config/get-in-config [:auth])
            basic (.encodeToString (Base64/getEncoder) (.getBytes (str (enc client-id) ":" (enc client-secret)) StandardCharsets/UTF_8))
            r (.send ^HttpClient @http
                     (-> (HttpRequest/newBuilder (URI. (:token_endpoint (discovery))))
                         (.timeout (Duration/ofSeconds 15))
                         (.header "Content-Type" "application/x-www-form-urlencoded")
                         (.header "Authorization" (str "Basic " basic))
                         (.POST (HttpRequest$BodyPublishers/ofString
                                 (query {:grant_type "authorization_code" :code code :redirect_uri (redirect-uri) :code_verifier verifier})))
                         .build)
                     (HttpResponse$BodyHandlers/ofString))
            tok (when (= 200 (.statusCode r)) (json/read-str (.body r)))
            c (some-> (get tok "id_token") claims)]
        (if-let [why (if c (problem c (config/get-in-config [:auth :client-id]) nonce) (str "the identity provider gave no ID token (" (.statusCode r) ")"))]
          {:error why}
          (if-let [why (refusal c)]
            {:error why}
            (let [id (random)
                  hours (config/get-in-config [:auth :session-hours])
                  p (person-of c)]
              (people/signed-in! p)
              (people/session! (hex (sha256 id)) p (+ (System/currentTimeMillis) (* hours 3600000)))
              {:cookie id :max-age (* hours 3600) :return return})))))))

;; --- bearer tokens: a JWT the IdP signed (RS256), checked against its keys --------------
;; Agents and other systems — or a gateway — send Authorization: Bearer <JWT>. The
;; signature against the IdP's published keys (jwks_uri; fetched again for a key id
;; not seen, at most once a minute), then issuer, audience, expiry: the person its
;; claims name, as a signed-in one. ponytail: RS256 only — what Keycloak, Entra,
;; Okta and Auth0 sign with by default; ES256 is a DER conversion away when asked.

(defonce ^:private jwks* (atom {:at 0 :keys {}}))   ; kid → PublicKey

(defn- rsa-key [{:keys [n e]}]
  (.generatePublic (KeyFactory/getInstance "RSA")
                   (RSAPublicKeySpec. (BigInteger. 1 (b64d n)) (BigInteger. 1 (b64d e)))))

(defn- signing-key
  "The IdP's key `kid` (nil: its only RSA key), fetched again when not known."
  [kid]
  (let [find (fn [ks] (if kid (get ks kid) (when (= 1 (count ks)) (val (first ks)))))]
    (or (find (:keys @jwks*))
        (when (> (- (System/currentTimeMillis) (:at @jwks*)) 60000)
          (let [ks (into {} (for [k (:keys (get-json (:jwks_uri (discovery))))
                                  :when (and (= "RSA" (:kty k)) (not= "enc" (:use k)))]
                              [(:kid k) (rsa-key k)]))]
            (reset! jwks* {:at (System/currentTimeMillis) :keys ks})
            (find ks))))))

(defn token-person
  "The person a Bearer JWT `token` names — its signature, issuer, audience
   ([:auth :audience], else the client id) and expiry checked — or nil."
  [^String token]
  (let [[h p sig :as parts] (str/split (str token) #"\.")]
    (when (= 3 (count parts))
      (try
        (let [hd (json/read-str (String. (b64d h) StandardCharsets/UTF_8))
              c (json/read-str (String. (b64d p) StandardCharsets/UTF_8))
              k (when (= "RS256" (get hd "alg")) (signing-key (get hd "kid")))
              ok? (and k (let [v (doto (Signature/getInstance "SHA256withRSA") (.initVerify k)
                                   (.update (.getBytes (str h "." p) StandardCharsets/US_ASCII)))]
                           (.verify v (b64d sig))))
              aud (or (not-empty (config/get-in-config [:auth :audience])) (config/get-in-config [:auth :client-id]))]
          (when (and ok? (nil? (problem c aud nil)) (nil? (refusal c)))
            (vary-meta (person-of c) assoc :via :bearer)))
        (catch Exception _ nil)))))

(defn bearer-person
  "The person of an Authorization header «Bearer <JWT>», or nil."
  [header]
  (when-let [t (second (re-find #"^Bearer\s+([A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+)$" (str header)))]
    (token-person t)))

(defn session-person
  "The person of the request whose Cookie header is `header`, or nil."
  [header]
  (when-let [id (cookie-of header cookie-name)] (people/session (hex (sha256 id)))))

(defn logout!
  "The session of Cookie header `header` ended → where the browser goes next:
   [:auth :logout-url] when set (an IdP whose discovery names no logout, e.g.
   Cognito's /logout?client_id=…&logout_uri=…), else the IdP's
   end_session_endpoint when it has one, else the site."
  [header]
  (when-let [id (cookie-of header cookie-name)] (people/end-session! (hex (sha256 id))))
  (or (not-empty (config/get-in-config [:auth :logout-url]))
      (if-let [end (try (:end_session_endpoint (discovery)) (catch Exception _ nil))]
        (str end "?" (query {:client_id (config/get-in-config [:auth :client-id]) :post_logout_redirect_uri (str (base) "/")}))
        "/")))

(defn set-cookie [value max-age] (cookie-line cookie-name value max-age))
