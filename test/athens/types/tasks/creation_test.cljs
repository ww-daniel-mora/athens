(ns athens.types.tasks.creation-test
  (:require
    [athens.types.tasks.creation]
    [clojure.test  :as t]
    [re-frame.core :as rf]
    [re-frame.db   :as rf-db]))


(t/use-fixtures :each
  (fn [test-fn]
    (reset! rf-db/app-db {})
    (test-fn)
    (reset! rf-db/app-db {})))


(t/deftest not-creating-by-default-test
  (t/is (false? @(rf/subscribe [:tasks.creation/creating? "some-task-uid"]))))


(t/deftest start-marks-a-task-creating-test
  (rf/dispatch-sync [:tasks.creation/start! "task-1" :full "title-1"])
  (t/is (true? @(rf/subscribe [:tasks.creation/creating? "task-1"])))
  (t/is (= "title-1" @(rf/subscribe [:tasks.creation/title-uid "task-1"])))
  (t/is (= "title-1" (:editing/uid @rf-db/app-db)))
  ;; Only the started task is marked - not every task everywhere.
  (t/is (false? @(rf/subscribe [:tasks.creation/creating? "task-2"]))))


(t/deftest conversion-failure-restores-the-source-editor-test
  (rf/dispatch-sync [:tasks.creation/start! "task-1" :full "title-1"])
  (rf/dispatch-sync [:tasks.creation/conversion-failed! "task-1"])
  (t/is (false? @(rf/subscribe [:tasks.creation/creating? "task-1"])))
  (t/is (nil? @(rf/subscribe [:tasks.creation/title-uid "task-1"])))
  (t/is (= "task-1" (:editing/uid @rf-db/app-db))))


(t/deftest mode-defaults-to-full-test
  ;; /task offers the full Title -> Assignee -> Tags -> Due date -> Priority
  ;; sequence; :full is the safe default for any task-uid that was never
  ;; explicitly started (there shouldn't be one, but the sub still needs an
  ;; answer).
  (t/is (= :full @(rf/subscribe [:tasks.creation/mode "never-started-uid"]))))


(t/deftest minimal-mode-round-trip-test
  ;; /todo's fast path: title only, no tab-through.
  (rf/dispatch-sync [:tasks.creation/start! "task-2" :minimal])
  (t/is (= :minimal @(rf/subscribe [:tasks.creation/mode "task-2"]))))


(t/deftest finish-clears-creating-state-test
  (rf/dispatch-sync [:tasks.creation/start! "task-3" :full])
  (t/is (true? @(rf/subscribe [:tasks.creation/creating? "task-3"])))
  (rf/dispatch-sync [:tasks.creation/finish! "task-3" "title-3"])
  (t/is (false? @(rf/subscribe [:tasks.creation/creating? "task-3"])))
  (t/is (true? @(rf/subscribe [:tasks.creation/pending-focus? "task-3" "title-3"])))
  ;; Back to the un-started default once finished.
  (t/is (= :full @(rf/subscribe [:tasks.creation/mode "task-3"]))))


(t/deftest focus-complete-clears-only-the-matching-request-test
  (rf/dispatch-sync [:tasks.creation/start! "task-3" :minimal])
  (rf/dispatch-sync [:tasks.creation/finish! "task-3" "title-3"])
  (rf/dispatch-sync [:tasks.creation/focus-complete! "task-3" "different-title"])
  (t/is (true? @(rf/subscribe [:tasks.creation/pending-focus? "task-3" "title-3"])))
  (rf/dispatch-sync [:tasks.creation/focus-complete! "task-3" "title-3"])
  (t/is (false? @(rf/subscribe [:tasks.creation/pending-focus? "task-3" "title-3"])))
  (t/is (= "title-3" (:editing/uid @rf-db/app-db))))


(t/deftest finishing-one-task-does-not-affect-another-test
  (rf/dispatch-sync [:tasks.creation/start! "task-4" :full])
  (rf/dispatch-sync [:tasks.creation/start! "task-5" :minimal])
  (rf/dispatch-sync [:tasks.creation/finish! "task-4" "title-4"])
  (t/is (false? @(rf/subscribe [:tasks.creation/creating? "task-4"])))
  (t/is (true? @(rf/subscribe [:tasks.creation/creating? "task-5"]))))
