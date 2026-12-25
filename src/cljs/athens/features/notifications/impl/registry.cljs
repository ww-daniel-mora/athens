(ns ^:no-doc athens.features.notifications.impl.registry
  "What notification types exist and everything that is true about each one:
  the string it is saved as, how it reads in a sentence, and which preference
  governs it. An unrecognized saved value resolves to nil here, once.

  Pure: no view, re-frame or db requires.")


(def TYPES
  "Every notification type. Key order here is display order.

  :graph-id is what gets written into the graph, and its absence means
  the type is *derived* rather than stored - due reminders are computed
  live from (my tasks, today) and never written, so completing a task or
  moving its date makes them correct instantly instead of leaving a
  stale block behind. Nothing about a derived type is ever persisted, so
  it has no stored identity to give it.

  :pref-key indexes into the browser-local notification preferences.
  Preferences control loudness - whether a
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
  (see athens.features.notifications.impl.inbox/notification-ops).

  Uniform across every stored type on purpose: for all three, the
  trigger block is exactly what makes the event distinct. Each comment
  is its own block, so every comment still notifies; a mention or an
  assignment keeps pointing at the same block no matter how many times
  it's re-saved, so it notifies once. If a future type ever needs a
  different identity, this is the one function to change."
  [type-key trigger-uid]
  (str (get-in TYPES [type-key :graph-id]) "|" trigger-uid))
