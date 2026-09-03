(ns athens.notifications.registry
  "Single source of truth for what notification types exist and everything
  that is true about each one - the graph string they're stored as, how
  they read in a sentence, and which preference toggle governs them.

  Before this existed, the four type strings were hardcoded in three
  separate places that had to be hand-synced (create-notif-message's
  cond, get-notification-type-for-popover's cond, and the event-verb
  map in the popover), and every one of those was a `cond` with no
  :else - so a type string that didn't match any branch silently
  produced nil and rendered as blank text rather than failing. Adding a
  type meant remembering all three. Now it's one map entry, and an
  unrecognized stored value resolves to nil once, explicitly, at the one
  boundary that parses it (see from-stored / athens.views.notifications.
  core's notification->record, which flags it rather than blanking).

  Deliberately dependency-free - no view, editor, re-frame, or db
  requires. Both athens.views.comments.core (which creates
  notifications) and the notification views (which render them) need
  this, and this codebase has real, documented circular-dependency pain
  from namespaces that reach for the editor (see
  athens.types.query.handlers' own ns docstring). Keep it pure.")


(def TYPES
  "Every notification type. Key order here is display order.

  :graph-id is what gets written into the graph, and its absence means
  the type is *derived* rather than stored - due reminders are computed
  live from (my tasks, today) and never written, so completing a task or
  moving its date makes them correct instantly instead of leaving a
  stale block behind. Nothing about a derived type is ever persisted, so
  it has no stored identity to give it.

  :pref-key indexes into the browser-local notification preferences (see
  athens.views.pages.settings). Preferences control loudness - whether a
  notification toasts, OS-notifies, and counts toward the badge - never
  whether it exists; the notification center is a record of what
  happened and always receives everything."
  {:mention  {:graph-id "athens/notification/type/mention"
              :label    "Mentions"
              :verb     "mentioned you in"
              :pref-key :mentions}

   :comment  {:graph-id "athens/notification/type/comment"
              :label    "Comments"
              :verb     "commented on"
              :pref-key :comments}

   :assigned {:graph-id "athens/notification/type/task/assigned/to"
              :label    "Assignments"
              :verb     "assigned you to"
              :pref-key :assignments}

   :due      {:label    "Due"
              :verb     "is due"
              :pref-key :due-dates}})


(def INBOX-PROPERTY
  "The property on a user's own [[@Name]] page that holds their
  notifications."
  "athens/inbox")


(defn internal-property?
  "Property keys that are this feature's own plumbing and must never
  render as ordinary outline content.

  The inbox is stored as a property of the user's page, and inline
  property rendering (gated on the separate :properties flag) walks a
  block's properties *and their children*. So with :properties switched
  on - entirely independently of the :notifications flag - every raw
  notification block, with all of its internal is-read / trigger /
  dedupe-key strings, showed up as ordinary outline content on the
  user's own page. Hiding the inbox hides that whole subtree at its
  root."
  [property-key]
  (= INBOX-PROPERTY property-key))


(def ^:private graph-id->type-key
  (into {}
        (keep (fn [[k {:keys [graph-id]}]]
                (when graph-id [graph-id k])))
        TYPES))


(defn stored?
  "True for types that are written into the graph, false for derived
  ones. Only stored types have a graph-id, an inbox block, or read/
  archive state."
  [type-key]
  (some? (get-in TYPES [type-key :graph-id])))


(defn stored-types
  []
  (filterv stored? (keys TYPES)))


(defn label
  [type-key]
  (get-in TYPES [type-key :label]))


(defn verb
  [type-key]
  (get-in TYPES [type-key :verb]))


(defn pref-key
  [type-key]
  (get-in TYPES [type-key :pref-key]))


(defn ->stored
  "The exact string written to a notification's athens/notification/type
  property. The [[...]] page-ref wrapping lives here rather than at the
  call sites so that this namespace owns the whole round-trip - writing
  and parsing can't drift apart if only one function does each."
  [type-key]
  (when-let [graph-id (get-in TYPES [type-key :graph-id])]
    (str "[[" graph-id "]]")))


(defn from-stored
  "Inverse of ->stored. Returns nil for anything unrecognized (including
  a type written by an older build, or the deleted assigned/by receipt);
  callers must handle that explicitly rather than letting it render as
  blank text."
  [stored-string]
  (when stored-string
    (let [trimmed (cond-> stored-string
                    (and (>= (count stored-string) 4)
                         (= "[[" (subs stored-string 0 2)))
                    (subs 2 (- (count stored-string) 2)))]
      (get graph-id->type-key trimmed))))


(defn dedupe-key
  "Identity of the *event* a stored notification is about, used to keep a
  repeat trigger from creating a second notification for the same thing
  (see athens.views.notifications.core/build-notification-ops).

  Uniform across every stored type on purpose: for all three, the
  trigger block is exactly what makes the event distinct. Each comment
  is its own block, so every comment still notifies; a mention or an
  assignment keeps pointing at the same block no matter how many times
  it's re-saved, so it notifies once. If a future type ever needs a
  different identity, this is the one function to change."
  [type-key trigger-uid]
  (str (get-in TYPES [type-key :graph-id]) "|" trigger-uid))
