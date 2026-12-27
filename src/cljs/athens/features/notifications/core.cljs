(ns athens.features.notifications.core
  "Notifications: Athens tells a person when someone mentions them, comments, or
  assigns something to them.

  The graph stores notifications under the person's own page. The browser stores
  how loudly to announce them.

  A notification is a map:

  - `:uid`: its id.
  - `:type`: `:mention`, `:comment` or `:assigned`. Nil for an unknown type.
  - `:unknown-type?`: whether the type is unknown.
  - `:read?` and `:archived?`: what the person did with it.
  - `:created-ts`: its time, in milliseconds.
  - `:author`: the display name of the person who caused it.
  - `:body`: the text at the time of the notification.
  - `:trigger-uid`: the block that it is about.
  - `:parent-uid` and `:parent-title`: the block to open, and its text.
  - `:deleted?`: whether the block that it is about is gone.

  A switch is a map with `:id`, `:label` and `:on?`. The switch of a channel also
  has `:blocked?`, which is true when the browser forbids that channel."
  (:require
    [athens.db :as db]
    [athens.features.notifications.impl.inbox :as inbox]
    [athens.features.notifications.impl.preferences :as preferences]
    [re-frame.core :as rf]
    [reagent.core :as r]))


(defn notification-ops
  "Returns the graph operations that notify people. The caller applies them.

  Takes a map:

  - `:db` and `:app-db`: the graph and the state of the app.
  - `:type`: `:mention`, `:comment` or `:assigned`.
  - `:recipients`: whom to notify, each as `\"[[@Name]]\"`.
  - `:trigger-uid`: the block that the notification is about.
  - `:parent-uid`: the block to open.
  - `:body`: the text to show.

  Leaves out the person who acts. Also leaves out a recipient who has an
  unarchived notification of the same type about the same block.

  Returns an empty list when there is no recipient left, when the instance has
  notifications off, or when nobody is signed in."
  [happening]
  (inbox/notification-ops happening))


(defn reads
  "What `notification-ops` reads of the graph for these recipients, for
  `athens.features.graph.core/all-here?`."
  [recipients]
  (map #(vector :page (inbox/page-of %)) recipients))


(defn- read-mine
  []
  (inbox/mine @db/dsdb (inbox/my-name)))


(defn my-notifications
  "Returns the notifications of the signed-in person, newest first. Includes
  archived ones. Returns an empty list when nobody is signed in.
  A view that calls this updates when the answer changes."
  []
  @(r/track read-mine))


(defn preferences
  "Returns the switches of the signed-in person as `{:types :channels}`. Each is a
  list of switches in display order.
  A view that calls this updates when the answer changes."
  []
  (preferences/switches))


(defn set-preference!
  "Turns a switch on or off in this browser. Turning on `:os` makes the browser ask
  for permission, so call this directly from the click handler."
  [id on?]
  (preferences/switch! id on?))


(defn internal-property?
  "Checks whether a property holds the notifications of a person. A page does not
  show that property."
  [property-name]
  (= inbox/INBOX-PROP property-name))


(defn enabled?
  "Checks whether the instance has notifications on.
  A view that calls this updates when the answer changes."
  []
  (boolean (:notifications @(rf/subscribe [:feature-flags]))))


(defn panel-open?
  "Checks whether the full screen list of notifications is open.
  A view that calls this updates when the answer changes."
  []
  (boolean @(rf/subscribe [::inbox/panel-open?])))


(defn set-panel-open!
  "Opens or closes the full screen list of notifications."
  [open?]
  (rf/dispatch [::inbox/set-panel-open open?]))


(defn unread-count
  "Returns the number of unread notifications of the signed-in person. Leaves out
  archived ones, unknown types, and muted types.
  A view that calls this updates when the answer changes."
  []
  (inbox/unread-count (my-notifications) @(rf/subscribe [:settings])))


(defn button-name
  "Returns the accessible name of a button that opens the notifications, given the
  number of unread ones."
  [unread]
  (if (pos? unread)
    (str "Notifications, " unread " unread")
    "Notifications"))


(defn unread-label
  "Returns the text of the badge for `n` unread notifications. Returns nil for
  zero, and `99+` for more than 99."
  [n]
  (when (pos? n)
    (if (> n 99) "99+" (str n))))
