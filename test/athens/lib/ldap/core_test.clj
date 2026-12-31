(ns athens.lib.ldap.core-test
  (:require
    [athens.lib.ldap.core :as ldap]
    [clojure.string       :as str]
    [clojure.test         :refer [deftest is testing]])
  (:import
    (clojure.lang
      ExceptionInfo)
    (com.unboundid.ldap.listener
      InMemoryDirectoryServer
      InMemoryDirectoryServerConfig
      InMemoryListenerConfig
      SelfSignedCertificateGenerator)
    (com.unboundid.ldap.sdk
      Attribute
      Entry
      Modification
      ModificationType)
    (com.unboundid.util.ssl
      KeyStoreKeyManager
      SSLUtil
      TrustAllTrustManager)
    (java.net
      ServerSocket)))


;; A directory that answers over the network, as a real one does

(def ^:private settings
  "Those of `athens.lib.ldap.core/reader`, without the address."
  {:bind-dn       "uid=reader,ou=people,dc=example,dc=com"
   :password      "reader-password"
   :base-dn       "dc=example,dc=com"
   :people-filter "(objectClass=person)"
   :group-filter  "(|(objectClass=groupOfNames)(objectClass=groupOfUniqueNames)(objectClass=posixGroup))"
   :id-attribute  "entryUUID"
   :photo-attribute "jpegPhoto"})


(defn- entry
  "An entry with these attributes. The value of one is a text, or a sequence of texts."
  [dn attributes]
  (Entry. ^String dn
          ^java.util.Collection
          (mapv (fn [[attribute value]]
                  (Attribute. ^String attribute ^java.util.Collection (if (string? value) [value] value)))
                attributes)))


(defn- person
  [uid attributes]
  (entry (str "uid=" uid ",ou=people,dc=example,dc=com")
         (merge {"objectClass" "person" "uid" uid} attributes)))


(defn- group
  [cn attributes]
  (entry (str "cn=" cn ",ou=groups,dc=example,dc=com")
         (merge {"objectClass" "groupOfNames" "cn" cn} attributes)))


(defn- listener
  [tls?]
  (if tls?
    (let [certificate (SelfSignedCertificateGenerator/generateTemporarySelfSignedCertificate "test" "PKCS12")
          keys        (KeyStoreKeyManager. ^java.io.File (.getFirst certificate) ^chars (.getSecond certificate) "PKCS12" nil)]
      (InMemoryListenerConfig/createLDAPSConfig "test" (.createSSLServerSocketFactory (SSLUtil. keys (TrustAllTrustManager.)))))
    (InMemoryListenerConfig/createLDAPConfig "test")))


(defn- with-directory
  "Calls `f` with the settings to read a directory that has `entries`, and with its server. The
  options are `:most`, how many entries it gives at most, and `:tls?`."
  ([entries f]
   (with-directory {} entries f))
  ([{:keys [most tls?]} entries f]
   (let [config (doto (InMemoryDirectoryServerConfig. ^"[Ljava.lang.String;" (into-array String [(:base-dn settings)]))
                  (.addAdditionalBindCredentials ^String (:bind-dn settings) ^String (:password settings))
                  (.setListenerConfigs ^"[Lcom.unboundid.ldap.listener.InMemoryListenerConfig;" (into-array InMemoryListenerConfig [(listener tls?)]))
                  ;; Entries may have any attribute, and say their own ids.
                  (.setSchema nil)
                  (.setGenerateOperationalAttributes false))
         _      (when most
                  (.setMaxSizeLimit config most))
         server (InMemoryDirectoryServer. config)]
     (doseq [added (concat [(entry "dc=example,dc=com" {"objectClass" "domain" "dc" "example"})
                            (entry "ou=people,dc=example,dc=com" {"objectClass" "organizationalUnit" "ou" "people"})
                            (entry "ou=groups,dc=example,dc=com" {"objectClass" "organizationalUnit" "ou" "groups"})]
                           entries)]
       (.add server ^Entry added))
     (.startListening server)
     (try
       (f (assoc settings :url (str (if tls? "ldaps" "ldap") "://localhost:" (.getListenPort server))) server)
       (finally (.shutDown server true))))))


(defn- read-with
  [settings]
  ((ldap/reader settings)))


(defn- message
  "What `f` says when it throws, or nil."
  [f]
  (try (f) nil (catch ExceptionInfo ex (ex-message ex))))


(def ^:private ann (person "ann" {"entryUUID" "id-ann" "mail" ["ann@example.com" "smith@example.com"] "displayName" "Ann Smith" "cn" "Ann S"}))
(def ^:private bob (person "bob" {"entryUUID" "id-bob" "cn" "Bob"}))


(defn- by-id
  [found]
  (into {} (map (juxt :id identity)) found))


(deftest people
  (with-directory [ann bob]
    (fn [settings _]
      (testing "have what the directory says of them"
        (is (= {"id-ann" {:id "id-ann" :user-name "ann" :email "ann@example.com" :display-name "Ann Smith" :photo nil}
                "id-bob" {:id "id-bob" :user-name "bob" :email nil :display-name "Bob" :photo nil}}
               (by-id (:people (read-with settings))))))
      (testing "are only those that the filter finds"
        (is (= ["id-bob"] (map :id (:people (read-with (assoc settings :people-filter "(&(objectClass=person)(!(uid=ann)))")))))))
      (testing "are only those below the base"
        (is (= [] (:people (read-with (assoc settings :base-dn "ou=groups,dc=example,dc=com"))))))
      (testing "have their id in the attribute that the settings name"
        (is (= #{"ann" "bob"} (set (map :id (:people (read-with (assoc settings :id-attribute "uid"))))))))))
  (testing "without a uid have their id as the user name"
    (with-directory [(entry "cn=Cy,ou=people,dc=example,dc=com" {"objectClass" "person" "cn" "Cy" "entryUUID" "id-cy"})]
      (fn [settings _]
        (is (= [{:id "id-cy" :user-name "id-cy" :email nil :display-name "Cy" :photo nil}] (:people (read-with settings)))))))
  (testing "have only texts that say something"
    (with-directory [(person "cy" {"entryUUID" "id-cy" "mail" " " "displayName" "" "cn" " Cy "})]
      (fn [settings _]
        (is (= [{:id "id-cy" :user-name "cy" :email nil :display-name "Cy" :photo nil}] (:people (read-with settings)))))))
  (testing "are all there, also when the directory gives them in parts"
    (with-directory (for [n (range 1203)] (person (str "p" n) {"entryUUID" (str "id" n) "cn" "P"}))
      (fn [settings _]
        (is (= (set (map #(str "id" %) (range 1203))) (set (map :id (:people (read-with settings))))))))))


(deftest photos
  (let [picture (byte-array [-1 -40 0 10 13 127 -128])
        bytes-of (fn [settings] (update-vals (by-id (:people (read-with settings))) (comp #(some-> % vec) :photo)))]
    (with-directory [ann bob (person "cy" {"entryUUID" "id-cy" "jpegPhoto" ""})]
      (fn [settings ^InMemoryDirectoryServer server]
        (.modify server "uid=ann,ou=people,dc=example,dc=com"
                 ^"[Lcom.unboundid.ldap.sdk.Modification;"
                 (into-array Modification [(Modification. ModificationType/ADD "jpegPhoto" ^bytes picture)
                                           (Modification. ModificationType/ADD "photo" (byte-array [1]))]))
        (testing "are the bytes that the directory has, and nil without any"
          (is (= {"id-ann" (vec picture) "id-bob" nil "id-cy" nil} (bytes-of settings))))
        (testing "are in the attribute that the settings name"
          (is (= {"id-ann" [1] "id-bob" nil "id-cy" nil} (bytes-of (assoc settings :photo-attribute "photo")))))
        (testing "are not read without one"
          (is (= {"id-ann" nil "id-bob" nil "id-cy" nil} (bytes-of (dissoc settings :photo-attribute)))))))))


(deftest groups
  (testing "have their people, however the directory names them"
    (with-directory [ann bob
                     (group "names" {"entryUUID" "g1" "objectClass" "groupOfNames" "member" ["UID=Ann, OU=People,dc=example,dc=com" "uid=bob,ou=people,dc=example,dc=com"]})
                     (group "unique" {"entryUUID" "g2" "objectClass" "groupOfUniqueNames" "uniqueMember" ["uid=bob,ou=people,dc=example,dc=com"]})
                     (group "posix" {"entryUUID" "g3" "objectClass" "posixGroup" "memberUid" ["ANN"]})
                     (group "both" {"entryUUID" "g4" "objectClass" "groupOfNames" "member" ["uid=ann,ou=people,dc=example,dc=com"] "uniqueMember" ["uid=ann,ou=people,dc=example,dc=com"]})
                     (group "strangers" {"entryUUID" "g5" "objectClass" "groupOfNames" "member" ["uid=cy,ou=people,dc=example,dc=com" "cn=names,ou=groups,dc=example,dc=com" ""]})]
      (fn [settings _]
        (is (= {"g1" ["names" #{"id-ann" "id-bob"}]
                "g2" ["unique" #{"id-bob"}]
                "g3" ["posix" #{"id-ann"}]
                "g4" ["both" #{"id-ann"}]
                "g5" ["strangers" #{}]}
               (update-vals (by-id (:groups (read-with settings))) (juxt :name (comp set :member-ids)))))
        (is (= [1] (map (comp count :member-ids) (filter (comp #{"both"} :name) (:groups (read-with settings))))))
        (testing "and are only those that the filter finds"
          (is (= ["posix"] (map :name (:groups (read-with (assoc settings :group-filter "(cn=posix)")))))))))))


(deftest what-cannot-be-read-completely
  (with-directory [ann bob]
    (fn [settings server]
      (testing "throws, and says why without a secret or a name"
        (is (= "The LDAP directory could not be read: invalid credentials." (message #(read-with (assoc settings :password "wrong")))))
        (is (= "The LDAP directory could not be read: no such object." (message #(read-with (assoc settings :base-dn "dc=other,dc=com"))))))
      (testing "is a directory where something has no id"
        (.add server (person "cy" {"cn" "Cy"}))
        (is (= "Something in the LDAP directory has no employeeNumber, or this account may not read it."
               (message #(read-with (assoc settings :id-attribute "employeeNumber")))))
        (.add server (person "di" {"cn" "Di" "employeeNumber" "4"}))
        (is (some? (message #(read-with (assoc settings :id-attribute "employeeNumber"))))))))
  (testing "is a directory that gives less than there is"
    (with-directory {:most 2} [ann bob (person "cy" {"entryUUID" "id-cy" "cn" "Cy"})]
      (fn [settings _]
        (is (= "The LDAP directory could not be read: size limit exceeded." (message #(read-with settings)))))))
  (testing "is one that does not answer"
    (let [port (with-open [socket (ServerSocket. 0)] (.getLocalPort socket))]
      (is (= "The LDAP directory could not be read: connect error."
             (message #(read-with (assoc settings :url (str "ldap://localhost:" port)))))))))


(deftest an-encrypted-connection
  (testing "is refused with a certificate that nobody vouches for"
    (with-directory {:tls? true} [ann]
      (fn [settings _]
        (is (str/starts-with? (:url settings) "ldaps://"))
        (is (str/starts-with? (str (message #(read-with settings))) "The LDAP directory could not be read: "))))))


(deftest a-directory-that-lets-anyone-read
  (with-directory [ann]
    (fn [settings _]
      (is (= ["id-ann"] (map :id (:people (read-with (dissoc settings :bind-dn :password)))))))))


(deftest wrong-settings
  (testing "are the only ones refused"
    (is (fn? (ldap/reader (assoc settings :url "ldap://localhost")))))
  (testing "are named before anything is read"
    (doseq [[k values] {:url           [nil "" "localhost:389" "http://localhost" "ldap://" "ldapi://localhost"]
                        :base-dn       [nil "" " " "example.com"]
                        :people-filter [nil "" "(objectClass=person" "person"]
                        :group-filter  [nil "" "(cn="]
                        :id-attribute  [nil " "]
                        :photo-attribute ["" " " 5]
                        :bind-dn       ["reader"]
                        :password      [nil "" 5]}
            value      values]
      (is (some-> (message #(ldap/reader (assoc settings :url "ldap://localhost" k value)))
                  (str/starts-with? (str "The setting " k " of :ldap has to be ")))
          (pr-str k value)))))
