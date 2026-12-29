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
                               [settings-card/card {:title "Bare"} [:p "Three"]]
                               [settings-card/card {} [:p "Four"]]]])
           (js/setTimeout
             (fn []
               (let [[full bare alone] (array-seq (.. el -firstElementChild -children))]
                 (testing "draws the heading, the glance, the children and then the help"
                   (is (= "HeadGlanceOneTwoHelp" (.-textContent full)))
                   (is (= "Head" (.-textContent (.querySelector full "h4")))))
                 (testing "leaves out what is nil"
                   (is (= "BareThree" (.-textContent bare)))
                   (is (= 2 (.-length (.-children bare))))
                   (is (= 1 (.-length (.-children alone)))))
                 (testing "has a line below all but the last"
                   (is (= "1px" (line-below full)))
                   (is (= "1px" (line-below bare)))
                   (is (= "0px" (line-below alone)))))
               (rdom/unmount root)
               (.remove el)
               (done))
             60))))
