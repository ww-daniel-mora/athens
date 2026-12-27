(ns athens.types.query.shared-test
  (:require
    [athens.types.query.shared :as shared]
    [clojure.test              :as t]))


(t/deftest a-label-for-a-value-with-two-links-test
  (t/is (= "[[Roadmap]] and [[Budget]]" (shared/resolve-property-label "[[Roadmap]] and [[Budget]]")))
  (t/is (= "Roadmap" (shared/resolve-property-label "[[Roadmap]]")))
  (t/is (= " [[Roadmap]] " (shared/resolve-property-label " [[Roadmap]] ")))
  (t/is (= "[[]]" (shared/resolve-property-label "[[]]"))))
