(ns athens.self-hosted.setup-test
  (:require
    [athens.self-hosted.setup :as setup]
    [clojure.string           :as string]
    [clojure.test             :refer [deftest is testing]]))


(def ^:private everything
  "Every setting that is a secret has SECRET in it, also those that someone wrote into an address."
  {:language-model {:url "https://user:SECRET@model.example.com/v1/?key=SECRET#SECRET" :model "big" :key "SECRET"
                    :text-cleanup? true :page-suggestions? false :ask? true :mcp-url "http://mcp:3020/mcp"}
   :transcription  {:url "http://speech:8080/v1" :model "ears" :key "SECRET"}
   :embeddings     {:url "http://vectors:8081/v1" :model "near" :key "SECRET"}
   :oidc           {:issuer "https://idp.example.com/realm" :client-id "a" :client-secret "SECRET" :allow-sign-up? true}
   :ldap           {:url "ldap://people:3890" :bind-dn "uid=athens" :password "SECRET"}
   :assets         {:backend :s3 :s3 {:endpoint "http://garage:3900" :bucket "files" :access-key-id "SECRET" :secret-access-key "SECRET"}}
   :fluree         {:url "http://fluree:8090" :ledger "athens" :token "SECRET"}
   :encryption     {:key "SECRET"}
   :metrics        {:token "SECRET"}
   :bootstrap-token "SECRET"})


(deftest what-the-configuration-says
  (testing "is told for each part that is on"
    (is (= {:language-model {:model "big" :address "https://model.example.com/v1" :text-cleanup true :page-suggestions false :ask true}
            :transcription  {:model "ears" :address "http://speech:8080/v1"}
            :embeddings     {:model "near" :address "http://vectors:8081/v1"}
            :single-sign-on {:address "https://idp.example.com/realm" :sign-up true}
            :directory      {:kind :ldap :address "ldap://people:3890"}
            :email          {:address "smtp://mail:25" :sender "a@example.com"}
            :files          {:address "http://garage:3900" :bucket "files"}
            :notes          {:address "http://fluree:8090" :ledger "athens"}
            :encrypted      true}
           (setup/describe everything {:address "smtp://mail:25" :sender "a@example.com"}))))
  (testing "holds no secret, also not one in an address"
    (is (not (string/includes? (pr-str (setup/describe everything nil)) "SECRET"))))
  (testing "is nil for each part that is off"
    (is (= {:language-model nil :transcription nil :embeddings nil :single-sign-on nil :directory nil :email nil
            :files {:address nil :bucket nil} :notes nil :encrypted false}
           (setup/describe {:in-memory? true :language-model {:url " "} :assets {:backend :disk}} nil))))
  (testing "names a directory that sends its people here, which has no address"
    (is (= {:kind :scim :address nil}
           (:directory (setup/describe {:scim {:token "SECRET"}} nil)))))
  (testing "does not count Ask while nothing can look into the notes for it"
    (is (false? (-> everything (assoc-in [:language-model :mcp-url] nil) (setup/describe nil) :language-model :ask)))))


(deftest an-address
  (testing "is nil when there is none"
    (is (= [nil nil nil nil] (mapv setup/address [nil "" "no address" "a b"])))))
