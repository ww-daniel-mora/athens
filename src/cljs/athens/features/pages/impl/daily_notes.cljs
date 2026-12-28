(ns ^:no-doc athens.features.pages.impl.daily-notes
  (:require
    ["/components/Page/Page"       :refer [Page PageHeader PageOverline TitleContainer]]
    ["@chakra-ui/react"            :refer [Box VStack]]
    ["react"                       :as react]
    ["react-intersection-observer" :refer [useInView]]
    [athens.features.graph.core    :as graph]
    [athens.features.pages.impl.events     :as events]
    [athens.features.pages.impl.node-page  :as node-page]
    [athens.lib.dates.core         :as dates]
    [re-frame.core                 :refer [dispatch subscribe]]))


;; Components


(defn page
  []
  (let [note-refs (subscribe [::events/days])
        get-another-note #(dispatch [::events/next-day (dates/get-day (dates/uid-to-date %) 1)])]
    (fn []
      (when (empty? @note-refs)
        (dispatch [::events/next-day (dates/get-day)]))
      (let [;; A day is asked for before its page is made.
            notes (keep graph/heading @note-refs)
            [ref in-view?] (useInView {:delay 250})
            _ (react/useLayoutEffect
                (fn []
                  (when (and (last @note-refs) in-view?) (get-another-note (last @note-refs)))
                  js/undefined)
                #js [in-view? note-refs])]
        [:> VStack {:align "stretch"
                    :alignSelf "stretch"
                    :gap 4
                    :pt "4rem"
                    :px 4}
         (doall
           (for [{:keys [block/uid node/title]} notes]
             ^{:key uid}
             [node-page/page
              title
              {:variant "elevated"
               :alignSelf "stretch"
               :minHeight "calc(var(--app-height) - 6rem)"}]))

         [:> Page {:minHeight "calc(var(--app-height) - 6rem)"
                   :alignSelf "stretch"
                   :variant "elevated"}
          ;; An empty Box with no children/intrinsic size collapses to a
          ;; zero-height, zero-area element - useInView's IntersectionObserver
          ;; has no bounding-box area to ever report as "intersecting", so
          ;; scrolling this into view never fires the load-more effect below.
          [:> Box {:ref ref :height "1px"}]
          [:> PageHeader
           [:> PageOverline "Daily Notes"]
           [:> TitleContainer "Loading..."]]]]))))
