(ns athens.features.types.impl.kinds-test
  (:require
    [athens.features.types.impl.kinds :as kinds]
    [clojure.test                  :as t]
    [tick.core                     :as tick]))


(def choices
  [{:uid "todo" :label "To Do" :complete? false}
   {:uid "doing" :label "Doing" :complete? false}
   {:uid "done" :label "Done" :complete? true}])


(def ctx {:choices choices :me "Ada" :today (tick/date "2026-11-22")})


(t/deftest normalize-kind-test
  (t/is (= "choice" (kinds/normalize-kind " Choice ")))
  (t/is (= "text" (kinds/normalize-kind nil)))
  (t/is (= "text" (kinds/normalize-kind "bogus"))))


(t/deftest display-value-test
  (t/is (= "Doing" (kinds/display-value "choice" "((doing))" choices)))
  (t/is (= "Ada" (kinds/display-value "person" "[[@Ada]]" nil)))
  (t/is (= "Roadmap" (kinds/display-value "page" "[[Roadmap]]" nil)))
  (t/is (= "Nov 22, 2026" (kinds/display-value "date" "2026-11-22" nil)))
  (t/is (nil? (kinds/display-value "text" "" nil))))


(t/deftest display-value-with-white-space-test
  (t/is (= "Ada" (kinds/display-value "person" " [[@Ada]] " nil)))
  (t/is (= "Roadmap" (kinds/display-value "page" " [[Roadmap]]\n" nil))))


(t/deftest empty-conditions-test
  (t/is (kinds/matches? "text" "is empty" nil "" ctx))
  (t/is (kinds/matches? "date" "is not empty" nil "2026-11-22" ctx))
  (t/is (not (kinds/matches? "choice" "is empty" nil "((todo))" ctx))))


(t/deftest choice-conditions-test
  (t/is (kinds/matches? "choice" "is" "Doing" "((doing))" ctx))
  (t/is (kinds/matches? "choice" "is not" "Doing" "((todo))" ctx))
  (t/is (kinds/matches? "choice" "is complete" nil "((done))" ctx))
  (t/is (kinds/matches? "choice" "is not complete" nil "((todo))" ctx))
  (t/is (kinds/matches? "choice" "is not complete" nil "" ctx)
        "an unset choice is not complete")
  (t/is (not (kinds/matches? "choice" "is not complete" nil "((done))" ctx))))


(t/deftest person-conditions-test
  (t/is (kinds/matches? "person" "is" "me" "[[@Ada]]" ctx))
  (t/is (not (kinds/matches? "person" "is" "me" "[[@Grace]]" ctx)))
  (t/is (kinds/matches? "person" "is" "Grace" "[[@Grace]]" ctx))
  (t/is (kinds/matches? "person" "is not" "me" "" ctx)))


(t/deftest date-conditions-test
  (t/is (kinds/matches? "date" "is before" "2026-12-01" "2026-11-30" ctx))
  (t/is (kinds/matches? "date" "is after" "2026-11-01" "2026-11-30" ctx))
  (t/is (kinds/matches? "date" "is within next" "7" "2026-11-29" ctx))
  (t/is (not (kinds/matches? "date" "is within next" "7" "2026-11-30" ctx)))
  (t/is (not (kinds/matches? "date" "is within next" "7" "2026-11-21" ctx))
        "past dates are not within the next N days")
  (t/is (not (kinds/matches? "date" "is before" "2026-12-01" "not a date" ctx))))


(t/deftest text-page-number-conditions-test
  (t/is (kinds/matches? "text" "contains" "milk" "Buy MILK" ctx))
  (t/is (kinds/matches? "page" "is" "Roadmap" "[[Roadmap]]" ctx))
  (t/is (kinds/matches? "number" "<" "5" "3" ctx))
  (t/is (kinds/matches? "number" "=" "2.5" "2.5" ctx))
  (t/is (not (kinds/matches? "number" ">" "5" "x" ctx))))


(t/deftest operand-type-test
  (t/is (= :days (kinds/operand-type "date" "is within next")))
  (t/is (nil? (kinds/operand-type "choice" "is complete")))
  (t/is (= ["contains" "is empty" "is not empty"] (kinds/ops-for-kind "text"))))


(t/deftest a-value-with-two-links-test
  (t/is (= "[[Roadmap]] and [[Budget]]" (kinds/display-value "page" "[[Roadmap]] and [[Budget]]" nil)))
  (t/is (= "[[@Ada]] and [[@Grace]]" (kinds/display-value "person" "[[@Ada]] and [[@Grace]]" nil))))
