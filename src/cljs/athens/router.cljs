(ns athens.router
  (:require
    ["/components/hooks/useBackCloses" :refer [isOverlayEntry]]
    [athens.common-db                   :as common-db]
    [athens.common.logging              :as log]
    [athens.db                          :as db]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.lib.dates.core              :as dates]
    [athens.madlibs.stepper             :as stepper]
    [day8.re-frame.tracing              :refer-macros [fn-traced]]
    [re-frame.core                      :as rf :refer [reg-sub]]
    [re-frame.db                        :as rf-db]
    [reitit.coercion.spec               :as rss]
    [reitit.frontend                    :as rfe]
    [reitit.frontend.controllers        :as rfc]
    [reitit.frontend.easy               :as rfee]))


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


;; Puts the caret in what was just opened, by dispatching `event`. Not on a
;; coarse pointer, where a script cannot open the keyboard: what opens is there
;; to be read, and a tap edits it. Whatever opens a page goes through this.
(rf/reg-event-fx
  :editing/opened
  (fn [{:keys [db]} [_ event]]
    (when-not (stepper/coarse-pointer-value db)
      {:dispatch event})))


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
           :dispatch-n [[:editing/opened [:editing/first-child (:block/uid page-block)]]]})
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
                        (when-let [parent-uid (and (not loading?)
                                                   (or uid
                                                       (and home?
                                                            (:uid today))))]
                          [:editing/opened [:editing/first-child parent-uid]])]})))))


;; effects

(rf/reg-fx
  :navigate!
  (fn-traced [route]
             ;; The entry of something open becomes the new page's, so that back
             ;; does not land on the old page twice.
             (apply (if (isOverlayEntry) rfee/replace-state rfee/push-state) route)))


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


(defn navigate
  [page]
  (log/debug "navigate:" (pr-str page))
  (rf/dispatch [:navigate page]))


(defn nav-daily-notes
  "When user is already on a date node-page, clicking on daily notes goes to that date and allows scrolling."
  []
  ;; A plain, one-off deref, not rf/subscribe - this is called from
  ;; onClick handlers throughout the app, never from a Reagent render
  ;; pass, so there's no reaction for subscribe to attach to. See
  ;; athens.views.blocks.textarea-keydown/textarea-key-down's own
  ;; docstring for the full reasoning (first fixed there).
  (let [route-uid (current-route-uid-value @rf-db/app-db)]
    (if (dates/is-daily-note route-uid)
      (rf/dispatch [:daily-note/reset [route-uid]])
      (rf/dispatch [:daily-note/reset []]))
    (navigate :home)))


(defn navigate-page
  "Navigate to page by it's title"
  ([title]
   ;; Plain deref, not rf/subscribe - see nav-daily-notes above.
   (let [current-route-page-title (current-route-page-title-value @rf-db/app-db)]
     (log/debug "navigate-page:" (pr-str {:title                    title
                                          :current-route-page-title current-route-page-title}))
     (when-not (= current-route-page-title title)
       (rf/dispatch [:navigate :page-by-title {:title title}]))))
  ([title e]
   (let [shift? (.-shiftKey e)]
     (if shift?
       (do
         (.. js/window getSelection empty)
         (.. e preventDefault)
         (right-sidebar/open-item! [:page title]))
       (navigate-page title)))))


(defn navigate-uid
  "Don't navigate if already on the page."
  ([uid]
   ;; Plain deref, not rf/subscribe - see nav-daily-notes above.
   (let [[uid _embed-id]   (db/uid-and-embed-id uid)
         current-route-uid (current-route-uid-value @rf-db/app-db)]
     (when (not= current-route-uid uid)
       (rf/dispatch [:navigate :page {:id uid}]))))
  ([uid e]
   (let [[uid _embed-id] (db/uid-and-embed-id uid)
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
