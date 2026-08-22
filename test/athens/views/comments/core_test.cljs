(ns athens.views.comments.core-test
  "Coverage for the multi-thread data model: get-comment-threads' legacy-
  vs-container discovery, and resolve-thread-container-ops' on-demand
  reshape of a legacy single-thread block - the one piece of real
  migration logic in the multi-thread redesign (see
  athens.views.comments.core's own docstrings). Everything else
  (:comment/write-comment's orchestration, membership, notifications) is
  a reg-event-fx handler exercised live/via e2e (test/e2e/comments.spec.ts),
  not unit-tested here."
  (:require
    [athens.common-db               :as common-db]
    [athens.common-events.fixture   :as fixture]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.views.comments.core     :as comments]
    [clojure.test                   :as t]))


(t/use-fixtures :each (partial fixture/integration-test-fixture []))


(def plain-block-content
  [{:page/title "Plain Page"
    :block/children
    [{:block/uid "plain-uid" :block/string "no comments yet"}]}])


(def legacy-single-thread-content
  [{:page/title "Legacy Thread Page"
    :block/children
    [{:block/uid "commented-uid" :block/string "a block with an old-shape single thread"
      :block/properties
      {":comment/threads"
       {:block/uid "legacy-thread-uid" :block/string ""
        :block/properties
        {":entity/type"
         {:block/uid "legacy-thread-type-uid" :block/string "[[athens/comment-thread]]"}
         "athens/comment-thread/members"
         {:block/uid "legacy-members-uid" :block/string ""
          :block/children [{:block/uid "legacy-member-1" :block/string "[[@alice]]"}]}
         "athens/comment-thread/subscribers"
         {:block/uid "legacy-subs-uid" :block/string ""
          :block/children [{:block/uid "legacy-sub-1" :block/string "[[@alice]]"}]}}
        :block/children
        [{:block/uid "legacy-comment-1" :block/string "the original comment"
          :block/properties
          {":entity/type" {:block/uid "legacy-comment-1-type" :block/string "[[athens/comment]]"}}}]}}}]}])


(t/deftest thread-entity?-test
  (fixture/setup! legacy-single-thread-content)
  (t/is (true? (comments/thread-entity? @@fixture/connection "legacy-thread-uid")))
  (t/is (false? (comments/thread-entity? @@fixture/connection "commented-uid")))
  (t/is (false? (comments/thread-entity? @@fixture/connection "legacy-comment-1")))
  ;; (and uid ...) short-circuits to nil, not false, for a nil uid -
  ;; falsy either way to every real caller (cond/when/if), but nil? is
  ;; the accurate assertion here, not false?.
  (t/is (nil? (comments/thread-entity? @@fixture/connection nil))))


(t/deftest get-comment-threads-empty-for-a-fresh-block-test
  (fixture/setup! plain-block-content)
  (t/is (= [] (comments/get-comment-threads @@fixture/connection "plain-uid"))))


(t/deftest get-comment-threads-finds-the-legacy-single-thread-test
  (fixture/setup! legacy-single-thread-content)
  (let [threads (comments/get-comment-threads @@fixture/connection "commented-uid")]
    (t/is (= 1 (count threads)))
    (t/is (= "legacy-thread-uid" (:block/uid (first threads))))))


(t/deftest resolve-thread-container-ops-creates-an-empty-container-for-a-fresh-block-test
  (fixture/setup! plain-block-content)
  (let [[container-uid ops] (comments/resolve-thread-container-ops @@fixture/connection "plain-uid")]
    (doseq [op ops]
      (fixture/op-resolve-transact! op))
    (t/is (some? (common-db/block-exists? @@fixture/connection [:block/uid container-uid])))
    ;; A bare container with no thread children yet isn't itself a
    ;; thread - get-comment-threads should still report zero real threads.
    (t/is (= [] (comments/get-comment-threads @@fixture/connection "plain-uid")))))


(t/deftest resolve-thread-container-ops-reshapes-a-legacy-block-on-demand-test
  (fixture/setup! legacy-single-thread-content)
  (let [[container-uid ops] (comments/resolve-thread-container-ops @@fixture/connection "commented-uid")]
    (doseq [op ops]
      (fixture/op-resolve-transact! op))
    ;; The legacy thread survived the reshape, with its own comment intact...
    (t/is (some? (common-db/block-exists? @@fixture/connection [:block/uid "legacy-thread-uid"])))
    (t/is (= 1 (count (:block/children (common-db/get-block-document @@fixture/connection [:block/uid "legacy-thread-uid"])))))
    (t/is (true? (comments/thread-entity? @@fixture/connection "legacy-thread-uid")))
    ;; ...now living as a child of the new container, not occupying the
    ;; property slot itself anymore.
    (let [container (common-db/get-block-document @@fixture/connection [:block/uid container-uid])]
      (t/is (= ["legacy-thread-uid"] (mapv :block/uid (:block/children container)))))
    ;; Add a real second thread as another child of the same container -
    ;; the exact op :comment/write-comment itself would build once
    ;; resolve-thread-container-ops has already run.
    (let [new-thread-uid "new-thread-uid"
          {:keys [new-thread-op]} (comments/new-thread @@fixture/connection new-thread-uid "" "commented-uid" "bob")
          move-op        (graph-ops/build-block-move-op
                            @@fixture/connection new-thread-uid
                            {:block/uid container-uid :relation :last})
          {:keys [comment-op]} (comments/new-comment @@fixture/connection new-thread-uid "a second, independent thread")]
      (doseq [op [new-thread-op move-op comment-op]]
        (fixture/op-resolve-transact! op))
      (let [threads (comments/get-comment-threads @@fixture/connection "commented-uid")]
        (t/is (= 2 (count threads)))
        (t/is (= #{"legacy-thread-uid" new-thread-uid} (set (map :block/uid threads))))
        ;; The legacy thread's own comment is completely untouched by the
        ;; second thread's creation - still exactly the one original comment.
        (t/is (= "the original comment"
                 (-> (common-db/get-block-document @@fixture/connection [:block/uid "legacy-thread-uid"])
                     :block/children first :block/string)))
        (t/is (= "a second, independent thread"
                 (-> (common-db/get-block-document @@fixture/connection [:block/uid new-thread-uid])
                     :block/children first :block/string)))))))
