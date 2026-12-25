(ns athens.features.right-sidebar.impl.events
  (:require
    [athens.features.right-sidebar.impl.model :as model]
    [athens.self-hosted.presence.subs         :as presence.subs]
    [re-frame.core                            :as rf]))


(defn- reg-edit
  "Registers an event that is one edit of the graph. `ops` gets the graph, the
  title of the user's page and the arguments of the event."
  [id ops & effects]
  (rf/reg-event-fx
    id
    (fn [{app-db :db} [_ & args]]
      (let [user-page (presence.subs/user-page-value app-db)]
        {:fx (into [[:dispatch [:graph/transact id #(apply ops % user-page args)]]]
                   effects)}))))


(reg-edit ::open-item model/open-item [::scroll-to-top nil])
(reg-edit ::remove-item (fn [db page id] (model/remove-items db page #(= id (:id %)))))
(reg-edit ::remove-page (fn [db page title] (model/remove-items db page #(#{[:page title] [:graph title]} (:shows %)))))
(reg-edit ::replace-item model/replace-item)
(reg-edit ::move-item (fn [db _page id where other-id] (model/move-item db id where other-id)))
(reg-edit ::toggle-item (fn [db _page id] (model/toggle-item db id)))
(reg-edit ::toggle model/toggle)
(reg-edit ::clear model/clear)
(reg-edit ::set-width model/set-width)


(rf/reg-fx
  ::scroll-to-top
  (fn [_]
    (when-let [el (js/document.querySelector ".right-sidebar-content")]
      (set! (.-scrollTop el) 0))))
