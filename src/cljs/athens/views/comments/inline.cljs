(ns athens.views.comments.inline
  (:require
    ["/components/Block/Reactions"   :refer [Reactions]]
    ["/components/Comments/Comments" :refer [CommentContainer CommentAnchor]]
    ["/components/hooks/useVisualViewport" :refer [revealFocusedField]]
    ["/components/Icons/Icons"       :refer [ChevronDownIcon ChevronRightIcon BlockEmbedIcon PencilIcon TrashIcon]]
    ["/components/utils/SimpleAvatar" :refer [SimpleAvatar]]
    ["/timeAgo.js"                   :refer [timeAgo]]
    ["@chakra-ui/react"              :refer [MenuItemGroup MenuItem Button Box MenuSeparator Text VStack HStack Badge]]
    [athens.common-events            :as common-events]
    [athens.common-events.graph.ops  :as graph-ops]
    [athens.common.logging           :as log]
    [athens.common.utils             :as common.utils]
    [athens.db                       :as db]
    [athens.parse-renderer           :as parse-renderer]
    [athens.reactive                 :as reactive]
    [athens.util                     :as util]
    [athens.views.blocks.editor      :as editor]
    [athens.views.blocks.reactions   :as block-reaction]
    [athens.views.comments.core      :as comments.core]
    [clojure.string                  :as str]
    [re-frame.core                   :as rf]
    [reagent.core                    :as r]))


(defn copy-comment-uid
  [uid]
  (let [ref (str "((" uid "))")]
    (util/copy-to-clipboard! ref)
    (util/toast (clj->js {:status "info"
                          :position "top-right"
                          :title "Copied uid to clipboard"}))))


(rf/reg-event-fx
  :comment/remove-comment
  (fn [_ [_ uid]]
    (log/debug ":comment/remove-comment:" uid)
    {:fx [[:dispatch [:resolve-transact-forward (-> (graph-ops/build-block-remove-op @db/dsdb uid)
                                                    (common-events/build-atomic-event))]]]}))


(rf/reg-event-fx
  :comment/edit-comment
  (fn [_ [_ uid]]
    {:fx [[:dispatch [:editing/uid uid :end]]]}))


(rf/reg-event-fx
  :comment/update-comment
  (fn [_ [_ uid string]]
    (log/debug ":comment/update-comment:" uid string)
    {:fx [[:dispatch-n [[:resolve-transact-forward (-> (graph-ops/build-block-save-op @db/dsdb uid string)
                                                       (common-events/build-atomic-event))]
                        [:graph/update-in [:block/uid uid] ["athens/comment/edited"] (fn [db prop-uid]
                                                                                       [(graph-ops/build-block-save-op db prop-uid "")])]
                        [:editing/uid nil]]]]}))


(defn create-menu
  [{:keys [block/uid]} current-user-is-author? user-id]
  [:> MenuItemGroup
   [:> MenuItem {:value "copy-comment-ref" :onClick #(copy-comment-uid uid)}
    [:> BlockEmbedIcon]
    "Copy comment ref"]
   (when current-user-is-author?
     [:> MenuItem {:value "edit" :onClick #(rf/dispatch [:comment/edit-comment uid])}
      [:> PencilIcon]
      "Edit"])
   (when current-user-is-author?
     [:> MenuItem {:value "delete" :onClick #(rf/dispatch [:comment/remove-comment uid])}
      [:> TrashIcon]
      "Delete"])
   [:> MenuItemGroup
    [:> MenuSeparator]
    [block-reaction/reactions-menu-list uid user-id]]])


(defn comment-el
  [{:keys [string block/uid]}]
  (let [current-username  (rf/subscribe [:presence/current-username])
        is-editing        (rf/subscribe [:editing/is-editing uid])
        ;; Plain atom, not r/atom: the native textarea owns the live
        ;; draft (see outline-view-el's identical fix in
        ;; types/default/view.cljs) - a reactive ratom here schedules a
        ;; Reagent render per keystroke, which can replay a stale value
        ;; between consecutive key events and drop characters while
        ;; typing fast.
        value-atom        (atom string)
        feature-flags     (rf/subscribe [:feature-flags])
        ;; Reactions' own identity, not comments'/presence's - see
        ;; reactions.cljs's permission-model comment. Accounts are
        ;; mandatory, so :auth/current-user is always populated here.
        current-user      (rf/subscribe [:auth/current-user])
        show-edit-atom?   (r/atom true)]

    (fn [{:keys [string time author is-followup? edited?] :as item}]
      ;; The draft follows the comment until someone starts to edit it.
      (when-not @is-editing
        (reset! value-atom string))
      (let [linked-refs-count       (count (reactive/get-reactive-linked-references [:block/uid uid]))
            human-timestamp         (timeAgo time)
            current-user-is-author? (= author @current-username)
            reactions-enabled?      (:reactions @feature-flags)
            user-id                 (:user/uid @current-user)
            properties              (:block/properties (reactive/get-reactive-block-document [:block/uid uid]))
            reactions               (and reactions-enabled?
                                         (block-reaction/props->reactions properties))
            menu                    (r/as-element (create-menu item current-user-is-author? user-id))]
        [:> CommentContainer {:menu menu :isFollowUp is-followup? :isEdited edited?}

         ;; if is-followup?, hide byline and avatar
         ;; else show avatar and byline
         (when-not is-followup?
           [:> HStack {:gridArea   "byline"
                       :alignItems "center"
                       :gap 2
                       :lineHeight 1.25}
            [:<>
             [:> SimpleAvatar {:name author :color "#fff" :size "xs"}]
             [:> Text {:fontWeight "semibold"
                       :fontSize   "sm"}
              author]
             [:> Text {:fontSize "xs"
                       :color    "foreground.secondary"}
              human-timestamp]]])

         [:> CommentAnchor {:menu menu
                            ;; Anchor.tsx hardcodes aria-label="Block
                            ;; anchor" as its default; this override
                            ;; (passed through CommentAnchor's boxProps
                            ;; spread) is what makes this button announce
                            ;; itself correctly as a comment's action
                            ;; menu instead, not a block bullet.
                            :aria-label "Comment actions"
                            :w 4
                            :mx 1
                            :mb "auto"
                            :alignSelf "center"
                            :height "1.5em"}]
         [:> Box {:flex "1 1 100%"
                  :gridArea "comment"
                  :alignItems "center"
                  :display "flex"
                  :overflow "hidden"
                  :fontSize "sm"
                  ;; :py 1
                  ;; :ml 1
                  :css {"> *" {:lineHeight 1.5}}}
          ;; In future this should be rendered differently for reply type and ref-type
          (if-not @is-editing
            [:<>
             [athens.parse-renderer/parse-and-render string uid]
             (when edited?
               [:> Text {:fontSize "xs"
                         :as       "span"
                         :ml 2
                         :mb "auto"
                         :color    "foreground.secondary"}
                "(edited)"])]
            (let [block-o           {:block/uid      uid
                                     :block/string   string
                                     :block/children []}
                  blur-fn           #(log/debug "blur-fn")
                  save-fn           #(reset! value-atom %)
                  submit-edit!      (fn [] (rf/dispatch [:comment/update-comment uid @value-atom]))
                  enter-handler     (fn jetsam-enter-handler
                                      [_uid _d-key-down]
                                      (submit-edit!))
                  tab-handler       (fn jetsam-tab-handler
                                      [_uid _embed-id _d-key-down])
                  backspace-handler (fn jetsam-backspace-handler
                                      [_uid _value])
                  delete-handler    (fn jetsam-delete-handler
                                      [_uid _d-key-down])
                  state-hooks       {:save-fn                 blur-fn
                                     :update-fn               #(save-fn %)
                                     :idle-fn                 #(log/debug "idle-fn" (pr-str %))
                                     :read-value              value-atom
                                     :show-edit?              show-edit-atom?
                                     :enter-handler           enter-handler
                                     :enter-key-hint          "done"
                                     ;; Without an override, cmd/ctrl-Enter falls
                                     ;; through to textarea_keydown's generic
                                     ;; TODO-prefix cycling and writes a literal
                                     ;; "{{[[TODO]]}} " into the comment body
                                     ;; (confirmed live). Same markup-leak already
                                     ;; fixed for task titles - see
                                     ;; inline_task_title.cljs's own cmd-enter-handler.
                                     ;; Here cmd-Enter simply means commit, matching
                                     ;; the convention every comparable tool uses.
                                     :cmd-enter-handler       (fn [_uid _d-key-down] (submit-edit!))
                                     :tab-handler             tab-handler
                                     :backspace-handler       backspace-handler
                                     :delete-handler          delete-handler
                                     :default-verbatim-paste? true
                                     :keyboard-navigation?    false
                                     :style                   {:opacity 1
                                                               :background-color "var(--chakra-colors-background-attic)"
                                                               :minHeight "100%"
                                                               :border-radius "var(--chakra-radii-sm)"}}]
              [editor/block-editor block-o state-hooks]))]

         (when (pos? linked-refs-count)
           [:> Badge {:size "xs"
                      :ml 1.5
                      :mr 0
                      :alignSelf "baseline"
                      :lineHeight "1.5"
                      :gridArea "refs"} linked-refs-count])

         (when (and reactions-enabled? reactions)
           [:> Reactions {:reactions        (clj->js reactions)
                          :currentUser      user-id
                          :onToggleReaction (partial block-reaction/toggle-reaction [:block/uid uid])}])]))))


(defn comments-disclosure
  "Chakra layers a recipe's own resolved styles (including ghost's
  built-in :_hover background) inside a CSS @layer; a bare :bg/:borderColor
  passed as a literal prop lands unlayered and always wins regardless of
  selector specificity - that's what was silently killing hover feedback
  here. Deliberately no :_expanded bg override: condition props like
  :_expanded are ALSO literal props under the hood, subject to the exact
  same unlayered-beats-layered problem - live-verified via a hover
  before/after computed-style diff, which showed hover still dead
  specifically in the expanded state once :_expanded {:bg ...} was added.
  It's redundant anyway: the outer card VStack already carries the
  expanded/collapsed bg distinction, and ghost's own recipe bg is already
  transparent, so leaving this button's bg alone renders identically
  while letting the recipe's own layered :_hover work unconditionally."
  [hide? num-comments last-comment]
  [:> Button {:justifyContent "flex-start"
              :alignItems     "flex-start"
              :color          "foreground.secondary"
              :variant        "ghost"
              :size           "xs"
              ;; xs's recipe forces a fixed h:8 (32px), a real height not
              ;; a floor - it doesn't grow for the second snippet line
              ;; below, which then gets clipped by the card VStack's own
              ;; :overflow "hidden". A literal :height here beats the
              ;; recipe's h token the same unlayered-prop-wins way the
              ;; hover fix above does, letting the button grow to fit
              ;; both lines; :minHeight keeps the single-line (no
              ;; last-comment) case at its original height.
              :height         "auto"
              :minHeight      7
              :py             1
              ;; 1 1 auto + minWidth 0, not "1 0 auto": the row now has
              ;; siblings (Resolve/Unfollow), and a flex item that refuses
              ;; to shrink pushed them straight off the edge of a 320px
              ;; rail card. minWidth 0 is what actually lets a flex item
              ;; go narrower than its content so the preview can clamp.
              :flex           "1 1 auto"
              :minWidth       0
              :borderRadius   "none"
              ;; A real ARIA disclosure-button attribute (was entirely
              ;; absent before) - kept for its own sake even though bg no
              ;; longer keys off it.
              :aria-expanded  (not @hide?)
              :css {;; Both keys need a leading `&` to be recognized as a
                    ;; selector at all under Chakra v3's css prop (see
                    ;; AllPagesTable.tsx's columnWidthCss) - without it
                    ;; these silently generated no rules, on top of the
                    ;; opacity itself being (if @hide? 0 0), i.e. always
                    ;; 0 regardless of state, so this divider never
                    ;; rendered in either state.
                    "&::after" {:content "''"
                                :opacity (if @hide? 0 1)
                                :position "absolute"
                                :bottom 0
                                :transition "inherit"
                                :left 9
                                :right 0
                                :borderBottom "1px solid"
                                :borderBottomColor "separator.divider"}
                    "&:hover::after" {:opacity 0}
                    ;; :minHeight above replaces the recipe's touch target.
                    "@media (pointer: coarse)" {:minHeight "44px"}}
              :onClick        #(reset! hide? (not @hide?))}
   ;; v3's Button has no leftIcon prop (v2-only) - a leading child achieves
   ;; the same look.
   (if @hide?
     [:> ChevronRightIcon {:ml 1 :mt "2px"}]
     [:> ChevronDownIcon {:ml 1 :mt "2px"}])
   [:> VStack {:align "flex-start" :gap 0 :flex "1" :minWidth 0}
    [:> HStack
     ;; A bare avatar, not an AvatarGroup of one - a group renders its own
     ;; spacing and ring chrome to separate members it does not have.
     [:> SimpleAvatar {:size "xs" :name (:author last-comment)}]
     [:> Text (str num-comments " comment" (when (not= num-comments 1) "s"))]
     [:> Text {:color "foreground.secondary"}
      (timeAgo (:time last-comment))]]
    ;; Collapsed threads used to be indistinguishable from each other -
    ;; same avatar, same count, same timestamp. last-comment's :string was
    ;; already being passed in and just never rendered.
    ;;
    ;; Only while collapsed, though: the preview is a stand-in for the
    ;; conversation, so once the conversation itself is on screen it is
    ;; redundant. It was not gated at all, so an expanded single-comment
    ;; thread printed that comment twice - once as this snippet and once
    ;; as the real thing, directly below it, word for word.
    (when (and @hide? last-comment)
      [:> Text {:fontSize   "xs"
                :color      "foreground.secondary"
                :lineClamp  1
                :maxWidth   "100%"
                :textAlign  "left"}
       (:string last-comment)])]])


(defn thread-header
  "The disclosure row plus the thread's own lifecycle actions.

  A sibling of the disclosure button rather than a child of it: the
  disclosure is itself a <button>, and a button cannot legally contain
  other buttons - nesting them produces invalid markup that browsers
  recover from unpredictably and that no screen reader can present
  sensibly.

  Resolve is the point of this row. Until now the only way to signal a
  discussion was finished was to delete it, which destroyed the record
  of it having happened; and being @mentioned once subscribed you
  permanently, with nothing anywhere to undo it."
  [hide? num-comments last-comment thread-uid resolved? subscribed? userpage]
  [:> HStack {:className "thread-header reveal-scope"
              :align     "flex-start"
              :gap       0
              ;; Touch-sized actions leave no room for the disclosure beside
              ;; them, so they get a row of their own.
              :css       {"@media (pointer: coarse)" {:flexWrap "wrap"
                                                      "& > :first-child" {:flexBasis "100%"}}}}
   [comments-disclosure hide? num-comments last-comment]
   [:> HStack {:className "thread-actions"
               :flex      "0 0 auto"
               :gap       0
               :pr        1
               :pt        1
               :layerStyle "revealOnHover"
               :transitionProperty "opacity"
               :transitionDuration "fast"}
    [:> Button {:size     "xs"
                :variant  "ghost"
                :color    "foreground.secondary"
                :onClick  #(comments.core/set-thread-resolved! thread-uid (not resolved?))}
     (if resolved? "Reopen" "Resolve")]
    (when subscribed?
      [:> Button {:size     "xs"
                  :variant  "ghost"
                  :color    "foreground.secondary"
                  :onClick  #(comments.core/unsubscribe! thread-uid userpage)}
       "Unfollow"])]])


(defn- keep-composer-in-view
  "Puts a focused composer back on screen when a comment lands above it."
  [_num-comments _composer]
  (let [node (atom nil)]
    (r/create-class
      {:display-name         "keep-composer-in-view"
       :component-did-update (fn [this [_ had]]
                               (let [[_ has] (r/argv this)]
                                 (when (and (< had has)
                                            (.contains @node (.-activeElement js/document)))
                                   (revealFocusedField))))
       :reagent-render       (fn [_num-comments composer]
                               [:div {:ref #(reset! node %)} composer])})))


(defn inline-thread
  "One thread's disclosure + comment list + reply compose box - the
  per-thread unit, stacked N times (plus, sometimes, one more not-yet-
  persisted instance for composing a brand-new thread) by
  inline-comments-panel below. thread-uid nil is that brand-new-thread
  case: no existing thread/comments yet, data is empty, submitting
  dispatches :comment/write-comment with thread-uid nil, which itself
  creates the real thread (see athens.views.comments.core's docstring on
  that event) - the exact same compose-box code path serves both the
  very-first-ever-thread-on-this-block case and the explicit
  \"+ Start new thread\" action, so there's exactly one implementation
  for both, not two."
  [block-uid thread-uid _data _resolved? _subscribed?]
  (let [force-open?     @(rf/subscribe [:comment/thread-editor-open? block-uid thread-uid])
        hide?           (r/atom (not force-open?))
        ;; A new one after each send: the composer's editor is uncontrolled, so
        ;; only a new one comes up empty.
        compose-uid     (r/atom (common.utils/gen-block-uid))
        ;; Plain atom, not r/atom - see comment-el's value-atom above for
        ;; why: a reactive ratom backing a controlled textarea drops
        ;; characters while typing fast.
        value-atom      (atom "")
        show-edit-atom? (r/atom true)]
    (fn [block-uid thread-uid data resolved? subscribed?]
      (let [num-comments (count data)
            ;; :presence/current-username, NOT :username. The latter is
            ;; the legacy per-browser localStorage name - a random figure
            ;; from the greek pantheon assigned once in
            ;; athens.db/default-settings and never synced to the real
            ;; account. This value is written into the thread's members
            ;; and subscribers and used to decide who to notify, so with
            ;; :username it recorded (and then tried to notify) people
            ;; who do not exist - and notifying a name creates that
            ;; user's page, so commenting quietly littered the graph with
            ;; phantom "@Hera"-style pages.
            ;;
            ;; The presence session's username is locked server-side to
            ;; the account's real :user/display-name at hello time and is
            ;; deliberately not client-settable (see
            ;; athens.self-hosted.web.presence/valid-session), which
            ;; makes it the trustworthy one. comment-el in this same file
            ;; already compares authorship against it.
            username     (rf/subscribe [:presence/current-username])
            last-comment (last data)
            ;; hacky way to detect if user just wanted to start a new
            ;; thread, but the compose box's own uid isn't accessible
            ;; globally
            focus-textarea-if-opening-first-time #(when (zero? num-comments)
                                                    (rf/dispatch [:editing/uid @compose-uid]))]

        [:> VStack (merge
                     ;; No :gridArea here - inline-comments-panel's own
                     ;; outer VStack owns "comments" now, since several
                     ;; of these can be stacked as its ordinary children.
                     ;; Every instance claiming the same named grid area
                     ;; used to be harmless when only one ever exsted at
                     ;; once (the pre-multi-thread design) - with several
                     ;; live side by side, it collapsed them all into the
                     ;; same overlapping cell instead of stacking.
                     {:color "foreground.secondary"
                      :flex "1 0 auto"
                      :bg "background.upper"
                      :my 2
                      :borderWidth "1px"
                      :borderStyle "solid"
                      :borderColor "separator.border"
                      :overflow "hidden"
                      :gap 0
                      :borderRadius "md"
                      :align "stretch"
                      ;; The bg/borderColor swap between expanded and
                      ;; collapsed animates instead of snapping
                      ;; (ATHENS_DESIGN_LANGUAGE.md: "animate spatial or
                      ;; state continuity"). Reduced motion is handled
                      ;; globally by the theme's globalCss.
                      :transitionProperty "common"
                      :transitionTimingFunction "ease-out"
                      :transitionDuration "fast"}
                     (when (and @hide? (pos? num-comments))
                       {:bg "transparent"
                        :borderColor "separator.divider"}))

         ;; A pending/not-yet-real thread (num-comments zero, only
         ;; possible for the brand-new-thread case - a real thread always
         ;; has >=1 comment by construction, see :comment/write-comment)
         ;; has no disclosure to show or hide - showing "0 comments" plus
         ;; a nobody-avatar directly above the box you're about to type
         ;; your first-ever comment into was dead chrome at the one
         ;; moment it should be quietest.
         (when (pos? num-comments)
           [thread-header hide? num-comments last-comment thread-uid resolved?
            subscribed? (str "[[@" @username "]]")])

         (when-not @hide?
           [:> Box {:p 2}
            (for [item data]
              ^{:key (:block/uid item)}
              [comment-el item])

            (let [block-o           {:block/uid      @compose-uid
                                     :block/children []}
                  ;; Left empty, a composer that has no thread yet goes away.
                  ;; A thread's own composer is part of the thread.
                  save-fn           #(when (and (zero? num-comments)
                                                (not (seq @value-atom)))
                                       (rf/dispatch [:comment/hide-editor]))
                  update-fn         #(reset! value-atom %)
                  idle-fn           #(log/debug "idle-fn" (pr-str %))
                  submit!           (fn []
                                      (when (not (str/blank? @value-atom))
                                        ;; Passing username because we need the username for other ops before the block is created.
                                        (rf/dispatch [:comment/write-comment block-uid thread-uid @value-atom @username])
                                        (reset! value-atom "")
                                        ;; The next composer is on screen and focused before
                                        ;; the key or tap that sent this one returns, so a
                                        ;; phone keeps its keyboard up.
                                        (reset! compose-uid (common.utils/gen-block-uid))
                                        (r/flush)
                                        (rf/dispatch-sync [:editing/uid @compose-uid])))
                  enter-handler     (fn jetsam-enter-handler
                                      [_uid _d-key-down]
                                      (submit!))
                  tab-handler       (fn jetsam-tab-handler
                                      [_uid _embed-id _d-key-down])
                  backspace-handler (fn jetsam-backspace-handler
                                      [_uid _value])
                  delete-handler    (fn jetsam-delete-handler
                                      [_uid _d-key-down])
                  state-hooks       {:save-fn                 save-fn
                                     :update-fn               update-fn
                                     :idle-fn                 idle-fn
                                     :read-value              value-atom
                                     :show-edit?              show-edit-atom?
                                     :enter-handler           enter-handler
                                     :enter-key-hint          "send"
                                     ;; See comment-el's own cmd-enter-handler
                                     ;; above: without this, cmd/ctrl-Enter writes
                                     ;; a literal "{{[[TODO]]}} " into the comment
                                     ;; being composed.
                                     :cmd-enter-handler       (fn [_uid _d-key-down] (submit!))
                                     :tab-handler             tab-handler
                                     :backspace-handler       backspace-handler
                                     :delete-handler          delete-handler
                                     :default-verbatim-paste? true
                                     :keyboard-navigation?    false
                                     :style                   {:opacity 1}
                                     :placeholder             "Write your comment here"}]
              (focus-textarea-if-opening-first-time)
              [keep-composer-in-view num-comments
               [:> Box {:px                       2
                        :pl                       2
                        :ml                       8
                        :mt                       4
                        :borderRadius             "sm"
                        :bg                       "background.attic"
                        :cursor                   "text"
                        :transitionTimingFunction "ease-in-out"
                        :transitionProperty       "common"
                        :transitionDuration       "fast"
                        :css                       {".block-content" {:p 1}}
                        :shadow                   "focusPlaceholder"
                        :_focusWithin             {:shadow "focus"}}
                ^{:key @compose-uid}
                [editor/block-editor block-o state-hooks]]])])]))))


(defn start-new-thread-button
  [block-uid]
  [:> Button {:size     "xs"
              :variant  "ghost"
              :justifyContent "flex-start"
              :color    "foreground.secondary"
              :my 1
              ;; Deliberately borderless. This used to carry a collapsed
              ;; thread's exact border/radius so it would read as a peer
              ;; in the same list - but it isn't a peer, it's the action
              ;; that creates one, and giving an action the same weight
              ;; as the content it acts on flattens the hierarchy. A
              ;; quiet text affordance under the threads reads as what it
              ;; is without competing with them.
              :borderRadius "sm"
              ;; A fresh uid, generated here, client-side, rather than a
              ;; nil sentinel - see athens.views.comments.core's
              ;; :comment/show-editor docstring for why.
              :onClick  #(rf/dispatch [:comment/show-editor block-uid (common.utils/gen-block-uid)])}
   "+ Start new thread"])


(defn inline-comments-panel
  "Stacked, independently-expandable list of every real thread on
  block-uid (threads - a vector of {:block/uid ...} thread maps from
  athens.views.comments.core/get-comment-threads), plus a bare compose
  box for a not-yet-real \"pending\" thread whenever :comment/show-editor
  is currently open for this block at a uid that isn't a real thread yet
  (reached either via the very first \"Add comment\" on this block, or
  \"+ Start new thread\" on a block that already has real threads) - see
  :comment/show-editor's own docstring for why that pending uid is
  stable and client-generated rather than learned after the fact: once
  :comment/write-comment actually creates the real thread at that same
  uid, it starts appearing in threads too, and this pending instance
  naturally stops rendering (avoiding a duplicate) since pending-uid no
  longer satisfies \"not already real.\" Otherwise, once at least one
  real thread already exists and none is pending, a \"+ Start new
  thread\" button."
  [_block-uid _threads]
  ;; Form-2: show-resolved? is per-panel UI state, so it has to be
  ;; created once in the outer closure. Declared in the render body it
  ;; would be rebuilt on every re-render and the toggle would never
  ;; appear to do anything.
  (let [show-resolved? (r/atom false)]
    (fn [block-uid threads]
      (when (comments.core/enabled?)
        (let [show-editor  @(rf/subscribe [:comment/show-editor])
              real-uids    (set (map :block/uid threads))
              pending-uid  (when (= block-uid (:block-uid show-editor))
                             (:thread-uid show-editor))
              pending?     (and pending-uid (not (contains? real-uids pending-uid)))
              ;; Resolved threads leave the default view but stay retrievable
              ;; - resolving is the opposite of deleting, so the record has to
              ;; survive it. thread->record reads straight off the reactive
              ;; property map each thread already carries, so this needs no
              ;; extra query.
              records      (into {} (map (juxt :block/uid comments.core/thread->record)) threads)
              resolved?    #(get-in records [% :resolved?])
              ;; Derived from the reactive record and passed down as an
              ;; argument rather than read live from db/dsdb inside the row.
              ;; dsdb is a plain atom, so dereferencing it creates no reactive
              ;; dependency, and Reagent skips re-rendering a component whose
              ;; arguments are all = - so unfollowing genuinely removed the
              ;; subscriber from the graph while the button carried on
              ;; claiming otherwise.
              me           (str "[[@" @(rf/subscribe [:presence/current-username]) "]]")
              subscribed?  #(contains? (set (get-in records [% :subscribers])) me)
              open-threads (remove #(resolved? (:block/uid %)) threads)
              resolved-n   (- (count threads) (count open-threads))]
          ;; A stable hook for this surface. It renders in two places now -
          ;; inline under the block on narrow viewports, in the margin rail
          ;; on wide ones - so nothing downstream (styles, tests) should be
          ;; identifying it by which ancestor it happens to sit under.
          [:> VStack {:className "comments-panel" :gridArea "comments" :align "stretch" :gap 0}
           ;; One list for the threads and the one being written, so that it
           ;; stays the same component when its first comment makes it real and
           ;; its composer keeps focus.
           (doall
             (for [thread-uid (cond-> (mapv :block/uid (if @show-resolved? threads open-threads))
                                pending? (conj pending-uid))]
               ^{:key thread-uid}
               [inline-thread block-uid thread-uid
                (if (contains? real-uids thread-uid)
                  (comments.core/get-comments-in-thread @db/dsdb thread-uid)
                  [])
                (resolved? thread-uid)
                (subscribed? thread-uid)]))
           (when (pos? resolved-n)
             [:> Button {:size "xs"
                         :variant "ghost"
                         :justifyContent "flex-start"
                         :color "foreground.secondary"
                         :onClick #(swap! show-resolved? not)}
              (str resolved-n " resolved" (if @show-resolved? " · Hide" " · Show"))])
           (when (and (not pending?) (seq threads))
             [start-new-thread-button block-uid])])))))
