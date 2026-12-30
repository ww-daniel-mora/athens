(ns ^:no-doc athens.features.graphs.impl.known
  "The graphs that the server says someone is in, as `athens.features.graphs.core`
  describes them."
  (:require
    [athens.features.graphs.impl.device :as device]
    [athens.features.session.core       :as session]
    [athens.lib.graph-address.core      :as graph-address]
    [athens.lib.logging.core            :as log]
    [athens.lib.wire.core               :as wire]
    [re-frame.core                      :as rf]))


(defn here
  "The address of the graph that is open."
  []
  (str (graph-address/current-root) "/"))


(defn- words-for
  [others]
  (case (count others)
    0 "Only you"
    1 (str "You and " (:name (first others)))
    (str (inc (count others)) " people")))


(defn reader
  "The function that makes a graph of what the server sends."
  [db]
  (let [my-uid (:user/uid (session/me db))]
    (fn [json]
      (let [{:keys [people address] :as graph} (wire/internal json)
            everyone (mapv (fn [{:keys [uid display-name role from-groups]}]
                             (cond-> {:uid uid :name display-name :role (keyword role) :me? (= my-uid uid)}
                               from-groups (assoc :groups from-groups)))
                           people)]
        (-> (select-keys graph [:uid :name :address :groups])
            (assoc :color    (keyword (:color graph))
                   :role     (keyword (:role graph))
                   :agents   (keyword (:agent-access graph))
                   :people   (words-for (remove :me? everyone))
                   :everyone everyone
                   :here?    (= (here) address)))))))


(rf/reg-event-fx
  ::load
  (fn [{:keys [db]} _]
    {:api {:path       "/graphs"
           :all?       true
           :read       (reader db)
           :on-success [::loaded]
           :on-failure [::load-failed]}}))


(rf/reg-fx ::remember! device/remember!)
(rf/reg-fx ::show-color! device/show-color!)
(rf/reg-fx ::replace-address! (fn [address] (.replace js/location address)))


(defn- home-of
  "The graph to go to from the bare address of the server, for someone who is in some graph
  and not in the first one."
  [graphs]
  (when (and (= "/" (here)) (not-any? :here? graphs))
    (first graphs)))


(rf/reg-event-fx
  ::loaded
  (fn [{:keys [db]} [_ graphs]]
    (let [open (some #(when (:here? %) %) graphs)
          home (home-of graphs)]
      (cond-> {:db           (assoc db ::all graphs)
               ::show-color! (:color open)
               ;; Whoever is not in this graph starts with the first one next time.
               ::remember!   {:last (:address open "/")}}
        home (assoc ::replace-address! (:address home))))))


(rf/reg-event-fx
  ::load-failed
  (fn [_ [_ {:keys [status]}]]
    (log/warn "The list of graphs did not come:" status)
    nil))


(rf/reg-event-fx
  ::changed
  (fn [{:keys [db]} [_ {:keys [uid color here?] :as graph}]]
    (cond-> {:db (update db ::all (partial mapv #(if (= uid (:uid %)) graph %)))}
      here? (assoc ::show-color! color))))


(rf/reg-sub ::all (fn [db _] (::all db)))


(rf/reg-sub
  ::closed?
  :<- [::all]
  (fn [graphs _]
    (and (some? graphs) (not-any? :here? graphs) (nil? (home-of graphs)))))
