(ns athens.lib.stepper.core
  "Goes through the fields of a sentence one at a time.

  A sentence is a row of fields that a person fills in. A `flow-id` names one
  sentence, such as `[:my/flow uid]`. Sentences with different ids do not affect
  each other. A sentence keeps its current field while its fields mount again.

  A field has a number, counted from 0, and a step: a name in the vector
  `:steps`, which lists the fields in order. A command that moves counts a
  sentence that nobody is filling in as at field 0. `go-to!`, `next!` and
  `close!` take effect before they return, so an event handler cannot call them.

  `:on-finish` and `:on-cancel` are vectors of events that the library
  dispatches when a sentence is finished or cancelled. Both are optional. They
  run later: the sentence is closed first."
  (:require
    [clojure.string :as str]
    [re-frame.core  :as rf]
    [reagent.core   :as r]))


(defn closed
  "Returns the app state `db` with this sentence closed. Leaves the rest of `db`
  alone. An event handler uses it to close a sentence together with other
  changes."
  [db flow-id]
  (update db ::current dissoc flow-id))


(defn- leave
  "The effects that close the sentence and dispatch `events`."
  [db flow-id events]
  (cond-> {:db (closed db flow-id)}
    (seq events) (assoc :dispatch-n events)))


(rf/reg-event-db
  ::go-to
  (fn [db [_ flow-id field]]
    (assoc-in db [::current flow-id] field)))


(rf/reg-event-db
  ::close
  (fn [db [_ flow-id]]
    (closed db flow-id)))


(rf/reg-event-fx
  ::next
  (fn [{:keys [db]} [_ flow-id {:keys [steps on-finish]}]]
    (let [field (inc (get-in db [::current flow-id] 0))]
      (if (< field (count steps))
        {:db (assoc-in db [::current flow-id] field)}
        (leave db flow-id on-finish)))))


(rf/reg-event-fx
  ::back
  (fn [{:keys [db]} [_ flow-id {:keys [on-cancel]}]]
    (let [field (get-in db [::current flow-id] 0)]
      (if (pos? field)
        {:db (assoc-in db [::current flow-id] (dec field))}
        (leave db flow-id on-cancel)))))


(rf/reg-event-fx
  ::leave
  (fn [{:keys [db]} [_ flow-id events]]
    (leave db flow-id events)))


(rf/reg-sub
  ::current
  (fn [db [_ flow-id]]
    (get-in db [::current flow-id])))


(defn current
  "Returns the number of the current field, or nil when nobody is filling the
  sentence in.
  A view that calls this updates when the answer changes."
  [flow-id]
  @(rf/subscribe [::current flow-id]))


(defn go-to!
  "Makes the field with this number the current one. Give a number that `:steps`
  has a field for."
  [flow-id field]
  (rf/dispatch-sync [::go-to flow-id field]))


(defn next!
  "Goes one field on. On the last field of `:steps` it finishes the
  sentence: it closes it and dispatches `:on-finish`."
  [flow-id {:keys [steps on-finish]}]
  (rf/dispatch-sync [::next flow-id {:steps steps :on-finish on-finish}]))


(defn close!
  "Closes the sentence. Keeps what the person filled in, and dispatches
  neither `:on-finish` nor `:on-cancel`."
  [flow-id]
  (rf/dispatch-sync [::close flow-id]))


(defn- step-changed!
  "Shows the new field at once, then calls `:on-step-change` with its step."
  [{:keys [flow-id steps on-step-change]}]
  (when on-step-change
    (r/flush)
    (on-step-change (when-let [field (current flow-id)]
                      (nth steps field nil)))))


(defn- blur!
  []
  (some-> js/document.activeElement .blur))


(defn- take-key!
  "Keeps the key from the browser and from the elements around."
  [e]
  (.preventDefault e)
  (.stopPropagation e))


(defn on-key
  "Returns an `onKeyDown` handler for the fields of a sentence.

  - Tab goes one field on, as `next!` does.
  - Shift+Tab goes one field back. On field 0 it cancels the sentence.
  - Enter finishes the sentence from any field.
  - Escape cancels the sentence from any field.
  - Backspace in an empty field clears the value of that field and goes one
    field back.

  To finish or cancel is to close the sentence and dispatch `:on-finish` or
  `:on-cancel`. Tab, Shift+Tab and Enter first take the focus off the field.
  Escape and Backspace leave the focus where it is. The browser and the elements around do not get a key that the handler acts on.
  They get every other key.

  The argument is a map with `:flow-id`, `:steps`, `:on-finish`, `:on-cancel`
  and these:

  - `:on-step-change` is a function that focuses a field. The handler calls it
    with the step of the new field after Tab, Shift+Tab and Backspace, or with nil
    when Tab or Shift+Tab left the sentence. The new field is then on screen, and
    the handler has not returned yet, so a function that focuses at once loses no
    key. Enter and Escape do not call it.
  - `:fields` maps a step to `{:value :clear!}`. Backspace calls `:clear!`
    when `:value` is not nil.
  - `:on-backspace-exhausted` is a function. Backspace calls it on field 0,
    after the clearing, because no field comes before. The sentence stays open.

  Backspace acts only when the map has both `:fields` and
  `:on-backspace-exhausted`, and the field shows no text or only spaces. A shown
  default counts as text."
  [{:keys [flow-id steps on-finish on-cancel
           fields on-backspace-exhausted]
    :as   options}]
  (fn [e]
    (case (.-key e)
      "Tab"
      (do (take-key! e)
          (blur!)
          (if (.-shiftKey e)
            (rf/dispatch-sync [::back flow-id {:on-cancel on-cancel}])
            (next! flow-id {:steps steps :on-finish on-finish}))
          (step-changed! options))

      "Enter"
      (do (take-key! e)
          (blur!)
          (rf/dispatch-sync [::leave flow-id on-finish]))

      "Escape"
      (do (take-key! e)
          (rf/dispatch-sync [::leave flow-id on-cancel]))

      "Backspace"
      (when (and fields on-backspace-exhausted
                 (str/blank? (some-> (.-target e) .-value)))
        (take-key! e)
        (let [field                  (or (current flow-id) 0)
              {:keys [value clear!]} (get fields (nth steps field nil))]
          (when (some? value)
            (clear!))
          (if (pos? field)
            (do (go-to! flow-id (dec field))
                (step-changed! options))
            (on-backspace-exhausted))))

      nil)))
