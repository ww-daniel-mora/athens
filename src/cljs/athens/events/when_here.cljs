(ns athens.events.when-here
  "Edits that wait for a part of the graph that is not here yet. The browser can have a
  part of the graph, and an edit that is worked out without the rest can be wrong: it
  would give a page a property that it has already, or leave behind what it moves."
  (:require
    [athens.features.graph.core :as graph]
    [athens.util                :as util]
    [re-frame.core              :as rf]))


(defn- say-not-here!
  []
  (util/toast (clj->js {:id          "not-here"
                        :status      "warning"
                        :title       "Not changed: a part of this is not on this device"
                        :description "Try again when there is a connection."})))


(defn do!
  "Calls `f` once the answers to these reads are here, which can be at once. Says so
  when there is no connection to get them. See `graph/when-here!`."
  [reads f]
  (graph/when-here! reads f say-not-here!))


(rf/reg-fx
  ::dispatch
  (fn [{:keys [reads event]}]
    (do! reads #(rf/dispatch event))))


(defn needs
  "An interceptor for an event that works out an edit. `reads-of` gets the db of the app
  and the event, and returns what the edit reads. When some of that is not here, the event
  is dispatched again once it is."
  [reads-of]
  (rf/->interceptor
    :id     ::needs
    :before (fn [context]
              (let [event (rf/get-coeffect context :event)
                    reads (reads-of (rf/get-coeffect context :db) event)]
                (if (graph/all-here? reads)
                  context
                  (-> (assoc context :queue [])
                      (rf/assoc-effect ::dispatch {:reads reads :event event})))))))
