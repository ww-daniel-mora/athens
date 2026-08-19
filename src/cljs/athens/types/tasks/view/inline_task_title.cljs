(ns athens.types.tasks.view.inline-task-title
  (:require
    [athens.common-events.graph.ops :as graph-ops]
    [athens.common.logging          :as log]
    [athens.common.utils            :as common.utils]
    [athens.reactive                :as reactive]
    [athens.types.tasks.handlers    :as handlers]
    [athens.views.blocks.editor     :as editor]
    [clojure.string                 :as str]
    [re-frame.core                  :as rf]
    [reagent.core                   :as r]))


(defn inline-task-title
  [_state-hooks _parent-block-uid prop-block-uid _prop-name _prop-title _required? _multiline?]
  (let [initial-prop-value (-> (reactive/get-reactive-block-document [:block/uid prop-block-uid])
                               :block/string
                               (or ""))
        _prop-id          (str (random-uuid))
        ;; The textarea is deliberately uncontrolled: native input owns its
        ;; live value. Plain atoms retain the draft without scheduling a
        ;; Reagent render for every character.
        local-value       (atom initial-prop-value)
        last-prop-value   (atom initial-prop-value)
        last-saved-value  (atom initial-prop-value)
        idle-timeout      (atom nil)
        show-edit?        (r/atom false)]
    (fn [state-hooks parent-block-uid prop-block-uid prop-name prop-title _required? _multiline?]
      (let [submit-fn          (:submit-fn state-hooks)
            prop-block         (reactive/get-reactive-block-document [:block/uid prop-block-uid])
            prop-str           (:block/string prop-block "")
            _invalid-prop-str? (and (str/blank? prop-str)
                                    (not (nil? prop-str)))
            cancel-idle!       (fn []
                                 (when-let [timeout @idle-timeout]
                                   (js/clearTimeout timeout)
                                   (reset! idle-timeout nil)))
            persist!           (fn [value]
                                 ;; Blur, Enter, and the autosave debounce all
                                 ;; converge here. A value is requested once,
                                 ;; so a React unmount blur cannot enqueue a
                                 ;; duplicate transaction behind Enter.
                                 (when (and (#{":task/title" ":task/due-date"} prop-name)
                                            (not= value @last-saved-value))
                                   (reset! last-saved-value value)
                                   (rf/dispatch [:graph/update-in [:block/uid parent-block-uid] [prop-name]
                                                 (fn [db uid] [(graph-ops/build-block-save-op db uid value)])])))
            save-fn            (fn
                                 ([]
                                  (log/debug prop-name "save-fn" (pr-str @local-value))
                                  (cancel-idle!)
                                  (persist! @local-value))
                                 ([e]
                                  (let [new-value (-> e .-target .-value)]
                                    (log/debug prop-name "save-fn" (pr-str new-value))
                                    (cancel-idle!)
                                    (reset! local-value new-value)
                                    (persist! new-value))))
            update-fn          #(do
                                  (log/debug prop-name "update-fn:" (pr-str %))
                                  (reset! local-value %))
            idle-fn            (fn []
                                 (cancel-idle!)
                                 (reset! idle-timeout
                                         (js/setTimeout
                                           #(do
                                              (reset! idle-timeout nil)
                                              (log/debug prop-name "idle-fn" (pr-str @local-value))
                                              (persist! @local-value))
                                           2000)))
            ;; Without an override, Enter/Tab here fall through to the
            ;; default block-level handling (create-sibling-block /
            ;; indent-unindent) - confirmed live: pressing Enter while
            ;; editing a task's title added a real, spurious child block
            ;; under it, since this title is a real block-editor instance
            ;; under the hood even though it doesn't look like one.
            blur-and-save!     (fn [d-key-down]
                                 ;; Native blur synchronously owns the one
                                 ;; save through the editor's on-blur hook.
                                 (some-> (:target d-key-down) .blur))
            ;; Just blurring (no new block) was itself a regression,
            ;; confirmed live: couldn't hit Enter after a task to start the
            ;; next line, unlike every other block. Redirecting straight to
            ;; the generic :enter event on the task's own uid isn't the fix
            ;; either - confirmed live, it created a *child* instead of a
            ;; sibling, because that function's own has-children? check
            ;; also folds property children in (see
            ;; handlers/create-sibling-after-task!'s docstring for the
            ;; full story - the exact same underlying issue as the
            ;; backspace and cmd-enter redirects, a third time).
            enter-handler      (fn [_d-key-down]
                                 (if submit-fn
                                   (do
                                     (cancel-idle!)
                                     ;; submit-fn owns this exact persistence
                                     ;; request and its success continuation.
                                     (reset! last-saved-value @local-value)
                                     (submit-fn @local-value))
                                   (do
                                     (cancel-idle!)
                                     (when (= ":task/title" prop-name)
                                       ;; This transition owns both the final
                                       ;; title value and the new sibling.
                                       ;; Mark it requested before the old
                                       ;; textarea unmounts, so its blur is a
                                       ;; no-op rather than a second write.
                                       (reset! last-saved-value @local-value)
                                       (handlers/create-sibling-after-task!
                                         parent-block-uid prop-block-uid @local-value)))))
            ;; See athens.types.tasks.handlers/delete-task-via-backspace!
            ;; for the full story - two bugs deep. First: without any
            ;; override, Backspace here falls through to the default
            ;; handling in events.cljs's backspace fn, which special-cases
            ;; ANY block with :block/key (i.e. any property child) by
            ;; *moving* it out of :block/properties into a plain first
            ;; child rather than deleting it - confirmed live, this
            ;; detached the title into a stray visible child block instead
            ;; of deleting the task. Redirecting straight to
            ;; [:backspace parent-block-uid value] fixes that, but exposes
            ;; a second bug: that generic event's own "is this safe to
            ;; delete" guard treats the task as "having children" because
            ;; it counts property children too, and silently no-ops
            ;; whenever a neighboring block also has children - also
            ;; confirmed live, could delete one task but not the next one
            ;; over. delete-task-via-backspace! bypasses both.
            backspace-handler  (fn [_uid value]
                                 (handlers/delete-task-via-backspace! parent-block-uid value))
            ;; cmd/ctrl-Enter used to cycle {{[[TODO]]}}/{{[[DONE]]}} text
            ;; prefixes directly in a block's own string - without this
            ;; override, that legacy handling (still the default in
            ;; textarea_keydown.cljs's handle-enter, for every other block)
            ;; ran on the title's own text and inserted that literal markup
            ;; straight into a task's title. Toggle the task's real status
            ;; instead - the same Done<->To Do flip the checkbox itself
            ;; does - which is what cmd-enter has always meant for a todo.
            ;; Deliberately does not blur afterward (an earlier version
            ;; did) - confirmed live that blurring left nothing focused
            ;; for a second cmd-enter to route through, so pressing it
            ;; again to flip back (Done -> To Do) silently did nothing.
            ;; toggle-task-status! only ever writes :task/status, never
            ;; :task/title, so staying focused here can't cause any title
            ;; staleness, and the checkbox itself re-renders from its own
            ;; reactive status read regardless of where focus sits.
            cmd-enter-handler  (fn [_uid _d-key-down]
                                 (when (= ":task/title" prop-name)
                                   (handlers/toggle-task-status! parent-block-uid)))
            state-hooks        (merge {:save-fn                 save-fn
                                       :idle-fn                 idle-fn
                                       :update-fn               update-fn
                                       :read-value              local-value
                                       :uncontrolled?           true
                                       :aria-label              (or prop-title "Task title")
                                       :show-edit?              show-edit?
                                       :default-verbatim-paste? true
                                       :keyboard-navigation?    true
                                       :navigation-uid          parent-block-uid
                                       :enter-handler           (fn [_uid d-key-down] (enter-handler d-key-down))
                                       :tab-handler             (fn [_uid _embed-id d-key-down] (blur-and-save! d-key-down))
                                       :backspace-handler       backspace-handler
                                       :cmd-enter-handler       cmd-enter-handler}
                                      state-hooks)]
        ;; Keep local editing genuinely controlled by local-value. The old
        ;; unconditional reset on every render could restore a stale graph
        ;; value between an input event and the next keydown (for example,
        ;; fill("") followed by Backspace became "temporar" instead of an
        ;; empty-title delete). Adopt an external graph change only when the
        ;; editor has not diverged from the previous external value.
        (let [previous-prop @last-prop-value]
          (when (not= previous-prop prop-str)
            (reset! last-prop-value prop-str)
            (when (= @local-value previous-prop)
              (reset! local-value prop-str)
              (reset! last-saved-value prop-str))))
        [editor/block-editor {:block/uid (or prop-block-uid
                                             ;; NOTE: temporary magic, stripping `:task/` 🤷‍♂️
                                             (str "tmp-" (subs (or prop-name "")
                                                               (inc (.indexOf (or prop-name "") "/")))
                                                  "-uid-" (common.utils/gen-block-uid)))}
         state-hooks]))))
