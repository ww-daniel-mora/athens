(ns athens.self-hosted.auth
  "Password hashing for :user/auth-method :password accounts.
  See docs/AUTH_DESIGN.md."
  (:require
    [buddy.hashers :as hashers]))


(def ^:private hash-opts
  "Argon2id per current OWASP guidance - see docs/AUTH_DESIGN.md."
  {:alg :argon2id})


(defn hash-password
  "Hashes a raw password for storage as :user/password-hash. Never store
  the raw password itself."
  [raw-password]
  (hashers/derive raw-password hash-opts))


(defn valid-password?
  "Checks a raw password against a stored :user/password-hash."
  [raw-password stored-hash]
  (:valid (hashers/verify raw-password stored-hash)))
