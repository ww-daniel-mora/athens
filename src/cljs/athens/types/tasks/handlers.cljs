(ns athens.types.tasks.handlers
  (:require
    [athens.common-events.graph.ops             :as graph-ops]
    [athens.types.tasks.shared :as shared]
    [re-frame.core :as rf]))


(defn- set-enum-ref!
  [task-uid prop-name uid]
  (rf/dispatch [:graph/update-in [:block/uid task-uid] [prop-name]
                (fn [db block-uid]
                  [(graph-ops/build-block-save-op db block-uid (str "((" uid "))"))])]))


(defn update-task-status
  [task-uid new-status]
  (set-enum-ref! task-uid ":task/status" (shared/find-status-uid new-status)))


(defn update-task-priority
  [task-uid new-priority]
  (set-enum-ref! task-uid ":task/priority" (shared/find-priority-uid new-priority)))


(defn set-status-by-uid!
  "Like update-task-status, but skips the label->uid lookup - for callers
  that already know the uid, e.g. immediately after create-enum-value!."
  [task-uid uid]
  (set-enum-ref! task-uid ":task/status" uid))


(defn set-priority-by-uid!
  [task-uid uid]
  (set-enum-ref! task-uid ":task/priority" uid))
