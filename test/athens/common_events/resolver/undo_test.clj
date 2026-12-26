(ns athens.common-events.resolver.undo-test
  (:require
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic-ops]
    [athens.common-events.graph.composite   :as composite]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.common-events.resolver.atomic   :as resolver]
    [athens.common-events.resolver.undo     :as undo]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [clojure.test                           :refer [deftest is testing]]
    [datascript.core                        :as d]))


(defn- edit
  [db op]
  (:db (resolver/apply-event db (common-events/build-atomic-event op))))


(defn- pages
  [db]
  (into {} (for [title (d/q '[:find [?t ...] :where [_ :node/title ?t]] db)]
             [title (common-db/get-internal-representation db [:node/title title])])))


(deftest an-edit-of-many-steps-is-undone-as-a-whole
  (dotimes [_ 60]
    (let [seed   (System/nanoTime)
          random (java.util.Random. seed)
          ;; A name or a shortcut is undone by rules of its own.
          step   (fn [[db ops]]
                   (let [op (op-log-helpers/random-op random db)]
                     (if (every? #(#{:block/new :block/save :block/move :block/remove :block/open :page/new} (:op/type %))
                                 (graph-ops/extract-atomics op))
                       (try [(edit db op) (conj ops op)]
                            (catch Exception _ [db ops]))
                       [db ops])))
          [before] (nth (iterate step [(edit common-db/empty-db (atomic-ops/make-page-new-op "Page")) []]) 40)
          [_ ops]  (nth (iterate step [before []]) 12)
          event  (common-events/build-atomic-event (composite/make-consequence-op {:op/type :test} ops))
          after  (:db (resolver/apply-event before event))]
      (is (= (pages before)
             (pages (:db (resolver/apply-event after (undo/build-undo-event after before event)))))
          (str "seed " seed)))))


(deftest what-was-there-already-stays
  (let [db    (reduce edit common-db/empty-db [(atomic-ops/make-page-new-op "Page")
                                               (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :first})])
        undone (fn [op]
                 (let [event (common-events/build-atomic-event op)
                       after (:db (resolver/apply-event db event))]
                   (pages (:db (resolver/apply-event after (undo/build-undo-event after db event))))))]
    (testing "undoing the making of a page that was there"
      (is (= (pages db) (undone (atomic-ops/make-page-new-op "Page")))))
    (testing "undoing the making of a block that was there"
      (is (= (pages db) (undone (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})))))))
