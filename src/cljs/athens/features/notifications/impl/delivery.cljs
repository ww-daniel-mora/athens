(ns ^:no-doc athens.features.notifications.impl.delivery
  "Real-time delivery of new notifications: a toast, a document-title badge
  while the tab is hidden, and an opt-in browser notification. It changes
  nothing about what a notification is; it reacts to the same reactive list the
  popover reads (inbox/mine).

  Arrival is detected by diffing a seen-set of notification uids kept in
  a plain atom against the current reactive list, not by parsing
  incoming op trees - a local optimistic write and a remote forwarded
  one both just show up in the same reactive query, so this treats them
  identically with no protocol coupling to keep in sync. The watcher's first
  run seeds the set, so loading the app with an already-populated inbox
  never fires a backlog of toasts for things that happened before this
  session existed.

  Preferences (see preferences.cljs) are read fresh, non-reactively, only at
  the moment something arrives: a preference change alone has nothing to
  deliver, so it need not wake the watcher."
  (:require
    [athens.db                          :as db]
    [athens.events.auth                 :as events.auth]
    [athens.features.notifications.impl.inbox :as inbox]
    [athens.features.notifications.impl.preferences :as preferences]
    [athens.features.notifications.impl.registry :as registry]
    [athens.router                      :as router]
    [athens.subs                        :as subs]
    [athens.util                        :as util]
    [clojure.set                        :as set]
    [clojure.string                     :as string]
    [re-frame.db                        :as rf-db]
    [reagent.core                       :as r]))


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
    (inbox/mine @db/dsdb username)))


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
  notification-ops' own dedupe) become one \"N new notifications\"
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
                                        (inbox/set-flag! uid :read? true)
                                        (router/navigate-uid parent-uid))}})))
      (util/toast
        (clj->js {:title (str n " new notifications")
                  :type  "info"})))))


(defn- os-notify!
  [{:keys [uid type author parent-uid]}]
  (let [n (js/Notification. (str author " " (registry/verb type)))]
    (set! (.-onclick n)
          (fn []
            (inbox/set-flag! uid :read? true)
            (router/navigate-uid parent-uid)
            (.focus js/window)))))


(defn- deliver!
  [arrived]
  (let [settings (subs/settings-value @rf-db/app-db)
        loud   (->> arrived
                    (remove #(viewing? (:parent-uid %)))
                    (filterv #(inbox/loud? % settings)))]
    (when (seq loud)
      (when (preferences/on? settings :toast)
        (coalesced-toast! loud))
      (when (and (preferences/on? settings :os)
                 (= "granted" (preferences/os-permission))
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
  [records]
  (when (exists? js/document)
    (let [unread-count (inbox/unread-count records (subs/settings-value @rf-db/app-db))
          base         (string/replace js/document.title #"^\(\d+\) " "")]
      (set! js/document.title
            (if (and (pos? unread-count) js/document.hidden)
              (str "(" unread-count ") " base)
              base)))))


(defn- refresh-title-badge!
  []
  (update-title-badge! (my-current-notifications)))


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
;; namespace is first required (the brick's view requires it for this). r/track! runs its fn once immediately and again on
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
          (update-title-badge! records))))))
