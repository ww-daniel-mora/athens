(ns athens.common.utils-test
  (:require
    [athens.common.utils :as sut]
    [clojure.test        :refer [deftest is]]))


(deftest now-ms-measures-longer-than-a-second
  (let [start (sut/now-ms)]
    (Thread/sleep 1100)
    (is (<= 1100 (- (sut/now-ms) start) 5000))))
