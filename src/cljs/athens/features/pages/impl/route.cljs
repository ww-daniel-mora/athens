(ns ^:no-doc athens.features.pages.impl.route
  (:require
    ["/components/Page/Page"      :refer [PageNotFound]]
    [athens.common.utils           :as common.utils]
    [athens.features.graph.core    :as graph]
    [athens.features.pages.impl.block-page :as block-page]
    [athens.features.pages.impl.node-page  :as node-page]
    [athens.router                 :as router]
    [athens.views.loading          :as loading]
    [re-frame.core                 :as rf]))


(defn page-by-title
  []
  (let [title (rf/subscribe [:current-route/page-title])]
    (if (graph/page-uid @title)
      [node-page/page @title {:pt {:base 0 :md "1.75rem"}}]
      [:> PageNotFound {:title         @title
                        :onCreate      #(rf/dispatch [:page/new {:title     @title
                                                                 :block-uid (common.utils/gen-block-uid)}])
                        :onSeeAllPages #(router/navigate :pages)}])))


(defn page
  "Can be a block or a node page."
  []
  (let [uid (rf/subscribe [:current-route/uid])
        {:keys [node/title block/string]} (graph/heading @uid)]
    (cond
      title [node-page/page title {:pt {:base 0 :md "1.75rem"}}]
      string [block-page/page @uid]
      (graph/loading? :heading @uid) [loading/lines :heading @uid]
      :else [:> PageNotFound {:onSeeAllPages #(router/navigate :pages)}])))
