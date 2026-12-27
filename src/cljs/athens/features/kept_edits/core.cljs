(ns athens.features.kept-edits.core
  "Keeps edits on this device until the server has answered for them, so that they are
  still there when the page is loaded again.

  Edits are kept for an owner, a text that says whose they are and for which server. All
  tabs share them. When two tabs send the same edit, the server takes it once, because it
  knows the id of the event."
  (:refer-clojure :exclude [read])
  (:require
    ["idb" :as idb]
    [athens.common-events  :as common-events]
    [athens.common.logging :as log]
    [clojure.set           :as set]))


(def ^:private store "edits")


(defonce ^:private database
  ;; A promise, made when it is first needed. Nil where the browser does not have one.
  (delay
    (-> (js/Promise.resolve)
        (.then #(idb/openDB "athens-kept-edits" 1
                            #js {:upgrade (fn [^js db] (.createObjectStore db store #js {:keyPath "id"}))}))
        (.catch (fn [error]
                  (log/warn "Edits cannot be kept on this device:" (ex-message error))
                  nil)))))


;; `:ids` are the edits of this tab that are kept, or will be when `:writing` is 0.
;; `:failed?` says that one could not be.
(defonce ^:private state (atom {:ids #{} :writing 0 :failed? false}))


;; Several can be made in the same millisecond.
(defonce ^:private counter (atom 0))


(defn- write!
  "Calls `f` with the database, in the order of the calls."
  [f]
  (swap! state update :writing inc)
  (-> @database
      (.then (fn [db] (if db (f db) (throw (js/Error. "no database")))))
      (.catch (fn [error]
                (swap! state assoc :failed? true)
                (log/warn "Could not change the edits that are kept:" (ex-message error))))
      (.finally #(swap! state update :writing dec))))


(defn all-kept?
  "Whether every edit that `keep-only!` was given is on this device now."
  []
  (let [{:keys [writing failed?]} @state]
    (and (zero? writing) (not failed?))))


(defn keep-only!
  "Keeps these events for the owner, and no longer those that this tab gave before and that
  are not among them."
  [owner events]
  (let [before  (:ids @state)
        now     (into #{} (map (comp str :event/id)) events)
        records (into []
                      (comp (remove #(before (str (:event/id %))))
                            (map (fn [event]
                                   #js {:id    (str (:event/id event))
                                        :owner owner
                                        :time  (js/Date.now)
                                        :n     (swap! counter inc)
                                        :event (common-events/serialize event)})))
                      events)
        gone    (set/difference before now)]
    (when (or (seq records) (seq gone))
      (swap! state assoc :ids now)
      (write! (fn [^js db]
                (let [tx (.transaction db store "readwrite")]
                  (doseq [record records]
                    (.put (.-store tx) record))
                  (doseq [id gone]
                    (.delete (.-store tx) id))
                  (.-done tx)))))))


(defn let-go!
  "This tab has nothing to do with the edits any more. They stay on the device."
  []
  (swap! state assoc :ids #{}))


(defn- read-event
  [^js record]
  (try
    (common-events/deserialize (.-event record))
    (catch :default error
      (log/warn "A kept edit cannot be read:" (.-id record) (ex-message error))
      nil)))


(defn read
  "A promise of the events that are kept for the owner, oldest first. From now on they are
  those of this tab, for `keep-only!`. None when the device does not answer in time."
  [owner]
  (let [late    (js/Promise. (fn [resolve] (js/setTimeout #(resolve #js []) 3000)))
        records (-> @database
                    (.then (fn [^js db] (if db (.getAll db store) #js [])))
                    (.catch (fn [error]
                              (log/warn "The edits that are kept cannot be read:" (ex-message error))
                              #js [])))]
    (.then (js/Promise.race #js [records late])
           (fn [records]
             (let [events (->> records
                               (filter #(= owner (.-owner ^js %)))
                               (sort-by (fn [^js record] [(.-time record) (.-n record)]))
                               (keep read-event)
                               vec)]
               (swap! state assoc :ids (into #{} (map (comp str :event/id)) events))
               events)))))


(defn forget-all!
  "Removes all that is kept for the owner. Returns a promise."
  [owner]
  (let-go!)
  (write! (fn [^js db]
            (-> (.getAll db store)
                (.then (fn [records]
                         (js/Promise.all
                           (into-array (for [^js record records
                                             :when (= owner (.-owner record))]
                                         (.delete db store (.-id record)))))))))))
