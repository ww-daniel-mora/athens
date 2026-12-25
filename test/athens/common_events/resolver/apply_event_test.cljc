(ns athens.common-events.resolver.apply-event-test
  "apply-event is what the browser, the server and a replay of the log share."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.generators      :as generators]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [clojure.test                         :refer [deftest is]]
    [clojure.test.check                   :as tc]
    [clojure.test.check.generators        :as gen]
    [clojure.test.check.properties        :as prop]
    [datascript.core                      :as d]))


(defn- attempt
  [db event]
  (try
    (:db (atomic-resolver/apply-event db event))
    (catch #?(:clj Exception :cljs :default) _
      nil)))


(deftest an-event-gives-the-same-db-however-it-is-applied
  (let [result
        (tc/quick-check
          #?(:clj 200 :cljs 10)
          (prop/for-all [steps (gen/vector generators/step 1 25)]
                        (let [conn (common-db/create-conn)]
                          (every? (fn [step]
                                    (let [event  (common-events/build-atomic-event (generators/op @conn step))
                                          before @conn
                                          once   (attempt before event)
                                          again  (attempt before event)]
                                      (if once
                                        (let [datoms (atomic-resolver/resolve-transact! conn event)]
                                          (and (= once again @conn)
                                               (generators/well-formed? @conn)
                                               ;; What the client does to roll back.
                                               (= (set (d/datoms before :eavt))
                                                  (set (d/datoms (d/db-with @conn (generators/reversed datoms)) :eavt)))))
                                        (and (nil? again)
                                             (try
                                               (atomic-resolver/resolve-transact! conn event)
                                               false
                                               (catch #?(:clj Exception :cljs :default) _
                                                 (identical? before @conn)))))))
                                  steps))))]
    (is (:pass? result) (pr-str (:shrunk result) (:seed result)))))


(deftest a-composite-that-fails-halfway-changes-nothing
  (let [conn   (common-db/create-conn)
        op     (composite-ops/make-consequence-op
                 {:op/type :test}
                 [(atomic-ops/make-page-new-op "Half")
                  (atomic-ops/make-block-save-op "missing" "text")])
        before @conn]
    (is (thrown? #?(:clj Exception :cljs :default)
          (atomic-resolver/resolve-transact! conn (common-events/build-atomic-event op))))
    (is (identical? before @conn))))
