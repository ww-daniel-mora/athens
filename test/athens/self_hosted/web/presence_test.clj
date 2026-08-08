(ns athens.self-hosted.web.presence-test
  (:require
    [athens.common-db                          :as common-db]
    [athens.common-events                      :as common-events]
    [athens.common-events.graph.atomic         :as atomic-graph-ops]
    [athens.common-events.resolver.atomic      :as atomic-resolver]
    [athens.self-hosted.clients                :as clients]
    [athens.self-hosted.web.presence           :as presence]
    [clojure.test                              :as t :refer [deftest is testing]]
    [datascript.core                           :as d]
    [org.httpkit.server                        :as http]))


(defn- with-clean-clients
  [test-fn]
  (reset! clients/clients {})
  (test-fn)
  (reset! clients/clients {}))


(t/use-fixtures :each with-clean-clients)


(defn- hello-event
  ([username] (hello-event username nil))
  ([username password]
   {:event/id   (random-uuid)
    :event/type :presence/hello
    :event/args {:session-intro {:username username :color "red"}
                 :password      password}}))


(defn- active-user!
  "Seeds an active :password user in conn via the real invite +
  complete-invite ops (not a raw transact), matching how a real account
  gets created. Returns the user's :user/uid."
  [conn email]
  (let [invite (common-events/build-atomic-event
                 (atomic-graph-ops/make-user-invite-op email :member nil))]
    (atomic-resolver/resolve-transact! conn invite)
    (let [token    (:user/invite-token (common-db/e-by-av @conn :user/email email))
          complete (common-events/build-atomic-event
                     (atomic-graph-ops/make-user-complete-invite-password-op
                       token "Real Name" "irrelevant-hash"))]
      (atomic-resolver/resolve-transact! conn complete)
      (:user/uid (d/entity @conn [:user/email email])))))


(deftest hello-handler-rejects-with-no-http-session
  (testing "accounts are mandatory: a hello with no HTTP session at all (never logged in)
            is rejected outright, no anonymous/shared-password fallback"
    (let [conn    (common-db/create-conn)
          channel :fake-channel
          sent    (atom [])
          event   (hello-event "alice")]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (let [result (presence/hello-handler conn channel nil event)]
          (is (= :rejected (:event/status result)))
          (is (= :not-authenticated (get-in result [:reject/data :auth-error])))
          (is (nil? (clients/get-client-session channel)))
          (is (zero? (count @sent))))))))


(deftest hello-handler-rejects-a-session-with-no-user-uid
  (testing "an HTTP session present but with no resolvable account is rejected too,
            matching the no-session case exactly"
    (let [conn    (common-db/create-conn)
          channel :fake-channel
          sent    (atom [])
          event   (hello-event "mallory")]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (let [result (presence/hello-handler conn channel {} event)]
          (is (= :rejected (:event/status result)))
          (is (nil? (clients/get-client-session channel)))
          (is (zero? (count @sent))))))))


(deftest hello-handler-accepts-an-authenticated-session
  (testing "a valid, active-account http-session is accepted, session registered,
            and the client-supplied username is overridden by the account's real
            display-name, never trusted as-is - client-supplied password/username
            are simply irrelevant now, not just overridden"
    (let [conn        (common-db/create-conn)
          uid         (active-user! conn "trusted@example.com")
          channel     :fake-channel
          sent        (atom [])
          http-session {:user/uid uid}
          event       (hello-event "spoofed-name" "irrelevant-password-value")]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (let [result (presence/hello-handler conn channel http-session event)]
          (is (= :accepted (:event/status result)))
          (is (= (:event/id event) (:event/id result)))
          (is (= "Real Name" (:username (clients/get-client-session channel))))
          (is (= uid (:user/uid (clients/get-client-session channel))))
          (is (= :member (:user/role (clients/get-client-session channel))))
          ;; Sent: session-id, db-dump, all-online, and the presence/online
          ;; broadcast (which includes the joining client itself, since it's
          ;; the only connected client at this point) - 4 sends.
          (is (= 4 (count @sent))))))))


(deftest hello-handler-rejects-a-session-for-a-revoked-user
  (testing "a session referencing a revoked (or otherwise non-active) account is
            rejected outright - a revoked account loses access immediately, with
            no fallback path back to anonymous access"
    (let [conn        (common-db/create-conn)
          uid         (active-user! conn "revoked@example.com")
          _           (atomic-resolver/resolve-transact!
                        conn (common-events/build-atomic-event
                               (atomic-graph-ops/make-user-revoke-op uid)))
          channel     :fake-channel
          sent        (atom [])
          http-session {:user/uid uid}
          event       (hello-event "whoever")]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (let [result (presence/hello-handler conn channel http-session event)]
          (is (= :rejected (:event/status result)))
          (is (nil? (clients/get-client-session channel))))))))


(deftest update-handler-broadcasts-presence-update
  (testing "an update from a registered client is broadcast to all clients"
    (let [conn    (common-db/create-conn)
          uid     (active-user! conn "bob@example.com")
          channel :fake-channel
          sent    (atom [])]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (presence/hello-handler conn channel {:user/uid uid} (hello-event "bob"))
        (reset! sent [])
        (let [event  {:event/id   (random-uuid)
                      :event/type :presence/update
                      :event/args {:block-uid "block-uid-123"}}
              result (presence/update-handler channel event)]
          (is (= :accepted (:event/status result)))
          (is (= 1 (count @sent))))))))


(deftest update-handler-whitelists-mutable-fields-only
  (testing "an update payload can't smuggle in anything account/identity-shaped
            (:user/uid, :user/role, :username) - only the genuinely mutable,
            non-identity presence fields (:block-uid, :color) survive into
            both the session cache and the broadcast event, exactly the
            regression Finding 1 was: a client rewriting its own server-side
            session's :user/uid to impersonate another account"
    (let [conn    (common-db/create-conn)
          uid     (active-user! conn "eve@example.com")
          channel :fake-channel
          sent    (atom [])]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (presence/hello-handler conn channel {:user/uid uid} (hello-event "eve"))
        (reset! sent [])
        (let [event  {:event/id   (random-uuid)
                      :event/type :presence/update
                      :event/args {:block-uid "legit-block-uid"
                                   :color     "blue"
                                   :username  "forged-name"
                                   :user/uid  "victim-uid"
                                   :user/role :admin}}
              result (presence/update-handler channel event)]
          (is (= :accepted (:event/status result)))
          ;; the session cache only picked up the whitelisted fields
          (is (= uid (:user/uid (clients/get-client-session channel)))
              "the cache's :user/uid is still the real account's, unaffected by the forged value")
          (is (= "legit-block-uid" (:block-uid (clients/get-client-session channel))))
          (is (= "blue" (:color (clients/get-client-session channel))))
          ;; the broadcast event itself never carried the forged fields either
          ;; (:event/args is {:session-id ...} merged with the whitelisted
          ;; updates; @sent holds the wire-serialized transit string, same
          ;; as what http/send! actually receives - deserialize to inspect)
          (let [[broadcast] @sent
                sent-args   (:event/args (common-events/deserialize broadcast))]
            (is (= "legit-block-uid" (:block-uid sent-args)))
            (is (= "blue" (:color sent-args)))
            (is (not (contains? sent-args :username)))
            (is (not (contains? sent-args :user/uid)))
            (is (not (contains? sent-args :user/role)))))))))
