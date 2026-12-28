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


(defn- say-loading!
  []
  (util/toast (clj->js {:id       "loading-to-change"
                        :status   "info"
                        :title    "Loading what this changes"
                        :duration 3000})))


(defn do!
  "Calls `f` once the answers to these reads are here, which can be at once. Says so
  when there is no connection to get them, and calls `gave-up`. Says so too when it takes
  long. See `graph/when-here!`."
  ([reads f]
   (do! reads f (constantly nil)))
  ([reads f gave-up]
   (let [waiting? (volatile! true)
         at-once? (volatile! true)
         ends     (fn [f] (fn [] (vreset! waiting? false) (f)))
         ;; An answer comes in an event, and in one no other can be handled at once, as edits
         ;; from the keyboard are. So after it, when something can have changed again.
         after    #(js/setTimeout (fn [] (if (graph/all-here? reads) (f) (do! reads f gave-up))) 0)]
     (graph/when-here! reads (ends #(if @at-once? (f) (after))) (ends #(do (say-not-here!) (gave-up))))
     (vreset! at-once? false)
     (when @waiting?
       (js/setTimeout #(when @waiting? (say-loading!)) 1000)))))


(rf/reg-fx
  ::dispatch
  (fn [{:keys [reads event gave-up]}]
    (do! reads #(rf/dispatch event) #(run! rf/dispatch gave-up))))


(defn needs
  "An interceptor for an event that works out an edit. `reads-of` gets the db of the app
  and the event, and returns what the edit reads. When some of that is not here, the event
  is dispatched again once it is. When it does not come, the events that `gave-up` returns
  for the event are dispatched: who waits for the edit has to hear of that."
  ([reads-of]
   (needs reads-of (constantly nil)))
  ([reads-of gave-up]
   (rf/->interceptor
     :id     ::needs
     :before (fn [context]
               (let [event (rf/get-coeffect context :event)
                     reads (reads-of (rf/get-coeffect context :db) event)]
                 (if (graph/all-here? reads)
                   context
                   (-> (assoc context :queue [])
                       (rf/assoc-effect ::dispatch {:reads reads :event event :gave-up (gave-up event)}))))))))
