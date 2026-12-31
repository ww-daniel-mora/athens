(ns athens.self-hosted.setup-test
  (:require
    [athens.features.server-setup.core            :as server-setup]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.setup                     :as setup]
    [clojure.edn                                  :as edn]
    [clojure.java.io                              :as io]
    [clojure.string                               :as string]
    [clojure.test                                 :refer [deftest is testing]]))


(def ^:private everything
  "Every setting that is a secret has SECRET in it."
  {:language-model {:url "https://model.example.com/v1" :model "big" :key "SECRET"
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


(def ^:private email
  {:address "smtp://mail:25" :sender "a@example.com" :public-url "https://a.example.com" :username "a" :password "SECRET"})


(defn- alone
  "What is told of a service with these facts, when it has one provider."
  [{:keys [model address has-key] :as facts}]
  (merge {:changed [] :provider nil :choices [] :providers [{:id nil :name nil :model model :address address :has-key has-key}]} facts))


(deftest what-the-configuration-says
  (testing "is told for each part that is on"
    (is (= {:language-model (alone {:model "big" :address "https://model.example.com/v1" :has-key true :text-cleanup true :page-suggestions false :ask true})
            :transcription  (alone {:model "ears" :address "http://speech:8080/v1" :has-key true})
            :embeddings     {:model "near" :address "http://vectors:8081/v1"}
            :single-sign-on {:address "https://idp.example.com/realm" :sign-up true}
            :directory      {:kind :ldap :address "ldap://people:3890"}
            :email          {:address "smtp://mail:25" :sender "a@example.com" :public-url "https://a.example.com" :username "a"
                             :has-password true :changed []}
            :files          {:address "http://garage:3900" :bucket "files"}
            :notes          {:address "http://fluree:8090" :ledger "athens"}
            :encrypted      true}
           (setup/describe everything email {}))))
  (testing "holds no secret, also not one in an address"
    (is (not (string/includes? (pr-str (setup/describe everything email {:transcription {:key "SECRET"} :email {:password "SECRET"}})) "SECRET"))))
  (testing "is nil for what is off"
    (is (= {:language-model (alone {:model nil :address nil :has-key false :text-cleanup false :page-suggestions false :ask nil})
            :transcription  (alone {:model nil :address nil :has-key false})
            :email          {:address nil :sender nil :public-url nil :username nil :has-password false :changed []}
            :embeddings nil :single-sign-on nil :directory nil
            :files {:address nil :bucket nil} :notes nil :encrypted false}
           (setup/describe {:in-memory? true :language-model {:url " "} :assets {:backend :disk}} nil {}))))
  (testing "names a directory that sends its people here, which has no address"
    (is (= {:kind :scim :address nil}
           (:directory (setup/describe {:scim {:token "SECRET"}} nil {})))))
  (testing "has no Ask while nothing can look into the notes for it"
    (is (nil? (-> everything (assoc-in [:language-model :mcp-url] nil) (setup/describe nil {}) :language-model :ask))))
  (testing "has what an admin changed over it, and which that is"
    (let [described (setup/describe everything email {:language-model {:ask false :text-cleanup false :model "small"}
                                                      :email          {:address "smtps://other:465"}})]
      (is (= (alone {:model "small" :address "https://model.example.com/v1" :has-key true :text-cleanup false :page-suggestions false :ask false
                     :changed ["ask" "model" "textCleanup"]})
             (:language-model described)))
      (is (= {:address "smtps://other:465" :sender "a@example.com" :public-url "https://a.example.com" :username nil
              :has-password false :changed ["address"]}
             (:email described)))))
  (testing "has the providers that an admin added, and tells which is in use"
    (let [described (setup/describe everything email {:language-model {:model "small" :provider "p2"
                                                                       :providers [{:id "p1" :name "Words" :address "https://a:SECRET@words/v1" :model "w" :key "SECRET"}
                                                                                   {:id "p2" :name "Tales" :address "https://tales/v1" :model "t" :key nil}]}})]
      (is (= {:model "t" :address "https://tales/v1" :has-key false :text-cleanup true :page-suggestions false :ask true
              :changed ["model"] :provider "p2" :choices []
              :providers [{:id nil :name nil :model "small" :address "https://model.example.com/v1" :has-key true}
                          {:id "p1" :name "Words" :model "w" :address "https://words/v1" :has-key true}
                          {:id "p2" :name "Tales" :model "t" :address "https://tales/v1" :has-key false}]}
             (:language-model described)))
      (is (not (string/includes? (pr-str described) "SECRET")))))
  (testing "has what the configuration offers to add"
    (is (= [{:name "Words" :address "https://words/v1" :model "w"}]
           (-> everything (assoc-in [:language-model :providers] [{:name "Words" :url "https://words/v1" :model "w"}])
               (setup/describe nil {}) :language-model :choices)))))


(deftest the-settings-in-force
  (helpers/with-store
    (fn [store]
      (let [uid     (:user/uid (helpers/bootstrap-admin! store))
            change! #(server-setup/change! store uid (setup/configured everything nil) %)
            now     #(setup/in-force everything store)
            service (setup/current-services everything store)]
        (testing "are those of the configuration when nobody changed them"
          (is (= everything (now))))
        (testing "take over a change, and leave the rest"
          (change! {:transcription {:model "better"} :language-model {:ask false}})
          (is (= (-> everything (assoc-in [:transcription :model] "better") (assoc-in [:language-model :ask?] false)) (now))))
        (testing "send no key of the configuration to another address"
          (change! {:transcription {:address "http://elsewhere/v1"}})
          (is (= {:url "http://elsewhere/v1" :model "better" :key nil} (:transcription (now)))))
        (testing "give the same service until they change"
          (let [before (service :transcription)]
            (is (= "http://elsewhere/v1" (:url before)))
            (is (identical? before (service :transcription)))
            (change! {:transcription {:model "best"}})
            (is (= "best" (:model (service :transcription))))))
        (testing "are those of the provider in use"
          (let [added (server-setup/add-provider! store uid :transcription {:name "Words" :address "http://words/v1" :model "w" :key "k"})]
            (is (= {:url "http://words/v1" :model "w" :key "k"} (:transcription (now))))
            (is (= "http://words/v1" (:url (service :transcription))))
            (server-setup/remove-provider! store uid (get-in added [:transcription :provider]))
            (is (= "best" (:model (service :transcription))))))
        (testing "give no service for a job that is off"
          (is (nil? (service :language-model :page-suggestions?)))
          (is (nil? (service :language-model :ask?))))))))


(deftest a-service-without-a-model
  (helpers/with-store
    (fn [store]
      (let [uid     (:user/uid (helpers/bootstrap-admin! store))
            service (setup/current-services {} store)]
        (is (nil? (service :transcription)))
        (server-setup/change! store uid {} {:transcription {:address "http://ears/v1"}})
        (is (nil? (service :transcription)) "is off")
        (server-setup/change! store uid {} {:transcription {:model "ears"}})
        (is (some? (service :transcription)))))))


(deftest the-providers-to-choose-from
  (testing "that Athens comes with can be used as they are"
    (let [{:keys [language-model transcription]} (edn/read-string (slurp (io/resource "config.default.edn")))]
      (is (= ["Anthropic" "Google" "OpenAI"] (map :name (:providers language-model))))
      (is (= ["Groq" "OpenAI"] (map :name (:providers transcription))))
      (doseq [{:keys [url model]} (mapcat :providers [language-model transcription])]
        (is (string/starts-with? url "https://"))
        (is (some? (setup/check-provider! {:address url :model model})) url)))))


(deftest an-address
  (testing "has no user, password, query or fragment"
    (is (= "https://model.example.com/v1" (setup/address "https://user:SECRET@model.example.com/v1/?key=SECRET#SECRET"))))
  (testing "is nil when there is none"
    (is (= [nil nil nil nil] (mapv setup/address [nil "" "no address" "a b"])))))
