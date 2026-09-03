(ns athens.views.notifications.core-test
  "Coverage for the invariants build-notification-ops enforces.

  These are worth unit-testing precisely because they were previously
  spread across call sites (or absent): the feature flag gated only the
  bell UI while notifications kept being written, self-suppression was
  two ad-hoc not= checks in different namespaces, and there was no
  de-duplication at all - so a block containing a mention produced a
  fresh notification on every debounced autosave for as long as you kept
  typing in it. Routing every creation through one function is what makes
  them assertable in one place."
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events.fixture      :as fixture]
    [athens.common-events.graph.ops    :as graph-ops]
    [athens.notifications.registry     :as registry]
    [athens.views.notifications.core   :as notifications]
    [clojure.test                      :as t]))


(t/use-fixtures :each (partial fixture/integration-test-fixture []))


(def content
  [{:page/title "Notes"
    :block/children
    [{:block/uid "trigger-uid" :block/string "hey [[@bob]] look at this"}
     {:block/uid "other-uid"   :block/string "a second block mentioning [[@bob]]"}]}])


(defn- app-db
  ([] (app-db true))
  ([notifications-on?]
   {:auth/instance-features {:notifications notifications-on?}
    :auth/current-user      {:user/display-name "alice"}}))


(defn- build!
  "Builds and applies notification ops, returning how many were produced."
  [& {:keys [app-db* recipients trigger-uid type]
      :or   {recipients ["[[@bob]]"] trigger-uid "trigger-uid" type :mention}}]
  (let [ops (notifications/build-notification-ops
              {:db          @@fixture/connection
               :app-db      (or app-db* (app-db))
               :type        type
               :actor       "alice"
               :recipients  recipients
               :trigger-uid trigger-uid
               :parent-uid  trigger-uid
               :body        "hey [[@bob]] look at this"})]
    (doseq [op ops]
      (fixture/op-resolve-transact! op))
    (count ops)))


(defn- inbox-notifications
  [at-username]
  (let [db        @@fixture/connection
        inbox-uid (notifications/get-inbox-uid-for-user db at-username)]
    (when inbox-uid
      (:block/children (common-db/get-block-document db [:block/uid inbox-uid])))))


(t/deftest feature-flag-gates-creation-not-just-the-bell-test
  (fixture/setup! content)
  (t/is (zero? (build! :app-db* (app-db false))))
  ;; No page, no inbox, nothing written at all - the flag being off has
  ;; to mean notifications aren't created, not merely that the popover
  ;; is hidden while they silently pile up in every recipient's inbox.
  (t/is (nil? (notifications/get-inbox-uid-for-user @@fixture/connection "@bob"))))


(t/deftest never-notifies-you-about-your-own-action-test
  (fixture/setup! content)
  (t/is (zero? (build! :recipients ["[[@alice]]"])))
  (t/is (nil? (notifications/get-inbox-uid-for-user @@fixture/connection "@alice")))
  ;; The actor is read from the authenticated account, so it holds even
  ;; when a caller passes the recipient in a different shape.
  (t/is (zero? (build! :recipients ["alice"]))))


(t/deftest notifies-a-real-recipient-once-test
  (fixture/setup! content)
  (t/is (= 1 (build!)))
  (t/is (= 1 (count (inbox-notifications "@bob")))))


(t/deftest repeat-trigger-does-not-create-a-duplicate-test
  (fixture/setup! content)
  (build!)
  ;; Same block saved again - what the debounced autosave does on every
  ;; idle pause while you keep typing.
  (t/is (zero? (build!)))
  (t/is (zero? (build!)))
  (t/is (= 1 (count (inbox-notifications "@bob")))))


(t/deftest a-different-trigger-block-still-notifies-test
  (fixture/setup! content)
  (build!)
  ;; De-duplication is per-event, not a blanket rate limit: a mention in
  ;; a genuinely different block is a genuinely different event.
  (t/is (= 1 (build! :trigger-uid "other-uid")))
  (t/is (= 2 (count (inbox-notifications "@bob")))))


(t/deftest archiving-allows-a-later-occurrence-to-notify-again-test
  (fixture/setup! content)
  (build!)
  (let [notification-uid (-> (inbox-notifications "@bob") first :block/uid)
        archived-prop    (-> (common-db/get-block-property-document
                               @@fixture/connection [:block/uid notification-uid])
                             (get "athens/notification/is-archived"))]
    (fixture/op-resolve-transact!
      (graph-ops/build-block-save-op @@fixture/connection (:block/uid archived-prop) "true"))
    ;; Archiving is the user saying they're done with that event, so the
    ;; same trigger is allowed to reach them again afterwards.
    (t/is (= 1 (build!)))
    (t/is (= 2 (count (inbox-notifications "@bob"))))))


(t/deftest derived-types-are-never-written-test
  (fixture/setup! content)
  ;; Due reminders are computed live from (my tasks, today) and have no
  ;; stored form at all, so asking for one produces nothing.
  (t/is (zero? (build! :type :due)))
  (t/is (nil? (notifications/get-inbox-uid-for-user @@fixture/connection "@bob"))))


(t/deftest record-round-trips-the-stored-notification-test
  (fixture/setup! content)
  (build!)
  (let [db     @@fixture/connection
        record (notifications/notification->record
                 db
                 (common-db/get-block-document
                   db [:block/uid (-> (inbox-notifications "@bob") first :block/uid)]))]
    (t/is (= :mention (:type record)))
    (t/is (false? (:unknown-type? record)))
    ;; Booleans come back as real booleans, not the "true"/"false"
    ;; strings they're stored as.
    (t/is (false? (:read? record)))
    (t/is (false? (:archived? record)))
    (t/is (= "alice" (:author record)))
    (t/is (= "hey [[@bob]] look at this" (:body record)))
    (t/is (= "trigger-uid" (:trigger-uid record)))
    (t/is (false? (:deleted? record)))))


(t/deftest record-reports-a-deleted-trigger-rather-than-blanking-test
  (fixture/setup! content)
  (build!)
  (let [notification-uid (-> (inbox-notifications "@bob") first :block/uid)]
    (fixture/op-resolve-transact!
      (graph-ops/build-block-remove-op @@fixture/connection "trigger-uid"))
    (let [db     @@fixture/connection
          record (notifications/notification->record
                   db (common-db/get-block-document db [:block/uid notification-uid]))]
      ;; The body is a snapshot, so it survives the trigger's deletion
      ;; instead of silently rendering as empty text...
      (t/is (= "hey [[@bob]] look at this" (:body record)))
      ;; ...and the fact that there's nowhere left to navigate to is
      ;; surfaced explicitly.
      (t/is (true? (:deleted? record))))))


(t/deftest registry-round-trip-test
  (t/is (= "[[athens/notification/type/mention]]" (registry/->stored :mention)))
  (t/is (= :mention (registry/from-stored (registry/->stored :mention))))
  (t/is (= :comment (registry/from-stored "[[athens/notification/type/comment]]")))
  ;; The deleted assigned/by receipt, and anything else unrecognized,
  ;; resolves to nil explicitly instead of falling through a cond into a
  ;; blank render.
  (t/is (nil? (registry/from-stored "[[athens/notification/type/task/assigned/by]]")))
  (t/is (nil? (registry/from-stored "nonsense")))
  (t/is (nil? (registry/from-stored nil)))
  ;; Derived types have no stored form.
  (t/is (nil? (registry/->stored :due)))
  (t/is (false? (registry/stored? :due)))
  (t/is (true? (registry/stored? :mention))))
