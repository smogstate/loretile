(ns loretile.server.ticket
  "E18 TICKETS (wiki/Cards.md § 7): a short-lived proof Loretile signs that
   a signed-in person is who a browser → client call says. The format is a
   plain JWT, so a client in any language verifies it with its JWT library:

     header  {\"alg\": \"HS256\", \"typ\": \"JWT\"}
     payload {\"sub\": \"u-…\" (the person), \"aud\": \"<client name>\",
              \"iat\": seconds, \"exp\": seconds (≤ 5 min after iat), \"nonce\": \"<32 hex>\",
              \"roles\": [the person's roles in force — people/roles-of, narrowed to an active role] (optional),
              \"acting\": \"<role>\" — the role they narrowed themself to (optional; pass it as the cards door's `acting`),
              \"locale\": \"ru|de|en\" — the language the person reads (optional; answer in it)}
     HMAC-SHA256 over «header.payload» (base64url, no padding) with the
     client's key, [:clients <name> :ticket-key] — shared by the two only.

   The client checks the signature, `aud` its own name, `exp` not past, `iat`
   not more than a minute ahead of its clock, and
   keeps each `nonce` until its `exp` to refuse a replay; then it passes
   `sub` as `on-behalf-of`. `verify` does all of it — this namespace needs
   only the JDK, so a JVM client can copy it whole."
  (:require [clojure.data.json :as json]
            [clojure.string :as str])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest SecureRandom)
           (java.util Base64)
           (javax.crypto Mac)
           (javax.crypto.spec SecretKeySpec)))

(def max-seconds "A ticket's longest life." 300)

(defn- b64 ^String [^bytes b] (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) b))
(defn- unb64 ^bytes [^String s] (.decode (Base64/getUrlDecoder) s))
(defn- utf8 ^bytes [^String s] (.getBytes s StandardCharsets/UTF_8))

(defn- hmac ^bytes [^String k ^String text]
  (let [m (Mac/getInstance "HmacSHA256")]
    (.init m (SecretKeySpec. (utf8 k) "HmacSHA256"))
    (.doFinal m (utf8 text))))

(defn sign
  "A ticket for person `sub` to client `aud`, signed with `key`, living
   `seconds` (at most `max-seconds`) from `now` (epoch ms); `roles` (their
   groups) and `acting` (their active role) and `locale` signed claims when given."
  [key {:keys [sub aud seconds now roles acting locale] :or {seconds 120}}]
  (let [iat (quot (or now (System/currentTimeMillis)) 1000)
        nonce (let [b (byte-array 16)] (.nextBytes (SecureRandom.) b) (apply str (map #(format "%02x" %) b)))
        text (str (b64 (utf8 (json/write-str {"alg" "HS256" "typ" "JWT"}))) "."
                  (b64 (utf8 (json/write-str (cond-> {"sub" sub "aud" aud "iat" iat "exp" (+ iat (min seconds max-seconds)) "nonce" nonce}
                                                  (some? roles) (assoc "roles" (vec roles))
                                                  (some? acting) (assoc "acting" (str acting))
                                                  (some? locale) (assoc "locale" (str locale)))))))]
    (str text "." (b64 (hmac key text)))))

(defn verify
  "Ticket `t` checked for client `aud` with `key` at `now` (epoch ms) →
   {:sub :aud :exp :iat :nonce :roles? :acting? :locale?}, or {:error why}. `nonces`: an atom of
   {nonce exp} this client keeps — a nonce seen before is a replay (the
   expired ones are dropped as it goes)."
  [key t {:keys [aud now nonces]}]
  (let [now-s (quot (or now (System/currentTimeMillis)) 1000)
        [h p s :as parts] (str/split (str t) #"\." -1)]
    (if (not= 3 (count parts))
      {:error "not a ticket"}
      (let [claims (try (json/read-str (String. (unb64 p) StandardCharsets/UTF_8) :key-fn keyword) (catch Exception _ nil))
            head (try (json/read-str (String. (unb64 h) StandardCharsets/UTF_8)) (catch Exception _ nil))]
        (cond
          (not= "HS256" (get head "alg")) {:error "not an HS256 ticket"}
          (not (MessageDigest/isEqual (hmac key (str h "." p)) (try (unb64 s) (catch Exception _ (byte-array 0))))) {:error "bad signature"}
          (not (map? claims)) {:error "not a ticket"}
          (not= aud (:aud claims)) {:error "for another client"}
          (not (and (integer? (:exp claims)) (< now-s (:exp claims)))) {:error "expired"}
          (> (- (:exp claims) (or (:iat claims) 0)) max-seconds) {:error "lives too long"}
          ;; one minute of clock drift; a ticket from further ahead would outlive its five minutes
          (and (number? (:iat claims)) (> (:iat claims) (+ now-s 60))) {:error "issued in the future"}
          (and nonces (contains? @nonces (:nonce claims))) {:error "replayed"}
          :else (do (when nonces
                      (swap! nonces #(assoc (into {} (filter (fn [[_ e]] (> e now-s))) %) (:nonce claims) (:exp claims))))
                    (select-keys claims [:sub :aud :exp :iat :nonce :roles :acting :locale])))))))
