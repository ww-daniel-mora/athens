(ns athens.lib.encryption.core
  "Encrypts bytes before they are written to a disk, with AES-256-GCM.

  The one key that a person makes is the source of a key for each purpose, so that
  the files of one purpose cannot be read or replaced with those of another."
  (:require
    [clojure.string :as string])
  (:import
    (com.google.crypto.tink
      Aead
      InsecureSecretKeyAccess
      KeysetHandle
      RegistryConfiguration)
    (com.google.crypto.tink.aead
      AeadConfig
      AesGcmKey
      AesGcmParameters
      AesGcmParameters$Variant)
    (com.google.crypto.tink.subtle
      Hkdf)
    (com.google.crypto.tink.util
      SecretBytes)
    (java.util
      Base64)))


(def ^:private key-size 32)


(defn- decoded
  ^bytes [text]
  (try
    (.decode (Base64/getDecoder) (string/trim text))
    (catch IllegalArgumentException _ nil)))


(defn purpose-key
  "Returns the key for `purpose`, a word, as 32 bytes. `text` is the key that a person
  made: 32 bytes in Base64, as `openssl rand -base64 32` writes them. The same text and
  purpose always give the same key.

  Returns nil when `text` is nil. Throws `:encryption/bad-key` when it is not such a key.
  The exception does not hold it."
  ^bytes [text purpose]
  (when text
    (let [source (decoded text)]
      (when-not (= key-size (count source))
        (throw (ex-info "The encryption key has to be 32 bytes in Base64, as `openssl rand -base64 32` makes them"
                        {:type :encryption/bad-key})))
      (Hkdf/computeHkdf "HMACSHA256" source (byte-array 0) (.getBytes (str "athens " purpose) "UTF-8") key-size))))


(def ^:private key-id 1)


(def ^:private prefix
  "What encrypted bytes start with: Tink's version byte and the id of the key."
  [1 0 0 0 key-id])


(defn- aead
  ^Aead [^bytes key]
  (AeadConfig/register)
  (let [parameters (-> (AesGcmParameters/builder)
                       (.setKeySizeBytes key-size)
                       (.setIvSizeBytes 12)
                       (.setTagSizeBytes 16)
                       (.setVariant AesGcmParameters$Variant/TINK)
                       .build)
        aes-key    (-> (AesGcmKey/builder)
                       (.setParameters parameters)
                       (.setKeyBytes (SecretBytes/copyFrom key (InsecureSecretKeyAccess/get)))
                       (.setIdRequirement (int key-id))
                       .build)]
    (-> (KeysetHandle/newBuilder)
        (.addEntry (.makePrimary (KeysetHandle/importKey aes-key)))
        .build
        (.getPrimitive (RegistryConfiguration/get) Aead))))


(defn encrypted?
  "Checks whether `bytes`, the whole or at least the first 5, are from `encrypt`."
  [^bytes bytes]
  (= prefix (take (count prefix) bytes)))


(defn encrypt
  "Returns `bytes` encrypted with `key`, from `purpose-key`. `context` is a text that is
  not secret, such as the name of the file. `decrypt` needs the same one."
  ^bytes [key ^String context ^bytes bytes]
  (.encrypt (aead key) bytes (.getBytes context "UTF-8")))


(defn decrypt
  "Returns the bytes that `encrypt` was given. Throws a `GeneralSecurityException` when
  the key or the context is another one, or when the bytes were changed."
  ^bytes [key ^String context ^bytes bytes]
  (.decrypt (aead key) bytes (.getBytes context "UTF-8")))
