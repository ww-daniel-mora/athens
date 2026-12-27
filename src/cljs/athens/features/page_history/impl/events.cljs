(ns ^:no-doc athens.features.page-history.impl.events
  (:require
    [athens.common-db :as common-db]
    [athens.db :as db]
    [athens.events.when-here :as when-here]
    [athens.features.page-history.impl.film :as film]
    [athens.features.page-history.impl.restore :as restore]
    [athens.features.page-history.impl.state :as state]
    [athens.lib.dates.core :as dates]
    [athens.lib.undo.core :as undo]
    [athens.lib.wire.core :as wire]
    [re-frame.core :as rf]))


(defn- title-now
  "What to ask for the page by: it can get another name meanwhile."
  [{:keys [uid title]}]
  (or (common-db/get-page-title @db/dsdb uid) title))


(defn- path
  [history & more]
  (apply str "/pages/" (js/encodeURIComponent (title-now history)) "/history" more))


(defn- read-version
  [json]
  (update (wire/internal "version" json) :version/time #(some-> % js/Date.parse)))


(defn- continue
  "The effects of a new state: it is kept, and what it needs is asked for."
  [db history]
  (let [[{:keys [id] :as history} asks] (state/ask history)]
    {:db (assoc db ::history history)
     :fx (for [[n seq] asks]
           [:api {:path       "/blocks"
                  :query      {:near-block (:uid history) :at seq}
                  :all?       true
                  :on-success [::blocks-received id n seq]
                  :on-failure [::page-failed id n]}])}))


(defn- command
  "A handler that changes the state, and does nothing without a history."
  [change]
  (fn [{:keys [db]} [_ & args]]
    (when-some [history (::history db)]
      (continue db (apply change history args)))))


(defn- answer
  "A handler for an answer of the server. One for another history is late."
  [handle]
  (fn [{:keys [db]} [_ history-id & args]]
    (let [history (::history db)]
      (when (and history (= history-id (:id history)))
        (apply handle db history args)))))


(rf/reg-event-fx
  ::open
  (fn [_ [_ title]]
    ;; In this order: going to a page closes what covers it.
    {:fx [[:dispatch [:navigate :page-by-title {:title title}]]
          [:dispatch [::show title]]]}))


(rf/reg-event-fx
  ::show
  (fn [{:keys [db]} [_ title]]
    (let [history (state/start title (common-db/get-page-uid @db/dsdb title))]
      {:db (assoc db ::history history)
       ;; Nothing is edited while the history covers the page.
       :fx [[:dispatch [:editing/uid nil]]
            [:api {:path       (path history)
                   :all?       true
                   :read       read-version
                   :on-success [::versions-received (:id history)]
                   :on-failure [::failed (:id history)]}]]})))


(rf/reg-event-db ::close (fn [db _] (dissoc db ::history)))


(rf/reg-event-fx
  ::versions-received
  (answer
    (fn [db history versions]
      (continue db (state/receive-versions history versions)))))


(rf/reg-event-fx
  ::failed
  (answer
    (fn [db history _error]
      {:db (assoc db ::history (assoc history :status :failed))})))


(rf/reg-event-fx
  ::blocks-received
  (answer
    (fn [db history n seq [{:keys [page]} :as blocks]]
      (if page
        (continue db (state/receive-page history n (film/document page blocks)))
        ;; Without a block nothing says which name the page had.
        {:fx [[:api {:path       (path history "/" seq)
                     :on-success [::empty-page-received (:id history) n]
                     :on-failure [::page-failed (:id history) n]}]]}))))


(rf/reg-event-fx
  ::empty-page-received
  (answer
    (fn [db history n page]
      (continue db (state/receive-page history n (film/document page []))))))


(rf/reg-event-fx
  ::page-failed
  (answer
    (fn [db history n {:keys [status]}]
      (if (= 404 status)
        (continue db (state/receive-page history n nil))
        {:db (assoc db ::history (assoc history :status :failed))}))))


(rf/reg-event-fx ::go-to (command state/go-to))
(rf/reg-event-fx ::pause (command state/pause))
(rf/reg-event-fx ::faster (command (fn [history] (update history :speed {1 2, 2 4, 4 1}))))


(rf/reg-event-fx
  ::play
  (fn [{:keys [db]} _]
    (when-some [history (::history db)]
      (when-not (:playing? history)
        (assoc (continue db (state/play history)) ::next-frame :first)))))


(rf/reg-event-fx
  ::frame
  (fn [{:keys [db]} [_ before now]]
    (when-some [history (::history db)]
      (when (:playing? history)
        ;; A tab in the background gets no frames. It goes on where it was.
        (let [history (state/tick history (if (= :first before) 0 (min 100 (- now before))))]
          (cond-> (continue db history)
            (:playing? history) (assoc ::next-frame now)))))))


(defonce ^:private waiting-frame (atom nil))


(rf/reg-fx
  ::next-frame
  (fn [before]
    ;; Only one at a time: two would play at twice the speed.
    (some-> @waiting-frame js/window.cancelAnimationFrame)
    (reset! waiting-frame (js/window.requestAnimationFrame #(rf/dispatch [::frame before %])))))


(defn- newest-restore
  "The id of the newest restore that can be undone, or nil."
  [db]
  (some->> (undo/recent-undos db 20)
           (map second)
           (filter #(= :page-history/restore (get-in % [:event/op :op/trigger :op/type])))
           last
           :event/id))


(rf/reg-event-fx
  ::restore
  [(when-here/needs (fn [db _]
                      (when-some [{:keys [uid pages at]} (::history db)]
                        (restore/reads uid (get-in pages [at :document])))))]
  (fn [{:keys [db]} _]
    (let [{:keys [uid pages versions at] :as history} (some-> (::history db) state/pause)
          document (when history (get-in pages [at :document]))]
      (cond
        (nil? document)
        nil

        (common-db/get-page-title @db/dsdb uid)
        (let [time (:version/time (nth versions (dec at)))]
          {:db (dissoc db ::history)
           :fx [[:dispatch [:graph/transact :page-history/restore
                            #(restore/ops % uid document time)
                            {:on-success [[::restored time (newest-restore db)]]}]]]})

        :else
        {:toast #js {:status "error" :title "This page was deleted, so it cannot be restored"}}))))


(rf/reg-event-fx
  ::restored
  (fn [{:keys [db]} [_ time before]]
    ;; The same as before when there was nothing to change.
    (let [id (when-not (= before (newest-restore db)) (newest-restore db))]
      {:toast (cond-> {:status "success"
                       :title  (if time
                                 (str "The page is as it was on " (dates/timestamp-string time))
                                 "The page is as it was")}
                id   (assoc :action {:label "Undo" :onClick #(rf/dispatch [::take-back id])})
                true clj->js)})))


(rf/reg-event-fx
  ::take-back
  (fn [{:keys [db]} [_ id]]
    (if (= id (some-> (undo/recent-undos db 1) first second :event/id))
      {:fx [[:dispatch [:undo]]]}
      {:toast #js {:status "info" :title "You changed something else since. Undo that first."}})))
