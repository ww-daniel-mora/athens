(ns athens.features.queries.impl.view-test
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
    [athens.editing                       :as editing]
    [athens.features.graph.core           :as graph]
    [athens.features.queries.impl.handlers :as handlers]
    [athens.features.queries.impl.kanban  :as kanban]
    [athens.features.queries.impl.view    :as view]
    [athens.features.records.core         :as records]
    [athens.features.types.core]
    [athens.screen                        :as screen]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [reagent.core                         :as r]
    [reagent.dom.client                   :as rdom]
    [reagent.ratom                        :as ratom]))


(def ^:private flags (r/atom {}))
(def ^:private saved (atom nil))


;; The types of the operations that were sent.
(def ^:private sent (atom []))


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
               (reset! sent [])
               (rf/reg-event-fx :resolve-transact-forward
                                (fn [_ [_ {:event/keys [op]}]]
                                  (swap! sent conj (:op/type (:op/trigger op)))
                                  (resolver/resolve-transact! db/dsdb {:event/id (random-uuid) :event/type :op/atomic :event/op op})
                                  nil))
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


(defn- text-of
  [uid k]
  (-> (common-db/get-block-document @db/dsdb [:block/uid uid]) :block/properties (get k) :block/string))


(deftest what-a-query-writes-for-its-conditions
  (let [where (property! "empty0001" "athens/query/where" "")]
    (edit! (atomic-ops/make-block-new-op "cond00001" {:block/uid where :relation :last})))
  (testing "a picked property sets the first test of its kind and empties the value"
    (property! "cond00001" "athens/query/where/value" "old")
    (with-redefs [rf/dispatch rf/dispatch-sync]
      (handlers/set-condition-property! "cond00001" "Rating" "="))
    (is (= [:query/condition-property] @sent))
    (is (= ["Rating" "=" ""]
           (map #(text-of "cond00001" (str "athens/query/where/" %)) ["prop" "op" "value"]))))
  (testing "a removed condition is gone, and one that is gone stays gone"
    (reset! sent [])
    (with-redefs [rf/dispatch rf/dispatch-sync]
      (handlers/remove-condition! "cond00001")
      (handlers/remove-condition! "cond00001"))
    (is (= [:query/remove-condition] @sent))
    (is (not (common-db/block-exists? @db/dsdb [:block/uid "cond00001"])))))


(deftest pinning-a-query
  (testing "writes the pin and takes it away again"
    (with-redefs [rf/dispatch rf/dispatch-sync]
      (handlers/set-pinned! "empty0001" true))
    (is (= "true" (text-of "empty0001" "athens/query/pinned")))
    (with-redefs [rf/dispatch rf/dispatch-sync]
      (handlers/set-pinned! "empty0001" false))
    (is (nil? (text-of "empty0001" "athens/query/pinned")))
    (is (= [:query/pin :query/unpin] @sent)))
  (testing "sends nothing to unpin what is not pinned"
    (with-redefs [rf/dispatch rf/dispatch-sync]
      (handlers/set-pinned! "empty0001" false))
    (is (= [:query/pin :query/unpin] @sent))))


(deftest a-column-that-is-dragged-again-and-again
  (property! "book00001" "athens/query/column-order" "")
  (let [order (get-in (common-db/get-block-document @db/dsdb [:block/uid "book00001"])
                      [:block/properties "athens/query/column-order" :block/uid])
        sent  (atom [])]
    (with-redefs [rf/dispatch #(swap! sent conj %)]
      (handlers/update-query-column-order! "book00001" ["first-drag"])
      (handlers/update-query-column-order! "book00001" ["second-drag"])
      (handlers/update-query-column-order! "book00001" ["third-drag"])
      (testing "writes one order at a time"
        (is (= 1 (count @sent))))
      (testing "ends with the newest one"
        (rf/dispatch-sync (first (:on-success (last (first @sent)))))
        (is (= 2 (count @sent)))
        (let [[_ _ _ write ends] (last @sent)
              ops (pr-str (write @db/dsdb order))]
          (is (re-find #"third-drag" ops))
          (is (not (re-find #"second-drag" ops)))
          (rf/dispatch-sync (first (:on-success ends))))))))


(deftest a-query-that-waits-for-its-rows
  (let [server @db/dsdb
        query  {:block/uid "q" :block/properties {"athens/query/select" {:block/string "[[Zine]]"}
                                                  "athens/query/layout" {:block/string "list"}}}]
    (d/reset-conn! db/dsdb common-db/empty-db)
    (graph/forget!)
    (graph/on-missing! (constantly true))
    (d/transact! db/dsdb (records/tx @db/dsdb {:put (records/pages server)}))
    (graph/told! @db/dsdb {:put (records/pages server)} {:put (records/pages server)})
    (testing "says nothing about having no rows"
      (with-drawn [view/query-block query]
        (fn [el]
          (is (not (re-find #"Nothing matches" (.-textContent el)))))))
    (testing "shows loading lines"
      (with-drawn [view/query-block query]
        (fn [el]
          (is (some? (.querySelector el ".loading-lines"))))))
    (graph/on-missing! (constantly false))))


(deftest the-sentence-of-a-query-on-a-touch-screen
  (let [sentence (fn [coarse?]
                   (with-redefs [screen/coarse-pointer? (constantly coarse?)]
                     (let [el (view/options-el {:uid "q" :parsed-properties {} :group-options []})]
                       (:onKeyDown (nth el 2)))))]
    (testing "has no keys of its own"
      (is (nil? (sentence true))))
    (testing "has them with a mouse"
      (is (fn? (sentence false))))))


(deftest the-rows-that-a-query-block-draws
  (edit! (atomic-ops/make-block-new-op "best00001" {:page/title "Home" :relation :first}))
  (edit! (graph-ops/build-block-save-op @db/dsdb "best00001" "the best zine"))
  (property! "best00001" ":entity/type" "[[Zine]]")
  (property! "best00001" "Rating" "9")
  (property! "empty0001" "athens/query/select" "[[Zine]]")
  (property! "empty0001" "athens/query/layout" "list")
  (property! "empty0001" "athens/query/sort/by" "Rating")
  (testing "are in the order of the query"
    (doseq [[direction expected] [["asc" ["a zine about maps" "the best zine"]]
                                  ["desc" ["the best zine" "a zine about maps"]]]]
      (property! "empty0001" "athens/query/sort/direction" direction)
      (with-drawn [view/query-block (common-db/get-block-document @db/dsdb [:block/uid "empty0001"])]
        (fn [el]
          (is (= expected
                 (keep #(re-find #"the best zine|a zine about maps" (.-textContent %))
                       (array-seq (.querySelectorAll el ".query-list-row"))))
              direction))))))


(deftest backspace-past-the-first-field
  (testing "deletes the query"
    (let [deleted (atom nil)]
      (with-redefs [editing/delete-block-via-backspace! (fn [op uid] (reset! deleted [op uid]))
                    screen/coarse-pointer?              (constantly false)]
        (let [sentence (view/options-el {:uid "empty0001" :parsed-properties {} :group-options []})]
          ((:onKeyDown (nth sentence 2)) #js {:key            "Backspace"
                                              :target         #js {:value "" :tagName "INPUT"}
                                              :preventDefault (fn [])
                                              :stopPropagation (fn [])})))
      (is (= [:query/backspace-delete "empty0001"] @deleted)))))
