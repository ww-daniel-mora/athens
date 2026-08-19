(ns athens.subs
  (:require
    [athens.events.auth    :as events.auth]
    [day8.re-frame.tracing :refer-macros [fn-traced]]
    [re-frame.core         :as rf]))


(defn username-value
  "Plain equivalent of the :username sub - see feature-flags-value's
  docstring for why a non-subscribing twin exists."
  [db]
  (-> db :athens/persist :settings :username))


(rf/reg-sub
  :username
  (fn [db _]
    (username-value db)))


(defn color-value
  [db]
  (-> db :athens/persist :settings :color))


(rf/reg-sub
  :color
  (fn [db _]
    (color-value db)))


(defn synced-value
  [db]
  (:db/synced db))


(rf/reg-sub
  :db/synced
  (fn [db _]
    (synced-value db)))


(rf/reg-sub
  :theme/dark
  (fn [db _]
    (-> db :athens/persist :theme/dark)))


(rf/reg-sub
  :app-db
  (fn [db _]
    db))


(rf/reg-sub
  :alert
  (fn [db _]
    (:alert db)))


(rf/reg-sub
  :loading?
  (fn [db _]
    (:loading? db)))


(rf/reg-sub
  :boot/ready?
  (fn [db _]
    (:boot/ready? db)))


(rf/reg-sub
  :athena/open
  (fn-traced [db _]
             (:athena/open db)))


(defn mouse-down-value
  [db]
  (:mouse-down db))


(rf/reg-sub
  :mouse-down
  (fn [db _]
    (mouse-down-value db)))


(rf/reg-sub
  :merge-prompt
  (fn [db _]
    (:merge-prompt db)))


;; Note: always prefer a subscription to :editing/is-editing over
;; :editing/uid with a manual check.
;; If you check manually, the component around the subscription will
;; re-render every time :editing/uid changes (aka very often.)
(defn editing-uid-value
  [db]
  (:editing/uid db))


(rf/reg-sub
  :editing/uid
  (fn-traced [db _]
             (editing-uid-value db)))


(rf/reg-sub
  :editing/is-editing
  (fn [_]
    [(rf/subscribe [:editing/uid])])
  (fn [[editing-uid] [_ uid]]
    (= editing-uid uid)))


(defn daily-notes-items-value
  [db]
  (:daily-notes/items db))


(rf/reg-sub
  :daily-notes/items
  (fn-traced [db _]
             (daily-notes-items-value db)))


(rf/reg-sub
  :athena/get-recent
  (fn-traced [db _]
             (:athena/recent-items db)))


(defn settings-value
  "Plain equivalent of the :settings sub - see feature-flags-value's
  docstring for why a non-subscribing twin exists."
  [db]
  (-> db :athens/persist :settings))


(rf/reg-sub
  :settings
  (fn [db _]
    (settings-value db)))


(defn feature-flags-value
  "Plain equivalent of the :feature-flags sub, composed the same way
  (settings' own :feature-flags merged under server-provided flags) but
  taking db directly instead of re-frame's :<- input-signal machinery -
  for imperative callers (DOM event handlers, onClick callbacks) that
  only need a one-off read of the current value.

  Calling rf/subscribe outside a Reagent render/reaction context (as
  several call sites in athens.views.blocks.textarea-keydown used to)
  creates a subscription re-frame has no way to safely dispose of - see
  https://github.com/day8/re-frame/blob/master/docs/FAQs/UseASubscriptionInAnEventHandler.md.
  The :feature-flags reg-sub below is left as-is (still :<--composed) so
  its existing reactive callers elsewhere in the app keep proper
  dependency-graph caching; this is a parallel, independently-correct
  computation for the imperative case only."
  [db]
  (merge (get (settings-value db) :feature-flags {})
         (events.auth/instance-features-value db)))


(rf/reg-sub
  :feature-flags
  :<- [:settings]
  :<- [:auth/instance-features]
  (fn [[settings server-flags] _]
    (merge (get settings :feature-flags {}) server-flags)))


(defn feature-flag-enabled?
  "Plain equivalent of the :feature-flags/enabled? sub
  (athens.views.pages.settings, which delegates here rather than
  duplicating this). Lives here rather than in settings.cljs because
  athens.db needs it (deepest-child-block, sibling-uids, next-block-uid)
  and settings.cljs already requires athens.db - putting it there would
  be circular."
  [db flag]
  (get (feature-flags-value db) flag))


(rf/reg-sub
  :connection-status
  (fn [db _]
    (:connection-status db)))


(rf/reg-sub
  :help/open?
  (fn [db _]
    (:help/open? db)))
