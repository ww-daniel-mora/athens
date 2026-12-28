(ns athens.util-test
  (:require
    [athens.util :as util]
    [cljs.test   :refer-macros [deftest is testing]]))


(deftest a-message-with-a-text
  (testing "shows it under a title, stays, and copies it"
    (let [shown  (atom nil)
          copied (atom nil)
          copy   util/copy-to-clipboard!]
      (with-redefs [util/toast #(reset! shown %)]
        (util/offer-text! "Title" "The text"))
      (is (= ["Title" "The text" js/Infinity "Copy text"]
             [(.-title @shown) (.-description @shown) (.-duration @shown) (.. @shown -action -label)]))
      (set! util/copy-to-clipboard! #(reset! copied %))
      (.onClick (.-action @shown))
      (set! util/copy-to-clipboard! copy)
      (is (= "The text" @copied)))))
