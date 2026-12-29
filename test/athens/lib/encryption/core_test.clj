(ns athens.lib.encryption.core-test
  (:require
    [athens.lib.encryption.core :as encryption]
    [clojure.string             :as string]
    [clojure.test               :refer [deftest is testing]])
  (:import
    (java.security
      GeneralSecurityException)))


(def ^:private text-key "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")


(defn- bytes-of
  ^bytes [^String text]
  (.getBytes text "UTF-8"))


(deftest a-key-for-each-purpose
  (let [hex #(apply str (map (partial format "%02x") %))]
    (testing "stays the same, or nothing that was written could be read again"
      (is (= "a6536ea3" (subs (hex (encryption/purpose-key text-key "files")) 0 8))))
    (testing "is another one for another purpose"
      (is (not= (hex (encryption/purpose-key text-key "files"))
                (hex (encryption/purpose-key text-key "accounts")))))
    (testing "does not mind the line end that a file has"
      (is (= (hex (encryption/purpose-key text-key "files"))
             (hex (encryption/purpose-key (str text-key "\n") "files")))))
    (testing "is missing when there is no key"
      (is (nil? (encryption/purpose-key nil "files"))))))


(deftest a-key-that-is-none-is-refused-and-not-shown
  (doseq [text ["" "hush" "not base64!" (subs text-key 4)]]
    (let [ex (try (encryption/purpose-key text "files") (catch clojure.lang.ExceptionInfo ex ex))]
      (is (= :encryption/bad-key (:type (ex-data ex))) text)
      (is (or (= "" text) (not (string/includes? (pr-str (Throwable->map ex)) text)))))))


(deftest bytes-come-back
  (let [key       (encryption/purpose-key text-key "files")
        encrypted (encryption/encrypt key "a" (bytes-of "my notes"))]
    (is (= "my notes" (String. (encryption/decrypt key "a" encrypted) "UTF-8")))
    (is (not (string/includes? (String. encrypted "ISO-8859-1") "notes")))
    (is (not= (seq encrypted) (seq (encryption/encrypt key "a" (bytes-of "my notes")))) "two are never the same")
    (testing "but not for another key or context, or after a change"
      (is (thrown? GeneralSecurityException (encryption/decrypt (encryption/purpose-key text-key "accounts") "a" encrypted)))
      (is (thrown? GeneralSecurityException (encryption/decrypt key "b" encrypted)))
      (is (thrown? GeneralSecurityException
            (encryption/decrypt key "a" (doto (aclone encrypted) (aset 20 (byte (bit-xor 1 (aget encrypted 20)))))))))))


(deftest encrypted-bytes-are-known-by-their-start
  (is (encryption/encrypted? (encryption/encrypt (encryption/purpose-key text-key "files") "a" (bytes-of ""))))
  (is (not (encryption/encrypted? (bytes-of "my notes"))))
  (is (not (encryption/encrypted? (bytes-of "")))))
