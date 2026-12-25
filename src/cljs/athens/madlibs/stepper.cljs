(ns athens.madlibs.stepper
  "Generic step-index state machine for 'mad libs' style tab-through field
  sequences - Task's /task creation and saved-row property editing, and
  Board's config sentence, all drive Tab/Shift-Tab through a caller-
  supplied ordered :steps vector via this one shared mechanism instead of
  each hand-rolling its own (confirmed, before this existed: Task alone
  had two independent hand-written copies of this exact logic - a local
  Reagent atom for fresh creation, app-db for re-editing a saved row).

  App-db-backed, not component-local state, unconditionally - moving
  focus between fields can change Athens' :editing/uid and remount the
  surrounding component; a local atom loses its place across that
  remount. That's specifically why the saved-row copy this generalizes
  was already app-db-backed; using the same mechanism for fresh creation
  too closes a latent fragility gap that copy never had a reason to hit
  in practice, not just deduplication.

  Flow state is keyed by a caller-supplied `flow-id` (any value, by
  convention a [namespaced-keyword uid] vector, e.g.
  [:madlibs.flow/task-edit uid]) so multiple independent mad-libs flows
  can be active at once without collision.

  :on-finish/:on-cancel/:on-enter are re-frame dispatch-vectors (a
  sequence of events to dispatch), matching this codebase's existing
  :graph/update-in :on-success/:on-failure convention - not raw
  functions, so events stay serializable/loggable. All optional: a flow
  with nothing to finish or cancel (Board's sentence - each field commits
  independently, no submit/cancel concept) omits them entirely.
  :on-enter defaults to :on-finish when omitted - most flows treat
  Enter-anytime the same as naturally completing the last step; only
  one so far (task-el's saved-row editing) needs Enter to do something
  different (refocus the title) from what completing the last field via
  Tab does (navigate away)."
  (:require
    [clojure.string :as str]
    [re-frame.core  :as rf]
    [reagent.core   :as r]))


;; Input-mode detection - which driver a consumer wires up (this
;; namespace's own keyboard-driver, or a coarse-pointer consumer's own
;; tap-driven advance!/retreat! calls) is an interaction-mode decision,
;; not a layout one, so it's gated on (pointer: coarse), never viewport
;; width (doc/adr/0028-mobile-responsive-web.md's Rule 1). CLJS can't call
;; a React hook directly (Reagent's own render wrapping doesn't guarantee
;; the stable call-order hooks require, and this codebase's own
;; convention keeps every React hook in TSX, CLJS only ever consuming
;; via :> interop or, here, a plain matchMedia listener) - a sub backed by
;; a change-listener registered once at namespace load is the CLJS-side
;; equivalent of a TSX useMediaQuery hook, not a workaround for one.
(defonce ^:private coarse-pointer-mql
  (when (exists? js/window)
    (.matchMedia js/window "(pointer: coarse)")))


(rf/reg-event-db
  :madlibs.pointer/set-coarse!
  (fn [db [_ coarse?]]
    (assoc db :madlibs/coarse-pointer? coarse?)))


(defn coarse-pointer-value
  "The plain form of the :madlibs.pointer/coarse? sub, for event handlers."
  [db]
  (if (contains? db :madlibs/coarse-pointer?)
    (:madlibs/coarse-pointer? db)
    (boolean (some-> coarse-pointer-mql .-matches))))


(rf/reg-sub
  :madlibs.pointer/coarse?
  (fn [db _]
    (coarse-pointer-value db)))


;; Not ^:private - this defonce's only job is the .addEventListener side
;; effect at namespace load, never read again; clj-kondo's
;; unused-private-var check only fires on private vars, so this is the
;; deliberate way to spell "yes, really never referenced."
(defonce coarse-pointer-listener
  (when coarse-pointer-mql
    (.addEventListener coarse-pointer-mql "change"
                       (fn [e] (rf/dispatch [:madlibs.pointer/set-coarse! (.-matches e)])))))


(defn- clear-step
  [db flow-id]
  (update db :madlibs/step dissoc flow-id))


(defn- finish-fx
  [db flow-id on-finish]
  (cond-> {:db (clear-step db flow-id)}
    (seq on-finish) (assoc :dispatch-n on-finish)))


(defn- cancel-fx
  [db flow-id on-cancel]
  (cond-> {:db (clear-step db flow-id)}
    (seq on-cancel) (assoc :dispatch-n on-cancel)))


(rf/reg-event-db
  :madlibs.step/set!
  (fn [db [_ flow-id step-idx]]
    (if (some? step-idx)
      (assoc-in db [:madlibs/step flow-id] step-idx)
      (clear-step db flow-id))))


(rf/reg-event-fx
  :madlibs.step/advance!
  (fn [{:keys [db]} [_ flow-id {:keys [steps on-finish]}]]
    (let [current (get-in db [:madlibs/step flow-id] 0)
          next    (inc current)]
      (if (< next (count steps))
        {:db (assoc-in db [:madlibs/step flow-id] next)}
        (finish-fx db flow-id on-finish)))))


(rf/reg-event-fx
  :madlibs.step/retreat!
  (fn [{:keys [db]} [_ flow-id {:keys [on-cancel]}]]
    (let [current (get-in db [:madlibs/step flow-id] 0)]
      (if (pos? current)
        {:db (assoc-in db [:madlibs/step flow-id] (dec current))}
        (cancel-fx db flow-id on-cancel)))))


(rf/reg-event-fx
  :madlibs.step/finish!
  (fn [{:keys [db]} [_ flow-id {:keys [on-finish]}]]
    (finish-fx db flow-id on-finish)))


(rf/reg-event-fx
  :madlibs.step/cancel!
  (fn [{:keys [db]} [_ flow-id {:keys [on-cancel]}]]
    (cancel-fx db flow-id on-cancel)))


(rf/reg-sub
  :madlibs.step/current
  (fn [db [_ flow-id]]
    (get-in db [:madlibs/step flow-id])))


(defn keyboard-driver
  "Returns an onKeyDown handler implementing the shared mad-libs Tab
  contract: Tab advances, Shift+Tab retreats, Enter finishes immediately
  regardless of current step, Escape cancels immediately.

  :on-step-change (optional, a plain 0-arg fn, not a dispatch-vector - it
  needs to run synchronously via r/after-render right after the
  triggering dispatch, which a serializable event vector can't express)
  fires after every successful Tab/Shift-Tab transition, for the
  caller's own per-step DOM focus management - genuinely caller-specific
  (each consumer generates its own step-wrapper element ids), so kept out
  of this generic layer. Every dispatch here is dispatch-sync, matching
  this mechanism's predecessor (tasks/view.cljs's open-step!) -
  :on-step-change needs the new step index already committed to app-db
  by the time it runs.

  :on-backspace-try-clear/:on-backspace-exhausted (optional, plain fns,
  not dispatch-vectors - :on-backspace-try-clear needs a synchronous
  boolean return, which a serializable event vector can't express
  either) implement the same 'Backspace on empty deletes/merges it'
  idiom ordinary blocks and Task's own title already have, generalized
  to a whole mad-libs sentence, one step at a time, with no special
  case anywhere for a step that happens to be showing its own untouched
  default (Board's layout/sort-by/sort-direction, from DEFAULT-PROPS)
  instead of something the user actually chose: a default's own
  fallback text is just this step's displayed text, exactly the same as
  any real value, deleted the exact same way. Two earlier designs both
  special-cased defaults differently (skip an unbroken run of them in
  one keypress; later, still skip each one in a single press but only
  once its text was already visible) and both were reverted after
  direct user feedback - defaults behaving in any way differently from
  a real choice is itself the thing that reads as arbitrary, not
  whichever specific shortcut was taken.

  Concretely: the browser's own native character-by-character deletion
  runs untouched for as long as the focused step's displayed text is
  non-empty - real or default, no distinction. Only once that text is
  empty does Backspace intercept: it clears the step's own committed
  value (a genuine no-op if it was already at default - nothing was
  ever really there to remove) and unconditionally moves one step back,
  in the very same keypress. No step ever gets an extra 'now empty,
  still parked here' stop of its own - clearing and retreating happen
  together, always, for every step alike.

  If already at the first step when this fires, on-backspace-exhausted
  runs instead - for a sentence with no 'outer' field to hand off to
  (Board's config row) that means deleting the block itself; for one
  that's a step INSIDE a larger flow (Task's metadata fields, tabbed
  into from the title) it can mean handing focus back to that outer
  field instead, whose own existing empty-backspace behavior takes over
  from there.

  This is the one input-method-specific piece of the whole mechanism -
  the mobile seam. A future stepper/tap-driver (Next/Back buttons, a
  bottom-sheet) would dispatch the exact same :madlibs.step/advance!/
  retreat!/finish!/cancel! events from a different trigger, without
  touching anything above this function."
  [{:keys [flow-id steps on-finish on-cancel on-enter on-step-change
           on-backspace-try-clear on-backspace-exhausted]}]
  (fn [e]
    (case (.-key e)
      "Tab"
      (do (.preventDefault e) (.stopPropagation e)
          (some-> js/document.activeElement .blur)
          (if (.-shiftKey e)
            (rf/dispatch-sync [:madlibs.step/retreat! flow-id {:on-cancel on-cancel}])
            (rf/dispatch-sync [:madlibs.step/advance! flow-id {:steps steps :on-finish on-finish}]))
          (when on-step-change (r/after-render on-step-change)))

      "Enter"
      (do (.preventDefault e) (.stopPropagation e)
          (some-> js/document.activeElement .blur)
          (rf/dispatch-sync [:madlibs.step/finish! flow-id {:on-finish (or on-enter on-finish)}]))

      "Escape"
      (do (.preventDefault e) (.stopPropagation e)
          (rf/dispatch-sync [:madlibs.step/cancel! flow-id {:on-cancel on-cancel}]))

      "Backspace"
      (when (and on-backspace-try-clear on-backspace-exhausted
                 ;; Whatever's currently displayed - real or default -
                 ;; backspaces natively like any other text until it's
                 ;; gone; only then does this step in.
                 (str/blank? (some-> (.-target e) .-value)))
        (.preventDefault e) (.stopPropagation e)
        (let [current (or @(rf/subscribe [:madlibs.step/current flow-id]) 0)]
          (on-backspace-try-clear (nth steps current))
          (if (pos? current)
            (do (rf/dispatch-sync [:madlibs.step/set! flow-id (dec current)])
                (when on-step-change (r/after-render on-step-change)))
            (on-backspace-exhausted))))

      nil)))


(defn clear-from-fields
  "Builds a keyboard-driver :on-backspace-try-clear fn from `fields` - a
  map of {step {:value current-value :default default-value :clear!
  (fn [])}}. A field has something to clear exactly when :value differs
  from :default (typically nil, but Board's layout/sort-by/sort-direction
  steps have real non-nil defaults - see athens.types.query.view); when
  it does, :clear! runs and this reports true, matching
  on-backspace-try-clear's own contract.

  This is the single place \"what counts as clearable, and how do we
  clear it\" is decided for every mad-libs sentence in the app - Board's
  config row and both of Task's metadata flows (fresh creation and
  saved-row editing) all build a `fields` map and hand it here instead
  of each hand-rolling its own case/when-based clearing fn (which is
  exactly what used to happen: three near-identical copies, two of them
  in the same file for the same fields). Changing the clearing mechanism
  itself - not which fields exist or what clears them, but the decision
  logic around it - happens once, here, for every consumer at once.

  keyboard-driver's Backspace case calls this purely for the :clear!
  side effect (a harmless no-op when the step is already at its own
  default - nothing was really there to remove) - it doesn't branch on
  the return value. Whether a step counts as \"real\" is never used to
  decide how Backspace behaves; a default's own fallback text gets no
  special treatment anywhere in this mechanism, see keyboard-driver's
  own docstring."
  [fields]
  (fn [step]
    (let [{:keys [value default clear!]} (get fields step)]
      (when (not= value default)
        (clear!)
        true))))
