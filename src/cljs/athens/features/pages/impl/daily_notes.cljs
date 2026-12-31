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
    [re-frame.core                 :refer [dispatch subscribe]]
    [reagent.core                  :as r]))


;; The day whose title is scrolled away, and that reaches the top edge.

(defonce ^:private at-top (r/atom nil))


(defn- days-on-page
  []
  (array-seq (.querySelectorAll js/document ".main-content [data-day]")))


(defn- look-for-top!
  []
  (let [passed (last (take-while #(neg? (.-top (.getBoundingClientRect %))) (days-on-page)))]
    (reset! at-top (some-> passed .-dataset .-day))))


(defn day-at-top
  "The uid of the day at the top edge, or nil while its title is in sight."
  []
  @at-top)


(defn scroll-to-day!
  [uid]
  (some-> (first (filter #(= uid (.. % -dataset -day)) (days-on-page)))
          (.scrollIntoView #js {:block "start"})))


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
                #js [in-view? note-refs])
            _ (react/useEffect
                (fn []
                  ;; What scrolls is another element on a phone.
                  (.addEventListener js/document "scroll" look-for-top! true)
                  (look-for-top!)
                  (fn []
                    (.removeEventListener js/document "scroll" look-for-top! true)
                    (reset! at-top nil)))
                #js [])]
        [:> VStack {:align "stretch"
                    :alignSelf "stretch"
                    :gap 4
                    :pt {:base 2 :md "4rem"}
                    :px 4}
         (doall
           (for [{:keys [block/uid node/title]} notes]
             ^{:key uid}
             [node-page/page
              title
              {:variant "elevated"
               :alignSelf "stretch"
               :data-day uid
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
