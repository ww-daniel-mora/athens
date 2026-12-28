(ns athens.features.dictation.core
  "Dictation: someone speaks, and the text goes into a block.

  There is one dictation at a time. It stays until its text is in the block or
  `cancel!` drops it. Nothing keeps the recording after that. If the block is gone
  or cannot be loaded when the text comes, a message offers the text to copy.

  `current` returns it as a map:

  - `:stage`: `:asking` while the browser asks for the microphone, `:listening`,
    `:writing` while the server makes the text, or `:failed` when it could not.
  - `:started-at`: when it began to listen, in milliseconds since 1970.
  - `:longest`: the milliseconds after which it stops listening.
  - `:problem`: what to tell the user, when `:failed`."
  (:require
    [athens.events.when-here                 :as when-here]
    [athens.features.dictation.impl.recorder :as recorder]
    [athens.features.dictation.impl.writer   :as writer]
    [athens.lib.embeds.core                  :as embeds]
    [athens.util                             :as util]
    [clojure.string                          :as str]
    [re-frame.core                           :as rf]))


(def ^:private longest (* 5 60 1000))


(rf/reg-fx ::record! recorder/start!)
(rf/reg-fx ::stop! recorder/stop!)
(rf/reg-fx ::forget! recorder/forget!)


(rf/reg-fx
  ::write!
  (fn [[{:keys [id uid] :as dictation} text]]
    (rf/dispatch [::drop id])
    (let [write! #(writer/write! dictation text)
          offer! #(rf/dispatch [::no-block text])]
      ;; A block that is not in the graph can be one that did not come yet.
      (when-not (write!)
        (when-here/do! [[:heading (embeds/own-uid uid)]] #(when-not (write!) (offer!)) offer!)))))


(defn- at
  "The dictation `id` if it is at one of `stages`. An answer that comes for another
  one is too late."
  [db id & stages]
  (let [{:keys [stage] :as dictation} (::current db)]
    (when (and (= id (:id dictation)) (some #{stage} stages))
      dictation)))


(defn- tell
  [title description]
  (clj->js {:status "info" :title title :description description :duration 10000}))


(rf/reg-event-fx
  ::start
  (fn [{:keys [db]} [_ uid before]]
    (when-not (::current db)
      (let [id (random-uuid)]
        {:db       (assoc db ::current {:id id :stage :asking :uid uid :before before :longest longest})
         ::record! {:id          id
                    :longest     longest
                    :on-started  [::started id]
                    :on-recorded [::recorded id]
                    :on-refused  [::refused id]}}))))


(rf/reg-event-db
  ::started
  (fn [db [_ id]]
    (cond-> db
      (at db id :asking) (update ::current assoc :stage :listening :started-at (js/Date.now)))))


(rf/reg-event-fx
  ::refused
  (fn [{:keys [db]} [_ id error]]
    (when (at db id :asking)
      {:db    (dissoc db ::current)
       :toast (if (= "NotAllowedError" error)
                (tell "Athens may not use the microphone"
                      "Allow it in the browser's settings for this site, then start again.")
                (tell "No microphone"
                      "The browser found none that it can use."))})))


(rf/reg-event-fx
  ::stop
  (fn [{:keys [db]} _]
    (when (= :listening (:stage (::current db)))
      {::stop! nil})))


(defn- ask
  [db id]
  {:db  (update db ::current #(-> % (assoc :stage :writing) (dissoc :problem)))
   :api {:method     :post
         :path       "/transcriptions"
         :file       (recorder/sound)
         :on-success [::written id]
         :on-failure [::failed id]}})


(rf/reg-event-fx
  ::recorded
  (fn [{:keys [db]} [_ id]]
    (when (at db id :asking :listening)
      (ask db id))))


(rf/reg-event-fx
  ::retry
  (fn [{:keys [db]} _]
    (let [{:keys [id stage]} (::current db)]
      (when (= :failed stage)
        (ask db id)))))


(rf/reg-event-fx
  ::written
  (fn [{:keys [db]} [_ id {:keys [text]}]]
    (when-let [dictation (at db id :writing)]
      (if (str/blank? text)
        {:toast    (tell "Nothing was heard" "Check that the right microphone is on, then start again.")
         :dispatch [::drop id]}
        {::write! [dictation text]}))))


(rf/reg-event-db
  ::failed
  (fn [db [_ id {:keys [status body]}]]
    (cond-> db
      (at db id :writing)
      (update ::current assoc
              :stage   :failed
              :problem (or (:detail body)
                           (if (zero? (or status 0))
                             "The server did not answer."
                             "The server could not make text of it."))))))


(rf/reg-fx
  ::offer-text!
  (fn [[title text]]
    (util/offer-text! title text)))


(rf/reg-event-fx
  ::no-block
  (fn [_ [_ text]]
    {::offer-text! ["Athens cannot reach the block you dictated for. This is the text:" text]}))


(rf/reg-event-fx
  ::drop
  (fn [{:keys [db]} [_ id]]
    (when (or (nil? id) (= id (:id (::current db))))
      {:db       (dissoc db ::current)
       ::forget! nil})))


(rf/reg-sub
  ::current
  (fn [db _]
    (some-> (::current db)
            (select-keys [:stage :started-at :longest :problem]))))


(defn enabled?
  "Checks whether the user can dictate: the server has a speech service, and the
  browser can record. A browser records only on a page that came over HTTPS or from
  localhost. Takes the app state."
  [db]
  (boolean (and (:auth/transcription-enabled? db)
                (recorder/possible?))))


(defn stage
  "Returns the `:stage` of the dictation, or nil when there is none. Takes the app
  state."
  [db]
  (:stage (::current db)))


(defn current
  "Returns the dictation, or nil when there is none. A view that calls this updates
  when the answer changes."
  []
  @(rf/subscribe [::current]))


(defn start!
  "Starts to listen for the block `uid`. The text goes after `before`, the text that
  the block has up to the cursor. If the block starts with something else, it
  goes at the end. Changes nothing while there is a dictation."
  [uid before]
  (rf/dispatch [::start uid before]))


(defn stop!
  "Stops listening. The text follows. Changes nothing unless Athens is listening."
  []
  (rf/dispatch [::stop]))


(defn retry!
  "Asks the server again for the text of a dictation that failed. Changes nothing
  for any other."
  []
  (rf/dispatch [::retry]))


(defn cancel!
  "Drops the dictation and its recording, at any stage. Its text does not come any
  more."
  []
  (rf/dispatch [::drop]))


(defn in-bar?
  "Checks whether `element` is in the bar that shows the dictation. A press there
  does not end the editing of a block."
  [element]
  (some? (.closest element ".dictation-bar")))
