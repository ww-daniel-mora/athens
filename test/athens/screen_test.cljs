(ns athens.screen-test
  (:require
    ["/theme/theme" :refer [theme]]
    [athens.screen :as screen]
    [clojure.test :refer [deftest is testing]]
    [reagent.core :as r]))


(deftest asking-about-the-screen
  (let [ask      (.-matchMedia js/window)
        changed! (atom nil)
        answers  (atom [])]
    (set! (.-matchMedia js/window)
          (fn [_]
            #js {:matches          false
                 :addEventListener (fn [_ f] (reset! changed! f))}))
    (try
      (let [view (r/track! #(swap! answers conj (screen/matches? "(a made up query)")))]
        (@changed! #js {:matches true})
        (r/flush)
        (testing "a view follows the answer"
          (is (= [false true] @answers)))
        (testing "an event handler gets the answer of now"
          (is (true? (screen/matches? "(a made up query)"))))
        (r/dispose! view))
      (finally
        (set! (.-matchMedia js/window) ask)))))


(deftest narrow
  (testing "is what Chakra calls below `md`"
    (let [ask   (.-matchMedia js/window)
          asked (atom nil)]
      (set! (.-matchMedia js/window)
            (fn [query]
              (reset! asked query)
              #js {:matches true :addEventListener (fn [])}))
      (try
        ;; Asks anew, not from what the app has asked already.
        (with-redefs [screen/matches? #(.-matches (js/matchMedia %))]
          (screen/narrow?))
        (is (= (str "@media screen and " @asked)
               (.down (.-breakpoints theme) "md")))
        (finally
          (set! (.-matchMedia js/window) ask))))))
