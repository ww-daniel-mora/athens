(ns athens.router
  (:require
    ["/components/utils/overlayHistory" :refer [goBack leavePage uncoverPage]]
    [athens.common-db                   :as common-db]
    [athens.db                          :as db]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.features.sync.core          :as sync]
    [athens.lib.dates.core              :as dates]
    [athens.lib.embeds.core             :as embeds]
    [athens.lib.logging.core            :as log]
    [day8.re-frame.tracing              :refer-macros [fn-traced]]
    [re-frame.core                      :as rf :refer [reg-sub]]
    [re-frame.db                        :as rf-db]
    [reitit.coercion.spec               :as rss]
    [reitit.frontend                    :as rfe]
    [reitit.frontend.controllers        :as rfc]
    [reitit.frontend.easy               :as rfee]))


;; Someone else deleted the page on the screen.
(sync/on-change! :page-gone
                 (fn [{:keys [title]}]
                   [[:alert/js (str "Someone deleted the page \"" title "\", or merged it into another one.")]
                    [:navigate :home]]))


;; subs
(reg-sub
  :current-route
  (fn [db]
    (-> db :current-route)))


(defn current-route-uid-value
  "Plain equivalent of the :current-route/uid sub - see
  athens.subs/feature-flags-value's docstring for why a non-subscribing
  twin exists."
  [db]
  (-> db :current-route :path-params :id))


(reg-sub
  :current-route/uid
  (fn [db]
    (current-route-uid-value db)))


(defn current-route-page-title-value
  [db]
  (-> db :current-route :path-params :title))


(reg-sub
  :current-route/page-title
  (fn [db]
    (current-route-page-title-value db)))


(defn current-route-uid-compat-value
  [db]
  (or (current-route-uid-value db)
      (when-let [title (current-route-page-title-value db)]
        (common-db/get-page-uid @db/dsdb title))))


(reg-sub
  :current-route/uid-compat
  :<- [:current-route/uid]
  :<- [:current-route/page-title]
  (fn [[uid title]]
    (or uid
        (when title
          (common-db/get-page-uid @db/dsdb title)))))


(defn current-route-name-value
  [db]
  (-> db :current-route :data :name))


(reg-sub
  :current-route/name
  (fn [db]
    (current-route-name-value db)))


;; events
(rf/reg-event-fx
  :navigate
  (fn [{:keys [db]} [_ & route]]
    (log/debug ":navigate route:" (pr-str route))
    {:navigate! route
     :db        db}))


(rf/reg-event-fx
  :navigated
  (fn [{:keys [db]} [_ new-match]]
    (log/debug "navigated, new-match:" (pr-str new-match))
    (let [old-match      (:current-route db)
          route-name     (-> new-match :data :name)
          nav-page?      (= :page-by-title route-name)
          controllers    (rfc/apply-controllers (:controllers old-match) new-match)
          loading?       (:loading? db)]
      (if nav-page?
        (let [page-title (-> new-match :path-params :title)
              page-block (common-db/get-block @db/dsdb [:node/title page-title])
              html-title (str page-title " | Athens")]
          (set! (.-title js/document) html-title)
          {:db         (-> db
                           (assoc :current-route (assoc new-match :controllers controllers))
                           (dissoc :merge-prompt))
           :timeout    {:action :clear
                        :id     :merge-prompt}
           :dispatch-n [[:editing/page-opened (:block/uid page-block)]]})
        (let [uid               (-> new-match :path-params :id)
              ;; TODO make the page title query work when zoomed in on a block
              node-title        (common-db/get-page-title @db/dsdb uid)
              home?             (= route-name :home)
              html-title-prefix (cond
                                  node-title            node-title
                                  (= route-name :pages) "All Pages"
                                  (= route-name :graph) "Graph"
                                  (= route-name :settings) "Settings"
                                  home?                 "Daily Notes")
              html-title        (if html-title-prefix
                                  (str html-title-prefix " | Athens")
                                  "Athens")
              today             (dates/get-day)]
          (set! (.-title js/document) html-title)
          {:db         (-> db
                           (assoc :current-route (assoc new-match :controllers controllers))
                           (dissoc :merge-prompt))
           :timeout    {:action :clear
                        :id     :merge-prompt}
           :dispatch-n [(when home?
                          [:daily-note/ensure-day today])
                        (when-not loading?
                          [:editing/page-opened (or uid (when home? (:uid today)))])]})))))


;; router definition

(def routes
  ["/"
   ["" {:name :home}]
   ["settings" {:name :settings}]
   ["pages" {:name :pages}]
   ["page-t/:title" {:name :page-by-title}]
   ["page/:id" {:name :page}]
   ["graph" {:name :graph}]])


(def router
  (rfe/router
    routes
    {:data {:coercion rss/coercion}}))


(defn on-navigate
  [new-match]
  (when new-match
    (rf/dispatch [:navigated new-match])))


;; effects

(defn- open-path
  "The path of the page that is open. The app's bare address is the home page."
  []
  (let [path (subs (.. js/window -location -hash) 1)]
    (if (= "" path) "/" path)))


(defn- shown
  "What a route shows. The two addresses of a page, by uid and by title, show the
  same."
  [route-name {:keys [id title]}]
  (case route-name
    :page          [:page id]
    :page-by-title [:page (or (common-db/get-page-uid @db/dsdb title) title)]
    route-name))


(rf/reg-fx
  :navigate!
  (fn-traced [[route-name params :as route]]
             (let [{:keys [data path-params] :as open} (rfe/match-by-path router (open-path))]
               (if (= (shown route-name params) (shown (:name data) path-params))
                 ;; What is open needs no entry of its own: back would seem to do
                 ;; nothing.
                 (do (uncoverPage)
                     ;; The feed can start at another day than it did.
                     (when (= :home route-name)
                       (on-navigate open)))
                 (leavePage (fn [on-overlay?]
                              (apply (if on-overlay? rfee/replace-state rfee/push-state) route)))))))


;; going somewhere

(defn go-back!
  "Leaves the page for the one before it, also from an open drawer."
  []
  (goBack))


(defn navigate
  [page]
  (log/debug "navigate:" (pr-str page))
  (rf/dispatch [:navigate page]))


(defn- open-feed
  "Goes to the feed of daily notes, which starts at the `day-uids`, or at today
  without any."
  [day-uids]
  (rf/dispatch [:daily-note/reset day-uids])
  (navigate :home))


(defn nav-today
  "Goes to the feed, at today."
  []
  (open-feed []))


(defn nav-daily-notes
  "Goes to the feed. From the page of a day it starts at that day, else at today."
  []
  ;; A deref, not a subscription: click handlers call this, outside a render.
  (let [route-uid (current-route-uid-value @rf-db/app-db)]
    (open-feed (if (dates/is-daily-note route-uid) [route-uid] []))))


(defn navigate-page
  "Navigate to page by it's title"
  ([title]
   (rf/dispatch [:navigate :page-by-title {:title title}]))
  ([title e]
   (let [shift? (.-shiftKey e)]
     (if shift?
       (do
         (.. js/window getSelection empty)
         (.. e preventDefault)
         (right-sidebar/open-item! [:page title]))
       (navigate-page title)))))


(defn navigate-uid
  "Navigate to the page or block at `uid`."
  ([uid]
   (rf/dispatch [:navigate :page {:id (embeds/own-uid uid)}]))
  ([uid e]
   (let [uid             (embeds/own-uid uid)
         shift           (.. e -shiftKey)]
     (if shift
       (do
         (.. js/window getSelection empty)
         (.. e preventDefault)
         (right-sidebar/open-item! [:block uid]))
       (navigate-uid uid)))))


(defn init-routes!
  []
  (log/info "Initializing routes")
  (rfee/start!
    router
    on-navigate
    {:use-fragment true}))


(rf/reg-event-fx
  :init-routes!
  (fn [_ _]
    (init-routes!)
    {}))


;; Permalink param processing

(def graph-name-param-key "graph-name")
(def graph-url-param-key "graph-url")


(defn consume-graph-params
  "Removes and returns the graph params in the current URL, if any."
  []
  ;; Note: don't use the reitit.frontend functions here, as the router
  ;; it not yet initialized during boot.
  (let [window-url (js/URL. js/window.location)
        name       (.. window-url -searchParams (get graph-name-param-key))
        url        (.. window-url -searchParams (get graph-url-param-key))]
    (when url
      ;; Replace history with a version without the graph params.
      (.. window-url -searchParams (delete graph-name-param-key))
      (.. window-url -searchParams (delete graph-url-param-key))
      (js/history.replaceState js/history.state nil window-url)
      [(or name url) url])))


(defn create-url-with-graph-params
  "Create a URL containing graph-id."
  [name url]
  (let [created-url (js/URL. js/window.location)]
    (.. created-url -searchParams (set graph-name-param-key name))
    (.. created-url -searchParams (set graph-url-param-key url))
    (.toString created-url)))
