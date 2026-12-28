(ns athens.events.when-here-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.events.when-here              :as when-here]
    [athens.features.graph.core           :as graph]
    [athens.features.records.core         :as records]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]))


(def ^:private saved (atom nil))


(def ^:private server
  (reduce (fn [db op] (:db (resolver/apply-event db (common-events/build-atomic-event op))))
          common-db/empty-db
          [(atomic-ops/make-page-new-op "Page")
           (atomic-ops/make-block-new-op "b1" {:page/title "Page" :relation :first})]))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :restore (rf/make-restore-fn) :toast util/toast})
             (d/reset-conn! db/dsdb (records/graph (records/pages server)))
             (graph/forget!)
             (graph/told! @db/dsdb {:put (records/pages server)} {:put (records/pages server)}))
   :after  (fn []
             (set! util/toast (:toast @saved))
             ((:restore @saved))
             (graph/forget!)
             (graph/on-missing! (constantly false))
             (d/reset-conn! db/dsdb (:dsdb @saved)))})


(deftest an-event-that-needs-a-page
  (async done
         (let [handled (atom [])
               toasts  (atom 0)]
           (set! util/toast #(swap! toasts inc))
           (rf/reg-event-fx ::edit
                            [(when-here/needs (fn [_ [_ title]] [[:page title]]))]
                            (fn [_ [_ title]] (swap! handled conj title) {}))
           (testing "is handled at once when the page is here"
             (rf/dispatch-sync [::edit "No such page"])
             (is (= ["No such page"] @handled)))
           (testing "is not handled without a connection, and that is said"
             (rf/dispatch-sync [::edit "Page"])
             (is (= [["No such page"] 1] [@handled @toasts])))
           (testing "is handled when the page has come"
             (graph/on-missing! (constantly true))
             (rf/dispatch-sync [::edit "Page"])
             (is (= [["No such page"] 1] [@handled @toasts]))
             (let [change {:put [(records/of server "b1")]}]
               (d/transact! db/dsdb (records/tx @db/dsdb change))
               (graph/told! @db/dsdb change change)
               (graph/answered! {:near (common-db/get-page-uid server "Page")}))
             (js/setTimeout (fn []
                              (is (= ["No such page" "Page"] @handled))
                              (done))
                            50)))))


(deftest an-event-that-others-wait-for
  (async done
         (let [told (atom [])]
           (set! util/toast (constantly nil))
           (rf/reg-event-fx ::gave-up (fn [_ [_ title]] (swap! told conj title) {}))
           (rf/reg-event-fx ::edit
                            [(when-here/needs (fn [_ [_ title]] [[:page title]])
                                              (fn [[_ title]] [[::gave-up title]]))]
                            (constantly {}))
           (rf/dispatch-sync [::edit "Page"])
           (js/setTimeout (fn []
                            (is (= ["Page"] @told) "tells them when it is given up")
                            (done))
                          50))))


(deftest an-edit-that-is-handled-at-once
  (async done
         (let [handled (atom [])]
           (graph/on-missing! (constantly true))
           (rf/reg-event-fx ::edit (fn [_ _] (swap! handled conj :edit) {}))
           (rf/reg-event-fx ::answer (fn [_ _] {::answered true}))
           (rf/reg-fx ::answered (fn [_]
                                   (let [change {:put [(records/of server "b1")]}]
                                     (d/transact! db/dsdb (records/tx @db/dsdb change))
                                     (graph/told! @db/dsdb change change)
                                     (graph/answered! {:near (common-db/get-page-uid server "Page")}))))
           (when-here/do! [[:page "Page"]] #(rf/dispatch-sync [::edit]))
           (rf/dispatch [::answer])
           (js/setTimeout (fn []
                            (is (= [:edit] @handled) "is made also when the answer that it waits for comes in an event")
                            (done))
                          100))))
