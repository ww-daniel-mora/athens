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
    [athens.self-hosted.fluree            :as fluree]
    [athens.self-hosted.op-log            :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.replay            :as replay]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.datascript    :as web.datascript]
    [clojure.test                         :as t :refer [deftest is testing]]
    [datascript.core                      :as d]
    [org.httpkit.server                   :as http]))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(def ^:dynamic *secure-store* nil)


(defn- with-secure-store
  [test-fn]
  (reset! clients/clients {})
  (helpers/with-store
    (fn [store]
      (try
        ;; The channels in these tests are strings, not sockets.
        (with-redefs [http/send! (fn [_channel _msg])]
          (binding [*secure-store* store]
            (test-fn)))
        (finally
          (reset! clients/clients {}))))))


(t/use-fixtures :each with-secure-store)


(defn- make-atomic-op-event
  [op]
  {:event/id  (random-uuid)
   :event/op  op
   :event/type :op/atomic})


(defn- add-account+session!
  "Transacts a real, :active account (active-session-user rejects anything
  else) and returns the http-session map atomic-op-handler now resolves
  identity from, live, on every op - never from clients/get-client-session's
  cache, which is mutable and no longer trusted for identity at all (see
  presence.clj's update-handler whitelist and this ns's own
  session-cache-is-never-trusted-for-identity test below). the
  registry still gets an entry, matching production shape, purely for the
  username logging atomic-op-handler still does - it carries no identity
  weight in this test suite anymore."
  [_conn uid email display-name]
  (helpers/insert-account! *secure-store*
                           {:uid uid :email email :display-name display-name})
  (swap! clients/clients assoc uid {:username display-name :user/uid uid :user/role :member})
  {:user/uid uid})


(defn- dispatch!
  [datascript channel http-session op]
  (web.datascript/atomic-op-handler datascript (op-log-helpers/new-op-log) in-memory-config *secure-store*
                                    channel http-session (make-atomic-op-event op)))


(deftest atomic-op-handler-accepts-supported-ops
  (testing "a supported atomic op (:page/new) transacts and returns event-accepted"
    (let [conn         (common-db/create-conn)
          datascript   {:conn conn}
          http-session (add-account+session! conn "author-uid" "a@example.com" "Author")
          op           (atomic-graph-ops/make-page-new-op "Test Page")
          event        (make-atomic-op-event op)
          result       (web.datascript/atomic-op-handler datascript (op-log-helpers/new-op-log) in-memory-config *secure-store*
                                                         nil http-session event)]
      (try
        (is (= :accepted (:event/status result)))
        (is (= (:event/id event) (:event/id result)))
        (is (some? (common-db/e-by-av @conn :node/title "Test Page")))
        (finally
          (clients/remove-client! "author-uid"))))))


(deftest atomic-op-handler-rejects-unsupported-ops
  (testing "an unsupported/unknown op type is rejected without touching the conn"
    (let [conn         (common-db/create-conn)
          datascript   {:conn conn}
          http-session (add-account+session! conn "author-uid" "a@example.com" "Author")
          event        (make-atomic-op-event {:op/type :not-a-real-op :op/atomic? true})
          result       (web.datascript/atomic-op-handler datascript (op-log-helpers/new-op-log) in-memory-config *secure-store*
                                                         nil http-session event)]
      (try
        (is (= :rejected (:event/status result)))
        (is (= :not-a-real-op (get-in result [:reject/data :unsuported-type])))
        (is (= (:event/id event) (:event/id result)))
        (finally
          (clients/remove-client! "author-uid"))))))


(deftest atomic-op-handler-rejects-ops-with-no-resolvable-session
  (testing "no http-session, or one pointing at a non-existent/inactive account,
            is rejected outright - never falls back to trusting anything
            client-supplied or cached"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          op         (atomic-graph-ops/make-page-new-op "Test Page")]
      (testing "nil session"
        (let [result (web.datascript/atomic-op-handler datascript (op-log-helpers/new-op-log) in-memory-config *secure-store*
                                                       nil nil (make-atomic-op-event op))]
          (is (= :rejected (:event/status result)))
          (is (= :not-authenticated (get-in result [:reject/data :auth-error])))))
      (testing "session naming an account that doesn't exist"
        (let [result (web.datascript/atomic-op-handler datascript (op-log-helpers/new-op-log) in-memory-config *secure-store*
                                                       nil {:user/uid "no-such-uid"}
                                                       (make-atomic-op-event op))]
          (is (= :rejected (:event/status result)))
          (is (= :not-authenticated (get-in result [:reject/data :auth-error])))))
      (is (nil? (common-db/e-by-av @conn :node/title "Test Page"))
          "the rejected op never touched the conn"))))


(deftest atomic-op-handler-never-trusts-the-mutable-session-cache-for-identity
  (testing "even if clients/clients' cached session disagrees with the live
            http-session (as :presence/update could previously force, before
            it was field-whitelisted - see presence.clj), the *http-session*
            resolution wins: the durably-stamped :event/user is always the
            live one, never the cache's"
    (let [conn         (common-db/create-conn)
          datascript   {:conn conn}
          channel      :fake-channel
          real-uid     "real-uid"
          http-session (add-account+session! conn real-uid "real@example.com" "Real")]
      (try
        ;; Simulate a cache that disagrees with the live session - e.g. a stale
        ;; or (pre-whitelist) forged entry naming a different account entirely.
        (swap! clients/clients assoc channel {:username "Someone Else" :user/uid "someone-else-uid" :user/role :member})
        (let [op         (atomic-graph-ops/make-page-new-op "Cache Disagreement Page")
              event      (make-atomic-op-event op)
              result     (web.datascript/atomic-op-handler datascript (op-log-helpers/new-op-log) in-memory-config *secure-store*
                                                           channel http-session event)
              page-eid   (common-db/e-by-av @conn :node/title "Cache Disagreement Page")
              event-eid  (:db/id (:block/create (d/entity @conn page-eid)))
              linked-uid (:event/user (d/entity @conn event-eid))]
          (is (= :accepted (:event/status result)))
          (is (= real-uid linked-uid)
              "stamped identity comes from the live http-session resolution, not the cache"))
        (finally
          ;; Two distinct client entries were registered here, under two
          ;; distinct keys - add-account+session! under real-uid, the
          ;; manual "stale cache" simulation under channel - both must be
          ;; cleaned up, or the leaked entry breaks clients/broadcast! for
          ;; any later test in the same JVM process/test run (see the
          ;; identical bug just fixed above).
          (clients/remove-client! channel)
          (clients/remove-client! real-uid))))))


(deftest atomic-op-handler-stamps-the-connections-own-account-identity
  (testing "the op's resulting event is durably linked (:event/user) to the real
            account behind the http-session - never anything client-supplied,
            always the server's own live record of who this connection is"
    (let [conn         (common-db/create-conn)
          datascript   {:conn conn}
          op           (atomic-graph-ops/make-page-new-op "Test Page")
          event        (make-atomic-op-event op)
          channel      :fake-channel
          user-uid     "some-user-uid"
          http-session (add-account+session! conn user-uid "u@example.com" "Real Name")]
      (try
        (let [result   (web.datascript/atomic-op-handler datascript (op-log-helpers/new-op-log) in-memory-config *secure-store*
                                                         channel http-session event)
              page-eid (common-db/e-by-av @conn :node/title "Test Page")
              event-eid (:db/id (:block/create (d/entity @conn page-eid)))
              linked-uid (:event/user (d/entity @conn event-eid))]
          (is (= :accepted (:event/status result)))
          (is (= user-uid linked-uid)))
        (finally
          ;; add-account+session! registers the client under user-uid, not
          ;; channel (channel is only :fake-channel, the value passed as
          ;; atomic-op-handler's own channel argument here, never itself
          ;; added to clients/clients by this test) - removing the wrong
          ;; key left user-uid ("some-user-uid") permanently registered in
          ;; the shared, process-wide clients/clients atom for the rest of
          ;; the JVM process, breaking clients/broadcast! (iterates every
          ;; registered "channel" and calls http-kit's send! on it) for
          ;; any later test, in any namespace, that broadcasts a real
          ;; event in the same test run.
          (clients/remove-client! user-uid))))))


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
        (let [alice-session (add-account+session! conn "alice-uid" "alice@example.com" "Alice")
              bob-session   (add-account+session! conn "bob-uid" "bob@example.com" "Bob")]
          (dispatch! datascript "alice-uid" alice-session (atomic-graph-ops/make-page-new-op "Thread Page"))
          (dispatch! datascript "alice-uid" alice-session (graph-ops/build-block-new-op @conn parent-uid
                                                                                        {:relation :last :page/title "Thread Page"}))
          ;; Alice authors both an ordinary block and a comment block.
          (dispatch! datascript "alice-uid" alice-session (graph-ops/build-block-new-op @conn ordinary-uid
                                                                                        {:relation :first :block/uid parent-uid}))
          (let [result (dispatch! datascript "alice-uid" alice-session (new-comment-op @conn comment-uid parent-uid))]
            (is (= :accepted (:event/status result)) "comment creation itself is unrestricted"))

          (testing "Bob can freely edit Alice's ordinary block - this check is comment-specific"
            (is (= :accepted (:event/status (dispatch! datascript "bob-uid" bob-session
                                                       (graph-ops/build-block-save-op @conn ordinary-uid "edited by bob"))))))

          (testing "Bob cannot edit Alice's comment"
            (let [result (dispatch! datascript "bob-uid" bob-session (graph-ops/build-block-save-op @conn comment-uid "hijacked"))]
              (is (= :rejected (:event/status result)))
              (is (= :not-authorized (get-in result [:reject/data :auth-error])))
              (is (= "hello" (:block/string (d/entity @conn [:block/uid comment-uid])))
                  "the comment's content is untouched")))

          (testing "Bob cannot remove Alice's comment"
            (let [result (dispatch! datascript "bob-uid" bob-session (graph-ops/build-block-remove-op @conn comment-uid))]
              (is (= :rejected (:event/status result)))
              (is (some? (d/entity @conn [:block/uid comment-uid])) "the comment still exists")))

          (testing "Alice can edit her own comment"
            (is (= :accepted (:event/status (dispatch! datascript "alice-uid" alice-session
                                                       (graph-ops/build-block-save-op @conn comment-uid "edited by alice"))))))

          (testing "Alice can remove her own comment"
            (is (= :accepted (:event/status (dispatch! datascript "alice-uid" alice-session
                                                       (graph-ops/build-block-remove-op @conn comment-uid)))))))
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
        (let [carol-session (add-account+session! conn "carol-uid" "carol@example.com" "Carol")]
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
          (let [result (dispatch! datascript "carol-uid" carol-session (graph-ops/build-block-save-op @conn comment-uid "now attributed"))]
            (is (= :accepted (:event/status result)))))
        (finally
          (clients/remove-client! "carol-uid"))))))


(deftest exec!-rejects-rest-shaped-writes-against-another-users-comment
  (testing "exec! itself enforces authorized?. A REST-shaped write (event built
            directly, :event/user-uid stamped the way graph-api/submit-op! (the
            /api/v1/ops write path) does, never routed through atomic-op-handler at
            all) against someone else's comment is rejected exactly like the WS
            path already was."
    (let [conn        (common-db/create-conn)
          datascript  {:conn conn}
          parent-uid  (common.utils/gen-block-uid)
          comment-uid (common.utils/gen-block-uid)]
      (try
        (let [alice-session (add-account+session! conn "alice-uid" "alice@example.com" "Alice")
              _             (add-account+session! conn "bob-uid" "bob@example.com" "Bob")]
          (dispatch! datascript "alice-uid" alice-session (atomic-graph-ops/make-page-new-op "REST Thread Page"))
          (dispatch! datascript "alice-uid" alice-session (graph-ops/build-block-new-op @conn parent-uid
                                                                                        {:relation :last :page/title "REST Thread Page"}))
          (dispatch! datascript "alice-uid" alice-session (new-comment-op @conn comment-uid parent-uid))

          (let [rest-evt (-> (graph-ops/build-block-save-op @conn comment-uid "hijacked via rest")
                             common-events/build-atomic-event
                             (common-events/add-user-uid "bob-uid"))
                result   (web.datascript/exec! datascript (op-log-helpers/new-op-log) in-memory-config rest-evt)]
            (is (= :rejected (:event/status result)))
            (is (= "hello" (:block/string (d/entity @conn [:block/uid comment-uid])))
                "the comment's content is untouched")))
        (finally
          (clients/remove-client! "alice-uid")
          (clients/remove-client! "bob-uid"))))))


(deftest authorized?-checks-ops-nested-inside-a-composite-not-just-the-top-level
  (testing "a :block/save targeting someone else's comment, wrapped inside a
            :composite/consequence alongside an unrelated sibling op (the same
            shape graph-ops/build-block-save-op itself produces whenever new text
            introduces a [[page link]] to a not-yet-existing page), is still
            rejected: authorized? flattens via graph-ops/extract-atomics and
            checks every atomic op inside, not just a possible bare top-level one"
    (let [conn        (common-db/create-conn)
          datascript  {:conn conn}
          parent-uid  (common.utils/gen-block-uid)
          comment-uid (common.utils/gen-block-uid)]
      (try
        (let [alice-session (add-account+session! conn "alice-uid" "alice@example.com" "Alice")
              bob-session   (add-account+session! conn "bob-uid" "bob@example.com" "Bob")]
          (dispatch! datascript "alice-uid" alice-session (atomic-graph-ops/make-page-new-op "Composite Thread Page"))
          (dispatch! datascript "alice-uid" alice-session (graph-ops/build-block-new-op @conn parent-uid
                                                                                        {:relation :last :page/title "Composite Thread Page"}))
          (dispatch! datascript "alice-uid" alice-session (new-comment-op @conn comment-uid parent-uid))

          (let [hijack-op (graph-ops/build-block-save-op @conn comment-uid "hijacked via composite")
                composite (composite-ops/make-consequence-op
                            {:op/type :page/new}
                            [(atomic-graph-ops/make-page-new-op "Incidental New Page")
                             hijack-op])
                result    (dispatch! datascript "bob-uid" bob-session composite)]
            (is (= :rejected (:event/status result)))
            (is (= "hello" (:block/string (d/entity @conn [:block/uid comment-uid])))
                "the comment's content is untouched")
            (is (nil? (common-db/e-by-av @conn :node/title "Incidental New Page"))
                "the whole composite is rejected atomically - the benign sibling op doesn't partially apply either")))
        (finally
          (clients/remove-client! "alice-uid")
          (clients/remove-client! "bob-uid"))))))


(defn- reaction-toggle-op
  "Mirrors events.cljs's :graph/update-in handler exactly (graph-ops/build-path
  for the property path, then the leaf op) - the actual mechanism
  athens.features.reactions.core relies on, not a hand-rolled op shape."
  [db target-uid emoji claimed-uid leaf-op-fn]
  (let [[leaf-uid path-ops] (graph-ops/build-path db target-uid [":reactions" emoji claimed-uid])]
    (composite-ops/make-consequence-op {:op/type :graph/update-in}
                                       (into path-ops (leaf-op-fn db leaf-uid)))))


(deftest authorized?-rejects-a-reaction-claiming-a-different-users-uid
  (testing "reaction-authorized? (wired into authorized? via atomic-op-authorized?)
            recognizes the [\":reactions\" emoji user-id] property-path shape and
            compares the claimed user-id (leaf's own property key) against the
            sender - both directions, since the leaf doesn't exist in db yet at
            check time for an add (claimed id has to be read from the sibling
            :block/new op build-path emits), but does for a remove"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          target-uid (common.utils/gen-block-uid)]
      (try
        (let [alice-session (add-account+session! conn "alice-uid" "alice@example.com" "Alice")
              bob-session   (add-account+session! conn "bob-uid" "bob@example.com" "Bob")]
          (dispatch! datascript "alice-uid" alice-session (atomic-graph-ops/make-page-new-op "Reaction Target Page"))
          (dispatch! datascript "alice-uid" alice-session (graph-ops/build-block-new-op @conn target-uid
                                                                                        {:relation :last :page/title "Reaction Target Page"}))

          (testing "Bob adding a reaction that claims to be Alice's is rejected"
            (let [add-op (reaction-toggle-op @conn [:block/uid target-uid] "👍" "alice-uid"
                                             (fn [db leaf-uid] [(graph-ops/build-block-save-op db leaf-uid "")]))
                  result (dispatch! datascript "bob-uid" bob-session add-op)]
              (is (= :rejected (:event/status result)))
              (is (empty? (common-db/get-property-uids @conn [:block/uid target-uid]))
                  "nothing was created - the whole composite is rejected atomically")))

          (testing "Bob adding his own, honestly-claimed reaction is accepted"
            (let [add-op (reaction-toggle-op @conn [:block/uid target-uid] "👍" "bob-uid"
                                             (fn [db leaf-uid] [(graph-ops/build-block-save-op db leaf-uid "")]))
                  result (dispatch! datascript "bob-uid" bob-session add-op)]
              (is (= :accepted (:event/status result)))))

          (testing "Bob removing his own reaction is accepted"
            (let [leaf-uid (graph-ops/get-path @conn [:block/uid target-uid] [":reactions" "👍" "bob-uid"])
                  result   (dispatch! datascript "bob-uid" bob-session (graph-ops/build-block-remove-op @conn leaf-uid))]
              (is (= :accepted (:event/status result)))))

          (testing "Alice adding her own reaction, then Bob removing it by uid, is rejected"
            (let [add-op (reaction-toggle-op @conn [:block/uid target-uid] "👍" "alice-uid"
                                             (fn [db leaf-uid] [(graph-ops/build-block-save-op db leaf-uid "")]))
                  _       (dispatch! datascript "alice-uid" alice-session add-op)
                  leaf-uid (graph-ops/get-path @conn [:block/uid target-uid] [":reactions" "👍" "alice-uid"])
                  result   (dispatch! datascript "bob-uid" bob-session (graph-ops/build-block-remove-op @conn leaf-uid))]
              (is (= :rejected (:event/status result)))
              (is (some? (d/entity @conn [:block/uid leaf-uid])) "Alice's reaction still exists"))))
        (finally
          (clients/remove-client! "alice-uid")
          (clients/remove-client! "bob-uid"))))))


(deftest resolve-event-tx-stores-a-scalar-user-uid
  (let [conn (common-db/create-conn)
        [tx ref] (atomic-resolver/resolve-event-tx
                   {:event/id          (random-uuid)
                    :event/create-time (System/currentTimeMillis)
                    :event/user-uid    "acct-1"})]
    (d/transact! conn tx)
    (is (= "acct-1" (:event/user (d/entity @conn ref))))
    (is (empty? (d/q '[:find ?e :where [?e :user/uid _]] @conn)))))


(defn- seeded-conn
  []
  (let [conn (common-db/create-conn)]
    (doseq [op [(atomic-graph-ops/make-page-new-op "Page")
                (atomic-graph-ops/make-block-new-op "b1" {:page/title "Page" :relation :first})
                (atomic-graph-ops/make-block-save-op "b1" "original")]]
      (atomic-resolver/resolve-transact! conn (common-events/build-atomic-event op)))
    conn))


(defn- block-string
  [conn uid]
  (:block/string (d/entity @conn [:block/uid uid])))


(defn- exec-logged!
  "Runs exec! with a log of its own, calling before-append! first. Returns the
  response status and the logged ids."
  [conn event before-append!]
  (let [log     (:connection (op-log-helpers/new-op-log))
        append! op-log/append!]
    (with-redefs [op-log/append! (fn [log id event changes]
                                   (before-append!)
                                   (append! log id event changes))]
      {:status (:event/status (web.datascript/exec! {:conn conn} {:connection log} {} event))
       :logged (into [] (map :id) (op-log/entries log 0))})))


(deftest accepted-op-is-logged-once-and-applied
  (let [conn  (seeded-conn)
        event (common-events/build-atomic-event (atomic-graph-ops/make-block-save-op "b1" "edited"))]
    (is (= {:status :accepted :logged [(:event/id event)]}
           (exec-logged! conn event (constantly nil))))
    (is (= "edited" (block-string conn "b1")))))


(deftest a-new-page-that-would-rename-another-is-refused
  (let [conn  (seeded-conn)
        day   "March 13, 2021"
        event common-events/build-atomic-event]
    (atomic-resolver/resolve-transact! conn (event (atomic-graph-ops/make-page-new-op day)))
    (atomic-resolver/resolve-transact! conn (event (atomic-graph-ops/make-page-rename-op day "Renamed day")))
    (let [db-before @conn]
      (is (= {:status :rejected :logged []}
             (exec-logged! conn (event (atomic-graph-ops/make-page-new-op day)) (constantly nil))))
      (is (= db-before @conn)))))


(deftest event-that-arrives-twice-is-applied-once
  (let [conn   (seeded-conn)
        op-log (op-log-helpers/new-op-log)
        exec!  #(:event/status (web.datascript/exec! {:conn conn} op-log {} %))
        first-edit  (common-events/build-atomic-event (atomic-graph-ops/make-block-save-op "b1" "first"))
        second-edit (common-events/build-atomic-event (atomic-graph-ops/make-block-save-op "b1" "second"))]
    (is (= [:accepted :accepted :accepted] (mapv exec! [first-edit second-edit first-edit])))
    (is (= "second" (block-string conn "b1")) "the first edit does not come back over the second")
    (is (= [first-edit second-edit] (op-log-helpers/events op-log)))))


(defn- type-of
  "What `f` throws."
  [f]
  (try
    (f)
    (catch clojure.lang.ExceptionInfo ex
      (:type (ex-data ex)))))


(deftest an-event-is-not-lost-when-its-append-got-no-answer
  (let [conn    (common-db/create-conn)
        op-log  (op-log-helpers/new-op-log)
        event   #(common-events/build-atomic-event %)
        page    #(event (atomic-graph-ops/make-page-new-op %))
        exec!   #(web.datascript/exec! {:conn conn} op-log {} %)
        gone    (ex-info "Fluree did not answer" {:type :fluree/unanswered})
        update! fluree/update!
        ;; Stored, but not answered.
        lost    (fn [event]
                  (with-redefs [fluree/update! (fn [connection sparql]
                                                 (update! connection sparql)
                                                 (throw gone))]
                    (type-of #(exec! event))))
        there?  #(some? (common-db/e-by-av @conn :node/title %))
        sent    (atom [])]
    (with-redefs [clients/broadcast! (fn [_ event] (swap! sent conj (:seq (:event/args event))))]
      (testing "sent again it is found"
        (let [a (page "A")]
          (is (= :fluree/unanswered (lost a)))
          (is (= [:accepted 1] ((juxt :event/status :event/seq) (exec! a)))))
        (is (there? "A")))
      (testing "nobody is told that it is not saved, also when Fluree stays away"
        (let [b (page "B")]
          (is (= :fluree/unanswered (lost b)))
          (with-redefs [fluree/select (fn [& _] (throw gone))]
            (is (= :fluree/unanswered (type-of #(exec! b))))))
        (is (not (there? "B")))
        (is (= [1 2] ((juxt op-log/position op-log/last-seq) (:connection op-log)))))
      (testing "until the next event, which already sees it"
        (is (= :accepted (:event/status (exec! (event (atomic-graph-ops/make-page-rename-op "B" "C"))))))
        (is (there? "C")))
      (is (= [1 2 3] @sent) "everyone is told of each, once and in order"))
    (is (= {:only-in-graph 0 :only-in-ledger 0} (replay/differences (:connection op-log) @conn)))))


(deftest an-event-waits-while-fluree-has-another-log
  (let [conn   (common-db/create-conn)
        op-log (op-log-helpers/new-op-log)
        log    (:connection op-log)
        page   #(common-events/build-atomic-event (atomic-graph-ops/make-page-new-op %))
        exec!  #(web.datascript/exec! {:conn conn} op-log {} %)
        put!   (fn [sparql] (fluree/update! log sparql))]
    (run! (comp exec! page) ["A" "B"])
    (testing "one that is behind the graph"
      (put! "DELETE DATA { <urn:athens-log:log> <urn:athens-log:last> 2 }; INSERT DATA { <urn:athens-log:log> <urn:athens-log:last> 1 }")
      (is (= :fluree/unanswered (type-of #(exec! (page "C"))) (type-of #(op-log/last-seq log)))))
    (testing "one that is empty"
      (fluree/drop-ledger! log)
      (fluree/create-ledger! log)
      (is (= :fluree/unanswered (type-of #(exec! (page "C"))) (type-of #(op-log/last-seq log)))))
    (is (= 2 (op-log/position log)))))


(deftest an-event-that-others-are-always-ahead-of-is-not-rejected
  (with-redefs [op-log/append! (fn [& _] (throw (ex-info "The log has gone on" {:type :op-log/conflict})))]
    (is (= :fluree/unanswered
           (type-of #(web.datascript/exec! {:conn (common-db/create-conn)} (op-log-helpers/new-op-log) {}
                                           (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "A"))))))))


(deftest a-page-can-have-more-than-1000-blocks
  (let [conn     (common-db/create-conn)
        resolve! #(reset! conn (:db-after (common-db/with-upkeep @conn %)))
        blocks   #(common-db/get-children-uids @conn [:node/title "Long"])]
    (resolve! [{:node/title "Long" :block/uid "long"
                :block/children (mapv #(hash-map :block/uid (str "b" %) :block/string "[[Long]]" :block/order (format "a%04d" (inc %))) (range 1500))}])
    (testing "they keep their order"
      (is (= (map #(str "b" %) (range 1500)) (blocks)))
      (let [event (common-events/build-atomic-event (atomic-graph-ops/make-block-new-op "new" {:page/title "Long" :relation :first}))]
        (d/reset-conn! conn (:db (atomic-resolver/apply-event @conn event)))
        (is (= (cons "new" (map #(str "b" %) (range 1500))) (blocks)))
        (is (= 1501 (count (d/q '[:find ?o :where [_ :block/order ?o]] @conn))) "each has its own place")))
    (testing "and all follow the page"
      (is (= 1500 (count (common-db/get-linked-refs-by-page-title @conn "Long"))))
      (d/reset-conn! conn (:db (atomic-resolver/apply-event @conn (common-events/build-atomic-event (atomic-graph-ops/make-page-remove-op "Long")))))
      (is (empty? (d/q '[:find ?u :where [_ :block/order ?o] [_ :block/uid ?u]] @conn))))))


(deftest a-large-page-is-removed-whole
  (doseq [[blocks children] [[5000 0] [900 5]]]
    (testing (str blocks " blocks with " children " in each")
      (let [block (fn block
                    [uid held]
                    {:block/uid uid :block/string "" :block/open true :block/order "a0"
                     :block/children (mapv #(block (str uid "-" %) 0) (range held))})
            db    (d/db-with @(common-db/create-conn)
                             [{:node/title "Large" :block/uid "large"
                               :block/children (mapv #(block (str "b" %) children) (range blocks))}])
            event (common-events/build-atomic-event (atomic-graph-ops/make-page-remove-op "Large"))]
        (is (empty? (d/datoms (:db (atomic-resolver/apply-event db event)) :aevt :block/uid)))))))


(deftest an-event-too-deep-to-apply-is-answered
  (with-redefs [common-db/with-upkeep (fn deeper [db tx] (inc (deeper db tx)))]
    (let [event (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "A"))]
      (is (= :rejected (:event/status (web.datascript/exec! {:conn (common-db/create-conn)} (op-log-helpers/new-op-log) {} event)))))))


(deftest failing-composite-op-leaves-graph-and-log-untouched
  (let [conn      (seeded-conn)
        db-before @conn
        event     (common-events/build-atomic-event
                    (composite-ops/make-consequence-op
                      {:op/type :test/composite}
                      [(atomic-graph-ops/make-block-save-op "b1" "half applied")
                       (atomic-graph-ops/make-block-new-op "b2" {:block/uid "missing" :relation :first})]))]
    (is (= {:status :rejected :logged []}
           (exec-logged! conn event (constantly nil))))
    (is (= "original" (block-string conn "b1")))
    (is (= db-before @conn))))


(deftest an-edit-that-is-certainly-not-saved-is-rejected
  (testing "Fluree will never take it"
    (let [op-log (op-log-helpers/new-op-log)
          event  (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "P"))]
      (with-redefs [fluree/update! (fn [& _] (throw (ex-info "This change is too large" {:type :fluree/too-large})))]
        (is (= [:rejected "This change is too large"]
               ((juxt :event/status :reject/reason)
                (web.datascript/exec! {:conn (common-db/create-conn)} op-log {} event))))))))


(deftest a-made-up-event-cannot-harm-the-server
  (let [conn   (seeded-conn)
        op-log (op-log-helpers/new-op-log)
        answer #(deref (future (web.datascript/exec! {:conn conn} op-log {} %)) 10000 :stuck)
        event  common-events/build-atomic-event
        under  #(atomic-graph-ops/make-block-new-op %1 {:block/uid %2 :relation {:page/title "key"}})
        page   (event (atomic-graph-ops/make-page-new-op "P"))]
    (testing "with blocks that are under themselves"
      (doseq [op [(under "x" "x")
                  (composite-ops/make-consequence-op {:op/type :test/composite} [(under "x" "y") (under "y" "x")])]]
        (is (= [:rejected :block-under-itself]
               ((juxt :event/status (comp :type :reject/data)) (answer (event op)))))))
    (testing "with something in it that cannot be read back"
      (doseq [odd [(keyword "a b") (keyword "a)b") (symbol "a b") (java.net.URI. "http://a") ##NaN]]
        (is (= [:rejected :op-log/unreadable]
               ((juxt :event/status (comp :type :reject/data)) (answer (assoc page :odd odd)))))))
    (is (= :accepted (:event/status (answer page))))
    (is (= [page] (op-log-helpers/events op-log)))))


(deftest a-change-that-others-could-not-receive-is-refused
  (let [op-log (op-log-helpers/new-op-log)
        exec!  #(web.datascript/exec! {:conn (common-db/create-conn)} op-log {} (common-events/build-atomic-event %))
        deep   (nth (iterate (fn [x] {:op/trigger x}) {}) 1100)]
    (doseq [[what op] {"over 1 MB"      (atomic-graph-ops/make-page-new-op (apply str (repeat 1100000 "x")))
                       "nested too deep" (assoc (atomic-graph-ops/make-page-new-op "P") :op/trigger deep)}]
      (is (= [:rejected :too-large] ((juxt :event/status (comp :type :reject/data)) (exec! op))) what))
    (is (empty? (op-log-helpers/events op-log)))))


(deftest op-that-cannot-be-logged-is-not-applied
  (testing "the graph never gets ahead of the durable log"
    (let [conn  (seeded-conn)
          event (common-events/build-atomic-event (atomic-graph-ops/make-block-save-op "b1" "unlogged"))]
      (is (= {:status :rejected :logged []}
             (exec-logged! conn event #(throw (ex-info "log unavailable" {})))))
      (is (= "original" (block-string conn "b1"))))))


(deftest edits-to-a-deleted-block-are-refused-and-do-not-recreate-it
  (testing "one client deletes a block while another is still editing it"
    (doseq [late-op [(atomic-graph-ops/make-block-save-op "b1" "typed after the delete")
                     (atomic-graph-ops/make-block-open-op "b1" false)
                     (atomic-graph-ops/make-block-move-op "b1" {:page/title "Page" :relation :last})]]
      (testing (:op/type late-op)
        (let [conn   (seeded-conn)
              delete (common-events/build-atomic-event (atomic-graph-ops/make-block-remove-op "b1"))
              late   (common-events/build-atomic-event late-op)]
          (is (= :accepted (:status (exec-logged! conn delete (constantly nil)))))
          (is (= {:status :rejected :logged []}
                 (exec-logged! conn late (constantly nil))))
          (is (nil? (d/entity @conn [:block/uid "b1"]))))))))


(deftest a-comment-cannot-be-taken-over-through-its-properties
  (let [conn        (common-db/create-conn)
        datascript  {:conn conn}
        parent-uid  (common.utils/gen-block-uid)
        comment-uid (common.utils/gen-block-uid)
        alice       (add-account+session! conn "alice-uid" "alice@example.com" "Alice")
        bob         (add-account+session! conn "bob-uid" "bob@example.com" "Bob")
        do!         (fn [uid session op] (:event/status (dispatch! datascript uid session op)))
        as-alice    (partial do! "alice-uid" alice)
        as-bob      (partial do! "bob-uid" bob)
        new-op      atomic-graph-ops/make-block-new-op]
    (as-alice (atomic-graph-ops/make-page-new-op "Thread"))
    (as-alice (graph-ops/build-block-new-op @conn parent-uid {:relation :last :page/title "Thread"}))
    (is (= :accepted (as-alice (new-comment-op @conn comment-uid parent-uid))))
    (let [type-uid (->> (d/entity @conn [:block/uid comment-uid]) :block/_property-of first :block/uid)]
      (is (string? type-uid))
      (testing "someone else cannot turn it into an ordinary block first"
        (is (= :rejected (as-bob (atomic-graph-ops/make-block-save-op type-uid "x"))))
        (is (= :rejected (as-bob (atomic-graph-ops/make-block-remove-op type-uid))))
        (is (= :rejected (as-bob (atomic-graph-ops/make-block-move-op type-uid {:block/uid parent-uid :relation :last}))))
        (is (= :rejected (as-bob (new-op (common.utils/gen-block-uid) {:block/uid comment-uid :relation {:page/title ":other"}})))))
      (testing "nor move it, nor rename the page its type refers to"
        (is (= :rejected (as-bob (atomic-graph-ops/make-block-move-op comment-uid {:page/title "Thread" :relation :last}))))
        (is (= :rejected (as-bob (atomic-graph-ops/make-page-rename-op "athens/comment" "mine")))))
      (testing "reactions: in one's own name only, also by creating or moving the block alone"
        (let [[reactions emoji] (repeatedly common.utils/gen-block-uid)
              leaf              #(new-op (common.utils/gen-block-uid) {:block/uid emoji :relation {:page/title %}})]
          (doseq [title [":reactions" ":+1:" "bob-uid" "alice-uid"]]
            (as-alice (atomic-graph-ops/make-page-new-op title)))
          (is (= :accepted (as-bob (new-op reactions {:block/uid comment-uid :relation {:page/title ":reactions"}}))))
          (is (= :accepted (as-bob (new-op emoji {:block/uid reactions :relation {:page/title ":+1:"}}))))
          (is (= :rejected (as-bob (leaf "alice-uid"))))
          (is (= :accepted (as-bob (leaf "bob-uid"))))
          (is (= :rejected (as-alice (atomic-graph-ops/make-block-move-op emoji {:block/uid parent-uid :relation :last}))))))
      (testing "anyone may answer beneath it, and its author may still change it"
        (is (= :accepted (as-bob (new-op (common.utils/gen-block-uid) {:block/uid comment-uid :relation :last}))))
        (is (= :accepted (as-alice (graph-ops/build-block-save-op @conn comment-uid "edited"))))
        (is (= :accepted (as-alice (atomic-graph-ops/make-block-remove-op type-uid))))))))


(deftest an-unexpected-failure-is-answered
  (let [conn       (common-db/create-conn)
        datascript {:conn conn}
        session    (add-account+session! conn "author-uid" "a@example.com" "Author")
        new-page!  #(dispatch! datascript "author-uid" session (atomic-graph-ops/make-page-new-op %))]
    (testing "before the event is applied: as a rejection that says nothing about the cause"
      (with-redefs [atomic-resolver/apply-event (fn [& _] (throw (IllegalStateException. "secret detail")))]
        (let [result (new-page! "Lost")]
          (is (= :rejected (:event/status result)))
          (is (not (re-find #"secret detail" (pr-str result))))))
      (is (nil? (d/entity @conn [:node/title "Lost"]))))
    (testing "after it is applied: as accepted, because it was"
      (with-redefs [clients/broadcast! (fn [_ _] (throw (ex-info "broken" {})))]
        (is (= :accepted (:event/status (new-page! "Kept")))))
      (is (some? (d/entity @conn [:node/title "Kept"]))))))
