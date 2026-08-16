(ns athens.types.tasks.creation
  "Ephemeral, local-only UI state for the inline task creation flow - which
  task-uid (if any) is currently mid-creation, and in which mode:

  :minimal - the /todo entry point. Title only, no tab-through - a todo is
  just a task assigned to yourself with no due date (see the
  Tasks-unification plan), so this is the fast path: type a title, hit
  Enter, done. Always available regardless of the :tasks feature flag,
  matching how the plain TODO checkbox has always worked.

  :full - the /task entry point. Tab advances through
  Title -> Assignee -> Tags -> Due date -> Priority, only offered when the
  :tasks flag is on (see slash-options in textarea-keydown.cljs) - there's
  no point offering fields that the collapsed view won't even show
  afterward with the flag off.

  Deliberately plain app-db state, not a graph write: this is about which
  component renders on this browser, not data other users need to see."
  (:require
    [athens.common-db :as common-db]
    [athens.db        :as graph-db]
    [re-frame.core :as rf]))


(rf/reg-event-fx
  :tasks.creation/start!
  (fn [{:keys [db]} [_ task-uid mode supplied-title-uid]]
    (let [title-uid (or supplied-title-uid
                        (-> (common-db/get-block-document @graph-db/dsdb [:block/uid task-uid])
                            :block/properties (get ":task/title") :block/uid))]
      (cond-> {:db (-> db
                       (assoc-in [:tasks/creating task-uid] mode)
                       (assoc-in [:tasks/creating-title task-uid] title-uid)
                       (update :tasks/pending-focus dissoc task-uid)
                       (cond-> title-uid (assoc :editing/uid title-uid)))}
        title-uid (assoc :dispatch [:presence/send-update {:block-uid title-uid}])))))


(rf/reg-event-db
  :tasks.creation/conversion-failed!
  (fn [db [_ task-uid]]
    (-> db
        (update :tasks/creating dissoc task-uid)
        (update :tasks/creating-title dissoc task-uid)
        (update :tasks/pending-focus dissoc task-uid)
        (assoc :editing/uid task-uid))))


(rf/reg-event-fx
  :tasks.creation/finish!
  (fn [{:keys [db]} [_ task-uid title-uid]]
    ;; Removing the creation flag and requesting saved-title editing belong
    ;; to one ordered state transition. Re-frame applies :db first and then
    ;; queues :editing/uid; that event mounts the title textarea and its
    ;; existing focus effect polls animation frames until the node exists.
    ;; Cancel passes no title uid, so it only clears local creation state.
    {:db (cond-> (-> db
                     (update :tasks/creating dissoc task-uid)
                     (update :tasks/creating-title dissoc task-uid))
           title-uid (assoc-in [:tasks/pending-focus task-uid] title-uid)
           title-uid (assoc :editing/uid title-uid))}))


(rf/reg-event-db
  :tasks.creation/focus-complete!
  (fn [db [_ task-uid title-uid]]
    (if (= title-uid (get-in db [:tasks/pending-focus task-uid]))
      ;; Browser focus and Athens' editing owner are one state transition.
      ;; autoFocus is a React mount guarantee, but textarea-key-down routes
      ;; only for the uid owned by :editing/uid. Establish that ownership in
      ;; the focus event itself before another key can arrive.
      (-> db
          (update :tasks/pending-focus dissoc task-uid)
          (assoc :editing/uid title-uid))
      db)))


(rf/reg-sub
  :tasks.creation/creating?
  (fn [db [_ task-uid]]
    (contains? (:tasks/creating db) task-uid)))


(rf/reg-sub
  :tasks.creation/mode
  (fn [db [_ task-uid]]
    (get (:tasks/creating db) task-uid :full)))


(rf/reg-sub
  :tasks.creation/title-uid
  (fn [db [_ task-uid]]
    (get-in db [:tasks/creating-title task-uid])))


(rf/reg-sub
  :tasks.creation/pending-focus?
  (fn [db [_ task-uid title-uid]]
    (= title-uid (get-in db [:tasks/pending-focus task-uid]))))
