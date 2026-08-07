(ns athens.self-hosted.web.datascript-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.self-hosted.clients           :as clients]
    [athens.self-hosted.web.datascript    :as web.datascript]
    [clojure.test                         :as t :refer [deftest is testing]]
    [datascript.core                      :as d]))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(defn- make-atomic-op-event
  [op]
  {:event/id  (random-uuid)
   :event/op  op
   :event/type :op/atomic})


(deftest atomic-op-handler-accepts-supported-ops
  (testing "a supported atomic op (:page/new) transacts and returns event-accepted"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          op         (atomic-graph-ops/make-page-new-op "Test Page")
          event      (make-atomic-op-event op)
          result     (web.datascript/atomic-op-handler datascript nil in-memory-config nil event)]
      (is (= :accepted (:event/status result)))
      (is (= (:event/id event) (:event/id result)))
      (is (some? (common-db/e-by-av @conn :node/title "Test Page"))))))


(deftest atomic-op-handler-rejects-unsupported-ops
  (testing "an unsupported/unknown op type is rejected without touching the conn"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          event      (make-atomic-op-event {:op/type :not-a-real-op :op/atomic? true})
          result     (web.datascript/atomic-op-handler datascript nil in-memory-config nil event)]
      (is (= :rejected (:event/status result)))
      (is (= (:event/id event) (:event/id result))))))


(deftest atomic-op-handler-stamps-the-connections-own-account-identity
  (testing "the op's resulting event is durably linked (:event/user) to the real
            account behind the connection's channel - never anything client-supplied,
            always the server's own record of who this connection is"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          op         (atomic-graph-ops/make-page-new-op "Test Page")
          event      (make-atomic-op-event op)
          channel    :fake-channel
          user-uid   "some-user-uid"]
      ;; A real account, matching what clients/get-client-session's :user/uid always
      ;; points at in production - it was itself only ever populated from a resolved,
      ;; already-existing account (see presence.clj's resolve-session-user).
      (d/transact! conn [{:user/uid user-uid :user/email "u@example.com" :user/display-name "Real Name"}])
      (clients/add-client! channel {:username "Real Name" :user/uid user-uid :user/role :member})
      (try
        (let [result   (web.datascript/atomic-op-handler datascript nil in-memory-config channel event)
              page-eid (common-db/e-by-av @conn :node/title "Test Page")
              event-eid (:db/id (:block/create (d/entity @conn page-eid)))
              linked-uid (:user/uid (:event/user (d/entity @conn event-eid)))]
          (is (= :accepted (:event/status result)))
          (is (= user-uid linked-uid)))
        (finally
          (clients/remove-client! channel))))))


(deftest resolve-event-tx-links-event-user-without-upserting-the-account-entity
  (testing ":user/uid is :db.unique/identity - resolve-event-tx must reference the
            existing account entity via a lookup-ref value ([:user/uid uid]), not
            assert :user/uid as a bare attribute on the event-auth entity, or
            DataScript would upsert-merge the two entities together"
    (let [conn (common-db/create-conn)]
      (d/transact! conn [{:user/uid "acct-1" :user/email "a@b.com" :user/display-name "Alice"}])
      (let [[tx ref] (atomic-resolver/resolve-event-tx
                       {:event/id          (random-uuid)
                        :event/create-time (System/currentTimeMillis)
                        :event/user-uid    "acct-1"})]
        (d/transact! conn tx)
        (let [account (d/entity @conn [:user/uid "acct-1"])]
          ;; The account entity gained no new attributes from the event.
          (is (= "Alice" (:user/display-name account)))
          (is (nil? (:event/uid account)))
          (let [event-entity (d/entity @conn ref)]
            (is (= "acct-1" (:user/uid (:event/user event-entity))))))))))
