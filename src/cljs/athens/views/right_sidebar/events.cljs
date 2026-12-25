(ns athens.views.right-sidebar.events
  (:require
    [athens.common-db :as common-db]
    [athens.common-events :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.db :as db]
    [athens.self-hosted.presence.subs :as presence.subs]
    [athens.views.right-sidebar.shared :as shared]
    [re-frame.core :as rf :refer [reg-event-fx]]))


;; UI

(reg-event-fx
  :right-sidebar/toggle
  (fn [{app-db :db} _]
    (let [user-page (presence.subs/user-page-value app-db)]
      {:fx [[:dispatch [:graph/update-in [:node/title user-page] [(shared/ns-str "/open?")]
                        (fn [db uid]
                          (let [exists? (common-db/block-exists? db [:block/uid uid])]
                            [(if exists?
                               (graph-ops/build-block-remove-op db uid)
                               (graph-ops/build-block-save-op db uid ""))]))]]]})))


(reg-event-fx
  :right-sidebar/close
  (fn [{app-db :db} _]
    (let [user-page (presence.subs/user-page-value app-db)]
      {:fx [[:dispatch [:graph/update-in [:node/title user-page] [(shared/ns-str "/open?")]
                        (fn [db uid]
                          (when (common-db/block-exists? db [:block/uid uid])
                            [(graph-ops/build-block-remove-op db uid)]))]]]})))


(reg-event-fx
  :right-sidebar/set-width
  (fn [{app-db :db} [_ width]]
    (let [user-page (presence.subs/user-page-value app-db)]
      {:fx [[:dispatch [:graph/update-in [:node/title user-page] [(shared/ns-str "/width")]
                        (fn [db uid]
                          ;; todo: good place to be using a number primitive type
                          [(graph-ops/build-block-save-op db uid (str width))])]]]})))


(reg-event-fx
  :right-sidebar/scroll-top
  (fn []
    {:right-sidebar/scroll-top nil}))


;; ITEM

(reg-event-fx
  :right-sidebar/open-item
  (fn [{app-db :db} [_ eid is-graph?]]
    (let [user-page   (presence.subs/user-page-value app-db)
          name        (second eid)
          type        (cond
                        is-graph? "graph"
                        (= (first eid) :node/title) "page"
                        :else "block")
          new-item-ir [#:block{:string name
                               :properties
                               {(shared/ns-str "/items/type")  {:block/string type}
                                (shared/ns-str "/items/open?") {:block/string ""}}}]]

      {:dispatch-n [;; add item
                    [:graph/update-in [:node/title user-page] [(shared/ns-str "/items")]
                     (fn [db uid]
                       (bfs/internal-representation->atomic-ops db new-item-ir {:block/uid uid :relation :first}))]
                    ;; if athens right sidebar is not open, open
                    [:graph/update-in [:node/title user-page] [(shared/ns-str "/open?")]
                     (fn [db uid]
                       (when-not (common-db/block-exists? db [:block/uid uid])
                         [(graph-ops/build-block-save-op db uid "")]))]
                    [:right-sidebar/scroll-top]]})))


(reg-event-fx
  :right-sidebar/close-item
  (fn [{app-db :db} [_ uid]]
    (let [items (shared/get-items-value app-db)
          num-items (count items)]
      {:fx [[:dispatch [:resolve-transact-forward (common-events/build-atomic-event
                                                    (graph-ops/build-block-remove-op @db/dsdb uid))]]
            ;; Nothing left to show.
            (when (= num-items 1)
              [:dispatch [:right-sidebar/close]])]})))


(reg-event-fx
  :right-sidebar/close-page
  ;; Items are blocks of their own, so find the ones that show this page.
  (fn [{app-db :db} [_ title]]
    {:fx (for [{:keys [type name source-uid]} (shared/get-items-value app-db)
               :when (and (not= type "block") (= name title))]
           [:dispatch [:right-sidebar/close-item source-uid]])}))


(reg-event-fx
  :right-sidebar/toggle-item
  (fn [_ [_ uid]]
    {:fx [[:dispatch [:graph/update-in [:block/uid uid] ["athens/right-sidebar/items/open?"]
                      (fn [db uid]
                        (if (common-db/block-exists? db [:block/uid uid])
                          [(graph-ops/build-block-remove-op db uid)]
                          [(graph-ops/build-block-save-op db uid "")]))]]]}))


(reg-event-fx
  :right-sidebar/navigate-item
  (fn [{app-db :db} [_ block-page-uid breadcrumb-eid]]
    (let [[_attr value] breadcrumb-eid
          type (shared/eid->type breadcrumb-eid)
          update-uid (->> (shared/get-items-value app-db)
                          (filter #(= (:name %) block-page-uid))
                          first
                          :source-uid)]
      {:fx [[:dispatch [:graph/update-in [:block/uid update-uid] [(shared/ns-str "/items/type")]
                        (fn [db uid]
                          ;; update type
                          [(graph-ops/build-block-save-op db uid type)
                           ;; update the entity reference
                           (graph-ops/build-block-save-op @athens.db/dsdb update-uid value)])]]]})))


(reg-event-fx
  :right-sidebar/reorder
  (fn [_ [_ source-uid target-uid old-index new-index]]
    (let [before-after (cond
                         (< old-index new-index) :after
                         (> old-index new-index) :before)
          evt          (common-events/build-atomic-event
                         (graph-ops/build-block-move-op @athens.db/dsdb source-uid {:relation  before-after
                                                                                    :block/uid target-uid}))]
      {:fx [[:dispatch [:resolve-transact-forward evt]]]})))

