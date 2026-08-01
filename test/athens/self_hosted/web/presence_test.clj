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


(deftest hello-handler-accepts-valid-password
  (testing "no server password configured: any hello is accepted, session registered,
            and the client is sent a session-id + db-dump + presence roster"
    (let [conn         (common-db/create-conn)
          channel      :fake-channel
          sent         (atom [])
          event        (hello-event "alice")]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (let [result (presence/hello-handler conn "" channel nil event)]
          (is (= :accepted (:event/status result)))
          (is (= (:event/id event) (:event/id result)))
          ;; Session was actually registered.
          (is (= "alice" (:username (clients/get-client-session channel))))
          ;; Sent: session-id, db-dump, all-online, and the presence/online
          ;; broadcast (which includes the joining client itself, since it's
          ;; the only connected client at this point) - 4 sends.
          (is (= 4 (count @sent))))))))


(deftest hello-handler-rejects-wrong-password
  (testing "a configured server password rejects a hello with the wrong (or no) password,
            without registering a session"
    (let [conn    (common-db/create-conn)
          channel :fake-channel
          sent    (atom [])
          event   (hello-event "mallory" "wrong-password")]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (let [result (presence/hello-handler conn "correct-password" channel nil event)]
          (is (= :rejected (:event/status result)))
          (is (= :invalid-password (get-in result [:reject/data :password-error])))
          (is (nil? (clients/get-client-session channel)))
          (is (zero? (count @sent))))))))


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


(deftest hello-handler-trusts-an-authenticated-session-over-the-client-payload
  (testing "a valid, active-account http-session bypasses the server password
            check entirely (even with a wrong/missing password), and the
            client-supplied username is overridden by the account's real
            display-name, not trusted as-is"
    (let [conn        (common-db/create-conn)
          uid         (active-user! conn "trusted@example.com")
          channel     :fake-channel
          sent        (atom [])
          http-session {:user/uid uid}
          event       (hello-event "spoofed-name" "totally-wrong-password")]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (let [result (presence/hello-handler conn "correct-password" channel http-session event)]
          (is (= :accepted (:event/status result)))
          (is (= "Real Name" (:username (clients/get-client-session channel))))
          (is (= uid (:user/uid (clients/get-client-session channel))))
          (is (= :member (:user/role (clients/get-client-session channel)))))))))


(deftest hello-handler-ignores-a-session-for-a-revoked-user
  (testing "a session referencing a revoked (or otherwise non-active) account
            falls back to the legacy password check, same as no session at all"
    (let [conn        (common-db/create-conn)
          uid         (active-user! conn "revoked@example.com")
          _           (atomic-resolver/resolve-transact!
                        conn (common-events/build-atomic-event
                               (atomic-graph-ops/make-user-revoke-op uid)))
          channel     :fake-channel
          sent        (atom [])
          http-session {:user/uid uid}
          event       (hello-event "whoever" "wrong-password")]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (let [result (presence/hello-handler conn "correct-password" channel http-session event)]
          (is (= :rejected (:event/status result)))
          (is (nil? (clients/get-client-session channel))))))))


(deftest update-handler-broadcasts-presence-update
  (testing "an update from a registered client is broadcast to all clients"
    (let [channel  :fake-channel
          sent     (atom [])
          conn     (common-db/create-conn)]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (presence/hello-handler conn "" channel nil (hello-event "bob"))
        (reset! sent [])
        (let [event  {:event/id   (random-uuid)
                      :event/type :presence/update
                      :event/args {:cursor "block-uid-123"}}
              result (presence/update-handler channel event)]
          (is (= :accepted (:event/status result)))
          (is (= 1 (count @sent))))))))
