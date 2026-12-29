(ns ^:no-doc athens.features.pages.impl.block-page
  "The page of one block."
  (:require
    ["/components/Page/Page" :refer [Page PageHeader PageBody PageFooter TitleContainer]]
    ["/components/References/References" :refer [PageReferences ReferenceBlock ReferenceGroup]]
    ["@chakra-ui/react" :refer [BreadcrumbRoot BreadcrumbItem BreadcrumbLink]]
    [athens.common-db                   :as common-db]
    [athens.features.block-types.core   :as block-types]
    [athens.features.comments.core      :as comments]
    [athens.features.editor.core        :as editor]
    [athens.features.graph.core         :as graph]
    [athens.features.outline.core       :as outline]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.parse-renderer              :as parse-renderer]
    [athens.router                      :as router]
    [athens.views.loading               :as loading]
    [re-frame.core                      :as rf]
    [reagent.core                       :as r]))


;; Block page


(defn breadcrumb-handle-click
  "If block is in main, navigate to page. If in right sidebar, replace right sidebar item."
  [e uid breadcrumb-uid breadcrumb-node-title]
  (let [right-sidebar? (right-sidebar/inside? (.-target e))]
    (if right-sidebar?
      (right-sidebar/replace-item! [:block uid] (if breadcrumb-node-title
                                                  [:page breadcrumb-node-title]
                                                  [:block breadcrumb-uid]))
      (router/navigate-uid breadcrumb-uid e))))


(defn- linked-refs-list
  [uid]
  [:<>
   (doall
     (for [[group-title group] (graph/links-to uid)]
       [:> ReferenceGroup {:key (str "group-" group-title)
                           :title group-title
                           :onClickTitle (fn [_e]
                                           (let [parsed-title (parse-renderer/parse-title group-title)]
                                             (router/navigate-page parsed-title)))}
        (doall
          (for [block group]
            [:> ReferenceBlock {:key (str "ref-" (:block/uid block))}
             [outline/reference block]]))]))
   [loading/lines :links-to uid]])


(defn linked-refs-el
  "Starts closed. The links are loaded when it opens."
  [uid]
  (let [n (graph/link-count uid)]
    (when (pos? n)
      [:> PageReferences {:title "Linked References"
                          :count n}
       [linked-refs-list uid]])))


(defn parents-el
  [uid]
  (let [parents (graph/path uid)]
    [:> BreadcrumbRoot {:gridArea "breadcrumb" :opacity 0.75}
     (doall
       (for [{breadcrumb-uid :block/uid breadcrumb-node-title :node/title} parents]
         ^{:key breadcrumb-uid}
         [:> BreadcrumbItem {:key (str "breadcrumb-" breadcrumb-uid)}
          [:> BreadcrumbLink {:onClick #(breadcrumb-handle-click % uid breadcrumb-uid breadcrumb-node-title)}
           [:span {:style {:pointer-events "none"}}
            [parse-renderer/parse-and-render (graph/breadcrumb breadcrumb-uid)]]]]))]))


(defn block-page-el
  [block opts]
  (let [state                          (r/atom {:string/local    nil
                                                :string/previous nil})
        uid                            (:block/uid block)
        is-editing?                    (rf/subscribe [:editing/is-editing uid])
        properties-enabled?            (rf/subscribe [:feature-flags/enabled? :properties])]

    (fn [block]
      (let [{:block/keys [string
                          children
                          uid
                          properties]}            block
            block-type                 (graph/block-type uid)
            {renderer-k :key
             renderer   :renderer}     (block-types/renderer-for block-type)]

        (when (not= string (:string/previous @state))
          (swap! state assoc :string/previous string :string/local string))

        [:> Page (merge opts {:class "block-page"})

         ;; Header
         ;; The way up stays below the toolbar. A sidebar, which has none, takes the
         ;; padding of the page.
         [:> PageHeader {:pt "max(var(--page-padding, 2rem), calc(var(--app-header-height, -0.5rem) + 0.5rem))"}

          ;; Parent Context
          [parents-el uid]
          [:> TitleContainer {:isEditing @is-editing?
                              :onClick (fn [e]
                                         (.. e preventDefault)
                                         (if (.. e -shiftKey)
                                           (router/navigate-uid uid e)
                                           (editor/edit! uid)))}
           ^{:key (str renderer-k uid)}
           [block-types/zoomed-in-view renderer block {}]]]

         [:> PageBody {}
          ^{:key uid}
          [comments/panel uid properties]

          ;; Properties
          (when (and @properties-enabled?
                     (seq properties))
            (for [prop (common-db/sort-block-properties properties)
                  :let  [prop-uid (:block/uid prop)]]
              ^{:key prop-uid}
              [:f> outline/tree prop]))


          ;; Children
          (for [child children]
            (let [{:block/keys [uid]} child]
              ^{:key uid} [:f> outline/tree child]))
          [loading/lines :block uid]]

         ;; Refs
         [:> PageFooter
          [linked-refs-el uid]]]))))


(defn page
  [uid opts]
  (let [block (graph/block uid)]
    ;; A component per block, as for pages in node-page: this one's
    ;; subscriptions and draft belong to the block it was made for.
    ^{:key (:block/uid block)}
    [block-page-el block opts]))
