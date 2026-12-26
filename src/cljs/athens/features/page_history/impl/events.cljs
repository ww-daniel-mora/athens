(ns ^:no-doc athens.features.page-history.impl.events
  (:require
    [athens.common-db :as common-db]
    [athens.db :as db]
    [athens.features.page-history.impl.film :as film]
    [athens.features.page-history.impl.restore :as restore]
    [athens.features.page-history.impl.state :as state]
    [athens.lib.dates.core :as dates]
    [re-frame.core :as rf]))


(defn- url
  "Asks by the name that the page has now: it can get another one meanwhile."
  [{:keys [uid title]} & more]
  (apply str "/api/v1/pages/" (js/encodeURIComponent (or (common-db/get-page-title @db/dsdb uid) title)) "/history" more))


(defn- request
  [url query on-success on-failure]
  [:http {:url        url
          :method     :get
          :opts       {:with-credentials? true :query-params query}
          :on-success on-success
          :on-failure on-failure}])


(defn- ask-versions
  [{:keys [id] :as history}]
  (request (url history) (state/versions-query history) [::versions-received id] [::failed id]))


(defn- continue
  "The effects of a new state: it is kept, and what it needs is asked for."
  [db history]
  (let [[{:keys [id] :as history} asks] (state/ask history)]
    {:db (assoc db ::history history)
     :fx (for [[n seq] asks]
           (request (url history "/" seq) nil [::page-received id n] [::page-failed id n]))}))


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
            (ask-versions history)]})))


(rf/reg-event-db ::close (fn [db _] (dissoc db ::history)))


(rf/reg-event-fx
  ::versions-received
  (answer
    (fn [db history {:keys [versions]}]
      (let [history (state/receive-versions history versions)]
        (if (= :loading (:status history))
          {:db (assoc db ::history history)
           :fx [(ask-versions history)]}
          (continue db history))))))


(rf/reg-event-fx
  ::failed
  (answer
    (fn [db history _error]
      {:db (assoc db ::history (assoc history :status :failed))})))


(rf/reg-event-fx
  ::page-received
  (answer
    (fn [db history n document]
      (continue db (state/receive-page history n (film/read-document document))))))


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


(rf/reg-event-fx
  ::restore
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
                            {:on-success [[::restored time]]}]]]})

        :else
        {:toast #js {:status "error" :title "This page was deleted, so it cannot be restored"}}))))


(rf/reg-event-fx
  ::restored
  (fn [_ [_ time]]
    {:toast #js {:status "success"
                 :title  (str "The page is as it was on " (dates/timestamp-string time))
                 :action #js {:label "Undo" :onClick #(rf/dispatch [:undo])}}}))
