(ns athens.views.left-sidebar.pinned-queries-test
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    ["react-dom" :refer [flushSync]]
    [athens.common-db                          :as common-db]
    [athens.common-events                      :as common-events]
    [athens.common-events.graph.atomic         :as atomic-ops]
    [athens.common-events.graph.ops            :as graph-ops]
    [athens.common-events.resolver.atomic      :as resolver]
    [athens.db                                 :as db]
    [athens.features.graph.core                :as graph]
    [athens.features.records.core              :as records]
    [athens.views.left-sidebar.pinned-queries  :as pinned-queries]
    [cljs.test                                 :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                           :as d]
    [reagent.dom.client                        :as rdom]))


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
    (edit! (graph-ops/build-block-save-op @db/dsdb property value))))


(defn- block!
  [uid text]
  (edit! (atomic-ops/make-block-new-op uid {:page/title "Home" :relation :last}))
  (edit! (graph-ops/build-block-save-op @db/dsdb uid text)))


(use-fixtures :each
  {:before (fn []
             (reset! saved @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!)
             (edit! (atomic-ops/make-page-new-op "Home" "home00001"))
             (block! "zine00001" "a zine about maps")
             (property! "zine00001" ":entity/type" "[[Zine]]")
             (block! "ask000001" "Good zines")
             (property! "ask000001" ":entity/type" "[[athens/query]]")
             (property! "ask000001" "athens/query/select" "[[Zine]]")
             (property! "ask000001" "athens/query/pinned" "true"))
   :after  (fn []
             (graph/pause!)
             (graph/forget!)
             (d/reset-conn! db/dsdb @saved))})


(deftest the-section-of-a-pinned-query
  (let [el   (js/document.createElement "div")
        _    (js/document.body.appendChild el)
        root (rdom/create-root el)]
    (try
      (flushSync #(rdom/render root [:> ChakraProvider {:value theme}
                                     [:> ContextMenuProvider [pinned-queries/pinned-queries]]]))
      (testing "has its title, the count and the rows of the query"
        (is (= "Good zines" (some-> (.querySelector el ".pinned-query a") .-textContent)))
        (is (= "1" (some-> (.querySelector el ".pinned-query-count") .-textContent)))
        (is (= ["a zine about maps"]
               (map #(.-textContent %) (array-seq (.querySelectorAll el ".pinned-query-row"))))))
      (finally
        (rdom/unmount root)
        (.remove el)))))


(deftest the-section-of-a-pinned-query-that-waits-for-its-rows
  (let [server @db/dsdb
        query  (common-db/get-block-document server [:block/uid "ask000001"])
        own    (cons "ask000001" (map :block/uid (vals (:block/properties query))))
        change {:put (concat (records/pages server) (map #(records/of server %) own))}
        el     (js/document.createElement "div")
        _      (js/document.body.appendChild el)
        root   (rdom/create-root el)]
    (try
      (d/reset-conn! db/dsdb common-db/empty-db)
      (graph/forget!)
      (graph/on-missing! (constantly true))
      (d/transact! db/dsdb (records/tx @db/dsdb change))
      (graph/told! @db/dsdb change change)
      (flushSync #(rdom/render root [:> ChakraProvider {:value theme}
                                     [:> ContextMenuProvider [pinned-queries/pinned-queries]]]))
      (testing "shows loading lines"
        (is (some? (.querySelector el ".pinned-query .loading-lines"))))
      (testing "does not say that nothing matches"
        (is (some? (.querySelector el ".pinned-query")))
        (is (not (re-find #"Nothing matches" (.-textContent el)))))
      (finally
        (graph/on-missing! (constantly false))
        (rdom/unmount root)
        (.remove el)))))
