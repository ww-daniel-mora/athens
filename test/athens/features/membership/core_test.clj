(ns athens.features.membership.core-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.api-tokens.core              :as api-tokens]
    [athens.features.graph-access.core            :as graph-access]
    [athens.features.membership.core              :as membership]
    [athens.lib.secrets.core                      :as secrets]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.java.io                              :as io]
    [clojure.test                                 :refer [deftest is testing]]
    [next.jdbc                                    :as jdbc]
    [next.jdbc.result-set                         :as result-set])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.time
      Duration
      Instant)))


(def ^:private password "a sufficiently long password")


(def ^:private invite-keys
  #{:invite/uid :invite/reserved-user-uid :invite/kind :invite/email :invite/role :invite/graph-uid :invite/graph-name :invite/inviter-user-uid
    :invite/created-at :invite/expires-at :invite/consumed-at :invite/revoked-at
    :invite/email-delivery-status :invite/email-delivery-attempts :invite/email-delivered-at
    :invite/email-failed-at :invite/email-last-error-code})


(defn- refused
  "The kind of a refusal. Calls `f` once."
  [f]
  (try (f) nil (catch ExceptionInfo ex (:refused (ex-data ex)))))


(defn- broken
  [& _]
  (throw (ex-info "broken" {})))


(defn- rows
  [store sql]
  (jdbc/execute! (:datasource store) [sql] {:builder-fn result-set/as-unqualified-kebab-maps}))


(defn- with-people
  "A store with the admin `root` and the member `ann`."
  [f]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "root" :email "root@example.com" :display-name "Root" :role :admin})
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (f store))))


(defn- link!
  ([store]
   (link! store "root" :member))
  ([store actor role]
   (membership/invite! store actor {:kind :link :role role :graph "first"})))


(defn- sent
  [_ _]
  {:sent? true :attempts 2})


(defn- not-sent
  [_ _]
  {:sent? false :attempts 3 :error-code :network-transient})


(defn- mail!
  "An invite by email and its token."
  ([store email]
   (mail! store email :member))
  ([store email role]
   (let [token  (atom nil)
         invite (membership/invite! store "root" {:kind :email :email email :role role :graph "first"}
                                    (fn [_ raw-token] (reset! token raw-token) {:sent? true :attempts 1}))]
     (assoc invite :invite/token @token))))


(defn- claim
  [email]
  {:email email :display-name "New Person" :password password})


(defn- sso
  [email]
  {:email email :email-verified? true :display-name "Single" :issuer "https://idp.example.com" :subject "subject-9"})


(defn- expire!
  "Makes the invite one that ran out long ago."
  [store invite]
  (jdbc/execute! (:datasource store) ["UPDATE invites SET created_at = '2000-01-01T00:00:00Z', expires_at = '2000-01-08T00:00:00Z' WHERE invite_uid = ?"
                                      (:invite/uid invite)]))


(defn- invite-of
  "The invite as it is listed."
  [store invite]
  (some #(when (= (:invite/uid invite) (:invite/uid %)) %)
        (membership/invites store "root")))


(deftest the-first-admin
  (helpers/with-store
    (fn [store]
      (testing "a bad address is refused before a bad password"
        (is (= :invalid-email
               (refused #(membership/first-admin! store {:email "bad" :display-name " " :password "x"})))))
      (testing "is whole"
        (with-redefs [graph-access/join! broken]
          (is (thrown? Exception (membership/first-admin! store (claim "boss@example.com")))))
        (is (false? (accounts/any? store))))
      (testing "makes an admin, who owns the first graph"
        (let [admin (membership/first-admin! store {:email " Boss@Example.com " :display-name "Boss" :password password})]
          (is (= [:admin "Boss@Example.com" "Boss" :password]
                 ((juxt :user/role :user/email :user/display-name :user/auth-method) admin)))
          (is (= [:owner] (mapv :graph/role (graph-access/mine store (:user/uid admin)))))
          (testing "once, also when that account was taken away"
            (is (= :bootstrap-closed (refused #(membership/first-admin! store (claim "two@example.com")))))
            (jdbc/execute! (:datasource store) ["UPDATE accounts SET status = 'revoked', revoked_at = created_at"])
            (is (= :bootstrap-closed (refused #(membership/first-admin! store (claim "two@example.com")))))))))))


(deftest a-link-invite
  (with-people
    (fn [store]
      (testing "returns the invite with its token"
        (let [invite (membership/invite! store "root" {:kind :link :role "admin" :email "not-used@example.com" :graph "first"})]
          (is (= (conj invite-keys :invite/token) (set (keys invite))))
          (is (= [:link nil :admin "root" nil nil nil]
                 ((juxt :invite/kind :invite/email :invite/role :invite/inviter-user-uid :invite/consumed-at
                        :invite/revoked-at :invite/email-delivery-status)
                  invite)))
          (is (.startsWith ^String (:invite/token invite) "athens_inv_"))
          (testing "of which only the hash is saved"
            (is (= [(secrets/hash-token (:invite/token invite))]
                   (mapv :token-hash (rows store "SELECT token_hash FROM invites")))))
          (testing "that works for the days of the store"
            (is (= (Duration/ofDays 7)
                   (Duration/between (Instant/parse (:invite/created-at invite))
                                     (Instant/parse (:invite/expires-at invite))))))
          (testing "and no other answer holds it"
            (is (= [(dissoc invite :invite/token)] (membership/invites store "root"))))))
      (testing "a kind that there is not throws, and saves nothing"
        (is (thrown? IllegalArgumentException (membership/invite! store "root" {:kind :post :role :member :graph "first"}))))
      (testing "refuses a role that there is not"
        (is (= :invalid-role (refused #(link! store "root" :owner)))))
      (testing "is whole"
        (with-redefs [athens.features.membership.core/->invite broken]
          (is (thrown? Exception (link! store)))))
      (is (= 1 (count (membership/invites store "root")))))))


(deftest an-invite-by-email
  (with-people
    (fn [store]
      (testing "is saved, then sent with its token, outside any transaction"
        (let [seen   (atom nil)
              invite (membership/invite!
                       store "root" {:kind :email :email " New@Example.com " :role :member :graph "first"}
                       (fn [invite raw-token]
                         (reset! seen {:invite invite :token raw-token :listed (invite-of store invite)})
                         (jdbc/execute! (:datasource store) ["UPDATE accounts SET display_name = 'Written' WHERE user_uid = 'ann'"])
                         (sent invite raw-token)))]
          (is (= (:invite @seen) (:listed @seen)))
          (is (= :pending (:invite/email-delivery-status (:invite @seen))))
          (is (.startsWith ^String (:token @seen) "athens_inv_"))
          (testing "and answers the invite marked as sent, without the token"
            (is (= (assoc (:invite @seen) :invite/email-delivery-status :sent :invite/email-delivery-attempts 2)
                   invite))
            (is (= invite-keys (set (keys invite))))
            (is (= "New@Example.com" (:invite/email invite)))
            (is (= [:sent 2] ((juxt :invite/email-delivery-status :invite/email-delivery-attempts)
                              (invite-of store invite))))
            (is (some? (:invite/email-delivered-at (invite-of store invite)))))))
      (testing "that is not sent is revoked and marked as failed"
        (let [token (atom nil)]
          (is (= :delivery-failed
                 (refused #(membership/invite! store "root" {:kind :email :email "failed@example.com" :role :member :graph "first"}
                                               (fn [invite raw-token] (reset! token raw-token) (not-sent invite raw-token))))))
          (let [failed (some #(when (= "failed@example.com" (:invite/email %)) %) (membership/invites store "root"))]
            (is (= [:failed 3 "network-transient"]
                   ((juxt :invite/email-delivery-status :invite/email-delivery-attempts :invite/email-last-error-code)
                    failed)))
            (is (some? (:invite/revoked-at failed)))
            (is (some? (:invite/email-failed-at failed))))
          (is (= :invite-unavailable (refused #(membership/accept! store @token (claim "failed@example.com")))))))
      (testing "stays pending when the sender throws, and the exception goes through"
        (is (thrown-with-msg? ExceptionInfo #"broken"
              (membership/invite! store "root" {:kind :email :email "thrown@example.com" :role :member :graph "first"} broken)))
        (let [pending (some #(when (= "thrown@example.com" (:invite/email %)) %) (membership/invites store "root"))]
          (is (= [:pending nil] ((juxt :invite/email-delivery-status :invite/revoked-at) pending)))))
      (testing "that was revoked while it was sent is refused"
        (doseq [[email answer] [["a@example.com" sent] ["b@example.com" not-sent]]]
          (is (= :invite-unavailable
                 (refused #(membership/invite! store "root" {:kind :email :email email :role :member :graph "first"}
                                               (fn [invite raw-token]
                                                 (membership/revoke-invite! store "root" (:invite/uid invite))
                                                 (answer invite raw-token)))))
              email)))
      (testing "that was used while it was sent stays used, and is not marked"
        (doseq [[email answer] [["c@example.com" sent] ["d@example.com" not-sent]]]
          (is (= :invite-unavailable
                 (refused #(membership/invite! store "root" {:kind :email :email email :role :member :graph "first"}
                                               (fn [invite raw-token]
                                                 (membership/accept! store raw-token {:display-name "Quick" :password "long enough"})
                                                 (answer invite raw-token)))))
              email)
          (let [invite (some #(when (= email (:invite/email %)) %) (membership/invites store "root"))]
            (is (some? (:invite/consumed-at invite)))
            (is (nil? (:invite/revoked-at invite)))
            (is (= :pending (:invite/email-delivery-status invite)))))))))


(deftest an-invite-by-email-that-is-refused
  (with-people
    (fn [store]
      (let [send! (fn [_ _] (is false "nothing is sent"))
            ask   (fn [actor email role]
                    (refused #(membership/invite! store actor {:kind :email :email email :role role :graph "first"} send!)))]
        (testing "a bad address, then one that has an account, then a role"
          (is (= :invalid-email (ask "root" "bad" :owner)))
          (is (= :conflict (ask "root" "ANN@example.com" :owner)))
          (is (= :invalid-role (ask "root" "new@example.com" :owner))))
        (is (= [] (membership/invites store "root")))
        (testing "is whole"
          (with-redefs [athens.features.membership.core/->invite broken]
            (is (thrown? Exception (membership/invite! store "root" {:kind :email :email "new@example.com" :role :member :graph "first"} send!))))
          (is (= [] (membership/invites store "root"))))))))


(deftest invites-are-for-admins
  (with-people
    (fn [store]
      (let [invite (:invite/uid (mail! store "new@example.com"))
            before (membership/invites store "root")]
        (doseq [[actor kind] [["ann" :admin-required] ["nobody" :not-active]]
                ask          [#(link! store actor :member)
                              #(membership/invite! store actor {:kind :email :email "bad" :role :member :graph "first"} sent)
                              #(membership/invites store actor)
                              #(membership/revoke-invite! store actor invite)
                              #(membership/revoke-invite! store actor "nothing")
                              #(membership/resend! store actor invite sent)
                              #(membership/resend! store actor "nothing" sent)]]
          (is (= kind (refused ask))))
        (is (= before (membership/invites store "root")))))))


(deftest the-list-of-invites
  (with-people
    (fn [store]
      (testing "is empty at first"
        (is (= [] (membership/invites store "root"))))
      (let [a (link! store)
            b (link! store)
            c (mail! store "c@example.com")]
        (doseq [[invite created] [[b "2103-01-01T00:00:00Z"] [c "2102-01-01T00:00:00Z"] [a "2101-01-01T00:00:00Z"]]]
          (jdbc/execute! (:datasource store) ["UPDATE invites SET created_at = ?, expires_at = '2200-01-01T00:00:00Z' WHERE invite_uid = ?" created (:invite/uid invite)]))
        (membership/accept! store (:invite/token a) (claim "a@example.com"))
        (membership/revoke-invite! store "root" (:invite/uid b))
        (testing "has every invite, the newest first, also used and revoked ones, without a token"
          (let [all (membership/invites store "root")]
            (is (= (map :invite/uid [b c a]) (map :invite/uid all)))
            (is (= [false false true] (map (comp some? :invite/consumed-at) all)))
            (is (= [true false false] (map (comp some? :invite/revoked-at) all)))
            (is (every? #(= invite-keys (set (keys %))) all))))))))


(deftest revoking-an-invite
  (with-people
    (fn [store]
      (let [invite (link! store)
            other  (link! store)
            used   (link! store)]
        (membership/accept! store (:invite/token used) (claim "used@example.com"))
        (testing "is whole"
          (with-redefs [athens.features.membership.core/->invite broken]
            (is (thrown? Exception (membership/revoke-invite! store "root" (:invite/uid invite)))))
          (is (nil? (:invite/revoked-at (invite-of store invite)))))
        (testing "stops it, returns it, and leaves the others"
          (let [revoked (membership/revoke-invite! store "root" (:invite/uid invite))]
            (is (some? (:invite/revoked-at revoked)))
            (is (= (invite-of store invite) revoked)))
          (is (= :invite-unavailable (refused #(membership/accept! store (:invite/token invite) (claim "x@example.com")))))
          (is (nil? (:invite/revoked-at (invite-of store other)))))
        (testing "refuses one that is unknown, used or revoked"
          (is (= :not-found (refused #(membership/revoke-invite! store "root" "nothing"))))
          (is (= :invite-unavailable (refused #(membership/revoke-invite! store "root" (:invite/uid used)))))
          (is (= :invite-unavailable (refused #(membership/revoke-invite! store "root" (:invite/uid invite))))))))))


(deftest sending-an-invite-again
  (with-people
    (fn [store]
      (helpers/insert-account! store {:uid "eve" :email "eve@example.com" :display-name "Eve" :role :admin})
      (let [old   (mail! store "Resend@example.com" :admin)
            token (atom nil)
            send! (fn [invite raw-token] (reset! token raw-token) (sent invite raw-token))
            new   (membership/resend! store "eve" (:invite/uid old) send!)]
        (testing "replaces it with a new one for the same address and role, made by who sends it"
          (is (not= (:invite/uid old) (:invite/uid new)))
          (is (not= (:invite/token old) @token))
          (is (= ["Resend@example.com" :admin "eve" :sent 2]
                 ((juxt :invite/email :invite/role :invite/inviter-user-uid :invite/email-delivery-status
                        :invite/email-delivery-attempts)
                  new)))
          (is (= invite-keys (set (keys new))))
          (is (some? (:invite/revoked-at (invite-of store old)))))
        (testing "the old token stops working, and the new one works"
          (is (= :invite-unavailable (refused #(membership/accept! store (:invite/token old) (claim "resend@example.com")))))
          (is (= "Resend@example.com" (:user/email (membership/accept! store @token (claim "resend@example.com"))))))
        (testing "refuses one that is unknown, used or a link"
          (is (= :not-found (refused #(membership/resend! store "root" "nothing" sent))))
          (is (= :invite-unavailable (refused #(membership/resend! store "root" (:invite/uid new) sent))))
          (is (thrown-with-msg? ExceptionInfo #"A consumed invitation cannot be resent"
                (membership/resend! store "root" (:invite/uid new) sent)))
          (is (= :wrong-invite-kind (refused #(membership/resend! store "root" (:invite/uid (link! store)) sent))))))
      (testing "also sends one that is expired or revoked"
        (let [expired (mail! store "late@example.com")
              revoked (mail! store "gone@example.com")]
          (expire! store expired)
          (membership/revoke-invite! store "root" (:invite/uid revoked))
          (is (= :sent (:invite/email-delivery-status (membership/resend! store "root" (:invite/uid expired) sent))))
          (is (= :sent (:invite/email-delivery-status (membership/resend! store "root" (:invite/uid revoked) sent)))))))))


(deftest sending-again-fails
  (with-people
    (fn [store]
      (let [old (mail! store "new@example.com")]
        (testing "as a whole before anything is sent"
          (with-redefs [athens.features.membership.core/->invite broken]
            (is (thrown? Exception (membership/resend! store "root" (:invite/uid old) (fn [_ _] (is false "sent"))))))
          (is (= 1 (count (membership/invites store "root"))))
          (is (nil? (:invite/revoked-at (invite-of store old)))))
        (testing "as invite! does when the new one is not sent"
          (is (= :delivery-failed (refused #(membership/resend! store "root" (:invite/uid old) not-sent))))
          (is (= [:failed :sent] (map :invite/email-delivery-status (membership/invites store "root"))))
          (is (every? :invite/revoked-at (membership/invites store "root"))))))))


(deftest accepting-an-invite
  (with-people
    (fn [store]
      (let [invite (link! store)]
        (testing "is whole, and a refused claim leaves the invite"
          (with-redefs [graph-access/join! broken]
            (is (thrown? Exception (membership/accept! store (:invite/token invite) (claim "new@example.com")))))
          (is (nil? (:invite/consumed-at (invite-of store invite))))
          (is (= :conflict (refused #(membership/accept! store (:invite/token invite) (claim "ann@example.com")))))
          (is (nil? (:invite/consumed-at (invite-of store invite)))))
        (testing "makes the account in the first graph, with the role of the invite and no other"
          (let [account (membership/accept! store (:invite/token invite)
                                            (assoc (claim "new@example.com") :role :admin :uid "mine"))]
            (is (= [(:invite/reserved-user-uid invite) "new@example.com" "New Person" :member :password]
                   ((juxt :user/uid :user/email :user/display-name :user/role :user/auth-method) account)))
            (is (= [:member] (mapv :graph/role (graph-access/mine store (:user/uid account)))))
            (is (some? (:invite/consumed-at (invite-of store invite))))))
        (testing "works once"
          (is (= :invite-unavailable
                 (refused #(membership/accept! store (:invite/token invite) (claim "two@example.com"))))))
        (testing "not after it expires"
          (let [late (link! store)]
            (expire! store late)
            (is (= :invite-unavailable
                   (refused #(membership/accept! store (:invite/token late) (claim "late@example.com")))))))
        (testing "not with another token"
          (is (= :invite-unavailable
                 (refused #(membership/accept! store (str (:invite/token (link! store)) "x") (claim "x@example.com"))))))))))


(deftest an-invite-to-a-graph
  (with-people
    (fn [store]
      (let [make!   (fn [user] (:graph/uid (graph-access/make! store user "athens" {:name user :color :red})))
            mine    (make! "root")
            hers    (make! "ann")
            invite! (fn [user graph] (membership/invite! store user {:kind :link :role :admin :graph graph}))
            graphs  (fn [account] (mapv (juxt :graph/uid :graph/role) (graph-access/mine store (:user/uid account))))]
        (testing "puts the new account in that graph only, as a member"
          (let [invite (invite! "root" mine)]
            (is (= mine (:invite/graph-uid invite)))
            (is (= [[mine :member]] (graphs (membership/accept! store (:invite/token invite) (claim "new@example.com")))))))
        (testing "says the name that the graph has now"
          (let [invite (invite! "root" mine)]
            (is (= "root" (:invite/graph-name invite)))
            (graph-access/change! store "root" mine {:name "Renamed"})
            (is (= "Renamed" (:invite/graph-name (invite-of store invite))))))
        (testing "is refused when it names none, and is not one to the first graph"
          (let [before (membership/invites store "root")]
            (is (= :not-found (refused #(invite! "root" nil))))
            (is (= :not-found (refused #(membership/invite! store "root" {:kind :link :role :member}))))
            (is (= :not-found (refused #(membership/invite! store "root" {:kind :email :email "n@example.com" :role :member} sent))))
            (is (= before (membership/invites store "root")))))
        (testing "is for an admin who owns the graph"
          (is (= :admin-required (refused #(invite! "ann" hers))))
          (is (= :not-found (refused #(invite! "root" hers))))
          (graph-access/add-person! store "ann" hers "root@example.com")
          (is (= :owner-required (refused #(invite! "root" hers))))
          (testing "the first graph too"
            (helpers/insert-account! store {:uid "eve" :email "eve@example.com" :display-name "Eve"})
            (accounts/change! store "root" "eve" {:role :admin})
            (is (= :owner-required (refused #(invite! "eve" "first"))))))
        (testing "keeps its graph when it is sent again"
          (let [old   (membership/invite! store "root" {:kind :email :email "m@example.com" :role :member :graph mine} sent)
                token (atom nil)
                new   (membership/resend! store "root" (:invite/uid old) (fn [_ raw] (reset! token raw) (sent nil raw)))]
            (is (= mine (:invite/graph-uid new)))
            (testing "and only by an owner of it, else the old one stays"
              (helpers/insert-account! store {:uid "max" :email "max@example.com" :display-name "Max" :role :admin})
              (is (= :not-found (refused #(membership/resend! store "max" (:invite/uid new) sent))))
              (is (nil? (:invite/revoked-at (invite-of store new)))))
            (is (= [[mine :member]] (graphs (membership/accept! store @token (claim "m@example.com")))))))))))


;; Invites from before other graphs could have them.
(deftest an-invite-that-was-saved-without-a-graph
  (with-people
    (fn [store]
      (let [old (link! store)]
        (jdbc/execute! (:datasource store) ["UPDATE invites SET graph_uid = NULL"])
        (jdbc/execute! (:datasource store) [(slurp (io/resource "db/migration/V009__invites_name_their_graph.sql"))])
        (testing "is one to the first graph, which it now says"
          (is (= ["first" "Athens"] ((juxt :invite/graph-uid :invite/graph-name) (invite-of store old))))
          (let [account (membership/accept! store (:invite/token old) (claim "new@example.com"))]
            (is (= ["first"] (mapv :graph/uid (graph-access/mine store (:user/uid account)))))))))))


(deftest accepting-has-one-winner
  (with-people
    (fn [store]
      (let [{:invite/keys [token]} (link! store)
            results (mapv deref [(future (refused #(membership/accept! store token (claim "one@example.com"))))
                                 (future (refused #(membership/accept! store token (claim "two@example.com"))))])]
        (is (= #{nil :invite-unavailable} (set results)))))))


(deftest accepting-an-invite-by-email
  (with-people
    (fn [store]
      (testing "only for that address, and case and spaces do not count"
        (let [invite (mail! store "Bound@Example.com" :admin)
              token  (:invite/token invite)]
          (is (= :invite-email-mismatch (refused #(membership/accept! store token (claim "other@example.com")))))
          (is (= :invite-email-mismatch (refused #(membership/accept! store token (sso "other@example.com")))))
          (let [account (membership/accept! store token (claim "  bound@EXAMPLE.com "))]
            (is (= ["Bound@Example.com" :admin] ((juxt :user/email :user/role) account)))
            (is (= [:owner] (mapv :graph/role (graph-access/mine store (:user/uid account))))))))
      (testing "a claim with no address gets the invited one"
        (let [token (:invite/token (mail! store "quiet@example.com"))]
          (is (= "quiet@example.com" (:user/email (membership/accept! store token (sso nil))))))))))


(deftest accepting-with-single-sign-on
  (with-people
    (fn [store]
      (let [{:invite/keys [token]} (link! store)]
        (testing "needs a verified address, before everything else"
          (doseq [verified [false nil]]
            (is (= :unverified-oidc-email
                   (refused #(membership/accept! store "nothing" (assoc (sso "bad") :email-verified? verified :issuer "")))))
            (is (= :unverified-oidc-email
                   (refused #(membership/accept! store token (assoc (sso "new@example.com") :email-verified? verified)))))))
        (testing "needs an identity, before the invite"
          (doseq [k [:issuer :subject]]
            (is (= :invalid-oidc-identity (refused #(membership/accept! store "nothing" (assoc (sso "bad") k ""))))))
          (is (= :invalid-oidc-identity (refused #(membership/accept! store token (assoc (sso "new@example.com") :issuer nil))))))
        (testing "refuses a claim without an address, as a link names none"
          (is (= :invalid-email (refused #(membership/accept! store token (sso nil))))))
        (testing "makes an account that signs in with that identity"
          (let [account (membership/accept! store token (sso "new@example.com"))]
            (is (= :oidc (:user/auth-method account)))
            (is (= account (accounts/of-identity store "https://idp.example.com" "subject-9")))))))))


(deftest signing-up
  (with-people
    (fn [store]
      (let [account (membership/sign-up! store (sso " New@example.com ") true)]
        (testing "makes an account that signs in with that identity"
          (is (= account (accounts/of-identity store "https://idp.example.com" "subject-9")))
          (is (= ["New@example.com" "Single" :oidc :active]
                 ((juxt :user/email :user/display-name :user/auth-method :user/status) account))))
        (testing "makes a member, whatever the claim says"
          (is (= :member (:user/role account)))
          (is (= :member (:user/role (membership/sign-up! store (assoc (sso "boss@example.com") :subject "boss" :role :admin) true)))))
        (testing "puts the account in the first graph only, as a member"
          (graph-access/make! store "root" "athens" {:name "Private" :color :red})
          (is (= [["first" :member]] (map (juxt :graph/uid :graph/role) (graph-access/mine store (:user/uid account))))))
        (testing "or in no graph"
          (let [{:user/keys [uid]} (membership/sign-up! store (assoc (sso "alone@example.com") :subject "alone") false)]
            (is (= :active (:user/status (accounts/active store uid))))
            (is (= [] (graph-access/mine store uid)))))
        (testing "refuses an identity or an address that an account has"
          (is (= :conflict (refused #(membership/sign-up! store (sso "another@example.com") true))))
          (is (= :conflict (refused #(membership/sign-up! store (assoc (sso "NEW@example.com") :subject "other") true)))))
        (testing "keeps out who was taken away, with the old identity and with the old address"
          (membership/remove! store "root" (:user/uid account))
          (is (= :conflict (refused #(membership/sign-up! store (sso "another@example.com") true))))
          (is (= :conflict (refused #(membership/sign-up! store (assoc (sso "new@example.com") :subject "other") true))))
          (is (nil? (accounts/of-identity store "https://idp.example.com" "subject-9"))))
        (testing "needs a verified address, before everything else"
          (doseq [verified [false nil]]
            (is (= :unverified-oidc-email
                   (refused #(membership/sign-up! store (assoc (sso "bad") :email-verified? verified :issuer "") true))))))
        (testing "makes no account when it cannot join the graph"
          (with-redefs [graph-access/join! (fn [& _] (throw (ex-info "The disk is full" {})))]
            (is (thrown-with-msg? Exception #"disk is full"
                  (membership/sign-up! store (assoc (sso "x@example.com") :subject "other") true))))
          (is (nil? (accounts/of-identity store "https://idp.example.com" "other"))))
        (testing "refuses what no account can have"
          (is (= :invalid-email (refused #(membership/sign-up! store (assoc (sso nil) :subject "other") true))))
          (is (= :invalid-display-name
                 (refused #(membership/sign-up! store (assoc (sso "x@example.com") :subject "other" :display-name " ") true))))
          (doseq [k [:issuer :subject]]
            (is (= :invalid-oidc-identity (refused #(membership/sign-up! store (assoc (sso "x@example.com") k "") true)))))))))
  (testing "never makes the first account, which is an admin"
    (helpers/with-store
      (fn [store]
        (is (= :no-first-account (refused #(membership/sign-up! store (sso "new@example.com") true))))
        (is (not (accounts/any? store)))))))


(deftest which-refusal-of-a-claim-comes-first
  (with-people
    (fn [store]
      (let [link  (:invite/token (link! store))
            bound (:invite/token (mail! store "bound@example.com"))
            ask   (fn [token email display-name password]
                    (refused #(membership/accept! store token {:email email :display-name display-name :password password})))
            single (fn [token email display-name]
                     (refused #(membership/accept! store token (assoc (sso email) :display-name display-name))))]
        (testing "an unknown invite before a bad password"
          (is (= :invite-unavailable (ask "nothing" "bad" " " "x"))))
        (testing "a bad password before the address"
          (is (= :invalid-password (ask link "bad" " " "x"))))
        (testing "but another address than the invited one before a bad password"
          (is (= :invalid-email (ask bound "bad" " " "x")))
          (is (= :invite-email-mismatch (ask bound "other@example.com" " " "x"))))
        (testing "the address before the name"
          (is (= :invalid-email (ask link "bad" " " "long enough")))
          (is (= :invalid-email (ask bound "bad" " " "long enough")))
          (is (= :invite-email-mismatch (ask bound "other@example.com" " " "long enough")))
          (is (= :invite-email-mismatch (single bound "other@example.com" " "))))
        (testing "and a refused claim leaves the invite"
          (is (nil? (ask bound "bound@example.com" "Bound" "long enough"))))))))


(deftest an-invite-does-not-depend-on-who-made-it
  (doseq [change [#(membership/remove! % "root" "maker")
                  #(accounts/change! % "root" "maker" {:role :member})]]
    (with-people
      (fn [store]
        (helpers/insert-account! store {:uid "maker" :email "maker@example.com" :display-name "Maker" :role :admin})
        (let [{:invite/keys [token]} (link! store "maker" :admin)
              mailed (atom nil)]
          (membership/invite! store "maker" {:kind :email :email "m@example.com" :role :member :graph "first"}
                              (fn [_ raw-token] (reset! mailed raw-token) {:sent? true :attempts 1}))
          (change store)
          (testing "it still works"
            (is (= :admin (:user/role (membership/accept! store token (claim "new@example.com")))))
            (is (= :member (:user/role (membership/accept! store @mailed (claim "m@example.com")))))))))))


(deftest removing-an-account
  (with-people
    (fn [store]
      (helpers/insert-account! store {:uid "eve" :email "eve@example.com" :display-name "Eve" :role :admin})
      (let [tokens (vec (repeatedly 5 #(:token/value (api-tokens/make! store "ann" {:access :read}))))
            roots  (:token/value (api-tokens/make! store "root" {:access :read}))
            works  #(map (fn [t] (some? (api-tokens/account-of store t))) tokens)]
        (testing "is whole"
          (with-redefs [api-tokens/revoke-all! broken]
            (is (thrown? Exception (membership/remove! store "root" "ann"))))
          (is (some? (accounts/active store "ann")))
          (is (every? true? (works))))
        (testing "is only for an admin, never for yourself"
          (is (= :admin-required (refused #(membership/remove! store "ann" "root"))))
          (is (= :not-active (refused #(membership/remove! store "nobody" "ann"))))
          (is (= :self-target (refused #(membership/remove! store "root" "root"))))
          (is (= :not-found (refused #(membership/remove! store "root" "nobody")))))
        (testing "takes away the account and all its tokens, and no other"
          (is (= :revoked (:user/status (membership/remove! store "root" "ann"))))
          (is (nil? (accounts/active store "ann")))
          (is (= [{:n 5}] (rows store "SELECT count(*) AS n FROM api_tokens WHERE user_uid = 'ann' AND revoked_at IS NOT NULL")))
          (is (some? (api-tokens/account-of store roots))))
        (testing "refuses one that was taken away already"
          (is (= :target-not-active (refused #(membership/remove! store "root" "ann")))))
        (testing "never the last admin, as no admin can remove themselves"
          (membership/remove! store "root" "eve")
          (is (= :self-target (refused #(membership/remove! store "root" "root"))))
          (is (= :not-active (refused #(membership/remove! store "eve" "root"))))
          (is (some? (accounts/active store "root"))))))))


(deftest deleting-a-graph
  (with-people
    (fn [store]
      (let [uid    (:graph/uid (graph-access/make! store "root" "athens" {:name "Work" :color :green}))
            invite (fn [graph] (:invite/token (membership/invite! store "root" {:kind :link :role :member :graph graph})))
            used   (invite uid)
            unused (invite uid)
            other  (invite "first")]
        (membership/accept! store used (claim "used@example.com"))
        (testing "is whole"
          (with-redefs [athens.features.membership.core/now broken]
            (is (thrown? Exception (membership/delete-graph! store "root" uid))))
          (is (some? (graph-access/ledger store uid "root"))))
        (testing "is refused as `graph-access/delete!` does, and then changes no invite"
          (is (= :not-found (refused #(membership/delete-graph! store "ann" uid))))
          (is (= :first-graph (refused #(membership/delete-graph! store "root" "first"))))
          (is (= 0 (count (filter :invite/revoked-at (membership/invites store "root"))))))
        (testing "revokes the invites to it that nobody used, and no others"
          (is (nil? (membership/delete-graph! store "root" uid)))
          (is (nil? (graph-access/ledger store uid "root")))
          (is (= :invite-unavailable (refused #(membership/accept! store unused (claim "late@example.com")))))
          (is (some? (membership/accept! store other (claim "other@example.com")))))
        (testing "leaves the used ones as they were"
          (is (= [1 1] ((juxt #(count (filter :invite/revoked-at %)) #(count (remove (some-fn :invite/revoked-at (fn [i] (= "first" (:invite/graph-uid i)))) %)))
                        (membership/invites store "root")))))))))
