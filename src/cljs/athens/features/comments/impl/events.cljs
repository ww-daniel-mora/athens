(ns ^:no-doc athens.features.comments.impl.events
  "The events and subscriptions of conversations, and what writes to the graph."
  (:require
    [athens.common-events :as common-events]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.common.utils :as common.utils]
    [athens.db :as db]
    [athens.features.comments.impl.threads :as threads]
    [athens.features.notifications.core :as notifications]
    [athens.features.people.core :as people]
    [athens.lib.logging.core :as log]
    [re-frame.core :as rf]))


;; One box for a new conversation is open at a time: `{:block-uid :thread-uid}`.
;; The thread gets its uid when the box opens, before it is in the graph. So the
;; box of a thread to be and that thread are one component, which stays when the
;; first comment makes the thread.
(rf/reg-sub
  ::editor
  (fn [db _]
    (:comment/show-editor db)))


(rf/reg-sub
  ::editor-on?
  (fn [db [_ block-uid]]
    (= block-uid (:block-uid (:comment/show-editor db)))))


(rf/reg-sub
  ::thread-editor-open?
  (fn [db [_ block-uid thread-uid]]
    (= {:block-uid block-uid :thread-uid thread-uid} (:comment/show-editor db))))


(rf/reg-event-fx
  ::compose
  (fn [{:keys [db]} [_ block-uid]]
    {:db (assoc db :comment/show-editor {:block-uid block-uid :thread-uid (common.utils/gen-block-uid)})}))


(rf/reg-event-fx
  ::hide-editor
  ;; Does nothing when the open box is for another thread: it opened before the box of
  ;; this one lost the focus.
  (fn [{:keys [db]} [_ thread-uid]]
    (when (= thread-uid (get-in db [:comment/show-editor :thread-uid]))
      {:db (assoc db :comment/show-editor nil)})))


;; Whether conversations are shown is a setting of this browser. It is on when
;; nothing is saved.
(defn- shown-value
  [db]
  (not (false? (get-in db [:athens/persist :settings :show-comments?]))))


(rf/reg-sub
  ::shown?
  (fn [db _]
    (shown-value db)))


(rf/reg-event-fx
  ::toggle
  (fn [{:keys [db]} _]
    (let [now-on? (not (shown-value db))]
      (cond-> {:dispatch [:settings/update-in [:show-comments?] now-on?]}
        ;; An open box shows also while conversations are hidden.
        (not now-on?) (assoc :db (assoc db :comment/show-editor nil))))))


(rf/reg-event-fx
  ::reveal
  (fn [_ _]
    {:dispatch [:settings/update-in [:show-comments?] true]}))


(rf/reg-event-fx
  ::remove-comment
  (fn [_ [_ uid]]
    (log/debug ::remove-comment uid)
    {:fx [[:dispatch [:resolve-transact-forward (-> (graph-ops/build-block-remove-op @db/dsdb uid)
                                                    (common-events/build-atomic-event))]]]}))


(rf/reg-event-fx
  ::edit-comment
  (fn [_ [_ uid]]
    {:fx [[:dispatch [:editing/uid uid :end]]]}))


(rf/reg-event-fx
  ::update-comment
  (fn [_ [_ uid string]]
    (log/debug ::update-comment uid string)
    {:fx [[:dispatch-n [[:resolve-transact-forward (-> (graph-ops/build-block-save-op @db/dsdb uid string)
                                                       (common-events/build-atomic-event))]
                        [:graph/put-property uid threads/PROP-EDITED ""]
                        [:editing/uid nil]]]]}))


(defn set-resolved!
  "Resolves the thread, or opens it again. Its comments stay."
  [thread-uid resolved?]
  (rf/dispatch [:graph/put-property thread-uid threads/PROP-RESOLVED (if resolved? "true" "false")]))


(defn unsubscribe!
  "Removes `userpage` from the subscribers of this thread."
  [thread-uid userpage]
  (let [ops (threads/unsubscribe-ops @db/dsdb thread-uid userpage)]
    (when (seq ops)
      (rf/dispatch [:resolve-transact-forward
                    (->> ops
                         (composite/make-consequence-op {:op/type :comment/unsubscribe})
                         common-events/build-atomic-event)]))))


(rf/reg-event-fx
  ::write-comment
  ;; One event, so one step, in this order:
  ;; - When `thread-uid` is not a thread yet, make one at that uid, with the author
  ;;   of the comment and of the block as members and subscribers.
  ;; - Add the comment.
  ;; - Add those that the comment names, and its author, as members and subscribers.
  ;; - Notify them.
  (fn [{app-db :db} [_ uid thread-uid comment-string author]]
    (let [thread-exists?                             (threads/thread-entity? @db/dsdb thread-uid)
          [container-uid container-ops]              (when-not thread-exists?
                                                       (threads/resolve-thread-container-ops @db/dsdb uid))
          block-author                               (threads/block-author @db/dsdb uid)
          {thread-members-uid :members-prop-uid
           thread-subs-uid    :subscribers-prop-uid
           new-thread-op      :new-thread-op}        (when (not thread-exists?)
                                                       (threads/new-thread @db/dsdb thread-uid "" uid author))
          new-thread-op                              (if thread-exists?
                                                       []
                                                       (into container-ops
                                                             [new-thread-op
                                                              (graph-ops/build-block-move-op @db/dsdb thread-uid {:block/uid container-uid
                                                                                                                  :relation  :last})]))
          {comment-uid :comment-uid
           comment-op  :comment-op}                  (threads/new-comment @db/dsdb thread-uid comment-string)
          named                                      (threads/mention-links app-db comment-string author)
          add-people                                 (if thread-exists?
                                                       (threads/add-people @db/dsdb thread-uid (cons (people/link author) named))
                                                       (for [userpage (cond-> (set named)
                                                                        ;; A block from another program can have no author.
                                                                        (and block-author (not= author block-author))
                                                                        (conj (people/link block-author)))
                                                             prop-uid [thread-members-uid thread-subs-uid]
                                                             op       (threads/add-new-member-or-subscriber-to-prop-uid @db/dsdb prop-uid userpage)]
                                                         op))
          ;; The comment does not wait for the pages of those who hear about it. Who is
          ;; not here is told apart from it.
          {recipients true later false}              (group-by notifications/all-here?
                                                               (threads/comment-notification-recipients @db/dsdb app-db thread-uid author
                                                                                                        comment-string block-author thread-exists?))
          notification-op                            (notifications/notification-ops
                                                       {:db          @db/dsdb
                                                        :app-db      app-db
                                                        :type        :comment
                                                        :recipients  recipients
                                                        :trigger-uid comment-uid
                                                        :parent-uid  uid
                                                        :body        comment-string})
          ops                                        (concat new-thread-op
                                                             [comment-op]
                                                             add-people
                                                             notification-op)

          comment-notif-op                           (composite/make-consequence-op {:op/type :comment-notif-op}
                                                                                    ops)
          event                                     (common-events/build-atomic-event comment-notif-op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]
            (when (seq later)
              [:dispatch (notifications/notify {:type        :comment
                                                :recipients  later
                                                :trigger-uid comment-uid
                                                :parent-uid  uid})])]})))
