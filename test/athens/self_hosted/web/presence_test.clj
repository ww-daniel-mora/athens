(ns athens.self-hosted.web.presence-test
  (:require
    [athens.common-db                              :as common-db]
    [athens.common-events                          :as common-events]
    [athens.self-hosted.clients                    :as clients]
    [athens.self-hosted.op-log-test-helpers        :as op-log-helpers]
    [athens.self-hosted.secure-store               :as secure-store]
    [athens.self-hosted.secure-store-test-helpers  :as helpers]
    [athens.self-hosted.web.presence               :as presence]
    [clojure.test                                   :as t :refer [deftest is testing]]
    [org.httpkit.server                             :as http]))


(defn- with-clean-clients
  [test-fn]
  (reset! clients/clients {})
  (try (test-fn) (finally (reset! clients/clients {}))))


(t/use-fixtures :each with-clean-clients)


(defn- hello-event
  [username]
  {:event/id   (random-uuid)
   :event/type :presence/hello
   :event/args {:session-intro {:username username :color "red"}}})


(deftest hello-requires-a-live-secure-store-account
  (helpers/with-store
    (fn [store]
      (let [conn    (common-db/create-conn)
            log     (:connection (op-log-helpers/new-op-log))
            admin   (helpers/bootstrap-admin! store)
            channel :fake-channel
            sent    (atom [])]
        (with-redefs [http/open? (constantly true)
                      http/send! (fn [_channel msg] (swap! sent conj msg))]
          (testing "missing and unknown sessions are rejected"
            (is (= :rejected
                   (:event/status
                     (presence/hello-handler conn log store channel nil (hello-event "nobody")))))
            (is (= :rejected
                   (:event/status
                     (presence/hello-handler conn log store channel {:user/uid "missing"}
                                             (hello-event "nobody"))))))
          (testing "the display name comes from SQLite, not client input"
            (let [result (presence/hello-handler
                           conn log store channel {:user/uid (:user/uid admin)}
                           (hello-event "forged-name"))]
              (is (= :accepted (:event/status result)))
              (is (= "Admin" (:username (clients/get-client-session channel))))
              (is (= 4 (count @sent)))
              (is (not-any? #(re-find #"role|admin|forged" %) @sent)
                  "neither the role nor what the client sent reaches anyone"))))))))


(deftest revoked-account-cannot-join
  (helpers/with-store
    (fn [store]
      (let [conn   (common-db/create-conn)
            log    (:connection (op-log-helpers/new-op-log))
            admin  (helpers/bootstrap-admin! store)
            invite (secure-store/create-link-invite! store (:user/uid admin) :member)
            member (secure-store/consume-password-invite!
                     store (:raw-token invite)
                     {:email "member@example.com"
                      :display-name "Member"
                      :password "a sufficiently long password"})]
        (secure-store/revoke-account! store (:user/uid admin) (:user/uid member))
        (with-redefs [http/open? (constantly true)
                      http/send! (fn [& _])]
          (is (= :rejected
                 (:event/status
                   (presence/hello-handler conn log store :channel
                                           {:user/uid (:user/uid member)}
                                           (hello-event "Member"))))))))))


(deftest presence-update-whitelists-cosmetic-fields
  (helpers/with-store
    (fn [store]
      (let [conn    (common-db/create-conn)
            log     (:connection (op-log-helpers/new-op-log))
            admin   (helpers/bootstrap-admin! store)
            uid     (:user/uid admin)
            channel :fake-channel
            sent    (atom [])]
        (with-redefs [http/open? (constantly true)
                      http/send! (fn [_channel msg] (swap! sent conj msg))]
          (presence/hello-handler conn log store channel {:user/uid uid} (hello-event "Admin"))
          (reset! sent [])
          (let [result (presence/update-handler
                         channel
                         {:event/id (random-uuid)
                          :event/type :presence/update
                          :event/args {:block-uid "block-1"
                                       :color "blue"
                                       :username "forged"
                                       :user/uid "victim"
                                       :user/role :admin}})
                session (clients/get-client-session channel)
                sent-args (:event/args (common-events/deserialize (first @sent)))]
            (is (= :accepted (:event/status result)))
            (is (= uid (:user/uid session)))
            (is (= "Admin" (:username session)))
            (is (= "block-1" (:block-uid session)))
            (is (= "blue" (:color sent-args)))
            (is (not (contains? sent-args :user/uid)))
            (is (not (contains? sent-args :user/role)))))))))


;; A channel that never passed :presence/hello has no session. A presence
;; update from it must not create one: every registry entry receives every
;; broadcast, so that would stream all live edits to an unauthenticated socket.
(deftest presence-update-from-unregistered-channel-is-refused
  (let [sent (atom [])]
    (with-redefs [http/open? (constantly true)
                  http/send! (fn [channel msg] (swap! sent conj [channel msg]))]
      (let [result (presence/update-handler
                     :anonymous-channel
                     {:event/id   (random-uuid)
                      :event/type :presence/update
                      :event/args {:block-uid "block-1" :color "blue"}})]
        (is (= :rejected (:event/status result)))
        (is (nil? (clients/get-client-session :anonymous-channel)))
        (is (empty? @clients/clients) "the channel is not added to the broadcast registry")
        (is (empty? @sent) "nothing is broadcast on its behalf")))))
