(ns athens.features.provisioning.core-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.api-tokens.core              :as api-tokens]
    [athens.features.graph-access.core            :as graph-access]
    [athens.features.provider-groups.core         :as provider-groups]
    [athens.features.provisioning.core            :as provisioning]
    [athens.features.sign-in.core                 :as sign-in]
    [athens.lib.photo.core                        :as photo]
    [athens.self-hosted.scim-test-helpers         :refer [ask having patch] :as scim]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]]
    [next.jdbc                                    :as jdbc])
  (:import
    (java.awt
      Color)
    (java.awt.image
      BufferedImage)
    (java.io
      ByteArrayInputStream
      ByteArrayOutputStream)
    (javax.imageio
      ImageIO)))


(def ^:private issuer "https://idp.example.com")


(defn- with-directory
  "Calls `f` with the store, a function that asks what a directory asks, and an atom with what
  was told, the first first. The store has the administrator `root`. `ann` was there before
  the directory, with a password. `settings` replace those of the handler."
  [settings f]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "root" :email "root@example.com" :display-name "Root" :role :admin})
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (provider-groups/configure! store {:source :directory :admin-group "Admins"})
      (let [told    (atom [])
            handler (provisioning/handler store "the-token"
                                          (merge {:first-graph? true
                                                  :welcome!     (fn [_ uid] (swap! told conj [:welcome uid]))
                                                  :signed-out!  (fn [uid] (swap! told conj [:signed-out uid]))
                                                  :moved!       (fn [graph before now]
                                                                  (swap! told conj [:moved graph (set (map :user/uid before)) (set (map :user/uid now))]))
                                                  :rename!      (fn [account new-name save!]
                                                                  (swap! told conj [:rename (:user/display-name account) new-name])
                                                                  (save!))}
                                                 settings))]
        (f store (partial ask handler) told)))))


(defn- cy
  "What a directory sends about Cy."
  [changes]
  (merge {:schemas [scim/user] :userName "cy@example.com" :externalId "x-cy" :displayName "Cy Young" :active true
          :emails [{:value "cy.young@example.com" :type "work" :primary true}]}
         changes))


(defn- add!
  "Adds someone or a group, and returns the id."
  [scim path body]
  (let [{:keys [status body]} (scim :post path body)]
    (is (= 201 status) (pr-str body))
    (get body "id")))


(defn- account
  "An account, also one that was taken away."
  [store uid]
  (first (filter #(= uid (:user/uid %)) (accounts/all store "root"))))


(defn- graphs
  [store uid]
  (mapv :graph/uid (graph-access/mine store uid)))


(defn- refusal
  [answer]
  [(:status answer) (get-in answer [:body "scimType"])])


(deftest a-new-person
  (with-directory {}
    (fn [store scim told]
      (let [uid (add! scim "/Users" (cy {}))]
        (testing "has an account from then on, as a member of the first graph"
          (is (= ["Cy Young" "cy.young@example.com" :member :active :oidc]
                 ((juxt :user/display-name :user/email :user/role :user/status :user/auth-method) (accounts/active store uid))))
          (is (= ["first"] (graphs store uid)))
          (is (= [[:welcome uid]] @told)))
        (testing "cannot sign in with a password"
          (is (nil? (accounts/of-password store "cy.young@example.com" "")))))
      (testing "need not have more than a user name that is an address"
        (let [uid (add! scim "/Users" {:schemas [scim/user] :userName "di@example.com"})]
          (is (= ["di" "di@example.com"] ((juxt :user/display-name :user/email) (accounts/active store uid))))))
      (testing "is called what the directory calls them, the most complete first"
        (doseq [[n called name-of] [[1 "Al B" {:displayName "Al B" :name {:formatted "Dr. Al B" :givenName "Al" :familyName "Bee"}}]
                                    [2 "Dr. Al B" {:name {:formatted "Dr. Al B" :givenName "Al" :familyName "Bee"}}]
                                    [3 "Al Bee" {:name {:givenName "Al" :familyName "Bee"}}]
                                    [4 "Al" {:name {:givenName "Al"}}]]]
          (let [uid (add! scim "/Users" (merge {:schemas [scim/user] :userName (str "al" n "@example.com")} name-of))]
            (is (= called (:user/display-name (accounts/active store uid)))))))
      (testing "can be one who is not active"
        (reset! told [])
        (let [uid (add! scim "/Users" (cy {:userName "eve@example.com" :externalId "x-eve" :emails [] :active false}))]
          (is (= :revoked (:user/status (account store uid))))
          (is (= [] @told))))
      (testing "is refused without an address, and leaves nothing"
        (let [before (accounts/all store "root")]
          (let [answer (scim :post "/Users" (cy {:userName "fred" :externalId "x-fred" :emails []}))]
            (is (= [400 "invalidValue"] (refusal answer)))
            (is (= "Athens needs the email address of this person." (get-in answer [:body "detail"]))))
          (is (= before (accounts/all store "root")))))
      (testing "is refused with the address, user name or id of another, and leaves nothing"
        (let [before (accounts/all store "root")]
          (doseq [same [{:userName "new@example.com" :externalId "x-new"}
                        {:externalId "x-new" :emails [{:value "new@example.com"}]}
                        {:userName "CY@example.com" :externalId "x-new" :emails [{:value "new@example.com"}]}
                        {:userName "new@example.com" :emails [{:value "new@example.com"}]}]]
            (is (= [409 "uniqueness"] (refusal (scim :post "/Users" (cy same)))) (pr-str same)))
          (is (= before (accounts/all store "root"))))))))


(deftest a-new-person-without-the-first-graph
  (with-directory {:first-graph? false}
    (fn [store scim _]
      (is (= [] (graphs store (add! scim "/Users" (cy {}))))))))


(deftest the-first-account
  (testing "is not made by a directory, as it would be no administrator"
    (helpers/with-store
      (fn [store]
        (let [handler (provisioning/handler store "the-token" {:first-graph? true})]
          (is (= [400 "invalidValue"] (refusal (ask handler :post "/Users" (cy {})))))
          (is (not (accounts/any? store))))))))


(deftest people-who-were-here-before
  (with-directory {}
    (fn [store scim told]
      (testing "are found by their address, as if it were their user name"
        (let [[found :as all] (get-in (scim :get (str "/Users" (having "userName eq \"ann@example.com\""))) [:body "Resources"])]
          (is (= 1 (count all)))
          (is (= ["ann" "ann@example.com" "Ann" true] (map found ["id" "userName" "displayName" "active"])))))
      (testing "keep their account when the directory adds them"
        (is (= "ann" (add! scim "/Users" {:schemas [scim/user] :userName "a.smith" :externalId "x-ann" :displayName "Ann Smith" :emails [{:value "Ann@example.com"}]})))
        (is (= ["Ann Smith" "Ann@example.com" :password]
               ((juxt :user/display-name :user/email :user/auth-method) (accounts/active store "ann"))))
        (is (= "ann" (:user/uid (accounts/of-password store "ann@example.com" "test-only-password"))))
        (is (= [[:rename "Ann" "Ann Smith"]] @told)))
      (testing "are then found by what the directory calls them"
        (is (= ["a.smith" "x-ann"] (map (:body (scim :get "/Users/ann")) ["userName" "externalId"]))))
      (testing "can be changed without being added first"
        (is (= 200 (:status (scim :patch "/Users/root" (patch {:op "Replace" :path "displayName" :value "The Root"})))))
        (is (= "The Root" (:user/display-name (accounts/active store "root"))))))))


(deftest a-change
  (with-directory {}
    (fn [store scim told]
      (let [uid  (add! scim "/Users" (cy {}))
            path (str "/Users/" uid)]
        (reset! told [])
        (testing "of the address counts in Athens"
          (is (= 200 (:status (scim :patch path (patch {:op "Replace" :path "emails[type eq \"work\"].value" :value "young@example.com"})))))
          (is (= "young@example.com" (:user/email (accounts/active store uid))))
          (is (= [] @told)))
        (testing "of the name renames what is theirs in the graphs"
          (scim :patch path (patch {:op "Replace" :path "displayName" :value "Cyra Young"}))
          (is (= "Cyra Young" (:user/display-name (accounts/active store uid))))
          (is (= [[:rename "Cy Young" "Cyra Young"]] @told)))
        (testing "to the address of someone else is refused, and changes nothing"
          (is (= [409 "uniqueness"] (refusal (scim :put path (cy {:displayName "X" :emails [{:value "ANN@example.com"}]})))))
          (is (= ["Cyra Young" "young@example.com"] ((juxt :user/display-name :user/email) (accounts/active store uid))))
          (is (= "Cyra Young" (get-in (scim :get path) [:body "displayName"]))))
        (testing "of someone unknown is refused"
          (is (= 404 (:status (scim :put "/Users/nobody" (cy {}))))))))))


(deftest a-name-that-cannot-be-changed-now
  (let [answers? (atom false)]
    (with-directory {:rename! (fn [_ _ save!] (if @answers? (save!) (throw (ex-info "Fluree did not answer" {}))))}
      (fn [store scim _]
        (let [uid (add! scim "/Users" (cy {}))]
          (testing "does not hold up the rest"
            (is (= 200 (:status (scim :put (str "/Users/" uid) (cy {:displayName "Cyra" :emails [{:value "new@example.com"}]})))))
            (is (= ["Cy Young" "new@example.com"] ((juxt :user/display-name :user/email) (accounts/active store uid)))))
          (testing "is known for the next sign-in"
            (is (= "Cyra" (provisioning/name-of store uid))))
          (testing "is changed with the next change"
            (reset! answers? true)
            (scim :patch (str "/Users/" uid) (patch {:op "Replace" :path "userName" :value "cyra@example.com"}))
            (is (= "Cyra" (:user/display-name (accounts/active store uid))))))))))


(defn- session-of!
  "The answer to a request of a browser in which this account signed in."
  [store uid]
  (let [handler (sign-in/with-sessions (fn [{:keys [uri session]}]
                                         (if (= "/in" uri)
                                           {:session (sign-in/start {:user/uid uid})}
                                           {:body (:user/uid (sign-in/signed-in store session))}))
                                       store)
        cookie  (->> (get-in (handler {:uri "/in" :headers {}}) [:headers "Set-Cookie"]) first (re-find #"^[^;]+"))]
    #(:body (handler {:uri "/" :headers {"cookie" cookie}}))))


(deftest someone-who-is-not-active
  (with-directory {}
    (fn [store scim told]
      (let [uid       (add! scim "/Users" (cy {}))
            path      (str "/Users/" uid)
            token     (:token/value (api-tokens/make! store uid {:access :write}))
            who       (session-of! store uid)
            others    (session-of! store "ann")
            activate! #(is (= 200 (:status (scim :patch path (patch {:op "replace" :value {:active %}})))))]
        (is (= [uid uid "ann"] [(who) (:user/uid (api-tokens/account-of store token)) (others)]))
        (reset! told [])
        (activate! false)
        (testing "has no account, session or token, and no open connection"
          (is (= [nil nil nil] [(accounts/active store uid) (who) (api-tokens/account-of store token)]))
          (is (= [[:signed-out uid]] @told)))
        (testing "is still known to the directory"
          (is (= [uid false] (map (:body (scim :get path)) ["id" "active"]))))
        (testing "is told of once"
          (activate! false)
          (is (= [[:signed-out uid]] @told)))
        (testing "gets a new name only when they are back"
          (scim :patch path (patch {:op "Replace" :path "displayName" :value "Cyra"}))
          (is (= "Cy Young" (:user/display-name (account store uid))))
          (is (= [[:signed-out uid]] @told)))
        (activate! true)
        (testing "has everything back but the sessions and tokens"
          (is (= ["Cyra" ["first"]] [(:user/display-name (accounts/active store uid)) (graphs store uid)]))
          (is (= [nil nil] [(who) (api-tokens/account-of store token)]))
          (is (= [[:signed-out uid] [:rename "Cy Young" "Cyra"] [:welcome uid]] @told)))
        (testing "leaves the sessions of others alone"
          (is (= "ann" (others))))))))


(deftest someone-who-was-taken-away-in-athens
  (with-directory {}
    (fn [store scim _]
      (let [who (session-of! store "ann")]
        (jdbc/with-transaction [tx (:datasource store)]
                               (accounts/remove! tx "root" "ann"))
        (is (= false (get-in (scim :get "/Users/ann") [:body "active"])))
        (testing "is back when the directory says so, without the old sessions"
          (scim :patch "/Users/ann" (patch {:op "Replace" :path "active" :value "True"}))
          (is (= [:active nil] [(:user/status (accounts/active store "ann")) (who)])))))))


(deftest someone-who-is-deleted
  (with-directory {}
    (fn [store scim told]
      (let [uid      (add! scim "/Users" (cy {}))
            path     (str "/Users/" uid)
            identity {:issuer issuer :subject "cy" :external-id "x-cy"}
            token    (:token/value (api-tokens/make! store uid {:access :read}))
            group    (add! scim "/Groups" {:schemas [scim/group] :displayName "Staff" :members [{:value uid} {:value "ann"}]})]
        (provisioning/of-identity! store identity)
        (reset! told [])
        (is (= 204 (:status (scim :delete path))))
        (testing "has no account or token, and no open connection"
          (is (= [nil nil] [(accounts/active store uid) (api-tokens/account-of store token)]))
          (is (= [[:signed-out uid]] @told))
          (is (= [0] (map :n (jdbc/execute! (:datasource store) ["SELECT count(*) AS n FROM api_tokens WHERE revoked_at IS NULL"])))))
        (testing "stays in the list of the administrator"
          (is (= [:revoked "cy.young@example.com" "Cy Young"] ((juxt :user/status :user/email :user/display-name) (account store uid)))))
        (testing "is not there any more for the directory, nor in its groups"
          (is (= 404 (:status (scim :get path))))
          (is (= 404 (:status (scim :delete path))))
          (is (= 404 (:status (scim :put path (cy {})))))
          (is (= 0 (get-in (scim :get (str "/Users" (having "externalId eq \"x-cy\""))) [:body "totalResults"])))
          (is (= ["ann"] (map #(get % "value") (get-in (scim :get (str "/Groups/" group)) [:body "members"])))))
        (testing "leaves address, id and identity to someone new, who gets nothing of the old account"
          (let [new-uid (add! scim "/Users" (cy {}))]
            (is (not= uid new-uid))
            (is (= new-uid (:user/uid (provisioning/of-identity! store identity))))
            (is (= new-uid (:user/uid (accounts/of-identity store issuer "cy"))))
            (testing "also when that is deleted too"
              (scim :delete (str "/Users/" new-uid))
              (is (some? (add! scim "/Users" (cy {})))))))))))


(deftest the-last-administrator
  (with-directory {}
    (fn [store scim told]
      (testing "stays, whatever the directory says"
        (is (= [400 "invalidValue"] (refusal (scim :delete "/Users/root"))))
        (is (= [400 "invalidValue"] (refusal (scim :patch "/Users/root" (patch {:op "replace" :value {:active false}})))))
        (is (= [:active "Root"] ((juxt :user/status :user/display-name) (accounts/active store "root"))))
        (is (= [] @told)))
      (testing "can go once there is another"
        (accounts/change! store "root" "ann" {:role :admin})
        (is (= 204 (:status (scim :delete "/Users/root"))))))))


(deftest the-first-sign-in
  (with-directory {}
    (fn [store scim _]
      (let [cy-uid (add! scim "/Users" (cy {}))
            di-uid (add! scim "/Users" (cy {:userName "di@example.com" :externalId "x-di" :emails []}))
            sign-in! (fn [identity] (:user/uid (provisioning/of-identity! store (merge {:issuer issuer} identity))))]
        (testing "is nobody's without the id or a verified address"
          (doseq [identity [{:subject "s" :external-id "x-nobody"}
                            {:subject "s" :external-id nil}
                            {:subject "s" :email "cy.young@example.com" :email-verified? false}
                            {:subject "s" :email "x-cy" :email-verified? false}
                            {:subject "s" :email nil :email-verified? true}
                            {:subject "s" :email "nobody@example.com" :email-verified? true}]]
            (is (nil? (sign-in! identity)) (pr-str identity))))
        (testing "is to the account with that id"
          (is (= cy-uid (sign-in! {:subject "s-cy" :external-id "x-cy" :email "di@example.com" :email-verified? true})))
          (is (= cy-uid (:user/uid (accounts/of-identity store issuer "s-cy")))))
        (testing "is to the account with that verified address"
          (is (= di-uid (sign-in! {:subject "s-di" :external-id "s-di" :email "DI@example.com" :email-verified? true}))))
        (testing "does not take an account from who signs in to it already"
          (is (= :conflict (try (sign-in! {:subject "s-other" :external-id "x-cy"})
                                (catch clojure.lang.ExceptionInfo ex (:refused (ex-data ex))))))
          (is (= cy-uid (:user/uid (accounts/of-identity store issuer "s-cy")))))
        (testing "is refused to someone who was here before, until the directory names them"
          (is (nil? (sign-in! {:subject "s-ann" :email "ann@example.com" :email-verified? true})))
          (scim :put "/Users/ann" {:schemas [scim/user] :userName "ann@example.com" :active true})
          (is (= "ann" (sign-in! {:subject "s-ann" :email "ann@example.com" :email-verified? true})))
          (is (nil? (accounts/of-password store "ann@example.com" "test-only-password"))))
        (testing "is refused to someone who is not active"
          (let [uid (add! scim "/Users" (cy {:userName "eve@example.com" :externalId "x-eve" :emails [] :active false}))]
            (is (nil? (sign-in! {:subject "s-eve" :external-id "x-eve"})))
            (scim :patch (str "/Users/" uid) (patch {:op "replace" :value {:active true}}))
            (is (= uid (sign-in! {:subject "s-eve" :external-id "x-eve"})))))))))


(deftest the-name-that-the-directory-has
  (with-directory {}
    (fn [store scim _]
      (is (= "Cy Young" (provisioning/name-of store (add! scim "/Users" (cy {})))))
      (is (= "di" (provisioning/name-of store (add! scim "/Users" {:schemas [scim/user] :userName "di@example.com"}))))
      (testing "is nil for whom it never named"
        (is (nil? (provisioning/name-of store "ann")))
        (is (nil? (provisioning/name-of store "nobody")))))))


(defn- members
  [& uids]
  (mapv #(hash-map :value %) uids))


(deftest groups-of-the-directory
  (with-directory {}
    (fn [store scim told]
      (let [cy-uid (add! scim "/Users" (cy {:active true}))
            graph  (:graph/uid (graph-access/make! store "root" "athens" {:name "Plans" :color :blue}))
            _      (graph-access/add-group! store "root" graph "Staff")
            _      (reset! told [])
            staff  (add! scim "/Groups" {:schemas [scim/group] :displayName "Staff" :externalId "x-staff" :members (members cy-uid)})
            path   (str "/Groups/" staff)
            in?    #(graph-access/in? store graph %)
            change (fn [& operations]
                     (reset! told [])
                     (is (= 200 (:status (scim :patch path (apply patch operations))))))]
        (testing "let their people into the graphs that they open, at once"
          (is (= [["Staff"] true] [(provider-groups/of store cy-uid) (in? cy-uid)]))
          (is (= [[:moved graph #{"root"} #{"root" cy-uid}]] @told)))
        (testing "can be chosen from, also those with nobody in them, by an administrator only"
          (add! scim "/Groups" {:schemas [scim/group] :displayName "Empty"})
          (is (= ["Empty" "Staff"] (provider-groups/of-directory store) (graph-access/groups-to-choose store "root")))
          (is (= :admin-required (:refused (try (graph-access/groups-to-choose store "ann") (catch clojure.lang.ExceptionInfo ex (ex-data ex)))))))
        (testing "get and lose people"
          (change {:op "Add" :path "members" :value (members "ann")} {:op "Remove" :path "members" :value (members cy-uid)})
          (is (= [true false] (map in? ["ann" cy-uid])))
          (is (= [[:moved graph #{"root" cy-uid} #{"root" "ann"}]] @told)))
        (testing "open the same graphs under another name"
          (change {:op "Replace" :path "displayName" :value "Crew"})
          (is (= [["Crew"] true] [(provider-groups/of store "ann") (in? "ann")]))
          (is (= ["Crew"] (map :group/name (:graph/groups (first (filter #(= graph (:graph/uid %)) (graph-access/mine store "root")))))))
          (is (= [[:moved graph #{"root" "ann"} #{"root" "ann"}]] @told)))
        (testing "count for as long as the directory does not say otherwise"
          (helpers/pass-days! store 100)
          (is (in? "ann")))
        (testing "are refused with someone unknown, and stay as they were"
          (is (= [400 "invalidValue"] (refusal (scim :patch path (patch {:op "Replace" :path "displayName" :value "X"}
                                                                        {:op "Add" :path "members" :value (members "nobody")})))))
          (is (= ["Crew" ["ann"]] ((juxt #(get % "displayName") #(map (fn [m] (get m "value")) (get % "members"))) (:body (scim :get path))))))
        (testing "are refused with the name of another"
          (add! scim "/Groups" {:schemas [scim/group] :displayName "Board"})
          (is (= [409 "uniqueness"] (refusal (scim :post "/Groups" {:schemas [scim/group] :displayName "Board"}))))
          (is (= [409 "uniqueness"] (refusal (scim :patch path (patch {:op "Replace" :path "displayName" :value "Board"})))))
          (is (= ["Crew"] (provider-groups/of store "ann"))))
        (testing "open nothing once they are deleted, until there is one with that name again"
          (reset! told [])
          (is (= 204 (:status (scim :delete path))))
          (is (= [false []] [(in? "ann") (provider-groups/of store "ann")]))
          (is (= [[:moved graph #{"root" "ann"} #{"root"}]] @told))
          (is (= 404 (:status (scim :delete path))))
          (add! scim "/Groups" {:schemas [scim/group] :displayName "Crew" :members (members "ann")})
          (is (in? "ann")))
        (testing "make administrators, as those of a sign-in do"
          (add! scim "/Groups" {:schemas [scim/group] :displayName "Admins" :members (members cy-uid)})
          (is (= [:admin :member] (map #(:user/role (accounts/active store %)) [cy-uid "ann"]))))))))


(deftest a-group-that-takes-the-name-of-an-old-one
  (testing "opens the graphs of both, each once"
    (with-directory {}
      (fn [store scim _]
        (let [[both old] (repeatedly 2 #(:graph/uid (graph-access/make! store "root" "athens" {:name "G" :color :blue})))]
          (doseq [[graph group] [[both "Staff"] [both "Crew"] [old "Crew"]]]
            (graph-access/add-group! store "root" graph group))
          (let [staff (add! scim "/Groups" {:schemas [scim/group] :displayName "Staff" :members (members "ann")})]
            (is (= [true false] (map #(graph-access/in? store % "ann") [both old])))
            (scim :patch (str "/Groups/" staff) (patch {:op "Replace" :path "displayName" :value "Crew"}))
            (is (= [true true] (map #(graph-access/in? store % "ann") [both old])))))))))


;; A directory that Athens reads

(defn- with-reading
  "Calls `f` with the store, a function that follows a directory with these people and groups,
  an atom with what was told, and what asks as a directory with SCIM does. The store has the
  administrator `root`, and `ann`."
  [f]
  (with-directory {}
    (fn [store scim told]
      (let [tell {:first-graph? true
                  :welcome!     (fn [_ uid] (swap! told conj [:welcome uid]))
                  :signed-out!  (fn [uid] (swap! told conj [:signed-out uid]))
                  :new-photos!  (fn [_ uids] (swap! told conj [:new-photos uids]))
                  :moved!       (fn [graph before now] (swap! told conj [:moved graph (set (map :user/uid before)) (set (map :user/uid now))]))
                  :rename!      (fn [account new-name save!]
                                  (swap! told conj [:rename (:user/display-name account) new-name])
                                  (save!))}]
        (f store
           (fn [people & groups]
             (reset! told [])
             (provisioning/follow! store tell {:people people :groups (vec groups)}))
           told
           scim)))))


(defn- entry
  [uid & [changes]]
  (merge {:id (str "x-" uid) :user-name uid :email (str uid "@example.com") :display-name (str "The " uid)} changes))


(defn- uid-of
  "The uid of the account with this address, also of one that was taken away."
  [store email]
  (:user/uid (first (filter #(= email (:user/email %)) (accounts/all store "root")))))


(deftest people-that-athens-reads
  (with-reading
    (fn [store follow! told _]
      (testing "have an account from then on"
        (is (= [] (follow! [(entry "cy")])))
        (let [cy-uid (uid-of store "cy@example.com")]
          (is (= ["The cy" :member :active] ((juxt :user/display-name :user/role :user/status) (accounts/active store cy-uid))))
          (is (= [[:welcome cy-uid]] @told))))
      (testing "leave the accounts alone that the directory never had"
        (is (= [["Root" :admin] ["Ann" :member]] (map #((juxt :user/display-name :user/role) (accounts/active store %)) ["root" "ann"]))))
      (testing "keep the account that they had before, by its address"
        (is (= [] (follow! [(entry "cy") (entry "ann" {:id "x-other" :email "ANN@example.com"})])))
        (is (= "The ann" (:user/display-name (accounts/active store "ann"))))
        (is (= [[:rename "Ann" "The ann"]] @told)))
      (testing "change nothing when nothing changed"
        (let [before (accounts/all store "root")]
          (is (= [] (follow! [(entry "cy") (entry "ann" {:id "x-other" :email "ANN@example.com"})])))
          (is (= [[] before] [@told (accounts/all store "root")]))))
      (testing "are the same person with another name, user name and address"
        (let [cy-uid (uid-of store "cy@example.com")]
          (is (= [] (follow! [(entry "cy" {:user-name "cyra" :email "cyra@example.com" :display-name "Cyra"})
                              (entry "ann" {:id "x-other"})])))
          (is (= ["Cyra" "cyra@example.com"] ((juxt :user/display-name :user/email) (accounts/active store cy-uid))))))
      (testing "sign in to their account the first time by their address"
        (let [cy-uid (uid-of store "cyra@example.com")]
          (is (= cy-uid (:user/uid (provisioning/of-identity! store {:issuer issuer :subject "s" :external-id "s" :email "cyra@example.com" :email-verified? true})))))))))


(deftest people-who-are-not-in-the-directory-any-more
  (with-reading
    (fn [store follow! told _]
      (follow! [(entry "cy") (entry "di")])
      (let [cy-uid (uid-of store "cy@example.com")
            who    (session-of! store cy-uid)
            token  (:token/value (api-tokens/make! store cy-uid {:access :write}))]
        (testing "lose their account, sessions and tokens at once"
          (is (= [] (follow! [(entry "di")])))
          (is (= [nil nil nil] [(accounts/active store cy-uid) (who) (api-tokens/account-of store token)]))
          (is (= [[:signed-out cy-uid]] @told))
          (is (= [[] []] [(follow! [(entry "di")]) @told])))
        (testing "leave their user name to someone new"
          (is (= [] (follow! [(entry "di") (entry "cy" {:id "x-cy-2" :email "cy2@example.com"})])))
          (is (not= cy-uid (uid-of store "cy2@example.com"))))
        (testing "have the account back when they return"
          (is (= [] (follow! [(entry "di") (entry "cy")])))
          (is (= cy-uid (:user/uid (accounts/active store cy-uid))))
          (is (some #{[:welcome cy-uid]} @told)))
        (testing "have it back with a new id in the directory too, and stay signed in when they were never away"
          (let [who (session-of! store cy-uid)]
            (is (= [] (follow! [(entry "di") (entry "cy" {:id "x-cy-3"})])))
            (is (= cy-uid (who)))
            (is (= [] @told))
            (is (= [] (follow! [(entry "di")])))
            (is (= [] (follow! [(entry "di") (entry "cy" {:id "x-cy-4"})])))
            (is (some? (accounts/active store cy-uid)))))))))


(deftest the-same-directory-again
  (with-reading
    (fn [store follow! _ scim]
      (follow! [(entry "cy") (entry "di")])
      (follow! [(entry "cy")])
      (let [uids   (map #(uid-of store %) ["cy@example.com" "di@example.com"])
            saved  (fn [] (mapv #(get-in (scim :get (str "/Users/" %)) [:body "meta" "lastModified"]) uids))
            before (saved)]
        (Thread/sleep 5)
        (testing "writes nothing, neither of who is there nor of who is not"
          (follow! [(entry "cy")])
          (is (= before (saved))))))))


(deftest someone-whom-another-directory-took-away
  (with-reading
    (fn [store follow! _ scim]
      (follow! [(entry "cy") (entry "di")])
      (let [cy-uid (uid-of store "cy@example.com")]
        (scim :patch (str "/Users/" cy-uid) (patch {:op "replace" :value {:active false}}))
        (is (nil? (accounts/active store cy-uid)))
        (testing "is back when they are in this one"
          (is (= [] (follow! [(entry "cy") (entry "di")])))
          (is (some? (accounts/active store cy-uid))))))))


(deftest an-address-that-someone-else-had
  (with-reading
    (fn [store follow! _ _]
      (follow! [(entry "cy") (entry "di")])
      (let [[cy-uid di-uid] (map #(uid-of store %) ["cy@example.com" "di@example.com"])
            names #(map (comp :user/display-name (partial accounts/active store)) [cy-uid di-uid])]
        (testing "gives nobody the account of someone who is still there"
          (is (= [{:external-id "x-eve" :why "Another person has this email address."}]
                 (follow! [(entry "cy") (entry "di") (entry "eve" {:email "di@example.com"})])))
          (is (= ["The cy" "The di"] (names))))
        (testing "does not keep the account of who is gone, when someone who was there takes it"
          (is (= ["x-cy"] (map :external-id (follow! [(entry "cy" {:email "di@example.com"})]))))
          (is (= ["The cy" nil] (names))))))))


(deftest someone-whom-an-administrator-took-away
  (with-reading
    (fn [store follow! _ _]
      (follow! [(entry "cy")])
      (let [cy-uid (uid-of store "cy@example.com")
            here?  #(some? (accounts/active store cy-uid))]
        (jdbc/with-transaction [tx (:datasource store)]
                               (accounts/remove! tx "root" cy-uid))
        (testing "stays away while the directory has them, also when it changes something"
          (is (= [] (follow! [(entry "cy")])))
          (is (= [] (follow! [(entry "cy" {:display-name "Cyra" :email "cyra@example.com"})])))
          (is (not (here?)))
          (is (= cy-uid (uid-of store "cyra@example.com"))))
        (testing "is back when they left the directory and came back"
          (follow! [(entry "di")])
          (is (not (here?)))
          (follow! [(entry "di") (entry "cy")])
          (is (here?)))))))


(deftest what-is-wrong-with-a-directory
  (with-reading
    (fn [store follow! told _]
      (follow! [(entry "root") (entry "cy")] {:id "g" :name "Staff" :member-ids ["x-cy"]})
      (let [cy-uid (uid-of store "cy@example.com")]
        (testing "is that nobody is in it, and nothing changes"
          (is (= [{:external-id nil :why "There is nobody in the directory, so nothing was changed."}] (follow! [])))
          (is (= [true ["Staff"] []] [(some? (accounts/active store cy-uid)) (provider-groups/of store cy-uid) @told])))
        (testing "is told of each, and stops nothing else"
          (is (= #{{:external-id "x-cy" :why "Athens needs the email address of this person."}
                   {:external-id "x-eve" :why "Athens needs the email address of this person."}
                   {:external-id "x-root" :why "This is the last active administrator of Athens. Make someone else one first."}
                   {:external-id "x-di2" :why "Another person has this email address."}}
                 (set (follow! [(entry "cy" {:email nil}) (entry "eve" {:user-name "eve" :email nil})
                                (entry "di") (entry "di2" {:email "di@example.com"}) (entry "fay")]))))
          (is (= [true true true] (map #(some? (accounts/active store (uid-of store %))) ["cy@example.com" "di@example.com" "fay@example.com"])))
          (is (some? (accounts/active store "root")))))))
  (testing "is that there is no first account yet"
    (helpers/with-store
      (fn [store]
        (is (= [{:external-id nil :why "Athens has no account yet. Make the first one with the setup token."}]
               (provisioning/follow! store {} {:people [(entry "cy")] :groups []})))
        (is (not (accounts/any? store)))))))


(deftest groups-that-athens-reads
  (with-reading
    (fn [store follow! told _]
      (let [people [(entry "cy") (entry "di")]
            _      (follow! people)
            [cy-uid di-uid] (map #(uid-of store %) ["cy@example.com" "di@example.com"])
            graph  (:graph/uid (graph-access/make! store "root" "athens" {:name "Plans" :color :blue}))
            _      (graph-access/add-group! store "root" graph "Staff")
            in?    #(mapv (partial graph-access/in? store graph) [cy-uid di-uid])]
        (testing "let their people into the graphs that they open, and leave out strangers"
          (is (= [] (follow! people {:id "g" :name "Staff" :member-ids ["x-cy" "x-nobody"]})))
          (is (= [true false] (in?)))
          (is (= [[:moved graph #{"root"} #{"root" cy-uid}]] @told)))
        (testing "change nothing when nothing changed"
          (follow! people {:id "g" :name "Staff" :member-ids ["x-cy"]})
          (is (= [] @told)))
        (testing "get and lose people"
          (follow! people {:id "g" :name "Staff" :member-ids ["x-di"]})
          (is (= [false true] (in?))))
        (testing "open the same graphs under another name"
          (follow! people {:id "g" :name "Crew" :member-ids ["x-di"]})
          (is (= [[false true] ["Crew"]] [(in?) (provider-groups/of store di-uid)])))
        (testing "are the same with a new id and the old name"
          (follow! people {:id "g2" :name "Crew" :member-ids ["x-di"]})
          (is (= [[false true] [[:moved graph #{"root" di-uid} #{"root" di-uid}]]] [(in?) @told])))
        (testing "can have the name of one that is gone"
          (follow! people {:id "g2" :name "Crew" :member-ids ["x-di"]} {:id "h" :name "Board" :member-ids ["x-cy"]})
          (is (= [] (follow! people {:id "h" :name "Crew" :member-ids ["x-cy"]})))
          (is (= [true false] (in?))))
        (testing "are refused with the name of another, which stops no other"
          (is (= [{:external-id "i" :why "Another one here has this name, address or id already."}]
                 (follow! people {:id "h" :name "Crew" :member-ids ["x-cy"]} {:id "i" :name "Crew" :member-ids ["x-di"]} {:id "j" :name "New" :member-ids ["x-di"]})))
          (is (= [[true false] ["New"]] [(in?) (provider-groups/of store di-uid)])))
        (testing "can be chosen from by an administrator, also a new one with nobody in it"
          (follow! people {:id "h" :name "Crew" :member-ids ["x-cy"]} {:id "k" :name "Empty" :member-ids []})
          (is (= ["Crew" "Empty"] (graph-access/groups-to-choose store "root"))))
        (testing "open nothing once they are gone"
          (is (= [] (follow! people)))
          (is (= [[false false] []] [(in?) (provider-groups/of store cy-uid)])))))))


(defn- picture
  "The bytes of a file with a picture of one color."
  [^Color color]
  (let [out   (ByteArrayOutputStream.)
        image (BufferedImage. 300 200 BufferedImage/TYPE_INT_RGB)]
    (doseq [x (range 300), y (range 200)]
      (.setRGB image x y (.getRGB color)))
    (ImageIO/write image "jpg" out)
    (.toByteArray out)))


(deftest photos-that-athens-reads
  (with-reading
    (fn [store follow! told _]
      (let [[red blue] (map picture [Color/RED Color/BLUE])
            broken     (.getBytes "no picture")
            ids        #(accounts/photo-ids store)
            unread     [{:external-id "x-cy" :why "Athens cannot read the photo of this person. It has to be a JPEG of at most 50 million pixels."}]
            _          (follow! [(entry "cy") (entry "di")])
            [cy-uid di-uid] (map #(uid-of store %) ["cy@example.com" "di@example.com"])]
        (testing "are of nobody when the directory has none"
          (is (= {} (ids))))
        (testing "are made small, and told of together"
          (is (= [] (follow! [(entry "cy" {:photo red}) (entry "di" {:photo blue})])))
          (is (= [[:new-photos [cy-uid di-uid]]] @told))
          (is (= #{cy-uid di-uid} (set (keys (ids)))))
          (is (apply not= (vals (ids))))
          (let [small (ImageIO/read (ByteArrayInputStream. (accounts/photo store cy-uid (get (ids) cy-uid))))]
            (is (= photo/size (.getWidth small) (.getHeight small)))))
        (testing "are left alone while they are the same"
          (let [before (ids)]
            (with-redefs [photo/small (fn [_] (is false "made small again"))]
              (follow! [(entry "cy" {:photo (aclone ^bytes red)}) (entry "di" {:photo blue})]))
            (is (= [[] before] [@told (ids)]))))
        (testing "change, and go away, for the one whose it is"
          (let [before (ids)]
            (follow! [(entry "cy" {:photo blue}) (entry "di" {:photo blue})])
            (is (= [[:new-photos [cy-uid]]] @told))
            (is (= (get before di-uid) (get (ids) di-uid) (get (ids) cy-uid)))
            (follow! [(entry "cy") (entry "di" {:photo blue})])
            (is (= [[[:new-photos [cy-uid]]] #{di-uid}] [@told (set (keys (ids)))]))))
        (testing "that cannot be read are told of each time, and stop nothing else"
          (follow! [(entry "cy" {:photo red}) (entry "di")])
          (is (= unread (follow! [(entry "cy" {:photo broken}) (entry "di" {:photo red})])))
          (is (= [[[:new-photos [cy-uid di-uid]]] #{di-uid}] [@told (set (keys (ids)))]))
          (is (= unread (follow! [(entry "cy" {:photo broken}) (entry "di" {:photo red})])))
          (is (= [] @told)))
        (testing "of someone who has no account are left out"
          (is (= [{:external-id "x-eve" :why "Athens needs the email address of this person."}]
                 (follow! [(entry "cy") (entry "di" {:photo red}) (entry "eve" {:email nil :user-name "eve" :photo red})])))
          (is (= #{di-uid} (set (keys (ids))))))))))
