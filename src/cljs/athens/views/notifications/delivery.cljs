(ns athens.views.notifications.delivery
  "Real-time delivery layered on top of the notification center: a toast
  when something new arrives, a document-title badge while the tab is
  hidden, and an opt-in OS notification. None of this changes what a
  notification IS (core.cljs) or how it's stored - this only reacts to
  the same reactive list core.cljs already exposes (my-notifications).

  Arrival is detected by diffing a seen-set of notification uids kept in
  a plain atom against the current reactive list, not by parsing
  incoming op trees - a local optimistic write and a remote forwarded
  one both just show up in the same reactive query, so this treats them
  identically with no protocol coupling to keep in sync. init! seeds the
  set once at boot, so loading the app with an already-populated inbox
  never fires a backlog of toasts for things that happened before this
  session existed.

  Preferences (browser-local, [:athens/persist :settings :notifications])
  control LOUDNESS only, never existence - a muted type still lands in
  the center (core.cljs writes it unconditionally, once
  build-notification-ops decides to notify at all), it just doesn't
  toast, OS-notify, or count toward the title badge. Two independent
  axes: per-type (\"notify me about\", registry/pref-key) and per-channel
  (\"how\", :toast/:os), both on by default except :os - a real permission
  prompt is a UX cost, so it's opt-in, requested only from the settings
  toggle itself (request-os-permission!), never on load.

  Preferences are read fresh, non-reactively, only at the moment
  something actually arrives - not threaded through the watcher below as
  a reactive dependency. The watcher's own trigger is my-notifications'
  reactive pull (see athens.reactive), which already re-derives on every
  graph transaction; a preference change alone (nothing new arriving)
  has nothing to deliver, so it doesn't need to wake the watcher too."
  (:require
    [athens.db                          :as db]
    [athens.events.auth                 :as events.auth]
    [athens.notifications.registry      :as registry]
    [athens.router                      :as router]
    [athens.subs                        :as subs]
    [athens.util                        :as util]
    [athens.views.notifications.actions :as actions]
    [athens.views.notifications.core    :as notifications]
    [clojure.set                        :as set]
    [clojure.string                     :as string]
    [re-frame.db                        :as rf-db]
    [reagent.core                       :as r]))


;; Preferences


(defn type-enabled?
  [app-db type-key]
  (get-in (subs/settings-value app-db)
          [:notifications :types (registry/pref-key type-key)]
          true))


(defn channel-enabled?
  "Every channel defaults on except :os, which needs a real permission
  grant first - see request-os-permission!."
  [app-db channel]
  (get-in (subs/settings-value app-db) [:notifications channel] (not= channel :os)))


(defn os-permission
  "\"default\" (never asked), \"granted\", or \"denied\" - the same three
  values js/Notification.permission itself uses, so a caller never needs
  a fourth vocabulary for this. \"default\" outside a browser that
  supports Notification (nil global) so a missing API reads the same as
  never-asked rather than throwing."
  []
  (if (exists? js/Notification) js/Notification.permission "default"))


(defn request-os-permission!
  "Only ever called from the settings toggle itself - never on load, and
  never from inside the delivery loop below, which is what keeps this
  from ever being an unsolicited prompt. Most browsers only honor
  requestPermission when it's called synchronously from a real user
  gesture (a click handler), so the settings UI must call this directly
  from its onChange, not after any intervening dispatch/async step."
  []
  (when (exists? js/Notification)
    (.requestPermission js/Notification)))


;; Arrival detection


;; nil until the watcher's first tick seeds it - nil (not #{}) is the
;; signal that seeding hasn't happened yet, distinguishing "never
;; checked" from "checked, inbox was empty."
(defonce ^:private seen-uids (atom nil))


(defn- current-username
  []
  (events.auth/current-user-display-name @rf-db/app-db))


(defn- my-current-notifications
  []
  (when-let [username (current-username)]
    (notifications/my-notifications @db/dsdb (str "@" username))))


(defn- viewing?
  "Is the current route already showing `uid`? Suppresses a toast for a
  notification about the exact page you're already looking at - seeing
  the same thing announced in a toast a beat after it changes on screen
  reads as a glitch, not a notification."
  [uid]
  (= uid (router/current-route-uid-value @rf-db/app-db)))


(defn- coalesced-toast!
  "One arrival: title names the actor and what happened, with a View
  action that marks it read and navigates there. Several at once (a
  comment can notify more than one subscriber, though never more than
  one notification per *this* user per arrival batch - see
  build-notification-ops' own dedupe) become one \"N new notifications\"
  toast instead of a stack; the batch this is called with is already
  everything that arrived in the same reactive tick, so no separate
  coalescing window is needed here."
  [arrived]
  (let [n (count arrived)]
    (if (= 1 n)
      (let [{:keys [uid type author parent-uid]} (first arrived)]
        (util/toast
          (clj->js {:title  (str author " " (registry/verb type))
                    :type   "info"
                    :action {:label   "View"
                             :onClick (fn []
                                        (notifications/set-flag! uid :read? true)
                                        (router/navigate-uid parent-uid))}})))
      (util/toast
        (clj->js {:title (str n " new notifications")
                  :type  "info"})))))


(defn- os-notify!
  [{:keys [uid type author parent-uid]}]
  (let [n (js/Notification. (str author " " (registry/verb type)))]
    (set! (.-onclick n)
          (fn []
            (notifications/set-flag! uid :read? true)
            (router/navigate-uid parent-uid)
            (.focus js/window)))))


(defn- deliver!
  [arrived]
  (let [app-db @rf-db/app-db
        loud   (->> arrived
                    (remove #(viewing? (:parent-uid %)))
                    (filterv #(type-enabled? app-db (:type %))))]
    (when (seq loud)
      (when (channel-enabled? app-db :toast)
        (coalesced-toast! loud))
      (when (and (channel-enabled? app-db :os)
                 (= "granted" (os-permission))
                 (exists? js/document)
                 js/document.hidden)
        (run! os-notify! loud)))))


;; Title badge


;; The badge is derived from the title as it stands now, never from one
;; captured at load: the router rewrites document.title on every
;; navigation, so a captured base would overwrite the current page's title
;; with a stale one (and with an empty one, if captured before the first
;; route set it). Stripping any existing "(N) " prefix keeps repeated
;; updates from compounding ("(3) (3) Athens").
(defn- update-title-badge!
  [unread-count]
  (when (exists? js/document)
    (let [base (string/replace js/document.title #"^\(\d+\) " "")]
      (set! js/document.title
            (if (and (pos? unread-count) js/document.hidden)
              (str "(" unread-count ") " base)
              base)))))


(defn- refresh-title-badge!
  []
  (update-title-badge! (count (filter actions/unread? (my-current-notifications)))))


;; Not ^:private - this defonce's only job is the .addEventListener side
;; effect at namespace load, never read again; clj-kondo's unused-
;; private-var check only fires on private vars, so this is the
;; deliberate way to spell "yes, really never referenced" (same
;; convention as athens.madlibs.stepper's coarse-pointer-listener).
(defonce visibility-listener
  ;; Visibility flipping either direction changes whether the badge
  ;; should show at all, independent of whether the notification count
  ;; itself changed - the watcher below only re-runs on a graph
  ;; transaction, so this raw DOM listener is what keeps the badge
  ;; correct across a tab switch with no new arrivals in between.
  (when (exists? js/document)
    (.addEventListener js/document "visibilitychange" refresh-title-badge!)))


;; The watcher - a defonce (not ^:private, same reasoning as
;; visibility-listener above) so it exists exactly once, the moment this
;; namespace is first required (see athens.views.cljs's own require of
;; this namespace, purely for this side effect - the same "need to
;; require it" convention already used there for multimethod
;; participation). r/track! runs its fn once immediately and again on
;; every future change to anything it derefs; my-current-notifications'
;; own reactive pull (see athens.reactive) is what re-triggers it on
;; every graph transaction, local or remote alike.
(defonce watcher
  (r/track!
    (fn []
      (when-let [records (my-current-notifications)]
        (let [current-uids (into #{} (map :uid) records)]
          (if (nil? @seen-uids)
            (reset! seen-uids current-uids)
            (let [arrived-uids (set/difference current-uids @seen-uids)]
              (reset! seen-uids current-uids)
              (when (seq arrived-uids)
                (deliver! (filterv #(contains? arrived-uids (:uid %)) records)))))
          (update-title-badge! (count (filter actions/unread? records))))))))
