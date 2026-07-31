(ns athens.self-hosted.web.presence-test
  (:require
    [athens.common-db                 :as common-db]
    [athens.self-hosted.clients       :as clients]
    [athens.self-hosted.web.presence  :as presence]
    [clojure.test                     :as t :refer [deftest is testing]]
    [org.httpkit.server                :as http]))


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
        (let [result (presence/hello-handler conn "" channel event)]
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
        (let [result (presence/hello-handler conn "correct-password" channel event)]
          (is (= :rejected (:event/status result)))
          (is (= :invalid-password (get-in result [:reject/data :password-error])))
          (is (nil? (clients/get-client-session channel)))
          (is (zero? (count @sent))))))))


(deftest update-handler-broadcasts-presence-update
  (testing "an update from a registered client is broadcast to all clients"
    (let [channel  :fake-channel
          sent     (atom [])
          conn     (common-db/create-conn)]
      (with-redefs [http/send! (fn [_channel msg] (swap! sent conj msg))]
        (presence/hello-handler conn "" channel (hello-event "bob"))
        (reset! sent [])
        (let [event  {:event/id   (random-uuid)
                      :event/type :presence/update
                      :event/args {:cursor "block-uid-123"}}
              result (presence/update-handler channel event)]
          (is (= :accepted (:event/status result)))
          (is (= 1 (count @sent))))))))
