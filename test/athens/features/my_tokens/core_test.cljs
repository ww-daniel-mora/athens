(ns athens.features.my-tokens.core-test
  "What your tokens promise."
  (:require
    [athens.features.my-tokens.core :as my-tokens]
    [cljs.test                      :refer-macros [deftest is testing]]))


(deftest what-a-token-may-do
  (testing "has words for reading and for writing"
    (is (= {:read "read" :write "read and write"} my-tokens/access-names))))
