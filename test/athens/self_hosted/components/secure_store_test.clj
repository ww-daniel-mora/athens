(ns athens.self-hosted.components.secure-store-test
  (:require
    [athens.self-hosted.components.secure-store   :as secure-store-component]
    [athens.self-hosted.secure-store              :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.java.io                              :as io]
    [clojure.string                               :as string]
    [clojure.test                                 :refer [deftest is testing]]
    [com.stuartsierra.component                   :as component]
    [next.jdbc                                    :as jdbc])
  (:import
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


(def ^:private key-1 "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")
(def ^:private key-2 "HwECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")


(defn- new-folder
  "With a space and a sign that mean something in the address of a database."
  []
  (io/file (str (Files/createTempDirectory "athens secure?store" (make-array FileAttribute 0)))))


(defn- start
  [folder encryption-key]
  (component/start
    (assoc (secure-store-component/new-secure-store)
           :config (assoc-in (helpers/test-config (str (io/file folder "athens.sqlite")))
                             [:config :encryption :key] encryption-key))))


(defn- start-problem
  [folder encryption-key]
  (try
    (start folder encryption-key)
    nil
    (catch Exception ex (ex-message ex))))


(defn- on-disk
  [folder]
  (string/join (map #(slurp % :encoding "ISO-8859-1") (.listFiles ^java.io.File folder))))


(defn- emails
  [store]
  (set (map :accounts/email (jdbc/execute! (:datasource store) ["SELECT email FROM accounts"]))))


(deftest accounts-are-encrypted-from-the-start
  (let [folder (new-folder)]
    (helpers/bootstrap-admin! (start folder key-1))
    (is (not (string/includes? (on-disk folder) "admin@example.com")))
    (is (= #{"admin@example.com"} (emails (start folder key-1))))))


(deftest accounts-from-before-there-was-a-key-are-encrypted
  (let [folder (new-folder)]
    (helpers/bootstrap-admin! (start folder nil))
    (is (string/includes? (on-disk folder) "admin@example.com"))
    (testing "after a start that was cut off, too"
      (spit (io/file folder "athens.sqlite.partial") "half of one"))
    (let [store (start folder key-1)]
      (is (= #{"admin@example.com"} (emails store)))
      (is (some? (secure-store/authenticate-password store "admin@example.com" "correct horse battery staple"))))
    (is (not (string/includes? (on-disk folder) "admin@example.com")))
    (is (not (.exists (io/file folder "athens.sqlite.partial"))))))


(deftest a-key-that-does-not-fit-stops-the-start-and-changes-nothing
  (let [folder (new-folder)]
    (helpers/bootstrap-admin! (start folder key-1))
    (is (string/includes? (start-problem folder nil) "there is no key"))
    (is (string/includes? (start-problem folder key-2) "another key"))
    (is (string/includes? (start-problem folder "short") "32 bytes"))
    (is (= #{"admin@example.com"} (emails (start folder key-1))))))
