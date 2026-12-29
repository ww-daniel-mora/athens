(ns athens.features.server-settings.core-test
  "What the server settings promise."
  (:require
    [athens.features.server-settings.core :as server-settings]
    [cljs.test                            :refer-macros [deftest is testing]]))


(deftest where-assets-are-and-how-large
  (testing "names the backend and the limit in whole megabytes, rounded down"
    (is (= "s3 · 25 MB limit" (server-settings/storage-text "s3" (* 25 1024 1024))))
    (is (= "encrypted · 1 MB limit" (server-settings/storage-text :encrypted (dec (* 2 1024 1024))))))
  (testing "is disk and 0 for nil"
    (is (= "disk · 0 MB limit" (server-settings/storage-text nil nil)))))
