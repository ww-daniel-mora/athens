(ns athens.views.left-sidebar.subs
  (:require
    [athens.reactive :as reactive]
    [athens.views.left-sidebar.shared :as shared]
    [re-frame.core         :as rf]))


(defn get-sidebar-open?
  []
  (let [user-page @(rf/subscribe [:presence/user-page])
        props     (-> (reactive/get-reactive-node-document [:node/title user-page])
                      :block/properties)
        closed?     (-> (get props (shared/ns-str "/closed?"))
                        boolean)]
    (not closed?)))


(defn get-widget-open?
  [widget-id]
  (let [user-page @(rf/subscribe [:presence/user-page])
        props (-> (reactive/get-reactive-node-document [:node/title user-page])
                  :block/properties)
        closed? (-> (get props (shared/ns-str "/widgets/" widget-id "/closed?"))
                    boolean)]
    (not closed?)))


(rf/reg-sub
  :left-sidebar/open
  (fn []
    (get-sidebar-open?)))
