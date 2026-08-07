(ns athens.self-hosted.web.datascript-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.common.utils                  :as common.utils]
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


(defn- add-account+session!
  [conn uid email display-name]
  (d/transact! conn [{:user/uid uid :user/email email :user/display-name display-name}])
  (clients/add-client! uid {:username display-name :user/uid uid :user/role :member}))


(defn- dispatch!
  [datascript channel op]
  (web.datascript/atomic-op-handler datascript nil in-memory-config channel (make-atomic-op-event op)))


(defn- new-comment-op
  [db comment-uid parent-uid]
  (->> (bfs/internal-representation->atomic-ops
         db
         [#:block{:uid comment-uid :string "hello"
                  :properties {":entity/type" #:block{:string "[[athens/comment]]"
                                                       :uid    (common.utils/gen-block-uid)}}}]
         {:block/uid parent-uid :relation :last})
       (composite-ops/make-consequence-op {:op/type :new-comment})))


(deftest atomic-op-handler-only-lets-a-comments-own-author-edit-or-remove-it
  (testing "a different account's :block/save or :block/remove targeting someone
            else's comment is rejected; the author's own edit/remove is accepted;
            ordinary (non-comment) blocks are unaffected either way"
    (let [conn         (common-db/create-conn)
          datascript   {:conn conn}
          parent-uid   (common.utils/gen-block-uid)
          comment-uid  (common.utils/gen-block-uid)
          ordinary-uid (common.utils/gen-block-uid)]
      (try
        (add-account+session! conn "alice-uid" "alice@example.com" "Alice")
        (add-account+session! conn "bob-uid" "bob@example.com" "Bob")
        (dispatch! datascript "alice-uid" (atomic-graph-ops/make-page-new-op "Thread Page"))
        (dispatch! datascript "alice-uid" (graph-ops/build-block-new-op @conn parent-uid
                                                                        {:relation :last :page/title "Thread Page"}))
        ;; Alice authors both an ordinary block and a comment block.
        (dispatch! datascript "alice-uid" (graph-ops/build-block-new-op @conn ordinary-uid
                                                                        {:relation :first :block/uid parent-uid}))
        (let [result (dispatch! datascript "alice-uid" (new-comment-op @conn comment-uid parent-uid))]
          (is (= :accepted (:event/status result)) "comment creation itself is unrestricted"))

        (testing "Bob can freely edit Alice's ordinary block - this check is comment-specific"
          (is (= :accepted (:event/status (dispatch! datascript "bob-uid"
                                                     (graph-ops/build-block-save-op @conn ordinary-uid "edited by bob"))))))

        (testing "Bob cannot edit Alice's comment"
          (let [result (dispatch! datascript "bob-uid" (graph-ops/build-block-save-op @conn comment-uid "hijacked"))]
            (is (= :rejected (:event/status result)))
            (is (= :not-comment-author (get-in result [:reject/data :auth-error])))
            (is (= "hello" (:block/string (d/entity @conn [:block/uid comment-uid])))
                "the comment's content is untouched")))

        (testing "Bob cannot remove Alice's comment"
          (let [result (dispatch! datascript "bob-uid" (graph-ops/build-block-remove-op @conn comment-uid))]
            (is (= :rejected (:event/status result)))
            (is (some? (d/entity @conn [:block/uid comment-uid])) "the comment still exists")))

        (testing "Alice can edit her own comment"
          (is (= :accepted (:event/status (dispatch! datascript "alice-uid"
                                                     (graph-ops/build-block-save-op @conn comment-uid "edited by alice"))))))

        (testing "Alice can remove her own comment"
          (is (= :accepted (:event/status (dispatch! datascript "alice-uid"
                                                     (graph-ops/build-block-remove-op @conn comment-uid))))))
        (finally
          (clients/remove-client! "alice-uid")
          (clients/remove-client! "bob-uid"))))))


(deftest atomic-op-handler-allows-editing-a-comment-with-no-recorded-author
  (testing "a comment predating the identity migration (no :block/create :event/user
            at all) is editable by anyone - the check only rejects a *mismatched*
            recorded author, it doesn't retroactively lock down unattributed content"
    (let [conn         (common-db/create-conn)
          datascript   {:conn conn}
          parent-uid   (common.utils/gen-block-uid)
          comment-uid  (common.utils/gen-block-uid)]
      (try
        (add-account+session! conn "carol-uid" "carol@example.com" "Carol")
        ;; Build the comment directly via resolve-transact!, bypassing
        ;; atomic-op-handler entirely, so no :event/user is ever stamped -
        ;; simulating legacy, pre-migration content.
        (atomic-resolver/resolve-transact!
          conn (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "Thread Page")))
        (atomic-resolver/resolve-transact!
          conn (common-events/build-atomic-event
                 (graph-ops/build-block-new-op @conn parent-uid {:relation :last :page/title "Thread Page"})))
        (atomic-resolver/resolve-transact!
          conn (common-events/build-atomic-event (new-comment-op @conn comment-uid parent-uid)))
        (is (nil? (get-in (d/entity @conn [:block/uid comment-uid]) [:block/create :event/user])))
        (let [result (dispatch! datascript "carol-uid" (graph-ops/build-block-save-op @conn comment-uid "now attributed"))]
          (is (= :accepted (:event/status result))))
        (finally
          (clients/remove-client! "carol-uid"))))))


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
