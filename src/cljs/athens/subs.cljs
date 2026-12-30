(ns athens.subs
  (:require
    [athens.features.session.core :as session]
    [day8.re-frame.tracing :refer-macros [fn-traced]]
    [re-frame.core         :as rf]))


(defn color-value
  [db]
  (-> db :athens/persist :settings :color))


(defn selected-db-value
  "Returns the database that is selected in the app state `db`, or nil."
  [db]
  (:selected-db db))


(rf/reg-sub
  :color
  (fn [db _]
    (color-value db)))


(rf/reg-sub
  :theme/dark
  (fn [db _]
    (-> db :athens/persist :theme/dark)))


(rf/reg-sub
  :app-db
  (fn [db _]
    db))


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


(rf/reg-sub
  :athena/words
  (fn [db _]
    (:athena/words db)))


(defn mouse-down-value
  [db]
  (:mouse-down db))


;; Note: always prefer a subscription to :editing/is-editing over
;; :editing/uid with a manual check.
;; If you check manually, the component around the subscription will
;; re-render every time :editing/uid changes (aka very often.)
(defn editing-uid-value
  [db]
  (:editing/uid db))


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
  "Returns the feature flags: those of the settings, under the parts that the server has
  switched on or off. The :feature-flags sub is the same for a view.

  Calling rf/subscribe outside a Reagent render/reaction context creates a subscription
  re-frame has no way to safely dispose of, so code that is not a view calls this - see
  https://github.com/day8/re-frame/blob/master/docs/FAQs/UseASubscriptionInAnEventHandler.md."
  [db]
  (merge (get (settings-value db) :feature-flags {})
         (session/parts db)))


(rf/reg-sub
  :feature-flags
  (fn [db _]
    (feature-flags-value db)))


(defn feature-flag-enabled?
  "Plain equivalent of the :feature-flags/enabled? sub, for code that is not a
  view."
  [db flag]
  (get (feature-flags-value db) flag))
