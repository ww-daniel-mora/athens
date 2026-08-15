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
    [re-frame.core :as rf]))


(rf/reg-event-db
  :tasks.creation/start!
  (fn [db [_ task-uid mode]]
    (assoc-in db [:tasks/creating task-uid] mode)))


(rf/reg-event-db
  :tasks.creation/finish!
  (fn [db [_ task-uid]]
    (update db :tasks/creating dissoc task-uid)))


(rf/reg-sub
  :tasks.creation/creating?
  (fn [db [_ task-uid]]
    (contains? (:tasks/creating db) task-uid)))


(rf/reg-sub
  :tasks.creation/mode
  (fn [db [_ task-uid]]
    (get (:tasks/creating db) task-uid :full)))
