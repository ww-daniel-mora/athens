(ns athens.self-hosted.web.api-v1-test
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common-events.graph.ops    :as graph-ops]
    [athens.common-events.graph.schema :as graph-schema]
    [athens.common.utils               :as common.utils]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.secure-store   :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.api-v1     :as api-v1]
    [athens.self-hosted.web.api-v1.schema :as v1-schema]
    [athens.self-hosted.web.assets     :as web.assets]
    [clojure.test                      :as t :refer [deftest is testing]]
    [malli.core                        :as m])
  (:import
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(def ^:dynamic *secure-store* nil)


(defn- with-secure-store
  [test-fn]
  (helpers/with-store
    (fn [store]
      (binding [*secure-store* store]
        (test-fn)))))


(t/use-fixtures :each with-secure-store)


(defn- test-asset-store
  []
  (web.assets/make-store
    {:backend :disk
     :disk    {:base-path (str (Files/createTempDirectory "athens-test-assets" (make-array FileAttribute 0)) "/")}}))


(defn- disabled-mailer
  "A stub for every test that doesn't exercise admin invite-creation -
   invitation-url must still work (link invites don't need SMTP at all,
   see api-v1.admin's namespace docstring), but sending an actual email
   is never expected to be reached in these tests."
  []
  (reify mailer/InvitationMailer
    (enabled? [_] false)

    (invitation-url [_ raw-token] (str "https://athens.example.com/#/invite/" raw-token))

    (send-invitation-email! [_ _ _] (throw (ex-info "unexpected send in a disabled-mailer test" {})))))


(defn- fake-mailer
  [send-fn]
  (reify mailer/InvitationMailer
    (enabled? [_] true)

    (invitation-url [_ raw-token] (str "https://athens.example.com/#/invite/" raw-token))

    (send-invitation-email! [_ invite raw-token] (send-fn invite raw-token))))


(defn- new-token!
  "Creates an active account with the given role and an active token for it,
   returns the raw token value."
  [_conn uid role]
  (helpers/insert-account! *secure-store*
                           {:uid uid :email (str uid "@example.com")
                            :display-name uid :role role})
  (:token/value (secure-store/create-api-token! *secure-store* uid {})))


(defn- request!
  "session, when given, is a map matching what a real Ring session looks
   like once wrap-session has populated it (at least :user/uid) - the same
   shape auth/active-session-user already reads via (:session request),
   letting these tests exercise session-cookie resolution without a real
   HTTP round-trip through login/Set-Cookie (that's a socket-level concern,
   covered separately in components/web_test.clj)."
  [handler method uri & [{:keys [token session body-params]}]]
  (handler (cond-> {:request-method method :uri uri :headers {}}
             token       (assoc-in [:headers "authorization"] (str "Bearer " token))
             session     (assoc :session session)
             body-params (assoc :body-params body-params))))


(deftest requires-a-valid-bearer-token
  (testing "no header, malformed header, and an unknown/revoked token are all
            rejected outright - same discipline as active-session-user"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
      (is (= 401 (:status (request! handler :get "/api/v1/pages"))))
      (is (= 401 (:status (request! handler :get "/api/v1/pages" {:token "not-a-real-token"}))))
      (is (= 401 (:status (request! handler :get "/api/v1/pages"
                                    {:token "athens_pat_garbage"})))))))


(deftest page-history
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                     (test-asset-store) *secure-store* (disabled-mailer))
        token   (new-token! conn "ann" :member)
        get!    (fn [uri & [query]]
                  (handler {:request-method :get :uri uri :query-params (or query {})
                            :headers {"authorization" (str "Bearer " token)}}))
        post!   #(request! handler :post "/api/v1/ops" {:token token :body-params %})
        seqs    #(map :version/seq (get-in % [:body :versions]))]
    (post! (atomic-graph-ops/make-page-new-op "Plan"))
    (post! (atomic-graph-ops/make-block-new-op "a" {:page/title "Plan" :relation :first}))
    (post! (graph-ops/build-block-save-op @conn "a" "one"))
    (post! (graph-ops/build-block-save-op @conn "a" "two"))
    (testing "the changes, newest first, in pieces"
      (is (= [4 3 2 1] (seqs (get! "/api/v1/pages/Plan/history"))))
      (is (= [3 2] (seqs (get! "/api/v1/pages/Plan/history" {"before" "4" "limit" "2"}))))
      (is (= #{"ann"} (into #{} (map :version/user) (get-in (get! "/api/v1/pages/Plan/history") [:body :versions]))))
      (is (= 400 (:status (get! "/api/v1/pages/Plan/history" {"limit" "0"})))))
    (testing "the page after a change"
      (is (= "one" (get-in (get! "/api/v1/pages/Plan/history/3") [:body :block/children 0 :block/string]))))
    (testing "what is not there"
      (is (= [404 404 400] (map (comp :status get!) ["/api/v1/pages/None/history" "/api/v1/pages/Plan/history/99" "/api/v1/pages/Plan/history/x"]))))
    (testing "not without an account"
      (is (= [401 401] (map #(:status (request! handler :get %)) ["/api/v1/pages/Plan/history" "/api/v1/pages/Plan/history/3"]))))))


(deftest routes-outside-api-v1-fall-through
  (testing "a reitit ring-handler with no matching route returns nil, so it
            composes with compojure/routes' `some`-based fallthrough - not a
            replacement for the rest of the stack"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
      (is (nil? (handler {:request-method :get :uri "/health-check" :headers {}}))))))


(deftest ops-write-path-round-trip
  (let [conn       (common-db/create-conn)
        handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                        (test-asset-store) *secure-store* (disabled-mailer))
        member-tok (new-token! conn "member-uid" :member)
        admin-tok  (new-token! conn "admin-uid" :admin)]

    (testing "a content op succeeds for a :member token"
      (let [result (request! handler :post "/api/v1/ops"
                             {:token member-tok
                              :body-params (atomic-graph-ops/make-page-new-op "Written via API")})]
        (is (= 200 (:status result)))
        (is (= :accepted (get-in result [:body :event/status])))
        (is (some? (common-db/e-by-av @conn :node/title "Written via API")))))

    (testing "a body that doesn't match any known op type is rejected at the
              coercion layer, never reaching submit-op!"
      (let [result (request! handler :post "/api/v1/ops"
                             {:token admin-tok
                              :body-params {:op/type :not/a-real-op :op/atomic? true :op/args {}}})]
        (is (= 400 (:status result)))))))


(deftest read-endpoints-reflect-written-content
  (let [conn      (common-db/create-conn)
        handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))
        admin-tok (new-token! conn "admin-uid" :admin)
        block-uid (common.utils/gen-block-uid)]

    (request! handler :post "/api/v1/ops"
              {:token admin-tok :body-params (atomic-graph-ops/make-page-new-op "Read Me")})
    (request! handler :post "/api/v1/ops"
              {:token admin-tok
               :body-params (graph-ops/build-block-new-op @conn block-uid
                                                          {:relation :last :page/title "Read Me"})})
    (request! handler :post "/api/v1/ops"
              {:token admin-tok :body-params (graph-ops/build-block-save-op @conn block-uid "hello world")})

    (testing "GET /api/v1/pages lists it"
      (let [result (request! handler :get "/api/v1/pages" {:token admin-tok})]
        (is (= 200 (:status result)))
        (is (some #(= "Read Me" (:node/title %)) (get-in result [:body :pages])))))

    (testing "GET /api/v1/pages/:title reads it, 404s when missing"
      (let [found (request! handler :get "/api/v1/pages/Read%20Me" {:token admin-tok})
            missing (request! handler :get "/api/v1/pages/Does%20Not%20Exist" {:token admin-tok})]
        (is (= 200 (:status found)))
        (is (= 404 (:status missing)))))

    (testing "GET /api/v1/blocks/:uid reads it, 404s when missing"
      (let [found (request! handler :get (str "/api/v1/blocks/" block-uid) {:token admin-tok})
            missing (request! handler :get "/api/v1/blocks/nonexistent-uid" {:token admin-tok})]
        (is (= 200 (:status found)))
        (is (= "hello world" (get-in found [:body :block/string])))
        (is (= 404 (:status missing)))))

    (testing "GET /api/v1/blocks/:uid/reactions is empty for a block with none"
      (let [result (request! handler :get (str "/api/v1/blocks/" block-uid "/reactions") {:token admin-tok})]
        (is (= 200 (:status result)))
        (is (= {} (get-in result [:body :reactions])))))

    (testing "GET /api/v1/comments and /api/v1/types/{name}/blocks are empty with no comments/typed blocks yet"
      (is (= [] (get-in (request! handler :get "/api/v1/comments" {:token admin-tok}) [:body :comments])))
      (is (= [] (get-in (request! handler :get "/api/v1/types/Task/blocks" {:token admin-tok}) [:body :blocks]))))))


(def ^:private sample-op-by-type
  "One minimal, schema-valid instance per atomic op type - the fixture the
   drift-contract test below walks. Kept next to atomic-op-types itself
   conceptually: every entry here corresponds 1:1 to an enum value, and the
   test fails loudly if either side gets a new entry the other doesn't."
  {:block/new             (atomic-graph-ops/make-block-new-op (common.utils/gen-block-uid)
                                                              {:page/title "X" :relation :last})
   :block/save            (atomic-graph-ops/make-block-save-op (common.utils/gen-block-uid) "s")
   :block/open            (atomic-graph-ops/make-block-open-op (common.utils/gen-block-uid) true)
   :block/remove          (atomic-graph-ops/make-block-remove-op (common.utils/gen-block-uid))
   :block/move            (atomic-graph-ops/make-block-move-op (common.utils/gen-block-uid)
                                                               {:page/title "X" :relation :last})
   :page/new              (atomic-graph-ops/make-page-new-op "X")
   :page/rename           (atomic-graph-ops/make-page-rename-op "X" "Y")
   :page/merge            (atomic-graph-ops/make-page-merge-op "X" "Y")
   :page/remove           (atomic-graph-ops/make-page-remove-op "X")
   :shortcut/new          (atomic-graph-ops/make-shortcut-new-op "X")
   :shortcut/remove       (atomic-graph-ops/make-shortcut-remove-op "X")
   :shortcut/move         (atomic-graph-ops/make-shortcut-move-op "X" {:page/title "Y" :relation :before})
   :asset/create          (atomic-graph-ops/make-asset-create-op "hash" "photo.png" "image/png" 42)})


(deftest dual-auth-produces-identical-actor
  (testing "the same account authenticated via session cookie or via PAT
            Bearer token resolves to the identical actor map at
            GET /api/v1/whoami - docs/adr/0003's core guarantee"
    (let [conn      (common-db/create-conn)
          handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                         (test-asset-store) *secure-store* (disabled-mailer))
          admin-tok (new-token! conn "admin-uid" :admin)
          via-token (request! handler :get "/api/v1/whoami" {:token admin-tok})
          via-session (request! handler :get "/api/v1/whoami" {:session {:user/uid "admin-uid"}})]
      (is (= 200 (:status via-token) (:status via-session)))
      (is (= (:body via-token) (:body via-session)))
      (is (= :admin (get-in via-token [:body :user/role]))))))


(deftest session-alone-reaches-a-real-graph-route
  (testing "dual auth isn't whoami-only - an ordinary graph write/read works
            via session cookie with no Bearer token at all"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
      (helpers/insert-account! *secure-store*
                               {:uid "admin-uid" :email "admin-uid@example.com"
                                :display-name "admin-uid" :role :admin})
      (let [write (request! handler :post "/api/v1/ops"
                            {:session {:user/uid "admin-uid"}
                             :body-params (atomic-graph-ops/make-page-new-op "Via Session")})]
        (is (= 200 (:status write)))
        (is (= :accepted (get-in write [:body :event/status])))
        (is (some? (common-db/e-by-av @conn :node/title "Via Session")))))))


(deftest neither-credential-is-rejected
  (testing "no token and no session - 401, no anonymous fallthrough"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
      (is (= 401 (:status (request! handler :get "/api/v1/whoami")))))))


(deftest errors-use-rfc9457-shape
  (testing "a 404 (page not found) returns real RFC 9457 Problem Details
            fields, not the older bare {:error string} shape"
    (let [conn      (common-db/create-conn)
          handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                         (test-asset-store) *secure-store* (disabled-mailer))
          admin-tok (new-token! conn "admin-uid" :admin)
          result    (request! handler :get "/api/v1/pages/Does%20Not%20Exist" {:token admin-tok})]
      (is (= 404 (:status result)))
      (is (= "urn:athens:problem:not-found" (get-in result [:body :type])))
      (is (= "Not Found" (get-in result [:body :title])))
      (is (= 404 (get-in result [:body :status])))
      (is (string? (get-in result [:body :detail])))
      (is (m/validate v1-schema/problem-response (:body result))))))


(deftest tokens-round-trip-both-credential-forms
  (testing "create/list/revoke via /api/v1/tokens works identically whether
            the caller authenticates by session cookie or by the very PAT
            it's managing - mirrors web/tokens.clj's own round-trip test,
            plus the dual-auth dimension that didn't exist there"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))
          _       (helpers/insert-account! *secure-store*
                                           {:uid "admin-uid" :email "admin-uid@example.com"
                                            :display-name "admin-uid" :role :admin})
          session {:user/uid "admin-uid"}]

      (testing "no credential at all - 401, no anonymous fallthrough"
        (is (= 401 (:status (request! handler :get "/api/v1/tokens")))))

      (let [created (request! handler :post "/api/v1/tokens"
                              {:session session :body-params {:display-name "Automation"}})
            token   (:body created)]
        (is (= 200 (:status created)))
        (is (.startsWith ^String (:token/value token) "athens_pat_"))

        (testing "listing via the OTHER credential form (the very token just
                  created) sees the same token, never the raw value again"
          (let [listed (request! handler :get "/api/v1/tokens" {:token (:token/value token)})]
            (is (= 1 (count (get-in listed [:body :tokens]))))
            (is (nil? (:api-token/value (first (get-in listed [:body :tokens])))))
            (is (= "Automation" (get-in listed [:body :tokens 0 :api-token/display-name])))))

        (testing "revoking via session, then the token itself stops authenticating"
          (is (= 200 (:status
                       (request! handler :delete
                                 (str "/api/v1/tokens/" (:token/uid token))
                                 {:session session}))))
          (is (nil? (secure-store/active-api-token-account *secure-store* (:token/value token)))))))))


(deftest token-revocation-is-owner-scoped-under-api-v1
  (testing "another active account's attempt to revoke someone else's token
            gets a non-enumerating 404, not a 403 that would confirm the
            uid exists - matches web/tokens.clj's existing discipline"
    (let [conn        (common-db/create-conn)
          handler     (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                           (test-asset-store) *secure-store* (disabled-mailer))
          _admin-tok  (new-token! conn "admin-uid" :admin)
          _member-tok (new-token! conn "member-uid" :member)
          owned       (secure-store/create-api-token! *secure-store* "admin-uid" {})]
      (is (= 404 (:status
                   (request! handler :delete
                             (str "/api/v1/tokens/" (:token/uid owned))
                             {:session {:user/uid "member-uid"}}))))
      (is (some? (secure-store/active-api-token-account *secure-store* (:token/value owned)))))))


(deftest v1-auth-bootstrap-requires-token-and-closes-after-first-account
  (testing "mirrors web/auth.clj's own bootstrap gating - missing/wrong
            tokens never create an account, the configured token succeeds
            exactly once"
    (let [conn    (common-db/create-conn)
          config  (assoc-in in-memory-config [:config :bootstrap-token] "pinned-secret")
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config (test-asset-store) *secure-store* (disabled-mailer))
          body    {:email "admin@example.com" :password "a sufficiently long password"
                   :display-name "Admin"}]
      (is (= 403 (:status (request! handler :post "/api/v1/auth/bootstrap" {:body-params body}))))
      (is (= 403 (:status (request! handler :post "/api/v1/auth/bootstrap"
                                    {:body-params (assoc body :bootstrap-token "wrong")}))))
      (is (false? (secure-store/any-accounts? *secure-store*)))
      (testing "spaces and line breaks from copying do not matter"
        (is (= 200 (:status (request! handler :post "/api/v1/auth/bootstrap"
                                      {:body-params (assoc body :bootstrap-token " pinned-secret\n")})))))
      (is (= 403 (:status (request! handler :post "/api/v1/auth/bootstrap"
                                    {:body-params (assoc body :email "second@example.com"
                                                         :bootstrap-token "pinned-secret")})))))))


(deftest v1-auth-malformed-login-is-an-authentication-failure-not-a-server-error
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) *secure-store* (disabled-mailer))]
    (helpers/bootstrap-admin! *secure-store*)
    (is (= 401 (:status (request! handler :post "/api/v1/auth/login"
                                  {:body-params {:email "not-an-email" :password "wrong"}}))))))


(deftest v1-auth-login-establishes-a-usable-session
  (testing "the :session a successful login returns is the same shape
            active-session-user reads - round-tripped through a real
            dual-auth graph route, not just asserted on its own shape"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) *secure-store* (disabled-mailer))
          admin   (helpers/bootstrap-admin! *secure-store*)
          logged-in (request! handler :post "/api/v1/auth/login"
                              {:body-params {:email (:user/email admin) :password "correct horse battery staple"}})]
      (is (= 200 (:status logged-in)))
      (is (= (:user/uid admin) (get-in logged-in [:body :user/uid])))
      (let [whoami (request! handler :get "/api/v1/whoami" {:session (:session logged-in)})]
        (is (= 200 (:status whoami)))
        (is (= (:user/uid admin) (get-in whoami [:body :user/uid])))))))


(deftest v1-auth-session-discovery-advertises-oidc-without-claiming-an-identity
  (let [conn    (common-db/create-conn)
        config  (assoc-in in-memory-config [:config :oidc] {:issuer "https://idp.example.com"})
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config (test-asset-store) *secure-store* (disabled-mailer))
        result  (request! handler :get "/api/v1/auth/session")]
    (is (= 401 (:status result)))
    (is (true? (get-in result [:body :oidc-enabled?])))
    (is (true? (get-in result [:body :bootstrap-available?])))))


(deftest v1-auth-session-discovery-advertises-smtp-capability
  (testing "SMTP capability is derived from the injected InvitationMailer,
            not re-parsed from env - covers both the 401 (no session) and
            200 (real session) response shapes, matching how oidc-enabled?
            is already surfaced on both."
    (let [conn         (common-db/create-conn)
          admin        (helpers/bootstrap-admin! *secure-store*)
          session      (:session (request! (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                                                (test-asset-store) *secure-store* (disabled-mailer))
                                           :post "/api/v1/auth/login"
                                           {:body-params {:email (:user/email admin) :password "correct horse battery staple"}}))
          no-mailer    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                            (test-asset-store) *secure-store* (disabled-mailer))
          with-mailer  (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                            (test-asset-store) *secure-store* (fake-mailer (fn [_ _])))]
      (is (false? (get-in (request! no-mailer :get "/api/v1/auth/session") [:body :smtp-enabled?])))
      (is (true? (get-in (request! with-mailer :get "/api/v1/auth/session") [:body :smtp-enabled?])))
      (is (false? (get-in (request! no-mailer :get "/api/v1/auth/session" {:session session}) [:body :smtp-enabled?])))
      (is (true? (get-in (request! with-mailer :get "/api/v1/auth/session" {:session session}) [:body :smtp-enabled?]))))))


(deftest v1-auth-logout-clears-session
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) *secure-store* (disabled-mailer))
        result  (request! handler :post "/api/v1/auth/logout")]
    (is (= 200 (:status result)))
    (is (contains? result :session))
    (is (nil? (:session result)))))


(deftest v1-auth-complete-invite-round-trip
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) *secure-store* (disabled-mailer))
        admin   (helpers/bootstrap-admin! *secure-store*)
        invite  (secure-store/create-link-invite! *secure-store* (:user/uid admin) :member)
        result  (request! handler :post "/api/v1/auth/complete-invite"
                          {:body-params {:invite-token (:raw-token invite)
                                         :email "member@example.com"
                                         :display-name "Member"
                                         :password "a sufficiently long password"}})]
    (is (= 200 (:status result)))
    (is (= :member (get-in result [:body :user/role])))))


(deftest v1-admin-non-admin-actor-is-rejected-either-credential-form
  (testing "no route-level admin gate here - the rejection comes from
            secure-store/list-accounts' own require-admin!, exercised
            through both credential forms, docs/adr/0003's guarantee
            extended to authorization, not just identity"
    (let [conn        (common-db/create-conn)
          handler     (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                           (test-asset-store) *secure-store* (disabled-mailer))
          member-tok  (new-token! conn "member-uid" :member)]
      (is (= 403 (:status (request! handler :get "/api/v1/admin/users" {:token member-tok}))))
      (is (= 403 (:status (request! handler :get "/api/v1/admin/users" {:session {:user/uid "member-uid"}}))))
      (is (= "urn:athens:problem:admin-required"
             (get-in (request! handler :get "/api/v1/admin/users" {:token member-tok}) [:body :type]))))))


(deftest v1-admin-link-and-email-invitations-have-distinct-secret-surfaces
  (testing "POST /api/v1/admin/invites dispatches on :kind - the one
            canonical invite-creation route (docs/adr/0005, the old direct
            /invites/link and /invites/email bypass routes were removed,
            not just renamed). Link creation returns its raw URL exactly
            on creation; email creation sends the token but never returns
            it or its URL; an unrecognized :kind is a 400."
    (let [conn       (common-db/create-conn)
          admin-tok  (new-token! conn "admin-uid" :admin)
          delivered  (atom nil)
          mailer     (fake-mailer
                       (fn [invite raw-token]
                         (reset! delivered {:invite invite :raw-token raw-token})
                         {:attempts 1}))
          handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                          (test-asset-store) *secure-store* mailer)]
      (testing "link creation"
        (let [response (request! handler :post "/api/v1/admin/invites"
                                 {:token admin-tok :body-params {:kind "link" :role "member"}})]
          (is (= 201 (:status response)))
          (is (re-find #"athens_inv_" (get-in response [:body :url])))))
      (testing "email creation"
        (let [response (request! handler :post "/api/v1/admin/invites"
                                 {:token admin-tok
                                  :body-params {:kind "email" :email "invitee@example.com" :role "member"}})
              rendered (pr-str response)]
          (is (= 201 (:status response)))
          (is (.startsWith ^String (:raw-token @delivered) "athens_inv_"))
          (is (not (re-find (re-pattern (:raw-token @delivered)) rendered)))
          (is (not (contains? (:body response) :url)))
          (is (= :sent (get-in response [:body :invite :invite/email-delivery-status])))))
      (testing "unrecognized kind"
        (is (= 400 (:status (request! handler :post "/api/v1/admin/invites"
                                      {:token admin-tok :body-params {:kind "not-a-kind" :role "member"}}))))))))


(deftest v1-admin-expected-delivery-failure-revokes-without-revealing-the-secret
  (let [conn      (common-db/create-conn)
        admin-tok (new-token! conn "admin-uid" :admin)
        raw-token (atom nil)
        mailer    (fake-mailer
                    (fn [_invite token]
                      (reset! raw-token token)
                      (throw (ex-info "transport details"
                                      {:invitation-mailer/error :delivery-failed
                                       :attempts 3
                                       :error-code :network-transient}))))
        handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* mailer)
        response  (request! handler :post "/api/v1/admin/invites"
                            {:token admin-tok :body-params {:kind "email" :email "failed@example.com" :role "member"}})
        invites   (secure-store/list-invites *secure-store* "admin-uid")
        failed    (some #(when (= "failed@example.com" (:invite/email %)) %) invites)]
    (is (= 503 (:status response)))
    (is (not (re-find (re-pattern @raw-token) (pr-str response))))
    (is (= :failed (:invite/email-delivery-status failed)))
    (is (some? (:invite/revoked-at failed)))))


(deftest v1-admin-role-and-revoke-round-trip
  (testing "promote/demote (PATCH) and revoke (DELETE) on the account's one
            canonical location (docs/adr/0005), mirroring web/admin.clj's
            former SecureStore-backed behavior, returned through the safe
            api-v1.actor/public-account projection (no password-hash/oidc
            fields leaked)"
    (let [conn       (common-db/create-conn)
          admin-tok  (new-token! conn "admin-uid" :admin)
          member-tok (new-token! conn "member-uid" :member)
          handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                          (test-asset-store) *secure-store* (disabled-mailer))]
      (testing "promote"
        (let [result (request! handler :patch "/api/v1/users/member-uid"
                               {:token admin-tok :body-params {:role "admin"}})]
          (is (= 200 (:status result)))
          (is (= :admin (get-in result [:body :user :user/role])))
          (is (not (contains? (get-in result [:body :user]) :user/password-hash)))))
      (testing "revoke"
        (let [result (request! handler :delete "/api/v1/users/member-uid" {:token admin-tok})]
          (is (= 200 (:status result)))
          (is (= :revoked (get-in result [:body :user :user/status])))))
      (testing "the revoked account's own token stops authenticating"
        (is (= 401 (:status (request! handler :get "/api/v1/whoami" {:token member-tok}))))))))


(deftest v1-admin-last-admin-cannot-be-demoted-or-revoked
  (let [conn      (common-db/create-conn)
        admin-tok (new-token! conn "admin-uid" :admin)
        handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
    (is (= 409 (:status (request! handler :patch "/api/v1/users/admin-uid"
                                  {:token admin-tok :body-params {:role "member"}}))))
    (is (= 409 (:status (request! handler :delete "/api/v1/users/admin-uid" {:token admin-tok}))))))


(deftest v1-users-account-update-non-admin-cannot-touch-another-account
  (testing "PATCH /users/:uid takes an arbitrary target uid, unlike the old
            self-only POST /users/profile - a non-admin naming a uid other
            than their own must be rejected, not silently succeed
            (docs/adr/0005's one new authorization check)"
    (let [conn        (common-db/create-conn)
          _admin-tok  (new-token! conn "admin-uid" :admin)
          member-tok  (new-token! conn "member-uid" :member)
          _other-tok  (new-token! conn "other-uid" :member)
          handler     (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                           (test-asset-store) *secure-store* (disabled-mailer))]
      (is (= 403 (:status (request! handler :patch "/api/v1/users/other-uid"
                                    {:token member-tok :body-params {:display-name "Hijacked"}}))))
      (is (= 403 (:status (request! handler :patch "/api/v1/users/member-uid"
                                    {:token member-tok :body-params {:role "admin"}}))))
      (testing "but a member can still update their own display-name"
        (is (= 200 (:status (request! handler :patch "/api/v1/users/member-uid"
                                      {:token member-tok :body-params {:display-name "Me"}}))))))))


(deftest v1-admin-instance-status-is-admin-only-and-reflects-real-facts
  (let [conn       (common-db/create-conn)
        config     (-> in-memory-config
                       (assoc-in [:config :oidc] {:issuer "https://idp.example.com"})
                       (assoc-in [:config :assets] {:backend :disk}))
        admin-tok  (new-token! conn "admin-uid" :admin)
        member-tok (new-token! conn "member-uid" :member)
        handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config
                                        (test-asset-store) *secure-store* (fake-mailer (fn [_ _])))
        result     (request! handler :get "/api/v1/admin/instance" {:token admin-tok})]
    (is (= 200 (:status result)))
    (is (string? (get-in result [:body :version])))
    (is (true? (get-in result [:body :oidc-enabled?])))
    (is (true? (get-in result [:body :smtp-enabled?])))
    (is (= :disk (get-in result [:body :assets-backend])))
    (is (pos? (get-in result [:body :upload-limit-bytes])))
    (is (false? (get-in result [:body :metrics-enabled?])))
    (is (= {:datascript true :op-log true :secure-store true}
           (get-in result [:body :health])))
    (testing "non-admin gets 403, not the facts"
      (is (= 403 (:status (request! handler :get "/api/v1/admin/instance" {:token member-tok})))))))


(deftest v1-admin-features-update-round-trips-through-session
  (testing "an admin PATCH is immediately visible to any account's own
            /auth/session read - the flags gate UI for every user, not
            just admins"
    (let [conn       (common-db/create-conn)
          admin-tok  (new-token! conn "admin-uid" :admin)
          member-tok (new-token! conn "member-uid" :member)
          handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                          (test-asset-store) *secure-store* (disabled-mailer))]
      (is (= 403 (:status (request! handler :patch "/api/v1/admin/features"
                                    {:token member-tok :body-params {:reactions true}}))))
      (let [updated (request! handler :patch "/api/v1/admin/features"
                              {:token admin-tok :body-params {:reactions true :cover-photo true}})]
        (is (= 200 (:status updated)))
        (is (= {:queries false :reactions true :notifications false
                :properties false :cover-photo true :comments false}
               (:body updated))))
      (let [session (request! handler :get "/api/v1/auth/session" {:session {:user/uid "member-uid"}})]
        (is (true? (get-in session [:body :instance-features :reactions])))
        (is (true? (get-in session [:body :instance-features :cover-photo])))
        (is (false? (get-in session [:body :instance-features :queries])))))))


(deftest v1-users-directory-is-not-admin-only
  (testing "any active account (either credential form), not just admins,
            can read the narrow uid/display-name directory - matches
            web/users.clj's own wrap-require-user (any user, not
            wrap-require-admin)"
    (let [conn       (common-db/create-conn)
          handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                          (test-asset-store) *secure-store* (disabled-mailer))
          member-tok (new-token! conn "member-uid" :member)
          result     (request! handler :get "/api/v1/users" {:token member-tok})]
      (is (= 200 (:status result)))
      (is (= #{"member-uid"} (set (map :user/uid (get-in result [:body :users])))))
      (is (every? #(= #{:user/uid :user/display-name} (set (keys %)))
                  (get-in result [:body :users]))))))


(deftest v1-users-profile-update-round-trip
  (let [conn       (common-db/create-conn)
        handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                        (test-asset-store) *secure-store* (disabled-mailer))
        member-tok (new-token! conn "member-uid" :member)
        result     (request! handler :patch "/api/v1/users/member-uid"
                             {:token member-tok :body-params {:display-name "New Name"}})]
    (is (= 200 (:status result)))
    (is (= "New Name" (get-in result [:body :user :user/display-name])))
    (is (= "New Name"
           (:user/display-name
             (some #(when (= "member-uid" (:user/uid %)) %)
                   (get-in (request! handler :get "/api/v1/users" {:token member-tok}) [:body :users])))))))


(deftest v1-users-profile-update-rejects-a-blank-display-name
  (let [conn       (common-db/create-conn)
        handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                        (test-asset-store) *secure-store* (disabled-mailer))
        member-tok (new-token! conn "member-uid" :member)
        result     (request! handler :patch "/api/v1/users/member-uid"
                             {:token member-tok :body-params {:display-name "  "}})]
    (is (= 400 (:status result)))
    (is (= "urn:athens:problem:invalid-display-name" (get-in result [:body :type])))))


(deftest every-atomic-op-type-is-reachable-via-ops-body-schema
  (testing "structural anti-drift contract: every op type in the single
            source of truth (atomic-op-types) is either covered by a
            fixture here that validates against POST /api/v1/ops' own body
            schema (v1-schema/ops-body, literally graph-schema/atomic-op -
            the exact schema the endpoint coerces against) or is on an
            explicit denylist below. There is no denylist today - every
            op type is reachable by construction, since /api/v1/ops
            accepts any op the shared WS schema validates."
    (let [all-types (rest graph-schema/atomic-op-types)
          denylist  #{}]
      (testing "no type is silently missing a fixture"
        (is (= (set all-types) (set (keys sample-op-by-type)))))
      (doseq [op-type all-types]
        (testing (str op-type " is reachable via /api/v1/ops or explicitly denylisted")
          (if (contains? denylist op-type)
            (is true "explicitly denylisted, not required to validate")
            (is (m/validate v1-schema/ops-body (get sample-op-by-type op-type))
                (str op-type " fixture does not validate against the /api/v1/ops body schema"))))))))
