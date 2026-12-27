(ns athens.block-test
  (:require
    [athens.blocks :as blocks]
    [clojure.test :refer [deftest is]]))


(deftest sort-block-test
  (is (= {:block/children [{:block/order "a1"
                            :block/children [{:block/order "a3"}
                                             {:block/order "a4"}
                                             {:block/order "a6"}]}
                           {:block/order "a2"
                            :block/children [{:block/order "a3"}
                                             {:block/order "a4"}
                                             {:block/order "a5"}]}]}
         (blocks/sort-block {:block/children [{:block/order "a2"
                                               :block/children [{:block/order "a4"}
                                                                {:block/order "a3"}
                                                                {:block/order "a5"}]}
                                              {:block/order "a1"
                                               :block/children [{:block/order "a4"}
                                                                {:block/order "a3"}
                                                                {:block/order "a6"}]}]}))))
