(ns athens.features.editor.impl.editing-delete-test
  "Deleting a block that has no text to empty, such as a query or a typed block."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.features.editor.impl.editing  :as editing]
    [athens.features.graph.core           :as graph]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]))


(def ^:private saved (atom nil))


(defn- edit!
  [op]
  (resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(use-fixtures :each
  (let [restore (atom nil)]
    {:before (fn []
               (reset! saved @db/dsdb)
               (d/reset-conn! db/dsdb @(common-db/create-conn))
               (graph/follow!)
               (edit! (atomic-ops/make-page-new-op "Home"))
               (edit! (atomic-ops/make-block-new-op "above0001" {:page/title "Home" :relation :last}))
               (edit! (atomic-ops/make-block-new-op "typed0001" {:page/title "Home" :relation :last}))
               (let [[_ ops] (graph-ops/build-path @db/dsdb [:block/uid "typed0001"] [":entity/type"])]
                 (run! edit! ops))
               (reset! restore (rf/make-restore-fn))
               (rf/reg-event-fx :resolve-transact-forward
                                (fn [_ [_ {:event/keys [op]}]]
                                  (resolver/resolve-transact! db/dsdb {:event/id (random-uuid) :event/type :op/atomic :event/op op})
                                  nil)))
     :after  (fn []
               (@restore)
               (graph/pause!)
               (d/reset-conn! db/dsdb @saved))}))


(defn- there?
  [uid]
  (common-db/block-exists? @db/dsdb [:block/uid uid]))


(deftest deleting-a-block-with-no-text-to-empty
  (testing "removes one that has only properties under it"
    (is (editing/can-delete? "typed0001"))
    (is (true? (editing/delete-block! :test/delete "typed0001")))
    (is (not (there? "typed0001"))))
  (testing "leaves one that has a block under it"
    (edit! (atomic-ops/make-block-new-op "child0001" {:block/uid "above0001" :relation :last}))
    (is (not (editing/can-delete? "above0001")))
    (is (nil? (editing/delete-block! :test/delete "above0001")))
    (is (there? "above0001"))))


(deftest deleting-it-with-backspace
  (let [edited (atom [])]
    (testing "puts the cursor in the block above"
      (with-redefs [editing/edit! (fn
                                    ([uid] (swap! edited conj uid))
                                    ([uid _] (swap! edited conj uid)))]
        (editing/delete-block-via-backspace! :test/delete "typed0001"))
      (is (not (there? "typed0001")))
      (is (= ["above0001"] @edited)))
    (testing "moves no cursor when nothing was removed"
      (reset! edited [])
      (edit! (atomic-ops/make-block-new-op "below0001" {:page/title "Home" :relation :last}))
      (edit! (atomic-ops/make-block-new-op "child0001" {:block/uid "below0001" :relation :last}))
      (with-redefs [editing/edit! (fn
                                    ([uid] (swap! edited conj uid))
                                    ([uid _] (swap! edited conj uid)))]
        (editing/delete-block-via-backspace! :test/delete "below0001"))
      (is (= [] @edited)))))
