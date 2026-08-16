(ns athens.types.tasks.migrate-test
  (:require
    [athens.common-events.fixture :as fixture]
    [athens.types.tasks.migrate   :as migrate]
    [clojure.test                 :as t]))


(t/use-fixtures :each (partial fixture/integration-test-fixture []))


(def legacy-content
  [{:page/title "Legacy Page"
    :block/children
    [{:block/uid "todo-uid" :block/string "{{[[TODO]]}} buy milk"}
     {:block/uid "done-uid" :block/string "{{[[DONE]]}} write tests"}
     {:block/uid "plain-uid" :block/string "just a normal block"}]}])


(def already-migrated-content
  [{:page/title "Already Migrated Page"
    :block/children
    [{:block/uid "already-task-uid"
      :block/string ""
      :block/properties
      {":entity/type" {:block/uid "entity-type-uid" :block/string "[[athens/task]]"}
       ":task/title"  {:block/uid "task-title-uid" :block/string "{{[[TODO]]}} buy milk"}}}]}])


(t/deftest find-legacy-todo-blocks-finds-todo-and-done-test
  (fixture/setup! legacy-content)
  (let [candidates (->> (migrate/find-legacy-todo-blocks @@fixture/connection)
                        (map :block/uid)
                        set)]
    (t/is (contains? candidates "todo-uid"))
    (t/is (contains? candidates "done-uid"))))


(t/deftest find-legacy-todo-blocks-excludes-plain-blocks-test
  (fixture/setup! legacy-content)
  (let [candidates (->> (migrate/find-legacy-todo-blocks @@fixture/connection)
                        (map :block/uid)
                        set)]
    (t/is (not (contains? candidates "plain-uid")))))


(t/deftest find-legacy-todo-blocks-idempotency-test
  ;; The whole reason the migration is safe to run on every boot instead of
  ;; once-ever: a block that's already a real [[athens/task]] entity must
  ;; never be offered as a migration candidate again, even though its own
  ;; :task/title still literally contains the {{[[TODO]]}} markup text (the
  ;; migration only cleans that up on the way in - it doesn't retroactively
  ;; scrub every :task/title everywhere). Running the migration twice must
  ;; not double-convert.
  (fixture/setup! already-migrated-content)
  (let [candidates (migrate/find-legacy-todo-blocks @@fixture/connection)]
    (t/is (empty? candidates))))


(t/deftest find-legacy-todo-blocks-mixed-graph-test
  ;; A graph with both fresh legacy content and already-migrated content -
  ;; only the fresh legacy blocks should come back.
  (fixture/setup! (into legacy-content already-migrated-content))
  (let [candidates (->> (migrate/find-legacy-todo-blocks @@fixture/connection)
                        (map :block/uid)
                        set)]
    (t/is (= #{"todo-uid" "done-uid"} candidates))))
