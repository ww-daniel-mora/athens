(ns athens.views.notifications.actions
  "Predicates over a notification record (athens.views.notifications.core/
  notification->record). Writing read/archived state is core/set-flag!'s
  job - this namespace used to also carry a hand-rolled writer
  (update-state-prop) whose `cond` silently returned nil for anything
  that wasn't a notification block."
  (:require
    [athens.notifications.registry :as registry]))


(defn unread?
  [notification]
  (not (:read? notification)))


(defn archived?
  [notification]
  (boolean (:archived? notification)))


(defn inbox?
  "In the inbox view: everything not archived. These three predicates
  existed before as #_-commented-out stubs alongside a 'What to do for
  the case of marking multiple selected uids as something?' note - the
  archived view is what they were written for."
  [notification]
  (not (archived? notification)))


(defn renderable?
  "A notification whose type this build doesn't recognize - written by an
  older version, or one of the removed types (the assigned/by receipt) -
  is skipped rather than rendered as a blank row with no verb, which is
  what used to happen when the type lookup fell through every cond
  branch."
  [notification]
  (and (some? (:type notification))
       (some? (registry/verb (:type notification)))))
