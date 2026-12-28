(ns ^:no-doc athens.features.right-sidebar.impl.events
  (:require
    [athens.events.when-here                  :as when-here]
    [athens.features.right-sidebar.impl.model :as model]
    [athens.self-hosted.presence.subs         :as presence.subs]
    [re-frame.core                            :as rf]))


(defn- edit
  "A handler that makes one edit of the graph. `ops` gets the graph, the title
  of the user's page and the arguments of the event. `op-type` is what the edit
  is called in the event log, so it stays when this namespace moves."
  [op-type ops & effects]
  (fn [{app-db :db} [_ & args]]
    (let [user-page (presence.subs/user-page-value app-db)]
      {:fx (into [[:dispatch [:graph/transact op-type #(apply ops % user-page args)]]]
                 effects)})))


(def ^:private my-page
  "The page that these edits read has to be here."
  [(when-here/needs (fn [db _] [[:page (presence.subs/user-page-value db)]]))])


(rf/reg-event-fx ::open-item my-page (edit :right-sidebar/open-item model/open-item [::scroll-to-top nil]))
(rf/reg-event-fx ::remove-item my-page (edit :right-sidebar/remove-item (fn [db page id] (model/remove-items db page #(= id (:id %))))))
(rf/reg-event-fx ::remove-page my-page (edit :right-sidebar/remove-page (fn [db page title] (model/remove-items db page #(#{[:page title] [:graph title]} (:shows %))))))
(rf/reg-event-fx ::replace-item my-page (edit :right-sidebar/replace-item model/replace-item))
(rf/reg-event-fx ::move-item my-page (edit :right-sidebar/move-item model/move-item))
(rf/reg-event-fx ::toggle-item my-page (edit :right-sidebar/toggle-item model/toggle-item))
(rf/reg-event-fx ::toggle my-page (edit :right-sidebar/toggle model/toggle))
(rf/reg-event-fx ::clear my-page (edit :right-sidebar/clear model/clear))
(rf/reg-event-fx ::set-width my-page (edit :right-sidebar/set-width model/set-width))


(rf/reg-fx
  ::scroll-to-top
  (fn [_]
    (when-let [el (js/document.querySelector ".right-sidebar-content")]
      (set! (.-scrollTop el) 0))))
