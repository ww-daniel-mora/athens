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


(defn- open-database
  "A promise of the database, or of nil where the browser does not have one."
  []
  (-> (js/Promise.resolve)
      (.then #(idb/openDB "athens-kept-edits" 1
                          #js {:upgrade (fn [^js db] (.createObjectStore db store #js {:keyPath "id"}))}))
      (.catch (fn [error]
                (log/warn "Edits cannot be kept on this device:" (ex-message error))
                nil))))


(defonce ^:private database (atom nil))


(defn- opened
  []
  (or @database (reset! database (open-database))))


;; `:ids` are the edits of this tab that are kept, or will be when `:writing` is 0.
;; `:usable?` says that there is a place to keep them. It is false until `read` found one,
;; when an edit could not be written, and after `forget-all!`, here or in another tab.
(defonce ^:private state (atom {:owner nil :ids #{} :writing 0 :usable? false}))


;; When the newest edit was made. The clock can be set back, and several edits can be made in
;; the same millisecond.
(defonce ^:private newest (atom 0))


(defn- next-time!
  []
  (swap! newest #(max (js/Date.now) (inc %))))


;; Tells the other tabs that the edits of an owner were removed.
(defonce ^:private other-tabs
  (when (exists? js/BroadcastChannel)
    (js/BroadcastChannel. "athens-kept-edits")))


(defn- write!
  "Calls `f` with the database, in the order of the calls."
  [f]
  (swap! state update :writing inc)
  (let [run (fn [] (.then (opened) (fn [db] (if db (f db) (throw (js/Error. "no database"))))))]
    (-> (run)
        ;; A browser can close the database of a page that was in the background.
        (.catch (fn [_] (reset! database nil) (run)))
        (.catch (fn [error]
                  (swap! state assoc :usable? false)
                  (log/warn "Could not change the edits that are kept:" (ex-message error))))
        (.finally #(swap! state update :writing dec)))))


(defn can-keep?
  "Whether this device keeps the edits of this tab."
  []
  (:usable? @state))


(defn all-kept?
  "Whether every edit that `keep-only!` was given is on this device now."
  []
  (and (can-keep?) (zero? (:writing @state))))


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
                                        :time  (next-time!)
                                        :event (common-events/serialize event)})))
                      events)
        gone    (set/difference before now)]
    (when (and (:usable? @state)
               (or (seq records) (seq gone)))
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


(defn- records-of
  "A promise of all that is kept for the owner."
  [^js db owner]
  (.then (.getAll db store)
         (fn [records] (filterv #(= owner (.-owner ^js %)) records))))


(defn- in-time
  "The promise, or one of nil when that takes too long. A browser can leave us without an
  answer."
  [promise]
  (js/Promise.race #js [promise (js/Promise. (fn [resolve] (js/setTimeout #(resolve nil) 5000)))]))


(defn read
  "A promise of the events that are kept for the owner, oldest first. From now on they are
  those of this tab, for `keep-only!`, which keeps edits from here on. Nil when the device
  does not say in time what it has. Then it keeps nothing."
  [owner]
  (let [kept (-> (opened)
                 (.then (fn [db]
                          (if db
                            (.then (records-of db owner) (fn [records] {:records records :usable? true}))
                            {:records [] :usable? false})))
                 (.catch (fn [error]
                           (log/warn "The edits that are kept cannot be read:" (ex-message error))
                           nil)))]
    (.then (in-time kept)
           (fn [{:keys [records usable?]}]
             (let [events (some->> records
                                   (sort-by #(.-time ^js %))
                                   (keep read-event)
                                   vec)]
               (reset! newest (reduce max @newest (map #(.-time ^js %) records)))
               (swap! state assoc
                      :owner   owner
                      :ids     (into #{} (map (comp str :event/id)) events)
                      :usable? (boolean usable?))
               events)))))


(defn kept-ids
  "A promise of the ids of the events that are kept for the owner, by this tab or another."
  [owner]
  (-> (opened)
      (.then (fn [db] (when db (records-of db owner))))
      in-time
      (.then (fn [records] (into #{} (map #(.-id ^js %)) records)))
      (.catch (constantly #{}))))


(defn- stop!
  "Keeps nothing until `read` is called again."
  []
  (swap! state assoc :ids #{} :usable? false))


(defn forget-all!
  "Removes all that is kept for the owner, by any tab. None of them keeps edits for that
  owner until it calls `read` again. Returns a promise."
  [owner]
  (stop!)
  (some-> other-tabs (.postMessage owner))
  (write! (fn [^js db]
            (.then (records-of db owner)
                   (fn [records]
                     (js/Promise.all
                       (into-array (map #(.delete db store (.-id ^js %)) records))))))))


(when other-tabs
  (set! (.-onmessage ^js other-tabs)
        (fn [^js message]
          (when (= (.-data message) (:owner @state))
            (stop!)))))
