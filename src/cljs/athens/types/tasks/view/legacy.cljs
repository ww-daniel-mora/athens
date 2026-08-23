(ns athens.types.tasks.view.legacy
  "The flag-off fallback for a real [[athens/task]] entity - see
  athens.types.dispatcher/if-not-disabled, which routes a task block here
  (via the \"[[athens/task]]-legacy\" sentinel key) instead of letting it
  fall through to the plain :default renderer, whenever the :tasks flag is
  off. A real task's own :block/string is deliberately left blank (see
  athens.types.tasks.handlers/convert-block-to-task!'s docstring - the
  title/status live in :task/title/:task/status properties instead), so
  the :default renderer (which only ever reads :block/string) had nothing
  to show - confirmed live, a converted task simply disappeared with the
  flag off, instead of degrading to the old pre-Tasks checkbox experience
  it's supposed to.

  A separate namespace, not folded into athens.types.tasks.view itself,
  specifically to avoid a circular require: this namespace needs to
  delegate a few BlockTypeProtocol methods to athens.types.tasks.view, so
  it can't be that namespace's own dependent (registration instead happens
  as a sibling require-for-side-effect in views/blocks/core.cljs, right
  next to the existing require that registers athens.types.tasks.view's
  own \"[[athens/task]]\" method).

  Deliberately minimal and read-only beyond the checkbox itself - no
  assignee/tags/due-date/priority/status-menu, matching what the old
  {{[[TODO]]}}/{{[[DONE]]}} checkbox ever showed (see components.cljs's
  :todo/:done component methods, the actual prior art this mirrors). The
  title is plain text, not editable - the old checkbox's title was only
  ever incidentally editable (clicking it just entered the block's own
  generic textarea, since the checkbox was inline markup inside
  :block/string); that mechanism doesn't exist for a real task, and
  routing this fallback's title through inline-task-title to fake it back
  would reopen exactly the kind of flag-off/on leakage this whole
  namespace exists to close off."
  (:require
    ["/components/utils/SimpleCheckbox" :refer [SimpleCheckbox]]
    [athens.common-db                   :as common-db]
    [athens.parse-renderer              :as parser]
    [athens.reactive                    :as reactive]
    [athens.types.core                  :as types]
    [athens.types.dispatcher            :as dispatcher]
    [athens.types.tasks.handlers        :as handlers]
    [athens.types.tasks.shared          :as shared]
    [athens.types.tasks.view            :as tasks-view]))


(defn- task-legacy-el
  "Renders exactly what the old {{[[TODO]]}}/{{[[DONE]]}} checkbox did -
  a checkbox plus plain title text, nothing else - reading the task's
  real :task/title/:task/status properties instead of parsing markup out
  of :block/string (there is none to parse - a real task's string is
  deliberately blank). onChange reuses handlers/toggle-task-status!
  unchanged - it's already decoupled from any particular caller's UI
  context (see its own docstring), so this bare checkbox can call it
  directly, the same way inline_task_title.cljs's cmd-enter-handler
  already does for the rich UI's own title."
  [block-uid]
  (let [props        (-> [:block/uid block-uid] reactive/get-reactive-block-document :block/properties)
        title        (or (-> props (get ":task/title") :block/string) "")
        status-uid   (-> props (get ":task/status") :block/string (common-db/strip-markup "((" "))"))
        status-label (:block/string (reactive/get-reactive-block-document [:block/uid status-uid]))
        done?        (shared/done-status? status-label)]
    [:span {:style {:display "contents"} :on-click #(.stopPropagation %)}
     [:> SimpleCheckbox {:isChecked     done?
                         :verticalAlign "middle"
                         :transform     "translateY(-1px)"
                         :onChange      (fn [_checked] (handlers/toggle-task-status! block-uid))}]
     [:span {:style {:marginInlineStart "0.35em"}}
      [parser/parse-and-render title]]]))


(defrecord TaskLegacyView
  []

  types/BlockTypeProtocol

  (text-view
    [_this block-data attr]
    (types/text-view (tasks-view/->TaskView) block-data attr))


  (inline-ref-view
    [_this _block-data _attr ref-uid _uid _callbacks _with-breadcrumb?]
    ;; task-ref-el (view.cljs) already renders only a checkbox + a
    ;; navigable title link, no metadata rail at all - and its own
    ;; checkbox (task-status-view-v2) already independently reads the
    ;; :tasks flag and suppresses its multi-status dropdown when it's off
    ;; (confirmed by reading it) - so this is already flag-safe with no
    ;; changes, nothing legacy-specific needed here.
    (tasks-view/task-ref-el ref-uid))


  (outline-view
    [_this block-data _callbacks]
    [task-legacy-el (:block/uid block-data)])


  (supported-transclusion-scopes
    [_this]
    #{:embed})


  (transclusion-view
    [this _block-el block-uid _callbacks transclusion-scope]
    ;; Deliberately NOT delegating to task-el (view.cljs) here, unlike
    ;; inline-ref-view above - confirmed by reading task-el that its own
    ;; :tab-handler unconditionally opens the assignee-edit step on Tab,
    ;; gated only by a *display* boolean (metadata?), not by disabling the
    ;; interaction itself. Reusing it would let a flag-off embed still
    ;; open the rich editor. The same minimal, read-only view every other
    ;; context here uses closes that off entirely.
    (let [supported-trans (types/supported-transclusion-scopes this)]
      (if-not (contains? supported-trans transclusion-scope)
        (throw (ex-info (str "Invalid transclusion scope: " (pr-str transclusion-scope)
                             ". Supported transclusion types: " (pr-str supported-trans))
                        {:supported-transclusion-scopes supported-trans
                         :provided-transclusion-scope   transclusion-scope}))
        [task-legacy-el block-uid])))


  (zoomed-in-view
    [_this block-data _callbacks]
    ;; Deliberately NOT delegating to zoomed-in-view-el (view.cljs) -
    ;; confirmed by reading it that its blur-driven save-fn currently
    ;; dispatches a raw :block/save straight into the task's own
    ;; :block/string on every blur. Reusing that here would silently
    ;; reintroduce the exact stale-string double-render corruption this
    ;; whole fallback exists to avoid (see convert-block-to-task!'s own
    ;; docstring for that history). Flagged as a separate, pre-existing
    ;; bug worth its own fix; not touched here.
    [task-legacy-el (:block/uid block-data)])


  (supported-breadcrumb-styles
    [_this]
    #{:string})


  (breadcrumbs-view
    [_this _block-data _callbacks _breadcrumb-style])


  (card-view
    [_this uid _context]
    ;; Same discipline as every other method here: the rich pill/inline-
    ;; edit board card (athens.types.tasks.view/card-view-el) is exactly
    ;; the :tasks-flag-gated behavior this fallback exists to hide -
    ;; degrade to the same minimal checkbox+title treatment used
    ;; everywhere else in this namespace, not a raw property dump (a real
    ;; task's own :block/string is blank, so the :default card-view
    ;; would show nothing useful either).
    [task-legacy-el uid]))


(defmethod dispatcher/block-type->protocol "[[athens/task]]-legacy" [_k _args-map]
  (TaskLegacyView.))
