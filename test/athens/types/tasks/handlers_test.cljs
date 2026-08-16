(ns athens.types.tasks.handlers-test
  (:require
    [athens.common-events.fixture :as fixture]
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
  ;; Confirmed live: repeatedly typing /task into an already-converted
  ;; task's own title (e.g. a "second Enter to create a sibling" that
  ;; arrives before finish!'s deferred refocus lands, so the next /task
  ;; retriggers on the SAME still-focused, already-a-task block instead of
  ;; a fresh sibling) re-ran convert-block-to-task!'s :entity/type/
  ;; :task/title/:task/status writes against a block that already had
  ;; them - the resulting duplicate/conflicting property-child creation
  ;; corrupted the block badly enough that later queued ops targeting it
  ;; failed with "Location uid does not exist". convert-block-to-task!
  ;; guards against this with already-a-task? before doing anything.
  (fixture/setup! already-task-content)
  (t/is (true? (handlers/already-a-task? @@fixture/connection "already-task-uid"))))


(t/deftest convert-block-to-task!-guards-a-second-call-before-the-graph-catches-up-test
  ;; already-a-task? alone isn't enough: it reads @db/dsdb, but
  ;; convert-block-to-task!'s own writes go through rf/dispatch, which is
  ;; ASYNC (queued, not applied within the same call) - confirmed live,
  ;; a second call for the same uid arriving before the first call's
  ;; writes have actually processed still sees "not a task yet" from
  ;; already-a-task? and proceeds anyway, producing the exact conflicting-
  ;; property-child corruption this whole fix exists to prevent.
  ;; conversion-in-progress? is a plain synchronous flag, set the instant
  ;; convert-block-to-task! is called - true immediately after the first
  ;; call, with no dependency on any dispatch having processed yet.
  (let [uid (str (random-uuid))]
    (t/is (false? (handlers/conversion-in-progress? uid))
          "nothing has touched this uid yet")
    (handlers/convert-block-to-task! {:block/uid uid :block/string ""} nil)
    (t/is (true? (handlers/conversion-in-progress? uid))
          "flagged synchronously by the first call, before any of its dispatched writes could possibly have processed")))
