(ns athens.features.accounts.core-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.provider-groups.core         :as provider-groups]
    [athens.lib.secrets.core                      :as secrets]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.string                               :as str]
    [clojure.test                                 :refer [deftest is testing]]
    [next.jdbc                                    :as jdbc])
  (:import
    (clojure.lang
      ExceptionInfo)))


(def ^:private password "correct horse battery staple")

(def ^:private idp "https://idp.example.com")


(defn- refused
  [f]
  (try (f) nil (catch ExceptionInfo ex (:refused (ex-data ex)))))


(defn- in-tx
  [store f]
  (jdbc/with-transaction [tx (:datasource store)]
                         (f tx)))


(defn- add!
  [store account]
  (in-tx store #(accounts/add! % account)))


(defn- member!
  ([store]
   (member! store "ann" :member))
  ([store uid role]
   (add! store {:uid uid :email (str uid "@Example.com") :display-name (str uid " Name") :role role :password password})))


(defn- admin!
  [store]
  (member! store "root" :admin))


(defn- remove!
  [store actor target]
  (in-tx store #(accounts/remove! % actor target)))


(def ^:private account-keys
  #{:user/uid :user/email :user/display-name :user/role :user/status :user/auth-method
    :user/admin-by-group? :user/created-at :user/updated-at :user/revoked-at})


(deftest an-account-by-its-address
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "ann" :email "Ann@example.com" :display-name "Ann"})
      (helpers/insert-account! store {:uid "gone" :email "gone@example.com" :display-name "Gone" :status :revoked})
      (is (= "ann" (:user/uid (accounts/of-address store " ann@EXAMPLE.com "))))
      (is (nil? (accounts/of-address store "an@example.com")))
      (is (nil? (accounts/of-address store "gone@example.com")) "it was taken away")
      (is (= :invalid-email (refused #(accounts/of-address store "ann")))))))


(deftest adding-an-account
  (helpers/with-store
    (fn [store]
      (testing "makes an active account and returns it, with no hash and no identity"
        (let [account (add! store {:uid "ann" :email " Ann@Example.com " :display-name " Ann A " :role "member" :password password})]
          (is (= account-keys (set (keys account))))
          (is (= {:user/uid "ann" :user/email "Ann@Example.com" :user/display-name "Ann A" :user/role :member
                  :user/status :active :user/auth-method :password :user/revoked-at nil :user/admin-by-group? false}
                 (dissoc account :user/created-at :user/updated-at)))
          (is (= (:user/created-at account) (:user/updated-at account)))
          (is (= account (accounts/active store "ann")))))
      (testing "makes up a uid when there is none"
        (is (re-matches #"[0-9a-f-]{36}" (:user/uid (add! store {:email "b@x" :display-name "B" :role :admin :password password})))))
      (testing "makes an account of single sign-on"
        (is (= :oidc (:user/auth-method (add! store {:uid "sso" :email "s@x" :display-name "S" :role :member :issuer idp :subject "s"}))))
        (is (= "sso" (:user/uid (accounts/of-identity store idp "s")))))
      (testing "refuses what is not valid, the password before the address and the address before the name"
        (let [try! #(refused (fn [] (add! store (merge {:email "c@x" :display-name "C" :role :member :password password} %))))]
          (is (= :invalid-password (try! {:password "short" :email "bad" :display-name " "})))
          (is (= :invalid-email (try! {:email "bad" :display-name " "})))
          (is (= :invalid-email (try! {:email nil})))
          (is (= :invalid-display-name (try! {:display-name " "})))
          (is (= :invalid-role (try! {:role :owner})))
          (is (= :invalid-password (try! {:password "short" :role :owner})))
          (is (= :invalid-oidc-identity (try! {:issuer "" :subject "s"})))
          (is (= :invalid-oidc-identity (try! {:issuer nil :subject "s"})))))
      (testing "refuses a uid, address or identity that is taken, also by an account that was taken away"
        (member! store "gone" :member)
        (remove! store (:user/uid (accounts/of-password store "b@x" password)) "gone")
        (let [try! #(refused (fn [] (add! store (merge {:email "new@x" :display-name "N" :role :member} %))))]
          (is (= :conflict (try! {:uid "ann" :password password})))
          (is (= :conflict (try! {:email "GONE@example.com" :password password})))
          (is (= :conflict (try! {:issuer idp :subject "s"})))))
      (testing "is part of the transaction"
        (is (thrown? ExceptionInfo
              (in-tx store (fn [tx]
                             (accounts/add! tx {:uid "undone" :email "u@x" :display-name "U" :role :member :password password})
                             (throw (ex-info "undo" {}))))))
        (is (nil? (accounts/active store "undone")))))))


(deftest the-account-of-a-uid
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (testing "is the one with this uid, as it is now"
        (is (= "ann Name" (:user/display-name (accounts/active store "ann"))))
        (accounts/change! store "ann" "ann" {:display-name "Annie"})
        (is (= "Annie" (:user/display-name (accounts/active store "ann"))))
        (in-tx store #(is (= "ann" (:user/uid (accounts/active % "ann"))))))
      (testing "is nil when there is none or it was taken away"
        (is (nil? (accounts/active store "nobody")))
        (is (nil? (accounts/active store nil)))
        (remove! store "root" "ann")
        (is (nil? (accounts/active store "ann")))))))


(deftest the-account-of-an-identity
  (helpers/with-store
    (fn [store]
      (admin! store)
      (add! store {:uid "sso" :email "s@x" :display-name "S" :role :member :issuer idp :subject "s"})
      (testing "has the issuer and the subject"
        (is (= "sso" (:user/uid (accounts/of-identity store idp "s"))))
        (is (= account-keys (set (keys (accounts/of-identity store idp "s")))))
        (is (nil? (accounts/of-identity store idp "S")))
        (is (nil? (accounts/of-identity store "https://other.example.com" "s")))
        (is (nil? (accounts/of-identity store nil nil))))
      (testing "is nil when it was taken away"
        (remove! store "root" "sso")
        (is (nil? (accounts/of-identity store idp "s")))))))


(deftest the-account-of-a-password
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (testing "is the one of the address, whatever its case and the spaces at its ends"
        (let [account (accounts/of-password store " ANN@example.com " password)]
          (is (= "ann" (:user/uid account)))
          (is (= account-keys (set (keys account))))))
      (testing "is nil for another password, an unknown address and what is no address"
        (is (nil? (accounts/of-password store "ann@example.com" "correct horse battery stapl")))
        (is (nil? (accounts/of-password store "nobody@example.com" password)))
        (is (nil? (accounts/of-password store "not-an-email" password)))
        (is (nil? (accounts/of-password store nil nil))))
      (testing "is nil for an account of single sign-on and for one that was taken away"
        (accounts/connect! store "ann" {:issuer idp :subject "a"})
        (is (nil? (accounts/of-password store "ann@example.com" password)))
        (member! store "bob" :member)
        (remove! store "root" "bob")
        (is (nil? (accounts/of-password store "bob@example.com" password))))
      (testing "takes the same time whatever the address, as it always works through one hash"
        (let [password? secrets/password?
              worked-through (fn [email]
                               (let [hashes (atom [])]
                                 (with-redefs [secrets/password? (fn [given password-hash]
                                                                   (swap! hashes conj password-hash)
                                                                   (password? given password-hash))]
                                   (accounts/of-password store email "another password"))
                                 (mapv #(str/starts-with? (str %) "argon2id") @hashes)))]
          (doseq [email ["root@example.com" "nobody@example.com" "not-an-email" "ann@example.com" "bob@example.com"]]
            (is (= [true] (worked-through email)) email)))))))


(deftest whether-there-was-ever-an-account
  (helpers/with-store
    (fn [store]
      (testing "not in a new store"
        (is (false? (accounts/any? store))))
      (testing "from the first account on, also in a transaction"
        (admin! store)
        (is (true? (accounts/any? store)))
        (in-tx store #(is (true? (accounts/any? %)))))))
  (testing "also when that one was taken away"
    (helpers/with-store
      (fn [store]
        (admin! store)
        (jdbc/execute! (:datasource store) ["UPDATE accounts SET status = 'revoked', revoked_at = 'x'"])
        (is (true? (accounts/any? store)))))))


(deftest every-account
  (helpers/with-store
    (fn [store]
      (admin! store)
      (doseq [uid ["eve" "bob" "dan" "cat"]]
        (member! store uid :member))
      (remove! store "root" "dan")
      (testing "by address, also those taken away"
        (is (= ["bob" "cat" "dan" "eve" "root"] (map :user/uid (accounts/all store "root"))))
        (is (every? #(= account-keys (set (keys %))) (accounts/all store "root"))))
      (testing "only for an admin"
        (is (= :admin-required (refused #(accounts/all store "bob"))))
        (is (= :not-active (refused #(accounts/all store "dan"))))))))


(deftest who-is-asked-for
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (testing "an active account, in a store or a transaction"
        (is (= "ann" (:user/uid (accounts/require-active! store "ann"))))
        (in-tx store #(is (= "ann" (:user/uid (accounts/require-active! % "ann")))))
        (is (= :not-active (refused #(accounts/require-active! store "nobody")))))
      (testing "an active admin, in a store or a transaction"
        (is (= "root" (:user/uid (accounts/require-admin! store "root"))))
        (in-tx store #(is (= "root" (:user/uid (accounts/require-admin! % "root")))))
        (is (= :admin-required (refused #(accounts/require-admin! store "ann"))))
        (is (= :not-active (refused #(accounts/require-admin! store "nobody"))))
        (member! store "old" :admin)
        (remove! store "root" "old")
        (is (= :not-active (refused #(accounts/require-admin! store "old"))))))))


(deftest changing-an-account
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (member! store "bob" :member)
      (testing "changes your own name and returns the account"
        (let [before (accounts/active store "ann")
              after  (accounts/change! store "ann" "ann" {:display-name " Annie "})]
          (is (= "Annie" (:user/display-name after)))
          (is (= :member (:user/role after)))
          (is (= account-keys (set (keys after))))
          (is (not= (:user/updated-at before) (:user/updated-at after)))))
      (testing "lets an admin change the name and the role of another"
        (is (= ["Bobby" :admin] ((juxt :user/display-name :user/role)
                                 (accounts/change! store "root" "bob" {:display-name "Bobby" :role "admin"}))))
        (is (= :member (:user/role (accounts/change! store "root" "bob" {:role :member})))))
      (testing "refuses the rest to who is no admin"
        (is (= :admin-required (refused #(accounts/change! store "ann" "bob" {:display-name "X"}))))
        (is (= :admin-required (refused #(accounts/change! store "ann" "ann" {:role :admin})))))
      (testing "lets nobody change their own role, also with another admin around"
        (is (= :self-target (refused #(accounts/change! store "root" "root" {:role :member}))))
        (accounts/change! store "root" "bob" {:role :admin})
        (is (= :self-target (refused #(accounts/change! store "root" "root" {:role :member})))))
      (testing "changes all or nothing"
        (is (= :invalid-display-name (refused #(accounts/change! store "root" "ann" {:role :admin :display-name " "}))))
        (is (= :invalid-role (refused #(accounts/change! store "root" "ann" {:role :owner :display-name "New"}))))
        (is (= ["Annie" :member] ((juxt :user/display-name :user/role) (accounts/active store "ann")))))
      (testing "refuses an unknown account, one that was taken away and an actor that is not active"
        (is (= :not-found (refused #(accounts/change! store "root" "nobody" {:display-name "X"}))))
        (remove! store "root" "ann")
        (is (= :target-not-active (refused #(accounts/change! store "root" "ann" {:display-name "X"}))))
        (is (= :not-active (refused #(accounts/change! store "ann" "ann" {:display-name "X"}))))))))


(deftest connecting-single-sign-on
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (member! store "bob" :member)
      (let [before (accounts/active store "ann")]
        (testing "ends the password and leaves the rest"
          (is (nil? (accounts/connect! store "ann" {:issuer idp :subject "a"})))
          (is (= (assoc (dissoc before :user/updated-at) :user/auth-method :oidc)
                 (dissoc (accounts/of-identity store idp "a") :user/updated-at)))
          (is (nil? (accounts/of-password store "ann@Example.com" password)))))
      (testing "gives an identity to one account at most"
        (is (= :conflict (refused #(accounts/connect! store "bob" {:issuer idp :subject "a"}))))
        (is (= :password (:user/auth-method (accounts/active store "bob")))))
      (testing "refuses an account that is connected, unknown or taken away"
        (is (= :conflict (refused #(accounts/connect! store "ann" {:issuer idp :subject "other"}))))
        (is (= :conflict (refused #(accounts/connect! store "nobody" {:issuer idp :subject "n"}))))
        (remove! store "root" "bob")
        (is (= :conflict (refused #(accounts/connect! store "bob" {:issuer idp :subject "b"})))))
      (testing "refuses an identity with a blank part"
        (doseq [identity [{:issuer "" :subject "s"} {:issuer idp :subject " "} {}]]
          (is (= :invalid-oidc-identity (refused #(accounts/connect! store "root" identity))) (pr-str identity))
          (is (= :invalid-oidc-identity (refused #(accounts/require-identity! identity))) (pr-str identity)))
        (is (nil? (accounts/require-identity! {:issuer idp :subject "s"})))))))


(deftest taking-an-account-away
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (testing "refuses who is no admin, and yourself"
        (is (= :admin-required (refused #(remove! store "ann" "root"))))
        (is (= :admin-required (refused #(remove! store "ann" "ann"))))
        (is (= :not-active (refused #(remove! store "nobody" "ann"))))
        (is (= :self-target (refused #(remove! store "root" "root"))))
        (member! store "bob" :admin)
        (is (= :self-target (refused #(remove! store "root" "root")))))
      (testing "refuses an unknown account"
        (is (= :not-found (refused #(remove! store "root" "nobody")))))
      (testing "is part of the transaction"
        (is (thrown? ExceptionInfo
              (in-tx store (fn [tx]
                             (accounts/remove! tx "root" "ann")
                             (throw (ex-info "undo" {}))))))
        (is (some? (accounts/active store "ann"))))
      (testing "takes it away and returns it"
        (let [account (remove! store "root" "ann")]
          (is (= :revoked (:user/status account)))
          (is (string? (:user/revoked-at account)))
          (is (= account-keys (set (keys account))))
          (is (nil? (accounts/active store "ann")))))
      (testing "refuses one that was taken away already"
        (is (= :target-not-active (refused #(remove! store "root" "ann"))))))))


(deftest the-form-of-an-address-and-a-role
  (testing "an address is compared without spaces at the ends, in lower case"
    (is (= "ann@example.com" (accounts/normalize-email " Ann@Example.COM "))))
  (testing "what is no address is refused"
    (doseq [email [nil "" "  " "ann.example.com"]]
      (is (= :invalid-email (refused #(accounts/normalize-email email))) (pr-str email))))
  (testing "a role is admin or member"
    (is (= [:admin :member :admin] (map accounts/require-role [:admin "member" "admin"])))
    (doseq [role [nil "" "owner" :owner]]
      (is (= :invalid-role (refused #(accounts/require-role role))) (pr-str role))))
  (testing "an address is taken by an account, also by one that was taken away"
    (helpers/with-store
      (fn [store]
        (admin! store)
        (member! store)
        (remove! store "root" "ann")
        (in-tx store (fn [tx]
                       (is (true? (accounts/address-taken? tx " ANN@example.com ")))
                       (is (false? (accounts/address-taken? tx "an@example.com")))
                       (is (= :invalid-email (refused #(accounts/address-taken? tx "bad"))))))))))


(deftest admins-of-a-group
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (member! store "bob" :member)
      (provider-groups/configure! store {:source :sign-in :admin-group "keepers"})
      (provider-groups/remember! store "ann" ["keepers"])
      (let [role   (comp (juxt :user/role :user/admin-by-group?) #(accounts/active store %))
            change #(accounts/change! store %1 %2 {:role %3})]
        (testing "are admins, and it says why"
          (is (= [:admin true] (role "ann")))
          (is (= [:admin false] (role "root")))
          (is (= [:member false] (role "bob")))
          (is (= :admin (:user/role (accounts/require-admin! store "ann"))))
          (is (= {"ann" [:admin true] "bob" [:member false] "root" [:admin false]}
                 (into {} (map (juxt :user/uid (juxt :user/role :user/admin-by-group?))) (accounts/all store "ann")))))
        (testing "cannot be made members here"
          (is (= :admin-by-group (refused #(change "root" "ann" :member)))))
        (testing "do not count as the last admin, as they can all be gone tomorrow"
          (is (= :last-admin (refused #(change "ann" "root" :member))))
          (is (= :last-admin (refused #(remove! store "ann" "root"))))
          (change "ann" "bob" :admin)
          (is (= [:member false] (do (change "ann" "root" :member) (role "root"))))
          (change "bob" "root" :admin))
        (testing "are none any more once they leave it, or it is too long ago"
          (helpers/pass-days! store 8)
          (is (= [:member false] (role "ann")))
          (provider-groups/remember! store "ann" ["keepers"])
          (is (= [:admin true] (role "ann")))
          (provider-groups/remember! store "ann" ["others"])
          (is (= [:member false] (role "ann")))
          (is (= :admin-required (refused #(accounts/require-admin! store "ann")))))
        (testing "stay admins when they were made one here too"
          (provider-groups/remember! store "ann" ["keepers"])
          (change "root" "ann" :admin)
          (provider-groups/remember! store "ann" [])
          (is (= [:admin false] (role "ann"))))))))


(deftest the-group-that-makes-admins
  (helpers/with-store
    (fn [store]
      (member! store)
      (member! store "bob" :member)
      (provider-groups/remember! store "ann" ["dnd" "keepers"])
      (provider-groups/remember! store "bob" ["dnd"])
      (let [roles-with (fn [settings]
                         (provider-groups/configure! store settings)
                         (map #(:user/role (accounts/active store %)) ["ann" "bob"]))]
        (testing "is the one that the configuration named last"
          (is (= [:admin :member] (roles-with {:source :sign-in :admin-group "keepers"})))
          (is (= [:admin :admin] (roles-with {:source :sign-in :admin-group "dnd"}))))
        (testing "is none when it names none"
          (doseq [none [nil "" " "]]
            (is (= [:admin :admin] (roles-with {:source :sign-in :admin-group "dnd"})))
            (is (= [:member :member] (roles-with {:source :sign-in :admin-group none})) (pr-str none))))
        (testing "is worth nothing when groups are not used"
          (is (= [:member :member] (roles-with {:source nil :admin-group "dnd"}))))))))


(deftest following-the-address-at-the-provider
  (helpers/with-store
    (fn [store]
      (add! store {:uid "sso" :email "s@x" :display-name "S" :role :member :issuer idp :subject "s"})
      (member! store)
      (add! store {:uid "gone" :email "gone@x" :display-name "G" :role :member :issuer idp :subject "g"})
      (admin! store)
      (remove! store "root" "gone")
      (let [email #(:user/email (accounts/active store %))]
        (testing "gives the account the new address, also for looking it up, and changes nothing else"
          (let [before (accounts/active store "sso")]
            (is (nil? (accounts/follow-address! store "sso" " New@X ")))
            (is (= "New@X" (email "sso")))
            (is (= "sso" (:user/uid (accounts/of-address store "new@x"))))
            (is (nil? (accounts/of-address store "s@x")))
            (is (= (dissoc before :user/email :user/updated-at)
                   (dissoc (accounts/active store "sso") :user/email :user/updated-at)))))
        (testing "changes nothing for the address that it has"
          (let [before (accounts/active store "sso")]
            (accounts/follow-address! store "sso" "New@X")
            (is (= before (accounts/active store "sso")))))
        (testing "changes nothing when another account has the address, also one that was taken away"
          (doseq [taken ["ANN@example.com" "gone@x"]]
            (is (nil? (accounts/follow-address! store "sso" taken)))
            (is (= "New@X" (email "sso")) taken)))
        (testing "changes nothing for what is no address"
          (doseq [nothing [nil "" "  " "somebody"]]
            (is (nil? (accounts/follow-address! store "sso" nothing)))
            (is (= "New@X" (email "sso")) (pr-str nothing))))
        (testing "leaves alone an account that has a password, was taken away or is unknown"
          (doseq [uid ["ann" "gone" "nobody"]]
            (is (nil? (accounts/follow-address! store uid "free@x"))))
          (is (= "ann@Example.com" (email "ann")))
          (is (nil? (accounts/of-address store "free@x"))))))))


(deftest the-name-at-the-provider
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (add! store {:uid "sso" :email "s@x" :display-name "S" :role :member :issuer idp :subject "s"})
      (let [called #(:user/display-name (accounts/active store %))]
        (testing "is the only name of an account with single sign-on"
          (doseq [actor ["sso" "root"]
                  refuse [accounts/change! accounts/require-change!]]
            (is (= :name-of-provider (refused #(refuse store actor "sso" {:display-name "Mine"})))))
          (is (= "S" (called "sso"))))
        (testing "can be sent back as it is, with another change"
          (is (= [:admin "S"] ((juxt :user/role :user/display-name)
                               (accounts/change! store "root" "sso" {:display-name "S" :role :admin})))))
        (testing "is taken over"
          (is (nil? (accounts/follow-name! store "sso" " Sam ")))
          (is (= "Sam" (called "sso"))))
        (testing "changes nothing when it is blank, or for an account that has a password or is unknown"
          (doseq [[uid named] {"sso" " " "ann" "Other" "nobody" "Other"}]
            (is (nil? (accounts/follow-name! store uid named))))
          (is (= ["Sam" "ann Name"] (map called ["sso" "ann"]))))
        (testing "stays when the account was taken away"
          (remove! store "root" "sso")
          (is (nil? (accounts/follow-name! store "sso" "Other"))))))))


(deftest asking-whether-a-change-is-possible
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (testing "returns the account as it is, and changes nothing"
        (let [before (accounts/active store "ann")]
          (is (= before (accounts/require-change! store "root" "ann" {:display-name "New" :role :admin})))
          (is (= before (accounts/active store "ann")))))
      (testing "refuses what the change refuses"
        (doseq [[kind actor target changes] [[:not-active "nobody" "ann" {}]
                                             [:admin-required "ann" "root" {}]
                                             [:admin-required "ann" "ann" {:role :admin}]
                                             [:not-found "root" "nobody" {}]
                                             [:invalid-role "root" "ann" {:role :owner}]
                                             [:self-target "root" "root" {:role :member}]
                                             [:invalid-display-name "ann" "ann" {:display-name " "}]]
                refuse [accounts/change! accounts/require-change!]]
          (is (= kind (refused #(refuse store actor target changes))) (pr-str kind)))))))


(deftest an-account-that-waits
  (helpers/with-store
    (fn [store]
      (admin! store)
      (let [{:user/keys [uid]} (add! store {:email "cy@example.com" :display-name "Cy" :role :member :waits? true})]
        (testing "is an account of single sign-on that nobody can sign in to"
          (is (= [:active :oidc] ((juxt :user/status :user/auth-method) (accounts/active store uid))))
          (is (nil? (accounts/of-password store "cy@example.com" ""))))
        (testing "gets its identity once"
          (is (nil? (accounts/connect! store uid {:issuer idp :subject "cy"})))
          (is (= uid (:user/uid (accounts/of-identity store idp "cy"))))
          (is (= :conflict (refused #(accounts/connect! store uid {:issuer idp :subject "other"})))))))))


(deftest taking-an-account-away-for-a-directory
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (let [before   (accounts/active store "ann")
            suspend! (fn [uid] (in-tx store #(accounts/suspend! % uid)))
            restore! (fn [uid] (in-tx store #(accounts/restore! % uid)))]
        (testing "says whether it changed anything"
          (is (= [true false] [(suspend! "ann") (suspend! "ann")]))
          (is (nil? (accounts/active store "ann"))))
        (testing "leaves it whole for when it is given back"
          (is (= [true false] [(restore! "ann") (restore! "ann")]))
          (is (= (dissoc before :user/updated-at) (dissoc (accounts/active store "ann") :user/updated-at)))
          (is (some? (accounts/of-password store "ann@example.com" password))))
        (testing "is refused for an unknown one and for the last administrator"
          (is (= [:not-found :last-admin] (map (fn [uid] (refused #(suspend! uid))) ["nobody" "root"])))
          (is (false? (restore! "nobody"))))))))


(deftest deleting-an-account
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (accounts/connect! store "ann" {:issuer idp :subject "a"})
      (let [delete! (fn [uid] (in-tx store #(accounts/delete! % uid)))]
        (testing "is refused for an unknown one and for the last administrator"
          (is (= [:not-found :last-admin] (map (fn [uid] (refused #(delete! uid))) ["nobody" "root"]))))
        (is (nil? (delete! "ann")))
        (testing "is for good"
          (is (nil? (accounts/active store "ann")))
          (is (false? (in-tx store #(accounts/restore! % "ann"))))
          (is (= :not-found (refused #(delete! "ann"))))
          (is (= :not-found (refused #(in-tx store (fn [tx] (accounts/suspend! tx "ann")))))))
        (testing "leaves it in the list as it was"
          (is (= ["ann@Example.com" "ann Name" :revoked]
                 (some #(when (= "ann" (:user/uid %)) ((juxt :user/email :user/display-name :user/status) %)) (accounts/all store "root")))))
        (testing "leaves its address and identity to another"
          (is (nil? (accounts/of-identity store idp "a")))
          (add! store {:uid "new" :email "ann@example.com" :display-name "New Ann" :role :member :issuer idp :subject "a"})
          (is (= "new" (:user/uid (accounts/of-identity store idp "a")))))
        (testing "works for one that was taken away before, and for the next with that address"
          (remove! store "root" "new")
          (is (nil? (delete! "new")))
          (is (some? (member! store "ann2" :member))))))))


(deftest what-a-directory-says-of-an-account
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (member! store "bob" :member)
      (let [put-address! (fn [uid email] (in-tx store #(accounts/put-address! % uid email)))
            said         #((juxt :user/display-name :user/email) (accounts/active store %))]
        (testing "is its name and address, also with a password"
          (is (nil? (accounts/put-name! store "ann" " Anna ")))
          (is (nil? (put-address! "ann" "Anna@example.com")))
          (is (= ["Anna" "Anna@example.com"] (said "ann")))
          (is (some? (accounts/of-password store "anna@example.com" password))))
        (testing "is refused when it cannot be, or is another's"
          (is (= :invalid-display-name (refused #(accounts/put-name! store "ann" " "))))
          (is (= :invalid-email (refused #(put-address! "ann" "anna"))))
          (is (= :conflict (refused #(put-address! "ann" "BOB@example.com"))))
          (is (= ["Anna" "Anna@example.com"] (said "ann"))))
        (testing "is an address, but no name, for one that was taken away"
          (remove! store "root" "bob")
          (accounts/put-name! store "bob" "Bobby")
          (put-address! "bob" "bobby@example.com")
          (in-tx store #(accounts/restore! % "bob"))
          (is (= ["bob Name" "bobby@example.com"] (said "bob"))))
        (testing "changes nothing for an unknown one"
          (is (nil? (accounts/put-name! store "nobody" "N")))
          (is (nil? (put-address! "nobody" "n@example.com"))))))))


(deftest photos
  (helpers/with-store
    (fn [store]
      (admin! store)
      (member! store)
      (member! store "bob" :member)
      (let [photo #(some-> (accounts/photo store %1 %2) vec)]
        (testing "are none until someone gets one"
          (is (= [{} nil] [(accounts/photo-ids store) (photo "ann" "p1")])))
        (testing "are each of one account, under their id"
          (is (nil? (accounts/put-photo! store "ann" {:id "p1" :jpeg (byte-array [1 -2 0])})))
          (accounts/put-photo! store "bob" {:id "p2" :jpeg (byte-array [3])})
          (is (= {"ann" "p1" "bob" "p2"} (accounts/photo-ids store)))
          (is (= [[1 -2 0] [3]] [(photo "ann" "p1") (photo "bob" "p2")]))
          (is (= [nil nil nil] [(photo "ann" "p2") (photo "ann" nil) (photo "nobody" "p1")])))
        (testing "take the place of the one before"
          (accounts/put-photo! store "ann" {:id "p3" :jpeg (byte-array [4])})
          (is (= [{"ann" "p3" "bob" "p2"} [4] nil] [(accounts/photo-ids store) (photo "ann" "p3") (photo "ann" "p1")])))
        (testing "go away with nil, also when there is none"
          (is (= [nil nil] (repeatedly 2 #(accounts/put-photo! store "ann" nil))))
          (is (= {"bob" "p2"} (accounts/photo-ids store))))
        (testing "stay with an account that was taken away, until it is deleted"
          (remove! store "root" "bob")
          (is (= {"bob" "p2"} (accounts/photo-ids store)))
          (in-tx store #(accounts/delete! % "bob"))
          (is (= {} (accounts/photo-ids store))))))))
