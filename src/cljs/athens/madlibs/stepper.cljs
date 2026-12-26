(ns athens.madlibs.stepper
  "Moves through the fields of a sentence one at a time: the slots of a typed
  block, and the sentence of a query.

  The current step is in app-db under a `flow-id`, a vector such as
  `[:madlibs.flow/query-config uid]`, so that it survives the fields mounting
  again and several sentences can be open at once.

  `:on-finish` and `:on-cancel` are vectors of events to dispatch. Both are
  optional."
  (:require
    [clojure.string :as str]
    [re-frame.core  :as rf]
    [reagent.core   :as r]))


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


(defn- step-changed!
  "Shows the new step at once, then calls `on-step-change`."
  [on-step-change]
  (when on-step-change
    (r/flush)
    (on-step-change)))


(defn keyboard-driver
  "An onKeyDown handler: Tab goes on, Shift+Tab goes back, Enter finishes and
  Escape cancels.

  `:on-step-change`, a function, focuses the field of the new step. It is called
  after Tab, Shift+Tab and Backspace, once the new step is on screen and inside the
  key's own handler: one that focuses at once loses no key. When Tab or Shift+Tab leaves the
  sentence, `:madlibs.step/current` is nil. It does not run after Enter or Escape.

  Backspace deletes text as usual while the field shows any, a default as well as
  a chosen value. In an empty field it calls `:on-backspace-try-clear` with the
  step, to clear the saved value, and goes one step back. On the first step there
  is none, and it calls `:on-backspace-exhausted` after the clearing."
  [{:keys [flow-id steps on-finish on-cancel on-step-change
           on-backspace-try-clear on-backspace-exhausted]}]
  (fn [e]
    (case (.-key e)
      "Tab"
      (do (.preventDefault e) (.stopPropagation e)
          (some-> js/document.activeElement .blur)
          (if (.-shiftKey e)
            (rf/dispatch-sync [:madlibs.step/retreat! flow-id {:on-cancel on-cancel}])
            (rf/dispatch-sync [:madlibs.step/advance! flow-id {:steps steps :on-finish on-finish}]))
          (step-changed! on-step-change))

      "Enter"
      (do (.preventDefault e) (.stopPropagation e)
          (some-> js/document.activeElement .blur)
          (rf/dispatch-sync [:madlibs.step/finish! flow-id {:on-finish on-finish}]))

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
                (step-changed! on-step-change))
            (on-backspace-exhausted))))

      nil)))


(defn clear-from-fields
  "An `:on-backspace-try-clear` for `keyboard-driver`. `fields` maps a step to its
  `:value`, nil when it is not set, and `:clear!`, which is called when it is."
  [fields]
  (fn [step]
    (let [{:keys [value clear!]} (get fields step)]
      (when (some? value)
        (clear!)))))
