(ns athens.self-hosted.web.datascript-test
  (:require
    [athens.common-db                   :as common-db]
    [athens.common-events.graph.atomic  :as atomic-graph-ops]
    [athens.self-hosted.web.datascript  :as web.datascript]
    [clojure.test                       :as t :refer [deftest is testing]]))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(defn- make-atomic-op-event
  [op]
  {:event/id  (random-uuid)
   :event/op  op
   :event/type :op/atomic})


(deftest atomic-op-handler-accepts-supported-ops
  (testing "a supported atomic op (:page/new) transacts and returns event-accepted"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          op         (atomic-graph-ops/make-page-new-op "Test Page")
          event      (make-atomic-op-event op)
          result     (web.datascript/atomic-op-handler datascript nil in-memory-config nil event)]
      (is (= :accepted (:event/status result)))
      (is (= (:event/id event) (:event/id result)))
      (is (some? (common-db/e-by-av @conn :node/title "Test Page"))))))


(deftest atomic-op-handler-rejects-unsupported-ops
  (testing "an unsupported/unknown op type is rejected without touching the conn"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          event      (make-atomic-op-event {:op/type :not-a-real-op :op/atomic? true})
          result     (web.datascript/atomic-op-handler datascript nil in-memory-config nil event)]
      (is (= :rejected (:event/status result)))
      (is (= (:event/id event) (:event/id result))))))
