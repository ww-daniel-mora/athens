(ns athens.features.outline.impl.tree-test
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    [athens.features.outline.impl.dragging-events :as drag.events]
    [athens.features.outline.impl.events          :as events]
    [athens.features.outline.impl.tree            :as tree]
    [cljs.test                                    :refer-macros [async deftest is testing]]
    [re-frame.core                                :as rf]
    [re-frame.db                                  :as rf-db]
    [reagent.dom.client                           :as rdom]))


(defn- sent
  [f]
  (let [events (atom [])]
    (with-redefs [rf/dispatch #(swap! events conj %)]
      (f))
    @events))


(deftest where-a-dragged-block-would-go
  (let [row (js/document.createElement "div")]
    (set! (.-className row) "block-container")
    (set! (.. row -style -cssText) "position:absolute;left:0;top:0;width:400px;height:40px")
    (js/document.body.appendChild row)
    (try
      (let [target (fn [x y]
                     (let [rect (.getBoundingClientRect row)]
                       (-> (sent #(tree/block-drag-over
                                    #js {:preventDefault  (fn [])
                                         :stopPropagation (fn [])
                                         :target          row
                                         :pageX           (+ (.-left rect) x)
                                         :pageY           (+ (.-top rect) y)}
                                    {:block/uid "over00001" :block/open true :block/children []}))
                           first)))]
        (testing "is before it in the upper half, after it in the lower half, and under it further right"
          (is (= [::drag.events/set-drag-target! "over00001" :before] (target 30 5)))
          (is (= [::drag.events/set-drag-target! "over00001" :after] (target 30 35)))
          (is (= [::drag.events/set-drag-target! "over00001" :first] (target 200 35)))))
      (finally (.remove row)))))


(deftest dropping-several-blocks
  (testing "selects nothing and moves them before, after or under the target"
    (is (= [[:selection/clear] [::events/drop-multi-sibling {:source-uids ["b" "a"] :target-uid "t" :drag-target :before}]]
           (sent #(tree/drop-bullet-multi ["b" "a"] "t" :before))))
    (is (= [[:selection/clear] [::events/drop-multi-child {:source-uids ["b" "a"] :target-uid "t"}]]
           (sent #(tree/drop-bullet-multi ["b" "a"] "t" :first))))))


(deftest a-block-that-goes-away
  (async done
         (let [old  @rf-db/app-db
               el   (js/document.createElement "div")
               root (do (js/document.body.appendChild el) (rdom/create-root el))
               kept #(vector (contains? (:linked-ref @rf-db/app-db) "gone00001")
                             (contains? (:inline-refs @rf-db/app-db) "gone00001"))]
           (rdom/render root [:> ChakraProvider {:value theme}
                              [:> ContextMenuProvider {}
                               [:f> tree/block-el {:block/uid "gone00001" :block/string "" :block/open true}]]])
           (js/setTimeout
             (fn []
               (is (= [true true] (kept)))
               (rdom/unmount root)
               (js/setTimeout
                 (fn []
                   (is (= [false false] (kept)) "leaves nothing of its own in the app state")
                   (.remove el)
                   (reset! rf-db/app-db old)
                   (done))
                 200))
             400))))
