(ns athens.self-hosted.components.meaning-test
  (:require
    [athens.common-db                       :as common-db]
    [athens.self-hosted.components.meaning  :as meaning]
    [athens.self-hosted.fluree              :as fluree]
    [athens.self-hosted.op-log-test-helpers :as helpers]
    [clojure.test                           :refer [deftest is testing]]
    [com.stuartsierra.component             :as component]))


(defn- started
  [ledger embeddings]
  (component/start (assoc (meaning/new-meaning)
                          ;; Not the ledger of the settings: a graph in memory has another.
                          :config     {:config {:fluree (assoc ledger :ledger "not-this-one") :embeddings embeddings}}
                          :op-log     {:connection (fluree/connect ledger)}
                          :datascript {:conn (common-db/create-conn)})))


(deftest the-search-by-meaning-of-an-installation
  (testing "is off without an address"
    (let [ledger (helpers/new-ledger)]
      (is (nil? (:meaning (started ledger {:url nil :model "m"}))))
      (is (false? (fluree/ledger? (fluree/connect (update ledger :ledger str "-meaning")))))))

  (testing "keeps its vectors beside the ledger of the graph, and stops"
    (let [ledger  (helpers/new-ledger)
          vectors (fluree/connect (update ledger :ledger str "-meaning"))
          running (started ledger {:url "http://127.0.0.1:9/v1" :model "m"})]
      (is (some? (:meaning running)))
      (is (loop [left 100]
            (or (fluree/ledger? vectors)
                (when (pos? left) (Thread/sleep 50) (recur (dec left))))))
      (is (nil? (:meaning (component/stop running)))))))
