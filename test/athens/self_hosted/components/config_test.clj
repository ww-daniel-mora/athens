(ns athens.self-hosted.components.config-test
  (:require
    [athens.self-hosted.components.config :as config]
    [clojure.edn                          :as edn]
    [clojure.java.io                      :as io]
    [clojure.string                       :as str]
    [clojure.test                         :as t :refer [deftest is testing]]
    [clojure.tools.logging.test           :as log.test]
    [com.stuartsierra.component           :as component]
    [config.core                          :as cfg])
  (:import
    (java.io
      File)))


(defn- with-system-properties
  "Sets `props` (a map of property name -> string value) for the duration of
  `f`, restoring the previous values (or clearing them) afterwards."
  [props f]
  (let [previous (into {} (map (fn [[k _]] [k (System/getProperty k)])) props)]
    (try
      (doseq [[k v] props] (System/setProperty k v))
      (f)
      (finally
        (doseq [[k v] previous]
          (if v
            (System/setProperty k v)
            (System/clearProperty k)))))))


(deftest config-default-edn-loads
  (testing "config.default.edn parses and has the expected top-level shape"
    (let [default-config (-> "config.default.edn" io/resource slurp edn/read-string)]
      (is (map? default-config))
      (is (= 3010 (get-in default-config [:http :port])))
      (is (= {:url "http://fluree:8090" :ledger "athens" :token nil} (:fluree default-config)))
      (is (= "/srv/athens/datascript/persist/" (get-in default-config [:datascript :persist-base-path])))
      (is (false? (:in-memory? default-config))))))


(deftest config-merge-precedence
  (testing "CONFIG_EDN overrides config, which overrides default-config"
    (let [default-config {:http {:port 3010} :in-memory? false :nrepl nil}
          config         {:in-memory? true}
          config-edn     {:http {:port 4000}}
          merged         (cfg/merge-maps default-config config config-edn)]
      ;; config-edn wins over both default and config for :http/:port.
      (is (= 4000 (get-in merged [:http :port])))
      ;; config (with no config-edn override) wins over default for :in-memory?.
      (is (true? (:in-memory? merged)))
      ;; Untouched default keys are preserved.
      (is (nil? (:nrepl merged)))))

  (testing "deep-merges nested maps rather than replacing them wholesale"
    (let [default-config {:fluree {:ledger "graph"} :http {:port 3010}}
          config-edn     {:http {:port 4000}}
          merged         (cfg/merge-maps default-config {} config-edn)]
      ;; :fluree is untouched by the :http-only override.
      (is (= "graph" (get-in merged [:fluree :ledger])))
      (is (= 4000 (get-in merged [:http :port]))))))


(deftest in-memory-requires-athens-debug
  (testing "in-memory? true via CONFIG_EDN, without ATHENS_DEBUG, is forced back to false"
    (with-system-properties
      {"CONFIG_EDN" "{:in-memory? true}"}
      (fn []
        (let [started (component/start (config/new-config))]
          (is (false? (-> started :config :in-memory?)))))))

  (testing "in-memory? true via CONFIG_EDN, with ATHENS_DEBUG=true, is honored"
    (with-system-properties
      {"CONFIG_EDN" "{:in-memory? true}" "ATHENS_DEBUG" "true"}
      (fn []
        (let [started (component/start (config/new-config))]
          (is (true? (-> started :config :in-memory?))))))))


(defn- started-config
  [env]
  (with-redefs [cfg/reload-env (constantly env)]
    (:config (component/start (config/new-config)))))


(deftest embeddings
  (testing "the search by meaning is off by itself"
    (is (nil? (get-in (started-config {}) [:embeddings :url]))))
  (testing "the key comes from the environment, and CONFIG_EDN has the last word"
    (is (= "from-env" (get-in (started-config {:embeddings-api-key "from-env"}) [:embeddings :key])))
    (is (= "from-edn" (get-in (started-config {:embeddings-api-key "from-env" :config-edn {:embeddings {:key "from-edn"}}})
                              [:embeddings :key]))))
  (testing "one setting leaves the others as they are"
    (is (= {:url "http://e/v1" :dimensions 256}
           (select-keys (:embeddings (started-config {:config-edn {:embeddings {:url "http://e/v1"}}})) [:url :dimensions])))))


(deftest fluree-token
  (let [file (doto (java.io.File/createTempFile "token" nil) .deleteOnExit)
        path (str file)
        token #(get-in (started-config %) [:fluree :token])]
    (spit file "from-file")
    (testing "comes from the file that the environment names"
      (is (= "from-file" (token {:fluree-token-file path}))))
    (testing "the environment comes before the file"
      (is (= "from-env" (token {:fluree-token-file path :fluree-token "from-env"}))))
    (testing "is missing when neither is set"
      (is (nil? (token {:fluree-token "" :fluree-token-file ""}))))
    (testing "a file that is not there stops the start"
      (is (thrown? java.io.FileNotFoundException (token {:fluree-token-file (str path "-none")}))))))


(deftest bootstrap-token
  (testing "comes from the environment"
    (is (= "from-env" (:bootstrap-token (started-config {:athens-bootstrap-token "from-env"})))))
  (testing "CONFIG_EDN has the last word"
    (is (= "from-edn" (:bootstrap-token (started-config {:athens-bootstrap-token "from-env"
                                                         :config-edn {:bootstrap-token "from-edn"}})))))
  (testing "empty means not set, not an empty token that anyone could send"
    (is (nil? (:bootstrap-token (started-config {:athens-bootstrap-token ""}))))))


(deftest encryption-key
  (testing "is not there by itself, and not taken from the configuration"
    (is (nil? (get-in (started-config {}) [:encryption :key])))
    (is (nil? (get-in (started-config {:athens-encryption-key-file ""}) [:encryption :key])))
    (is (nil? (get-in (started-config {:config-edn {:encryption {:key "here"}}}) [:encryption :key]))))
  (testing "comes from a file, where an empty one is not the same as none"
    (let [file (File/createTempFile "encryption" "key")
          key  #(get-in (started-config {:athens-encryption-key-file (str file)}) [:encryption :key])]
      (try
        (spit file "from-file\n")
        (is (= "from-file" (key)))
        (spit file "\n")
        (is (= "" (key)))
        (finally
          (.delete file))))))


(deftest the-environment-is-not-part-of-the-configuration
  (is (not (str/includes? (pr-str (started-config {:athens-smtp-password "hush" :home "/hush"})) "hush"))))


(deftest configuration-is-never-logged
  (log.test/with-log
    (started-config {:assets-s3-secret-access-key "hush"})
    (is (not-any? #(str/includes? (str (:message %)) "hush") (log.test/the-log)))))


(deftest the-keys-of-the-ai-services
  (doseq [[job property] [[:transcription "transcription.api.key"]
                          [:language-model "language.model.api.key"]]
          :let [key-with (fn [props]
                           (with-system-properties props
                             #(get-in (component/start (config/new-config)) [:config job :key])))]]
    (testing "come from variables like TRANSCRIPTION_API_KEY"
      (is (= "sesame" (key-with {property "sesame"}))))
    (testing "are missing when that is empty"
      (is (nil? (key-with {property ""}))))))


(deftest the-ldap-directory
  (let [ldap #(:ldap (started-config %))]
    (testing "is not there by itself, and has settings that fit most directories"
      (is (= {:url nil :bind-dn nil :password nil :base-dn nil :id-attribute "entryUUID" :photo-attribute "jpegPhoto" :minutes 5
              :people-filter "(objectClass=person)"
              :group-filter  "(|(objectClass=groupOfNames)(objectClass=groupOfUniqueNames)(objectClass=posixGroup))"}
             (ldap {}) (ldap {:ldap-password ""}))))
    (testing "has a password from the environment, and CONFIG_EDN has the last word"
      (is (= ["from-env" "ldap://localhost" 5]
             ((juxt :password :url :minutes) (ldap {:ldap-password "from-env" :config-edn {:ldap {:url "ldap://localhost"}}}))))
      (is (= "from-edn" (:password (ldap {:ldap-password "from-env" :config-edn {:ldap {:password "from-edn"}}})))))
    (testing "can be set with a variable of its own"
      (is (= "dc=example,dc=com" (:base-dn (ldap {:ldap {:base-dn "dc=example,dc=com"}})))))))


(deftest the-token-of-a-directory
  (let [token #(get-in (started-config %) [:scim :token])]
    (testing "is not there by itself, nor when it is empty"
      (is (= [nil nil] (map token [{} {:scim-token ""}]))))
    (testing "comes from the environment, and CONFIG_EDN has the last word"
      (is (= "from-env" (token {:scim-token "from-env" :config-edn {:scim {:id-claim "oid"}}})))
      (is (= "from-edn" (token {:scim-token "from-env" :config-edn {:scim {:token "from-edn"}}}))))))
