(ns athens.lib.secrets.core
  "Passwords, tokens and the comparison of secrets.

  A person chooses a password. Keep what `hash-password` returns, and ask `password?`
  whether a password belongs to it. `new-token` makes a token. Keep and look up what
  `hash-token` returns, never the token itself.

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [buddy.hashers  :as hashers]
    [clojure.string :as str])
  (:import
    (java.security
      MessageDigest
      SecureRandom)
    (java.util
      Base64)))


(def ^:private password-hash-opts {:alg :argon2id})


(defn- refuse!
  [kind message]
  (throw (ex-info message {:refused kind})))


(def ^:private longest-password 256)


(defn hash-password
  "Returns the form in which `password` is kept. Each call returns a different text for
  the same password. Refuses with `:invalid-password` a password with fewer than 8 or
  more than 256 characters."
  [password]
  (when-not (<= 8 (count password) longest-password)
    (refuse! :invalid-password "A password needs 8 to 256 characters."))
  (hashers/derive password password-hash-opts))


(defn password?
  "Checks whether `password` belongs to `password-hash`, which `hash-password` returned.
  Returns false when one of the two is nil or is not text, and at once for a password
  of more than 256 characters."
  [password password-hash]
  (and (string? password)
       (string? password-hash)
       ;; Hashing is slow on purpose; an endless password must not be slower.
       (<= (count password) longest-password)
       (:valid (hashers/verify password password-hash))))


(defn new-token
  "Returns a new random text that nobody can guess. It begins with `start`, which says
  what the token is for and can be empty. 43 characters of URL-safe base64 follow."
  [start]
  (let [bytes (byte-array 32)]
    (.nextBytes (SecureRandom.) bytes)
    (str start (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) bytes))))


(defn hash-token
  "Returns the form in which `token` is kept and looked up: the SHA-256 of its UTF-8
  bytes, as 64 lower-case hex digits. Refuses with `:invalid-token` a blank token."
  [token]
  (when (str/blank? token)
    (refuse! :invalid-token "An invitation or API token is required."))
  ;; Fast on purpose: a token of `new-token` is too random to be tried out. A password
  ;; is not, and needs the slow hash of `hash-password`.
  (->> (.getBytes ^String token "UTF-8")
       (.digest (MessageDigest/getInstance "SHA-256"))
       (map #(format "%02x" (bit-and 0xff %)))
       (apply str)))


(defn same?
  "Checks whether the texts `a` and `b` are the same. Returns false when one of them is
  not text. The time it takes does not tell what the texts hold. It grows with the
  length of `a`, so pass the text that a stranger sent as `a`."
  [a b]
  (and (string? a) (string? b)
       (MessageDigest/isEqual (.getBytes ^String a) (.getBytes ^String b))))
