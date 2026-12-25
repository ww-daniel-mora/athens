(ns athens.features.notifications.core
  "Notifications: telling a person that someone mentioned them, commented or
  assigned something to them, and how loudly. They are kept in the graph, on
  the person's own [[@Name]] page; how loudly is kept in the browser.
  This namespace is all that other code may use; `impl` can change at any time.

  A notification record is
    {:uid           its id
     :type          :mention, :comment or :assigned; nil if not known here
     :unknown-type? whether :type is nil
     :read?         boolean
     :archived?     boolean
     :created-ts    milliseconds
     :author        who did it, a plain display name
     :body          the text as it was at that moment
     :trigger-uid   the block it is about
     :parent-uid    the block to go to
     :parent-title  that block's text
     :deleted?      whether the block it is about is gone}

  A switch is {:id :label :on?}. A channel switch also has :blocked?, true when
  the browser forbids it."
  (:require
    [athens.db :as db]
    [athens.events.auth :as events.auth]
    [athens.features.notifications.impl.inbox :as inbox]
    [athens.features.notifications.impl.preferences :as preferences]
    [re-frame.db :as rf-db]))


(defn notification-ops
  "The graph ops that tell each of `recipients` (\"[[@Name]]\") about one thing
  that happened, for the caller to apply; empty when there is nobody to tell.
  Nobody is told about their own action or twice about the same :trigger-uid
  until they archive the notification, and nothing is made while the instance
  has notifications off.

  Takes {:db :app-db :type :actor :recipients :trigger-uid :parent-uid :body},
  :type being :mention, :comment or :assigned."
  [happening]
  (inbox/notification-ops happening))


(defn my-notifications
  "The signed-in person's notification records, newest first, archived ones
  too; empty when there are none or nobody is signed in. Inside a view, the
  view follows the answer."
  []
  (if-let [display-name (events.auth/current-user-display-name @rf-db/app-db)]
    (inbox/records @db/dsdb (str "@" display-name))
    []))


(defn preferences
  "The switches for how loudly this person is told, as {:types :channels}, each
  a list in display order. Inside a view, the view follows the answer."
  []
  (preferences/switches))


(defn set-preference!
  "Turns the switch with this id on or off, in this browser. Turning :os on
  also asks the browser for permission, so call it straight from the click."
  [id on?]
  (preferences/switch! id on?))


(defn internal-property?
  "Whether a property of this name holds notification data, which is never
  shown as page content."
  [property-name]
  (= inbox/INBOX-PROP property-name))
