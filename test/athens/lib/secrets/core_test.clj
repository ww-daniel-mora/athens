(ns athens.lib.secrets.core-test
  (:require
    [athens.lib.secrets.core :as secrets]
    [buddy.hashers           :as hashers]
    [clojure.test            :refer [deftest is testing]]))


(def ^:private password "correct horse é 8")


(def ^:private kept-since-before
  "What `password` was saved as before this library was made."
  "argon2id$59409f32380f2890044e4337248b105d$65536$2$1$f7a59c13257b07761044b73b37a8301093b4c7bd91d5e97b146022518e1587da")


(defn- refusal
  [f]
  (try
    (f)
    nil
    (catch clojure.lang.ExceptionInfo ex
      [(ex-data ex) (ex-message ex)])))


(defn- characters
  [n]
  (apply str (repeat n "a")))


(deftest hashing-a-password
  (testing "gives an Argon2id hash with the options of the saved ones, not the password"
    (let [kept (secrets/hash-password password)]
      (is (re-matches #"argon2id\$[0-9a-f]{32}\$65536\$2\$1\$[0-9a-f]{64}" kept))))
  (testing "gives another text each time"
    (is (not= (secrets/hash-password password) (secrets/hash-password password))))
  (testing "refuses fewer than 8 and more than 256 characters"
    (doseq [wrong [nil "" "1234567" (characters 257)]]
      (is (= [{:refused :invalid-password} "A password needs 8 to 256 characters."]
             (refusal #(secrets/hash-password wrong)))
          (pr-str wrong))))
  (testing "takes 8 and 256 characters"
    (doseq [right ["12345678" (characters 256)]]
      (is (true? (secrets/password? right (secrets/hash-password right))) right))))


(deftest asking-whether-a-password-belongs-to-a-hash
  (testing "says yes to the password of the hash"
    (is (true? (secrets/password? password (secrets/hash-password password)))))
  (testing "says yes to a hash that was saved before"
    (is (true? (secrets/password? password kept-since-before))))
  (testing "says no to another password, also one that is close"
    (doseq [other ["" "correct horse é" "correct horse é 8 " "Correct horse é 8" "correct horse e 8"]]
      (is (false? (secrets/password? other kept-since-before)) other))
    (is (false? (secrets/password? (str (characters 255) "b") (secrets/hash-password (characters 256))))))
  (testing "says no at once to one that is too long to have a hash"
    (let [too-long (characters 257)]
      (is (false? (secrets/password? too-long (hashers/derive too-long {:alg :argon2id}))))))
  (testing "says no, without an error, to what is not text"
    (doseq [other [nil 12345678 :password ["password"] {}]]
      (is (false? (secrets/password? other kept-since-before)) (pr-str other))
      (is (false? (secrets/password? password other)) (pr-str other)))))


(deftest making-a-token
  (testing "begins with the start that says what it is for"
    (doseq [start ["athens_pat_" "athens_inv_" ""]]
      (let [token (secrets/new-token start)]
        (is (= start (subs token 0 (count start))) token))))
  (testing "goes on with 32 bytes in URL-safe base64 without padding"
    (doseq [token (repeatedly 100 #(secrets/new-token "athens_pat_"))]
      (is (re-matches #"athens_pat_[A-Za-z0-9_-]{43}" token))
      (is (= 32 (count (.decode (java.util.Base64/getUrlDecoder) (subs token 11))))))
    (testing "in that alphabet only"
      (is (every? #(re-matches #"[A-Za-z0-9_-]{43}" %) (repeatedly 200 #(secrets/new-token ""))))))
  (testing "gives another token each time"
    (is (= 1000 (count (distinct (repeatedly 1000 #(secrets/new-token ""))))))))


(deftest hashing-a-token
  (testing "gives the SHA-256 of its UTF-8 bytes as 64 lower-case hex digits"
    (is (= "9cd420fc80bfb0f29defb71abad957cdf9071d9dcfb9df9f4117edb59ab8a5f6"
           (secrets/hash-token "athens_inv_known-value é ü"))))
  (testing "gives the same for the same token and another for another one"
    (let [a (secrets/new-token "athens_pat_")
          b (secrets/new-token "athens_pat_")]
      (is (= (secrets/hash-token a) (secrets/hash-token a)))
      (is (not= (secrets/hash-token a) (secrets/hash-token b)))
      (is (not= (secrets/hash-token a) (secrets/hash-token (str a " "))))))
  (testing "refuses a blank one"
    (doseq [blank [nil "" " " "\t\n"]]
      (is (= [{:refused :invalid-token} "An invitation or API token is required."]
             (refusal #(secrets/hash-token blank)))
          (pr-str blank)))))


(deftest comparing-two-texts
  (testing "says yes to the same text"
    (doseq [text ["" "athens_pat_abc" "é ü"]]
      (is (true? (secrets/same? text (String. ^String text))) text)))
  (testing "says no to another text, also one that is close"
    (doseq [[a b] [["secret" "secreT"] ["secret" "secre"] ["secret" "secret "] ["" "a"] ["é" "e"] ["é" "ü"]]]
      (is (false? (secrets/same? a b)) (pr-str a b))
      (is (false? (secrets/same? b a)) (pr-str b a))))
  (testing "says no when one is not text"
    (doseq [other [nil 1 :a ["a"]]]
      (is (false? (secrets/same? other "a")) (pr-str other))
      (is (false? (secrets/same? "a" other)) (pr-str other))
      (is (false? (secrets/same? other other)) (pr-str other)))))
