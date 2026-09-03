(ns athens.views.notifications.core
  "Creation and interpretation of notifications.

  Three things live here and nowhere else, which is what keeps the whole
  feature honest:

  - build-notification-ops is the ONLY way a notification is ever
    created. Every invariant (feature flag, never-notify-yourself,
    de-duplication, registry-driven content) is enforced inside it, so
    no caller can produce a notification that violates one.
  - notification->record is the ONLY place a stored notification's
    block properties are interpreted. All the stringly-typed round-trips
    ('true'/'false' strings, ((uid)) and [[@name]] markup) are converted
    exactly once, here, instead of being re-derived ad hoc by each
    reader.
  - set-flag! is the ONLY writer of read/archived state.
  - my-notifications is the ONLY reactive read of the current user's own
    inbox - the popover's two tabs and delivery.cljs's arrival/badge
    tracking both derive from this same query instead of each running
    their own, so there is exactly one definition of \"what's in my
    inbox right now.\"

  Nothing in this namespace may require a view or the editor - see
  athens.notifications.registry's own docstring for why. athens.reactive
  is not a view/editor dependency in that sense (a general reactive-query
  utility, not something that pulls in the block editor), so
  my-notifications is fine here."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.events.auth                   :as events.auth]
    [athens.notifications.registry         :as registry]
    [athens.reactive                      :as reactive]
    [athens.subs                          :as subs]
    [clojure.string                       :as string]
    [re-frame.core                        :as rf]))


;; Property names. Every read and write of a notification property goes
;; through one of these - a bare string literal anywhere else is a bug.

(def ^:private PROP-ENTITY-TYPE ":entity/type")
(def ^:private PROP-TYPE        "athens/notification/type")
(def ^:private PROP-TRIGGER     "athens/notification/trigger")
(def ^:private PROP-PARENT      "athens/notification/trigger/parent")
(def ^:private PROP-AUTHOR      "athens/notification/trigger/author")
(def ^:private PROP-IS-READ     "athens/notification/is-read")
(def ^:private PROP-IS-ARCHIVED "athens/notification/is-archived")


(def ^:private PROP-DEDUPE-KEY
  "Identity of the event this notification is about (registry/dedupe-key).
  Stored rather than recomputed so the duplicate check is a direct
  comparison instead of a reconstruction that could drift from whatever
  built the original. Replaces the old athens/notification/for-user
  property, which was written on every notification and never read by
  anything - the inbox a notification lives in already establishes whose
  it is."
  "athens/notification/dedupe-key")


(def ^:private PROP-BODY
  "The trigger block's text, snapshotted when the notification was
  created. Previously the body was re-fetched live from the trigger
  block at render time, which meant editing that block silently
  rewrote history in your inbox and deleting it blanked the
  notification entirely. A notification is a record of a moment, so it
  keeps the text from that moment; the live block is still used for the
  navigation target, and its absence is surfaced explicitly as
  :deleted? rather than as empty text."
  "athens/notification/body")


(def ^:private INBOX-PROP registry/INBOX-PROPERTY)


;; Booleans are stored as the strings "true"/"false". Confining that to
;; one pair of functions is the whole reason a mistyped comparison
;; (= state true) can't silently read as false somewhere.

(def ^:private TRUE-STR "true")
(def ^:private FALSE-STR "false")


(defn- ->bool
  [s]
  (= s TRUE-STR))


(defn- bool->str
  [b]
  (if b TRUE-STR FALSE-STR))


(defn- prop-string
  [properties k]
  (:block/string (get properties k)))


(defn- at-name
  "\"Ada\" -> \"[[@Ada]]\""
  [display-name]
  (str "[[@" display-name "]]"))


(defn- plain-name
  "\"[[@Ada]]\" -> \"Ada\". Tolerates an already-plain name."
  [s]
  (or (common-db/strip-markup s "[[@" "]]") s))


(defn enabled?
  "Reactive - for views only."
  []
  (:notifications @(rf/subscribe [:feature-flags])))


(defn enabled-value?
  "Plain twin of enabled? for imperative callers (see
  athens.subs/feature-flags-value)."
  [app-db]
  (boolean (subs/feature-flag-enabled? app-db :notifications)))


;; Inbox lookup / creation


(defn get-inbox-uid-for-user
  [db at-username]
  (let [page-uid       (common-db/get-page-uid db at-username)
        inbox-document (common-db/get-block-property-document db [:block/uid page-uid])
        inbox-uid      (:block/uid (get inbox-document INBOX-PROP))]
    inbox-uid))


(defn create-comments-inbox
  [db at-username]
  (let [inbox-uid    (common.utils/gen-block-uid)]
    [[(->> (bfs/internal-representation->atomic-ops
             db
             [#:block{:uid        inbox-uid
                      :string     ""
                      :properties {PROP-ENTITY-TYPE
                                   #:block{:string "[[athens/inbox]]"
                                           :uid    (common.utils/gen-block-uid)}}}]
             {:relation   {:page/title INBOX-PROP}
              :page/title at-username})
           (composite/make-consequence-op {:op/type :new-inbox}))]
     inbox-uid]))


(defn create-userpage
  [db at-username]
  (let [new-page-op        [(graph-ops/build-page-new-op db at-username)]
        [comments-inbox-op
         inbox-uid]        (create-comments-inbox db at-username)
        userpage-inbox-op  (concat new-page-op
                                   comments-inbox-op)]
    [userpage-inbox-op inbox-uid]))


(defn get-userpage-data
  ;; Returns {:inbox-uid ... :userpage ... :userpage-inbox-op ...}.
  ;; Someone can be notified without ever having used Athens, so the
  ;; page and/or inbox may need creating first.
  [db userpage]
  (let [at-username          (common-db/strip-markup userpage "[[" "]]")
        user-exists?         (common-db/get-page-uid db at-username)
        [new-userpage-op
         comments-inbox-uid] (when (not user-exists?)
                               (create-userpage db at-username))
        ;; inbox-uid being nil means user page exists but inbox does not
        inbox-uid            (or (get-inbox-uid-for-user db at-username)
                                 comments-inbox-uid)
        [new-inbox-op
         inbox-uid]          (if (not inbox-uid)
                               (create-comments-inbox db at-username)
                               [[] inbox-uid])
        userpage-inbox-op    (concat []
                                     new-userpage-op
                                     new-inbox-op)]
    {:inbox-uid         inbox-uid
     :userpage          userpage
     :userpage-inbox-op userpage-inbox-op}))


;; Creation


(defn- notification-message
  "The notification block's own :block/string - a plain, human-readable
  sentence for anyone inspecting the raw graph. Deliberately contains no
  ((refs)) or [[links]]: the previous version embedded a ref to the
  trigger block, which made every notification block show up in that
  block's own linked references. Nothing renders this string (the
  popover builds its display from the typed record instead), so it has
  no reason to carry markup."
  [type actor body]
  (->> [actor (registry/verb type) body]
       (remove string/blank?)
       (string/join " ")))


(defn- existing-dedupe-keys
  "Dedupe keys of every notification already sitting non-archived in this
  inbox. Archived ones are deliberately excluded: archiving is the user
  saying they're done with that event, so a genuinely new occurrence
  afterwards is allowed to notify again."
  [db inbox-uid]
  ;; The inbox may not exist yet: a recipient who has never been notified
  ;; before has their page and inbox created by ops in this very batch,
  ;; which haven't been transacted at the point this runs. Pulling on a
  ;; lookup ref that doesn't resolve throws, so an inbox that isn't there
  ;; is simply an inbox with nothing in it.
  (if-not (common-db/block-exists? db [:block/uid inbox-uid])
    #{}
    (into #{}
          (comp (map :block/properties)
                (remove #(->bool (prop-string % PROP-IS-ARCHIVED)))
                (keep #(prop-string % PROP-DEDUPE-KEY)))
          (:block/children (common-db/get-block-document db [:block/uid inbox-uid])))))


(defn- new-notification-op
  [{:keys [db inbox-uid type actor body trigger-uid parent-uid dedupe-key]}]
  (->> (bfs/internal-representation->atomic-ops
         db
         [#:block{:uid        (common.utils/gen-block-uid)
                  :string     (notification-message type actor body)
                  :open?      false
                  :properties {PROP-ENTITY-TYPE
                               #:block{:string "[[athens/notification]]"
                                       :uid    (common.utils/gen-block-uid)}
                               PROP-TYPE
                               #:block{:string (registry/->stored type)
                                       :uid    (common.utils/gen-block-uid)}
                               PROP-TRIGGER
                               #:block{:string (str "((" trigger-uid "))")
                                       :uid    (common.utils/gen-block-uid)}
                               PROP-PARENT
                               #:block{:string (str "((" parent-uid "))")
                                       :uid    (common.utils/gen-block-uid)}
                               PROP-AUTHOR
                               #:block{:string (at-name actor)
                                       :uid    (common.utils/gen-block-uid)}
                               PROP-BODY
                               #:block{:string (or body "")
                                       :uid    (common.utils/gen-block-uid)}
                               PROP-DEDUPE-KEY
                               #:block{:string dedupe-key
                                       :uid    (common.utils/gen-block-uid)}
                               PROP-IS-ARCHIVED
                               #:block{:string FALSE-STR
                                       :uid    (common.utils/gen-block-uid)}
                               PROP-IS-READ
                               #:block{:string FALSE-STR
                                       :uid    (common.utils/gen-block-uid)}}}]
         {:block/uid inbox-uid
          :relation  :first})
       (composite/make-consequence-op {:op/type :new-notification})))


(defn build-notification-ops
  "The ONLY way a notification is ever created. Returns a seq of ops
  (possibly empty), never dispatches.

  `recipients` is a seq of \"[[@DisplayName]]\" strings; `trigger-uid` is
  the block the notification is about; `parent-uid` the block to navigate
  to; `body` the trigger's text at this moment (snapshotted, see
  PROP-BODY).

  Four invariants are enforced here, and here only:

  1. The :notifications instance flag gates *creation*, not just the
     bell UI. Previously the flag only hid the popover and one menu
     item, so notification blocks kept accumulating in every mentioned
     user's inbox on instances that had the feature switched off.
  2. Nobody is ever notified about their own action. This is universal,
     not a special case - and it's what makes a single-account instance
     quiet naturally, since every actor-triggered notification on one is
     self-directed. The actor is read from the authenticated account
     rather than taken from the caller, because recipients come from the
     account directory and the comparison has to be like-for-like (see
     events.auth/current-user-display-name).
  3. A recipient who already holds a non-archived notification for the
     same event doesn't get a second one. This is what stops the
     duplicate storm: the debounced autosave re-fires :check-for-mentions
     on every idle pause, so a block containing a mention used to
     generate a fresh notification every few seconds for as long as you
     kept typing in it.
  4. Content comes from the registry, so a type can't be half-added."
  [{:keys [db app-db type actor recipients trigger-uid parent-uid body]}]
  (let [actor       (or (events.auth/current-user-display-name app-db) actor)
        actor-plain (plain-name actor)]
    (when (and (enabled-value? app-db)
               (registry/stored? type)
               (some? trigger-uid))
      (let [dedupe-key (registry/dedupe-key type trigger-uid)]
        (into []
              (comp
                (distinct)
                (remove #(= actor-plain (plain-name %)))
                (keep (fn [recipient]
                        (let [{:keys [inbox-uid userpage-inbox-op]} (get-userpage-data db recipient)]
                          (when (and inbox-uid
                                     (not (contains? (existing-dedupe-keys db inbox-uid) dedupe-key)))
                            (composite/make-consequence-op
                              {:op/type :userpage-notification-op}
                              (concat userpage-inbox-op
                                      [(new-notification-op {:db          db
                                                             :inbox-uid   inbox-uid
                                                             :type        type
                                                             :actor       actor-plain
                                                             :body        body
                                                             :trigger-uid trigger-uid
                                                             :parent-uid  parent-uid
                                                             :dedupe-key  dedupe-key})])))))))
              recipients)))))


;; Reading


(defn notification->record
  "The one place a stored notification becomes a typed map.

  An unrecognized type resolves to nil rather than silently rendering as
  blank text, and a trigger block that no longer exists is reported as
  :deleted? instead of an empty body - both were previously invisible
  failures."
  [db notification]
  (let [{:block/keys [properties uid create]} notification
        type        (registry/from-stored (prop-string properties PROP-TYPE))
        trigger-uid (some-> (prop-string properties PROP-TRIGGER)
                            (common-db/strip-markup "((" "))"))
        parent-uid  (some-> (prop-string properties PROP-PARENT)
                            (common-db/strip-markup "((" "))"))]
    {:uid           uid
     :type          type
     :unknown-type? (nil? type)
     :read?         (->bool (prop-string properties PROP-IS-READ))
     :archived?     (->bool (prop-string properties PROP-IS-ARCHIVED))
     :created-ts    (-> create :event/time :time/ts)
     :author        (plain-name (prop-string properties PROP-AUTHOR))
     :body          (prop-string properties PROP-BODY)
     :trigger-uid   trigger-uid
     :parent-uid    parent-uid
     :parent-title  (some->> parent-uid
                             (conj [:block/uid])
                             (common-db/get-block db)
                             :block/string)
     :deleted?      (or (nil? trigger-uid)
                        (nil? (common-db/get-block db [:block/uid trigger-uid])))}))


;; Reading (reactive)


(defn my-notifications
  "Every notification in `at-username`'s own inbox, as typed records,
  reactive - re-derives whenever the graph changes, local or remote
  alike (see athens.reactive's own docstring on what a reactive pull/q
  actually tracks). Unfiltered: whether a caller wants only the inbox
  tab, only archived, only unread, or everything, is a display concern
  for that caller (see athens.views.notifications.actions' predicates),
  not this function's - keeping the filter out of the query itself is
  what lets the popover's two tabs and delivery.cljs's arrival tracking
  share this one definition of \"what's in my inbox\" instead of each
  reimplementing it with a different filter baked in."
  [db at-username]
  ;; The inbox-uid lookup itself must be reactive, not just the final
  ;; children pull - get-inbox-uid-for-user is a plain (non-reactive)
  ;; d/pull, so a component that mounts before a recipient's first-ever
  ;; notification exists (inbox-uid nil at that point) would pull
  ;; [:block/uid nil] forever after: that pull resolves to nil both
  ;; before and after the inbox is actually created, since nothing about
  ;; a *different*, real inbox-uid ever flows back into it - Reagent's
  ;; reaction only re-renders on a value CHANGE, and nil -> nil is never
  ;; one, so the component would never re-render again for the rest of
  ;; that session. Pulling the userpage itself reactively (by
  ;; [:node/title at-username], which resolves to nil gracefully until
  ;; the page exists - see athens.reactive's own docstring) means the
  ;; transaction that creates the page+inbox is what changes the pulled
  ;; value from nil to a real map, which is what actually triggers the
  ;; re-render.
  (let [userpage       (reactive/get-reactive-node-document [:node/title at-username])
        inbox-uid      (get-in userpage [:block/properties INBOX-PROP :block/uid])
        reactive-inbox (when inbox-uid
                         (reactive/get-reactive-block-document [:block/uid inbox-uid]))]
    (->> (:block/children reactive-inbox)
         ;; :block/uid, not :db/id - the reactive pull vector's own
         ;; :block/children sub-pattern only asks for :block/uid and
         ;; :block/order (see athens.reactive/block-document-pull-vector),
         ;; so :db/id is never present here and reading it silently
         ;; produced nil for every child, which then threw deep inside
         ;; DataScript's entid resolution on the next pull below - a
         ;; crash that only ever showed up once an inbox actually had a
         ;; notification in it.
         (map :block/uid)
         (map #(reactive/get-reactive-block-document [:block/uid %]))
         (mapv #(notification->record db %)))))


;; Writing


(defn set-flag!
  "The one writer of read/archived state. `flag` is :read? or :archived?."
  [uid flag value]
  (let [prop-key (case flag
                   :read?     PROP-IS-READ
                   :archived? PROP-IS-ARCHIVED)]
    (rf/dispatch [:graph/update-in [:block/uid uid] [prop-key]
                  (fn [db prop-uid]
                    [(graph-ops/build-block-save-op db prop-uid (bool->str value))])])))
