(ns athens.events.daily-notes-test
  (:require
    [athens.events]
    [cljs.test :refer [deftest is testing]]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]))


(deftest the-feed
  (let [before @rf-db/app-db]
    (try
      (testing "goes back in time, also from one year to the one before, each day once"
        (rf/dispatch-sync [:daily-note/reset ["01-02-2027"]])
        (doseq [day ["01-01-2027" "12-31-2026" "12-31-2026" "12-30-2026"]]
          (rf/dispatch-sync [:daily-note/add day]))
        (is (= ["01-02-2027" "01-01-2027" "12-31-2026" "12-30-2026"]
               (:daily-notes/items @rf-db/app-db))))
      (finally
        (reset! rf-db/app-db before)))))
