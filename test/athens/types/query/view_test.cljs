(ns athens.types.query.view-test
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    ["react-dom" :refer [flushSync]]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.features.block-types.core     :as block-types]
    [athens.features.graph.core           :as graph]
    [athens.features.types.core]
    [athens.types.query.kanban            :as kanban]
    [athens.types.query.view              :as view]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [reagent.core                         :as r]
    [reagent.dom.client                   :as rdom]
    [reagent.ratom                        :as ratom]))


(def ^:private flags (r/atom {}))
(def ^:private saved (atom nil))


(defn- edit!
  [op]
  (resolver/resolve-transact! db/dsdb (-> (common-events/build-atomic-event op)
                                          (common-events/add-presence "Ada")
                                          (assoc :event/create-time 4000))))


(defn- property!
  [uid k value]
  (let [[property ops] (graph-ops/build-path @db/dsdb [:block/uid uid] [k])]
    (run! edit! ops)
    (edit! (graph-ops/build-block-save-op @db/dsdb property value))
    property))


;; Zine is a type with the property Rating, a number.
(defn- fill!
  []
  (edit! (atomic-ops/make-page-new-op "Zine" "zine00001"))
  (edit! (atomic-ops/make-page-new-op "Rating" "rate00001"))
  (edit! (atomic-ops/make-page-new-op "Home" "home00001"))
  (let [props (property! "zine00001" ":type/properties" "")]
    (edit! (atomic-ops/make-block-new-op "p1rating1" {:block/uid props :relation :last}))
    (edit! (graph-ops/build-block-save-op @db/dsdb "p1rating1" "[[Rating]]")))
  (property! "rate00001" ":property/kind" "number")
  (edit! (atomic-ops/make-block-new-op "book00001" {:page/title "Home" :relation :last}))
  (edit! (graph-ops/build-block-save-op @db/dsdb "book00001" "a zine about maps"))
  (property! "book00001" ":entity/type" "[[Zine]]")
  (property! "book00001" "Rating" "7")
  (edit! (atomic-ops/make-block-new-op "empty0001" {:page/title "Home" :relation :last})))


(use-fixtures :each
  (let [restore (atom nil)]
    {:before (fn []
               (reset! saved @db/dsdb)
               (d/reset-conn! db/dsdb @(common-db/create-conn))
               (graph/follow!)
               (fill!)
               (reset! flags {:queries true})
               (reset! restore (rf/make-restore-fn))
               (rf/reg-sub-raw :feature-flags (fn [_ _] (ratom/make-reaction (fn [] @flags))))
               (rf/clear-subscription-cache!))
     :after  (fn []
               (@restore)
               (rf/clear-subscription-cache!)
               (graph/pause!)
               (graph/forget!)
               (d/reset-conn! db/dsdb @saved))}))


(defn- with-drawn
  [hiccup f]
  (let [el   (js/document.createElement "div")
        _    (js/document.body.appendChild el)
        root (rdom/create-root el)]
    (try
      (flushSync #(rdom/render root [:> ChakraProvider {:value theme} [:> ContextMenuProvider hiccup]]))
      (f el)
      (finally
        (rdom/unmount root)
        (.remove el)))))


(deftest a-query-with-its-switch-off
  (testing "is drawn as a query while the switch is on"
    (is (= "[[athens/query]]" (:key (block-types/renderer-for "[[athens/query]]")))))
  (testing "is drawn as the plain block when it is off"
    (reset! flags {:queries false})
    (r/flush)
    (is (nil? (:key (block-types/renderer-for "[[athens/query]]"))))))


(deftest the-operators-that-a-condition-offers
  (let [hiccup  (view/conditions-el {:uid "q" :prop-options [] :conditions [{:uid "c1" :prop "Rating" :op "="}]})
        offered (keep :options (filter map? (tree-seq coll? seq hiccup)))]
    (is (= ["=" "<" ">" "is empty"] (last offered)))))


(deftest a-value-with-an-empty-text-in-a-list
  (with-drawn [view/list-el {:query-data [{":block/uid"    "book00001"
                                           ":block/string" "a row"
                                           "Note"          "((empty0001))"}]}]
    (fn [el]
      (let [chip (.querySelector el ".chakra-badge")]
        (is (some? chip))
        (when chip
          (is (= "" (.-textContent chip)))
          (is (= "dashed" (.-borderTopStyle (js/getComputedStyle chip)))
              "the chip of a value that is not there yet"))))))


(deftest the-card-of-a-typed-block
  (with-drawn [kanban/render-card "book00001" nil false]
    (fn [el]
      (is (= ["7"] (map #(.-textContent %) (array-seq (.querySelectorAll el ".chakra-badge"))))
          "as its type draws it: a chip for each property")
      (is (not (re-find #"Rating: " (.-textContent el)))))))
