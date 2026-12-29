(ns athens.block-menu-features-test
  "The menu of a block with the entries that the features of the app add to it."
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    [athens.common-db               :as common-db]
    [athens.db                      :as db]
    [athens.features.graph.core     :as graph]
    [athens.features.outline.core   :as outline]
    [athens.features.queries.core]
    [athens.features.rewriting.core]
    [athens.features.session.core   :as session]
    [athens.features.types.core]
    [cljs.test                      :refer-macros [async deftest is testing]]
    [datascript.core                :as d]
    [re-frame.core                  :as rf]
    [re-frame.db                    :as rf-db]
    [reagent.dom.client             :as rdom]))


(defn- wait
  [ms]
  (js/Promise. (fn [ok] (js/setTimeout ok ms))))


(defn- offered
  "Opens the menu of the block `uid` with `selected` blocks selected, and returns a
  promise of the labels of its entries, in order."
  [uid selected]
  (let [el   (js/document.createElement "div")
        root (do (js/document.body.appendChild el) (rdom/create-root el))
        all  #(array-seq (js/document.querySelectorAll ".app-context-menu [role=menuitem]"))]
    (rf/dispatch-sync [:selection/set-items selected])
    (rdom/render root [:> ChakraProvider {:value theme}
                       [:> ContextMenuProvider {}
                        [:f> outline/tree (graph/block uid)]]])
    (-> (wait 400)
        (.then #(do (some-> (.querySelector el "[aria-label=\"Block anchor\"]") .click) (wait 400)))
        (.then #(mapv (fn [item] (.-textContent item)) (all)))
        (.finally (fn [] (rdom/unmount root) (.remove el))))))


(deftest the-menu-of-a-block-with-the-features
  (async done
         (let [saved @db/dsdb
               app   @rf-db/app-db
               then  (fn [promise message uid selected expected]
                       (-> promise
                           (.then #(offered uid selected))
                           (.then (fn [labels]
                                    (testing message
                                      (is (= expected labels)))))))]
           (d/reset-conn! db/dsdb @(common-db/create-conn))
           (reset! rf-db/app-db (session/signed-in {} {:text-cleanup-enabled true
                                                       :instance-features    {:comments true}}))
           (graph/follow!)
           (d/transact! db/dsdb [{:block/uid "ask000001" :block/string "" :block/order "a0"
                                  :block/properties-enum []}
                                 {:block/uid "plain0001" :block/string "" :block/order "a1"}
                                 {:block/uid "book00001" :block/string "Dune" :block/order "a2"
                                  :block/properties-enum []}])
           (d/transact! db/dsdb [{:block/uid "type00001" :block/string "[[athens/query]]"
                                  :block/property-of [:block/uid "ask000001"]
                                  :block/key {:db/id -1 :node/title ":entity/type" :block/uid "key000001"}}
                                 {:block/uid "value0001" :block/string "Herbert"
                                  :block/property-of [:block/uid "book00001"]
                                  :block/key {:db/id -2 :node/title "Writer" :block/uid "key000002"}}])
           (-> (js/Promise.resolve nil)
               (then "a plain block" "plain0001" []
                     ["Open block" "Open in right sidebar" "Copy block ref" "Copy unformatted text"
                      "Clean up" "Summarize" "Add comment"])
               (then "a query, which has no text to rewrite" "ask000001" []
                     ["Open block" "Open in right sidebar" "Pin to sidebar" "Delete query"
                      "Copy block ref" "Copy unformatted text" "Add comment"])
               (then "a block with a property that a type can be made from" "book00001" []
                     ["Open block" "Open in right sidebar" "Make a type from these properties"
                      "Copy block ref" "Copy unformatted text" "Clean up" "Summarize" "Add comment"])
               (then "several selected blocks" "plain0001" ["plain0001" "book00001"]
                     ["Open in right sidebar" "Copy selected block refs" "Copy unformatted text" "Add comment"])
               (.catch #(is (nil? %) (.-stack %)))
               (.finally (fn []
                           (graph/pause!)
                           (graph/forget!)
                           (d/reset-conn! db/dsdb saved)
                           (reset! rf-db/app-db app)
                           (done)))))))
