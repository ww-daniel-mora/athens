(ns athens.screen-test
  (:require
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
