(ns athens.db-test
  (:require
    [athens.db :as db]
    [clojure.test :refer [deftest is]]))


(enable-console-print!)


(deftest update-legacy-to-latest-test
  (let [expected   (assoc db/default-athens-persist
                          :theme/dark true
                          :graph-conf {:hlt-link-levels 4}
                          :settings   {:email    "id@example.com"
                                       :username "foo"
                                       :color    (:color db/default-settings)})]
    (js/localStorage.setItem "auth/email" "id@example.com")
    (js/localStorage.setItem "user/name" "foo")
    (js/localStorage.setItem "theme/dark" "true")
    (js/localStorage.setItem "graph-conf" "{:hlt-link-levels 4}")
    (is (= (db/update-legacy-to-latest db/default-athens-persist) expected))))


(deftest update-v1-to-v2
  (let [;; other kv don't really matter.
        v1 {:persist/version 1
            :settings        {}}]
    (is (= (db/update-v1-to-v2 v1)
           (-> v1
               (assoc-in [:settings :color] (:color db/default-settings))
               (assoc :persist/version 2))))))
