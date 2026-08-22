(ns athens.views.comments.core
  (:require
    [athens.common-db :as common-db]
    [athens.common-events :as common-events]
    [athens.common-events.bfs :as bfs]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.common.utils :as common.utils]
    [athens.db :as db]
    [athens.events.users :as users]
    [athens.views.notifications.core  :refer [get-userpage-data new-notification]]
    [re-frame.core :as rf]))


(defn enabled?
  []
  (:comments @(rf/subscribe [:feature-flags])))


;; :comment/show-editor holds {:block-uid ... :thread-uid ...} (or nil) -
;; still exactly one compose box open globally at a time (matching the
;; pre-multi-thread behavior), just now disambiguated by which thread's
;; box it is too, since a block can have more than one now. thread-uid
;; is ALWAYS a real uid, generated client-side by whichever UI action
;; opened this box (the "Add comment" menu item, or "+ Start new
;; thread") - even before that thread necessarily exists yet. This is
;; deliberate, not incidental: a stable identity chosen up front is what
;; lets a not-yet-real "pending new thread" compose instance become the
;; real thread's own instance seamlessly once :comment/write-comment
;; actually creates it (the same uid appears in
;; athens.views.comments.core/get-comment-threads' live result once
;; it's real), rather than the UI needing to learn a handler-generated
;; uid after the fact and re-key itself.
(rf/reg-sub
  :comment/show-editor
  (fn [db _]
    (:comment/show-editor db)))


(rf/reg-sub
  :comment/show-editor?
  (fn [db [_ block-uid]]
    (= block-uid (:block-uid (:comment/show-editor db)))))


(rf/reg-sub
  :comment/thread-editor-open?
  (fn [db [_ block-uid thread-uid]]
    (= {:block-uid block-uid :thread-uid thread-uid} (:comment/show-editor db))))


(rf/reg-event-fx
  :comment/show-editor
  (fn [{:keys [db]} [_ block-uid thread-uid]]
    {:db (assoc db :comment/show-editor {:block-uid block-uid :thread-uid thread-uid})}))


(rf/reg-event-fx
  :comment/hide-editor
  (fn [{:keys [db]} [_]]
    {:db (assoc db :comment/show-editor nil)}))


(rf/reg-sub
  :comment/show-comments?
  (fn [db [_]]
    (= true (:comment/show-comments? db))))


(rf/reg-event-db
  :comment/toggle-comments
  (fn [db [_]]
    (update db :comment/show-comments? not)))


(defn thread-child->comment
  [comment-block]
  (let [{:block/keys [uid string create properties]} comment-block]
    {:block/uid uid
     :string    string
     :author    (-> create :event/auth :presence/id)
     :time      (-> create :event/time :time/ts)
     :edited?   (boolean (get properties "athens/comment/edited"))}))


(defn add-is-follow-up?
  [comments-data]
  (let [is-followups (for [i (range (count comments-data))]
                       (let [prev-item (nth comments-data (dec i) nil)
                             curr-item (nth comments-data i)
                             {prev-author :author prev-time :time} prev-item
                             {curr-author :author curr-time :time} curr-item
                             time-delta (- curr-time prev-time)
                             ;; hard-code to 30 minutes for now (* 1000 60 30)
                             greater-than-time-delta? (> time-delta 1800000)]
                         {:is-followup? (cond
                                          (zero? i) false
                                          greater-than-time-delta? false
                                          (and (= prev-author curr-author)
                                               (seq prev-author)
                                               (seq curr-author)) true
                                          :else false)}))]
    (mapv merge comments-data is-followups)))


(defn get-comments-in-thread
  [db thread-uid]
  (->> (common-db/get-block-document db [:block/uid thread-uid])
       :block/children
       (map thread-child->comment)
       add-is-follow-up?))


(defn thread-entity?
  [db uid]
  (and uid (= "[[athens/comment-thread]]" (common-db/get-entity-type db [:block/uid uid]))))


(defn get-comment-threads
  "Every real comment thread attached to parent-block-uid, in creation
  order. Handles two shapes: the current one, where the \":comment/threads\"
  property is a container block whose children are threads, and the
  legacy pre-multi-thread shape, where the property's own block directly
  IS the one thread (comments hang straight off its own :block/children).
  A legacy block keeps rendering exactly as it always has here - it only
  gets reshaped into the container form on demand, the first time a
  second thread is actually requested (see :comment/write-comment)."
  [db parent-block-uid]
  (let [container (get (common-db/get-block-property-document db [:block/uid parent-block-uid]) ":comment/threads")]
    (cond
      (nil? container)                        []
      (thread-entity? db (:block/uid container)) [container]
      :else                                   (->> (:block/children container)
                                                    (filter #(thread-entity? db (:block/uid %)))))))


(defn thread-entity-map?
  [thread-block]
  (= "[[athens/comment-thread]]" (-> thread-block :block/properties (get ":entity/type") :block/string)))


(defn threads-from-properties
  "Same discovery logic/shape as get-comment-threads, but operating on an
  already-fetched :block/properties map instead of doing its own
  DataScript read - for render call sites that already have this
  reactively in scope (reactive/get-reactive-block-document's
  recursive-properties-document-pull-vector, reactive.cljs:136-142,
  pulls a property's :block/children, and their own :block/properties,
  recursively and live). Both render call sites in
  athens.views.blocks.core already destructure this exact properties
  map for other reasons, so thread discovery becomes reactive as a side
  effect of reading it here instead of a snapshot - a newly created
  second thread is now guaranteed to appear without depending on an
  incidental re-render from something else.

  Deliberately narrower than get-comment-threads: this only makes
  *thread discovery* reactive. Each thread's own comment list is still
  fetched via the existing get-comments-in-thread's own @db/dsdb
  snapshot read (unchanged pre-existing behavior, not a regression from
  this) - the recursive pull's nested shape doesn't carry :block/create
  (only :block/edits), which get-comments-in-thread's shaping needs for
  each comment's author/timestamp, so reusing it there isn't a safe
  drop-in without separately extending that pull vector."
  [properties]
  (let [container (get properties ":comment/threads")]
    (cond
      (nil? container)              []
      (thread-entity-map? container) [container]
      :else                         (->> (:block/children container)
                                          (filter thread-entity-map?)))))


(defn resolve-thread-container-ops
  "Resolves (creating ops for, if needed) the container uid a NEW thread
  should be added under, for parent-block-uid - see get-comment-threads'
  docstring for the two shapes this bridges. Returns [container-uid ops].

  Legacy reshape (existing-uid IS a thread, so its own :block/children
  are already real comments - can't just add a sibling thread there):
  stand up a new container as a plain temporary child of the parent
  block first (:block/new can't target the \":comment/threads\" slot
  directly while it's still occupied), move the legacy thread out of
  that slot and into the new container (which frees the slot), then
  move the new container itself into the now-vacant slot. All three are
  real graph moves - the legacy thread's own comments/members/
  subscribers travel with it untouched, nothing is deleted or copied.

  ops must land (in order) before any op that adds a thread under
  container-uid - callers splice them into the front of the same flat
  ops list :comment/write-comment already builds and dispatches as one
  atomic composite event. This relies on the same within-one-composite
  sequential-resolution guarantee that function's other steps already
  depend on (e.g. today's new-thread-op landing before comment-op
  references it as a parent) - confirmed by reading
  resolve-transact!'s doseq in common_events/resolver/atomic.cljc: each
  atomic op in a composite is resolved and transacted against a db that
  already reflects every prior op in the same composite, not a single
  static snapshot."
  [db parent-block-uid]
  (let [[existing-uid path-ops] (graph-ops/build-path db parent-block-uid [":comment/threads"])]
    (if (thread-entity? db existing-uid)
      (let [new-container-uid (common.utils/gen-block-uid)]
        [new-container-uid
         (into path-ops
               [(graph-ops/build-block-new-op db new-container-uid
                  {:block/uid parent-block-uid :relation :last})
                (graph-ops/build-block-move-op db existing-uid
                  {:block/uid new-container-uid :relation :first})
                (graph-ops/build-block-move-op db new-container-uid
                  {:block/uid parent-block-uid :relation {:page/title ":comment/threads"}})])])
      [existing-uid path-ops])))


(defn new-comment
  [db thread-uid comment-string]
  (let [comment-uid (common.utils/gen-block-uid)]
    {:comment-uid comment-uid
     :comment-op  (->> (bfs/internal-representation->atomic-ops db
                                                                [#:block{:uid    comment-uid
                                                                         :string comment-string
                                                                         :properties
                                                                         {":entity/type" #:block{:string "[[athens/comment]]"
                                                                                                 :uid    (common.utils/gen-block-uid)}}}]
                                                                {:block/uid thread-uid
                                                                 :relation  :last})
                       (composite/make-consequence-op {:op/type :new-comment}))}))


(defn new-thread
  [db thread-uid thread-name block-uid author]
  (let [members-prop-uid  (common.utils/gen-block-uid)
        subs-prop-uid     (common.utils/gen-block-uid)
        new-thread-op     (->> (bfs/internal-representation->atomic-ops db
                                                                        [#:block{:uid    thread-uid
                                                                                 :string thread-name
                                                                                 :properties
                                                                                 {":entity/type"                       #:block{:string "[[athens/comment-thread]]"
                                                                                                                               :uid    (common.utils/gen-block-uid)}
                                                                                  "athens/comment-thread/members"      #:block{:string   ""
                                                                                                                               :uid      members-prop-uid
                                                                                                                               :children [#:block{:string (str "[[@" author "]]")
                                                                                                                                                  :uid    (common.utils/gen-block-uid)}]}
                                                                                  "athens/comment-thread/subscribers"  #:block{:string   ""
                                                                                                                               :uid      subs-prop-uid
                                                                                                                               :children [#:block{:string (str "[[@" author "]]")
                                                                                                                                                  :uid    (common.utils/gen-block-uid)}]}}}]
                                                                        {:block/uid block-uid
                                                                         :relation  :last})
                               (composite/make-consequence-op {:op/type :new-thread}))]
    {:members-prop-uid     members-prop-uid
     :subscribers-prop-uid subs-prop-uid
     :new-thread-op        new-thread-op}))


(defn get-thread-property
  [db thread-uid property-name]
  (get (common-db/get-block-property-document db [:block/uid thread-uid]) property-name))


(defn user-in-thread-as?
  [db member-or-subscriber thread-uid userpage]
  (filter
    #(= userpage (:block/string %))
    (:block/children (get-thread-property db thread-uid member-or-subscriber))))


(defn add-new-member-or-subscriber-to-thread
  [db thread-uid property-name userpage]
  (let [thread-prop-uid   (:block/uid (get-thread-property db thread-uid property-name))]
    (bfs/internal-representation->atomic-ops db
                                             [#:block{:uid    (common.utils/gen-block-uid)
                                                      :string  userpage}]
                                             {:block/uid thread-prop-uid
                                              :relation  :last})))


(defn add-new-member-or-subscriber-to-prop-uid
  [db thread-prop-uid userpage]
  (bfs/internal-representation->atomic-ops db
                                           [#:block{:uid    (common.utils/gen-block-uid)
                                                    :string  userpage}]
                                           {:block/uid thread-prop-uid
                                            :relation  :last}))


#_(defn unsubscribe-from-thread
    [db thread-uid userpage]
    (->> (:block/children (get-thread-property db thread-uid "athens/comment-thread/subscribers"))
         (filter #(= userpage (:block/string %)))
         (:block/uid)
         [:block/uid]
         [:db/retractEntity]))


(defn add-user-as-member-or-subscriber?
  [db thread-uid userpage]
  (let [user-member?       (user-in-thread-as? db "athens/comment-thread/members" thread-uid userpage)
        user-subscriber?   (user-in-thread-as? db "athens/comment-thread/subscribers" thread-uid userpage)]
    (cond-> []
      (empty? user-member?)     (concat (add-new-member-or-subscriber-to-thread db thread-uid "athens/comment-thread/members" userpage))
      (empty? user-subscriber?) (concat (add-new-member-or-subscriber-to-thread db thread-uid "athens/comment-thread/subscribers" userpage)))))


;; Notifications

(defn get-subscribers-for-notifying
  [db thread-uid author]
  (->> (:block/children (get-thread-property db thread-uid "athens/comment-thread/subscribers"))
       (filter #(not= (:block/string %) (str "[[@" author "]]")))
       (map #(:block/string %))))


(defn create-notification-op-for-users
  ;; Find all the subscribed members to the thread
  ;; If the user does not have a userpage or inbox we create it
  ;; Find the uid of the inbox for these notifications for all the subscribers
  ;; Create a notification for all the subscribers, apart from the subscriber who wrote the comment.
  [{:keys [db parent-block-uid notification-for-users author trigger-block-uid notification-type]}]
  (let [subscriber-data (map
                          #(get-userpage-data db %)
                          notification-for-users)
        notifications   (mapv
                          #(let [{:keys [inbox-uid userpage userpage-inbox-op]}  %]
                             (composite/make-consequence-op {:op/type :userpage-notification-op}
                                                            (concat userpage-inbox-op
                                                                    [(new-notification {:db                          db
                                                                                        :inbox-block-uid             inbox-uid
                                                                                        :notification-position       :first
                                                                                        :notification-type           notification-type
                                                                                        :notification-state          "unread"
                                                                                        :notification-trigger-uid    trigger-block-uid
                                                                                        :notification-trigger-parent parent-block-uid
                                                                                        :notification-trigger-author author
                                                                                        :notification-for-user       userpage})])))
                          subscriber-data)
        ops              notifications]
    ops))


(defn athens-users
  "[[@DisplayName]] for every active account in the user directory (see
  athens.events.users - fetched once per session, covers every real
  account, not a hardcoded guess). Accounts are mandatory as of this
  session's identity work, so there's no anonymous/no-accounts-configured
  mode to fall back to here.

  app-db is threaded in by every caller rather than subscribed here -
  this and get-all-mentions below are only ever called from imperative
  event-handler code (:comment/write-comment in this file,
  :check-for-mentions in athens.events), never a Reagent render pass, so
  rf/subscribe has no reaction to attach to here - see the fuller
  writeup on athens.views.blocks.textarea-keydown/textarea-key-down,
  fixed the same way first."
  [app-db]
  (mapv #(str "[[@" (:user/display-name %) "]]")
        (users/directory-value app-db)))


(defn get-all-mentions
  [app-db block-string exclude]
  (filter
    #(when (and (clojure.string/includes? block-string %)
                (not (= exclude (common-db/strip-markup % "[[@" "]]"))))
       %)
    (athens-users app-db)))


(defn add-mentioned-users-as-member-and-subscriber
  "db here is the DataScript value (as everywhere else in this file);
  app-db is re-frame's app-db, threaded in separately for
  get-all-mentions - see its own docstring for why."
  [db app-db thread-members-uid thread-subs-uid comment-string thread-uid thread-exists? author]
  (if thread-exists?
    (mapcat
      #(add-user-as-member-or-subscriber? @db/dsdb thread-uid %)
      (get-all-mentions app-db comment-string author))
    (mapcat
      #(concat []
               (add-new-member-or-subscriber-to-prop-uid db thread-members-uid %)
               (add-new-member-or-subscriber-to-prop-uid db thread-subs-uid %))
      (get-all-mentions app-db comment-string author))))


(defn create-notification-op-for-comment
  ;; Find all the subscribed members to the thread
  ;; Find the uid of the inbox for these notifications for all the subscribers
  ;; Create a notification for all the subscribers, apart from the subscriber who wrote the comment.
  [db app-db parent-block-uid thread-uid author comment-string comment-block-uid]
  (let [subscribers (if (empty? (get-all-mentions app-db comment-string author))
                      (get-subscribers-for-notifying db thread-uid author)
                      (set (concat (get-subscribers-for-notifying db thread-uid author)
                                   (get-all-mentions app-db comment-string author))))]
    (when subscribers
      (create-notification-op-for-users {:db                     @db/dsdb
                                         :parent-block-uid       parent-block-uid
                                         :notification-for-users subscribers
                                         :author                 author
                                         :trigger-block-uid      comment-block-uid
                                         :notification-type      "athens/notification/type/comment"}))))


(rf/reg-event-fx
  :comment/write-comment
  ;; There is a sequence for how the operations are to be executed because for some ops, information
  ;; related to prior op is needed. The sequence is:
  ;; - If thread-uid isn't already a real thread, create one at exactly
  ;;   that uid, attaching it under this block's (possibly newly created,
  ;;   possibly on-demand-reshaped-from-legacy - see
  ;;   resolve-thread-container-ops) thread container, with the block
  ;;   and the comment author as member and subscriber to the thread.
  ;; - Add comment to the thread.
  ;; - If the comment contains mentions to users not subscribed to the thread, then add them as subscribers and members.
  ;; - If this is not the first comment on the thread then add the author of comment as subscriber and member to the thread.
  ;; - Create notifications for the subscribed members.
  ;;
  ;; thread-uid: which thread to add the comment to - always a real,
  ;; already-generated uid (see :comment/show-editor's own docstring for
  ;; why it's never a nil sentinel); this function checks whether it
  ;; already exists rather than being told, and creates it at exactly
  ;; that uid if not. The caller (the UI, which knows which disclosure/
  ;; compose-box the user is typing into) decides which thread-uid to
  ;; send; this function no longer resolves "the" thread implicitly,
  ;; since a block can have more than one now.
  (fn [{app-db :db} [_ uid thread-uid comment-string author]]
    (let [;; thread-uid is always a real, client-generated uid now (the
          ;; UI picks it up front, before this thread necessarily exists -
          ;; see :comment/show-editor's own docstring for why: a stable
          ;; identity chosen up front is what lets the compose box's
          ;; "pending new thread" instance become the real thread's own
          ;; instance seamlessly once it exists, instead of needing to
          ;; learn a server/handler-generated uid after the fact).
          ;; Existence is checked directly, not inferred from a nil
          ;; sentinel.
          thread-exists?                             (thread-entity? @db/dsdb thread-uid)
          [container-uid container-ops]              (when-not thread-exists?
                                                        (resolve-thread-container-ops @db/dsdb uid))
          block-author                               (-> (common-db/get-block-document @db/dsdb [:block/uid uid])
                                                         :block/create
                                                         :event/auth
                                                         :presence/id)
          {thread-members-uid :members-prop-uid
           thread-subs-uid    :subscribers-prop-uid
           new-thread-op      :new-thread-op}        (when (not thread-exists?)
                                                       (new-thread @db/dsdb thread-uid "" uid author))
          new-thread-op                              (if thread-exists?
                                                       []
                                                       (into container-ops
                                                             [new-thread-op
                                                              (graph-ops/build-block-move-op @db/dsdb thread-uid {:block/uid container-uid
                                                                                                                  :relation  :last})]))
          {comment-uid :comment-uid
           comment-op  :comment-op}                  (new-comment @db/dsdb thread-uid comment-string)
          add-mentions-in-str-as-mem-subs-op         (add-mentioned-users-as-member-and-subscriber @db/dsdb app-db thread-members-uid thread-subs-uid comment-string thread-uid thread-exists? author)
          add-author-as-mem-or-subs                  (when thread-exists?
                                                       (add-user-as-member-or-subscriber? @db/dsdb thread-uid (str "[[@" author "]]")))
          [add-block-author-as-sub-and-mem
           block-author-notification-op]             (when (and
                                                             (not= author block-author)
                                                             (not thread-exists?))
                                                       [(concat []
                                                                (add-new-member-or-subscriber-to-prop-uid @db/dsdb thread-members-uid (str "[[@" block-author "]]"))
                                                                (add-new-member-or-subscriber-to-prop-uid @db/dsdb thread-subs-uid (str "[[@" block-author "]]")))
                                                        (create-notification-op-for-users {:db                     @db/dsdb
                                                                                           :parent-block-uid       uid
                                                                                           :notification-for-users [(str "[[@" block-author "]]")]
                                                                                           :author                 author
                                                                                           :trigger-block-uid      comment-uid
                                                                                           :notification-type      "athens/notification/type/comment"})])
          notification-op                            (create-notification-op-for-comment @db/dsdb app-db uid thread-uid author comment-string comment-uid)
          ops                                        (concat add-author-as-mem-or-subs
                                                             new-thread-op
                                                             [comment-op]
                                                             add-mentions-in-str-as-mem-subs-op
                                                             add-block-author-as-sub-and-mem
                                                             block-author-notification-op
                                                             notification-op)

          comment-notif-op                           (composite/make-consequence-op {:op/type :comment-notif-op}
                                                                                    ops)
          event                                     (common-events/build-atomic-event comment-notif-op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))
