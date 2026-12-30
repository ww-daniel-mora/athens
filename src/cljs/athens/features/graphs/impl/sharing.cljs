(ns ^:no-doc athens.features.graphs.impl.sharing
  "Who is in a graph, what your agents may do there, deleting it, and what an admin sees of
  all graphs.
  Each change is made at once."
  (:require
    [athens.features.graphs.impl.known :as known]
    [athens.features.session.core      :as session]
    [athens.lib.problem.core           :as problem]
    [athens.lib.saving.core            :as saving]
    [athens.lib.wire.core              :as wire]
    [re-frame.core                     :as rf]))


(rf/reg-sub ::error (fn [db _] (::error db)))
(rf/reg-sub ::invite (fn [db _] (::invite db)))


(defn- ask
  "Sends a request. What was said about the one before goes away."
  [db request]
  {:db  (dissoc db ::error ::group-error ::invite)
   :api (merge {:on-failure [::refused]} request)})


(defn- save
  "Like `ask`, for a change that has no button: the page says what became of it."
  [db request]
  (let [{:keys [db api]} (ask db request)]
    (saving/save db api)))


(defn- path
  [graph & parts]
  (apply str "/graphs/" graph parts))


(rf/reg-event-db
  ::refused
  (fn [db [_ response]]
    (assoc db ::error (problem/detail response))))


(rf/reg-event-db ::forget (fn [db _] (dissoc db ::error ::group-error ::invite)))


;; People

(rf/reg-event-fx
  ::add-person
  (fn [{:keys [db]} [_ graph email]]
    (ask db {:method     :post
             :path       (path graph "/people")
             :body       {:email email}
             :read       (known/reader db)
             :on-success [::known/changed]
             :on-failure [::not-added graph email]})))


;; Where people make their account by signing in, nobody is invited. Elsewhere only an admin
;; makes accounts, and anyone else is told what the server says.
(rf/reg-event-db
  ::not-added
  (fn [db [_ graph email {:keys [body] :as response}]]
    (cond
      (not= "urn:athens:problem:no-account" (:type body))
      (assoc db ::error (problem/detail response))

      (session/can? db :sign-up)
      (assoc db ::invite {:state :sign-in-first :email email})

      (= :admin (:user/role (session/me db)))
      (assoc db ::invite {:state :offered :graph graph :email email :by-email? (session/can? db :email)})

      :else
      (assoc db ::error (str (problem/detail response) " An admin of this Athens can invite them.")))))


(rf/reg-event-fx
  ::invite
  (fn [{:keys [db]} _]
    (let [{:keys [graph email by-email?]} (::invite db)]
      (ask db {:method     :post
               :path       "/admin/invites"
               :body       (cond-> {:kind (if by-email? "email" "link") :role "member" :graph graph}
                             by-email? (assoc :email email))
               :on-success [::invited email]}))))


(rf/reg-event-db
  ::invited
  (fn [db [_ email {:keys [url]}]]
    ;; Without a public address of its own, the server gives a link without the server.
    (assoc db ::invite (if url
                         {:state :link :url (.-href (js/URL. url (.-origin js/location)))}
                         {:state :sent :email email}))))


(rf/reg-event-fx
  ::change-role
  (fn [{:keys [db]} [_ graph person role]]
    (save db {:method     :patch
              :path       (path graph "/people/" person)
              :body       {:role role}
              :read       (known/reader db)
              :on-success [::known/changed]})))


(rf/reg-event-fx
  ::remove-person
  (fn [{:keys [db]} [_ graph person]]
    (save db {:method     :delete
              :path       (path graph "/people/" person)
              :on-success [::known/load]})))


(rf/reg-event-fx
  ::leave
  (fn [{:keys [db]} [_ graph]]
    (ask db {:method     :delete
             :path       (path graph "/people/" (:user/uid (session/me db)))
             :on-success [::left]})))


;; A new start, as what is open belongs to the graph. The address of the server goes on to
;; another graph when it has to.
(rf/reg-event-fx
  ::left
  (fn [_ _]
    {::known/remember!        {:last "/"}
     ::known/replace-address! "/"}))


;; Groups

(rf/reg-sub ::group-error (fn [db _] (::group-error db)))
(rf/reg-sub ::my-groups (fn [db _] (::my-groups db)))


(rf/reg-event-fx
  ::load-my-groups
  (fn [_ _]
    {:api {:path       "/groups"
           :all?       true
           :read       :name
           :on-success [::my-groups-loaded]
           :on-failure [::group-refused]}}))


(rf/reg-event-db
  ::group-refused
  (fn [db [_ response]]
    (assoc db ::group-error (problem/detail response))))


(rf/reg-sub ::all-groups (fn [db _] (::all-groups db)))


;; Only a directory knows them all, and only an admin may see them.
(rf/reg-event-fx
  ::load-all-groups
  (fn [_ _]
    {:api {:path       "/admin/groups"
           :all?       true
           :read       :name
           :on-success [::all-groups-loaded]
           :on-failure [::group-refused]}}))


(rf/reg-event-db ::all-groups-loaded (fn [db [_ groups]] (assoc db ::all-groups groups)))


(rf/reg-event-db ::my-groups-loaded (fn [db [_ groups]] (assoc db ::my-groups groups)))


(rf/reg-event-fx
  ::add-group
  (fn [{:keys [db]} [_ graph group]]
    (save db {:method     :post
              :path       (path graph "/groups")
              :body       {:name group}
              :read       (known/reader db)
              :on-success [::known/changed]
              :on-failure [::group-refused]})))


(rf/reg-event-fx
  ::remove-group
  (fn [{:keys [db]} [_ graph group]]
    (save db {:method     :delete
              :path       (path graph "/groups/" group)
              :read       (known/reader db)
              :on-success [::known/changed]
              :on-failure [::group-refused]})))


;; Deleting

(rf/reg-sub ::deleting? (fn [db _] (::deleting? db)))


(rf/reg-event-fx
  ::delete
  (fn [{:keys [db]} [_ graph]]
    (-> (ask db {:method     :delete
                 :path       (path graph)
                 :on-success [::left]
                 :on-failure [::not-deleted]})
        (assoc-in [:db ::deleting?] true))))


(rf/reg-event-fx
  ::not-deleted
  (fn [{:keys [db]} [_ response]]
    {:db       (dissoc db ::deleting?)
     :dispatch [::refused response]}))


;; Agents

(rf/reg-event-fx
  ::let-agents
  (fn [{:keys [db]} [_ graph access]]
    (save db {:method     :put
              :path       (path graph "/agents")
              :body       {:access access}
              :read       (known/reader db)
              :on-success [::known/changed]})))


;; For an admin

(defn- read-summary
  [json]
  (-> (wire/internal json)
      (update :color keyword)
      (update :owners (partial mapv :display-name))))


(rf/reg-sub ::every (fn [db _] (::every db)))
(rf/reg-sub ::accounts (fn [db _] (::accounts db)))
(rf/reg-sub ::every-error (fn [db _] (::every-error db)))


(rf/reg-event-fx
  ::load-every
  (fn [{:keys [db]} _]
    {:db (dissoc db ::every-error)
     :fx [[:api {:path       "/admin/graphs"
                 :all?       true
                 :read       read-summary
                 :on-success [::every-loaded]
                 :on-failure [::every-refused]}]]}))


(rf/reg-event-fx
  ::every-loaded
  (fn [{:keys [db]} [_ graphs]]
    (cond-> {:db (assoc db ::every graphs)}
      ;; To choose an owner from.
      (some (comp empty? :owners) graphs)
      (assoc :api {:path       "/admin/users"
                   :all?       true
                   :read       session/read-account
                   :on-success [::accounts-loaded]
                   :on-failure [::every-refused]}))))


(rf/reg-event-db
  ::accounts-loaded
  (fn [db [_ accounts]]
    (assoc db ::accounts (filterv (comp #{:active} :user/status) accounts))))


(rf/reg-event-db
  ::every-refused
  (fn [db [_ response]]
    (assoc db ::every-error (problem/detail response))))


(rf/reg-event-fx
  ::name-owner
  (fn [{:keys [db]} [_ graph person]]
    (saving/save (dissoc db ::every-error)
                 {:method     :put
                  :path       (str "/admin/graphs/" graph "/owner")
                  :body       {:user person}
                  :on-success [::load-every]
                  :on-failure [::every-refused]})))
