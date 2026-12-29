(ns athens.features.pages.impl.daily-notes-test
  (:require
    ["/theme/theme"                         :refer [theme]]
    ["@chakra-ui/react"                     :refer [ChakraProvider]]
    ["react-dom"                            :refer [flushSync]]
    [athens.features.pages.impl.daily-notes :as daily-notes]
    [athens.features.pages.impl.events      :as events]
    [cljs.test                              :refer-macros [async deftest is testing]]
    [re-frame.core                          :as rf]
    [reagent.dom.client                     :as rdom]))


(deftest the-end-of-the-feed
  (async done
         (let [restore (rf/make-restore-fn)
               asked   (atom [])
               el      (js/document.createElement "div")
               root    (rdom/create-root el)]
           (rf/reg-event-fx ::events/next-day (fn [_ [_ day]] (swap! asked conj (:uid day)) {}))
           ;; A day without a page draws nothing, so the end of the feed is on the screen.
           (rf/dispatch-sync [::events/reset-days ["01-06-2026" "01-05-2026"]])
           (js/document.body.appendChild el)
           (flushSync #(rdom/render root [:> ChakraProvider {:value theme} [:f> daily-notes/page]]))
           (js/setTimeout (fn []
                            (testing "asks for the day before the oldest one once it is seen"
                              (is (= ["01-04-2026"] (distinct @asked))))
                            (rdom/unmount root)
                            (.remove el)
                            (rf/dispatch-sync [::events/reset-days nil])
                            (restore)
                            (done))
                          1000))))
