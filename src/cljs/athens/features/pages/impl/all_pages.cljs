(ns ^:no-doc athens.features.pages.impl.all-pages
  (:require
    ["/components/AllPagesTable/AllPagesTable" :refer [AllPagesTable]]
    [athens.lib.dates.core                     :as dates]
    [athens.lib.wire.core                      :as wire]
    [athens.router                             :as router]
    [clojure.string                            :refer [lower-case]]
    [re-frame.core                             :as rf]
    [reagent.core                              :as r]))


;; Sort state and logic

(defn- get-sorted-by
  [db]
  (get db :all-pages/sorted-by :links-count))


(rf/reg-sub
  :all-pages/sorted-by
  (fn [db _]
    (get-sorted-by db)))


(rf/reg-sub
  :all-pages/sort-order-ascending?
  (fn [db _]
    (get db :all-pages/sort-order-ascending? false)))


(def ^:private sort-fn
  {:title       (comp lower-case :page/title)
   :links-count :page/link-count
   :modified    :page/edited-at
   :created     :page/created-at})


(rf/reg-sub
  ::pages
  (fn [db _]
    (::pages db)))


(rf/reg-sub
  ::sorted
  :<- [::pages]
  :<- [:all-pages/sorted-by]
  :<- [:all-pages/sort-order-ascending?]
  (fn [[pages sorted-by growing?] _]
    (sort-by (get sort-fn sorted-by)
             (if growing? compare (comp - compare))
             pages)))


(defn- read-page
  [json]
  (-> (wire/internal "page" json)
      (update :page/created-at #(some-> % js/Date.parse))
      (update :page/edited-at #(some-> % js/Date.parse))))


;; The list from the last time stays until the new one is there.
(rf/reg-event-fx
  ::load
  (fn [_ _]
    {:api {:path       "/pages"
           :all?       true
           :read       read-page
           :on-success [::loaded]
           :on-failure [::failed]}}))


(rf/reg-event-db ::loaded (fn [db [_ pages]] (assoc db ::pages pages)))


(rf/reg-event-fx
  ::failed
  (fn [_ _]
    {:toast (clj->js {:status "error" :title "Couldn't load the pages" :description "Athens does not answer."})}))


(rf/reg-event-fx
  :all-pages/sort-by
  (fn [{:keys [db]} [_ column-id]]
    (let [sorted-column (get-sorted-by db)
          db'           (if (= column-id sorted-column)
                          (update db :all-pages/sort-order-ascending? not)
                          (-> db
                              (assoc :all-pages/sorted-by column-id)
                              (assoc :all-pages/sort-order-ascending? (= column-id :title))))]
      {:db db'})))


(defn- row
  [{:page/keys [title link-count created-at edited-at]}]
  {:title    title
   :links    link-count
   :created  (dates/timestamp-string created-at)
   :modified (dates/timestamp-string edited-at)})


(defn- table
  []
  [:> AllPagesTable {:sortedPages   (clj->js (map row @(rf/subscribe [::sorted])))
                     :sortedBy      @(rf/subscribe [:all-pages/sorted-by])
                     :sortDirection (if @(rf/subscribe [:all-pages/sort-order-ascending?]) "asc" "desc")
                     :onClickSort   #(rf/dispatch [:all-pages/sort-by (keyword %)])
                     :onClickItem   (fn [e title]
                                      (router/navigate-page title e))}])


(defn page
  []
  (r/with-let [_ (rf/dispatch [::load])]
              [table]))
