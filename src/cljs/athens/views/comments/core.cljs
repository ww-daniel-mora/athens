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
    [athens.features.notifications.core :as notifications]
    [athens.lib.links.core :as links]
    [re-frame.core :as rf]))


(defn enabled?
  []
  (:comments @(rf/subscribe [:feature-flags])))


;; Property and entity-type names. Every read and write of a thread or
;; comment property goes through one of these - a bare string literal
;; anywhere else is a bug. Same single-source-of-truth reasoning as
;; athens.features.notifications.impl.inbox's own PROP-* block, which this
;; deliberately mirrors: the names were previously repeated as literals
;; across a dozen call sites in this file alone, so a rename could
;; silently half-apply.

(def PROP-THREADS     ":comment/threads")
(def PROP-ENTITY-TYPE ":entity/type")
(def PROP-MEMBERS     "athens/comment-thread/members")
(def PROP-SUBSCRIBERS "athens/comment-thread/subscribers")
(def PROP-EDITED      "athens/comment/edited")


(def PROP-RESOLVED
  "Whether this thread is done with. Absence means unresolved: every
  thread that existed before resolve did, and every newly created one,
  simply has no such property, so nothing needs migrating or
  backfilling - see resolved?, which is the only reader."
  "athens/comment-thread/resolved")


(def TYPE-COMMENT "[[athens/comment]]")
(def TYPE-THREAD  "[[athens/comment-thread]]")


;; Booleans are stored as the strings "true"/"false" - the same
;; convention notifications' is-read/is-archived already use. Confining
;; that to one pair of functions is what keeps a mistyped comparison
;; (= v true) from silently reading as false somewhere.

(defn- ->bool
  [s]
  (= s "true"))


(defn- bool->str
  [b]
  (if b "true" "false"))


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


;; Whether conversations are DISPLAYED - a browser-local preference,
;; persisted under :athens/persist like every other personal display
;; setting. It used to live at the root of app-db, which meant it
;; silently reset to true on every single reload; a user who turned
;; comments off found them back the next time they opened Athens, with
;; no indication why.
;;
;; It governs display only. Whether a block HAS discussion is not a
;; preference - see athens.views.blocks.core's CommentChip, which
;; renders regardless of this value. Before that split existed, turning
;; comments off made a block with an active thread completely
;; indistinguishable from one without.
;;
;; Absent means on, so nothing needs migrating for anyone who has never
;; touched the toggle.
(defn show-comments-value
  [db]
  (not (false? (get-in db [:athens/persist :settings :show-comments?]))))


(rf/reg-sub
  :comment/show-comments?
  (fn [db [_]]
    (show-comments-value db)))


(rf/reg-event-fx
  :comment/toggle-comments
  (fn [{:keys [db]} [_]]
    (let [now-on? (not (show-comments-value db))]
      (cond-> {:dispatch [:settings/update-in [:show-comments?] now-on?]}
        ;; Turning display off also closes any open composer. Without
        ;; this, "Hide comments" visibly did nothing on the block you had
        ;; most recently commented on: :comment/show-editor is not
        ;; cleared after a comment is submitted (the box stays open for
        ;; the next reply), and show-panel? deliberately lets an open
        ;; composer override the preference - so the panel stayed on
        ;; screen. "Hide" has to mean hide.
        (not now-on?) (assoc :db (assoc db :comment/show-editor nil))))))


(rf/reg-event-fx
  :comment/reveal-threads
  ;; Clicking a block's comment chip must always be able to get you to
  ;; the conversation, including when display is currently switched off -
  ;; otherwise the marker advertises something the UI then refuses to
  ;; show. block-uid is accepted (and unused) so the rail can later focus
  ;; this specific block's thread rather than merely revealing the panel.
  (fn [_ [_ _block-uid]]
    {:dispatch [:settings/update-in [:show-comments?] true]}))


(defn show-panel?
  "The one place both render call sites decide whether to show a block's
  comment panel.

  An explicitly opened composer always renders: you just asked for it, so
  a display preference set earlier should not silently swallow the
  request. Existing threads render only when display is on.

  The two call sites used to spell this out separately and had drifted
  into disagreeing - the outline suppressed even an open composer, the
  zoomed block page did not - so the same block answered \"show
  comments?\" differently depending on where you looked at it."
  [show-comments? show-editor? threads]
  (boolean (or show-editor?
               (and show-comments? (seq threads)))))


(defn thread-child->comment
  [comment-block]
  (let [{:block/keys [uid string create properties]} comment-block]
    {:block/uid uid
     :string    string
     :author    (-> create :event/auth :presence/id)
     :author-uid (:event/user create)
     :time      (-> create :event/time :time/ts)
     :edited?   (boolean (get properties PROP-EDITED))}))


(defn mine?
  "Checks whether an account made a comment. A comment from before there were accounts
  has only a name."
  [{:user/keys [uid display-name]} {:keys [author author-uid]}]
  (if author-uid
    (= author-uid uid)
    (and (some? author) (= author display-name))))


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
  (and uid (= TYPE-THREAD (common-db/get-entity-type db [:block/uid uid]))))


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
  (let [container (get (common-db/get-block-property-document db [:block/uid parent-block-uid]) PROP-THREADS)]
    (cond
      (nil? container)                        []
      (thread-entity? db (:block/uid container)) [container]
      :else                                   (->> (:block/children container)
                                                   (filter #(thread-entity? db (:block/uid %)))))))


(defn thread-entity-map?
  [thread-block]
  (= TYPE-THREAD (-> thread-block :block/properties (get PROP-ENTITY-TYPE) :block/string)))


(defn threads-from-properties
  "Same discovery logic/shape as get-comment-threads, but operating on an
  already-fetched :block/properties map instead of doing its own
  DataScript read - for render call sites that already have this
  reactively in scope (athens.features.graph.core/block has a property's
  :block/children, and their own :block/properties, recursively and live). Both render call sites in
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
  (let [container (get properties PROP-THREADS)]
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
  (let [[existing-uid path-ops] (graph-ops/build-path db parent-block-uid [PROP-THREADS])]
    (if (thread-entity? db existing-uid)
      (let [new-container-uid (common.utils/gen-block-uid)]
        [new-container-uid
         (into path-ops
               [(graph-ops/build-block-new-op db new-container-uid
                                              {:block/uid parent-block-uid :relation :last})
                (graph-ops/build-block-move-op db existing-uid
                                               {:block/uid new-container-uid :relation :first})
                (graph-ops/build-block-move-op db new-container-uid
                                               {:block/uid parent-block-uid :relation {:page/title PROP-THREADS}})])])
      [existing-uid path-ops])))


(defn new-comment
  [db thread-uid comment-string]
  (let [comment-uid (common.utils/gen-block-uid)]
    {:comment-uid comment-uid
     :comment-op  (->> (bfs/internal-representation->atomic-ops db
                                                                [#:block{:uid    comment-uid
                                                                         :string comment-string
                                                                         :properties
                                                                         {PROP-ENTITY-TYPE #:block{:string TYPE-COMMENT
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
                                                                                 {PROP-ENTITY-TYPE #:block{:string TYPE-THREAD
                                                                                                           :uid    (common.utils/gen-block-uid)}
                                                                                  PROP-MEMBERS     #:block{:string   ""
                                                                                                           :uid      members-prop-uid
                                                                                                           :children [#:block{:string (links/page-link (str "@" author))
                                                                                                                              :uid    (common.utils/gen-block-uid)}]}
                                                                                  PROP-SUBSCRIBERS #:block{:string   ""
                                                                                                           :uid      subs-prop-uid
                                                                                                           :children [#:block{:string (links/page-link (str "@" author))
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


(defn subscribed?
  "Is userpage (\"[[@Name]]\") currently subscribed to this thread?
  The subscribers property has been written on every comment since
  multi-thread landed, but until now nothing ever read it back - being
  @mentioned once subscribed you permanently, with no way out and no way
  to even see that it had happened."
  [db thread-uid userpage]
  (boolean (seq (user-in-thread-as? db PROP-SUBSCRIBERS thread-uid userpage))))


(defn unsubscribe-ops
  "Ops removing userpage from this thread's subscribers, leaving members
  alone - you stop being notified, without being erased from the record
  of who took part.

  Replaces a long-dead `#_`-commented version that could never have
  worked: it threaded a seq into (:block/uid), which returns nil for a
  sequence, then into two literal vectors, and produced a raw
  `:db/retractEntity` datom rather than the atomic graph op every other
  write in this namespace goes through."
  [db thread-uid userpage]
  (->> (user-in-thread-as? db PROP-SUBSCRIBERS thread-uid userpage)
       (keep #(graph-ops/build-block-remove-op db (:block/uid %)))
       vec))


(defn add-user-as-member-or-subscriber?
  [db thread-uid userpage]
  (let [user-member?       (user-in-thread-as? db PROP-MEMBERS thread-uid userpage)
        user-subscriber?   (user-in-thread-as? db PROP-SUBSCRIBERS thread-uid userpage)]
    (cond-> []
      (empty? user-member?)     (concat (add-new-member-or-subscriber-to-thread db thread-uid PROP-MEMBERS userpage))
      (empty? user-subscriber?) (concat (add-new-member-or-subscriber-to-thread db thread-uid PROP-SUBSCRIBERS userpage)))))


;; Thread state
;;
;; One reader (thread->record) and one writer (set-thread-resolved! /
;; unsubscribe!) for everything a thread carries beyond its comments -
;; the same shape athens.features.notifications.impl.inbox settled on, and for
;; the same reason: the stringly-typed round-trip gets converted in
;; exactly one place instead of being re-derived ad hoc per call site.


(defn thread->record
  "The one place a stored thread's block properties become a typed map.

  Takes a thread block as returned by either discovery path -
  get-comment-threads' DataScript read or threads-from-properties'
  reactive pull - since both carry :block/properties for the thread
  block itself."
  [thread-block]
  (let [props   (:block/properties thread-block)
        strings (fn [k] (->> (get props k) :block/children (mapv :block/string)))]
    {:uid         (:block/uid thread-block)
     :resolved?   (->bool (-> props (get PROP-RESOLVED) :block/string))
     :members     (strings PROP-MEMBERS)
     :subscribers (strings PROP-SUBSCRIBERS)}))


(defn thread-resolved?
  "Plain twin of thread->record's :resolved? for imperative callers that
  have a uid rather than an already-fetched thread block."
  [db thread-uid]
  (->bool (:block/string (get-thread-property db thread-uid PROP-RESOLVED))))


(defn set-thread-resolved!
  "The one writer of resolved state. Resolving is deliberately reversible
  and non-destructive - the thread and every comment in it stay exactly
  where they are. Before this existed, deleting the thread was the only
  way to signal a discussion was finished, which destroyed the record of
  it having happened."
  [thread-uid resolved?]
  (rf/dispatch [:graph/update-in [:block/uid thread-uid] [PROP-RESOLVED]
                (fn [db prop-uid]
                  [(graph-ops/build-block-save-op db prop-uid (bool->str resolved?))])]))


(defn unsubscribe!
  "Stop notifying userpage about this thread. See unsubscribe-ops."
  [thread-uid userpage]
  (let [ops (unsubscribe-ops @db/dsdb thread-uid userpage)]
    (when (seq ops)
      (rf/dispatch [:resolve-transact-forward
                    (->> ops
                         (composite/make-consequence-op {:op/type :comment/unsubscribe})
                         common-events/build-atomic-event)]))))


(defn- plain-name
  "\"[[@Ada]]\" -> \"Ada\". Tolerates an already-plain name."
  [s]
  (or (common-db/strip-markup s "[[@" "]]") s))


(defn block-comment-summary
  "What a block's comment chip needs, derived from the same reactive
  :block/properties map the block already has in scope - no extra query,
  so the chip updates live for the same reason thread discovery does
  (see threads-from-properties' docstring).

  nil when the block carries no threads at all, which is the overwhelming
  majority of blocks - callers render nothing in that case."
  [properties]
  (let [threads (threads-from-properties properties)]
    (when (seq threads)
      (let [records (mapv thread->record threads)]
        {:count        (reduce + (map #(count (:block/children %)) threads))
         :thread-count (count threads)
         ;; Members, not comment authors: the recursive properties pull
         ;; carries :block/edits but not :block/create, so a comment's
         ;; own author isn't available down this path - while the thread's
         ;; members property records exactly the same people and is right
         ;; here. Most recent thread first, so the stack leads with
         ;; whoever is currently active.
         :participants (->> (reverse records)
                            (mapcat :members)
                            (map plain-name)
                            (remove clojure.string/blank?)
                            distinct
                            vec)
         :unresolved?  (boolean (some (complement :resolved?) records))}))))


;; Notifications

(defn get-subscribers-for-notifying
  [db thread-uid]
  (map :block/string (:block/children (get-thread-property db thread-uid PROP-SUBSCRIBERS))))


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
  (mapv #(links/page-link (str "@" (:user/display-name %)))
        (users/directory-value app-db)))


(defn get-all-mentions
  [app-db block-string exclude]
  (filter
    #(when (and (clojure.string/includes? block-string %)
                (not= % (links/page-link (str "@" exclude))))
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


(defn comment-notification-recipients
  "Everyone who should hear about a new comment: the thread's subscribers,
  anyone [[@mentioned]] in the comment itself, and - only on a thread's
  first comment - the author of the block being commented on.

  Previously the block-author case built its own separate notification
  op alongside the subscribers' one. Both were constructed from the same
  pre-transaction snapshot, so neither could see the other's pending
  write: a block author who was also a subscriber got two notifications
  for a single comment. Collecting every recipient into one set and
  making one call removes that by construction."
  [db app-db thread-uid author comment-string block-author thread-exists?]
  (cond-> (set (concat (get-subscribers-for-notifying db thread-uid)
                       (get-all-mentions app-db comment-string author)))
    (and (not thread-exists?)
         (not= author block-author))
    (conj (links/page-link (str "@" block-author)))))


(defn- block-author
  [db uid]
  (-> (common-db/get-block-document db [:block/uid uid]) :block/create :event/auth :presence/id))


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
          block-author                               (block-author @db/dsdb uid)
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
                                                       (add-user-as-member-or-subscriber? @db/dsdb thread-uid (links/page-link (str "@" author))))
          add-block-author-as-sub-and-mem            (when (and
                                                             (not= author block-author)
                                                             (not thread-exists?))
                                                       (concat []
                                                               (add-new-member-or-subscriber-to-prop-uid @db/dsdb thread-members-uid (links/page-link (str "@" block-author)))
                                                               (add-new-member-or-subscriber-to-prop-uid @db/dsdb thread-subs-uid (links/page-link (str "@" block-author)))))
          ;; The comment does not wait for the pages of those who hear about it. Who is
          ;; not here is told apart from it.
          {recipients true later false}              (group-by notifications/all-here?
                                                               (comment-notification-recipients @db/dsdb app-db thread-uid author
                                                                                                comment-string block-author thread-exists?))
          notification-op                            (notifications/notification-ops
                                                       {:db          @db/dsdb
                                                        :app-db      app-db
                                                        :type        :comment
                                                        :recipients  recipients
                                                        :trigger-uid comment-uid
                                                        :parent-uid  uid
                                                        :body        comment-string})
          ops                                        (concat add-author-as-mem-or-subs
                                                             new-thread-op
                                                             [comment-op]
                                                             add-mentions-in-str-as-mem-subs-op
                                                             add-block-author-as-sub-and-mem
                                                             notification-op)

          comment-notif-op                           (composite/make-consequence-op {:op/type :comment-notif-op}
                                                                                    ops)
          event                                     (common-events/build-atomic-event comment-notif-op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]
            (when (seq later)
              [:dispatch (notifications/notify {:type        :comment
                                                :recipients  later
                                                :trigger-uid comment-uid
                                                :parent-uid  uid})])]})))
