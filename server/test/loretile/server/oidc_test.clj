(ns loretile.server.oidc-test
  "Sign-in through the identity provider (loretile.server.oidc): a Bearer JWT
   names the person only when the IdP signed it, for us, and it is still valid."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [loretile.server.config :as config]
            [loretile.server.oidc :as oidc]
            [loretile.server.people :as people])
  (:import (java.nio.charset StandardCharsets)
           (java.security KeyPairGenerator Signature)
           (java.util Base64)))

(def ^:private iss "https://login.acme.test")
(def ^:private cfg {:auth {:bearer true :issuer iss :client-id "loretile" :roles-claim "roles"}})

(defn- b64 [^bytes b] (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) b))
(defn- b64s [s] (b64 (.getBytes ^String s StandardCharsets/UTF_8)))
(defn- big [^java.math.BigInteger n] (let [b (.toByteArray n)] (b64 (if (zero? (aget b 0)) (java.util.Arrays/copyOfRange b 1 (alength b)) b))))

(def ^:private kp (.generateKeyPair (doto (KeyPairGenerator/getInstance "RSA") (.initialize 2048))))
(def ^:private other (.generateKeyPair (doto (KeyPairGenerator/getInstance "RSA") (.initialize 2048))))

(defn- jwt
  "A token with `claims`, signed by key pair `k` (default: the IdP's), header `hd`."
  [claims & {:keys [k hd] :or {k kp hd {"alg" "RS256" "kid" "k1"}}}]
  (let [si (str (b64s (json/write-str hd)) "." (b64s (json/write-str claims)))
        sig (.sign (doto (Signature/getInstance "SHA256withRSA") (.initSign (.getPrivate k)) (.update (.getBytes si StandardCharsets/US_ASCII))))]
    (str si "." (b64 sig))))

(defn- claims [& kvs]
  (merge {"iss" iss "aud" "loretile" "sub" "s-42" "name" "Denis" "roles" ["viewer"]
          "exp" (+ 600 (quot (System/currentTimeMillis) 1000))}
         (apply hash-map kvs)))

(defn- person [token]
  (reset! @#'oidc/jwks* {:at 0 :keys {}})
  (reset! @#'oidc/discovery* nil)
  (with-redefs [config/get-in-config (fn [path] (get-in cfg path))
                oidc/get-json (fn [url]
                                (cond (str/ends-with? url "/.well-known/openid-configuration") {:jwks_uri (str iss "/jwks")}
                                      (str/ends-with? url "/jwks")
                                      {:keys [{:kty "RSA" :kid "k1" :use "sig" :n (big (.getModulus (.getPublic kp))) :e (big (.getPublicExponent (.getPublic kp)))}]}))]
    (oidc/bearer-person (str "Bearer " token))))

(deftest a-bearer-token-names-the-person
  (testing "signed by the IdP, for us, valid: the person, the roles from the claim"
    (let [p (person (jwt (claims)))]
      (is (re-matches #"u-[0-9a-f]{16}" (:id p)))
      (is (= "Denis" (:name p)))
      (is (= ["viewer"] (:roles p)))
      (is (= :bearer (:via (meta p))))
      (is (= (:id p) (:id (person (jwt (claims "name" "Renamed"))))) "the id is the subject's, not the name's")))
  (testing "refused: another key, another audience or issuer, expired, no subject"
    (is (nil? (person (jwt (claims) :k other))))
    (is (nil? (person (jwt (claims "aud" "someone-else")))))
    (is (nil? (person (jwt (claims "iss" "https://evil.test")))))
    (is (nil? (person (jwt (claims "exp" (- (quot (System/currentTimeMillis) 1000) 10))))))
    (is (nil? (person (jwt (claims "sub" ""))))))
  (testing "refused: an algorithm other than RS256 — «none» above all"
    (let [[h p] (str/split (jwt (claims)) #"\.")]
      (is (nil? (person (str (b64s (json/write-str {"alg" "none"})) "." p "."))))
      (is (nil? (person (str h "." p ".")))))
    (is (nil? (person (jwt (claims) :hd {"alg" "HS256" "kid" "k1"})))))
  (testing "a tampered payload breaks the signature"
    (let [[h _ s] (str/split (jwt (claims)) #"\.")]
      (is (nil? (person (str h "." (b64s (json/write-str (claims "roles" ["admin"]))) "." s))))))
  (testing "roles as one string are split"
    (is (= ["admin" "viewer"] (:roles (person (jwt (claims "roles" "admin viewer"))))))))

(deftest a-return-stays-on-the-site
  (is (= "/#/g/x" (#'oidc/safe-return "/#/g/x")))
  (is (= "/" (#'oidc/safe-return "//evil.test/")))
  (is (= "/" (#'oidc/safe-return "https://evil.test/")))
  (is (= "/" (#'oidc/safe-return "/\\evil.test")))
  (testing "a tab or a line break is nothing to a browser: «/<tab>/evil» is «//evil»"
    (doseq [c ["\t" "\n" "\r" "\u0000"]] (is (= "/" (#'oidc/safe-return (str "/" c "/evil.test/x"))))))
  (is (= "/" (#'oidc/safe-return (str "/#/" (apply str (repeat 3000 "x"))))) "longer than a sign-in carries: the start page, not a sign-in that never ends"))

(deftest a-sign-in-is-the-browsers-that-started-it
  (let [asked (atom [])
        idp (fn [f] (with-redefs [config/get-in-config (fn [path] (get-in {:auth {:oidc true :issuer iss :client-id "loretile" :client-secret "s" :public-url "https://l.test"}} path))
                                  oidc/get-json (fn [url] (swap! asked conj url) {:authorization_endpoint (str iss "/authorize") :token_endpoint "http://127.0.0.1:1/token"})]
                      (reset! @#'oidc/discovery* nil)
                      (f)))
        state-of (fn [{:keys [url]}] (second (re-find #"[?&]state=([^&]+)" url)))
        held (fn [{:keys [set-cookie]}] (first (str/split set-cookie #";")))
        back (fn [q header] (oidc/callback! (assoc q "code" "c") header))
        ;; past the check of who started it the code is swapped — here nobody answers: a refused connection
        started? (fn [l header] (try (back {"state" (state-of l)} header) false (catch java.io.IOException _ true)))]
    (idp (fn []
           (let [a (oidc/login "/#/g/x" nil) other (oidc/login "/" nil)]
             (testing "what the browser keeps: HttpOnly, this host alone, its key and nothing else"
               (is (re-matches #"__Host-loretile-login=[A-Za-z0-9_-]{43}; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=\d+" (:set-cookie a))))
             (testing "its callback is answered there, and in no other browser"
               (is (started? a (held a)))
               (is (:error (back {"state" (state-of a)} nil)) "a callback link sent to someone else")
               (is (= {:again "/"} (back {"state" (state-of a)} (held other))) "… who signs in here themself: as themself")
               (is (= {:again "/"} (back {"state" "x"} (held a)) (back {} (held a)))))
             (testing "one cookie, however many sign-ins it starts; each comes back to where it began"
               (let [ls (mapv #(oidc/login (str "/#/g/" %) (held a)) (range 60))]
                 (is (= #{(:set-cookie a)} (set (map :set-cookie ls))))
                 (is (every? #(started? % (held a)) ls))
                 (is (= "/#/g/59" (peek (#'oidc/login-of (subs (held a) 22) (state-of (peek ls))))))))
             (testing "after ten minutes it starts again, to the same place"
               (is (= {:again "/#/g/x"} (with-redefs [oidc/login-ttl-ms -1] (back {"state" (state-of a)} (held a)))))))))))

(deftest sign-in-not-set-up-refuses-to-start
  (with-redefs [config/get-in-config (fn [path] (get-in {:auth {:oidc true :issuer iss}} path))]
    (is (= [:public-url :client-id :client-secret] (oidc/missing))))
  (with-redefs [config/get-in-config (fn [path] (get-in {:auth {:bearer true :issuer iss}} path))]
    (is (= [:audience] (oidc/missing))))
  (with-redefs [config/get-in-config (fn [path] (get-in {:auth {:bearer true :issuer iss :client-id "x"}} path))]
    (is (empty? (oidc/missing)))))

(deftest a-cognito-id-token-names-the-person
  (testing "Cognito: groups in «cognito:groups», no name claim — the email names the person"
    (with-redefs [config/get-in-config (fn [path] (get-in {:auth {:roles-claim "cognito:groups"}} path))]
      (let [p (oidc/person-of {"iss" "https://cognito-idp.eu-central-1.amazonaws.com/eu-central-1_X" "sub" "5f1c…"
                               "aud" "app" "token_use" "id" "email" "anna@example.org" "email_verified" true
                               "cognito:username" "5f1c…" "cognito:groups" ["advisor" "flow-operator"]})]
        (is (= "anna@example.org" (:name p)))
        (is (= ["advisor" "flow-operator"] (:roles p)))
        (is (= "anna@example.org" (:email (meta p))))))))

(deftest sign-out-goes-to-the-logout-url-when-set
  (with-redefs [config/get-in-config (fn [path] (get-in {:auth {:oidc true :issuer iss :client-id "app"
                                                                :logout-url "https://x.auth.eu-central-1.amazoncognito.com/logout?client_id=app&logout_uri=https%3A%2F%2Fbox%2F"}} path))
                people/end-session! (fn [_] nil)]
    (is (= "https://x.auth.eu-central-1.amazoncognito.com/logout?client_id=app&logout_uri=https%3A%2F%2Fbox%2F"
           (oidc/logout! "__Host-loretile-session=abc")))))
