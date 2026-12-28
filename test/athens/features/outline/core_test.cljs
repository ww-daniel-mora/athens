(ns athens.features.outline.core-test
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.graph.core           :as graph]
    [athens.features.outline.core         :as outline]
    [athens.lib.undo.core                 :as undo]
    [cljs.test                            :refer-macros [async deftest is testing]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.dom.client                   :as rdom]))


(def app-db {:selection {:items ["d0000004a" "a0000001b" "e0000005c" "b0000002d" "c0000003e"]} :other 1})


(defn- wait
  [ms]
  (js/Promise. (fn [ok] (js/setTimeout ok ms))))


(defn- graph-ops
  "The page `Page` with `one` (with `inner` and `second` under it), `two`, `three` and
  `shut`, which is closed. A block of the page `Source` refers to the page `Target`."
  []
  [(atomic-ops/make-page-new-op "Page")
   (atomic-ops/make-page-new-op "Source")
   (atomic-ops/make-page-new-op "Target")
   (atomic-ops/make-block-new-op "one000001" {:page/title "Page" :relation :last})
   (atomic-ops/make-block-new-op "two000002" {:page/title "Page" :relation :last})
   (atomic-ops/make-block-new-op "three0003" {:page/title "Page" :relation :last})
   (atomic-ops/make-block-new-op "shut00004" {:page/title "Page" :relation :last})
   (atomic-ops/make-block-new-op "inner0005" {:block/uid "one000001" :relation :last})
   (atomic-ops/make-block-new-op "second006" {:block/uid "one000001" :relation :last})
   (atomic-ops/make-block-new-op "hidden007" {:block/uid "shut00004" :relation :last})
   (atomic-ops/make-block-new-op "above0008" {:page/title "Source" :relation :last})
   (atomic-ops/make-block-new-op "refers009" {:block/uid "above0008" :relation :last})
   (atomic-ops/make-block-save-op "one000001" "first text")
   (atomic-ops/make-block-save-op "inner0005" "inner text")
   (atomic-ops/make-block-save-op "shut00004" "closed text")
   (atomic-ops/make-block-save-op "hidden007" "hidden text")
   (atomic-ops/make-block-save-op "above0008" "path text")
   (atomic-ops/make-block-save-op "refers009" "see [[Target]]")
   (atomic-ops/make-block-open-op "shut00004" false)])


(defn- with-graph!
  "Calls `f` with the graph of `graph-ops`, and then `done`. `f` returns a promise.
  Operations are applied here and not sent."
  [f done]
  (let [old-ds  @db/dsdb
        old-app @rf-db/app-db
        restore (rf/make-restore-fn)
        conn    (common-db/create-conn)]
    (doseq [op (graph-ops)]
      (atomic-resolver/resolve-transact! conn (common-events/build-atomic-event op)))
    (d/reset-conn! db/dsdb @conn)
    (reset! rf-db/app-db (undo/reset {:current-route {:template "/home"} :remote/position {:log-id "log" :seq 0}}))
    (graph/follow!)
    (rf/reg-event-fx :resolve-transact-forward
                     (fn [_ [_ event]]
                       (atomic-resolver/resolve-transact! db/dsdb event)
                       {:fx [[:dispatch [:success-resolve-forward-transact event]]]}))
    (-> (wait 50)
        (.then f)
        (.catch #(is (nil? %) (.-stack %)))
        (.finally (fn []
                    (restore) (graph/pause!) (graph/forget!)
                    (d/reset-conn! db/dsdb old-ds) (reset! rf-db/app-db old-app) (done))))))


(defn- shape
  "The strings or uids of what is under the page `Page`, as nested vectors."
  ([] (shape (:block/children (common-db/get-page-document @db/dsdb [:node/title "Page"]))))
  ([blocks]
   (mapv (fn [{:block/keys [uid children]}]
           (if (seq children) [uid (shape (sort-by :block/order children))] uid))
         (sort-by :block/order blocks))))


(def start [["one000001" ["inner0005" "second006"]] "two000002" "three0003" ["shut00004" ["hidden007"]]])


(defn- after
  "Sends what `f` sends, and returns a promise of the graph after it."
  [f]
  (f)
  (-> (wait 150) (.then #(shape))))


(defn- select!
  [uids]
  (rf/dispatch-sync [:selection/set-items uids]))


(deftest the-selection
  (testing "is the blocks in their order"
    (is (= ["d0000004a" "a0000001b" "e0000005c" "b0000002d" "c0000003e"] (outline/selected app-db))))
  (testing "is empty when no block is selected"
    (is (empty? (outline/selected {})))
    (is (empty? (outline/selected {:selection {:items []}})))))


(deftest growing-a-selection
  (async done
         (with-graph!
           (fn []
             (testing "keeps the order of the page, at every depth"
               (select! ["two000002"])
               (rf/dispatch-sync [:selected/down (outline/selected @rf-db/app-db)])
               (is (= ["two000002" "three0003"] (outline/selected @rf-db/app-db)))
               (select! ["second006" "two000002"])
               (rf/dispatch-sync [:selected/up (outline/selected @rf-db/app-db)])
               (is (= ["inner0005" "second006" "two000002"] (outline/selected @rf-db/app-db)))))
           done)))


(deftest deleting-and-clearing-the-selection
  (async done
         (with-graph!
           (fn []
             (select! ["three0003" "one000001"])
             (-> (after outline/delete-selected!)
                 (.then (fn [now]
                          (testing "deleting takes the blocks with everything under them"
                            (is (= ["two000002" ["shut00004" ["hidden007"]]] now)))
                          (testing "and selects nothing"
                            (is (empty? (outline/selected @rf-db/app-db))))
                          (select! ["two000002"])
                          (after outline/clear-selection!)))
                 (.then (fn [now]
                          (testing "clearing selects nothing and deletes nothing"
                            (is (empty? (outline/selected @rf-db/app-db)))
                            (is (= ["two000002" ["shut00004" ["hidden007"]]] now)))))))
           done)))


(deftest moving-blocks-in-and-out
  (async done
         (with-graph!
           (fn []
             (-> (after #(outline/indent! ["two000002" "three0003"]))
                 (.then (fn [now]
                          (testing "one level in, under the block before the first"
                            (is (= [["one000001" ["inner0005" "second006" "two000002" "three0003"]] ["shut00004" ["hidden007"]]] now)))
                          (after #(outline/unindent! ["two000002" "three0003"]))))
                 (.then (fn [now]
                          (testing "one level out, after their parent"
                            (is (= start now)))
                          (testing "nothing in without a block before the first"
                            (after #(outline/indent! ["one000001" "two000002"])))))
                 (.then (fn [now]
                          (is (= start now))
                          (after #(outline/indent! ["second006" "two000002"]))))
                 (.then (fn [now]
                          (testing "nothing with different parents"
                            (is (= start now)))
                          (after #(outline/unindent! ["second006" "two000002"]))))
                 (.then (fn [now]
                          (is (= start now))
                          (after #(outline/unindent! ["two000002"]))))
                 (.then (fn [now]
                          (testing "nothing out of a page"
                            (is (= start now)))))))
           done)))


(deftest opening-and-closing
  (async done
         (with-graph!
           (fn []
             (let [open? #(:block/open (common-db/get-block @db/dsdb [:block/uid "one000001"]))]
               (rf/dispatch [:block/open {:block-uid "one000001" :open? false}])
               (-> (wait 100)
                   (.then (fn []
                            (is (false? (open?)) "closes")
                            (rf/dispatch [:block/open {:block-uid "one000001" :open? true}])
                            (wait 100)))
                   (.then #(is (true? (open?)) "opens")))))
           done)))


(defn- drawn
  "Draws `hiccup` as the app draws blocks, calls `f` with the element when it is on
  screen, and takes it away."
  [hiccup f]
  (let [el   (js/document.createElement "div")
        root (do (js/document.body.appendChild el) (rdom/create-root el))]
    (rdom/render root [:> ChakraProvider {:value theme}
                       [:> ContextMenuProvider {} hiccup]])
    (-> (wait 600)
        (.then #(f el))
        (.finally (fn [] (rdom/unmount root) (.remove el))))))


(deftest drawing-blocks
  (async done
         (with-graph!
           (fn []
             (-> (drawn [:<>
                         [:f> outline/tree (graph/block "one000001")]
                         [:f> outline/tree (graph/block "shut00004")]]
                        (fn [el]
                          (let [text (.-textContent el)]
                            (testing "a tree has the block and what is under it"
                              (is (re-find #"first text" text))
                              (is (re-find #"inner text" text)))
                            (testing "a closed block has nothing under it drawn"
                              (is (re-find #"closed text" text))
                              (is (not (re-find #"hidden text" text)))))))
                 (.then (fn []
                          (let [block (first (second (first (graph/links-to (graph/page-uid "Target")))))]
                            (drawn [outline/reference outline/tree block]
                                   (fn [el]
                                     (testing "a reference has the block and the path to it"
                                       (is (re-find #"see" (.-textContent el)))
                                       (is (re-find #"path text" (.-textContent el)))))))))))
           done)))


(deftest adding-entries-to-the-menu
  (is (nil? (outline/add-menu-items! {:id ::nothing :items (fn [_] nil)}))))
