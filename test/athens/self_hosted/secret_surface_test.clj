(ns athens.self-hosted.secret-surface-test
  (:require
    [athens.self-hosted.secret-surface :as secret-surface]
    [clojure.test                      :refer [deftest is testing]]))


(deftest graph-secret-surface-is-reviewed
  (testing "credential-shaped graph fields cannot drift"
    (is (= {:undocumented () :stale ()} (secret-surface/diff))))
  (testing "every retained match is explicitly non-secret"
    (is (empty? (secret-surface/invalid-classifications)))))
