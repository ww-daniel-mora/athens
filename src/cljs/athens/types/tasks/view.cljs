(ns athens.types.tasks.view
  "Views for Athens Tasks"
  (:require
    ["/components/Block/BlockFormInput"         :refer [BlockFormInput]]
    ["/components/Block/Taskbox"                :refer [Taskbox]]
    ["/components/Block/TaskCreationField"      :refer [TaskCreationField]]
    ["/components/Block/TaskDatePicker"         :refer [TaskDatePicker]]
    ["/components/Block/TaskEnumPicker"         :refer [TaskEnumPicker]]
    ["/components/Block/TaskSurface"            :refer [TaskSurface]]
    ["/components/Block/TaskTagsInput"          :refer [TaskTagsInput]]
    ["/components/ModalInput/ModalInput"        :refer [ModalInput]]
    ["/components/ModalInput/ModalInputPopover" :refer [ModalInputPopover]]
    ["/components/ModalInput/ModalInputTrigger" :refer [ModalInputTrigger]]
    ["@chakra-ui/react"                         :refer [Box
                                                        Button
                                                        Badge
                                                        Field
                                                        HStack
                                                        Text]]
    ["framer-motion"                            :refer [AnimatePresence]]
    [athens.common-db                           :as common-db]
    [athens.common-events.graph.ops             :as graph-ops]
    [athens.common.utils                        :as common.utils]
    [athens.db                                  :as db]
    [athens.parse-renderer                      :as parser]
    [athens.reactive                            :as reactive]
    [athens.router                              :as router]
    [athens.self-hosted.presence.views          :as presence]
    [athens.types.core                          :as types]
    [athens.types.dispatcher                    :as dispatcher]
    [athens.types.query.shared                  :as query-shared]
    ;; need to require it so its reg-event-db/reg-sub calls actually run
    [athens.types.tasks.creation]
    [athens.types.tasks.handlers                :as handlers]
    [athens.types.tasks.shared                  :as shared]
    [athens.types.tasks.view.inline-task-title  :as inline-task-title]
    [athens.views.blocks.editor                 :as editor]
    [clojure.string                             :as str]
    [goog.functions                             :as gfns]
    [re-frame.core                              :as rf]
    [reagent.core                               :as r]))


;; View

(def ^:private sr-only-style
  "Standard visually-hidden-but-still-in-the-accessibility-tree pattern -
  keeps a real <label for=...> association (screen readers, click-to-focus)
  without rendering visible text. Used instead of dropping Field.Label
  outright in the compact inline property rail; show-label? remains useful
  to callers that render these editors in a labelled context."
  {:position "absolute" :width "1px" :height "1px" :padding 0 :margin "-1px"
   :overflow "hidden" :clip "rect(0,0,0,0)" :whiteSpace "nowrap" :border 0})


(defn- field-label
  [{:keys [show? html-for text]}]
  [:> (.-Label Field) (merge {:html-for html-for} (when-not show? sr-only-style))
   text])


(defn- enum-picker-el
  "Shared by priority/status inline picker rows - a creatable combobox (pick an
  existing value or type a new one to create it) over a task's
  :property/enum-backed field. label is the current value's display
  string (not uid - TaskEnumPicker works in labels, matching its options
  list); on-create-new! generates a fresh uid, appends it as a real
  :property/enum child (shared/create-enum-value!), and immediately
  points the task at it (set-by-uid!) - see shared/create-enum-value!'s
  docstring for why this avoids a reactive-re-read race rather than
  working around one."
  [{:keys [id label options property-title on-select-existing! set-by-uid! on-commit! placeholder]}]
  [:> TaskEnumPicker {:id               id
                      :value            (or label "")
                      :options          (mapv :block/string options)
                      :placeholder      placeholder
                      :onCommit         on-commit!
                      :onSelectExisting on-select-existing!
                      :onCreateNew      (fn [new-label]
                                          (let [new-uid (common.utils/gen-block-uid)]
                                            (shared/create-enum-value! property-title new-label new-uid)
                                            (set-by-uid! new-uid)))}])


(defn task-priority-view
  [parent-block-uid priority-block-uid & {:keys [show-label? on-commit!] :or {show-label? true}}]
  (let [priority-id        (str (random-uuid))
        priority-block     (reactive/get-reactive-block-document [:block/uid priority-block-uid])
        allowed-priorities (shared/find-allowed-priorities)
        priority-string    (:block/string priority-block "(())")
        priority-uid       (subs priority-string 2 (- (count priority-string) 2))
        priority-label     (some #(when (= (:block/uid %) priority-uid) (:block/string %)) allowed-priorities)]
    [:> (.-Root Field) {:display "contents"}
     [field-label {:show? show-label? :html-for priority-id :text "Priority"}]
     [enum-picker-el {:id                  priority-id
                      :label               priority-label
                      :options             allowed-priorities
                      :property-title      ":task/priority"
                      :placeholder         "Select a priority"
                      :on-commit!          on-commit!
                      :on-select-existing! #(handlers/update-task-priority parent-block-uid %)
                      :set-by-uid!         #(handlers/set-priority-by-uid! parent-block-uid %)}]]))


(defn task-assignee-view
  "A search-as-you-type picker against the real user directory (see
  athens.events.users), replacing both the original free-text assignment
  (which let anyone type any string, with no connection to a real account)
  and a later plain-<select> version (which had no filtering and, from
  combining NativeSelectField's :placeholder with a manual value=\"\"
  option, silently rendered two identical blank \"Unassigned\" entries -
  confirmed live). Reuses TaskEnumPicker (creatable? false - there's no
  such thing as \"create a new user\" from a task's assignee field) rather
  than building a second combobox from scratch. Storage format is
  unchanged: assignee is still a [[@DisplayName]] page-ref string, same as
  :task/assignee has always used and the same convention @mentions use -
  only the *input mechanism* changed, again."
  [parent-block-uid assignee-block-uid & {:keys [show-label? on-commit!] :or {show-label? true}}]
  (let [assignee-id     (str (random-uuid))
        assignee-block  (reactive/get-reactive-block-document [:block/uid assignee-block-uid])
        directory       @(rf/subscribe [:users/directory])
        assignee-string (:block/string assignee-block "")
        assignee-label  (or (common-db/strip-markup assignee-string "[[@" "]]") "")]
    [:> (.-Root Field) {:display "contents"}
     [field-label {:show? show-label? :html-for assignee-id :text "Assignee"}]
     ;; "Unassigned" is a real, selectable option (not just the empty-state
     ;; placeholder) - the combobox has no built-in "clear" gesture, and a
     ;; task that's already assigned needs an explicit, discoverable way
     ;; back to unassigned, the same as the old <select>'s blank option
     ;; gave. Guarded against colliding with a real display name below.
     [:> TaskEnumPicker
      {:id               assignee-id
       :value            assignee-label
       :options          (into (if (some #{"Unassigned"} (map :user/display-name directory)) [] ["Unassigned"])
                                (mapv :user/display-name directory))
       :placeholder      "Unassigned"
       :creatable        false
       :onCommit         on-commit!
       :onSelectExisting (fn [display-name]
                           (let [assignee-ref (if (= display-name "Unassigned") "" (str "[[@" display-name "]]"))]
                             (rf/dispatch [:graph/update-in [:block/uid parent-block-uid] [":task/assignee"]
                                           (fn [db uid] [(graph-ops/build-block-save-op db uid assignee-ref)])])
                             (when-not (str/blank? assignee-ref)
                               (rf/dispatch [:notification-for-assigned-task parent-block-uid assignee-ref]))))}]]))


(defn task-tags-view
  "Tags have no shared :property/enum vocabulary the way status/priority do
  (see shared/find-task-tags) - each task's tags are just that task's own
  children, so this reads/writes directly against parent-block-uid rather
  than going through enum-picker-el. knownTags (shared/find-all-known-tags,
  every distinct tag used anywhere in the graph) drives TaskTagsInput's own
  search-as-you-type suggestion dropdown. Each tag is a real Athens page
  (see handlers/update-task-tags) - onTagClick navigates there, same as
  clicking any other [[link]]."
  [parent-block-uid & {:keys [show-label?] :or {show-label? true}}]
  (let [tags-id (str (random-uuid))
        tags    (shared/find-task-tags parent-block-uid)]
    [:> (.-Root Field) {:display "contents"}
     [field-label {:show? show-label? :html-for tags-id :text "Tags"}]
     [:> TaskTagsInput {:id        tags-id
                        :value     tags
                        :knownTags (shared/find-all-known-tags)
                        :onChange  #(handlers/update-task-tags parent-block-uid %)
                        :onTagClick (fn [tag e] (router/navigate-page tag e))}]]))


(defn task-due-date-view
  [parent-block-uid due-date-block-uid & {:keys [show-label?] :or {show-label? true}}]
  (let [due-date-id    (str (random-uuid))
        due-date-block (reactive/get-reactive-block-document [:block/uid due-date-block-uid])
        due-date-str   (:block/string due-date-block "")]
    [:> (.-Root Field) {:display "contents"}
     [field-label {:show? show-label? :html-for due-date-id :text "Due Date"}]
     [:> TaskDatePicker {:id       due-date-id
                         :value    due-date-str
                         :onChange (fn [new-iso]
                                     (rf/dispatch [:graph/update-in [:block/uid parent-block-uid] [":task/due-date"]
                                                   (fn [db uid] [(graph-ops/build-block-save-op db uid new-iso)])]))}]]))


(defn- task-status-view-v2
  "Self-contained flag check (rather than threading a param through every
  call site) so the checkbox can never accidentally end up exposing the
  full status menu just because one particular caller forgot to gate it -
  confirmed live this was already happening: every call site here passed
  the full 5-value status list unconditionally, so the chevron/dropdown
  quick-menu rendered regardless of the :tasks flag."
  [_task-uid _status-uid]
  (let [status-options (->> (shared/find-allowed-statuses)
                            (map (fn [{:block/keys [string]}]
                                   string)))
        status         (r/atom nil)]
    (fn task-status-view-v2-render
      [task-uid status-uid]
      (let [status-block   (reactive/get-reactive-block-document [:block/uid status-uid])
            tasks-enabled? (:tasks @(rf/subscribe [:feature-flags]))]
        (reset! status (:block/string status-block))
        ^{:key @status}
        [:> Taskbox {:status         @status
                     :options        status-options
                     :showStatusMenu tasks-enabled?
                     :onClick        #(.stopPropagation %)
                     :onChange       #(handlers/update-task-status task-uid %)}]))))


;; Inline creation mode - see the Tasks-unification plan. /todo and /task
;; both hand a fresh, empty task shell here (via
;; athens.types.tasks.creation's :tasks.creation/creating? flag) instead of
;; the normal collapsed task-el row, so the first fill-in happens right in
;; the block rather than behind a popover. Which fields get offered depends
;; on the creation :mode (see athens.types.tasks.creation's docstring):
;; :minimal (/todo) is title-only; :full (/task) tabs through everything.

(def full-creation-steps [:title :assignee :tags :due-date :priority])
(def minimal-creation-steps [:title]) ;; /todo: title only


(defn- creation-steps-for-mode
  [mode]
  (if (= mode :minimal) minimal-creation-steps full-creation-steps))


(defn- step-wrapper-id
  [block-uid step]
  (str "task-creating-" (name step) "-" block-uid))


(defn- animated-field
  "Each newly-revealed step fades and slides in rather than just popping
  into place, and the active step gets the dashed-outline treatment agreed
  on in the task-madlibs mockup. The actual CSS lives in
  TaskCreationField.tsx, not here - confirmed live that Chakra style props
  merged together at runtime from a CLJS map (as this used to do directly
  on a Box) never became real CSS at all, even on an already-working
  motion.div-as-Chakra-component pattern (see sidebar-task-el's rows) -
  only literal, per-instance JSX props on a real component reliably
  resolve to CSS in this codebase."
  [{:keys [id wide?]} active? child]
  [:> TaskCreationField {:id id :active active? :wide wide?}
   child])


(defn- focus-step!
  "Title is a real block-editor textarea - inline-task-title's own nested
  editor/block-editor instance, keyed by the :task/title child's uid, not
  the parent task's. A raw autosize/registered-node lookup + .focus (the
  same path auto-complete-slash/slash-item-click uses) doesn't work here
  the way it does there: that call site's target block is already being
  edited (the user was just typing in it), so its textarea is already
  mounted and registered. The title's textarea has never existed at all -
  editor/block-editor only renders a <textarea> when
  [:editing/is-editing title-uid] is true, and nothing here was ever
  making that true, so registered-node could never find a real node to
  focus (confirmed live: the row rendered with zero height and no content
  whatsoever - not even the read-only span - until some unrelated
  interaction like a mouse-enter happened to trigger a re-render that
  mounted it by accident). Dispatching :editing/uid is the actual fix, not
  a substitute for the direct-focus approach: it flips :editing/is-editing
  true (mounting the textarea) *and* fires the :editing/focus effect,
  which already retries across animation frames until the now-mounting
  node actually exists (see athens.effects/focus-editing-target!) - the
  same two-part job focus-step! was trying to do by hand, worse, with no
  retry at all.
  Every other step is a plain Chakra input/select somewhere inside its own
  wrapper div; rather than assume which exact DOM node Zag/Ark-UI hangs its
  own id on internally (unverified without a live browser), just grab the
  first focusable control inside a wrapper div this code owns and controls
  the id of directly."
  [block-uid step]
  (if (= step :title)
    (let [title-uid (-> (common-db/get-block-document @db/dsdb [:block/uid block-uid])
                        :block/properties (get ":task/title") :block/uid)]
      (when title-uid
        (rf/dispatch [:editing/uid title-uid])))
    (some-> (.getElementById js/document (step-wrapper-id block-uid step))
            (.querySelector "input, select")
            .focus)))


(defn- field-pill
  "Compact, already-tabbed-past field display for task-creating-el - the
  task-madlibs-mockup.html row shows every committed field as a small
  pill inline in the row (assignee/due-date/tags/priority), not left as
  full-size form controls once you've moved on from them. Reuses the same
  Badge look task-el's own collapsed/saved row already uses for tags and
  priority (see task-el below) rather than inventing a third visual
  language for the same kind of chip. dashed+muted for an unset default
  (\"Unassigned\", \"No due date\", ...), matching the mockup's own
  .pill.dashed treatment for defaults. on-click (2-arity, matching
  athens.router/navigate-page's own signature) is for tags specifically -
  a real page to navigate to; other field kinds pass nothing."
  [{:keys [empty? content on-click]}]
  [:> Badge {:size        "sm"
             :variant     (if empty? "outline" "subtle")
             :borderStyle (when empty? "dashed")
             :color       (when empty? "foreground.tertiary")
             :whiteSpace  "nowrap"
             :cursor      (when on-click "pointer")
             :onClick     on-click}
   content])


(defn- assignee-pill
  "Plain name, no avatar - confirmed live the avatar+badge pairing this
  used to render (a SimpleAvatar initials circle directly beside a
  separate Badge, 1px apart, with no text-overflow handling on the badge)
  clipped into what looked like two garbled, overlapping elements under
  the same width pressure the metadata rail's other pills sit under. Also
  matches this rework's own documented intent - TaskSurface.stories.tsx's
  metadata-rail story already shows assignee as plain text, no avatar."
  [assignee-label]
  (if (str/blank? assignee-label)
    [field-pill {:empty? true :content "Unassigned"}]
    [field-pill {:content assignee-label}]))


(defn- due-date-pill
  [due-date-display]
  (if (str/blank? due-date-display)
    [field-pill {:empty? true :content "No due date"}]
    [field-pill {:content due-date-display}]))


(defn- tags-pill
  [tags]
  (if (empty? tags)
    [field-pill {:empty? true :content "No tags"}]
    [:> HStack {:gap 1 :flexWrap "wrap"}
     (doall
       (for [tag tags]
         ^{:key tag} [field-pill {:content tag :on-click #(router/navigate-page tag %)}]))]))


(defn- priority-pill
  [priority]
  [field-pill {:content priority}])


(defn- saved-step-wrapper-id
  [block-uid step]
  (str "task-editing-" (name step) "-" block-uid))


(defn- focus-saved-step!
  [block-uid step]
  (if (= step :title)
    (focus-step! block-uid :title)
    (some-> (.getElementById js/document (saved-step-wrapper-id block-uid step))
            (.querySelector "input, select")
            .focus)))


(defn- task-creating-el
  [_this block-data _callbacks]
  (let [block-uid (:block/uid block-data)
        step-idx  (r/atom 0)]
    (r/create-class
      {:display-name "task-creating-el"

       :reagent-render
       (fn [_this _block-data callbacks]
         (let [mode          @(rf/subscribe [:tasks.creation/mode block-uid])
               creation-steps (creation-steps-for-mode mode)
               props        (-> [:block/uid block-uid] reactive/get-reactive-block-document :block/properties)
               title-uid    (or (-> props (get ":task/title") :block/uid)
                                @(rf/subscribe [:tasks.creation/title-uid block-uid]))
               assignee-uid (-> props (get ":task/assignee") :block/uid)
               due-date-uid (-> props (get ":task/due-date") :block/uid)
               priority-uid (-> props (get ":task/priority") :block/uid)
               status-uid   (-> props (get ":task/status") :block/string (common-db/strip-markup "((" "))"))
               ;; Resolved display strings for the pill views below - same
               ;; derivation task-el uses for its own saved/collapsed row.
               assignee-label   (-> props (get ":task/assignee") :block/string (common-db/strip-markup "[[@" "]]"))
               due-date-display (some-> (-> props (get ":task/due-date") :block/string)
                                        (common-db/strip-markup "[[" "]]")
                                        shared/format-due-date-for-display)
               tags             (shared/find-task-tags block-uid)
               clear-creation-state!  #(rf/dispatch [:tasks.creation/finish! block-uid])
               finish-creation-state! #(rf/dispatch [:tasks.creation/finish! block-uid title-uid])
               submit-title!          (fn [value]
                                        (rf/dispatch
                                          [:graph/update-in [:block/uid block-uid] [":task/title"]
                                           (fn [db uid]
                                             [(graph-ops/build-block-save-op db uid value)])
                                           {:on-success [[:tasks.creation/finish! block-uid title-uid]]}]))
               ;; Enter/Tab-to-finish should leave the cursor somewhere
               ;; real once the row collapses, the same as Enter on any
               ;; other block does - re-dispatching :editing/uid re-mounts
               ;; the now-collapsed title's own block-editor instance in
               ;; edit mode (same mechanism as focus-step!'s step
               ;; navigation) and fires :editing/focus's retrying focus
               ;; effect. Without this, a second Enter right after
               ;; submitting had nothing focused to act on, so
               ;; inline-task-title's create-sibling-after-task! path -
               ;; already correct for an *existing* saved task - never got
               ;; a chance to fire. Not used by cancel! below: cancelling
               ;; deletes title-uid along with every other :task/*
               ;; property, so focusing it here would just retry against a
               ;; node that will never mount.
               finish!      finish-creation-state!
               cancel!      #(do (handlers/cancel-task-creation! block-uid) (clear-creation-state!))
               advance!     (fn []
                              (if (< @step-idx (dec (count creation-steps)))
                                (do (swap! step-idx inc)
                                    (r/after-render #(focus-step! block-uid (nth creation-steps @step-idx))))
                                (finish!)))
               ;; Symmetric with advance! - steps back to the previous field
               ;; instead of forward, matching every other Tab-sequenced form
               ;; on the web. No-op at step 0 (title): there's nothing before
               ;; it to go back to, same as advance! has nowhere to go from
               ;; the last step but finish!.
               retreat!     (fn []
                              (when (pos? @step-idx)
                                (swap! step-idx dec)
                                (r/after-render #(focus-step! block-uid (nth creation-steps @step-idx)))))
               ;; Blurring the currently-focused field first triggers each
               ;; field's own existing blur-driven save/commit (Title and
               ;; Tags both already save on blur; the rest already dispatch
               ;; on every change, so this is a harmless no-op for them) -
               ;; reuses that instead of building a second, bespoke
               ;; force-commit path per field type.
               blur-current! #(some-> js/document.activeElement .blur)
               ;; Title used to share one capture-phase handler with every
               ;; other step, wrapping them all in a single HStack under
               ;; TaskSurface's :title slot - the reason that slot never
               ;; wrapped onto a second line the way :metadata does
               ;; (confirmed live: the Priority step, the widest
               ;; accumulation of pills, visibly overflowed instead of
               ;; wrapping). task-el (the saved/editing side, below) already
               ;; solves this by splitting title into :title and every other
               ;; step into :metadata, each with its own key handling -
               ;; title advances via inline-task-title's own :tab-handler/
               ;; :esc-handler hooks (handle-escape in textarea_keydown.cljs
               ;; already supports an :esc-handler override, the same
               ;; extension point :tab-handler/:cmd-enter-handler use), the
               ;; rest via a plain bubble-phase onKeyDown on the :metadata
               ;; HStack. This mirrors that split exactly.
               title-tab-handler (fn [_uid _embed-id d-key-down]
                                   (blur-current!)
                                   (if (:shift d-key-down)
                                     (retreat!) ;; no-op at step 0, same as every other step's Shift+Tab-at-first-step
                                     (advance!)))
               title-esc-handler (fn [_e _uid] (cancel!))
               on-metadata-key-down
               (fn [e]
                 (case (.-key e)
                   ;; The browser reports Shift+Tab as key "Tab" too (only
                   ;; .shiftKey distinguishes it) - confirmed live this was
                   ;; silently falling into the same advance! branch as a
                   ;; plain Tab, so Shift+Tab moved forward instead of back.
                   "Tab"     (do (.preventDefault e) (.stopPropagation e) (blur-current!)
                                 (if (.-shiftKey e) (retreat!) (advance!)))
                   "Enter"   (do (.preventDefault e) (.stopPropagation e) (blur-current!) (finish!))
                   "Escape"  (do (.preventDefault e) (.stopPropagation e) (cancel!))
                   nil))]
           [:> TaskSurface
            {:creating true
             :status (r/as-element [task-status-view-v2 block-uid status-uid])
             :title (r/as-element
                      [animated-field {:wide? true}
                       (= @step-idx 0)
                       [inline-task-title/inline-task-title
                        (assoc callbacks
                          :submit-fn submit-title!
                          :auto-focus? true
                          :tab-handler title-tab-handler
                          :esc-handler title-esc-handler)
                        block-uid title-uid ":task/title" "Title" true false]])
             ;; Once step-idx has moved past a field, it collapses to a
             ;; compact pill (field-pill/*-pill above) instead of staying
             ;; at full size - matching task-madlibs-mockup.html, where
             ;; every committed field in the row is a small pill, not a
             ;; form control left open. No visible Field.Label either
             ;; (:show-label? false) - the mockup's real block row never
             ;; shows one, only its illustrative step-by-step scaffolding
             ;; does.
             :metadata
             (when (>= @step-idx 1)
               (r/as-element
                 [:> HStack {:gap 1.5
                             :align "center"
                             :flexWrap "wrap"
                             :onKeyDown on-metadata-key-down}
                  [:> AnimatePresence {:initial false}
                   ^{:key "assignee"}
                   (if (> @step-idx 1)
                     [assignee-pill assignee-label]
                     [animated-field {:id (step-wrapper-id block-uid :assignee)} true
                      [task-assignee-view block-uid assignee-uid :show-label? false]])
                   (when (>= @step-idx 2)
                     ^{:key "tags"}
                     (if (> @step-idx 2)
                       [tags-pill tags]
                       [animated-field {:id (step-wrapper-id block-uid :tags)} true
                        [task-tags-view block-uid :show-label? false]]))
                   (when (>= @step-idx 3)
                     ^{:key "due-date"}
                     (if (> @step-idx 3)
                       [due-date-pill due-date-display]
                       [animated-field {:id (step-wrapper-id block-uid :due-date)} true
                        [task-due-date-view block-uid due-date-uid :show-label? false]]))
                   (when (>= @step-idx 4)
                     ^{:key "priority"}
                     [animated-field {:id (step-wrapper-id block-uid :priority)} true
                      [task-priority-view block-uid priority-uid :show-label? false]])]]))}]))})))


(defn task-el
  [_this block-data _callbacks _is-ref?]
  (let [block-uid (:block/uid block-data)]
    (fn [this block-data callbacks]
      (if @(rf/subscribe [:tasks.creation/creating? block-uid])
        [task-creating-el this block-data callbacks]
        (let [block          (-> [:block/uid block-uid] reactive/get-reactive-block-document)
              props          (:block/properties block)
              title-uid      (-> props (get ":task/title") :block/uid)
              assignee-uid   (-> props (get ":task/assignee") :block/uid)
              priority-uid   (-> props (get ":task/priority") :block/uid)
              due-date-uid   (-> props (get ":task/due-date") :block/uid)
              status-uid     (-> props (get ":task/status") :block/string
                                 (common-db/strip-markup "((" "))"))
              assignee-label (-> props (get ":task/assignee") :block/string
                                 (common-db/strip-markup "[[@" "]]"))
              priority       (-> [:block/uid (-> props (get ":task/priority") :block/string
                                               (common-db/strip-markup "((" "))"))]
                                 reactive/get-reactive-block-document
                                 :block/string)
              due-date       (some-> (-> props (get ":task/due-date") :block/string
                                          (common-db/strip-markup "[[" "]]"))
                                      shared/format-due-date-for-display)
              tags           (shared/find-task-tags block-uid)
              tasks-enabled? (:tasks @(rf/subscribe [:feature-flags]))
              edit-step-idx  @(rf/subscribe [:tasks.editing/step block-uid])
              editor-open?   (some? edit-step-idx)
              metadata?      (and tasks-enabled?
                                  (or editor-open?
                                      (not (str/blank? assignee-label))
                                      (seq tags)
                                      due-date
                                      priority))
              focus-title?   @(rf/subscribe [:tasks.creation/pending-focus? block-uid title-uid])
              blur-current!  #(some-> js/document.activeElement .blur)
              open-step!     (fn [idx]
                               (rf/dispatch-sync [:tasks.editing/set-step! block-uid idx])
                               (r/after-render
                                 #(focus-saved-step! block-uid (nth full-creation-steps idx))))
              finish-editing! (fn []
                                (rf/dispatch-sync [:tasks.editing/set-step! block-uid nil])
                                (r/after-render #(focus-saved-step! block-uid :title)))
              advance!       (fn []
                               (if (< edit-step-idx (dec (count full-creation-steps)))
                                 (open-step! (inc edit-step-idx))
                                 (do
                                   (rf/dispatch-sync [:tasks.editing/set-step! block-uid nil])
                                   (rf/dispatch [:down block-uid 0]))))
              retreat!       (fn []
                               (if (> edit-step-idx 1)
                                 (open-step! (dec edit-step-idx))
                                 (finish-editing!)))
              on-property-key-down
              (fn [e]
                (case (.-key e)
                  "Tab" (do (.preventDefault e)
                            (.stopPropagation e)
                            (blur-current!)
                            (if (.-shiftKey e) (retreat!) (advance!)))
                  "Enter" (do (.preventDefault e)
                              (.stopPropagation e)
                              (blur-current!)
                              (finish-editing!))
                  "Escape" (do (.preventDefault e)
                               (.stopPropagation e)
                               (finish-editing!))
                  nil))
              title-callbacks
              (cond-> (assoc callbacks
                        :tab-handler
                        (fn [_uid _embed-id d-key-down]
                          (if (:shift d-key-down)
                            (do
                              (blur-current!)
                              (rf/dispatch [:up block-uid :end]))
                            (open-step! 1))))
                focus-title?
                (assoc :auto-focus? true
                       :on-focus #(rf/dispatch-sync [:tasks.creation/focus-complete! block-uid title-uid])))]
          [:> TaskSurface
           {:density "inline"
            :editing editor-open?
            :status (r/as-element [task-status-view-v2 block-uid status-uid])
            :title (r/as-element
                     [:> Box {:lineHeight "base"
                              :cursor "text"}
                      [inline-task-title/inline-task-title
                       title-callbacks block-uid title-uid ":task/title" "Title" true false]])
            :metadata
            (when metadata?
              (r/as-element
                [:> HStack {:gap 1.5
                            :align "center"
                            :flexWrap "wrap"
                            :onKeyDown on-property-key-down}
                 (if (= edit-step-idx 1)
                   [animated-field {:id (saved-step-wrapper-id block-uid :assignee)} true
                    [task-assignee-view block-uid assignee-uid
                     :show-label? false :on-commit! finish-editing!]]
                   (when-not (str/blank? assignee-label)
                     [assignee-pill assignee-label]))
                 (if (= edit-step-idx 2)
                   [animated-field {:id (saved-step-wrapper-id block-uid :tags)} true
                    [task-tags-view block-uid :show-label? false]]
                   (when (seq tags)
                     [tags-pill tags]))
                 (if (= edit-step-idx 3)
                   [animated-field {:id (saved-step-wrapper-id block-uid :due-date)} true
                    [task-due-date-view block-uid due-date-uid :show-label? false]]
                   (when due-date
                     [due-date-pill due-date]))
                 (if (= edit-step-idx 4)
                   [animated-field {:id (saved-step-wrapper-id block-uid :priority)} true
                    [task-priority-view block-uid priority-uid
                     :show-label? false :on-commit! finish-editing!]]
                   (when priority
                     [priority-pill priority]))]))}])))))


(defn task-ref-el
  [ref-uid]
  (let [{:block/keys [properties]} (reactive/get-reactive-block-document [:block/uid ref-uid])
        title                      (-> properties
                                       (get ":task/title")
                                       :block/string)
        status-uid                 (-> properties
                                       (get ":task/status")
                                       :block/string
                                       (common-db/strip-markup "((" "))"))]
    [:> TaskSurface
     {:density "reference"
      :status (r/as-element [task-status-view-v2 ref-uid status-uid])
      :title (r/as-element
               [:> Button {:variant "unstyled"
                           :className "task-title"
                           :fontWeight "normal"
                           :whiteSpace "normal"
                           :minWidth "0"
                           :display "inline"
                           :textAlign "start"
                           :justifyContent "start"
                           :height "auto"
                           :borderRadius "none"
                           :lineHeight "1.4"
                           :cursor "alias"
                           :onClick (fn [e]
                                      (.. e stopPropagation)
                                      (router/navigate-uid ref-uid e))}
                [parser/parse-and-render title]])}]))


(defn zoomed-in-view-el
  [_this block-data _callbacks]
  (let [parent-block-uid    (:block/uid block-data)
        props               (:block/properties (reactive/get-reactive-block-document [:block/uid parent-block-uid]))
        title-uid           (-> props (get ":task/title") :block/uid)
        title-block         (reactive/get-reactive-block-document [:block/uid title-uid])
        title-str           (or (:block/string title-block) "")
        local-value         (r/atom title-str)
        _invalid-prop-str?  (and (str/blank? title-str)
                                 (not (nil? title-str)))
        save-fn             (fn
                              ([]
                               (rf/dispatch [:graph/update-in [:block/uid parent-block-uid] [":task/title"]
                                             (fn [db uid] [(graph-ops/build-block-save-op db uid @local-value)])]))
                              ([e]
                               (let [new-value (-> e .-target .-value)]
                                 (reset! local-value new-value)
                                 (rf/dispatch [:graph/update-in [:block/uid parent-block-uid] [":task/title"]
                                               (fn [db uid] [(graph-ops/build-block-save-op db uid new-value)])])
                                 (rf/dispatch [:block/save {:uid    parent-block-uid
                                                            :string new-value}]))))
        update-fn           #(reset! local-value %)
        idle-fn             (gfns/debounce #(do
                                              (save-fn))
                                           2000)
        read-value          local-value
        show-edit?          (r/atom true)
        blur-and-save!      (fn [d-key-down]
                              (save-fn)
                              (some-> (:target d-key-down) .blur))
        custom-key-handlers {:enter-handler (fn [_uid d-key-down] (blur-and-save! d-key-down))
                             :tab-handler   (fn [_uid _embed-id d-key-down] (blur-and-save! d-key-down))}
        state-hooks         (merge {:save-fn                 save-fn
                                    :idle-fn                 idle-fn
                                    :update-fn               update-fn
                                    :read-value              read-value
                                    :show-edit?              show-edit?
                                    :default-verbatim-paste? true
                                    :keyboard-navigation?    true
                                    :navigation-uid          parent-block-uid
                                    ;; TODO here we add styles
                                    :style                   {}}
                                   custom-key-handlers)]
    [editor/block-editor {:block/uid (or title-uid
                                         ;; NOTE: temporary magic, stripping `:task/` 🤷‍♂️
                                         (str "tmp-" (subs (or ":task/title" "")
                                                           (inc (.indexOf (or ":task/title" "") "/")))
                                              "-uid-" (common.utils/gen-block-uid)))}
     state-hooks]))


(defn- card-view-el
  "Board/kanban card content for a task. No status shown - it's implied
  by the kanban column, per ATHENS_DESIGN_LANGUAGE.md's board density.
  Title is inline-editable via the same ModalInput popover pattern
  query/kanban.cljs's own card already reviewed and shipped. The metadata
  rail reuses the exact assignee/tags/due-date/priority pills the inline
  density's saved (non-editing) metadata rail already renders (see above)
  - only for set values, matching 'saved views omit empty optional
  fields' from the design language doc. Previously (in
  athens.types.query.kanban, before this consolidation) due-date and tags
  weren't shown at all, and priority/assignee were plain text, not these
  pills - this is the actual delight increment, made possible entirely by
  components that already existed."
  [uid _context]
  (let [props          (:block/properties (reactive/get-reactive-block-document [:block/uid uid]))
        title          (or (-> props (get ":task/title") :block/string) "")
        assignee-label (-> props (get ":task/assignee") :block/string
                           (common-db/strip-markup "[[@" "]]"))
        priority       (-> [:block/uid (-> props (get ":task/priority") :block/string
                                         (common-db/strip-markup "((" "))"))]
                           reactive/get-reactive-block-document
                           :block/string)
        due-date       (some-> (-> props (get ":task/due-date") :block/string
                                    (common-db/strip-markup "[[" "]]"))
                                shared/format-due-date-for-display)
        tags           (shared/find-task-tags uid)
        has-metadata?  (or (not (str/blank? assignee-label)) (seq tags) due-date priority)]
    [:> TaskSurface
     {:density "board"
      :title (r/as-element
               [:> ModalInput {:autoFocus true}
                [:> ModalInputTrigger
                 [:> Text {:fontWeight    "medium"
                           :onPointerDown #(.stopPropagation %)
                           :lineHeight    "short"} [parser/parse-and-render title uid]]]
                [:> ModalInputPopover {:preventScroll false}
                 [:> BlockFormInput {:size "md"
                                     :isMultiline true
                                     :onPointerDown #(.stopPropagation %)}
                  [query-shared/title-editor uid title]
                  [presence/inline-presence-el uid]]]])
      :metadata
      (when has-metadata?
        (r/as-element
          [:<>
           (when-not (str/blank? assignee-label) [assignee-pill assignee-label])
           (when (seq tags) [tags-pill tags])
           (when due-date [due-date-pill due-date])
           (when priority [priority-pill priority])]))}]))


(defrecord TaskView
  []

  types/BlockTypeProtocol

  (text-view
    [_this block-data _attr]
    (str "Task: " (:block/uid block-data)))


  (inline-ref-view
    [_this _block-data _attr ref-uid _uid _callbacks _with-breadcrumb?]
    (task-ref-el ref-uid))


  (outline-view
    [_this block-data callbacks]
    [task-el _this block-data callbacks false])


  (supported-transclusion-scopes
    [_this]
    #{:embed})


  (transclusion-view
    [this _block-el block-uid callbacks transclusion-scope]
    (let [supported-trans (types/supported-transclusion-scopes this)]
      (if-not (contains? supported-trans transclusion-scope)
        (throw (ex-info (str "Invalid transclusion scope: " (pr-str transclusion-scope)
                             ". Supported transclusion types: " (pr-str supported-trans))
                        {:supported-transclusion-scopes supported-trans
                         :provided-transclusion-scope   transclusion-scope}))
        (let [block (reactive/get-reactive-block-document [:block/uid block-uid])]
          [task-el this block callbacks true]))))


  (zoomed-in-view
    [_this block-data _callbacks]
    [zoomed-in-view-el _this block-data _callbacks])


  (supported-breadcrumb-styles
    [_this]
    #{:string})


  (breadcrumbs-view
    [_this _block-data _callbacks _breadcrumb-style])


  (card-view
    [_this uid context]
    [card-view-el uid context]))


(defmethod dispatcher/block-type->protocol "[[athens/task]]" [_k _args-map]
  (TaskView.))
