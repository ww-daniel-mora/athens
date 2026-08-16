(ns athens.types.tasks.view
  "Views for Athens Tasks"
  (:require
    ["/components/Block/Taskbox"                :refer [Taskbox]]
    ["/components/Block/TaskCreationField"      :refer [TaskCreationField]]
    ["/components/Block/TaskDatePicker"         :refer [TaskDatePicker]]
    ["/components/Block/TaskEnumPicker"         :refer [TaskEnumPicker]]
    ["/components/Block/TaskTagsInput"          :refer [TaskTagsInput]]
    ["/components/Icons/Icons"                  :refer [PencilIcon]]
    ["/components/ModalInput/ModalInput"        :refer [ModalInput]]
    ["/components/ModalInput/ModalInputPopover" :refer [ModalInputPopover]]
    ["/components/ModalInput/ModalInputTrigger" :refer [ModalInputTrigger]]
    ["/components/utils/SimpleAvatar"            :refer [SimpleAvatar]]
    ["@chakra-ui/react"                         :refer [AvatarGroup
                                                        Box
                                                        Separator
                                                        Button
                                                        Badge
                                                        Flex
                                                        Field
                                                        HStack
                                                        Text
                                                        VStack]]
    ["framer-motion"                            :refer [AnimatePresence]]
    [athens.common-db                           :as common-db]
    [athens.common-events.graph.ops             :as graph-ops]
    [athens.common.utils                        :as common.utils]
    [athens.dates                               :as dates]
    [athens.db                                  :as db]
    [athens.parse-renderer                      :as parser]
    [athens.reactive                            :as reactive]
    [athens.router                              :as router]
    [athens.types.core                          :as types]
    [athens.types.dispatcher                    :as dispatcher]
    ;; need to require it so its reg-event-db/reg-sub calls actually run
    [athens.types.tasks.creation]
    [athens.types.tasks.handlers                :as handlers]
    [athens.types.tasks.shared                  :as shared]
    [athens.types.tasks.view.generic-textarea   :as generic-textarea]
    [athens.types.tasks.view.inline-task-title  :as inline-task-title]
    [athens.views.blocks.editor                 :as editor]
    [clojure.string                             :as str]
    [goog.functions                             :as gfns]
    [re-frame.core                              :as rf]
    [reagent.core                               :as r]
    [tick.core                                  :as t]))


;; View

(def ^:private sr-only-style
  "Standard visually-hidden-but-still-in-the-accessibility-tree pattern -
  keeps a real <label for=...> association (screen readers, click-to-focus)
  without rendering visible text. Used instead of dropping Field.Label
  outright in task-creating-el's inline row (see field-label below): the
  task-madlibs-mockup.html row never shows a field label as visible text,
  but these same view fns are also reused by the saved-task edit popover
  (a real two-column form, task-el's ModalInputPopover below), where the
  visible label stays - show-label? on each fn picks which one renders."
  {:position "absolute" :width "1px" :height "1px" :padding 0 :margin "-1px"
   :overflow "hidden" :clip "rect(0,0,0,0)" :whiteSpace "nowrap" :border 0})


(defn- field-label
  [{:keys [show? html-for text]}]
  [:> (.-Label Field) (merge {:html-for html-for} (when-not show? sr-only-style))
   text])


(defn- enum-picker-el
  "Shared by priority/status popover rows - a creatable combobox (pick an
  existing value or type a new one to create it) over a task's
  :property/enum-backed field. label is the current value's display
  string (not uid - TaskEnumPicker works in labels, matching its options
  list); on-create-new! generates a fresh uid, appends it as a real
  :property/enum child (shared/create-enum-value!), and immediately
  points the task at it (set-by-uid!) - see shared/create-enum-value!'s
  docstring for why this avoids a reactive-re-read race rather than
  working around one."
  [{:keys [id label options property-title on-select-existing! set-by-uid! placeholder]}]
  [:> TaskEnumPicker {:id               id
                      :value            (or label "")
                      :options          (mapv :block/string options)
                      :placeholder      placeholder
                      :onSelectExisting on-select-existing!
                      :onCreateNew      (fn [new-label]
                                          (let [new-uid (common.utils/gen-block-uid)]
                                            (shared/create-enum-value! property-title new-label new-uid)
                                            (set-by-uid! new-uid)))}])


(defn task-status-picker-view
  "The popover form's editable status row - distinct from task-status-view-v2/
  Taskbox, the always-visible pill+quick-menu in the block row itself, which
  keeps its own separate radio-menu UI unchanged."
  [parent-block-uid status-uid]
  (let [status-id       (str (random-uuid))
        allowed-statuses (shared/find-allowed-statuses)
        status-label    (some #(when (= (:block/uid %) status-uid) (:block/string %)) allowed-statuses)]
    [:> (.-Root Field) {:display "contents"}
     [:> (.-Label Field) {:html-for status-id}
      "Status"]
     [enum-picker-el {:id                  status-id
                      :label               status-label
                      :options             allowed-statuses
                      :property-title      ":task/status"
                      :placeholder         "Select a status"
                      :on-select-existing! #(handlers/update-task-status parent-block-uid %)
                      :set-by-uid!         #(handlers/set-status-by-uid! parent-block-uid %)}]]))


(defn task-priority-view
  [parent-block-uid priority-block-uid & {:keys [show-label?] :or {show-label? true}}]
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
  [parent-block-uid assignee-block-uid & {:keys [show-label?] :or {show-label? true}}]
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
                     :position       "relative"
                     :top            "0.2em"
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
  [assignee-label]
  (if (str/blank? assignee-label)
    [field-pill {:empty? true :content "Unassigned"}]
    [:> HStack {:gap 1}
     [:> AvatarGroup [:> SimpleAvatar {:size "2xs" :name assignee-label}]]
     [field-pill {:content assignee-label}]]))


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


(defn- task-creating-el
  [_this block-data _callbacks]
  (let [block-uid (:block/uid block-data)
        step-idx  (r/atom 0)]
    (r/create-class
      {:display-name "task-creating-el"

       :component-did-mount
       (fn [_] (r/after-render #(focus-step! block-uid :title)))

       :reagent-render
       (fn [_this _block-data callbacks]
         (let [mode          @(rf/subscribe [:tasks.creation/mode block-uid])
               creation-steps (creation-steps-for-mode mode)
               props        (-> [:block/uid block-uid] reactive/get-reactive-block-document :block/properties)
               title-uid    (-> props (get ":task/title") :block/uid)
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
               last-step?   (= @step-idx (dec (count creation-steps)))
               next-step    (when-not last-step? (nth creation-steps (inc @step-idx)))
               clear-creation-state! #(rf/dispatch [:tasks.creation/finish! block-uid])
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
               finish!      (fn []
                              (clear-creation-state!)
                              ;; Deferred: dispatched immediately (and
                              ;; still deferred only to r/after-render,
                              ;; Reagent's own render-queue callback), this
                              ;; was silently losing every time -
                              ;; activeElement stayed <body> indefinitely,
                              ;; confirmed live, even though a manual click
                              ;; on the same freshly-collapsed title focuses
                              ;; it correctly. re-frame's own event queue
                              ;; (processing :tasks.creation/finish! itself,
                              ;; which is what actually swaps the rendered
                              ;; component from this one to task-el) and
                              ;; Reagent's render-queue are two separate
                              ;; schedulers - r/after-render alone isn't
                              ;; guaranteed to run after re-frame has
                              ;; actually processed the collapse. A short
                              ;; setTimeout gives both queues real wall-clock
                              ;; time to fully settle first.
                              (js/setTimeout #(rf/dispatch [:editing/uid title-uid]) 50))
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
               on-key-down-capture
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
           [:> VStack {:gridArea "content" :align "stretch" :gap "0.5"}
            [:> HStack {:gap              2
                        :borderRadius     "md"
                        :align            "center"
                        :flexWrap         "wrap"
                        :onKeyDownCapture on-key-down-capture}
             [task-status-view-v2 block-uid status-uid]
             [:> AnimatePresence {:initial false}
              ^{:key "title"}
              [animated-field {:wide? true}
               (= @step-idx 0)
               [inline-task-title/inline-task-title callbacks block-uid title-uid ":task/title" "Title" true false]]
              ;; Once step-idx has moved past a field, it collapses to a
              ;; compact pill (field-pill/*-pill above) instead of staying
              ;; at full size - matching task-madlibs-mockup.html, where
              ;; every committed field in the row is a small pill, not a
              ;; form control left open. No visible Field.Label either
              ;; (:show-label? false) - the mockup's real block row never
              ;; shows one, only its illustrative step-by-step scaffolding
              ;; does.
              (when (>= @step-idx 1)
                ^{:key "assignee"}
                (if (> @step-idx 1)
                  [assignee-pill assignee-label]
                  [animated-field {:id (step-wrapper-id block-uid :assignee)} true
                   [task-assignee-view block-uid assignee-uid :show-label? false]]))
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
                 [task-priority-view block-uid priority-uid :show-label? false]])]]
            [:> Text {:fontSize "2xs" :color "foreground.tertiary" :whiteSpace "nowrap"}
             (str (if next-step (str "Tab → " (name next-step) " · ") "")
                  "Enter to save · Esc to cancel")]]))})))


(defn task-el
  [_this block-data _callbacks _is-ref?]
  (let [block-uid (:block/uid block-data)]
    (fn [this block-data callbacks]
      (if @(rf/subscribe [:tasks.creation/creating? block-uid])
        [task-creating-el this block-data callbacks]
      (let [block            (-> [:block/uid block-uid] reactive/get-reactive-block-document)
            props            (-> block :block/properties)
            title-uid        (-> props (get ":task/title") :block/uid)
            assignee-uid     (-> props (get ":task/assignee") :block/uid)
            priority-uid     (-> props (get ":task/priority") :block/uid)
            description-uid  (-> props (get ":task/description") :block/uid)
            _creator-uid     (-> props (get ":task/creator") :block/uid)
            due-date-uid     (-> props (get ":task/due-date") :block/uid)
            creator          (-> (:block/create block) :event/auth :presence/id)
            time             (-> (:block/create block) :event/time :time/ts)
            created-date     (when time
                               (-> time
                                   t/instant
                                   t/date
                                   (dates/get-day 0)
                                   :title))
            status-uid       (-> props
                                 (get ":task/status")
                                 :block/string
                                 (common-db/strip-markup "((" "))"))
            title            (-> props (get ":task/title") :block/string)
            assignee         (-> props (get ":task/assignee") :block/string (common-db/strip-markup "[[" "]]"))
            priority         (-> [:block/uid  (-> props
                                                  (get ":task/priority")
                                                  :block/string
                                                  (common-db/strip-markup "((" "))"))]
                                 (reactive/get-reactive-block-document)
                                 :block/string)
            description      (-> props (get ":task/description") :block/string)
            due-date-raw     (-> props
                                 (get ":task/due-date")
                                 :block/string
                                 (common-db/strip-markup "[[" "]]"))
            due-date         (some-> due-date-raw shared/format-due-date-for-display)
            tags             (shared/find-task-tags block-uid)
            ;; Option 1 (see the Tasks-unification plan): the :tasks
            ;; instance flag never gates creation or the checkbox itself
            ;; (task-status-view-v2 below is unconditional) - it only gates
            ;; this "extras" layer. Flag off collapses every task down to
            ;; the plain checkbox+title a todo has always been.
            tasks-enabled?     (:tasks @(rf/subscribe [:feature-flags]))
            show-assignee?     tasks-enabled?
            show-description?  tasks-enabled?
            show-priority?     tasks-enabled?
            show-creator?      tasks-enabled?
            show-created-date? tasks-enabled?
            _show-status?      true
            show-due-date?     tasks-enabled?
            show-tags?         tasks-enabled?]
        [:> HStack {:gap                      1
                    :gridArea                 "content"
                    :borderRadius             "md"
                    :alignItems               "baseline"
                    :transitionProperty       "colors"
                    :transitionDuration       "fast"
                    :transitionTimingFunction "ease-in-out"
                    :overflow                 "hidden"
                    :align                    "stretch"}
         [task-status-view-v2 block-uid status-uid]
         [:> Box {:flex       "1 1 100%"
                  :lineHeight "base"
                  :cursor     "text"}
          [inline-task-title/inline-task-title
           callbacks
           block-uid
           title-uid
           ":task/title"
           "Title"
           true
           false]]
         (when tasks-enabled?
         [:> ModalInput {:placement "left-start"
                         :isLazy    true}
          [:> ModalInputTrigger
           [:> Button {:size       "xs"
                       :alignSelf "flex-start"
                       :flex       "1 0 auto"
                       :variant    "ghost"
                       :onClick    #(.. % stopPropagation)
                       :lineHeight "unset"
                       :whiteSpace "unset"
                       :height     "var(--control-height)"
                       :px         2}

            ;; description
            (when (and show-description? description)
              [:> Text {:fontSize "sm" :flexGrow 1 :flexBasis "100%" :m 0 :py 1 :lineHeight 1.4 :color "foreground.secondary"}
               description])

            ;; tasking/assignment
            (when (and show-priority? priority)
              [:> Badge {:size "sm" :variant "primary"}
               priority])
            (when (and show-tags? (seq tags))
              [:> Flex {:gap 1 :flexWrap "wrap"}
               (doall
                 (for [tag tags]
                   ;; Tags are real pages (see handlers/update-task-tags) -
                   ;; stopPropagation first, this whole row is the
                   ;; ModalInputPopover's own click-to-open trigger
                   ;; (its Button above already does the same for itself).
                   ^{:key tag} [:> Badge {:size "sm" :variant "subtle" :cursor "pointer"
                                          :onClick (fn [e] (.stopPropagation e) (router/navigate-page tag e))}
                                tag]))])
            (when (or due-date assignee)
              [:> Flex {:gap 1 :align "center"}
               (when (and show-assignee? assignee)
                 [:> AvatarGroup
                  [:> SimpleAvatar {:size "xs" :name assignee}]])
               (when (and show-due-date? due-date)
                 [:> Text {:fontSize "xs"} due-date])])

            ;; provenance
            [:> Flex {:gap 1 :align "center"}
             (when (and show-creator? creator)
               [:> AvatarGroup
                [:> SimpleAvatar {:size "xs" :name creator}]])
             (when (and show-created-date? created-date)
               [:> Text {:fontSize "xs"} created-date])]
            [:> PencilIcon {:color "foreground.secondary"}]]]
          [:> ModalInputPopover {:popoverContentProps
                                 {:display             "grid"
                                  :onClick             #(.. % stopPropagation)
                                  :gridTemplateColumns "max-content 1fr"
                                  :gap                 2
                                  :py                  2
                                  :px                  4
                                  ;; :maxWidth alone left the value column free to shrink to
                                  ;; whatever the label column needed, cramming the combobox/
                                  ;; date-picker fields down to ~90px and truncating their
                                  ;; placeholder text ("Sele..."). A floor keeps them usable.
                                  :minWidth            "18em"
                                  :maxWidth            "22em"}}
           [:> HStack {:gridColumn "1 / -1" :align "flex-start"}
            [:> Text {:fontSize  "sm"
                      :noOfLines 2
                      :color     "foreground.secondary"}
             title]]
           [:> Separator {:gridColumn "1 / -1"}]
           [task-status-picker-view block-uid status-uid]
           [task-assignee-view block-uid assignee-uid]
           [task-tags-view block-uid]
           [task-due-date-view block-uid due-date-uid]
           [task-priority-view block-uid priority-uid]
           [generic-textarea/generic-textarea-view-for-task-props block-uid description-uid ":task/description" "Description" false true]
           [:> Separator {:gridColumn "1 / -1"}]
           [:> Text {:color "foreground.secondary" :fontSize "sm"} "Created by"]
           [:> Flex {:align "center"} [:> SimpleAvatar {:size "2xs" :marginInlineEnd 1 :name creator}] [:> Text {:fontSize "sm" :noOfLines 0} creator]]
           [:> Text {:color "foreground.secondary" :fontSize "sm"} "Created"]
           [:> Text {:fontSize "sm"} created-date]]])])))))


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
    [:> Flex {:display   "inline-flex"
              :align     "baseline"
              :bg        "transparent"
              :transitionProperty "colors"
              :transitionDuration "fast"
              :borderRadius "2px"
              :transitionTimingFunction "ease-in-out"
              :css        {"WebkitBoxDecorationBreak" "clone"
                          "&:has(.task-title:hover)"
                          {:textDecoration    "none"
                           :borderBottomColor "transparent"
                           :bg                "ref.background"}}
              :alignSelf "baseline"
              :gap       1}
     [task-status-view-v2 ref-uid status-uid]
     [:> Button {:variant "unstyled"
                 :className "task-title"
                 :fontWeight "normal"
                 :whiteSpace "normal"
                 :minWidth "0"
                 :display "inline"
                 :css {"WebkitBoxDecorationBreak" "clone"
                      ".block" {"WebkitBoxDecorationBreak" "clone",
                                :borderBottomWidth "1px"
                                :borderBottomStyle "solid"
                                :borderBottomColor "ref.foreground"}
                      ":hover .block" {:borderBottomColor "transparent"}}
                 :textAlign "start"
                 :justifyContent "start"
                 :height "auto"
                 :borderRadius "none"
                 :lineHeight        "1.4"
                 :cursor            "alias"
                 :onClick           (fn [e]
                                      (.. e stopPropagation)
                                      (router/navigate-uid ref-uid e))}
      [parser/parse-and-render title]]]))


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
    [_this _block-data _callbacks _breadcrumb-style]))


(defmethod dispatcher/block-type->protocol "[[athens/task]]" [_k _args-map]
  (TaskView.))
