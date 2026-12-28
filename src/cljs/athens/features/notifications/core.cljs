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
    [athens.features.graph.core :as graph]
    [athens.features.notifications.impl.inbox :as inbox]
    [athens.features.notifications.impl.preferences :as preferences]
    [athens.features.notifications.impl.telling :as telling]
    [athens.features.people.core :as people]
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


(defn all-here?
  "Checks whether the browser has all that `notification-ops` reads of the graph for this
  recipient. Without that the operations can be wrong."
  [recipient]
  (graph/all-here? [[:page (inbox/page-of recipient)]]))


(defn notify
  "Returns the event that notifies people of what the person who is signed in did. The
  notification has the text of the block `:trigger-uid`.

  Takes a map with `:type`, `:recipients`, `:trigger-uid`, and `:parent-uid`, as for
  `notification-ops`.

  Without a connection the browser may not have the pages of the recipients. Then it
  remembers whom to notify, also after a reload, and does so later."
  [happening]
  [::telling/notify happening])


(def notify-remembered
  "The event that notifies those whom `notify` remembered. Dispatch it after connecting."
  [::telling/connected])


(defn forget-remembered
  "Returns the event that forgets whom this user still has to notify, for after logging out."
  [user-uid]
  [::telling/forget user-uid])


(defn- read-mine
  []
  (inbox/mine (people/me)))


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
