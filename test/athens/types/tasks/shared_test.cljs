(ns athens.types.tasks.shared-test
  (:require
    [athens.types.tasks.shared :as shared]
    [clojure.test              :as t]))


(t/deftest legacy-todo-string?-test
  (t/is (true? (shared/legacy-todo-string? "{{[[TODO]]}} buy milk")))
  (t/is (true? (shared/legacy-todo-string? "{{[[DONE]]}} buy milk")))
  (t/is (true? (shared/legacy-todo-string? "some text {{[[TODO]]}} mid-sentence")))
  (t/is (false? (shared/legacy-todo-string? "just a plain block")))
  (t/is (false? (shared/legacy-todo-string? "")))
  (t/is (false? (shared/legacy-todo-string? nil))))


(t/deftest strip-todo-markup-leading-marker-test
  (t/is (= {:title "buy milk" :status "To Do"}
           (shared/strip-todo-markup "{{[[TODO]]}} buy milk")))
  (t/is (= {:title "buy milk" :status "Done"}
           (shared/strip-todo-markup "{{[[DONE]]}} buy milk"))))


(t/deftest strip-todo-markup-mid-string-marker-test
  ;; The marker isn't always at the very start (e.g. typed mid-sentence) -
  ;; removal should still find it and collapse the double space it leaves
  ;; behind, not just trim the string's own ends.
  (t/is (= {:title "buy milk today" :status "To Do"}
           (shared/strip-todo-markup "buy milk {{[[TODO]]}} today")))
  (t/is (= {:title "buy milk today" :status "Done"}
           (shared/strip-todo-markup "buy milk {{[[DONE]]}} today"))))


(t/deftest strip-todo-markup-no-marker-test
  ;; A plain block with no marker at all just becomes a To-Do-status task
  ;; titled with its own text verbatim - shared by the legacy migration and
  ;; the general "convert any block to a task" action.
  (t/is (= {:title "just a plain block" :status "To Do"}
           (shared/strip-todo-markup "just a plain block"))))


(t/deftest strip-todo-markup-empty-string-test
  (t/is (= {:title "" :status "To Do"}
           (shared/strip-todo-markup ""))))


(t/deftest format-due-date-for-display-iso-test
  ;; New values (written via PropertyDatePicker) are always a plain ISO date
  ;; string - should format cleanly, not fall back to the raw string.
  (t/is (not= "2026-08-15" (shared/format-due-date-for-display "2026-08-15"))))


(t/deftest format-due-date-for-display-garbage-fallback-test
  ;; Legacy freeform values that don't parse as a date are shown as-is
  ;; rather than dropped - a self-healing display fallback, not a crash.
  (t/is (= "not a date" (shared/format-due-date-for-display "not a date")))
  (t/is (= "[[Month Day, Year]]" (shared/format-due-date-for-display "[[Month Day, Year]]"))))


(t/deftest internal-representation-allowed-priorities-test
  ;; find-allowed-priorities (this file) seeds a task's :property/enum
  ;; children from this exact list the first time it's read on a graph
  ;; that doesn't have one yet - this is the actual, single source of
  ;; truth for what a fresh graph's default priorities are.
  (t/is (= [{:block/string "Low"}
            {:block/string "Medium"}
            {:block/string "High"}
            {:block/string "Critical"}]
           (shared/internal-representation-allowed-priorities))))
