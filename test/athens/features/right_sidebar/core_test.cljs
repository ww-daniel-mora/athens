(ns athens.features.right-sidebar.core-test
  "What the right sidebar promises. Uses only its public functions."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.right-sidebar.core   :as sidebar]
    [athens.lib.undo.core                 :as undo]
    [athens.reactive                      :as reactive]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [event-sync.core                      :as event-sync]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


(def ^:private saved-graph (atom nil))


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(use-fixtures :each
  {:before (fn []
             (reset! saved-graph @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (reactive/watch!)
             (doseq [op [(atomic-ops/make-page-new-op "Red")
                         (atomic-ops/make-page-new-op "Blue")
                         (atomic-ops/make-block-new-op "green" {:page/title "Red" :relation :first})]]
               (edit-graph! op)))
   :after  (fn []
             (reactive/unwatch!)
             (d/reset-conn! db/dsdb @saved-graph))})


(defn- changes-nothing?
  "Whether the graph is the same after `command!`."
  [command!]
  (let [before @db/dsdb]
    (command!)
    (= before @db/dsdb)))


(defn- with-sidebar
  "Runs `check` for a signed-in user whose sidebar has never been used."
  [check]
  (run-test-sync
    ;; The one thing outside the browser: sending the edit to the server.
    (rf/reg-fx :remote/send-event-fx! (fn [_]))
    (reset! rf-db/app-db
            (undo/reset {:presence                {:session-id "s" :users {"s" {:session-id "s" :username "Ada"}}}
                         :remote/event-sync       (event-sync/create-state :athens [:memory :server])
                         :remote/rollback-tx-data {}}))
    (check)))


(defn- shown
  []
  (map :shows (sidebar/items)))


(defn- id-of
  [shows]
  (:id (first (filter #(= shows (:shows %)) (sidebar/items)))))


(deftest a-new-sidebar
  (with-sidebar
    #(testing "is closed and empty"
       (is (false? (sidebar/open?)))
       (is (empty? (sidebar/items))))))


(deftest opening-an-item
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "opens the sidebar"
        (is (true? (sidebar/open?))))
      (testing "shows the item expanded"
        (is (= [{:shows [:page "Red"] :expanded? true}]
               (map #(dissoc % :id) (sidebar/items)))))
      (testing "puts the newest on top"
        (sidebar/open-item! [:block "green"])
        (sidebar/open-item! [:graph "Blue"])
        (is (= [[:graph "Blue"] [:block "green"] [:page "Red"]] (shown))))
      (testing "can be one of the effects of an event"
        (rf/dispatch (sidebar/open-item [:page "Blue"]))
        (is (= [:page "Blue"] (first (shown))))))))


(deftest asking-what-it-shows
  (with-sidebar
    (fn []
      (sidebar/open-item! [:graph "Red"])
      (testing "tells a page from the graph of that page"
        (is (true? (sidebar/shows? [:graph "Red"])))
        (is (false? (sidebar/shows? [:page "Red"])))))))


(deftest removing-an-item
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/open-item! [:page "Blue"])
      (testing "leaves the others, and the sidebar open"
        (sidebar/remove-item! (id-of [:page "Red"]))
        (is (= [[:page "Blue"]] (shown)))
        (is (true? (sidebar/open?))))
      (testing "closes the sidebar when it was the last"
        (sidebar/remove-item! (id-of [:page "Blue"]))
        (is (false? (sidebar/open?)))))))


(deftest removing-a-page
  (with-sidebar
    (fn []
      (doseq [item [[:page "Red"] [:graph "Red"] [:page "Blue"]]]
        (sidebar/open-item! item))
      (testing "takes out the page and its graph, and nothing else"
        (sidebar/remove-page! "Red")
        (is (= [[:page "Blue"]] (shown))))
      (testing "never opens a closed sidebar"
        (sidebar/toggle!)
        (sidebar/remove-page! "Blue")
        (is (false? (sidebar/open?)))))))


(deftest an-item-whose-page-is-gone
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Blue"])
      (sidebar/open-item! [:page "Red"])
      (testing "is not listed"
        (edit-graph! (atomic-ops/make-page-remove-op "Blue"))
        (is (= [[:page "Red"]] (shown)))))))


(defn- following
  "Every answer a view gets from `ask`, before and after `change!`."
  [ask change!]
  (let [answers (atom [])
        view    (r/track! #(swap! answers conj (ask)))]
    (change!)
    (r/flush)
    (r/dispose! view)
    @answers))


(defn- view-answers
  []
  {:shown  (shown)
   :block? (sidebar/shows? [:block "green"])
   :page?  (sidebar/shows? [:page "Blue"])})


(deftest a-view-of-the-sidebar
  (with-sidebar
    (fn []
      (sidebar/open-item! [:block "green"])
      (sidebar/open-item! [:page "Blue"])
      (testing "drops an item when its block is deleted"
        (is (= [{:shown [[:page "Blue"] [:block "green"]] :block? true :page? true}
                {:shown [[:page "Blue"]] :block? false :page? true}]
               (following view-answers #(edit-graph! (atomic-ops/make-block-remove-op "green"))))))
      (testing "drops an item when its page is deleted"
        (is (= [{:shown [[:page "Blue"]] :block? false :page? true}
                {:shown [] :block? false :page? false}]
               (following view-answers #(edit-graph! (atomic-ops/make-page-remove-op "Blue"))))))
      (testing "lists an item again when its page is back"
        (is (= [{:shown [] :block? false :page? false}
                {:shown [[:page "Blue"]] :block? false :page? true}]
               (following view-answers #(edit-graph! (atomic-ops/make-page-new-op "Blue")))))))))


(deftest every-item-includes-those-not-listed
  (with-sidebar
    (fn []
      (doseq [item [[:page "Blue"] [:graph "Blue"] [:block "green"] [:page "Red"]]]
        (sidebar/open-item! item))
      (edit-graph! (atomic-ops/make-page-remove-op "Blue"))
      (testing "when taking out a page"
        (sidebar/remove-page! "Blue")
        (edit-graph! (atomic-ops/make-page-new-op "Blue"))
        (is (= [[:page "Red"] [:block "green"]] (shown))))
      (testing "when replacing"
        (edit-graph! (atomic-ops/make-block-remove-op "green"))
        (sidebar/replace-item! [:block "green"] [:page "Blue"])
        (is (= [[:page "Red"] [:page "Blue"]] (shown))))
      (testing "when clearing"
        (edit-graph! (atomic-ops/make-page-remove-op "Blue"))
        (sidebar/clear!)
        (edit-graph! (atomic-ops/make-page-new-op "Blue"))
        (is (empty? (shown)))))))


(deftest a-kind-that-is-not-known
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "is not opened"
        (is (changes-nothing? #(sidebar/open-item! [:widget "Red"])))
        (sidebar/toggle!)
        (is (changes-nothing? #(rf/dispatch (sidebar/open-item [:widget "Red"])))))
      (testing "replaces nothing"
        (is (changes-nothing? #(sidebar/replace-item! [:page "Red"] [:widget "Red"]))))
      (testing "is not listed when the graph already holds it"
        (sidebar/open-item! [:page "Blue"])
        ;; As saved in a person's graph.
        (let [[uid ops] (graph-ops/build-path @db/dsdb [:block/uid (id-of [:page "Blue"])]
                                              ["athens/right-sidebar/items/type"])]
          (run! edit-graph! (conj (vec ops) (graph-ops/build-block-save-op @db/dsdb uid "widget"))))
        (is (= [[:page "Red"]] (shown)))))))


(deftest an-id-that-is-not-an-item
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/open-item! [:page "Blue"])
      (let [red  (id-of [:page "Red"])
            gone (id-of [:page "Blue"])]
        (sidebar/remove-item! gone)
        (doseq [id [gone "green" "f00dfacade"]]
          (testing "removes nothing"
            (is (changes-nothing? #(sidebar/remove-item! id))))
          (testing "toggles nothing"
            (is (changes-nothing? #(sidebar/toggle-item! id))))
          (testing "moves nothing"
            (is (changes-nothing? #(sidebar/move-item! id :before red)))
            (is (changes-nothing? #(sidebar/move-item! red :after id)))))))))


(deftest moving-to-no-place
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/open-item! [:page "Blue"])
      (testing "changes nothing unless it is :before or :after another item"
        (is (changes-nothing? #(sidebar/move-item! (id-of [:page "Red"]) :first (id-of [:page "Blue"]))))
        (is (changes-nothing? #(sidebar/move-item! (id-of [:page "Red"]) :before (id-of [:page "Red"]))))))))


(deftest replacing-an-item
  (with-sidebar
    (fn []
      (sidebar/open-item! [:block "green"])
      (sidebar/open-item! [:page "Blue"])
      (testing "changes what it shows, in the same place"
        (sidebar/replace-item! [:block "green"] [:page "Red"])
        (is (= [[:page "Blue"] [:page "Red"]] (shown)))))))


(deftest moving-an-item
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/open-item! [:page "Blue"])
      (testing "puts it before or after another"
        (sidebar/move-item! (id-of [:page "Red"]) :before (id-of [:page "Blue"]))
        (is (= [[:page "Red"] [:page "Blue"]] (shown)))
        (sidebar/move-item! (id-of [:page "Red"]) :after (id-of [:page "Blue"]))
        (is (= [[:page "Blue"] [:page "Red"]] (shown)))))))


(deftest toggling
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "an item collapses it, then expands it"
        (sidebar/toggle-item! (id-of [:page "Red"]))
        (is (false? (:expanded? (first (sidebar/items)))))
        (sidebar/toggle-item! (id-of [:page "Red"]))
        (is (true? (:expanded? (first (sidebar/items))))))
      (testing "the sidebar closes it, then opens it with the same items"
        (sidebar/toggle!)
        (is (false? (sidebar/open?)))
        (sidebar/toggle!)
        (is (true? (sidebar/open?)))
        (is (= [[:page "Red"]] (shown)))))))


(deftest clearing
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "closes the sidebar and takes out everything"
        (sidebar/clear!)
        (is (false? (sidebar/open?)))
        (is (empty? (sidebar/items)))))))


(deftest the-width
  (with-sidebar
    (fn []
      (testing "is 32 percent until someone sets it"
        (is (= 32 (sidebar/width)))
        (sidebar/set-width! 45.5)
        (is (= 45.5 (sidebar/width)))))))


(deftest every-command
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "is one step to undo"
        (rf/dispatch [:undo])
        (is (false? (sidebar/open?)))
        (is (empty? (sidebar/items)))))))
