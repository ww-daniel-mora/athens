(ns athens.overlay-history-test
  "What components/utils/overlayHistory promises about the browser's history."
  (:require
    ["/components/utils/overlayHistory" :refer [coverPage]]
    [cljs.test :refer-macros [async deftest is testing]]))


(deftest closing-twice-before-the-first-pop-arrives
  (testing "stays on the page"
    (async done
           (let [here (.-href js/location)]
             ;; A page to land on by mistake.
             (.pushState js/history nil "" "#before")
             (.pushState js/history nil "" here)
             ((coverPage (fn [])))
             ((coverPage (fn [])))
             (js/setTimeout (fn []
                              (is (= here (.-href js/location)))
                              (done))
                            500)))))
