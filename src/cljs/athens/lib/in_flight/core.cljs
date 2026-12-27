(ns athens.lib.in-flight.core
  "One piece of work at a time for an id, and only the newest one waits.

  Use it for work that ends later, such as a write that the graph has to confirm.
  Each command of a drag can then ask for its write at once, and two writes for
  the same thing never run together.

  An id is any value, and two ids are the same when they are `=`. Work is a
  function without arguments. It is going on from its start until the event
  `(done id)` runs. So dispatch that event once for each work that starts,
  when it succeeds and when it fails.

  Work that waited starts inside that event. So work must not call
  `dispatch-sync`, which re-frame refuses there. Work must not throw either: its
  id stays busy until `(done id)` runs."
  (:require
    [re-frame.core :as rf]))


(defonce ^:private busy (atom #{}))
(defonce ^:private waiting (atom {}))


(defn run-latest!
  "Does the work now and returns true, unless work with the same id is still
  going on. Then returns false, and the new work waits in place of any work
  that waited before. Work with another id does not wait.

  An exception from work that starts at once reaches the caller."
  [id work]
  (if (contains? @busy id)
    (do
      (swap! waiting assoc id work)
      false)
    (do
      (swap! busy conj id)
      (work)
      true)))


(rf/reg-event-fx
  ::done
  (fn [_ [_ id]]
    (if-let [work (get @waiting id)]
      (do
        (swap! waiting dissoc id)
        (work))
      (swap! busy disj id))
    {}))


(defn done
  "Returns the event that says that the work with this id ended. Dispatch it
  after a success and after a failure. The event starts the work that waits for
  the id, if there is any. It does nothing when no work with the id is going on,
  and leaves the app state alone."
  [id]
  [::done id])
