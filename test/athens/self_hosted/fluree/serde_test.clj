(ns athens.self-hosted.fluree.serde-test
  (:require
    [athens.self-hosted.fluree.serde :as sut]
    [clojure.test :refer [deftest is testing]]))


(deftest normalizes-json-ecount-keys
  (testing "numeric JSON keys decoded as keywords or strings become integers"
    (is (= {0 1000, 1 2000, 2 3000}
           (sut/normalize-ecount {:0 1000, "1" 2000, 2 3000})))))
