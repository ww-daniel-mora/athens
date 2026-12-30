(ns ^:no-doc athens.features.right-sidebar.view
  "The right sidebar on screen. Only the page frame uses this. It gives the
  function that draws what an item shows."
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyIcon EmptyMessage]]
    ["/components/Icons/Icons" :refer [RightSidebarAddIcon]]
    ["/components/Layout/List" :refer [List]]
    ["/components/Layout/RightSidebar" :refer [RightSidebar]]
    [athens.features.graph.core         :as graph]
    [athens.features.right-sidebar.core :as sidebar]
    [athens.parse-renderer :as parse-renderer]
    [athens.router :as router]
    [athens.screen :as screen]
    [reagent.core :as r]))


(defn- list-item
  [draw {:keys [id shows expanded?]}]
  (let [[kind value] shows
        block?       (= :block kind)
        uid          (if block? value (graph/page-uid value))
        head         (when block? (graph/heading value))
        title        (if block? (:node/title head) value)
        string       (:block/string head)]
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
     :children   (r/as-element (draw kind uid title))}))


(defn right-sidebar
  "`draw` gets the kind of an item (`:page`, `:block` or `:graph`), its uid and,
  for a page, its title. It returns what the item shows, as hiccup."
  [draw]
  (let [items (sidebar/items)]
    [:> RightSidebar {:isOpen            (sidebar/open?)
                      :onClose           sidebar/toggle!
                      :onResize          sidebar/set-width!
                      :rightSidebarWidth (sidebar/width)}
     (if (empty? items)
       [:> Empty {:size "lg" :mt 4}
        [:> EmptyIcon {:Icon RightSidebarAddIcon}]
        [:> EmptyMessage "Put a page here to read it beside another: choose “Open in right sidebar” in its menu"
         ;; There is no shift key to hold without a keyboard.
         (when-not (screen/coarse-pointer?)
           [:<> ", or hold " [:kbd "shift"] " and click a link to it"])
         "."]]
       [:> List {:items              (mapv (partial list-item draw) items)
                 :onUpdateItemsOrder (fn [id other-id old-index new-index]
                                       (sidebar/move-item! id (if (< old-index new-index) :after :before) other-id))}])]))
