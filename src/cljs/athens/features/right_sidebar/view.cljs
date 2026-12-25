(ns ^:no-doc athens.features.right-sidebar.view
  "The right sidebar on screen. Only the page frame uses this. It is apart from
  `core` because it shows pages and blocks, and those use `core`."
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyIcon EmptyMessage]]
    ["/components/Icons/Icons" :refer [RightSidebarAddIcon]]
    ["/components/Layout/List" :refer [List]]
    ["/components/Layout/RightSidebar" :refer [RightSidebar]]
    [athens.features.right-sidebar.core :as sidebar]
    [athens.features.right-sidebar.impl.model :as model]
    [athens.parse-renderer :as parse-renderer]
    [athens.reactive :as reactive]
    [athens.router :as router]
    [athens.views.blocks.core :as blocks]
    [athens.views.pages.graph :as graph]
    [athens.views.pages.node-page :as node-page]
    [reagent.core :as r]))


(defn- list-item
  [{:keys [id shows expanded?]}]
  (let [[kind value] shows
        eid          (model/eid shows)
        {:keys [node/title block/string block/uid]} (reactive/get-reactive-right-sidebar-item eid)]
    {:isOpen     expanded?
     :key        id
     :id         id
     :type       (name kind)
     :onRemove   #(sidebar/remove-item! id)
     :onToggle   #(sidebar/toggle-item! id)
     :onNavigate (if (= :page kind)
                   #(router/navigate-page title %)
                   #(router/navigate-uid uid %))
     ;; NOTE: add support for BlockTypeProtocol
     :title      (parse-renderer/parse-to-text (or title string))
     :children   (r/as-element (case kind
                                 :graph [graph/page value]
                                 :page  [node-page/page eid {:size "sm"}]
                                 :block [blocks/page eid {:size "sm"}]))}))


(defn right-sidebar
  []
  (let [items (sidebar/items)]
    [:> RightSidebar {:isOpen            (sidebar/open?)
                      :onResize          sidebar/set-width!
                      :rightSidebarWidth (sidebar/width)}
     (if (empty? items)
       [:> Empty {:size "lg" :mt 4}
        [:> EmptyIcon {:Icon RightSidebarAddIcon}]
        [:> EmptyMessage "Hold " [:kbd "shift"] " when clicking a page link to view the page in the sidebar."]]
       [:> List {:items              (mapv list-item items)
                 :onUpdateItemsOrder (fn [id other-id old-index new-index]
                                       (sidebar/move-item! id (if (< old-index new-index) :after :before) other-id))}])]))
