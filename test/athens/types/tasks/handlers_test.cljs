(ns athens.types.tasks.handlers-test
  (:require
    [athens.common-db             :as common-db]
    [athens.common-events.fixture :as fixture]
    [athens.db                    :as db]
    [athens.events]
    [athens.types.tasks.handlers  :as handlers]
    [clojure.test                 :as t]))


(t/use-fixtures :each (partial fixture/integration-test-fixture []))


(def plain-block-content
  [{:page/title "Plain Page"
    :block/children
    [{:block/uid "plain-uid" :block/string "just a normal block"}]}])


(def already-task-content
  [{:page/title "Already Task Page"
    :block/children
    [{:block/uid "already-task-uid"
      :block/string ""
      :block/properties
      {":entity/type" {:block/uid "entity-type-uid" :block/string "[[athens/task]]"}
       ":task/title"  {:block/uid "task-title-uid" :block/string "buy milk"}}}]}])


(t/deftest already-a-task?-false-for-plain-block-test
  (fixture/setup! plain-block-content)
  (t/is (false? (handlers/already-a-task? @@fixture/connection "plain-uid"))))


(t/deftest already-a-task?-true-for-a-real-task-test
  (fixture/setup! already-task-content)
  (t/is (true? (handlers/already-a-task? @@fixture/connection "already-task-uid"))))


(t/deftest convert-block-to-task!-establishes-the-complete-task-before-returning-test
  (fixture/setup! plain-block-content)
  (with-redefs [db/dsdb @fixture/connection]
    (let [title-uid (handlers/convert-block-to-task!
                      {:block/uid "plain-uid" :block/string "just a normal block"}
                      nil)
          block     (common-db/get-block-document @@fixture/connection [:block/uid "plain-uid"])
          props     (:block/properties block)]
      (t/is (= title-uid (get-in props [":task/title" :block/uid])))
      (t/is (= "" (:block/string block)))
      (t/is (= "[[athens/task]]" (get-in props [":entity/type" :block/string])))
      (t/is (= "just a normal block" (get-in props [":task/title" :block/string])))
      (t/is (string? (get-in props [":task/status" :block/string])))
      (t/is (true? (handlers/already-a-task? @@fixture/connection "plain-uid")))
      (t/is (nil? (handlers/convert-block-to-task! block nil))
            "the durable task invariant prevents a second conversion"))))
