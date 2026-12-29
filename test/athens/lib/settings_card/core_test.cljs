(ns athens.lib.settings-card.core-test
  "What a card of Settings promises."
  (:require
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    [athens.lib.settings-card.core :as settings-card]
    [cljs.test                     :refer-macros [async deftest is testing]]
    [reagent.dom.client            :as rdom]))


(defn- line-below
  [el]
  (.-borderBottomWidth (js/getComputedStyle el)))


(deftest a-card
  (async done
         (let [el   (js/document.createElement "div")
               _    (js/document.body.appendChild el)
               root (rdom/create-root el)]
           (rdom/render root [:> ChakraProvider {:value theme}
                              [:div
                               [settings-card/card {:title "Head" :glance "Glance" :help "Help"} [:p "One"] [:p "Two"]]
                               [settings-card/card {:title "Bare"} [:p "Three"]]]])
           (js/setTimeout
             (fn []
               (let [[full bare] (array-seq (.querySelectorAll el "section"))]
                 (testing "draws the heading, the glance, the children and then the help"
                   (is (= "HeadGlanceOneTwoHelp" (.-textContent full)))
                   (is (= "Head" (.-textContent (.querySelector full "h2")))))
                 (testing "leaves out a glance and a help that are nil"
                   (is (= "BareThree" (.-textContent bare)))
                   (is (= 1 (.-length (.. bare -firstElementChild -children))))
                   (is (= 1 (.-length (.. bare -lastElementChild -children)))))
                 (testing "has a line below all but the last"
                   (is (= "1px" (line-below full)))
                   (is (= "0px" (line-below bare)))))
               (rdom/unmount root)
               (.remove el)
               (done))
             60))))
