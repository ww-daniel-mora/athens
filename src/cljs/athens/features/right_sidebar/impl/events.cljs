(ns athens.features.right-sidebar.impl.events
  (:require
    [athens.features.right-sidebar.impl.model :as model]
    [athens.self-hosted.presence.subs         :as presence.subs]
    [re-frame.core                            :as rf]))


(defn- edit
  "A handler that makes one edit of the graph. `ops` gets the graph, the title
  of the user's page and the arguments of the event."
  [ops & effects]
  (fn [{app-db :db} [id & args]]
    (let [user-page (presence.subs/user-page-value app-db)]
      {:fx (into [[:dispatch [:graph/transact id #(apply ops % user-page args)]]]
                 effects)})))


(rf/reg-event-fx ::open-item (edit model/open-item [::scroll-to-top nil]))
(rf/reg-event-fx ::remove-item (edit (fn [db page id] (model/remove-items db page #(= id (:id %))))))
(rf/reg-event-fx ::remove-page (edit (fn [db page title] (model/remove-items db page #(#{[:page title] [:graph title]} (:shows %))))))
(rf/reg-event-fx ::replace-item (edit model/replace-item))
(rf/reg-event-fx ::move-item (edit (fn [db _page id where other-id] (model/move-item db id where other-id))))
(rf/reg-event-fx ::toggle-item (edit (fn [db _page id] (model/toggle-item db id))))
(rf/reg-event-fx ::toggle (edit model/toggle))
(rf/reg-event-fx ::clear (edit model/clear))
(rf/reg-event-fx ::set-width (edit model/set-width))


(rf/reg-fx
  ::scroll-to-top
  (fn [_]
    (when-let [el (js/document.querySelector ".right-sidebar-content")]
      (set! (.-scrollTop el) 0))))
